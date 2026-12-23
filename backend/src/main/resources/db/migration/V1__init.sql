CREATE TABLE users (
    id            UUID         PRIMARY KEY,
    name          VARCHAR(80)  NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'fan',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT chk_users_role CHECK (role IN ('fan', 'admin'))
);

CREATE TABLE matches (
    id              VARCHAR(64)  PRIMARY KEY,
    title           VARCHAR(160) NOT NULL,
    team_a          VARCHAR(16)  NOT NULL,
    team_b          VARCHAR(16)  NOT NULL,
    venue           VARCHAR(160) NOT NULL,
    overs_limit     INTEGER      NOT NULL,
    status          VARCHAR(24)  NOT NULL DEFAULT 'LIVE',
    current_innings INTEGER      NOT NULL DEFAULT 1,
    game_number     INTEGER      NOT NULL DEFAULT 1,
    target_runs     INTEGER      NULL,
    winner          VARCHAR(16)  NULL,
    next_seq        BIGINT       NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_matches_status CHECK (status IN ('UPCOMING', 'LIVE', 'INNINGS_BREAK', 'COMPLETED')),
    CONSTRAINT chk_matches_overs CHECK (overs_limit > 0 AND overs_limit <= 50),
    CONSTRAINT chk_matches_innings CHECK (current_innings IN (1, 2)),
    CONSTRAINT chk_matches_next_seq CHECK (next_seq >= 1)
);

CREATE TABLE balls (
    id               UUID        PRIMARY KEY,
    match_id         VARCHAR(64) NOT NULL REFERENCES matches (id) ON DELETE CASCADE,
    game_number      INTEGER     NOT NULL DEFAULT 1,
    seq              BIGINT      NOT NULL,
    innings          INTEGER     NOT NULL,
    over_number      INTEGER     NOT NULL,
    ball_in_over     INTEGER     NOT NULL,
    batsman          VARCHAR(80) NOT NULL,
    non_striker      VARCHAR(80) NOT NULL,
    bowler           VARCHAR(80) NOT NULL,
    runs_bat         INTEGER     NOT NULL DEFAULT 0,
    extras_runs      INTEGER     NOT NULL DEFAULT 0,
    extras_type      VARCHAR(16) NOT NULL DEFAULT 'NONE',
    is_legal         BOOLEAN     NOT NULL DEFAULT TRUE,
    is_wicket        BOOLEAN     NOT NULL DEFAULT FALSE,
    wicket_type      VARCHAR(24) NULL,
    dismissed_player VARCHAR(80) NULL,
    fielder          VARCHAR(80) NULL,
    commentary       TEXT        NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_balls_match_seq UNIQUE (match_id, seq),
    CONSTRAINT chk_balls_innings CHECK (innings IN (1, 2)),
    CONSTRAINT chk_balls_over CHECK (over_number >= 1),
    CONSTRAINT chk_balls_extras_type CHECK (extras_type IN ('NONE', 'WIDE', 'NO_BALL', 'BYE', 'LEG_BYE')),
    CONSTRAINT chk_balls_wicket_type CHECK (
        wicket_type IS NULL OR wicket_type IN ('BOWLED', 'CAUGHT', 'LBW', 'RUN_OUT', 'STUMPED', 'HIT_WICKET')
    )
);

CREATE INDEX idx_balls_match_seq ON balls (match_id, seq);
CREATE INDEX idx_balls_match_game_seq ON balls (match_id, game_number, seq);
CREATE INDEX idx_balls_match_game_inn_over ON balls (match_id, game_number, innings, over_number);

CREATE TABLE predictions (
    id             UUID        PRIMARY KEY,
    match_id       VARCHAR(64) NOT NULL REFERENCES matches (id) ON DELETE CASCADE,
    user_id        UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    game_number    INTEGER     NOT NULL DEFAULT 1,
    innings        INTEGER     NOT NULL,
    over_number    INTEGER     NOT NULL,
    bucket         VARCHAR(8)  NOT NULL,
    actual_runs    INTEGER     NULL,
    actual_bucket  VARCHAR(8)  NULL,
    status         VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    points_awarded INTEGER     NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    settled_at     TIMESTAMPTZ NULL,
    CONSTRAINT uq_predictions_user_over UNIQUE (match_id, game_number, user_id, innings, over_number),
    CONSTRAINT chk_predictions_innings CHECK (innings IN (1, 2)),
    CONSTRAINT chk_predictions_over CHECK (over_number >= 1),
    CONSTRAINT chk_predictions_bucket CHECK (bucket IN ('0-5', '6-10', '11+')),
    CONSTRAINT chk_predictions_status CHECK (status IN ('PENDING', 'SETTLED'))
);

CREATE INDEX idx_predictions_match_status_over ON predictions (match_id, status, innings, over_number);
CREATE INDEX idx_predictions_match_user ON predictions (match_id, user_id);

CREATE TABLE chat_messages (
    id         UUID        PRIMARY KEY,
    match_id   VARCHAR(64) NOT NULL REFERENCES matches (id) ON DELETE CASCADE,
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name       VARCHAR(80) NOT NULL,
    text       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_chat_match_created ON chat_messages (match_id, created_at DESC);
