package edu.ustc.classroom.android;

/** One receiver owns a page until it presents it or releases it for retry. */
final class NotificationCursor {
    record Read(long after) { }
    private long confirmed = -1;
    private Read reading;
    private NotificationBatch pending;
    private java.util.function.LongConsumer save;

    synchronized void remember(long cursor, java.util.function.LongConsumer save) {
        if (this.save != null) { return; }
        if (confirmed == -1 && reading == null && pending == null) { confirmed = Math.max(-1, cursor); }
        this.save = save;
    }

    synchronized Read beginRead() {
        if (reading != null || pending != null) { return null; }
        reading = new Read(confirmed);
        return reading;
    }
    synchronized NotificationBatch received(Read read, NotificationBatch page) {
        if (reading != read) { return null; }
        if (page.after() != read.after()) { throw new IllegalArgumentException("通知读取上下文无效"); }
        reading = null;
        pending = page;
        return page;
    }
    synchronized void failed(Read read) {
        if (reading == read) { reading = null; }
    }
    synchronized boolean complete(NotificationBatch page, boolean presented) {
        if (pending != page) { return false; }
        if (presented && confirmed != page.cursor()) {
            confirmed = page.cursor();
            if (save != null) { save.accept(confirmed); }
        }
        pending = null;
        return presented;
    }
    synchronized void release() {
        reading = null;
        pending = null;
    }
}
