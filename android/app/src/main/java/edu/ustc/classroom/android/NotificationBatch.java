package edu.ustc.classroom.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Validated inbox page; receipt is separate from successful presentation. */
record NotificationBatch(long after, long cursor, List<Notice> items, boolean hasNext) {
    record Notice(long sequence, long lessonId, String kind, String code, String classroom) {
        Notice {
            if (sequence <= 0 || lessonId <= 0
                    || !("REQUEST".equals(kind) || "RESPONSE".equals(kind)
                        || "LESSON".equals(kind) && "LIVE".equals(code)
                        || "CHECK".equals(kind) && ("UNDERSTANDING".equals(code) || "EXIT".equals(code)))
                    || code == null || code.isBlank() || classroom == null || classroom.isBlank()) {
                throw new IllegalArgumentException("课堂通知内容无效");
            }
        }
        boolean opensClassroom() { return "CHECK".equals(kind) || "LESSON".equals(kind); }
        String title() {
            return switch (kind) {
                case "REQUEST" -> "收到学生请求";
                case "RESPONSE" -> "收到教师回应";
                case "LESSON" -> "老师开始收集反馈";
                case "CHECK" -> "EXIT".equals(code) ? "老师发起了课末回顾" : "老师发起了随堂理解检查";
                default -> throw new IllegalStateException("课堂通知类型无效");
            };
        }
    }

    NotificationBatch {
        if (after < -1 || cursor < 0 || items == null || items.size() > 50
                || after >= 0 && cursor < after) {
            throw new IllegalArgumentException("课堂通知分页无效");
        }
        long previous = after;
        for (Notice item : items) {
            if (item == null || item.sequence() <= previous || item.sequence() > cursor
                    || after == -1 && "RESPONSE".equals(item.kind())) {
                throw new IllegalArgumentException("课堂通知顺序无效");
            }
            previous = item.sequence();
        }
        if ((!items.isEmpty() && cursor != previous) || after >= 0 && items.isEmpty() && cursor != after
                || hasNext && items.size() != 50) {
            throw new IllegalArgumentException("课堂通知游标无效");
        }
        items = Collections.unmodifiableList(new ArrayList<>(items));
    }
}
