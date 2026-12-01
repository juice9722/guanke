package edu.ustc.classroom.android;

import static edu.ustc.classroom.android.TeachingScreen.object;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic observations for offline navigation; never passed to an API client. */
final class PreviewLesson {
    private final boolean teacher;
    private final Instant minute = Instant.now().truncatedTo(ChronoUnit.MINUTES);
    private final JSONObject lesson = object("id", -2, "name", "课堂 · 接口与实现",
            "state", "LIVE", "topic", "DAO 与业务逻辑的边界");
    private final JSONObject check;
    private final JSONObject response;

    PreviewLesson(boolean teacher) {
        this.teacher = teacher;
        check = event("check", "示例教师", "CHECK", "UNDERSTANDING", "OPEN",
                "现在能区分 DAO 和业务逻辑了吗？", null, 2);
        response = event("response", "示例教师", "RESPONSE", "AGAIN", "RECORDED",
                "", "request", 0);
    }

    JSONArray groups() {
        return rows(object("id", "preview-group", "name", "26秋软件工程实践（示例教师）",
                "joinCode", "DEMOONLY0001", "joiningOpen", true));
    }

    JSONArray lessons() { return rows(lesson); }

    JSONArray members() {
        return rows(object("username", "示例学生"), object("username", "示例同学B"),
                object("username", "示例同学C"));
    }

    JSONObject snapshot() {
        var events = rows(response,
                event("answer", "示例学生", "ANSWER", "PARTIAL", "RECORDED",
                        "接口的职责理解了，实现部分还想听一个例子。", "check", 1), check,
                event("request", "示例学生", "REQUEST", "REPEAT", "RESPONDED",
                        "请再讲一次接口和实现的关系。", null, 2),
                event("feeling", "示例学生", "FEELING", "CONFUSED", "RECORDED", "", null, 3));
        if (teacher) {
            events.put(event("feeling-b", "示例同学B", "FEELING", "ENGAGED", "RECORDED", "", null, 3));
            events.put(event("feeling-c", "示例同学C", "FEELING", "BORED", "RECORDED", "", null, 3));
        }
        return object("lesson", lesson, "events", events, "openChecks", rows(check),
                "pendingRequests", rows(), "pendingTotal", 0, "responses", object("request", response));
    }

    JSONObject report() {
        var feelings = rows(count("ENGAGED", 1), count("CONFUSED", 1), count("BORED", 1));
        var trend = new JSONArray();
        for (String code : new String[]{"ENGAGED", "CONFUSED", "BORED"}) {
            trend.put(object("minute", minute.minusSeconds(180).toString(), "code", code, "count", 1));
        }
        return object("members", 3, "feelings", feelings, "requests", rows(count("RESPONDED", 1)),
                "trend", trend, "checks", rows(object("check", check, "participants", 1,
                        "answers", rows(count("PARTIAL", 1)))), "actions", rows(response),
                "semantics", "合成示例：3名成员、3条感受、1个已回应请求、1人回答。仅用于界面演示，不是实际课堂或AI结果。");
    }

    private JSONObject event(String id, String author, String kind, String code, String state,
                             String note, String parent, int minutesAgo) {
        return object("id", id, "author", author, "kind", kind, "code", code, "state", state,
                "note", note, "parentId", parent == null ? JSONObject.NULL : parent,
                "createdAt", minute.minusSeconds(minutesAgo * 60L).toString());
    }

    private static JSONObject count(String code, int count) { return object("code", code, "count", count); }
    private static JSONArray rows(JSONObject... values) {
        var rows = new JSONArray();
        for (var value : values) { rows.put(value); }
        return rows;
    }
}
