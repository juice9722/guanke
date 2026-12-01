package edu.ustc.classroom;

import edu.ustc.classroom.dao.MediaRetentionDao;
import edu.ustc.classroom.dao.MediaRetentionDao.State;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.ClassroomService;
import edu.ustc.classroom.service.MediaCleanupWorker;
import edu.ustc.classroom.service.MediaRetentionService;
import edu.ustc.classroom.service.MediaStore;
import edu.ustc.classroom.service.TaskService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:media-retention;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/retention-media"})
class MediaRetentionIntegrationTest {
    @Autowired TaskService tasks;
    @Autowired ClassroomService classrooms;
    @Autowired MediaStore media;
    @Autowired MediaRetentionService retention;
    @Autowired JdbcTemplate sql;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean MediaRetentionDao policies;
    private long classroom;
    @BeforeEach void prepare() {
        sql.update("DELETE FROM analysis_task");
        classroom = classrooms.create("原始素材保留测试", 5).getId();
    }
    private MediaStore.StoredMedia image() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return media.save(new MockMultipartFile("file", "posed.png", "image/png", bytes.toByteArray()));
    }
    private String create(MediaStore.StoredMedia stored) {
        return tasks.create(classroom, UUID.randomUUID().toString(), stored).getId();
    }
    @Test void newSuccessKeepsResultThenDeletesFileAndAcknowledgesCleanup() throws Exception {
        var stored = image();
        String id = create(stored);
        assertThat(retention.view(id).state()).isEqualTo(State.TEMPORARY);
        assertThat(tasks.claim()).isPresent();
        tasks.complete(id, VisionFixtures.observed(0, "persisted-before-delete"));
        assertThat(Files.exists(Path.of(stored.path()))).isTrue();
        assertThat(retention.view(id).state()).isEqualTo(State.DELETE_PENDING);
        assertThat(retention.cleanDue(Instant.now()).deleted()).isEqualTo(1);
        assertThat(Files.exists(Path.of(stored.path()))).isFalse();
        assertThat(tasks.require(id).getResultJson()).contains("persisted-before-delete");
        assertThat(tasks.require(id).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(tasks.require(id).getMediaPath()).isEmpty();
        assertThat(retention.view(id).state()).isEqualTo(State.DELETED);
        assertThat(retention.cleanDue(Instant.now()).deleted()).isZero();
    }
    @Test void historicalTasksWithoutPolicyAreNeverRetrospectivelyDeleted() throws Exception {
        var stored = image();
        String id = create(stored);
        sql.update("DELETE FROM task_media_policy WHERE task_id=?", id);
        tasks.claim();
        tasks.complete(id, VisionFixtures.observed(0, "legacy-result"));
        assertThat(retention.view(id).state()).isEqualTo(State.LEGACY_RETAINED);
        assertThat(retention.canProcess(id, Instant.now().plusSeconds(90000))).isTrue();
        assertThat(retention.cleanDue(Instant.now().plusSeconds(90000)).deleted()).isZero();
        assertThat(Files.exists(Path.of(stored.path()))).isTrue();
    }
    @Test void failureWindowIs24HoursAndRetriesDoNotExtendIt() throws Exception {
        var stored = image();
        String id = create(stored);
        tasks.claim();
        Instant before = Instant.now();
        tasks.fail(id, "SIMULATED_DISCONNECT");
        Instant deadline = retention.view(id).deleteAfter();
        assertThat(deadline).isBetween(before.plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                Instant.now().plusSeconds(86400).plusNanos(1000).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(retention.canProcess(id, deadline.minusNanos(1))).isTrue();
        assertThat(retention.canProcess(id, deadline)).isFalse();
        tasks.retry(id);
        tasks.claim();
        tasks.fail(id, "SIMULATED_DISCONNECT");
        assertThat(retention.view(id).deleteAfter()).isEqualTo(deadline);
        assertThat(retention.cleanDue(deadline.minusNanos(1)).deleted()).isZero();
        assertThat(Files.exists(Path.of(stored.path()))).isTrue();
        assertThat(retention.cleanDue(deadline).deleted()).isEqualTo(1);
        assertThatThrownBy(() -> tasks.retry(id)).isInstanceOf(BusinessException.class).hasMessageContaining("重新上传");
    }
    @Test void queuedRetryThatExpiresIsNotSentToInference() throws Exception {
        String id = create(image());
        tasks.claim();
        tasks.fail(id, "TEST_FAILURE");
        tasks.retry(id);
        sql.update("UPDATE task_media_policy SET delete_after=? WHERE task_id=?", Timestamp.from(Instant.now().minusSeconds(1)), id);
        assertThat(tasks.claim()).isEmpty();
        assertThat(tasks.require(id).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.require(id).getErrorCode()).isEqualTo("MEDIA_RETENTION_EXPIRED");
        assertThat(retention.cleanDue(Instant.now()).deleted()).isEqualTo(1);
    }
    @Test void nonterminalTaskIsNotDeletedEvenIfPolicyIsDue() throws Exception {
        var stored = image();
        String id = create(stored);
        retention.succeeded(id, Instant.now());
        assertThat(retention.cleanDue(Instant.now()).deferred()).isEqualTo(1);
        assertThat(Files.exists(Path.of(stored.path()))).isTrue();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void dueTimeUsesPersistedMicrosecondPrecision(boolean terminal) throws Exception {
        var stored = image();
        String id = create(stored);
        if (terminal) {
            tasks.claim();
            tasks.complete(id, VisionFixtures.empty());
        }
        Instant completed = Instant.parse("2026-10-28T00:00:00.123456789Z");
        retention.succeeded(id, completed);
        var result = retention.cleanDue(completed);
        assertThat(terminal ? result.deleted() : result.deferred()).isEqualTo(1);
        assertThat(Files.exists(Path.of(stored.path()))).isEqualTo(!terminal);
    }
    @Test void failurePrecisionCannotShortenTheFullRetryDay() throws Exception {
        String id = create(image());
        Instant failed = Instant.parse("2026-10-28T00:00:00.123456789Z");
        retention.failed(id, failed);
        Instant deadline = retention.view(id).deleteAfter();
        assertThat(deadline).isEqualTo(Instant.parse("2026-10-29T00:00:00.123457Z"));
        assertThat(retention.canProcess(id, failed.plusSeconds(86400))).isTrue();
        assertThat(retention.canProcess(id, deadline)).isFalse();
    }
    @Test void deleteFailureHasBackoffAndStopsAfterTwelveAttempts() throws Exception {
        Path directory = Path.of("target/retention-media", UUID.randomUUID().toString()).toAbsolutePath();
        Files.createDirectories(directory);
        Path child = Files.writeString(directory.resolve("protected.txt"), "not silently deleted");
        String id = create(new MediaStore.StoredMedia(directory.toString(), "synthetic-directory-fixture"));
        tasks.claim();
        tasks.complete(id, VisionFixtures.observed(0, "result-survives-cleanup-failure"));
        Instant now = Instant.now();
        retention.cleanDue(now);
        assertThat(retention.view(id).state()).isEqualTo(State.RETRY_DELETE);
        assertThat(retention.cleanDue(now).deferred()).isZero();
        for (int i = 1; i < 12; i++) {
            now = now.plusSeconds(7200);
            retention.cleanDue(now);
        }
        assertThat(retention.view(id).state()).isEqualTo(State.NEEDS_ATTENTION);
        assertThat(retention.view(id).cleanupAttempts()).isEqualTo(12);
        assertThat(Files.exists(child)).isTrue();
        assertThat(tasks.require(id).getResultJson()).contains("survives");
        assertThat(retention.cleanDue(now.plusSeconds(7200)).deleted()).isZero();
        Files.delete(child);
        Files.delete(directory);
    }
    @Test void resultAndPolicyRollbackTogetherBeforeAnyFileDeletion() throws Exception {
        var stored = image();
        String id = create(stored);
        tasks.claim();
        doThrow(new IllegalStateException("synthetic policy write failure")).when(policies)
                .update(anyString(), any(), any(), anyInt(), any(), any());
        assertThatThrownBy(() -> tasks.complete(id, VisionFixtures.observed(0, "must-rollback")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class).hasRootCauseMessage("synthetic policy write failure");
        assertThat(tasks.require(id).getStatus()).isEqualTo("RUNNING");
        assertThat(tasks.require(id).getResultJson()).isNull();
        assertThat(retention.view(id).state()).isEqualTo(State.TEMPORARY);
        assertThat(Files.exists(Path.of(stored.path()))).isTrue();
    }
    @Test void expiredRetryAndCleanupCannotResurrectADeletedUpload() throws Exception {
        String id = create(image());
        tasks.claim();
        tasks.fail(id, "TEST_FAILURE");
        sql.update("UPDATE task_media_policy SET delete_after=? WHERE task_id=?", Timestamp.from(Instant.now().minusSeconds(1)), id);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var cleanup = pool.submit(() -> {
                start.await();
                return retention.cleanDue(Instant.now());
            });
            var retry = pool.submit(() -> {
                start.await();
                assertThatThrownBy(() -> tasks.retry(id)).isInstanceOf(BusinessException.class);
                return true;
            });
            start.countDown();
            assertThat(cleanup.get(10, TimeUnit.SECONDS).deleted()).isEqualTo(1);
            assertThat(retry.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(tasks.require(id).getStatus()).isEqualTo("FAILED");
        assertThat(retention.view(id).state()).isEqualTo(State.DELETED);
    }
    @Test void cleanupWorkerDefersDatabaseFailuresInsteadOfClaimingSuccess() {
        var unavailable = mock(MediaRetentionService.class);
        doThrow(new IllegalStateException("synthetic database offline")).when(unavailable).cleanDue(any());
        new MediaCleanupWorker(unavailable).clean();
        verify(unavailable).cleanDue(any());
    }
}
