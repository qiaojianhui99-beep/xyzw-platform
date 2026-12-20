-- V11：任务模板/定时计划软删除，保留历史 Run、步骤与日志供审计排障。
-- scheduled_tasks 复用既有 ARCHIVED 状态作为已删除标记；task_templates 增加 deleted_at。

ALTER TABLE task_templates ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE INDEX idx_task_templates_user_active
    ON task_templates (user_id, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_scheduled_tasks_user_active
    ON scheduled_tasks (user_id, created_at DESC)
    WHERE status <> 'ARCHIVED';
