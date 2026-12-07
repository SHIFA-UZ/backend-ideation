-- The patient twin: the side of the body a documented fact names (LEFT, RIGHT, BOTH), when one was said.
-- body_region keeps its type; it now also holds the finer places of the twin's views (SKULL, MUSCLES_THIGH, AORTA, ...).
ALTER TABLE patient_visit_facts ADD COLUMN IF NOT EXISTS body_side VARCHAR(8);
