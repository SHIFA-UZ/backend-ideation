-- The spoken record of a visit, kept apart from the note the doctor signs: a backup of what was said,
-- with the language and speech model that produced it. Audio is not stored.
CREATE TABLE IF NOT EXISTS visit_transcripts (
    id                BIGSERIAL PRIMARY KEY,
    appointment_id    BIGINT NOT NULL REFERENCES appointments(id) ON DELETE CASCADE,
    doctor_id         BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    patient_id        BIGINT NOT NULL REFERENCES patient_profiles(id) ON DELETE CASCADE,
    source            VARCHAR(32) NOT NULL,
    language_hint     VARCHAR(16),
    detected_language VARCHAR(16),
    provider          VARCHAR(32),
    model             VARCHAR(64),
    duration_seconds  DOUBLE PRECISION,
    raw_text          TEXT,
    transcript        TEXT NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_visit_transcripts_appointment
    ON visit_transcripts (appointment_id);

CREATE INDEX IF NOT EXISTS idx_visit_transcripts_patient
    ON visit_transcripts (patient_id, created_at DESC);

-- The spoken dose schedule of a medication fact as numbers, so the drafted remote-care task starts from
-- what the doctor said instead of "once a day for 7 days".
ALTER TABLE patient_visit_facts ADD COLUMN IF NOT EXISTS times_per_day INT;
ALTER TABLE patient_visit_facts ADD COLUMN IF NOT EXISTS duration_days INT;
