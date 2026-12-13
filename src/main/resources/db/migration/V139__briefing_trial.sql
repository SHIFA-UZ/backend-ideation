-- The briefing trial: the same synthetic patient briefed by two models, read without the models' names and scored
-- from 1 to 10 by doctors, to learn whether a medical model can replace the general one. Synthetic patients only:
-- a case is added by the development seed, never for a real patient.
CREATE TABLE IF NOT EXISTS briefing_trial_cases (
    id          BIGSERIAL PRIMARY KEY,
    patient_id  BIGINT NOT NULL UNIQUE REFERENCES patient_profiles(id) ON DELETE CASCADE,
    -- The language of the history, and so of its briefings: UZ, RU or EN.
    language    VARCHAR(8) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- One briefing of a case by one model. Written once and kept, so every doctor scores the same text.
CREATE TABLE IF NOT EXISTS briefing_trial_briefings (
    id          BIGSERIAL PRIMARY KEY,
    case_id     BIGINT NOT NULL REFERENCES briefing_trial_cases(id) ON DELETE CASCADE,
    -- The provider asked (ai.providers) and the model that answered.
    provider    VARCHAR(32) NOT NULL,
    model       VARCHAR(128),
    briefing    TEXT NOT NULL,
    fact_count  INT NOT NULL,
    duration_ms BIGINT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_briefing_trial_briefing UNIQUE (case_id, provider)
);

-- A doctor's score of one briefing; a second score replaces the first.
CREATE TABLE IF NOT EXISTS briefing_trial_scores (
    id          BIGSERIAL PRIMARY KEY,
    briefing_id BIGINT NOT NULL REFERENCES briefing_trial_briefings(id) ON DELETE CASCADE,
    doctor_id   BIGINT NOT NULL REFERENCES doctor_profiles(id) ON DELETE CASCADE,
    score       INT NOT NULL CHECK (score BETWEEN 1 AND 10),
    comment     TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_briefing_trial_score UNIQUE (briefing_id, doctor_id)
);

CREATE INDEX IF NOT EXISTS idx_briefing_trial_scores_doctor ON briefing_trial_scores (doctor_id);
