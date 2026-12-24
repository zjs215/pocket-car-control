import { webcrypto } from "node:crypto";
if (!globalThis.crypto) globalThis.crypto = webcrypto;
import test from "node:test";
import assert from "node:assert/strict";
import worker, {
  hasLeadingZeroBits,
  normalizeTicketStatus,
  parseReplyFeedText,
  pruneExpiredRecords,
  redactDiagnosticPii,
  resetFeishuTokenCacheForTests,
  syncRepliesFromDriveUrl,
  syncRepliesFromFeishu,
} from "../src/index.mjs";

class FakeD1 {
  constructor() {
    this.items = new Map();
    this.dailyQuota = new Map();
    this.usedChallenges = new Map();
    this.syncState = new Map();
  }

  prepare(sql) {
    const db = this;
    return {
      _args: [],
      bind(...args) {
        this._args = args;
        return this;
      },
      async run() {
        const s = sql.trim().replace(/\s+/g, " ");
        if (s.startsWith("DELETE FROM used_challenges")) {
          const cutoff = this._args[0];
          let changes = 0;
          for (const [k, v] of db.usedChallenges.entries()) {
            if (v < cutoff) {
              db.usedChallenges.delete(k);
              changes++;
            }
          }
          return { success: true, meta: { changes } };
        }
        if (s.startsWith("INSERT INTO used_challenges")) {
          const [id, exp] = this._args;
          if (db.usedChallenges.has(id)) throw new Error("UNIQUE constraint failed");
          db.usedChallenges.set(id, exp);
          return { success: true };
        }
        if (s.startsWith("INSERT INTO daily_quota")) {
          const [day] = this._args;
          db.dailyQuota.set(day, (db.dailyQuota.get(day) || 0) + 1);
          return { success: true };
        }
        if (s.startsWith("INSERT INTO sync_state")) {
          const [updatedAt] = this._args;
          db.syncState.set("opportunistic_reply_sync", {
            key: "opportunistic_reply_sync",
            updated_at: updatedAt,
            cursor_value: "",
          });
          return { success: true };
        }
        if (s.startsWith("INSERT INTO feedback_items")) {
          const [
            id,
            created_at,
            day_utc,
            category,
            brand_id,
            brand_name,
            wear_mode,
            app_version,
            wear_version,
            device_model,
            summary,
            contact,
            ip_day_hash,
            read_token_hash,
            user_token_hash,
            ticket_status,
            status_updated_at,
            diag_txt_gzip,
            diag_txt_bytes,
            snap_json_gzip,
            snap_json_bytes,
          ] = this._args;
          db.items.set(id, {
            id,
            created_at,
            day_utc,
            category,
            brand_id,
            brand_name,
            wear_mode,
            app_version,
            wear_version,
            device_model,
            summary,
            contact,
            ip_day_hash,
            read_token_hash,
            user_token_hash,
            feishu_record_id: "",
            ticket_status,
            reply_content: "",
            replied_at: null,
            status_updated_at,
            diag_txt_gzip,
            diag_txt_bytes,
            snap_json_gzip,
            snap_json_bytes,
            blobs_purged_at: null,
            sync_status: "pending",
            sync_error: "",
          });
          return { success: true };
        }
        if (s.startsWith("UPDATE feedback_items SET sync_status")) {
          const [status, err, feishuRecordId, id] = this._args;
          const row = db.items.get(id);
          if (row) {
            row.sync_status = status;
            row.sync_error = err;
            row.feishu_record_id = feishuRecordId || "";
          }
          return { success: true, meta: { changes: row ? 1 : 0 } };
        }
        if (s.startsWith("UPDATE feedback_items SET feishu_record_id = ?1 WHERE id = ?2")) {
          const [recId, id] = this._args;
          const row = db.items.get(id);
          if (row) row.feishu_record_id = recId;
          return { success: true, meta: { changes: row ? 1 : 0 } };
        }
        if (
          s.startsWith(
            "UPDATE feedback_items SET ticket_status = ?1, reply_content = ?2, replied_at = ?3, status_updated_at = ?4 WHERE id = ?5"
          )
        ) {
          const [ticketStatus, replyContent, repliedAt, statusUpdatedAt, id] = this._args;
          const row = db.items.get(id);
          if (row) {
            row.ticket_status = ticketStatus;
            row.reply_content = replyContent;
            row.replied_at = repliedAt;
            row.status_updated_at = statusUpdatedAt;
          }
          return { success: true, meta: { changes: row ? 1 : 0 } };
        }
        if (
          s.startsWith(
            "UPDATE feedback_items SET feishu_record_id = ?1, ticket_status = ?2, reply_content = ?3,"
          )
        ) {
          const [recId, ticketStatus, replyContent, repliedAt, statusUpdatedAt, id] = this._args;
          const row = db.items.get(id);
          if (row) {
            row.feishu_record_id = recId;
            row.ticket_status = ticketStatus;
            row.reply_content = replyContent;
            row.replied_at = repliedAt;
            row.status_updated_at = statusUpdatedAt;
          }
          return { success: true, meta: { changes: row ? 1 : 0 } };
        }
        if (s.startsWith("UPDATE feedback_items SET diag_txt_gzip = NULL")) {
          const [cutoffSec, purgedAtSec] = this._args;
          let changes = 0;
          for (const row of db.items.values()) {
            if (
              row.created_at < cutoffSec &&
              (row.diag_txt_gzip !== null || row.snap_json_gzip !== null)
            ) {
              row.diag_txt_gzip = null;
              row.snap_json_gzip = null;
              row.blobs_purged_at = purgedAtSec;
              changes++;
            }
          }
          return { success: true, meta: { changes } };
        }
        return { success: true };
      },
      async first() {
        const s = sql.trim().replace(/\s+/g, " ");
        if (s.startsWith("SELECT accepted_count FROM daily_quota")) {
          const [day] = this._args;
          if (!db.dailyQuota.has(day)) return null;
          return { accepted_count: db.dailyQuota.get(day) };
        }
        if (s.startsWith("SELECT updated_at FROM sync_state")) {
          return db.syncState.get("opportunistic_reply_sync") || null;
        }
        if (s.startsWith("SELECT COUNT(*) AS day_total")) {
          const [day, ipHash, hourCutoff] = this._args;
          let dayTotal = 0;
          let hourTotal = 0;
          for (const item of db.items.values()) {
            if (item.day_utc === day && item.ip_day_hash === ipHash) {
              dayTotal++;
              if (item.created_at >= hourCutoff) hourTotal++;
            }
          }
          return { day_total: dayTotal, hour_total: hourTotal };
        }
        if (s.includes("FROM feedback_items WHERE id = ?1")) {
          return db.items.get(this._args[0]) || null;
        }
        return null;
      },
    };
  }
}

async function gzipToBase64(text) {
  const bytes = new TextEncoder().encode(text);
  const cs = new CompressionStream("gzip");
  const stream = new Blob([bytes]).stream().pipeThrough(cs);
  const buf = new Uint8Array(await new Response(stream).arrayBuffer());
  return Buffer.from(buf).toString("base64");
}

async function solvePow(challenge, difficulty) {
  for (let i = 0; i < 2_000_000; i++) {
    const nonce = String(i);
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(`${challenge}:${nonce}`)
    );
    if (hasLeadingZeroBits(new Uint8Array(digest), difficulty)) {
      return nonce;
    }
  }
  throw new Error("PoW failed to converge");
}

function baseEnv(db, extra = {}) {
  return {
    DB: db,
    PUBLIC_BASE_URL: "https://feedback.otrong.com",
    POW_HMAC_SECRET: "unit-test-hmac-secret-0123456789abcdef",
    IP_HASH_SALT: "unit-test-ip-salt-0123456789abcdef",
    POW_DIFFICULTY: "12", // fast 12-bit (~4096 hashes) for unit tests
    CHALLENGE_TTL_SEC: "300",
    DAILY_GLOBAL_CAP: "2",
    PER_IP_HOURLY_CAP: "3",
    PER_IP_DAILY_CAP: "8",
    ...extra,
  };
}

test("redactDiagnosticPii strips VIN, MAC, mainland mobile phone, and license plate", () => {
  const dirty =
    "VIN=LNBSCU3H9PD123456 MAC=AA:BB:CC:11:22:33 phone=13812345678 plate=粤B12345D ok";
  const cleaned = redactDiagnosticPii(dirty);
  assert.equal(cleaned, "VIN=<VIN> MAC=<MAC> phone=<PHONE> plate=<PLATE> ok");
});

test("end-to-end challenge, PoW, Feishu Bitable Kanban sync, read-only viewer & replay/breaker guards", async () => {
  resetFeishuTokenCacheForTests();
  const db = new FakeD1();
  const feishuCalls = [];
  const originalFetch = globalThis.fetch;

  globalThis.fetch = async (url, init) => {
    const u = String(url);
    feishuCalls.push({
      url: u,
      method: init?.method || "GET",
      body: init?.body ? JSON.parse(init.body) : null,
    });
    if (u.includes("/auth/v3/tenant_access_token/internal")) {
      return new Response(
        JSON.stringify({ code: 0, tenant_access_token: "t-mock-feishu-token", expire: 7200 }),
        { status: 200 }
      );
    }
    if (u.includes("/bitable/v1/apps/")) {
      return new Response(
        JSON.stringify({ code: 0, data: { record: { record_id: "rec_123" } } }),
        { status: 200 }
      );
    }
    if (u.includes("open.feishu.cn/open-apis/bot/v2/hook/")) {
      return new Response(JSON.stringify({ code: 0 }), { status: 200 });
    }
    return originalFetch(url, init);
  };

  try {
    const env = baseEnv(db, {
      FEISHU_APP_ID: "cli_test123",
      FEISHU_APP_SECRET: "sec_test456",
      FEISHU_BITABLE_APP_TOKEN: "bascnTestApp",
      FEISHU_BITABLE_TABLE_ID: "tblTestKanban",
      FEISHU_BOT_WEBHOOK_URL: "https://open.feishu.cn/open-apis/bot/v2/hook/mock",
    });

    // 1. Missing X-PCC-Client header is rejected with 403
    const badHeaderResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/challenge"),
      env,
      {}
    );
    assert.equal(badHeaderResp.status, 403);

    // 2. Valid challenge request
    const chResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/challenge", {
        headers: {
          "x-pcc-client": "android-v1",
          "cf-connecting-ip": "113.88.12.45",
        },
      }),
      env,
      {}
    );
    assert.equal(chResp.status, 200);
    const chJson = await chResp.json();
    assert.equal(chJson.difficulty, 12);
    const nonce = await solvePow(chJson.challenge, chJson.difficulty);

    // 3. Submit valid feedback + diagnostics + widget snapshot
    const diagB64 = await gzipToBase64("version=0.7.9\nphone=13987654321\nstatus=armed");
    const snapB64 = await gzipToBase64(
      JSON.stringify({ schema: "pcc-widget-snapshot/v1", frames: [] })
    );

    const pendingTasks = [];
    const ctx = { waitUntil: (p) => pendingTasks.push(p) };

    const subResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({
          challenge: chJson.challenge,
          nonce,
          category: "brand_adapt",
          brandId: "MERCEDES",
          brandName: "梅赛德斯-奔驰",
          wearMode: "vela",
          appVersion: "0.7.9 (209)",
          wearVersion: "0.7.6",
          deviceModel: "Xiaomi 15 (SDK 35)",
          summary: "奔驰小组件点击空调拉起前台后状态回刷偏慢",
          contact: "wx: test_owner",
          diagnosticsGzipBase64: diagB64,
          snapshotGzipBase64: snapB64,
        }),
      }),
      env,
      ctx
    );
    assert.equal(subResp.status, 200);
    const subJson = await subResp.json();
    assert.equal(subJson.ok, true);
    assert.match(subJson.feedbackId, /^FB-\d{6}-[2-9A-Z]{4}$/);
    assert.match(subJson.userToken, /^[0-9a-f]{32}$/);
    assert.equal(subJson.status, "待排查");

    await Promise.all(pendingTasks);

    // Verify Feishu Bitable record payload & status synced
    const bitableCall = feishuCalls.find((c) => c.url.includes("/bitable/v1/apps/"));
    assert.ok(bitableCall, "Expected Feishu Bitable record creation call");
    assert.equal(bitableCall.body.fields["反馈单号"], subJson.feedbackId);
    assert.equal(bitableCall.body.fields["问题分类"], "新品牌适配");
    assert.equal(bitableCall.body.fields["穿戴通道"], "小米手环/Vela");
    assert.equal(bitableCall.body.fields["包含组件快照"], "是");
    assert.equal(bitableCall.body.fields["处理状态"], "待排查");
    const viewLink = bitableCall.body.fields["诊断与快照详情"].link;
    assert.ok(viewLink.startsWith(`https://feedback.otrong.com/v1/view/${subJson.feedbackId}?t=`));

    // Dual-token isolation: userToken must NOT open developer read-only diagnostic viewer!
    const userTokenViewAttempt = await worker.fetch(
      new Request(`https://feedback.otrong.com/v1/view/${subJson.feedbackId}?t=${subJson.userToken}`),
      env,
      {}
    );
    assert.equal(userTokenViewAttempt.status, 404);

    const storedRow = db.items.get(subJson.feedbackId);
    assert.equal(storedRow.sync_status, "synced");
    assert.equal(storedRow.feishu_record_id, "rec_123");

    // 4. Verify read-only viewer rejects wrong token & serves redacted diagnostics on valid token
    const badView = await worker.fetch(
      new Request(`https://feedback.otrong.com/v1/view/${subJson.feedbackId}?t=${"0".repeat(32)}`),
      env,
      {}
    );
    assert.equal(badView.status, 404);

    const okView = await worker.fetch(new Request(viewLink), env, {});
    assert.equal(okView.status, 200);
    const html = await okView.text();
    assert.ok(html.includes("&lt;PHONE&gt;"), "Viewer should contain server-redacted <PHONE>");
    assert.ok(!html.includes("13987654321"), "Raw phone number in log must be stripped");

    // 5. Replaying exact same challenge + nonce must return 409
    const replayResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({
          challenge: chJson.challenge,
          nonce,
          category: "other",
          summary: "尝试重放同一个挑战令牌",
        }),
      }),
      env,
      {}
    );
    assert.equal(replayResp.status, 409);

    // 6. Global daily cap (DAILY_GLOBAL_CAP = 2 in test env): 2nd succeeds, 3rd returns 429 DAILY_CAP_REACHED
    const ch2 = await (
      await worker.fetch(
        new Request("https://feedback.otrong.com/v1/challenge", {
          headers: { "x-pcc-client": "android-v1", "cf-connecting-ip": "113.88.12.45" },
        }),
        env,
        {}
      )
    ).json();
    const n2 = await solvePow(ch2.challenge, ch2.difficulty);
    const sub2 = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({ challenge: ch2.challenge, nonce: n2, summary: "第二条正常反馈单测试" }),
      }),
      env,
      {}
    );
    assert.equal(sub2.status, 200);

    const ch3 = await (
      await worker.fetch(
        new Request("https://feedback.otrong.com/v1/challenge", {
          headers: { "x-pcc-client": "android-v1", "cf-connecting-ip": "120.10.20.30" },
        }),
        env,
        {}
      )
    ).json();
    const n3 = await solvePow(ch3.challenge, ch3.difficulty);
    const sub3 = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "120.10.20.30",
        },
        body: JSON.stringify({ challenge: ch3.challenge, nonce: n3, summary: "第三条应当触发当日全局硬熔断" }),
      }),
      env,
      {}
    );
    assert.equal(sub3.status, 429);
    const sub3Json = await sub3.json();
    assert.equal(sub3Json.code, "DAILY_CAP_REACHED");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

async function gzipBytesRaw(text) {
  const bytes = new TextEncoder().encode(text);
  const cs = new CompressionStream("gzip");
  const stream = new Blob([bytes]).stream().pipeThrough(cs);
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

async function sha256HexNode(input) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

test("90-day snapshot purge clears only old blobs, sets blobs_purged_at, stays idempotent & preserves status/replies", async () => {
  const db = new FakeD1();
  const env = baseEnv(db, { BLOB_RETENTION_DAYS: "90" });
  const nowSec = Math.floor(Date.UTC(2026, 11, 23, 19, 0, 0) / 1000);
  const day = 86400;

  const oldToken = "a".repeat(32);
  const oldUserToken = "d".repeat(32);
  const freshToken = "b".repeat(32);
  const noBlobToken = "c".repeat(32);

  const diagBytes = await gzipBytesRaw("old diagnostic payload");
  const snapBytes = await gzipBytesRaw(JSON.stringify({ schema: "pcc-widget-snapshot/v1", frames: [] }));

  // 1. 91 days old with diag + snap + developer reply -> MUST purge blobs, keep summary & reply
  db.items.set("FB-260923-OLD1", {
    id: "FB-260923-OLD1",
    created_at: nowSec - 91 * day,
    day_utc: "2026-09-23",
    category: "brand_adapt",
    brand_id: "BMW",
    brand_name: "宝马",
    wear_mode: "vela",
    app_version: "0.7.0 (190)",
    wear_version: "0.6.8",
    device_model: "Xiaomi 14",
    summary: "超过 90 天的测试反馈摘要",
    contact: "wx: old_user",
    ip_day_hash: "1111111111111111",
    read_token_hash: await sha256HexNode(oldToken),
    user_token_hash: await sha256HexNode(oldUserToken),
    feishu_record_id: "rec_old",
    ticket_status: "已发布",
    reply_content: "宝马适配包已正式上线品牌中心",
    replied_at: nowSec - 85 * day,
    status_updated_at: nowSec - 85 * day,
    diag_txt_gzip: diagBytes,
    diag_txt_bytes: 22,
    snap_json_gzip: snapBytes,
    snap_json_bytes: 49,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // 2. 89 days old with diag + snap -> MUST NOT be purged
  db.items.set("FB-260925-NEW1", {
    id: "FB-260925-NEW1",
    created_at: nowSec - 89 * day,
    day_utc: "2026-09-25",
    category: "control",
    brand_id: "GALAXY",
    brand_name: "吉利银河",
    wear_mode: "android_watch",
    app_version: "0.7.1 (191)",
    wear_version: "0.6.9",
    device_model: "OPPO Find X8",
    summary: "未超过 90 天的测试反馈摘要",
    contact: "",
    ip_day_hash: "2222222222222222",
    read_token_hash: await sha256HexNode(freshToken),
    user_token_hash: "",
    feishu_record_id: "",
    ticket_status: "待排查",
    reply_content: "",
    replied_at: null,
    status_updated_at: nowSec - 89 * day,
    diag_txt_gzip: diagBytes,
    diag_txt_bytes: 22,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // 3. 95 days old without any blobs -> MUST stay untouched (blobs_purged_at remains null)
  db.items.set("FB-260919-NOBL", {
    id: "FB-260919-NOBL",
    created_at: nowSec - 95 * day,
    day_utc: "2026-09-19",
    category: "other",
    brand_id: "UNSELECTED",
    brand_name: "",
    wear_mode: "none",
    app_version: "0.6.9",
    wear_version: "",
    device_model: "Pixel 8",
    summary: "纯文字建议工单无附件",
    contact: "",
    ip_day_hash: "3333333333333333",
    read_token_hash: await sha256HexNode(noBlobToken),
    user_token_hash: "",
    feishu_record_id: "",
    ticket_status: "待排查",
    reply_content: "",
    replied_at: null,
    status_updated_at: nowSec - 95 * day,
    diag_txt_gzip: null,
    diag_txt_bytes: 0,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  db.usedChallenges.set("expired.ch", nowSec - 60);
  db.usedChallenges.set("active.ch", nowSec + 300);

  const pending = [];
  await worker.scheduled({ scheduledTime: nowSec * 1000 }, env, {
    waitUntil: (p) => pending.push(p),
  });
  await Promise.all(pending);

  const oldRow = db.items.get("FB-260923-OLD1");
  assert.equal(oldRow.diag_txt_gzip, null);
  assert.equal(oldRow.snap_json_gzip, null);
  assert.equal(oldRow.blobs_purged_at, nowSec);
  assert.equal(oldRow.summary, "超过 90 天的测试反馈摘要");
  assert.equal(oldRow.ticket_status, "已发布");
  assert.equal(oldRow.reply_content, "宝马适配包已正式上线品牌中心");

  // Purged >90-day ticket is STILL queryable via /v1/status with valid userToken!
  const statusResp = await worker.fetch(
    new Request("https://feedback.otrong.com/v1/status", {
      method: "POST",
      headers: {
        "x-pcc-client": "android-v1",
        "content-type": "application/json",
      },
      body: JSON.stringify({
        tickets: [{ feedbackId: "FB-260923-OLD1", userToken: oldUserToken }],
      }),
    }),
    env,
    {}
  );
  assert.equal(statusResp.status, 200);
  const statusJson = await statusResp.json();
  assert.equal(statusJson.items.length, 1);
  assert.equal(statusJson.items[0].status, "已发布");
  assert.equal(statusJson.items[0].replyContent, "宝马适配包已正式上线品牌中心");

  const rerun = await pruneExpiredRecords(env, nowSec + 3600);
  assert.equal(rerun.purgedCount, 0);

  const expDiag = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260923-OLD1?t=${oldToken}&raw=diag`),
    env,
    {}
  );
  assert.equal(expDiag.status, 410);

  const expHtmlResp = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260923-OLD1?t=${oldToken}`),
    env,
    {}
  );
  assert.equal(expHtmlResp.status, 200);
  const expHtml = await expHtmlResp.text();
  assert.ok(expHtml.includes("宝马适配包已正式上线品牌中心"));
  assert.ok(expHtml.includes("已发布"));
});

test("parseReplyFeedText supports both JSON manifests and Google Docs / Markdown [FB-*] ledger blocks", () => {
  const docText = `\uFEFF# 口袋车控云盘反馈回复台账

[FB-261224-A7K2]
status: pr_opened
updated: 2026-12-25 04:15
reply:
感谢反馈！问题已在 PR #402 修复：
1. 补齐状态同步；
2. 预计随 v0.10.2 发布。
---

## [fb-261224-dhjp] · 无需处理
状态：无需处理
更新时间：2026-12-25 05:00 CST
回复内容：长安引力域已在品牌中心收录 changan-v4，请绑定 4x2 控车小组件即可后台静默直控。
`;

  const items = parseReplyFeedText(docText);
  assert.equal(items.length, 2);
  assert.equal(items[0].feedbackId, "FB-261224-A7K2");
  assert.equal(items[0].status, "已提PR");
  assert.ok(items[0].replyContent.includes("PR #402"));
  assert.ok(items[0].replyContent.includes("2. 预计随 v0.10.2 发布。"));
  assert.ok(items[0].updatedAtSec > 0);

  assert.equal(items[1].feedbackId, "FB-261224-DHJP");
  assert.equal(items[1].status, "无需处理");
  assert.ok(items[1].replyContent.includes("changan-v4"));

  const fencedJson = "```json\n" + JSON.stringify({
    schema: "pcc-feedback-replies/v1",
    items: [
      {
        feedbackId: "FB-261224-9M3H",
        status: "已发布",
        replyContent: "小米汽车解锁需官方 App 二次确认属官方安全设计。",
        updatedAt: "2026-12-25T06:00:00+08:00",
      },
    ],
  }) + "\n```";

  const jsonItems = parseReplyFeedText(fencedJson);
  assert.equal(jsonItems.length, 1);
  assert.equal(jsonItems[0].feedbackId, "FB-261224-9M3H");
  assert.equal(jsonItems[0].status, "已发布");
  assert.equal(normalizeTicketStatus("PR已提"), "已提PR");
});

test("My Feedback /v1/status isolation, /v1/admin/reply Feishu writeback, Drive feed pull & Feishu manual edit sync", async () => {
  resetFeishuTokenCacheForTests();
  const db = new FakeD1();
  const feishuPuts = [];
  const originalFetch = globalThis.fetch;

  const userToken1 = "11223344556677889900aabbccddeeff";
  const userToken2 = "ffeeddccbbaa00998877665544332211";
  const adminSecret = "admin-super-secret-token-0123456789";

  db.items.set("FB-261224-AAA1", {
    id: "FB-261224-AAA1",
    created_at: 1798100000,
    day_utc: "2026-12-24",
    category: "control",
    brand_id: "LYNKCO",
    brand_name: "领克",
    wear_mode: "vela",
    app_version: "0.10.1 (231)",
    wear_version: "0.9.2",
    device_model: "Xiaomi 15",
    summary: "领克点击空调偶发超时",
    contact: "wx: secret_contact_must_not_leak",
    ip_day_hash: "abcd1234abcd1234",
    read_token_hash: await sha256HexNode("9".repeat(32)),
    user_token_hash: await sha256HexNode(userToken1),
    feishu_record_id: "rec_aaa1",
    ticket_status: "待排查",
    reply_content: "",
    replied_at: null,
    status_updated_at: 1798100000,
    diag_txt_gzip: null,
    diag_txt_bytes: 0,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // Ticket 2 simulates a legacy row without cached feishu_record_id
  db.items.set("FB-261224-BBB2", {
    id: "FB-261224-BBB2",
    created_at: 1798100500,
    day_utc: "2026-12-24",
    category: "brand_adapt",
    brand_id: "UNLISTED",
    brand_name: "未收录 · 大众安徽",
    wear_mode: "none",
    app_version: "0.10.1 (231)",
    wear_version: "",
    device_model: "vivo X200",
    summary: "申请适配大众安徽官方 4x2 小组件",
    contact: "qq: 123456",
    ip_day_hash: "ef012345ef012345",
    read_token_hash: await sha256HexNode("8".repeat(32)),
    user_token_hash: await sha256HexNode(userToken2),
    feishu_record_id: "",
    ticket_status: "待排查",
    reply_content: "",
    replied_at: null,
    status_updated_at: 1798100500,
    diag_txt_gzip: null,
    diag_txt_bytes: 0,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  let feishuSearchRecords = [
    {
      record_id: "rec_bbb2",
      fields: {
        反馈单号: [{ type: "text", text: "FB-261224-BBB2" }],
        处理状态: "待排查",
        回复内容: "",
      },
    },
  ];
  let driveFeedContent = `[FB-261224-BBB2]\nstatus: 已提PR\nupdated: 1798102000\nreply:\n大众安徽 v1 适配包已提交 PR #403，审核合并后即可在品牌中心下载。\n`;

  globalThis.fetch = async (url, init) => {
    const u = String(url);
    if (u.includes("/auth/v3/tenant_access_token/internal")) {
      return new Response(
        JSON.stringify({ code: 0, tenant_access_token: "t-mock-token", expire: 7200 }),
        { status: 200 }
      );
    }
    if (u.includes("/records/search")) {
      return new Response(
        JSON.stringify({ code: 0, data: { items: feishuSearchRecords } }),
        { status: 200 }
      );
    }
    if (u.includes("/bitable/v1/apps/") && init?.method === "PUT") {
      feishuPuts.push({ url: u, body: JSON.parse(init.body) });
      return new Response(JSON.stringify({ code: 0, data: {} }), { status: 200 });
    }
    if (u === "https://docs.google.com/document/d/mockDocId/export?format=txt") {
      return new Response(driveFeedContent, { status: 200 });
    }
    return originalFetch(url, init);
  };

  try {
    const env = baseEnv(db, {
      ADMIN_API_TOKEN: adminSecret,
      DRIVE_REPLIES_URL: "https://docs.google.com/document/d/mockDocId/export?format=txt",
      FEISHU_APP_ID: "cli_test",
      FEISHU_APP_SECRET: "sec_test",
      FEISHU_BITABLE_APP_TOKEN: "bascnApp",
      FEISHU_BITABLE_TABLE_ID: "tblKanban",
    });

    // 1. Unauthorized /v1/admin/reply is rejected with 401
    const unauthResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/admin/reply", {
        method: "POST",
        headers: {
          Authorization: "Bearer wrong-token",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ feedbackId: "FB-261224-AAA1", status: "已发布", replyContent: "hack" }),
      }),
      env,
      {}
    );
    assert.equal(unauthResp.status, 401);

    // 2. Authorized /v1/admin/reply updates D1 + syncs Feishu PUT
    const adminResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/admin/reply", {
        method: "POST",
        headers: {
          Authorization: `Bearer ${adminSecret}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          items: [
            {
              feedbackId: "FB-261224-AAA1",
              status: "跟进中",
              replyContent: "已收到您的领克诊断日志，正在核对小组件唤醒耗时。",
            },
          ],
        }),
      }),
      env,
      {}
    );
    assert.equal(adminResp.status, 200);
    const adminJson = await adminResp.json();
    assert.equal(adminJson.updatedCount, 1);
    assert.equal(feishuPuts.length, 1);
    assert.ok(feishuPuts[0].url.endsWith("/records/rec_aaa1"));
    assert.equal(feishuPuts[0].body.fields["处理状态"], "跟进中");
    assert.ok(feishuPuts[0].body.fields["回复内容"].includes("领克诊断日志"));

    // 3. Drive feed pull updates BBB2, auto-discovers rec_bbb2 via Feishu search, and syncs Feishu PUT
    const driveSync = await syncRepliesFromDriveUrl(env, 1798102100);
    assert.equal(driveSync.updatedCount, 1);
    assert.equal(db.items.get("FB-261224-BBB2").feishu_record_id, "rec_bbb2");
    assert.equal(db.items.get("FB-261224-BBB2").ticket_status, "已提PR");

    // 4. Feishu manual edit sync updates BBB2 to "已发布" when developer edits Bitable directly
    feishuSearchRecords = [
      {
        record_id: "rec_bbb2",
        fields: {
          反馈单号: [{ type: "text", text: "FB-261224-BBB2" }],
          处理状态: "已发布",
          回复内容: [{ type: "text", text: "大众安徽适配包已上架，请在品牌中心右上角刷新下载！" }],
        },
      },
    ];
    const feishuSync = await syncRepliesFromFeishu(env, 1798103000);
    assert.equal(feishuSync.updatedCount, 1);

    // Re-running older Drive feed timestamp (1798102000 < 1798103000) MUST NOT overwrite newer Feishu edit!
    const staleDriveSync = await syncRepliesFromDriveUrl(env, 1798103100);
    assert.equal(staleDriveSync.updatedCount, 0);
    assert.equal(db.items.get("FB-261224-BBB2").ticket_status, "已发布");

    // 5. Client /v1/status batch query: returns valid tokens only, strips contact/PII, ignores wrong token
    const clientResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/status", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
        },
        body: JSON.stringify({
          tickets: [
            { feedbackId: "FB-261224-AAA1", userToken: userToken1 },
            { feedbackId: "FB-261224-BBB2", userToken: "0".repeat(32) }, // wrong token -> skipped
            { feedbackId: "FB-261224-NONE", userToken: userToken2 }, // nonexistent -> skipped
          ],
        }),
      }),
      env,
      {}
    );
    assert.equal(clientResp.status, 200);
    const clientJson = await clientResp.json();
    assert.equal(clientJson.items.length, 1);
    assert.equal(clientJson.items[0].feedbackId, "FB-261224-AAA1");
    assert.equal(clientJson.items[0].status, "跟进中");
    assert.ok(clientJson.items[0].replyContent.includes("领克诊断日志"));
    assert.equal("contact" in clientJson.items[0], false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
