package edu.ustc.classroom.android;

import java.nio.charset.StandardCharsets;

/** Local guards describe a field; the server still decides whether a request is valid. */
final class InputFeedback {
    private InputFeedback() { }
    static String loginPassword(String value) {
        if (value.length() < 8) { return "密码应不少于8个字符"; }
        if (value.length() > 64 || value.getBytes(StandardCharsets.UTF_8).length > 72) {
            return "密码过长，请减少字符后重试";
        }
        return null;
    }
    static String name(String value, String label, int max) {
        String clean = value.strip();
        if (clean.isEmpty()) { return label + "应不少于1个字"; }
        if (clean.length() > max) { return label + "应不多于" + max + "个字"; }
        return null;
    }
}
