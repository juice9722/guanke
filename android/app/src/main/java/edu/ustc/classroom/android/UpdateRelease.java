package edu.ustc.classroom.android;

import java.io.IOException;

record UpdateRelease(int versionCode, String versionName, long sizeBytes, String sha256) {
    static final String MANIFEST = "/downloads/guanke-update.json";
    static final long MAX_APK_BYTES = 64L * 1024 * 1024;

    static UpdateRelease validate(Object code, Object name, Object size, Object digest) throws IOException {
        long number = integer(code);
        long bytes = integer(size);
        if (number <= 0 || number > Integer.MAX_VALUE || bytes <= 0 || bytes > MAX_APK_BYTES
                || !(name instanceof String version) || !version.matches("[0-9]+(?:\\.[0-9]+){1,3}")
                || version.length() > 30 || !(digest instanceof String hash) || !hash.matches("[0-9a-f]{64}")) {
            throw new IOException("版本信息不正确");
        }
        return new UpdateRelease((int) number, version, bytes, hash);
    }

    private static long integer(Object value) {
        return value instanceof Integer || value instanceof Long ? ((Number) value).longValue() : -1;
    }

    String apkPath() { return "/downloads/guanke-" + versionCode + ".apk"; }

    boolean newerThan(int installed) { return versionCode > installed; }
}
