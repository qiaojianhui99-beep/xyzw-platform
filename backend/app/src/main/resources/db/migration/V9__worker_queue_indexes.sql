-- V9__worker_queue_indexes.sql
-- Phase 5 P5-3 Worker：租约过期回收与按 Run 步骤查询索引

CREATE INDEX IF NOT EXISTS idx_runs_lease ON scheduled_task_runs(status, lease_until);
CREATE INDEX IF NOT EXISTS idx_run_steps_run ON task_run_steps(run_id, step_no);
