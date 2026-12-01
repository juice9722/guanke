package edu.ustc.classroom.android;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A user-enabled connection; Android still controls background service lifetime. */
public final class ClassroomNotifications extends Service {
    private static final NotificationSession<ApiClient> sessions = new NotificationSession<>();
    interface ForegroundReceiver {
        void receive(ApiClient current, NotificationBatch page, Consumer<Boolean> complete);
    }
    static volatile ForegroundReceiver foregroundAlert;
    private static final Object SESSION_LOCK = new Object();
    private static final android.os.Handler stateHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable stateObserver;
    private static final String INTERACTION_TAG = "classroom-interaction";
    private static ClassroomNotifications running;
    private static ApiClient stoppedClient;
    private static String stoppedReason = "";
    private volatile boolean destroyed;
    private boolean foregroundStarted;
    private NotificationSession.Binding<ApiClient> owner;
    private final java.util.concurrent.ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final NotificationReconnect reconnect = new NotificationReconnect();
    private androidx.core.app.NotificationCompat.Builder connectionNotice;
    static void start(android.content.Context context, ApiClient client) {
        synchronized (SESSION_LOCK) {
            stoppedClient = null;
            stoppedReason = "";
            var previous = sessions.current();
            if (active() && previous.client() == client) { return; }
            if (previous != null) { previous.client().releaseNotifications(); }
            clearInteractions(context);
            var requested = sessions.start(client);
            try { context.startForegroundService(startIntent(context, requested)); }
            catch (RuntimeException unavailable) {
                if (sessions.retire(requested)) { client.releaseNotifications(); }
                throw unavailable;
            } finally { notifyStateChanged(); }
        }
    }
    static void stop(android.content.Context context) {
        synchronized (SESSION_LOCK) {
            stoppedClient = null;
            stoppedReason = "";
            var stopped = sessions.stop();
            if (stopped != null) { stopped.client().releaseNotifications(); }
            try {
                clearInteractions(context);
                context.stopService(new Intent(context, ClassroomNotifications.class));
            } finally { notifyStateChanged(); }
        }
    }
    static boolean active() {
        synchronized (SESSION_LOCK) {
            return running != null && !running.destroyed && running.foregroundStarted && sessions.isCurrent(running.owner);
        }
    }
    static boolean active(ApiClient client) {
        synchronized (SESSION_LOCK) {
            return client != null && active() && running.owner.client() == client;
        }
    }
    static String stoppedReason(ApiClient client) {
        synchronized (SESSION_LOCK) { return client != null && client == stoppedClient ? stoppedReason : ""; }
    }
    private void stopWithReason(String reason) {
        synchronized (SESSION_LOCK) {
            if (!ownsSession()) { return; }
            stoppedClient = owner.client();
            stoppedReason = reason;
        }
        stopSelf();
    }
    static void observeState(Runnable observer) {
        synchronized (SESSION_LOCK) { stateObserver = java.util.Objects.requireNonNull(observer); }
        notifyStateChanged();
    }
    static void removeStateObserver(Runnable observer) {
        synchronized (SESSION_LOCK) { if (stateObserver == observer) { stateObserver = null; } }
    }
    private static void notifyStateChanged() {
        Runnable observer;
        synchronized (SESSION_LOCK) { observer = stateObserver; }
        if (observer == null) { return; }
        // Invalidate on the main loop: callers may still own an outer SESSION_LOCK.
        stateHandler.post(() -> {
            synchronized (SESSION_LOCK) { if (stateObserver != observer) { return; } }
            observer.run();
        });
    }
    static ApiClient currentSession() {
        var requested = sessions.current();
        return requested == null ? null : requested.client();
    }
    private static Intent startIntent(android.content.Context context, NotificationSession.Binding<ApiClient> requested) {
        return new Intent(context, ClassroomNotifications.class).putExtra("notificationGeneration", requested.generation());
    }
    private boolean ownsSession() { return running == this && !destroyed && sessions.isCurrent(owner); }
    static String noticeText(String code) {
        String label = TeachingScreen.label(code);
        return label.equals(code) ? "未知课堂消息（" + code + "）" : label;
    }
    private static void clearInteractions(android.content.Context context) {
        var manager = context.getSystemService(NotificationManager.class);
        for (var notification : manager.getActiveNotifications()) {
            if (INTERACTION_TAG.equals(notification.getTag())
                    || INTERACTION_TAG.equals(notification.getNotification().getChannelId())) {
                manager.cancel(notification.getTag(), notification.getId());
            }
        }
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        synchronized (SESSION_LOCK) { owner = sessions.current(); running = this; }
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("classroom-session", "课堂通知连接", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel("classroom-interaction", "课堂消息", NotificationManager.IMPORTANCE_HIGH));
        long generation = owner == null ? -1 : owner.generation();
        var stopIntent = new Intent(this, ClassroomNotifications.class).setAction("stop")
                .setData(android.net.Uri.parse("guanke-notification-stop://session/" + generation))
                .putExtra("notificationGeneration", generation);
        var stop = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE);
        connectionNotice = new androidx.core.app.NotificationCompat.Builder(this, "classroom-session")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("课堂通知已开启")
                .setContentText(owner != null && "TEACHER".equals(owner.client().role())
                        ? "接收学生请求" : "接收教师回应")
                .setOngoing(true).addAction(0, "停止", stop);
        startForeground(10, connectionNotice.build());
        synchronized (SESSION_LOCK) { foregroundStarted = true; }
        notifyStateChanged();
        worker.scheduleWithFixedDelay(this::poll, 0, 5, TimeUnit.SECONDS);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        synchronized (SESSION_LOCK) {
            var requested = sessions.current();
            if (intent == null || requested == null) { stopSelf(); }
            else if ("stop".equals(intent.getAction())) {
                if (sessions.acceptsCommand(intent.getLongExtra("notificationGeneration", -1))) {
                    stop(this);
                    stopSelf();
                }
            }
            else if (intent.getLongExtra("notificationGeneration", -1) == requested.generation()
                    && !sessions.isCurrent(owner)) {
                // A stop/start may reach an old instance; its replacement is started after destruction.
                stopSelf();
            }
        }
        return START_NOT_STICKY;
    }
    private void poll() {
        if (!reconnect.ready(android.os.SystemClock.elapsedRealtime())) { return; }
        ApiClient current;
        synchronized (SESSION_LOCK) {
            if (!ownsSession()) { stopSelf(); return; }
            current = owner.client();
        }
        NotificationBatch page = null;
        boolean handedOff = false;
        boolean presented = false;
        try {
            page = current.notifications();
            if (page == null) { return; }
            synchronized (SESSION_LOCK) {
                if (!ownsSession()) { return; }
            }
            var listener = foregroundAlert;
            if (listener != null) {
                NotificationBatch deliveredPage = page;
                listener.receive(current, page, accepted -> {
                    synchronized (SESSION_LOCK) {
                        current.completeNotifications(deliveredPage,
                                accepted && ownsSession());
                    }
                });
                handedOff = true;
                recovered();
                return;
            }
            synchronized (SESSION_LOCK) {
                if (!ownsSession()) { return; }
                var manager = getSystemService(NotificationManager.class);
                var channel = manager.getNotificationChannel(INTERACTION_TAG);
                if (!page.items().isEmpty() && (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
                        || channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)) {
                    recovered();
                    return;
                }
                for (var item : page.items()) {
                    var intent = new Intent(this, MainActivity.class)
                            .setData(android.net.Uri.parse("guanke-notification://" + current.notificationSession() + "/" + item.sequence()))
                            .putExtra("interactionLesson", item.lessonId())
                            .putExtra("openClassroom", item.opensClassroom())
                            .putExtra("interactionSession", current.notificationSession())
                            .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    var open = PendingIntent.getActivity(this, (int) item.sequence(), intent,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    var notification = new androidx.core.app.NotificationCompat.Builder(this, INTERACTION_TAG)
                            .setSmallIcon(R.drawable.ic_notification).setContentTitle(item.title())
                            .setContentText(item.opensClassroom() ? item.classroom()
                                    : item.classroom() + " · " + noticeText(item.code()))
                            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
                            .setContentIntent(open).setAutoCancel(true).build();
                    manager.notify(INTERACTION_TAG, (int) (item.sequence() % 1000) + 100, notification);
                }
                presented = current.completeNotifications(page, true);
            }
            recovered();
        } catch (java.io.IOException | org.json.JSONException | SecurityException error) {
            if (error instanceof ApiClient.HttpFailure response && (response.status == 401 || response.status == 403)) {
                stopWithReason("登录已失效，请重新登录后开启通知。");
            }
            else {
                reconnect.failed(android.os.SystemClock.elapsedRealtime());
                connectionNotice.setContentTitle("正在重连课堂通知").setContentText("网络连接中断，恢复后会继续接收消息");
                getSystemService(NotificationManager.class).notify(10, connectionNotice.build());
            }
        } finally {
            if (page != null && !handedOff && !presented) { current.completeNotifications(page, false); }
        }
    }
    private void recovered() {
        if (reconnect.recovered()) {
            connectionNotice.setContentTitle("课堂通知已开启").setContentText(owner != null && "TEACHER".equals(owner.client().role())
                    ? "接收学生请求" : "接收教师回应");
            getSystemService(NotificationManager.class).notify(10, connectionNotice.build());
        }
    }
    @Override public void onTimeout(int startId, int foregroundServiceType) {
        stopWithReason("系统已暂停后台通知，可回到观课重新开启。");
    }
    @Override public void onDestroy() {
        destroyed = true;
        NotificationSession.Binding<ApiClient> restart;
        synchronized (SESSION_LOCK) {
            if (running == this) { running = null; }
            if (sessions.retire(owner)) {
                owner.client().releaseNotifications();
                clearInteractions(this);
            } else if (owner != null && (sessions.current() == null || sessions.current().client() != owner.client())) {
                owner.client().releaseNotifications();
            }
            restart = running == null ? sessions.current() : null;
        }
        worker.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
        synchronized (SESSION_LOCK) {
            if (restart != null && sessions.isCurrent(restart) && running == null) {
                try { startForegroundService(startIntent(this, restart)); }
                catch (RuntimeException unavailable) {
                    if (sessions.retire(restart)) { restart.client().releaseNotifications(); }
                }
            }
        }
        notifyStateChanged();
    }
}
