package edu.ustc.classroom.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String FILING_LOOKUP_URL = "https://beian.miit.gov.cn/";
    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "password", "password123", "12345678", "123456789", "qwerty123", "admin123", "abcdefgh");
    private enum Page { LOGIN, INVITATION, REGISTER, SETTINGS, CLASSROOM, CAPTURE, PROFILE, PASSWORD, CLOSURE, REPORT, INTERACTION, GROUPS }
    private record LoginResult(ApiClient client, String role, String notice) { }
    private record ControlState(boolean enabled, float alpha) { }
    private static final int PICK_MEDIA = 1;
    private static final int TAKE_PHOTO = 2;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2));
    private final ThreadPoolExecutor pageReader = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.DiscardOldestPolicy());
    private UiKit ui;
    private TeachingScreen teaching;
    private LinearLayout root;
    private LinearLayout content;
    private TextView status;
    private androidx.swiperefreshlayout.widget.SwipeRefreshLayout refreshLayout;
    private Page page = Page.LOGIN;
    private Page settingsOrigin = Page.LOGIN;
    private String server = "";
    private ServiceEndpoint serviceEndpoint;
    private String username = "";
    private String teacherInvitation = "";
    private boolean teacher;
    private boolean preview;
    private boolean busy;
    private ApiClient client;
    private SavedLogin savedLogin;
    private ClassroomSelection savedSelection;
    private long analysisLessonId = -1;
    private String analysisLessonName = "";
    private Uri selected;
    private Uri cameraOutput;
    private String requestKey;
    private String taskSummary = "尚未提交分析任务";
    private JSONArray analysisTasks = new JSONArray();
    private boolean analysisTasksLoaded;
    private String analysisTasksError = "";
    private final IdentityHashMap<View, ControlState> controlStates = new IdentityHashMap<>();
    private ScrollView scroller;
    private Page renderedPage;
    private final java.util.Map<String, Integer> scrollPositions = new java.util.LinkedHashMap<>();
    private String renderedScrollScope;
    private boolean renderedScrollableContent;
    private boolean restoringScroll;
    private Runnable cancelAction;
    private android.widget.Button cancelButton;
    private volatile boolean uploadCancelled;
    private com.google.android.material.progressindicator.LinearProgressIndicator busyBar;
    private final android.os.Handler notificationHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService notificationWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean notificationRead;
    private boolean foreground;
    private boolean notificationOfferShowing;
    private AppUpdater updater;
    private android.widget.Button notificationControl;
    private ApiClient notificationPermissionClient;
    private ApiClient notificationFeedbackClient;
    private Boolean notificationFeedbackOpening;
    private Runnable hideNotice;
    private final Runnable notificationStateChanged = this::notificationStateChanged;
    private androidx.appcompat.app.AlertDialog incomingDialog;
    private final Runnable notificationPoll = new Runnable() {
        @Override public void run() {
            if (!foreground) { return; }
            if (client != null && !client.passwordChangeRequired() && !preview && !notificationRead) {
                ApiClient current = client;
                notificationRead = true;
                notificationWorker.execute(() -> {
                    try {
                        var inbox = current.notifications();
                        if (inbox == null) { return; }
                        runOnUiThread(() -> {
                            boolean presented = false;
                            try { presented = incomingNotifications(current, inbox); }
                            finally { current.completeNotifications(inbox, presented); }
                        });
                    } catch (IOException | JSONException ignored) {
                        // Keep the cursor so a later successful poll can recover unread events.
                    } finally { runOnUiThread(() -> notificationRead = false); }
                });
            }
            notificationHandler.postDelayed(this, 5000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        ClassroomNotifications.observeState(notificationStateChanged);
        refreshNotificationControl();
        ClassroomNotifications.foregroundAlert = (current, inbox, complete) -> runOnUiThread(() -> {
            boolean presented = false;
            try { presented = incomingNotifications(current, inbox); }
            finally { complete.accept(presented); }
        });
        checkClassroomMessages();
        if (!busy && List.of(Page.CLASSROOM, Page.INTERACTION, Page.REPORT).contains(page)) {
            teaching.refreshAfterResume();
        }
        if (updater != null) { updater.resumed(); }
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            checkClassroomMessages();
            if (updater != null) { updater.focused(); }
        }
    }
    private void checkClassroomMessages() {
        if (!foreground) { return; }
        notificationHandler.removeCallbacks(notificationPoll);
        notificationHandler.post(notificationPoll);
    }
    @Override protected void onPause() {
        foreground = false;
        pageReader.getQueue().clear();
        if (updater != null) { updater.paused(); }
        ClassroomNotifications.removeStateObserver(notificationStateChanged);
        ClassroomNotifications.foregroundAlert = null;
        notificationHandler.removeCallbacks(notificationPoll);
        super.onPause();
    }
    private boolean incomingNotifications(ApiClient current, NotificationBatch inbox) {
        if (!foreground || client != current || preview || busy || notificationOfferShowing || isDestroyed() || isFinishing()) { return false; }
        if (inbox.items().isEmpty()) { return true; }
        if (!hasWindowFocus() || incomingDialog != null && incomingDialog.isShowing()) { return false; }
        var item = inbox.items().get(0);
        if (inbox.items().size() == 1) {
            return incomingAlert(item.title(), item.classroom() + (item.opensClassroom() ? ""
                    : "\n" + ClassroomNotifications.noticeText(item.code())), item.lessonId(), item.opensClassroom());
        }
        String text = inbox.items().stream()
                .map(notice -> notice.classroom() + " · " + notice.title())
                .collect(java.util.stream.Collectors.joining("\n"));
        return incomingAlert("课堂消息", text, item.lessonId(), item.opensClassroom());
    }
    private boolean incomingAlert(String title, String text, long lesson, boolean classroom) {
        if (!foreground || client == null || isDestroyed() || isFinishing()) { return false; }
        incomingDialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(title).setMessage(text).setNegativeButton("稍后查看", null)
                .setPositiveButton(classroom ? "查看课堂" : "查看互动",
                        (dialog, which) -> teaching.openNotice(lesson, classroom)).show();
        return incomingDialog.isShowing();
    }
    private void offerNotifications() {
        if (client == null || preview) { return; }
        ApiClient requestedClient = client;
        notificationOfferShowing = true;
        var offer = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("是否开启课堂通知？")
                .setMessage(teacher ? "切到其他应用时，也能收到学生请求提醒。" : "切到其他应用时，也能收到教师回应提醒。")
                .setCancelable(false)
                .setNegativeButton("暂不开启", null)
                .setPositiveButton("开启通知", (dialog, which) -> {
                    if (client != requestedClient || preview || isDestroyed() || isFinishing()) { return; }
                    if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        notificationPermissionClient = requestedClient;
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 71);
                    } else { startClassroomNotifications(requestedClient); }
                }).show();
        offer.setOnDismissListener(dialog -> {
            notificationOfferShowing = false;
            checkClassroomMessages();
        });
    }
    private void startClassroomNotifications(ApiClient requestedClient) {
        if (client != requestedClient || client == null || preview || isDestroyed() || isFinishing()) { return; }
        notificationFeedbackClient = requestedClient;
        notificationFeedbackOpening = true;
        try { ClassroomNotifications.start(this, requestedClient); }
        catch (RuntimeException unavailable) {
            notificationFeedbackOpening = null;
            message("系统暂不允许后台通知，应用内仍可查看消息。", true);
        }
    }
    private void confirmStopNotifications() {
        ApiClient requestedClient = client;
        if (requestedClient == null || preview) { return; }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("确认关闭课堂通知？")
                .setMessage(teacher ? "关闭后，在观课内仍可收到学生请求提醒。" : "关闭后，在观课内仍可收到教师回应提醒。")
                .setCancelable(false)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认", (dialog, which) -> {
                    if (client == requestedClient && ClassroomNotifications.active(requestedClient)
                            && !isDestroyed() && !isFinishing()) {
                        notificationFeedbackClient = requestedClient;
                        notificationFeedbackOpening = false;
                        ClassroomNotifications.stop(this);
                    }
                }).show();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 71) {
            ApiClient requestedClient = notificationPermissionClient;
            notificationPermissionClient = null;
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                startClassroomNotifications(requestedClient);
            }
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new UiKit(this);
        teaching = new TeachingScreen(this, ui, new TeachingScreen.Host() {
            @Override public void request(String path, JSONObject body, Consumer<String> success) {
                ApiClient session = client;
                if (session != null) { execute(() -> session.json(path, body == null ? null : body.toString()), success); }
            }
            @Override public void optionalRequest(String path, Consumer<String> success, Consumer<String> failure) {
                ApiClient session = client;
                if (session != null) { execute(() -> session.json(path, null), success, failure); }
            }
            @Override public void refreshInBackground(String path, Consumer<String> success, Consumer<IOException> failure) {
                ApiClient session = client;
                if (!foreground || session == null) { return; }
                pageReader.execute(() -> {
                    try {
                        String response = session.json(path, null);
                        runOnUiThread(() -> {
                            if (foreground && !busy && !isDestroyed() && session == client) { success.accept(response); }
                        });
                    } catch (IOException error) {
                        runOnUiThread(() -> {
                            if (!foreground || busy || isDestroyed() || session != client) { return; }
                            if (error instanceof ApiClient.HttpFailure response && response.status == 401) {
                                clearLogin(); MainActivity.this.message("登录已失效，请重新登录。", true); return;
                            }
                            failure.accept(error);
                        });
                    }
                });
            }
            @Override public void redraw() { redrawTeachingPages(); }
            @Override public void selectionChanged(String groupId, long lessonId) {
                if (client != null && !preview) {
                    savedSelection.save(client.origin(), client.username(), groupId, lessonId);
                }
            }
            @Override public void message(String text) { MainActivity.this.message(text, false); }
            @Override public void capture(long id, String name) {
                openAnalysis(id, name);
            }
            @Override public void export(String name, String csv) {
                execute(() -> {
                    File directory = new File(getCacheDir(), "capture");
                    if (!directory.isDirectory() && !directory.mkdirs()) { throw new IOException("无法创建导出目录"); }
                    File file = new File(directory, name);
                    java.nio.file.Files.write(file.toPath(), csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    return FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", file);
                }, uri -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivity(Intent.createChooser(send, "保存或分享课堂报告")); }
                    catch (ActivityNotFoundException error) { message("没有可用的分享应用。"); }
                });
            }
            @Override public void open(String destination) {
                if ("profile".equals(destination)) { navigate(Page.PROFILE); return; }
                String root = "interaction".equals(destination) ? "interaction" : "classroom";
                teaching.selectRoot(root);
                navigate("interaction".equals(destination) ? Page.INTERACTION : Page.CLASSROOM);
            }
        });
        serviceEndpoint = new ServiceEndpoint(BuildConfig.DEBUG, BuildConfig.PREVIEW_ONLY,
                BuildConfig.SERVER_URL, getPreferences(MODE_PRIVATE).getString("server", null));
        server = serviceEndpoint.origin();
        if (!BuildConfig.DEBUG && !serviceEndpoint.previewOnly()) {
            updater = new AppUpdater(this, server, () -> hasWindowFocus() && !busy && !notificationOfferShowing
                    && (incomingDialog == null || !incomingDialog.isShowing()));
        }
        savedLogin = new SavedLogin(this);
        savedSelection = new ClassroomSelection(this);
        var activeSession = ClassroomNotifications.currentSession();
        if (activeSession != null && serviceEndpoint.canRestoreSession(activeSession.origin())) {
            client = activeSession;
            username = client.username();
            teacher = "TEACHER".equals(client.role());
            restoreClassroomSelection();
            page = Page.CLASSROOM;
        } else if (activeSession != null) {
            ClassroomNotifications.stop(this);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        render();
        if (!openNotification(getIntent()) && client != null) { teaching.reload(); }
        if (client == null && !serviceEndpoint.previewOnly() && savedLogin.exists()) { restoreLogin(); }
    }
    private void restoreLogin() {
        execute(() -> {
            var saved = savedLogin.load();
            if (saved == null) { return null; }
            if (!serviceEndpoint.canRestoreSession(saved.origin())) { savedLogin.clear(); return null; }
            try {
                var restored = ApiClient.restore(saved);
                if (!List.of("STUDENT", "TEACHER").contains(restored.role())) { savedLogin.clear(); return null; }
                return new LoginResult(restored, restored.role(), "");
            } catch (ApiClient.HttpFailure failure) {
                if (failure.status == 401 || failure.status == 403) { savedLogin.clear(); return null; }
                throw failure;
            }
        }, result -> { if (result != null) { finishLogin(result, false); } });
    }
    private void finishLogin(LoginResult result, boolean offer) {
        client = result.client();
        client.rememberNotifications(getSharedPreferences("classroom_messages", MODE_PRIVATE));
        username = client.username();
        teacher = "TEACHER".equals(result.role());
        preview = false;
        restoreClassroomSelection();
        navigate(client.passwordChangeRequired() ? Page.PASSWORD : Page.CLASSROOM);
        if (!client.passwordChangeRequired()) { teaching.reload(); if (offer) { offerNotifications(); } }
        if (!result.notice().isEmpty()) { message(result.notice(), true); }
    }

    private void restoreClassroomSelection() {
        var selected = savedSelection.load(client.origin(), client.username());
        teaching.restoreSelection(selected.groupId(), selected.lessonId());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openNotification(intent);
    }
    private boolean openNotification(Intent intent) {
        if (intent == null || !intent.hasExtra("interactionLesson")) { return false; }
        long target = intent.getLongExtra("interactionLesson", -1);
        boolean classroom = intent.getBooleanExtra("openClassroom", false);
        String notificationSession = intent.getStringExtra("interactionSession");
        intent.removeExtra("interactionLesson");
        intent.removeExtra("interactionSession");
        intent.removeExtra("openClassroom");
        if (target >= 0 && client != null && client.notificationSession().equals(notificationSession)) {
            teaching.openNotice(target, classroom);
            return true;
        }
        return false;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        render();
    }

    private boolean signedIn() { return client != null || preview; }
    private String roleName() { return teacher ? "教师" : "学生"; }

    private void navigate(Page next) {
        if (busy) { return; }
        if (client != null && client.passwordChangeRequired() && next != Page.PASSWORD) { next = Page.PASSWORD; }
        var focused = getCurrentFocus();
        if (focused != null) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        page = next;
        render();
        if (next == Page.CLASSROOM || next == Page.INTERACTION || next == Page.REPORT) { checkClassroomMessages(); }
    }

    void redrawTeachingPages() {
        // Classroom responses must not replace an unrelated form while the user edits it.
        if (List.of(Page.CLASSROOM, Page.INTERACTION, Page.REPORT, Page.GROUPS).contains(page)) { render(); }
    }

    private void render() {
        notificationControl = null;
        if (hideNotice != null) { notificationHandler.removeCallbacks(hideNotice); }
        if (renderedScrollableContent && !restoringScroll && renderedScrollScope != null && scroller != null) {
            if (scrollPositions.size() >= 24 && !scrollPositions.containsKey(renderedScrollScope)) {
                scrollPositions.remove(scrollPositions.keySet().iterator().next());
            }
            scrollPositions.put(renderedScrollScope, scroller.getScrollY());
        }
        Page previousPage = renderedPage;
        String previousScope = renderedScrollScope;
        renderedPage = page;
        root = ui.column();
        root.setBackgroundColor(UiKit.CANVAS);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        setContentView(root);
        root.requestApplyInsets();
        status = ui.text(root, "", 14, UiKit.BLUE, false);
        status.setTag("top-notice");
        status.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10));
        status.setGravity(android.view.Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        var scroll = new ScrollView(this);
        scroller = scroll;
        scroll.setFillViewport(true);
        content = ui.column();
        int width = getResources().getConfiguration().screenWidthDp;
        int gutter = Math.max(20, (width - 560) / 2);
        content.setPadding(ui.dp(gutter), ui.dp(16), ui.dp(gutter), ui.dp(16));
        scroll.addView(content);
        refreshLayout = new androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this);
        refreshLayout.setTag("page-refresh");
        refreshLayout.setColorSchemeColors(UiKit.BLUE);
        refreshLayout.addView(scroll);
        refreshLayout.setOnChildScrollUpCallback((layout, child) -> scroll.canScrollVertically(-1));
        refreshLayout.setEnabled(refreshablePage() && !busy && !preview);
        refreshLayout.setOnRefreshListener(this::refreshCurrentPage);
        if (refreshablePage() && !preview) {
            androidx.core.view.ViewCompat.addAccessibilityAction(refreshLayout, "刷新数据", (view, arguments) -> {
                if (busy) { return false; }
                refreshCurrentPage(); return true;
            });
        }
        root.addView(refreshLayout, new LinearLayout.LayoutParams(-1, 0, 1));
        busyBar = new com.google.android.material.progressindicator.LinearProgressIndicator(this);
        busyBar.setIndeterminate(true);
        busyBar.setTrackThickness(ui.dp(3));
        busyBar.setVisibility(View.GONE);
        root.addView(busyBar, new LinearLayout.LayoutParams(-1, -2));
        if (preview) {
            ui.text(content, "预览 · 示例数据", 12, UiKit.BLUE, false);
        }
        switch (page) {
            case LOGIN, REGISTER -> authentication();
            case INVITATION -> teacherInvitation();
            case SETTINGS -> settings();
            case CLASSROOM -> classroom();
            case CAPTURE -> capture();
            case PROFILE -> profile();
            case CLOSURE -> closureScreen();
            case GROUPS -> teaching.show(content, "groups", teacher, preview, username);
            case PASSWORD -> passwordScreen();
            case REPORT -> teaching.show(content, "report", teacher, preview, username);
            case INTERACTION -> teaching.show(content, "interaction", teacher, preview, username);
        }
        boolean teachingPage = List.of(Page.CLASSROOM, Page.INTERACTION, Page.REPORT, Page.GROUPS).contains(page);
        String scope = teachingPage ? page.name() + ":" + teaching.scrollScope() : page.name();
        renderedScrollScope = scope;
        renderedScrollableContent = !teachingPage || teaching.contentReady();
        if (previousPage != page || !scope.equals(previousScope)) {
            content.setFocusableInTouchMode(true);
            content.requestFocus();
        }
        // Loading placeholders must not overwrite the last position of a populated view.
        int keepScroll = renderedScrollableContent ? scrollPositions.getOrDefault(scope, 0) : 0;
        restoringScroll = true;
        scroll.post(() -> { if (scroller == scroll) { scroll.scrollTo(0, keepScroll); restoringScroll = false; } });
        if (signedIn()) { navigation(); }
        if (busy) {
            controlStates.clear();
            disableControls(root);
            busyBar.setVisibility(View.VISIBLE);
            cancelButton = null;
            showCancelButton();
        }
        root.post(notificationStateChanged);
    }

    private void heading(String title, String description) {
        if (page == Page.LOGIN || page == Page.CLASSROOM) {
            ui.hero(content, title, description);
            return;
        }
        ui.text(content, title, 22, UiKit.INK, true);
        if (!description.isBlank()) { ui.text(content, description, 14, UiKit.MUTED, false); }
    }

    private android.widget.Button button(LinearLayout parent, String title, boolean primary, Runnable action) {
        return ui.button(parent, title, primary, () -> { if (!busy) { action.run(); } });
    }

    private void authentication() {
        if (serviceEndpoint.previewOnly()) {
            heading("观课 · 示例预览", "课堂服务尚未开放，当前版本用于查看示例界面。");
            ui.text(content, "示例内容为合成数据，不会提交课堂记录。", 14, UiKit.MUTED, false);
            previewChoices(content);
            return;
        }
        boolean registering = page == Page.REGISTER;
        var identity = new LinearLayout(this);
        identity.setGravity(android.view.Gravity.CENTER_VERTICAL);
        content.addView(identity);
        var brand = ui.text(identity, "观课", 18, UiKit.BLUE, true);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (!registering && BuildConfig.DEBUG) {
            var previewButton = button(identity, "先看看界面", false, () ->
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                            .setTitle("界面预览").setItems(new String[]{"学生预览", "教师预览"},
                                    (dialog, which) -> enterPreview(which == 1)).show());
            previewButton.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            previewButton.setTextSize(14);
        }
        heading(registering ? "注册账号" : "欢迎回到课堂", registering
                ? "" : "记录反馈，看见课堂变化。");
        var form = ui.card(content);
        var user = ui.field(form, "username", "用户名", "请输入用户名", false);
        user.setText(registering ? "" : username);
        if (registering) { watchUsername(form, user); }
        EditText realName = registering ? ui.field(form, "realName", "真实姓名", "", false) : null;
        var password = ui.field(form, "password", "密码", registering ? "请设置密码" : "请输入密码", true);
        if (registering) { passwordRequirements(form, password, () -> user.getText().toString()); }
        EditText confirmPassword = registering
                ? ui.field(form, "confirmPassword", "确认密码", "请再次输入密码", true) : null;
        if (confirmPassword != null) { watchConfirmation(password, confirmPassword); }
        var remember = registering ? null : new android.widget.CheckBox(this);
        if (remember != null) {
            remember.setText("保持登录");
            remember.setTag("remember-login");
            remember.setMinHeight(ui.dp(48));
            form.addView(remember);
        }
        button(form, registering ? "完成注册" : "登录", true, () -> {
            status.setVisibility(View.GONE);
            if (!serviceAvailable()) { return; }
            if (!required(user)) { return; }
            if (registering && !required(password)) { return; }
            String typedUser = user.getText().toString().strip();
            String normalizedUser = registering ? typedUser : typedUser.toLowerCase(Locale.ROOT);
            if (!normalizedUser.matches("[a-z0-9][a-z0-9_.-]{2,39}")) {
                ui.error(user, "用户名需为 3–40 位小写字母、数字或 ._-"); return;
            }
            if (realName != null && !required(realName)) { return; }
            String secret = password.getText().toString();
            if (!registering) {
                String error = InputFeedback.loginPassword(secret);
                if (error != null) { ui.error(password, error); password.requestFocus(); return; }
            }
            if (registering && !validNewPassword(password, normalizedUser)) { return; }
            if (confirmPassword != null && !required(confirmPassword)) { return; }
            if (confirmPassword != null && !secret.equals(confirmPassword.getText().toString())) {
                ui.error(confirmPassword, "两次输入的密码不一致");
                return;
            }
            username = normalizedUser;
            ApiClient candidate;
            try { candidate = new ApiClient(server, username, secret); }
            catch (IllegalArgumentException error) { message(error.getMessage(), true); return; }
            String name = realName == null ? null : realName.getText().toString().strip();
            String invitation = teacher ? teacherInvitation : null;
            if (registering) {
                execute(() -> candidate.register(name, invitation), created -> {
                    username = created;
                    teacherInvitation = "";
                    navigate(Page.LOGIN);
                    android.widget.Toast.makeText(this, "注册成功，请登录。", android.widget.Toast.LENGTH_SHORT).show();
                }, detail -> {
                    if (detail.contains("用户名")) { ui.error(user, detail); }
                    else if (detail.contains("密码")) { ui.error(password, detail); }
                    else { message(detail, true); }
                });
                return;
            }
            boolean keepLogin = remember != null && remember.isChecked();
            execute(() -> {
                    String role = candidate.login(keepLogin);
                    if (!List.of("TEACHER", "STUDENT").contains(role)) {
                        candidate.json("/auth/logout", "{}");
                        throw new IllegalArgumentException("此账号请使用 Web 管理端登录。");
                    }
                    String notice = "";
                    if (keepLogin) {
                        try { savedLogin.save(candidate.session()); }
                        catch (IOException failure) { savedLogin.clear(); notice = "已登录，但本设备暂时无法保存登录状态。"; }
                    } else { savedLogin.clear(); }
                    return new LoginResult(candidate, role, notice);
                }, result -> { teacherInvitation = ""; finishLogin(result, true); }, detail -> message(detail, true));
        });
        button(form, registering ? "返回登录" : "注册账号", false, () -> {
            username = user.getText().toString();
            if (registering) {
                teacherInvitation = "";
                navigate(Page.LOGIN);
            } else {
                registrationRolePicker();
            }
        });
        if (!registering) {
            ui.textAction(form, "忘记密码", () -> showPasswordRecovery(user.getText().toString().strip()));
            String receipt = getPreferences(MODE_PRIVATE).getString("closure-receipt", "");
            if (!receipt.isEmpty()) { ui.textAction(form, "查看注销进度", () -> closureStatus(receipt)); }
        }
        if (BuildConfig.DEBUG) {
            ui.menuRow(content, "服务地址设置", "设置", () -> {
                username = user.getText().toString();
                settingsOrigin = page;
                navigate(Page.SETTINGS);
            });
        }
        if (!registering && BuildConfig.DEBUG) {
            ui.text(content, server.isBlank() ? "尚未配置课堂服务" : "当前服务器：" + server, 12, UiKit.MUTED, false);
        }
        if (!registering) { updateLink(content); }
        filingLink(content);
    }

    private void showPasswordRecovery(String account) {
        var contact = new AdministratorContact(BuildConfig.SUPPORT_EMAIL);
        var details = ui.column();
        details.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0);
        ui.text(details, "联系管理员核对身份后，可重置密码。", 16, UiKit.INK, false);
        if (contact.available()) {
            ui.copyRow(details, "管理员邮箱", contact.email(), "administrator-email",
                    () -> copyContactText("观课管理员邮箱", contact.email()));
            if (!account.isBlank()) {
                ui.textAction(details, "复制用户名", () -> copyContactText("观课用户名", account));
            }
        } else {
            ui.text(details, "管理员联系邮箱尚未配置。", 15, UiKit.MUTED, false);
        }
        var dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("重置密码").setView(details).setNegativeButton("关闭", null);
        if (contact.available()) {
            dialog.setPositiveButton("联系管理员", (view, which) -> {
                copyContactText("观课管理员邮箱", contact.email());
                try { startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse(contact.draftUri(account)))); }
                catch (ActivityNotFoundException | SecurityException unavailable) {
                    message("管理员邮箱已复制，打开你的邮箱应用就能联系。", false);
                }
            });
        }
        dialog.show();
    }

    private void copyContactText(String label, String text) {
        var clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) { return; }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
        android.widget.Toast.makeText(this, "已复制", android.widget.Toast.LENGTH_SHORT).show();
    }

    private void updateLink(LinearLayout parent) {
        if (updater == null) { return; }
        ui.textAction(parent, "检查更新", updater::checkOrInstall)
                .setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    }

    private void filingLink(LinearLayout parent) {
        var link = ui.textAction(parent, BuildConfig.APP_FILING_NUMBER, this::openFilingRecord);
        link.setTextSize(12);
        link.setTextColor(UiKit.MUTED);
        link.setAllCaps(false);
        link.setContentDescription("App备案号 " + BuildConfig.APP_FILING_NUMBER + "，打开工信部备案查询");
        link.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    }
    private void watchUsername(LinearLayout form, EditText field) {
        var candidates = ui.column();
        candidates.setVisibility(View.GONE);
        form.addView(candidates);
        int[] version = {0};
        boolean[] reading = {false};
        boolean[] changed = {false};
        Runnable[] query = new Runnable[1];
        query[0] = () -> {
            if (page != Page.REGISTER || !field.isAttachedToWindow() || isDestroyed() || isFinishing()) { return; }
            if (reading[0]) { changed[0] = true; return; }
            String name = field.getText().toString().strip();
            if (!name.matches("[a-z0-9][a-z0-9_.-]{2,39}")) { return; }
            int requestVersion = version[0];
            reading[0] = true;
            changed[0] = false;
            ui.helper(field, "正在检查用户名…");
            notificationWorker.execute(() -> {
                JSONObject result = null;
                String error = null;
                try {
                    var api = new ApiClient(server, "availability-check", "");
                    result = new JSONObject(api.json("/auth/username-availability", new JSONObject().put("username", name).toString()));
                } catch (IOException | JSONException | IllegalArgumentException failure) { error = ClientFailure.message(failure); }
                JSONObject response = result;
                String failure = error;
                runOnUiThread(() -> {
                    reading[0] = false;
                    if (isDestroyed() || isFinishing() || page != Page.REGISTER || !field.isAttachedToWindow()) { return; }
                    if (requestVersion == version[0]) {
                        candidates.removeAllViews();
                        candidates.setVisibility(View.GONE);
                        if (response == null) { ui.helper(field, failure); }
                        else if (response.optBoolean("available")) { ui.helper(field, "用户名可用"); }
                        else {
                            ui.helper(field, "用户名已被使用，可以选择：");
                            var suggestions = response.optJSONArray("suggestions");
                            for (int i = 0; suggestions != null && i < Math.min(3, suggestions.length()); i++) {
                                String suggestion = suggestions.optString(i);
                                button(candidates, suggestion, false, () -> field.setText(suggestion));
                            }
                            if (candidates.getChildCount() > 0) { candidates.setVisibility(View.VISIBLE); }
                        }
                    }
                    if (changed[0]) { notificationHandler.post(query[0]); }
                });
            });
        };
        onEdit(field, () -> {
            version[0]++;
            changed[0] = true;
            notificationHandler.removeCallbacks(query[0]);
            candidates.removeAllViews();
            candidates.setVisibility(View.GONE);
            ui.helper(field, "");
            notificationHandler.postDelayed(query[0], 700);
        });
    }

    private void openFilingRecord() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(FILING_LOOKUP_URL))); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            message("无法打开备案查询，请使用浏览器访问工信部备案系统。", true);
        }
    }

    private void showAbout() {
        var details = ui.column();
        details.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0);
        ui.text(details, "学生可以表达课堂感受、提出问题或请老师再讲一遍，也能参与随堂理解检查。",
                16, UiKit.INK, false);
        var teacherParagraph = ui.text(details, "教师可以查看反馈、回应学生，并用课堂报告和 AI 观测回顾这节课。",
                16, UiKit.INK, false);
        teacherParagraph.setPadding(0, ui.dp(12), 0, 0);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("观课").setView(details).setPositiveButton("关闭", null).show();
    }

    private void registrationRolePicker() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("选择注册身份")
                .setItems(new String[]{"学生", "教师"}, (dialog, which) -> {
                    teacher = which == 1;
                    teacherInvitation = "";
                    navigate(teacher ? Page.INVITATION : Page.REGISTER);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void teacherInvitation() {
        if (serviceEndpoint.previewOnly()) { authentication(); return; }
        heading("验证教师邀请码", "");
        var form = ui.card(content);
        var invitation = ui.field(form, "teacherInvitation", "教师邀请码", "请输入或粘贴邀请码", false);
        invitation.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        invitation.setSingleLine(true);
        button(form, "验证并继续", true, () -> {
            if (!serviceAvailable()) { return; }
            if (!required(invitation)) { return; }
            String code = invitation.getText().toString().strip();
            if (code.length() > 256) { ui.error(invitation, "邀请码过长，请检查复制的内容。"); return; }
            ApiClient candidate;
            try { candidate = new ApiClient(server, "invitation-check", "temporary"); }
            catch (IllegalArgumentException error) { message(error.getMessage(), true); return; }
            execute(() -> {
                candidate.validateTeacherInvitation(code);
                return code;
            }, validated -> {
                teacherInvitation = validated;
                navigate(Page.REGISTER);
                message("邀请码验证成功", false);
            }, message -> ui.error(invitation, message));
        });
        button(content, "返回登录", false, () -> {
            teacherInvitation = "";
            navigate(Page.LOGIN);
        });
    }

    private void enterPreview(boolean teacherRole) {
        if (busy) { return; }
        teaching.reset(); teacher = teacherRole; preview = true;
        navigate(Page.CLASSROOM);
    }

    private void previewChoices(LinearLayout parent) {
        button(parent, "查看学生示例", true, () -> enterPreview(false));
        button(parent, "查看教师示例", false, () -> enterPreview(true));
    }

    private boolean serviceAvailable() {
        if (!serviceEndpoint.previewOnly() && !server.isBlank()) { return true; }
        message(BuildConfig.DEBUG ? "请先在服务地址设置中填写服务地址。"
                : "课堂服务尚未开放，请等待正式版本。", true);
        return false;
    }

    private boolean required(EditText field) {
        if (!field.getText().toString().isBlank()) { return true; }
        ui.error(field, "请填写此项");
        field.requestFocus();
        return false;
    }

    private boolean validNewPassword(EditText field, String accountName) {
        String error = newPasswordError(field.getText().toString(), accountName);
        ui.error(field, error);
        return error == null;
    }

    private static String newPasswordError(String secret, String accountName) {
        if (secret.length() < 8) { return "密码应不少于8个字符"; }
        if (secret.length() > 16) { return "密码应不多于16个字符"; }
        boolean letters = secret.codePoints().anyMatch(Character::isLetter);
        boolean digits = secret.codePoints().anyMatch(Character::isDigit);
        boolean symbols = secret.codePoints().anyMatch(codePoint -> !Character.isLetterOrDigit(codePoint));
        if ((letters ? 1 : 0) + (digits ? 1 : 0) + (symbols ? 1 : 0) < 2) {
            return "密码需包含字母、数字、符号中的至少两类";
        }
        if (COMMON_PASSWORDS.contains(secret.toLowerCase(Locale.ROOT))
                || secret.equalsIgnoreCase(accountName.strip())
                || secret.chars().distinct().limit(2).count() < 2) {
            return "密码过于简单，请换一个密码";
        }
        return null;
    }

    private void passwordRequirements(LinearLayout parent, EditText field,
                                      java.util.function.Supplier<String> accountName) {
        var length = ui.text(parent, "○ 8–16位数字、字母或符号", 13, UiKit.MUTED, false);
        var classes = ui.text(parent, "○ 至少包含其中两类", 13, UiKit.MUTED, false);
        length.setTag("password-length-rule");
        classes.setTag("password-classes-rule");
        onEdit(field, () -> {
            String value = field.getText().toString();
            boolean lengthOk = value.length() >= 8 && value.length() <= 16;
            int count = (value.codePoints().anyMatch(Character::isLetter) ? 1 : 0)
                    + (value.codePoints().anyMatch(Character::isDigit) ? 1 : 0)
                    + (value.codePoints().anyMatch(c -> !Character.isLetterOrDigit(c)) ? 1 : 0);
            length.setText((lengthOk ? "✓ " : "× ") + "8–16位数字、字母或符号");
            length.setTextColor(lengthOk ? UiKit.BLUE : 0xff9b453e);
            classes.setText((count >= 2 ? "✓ " : "× ") + "至少包含其中两类");
            classes.setTextColor(count >= 2 ? UiKit.BLUE : 0xff9b453e);
            ui.error(field, value.isEmpty() ? "请填写密码" : newPasswordError(value, accountName.get()));
        });
    }

    private void watchConfirmation(EditText password, EditText confirmation) {
        var edited = new boolean[]{false};
        Runnable validate = () -> {
            if (!edited[0]) { return; }
            String value = confirmation.getText().toString();
            ui.error(confirmation, value.isEmpty() ? "请再次输入密码"
                    : value.equals(password.getText().toString()) ? null : "两次输入的密码不一致");
        };
        onEdit(confirmation, () -> { edited[0] = true; validate.run(); });
        onEdit(password, validate);
    }

    private static void onEdit(EditText field, Runnable action) {
        field.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { action.run(); }
            public void afterTextChanged(android.text.Editable s) { }
        });
    }

    private void settings() {
        if (!BuildConfig.DEBUG) { authentication(); return; }
        heading("服务地址设置", "");
        var card = ui.card(content);
        var address = ui.field(card, "server", "服务地址", "https://your-school.example", false);
        address.setText(server);
        ui.text(card, "使用部署人员提供的课堂服务地址，仅需设置一次。", 13, UiKit.MUTED, false);
        button(card, "保存设置", true, () -> {
            if (!required(address)) { return; }
            try {
                server = ServerAddress.normalize(address.getText().toString(), BuildConfig.DEBUG);
                getPreferences(MODE_PRIVATE).edit().putString("server", server).apply();
                serviceEndpoint = new ServiceEndpoint(true, false, BuildConfig.SERVER_URL, server);
                navigate(settingsOrigin);
                message("服务地址设置已保存。", false);
            } catch (IllegalArgumentException error) { ui.error(address, error.getMessage()); }
        });
        button(content, "返回", false, () -> navigate(settingsOrigin));
    }

    private void classroom() {
        teaching.show(content, "classroom", teacher, preview, username);
    }

    private void openAnalysis(long lessonId, String lessonName) {
        analysisLessonId = lessonId;
        analysisLessonName = lessonName;
        selected = null;
        cameraOutput = null;
        requestKey = null;
        taskSummary = "尚未提交分析任务";
        analysisTasks = new JSONArray();
        analysisTasksLoaded = preview;
        analysisTasksError = "";
        navigate(Page.CAPTURE);
        if (!preview) { loadAnalysisTasks(); }
    }

    private void capture() {
        heading("添加分析素材", "");
        var lesson = ui.card(content);
        ui.text(lesson, "当前课堂", 14, UiKit.MUTED, false);
        ui.text(lesson, analysisLessonName.isBlank() ? "未选择课堂" : analysisLessonName, 18, UiKit.INK, true);
        var media = ui.card(content);
        ui.text(media, "课堂素材", 16, UiKit.INK, true);
        ui.text(media, selected == null ? "支持 JPG、PNG 和 MP4，最大 100 MB。" : "素材已选择，确认后上传并创建分析任务。",
                15, UiKit.MUTED, false);
        button(media, "拍摄课堂图像", false, () -> { if (!previewOnly()) { takePhoto(); } });
        button(media, "选择课堂图片或短视频", false, () -> {
            if (previewOnly()) { return; }
            try {
                var intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/jpeg", "image/png", "video/mp4"});
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, PICK_MEDIA);
            } catch (ActivityNotFoundException error) { message("此设备没有可用的文件选择器。", true); }
        });
        if (selected != null) { button(media, "上传所选素材", true, this::upload); }
        var current = ui.card(content);
        ui.text(current, "本次操作", 16, UiKit.INK, true);
        ui.text(current, taskSummary, 14, UiKit.MUTED, false);
        ui.sectionHeader(content, "最近分析任务", "", null);
        if (!analysisTasksError.isBlank()) {
            ui.insight(content, "任务列表读取失败", analysisTasksError, true);
            button(content, "重试读取", false, this::loadAnalysisTasks);
            return;
        }
        if (!analysisTasksLoaded) {
            ui.text(content, "正在读取任务…", 15, UiKit.MUTED, false);
            return;
        }
        var tasks = ui.surface(content);
        if (analysisTasks.length() == 0) {
            ui.text(tasks, preview ? "示例课堂不生成 AI 任务" : "本课堂还没有分析任务", 15, UiKit.MUTED, false);
            return;
        }
        int shown = Math.min(10, analysisTasks.length());
        for (int i = 0; i < shown; i++) {
            var item = analysisTasks.optJSONObject(i);
            if (item == null) { continue; }
            String metadata = analysisTime(item.optString("createdAt")) + " · 已执行 " + item.optInt("attempts") + " 次";
            if (!item.isNull("errorCode")) { metadata += "\n" + item.optString("errorCode"); }
            String id = item.optString("id");
            ui.listRow(tasks, taskStatus(item.optString("status")), metadata, "AI", () -> loadAnalysisTask(id));
            if (i + 1 < shown) { ui.divider(tasks); }
        }
        if (analysisTasks.length() > shown) {
            ui.text(content, "仅显示最近 10 项；下拉可刷新状态。", 13, UiKit.MUTED, false);
        }
    }

    private void upload() {
        if (previewOnly()) { return; }
        if (selected == null) { message("请先选择或拍摄素材。", true); return; }
        if (analysisLessonId < 0) { message("请从课堂页进入 AI 观测。", true); return; }
        Uri media = selected;
        String key = requestKey;
        int[] reported = {-1};
        cancelAction = () -> {
            uploadCancelled = true;
            client.cancelUpload();
        };
        execute(() -> {
            long total = mediaSize(media);
            var input = getContentResolver().openInputStream(media);
            if (input == null) { throw new IOException("无法打开素材"); }
            try (input) {
                return new JSONObject(client.upload(analysisLessonId, input, key, total, (written, size) -> {
                    int percent = size > 0 ? (int) Math.min(100, written * 100 / size) : -1;
                    if (percent >= 0 && percent != reported[0]) {
                        reported[0] = percent;
                        runOnUiThread(() -> {
                            if (!isDestroyed()) { message("正在上传素材… " + percent + "%", false); }
                        });
                    }
                }));
            }
        }, result -> {
            cancelAction = null;
            taskSummary = "已提交任务：" + result.optString("id");
            selected = null;
            cameraOutput = null;
            requestKey = null;
            // 上传成功即删除拍摄原件，媒体不长期留在应用缓存里。
            //noinspection ResultOfMethodCallIgnored
            new File(getCacheDir(), "capture/classroom.jpg").delete();
            loadAnalysisTasks();
            message("已提交任务，可在最近任务中查看状态。", false);
        });
    }

    private long mediaSize(Uri uri) {
        if ("file".equals(uri.getScheme())) { return new File(uri.getPath()).length(); }
        try (var cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) { return cursor.getLong(index); }
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            return -1;
        }
        return -1;
    }

    private void loadAnalysisTasks() {
        if (previewOnly() || analysisLessonId < 0) { return; }
        analysisTasksError = "";
        execute(() -> new JSONArray(client.json("/classrooms/" + analysisLessonId + "/tasks", null)), rows -> {
            analysisTasks = rows;
            analysisTasksLoaded = true;
            render();
        }, error -> {
            analysisTasksLoaded = true;
            analysisTasksError = error;
            render();
        });
    }

    private void loadAnalysisTask(String id) {
        if (previewOnly()) { return; }
        execute(() -> new JSONObject(client.json("/tasks/" + id, null)), this::showAnalysisTask);
    }

    private void showAnalysisTask(JSONObject task) {
        var panel = ui.column();
        panel.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(24));
        panel.setBackground(ui.shape(UiKit.WHITE, 24));
        var heading = ui.row(panel);
        ui.text(heading, "AI 观测任务", 20, UiKit.INK, true)
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var dialog = new com.google.android.material.bottomsheet.BottomSheetDialog(this);
        ui.textAction(heading, "关闭", dialog::dismiss);
        ui.text(panel, taskStatus(task.optString("status")) + " · " + analysisTime(task.optString("createdAt")),
                14, UiKit.MUTED, false);
        ui.text(panel, "已执行 " + task.optInt("attempts") + " 次", 13, UiKit.MUTED, false);
        if (!task.isNull("errorCode")) {
            ui.insight(panel, "分析未完成", task.optString("errorCode"), true);
        }
        var result = task.optJSONObject("result");
        var summary = result == null ? null : result.optJSONObject("summary");
        if ("SUCCEEDED".equals(task.optString("status")) && result != null
                && result.has("three_class_analysis")) {
            showThreeClassSummary(panel, result.optJSONObject("three_class_analysis"));
        } else if ("SUCCEEDED".equals(task.optString("status")) && summary != null) {
            ui.metricBand(panel, new String[]{VisionSummary.percentage(summary.opt("head_up_rate")),
                    VisionSummary.percentage(summary.opt("coverage"))}, new String[]{"抬头率", "有效覆盖率"});
            ui.text(panel, "有效观测 " + summary.optInt("valid_observations") + " / "
                    + summary.optInt("visible_observations"), 14, UiKit.MUTED, false);
            ui.text(panel, "模型 · " + result.optString("model_version", "未记录"), 13, UiKit.MUTED, false);
            ui.text(panel, "抬头率按有效观测计算；姿态不代表情绪或学习投入。", 13, UiKit.MUTED, false);
        }
        if ("FAILED".equals(task.optString("status")) && task.optInt("attempts") < 3) {
            button(panel, "重试分析", true, () -> {
                dialog.dismiss();
                retryAnalysisTask(task.optString("id"));
            });
        }
        var scroll = new androidx.core.widget.NestedScrollView(this);
        scroll.addView(panel);
        dialog.setContentView(scroll);
        dialog.show();
        dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
    }

    private void showThreeClassSummary(LinearLayout panel, JSONObject analysis) {
        var summary = analysis == null ? null : analysis.optJSONObject("summary");
        var counts = summary == null ? null : summary.optJSONObject("counts");
        var values = counts == null ? null : ThreeClassSummary.read(
                counts.opt("engaged"), counts.opt("confused"), counts.opt("bored"), counts.opt("unknown"),
                summary.opt("total_tracks"), summary.opt("classified_tracks"),
                summary.isNull("coverage") ? null : summary.opt("coverage"));
        if (values == null) {
            ui.insight(panel, "三分类结果暂不可用", "结果不完整，请稍后重新加载。", true);
            return;
        }
        ui.text(panel, "AI 三分类 · 模型估计", 18, UiKit.INK, true);
        ui.metricBand(panel, new String[]{String.valueOf(values.engaged()), String.valueOf(values.confused()),
                String.valueOf(values.bored())}, new String[]{"投入", "困惑", "无聊"});
        ui.text(panel, "无法判断 · " + values.unknown() + " 条", 15, UiKit.MUTED, false);
        ui.metricBand(panel, new String[]{values.classified() + " / " + values.total(),
                VisionSummary.percentage(values.coverage())}, new String[]{"有效分类 / 总轨迹", "有效覆盖率"});
        if (values.total() == 0) { ui.text(panel, "未检测到可统计的人脸轨迹。", 14, UiKit.MUTED, false); }
        ui.text(panel, "模型 · " + analysis.optString("model_version", "未记录"), 13, UiKit.MUTED, false);
        ui.text(panel, "按临时人脸轨迹统计；无法判断单独保留。模型估计与学生主动反馈分别统计。",
                13, UiKit.MUTED, false);
    }

    private void retryAnalysisTask(String id) {
        execute(() -> new JSONObject(client.json("/tasks/" + id + "/retry", "{}")), result -> {
            taskSummary = "已重新排队：" + result.optString("id");
            loadAnalysisTasks();
            message("任务已重新排队。", false);
        });
    }

    private static String taskStatus(String status) {
        return switch (status) {
            case "PENDING" -> "等待分析";
            case "RUNNING" -> "正在分析";
            case "SUCCEEDED" -> "分析完成";
            case "FAILED" -> "分析失败";
            default -> status.isBlank() ? "状态未知" : status;
        };
    }

    private static String analysisTime(String value) {
        try {
            return java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm", java.util.Locale.CHINA)
                    .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.parse(value));
        } catch (java.time.format.DateTimeParseException error) {
            return "时间未知";
        }
    }

    private void profile() {
        ui.profileIdentity(content, preview ? "预览" + roleName() : client.realName(), roleName());
        if (!preview) { ui.text(content, "用户名 · " + username, 13, UiKit.MUTED, false); }
        var account = ui.card(content);
        if (!teacher) { ui.menuRow(account, "我的班级", "班级", () -> navigate(Page.GROUPS)); ui.divider(account); }
        ui.menuRow(account, "修改密码", "密码", () -> navigate(Page.PASSWORD));
        if (!preview) {
            ui.divider(account);
            notificationControl = ui.menuRow(account, notificationControlLabel(), "设置", () -> {
                if (ClassroomNotifications.active(client)) { confirmStopNotifications(); }
                else { offerNotifications(); }
            });
            notificationControl.setTag("classroom-notification-control");
            var reason = ui.text(account, ClassroomNotifications.stoppedReason(client), 13, UiKit.MUTED, false);
            reason.setTag("classroom-notification-reason");
            reason.setVisibility(reason.getText().length() == 0 ? View.GONE : View.VISIBLE);
            ui.divider(account);
            ui.menuRow(account, "注销账号", "账号", () -> navigate(Page.CLOSURE));
        }
        var about = ui.card(content);
        ui.menuRow(about, "关于观课", "版本", this::showAbout);
        ui.divider(about);
        var version = ui.row(about);
        ui.text(version, "当前版本", 15, UiKit.INK, false).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ui.text(version, BuildConfig.VERSION_NAME, 14, UiKit.MUTED, false).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        if (updater != null && !preview) {
            ui.divider(about);
            var auto = new com.google.android.material.switchmaterial.SwitchMaterial(this);
            auto.setText("自动检查更新");
            auto.setTextSize(15);
            auto.setTextColor(UiKit.INK);
            auto.setMinHeight(ui.dp(48));
            auto.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            auto.setChecked(updater.autoEnabled());
            auto.setOnCheckedChangeListener((button, checked) -> updater.toggleAuto(checked));
            about.addView(auto);
        }
        button(content, preview ? "退出预览" : "退出当前登录", false, () -> {
            if (preview) { clearLogin(); return; }
            var departing = client;
            execute(() -> {
                try { departing.json("/auth/logout", "{}"); return true; }
                catch (IOException unavailable) { return false; }
            }, confirmed -> {
                clearLogin();
                if (!confirmed) { android.widget.Toast.makeText(this, "已退出本机登录。", android.widget.Toast.LENGTH_SHORT).show(); }
            });
        });
        if (!preview) { updateLink(content); }
        filingLink(content);
    }

    private String notificationControlLabel() {
        if (ClassroomNotifications.active(client)) { return "关闭课堂通知"; }
        return client != null && ClassroomNotifications.currentSession() == client
                ? "正在开启课堂通知" : "开启课堂通知";
    }
    private void closureScreen() {
        heading("注销账号", "注销后无法恢复，请确认后再继续。");
        var card = ui.card(content);
        ui.text(card, "你的姓名、文字反馈和上传素材将被清理。课堂汇总和其他成员的记录保留。"
                + "注销后，该登录账号不能重新注册。", 15, UiKit.INK, false);
        var password = ui.field(card, "closure-password", "当前密码", "请输入当前密码", true);
        var confirmed = new android.widget.CheckBox(this);
        confirmed.setText("我已了解并同意注销账号"); confirmed.setMinHeight(ui.dp(48));
        confirmed.setTag("closure-confirmed"); card.addView(confirmed);
        button(card, "确认注销", true, () -> {
            if (!required(password)) { return; }
            if (!confirmed.isChecked()) { message("请先确认注销规则。", true); return; }
            String secret = password.getText().toString();
            execute(() -> new JSONObject(client.json("/me/closure", new JSONObject().put("password", secret)
                    .put("confirmed", true).toString())), result -> {
                String receipt = result.optString("id");
                getPreferences(MODE_PRIVATE).edit().putString("closure-receipt", receipt).apply();
                clearLogin();
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("注销已受理")
                        .setMessage("账号已停止使用，资料正在清理。你可以在登录页查看注销进度。")
                        .setPositiveButton("知道了", null).show();
            });
        });
        button(content, "返回我的", false, () -> navigate(Page.PROFILE));
    }
    private void closureStatus(String receipt) {
        execute(() -> {
            var publicClient = new ApiClient(server, "closure-check", "");
            return new JSONObject(publicClient.json("/auth/closure-status/" + receipt, null));
        }, result -> {
            String state = result.optString("state");
            String description = "DONE".equals(state) ? "账号注销和资料清理已完成。"
                    : "NEEDS_ATTENTION".equals(state) ? "账号已停止使用，部分资料清理需要管理员协助。请保留回执：\n" + receipt
                    : "账号已停止使用，资料仍在清理中，请稍后查看。";
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("注销进度")
                    .setMessage(description).setPositiveButton("知道了", null).show();
        });
    }

    private void refreshNotificationControl() {
        if (!foreground || page != Page.PROFILE || preview || client == null || isDestroyed() || isFinishing()
                || notificationControl == null || !notificationControl.isAttachedToWindow()) { return; }
        String label = notificationControlLabel();
        notificationControl.setText(label);
        boolean enabled = !busy && !"正在开启课堂通知".equals(label);
        notificationControl.setEnabled(enabled);
        notificationControl.setAlpha(enabled ? 1f : 0.5f);
        var reason = (TextView) content.findViewWithTag("classroom-notification-reason");
        if (reason != null) {
            reason.setText(ClassroomNotifications.stoppedReason(client));
            reason.setVisibility(reason.getText().length() == 0 ? View.GONE : View.VISIBLE);
        }
    }

    private void passwordScreen() {
        heading("修改密码", "修改成功后，需要在所有设备重新登录。");
        var card = ui.card(content);
        var oldPassword = ui.field(card, "oldPassword", "当前密码", "请输入当前密码", true);
        var newPassword = ui.field(card, "newPassword", "新密码", "请设置新密码", true);
        passwordRequirements(card, newPassword, () -> username);
        var confirmPassword = ui.field(card, "confirmNewPassword", "确认新密码", "请再次输入新密码", true);
        watchConfirmation(newPassword, confirmPassword);
        var verified = new boolean[]{false};
        var verifying = new boolean[]{false};
        var verificationVersion = new int[]{0};
        var verificationDeadline = new long[]{0};
        ApiClient passwordClient = client;
        var verify = new Runnable[1];
        newPassword.setEnabled(false);
        confirmPassword.setEnabled(false);
        oldPassword.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                verificationVersion[0]++;
                verified[0] = false;
                newPassword.setEnabled(false);
                confirmPassword.setEnabled(false);
                ui.helper(oldPassword, "");
                verificationDeadline[0] = android.os.SystemClock.uptimeMillis() + 30_000;
                if (verify[0] != null) {
                    notificationHandler.removeCallbacks(verify[0]);
                    if (s.length() >= 8) { notificationHandler.postDelayed(verify[0], 700); }
                }
            }
            public void afterTextChanged(android.text.Editable s) { }
        });
        verify[0] = () -> {
            notificationHandler.removeCallbacks(verify[0]);
            if (page != Page.PASSWORD || !oldPassword.isAttachedToWindow() || isDestroyed() || isFinishing()
                    || client != passwordClient || passwordClient == null || verified[0] || verifying[0]
                    || preview || oldPassword.getText().toString().isBlank()) { return; }
            if (android.os.SystemClock.uptimeMillis() >= verificationDeadline[0]) {
                ui.helper(oldPassword, "暂时无法验证，请重新输入当前密码后重试。");
                return;
            }
            if (busy) { notificationHandler.postDelayed(verify[0], 200); return; }
            String current = oldPassword.getText().toString();
            int version = verificationVersion[0];
            verifying[0] = true;
            ui.helper(oldPassword, "正在验证当前密码…");
            execute(() -> passwordClient.json("/me/password/verify", TeachingScreen.object("currentPassword", current).toString()), result -> {
                verifying[0] = false;
                if (page != Page.PASSWORD || !oldPassword.isAttachedToWindow() || isFinishing() || client != passwordClient) { return; }
                if (version != verificationVersion[0] || !oldPassword.getText().toString().equals(current)) {
                    notificationHandler.post(verify[0]); return;
                }
                verified[0] = true;
                ui.helper(oldPassword, "✓ 当前密码正确");
                newPassword.setEnabled(true);
                confirmPassword.setEnabled(true);
                newPassword.requestFocus();
            }, error -> {
                verifying[0] = false;
                if (page != Page.PASSWORD || !oldPassword.isAttachedToWindow() || isFinishing() || client != passwordClient) { return; }
                if (version != verificationVersion[0] || !oldPassword.getText().toString().equals(current)) {
                    notificationHandler.post(verify[0]); return;
                }
                ui.helper(oldPassword, "");
                ui.error(oldPassword, error);
            });
        };
        oldPassword.setOnFocusChangeListener((view, focused) -> {
            if (!focused && !verifying[0]) {
                verificationDeadline[0] = android.os.SystemClock.uptimeMillis() + 30_000;
                verify[0].run();
            }
        });
        button(card, "保存新密码", true, () -> {
            if (!verified[0]) { oldPassword.clearFocus(); ui.error(oldPassword, "请先验证当前密码"); return; }
            if (previewOnly() || !required(oldPassword) || !required(newPassword) || !required(confirmPassword)) { return; }
            if (!validNewPassword(newPassword, username)) { return; }
            if (!newPassword.getText().toString().equals(confirmPassword.getText().toString())) {
                ui.error(confirmPassword, "两次输入的新密码不一致"); return;
            }
            String oldSecret = oldPassword.getText().toString();
            String newSecret = newPassword.getText().toString();
            execute(() -> client.json("/me/password", new JSONObject().put("oldPassword", oldSecret)
                    .put("newPassword", newSecret).toString()), result -> {
                clearLogin(); message("密码已修改，请重新登录。", false);
            });
        });
        if (client != null && client.passwordChangeRequired()) {
            message("请先修改临时密码，再进入课堂。", false);
            button(content, "退出登录", false, () -> execute(() -> client.json("/auth/logout", "{}"), result -> clearLogin()));
        } else { button(content, "返回我的", false, () -> navigate(Page.PROFILE)); }
    }

    private void clearLogin() {
        if (savedLogin != null) { savedLogin.clear(); }
        notificationPermissionClient = null;
        notificationFeedbackClient = null;
        notificationFeedbackOpening = null;
        notificationOfferShowing = false;
        ClassroomNotifications.stop(this);
        if (client != null) { client.releaseNotifications(); }
        if (incomingDialog != null) { incomingDialog.dismiss(); incomingDialog = null; }
        clearCaptureDir();
        client = null;
        teaching.reset();
        scrollPositions.clear();
        renderedScrollScope = null;
        renderedScrollableContent = false;
        pageReader.getQueue().clear();
        preview = false;
        analysisLessonId = -1;
        analysisLessonName = "";
        selected = null;
        cameraOutput = null;
        requestKey = null;
        taskSummary = "尚未提交分析任务";
        analysisTasks = new JSONArray();
        analysisTasksLoaded = false;
        analysisTasksError = "";
        teacherInvitation = "";
        navigate(Page.LOGIN);
    }

    private void clearCaptureDir() {
        var files = new File(getCacheDir(), "capture").listFiles();
        if (files == null) { return; }
        for (File file : files) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private void navigation() {
        var bar = new LinearLayout(this);
        bar.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        bar.setBackground(ui.navigationSurface());
        bar.setElevation(ui.dp(4));
        var barLayout = new LinearLayout.LayoutParams(-1, -2);
        barLayout.setMargins(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(8));
        root.addView(bar, barLayout);
        navItem(bar, "课堂", Page.CLASSROOM);
        navItem(bar, "互动", Page.INTERACTION);
        if (teacher) { navItem(bar, "报告", Page.REPORT); }
        navItem(bar, "我的", Page.PROFILE);
    }

    private void navItem(LinearLayout bar, String label, Page target) {
        boolean selected = page == target || target == Page.PROFILE
                && (page == Page.GROUPS || page == Page.PASSWORD)
                || target == Page.CLASSROOM && page == Page.CAPTURE;
        var item = ui.button(bar, label, selected, () -> {
            boolean returningFromCapture = page == Page.CAPTURE && target == Page.CLASSROOM;
            boolean changed = switch (target) {
                case CLASSROOM -> teaching.selectRoot("classroom");
                case INTERACTION -> teaching.selectRoot("interaction");
                case REPORT -> teaching.selectRoot("report");
                default -> false;
            };
            if (page == target && !changed) { return; }
            navigate(target);
            if (returningFromCapture) { teaching.reload(); }
        });
        item.setSelected(selected);
        ui.navIcon(item, label, selected);
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(ui.dp(4), 0, ui.dp(4), 0);
        item.setLayoutParams(params);
    }

    private boolean previewOnly() {
        if (!preview) { return false; }
        message(BuildConfig.PREVIEW_ONLY ? "示例预览不会提交课堂操作。" : "请先登录", false);
        return true;
    }

    private void notificationStateChanged() {
        refreshNotificationControl();
        if (notificationFeedbackOpening == null) { return; }
        if (notificationFeedbackClient != client || preview) { notificationFeedbackOpening = null; return; }
        if (ClassroomNotifications.active(client) == notificationFeedbackOpening) {
            boolean opened = notificationFeedbackOpening;
            notificationFeedbackOpening = null;
            message(opened ? "课堂通知已开启" : "课堂通知已关闭", false);
        } else if (ClassroomNotifications.currentSession() != client && !ClassroomNotifications.stoppedReason(client).isBlank()) {
            notificationFeedbackOpening = null;
            message(ClassroomNotifications.stoppedReason(client), true);
        }
    }

    private void takePhoto() {
        try {
            File directory = new File(getCacheDir(), "capture");
            if (!directory.isDirectory() && !directory.mkdirs()) { throw new IOException("无法创建拍摄目录"); }
            cameraOutput = FileProvider.getUriForFile(this, getPackageName() + ".files",
                    new File(directory, "classroom.jpg"));
            var intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraOutput);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, TAKE_PHOTO);
        } catch (IOException | ActivityNotFoundException | SecurityException | IllegalArgumentException error) {
            message(getString(R.string.camera_unavailable, error.getMessage()), true);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (updater != null && updater.onActivityResult(request)) { return; }
        if (result != RESULT_OK || (request != TAKE_PHOTO && request != PICK_MEDIA) || !signedIn()) { return; }
        selected = request == TAKE_PHOTO ? cameraOutput : data == null ? null : data.getData();
        requestKey = UUID.randomUUID().toString();
        render();
        message(selected == null ? "素材选择失败。" : "素材已选择，可以上传。", selected == null);
    }

    private interface Work<T> { T execute() throws IOException, JSONException; }
    private <T> void execute(Work<T> work, Consumer<T> success) {
        execute(work, success, null);
    }

    private <T> void execute(Work<T> work, Consumer<T> success, Consumer<String> failure) {
        if (busy) { return; }
        busy = true;
        refreshLayout.setEnabled(false);
        controlStates.clear();
        disableControls(root);
        if (busyBar != null) { busyBar.setVisibility(View.VISIBLE); }
        showCancelButton();
        worker.execute(() -> {
            try {
                T result = work.execute();
                runOnUiThread(() -> {
                    if (isDestroyed()) { return; }
                    busy = false;
                    hideCancelButton();
                    if (busyBar != null) { busyBar.setVisibility(View.GONE); }
                    refreshLayout.setRefreshing(false);
                    refreshLayout.setEnabled(refreshablePage() && !preview);
                    restoreControls();
                    status.setVisibility(View.GONE);
                    success.accept(result);
                });
            } catch (IOException | JSONException | IllegalArgumentException | SecurityException error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) { return; }
                    busy = false;
                    hideCancelButton();
                    if (busyBar != null) { busyBar.setVisibility(View.GONE); }
                    refreshLayout.setRefreshing(false);
                    refreshLayout.setEnabled(refreshablePage() && !preview);
                    restoreControls();
                    if (uploadCancelled) {
                        uploadCancelled = false;
                        message("已取消上传，素材保留，可重新上传。", false);
                        return;
                    }
                    String detail = ClientFailure.message(error);
                    if (client != null && error instanceof ApiClient.HttpFailure response && response.status == 401) {
                        clearLogin(); message("登录已失效，请重新登录。", true); return;
                    }
                    if (failure != null) { failure.accept(detail); return; }
                    boolean teachingPage = List.of(Page.CLASSROOM, Page.INTERACTION, Page.REPORT, Page.GROUPS).contains(page);
                    if (!teachingPage || !teaching.failed(detail)) { message(detail, true); }
                });
            }
        });
    }

    private void showCancelButton() {
        if (cancelAction == null) { return; }
        cancelButton = ui.button(root, "取消当前操作", false, () -> {
            Runnable action = cancelAction;
            cancelAction = null;
            if (action != null) { action.run(); }
        });
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(ui.dp(24), 0, ui.dp(24), ui.dp(8));
        cancelButton.setLayoutParams(params);
    }

    private void hideCancelButton() {
        cancelAction = null;
        if (cancelButton != null) { root.removeView(cancelButton); cancelButton = null; }
    }

    private boolean refreshablePage() {
        return List.of(Page.CLASSROOM, Page.CAPTURE, Page.REPORT, Page.INTERACTION, Page.GROUPS).contains(page);
    }

    private void refreshCurrentPage() {
        if (page == Page.CAPTURE) { loadAnalysisTasks(); }
        else { teaching.reload(); }
    }

    private void disableControls(View view) {
        if (view instanceof android.widget.Button || view instanceof EditText || view instanceof android.widget.Spinner) {
            controlStates.put(view, new ControlState(view.isEnabled(), view.getAlpha()));
            view.setEnabled(false);
            view.setAlpha(0.5f);
        }
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) { disableControls(group.getChildAt(i)); }
        }
    }

    private void restoreControls() {
        controlStates.forEach((view, state) -> {
            view.setEnabled(state.enabled());
            view.setAlpha(state.alpha());
        });
        controlStates.clear();
        refreshNotificationControl();
    }

    private void message(String message, boolean error) {
        if (status == null) { return; }
        if (hideNotice != null) { notificationHandler.removeCallbacks(hideNotice); }
        status.setText(message);
        status.setTextColor(error ? 0xffaa2938 : UiKit.BLUE);
        status.setBackgroundColor(error ? 0xffffede8 : UiKit.PALE);
        status.setVisibility(View.VISIBLE);
        var shown = status;
        hideNotice = () -> { if (status == shown) { shown.setVisibility(View.GONE); } };
        notificationHandler.postDelayed(hideNotice, error ? 4800 : 2600);
    }

    @Override
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (busy) { return; }
        if (page == Page.SETTINGS) { navigate(settingsOrigin); }
        else if (page == Page.REGISTER || page == Page.INVITATION) {
            teacherInvitation = "";
            navigate(Page.LOGIN);
        }
        else if (page == Page.PASSWORD || page == Page.CLOSURE) { navigate(Page.PROFILE); }
        else if (page == Page.CLASSROOM && teaching.back()) { return; }
        else if (page == Page.GROUPS) {
            teaching.selectRoot("classroom"); navigate(teacher ? Page.CLASSROOM : Page.PROFILE);
        }
        else if (page == Page.CAPTURE) {
            teaching.selectRoot("classroom");
            navigate(Page.CLASSROOM);
            teaching.reload();
        }
        else if (signedIn() && page != Page.CLASSROOM) {
            teaching.selectRoot("classroom");
            navigate(Page.CLASSROOM);
        }
        else if (preview) { clearLogin(); }
        else {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                    .setTitle("要退出观课吗？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("退出", (dialog, which) -> finish()).show();
        }
    }

    @Override
    protected void onDestroy() {
        if (updater != null) { updater.close(); }
        notificationPermissionClient = null;
        notificationFeedbackClient = null;
        notificationFeedbackOpening = null;
        ClassroomNotifications.removeStateObserver(notificationStateChanged);
        if (client != null && ClassroomNotifications.currentSession() != client) { client.releaseNotifications(); }
        worker.shutdownNow();
        pageReader.shutdownNow();
        notificationWorker.shutdownNow();
        notificationHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
