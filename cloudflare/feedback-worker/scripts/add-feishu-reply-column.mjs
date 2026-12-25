#!/usr/bin/env node
/**
 * Idempotent schema migration helper to ensure "处理状态" (SingleSelect with "待处理" default option)
 * and "标准回复" (Text) columns exist on an already-existing Feishu Bitable Feedback Kanban table
 * without modifying or deleting any existing columns or rows.
 *
 * For full schema migration + historical dedup-ledger backfill + 1-row spot-check, run:
 *   node cloudflare/feedback-worker/scripts/migrate-feishu-reply-columns.mjs
 */

import {
  ensureFeishuReplyColumns,
  getFeishuTenantToken,
} from "./migrate-feishu-reply-columns.mjs";

const appId = process.env.FEISHU_APP_ID;
const appSecret = process.env.FEISHU_APP_SECRET;
const appToken = process.env.FEISHU_BITABLE_APP_TOKEN;
const tableId = process.env.FEISHU_BITABLE_TABLE_ID;

if (!appId || !appSecret || !appToken || !tableId) {
  console.error(
    "Missing env vars. Required: FEISHU_APP_ID, FEISHU_APP_SECRET, FEISHU_BITABLE_APP_TOKEN, FEISHU_BITABLE_TABLE_ID"
  );
  process.exit(1);
}

async function main() {
  const token = await getFeishuTenantToken({ appId, appSecret });
  const result = await ensureFeishuReplyColumns({ appToken, tableId, token });
  console.log(JSON.stringify(result.actions, null, 2));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
