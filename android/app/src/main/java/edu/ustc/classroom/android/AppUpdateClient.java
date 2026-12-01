package edu.ustc.classroom.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONException;
import org.json.JSONObject;

final class AppUpdateClient {
    private static final int MAX_MANIFEST_BYTES = 8 * 1024;
    private static final String DIGITS = "0123456789abcdef";
    private final Context context;
    private final String origin;

    AppUpdateClient(Context context, String origin) {
        this.context = context.getApplicationContext();
        this.origin = ServerAddress.normalize(origin, false);
    }

    UpdateRelease latest() throws IOException {
        try (var output = new ByteArrayOutputStream()) {
            receive(UpdateRelease.MANIFEST, output, MAX_MANIFEST_BYTES, -1, 20_000, null);
            var data = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            return UpdateRelease.validate(data.get("versionCode"), data.get("versionName"),
                    data.get("sizeBytes"), data.get("sha256"));
        } catch (JSONException invalid) {
            throw new IOException("版本信息不正确", invalid);
        }
    }

    File download(UpdateRelease release) throws IOException {
        File directory = new File(context.getCacheDir(), "updates");
        Files.createDirectories(directory.toPath());
        File staging = File.createTempFile("staged-", ".apk", directory);
        try {
            MessageDigest digest = sha256();
            try (var output = Files.newOutputStream(staging.toPath())) {
                receive(release.apkPath(), output, release.sizeBytes(), release.sizeBytes(), 180_000, digest);
            }
            if (!release.sha256().equals(hex(digest.digest()))) { throw new IOException("安装包校验未通过"); }
            verifyPackage(staging, release);
            return Files.move(staging.toPath(), new File(directory, "guanke-update.apk").toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE).toFile();
        } finally {
            Files.deleteIfExists(staging.toPath());
        }
    }

    private void receive(String path, OutputStream output, long limit, long expected, int timeout,
                         MessageDigest digest) throws IOException {
        var connection = (HttpsURLConnection) new URL(origin + path).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept-Encoding", "identity");
        long deadline = SystemClock.elapsedRealtime() + timeout;
        try {
            if (connection.getResponseCode() != 200) { throw new IOException("更新服务暂不可用"); }
            long length = connection.getHeaderFieldLong("Content-Length", -1);
            if (length > limit || (expected >= 0 && length >= 0 && length != expected)) {
                throw new IOException("更新文件大小不正确");
            }
            try (InputStream input = connection.getInputStream()) {
                var buffer = new byte[16 * 1024];
                long total = 0;
                int lengthRead;
                while ((lengthRead = input.read(buffer)) != -1) {
                    total += lengthRead;
                    if (total > limit) { throw new IOException("更新文件大小不正确"); }
                    if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() > deadline) {
                        throw new IOException("下载超时，请重试");
                    }
                    output.write(buffer, 0, lengthRead);
                    if (digest != null) { digest.update(buffer, 0, lengthRead); }
                }
                if (expected >= 0 && total != expected) { throw new IOException("安装包下载不完整"); }
            }
        } finally {
            connection.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private void verifyPackage(File apk, UpdateRelease release) throws IOException {
        PackageManager packages = context.getPackageManager();
        int signing = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo archive = packages.getPackageArchiveInfo(apk.getAbsolutePath(), signing);
        if (archive == null || !context.getPackageName().equals(archive.packageName)
                || !release.versionName().equals(archive.versionName)
                || versionCode(archive) != release.versionCode() || !release.newerThan(BuildConfig.VERSION_CODE)) {
            throw new IOException("安装包版本不正确");
        }
        try {
            Signature[] installed = signers(packages.getPackageInfo(context.getPackageName(), signing));
            Signature[] incoming = signers(archive);
            if (installed.length == 0 || !new HashSet<>(Arrays.asList(installed)).equals(new HashSet<>(Arrays.asList(incoming)))) {
                throw new IOException("安装包签名不正确");
            }
        } catch (PackageManager.NameNotFoundException unavailable) {
            throw new IOException("无法核对安装包签名", unavailable);
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) {
            return info.signingInfo == null ? new Signature[0] : info.signingInfo.getApkContentsSigners();
        }
        return info.signatures == null ? new Signature[0] : info.signatures;
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    private static String hex(byte[] value) {
        var result = new StringBuilder(value.length * 2);
        for (byte item : value) { result.append(DIGITS.charAt((item & 0xff) >>> 4)).append(DIGITS.charAt(item & 15)); }
        return result.toString();
    }
}
