ALTER TABLE user_account ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE feedback ADD COLUMN author_role VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN';
UPDATE feedback SET author_role = COALESCE(
    (SELECT role FROM user_account WHERE user_account.username = feedback.username), 'UNKNOWN');
