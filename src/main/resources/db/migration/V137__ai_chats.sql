-- AI chats kept on the server: Shifa Intelligence (doctor app) and Shifa AI (patient app). Until now a chat
-- lived only on the device that wrote it. The server stores the user's message and its own answer, turn by turn.
-- A chat belongs to one account and one app side (a users row can be a doctor and a patient at once).
CREATE TABLE IF NOT EXISTS ai_chat_conversations (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    audience      VARCHAR(16) NOT NULL,
    -- The id the app gave the chat (the stream's conversationId).
    client_id     VARCHAR(128) NOT NULL,
    title         VARCHAR(160),
    title_custom  BOOLEAN NOT NULL DEFAULT FALSE,
    preview       VARCHAR(200),
    language      VARCHAR(8),
    message_count INT NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_ai_chat_conversations_owner_client UNIQUE (user_id, audience, client_id)
);

CREATE INDEX IF NOT EXISTS idx_ai_chat_conversations_owner
    ON ai_chat_conversations (user_id, audience, updated_at DESC);

CREATE TABLE IF NOT EXISTS ai_chat_messages (
    id               BIGSERIAL PRIMARY KEY,
    conversation_id  BIGINT NOT NULL REFERENCES ai_chat_conversations(id) ON DELETE CASCADE,
    role             VARCHAR(16) NOT NULL,
    content          TEXT NOT NULL,
    -- The cards an answer came with, as a JSON array of {name, payload}.
    tools            TEXT,
    request_id       VARCHAR(64),
    -- The user's training choice at the moment the message was stored; a later yes never reaches back.
    training_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    rating           VARCHAR(8),
    rating_reason    VARCHAR(32),
    rating_comment   VARCHAR(1000),
    rated_at         TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_ai_chat_messages_conversation
    ON ai_chat_messages (conversation_id, id);

-- Every answer to "may Shifa train its AI on your chats", newest last: the proof of what was asked and when.
CREATE TABLE IF NOT EXISTS ai_training_consents (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    audience     VARCHAR(16) NOT NULL,
    allowed      BOOLEAN NOT NULL,
    -- Which wording the app showed.
    text_version VARCHAR(32) NOT NULL,
    language     VARCHAR(8),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_ai_training_consents_owner
    ON ai_training_consents (user_id, audience, id DESC);
