-- A visit recording Sevara has taken in, from the upload until its notes exist. Nothing is given up on the way: the
-- audio is kept in the file storage until the spoken text is written down, the text is kept until the notes are
-- written, and a step that fails is tried again. A recording made without a patient ("Decide later") waits here,
-- written down, until the doctor names one; only the doctor removes a recording that is not done.
CREATE TABLE IF NOT EXISTS visit_recordings (
    id                BIGSERIAL PRIMARY KEY,
    doctor_id         BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    -- TRANSCRIBING: the text is being written down. READY: written down, waits for the doctor to name the patient.
    -- WRITING: text and visit are known, the notes are being written. FAILED: the automatic tries of the open step
    -- are used up (the doctor can start another). DONE: the notes exist.
    status            VARCHAR(16) NOT NULL,
    -- When the doctor stopped the recording: a visit opened for it later is on this day, not on the day he files it.
    recorded_at       TIMESTAMPTZ NOT NULL,
    language_hint     VARCHAR(16),
    detected_language VARCHAR(16),
    provider          VARCHAR(32),
    model             VARCHAR(64),
    duration_seconds  DOUBLE PRECISION,
    raw_text          TEXT,
    transcript        TEXT,
    -- Where the audio waits in the file storage; NULL once the recording is written down (the audio is deleted then).
    audio_key         VARCHAR(255),
    -- How often the open step was started, and when last: the next automatic try waits longer each time.
    attempts          INT NOT NULL DEFAULT 0,
    last_attempt_at   TIMESTAMPTZ,
    -- Known from the start for a recording made in a visit; set when the doctor files one made without a patient.
    patient_id        BIGINT REFERENCES patient_profiles(id) ON DELETE SET NULL,
    appointment_id    BIGINT REFERENCES appointments(id) ON DELETE SET NULL,
    assigned_at       TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_visit_recordings_doctor
    ON visit_recordings (doctor_id, status, recorded_at DESC);

CREATE INDEX IF NOT EXISTS idx_visit_recordings_appointment
    ON visit_recordings (appointment_id);

-- The retry job reads the recordings whose step is still open.
CREATE INDEX IF NOT EXISTS idx_visit_recordings_status
    ON visit_recordings (status);
