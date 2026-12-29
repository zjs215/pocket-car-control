# 口袋车控 · 意见反馈、我的反馈进度与脱敏日志防刷网关（Cloudflare Worker + D1 + 飞书看板 + 云盘回复同步）

本目录包含 `feedback.otrong.com` 独立防刷反馈网关的完整服务端源码、D1 表结构、飞书多维表格 13 列看板一键建表与增量补列脚本、云盘回复批量推送脚本及 Node 自动化测试。

## 1. 飞书多维表格看板准备与存量表升级

1. 打开[飞书开放平台](https://open.feishu.cn/app)创建**企业自建应用**（个人免费租户即可），记录 `App ID`（`FEISHU_APP_ID`）与 `App Secret`（`FEISHU_APP_SECRET`）。
2. 在应用的「权限管理」中开通多维表格权限：`bitable:app`（查看、评论、编辑和管理多维表格），并在「版本管理与发布」创建一个应用版本立即生效。
3. 在飞书云文档新建一个空白多维表格，点击右上角「`...` → 更多 → 添加文档应用」，搜索刚才创建的自建应用并授予**可编辑**权限；从浏览器地址栏复制 `app_token`（形如 `https://xxx.feishu.cn/base/<FEISHU_BITABLE_APP_TOKEN>?table=...`）。
4. **新建表格**：在本地运行一键初始化脚本，自动生成 13 列标准字段（含 `处理状态` 与 `回复内容`）及**处理进度看板**视图：
   ```bash
   FEISHU_APP_ID=cli_xxx \
   FEISHU_APP_SECRET=xxx \
   FEISHU_BITABLE_APP_TOKEN=bascnxxx \
   node cloudflare/feedback-worker/scripts/init-feishu-bitable.mjs
   ```
   终端会输出生成的 `FEISHU_BITABLE_TABLE_ID=tblxxx`。
5. **存量表格无损补齐「处理状态」与「标准回复」列 + 去重台账回填 + 单行落库抽查**（幂等执行，保留全量既有列与单选选项 ID，新工单默认写入 `待处理`）：
   ```bash
   FEISHU_APP_ID=cli_xxx \
   FEISHU_APP_SECRET=xxx \
   FEISHU_BITABLE_APP_TOKEN=bascnxxx \
   FEISHU_BITABLE_TABLE_ID=tblxxx \
   ADMIN_API_TOKEN=xxx \
   node cloudflare/feedback-worker/scripts/migrate-feishu-reply-columns.mjs
   ```
   （如仅需补齐列结构、不执行存量回填，可运行 `add-feishu-reply-column.mjs` 或追加 `--dry-run` 预览回填明细；也可通过 `--feed ./replies.md` 或 `DRIVE_REPLIES_URL` 叠加外部云盘回复块。）
6. （可选）在飞书排查群添加**自定义机器人**，复制其 Webhook 地址（`FEISHU_BOT_WEBHOOK_URL`）和可选签名密钥（`FEISHU_BOT_SIGN_SECRET`）。

## 2. Cloudflare D1 与 Worker 部署 / 存量升级

```bash
cd cloudflare/feedback-worker

# A. 全新部署：初始化完整表结构
npx wrangler d1 create pcc-feedback-db
npx wrangler d1 execute pcc-feedback-db --remote --file=./schema.sql

# B. 存量升级（已上线过旧版网关时，务必在 deploy 前按序执行增量迁移）：
npx wrangler d1 execute pcc-feedback-db --remote --file=./migrations/0002_add_my_feedback_status_and_reply.sql

# 注入服务端密钥（APK 内零密钥）
npx wrangler secret put POW_HMAC_SECRET
npx wrangler secret put IP_HASH_SALT
npx wrangler secret put FEISHU_APP_ID
npx wrangler secret put FEISHU_APP_SECRET
npx wrangler secret put FEISHU_BITABLE_APP_TOKEN
npx wrangler secret put FEISHU_BITABLE_TABLE_ID
# 管理端 / 狗子推送云盘回复所需的 Bearer Token（建议 32 位以上随机串）：
npx wrangler secret put ADMIN_API_TOKEN
# Agent 只读脱敏拉取反馈所需的独立 Bearer Token（至少 24 位随机串；未配置时 /api/agent/feedback 返回 503）：
npx wrangler secret put AGENT_READ_TOKEN
# 可选：若需 Worker 直接定时拉取云盘只读回复链接（如 Google Docs export?format=txt 或 JSON 直链）：
# npx wrangler secret put DRIVE_REPLIES_URL

# 部署至 feedback.otrong.com
npx wrangler deploy
```

## 3. Cloudflare WAF 边缘防刷规则（拦截流量 $0 且不扣 10 万次 Worker 日配额）

1. **Custom Rule**（`Security → WAF → Custom rules`，动作设为 `Block`）：
   ```text
   (http.host eq "feedback.otrong.com") and not (
     (http.request.method eq "GET" and starts_with(http.request.uri.path, "/v1/view/")) or
     (http.request.method eq "POST" and http.request.uri.path eq "/v1/admin/reply" and any(http.request.headers["authorization"][*] ne "")) or
     (http.request.method eq "GET" and starts_with(http.request.uri.path, "/api/agent/feedback") and any(http.request.headers["authorization"][*] ne "")) or
     (
       (ip.src.country eq "CN") and (
         (http.request.method eq "GET" and http.request.uri.path eq "/v1/challenge" and any(http.request.headers["x-pcc-client"][*] eq "android-v1")) or
         (http.request.method eq "POST" and http.request.uri.path eq "/v1/submit" and any(http.request.headers["x-pcc-client"][*] eq "android-v1")) or
         (http.request.method eq "POST" and http.request.uri.path eq "/v1/status" and any(http.request.headers["x-pcc-client"][*] eq "android-v1"))
       )
     )
   )
   ```
   *10 秒紧急总闸*：极端代理池攻击时，在控制台将条件临时改为 `http.host eq "feedback.otrong.com"` -> `Block`，即可在边缘零成本切断所有流量，100% 保护同账号主站。
2. **Rate Limiting Rule**（`Security → WAF → Rate limiting rules`，免费 1 条）：
   - 条件：`http.request.uri.path contains "/v1/"`
   - 统计维度：`IP`，周期 `10 秒` 阈值 `3 次`，处置动作 `Block (429)` 持续 `10 秒`。

## 4. 「我的反馈」双凭证隔离与三条回复通路

- **双 Token 物理隔离**：`POST /v1/submit` 返回 `feedbackId` 与 128-bit `userToken`（D1 仅存 `user_token_hash`，与开发者只读日志 `readToken` 完全隔离）。手机 App 调用 `POST /v1/status` 批量携带 `{ feedbackId, userToken }`，仅返回工单摘要、`status`、`replyContent` 与 `repliedAt`，绝不回传联系方式、脱敏日志或暴露未知单号是否存在。
- **通路一（云盘共享回复文件 + 批量推送 / 直拉）**：支持标准 JSON（`schema: "pcc-feedback-replies/v1"`）与抗格式干扰的云盘文档块格式：
  ```text
  [FB-261224-A7K2]
  status: 已提PR
  updated: 2026-12-25 04:10
  reply:
  感谢反馈！问题已定位修复，预计随下一版本更新生效。
  ---
  ```
  星星将批次回复归档至 Google 云盘 `agent-hub/shared/` 后，可由狗子运行一键推送脚本（同时写回 D1 与飞书看板），或配置 `DRIVE_REPLIES_URL` 由 Worker 自动拉取：
  ```bash
  ADMIN_API_TOKEN=xxx node cloudflare/feedback-worker/scripts/push-replies.mjs ./replies.md
  ```
- **通路二（`POST /v1/admin/reply` 实时 API）**：狗子对命中去重台账的已知工单或发版上线批次，可直接 POST `{ items: [{ feedbackId, status, replyContent }] }` 秒级更新 D1 与飞书看板。
- **通路三（飞书多维表格人工编辑回流）**：开发者在飞书表格中直接修改 `处理状态` 或填写 `标准回复`（兼容旧列 `回复内容`），Worker Cron（每 15 分钟）及 `/v1/status` 按需后台同步（3 分钟节流）会自动将变更同步回 D1。

## 5. 快照与诊断包 90 天自动清理

- `pruneExpiredRecords` 仅将超过 `BLOB_RETENTION_DAYS`（默认 `90` 天）记录的 `diag_txt_gzip` / `snap_json_gzip` 置为 `NULL` 并标记 `blobs_purged_at`，**永久保留工单摘要、`user_token_hash`、处理状态与开发者回复**，确保车主在手机 App「我的反馈」中可长期查阅历史回复。

## 6. 本地运行自动化测试

```bash
node --test cloudflare/feedback-worker/test/worker.test.mjs
```

## 7. Agent 只读脱敏查询接口（`GET /api/agent/feedback`）

供授权排查 Agent 直接拉取已脱敏的用户反馈数据（无需下发 Cloudflare 账号级 API Token）：

- **鉴权与安全开关**：
  - 独立 Worker Secret `AGENT_READ_TOKEN`（长度 `>= 24`，与 `ADMIN_API_TOKEN` 物理隔离），请求头携带 `Authorization: Bearer <AGENT_READ_TOKEN>`，服务端采用 SHA-256 + 长度恒定时间比对。
  - 未配置 `AGENT_READ_TOKEN`（或长度不足 24 位）时端点自动禁用并返回 `503`（`AGENT_API_DISABLED`）；缺失或错误凭证统一返回 `401`（`UNAUTHORIZED`）；非 `GET` 请求统一返回 `405`（`METHOD_NOT_ALLOWED`）。
- **双库只读覆盖**：
  - `DB`（默认已绑定 `pcc-feedback-db`，表 `feedback_items`）→ `source: "app"`。
  - `WEBSITE_DB`（同账号可选绑定 `pocket-car-control-feedback`，表 `feedback`，部署时取消 `wrangler.toml` 中 `WEBSITE_DB` 注释并填入 `database_id`）→ `source: "website"`。
  - 所有查询均通过只读代理 `wrapReadOnlyD1` 执行固定参数化 `SELECT` 语句，物理禁用 `.run()` / `.exec()` / `.batch()` 及任意写操作。
- **端点与查询参数（所有格式化时间统一为北京时间 `UTC+8` / `+08:00`）**：
  - `GET /api/agent/feedback`：按水位/时间窗分页拉取列表。支持固定参数：`source`（`all` | `app` | `website`）、`since` / `until`（Unix 秒/毫秒、ISO-8601 或北京时间 `YYYY-MM-DD HH:mm:ss`）、`order`（`desc` | `asc`）、`limit`（默认 `20`，硬上限 `50`）、`cursor`（翻页游标）、`category`、`status`、`brand_id`、`has_diag`、`has_snap`。未知参数一律返回 `400`。
  - `GET /api/agent/feedback/:id`：拉取单条反馈详情（含解压并二次脱敏后的 `diagText` 与 `snapJson`；支持 `source=auto|app|website` 与 `include_blobs=true|false`）。
- **字段白名单与深度脱敏**：严格按白名单序列化输出，永不查询或返回 `contact`、`email`、`ip_day_hash`、`read_token_hash`、`user_token_hash`、`feishu_record_id`、`sync_error` 等字段，并对文本、日志与快照执行二次 PII / Token / 密钥 / UDID 脱敏。
