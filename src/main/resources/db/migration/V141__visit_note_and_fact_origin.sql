-- The visit note is built from the visit's facts (no AI writes it), so every fact carries where it came from:
-- its source, whether an AI wrote its wording, which model and instructions did, who confirmed it, and the first
-- wording when the doctor corrected it.
ALTER TABLE patient_visit_facts
    -- DOCTOR (said or confirmed in a visit), DOCUMENT, PATIENT or DEVICE. Every fact so far comes from a visit.
    ADD COLUMN IF NOT EXISTS source                VARCHAR(16) NOT NULL DEFAULT 'DOCTOR',
    -- Whether an AI wrote the wording. Null on facts stored before this column: it was not recorded then.
    ADD COLUMN IF NOT EXISTS ai_generated          BOOLEAN,
    ADD COLUMN IF NOT EXISTS model_version         VARCHAR(128),
    ADD COLUMN IF NOT EXISTS prompt_version        VARCHAR(64),
    -- The doctor who confirmed the fact. Null on facts confirmed before this column (then it is doctor_id).
    ADD COLUMN IF NOT EXISTS verified_by_doctor_id BIGINT,
    -- The wording before the doctor's first correction; null when the fact was never corrected.
    ADD COLUMN IF NOT EXISTS original_text         TEXT,
    ADD COLUMN IF NOT EXISTS corrected_at          TIMESTAMPTZ;

-- What the doctor typed himself under a section of the visit note, kept apart from the facts.
CREATE TABLE IF NOT EXISTS visit_note_sections (
    id             BIGSERIAL PRIMARY KEY,
    appointment_id BIGINT NOT NULL REFERENCES appointments(id) ON DELETE CASCADE,
    doctor_id      BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    -- COMPLAINT, BACKGROUND, FINDINGS, ASSESSMENT or PLAN.
    section        VARCHAR(16) NOT NULL,
    text           TEXT NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_visit_note_section UNIQUE (appointment_id, section)
);
