# Smart Chat Room — technical report

> Evidence snapshot: 2026-12-12. The live load and service checks were performed on 2026-12-11; presentation package validation was performed on 2026-12-12. Measurements below are local loopback smoke results, not deployment capacity claims.

## Purpose and scope

Smart Chat Room demonstrates a shared chat core serving a Java TCP CLI and a browser WebSocket client. MySQL stores users, room memberships, and message audit/history. A separate FastAPI process runs an English toxic-comment classifier and optional LLM adapters. UDP carries server health counters to a monitor; it does not carry chat data.

The delivered scope includes registration/login, public rooms, membership authorization, paginated history, live messages, moderation, asynchronous bot/summary/translation adapters, and bounded connection/message queues. TLS, private rooms, persistent reconnect tokens, Vietnamese model evaluation, real provider calls, LAN capture, and video capture are outside the verified scope.

## Architecture

```mermaid
flowchart LR
  CLI[Java CLI] -->|TCP NDJSON :9000| TCP[TCP handler]
  WEB[Browser UI] -->|HTTP :8080| STATIC[Static server]
  WEB -->|WebSocket :8081| WS[WebSocket adapter]
  TCP --> CORE[Shared ChatService / RoomService]
  WS --> CORE
  CORE --> JDBC[JDBC DAOs]
  JDBC --> DB[(MySQL 8)]
  CORE -->|async HTTP :5000| API[FastAPI]
  API --> ML[TF-IDF + Logistic Regression]
  API -->|optional HTTPS| LLM[OpenAI or Gemini]
  CORE -->|UDP heartbeat :9001| MON[UdpMonitor]
```

Default listeners bind to loopback. For a controlled LAN demo, set `TCP_BIND`, `WS_BIND`, and `WEB_BIND` to the host interface or `0.0.0.0`, allow the selected ports through the host firewall, and keep the database and FastAPI bound locally. Browser WebSocket Origin remains allowlisted through `WS_ALLOWED_ORIGINS`.

### Data model

```mermaid
erDiagram
  USERS ||--o{ ROOMS : creates
  USERS ||--o{ ROOM_MEMBERS : joins
  ROOMS ||--o{ ROOM_MEMBERS : contains
  ROOMS ||--o{ MESSAGES : stores
  USERS o|--o{ MESSAGES : sends
  USERS { bigint id PK; varchar username UK; varchar password_hash }
  ROOMS { bigint id PK; varchar name; bigint created_by FK }
  ROOM_MEMBERS { bigint room_id PK,FK; bigint user_id PK,FK }
  MESSAGES { bigint id PK; bigint room_id FK; bigint sender_id FK; text content; enum status; enum moderation_source }
```

The schema has four InnoDB tables. A membership row persists; the active subscription is per connection in memory. `BLOCKED` messages are audit rows and are excluded from history, summary, and translation lookup. Chat ACK/broadcast happens only after persistence succeeds.

### Accepted and blocked chat sequence

```mermaid
sequenceDiagram
  participant C as TCP or WebSocket client
  participant S as ChatService
  participant A as FastAPI
  participant D as MySQL
  C->>S: CHAT(roomId, content)
  S->>S: check session, membership and limits
  S->>A: POST /api/moderate (async, HTTP/1.1)
  A-->>S: toxicity decision + confidence
  alt clean
    S->>D: INSERT ACCEPTED / ML
    D-->>S: commit + messageId
    S-->>C: ACK + room MESSAGE event
  else toxic
    S->>D: INSERT BLOCKED / ML audit
    D-->>S: commit
    S-->>C: MESSAGE_BLOCKED error
  end
```

## Implementation and failure behavior

- Java 21, Maven single-module project; TCP uses NDJSON, WebSocket uses the same core, static UI is plain HTML/CSS/JavaScript.
- TCP server defaults to 50 connections and 64 workers. Each TCP connection has a bounded outbound queue of 128 entries; a full queue closes the slow client and cleans its session/subscription.
- Per-room chat work is serialized through a bounded queue. Moderation uses `HttpClient.sendAsync`, two-second request timeout, 32 in-flight cap. The Java client pins HTTP/1.1 because the local Uvicorn/h11 path returned an empty request body when Java's default HTTP/2 preference was used.
- MySQL operations use separate JDBC connections and prepared statements. History returns only `ACCEPTED`/`DEGRADED` records. A failed insert must not produce a success ACK or broadcast.
- Moderation outage uses limited local rules (configured terms and repeated URLs) and labels clean fallback as `DEGRADED`; it does not represent model quality. LLM outages return a requester-scoped error. Normal chat does not wait for a delayed bot response.
- The browser reconnects with bounded exponential backoff, keeps the active credentials only in page memory, re-authenticates, rejoins the current room, and merges history using `messageId`. Browser UI validation is still pending due to host policy; this behavior has syntax validation only.
- UDP heartbeat is unicast, has a per-process `serverId`, sequence and aggregate counters, and contains no message text or credentials. Monitor marks `UNREACHABLE` after 15 seconds without a valid packet; this is not proof that the process is dead.

## Measured results

### Moderation model

Source: [`ai-service/metrics.json`](../ai-service/metrics.json). Jigsaw English toxic-comment corpus, CC0 dataset (Wikipedia source comments CC BY-SA 3.0); exact-normalized duplicates removed before stratified split. 159,313 usable records: 144,066 clean and 15,247 toxic. Split sizes: 111,519 train / 23,897 validation / 23,897 test. Threshold selected on validation: 0.693553.

| Test-set measure | Result |
|---|---:|
| Accuracy | 0.9578 |
| Precision | 0.8085 |
| Recall | 0.7328 |
| F1 | 0.7688 |
| Confusion matrix (true rows 0/1, predicted columns 0/1) | `[[21213,397],[611,1676]]` |

These results apply only to the English evaluation corpus. They do not establish Vietnamese moderation performance.

### Loopback TCP concurrency smoke

Command: `scripts/load-smoke.ps1` with one warm-up PING, then concurrent TCP connect + NDJSON PING/PONG waves. Environment: Windows, Java 21.0.5 server, loopback `127.0.0.1:9000`, server limit 50 connections / 64 workers. The client harness measures round-trip time from connect start to PONG. This path does not exercise chat, MySQL writes, WebSocket, or AI. The table below records a fresh rerun on 2026-12-11; measurements are sensitive to local scheduling/JIT.

| Simultaneous clients | Successful PONG | Failed | p50 (ms) | p95 (ms) | Wave (ms) |
|---:|---:|---:|---:|---:|---:|
| 5 | 5 | 0 | 20.74 | 23.92 | 24.12 |
| 10 | 10 | 0 | 17.47 | 26.66 | 27.07 |
| 20 | 20 | 0 | 23.57 | 33.20 | 37.99 |
| 50 | 50 | 0 | 36.98 | 55.55 | 68.17 |

Do not treat these values as production capacity or compare them with runs using different hardware/configuration.

### Test evidence

| Area | Result |
|---|---|
| Java unit/integration suite | `scripts/test.ps1`: 68 tests, 0 failures/errors; requires MySQL for DAO tests |
| Python API/provider suite | `python -m pytest -p no:cacheprovider ai-service/tests -q`: 11 passed; provider calls use mock HTTP |
| Browser JavaScript | `node --check web/app.js`: passed |
| Presentation | `scripts/create-slides.py` generates six slides; ZIP, XML and internal relationships validate. Native PowerPoint visual render could not be checked because the UI helper did not start and no renderer is installed. |
| Live moderation | Re-run with FastAPI model ready and MySQL available: clean `ACCEPTED/ML`, toxic `BLOCKED/ML`, blocked row excluded from HISTORY |
| Restart and persistence | Restarted Java against the same MySQL DB; re-AUTH/JOIN/HISTORY returned the clean smoke message and exposed no blocked row |
| UDP loss | Stopped Java, restarted it with a new `serverId`; monitor logged `UNREACHABLE ... no valid heartbeat for 15000ms` for the old ID and tracked the new ID |
| Backpressure | Test fills TCP outbound queue; next send rejects and closes the slow connection |

## CLO mapping

| CLO | Evidence in project | Limitation |
|---|---|---|
| CLO1 — explain TCP/IP and client/server | Architecture and protocol v1; TCP stream framing and HTTP/WebSocket/UDP roles | No LAN/Wireshark capture yet |
| CLO2 — build concurrent clients/server | Java TCP server, CLI, browser WebSocket adapter, shared ChatService, bounded queues | Browser visual smoke blocked by Windows browser tooling policy |
| CLO3 — demonstrate network protocols | NDJSON, HTTP REST moderation, WebSocket, UDP heartbeat; unit/live loopback checks | No second LAN machine or packet capture evidence |
| CLO4 — working application and service integration | MySQL persistence, moderation E2E, async assistant provider adapters | No live external LLM call without API key |
| CLO5 — version control, report, demo, defense | Git commits, this report, reproducible README, demo outline and Q&A notes | No MP4 recorded; some host-level checks remain blocked |

## Open verification limits

1. Browser UI and two-browser checks could not be run: browser access host was unavailable, and Windows browser policy stopped control of the installed browser.
2. Restarting Windows service `MySQL80` was denied because the current account could not open the service. Java server restart and DB persistence were verified; MySQL service restart/outage was not.
3. No second LAN machine or Wireshark/tshark command was available for a packet capture.
4. No LLM API key was configured, so provider behavior is covered by mock tests only.
5. TCP load smoke is PING/PONG only and does not estimate chat throughput or database/AI capacity.
