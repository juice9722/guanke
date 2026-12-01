package edu.ustc.classroom.android;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** A contact draft is a request for human assistance, never proof of account ownership. */
final class AdministratorContact {
    private final String email;

    AdministratorContact(String value) {
        email = value == null ? "" : value.strip();
        if (!email.isEmpty() && (email.length() > 254
                || !email.matches("[A-Za-z0-9._+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+"))) {
            throw new IllegalArgumentException("管理员联系邮箱格式不正确");
        }
    }

    boolean available() { return !email.isEmpty(); }
    String email() { return email; }

    String draftUri(String username) {
        if (!available()) { throw new IllegalStateException("管理员联系邮箱尚未配置"); }
        String account = username == null ? "" : username.strip();
        return "mailto:" + email + "?subject=" + encode("观课：密码重置申请")
                + "&body=" + encode("用户名：" + account + "\n\n请协助核对身份并重置密码。");
    }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException impossibleUtf8) {
            throw new IllegalStateException("UTF-8 unavailable", impossibleUtf8);
        }
    }
}
