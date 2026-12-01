package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.CombinedStatistics.Course;
import edu.ustc.classroom.domain.CombinedStatistics.GroupChoice;
import edu.ustc.classroom.domain.CombinedStatistics.LessonChoice;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CombinedStatisticsDao {
    private final JdbcTemplate sql;
    private final NamedParameterJdbcTemplate named;
    private final RowMapper<Course> courseMapper = (r, i) -> new Course(r.getString("id"), r.getString("name"),
            r.getString("owner_name"), r.getTimestamp("created_at").toInstant());
    public record StatisticRow(Instant at, String code, String author, long count, boolean anonymous) { }
    public CombinedStatisticsDao(JdbcTemplate sql) {
        this.sql = sql;
        this.named = new NamedParameterJdbcTemplate(sql);
    }
    public List<Course> courses(String owner) {
        return owner == null ? sql.query("SELECT * FROM teaching_course ORDER BY created_at DESC LIMIT 1001", courseMapper)
                : sql.query("SELECT * FROM teaching_course WHERE owner_name=? ORDER BY created_at DESC LIMIT 101", courseMapper, owner);
    }
    public Optional<Course> course(String id) {
        return sql.query("SELECT * FROM teaching_course WHERE id=?", courseMapper, id).stream().findFirst();
    }
    public List<StatisticRow> statistics(Instant from, Instant to, String owner, String course, String group, Long lesson, String kind) {
        String joins = " JOIN teaching_lesson l ON l.classroom_id=e.classroom_id JOIN teaching_group g ON g.id=l.group_id "
                + "LEFT JOIN course_lesson cl ON cl.classroom_id=l.classroom_id ";
        String scope = " AND g.archived=false" + (owner == null ? "" : " AND g.owner_name=:owner") + (course == null ? "" : " AND cl.course_id=:course")
                + (group == null ? "" : " AND g.id=:group") + (lesson == null ? "" : " AND l.classroom_id=:lesson");
        var values = new java.util.HashMap<String, Object>(Map.of("from", Timestamp.from(from), "to", Timestamp.from(to), "kind", kind));
        values.put("owner", owner);
        values.put("course", course);
        values.put("group", group);
        values.put("lesson", lesson);
        String query = "SELECT e.created_at at_time,e.code,e.author_name author,1 total,false anonymous FROM teaching_event e" + joins
                + "WHERE e.created_at>=:from AND e.created_at<:to AND e.kind=:kind" + scope
                + " UNION ALL SELECT e.bucket_at at_time,e.code,NULL author,e.total,true anonymous FROM erased_teaching_count e" + joins
                + "WHERE e.bucket_at>=:from AND e.bucket_at<:to AND e.kind=:kind" + scope + " LIMIT 100001";
        return named.query(query, values, (r, i) -> new StatisticRow(r.getTimestamp("at_time").toInstant(), r.getString("code"),
                r.getString("author"), r.getLong("total"), r.getBoolean("anonymous")));
    }
    public List<GroupChoice> groupChoices(String owner) {
        String query = "SELECT g.id,g.name,g.owner_name,COALESCE(NULLIF(TRIM(a.real_name),''),g.owner_name) teacher_name"
                + " FROM teaching_group g LEFT JOIN user_account a ON a.username=g.owner_name WHERE g.archived=false"
                + (owner == null ? "" : " AND g.owner_name=?") + " ORDER BY g.name,g.id LIMIT 501";
        RowMapper<GroupChoice> mapper = (r, i) -> new GroupChoice(r.getString("id"), r.getString("name"),
                r.getString("owner_name"), r.getString("teacher_name"));
        return owner == null ? sql.query(query, mapper) : sql.query(query, mapper, owner);
    }
    public List<LessonChoice> lessonChoices(String owner) {
        String query = "SELECT l.classroom_id,c.name,l.group_id FROM teaching_lesson l"
                + " JOIN classroom c ON c.id=l.classroom_id JOIN teaching_group g ON g.id=l.group_id WHERE g.archived=false"
                + (owner == null ? "" : " AND g.owner_name=?") + " ORDER BY l.classroom_id DESC LIMIT 2001";
        RowMapper<LessonChoice> mapper = (r, i) -> new LessonChoice(r.getLong("classroom_id"), r.getString("name"),
                r.getString("group_id"));
        return owner == null ? sql.query(query, mapper) : sql.query(query, mapper, owner);
    }
}
