-- V7__user_storage.sql
-- 版本化用户云存储（Phase 3 T8）：按 (user_id, key) 隔离，version 为服务端乐观锁

CREATE TABLE user_storage (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    key        VARCHAR(128) NOT NULL,
    value      JSONB NOT NULL,
    version    BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, key),
    CONSTRAINT ck_user_storage_version CHECK (version >= 1),
    CONSTRAINT ck_user_storage_key_nonblank CHECK (length(btrim(key)) > 0)
);
