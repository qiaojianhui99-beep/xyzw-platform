-- V13__retention_indexes.sql
-- Phase 8 P8-3.3 保留治理分批清理索引：避免大表全表扫描与排序抖动。

CREATE INDEX idx_runs_retention
    ON scheduled_task_runs (finished_at, id)
    WHERE status IN ('SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELED');

CREATE INDEX idx_audit_retention
    ON audit_logs (created_at, id);
