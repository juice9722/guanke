package edu.ustc.classroom.android;

import java.net.URI;

public final class ServerAddress {
    private ServerAddress() { }
    public static String normalize(String address, boolean debug) {
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("请填写服务地址");
        }
        URI uri = URI.create(address.trim());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !("https".equals(uri.getScheme())
                || debug && "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("请输入有效的HTTPS服务地址；调试版本允许局域网HTTP");
        }
        if (!uri.getRawPath().isEmpty() && !"/".equals(uri.getRawPath())) {
            throw new IllegalArgumentException("服务地址只需填写域名和端口，请删除后面的路径，例如 /api");
        }
        if (uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")) {
            throw new IllegalArgumentException("服务地址的端口应为1至65535，或不填写端口");
        }
        String origin = address.trim();
        return origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }
}
