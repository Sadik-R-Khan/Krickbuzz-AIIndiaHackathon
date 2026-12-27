<div align="center">

# Krikbuzz Live

**Real-time cricket match centre built for speed, reliability, and broadcast-grade interactivity.**

Raw WebSocket ball-by-ball streaming • EN / Desi Hinglish commentary & expressive TTS • Predictions & live leaderboards • Moderated fan chat • Grounded multi-turn AI Q&A • Offline-ready PWA

<p>
  <a href="https://krikbuzz.sadikkhan.site">
    <img alt="Live Demo" src="https://img.shields.io/badge/LIVE_DEMO-krikbuzz.sadikkhan.site-10B981?style=for-the-badge&logo=rocket&logoColor=white" />
  </a>
</p>

<p>
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white" />
  <img alt="Spring Boot 3.4" src="https://img.shields.io/badge/Spring_Boot-3.4.5-6DB33F?style=flat-square&logo=springboot&logoColor=white" />
  <img alt="React 19" src="https://img.shields.io/badge/React-19-61DAFB?style=flat-square&logo=react&logoColor=0b1120" />
  <img alt="TypeScript" src="https://img.shields.io/badge/TypeScript-5-3178C6?style=flat-square&logo=typescript&logoColor=white" />
  <img alt="PostgreSQL 16" src="https://img.shields.io/badge/PostgreSQL-16-4169E1?style=flat-square&logo=postgresql&logoColor=white" />
  <img alt="Redis 7" src="https://img.shields.io/badge/Redis-7-DC382D?style=flat-square&logo=redis&logoColor=white" />
  <img alt="Docker Compose" src="https://img.shields.io/badge/Docker-Compose-2496ED?style=flat-square&logo=docker&logoColor=white" />
  <img alt="Nginx" src="https://img.shields.io/badge/Nginx-Load_Balanced-009639?style=flat-square&logo=nginx&logoColor=white" />
</p>

[Preview](#-preview) · [Features](#-features) · [Quick Start](#-quick-start) · [Architecture](./ARCHITECTURE.md) · [Benchmarks](#-verified-benchmarks) · [API](#-api--websocket-reference)

</div>

---

## 💡 Why Krikbuzz Live?

Live sports apps break in predictable ways—dropped connections miss deliveries, AI features hallucinate player stats or burn API quota when nobody is watching, and adding a second backend server breaks WebSocket broadcasts. **Krikbuzz Live** solves those directly:

- **Zero-gap reconnects:** Every ball carries a strictly increasing `seq`; reconnecting clients replay missed deliveries via `/ws?matchId=demo&since=<seq>` before switching seamlessly into live streaming.
- **Grounded, quota-safe AI:** Viewer-gated EN / Desi Hinglish commentary skips LLM calls when idle, Ask AI answers strictly from the live match snapshot (with multi-turn context and clean refusals), and audio degrades gracefully to HTTP `204` if upstream TTS is unavailable.
- **Single-command horizontal scale:** Two Spring Boot replicas run behind Nginx with Redis Pub/Sub cross-instance WebSocket fan-out and a distributed `NX PX` leader lock so only one instance bowls each simulated delivery.

---

## 📸 Preview

<table>
  <tr>
    <td align="center" width="33%">
      <img src="./docs/screenshots/live-dark.jpg" alt="Live Feed in Dark Mode with English highlights" width="260" />
      <br /><sub><b>Live Match Centre (Dark Mode)</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/live-light.jpg" alt="Live Feed in Daylight Stadium Light Mode with Hinglish highlights" width="260" />
      <br /><sub><b>Daylight Mode & Hinglish Highlights</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/commentary.jpg" alt="Ball-by-ball commentary feed with EN/Hinglish and audio toggles" width="260" />
      <br /><sub><b>EN / Hinglish Feed & Audio</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <img src="./docs/screenshots/predict-leaderboard.jpg" alt="Over prediction cards and live match leaderboard with history tab" width="260" />
      <br /><sub><b>Predict Over & Leaderboard History</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/fan-chat.png" alt="Moderated live fan chat with history tab" width="260" />
      <br /><sub><b>Fan Chat & Match History</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/ask-ai-light.jpg" alt="Ask the Match grounded Q&A in Light Mode" width="260" />
      <br /><sub><b>Grounded Ask the Match (Light)</b></sub>
    </td>
  </tr>
</table>

---

## ✨ Features

| Feature | What It Does |
| :--- | :--- |
| **Live Ball-by-Ball Stream** | Raw WebSocket (`/ws`) delivery with a `REPLAYING → LIVE` state machine for zero-gap, zero-duplicate `?since=seq` reconnect replay—even across match rollovers. |
| **EN / Desi Hinglish Broadcast Audio** | Dual-language commentary and innings highlights paired with expressive TTS (`Sarvam bulbul:v4-flash` → `Gemini 3.8 Flash TTS` → clean `204` fallback) cached in Redis. |
| **Predictions & Leaderboard** | Over-by-over run bucket picks (`0–5`, `6–10`, `11+`), exact/adjacent scoring, live WS standings updates, automatic match-rollover reset, and **15-match archived history**. |
| **Moderated Fan Chat** | Atomic Redis Lua sliding-window rate limiting (5 msgs / 10s), normalized profanity/obfuscation filtering (`422`), live crowd reactions, and **5-match archived chat history**. |
| **Grounded Ask AI** | Multi-turn match Q&A (last 3 sanitized turns) strictly anchored to the live match snapshot with automatic `Gemini → Gemma 4 → local` fallback and out-of-scope refusals. |
| **Daylight & Night Themes** | Liquid Glass UI with persistent Dark / Daylight Stadium Light mode toggle, zero-FOUC boot, inline SVG country flags, and all 22 bundled player portraits. |
| **Offline-Ready PWA** | Installable web app with service worker shell/API caching, `localStorage` offline scorecard banner, and opt-in background browser wicket notifications. |
| **Horizontal Scale Ready** | 2 Spring Boot replicas (`api-1`, `api-2`) behind Nginx with Redis Pub/Sub cross-instance WS fan-out and a Redis `NX PX` simulator leader lock. |

---

## 🚀 Quick Start

```bash
cp .env.example .env
# Optional: add GEMINI_API_KEY and/or SARVAM_API_KEY in .env
docker compose up -d --build
```

Open **http://localhost:3000** once all 5 containers (`postgres`, `redis`, `api-1`, `api-2`, `web`) report healthy.

> [!NOTE]
> AI and TTS API keys are **optional**. Without them, every feature degrades gracefully using deterministic grounded commentary, Q&A, highlights, local moderation, and HTTP `204` audio fallback.

### Verify Load Balancing Across Replicas

```bash
for i in 1 2 3 4; do curl -s -D - -o /dev/null http://localhost:3000/api/health | grep -i x-krikbuzz-instance; done
```

The `X-Krikbuzz-Instance` header alternates cleanly between `api-1` and `api-2`.

---

## 🔐 Seeded Demo Accounts

| Role | Email | Password | Capabilities |
| :--- | :--- | :--- | :--- |
| **Fan** | `fan@krikbuzz.live` | `fan123` | Predict overs, join fan chat, ask match AI |
| **Admin** | `admin@krikbuzz.live` | `admin123` | All fan features + manual `Simulate` delivery trigger |

---

## 🏗 Architecture

```mermaid
flowchart LR
    Browser["Browser / PWA<br/>(React 19 + Vite + SW)"]
    Nginx["Nginx Reverse Proxy<br/>(:3000 → :80)"]
    Api1["Spring Boot api-1<br/>(:8080)"]
    Api2["Spring Boot api-2<br/>(:8080)"]
    PG["PostgreSQL 16<br/>(Flyway V1–V4)"]
    Redis["Redis 7<br/>(Pub/Sub · Lua · Lock · Cache)"]
    AI["Gemini / Gemma 4<br/>+ Sarvam Bulbul v4 TTS"]

    Browser <-->|"HTTP /api/* & Raw WS /ws"| Nginx
    Nginx <-->|"Round-robin + X-Krikbuzz-Instance"| Api1
    Nginx <-->|"Round-robin + X-Krikbuzz-Instance"| Api2
    Api1 <--> PG
    Api2 <--> PG
    Api1 <-->|"krikbuzz:match:events & NX PX lock"| Redis
    Api2 <-->|"krikbuzz:match:events & NX PX lock"| Redis
    Api1 -.->|"Async Commentary / Ask / TTS"| AI
    Api2 -.->|"Async Commentary / Ask / TTS"| AI
```

---

## 📊 Verified Benchmarks

Measured against the real Spring Boot + PostgreSQL 16 + Redis 7 automated test suite (**64/64 tests passing, 0 failures, 0 skipped**):

| Metric | Result |
| :--- | :--- |
| **50-client raw WS broadcast latency** *(250 deliveries)* | `p50: 50.82 ms` · `p95: 266.16 ms` · `max: 268.34 ms` |
| **Cross-instance Redis Pub/Sub fan-out** *(`api-1` → WS on `api-2`)* | `ball: 54 ms` · `chat: 25 ms` · `commentary: 71 ms` · `reaction: 19 ms` |
| **Chat rate limit** | Atomic Redis Lua sliding window (`5 msgs / 10s`, `429` when exceeded) |
| **Quota protection** | Viewer-gated commentary (`0` LLM calls when idle) + 60s per-model `429` circuit breakers |
| **Persistence & replay** | Strictly increasing `seq`, zero duplicates, zero gaps across demo game rollovers |

---

## 🧰 Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Backend** | Java 21 (Temurin 25), Spring Boot 3.4.5 (Servlet/Tomcat + Virtual Threads), Spring Data JPA, Spring Security + JJWT, Raw `TextWebSocketHandler` + `ConcurrentWebSocketSessionDecorator` |
| **Frontend** | React 19, TypeScript, Vite 6, Tailwind CSS, `lucide-react`, Web Audio SFX, PWA manifest & service worker |
| **Data & Messaging** | PostgreSQL 16, Flyway (`V1__init.sql` – `V4__chat_history.sql`), Redis 7 (Lettuce, Pub/Sub, Lua scripts, distributed locks, audio/summary cache) |
| **AI & Audio** | Gemini (`GEMINI_MODEL`) → Gemma 4 (`gemma-4-26b-a4b-it`, `thinkingLevel: MINIMAL`) → Local grounded fallback; Sarvam AI (`bulbul:v4-flash`) → Gemini 3.8 Flash TTS → HTTP `204` |
| **Infrastructure** | Docker Compose (5 containers), Nginx reverse proxy & WebSocket upgrade |

---

## 🔌 API & WebSocket Reference

<details>
<summary><strong>View REST endpoints & raw WebSocket event types</strong></summary>

| Method & Path | Access | Purpose |
| :--- | :--- | :--- |
| `GET /api/health` | Public | Health check (`{ "status": "ok" }`) |
| `POST /api/auth/signup` · `/login` · `GET /me` | Public / Auth | JWT authentication (`fan` / `admin`) |
| `GET /api/matches` · `/{id}` · `/{id}/scorecard` | Public | Live matches and full batting/bowling scorecard |
| `GET /api/matches/{id}/balls?since={seq}` | Public | Replay deliveries with `seq > since` |
| `POST /api/matches/{id}/balls` · `/{id}/simulate` | Admin | Record or simulate the next delivery |
| `POST /api/matches/{id}/predictions` · `GET .../me` | Fan / Auth | Submit or read over-run predictions |
| `GET /api/matches/{id}/leaderboard` · `.../history` | Public | Live standings & 15-match archived history |
| `GET /api/matches/{id}/chat` · `.../history` · `POST` | Public / Auth | Live fan chat, 5-match history & moderated post |
| `POST /api/matches/{id}/reactions` | Public | Broadcast ephemeral crowd reaction wave |
| `POST /api/matches/{id}/ask` | Public | Grounded multi-turn match Q&A |
| `GET /api/matches/{id}/summary?lang=en\|hinglish` | Public | Cached innings highlights |
| `GET /api/matches/{id}/balls/{seq}/audio?lang=en\|hinglish` | Public | Cached WAV commentary audio (`204` fallback) |
| `WS /ws?matchId={id}&since={seq}` | Public | Raw WebSocket stream with replay → live handoff |

**WebSocket message types (lowercase `type` at top level):** `ball`, `commentary`, `chat`, `chat_reset`, `leaderboard`, `reaction`.

</details>

<details>
<summary><strong>📁 Project Structure</strong></summary>

```text
├── backend/                  # Spring Boot API, WebSocket hub, simulator, AI/TTS services & tests
│   ├── src/main/resources/
│   │   └── db/migration/     # Flyway migrations (V1–V4)
│   └── Dockerfile
├── frontend/                 # React 19 + Vite + Tailwind CSS + PWA
│   ├── public/players/       # 22 locally bundled player portraits + ATTRIBUTION.md
│   └── Dockerfile
├── docs/screenshots/         # README UI preview screenshots
├── nginx/                    # Load balancer & WebSocket proxy config
├── docker-compose.yml        # postgres, redis, api-1, api-2, web
└── .env.example              # Optional API key & pacing configuration
```

</details>

---

## 🗺 Roadmap

- Pluggable live cricket data provider adapter alongside the built-in simulator
- Multi-match lobby & live switching across concurrent fixtures
- Background Web Push (`VAPID`) wicket notifications when the browser tab is closed
- Prometheus metrics & Grafana dashboard for WebSocket fan-out and TTS cache hit rates

## 🛠 Local Development

The production `docker-compose.yml` keeps PostgreSQL and Redis internal to the Compose network. If running backend Maven tests locally outside Docker, expose Postgres (`5432`) and Redis (`6379`) via a local override or run the `postgres:16-alpine` and `redis:7-alpine` images locally with those ports mapped.

## 📝 Credits & Attribution

- Locally bundled marquee player portraits are sourced from Wikimedia Commons under Creative Commons licenses — see [frontend/public/players/ATTRIBUTION.md](./frontend/public/players/ATTRIBUTION.md).
