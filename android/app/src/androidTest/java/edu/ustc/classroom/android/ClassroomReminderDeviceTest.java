package edu.ustc.classroom.android;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.*;

import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

public class ClassroomReminderDeviceTest {
    private static final String ORIGIN = "http://10.0.2.2:8080";
    private static final String PASSWORD = "fixture-pass123";
    private String teacher;
    private ApiClient teacherApi;
    private ApiClient studentApi;
    private JSONObject group;
    private JSONObject lesson;

    @Before public void fixture() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        new SavedLogin(context).clear();
        ClassroomNotifications.stop(context);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        teacher = "catchup-t-" + suffix;
        teacherApi = new ApiClient(ORIGIN, teacher, PASSWORD);
        teacherApi.register("提醒教师", "android-test-invitation-only"); teacherApi.login();
        studentApi = new ApiClient(ORIGIN, "catchup-s-" + suffix, PASSWORD);
        studentApi.register("提醒学生", null); studentApi.login();
        group = new JSONObject(teacherApi.json("/teaching/groups", TeachingScreen.object("name", "记忆班级A").toString()));
        lesson = new JSONObject(teacherApi.json("/teaching/groups/" + group.getString("id") + "/lessons",
                TeachingScreen.object("name", "提醒课堂").toString()));
        studentApi.json("/teaching/join", TeachingScreen.object("code", group.getString("joinCode")).toString());
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/state", "{\"state\":\"LIVE\"}");
    }

    private List<View> views(View view) {
        var result = new ArrayList<View>(); result.add(view);
        if (view instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) { result.addAll(views(parent.getChildAt(i))); }
        }
        return result;
    }

    private void button(MainActivity activity, String label) {
        var target = views(activity.getWindow().getDecorView()).stream()
                .filter(v -> v instanceof Button b && b.getText().toString().equals(label)).findFirst().orElseThrow();
        assertTrue(target.isEnabled()); assertTrue(target.performClick());
    }

    private void login(ActivityScenario<MainActivity> scenario) {
        scenario.onActivity(activity -> {
            button(activity, "服务地址设置");
            ((EditText) activity.findViewById(android.R.id.content).findViewWithTag("server")).setText(ORIGIN);
            button(activity, "保存设置");
            ((EditText) activity.findViewById(android.R.id.content).findViewWithTag("username")).setText(teacher);
            ((EditText) activity.findViewById(android.R.id.content).findViewWithTag("password")).setText(PASSWORD);
            button(activity, "登录");
        });
        onView(withText("暂不开启")).inRoot(isDialog()).perform(click());
    }

    private void await(ActivityScenario<MainActivity> scenario, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20000;
        var found = new AtomicBoolean();
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> found.set(views(activity.getWindow().getDecorView()).stream()
                    .anyMatch(v -> v instanceof TextView t && t.isShown() && t.getText().toString().contains(expected))
                    && views(activity.getWindow().getDecorView()).stream().filter(v -> v instanceof Button).allMatch(View::isEnabled)));
            if (found.get()) { return; }
            Thread.sleep(100);
        }
        fail("Missing result: " + expected);
    }

    private void awaitDialog(String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline) {
            try { onView(withText(expected)).inRoot(isDialog()).check((view, failure) -> assertNull(failure)); return; }
            catch (AssertionError missing) { Thread.sleep(100); }
        }
        fail("Missing dialog: " + expected);
    }

    private JSONObject request(String code) throws Exception {
        return new JSONObject(studentApi.json("/teaching/lessons/" + lesson.getLong("id") + "/events",
                TeachingScreen.object("kind", "REQUEST", "code", code, "note", "接口职责", "parentId", JSONObject.NULL,
                        "requestKey", UUID.randomUUID().toString()).toString()));
    }

    @Test public void firstForegroundReadCatchesOnlyPendingRequestsAndDoesNotRepeatAfterPresentation() throws Exception {
        var responded = request("SLOWER");
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/events",
                TeachingScreen.object("kind", "RESPONSE", "code", "SLOWING", "note", "", "parentId", responded.getString("id"),
                        "requestKey", UUID.randomUUID().toString()).toString());
        var withdrawn = request("EXAMPLE");
        studentApi.json("/teaching/lessons/" + lesson.getLong("id") + "/events/" + withdrawn.getString("id") + "/state",
                "{\"state\":\"WITHDRAWN\"}");
        request("REPEAT");
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario);
            awaitDialog("提醒课堂\n🙋 请再讲一遍");
            onView(withText("稍后查看")).inRoot(isDialog()).perform(click());
            await(scenario, "暂停收集");
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            Thread.sleep(6000);
            onView(withText("收到学生请求")).check(doesNotExist());
        }
    }

    @Test public void selectedClassAndLessonAreRestoredAfterLogoutAndLogin() throws Exception {
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/state", "{\"state\":\"ENDED\"}");
        teacherApi.json("/teaching/groups/" + group.getString("id") + "/lessons", TeachingScreen.object("name", "较新课堂").toString());
        var other = new JSONObject(teacherApi.json("/teaching/groups", TeachingScreen.object("name", "记忆班级B").toString()));
        teacherApi.json("/teaching/groups/" + other.getString("id") + "/lessons", TeachingScreen.object("name", "另一班课堂").toString());
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario); await(scenario, "另一班课堂");
            scenario.onActivity(activity -> views(activity.getWindow().getDecorView()).stream()
                    .filter(v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith("选择班级，"))
                    .findFirst().orElseThrow().performClick());
            onView(withText(startsWith("记忆班级A"))).inRoot(isDialog()).perform(click());
            await(scenario, "较新课堂");
            scenario.onActivity(activity -> views(activity.getWindow().getDecorView()).stream()
                    .filter(v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith("选择课堂，"))
                    .findFirst().orElseThrow().performClick());
            onView(withText("提醒课堂")).inRoot(isDialog()).perform(click());
            await(scenario, "提醒课堂");
            scenario.onActivity(activity -> { button(activity, "我的"); button(activity, "退出当前登录"); });
            await(scenario, "登录");
            login(scenario); await(scenario, "提醒课堂");
            scenario.onActivity(activity -> {
                var saved = new ClassroomSelection(activity).load(ORIGIN, teacher);
                assertEquals(group.optString("id"), saved.groupId());
                assertEquals(lesson.optLong("id"), saved.lessonId());
            });
        }
    }
}
