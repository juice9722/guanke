ALTER TABLE teaching_event ADD COLUMN event_order BIGINT AUTO_INCREMENT UNIQUE;
CREATE INDEX idx_teaching_event_order ON teaching_event(classroom_id, event_order);
