CREATE TABLE legacy_classroom_owner (
 classroom_id BIGINT PRIMARY KEY,
 owner_name VARCHAR(40) NOT NULL,
 CONSTRAINT fk_legacy_owner_classroom FOREIGN KEY(classroom_id) REFERENCES classroom(id) ON DELETE CASCADE
);
CREATE INDEX idx_legacy_classroom_owner ON legacy_classroom_owner(owner_name, classroom_id);
INSERT INTO legacy_classroom_owner(classroom_id, owner_name)
 SELECT c.id, 'teacher' FROM classroom c
 WHERE NOT EXISTS (SELECT 1 FROM teaching_lesson l WHERE l.classroom_id=c.id);
