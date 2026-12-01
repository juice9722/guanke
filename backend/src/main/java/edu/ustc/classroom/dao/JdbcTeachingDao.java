package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.domain.Teaching.EventView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTeachingDao implements TeachingDao {
    private final JdbcTemplate sql;
    private final ErasedCounts erased;
    private static final String GROUP = "SELECT g.*, (SELECT COUNT(*) FROM teaching_member m "
            + "WHERE m.group_id=g.id AND m.active=true) members FROM teaching_group g ";
    private static final String LESSON = "SELECT l.*, c.name FROM teaching_lesson l "
            + "JOIN classroom c ON c.id=l.classroom_id ";
    public JdbcTeachingDao(JdbcTemplate sql, ErasedCounts erased) {
        this.sql = sql;
        this.erased = erased;
    }
    private Teaching.Group mapGroup(ResultSet row, int index) throws SQLException {
        return new Teaching.Group(row.getString("id"), row.getString("name"), row.getString("owner_name"),
                row.getString("join_code"), row.getBoolean("joining_open"), row.getInt("members"),
                row.getTimestamp("created_at").toInstant());
    }
    private Teaching.Lesson mapLesson(ResultSet row, int index) throws SQLException {
        return new Teaching.Lesson(row.getLong("classroom_id"), row.getString("group_id"), row.getString("name"),
                row.getString("state"), row.getString("topic"), instant(row, "started_at"), instant(row, "ended_at"));
    }
    private Instant instant(ResultSet row, String field) throws SQLException {
        var value = row.getTimestamp(field);
        return value == null ? null : value.toInstant();
    }
    private Teaching.Event mapEvent(ResultSet row, int index) throws SQLException {
        return new Teaching.Event(row.getString("id"), row.getLong("classroom_id"), row.getString("author_name"),
                row.getString("kind"), row.getString("code"), row.getString("note"), row.getString("parent_id"),
                row.getString("state"), row.getTimestamp("created_at").toInstant());
    }
    @Override public List<Teaching.Group> groups(String user) {
        return sql.query(GROUP + "WHERE g.archived=false AND (g.owner_name=? OR EXISTS (SELECT 1 FROM teaching_member m "
                + "WHERE m.group_id=g.id AND m.username=? AND m.active=true)) ORDER BY g.created_at DESC LIMIT 100",
                this::mapGroup, user, user);
    }
    @Override public Optional<Teaching.Group> group(String id, boolean lock) {
        return sql.query(GROUP + "WHERE g.id=? AND g.archived=false" + (lock ? " FOR UPDATE" : ""), this::mapGroup, id).stream().findFirst();
    }
    @Override public Optional<String> groupByCode(String code) {
        return sql.queryForList("SELECT id FROM teaching_group WHERE join_code=? AND archived=false", String.class, code).stream().findFirst();
    }
    @Override public void addGroup(Teaching.Group group) {
        sql.update("INSERT INTO teaching_group (id,name,owner_name,join_code,joining_open,created_at) VALUES (?,?,?,?,?,?)",
                group.id(), group.name(), group.owner(),
                group.joinCode(), group.joiningOpen(), Timestamp.from(group.createdAt()));
    }
    @Override public void renameGroup(String id, String name) {
        sql.update("UPDATE teaching_group SET name=? WHERE id=?", name, id);
    }
    @Override public void joining(String id, boolean open) {
        sql.update("UPDATE teaching_group SET joining_open=? WHERE id=?", open, id);
    }
    @Override public boolean member(String groupId, String user) {
        return Boolean.TRUE.equals(sql.queryForObject("SELECT COUNT(*)>0 FROM teaching_member "
                + "WHERE group_id=? AND username=? AND active=true", Boolean.class, groupId, user));
    }
    @Override public List<Teaching.Member> members(String groupId) {
        return sql.query("SELECT m.*,COALESCE(a.real_name,m.username) real_name FROM teaching_member m "
                + "LEFT JOIN user_account a ON a.username=m.username WHERE m.group_id=? AND m.active=true ORDER BY m.username LIMIT 120",
                (r, i) -> new Teaching.Member(r.getString("username"), r.getBoolean("active"),
                        r.getTimestamp("joined_at").toInstant(), r.getString("real_name")), groupId);
    }
    @Override public void membership(String groupId, String user, boolean active) {
        int updated = sql.update("UPDATE teaching_member SET active=? WHERE group_id=? AND username=?", active, groupId, user);
        if (updated == 0) {
            sql.update("INSERT INTO teaching_member VALUES (?,?,?,?)", groupId, user, active, Timestamp.from(Instant.now()));
        }
    }
    @Override public List<Teaching.Lesson> lessons(String groupId) {
        return sql.query(LESSON + "WHERE l.group_id=? ORDER BY l.classroom_id DESC LIMIT 100", this::mapLesson, groupId);
    }
    @Override public boolean otherActiveLesson(String groupId, long lessonId) {
        // A locking read observes the winner after the group lock, including under REPEATABLE_READ.
        return !sql.queryForList("SELECT classroom_id FROM teaching_lesson WHERE group_id=? AND classroom_id<>? "
                + "AND state IN ('LIVE','PAUSED') FOR UPDATE", Long.class, groupId, lessonId).isEmpty();
    }
    @Override public Optional<Teaching.Lesson> lesson(long id, boolean lock) {
        return sql.query(LESSON + "WHERE l.classroom_id=?" + (lock ? " FOR UPDATE" : ""), this::mapLesson, id).stream().findFirst();
    }
    @Override public void addLesson(long id, String groupId) {
        sql.update("INSERT INTO teaching_lesson(classroom_id,group_id,state,topic) VALUES (?,?,'READY','')", id, groupId);
        sql.update("DELETE FROM legacy_classroom_owner WHERE classroom_id=?", id);
    }
    @Override public void lessonState(long id, String state) {
        sql.update("UPDATE teaching_lesson SET state=?, started_at=CASE WHEN ?='LIVE' THEN "
                + "COALESCE(started_at,?) ELSE started_at END, ended_at=CASE WHEN ?='ENDED' THEN ? ELSE ended_at END "
                + "WHERE classroom_id=?", state, state, Timestamp.from(Instant.now()), state, Timestamp.from(Instant.now()), id);
    }
    @Override public void topic(long id, String topic) {
        sql.update("UPDATE teaching_lesson SET topic=? WHERE classroom_id=?", topic, id);
    }
    @Override public Optional<Teaching.Event> event(String id) {
        return sql.query("SELECT * FROM teaching_event WHERE id=?", this::mapEvent, id).stream().findFirst();
    }
    @Override public Optional<Teaching.Event> duplicate(long id, String author, String key) {
        return sql.query("SELECT * FROM teaching_event WHERE classroom_id=? AND author_name=? AND request_key=?",
                this::mapEvent, id, author, key).stream().findFirst();
    }
    @Override public void addEvent(Teaching.Event item, String key) {
        sql.update("INSERT INTO teaching_event (id,classroom_id,author_name,kind,code,note,parent_id,state,request_key,created_at) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?)", item.id(), item.lessonId(), item.author(),
                item.kind(), item.code(), item.note(), item.parentId(), item.state(), key, Timestamp.from(item.createdAt()));
    }
    @Override public void eventState(String id, String state) {
        sql.update("UPDATE teaching_event SET state=? WHERE id=?", state, id);
    }
    @Override public List<Teaching.Event> events(long id, String user, boolean teacher, int page, EventView view) {
        var parameters = new ArrayList<Object>();
        parameters.add(id);
        String filter = " AND kind<>'LESSON'";
        if (!teacher) {
            filter += " AND (author_name=? OR kind='CHECK' OR (kind='RESPONSE' AND "
                    + "(parent_id IS NULL OR parent_id IN (SELECT e.id FROM teaching_event e WHERE e.author_name=?))))";
            parameters.add(user);
            parameters.add(user);
        }
        if (view == EventView.MESSAGES) {
            filter += " AND kind='RESPONSE'";
        } else if (view == EventView.HISTORY) {
            filter += " AND author_name=?";
            parameters.add(user);
        } else if (view == EventView.SELF_FEELINGS) {
            filter += " AND kind='FEELING' AND author_name=?";
            parameters.add(user);
        } else if (view == EventView.SELF_REQUESTS) {
            filter += " AND kind='REQUEST' AND author_name=?";
            parameters.add(user);
        } else if (view == EventView.REQUESTS) {
            filter += " AND kind='REQUEST'";
        } else if (view == EventView.SENT) {
            filter += " AND kind='RESPONSE' AND author_name=?";
            parameters.add(user);
        }
        parameters.add(page * 50);
        String order = view == EventView.SELF_REQUESTS || view == EventView.REQUESTS
                ? " ORDER BY CASE WHEN state='PENDING' THEN 0 WHEN state='RESPONDED' THEN 1 ELSE 2 END, event_order DESC"
                : " ORDER BY event_order DESC";
        return sql.query("SELECT * FROM teaching_event WHERE classroom_id=?" + filter
                + order + " LIMIT 51 OFFSET ?", this::mapEvent, parameters.toArray());
    }
    @Override public java.util.Map<String, Teaching.Event> latestResponses(List<String> requestIds) {
        if (requestIds.isEmpty()) { return java.util.Map.of(); }
        String placeholders = String.join(",", java.util.Collections.nCopies(requestIds.size(), "?"));
        var rows = sql.query("SELECT e.* FROM teaching_event e WHERE e.kind='RESPONSE' AND e.parent_id IN ("
                + placeholders + ") AND NOT EXISTS (SELECT 1 FROM teaching_event newer WHERE newer.parent_id=e.parent_id "
                + "AND newer.kind='RESPONSE' AND newer.event_order>e.event_order)", this::mapEvent, requestIds.toArray());
        var result = new java.util.HashMap<String, Teaching.Event>();
        rows.forEach(e -> result.put(e.parentId(), e));
        return result;
    }
    @Override public List<Teaching.Event> pendingRequests(long id, int limit) {
        return sql.query("SELECT * FROM teaching_event WHERE classroom_id=? AND kind='REQUEST' "
                        + "AND state='PENDING' ORDER BY event_order DESC LIMIT ?",
                this::mapEvent, id, limit);
    }
    @Override public long pendingRequestCount(long id) {
        return sql.queryForObject("SELECT COUNT(*) FROM teaching_event WHERE classroom_id=? AND kind='REQUEST' "
                + "AND state='PENDING'", Long.class, id);
    }
    @Override public List<Teaching.Count> requestCounts(long id, String user, boolean owner) {
        String query = "SELECT state code,COUNT(*) n FROM teaching_event WHERE classroom_id=? AND kind='REQUEST'"
                + (owner ? "" : " AND author_name=?") + " GROUP BY state";
        org.springframework.jdbc.core.RowMapper<Teaching.Count> mapper = (row, index) -> new Teaching.Count(row.getString("code"), row.getLong("n"));
        return owner ? sql.query(query, mapper, id) : sql.query(query, mapper, id, user);
    }
    @Override public List<Teaching.Minute> erasedTrend(long id) { return erased.trend(id); }
    @Override public List<Teaching.Count> feelings(long id) {
        var active = sql.query("SELECT e.code, COUNT(*) n FROM teaching_event e WHERE e.classroom_id=? AND e.kind='FEELING' "
                + "AND e.created_at>=? AND NOT EXISTS (SELECT 1 FROM teaching_event newer WHERE newer.classroom_id=e.classroom_id "
                + "AND newer.author_name=e.author_name AND newer.kind='FEELING' AND newer.event_order>e.event_order) GROUP BY e.code",
                (r, i) -> new Teaching.Count(r.getString("code"), r.getLong("n")), id,
                Timestamp.from(Instant.now().minusSeconds(300)));
        return ErasedCounts.merge(active, erased.feelings(id));
    }
    @Override public List<Teaching.Count> requests(long id) {
        var active = sql.query("SELECT state code, COUNT(*) n FROM teaching_event WHERE classroom_id=? AND kind='REQUEST' GROUP BY state",
                (r, i) -> new Teaching.Count(r.getString("code"), r.getLong("n")), id);
        return ErasedCounts.merge(active, erased.requests(id));
    }
    @Override public List<Teaching.Count> answers(String checkId) {
        var active = sql.query("SELECT e.code, COUNT(*) n FROM teaching_event e WHERE e.parent_id=? AND e.kind='ANSWER' "
                + "AND NOT EXISTS (SELECT 1 FROM teaching_event newer WHERE newer.parent_id=e.parent_id AND newer.kind='ANSWER' "
                + "AND newer.author_name=e.author_name AND newer.event_order>e.event_order) GROUP BY e.code",
                (r, i) -> new Teaching.Count(r.getString("code"), r.getLong("n")), checkId);
        return ErasedCounts.merge(active, erased.answers(checkId));
    }
    @Override public long eventCount(long id) {
        long active = sql.queryForObject("SELECT COUNT(*) FROM teaching_event WHERE classroom_id=? AND kind<>'LESSON'", Long.class, id);
        long removed = sql.queryForObject("SELECT COALESCE(SUM(total),0) FROM erased_teaching_count WHERE classroom_id=? AND kind IN ('FEELING','REQUEST','ANSWER')", Long.class, id);
        return active + removed;
    }
    @Override public List<String> repliedChecks(long lessonId, String author) {
        return sql.queryForList("""
                SELECT DISTINCT a.parent_id FROM teaching_event a
                JOIN teaching_event c ON c.id=a.parent_id
                WHERE a.classroom_id=? AND a.author_name=? AND a.kind='ANSWER'
                  AND c.kind='CHECK' AND c.state='OPEN'
                """, String.class, lessonId, author);
    }
    @Override public List<Teaching.Event> openChecks(long id) {
        return sql.query("SELECT * FROM teaching_event WHERE classroom_id=? AND kind='CHECK' AND state='OPEN' "
                + "ORDER BY event_order LIMIT 50", this::mapEvent, id);
    }
    @Override public List<Teaching.Event> reportEvents(long id) {
        return sql.query("SELECT * FROM teaching_event WHERE classroom_id=? AND kind<>'LESSON' ORDER BY event_order LIMIT 20000", this::mapEvent, id);
    }
    @Override public List<Teaching.Event> statistics(Instant from, Instant to, String owner, String course, String group, Long lesson, String kind) {
        var values = new ArrayList<Object>(List.of(Timestamp.from(from), Timestamp.from(to), kind));
        if (owner != null) { values.add(owner); }
        if (course != null) { values.add(course); }
        if (group != null) { values.add(group); }
        if (lesson != null) { values.add(lesson); }
        String query = "SELECT e.* FROM teaching_event e JOIN teaching_lesson l ON l.classroom_id=e.classroom_id "
                + "JOIN teaching_group g ON g.id=l.group_id LEFT JOIN course_lesson cl ON cl.classroom_id=l.classroom_id "
                + "WHERE e.created_at>=? AND e.created_at<? AND e.kind=? AND g.archived=false"
                + (owner == null ? "" : " AND g.owner_name=?") + (course == null ? "" : " AND cl.course_id=?")
                + (group == null ? "" : " AND g.id=?") + (lesson == null ? "" : " AND l.classroom_id=?")
                + " ORDER BY e.event_order DESC LIMIT 100001";
        return sql.query(query, this::mapEvent, values.toArray());
    }
}
