CREATE TABLE registration_code (
 id VARCHAR(36) PRIMARY KEY,
 digest CHAR(64) NOT NULL UNIQUE,
 target_role VARCHAR(10) NOT NULL,
 issued_by VARCHAR(40) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL,
 expires_at TIMESTAMP(6) NOT NULL,
 used_at TIMESTAMP(6),
 revoked_at TIMESTAMP(6)
);
CREATE INDEX ix_registration_code_list ON registration_code(target_role,created_at);
