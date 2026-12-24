-- Migration 0002: add My Feedback user_token_hash, Feishu record mapping, processing status & developer reply columns.
-- Execution order for existing D1 databases: run this migration BEFORE deploying the updated Worker code.
-- Fresh databases initialized from schema.sql already include these columns and sync_state.

ALTER TABLE feedback_items ADD COLUMN user_token_hash TEXT NOT NULL DEFAULT '';
ALTER TABLE feedback_items ADD COLUMN feishu_record_id TEXT NOT NULL DEFAULT '';
ALTER TABLE feedback_items ADD COLUMN ticket_status TEXT NOT NULL DEFAULT '待排查';
ALTER TABLE feedback_items ADD COLUMN reply_content TEXT NOT NULL DEFAULT '';
ALTER TABLE feedback_items ADD COLUMN replied_at INTEGER;
ALTER TABLE feedback_items ADD COLUMN status_updated_at INTEGER;

CREATE TABLE IF NOT EXISTS sync_state (
  key TEXT PRIMARY KEY,
  updated_at INTEGER NOT NULL DEFAULT 0,
  cursor_value TEXT NOT NULL DEFAULT ''
);
