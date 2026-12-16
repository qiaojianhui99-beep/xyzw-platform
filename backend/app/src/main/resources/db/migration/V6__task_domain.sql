-- V6__task_domain.sql
-- 任务域（Phase 3 T6/T7）：模板、计划、目标、Run、步骤、日志

CREATE TABLE task_templates (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name        VARCHAR(128) NOT NULL,
    kind        VARCHAR(32)  NOT NULL,
    config      JSONB        NOT NULL DEFAULT '{}',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_task_templates_id_user UNIQUE (id, user_id)
);
CREATE INDEX idx_task_templates_user ON task_templates(user_id);

CREATE TABLE scheduled_tasks (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    template_id UUID NOT NULL,
    cron        VARCHAR(64) NOT NULL,
    status      VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_scheduled_tasks_id_user UNIQUE (id, user_id),
    CONSTRAINT fk_scheduled_tasks_template_owner FOREIGN KEY (template_id, user_id)
        REFERENCES task_templates(id, user_id) ON DELETE RESTRICT,
    CONSTRAINT ck_scheduled_tasks_status CHECK (status IN ('ENABLED', 'PAUSED', 'ARCHIVED')),
    CONSTRAINT ck_scheduled_tasks_cron_nonblank CHECK (length(btrim(cron)) > 0)
);
CREATE INDEX idx_scheduled_tasks_user ON scheduled_tasks(user_id);
CREATE INDEX idx_scheduled_tasks_template ON scheduled_tasks(template_id);

CREATE TABLE scheduled_task_targets (
    task_id  UUID NOT NULL REFERENCES scheduled_tasks(id) ON DELETE CASCADE,
    token_id UUID NOT NULL,
    user_id  UUID NOT NULL,
    PRIMARY KEY (task_id, token_id),
    CONSTRAINT fk_stt_task_owner FOREIGN KEY (task_id, user_id)
        REFERENCES scheduled_tasks(id, user_id) ON DELETE CASCADE,
    CONSTRAINT fk_stt_token_owner FOREIGN KEY (token_id, user_id)
        REFERENCES game_tokens(id, user_id) ON DELETE CASCADE
);
CREATE INDEX idx_scheduled_task_targets_token ON scheduled_task_targets(token_id);

CREATE TABLE scheduled_task_runs (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id       UUID NOT NULL REFERENCES scheduled_tasks(id) ON DELETE CASCADE,
    scheduled_for TIMESTAMPTZ NOT NULL,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    worker_id     VARCHAR(64),
    lease_owner   VARCHAR(64),
    lease_until   TIMESTAMPTZ,
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT uk_runs_idempotent UNIQUE (task_id, scheduled_for),
    CONSTRAINT ck_scheduled_task_runs_status
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED'))
);
CREATE INDEX idx_runs_claim ON scheduled_task_runs(status, scheduled_for);
CREATE INDEX idx_runs_task ON scheduled_task_runs(task_id, scheduled_for DESC);

CREATE TABLE task_run_steps (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id     UUID NOT NULL REFERENCES scheduled_task_runs(id) ON DELETE CASCADE,
    step_no    INT  NOT NULL,
    name       VARCHAR(128) NOT NULL,
    status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    checkpoint JSONB,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_run_steps UNIQUE (run_id, step_no),
    CONSTRAINT ck_task_run_steps_status
        CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'CANCELED'))
);

CREATE TABLE task_logs (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id     UUID NOT NULL REFERENCES scheduled_task_runs(id) ON DELETE CASCADE,
    seq        BIGINT NOT NULL,
    level      VARCHAR(8)  NOT NULL DEFAULT 'INFO',
    message    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_task_logs UNIQUE (run_id, seq),
    CONSTRAINT ck_task_logs_level CHECK (level IN ('TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR'))
);
