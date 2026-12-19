# Smart Chat Room — Project Plan

> Đồ án kết thúc học phần Lập trình mạng (VKU) · Solo · 7 ngày · 48 giờ dự kiến

## 1. Mục tiêu và phạm vi
Xây dựng hệ thống chat thời gian thực giữa Java CLI và trình duyệt, sử dụng TCP Socket đa luồng và WebSocket, lưu lịch sử bằng JDBC, tích hợp dịch vụ AI qua HTTP. Ưu tiên chứng minh kiến thức mạng; AI là phần mở rộng có giá trị thực tế.

Nguồn định hướng: đề cương Network Programming VKU 2022 và bản kế hoạch Smart Chat Room 7 ngày do người thực hiện cung cấp. Đề cương quy định vấn đáp đồ án chiếm 50% điểm học phần; không quy định deadline hoặc rubric chi tiết cho đề tài này. Lịch dưới đây là lịch tương đối, chưa có ngày nộp chính thức. Kế hoạch ban đầu giả định 6–8 giờ/ngày. Tiến độ thực tế được ghi trong TASKS.md.

| Chuẩn đầu ra | Minh chứng dự kiến |
|---|---|
| CLO1 | Giải thích TCP/IP, client/server, kiến trúc hệ thống |
| CLO2 | TCP server đa luồng, CLI và Web client, dịch vụ AI tách biệt |
| CLO3 | TCP, UDP, HTTP, WebSocket; capture Wireshark |
| CLO4 | Ứng dụng chat hoạt động và tích hợp dịch vụ |
| CLO5 | Git, tài liệu, demo và vấn đáp cá nhân |

## 2. Phạm vi theo mức ưu tiên
| ID | Mức | Chức năng | Tiêu chí nghiệm thu |
|---|---|---|---|
| F01 | P0 | TCP server, CLI, đa luồng | Hai CLI gửi nhận đồng thời |
| F02 | P0 | Đăng ký, đăng nhập, phiên | Sai mật khẩu bị từ chối; server xác định danh tính |
| F03 | P0 | Phòng chat | Tạo, tham gia, rời; không nhận tin phòng khác |
| F04 | P0 | WebSocket, UI web | CLI và web trao đổi cùng phòng |
| F05 | P0 | JDBC, lịch sử | Restart vẫn đọc được lịch sử hợp lệ |
| F06 | P0 | AI moderation | Model thật, HTTP inference, chặn mẫu vi phạm theo ngưỡng |
| F07 | P0 | @bot | Phản hồi cùng phòng, chat thường không bị chặn bởi LLM |
| F08 | P1 | UDP monitor | Nhận heartbeat; báo unreachable sau 15 giây |
| F09 | P1 | Tóm tắt | Kết quả riêng từ tối đa 30 tin hợp lệ trong phòng |
| F10 | P1 | Dịch | Dịch theo yêu cầu Anh/Việt, không ghi đè tin gốc |
| F11 | P1 | Tự kết nối lại | Kết nối lại, xác thực lại, đồng bộ lịch sử |
| F12 | P2 | UI mở rộng | Dark mode, typing, tìm kiếm nếu còn thời gian |

Xử lý lỗi, giải phóng tài nguyên, giới hạn tải và xác thực là bắt buộc, không phụ thuộc F11. Không làm video/voice, file upload, Redis, Kafka, Docker hoặc microservice bổ sung trong MVP.

## 3. Công nghệ chốt
Java 25 LTS, Maven, Java ServerSocket, DatagramSocket, Java-WebSocket, Gson, JDBC/MySQL, BCrypt, HTML/CSS/JavaScript thuần, Python/FastAPI, scikit-learn TF-IDF + Logistic Regression, một LLM provider (Gemini hoặc OpenAI qua cấu hình), Git, Wireshark. Không dùng Spring Boot. Python sở hữu cả moderation và LLM integration; Java gọi REST bất đồng bộ. Bản demo ngày 19/12/2026 dùng Gemini. Xem TASKS.md để biết kết quả kiểm thử và các mục còn mở.

## 4. Lịch thực hiện
| Ngày | Giờ | Công việc | Cổng nghiệm thu |
|---|---:|---|---|
| 1 | 8 | Thiết kế 1h; TCP/CLI 4h; schema/JDBC 2h; tài liệu/test 1h | TCP hai client và DB smoke test |
| 2 | 8 | Auth/JDBC 3h; rooms 2h; WebSocket 2h; test 1h | CLI ↔ web, auth và history |
| 3 | 7 | UI 3h; dataset/train 2.5h; FastAPI 1h; ghi kết quả 0.5h | UI cơ bản, model và endpoint hoạt động |
| 4 | 6 | Moderation integration 3h; fallback/test 1h; UDP monitor 1.5h; docs 0.5h | Chặn tin, chat khi AI lỗi; UDP nếu kịp |
| 5 | 7 | LLM adapter và bot 3h; summary 1.5h; translate 1.5h; test/docs 1h | Bot async; P1 tùy tiến độ |
| 6 | 6 | Test mạng/LAN 2h; tải và lỗi 2h; UI/bugfix 1.5h; docs 0.5h | P0 pass; số liệu thật |
| 7 | 6 | Báo cáo/UML 2.5h; README/slide 1.5h; video 0.5h; vấn đáp 1.5h | Bản demo và hồ sơ nộp |
| Tổng | 48 | | |

Quy tắc: nếu ngày 2 chưa đạt core, lùi UI nâng cao; nếu ngày 4 chưa ổn định, bỏ UDP trước khi hy sinh core; nếu ngày 5 gặp lỗi API, giữ moderation thật và cung cấp lỗi rõ ràng, không giả kết quả AI. Không thêm feature mới sau ngày 5. Mỗi ngày lưu ảnh/log, cập nhật README và commit.

## 5. Thực nghiệm ML
- Dataset: ưu tiên tập có sẵn, có giấy phép phù hợp; mục tiêu 1.000–1.500 mẫu nếu khả thi, ưu tiên tiếng Việt; ghi nguồn, phân bố nhãn, giới hạn. Nhãn 0=clean, 1=spam/toxic (phân loại gộp, không tuyên bố phân biệt hai loại).
- Loại bản trùng và gần trùng trước khi chia stratified 70/15/15; nếu dữ liệu ít dùng train/test và cross-validation trên train. Fit TF-IDF chỉ trên train; chọn threshold trên validation, đánh giá test một lần. Dùng Pipeline để lưu model/vectorizer cùng nhau.
- Báo cáo Accuracy, Precision, Recall, F1, confusion matrix, ví dụ false positive/negative. Không đặt trước kết quả. Dataset tổng hợp nếu sử dụng phải công bố hạn chế.
- Độ trễ moderation và LLM đo thực tế; 50ms và 1–3s chỉ là mục tiêu tham khảo, không cam kết.

## 6. Bàn giao và Definition of Done
Source chạy theo README; schema SQL; model hoặc hướng dẫn tái tạo với dataset hợp lệ; `.env.example` không chứa secret; log/test evidence; báo cáo 15–20 trang dự kiến, ERD, architecture, sequence, slide, video demo 3 phút. Các yêu cầu tài liệu này là đề xuất, cần đối chiếu yêu cầu nộp thực tế.

P0 hoàn thành khi test chức năng, lỗi, phân quyền phòng và restart pass; P1 không được trình bày là đã hoàn thành nếu chưa kiểm thử. Báo cáo phải ghi rõ hạn chế TLS, dataset, API ngoài và các mục chưa làm.

## 7. Tài liệu triển khai
- [ARCHITECTURE.md](ARCHITECTURE.md): module, luồng, concurrency, lỗi.
- [PROTOCOL.md](PROTOCOL.md): hợp đồng giao tiếp.
- [DATABASE.md](DATABASE.md): schema và DAO.
- [TASKS.md](TASKS.md): checklist, test, commit, hướng dẫn agent.
