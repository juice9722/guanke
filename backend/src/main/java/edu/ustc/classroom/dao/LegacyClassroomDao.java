package edu.ustc.classroom.dao;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LegacyClassroomDao {
    private final JdbcTemplate sql;
    public LegacyClassroomDao(JdbcTemplate sql) { this.sql = sql; }
    public void register(long classroom, String owner) {
        sql.update("INSERT INTO legacy_classroom_owner(classroom_id,owner_name) VALUES (?,?)", classroom, owner);
    }
    public Optional<String> owner(long classroom) {
        return sql.queryForList("SELECT owner_name FROM legacy_classroom_owner WHERE classroom_id=?", String.class, classroom)
                .stream().findFirst();
    }
}
