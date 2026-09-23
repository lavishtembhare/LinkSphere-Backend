# LinkSphere — Backend

[![Java](https://img.shields.io/badge/Java-26-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.0-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Database](https://img.shields.io/badge/PostgreSQL-Neon%20Serverless-336791?logo=postgresql&logoColor=white)](https://neon.tech)
[![AI Engine](https://img.shields.io/badge/AI-Groq%20(gpt--oss--120b)-F05032?logo=groq&logoColor=white)](https://groq.com)
[![Container](https://img.shields.io/badge/Docker-Multi--stage-2496ED?logo=docker&logoColor=white)](https://www.docker.com/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

> A modern, AI-augmented link management and URL shortening service built with Spring Boot. LinkSphere goes beyond traditional hash-based redirection by screening malicious targets before creation, writing plain-English analytics summaries, facilitating natural-language link searches, and autonomously neutralizing traffic surges with contextual incident reporting.

LinkSphere is designed as a stateless, framework-agnostic REST API tailored for resource-efficient cloud hosting on scale-to-zero serverless infrastructure.

---

## Architecture Flow

┌─────────────────────────────────────────────────────────────────────────────────────────────────┐
│                                   INGRESS & TRAFFIC SOURCES                                     │
│                                                                                                 │
│    ┌─────────────────────────┐    ┌─────────────────────────┐    ┌─────────────────────────┐    │
│    │     API / Web Client    │    │    Short-Link Visitor   │    │   Self-Ping Scheduler   │    │
│    │   (Auth, Mgmt, Search)  │    │     (Redirect Traffic)  │    │  (Prevent Dyno Sleep)   │    │
│    └────────────┬────────────┘    └────────────┬────────────┘    └────────────┬────────────┘    │
└─────────────────┼──────────────────────────────┼──────────────────────────────┼─────────────────┘
                  │                              │                              │
                  ▼                              │                              ▼
┌──────────────────────────────────────────┐     │               ┌──────────────────────────────┐
│       SECURITY & AUTH GATEWAY            │     │               │        HEALTH PROBE          │
│                                          │     │               │                              │
│  ┌────────────────────────────────────┐  │     │               │  ┌────────────────────────┐  │
│  │   Spring Security Filter Chain     │  │     │               │  │  GET /health Endpoint  │  │
│  └─────────────────┬──────────────────┘  │     │               │  └────────────────────────┘  │
│                    ▼                     │     │               └──────────────────────────────┘
│  ┌────────────────────────────────────┐  │     │
│  │     JWT Token Authenticator        │  │     │
│  └─────────────────┬──────────────────┘  │     │
│                    ▼                     │     │
│  ┌────────────────────────────────────┐  │     │
│  │  In-DB Session Pointer Validator   │  │     │
│  │  (O(1) Immediate Token Revocation) │  │     │
│  └─────────────────┬──────────────────┘  │     │
└────────────────────┼─────────────────────┘     │
                     │                           │
                     ▼                           ▼
┌───────────────────────────────────────────────────────────────────────────────────────────────┐
│                               API & DISPATCH CONTROLLER LAYER                                 │
│                                                                                               │
│   ┌────────────────────────┐    ┌────────────────────────┐    ┌───────────────────────────┐   │
│   │    Auth Controller     │    │     URL Controller     │    │    Redirect Controller    │   │
│   │  /api/auth/public/*    │    │       /api/urls/*      │    │        /{shortUrl}        │   │
│   └───────────┬────────────┘    └───────────┬────────────┘    └─────────────┬─────────────┘   │
└───────────────┼─────────────────────────────┼───────────────────────────────┼─────────────────┘
                │                             │                               │
                │                             ▼                               ▼
┌───────────────┼───────────────────────────────────────────────────────────────────────────────┐
│               │                  CORE APPLICATION & DEFENSE LAYER                             │
│               │                                                                               │
│               │   ┌────────────────────────────────┐   ┌──────────────────────────────────┐   │
│               │   │     Link Management Engine     │   │      Abuse & Defense Engine      │   │
│               │   │  • Fail-Closed Phishing Check  │   │  • User-Agent Pattern Filter     │   │
│               │   │  • Fail-Open Slug Generator    │   │  • Sliding-Window Rate Limiter   │   │
│               │   │  • Random Base62 Fallback      │   │  • DDoS Auto-Quarantine (403)    │   │
│               │   └───────────────┬────────────────┘   └────────────────┬─────────────────┘   │
│               │                   │                                     │                     │
│               │   ┌───────────────┴────────────────┐                    │                     │
│               │   │    Analytics & Search Engine   │                    │                     │
│               │   │  • Time-Series Aggregations    │                    │                     │
│               │   │  • Natural Language Search     │                    │                     │
│               │   └───────────────┬────────────────┘                    │                     │
└───────────────┼───────────────────┼─────────────────────────────────────┼─────────────────────┘
                │                   │                                     │
                │                   ▼ (Triggers async jobs)               ▼ (Triggers on surge)
┌───────────────┼───────────────────────────────────────────────────────────────────────────────┐
│               │                   BOUNDED ASYNC WORKER POOL                                   │
│               │                      (taskExecutor)                                           │
│               │                                                                               │
│               │   ┌────────────────────────────────┐   ┌──────────────────────────────────┐   │
│               │   │     Jsoup Metadata Scraper     │   │     AI Incident Autopsy Worker   │   │
│               │   │  (OpenGraph / Meta Hydration)  │   │  (Traffic Entropy Analysis)      │   │
│               │   └───────────────┬────────────────┘   └────────────────┬─────────────────┘   │
└───────────────┼───────────────────┼─────────────────────────────────────┼─────────────────────┘
                │                   │                                     │
                ▼                   ▼                                     ▼
┌───────────────────────────────────────────────────────────────────────────────────────────────┐
│                                 EXTERNAL SERVICES & STORAGE                                   │
│                                                                                               │
│  ┌─────────────────────────┐  ┌─────────────────────────┐  ┌───────────────────────────────┐  │
│  │   Neon Serverless DB    │  │     Groq Cloud API      │  │     Destination Webpage       │  │
│  │  (PostgreSQL + Hikari)  │  │   (gpt-oss-120b Model)  │  │  (302 Target & Scraping Site) │  │
│  │  • Active Sessions      │  │  • URL Phishing Screen  │  └───────────────────────────────┘  │
│  │  • Shortened Links      │  │  • Semantic Slugs       │                                     │
│  │  • Click History Logs   │  │  • Incident Writeups    │                                     │
│  └─────────────────────────┘  └─────────────────────────┘                                     │
└───────────────────────────────────────────────────────────────────────────────────────────────┘

---

## Key Features

### 🛡️ Intelligent Security & Safety
- **Pre-Creation Phishing Screening:** Every target destination is evaluated against Groq's LLM engine before link persistence. Malicious links are blocked at the perimeter.
- **Fail-Closed Security Posture:** If the AI safety check fails or times out, link creation halts with a `503 Service Unavailable` rather than allowing uninspected URLs onto the web.
- **Bot Detection & Traffic Scrubbing:** Transparently filters out scrapers, automated scrapers, and spam User-Agents. Bot visits still resolve to the target page but do not pollute human engagement metrics.
- **Autonomous DDoS / Surge Quarantine:** Automatically deactivates links experiencing abnormal velocity spikes to protect upstream targets and system stability, returning `403 Forbidden` on subsequent requests.
- **Contextual Incident Reports:** When a link is quarantined, a bounded async task evaluates the traffic's IP/agent entropy and drafts a plain-language autopsy visible to anyone querying the blocked link. Only the owner can manually restore it.

### 🧠 Semantic & AI Enhancements
- **Human-Readable Slugs:** Creates natural, memorable slug identifiers extracted from destination page semantics (with graceful fallback to random 8-character codes).
- **Asynchronous Preview Hydration:** Uses Jsoup to pull OpenGraph/HTML metadata in the background; if missing, Groq writes a one-line summary without delaying the creation response.
- **Natural-Language Search:** Query your links conversationally (e.g., `"the machine learning paper from last Thursday"`) rather than relying on exact string matches.
- **Narrative Analytics:** Converts raw time-series click arrays into concise narrative executive summaries.

### ⚡ Infrastructure & Engineering Highlights
- **Serverless PostgreSQL Resilience:** HikariCP connection keep-alives are tuned strictly below Neon's 5-minute compute spin-down threshold, eliminating cold connection dropouts.
- **Single-Row Session Tracking:** Invalidates JWT access tokens immediately upon refresh or credential alteration without retaining unbounded blocklists in memory or Redis.
- **Bounded Concurrency:** All `@Async` tasks run within an isolated, explicit `ThreadPoolTaskExecutor` to protect memory footprint on minimal containers.
- **Stateless & Scalable:** Zero server-bound session state; strictly ready for containerized horizontally scaled deployments.

---

## Tech Stack

| Layer | Technology | Rationale |
|---|---|---|
| **Runtime** | Java 26 | Modern language features, strict memory efficiency, modern garbage collection |
| **Framework** | Spring Boot 4.1.0 | Enterprise MVC ecosystem with complete dependency injection and actuator tooling |
| **Security** | Spring Security + Stateless JWT | Short-lived access tokens paired with tracked, long-lived refresh tokens |
| **Database** | PostgreSQL (Neon Serverless) | ACID compliance, relational cascading, cost-efficient scale-to-zero |
| **ORM / Pooling** | Spring Data JPA (Hibernate) + HikariCP | Managed transactions; aggressive keep-alive scheduling for serverless pools |
| **AI Integration** | Groq API (`openai/gpt-oss-120b`) | Ultra-low latency inference via OpenAI-compatible endpoints |
| **HTTP Client** | Spring WebFlux `WebClient` | Non-blocking outbound I/O for AI provider requests |
| **DOM Scraping** | Jsoup | Lightweight OpenGraph and metadata extraction |
| **Build & Deploy** | Maven + Docker | Deterministic multi-stage image packaging on Render |

---

## Architectural Decisions & Tradeoffs

### 1. Fail-Closed vs. Fail-Open Architecture
Not all failures are equal. LinkSphere splits operational boundaries based on security versus convenience:

```text
┌───────────────────────────────┬───────────────────────────────┐
│     FAIL-CLOSED (Security)    │     FAIL-OPEN (Convenience)   │
├───────────────────────────────┼───────────────────────────────┤
│ • Anti-phishing URL screening │ • Semantic slug generation    │
│                               │ • Metadata scraping & preview │
│ Outcome on AI Outage:         │ • Click trend summaries       │
│ Return 503; block creation    │ • Natural language search     │
│                               │                               │
│                               │ Outcome on AI Outage:         │
│                               │ Fall back to standard defaults│
└───────────────────────────────┴───────────────────────────────┘
```

### 2. Immediate Session Revocation Without Redis
To preserve lightweight, zero-dependency hosting without an external key-value store, refresh-token entries in PostgreSQL maintain a reference to the active access token hash.
- Issuing a refreshed token, altering a username, or resetting credentials overwrites this reference.
- Any prior access token presented is invalidated on the next request via an indexed single-row comparison, avoiding ever-expanding blacklist tables.

### 3. Resource-Safe Concurrency
Spring's default asynchronous execution uses `SimpleAsyncTaskExecutor`, which allocates an unbounded number of OS threads. In resource-constrained environments (like free cloud tiers), traffic bursts can cause out-of-memory crashes. All asynchronous work across LinkSphere runs via a centrally managed, bounded `ThreadPoolTaskExecutor` (`taskExecutor`).

---

## API Reference

All protected endpoints require an `Authorization` header formatted as:  
`Authorization: Bearer <access_token>`

### 🔑 Authentication (`/api/auth/public`)

| Method | Endpoint | Description | Auth Required |
|---|---|---|:---:|
| `POST` | `/api/auth/public/register` | Register a new user account | No |
| `POST` | `/api/auth/public/login` | Authenticate and receive token pair | No |
| `POST` | `/api/auth/public/refresh` | Exchange a valid refresh token for a new access token | Refresh Token |
| `POST` | `/api/auth/public/logout` | Revoke the active refresh session | Yes |
| `POST` | `/api/auth/public/forgot-password` | Reset password using verified username and email | No |

### 🔗 Link Operations (`/api/urls`)

| Method | Endpoint | Description | Auth Required |
|---|---|---|:---:|
| `POST` | `/api/urls/shorten` | Screen and create a short URL | Yes |
| `GET` | `/api/urls/myurls` | Retrieve all URLs owned by current user | Yes |
| `GET` | `/api/urls/search?query={q}` | Semantic natural-language link discovery | Yes |
| `PATCH` | `/api/urls/{shortUrl}/status` | Manually toggle link availability | Yes |
| `DELETE` | `/api/urls/{shortUrl}` | Delete link and cascade click metrics | Yes |

### 📊 Analytics & Reporting

| Method | Endpoint | Description | Auth Required |
|---|---|---|:---:|
| `GET` | `/api/urls/analytics/{shortUrl}?startDate=&endDate=` | Day-by-day click records for a specific link | Yes |
| `GET` | `/api/urls/totalClicks?startDate=&endDate=` | Aggregated metrics across all owned links | Yes |
| `GET` | `/api/urls/totalClicks/summary?startDate=&endDate=` | AI-generated plain-language trend overview | Yes |

### 🌐 Redirection & Health

| Method | Endpoint | Description | Auth Required |
|---|---|---|:---:|
| `GET` | `/{shortUrl}` | Resolve short slug, log click, and issue `302 Redirect` | No |
| `GET` | `/health` | Application liveness probe for load balancers | No |

---

## Environment Configuration

Configure the following variables in your environment or `.env` file:

| Variable | Required | Default / Example | Purpose |
|---|:---:|---|---|
| `DATABASE_URL` | **Yes** | `jdbc:postgresql://<host>/<dbname>?sslmode=require` | JDBC target connection string |
| `DATABASE_USERNAME` | **Yes** | `linksphere_user` | Database user account |
| `DATABASE_PASSWORD` | **Yes** | `••••••••••••` | Database user password |
| `DATABASE_DRIVER` | **Yes** | `org.postgresql.Driver` | JDBC driver class name |
| `JWT_SECRET` | **Yes** | `dGhpcy1pcy1hLXZlcnktc2VjdXJlLTI1Ni1iaXQta2V5...` | Base64-encoded HMAC-SHA256 signature key |
| `FRONTEND_URL` | **Yes** | `https://linksphere.yourdomain.com` | Allowed CORS origin header |
| `GROQ_API_KEY` | **Yes** | `gsk_••••••••••••••••••••` | Groq platform authorization key |
| `SELF_PING_URL` | No | `https://linksphere-api.onrender.com/health` | Optional endpoint polled to prevent compute suspension |

---

## Local Development

### Prerequisites
- **JDK 26** installed (or adjust `<java.version>` in `pom.xml`)
- **Maven 3.9+**
- Running instance of **PostgreSQL** (or a free [Neon](https://neon.tech) cloud database)
- An active [Groq API Key](https://console.groq.com)

### 1. Clone & Configure
```bash
git clone [https://github.com/your-username/linksphere-backend.git](https://github.com/your-username/linksphere-backend.git)
cd linksphere-backend
```

Export required local environment variables:
```bash
export DATABASE_URL="jdbc:postgresql://localhost:5432/linksphere"
export DATABASE_USERNAME="postgres"
export DATABASE_PASSWORD="postgrespassword"
export DATABASE_DRIVER="org.postgresql.Driver"
export JWT_SECRET="bXktc3VwZXItc2VjcmV0LWtleS1mb3Itand0LWF1dGhlbnRpY2F0aW9uLXByb2plY3Q="
export FRONTEND_URL="http://localhost:3000"
export GROQ_API_KEY="gsk_yourGroqKeyHere"
```

### 2. Build & Test
```bash
# Package application skipping context test (requires live DB envs)
mvn clean package -DskipTests

# Run complete suite with loaded environment variables
mvn test
```

### 3. Run Locally
```bash
mvn spring-boot:run
```
The server will bind to `http://localhost:8080`.

---

## Containerized Deployment (Docker)

LinkSphere utilizes a multi-stage Docker build producing an ultra-lightweight runtime image:

### Build Container Image
```bash
docker build -t linksphere-backend:latest .
```

### Run Container Locally
```bash
docker run -d \
  -p 8080:8080 \
  --name linksphere-api \
  -e DATABASE_URL="jdbc:postgresql://host.docker.internal:5432/linksphere" \
  -e DATABASE_USERNAME="postgres" \
  -e DATABASE_PASSWORD="password" \
  -e DATABASE_DRIVER="org.postgresql.Driver" \
  -e JWT_SECRET="dGhpcy1pcy1hLXZlcnktc2VjdXJlLTI1Ni1iaXQta2V5..." \
  -e FRONTEND_URL="http://localhost:3000" \
  -e GROQ_API_KEY="gsk_..." \
  linksphere-backend:latest
```

---

## Operational Notes (Free Cloud Tiers)

LinkSphere includes optimizations targeted at free hosting environments (e.g., Render + Neon):
1. **Cold Start Timing:** Render free dynos sleep after 15 minutes of inactivity. When invoked, a cold start may take 30–50 seconds. Configuring `SELF_PING_URL` via cron or an external monitor mitigates spinning down.
2. **Neon DB Scale-to-Zero:** Neon suspends idle compute nodes after 5 minutes. HikariCP is pre-tuned with proactive keepalive pings to maintain live sockets and avoid connection reset exceptions (`Broken pipe`).
3. **Outbound Port 25/587 Blocks:** Free hosts frequently block direct SMTP connections to prevent spam relays. LinkSphere relies on cryptographic verification through password re-entry rather than SMTP-dependent verification loops.

---

## License

Distributed under the MIT License. See [LICENSE](LICENSE) for more details.