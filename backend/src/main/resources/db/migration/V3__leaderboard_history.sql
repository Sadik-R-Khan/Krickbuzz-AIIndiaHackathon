CREATE TABLE IF NOT EXISTS leaderboard_history (
    id            BIGSERIAL PRIMARY KEY,
    match_id      VARCHAR(64) NOT NULL,
    match_number  INT NOT NULL,
    match_summary VARCHAR(255) NOT NULL,
    completed_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    entries_json  TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_leaderboard_history_match_recent
    ON leaderboard_history (match_id, completed_at DESC, id DESC);
