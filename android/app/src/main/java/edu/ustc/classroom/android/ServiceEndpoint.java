package edu.ustc.classroom.android;

import java.net.URI;

final class ServiceEndpoint {
    private final boolean debug;
    private final boolean previewOnly;
    private final String origin;

    ServiceEndpoint(boolean debug, boolean previewOnly, String packagedOrigin, String savedOrigin) {
        this.debug = debug;
        this.previewOnly = !debug && previewOnly;
        if (debug) {
            origin = savedOrigin == null ? emptyIfNull(packagedOrigin) : savedOrigin;
        } else if (this.previewOnly) {
            origin = "";
        } else {
            if (packagedOrigin == null || packagedOrigin.isBlank()) {
                throw new IllegalArgumentException("课堂服务尚未开放，请等待正式版本。");
            }
            origin = ServerAddress.normalize(packagedOrigin, false);
        }
    }

    String origin() { return origin; }
    boolean previewOnly() { return previewOnly; }

    String requireAllowedOrigin(String requestedOrigin) {
        if (previewOnly) {
            throw new IllegalArgumentException("当前版本仅提供示例预览，课堂服务尚未开放。");
        }
        String requested = ServerAddress.normalize(requestedOrigin, debug);
        if (!debug && !sameOrigin(origin, requested)) {
            throw new IllegalArgumentException("此版本只连接已配置的课堂服务。");
        }
        return debug ? requested : origin;
    }

    boolean canRestoreSession(String sessionOrigin) {
        if (previewOnly || origin.isBlank() || sessionOrigin == null || sessionOrigin.isBlank()) {
            return false;
        }
        try {
            return sameOrigin(ServerAddress.normalize(origin, debug),
                    ServerAddress.normalize(sessionOrigin, debug));
        } catch (IllegalArgumentException invalidOrigin) {
            return false;
        }
    }

    private static boolean sameOrigin(String first, String second) {
        URI left = URI.create(first);
        URI right = URI.create(second);
        return left.getScheme().equals(right.getScheme())
                && left.getHost().equalsIgnoreCase(right.getHost())
                && effectivePort(left) == effectivePort(right);
    }

    private static int effectivePort(URI origin) {
        return origin.getPort() < 0 ? ("https".equals(origin.getScheme()) ? 443 : 80) : origin.getPort();
    }

    private static String emptyIfNull(String value) { return value == null ? "" : value; }
}
