package edu.ustc.classroom.dao;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ExpressionTrialDao {
    private final JdbcTemplate sql;
    public ExpressionTrialDao(JdbcTemplate sql) { this.sql = sql; }
    public boolean contains(String task) {
        return sql.queryForObject("SELECT COUNT(*) FROM expression_trial WHERE task_id=?", Long.class, task) > 0;
    }
}
