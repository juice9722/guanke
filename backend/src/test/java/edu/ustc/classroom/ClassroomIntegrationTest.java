package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ustc.classroom.service.AiClient;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.ClassroomService;
import edu.ustc.classroom.service.MediaStore;
import edu.ustc.classroom.service.TaskService;
import edu.ustc.classroom.service.TaskWorker;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.HttpServerErrorException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:test;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.username=sa", "spring.datasource.password=", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/test-media", "app.max-pending-tasks=100"})
@AutoConfigureMockMvc
class ClassroomIntegrationTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    ClassroomService classrooms;
    @Autowired
    TaskService tasks;
    @Autowired
    MediaStore media;
    @MockitoBean
    AiClient ai;
    @Autowired
    JdbcTemplate database;

    @BeforeEach
    void resetTestDatabase() {
        database.update("DELETE FROM analysis_task");
        database.update("DELETE FROM feedback");
        database.update("DELETE FROM classroom");
    }

    private Long room() {
        return classrooms.create("工程实践 " + UUID.randomUUID(), 40).getId();
    }
    @Test
    void legacyFeedbackBurstHitsPerAuthorRateLimit() {
        Long id = room();
        for (int index = 0; index < 30; index++) {
            classrooms.submit(id, "student", "ENGAGED");
        }
        assertThatThrownBy(() -> classrooms.submit(id, "student", "ENGAGED"))
                .isInstanceOf(BusinessException.class);
        assertThat(classrooms.feedback(id)).hasSize(30);
    }
    private MockMultipartFile image() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "png", output);
        return new MockMultipartFile("file", "classroom.png", "image/png", output.toByteArray());
    }
    @Test
    void rolesAndSessionCsrfAreEnforced() throws Exception {
        mvc.perform(get("/api/classrooms")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/classrooms").with(httpBasic("student", "test-student"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Room\",\"expectedStudents\":40}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/ui/classrooms").with(user("teacher").roles("TEACHER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Room\",\"expectedStudents\":40}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/ui/classrooms").with(user("teacher").roles("TEACHER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Room\",\"expectedStudents\":40}"))
                .andExpect(status().isOk());
    }
    @Test
    void studentCanSendFeedbackButCannotReadOtherFeedback() throws Exception {
        Long id = room();
        mvc.perform(post("/api/classrooms/" + id + "/feedback").with(httpBasic("student", "test-student"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"CONFUSED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.emoji").value("CONFUSED"));
        mvc.perform(get("/api/classrooms/" + id + "/feedback").with(httpBasic("student", "test-student")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/classrooms/" + id + "/feedback").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].emoji").value("CONFUSED"));
    }
    @Test
    void invalidBusinessInputsFail() throws Exception {
        assertThatThrownBy(() -> classrooms.create("", 40)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> classrooms.create("Room", 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> classrooms.require(-1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> classrooms.submit(room(), "student", "FAKE"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.require("missing")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.create(room(), "bad", new MediaStore.StoredMedia("x", "hash")))
                .isInstanceOf(BusinessException.class);
    }
    @Test
    void duplicateUploadReturnsSameTaskAndConflictingContentFails() throws Exception {
        Long id = room();
        String key = UUID.randomUUID().toString();
        var first = mvc.perform(multipart("/api/classrooms/" + id + "/tasks").file(image())
                .header("Idempotency-Key", key).with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isAccepted()).andReturn();
        String taskId = mapper.readTree(first.getResponse().getContentAsString()).get("id").asText();
        mvc.perform(multipart("/api/classrooms/" + id + "/tasks").file(image())
                .header("Idempotency-Key", key).with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(taskId));
        assertThat(tasks.list(id)).hasSize(1);
        assertThat(tasks.findDuplicate(id, key, tasks.require(taskId).getContentHash()).getId()).isEqualTo(taskId);
        assertThatThrownBy(() -> tasks.findDuplicate(id, key, "different"))
                .isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/tasks/" + taskId).with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mediaPath").doesNotExist());
    }
    @Test
    void malformedMediaAndUnsafeDeletionAreRejected() throws Exception {
        var bad = new MockMultipartFile("file", "../../bad.jpg", "image/jpeg", new byte[]{1, 2, 3});
        mvc.perform(multipart("/api/classrooms/" + room() + "/tasks").file(bad)
                .header("Idempotency-Key", "valid-key").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isBadRequest());
        assertThatThrownBy(() -> media.save(new MockMultipartFile("file", new byte[0])))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> media.delete("../../outside"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void taskCompletionRecoveryAndRetryHaveExplicitStates() {
        var task = tasks.create(room(), "task-test-key", new MediaStore.StoredMedia("a.png", "hash"));
        assertThatThrownBy(() -> tasks.retry(task.getId())).isInstanceOf(BusinessException.class);
        // Drain existing pending tasks so the test does not depend on test method order.
        while (tasks.claim().isPresent()) {
            // State transitions are persisted by each claim transaction.
        }
        tasks.complete(task.getId(), VisionFixtures.empty());
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("SUCCEEDED");
        tasks.complete(task.getId(), "ignored");
        assertThat(tasks.require(task.getId()).getResultJson()).contains("schema_version");
        var interrupted = tasks.create(room(), "interrupted-key", new MediaStore.StoredMedia("b", "hash2"));
        tasks.claim();
        tasks.recover(Instant.now().plusSeconds(1));
        assertThat(tasks.require(interrupted.getId()).getErrorCode()).isEqualTo("WORKER_INTERRUPTED");
        tasks.retry(interrupted.getId());
        assertThat(tasks.require(interrupted.getId()).getStatus()).isEqualTo("PENDING");
        tasks.claim();
        tasks.fail(interrupted.getId(), "TEST_FAILURE");
        tasks.retry(interrupted.getId());
        tasks.claim();
        tasks.fail(interrupted.getId(), "TEST_FAILURE");
        assertThatThrownBy(() -> tasks.retry(interrupted.getId())).isInstanceOf(BusinessException.class);
    }
    @Test
    void workerRecordsModelFailureAndCanRecover() {
        while (tasks.claim().isPresent()) {
            // Isolate the single-worker queue from pending tasks in other scenarios.
        }
        var task = tasks.create(room(), "worker-test-key", new MediaStore.StoredMedia("model.png", "hash"));
        var worker = new TaskWorker(tasks, ai, 180);
        when(ai.analyze(anyString())).thenThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE));
        worker.process();
        assertThat(tasks.require(task.getId()).getErrorCode()).isEqualTo("AI_HTTP_503");
        tasks.retry(task.getId());
        doThrow(new IllegalStateException("invalid")).when(ai).analyze(anyString());
        worker.process();
        assertThat(tasks.require(task.getId()).getErrorCode()).isEqualTo("AI_UNAVAILABLE_OR_INVALID_RESPONSE");
        tasks.retry(task.getId());
        doReturn(VisionFixtures.empty()).when(ai).analyze(anyString());
        worker.process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("SUCCEEDED");
    }
    @Test
    void exportSeparatesSourcesAndLeavesUnknownRateEmpty() throws Exception {
        Long id = room();
        classrooms.submit(id, "student", "ENGAGED");
        var response = mvc.perform(get("/api/classrooms/" + id + "/export")
                .with(httpBasic("teacher", "test-teacher"))).andExpect(status().isOk()).andReturn();
        assertThat(response.getResponse().getContentAsString()).contains("SELF_REPORT").contains("ENGAGED");
        mvc.perform(get("/").with(user("teacher").roles("TEACHER")))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/studio"));
        mvc.perform(get("/api/classrooms").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk());
    }
    @Test
    void concurrentSubmissionsShareOneTask() throws Exception {
        Long classroomId = room();
        var stored = new MediaStore.StoredMedia("test-fixture.png", "same-hash");
        try (var executor = Executors.newFixedThreadPool(6)) {
            var submissions = new ArrayList<Future<String>>();
            for (int index = 0; index < 6; index++) {
                submissions.add(executor.submit(() -> tasks.create(classroomId, "concurrent-key", stored).getId()));
            }
            var identifiers = new ArrayList<String>();
            for (var submission : submissions) {
                identifiers.add(submission.get());
            }
            assertThat(identifiers.stream().distinct().count()).isEqualTo(1);
            assertThat(tasks.list(classroomId)).hasSize(1);
        }
    }
    @Test
    void retryCannotBypassPendingCapacity() {
        Long classroomId = room();
        var stored = new MediaStore.StoredMedia("test-fixture.png", "hash");
        var failed = tasks.create(classroomId, "failed-key", stored);
        tasks.claim();
        tasks.fail(failed.getId(), "TEST_FAILURE");
        for (int index = 0; index < 100; index++) {
            tasks.create(classroomId, "capacity-key-" + index, stored);
        }
        assertThatThrownBy(() -> tasks.retry(failed.getId())).isInstanceOf(BusinessException.class);
        assertThat(tasks.require(failed.getId()).getStatus()).isEqualTo("FAILED");
        assertThatThrownBy(() -> tasks.create(classroomId, "overflow-key", stored))
                .isInstanceOf(BusinessException.class);
    }
}
