package edu.ustc.classroom;

import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.CombinedStatisticsService;
import edu.ustc.classroom.service.TeachingService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:combined-statistics;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false"})
@AutoConfigureMockMvc
class CombinedStatisticsIntegrationTest {
    @Autowired CombinedStatisticsService statistics;
    @Autowired TeachingService teaching;
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    private Teaching.Group group;
    private long lesson;
    private String course;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Shanghai"));
    @BeforeEach void prepare() {
        sql.update("DELETE FROM erased_teaching_count");
        sql.update("DELETE FROM teaching_event WHERE parent_id IS NOT NULL");
        for (String table : List.of("teaching_event", "teaching_lesson", "teaching_member", "teaching_group", "teaching_course")) {
            sql.update("DELETE FROM " + table);
        }
        if (sql.queryForObject("SELECT COUNT(*) FROM user_account WHERE username='planner'", Long.class) == 0) {
            accounts.registerAdministrator("planner", "planner-pass8", RegistrationFixtures.issue(sql, "ADMIN"));
            accounts.registerTeacher("course-peer", "peer-pass8", RegistrationFixtures.issue(sql, "TEACHER"));
        }
        group = teaching.createGroup("teacher", "软件工程课程班");
        teaching.join("student", group.joinCode());
        lesson = teaching.createLesson(group.id(), "teacher", "设计与测试").id();
        course = historicalCourse("teacher", "软件工程");
        sql.update("INSERT INTO course_lesson (classroom_id,course_id) VALUES (?,?)", lesson, course);
    }
    private String historicalCourse(String owner, String name) {
        String id = UUID.randomUUID().toString();
        sql.update("INSERT INTO teaching_course (id,name,owner_name,request_key,created_at) VALUES (?,?,?,?,?)",
                id, name, owner, UUID.randomUUID().toString(), Timestamp.from(Instant.now()));
        return id;
    }
    @Test void combinedStatisticsAndCsvHaveSameCourseClassTimeAndAnonymousScope() {
        teaching.state(lesson, "teacher", "LIVE");
        teaching.submit(lesson, "student", new Teaching.Submission("FEELING", "ENGAGED", "", null, UUID.randomUUID().toString()));
        var otherGroup = teaching.createGroup("course-peer", "其他班");
        teaching.join("student", otherGroup.joinCode());
        long otherLesson = teaching.createLesson(otherGroup.id(), "course-peer", "另一课堂").id();
        teaching.state(otherLesson, "course-peer", "LIVE");
        teaching.submit(otherLesson, "student", new Teaching.Submission("FEELING", "BORED", "", null, UUID.randomUUID().toString()));
        sql.update("INSERT INTO erased_teaching_count VALUES (?,?,?,?,?,?,?,?)", "a".repeat(64), lesson, "FEELING", "CONFUSED", "RECORDED", "",
                Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MINUTES)), 3);
        var stats = statistics.statistics("teacher", TODAY, TODAY, course, group.id(), "FEELING");
        assertThat(stats.total()).isEqualTo(4);
        assertThat(stats.anonymousTotal()).isEqualTo(3);
        assertThat(stats.participants()).isEqualTo(1);
        assertThat(stats.buckets()).hasSize(2);
        String csv = statistics.export("teacher", TODAY, TODAY, course, group.id(), "FEELING");
        assertThat(csv).contains("CONFUSED\",3,3").contains("ENGAGED\",1,0").doesNotContain("BORED");
        assertThat(statistics.statistics("planner", TODAY, TODAY, null, null, "FEELING").total()).isEqualTo(5);
        assertThat(statistics.statistics("teacher", TODAY.minusDays(1), TODAY.minusDays(1), null, null, "FEELING").total()).isZero();
        assertThatThrownBy(() -> statistics.statistics("course-peer", TODAY, TODAY, course, null, "FEELING")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics("course-peer", TODAY, TODAY, null, group.id(), "FEELING")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics("teacher", TODAY, TODAY, null, null, "invalid")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> statistics.statistics("teacher", TODAY, TODAY.plusDays(31), null, null, "FEELING")).isInstanceOf(BusinessException.class);
    }
    @Test void administratorUsesOneStatisticsPageAndScopedEventDetails() throws Exception {
        teaching.state(lesson, "teacher", "LIVE");
        teaching.submit(lesson, "student", new Teaching.Submission("FEELING", "ENGAGED", "", null, UUID.randomUUID().toString()));
        var other = teaching.createGroup("course-peer", "跨班验证");
        teaching.join("student", other.joinCode());
        long otherLesson = teaching.createLesson(other.id(), "course-peer", "另一课堂").id();
        teaching.state(otherLesson, "course-peer", "LIVE");
        teaching.submit(otherLesson, "student", new Teaching.Submission("FEELING", "BORED", "", null, UUID.randomUUID().toString()));
        var admin = user("planner").roles("ADMIN");
        var teacher = user("teacher").roles("TEACHER");
        mvc.perform(get("/statistics").with(admin)).andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/combined-statistics"));
        mvc.perform(get("/combined-statistics").with(admin)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("事件明细")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("href=\"/statistics\""))));
        mvc.perform(get("/combined-statistics").with(teacher)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("事件明细"))));
        mvc.perform(get("/ui/teaching/statistics").with(teacher)
                .param("from", TODAY.toString()).param("to", TODAY.toString())).andExpect(status().isForbidden());
        mvc.perform(get("/ui/teaching/statistics").with(admin).param("from", TODAY.toString()).param("to", TODAY.toString())
                .param("groupId", group.id()).param("courseId", course)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.records[0].code").value("ENGAGED"));
        mvc.perform(get("/ui/teaching/statistics/export").with(admin).param("from", TODAY.toString()).param("to", TODAY.toString())
                .param("groupId", group.id())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("ENGAGED"),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("BORED")))));
    }
    @Test void statisticsOptionsAndExportsFollowTheUserRole() throws Exception {
        var peerGroup = teaching.createGroup("course-peer", "其他教师的班级");
        String peerCourse = historicalCourse("course-peer", "其他教师的课程");
        mvc.perform(get("/api/combined-statistics/courses")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/combined-statistics/courses").with(httpBasic("student", "test-student")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/combined-statistics/courses").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.contains(course)));
        mvc.perform(get("/api/combined-statistics/courses").with(httpBasic("planner", "planner-pass8")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.containsInAnyOrder(course, peerCourse)));
        mvc.perform(get("/ui/combined-statistics/groups").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.contains(group.id())));
        mvc.perform(get("/ui/combined-statistics/groups").with(user("planner").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.containsInAnyOrder(group.id(), peerGroup.id())));
        mvc.perform(get("/ui/combined-statistics").with(user("teacher").roles("TEACHER"))
                .param("from", TODAY.toString()).param("to", TODAY.toString()).param("courseId", peerCourse))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/combined-statistics/export").with(httpBasic("teacher", "test-teacher"))
                .param("from", TODAY.toString()).param("to", TODAY.toString()).param("groupId", peerGroup.id()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/ui/combined-statistics/export").with(user("planner").roles("ADMIN"))
                .param("from", TODAY.toString()).param("to", TODAY.toString()).param("groupId", peerGroup.id()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("date,kind,code,count,anonymous_count")));
    }

    @Test void filtersUseExistingClassroomsAndApplyTheSameScopeToTotalsDetailsAndExports() throws Exception {
        var peer = teaching.createGroup("course-peer", "其他教师的班级");
        teaching.join("student", peer.joinCode());
        long otherLesson = teaching.createLesson(peer.id(), "course-peer", "未归入旧课程").id();
        teaching.state(lesson, "teacher", "LIVE");
        teaching.state(otherLesson, "course-peer", "LIVE");
        teaching.submit(lesson, "student", new Teaching.Submission("FEELING", "ENGAGED", "", null, UUID.randomUUID().toString()));
        teaching.submit(otherLesson, "student", new Teaching.Submission("FEELING", "BORED", "", null, UUID.randomUUID().toString()));
        sql.update("INSERT INTO erased_teaching_count VALUES (?,?,?,?,?,?,?,?)", "b".repeat(64), otherLesson, "FEELING",
                "CONFUSED", "RECORDED", "", Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MINUTES)), 2);
        var admin = user("planner").roles("ADMIN");
        var teacher = user("teacher").roles("TEACHER");
        mvc.perform(get("/ui/combined-statistics/lessons").with(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("未归入旧课程"));
        mvc.perform(get("/ui/combined-statistics/lessons").with(teacher)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name").value(org.hamcrest.Matchers.contains("设计与测试")));
        for (String path : List.of("/ui/combined-statistics", "/ui/teaching/statistics")) {
            mvc.perform(get(path).with(admin).param("from", TODAY.toString()).param("to", TODAY.toString())
                    .param("teacher", "course-peer").param("lessonId", Long.toString(otherLesson)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
            mvc.perform(get(path + "/export").with(admin).param("from", TODAY.toString()).param("to", TODAY.toString())
                    .param("teacher", "course-peer").param("lessonId", Long.toString(otherLesson)))
                    .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("BORED")))
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("ENGAGED"))));
        }
        for (String filter : List.of("lessonId", "teacher")) {
            mvc.perform(get("/ui/combined-statistics").with(teacher).param("from", TODAY.toString()).param("to", TODAY.toString())
                    .param(filter, filter.equals("teacher") ? "course-peer" : Long.toString(otherLesson)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test void schedulingReadAndWriteRoutesHaveBeenRemoved() throws Exception {
        for (String path : List.of("/courses", "/lessons", "/plans", "/statistics", "/statistics.csv",
                "/lessons/" + lesson + "/plan", "/lessons/" + lesson + "/eligible")) {
            mvc.perform(get("/api/planning" + path).with(httpBasic("planner", "planner-pass8")))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/ui/planning" + path).with(user("planner").roles("ADMIN")))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(post("/api/planning/courses").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/planning/lessons/" + lesson + "/course").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/planning/lessons/" + lesson + "/plan").with(httpBasic("planner", "planner-pass8")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/ui/combined-statistics/courses").with(user("teacher").roles("TEACHER")).with(csrf()))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test void oldAndroidContextIsEmptyAndCurrentClassMembershipControlsAccess() throws Exception {
        String path = "/api/planning/lessons/" + lesson + "/context";
        mvc.perform(get(path).with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk()).andExpect(content().json("{}"));
        mvc.perform(get(path).with(httpBasic("course-peer", "peer-pass8"))).andExpect(status().isForbidden());

        Instant plannedStart = Instant.now().plus(1, ChronoUnit.DAYS);
        sql.update("INSERT INTO lesson_plan (classroom_id,starts_at,ends_at,request_key,payload_digest,version) VALUES (?,?,?,?,?,?)",
                lesson, Timestamp.from(plannedStart), Timestamp.from(plannedStart.plus(1, ChronoUnit.HOURS)),
                UUID.randomUUID().toString(), "c".repeat(64), 0);
        mvc.perform(get(path).with(httpBasic("student", "test-student")))
                .andExpect(status().isOk()).andExpect(content().json("{}"));
        teaching.state(lesson, "teacher", "LIVE");
        teaching.submit(lesson, "student",
                new Teaching.Submission("FEELING", "ENGAGED", "", null, UUID.randomUUID().toString()));
        teaching.removeMember(group.id(), "teacher", "student");
        mvc.perform(get(path).with(httpBasic("student", "test-student"))).andExpect(status().isForbidden());
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM lesson_plan WHERE classroom_id=?", Long.class, lesson)).isEqualTo(1);
    }

    @Test void accountNavigationKeepsStatisticsWithoutScheduling() throws Exception {
        for (String role : List.of("TEACHER", "ADMIN")) {
            mvc.perform(get("/account").with(user(role.equals("ADMIN") ? "planner" : "teacher").roles(role)))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                            org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("href=\"/planning\""))))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(
                            org.hamcrest.Matchers.containsString("href=\"/combined-statistics\"")));
            mvc.perform(get("/planning").with(user(role.equals("ADMIN") ? "planner" : "teacher").roles(role)))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/webjars/echarts/5.6.0/dist/echarts.min.js"))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=31536000")));
        mvc.perform(get("/assets/tabler/1.5.0/tabler.min.css"))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")));
        mvc.perform(get("/account").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
    }
}
