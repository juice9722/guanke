CREATE TABLE teaching_group (
 id VARCHAR(36) PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 owner_name VARCHAR(40) NOT NULL,
 join_code VARCHAR(12) NOT NULL UNIQUE,
 joining_open BOOLEAN NOT NULL,
 created_at TIMESTAMP(6) NOT NULL
);
CREATE TABLE teaching_member (
 group_id VARCHAR(36) NOT NULL,
 username VARCHAR(40) NOT NULL,
 active BOOLEAN NOT NULL,
 joined_at TIMESTAMP(6) NOT NULL,
 PRIMARY KEY(group_id, username),
 FOREIGN KEY(group_id) REFERENCES teaching_group(id)
);
CREATE TABLE teaching_lesson (
 classroom_id BIGINT PRIMARY KEY,
 group_id VARCHAR(36) NOT NULL,
 state VARCHAR(16) NOT NULL,
 topic VARCHAR(100) NOT NULL,
 started_at TIMESTAMP(6),
 ended_at TIMESTAMP(6),
 FOREIGN KEY(classroom_id) REFERENCES classroom(id),
 FOREIGN KEY(group_id) REFERENCES teaching_group(id)
);
CREATE INDEX idx_lesson_group ON teaching_lesson(group_id, classroom_id);
CREATE TABLE teaching_event (
 id VARCHAR(36) PRIMARY KEY,
 classroom_id BIGINT NOT NULL,
 author_name VARCHAR(40) NOT NULL,
 kind VARCHAR(16) NOT NULL,
 code VARCHAR(24) NOT NULL,
 note VARCHAR(500) NOT NULL,
 parent_id VARCHAR(36),
 state VARCHAR(16) NOT NULL,
 request_key VARCHAR(80) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 CONSTRAINT uq_teaching_request UNIQUE(classroom_id, author_name, request_key),
 FOREIGN KEY(classroom_id) REFERENCES teaching_lesson(classroom_id),
 FOREIGN KEY(parent_id) REFERENCES teaching_event(id)
);
CREATE INDEX idx_teaching_event_time ON teaching_event(classroom_id, created_at, id);
CREATE INDEX idx_teaching_event_parent ON teaching_event(parent_id, author_name);
