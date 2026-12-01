package edu.ustc.classroom.android;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.android.material.button.MaterialButton;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

public class ClassroomRevisionTest {
    private static final String ORIGIN = "http://10.0.2.2:8080";
    private static final String PASSWORD = "fixture-pass123";
    private String teacher, student;
    private ApiClient teacherApi, studentApi;
    private JSONObject group, lesson;

    private List<View> views(View view) {
        var all = new ArrayList<View>(); all.add(view);
        if (view instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) { all.addAll(views(parent.getChildAt(i))); }
        }
        return all;
    }
    private void button(MainActivity activity, String label) {
        views(activity.getWindow().getDecorView()).stream()
                .filter(v -> v instanceof Button b && b.getText().toString().equals(label))
                .findFirst().orElseThrow().performClick();
    }
    private void field(MainActivity activity, String tag, String value) {
        ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(value);
    }
    private void await(ActivityScenario<MainActivity> scenario, String label) throws Exception {
        var found = new AtomicBoolean();
        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> found.set(views(activity.getWindow().getDecorView()).stream()
                    .anyMatch(v -> v instanceof TextView t && t.isShown() && t.getText().toString().contains(label))));
            if (found.get()) { return; }
            Thread.sleep(100);
        }
        throw new AssertionError("Missing result: " + label);
    }
    private void awaitDialog(String text) throws Exception {
        long deadline = System.currentTimeMillis() + 15000;
        AssertionError last = null;
        while (System.currentTimeMillis() < deadline) {
            try { onView(withText(text)).inRoot(isDialog()).check((view, error) -> assertNull(error)); return; }
            catch (AssertionError error) { last = error; Thread.sleep(100); }
        }
        throw last == null ? new AssertionError(text) : last;
    }
    @Before public void fixture() throws Exception {
        new SavedLogin(InstrumentationRegistry.getInstrumentation().getTargetContext()).clear();
        String id = UUID.randomUUID().toString().substring(0, 8);
        teacher = "rev-t-" + id; student = "rev-s-" + id;
        teacherApi = new ApiClient(ORIGIN, teacher, PASSWORD);
        teacherApi.register("核对教师", "android-test-invitation-only"); teacherApi.login();
        studentApi = new ApiClient(ORIGIN, student, PASSWORD);
        studentApi.register("核对学生", null); studentApi.login();
        group = new JSONObject(teacherApi.json("/teaching/groups", TeachingScreen.object("name", "核对班级").toString()));
        lesson = new JSONObject(teacherApi.json("/teaching/groups/" + group.getString("id") + "/lessons",
                TeachingScreen.object("name", "核对课堂").toString()));
    }
    private void login(ActivityScenario<MainActivity> scenario, String account) {
        scenario.onActivity(activity -> {
            button(activity, "服务地址设置"); field(activity, "server", ORIGIN); button(activity, "保存设置");
            field(activity, "username", account); field(activity, "password", PASSWORD); button(activity, "登录");
        });
        onView(withText("暂不开启")).inRoot(isDialog()).perform(click());
    }
    private void awaitMessageBaseline(ActivityScenario<MainActivity> scenario, String account) throws Exception {
        var ready = new AtomicBoolean();
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> ready.set(activity.getSharedPreferences("classroom_messages", 0)
                    .contains(ORIGIN + "|" + account)));
            if (ready.get()) { return; }
            Thread.sleep(100);
        }
        fail("Missing classroom message baseline");
    }
    private JSONObject event(ApiClient api, String kind, String code, String note, String parent) throws Exception {
        return new JSONObject(api.json("/teaching/lessons/" + lesson.getLong("id") + "/events",
                TeachingScreen.object("kind", kind, "code", code, "note", note,
                        "parentId", parent == null ? JSONObject.NULL : parent, "requestKey", UUID.randomUUID().toString()).toString()));
    }
    @Test public void decorativeBackgroundRemainsIdenticalAcrossRedrawsAndAlphaChanges() {
        var background = new ObservatoryDrawable(18); background.setBounds(0, 0, 400, 160);
        var first = Bitmap.createBitmap(400, 160, Bitmap.Config.ARGB_8888);
        background.draw(new Canvas(first));
        for (int i = 0; i < 5; i++) {
            var next = Bitmap.createBitmap(400, 160, Bitmap.Config.ARGB_8888);
            background.draw(new Canvas(next)); assertTrue(first.sameAs(next));
        }
        background.setAlpha(80); background.draw(new Canvas(Bitmap.createBitmap(400, 160, Bitmap.Config.ARGB_8888)));
        background.setAlpha(255);
        var restored = Bitmap.createBitmap(400, 160, Bitmap.Config.ARGB_8888);
        background.draw(new Canvas(restored)); assertTrue(first.sameAs(restored));
    }
    @Test public void classroomAlertsReachBothRolesDespiteDecliningBackgroundNotifications() throws Exception {
        studentApi.json("/teaching/join", TeachingScreen.object("code", group.getString("joinCode")).toString());
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/state", "{\"state\":\"LIVE\"}");
        JSONObject request;
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, teacher);
            await(scenario, "暂停收集");
            awaitMessageBaseline(scenario, teacher);
            request = event(studentApi, "REQUEST", "REPEAT", "事务规则", null);
            scenario.onActivity(activity -> button(activity, "互动"));
            awaitDialog("核对课堂\n🙋 请再讲一遍");
            onView(withText("稍后查看")).inRoot(isDialog()).perform(click());
        }
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, student);
            await(scenario, "此刻的课堂感受");
            awaitMessageBaseline(scenario, student);
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);
            event(teacherApi, "RESPONSE", "AGAIN", "", request.getString("id"));
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
            awaitDialog("教师已回应 · 核对课堂\n🧑‍🏫 现在再讲一遍");
        }
    }
    @Test public void joinedStudentNavigatesToClassroomAndOwnDetailOmitsName() throws Exception {
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/state", "{\"state\":\"LIVE\"}");
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, student); await(scenario, "从一间课堂开始");
            scenario.onActivity(activity -> { button(activity, "我的"); button(activity, "我的班级"); });
            await(scenario, "返回我的");
            scenario.onActivity(activity -> button(activity, "加入班级"));
            onView(withTagValue(is((Object) "teaching-input"))).inRoot(isDialog()).perform(replaceText(group.getString("joinCode")));
            onView(withText("加入")).inRoot(isDialog()).perform(click());
            await(scenario, "此刻的课堂感受"); await(scenario, "已加入班级");
            event(studentApi, "REQUEST", "REPEAT", "需求分析的步骤", null);
            scenario.onActivity(activity -> button(activity, "互动")); await(scenario, "请再讲一遍：需求分析的步骤");
            scenario.onActivity(activity -> views(activity.getWindow().getDecorView()).stream()
                    .filter(v -> v instanceof Button b && b.getText().toString().contains("请再讲一遍：需求分析的步骤"))
                    .findFirst().orElseThrow().performClick());
            onView(withText("🙋 请再讲一遍：需求分析的步骤")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error);
                var texts = views(view.getRootView()).stream().filter(v -> v instanceof TextView).map(v -> (TextView) v).toList();
                assertFalse(texts.stream().anyMatch(t -> t.getText().toString().contains("核对学生")));
                assertFalse(texts.stream().anyMatch(t -> t.getText().toString().contains("请求说明")));
            });
        }
    }
    @Test public void teacherSeesLiveCheckResultsAndUsesRealNameForRemoval() throws Exception {
        studentApi.json("/teaching/join", TeachingScreen.object("code", group.getString("joinCode")).toString());
        teacherApi.json("/teaching/lessons/" + lesson.getLong("id") + "/state", "{\"state\":\"LIVE\"}");
        var check = event(teacherApi, "CHECK", "UNDERSTANDING", "本轮核对问题", null);
        event(studentApi, "ANSWER", "UNDERSTOOD", "", check.getString("id"));
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, teacher); await(scenario, "暂停收集");
            scenario.onActivity(activity -> {
                var buttons = views(activity.getWindow().getDecorView()).stream().filter(v -> v instanceof MaterialButton)
                        .map(v -> (MaterialButton) v).toList();
                var pause = buttons.stream().filter(v -> v.getText().toString().equals("暂停收集")).findFirst().orElseThrow();
                var end = buttons.stream().filter(v -> v.getText().toString().equals("结束课堂")).findFirst().orElseThrow();
                assertEquals(pause.getBackgroundTintList().getDefaultColor(), end.getBackgroundTintList().getDefaultColor());
                buttons.stream().filter(v -> v.getText().toString().contains("随堂理解检查")).findFirst().orElseThrow().performClick();
            });
            awaitDialog("已回复 1 / 1 人");
            awaitDialog("💡 理解了 1 人");
            var peer = new ApiClient(ORIGIN, student + "-peer", PASSWORD);
            peer.register("另一名学生", null);
            peer.login();
            peer.json("/teaching/join", TeachingScreen.object("code", group.getString("joinCode")).toString());
            event(peer, "ANSWER", "UNCLEAR", "", check.getString("id"));
            onView(withText("刷新结果")).inRoot(isDialog()).perform(click());
            awaitDialog("已回复 2 / 2 人");
            awaitDialog("❓ 还没理解 1 人");
            onView(withText("关闭")).inRoot(isDialog()).perform(click());
            scenario.onActivity(activity -> button(activity, "班级管理")); await(scenario, "核对学生");
            scenario.onActivity(activity -> button(activity, "移出"));
            onView(withText("确认移出学生：核对学生？")).inRoot(isDialog()).check((view, error) -> assertNull(error));
            onView(withText("取消")).inRoot(isDialog()).perform(click());
        }
    }
    @Test public void markedTopicIsVisibleInClassroomAndFeedbackReport() throws Exception {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            login(scenario, teacher);
            await(scenario, "标记知识点");
            scenario.onActivity(activity -> button(activity, "标记知识点"));
            onView(withTagValue(is((Object) "teaching-input"))).inRoot(isDialog())
                    .perform(replaceText("接口与实现"));
            onView(withText("保存")).inRoot(isDialog()).perform(click());
            await(scenario, "已标记知识点");
            await(scenario, "当前知识点 · 接口与实现");
            scenario.onActivity(activity -> button(activity, "标记知识点"));
            onView(withTagValue(is((Object) "teaching-input"))).inRoot(isDialog())
                    .check((view, error) -> {
                        assertNull(error);
                        assertEquals("接口与实现", ((EditText) view).getText().toString());
                    });
            onView(withText("取消")).inRoot(isDialog()).perform(click());
            scenario.onActivity(activity -> button(activity, "报告"));
            await(scenario, "当前知识点 · 接口与实现");
            await(scenario, "最近5分钟的感受");
        }
    }
}
