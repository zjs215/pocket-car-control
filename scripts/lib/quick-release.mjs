import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import {
  TAG_PATTERNS,
  parseSemver,
  compareSemver,
  parseGradleVersion,
  parseZeppVersion,
  validateChecksumLine,
} from './release-plan.mjs';

export const QUICK_MODES = Object.freeze(['rollback', 'hotfix']);
export const QUICK_CHANNELS = Object.freeze(['phone', 'wear', 'installer', 'vivo', 'zepp']);

const SAFE_GIT_REF_RE = /^[A-Za-z0-9][A-Za-z0-9._/-]*$/;
const POSITIVE_INT_RE = /^\d+$/;

const CHANNEL_TAG_PREFIX = Object.freeze({
  phone: 'phone-v',
  wear: 'wear-v',
  installer: 'installer-v',
  vivo: 'vivo-v',
  zepp: 'zepp-v',
});

const CHANNEL_VERSION_FILES = Object.freeze({
  phone: Object.freeze(['android/app/build.gradle']),
  wear: Object.freeze([
    'android/watch/build.gradle',
    'band/src/manifest.json',
    'band/lite-version.json',
    'band/package.json',
  ]),
  installer: Object.freeze(['android/installer/build.gradle']),
  vivo: Object.freeze([
    'vivo/watch/src/manifest.json',
    'vivo/watch/package.json',
  ]),
  zepp: Object.freeze(['zepp/app.json']),
});

/**
 * Validate quick-release mode ('rollback' | 'hotfix').
 */
export function parseMode(raw) {
  const mode = String(raw ?? '').trim().toLowerCase();
  if (!QUICK_MODES.includes(mode)) {
    throw new Error(`无效 mode '${mode}'：仅支持 ${QUICK_MODES.join(', ')}。`);
  }
  return mode;
}

/**
 * Validate quick-release target channel against the strict allowlist.
 */
export function parseChannel(raw) {
  const channel = String(raw ?? '').trim().toLowerCase();
  if (!QUICK_CHANNELS.includes(channel)) {
    throw new Error(`无效 channel '${channel}'：仅支持 ${QUICK_CHANNELS.join(', ')}。`);
  }
  return channel;
}

/**
 * Build the expected GitHub Release tag name for a channel and SemVer.
 */
export function expectedReleaseTag(channel, version) {
  const ch = parseChannel(channel);
  const ver = parseSemver(version);
  return `${CHANNEL_TAG_PREFIX[ch]}${ver}`;
}

/**
 * Return the list of version files owned by a channel (ONLY these files are bumped).
 */
export function channelVersionFiles(channel) {
  const ch = parseChannel(channel);
  return [...CHANNEL_VERSION_FILES[ch]];
}

/**
 * Validate source_ref according to mode and channel safety rules.
 * - rollback: MUST be a valid release tag matching the channel (or companion vX.Y.Z for phone/wear).
 * - hotfix: allows a safe git branch, tag, or commit SHA (no shell metacharacters or traversal).
 */
export function validateSourceRef(mode, channel, raw) {
  const m = parseMode(mode);
  const ch = parseChannel(channel);
  const ref = String(raw ?? '').trim();
  if (!ref) {
    throw new Error('source_ref 不能为空。');
  }
  if (!SAFE_GIT_REF_RE.test(ref) || ref.includes('..') || ref.endsWith('.lock') || ref.endsWith('/')) {
    throw new Error(`source_ref '${ref}' 含非法字符或不符合 git 引用规范。`);
  }
  if (m === 'rollback') {
    const channelRe = new RegExp(`^${CHANNEL_TAG_PREFIX[ch]}\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}$`);
    const allowCompanion = (ch === 'phone' || ch === 'wear') && TAG_PATTERNS.companion.test(ref);
    if (!channelRe.test(ref) && !allowCompanion) {
      const hint = ch === 'phone' || ch === 'wear'
        ? `${CHANNEL_TAG_PREFIX[ch]}X.Y.Z 或 companion vX.Y.Z`
        : `${CHANNEL_TAG_PREFIX[ch]}X.Y.Z`;
      throw new Error(`rollback 模式要求 source_ref 必须是合法稳定版标签（${hint}），当前为 '${ref}'。`);
    }
  }
  return ref;
}

/**
 * Validate confirmation guard so dry_run=false cannot run accidentally.
 */
export function validateConfirmToken({ dryRun, confirmRelease, targetTag }) {
  if (dryRun) {
    return { required: false, ok: true };
  }
  const token = String(confirmRelease ?? '').trim();
  if (!token) {
    throw new Error(`正式执行（dry_run=false）必须填写 confirm_release，须等于目标标签 '${targetTag}' 或 'CONFIRM'。`);
  }
  if (token !== targetTag && token !== 'CONFIRM') {
    throw new Error(`confirm_release ('${token}') 不匹配目标标签 '${targetTag}' 或 'CONFIRM'，已拒绝执行。`);
  }
  return { required: true, ok: true };
}

/**
 * Resolve and enforce strictly increasing SemVer and versionCode.
 */
export function validateMonotonicBump({
  channel,
  targetVersion,
  targetVersionCode,
  sourceVersion = null,
  sourceVersionCode = 0,
  latestVersion = null,
  latestVersionCode = 0,
}) {
  const ch = parseChannel(channel);
  const ver = parseSemver(targetVersion);
  const srcCode = Number.isInteger(sourceVersionCode) && sourceVersionCode >= 0 ? sourceVersionCode : 0;
  const latCode = Number.isInteger(latestVersionCode) && latestVersionCode >= 0 ? latestVersionCode : 0;

  if (sourceVersion) {
    const srcVer = parseSemver(sourceVersion);
    if (compareSemver(ver, srcVer) <= 0) {
      throw new Error(
        `${ch} 目标版本号 '${ver}' 必须严格高于 source_ref 版本 '${srcVer}'，否则覆盖安装与官网排序可能失败。`,
      );
    }
  }
  if (latestVersion) {
    const latVer = parseSemver(latestVersion);
    if (compareSemver(ver, latVer) <= 0) {
      throw new Error(
        `${ch} 目标版本号 '${ver}' 必须严格高于当前主干/线上最新版本 '${latVer}'，防止覆盖安装降级或指针回退。`,
      );
    }
  }

  const floorCode = Math.max(srcCode, latCode);
  const rawCode = String(targetVersionCode ?? '').trim();
  let code;
  if (!rawCode) {
    code = floorCode + 1;
  } else {
    if (!POSITIVE_INT_RE.test(rawCode)) {
      throw new Error(`无效 new_version_code '${rawCode}'：必须为正整数或留空自动 +1。`);
    }
    code = Number(rawCode);
    if (!Number.isSafeInteger(code) || code <= floorCode) {
      throw new Error(
        `${ch} 目标 versionCode (${rawCode}) 必须严格大于当前基线最大值 ${floorCode}（source=${srcCode}, latest=${latCode}）。`,
      );
    }
  }

  return {
    version: ver,
    versionCode: code,
    floorVersionCode: floorCode,
    autoIncrementedCode: !rawCode,
  };
}

/**
 * Update top-level defaultConfig versionCode/versionName inside a Gradle file.
 * Replaces only the first match so legacy flavor overrides remain untouched.
 */
export function updateGradleVersionText(text, version, versionCode, pathLabel = 'build.gradle') {
  const ver = parseSemver(version);
  const code = Number(versionCode);
  if (!Number.isSafeInteger(code) || code <= 0) {
    throw new Error(`无效 versionCode '${versionCode}' (${pathLabel})`);
  }

  let n1 = 0;
  let n2 = 0;
  let out = String(text).replace(/^(\s*versionCode\s+)\d+\b/m, (_m, prefix) => {
    n1 += 1;
    return `${prefix}${code}`;
  });
  out = out.replace(/^(\s*versionName\s+)'[^']+'/m, (_m, prefix) => {
    n2 += 1;
    return `${prefix}'${ver}'`;
  });
  if (n1 !== 1 || n2 !== 1) {
    throw new Error(`未能安全更新 ${pathLabel}（n1=${n1}, n2=${n2}）。`);
  }
  return out;
}

/**
 * Bump ONLY the target channel's version files inside rootDir.
 */
export function applyVersionBump(rootDir, channel, version, versionCode) {
  const ch = parseChannel(channel);
  const ver = parseSemver(version);
  const code = Number(versionCode);
  if (!Number.isSafeInteger(code) || code <= 0) {
    throw new Error(`无效 versionCode '${versionCode}'。`);
  }

  const touched = [];
  const bumpGradle = (relPath) => {
    const abs = path.join(rootDir, relPath);
    const before = fs.readFileSync(abs, 'utf8');
    const after = updateGradleVersionText(before, ver, code, relPath);
    fs.writeFileSync(abs, after, 'utf8');
    touched.push(relPath);
  };
  const bumpJson = (relPath, updater) => {
    const abs = path.join(rootDir, relPath);
    const data = JSON.parse(fs.readFileSync(abs, 'utf8'));
    updater(data);
    fs.writeFileSync(abs, `${JSON.stringify(data, null, 2)}\n`, 'utf8');
    touched.push(relPath);
  };

  if (ch === 'phone') {
    bumpGradle('android/app/build.gradle');
  } else if (ch === 'installer') {
    bumpGradle('android/installer/build.gradle');
  } else if (ch === 'wear') {
    bumpGradle('android/watch/build.gradle');
    bumpJson('band/src/manifest.json', (d) => {
      d.versionName = ver;
      d.versionCode = code;
    });
    bumpJson('band/lite-version.json', (d) => {
      d.versionName = ver;
      d.versionCode = code;
    });
    bumpJson('band/package.json', (d) => {
      d.version = ver;
    });
  } else if (ch === 'vivo') {
    bumpJson('vivo/watch/src/manifest.json', (d) => {
      d.versionName = ver;
      d.versionCode = code;
    });
    bumpJson('vivo/watch/package.json', (d) => {
      d.version = ver;
    });
  } else if (ch === 'zepp') {
    bumpJson('zepp/app.json', (d) => {
      if (!d.app || typeof d.app !== 'object' || !d.app.version || typeof d.app.version !== 'object') {
        throw new Error('zepp/app.json 缺少 app.version 结构。');
      }
      d.app.version.code = code;
      d.app.version.name = ver;
    });
  }

  return touched;
}

/**
 * Parse the current channel version from a reader function `(relPath) => string | null`.
 */
export function readChannelVersionWithReader(channel, readFile) {
  const ch = parseChannel(channel);
  if (ch === 'phone') {
    const text = readFile('android/app/build.gradle');
    if (!text) return null;
    const v = parseGradleVersion(text, 'android/app/build.gradle');
    return { version: v.versionName, versionCode: v.versionCode };
  }
  if (ch === 'installer') {
    const text = readFile('android/installer/build.gradle');
    if (!text) return null;
    const v = parseGradleVersion(text, 'android/installer/build.gradle');
    return { version: v.versionName, versionCode: v.versionCode };
  }
  if (ch === 'wear') {
    const watchText = readFile('android/watch/build.gradle');
    const manifestText = readFile('band/src/manifest.json');
    const liteText = readFile('band/lite-version.json');
    const versions = [];
    const codes = [];
    if (watchText) {
      const wv = parseGradleVersion(watchText, 'android/watch/build.gradle');
      versions.push(wv.versionName);
      codes.push(wv.versionCode);
    }
    if (manifestText) {
      const m = JSON.parse(manifestText);
      if (m.versionName) versions.push(String(m.versionName));
      if (Number.isInteger(Number(m.versionCode))) codes.push(Number(m.versionCode));
    }
    if (liteText) {
      const l = JSON.parse(liteText);
      if (l.versionName) versions.push(String(l.versionName));
      if (Number.isInteger(Number(l.versionCode))) codes.push(Number(l.versionCode));
    }
    if (versions.length === 0) return null;
    const maxVersion = versions.reduce((a, b) => (compareSemver(a, b) >= 0 ? a : b));
    const maxCode = Math.max(...codes);
    return { version: maxVersion, versionCode: maxCode };
  }
  if (ch === 'vivo') {
    const text = readFile('vivo/watch/src/manifest.json');
    if (!text) return null;
    const m = JSON.parse(text);
    return { version: String(m.versionName), versionCode: Number(m.versionCode) };
  }
  if (ch === 'zepp') {
    const text = readFile('zepp/app.json');
    if (!text) return null;
    const z = parseZeppVersion(text, 'zepp/app.json');
    return { version: z.versionName, versionCode: z.versionCode };
  }
  return null;
}

/**
 * Read a channel's version from a local working directory.
 */
export function readChannelVersionFromDir(rootDir, channel) {
  return readChannelVersionWithReader(channel, (relPath) => {
    const abs = path.join(rootDir, relPath);
    if (!fs.existsSync(abs)) return null;
    return fs.readFileSync(abs, 'utf8');
  });
}

/**
 * Read a channel's version from a git ref using `git show`.
 */
export function readChannelVersionFromGit(rootDir, ref, channel) {
  return readChannelVersionWithReader(channel, (relPath) => {
    try {
      return execFileSync('git', ['show', `${ref}:${relPath}`], {
        cwd: rootDir,
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'ignore'],
      });
    } catch {
      return null;
    }
  });
}

/**
 * Verify every non-empty line in SHA256SUMS.txt matches strict format.
 */
export function verifyChecksumsFile(sumPath) {
  const text = fs.readFileSync(sumPath, 'utf8');
  const lines = text
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);
  if (lines.length === 0) {
    throw new Error(`${sumPath} 为空。`);
  }
  return lines.map((line) => validateChecksumLine(line, sumPath));
}

/**
 * Build a full validated plan for quick-release.yml.
 */
export function buildQuickReleasePlan({
  mode,
  channel,
  sourceRef,
  newVersion,
  newVersionCode = '',
  dryRun = true,
  confirmRelease = '',
  syncWebsite = true,
  sourceState = null,
  latestState = null,
  latestPublishedVersion = null,
  existingTagConflict = false,
}) {
  const m = parseMode(mode);
  const ch = parseChannel(channel);
  const ref = validateSourceRef(m, ch, sourceRef);
  const ver = parseSemver(newVersion);
  const tag = expectedReleaseTag(ch, ver);
  const isDryRun = Boolean(dryRun);

  let effectiveLatestVer = latestState?.version ?? null;
  if (latestPublishedVersion) {
    const pub = parseSemver(latestPublishedVersion);
    if (!effectiveLatestVer || compareSemver(pub, effectiveLatestVer) > 0) {
      effectiveLatestVer = pub;
    }
  }

  const bump = validateMonotonicBump({
    channel: ch,
    targetVersion: ver,
    targetVersionCode: newVersionCode,
    sourceVersion: sourceState?.version ?? null,
    sourceVersionCode: sourceState?.versionCode ?? 0,
    latestVersion: effectiveLatestVer,
    latestVersionCode: latestState?.versionCode ?? 0,
  });

  if (existingTagConflict) {
    throw new Error(`目标 GitHub Release 标签 '${tag}' 已存在，请递增版本号后再试。`);
  }

  validateConfirmToken({
    dryRun: isDryRun,
    confirmRelease,
    targetTag: tag,
  });

  return {
    mode: m,
    channel: ch,
    sourceRef: ref,
    targetTag: tag,
    targetVersion: bump.version,
    targetVersionCode: bump.versionCode,
    autoIncrementedCode: bump.autoIncrementedCode,
    floorVersionCode: bump.floorVersionCode,
    sourceVersion: sourceState?.version ?? null,
    sourceVersionCode: sourceState?.versionCode ?? null,
    latestVersion: effectiveLatestVer,
    latestVersionCode: latestState?.versionCode ?? null,
    versionFiles: channelVersionFiles(ch),
    dryRun: isDryRun,
    syncWebsite: Boolean(syncWebsite),
    prerelease: ch === 'vivo' || ch === 'zepp',
    latestFlag: false,
  };
}


export const VERSION_ONLY_ALLOWED_FILES = Object.freeze([
  'CHANGELOG.md',
  'android/app/build.gradle',
  'android/watch/build.gradle',
  'android/installer/build.gradle',
  'band/src/manifest.json',
  'band/lite-version.json',
  'band/package.json',
  'vivo/watch/src/manifest.json',
  'vivo/watch/package.json',
  'zepp/app.json',
]);

const GRADLE_VERSION_DIFF_RE = /^[+-]\s*(versionCode\s+\d+|versionName\s+'[^']+')\s*$/;
const JSON_VERSION_DIFF_RE = /^[+-]\s*"(versionName|versionCode|version)"\s*:\s*("[^"]*"|\d+),?\s*$/;
const ZEPP_APP_JSON_VERSION_DIFF_RE = /^[+-]\s*("code"\s*:\s*\d+|"name"\s*:\s*"\d+\.\d+\.\d+"),?\s*$/;

/**
 * Determine whether a git diff contains ONLY version metadata / CHANGELOG.md changes.
 * Returns { versionOnly: boolean, reason: string, files: string[] }.
 */
export function isVersionMetadataOnlyChange({ files, diffByFile = {} }) {
  const list = Array.isArray(files) ? files.map((f) => String(f).trim()).filter(Boolean) : [];
  if (list.length === 0) {
    return { versionOnly: false, reason: 'no_changed_files', files: [] };
  }
  const allowed = new Set(VERSION_ONLY_ALLOWED_FILES);
  const disallowed = list.filter((f) => !allowed.has(f));
  if (disallowed.length > 0) {
    return {
      versionOnly: false,
      reason: `non_version_file:${disallowed[0]}`,
      files: list,
    };
  }
  for (const file of list) {
    if (file === 'CHANGELOG.md') continue;
    const diff = String(diffByFile[file] ?? '');
    const changedLines = diff
      .split(/\r?\n/)
      .filter((line) => (line.startsWith('+') && !line.startsWith('+++')) || (line.startsWith('-') && !line.startsWith('---')));
    if (changedLines.length === 0) {
      return { versionOnly: false, reason: `missing_diff:${file}`, files: list };
    }
    let lineRe = JSON_VERSION_DIFF_RE;
    if (file.endsWith('.gradle')) {
      lineRe = GRADLE_VERSION_DIFF_RE;
    } else if (file === 'zepp/app.json') {
      lineRe = ZEPP_APP_JSON_VERSION_DIFF_RE;
    }
    for (const line of changedLines) {
      if (!lineRe.test(line)) {
        return { versionOnly: false, reason: `non_version_hunk:${file}`, files: list };
      }
    }
  }
  return { versionOnly: true, reason: 'version_metadata_only', files: list };
}

function parseCliArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (!token.startsWith('--')) continue;
    const key = token.slice(2);
    const next = argv[i + 1];
    if (next === undefined || next.startsWith('--')) {
      args[key] = 'true';
    } else {
      args[key] = next;
      i += 1;
    }
  }
  return args;
}

function writeGithubOutput(filePath, plan) {
  if (!filePath) return;
  const lines = [
    `mode=${plan.mode}`,
    `channel=${plan.channel}`,
    `source_ref=${plan.sourceRef}`,
    `target_tag=${plan.targetTag}`,
    `target_version=${plan.targetVersion}`,
    `target_version_code=${plan.targetVersionCode}`,
    `source_version=${plan.sourceVersion ?? ''}`,
    `latest_version=${plan.latestVersion ?? ''}`,
    `prerelease=${plan.prerelease ? 'true' : 'false'}`,
    `sync_website=${plan.syncWebsite ? 'true' : 'false'}`,
    `dry_run=${plan.dryRun ? 'true' : 'false'}`,
  ];
  fs.appendFileSync(filePath, `${lines.join('\n')}\n`, 'utf8');
}

function runCli() {
  const [subcmd, ...rest] = process.argv.slice(2);
  const args = parseCliArgs(rest);

  if (subcmd === 'plan') {
    const rootDir = args.root || process.cwd();
    const mode = parseMode(args.mode);
    const channel = parseChannel(args.channel);
    const sourceRef = validateSourceRef(mode, channel, args['source-ref']);
    const dryRun = String(args['dry-run'] ?? 'true').toLowerCase() !== 'false';
    const syncWebsite = String(args['sync-website'] ?? 'true').toLowerCase() !== 'false';

    const latestState = readChannelVersionFromDir(rootDir, channel);
    const sourceState = args['skip-git-source'] === 'true'
      ? null
      : readChannelVersionFromGit(rootDir, sourceRef, channel);

    const plan = buildQuickReleasePlan({
      mode,
      channel,
      sourceRef,
      newVersion: args['new-version'],
      newVersionCode: args['new-version-code'] ?? '',
      dryRun,
      confirmRelease: args['confirm-release'] ?? '',
      syncWebsite,
      sourceState,
      latestState,
      latestPublishedVersion: args['latest-published-version'] || null,
      existingTagConflict: args['tag-exists'] === 'true',
    });

    writeGithubOutput(args['github-output'] || process.env.GITHUB_OUTPUT, plan);
    process.stdout.write(`${JSON.stringify(plan, null, 2)}\n`);
    return;
  }

  if (subcmd === 'bump') {
    const rootDir = args.root || process.cwd();
    const touched = applyVersionBump(
      rootDir,
      args.channel,
      args.version,
      args['version-code'],
    );
    process.stdout.write(`${JSON.stringify({ touched }, null, 2)}\n`);
    return;
  }

  if (subcmd === 'check-version-only') {
    const base = args.base;
    const head = args.head || 'HEAD';
    if (!base) {
      throw new Error('check-version-only 需要传入 --base <ref>');
    }
    const filesRaw = execFileSync('git', ['diff', '--name-only', `${base}...${head}`], {
      cwd: args.root || process.cwd(),
      encoding: 'utf8',
    });
    const files = filesRaw.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    const diffByFile = {};
    for (const file of files) {
      if (file === 'CHANGELOG.md') continue;
      diffByFile[file] = execFileSync('git', ['diff', '-U0', `${base}...${head}`, '--', file], {
        cwd: args.root || process.cwd(),
        encoding: 'utf8',
      });
    }
    const result = isVersionMetadataOnlyChange({ files, diffByFile });
    const outPath = args['github-output'] || process.env.GITHUB_OUTPUT;
    if (outPath) {
      fs.appendFileSync(outPath, `version_only=${result.versionOnly ? 'true' : 'false'}\n`, 'utf8');
    }
    process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
    return;
  }

  if (subcmd === 'verify-sums') {
    const sumPath = args.file || path.join(args.dir || '.', 'SHA256SUMS.txt');
    const entries = verifyChecksumsFile(sumPath);
    process.stdout.write(`${JSON.stringify({ file: sumPath, count: entries.length }, null, 2)}\n`);
    return;
  }

  throw new Error('用法: node scripts/lib/quick-release.mjs <plan|bump|verify-sums|check-version-only> [options]');
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  runCli();
}
