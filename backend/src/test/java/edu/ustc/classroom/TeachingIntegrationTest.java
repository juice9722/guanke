package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.domain.Teaching.EventView;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.TeachingService;
import java.util.Optional;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:teaching;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}",
        "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/teaching-media"})
@AutoConfigureMockMvc
class TeachingIntegrationTest {
    @Autowired TeachingService service;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean TeachingDao dao;
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired edu.ustc.classroom.service.EmojiStatisticsService statistics;
    private Teaching.Group group;
    private long lesson;
    @Test void ownerRenamePreservesJoinCodeMembershipAndLessons() throws Exception {
        var before = service.groups("teacher").get(0);
        mvc.perform(post("/api/teaching/groups/" + group.id() + "/name")
                .with(httpBasic("teacher", "test-teacher")).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("name", "  新班级 'A'  "))))
                .andExpect(status().isOk());
        var after = service.groups("teacher").get(0);
        assertThat(after.rawName()).isEqualTo("新班级 'A'");
        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.joinCode()).isEqualTo(before.joinCode());
        assertThat(after.members()).isEqualTo(before.members());
        assertThat(service.lessons(group.id(), "teacher")).extracting(Teaching.Lesson::id).containsExactly(lesson);
        assertThat(service.groups("student").get(0).name()).startsWith("新班级 'A'");
    }

    @Test void groupRenameRejectsStudentsOtherTeachersAndAnonymousRequests() throws Exception {
        accounts.bootstrap("rename-other", "rename-pass7", "TEACHER");
        String path = "/api/teaching/groups/" + group.id() + "/name";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"不应保存\"}"))
                .andExpect(status().isUnauthorized());
        for (String user : List.of("student", "rename-other")) {
            mvc.perform(post(path).with(httpBasic(user, user.equals("student") ? "test-student" : "rename-pass7"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"不应保存\"}"))
                    .andExpect(status().isForbidden());
        }
        assertThat(service.groups("teacher").get(0).rawName()).isEqualTo(group.name());
    }

    @Test void groupRenameChecksNameBoundariesBeforeWriting() {
        for (String invalid : List.of("", "  ", "班".repeat(101))) {
            assertThatThrownBy(() -> service.renameGroup(group.id(), "teacher", invalid))
                    .isInstanceOf(BusinessException.class);
            assertThat(service.groups("teacher").get(0).rawName()).isEqualTo(group.name());
        }
        for (String valid : List.of("班", "班".repeat(100))) {
            service.renameGroup(group.id(), "teacher", valid);
            assertThat(service.groups("teacher").get(0).rawName()).isEqualTo(valid);
        }
    }
    @Test void requestStatusTotalsAreScopedAndIndependentOfFiftyRowPages() {
        service.state(lesson, "teacher", "LIVE");
        var requests = new java.util.ArrayList<Teaching.Event>();
        for (int i = 0; i < 53; i++) { requests.add(send("student", "REQUEST", "QUESTION", null)); }
        send("teacher", "RESPONSE", "EXPLAIN", requests.get(0).id());
        send("teacher", "RESPONSE", "EXPLAIN", requests.get(1).id());
        var first = service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS);
        var second = service.snapshot(lesson, "student", 1, EventView.SELF_REQUESTS);
        assertThat(first.events()).hasSize(50);
        assertThat(second.events()).hasSize(3);
        assertThat(first.requestCounts()).containsExactlyInAnyOrder(new Teaching.Count("PENDING", 51), new Teaching.Count("RESPONDED", 2));
        assertThat(second.requestCounts()).isEqualTo(first.requestCounts());
        accounts.register("scope-peer", "peer-password");
        service.join("scope-peer", group.joinCode());
        send("scope-peer", "REQUEST", "QUESTION", null);
        assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS).requestCounts()).isEqualTo(first.requestCounts());
        assertThat(service.snapshot(lesson, "teacher", 0, EventView.REQUESTS).requestCounts()).contains(new Teaching.Count("PENDING", 52));
    }
    @BeforeEach void setup() {
        sql.update("DELETE FROM teaching_event WHERE parent_id IS NOT NULL");
        sql.update("DELETE FROM teaching_event");
        sql.update("DELETE FROM teaching_lesson");
        sql.update("DELETE FROM teaching_member");
        sql.update("DELETE FROM teaching_group");
        sql.update("DELETE FROM classroom");
        group = service.createGroup("teacher", "软件工程实践");
        service.join("student", group.joinCode());
        lesson = service.createLesson(group.id(), "teacher", "第1次 · 分层架构").id();
    }
    private Teaching.Submission input(String kind, String code, String parent) {
        return new Teaching.Submission(kind, code, "RESPONSE".equals(kind) ? "" : "分层架构", parent, UUID.randomUUID().toString());
    }
    private Teaching.Event send(String user, String kind, String code, String parent) {
        return service.submit(lesson, user, input(kind, code, parent));
    }
    private org.springframework.test.web.servlet.ResultActions postResponse(Teaching.Submission submission) throws Exception {
        return mvc.perform(post("/api/teaching/lessons/" + lesson + "/events")
                .with(httpBasic("teacher", "test-teacher"))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(submission)));
    }
    private record SubmissionOutcome(int status, String eventId) { }
    private List<SubmissionOutcome> simultaneousResponses(Teaching.Submission first, Teaching.Submission second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var readBeforeLock = new CountDownLatch(2);
        // Both transactions perform their first non-locking read before either may acquire the write lock.
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            readBeforeLock.countDown();
            if (!readBeforeLock.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("initial read deadline"); }
            return result;
        }).when(dao).lesson(eq(lesson), eq(false));
        var pool = Executors.newFixedThreadPool(2);
        try {
            var results = java.util.stream.Stream.of(first, second).map(submission -> pool.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("response start deadline"); }
                try {
                    return new SubmissionOutcome(200, service.submit(lesson, "teacher", submission).id());
                } catch (BusinessException e) {
                    return new SubmissionOutcome(e.status().value(), "");
                }
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
    @Test void respondedRequestRejectsNewKeysButRetainsHttpIdempotency() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "QUESTION", null);
        var original = input("RESPONSE", "LATER", request.id());
        var first = postResponse(original).andExpect(status().isOk()).andReturn();
        String responseId = json.readTree(first.getResponse().getContentAsString()).get("id").asText();
        assertThat(dao.event(request.id()).orElseThrow().state()).isEqualTo("RESPONDED");
        postResponse(input("RESPONSE", "LATER", request.id())).andExpect(status().isConflict());
        postResponse(input("RESPONSE", "EXPLAIN", request.id())).andExpect(status().isConflict());
        postResponse(new Teaching.Submission("RESPONSE", "EXPLAIN", "", request.id(), original.requestKey()))
                .andExpect(status().isConflict());
        postResponse(original).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(responseId));
        service.state(lesson, "teacher", "ENDED");
        service.state(lesson, "teacher", "ARCHIVED");
        postResponse(original).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(responseId));
        assertThat(dao.eventCount(lesson)).isEqualTo(2);
        assertThat(service.snapshot(lesson, "student", 0).responses().get(request.id()).id()).isEqualTo(responseId);
    }
    @Test void responseRequiresPendingRequestAndWritableLesson() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        for (String closedState : List.of("WITHDRAWN", "RESOLVED")) {
            var request = send("student", "REQUEST", "REPEAT", null);
            // RESOLVED is an old synthetic state: unsupported historical states must also remain read-only.
            dao.eventState(request.id(), closedState);
            postResponse(input("RESPONSE", "AGAIN", request.id())).andExpect(status().isConflict());
        }
        var atEnd = send("student", "REQUEST", "EXAMPLE", null);
        var archived = send("student", "REQUEST", "QUESTION", null);
        service.state(lesson, "teacher", "PAUSED");
        postResponse(input("RESPONSE", "EXAMPLE_NOW", atEnd.id())).andExpect(status().isConflict());
        service.state(lesson, "teacher", "ENDED");
        postResponse(input("RESPONSE", "EXAMPLE_NOW", atEnd.id())).andExpect(status().isOk());
        service.state(lesson, "teacher", "ARCHIVED");
        postResponse(input("RESPONSE", "LATER", archived.id())).andExpect(status().isConflict());
        assertThat(dao.eventCount(lesson)).isEqualTo(5);
        assertThat(dao.event(archived.id()).orElseThrow().state()).isEqualTo("PENDING");
        assertThat(service.report(lesson, "teacher").actions()).hasSize(1);
    }
    @Test @Timeout(30) void competingResponseKeysCommitOneResponse() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "QUESTION", null);
        var outcomes = simultaneousResponses(input("RESPONSE", "LATER", request.id()), input("RESPONSE", "EXPLAIN", request.id()));
        assertThat(outcomes).extracting(SubmissionOutcome::status).containsExactlyInAnyOrder(200, 409);
        assertThat(dao.eventCount(lesson)).isEqualTo(2);
        assertThat(dao.event(request.id()).orElseThrow().state()).isEqualTo("RESPONDED");
        assertThat(service.report(lesson, "teacher").actions()).hasSize(1);
        String savedId = outcomes.stream().filter(o -> o.status() == 200).findFirst().orElseThrow().eventId();
        assertThat(service.snapshot(lesson, "student", 0).responses().get(request.id()).id()).isEqualTo(savedId);
    }
    @Test @Timeout(30) void concurrentResponseRetriesReturnTheSameEvent() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "REPEAT", null);
        var submission = input("RESPONSE", "AGAIN", request.id());
        var outcomes = simultaneousResponses(submission, submission);
        assertThat(outcomes).extracting(SubmissionOutcome::status).containsExactly(200, 200);
        assertThat(outcomes.get(0).eventId()).isEqualTo(outcomes.get(1).eventId());
        assertThat(dao.eventCount(lesson)).isEqualTo(2);
        assertThat(dao.event(request.id()).orElseThrow().state()).isEqualTo("RESPONDED");
        assertThat(service.report(lesson, "teacher").actions()).hasSize(1);
    }
    @Test void historicalMultipleResponsesRemainReadableButCannotBeExtended() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "QUESTION", null);
        var first = send("teacher", "RESPONSE", "LATER", request.id());
        // A direct DAO fixture represents records saved before the single-response rule; no production data is changed.
        var historical = new Teaching.Event(UUID.randomUUID().toString(), lesson, "teacher", "RESPONSE", "EXPLAIN", "",
                request.id(), "RECORDED", java.time.Instant.now());
        dao.addEvent(historical, UUID.randomUUID().toString());
        assertThat(service.snapshot(lesson, "student", 0, EventView.MESSAGES).events())
                .extracting(Teaching.Event::id).containsExactly(historical.id(), first.id());
        assertThat(service.snapshot(lesson, "student", 0).responses().get(request.id()).id()).isEqualTo(historical.id());
        assertThat(service.report(lesson, "teacher").actions()).hasSize(2);
        postResponse(input("RESPONSE", "EXPLAIN", request.id())).andExpect(status().isConflict());
        assertThat(dao.eventCount(lesson)).isEqualTo(3);
    }
    @Test void typedResponsesRequireARequestAndDoNotRequireStudentResolution() {
        service.state(lesson, "teacher", "LIVE");
        var pairs = java.util.Map.of("REPEAT", "AGAIN", "SLOWER", "SLOWING", "EXAMPLE", "EXAMPLE_NOW", "QUESTION", "LATER");
        for (var pair : pairs.entrySet()) {
            var request = service.submit(lesson, "student", new Teaching.Submission("REQUEST", pair.getKey(),
                    "知".repeat(500), null, UUID.randomUUID().toString()));
            assertThatThrownBy(() -> service.submit(lesson, "student", new Teaching.Submission("REQUEST", pair.getKey(),
                    "知".repeat(501), null, UUID.randomUUID().toString()))).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.submit(lesson, "teacher", new Teaching.Submission("RESPONSE", pair.getValue(),
                    "不需要手动说明", request.id(), UUID.randomUUID().toString()))).isInstanceOf(BusinessException.class);
            var response = send("teacher", "RESPONSE", pair.getValue(), request.id());
            assertThat(dao.event(request.id()).orElseThrow().state()).isEqualTo("RESPONDED");
            assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS).responses().get(request.id()).id())
                    .isEqualTo(response.id());
        }
        var pending = send("student", "REQUEST", "QUESTION", null);
        assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS).events().getFirst().id()).isEqualTo(pending.id());
        assertThatThrownBy(() -> send("teacher", "RESPONSE", "LATER", null)).isInstanceOf(BusinessException.class);
        service.eventState(lesson, "student", pending.id(), "WITHDRAWN");
        service.eventState(lesson, "student", pending.id(), "WITHDRAWN");
        assertThatThrownBy(() -> send("teacher", "RESPONSE", "LATER", pending.id())).isInstanceOf(BusinessException.class);
    }
    @Test void notificationInboxIsScopedAndBounded() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var inbox = new edu.ustc.classroom.service.InteractionInbox(new edu.ustc.classroom.dao.InteractionInboxDao(sql));
        long start = inbox.read("student", -1).cursor();
        var request = send("student", "REQUEST", "QUESTION", null);
        assertThat(inbox.read("teacher", start).items()).hasSize(1);
        assertThat(inbox.read("student", start).items()).isEmpty();
        send("teacher", "RESPONSE", "LATER", request.id());
        for (int i = 0; i < 50; i++) {
            var nextRequest = send("student", "REQUEST", "QUESTION", null);
            send("teacher", "RESPONSE", "LATER", nextRequest.id());
        }
        var page = inbox.read("student", start);
        assertThat(page.items()).hasSize(50);
        assertThat(page.hasNext()).isTrue();
        assertThat(inbox.read("student", page.cursor()).items()).hasSize(1);
        assertThatThrownBy(() -> inbox.read("student", -2)).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/teaching/notifications").param("after", String.valueOf(start))
                .with(httpBasic("student", "test-student"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(50));
        service.removeMember(group.id(), "teacher", "student");
        assertThat(inbox.read("student", start).items()).isEmpty();
    }
    @Test void classDisplayNameIncludesItsCreatorRealName() {
        var owner = accounts.registerRealName("示例教师", "teacher-name8", true, RegistrationFixtures.issue(sql, "TEACHER"));
        service.createGroup(owner.username(), "数字信号处理");
        assertThat(service.groups(owner.username()).getFirst().name()).isEqualTo("数字信号处理（示例教师）");
    }
    @Test void uniqueKeyRaceReturnsExistingEvent() {
        service.state(lesson, "teacher", "LIVE");
        String key = UUID.randomUUID().toString();
        var existing = service.submit(lesson, "student", new Teaching.Submission("REQUEST", "REPEAT", "分层架构", null, key));
        // First duplicate lookup misses (lost race), the insert hits the unique key, the retry lookup finds the winner.
        doReturn(Optional.empty()).doCallRealMethod().when(dao).duplicate(anyLong(), anyString(), anyString());
        var raced = service.submit(lesson, "student", new Teaching.Submission("REQUEST", "REPEAT", "分层架构", null, key));
        assertThat(raced.id()).isEqualTo(existing.id());
    }
    @Test void fullEmojiLoopPreservesFeelingAndResponseStatus() {
        service.state(lesson, "teacher", "LIVE");
        service.topic(lesson, "teacher", "DAO与业务层");
        var feeling = send("student", "FEELING", "CONFUSED", null);
        var request = send("student", "REQUEST", "REPEAT", null);
        assertThatThrownBy(() -> send("teacher", "RESPONSE", "EXPLAIN", request.id())).isInstanceOf(BusinessException.class);
        send("teacher", "RESPONSE", "AGAIN", request.id());
        assertThat(dao.event(request.id()).orElseThrow().state()).isEqualTo("RESPONDED");
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "RESOLVED")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "PENDING")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "WITHDRAWN"))
                .isInstanceOf(BusinessException.class).hasMessage("仅未回应的请求可以撤回");
        var check = send("teacher", "CHECK", "UNDERSTANDING", null);
        var firstReply = input("ANSWER", "PARTIAL", check.id());
        var reply = service.submit(lesson, "student", firstReply);
        assertThat(service.submit(lesson, "student", firstReply).id()).isEqualTo(reply.id());
        assertThatThrownBy(() -> send("student", "ANSWER", "UNDERSTOOD", check.id()))
                .isInstanceOf(BusinessException.class).hasMessage("你已回复本轮检查");
        sql.update("UPDATE teaching_event SET created_at=? WHERE classroom_id=?",
                java.sql.Timestamp.from(java.time.Instant.now()), lesson);
        var report = service.report(lesson, "teacher");
        assertThat(report.checks().getFirst().participants()).isEqualTo(1);
        assertThat(report.checks().getFirst().answers()).containsExactly(new Teaching.Count("PARTIAL", 1));
        assertThat(report.feelings()).containsExactly(new Teaching.Count("CONFUSED", 1));
        assertThat(report.actions()).hasSize(1);
        assertThat(report.trend()).hasSize(1);
        assertThat(report.members()).isEqualTo(1);
        assertThat(service.snapshot(lesson, "student", 0).openChecks()).hasSize(1);
        assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS).repliedChecks())
                .containsExactly(check.id());
        assertThat(service.snapshot(lesson, "teacher", 0).repliedChecks()).isEmpty();
        service.eventState(lesson, "teacher", check.id(), "CLOSED");
        assertThatThrownBy(() -> send("student", "ANSWER", "UNCLEAR", check.id())).isInstanceOf(BusinessException.class);
        var pendingAtEnd = send("student", "REQUEST", "REPEAT", null);
        service.state(lesson, "teacher", "ENDED");
        assertThatThrownBy(() -> send("teacher", "RESPONSE", "AGAIN", request.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
        send("teacher", "RESPONSE", "AGAIN", pendingAtEnd.id());
        service.state(lesson, "teacher", "ARCHIVED");
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "PENDING")).isInstanceOf(BusinessException.class);
    }
    @Test void snapshotKeepsOpenChecksOutsideTheEventPageWithoutReadingFullHistory() {
        service.state(lesson, "teacher", "LIVE");
        var closed = send("teacher", "CHECK", "UNDERSTANDING", null);
        var open = send("teacher", "CHECK", "EXIT", null);
        for (int i = 0; i < 53; i++) { send("student", "FEELING", "ENGAGED", null); }
        var otherGroup = service.createGroup("teacher", "其他班级");
        long otherLesson = service.createLesson(otherGroup.id(), "teacher", "其他课堂").id();
        service.state(otherLesson, "teacher", "LIVE");
        service.submit(otherLesson, "teacher", new Teaching.Submission("CHECK", "UNDERSTANDING", "其他知识点", null,
                UUID.randomUUID().toString()));
        clearInvocations(dao);

        for (String user : List.of("student", "teacher")) {
            var snapshot = service.snapshot(lesson, user, 0);
            assertThat(snapshot.events()).hasSize(50).extracting(Teaching.Event::id).doesNotContain(open.id());
            assertThat(snapshot.openChecks()).extracting(Teaching.Event::id).containsExactly(open.id());
        }
        service.eventState(lesson, "teacher", open.id(), "CLOSED");
        assertThat(service.snapshot(lesson, "student", 0).openChecks()).isEmpty();
        verify(dao, never()).reportEvents(lesson);
        assertThat(service.report(lesson, "teacher").checks()).extracting(result -> result.check().id())
                .containsExactly(closed.id(), open.id());
    }
    @Test void membershipOwnershipAndLegacyRoutesCannotBypassScope() throws Exception {
        String other = "other-" + UUID.randomUUID().toString().substring(0, 8);
        accounts.registerTeacher(other, "other-password", RegistrationFixtures.issue(sql, "TEACHER"));
        assertThat(service.groups("student").getFirst().joinCode()).isEmpty();
        assertThat(service.groups(other)).isEmpty();
        assertThat(service.members(group.id(), "teacher")).hasSize(1);
        assertThatThrownBy(() -> service.members(group.id(), "student")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.report(lesson, other)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.report(lesson, "student")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.join("teacher", group.joinCode())).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/users").with(httpBasic("teacher", "test-teacher"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/classrooms/" + lesson + "/tasks").with(httpBasic(other, "other-password")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/classrooms/" + lesson + "/feedback").with(httpBasic("student", "test-student"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"emoji\":\"CONFUSED\"}"))
                .andExpect(status().isConflict());
        service.joining(group.id(), "teacher", false);
        service.join("student", group.joinCode());
        service.removeMember(group.id(), "teacher", "student");
        assertThatThrownBy(() -> service.join("student", group.joinCode())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.snapshot(lesson, "student", 0)).isInstanceOf(BusinessException.class);
        assertThat(accounts.loadUserByUsername("student")).isNotNull();
        service.joining(group.id(), "teacher", true);
        service.join("student", group.joinCode());
        assertThat(service.groups("student")).hasSize(1);
        assertThatThrownBy(() -> service.removeMember(group.id(), "teacher", "missing")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.joining(group.id(), "teacher", null)).isInstanceOf(BusinessException.class);
    }
    @Test void transitionsAndStudentRequestLifecycle() {
        assertThatThrownBy(() -> send("student", "FEELING", "ENGAGED", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.state(lesson, "teacher", "ARCHIVED")).isInstanceOf(BusinessException.class);
        service.state(lesson, "teacher", "LIVE");
        service.state(lesson, "teacher", "LIVE");
        service.state(lesson, "teacher", "PAUSED");
        assertThatThrownBy(() -> send("student", "REQUEST", "SLOWER", null)).isInstanceOf(BusinessException.class);
        long second = service.createLesson(group.id(), "teacher", "第2次").id();
        assertThatThrownBy(() -> service.state(second, "teacher", "LIVE")).isInstanceOf(BusinessException.class);
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "EXAMPLE", null);
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "RESOLVED")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "PENDING")).isInstanceOf(BusinessException.class);
        service.eventState(lesson, "student", request.id(), "WITHDRAWN");
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "PENDING")).isInstanceOf(BusinessException.class);
        var check = send("teacher", "CHECK", "UNDERSTANDING", null);
        send("teacher", "CHECK", "EXIT", null);
        assertThat(dao.event(check.id()).orElseThrow().state()).isEqualTo("CLOSED");
        service.state(lesson, "teacher", "PAUSED");
        service.state(lesson, "teacher", "ENDED");
        assertThat(service.snapshot(lesson, "student", 0).openChecks()).isEmpty();
        assertThatThrownBy(() -> service.topic(lesson, "teacher", "更改")).isInstanceOf(BusinessException.class);
        service.state(second, "teacher", "LIVE");
    }
    @Test void concurrentRetriesCreateOneEventAndConflictingReuseFails() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var submission = input("FEELING", "ENGAGED", null);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = pool.invokeAll(java.util.stream.IntStream.range(0, 4)
                    .<java.util.concurrent.Callable<Teaching.Event>>mapToObj(i -> () -> service.submit(lesson, "student", submission)).toList());
            assertThat(results.stream().map(f -> {
                try { return f.get().id(); }
                catch (Exception e) { throw new IllegalStateException(e); }
            }).distinct().count()).isEqualTo(1);
        }
        assertThat(dao.eventCount(lesson)).isEqualTo(1);
        assertThatThrownBy(() -> service.submit(lesson, "student", new Teaching.Submission("FEELING", "BORED", "",
                null, submission.requestKey()))).isInstanceOf(BusinessException.class);
        service.state(lesson, "teacher", "ENDED");
        assertThat(service.submit(lesson, "student", submission).code()).isEqualTo("ENGAGED");
    }
    @Test @Timeout(30) void simultaneousRepliesFromOneStudentKeepOnlyTheFirst() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var check = send("teacher", "CHECK", "UNDERSTANDING", null);
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var pending = List.of("PARTIAL", "UNDERSTOOD").stream().map(code -> pool.submit(() -> {
                ready.countDown();
                if (!ready.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("reply workers did not start"); }
                try {
                    return send("student", "ANSWER", code, check.id()).code();
                } catch (BusinessException duplicate) {
                    assertThat(duplicate).hasMessage("你已回复本轮检查");
                    return "";
                }
            })).toList();
            var accepted = new java.util.ArrayList<String>();
            for (var attempt : pending) {
                var reply = attempt.get(10, TimeUnit.SECONDS);
                if (!reply.isEmpty()) { accepted.add(reply); }
            }
            assertThat(accepted).hasSize(1);
            var result = service.report(lesson, "teacher").checks().getFirst();
            assertThat(result.participants()).isEqualTo(1);
            assertThat(result.answers()).containsExactly(new Teaching.Count(accepted.getFirst(), 1));
        }
    }
    @Test void validatesInputsAndPrivateResponses() {
        assertThatThrownBy(() -> service.createGroup("student", "bad")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.createGroup("teacher", " ")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.join("student", "missing")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.snapshot(lesson, "student", -1)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.lessons("missing", "teacher")).isInstanceOf(BusinessException.class);
        service.state(lesson, "teacher", "LIVE");
        for (var bad : List.of(input("FEELING", "FAKE", null), input("ANSWER", "UNCLEAR", null),
                input("FEELING", "CONFUSED", "missing"), new Teaching.Submission("CHECK", "UNDERSTANDING", "", null, "12345678"),
                new Teaching.Submission("FEELING", "BORED", "", null, "?"))) {
            assertThatThrownBy(() -> service.submit(lesson, "CHECK".equals(bad.kind()) ? "teacher" : "student", bad))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> send("teacher", "FEELING", "CONFUSED", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> send("student", "RESPONSE", "SEEN", null)).isInstanceOf(BusinessException.class);
        for (String code : List.of("REPEAT", "SLOWER", "EXAMPLE", "QUESTION")) {
            assertThatThrownBy(() -> service.submit(lesson, "student",
                    new Teaching.Submission("REQUEST", code, "", null, "empty-request-" + code)))
                    .isInstanceOf(BusinessException.class);
        }
        for (String note : List.of("", "   ")) {
            assertThatThrownBy(() -> service.submit(lesson, "student",
                    new Teaching.Submission("REQUEST", "QUESTION", note, null, "empty-question-note")))
                    .isInstanceOf(BusinessException.class);
        }
        var request = send("student", "REQUEST", "QUESTION", null);
        assertThatThrownBy(() -> service.submit(lesson, "teacher",
                new Teaching.Submission("RESPONSE", "ANSWER", "", request.id(), "empty-answer-test")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.eventState(lesson, "student", request.id(), "FAKE")).isInstanceOf(BusinessException.class);
        String peer = "peer-" + UUID.randomUUID().toString().substring(0, 8);
        accounts.register(peer, "peer-password");
        service.join(peer, group.joinCode());
        send("teacher", "RESPONSE", "EXPLAIN", request.id());
        assertThat(service.snapshot(lesson, peer, 0).events()).isEmpty();
        assertThat(service.snapshot(lesson, "student", 0).events()).hasSize(2);
    }
    @Test void linkedEventsCannotCrossLessonOrTargetAnotherResponse() {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "REPEAT", null);
        var response = send("teacher", "RESPONSE", "AGAIN", request.id());
        service.state(lesson, "teacher", "ENDED");
        long otherLesson = service.createLesson(group.id(), "teacher", "第2次 · 接口契约").id();
        service.state(otherLesson, "teacher", "LIVE");
        assertThatThrownBy(() -> service.submit(otherLesson, "teacher",
                new Teaching.Submission("RESPONSE", "SEEN", "", request.id(), UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.submit(otherLesson, "student",
                new Teaching.Submission("ANSWER", "PARTIAL", "", request.id(), UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.submit(lesson, "teacher",
                new Teaching.Submission("RESPONSE", "SEEN", "", response.id(), UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class);
    }
    @Test void teacherViewsSeparateRequestsAndOwnRepliesBeforePagination() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        var firstRequest = send("student", "REQUEST", "REPEAT", null);
        var firstReply = send("teacher", "RESPONSE", "AGAIN", firstRequest.id());
        for (int i = 0; i < 50; i++) {
            var nextRequest = send("student", "REQUEST", "EXAMPLE", null);
            send("teacher", "RESPONSE", "EXAMPLE_NOW", nextRequest.id());
            send("student", "FEELING", "CONFUSED", null);
        }
        send("teacher", "CHECK", "UNDERSTANDING", null);
        var requests = service.snapshot(lesson, "teacher", 0, EventView.REQUESTS);
        assertThat(requests.hasNext()).isTrue();
        assertThat(requests.events()).hasSize(50).allMatch(e -> "REQUEST".equals(e.kind()));
        assertThat(requests.pendingTotal()).isZero();
        assertThat(requests.pendingRequests()).isEmpty();
        assertThat(service.snapshot(lesson, "teacher", 1, EventView.REQUESTS).events())
                .extracting(Teaching.Event::id).containsExactly(firstRequest.id());
        var sent = service.snapshot(lesson, "teacher", 0, EventView.SENT);
        assertThat(sent.hasNext()).isTrue();
        assertThat(sent.events()).hasSize(50).allMatch(e -> "RESPONSE".equals(e.kind()) && "teacher".equals(e.author()));
        assertThat(service.snapshot(lesson, "teacher", 1, EventView.SENT).events())
                .extracting(Teaching.Event::id).containsExactly(firstReply.id());
        for (var view : List.of(EventView.REQUESTS, EventView.SENT)) {
            mvc.perform(get("/api/teaching/lessons/" + lesson).param("view", view.name())
                    .with(httpBasic("student", "test-student"))).andExpect(status().isForbidden());
        }
    }
    @Test void teacherRequestInboxOrdersPendingWorkBeforeCompletedHistory() {
        service.state(lesson, "teacher", "LIVE");
        var pending = java.util.stream.IntStream.range(0, 4)
                .mapToObj(i -> send("student", "REQUEST", "REPEAT", null)).toList();
        var completed = send("student", "REQUEST", "EXAMPLE", null);
        send("teacher", "RESPONSE", "EXAMPLE_NOW", completed.id());

        var snapshot = service.snapshot(lesson, "teacher", 0, EventView.REQUESTS);
        var requests = snapshot.events();

        assertThat(requests).extracting(Teaching.Event::id)
                .startsWith(pending.getLast().id())
                .contains(completed.id());
        assertThat(requests.get(0).state()).isEqualTo("PENDING");
        assertThat(snapshot.pendingTotal()).isEqualTo(4);
        assertThat(snapshot.pendingRequests()).extracting(Teaching.Event::id)
                .containsExactly(pending.get(3).id(), pending.get(2).id(), pending.get(1).id());
    }
    @Test void filteredPaginationIsNotDisplacedByOtherEventKinds() {
        service.state(lesson, "teacher", "LIVE");
        var request = send("student", "REQUEST", "QUESTION", null);
        var oldestMessage = send("teacher", "RESPONSE", "EXPLAIN", request.id());
        for (int i = 0; i < 50; i++) {
            var nextRequest = send("student", "REQUEST", "QUESTION", null);
            send("teacher", "RESPONSE", "EXPLAIN", nextRequest.id());
        }
        var oldestHistory = send("student", "FEELING", "CONFUSED", null);
        for (int i = 0; i < 50; i++) { send("student", "FEELING", "ENGAGED", null); }
        var messages = service.snapshot(lesson, "student", 0, EventView.MESSAGES);
        assertThat(messages.events()).hasSize(50).allMatch(e -> "RESPONSE".equals(e.kind()));
        assertThat(messages.hasNext()).isTrue();
        var messagesNext = service.snapshot(lesson, "student", 1, EventView.MESSAGES);
        assertThat(messagesNext.events()).extracting(Teaching.Event::id).containsExactly(oldestMessage.id());
        assertThat(messagesNext.hasNext()).isFalse();
        assertThat(messagesNext.page()).isEqualTo(1);
        var history = service.snapshot(lesson, "student", 0, EventView.HISTORY);
        assertThat(history.events()).hasSize(50).allMatch(e -> "student".equals(e.author()));
        assertThat(history.hasNext()).isTrue();
        var historyNext = service.snapshot(lesson, "student", 1, EventView.HISTORY);
        assertThat(historyNext.events()).hasSize(50).allMatch(e -> "student".equals(e.author()));
        assertThat(historyNext.events().getFirst().id()).isEqualTo(oldestHistory.id());
        assertThat(historyNext.hasNext()).isTrue();
        var historyLast = service.snapshot(lesson, "student", 2, EventView.HISTORY);
        assertThat(historyLast.events()).hasSize(2).allMatch(e -> "REQUEST".equals(e.kind()));
        assertThat(historyLast.events().getLast().id()).isEqualTo(request.id());
        assertThat(historyLast.hasNext()).isFalse();
        assertThat(service.snapshot(lesson, "student", 3, EventView.HISTORY).events()).isEmpty();
        assertThat(service.snapshot(lesson, "student", 0).hasNext()).isTrue();
        assertThat(service.snapshot(lesson, "student", 400, EventView.HISTORY).hasNext()).isFalse();
    }
    @Test void viewsKeepPersonalRepliesAndHistoryScopedAndValidateHttpArguments() throws Exception {
        service.state(lesson, "teacher", "LIVE");
        String peer = "peer-" + UUID.randomUUID().toString().substring(0, 8);
        accounts.register(peer, "peer-password");
        service.join(peer, group.joinCode());
        var request = send("student", "REQUEST", "REPEAT", null);
        var feeling = send("student", "FEELING", "CONFUSED", null);
        var peerFeeling = send(peer, "FEELING", "ENGAGED", null);
        var personalReply = send("teacher", "RESPONSE", "AGAIN", request.id());
        var peerRequest = send(peer, "REQUEST", "QUESTION", null);
        var peerReply = send("teacher", "RESPONSE", "LATER", peerRequest.id());
        var check = send("teacher", "CHECK", "UNDERSTANDING", null);
        var answer = send("student", "ANSWER", "PARTIAL", check.id());
        assertThat(service.snapshot(lesson, "student", 0, EventView.MESSAGES).events())
                .extracting(Teaching.Event::id).containsExactly(personalReply.id());
        assertThat(service.snapshot(lesson, peer, 0, EventView.MESSAGES).events())
                .extracting(Teaching.Event::id).containsExactly(peerReply.id());
        assertThat(service.snapshot(lesson, peer, 0, EventView.HISTORY).events())
                .extracting(Teaching.Event::id).containsExactly(peerRequest.id(), peerFeeling.id());
        assertThat(service.snapshot(lesson, "student", 0, EventView.HISTORY).events())
                .extracting(Teaching.Event::id).containsExactly(answer.id(), feeling.id(), request.id());
        assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_FEELINGS).events())
                .extracting(Teaching.Event::id).containsExactly(feeling.id());
        assertThat(service.snapshot(lesson, "student", 0, EventView.SELF_REQUESTS).events())
                .extracting(Teaching.Event::id).containsExactly(request.id());
        assertThat(service.snapshot(lesson, peer, 0, EventView.SELF_REQUESTS).events()).extracting(Teaching.Event::id).containsExactly(peerRequest.id());
        assertThat(service.snapshot(lesson, "teacher", 0, EventView.HISTORY).events())
                .extracting(Teaching.Event::id).containsExactly(check.id(), peerReply.id(), personalReply.id());
        assertThat(service.snapshot(lesson, "student", 0, EventView.MESSAGES).openChecks())
                .extracting(Teaching.Event::id).containsExactly(check.id());
        mvc.perform(get("/api/teaching/lessons/" + lesson).param("view", "MESSAGES")
                .with(httpBasic("student", "test-student"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(1)).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/teaching/lessons/" + lesson).with(httpBasic("student", "test-student")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.events.length()").value(5));
        mvc.perform(get("/api/teaching/lessons/" + lesson).param("view", "UNKNOWN")
                .with(httpBasic("student", "test-student"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/teaching/lessons/" + lesson).param("view", "HISTORY").param("page", "401")
                .with(httpBasic("student", "test-student"))).andExpect(status().isBadRequest());
        assertThatThrownBy(() -> service.snapshot(lesson, "student", 0, null)).isInstanceOf(BusinessException.class);
        service.removeMember(group.id(), "teacher", "student");
        for (var view : EventView.values()) {
            assertThatThrownBy(() -> service.snapshot(lesson, "student", 0, view)).isInstanceOf(BusinessException.class);
        }
    }
    @Test void adminRegistrationAndDateStatisticsAreScopedAndMeasured() throws Exception {
        String admin = "admin-" + UUID.randomUUID().toString().substring(0, 8);
        assertThatThrownBy(() -> accounts.registerAdministrator(admin, "admin-password", "bad"))
                .isInstanceOf(BusinessException.class);
        accounts.registerAdministrator(admin, "admin-password", RegistrationFixtures.issue(sql, "ADMIN"));
        assertThat(accounts.loadUserByUsername(admin).role()).isEqualTo("ADMIN");
        mvc.perform(get("/admin/login")).andExpect(status().isOk());
        mvc.perform(get("/admin/register")).andExpect(status().isOk());
        mvc.perform(post("/logout").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user(admin).roles("ADMIN")).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/login?logout"));
        mvc.perform(get("/admin").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("teacher").roles("TEACHER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/users").with(httpBasic(admin, "admin-password"))).andExpect(status().isOk());
        service.state(lesson, "teacher", "LIVE");
        var request = service.submit(lesson, "student", new Teaching.Submission("REQUEST", "QUESTION", "=1+1", null, "export-formula"));
        send("student", "FEELING", "ENGAGED", null);
        send("student", "FEELING", "CONFUSED", null);
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        var result = statistics.statistics(admin, day, day, "FEELING", 0);
        assertThat(result.total()).isEqualTo(2);
        assertThat(result.participants()).isEqualTo(1);
        assertThat(result.hourly().stream().mapToLong(edu.ustc.classroom.service.EmojiStatisticsService.Hour::count).sum()).isEqualTo(2);
        assertThat(result.distribution()).hasSize(2);
        assertThat(statistics.statistics("teacher", day, day, "FEELING", 1).records()).isEmpty();
        assertThat(statistics.export(admin, day, day, "REQUEST")).contains("'=1+1", request.id());
        assertThat(statistics.statistics(admin, day.minusDays(2), day.minusDays(1), "FEELING", 0).total()).isZero();
        assertThatThrownBy(() -> statistics.statistics("student", day, day, "FEELING", 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics(admin, day.minusDays(32), day, "FEELING", 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics(admin, day, day, "INVALID", 0)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics(admin, day, day, "FEELING", -1)).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/teaching/statistics").param("from", day.toString()).param("to", day.toString())
                .with(httpBasic(admin, "admin-password"))).andExpect(status().isOk());
        mvc.perform(get("/api/teaching/statistics/export").param("from", day.toString()).param("to", day.toString())
                .with(httpBasic(admin, "admin-password"))).andExpect(status().isOk());
    }
}
