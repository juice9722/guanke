package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.service.AccountClosure;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.TeachingService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:closure;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/closure-media"})
@AutoConfigureMockMvc
class AccountClosureIntegrationTest {
    @Autowired AccountService accounts;
    @Autowired AccountClosure closure;
    @Autowired TeachingService teaching;
    @Autowired edu.ustc.classroom.dao.TeachingDao jdbcTeaching;
    @Autowired edu.ustc.classroom.service.EmojiStatisticsService statistics;
    @Autowired edu.ustc.classroom.service.ClassroomService classrooms;
    @Autowired edu.ustc.classroom.service.TaskService tasks;
    @Autowired edu.ustc.classroom.service.MediaStore media;
    @Autowired edu.ustc.classroom.service.MediaRetentionService retention;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    edu.ustc.classroom.dao.ErasedCounts erasedCounts;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @BeforeEach void clean() {
        for (String table : java.util.List.of("closure_media_cleanup", "account_closure", "erased_teaching_count", "retired_login")) {
            sql.update("DELETE FROM " + table);
        }
        sql.update("DELETE FROM teaching_event WHERE parent_id IS NOT NULL");
        for (String table : java.util.List.of("teaching_event", "teaching_lesson", "teaching_member", "teaching_group", "analysis_task", "feedback", "classroom", "access_token", "account_audit")) {
            sql.update("DELETE FROM " + table);
        }
        sql.update("DELETE FROM user_account WHERE username NOT IN ('teacher','student')");
    }
    private Teaching.Event send(long lesson, String user, String kind, String code, String note, String parent) {
        return teaching.submit(lesson, user, new Teaching.Submission(kind, code, note, parent, UUID.randomUUID().toString()));
    }
    private void complete(AccountClosure.Receipt receipt) {
        for (int attempt = 0; attempt < 20 && !"DONE".equals(closure.status(receipt.id()).state()); attempt++) { closure.processNext(); }
        assertThat(closure.status(receipt.id()).state()).isEqualTo("DONE");
    }
    @Test void studentClosureErasesIdentityAndTextButPreservesAnonymousTotalsAndPeerRecords() throws Exception {
        accounts.registerNamedUser("close-student", "待清理姓名", "closure-pass8", false, null);
        var group = teaching.createGroup("teacher", "隐私验收合成班级");
        teaching.join("close-student", group.joinCode());
        teaching.join("student", group.joinCode());
        long lesson = teaching.createLesson(group.id(), "teacher", "合成课堂").id();
        teaching.state(lesson, "teacher", "LIVE");
        send(lesson, "close-student", "FEELING", "CONFUSED", "本人文字一", null);
        send(lesson, "close-student", "FEELING", "ENGAGED", "本人文字二", null);
        var request = send(lesson, "close-student", "REQUEST", "QUESTION", "本人私人问题", null);
        send(lesson, "teacher", "RESPONSE", "EXPLAIN", "", request.id());
        var peer = send(lesson, "student", "REQUEST", "QUESTION", "其他成员必须保留", null);
        var check = send(lesson, "teacher", "CHECK", "UNDERSTANDING", "教师检查问题", null);
        send(lesson, "close-student", "ANSWER", "PARTIAL", "本人回答一", check.id());
        // Historical classrooms may contain several submissions from before the one-reply rule.
        jdbcTeaching.addEvent(new Teaching.Event(UUID.randomUUID().toString(), lesson, "close-student", "ANSWER",
                "UNDERSTOOD", "本人回答二", check.id(), "RECORDED", java.time.Instant.now()), UUID.randomUUID().toString());
        send(lesson, "student", "ANSWER", "UNCLEAR", "其他成员的回答", check.id());
        classrooms.submit(lesson, "close-student", "ENGAGED");
        var report = teaching.report(lesson, "teacher");
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        var beforeStatistics = statistics.statistics("teacher", today, today, "FEELING", 0);
        long eventCount = sql.queryForObject("SELECT COUNT(*) FROM teaching_event", Long.class);
        String token = accounts.login("close-student", "closure-pass8").token();
        mvc.perform(post("/api/me/closure").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("password", "wrong-password", "confirmed", true)))).andExpect(status().isBadRequest());
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM teaching_event", Long.class)).isEqualTo(eventCount);
        var response = mvc.perform(post("/api/me/closure").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("password", "closure-pass8", "confirmed", true))))
                .andExpect(status().isOk()).andReturn().getResponse();
        var receipt = mapper.readValue(response.getContentAsString(), AccountClosure.Receipt.class);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/closure-status/" + receipt.id())).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").doesNotExist());
        complete(receipt);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM user_account WHERE username='close-student'", Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM teaching_event WHERE author_name='close-student' OR note LIKE '本人%'", Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM feedback WHERE username='close-student'", Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM teaching_member WHERE username='close-student'", Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT note FROM teaching_event WHERE id=?", String.class, peer.id())).isEqualTo("其他成员必须保留");
        var after = teaching.report(lesson, "teacher");
        assertThat(after.trend()).isEqualTo(report.trend());
        assertThat(after.feelings()).isEqualTo(report.feelings());
        var afterStatistics = statistics.statistics("teacher", today, today, "FEELING", 0);
        assertThat(afterStatistics.total()).isEqualTo(beforeStatistics.total());
        assertThat(afterStatistics.distribution()).isEqualTo(beforeStatistics.distribution());
        assertThat(afterStatistics.hourly()).isEqualTo(beforeStatistics.hourly());
        assertThat(afterStatistics.anonymousTotal()).isEqualTo(2);
        assertThat(afterStatistics.recordTotal()).isZero();
        assertThat(afterStatistics.participants()).isZero();
        assertThat(afterStatistics.records()).isEmpty();
        accounts.registerNamedUser("other-stat-teacher", "其他教师", "closure-pass8", true, RegistrationFixtures.issue(sql, "TEACHER"));
        assertThat(statistics.statistics("other-stat-teacher", today, today, "FEELING", 0).total()).isZero();
        assertThat(after.checks().getFirst().participants()).isEqualTo(2);
        assertThat(after.checks().getFirst().answers()).containsExactlyInAnyOrder(new Teaching.Count("UNDERSTOOD", 1), new Teaching.Count("UNCLEAR", 1));
        assertThatThrownBy(() -> accounts.register("close-student", "closure-pass8")).isInstanceOf(BusinessException.class);
        assertThat(sql.queryForObject("SELECT username FROM account_closure WHERE id=?", String.class, receipt.id())).isNull();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void teacherMustEndClassAndFinishAnalysisBeforeClosureArchivesAndRemovesMedia(boolean rawAlreadyCleaned) throws Exception {
        accounts.registerNamedUser("close-owner", "待清理教师", "closure-pass8", true, RegistrationFixtures.issue(sql, "TEACHER"));
        var group = teaching.createGroup("close-owner", "教师归档合成班级");
        teaching.join("student", group.joinCode());
        long lesson = teaching.createLesson(group.id(), "close-owner", "合成课堂").id();
        teaching.state(lesson, "close-owner", "LIVE");
        assertThatThrownBy(() -> closure.request("close-owner", "closure-pass8", true)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("先结束");
        var check = send(lesson, "close-owner", "CHECK", "UNDERSTANDING", "本人教师文字", null);
        send(lesson, "student", "ANSWER", "UNDERSTOOD", "保留学生回答", check.id());
        teaching.state(lesson, "close-owner", "ENDED");
        var image = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", bytes);
        var stored = media.save(new org.springframework.mock.web.MockMultipartFile("file", "fixture.png", "image/png", bytes.toByteArray()));
        var task = tasks.create(lesson, "closure-fixture-task", stored);
        assertThatThrownBy(() -> closure.request("close-owner", "closure-pass8", true)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("分析任务");
        tasks.claim();
        tasks.complete(task.getId(), VisionFixtures.observed(3, "本人特征"));
        if (rawAlreadyCleaned) { retention.cleanDue(java.time.Instant.now().plusSeconds(1)); }
        var receipt = closure.request("close-owner", "closure-pass8", true);
        complete(receipt);
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of(stored.path()))).isFalse();
        assertThat(sql.queryForObject("SELECT media_path FROM analysis_task WHERE id=?", String.class, task.getId())).isEmpty();
        String archived = sql.queryForObject("SELECT result_json FROM analysis_task WHERE id=?", String.class, task.getId());
        assertThat(mapper.readTree(archived).path("summary").path("visible_observations").asLong()).isEqualTo(3);
        assertThat(mapper.readTree(archived).path("observations")).isEmpty();
        assertThat(archived).doesNotContain("track_id", "features", "本人特征");
        assertThat(sql.queryForObject("SELECT state FROM teaching_lesson WHERE classroom_id=?", String.class, lesson)).isEqualTo("ARCHIVED");
        assertThat(teaching.groups("student").getFirst().joiningOpen()).isFalse();
        assertThat(teaching.snapshot(lesson, "student", 0).events()).anyMatch(event -> "保留学生回答".equals(event.note()));
        assertThat(sql.queryForObject("SELECT note FROM teaching_event WHERE id=?", String.class, check.id())).isEmpty();
    }
    @Test void anonymousOrUnconfirmedClosureCannotChangeAnAccount() throws Exception {
        mvc.perform(post("/api/me/closure").contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"test-student\",\"confirmed\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/me/closure").with(httpBasic("student", "test-student")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"test-student\",\"confirmed\":false}")).andExpect(status().isConflict());
        assertThat(sql.queryForObject("SELECT enabled FROM user_account WHERE username='student'", Boolean.class)).isTrue();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM account_closure", Long.class)).isZero();
    }
    @Test void interruptedErasureRollsBackAndRetryDoesNotDoubleCount() {
        accounts.registerNamedUser("close-rollback", "合成姓名", "closure-pass8", false, null);
        var group = teaching.createGroup("teacher", "回滚合成班级");
        teaching.join("close-rollback", group.joinCode());
        long lesson = teaching.createLesson(group.id(), "teacher", "合成课堂").id();
        teaching.state(lesson, "teacher", "LIVE");
        send(lesson, "close-rollback", "FEELING", "ENGAGED", "合成私密文字", null);
        var receipt = closure.request("close-rollback", "closure-pass8", true);
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("synthetic interruption after aggregation");
        }).when(erasedCounts).preserve(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyList());
        assertThatThrownBy(closure::processNext).isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM erased_teaching_count", Long.class)).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM teaching_event WHERE author_name='close-rollback'", Long.class)).isEqualTo(1);
        org.mockito.Mockito.doCallRealMethod().when(erasedCounts).preserve(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyList());
        complete(receipt);
        assertThat(teaching.report(lesson, "teacher").trend()).containsExactly(new Teaching.Minute(
                teaching.report(lesson, "teacher").trend().getFirst().minute(), "ENGAGED", 1));
    }
    @Test void fileFailureNeverReportsCompletionAndAdministratorCanRetryAfterRepair() {
        accounts.registerNamedUser("close-files", "合成教师", "closure-pass8", true, RegistrationFixtures.issue(sql, "TEACHER"));
        var group = teaching.createGroup("close-files", "文件清理合成班级");
        long lesson = teaching.createLesson(group.id(), "close-files", "合成课堂").id();
        var absentPath = java.nio.file.Path.of("target/closure-media/blocked-fixture").toAbsolutePath();
        try {
            java.nio.file.Files.createDirectories(absentPath);
            java.nio.file.Files.writeString(absentPath.resolve("child.txt"), "synthetic cleanup failure fixture");
        } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        var task = tasks.create(lesson, "closure-file-failure", new edu.ustc.classroom.service.MediaStore.StoredMedia(absentPath.toString(), "fixture-hash"));
        tasks.claim();
        tasks.complete(task.getId(), VisionFixtures.empty());
        var receipt = closure.request("close-files", "closure-pass8", true);
        for (int attempt = 0; attempt < 10 && !"FILES".equals(closure.status(receipt.id()).state()); attempt++) { closure.processNext(); }
        for (int attempt = 0; attempt < 12; attempt++) {
            sql.update("UPDATE closure_media_cleanup SET next_attempt=?", java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)));
            closure.processNext();
        }
        assertThat(closure.status(receipt.id()).state()).isEqualTo("NEEDS_ATTENTION");
        assertThat(java.nio.file.Files.exists(absentPath.resolve("child.txt"))).isTrue();
        accounts.bootstrap("cleanup-admin", "cleanup-pass8", "ADMIN");
        assertThatThrownBy(() -> closure.retry("student", "test-student", receipt.id())).isInstanceOf(BusinessException.class);
        try { java.nio.file.Files.delete(absentPath.resolve("child.txt")); }
        catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        closure.retry("cleanup-admin", "cleanup-pass8", receipt.id());
        complete(receipt);
        assertThat(java.nio.file.Files.exists(absentPath)).isFalse();
    }
}
