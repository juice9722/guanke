package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Teaching.Notice;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InteractionInboxDao {
    private static final String SELECT = "SELECT e.event_order,e.classroom_id,e.kind,e.code,c.name FROM teaching_event e "
            + "JOIN teaching_lesson l ON l.classroom_id=e.classroom_id JOIN teaching_group g ON g.id=l.group_id "
            + "JOIN classroom c ON c.id=l.classroom_id WHERE g.archived=false AND ";
    private static final String CLASSROOM_REMINDERS = """
            (l.state='LIVE' AND EXISTS (
              SELECT 1 FROM teaching_member m WHERE m.group_id=g.id AND m.username=? AND m.active=true
                AND m.joined_at<=e.created_at
            ) AND (
              (e.kind='CHECK' AND e.state='OPEN' AND NOT EXISTS (
                SELECT 1 FROM teaching_event a WHERE a.parent_id=e.id AND a.author_name=? AND a.kind='ANSWER'
              ))
              OR (e.kind='LESSON' AND e.code='LIVE' AND e.created_at>=? AND NOT EXISTS (
                SELECT 1 FROM teaching_event n WHERE n.classroom_id=e.classroom_id AND n.kind='LESSON'
                  AND n.event_order>e.event_order
              ))
            ))
            """;
    private final JdbcTemplate sql;
    public InteractionInboxDao(JdbcTemplate sql) { this.sql = sql; }
    public long latestSequence() {
        return sql.queryForObject("SELECT COALESCE(MAX(event_order),0) FROM teaching_event", Long.class);
    }
    public List<Notice> after(String user, long after) {
        return after(user, after, false);
    }
    public List<Notice> after(String user, long after, boolean classroomReminders) {
        String interactions = "(e.kind='REQUEST' AND g.owner_name=? AND e.state='PENDING' AND l.state IN ('LIVE','PAUSED') "
                + "AND EXISTS (SELECT 1 FROM teaching_member m WHERE m.group_id=g.id "
                + "AND m.username=e.author_name AND m.active=true)) OR (e.kind='RESPONSE' AND EXISTS "
                + "(SELECT 1 FROM teaching_event p JOIN teaching_member m ON m.group_id=g.id AND m.username=p.author_name "
                + "AND m.active=true WHERE p.id=e.parent_id AND p.author_name=?))";
        String filters = classroomReminders ? interactions + " OR " + CLASSROOM_REMINDERS : interactions;
        return notices("e.event_order>? AND (" + filters + ")", classroomReminders
                ? new Object[]{after, user, user, user, user, recentStart()} : new Object[]{after, user, user});
    }
    public List<Notice> classroomThrough(String user, long through) {
        return notices("e.event_order<=? AND " + CLASSROOM_REMINDERS, through, user, user, recentStart());
    }
    private static Timestamp recentStart() {
        return Timestamp.from(Instant.now().minusSeconds(600));
    }
    private List<Notice> notices(String filter, Object... args) {
        return sql.query(SELECT + filter + " ORDER BY e.event_order LIMIT 51",
                (r, i) -> new Notice(r.getLong("event_order"), r.getLong("classroom_id"), r.getString("kind"),
                        r.getString("code"), r.getString("name")), args);
    }

    public List<Notice> pendingThrough(String user, long through) {
        return notices("e.event_order<=? AND e.kind='REQUEST' "
                + "AND e.state='PENDING' AND l.state IN ('LIVE','PAUSED') AND g.owner_name=? "
                + "AND EXISTS (SELECT 1 FROM teaching_member m WHERE m.group_id=g.id "
                + "AND m.username=e.author_name AND m.active=true)", through, user);
    }
}
