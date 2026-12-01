CREATE TABLE expression_trial (
 task_id VARCHAR(36) PRIMARY KEY,
 purpose VARCHAR(32) NOT NULL,
 FOREIGN KEY(task_id) REFERENCES analysis_task(id) ON DELETE CASCADE
);
