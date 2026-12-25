#!/usr/bin/env node
/**
 * Idempotent Feishu Bitable schema migration, dedup-ledger backfill & 1-row spot-check tool
 * for Pocket Car Control Feedback Kanban (Hub #361).
 *
 * Capabilities:
 * 1. Idempotently ensures "处理状态" (SingleSelect type=3, preserving all existing option IDs/colors
 *    while ensuring 待处理 / 跟进中 / 已提PR / 已发布 / 无需处理 exist) and "标准回复" (Text type=1)
 *    without modifying or deleting any existing columns or data.
 * 2. Backfills historical Bitable rows:
 *    - Matches known tickets & verified dedup-ledger rules (non-bug official limits, already-published
 *      brand packs misreported as unlisted, fixed/PR-opened issues, and non-adaptable zero-widget/3P apps);
 *    - Preserves any existing manual "标准回复" (and migrates legacy "回复内容" -> "标准回复" if blank);
 *    - Normalizes untouched open rows with empty / "待排查" status to "待处理".
 * 3. Reads back 1 row via GET /records/:record_id to verify persistence in Feishu Bitable.
 * 4. Optional: if ADMIN_API_TOKEN is also provided, syncs matched ticket replies to Cloudflare D1
 *    via POST /v1/admin/reply (syncFeishu=false since Bitable was just updated directly).
 *
 * Usage:
 *   FEISHU_APP_ID=cli_xxx \
 *   FEISHU_APP_SECRET=xxx \
 *   FEISHU_BITABLE_APP_TOKEN=bascnxxx \
 *   FEISHU_BITABLE_TABLE_ID=tblxxx \
 *   [DRIVE_REPLIES_URL=https://...] \
 *   [ADMIN_API_TOKEN=xxx] \
 *   node cloudflare/feedback-worker/scripts/migrate-feishu-reply-columns.mjs [--dry-run] [--feed ./replies.md] [--overwrite]
 */

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseReplyFeedText, toFeishuStatus } from "../src/index.mjs";

export const REQUIRED_STATUS_OPTIONS = [
  "待处理",
  "跟进中",
  "已提PR",
  "已发布",
  "无需处理",
];

/**
 * Verified ticket-level standard replies from the unified dedup ledger & shared outbox
 * (workflows/feedback_known_issues_dedup + 20261225-shared-feedback-replies-outbox.md + Hub #359 / #365).
 */
export const BUILT_IN_TICKET_LEDGER = Object.freeze({
  "FB-261223-VMPJ": {
    status: "无需处理",
    reply:
      "经排查日志与快照，您绑定的上汽荣威（3.4.1）官方中号小组件已正常登录，但荣威官方服务端对该车型返回「车型适配中 待开放」（2×2 小组件亦不含控车按钮），暂无法生成远控卡片。待荣威官方对该车型开放桌面组件控车后即可自动恢复。",
  },
  "FB-261224-SBP5": {
    status: "无需处理",
    reply:
      "经排查日志与快照，您绑定的上汽荣威（3.4.1）官方中号小组件已正常登录，但荣威官方服务端对该车型返回「车型适配中 待开放」（荣威 2×2 小组件亦不含远控按钮），因此暂无法生成控车卡片。待荣威官方 App 对您的车型开放桌面组件控车后即可自动恢复；若名下有其他已支持荣威车辆，可点「配置小组件」切换，同时建议在澎湃系统设置中为荣威 App 与口袋车控开启「自启动 + 省电策略：无限制」。",
  },
  "FB-261225-HHPH": {
    status: "无需处理",
    reply:
      "经核对诊断日志与组件快照，您已成功登录「MG Live」（2.3.1）并绑定 4×2 官方中号小组件。当前无法读数和控车系 MG 官方桌面小组件服务端尚未对您的车型开放远程控制权限（下发页面处于「车型适配中」占位遮罩态，口袋车控已自动按原貌展示官方卡片）。待 MG 官方开放该车型组件控车后即可自动恢复；若账号下有其他已支持的名爵车辆，可在绑定页切换。",
  },
  "FB-261224-AZGE": {
    status: "无需处理",
    reply:
      "经核查诊断日志，口袋车控对领克 4.3.3 的空调/发动机/车锁指令均已正常派发，但领克官方小组件车况更新时间停留在数小时前且未拉起官方确认层（系系统限制领克后台联网或登录态过期）。请先打开「领克 App」下拉刷新一次车况，在澎湃系统设置中为「领克 App」与「口袋车控」同时开启「自启动 + 省电策略：无限制 + 后台联网」，并通过车控安装助手将手表端快应用由 v0.7.3 升级至最新版。",
  },
  "FB-261224-DE3W": {
    status: "已发布",
    reply:
      "感谢反馈附带完整日志！我们已定位并修复了后台并发取消目录请求偶发异常的问题，同时为首页「关闭车控」补充了防误触二次确认弹窗（PR #404），已随 v0.10.2+ 更新发布，请升级至最新版体验。",
  },
  "FB-261224-ZC6Q": {
    status: "无需处理",
    reply:
      "口袋车控已支持与「vivo 健康」共享蓝牙链路共存（无需断开 vivo 健康，您的日志中已多次控车成功且亮屏 1 秒重连）。息屏后提示服务断开是因为蓝河 OS 系统会在第三方快应用退至后台或息屏时挂起自定义蓝牙服务：使用时抬腕在手表打开「腕上车控」保持前台即可秒连，同时建议在 vivo 手机设置中为「口袋车控」与「长城汽车」开启「允许后台高耗电 + 自启动 + 关联启动」。",
  },
  "FB-261224-4QTR": {
    status: "跟进中",
    reply:
      "已收到您的反馈。由于本单未附带组件快照且描述较简短，烦请通过「我的反馈 → 补充反馈」告知具体是：(1) 手表息屏锁屏后断连无法控车，(2) 手表端腕上车控界面显示黑屏（可一并尝试 vivo Lite 轻量纯色版并告知手表系统版本号），还是 (3) 手机端卡片区域黑屏，方便我们为您精准定位处理。",
  },
  "FB-261224-GF5X": {
    status: "已发布",
    reply:
      "日志显示靠近自动解锁与近场测距均已正常工作，但系统触发了后台闲置清理导致唤醒延迟。建议前往「蓝牙钥匙 → 自动车锁方案 → 编辑方案」站在期望解锁/锁车位置执行一次「实车信号定点标定」并开启「口袋补偿」，同时为「口袋车控」与「深蓝汽车」开启澎湃「自启动 + 无限制省电 + 最近任务加锁」。相关的锁态报错回滚与快照单位优化也已随 v0.10.2+ 发布。",
  },
  "FB-261224-W84U": {
    status: "无需处理",
    reply:
      "经排查您当前手机端版本较旧（v0.8.8），且荣耀系统限制了五菱汽车后台关联启动导致官方车控卡停留在未初始化状态（探测沙盒中误选了不含按钮的纯车况卡）。请先将口袋车控升级至最新版（v0.10.2+），在荣耀「手机管家 → 应用启动管理 → 五菱汽车」手动开启「自启动 + 关联启动 + 后台活动」，先打开五菱汽车 App 刷新一次车况，再回口袋车控绑定带 4 个控车按键的 4×2 车控小组件即可。",
  },
  "FB-261224-JPUS": {
    status: "已提PR",
    reply:
      "感谢提交东风启辰（3.6.5）官方桌面小组件快照！我们已完成「启辰 v1」（venucia-v1.brandpack，PR #415 / 官网 PR #75）在线品牌包适配与签名（支持 4×2 快捷控车小组件的续航、油电百分比、更新时间同步，以及车锁、空调、车窗、寻车、启动授权五项车控，并修正品牌中心「启辰」独立检索）。合并上线后，在品牌资源中心右上角点击刷新即可下载使用（控车需在授权确认中开启「允许跳转官方 App 执行」）。",
  },
  "FB-261224-ZVUR": {
    status: "已提PR",
    reply:
      "感谢反馈附带完整快照！我们已定位原因：您的长安引力域 4×2 小组件已正常返回插混续航与 4 个控车按钮，但因官方小组件下发的车辆昵称为空白，触发了旧版空车名占位拦截导致刷新超时。我们已在 PR #417 中放行带真实车况证据的空昵称卡片，将随下个手机端版本更新生效；更新前您也可以先在「长安引力域 App」为爱车设置一个非空车辆昵称并刷新小组件即可立即恢复控车，同时建议在荣耀「手机管家 → 应用启动管理」为长安引力域与口袋车控开启手动管理保活。",
  },
  "FB-261223-D2GG": {
    status: "已发布",
    reply:
      "安吉星（onstar v1）在线品牌适配包已正式上线！请在品牌资源中心右上角点击刷新下载「安吉星」，绑定时请选择 4×2 车况车控小组件（R2L4AppWidget）或 4×4 胎压车控小组件，请勿选择无完整按钮的 2×2 小卡片。",
  },
  "FB-261224-J7GX": {
    status: "已发布",
    reply:
      "经排查，解锁成功而闭锁 2~3 秒内官方小组件返回「指令执行失败」系实车 BCM/T-Box 物理防锁拦截（如车门/尾门未关严、钥匙留在车内或车辆未完全下电）；伴生的无锁态双键防抖与报错状态回滚已在 PR #394 修复并随 v0.10.2+ 发布。",
  },
  "FB-261224-JLFQ": {
    status: "已发布",
    reply:
      "经排查，闭锁秒回「指令执行失败」系实车 BCM/T-Box 物理防锁拦截（请检查四门一盖是否关严、实体钥匙是否在车内及电源档位）；相关的双键防抖、乐观锁态回滚与排查提示已在 PR #394 修复并随 v0.10.2+ 发布。",
  },
  "FB-261224-NLWY": {
    status: "无需处理",
    reply:
      "提示「米家语音确认已超时」是因为开启了语音二次确认但未在超时窗口内确认。您可前往口袋车控「授权确认」设置，关闭语音二次确认切换为无感直控即可。",
  },
  "FB-261224-GDSS": {
    status: "无需处理",
    reply:
      "华为 HarmonyOS 手机出现穿戴断连通常系系统省电回收后台服务所致。请在系统「手机管家 → 应用启动管理」将口袋车控与官方车企 App 设为手动管理（允许自启动、关联启动、后台活动），并在电池设置中允许后台高耗电。",
  },
  "FB-261224-CE3U": {
    status: "无需处理",
    reply:
      "蓝河手表（vivo WATCH）不会在「自动(手环/安卓表)」模式下连接，请前往口袋车控「穿戴设备」页手动切换为「蓝河手表」模式，并在 vivo 系统设置中为口袋车控开启后台高耗电允许与自启动。",
  },
  "FB-261224-X9T3": {
    status: "无需处理",
    reply:
      "提示 AppNotInstalled 说明手表/手环端尚未安装「腕上车控」快应用（.rpk）。请配合「车控安装助手」完成穿戴端快应用安装后再连接同步。",
  },
  "FB-261224-YU6C": {
    status: "已发布",
    reply:
      "提示 AppNotInstalled 说明穿戴端尚未安装「腕上车控」快应用（.rpk），请先通过车控安装助手安装表端快应用；未装表端时的误报同步提示也已在 PR #397 修复并随 v0.10.2+ 发布。",
  },
  "FB-261224-7AEH": {
    status: "已发布",
    reply:
      "比亚迪小组件默认无驻车状态文案时显示「已驻车」的问题已在 PR #397 修复并随 v0.10.2+ 发布，请升级至最新版客户端。",
  },
  "FB-261224-9M3H": {
    status: "无需处理",
    reply:
      "小米汽车官方桌面小组件在执行车门解锁时强制要求拉起小米汽车 App 或系统确认以确保安全，属小米官方组件安全机制边界。",
  },
  "FB-261224-CQQ5": {
    status: "无需处理",
    reply:
      "经核查，Tesla 官方桌面小组件采用纯光栅化位图渲染且不含可解析的文本或无障碍状态节点，按安全与准确度规范暂无法支持适配。",
  },
  "FB-261224-3R7G": {
    status: "无需处理",
    reply:
      "经解包核查几何汽车官方 App（com.geely.newenergy 4.4.16/4.4.17），官方原包未提供任何桌面小组件（AppWidgetProvider），因此暂无法通过桌面组件机制适配，建议向车企官方反馈增加桌面控车小组件。",
  },
  "FB-261224-TBMV": {
    status: "无需处理",
    reply:
      "长安引力域（com.changan.uni）已在品牌资源中心上架「长安引力域 v4」适配包！请在品牌资源中心右上角点击「强制刷新」（或通过夸克网盘 https://pan.quark.cn/s/d3dd8ef1cf7a → 在线品牌适配包 本地导入），绑定 4×2 控车小组件即可后台静默直控。",
  },
  "FB-261224-DHJP": {
    status: "无需处理",
    reply:
      "长安引力域（com.changan.uni）已在品牌资源中心上架「长安引力域 v4」适配包！请在品牌资源中心右上角点击「强制刷新」下载并绑定 4×2 控车小组件即可后台静默直控。",
  },
  "FB-261224-GB25": {
    status: "无需处理",
    reply:
      "长安引力域（CS75 Plus / com.changan.uni）已在品牌资源中心上架「长安引力域 v4」适配包！请在品牌资源中心右上角点击「强制刷新」下载并绑定 4×2 控车小组件（勿选无控车按钮的 2×2 卡片）。",
  },
  "FB-261224-K2WS": {
    status: "已发布",
    reply:
      "长城汽车（哈弗/坦克/魏牌/欧拉，com.gwm.fusion）已在品牌资源中心上架「长城汽车 v2」适配包（同时支持 4×2 与 4×4 桌面组件）！请升级客户端至 v0.10.2+ 并在品牌资源中心右上角刷新下载。",
  },
  "FB-261224-M7DM": {
    status: "已发布",
    reply:
      "长城汽车（com.gwm.fusion）已在品牌资源中心上架「长城汽车 v2」适配包（支持 4×2 与 4×4 桌面组件）！请升级客户端至 v0.10.2+ 并在品牌资源中心右上角刷新下载。",
  },
  "FB-261224-6HJV": {
    status: "已发布",
    reply:
      "长城汽车（com.gwm.fusion）已在品牌资源中心上架「长城汽车 v2」适配包（支持 4×2 与 4×4 桌面组件）！请升级客户端至 v0.10.2+ 并在品牌资源中心右上角刷新下载。",
  },
  "FB-261224-GZQG": {
    status: "无需处理",
    reply:
      "长安启源（com.changan.oushangCos1）已在品牌资源中心上架「长安启源 v1」适配包！请在品牌资源中心右上角点击「强制刷新」（或通过夸克网盘 https://pan.quark.cn/s/d3dd8ef1cf7a 本地导入）下载使用。",
  },
  "FB-261224-SHZ4": {
    status: "无需处理",
    reply:
      "奇瑞汽车（com.digitalmall.chery）已在品牌资源中心上架「奇瑞汽车 v2」适配包！请在品牌资源中心刷新下载，先登录奇瑞汽车 App 绑定 4×2 中号组件，并在口袋车控「授权确认」中开启「允许跳转官方 App 执行」。",
  },
  "FB-261224-H5SL": {
    status: "无需处理",
    reply:
      "比亚迪（com.byd.aeri.caranywhere）已在品牌资源中心上架「比亚迪 v2」适配包（仅约 4.7 KB）。本地导入提示超出大小限制是因为误选了官方 APK 安装包，请直接在品牌资源中心在线下载或从夸克网盘下载 byd-v2.brandpack 导入。",
  },
  "FB-261224-HUBU": {
    status: "无需处理",
    reply:
      "零跑（com.dahua.leapmotor）已在品牌资源中心上架「零跑 v2」适配包！请在品牌资源中心右上角刷新下载，并在「授权确认」中开启「允许跳转官方 App 执行」。",
  },
});

const PUBLISHED_PACKAGE_RULES = [
  { pkg: "com.changan.uni", brand: "长安引力域 v4", note: "请绑定 4×2 控车小组件即可后台静默直控" },
  { pkg: "com.gwm.fusion", brand: "长城汽车 v2", note: "支持 4×2 与 4×4 桌面车控小组件" },
  { pkg: "com.changan.oushangcos1", brand: "长安启源 v1", note: "请绑定官方车控小组件使用" },
  { pkg: "com.cloudy.linglingbang", brand: "五菱汽车 v1", note: "请绑定 4×2/4×5 车控小组件并开启允许跳转官方 App 执行" },
  { pkg: "com.digitalmall.chery", brand: "奇瑞汽车 v2", note: "请绑定 4×2 小组件并开启允许跳转官方 App 执行" },
  { pkg: "com.byd.aeri.caranywhere", brand: "比亚迪 v2", note: "请绑定 4×2 桌面车控小组件使用" },
  { pkg: "com.dahua.leapmotor", brand: "零跑 v2", note: "请绑定 4×2 大组件并开启允许跳转官方 App 执行" },
  { pkg: "com.ubivelox.bluelink_c", brand: "现代 Bluelink v1", note: "请绑定 4×2 控车小组件后台直控" },
  { pkg: "com.ubivelox.uvo_c", brand: "起亚 Kia Connect v1", note: "请绑定 4×2 控车小组件后台直控" },
  { pkg: "com.cma.yuemaxk", brand: "长安马自达 v1", note: "请绑定悦马星空桌面车控小组件后台直控" },
  { pkg: "com.shanghaionstar", brand: "安吉星 v1", note: "请绑定 4×2 或 4×4 车况车控小组件使用" },
];

const ZERO_WIDGET_OR_REJECTED_RULES = [
  {
    tokens: ["com.teslamotors.tesla"],
    reply:
      "经核查，Tesla 官方桌面小组件采用纯光栅化位图渲染且不含可解析的文本或无障碍状态节点，按安全与准确度规范暂无法支持适配。",
  },
  {
    tokens: ["com.szlanyou.hondaiov", "com.geely.newenergy", "com.sundirohonda.app"],
    reply:
      "经解包核查该车企官方 App，官方原包内未提供任何桌面小组件（AppWidgetProvider），因此暂无法通过桌面小组件机制适配，建议向车企官方反馈增加桌面车控组件。",
  },
  {
    tokens: ["上汽车联助手", "黑骑士", "众行管家"],
    reply:
      "为保障车主账号与车辆控制安全，口袋车控仅支持车企官方原厂 App 桌面小组件，严禁接入非官方第三方控车应用，敬请谅解。",
  },
];

export function extractBitableCellText(val) {
  if (val == null) return "";
  if (typeof val === "string") return val;
  if (typeof val === "number" || typeof val === "boolean") return String(val);
  if (Array.isArray(val)) {
    return val
      .map((part) => {
        if (typeof part === "string") return part;
        if (part && typeof part === "object") {
          return String(part.text ?? part.name ?? "");
        }
        return "";
      })
      .join("");
  }
  if (typeof val === "object") {
    return String(val.text ?? val.name ?? "");
  }
  return "";
}

/**
 * Matches a Feishu Bitable record against explicit ticket ledger entries and conservative dedup rules.
 */
export function matchDedupLedgerBackfill(fields, externalLedgerMap = new Map()) {
  const ticketId = extractBitableCellText(fields?.["反馈单号"]).trim().toUpperCase();
  const category = extractBitableCellText(fields?.["问题分类"]).trim();
  const brand = extractBitableCellText(fields?.["车辆品牌"]).trim();
  const summary = extractBitableCellText(fields?.["问题描述"]).trim();

  if (ticketId && externalLedgerMap.has(ticketId)) {
    const ext = externalLedgerMap.get(ticketId);
    return {
      matched: true,
      source: "external_feed",
      status: toFeishuStatus(ext.status || "无需处理"),
      reply: ext.reply || "",
    };
  }

  if (ticketId && Object.prototype.hasOwnProperty.call(BUILT_IN_TICKET_LEDGER, ticketId)) {
    const hit = BUILT_IN_TICKET_LEDGER[ticketId];
    return {
      matched: true,
      source: "ticket_ledger",
      status: toFeishuStatus(hit.status),
      reply: hit.reply,
    };
  }

  const combinedLower = `${brand}\n${summary}`.toLowerCase();

  for (const rule of ZERO_WIDGET_OR_REJECTED_RULES) {
    if (rule.tokens.some((tok) => combinedLower.includes(tok.toLowerCase()))) {
      return {
        matched: true,
        source: "redline_or_zero_widget",
        status: "无需处理",
        reply: rule.reply,
      };
    }
  }

  if (category === "新品牌适配") {
    if (combinedLower.includes("com.szlanyou.iov")) {
      return {
        matched: true,
        source: "venucia_pr",
        status: "已提PR",
        reply: BUILT_IN_TICKET_LEDGER["FB-261224-JPUS"].reply,
      };
    }
    if (combinedLower.includes("com.dssomobile.oneapp")) {
      return {
        matched: true,
        source: "vwanhui_pr",
        status: "已提PR",
        reply:
          "大众安徽（ID. 与众，vwanhui v1）在线品牌包已完成适配签名，合并上线后在品牌资源中心右上角刷新即可下载试用。",
      };
    }
    for (const pub of PUBLISHED_PACKAGE_RULES) {
      if (combinedLower.includes(pub.pkg)) {
        return {
          matched: true,
          source: `published_pkg:${pub.pkg}`,
          status: "无需处理",
          reply: `该品牌已在品牌资源中心上架「${pub.brand}」在线适配包（${pub.note}）。请在品牌资源中心右上角点击「强制刷新」下载，或前往夸克网盘（https://pan.quark.cn/s/d3dd8ef1cf7a → 在线品牌适配包）下载本地导入。`,
        };
      }
    }
  }

  return { matched: false, source: "", status: "", reply: "" };
}

export async function getFeishuTenantToken({ fetchImpl = fetch, appId, appSecret }) {
  const authResp = await fetchImpl(
    "https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal",
    {
      method: "POST",
      headers: { "Content-Type": "application/json; charset=utf-8" },
      body: JSON.stringify({ app_id: appId, app_secret: appSecret }),
    }
  );
  const authData = await authResp.json();
  if (!authResp.ok || authData.code !== 0 || !authData.tenant_access_token) {
    throw new Error(`Feishu auth failed: ${JSON.stringify(authData)}`);
  }
  return authData.tenant_access_token;
}

export async function ensureFeishuReplyColumns({
  fetchImpl = fetch,
  appToken,
  tableId,
  token,
  dryRun = false,
}) {
  const baseFieldsUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
    appToken
  )}/tables/${encodeURIComponent(tableId)}/fields`;

  const listResp = await fetchImpl(`${baseFieldsUrl}?page_size=100`, {
    method: "GET",
    headers: { Authorization: `Bearer ${token}` },
  });
  const listData = await listResp.json();
  if (!listResp.ok || listData.code !== 0) {
    throw new Error(`List Bitable fields failed: ${JSON.stringify(listData)}`);
  }

  const items = Array.isArray(listData?.data?.items) ? listData.data.items : [];
  const actions = {
    statusColumn: { action: "unchanged", fieldId: "" },
    standardReplyColumn: { action: "unchanged", fieldId: "" },
  };

  // 1. Ensure "处理状态" (SingleSelect type = 3) with 待处理 + existing options preserved
  const existingStatus = items.find((f) => f.field_name === "处理状态");
  if (!existingStatus) {
    if (dryRun) {
      actions.statusColumn = { action: "would_create", fieldId: "" };
    } else {
      const createResp = await fetchImpl(baseFieldsUrl, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify({
          field_name: "处理状态",
          type: 3,
          property: {
            options: REQUIRED_STATUS_OPTIONS.map((name) => ({ name })),
          },
        }),
      });
      const createData = await createResp.json();
      if (!createResp.ok || createData.code !== 0) {
        throw new Error(`Create "处理状态" column failed: ${JSON.stringify(createData)}`);
      }
      actions.statusColumn = {
        action: "created",
        fieldId: String(createData?.data?.field?.field_id || ""),
      };
    }
  } else {
    const fieldId = String(existingStatus.field_id || "");
    actions.statusColumn.fieldId = fieldId;
    if (existingStatus.type === 3) {
      const currentOptions = Array.isArray(existingStatus.property?.options)
        ? existingStatus.property.options
        : [];
      const existingNames = new Set(currentOptions.map((o) => String(o?.name || "").trim()));
      const missingNames = REQUIRED_STATUS_OPTIONS.filter((name) => !existingNames.has(name));
      if (missingNames.length > 0) {
        if (dryRun) {
          actions.statusColumn = {
            action: "would_add_options",
            fieldId,
            addedOptions: missingNames,
          };
        } else {
          const mergedOptions = [
            ...currentOptions,
            ...missingNames.map((name) => ({ name })),
          ];
          const updateResp = await fetchImpl(
            `${baseFieldsUrl}/${encodeURIComponent(fieldId)}`,
            {
              method: "PUT",
              headers: {
                Authorization: `Bearer ${token}`,
                "Content-Type": "application/json; charset=utf-8",
              },
              body: JSON.stringify({
                field_name: "处理状态",
                type: 3,
                property: { options: mergedOptions },
              }),
            }
          );
          const updateData = await updateResp.json();
          if (!updateResp.ok || updateData.code !== 0) {
            throw new Error(`Update "处理状态" options failed: ${JSON.stringify(updateData)}`);
          }
          actions.statusColumn = {
            action: "options_updated",
            fieldId,
            addedOptions: missingNames,
          };
        }
      }
    }
  }

  // 2. Ensure "标准回复" (Text type = 1)
  const existingStdReply = items.find((f) => f.field_name === "标准回复");
  if (!existingStdReply) {
    if (dryRun) {
      actions.standardReplyColumn = { action: "would_create", fieldId: "" };
    } else {
      const createResp = await fetchImpl(baseFieldsUrl, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify({
          field_name: "标准回复",
          type: 1,
        }),
      });
      const createData = await createResp.json();
      if (!createResp.ok || createData.code !== 0) {
        throw new Error(`Create "标准回复" column failed: ${JSON.stringify(createData)}`);
      }
      actions.standardReplyColumn = {
        action: "created",
        fieldId: String(createData?.data?.field?.field_id || ""),
      };
    }
  } else {
    actions.standardReplyColumn = {
      action: "unchanged",
      fieldId: String(existingStdReply.field_id || ""),
    };
  }

  return {
    actions,
    hasLegacyReplyColumn: items.some((f) => f.field_name === "回复内容"),
  };
}

export async function runFeishuMigrationAndBackfill({
  fetchImpl = fetch,
  appId,
  appSecret,
  appToken,
  tableId,
  extraFeedText = "",
  driveRepliesUrl = "",
  adminApiToken = "",
  workerBaseUrl = "https://feedback.otrong.com",
  dryRun = false,
  overwrite = false,
}) {
  const token = await getFeishuTenantToken({ fetchImpl, appId, appSecret });
  const schemaOut = await ensureFeishuReplyColumns({
    fetchImpl,
    appToken,
    tableId,
    token,
    dryRun,
  });

  // Optional external feed (local --feed or DRIVE_REPLIES_URL)
  const externalMap = new Map();
  let combinedFeedText = extraFeedText || "";
  if (driveRepliesUrl && driveRepliesUrl.startsWith("https://")) {
    const feedResp = await fetchImpl(driveRepliesUrl, {
      method: "GET",
      headers: { Accept: "text/plain, application/json, */*" },
    });
    if (feedResp.ok) {
      combinedFeedText += "\n" + (await feedResp.text());
    }
  }
  if (combinedFeedText.trim()) {
    for (const item of parseReplyFeedText(combinedFeedText)) {
      externalMap.set(item.feedbackId, {
        status: item.status,
        reply: item.replyContent,
      });
    }
  }

  // Paginate all records in Feishu Bitable
  const allRecords = [];
  let pageToken = "";
  do {
    const qs = new URLSearchParams({ page_size: "100" });
    if (pageToken) qs.set("page_token", pageToken);
    const searchUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
      appToken
    )}/tables/${encodeURIComponent(tableId)}/records/search?${qs.toString()}`;
    const searchResp = await fetchImpl(searchUrl, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify({}),
    });
    const searchData = await searchResp.json();
    if (!searchResp.ok || searchData.code !== 0) {
      throw new Error(`Search Bitable records failed: ${JSON.stringify(searchData)}`);
    }
    const batch = Array.isArray(searchData?.data?.items) ? searchData.data.items : [];
    allRecords.push(...batch);
    pageToken = searchData?.data?.has_more ? String(searchData?.data?.page_token || "") : "";
  } while (pageToken);

  let ledgerBackfilledCount = 0;
  let defaultPendingNormalizedCount = 0;
  let legacyReplyCopiedCount = 0;
  let unchangedCount = 0;
  const updatedRecords = [];
  const d1SyncItems = [];

  for (const rec of allRecords) {
    const recordId = String(rec?.record_id || "").trim();
    if (!recordId) continue;
    const fields = rec?.fields || {};
    const ticketId = extractBitableCellText(fields["反馈单号"]).trim().toUpperCase();
    const curStatus = extractBitableCellText(fields["处理状态"]).trim();
    const curStdReply = extractBitableCellText(fields["标准回复"]).trim();
    const curLegacyReply = extractBitableCellText(fields["回复内容"]).trim();

    const match = matchDedupLedgerBackfill(fields, externalMap);
    let nextStatus = curStatus;
    let nextStdReply = curStdReply;
    let reason = "";

    if (match.matched) {
      if (!curStdReply || overwrite) {
        nextStatus = match.status;
        nextStdReply = match.reply;
        reason = `ledger:${match.source}`;
      } else if (!curStatus || curStatus === "待排查" || curStatus === "待处理") {
        nextStatus = match.status;
        reason = `ledger_status_only:${match.source}`;
      }
    } else {
      if (!curStdReply && curLegacyReply) {
        nextStdReply = curLegacyReply;
        reason = "copy_legacy_reply";
      }
      if (!curStatus || curStatus === "待排查") {
        nextStatus = "待处理";
        reason = reason ? `${reason}+normalize_pending` : "normalize_pending";
      }
    }

    if (nextStatus === curStatus && nextStdReply === curStdReply) {
      unchangedCount++;
      continue;
    }

    const patchFields = {
      处理状态: nextStatus || "待处理",
    };
    if (nextStdReply !== curStdReply) {
      patchFields["标准回复"] = nextStdReply;
      if (schemaOut.hasLegacyReplyColumn && !curLegacyReply) {
        patchFields["回复内容"] = nextStdReply;
      }
    }

    if (!dryRun) {
      const putUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
        appToken
      )}/tables/${encodeURIComponent(tableId)}/records/${encodeURIComponent(recordId)}`;
      const putResp = await fetchImpl(putUrl, {
        method: "PUT",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify({ fields: patchFields }),
      });
      const putData = await putResp.json();
      if (!putResp.ok || putData.code !== 0) {
        throw new Error(
          `Update record ${recordId} (${ticketId}) failed: ${JSON.stringify(putData)}`
        );
      }
    }

    if (reason.startsWith("ledger")) {
      ledgerBackfilledCount++;
      if (ticketId && nextStdReply) {
        d1SyncItems.push({
          feedbackId: ticketId,
          status: nextStatus,
          replyContent: nextStdReply,
        });
      }
    } else if (reason.includes("copy_legacy_reply")) {
      legacyReplyCopiedCount++;
    } else {
      defaultPendingNormalizedCount++;
    }

    updatedRecords.push({
      recordId,
      ticketId,
      status: patchFields["处理状态"],
      standardReplyPreview: (nextStdReply || "").slice(0, 80),
      reason,
    });
  }

  // Optional: mirror backfilled replies to Worker D1 so mobile App "我的反馈" receives them too
  let workerD1Sync = null;
  if (!dryRun && adminApiToken && d1SyncItems.length > 0) {
    const cleanBase = workerBaseUrl.replace(/\/+$/, "");
    let d1Updated = 0;
    for (let i = 0; i < d1SyncItems.length; i += 50) {
      const chunk = d1SyncItems.slice(i, i + 50);
      const adminResp = await fetchImpl(`${cleanBase}/v1/admin/reply`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${adminApiToken}`,
          "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify({ syncFeishu: false, items: chunk }),
      });
      const adminData = await adminResp.json();
      if (adminResp.ok && adminData.ok) {
        d1Updated += Number(adminData.updatedCount || 0);
      }
    }
    workerD1Sync = { attempted: d1SyncItems.length, updatedCount: d1Updated };
  }

  // Step 3: 1-row read-back spot-check
  let spotCheck = null;
  const candidateRecordId =
    updatedRecords[0]?.recordId || (allRecords[0]?.record_id ? String(allRecords[0].record_id) : "");
  if (!dryRun && candidateRecordId) {
    const getUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
      appToken
    )}/tables/${encodeURIComponent(tableId)}/records/${encodeURIComponent(candidateRecordId)}`;
    const getResp = await fetchImpl(getUrl, {
      method: "GET",
      headers: { Authorization: `Bearer ${token}` },
    });
    const getData = await getResp.json();
    if (!getResp.ok || getData.code !== 0) {
      throw new Error(`Spot-check GET record ${candidateRecordId} failed: ${JSON.stringify(getData)}`);
    }
    const f = getData?.data?.record?.fields || {};
    spotCheck = {
      recordId: candidateRecordId,
      feedbackId: extractBitableCellText(f["反馈单号"]).trim(),
      status: extractBitableCellText(f["处理状态"]).trim(),
      standardReply: extractBitableCellText(f["标准回复"]).trim(),
    };
  }

  return {
    dryRun,
    schema: schemaOut.actions,
    totalScanned: allRecords.length,
    ledgerBackfilledCount,
    defaultPendingNormalizedCount,
    legacyReplyCopiedCount,
    unchangedCount,
    updatedRecords,
    workerD1Sync,
    spotCheck,
  };
}

async function cliMain() {
  const args = process.argv.slice(2);
  const dryRun = args.includes("--dry-run");
  const overwrite = args.includes("--overwrite");
  let extraFeedText = "";
  const feedIdx = args.indexOf("--feed");
  if (feedIdx >= 0 && args[feedIdx + 1]) {
    extraFeedText = fs.readFileSync(path.resolve(args[feedIdx + 1]), "utf8");
  }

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

  const summary = await runFeishuMigrationAndBackfill({
    appId,
    appSecret,
    appToken,
    tableId,
    extraFeedText,
    driveRepliesUrl: process.env.DRIVE_REPLIES_URL || "",
    adminApiToken: process.env.ADMIN_API_TOKEN || "",
    workerBaseUrl: process.env.FEEDBACK_WORKER_URL || "https://feedback.otrong.com",
    dryRun,
    overwrite,
  });

  console.log(JSON.stringify(summary, null, 2));
}

const isDirectExecution =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url));
if (isDirectExecution) {
  cliMain().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
