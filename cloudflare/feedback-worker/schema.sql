-- Pocket Car Control — In-App Feedback & Sanitized Diagnostics D1 Schema
-- Storage target: Cloudflare D1 Free (5 GB hard cap, $0 overage, zero R2 dependency)

CREATE TABLE IF NOT EXISTS feedback_items (
  id TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL,
  day_utc TEXT NOT NULL,
  category TEXT NOT NULL,
  brand_id TEXT NOT NULL,
  brand_name TEXT NOT NULL DEFAULT '',
  wear_mode TEXT NOT NULL,
  app_version TEXT NOT NULL,
  wear_version TEXT NOT NULL DEFAULT '',
  device_model TEXT NOT NULL,
  summary TEXT NOT NULL,
  contact TEXT NOT NULL DEFAULT '',
  ip_day_hash TEXT NOT NULL,
  read_token_hash TEXT NOT NULL,
  user_token_hash TEXT NOT NULL DEFAULT '',
  feishu_record_id TEXT NOT NULL DEFAULT '',
  ticket_status TEXT NOT NULL DEFAULT '待排查',
  reply_content TEXT NOT NULL DEFAULT '',
  replied_at INTEGER,
  status_updated_at INTEGER,
  diag_txt_gzip BLOB,
  diag_txt_bytes INTEGER NOT NULL DEFAULT 0,
  snap_json_gzip BLOB,
  snap_json_bytes INTEGER NOT NULL DEFAULT 0,
  blobs_purged_at INTEGER,
  sync_status TEXT NOT NULL DEFAULT 'pending',
  sync_error TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_feedback_day_ip ON feedback_items(day_utc, ip_day_hash);
CREATE INDEX IF NOT EXISTS idx_feedback_created ON feedback_items(created_at);

CREATE TABLE IF NOT EXISTS daily_quota (
  day_utc TEXT PRIMARY KEY,
  accepted_count INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS used_challenges (
  challenge_id TEXT PRIMARY KEY,
  expires_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_challenges_expires ON used_challenges(expires_at);

CREATE TABLE IF NOT EXISTS sync_state (
  key TEXT PRIMARY KEY,
  updated_at INTEGER NOT NULL DEFAULT 0,
  cursor_value TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS ephemeral_car_blobs (
  blob_id TEXT PRIMARY KEY,
  read_token_hash TEXT NOT NULL,
  payload_b64 TEXT NOT NULL,
  byte_length INTEGER NOT NULL,
  ip_day_hash TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_ephemeral_car_expires ON ephemeral_car_blobs(expires_at);
CREATE INDEX IF NOT EXISTS idx_ephemeral_car_ip_created ON ephemeral_car_blobs(ip_day_hash, created_at);
