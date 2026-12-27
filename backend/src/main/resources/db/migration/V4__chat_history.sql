CREATE TABLE IF NOT EXISTS chat_history (
    id            BIGSERIAL PRIMARY KEY,
    match_id      VARCHAR(64) NOT NULL,
    match_number  INT NOT NULL,
    match_summary VARCHAR(255) NOT NULL,
    completed_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    message_count INT NOT NULL DEFAULT 0,
    messages_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_chat_history_match_recent
    ON chat_history (match_id, completed_at DESC, id DESC);
