package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.Before;
import org.json.JSONObject;
import org.json.JSONArray;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static org.hamcrest.Matchers.is;

public class ClientJourneyTest {
    private List<View> views(View root) {
        var result = new ArrayList<View>();
        result.add(root);
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) { result.addAll(views(group.getChildAt(i))); }
        }
        return result;
    }

    private void field(MainActivity activity, String tag, String value) {
        ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(value);
    }

    private void credentials(MainActivity activity, String user, String secret) {
        click(activity, "服务地址设置");
        field(activity, "server", "http://10.0.2.2:8080");
        click(activity, "保存设置");
        field(activity, "username", user);
        field(activity, "password", secret);
    }

    private void click(MainActivity activity, String title) {
        var button = views(activity.getWindow().getDecorView()).stream()
                .filter(view -> view instanceof Button && ( ((Button) view).getText().toString().replace('\n', ' ').equals(title) || ((Button) view).getText().toString().startsWith(title + "\n") ))
                .findFirst().orElseThrow();
        assertTrue(button.isEnabled());
        var visible = new android.graphics.Rect();
        boolean fullyVisible = button.getGlobalVisibleRect(visible)
                && visible.width() >= button.getWidth() && visible.height() >= button.getHeight();
        if (!fullyVisible) {
            button.requestRectangleOnScreen(new android.graphics.Rect(0, 0,
                    button.getWidth(), button.getHeight()), true);
        }
        assertTrue(button.performClick());
    }

    private boolean hasText(MainActivity activity, String text) {
        return views(activity.getWindow().getDecorView()).stream()
                .anyMatch(view -> view instanceof TextView && ((TextView) view).getText().toString().contains(text));
    }

    private boolean hasRenderedText(MainActivity activity, String text) {
        return views(activity.getWindow().getDecorView()).stream()
                .anyMatch(view -> view instanceof TextView label
                        && label.getText().toString().contains(text)
                        && isFullyRendered(label));
    }

    private boolean isFullyRendered(View view) {
        if (!view.isAttachedToWindow() || !view.isShown()
                || view.getWidth() <= 0 || view.getHeight() <= 0) {
            return false;
        }
        View current = view;
        while (current != null) {
            if (current.getAlpha() < 0.99f) { return false; }
            var parent = current.getParent();
            current = parent instanceof View parentView ? parentView : null;
        }
        return true;
    }

    private boolean hasButton(MainActivity activity, String text) {
        return views(activity.getWindow().getDecorView()).stream()
                .anyMatch(view -> view instanceof Button && ((Button) view).getText().toString().equals(text));
    }

    private void awaitText(ActivityScenario<MainActivity> scenario, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 30000;
        var found = new AtomicBoolean();
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> found.set(hasRenderedText(activity, expected)
                    && !hasRenderedText(activity, "正在处理，请稍候")));
            if (found.get()) { return; }
            Thread.sleep(100);
        }
        throw new AssertionError("Missing UI result: " + expected + "; " + safeFormState(scenario));
    }

    private String safeFormState(ActivityScenario<MainActivity> scenario) {
        var diagnostic = new java.util.concurrent.atomic.AtomicReference<String>();
        try {
            scenario.onActivity(activity -> {
                var root = activity.getWindow().getDecorView();
                var state = new StringBuilder("windowFocused=").append(root.hasWindowFocus())
                        .append(", finishing=").append(activity.isFinishing())
                        .append(", busyTextInTree=").append(hasText(activity, "正在处理，请稍候"))
                        .append(", busyVisible=").append(hasRenderedText(activity, "正在处理，请稍候"))
                        .append(", currentPasswordCorrect=").append(hasText(activity, "✓ 当前密码正确"))
                        .append(", currentPasswordCorrectVisible=").append(hasRenderedText(activity, "✓ 当前密码正确"))
                        .append(", currentPasswordRejected=").append(hasText(activity, "当前密码错误，请重新输入"));
                for (var view : views(root)) {
                    if (view instanceof EditText input) {
                        state.append("; field=").append(input.getTag() == null ? "unnamed" : input.getTag())
                                .append(", length=").append(input.getText().length())
                                .append(", attached=").append(input.isAttachedToWindow())
                                .append(", enabled=").append(input.isEnabled())
                                .append(", focused=").append(input.hasFocus());
                    }
                }
                diagnostic.set(state.toString());
            });
        } catch (RuntimeException unavailable) {
            diagnostic.set("activity state unavailable: " + unavailable.getClass().getSimpleName());
        }
        return diagnostic.get();
    }

    private void awaitRenderedText(ActivityScenario<MainActivity> scenario, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 30000;
        var found = new AtomicBoolean();
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> found.set(hasRenderedText(activity, expected)
                    && !hasRenderedText(activity, "正在处理，请稍候")));
            if (found.get()) { return; }
            Thread.sleep(100);
        }
        throw new AssertionError("Missing fully rendered UI result: " + expected);
    }

    private void assertCompactClassroomContext(ActivityScenario<MainActivity> scenario) {
        scenario.onActivity(activity -> {
            int maximumRowHeight = Math.round(72 * activity.getResources().getDisplayMetrics().density);
            long compactRows = views(activity.getWindow().getDecorView()).stream()
                    .filter(view -> view instanceof TextView label
                            && (label.getText().toString().equals("班级")
                            || label.getText().toString().equals("课堂")))
                    .filter(view -> view.getParent() instanceof View parent
                            && parent.getHeight() > 0 && parent.getHeight() <= maximumRowHeight)
                    .count();
            assertEquals("Classroom context rows must remain compact on phone displays", 2, compactRows);
        });
    }

    private void screenshot(String name) throws Exception {
        screenshot(name, false);
    }

    private void screenshot(String name, boolean appDialog) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.waitForIdleSync();
        Thread.sleep(300);
        var focused = new AtomicBoolean();
        instrumentation.runOnMainSync(() -> {
            var activities = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED);
            focused.set(activities.stream().anyMatch(activity -> activity.getWindow().getDecorView().hasWindowFocus()));
        });
        if (!appDialog) {
            assertTrue("Screenshot must show the focused application, without an external dialog", focused.get());
        }
        if (android.os.Build.VERSION.SDK_INT < 29) {
            throw new AssertionError("Screenshot evidence runner requires Android 29 or newer");
        }
        var values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name + ".png");
        values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/classroom-ui");
        var resolver = instrumentation.getTargetContext().getContentResolver();
        // Shared MediaStore images survive Gradle uninstalling the temporary test app.
        var uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        org.junit.Assert.assertNotNull(uri);
        var bitmap = instrumentation.getUiAutomation().takeScreenshot();
        try (var output = resolver.openOutputStream(uri)) {
            org.junit.Assert.assertNotNull(output);
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }

    private ApiClient teacherApi;
    private ApiClient studentApi;
    private long lessonId;
    private String joinCode;
    private String lessonName;

    @Before public void createIsolatedClassroom() throws Exception {
        new SavedLogin(InstrumentationRegistry.getInstrumentation().getTargetContext()).clear();
        teacherApi = new ApiClient("http://10.0.2.2:8080", "teacher", "local-teacher-change-me");
        studentApi = new ApiClient("http://10.0.2.2:8080", "student", "local-student-change-me");
        var group = new JSONObject(teacherApi.json("/teaching/groups",
                new JSONObject().put("name", "自动验证班级 " + System.nanoTime()).toString()));
        joinCode = group.getString("joinCode");
        studentApi.json("/teaching/join", new JSONObject().put("code", joinCode).toString());
        lessonName = "接口与课堂提问 " + System.nanoTime();
        var lesson = new JSONObject(teacherApi.json("/teaching/groups/" + group.getString("id") + "/lessons",
                new JSONObject().put("name", lessonName).toString()));
        lessonId = lesson.getLong("id");
        teacherApi.json("/teaching/lessons/" + lessonId + "/state", "{\"state\":\"LIVE\"}");
    }

    private void login(ActivityScenario<MainActivity> scenario, boolean teacher) throws Exception {
        scenario.onActivity(activity -> {
            credentials(activity, teacher ? "teacher" : "student", teacher ? "local-teacher-change-me" : "local-student-change-me");
            click(activity, "登录");
        });
        awaitRenderedText(scenario, lessonName);
        dismissDialog("暂不开启");
        awaitRenderedText(scenario, teacher ? "暂停收集" : "反馈收集中");
    }

    private void dismissDialog(String text) {
        onView(withText(text)).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .perform(androidx.test.espresso.action.ViewActions.click());
    }

    @Test public void systemBackPromptsOnlyAtTheExitBoundaryAndCancelKeepsThePage() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> click(activity, "服务地址设置"));
            androidx.test.espresso.Espresso.pressBack();
            scenario.onActivity(activity -> assertTrue(hasButton(activity, "登录")));
            androidx.test.espresso.Espresso.pressBack();
            onView(withText("要退出观课吗？")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            dismissDialog("取消");
            scenario.onActivity(activity -> assertTrue(hasButton(activity, "登录")));
        }
    }

    @Test public void studentClosureRequiresConfirmationAndShowsDurableCleanupProgress() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            String account = registerStudent(scenario, "注销合成同学", "fixture-pass8");
            var member = new ApiClient("http://10.0.2.2:8080", account, "fixture-pass8");
            member.json("/teaching/join", new JSONObject().put("code", joinCode).toString());
            event(member, "REQUEST", "QUESTION", "注销后须清理的合成文字", null);
            scenario.onActivity(activity -> {
                click(activity, "我的");
                click(activity, "注销账号");
                field(activity, "closure-password", "fixture-pass8");
                click(activity, "确认注销");
                assertTrue(hasText(activity, "请先确认注销规则"));
                ((android.widget.CheckBox) activity.getWindow().getDecorView().findViewWithTag("closure-confirmed")).setChecked(true);
                click(activity, "确认注销");
            });
            awaitText(scenario, "登录账号");
            dismissDialog("知道了");
            var receipt = new java.util.concurrent.atomic.AtomicReference<String>();
            scenario.onActivity(activity -> receipt.set(activity.getPreferences(android.content.Context.MODE_PRIVATE)
                    .getString("closure-receipt", "")));
            assertTrue(receipt.get().matches("[a-f0-9-]{36}"));
            var publicClient = new ApiClient("http://10.0.2.2:8080", "closure-progress", "");
            long deadline = android.os.SystemClock.elapsedRealtime() + 15000;
            String state;
            do {
                state = new JSONObject(publicClient.json("/auth/closure-status/" + receipt.get(), null)).getString("state");
                if (!"DONE".equals(state)) { Thread.sleep(250); }
            } while (!"DONE".equals(state) && android.os.SystemClock.elapsedRealtime() < deadline);
            assertEquals("DONE", state);
            var revoked = org.junit.Assert.assertThrows(ApiClient.HttpFailure.class, () -> member.json("/me", null));
            assertEquals(401, revoked.status);
            scenario.onActivity(activity -> click(activity, "查看注销进度"));
            onView(withText("账号注销和资料清理已完成。")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            dismissDialog("知道了");
        }
    }

    private String registerStudent(ActivityScenario<MainActivity> scenario, String name,
                                   String password) throws Exception {
        String account = "journey-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        scenario.onActivity(activity -> click(activity, "注册账号"));
        onView(withText("学生")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .perform(androidx.test.espresso.action.ViewActions.click());
        scenario.onActivity(activity -> {
            credentials(activity, account, password);
            field(activity, "realName", name);
            field(activity, "confirmPassword", password);
            assertTrue(hasText(activity, "用户名"));
            assertFalse(hasText(activity, "保持登录"));
            click(activity, "完成注册");
        });
        awaitText(scenario, "欢迎回到课堂");
        scenario.onActivity(activity -> {
            assertFalse(hasText(activity, "我的"));
            assertEquals(account, ((EditText) activity.getWindow().getDecorView().findViewWithTag("username")).getText().toString());
            assertEquals("", ((EditText) activity.getWindow().getDecorView().findViewWithTag("password")).getText().toString());
            assertTrue(hasText(activity, "保持登录"));
            field(activity, "password", password);
            click(activity, "登录");
        });
        awaitText(scenario, "我的");
        dismissDialog("暂不开启");
        scenario.onActivity(activity -> {
            assertFalse("A chosen login name must not require a save-generated-account dialog", hasText(activity, "请保存登录账号"));
            assertFalse(hasButton(activity, "登录"));
        });
        return account;
    }

    private JSONObject event(ApiClient client, String kind, String code, String note, String parent) throws Exception {
        return new JSONObject(client.json("/teaching/lessons/" + lessonId + "/events", new JSONObject()
                .put("kind", kind).put("code", code).put("note", note)
                .put("parentId", parent == null ? JSONObject.NULL : parent)
                .put("requestKey", java.util.UUID.randomUUID().toString()).toString()));
    }

    private void submitDialog(String note) {
        onView(withTagValue(is((Object) "teaching-input")))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(replaceText(note));
        onView(withText("发送")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .perform(androidx.test.espresso.action.ViewActions.click());
    }

    @Test public void serverSettingsRejectApiPathWithoutReplacingSavedOrigin() {
        String origin = "http://10.0.2.2:8080";
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                click(activity, "服务地址设置");
                field(activity, "server", origin);
                click(activity, "保存设置");
                click(activity, "服务地址设置");
                field(activity, "server", origin + "/api");
                click(activity, "保存设置");
                assertTrue(hasText(activity, "请删除后面的路径"));
                assertEquals(origin + "/api", ((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("server")).getText().toString());
                assertEquals(origin, activity.getPreferences(Activity.MODE_PRIVATE)
                        .getString("server", ""));
                click(activity, "返回");
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                click(activity, "服务地址设置");
                assertEquals("Rejected input must not overwrite the saved server after recreation",
                        origin, ((EditText) activity.getWindow().getDecorView()
                                .findViewWithTag("server")).getText().toString());
            });
        }
    }

    @Test public void allRequestTypesRequireDescriptionBeforeSending() throws Exception {
        String[][] requests = {
                {"REPEAT", "🙋 请再讲一遍", "请再说明接口与实现的关系"},
                {"SLOWER", "🐢 请慢一点", "讲解事务边界时请放慢速度"},
                {"EXAMPLE", "📝 举个例子", "请给出服务接口的实现例子"},
                {"QUESTION", "❓ 有个问题", "为什么接口与实现需要分开？"}
        };
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, false);
            awaitRenderedText(scenario, "反馈收集中");
            for (var request : requests) {
                scenario.onActivity(activity -> click(activity, request[1]));
                submitDialog("   ");
                onView(withText("请填写具体内容或知识点"))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
                onView(withTagValue(is((Object) "teaching-input")))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(withText("   ")));
                var rejected = new JSONObject(studentApi.json("/teaching/lessons/" + lessonId, null))
                        .getJSONArray("events");
                for (int i = 0; i < rejected.length(); i++) {
                    assertFalse("Blank descriptions must not create " + request[0] + " events",
                            request[0].equals(rejected.getJSONObject(i).getString("code")));
                }
                submitDialog(request[2]);
                awaitText(scenario, "已发送");
                var accepted = new JSONObject(studentApi.json("/teaching/lessons/" + lessonId, null))
                        .getJSONArray("events");
                long matching = 0;
                for (int i = 0; i < accepted.length(); i++) {
                    var item = accepted.getJSONObject(i);
                    if (request[0].equals(item.getString("code"))) {
                        matching++;
                        assertEquals("REQUEST", item.getString("kind"));
                        assertEquals(request[2], item.getString("note"));
                    }
                }
                assertEquals("One accepted request must create one persistent event", 1L, matching);
            }
        }
    }

    @Test public void studentRequestShowsTeacherResponseWithoutResolution() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, false);
            scenario.onActivity(activity -> click(activity, "互动"));
            awaitRenderedText(scenario, "还没有向教师发送请求");
            scenario.onActivity(activity -> click(activity, "课堂"));
            awaitRenderedText(scenario, "反馈收集中");
            assertCompactClassroomContext(scenario);
            screenshot("student-classroom");
            scenario.onActivity(activity -> click(activity, "🤔 困惑"));
            awaitText(scenario, lessonName);
            scenario.onActivity(activity -> click(activity, "🙋 请再讲一遍"));
            submitDialog("接口与实现的关系");
            awaitText(scenario, "已发送");
            var events = new JSONObject(studentApi.json("/teaching/lessons/" + lessonId, null)).getJSONArray("events");
            String requestId = null;
            for (int i = 0; i < events.length(); i++) {
                if (events.getJSONObject(i).getString("kind").equals("REQUEST")) {
                    requestId = events.getJSONObject(i).getString("id");
                    assertEquals("接口与实现的关系", events.getJSONObject(i).getString("note"));
                }
            }
            org.junit.Assert.assertNotNull(requestId);
            event(teacherApi, "RESPONSE", "AGAIN", "", requestId);
            scenario.onActivity(activity -> click(activity, "互动"));
            awaitText(scenario, "已回应");
            awaitText(scenario, "🧑‍🏫 现在再讲一遍");
            events = new JSONObject(studentApi.json("/teaching/lessons/" + lessonId, null)).getJSONArray("events");
            boolean responded = false;
            for (int i = 0; i < events.length(); i++) {
                if (events.getJSONObject(i).getString("id").equals(requestId)) {
                    responded = events.getJSONObject(i).getString("state").equals("RESPONDED");
                }
            }
            assertTrue(responded);
            scenario.onActivity(activity -> assertFalse(hasText(activity, "标记为已解决")));
            screenshot("student-response");
        }
    }

    private int textIndex(List<View> orderedViews, String exactText) {
        for (int i = 0; i < orderedViews.size(); i++) {
            if (orderedViews.get(i) instanceof TextView label
                    && exactText.equals(label.getText().toString())) { return i; }
        }
        return -1;
    }

    private int eventIndex(List<View> orderedViews, String eventId) {
        for (int i = 0; i < orderedViews.size(); i++) {
            if (("event-" + eventId).equals(orderedViews.get(i).getTag())) { return i; }
        }
        throw new AssertionError("Missing interaction row: " + eventId);
    }

    @Test public void interactionInboxGroupsMixedStatesAndRefreshesResponse() throws Exception {
        var pending = event(studentApi, "REQUEST", "REPEAT", "未回应请求：请再讲事务边界", null);
        var responded = event(studentApi, "REQUEST", "EXAMPLE", "已回应请求：请举接口实现的例子", null);
        event(teacherApi, "RESPONSE", "EXAMPLE_NOW", "", responded.getString("id"));
        var withdrawn = event(studentApi, "REQUEST", "QUESTION", "已撤回请求：接口为什么分层", null);
        studentApi.json("/teaching/lessons/" + lessonId + "/events/" + withdrawn.getString("id")
                + "/state", "{\"state\":\"WITHDRAWN\"}");
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, true);
            scenario.onActivity(activity -> click(activity, "互动"));
            awaitText(scenario, "已撤回请求：接口为什么分层");
            scenario.onActivity(activity -> {
                var ordered = views(activity.getWindow().getDecorView());
                int pendingHeader = textIndex(ordered, "未回应 · 1 条");
                int pendingRow = eventIndex(ordered, pending.optString("id"));
                int respondedHeader = textIndex(ordered, "已回应 · 1 条");
                int respondedRow = eventIndex(ordered, responded.optString("id"));
                int withdrawnHeader = textIndex(ordered, "已撤回 · 1 条");
                int withdrawnRow = eventIndex(ordered, withdrawn.optString("id"));
                assertTrue("Pending requests must precede the responded group",
                        pendingHeader >= 0 && pendingHeader < pendingRow && pendingRow < respondedHeader);
                assertTrue("Responded requests must precede the withdrawn group",
                        respondedHeader < respondedRow && respondedRow < withdrawnHeader);
                assertTrue("Withdrawn requests must remain in their own group",
                        withdrawnHeader < withdrawnRow);
            });
            screenshot("teacher-mixed-request-states");
            event(teacherApi, "RESPONSE", "AGAIN", "", pending.getString("id"));
            onView(withTagValue(is((Object) "page-refresh")))
                    .perform(androidx.test.espresso.action.ViewActions.swipeDown());
            awaitText(scenario, "🧑‍🏫 现在再讲一遍");
            scenario.onActivity(activity -> {
                var ordered = views(activity.getWindow().getDecorView());
                assertEquals("The pending section must disappear after its last request receives a response",
                        -1, textIndex(ordered, "未回应 · 1 条"));
                int respondedHeader = textIndex(ordered, "已回应 · 2 条");
                int withdrawnHeader = textIndex(ordered, "已撤回 · 1 条");
                assertTrue(respondedHeader >= 0 && respondedHeader < withdrawnHeader);
                for (var request : List.of(pending, responded)) {
                    int row = eventIndex(ordered, request.optString("id"));
                    assertTrue("A responded request must appear inside the responded section",
                            respondedHeader < row && row < withdrawnHeader);
                }
                assertTrue(withdrawnHeader < eventIndex(ordered, withdrawn.optString("id")));
                assertFalse(hasText(activity, "标记为已解决"));
            });
            var refreshed = new JSONObject(teacherApi.json("/teaching/lessons/" + lessonId, null))
                    .getJSONArray("events");
            boolean persisted = false;
            for (int i = 0; i < refreshed.length(); i++) {
                var item = refreshed.getJSONObject(i);
                if (pending.getString("id").equals(item.getString("id"))) {
                    assertEquals("RESPONDED", item.getString("state"));
                    persisted = true;
                }
            }
            assertTrue("Refreshing the UI must show the persisted response state", persisted);
        }
    }

    @Test public void checkKeepsFirstStudentAnswerAndHidesChoices() throws Exception {
        var check = event(teacherApi, "CHECK", "UNDERSTANDING", "DAO 为什么使用接口？", null);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, false);
            scenario.onActivity(activity -> click(activity, "📊 随堂理解检查"));
            onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription("🧩 部分理解"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(androidx.test.espresso.action.ViewActions.click());
            awaitText(scenario, "已回复");
            scenario.onActivity(activity -> click(activity, "📊 随堂理解检查"));
            onView(withText("已回复")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((view, error) -> assertNull(error));
            onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription("💡 理解了"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            var report = new JSONObject(teacherApi.json("/teaching/lessons/" + lessonId + "/report", null));
            assertEquals(check.getString("id"), report.getJSONArray("checks").getJSONObject(0).getJSONObject("check").getString("id"));
            assertEquals(1, report.getJSONArray("checks").getJSONObject(0).getInt("participants"));
            assertEquals("PARTIAL", report.getJSONArray("checks").getJSONObject(0).getJSONArray("answers").getJSONObject(0).getString("code"));
            screenshot("student-check");
        }
    }

    @Test public void classroomQuestionIsSeparateFromFeedbackGate() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, true);
            scenario.onActivity(activity -> click(activity, "发起提问"));
            onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription(
                    "随堂理解检查，输入一个具体问题，了解学生对这一点的理解程度"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            submitDialog("分层职责理解了吗？");
            awaitText(scenario, "进行中的提问");
            scenario.onActivity(activity -> click(activity, "暂停收集"));
            awaitText(scenario, "恢复收集");
            var paused = new JSONObject(teacherApi.json("/teaching/lessons/" + lessonId, null));
            assertEquals("PAUSED", paused.getJSONObject("lesson").getString("state"));
            assertEquals(1, paused.getJSONArray("openChecks").length());
            screenshot("teacher-feedback-paused");
            scenario.onActivity(activity -> click(activity, "恢复收集"));
            awaitText(scenario, "暂停收集");
            scenario.onActivity(activity -> click(activity, "📊 随堂理解检查"));
            onView(withText("结束本次提问")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            awaitText(scenario, lessonName);
            var current = new JSONObject(teacherApi.json("/teaching/lessons/" + lessonId, null));
            assertEquals("LIVE", current.getJSONObject("lesson").getString("state"));
            assertEquals(0, current.getJSONArray("openChecks").length());
        }
    }

    @Test public void teacherRespondsManagesMembersAndReadsReport() throws Exception {
        event(studentApi, "REQUEST", "REPEAT", "请再解释一次事务", null);
        event(studentApi, "FEELING", "CONFUSED", "", null);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, true);
            Thread.sleep(500);
            scenario.onActivity(this::assertTeacherNavigation);
            screenshot("teacher-classroom");
            scenario.onActivity(activity -> click(activity, "班级管理"));
            awaitText(scenario, "加入入口开放中");
            scenario.onActivity(activity -> click(activity, "关闭加入入口"));
            awaitText(scenario, "已关闭加入入口");
            screenshot("teacher-members");
            scenario.onActivity(MainActivity::onBackPressed);
            awaitText(scenario, "暂停收集");
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "加入码 ·"));
                assertTrue(hasText(activity, "课堂工具"));
            });
            scenario.onActivity(activity -> click(activity, "互动"));
            awaitText(scenario, "请再解释一次事务");
            scenario.onActivity(activity -> click(activity, "🙋 请再讲一遍"));
            onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription("🧑‍🏫 现在再讲一遍"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            awaitText(scenario, "请再解释一次事务");
            awaitText(scenario, "已回应");
            awaitText(scenario, "🧑‍🏫 现在再讲一遍");
            screenshot("teacher-response");
            scenario.onActivity(activity -> click(activity, "🙋 请再讲一遍"));
            onView(withText("已回应 · 🧑‍🏫 现在再讲一遍"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withText("选择回应")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            onView(org.hamcrest.Matchers.allOf(androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(Button.class),
                    androidx.test.espresso.matcher.ViewMatchers.isClickable(), org.hamcrest.Matchers.not(withText("关闭"))))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            screenshot("teacher-response-readonly", true);
            dismissDialog("关闭");
            scenario.onActivity(activity -> click(activity, "报告"));
            awaitText(scenario, "请求处理进度");
            screenshot("teacher-report");
            scenario.onActivity(activity -> click(activity, "课堂"));
            awaitText(scenario, "暂停收集");
            scenario.onActivity(activity -> click(activity, "暂停收集"));
            awaitText(scenario, "已暂停");
            scenario.onActivity(activity -> click(activity, "恢复收集"));
            awaitText(scenario, "反馈收集中");
        }
    }

    @Test
    public void mediaSelectionUploadsAndQueriesFailedAiTask() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, true);
            scenario.onActivity(activity -> click(activity, "AI 观测"));
            awaitText(scenario, "本课堂还没有分析任务");
            scenario.onActivity(activity -> assertFalse(hasText(activity, "上传所选素材")));
            scenario.onActivity(activity -> {
                try {
                    var directory = new File(activity.getCacheDir(), "capture");
                    assertTrue(directory.isDirectory() || directory.mkdirs());
                    var image = new File(directory, "instrumentation.png");
                    var bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                    try (var output = new FileOutputStream(image)) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); }
                    finally { bitmap.recycle(); }
                    var uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".files", image);
                    // Physical camera permission and picker UI remain separate device checks.
                    activity.onActivityResult(1, Activity.RESULT_OK, new Intent().setData(uri));
                    click(activity, "上传所选素材");
                } catch (Exception error) { throw new AssertionError(error); }
            });
            awaitText(scenario, "已提交任务");
            long deadline = System.currentTimeMillis() + 30000;
            String taskStatus = "";
            while (System.currentTimeMillis() < deadline && !"FAILED".equals(taskStatus)) {
                var tasks = new JSONArray(teacherApi.json("/classrooms/" + lessonId + "/tasks", null));
                taskStatus = tasks.length() == 0 ? "" : tasks.getJSONObject(0).getString("status");
                if (!"FAILED".equals(taskStatus)) { Thread.sleep(200); }
            }
            assertEquals("FAILED", taskStatus);
            onView(withTagValue(is((Object) "page-refresh")))
                    .perform(androidx.test.espresso.action.ViewActions.swipeDown());
            awaitText(scenario, "分析失败");
            screenshot("teacher-ai-failed");
            scenario.onActivity(activity -> click(activity, "分析失败"));
            onView(withText("AI 观测任务")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withText("重试分析")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            awaitText(scenario, "已重新排队");
            scenario.onActivity(activity -> click(activity, "课堂"));
            awaitText(scenario, lessonName);
            scenario.onActivity(activity -> click(activity, "AI 观测"));
            awaitText(scenario, "尚未提交分析任务");
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "已选择素材，可以上传"));
                assertFalse(hasText(activity, "已重新排队："));
            });
        }
    }

    @Test public void invalidPasswordDoesNotReportSuccess() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> { credentials(activity, "student", "wrong-fixture-password"); click(activity, "登录"); });
            awaitText(scenario, "账号或密码不正确");
            scenario.onActivity(activity -> {
                TextView notice = activity.getWindow().getDecorView().findViewWithTag("top-notice");
                assertTrue(notice.isShown());
                assertEquals(0, ((ViewGroup) notice.getParent()).indexOfChild(notice));
                assertFalse(hasText(activity, "请求失败（401）"));
            });
        }
    }

    private void prepareIsolatedNotificationPermission() {
        org.junit.Assume.assumeTrue("Notification state fixtures require an isolated Android emulator",
                "ranchu".equals(android.os.Build.HARDWARE) || "goldfish".equals(android.os.Build.HARDWARE));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.getUiAutomation().grantRuntimePermission(instrumentation.getTargetContext().getPackageName(),
                android.Manifest.permission.POST_NOTIFICATIONS);
        ClassroomNotifications.stop(instrumentation.getTargetContext());
    }

    private void enableProfileNotifications(ActivityScenario<MainActivity> scenario) throws Exception {
        scenario.onActivity(activity -> { click(activity, "我的"); click(activity, "开启课堂通知"); });
        dismissDialog("开启通知");
        awaitRenderedText(scenario, "关闭课堂通知");
    }

    @Test public void notificationPromptExplainsTheCurrentRoleAndRequiresAChoice() throws Exception {
        for (boolean teacher : new boolean[]{false, true}) {
            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                login(scenario, teacher);
                scenario.onActivity(activity -> { click(activity, "我的"); click(activity, "开启课堂通知"); });
                onView(withText("是否开启课堂通知？")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
                onView(withText(teacher ? "开启后可接收学生请求。" : "开启后可接收教师回应。"))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
                androidx.test.espresso.Espresso.pressBackUnconditionally();
                onView(withText("是否开启课堂通知？")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
                dismissDialog("暂不开启");
                scenario.onActivity(activity -> assertFalse(ClassroomNotifications.active()));
            }
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    public void notificationStartAndStopUpdateTheExistingProfileControl() throws Exception {
        prepareIsolatedNotificationPermission();
        var original = new java.util.concurrent.atomic.AtomicReference<Button>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, false);
            scenario.onActivity(activity -> {
                click(activity, "我的");
                original.set(activity.getWindow().getDecorView().findViewWithTag("classroom-notification-control"));
                assertEquals("开启课堂通知", original.get().getText().toString());
                click(activity, "开启课堂通知");
            });
            dismissDialog("开启通知");
            awaitRenderedText(scenario, "关闭课堂通知");
            awaitRenderedText(scenario, "课堂通知已开启");
            scenario.onActivity(activity -> {
                assertTrue("The foreground service must actually own the current session", ClassroomNotifications.active());
                assertFalse("Another client must not inherit the active control state",
                        ClassroomNotifications.active(new ApiClient("http://10.0.2.2:8080", "student", "unused-fixture")));
                assertSame("Starting must update the original control without page recreation", original.get(),
                        activity.getWindow().getDecorView().findViewWithTag("classroom-notification-control"));
                click(activity, "关闭课堂通知");
            });
            onView(withText("确认关闭课堂通知？")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            dismissDialog("取消");
            scenario.onActivity(activity -> {
                assertTrue("Cancel must keep the same notification service active", ClassroomNotifications.active());
                assertEquals("关闭课堂通知", original.get().getText().toString());
                click(activity, "关闭课堂通知");
            });
            dismissDialog("确认");
            awaitRenderedText(scenario, "开启课堂通知");
            awaitRenderedText(scenario, "课堂通知已关闭");
            scenario.onActivity(activity -> {
                assertFalse(ClassroomNotifications.active());
                assertSame("Stopping must update the original control without page recreation", original.get(),
                        activity.getWindow().getDecorView().findViewWithTag("classroom-notification-control"));
            });
        } finally { ClassroomNotifications.stop(InstrumentationRegistry.getInstrumentation().getTargetContext()); }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    public void notificationChangesPreserveEditingAndRefreshAfterResume() throws Exception {
        prepareIsolatedNotificationPermission();
        var passwordField = new java.util.concurrent.atomic.AtomicReference<EditText>();
        var profileControl = new java.util.concurrent.atomic.AtomicReference<Button>();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, false);
            enableProfileNotifications(scenario);
            scenario.onActivity(activity -> {
                click(activity, "修改密码");
                EditText current = activity.getWindow().getDecorView().findViewWithTag("oldPassword");
                current.setText("edit");
                passwordField.set(current);
                ClassroomNotifications.stop(activity);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                assertSame(passwordField.get(), activity.getWindow().getDecorView().findViewWithTag("oldPassword"));
                assertTrue(passwordField.get().isAttachedToWindow());
                assertEquals("edit", passwordField.get().getText().toString());
                click(activity, "返回我的");
            });
            enableProfileNotifications(scenario);
            scenario.onActivity(activity -> profileControl.set(activity.getWindow().getDecorView()
                    .findViewWithTag("classroom-notification-control")));
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);
            ClassroomNotifications.stop(InstrumentationRegistry.getInstrumentation().getTargetContext());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            awaitRenderedText(scenario, "开启课堂通知");
            scenario.onActivity(activity -> assertSame("Resume must refresh the current row, not recreate the page",
                    profileControl.get(), activity.getWindow().getDecorView().findViewWithTag("classroom-notification-control")));
        } finally { ClassroomNotifications.stop(InstrumentationRegistry.getInstrumentation().getTargetContext()); }
    }

    @Test public void studentRegistersAndChangesPassword() throws Exception {
        String visibleControlText = "设备测试显示状态标签";
        String controlledBusyText = "正在处理，请稍候…（设备测试隐藏标签）";
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            String account = registerStudent(scenario, "测试同学", "first-pass123");
            var api = new ApiClient("http://10.0.2.2:8080", account, "first-pass123");
            assertEquals("STUDENT", api.login());
            assertEquals("测试同学", api.realName());
            api.json("/teaching/join", new JSONObject().put("code", joinCode).toString());
            scenario.onActivity(activity -> { click(activity, "我的"); click(activity, "退出当前登录"); });
            awaitText(scenario, "欢迎回到课堂");
            scenario.onActivity(activity -> assertFalse(hasText(activity, "已退出登录")));
            scenario.onActivity(activity -> { credentials(activity, account, "first-pass123"); click(activity, "登录"); });
            awaitText(scenario, lessonName);
            dismissDialog("暂不开启");
            scenario.onActivity(activity -> {
                click(activity, "我的");
                click(activity, "修改密码");
                var control = new TextView(activity);
                control.setTag("journey-hidden-busy-hint");
                control.setText(visibleControlText);
                ((ViewGroup) activity.getWindow().getDecorView()).addView(control,
                        new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT));
            });
            awaitText(scenario, visibleControlText);
            scenario.onActivity(activity -> {
                TextView control = activity.getWindow().getDecorView().findViewWithTag("journey-hidden-busy-hint");
                control.setText(controlledBusyText);
                assertTrue(hasText(activity, controlledBusyText));
                assertTrue(hasRenderedText(activity, controlledBusyText));
                control.setVisibility(View.GONE);
                assertTrue(hasText(activity, controlledBusyText));
                assertFalse(hasRenderedText(activity, controlledBusyText));
                EditText current = activity.getWindow().getDecorView().findViewWithTag("oldPassword");
                current.setText("wrong-fixture123");
                activity.redrawTeachingPages();
                assertTrue("Teaching redraw must preserve the editing field",
                        current == activity.getWindow().getDecorView().findViewWithTag("oldPassword"));
                assertTrue("The current-password input must remain attached", current.isAttachedToWindow());
                assertTrue("Teaching redraw must preserve the entered current password",
                        current.getText().toString().equals("wrong-fixture123"));
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("newPassword")).isEnabled());
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("confirmNewPassword")).isEnabled());
            });
            awaitText(scenario, "当前密码错误，请重新输入");
            scenario.onActivity(activity -> {
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("newPassword")).isEnabled());
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("confirmNewPassword")).isEnabled());
                field(activity, "oldPassword", "first-pass123");
            });
            awaitText(scenario, "✓ 当前密码正确");
            scenario.onActivity(activity -> {
                assertTrue(hasRenderedText(activity, "✓ 当前密码正确"));
                assertTrue(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("newPassword")).isEnabled());
                assertTrue(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("confirmNewPassword")).isEnabled());
                View control = activity.getWindow().getDecorView().findViewWithTag("journey-hidden-busy-hint");
                assertTrue(hasText(activity, controlledBusyText));
                assertFalse(hasRenderedText(activity, controlledBusyText));
                ((ViewGroup) control.getParent()).removeView(control);
                field(activity, "oldPassword", "");
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("newPassword")).isEnabled());
                assertFalse(((EditText) activity.getWindow().getDecorView()
                        .findViewWithTag("confirmNewPassword")).isEnabled());
                assertFalse(hasText(activity, "✓ 当前密码正确"));
                field(activity, "oldPassword", "first-pass123");
            });
            awaitText(scenario, "✓ 当前密码正确");
            scenario.onActivity(activity -> { field(activity, "newPassword", "second-pass123"); field(activity, "confirmNewPassword", "second-pass123"); click(activity, "保存新密码"); });
            awaitText(scenario, "密码已修改");
            scenario.onActivity(activity -> { field(activity, "password", "second-pass123"); click(activity, "登录"); });
            awaitText(scenario, lessonName);
            dismissDialog("暂不开启");
            scenario.onActivity(activity -> { click(activity, "我的"); click(activity, "退出当前登录"); });
            awaitText(scenario, "欢迎回到课堂");
            scenario.onActivity(activity -> assertFalse(hasText(activity, "已退出登录")));
        }
    }

    @Test public void studentsWithSameNameKeepDistinctChosenLoginNames() throws Exception {
        var generatedAccounts = new ArrayList<String>();
        for (int i = 0; i < 2; i++) {
            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                String account = registerStudent(scenario, "同名测试同学", "fixture-pass123");
                generatedAccounts.add(account);
                var api = new ApiClient("http://10.0.2.2:8080", account, "fixture-pass123");
                assertEquals("STUDENT", api.login());
                assertEquals("同名测试同学", api.realName());
            }
        }
        assertFalse("Equal display names must not merge independently registered accounts",
                generatedAccounts.get(0).equals(generatedAccounts.get(1)));
    }

    @Test public void teacherRegistersWithInvitation() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> click(activity, "注册账号"));
            onView(withText("教师")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            scenario.onActivity(activity -> { field(activity, "teacherInvitation", "wrong-invitation"); click(activity, "验证并继续"); });
            awaitText(scenario, "教师邀请码无效");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "验证教师邀请码"));
                var clipboard = (android.content.ClipboardManager) activity.getSystemService(Activity.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("isolated teacher invitation", "android-test-invitation-only"));
                EditText invitation = activity.getWindow().getDecorView().findViewWithTag("teacherInvitation");
                assertFalse(hasButton(activity, "粘贴邀请码"));
                invitation.requestFocus();
                invitation.setSelection(0, invitation.length());
                invitation.onTextContextMenuItem(android.R.id.paste);
                assertEquals("android-test-invitation-only", invitation.getText().toString());
                assertFalse("Invitation must be visible for checking a pasted code",
                        invitation.getTransformationMethod() instanceof android.text.method.PasswordTransformationMethod);
                click(activity, "验证并继续");
            });
            awaitText(scenario, "注册账号");
            awaitRenderedText(scenario, "邀请码验证成功");
            Thread.sleep(3000);
            scenario.onActivity(activity -> assertFalse(hasRenderedText(activity, "邀请码验证成功")));
            String account = "teacher-" + java.util.UUID.randomUUID().toString().substring(0, 12);
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "保持登录"));
                credentials(activity, account, "teacher-pass123"); field(activity, "realName", "测试教师");
                field(activity, "confirmPassword", "teacher-pass123"); click(activity, "完成注册");
            });
            awaitText(scenario, "欢迎回到课堂");
            scenario.onActivity(activity -> {
                assertEquals(account, ((EditText) activity.getWindow().getDecorView().findViewWithTag("username")).getText().toString());
                assertEquals("", ((EditText) activity.getWindow().getDecorView().findViewWithTag("password")).getText().toString());
                assertTrue(hasText(activity, "保持登录"));
                field(activity, "password", "teacher-pass123"); click(activity, "登录");
            });
            awaitText(scenario, "从一间课堂开始");
            dismissDialog("暂不开启");
            screenshot("teacher-empty");
        }
    }

    @Test public void recreationDoesNotPersistPassword() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> credentials(activity, "student", "not-persisted"));
            scenario.recreate();
            scenario.onActivity(activity -> {
                EditText password = activity.getWindow().getDecorView().findViewWithTag("password");
                assertEquals("", password.getText().toString());
            });
        }
    }

    @Test public void unifiedLoginUsesServerRole() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> { credentials(activity, "teacher", "local-teacher-change-me"); click(activity, "登录"); });
            awaitText(scenario, "暂停收集");
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "学生入口"));
                assertFalse(hasText(activity, "此刻的课堂感受"));
                assertTrue(hasText(activity, "报告"));
            });
        }
    }

    @Test public void previewSupportsLargeTextAndLandscape() throws Exception {
        var automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try {
            try (var command = automation.executeShellCommand("settings put system font_scale 2.0")) {
                try (var input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(command)) { input.readAllBytes(); }
            }
            long fontDeadline = System.currentTimeMillis() + 5000;
            while (Math.abs(InstrumentationRegistry.getInstrumentation().getTargetContext().getResources()
                    .getConfiguration().fontScale - 2f) > .01f && System.currentTimeMillis() < fontDeadline) {
                Thread.sleep(50);
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                openPreview(scenario, false);
                screenshot("student-large-text");
                scenario.onActivity(this::assertNavigationLabelsFit);
                scenario.onActivity(activity -> activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
                // 旋转不再重建 Activity：预览课堂保留，而不是被登出回登录页。
                awaitText(scenario, "此刻的课堂感受");
                screenshot("student-landscape-large-text");
                scenario.onActivity(this::assertNavigationLabelsFit);
                scenario.onActivity(activity -> assertNoRepeatedActions(activity));
            }
        } finally {
            try (var command = automation.executeShellCommand("settings put system font_scale 1.0")) {
                try (var input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(command)) { input.readAllBytes(); }
            }
        }
    }

    private void assertNoRepeatedActions(MainActivity activity) {
        for (String label : List.of("创建另一个班级", "加入其他班级", "刷新课堂", "创建班级", "加入班级")) {
            assertFalse(views(activity.getWindow().getDecorView()).stream()
                    .anyMatch(view -> view instanceof Button && ((Button) view).getText().toString().equals(label)));
        }
    }

    private void openPreview(ActivityScenario<MainActivity> scenario, boolean teacher) {
        scenario.onActivity(activity -> click(activity, "先看看界面"));
        onView(withText(teacher ? "教师预览" : "学生预览"))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .perform(androidx.test.espresso.action.ViewActions.click());
    }

    private void assertNavigationLabelsFit(MainActivity activity) {
        var navigation = views(activity.getWindow().getDecorView()).stream()
                .filter(view -> view instanceof Button && List.of("课堂", "互动", "报告", "我的")
                        .contains(((Button) view).getText().toString()))
                .map(view -> (Button) view).toList();
        int expected = navigation.stream().anyMatch(button -> button.getText().toString().equals("报告")) ? 4 : 3;
        assertEquals(expected, navigation.size());
        for (var item : navigation) {
            assertEquals("Navigation label must remain on one line", 1, item.getLayout().getLineCount());
            assertEquals("Navigation label must be fully visible", 0, item.getLayout().getEllipsisCount(0));
        }
    }

    private void assertTeacherNavigation(MainActivity activity) {
        var classroomScroll = views(activity.getWindow().getDecorView()).stream()
                .filter(view -> view instanceof android.widget.ScrollView)
                .map(view -> (android.widget.ScrollView) view)
                .findFirst().orElseThrow();
        assertEquals("Teacher classroom must open at the top after login", 0,
                classroomScroll.getScrollY());
        for (String label : List.of("课堂", "互动", "报告", "我的")) {
            assertTrue("Missing teacher navigation entry: " + label, hasButton(activity, label));
        }
        assertEquals(4, views(activity.getWindow().getDecorView()).stream()
                .filter(view -> view instanceof Button && List.of("课堂", "互动", "报告", "我的")
                        .contains(((Button) view).getText().toString()))
                .count());
    }

    @Test public void previewAndAuthenticationAreSeparate() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            screenshot("student-login");
            scenario.onActivity(activity -> { assertFalse(hasText(activity, "教师邀请码")); click(activity, "注册账号"); });
            onView(withText("学生")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            screenshot("student-register");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "注册账号"));
                assertTrue(hasText(activity, "8–16位数字、字母或符号"));
                assertFalse(hasText(activity, "学生注册"));
                assertFalse(hasText(activity, "教师注册"));
            });
            scenario.onActivity(activity -> activity.onBackPressed());
            openPreview(scenario, false);
            screenshot("student-preview");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "此刻的课堂感受"));
                assertNoRepeatedActions(activity);
                click(activity, "互动");
                assertEquals(1, views(activity.getWindow().getDecorView()).stream()
                        .filter(view -> view instanceof TextView && ((TextView) view).getText().toString().equals("互动")).count());
                assertTrue(hasText(activity, "请再讲一次接口和实现的关系。"));
                assertFalse(hasText(activity, "此刻的课堂感受"));
                assertFalse(hasText(activity, "我会用 Emoji 保存的例子补充讲解。"));
                assertFalse(hasText(activity, "接口的职责理解了"));
                assertFalse(hasText(activity, "🤔 困惑"));
                assertNoRepeatedActions(activity);
            });
            screenshot("student-preview-requests");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "已回应"));
                assertTrue(hasText(activity, "🧑‍🏫 现在再讲一遍"));
                assertTrue(hasText(activity, "请再讲一次接口和实现的关系。"));
                assertFalse(hasText(activity, "教师回应"));
                assertNoRepeatedActions(activity);
            });
            screenshot("student-preview-responses");
            scenario.onActivity(activity -> { click(activity, "课堂"); click(activity, "查看感受记录"); });
            awaitText(scenario, "🤔 困惑");
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "请再讲一次接口和实现的关系。"));
                assertFalse(hasText(activity, "接口的职责理解了"));
            });
            screenshot("student-preview-feelings");
            scenario.onActivity(activity -> click(activity, "返回课堂"));
            scenario.onActivity(activity -> click(activity, "🙂 投入"));
            awaitText(scenario, "请先登录");
            scenario.onActivity(activity -> { click(activity, "我的"); click(activity, "退出预览"); });
            screenshot("teacher-login");
            scenario.onActivity(activity -> click(activity, "注册账号"));
            screenshot("registration-role", true);
            onView(withText("教师")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            screenshot("teacher-invitation");
            scenario.onActivity(activity -> { assertTrue(hasText(activity, "验证教师邀请码")); activity.onBackPressed(); });
            openPreview(scenario, true);
            screenshot("teacher-preview");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "26秋软件工程实践（示例教师）"));
                assertTrue(hasText(activity, "课堂 · 接口与实现"));
                assertFalse(hasText(activity, "切换"));
            });
            scenario.onActivity(activity -> click(activity, "标记知识点"));
            onView(withText("当前知识点")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            screenshot("teacher-knowledge-dialog", true);
            onView(withText("保存")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            scenario.onActivity(activity -> click(activity, "发起提问"));
            onView(withText(org.hamcrest.Matchers.startsWith("课末回顾")))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            onView(withText("本轮问题")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withTagValue(is("teaching-input"))).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.withHint("")));
            screenshot("teacher-exit-check-dialog", true);
            onView(withText("发送")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "发起提问"));
                assertTrue(hasText(activity, "进行中的提问 · 1 项"));
                assertFalse(hasText(activity, "本页表达学生"));
                assertFalse(hasText(activity, "当前页没有待回应请求"));
                assertFalse(hasText(activity, "感谢全班"));
                assertFalse(hasText(activity, "新建课堂"));
                assertNoRepeatedActions(activity);
                click(activity, "互动");
                assertTrue(hasText(activity, "请再讲一次接口和实现的关系。"));
                assertFalse(hasText(activity, "发起提问"));
                assertFalse(hasText(activity, "🤔 困惑"));
                assertFalse(hasText(activity, "🧩 部分理解"));
                assertFalse(hasText(activity, "我会用 Emoji 保存的例子补充讲解。"));
                assertNoRepeatedActions(activity);
            });
            screenshot("teacher-preview-interaction");
            scenario.onActivity(activity -> {
                assertTrue(hasText(activity, "已回应"));
                assertTrue(hasText(activity, "🧑‍🏫 现在再讲一遍"));
                assertTrue(hasText(activity, "请再讲一次接口和实现的关系。"));
                assertFalse(hasText(activity, "我的回应"));
                assertFalse(hasText(activity, "📊 随堂理解检查"));
            });
            screenshot("teacher-preview-sent");
            scenario.onActivity(activity -> click(activity, "🙋 请再讲一遍"));
            onView(withText("已回应 · 🧑‍🏫 现在再讲一遍"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            onView(withText("选择回应")).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            onView(org.hamcrest.Matchers.allOf(androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(Button.class),
                    androidx.test.espresso.matcher.ViewMatchers.isClickable(), org.hamcrest.Matchers.not(withText("关闭"))))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            screenshot("teacher-preview-response-readonly", true);
            dismissDialog("关闭");
            scenario.onActivity(activity -> {
                click(activity, "报告");
                // 导航项与报告页标题各有一个"报告"。
                assertEquals(2, views(activity.getWindow().getDecorView()).stream()
                        .filter(view -> view instanceof TextView && ((TextView) view).getText().toString().equals("报告")).count());
                assertTrue(hasText(activity, "请求处理进度"));
                assertNoRepeatedActions(activity);
                assertFalse(hasText(activity, "回应这条 Emoji"));
            });
            screenshot("teacher-preview-report");
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "教学回应"));
                assertFalse(hasText(activity, "统计口径"));
                assertTrue(hasText(activity, "导出 CSV"));
                click(activity, "提问统计");
                assertFalse(hasText(activity, "统计口径"));
                assertFalse(hasText(activity, "AI观测"));
                assertFalse(hasText(activity, "我会用 Emoji 保存的例子补充讲解。"));
            });
            screenshot("teacher-preview-check-report");
            scenario.onActivity(activity -> click(activity, "导出 CSV"));
            awaitText(scenario, "预览不能导出真实报告");
            scenario.onActivity(activity -> click(activity, "我的"));
            scenario.onActivity(activity -> {
                assertFalse(hasText(activity, "管理账号与使用偏好"));
                assertFalse(hasText(activity, "班级管理"));
                assertEquals(1, views(activity.getWindow().getDecorView()).stream()
                        .filter(view -> view instanceof TextView && ((TextView) view).getText().toString().equals("我的")).count());
            });
            screenshot("teacher-profile");
            scenario.onActivity(activity -> { click(activity, "课堂"); click(activity, "班级管理"); });
            scenario.onActivity(activity -> assertTrue(hasText(activity, "创建新的班级")));
            screenshot("teacher-preview-members");
        }
    }
}
