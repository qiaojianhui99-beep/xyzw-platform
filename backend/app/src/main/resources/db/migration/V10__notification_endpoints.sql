-- V10__notification_endpoints.sql
-- Phase 8 P8-3.2：用户级 Webhook 通知端点与去重投递队列

CREATE TABLE notification_endpoints (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind VARCHAR(32) NOT NULL,
    name VARCHAR(100) NOT NULL,
    endpoint_ciphertext BYTEA NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_notification_endpoint_kind CHECK (kind IN ('WECOM', 'DINGTALK', 'BARK', 'WEBHOOK'))
);

CREATE INDEX idx_notification_endpoints_user ON notification_endpoints(user_id);

CREATE TABLE notification_deliveries (
    id BIGSERIAL PRIMARY KEY,
    endpoint_id UUID NOT NULL REFERENCES notification_endpoints(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    event_key VARCHAR(200) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_delivery_dedup UNIQUE (endpoint_id, event_key),
    CONSTRAINT chk_notification_delivery_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED'))
);

CREATE INDEX idx_notification_deliveries_due ON notification_deliveries(status, next_attempt_at);
