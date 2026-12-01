package edu.ustc.classroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.ustc.classroom.dao.InteractionInboxDao;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.InteractionInbox;
import edu.ustc.classroom.service.TeachingService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:inbox-catchup;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}",
        "app.teacher-password=test-teacher", "app.student-password=test-student", "app.ai-token=test-ai",
        "app.worker-enabled=false", "app.media-dir=./target/inbox-media"})
@AutoConfigureMockMvc
class InteractionInboxIntegrationTest {
    @Autowired TeachingService teaching;
    @Autowired AccountService accounts;
    @Autowired InteractionInbox inbox;
    @Autowired InteractionInboxDao dao;
    @Autowired MockMvc mvc;
    private String teacher;
    private String student;
    private Teaching.Group group;
    private long lesson;

    @BeforeEach void prepare() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        teacher = "inbox-t-" + suffix;
        student = "inbox-s-" + suffix;
        accounts.bootstrap(teacher, "fixture-pass8", "TEACHER");
        accounts.bootstrap(student, "fixture-pass8", "STUDENT");
        group = teaching.createGroup(teacher, "消息核对班级");
        teaching.join(student, group.joinCode());
        lesson = teaching.createLesson(group.id(), teacher, "消息核对课堂").id();
        teaching.state(lesson, teacher, "LIVE");
    }

    private Teaching.Event request() {
        return teaching.submit(lesson, student, new Teaching.Submission("REQUEST", "REPEAT", "接口职责", null,
                UUID.randomUUID().toString()));
    }

    private void respond(Teaching.Event request) {
        teaching.submit(lesson, teacher, new Teaching.Submission("RESPONSE", "AGAIN", "", request.id(),
                UUID.randomUUID().toString()));
    }

    @Test void firstTeacherReadCanCatchPendingRequestsWithoutChangingTheDefaultBaseline() throws Exception {
        var pending = request();
        var responded = request();
        respond(responded);
        var withdrawn = request();
        teaching.eventState(lesson, student, withdrawn.id(), "WITHDRAWN");
        assertThat(inbox.read(teacher, -1).items()).isEmpty();
        var first = inbox.read(teacher, -1, true);
        assertThat(first.items()).hasSize(1);
        assertThat(first.items().getFirst().lessonId()).isEqualTo(pending.lessonId());
        assertThat(first.items().getFirst().kind()).isEqualTo("REQUEST");
        assertThat(first.cursor()).isEqualTo(first.items().getFirst().sequence());
        assertThat(inbox.read(teacher, first.cursor(), true).items()).isEmpty();
        assertThat(inbox.read(student, -1, true).items()).isEmpty();
        mvc.perform(get("/api/teaching/notifications").param("after", "-1").param("catchUpPending", "true")
                .with(httpBasic(teacher, "fixture-pass8"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test void catchUpIsOrderedBoundedAndDoesNotLoseRequestsCreatedAfterItsCutoff() {
        for (int i = 0; i < 51; i++) { request(); }
        long cutoff = dao.latestSequence();
        request();
        var first = inbox.read(teacher, -1, true);
        assertThat(first.items()).hasSize(50);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.items().stream().map(Teaching.Notice::sequence).toList()).isSorted().doesNotHaveDuplicates();
        assertThat(dao.pendingThrough(teacher, cutoff)).hasSize(51);
        var next = inbox.read(teacher, first.cursor());
        assertThat(next.items()).hasSize(2);
        assertThat(next.hasNext()).isFalse();
        assertThat(next.items().getFirst().sequence()).isGreaterThan(first.cursor());
        assertThat(inbox.read(teacher, next.cursor()).items()).isEmpty();
        assertThat(inbox.read("teacher", -1, true).items()).isEmpty();
    }

    @Test void returningTeacherDoesNotReplayRequestsHandledOrMadeUnavailableElsewhere() {
        long baseline = inbox.read(teacher, -1).cursor();
        var pending = request();
        assertThat(inbox.read(teacher, baseline).items()).hasSize(1);
        respond(pending);
        assertThat(inbox.read(teacher, baseline).items()).isEmpty();
        request();
        teaching.removeMember(group.id(), teacher, student);
        assertThat(inbox.read(teacher, -1, true).items()).isEmpty();
        assertThat(inbox.read(teacher, baseline).items()).isEmpty();
        teaching.join(student, group.joinCode());
        assertThat(inbox.read(teacher, baseline).items()).hasSize(1);
        teaching.state(lesson, teacher, "ENDED");
        assertThat(inbox.read(teacher, -1, true).items()).isEmpty();
        assertThat(inbox.read(teacher, baseline).items()).isEmpty();
    }

    @Test void studentsReceiveCurrentClassroomRemindersWithoutChangingTheLegacyFeed() {
        var started = inbox.read(student, -1, false, true);
        assertThat(started.items()).extracting(Teaching.Notice::code).containsExactly("LIVE");
        assertThat(inbox.read(student, -1).items()).isEmpty();
        assertThat(inbox.read(teacher, -1, false, true).items()).isEmpty();
        String key = UUID.randomUUID().toString();
        var check = teaching.submit(lesson, teacher, new Teaching.Submission("CHECK", "UNDERSTANDING", "接口职责", null, key));
        var reply = inbox.read(student, started.cursor(), false, true);
        assertThat(reply.items()).extracting(Teaching.Notice::code).containsExactly("UNDERSTANDING");
        assertThat(inbox.read(student, started.cursor()).items()).isEmpty();
        teaching.submit(lesson, student, new Teaching.Submission("ANSWER", "UNDERSTOOD", "", check.id(), UUID.randomUUID().toString()));
        assertThat(inbox.read(student, started.cursor(), false, true).items()).isEmpty();
        teaching.submit(lesson, teacher, new Teaching.Submission("CHECK", "EXIT", "本节课的理解程度", null, UUID.randomUUID().toString()));
        assertThat(inbox.read(student, reply.cursor(), false, true).items()).extracting(Teaching.Notice::code).containsExactly("EXIT");
        assertThat(teaching.snapshot(lesson, teacher, 0).events()).noneMatch(event -> "LESSON".equals(event.kind()));
        teaching.removeMember(group.id(), teacher, student);
        assertThat(inbox.read(student, reply.cursor(), false, true).items()).isEmpty();
    }
}
