#!/usr/bin/env node
/**
 * Idempotent migration script to add the "回复内容" (developer reply) text column
 * to an already-existing Feishu Bitable Feedback Kanban table without recreating it.
 *
 * Usage:
 *   FEISHU_APP_ID=cli_xxx \
 *   FEISHU_APP_SECRET=xxx \
 *   FEISHU_BITABLE_APP_TOKEN=bascnxxx \
 *   FEISHU_BITABLE_TABLE_ID=tblxxx \
 *   node cloudflare/feedback-worker/scripts/add-feishu-reply-column.mjs
 */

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
  const authResp = await fetch(
    "https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal",
    {
      method: "POST",
      headers: { "Content-Type": "application/json; charset=utf-8" },
      body: JSON.stringify({ app_id: appId, app_secret: appSecret }),
    }
  );
  const authData = await authResp.json();
  if (authData.code !== 0 || !authData.tenant_access_token) {
    throw new Error(`Feishu auth failed: ${JSON.stringify(authData)}`);
  }
  const token = authData.tenant_access_token;

  const fieldsUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
    appToken
  )}/tables/${encodeURIComponent(tableId)}/fields?page_size=100`;

  const listResp = await fetch(fieldsUrl, {
    method: "GET",
    headers: { Authorization: `Bearer ${token}` },
  });
  const listData = await listResp.json();
  if (listData.code !== 0) {
    throw new Error(`List Bitable fields failed: ${JSON.stringify(listData)}`);
  }

  const existing = (listData.data?.items || []).find((f) => f.field_name === "回复内容");
  if (existing) {
    console.log(`Column "回复内容" already exists (field_id=${existing.field_id}). Nothing to do.`);
    return;
  }

  const createResp = await fetch(
    `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
      appToken
    )}/tables/${encodeURIComponent(tableId)}/fields`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({
        field_name: "回复内容",
        type: 1,
      }),
    }
  );
  const createData = await createResp.json();
  if (createData.code !== 0) {
    throw new Error(`Create "回复内容" column failed: ${JSON.stringify(createData)}`);
  }
  console.log(`Successfully added "回复内容" column (field_id=${createData.data?.field?.field_id}).`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
