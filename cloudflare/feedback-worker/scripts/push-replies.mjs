#!/usr/bin/env node
/**
 * Push feedback replies from a local / Google Drive synced file (JSON `pcc-feedback-replies/v1`
 * or plain-text/Markdown `[FB-YYMMDD-XXXX]` ledger) to `POST /v1/admin/reply`, updating both
 * Cloudflare D1 and Feishu Bitable in batches of up to 50 tickets.
 *
 * Usage:
 *   ADMIN_API_TOKEN=xxx node cloudflare/feedback-worker/scripts/push-replies.mjs <path-to-replies.json-or-md>
 *   # Optional: FEEDBACK_BASE_URL=https://feedback.otrong.com SYNC_FEISHU=true
 */

import fs from "node:fs";
import { parseReplyFeedText } from "../src/index.mjs";

const filePath = process.argv[2];
const adminToken = String(process.env.ADMIN_API_TOKEN || "").trim();
const baseUrl = String(process.env.FEEDBACK_BASE_URL || "https://feedback.otrong.com").replace(
  /\/+$/,
  ""
);
const syncFeishu = String(process.env.SYNC_FEISHU || "true").toLowerCase() !== "false";

if (!filePath || !adminToken) {
  console.error(
    "Usage: ADMIN_API_TOKEN=<token> node scripts/push-replies.mjs <replies.json|replies.md>"
  );
  process.exit(1);
}

async function main() {
  const rawText = fs.readFileSync(filePath, "utf-8");
  const items = parseReplyFeedText(rawText);
  if (items.length === 0) {
    console.log("No valid feedback reply entries parsed from file.");
    return;
  }

  console.log(`Parsed ${items.length} reply item(s) from ${filePath}. Pushing to ${baseUrl}...`);
  const batchSize = 50;
  let totalUpdated = 0;
  let totalUnchanged = 0;
  let totalNotFound = 0;

  for (let offset = 0; offset < items.length; offset += batchSize) {
    const chunk = items.slice(offset, offset + batchSize).map((it) => {
      const payload = { feedbackId: it.feedbackId };
      if (it.status) payload.status = it.status;
      if (it.hasExplicitReply) payload.replyContent = it.replyContent;
      if (it.updatedAtSec > 0) payload.updatedAt = it.updatedAtSec;
      return payload;
    });

    const resp = await fetch(`${baseUrl}/v1/admin/reply`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${adminToken}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({
        schema: "pcc-feedback-replies/v1",
        syncFeishu,
        items: chunk,
      }),
    });

    const data = await resp.json().catch(() => ({}));
    if (!resp.ok || !data.ok) {
      throw new Error(`HTTP ${resp.status}: ${JSON.stringify(data)}`);
    }

    totalUpdated += Number(data.updatedCount || 0);
    totalUnchanged += Number(data.unchangedCount || 0);
    totalNotFound += Number(data.notFoundCount || 0);
  }

  console.log(
    `Done! updated=${totalUpdated}, unchanged=${totalUnchanged}, notFound=${totalNotFound}`
  );
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
