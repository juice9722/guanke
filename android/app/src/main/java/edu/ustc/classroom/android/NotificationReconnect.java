package edu.ustc.classroom.android;

/** One request at a time; capped frequency while offline, without imposing another session cutoff. */
final class NotificationReconnect {
    private int failures;
    private long nextAttempt;
    boolean ready(long now) { return now >= nextAttempt; }
    void failed(long now) {
        failures = Math.min(5, failures + 1);
        nextAttempt = now + Math.min(60_000L, 5000L << Math.min(4, failures - 1));
    }
    boolean recovered() {
        boolean changed = failures != 0;
        failures = 0;
        nextAttempt = 0;
        return changed;
    }
}
