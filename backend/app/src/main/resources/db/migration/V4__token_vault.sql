-- V4__token_vault.sql
-- 游戏凭证保险箱（Phase 3 T1）：game_tokens / token_groups / token_group_members / game_roles

CREATE TABLE game_tokens (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    platform               VARCHAR(32)  NOT NULL,
    account_name           VARCHAR(128) NOT NULL,
    credential             BYTEA        NOT NULL,
    credential_fingerprint VARCHAR(64)  NOT NULL,
    masked_hint            VARCHAR(32)  NOT NULL,
    status                 VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    last_used_at           TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_game_tokens_user_fingerprint UNIQUE (user_id, credential_fingerprint),
    CONSTRAINT uk_game_tokens_id_user UNIQUE (id, user_id),
    CONSTRAINT ck_game_tokens_status CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_game_tokens_fingerprint_hex CHECK (credential_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_game_tokens_credential_nonempty CHECK (octet_length(credential) > 0)
);
CREATE INDEX idx_game_tokens_user ON game_tokens(user_id);

CREATE TABLE token_groups (
    id      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name    VARCHAR(64) NOT NULL,
    CONSTRAINT uk_token_groups UNIQUE (user_id, name),
    CONSTRAINT uk_token_groups_id_user UNIQUE (id, user_id),
    CONSTRAINT ck_token_groups_name_nonblank CHECK (length(btrim(name)) > 0)
);

-- user_id 冗余列 + 复合外键：分组与 token 必须属于同一用户。
CREATE TABLE token_group_members (
    group_id UUID NOT NULL,
    token_id UUID NOT NULL,
    user_id  UUID NOT NULL,
    PRIMARY KEY (group_id, token_id),
    CONSTRAINT fk_tgm_group_owner FOREIGN KEY (group_id, user_id)
        REFERENCES token_groups(id, user_id) ON DELETE CASCADE,
    CONSTRAINT fk_tgm_token_owner FOREIGN KEY (token_id, user_id)
        REFERENCES game_tokens(id, user_id) ON DELETE CASCADE
);
CREATE INDEX idx_token_group_members_token ON token_group_members(token_id);

CREATE TABLE game_roles (
    id       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_id UUID NOT NULL REFERENCES game_tokens(id) ON DELETE CASCADE,
    role_key VARCHAR(64) NOT NULL,
    nickname VARCHAR(128),
    server   VARCHAR(64),
    CONSTRAINT uk_game_roles UNIQUE (token_id, role_key)
);
