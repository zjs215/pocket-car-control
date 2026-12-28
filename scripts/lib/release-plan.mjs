import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

export const ALLOWED_CHANNELS = Object.freeze(['phone', 'wear', 'vivo']);
export const DEFAULT_MAX_BRANDS = 128;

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

export const DEFAULT_LIVE_CHECKS = Object.freeze([
  Object.freeze({ name: 'main latest.json', url: 'https://car.otrong.com/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'updates latest.json', url: 'https://car.otrong.com/updates/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'installer latest.json', url: 'https://car.otrong.com/installer/latest.json', forbidLeak: true }),
  Object.freeze({ name: 'vivo latest.json', url: 'https://car.otrong.com/vivo/latest.json', forbidLeak: false }),
  Object.freeze({ name: 'website api/releases', url: 'https://otrong.com/api/releases', forbidLeak: false }),
  Object.freeze({ name: 'brand catalog.json', url: 'https://otrong.com/brands/catalog.json', forbidLeak: false }),
]);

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
 * Blank input increments current by 1; explicit input must be strictly greater than current.
 */
export function resolveVersionCode(raw, current, label) {
  const currentNum = Number(current);
  if (!Number.isInteger(currentNum) || currentNum < 0) {
    throw new Error(`${label} 当前 versionCode 非法：${current}`);
  }
  const text = String(raw ?? '').trim();
  if (!text) return currentNum + 1;
  if (!POSITIVE_INT_RE.test(text)) {
    throw new Error(`${label}_version_code 必须为正整数，当前输入：${text}`);
  }
  const value = Number(text);
  if (!Number.isSafeInteger(value) || value <= currentNum) {
    throw new Error(`${label}_version_code (${value}) 必须严格大于当前值 (${currentNum})。`);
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

  const phoneCode = resolveVersionCode(phoneVersionCode, currentVersions.phone.versionCode, 'phone');
  const wearCode = resolveVersionCode(wearVersionCode, currentVersions.wear.versionCode, 'wear');
  const vivoCode = resolveVersionCode(vivoVersionCode, currentVersions.vivo.versionCode, 'vivo');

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

  const rows = [];
  if (runPhone) {
    rows.push(`| phone | \`${currentVersions.phone.versionName}\` (${currentVersions.phone.versionCode}) | \`${targetVersion}\` (${phoneCode}) | \`phone-v${targetVersion}\` | \`publish-release.yml\` (APK v3.1 双签) |`);
  }
  if (runWear) {
    rows.push(`| wear | \`${currentVersions.wear.versionName}\` (${currentVersions.wear.versionCode}) | \`${targetVersion}\` (${wearCode}) | \`wear-v${targetVersion}\` | \`publish-release.yml\` |`);
  }
  if (runVivo) {
    rows.push(`| vivo | \`${currentVersions.vivo.versionName}\` (${currentVersions.vivo.versionCode}) | \`${targetVersion}\` (${vivoCode}) | \`vivo-v${targetVersion}\` | \`scripts/build-vivo-watch.sh\` (标准版 + Lite 双 RPK，\`--prerelease\` 隔离) |`);
  }

  const summaryMarkdown = [
    '## Release Train 编排计划',
    '',
    `- **模式**：\`${dryRun ? 'DRY RUN（仅演练预览，不修改仓库/不发版）' : 'LIVE（真实发车）'}\``,
    `- **目标版本**：\`${targetVersion}\``,
    `- **执行通道（严格顺序）**：\`${channels.join(', ')}\``,
    `- **分支保护兼容**：发版改动通过 \`release/v${targetVersion}\` PR 合入 \`main\`（等待 \`build\` 通过后合并）`,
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
    tagConflicts,
    warnings,
    errors,
    rows,
    summaryMarkdown,
    githubOutputs,
  };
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
  const raw = String(rawText ?? '');
  if (forbidLeak) {
    const lower = raw.toLowerCase();
    const leaks = [];
    if (lower.includes('vivo')) leaks.push('vivo');
    if (lower.includes('.brandpack')) leaks.push('.brandpack');
    if (lower.includes('.zab') || lower.includes('zepp-v')) leaks.push('zepp');
    if (/-rc\.\d+/i.test(raw)) leaks.push('-rc.');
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
    if (!raw.includes(targetVersion)) {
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
  const runner = command === 'verify-manifests' ? runCliVerifyManifests : runCliPlan;
  runner(args).catch((err) => {
    console.error(`::error::${err.message}`);
    process.exit(1);
  });
}
