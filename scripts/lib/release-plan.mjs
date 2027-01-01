import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const ALLOWED_CHANNELS = Object.freeze(['phone', 'wear', 'vivo', 'installer', 'zepp']);
export const WEARABLE_CHANNELS = Object.freeze(['wear', 'vivo', 'zepp']);
export const PRERELEASE_ISOLATED_CHANNELS = Object.freeze(['vivo', 'zepp']);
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

const FORMAL_CHANNEL_TAG_PATTERNS = Object.freeze({
  phone: /^phone-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  wear: /^wear-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  vivo: /^vivo-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  installer: /^installer-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
  zepp: /^zepp-v(\d{1,6}\.\d{1,6}\.\d{1,6})$/,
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
  Object.freeze({ name: 'zepp latest.json', url: 'https://car.otrong.com/zepp/latest.json', forbidLeak: false }),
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
 * Increment the patch segment of a strict X.Y.Z SemVer string by 1.
 */
export function bumpPatchSemver(raw) {
  const [major, minor, patch] = parseSemver(raw).split('.').map(Number);
  return `${major}.${minor}.${patch + 1}`;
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
    throw new Error(`channels 不能为空；可选值：${ALLOWED_CHANNELS.join(', ')}（或 auto）。`);
  }
  const allowed = new Set(ALLOWED_CHANNELS);
  const invalid = tokens.filter((item) => !allowed.has(item));
  if (invalid.length > 0) {
    throw new Error(`检测到未知通道 [${invalid.join(', ')}]；仅支持：${ALLOWED_CHANNELS.join(', ')}。`);
  }
  const selected = new Set(tokens);
  return ALLOWED_CHANNELS.filter((channel) => selected.has(channel));
}

/**
 * Parse an optional per-channel key/value override map (either a plain object
 * `{ phone: '1.2.0', zepp: '1.0.2' }` or string `'phone=1.2.0,zepp=1.0.2'`).
 */
export function parseChannelKeyValueMap(raw, mapLabel = 'channel_versions') {
  const result = {};
  if (raw === null || raw === undefined || raw === '') {
    return result;
  }
  const allowed = new Set(ALLOWED_CHANNELS);
  if (typeof raw === 'object' && !Array.isArray(raw)) {
    for (const [k, v] of Object.entries(raw)) {
      const ch = String(k ?? '').trim().toLowerCase();
      const val = String(v ?? '').trim();
      if (!val) continue;
      if (!allowed.has(ch)) {
        throw new Error(`${mapLabel} 包含未知通道 '${k}'；仅支持：${ALLOWED_CHANNELS.join(', ')}。`);
      }
      result[ch] = val;
    }
    return result;
  }

  const entries = String(raw)
    .split(/[,，;\s]+/)
    .map((item) => item.trim())
    .filter(Boolean);
  for (const entry of entries) {
    const match = entry.match(/^([A-Za-z0-9_-]+)\s*[=:]\s*(.+)$/);
    if (!match) {
      throw new Error(`${mapLabel} 条目格式无效 '${entry}'：应为 <channel>=<value>（如 phone=1.2.0）。`);
    }
    const ch = match[1].trim().toLowerCase();
    const val = match[2].trim();
    if (!allowed.has(ch)) {
      throw new Error(`${mapLabel} 包含未知通道 '${ch}'；仅支持：${ALLOWED_CHANNELS.join(', ')}。`);
    }
    if (!val) {
      throw new Error(`${mapLabel} 中通道 '${ch}' 的值不能为空。`);
    }
    result[ch] = val;
  }
  return result;
}

/**
 * Map a repository-relative file path to the subset of ALLOWED_CHANNELS affected by it.
 * - `android/app/` and non-doc `brand-packs/` affect `phone` only.
 * - `android/watch/` and `band/` affect `wear`.
 * - `vivo/` affects `vivo`.
 * - `android/installer/` affects `installer`.
 * - `zepp/` affects `zepp`.
 * - Shared Android source sets follow actual Gradle `srcDir` wiring:
 *   - `android/shared/src/main/` -> `phone`, `wear`
 *   - `android/shared/src/handheld/` -> `phone`, `installer`
 *   - `android/shared-wear/` -> `phone`, `installer`
 * - `protocol/` links dependent wearable channels:
 *   - `protocol/wear-garage-session-core.mjs` -> `vivo`, `zepp` (synced session core targets)
 *   - `protocol/**` (e.g. `protocol/band-message-v1-fixtures.json`) -> `wear`, `vivo`, `zepp`
 */
export function channelsAffectedByFile(filePath) {
  const normalized = String(filePath ?? '')
    .trim()
    .replace(/\\/g, '/')
    .replace(/^\/+|^\.\//, '');
  if (!normalized || normalized === 'CHANGELOG.md' || normalized === 'README.md') {
    return [];
  }

  const affected = new Set();

  if (normalized.startsWith('android/app/')) {
    affected.add('phone');
  }
  if (normalized.startsWith('brand-packs/') && !normalized.toLowerCase().endsWith('.md')) {
    affected.add('phone');
  }
  if (normalized.startsWith('android/shared/src/main/')) {
    affected.add('phone');
    affected.add('wear');
  }
  if (normalized.startsWith('android/shared/src/handheld/') || normalized.startsWith('android/shared-wear/')) {
    affected.add('phone');
    affected.add('installer');
  }
  if (normalized.startsWith('android/watch/') || normalized.startsWith('band/')) {
    affected.add('wear');
  }
  if (normalized.startsWith('vivo/')) {
    affected.add('vivo');
  }
  if (normalized.startsWith('android/installer/')) {
    affected.add('installer');
  }
  if (normalized.startsWith('zepp/')) {
    affected.add('zepp');
  }
  if (normalized.startsWith('protocol/')) {
    if (normalized === 'protocol/wear-garage-session-core.mjs') {
      affected.add('vivo');
      affected.add('zepp');
    } else {
      for (const wearCh of WEARABLE_CHANNELS) {
        affected.add(wearCh);
      }
    }
  }

  return ALLOWED_CHANNELS.filter((ch) => affected.has(ch));
}

/**
 * Infer changed release channels from either:
 * - `changedFilesByChannel`: `{ [channel]: string[] }` collected from each channel's `<lastTag>..HEAD` git diff, or
 * - `changedFiles`: flat `string[]` diff list evaluated across all channels.
 *
 * Returns `{ channels, matchedFilesByChannel }` with `channels` strictly ordered as ALLOWED_CHANNELS.
 */
export function inferChangedChannels({ changedFilesByChannel = null, changedFiles = null } = {}) {
  const matchedFilesByChannel = Object.fromEntries(ALLOWED_CHANNELS.map((ch) => [ch, []]));

  if (changedFilesByChannel && typeof changedFilesByChannel === 'object' && !Array.isArray(changedFilesByChannel)) {
    for (const ch of ALLOWED_CHANNELS) {
      const files = Array.isArray(changedFilesByChannel[ch]) ? changedFilesByChannel[ch] : [];
      const seen = new Set();
      for (const rawFile of files) {
        const clean = String(rawFile ?? '').trim();
        if (!clean || seen.has(clean)) continue;
        if (channelsAffectedByFile(clean).includes(ch)) {
          seen.add(clean);
          matchedFilesByChannel[ch].push(clean);
        }
      }
    }
  } else if (Array.isArray(changedFiles)) {
    const seenByCh = Object.fromEntries(ALLOWED_CHANNELS.map((ch) => [ch, new Set()]));
    for (const rawFile of changedFiles) {
      const clean = String(rawFile ?? '').trim();
      if (!clean) continue;
      for (const ch of channelsAffectedByFile(clean)) {
        if (!seenByCh[ch].has(clean)) {
          seenByCh[ch].add(clean);
          matchedFilesByChannel[ch].push(clean);
        }
      }
    }
  }

  const channels = ALLOWED_CHANNELS.filter((ch) => matchedFilesByChannel[ch].length > 0);
  return {
    channels,
    matchedFilesByChannel,
  };
}

/**
 * Find the highest SemVer formal/isolated release tag (`<channel>-vX.Y.Z`, excluding `-rc.N` previews)
 * for each channel in `ALLOWED_CHANNELS`, falling back to legacy companion `vX.Y.Z` for phone/wear/installer
 * only if no `<channel>-v*` tag exists.
 */
export function findLatestChannelTags(tagNames = []) {
  const tags = (Array.isArray(tagNames) ? tagNames : [])
    .map((t) => String(t ?? '').trim())
    .filter(Boolean);

  const companionMatches = tags
    .map((tag) => {
      const m = tag.match(TAG_PATTERNS.companion);
      return m ? { tag, version: m[1] } : null;
    })
    .filter(Boolean)
    .sort((a, b) => compareSemver(b.version, a.version));

  const lastTags = {};
  const lastTagVersions = {};

  for (const ch of ALLOWED_CHANNELS) {
    const pattern = FORMAL_CHANNEL_TAG_PATTERNS[ch];
    const matches = tags
      .map((tag) => {
        const m = tag.match(pattern);
        return m ? { tag, version: m[1] } : null;
      })
      .filter(Boolean)
      .sort((a, b) => compareSemver(b.version, a.version));

    if (matches.length > 0) {
      lastTags[ch] = matches[0].tag;
      lastTagVersions[ch] = matches[0].version;
    } else if ((ch === 'phone' || ch === 'wear' || ch === 'installer') && companionMatches.length > 0) {
      lastTags[ch] = companionMatches[0].tag;
      lastTagVersions[ch] = companionMatches[0].version;
    } else {
      lastTags[ch] = null;
      lastTagVersions[ch] = null;
    }
  }

  return { lastTags, lastTagVersions };
}

/**
 * Collect per-channel `git diff --name-only <lastTag>..HEAD` inside `repoRoot` and infer changed channels.
 */
export function collectRepoChannelChanges(repoRoot, { headRef = 'HEAD' } = {}) {
  const gitTagsOut = execFileSync('git', ['tag', '-l'], {
    cwd: repoRoot,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'ignore'],
  });
  const gitTags = gitTagsOut.split(/\r?\n/).map((line) => line.trim()).filter(Boolean);
  const { lastTags, lastTagVersions } = findLatestChannelTags(gitTags);

  const changedFilesByChannel = {};
  let cachedTrackedFiles = null;
  const listTrackedFiles = () => {
    if (cachedTrackedFiles === null) {
      const out = execFileSync('git', ['ls-files'], {
        cwd: repoRoot,
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'ignore'],
      });
      cachedTrackedFiles = out.split(/\r?\n/).map((line) => line.trim()).filter(Boolean);
    }
    return cachedTrackedFiles;
  };

  for (const ch of ALLOWED_CHANNELS) {
    const baseTag = lastTags[ch];
    if (!baseTag) {
      changedFilesByChannel[ch] = listTrackedFiles();
      continue;
    }
    const diffOut = execFileSync('git', ['diff', '--name-only', `${baseTag}..${headRef}`], {
      cwd: repoRoot,
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore'],
    });
    changedFilesByChannel[ch] = diffOut.split(/\r?\n/).map((line) => line.trim()).filter(Boolean);
  }

  const inferred = inferChangedChannels({ changedFilesByChannel });
  return {
    lastTags,
    lastTagVersions,
    changedFilesByChannel,
    inferredChannels: inferred.channels,
    matchedFilesByChannel: inferred.matchedFilesByChannel,
  };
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
 * Parse app.version.code and app.version.name from zepp/app.json.
 */
export function parseZeppVersion(text, pathLabel = 'zepp/app.json') {
  let parsed;
  try {
    parsed = JSON.parse(String(text ?? ''));
  } catch (err) {
    throw new Error(`无法解析 ${pathLabel} JSON：${err.message}`);
  }
  const code = Number(parsed?.app?.version?.code);
  const name = String(parsed?.app?.version?.name ?? '').trim();
  if (!Number.isInteger(code) || code <= 0 || !SEMVER_RE.test(name)) {
    throw new Error(`无法从 ${pathLabel} 解析 app.version.code / app.version.name。`);
  }
  return {
    versionCode: code,
    versionName: name,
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

const CHANNEL_EXECUTION_DESC = Object.freeze({
  phone: '`publish-release.yml` (APK v3.1 双签 + `.brandpack`)',
  wear: '`publish-release.yml` (Watch APK + Vela 标准/Lite RPK)',
  vivo: '`scripts/build-vivo-watch.sh` (标准版 + Lite 双 RPK，`--prerelease --latest=false` 隔离)',
  installer: '`android/installer` (`-PwearablePackageDir` 绑定最新 `wear-v*` 产物，`--latest=false`)',
  zepp: '`scripts/build-zepp-watch.mjs` (仅英文名 `.zab` `SHA256SUMS.txt`，`--prerelease --latest=false` 隔离)',
});

/**
 * Build a pure 5-channel release train plan with per-channel `targets[ch]`,
 * optional per-channel version/code overrides, and `auto` git-diff channel inference.
 */
export function buildReleasePlan({
  version = '',
  channelsRaw = 'auto',
  channelVersions = '',
  channelVersionCodes = '',
  phoneVersion = '',
  wearVersion = '',
  vivoVersion = '',
  installerVersion = '',
  zeppVersion = '',
  phoneVersionCode = '',
  wearVersionCode = '',
  vivoVersionCode = '',
  installerVersionCode = '',
  zeppVersionCode = '',
  changedFiles = null,
  changedFilesByChannel = null,
  lastTags = {},
  lastTagVersions = {},
  brandPacksRaw = '',
  minPhoneVersionCode = '',
  dryRun = true,
  hasBrandpackKey = false,
  hasVivoCreds = false,
  hasInstallerCreds = true,
  hasReleaseTrainToken = false,
  existingBrandPackFiles = [],
  existingTags = [],
  currentVersions,
  mainCiOk = true,
}) {
  if (!currentVersions || typeof currentVersions !== 'object') {
    throw new Error('currentVersions 不能为空。');
  }

  const bp = validateBrandPackInputs({
    brandPacksRaw,
    minPhoneVersionCode,
    existingFiles: existingBrandPackFiles,
    hasBrandpackKey,
    dryRun,
  });

  const warnings = [...bp.warnings];
  const errors = [...bp.errors];

  const versionOverrides = {
    ...parseChannelKeyValueMap(channelVersions, 'channel_versions'),
  };
  const directVersions = {
    phone: phoneVersion,
    wear: wearVersion,
    vivo: vivoVersion,
    installer: installerVersion,
    zepp: zeppVersion,
  };
  for (const ch of ALLOWED_CHANNELS) {
    const direct = String(directVersions[ch] ?? '').trim();
    if (direct && !versionOverrides[ch]) {
      versionOverrides[ch] = direct;
    }
  }

  const codeOverrides = {
    ...parseChannelKeyValueMap(channelVersionCodes, 'channel_version_codes'),
  };
  const directCodes = {
    phone: phoneVersionCode,
    wear: wearVersionCode,
    vivo: vivoVersionCode,
    installer: installerVersionCode,
    zepp: zeppVersionCode,
  };
  for (const ch of ALLOWED_CHANNELS) {
    const direct = String(directCodes[ch] ?? '').trim();
    if (direct && !codeOverrides[ch]) {
      codeOverrides[ch] = direct;
    }
  }

  const globalVersion = String(version ?? '').trim() ? parseSemver(version) : '';
  for (const [ch, verRaw] of Object.entries(versionOverrides)) {
    versionOverrides[ch] = parseSemver(verRaw);
  }

  const normalizedChannelsInput = String(channelsRaw ?? '').trim().toLowerCase();
  const isAutoChannels = normalizedChannelsInput === 'auto';
  const inferred = inferChangedChannels({ changedFilesByChannel, changedFiles });

  let channels;
  if (isAutoChannels) {
    const selectedSet = new Set(inferred.channels);
    if (bp.brandPackList.length > 0) {
      selectedSet.add('phone');
    }
    channels = ALLOWED_CHANNELS.filter((ch) => selectedSet.has(ch));
    if (channels.length === 0) {
      const msg = 'auto 模式下各通道距上次发布 Tag 均无关联代码或资源变更，无需升号发版。';
      if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
      else errors.push(`${msg} 正式发车已中止。`);
    }
  } else {
    channels = parseChannels(channelsRaw);
  }

  for (const ch of channels) {
    const cur = currentVersions[ch];
    if (!cur || typeof cur.versionName !== 'string' || !Number.isInteger(Number(cur.versionCode))) {
      throw new Error(`currentVersions 缺少通道 '${ch}' 的合法当前版本信息（versionName / versionCode）。`);
    }
  }

  const existingTagSet = new Set(existingTags);
  const targets = {};
  const codes = {};
  const alreadyBumpedByChannel = {};

  for (const ch of channels) {
    const cur = currentVersions[ch];
    const curVer = parseSemver(cur.versionName);
    const lastTagVer = lastTagVersions && lastTagVersions[ch] ? parseSemver(lastTagVersions[ch]) : null;

    let chTarget;
    if (versionOverrides[ch]) {
      chTarget = versionOverrides[ch];
    } else if (globalVersion) {
      chTarget = globalVersion;
    } else if (lastTagVer && compareSemver(curVer, lastTagVer) > 0 && !existingTagSet.has(`${ch}-v${curVer}`)) {
      // Rerun idempotency (#837): main is already bumped above lastTag and release tag does not exist yet.
      chTarget = curVer;
    } else {
      chTarget = bumpPatchSemver(curVer);
    }

    if (compareSemver(chTarget, curVer) < 0) {
      throw new Error(`通道 ${ch} 目标版本号 (${chTarget}) 不能低于当前版本号 (${curVer})。`);
    }

    const alreadyBumped = curVer === chTarget;
    const chCode = resolveVersionCode(codeOverrides[ch] ?? '', cur.versionCode, ch, {
      alreadyAtTargetVersion: alreadyBumped,
    });

    targets[ch] = chTarget;
    codes[ch] = chCode;
    alreadyBumpedByChannel[ch] = alreadyBumped;
  }

  const runPhone = channels.includes('phone');
  const runWear = channels.includes('wear');
  const runVivo = channels.includes('vivo');
  const runInstaller = channels.includes('installer');
  const runZepp = channels.includes('zepp');

  const tagConflicts = channels
    .map((ch) => `${ch}-v${targets[ch]}`)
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

  if (runInstaller && !hasInstallerCreds) {
    const msg = '已选择 installer 通道，但未检测到完整的 INSTALLER_P12_BASE64 / INSTALLER_KEYSTORE_PASSWORD Secrets。';
    if (dryRun) warnings.push(`${msg} (dry_run 模式仅提示)`);
    else errors.push(msg);
  }

  if (!mainCiOk) {
    const msg = '最新 main 分支 CI (build.yml) 未处于全绿状态。';
    if (dryRun) warnings.push(`${msg} (dry_run 模式继续输出预览计划)`);
    else errors.push(`${msg} 正式发车已中止。`);
  }

  const uniqueVersions = Array.from(new Set(channels.map((ch) => targets[ch])));
  const primaryVersion = uniqueVersions.length === 1
    ? uniqueVersions[0]
    : (targets.phone || uniqueVersions[0] || globalVersion || '');
  const channelTags = channels.map((ch) => `${ch}-v${targets[ch]}`);

  let releaseBranch;
  let prTitle;
  let commitMessage;
  if (channels.length === 0) {
    releaseBranch = 'release/noop';
    prTitle = 'release: noop';
    commitMessage = 'release: noop';
  } else if (uniqueVersions.length === 1) {
    const singleVer = uniqueVersions[0];
    releaseBranch = `release/v${singleVer}`;
    prTitle = `release(${channels.join(',')}): v${singleVer}`;
    commitMessage = `release(${channels.join(',')}): bump version to ${singleVer}`;
  } else {
    releaseBranch = `release/${channelTags.join('-')}`;
    prTitle = `release(${channels.join(',')}): ${channelTags.join(', ')}`;
    commitMessage = `release(${channels.join(',')}): bump versions (${channelTags.join(', ')})`;
  }

  let bpNote;
  if (bp.runSignBrandPacks) {
    bpNote = `将复用 \`sign-brand-pack.yml\`（\`mode=artifact\`, \`BRANDPACK_SIGN_KEY_PEM\`, kid \`50d365f3cdc03364\`）签发 \`${bp.brandPacks}\`，并与升号改动**原子合入同一发版 PR \`${releaseBranch}\`**`;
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
  for (const ch of channels) {
    const cur = currentVersions[ch];
    const targetVer = targets[ch];
    const targetCode = codes[ch];
    const alreadyBumped = alreadyBumpedByChannel[ch];
    const targetNote = alreadyBumped && targetCode === cur.versionCode
      ? `\`${targetVer}\` (${targetCode}, 已就位幂等复用)`
      : `\`${targetVer}\` (${targetCode})`;
    rows.push(
      `| ${ch} | \`${cur.versionName}\` (${cur.versionCode}) | ${targetNote} | \`${ch}-v${targetVer}\` | ${CHANNEL_EXECUTION_DESC[ch]} |`,
    );
  }

  const skippedChannels = ALLOWED_CHANNELS.filter((ch) => !channels.includes(ch));
  const targetSummary = channelTags.length > 0
    ? (uniqueVersions.length === 1 ? uniqueVersions[0] : channelTags.join(', '))
    : '无（零变更）';

  const summaryMarkdown = [
    '## Release Train 编排计划',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（仅演练预览，不修改仓库/不发版）' : 'LIVE（真实发车）'}\``,
    `- **通道选择模式**：\`${isAutoChannels ? 'auto（按各端上次 Tag 至今 git diff 独立推断）' : 'explicit（显式指定）'}\``,
    `- **目标版本（按通道）**：\`${targetSummary}\``,
    `- **执行通道（严格顺序）**：\`${channels.length > 0 ? channels.join(', ') : '无'}\``,
    `- **跳过通道（无变更保持线上现版）**：\`${skippedChannels.length > 0 ? skippedChannels.join(', ') : '无'}\``,
    `- **分支保护兼容**：发版改动通过 \`${releaseBranch}\` PR 合入 \`main\`（等待 \`build\` 通过后合并）`,
    `- **升号 PR CI 触发策略**：${prCiStrategyNote}`,
    `- **品牌包签名（复用 PR #215）**：${bpNote}`,
    `- **标签冲突**：\`${tagConflicts.length > 0 ? tagConflicts.join(', ') : '无'}\``,
    '',
    '| 通道 | 当前版本 | 目标版本 | Release Tag | 执行方式 |',
    '| :--- | :--- | :--- | :--- | :--- |',
    ...(rows.length > 0 ? rows : ['| - | - | - | - | 无需要升号发版的通道 |']),
    '',
    '- 后续步骤：选定通道全部完成后触发 `release-cf.yml` 双站同步，并按通道独立核验 `latest.json`、`updates/latest.json`、`installer/latest.json`、`vivo/latest.json`、`zepp/latest.json`、`api/releases`、`catalog.json`（未变更通道跳过新鲜度校验，严格确认零 `vivo`/`zepp`/`.brandpack` 泄漏进主 `latest.json`）。',
  ].join('\n');

  const frozenTargets = Object.freeze({ ...targets });
  const frozenCodes = Object.freeze({ ...codes });

  const githubOutputs = {
    version: primaryVersion,
    targets_json: JSON.stringify(targets),
    release_branch: releaseBranch,
    release_title: prTitle,
    release_commit_msg: commitMessage,
    channels_csv: channels.join(','),
    run_phone: String(runPhone),
    run_wear: String(runWear),
    run_vivo: String(runVivo),
    run_installer: String(runInstaller),
    run_zepp: String(runZepp),
    phone_version: targets.phone ?? '',
    wear_version: targets.wear ?? '',
    vivo_version: targets.vivo ?? '',
    installer_version: targets.installer ?? '',
    zepp_version: targets.zepp ?? '',
    phone_code: codes.phone !== undefined ? String(codes.phone) : '',
    wear_code: codes.wear !== undefined ? String(codes.wear) : '',
    vivo_code: codes.vivo !== undefined ? String(codes.vivo) : '',
    installer_code: codes.installer !== undefined ? String(codes.installer) : '',
    zepp_code: codes.zepp !== undefined ? String(codes.zepp) : '',
    run_sign_brand_packs: String(bp.runSignBrandPacks),
    brand_packs: bp.brandPacks,
  };

  return {
    version: primaryVersion,
    targets: frozenTargets,
    codes: frozenCodes,
    channels,
    skippedChannels,
    channelsCsv: githubOutputs.channels_csv,
    inferredFromDiff: isAutoChannels,
    matchedFilesByChannel: inferred.matchedFilesByChannel,
    lastTags: { ...lastTags },
    releaseBranch,
    prTitle,
    commitMessage,
    dryRun: Boolean(dryRun),
    runPhone,
    runWear,
    runVivo,
    runInstaller,
    runZepp,
    phoneVersion: targets.phone ?? '',
    wearVersion: targets.wear ?? '',
    vivoVersion: targets.vivo ?? '',
    installerVersion: targets.installer ?? '',
    zeppVersion: targets.zepp ?? '',
    phoneCode: codes.phone ?? null,
    wearCode: codes.wear ?? null,
    vivoCode: codes.vivo ?? null,
    installerCode: codes.installer ?? null,
    zeppCode: codes.zepp ?? null,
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

function extractChannelTargetVersion(entry) {
  if (!entry) return '';
  if (typeof entry === 'string') return entry.trim();
  if (typeof entry === 'object') {
    if (entry.enabled === false || entry.run === false || entry.skipped === true) return '';
    return String(entry.version ?? entry.targetVersion ?? entry.versionName ?? '').trim();
  }
  return '';
}

/**
 * Verify a live manifest payload for valid JSON, zero vivo/zepp/.brandpack/-rc. leak
 * on main/updates/installer channels, and per-channel `targets[ch]` freshness
 * (skipping freshness assertions for unchanged channels absent from `targets`).
 */
export function verifyManifestIsolationAndFreshness({
  name,
  rawText,
  forbidLeak = false,
  targets = null,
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

  const hasExplicitTargets = targets !== null && typeof targets === 'object';
  const legacyTarget = String(targetVersion ?? '').trim();
  const channelTargets = hasExplicitTargets
    ? {
      phone: extractChannelTargetVersion(targets.phone),
      wear: extractChannelTargetVersion(targets.wear),
      vivo: extractChannelTargetVersion(targets.vivo),
      installer: extractChannelTargetVersion(targets.installer),
      zepp: extractChannelTargetVersion(targets.zepp),
    }
    : {
      phone: legacyTarget,
      wear: '',
      vivo: runVivo ? legacyTarget : '',
      installer: '',
      zepp: '',
    };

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
  } else if (name === 'vivo latest.json') {
    const rawTag = typeof parsed?.tag_name === 'string' ? parsed.tag_name.trim() : '';
    const tagVer = rawTag.startsWith('vivo-v') ? rawTag.slice('vivo-v'.length) : '';
    const gotVer = String(tagVer || parsed?.version || parsed?.versionName || '');
    const assetNames = Array.isArray(parsed?.assets) ? parsed.assets.map((a) => String(a?.name ?? '')) : [];
    const hasStd = gotVer ? assetNames.includes(`wrist-car-control-vivo-${gotVer}.rpk`) : false;
    const hasLite = gotVer ? assetNames.includes(`wrist-car-control-vivo-lite-${gotVer}.rpk`) : false;
    const pkgNote = hasStd && hasLite ? '含标准版 + Lite 双包' : (hasStd ? '仅标准版' : '未检出标准包');
    if (parsed?.prerelease === false) {
      errors.push(`${name} 违反隔离红线：prerelease 必须为 true`);
    }
    if (channelTargets.vivo) {
      if (gotVer !== channelTargets.vivo) {
        if (hasExplicitTargets) {
          errors.push(`${name} 版本不新鲜：未包含 vivo 目标版本 ${channelTargets.vivo}（当前 ${gotVer || 'n/a'}）`);
          note = `版本不新鲜（目标 ${channelTargets.vivo}，当前 ${gotVer || 'n/a'}）`;
        } else {
          note = `线上版本 \`${gotVer}\`（${pkgNote}；目标 \`${channelTargets.vivo}\`，可能存在 CDN 缓存）`;
        }
      } else {
        note = `version=${gotVer || 'n/a'}（${pkgNote}）`;
      }
    } else if (runVivo) {
      note = `version=${gotVer || 'n/a'}（${pkgNote}）`;
    } else if (hasExplicitTargets) {
      note = `vivo 未变更跳过新鲜度校验${gotVer ? `（线上保持 ${gotVer}）` : ''}`;
    }
  } else if (name === 'zepp latest.json') {
    const rawTag = typeof parsed?.tag_name === 'string' ? parsed.tag_name.trim() : '';
    const tagVer = rawTag.startsWith('zepp-v') ? rawTag.slice('zepp-v'.length) : '';
    const gotVer = String(tagVer || parsed?.version || parsed?.versionName || '');
    const assetNames = Array.isArray(parsed?.assets) ? parsed.assets.map((a) => String(a?.name ?? '')) : [];
    const expectedZab = gotVer ? `wrist-car-control-zepp-${gotVer}.zab` : '';
    const hasZab = expectedZab ? assetNames.includes(expectedZab) : false;
    if (parsed?.prerelease === false) {
      errors.push(`${name} 违反隔离红线：prerelease 必须为 true`);
    }
    if (channelTargets.zepp) {
      if (gotVer !== channelTargets.zepp) {
        errors.push(`${name} 版本不新鲜：未包含 zepp 目标版本 ${channelTargets.zepp}（当前 ${gotVer || 'n/a'}）`);
        note = `版本不新鲜（目标 ${channelTargets.zepp}，当前 ${gotVer || 'n/a'}）`;
      } else if (Array.isArray(parsed?.assets) && !hasZab) {
        errors.push(`${name} 缺少规范英文安装包 wrist-car-control-zepp-${channelTargets.zepp}.zab`);
        note = `缺少 wrist-car-control-zepp-${channelTargets.zepp}.zab`;
      } else {
        note = `version=${gotVer}（含英文包名 .zab，prerelease 隔离）`;
      }
    } else if (hasExplicitTargets) {
      note = `zepp 未变更跳过新鲜度校验${gotVer ? `（线上保持 ${gotVer}）` : ''}`;
    }
  } else if (name === 'website api/releases' && parsed?.data && typeof parsed.data === 'object') {
    const d = parsed.data;
    const summaryPairs = [
      d.phone ? `phone=${d.phone}` : null,
      d.watch ? `watch=${d.watch}` : null,
      d.installer ? `installer=${d.installer}` : null,
      d.vivo ? `vivo=${d.vivo}` : null,
      d.zepp ? `zepp=${d.zepp}` : null,
    ].filter(Boolean);
    if (summaryPairs.length > 0) {
      note = summaryPairs.join(', ');
    }
  }

  if (name === 'main latest.json') {
    if (channelTargets.phone) {
      const rawTag = typeof parsed?.tag_name === 'string' ? parsed.tag_name.trim() : '';
      const fresh = rawTag
        ? (rawTag === `phone-v${channelTargets.phone}` || rawTag === `v${channelTargets.phone}`)
        : structuralRaw.includes(channelTargets.phone);
      if (!fresh) {
        errors.push(`${name} 版本不新鲜：未包含目标版本 ${channelTargets.phone}`);
        note = `版本不新鲜（目标 ${channelTargets.phone}）`;
      } else {
        note += `；含目标版本 ${channelTargets.phone}`;
      }
    } else if (hasExplicitTargets) {
      note += '；phone 未变更跳过新鲜度校验';
    }
  } else if (name === 'updates latest.json') {
    const relTags = Array.isArray(parsed?.releases)
      ? parsed.releases.map((r) => String(r?.tag_name ?? '').trim())
      : null;
    const missing = [];
    const verified = [];

    if (channelTargets.phone) {
      const okPhone = relTags
        ? (relTags.includes(`phone-v${channelTargets.phone}`) || relTags.includes(`v${channelTargets.phone}`))
        : structuralRaw.includes(channelTargets.phone);
      if (!okPhone) missing.push(hasExplicitTargets ? `phone=${channelTargets.phone}` : channelTargets.phone);
      else verified.push(hasExplicitTargets ? `phone=${channelTargets.phone}` : channelTargets.phone);
    }
    if (channelTargets.wear) {
      const okWear = relTags
        ? (relTags.includes(`wear-v${channelTargets.wear}`) || relTags.includes(`v${channelTargets.wear}`))
        : structuralRaw.includes(channelTargets.wear);
      if (!okWear) missing.push(`wear=${channelTargets.wear}`);
      else verified.push(`wear=${channelTargets.wear}`);
    }

    if (missing.length > 0) {
      errors.push(`${name} 版本不新鲜：未包含目标版本 ${missing.join(', ')}`);
      note = `版本不新鲜（目标 ${missing.join(', ')}）`;
    } else if (verified.length > 0) {
      note += `；含目标版本 ${verified.join(', ')}`;
    } else if (hasExplicitTargets) {
      note += '；phone/wear 未变更跳过新鲜度校验';
    }
  } else if (name === 'installer latest.json') {
    if (channelTargets.installer) {
      const rawTag = typeof parsed?.tag_name === 'string' ? parsed.tag_name.trim() : '';
      const fresh = rawTag
        ? (rawTag === `installer-v${channelTargets.installer}` || rawTag === `v${channelTargets.installer}`)
        : structuralRaw.includes(channelTargets.installer);
      if (!fresh) {
        errors.push(`${name} 版本不新鲜：未包含目标版本 ${channelTargets.installer}`);
        note = `版本不新鲜（目标 ${channelTargets.installer}）`;
      } else {
        note += `；含目标版本 ${channelTargets.installer}`;
      }
    } else if (hasExplicitTargets) {
      note += '；installer 未变更跳过新鲜度校验';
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
 * Read current versions across all 5 channels and brand-pack JSON filenames from a repository root.
 */
export function readRepoReleaseState(repoRoot) {
  const readText = (rel) => fs.readFileSync(path.join(repoRoot, rel), 'utf8');
  const phone = parseGradleVersion(readText('android/app/build.gradle'), 'android/app/build.gradle');
  const watch = parseGradleVersion(readText('android/watch/build.gradle'), 'android/watch/build.gradle');
  const installer = parseGradleVersion(readText('android/installer/build.gradle'), 'android/installer/build.gradle');
  const bandManifest = JSON.parse(readText('band/src/manifest.json'));
  const liteVer = JSON.parse(readText('band/lite-version.json'));
  const vivoManifest = JSON.parse(readText('vivo/watch/src/manifest.json'));
  const zepp = parseZeppVersion(readText('zepp/app.json'), 'zepp/app.json');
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
      installer,
      zepp,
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

  let diffState = {
    lastTags: {},
    lastTagVersions: {},
    changedFilesByChannel: {},
  };
  try {
    diffState = collectRepoChannelChanges(repoRoot);
  } catch (err) {
    console.warn(`::warning::collectRepoChannelChanges 未能读取 Git 标签历史：${redactTokens(err.message)}`);
  }

  const dryRun = String(process.env.DRY_RUN ?? 'true').toLowerCase() === 'true';
  const plan = buildReleasePlan({
    version: process.env.INPUT_VERSION ?? '',
    channelsRaw: process.env.INPUT_CHANNELS ?? 'auto',
    channelVersions: process.env.INPUT_CHANNEL_VERSIONS ?? '',
    channelVersionCodes: process.env.INPUT_CHANNEL_CODES ?? '',
    phoneVersionCode: process.env.INPUT_PHONE_CODE ?? '',
    wearVersionCode: process.env.INPUT_WEAR_CODE ?? '',
    vivoVersionCode: process.env.INPUT_VIVO_CODE ?? '',
    installerVersionCode: process.env.INPUT_INSTALLER_CODE ?? '',
    zeppVersionCode: process.env.INPUT_ZEPP_CODE ?? '',
    changedFilesByChannel: diffState.changedFilesByChannel,
    lastTags: diffState.lastTags,
    lastTagVersions: diffState.lastTagVersions,
    brandPacksRaw: process.env.INPUT_BRAND_PACKS ?? '',
    minPhoneVersionCode: process.env.INPUT_MIN_PHONE_CODE ?? '',
    dryRun,
    hasBrandpackKey: process.env.HAS_BRANDPACK_KEY === 'true',
    hasVivoCreds: process.env.HAS_VIVO_CREDS === 'true',
    hasInstallerCreds: process.env.HAS_INSTALLER_CREDS ? process.env.HAS_INSTALLER_CREDS === 'true' : true,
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
  const rawTargetsJson = String(process.env.TARGETS_JSON ?? '').trim();
  let targets = null;
  if (rawTargetsJson) {
    try {
      const parsedTargets = JSON.parse(rawTargetsJson);
      if (parsedTargets && typeof parsedTargets === 'object' && !Array.isArray(parsedTargets)) {
        targets = parsedTargets;
      }
    } catch (err) {
      throw new Error(`解析 TARGETS_JSON 失败：${err.message}`);
    }
  }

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
      targets,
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
