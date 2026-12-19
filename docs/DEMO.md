# Smart Chat Room: slide source and 3-minute recording plan

Open [`slides.pptx`](slides.pptx) for the editable six-slide deck or [`slides.html`](slides.html) for the offline, keyboard-navigable version. This Markdown file holds speaker cues and the recording script. No MP4 was recorded: the Windows UI capture helper could not start and no ffmpeg renderer is installed.

## Slide 1 — Smart Chat Room

### Real-time messaging over TCP and WebSocket

Network Programming project · Java 21 · MySQL · FastAPI

**Presenter cue:** Introduce the project as a shared chat core used by a Java CLI and a browser client.

## Slide 2 — TCP and WebSocket use one chat core

```mermaid
flowchart LR
  CLI[Java CLI] --> TCP[TCP / NDJSON]
  WEB[Browser client] --> WS[WebSocket]
  TCP --> CORE[ChatService]
  WS --> CORE
  CORE --> DB[(MySQL)]
  CORE --> AI[FastAPI moderation]
  CORE --> UDP[UDP monitor]
```

- TCP uses NDJSON to frame each request.
- The browser uses WebSocket because browser code cannot open a raw TCP socket.
- Both adapters call the same `ChatService` authorization and persistence rules.

**Presenter cue:** Explain that TCP is a byte stream, while the shared core keeps room rules consistent across transports.

## Slide 3 — The server commits a message before it sends success

1. The server checks the session, room membership, message size and rate limit.
2. FastAPI scores the text asynchronously.
3. MySQL records the moderation result.
4. The server ACKs and broadcasts accepted text. It returns an error for blocked text.

Blocked rows stay in audit storage and do not appear in HISTORY.

**Presenter cue:** Show the sequence diagram in `REPORT.md`. Describe `ACCEPTED`, `BLOCKED` and `DEGRADED` as distinct stored outcomes.

## Slide 4 — The classifier reached 0.7688 F1 on English test data

| Measure | Test result |
|---|---:|
| Accuracy | 0.9578 |
| Precision | 0.8085 |
| Recall | 0.7328 |
| F1 | 0.7688 |

TF-IDF word n-grams feed a Logistic Regression classifier. Validation data selected threshold 0.693553.

**Presenter cue:** These results describe the held-out Jigsaw English toxic-comment corpus. They do not show Vietnamese moderation quality.

## Slide 5 — Fifty concurrent loopback clients returned PONG

| Clients in one wave | Successful replies | p50 | p95 |
|---:|---:|---:|---:|
| 5 | 5/5 | 20.74 ms | 23.92 ms |
| 10 | 10/10 | 17.47 ms | 26.66 ms |
| 20 | 20/20 | 23.57 ms | 33.20 ms |
| 50 | 50/50 | 36.98 ms | 55.55 ms |

The latest run sends one warm-up PING, then measures connect-to-PONG time. It does not measure chat, WebSocket, database writes or AI inference.

**Presenter cue:** Report the latest local transport smoke run, not a capacity promise.

## Slide 6 — Browser and MySQL service checks remain blocked

- The Java server restarted and returned persisted HISTORY from MySQL.
- The UDP monitor reported `UNREACHABLE` after 15 seconds without a valid heartbeat.
- Browser access policy blocked UI control. Windows denied permission to restart MySQL80.
- No second LAN machine, packet capture tool, LLM API key or MP4 capture was available.

**Presenter cue:** Separate verified implementation, automated tests and manual checks. Do not claim a browser, LAN or MySQL service restart passed.

## Three-minute recording script

| Time | Show | Narration |
|---|---|---|
| 0:00–0:20 | Title slide and README | “Smart Chat Room connects a Java command-line client and a browser client to one chat service. It stores messages in MySQL and calls FastAPI for moderation.” |
| 0:20–0:45 | Architecture diagram | “TCP uses NDJSON framing. The browser uses WebSocket. Both transports share the same room and authorization code.” |
| 0:45–1:15 | Service consoles and app, when browser access is available | “The demo starts the database, moderation service, UDP monitor and Java server. Users register, sign in and join a room.” |
| 1:15–1:50 | Clean and synthetic toxic message results | “A clean sample is recorded as ACCEPTED. The toxic sample is stored as a BLOCKED audit row, produces an error, and stays out of room history.” |
| 1:50–2:20 | Model metric table and TCP load table | “The model reached F1 0.7688 on held-out English data. A local PING/PONG smoke handled 50 simultaneous clients. That run excludes chat, AI and database work.” |
| 2:20–2:45 | UDP monitor output | “After heartbeat silence, the monitor reports UNREACHABLE at 15 seconds. A restarted server sends a new identifier.” |
| 2:45–3:00 | Limitations slide | “Browser visual testing, a MySQL service restart, LAN capture and an external LLM call remain unverified. The report records each limit.” |

For an actual recording, use only demo accounts and synthetic chat text. Keep `.env`, API keys, personal chat and database credentials off screen.

## Defense questions

1. **Why does TCP need NDJSON framing?** TCP does not preserve application message boundaries. A newline-delimited JSON frame lets the server parse requests while enforcing a maximum frame size.
2. **Why use WebSocket in the browser?** Browser JavaScript cannot create a raw TCP socket. WebSocket supports two-way messages after an HTTP upgrade.
3. **Why share `ChatService`?** Both adapters reuse the same authentication, membership and persistence decisions.
4. **Why commit before ACK?** A client should not see success for a message the database failed to store.
5. **How does the server handle a slow client?** A bounded outbound queue closes a connection when the queue fills, keeping memory use bounded.
6. **What does `DEGRADED` mean?** Moderation failed, and limited local rules allowed the message. It is not an ML decision.
7. **What does the F1 score establish?** It describes the English held-out corpus at the chosen threshold. It does not establish moderation quality on Vietnamese chat.
8. **What does UDP `UNREACHABLE` mean?** The monitor has not received a valid heartbeat for 15 seconds. Packet loss can cause this result even if the server is still running.
9. **How does the service authorize room access?** It derives identity from the authenticated connection and checks persisted membership plus active subscription.
10. **Why is there no live LLM result in the report?** No provider API key was configured. Mock HTTP tests cover provider errors and delayed responses.
11. **How does web reconnect work?** The page retries with backoff, re-authenticates from in-memory credentials, rejoins the active room and merges history by message ID.
12. **What is needed before real deployment?** TLS/WSS, least-privilege database credentials and a reviewed policy for sending chat text to an external provider.
