<div align="center">

# Krikbuzz Live — Architecture

**How real-time cricket streaming, horizontal WebSocket scaling, grounded AI, and zero-fail broadcast audio fit together.**

<p>
  <img alt="Dual Replica" src="https://img.shields.io/badge/Replicas-api--1_%7C_api--2-10B981?style=flat-square&logo=spring&logoColor=white" />
  <img alt="Raw WebSockets" src="https://img.shields.io/badge/Realtime-Raw_WebSocket-0284C7?style=flat-square" />
  <img alt="PostgreSQL 16" src="https://img.shields.io/badge/PostgreSQL-16_(V1--V4)-4169E1?style=flat-square&logo=postgresql&logoColor=white" />
  <img alt="Redis 7" src="https://img.shields.io/badge/Redis-7_(Pub%2FSub_%C2%B7_Lua)-DC382D?style=flat-square&logo=redis&logoColor=white" />
  <img alt="TLS" src="https://img.shields.io/badge/TLS-Caddy_Auto_HTTPS-00ADD8?style=flat-square&logo=caddy&logoColor=white" />
  <img alt="Tests" src="https://img.shields.io/badge/Tests-64%2F64_Passing-16A34A?style=flat-square" />
</p>

[Overview](#-1-system-overview--principles) · [Topology](#-2-high-level-system-architecture) · [Components](#-3-repository--component-breakdown) · [Flows](#-4-end-to-end-request--event-flows) · [Data](#-5-data-model--storage-architecture) · [AI Matrix](#-6-ai-pipeline-grounding--fault-tolerance-matrix) · [Security](#-8-security-governance--concurrency-controls) · [Deploy](#-9-deployment-topology--resource-budget)

</div>

---

## 🎯 1. System Overview & Principles

**Krikbuzz Live** is a real-time cricket match centre delivering raw WebSocket ball-by-ball streaming, over-by-over predictions with archived leaderboards, moderated fan chat with archived history, EN / Desi Hinglish commentary with expressive TTS audio, grounded multi-turn AI Q&A, and an offline-capable PWA.

| Principle | How It Shows Up in Code |
| :--- | :--- |
| **⚡ AI off the critical path** | Ball recording, scorecard updates, and WebSocket fan-out trigger on PostgreSQL `AFTER_COMMIT`. Commentary and TTS run asynchronously or on-demand so slow LLMs never stall live scores. |
| **⇄ Horizontal statelessness** | `api-1` and `api-2` hold no authoritative state in memory. PostgreSQL persists truth; Redis coordinates simulator leadership, Pub/Sub fan-out, rate limiting, and short-lived caches. |
| **🛡 Strict stat grounding** | Match Q&A and highlights run at `temperature: 0.0` against a live database snapshot with deterministic local fallbacks and explicit out-of-scope refusals. |
| **📱 Mobile-first offline PWA** | React 19 SPA with service worker caching, `localStorage` offline scorecard banner, bundled SVG flags and player portraits, and persistent Dark / Daylight themes. |

---

## 🗺 2. High-Level System Architecture

```mermaid
flowchart LR
    classDef client fill:#0f172a,stroke:#38bdf8,stroke-width:1.5px,color:#f8fafc
    classDef edge fill:#064e3b,stroke:#10b981,stroke-width:1.5px,color:#ecfdf5
    classDef api fill:#1e293b,stroke:#60a5fa,stroke-width:1.5px,color:#f8fafc
    classDef data fill:#312e81,stroke:#818cf8,stroke-width:1.5px,color:#eef2ff
    classDef ext fill:#3f1d2e,stroke:#fb7185,stroke-width:1.5px,color:#fff1f2

    Client["Browser / Mobile PWA\nHTTPS and WSS"]:::client
    Caddy["Host Caddy Proxy\nAuto TLS · :80 and :443"]:::edge
    Web["web Container - Nginx\n127.0.0.1:3000 to :80"]:::edge
    Api1["api-1 · Spring Boot 3.4.5\nVirtual Threads"]:::api
    Api2["api-2 · Spring Boot 3.4.5\nVirtual Threads"]:::api
    PG["postgres · PostgreSQL 16\nFlyway V1 to V4"]:::data
    Redis["redis · Redis 7\nPub/Sub · Locks · Lua · Cache"]:::data
    Gemini["Gemini / Gemma 4 APIs"]:::ext
    Sarvam["Sarvam AI TTS\nbulbul:v4-flash"]:::ext

    Client --> Caddy
    Caddy --> Web
    Web -->|"/api and /ws round-robin"| Api1
    Web -->|"/api and /ws round-robin"| Api2
    Api1 --> PG
    Api2 --> PG
    Api1 <--> Redis
    Api2 <--> Redis
    Api1 -.->|"Async AI, Ask, TTS"| Gemini
    Api2 -.->|"Async AI, Ask, TTS"| Gemini
    Api1 -.->|"Primary TTS"| Sarvam
    Api2 -.->|"Primary TTS"| Sarvam
```

> [!TIP]
> Every HTTP response includes an `X-Krikbuzz-Instance` header (`api-1` or `api-2`) injected by `InstanceHeaderFilter`, making load-balancer alternation directly observable with a single `curl` loop.

---

## 🧩 3. Repository & Component Breakdown

<details open>
<summary><strong>Backend — <code>backend/src/main/java/com/krikbuzz/</code></strong></summary>

| Package | Key Classes | Responsibility |
| :--- | :--- | :--- |
| `config/` | `SecurityConfig`, `WebSocketConfig`, `RedisConfig`, `RedisPubSubConfig`, `AsyncConfig`, `GeminiConfig`, `AppProperties` | Stateless JWT RBAC, raw `/ws` registration, Lettuce Redis & Lua script wiring, Pub/Sub listener on `krikbuzz:match:events`, `aiTaskExecutor` pool, and `RestClient` timeouts |
| `auth/` | `AuthController`, `AuthService`, `JwtService`, `JwtAuthenticationFilter`, `AdminSeedRunner`, `User`, `UserRepository` | Signup/login with BCrypt, trimmed case-insensitive emails, HMAC-SHA JWT tokens, forced `fan` role on signup, and demo `admin` / `fan` seeding |
| `match/` | `MatchController`, `MatchService`, `MatchSimulator`, `ScorecardEngine`, `ReactionController`, `MatchSeedRunner`, `Match`, `Ball` | Always-live `demo` match seeding, Redis leader-locked scheduled bowler, pure-Java scorecard engine, immutable `seq` allocation, active game rollover, and ephemeral crowd reactions |
| `ws/` | `MatchWebSocketHandler`, `MatchHub`, `MatchEventPublisher`, `Ws*Message` DTOs | Raw `TextWebSocketHandler` at `/ws`, `ConcurrentWebSocketSessionDecorator` wrapping, `REPLAYING → LIVE` catch-up state machine, viewer heartbeats, and Redis Pub/Sub fan-out |
| `prediction/` | `PredictionController`, `PredictionService`, `PredictionScorer`, `LeaderboardHistory`, `Prediction` | Over-by-over run bucket picks (`0-5`, `6-10`, `11+`), exact (`+10`) / adjacent (`+3`) / miss (`0`) scoring on `OverCompletedEvent`, and 15-match leaderboard archival/reset |
| `chat/` | `ChatController`, `ChatService`, `ChatModerationService`, `RedisChatRateLimiter`, `ChatHistory`, `ChatMessage` | Live fan chat, atomic Redis Lua sliding-window limiter, normalized local + AI moderation (`422`), and 5-match archival/reset (max 200 messages per match) |
| `ai/` | `AiController`, `GeminiService`, `AskGrounding`, `TtsService` | Viewer-gated async EN/Hinglish/Devanagari commentary, Redis-cached innings highlights, grounded multi-turn `/ask` cascade, and `Sarvam → Gemini → 204` audio pipeline |
| `common/` | `HealthController`, `InstanceHeaderFilter`, `GlobalExceptionHandler`, `ApiException`, `ErrorResponse` | `/api/health`, replica header injection, and consistent JSON error envelopes (`400`, `401`, `403`, `404`, `409`, `422`, `429`) |

</details>

<details open>
<summary><strong>Frontend — <code>frontend/</code></strong></summary>

| Path | Key Files | Responsibility |
| :--- | :--- | :--- |
| `src/api/` & `src/types/` | `client.ts`, `contract.ts` | Typed REST client injecting `Authorization: Bearer` tokens, status-aware errors, and strict DTO/WS event mirrors |
| `src/hooks/` & `src/store/` | `useMatchSocket.ts`, `AuthContext.tsx`, `ThemeContext.tsx` | Hydration + raw WS exponential backoff with `?since=lastSeq`, live ball/commentary/chat/leaderboard/rollover sync, JWT state, and persistent `dark` / `light` theme |
| `src/components/` | `AppShell`, `ScoreboardCard`, `ScorecardModal`, `LiveFeedView`, `PredictView`, `ChatView`, `AskAiView`, `MiniScoreTicker`, `ReactionBar`, `TeamFlag`, `PlayerAvatar`, `AuthModal`, `ProfileModal` | Responsive mobile/desktop shell, full scorecard modal, EN/Hinglish feed + audio queue, `Live / History` tabs, grounded Ask AI chat, inline SVG flags, and bundled portraits |
| `src/data/` & `src/utils/` | `playerAvatars.ts`, `cricket.ts`, `offlineScorecard.ts`, `sound.ts` | Static portrait map (zero-404 monogram fallback), match helpers, `localStorage` offline scorecard cache, and Web Audio API broadcast SFX |
| `public/` | `manifest.webmanifest`, `sw.js`, `icon.svg`, `players/` | PWA install metadata, service worker shell/API caching, and 22 bundled player portraits plus Wikimedia Commons `ATTRIBUTION.md` |

</details>

---

## 🔄 4. End-to-End Request & Event Flows

### 4.1 Live Ball Simulation & Cross-Replica WebSocket Fan-Out

```mermaid
sequenceDiagram
    participant Sim as "MatchSimulator (api-1 or api-2)"
    participant Redis as "Redis 7"
    participant PG as "PostgreSQL 16"
    participant Pub as "MatchEventPublisher"
    participant Hub1 as "MatchHub (api-1)"
    participant Hub2 as "MatchHub (api-2)"
    participant WS as "Connected WS Clients"

    Sim->>Redis: "SET krikbuzz:lock:simulator:demo NX PX ttl"
    alt Lock acquired by this replica
        Sim->>PG: "BEGIN TX: lock match, assign next seq, save ball"
        PG-->>Sim: "COMMIT (BallRecordedEvent AFTER_COMMIT)"
        Sim->>Pub: "publish ball event (type=ball, top-level seq)"
        Pub->>Redis: "PUBLISH krikbuzz:match:events"
        Redis-->>Hub1: "Envelope (matchId, payloadJson)"
        Redis-->>Hub2: "Envelope (matchId, payloadJson)"
        Hub1-->>WS: "broadcastLocal to api-1 sessions"
        Hub2-->>WS: "broadcastLocal to api-2 sessions"
    else Lock held by peer replica
        Sim-->>Sim: "Skip tick cleanly"
    end
```

> [!IMPORTANT]
> **Zero-Gap Reconnect Guarantee:** `MatchWebSocketHandler` registers every reconnecting session in `MatchHub` as `REPLAYING` **before** querying PostgreSQL for `seq > since`. Live Pub/Sub frames arriving during the DB read queue inside a bounded `liveBuffer` (up to `2000` events), then drain strictly above the highest replayed `seq` before switching to `LIVE`.

### 4.2 AI Commentary & Sarvam TTS Pipeline

```mermaid
sequenceDiagram
    participant MS as "MatchService"
    participant GS as "GeminiService (aiTaskExecutor)"
    participant Hub as "MatchHub"
    participant Redis as "Redis 7"
    participant LLM as "Gemma 4 / Fallback"
    participant Client as "Browser Audio Player"
    participant TTS as "TtsService"
    participant ExtTTS as "Sarvam / Gemini TTS"

    MS-->>GS: "BallRecordedEvent (AFTER_COMMIT, allowAi)"
    GS->>Hub: "hasActiveViewers(matchId)?"
    alt No viewers and scheduled tick
        GS->>GS: "Deterministic EN/Hinglish/Devanagari templates (0 LLM calls)"
    else Active viewer or admin simulate
        GS->>LLM: "Single JSON call (en, hinglish, hinglishDevanagari)"
        LLM-->>GS: "Generated commentary or fallback on 429/timeout"
    end
    GS->>Redis: "SET krikbuzz:tts:devanagari:match:seq (TTL 15m)"
    GS-->>Hub: "Broadcast type=commentary over Redis Pub/Sub"
    Client->>TTS: "GET /api/matches/{id}/balls/{seq}/audio?lang=en|hinglish"
    TTS->>Redis: "GET krikbuzz:audio:match:seq:lang:provider:voice"
    alt Cache hit
        Redis-->>TTS: "Cached WAV bytes"
        TTS-->>Client: "200 OK audio/wav (1 synth serves all viewers)"
    else Cache miss
        TTS->>ExtTTS: "Tier 1 Sarvam -> Tier 2 Gemini TTS (60s 429 breakers)"
        alt Audio synthesized
            ExtTTS-->>TTS: "Audio bytes (RIFF WAV guard)"
            TTS->>Redis: "SET audio cache (TTL 5m)"
            TTS-->>Client: "200 OK audio/wav"
        else Both tiers unavailable
            TTS-->>Client: "204 No Content (zero-fail floor)"
        end
    end
```

### 4.3 Grounded "Ask the Match" Q&A

```mermaid
sequenceDiagram
    participant User as "Browser (AskAiView)"
    participant Ctrl as "AiController"
    participant GS as "GeminiService"
    participant MS as "MatchService / AskGrounding"
    participant T1 as "Primary Model (GEMINI_MODEL)"
    participant T2 as "Tier 2 (gemma-4-26b-a4b-it)"

    User->>Ctrl: "POST /api/matches/{id}/ask (question + optional history)"
    Ctrl->>GS: "Sanitize last 3 turns (max 6 msgs, <= 280 chars each)"
    GS->>MS: "Build live match JSON snapshot from PostgreSQL"
    GS->>T1: "Strict grounded prompt (temperature 0.0)"
    alt Primary succeeds
        T1-->>GS: "Grounded answer or explicit refusal"
    else Primary 429, cooldown, timeout, or empty
        GS->>T2: "Retry single user-part prompt (thinkingLevel MINIMAL)"
        alt Gemma 4 succeeds
            T2-->>GS: "Grounded answer or explicit refusal"
        else Both models unavailable
            GS->>MS: "Tier 3 deterministic AskGrounding fallback"
            MS-->>GS: "Exact snapshot stat, greeting, or refusal"
        end
    end
    GS-->>User: "200 OK { answer }"
```

### 4.4 Match Rollover & History Archival

```mermaid
sequenceDiagram
    participant MS as "MatchService"
    participant PG as "PostgreSQL 16"
    participant PS as "PredictionService"
    participant CS as "ChatService"
    participant Hub as "MatchHub / Redis Pub/Sub"
    participant WS as "Connected Clients"

    MS->>PG: "Innings 2 ends -> increment game_number, keep next_seq monotonic"
    MS->>PG: "Prune ball rows older than game_number - 1"
    PG-->>MS: "COMMIT (MatchRolledOverEvent AFTER_COMMIT)"
    MS-->>PS: "archiveAndResetLeaderboard(matchId, summary)"
    PS->>PG: "Insert leaderboard_history, keep latest 15, clear predictions"
    PS-->>Hub: "Broadcast type=leaderboard (empty standings)"
    MS-->>CS: "archiveAndResetChat(matchId, summary)"
    CS->>PG: "Insert chat_history (max 200 msgs), keep latest 5, clear chat_messages"
    CS-->>Hub: "Broadcast type=chat_reset"
    Hub-->>WS: "Reset live standings and chat panels without page reload"
```

---

## 🗄 5. Data Model & Storage Architecture

### PostgreSQL 16 Schema (Flyway `V1`–`V4`)

```mermaid
erDiagram
    users ||--o{ predictions : submits
    users ||--o{ chat_messages : posts
    matches ||--o{ balls : contains
    matches ||--o{ predictions : scopes
    matches ||--o{ chat_messages : hosts

    users {
        UUID id PK
        VARCHAR email UK
        VARCHAR name
        VARCHAR password_hash
        VARCHAR role "fan or admin"
        TIMESTAMPTZ created_at
    }
    matches {
        VARCHAR id PK "e.g. demo"
        VARCHAR title
        VARCHAR team_a
        VARCHAR team_b
        INTEGER overs_limit
        VARCHAR status
        INTEGER current_innings
        INTEGER game_number
        INTEGER target_runs
        VARCHAR winner
        BIGINT next_seq "monotonic forever"
    }
    balls {
        UUID id PK
        VARCHAR match_id FK
        INTEGER game_number
        BIGINT seq "unique per match_id"
        INTEGER innings
        INTEGER over_number
        INTEGER ball_in_over
        INTEGER runs_bat
        INTEGER extras_runs
        VARCHAR extras_type
        BOOLEAN is_legal
        BOOLEAN is_wicket
        TEXT commentary
        TEXT commentary_hinglish "V2"
    }
    predictions {
        UUID id PK
        VARCHAR match_id FK
        UUID user_id FK
        INTEGER game_number
        INTEGER innings
        INTEGER over_number
        VARCHAR bucket "0-5, 6-10, 11+"
        VARCHAR status "PENDING or SETTLED"
        INTEGER points_awarded
    }
    chat_messages {
        UUID id PK
        VARCHAR match_id FK
        UUID user_id FK
        VARCHAR name
        TEXT text
        TIMESTAMPTZ created_at
    }
    leaderboard_history {
        BIGSERIAL id PK "V3"
        VARCHAR match_id
        INT match_number
        VARCHAR match_summary
        TIMESTAMPTZ completed_at
        TEXT entries_json "latest 15 retained"
    }
    chat_history {
        BIGSERIAL id PK "V4"
        VARCHAR match_id
        INT match_number
        VARCHAR match_summary
        TIMESTAMPTZ completed_at
        INT message_count "capped at 200"
        TEXT messages_json "latest 5 retained"
    }
```

| Migration | File | Summary |
| :--- | :--- | :--- |
| **`V1`** | `V1__init.sql` | Core tables (`users`, `matches`, `balls`, `predictions`, `chat_messages`), `CHECK` constraints, `uq_users_email`, `uq_balls_match_seq`, `uq_predictions_user_over`, and lookup indexes |
| **`V2`** | `V2__add_hinglish_commentary.sql` | Adds nullable `commentary_hinglish TEXT` column on `balls` |
| **`V3`** | `V3__leaderboard_history.sql` | Adds `leaderboard_history` and index `idx_leaderboard_history_match_recent` |
| **`V4`** | `V4__chat_history.sql` | Adds `chat_history` and index `idx_chat_history_match_recent` |

Hibernate runs with `ddl-auto: validate` and `open-in-view: false`.

### Redis 7 Keyspace & TTL Reference

| Key / Channel Pattern | Type | TTL | Purpose |
| :--- | :--- | :--- | :--- |
| `krikbuzz:match:events` | Pub/Sub channel | Ephemeral | Cross-replica WebSocket event envelope (`matchId`, `payloadJson`) |
| `krikbuzz:lock:simulator:demo` | String (`NX PX`) | `max(1500ms, intervalMs - 500ms)` | Distributed leader lock preventing duplicate scheduled deliveries |
| `krikbuzz:viewers:{matchId}` | String (`"1"`) | `30s` | Active-viewer heartbeat for multi-replica viewer-gated AI |
| `krikbuzz:summary:{matchId}:{game}:{innings}:{overs}:{lang}` | String (JSON) | `3m` (`15s` at over `0`) | Cached innings highlights per completed over and language |
| `krikbuzz:tts:devanagari:{matchId}:{seq}` | String | `15m` | Cached Devanagari speech text for natural Hinglish TTS |
| `krikbuzz:audio:{matchId}:{seq}:{lang}:{provider}:{voice}` | String (Base64 WAV) | `5m` | Cached WAV audio shared across all concurrent listeners |
| `chat:rl:{userId}` | ZSET (Lua sliding window) | `10s` | Per-user chat rate limit (`5` msgs / `10s`, configurable) |
| `reaction:rl:u:{userId}` / `reaction:rl:ip:{ip}` | ZSET (Lua sliding window) | `5s` | Reaction burst limiter (`6` reactions / `5s`) |

---

## 🤖 6. AI Pipeline, Grounding & Fault Tolerance Matrix

| Capability | Primary | Fallback Tiers | Grounding & Prompt Controls | Caching / Gating | Circuit Breaker |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Live Commentary** | `gemma-4-26b-a4b-it` (`GEMINI_COMMENTARY_MODEL`) | Deterministic EN / Romanized Hinglish / Devanagari pool (4+ variants, Title Case) | Single user-part JSON (`thinkingLevel: MINIMAL`, `temp: 0.4`, `maxOutputTokens: 180`), exact `X.Y` prefix | Viewer-gated (`0` LLM calls when idle on scheduled ticks); async `aiTaskExecutor` | Independent 60s `429` cooldown (`commentaryCooldownUntilMs`) |
| **TTS Voice Audio** | Sarvam AI `bulbul:v4-flash` (`ashwin_en_sports_energetic` / `ratan_hi_sports`) | Tier 2: Gemini `gemini-3.8-flash-tts` (`Fenrir`) → Tier 3: HTTP `204` | Speech sanitizer strips over prefixes, normalizes ALL-CAPS tokens, uses Devanagari cache for Hinglish | Redis WAV cache (`5m` TTL) + Devanagari cache (`15m` TTL) | Independent 60s `429` cooldowns; never returns `500` |
| **Ask the Match** | `GEMINI_MODEL` (default `gemini-3.5-flash-lite`) | Tier 2: `gemma-4-26b-a4b-it` → Tier 3: `AskGrounding` | Live JSON snapshot, `temp: 0.0`, sanitized last 3 turns (`<= 280` chars/msg), strict refusal | On-demand per query | Separate 60s `429` breakers for primary & commentary models |
| **Chat Moderation** | Local rules + `GEMINI_MODEL` | Tier 2: `gemma-4-26b-a4b-it` → Tier 3: local profanity/self-harm floor | Lowercasing, zero-width stripping, whitespace collapse, leetspeak/spaced obfuscation normalization | Checked before DB write & WS broadcast | Blocks with `422`; zero DB/WS leaks |
| **Innings Highlights** | `GEMINI_MODEL` (default `gemini-3.5-flash-lite`) | Tier 2: `gemma-4-26b-a4b-it` → Tier 3: deterministic bullets | Built strictly from `InningsSummarySnapshot` (`?lang=en\|hinglish`) | Redis cache (`3m` TTL; `15s` at over `0`) | Separate 60s `429` breakers |

---

## 🔌 7. API & Real-Time Contract Summary

| Group | Endpoints | Access |
| :--- | :--- | :--- |
| **Health & Auth** | `GET /api/health`, `POST /api/auth/signup`, `POST /api/auth/login`, `GET /api/auth/me` | Public (`/me` authenticated) |
| **Match Read & Replay** | `GET /api/matches`, `GET /api/matches/{id}`, `GET /api/matches/{id}/scorecard`, `GET /api/matches/{id}/balls?since={seq}` | Public |
| **AI & Audio** | `POST /api/matches/{id}/ask`, `GET /api/matches/{id}/summary?lang=en\|hinglish`, `GET /api/matches/{id}/balls/{seq}/audio?lang=en\|hinglish` | Public |
| **Predictions & History** | `POST /api/matches/{id}/predictions`, `GET /api/matches/{id}/predictions/me`, `GET /api/matches/{id}/leaderboard`, `GET /api/matches/{id}/leaderboard/history` | Auth for write & `/me`; Public for read & history |
| **Chat & Reactions** | `GET /api/matches/{id}/chat`, `GET /api/matches/{id}/chat/history`, `POST /api/matches/{id}/chat`, `POST /api/matches/{id}/reactions` | Auth for posting chat; Public for read, history & reactions |
| **Admin Controls** | `POST /api/matches`, `POST /api/matches/{id}/balls`, `POST /api/matches/{id}/simulate` | `ROLE_ADMIN` |

**Raw WebSocket (`/ws?matchId={id}&since={seq}`):**
- Pure `WebSocketConfigurer` + `TextWebSocketHandler` (**no STOMP, SockJS, or Socket.IO**).
- Outbound sessions wrapped in `ConcurrentWebSocketSessionDecorator` (`2000ms` send limit, `64 KB` buffer).
- Flat JSON frames with lowercase top-level `type`: `ball` (with top-level monotonic `seq`), `commentary`, `chat`, `chat_reset`, `leaderboard`, and `reaction`.

---

## 🔐 8. Security, Governance & Concurrency Controls

- **Stateless JWT & RBAC:** `SessionCreationPolicy.STATELESS`, CSRF disabled for bearer-token APIs, HMAC-SHA JWT validation via `JwtAuthenticationFilter`, forced `role = "fan"` on signup, `ROLE_ADMIN` gate on match/ball mutations, and `anyRequest().denyAll()`.
- **Rate Limiting & Single-IP Burst Safety:**
  - Fan chat: atomic Redis Lua sliding window (`5` msgs / `10s` per user, `429` when exceeded).
  - Reactions: sliding window (`6` reactions / `5s`, keyed by user ID when signed in or client IP otherwise).
  - `/api/auth/signup` and `/api/auth/login` intentionally have **no per-IP rate limit** so 50–60 concurrent users sharing one NAT/IP do not hit false `429` errors.
- **Validation & Moderation:** Jakarta bean validation on immutable record DTOs, case-trimmed emails, `500`-char chat limit, obfuscation-resistant moderation (`422` pre-persistence), and Ask AI history capped at 3 turns (`<= 280` chars/msg).
- **Zero Hotlinked Media & Zero Scraping:** Inline SVG flags (`TeamFlag.tsx`), 22 locally bundled player portraits (`frontend/public/players/` with CC attribution in `ATTRIBUTION.md`), and a built-in leader-locked simulator.
- **Network Isolation:** Production secrets live in a host `chmod 600` `.env` file (never committed). PostgreSQL and Redis stay internal to the Docker network; Nginx binds strictly to `127.0.0.1:3000`.

---

## ☁ 9. Deployment Topology & Resource Budget

Running on a single **AWS EC2 `c7i-flex.large`** (2 vCPU, 4 GiB RAM + 2 GiB `/swapfile`, 30 GB gp3 EBS, Ubuntu 24.04) with **Caddy** on the host and a 5-container **Docker Compose** stack (`restart: unless-stopped` on every service):

| Service | Container / Binding | Configuration | Health Check |
| :--- | :--- | :--- | :--- |
| **Caddy** | Host systemd (`:80`, `:443`) | Automatic Let's Encrypt TLS (`tls-alpn-01`), HTTP → HTTPS, HTTP/3, proxy to `127.0.0.1:3000` | systemd |
| **`web` (Nginx)** | `krikbuzz-web` (`127.0.0.1:3000 → :80`) | Static SPA/PWA build, gzip, `/api/` & `/ws` round-robin (`proxy_buffering off`, `3600s` WS timeout) | `wget http://127.0.0.1/` |
| **`api-1`** | `krikbuzz-api-1` (internal `:8080`) | `JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m"`, Virtual Threads, HikariCP `max=20, min=5` | `curl :8080/api/health` |
| **`api-2`** | `krikbuzz-api-2` (internal `:8080`) | `JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m"`, Virtual Threads, HikariCP `max=20, min=5` | `curl :8080/api/health` |
| **`postgres`** | `krikbuzz-postgres` (internal `:5432`) | `postgres:16-alpine` + named volume `postgres_data` | `pg_isready` |
| **`redis`** | `krikbuzz-redis` (internal `:6379`) | `redis:7-alpine` + `--appendonly yes` + named volume `redis_data` | `redis-cli ping` |

> [!NOTE]
> Capping both JVMs to `-Xmx512m` keeps total steady-state usage under `2 GiB` of the `3.7 GiB` usable RAM — leaving generous headroom for 50–60+ concurrent WebSocket connections, PostgreSQL buffers, and builds backed by `2 GiB` swap. Only TCP `22`, `80`, and `443` are open in the Security Group.

---

## ⚖ 10. Architectural Decisions & Trade-offs

| Decision | Why Chosen | Trade-off |
| :--- | :--- | :--- |
| **Dual Spring Boot replicas + Redis Pub/Sub** *(vs monolith or Kafka)* | Demonstrates true horizontal WebSocket fan-out with minimal operational overhead | Broker doesn't retain replay logs; PostgreSQL `balls` serves replay via `?since=seq` |
| **Single-VM Docker Compose + Caddy** *(vs RDS / ElastiCache / ALB)* | Predictable cost, one-line automatic TLS, single-command reproducibility | Single host failure domain; well suited for demos and moderate traffic |
| **Async non-blocking AI + circuit breakers** *(vs synchronous LLM calls)* | Live score delivery stays sub-100ms even during upstream `429` or stalls | Commentary patches in shortly after the `ball` frame on matching `seq` |
| **Strict `temperature: 0.0` grounded Q&A** *(vs open-ended chat)* | Prevents hallucinated stats and enforces honest refusals on out-of-scope queries | Less conversational flair for general cricket trivia |
| **Leader-locked `demo` simulator** *(vs third-party scraper)* | Reliable 24/7 stream with zero scraping risk on a `matchId`-partitioned schema | Simulated match data until an external feed adapter is plugged in |
| **Raw WebSockets + `REPLAYING → LIVE` hub** *(vs STOMP/SockJS)* | Compact flat JSON frames, predictable mobile reconnects, straightforward testing | Custom buffering and state machine maintained in `MatchHub` |

---

## 🧪 11. Testing Strategy & Future Roadmap

### Automated Suite — **64/64 passing across 14 classes** *(runs offline with API keys unset)*

| Category | Test Classes | Key Proof Points |
| :--- | :--- | :--- |
| **Unit & Fallback** | `ScorecardEngineTest`, `PredictionScorerTest`, `MatchHubTest`, `AskGroundingTest`, `GeminiServiceFallbackTest`, `TtsServiceTest`, `InstanceHeaderFilterTest` | Pure-Java scoring, grounding/refusals, `Gemini → Gemma → local` cascade, TTS sanitization & `204` floor |
| **Contract & History** | `ContractIntegrationTest`, `LeaderboardHistoryIntegrationTest`, `ChatHistoryIntegrationTest` | Exact REST/WS contracts, 15-match leaderboard cap, 5-match chat cap & reset |
| **Security & Concurrency** | `AdversarialAuditIntegrationTest`, `AdversarialAuditRound2IntegrationTest` | Multi-game loop rollover, prediction races, obfuscated chat moderation, expired JWT rejection, rollover reconnect replay |
| **Scale & Latency** | `WebSocketStressIntegrationTest`, `RedisPubSubScaleIntegrationTest` | 50-client WS broadcast (`p50=30.85ms`, `p95=134.69ms`, `max=135.42ms`) and real 2-context Redis Pub/Sub fan-out |

### Roadmap

- Plug external live cricket feeds into the existing `matchId`-partitioned `MatchService` pipeline for concurrent real-world fixtures.
- Multi-match lobby UI for switching between parallel live games.
- Background Web Push (`VAPID`) wicket notifications when the browser tab is closed.
- Real-time win-probability curves and Prometheus/Grafana dashboards for WS fan-out and TTS cache hit rates.
