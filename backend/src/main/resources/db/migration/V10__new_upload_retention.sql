CREATE TABLE task_media_policy (
 task_id VARCHAR(36) PRIMARY KEY,
 state VARCHAR(24) NOT NULL,
 delete_after TIMESTAMP(6),
 attempts INTEGER NOT NULL DEFAULT 0,
 next_attempt_at TIMESTAMP(6),
 updated_at TIMESTAMP(6) NOT NULL,
 CONSTRAINT fk_media_policy_task FOREIGN KEY(task_id) REFERENCES analysis_task(id) ON DELETE CASCADE
);
CREATE INDEX idx_media_policy_due ON task_media_policy(state, delete_after, next_attempt_at);
