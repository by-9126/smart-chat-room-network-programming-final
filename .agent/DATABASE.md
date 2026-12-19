# Smart Chat Room — Database Design

## 1. Mô hình dữ liệu
MySQL, InnoDB, utf8mb4; ID BIGINT, timestamp UTC (JDBC session timezone UTC). Bốn bảng là đủ cho MVP. Public room membership và active subscription là hai khái niệm khác nhau; subscription chỉ ở RAM.

```mermaid
erDiagram
  USERS ||--o{ ROOMS : creates
  USERS ||--o{ ROOM_MEMBERS : joins
  ROOMS ||--o{ ROOM_MEMBERS : contains
  ROOMS ||--o{ MESSAGES : contains
  USERS o|--o{ MESSAGES : sends
```
## 2. SQL khởi tạo đề xuất (`database/schema.sql`)
```sql
CREATE DATABASE IF NOT EXISTS smart_chat_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE smart_chat_db;
CREATE TABLE IF NOT EXISTS users (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(32) NOT NULL UNIQUE,
  password_hash VARCHAR(100) NOT NULL,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS rooms (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  created_by BIGINT NOT NULL,
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (created_by) REFERENCES users(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS room_members (
  room_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  joined_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (room_id,user_id),
  FOREIGN KEY (room_id) REFERENCES rooms(id),
  FOREIGN KEY (user_id) REFERENCES users(id),
  INDEX idx_member_user (user_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS messages (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  room_id BIGINT NOT NULL,
  sender_id BIGINT NULL,
  content TEXT NOT NULL,
  message_type ENUM('USER','BOT','SYSTEM') NOT NULL DEFAULT 'USER',
  status ENUM('ACCEPTED','BLOCKED','DEGRADED') NOT NULL,
  moderation_score DECIMAL(6,5) NULL,
  moderation_source ENUM('ML','RULE','NONE') NOT NULL DEFAULT 'NONE',
  created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (room_id) REFERENCES rooms(id),
  FOREIGN KEY (sender_id) REFERENCES users(id),
  INDEX idx_room_history (room_id,id)
) ENGINE=InnoDB;
```
BCrypt chứa salt trong chuỗi hash nên không cần cột salt riêng. USER bắt buộc sender_id; BOT/SYSTEM null được phép (validate ở service). moderation_score chỉ lưu khi có kết quả ML thật. BLOCKED là audit record, không phải message public; không expose qua client API; dùng dữ liệu demo và hạn chế lưu nội dung nhạy cảm. Không hỗ trợ xóa user/room trong MVP.

## 3. DAO contracts
| DAO | Operation | Kết quả |
|---|---|---|
| UserDao | create(username,hash), findByUsername | User record / duplicate error |
| RoomDao | createWithOwner(name,userId) | room ID, insert membership cùng transaction |
| RoomDao | listRooms(), join(roomId,userId), leave(roomId,userId), isMember | Public rooms / membership |
| MessageDao | insert(message) | generated message ID |
| MessageDao | history(roomId,beforeId,limit) | Tin hợp lệ mới nhất, không BLOCKED |
| MessageDao | findVisibleById(roomId,messageId) | Tin hợp lệ thuộc phòng |

Core kiểm tra membership trước mọi read/write; dùng transaction/room serialization khi cần tránh race giữa LEAVE và CHAT. CREATE_ROOM + membership phải atomic. JOIN idempotent (duplicate membership coi là thành công, không nuốt lỗi DB khác). LEAVE chỉ xóa membership, không xóa history. JDBC PreparedStatement, try-with-resources, không concatenate user input, không chia sẻ Connection giữa thread, rollback khi lỗi. Không lưu plaintext password.

## 4. History query
```sql
SELECT m.id, m.room_id, m.sender_id,
       CASE WHEN m.message_type='BOT' THEN 'AI Assistant'
            WHEN m.message_type='SYSTEM' THEN 'System'
            ELSE u.username END AS sender_name,
       m.content, m.message_type, m.status, m.created_at
FROM messages m LEFT JOIN users u ON u.id=m.sender_id
WHERE m.room_id=? AND m.status IN ('ACCEPTED','DEGRADED') AND m.id < ?
ORDER BY m.id DESC LIMIT ?;
```
Trang đầu dùng query tương tự nhưng bỏ điều kiện `m.id < ?`; lấy limit+1 để xác định hasMore; bỏ record dư, đảo ascending trước trả client. nextBeforeId là ID nhỏ nhất trong page. Summary lấy tối đa 30 tin hợp lệ gần nhất. Translation lookup phải dùng cả room_id và message_id, không cho đọc BLOCKED.

## 5. Kiểm thử dữ liệu
- Duplicate username bị từ chối; bcrypt verify đúng/sai; không xuất password_hash ra client.
- Tạo phòng rollback nếu membership insert lỗi; FK ngăn room_id không tồn tại.
- User không thuộc phòng không đọc được history hoặc translate; user đã leave không nhận event mới.
- Restart server giữ users, rooms, membership, messages; online state reset.
- Unicode tiếng Việt/emoji lưu và đọc chính xác; BLOCKED không xuất hiện trong history.
- DB offline: trả DB_UNAVAILABLE và không broadcast tin chưa commit.

Dùng tài khoản DB riêng chỉ có SELECT/INSERT/UPDATE/DELETE cần thiết cho app; schema init dùng tài khoản quản trị riêng. Không commit credentials hoặc DB dump chứa thông tin cá nhân.
