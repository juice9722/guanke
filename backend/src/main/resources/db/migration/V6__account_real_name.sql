ALTER TABLE user_account ADD COLUMN real_name VARCHAR(40);
UPDATE user_account SET real_name=username;
