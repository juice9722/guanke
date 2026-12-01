package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.SystemClock;
import androidx.core.app.NotificationCompat;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

/** Synthetic protocol fixtures; these are not real classroom notifications. */
public class NotificationLifecycleTest {
    private JSONObject notice(long sequence, long lessonId) throws JSONException {
        return new JSONObject().put("sequence", sequence).put("lessonId", lessonId)
                .put("kind", "RESPONSE").put("code", "AGAIN")
                .put("classroom", "合成通知验证课堂");
    }

    private JSONObject page(long cursor, JSONArray items) throws JSONException {
        return new JSONObject().put("cursor", cursor).put("items", items).put("hasNext", false);
    }

    private ApiClient client(InboxServer server) {
        return new ApiClient(server.origin(), "notification-fixture", "unused-fixture-secret");
    }

    private void confirmBaseline(ApiClient client) throws Exception {
        var baseline = client.notifications();
        assertEquals(-1L, baseline.after());
        assertEquals(20L, baseline.cursor());
        assertTrue(baseline.items().isEmpty());
        assertTrue(client.completeNotifications(baseline, true));
    }

    @Test public void malformedPageRetriesUntilPresentationIsConfirmed() throws Exception {
        var completeItems = new JSONArray().put(notice(21, 7)).put(notice(22, 7));
        var brokenItem = notice(22, 7);
        brokenItem.remove("classroom");
        try (var server = new InboxServer()) {
            server.enqueue(page(20, new JSONArray()));
            server.enqueue(page(22, new JSONArray().put(notice(21, 7)).put(brokenItem)));
            server.enqueue(page(22, completeItems));
            server.enqueue(page(22, completeItems));
            server.enqueue(page(22, new JSONArray()));
            var client = client(server);
            confirmBaseline(client);
            assertThrows(JSONException.class, client::notifications);

            var unpresented = client.notifications();
            assertEquals(20L, unpresented.after());
            assertEquals(2, unpresented.items().size());
            assertEquals("合成通知验证课堂", unpresented.items().get(0).classroom());
            assertEquals(22L, unpresented.items().get(1).sequence());
            assertNull("A pending page must exclude a competing reader", client.notifications());
            assertEquals(3, server.afterValues().size());
            assertFalse(client.completeNotifications(unpresented, false));

            var presented = client.notifications();
            assertEquals("Not presenting a page must retry its original cursor", 20L, presented.after());
            assertTrue(client.completeNotifications(presented, true));
            assertFalse("The previous page cannot acknowledge the new delivery",
                    client.completeNotifications(unpresented, true));
            var continuation = client.notifications();
            assertEquals(22L, continuation.after());
            assertTrue(continuation.items().isEmpty());
            assertTrue(client.completeNotifications(continuation, true));
            assertEquals(List.of(-1L, 20L, 20L, 20L, 22L), server.afterValues());
            server.assertHealthy();
        }
    }

    @Test public void invalidJsonPageBoundariesRetainTheConfirmedCursor() throws Exception {
        var missingContinuation = page(21, new JSONArray().put(notice(21, 7)));
        missingContinuation.remove("hasNext");
        var oversized = new JSONArray();
        for (long sequence = 21; sequence <= 71; sequence++) { oversized.put(notice(sequence, 7)); }
        var invalidPages = List.of(
                missingContinuation,
                page(21, new JSONArray().put("not-a-notification-object")),
                page(21, new JSONArray().put(notice(21, 0))),
                page(22, new JSONArray().put(notice(21, 7))),
                page(71, oversized));
        try (var server = new InboxServer()) {
            server.enqueue(page(20, new JSONArray()));
            for (var invalid : invalidPages) { server.enqueue(invalid); }
            server.enqueue(page(21, new JSONArray().put(notice(21, 7))));
            server.enqueue(page(21, new JSONArray()));
            var client = client(server);
            confirmBaseline(client);
            for (int i = 0; i < invalidPages.size(); i++) {
                assertThrows(JSONException.class, client::notifications);
            }
            var accepted = client.notifications();
            assertEquals(20L, accepted.after());
            assertEquals(21L, accepted.items().get(0).sequence());
            assertTrue(client.completeNotifications(accepted, true));
            var continuation = client.notifications();
            assertEquals(21L, continuation.after());
            assertTrue(client.completeNotifications(continuation, true));
            var expected = new ArrayList<Long>();
            expected.add(-1L);
            for (int i = 0; i <= invalidPages.size(); i++) { expected.add(20L); }
            expected.add(21L);
            assertEquals(expected, server.afterValues());
            server.assertHealthy();
        }
    }

    private boolean hasNotification(NotificationManager manager, String tag, int id) {
        for (var notice : manager.getActiveNotifications()) {
            if (notice.getId() == id && java.util.Objects.equals(tag, notice.getTag())) { return true; }
        }
        return false;
    }

    private void awaitNotificationState(String description, BooleanSupplier expected) {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (expected.getAsBoolean()) { return; }
            SystemClock.sleep(25);
        }
        assertTrue(description, expected.getAsBoolean());
    }

    @Test public void anOldStateObserverCannotClearItsReplacementOrReceiveQueuedChanges() {
        org.junit.Assume.assumeTrue("State observer fixtures require an isolated Android emulator",
                "ranchu".equals(android.os.Build.HARDWARE) || "goldfish".equals(android.os.Build.HARDWARE));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var oldCalls = new java.util.concurrent.atomic.AtomicInteger();
        var replacementCalls = new java.util.concurrent.atomic.AtomicInteger();
        Runnable oldObserver = oldCalls::incrementAndGet;
        Runnable replacement = replacementCalls::incrementAndGet;
        try {
            instrumentation.runOnMainSync(() -> {
                ClassroomNotifications.observeState(oldObserver);
                ClassroomNotifications.observeState(replacement);
                ClassroomNotifications.removeStateObserver(oldObserver);
                ClassroomNotifications.stop(instrumentation.getTargetContext());
            });
            instrumentation.waitForIdleSync();
            assertEquals("Queued events must not retain the old Activity observer", 0, oldCalls.get());
            assertTrue("Old unregister must not remove the new observer", replacementCalls.get() > 0);
        } finally { ClassroomNotifications.removeStateObserver(replacement); }
    }

    @Test @SdkSuppress(minSdkVersion = 33)
    public void stoppingNotificationsClearsInteractionTagAndChannelOnly() {
        org.junit.Assume.assumeTrue("Permission fixtures require an isolated Android emulator",
                "ranchu".equals(android.os.Build.HARDWARE) || "goldfish".equals(android.os.Build.HARDWARE));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        var automation = instrumentation.getUiAutomation();
        var manager = context.getSystemService(NotificationManager.class);
        String interaction = "classroom-interaction";
        String control = "classroom-notification-test-control";
        boolean interactionExisted = manager.getNotificationChannel(interaction) != null;
        boolean controlExisted = manager.getNotificationChannel(control) != null;
        automation.grantRuntimePermission(context.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
        try {
            ClassroomNotifications.stop(context);
            manager.createNotificationChannel(new NotificationChannel(interaction,
                    "合成互动通知夹具", NotificationManager.IMPORTANCE_DEFAULT));
            manager.createNotificationChannel(new NotificationChannel(control,
                    "合成对照通知夹具", NotificationManager.IMPORTANCE_DEFAULT));
            var tagged = new NotificationCompat.Builder(context, control)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("合成互动 tag 夹具").build();
            var channelOnly = new NotificationCompat.Builder(context, interaction)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("合成互动 channel 夹具").build();
            var unrelated = new NotificationCompat.Builder(context, control)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("合成无关通知夹具").build();
            manager.notify(interaction, 1600, tagged);
            manager.notify(1601, channelOnly);
            manager.notify(1602, unrelated);
            awaitNotificationState("All three synthetic notification fixtures must be posted",
                    () -> hasNotification(manager, interaction, 1600)
                            && hasNotification(manager, null, 1601)
                            && hasNotification(manager, null, 1602));
            ClassroomNotifications.stop(context);
            awaitNotificationState("Stopping must clear interaction notices and retain unrelated notices",
                    () -> !hasNotification(manager, interaction, 1600)
                            && !hasNotification(manager, null, 1601)
                            && hasNotification(manager, null, 1602));
            assertNull(ClassroomNotifications.currentSession());
            assertFalse(ClassroomNotifications.active());
        } finally {
            manager.cancel(interaction, 1600);
            manager.cancel(1601);
            manager.cancel(1602);
            if (!interactionExisted) { manager.deleteNotificationChannel(interaction); }
            if (!controlExisted) { manager.deleteNotificationChannel(control); }
        }
    }

    private static final class InboxServer implements AutoCloseable {
        private final ServerSocket listener;
        private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
        private final ArrayBlockingQueue<String> responses = new ArrayBlockingQueue<>(32);
        private final List<Long> after = Collections.synchronizedList(new ArrayList<>());
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile boolean closed;

        InboxServer() throws IOException {
            listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            listener.setSoTimeout(1000);
            worker.execute(this::serve);
        }

        String origin() { return "http://127.0.0.1:" + listener.getLocalPort(); }
        void enqueue(JSONObject response) { assertTrue(responses.offer(response.toString())); }
        List<Long> afterValues() { synchronized (after) { return new ArrayList<>(after); } }
        void assertHealthy() {
            if (failure.get() != null) { throw new AssertionError("Controlled inbox server failed", failure.get()); }
        }

        private void serve() {
            while (!closed) {
                try (var socket = listener.accept()) {
                    socket.setSoTimeout(5000);
                    var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    String request = input.readLine();
                    if (request == null || request.length() > 1024 || !request.startsWith("GET ")) {
                        throw new IOException("Unexpected notification fixture request");
                    }
                    var uri = URI.create(request.split(" ")[1]);
                    if (!"/api/teaching/notifications".equals(uri.getPath())
                            || uri.getQuery() == null || !uri.getQuery().matches("after=-?[0-9]+")) {
                        throw new IOException("Unexpected notification fixture route");
                    }
                    int headerBytes = 0;
                    String header;
                    while ((header = input.readLine()) != null && !header.isEmpty()) {
                        headerBytes += header.length();
                        if (headerBytes > 16384) { throw new IOException("Fixture request headers exceed the bound"); }
                    }
                    after.add(Long.parseLong(uri.getQuery().substring("after=".length())));
                    String body = responses.poll(5, TimeUnit.SECONDS);
                    if (body == null) { throw new IOException("Missing controlled notification response"); }
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    var output = socket.getOutputStream();
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n"
                            + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    output.write(bytes);
                    output.flush();
                } catch (SocketTimeoutException timeout) {
                    if (!closed) { continue; }
                } catch (Exception error) {
                    if (!closed) { failure.compareAndSet(null, error); }
                    return;
                }
            }
        }

        @Override public void close() throws Exception {
            closed = true;
            listener.close();
            worker.shutdownNow();
            assertTrue("Controlled server worker must terminate", worker.awaitTermination(5, TimeUnit.SECONDS));
            assertHealthy();
        }
    }
}
