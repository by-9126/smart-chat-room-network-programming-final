# Smart Chat Room — Architecture

> Quyết định kỹ thuật áp dụng cho MVP 7 ngày. Các tên class là hợp đồng đề xuất; không khẳng định đã có code.

## 1. Kiến trúc tổng thể
```mermaid
flowchart TD
  CLI[Java CLI] -->|TCP NDJSON :9000| TCP[TCP Handler]
  WEB[Browser] -->|WebSocket :8081| WS[WebSocket Handler]
  WEB -->|HTTP :8080| STATIC[Static Web Server]
  TCP --> CORE[Shared Chat Core]
  WS --> CORE
  CORE --> DAO[JDBC DAO]
  DAO --> DB[(MySQL :3306)]
  CORE -->|Async HTTP :5000| AI[Python FastAPI]
  AI --> ML[TF-IDF + Logistic Regression]
  AI -->|HTTPS| LLM[LLM Provider]
  CORE --> UDP[UDP Heartbeat Sender]
  UDP -->|UDP :9001| MON[Java CLI Monitor]
```
Smart Chat dùng JDK 25 LTS. TCP, WebSocket và HTTP tĩnh chạy chung một tiến trình Java. Các script PowerShell ưu tiên JDK 25 trong `tools/`, sau đó dùng `JAVA_HOME` hoặc `javac` trên PATH. Python chạy process riêng. Hai transport dùng chung core, không bridge WebSocket sang một TCP connection giả. UDP monitor là công cụ riêng, không dùng UDP truyền nội dung chat. Các cổng cấu hình được. MySQL và AI bind loopback theo mặc định; TCP/WebSocket/HTTP chỉ mở LAN khi cần demo.

## 2. Cấu trúc repository đề xuất
```text
smart-chat/
  pom.xml
  server/src/main/java/com/smartchat/
    Main.java
    config/Config.java
    transport/tcp/TcpServer.java
    transport/tcp/TcpClientHandler.java
    transport/ws/WebSocketServerAdapter.java
    transport/http/StaticWebServer.java
    transport/udp/HeartbeatSender.java
    protocol/Envelope.java
    protocol/MessageType.java
    protocol/JsonCodec.java
    core/ChatService.java
    core/SessionRegistry.java
    core/RoomService.java
    core/BroadcastManager.java
    core/ClientConnection.java
    dao/UserDao.java
    dao/RoomDao.java
    dao/MessageDao.java
    dao/ConnectionFactory.java
    security/PasswordHasher.java
    security/RateLimiter.java
    ai/AiClient.java
  cli/src/main/java/com/smartchat/cli/ChatClient.java
  cli/src/main/java/com/smartchat/cli/UdpMonitor.java
  web/index.html
  web/style.css
  web/app.js
  ai-service/app.py
  ai-service/train_model.py
  ai-service/requirements.txt
  ai-service/models/
  ai-service/tests/
  database/schema.sql
  docs/ (5 tài liệu này)
  tests/ (integration/load scripts)
  .env.example
  .gitignore
  README.md
```
Maven multi-module server/cli là lựa chọn đề xuất; có thể dùng một module với nhiều entrypoint nếu tiết kiệm thời gian. Không tạo thêm framework hoặc tầng abstraction không có nhu cầu.

## 3. Trách nhiệm module
| Module | Trách nhiệm |
|---|---|
| Transport | Nhận frame/line, decode, gắn connection ID, chuyển core; không tự xử lý nghiệp vụ |
| ChatService | Validate, auth, authorization, command routing, moderation, persist, broadcast |
| SessionRegistry | Ánh xạ connection → user; chỉ phiên đã xác thực mới gửi tin; nhiều kết nối/user được phép |
| RoomService | Membership, active subscriptions, tạo/rời/tham gia phòng |
| BroadcastManager | Gửi event tới kết nối đã subscribe đúng phòng; snapshot recipients; cô lập lỗi từng client |
| DAO | PreparedStatement, transaction, try-with-resources |
| AiClient | HTTP async, timeout, validate response, fallback |
| FastAPI | Load model một lần khi startup, inference, LLM adapter và cấu hình secret |
| Web/CLI | Hiển thị, gửi command, xử lý lỗi; không quyết định authorization |

### Giao diện web

`web/index.html` chứa biểu mẫu tài khoản, khung chat và SVG nội bộ. `web/style.css` định nghĩa màu, kiểu chữ và bố cục responsive. Màn hình rộng có ba cột gồm phòng, hội thoại và thành viên. Từ 1050 px trở xuống, danh sách thành viên chuyển xuống dưới. Từ 780 px trở xuống, danh sách phòng nằm ngang phía trên hội thoại. `web/app.js` quản lý trạng thái phiên, chuyển phòng, đồng bộ lịch sử và hiển thị nội dung bằng `textContent`. Dùng HTML/CSS/JavaScript thuần, không cần bước build frontend.

## 4. Concurrency và backpressure
- TCP accept loop riêng; fixed pool 64 worker mặc định để đọc TCP blocking, giới hạn 50 TCP connections cho demo; từ chối vượt giới hạn và đóng socket. Không để hàng chờ vô hạn. WebSocket thư viện quản lý I/O riêng; callback chỉ validate sơ bộ và enqueue.
- Message executor bounded (ví dụ 4 worker, queue 128). Dùng serial queue theo phòng cho CHAT để giữ thứ tự xử lý chat thường; không chặn worker chờ LLM. Có thể dùng CompletableFuture chain theo room, giới hạn backlog. Khi quá tải trả SERVER_BUSY.
- Outbound queue bounded per connection (ví dụ 128 events); writer riêng được tuần tự hóa, không ghi xen kẽ byte lên cùng TCP socket; disconnect client chậm khi đầy queue. Không giữ lock toàn cục khi I/O hoặc broadcast.
- Java dùng bounded workers 4 / queue 128 theo mặc định; moderation HTTP `sendAsync` timeout 2s, tối đa 32 request in-flight; LLM timeout 25s, tối đa 8 in-flight; connect timeout 2s. Bot/summary/translate bất đồng bộ; mỗi user tối đa 3 yêu cầu/phút. LLM có semaphore riêng để bot chậm không chiếm slot moderation. Bot pipeline persist BOT rồi broadcast khi hoàn tất, không giữ room serial lane trong lúc chờ LLM.
- Không chia sẻ JDBC Connection giữa threads. Dùng connection riêng theo operation hoặc pool nếu thực sự cần. Dùng concurrent collections và cleanup idempotent.
- Message ID DB là thứ tự hiển thị canonical; bot trả về sau, không chặn chat tiếp theo. History và event live deduplicate bằng messageId. Không hứa exactly-once delivery; MVP không tự resend CHAT khi kết quả chưa rõ.

## 5. Luồng chat
```mermaid
sequenceDiagram
  participant C as Client
  participant T as Transport
  participant S as Chat Core
  participant A as AI Service
  participant D as MySQL
  C->>T: CHAT(requestId, roomId, content)
  T->>S: Connection + parsed envelope
  S->>S: Auth, membership, rate/size checks
  S->>A: POST /api/moderate (async)
  A-->>S: is_toxic, confidence
  alt blocked
    S->>D: Insert BLOCKED audit record
    S-->>C: ERROR MESSAGE_BLOCKED
  else accepted
    S->>D: Insert ACCEPTED message
    S-->>C: ACK with messageId
    S-->>T: MESSAGE event to room
    opt @bot command
      S->>A: POST /api/bot (async)
      A-->>S: reply
      S->>D: Insert BOT message
      S-->>T: MESSAGE event to room
    end
  end
```
Nếu DB insert thất bại, không ACK thành công và không broadcast. Kiểm tra membership lại trước khi trả dữ liệu AI riêng. Bot chỉ trigger từ CHAT của user đã được duyệt, không trigger từ BOT/SYSTEM. Dịch và summary trả riêng, không lưu mặc định; chỉ gửi nội dung cần thiết sang LLM. Thông báo trước cho người dùng rằng dữ liệu được gửi tới dịch vụ AI ngoài; demo dùng dữ liệu giả lập, không nhạy cảm.

## 6. Failure policy và bảo mật
| Lỗi | Hành vi |
|---|---|
| JSON sai, frame quá lớn | ERROR hoặc đóng connection nếu không thể parse an toàn |
| Moderation timeout/down | Local rule check URL spam, từ khóa cấu hình, rate limit; nếu pass lưu DEGRADED và báo riêng người gửi; nếu fail chặn; không giả kết quả ML |
| LLM lỗi | ERROR AI_UNAVAILABLE riêng cho requester; chat thường tiếp tục |
| DB lỗi | Từ chối write, không broadcast; log mã lỗi đã loại secret |
| Mất kết nối | Cleanup session/subscription/socket; cập nhật online |
| Client chậm | Giới hạn queue, disconnect và cho phép reconnect |
| UDP mất gói | Monitor báo unreachable sau 15s; không khẳng định server đã chết |

BCrypt (cost 12 là giá trị khởi đầu, đo trên máy), không lưu mật khẩu plaintext; không log mật khẩu/key. API key chỉ ở Python env; `.env` không tự được Java đọc, cần export hoặc loader rõ ràng. DB user quyền tối thiểu. Kiểm tra Origin WebSocket theo allowlist, UI dùng textContent, giới hạn input, không tin sender do client gửi. TCP/ws plaintext chỉ dùng localhost/LAN tin cậy với tài khoản demo; triển khai thực tế cần TLS/WSS/HTTPS. Không đưa secret/dataset nhạy cảm lên Git.

## 7. Cấu hình dự kiến
`TCP_PORT=9000`, `WS_PORT=8081`, `WEB_PORT=8080`, `UDP_MONITOR_HOST=127.0.0.1`, `UDP_MONITOR_PORT=9001`, `AI_BASE_URL=http://127.0.0.1:5000`, `DB_URL`, `DB_USER`, `DB_PASSWORD`, `LLM_PROVIDER`, `LLM_MODEL`, `LLM_API_KEY`, `MODERATION_THRESHOLD`. Threshold xác định từ validation, không coi 0.5 là tối ưu mặc định. Cổng và địa chỉ phải khớp README.

Xem [PROTOCOL.md](PROTOCOL.md) và [DATABASE.md](DATABASE.md) để triển khai chi tiết.
