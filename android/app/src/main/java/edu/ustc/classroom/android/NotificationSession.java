package edu.ustc.classroom.android;

/** A restart owns a new generation even when it reuses the same login client. */
final class NotificationSession<T> {
    record Binding<T>(T client, long generation) { }
    private long generation;
    private Binding<T> requested;

    synchronized Binding<T> start(T client) {
        if (client == null) { throw new IllegalArgumentException("课堂通知会话为空"); }
        requested = new Binding<>(client, ++generation);
        return requested;
    }
    synchronized Binding<T> current() { return requested; }
    synchronized boolean isCurrent(Binding<T> binding) { return binding != null && requested == binding; }
    synchronized boolean acceptsCommand(long generation) {
        return requested != null && requested.generation() == generation;
    }
    synchronized boolean retire(Binding<T> binding) {
        if (!isCurrent(binding)) { return false; }
        requested = null;
        return true;
    }
    synchronized Binding<T> stop() {
        var stopped = requested;
        requested = null;
        return stopped;
    }
}
