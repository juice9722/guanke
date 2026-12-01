package edu.ustc.classroom.android;

import java.util.Locale;

final class VisionSummary {
    private VisionSummary() { }
    static String percentage(Object value) {
        if (!(value instanceof Number number)) { return "无有效数据"; }
        double rate = number.doubleValue();
        if (!Double.isFinite(rate) || rate < 0 || rate > 1) { return "无有效数据"; }
        return String.format(Locale.CHINA, "%.1f%%", rate * 100);
    }
}
