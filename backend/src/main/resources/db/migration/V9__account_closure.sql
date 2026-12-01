ALTER TABLE user_account ADD COLUMN closed_at TIMESTAMP(6);
CREATE TABLE retired_login (username_digest VARCHAR(64) PRIMARY KEY);
CREATE INDEX ix_teaching_author_lesson ON teaching_event(author_name,classroom_id);
CREATE TABLE account_closure (
 id VARCHAR(36) PRIMARY KEY,
 username VARCHAR(40),
 state VARCHAR(24) NOT NULL,
 attempts INTEGER NOT NULL DEFAULT 0,
 created_at TIMESTAMP(6) NOT NULL,
 updated_at TIMESTAMP(6) NOT NULL
);
CREATE TABLE erased_teaching_count (
 id VARCHAR(64) PRIMARY KEY,
 classroom_id BIGINT NOT NULL,
 kind VARCHAR(24) NOT NULL,
 code VARCHAR(24) NOT NULL,
 state VARCHAR(16) NOT NULL,
 parent_id VARCHAR(36) NOT NULL,
 bucket_at TIMESTAMP(6) NOT NULL,
 total BIGINT NOT NULL,
 FOREIGN KEY(classroom_id) REFERENCES classroom(id)
);
CREATE INDEX ix_erased_count_lesson ON erased_teaching_count(classroom_id,kind);
CREATE TABLE closure_media_cleanup (
 id VARCHAR(36) PRIMARY KEY,
 closure_id VARCHAR(36) NOT NULL,
 media_path VARCHAR(255) NOT NULL,
 attempts INTEGER NOT NULL DEFAULT 0,
 state VARCHAR(16) NOT NULL,
 next_attempt TIMESTAMP(6) NOT NULL,
 FOREIGN KEY(closure_id) REFERENCES account_closure(id)
);
