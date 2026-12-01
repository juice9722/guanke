package edu.ustc.classroom.android;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.widget.LinearLayout;
import android.widget.EditText;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

final class TeachingScreen {
    interface Host {
        void request(String path, JSONObject body, Consumer<String> result);
        void optionalRequest(String path, Consumer<String> result, Consumer<String> failure);
        void refreshInBackground(String path, Consumer<String> result, Consumer<java.io.IOException> failure);
        void redraw();
        void message(String text);
        void capture(long lessonId, String name);
        void export(String name, String csv);
        void open(String destination);
        default void selectionChanged(String groupId, long lessonId) { }
    }
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("ENGAGED", "🙂 投入"), Map.entry("CONFUSED", "🤔 困惑"), Map.entry("BORED", "😴 无聊"),
            Map.entry("REPEAT", "🙋 请再讲一遍"), Map.entry("SLOWER", "🐢 请慢一点"), Map.entry("EXAMPLE", "📝 举个例子"),
            Map.entry("QUESTION", "❓ 有个问题"), Map.entry("SEEN", "👀 已看到"), Map.entry("THANKS", "👍 感谢反馈"),
            Map.entry("EXPLAIN", "💡 现在补充讲解"), Map.entry("SLOWING", "🐢 我会放慢一点"), Map.entry("LATER", "⏳ 稍后集中说明"),
            Map.entry("AGAIN", "🧑‍🏫 现在再讲一遍"), Map.entry("EXAMPLE_NOW", "📝 现在举个例子"),
            Map.entry("ANSWER", "💬 补充说明"), Map.entry("UNDERSTANDING", "📊 随堂理解检查"), Map.entry("EXIT", "📝 课末回顾"),
            Map.entry("UNDERSTOOD", "💡 理解了"), Map.entry("PARTIAL", "🧩 部分理解"), Map.entry("UNCLEAR", "❓ 还没理解"),
            Map.entry("PENDING", "未回应"), Map.entry("RESPONDED", "已回应"), Map.entry("DEFERRED", "稍后处理"),
            Map.entry("RESOLVED", "✅ 已解决"), Map.entry("WITHDRAWN", "已撤回"), Map.entry("RECORDED", "已记录"),
            Map.entry("OPEN", "待回复"), Map.entry("CLOSED", "已关闭"), Map.entry("READY", "课堂尚未开始"),
            Map.entry("LIVE", "反馈收集中"), Map.entry("PAUSED", "反馈已暂停"), Map.entry("ENDED", "课堂已结束"), Map.entry("ARCHIVED", "课堂已归档"));
    private final Activity activity;
    private final UiKit ui;
    private final Host host;
    private final Map<String, String> retryKeys = new HashMap<>();
    private record CheckReply(String username, long lessonId, String checkId) { }
    private final Set<CheckReply> acknowledgedReplies = new HashSet<>();
    private CheckReply pendingReply;
    private long sessionGeneration;
    private JSONArray groups = new JSONArray();
    private JSONArray lessons = new JSONArray();
    private JSONArray members = new JSONArray();
    private JSONObject snapshot;
    private JSONObject report;
    private record ViewKey(String group, long lesson, String view, int page) { }
    private record ViewData(JSONObject snapshot, JSONObject report) { }
    private final Map<ViewKey, ViewData> views = new java.util.LinkedHashMap<>();
    private final Map<String, Integer> savedPages = new HashMap<>();
    private long refreshRevision;
    private boolean awaitingView;
    private String groupId = "";
    private long lessonId = -1;
    private int eventPage;
    private boolean loaded;
    private boolean loading;
    private String loadError = "";
    private String readConfirmation;
    private boolean teacher;
    private boolean preview;
    private String username;
    private String mode = "classroom";
    private String requestedMode = "";
    private String reportTab = "反馈概览";
    private com.google.android.material.bottomsheet.BottomSheetDialog details;
    private android.widget.TextView detailStatus;
    private androidx.appcompat.app.AlertDialog editor;
    private EditText editorField;
    TeachingScreen(Activity activity, UiKit ui, Host host) { this.activity = activity; this.ui = ui; this.host = host; }
    static String label(String code) { return LABELS.getOrDefault(code, code); }
    static JSONObject object(Object... values) {
        var item = new JSONObject();
        try { for (int i = 0; i < values.length; i += 2) { item.put(values[i].toString(), values[i + 1]); } }
        catch (JSONException error) { throw new IllegalArgumentException(error); }
        return item;
    }
    private JSONArray array(String data) {
        try { return new JSONArray(data); } catch (JSONException error) { throw new IllegalArgumentException("班级数据格式不正确", error); }
    }
    private JSONObject json(String data) {
        try { return new JSONObject(data); } catch (JSONException error) { throw new IllegalArgumentException("课堂数据格式不正确", error); }
    }
    private void request(String path, JSONObject body, Consumer<String> result) {
        if (preview) { previewActionBlocked(); return; }
        if (body != null) { refreshRevision++; detailsBusy(true); }
        long generation = sessionGeneration;
        host.request("/teaching" + path, body, data -> {
            if (generation != sessionGeneration) { return; }
            detailsBusy(false);
            if (body != null && editor != null) { editor.dismiss(); editor = null; editorField = null; }
            result.accept(data);
        });
    }
    void reset() {
        sessionGeneration++;
        loaded = false; loading = false; loadError = ""; readConfirmation = null; groups = new JSONArray(); lessons = new JSONArray(); members = new JSONArray();
        snapshot = null; report = null; groupId = ""; lessonId = -1; eventPage = 0;
        views.clear(); savedPages.clear(); refreshRevision++; awaitingView = false;
        mode = "classroom"; requestedMode = ""; retryKeys.clear();
        acknowledgedReplies.clear();
        pendingReply = null;
        reportTab = "反馈概览";
        if (details != null) { details.dismiss(); details = null; }
        if (editor != null) { editor.dismiss(); editor = null; editorField = null; }
    }
    void restoreSelection(String group, long lesson) {
        groupId = group == null ? "" : group;
        lessonId = groupId.isBlank() ? -1 : lesson;
    }
    boolean contentReady() { return preview || loaded && !awaitingView; }
    void refreshAfterResume() {
        if (!contentReady() || preview || lessonId < 0 || !List.of("classroom", "interaction", "report").contains(mode)) { return; }
        ViewKey key = viewKey();
        if (views.containsKey(key)) { refreshVisibleView(key, ++refreshRevision); }
    }
    void openNotice(long target, boolean classroom) {
        if (target < 0) { return; }
        request("/lessons/" + target, null, data -> {
            var incoming = json(data);
            groupId = incoming.optJSONObject("lesson").optString("groupId");
            lessonId = target;
            eventPage = 0;
            clearContext();
            String root = classroom ? "classroom" : "interaction";
            selectRoot(root);
            loaded = false;
            host.open(root);
            reload();
        });
    }
    boolean selectRoot(String root) {
        if (mode.equals(root) && requestedMode.equals(root)) { return false; }
        if (!mode.isBlank()) { savedPages.put(mode, eventPage); }
        mode = root;
        requestedMode = "";
        eventPage = savedPages.getOrDefault(root, 0);
        closeDetails();
        return true;
    }
    void show(LinearLayout parent, String mode, boolean teacher, boolean preview, String username) {
        boolean changed = !requestedMode.equals(mode);
        if (changed) {
            this.mode = mode; requestedMode = mode;
            awaitingView = false;
        }
        mode = this.mode;
        this.teacher = teacher; this.preview = preview; this.username = username;
        if ("report".equals(mode)) {
            var header = ui.row(parent);
            var title = ui.text(header, "报告", 20, UiKit.INK, true);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            var export = ui.button(header, "导出 CSV", false, this::exportReport);
            export.setTextSize(13); export.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        } else if (!List.of("classroom", "interaction").contains(mode)) {
            var header = ui.row(parent);
            var title = ui.text(header, switch (mode) {
                case "feelings" -> "感受记录";
                case "history" -> "记录";
                case "groups", "members" -> teacher ? selectedGroup().optString("name", "班级管理") : "我的班级";
                default -> "";
            }, 20, UiKit.INK, true);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (teacher && List.of("groups", "members").contains(mode) && !groupId.isBlank()) {
                ui.textAction(header, "⌄", this::chooseGroup).setContentDescription("切换班级");
                var rename = ui.textAction(header, "修改班级名称", this::renameGroup);
                rename.setTextSize(12);
            }
            if ("feelings".equals(mode)) { ui.textAction(header, "返回课堂", () -> { this.mode = "classroom"; host.redraw(); }); }
            if (!teacher && "groups".equals(mode)) {
                ui.textAction(header, "返回我的", () -> host.open("profile"));
            }
        }
        if (preview) { loadPreview(); }
        if (changed && loaded && !preview && lessonId >= 0 && List.of("classroom", "interaction", "report").contains(mode)) {
            ViewKey key = viewKey();
            ViewData known = views.get(key);
            if (known == null) {
                awaitingView = true;
                long revision = ++refreshRevision;
                parent.post(() -> { if (revision == refreshRevision && key.equals(viewKey())) { refresh(); } });
                ui.text(parent, "正在读取课堂…", 15, UiKit.MUTED, false);
                return;
            }
            snapshot = known.snapshot(); report = known.report();
            long revision = ++refreshRevision;
            parent.post(() -> refreshVisibleView(key, revision));
        }
        if (awaitingView) { ui.text(parent, "正在读取课堂…", 15, UiKit.MUTED, false); return; }
        if (!loaded) {
            if (loadError.isBlank()) {
                var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(activity);
                progress.setIndeterminate(true);
                progress.setTrackThickness(ui.dp(3));
                progress.setTrackCornerRadius(ui.dp(2));
                parent.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(12)));
                ui.text(parent, "正在读取班级与课堂，下拉可重试。", 15, UiKit.MUTED, false);
            }
            else {
                ui.insight(parent, "读取失败", loadError, true);
                ui.button(parent, "重试读取", false, this::reload);
            }
            return;
        }
        if ("groups".equals(mode)) { if (teacher) { members(parent); } else { groupManagement(parent); } return; }
        if ("members".equals(mode)) { members(parent); return; }
        if ("classroom".equals(mode)) { context(parent); }
        if (snapshot == null) {
            var empty = ui.section(parent, "");
            boolean interaction = "interaction".equals(mode);
            boolean joined = groups.length() > 0;
            ui.text(empty, interaction ? "暂无课堂互动" : joined ? "班级还没有课堂" : "从一间课堂开始", 22, UiKit.INK, true);
            ui.text(empty, interaction
                    ? teacher ? "学生的教学请求会显示在这里。" : "向教师发送请求后，可在这里查看回应。"
                    : joined ? teacher ? "新建课堂后即可开始收集反馈。" : "教师创建课堂后，会显示在这里。"
                    : teacher ? "创建班级和课堂后即可开始收集课堂反馈。" : "在「我的 → 我的班级」输入教师提供的加入码。",
                    15, UiKit.MUTED, false);
            if (teacher && !interaction) {
                ui.button(empty, groupId.isBlank() ? "创建班级" : "新建课堂", true,
                        groupId.isBlank() ? this::createGroup : this::createLesson);
            }
            return;
        }
        switch (mode) {
            case "interaction", "history" -> feed(parent);
            case "feelings" -> feelingsHistory(parent);
            case "report" -> report(parent);
            default -> classroom(parent);
        }
    }
    private void context(LinearLayout parent) {
        var surface = ui.surface(parent);
        contextRow(surface, "班级", selectedGroup().optString("name", "尚未加入班级"), groups,
                groupId, value -> { groupId = value; lessonId = -1; eventPage = 0; clearContext(); loadLessons(); });
        if (groups.length() > 0) {
            contextRow(surface, "课堂", selectedLesson().optString("name",
                            lessonId == -1 ? "尚未创建课堂" : "正在读取课堂"),
                    lessons, Long.toString(lessonId), value -> {
                        lessonId = Long.parseLong(value); eventPage = 0; clearContext(); refresh();
                    });
        }
        if (teacher && !groupId.isBlank()) {
            ui.divider(surface);
            ui.menuRow(surface, "班级管理", "班级", () -> { mode = "members"; refresh(); });
        }
    }
    private void contextRow(LinearLayout parent, String label, String name, JSONArray options,
                            String selected, Consumer<String> onChange) {
        var row = ui.row(parent);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(58)));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        var title = ui.text(row, label, 13, UiKit.MUTED, false);
        title.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(42), -2));
        var value = ui.text(row, name, 15, UiKit.INK, true);
        value.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        value.setMaxLines(2);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (options.length() > 0) {
            var chevron = ui.text(row, "⌄", 18, UiKit.BLUE, false);
            chevron.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            chevron.setPadding(ui.dp(8), ui.dp(6), 0, ui.dp(6));
            chevron.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.setContentDescription("选择" + label + "，当前" + name);
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22385e48),
                    ui.shape(UiKit.SOFT, 12), null));
            row.setOnClickListener(ignored -> chooseContext(label, options, selected, onChange));
        }
    }
    private void chooseContext(String label, JSONArray options, String selected, Consumer<String> onChange) {
        String[] names = new String[options.length()];
        for (int i = 0; i < options.length(); i++) { names[i] = options.optJSONObject(i).optString("name"); }
        new MaterialAlertDialogBuilder(activity).setTitle("选择" + label).setItems(names, (dialog, index) -> {
            String value = options.optJSONObject(index).optString("id");
            if (!value.equals(selected)) { onChange.accept(value); }
        }).show();
    }
    private JSONObject selectedGroup() {
        for (int i = 0; i < groups.length(); i++) {
            if (groups.optJSONObject(i).optString("id").equals(groupId)) { return groups.optJSONObject(i); }
        }
        return new JSONObject();
    }
    private JSONObject selectedLesson() {
        for (int i = 0; i < lessons.length(); i++) {
            var item = lessons.optJSONObject(i);
            if (item != null && item.optLong("id") == lessonId) { return item; }
        }
        return new JSONObject();
    }
    private void groupManagement(LinearLayout parent) {
        for (int i = 0; i < groups.length(); i++) {
            var group = groups.optJSONObject(i);
            ui.listButton(parent, group.optString("name"), group.optString("id").equals(groupId) ? "当前班级" : "切换班级", "", () -> {
                groupId = group.optString("id"); lessonId = -1; eventPage = 0; clearContext(); host.open("classroom"); loadLessons();
            });
        }
        if (teacher && groups.length() > 0) {
            ui.button(parent, "班级成员与加入入口", false, () -> { mode = "members"; refresh(); });
        }
        ui.button(parent, teacher ? "创建班级" : "加入班级", true, () -> form(teacher ? "创建班级" : "加入班级", "",
                teacher ? "班级名称" : "教师提供的12位加入码", teacher ? "创建" : "加入", teacher ? 100 : 12,
                value -> {
                    if (teacher) { request("/groups", object("name", value), result -> reload()); }
                    else { joinGroup(value); }
                }));
    }
    private void joinGroup(String code) {
        var previous = new java.util.HashSet<String>();
        for (int i = 0; i < groups.length(); i++) { previous.add(groups.optJSONObject(i).optString("id")); }
        request("/join", object("code", code), ignored -> request("/groups", null, data -> {
            groups = array(data);
            for (int i = 0; i < groups.length(); i++) {
                String id = groups.optJSONObject(i).optString("id");
                if (!previous.contains(id)) { groupId = id; break; }
            }
            lessonId = -1; eventPage = 0; readConfirmation = "已加入班级";
            beginRead();
            host.open("classroom"); loadLessons();
        }));
    }
    boolean back() {
        if (List.of("members", "feelings").contains(mode)) { host.open("classroom"); return true; }
        return false;
    }
    void reload() {
        beginRead();
        request("/groups", null, result -> { groups = array(result);
            boolean exists = false; for (int i = 0; i < groups.length(); i++) { if (groups.optJSONObject(i).optString("id").equals(groupId)) { exists = true; } }
            if (!exists) {
                groupId = groups.length() == 0 ? "" : groups.optJSONObject(0).optString("id");
                lessonId = -1; eventPage = 0; clearContext();
            }
            loadLessons(); });
    }
    private void loadLessons() {
        beginRead();
        if (groupId.isEmpty()) {
            snapshot = null; lessons = new JSONArray();
            rememberSelection();
            finishRead();
            return;
        }
        request("/groups/" + groupId + "/lessons", null, result -> { lessons = array(result);
            boolean exists = false; for (int i = 0; i < lessons.length(); i++) { if (lessons.optJSONObject(i).optLong("id") == lessonId) { exists = true; } }
            if (!exists) { lessonId = lessons.length() == 0 ? -1 : lessons.optJSONObject(0).optLong("id"); eventPage = 0; clearContext(); }
            refresh(); });
    }
    private void rememberSelection() {
        if (!preview) { host.selectionChanged(groupId, lessonId); }
    }
    private void clearContext() {
        snapshot = null; report = null; members = new JSONArray();
        views.clear(); savedPages.clear(); refreshRevision++;
        closeDetails(); host.redraw();
    }
    private ViewKey viewKey() { return new ViewKey(groupId, lessonId, mode, eventPage); }
    private String lessonPath(ViewKey key) {
        String view = switch (key.view()) {
            case "history" -> "HISTORY";
            case "feelings" -> "SELF_FEELINGS";
            case "interaction" -> teacher ? "REQUESTS" : "SELF_REQUESTS";
            default -> "ALL";
        };
        return "/lessons/" + key.lesson() + "?page=" + key.page() + "&view=" + view;
    }
    private static String reportPath(ViewKey key) { return "/lessons/" + key.lesson() + "/report"; }
    private void rememberView(ViewKey key, ViewData data) {
        if (views.size() >= 12 && !views.containsKey(key)) { views.remove(views.keySet().iterator().next()); }
        views.put(key, data);
    }
    String scrollScope() {
        return groupId + ":" + lessonId + ":" + mode + ":" + eventPage + ("report".equals(mode) ? ":" + reportTab : "");
    }
    private boolean activeRefresh(ViewKey key, long revision) {
        return revision == refreshRevision && loaded && key.equals(viewKey()) && !preview;
    }
    private void refreshVisibleView(ViewKey key, long revision) {
        if (!activeRefresh(key, revision)) { return; }
        Consumer<java.io.IOException> failedRead = error -> {
            if (!activeRefresh(key, revision)) { return; }
            if (error instanceof ApiClient.HttpFailure response && (response.status == 403 || response.status == 404)) {
                clearContext();
                reload();
            } else { host.message("未能更新 · " + ClientFailure.message(error)); }
        };
        host.refreshInBackground("/teaching" + lessonPath(key), data -> {
            if (!activeRefresh(key, revision)) { return; }
            try {
                var lessonSnapshot = new JSONObject(data);
                if (teacher && "report".equals(key.view())) {
                    host.refreshInBackground("/teaching" + reportPath(key), rawReport -> {
                        if (!activeRefresh(key, revision)) { return; }
                        try { updateVisibleView(key, new ViewData(lessonSnapshot, new JSONObject(rawReport))); }
                        catch (JSONException invalid) { host.message("暂时无法读取报告"); }
                    }, failedRead);
                } else { updateVisibleView(key, new ViewData(lessonSnapshot, null)); }
            } catch (JSONException invalid) { host.message("暂时无法读取课堂"); }
        }, failedRead);
    }
    private void updateVisibleView(ViewKey key, ViewData data) {
        rememberView(key, data);
        boolean differs = !data.snapshot().toString().equals(Objects.toString(snapshot))
                || !Objects.toString(data.report()).equals(Objects.toString(report));
        snapshot = data.snapshot(); report = data.report();
        if (differs && (editor == null || !editor.isShowing()) && (details == null || !details.isShowing())) {
            host.redraw();
        }
    }
    private void refresh() {
        refresh(null);
    }
    private void refresh(String confirmation) {
        if (preview) { host.redraw(); return; }
        beginRead();
        if (("groups".equals(mode) || "members".equals(mode)) && teacher) {
            if (groupId.isBlank()) { members = new JSONArray(); finishRead(); return; }
            request("/groups/" + groupId + "/members", null, result -> {
                members = array(result);
                rememberSelection();
                finishRead();
            }); return;
        }
        if ("groups".equals(mode)) { rememberSelection(); finishRead(); return; }
        if (lessonId < 0) { snapshot = null; rememberSelection(); finishRead(); return; }
        ViewKey key = viewKey();
        request(lessonPath(key), null, result -> { snapshot = json(result); report = null;
            var current = lesson();
            if (current != null && current.optLong("id", -1) == lessonId
                    && groupId.equals(current.optString("groupId", groupId))) { rememberSelection(); }
            if (teacher && "report".equals(mode)) { request(reportPath(key), null, data -> {
                report = json(data);
                rememberView(key, new ViewData(snapshot, report));
                finishRead();
                if (confirmation != null) { host.message(confirmation); }
            }); }
            else {
                rememberView(key, new ViewData(snapshot, null));
                finishRead();
                if (confirmation != null) { host.message(confirmation); }
            }
        });
    }
    private void beginRead() {
        refreshRevision++;
        awaitingView = false;
        loaded = false;
        loading = true;
        loadError = "";
        host.redraw();
    }
    private void finishRead() {
        loaded = true;
        loading = false;
        loadError = "";
        host.redraw();
        if (readConfirmation != null) {
            String confirmation = readConfirmation;
            readConfirmation = null;
            host.message(confirmation);
        }
    }
    private JSONObject lesson() { return snapshot.optJSONObject("lesson"); }
    private void createGroup() { form("创建新的班级", "班级名称", "请输入班级名称", "创建", 100,
            value -> request("/groups", object("name", value), result -> {
                groupId = json(result).optString("id"); lessonId = -1; readConfirmation = "班级已创建"; clearContext(); reload();
            })); }
    private void createLesson() { form("新建课堂", "课堂名称", "例如：第2节 · 面向接口编程", "创建", 100,
            value -> request("/groups/" + groupId + "/lessons", object("name", value), result -> {
                lessonId = json(result).optLong("id"); readConfirmation = "课堂已创建"; loadLessons();
            })); }
    private void renameGroup() {
        form("修改班级名称", "班级名称", "请输入班级名称", "保存", 100,
                value -> request("/groups/" + groupId + "/name", object("name", value), result -> {
                    readConfirmation = "班级名称已修改"; reload();
                }));
        if (!preview && editorField != null) {
            editorField.setText(selectedGroup().optString("rawName", selectedGroup().optString("name")));
            editorField.setSelection(editorField.length());
        }
    }
    private void state(String value) {
        Runnable change = () -> request("/lessons/" + lessonId + "/state", object("state", value), result -> loadLessons());
        if (List.of("ENDED", "ARCHIVED").contains(value)) {
            confirm("ENDED".equals(value) ? "结束本次课堂" : "归档本次课堂",
                    "ENDED".equals(value) ? "结束后不再接收实时反馈。" : "确认归档本次课堂？", change);
        }
        else { change.run(); }
    }
    private void classroom(LinearLayout parent) {
        String state = lesson().optString("state");
        if (teacher) {
            ui.hero(parent, classroomState(state), classroomFocus());
            var controls = ui.row(parent);
            switch (state) {
                case "READY" -> ui.equal(ui.button(controls, "开始课堂", true, () -> state("LIVE")));
                case "LIVE" -> {
                    ui.equal(ui.button(controls, "暂停收集", false, () -> state("PAUSED")));
                    ui.equal(ui.button(controls, "结束课堂", false, () -> state("ENDED")));
                }
                case "PAUSED" -> {
                    ui.equal(ui.button(controls, "恢复收集", false, () -> state("LIVE")));
                    ui.equal(ui.button(controls, "结束课堂", false, () -> state("ENDED")));
                }
                case "ENDED" -> ui.equal(ui.button(controls, "归档课堂", false, () -> state("ARCHIVED")));
                default -> { }
            }
            ui.sectionHeader(parent, "课堂工具", "", null);
            var tools = ui.row(parent);
            var question = ui.actionTile(tools, "发起提问", "提问", this::questionMenu);
            question.setEnabled("LIVE".equals(state));
            question.setAlpha(question.isEnabled() ? 1f : .46f);
            question.setContentDescription(question.isEnabled() ? "发起提问" : "发起提问，课堂进行中可用");
            ui.equal(question);
            var topic = ui.actionTile(tools, "标记知识点", "标记", this::markTopic);
            topic.setEnabled(!List.of("ENDED", "ARCHIVED").contains(state));
            topic.setAlpha(topic.isEnabled() ? 1f : .46f);
            topic.setContentDescription(topic.isEnabled() ? "标记知识点" : "标记知识点，课堂已结束");
            ui.equal(topic);
            var tools2 = ui.row(parent);
            ui.equal(ui.actionTile(tools2, "AI 观测", "AI", this::capture));
            openChecks(parent);
            requestPreview(parent);
        } else {
            ui.hero(parent, classroomState(state), classroomFocus());
            openChecks(parent);
            if (!"LIVE".equals(state)) {
                ui.insight(parent, "实时反馈暂未开放", "教师恢复课堂后可以回复检查或发送反馈。", true);
            }
            ui.sectionHeader(parent, "此刻的课堂感受", "查看感受记录", () -> {
                this.mode = "feelings"; eventPage = 0; refresh();
            });
            var feelings = ui.surface(parent);
            emojiButtons(feelings, "FEELING", List.of("ENGAGED", "CONFUSED", "BORED"), null);
            ui.sectionHeader(parent, "需要老师调整", "", null);
            var request = ui.surface(parent);
            emojiButtons(request, "REQUEST", List.of("REPEAT", "SLOWER", "EXAMPLE", "QUESTION"), null);
        }
    }

    private String classroomFocus() {
        String topic = currentTopic();
        return topic.isBlank() ? lesson().optString("name") : topic;
    }

    private String currentTopic() {
        String topic = lesson().optString("topic");
        return topic.isBlank() ? "" : "当前知识点 · " + topic;
    }

    private void markTopic() {
        form("当前知识点", "知识点", "请输入知识点", "保存", 100,
                value -> request("/lessons/" + lessonId + "/topic", object("name", value),
                        result -> refresh("已标记知识点")));
        if (!preview && editorField != null) {
            editorField.setText(lesson().optString("topic"));
            editorField.setSelection(editorField.length());
        }
    }

    private static String classroomState(String state) {
        return switch (state) {
            case "READY" -> "课堂尚未开始";
            case "LIVE" -> "反馈收集中";
            case "PAUSED" -> "反馈已暂停";
            case "ENDED" -> "课堂已结束";
            case "ARCHIVED" -> "课堂已归档";
            default -> label(state);
        };
    }

    private void requestPreview(LinearLayout parent) {
        var visible = snapshot.optJSONArray("pendingRequests");
        ui.sectionHeader(parent, "学生请求", "查看全部", () -> {
            eventPage = 0; host.open("interaction");
        });
        var list = ui.surface(parent);
        if (visible == null || visible.length() == 0) { ui.text(list, "暂无待回应请求", 15, UiKit.MUTED, false); return; }
        for (int i = 0; i < visible.length(); i++) {
            var item = visible.optJSONObject(i);
            ui.listRow(list, eventTitle(item), authorName(item) + " · " + time(item.optString("createdAt")),
                    "互动", () -> eventDetails(item));
            if (i + 1 < visible.length()) { ui.divider(list); }
        }
    }

    private void openChecks(LinearLayout parent) {
        var checks = snapshot.optJSONArray("openChecks");
        if (checks != null && checks.length() > 0) {
            ui.sectionHeader(parent, teacher ? "进行中的提问 · " + checks.length() + " 项" : "老师正在提问", "", null);
            var section = ui.surface(parent);
            for (int i = 0; i < checks.length(); i++) {
                var item = checks.optJSONObject(i);
                String status = teacher ? "已发给全班" : repliedTo(item.optString("id")) ? "已回复" : "待回复";
                ui.listRow(section, label(item.optString("code")), status, "提问", () -> checkDetails(item));
                if (i + 1 < checks.length()) { ui.divider(section); }
            }
        }
    }
    private boolean repliedTo(String checkId) {
        var answer = new CheckReply(username, lessonId, checkId);
        if (acknowledgedReplies.contains(answer)) { return true; }
        var replied = snapshot == null ? null : snapshot.optJSONArray("repliedChecks");
        for (int i = 0; replied != null && i < replied.length(); i++) {
            if (checkId.equals(replied.optString(i))) {
                acknowledgedReplies.add(answer);
                return true;
            }
        }
        return false;
    }
    private LinearLayout detailPanel(String title) {
        var panel = ui.column();
        panel.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(24));
        panel.setBackground(ui.shape(UiKit.WHITE, 24));
        var heading = ui.row(panel);
        ui.text(heading, title, 20, UiKit.INK, true).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ui.textAction(heading, "关闭", this::closeDetails);
        var body = ui.column();
        detailStatus = ui.text(body, "", 14, UiKit.BLUE, false);
        detailStatus.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        detailStatus.setVisibility(android.view.View.GONE);
        var scroll = new android.widget.ScrollView(activity);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        details = new com.google.android.material.bottomsheet.BottomSheetDialog(activity);
        details.setContentView(panel);
        details.getBehavior().setMaxHeight((int) (activity.getResources().getDisplayMetrics().heightPixels * .85f));
        return body;
    }
    private void showDetails() {
        details.show();
        details.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
    }
    private void detailsBusy(boolean busy) {
        if (details == null || !details.isShowing()) { return; }
        enableDetailControls(details.getWindow().getDecorView(), !busy);
        details.setCancelable(!busy);
        detailStatus.setText("正在提交，请稍候…");
        detailStatus.setTextColor(UiKit.BLUE);
        detailStatus.setVisibility(busy ? android.view.View.VISIBLE : android.view.View.GONE);
    }
    private void enableDetailControls(android.view.View view, boolean enabled) {
        if (view instanceof android.widget.Button) { view.setEnabled(enabled); }
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) { enableDetailControls(group.getChildAt(i), enabled); }
        }
    }
    private void checkDetails(JSONObject item) {
        var body = detailPanel(label(item.optString("code")));
        ui.text(body, item.optString("note"), 18, UiKit.INK, false);
        if (teacher) {
            var results = ui.column();
            body.addView(results);
            var currentDetails = details;
            long currentLesson = lessonId;
            var actions = ui.column();
            body.addView(actions);
            Runnable readResults = () -> checkResults(results, item, currentDetails, currentLesson, actions);
            ui.button(actions, "刷新结果", false, readResults);
            ui.button(actions, "结束本次提问", false, () -> eventState(item.optString("id"), "CLOSED"));
            showDetails();
            readResults.run();
            return;
        } else if (repliedTo(item.optString("id"))) {
            ui.text(body, "已回复", 14, UiKit.BLUE, true);
        } else {
            if (!"LIVE".equals(lesson().optString("state"))) {
                ui.text(body, "课堂恢复后可以回复。", 14, UiKit.MUTED, false);
            }
            emojiButtons(body, "ANSWER", List.of("UNDERSTOOD", "PARTIAL", "UNCLEAR"), item.optString("id"));
        }
        showDetails();
    }
    private void checkResults(LinearLayout target, JSONObject item,
                              com.google.android.material.bottomsheet.BottomSheetDialog expectedDetails, long expectedLesson,
                              LinearLayout actions) {
        target.removeAllViews();
        ui.text(target, "正在读取回复…", 14, UiKit.MUTED, false);
        enableDetailControls(actions, false);
        host.optionalRequest("/teaching/lessons/" + expectedLesson + "/report", data -> {
            if (details != expectedDetails || !expectedDetails.isShowing() || lessonId != expectedLesson) { return; }
            enableDetailControls(actions, true);
            target.removeAllViews();
            var currentReport = json(data);
            var checks = currentReport.optJSONArray("checks");
            for (int i = 0; checks != null && i < checks.length(); i++) {
                var result = checks.optJSONObject(i);
                if (item.optString("id").equals(result.optJSONObject("check").optString("id"))) {
                    understandingResults(target, result, currentReport.optInt("members"));
                    return;
                }
            }
            ui.text(target, "暂未找到本次提问的结果，请刷新重试。", 14, UiKit.MUTED, false);
        }, error -> {
            if (details != expectedDetails || !expectedDetails.isShowing() || lessonId != expectedLesson) { return; }
            enableDetailControls(actions, true);
            target.removeAllViews();
            ui.text(target, "没能读取回复，请刷新重试。", 14, UiKit.MUTED, false);
        });
    }
    private void emojiButtons(LinearLayout parent, String kind, List<String> codes, String target) {
        int columns = codes.size() == 3 ? 3 : 2;
        LinearLayout row = null;
        for (int i = 0; i < codes.size(); i++) {
            if (i % columns == 0) { row = new LinearLayout(activity); parent.addView(row); }
            String code = codes.get(i);
            var choice = ui.button(row, label(code).replaceFirst(" ", "\n"), false, () -> {
            if ("FEELING".equals(kind) || "ANSWER".equals(kind) || "RESPONSE".equals(kind)) { send(kind, code, "", target); }
            else { compose(kind, code, target); }
            });
            choice.setContentDescription(label(code)); choice.setTextSize(14); choice.setMinHeight(ui.dp("REQUEST".equals(kind) ? 56 : 76));
            var styled = new android.text.SpannableString(label(code).replaceFirst(" ", "\n"));
            int symbolEnd = styled.toString().indexOf('\n');
            // 相对字号随系统字体缩放，固定 dp 的 emoji 会在大字体下失衡。
            styled.setSpan(new android.text.style.RelativeSizeSpan(1.85f), 0, symbolEnd, 0);
            if (!"REQUEST".equals(kind)) { choice.setText(styled); }
            else { choice.setText(label(code)); }
            choice.setTextColor(UiKit.INK);
            boolean available = !List.of("FEELING", "REQUEST", "ANSWER").contains(kind)
                    || "LIVE".equals(lesson().optString("state"));
            choice.setEnabled(available);
            choice.setAlpha(available ? 1f : .46f);
            choice.setBackgroundTintList(android.content.res.ColorStateList.valueOf(UiKit.SOFT));
            var params = new LinearLayout.LayoutParams(0, -2, 1); params.setMargins(ui.dp(3), ui.dp(5), ui.dp(3), ui.dp(5)); choice.setLayoutParams(params);
        }
    }
    private void compose(String kind, String code, String parent) {
        if ("REQUEST".equals(kind)) {
            form(label(code), "", "请填写具体内容或知识点（必填）", "发送", 500, value -> {
                if (value.isBlank()) { failed("请填写具体内容或知识点"); return; }
                send(kind, code, value, parent);
            });
            return;
        }
        if ("CHECK".equals(kind)) {
            if ("EXIT".equals(code)) {
                confirm("发起课末回顾？", "请学生回复对本节课的整体理解程度。",
                        () -> send(kind, code, "这节课的内容，你理解得怎么样？", null));
            } else {
                form(label(code), "本轮问题", "", "发送", 500, value -> {
                    if (value.isBlank()) { failed("请填写本轮问题"); return; }
                    send(kind, code, value, parent);
                });
            }
            return;
        }
        form(label(code), "", "RESPONSE".equals(kind) && "ANSWER".equals(code)
                        ? "请输入答复内容" : "补充说明（选填）", "发送", 500,
                value -> send(kind, code, value, parent));
    }
    private void send(String kind, String code, String note, String parent) {
        if (preview) { previewActionBlocked(); return; }
        CheckReply answer = "ANSWER".equals(kind) ? new CheckReply(username, lessonId, parent) : null;
        if (answer != null) {
            if (parent == null || parent.isBlank() || pendingReply != null || repliedTo(parent)) { return; }
            pendingReply = answer;
        }
        String signature = lessonId + "|" + kind + "|" + code + "|" + note + "|" + parent;
        String key = retryKeys.computeIfAbsent(signature, k -> UUID.randomUUID().toString());
        request("/lessons/" + lessonId + "/events", object("kind", kind, "code", code, "note", note,
                "parentId", parent == null ? JSONObject.NULL : parent, "requestKey", key), result -> {
                    if (answer != null && pendingReply != answer) { return; }
                    retryKeys.remove(signature);
                    if (answer != null) {
                        acknowledgeReply(answer);
                        return;
                    }
                    closeDetails();
                    refresh("RESPONSE".equals(kind) ? "已回应" : "已发送");
                });
    }
    private void acknowledgeReply(CheckReply answer) {
        pendingReply = null;
        acknowledgedReplies.add(answer);
        if (lessonId == answer.lessonId() && Objects.equals(username, answer.username())) {
            closeDetails();
            host.redraw();
            host.message("已回复");
        }
    }
    private void eventState(String id, String state) {
        request("/lessons/" + lessonId + "/events/" + id + "/state", object("state", state), result -> {
            closeDetails();
            refresh("WITHDRAWN".equals(state) ? "已撤回" : "提问已结束");
        });
    }
    private void closeDetails() { if (details != null) { details.dismiss(); details = null; } }
    private void feed(LinearLayout parent) {
        boolean history = "history".equals(mode);
        var rows = snapshot.optJSONArray("events");
        var visibleRows = new ArrayList<JSONObject>();
        for (int i = 0; rows != null && i < rows.length(); i++) {
            var item = rows.optJSONObject(i);
            String kind = item.optString("kind");
            if (history && !item.optString("author").equals(username)) { continue; }
            if (!history && (!"REQUEST".equals(kind)
                    || !teacher && !item.optString("author").equals(username))) { continue; }
            visibleRows.add(item);
        }
        boolean requestView = !history;
        if (requestView) { visibleRows.sort(java.util.Comparator.comparingInt(this::requestGroup)); }
        String lastDate = "";
        LinearLayout list = null;
        for (var item : visibleRows) {
            String kind = item.optString("kind");
            String date = time(item.optString("createdAt"));
            String day = requestView ? requestGroupLabel(item) : date.length() >= 5 ? date.substring(0, 5) : date;
            if (!lastDate.equals(day)) {
                String heading = day;
                if (requestView) {
                    int group = requestGroup(item);
                    long count = requestTotal(group, visibleRows);
                    heading += " · " + count + " 条";
                }
                ui.sectionHeader(parent, heading, "", null);
                list = ui.surface(parent);
                lastDate = day;
            } else if (list != null) { ui.divider(list); }
            boolean ownRequest = !teacher && requestView;
            String metadata = (history || ownRequest ? "" : authorName(item) + " · ")
                    + ("REQUEST".equals(kind) ? responseLabel(item) : label(item.optString("state"))) + "\n" + date;
            if (!"REQUEST".equals(kind) && !item.optString("note").isBlank()) {
                metadata += "\n" + item.optString("note");
            }
            if ("FEELING".equals(kind)) {
                ui.text(list, label(item.optString("code")), 17, UiKit.INK, true);
                ui.text(list, metadata, 13, UiKit.MUTED, false);
            } else {
                var event = ui.listRow(list, eventTitle(item), metadata,
                        "RESPONSE".equals(kind) ? "回应" : "请求", () -> eventDetails(item));
                event.setMaxLines(5);
                event.setTag("event-" + item.optString("id"));
            }
        }
        if (visibleRows.isEmpty()) {
            var empty = ui.surface(parent);
            ui.text(empty, history ? "暂无记录" : teacher ? "暂无学生请求" : "还没有向教师发送请求", 16, UiKit.MUTED, false);
        }
        var paging = ui.row(parent);
        ui.text(paging, "第 " + (eventPage + 1) + " 页" + (requestView ? "" : " · " + visibleRows.size() + " 条"), 12, UiKit.MUTED, false)
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (eventPage > 0) { ui.textAction(paging, "上一页", () -> { eventPage--; refresh(); }); }
        if (!preview && snapshot.optBoolean("hasNext")) { ui.textAction(paging, "下一页", () -> { eventPage++; refresh(); }); }
    }

    private JSONObject latestResponse(JSONObject item) {
        var responses = snapshot.optJSONObject("responses");
        return responses == null ? null : responses.optJSONObject(item.optString("id"));
    }
    private long requestTotal(int group, List<JSONObject> rows) {
        var totals = snapshot.optJSONArray("requestCounts");
        if (totals == null) { return rows.stream().filter(row -> requestGroup(row) == group).count(); }
        String state = group == 0 ? "PENDING" : group == 1 ? "RESPONDED" : "WITHDRAWN";
        for (int i = 0; i < totals.length(); i++) {
            var item = totals.optJSONObject(i);
            if (item != null && state.equals(item.optString("code"))) { return item.optLong("count"); }
        }
        return 0;
    }
    private String responseLabel(JSONObject item) {
        if ("WITHDRAWN".equals(item.optString("state"))) { return "已撤回"; }
        var response = latestResponse(item);
        return response == null ? "未回应" : "已回应 · " + label(response.optString("code"));
    }
    private int requestGroup(JSONObject item) {
        if ("WITHDRAWN".equals(item.optString("state"))) { return 2; }
        return latestResponse(item) == null ? 0 : 1;
    }
    private String requestGroupLabel(JSONObject item) {
        int group = requestGroup(item);
        return group == 2 ? "已撤回" : group == 0 ? "未回应" : "已回应";
    }
    private String authorName(JSONObject item) {
        var names = snapshot.optJSONObject("displayNames");
        return names == null ? item.optString("author") : names.optString(item.optString("author"), item.optString("author"));
    }
    private void feelingsHistory(LinearLayout parent) {
        ui.text(parent, lesson().optString("name"), 14, UiKit.MUTED, false);
        var rows = snapshot.optJSONArray("events");
        String lastDate = "";
        LinearLayout list = null;
        int count = 0;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            var item = rows.optJSONObject(i);
            if (!"FEELING".equals(item.optString("kind")) || !item.optString("author").equals(username)) { continue; }
            String date = time(item.optString("createdAt"));
            String day = date.length() >= 5 ? date.substring(0, 5) : date;
            if (!lastDate.equals(day)) {
                ui.sectionHeader(parent, day, "", null);
                list = ui.surface(parent);
                lastDate = day;
            } else if (list != null) { ui.divider(list); }
            ui.text(list, label(item.optString("code")), 17, UiKit.INK, true);
            ui.text(list, "已记录 · " + date, 13, UiKit.MUTED, false);
            count++;
        }
        if (count == 0) {
            var empty = ui.surface(parent);
            ui.text(empty, "还没有课堂感受记录", 16, UiKit.MUTED, false);
        }
        var paging = ui.row(parent);
        ui.text(paging, "第 " + (eventPage + 1) + " 页 · " + count + " 条", 12, UiKit.MUTED, false)
                .setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        if (eventPage > 0) { ui.textAction(paging, "上一页", () -> { eventPage--; refresh(); }); }
        if (!preview && snapshot.optBoolean("hasNext")) { ui.textAction(paging, "下一页", () -> { eventPage++; refresh(); }); }
    }
    private String eventTitle(JSONObject item) {
        String title = label(item.optString("code"));
        String note = item.optString("note");
        return "REQUEST".equals(item.optString("kind")) && !note.isBlank() ? title + "：" + note : title;
    }
    private void eventDetails(JSONObject item) {
        var body = detailPanel(eventTitle(item));
        ui.text(body, (teacher ? authorName(item) + " · " : "") + time(item.optString("createdAt")), 13, UiKit.MUTED, false);
        ui.text(body, "REQUEST".equals(item.optString("kind")) ? responseLabel(item) : label(item.optString("state")), 14, UiKit.BLUE, true);
        if (!"REQUEST".equals(item.optString("kind")) && !item.optString("note").isBlank()) {
            ui.text(body, item.optString("note"), 14, UiKit.INK, true);
        }
        String kind = item.optString("kind");
        String id = item.optString("id");
        String lessonState = lesson().optString("state");
        boolean teacherCanRespond = List.of("LIVE", "ENDED").contains(lessonState);
        boolean studentCanUpdate = !"ARCHIVED".equals(lessonState);
        if (teacher && teacherCanRespond && "PENDING".equals(item.optString("state"))
                && "REQUEST".equals(kind) && latestResponse(item) == null) {
            ui.sectionHeader(body, "选择回应", "", null);
            List<String> codes = switch (item.optString("code")) {
                case "REPEAT" -> List.of("AGAIN");
                case "SLOWER" -> List.of("SLOWING");
                case "EXAMPLE" -> List.of("EXAMPLE_NOW");
                case "QUESTION" -> List.of("EXPLAIN", "LATER");
                default -> List.of();
            };
            emojiButtons(body, "RESPONSE", codes, id);
        }
        if (!teacher && studentCanUpdate && item.optString("author").equals(username) && "REQUEST".equals(kind)
                && "PENDING".equals(item.optString("state")) && latestResponse(item) == null) {
            ui.textAction(body, "撤回请求", () -> confirm("撤回请求", "撤回后历史保留，此请求不再等待教师处理。", () -> eventState(id, "WITHDRAWN")));
        }
        showDetails();
    }
    private void members(LinearLayout parent) {
        JSONObject selected = null; for (int i = 0; i < groups.length(); i++) { if (groups.optJSONObject(i).optString("id").equals(groupId)) { selected = groups.optJSONObject(i); } }
        if (!teacher) { return; }
        if (selected == null) {
            ui.text(parent, "还没有班级，先创建一个吧。", 16, UiKit.MUTED, false);
            ui.button(parent, "创建新的班级", true, this::createGroup);
            ui.textAction(parent, "返回", () -> host.open("classroom"));
            return;
        }
        var card = ui.card(parent);
        String joinCode = selected.optString("joinCode");
        ui.copyRow(card, "加入码", joinCode, "group-join-code", () -> {
            if (preview) { previewActionBlocked(); return; }
            var clipboard = activity.getSystemService(android.content.ClipboardManager.class);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("班级加入码", joinCode));
            host.message("加入码已复制");
        });
        boolean open = selected.optBoolean("joiningOpen"); ui.text(card, open ? "加入入口开放中" : "已关闭加入入口", 15, UiKit.MUTED, false);
        ui.button(card, open ? "关闭加入入口" : "开启加入入口", false,
                () -> request("/groups/" + groupId + "/joining", object("open", !open), result -> {
                    readConfirmation = open ? "加入入口已关闭" : "加入入口已开启"; reload();
                }));
        ui.sectionHeader(parent, "班级成员 · " + members.length() + " 人", "", null);
        var list = ui.surface(parent);
        if (members.length() == 0) { ui.text(list, "暂无学生加入", 15, UiKit.MUTED, false); }
        for (int i = 0; i < members.length(); i++) {
            String name = members.optJSONObject(i).optString("username");
            String realName = members.optJSONObject(i).optString("realName", name);
            var member = ui.row(list);
            member.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
            var identity = ui.column();
            member.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
            ui.text(identity, realName, 15, UiKit.INK, true);
            var remove = ui.textAction(member, "移出", () -> confirm("确认移出学生：" + realName + "？",
                    "",
                    () -> request("/groups/" + groupId + "/remove", object("username", name), result -> reload())));
            remove.setTextColor(0xffa12f35);
            remove.setContentDescription("将学生 " + realName + " 移出班级");
            if (i + 1 < members.length()) { ui.divider(list); }
        }
        ui.sectionHeader(parent, "课堂列表", "", null);
        var classroomList = ui.surface(parent);
        if (lessons.length() == 0) { ui.text(classroomList, "还没有课堂，可以在下面新建。", 15, UiKit.MUTED, false); }
        for (int i = 0; i < lessons.length(); i++) {
            var item = lessons.optJSONObject(i);
            long target = item.optLong("id");
            ui.listRow(classroomList, item.optString("name"), label(item.optString("state")), "课堂", () -> {
                lessonId = target; eventPage = 0; loaded = false; clearContext(); host.open("classroom"); refresh();
            });
            if (i + 1 < lessons.length()) { ui.divider(classroomList); }
        }
        var newLesson = ui.surface(parent);
        ui.menuRow(newLesson, "新建课堂", "课堂", this::createLesson);
        ui.button(parent, "创建新的班级", false, this::createGroup);
        ui.textAction(parent, "返回", () -> host.open("classroom"));
    }
    private void chooseGroup() {
        chooseContext("班级", groups, groupId, value -> {
            groupId = value; lessonId = -1; eventPage = 0; clearContext(); loadLessons();
        });
    }
    private void report(LinearLayout parent) {
        if (report == null) { return; }
        int responders = countTotal(report.optJSONArray("feelings"));
        var requestCounts = report.optJSONArray("requests");
        var tabs = ui.row(parent);
        for (String tab : List.of("反馈概览", "提问统计")) {
            var button = ui.button(tabs, tab, reportTab.equals(tab), () -> { reportTab = tab; host.redraw(); });
            button.setTextSize(14); button.setSelected(reportTab.equals(tab)); ui.equal(button);
        }
        switch (reportTab) {
            case "提问统计" -> checkReport(parent);
            default -> {
                String topic = currentTopic();
                if (!topic.isBlank()) { ui.text(parent, topic, 15, UiKit.INK, false); }
                ui.sectionHeader(parent, "最近5分钟的感受", "", null);
                ui.metricBand(parent, new String[]{Integer.toString(report.optInt("members")), Integer.toString(responders)},
                        new String[]{"班级成员", "近5分钟表达人数"});
                var feelings = ui.surface(parent);
                counts(feelings, report.optJSONArray("feelings"), "人");
                ui.sectionHeader(parent, "请求处理进度", "", null);
                var requests = ui.surface(parent);
                counts(requests, requestCounts, "条");
                trend(parent);
            }
        }
    }
    private void exportReport() {
        if (report == null) { host.message("请先选择有报告的课堂。"); return; }
        if (preview) { host.message("预览不能导出真实报告。"); return; }
        host.export("观课-" + lessonId + "-反馈报告.csv", reportCsv());
    }
    private void questionMenu() {
        var body = detailPanel("发起课堂提问");
        var choices = ui.surface(body);
        ui.listRow(choices, "随堂理解检查", "输入一个具体问题，了解学生对这一点的理解程度", "提问", () -> {
            closeDetails(); compose("CHECK", "UNDERSTANDING", null);
        });
        ui.divider(choices);
        ui.listRow(choices, "课末回顾", "下课前快速了解学生对整节课的理解程度", "提问", () -> {
            closeDetails(); compose("CHECK", "EXIT", null);
        });
        showDetails();
    }
    private static int countTotal(JSONArray rows) {
        int total = 0;
        for (int i = 0; rows != null && i < rows.length(); i++) { total += rows.optJSONObject(i).optInt("count"); }
        return total;
    }
    private void checkReport(LinearLayout parent) {
        var checks = report.optJSONArray("checks");
        if (checks == null || checks.length() == 0) { ui.text(parent, "还没有发起课堂提问", 16, UiKit.MUTED, false); return; }
        int membersAtRead = report.optInt("members");
        var list = ui.surface(parent);
        for (int i = 0; i < checks.length(); i++) {
            var check = checks.optJSONObject(i);
            ui.listRow(list, check.optJSONObject("check").optString("note"),
                    replyCount(check.optLong("participants"), membersAtRead), "提问", () -> {
                        var panel = detailPanel("提问结果");
                        ui.text(panel, check.optJSONObject("check").optString("note"), 17, UiKit.INK, true);
                        understandingResults(panel, check, membersAtRead);
                        showDetails();
                    });
            if (i + 1 < checks.length()) { ui.divider(list); }
        }
    }
    private static String replyCount(long replies, int members) {
        return replies > members ? "已回复 " + replies + " 人 · 当前班级 " + members + " 人"
                : "已回复 " + replies + " / " + members + " 人";
    }

    private void understandingResults(LinearLayout parent, JSONObject result, int members) {
        String[] codes = {"UNDERSTOOD", "PARTIAL", "UNCLEAR"};
        int[] colors = {UiKit.BLUE, UiKit.AMBER, 0xff7964a6};
        int[] replies = new int[codes.length];
        var answers = result.optJSONArray("answers");
        for (int i = 0; answers != null && i < answers.length(); i++) {
            var answer = answers.optJSONObject(i);
            for (int j = 0; j < codes.length; j++) {
                if (codes[j].equals(answer.optString("code"))) { replies[j] = answer.optInt("count"); }
            }
        }
        int total = java.util.Arrays.stream(replies).sum();
        ui.text(parent, replyCount(total, members), 12, UiKit.MUTED, false);
        if (total == 0) { return; }

        int[] labelColors = {UiKit.BLUE, 0xff865018, 0xff5e497e};
        var labels = new UnderstandingLabels(activity, total, ui.dp(4));
        parent.addView(labels, new LinearLayout.LayoutParams(-1, -2));
        var bar = new LinearLayout(activity);
        bar.setBackground(ui.shape(UiKit.LINE, 5));
        bar.setClipToOutline(true);
        bar.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var barLayout = new LinearLayout.LayoutParams(-1, ui.dp(10));
        barLayout.setMargins(0, 0, 0, ui.dp(8));
        parent.addView(bar, barLayout);
        for (int i = 0; i < codes.length; i++) {
            if (replies[i] <= 0) { continue; }
            var text = new android.widget.TextView(activity);
            text.setText(activity.getString(R.string.reply_segment, label(codes[i]), replies[i]));
            text.setTextSize(13);
            text.setTextColor(labelColors[i]);
            text.setGravity(android.view.Gravity.CENTER);
            text.setPadding(0, 0, 0, ui.dp(4));
            labels.addSegment(text, replies[i]);
            var segment = new android.view.View(activity);
            segment.setBackgroundColor(colors[i]);
            bar.addView(segment, new LinearLayout.LayoutParams(0, -1, replies[i]));
        }
    }

    private static final class UnderstandingLabels extends android.view.ViewGroup {
        private final int total;
        private final int gap;
        private final List<Integer> counts = new ArrayList<>();

        UnderstandingLabels(Activity activity, int total, int gap) {
            super(activity);
            this.total = total;
            this.gap = gap;
        }

        void addSegment(android.widget.TextView label, int count) {
            counts.add(count);
            addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int count = getChildCount();
            if (count == 0) {
                setMeasuredDimension(width, 0);
                return;
            }
            int largest = Math.max(0, (width - (count - 1) * gap) / count);
            int height = 0;
            for (int i = 0; i < getChildCount(); i++) {
                var child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(largest, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                height = Math.max(height, child.getMeasuredHeight());
            }
            setMeasuredDimension(width, resolveSize(height, heightSpec));
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int width = right - left;
            int height = bottom - top;
            int remaining = (getChildCount() - 1) * gap;
            for (int i = 0; i < getChildCount(); i++) { remaining += getChildAt(i).getMeasuredWidth(); }
            int minimumLeft = 0;
            int previousCount = 0;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                var child = getChildAt(i);
                int labelWidth = child.getMeasuredWidth();
                int labelHeight = child.getMeasuredHeight();
                int count = counts.get(i);
                // Fit the labels without changing the data proportions of the bar.
                int centered = Math.round(width * (previousCount + count * .5f) / total - labelWidth * .5f);
                int x = Math.max(minimumLeft, Math.min(centered, width - remaining));
                int anchor = rtl ? width - x - labelWidth : x;
                child.layout(anchor, height - labelHeight, anchor + labelWidth, height);
                previousCount += count;
                minimumLeft = x + labelWidth + gap;
                remaining -= labelWidth + gap;
            }
        }
    }
    private String reportCsv() {
        var csv = new StringBuilder("\uFEFF类型,项目,人数或次数\r\n");
        for (String type : List.of("feelings", "requests")) { var rows = report.optJSONArray(type); for (int i = 0; rows != null && i < rows.length(); i++) { var row = rows.optJSONObject(i); csv.append(type).append(',').append(csvCell(label(row.optString("code")))).append(',').append(row.optInt("count")).append("\r\n"); } }
        var checks = report.optJSONArray("checks"); for (int i = 0; checks != null && i < checks.length(); i++) { var check = checks.optJSONObject(i); var rows = check.optJSONArray("answers"); for (int j = 0; j < rows.length(); j++) { var row = rows.optJSONObject(j); csv.append("检查").append(i + 1).append(',').append(csvCell(label(row.optString("code")))).append(',').append(row.optInt("count")).append("\r\n"); } }
        return csv.toString();
    }
    // 未知 code 会原样进入导出，前缀中性化避免被表格软件当公式执行。
    private static String csvCell(String value) {
        String text = value == null ? "" : value;
        if (text.stripLeading().matches("^[=+@\\t\\r-].*")) { text = "'" + text; }
        return text.replace(",", "，");
    }
    private void trend(LinearLayout parent) {
        ui.sectionHeader(parent, "感受变化 · 最近60分钟", "", null);
        var card = ui.surface(parent);
        var rows = report.optJSONArray("trend");
        if (rows == null || rows.length() == 0) { ui.text(card, "暂无有效数据", 16, UiKit.MUTED, false); return; }
        var buckets = new ArrayList<FeedbackSeries.Bucket>();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            buckets.add(new FeedbackSeries.Bucket(java.time.Instant.parse(row.optString("minute")).toEpochMilli(),
                    row.optString("code"), row.optInt("count")));
        }
        var series = FeedbackSeries.fromBuckets(buckets, System.currentTimeMillis());
        var chart = new FeedbackTrendView(activity, series, 3);
        chart.setContentDescription("投入、困惑、无聊的每分钟发送次数；各类总次数见下方文字。");
        card.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(180)));
        for (int i = 0; i < 3; i++) {
            ui.text(card, label(FeedbackSeries.CODES[i]) + " · " + series.total(i) + " 次", 14, FeedbackTrendView.COLORS[i], false);
        }
    }
    private void counts(LinearLayout parent, JSONArray counts, String unit) {
        if (counts == null || counts.length() == 0) { ui.text(parent, "暂无有效数据", 16, UiKit.MUTED, false); return; }
        int total = 0; for (int i = 0; i < counts.length(); i++) { total += counts.optJSONObject(i).optInt("count"); }
        for (int i = 0; i < counts.length(); i++) { var item = counts.optJSONObject(i); ui.text(parent, label(item.optString("code")) + "   " + item.optInt("count") + " " + unit, 16, UiKit.INK, false);
            var bar = new com.google.android.material.progressindicator.LinearProgressIndicator(activity); bar.setTrackCornerRadius(ui.dp(4)); bar.setTrackThickness(ui.dp(8)); bar.setMax(Math.max(1, total)); bar.setProgress(item.optInt("count")); parent.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(12))); }
    }
    private void loadPreview() {
        var data = new PreviewLesson(teacher);
        username = teacher ? "示例教师" : "示例学生";
        groups = data.groups(); lessons = data.lessons(); members = data.members();
        snapshot = data.snapshot(); report = data.report();
        groupId = "preview-group"; lessonId = -2; loaded = true; loading = false;
    }
    private void capture() {
        host.capture(lessonId, lesson().optString("name"));
    }
    private void form(String title, String hint, int max, Consumer<String> submit) {
        form(title, "", hint, "发送", max, submit);
    }
    private void form(String title, String fieldLabel, String hint, String actionLabel, int max, Consumer<String> submit) {
        var box = ui.column(); box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        EditText field = ui.field(box, "teaching-input", fieldLabel, hint, false); field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        if (max > 100) { field.setSingleLine(false); field.setMinLines(2); }
        var dialogTitle = new android.text.SpannableString(title);
        dialogTitle.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                0, title.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (preview) {
            if ("当前知识点".equals(title)) { field.setText(lesson().optString("topic")); }
            field.setEnabled(false);
            new MaterialAlertDialogBuilder(activity).setTitle(dialogTitle).setView(box)
                    .setNegativeButton("取消", null)
                    .setPositiveButton(actionLabel, (dialog, which) -> previewActionBlocked()).show();
            return;
        }
        editorField = field;
        editor = new MaterialAlertDialogBuilder(activity).setTitle(dialogTitle).setView(box).setNegativeButton("取消", null)
                .setPositiveButton(actionLabel, null).create();
        editor.show();
        var positive = editor.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        var negative = editor.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
        positive.setOnClickListener(view -> {
            if (List.of("班级名称", "课堂名称", "知识点").contains(fieldLabel)) {
                String error = InputFeedback.name(field.getText().toString(), fieldLabel, max);
                if (error != null) { ui.error(field, error); field.requestFocus(); return; }
            }
            positive.setEnabled(false);
            negative.setEnabled(false);
            field.setEnabled(false);
            submit.accept(field.getText().toString().strip());
        });
    }
    private void previewActionBlocked() {
        host.message(BuildConfig.PREVIEW_ONLY ? "示例预览不会提交课堂操作。" : "请先登录");
    }
    boolean failed(String message) {
        CheckReply answer = pendingReply;
        pendingReply = null;
        if (answer != null && "你已回复本轮检查".equals(message)) {
            acknowledgeReply(answer);
            return true;
        }
        boolean handled = false;
        readConfirmation = null;
        if (editor != null && editor.isShowing() && editorField != null) {
            handled = true;
            ui.error(editorField, message);
            editorField.setEnabled(true);
            editor.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setEnabled(true);
            editor.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setEnabled(true);
        }
        detailsBusy(false);
        if (details != null && details.isShowing()) {
            handled = true;
            detailStatus.setText(activity.getString(R.string.submission_failed, message));
            detailStatus.setTextColor(0xffa12f35);
            detailStatus.setVisibility(android.view.View.VISIBLE);
        }
        // 只在课堂界面尚未加载完成时记录读取失败；登录等页面的请求失败不能触发重绘，否则错误提示会被清空。
        if (loading && !preview && !requestedMode.isBlank()) {
            handled = true;
            loading = false;
            loaded = false;
            loadError = message;
            host.redraw();
        }
        return handled;
    }
    private void confirm(String title, String description, Runnable action) { new MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(description).setNegativeButton("取消", null).setPositiveButton("确认", (d, w) -> action.run()).show(); }
    private static String time(String value) {
        try { return java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.parse(value)); }
        catch (java.time.format.DateTimeParseException error) { return "时间未知"; }
    }
}
