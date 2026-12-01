package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.service.AccountClosure;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.AiClient;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.ClassroomService;
import edu.ustc.classroom.service.MediaRetentionService;
import edu.ustc.classroom.service.MediaStore;
import edu.ustc.classroom.service.TaskService;
import edu.ustc.classroom.service.TaskWorker;
import edu.ustc.classroom.service.TeachingService;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:review-regression;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}",
        "app.teacher-password=test-teacher", "app.student-password=test-student", "app.ai-token=test-ai",
        "app.worker-enabled=false", "app.media-dir=./target/review-media"})
@AutoConfigureMockMvc
class ReviewRegressionIntegrationTest {
    private static final AtomicReference<String> AI_RESPONSE = new AtomicReference<>(VisionFixtures.empty());
    private static final AtomicInteger AI_STATUS = new AtomicInteger(200);
    private static HttpServer server;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate sql;
    @Autowired AccountService accounts;
    @Autowired ClassroomService classrooms;
    @Autowired TeachingService teaching;
    @Autowired TaskService tasks;
    @Autowired MediaRetentionService retention;
    @Autowired AiClient ai;
    @Autowired AccountClosure closure;
    @Autowired PlatformTransactionManager transactions;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean TeachingDao dao;
    private String owner;
    @DynamicPropertySource static void inferenceEndpoint(DynamicPropertyRegistry properties) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/analyze", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = AI_RESPONSE.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(AI_STATUS.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        properties.add("app.ai-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }
    @AfterAll static void stopServer() { if (server != null) { server.stop(0); } }
    @BeforeEach void prepare() {
        sql.update("DELETE FROM analysis_task");
        owner = "review-" + UUID.randomUUID().toString().substring(0, 12);
        accounts.registerNamedUser(owner, "合成审查教师", "review-pass8", true, RegistrationFixtures.issue(sql, "TEACHER"));
        AI_RESPONSE.set(VisionFixtures.empty());
        AI_STATUS.set(200);
    }
    private long legacyRoom() throws Exception {
        var response = mvc.perform(post("/api/classrooms").with(httpBasic(owner, "review-pass8"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"synthetic-owned-room\",\"expectedStudents\":5}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("id").asLong();
    }
    @Test void newLegacyRoomBelongsToCreatorAndHistoricalTeacherRoomIsUnchanged() throws Exception {
        long id = legacyRoom();
        mvc.perform(get("/api/classrooms/" + id + "/tasks").with(httpBasic(owner, "review-pass8"))).andExpect(status().isOk());
        mvc.perform(get("/api/classrooms/" + id + "/tasks").with(httpBasic("teacher", "test-teacher"))).andExpect(status().isForbidden());
        var list = mvc.perform(get("/api/classrooms").with(httpBasic("teacher", "test-teacher"))).andReturn().getResponse();
        assertThat(json.readTree(list.getContentAsString()).findValuesAsText("id")).doesNotContain(Long.toString(id));
        long historical = classrooms.create("historical-teacher-fixture", 5).getId();
        mvc.perform(get("/api/classrooms/" + historical + "/tasks").with(httpBasic("teacher", "test-teacher"))).andExpect(status().isOk());
        mvc.perform(get("/api/classrooms/" + historical + "/tasks").with(httpBasic(owner, "review-pass8"))).andExpect(status().isForbidden());
    }
    @ParameterizedTest
    @ValueSource(strings = {"{\"schema_version\":\"1.0\",\"observations\":null,\"summary\":null}",
            "{\"schema_version\":\"1.0\",\"observations\":{},\"summary\":[]}"})
    void invalidHttpSuccessFailsTaskAndRetainsOriginalForRetry(String response) throws Exception {
        long room = legacyRoom();
        Path path = syntheticFile();
        var task = tasks.create(room, UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), "synthetic-contract-hash"));
        AI_RESPONSE.set(response);
        new TaskWorker(tasks, ai, 180).process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.require(task.getId()).getResultJson()).isNull();
        Instant deadline = retention.view(task.getId()).deleteAfter();
        assertThat(deadline).isAfter(Instant.now().plusSeconds(86390));
        assertThat(retention.cleanDue(deadline.minusSeconds(1)).deleted()).isZero();
        assertThat(Files.exists(path)).isTrue();
        AI_RESPONSE.set(VisionFixtures.empty());
        tasks.retry(task.getId());
        new TaskWorker(tasks, ai, 180).process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(retention.cleanDue(Instant.now().plusSeconds(1)).deleted()).isEqualTo(1);
        assertThat(Files.exists(path)).isFalse();
    }
    private Path syntheticFile() throws Exception {
        Path path = Path.of("target/review-media", UUID.randomUUID() + ".png").toAbsolutePath();
        Files.createDirectories(path.getParent());
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(32, 32, 1), "png", path.toFile());
        return path;
    }
    @Test void threeClassHttpResultSurvivesTaskViewsAndExportBeforeMediaCleanup() throws Exception {
        long room = legacyRoom();
        Path path = syntheticFile();
        String mediaDigest = "ab".repeat(32);
        var task = tasks.create(room, UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), mediaDigest));
        AI_RESPONSE.set(VisionFixtures.threeClass());
        new TaskWorker(tasks, ai, 180).process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("SUCCEEDED");
        for (String route : List.of("/api/tasks/" + task.getId(), "/api/classrooms/" + room + "/tasks",
                "/ui/tasks/" + task.getId(), "/ui/classrooms/" + room + "/tasks")) {
            var principal = route.startsWith("/ui/") ? user(owner).roles("TEACHER") : httpBasic(owner, "review-pass8");
            var response = mvc.perform(get(route).with(principal)).andExpect(status().isOk()).andReturn().getResponse();
            var body = json.readTree(response.getContentAsString());
            var item = body.isArray() ? body.get(0) : body;
            var result = item.path("result");
            assertThat(result.at("/three_class_analysis/summary/counts/engaged").asInt()).isEqualTo(1);
            assertThat(result.at("/three_class_analysis/student_identity").asBoolean()).isFalse();
            assertThat(result.at("/three_class_analysis/tracks").isArray())
                    .isEqualTo(!route.startsWith("/ui/classrooms/"));
            if (!body.isArray()) {
                assertThat(item.path("mediaSha256").asText()).isEqualTo(mediaDigest);
                assertThat(result.path("observations")).isNotEmpty();
            }
        }
        var export = mvc.perform(get("/api/classrooms/" + room + "/export").with(httpBasic(owner, "review-pass8")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(export).contains("VISION_THREE_CLASS_ENGAGED", "VISION_THREE_CLASS_UNKNOWN");
        assertThat(retention.cleanDue(Instant.now().plusSeconds(1)).deleted()).isEqualTo(1);
        assertThat(Files.exists(path)).isFalse();
    }
    @Test void invalidThreeClassCountsCannotDeleteMedia() throws Exception {
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(VisionFixtures.threeClass());
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.at("/three_class_analysis/summary/counts")).put("engaged", 99);
        Path path = syntheticFile();
        var task = tasks.create(legacyRoom(), UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), "synthetic-invalid-class"));
        AI_RESPONSE.set(root.toString());
        new TaskWorker(tasks, ai, 180).process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.require(task.getId()).getResultJson()).isNull();
        assertThat(Files.exists(path)).isTrue();
        assertThat(retention.view(task.getId()).deleteAfter()).isAfter(Instant.now().plusSeconds(86390));
    }
    @Test void completionBoundaryRejectsInvalidResultEvenWhenClientIsBypassed() throws Exception {
        long room = legacyRoom();
        Path path = syntheticFile();
        var task = tasks.create(room, UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), "synthetic-bypass"));
        tasks.claim();
        assertThatThrownBy(() -> tasks.complete(task.getId(), "{\"schema_version\":\"1.0\",\"observations\":null,\"summary\":null}"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("RUNNING");
        assertThat(tasks.require(task.getId()).getResultJson()).isNull();
        assertThat(retention.cleanDue(Instant.now().plusSeconds(86401)).deleted()).isZero();
        assertThat(Files.exists(path)).isTrue();
    }
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void oversizedAndHttpErrorResponsesStayExplicitFailures(boolean oversized) throws Exception {
        Path path = syntheticFile();
        var task = tasks.create(legacyRoom(), UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), "synthetic-http-error"));
        if (oversized) { AI_RESPONSE.set(" ".repeat(edu.ustc.classroom.service.VisionResultValidator.MAX_BYTES + 1)); }
        else { AI_STATUS.set(503); }
        new TaskWorker(tasks, ai, 180).process();
        assertThat(tasks.require(task.getId()).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.require(task.getId()).getErrorCode()).isEqualTo(oversized ? "AI_UNAVAILABLE_OR_INVALID_RESPONSE" : "AI_HTTP_503");
        assertThat(Files.exists(path)).isTrue();
        assertThat(retention.view(task.getId()).deleteAfter()).isAfter(Instant.now().plusSeconds(86390));
    }
    @ParameterizedTest
    @ValueSource(ints = {Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ})
    void concurrentLessonStartsUseCurrentStateAfterGroupLock(int isolation) throws Exception {
        var group = teaching.createGroup(owner, "synthetic-concurrency");
        long first = teaching.createLesson(group.id(), owner, "first").id();
        long second = teaching.createLesson(group.id(), owner, "second").id();
        var barrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        }).when(dao).lesson(anyLong(), eq(false));
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(isolation);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var outcomes = List.of(first, second).stream().map(id -> pool.submit(() -> {
                try {
                    return tx.execute(status -> {
                        teaching.state(id, owner, "LIVE");
                        return 200;
                    });
                } catch (BusinessException conflict) { return conflict.status().value(); }
            })).toList();
            assertThat(List.of(outcomes.get(0).get(15, TimeUnit.SECONDS), outcomes.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM teaching_lesson WHERE group_id=? AND state IN ('LIVE','PAUSED')", Long.class, group.id())).isEqualTo(1);
    }
    @Test void legacyOwnerClosureErasesOwnMediaWithoutTransferringOwnership() throws Exception {
        long room = legacyRoom();
        Path path = syntheticFile();
        var task = tasks.create(room, UUID.randomUUID().toString(), new MediaStore.StoredMedia(path.toString(), "synthetic-closure"));
        assertThatThrownBy(() -> closure.request(owner, "review-pass8", true)).isInstanceOf(BusinessException.class).hasMessageContaining("分析任务");
        tasks.claim();
        tasks.complete(task.getId(), VisionFixtures.observed(1, "本人素材"));
        var receipt = closure.request(owner, "review-pass8", true);
        for (int i = 0; i < 10 && !"DONE".equals(closure.status(receipt.id()).state()); i++) { closure.processNext(); }
        assertThat(closure.status(receipt.id()).state()).isEqualTo("DONE");
        assertThat(Files.exists(path)).isFalse();
        assertThat(sql.queryForObject("SELECT owner_name FROM legacy_classroom_owner WHERE classroom_id=?", String.class, room)).isEqualTo("_erased_");
        mvc.perform(get("/api/classrooms/" + room + "/tasks").with(httpBasic("teacher", "test-teacher"))).andExpect(status().isForbidden());
        assertThat(tasks.require(task.getId()).getResultJson()).doesNotContain("本人素材", "track_id");
    }
}
