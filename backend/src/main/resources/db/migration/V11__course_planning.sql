CREATE TABLE teaching_course (
 id VARCHAR(36) PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 owner_name VARCHAR(40),
 request_key VARCHAR(80) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 UNIQUE(owner_name,request_key),
 FOREIGN KEY(owner_name) REFERENCES user_account(username) ON DELETE SET NULL
);
CREATE TABLE course_lesson (
 classroom_id BIGINT PRIMARY KEY,
 course_id VARCHAR(36) NOT NULL,
 FOREIGN KEY(classroom_id) REFERENCES teaching_lesson(classroom_id) ON DELETE CASCADE,
 FOREIGN KEY(course_id) REFERENCES teaching_course(id)
);
CREATE INDEX ix_course_lesson_course ON course_lesson(course_id,classroom_id);
CREATE TABLE lesson_plan (
 classroom_id BIGINT PRIMARY KEY,
 starts_at TIMESTAMP(6) NOT NULL,
 ends_at TIMESTAMP(6) NOT NULL,
 request_key VARCHAR(80) NOT NULL,
 payload_digest VARCHAR(64) NOT NULL,
 version BIGINT NOT NULL,
 FOREIGN KEY(classroom_id) REFERENCES teaching_lesson(classroom_id) ON DELETE CASCADE
);
CREATE INDEX ix_plan_time ON lesson_plan(starts_at);
CREATE TABLE lesson_plan_member (
 classroom_id BIGINT NOT NULL,
 username VARCHAR(40) NOT NULL,
 PRIMARY KEY(classroom_id,username),
 FOREIGN KEY(classroom_id) REFERENCES lesson_plan(classroom_id) ON DELETE CASCADE,
 FOREIGN KEY(username) REFERENCES user_account(username) ON DELETE CASCADE
);
