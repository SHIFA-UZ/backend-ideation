-- What Sevara wrote from a patient's twin (a briefing, a "what is new", an answer to a doctor's question), kept with
-- what it was written from, so a doctor can put it right and the pair can later teach a model of our own.
-- A row is the doctor's and the patient's: it goes when either account goes.
CREATE TABLE IF NOT EXISTS twin_briefings (
    id               BIGSERIAL PRIMARY KEY,
    patient_id       BIGINT NOT NULL REFERENCES patient_profiles(id) ON DELETE CASCADE,
    doctor_id        BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    -- BRIEFING, CHANGES (what is new since the doctor's last visit) or ANSWER.
    kind             VARCHAR(16) NOT NULL,
    region           VARCHAR(64),
    tooth            INT,
    -- CHANGES: the day the doctor last saw the patient.
    since_date       DATE,
    language         VARCHAR(8) NOT NULL,
    -- ANSWER: the doctor's question.
    question         TEXT,
    -- The facts as the model read them (a copy: facts change later), and a hash of the whole request.
    input            TEXT NOT NULL,
    input_hash       VARCHAR(64) NOT NULL,
    prompt_version   VARCHAR(64) NOT NULL,
    provider         VARCHAR(32),
    model            VARCHAR(128),
    -- The AI's text: the steps as JSON, and the same as one text.
    steps            TEXT NOT NULL,
    text             TEXT NOT NULL,
    fact_count       INT NOT NULL,
    -- How many always-relevant facts the text leaves out, and whether it took a second try to write.
    untold_count     INT NOT NULL DEFAULT 0,
    retried          BOOLEAN NOT NULL DEFAULT FALSE,
    duration_ms      BIGINT NOT NULL DEFAULT 0,
    -- A patient of the fixed test set: never to be trained on.
    trial_patient    BOOLEAN NOT NULL DEFAULT FALSE,
    -- The doctor's choice on training (ai_training_consents) when this was written; never updated.
    training_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    -- NULL: no doctor looked at it. APPROVED: read and found right. CORRECTED: has corrections.
    review           VARCHAR(16),
    reviewed_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_twin_briefings_reuse ON twin_briefings (patient_id, doctor_id, input_hash, created_at);

-- A doctor's correction of one step (or of the whole text): what is wrong or missing, in the doctor's words.
CREATE TABLE IF NOT EXISTS twin_briefing_corrections (
    id          BIGSERIAL PRIMARY KEY,
    briefing_id BIGINT NOT NULL REFERENCES twin_briefings(id) ON DELETE CASCADE,
    doctor_id   BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    -- The step from 0; NULL for the whole text.
    step        INT,
    -- WRONG or MISSING.
    kind        VARCHAR(16) NOT NULL,
    -- The AI's words the correction is about (the step's text), copied.
    ai_text     TEXT,
    doctor_text TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_twin_briefing_corrections_briefing ON twin_briefing_corrections (briefing_id);
