/**
 * Pocket Car Control — Read-Only Sanitized Feedback API for Authorized Agents (Hub #762)
 *
 * Security & Read-Only Invariants:
 * 1. Dedicated Worker secret `AGENT_READ_TOKEN` (>= 24 chars), constant-time SHA-256 + length comparison.
 *    Unconfigured secret disables the endpoint with HTTP 503 (`AGENT_API_DISABLED`).
 *    Missing/invalid credentials return uniform HTTP 401 (`UNAUTHORIZED`) without leaking item existence.
 * 2. Strict GET-only & read-only D1 wrapper (`wrapReadOnlyD1`): only frozen parameterized `SELECT` queries
 *    are permitted; any non-SELECT SQL or `.run()`/`.exec()`/`.batch()` mutation throws immediately.
 * 3. Dual-D1 coverage with explicit `source` tagging:
 *    - `env.DB` -> `pcc-feedback-db` (`feedback_items`, `source: "app"`)
 *    - `env.WEBSITE_DB` -> `pocket-car-control-feedback` (`feedback`, `source: "website"`)
 * 4. Hardcoded field whitelist + secondary PII/credential/UDID scrubbing across summaries, diag, and snap;
 *    sensitive columns (`contact`, `email`, `ip_day_hash`, `read_token_hash`, `user_token_hash`, etc.)
 *    are neither queried in SQL nor permitted through the response serializer.
 * 5. Hard pagination cap (`MAX_AGENT_PAGE_LIMIT = 50`) + zero-write per-IP rate limiting.
 * 6. All formatted timestamps are unified to Beijing Time (`UTC+8`, `+08:00`).
 */

export const AGENT_ENDPOINT_BASE = "/api/agent/feedback";
export const MIN_AGENT_TOKEN_LENGTH = 24;
export const DEFAULT_AGENT_PAGE_LIMIT = 20;
export const MAX_AGENT_PAGE_LIMIT = 50;
export const DEFAULT_AGENT_RATE_LIMIT_PER_MIN = 60;
const AGENT_RATE_LIMIT_WINDOW_MS = 60_000;
const MAX_RATE_LIMIT_BUCKETS = 1024;
const MAX_DIAG_PLAIN_BYTES = 64 * 1024;
const MAX_SNAP_PLAIN_BYTES = 256 * 1024;

const AGENT_FEEDBACK_ID_REGEX = /^[A-Za-z0-9_-]{4,64}$/;
const APP_TICKET_ID_REGEX = /^FB-\d{6}-[0-9A-Z]{4,8}$/i;
const BRAND_ID_FILTER_REGEX = /^[A-Za-z0-9_.-]{1,40}$/;

const ALLOWED_LIST_QUERY_PARAMS = Object.freeze(
  new Set([
    "source",
    "since",
    "until",
    "limit",
    "order",
    "cursor",
    "category",
    "status",
    "brand_id",
    "has_diag",
    "has_snap",
  ])
);

const ALLOWED_DETAIL_QUERY_PARAMS = Object.freeze(new Set(["source", "include_blobs"]));

export const AGENT_LIST_ITEM_WHITELIST = Object.freeze([
  "id",
  "source",
  "sourceDatabase",
  "sourceTable",
  "createdAt",
  "createdAtBeijing",
  "updatedAt",
  "updatedAtBeijing",
  "category",
  "categoryLabel",
  "status",
  "rawStatus",
  "brandId",
  "brandName",
  "wearMode",
  "wearModeLabel",
  "websiteDevice",
  "appVersion",
  "wearVersion",
  "deviceModel",
  "context",
  "summary",
  "replyContent",
  "repliedAt",
  "repliedAtBeijing",
  "hasDiag",
  "diagBytes",
  "diagExpired",
  "hasSnap",
  "snapBytes",
  "snapExpired",
  "blobsPurgedAt",
  "blobsPurgedAtBeijing",
]);

export const AGENT_DETAIL_ITEM_WHITELIST = Object.freeze([
  ...AGENT_LIST_ITEM_WHITELIST,
  "diagText",
  "snapJson",
]);

const FORBIDDEN_FIELD_KEY_REGEX =
  /(?:^|_)(?:contact|email|ip_day_hash|ip_hash|voter_hash|read_token|user_token|admin_api_token|agent_read_token|token_hash|secret|password|passwd|udid|imei|imsi|feishu_record_id|sync_status|sync_error|sponsor_ref)(?:$|_)/i;

const SNAPSHOT_SENSITIVE_KEY_REGEX =
  /^(?:contact|email|phone|mobile|token|access_token|refresh_token|read_token|user_token|api_key|apikey|secret|client_secret|app_secret|private_key|password|passwd|pwd|cookie|session_id|udid|device_udid|imei|imsi|iccid|vin|plate|license_plate)$/i;

const SNAPSHOT_HASH_PRESERVE_KEY_REGEX =
  /^(?:certificate|sha256|digest16|iconDigest16|dexSha256|nativeSha256|modelsSha256)$/i;

const APP_CATEGORY_LABELS = Object.freeze({
  control: "控车异常",
  wearable: "穿戴断连",
  ble_key: "蓝牙钥匙",
  brand_adapt: "新品牌适配",
  other: "建议与其他",
});

const APP_WEAR_MODE_LABELS = Object.freeze({
  vela: "小米手环/Vela",
  android_watch: "安卓手表APK",
  blueos: "蓝河手表(vivo)",
  zepp: "华米手表(Zepp)",
  auto: "自动(手环/安卓表)",
  none: "未连接",
});

const WEBSITE_DEVICE_TO_WEAR_MODE = Object.freeze({
  vivo: "blueos",
  watch: "android_watch",
  full: "vela",
  lite: "vela",
  zepp: "zepp",
  phone: "none",
  installer: "none",
  other: "none",
  "": "none",
});

const WEBSITE_STATUS_TO_UNIFIED = Object.freeze({
  new: "待排查",
  reviewed: "跟进中",
  resolved: "已发布",
});

const APP_LIST_SELECT_BODY = `SELECT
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
  ticket_status,
  reply_content,
  replied_at,
  status_updated_at,
  diag_txt_bytes,
  snap_json_bytes,
  blobs_purged_at,
  CASE WHEN diag_txt_gzip IS NOT NULL THEN 1 ELSE 0 END AS has_diag_blob,
  CASE WHEN snap_json_gzip IS NOT NULL THEN 1 ELSE 0 END AS has_snap_blob
FROM feedback_items
WHERE (?1 IS NULL OR created_at >= ?1)
  AND (?2 IS NULL OR created_at <= ?2)
  AND (?3 IS NULL OR category = ?3)
  AND (?4 IS NULL OR ticket_status = ?4)
  AND (?5 IS NULL OR brand_id = ?5)
  AND (?6 IS NULL OR (CASE WHEN diag_txt_gzip IS NOT NULL THEN 1 ELSE 0 END) = ?6)
  AND (?7 IS NULL OR (CASE WHEN snap_json_gzip IS NOT NULL THEN 1 ELSE 0 END) = ?7)`;

const WEBSITE_LIST_SELECT_BODY = `SELECT
  id,
  category,
  device,
  version,
  description,
  context,
  status,
  created_at
FROM feedback
WHERE (?1 IS NULL OR CAST(strftime('%s', created_at) AS INTEGER) >= ?1)
  AND (?2 IS NULL OR CAST(strftime('%s', created_at) AS INTEGER) <= ?2)
  AND (?3 IS NULL OR category = ?3)
  AND (?4 IS NULL OR status = ?4)`;

export const AGENT_SQL_TEMPLATES = Object.freeze({
  APP_LIST_DESC: `${APP_LIST_SELECT_BODY}\nORDER BY created_at DESC, id DESC\nLIMIT ?8`,
  APP_LIST_ASC: `${APP_LIST_SELECT_BODY}\nORDER BY created_at ASC, id ASC\nLIMIT ?8`,
  APP_DETAIL_WITH_BLOBS: `SELECT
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
  ticket_status,
  reply_content,
  replied_at,
  status_updated_at,
  diag_txt_bytes,
  snap_json_bytes,
  blobs_purged_at,
  diag_txt_gzip,
  snap_json_gzip
FROM feedback_items
WHERE id = ?1`,
  APP_DETAIL_NO_BLOBS: `SELECT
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
  ticket_status,
  reply_content,
  replied_at,
  status_updated_at,
  diag_txt_bytes,
  snap_json_bytes,
  blobs_purged_at,
  CASE WHEN diag_txt_gzip IS NOT NULL THEN 1 ELSE 0 END AS has_diag_blob,
  CASE WHEN snap_json_gzip IS NOT NULL THEN 1 ELSE 0 END AS has_snap_blob
FROM feedback_items
WHERE id = ?1`,
  WEBSITE_LIST_DESC: `${WEBSITE_LIST_SELECT_BODY}\nORDER BY CAST(strftime('%s', created_at) AS INTEGER) DESC, id DESC\nLIMIT ?5`,
  WEBSITE_LIST_ASC: `${WEBSITE_LIST_SELECT_BODY}\nORDER BY CAST(strftime('%s', created_at) AS INTEGER) ASC, id ASC\nLIMIT ?5`,
  WEBSITE_DETAIL: `SELECT
  id,
  category,
  device,
  version,
  description,
  context,
  status,
  created_at
FROM feedback
WHERE id = ?1`,
});

const agentMemoryRateBuckets = new Map();

export function resetAgentRateLimitForTests() {
  agentMemoryRateBuckets.clear();
}

export function isAgentFeedbackPath(pathname) {
  return pathname === AGENT_ENDPOINT_BASE || pathname.startsWith(`${AGENT_ENDPOINT_BASE}/`);
}

export function formatBeijingTimestamp(sec) {
  if (sec == null || !Number.isFinite(Number(sec))) return null;
  const cstMs = Math.floor(Number(sec)) * 1000 + 8 * 3600 * 1000;
  return new Date(cstMs).toISOString().slice(0, 19) + "+08:00";
}

/**
 * Strictly parses `since` / `until` query parameters.
 * Bare date/time strings without timezone offset are interpreted as Beijing Time (`UTC+8`).
 */
export function parseAgentQueryTimestampSec(raw, { isUpperBound = false } = {}) {
  const str = String(raw ?? "").trim();
  if (!str || str.length > 48) return null;

  if (/^\d{10}$/.test(str)) {
    const sec = Number.parseInt(str, 10);
    return sec >= 946684800 && sec <= 4102444800 ? sec : null;
  }
  if (/^\d{13}$/.test(str)) {
    const sec = Math.floor(Number.parseInt(str, 10) / 1000);
    return sec >= 946684800 && sec <= 4102444800 ? sec : null;
  }

  const dateOnlyMatch = str.match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (dateOnlyMatch) {
    const [, y, m, d] = dateOnlyMatch;
    const suffix = isUpperBound ? "T23:59:59+08:00" : "T00:00:00+08:00";
    const ms = Date.parse(`${y}-${m}-${d}${suffix}`);
    if (!Number.isFinite(ms)) return null;
    const sec = Math.floor(ms / 1000);
    return sec >= 946684800 && sec <= 4102444800 ? sec : null;
  }

  const bareCstMatch = str.match(
    /^(\d{4})[-/](\d{2})[-/](\d{2})[T\s](\d{2}):(\d{2})(?::(\d{2}))?(?:\s*(?:CST|UTC\+8))?$/i
  );
  if (bareCstMatch) {
    const [, y, m, d, hh, mm, ss = "00"] = bareCstMatch;
    const ms = Date.parse(`${y}-${m}-${d}T${hh}:${mm}:${ss}+08:00`);
    if (!Number.isFinite(ms)) return null;
    const sec = Math.floor(ms / 1000);
    return sec >= 946684800 && sec <= 4102444800 ? sec : null;
  }

  const explicitTzMatch = str.match(
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,6})?)?(?:Z|[+-]\d{2}:\d{2})$/i
  );
  if (explicitTzMatch) {
    const ms = Date.parse(str);
    if (!Number.isFinite(ms)) return null;
    const sec = Math.floor(ms / 1000);
    return sec >= 946684800 && sec <= 4102444800 ? sec : null;
  }

  return null;
}

/**
 * Parses `feedback.created_at` stored in `pocket-car-control-feedback` (SQLite `CURRENT_TIMESTAMP` UTC).
 */
export function parseWebsiteCreatedAtSec(raw) {
  if (typeof raw === "number" && Number.isFinite(raw)) {
    return raw > 1e12 ? Math.floor(raw / 1000) : Math.floor(raw);
  }
  const str = String(raw ?? "").trim();
  if (!str) return 0;
  if (/^\d{10,13}$/.test(str)) {
    const n = Number.parseInt(str, 10);
    return str.length >= 13 ? Math.floor(n / 1000) : n;
  }
  const sqliteUtcMatch = str.match(/^(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2}):(\d{2})(?:\.\d+)?$/);
  if (sqliteUtcMatch) {
    const [, y, m, d, hh, mm, ss] = sqliteUtcMatch;
    const ms = Date.parse(`${y}-${m}-${d}T${hh}:${mm}:${ss}Z`);
    return Number.isFinite(ms) ? Math.floor(ms / 1000) : 0;
  }
  const ms = Date.parse(str);
  return Number.isFinite(ms) && ms > 0 ? Math.floor(ms / 1000) : 0;
}

/**
 * Secondary PII, credential, token, private-key, and UDID scrubber for all agent-facing text.
 */
export function redactAgentTextPii(text, baseRedactFn) {
  if (!text) return "";
  const primary = typeof baseRedactFn === "function" ? baseRedactFn(String(text)) : String(text);
  return primary
    .replace(
      /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/g,
      "<REDACTED_KEY>"
    )
    .replace(/[A-Za-z0-9._%+-]+@(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,24}/g, "<EMAIL>")
    .replace(
      /\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{16,})\b/g,
      "<REDACTED_SECRET>"
    )
    .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]{12,}/gi, "Bearer <REDACTED_SECRET>")
    .replace(
      /\b(access_token|refresh_token|read_token|user_token|admin_api_token|agent_read_token|api_key|apikey|client_secret|app_secret|private_key|password|passwd|pwd|cookie|session_id)(\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,;'"&]+)/gi,
      "$1$2<REDACTED_SECRET>"
    )
    .replace(
      /\b(udid|device_udid|imei|imsi|iccid)(\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,;'"&]+)/gi,
      "$1$2<UDID>"
    )
    .replace(/(?<![0-9a-fA-F:-])0000[0-9a-fA-F]{4}-[0-9a-fA-F]{16}(?![0-9a-fA-F:-])/g, "<UDID>");
}

export function redactSnapshotObject(node, baseRedactFn, depth = 0) {
  if (depth > 32 || node == null) return null;
  if (typeof node === "string") {
    return redactAgentTextPii(node, baseRedactFn);
  }
  if (typeof node === "number" || typeof node === "boolean") {
    return node;
  }
  if (Array.isArray(node)) {
    return node.map((item) => redactSnapshotObject(item, baseRedactFn, depth + 1));
  }
  if (typeof node === "object") {
    const clean = {};
    for (const [key, val] of Object.entries(node)) {
      if (SNAPSHOT_SENSITIVE_KEY_REGEX.test(key)) {
        clean[key] = "<REDACTED>";
        continue;
      }
      if (
        typeof val === "string" &&
        SNAPSHOT_HASH_PRESERVE_KEY_REGEX.test(key) &&
        /^[0-9a-fA-F:]{16,128}$/.test(val)
      ) {
        clean[key] = val;
        continue;
      }
      clean[key] = redactSnapshotObject(val, baseRedactFn, depth + 1);
    }
    return clean;
  }
  return null;
}

/**
 * Wraps a D1 database binding so ONLY single-statement `SELECT` queries via `.first()` / `.all()` can run.
 */
export function wrapReadOnlyD1(rawDb, label = "D1") {
  if (!rawDb || typeof rawDb.prepare !== "function") {
    return null;
  }
  const FORBIDDEN_SQL_REGEX =
    /\b(?:INSERT|UPDATE|DELETE|DROP|ALTER|CREATE|REPLACE|ATTACH|DETACH|PRAGMA|VACUUM|REINDEX|BEGIN|COMMIT|ROLLBACK)\b/i;

  return Object.freeze({
    prepare(sql) {
      if (typeof sql !== "string") {
        throw new Error(`READONLY_SQL_VIOLATION(${label}): SQL must be a string`);
      }
      const trimmed = sql.trim();
      if (!/^SELECT\b/i.test(trimmed) || trimmed.includes(";") || FORBIDDEN_SQL_REGEX.test(trimmed)) {
        throw new Error(`READONLY_SQL_VIOLATION(${label}): only single SELECT queries are permitted`);
      }
      const underlying = rawDb.prepare(sql);
      const wrapStmt = (stmt) =>
        Object.freeze({
          bind(...args) {
            return wrapStmt(stmt.bind(...args));
          },
          async first() {
            return await stmt.first();
          },
          async all() {
            return await stmt.all();
          },
          async run() {
            throw new Error(`READONLY_MUTATION_FORBIDDEN(${label}): .run() is disabled`);
          },
          async raw() {
            throw new Error(`READONLY_MUTATION_FORBIDDEN(${label}): .raw() is disabled`);
          },
        });
      return wrapStmt(underlying);
    },
    async batch() {
      throw new Error(`READONLY_MUTATION_FORBIDDEN(${label}): .batch() is disabled`);
    },
    async exec() {
      throw new Error(`READONLY_MUTATION_FORBIDDEN(${label}): .exec() is disabled`);
    },
    async dump() {
      throw new Error(`READONLY_MUTATION_FORBIDDEN(${label}): .dump() is disabled`);
    },
  });
}

export function pickWhitelistedFields(record, whitelist) {
  const safe = {};
  for (const key of whitelist) {
    if (FORBIDDEN_FIELD_KEY_REGEX.test(key)) {
      throw new Error(`WHITELIST_INVARIANT_BROKEN: forbidden key ${key}`);
    }
    safe[key] = Object.prototype.hasOwnProperty.call(record, key) ? record[key] : null;
  }
  return safe;
}

export async function handleAgentFeedbackRequest(request, env, helpers) {
  const { normalizeTicketStatus, redactDiagnosticPii, gunzipBounded, toUint8Array, clampInt } =
    helpers;

  // 1. Secret existence & minimum entropy gate (never allow unconfigured access)
  const configuredSecret = String(env?.AGENT_READ_TOKEN || "").trim();
  if (configuredSecret.length < MIN_AGENT_TOKEN_LENGTH) {
    return jsonAgentResponse(
      {
        ok: false,
        code: "AGENT_API_DISABLED",
        message: "AGENT_READ_TOKEN 未配置或长度不足 24 位，只读接口已禁用",
      },
      503
    );
  }

  // 2. Zero-D1-write per-IP rate limiting (protects against brute-force & query floods)
  const clientIp = request.headers.get("cf-connecting-ip") || "0.0.0.0";
  if (env?.AGENT_READ_RATE_LIMIT && typeof env.AGENT_READ_RATE_LIMIT.limit === "function") {
    const edgeLimit = await env.AGENT_READ_RATE_LIMIT.limit({ key: `agent:${clientIp}` });
    if (!edgeLimit?.success) {
      return jsonAgentResponse(
        {
          ok: false,
          code: "RATE_LIMITED",
          message: "请求过于频繁，请稍后重试",
          retryAfterSec: 60,
        },
        429,
        { "Retry-After": "60" }
      );
    }
  }

  const limitPerMin = clampInt(
    env?.AGENT_RATE_LIMIT_PER_MIN,
    DEFAULT_AGENT_RATE_LIMIT_PER_MIN,
    1,
    600
  );
  const memRate = checkAgentMemoryRateLimit(clientIp, Date.now(), limitPerMin);
  if (!memRate.allowed) {
    return jsonAgentResponse(
      {
        ok: false,
        code: "RATE_LIMITED",
        message: "请求过于频繁，请稍后重试",
        retryAfterSec: memRate.retryAfterSec,
      },
      429,
      { "Retry-After": String(memRate.retryAfterSec) }
    );
  }

  // 3. Constant-time Bearer Token verification (uniform 401 on any auth failure)
  const authOk = await verifyBearerTokenConstantTime(
    request.headers.get("authorization"),
    configuredSecret
  );
  if (!authOk) {
    return jsonAgentResponse(
      { ok: false, code: "UNAUTHORIZED", message: "Unauthorized" },
      401,
      { "WWW-Authenticate": 'Bearer realm="pcc-agent-feedback"' }
    );
  }

  // 4. Strictly GET-only read endpoint
  if (request.method !== "GET") {
    return jsonAgentResponse(
      { ok: false, code: "METHOD_NOT_ALLOWED", message: "只读接口仅支持 GET 请求" },
      405,
      { Allow: "GET" }
    );
  }

  const url = new URL(request.url);
  const path = url.pathname;

  if (path === AGENT_ENDPOINT_BASE) {
    return await handleAgentFeedbackList(url, env, {
      normalizeTicketStatus,
      redactDiagnosticPii,
    });
  }

  const rawTail = path.slice(`${AGENT_ENDPOINT_BASE}/`.length);
  if (!rawTail || rawTail.includes("/")) {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_FEEDBACK_ID", message: "反馈单号格式无效" },
      400
    );
  }

  let decodedId;
  try {
    decodedId = decodeURIComponent(rawTail).trim();
  } catch {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_FEEDBACK_ID", message: "反馈单号编码无效" },
      400
    );
  }

  if (!AGENT_FEEDBACK_ID_REGEX.test(decodedId) || decodedId.includes("..")) {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_FEEDBACK_ID", message: "反馈单号格式无效" },
      400
    );
  }

  return await handleAgentFeedbackDetail(url, env, decodedId, {
    normalizeTicketStatus,
    redactDiagnosticPii,
    gunzipBounded,
    toUint8Array,
  });
}

async function handleAgentFeedbackList(url, env, { normalizeTicketStatus, redactDiagnosticPii }) {
  for (const key of url.searchParams.keys()) {
    if (!ALLOWED_LIST_QUERY_PARAMS.has(key)) {
      return jsonAgentResponse(
        {
          ok: false,
          code: "INVALID_PARAMETER",
          message: `不支持的查询参数: ${key}`,
        },
        400
      );
    }
  }

  const source = String(url.searchParams.get("source") || "all")
    .trim()
    .toLowerCase();
  if (source !== "all" && source !== "app" && source !== "website") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "source 仅支持 all、app 或 website" },
      400
    );
  }

  const order = String(url.searchParams.get("order") || "desc")
    .trim()
    .toLowerCase();
  if (order !== "desc" && order !== "asc") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "order 仅支持 desc 或 asc" },
      400
    );
  }

  let effectiveLimit = DEFAULT_AGENT_PAGE_LIMIT;
  let limitClamped = false;
  if (url.searchParams.has("limit")) {
    const rawLimit = String(url.searchParams.get("limit") || "").trim();
    if (!/^\d+$/.test(rawLimit)) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "limit 必须为正整数" },
        400
      );
    }
    const parsedLimit = Number.parseInt(rawLimit, 10);
    if (parsedLimit < 1) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "limit 必须大于等于 1" },
        400
      );
    }
    if (parsedLimit > MAX_AGENT_PAGE_LIMIT) {
      effectiveLimit = MAX_AGENT_PAGE_LIMIT;
      limitClamped = true;
    } else {
      effectiveLimit = parsedLimit;
    }
  }

  let sinceSec = null;
  if (url.searchParams.has("since")) {
    sinceSec = parseAgentQueryTimestampSec(url.searchParams.get("since"), { isUpperBound: false });
    if (sinceSec == null) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "since 时间格式无效" },
        400
      );
    }
  }

  let untilSec = null;
  if (url.searchParams.has("until")) {
    untilSec = parseAgentQueryTimestampSec(url.searchParams.get("until"), { isUpperBound: true });
    if (untilSec == null) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "until 时间格式无效" },
        400
      );
    }
  }

  if (sinceSec != null && untilSec != null && sinceSec > untilSec) {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_TIME_WINDOW", message: "since 不能晚于 until" },
      400
    );
  }

  let cursorAnchor = null;
  if (url.searchParams.has("cursor")) {
    cursorAnchor = decodeAgentCursor(url.searchParams.get("cursor"), order);
    if (!cursorAnchor) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_CURSOR", message: "分页游标 cursor 无效或与排序方向不匹配" },
        400
      );
    }
  }

  let categoryFilter = null;
  if (url.searchParams.has("category")) {
    const rawCat = String(url.searchParams.get("category") || "").trim();
    if (!rawCat || rawCat.length > 32 || /[\x00-\x1F\x7F;'"\\]/.test(rawCat)) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "category 参数无效" },
        400
      );
    }
    categoryFilter = rawCat;
  }

  let rawStatusFilter = null;
  if (url.searchParams.has("status")) {
    const rawSt = String(url.searchParams.get("status") || "").trim();
    if (!rawSt || rawSt.length > 32 || /[\x00-\x1F\x7F;'"\\]/.test(rawSt)) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "status 参数无效" },
        400
      );
    }
    rawStatusFilter = rawSt;
  }

  let brandIdFilter = null;
  if (url.searchParams.has("brand_id")) {
    const rawBrand = String(url.searchParams.get("brand_id") || "").trim();
    if (!BRAND_ID_FILTER_REGEX.test(rawBrand)) {
      return jsonAgentResponse(
        { ok: false, code: "INVALID_PARAMETER", message: "brand_id 参数无效" },
        400
      );
    }
    brandIdFilter = rawBrand.toUpperCase();
  }

  const hasDiagFilter = parseOptionalBooleanParam(url.searchParams, "has_diag");
  if (hasDiagFilter === "INVALID") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "has_diag 仅支持 true/false 或 1/0" },
      400
    );
  }
  const hasSnapFilter = parseOptionalBooleanParam(url.searchParams, "has_snap");
  if (hasSnapFilter === "INVALID") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "has_snap 仅支持 true/false 或 1/0" },
      400
    );
  }

  const appRoDb = wrapReadOnlyD1(env?.DB, "pcc-feedback-db");
  const websiteRoDb = wrapReadOnlyD1(env?.WEBSITE_DB, "pocket-car-control-feedback");

  if ((source === "app" || source === "all") && !appRoDb) {
    return jsonAgentResponse(
      { ok: false, code: "DB_NOT_BOUND", message: "主反馈库 DB (pcc-feedback-db) 未绑定" },
      503
    );
  }
  if (source === "website" && !websiteRoDb) {
    return jsonAgentResponse(
      {
        ok: false,
        code: "WEBSITE_DB_NOT_BOUND",
        message: "官网反馈库 WEBSITE_DB (pocket-car-control-feedback) 未绑定",
      },
      503
    );
  }

  let sqlSinceSec = sinceSec;
  let sqlUntilSec = untilSec;
  if (cursorAnchor) {
    if (order === "desc") {
      sqlUntilSec = sqlUntilSec != null ? Math.min(sqlUntilSec, cursorAnchor.createdAt) : cursorAnchor.createdAt;
    } else {
      sqlSinceSec = sqlSinceSec != null ? Math.max(sqlSinceSec, cursorAnchor.createdAt) : cursorAnchor.createdAt;
    }
  }

  const perDbFetchLimit = cursorAnchor
    ? Math.min(effectiveLimit + 16, MAX_AGENT_PAGE_LIMIT + 16)
    : effectiveLimit + 1;

  const wantApp = source === "all" || source === "app";
  const websiteFilterCompatible =
    brandIdFilter == null && hasDiagFilter !== true && hasSnapFilter !== true;
  const wantWebsite =
    (source === "all" || source === "website") && Boolean(websiteRoDb) && websiteFilterCompatible;

  const appItems = [];
  const websiteItems = [];

  if (wantApp && appRoDb) {
    const appSql =
      order === "asc" ? AGENT_SQL_TEMPLATES.APP_LIST_ASC : AGENT_SQL_TEMPLATES.APP_LIST_DESC;
    const appStatusParam = rawStatusFilter ? normalizeTicketStatus(rawStatusFilter) : null;
    const diagBit = hasDiagFilter == null ? null : hasDiagFilter ? 1 : 0;
    const snapBit = hasSnapFilter == null ? null : hasSnapFilter ? 1 : 0;

    const appRes = await appRoDb
      .prepare(appSql)
      .bind(
        sqlSinceSec,
        sqlUntilSec,
        categoryFilter,
        appStatusParam,
        brandIdFilter,
        diagBit,
        snapBit,
        perDbFetchLimit
      )
      .all();
    const rows = Array.isArray(appRes?.results) ? appRes.results : [];
    for (const row of rows) {
      appItems.push(
        mapAppRowToWhitelistedItem(row, {
          normalizeTicketStatus,
          redactDiagnosticPii,
          isDetail: false,
        })
      );
    }
  }

  let websiteQueried = false;
  if (wantWebsite && websiteRoDb) {
    const websiteStatusParam = rawStatusFilter ? mapFilterToWebsiteStatus(rawStatusFilter) : null;
    if (rawStatusFilter == null || websiteStatusParam != null) {
      websiteQueried = true;
      const webSql =
        order === "asc"
          ? AGENT_SQL_TEMPLATES.WEBSITE_LIST_ASC
          : AGENT_SQL_TEMPLATES.WEBSITE_LIST_DESC;
      const webRes = await websiteRoDb
        .prepare(webSql)
        .bind(sqlSinceSec, sqlUntilSec, categoryFilter, websiteStatusParam, perDbFetchLimit)
        .all();
      const rows = Array.isArray(webRes?.results) ? webRes.results : [];
      for (const row of rows) {
        websiteItems.push(
          mapWebsiteRowToWhitelistedItem(row, {
            redactDiagnosticPii,
            isDetail: false,
          })
        );
      }
    }
  }

  let merged = [...appItems, ...websiteItems];
  merged.sort((a, b) => compareAgentItems(a, b, order));

  if (cursorAnchor) {
    merged = merged.filter((item) => compareAgentItems(item, cursorAnchor, order) > 0);
  }

  const hasMore = merged.length > effectiveLimit;
  const pageItems = merged.slice(0, effectiveLimit);
  const lastItem = pageItems.length > 0 ? pageItems[pageItems.length - 1] : null;
  const nextCursor = hasMore && lastItem ? encodeAgentCursor(lastItem, order) : null;

  let latestSec = null;
  let oldestSec = null;
  let appReturned = 0;
  let websiteReturned = 0;
  for (const item of pageItems) {
    if (item.source === "app") appReturned++;
    if (item.source === "website") websiteReturned++;
    if (latestSec == null || item.createdAt > latestSec) latestSec = item.createdAt;
    if (oldestSec == null || item.createdAt < oldestSec) oldestSec = item.createdAt;
  }

  const nowSec = Math.floor(Date.now() / 1000);
  return jsonAgentResponse(
    {
      ok: true,
      timezone: "Asia/Shanghai (UTC+8)",
      serverTime: nowSec,
      serverTimeBeijing: formatBeijingTimestamp(nowSec),
      sources: {
        app: {
          database: "pcc-feedback-db",
          table: "feedback_items",
          bound: Boolean(appRoDb),
          queried: Boolean(wantApp && appRoDb),
          returned: appReturned,
        },
        website: {
          database: "pocket-car-control-feedback",
          table: "feedback",
          bound: Boolean(websiteRoDb),
          queried: websiteQueried,
          returned: websiteReturned,
        },
      },
      pagination: {
        limit: effectiveLimit,
        maxLimit: MAX_AGENT_PAGE_LIMIT,
        limitClamped,
        order,
        returned: pageItems.length,
        hasMore,
        nextCursor,
        since: sinceSec,
        sinceBeijing: sinceSec != null ? formatBeijingTimestamp(sinceSec) : null,
        until: untilSec,
        untilBeijing: untilSec != null ? formatBeijingTimestamp(untilSec) : null,
        latestCreatedAt: latestSec,
        latestCreatedAtBeijing: latestSec != null ? formatBeijingTimestamp(latestSec) : null,
        oldestCreatedAt: oldestSec,
        oldestCreatedAtBeijing: oldestSec != null ? formatBeijingTimestamp(oldestSec) : null,
      },
      items: pageItems,
    },
    200
  );
}

async function handleAgentFeedbackDetail(
  url,
  env,
  rawId,
  { normalizeTicketStatus, redactDiagnosticPii, gunzipBounded, toUint8Array }
) {
  for (const key of url.searchParams.keys()) {
    if (!ALLOWED_DETAIL_QUERY_PARAMS.has(key)) {
      return jsonAgentResponse(
        {
          ok: false,
          code: "INVALID_PARAMETER",
          message: `不支持的查询参数: ${key}`,
        },
        400
      );
    }
  }

  const source = String(url.searchParams.get("source") || "auto")
    .trim()
    .toLowerCase();
  if (source !== "auto" && source !== "app" && source !== "website") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "source 仅支持 auto、app 或 website" },
      400
    );
  }

  const includeBlobsParam = parseOptionalBooleanParam(url.searchParams, "include_blobs");
  if (includeBlobsParam === "INVALID") {
    return jsonAgentResponse(
      { ok: false, code: "INVALID_PARAMETER", message: "include_blobs 仅支持 true/false 或 1/0" },
      400
    );
  }
  const includeBlobs = includeBlobsParam == null ? true : includeBlobsParam;

  const appRoDb = wrapReadOnlyD1(env?.DB, "pcc-feedback-db");
  const websiteRoDb = wrapReadOnlyD1(env?.WEBSITE_DB, "pocket-car-control-feedback");

  if (source === "app" && !appRoDb) {
    return jsonAgentResponse(
      { ok: false, code: "DB_NOT_BOUND", message: "主反馈库 DB (pcc-feedback-db) 未绑定" },
      503
    );
  }
  if (source === "website" && !websiteRoDb) {
    return jsonAgentResponse(
      {
        ok: false,
        code: "WEBSITE_DB_NOT_BOUND",
        message: "官网反馈库 WEBSITE_DB (pocket-car-control-feedback) 未绑定",
      },
      503
    );
  }

  const looksLikeAppTicket = APP_TICKET_ID_REGEX.test(rawId);
  const searchOrder =
    source === "app"
      ? ["app"]
      : source === "website"
        ? ["website"]
        : looksLikeAppTicket
          ? ["app", "website"]
          : ["website", "app"];

  let foundItem = null;
  for (const target of searchOrder) {
    if (target === "app" && appRoDb) {
      const normalizedAppId = looksLikeAppTicket ? rawId.toUpperCase() : rawId;
      const sql = includeBlobs
        ? AGENT_SQL_TEMPLATES.APP_DETAIL_WITH_BLOBS
        : AGENT_SQL_TEMPLATES.APP_DETAIL_NO_BLOBS;
      const row = await appRoDb.prepare(sql).bind(normalizedAppId).first();
      if (row) {
        let diagText = null;
        let snapJson = null;
        if (includeBlobs && row.diag_txt_gzip) {
          const plain = await gunzipBounded(
            toUint8Array(row.diag_txt_gzip),
            MAX_DIAG_PLAIN_BYTES + 4096
          );
          if (plain) {
            diagText = redactAgentTextPii(new TextDecoder().decode(plain), redactDiagnosticPii);
          }
        }
        if (includeBlobs && row.snap_json_gzip) {
          const plain = await gunzipBounded(
            toUint8Array(row.snap_json_gzip),
            MAX_SNAP_PLAIN_BYTES + 4096
          );
          if (plain) {
            try {
              const parsed = JSON.parse(new TextDecoder().decode(plain));
              snapJson = redactSnapshotObject(parsed, redactDiagnosticPii);
            } catch {
              snapJson = null;
            }
          }
        }
        foundItem = mapAppRowToWhitelistedItem(row, {
          normalizeTicketStatus,
          redactDiagnosticPii,
          isDetail: true,
          diagText,
          snapJson,
        });
        break;
      }
    }

    if (target === "website" && websiteRoDb) {
      let row = await websiteRoDb.prepare(AGENT_SQL_TEMPLATES.WEBSITE_DETAIL).bind(rawId).first();
      if (!row && rawId !== rawId.toLowerCase()) {
        row = await websiteRoDb
          .prepare(AGENT_SQL_TEMPLATES.WEBSITE_DETAIL)
          .bind(rawId.toLowerCase())
          .first();
      }
      if (row) {
        foundItem = mapWebsiteRowToWhitelistedItem(row, {
          redactDiagnosticPii,
          isDetail: true,
        });
        break;
      }
    }
  }

  if (!foundItem) {
    return jsonAgentResponse(
      { ok: false, code: "NOT_FOUND", message: "Feedback item not found" },
      404
    );
  }

  const nowSec = Math.floor(Date.now() / 1000);
  return jsonAgentResponse(
    {
      ok: true,
      timezone: "Asia/Shanghai (UTC+8)",
      serverTime: nowSec,
      serverTimeBeijing: formatBeijingTimestamp(nowSec),
      item: foundItem,
    },
    200
  );
}

function mapAppRowToWhitelistedItem(
  row,
  { normalizeTicketStatus, redactDiagnosticPii, isDetail, diagText = null, snapJson = null }
) {
  const createdSec = Number(row.created_at || 0);
  const repliedSec = row.replied_at != null ? Number(row.replied_at) : null;
  const updatedSec =
    row.status_updated_at != null
      ? Number(row.status_updated_at)
      : repliedSec != null
        ? repliedSec
        : createdSec;
  const purgedSec = row.blobs_purged_at != null ? Number(row.blobs_purged_at) : null;

  const hasDiagBlob =
    row.has_diag_blob != null ? Number(row.has_diag_blob) === 1 : Boolean(row.diag_txt_gzip);
  const hasSnapBlob =
    row.has_snap_blob != null ? Number(row.has_snap_blob) === 1 : Boolean(row.snap_json_gzip);
  const diagBytes = Number(row.diag_txt_bytes || 0);
  const snapBytes = Number(row.snap_json_bytes || 0);

  const rawCategory = String(row.category || "other");
  const rawWearMode = String(row.wear_mode || "none");
  const rawStatus = String(row.ticket_status || "待排查");

  const mapped = {
    id: String(row.id || ""),
    source: "app",
    sourceDatabase: "pcc-feedback-db",
    sourceTable: "feedback_items",
    createdAt: createdSec,
    createdAtBeijing: formatBeijingTimestamp(createdSec),
    updatedAt: updatedSec,
    updatedAtBeijing: formatBeijingTimestamp(updatedSec),
    category: rawCategory,
    categoryLabel: APP_CATEGORY_LABELS[rawCategory] || rawCategory,
    status: normalizeTicketStatus(rawStatus),
    rawStatus,
    brandId: String(row.brand_id || "UNKNOWN"),
    brandName: redactAgentTextPii(String(row.brand_name || row.brand_id || ""), redactDiagnosticPii),
    wearMode: rawWearMode,
    wearModeLabel: APP_WEAR_MODE_LABELS[rawWearMode] || rawWearMode,
    websiteDevice: "",
    appVersion: redactAgentTextPii(String(row.app_version || ""), redactDiagnosticPii),
    wearVersion: redactAgentTextPii(String(row.wear_version || ""), redactDiagnosticPii),
    deviceModel: redactAgentTextPii(String(row.device_model || ""), redactDiagnosticPii),
    context: "",
    summary: redactAgentTextPii(String(row.summary || ""), redactDiagnosticPii),
    replyContent: redactAgentTextPii(String(row.reply_content || ""), redactDiagnosticPii),
    repliedAt: repliedSec,
    repliedAtBeijing: repliedSec != null ? formatBeijingTimestamp(repliedSec) : null,
    hasDiag: hasDiagBlob,
    diagBytes,
    diagExpired: !hasDiagBlob && diagBytes > 0,
    hasSnap: hasSnapBlob,
    snapBytes,
    snapExpired: !hasSnapBlob && snapBytes > 0,
    blobsPurgedAt: purgedSec,
    blobsPurgedAtBeijing: purgedSec != null ? formatBeijingTimestamp(purgedSec) : null,
  };

  if (isDetail) {
    mapped.diagText = diagText;
    mapped.snapJson = snapJson;
    return pickWhitelistedFields(mapped, AGENT_DETAIL_ITEM_WHITELIST);
  }
  return pickWhitelistedFields(mapped, AGENT_LIST_ITEM_WHITELIST);
}

function mapWebsiteRowToWhitelistedItem(row, { redactDiagnosticPii, isDetail }) {
  const createdSec = parseWebsiteCreatedAtSec(row.created_at);
  const rawDevice = String(row.device || "").trim();
  const mappedWearMode = Object.prototype.hasOwnProperty.call(WEBSITE_DEVICE_TO_WEAR_MODE, rawDevice)
    ? WEBSITE_DEVICE_TO_WEAR_MODE[rawDevice]
    : "none";
  const rawStatus = String(row.status || "new").trim();
  const unifiedStatus = Object.prototype.hasOwnProperty.call(WEBSITE_STATUS_TO_UNIFIED, rawStatus)
    ? WEBSITE_STATUS_TO_UNIFIED[rawStatus]
    : rawStatus;
  const cleanContext = redactAgentTextPii(String(row.context || ""), redactDiagnosticPii);
  const rawCategory = redactAgentTextPii(String(row.category || ""), redactDiagnosticPii);

  const mapped = {
    id: String(row.id || ""),
    source: "website",
    sourceDatabase: "pocket-car-control-feedback",
    sourceTable: "feedback",
    createdAt: createdSec,
    createdAtBeijing: formatBeijingTimestamp(createdSec),
    updatedAt: createdSec,
    updatedAtBeijing: formatBeijingTimestamp(createdSec),
    category: rawCategory,
    categoryLabel: rawCategory,
    status: unifiedStatus,
    rawStatus,
    brandId: "",
    brandName: "",
    wearMode: mappedWearMode,
    wearModeLabel: APP_WEAR_MODE_LABELS[mappedWearMode] || "",
    websiteDevice: rawDevice,
    appVersion: redactAgentTextPii(String(row.version || ""), redactDiagnosticPii),
    wearVersion: "",
    deviceModel: cleanContext,
    context: cleanContext,
    summary: redactAgentTextPii(String(row.description || ""), redactDiagnosticPii),
    replyContent: "",
    repliedAt: null,
    repliedAtBeijing: null,
    hasDiag: false,
    diagBytes: 0,
    diagExpired: false,
    hasSnap: false,
    snapBytes: 0,
    snapExpired: false,
    blobsPurgedAt: null,
    blobsPurgedAtBeijing: null,
  };

  if (isDetail) {
    mapped.diagText = null;
    mapped.snapJson = null;
    return pickWhitelistedFields(mapped, AGENT_DETAIL_ITEM_WHITELIST);
  }
  return pickWhitelistedFields(mapped, AGENT_LIST_ITEM_WHITELIST);
}

function mapFilterToWebsiteStatus(raw) {
  const key = String(raw || "")
    .trim()
    .toLowerCase();
  if (["new", "pending", "triage", "待排查", "待处理"].includes(key)) return "new";
  if (
    [
      "reviewed",
      "in_progress",
      "investigating",
      "跟进中",
      "处理中",
      "排查中",
      "pr_opened",
      "pr",
      "已提pr",
      "pr已提",
      "待发版",
    ].includes(key)
  ) {
    return "reviewed";
  }
  if (
    [
      "resolved",
      "released",
      "done",
      "已发布",
      "已解决",
      "已上线",
      "no_action",
      "wontfix",
      "closed",
      "无需处理",
      "不予适配",
    ].includes(key)
  ) {
    return "resolved";
  }
  return null;
}

function compareAgentItems(a, b, order) {
  if (a.createdAt !== b.createdAt) {
    return order === "asc" ? a.createdAt - b.createdAt : b.createdAt - a.createdAt;
  }
  if (a.source !== b.source) {
    return a.source < b.source ? -1 : 1;
  }
  if (a.id !== b.id) {
    if (order === "asc") {
      return a.id < b.id ? -1 : 1;
    }
    return a.id > b.id ? -1 : 1;
  }
  return 0;
}

function encodeAgentCursor(item, order) {
  const json = JSON.stringify({
    v: 1,
    o: order,
    t: item.createdAt,
    s: item.source,
    id: item.id,
  });
  const bytes = new TextEncoder().encode(json);
  let bin = "";
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function decodeAgentCursor(rawCursor, expectedOrder) {
  const str = String(rawCursor || "").trim();
  if (!str || str.length > 256 || !/^[A-Za-z0-9_-]+$/.test(str)) return null;
  try {
    let b64 = str.replace(/-/g, "+").replace(/_/g, "/");
    while (b64.length % 4 !== 0) b64 += "=";
    const bin = atob(b64);
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    const parsed = JSON.parse(new TextDecoder().decode(bytes));
    if (
      !parsed ||
      parsed.v !== 1 ||
      parsed.o !== expectedOrder ||
      !Number.isInteger(parsed.t) ||
      (parsed.s !== "app" && parsed.s !== "website") ||
      typeof parsed.id !== "string" ||
      !AGENT_FEEDBACK_ID_REGEX.test(parsed.id)
    ) {
      return null;
    }
    return {
      createdAt: parsed.t,
      source: parsed.s,
      id: parsed.id,
    };
  } catch {
    return null;
  }
}

function parseOptionalBooleanParam(searchParams, key) {
  if (!searchParams.has(key)) return null;
  const val = String(searchParams.get(key) || "")
    .trim()
    .toLowerCase();
  if (val === "true" || val === "1") return true;
  if (val === "false" || val === "0") return false;
  return "INVALID";
}

function checkAgentMemoryRateLimit(clientIp, nowMs, limitPerMin) {
  if (agentMemoryRateBuckets.size >= MAX_RATE_LIMIT_BUCKETS) {
    for (const [k, bucket] of agentMemoryRateBuckets.entries()) {
      if (nowMs >= bucket.resetAtMs) {
        agentMemoryRateBuckets.delete(k);
      }
    }
    if (agentMemoryRateBuckets.size >= MAX_RATE_LIMIT_BUCKETS) {
      const oldestKey = agentMemoryRateBuckets.keys().next().value;
      if (oldestKey !== undefined) agentMemoryRateBuckets.delete(oldestKey);
    }
  }

  const existing = agentMemoryRateBuckets.get(clientIp);
  if (!existing || nowMs >= existing.resetAtMs) {
    agentMemoryRateBuckets.set(clientIp, {
      count: 1,
      resetAtMs: nowMs + AGENT_RATE_LIMIT_WINDOW_MS,
    });
    return { allowed: true, retryAfterSec: 0 };
  }

  if (existing.count >= limitPerMin) {
    const retryAfterSec = Math.max(1, Math.ceil((existing.resetAtMs - nowMs) / 1000));
    return { allowed: false, retryAfterSec };
  }

  existing.count += 1;
  return { allowed: true, retryAfterSec: 0 };
}

async function verifyBearerTokenConstantTime(rawAuthHeader, expectedSecret) {
  const headerStr = String(rawAuthHeader || "");
  const match = headerStr.match(/^Bearer\s+(\S+)\s*$/i);
  const hasBearerFormat = Boolean(match);
  const candidate = match ? match[1] : "";

  const expectedBytes = new TextEncoder().encode(expectedSecret);
  const candidateBytes = new TextEncoder().encode(candidate);

  const [expectedDigestBuf, candidateDigestBuf] = await Promise.all([
    crypto.subtle.digest("SHA-256", expectedBytes),
    crypto.subtle.digest("SHA-256", candidateBytes),
  ]);

  const expectedDigest = new Uint8Array(expectedDigestBuf);
  const candidateDigest = new Uint8Array(candidateDigestBuf);

  let diff = expectedBytes.byteLength ^ candidateBytes.byteLength;
  for (let i = 0; i < expectedDigest.byteLength; i++) {
    diff |= expectedDigest[i] ^ candidateDigest[i];
  }

  return hasBearerFormat && diff === 0;
}

function jsonAgentResponse(payload, status, extraHeaders = {}) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "private, no-store",
      "X-Content-Type-Options": "nosniff",
      "X-Robots-Tag": "noindex, nofollow",
      ...extraHeaders,
    },
  });
}
