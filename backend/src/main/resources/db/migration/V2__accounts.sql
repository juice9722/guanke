CREATE TABLE user_account (
    username VARCHAR(40) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL,
    credential_version BIGINT NOT NULL DEFAULT 0,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL
);
CREATE TABLE access_token (
    digest VARCHAR(64) PRIMARY KEY,
    username VARCHAR(40) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_token_account FOREIGN KEY (username) REFERENCES user_account(username)
);
CREATE INDEX ix_token_username ON access_token(username);
CREATE INDEX ix_feedback_user_time ON feedback(username, created_at, id);
