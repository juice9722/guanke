package edu.ustc.classroom.dao;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class MediaRetentionDao {
    public enum State { TEMPORARY, RETRY_WINDOW, DELETE_PENDING, RETRY_DELETE, DELETED, NEEDS_ATTENTION, LEGACY_RETAINED }
    public record Policy(String taskId, State state, Instant deleteAfter, int attempts, Instant nextAttempt) { }
    public record LockedTask(String status, String path, Optional<Policy> policy) { }
    private final JdbcTemplate sql;
    public MediaRetentionDao(JdbcTemplate sql) { this.sql = sql; }
    public void register(String id, Instant now) {
        sql.update("INSERT INTO task_media_policy(task_id,state,attempts,updated_at) VALUES (?,'TEMPORARY',0,?)",
                id, Timestamp.from(now));
    }
    public Optional<Policy> find(String id) {
        return policy(id, false);
    }
    private Optional<Policy> policy(String id, boolean lock) {
        return sql.query("SELECT * FROM task_media_policy WHERE task_id=?" + (lock ? " FOR UPDATE" : ""),
                (row, index) -> new Policy(row.getString("task_id"), State.valueOf(row.getString("state")),
                        instant(row.getTimestamp("delete_after")), row.getInt("attempts"), instant(row.getTimestamp("next_attempt_at"))), id)
                .stream().findFirst();
    }
    public LockedTask lock(String id) {
        var task = sql.queryForMap("SELECT status,media_path FROM analysis_task WHERE id=? FOR UPDATE", id);
        return new LockedTask((String) task.get("status"), (String) task.get("media_path"), policy(id, true));
    }
    public void update(String id, State state, Instant after, int attempts, Instant next, Instant now) {
        sql.update("UPDATE task_media_policy SET state=?,delete_after=?,attempts=?,next_attempt_at=?,updated_at=? WHERE task_id=?",
                state.name(), timestamp(after), attempts, timestamp(next), Timestamp.from(now), id);
    }
    public List<String> due(Instant now) {
        return sql.queryForList("SELECT task_id FROM task_media_policy WHERE state IN ('DELETE_PENDING','RETRY_WINDOW','RETRY_DELETE') "
                + "AND delete_after<=? AND (next_attempt_at IS NULL OR next_attempt_at<=?) ORDER BY delete_after,task_id LIMIT 10",
                String.class, Timestamp.from(now), Timestamp.from(now));
    }
    public void clearPath(String id) {
        sql.update("UPDATE analysis_task SET media_path='',version=version+1 WHERE id=?", id);
    }
    private Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
    private Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
}
