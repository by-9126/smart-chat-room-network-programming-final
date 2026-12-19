# Smart Chat Room

Đồ án Lập trình mạng (VKU) – chat thời gian thực qua TCP/WebSocket, JDBC/MySQL, dịch vụ AI qua HTTP.
Tài liệu thiết kế nằm ở `../.agent/` (PROJECT_PLAN, ARCHITECTURE, PROTOCOL, DATABASE, TASKS).

## Trạng thái (cập nhật cuối mỗi ngày)

| Ngày | Trạng thái |
|---|---|
| 1 | D1.1–D1.4 xong và đã test (xem log bên dưới) |
| 2 | Server restart + HISTORY đã xác nhận; browser UI và MySQL service restart còn bị chặn bởi môi trường/quyền dịch vụ |
| 3 | UI, model và FastAPI triển khai; model metrics lưu tại `ai-service/metrics.json` |
| 4 | Moderation async + fallback + UDP đã triển khai; live Java ↔ FastAPI ↔ MySQL pass; monitor xác nhận timeout 15 giây |
| 5 | Bot, summary, translation, OpenAI/Gemini adapters; Java `mvn test` 68/68 và Python pytest 11/11 pass. Provider thật cần API key. |
| 6 | TCP load smoke 5/10/20/50 clients pass; reconnect web và backpressure được bổ sung; LAN/Wireshark và DB service outage còn giới hạn môi trường |
| 7 | Report, HTML and PPTX slide decks, plus speaker script, are in `docs/`; MP4 capture remains pending |

### Trạng thái và giới hạn (Ngày 2)
- Đăng ký/đăng nhập BCrypt cost 12, giới hạn rate, session theo connection, tạo/tham gia/rời phòng, lưu CHAT trước ACK, history phân trang và quyền membership đã nối JDBC.
- Mặc định giới hạn đăng nhập 5 lần/phút/IP, đăng ký 3 lần/phút/IP; các giới hạn test được inject riêng, không ảnh hưởng cấu hình chạy thật.
- TCP và WebSocket dùng chung ChatService; static HTTP phục vụ `web/`. Web client hiện là smoke client cho register/login, phòng và chat/lịch sử; UI hoàn chỉnh thuộc D3.1.
- AI và UDP thuộc ngày sau. TCP smoke, persistence và HISTORY sau khi restart Java server đã pass với MySQL thật; WebSocket shared-core có integration test. Browser UI chưa xác minh vì browser access host báo unavailable và Windows browser policy từ chối điều khiển. Restart MySQL80 không thực hiện được vì quyền hiện tại không mở được service; xem D2.4/T02/T05.
- Backpressure được test bằng outbound queue đầy; TCP PING/PONG load smoke đo 5/10/20/50 client trên loopback. Đây không phải load test CHAT/AI/DB hay LAN.
- DB kết nối `sslMode=DISABLED` vì MySQL chạy loopback; triển khai thật cần TLS.

## Yêu cầu
- JDK 25 LTS, MySQL 8, Python 3.12. Maven bản portable nằm ở `tools/` (không commit; tải lại từ Maven Central nếu thiếu: `apache-maven-3.9.9-bin.zip`).
- Sao chép `.env.example` → `.env` và điền `DB_PASSWORD`.

- Các script PowerShell ưu tiên JDK 25 trong `tools/jdk-25` hoặc thư mục có số phiên bản như `tools/jdk-25.0.5.1`. Nếu thiếu, script dùng `JAVA_HOME` rồi mới tìm `javac` trên `PATH`.

### Clone sạch và chạy lại
1. Cài JDK 25 LTS, MySQL 8, Python 3.12 và Maven 3.9.9; nếu dùng script repo, đặt Maven tại `tools/apache-maven-3.9.9/`.
2. `git clone` repo rồi vào `smart-chat`; sao chép `.env.example` thành `.env`, chỉnh `DB_URL`, `DB_USER`, `DB_PASSWORD` cho MySQL local. Không commit `.env`.
3. Chạy `scripts/test.ps1` (DAO tests cần MySQL), sau đó `scripts/build.ps1`.
4. Trong `ai-service`, cài `requirements.txt`, tải dataset hợp lệ và chạy `train_model.py`; model/data nằm local và bị ignore.
5. Mở ba PowerShell riêng để chạy monitor, AI service và Java server; mở `http://127.0.0.1:8080`.

Rebuild the editable presentation with `python scripts/create-slides.py` (Python standard library only).
## Chạy (PowerShell, tại thư mục này)
```powershell
.\scripts\test.ps1        # Java tests; DaoTest cần MySQL smart_chat_test
.\scripts\build.ps1       # mvn package -> target/classes + target/lib
.\scripts\load-smoke.ps1  # TCP PING/PONG waves 5/10/20/50; server phải đang chạy
.\scripts\run-server.ps1  # TCP :9000, tự tạo DB/bảng theo database/schema.sql
.\scripts\run-ai-service.ps1 # FastAPI :5000, cần model đã train
.\scripts\run-udp-monitor.ps1 # UDP monitor :9001
.\scripts\run-cli.ps1     # TCP CLI
```
Lệnh CLI: `/register user pass`, `/auth user pass`, `/rooms`, `/create name`, `/join id`, `/room id`, `/history`, `/leave`, `/ping`, `/quit`; dòng khác gửi CHAT tới phòng hiện tại.

## Cấu hình (.env hoặc biến môi trường)
`TCP_PORT=9000`, `TCP_BIND=127.0.0.1` (đặt `0.0.0.0` khi demo LAN), `TCP_MAX_CONNECTIONS=50`, `TCP_WORKER_THREADS=64`,
`WS_PORT=8081`, `WEB_PORT=8080`, `WS_ALLOWED_ORIGINS` (comma-separated), `AI_BASE_URL=http://127.0.0.1:5000`,
`AI_MODERATION_TIMEOUT_MS=2000`, `AI_MAX_IN_FLIGHT=32`, `CHAT_MESSAGE_QUEUE_CAPACITY=128`,
`LLM_PROVIDER=openai|gemini`, `LLM_MODEL`, `LLM_API_KEY`, `LLM_BASE_URL` (tùy chọn), `LLM_TIMEOUT_SECONDS=20`, `LLM_MAX_IN_FLIGHT=8`,
`UDP_MONITOR_HOST=127.0.0.1`, `UDP_MONITOR_PORT=9001`, `HEARTBEAT_INTERVAL_MS=5000`, `HEARTBEAT_TIMEOUT_MS=15000`, `DB_URL`, `DB_USER`, `DB_PASSWORD`.

Mở `http://127.0.0.1:8080` cho UI chat. Đăng ký tài khoản với username 3–32 ký tự `a-z`, `0-9`, `_` và mật khẩu 8–64 byte UTF-8. Tạo phòng hoặc join phòng rồi gửi tin. UI hiển thị lịch sử phân trang, tin live và danh sách online (poll 15 giây); khi socket đóng, web tự kết nối lại, AUTH/JOIN và merge HISTORY theo `messageId`.

### AI moderation (ngày 3)

```powershell
cd ai-service
python -m pip install -r requirements.txt
python download_dataset.py
python train_model.py
python -m uvicorn app:app --host 127.0.0.1 --port 5000
python -m pytest -p no:cacheprovider tests -q
```

Dataset và model nằm trong các thư mục git-ignored. Training ghi `ai-service/metrics.json`; dữ liệu nguồn và license được mô tả trong [ai-service/DATASET.md](ai-service/DATASET.md). `/health` và `POST /api/moderate` chỉ sẵn sàng nếu model đã được huấn luyện; service không giả định model hoặc score dự phòng.

### Moderation và UDP monitor (ngày 4)

Java gọi `/api/moderate` bằng `HttpClient.sendAsync`, timeout mặc định 2 giây và giới hạn 32 request đang chờ. Tin nhắn được xếp FIFO theo phòng trong hàng đợi giới hạn; ACK và MESSAGE chỉ gửi sau khi DB ghi xong. Model trả toxic hoặc local fallback trúng từ khóa cấu hình / từ ba URL trở lên thì lưu `BLOCKED` (không broadcast); fallback sạch lưu `DEGRADED`, phát tin và gửi SYSTEM notice riêng cho người gửi. Nếu hàng đợi moderation quá tải, trả `SERVER_BUSY`; khi DB lỗi không ACK/broadcast.

Fallback có phạm vi hẹp, không tương đương model tiếng Anh và không chứng minh chất lượng moderation tiếng Việt. `MODERATION_BLOCKED_TERMS` nhận danh sách từ khóa cách nhau bằng dấu phẩy; mặc định để trống. Fallback cũng chặn từ 3 URL có scheme `http://` hoặc `https://` trở lên. Rate limit chat mặc định 5 tin/10 giây/user.

AiClient ghim HTTP/1.1 để giữ JSON request body tương thích Uvicorn/h11; integration smoke đã xác nhận request thật trả 200 và moderation source ML. Chạy monitor trước bằng `scripts/run-udp-monitor.ps1`, sau đó chạy Java server. Server gửi JSON HEARTBEAT unicast mỗi 5 giây tới `UDP_MONITOR_HOST:UDP_MONITOR_PORT` với serverId riêng theo lần chạy, seq và counters; datagram tối đa 1200 byte, không chứa nội dung chat. Monitor báo `UNREACHABLE` sau 15 giây không nhận heartbeat hợp lệ. UDP không có ACK; mất gói có thể tạo sequence gap.

### Bot, tóm tắt và dịch (ngày 5)

Python đọc `LLM_PROVIDER`, `LLM_MODEL`, `LLM_API_KEY`, `LLM_BASE_URL` và timeout từ process environment hoặc chỉ các dòng `LLM_*` trong file `.env` ở project root. Environment thật được ưu tiên. Không cần key để chạy moderation; `/api/bot`, `/api/summary`, `/api/translate` trả `LLM_NOT_CONFIGURED` nếu thiếu cấu hình. Provider adapters dùng HTTP async, giữ key trong header, không log body/provider error.

Gửi `@bot câu hỏi` trong CHAT để nhận BOT reply được lưu thành message rồi broadcast khi hoàn tất; pipeline chat thường không chờ LLM. `/summary` trong CLI hoặc nút Tóm tắt trên web gửi tối đa 30 tin hợp lệ gần nhất và trả kết quả riêng cho requester. `/translate messageId vi|en` hoặc nút Dịch trả bản dịch riêng, không sửa nội dung gốc. LLM input bị giới hạn kích thước, nội dung chat được đánh dấu là dữ liệu không đáng tin trong prompt; mỗi user được tối đa 3 yêu cầu AI/phút, provider overload/timeout/invalid response có mã lỗi riêng.

## Cấu trúc mã nguồn (một module Maven)
| Gói | Vai trò |
|---|---|
| `protocol` | `Envelope`, `MessageType`, `JsonCodec` (parse strict, Gson), `FrameReader` (NDJSON, giới hạn 16 KiB) |
| `transport.tcp` | `TcpServer` (accept + thread pool giới hạn, SERVER_BUSY), `TcpClientHandler` (reader + writer tuần tự, hàng đợi gửi 128) |
| `core` | `ChatService`, `RoomService`, `RoomSerialQueue`, `SessionRegistry`, `BroadcastManager`, `ClientConnection` dùng chung TCP/WS |
| `ai` / `transport.udp` | `AiClient` bất đồng bộ có giới hạn tải; `UdpHeartbeatSender` và CLI `UdpMonitor` |
| `dao` | `ConnectionFactory`, `SchemaInitializer`, `UserDao`, `RoomDao`, `MessageDao` |
| `transport.ws` / `transport.http` | Java-WebSocket adapter và JDK static file server |
| `cli` / `web` | TCP CLI và giao diện chat responsive |
| `ai-service` | Dataset downloader, TF-IDF + Logistic Regression training, FastAPI moderation + LLM adapters |

## Nhật ký Ngày 1
- Làm theo `.agent/TASKS.md` (Maven, protocol v1, schema 4 bảng). Bản Ngày 1 đầu tiên (flat JSON, SHA-256+salt, cổng 9999) **không tương thích** tài liệu nên đã thay; mã cũ còn ở `../SmartChatRoom/` (không dùng nữa, có thể xóa).
- Bảng cũ `users`/`messages` trong `smart_chat_db` (schema cũ, chỉ có 2 user test) được đổi tên thành `legacy_d1_users`/`legacy_d1_messages` để schema mới tạo được; không mất dữ liệu.
- Kết quả `mvn test`: **47 test, 0 lỗi** (FrameReader 10, JsonCodec 13, DAO 13 trên MySQL thật, TCP 11).
- Smoke thủ công với server thật (`run-server.ps1`) và hai client TCP thô: AUTH → CHAT → cả hai nhận MESSAGE (tiếng Việt/emoji/dấu nháy nguyên vẹn), JSON hỏng trả `INVALID_JSON` và kết nối vẫn sống, PING→PONG.
- Lưu ý môi trường: Java trong sandbox của công cụ bị treo trên máy này nên build/test chạy ngoài sandbox.

## Nhật ký Ngày 2
- Thay auth/phòng giả bằng BCrypt + UserDao, RoomService/RoomDao; CHAT được lưu trước ACK/broadcast; HISTORY yêu cầu membership và chỉ đọc tin ACCEPTED/DEGRADED.
- Thêm WebSocket adapter giới hạn frame 16 KiB, allowlist Origin, static HTTP và browser smoke client; cập nhật CLI lệnh đăng ký, đăng nhập, list/create/join/history.
- `mvn test`: 50/50 pass ban đầu (DaoTest dùng MySQL thật; transport tests dùng DAO doubles). Sau đó TCP smoke với DB test thật xác nhận register/auth/create/chat sạch + chat độc; HISTORY sau restart Java còn tin sạch và loại tin BLOCKED. Browser UI/CLI ↔ Web chưa xác minh do browser host/policy; restart MySQL80 bị chặn bởi quyền mở service. D2.4 vẫn partial cho các mục này.

## Nhật ký Ngày 3
- Làm lại giao diện chat thành room rail, conversation canvas và danh sách online; hỗ trợ login/register, create/join/leave, history cũ hơn, live messages, online polling 15 giây, logout, error feedback và hiển thị text bằng `textContent`.
- Nguồn dùng để huấn luyện: Jigsaw Toxic Comment Classification English, CC0 dataset; comments bắt nguồn từ Wikipedia talk pages (CC BY-SA 3.0). Download local, ghi SHA-256; không commit raw corpus. Vietnamese corpus candidates được rà nhưng yêu cầu research-only/gated hoặc điều khoản upstream chưa rõ nên không đưa vào train.
- Dataset thực tế sau loại 258 dòng trùng/159,571 dòng nguồn: 159,313 mẫu, clean 144,066 / toxic 15,247. Stratified split 111,519/23,897/23,897. Validation chọn threshold 0.693553 (F1 0.7798); test một lần: Accuracy 0.9578, Precision 0.8085, Recall 0.7328, F1 0.7688, confusion matrix `[[21213,397],[611,1676]]`. Xem `ai-service/metrics.json`; chỉ áp dụng cho corpus English Wikipedia, không đại diện hiệu năng moderation tiếng Việt.
- FastAPI startup load model, `/health`, `/api/moderate`; ngày 3 chạy `pytest` 4/4, gồm inference artifact local. `node --check web/app.js` và `py_compile` pass. Browser UI visual test còn pending; Java moderation integration được xác minh ở ngày 4.

## Nhật ký Ngày 4
- Thêm Java `AiClient` dùng `sendAsync`, connect/request timeout, schema/range validation và semaphore giới hạn concurrency. CHAT, JOIN và LEAVE đi qua bounded FIFO theo phòng; DB work chạy worker pool giới hạn. CHAT xác thực membership trước và sau AI, ghi ACCEPTED/BLOCKED/DEGRADED cùng source/score, sau đó mới ACK/broadcast. BLOCKED chỉ lưu audit, fallback sạch báo SYSTEM riêng requester; overload trả SERVER_BUSY. Thêm chat rate limit mặc định 5/10 giây.
- Thêm local fallback: configured terms và 3+ URL bị chặn; tin không khớp lưu DEGRADED. Đây là kiểm tra dự phòng giới hạn, không thay thế hiệu năng ML. UI hiện SYSTEM notice.
- Thêm UDP heartbeat sender mỗi 5 giây, serverId duy nhất mỗi lần khởi động, sequence, connection/online/room/message counters; monitor bỏ packet sai/duplicate/out-of-order, ghi sequence gap và báo UNREACHABLE sau timeout mặc định 15 giây. `scripts/run-udp-monitor.ps1` chạy listener.
- `scripts/test.ps1`: **68 tests, 0 failures/errors** (có test AI HTTP thành công/timeout/schema, moderation/fallback/DB failure, queue tuần tự/backpressure, heartbeat packet/sequence/timeout). Live Java → FastAPI/model → MySQL pass; clean `ACCEPTED/ML`, toxic `BLOCKED/ML`, blocked không xuất hiện trong HISTORY kể cả sau restart Java. UDP monitor báo UNREACHABLE sau 15 giây; sau đó nhận serverId mới.

## Nhật ký Ngày 5
- Thêm async provider adapter OpenAI Chat Completions và Gemini Generate Content trong `ai-service/llm.py`, secret đọc từ environment hoặc root `.env` bị ignore; key gửi qua header. Timeout/connection/429/provider schema lỗi được ánh xạ thành response 503/504/429/502 mà không trả chi tiết upstream.
- FastAPI có `/api/bot`, `/api/summary` (1–30 tin, tổng prompt tối đa 12,000 ký tự) và `/api/translate` (`vi`/`en`); tất cả request strict, response `{text}`, và endpoint báo 503 rõ ràng nếu chưa cấu hình provider.
- Java dùng AiClient bất đồng bộ và quota riêng cho LLM; `@bot` trigger sau khi tin user được ghi, bot reply `BOT/ACCEPTED` được persist rồi broadcast. Bot chậm không giữ room lane. Summary lấy tối đa 30 tin visible và dịch theo message ID/room; kết quả riêng requester, membership xác minh lại trước khi trả. Web có dialog summary và bản dịch riêng dưới tin gốc; CLI có `/summary`, `/translate`.
- `scripts/test.ps1`: **68/68 pass**; `python -m pytest -p no:cacheprovider ai-service/tests -q`: **11/11 pass**; `node --check web/app.js` pass. Provider dùng mock HTTP trong tests; chưa gọi provider thật vì chưa có API key được cấu hình.

## Nhật ký Ngày 6
- Thêm web reconnect với exponential backoff có giới hạn; khi kết nối lại, UI AUTH/JOIN phòng cũ, merge HISTORY theo messageId và giữ credentials trong bộ nhớ tab. UI syntax pass; browser manual test còn pending do browser policy.
- Thêm regression test non-member không đọc HISTORY/SUMMARY/TRANSLATE và assistant không nhận nội dung từ phòng trái phép; thêm test outbound queue đầy đóng client chậm.
- `scripts/load-smoke.ps1` runs loopback TCP PING/PONG waves of 5/10/20/50. 170/170 clients passed across two runs; latest p95 values: 23.92/26.66/33.20/55.55 ms. This does not measure chat/AI/MySQL. Java suite 68/68; Python suite 11/11.
- Restart Java giữ HISTORY, DB failure được test qua DAO SQLException. Restart/outage MySQL80 bị Windows từ chối quyền service; chưa có LAN máy thứ hai và tshark/Wireshark CLI không hiện diện để capture.

## Nhật ký Ngày 7
- Thêm `docs/REPORT.md` với architecture, ERD, sequence, test/model/load metrics, CLO mapping và giới hạn; `docs/slides.html` là deck HTML chạy offline; `docs/DEMO.md` có speaker cues, script 3 phút và câu hỏi vấn đáp.
- README has a clean-clone quickstart and pinned Maven/Python dependency versions; `.env.example` includes loopback bind addresses. `scripts/create-slides.py` creates the editable PPTX without third-party packages. MP4 remains unrecorded because the Windows UI capture helper did not start.
