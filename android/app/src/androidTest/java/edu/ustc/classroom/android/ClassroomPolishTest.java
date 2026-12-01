package edu.ustc.classroom.android;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

import android.content.ClipboardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

public class ClassroomPolishTest {
    private static final String ORIGIN = "http://10.0.2.2:8080";

    @Before public void clearDisposableSavedLogin() {
        new SavedLogin(InstrumentationRegistry.getInstrumentation().getTargetContext()).clear();
    }

    private List<View> views(View view) {
        var all = new ArrayList<View>(); all.add(view);
        if (view instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) { all.addAll(views(parent.getChildAt(i))); }
        }
        return all;
    }
    private void clickButton(MainActivity activity, String text) {
        var button = views(activity.getWindow().getDecorView()).stream()
                .filter(v -> v instanceof Button b && b.getText().toString().equals(text))
                .findFirst().orElseThrow();
        assertTrue(button.isEnabled()); button.performClick();
    }
    private void field(MainActivity activity, String tag, String text) {
        ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(text);
    }
    private void server(MainActivity activity) {
        clickButton(activity, "服务地址设置"); field(activity, "server", ORIGIN); clickButton(activity, "保存设置");
    }
    private void awaitText(ActivityScenario<MainActivity> scenario, String text) throws Exception {
        var found = new AtomicBoolean();
        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity(activity -> found.set(views(activity.getWindow().getDecorView()).stream()
                    .anyMatch(v -> v instanceof TextView t && t.isShown() && t.getText().toString().contains(text))));
            if (found.get()) { return; }
            Thread.sleep(100);
        }
        throw new AssertionError("Missing result: " + text);
    }
    private void dialogInput(String value) {
        onView(withTagValue(is((Object) "teaching-input"))).inRoot(isDialog()).perform(replaceText(value));
    }

    @Test public void recoveryNamesAdministratorAndCopiesBeforeOpeningEmailDraft() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var filter = new IntentFilter(Intent.ACTION_SENDTO); filter.addDataScheme("mailto");
        var monitor = instrumentation.addMonitor(filter, null, true);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> clickButton(activity, "忘记密码"));
            onView(withText("管理员邮箱")).inRoot(isDialog()).check((view, error) -> assertNull(error));
            onView(withTagValue(is((Object) "copy-administrator-email"))).inRoot(isDialog()).check((view, error) -> {
                assertNull(error);
                var button = (MaterialButton) view;
                assertEquals("复制", button.getText().toString());
                assertTrue(button.getStrokeWidth() > 0);
                View email = ((ViewGroup) button.getParent()).findViewWithTag("administrator-email");
                assertTrue(email.getRight() <= button.getLeft());
            }).perform(click());
            scenario.onActivity(activity -> assertEquals(BuildConfig.SUPPORT_EMAIL,
                    activity.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString()));
            scenario.onActivity(activity -> activity.getSystemService(ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("isolated fixture", "previous clipboard")));
            onView(withText("联系管理员")).inRoot(isDialog()).perform(click());
            scenario.onActivity(activity -> assertEquals(BuildConfig.SUPPORT_EMAIL,
                    activity.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString()));
            assertTrue(monitor.getHits() > 0);
        } finally { instrumentation.removeMonitor(monitor); }
    }

    @Test public void shortPasswordStaysBelowItsFieldWithoutSendingLogin() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                server(activity); field(activity, "username", "student"); field(activity, "password", "short");
                clickButton(activity, "登录");
                EditText password = activity.getWindow().getDecorView().findViewWithTag("password");
                android.view.ViewParent parent = password.getParent();
                while (!(parent instanceof TextInputLayout)) { parent = parent.getParent(); }
                assertEquals("密码应不少于8个字符", ((TextInputLayout) parent).getError());
                assertFalse(activity.getWindow().getDecorView().findViewWithTag("top-notice").isShown());
                assertTrue(password.isEnabled());
            });
        }
    }

    @Test public void teacherManagesEmptyClassRenamesCopiesAndListsLessons() throws Exception {
        String account = "polish-" + java.util.UUID.randomUUID().toString().substring(0, 10);
        var api = new ApiClient(ORIGIN, account, "fixture-pass123");
        api.register("界面测试教师", "android-test-invitation-only"); api.login();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                server(activity); field(activity, "username", account); field(activity, "password", "fixture-pass123");
                clickButton(activity, "登录");
            });
            onView(withText("暂不开启")).inRoot(isDialog()).perform(click());
            awaitText(scenario, "从一间课堂开始");
            scenario.onActivity(activity -> clickButton(activity, "创建班级"));
            dialogInput("一个测试班级"); onView(withText("创建")).inRoot(isDialog()).perform(click());
            awaitText(scenario, "班级管理");
            scenario.onActivity(activity -> {
                View selector = views(activity.getWindow().getDecorView()).stream()
                        .filter(v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith("选择班级，"))
                        .findFirst().orElseThrow();
                assertTrue(selector.isClickable()); selector.performClick();
            });
            onView(withText("选择班级")).inRoot(isDialog()).check((view, error) -> assertNull(error));
            androidx.test.espresso.Espresso.pressBack();
            scenario.onActivity(activity -> clickButton(activity, "班级管理"));
            awaitText(scenario, "课堂列表");
            scenario.onActivity(activity -> clickButton(activity, "修改班级名称"));
            dialogInput("改名后的班级"); onView(withText("保存")).inRoot(isDialog()).perform(click());
            awaitText(scenario, "改名后的班级");
            scenario.onActivity(activity -> {
                var copy = (MaterialButton) activity.getWindow().getDecorView().findViewWithTag("copy-group-join-code");
                assertTrue(copy.getStrokeWidth() > 0); assertEquals("复制", copy.getText().toString()); copy.performClick();
            });
            var groups = new org.json.JSONArray(api.json("/teaching/groups", null));
            JSONObject group = groups.getJSONObject(0);
            assertEquals("改名后的班级", group.getString("rawName"));
            scenario.onActivity(activity -> assertEquals(group.optString("joinCode"),
                    activity.getSystemService(ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString()));
            scenario.onActivity(activity -> clickButton(activity, "关闭加入入口"));
            awaitText(scenario, "加入入口已关闭");
            scenario.onActivity(activity -> clickButton(activity, "开启加入入口"));
            awaitText(scenario, "加入入口已开启");
            scenario.onActivity(activity -> clickButton(activity, "新建课堂"));
            onView(withText("创建")).inRoot(isDialog()).perform(click());
            onView(withText("课堂名称应不少于1个字")).inRoot(isDialog()).check((view, error) -> assertNull(error));
            assertEquals(0, new org.json.JSONArray(api.json("/teaching/groups/" + group.getString("id") + "/lessons", null)).length());
            dialogInput("第一节课堂"); onView(withText("创建")).inRoot(isDialog()).perform(click());
            awaitText(scenario, "第一节课堂");
            scenario.onActivity(activity -> clickButton(activity, "新建课堂"));
            dialogInput("第二节课堂"); onView(withText("创建")).inRoot(isDialog()).perform(click());
            awaitText(scenario, "第二节课堂");
            scenario.onActivity(activity -> {
                assertTrue(views(activity.getWindow().getDecorView()).stream().anyMatch(v -> v instanceof TextView t && t.getText().toString().contains("第一节课堂")));
                clickButton(activity, "返回");
            });
            awaitText(scenario, "开始课堂");
            scenario.onActivity(activity -> assertTrue(views(activity.getWindow().getDecorView()).stream()
                    .anyMatch(v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith("选择课堂，"))));
        }
    }
}
