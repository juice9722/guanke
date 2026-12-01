package edu.ustc.classroom.android;

import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

public final class ApiClient {
    private final String address;
    private final String username;
    private String password;
    private String authorization;
    private String realName;
    private String role;
    private String token;
    private String expiresAt;
    private boolean passwordChangeRequired;
    boolean passwordChangeRequired() { return passwordChangeRequired; }
    SavedLogin.Session session() { return new SavedLogin.Session(address, username, token, expiresAt); }
    private final NotificationCursor notificationCursor = new NotificationCursor();
    private final String notificationSession = UUID.randomUUID().toString();
    public String realName() { return realName == null ? username : realName; }
    String username() { return username; }
    String role() { return role; }
    String origin() { return address; }
    String notificationSession() { return notificationSession; }
    void rememberNotifications(android.content.SharedPreferences store) {
        String key = address + "|" + username;
        notificationCursor.remember(store.getLong(key, -1), cursor -> store.edit().putLong(key, cursor).apply());
    }
    NotificationBatch notifications() throws IOException, JSONException {
        var read = notificationCursor.beginRead();
        if (read == null) { return null; }
        try {
            String catchUp = read.after() == -1 && "TEACHER".equals(role) ? "&catchUpPending=true" : "";
            String reminders = "STUDENT".equals(role) ? "&classroomReminders=true" : "";
            var result = new JSONObject(json("/teaching/notifications?after=" + read.after() + catchUp + reminders, null));
            var items = result.getJSONArray("items");
            if (items.length() > 50) { throw new JSONException("课堂通知页超过50条"); }
            var notices = new java.util.ArrayList<NotificationBatch.Notice>();
            for (int i = 0; i < items.length(); i++) {
                var item = items.getJSONObject(i);
                notices.add(new NotificationBatch.Notice(item.getLong("sequence"), item.getLong("lessonId"),
                        item.getString("kind"), item.getString("code"), item.getString("classroom")));
            }
            var page = new NotificationBatch(read.after(), result.getLong("cursor"), notices,
                    result.getBoolean("hasNext"));
            return notificationCursor.received(read, page);
        } catch (IllegalArgumentException invalid) {
            throw new JSONException(invalid.getMessage());
        } finally { notificationCursor.failed(read); }
    }
    boolean completeNotifications(NotificationBatch page, boolean presented) {
        return notificationCursor.complete(page, presented);
    }
    void releaseNotifications() { notificationCursor.release(); }
    private volatile HttpURLConnection activeUpload;
    public ApiClient(String address, String username, String password) {
        this.address = new ServiceEndpoint(BuildConfig.DEBUG, BuildConfig.PREVIEW_ONLY,
                BuildConfig.SERVER_URL, null).requireAllowedOrigin(address);
        this.username = username;
        this.password = password;
        authorization = "Basic " + Base64.encodeToString((username + ":" + password)
                .getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }
    public String login() throws IOException, JSONException {
        return login(false);
    }
    public String login(boolean rememberMe) throws IOException, JSONException {
        var credentials = new JSONObject().put("username", username).put("password", password).put("rememberMe", rememberMe);
        var result = new JSONObject(json("/auth/login", credentials.toString()));
        token = result.getString("token");
        expiresAt = result.getString("expiresAt");
        authorization = "Bearer " + token;
        realName = result.optString("realName", username);
        role = result.getString("role");
        passwordChangeRequired = result.optBoolean("passwordChangeRequired");
        // The bearer token authorizes the session; drop the Basic credentials from memory.
        password = null;
        return result.getString("role");
    }
    static ApiClient restore(SavedLogin.Session session) throws IOException, JSONException {
        var client = new ApiClient(session.origin(), session.username(), "");
        client.token = session.token();
        client.expiresAt = session.expiresAt();
        client.authorization = "Bearer " + client.token;
        client.password = null;
        var me = new JSONObject(client.json("/me", null));
        if (!session.username().equals(me.getString("username"))) { throw new IOException("保存的登录身份不一致"); }
        client.realName = me.optString("realName", session.username());
        client.role = me.getString("role");
        client.passwordChangeRequired = me.optBoolean("passwordChangeRequired");
        return client;
    }
    public String register(String name, String invitation) throws IOException, JSONException {
        var input = new JSONObject().put("username", username).put("realName", name).put("password", password);
        if (invitation != null) { input.put("invitation", invitation); }
        return new JSONObject(json(invitation == null ? "/auth/register" : "/auth/register-teacher", input.toString())).getString("username");
    }
    public String register() throws IOException, JSONException {
        return new JSONObject(json("/auth/register", new JSONObject().put("realName", username)
                .put("password", password).toString())).getString("username");
    }
    public String registerTeacher(String invitation) throws IOException, JSONException {
        return new JSONObject(json("/auth/register-teacher", new JSONObject().put("realName", username)
                .put("password", password).put("invitation", invitation).toString())).getString("username");
    }
    public void validateTeacherInvitation(String invitation) throws IOException, JSONException {
        json("/auth/validate-teacher-invitation", new JSONObject().put("invitation", invitation).toString());
    }
    private HttpURLConnection connection(String path, String method) throws IOException {
        var opened = new URL(address + "/api" + path).openConnection();
        if (!(opened instanceof HttpURLConnection connection)) {
            throw new IOException("服务地址必须使用HTTP或HTTPS");
        }
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(method);
        if (!path.equals("/auth/login") && !path.equals("/auth/register")
                && !path.equals("/auth/register-teacher")
                && !path.equals("/auth/validate-teacher-invitation")
                && !path.equals("/auth/username-availability") && !path.startsWith("/auth/closure-status/")) {
            connection.setRequestProperty("Authorization", authorization);
        }
        return connection;
    }
    public String json(String path, String body) throws IOException {
        var connection = connection(path, body == null ? "GET" : "POST");
        try {
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (var output = connection.getOutputStream()) {
                    output.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            return response(connection);
        } finally {
            connection.disconnect();
        }
    }
    public interface UploadListener { void onProgress(long written, long total); }
    public String upload(long classroomId, InputStream input, String key, long total,
                         UploadListener listener) throws IOException {
        String boundary = "classroom-" + UUID.randomUUID();
        var connection = connection("/classrooms/" + classroomId + "/tasks", "POST");
        connection.setDoOutput(true);
        connection.setChunkedStreamingMode(65536);
        connection.setRequestProperty("Idempotency-Key", key);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        activeUpload = connection;
        try {
            try (input; var output = connection.getOutputStream()) {
                output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                        + "filename=\"classroom-media\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                byte[] buffer = new byte[65536];
                long written = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    written += read;
                    if (written > 100L * 1024 * 1024) {
                        throw new IOException("文件超过100MB");
                    }
                    output.write(buffer, 0, read);
                    if (listener != null) { listener.onProgress(written, total); }
                }
                output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            return response(connection);
        } finally {
            activeUpload = null;
            connection.disconnect();
        }
    }
    public void cancelUpload() {
        var connection = activeUpload;
        if (connection != null) { connection.disconnect(); }
    }
    private String response(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        try (var input = status < 400 ? connection.getInputStream() : connection.getErrorStream()) {
            var output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int size;
            while (input != null && (size = input.read(buffer)) != -1) {
                if (output.size() + size > 2 * 1024 * 1024) {
                    throw new IOException("响应超过客户端限制");
                }
                output.write(buffer, 0, size);
            }
            String body = output.toString(StandardCharsets.UTF_8.name());
            if (status < 200 || status >= 300) {
                String detail = "";
                try { detail = new JSONObject(body).optString("message", ""); }
                catch (JSONException invalid) { /* A gateway response is not an application message. */ }
                throw new HttpFailure(status, ClientFailure.httpMessage(status, detail));
            }
            return body;
        }
    }
    static final class HttpFailure extends IOException {
        final int status;
        HttpFailure(int status, String message) { super(message); this.status = status; }
    }
}
