package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Teaching;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ErasedCounts {
    private static final Instant TIMELESS_ANSWER = Instant.parse("2000-01-01T00:00:00Z");
    private final JdbcTemplate sql;
    private record Key(String kind, String code, String state, String parent, Instant bucket) { }
    public ErasedCounts(JdbcTemplate sql) { this.sql = sql; }
    public void preserve(long lesson, List<Teaching.Event> events) {
        Map<Key, Long> totals = new HashMap<>();
        var lastAnswers = new HashMap<String, Teaching.Event>();
        Teaching.Event lastFeeling = null;
        for (var event : events) {
            if (!List.of("FEELING", "REQUEST", "ANSWER", "LEGACY_FEELING").contains(event.kind())) { continue; }
            String state = "REQUEST".equals(event.kind()) && "PENDING".equals(event.state()) ? "WITHDRAWN" : event.state();
            totals.merge(new Key(event.kind(), event.code(), state, event.parentId() == null ? "" : event.parentId(),
                    event.createdAt().truncatedTo(ChronoUnit.MINUTES)), 1L, Long::sum);
            if ("FEELING".equals(event.kind())) { lastFeeling = event; }
            if ("ANSWER".equals(event.kind())) { lastAnswers.put(event.parentId(), event); }
        }
        if (lastFeeling != null) {
            totals.merge(new Key("FEELING_LATEST", lastFeeling.code(), "RECORDED", "", lastFeeling.createdAt()), 1L, Long::sum);
        }
        lastAnswers.values().forEach(event -> totals.merge(new Key("ANSWER_LATEST", event.code(), "RECORDED",
                event.parentId(), TIMELESS_ANSWER), 1L, Long::sum));
        var inserts = new ArrayList<Object[]>();
        var updates = new ArrayList<Object[]>();
        var existing = new java.util.HashSet<>(sql.queryForList("SELECT id FROM erased_teaching_count WHERE classroom_id=?", String.class, lesson));
        totals.forEach((key, total) -> {
            String id = digest(lesson + "|" + key.kind() + "|" + key.code() + "|" + key.state() + "|" + key.parent() + "|" + key.bucket());
            if (existing.contains(id)) { updates.add(new Object[]{total, id}); }
            else { inserts.add(new Object[]{id, lesson, key.kind(), key.code(), key.state(), key.parent(), Timestamp.from(key.bucket()), total}); }
        });
        if (!inserts.isEmpty()) { sql.batchUpdate("INSERT INTO erased_teaching_count VALUES (?,?,?,?,?,?,?,?)", inserts); }
        if (!updates.isEmpty()) { sql.batchUpdate("UPDATE erased_teaching_count SET total=total+? WHERE id=?", updates); }
    }
    public List<Teaching.Count> counts(long lesson, String kind) {
        return sql.query("SELECT code,SUM(total) n FROM erased_teaching_count WHERE classroom_id=? AND kind=? GROUP BY code",
                (row, index) -> new Teaching.Count(row.getString("code"), row.getLong("n")), lesson, kind);
    }
    public List<Teaching.Count> feelings(long lesson) {
        return sql.query("SELECT code,SUM(total) n FROM erased_teaching_count WHERE classroom_id=? AND kind='FEELING_LATEST' "
                + "AND bucket_at>=? GROUP BY code", (row, index) -> new Teaching.Count(row.getString("code"), row.getLong("n")),
                lesson, Timestamp.from(Instant.now().minusSeconds(300)));
    }
    public List<Teaching.Count> requests(long lesson) {
        return sql.query("SELECT state code,SUM(total) n FROM erased_teaching_count WHERE classroom_id=? AND kind='REQUEST' GROUP BY state",
                (row, index) -> new Teaching.Count(row.getString("code"), row.getLong("n")), lesson);
    }
    public List<Teaching.Count> answers(String parent) {
        return sql.query("SELECT code,SUM(total) n FROM erased_teaching_count WHERE parent_id=? AND kind='ANSWER_LATEST' GROUP BY code",
                (row, index) -> new Teaching.Count(row.getString("code"), row.getLong("n")), parent);
    }
    public List<Teaching.Minute> trend(long lesson) {
        return sql.query("SELECT bucket_at,code,SUM(total) n FROM erased_teaching_count WHERE classroom_id=? AND kind='FEELING' "
                + "GROUP BY bucket_at,code ORDER BY bucket_at", (row, index) -> new Teaching.Minute(row.getTimestamp("bucket_at").toInstant().toString(),
                row.getString("code"), row.getLong("n")), lesson);
    }
    public record Bucket(String code, Instant at, long total) { }
    public List<Bucket> statistics(Instant from, Instant to, String owner, String course, String group, Long lesson, String kind) {
        var values = new ArrayList<Object>(List.of(Timestamp.from(from), Timestamp.from(to), kind));
        if (owner != null) { values.add(owner); }
        if (course != null) { values.add(course); }
        if (group != null) { values.add(group); }
        if (lesson != null) { values.add(lesson); }
        String query = "SELECT e.code,e.bucket_at,SUM(e.total) n FROM erased_teaching_count e "
                + "JOIN teaching_lesson l ON l.classroom_id=e.classroom_id JOIN teaching_group g ON g.id=l.group_id "
                + "LEFT JOIN course_lesson cl ON cl.classroom_id=l.classroom_id "
                + "WHERE e.bucket_at>=? AND e.bucket_at<? AND e.kind=? AND g.archived=false" + (owner == null ? "" : " AND g.owner_name=?")
                + (course == null ? "" : " AND cl.course_id=?") + (group == null ? "" : " AND g.id=?")
                + (lesson == null ? "" : " AND l.classroom_id=?")
                + " GROUP BY e.code,e.bucket_at ORDER BY e.bucket_at LIMIT 100001";
        org.springframework.jdbc.core.RowMapper<Bucket> mapper = (row, index) -> new Bucket(row.getString("code"),
                row.getTimestamp("bucket_at").toInstant(), row.getLong("n"));
        return sql.query(query, mapper, values.toArray());
    }
    public static List<Teaching.Count> merge(List<Teaching.Count> first, List<Teaching.Count> second) {
        var counts = new java.util.TreeMap<String, Long>();
        first.forEach(item -> counts.merge(item.code(), item.count(), Long::sum));
        second.forEach(item -> counts.merge(item.code(), item.count(), Long::sum));
        return counts.entrySet().stream().map(entry -> new Teaching.Count(entry.getKey(), entry.getValue())).toList();
    }
    private String digest(String input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
