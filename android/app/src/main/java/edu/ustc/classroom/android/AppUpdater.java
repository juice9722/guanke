package edu.ustc.classroom.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class AppUpdater {
    private static final int ALLOW_INSTALL = 72;
    private static final long CHECK_INTERVAL = 60_000;
    private static final long RESUME_DELAY = 1_500;
    private static final long MIN_CHECK_GAP = 5_000;
    private static final String AUTO_CHECK = "auto-check";
    private static final String LAST_OFFERED = "last-offered-version";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private final Activity activity;
    private final AppUpdateClient client;
    private final SharedPreferences settings;
    private final BooleanSupplier canPrompt;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable autoCheck = this::checkWhileVisible;
    private boolean foreground;
    private boolean checking;
    private boolean manualCheck;
    private boolean downloading;
    private long lastAttempt = -MIN_CHECK_GAP;
    private AlertDialog dialog;
    private UpdateRelease pendingOffer;
    private boolean pendingManualOffer;
    private File pendingInstall;

    AppUpdater(Activity activity, String origin, BooleanSupplier canPrompt) {
        this.activity = activity;
        this.canPrompt = canPrompt;
        client = new AppUpdateClient(activity, origin);
        settings = activity.getSharedPreferences("app-updates", Activity.MODE_PRIVATE);
    }

    boolean autoEnabled() { return settings.getBoolean(AUTO_CHECK, true); }

    void toggleAuto(boolean enabled) {
        settings.edit().putBoolean(AUTO_CHECK, enabled).apply();
        if (enabled && foreground) { scheduleCheck(0); }
        else {
            if (!pendingManualOffer) { pendingOffer = null; }
            main.removeCallbacks(autoCheck);
        }
    }

    void resumed() {
        foreground = true;
        focused();
        if (autoEnabled()) { scheduleCheck(RESUME_DELAY); }
    }

    void paused() {
        foreground = false;
        main.removeCallbacks(autoCheck);
    }

    void focused() {
        if (pendingOffer == null || !foreground || downloading || pendingInstall != null
                || (!pendingManualOffer && !autoEnabled()) || !canPrompt.getAsBoolean()
                || (dialog != null && dialog.isShowing())) { return; }
        UpdateRelease release = pendingOffer;
        pendingOffer = null;
        pendingManualOffer = false;
        settings.edit().putInt(LAST_OFFERED, Math.max(release.versionCode(),
                settings.getInt(LAST_OFFERED, 0))).apply();
        offer(release);
    }

    private void scheduleCheck(long delay) {
        main.removeCallbacks(autoCheck);
        main.postDelayed(autoCheck, delay);
    }

    private void checkWhileVisible() {
        if (!foreground || destroyed() || !autoEnabled()) { return; }
        focused();
        check(false);
        scheduleCheck(CHECK_INTERVAL);
    }

    void check(boolean manual) {
        if (!foreground || destroyed()) { return; }
        if (manual) { manualCheck = true; }
        if (checking) { return; }
        long now = SystemClock.elapsedRealtime();
        if (!manual && (!autoEnabled() || downloading || pendingInstall != null
                || now - lastAttempt < MIN_CHECK_GAP)) { return; }
        lastAttempt = now;
        checking = true;
        if (manual) { notice("正在检查更新…"); }
        background(client::latest, release -> {
            checking = false;
            boolean requested = manualCheck;
            manualCheck = false;
            if (!release.newerThan(BuildConfig.VERSION_CODE)) {
                pendingOffer = null;
                pendingManualOffer = false;
                if (requested && foreground) { notice("当前已是最新版本"); }
                return;
            }
            if (requested || (autoEnabled() && release.newerThan(settings.getInt(LAST_OFFERED, 0)))) {
                pendingOffer = release;
                pendingManualOffer |= requested;
                focused();
            }
        }, ignored -> {
            checking = false;
            if (manualCheck && foreground) { notice("暂时无法检查更新，请稍后重试"); }
            manualCheck = false;
        });
    }

    private void offer(UpdateRelease release) {
        dialog = new MaterialAlertDialogBuilder(activity).setTitle("发现新版本 " + release.versionName())
                .setMessage("下载完成后，请在系统界面确认安装。")
                .setNegativeButton("稍后", null)
                .setPositiveButton("下载更新", (ignored, which) -> download(release)).show();
    }

    private void download(UpdateRelease release) {
        if (downloading) { notice("正在下载安装包…"); return; }
        downloading = true;
        notice("正在下载安装包…");
        background(() -> client.download(release), file -> {
            downloading = false;
            pendingInstall = file;
            if (foreground && canPrompt.getAsBoolean()) { prepareInstall(); }
            else if (foreground) { notice("安装包已下载，可在“我的”中继续安装"); }
        }, ignored -> {
            downloading = false;
            if (foreground) { notice("更新下载失败，请稍后重试"); }
        });
    }

    void checkOrInstall() {
        if (pendingInstall != null) { prepareInstall(); }
        else { check(true); }
    }

    private void prepareInstall() {
        if (pendingInstall == null) { return; }
        if (!pendingInstall.isFile()) { pendingInstall = null; check(true); return; }
        if (activity.getPackageManager().canRequestPackageInstalls()) { openInstaller(); return; }
        dialog = new MaterialAlertDialogBuilder(activity).setTitle("允许观课安装更新")
                .setMessage("首次更新需要在系统设置中允许观课安装应用。")
                .setNegativeButton("稍后", null)
                .setPositiveButton("打开设置", (ignored, which) -> openInstallSettings()).show();
    }

    private void openInstallSettings() {
        try {
            Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivityForResult(permission, ALLOW_INSTALL);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            notice("无法打开安装设置，请从观课官网下载安装");
        }
    }

    boolean onActivityResult(int request) {
        if (request != ALLOW_INSTALL) { return false; }
        if (pendingInstall != null && activity.getPackageManager().canRequestPackageInstalls()) { openInstaller(); }
        else { notice("可在允许观课安装应用后继续更新"); }
        return true;
    }

    private void openInstaller() {
        try {
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".files", pendingInstall);
            Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            var handlers = activity.getPackageManager().queryIntentActivities(install,
                    PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
            if (handlers.isEmpty()) { throw new ActivityNotFoundException(); }
            var handler = handlers.get(0).activityInfo;
            install.setClassName(handler.packageName, handler.name);
            activity.startActivity(install);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            notice("无法打开系统安装界面，请从观课官网下载安装");
        }
    }

    private interface Fetch<T> { T load() throws IOException; }

    private <T> void background(Fetch<T> fetch, Consumer<T> success, Consumer<Exception> failure) {
        worker.execute(() -> {
            try {
                T result = fetch.load();
                main.post(() -> { if (!destroyed()) { success.accept(result); } });
            } catch (IOException | SecurityException error) {
                main.post(() -> { if (!destroyed()) { failure.accept(error); } });
            }
        });
    }

    private boolean destroyed() { return activity.isDestroyed() || activity.isFinishing(); }

    private void notice(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    void close() {
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (dialog != null) { dialog.dismiss(); }
    }
}
