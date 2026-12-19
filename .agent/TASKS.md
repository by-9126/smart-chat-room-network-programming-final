# Smart Chat Room — Implementation Backlog

> Solo / 7 ngày / 48h dự kiến. P0 bắt buộc, P1 mở rộng, P2 nếu dư giờ. Trạng thái ban đầu đều chưa xác minh; không tự đánh dấu hoàn thành.

## Quy tắc dành cho developer / coding agent
Đọc PROJECT_PLAN → ARCHITECTURE → PROTOCOL → DATABASE trước khi code. Kiểm tra repo hiện có, tái dùng demo nếu tương thích; không overwrite code đang hoạt động mà chưa kiểm tra. Làm theo ID và dependency; mỗi task cần build/test thật. Không tự đổi stack, schema, protocol hoặc scope; nếu phát hiện mâu thuẫn, nêu rõ và cập nhật tài liệu đồng bộ trước khi triển khai. Không thêm dependency không cần thiết, không commit secret/model/dataset không rõ license, không bịa log/metric. Không tự push nếu chưa được yêu cầu. Ghi task chưa xong, blocker, test command và kết quả vào README hoặc daily log.

## Cập nhật ngày 19/12/2026

- **Giao diện web** — Đã làm mới `web/index.html`, `web/style.css` và `web/app.js`. Giữ phong cách tối giản với nền trắng, màu tím lavender, minh họa SVG nội bộ và nhãn tiếng Việt. Đăng ký và đăng nhập có hai chế độ riêng, có nút hiện mật khẩu. Lịch sử cuộn riêng, tin của mình và bot có kiểu hiển thị riêng. Trên màn hình nhỏ, danh sách phòng cuộn ngang và nút đăng xuất vẫn hiển thị.
- **Kiểm thử UI** — Từ `smart-chat/`, chạy `node --check web/app.js` và `node tools/ui-check/check.cjs` khi web đang chạy tại `http://localhost:8080/`. Cả hai đều đạt. Script dùng jsdom và WebSocket giả lập để kiểm tra đăng ký, đăng nhập, tạo/vào/rời phòng, lịch sử, danh sách online, gửi tin, hiển thị HTML dưới dạng chữ, dịch, tóm tắt và đăng xuất. Thư mục `tools/` chỉ có trên máy hiện tại, Git bỏ qua.
- **Java** — Maven và các script của Smart Chat dùng JDK 25 LTS. Đã xác minh server chạy JDK 25.0.5.1, HTTP 200 và TCP PONG. Maven `-o verify` đạt 68/68 test theo `tools/verify25.log`. Lần chạy `clean` trước đó bị khóa JAR khi server còn chạy. Khi commit, nhớ thêm `scripts/java-runtime.ps1` đang chưa được Git theo dõi.
- **Gemini** — Đã gọi thật qua FastAPI `POST /api/bot`, nhận HTTP 200 và câu trả lời sau khi cấp quyền mạng cho tiến trình. Chưa xác minh luồng từ trình duyệt qua Java đến Gemini. Giữ khóa trong `.env` cục bộ, để trống `LLM_API_KEY` trong `.env.example`.
- **Việc tiếp theo** — Kiểm tra trực quan desktop và mobile, chạy T02/T04/T12 trên trình duyệt thật. Cập nhật thông tin Java và Gemini trong báo cáo, slide và kịch bản trước khi demo. Chưa đủ bằng chứng để đóng D6.3 hoặc gắn tag phát hành.

## Ngày 1 — 8h
- [x] D1.1 P0 (1h) Init repo, Maven, config, protocol codec và giới hạn NDJSON. Test split/coalesced frames, malformed JSON.
- [x] D1.2 P0 (4h, D1.1) TCP accept loop, bounded executor, CLI, connection registry, serialized outbound, cleanup. Hai CLI chat demo; có thể dùng room/session giả lập chỉ trong test, loại bỏ trước nghiệm thu P0.
- [x] D1.3 P0 (2h) MySQL schema, JDBC connection và DAO cơ bản; test Unicode và generated ID.
- [x] D1.4 (1h) Smoke test, README và commit `feat(network): bootstrap TCP chat and JDBC schema`.

## Ngày 2 — 8h
- [x] D2.1 P0 (3h, D1.3) BCrypt, register/auth/session, DAO history/persist, auth rate limit; test invalid credentials và DB failure (ChatServiceTest xác nhận DB_UNAVAILABLE).
- [x] D2.2 P0 (2h, D2.1) RoomService, membership/subscription, broadcast, history authorization.
- [x] D2.3 P0 (2h, D1.2/D2.2) WebSocket adapter dùng chung core, static HTTP server, basic browser smoke client.
- [ ] D2.4 (1h) CLI ↔ Web test, room isolation, restart DB; commit `feat(chat): add authentication rooms and websocket transport`. (Code is included in aggregate commit `aade72a`; Java server restart + persisted HISTORY pass on MySQL test DB; automated TCP ↔ WebSocket exchange passes. Browser visual UI could not run because browser access host is unavailable and Windows browser policy blocks this browser. MySQL80 restart was denied: cannot open service under current permissions.)

## Ngày 3 — 7h
- [x] D3.1 P0 (3h, D2.3) UI login/register, room list, create/join/leave, history, live messages, online, error feedback; use textContent. (Added bounded reconnect/backoff, in-memory reauthentication, room rejoin and messageId history merge; JS syntax passes. Browser visual check remains blocked by browser access/policy.)
- [x] D3.2 P0 (2.5h) Dataset provenance/license, dedup, stratified split, TF-IDF + LR pipeline, validation threshold, test metrics. Jigsaw English CC0 corpus used; Vietnamese data candidates gated/research-only/unclear license, limitation recorded.
- [x] D3.3 P0 (1h, D3.2) FastAPI /health và /api/moderate, model load startup, test valid/invalid JSON. (`pytest` 4/4, including generated model artifact inference.)
- [x] D3.4 (0.5h) Lưu metrics thật, commit `feat(ai): add moderation model and inference service` cùng UI commit riêng nếu thuận tiện. Metrics/model/UI đã commit chung trong `aade72a`; `pytest` 4/4 lúc hoàn tất Day 3, Java `mvn clean test` 62/62 trong Day 4.

## Ngày 4 — 6h
- [x] D4.1 P0 (3h, D3.3/D2.2) Async AiClient, serial chat processing per room, moderation DB statuses, ACK/event sau commit. (Bounded FIFO/worker; auth kiểm tra lại trước persist.)
- [x] D4.2 P0 (1h) Timeout, degraded local rules, error notice, overload handling; test AI down. (Timeout/unavailable fallback, SERVER_BUSY, DB failure tests.)
- [x] D4.3 P1 (1.5h) UDP heartbeat sender + monitor, seq, unreachable timeout. (Manual monitor run: stopped sender and observed `UNREACHABLE ... no valid heartbeat for 15000ms`; new serverId tracked after restart.)
- [x] D4.4 (0.5h) Logs, update docs, commit `feat(network): integrate moderation and UDP monitoring` (không ghi UDP nếu chưa làm). Docs/log và moderation/UDP đã commit chung trong `aade72a`; live moderation and manual UDP timeout evidence recorded in README/T06/T10.

## Ngày 5 — 7h
- [x] D5.1 P0 (3h, D4.1) LLM provider adapter trong Python, /api/bot, Java async routing, secret env, reply persisted; test chat không bị nghẽn khi bot chậm. (OpenAI/Gemini adapters; bot persist rồi broadcast; test delayed bot với chat thường vẫn chạy.)
- [x] D5.2 P1 (1.5h, D5.1) /api/summary, history scoped, modal/CLI result riêng. (Tối đa 30 tin hợp lệ, chỉ trả requester; UI dialog và CLI.)
- [x] D5.3 P1 (1.5h, D5.1) /api/translate theo message ID, target vi/en, hiển thị riêng. (Lookup visible message trong đúng phòng; bản dịch không ghi đè gốc.)
- [x] D5.4 (1h) API timeout, invalid response, rate limits; commit `feat(ai): add asynchronous assistant features`. Freeze feature scope. (Provider 503/504/429/invalid schema mapping; Java giới hạn 3 yêu cầu AI/user/phút và concurrency riêng; commit `aade72a`.)

## Ngày 6 — 6h
- [ ] D6.1 P0 (2h) LAN demo nếu có máy thứ hai; Wireshark captures TCP handshake, NDJSON, WS upgrade, HTTP, UDP nếu đã làm. Chỉ dùng tài khoản demo. (Chưa có máy LAN thứ hai; `tshark`/`wireshark` CLI không có trong PATH; không tạo packet capture.)
- [ ] D6.2 P0: TCP PING/PONG load smoke 5/10/20/50 passed twice; fresh run metrics are in `smart-chat/docs/REPORT.md`. Live clean/toxic moderation through Java -> FastAPI -> MySQL passed; Java restart retained HISTORY; UDP monitor marked the stopped server UNREACHABLE at 15000ms and tracked the new serverId. Disconnect, slow client, AI timeout/slow bot, and DAO failure tests pass. MySQL Windows service restart remains blocked by service permissions.
- [ ] D6.3 (1.5h) Fix P0, UI polish, P1 reconnect nếu đủ giờ. P2 chỉ sau khi toàn bộ P0 pass. (Đã cập nhật UI và kiểm thử DOM mô phỏng ngày 19/12. Còn kiểm tra bố cục và reconnect trên trình duyệt thật.)
- [x] D6.4 (0.5h) Test evidence, commit `test: verify network behavior and failure recovery`. (Load metrics and runtime/test evidence recorded in `smart-chat/docs/REPORT.md` and README; committed as `0e63128`.)

## Ngày 7 — 6h
- [x] D7.1 (2.5h) Báo cáo, kiến trúc, ERD, sequence, metrics, giới hạn và CLO mapping. (Added `smart-chat/docs/REPORT.md`; initial commit `a927f9f`, Day 6 evidence follow-up `a4622fe`.)
- [x] D7.2 (1.5h) README from clean clone, pinned dependencies, `.env.example`, demo slides. (Quickstart and dependency pins documented; six-slide editable `smart-chat/docs/slides.pptx` generated by `scripts/create-slides.py`, with offline `slides.html` retained; package relationships and XML validate; committed as `965f09f`.)
- [ ] D7.3 (0.5h) Three-minute backup video. Speaker script is ready in `smart-chat/docs/DEMO.md`; MP4 remains unrecorded because the Windows UI capture helper failed to start and no ffmpeg renderer is installed.
- [ ] D7.4 (1.5h) Defense prep and demo review; commit `docs: finalize report and reproducible demo`; tag `v1.0-demo` only if P0 passes. (12 defense questions and demo script are ready; browser visual smoke and MySQL service restart remain incomplete, so no release tag.)

## Test matrix — ghi kết quả sau khi chạy
| ID | Test | Expected | Actual/status |
|---|---|---|---|
| T01 | TCP frame split/coalesced, malformed, oversize | Parse đúng hoặc từ chối an toàn | PASS (FrameReaderTest 10, JsonCodecTest 13, TcpServerTest 11; full suite `mvn test` 50/50, 2026-12-11) |
| T02 | Hai CLI + hai web cùng phòng | Mọi subscriber nhận đúng một message event khi kết nối ổn định | PARTIAL: automated one TCP + one WS shared-core exchange passes; browser UI/second browser blocked (browser access host unavailable; Windows browser policy unsupported) |
| T03 | Cross-room/history/translate unauthorized | Không leak dữ liệu | PASS: TCP test denies chat after leave; ChatModerationTest denies HISTORY/SUMMARY/TRANSLATE for non-members before assistant calls |
| T04 | Login sai, duplicate user, XSS text | Reject sai; text không thực thi JS | PARTIAL: invalid credentials/rate limit and duplicate username covered by service/DAO tests; jsdom xác nhận chuỗi HTML hiển thị dưới dạng chữ, không tạo thẻ ảnh; browser XSS smoke pending (browser access/policy blocked) |
| T05 | JDBC restart + Unicode | History hợp lệ còn nguyên | PARTIAL: Unicode/emoji, ID, paging PASS (DaoTest, MySQL thật); Java server restart + persisted HISTORY PASS; MySQL80 service restart blocked by Windows service permissions |
| T06 | ML clean/blocked + degraded | Status đúng; blocked không broadcast/history | PASS live Java ↔ trained FastAPI ↔ MySQL: clean `ACCEPTED/ML`, toxic `BLOCKED/ML`, error returned and blocked row excluded from HISTORY after restart; Java tests cover `DEGRADED` fallback |
| T07 | LLM delayed/offline | Chat khác vẫn xử lý, lỗi riêng | PASS unit/mocked integration: delayed bot does not block ordinary chat; provider timeout/503/429/schema errors map to typed responses. Gemini trả lời thật qua /api/bot ngày 19/12, tình huống lỗi vẫn dùng mô phỏng. |
| T08 | Disconnect/slow clients | Cleanup, không queue vô hạn | PASS tests: abrupt RST disconnect removes session/subscription; outbound queue capacity test closes slow connection on overflow |
| T09 | 5/10/20/50 clients | Ghi s? k?t n?i th?nh c?ng, latency, errors | PASS two local TCP PING/PONG runs: each 5/5, 10/10, 20/20, 50/50; latest p50/p95 in `smart-chat/docs/REPORT.md`; no chat/DB/AI workload |
| T10 | UDP ngừng nhận | Unreachable sau khoảng 15s | PASS manual: stopped Java heartbeat sender; monitor logged `UNREACHABLE ... (no valid heartbeat for 15000ms)`, then tracked a new serverId/seq=1 after restart |
| T11 | DB offline | Không ACK thành công khi chưa commit | PARTIAL: ChatServiceTest simulates DAO SQLException and asserts DB_UNAVAILABLE; MySQL service shutdown/outage could not be exercised with current Windows permissions |
| T12 | Reconnect | AUTH/JOIN lại, history dedup | PARTIAL/P1: Web reconnect/backoff, AUTH/JOIN and history merge implemented; syntax passes, browser manual reconnection test blocked by UI policy |
| T13 | Summary/translation | Riêng requester và đúng phòng | PASS unit tests with DAO/assistant doubles; non-member room tests assert no assistant call |
| T14 | LAN and Wireshark | Protocol evidence if a second host is available | BLOCKED: no second LAN host; tshark/wireshark CLI unavailable in checked paths |
| T15 | FastAPI /health, /api/moderate valid/invalid and trained artifact | Model ready and bounded, typed response; invalid JSON rejected | PASS (`python -m pytest -p no:cacheprovider ai-service/tests -q` 11/11, includes local trained artifact; 2026-12-11) |
| T16 | LLM provider timeout/429/schema; bot delay; summary/translation room scope | Errors typed; bot latency does not block chat; private AI results stay scoped | PASS unit tests: provider format, timeout, 429, invalid response; delayed bot; summary and translation private response with DAO doubles (2026-12-11); đã gọi thật /api/bot ngày 19/12, dịch và tóm tắt vẫn chỉ kiểm thử với dữ liệu mô phỏng |

Load test: dùng cùng cấu hình, warm-up, ghi số messages/client và rate; đo RTT từ gửi CHAT đến ACK bằng monotonic clock, p50/p95, throughput accepted/s, error rate; đo AI latency riêng và mô tả có bật moderation hay không. Không so sánh số liệu khác điều kiện như thể tương đương. Nếu không đạt 50 clients, ghi mức thực tế, nguyên nhân và giới hạn.

## Kịch bản demo / vấn đáp
1. Start MySQL, Python, Java, web và CLI; monitor nếu có. 2. Hai user login, tạo/join room, chat cross transport. 3. Restart và load history. 4. Moderation clean/blocked, xem log thật. 5. @bot đang chờ nhưng user khác chat bình thường; summary/translate nếu xong. 6. Tắt AI, minh họa degraded và lỗi bot; bật lại. 7. UDP heartbeat và Wireshark nếu xong.

Ôn: TCP byte stream/framing, TCP vs UDP, WS HTTP upgrade, thread pool/backpressure, race condition, shared core, JDBC transaction, HTTP SOA, sendAsync vs runAsync, TF-IDF/LR/threshold, TLS limitation, cách đo latency. Không tuyên bố triển khai RPC/RMI/multicast nếu chưa làm.
