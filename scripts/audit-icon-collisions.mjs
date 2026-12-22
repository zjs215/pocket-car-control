#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  ALPHA_MATCH_MAX_AVG,
  ALPHA_MATCH_MIN_GAP,
  ALPHA_SAME_SILHOUETTE_MAX,
  NEAR_MATCH_MAX_AVG,
  NEAR_MATCH_MIN_GAP,
  alphaSilhouetteAverage,
  computeIconDigest16,
  decodeToPixels48,
  encodePngArgb,
  hasLocalizedPremultipliedStrokeSeparation,
  hasLocalizedStrokeSeparation,
  hasUsableAlphaSilhouette,
  premultipliedL1Average,
} from './lib/widget-icon-metrics.mjs';

/**
 * Loads 48x48 icon samples from a .pccsnap.json object (or file).
 */
export function loadIconsFromSnapshot(snapshotObj) {
  const iconsDict = snapshotObj?.icons && typeof snapshotObj.icons === 'object' ? snapshotObj.icons : {};
  const usageByIcon = new Map();
  for (const frame of snapshotObj?.frames ?? []) {
    for (const node of frame?.nodes ?? []) {
      if (node?.iconRef) {
        const list = usageByIcon.get(node.iconRef) ?? [];
        list.push(`${frame.label}:${node.path}${node.id ? `(${node.id})` : ''}`);
        usageByIcon.set(node.iconRef, list);
      }
    }
  }

  const samples = [];
  for (const [iconId, entry] of Object.entries(iconsDict)) {
    if (!entry?.png48) continue;
    const pixels48 = decodeToPixels48(Buffer.from(entry.png48, 'base64'));
    const computedDigest = computeIconDigest16(pixels48);
    const declaredDigest = typeof entry.digest16 === 'string' ? entry.digest16 : '';
    samples.push({
      id: iconId,
      sourceName: (usageByIcon.get(iconId) ?? [iconId]).join(', '),
      actionId: '',
      direction: '',
      mapped: false,
      pixels48,
      digest16: computedDigest,
      declaredDigest16: declaredDigest,
      digestMismatch: Boolean(declaredDigest && declaredDigest !== computedDigest),
    });
  }
  return samples;
}

/**
 * Loads PNG icons from a directory and optionally binds action/direction roles from a BrandPack rules JSON.
 */
export function loadIconsFromDirectory(iconsDir, rulesObj = null) {
  const roleMap = buildRuleIconRoleMap(rulesObj);
  const iconPrefix = rulesObj?.controls?.iconPrefix ?? '';

  const files = fs.readdirSync(iconsDir)
    .filter((f) => f.toLowerCase().endsWith('.png'))
    .sort();

  const samples = [];
  for (const file of files) {
    const rawName = path.basename(file, path.extname(file));
    const fullPath = path.join(iconsDir, file);
    const pixels48 = decodeToPixels48(fs.readFileSync(fullPath));
    const stripped = iconPrefix && rawName.startsWith(iconPrefix)
      ? rawName.slice(iconPrefix.length)
      : rawName;
    const role = roleMap.get(rawName) ?? roleMap.get(stripped) ?? null;

    samples.push({
      id: rawName,
      sourceName: file,
      actionId: role ? role.actionId : '',
      direction: role ? role.direction : '',
      mapped: Boolean(role),
      pixels48,
      digest16: computeIconDigest16(pixels48),
      declaredDigest16: '',
      digestMismatch: false,
    });
  }
  return samples;
}

function buildRuleIconRoleMap(rulesObj) {
  const map = new Map();
  if (!rulesObj) return map;

  const actions = rulesObj?.controls?.actions;
  if (Array.isArray(actions)) {
    for (const act of actions) {
      const id = act.id ?? '';
      for (const key of ['tap', 'open', 'close', 'lock', 'unlock']) {
        if (!Array.isArray(act[key])) continue;
        const dir = key === 'tap' ? (act.direction ?? 'tap') : key;
        for (const iconName of act[key]) {
          map.set(iconName, { actionId: id, direction: dir });
        }
      }
    }
  }

  const ownerButtons = rulesObj?.ownerButtons;
  if (ownerButtons && typeof ownerButtons === 'object') {
    for (const [roleKey, list] of Object.entries(ownerButtons)) {
      if (!Array.isArray(list) || roleKey === 'slots' || roleKey === 'refresh') continue;
      for (const iconName of list) {
        map.set(iconName, { actionId: roleKey, direction: roleKey });
      }
    }
  }
  return map;
}

/**
 * Runs pairwise 48x48 premultiplied-alpha L1 and vector silhouette collision checks
 * matching Android WidgetIcons.nearMatch and WidgetIcons.alphaMatchForPixels.
 */
export function auditIconSamples(samples) {
  const pairs = [];
  const findings = [];

  for (const s of samples) {
    if (s.digestMismatch) {
      findings.push({
        severity: 'ERROR',
        code: 'DIGEST16_MISMATCH',
        icons: [s.id],
        message: `图标 ${s.id} 的声明摘要 (${s.declaredDigest16}) 与实际 48x48 像素计算结果 (${s.digest16}) 不一致`,
      });
    }
  }

  for (let i = 0; i < samples.length; i++) {
    for (let j = i + 1; j < samples.length; j++) {
      const a = samples[i];
      const b = samples[j];
      const l1 = Number(premultipliedL1Average(a.pixels48, b.pixels48).toFixed(2));
      const alphaRaw = alphaSilhouetteAverage(a.pixels48, b.pixels48);
      const alpha = Number.isFinite(alphaRaw) ? Number(alphaRaw.toFixed(2)) : null;

      const bothHaveRoles = Boolean(a.actionId || b.actionId);
      const sameMatchTarget = Boolean(
        a.actionId && b.actionId && a.actionId === b.actionId && a.direction === b.direction
      );
      const isDedicatedLockUnlockPair =
        (a.actionId === 'lock' && b.actionId === 'unlock') ||
        (a.actionId === 'unlock' && b.actionId === 'lock');
      const sameActionOppositeDir = Boolean(
        a.actionId && b.actionId &&
        ((a.actionId === b.actionId && a.direction !== b.direction) || isDedicatedLockUnlockPair)
      );

      pairs.push({
        iconA: a.id,
        iconB: b.id,
        roleA: formatRole(a),
        roleB: formatRole(b),
        premultipliedL1: l1,
        alphaSilhouetteL1: alpha,
      });

      if (sameMatchTarget) {
        continue;
      }

      // Skip complaining when neither icon is mapped to a rule yet, unless they are near-identical duplicates in a snapshot.
      if (!bothHaveRoles) {
        if (l1 <= NEAR_MATCH_MAX_AVG) {
          findings.push({
            severity: 'INFO',
            code: 'SNAPSHOT_NEAR_DUPLICATE',
            icons: [a.id, b.id],
            premultipliedL1: l1,
            alphaSilhouetteL1: alpha,
            message: `快照图标 ${a.id} 与 ${b.id} 预乘像素距离仅 ${l1}（≤ ${NEAR_MATCH_MAX_AVG}），疑似同一状态图标或微小缩放重绘`,
          });
        }
        continue;
      }

      const bothMapped = Boolean(a.actionId && b.actionId);
      const localizedStrokeOk =
        (sameActionOppositeDir && hasLocalizedStrokeSeparation(a.pixels48, b.pixels48)) ||
        (bothMapped && hasLocalizedPremultipliedStrokeSeparation(a.pixels48, b.pixels48));

      // At least one icon is mapped to an action, and the two icons do NOT represent the exact same Match target.
      if (l1 <= NEAR_MATCH_MAX_AVG) {
        if (localizedStrokeOk) {
          findings.push({
            severity: 'INFO',
            code: 'LOCALIZED_STROKE_SEPARATED',
            icons: [a.id, b.id],
            premultipliedL1: l1,
            alphaSilhouetteL1: alpha,
            message: `同动作正反图标局部笔画可消歧：${a.id} [${formatRole(a)}] 与 ${b.id} [${formatRole(b)}] 共享主体但具备清晰局部笔画差异（预乘 L1=${l1}），由 WidgetIcons.localizedStrokeSeparated 消歧`,
          });
        } else {
          findings.push({
            severity: 'CRITICAL',
            code: 'CRITICAL_NEAR_COLLISION',
            icons: [a.id, b.id],
            premultipliedL1: l1,
            alphaSilhouetteL1: alpha,
            message: `严重近似碰撞：${a.id} [${formatRole(a)}] 与 ${b.id} [${formatRole(b)}] 预乘 L1 距离为 ${l1}（≤ nearMatch 命中上限 ${NEAR_MATCH_MAX_AVG}，低于 ${NEAR_MATCH_MIN_GAP} 安全间隔），存在跨动作误识别风险，必须排除或改用精确匹配`,
          });
        }
      } else if (l1 < NEAR_MATCH_MAX_AVG + NEAR_MATCH_MIN_GAP && !localizedStrokeOk) {
        findings.push({
          severity: 'WARNING',
          code: 'LOW_NEAR_SEPARATION',
          icons: [a.id, b.id],
          premultipliedL1: l1,
          alphaSilhouetteL1: alpha,
          message: `分离度偏低：${a.id} [${formatRole(a)}] 与 ${b.id} [${formatRole(b)}] 预乘 L1 距离为 ${l1}（< 推荐余量 ${(NEAR_MATCH_MAX_AVG + NEAR_MATCH_MIN_GAP).toFixed(1)}），缩放抗锯齿时可能触发次优间距 < ${NEAR_MATCH_MIN_GAP} 拒识`,
        });
      }

      if (alpha !== null) {
        if (sameActionOppositeDir && alpha <= ALPHA_SAME_SILHOUETTE_MAX) {
          findings.push({
            severity: l1 >= 11.0 ? 'INFO' : 'WARNING',
            code: 'REQUIRES_ACTIVE_SLOT_OR_RGB',
            icons: [a.id, b.id],
            premultipliedL1: l1,
            alphaSilhouetteL1: alpha,
            message: `同动作开关共享透明轮廓：${a.id} 与 ${b.id} [${a.actionId}] Alpha 轮廓差仅 ${alpha}（≤ ${ALPHA_SAME_SILHOUETTE_MAX}）；若官方按昼夜 XML 着色，需配置 slots[].activeIcon 双槽消歧`,
          });
        } else if (!sameActionOppositeDir && alpha <= ALPHA_MATCH_MAX_AVG) {
          findings.push({
            severity: 'WARNING',
            code: 'ALPHA_SILHOUETTE_COLLISION',
            icons: [a.id, b.id],
            premultipliedL1: l1,
            alphaSilhouetteL1: alpha,
            message: `跨动作轮廓碰撞：${a.id} [${formatRole(a)}] 与 ${b.id} [${formatRole(b)}] 48x48 Alpha 轮廓差仅 ${alpha}（≤ ${ALPHA_MATCH_MAX_AVG}），若触发 VectorDrawable alphaMatch 回退将无法安全消歧`,
          });
        }
      }
    }
  }

  const minCrossTargetL1 = computeMinCrossTargetL1(samples);
  const criticalCount = findings.filter((f) => f.severity === 'CRITICAL' || f.severity === 'ERROR').length;
  const warningCount = findings.filter((f) => f.severity === 'WARNING').length;

  return {
    iconCount: samples.length,
    minCrossTargetL1,
    criticalCount,
    warningCount,
    icons: samples.map((s) => ({
      id: s.id,
      source: s.sourceName,
      role: formatRole(s),
      hasAlphaSilhouette: hasUsableAlphaSilhouette(s.pixels48),
      digest16: s.digest16,
    })),
    findings,
    pairs,
  };
}

function computeMinCrossTargetL1(samples) {
  let min = null;
  for (let i = 0; i < samples.length; i++) {
    for (let j = i + 1; j < samples.length; j++) {
      const a = samples[i];
      const b = samples[j];
      if (a.actionId && b.actionId && a.actionId === b.actionId && a.direction === b.direction) {
        continue;
      }
      const d = premultipliedL1Average(a.pixels48, b.pixels48);
      if (min === null || d < min) min = d;
    }
  }
  return min === null ? null : Number(min.toFixed(2));
}

function formatRole(sample) {
  if (!sample.actionId) return 'unassigned/excluded';
  return sample.direction ? `${sample.actionId}:${sample.direction}` : sample.actionId;
}

function parseArgs(argv) {
  const opts = {
    snapshot: '',
    iconsDir: '',
    rules: '',
    extractDir: '',
    jsonOut: '',
    strict: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--snapshot') opts.snapshot = argv[++i] ?? '';
    else if (arg === '--icons-dir') opts.iconsDir = argv[++i] ?? '';
    else if (arg === '--rules') opts.rules = argv[++i] ?? '';
    else if (arg === '--extract-dir') opts.extractDir = argv[++i] ?? '';
    else if (arg === '--json-out') opts.jsonOut = argv[++i] ?? '';
    else if (arg === '--strict') opts.strict = true;
    else if (arg === '--help' || arg === '-h') opts.help = true;
    else throw new Error(`Unknown argument: ${arg}`);
  }
  return opts;
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help || (!opts.snapshot && !opts.iconsDir)) {
    console.log(
      'Usage:\n' +
      '  node scripts/audit-icon-collisions.mjs --snapshot <file.pccsnap.json> [--extract-dir <dir>] [--json-out <report.json>] [--strict]\n' +
      '  node scripts/audit-icon-collisions.mjs --icons-dir <dir> [--rules <brand.json>] [--json-out <report.json>] [--strict]'
    );
    process.exit(opts.help ? 0 : 1);
  }

  let samples = [];
  if (opts.snapshot) {
    const snap = JSON.parse(fs.readFileSync(opts.snapshot, 'utf8'));
    samples = loadIconsFromSnapshot(snap);
  } else {
    const rules = opts.rules ? JSON.parse(fs.readFileSync(opts.rules, 'utf8')) : null;
    samples = loadIconsFromDirectory(opts.iconsDir, rules);
  }

  if (opts.extractDir) {
    fs.mkdirSync(opts.extractDir, { recursive: true });
    for (const s of samples) {
      fs.writeFileSync(path.join(opts.extractDir, `${s.id}.png`), encodePngArgb(s.pixels48));
    }
  }

  const report = auditIconSamples(samples);
  if (opts.jsonOut) {
    fs.mkdirSync(path.dirname(path.resolve(opts.jsonOut)), { recursive: true });
    fs.writeFileSync(opts.jsonOut, JSON.stringify(report, null, 2) + '\n', 'utf8');
  }

  console.log(
    `[Icon Collision Audit] icons=${report.iconCount}, ` +
    `minCrossTargetL1=${report.minCrossTargetL1 ?? 'N/A'}, ` +
    `critical=${report.criticalCount}, warnings=${report.warningCount}`
  );
  for (const f of report.findings) {
    console.log(`  [${f.severity}] ${f.code}: ${f.message}`);
  }

  if (opts.strict && report.criticalCount > 0) {
    process.exit(2);
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main();
}
