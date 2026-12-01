package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ustc.classroom.dao.EmojiDao;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.ClassroomService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=${TEACHING_TEST_DB_URL:jdbc:h2:mem:accounts;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${TEACHING_TEST_DB_USER:sa}", "spring.datasource.password=${TEACHING_TEST_DB_PASSWORD:}", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.teacher-invitation-key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        "app.media-dir=./target/account-media",
        "app.login-throttle.base-seconds=10"})
@AutoConfigureMockMvc
class AccountIntegrationTest {
    @Test
    void anonymousLoginHelpHasRealContactAndPublicClipboardScript() throws Exception {
        for (String path : List.of("/login", "/admin/login")) {
            String page = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(page).contains("mailto:yunyunj2@163.com", "data-copy-support", "class=\"password-help\"");
            assertThat(page.indexOf("id=\"password-help\""))
                    .isGreaterThan(page.indexOf("class=\"auth-links\""))
                    .isLessThan(page.indexOf("class=\"filing-footer\""));
            assertThat(page).contains("href=\"https://beian.miit.gov.cn/\"", "rel=\"noopener noreferrer\"");
            if ("/login".equals(path)) {
                assertThat(page.indexOf("href=\"/downloads/guanke.apk\""))
                        .isGreaterThan(page.indexOf("</main>"))
                        .isLessThan(page.indexOf("class=\"filing-footer\""));
            } else {
                assertThat(page).doesNotContain("/downloads/guanke.apk");
            }
        }
        mvc.perform(get("/auth-tools.js")).andExpect(status().isOk());
    }

    @Test
    void bothInvitationFormsAllowVisibleNativePasteWithoutLeakingCodes() throws Exception {
        for (String path : List.of("/register", "/admin/register")) {
            String page = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(page).contains("name=\"invitation\" type=\"text\"", "maxlength=\"256\"")
                    .doesNotContain("data-paste-invitation", "test-teacher-invitation-only", "test-administrator-invitation-only");
        }
    }

    @Test
    void malformedSupportAddressCannotInjectMailParameters() {
        assertThatThrownBy(() -> new edu.ustc.classroom.web.WebController(accounts, "a@example.com?bcc=b@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new edu.ustc.classroom.web.WebController(accounts, "a@example.com\r\nBcc:b@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    AccountService accounts;
    @Autowired
    ClassroomService classrooms;
    @Autowired
    EmojiDao emojiDao;
    @Autowired
    JdbcTemplate database;
    @Autowired
    PasswordEncoder encoder;

    @BeforeEach
    void reset() {
        database.update("DELETE FROM access_token");
        database.update("DELETE FROM user_account WHERE username NOT IN ('teacher', 'student')");
        database.update("DELETE FROM feedback");
        database.update("DELETE FROM classroom");
    }
    private String body(Object value) throws Exception { return mapper.writeValueAsString(value); }
    @Test void namedWebRegistrationRotatesSessionAndSignsInWithTheVerifiedRole() throws Exception {
        var start = mvc.perform(get("/register")).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) start.getRequest().getSession(false);
        mvc.perform(post("/register/teacher-invitation").session(session).with(csrf())
                .param("invitation", RegistrationFixtures.issue(database, "TEACHER"))).andExpect(status().is3xxRedirection());
        String priorId = session.getId();
        mvc.perform(post("/register/account").session(session).param("username", "chosen-web-teacher")
                .param("realName", "同名教师").param("password", "teacher-pass8").param("confirmPassword", "teacher-pass8"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/register/account").session(session).with(csrf()).param("username", "chosen-web-teacher")
                .param("realName", "同名教师").param("password", "teacher-pass8").param("confirmPassword", "teacher-pass8"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/studio"));
        assertThat(session.getId()).isNotEqualTo(priorId);
        mvc.perform(get("/ui/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("chosen-web-teacher")).andExpect(jsonPath("$.role").value("TEACHER"));
        mvc.perform(get("/studio").session(session)).andExpect(status().isOk());
    }
    @Test void rememberedTokensExpireAndLogoutOnlyRevokesTheCurrentDevice() throws Exception {
        Instant before = Instant.now();
        var remembered = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "student", "password", "test-student", "rememberMe", true))))
                .andExpect(status().isOk()).andReturn().getResponse();
        var json = mapper.readTree(remembered.getContentAsString());
        long lifetime = java.time.Duration.between(before, Instant.parse(json.get("expiresAt").asText())).toSeconds();
        assertThat(lifetime).isBetween(604799L, 604805L);
        String first = json.get("token").asText();
        String second = login("student", "test-student");
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + first)).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + first)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + second)).andExpect(status().isOk());
        database.update("UPDATE access_token SET expires_at=? WHERE username='student'", java.sql.Timestamp.from(before.minusSeconds(1)));
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + second)).andExpect(status().isUnauthorized());
    }
    @Test void administratorResetRequiresReauthenticationAndForcesPasswordRenewal() throws Exception {
        accounts.registerAdministrator("reset-admin", "operator-pass8", RegistrationFixtures.issue(database, "ADMIN"));
        accounts.registerTeacher("reset-teacher", "teacher-old8", RegistrationFixtures.issue(database, "TEACHER"));
        String previous = login("reset-teacher", "teacher-old8");
        var login = mvc.perform(post("/login").with(csrf()).param("username", "reset-teacher").param("password", "teacher-old8"))
                .andReturn();
        var web = (MockHttpSession) login.getRequest().getSession(false);
        var reset = Map.of("operatorPassword", "operator-pass8", "temporaryPassword", "temporary-pass8", "identityConfirmed", true);
        mvc.perform(post("/api/users/reset-teacher/password-reset").with(httpBasic("teacher", "test-teacher"))
                .contentType(MediaType.APPLICATION_JSON).content(body(reset))).andExpect(status().isForbidden());
        mvc.perform(post("/api/users/reset-teacher/password-reset").with(httpBasic("reset-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("operatorPassword", "wrong-password", "temporaryPassword", "temporary-pass8", "identityConfirmed", true))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users/reset-teacher/password-reset").with(httpBasic("reset-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("operatorPassword", "operator-pass8", "temporaryPassword", "temporary-pass8", "identityConfirmed", false))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/ui/users/reset-teacher/password-reset").with(httpBasic("reset-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON).content(body(reset))).andExpect(status().isForbidden());
        mvc.perform(post("/api/users/reset-teacher/password-reset").with(httpBasic("reset-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON).content(body(reset))).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + previous)).andExpect(status().isUnauthorized());
        mvc.perform(get("/account").session(web)).andExpect(status().is3xxRedirection());
        String temporary = login("reset-teacher", "temporary-pass8");
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + temporary)).andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordChangeRequired").value(true));
        mvc.perform(get("/api/teaching/groups").header("Authorization", "Bearer " + temporary)).andExpect(status().isForbidden());
        mvc.perform(get("/api/teaching/groups").with(httpBasic("reset-teacher", "temporary-pass8"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/me/password").header("Authorization", "Bearer " + temporary).contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("oldPassword", "temporary-pass8", "newPassword", "renewed-pass8")))).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + temporary)).andExpect(status().isUnauthorized());
        String renewed = login("reset-teacher", "renewed-pass8");
        mvc.perform(get("/api/teaching/groups").header("Authorization", "Bearer " + renewed)).andExpect(status().isOk());
        assertThat(database.queryForObject("SELECT count(*) FROM account_audit WHERE subject='reset-teacher' AND action='PASSWORD_RESET'", Integer.class)).isEqualTo(1);
    }
    @Test void explicitLoginNamesKeepRealNamesSeparateAndOldRegistrationCompatible() throws Exception {
        for (String username : List.of("juice", "juice02")) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("username", username, "realName", "同名同学", "password", "secure-name9", "role", "TEACHER"))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value(username))
                    .andExpect(jsonPath("$.realName").value("同名同学"))
                    .andExpect(jsonPath("$.password").doesNotExist());
            assertThat(accounts.login(username.toUpperCase(java.util.Locale.ROOT), "secure-name9").role()).isEqualTo("STUDENT");
            assertThat(accounts.displayName(username)).isEqualTo("同名同学");
        }
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "juice", "realName", "不能覆盖", "password", "another-name9"))))
                .andExpect(status().isConflict());
        assertThat(accounts.login("juice", "secure-name9").realName()).isEqualTo("同名同学");
        assertThat(accounts.login("student", "test-student").role()).isEqualTo("STUDENT");
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "old-script", "password", "secure-name9"))))
                .andExpect(status().isCreated());
    }
    @Test void explicitTeacherRegistrationStillRequiresAnInvitation() throws Exception {
        String validCode = RegistrationFixtures.issue(database, "TEACHER");
        for (String invitation : List.of("", "invalid", "test-teacher-invitation-only", validCode)) {
            var action = mvc.perform(post("/api/auth/register-teacher").contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("username", "named-teacher", "realName", "同名同学",
                            "password", "teacher-name9", "invitation", invitation))));
            if (invitation.equals(validCode)) {
                action.andExpect(status().isCreated()).andExpect(jsonPath("$.username").value("named-teacher"));
            } else {
                action.andExpect(status().isForbidden());
                assertThat(database.queryForObject("SELECT count(*) FROM user_account WHERE username='named-teacher'", Integer.class)).isZero();
            }
        }
        assertThat(accounts.login("named-teacher", "teacher-name9").role()).isEqualTo("TEACHER");
    }
    @Test void explicitRegistrationRejectsInvalidBoundariesWithoutCreatingAccounts() throws Exception {
        for (String username : List.of("ab", "a".repeat(41), "Upper", "bad@name", "")) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("username", username, "realName", "同学", "password", "secure-name9"))))
                    .andExpect(status().isBadRequest());
        }
        for (String name : List.of("", "张".repeat(41), "<script>")) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("username", "no-partial-user", "realName", name, "password", "secure-name9"))))
                    .andExpect(status().isBadRequest());
        }
        assertThat(database.queryForObject("SELECT count(*) FROM user_account", Integer.class)).isEqualTo(2);
        for (var entry : Map.of("abc", "张", "a".repeat(40), "张".repeat(40)).entrySet()) {
            mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("username", entry.getKey(), "realName", entry.getValue(), "password", "secure-name9"))))
                    .andExpect(status().isCreated());
        }
    }
    @Test void concurrentExplicitNameRegistrationHasOneWinnerAndNoOverwrite() throws Exception {
        Callable<Integer> register = () -> mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "same-named-user", "realName", "同名学生", "password", "secure-name9"))))
                .andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(register, register));
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(database.queryForObject("SELECT count(*) FROM user_account WHERE username='same-named-user'", Integer.class)).isEqualTo(1);
        assertThat(accounts.login("same-named-user", "secure-name9").realName()).isEqualTo("同名学生");
    }
    @Test void realNamesMayRepeatButGeneratedLoginAccountsStaySeparate() throws Exception {
        var first = accounts.registerRealName("张同学", "secure-name9", false, null);
        var second = accounts.registerRealName("张同学", "secure-name8", false, null);
        assertThat(first.username()).isNotEqualTo(second.username());
        assertThat(accounts.login(first.username(), "secure-name9").realName()).isEqualTo("张同学");
        assertThat(accounts.login(second.username(), "secure-name8").realName()).isEqualTo("张同学");
        assertThatThrownBy(() -> accounts.registerRealName(" ", "secure-name9", false, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.registerRealName("张".repeat(41), "secure-name9", false, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.registerRealName("张老师", "secure-name9", true, "invalid")).isInstanceOf(BusinessException.class);
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("realName", "同名学生", "password", "secure-name9"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").isNotEmpty())
                .andExpect(jsonPath("$.realName").value("同名学生"));
        mvc.perform(post("/api/me/password/verify").with(httpBasic(first.username(), "secure-name9"))
                .contentType(MediaType.APPLICATION_JSON).content(body(Map.of("currentPassword", "secure-name9"))))
                .andExpect(status().isOk());
    }
    @Test
    void operatorManagesStudentAccessWithoutLeakingSecretsOrChangingAdministrators() throws Exception {
        mvc.perform(post("/api/users").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "managed-student", "password", "student-secret"))))
                .andExpect(status().isOk());
        var principal = accounts.loadUserByUsername("managed-student");
        String token = login("managed-student", "student-secret");
        mvc.perform(get("/api/users?query=managed").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].enabled").value(true))
                .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
        mvc.perform(get("/api/users").with(httpBasic("student", "test-student")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/users/managed-student/state").with(httpBasic("student", "test-student"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/users/managed-student/state").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                    .andExpect(status().isOk());
        }
        assertThat(accounts.isCurrent(principal)).isFalse();
        assertThat(database.queryForObject("SELECT credential_version FROM user_account WHERE username='managed-student'",
                Long.class)).isEqualTo(1L);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").with(httpBasic("managed-student", "student-secret"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "managed-student", "password", "student-secret"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/users/managed-student/state").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        assertThat(login("managed-student", "student-secret")).isNotEqualTo(token);
        assertThat(accounts.isCurrent(principal)).isFalse();
        accounts.bootstrap("another-admin", "operator-pass8", "ADMIN");
        mvc.perform(post("/api/users/another-admin/state").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
    }
    @Test
    void administratorsCanSuspendTeachersWithoutChangingTheirClassrooms() throws Exception {
        accounts.bootstrap("state-admin", "operator-pass8", "ADMIN");
        accounts.registerNamedUser("state-teacher", "测试教师", "teacher-pass8", true, RegistrationFixtures.issue(database, "TEACHER"));
        var token = login("state-teacher", "teacher-pass8");
        var web = (MockHttpSession) mvc.perform(post("/login").with(csrf()).param("username", "state-teacher")
                .param("password", "teacher-pass8")).andReturn().getRequest().getSession(false);
        database.update("INSERT INTO teaching_group (id,name,owner_name,join_code,joining_open,created_at) VALUES (?,?,?,?,?,?)",
                "teacher-state-group", "测试班级", "state-teacher", "STATE_TEST", true, java.sql.Timestamp.from(Instant.now()));
        String endpoint = "/api/users/state-teacher/state";
        mvc.perform(post(endpoint).with(httpBasic("teacher", "test-teacher"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isForbidden());
        mvc.perform(post(endpoint).with(httpBasic("state-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/studio").session(web)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .redirectedUrl("/login?expired"));
        assertThat(database.queryForObject("SELECT owner_name FROM teaching_group WHERE id='teacher-state-group'", String.class))
                .isEqualTo("state-teacher");
        mvc.perform(post(endpoint).with(httpBasic("state-admin", "operator-pass8"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}")).andExpect(status().isOk());
        assertThat(login("state-teacher", "teacher-pass8")).isNotEqualTo(token);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }
    @Test
    void teacherInvitationsCanBeIssuedAndRevokedOnlyByAdministrators() throws Exception {
        accounts.bootstrap("invite-admin", "operator-pass8", "ADMIN");
        accounts.bootstrap("invite-other", "operator-pass8", "ADMIN");
        String endpoint = "/api/users/teacher-invitations";
        mvc.perform(post(endpoint).with(httpBasic("teacher", "test-teacher"))).andExpect(status().isForbidden());
        mvc.perform(post("/ui/users/teacher-invitations").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("invite-admin").roles("ADMIN"))).andExpect(status().isForbidden());
        var response = mvc.perform(post(endpoint).with(httpBasic("invite-admin", "operator-pass8")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse();
        var issued = mapper.readTree(response.getContentAsString());
        String code = issued.get("code").asText(), id = issued.get("id").asText();
        assertThat(code).matches("[A-Za-z0-9_-]{16}");
        assertThat(database.queryForObject("SELECT digest FROM registration_code WHERE id=?", String.class, id))
                .hasSize(64).doesNotContain(code);
        var listed = mvc.perform(get(endpoint).with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].status").value(org.hamcrest.Matchers.contains("ACTIVE")))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].copyable").value(org.hamcrest.Matchers.contains(true)))
                .andReturn().getResponse().getContentAsString();
        assertThat(listed).doesNotContain(code, "digest");
        mvc.perform(get(endpoint).with(httpBasic("invite-other", "operator-pass8"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].copyable").value(org.hamcrest.Matchers.contains(false)));
        String reveal = endpoint + "/" + id + "/reveal";
        mvc.perform(post(reveal).with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value(code));
        mvc.perform(post(reveal).with(httpBasic("invite-other", "operator-pass8"))).andExpect(status().isConflict());
        mvc.perform(post(reveal).with(httpBasic("teacher", "test-teacher"))).andExpect(status().isForbidden());
        mvc.perform(post("/ui/users/teacher-invitations/" + id + "/reveal")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("invite-admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post("/ui/users/teacher-invitations/" + id + "/reveal").with(csrf())
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("invite-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code));
        String legacyCode = RegistrationFixtures.issue(database, "TEACHER");
        String legacyId = legacyCode.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5");
        database.update("UPDATE registration_code SET issued_by=? WHERE id=?", "invite-admin", legacyId);
        mvc.perform(get(endpoint).with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + legacyId + "')].status").value(org.hamcrest.Matchers.contains("ACTIVE")))
                .andExpect(jsonPath("$[?(@.id == '" + legacyId + "')].copyable").value(org.hamcrest.Matchers.contains(false)));
        accounts.validateTeacherInvitation(legacyCode);
        assertThatThrownBy(() -> accounts.validateAdminInvitation(code)).isInstanceOf(BusinessException.class);
        accounts.validateTeacherInvitation(code);
        mvc.perform(post(endpoint + "/" + id + "/revoke").with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isOk());
        mvc.perform(post(reveal).with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isConflict());
        assertThatThrownBy(() -> accounts.registerTeacher("revoked-teacher", "teacher-pass8", code)).isInstanceOf(BusinessException.class);
        String usedCode = RegistrationFixtures.issue(database, "TEACHER");
        accounts.registerTeacher("used-invite-teacher", "teacher-pass8", usedCode);
        RegistrationFixtures.issue(database, "TEACHER", Instant.now().minusSeconds(1));
        mvc.perform(get(endpoint).with(httpBasic("invite-admin", "operator-pass8"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].status").value(org.hamcrest.Matchers.contains("REVOKED")))
                .andExpect(jsonPath("$[*].status").value(org.hamcrest.Matchers.hasItems("USED", "EXPIRED")));
    }
    @Test
    void teacherInvitationPastedWithInvisibleEdgesCanBeVerifiedAndUsedOnce() throws Exception {
        String code = RegistrationFixtures.issue(database, "TEACHER");
        String pasted = "\u200B\u00A0 " + code + "\u3000\uFEFF";
        var session = new MockHttpSession();
        mvc.perform(post("/register/teacher-invitation").session(session).with(csrf()).param("invitation", pasted))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register/account"));
        mvc.perform(post("/api/auth/validate-teacher-invitation").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("invitation", pasted))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/validate-teacher-invitation").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("invitation", code.substring(0, 8) + " " + code.substring(8)))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/register/account").session(session).with(csrf()).param("username", "pasted-invite")
                        .param("realName", "测试教师").param("password", "teacher-password")
                        .param("confirmPassword", "teacher-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/studio"));
        assertThat(accounts.loadUserByUsername("pasted-invite").role()).isEqualTo("TEACHER");
        assertThatThrownBy(() -> accounts.validateTeacherInvitation(code)).isInstanceOf(BusinessException.class);
    }
    @Test
    void registrationCodesExpireAndCanBeRedeemedOnlyOnceEvenConcurrently() throws Exception {
        String expired = RegistrationFixtures.issue(database, "TEACHER", Instant.now().minusSeconds(1));
        assertThatThrownBy(() -> accounts.validateTeacherInvitation(expired)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.registerTeacher("expired-teacher", "teacher-pass8", expired)).isInstanceOf(BusinessException.class);
        String code = RegistrationFixtures.issue(database, "TEACHER");
        assertThatThrownBy(() -> accounts.registerTeacher("invalid-pass-teacher", "bad", code)).isInstanceOf(BusinessException.class);
        accounts.validateTeacherInvitation(code);
        var gate = new java.util.concurrent.CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = List.of("invite-race-a", "invite-race-b").stream().<Callable<Boolean>>map(name -> () -> {
                gate.await();
                try {
                    accounts.registerTeacher(name, "teacher-pass8", code);
                    return true;
                } catch (BusinessException expected) {
                    assertThat(expected.status().value()).isEqualTo(403);
                    return false;
                }
            }).map(pool::submit).toList();
            gate.countDown();
            assertThat(List.of(attempts.getFirst().get(), attempts.getLast().get())).containsExactlyInAnyOrder(true, false);
        }
        String adminCode = RegistrationFixtures.issue(database, "ADMIN");
        assertThatThrownBy(() -> accounts.validateTeacherInvitation(adminCode)).isInstanceOf(BusinessException.class);
        accounts.registerAdministrator("consume-admin", "operator-pass8", adminCode);
        assertThatThrownBy(() -> accounts.registerAdministrator("replay-admin", "operator-pass8", adminCode)).isInstanceOf(BusinessException.class);
    }
    @Test
    void managementValidatesBoundariesAndWebRequiresCsrf() throws Exception {
        for (String query : List.of("?page=-1", "?page=10001", "?query=" + "a".repeat(41))) {
            mvc.perform(get("/api/users" + query).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN")))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/users?page=1").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/api/users/missing/state").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/users/student/state").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/users").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("operator").roles("TEACHER", "ADMIN"))).andExpect(status().isOk());
        mvc.perform(post("/ui/users/student/state")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("operator").roles("TEACHER", "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
    }
    @Test
    void feedbackPreservesSubmissionRoleAndHelpDoesNotReplaceConfusion() throws Exception {
        var room = classrooms.create("Feedback semantics", 40);
        var confused = classrooms.submit(room.getId(), "student", "CONFUSED");
        var help = classrooms.submit(room.getId(), "student", "NEED_HELP");
        var teacher = classrooms.submit(room.getId(), "teacher", "ENGAGED");
        var unknown = classrooms.submit(room.getId(), "legacy-test-fixture", "ENGAGED");
        assertThat(confused.getAuthorRole()).isEqualTo("STUDENT");
        assertThat(help.getAuthorRole()).isEqualTo("STUDENT");
        assertThat(teacher.getAuthorRole()).isEqualTo("TEACHER");
        assertThat(unknown.getAuthorRole()).isEqualTo("UNKNOWN");
        assertThat(classrooms.history("student", 0, 20).items()).hasSize(2);
        mvc.perform(get("/api/me").with(httpBasic("teacher", "test-teacher")))
                .andExpect(jsonPath("$.role").value("TEACHER"));
        mvc.perform(get("/api/classrooms/" + room.getId() + "/export").with(httpBasic("teacher", "test-teacher")))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .content().string(org.hamcrest.Matchers.containsString("RECORDED,\"TEACHER\"")));
    }
    private String login(String user, String password) throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", user, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString()).get("token").asText();
    }
    @Test
    void registrationCannotEscalateAndTokenIsStoredAsDigest() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "alice", "password", "alice-password", "role", "TEACHER"))))
                .andExpect(status().isCreated());
        assertThat(database.queryForObject("SELECT role FROM user_account WHERE username='alice'", String.class))
                .isEqualTo("STUDENT");
        String hash = database.queryForObject("SELECT password_hash FROM user_account WHERE username='alice'", String.class);
        assertThat(hash).isNotEqualTo("alice-password");
        assertThat(encoder.matches("alice-password", hash)).isTrue();
        String token = login("alice", "alice-password");
        assertThat(database.queryForObject("SELECT digest FROM access_token WHERE username='alice'", String.class))
                .hasSize(64).isNotEqualTo(token);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(post("/api/classrooms").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"forbidden\",\"expectedStudents\":40}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Bearer malformed")).andExpect(status().isUnauthorized());
    }
    @Test
    void concurrentRegistrationHasOneWinner() throws Exception {
        Callable<Integer> register = () -> mvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "same-user", "password", "same-password"))))
                .andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var responses = pool.invokeAll(List.of(register, register));
            assertThat(List.of(responses.get(0).get(), responses.get(1).get())).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(database.queryForObject("SELECT count(*) FROM user_account WHERE username='same-user'", Integer.class))
                .isEqualTo(1);
    }
    @Test
    void currentPasswordPrecheckIsPrivateAndDoesNotGrantAChange() throws Exception {
        accounts.registerTeacher("verify-person", "old-password", RegistrationFixtures.issue(database, "TEACHER"));
        var web = mvc.perform(post("/login").with(csrf()).param("username", "verify-person")
                .param("password", "old-password")).andReturn();
        var session = (MockHttpSession) web.getRequest().getSession(false);
        String hash = database.queryForObject("SELECT password_hash FROM user_account WHERE username='verify-person'", String.class);
        mvc.perform(post("/ui/me/password/verify").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("currentPassword", "old-password")))).andExpect(status().is3xxRedirection());
        mvc.perform(post("/ui/me/password/verify").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("currentPassword", "old-password")))).andExpect(status().isForbidden());
        for (String password : List.of("wrong-password", "x", "a".repeat(65))) {
            mvc.perform(post("/ui/me/password/verify").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content(body(Map.of("currentPassword", password)))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("当前密码错误，请重新输入"));
        }
        mvc.perform(post("/ui/me/password/verify").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("currentPassword", "old-password")))).andExpect(status().isOk());
        assertThat(database.queryForObject("SELECT password_hash FROM user_account WHERE username='verify-person'", String.class))
                .isEqualTo(hash);
        mvc.perform(get("/account").session(session)).andExpect(status().isOk());
        mvc.perform(post("/ui/me/password").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("oldPassword", "wrong-password", "newPassword", "new-password"))))
                .andExpect(status().isBadRequest());
        assertThat(database.queryForObject("SELECT password_hash FROM user_account WHERE username='verify-person'", String.class))
                .isEqualTo(hash);
    }
    @Test
    void currentPasswordGuessingIsThrottledAcrossPrecheckAndFinalWrite() throws Exception {
        accounts.registerTeacher("verify-throttle", "old-password", RegistrationFixtures.issue(database, "TEACHER"));
        var principal = accounts.loadUserByUsername("verify-throttle");
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> accounts.verifyCurrentPassword("verify-throttle", "wrong-password"))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("当前密码错误");
        }
        assertThatThrownBy(() -> accounts.verifyCurrentPassword("verify-throttle", "old-password"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("尝试过于频繁");
        assertThatThrownBy(() -> accounts.changePassword("verify-throttle", "old-password", "new-password"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("尝试过于频繁");
        assertThat(accounts.isCurrent(principal)).isTrue();
        login("verify-throttle", "old-password");
    }
    @Test
    void passwordChangeInvalidatesTokensBasicAndEveryWebSession() throws Exception {
        accounts.registerTeacher("alice", "old-password", RegistrationFixtures.issue(database, "TEACHER"));
        String token = login("alice", "old-password");
        var web = mvc.perform(post("/login").with(csrf()).param("username", "alice").param("password", "old-password"))
                .andExpect(status().is3xxRedirection()).andReturn();
        var session = (MockHttpSession) web.getRequest().getSession(false);
        mvc.perform(get("/account").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/me/password").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("oldPassword", "wrong-password", "newPassword", "new-password"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/me/password").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("oldPassword", "old-password", "newPassword", "new-password"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").with(httpBasic("alice", "old-password"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/account").session(session)).andExpect(status().is3xxRedirection());
        assertThat(session.isInvalid()).isTrue();
        String fresh = login("alice", "new-password");
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + fresh)).andExpect(status().isOk());
        accounts.bootstrap("alice", "ignored-password", "STUDENT");
        assertThat(accounts.loadUserByUsername("alice").role()).isEqualTo("TEACHER");
        login("alice", "new-password");
    }
    @Test
    void historyIsPrivatePagedAndStableWhenTimestampsTie() throws Exception {
        accounts.register("alice", "alice-password");
        accounts.register("bob", "bob-password");
        Long room = classrooms.create("History", 30).getId();
        var first = classrooms.submit(room, "alice", "ENGAGED");
        var second = classrooms.submit(room, "alice", "CONFUSED");
        classrooms.submit(room, "bob", "BORED");
        database.update("UPDATE feedback SET created_at=?", java.sql.Timestamp.from(Instant.parse("2026-09-05T10:00:00Z")));
        String token = login("alice", "alice-password");
        mvc.perform(get("/api/me/feedback?page=0&size=1&username=bob").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(second.getId()))
                .andExpect(jsonPath("$.items[0].username").value("alice")).andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/me/feedback?page=1&size=1").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(first.getId()))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/me/feedback?size=51").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
        assertThatThrownBy(() -> classrooms.history("alice", -1, 20)).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/classrooms/" + room + "/feedback").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }
    @Test
    void daoCrudPreservesIdentityAndMissingRowsAreExplicit() {
        Long room = classrooms.create("DAO", 30).getId();
        var item = classrooms.submit(room, "student", "ENGAGED");
        var updated = emojiDao.update(item.getId(), "CONFUSED").orElseThrow();
        assertThat(updated.getUsername()).isEqualTo("student");
        assertThat(updated.getClassroomId()).isEqualTo(room);
        assertThat(emojiDao.findById(item.getId()).orElseThrow().getEmoji()).isEqualTo("CONFUSED");
        assertThatThrownBy(() -> emojiDao.add(updated))
                .isInstanceOf(org.springframework.dao.InvalidDataAccessApiUsageException.class);
        assertThat(emojiDao.deleteById(item.getId())).isTrue();
        assertThat(emojiDao.deleteById(item.getId())).isFalse();
        assertThat(emojiDao.update(item.getId(), "BORED")).isEmpty();
        assertThat(emojiDao.findById(item.getId())).isEmpty();
    }
    @Test
    void credentialValidationAndExpiryAreEnforced() throws Exception {
        assertThatThrownBy(() -> accounts.register("!", "valid-password")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("Alice", "valid-pass1")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "short")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "abcdefg")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "abcdefghijklmnoqr1")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "abcdefgh")).isInstanceOf(BusinessException.class);
        accounts.register("edge8", "abcdefg1");
        accounts.register("edge16", "abcdefghijklmno1");
        accounts.bootstrap("legacy-user", "legacy-password-over-sixteen", "STUDENT");
        login("legacy-user", "legacy-password-over-sixteen");
        assertThatThrownBy(() -> accounts.register("alice", "中".repeat(25))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "password123")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.register("alice", "aaaaaaaa")).isInstanceOf(BusinessException.class);
        accounts.register("alice", "alice-password");
        assertThatThrownBy(() -> accounts.register("alice", "another-password")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.login("nobody", "wrong-password")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.login("alice", "wrong-password")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> accounts.changePassword("alice", "alice-password", "alice-password"))
                .isInstanceOf(BusinessException.class);
        String expired = login("alice", "alice-password");
        database.update("UPDATE access_token SET expires_at=?", java.sql.Timestamp.from(Instant.now().minusSeconds(60)));
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + expired)).andExpect(status().isUnauthorized());
        for (int index = 0; index < 8; index++) {
            accounts.login("alice", "alice-password");
        }
        assertThatThrownBy(() -> accounts.login("alice", "alice-password")).isInstanceOf(BusinessException.class);
        accounts.logout(null);
    }
    @Test
    void adminRegistrationRequiresItsOwnVerifiedSession() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/admin/register").session(session)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model()
                        .attribute("stage", "ADMIN_INVITATION"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("name=\"username\""))));
        mvc.perform(get("/admin/register/account").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/register"));
        mvc.perform(post("/admin/register").session(session).with(csrf()).param("username", "web-admin")
                        .param("password", "admin-password").param("confirmPassword", "admin-password")
                        .param("invitation", RegistrationFixtures.issue(database, "ADMIN")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/register"));
        mvc.perform(post("/admin/register/invitation").session(session)
                        .param("invitation", RegistrationFixtures.issue(database, "ADMIN"))).andExpect(status().isForbidden());
        for (String code : List.of("wrong", "", "x".repeat(257), "test-teacher-invitation-only")) {
            mvc.perform(post("/admin/register/invitation").session(session).with(csrf()).param("invitation", code))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model()
                            .attribute("stage", "ADMIN_INVITATION"));
            assertThat(session.getAttribute("adminInvitation")).isNull();
        }
        String originalId = session.getId();
        mvc.perform(post("/admin/register/invitation").session(session).with(csrf())
                        .param("invitation", RegistrationFixtures.issue(database, "ADMIN")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/register/account"));
        assertThat(session.getId()).isNotEqualTo(originalId);
        mvc.perform(get("/admin/register/account").session(session)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model().attribute("stage", "ADMIN_ACCOUNT"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("name=\"invitation\""))));
        mvc.perform(get("/register/account").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register"));
        mvc.perform(post("/admin/register/account").session(session).with(csrf()).param("username", "web-admin")
                        .param("password", "admin-password").param("confirmPassword", "wrong-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model().attributeExists("error"));
        assertThat(database.queryForObject("SELECT COUNT(*) FROM user_account WHERE username='web-admin'", Integer.class)).isZero();
        mvc.perform(post("/admin/register/account").session(session).with(csrf()).param("username", "web-admin")
                        .param("password", "admin-password").param("confirmPassword", "admin-password").param("role", "STUDENT"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/login?registered"));
        assertThat(accounts.loadUserByUsername("web-admin").role()).isEqualTo("ADMIN");
        assertThat(session.getAttribute("adminInvitation")).isNull();
        mvc.perform(get("/admin/register/account").session(session))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/register"));
    }
    @Test
    void registrationGrantsAreRoleBoundAndFinalWriteRechecksInvitation() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(post("/register/teacher-invitation").session(session).with(csrf())
                .param("invitation", RegistrationFixtures.issue(database, "TEACHER"))).andExpect(status().is3xxRedirection());
        mvc.perform(post("/admin/register/account").session(session).with(csrf()).param("username", "wrong-role")
                        .param("password", "admin-password").param("confirmPassword", "admin-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/admin/register"));
        session.setAttribute("registrationRole", "ADMIN");
        session.setAttribute("adminInvitation", "no-longer-valid");
        mvc.perform(post("/admin/register/account").session(session).with(csrf()).param("username", "wrong-role")
                        .param("password", "admin-password").param("confirmPassword", "admin-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model().attributeExists("error"));
        assertThat(database.queryForObject("SELECT COUNT(*) FROM user_account WHERE username='wrong-role'", Integer.class)).isZero();
        mvc.perform(get("/admin/register").session(session)).andExpect(status().isOk());
        assertThat(session.getAttribute("teacherInvitation")).isNull();
        assertThat(session.getAttribute("adminInvitation")).isNull();
    }
    @Test
    void registrationAndAccountPagesUseCsrf() throws Exception {
        mvc.perform(get("/register")).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.model().attribute("stage", "INVITATION"));
        var unverified = new MockHttpSession();
        unverified.setAttribute("registrationRole", "STUDENT");
        mvc.perform(get("/register/account").session(unverified))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register"));
        mvc.perform(post("/register/account").session(unverified).with(csrf()).param("username", "bypass-user")
                        .param("password", "web-password").param("confirmPassword", "web-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register"));
        mvc.perform(get("/login")).andExpect(status().isOk());
        mvc.perform(post("/register/account").param("username", "web-user").param("password", "web-password")
                        .param("confirmPassword", "web-password"))
                .andExpect(status().isForbidden());
        var choice = mvc.perform(post("/register/teacher-invitation").with(csrf())
                        .param("invitation", RegistrationFixtures.issue(database, "TEACHER")))
                .andExpect(status().is3xxRedirection()).andReturn();
        var session = (MockHttpSession) choice.getRequest().getSession(false);
        mvc.perform(get("/register/account").session(session)).andExpect(status().isOk());
        mvc.perform(post("/register/account").session(session).with(csrf()).param("username", "web-user")
                        .param("password", "web-password").param("confirmPassword", "different-password"))
                .andExpect(status().isOk());
        mvc.perform(post("/register/account").session(session).with(csrf()).param("username", "web-user")
                        .param("password", "web-password").param("confirmPassword", "web-password"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/login").with(csrf()).param("entry", "classroom")
                        .param("username", "web-user").param("password", "web-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/studio"))
                .andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated());
        assertThat(accounts.loadUserByUsername("web-user").role()).isEqualTo("TEACHER");
    }
    @Test
    void webLoginRejectsAccountsFromTheWrongEntryAndUsesRoleHomePages() throws Exception {
        accounts.bootstrap("system-admin", "admin-password", "ADMIN");
        mvc.perform(post("/login").with(csrf()).param("entry", "classroom")
                        .param("username", "student").param("password", "test-student"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login?error"))
                .andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated());
        mvc.perform(post("/login").with(csrf()).param("entry", "admin")
                        .param("username", "student").param("password", "test-student"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/admin/login?role-error"));
        mvc.perform(post("/login").with(csrf()).param("entry", "classroom")
                        .param("username", "system-admin").param("password", "admin-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?role-error"));
        var administrator = mvc.perform(post("/login").with(csrf()).param("entry", "admin")
                        .param("username", "system-admin").param("password", "admin-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/users"))
                .andReturn();
        var adminSession = (MockHttpSession) administrator.getRequest().getSession(false);
        mvc.perform(get("/users").session(adminSession)).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.view().name("users"));
        mvc.perform(get("/admin").session(adminSession))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/users"));
        mvc.perform(get("/").session(adminSession)).andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/users"));
        mvc.perform(get("/studio").session(adminSession)).andExpect(status().isForbidden());
        mvc.perform(get("/analysis").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
        for (String path : List.of("/studio", "/account", "/ui/me", "/ui/teaching/groups")) {
            mvc.perform(get(path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                            .user("student").roles("STUDENT")))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/ui/teaching/join").with(csrf())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .user("student").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"ANYCODE12345\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/teaching/groups").with(httpBasic("student", "test-student")))
                .andExpect(status().isOk());
        mvc.perform(get("/statistics").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("teacher").roles("TEACHER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/analysis").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                        .user("teacher").roles("TEACHER")))
                .andExpect(status().isOk());
    }
    @Test
    void teacherHasSeparateRegistrationWithVerifiedRole() throws Exception {
        String deviceCode = RegistrationFixtures.issue(database, "TEACHER");
        mvc.perform(get("/teacher/login")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login"));
        mvc.perform(get("/teacher/register")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register"));
        mvc.perform(post("/login").with(csrf()).param("username", "teacher")
                .param("password", "wrong-password").param("entry", "classroom"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?error"));
        mvc.perform(post("/api/auth/register-teacher").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "new-teacher", "password", "teacher-password", "invitation", "wrong"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/validate-teacher-invitation").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("invitation", "wrong"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/validate-teacher-invitation").contentType(MediaType.APPLICATION_JSON)
                .content("null"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/validate-teacher-invitation").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("invitation", deviceCode))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/register-teacher").contentType(MediaType.APPLICATION_JSON)
                .content(body(Map.of("username", "new-teacher", "password", "teacher-password",
                        "invitation", deviceCode))))
                .andExpect(status().isCreated());
        String token = login("new-teacher", "teacher-password");
        mvc.perform(post("/api/classrooms").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Teacher room\",\"expectedStudents\":30}"))
                .andExpect(status().isOk());
        var role = mvc.perform(get("/register"))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) role.getRequest().getSession(false);
        mvc.perform(post("/register/teacher-invitation").session(session).with(csrf())
                        .param("invitation", "wrong"))
                .andExpect(status().isOk());
        mvc.perform(post("/register/teacher-invitation").session(session).with(csrf())
                        .param("invitation", RegistrationFixtures.issue(database, "TEACHER")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/register/account"));
        mvc.perform(post("/register/account").session(session).with(csrf()).param("username", "web-teacher")
                        .param("password", "teacher-password").param("confirmPassword", "teacher-password"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login?registered"));
        assertThat(accounts.loadUserByUsername("web-teacher").role()).isEqualTo("TEACHER");
    }
    @Test
    void logoutConfirmationIsSeparateAndKeepsTheLoginEntry() throws Exception {
        for (String entry : List.of("/login", "/admin/login")) {
            var loggedOut = mvc.perform(get(entry).param("logout", ""))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.view().name("logged-out"))
                    .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertThat(loggedOut).contains("已退出登录", "重新登录", "href=\"" + entry + "\"")
                    .doesNotContain("name=\"password\"", "name=\"username\"", "<form");
            mvc.perform(get(entry)).andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.view().name("login"));
        }
    }

    @Test
    void teacherLogoutAndPasswordRevocationKeepTeacherEntry() throws Exception {
        accounts.registerTeacher("role-teacher", "teacher-password", RegistrationFixtures.issue(database, "TEACHER"));
        var login = mvc.perform(post("/login").with(csrf()).param("username", "role-teacher")
                .param("password", "teacher-password").param("entry", "classroom"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/studio")).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();
        mvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?logout"));
        var second = mvc.perform(post("/login").with(csrf()).param("username", "role-teacher")
                .param("password", "teacher-password").param("entry", "classroom")).andReturn();
        var otherSession = (MockHttpSession) second.getRequest().getSession(false);
        accounts.changePassword("role-teacher", "teacher-password", "changed-pass123");
        mvc.perform(get("/account").session(otherSession))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?expired"));
    }
    @Test
    void authenticationInfrastructureFailureIsNotAWrongPassword() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("offline"))
                .when(accounts).loadUserByUsername("offline");
        mvc.perform(get("/api/me").with(httpBasic("offline", "some-password")))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/login").with(csrf()).param("username", "offline")
                .param("password", "some-password").param("entry", "teacher"))
                .andExpect(status().isServiceUnavailable());
    }
    @Test
    void repeatedLoginFailuresThrottleTheNextAttempt() throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"throttle-probe\",\"password\":\"whatever-password\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/me").with(httpBasic("throttle-probe", "whatever-password")))
                .andExpect(status().isServiceUnavailable());
    }
}
