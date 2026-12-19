# Smart Chat Room — Network Protocol v1

## 1. Transport
| Kênh | Port mặc định | Format |
|---|---:|---|
| TCP | 9000 | UTF-8 NDJSON, mỗi JSON object kết thúc LF (`\n`) |
| WebSocket | 8081 | Một JSON object trên mỗi text message |
| HTTP static | 8080 | HTML/CSS/JS |
| HTTP AI | 5000 | JSON REST |
| UDP monitor | 9001 | Một JSON object trên mỗi datagram |

TCP là byte stream, không đảm bảo một lần read tương ứng một message. Parser phải xử lý frame bị chia/gộp, giới hạn frame trước khi cấp phát bộ nhớ lớn; không dùng readLine không giới hạn. Giới hạn frame request 16 KiB UTF-8; content chat tối đa 4 KiB UTF-8; history response có thể tới 256 KiB, phân trang nếu vượt. WebSocket chỉ nhận text, giới hạn kích thước tương ứng. JSON malformed bị từ chối. Timestamp UTC ISO 8601. Protocol version 1.

## 2. Envelope
Request mẫu:
```json
{"v":1,"type":"CHAT","requestId":"req-001","roomId":1,"payload":{"content":"Xin chào!"}}
```
Response thành công:
```json
{"v":1,"type":"ACK","requestId":"req-001","roomId":1,"payload":{"messageId":42},"timestamp":"2026-12-11T10:00:00Z"}
```
Server event:
```json
{"v":1,"type":"MESSAGE","roomId":1,"payload":{"messageId":42,"senderId":7,"senderName":"demo","messageType":"USER","content":"Xin chào!","status":"ACCEPTED","createdAt":"2026-12-11T10:00:00Z"},"timestamp":"2026-12-11T10:00:00Z"}
```
`requestId` bắt buộc với request, duy nhất trong các request đang chờ của connection (UUID khuyến nghị); response tương ứng echo ID. Event tự phát không có requestId. roomId bắt buộc khi command gắn phòng. Không nhận senderId/senderName do client tự khai báo; server derive từ session. Unknown type/version trả lỗi. Các ví dụ chỉ minh họa.

## 3. Command contract
| Request type | Payload | Response / side effect |
|---|---|---|
| REGISTER | username, password | ACK (không tự login) |
| AUTH | username, password | ACK {userId, username}; gắn session |
| LIST_ROOMS | {} | ROOMS {rooms:[{roomId,name}]} |
| CREATE_ROOM | name | ACK {roomId}; creator tự join |
| JOIN_ROOM | {} + roomId | ACK; subscribe, thêm membership nếu chưa có |
| LEAVE_ROOM | {} + roomId | ACK; unsubscribe, xóa membership |
| CHAT | content + roomId | ACK {messageId}; MESSAGE event hoặc ERROR |
| HISTORY | limit (1–30), beforeId tùy chọn + roomId | HISTORY {messages,hasMore,nextBeforeId} |
| ONLINE_USERS | {} + roomId | ONLINE_USERS {users:[{userId,username}]} |
| TRANSLATE | messageId,targetLanguage (`vi`/`en`) + roomId | TRANSLATION {messageId,targetLanguage,text} |
| SUMMARY | {} + roomId | SUMMARY_RESULT {text} |
| PING | {} | PONG |
| LOGOUT | {} | ACK; clear session và subscriptions |

Server events: MESSAGE, ONLINE_USERS (snapshot khi thay đổi), SYSTEM (notice code/text). Bot là MESSAGE với messageType BOT, senderId null, senderName AI Assistant. `@bot ` là prefix trong CHAT; `/summary` và nút Dịch là client shortcut thành command tương ứng. Không dùng hai cách gọi AI riêng biệt. Dịch là theo yêu cầu, không phải tự động dịch mọi tin.

## 4. Session và authorization
REGISTER/AUTH/PING trước login; các command còn lại yêu cầu auth. Username 3–32 ASCII chữ/số/underscore, canonical lowercase; password 8–64 UTF-8 bytes (không quá giới hạn BCrypt 72 bytes). Room name 1–64 ký tự, trim. Phòng public trong MVP; phải join trước khi gửi/đọc lịch sử, dịch, summary hoặc xem online. Membership lưu DB; active subscription thuộc connection, reconnect phải AUTH và JOIN lại. LEAVE_ROOM xóa membership và mọi subscription của user trong phòng, thông báo các session liên quan. Online users tính theo user distinct. Không cấp token JWT trong MVP.

ACK của CHAT chỉ gửi sau DB commit; client hiển thị MESSAGE bằng ID và dedup nếu history trùng event. Không tự gửi lại CHAT khi timeout do không có idempotency lưu bền vững. Client join rồi fetch HISTORY, merge event/history theo ID; sort ascending. History không trả BLOCKED, không leak phòng khác. AI result riêng chỉ gửi lại connection yêu cầu nếu còn auth/membership hợp lệ. Bot có thể về muộn, reply trong room gốc. Không guarantee tổng thứ tự giữa các phòng.

## 5. Error contract
```json
{"v":1,"type":"ERROR","requestId":"req-001","roomId":1,"payload":{"code":"MESSAGE_BLOCKED","message":"Tin nhắn không phù hợp.","retryable":false}}
```
Codes: INVALID_JSON, INVALID_REQUEST, UNSUPPORTED_VERSION, FRAME_TOO_LARGE, AUTH_REQUIRED, AUTH_FAILED, USERNAME_EXISTS, ROOM_NOT_FOUND, NOT_ROOM_MEMBER, RATE_LIMITED, MESSAGE_BLOCKED, SERVER_BUSY, DB_UNAVAILABLE, AI_UNAVAILABLE, AI_TIMEOUT, INTERNAL_ERROR. Không gửi stack trace. Nếu không parse được requestId thì bỏ field. Request thông thường timeout client 10s; AI 25s. Limit đề xuất chat 5 tin/10s/user, AI 3 yêu cầu/phút/user; AUTH 5 lần/phút/IP, REGISTER 3 lần/phút/IP; trả RATE_LIMITED, không sleep trên I/O thread. Có thể điều chỉnh bằng config.

## 6. REST AI contracts (internal)
| Endpoint | Input | Output |
|---|---|---|
| GET /health | — | {status,modelReady,llmConfigured} |
| POST /api/moderate | {text} | {is_toxic,confidence,model_version} |
| POST /api/bot | {question} (1–4096 chars) | {text} |
| POST /api/translate | {text,target_language}; target vi/en | {text} |
| POST /api/summary | {messages:[{sender,content}]}; 1–30 items, 12,000 chars total | {text} |
`confidence` là xác suất ước lượng lớp 1 (spam/toxic) do model trả, không phải độ chắc chắn của nhãn dự đoán; is_toxic = confidence >= configured threshold. Summary tối đa 30 tin, budget input có giới hạn; ưu tiên tin mới nhất nếu vượt budget. Input là dữ liệu không đáng tin, không cho LLM thực thi tool, không gửi secrets. Provider lỗi trả HTTP 503/504, input sai 422, overload 429. Java kiểm tra status và schema trước khi dùng. Không tạo response giả khi thiếu API key.

`LLM_PROVIDER` chọn `openai` hoặc `gemini`; `LLM_MODEL` và `LLM_API_KEY` lấy từ process environment hoặc ignored root `.env`. Key chỉ gửi trong HTTP header. Mỗi user giới hạn 3 yêu cầu assistant/phút; provider 429 được trả tiếp như 429 để client có thể thử lại sau.

## 7. UDP heartbeat
```json
{"v":1,"type":"HEARTBEAT","serverId":"demo-server","seq":17,"timestamp":"2026-12-11T10:00:00Z","onlineUsers":2,"connections":3,"activeRooms":1,"processedMessages":20,"blockedMessages":1}
```
Gửi unicast tới monitor host/port cấu hình mỗi 5s, tối đa 1200 bytes; monitor bind UDP 9001, validate source/format, dùng monotonic clock tính thời gian từ gói hợp lệ cuối, 15s không nhận => UNREACHABLE. UDP không ACK/retry, seq hỗ trợ phát hiện gap/duplicate/out-of-order; reset tracking khi server restart (serverId instance mới). Counters tính từ lúc server start, không phải tổng DB. Không truyền nội dung chat/mật khẩu. Heartbeat không phải cơ chế bảo mật hoặc bằng chứng server chắc chắn đã chết.
