import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const ALLOWED_CHANNELS = Object.freeze(['phone', 'wear', 'vivo']);
export const DEFAULT_MAX_BRANDS = 128;
export const DEFAULT_REQUIRED_PR_CHECKS = Object.freeze(['build']);

export const COMPANION_ASSET_NAMES = Object.freeze([
  'pocket-car-control.apk',
  'wrist-car-control-watch.apk',
  'wrist-car-control.rpk',
  'wrist-car-control-lite.rpk',
]);

export const TAG_PATTERNS = Object.freeze({
  companion: /^v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  installer: /^(?:installer-)?v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  archive: /^(?:installer-|phone-|wear-)?v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  phone: /^phone-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  wear: /^wear-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  vivo: /^vivo-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  zepp: /^zepp-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  preview: /^(phone|wear|installer)-v(\d{1,6}\.\d{1,6}\.\d{1,6})-rc\.([1-9]\d{0,3})$/,
});

const SEMVER_RE = /^\d+\.\d+\.\d+$/;
const POSITIVE_INT_RE = /^\d+$/;
const CHECKSUM_LINE_RE = /^([a-fA-F0-9]{64})\s+([a-zA-Z0-9][a-zA-Z0-9_.-]+\.(apk|rpk|zip|brandpack|zab))$/;
const SAFE_REPO_RE = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const SAFE_BRANCH_RE = /^[A-Za-z0-9][A-Za-z0-9._/-]*$/;
const SAFE_SHA_RE = /^[a-fA-F0-9]{7,64}$/;
const SECRET_TOKEN_REDACT_RE = /\b(gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+)\b/g;

export const DEFAULT_LIVE_CHECKS = Object.freeze([
  Object.freeze({ name: 'main latest.json', url: 'https://car.otrong.com/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'updates latest.json', url: 'https://car.otrong.com/updates/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'installer latest.json', url: 'https://car.otrong.com/installer/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'vivo latest.json', url: 'https://car.otrong.com/vivo/latest.json', forbidLeak: false }),
  Object.freeze({ name: 'website api/releases', url: 'https://otrong.com/api/releases', forbidLeak: false }),
  Object.freeze({ name: 'brand catalog.json', url: 'https://otrong.com/brands/catalog.json', forbidLeak: false }),
]);

/**
 * Redact any accidental GitHub token patterns from diagnostic strings.
 */
export function redactTokens(text) {
  return String(text ?? '').replace(SECRET_TOKEN_REDACT_RE, '[REDACTED_TOKEN]');
}

/**
 * Format a timestamp (epoch ms or Date) in Beijing Time (UTC+8) deterministically.
 */
export function formatBeijingTime(input = Date.now()) {
  const ms = input instanceof Date ? input.getTime() : Number(input);
  const safeMs = Number.isFinite(ms) ? ms : Date.now();
  const cst = new Date(safeMs + 8 * 3600 * 1000);
  const pad = (n) => String(n).padStart(2, '0');
  return `${cst.getUTCFullYear()}-${pad(cst.getUTCMonth() + 1)}-${pad(cst.getUTCDate())} `
    + `${pad(cst.getUTCHours())}:${pad(cst.getUTCMinutes())}:${pad(cst.getUTCSeconds())} UTC+8`;
}

/**
 * Parse and validate a strict X.Y.Z SemVer string.
 */
export function parseSemver(raw) {
  const version = String(raw ?? '').trim();
  if (!SEMVER_RE.test(version)) {
    throw new Error(`无效版本号 '${version}'：必须为 SemVer 格式（如 0.7.3）。`);
  }
  return version;
}

/**
 * Compare two strict X.Y.Z SemVer strings numerically.
 * Returns -1 if a < b, 0 if a === b, 1 if a > b.
 */
export function compareSemver(a, b) {
  const pa = parseSemver(a).split('.').map(Number);
  const pb = parseSemver(b).split('.').map(Number);
  for (let i = 0; i < 3; i += 1) {
    if (pa[i] !== pb[i]) return pa[i] < pb[i] ? -1 : 1;
  }
  return 0;
}

/**
 * Parse a comma/whitespace-separated channel string and return the
 * deduplicated subset strictly ordered as ALLOWED_CHANNELS.
 */
export function parseChannels(raw) {
  const tokens = String(raw ?? '')
    .split(/[,，\s]+/)
    .map((item) => item.trim().toLowerCase())
    .filter(Boolean);
  if (tokens.length === 0) {
    throw new Error('channels 不能为空；可选值：phone, wear, vivo。');
  }
  const allowed = new Set(ALLOWED_CHANNELS);
  const invalid = tokens.filter((item) => !allowed.has(item));
  if (invalid.length > 0) {
    throw new Error(`检测到未知通道 [${invalid.join(', ')}]；仅支持：phone, wear, vivo。`);
  }
  const selected = new Set(tokens);
  return ALLOWED_CHANNELS.filter((channel) => selected.has(channel));
}

/**
 * Resolve the next versionCode for a channel.
 * Blank input increments current by 1 when bumping to a new versionName, or
 * idempotently preserves current when main is already bumped to targetVersion
 * (preventing duplicate bump PRs on rerun after manual release PR merge).
 */
export function resolveVersionCode(raw, current, label, { alreadyAtTargetVersion = false } = {}) {
  const currentNum = Number(current);
  if (!Number.isInteger(currentNum) || currentNum < 0) {
    throw new Error(`${label} 当前 versionCode 非法：${current}`);
  }
  const text = String(raw ?? '').trim();
  if (!text) {
    return alreadyAtTargetVersion ? currentNum : currentNum + 1;
  }
  if (!POSITIVE_INT_RE.test(text)) {
    throw new Error(`${label}_version_code 必须为正整数，当前输入：${text}`);
  }
  const value = Number(text);
  if (!Number.isSafeInteger(value) || (alreadyAtTargetVersion ? value < currentNum : value <= currentNum)) {
    const comparator = alreadyAtTargetVersion ? '大于或等于' : '严格大于';
    throw new Error(`${label}_version_code (${value}) 必须${comparator}当前值 (${currentNum})。`);
  }
  return value;
}

/**
 * Parse top-level versionCode and versionName from a build.gradle file.
 */
export function parseGradleVersion(text, pathLabel = 'build.gradle') {
  const content = String(text ?? '');
  const codeMatch = content.match(/^\s*versionCode\s+(\d+)\b/m);
  const nameMatch = content.match(/^\s*versionName\s+'([^']+)'/m);
  if (!codeMatch || !nameMatch) {
    throw new Error(`无法从 ${pathLabel} 解析 versionCode / versionName。`);
  }
  return {
    versionCode: Number(codeMatch[1]),
    versionName: nameMatch[1],
  };
}

/**
 * Validate release tag format for a given channel kind.
 */
export function validateReleaseTag(kind, tag) {
  const pattern = TAG_PATTERNS[kind];
  if (!pattern) {
    throw new Error(`未知发布标签类型：${kind}`);
  }
  const text = String(tag ?? '').trim();
  const match = text.match(pattern);
  if (!match) {
    throw new Error(`Invalid ${kind} release tag: ${text}`);
  }
  return {
    kind,
    tag: text,
    version: match[1],
  };
}

/**
 * Validate a single SHA256SUMS.txt line using the exact contract of publish-cf-pages.ps1.
 */
export function validateChecksumLine(line, sourceLabel = 'SHA256SUMS.txt') {
  const text = String(line ?? '').trim();
  const match = text.match(CHECKSUM_LINE_RE);
  if (!match) {
    throw new Error(`Invalid checksum line in ${sourceLabel}: ${text}`);
  }
  const digest = match[1].toLowerCase();
  const name = match[2];
  const ext = match[3].toLowerCase();
  return {
    digest,
    name,
    ext,
    isBrandpack: ext === 'brandpack',
  };
}

/**
 * Validate optional brand_packs and min_phone_version_code inputs.
 */
export function validateBrandPackInputs({
  brandPacksRaw = '',
  minPhoneVersionCode = '',
  existingFiles = [],
  hasBrandpackKey = false,
  dryRun = true,
}) {
  const normalizedPacks = String(brandPacksRaw ?? '').trim().split(/\s+/).filter(Boolean);
  const brandPacks = normalizedPacks.join(' ');
  const minPhoneRaw = String(minPhoneVersionCode ?? '').trim();

  if (minPhoneRaw && (!POSITIVE_INT_RE.test(minPhoneRaw) || Number(minPhoneRaw) <= 0)) {
    throw new Error(`min_phone_version_code 必须为正整数，当前输入：${minPhoneRaw}`);
  }

  const warnings = [];
  const errors = [];
  let runSignBrandPacks = false;

  if (normalizedPacks.length > 0) {
    const fileSet = new Set(existingFiles);
    for (const fname of normalizedPacks) {
      if (fname.includes('/') || fname.includes('\\') || fname.includes('..') || !fname.endsWith('.json')) {
        throw new Error(`brand_packs 仅接受 brand-packs/ 下的 *.json 文件名，无效项：${fname}`);
      }
      if (!fileSet.has(fname)) {
        throw new Error(`brand-packs/${fname} 不存在，无法调用 sign-brand-pack.yml。`);
      }
    }
    if (!hasBrandpackKey) {
      const msg = '已指定 brand_packs，但未检测到 BRANDPACK_SIGN_KEY_PEM Secret。';
      if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
      else errors.push(msg);
    } else {
      runSignBrandPacks = true;
    }
  }

  return {
    brandPacks,
    brandPackList: normalizedPacks,
    minPhoneVersionCode: minPhoneRaw,
    runSignBrandPacks,
    warnings,
    errors,
  };
}

/**
 * Build a pure release train plan and evaluate all preflight guards.
 */
export function buildReleasePlan({
  version,
  channelsRaw = 'phone,wear',
  phoneVersionCode = '',
  wearVersionCode = '',
  vivoVersionCode = '',
  brandPacksRaw = '',
  minPhoneVersionCode = '',
  dryRun = true,
  hasBrandpackKey = false,
  hasVivoCreds = false,
  hasReleaseTrainToken = false,
  existingBrandPackFiles = [],
  existingTags = [],
  currentVersions,
  mainCiOk = true,
}) {
  if (!currentVersions || !currentVersions.phone || !currentVersions.wear || !currentVersions.vivo) {
    throw new Error('currentVersions 必须包含 phone、wear、vivo 当前版本信息。');
  }

  const targetVersion = parseSemver(version);
  const channels = parseChannels(channelsRaw);
  const runPhone = channels.includes('phone');
  const runWear = channels.includes('wear');
  const runVivo = channels.includes('vivo');

  const phoneAlreadyBumped = currentVersions.phone.versionName === targetVersion;
  const wearAlreadyBumped = currentVersions.wear.versionName === targetVersion;
  const vivoAlreadyBumped = currentVersions.vivo.versionName === targetVersion;

  const phoneCode = resolveVersionCode(phoneVersionCode, currentVersions.phone.versionCode, 'phone', {
    alreadyAtTargetVersion: phoneAlreadyBumped,
  });
  const wearCode = resolveVersionCode(wearVersionCode, currentVersions.wear.versionCode, 'wear', {
    alreadyAtTargetVersion: wearAlreadyBumped,
  });
  const vivoCode = resolveVersionCode(vivoVersionCode, currentVersions.vivo.versionCode, 'vivo', {
    alreadyAtTargetVersion: vivoAlreadyBumped,
  });

  const bp = validateBrandPackInputs({
    brandPacksRaw,
    minPhoneVersionCode,
    existingFiles: existingBrandPackFiles,
    hasBrandpackKey,
    dryRun,
  });

  const warnings = [...bp.warnings];
  const errors = [...bp.errors];

  const existingTagSet = new Set(existingTags);
  const tagConflicts = channels
    .map((ch) => `${ch}-v${targetVersion}`)
    .filter((tag) => existingTagSet.has(tag));

  if (tagConflicts.length > 0) {
    const msg = `以下 GitHub Release 标签已存在：${tagConflicts.join(', ')}`;
    if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
    else errors.push(msg);
  }

  if (runVivo && !hasVivoCreds) {
    const msg = '已选择 vivo 通道，但未检测到完整的 VIVO_SIGN_CERT_PEM / VIVO_SIGN_PRIVATE_PEM Secrets。';
    if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
    else errors.push(msg);
  }

  if (!mainCiOk) {
    const msg = '最新 main 分支 CI (build.yml) 未处于全绿状态。';
    if (dryRun) warnings.push(`${msg} (dry_run 模式继续输出预览计划)`);
    else errors.push(`${msg} 正式发车已中止。`);
  }

  let bpNote;
  if (bp.runSignBrandPacks) {
    bpNote = `将复用 \`sign-brand-pack.yml\`（\`mode=artifact\`, \`BRANDPACK_SIGN_KEY_PEM\`, kid \`50d365f3cdc03364\`）签发 \`${bp.brandPacks}\`，并与升号改动**原子合入同一发版 PR \`release/v${targetVersion}\`**`;
    if (bp.minPhoneVersionCode) {
      bpNote += `（\`min_phone_version_code=${bp.minPhoneVersionCode}\`）`;
    }
  } else if (hasBrandpackKey) {
    bpNote = '已检测到 `BRANDPACK_SIGN_KEY_PEM`（kid `50d365f3cdc03364`）；未传入 `brand_packs`，本次跳过调用 `sign-brand-pack.yml`。';
  } else {
    bpNote = '未检测到 `BRANDPACK_SIGN_KEY_PEM`；已复用 `sign-brand-pack.yml` 接口，本次跳过。';
  }

  const prCiStrategyNote = hasReleaseTrainToken
    ? '已配置 `RELEASE_TRAIN_TOKEN`（优先原生触发 `pull_request` CI，若未注册检查则自动 `workflow_dispatch` 兜底 `build.yml`）'
    : '使用默认 `GITHUB_TOKEN` 创建升号 PR + 显式 `workflow_dispatch` 触发 `build.yml` 必选检查并轮询回读';

  const rows = [];
  if (runPhone) {
    const phoneTargetNote = phoneAlreadyBumped && phoneCode === currentVersions.phone.versionCode
      ? `\`${targetVersion}\` (${phoneCode}, 已就位幂等复用)`
      : `\`${targetVersion}\` (${phoneCode})`;
    rows.push(`| phone | \`${currentVersions.phone.versionName}\` (${currentVersions.phone.versionCode}) | ${phoneTargetNote} | \`phone-v${targetVersion}\` | \`publish-release.yml\` (APK v3.1 双签) |`);
  }
  if (runWear) {
    const wearTargetNote = wearAlreadyBumped && wearCode === currentVersions.wear.versionCode
      ? `\`${targetVersion}\` (${wearCode}, 已就位幂等复用)`
      : `\`${targetVersion}\` (${wearCode})`;
    rows.push(`| wear | \`${currentVersions.wear.versionName}\` (${currentVersions.wear.versionCode}) | ${wearTargetNote} | \`wear-v${targetVersion}\` | \`publish-release.yml\` |`);
  }
  if (runVivo) {
    const vivoTargetNote = vivoAlreadyBumped && vivoCode === currentVersions.vivo.versionCode
      ? `\`${targetVersion}\` (${vivoCode}, 已就位幂等复用)`
      : `\`${targetVersion}\` (${vivoCode})`;
    rows.push(`| vivo | \`${currentVersions.vivo.versionName}\` (${currentVersions.vivo.versionCode}) | ${vivoTargetNote} | \`vivo-v${targetVersion}\` | \`scripts/build-vivo-watch.sh\` (标准版 + Lite 双 RPK，\`--prerelease\` 隔离) |`);
  }

  const summaryMarkdown = [
    '## Release Train 编排计划',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（仅演练预览，不修改仓库/不发版）' : 'LIVE（真实发车）'}\``,
    `- **目标版本**：\`${targetVersion}\``,
    `- **执行通道（严格顺序）**：\`${channels.join(', ')}\``,
    `- **分支保护兼容**：发版改动通过 \`release/v${targetVersion}\` PR 合入 \`main\`（等待 \`build\` 通过后合并）`,
    `- **升号 PR CI 触发策略**：${prCiStrategyNote}`,
    `- **品牌包签名（复用 PR #215）**：${bpNote}`,
    `- **标签冲突**：\`${tagConflicts.length > 0 ? tagConflicts.join(', ') : '无'}\``,
    '',
    '| 通道 | 当前版本 | 目标版本 | Release Tag | 执行方式 |',
    '| :--- | :--- | :--- | :--- | :--- |',
    ...rows,
    '',
    '- 后续步骤：选定通道全部完成后触发 `release-cf.yml` 双站同步，并核验 `latest.json`、`updates/latest.json`、`vivo/latest.json`、`api/releases`、`catalog.json`（确认零 `vivo`/`.brandpack` 泄漏进主 `latest.json`）。',
  ].join('\n');

  const githubOutputs = {
    version: targetVersion,
    channels_csv: channels.join(','),
    run_phone: String(runPhone),
    run_wear: String(runWear),
    run_vivo: String(runVivo),
    phone_code: String(phoneCode),
    wear_code: String(wearCode),
    vivo_code: String(vivoCode),
    run_sign_brand_packs: String(bp.runSignBrandPacks),
    brand_packs: bp.brandPacks,
  };

  return {
    version: targetVersion,
    channels,
    channelsCsv: githubOutputs.channels_csv,
    dryRun: Boolean(dryRun),
    runPhone,
    runWear,
    runVivo,
    phoneCode,
    wearCode,
    vivoCode,
    runSignBrandPacks: bp.runSignBrandPacks,
    brandPacks: bp.brandPacks,
    minPhoneVersionCode: bp.minPhoneVersionCode,
    hasReleaseTrainToken: Boolean(hasReleaseTrainToken),
    tagConflicts,
    warnings,
    errors,
    rows,
    summaryMarkdown,
    githubOutputs,
  };
}

function isGithubActionsCheckRun(checkRun) {
  const slug = checkRun?.app?.slug;
  return !slug || slug === 'github-actions';
}

/**
 * Deduplicate check-runs for a given status context by `check_suite.id` (keeping
 * the highest check-run `id` within each suite so in-place reruns supersede failed
 * attempts, while distinct workflow runs / check-suites with the same context name
 * are all preserved and evaluated independently).
 */
function dedupeLatestCheckRunsBySuite(candidates = []) {
  const bySuite = new Map();
  candidates.forEach((cr, idx) => {
    const suiteId = cr?.check_suite?.id;
    const key = suiteId !== undefined && suiteId !== null && String(suiteId) !== ''
      ? `suite:${suiteId}`
      : `cr:${cr?.id ?? idx}`;
    const prev = bySuite.get(key);
    if (!prev || Number(cr?.id || 0) > Number(prev?.id || 0)) {
      bySuite.set(key, cr);
    }
  });
  return Array.from(bySuite.values()).sort((a, b) => Number(b?.id || 0) - Number(a?.id || 0));
}

function matchesCommitSha(candidateSha, targetSha) {
  const a = String(candidateSha ?? '').trim().toLowerCase();
  const b = String(targetSha ?? '').trim().toLowerCase();
  if (!a || !b) return false;
  return a === b || a.startsWith(b) || b.startsWith(a);
}

/**
 * Pure decision helper for whether `release-train` needs to approve an
 * `action_required` run or explicitly trigger `workflow_dispatch` for `build.yml`
 * when a PR created with `GITHUB_TOKEN` suppresses `pull_request` CI events.
 */
export function decideReleasePrCiAction({
  workflowRuns = [],
  checkRuns = [],
  headSha,
  requiredContexts = DEFAULT_REQUIRED_PR_CHECKS,
  canApproveRuns = false,
  attemptedApprovalRunIds = new Set(),
}) {
  const normalizedSha = String(headSha ?? '').trim().toLowerCase();
  if (!SAFE_SHA_RE.test(normalizedSha)) {
    throw new Error(`非法 headSha '${headSha}'：无法判定升号 PR 检查触发策略。`);
  }

  const shaRuns = (Array.isArray(workflowRuns) ? workflowRuns : [])
    .filter((run) => matchesCommitSha(run?.head_sha, normalizedSha));
  const ghaChecks = (Array.isArray(checkRuns) ? checkRuns : [])
    .filter((cr) => isGithubActionsCheckRun(cr));

  const requiredSet = new Set(requiredContexts);
  const matchingChecks = ghaChecks.filter((cr) => requiredSet.has(cr?.name));
  const requiredByCtx = requiredContexts.map((ctx) => ({
    ctx,
    suites: dedupeLatestCheckRunsBySuite(matchingChecks.filter((cr) => cr?.name === ctx)),
  }));

  const activeCheck = requiredByCtx
    .flatMap((entry) => entry.suites)
    .find((cr) => cr?.status && cr.status !== 'completed');
  if (activeCheck) {
    return {
      action: 'none',
      reason: `required_check_active:${activeCheck.name}(${activeCheck.status})`,
      runId: null,
    };
  }

  const allRequiredPassed = requiredByCtx.length > 0 && requiredByCtx.every(({ suites }) =>
    suites.length > 0 && suites.every((cr) => cr?.status === 'completed' && cr?.conclusion === 'success'),
  );
  if (allRequiredPassed) {
    return { action: 'none', reason: 'required_checks_already_passed', runId: null };
  }

  const activeWorkflowRun = shaRuns.find((run) => run?.status && run.status !== 'completed');
  if (activeWorkflowRun) {
    return {
      action: 'none',
      reason: `workflow_run_active:${activeWorkflowRun.status}`,
      runId: Number(activeWorkflowRun.id) || null,
      htmlUrl: activeWorkflowRun.html_url || '',
    };
  }

  const succeededWorkflowRun = shaRuns.find(
    (run) => run?.status === 'completed' && run?.conclusion === 'success',
  );
  if (succeededWorkflowRun) {
    return {
      action: 'none',
      reason: 'workflow_run_completed_success',
      runId: Number(succeededWorkflowRun.id) || null,
      htmlUrl: succeededWorkflowRun.html_url || '',
    };
  }

  const actionRequiredRun = shaRuns.find((run) => run?.conclusion === 'action_required');
  if (actionRequiredRun) {
    const runId = Number(actionRequiredRun.id) || null;
    if (canApproveRuns && runId && !attemptedApprovalRunIds.has(runId)) {
      return {
        action: 'approve_run',
        reason: 'pull_request_run_action_required',
        runId,
        htmlUrl: actionRequiredRun.html_url || '',
      };
    }
    return {
      action: 'dispatch_workflow',
      reason: 'pull_request_run_action_required_fallback_dispatch',
      blockedRunId: runId,
      htmlUrl: actionRequiredRun.html_url || '',
    };
  }

  if (shaRuns.length === 0 && matchingChecks.length === 0) {
    return {
      action: 'dispatch_workflow',
      reason: 'no_ci_triggered_by_pr_token',
      runId: null,
    };
  }

  if (matchingChecks.length === 0) {
    return {
      action: 'dispatch_workflow',
      reason: 'completed_suite_without_required_check_runs',
      runId: null,
    };
  }

  return {
    action: 'none',
    reason: 'existing_required_check_completed_non_success',
    runId: null,
  };
}

/**
 * Evaluate required check-runs on the release PR HEAD commit while ignoring
 * unrelated 3rd-party ghost check-suites (e.g. queued Vercel / Travis / Cloudflare
 * suites with 0 check-runs) and handling in-flight `workflow_dispatch` runs.
 */
export function evaluateReleasePrChecks({
  checkRuns = [],
  trackedRun = null,
  requiredContexts = DEFAULT_REQUIRED_PR_CHECKS,
}) {
  const ghaChecks = (Array.isArray(checkRuns) ? checkRuns : [])
    .filter((cr) => isGithubActionsCheckRun(cr));

  const requiredSet = new Set(requiredContexts);
  const contexts = [];

  const trackedActive = Boolean(
    trackedRun && trackedRun.status && trackedRun.status !== 'completed',
  );
  const trackedFailed = Boolean(
    trackedRun
      && trackedRun.status === 'completed'
      && trackedRun.conclusion
      && trackedRun.conclusion !== 'success',
  );

  for (const ctx of requiredContexts) {
    const rawCandidates = ghaChecks
      .filter((cr) => cr?.name === ctx)
      .sort((a, b) => Number(b?.id || 0) - Number(a?.id || 0));
    const candidates = dedupeLatestCheckRunsBySuite(rawCandidates);

    if (candidates.length === 0) {
      if (trackedFailed) {
        contexts.push({
          name: ctx,
          state: 'failed',
          detail: `tracked_workflow_${trackedRun.conclusion}`,
          url: trackedRun.html_url || '',
        });
      } else if (trackedActive) {
        contexts.push({
          name: ctx,
          state: 'pending',
          detail: `waiting_for_job_registration(run#${trackedRun.id}:${trackedRun.status})`,
          url: trackedRun.html_url || '',
        });
      } else {
        contexts.push({
          name: ctx,
          state: 'pending',
          detail: 'no_check_run_registered_yet',
          url: '',
        });
      }
      continue;
    }

    const activeRun = candidates.find((cr) => cr.status !== 'completed');
    if (activeRun) {
      const completedCount = candidates.filter((cr) => cr.status === 'completed').length;
      const multiNote = candidates.length > 1 ? `(${completedCount}/${candidates.length})` : '';
      contexts.push({
        name: ctx,
        state: 'pending',
        detail: `${activeRun.status}${multiNote}`,
        url: activeRun.html_url || activeRun.details_url || '',
      });
      continue;
    }

    if (trackedActive) {
      contexts.push({
        name: ctx,
        state: 'pending',
        detail: `waiting_for_dispatched_run(run#${trackedRun.id}:${trackedRun.status})`,
        url: trackedRun.html_url || '',
      });
      continue;
    }

    const failedRun = candidates.find((cr) => cr.conclusion !== 'success');
    if (failedRun) {
      contexts.push({
        name: ctx,
        state: 'failed',
        detail: `completed/${failedRun.conclusion || 'unknown'}`,
        url: failedRun.html_url || failedRun.details_url || '',
      });
      continue;
    }

    const passedRun = candidates[0];
    contexts.push({
      name: ctx,
      state: 'passed',
      detail: candidates.length > 1
        ? `completed/success(${candidates.length}/${candidates.length})`
        : 'completed/success',
      url: passedRun.html_url || passedRun.details_url || '',
    });
  }

  const otherByName = new Map();
  for (const cr of ghaChecks) {
    const name = String(cr?.name ?? '').trim();
    if (!name || requiredSet.has(name)) continue;
    const prev = otherByName.get(name);
    if (!prev || Number(cr?.id || 0) > Number(prev?.id || 0)) {
      otherByName.set(name, cr);
    }
  }
  const otherChecks = Array.from(otherByName.values()).map((cr) => ({
    name: cr.name,
    status: cr.status || 'unknown',
    conclusion: cr.conclusion || '',
    url: cr.html_url || cr.details_url || '',
  }));

  const failedCtx = contexts.find((c) => c.state === 'failed');
  const allPassed = contexts.length > 0 && contexts.every((c) => c.state === 'passed');
  const state = failedCtx ? 'failed' : (allPassed ? 'passed' : 'pending');

  const reqSummary = contexts.map((c) => `${c.name}=${c.detail}`).join(', ');
  const otherSummary = otherChecks.length > 0
    ? ` | optional=[${otherChecks.map((o) => `${o.name}:${o.status}${o.conclusion ? `/${o.conclusion}` : ''}`).join(', ')}]`
    : '';
  const summaryLine = `${reqSummary}${otherSummary}`;
  const failureReason = failedCtx
    ? `必选检查 '${failedCtx.name}' 失败（${failedCtx.detail}${failedCtx.url ? `，详情：${failedCtx.url}` : ''}）`
    : '';

  return {
    state,
    contexts,
    otherChecks,
    failureReason,
    summaryLine,
  };
}

/**
 * Orchestrate release PR CI triggering and bounded check polling with Beijing-time
 * (`UTC+8`) diagnostic logs and `$GITHUB_STEP_SUMMARY` reporting.
 */
export async function orchestrateReleasePrChecks({
  repo,
  prNumber,
  prUrl = '',
  branch,
  headSha,
  tokenSource = 'GITHUB_TOKEN',
  requiredContexts = DEFAULT_REQUIRED_PR_CHECKS,
  ciWorkflowFile = 'build.yml',
  auxiliaryWorkflowFiles = ['train-conflict-check.yml'],
  timeoutMs = 20 * 60 * 1000,
  pollIntervalMs = 20 * 1000,
  initialGraceMs = null,
  locateDispatchTimeoutMs = 120 * 1000,
  locatePollIntervalMs = 5 * 1000,
  autoFallbackDispatchAfterMs = 60 * 1000,
  io,
}) {
  if (!SAFE_REPO_RE.test(String(repo ?? ''))) {
    throw new Error(`非法仓库标识：${repo}`);
  }
  if (!POSITIVE_INT_RE.test(String(prNumber ?? '')) || Number(prNumber) <= 0) {
    throw new Error(`非法 PR 编号：${prNumber}`);
  }
  if (!SAFE_BRANCH_RE.test(String(branch ?? '')) || String(branch).includes('..')) {
    throw new Error(`非法分支名称：${branch}`);
  }
  const normalizedSha = String(headSha ?? '').trim().toLowerCase();
  if (!SAFE_SHA_RE.test(normalizedSha)) {
    throw new Error(`非法 HEAD SHA：${headSha}`);
  }
  if (!io || typeof io.listWorkflowRuns !== 'function' || typeof io.listCheckRuns !== 'function') {
    throw new Error('orchestrateReleasePrChecks 需要提供 io 适配器。');
  }

  const now = typeof io.now === 'function' ? io.now : () => Date.now();
  const sleep = typeof io.sleep === 'function'
    ? io.sleep
    : (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const log = typeof io.log === 'function' ? io.log : (msg) => console.log(redactTokens(msg));
  const writeSummary = typeof io.writeSummary === 'function' ? io.writeSummary : () => {};
  const canApproveRuns = tokenSource !== 'GITHUB_TOKEN' && typeof io.approveWorkflowRun === 'function';

  const startedAtMs = now();
  const shortSha = normalizedSha.slice(0, 8);
  const timeoutSec = Math.round(timeoutMs / 1000);
  const graceMs = initialGraceMs !== null
    ? initialGraceMs
    : (tokenSource === 'GITHUB_TOKEN' ? 3000 : 8000);

  log(
    `[${formatBeijingTime(now())}] 开始校验升号 PR #${prNumber} 必选检查：`
    + `branch=${branch}, head=${shortSha}, token_source=${tokenSource}, `
    + `required=[${requiredContexts.join(', ')}], timeout=${timeoutSec}s`,
  );

  if (graceMs > 0) {
    await sleep(graceMs);
  }

  let dispatched = false;
  let dispatchReason = 'native_pull_request';
  let trackedRunId = null;
  let trackedRun = null;
  const attemptedApprovalRunIds = new Set();
  let pollCount = 0;
  let lastWorkflowRuns = [];
  let lastCheckRuns = [];
  let lastEval = null;

  const dispatchExplicitCi = async (reason, baselineRuns) => {
    const knownIds = new Set(
      (Array.isArray(baselineRuns) ? baselineRuns : [])
        .map((r) => Number(r?.id))
        .filter((n) => Number.isFinite(n) && n > 0),
    );
    log(
      `[${formatBeijingTime(now())}] 检测到 PR #${prNumber} (${shortSha}) 未自动运行必选 CI（reason=${reason}），`
      + `显式触发 workflow_dispatch: ${ciWorkflowFile} --ref ${branch}...`,
    );
    await io.dispatchWorkflow(ciWorkflowFile, branch);
    for (const auxWf of auxiliaryWorkflowFiles) {
      try {
        await io.dispatchWorkflow(auxWf, branch);
        log(`[${formatBeijingTime(now())}] 已同步触发辅助检查工作流 ${auxWf} --ref ${branch}`);
      } catch (auxErr) {
        log(
          `[${formatBeijingTime(now())}] ::warning::触发可选辅助工作流 ${auxWf} 失败（不影响必选检查 ${ciWorkflowFile}）：`
          + `${redactTokens(auxErr?.message || auxErr)}`,
        );
      }
    }

    const locateStartMs = now();
    while (now() - locateStartMs < locateDispatchTimeoutMs) {
      await sleep(locatePollIntervalMs);
      const runs = await io.listWorkflowRuns(ciWorkflowFile, branch);
      lastWorkflowRuns = Array.isArray(runs) ? runs : [];
      const matched = lastWorkflowRuns.find((run) => {
        const id = Number(run?.id);
        if (!Number.isFinite(id) || knownIds.has(id)) return false;
        if (run?.conclusion === 'action_required') return false;
        return matchesCommitSha(run?.head_sha, normalizedSha);
      });
      if (matched) {
        dispatched = true;
        dispatchReason = reason;
        trackedRunId = Number(matched.id);
        trackedRun = matched;
        log(
          `[${formatBeijingTime(now())}] 已绑定显式触发的 ${ciWorkflowFile} 运行记录：run #${trackedRunId} `
          + `(status=${matched.status}, url=${matched.html_url || 'n/a'})`,
        );
        return matched;
      }
    }

    const diag = `显式触发 ${ciWorkflowFile} (--ref ${branch}) 后 ${Math.round(locateDispatchTimeoutMs / 1000)}s 内未找到匹配 head=${shortSha} 的运行记录。`;
    writeSummary([
      `### ❌ 升号 PR #${prNumber} CI 触发定位超时`,
      `- **时间**：\`${formatBeijingTime(now())}\``,
      `- **PR**：${prUrl ? `[#${prNumber}](${prUrl})` : `#${prNumber}`} (\`${branch}\` @ \`${shortSha}\`)`,
      `- **令牌来源**：\`${tokenSource}\``,
      `- **触发原因**：\`${reason}\``,
      `- **错误详情**：${diag}`,
    ].join('\n'));
    throw new Error(diag);
  };

  while (now() - startedAtMs < timeoutMs) {
    pollCount += 1;
    const elapsedSec = Math.round((now() - startedAtMs) / 1000);

    lastWorkflowRuns = (await io.listWorkflowRuns(ciWorkflowFile, branch)) || [];
    lastCheckRuns = (await io.listCheckRuns(normalizedSha)) || [];

    if (!dispatched) {
      const decision = decideReleasePrCiAction({
        workflowRuns: lastWorkflowRuns,
        checkRuns: lastCheckRuns,
        headSha: normalizedSha,
        requiredContexts,
        canApproveRuns,
        attemptedApprovalRunIds,
      });

      if (decision.action === 'approve_run' && decision.runId) {
        attemptedApprovalRunIds.add(decision.runId);
        log(
          `[${formatBeijingTime(now())}] 尝试对 action_required 运行 #${decision.runId} 调用 approve...`,
        );
        try {
          await io.approveWorkflowRun(decision.runId);
        } catch (approveErr) {
          log(
            `[${formatBeijingTime(now())}] approve 运行 #${decision.runId} 未放行（将自动回退 workflow_dispatch）：`
            + `${redactTokens(approveErr?.message || approveErr)}`,
          );
        }
        await sleep(locatePollIntervalMs);
        continue;
      }

      const timedOutWaitingForNativeTrigger = (now() - startedAtMs >= autoFallbackDispatchAfterMs)
        && decision.reason !== 'required_checks_already_passed'
        && !decision.reason.startsWith('required_check_active')
        && !decision.reason.startsWith('workflow_run_active')
        && decision.reason !== 'workflow_run_completed_success'
        && decision.reason !== 'existing_required_check_completed_non_success';

      if (decision.action === 'dispatch_workflow' || timedOutWaitingForNativeTrigger) {
        const triggerWhy = decision.action === 'dispatch_workflow'
          ? decision.reason
          : `native_trigger_grace_exceeded(${decision.reason})`;
        await dispatchExplicitCi(triggerWhy, lastWorkflowRuns);
        lastCheckRuns = (await io.listCheckRuns(normalizedSha)) || [];
      } else if (decision.runId && !trackedRunId) {
        trackedRunId = decision.runId;
      }
    }

    if (trackedRunId) {
      const fromList = lastWorkflowRuns.find((r) => Number(r?.id) === Number(trackedRunId));
      if (fromList) {
        trackedRun = fromList;
      } else if (typeof io.getWorkflowRun === 'function') {
        trackedRun = await io.getWorkflowRun(trackedRunId);
      }
    }

    lastEval = evaluateReleasePrChecks({
      checkRuns: lastCheckRuns,
      trackedRun,
      requiredContexts,
    });

    log(
      `[${formatBeijingTime(now())}] [poll #${pollCount} ${elapsedSec}s/${timeoutSec}s] `
      + `PR #${prNumber} (${shortSha}): ${lastEval.summaryLine}`,
    );

    if (lastEval.state === 'passed') {
      const modeDesc = dispatched
        ? `显式 \`workflow_dispatch\` 触发（\`${dispatchReason}\`，run \`#${trackedRunId}\`）`
        : `复用原生 \`pull_request\` 检查${trackedRunId ? `（run \`#${trackedRunId}\`）` : ''}`;
      writeSummary([
        `- **升号 PR 必选检查已通过**：${prUrl ? `[#${prNumber}](${prUrl})` : `#${prNumber}`} `
        + `(\`${shortSha}\`, \`token_source=${tokenSource}\`, ${modeDesc}，耗时 \`${elapsedSec}s\`)`,
      ].join('\n'));
      return {
        ok: true,
        dispatched,
        dispatchReason,
        trackedRunId,
        pollCount,
        elapsedMs: now() - startedAtMs,
        evaluation: lastEval,
      };
    }

    if (lastEval.state === 'failed') {
      writeSummary([
        `### ❌ 升号 PR #${prNumber} 必选检查失败`,
        `- **时间**：\`${formatBeijingTime(now())}\``,
        `- **PR**：${prUrl ? `[#${prNumber}](${prUrl})` : `#${prNumber}`} (\`${branch}\` @ \`${shortSha}\`)`,
        `- **令牌来源**：\`${tokenSource}\`（显式触发：\`${dispatched}\`）`,
        `- **失败原因**：${lastEval.failureReason}`,
        `- **检查快照**：\`${lastEval.summaryLine}\``,
      ].join('\n'));
      throw new Error(`PR #${prNumber} (${shortSha}) ${lastEval.failureReason}`);
    }

    if (now() - startedAtMs + pollIntervalMs >= timeoutMs) {
      break;
    }
    await sleep(pollIntervalMs);
  }

  const totalElapsedSec = Math.round((now() - startedAtMs) / 1000);
  const shaRunsSummary = lastWorkflowRuns
    .filter((r) => matchesCommitSha(r?.head_sha, normalizedSha))
    .map((r) => `#${r.id}(${r.event}:${r.status}/${r.conclusion || 'pending'})`)
    .join(', ') || 'none';
  const checkSummary = lastEval ? lastEval.summaryLine : 'no_evaluation';

  writeSummary([
    `### ⏰ 升号 PR #${prNumber} 等待必选检查超时（${totalElapsedSec}s）`,
    `- **时间**：\`${formatBeijingTime(now())}\``,
    `- **PR**：${prUrl ? `[#${prNumber}](${prUrl})` : `#${prNumber}`} (\`${branch}\` @ \`${shortSha}\`)`,
    `- **令牌来源**：\`${tokenSource}\`（显式 \`workflow_dispatch\`：\`${dispatched}\`，绑定 run：\`${trackedRunId ?? 'none'}\`）`,
    `- **最终检查状态**：\`${checkSummary}\``,
    `- **匹配 HEAD 的工作流运行**：\`${shaRunsSummary}\``,
    '- **排查建议**：检查 GitHub Hosted Windows Runner 队列是否拥塞或手工打开上述 run 链接查看卡点；合并完成后重跑 `release-train.yml` 将自动幂等跳过建 PR 直接进入分通道发布。',
  ].join('\n'));

  throw new Error(
    `等待升号 PR #${prNumber} (${branch} @ ${shortSha}) 必选检查 [${requiredContexts.join(', ')}] 超时`
    + `（已等待 ${totalElapsedSec}s / 上限 ${timeoutSec}s；checks=[${checkSummary}]；runs=[${shaRunsSummary}]）。`,
  );
}

/**
 * Pure mirror of publish-cf-pages.ps1 root latest.json & updates/latest.json
 * asset selection, channel isolation, and completeness guards.
 */
export function selectRootAndShownAssets({
  companionRelease,
  channelReleases = [],
  companionNames = COMPANION_ASSET_NAMES,
}) {
  if (!companionRelease || !companionRelease.tag_name) {
    throw new Error('companionRelease 缺失 tag_name。');
  }

  const sanitizedReleases = [companionRelease, ...channelReleases]
    .filter((rel) => rel && !rel.prerelease && !/-rc\.\d+$/i.test(String(rel.tag_name ?? '')))
    .map((rel) => ({
      ...rel,
      assets: (rel.assets ?? []).filter((asset) => {
        const name = String(asset?.name ?? '').toLowerCase();
        return !name.endsWith('.brandpack') && !name.includes('vivo') && !name.endsWith('.zab');
      }),
    }));
  if (sanitizedReleases.length === 0) {
    throw new Error('不存在有效的稳定版发布条目（已过滤全部 prerelease / -rc.N 预览条目）。');
  }

  const phoneChannel = sanitizedReleases
    .filter((rel) => TAG_PATTERNS.phone.test(rel.tag_name))
    .sort((a, b) => compareSemver(
      a.tag_name.replace(/^phone-v/, ''),
      b.tag_name.replace(/^phone-v/, ''),
    ) * -1);

  const rootRelease = phoneChannel.length > 0 ? phoneChannel[0] : sanitizedReleases[0];

  const byVersion = [...sanitizedReleases].sort((a, b) => {
    const va = a.tag_name.replace(/^(phone-|wear-)?v/, '');
    const vb = b.tag_name.replace(/^(phone-|wear-)?v/, '');
    const cmp = compareSemver(va, vb);
    if (cmp !== 0) return -cmp;
    const aIsPrefixed = !a.tag_name.startsWith('v');
    const bIsPrefixed = !b.tag_name.startsWith('v');
    if (aIsPrefixed !== bIsPrefixed) return aIsPrefixed ? 1 : -1;
    return 0;
  });

  const shownAssets = {};
  for (const entry of byVersion) {
    for (const asset of entry.assets ?? []) {
      if (!Object.prototype.hasOwnProperty.call(shownAssets, asset.name)) {
        shownAssets[asset.name] = {
          version: entry.tag_name.replace(/^(phone-|wear-)?v/, 'v'),
          tag: entry.tag_name,
        };
      }
    }
  }

  for (const name of companionNames) {
    if (!Object.prototype.hasOwnProperty.call(shownAssets, name)) {
      throw new Error(`Missing latest release asset: ${name}`);
    }
  }

  const activeTags = new Set([
    ...Object.values(shownAssets).map((item) => item.tag),
    companionRelease.tag_name,
  ]);

  return {
    rootRelease,
    shownAssets,
    updatesCatalogReleases: byVersion.filter((entry) => activeTags.has(entry.tag_name)),
    activeTags: Array.from(activeTags),
  };
}

/**
 * Verify a live manifest payload for valid JSON, zero vivo/.brandpack leak
 * on main/updates channels, and target version freshness.
 */
export function verifyManifestIsolationAndFreshness({
  name,
  rawText,
  forbidLeak = false,
  targetVersion = '',
  runVivo = false,
}) {
  const errors = [];
  let parsed;
  try {
    parsed = JSON.parse(String(rawText ?? ''));
  } catch (exc) {
    return {
      ok: false,
      note: '无效 JSON',
      errors: [`${name} JSON 解析失败：${exc.message}`],
      parsed: null,
    };
  }

  let note = 'OK';
  // Strip human prose release-note bodies (`body`) before scanning structural
  // fields (tags, release titles, asset filenames, download URLs, flags) so
  // historical notes like v1.0.8 ("完整版、圆表 Lite 与 vivo 不受此回归影响") never
  // trigger false-positive channel-leak alerts while real tag/asset leaks fail.
  const PROSE_NOTE_KEYS = new Set(['body']);
  const structuralRaw = parsed !== null && typeof parsed === 'object'
    ? JSON.stringify(parsed, (key, value) => (PROSE_NOTE_KEYS.has(key) ? undefined : value))
    : String(rawText ?? '');
  if (forbidLeak) {
    const lower = structuralRaw.toLowerCase();
    const leaks = [];
    if (lower.includes('vivo')) leaks.push('vivo');
    if (lower.includes('.brandpack')) leaks.push('.brandpack');
    if (lower.includes('.zab') || lower.includes('zepp-v')) leaks.push('zepp');
    if (/-rc\.\d+/i.test(structuralRaw)) leaks.push('-rc.');
    const hasPrereleaseFlag = parsed?.prerelease === true
      || (Array.isArray(parsed?.releases) && parsed.releases.some((r) => r?.prerelease === true));
    if (hasPrereleaseFlag) leaks.push('prerelease');
    if (leaks.length > 0) {
      errors.push(`${name} 检测到隔离泄漏：${JSON.stringify(leaks)}`);
      note = `泄漏警告: ${leaks.join(', ')}`;
    } else {
      note = '零 vivo / zepp / .brandpack / -rc. 泄漏';
    }
  } else if (name === 'vivo latest.json' && runVivo) {
    const rawTag = typeof parsed?.tag_name === 'string' ? parsed.tag_name.trim() : '';
    const tagVer = rawTag.startsWith('vivo-v') ? rawTag.slice('vivo-v'.length) : '';
    const gotVer = String(tagVer || parsed?.version || parsed?.versionName || '');
    const assetNames = Array.isArray(parsed?.assets) ? parsed.assets.map((a) => String(a?.name ?? '')) : [];
    const hasStd = gotVer ? assetNames.includes(`wrist-car-control-vivo-${gotVer}.rpk`) : false;
    const hasLite = gotVer ? assetNames.includes(`wrist-car-control-vivo-lite-${gotVer}.rpk`) : false;
    const pkgNote = hasStd && hasLite ? '含标准版 + Lite 双包' : (hasStd ? '仅标准版' : '未检出标准包');
    if (targetVersion && gotVer && gotVer !== targetVersion) {
      note = `线上版本 \`${gotVer}\`（${pkgNote}；目标 \`${targetVersion}\`，可能存在 CDN 缓存）`;
    } else {
      note = `version=${gotVer || 'n/a'}（${pkgNote}）`;
    }
  }

  if ((name === 'main latest.json' || name === 'updates latest.json') && targetVersion) {
    if (!structuralRaw.includes(targetVersion)) {
      errors.push(`${name} 版本不新鲜：未包含目标版本 ${targetVersion}`);
      note = `版本不新鲜（目标 ${targetVersion}）`;
    } else {
      note += `；含目标版本 ${targetVersion}`;
    }
  }

  return {
    ok: errors.length === 0,
    note,
    errors,
    parsed,
  };
}

/**
 * Validate active brand list count, uniqueness, upper cap, and optional
 * catalog parity.
 */
export function verifyActiveBrandCatalog({
  activeBrandIds,
  catalogBrandIds = null,
  maxBrands = DEFAULT_MAX_BRANDS,
}) {
  const errors = [];
  if (!Array.isArray(activeBrandIds) || activeBrandIds.length === 0) {
    return { ok: false, errors: ['activeBrands 列表为空或格式非法。'], count: 0, entries: [] };
  }
  const seen = new Set();
  const duplicates = [];
  const normalizedEntries = [];
  const normalizedIds = [];
  for (const rawItem of activeBrandIds) {
    let id;
    let vehicleType = 'car';
    let minPhoneVersionCode = null;
    if (typeof rawItem === 'string') {
      id = rawItem;
    } else if (rawItem && typeof rawItem === 'object' && !Array.isArray(rawItem)) {
      id = rawItem.id;
      if (rawItem.vehicle_type !== undefined && rawItem.vehicle_type !== null && rawItem.vehicle_type !== '') {
        if (rawItem.vehicle_type !== 'car' && rawItem.vehicle_type !== 'two_wheel') {
          errors.push(`非法 vehicle_type（${String(id)}）：${String(rawItem.vehicle_type)}`);
        } else {
          vehicleType = rawItem.vehicle_type;
        }
      }
      if (rawItem.minPhoneVersionCode !== undefined && rawItem.minPhoneVersionCode !== null) {
        const code = Number(rawItem.minPhoneVersionCode);
        if (!Number.isInteger(code) || code <= 0) {
          errors.push(`非法 minPhoneVersionCode（${String(id)}）：${String(rawItem.minPhoneVersionCode)}`);
        } else {
          minPhoneVersionCode = code;
        }
      }
    } else {
      errors.push(`非法品牌条目：${String(rawItem)}`);
      continue;
    }

    if (typeof id !== 'string' || !/^[a-z0-9][a-z0-9_-]*$/.test(id)) {
      errors.push(`非法品牌 ID：${String(id)}`);
      continue;
    }
    if (seen.has(id)) duplicates.push(id);
    seen.add(id);
    normalizedIds.push(id);
    normalizedEntries.push({ id, vehicleType, minPhoneVersionCode });
  }
  if (duplicates.length > 0) {
    errors.push(`activeBrands 存在重复品牌 ID：${duplicates.join(', ')}`);
  }
  if (activeBrandIds.length > maxBrands) {
    errors.push(`品牌数量超限：${activeBrandIds.length} > maxBrands(${maxBrands})`);
  }

  if (catalogBrandIds !== null) {
    const catalogSet = new Set(catalogBrandIds);
    const missing = normalizedIds.filter((id) => !catalogSet.has(id));
    const extra = catalogBrandIds.filter((id) => !seen.has(id));
    if (missing.length > 0) {
      errors.push(`catalog 缺失活跃品牌：${missing.join(', ')}`);
    }
    if (extra.length > 0) {
      errors.push(`catalog 包含未登记品牌：${extra.join(', ')}`);
    }
  }

  return {
    ok: errors.length === 0,
    errors,
    count: activeBrandIds.length,
    entries: normalizedEntries,
  };
}

/**
 * Read current versions and brand-pack JSON filenames from a repository root.
 */
export function readRepoReleaseState(repoRoot) {
  const readText = (rel) => fs.readFileSync(path.join(repoRoot, rel), 'utf8');
  const phone = parseGradleVersion(readText('android/app/build.gradle'), 'android/app/build.gradle');
  const watch = parseGradleVersion(readText('android/watch/build.gradle'), 'android/watch/build.gradle');
  const bandManifest = JSON.parse(readText('band/src/manifest.json'));
  const liteVer = JSON.parse(readText('band/lite-version.json'));
  const vivoManifest = JSON.parse(readText('vivo/watch/src/manifest.json'));
  const wearCode = Math.max(
    watch.versionCode,
    Number(bandManifest.versionCode),
    Number(liteVer.versionCode),
  );
  const brandPackDir = path.join(repoRoot, 'brand-packs');
  const existingBrandPackFiles = fs.existsSync(brandPackDir)
    ? fs.readdirSync(brandPackDir).filter((name) => name.endsWith('.json'))
    : [];

  return {
    currentVersions: {
      phone,
      wear: {
        versionCode: wearCode,
        versionName: String(bandManifest.versionName),
      },
      vivo: {
        versionCode: Number(vivoManifest.versionCode),
        versionName: String(vivoManifest.versionName),
      },
    },
    existingBrandPackFiles,
  };
}

async function runCliPlan(args) {
  const repoRoot = args.repoRoot ? path.resolve(args.repoRoot) : process.cwd();
  const { currentVersions, existingBrandPackFiles } = readRepoReleaseState(repoRoot);
  const existingTags = (process.env.EXISTING_TAGS ?? '')
    .split(/[\s,]+/)
    .map((t) => t.trim())
    .filter(Boolean);

  const dryRun = String(process.env.DRY_RUN ?? 'true').toLowerCase() === 'true';
  const plan = buildReleasePlan({
    version: process.env.INPUT_VERSION ?? '',
    channelsRaw: process.env.INPUT_CHANNELS ?? 'phone,wear',
    phoneVersionCode: process.env.INPUT_PHONE_CODE ?? '',
    wearVersionCode: process.env.INPUT_WEAR_CODE ?? '',
    vivoVersionCode: process.env.INPUT_VIVO_CODE ?? '',
    brandPacksRaw: process.env.INPUT_BRAND_PACKS ?? '',
    minPhoneVersionCode: process.env.INPUT_MIN_PHONE_CODE ?? '',
    dryRun,
    hasBrandpackKey: process.env.HAS_BRANDPACK_KEY === 'true',
    hasVivoCreds: process.env.HAS_VIVO_CREDS === 'true',
    hasReleaseTrainToken: process.env.HAS_RELEASE_TRAIN_TOKEN === 'true',
    existingBrandPackFiles,
    existingTags,
    currentVersions,
    mainCiOk: process.env.MAIN_CI_OK !== 'false',
  });

  for (const warning of plan.warnings) {
    console.log(`::warning::${warning}`);
  }

  if (process.env.GITHUB_OUTPUT) {
    const lines = Object.entries(plan.githubOutputs).map(([k, v]) => `${k}=${v}`);
    fs.appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join('\n')}\n`, 'utf8');
  }

  if (process.env.GITHUB_STEP_SUMMARY) {
    fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${plan.summaryMarkdown}\n`, 'utf8');
  } else {
    console.log(plan.summaryMarkdown);
  }

  if (plan.errors.length > 0) {
    for (const err of plan.errors) {
      console.error(`::error::${err}`);
    }
    process.exitCode = 1;
  }
}

async function runCliWaitPrChecks() {
  const repo = String(process.env.GITHUB_REPOSITORY ?? '').trim();
  const prNumber = String(process.env.PR_NUM ?? '').trim();
  const prUrl = String(process.env.PR_URL ?? '').trim();
  const branch = String(process.env.BRANCH ?? '').trim();
  const headSha = String(process.env.HEAD_SHA ?? '').trim();
  const tokenSource = String(process.env.TOKEN_SOURCE ?? 'GITHUB_TOKEN').trim() || 'GITHUB_TOKEN';
  const timeoutSec = Number(process.env.CHECKS_TIMEOUT_SEC ?? '1200');
  const pollSec = Number(process.env.CHECKS_POLL_INTERVAL_SEC ?? '20');
  const requiredRaw = String(process.env.REQUIRED_CHECKS ?? 'build').trim();
  const requiredContexts = requiredRaw
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  const apiEnv = { ...process.env };
  const dispatchEnv = {
    ...process.env,
    GH_TOKEN: process.env.ACTIONS_DISPATCH_TOKEN || process.env.GH_TOKEN || '',
  };

  const ghJson = (ghArgs, envOverride = apiEnv) => {
    try {
      const stdout = execFileSync('gh', ghArgs, {
        env: envOverride,
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      return stdout.trim() ? JSON.parse(stdout) : {};
    } catch (err) {
      const stderr = redactTokens(err?.stderr ? String(err.stderr) : err?.message || 'gh command failed');
      throw new Error(`gh ${ghArgs[0]} 调用失败：${stderr.trim()}`);
    }
  };

  const io = {
    listWorkflowRuns: async (workflowFile, targetBranch) => {
      const endpoint = `repos/${repo}/actions/workflows/${encodeURIComponent(workflowFile)}/runs`
        + `?branch=${encodeURIComponent(targetBranch)}&per_page=15`;
      const data = ghJson(['api', endpoint]);
      return Array.isArray(data?.workflow_runs) ? data.workflow_runs : [];
    },
    listCheckRuns: async (sha) => {
      const endpoint = `repos/${repo}/commits/${encodeURIComponent(sha)}/check-runs?per_page=100`;
      const data = ghJson(['api', endpoint]);
      return Array.isArray(data?.check_runs) ? data.check_runs : [];
    },
    getWorkflowRun: async (runId) => {
      const endpoint = `repos/${repo}/actions/runs/${encodeURIComponent(String(runId))}`;
      return ghJson(['api', endpoint]);
    },
    approveWorkflowRun: async (runId) => {
      const endpoint = `repos/${repo}/actions/runs/${encodeURIComponent(String(runId))}/approve`;
      execFileSync('gh', ['api', '-X', 'POST', endpoint], {
        env: apiEnv,
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'pipe'],
      });
    },
    dispatchWorkflow: async (workflowFile, targetBranch) => {
      try {
        execFileSync(
          'gh',
          ['workflow', 'run', workflowFile, '--repo', repo, '--ref', targetBranch],
          {
            env: dispatchEnv,
            encoding: 'utf8',
            stdio: ['ignore', 'pipe', 'pipe'],
          },
        );
      } catch (err) {
        const stderr = redactTokens(err?.stderr ? String(err.stderr) : err?.message || 'workflow dispatch failed');
        throw new Error(`触发 ${workflowFile} (--ref ${targetBranch}) 失败：${stderr.trim()}`);
      }
    },
    writeSummary: (markdown) => {
      if (process.env.GITHUB_STEP_SUMMARY) {
        fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${redactTokens(markdown)}\n`, 'utf8');
      }
    },
  };

  await orchestrateReleasePrChecks({
    repo,
    prNumber,
    prUrl,
    branch,
    headSha,
    tokenSource,
    requiredContexts: requiredContexts.length > 0 ? requiredContexts : DEFAULT_REQUIRED_PR_CHECKS,
    timeoutMs: (Number.isFinite(timeoutSec) && timeoutSec > 0 ? timeoutSec : 1200) * 1000,
    pollIntervalMs: (Number.isFinite(pollSec) && pollSec > 0 ? pollSec : 20) * 1000,
    io,
  });
}

async function runCliVerifyManifests() {
  const ua = 'pocket-car-control-release-train/1.0';
  const targetVersion = String(process.env.TARGET_VERSION ?? '').trim();
  const runVivo = process.env.RUN_VIVO === 'true';
  const errors = [];
  const summaryLines = [
    '## 线上同步与隔离核验结果',
    '',
    '| 端点 | HTTP | JSON 校验 | 隔离/版本备注 |',
    '| :--- | :--- | :--- | :--- |',
  ];

  for (const check of DEFAULT_LIVE_CHECKS) {
    let status = 'FAIL';
    let raw = '';
    try {
      const resp = await fetch(check.url, { headers: { 'User-Agent': ua } });
      status = String(resp.status);
      raw = await resp.text();
    } catch (exc) {
      errors.push(`${check.name} (${check.url}) 请求失败：${exc.message}`);
      summaryLines.push(`| ${check.name} | FAIL | - | ${exc.message} |`);
      continue;
    }

    const result = verifyManifestIsolationAndFreshness({
      name: check.name,
      rawText: raw,
      forbidLeak: check.forbidLeak,
      targetVersion,
      runVivo,
    });
    if (!result.ok) {
      errors.push(...result.errors);
    }
    const jsonStatus = result.parsed === null ? 'FAIL' : 'OK';
    summaryLines.push(`| ${check.name} | ${status} | ${jsonStatus} | ${result.note} |`);
  }

  if (process.env.GITHUB_STEP_SUMMARY) {
    fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${summaryLines.join('\n')}\n`, 'utf8');
  } else {
    console.log(summaryLines.join('\n'));
  }

  if (errors.length > 0) {
    for (const err of errors) {
      console.error(`::error::${err}`);
    }
    process.exitCode = 1;
  } else {
    console.log('All live verification checks passed.');
  }
}

const isMainModule = process.argv[1]
  && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;

if (isMainModule) {
  const command = process.argv[2] ?? 'plan';
  const args = {};
  for (let i = 3; i < process.argv.length; i += 1) {
    if (process.argv[i] === '--repo-root' && process.argv[i + 1]) {
      args.repoRoot = process.argv[i + 1];
      i += 1;
    }
  }
  let runner = runCliPlan;
  if (command === 'verify-manifests') {
    runner = runCliVerifyManifests;
  } else if (command === 'wait-pr-checks') {
    runner = runCliWaitPrChecks;
  }
  runner(args).catch((err) => {
    console.error(`::error::${redactTokens(err.message)}`);
    process.exit(1);
  });
}
