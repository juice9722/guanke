package edu.ustc.classroom.android;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.ConnectException;
import java.util.Locale;
import javax.net.ssl.SSLException;

/** Translate transport failures without exposing certificate or socket diagnostics in pages. */
final class ClientFailure {
    private ClientFailure() { }

    static String message(Exception error) {
        if (error instanceof ApiClient.HttpFailure response) { return httpMessage(response.status, response.getMessage()); }
        String detail = error.getMessage() == null ? "" : error.getMessage();
        String normalized = detail.toLowerCase(Locale.ROOT);
        if (error instanceof SSLException || normalized.contains("hostname")
                || normalized.contains("certificate")) {
            return "服务器身份校验失败，请联系维护者检查服务地址和证书。";
        }
        if (error instanceof SocketTimeoutException || normalized.contains("timeout")
                || normalized.contains("timed out")) {
            return "连接超时，请检查网络后重试。";
        }
        if (error instanceof UnknownHostException) { return "暂时无法连接服务器，请检查网络后重试。"; }
        if (error instanceof ConnectException) { return "课堂服务暂时无法连接，请稍后重试。"; }
        if (detail.isBlank()) { return "请求失败，请稍后重试。"; }
        return detail.length() > 200 ? detail.substring(0, 200) + "…" : detail;
    }
    static String httpMessage(int status, String detail) {
        if (status == 401) { return "账号或密码不正确，请再试一次。"; }
        if (status == 429) { return "操作有些频繁，请稍后再试。"; }
        if (status >= 500) { return "服务暂时忙，请稍后再试。"; }
        if (detail == null || detail.isBlank() || detail.strip().startsWith("{")) {
            return status == 403 ? "当前账号暂不能进行此操作。" : "操作未完成，请检查输入后重试。";
        }
        if (detail.contains("UTF-8") || detail.contains("字节")) { return "密码长度不符合要求，请重新输入。"; }
        return detail.length() > 160 ? detail.substring(0, 160) + "…" : detail;
    }
}
