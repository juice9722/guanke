ALTER TABLE teaching_lesson ADD COLUMN active_group_key VARCHAR(36)
 GENERATED ALWAYS AS (CASE WHEN state IN ('LIVE','PAUSED') THEN group_id ELSE NULL END);
CREATE UNIQUE INDEX uq_lesson_active_group ON teaching_lesson(active_group_key);
