-- The patient twin: where in the body a documented fact belongs, and the tooth when one was named.
ALTER TABLE patient_visit_facts ADD COLUMN IF NOT EXISTS body_region VARCHAR(32);
ALTER TABLE patient_visit_facts ADD COLUMN IF NOT EXISTS tooth INTEGER;

-- The twin reads every confirmed fact of a patient, whichever doctor documented it.
CREATE INDEX IF NOT EXISTS idx_patient_visit_facts_patient_status ON patient_visit_facts (patient_id, status);
