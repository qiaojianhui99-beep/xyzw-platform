-- V8__token_fingerprint_reimport.sql
-- 允许软删（REVOKED）后的凭据重新导入：改为仅约束非 REVOKED 记录的部分唯一索引。
-- 同名索引在 PostgreSQL 冲突时同样返回 23505 与 CONSTRAINT NAME = uk_game_tokens_user_fingerprint。
ALTER TABLE game_tokens DROP CONSTRAINT uk_game_tokens_user_fingerprint;
CREATE UNIQUE INDEX uk_game_tokens_user_fingerprint
    ON game_tokens (user_id, credential_fingerprint)
    WHERE status <> 'REVOKED';
