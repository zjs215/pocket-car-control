import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  TAG_PATTERNS,
  parseSemver,
  compareSemver,
  validateChecksumLine,
} from './release-plan.mjs';
import {
  applyVersionBump,
  readChannelVersionFromDir,
  validateConfirmToken,
} from './quick-release.mjs';

export const PREVIEW_MODES = Object.freeze(['publish-preview', 'promote-preview', 'withdraw-preview']);
export const PREVIEW_CHANNELS = Object.freeze(['phone', 'wear', 'installer']);

export const CHANNEL_REQUIRED_ASSETS = Object.freeze({
  phone: Object.freeze(['pocket-car-control.apk']),
  wear: Object.freeze([
    'wrist-car-control-watch.apk',
    'wrist-car-control.rpk',
    'wrist-car-control-lite.rpk',
  ]),
  installer: Object.freeze(['wrist-car-control-installer.apk']),
});

const META_COMMENT_RE = /<!--\s*pcc-preview-meta:\s*(\{[\s\S]*?\})\s*-->/;
const POSITIVE_INT_RE = /^[1-9]\d{0,4}$/;

export function parsePreviewMode(raw) {
  const mode = String(raw ?? '').trim().toLowerCase();
  if (!PREVIEW_MODES.includes(mode)) {
    throw new Error(`无效预览操作 mode '${mode}'：仅支持 ${PREVIEW_MODES.join(', ')}。`);
  }
  return mode;
}

export function parsePreviewChannels(raw, { allowAll = false } = {}) {
  const trimmed = String(raw ?? '').trim().toLowerCase();
  if (allowAll && trimmed === 'all') {
    return [...PREVIEW_CHANNELS];
  }
  const tokens = trimmed
    .split(/[,，\s]+/)
    .map((item) => item.trim())
    .filter(Boolean);
  if (tokens.length === 0) {
    throw new Error(`channels 不能为空；可选值：${PREVIEW_CHANNELS.join(', ')}${allowAll ? ' 或 all' : ''}。`);
  }
  const allowed = new Set(PREVIEW_CHANNELS);
  const invalid = tokens.filter((item) => !allowed.has(item));
  if (invalid.length > 0) {
    throw new Error(`检测到不支持预览通道 [${invalid.join(', ')}]；仅支持：${PREVIEW_CHANNELS.join(', ')}。`);
  }
  const selected = new Set(tokens);
  return PREVIEW_CHANNELS.filter((ch) => selected.has(ch));
}

export function parsePreviewTag(rawTag) {
  const text = String(rawTag ?? '').trim();
  const match = text.match(TAG_PATTERNS.preview);
  if (!match) {
    throw new Error(`非法预览版标签 '${text}'：必须符合 <phone|wear|installer>-v<X.Y.Z>-rc.<N> 格式。`);
  }
  const channel = match[1];
  const version = match[2];
  const rcNumber = Number(match[3]);
  return {
    tag: text,
    channel,
    version,
    rcNumber,
    badge: `RC${rcNumber}`,
    stableTag: `${channel}-v${version}`,
  };
}

export function encodePreviewMetadataComment(meta) {
  const clean = {
    schema: 1,
    channel: String(meta.channel ?? ''),
    target_version: parseSemver(meta.targetVersion ?? meta.target_version),
    version_code: Number(meta.versionCode ?? meta.version_code ?? 0),
    preview_seq: Number(meta.previewSeq ?? meta.preview_seq ?? 1),
    preview_badge: String(meta.previewBadge ?? meta.preview_badge ?? `RC${meta.previewSeq ?? meta.preview_seq ?? 1}`),
    min_installer_code: Number(meta.minInstallerCode ?? meta.min_installer_code ?? 102),
    known_risks: String(meta.knownRisks ?? meta.known_risks ?? '').trim(),
    withdrawn: Boolean(meta.withdrawn),
    withdraw_reason: String(meta.withdrawReason ?? meta.withdraw_reason ?? '').trim(),
  };
  return `<!-- pcc-preview-meta: ${JSON.stringify(clean)} -->`;
}

export function composePreviewReleaseBody(notes, meta) {
  const comment = encodePreviewMetadataComment(meta);
  const cleanNotes = stripPreviewMetadataComment(notes);
  return cleanNotes ? `${cleanNotes}\n\n${comment}\n` : `${comment}\n`;
}

export function stripPreviewMetadataComment(body) {
  return String(body ?? '').replace(META_COMMENT_RE, '').trim();
}

export function extractPreviewMetadata(releaseObj) {
  const tagInfo = parsePreviewTag(releaseObj?.tag_name ?? '');
  const rawBody = String(releaseObj?.body ?? '');
  const match = rawBody.match(META_COMMENT_RE);
  let parsed = {};
  if (match) {
    try {
      parsed = JSON.parse(match[1]);
    } catch {
      parsed = {};
    }
  }
  const titleMatch = String(releaseObj?.name ?? '').match(/构建号\s*#?(\d+)/);
  const codeFromTitle = titleMatch ? Number(titleMatch[1]) : 0;
  const versionCode = Number.isInteger(Number(parsed.version_code)) && Number(parsed.version_code) > 0
    ? Number(parsed.version_code)
    : codeFromTitle;
  const previewSeq = Number.isInteger(Number(parsed.preview_seq)) && Number(parsed.preview_seq) > 0
    ? Number(parsed.preview_seq)
    : tagInfo.rcNumber;
  const previewBadge = typeof parsed.preview_badge === 'string' && /^RC[1-9]\d{0,3}$/i.test(parsed.preview_badge.trim())
    ? parsed.preview_badge.trim().toUpperCase()
    : `RC${previewSeq}`;
  const minInstallerCode = Number.isInteger(Number(parsed.min_installer_code)) && Number(parsed.min_installer_code) > 0
    ? Number(parsed.min_installer_code)
    : 102;
  const knownRisks = typeof parsed.known_risks === 'string' ? parsed.known_risks.trim() : '';
  const withdrawn = Boolean(parsed.withdrawn);
  const withdrawReason = typeof parsed.withdraw_reason === 'string' ? parsed.withdraw_reason.trim() : '';

  return {
    ...tagInfo,
    versionCode,
    previewSeq,
    previewBadge,
    minInstallerCode,
    knownRisks,
    withdrawn,
    withdrawReason,
    cleanBody: stripPreviewMetadataComment(rawBody),
  };
}

/**
 * Inspect existing GitHub Releases to find highest stable SemVer/code and highest RC seq/code per channel.
 */
export function summarizeReleaseHistory(allReleases = []) {
  const summary = {};
  for (const ch of PREVIEW_CHANNELS) {
    summary[ch] = {
      latestStableVersion: null,
      latestStableCode: 0,
      maxPreviewCode: 0,
      rcByVersion: {},
      existingTags: new Set(),
    };
  }

  for (const rel of allReleases) {
    if (!rel || rel.draft) continue;
    const tag = String(rel.tag_name ?? '').trim();
    for (const ch of PREVIEW_CHANNELS) {
      const stableRe = ch === 'installer'
        ? /^installer-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/
        : new RegExp(`^(?:${ch}-)?v(\\d{1,6}\\.\\d{1,6}\\.\\d{1,6})$`);
      const stableMatch = !rel.prerelease ? tag.match(stableRe) : null;
      if (stableMatch) {
        const ver = stableMatch[1];
        summary[ch].existingTags.add(tag);
        if (!summary[ch].latestStableVersion || compareSemver(ver, summary[ch].latestStableVersion) > 0) {
          summary[ch].latestStableVersion = ver;
        }
        const titleCode = String(rel.name ?? '').match(/构建号\s*#?(\d+)/);
        if (titleCode) {
          summary[ch].latestStableCode = Math.max(summary[ch].latestStableCode, Number(titleCode[1]));
        }
      }
    }

    if (TAG_PATTERNS.preview.test(tag)) {
      const meta = extractPreviewMetadata(rel);
      const bucket = summary[meta.channel];
      bucket.existingTags.add(tag);
      bucket.maxPreviewCode = Math.max(bucket.maxPreviewCode, meta.versionCode);
      const prevMaxRc = bucket.rcByVersion[meta.version] ?? 0;
      bucket.rcByVersion[meta.version] = Math.max(prevMaxRc, meta.rcNumber);
    }
  }
  return summary;
}

/**
 * Select active, non-withdrawn, unpromoted preview releases (at most 1 highest RC per channel).
 */
export function selectActivePreviewReleases({
  allReleases = [],
  withdrawChannels = [],
  globalPreviewActive = true,
}) {
  if (!globalPreviewActive) {
    return { active: false, phone: null, wear: null, installer: null, tags: [] };
  }
  const history = summarizeReleaseHistory(allReleases);
  const withdrawnSet = new Set(withdrawChannels.map((c) => String(c).toLowerCase()));
  const best = { phone: null, wear: null, installer: null };

  for (const rel of allReleases) {
    if (!rel || rel.draft || !rel.prerelease) continue;
    const tag = String(rel.tag_name ?? '').trim();
    if (!TAG_PATTERNS.preview.test(tag)) continue;

    const meta = extractPreviewMetadata(rel);
    if (meta.withdrawn || withdrawnSet.has('all') || withdrawnSet.has(meta.channel)) {
      continue;
    }

    // Check required channel assets exist on the GitHub Release
    const assetNames = new Set((rel.assets ?? []).map((a) => String(a?.name ?? '')));
    if (!assetNames.has('SHA256SUMS.txt')) continue;
    const required = CHANNEL_REQUIRED_ASSETS[meta.channel];
    if (!required.every((reqName) => assetNames.has(reqName))) continue;

    // Auto-retire RCs whose target SemVer has already been matched or superseded by a stable release
    const latestStable = history[meta.channel].latestStableVersion;
    const latestStableCode = history[meta.channel].latestStableCode;
    if (latestStable) {
      const cmp = compareSemver(meta.version, latestStable);
      if (cmp < 0) continue;
      if (cmp === 0) {
        const strictlyNewerSameVerCode = meta.versionCode > 0 && latestStableCode > 0
          && meta.versionCode > latestStableCode;
        if (!strictlyNewerSameVerCode) continue;
      }
    }

    const current = best[meta.channel];
    if (!current || isNewerPreviewMeta(meta, current.meta)) {
      best[meta.channel] = { release: rel, meta };
    }
  }

  const tags = PREVIEW_CHANNELS
    .map((ch) => best[ch]?.meta.tag ?? null)
    .filter(Boolean);

  return {
    active: tags.length > 0,
    phone: best.phone,
    wear: best.wear,
    installer: best.installer,
    tags,
  };
}

function isNewerPreviewMeta(a, b) {
  const cmp = compareSemver(a.version, b.version);
  if (cmp !== 0) return cmp > 0;
  if (a.versionCode > 0 && b.versionCode > 0 && a.versionCode !== b.versionCode) {
    return a.versionCode > b.versionCode;
  }
  return a.previewSeq > b.previewSeq;
}

/**
 * Plan `publish-preview`: pre-occupies pure X.Y.Z target versionName with strictly monotonic versionCode.
 */
export function planPublishPreview({
  targetVersion,
  rcNumberRaw = '',
  channelsRaw = 'phone,wear',
  minInstallerCodeRaw = '102',
  knownRisks = '',
  dryRun = true,
  confirmRelease = '',
  repoVersions,
  allReleases = [],
  mainCiOk = true,
}) {
  const version = parseSemver(targetVersion);
  const channels = parsePreviewChannels(channelsRaw);
  const minInstText = String(minInstallerCodeRaw ?? '102').trim() || '102';
  if (!POSITIVE_INT_RE.test(minInstText)) {
    throw new Error(`min_installer_code 必须为正整数，当前为 '${minInstText}'。`);
  }
  const minInstallerCode = Number(minInstText);

  let explicitRc = null;
  const rcText = String(rcNumberRaw ?? '').trim();
  if (rcText) {
    if (!POSITIVE_INT_RE.test(rcText)) {
      throw new Error(`rc_number 必须为正整数（或留空自动 +1），当前为 '${rcText}'。`);
    }
    explicitRc = Number(rcText);
  }

  const history = summarizeReleaseHistory(allReleases);
  const warnings = [];
  const errors = [];
  const items = [];

  if (!mainCiOk) {
    const msg = '最新 main 分支 CI (build.yml) 未处于全绿状态。';
    if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
    else errors.push(`${msg} 拒绝基于未通过 CI 的主干签发预览版。`);
  }

  for (const ch of channels) {
    const repoState = repoVersions?.[ch];
    if (!repoState || !Number.isInteger(repoState.versionCode)) {
      throw new Error(`缺少 ${ch} 仓库当前版本信息。`);
    }
    const hist = history[ch];
    if (hist.latestStableVersion && compareSemver(version, hist.latestStableVersion) < 0) {
      throw new Error(
        `${ch} 预览目标版本 '${version}' 低于线上最新稳定版 '${hist.latestStableVersion}'，会导致覆盖安装降级冲突。`,
      );
    }

    const nextRc = explicitRc ?? ((hist.rcByVersion[version] ?? 0) + 1);
    const tag = `${ch}-v${version}-rc.${nextRc}`;
    if (hist.existingTags.has(tag)) {
      const msg = `预览版标签 ${tag} 已存在。`;
      if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
      else errors.push(msg);
    }

    const floorCode = Math.max(repoState.versionCode, hist.latestStableCode, hist.maxPreviewCode);
    const nextCode = floorCode + 1;
    items.push({
      channel: ch,
      version,
      versionCode: nextCode,
      floorCode,
      rcNumber: nextRc,
      badge: `RC${nextRc}`,
      tag,
      minInstallerCode,
      knownRisks: String(knownRisks ?? '').trim(),
    });
  }

  validateConfirmToken({
    dryRun: Boolean(dryRun),
    confirmRelease,
    targetTag: items.length === 1 ? items[0].tag : 'CONFIRM',
  });

  const rows = items.map((it) => (
    `| ${it.channel} | \`${it.version}\` (纯三段) | \`#${it.versionCode}\` (基线 \`#${it.floorCode}\` + 1) | \`${it.tag}\` | \`--prerelease --latest=false\` -> \`preview.json\` |`
  ));

  const summaryMarkdown = [
    '## Preview Channel · 签发预览版计划 (`publish-preview`)',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（安全演练，不构建/不发版）' : 'LIVE（正式签发预览版 RC）'}\``,
    `- **目标版本号（包内纯三段）**：\`${version}\``,
    `- **覆盖通道**：\`${channels.join(', ')}\``,
    `- **最低安装助手构建号**：\`${minInstallerCode}\``,
    `- **本期测试重点**：${knownRisks ? `\`${String(knownRisks).trim()}\`` : '（未单独配置）'}`,
    `- **稳定版零污染保证**：仅更新 \`updates/preview.json\` / \`installer/preview.json\`，不改动 \`latest.json\` 与 \`otrong.com/api/releases\``,
    '',
    '| 通道 | 包内 versionName | 目标 versionCode | GitHub Release Tag | 隔离策略 |',
    '| :--- | :--- | :--- | :--- | :--- |',
    ...rows,
  ].join('\n');

  return {
    mode: 'publish-preview',
    dryRun: Boolean(dryRun),
    version,
    channels,
    minInstallerCode,
    knownRisks: String(knownRisks ?? '').trim(),
    items,
    warnings,
    errors,
    summaryMarkdown,
  };
}

/**
 * Plan `promote-preview`: zero-recompile byte-for-byte promotion from verified *-rc.N to stable.
 */
export function planPromotePreview({
  rcTagsRaw,
  dryRun = true,
  confirmRelease = '',
  allReleases = [],
}) {
  const rawTokens = String(rcTagsRaw ?? '')
    .split(/[,，\s]+/)
    .map((t) => t.trim())
    .filter(Boolean);
  if (rawTokens.length === 0) {
    throw new Error('promote-preview 必须指定至少一个已发布的 rc_tags（如 phone-v1.1.2-rc.2）。');
  }

  const releaseByTag = new Map();
  for (const rel of allReleases) {
    if (rel && rel.tag_name) {
      releaseByTag.set(String(rel.tag_name).trim(), rel);
    }
  }

  const seenChannels = new Set();
  const warnings = [];
  const errors = [];
  const items = [];

  for (const token of rawTokens) {
    const parsed = parsePreviewTag(token);
    if (seenChannels.has(parsed.channel)) {
      throw new Error(`promote-preview 中通道 '${parsed.channel}' 重复出现，请每个通道仅指定一个最终通过验证的 RC 标签。`);
    }
    seenChannels.add(parsed.channel);

    const rcRel = releaseByTag.get(parsed.tag);
    if (!rcRel || rcRel.draft) {
      const msg = `未找到已发布的预览版 Release '${parsed.tag}'。`;
      if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
      else errors.push(msg);
    } else {
      if (!rcRel.prerelease) {
        errors.push(`标签 '${parsed.tag}' 并非 prerelease 状态，无法作为 RC 源转正。`);
      }
      const meta = extractPreviewMetadata(rcRel);
      if (meta.withdrawn) {
        const msg = `预览版 '${parsed.tag}' 已被标记撤回（withdrawn），禁止直接转正！`;
        errors.push(msg);
      }
      const assetNames = new Set((rcRel.assets ?? []).map((a) => String(a?.name ?? '')));
      for (const reqAsset of [...CHANNEL_REQUIRED_ASSETS[parsed.channel], 'SHA256SUMS.txt']) {
        if (!assetNames.has(reqAsset)) {
          errors.push(`预览版 '${parsed.tag}' 缺少必需产物 '${reqAsset}'。`);
        }
      }
      items.push({
        ...parsed,
        versionCode: meta.versionCode,
        cleanBody: meta.cleanBody,
      });
      if (releaseByTag.has(parsed.stableTag)) {
        const msg = `正式版标签 '${parsed.stableTag}' 已存在，禁止覆盖已发布的正式版标签。`;
        if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
        else errors.push(msg);
      }
      continue;
    }

    items.push({
      ...parsed,
      versionCode: 0,
      cleanBody: '',
    });
  }

  validateConfirmToken({
    dryRun: Boolean(dryRun),
    confirmRelease,
    targetTag: items.length === 1 ? items[0].stableTag : 'CONFIRM',
  });

  const rows = items.map((it) => (
    `| ${it.channel} | \`${it.tag}\` | \`${it.stableTag}\` | \`#${it.versionCode || '?'}\` | **100% 字节级原包复用（零重编 + SHA-256 强核验）** |`
  ));

  const summaryMarkdown = [
    '## Preview Channel · 一键原包转正计划 (`promote-preview`)',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（安全演练）' : 'LIVE（正式原包转正开放全量）'}\``,
    `- **转正条目数**：\`${items.length}\``,
    '',
    '| 通道 | 源预览标签 (RC) | 目标正式版标签 | 构建号 | 转正机制 |',
    '| :--- | :--- | :--- | :--- | :--- |',
    ...rows,
  ].join('\n');

  return {
    mode: 'promote-preview',
    dryRun: Boolean(dryRun),
    items,
    warnings,
    errors,
    summaryMarkdown,
  };
}

/**
 * Verify downloaded RC directory checksums byte-for-byte before promoting to stable.
 */
export function verifyDownloadedReleaseAssets(dirPath, channel) {
  if (!PREVIEW_CHANNELS.includes(channel)) {
    throw new Error(`未知通道：${channel}`);
  }
  const sumFile = path.join(dirPath, 'SHA256SUMS.txt');
  if (!fs.existsSync(sumFile)) {
    throw new Error(`缺少 SHA256SUMS.txt：${sumFile}`);
  }
  const lines = fs.readFileSync(sumFile, 'utf8')
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);
  if (lines.length === 0) {
    throw new Error('SHA256SUMS.txt 为空。');
  }

  const verifiedFiles = new Map();
  for (const line of lines) {
    const entry = validateChecksumLine(line, sumFile);
    const filePath = path.join(dirPath, entry.name);
    if (!fs.existsSync(filePath)) {
      throw new Error(`SHA256SUMS.txt 列出的产物缺失：${entry.name}`);
    }
    const bytes = fs.readFileSync(filePath);
    const actual = crypto.createHash('sha256').update(bytes).digest('hex').toLowerCase();
    if (actual !== entry.digest) {
      throw new Error(`产物 ${entry.name} SHA-256 校验失败：期望 ${entry.digest}，实际 ${actual}`);
    }
    verifiedFiles.set(entry.name, actual);
  }

  for (const required of CHANNEL_REQUIRED_ASSETS[channel]) {
    if (!verifiedFiles.has(required)) {
      throw new Error(`通道 ${channel} 转正产物缺少必需文件：${required}`);
    }
  }
  return Object.fromEntries(verifiedFiles);
}

/**
 * Plan `withdraw-preview`: 10-second circuit breaker deactivating preview.json / marking active RCs withdrawn.
 */
export function planWithdrawPreview({
  channelsRaw = 'all',
  reason = '',
  dryRun = true,
  confirmRelease = '',
  allReleases = [],
}) {
  const isAll = String(channelsRaw ?? '').trim().toLowerCase() === 'all';
  const channels = parsePreviewChannels(channelsRaw, { allowAll: true });
  validateConfirmToken({
    dryRun: Boolean(dryRun),
    confirmRelease,
    targetTag: 'CONFIRM',
  });

  const activeBefore = selectActivePreviewReleases({
    allReleases,
    withdrawChannels: [],
    globalPreviewActive: true,
  });
  const targetedTags = channels
    .map((ch) => activeBefore[ch]?.meta.tag ?? null)
    .filter(Boolean);

  const summaryMarkdown = [
    '## Preview Channel · 紧急熔断下架计划 (`withdraw-preview`)',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（安全演练）' : 'LIVE（立即撤回预览版清单）'}\``,
    `- **撤回范围**：\`${isAll ? 'all (全局置 active=false)' : channels.join(', ')}\``,
    `- **撤回原因**：${reason ? `\`${String(reason).trim()}\`` : '（未填写）'}`,
    `- **命中活跃预览标签**：\`${targetedTags.length > 0 ? targetedTags.join(', ') : '当前无活跃预览标签（仍将刷新 preview.json 确保关闭）'}\``,
  ].join('\n');

  return {
    mode: 'withdraw-preview',
    dryRun: Boolean(dryRun),
    withdrawAll: isAll,
    channels,
    reason: String(reason ?? '').trim(),
    targetedTags,
    warnings: [],
    errors: [],
    summaryMarkdown,
  };
}

function readRepoPreviewVersions(repoRoot) {
  return {
    phone: readChannelVersionFromDir(repoRoot, 'phone'),
    wear: readChannelVersionFromDir(repoRoot, 'wear'),
    installer: readChannelVersionFromDir(repoRoot, 'installer'),
  };
}

async function runCli() {
  const cmd = process.argv[2] ?? 'plan';
  if (cmd === 'apply-bump') {
    const channel = process.argv[3];
    const version = process.argv[4];
    const code = Number(process.argv[5]);
    const repoRoot = process.argv[6] ? path.resolve(process.argv[6]) : process.cwd();
    const touched = applyVersionBump(repoRoot, channel, version, code);
    console.log(JSON.stringify({ channel, version, versionCode: code, touched }));
    return;
  }

  if (cmd === 'verify-promote-dir') {
    const dirPath = path.resolve(process.argv[3]);
    const channel = process.argv[4];
    const hashes = verifyDownloadedReleaseAssets(dirPath, channel);
    console.log(JSON.stringify({ ok: true, channel, hashes }));
    return;
  }

  if (cmd === 'select-active') {
    const releasesFile = path.resolve(process.argv[3]);
    const allReleases = JSON.parse(fs.readFileSync(releasesFile, 'utf8'));
    const globalActive = process.env.PREVIEW_ACTIVE !== 'false';
    const withdrawChannels = String(process.env.WITHDRAW_CHANNELS ?? '')
      .split(/[,，\s]+/)
      .map((s) => s.trim())
      .filter(Boolean);
    const active = selectActivePreviewReleases({
      allReleases,
      withdrawChannels,
      globalPreviewActive: globalActive,
    });
    const out = {
      active: active.active,
      phoneTag: active.phone?.meta.tag ?? '',
      wearTag: active.wear?.meta.tag ?? '',
      installerTag: active.installer?.meta.tag ?? '',
      metaByTag: {},
    };
    for (const ch of PREVIEW_CHANNELS) {
      if (active[ch]) {
        out.metaByTag[active[ch].meta.tag] = active[ch].meta;
      }
    }
    console.log(JSON.stringify(out));
    return;
  }

  // Default: `plan`
  const repoRoot = process.env.REPO_ROOT ? path.resolve(process.env.REPO_ROOT) : process.cwd();
  const mode = parsePreviewMode(process.env.INPUT_MODE ?? 'publish-preview');
  const dryRun = String(process.env.DRY_RUN ?? 'true').toLowerCase() !== 'false';
  const confirmRelease = process.env.INPUT_CONFIRM ?? '';
  const allReleases = process.env.RELEASES_JSON_PATH && fs.existsSync(process.env.RELEASES_JSON_PATH)
    ? JSON.parse(fs.readFileSync(process.env.RELEASES_JSON_PATH, 'utf8'))
    : [];

  let plan;
  if (mode === 'publish-preview') {
    plan = planPublishPreview({
      targetVersion: process.env.INPUT_TARGET_VERSION ?? '',
      rcNumberRaw: process.env.INPUT_RC_NUMBER ?? '',
      channelsRaw: process.env.INPUT_CHANNELS ?? 'phone,wear',
      minInstallerCodeRaw: process.env.INPUT_MIN_INSTALLER_CODE ?? '102',
      knownRisks: process.env.INPUT_KNOWN_RISKS ?? '',
      dryRun,
      confirmRelease,
      repoVersions: readRepoPreviewVersions(repoRoot),
      allReleases,
      mainCiOk: process.env.MAIN_CI_OK !== 'false',
    });
  } else if (mode === 'promote-preview') {
    plan = planPromotePreview({
      rcTagsRaw: process.env.INPUT_RC_TAGS ?? '',
      dryRun,
      confirmRelease,
      allReleases,
    });
  } else {
    plan = planWithdrawPreview({
      channelsRaw: process.env.INPUT_CHANNELS ?? 'all',
      reason: process.env.INPUT_NOTES ?? '',
      dryRun,
      confirmRelease,
      allReleases,
    });
  }

  for (const w of plan.warnings) console.log(`::warning::${w}`);
  if (process.env.GITHUB_STEP_SUMMARY) {
    fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${plan.summaryMarkdown}\n`, 'utf8');
  } else {
    console.log(plan.summaryMarkdown);
  }
  if (process.env.GITHUB_OUTPUT) {
    fs.appendFileSync(
      process.env.GITHUB_OUTPUT,
      `plan_json=${JSON.stringify(plan)}\nmode=${plan.mode}\ndry_run=${String(plan.dryRun)}\n`,
      'utf8',
    );
  }
  if (plan.errors.length > 0) {
    for (const e of plan.errors) console.error(`::error::${e}`);
    process.exitCode = 1;
  }
}

const isMainModule = process.argv[1]
  && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;

if (isMainModule) {
  runCli().catch((err) => {
    console.error(`::error::${err.message}`);
    process.exit(1);
  });
}
