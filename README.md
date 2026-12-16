<div align="center">

# 🌐 LinkSphere Backend

**AI-Powered URL Shortener, Real-Time Click Telemetry & DDoS Shield Engine**

[![Java](https://img.shields.io/badge/Java-17-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.0-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Database-316192?style=for-the-badge&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-Upstash%20TLS-DC382D?style=for-the-badge&logo=redis&logoColor=white)](https://upstash.com/)
[![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-Event%20Stream-231F20?style=for-the-badge&logo=apachekafka&logoColor=white)](https://kafka.apache.org/)
[![Groq AI](https://img.shields.io/badge/Groq%20AI-LLM%20Engine-F55036?style=for-the-badge)](https://groq.com/)
[![Docker](https://img.shields.io/badge/Docker-Hub%20Ready-2496ED?style=for-the-badge&logo=docker&logoColor=white)](https://hub.docker.com/r/lavishtembhare/linksphere-backend)
[![Selenium](https://img.shields.io/badge/Selenium-E2E%20Tests-43B02A?style=for-the-badge&logo=selenium&logoColor=white)](https://www.selenium.dev/)

[Architecture](#-architecture) • [Key Features](#-key-features) • [API Reference](#-api-reference) • [Quick Start](#-quick-start) • [Environment Variables](#-environment-variables) • [Testing](#-testing)

</div>

---

## ✨ Overview

**LinkSphere Backend** is a production-grade Spring Boot service powering AI-assisted URL shortening, sub-50ms Redis-cached redirection, real-time Kafka-to-SSE click telemetry, and automated abuse mitigation.

It pairs a zero-trust authentication pipeline (short-lived JWTs, SHA-256 refresh token blacklisting, and email OTP verification) with Groq LLM intelligence for phishing screening, smart vanity slugs, semantic link search, and plain-English traffic summaries.

---

## 🏗 Architecture

```mermaid
flowchart LR
    Client["React Frontend / Visitor"] -->|HTTP / SSE / 302| API["Spring Boot 4.1 API"]

    subgraph Caching & Rate Limiting
        API <-->|Cache-Aside & Lua Counters| Redis[("Upstash Redis (TLS)")]
    end

    subgraph Persistence
        API <-->|Spring Data JPA| PG[("PostgreSQL")]
    end

    subgraph AI & Metadata Pipeline
        API <-->|Safety, Slugs, Search, Summaries| Groq["Groq AI API"]
        API -->|SSRF-Safe Async Scrape| Jsoup["Jsoup Preview Worker"]
    end

    subgraph Real-Time Telemetry
        API -->|Publish ClickRecordedEvent| Kafka[["Apache Kafka (SASL_SSL)"]]
        Kafka -->|Fan-out Consumer| SSE["LiveClickStreamService (SSE)"]
        SSE -->|text/event-stream| Client
    end

    API -->|6-Digit OTP Emails| SMTP["SMTP Mail Server"]
```

---

## 🚀 Key Features

| Category | Capabilities |
| :--- | :--- |
| **🤖 Groq AI Engine** | • **Fail-Closed Phishing Scan:** Screens every URL for scams/phishing before creation.<br>• **Parallel Smart Slugs:** Synthesizes 2–4 word readable slugs in parallel with safety checks (8-char `SecureRandom` fallback).<br>• **Natural-Language Search:** Query links conversationally (`GET /api/urls/search`).<br>• **Traffic Summaries:** Plain-English click trend summaries over any date range. |
| **⚡ Edge-Speed Redirection** | • **Redis Cache-Aside:** `10m` TTL for active links, `30s` for disabled, `60s` for 404s, with automatic 30s PostgreSQL fallback on cache outage.<br>• **Prefetch Protection:** Rejects browser address-bar `prefetch`/`prerender` probes (`503`) and skips `HEAD` requests so clicks only count on real opens. |
| **🛡 Abuse & DDoS Shield** | • **Bot Filtering:** Heuristic User-Agent detection suppresses crawler clicks from clean analytics.<br>• **Atomic Redis Lua Limits:** Per-IP rate limiting (5 clicks/60s) and DDoS burst circuit breaker (20 clicks/30s).<br>• **AI Threat Verdicts:** Auto-disables flooded links, evicts Redis, redirects visitors to the frontend 403 Security Shield, and runs async Groq IP/UA diversity analysis. |
| **📡 Real-Time Telemetry** | • **Kafka → SSE Pipeline:** Async click workers publish to `link-clicks` and stream live events to `/api/urls/live` with 25s heartbeats and a 3-connection-per-user cap. |
| **🔐 Zero-Trust Security** | • **Username or Email Login:** Unified authentication via `UserDetailsServiceImpl`.<br>• **Session Revocation:** 15-minute JWTs verified against active sessions + 30-day refresh tokens with SHA-256 logout blacklisting.<br>• **Email OTP Flows:** Attempt-limited 6-digit OTPs (60s cooldown, 5 max attempts) for registration, password reset, and 2-step account deletion. |
| **🔎 SSRF-Safe Previews** | • Async Jsoup OpenGraph scraping validates every redirect hop (up to 5 hops) against loopback, link-local, site-local, multicast, and unique-local IPv6 addresses. |

---

## 📚 API Reference

Interactive Swagger documentation is available at `/swagger-ui.html` and `/v3/api-docs`.

<details>
<summary><b>🔓 Public & Authentication Endpoints (<code>/api/auth/public</code>)</b></summary>

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/health` | Plain-text health check (`Server Running Properly`) |
| `GET` | `/{shortUrl}` | 302 redirect to destination (or 403 Security Shield if disabled) |
| `POST` | `/api/auth/public/register` | Register a new user and send 6-digit verification OTP |
| `POST` | `/api/auth/public/verify-otp` | Verify registration OTP and activate account |
| `POST` | `/api/auth/public/resend-otp` | Resend registration OTP (60s cooldown) |
| `POST` | `/api/auth/public/login` | Login with **username or email**; returns JWT + refresh token |
| `POST` | `/api/auth/public/refresh` | Rotate access token using `Authorization: Bearer <refreshToken>` |
| `POST` | `/api/auth/public/logout` | Revoke session and SHA-256 blacklist the refresh token |
| `POST` | `/api/auth/public/forgot-password` | Initiate password reset OTP (generic response to prevent enumeration) |
| `POST` | `/api/auth/public/forgot-password/verify-otp` | Verify reset OTP and receive a 15-minute `resetToken` |
| `POST` | `/api/auth/public/reset-password` | Set a new password and revoke all active sessions |

</details>

<details>
<summary><b>🔗 Protected URL & Telemetry Endpoints (<code>/api/urls</code> — Bearer JWT Required)</b></summary>

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/urls/shorten` | Screen URL with AI, generate smart slug, and queue async preview |
| `GET` | `/api/urls/myurls` | List all shortened links owned by the authenticated user |
| `GET` | `/api/urls/analytics/{shortUrl}` | Daily click counts for a link (`startDate`, `endDate` ISO-8601) |
| `GET` | `/api/urls/totalClicks` | Aggregated daily clicks across all user links (`YYYY-MM-DD`) |
| `GET` | `/api/urls/totalClicks/summary` | Groq AI natural-language summary of click trends |
| `GET` | `/api/urls/search?query=...` | AI semantic search across the user's links |
| `PATCH` | `/api/urls/{shortUrl}/status` | Enable or disable link routing (`{"active": true/false}`) & evict cache |
| `DELETE` | `/api/urls/{shortUrl}` | Permanently delete link, click events, and Redis cache entry |
| `GET` | `/api/urls/live` | Server-Sent Events (`text/event-stream`) live click stream |

</details>

<details>
<summary><b>👤 Protected Account Endpoints (<code>/api/users</code> — Bearer JWT Required)</b></summary>

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `PATCH` | `/api/users/username` | Update username and rotate JWT + refresh tokens |
| `PATCH` | `/api/users/email` | Update email address (requires current password) |
| `POST` | `/api/users/delete-account/request` | Verify password and email a 6-digit account deletion OTP |
| `POST` | `/api/users/delete-account/confirm` | Verify OTP and purge user, links, clicks, tokens, and cache |

</details>

---

## 🛠 Quick Start

### Prerequisites
* **Java 17+** & **Maven 3.9+** (or **Docker**)
* PostgreSQL database
* Redis instance (e.g., Upstash Redis with TLS)
* Apache Kafka broker (`SASL_SSL` / `SCRAM-SHA-256`)
* Groq API key & SMTP credentials

### 1. Run Locally with Maven
```bash
git clone https://github.com/lavishtembhare/linksphere-backend.git
cd linksphere-backend

# Export required environment variables (see table below), then run:
./mvnw spring-boot:run
```
The server starts on `http://localhost:8080`. Verify with `GET http://localhost:8080/health`.

### 2. Run with Docker
```bash
# Pull pre-built image from Docker Hub
docker pull lavishtembhare/linksphere-backend:latest

# Run container with your .env file
docker run -d \
  --name linksphere-backend \
  -p 8080:8080 \
  --env-file .env \
  lavishtembhare/linksphere-backend:latest
```

---

## 🔑 Environment Variables

<details>
<summary><b>Click to expand all required environment variables</b></summary>

| Variable | Description | Example |
| :--- | :--- | :--- |
| `DATABASE_URL` | PostgreSQL JDBC URL | `jdbc:postgresql://host:5432/linksphere` |
| `DATABASE_USERNAME` | Database username | `postgres` |
| `DATABASE_PASSWORD` | Database password | `********` |
| `DATABASE_DRIVER` | JDBC driver class | `org.postgresql.Driver` |
| `JWT_SECRET` | Base64-encoded HMAC secret (256-bit+) | `your-base64-secret` |
| `FRONTEND_URL` | Allowed CORS origin & 403 error redirect base | `https://linksphere.vercel.app` |
| `GROQ_API_KEY` | Groq Cloud API key | `gsk_...` |
| `SELF_PING_URL` | Keep-alive health endpoint URL (optional) | `https://api.example.com/health` |
| `REDIS_HOST` | Redis hostname (no scheme or port) | `glorious-turtle-91541.upstash.io` |
| `REDIS_PORT` | Redis TLS port | `6379` |
| `REDIS_PASSWORD` | Redis password | `********` |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka broker address | `broker:9092` |
| `KAFKA_USERNAME` | Kafka SCRAM-SHA-256 username | `kafka-user` |
| `KAFKA_PASSWORD` | Kafka SCRAM-SHA-256 password | `********` |
| `KAFKA_CA_CERT` | PEM CA certificate (auto-normalized on boot) | `-----BEGIN CERTIFICATE-----...` |
| `KAFKA_GROUP_ID` | Consumer group prefix *(default: `linksphere-live-clicks`)* | `linksphere-live-clicks` |
| `TRUSTED_PROXY_HOPS` | Reverse proxy hops for `X-Forwarded-For` *(default: `1`)* | `1` |
| `MAIL_HOST` | SMTP host | `smtp.gmail.com` or `smtp-relay.brevo.com` |
| `MAIL_PORT` | SMTP STARTTLS port | `587` or `2525` |
| `MAIL_USERNAME` | SMTP username | `you@gmail.com` |
| `MAIL_APP_PASSWORD` | SMTP app password / key | `********` |

</details>

---

## 🧪 Testing

The project includes both a fast Spring Boot context test (using an in-memory **H2** database via `@ActiveProfiles("test")`) and a comprehensive **Selenium + JUnit** end-to-end test suite covering:

* **`AuthFlowTest`** — Input validation, OTP brute-force lockout, resend cooldowns, JWT rotation, and logout blacklisting.
* **`HealthAndSecurityTest`** — Security headers (`nosniff`, `DENY`), forged/`alg=none` JWT rejection across all protected routes, and CORS enforcement.
* **`UrlApiTest`** — Link creation, async OpenGraph previews, SSRF blocking against internal/metadata IPs, analytics validation, and cross-user ownership isolation.
* **`RedirectAndAbuseTest`** — 302 redirects, bot User-Agent suppression, per-IP rate limits, DDoS burst auto-disable, and immediate cache eviction on delete.
* **`LiveStreamTest`** — Kafka → SSE live click delivery (human & suspicious) and max-connection eviction.

```bash
# Run Spring context test (uses H2, no external services required)
./mvnw test -Dtest=LinkSphereBackendApplicationTests

# Run full Selenium E2E suite against a running backend
./mvnw test \
  -Dbase.url=http://localhost:8080 \
  -Dfrontend.url=http://localhost:5173 \
  -Dtest.username=<verified_user> \
  -Dtest.password=<password> \
  -Dtest.username2=<second_user> \
  -Dtest.password2=<password2>
```

---

<div align="center">

Built with ❤️ by [Lavish Tembhare](https://github.com/lavishtembhare)

</div>