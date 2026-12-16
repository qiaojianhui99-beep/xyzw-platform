-- V5__audit_logs.sql
-- 审计日志（Phase 3 T3/T4）：user_id 外键 SET NULL 保留用户删除后的审计轨迹

CREATE TABLE audit_logs (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      UUID REFERENCES users(id) ON DELETE SET NULL,
    action       VARCHAR(64)  NOT NULL,
    target_type  VARCHAR(64),
    target_id    VARCHAR(64),
    detail       JSONB,
    request_id   VARCHAR(64),
    ip           VARCHAR(45),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_user_time ON audit_logs(user_id, created_at DESC);
CREATE INDEX idx_audit_action_time ON audit_logs(action, created_at DESC);
