package edu.ustc.classroom.android;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.junit.Test;

/** Controlled asynchronous responses distinguish loading, empty and failed classroom reads. */
public class TeachingReadStateTest {
    private static final class Screen implements TeachingScreen.Host {
        private final LinearLayout parent;
        private final TeachingScreen teaching;
        private final ArrayDeque<Consumer<String>> pending = new ArrayDeque<>();
        private final ArrayDeque<Consumer<String>> background = new ArrayDeque<>();
        private String mode;
        private String username = "示例学生";
        private boolean returnedToProfile;
        private int submittedReplies;

        Screen(Activity activity, String mode) {
            this.mode = mode;
            var ui = new UiKit(activity);
            parent = ui.column();
            activity.setContentView(parent);
            teaching = new TeachingScreen(activity, ui, this);
            teaching.reload();
        }
        @Override public void request(String path, JSONObject body, Consumer<String> result) {
            if (body != null && "ANSWER".equals(body.optString("kind"))) { submittedReplies++; }
            pending.add(result);
        }
        @Override public void optionalRequest(String path, Consumer<String> result, Consumer<String> failure) {
            throw new AssertionError("Unexpected auxiliary read: " + path);
        }
        @Override public void refreshInBackground(String path, Consumer<String> result,
                                                   Consumer<java.io.IOException> failure) { background.add(result); }
        @Override public void redraw() {
            parent.removeAllViews();
            teaching.show(parent, mode, false, false, username);
        }
        @Override public void message(String text) { }
        @Override public void capture(long lessonId, String name) { }
        @Override public void export(String name, String csv) { }
        @Override public void open(String destination) { returnedToProfile = "profile".equals(destination); }
        void reply(String response) { pending.remove().accept(response); }
        void select(String target) { mode = target; teaching.selectRoot(target); redraw(); }
        void openCheck() { findCheck(parent).performClick(); }
        private Button findCheck(View view) {
            if (view instanceof Button button && button.getText().toString().startsWith("📊 随堂理解检查")) {
                return button;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    var check = findCheck(group.getChildAt(i));
                    if (check != null) { return check; }
                }
            }
            return null;
        }
        boolean contains(String text) { return contains(parent, text); }
        private boolean contains(View view, String text) {
            if (view instanceof TextView label && label.getText().toString().contains(text)) { return true; }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    if (contains(group.getChildAt(i), text)) { return true; }
                }
            }
            return false;
        }
    }

    private static String lessons() { return "[{\"id\":7,\"name\":\"课堂 · 接口与实现\"}]"; }
    private static String snapshot(PreviewLesson fixture) {
        var source = fixture.snapshot();
        return TeachingScreen.object("lesson", TeachingScreen.object("id", 7, "name", "课堂 · 接口与实现",
                        "state", "LIVE", "topic", "DAO 与业务逻辑的边界"),
                "events", source.optJSONArray("events"), "openChecks", source.optJSONArray("openChecks"),
                "pendingRequests", source.optJSONArray("pendingRequests"), "pendingTotal", 0,
                "responses", source.optJSONObject("responses")).toString();
    }

    @Test public void joinedClassroomNeverShowsEmptyDuringItsReadChain() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var fixture = new PreviewLesson(false);
                var screen = new Screen(activity, "classroom");
                screen.reply(fixture.groups().toString());
                assertTrue(screen.contains("正在读取班级与课堂"));
                assertFalse(screen.contains("从一间课堂开始"));
                screen.reply(lessons());
                assertTrue(screen.contains("正在读取班级与课堂"));
                assertFalse(screen.contains("从一间课堂开始"));
                screen.reply(snapshot(fixture));
                assertTrue(screen.contains("接口与实现"));
                assertFalse(screen.contains("正在读取班级与课堂"));
                assertFalse(screen.contains("从一间课堂开始"));
            });
        }
    }

    @Test public void failedSnapshotShowsRetryInsteadOfAnEmptyClassroom() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var fixture = new PreviewLesson(false);
                var screen = new Screen(activity, "classroom");
                screen.reply(fixture.groups().toString());
                screen.reply(lessons());
                screen.teaching.failed("连接超时，请检查网络后重试。");
                assertTrue(screen.contains("读取失败"));
                assertTrue(screen.contains("重试读取"));
                assertFalse(screen.contains("从一间课堂开始"));
            });
        }
    }

    @Test public void warmTabAndResumeKeepKnownContentAndIgnoreResponsesFromPreviousTab() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var fixture = new PreviewLesson(false);
            var reference = new java.util.concurrent.atomic.AtomicReference<Screen>();
            scenario.onActivity(activity -> {
                var screen = new Screen(activity, "classroom");
                reference.set(screen);
                screen.reply(fixture.groups().toString());
                screen.reply(lessons());
                screen.reply(snapshot(fixture));
                screen.select("interaction");
                assertTrue(screen.contains("正在读取课堂"));
            });
            scenario.onActivity(activity -> {
                var screen = reference.get();
                screen.reply(snapshot(fixture));
                screen.select("classroom");
                assertTrue(screen.contains("接口与实现"));
                assertFalse(screen.contains("正在读取课堂"));
                assertFalse(screen.teaching.selectRoot("classroom"));
            });
            scenario.onActivity(activity -> {
                var screen = reference.get();
                screen.select("interaction");
                screen.background.remove().accept(snapshot(fixture).replace("接口与实现", "不应串页"));
                assertFalse(screen.contains("不应串页"));
                assertFalse(screen.contains("正在读取课堂"));
            });
            scenario.onActivity(activity -> {
                var screen = reference.get();
                screen.teaching.refreshAfterResume();
                assertFalse(screen.contains("正在读取课堂"));
                assertTrue(screen.pending.isEmpty());
                screen.teaching.reset();
                while (!screen.background.isEmpty()) { screen.background.remove().accept(snapshot(fixture)); }
                assertFalse(screen.teaching.contentReady());
            });
        }
    }

    @Test public void emptyInteractionHasItsOwnInstructions() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var screen = new Screen(activity, "interaction");
                screen.reply("[]");
                assertTrue(screen.contains("暂无课堂互动"));
                assertTrue(screen.contains("向教师发送请求后，可在这里查看回应。"));
                assertFalse(screen.contains("从一间课堂开始"));
            });
        }
    }

    @Test public void acceptedReplySurvivesAStaleSnapshotAndClearsOnLogout() {
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            var fixture = new PreviewLesson(false);
            var screen = new java.util.concurrent.atomic.AtomicReference<Screen>();
            scenario.onActivity(activity -> {
                var target = new Screen(activity, "classroom");
                screen.set(target);
                target.reply(fixture.groups().toString());
                target.reply(lessons());
                target.reply(snapshot(fixture));
                assertTrue(target.contains("待回复"));
                target.openCheck();
            });
            onView(withContentDescription("💡 理解了")).inRoot(isDialog()).perform(click());
            scenario.onActivity(activity -> {
                var target = screen.get();
                target.reply("{}");
                assertTrue(target.contains("已回复"));
                assertFalse(target.contains("待回复"));
                target.teaching.reload();
                target.reply(fixture.groups().toString());
                target.reply(lessons());
                target.reply(snapshot(fixture));
                assertFalse(target.contains("待回复"));
                target.openCheck();
            });
            onView(withContentDescription("💡 理解了")).inRoot(isDialog()).check(doesNotExist());
            onView(withText("已回复")).inRoot(isDialog()).check((view, error) -> assertTrue(error == null));
            scenario.onActivity(activity -> {
                var target = screen.get();
                assertEquals(1, target.submittedReplies);
                target.teaching.reset();
                target.username = "另一个同学";
                target.teaching.reload();
                target.reply(fixture.groups().toString());
                target.reply(lessons());
                target.reply(snapshot(fixture));
                assertTrue(target.contains("待回复"));
                assertFalse(target.contains("已回复"));
            });
        }
    }
}
