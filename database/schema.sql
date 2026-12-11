-- Smart Chat Room schema (theo DATABASE.md). Chạy lại nhiều lần an toàn (IF NOT EXISTS).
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
