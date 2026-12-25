-- A run belongs either to a scheduled task or directly to the submitting user.
ALTER TABLE scheduled_task_runs
    ALTER COLUMN task_id DROP NOT NULL,
    ADD COLUMN batch_user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    ADD COLUMN batch_request_id UUID,
    ADD COLUMN batch_config JSONB,
    ADD CONSTRAINT ck_run_source CHECK (
        (task_id IS NOT NULL AND batch_user_id IS NULL AND batch_config IS NULL AND batch_request_id IS NULL)
        OR (task_id IS NULL AND batch_user_id IS NOT NULL AND batch_config IS NOT NULL AND batch_request_id IS NOT NULL)
    );
CREATE UNIQUE INDEX uk_batch_request ON scheduled_task_runs(batch_user_id, batch_request_id)
    WHERE batch_user_id IS NOT NULL;
CREATE INDEX idx_batch_history ON scheduled_task_runs(batch_user_id, scheduled_for DESC, id)
    WHERE batch_user_id IS NOT NULL;
