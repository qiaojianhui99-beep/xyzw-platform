-- 默认管理员：admin / 123123123；BCrypt cost 10，与认证设计一致。
-- 新数据库由 Flyway 自动执行；已有 users / user_roles 表时也可单独导入本文件。
-- 重复导入不重置已有账号的密码、显示名、状态或 auth_version。
INSERT INTO users (username, password_hash, display_name)
VALUES ('admin', '$2a$10$TBhz1OlMK4mMW30i/7emPug/9YoLH3arxKiiP.bCMCF9JLbIVC2Ty', '管理员')
ON CONFLICT (username) DO NOTHING;

INSERT INTO user_user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u
CROSS JOIN user_roles r
WHERE u.username = 'admin'
  AND r.name IN ('ROLE_USER', 'ROLE_ADMIN')
ON CONFLICT (user_id, role_id) DO NOTHING;
