ALTER TABLE teaching_event ADD COLUMN prior_request_state VARCHAR(16);
UPDATE teaching_event SET prior_request_state=state WHERE kind='REQUEST';
UPDATE teaching_event SET state='RESPONDED' WHERE kind='REQUEST' AND state<>'WITHDRAWN'
AND id IN (SELECT parent_id FROM (SELECT DISTINCT parent_id FROM teaching_event WHERE kind='RESPONSE') replies);
UPDATE teaching_event SET state='PENDING' WHERE kind='REQUEST' AND state<>'WITHDRAWN'
AND id NOT IN (SELECT parent_id FROM (SELECT DISTINCT parent_id FROM teaching_event WHERE kind='RESPONSE' AND parent_id IS NOT NULL) replies);
