package edu.ustc.classroom.service;

import java.util.List;
import edu.ustc.classroom.dao.InteractionInboxDao;
import edu.ustc.classroom.domain.Teaching.Notice;
import org.springframework.stereotype.Service;

/** A bounded, account-scoped inbox; membership is checked again on every read. */
@Service
public class InteractionInbox {
    private final InteractionInboxDao dao;
    public InteractionInbox(InteractionInboxDao dao) { this.dao = dao; }
    public record Inbox(long cursor, List<Notice> items, boolean hasNext) { }
    public Inbox read(String user, long after) {
        return read(user, after, false);
    }
    public Inbox read(String user, long after, boolean catchUpPending) {
        return read(user, after, catchUpPending, false);
    }
    public Inbox read(String user, long after, boolean catchUpPending, boolean classroomReminders) {
        if (after < -1) { throw new BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "通知游标无效"); }
        if (after == -1) {
            long latest = dao.latestSequence();
            var rows = catchUpPending ? dao.pendingThrough(user, latest)
                    : classroomReminders ? dao.classroomThrough(user, latest) : List.<Notice>of();
            var items = rows.stream().limit(50).toList();
            return new Inbox(items.isEmpty() ? latest : items.getLast().sequence(), items, rows.size() > 50);
        }
        var rows = dao.after(user, after, classroomReminders);
        var items = rows.stream().limit(50).toList();
        return new Inbox(items.isEmpty() ? after : items.getLast().sequence(), items, rows.size() > 50);
    }
}
