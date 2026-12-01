CREATE TABLE classroom (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 expected_students INTEGER NOT NULL,
 created_at TIMESTAMP(6) NOT NULL
);
CREATE TABLE feedback (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 classroom_id BIGINT NOT NULL,
 username VARCHAR(100) NOT NULL,
 emoji VARCHAR(20) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 FOREIGN KEY (classroom_id) REFERENCES classroom(id)
);
CREATE INDEX idx_feedback_class_time ON feedback(classroom_id, created_at);
CREATE TABLE analysis_task (
 id VARCHAR(36) PRIMARY KEY,
 classroom_id BIGINT NOT NULL,
 request_key VARCHAR(80) NOT NULL,
 content_hash VARCHAR(64) NOT NULL,
 media_path VARCHAR(255) NOT NULL,
 status VARCHAR(20) NOT NULL,
 attempts INTEGER NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 updated_at TIMESTAMP(6) NOT NULL,
 error_code VARCHAR(80),
 result_json LONGTEXT,
 version BIGINT NOT NULL,
 CONSTRAINT uq_task_request UNIQUE (classroom_id, request_key),
 FOREIGN KEY (classroom_id) REFERENCES classroom(id)
);
CREATE INDEX idx_task_status_time ON analysis_task(status, created_at);
