-- TransferDB 演示数据（MySQL 8）
-- 本文件是 UTF-8：显式声明连接字符集，否则容器初始化时客户端可能按 latin1 发送，
-- 中文会被双重编码（UTF-8 字节被当成单字节字符再编码一次）。
SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS demo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE demo;

DROP TABLE IF EXISTS order_items;
DROP TABLE IF EXISTS orders;
DROP TABLE IF EXISTS users;

CREATE TABLE users (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  name VARCHAR(64) NOT NULL COMMENT '用户名',
  email VARCHAR(128) NOT NULL,
  active TINYINT(1) NOT NULL DEFAULT 1,
  score DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  ratio DOUBLE DEFAULT NULL,
  birthday DATE DEFAULT NULL,
  wakeup TIME DEFAULT NULL,
  bio TEXT,
  avatar BLOB,
  meta JSON,
  flags BIT(8) DEFAULT b'101',
  status ENUM('new','active','blocked') NOT NULL DEFAULT 'new',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_users_email (email),
  KEY idx_users_created (created_at)
) ENGINE=InnoDB COMMENT='用户表';

CREATE TABLE orders (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  amount DECIMAL(12,2) NOT NULL,
  note VARCHAR(255) DEFAULT NULL COMMENT '备注',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_orders_user (user_id),
  CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB COMMENT='订单表';

CREATE TABLE order_items (
  order_id BIGINT NOT NULL,
  sku VARCHAR(32) NOT NULL,
  qty INT NOT NULL DEFAULT 1,
  PRIMARY KEY (order_id, sku),
  CONSTRAINT fk_items_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE logs (
  message TEXT,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

INSERT INTO users (name, email, active, score, ratio, birthday, wakeup, bio, avatar, meta, status, created_at)
VALUES
  ('张三', 'zhangsan@example.com', 1, 88.50, 0.85, '1990-05-06', '07:30:00', '第一行\n第二行 with O''Reilly 和反斜杠 \\ 与中文', UNHEX('00FF10'), '{"city": "上海", "tags": ["a", "b"]}', 'active', '2024-01-02 03:04:05'),
  ('李四', 'lisi@example.com', 0, 0.00, NULL, NULL, NULL, NULL, NULL, NULL, 'new', '2024-02-03 04:05:06'),
  ('Alice', 'alice@example.com', 1, 1234.56, 1.5, '2000-12-31', '23:59:59', 'plain text', UNHEX('DEADBEEF'), '{"ok": true}', 'blocked', '2024-03-04 05:06:07');

INSERT INTO orders (user_id, amount, note, created_at)
VALUES (1, 99.90, '第一单', '2024-04-01 10:00:00'),
       (1, 0.10, '尾款', '2024-04-02 11:00:00'),
       (3, 500.00, 'O''Reilly 的订单', '2024-04-03 12:00:00');

INSERT INTO order_items (order_id, sku, qty)
VALUES (1, 'SKU-A', 2), (1, 'SKU-B', 1), (3, 'SKU-C', 5);

INSERT INTO logs (message, created_at)
VALUES ('启动', '2024-05-01 00:00:00'), ('停止', '2024-05-01 12:00:00');
