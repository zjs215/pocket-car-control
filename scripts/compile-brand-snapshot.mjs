#!/usr/bin/env node
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  auditIconSamples,
  loadIconsFromSnapshot,
} from './audit-icon-collisions.mjs';
import { encodePngArgb } from './lib/widget-icon-metrics.mjs';

const VALID_RES_NAME = /^[a-zA-Z_][a-zA-Z_0-9]{0,79}$/;
const VALID_BRAND_ID = /^[A-Z][A-Z0-9]{1,23}$/;
const RESERVED_BRAND_IDS = new Set(['EXTERNAL', 'GALAXY', 'LYNKCO', 'GEELY', 'ZEEKR']);

const RAW_VIN_RE = /(?<![A-Za-z0-9])(?=[A-HJ-NPR-Z0-9]*[A-HJ-NPR-Z])(?=[A-HJ-NPR-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])/i;
const RAW_PLATE_RE = /[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-HJ-NP-Z][·•\-\s]?[A-HJ-NP-Z0-9]{4,5}[A-HJ-NP-Z0-9挂学警港澳DF]/;
const RAW_PHONE_RE = /(?<!\d)(?:\+?86[-\s]?)?1[3-9]\d{9}(?!\d)/;

/**
 * Merges two separate single-frame .pccsnap.json bundles into one dual-frame snapshot when needed.
 */
export function mergeSnapshots(primarySnap, secondarySnap = null) {
  if (!primarySnap || primarySnap.schema !== 'pcc-widget-snapshot/v1') {
    throw new Error(`Unsupported or missing snapshot schema: ${primarySnap?.schema}`);
  }
  if (!secondarySnap) return structuredClone(primarySnap);
  if (secondarySnap.schema !== 'pcc-widget-snapshot/v1') {
    throw new Error(`Unsupported secondary snapshot schema: ${secondarySnap?.schema}`);
  }

  const merged = structuredClone(primarySnap);
  merged.icons = { ...(primarySnap.icons ?? {}) };
  const iconRemap = new Map();
  let nextIdx = Object.keys(merged.icons).length + 1;

  const iconDedupKey = (val) => (val?.png48 ? `png:${val.png48}` : (val?.digest16 ? `d:${val.digest16}` : ''));
  const existingByKey = new Map();
  for (const [id, val] of Object.entries(merged.icons)) {
    const k = iconDedupKey(val);
    if (k) existingByKey.set(k, id);
  }

  for (const [secId, val] of Object.entries(secondarySnap.icons ?? {})) {
    const k = iconDedupKey(val);
    const matchId = k ? existingByKey.get(k) : null;
    if (matchId) {
      iconRemap.set(secId, matchId);
    } else {
      const assigned = merged.icons[secId] ? `ic_${nextIdx++}` : secId;
      merged.icons[assigned] = structuredClone(val);
      if (k) existingByKey.set(k, assigned);
      iconRemap.set(secId, assigned);
    }
  }

  const frameB = structuredClone((secondarySnap.frames ?? [])[0]);
  if (frameB) {
    frameB.label = 'frame_b';
    for (const node of frameB.nodes ?? []) {
      if (node.iconRef && iconRemap.has(node.iconRef)) {
        node.iconRef = iconRemap.get(node.iconRef);
      }
    }
    merged.frames = [(merged.frames ?? [])[0], frameB].filter(Boolean);
    merged.diff = computeOfflineFrameDiff(merged.frames[0], merged.frames[1]);
  }
  return merged;
}

function computeOfflineFrameDiff(frameA, frameB) {
  if (!frameA || !frameB) return null;
  const firstMap = new Map();
  for (const n of frameA.nodes ?? []) {
    firstMap.set(n.id ? `${n.path}#${n.id}` : `path:${n.path}`, n);
  }
  const valueChanged = [];
  const visibilityChanged = [];
  const iconChanged = [];
  const clickableChanged = [];

  for (const n of frameB.nodes ?? []) {
    const key = n.id ? `${n.path}#${n.id}` : `path:${n.path}`;
    const label = n.id ? `${n.path}(${n.id})` : n.path;
    const prev = firstMap.get(key);
    if (!prev) {
      visibilityChanged.add ? visibilityChanged.push(`${label}: NEW(${n.vis})`) : visibilityChanged.push(`${label}: NEW(${n.vis})`);
      continue;
    }
    if (prev.vis !== n.vis) visibilityChanged.push(`${label}: ${prev.vis} -> ${n.vis}`);
    if (Boolean(prev.click) !== Boolean(n.click)) {
      clickableChanged.push(`${label}: ${Boolean(prev.click)} -> ${Boolean(n.click)}`);
    }
    if ((prev.text ?? '') !== (n.text ?? '') || (prev.desc ?? '') !== (n.desc ?? '')
        || JSON.stringify(prev.progress ?? null) !== JSON.stringify(n.progress ?? null)) {
      valueChanged.push(label);
    }
    if ((prev.digest16 ?? '') !== (n.digest16 ?? '') || (prev.iconRef ?? '') !== (n.iconRef ?? '')) {
      iconChanged.push(label);
    }
  }
  return {
    layoutChanged: (frameA.rootLayout ?? '') !== (frameB.rootLayout ?? ''),
    valueChanged,
    visibilityChanged,
    iconChanged,
    clickableChanged,
  };
}

/**
 * Verifies no raw unredacted VIN, license plate, or phone number exists in snapshot text/desc fields.
 */
export function assertSnapshotRedacted(snapshot) {
  for (const frame of snapshot?.frames ?? []) {
    for (const node of frame?.nodes ?? []) {
      for (const field of ['text', 'desc']) {
        const val = node?.[field];
        if (typeof val !== 'string' || !val) continue;
        if (RAW_VIN_RE.test(val) || RAW_PLATE_RE.test(val) || RAW_PHONE_RE.test(val)) {
          throw new Error(
            `Security block: detected unredacted PII pattern in ${frame.label} node ${node.path} (${field})`
          );
        }
      }
    }
  }
}

/**
 * Compiles a desensitized .pccsnap.json object into a BrandPack Schema 2 JSON draft,
 * 48x48 icon collision report, review notes, and JUnit 4 regression test source.
 */
export function compileBrandSnapshot(snapshot, options = {}) {
  assertSnapshotRedacted(snapshot);
  const frames = snapshot.frames ?? [];
  if (frames.length === 0) {
    throw new Error('Snapshot contains no captured frames');
  }

  const target = snapshot.target ?? {};
  const pkg = sanitizePackageName(target.packageName || options.packageName || 'com.example.carapp');
  const brandId = deriveBrandId(options.id || target.brandId, pkg);
  const brandName = (options.name || brandId).slice(0, 24);
  const packVersion = Number(options.version || 1);
  const minPhoneVersionCode = Number(options.minPhoneVersionCode || 183);
  const officialVersion = Math.max(1, Number(target.officialVersionCode || 1));
  const officialVersionName = sanitizeVersionName(target.officialVersionName || '1.0.0');
  const provider = normalizeProviderClass(pkg, target.provider || `${pkg}.WidgetProvider`);

  const reviewNotes = [];
  let certificate = (target.certificateSha256 || '').toLowerCase();
  if (!/^[a-f0-9]{64}$/.test(certificate)) {
    certificate = '0'.repeat(64);
    reviewNotes.push('快照未包含有效的 64 位官方签名证书 SHA-256，已填入全 0 占位符，签发前需替换为真实证书指纹。');
  }

  const iconSha256 = /^[a-f0-9]{64}$/.test(options.iconSha256 || '')
    ? options.iconSha256.toLowerCase()
    : '0'.repeat(64);
  if (iconSha256 === '0'.repeat(64)) {
    reviewNotes.push(`请在 brand-packs/assets/${brandId.toLowerCase()}/v${packVersion}/icon.webp 放置 256x256 品牌图标并更新 icon.sha256。`);
  }

  const primaryFrame = frames[0];
  const secondaryFrame = frames[1] ?? null;
  const primaryLayout = validRes(primaryFrame.rootLayout) || validRes(target.initialLayout) || 'widget_layout_4x2';
  let alternateLayout = '';
  if (secondaryFrame && validRes(secondaryFrame.rootLayout) && secondaryFrame.rootLayout !== primaryLayout) {
    alternateLayout = secondaryFrame.rootLayout;
  }

  // Merge node catalog across frames while keeping visibility/text/bounds from primary (and diff cues).
  const catalog = buildUnifiedNodeCatalog(frames, snapshot.diff);

  // 1. Classify unavailable / login / noCar gates (often GONE in logged-in snapshots!).
  const { loginId, noCarIds } = pickGateFields(catalog, reviewNotes);

  // 2. Classify range, SOC%, fuel, and progress bars.
  const energy = pickEnergyFields(catalog, reviewNotes);

  // 3. Classify refresh timestamp, charge tip, motion status, and vehicleName.
  const timeInfo = pickTimeField(catalog, reviewNotes);
  const { motionId, chargeIds } = pickStatusFields(catalog, new Set([
    loginId, ...noCarIds, ...timeInfo.timeIds,
    energy.total, energy.totalUnit, energy.totalLabel, energy.electric, energy.battery, energy.fuel,
  ]), reviewNotes);

  const vehicleNameId = pickVehicleNameField(catalog, new Set([
    loginId, ...noCarIds, ...timeInfo.timeIds, motionId, ...chargeIds,
    energy.total, energy.totalUnit, energy.totalLabel, energy.electric, energy.battery, energy.fuel,
  ]));

  // 4. Classify controls: vehicleContainer, slots (3..5 bottom/grid buttons), refresh, settings, loading.
  const controlsDraft = pickControlsProfile(
    catalog,
    primaryLayout,
    alternateLayout,
    { loginId, noCarIds, timeIds: timeInfo.timeIds, timePrecision: timeInfo.timePrecision },
    snapshot,
    reviewNotes
  );

  // 5. Audit 48x48 snapshot icons for nearMatch / alphaMatch collisions.
  const iconSamples = loadIconsFromSnapshot(snapshot);
  const iconAudit = auditIconSamples(iconSamples);
  for (const finding of iconAudit.findings) {
    if (finding.severity === 'CRITICAL' || finding.severity === 'ERROR' || finding.severity === 'WARNING') {
      reviewNotes.push(`[图标预审 ${finding.severity}] ${finding.message}`);
    }
  }

  // Assemble Schema 2 BrandPack JSON strictly conforming to BrandPack.java & LiAuto.java rules.
  const fields = {};
  if (vehicleNameId) fields.vehicleName = vehicleNameId;
  fields.login = loginId;
  if (noCarIds.length === 1) fields.noCar = noCarIds[0];
  else if (noCarIds.length > 1) fields.noCar = noCarIds.slice(0, 16);

  if (energy.total) fields.total = energy.total;
  if (energy.totalUnit) fields.totalUnit = energy.totalUnit;
  if (energy.totalLabel) fields.totalLabel = energy.totalLabel;
  if (energy.electric) fields.electric = energy.electric;
  if (energy.battery) fields.battery = energy.battery;
  if (energy.electricBars.length > 0) fields.electricBars = energy.electricBars.slice(0, 16);
  if (energy.fuel) fields.fuel = energy.fuel;
  if (energy.fuelBars.length > 0) fields.fuelBars = energy.fuelBars.slice(0, 16);
  if (chargeIds.length === 1) fields.charge = chargeIds[0];
  else if (chargeIds.length > 1) fields.charge = chargeIds.slice(0, 16);
  fields.motion = motionId;
  fields.time = timeInfo.timeIds.length === 1 ? timeInfo.timeIds[0] : timeInfo.timeIds.slice(0, 16);

  const rulesJson = {
    schema: 2,
    id: brandId,
    name: brandName,
    version: packVersion,
    minPhoneVersionCode,
    officialVersionName,
    packageName: pkg,
    provider,
    officialVersion,
    certificate,
    layout: primaryLayout,
    icon: {
      path: `${brandId.toLowerCase()}/v${packVersion}/icon.webp`,
      sha256: iconSha256,
    },
    changeNotes: `新增${brandName} 4x2 车控小组件试装适配草案（由端侧脱敏快照自动编译生成，待核对车控动作图标语义）。`,
    fields,
    controls: controlsDraft,
  };

  const junitSource = generateJunitTestSource(rulesJson, timeInfo.sampleTimestamp);

  return {
    brandId,
    slug: brandId.toLowerCase(),
    rulesJson,
    iconAudit,
    iconSamples,
    reviewNotes,
    junitClassName: `${toPascalCase(brandId)}BrandPackDraftTest`,
    junitSource,
  };
}

function buildUnifiedNodeCatalog(frames, diff) {
  const changedValueSet = new Set(diff?.valueChanged ?? []);
  const changedVisSet = new Set((diff?.visibilityChanged ?? []).map((s) => s.split(':')[0].trim()));
  const changedIconSet = new Set(diff?.iconChanged ?? []);

  const byId = new Map();
  const allNodes = [];

  for (const frame of frames) {
    for (const n of frame.nodes ?? []) {
      const id = validRes(n.id);
      const label = n.id ? `${n.path}(${n.id})` : n.path;
      const entry = {
        frameLabel: frame.label,
        path: n.path ?? '0',
        depth: (n.path ?? '0').split('/').length - 1,
        cls: n.cls ?? 'View',
        id,
        vis: n.vis ?? 'V',
        click: Boolean(n.click),
        bounds: Array.isArray(n.bounds) && n.bounds.length === 4 ? n.bounds : null,
        text: n.text ?? '',
        desc: n.desc ?? '',
        progress: n.progress ?? null,
        iconRef: n.iconRef ?? '',
        digest16: n.digest16 ?? '',
        imageSkipped: n.imageSkipped ?? '',
        hints: Array.isArray(n.hints) ? n.hints : [],
        diffValueChanged: changedValueSet.has(label),
        diffVisChanged: changedVisSet.has(label),
        diffIconChanged: changedIconSet.has(label),
      };
      allNodes.push(entry);
      if (id && !byId.has(id)) {
        byId.set(id, entry);
      } else if (id && byId.get(id).vis !== 'V' && entry.vis === 'V') {
        byId.set(id, entry);
      }
    }
  }
  return { allNodes, uniqueById: Array.from(byId.values()) };
}

function pickGateFields(catalog, reviewNotes) {
  let bestLogin = null;
  let bestLoginScore = 0;
  const noCarCandidates = [];

  for (const n of catalog.uniqueById) {
    const idL = n.id.toLowerCase();
    const txt = `${n.text} ${n.desc}`;

    let loginScore = 0;
    if (/no_?login|unlogin|not_?login|login_?layout|login_?tip|login_?btn|empty_tip/.test(idL)) loginScore += 80;
    else if (idL.includes('login')) loginScore += 55;
    if (/未登录|请登录|去登录|登录失效|登录已失效/.test(txt)) loginScore += 70;
    if (n.vis === 'G' || n.vis === 'I') loginScore += 15; // Logged-in snapshot usually hides login overlay!

    if (loginScore > bestLoginScore) {
      bestLoginScore = loginScore;
      bestLogin = n.id;
    }

    let noCarScore = 0;
    if (/no_?car|no_?card|no_?vehicle|visitor|modify_?mode|cannot_?control|default_?view|unbind/.test(idL)) {
      noCarScore += 80;
    }
    if (/无车辆|暂无车辆|无可用车辆|未绑定|未选择车辆|开启.*之旅|维修中|车型适配中|关闭数据分享|今日热门/.test(txt)) {
      noCarScore += 70;
    }
    if (noCarScore >= 60) {
      noCarCandidates.push({ id: n.id, score: noCarScore });
    }
  }

  noCarCandidates.sort((a, b) => b.score - a.score);
  const noCarIds = noCarCandidates.map((c) => c.id).filter((id) => id !== bestLogin);

  if (!bestLogin) {
    if (noCarIds.length > 0) {
      bestLogin = noCarIds.shift();
      reviewNotes.push(`未检出独立未登录视图 ID，暂将覆盖层 ${bestLogin} 作为 fields.login，请核对未登录态布局。`);
    } else {
      bestLogin = 'todo_login_overlay';
      reviewNotes.push('快照中未发现隐藏的未登录/无车覆盖层 ID，已填入占位 fields.login = "todo_login_overlay"，请在退出登录态补采一帧核对。');
    }
  }

  return { loginId: bestLogin, noCarIds };
}

function pickEnergyFields(catalog, reviewNotes) {
  const electricBars = [];
  const fuelBars = [];
  let bestTotal = null;
  let bestTotalScore = 0;
  let bestTotalUnit = '';
  let bestTotalLabel = '';
  let bestElectric = null;
  let bestElectricScore = 0;
  let bestBattery = null;
  let bestBatteryScore = 0;
  let bestFuel = null;
  let bestFuelScore = 0;

  for (const n of catalog.uniqueById) {
    const idL = n.id.toLowerCase();
    const txt = n.text;

    if (n.cls === 'ProgressBar' || n.progress) {
      const isIndet = Boolean(n.progress?.indeterminate);
      const isSlotPb = /slot|item_pb|car_pb|cmd|loading|refresh/.test(idL);
      if (!isIndet && !isSlotPb) {
        if (/oil|fuel|gas/.test(idL)) fuelBars.push(n.id);
        else if (/ev|elc|elec|soc|bat|power|energy/.test(idL) || (n.progress?.max ?? 0) >= 100) {
          electricBars.push(n.id);
        }
      }
      continue;
    }

    if (n.cls !== 'TextView') continue;

    // Combined / total range vs electric range vs fuel range vs battery %
    const hasNumKm = /<(?:NUM|DEC):[^>]+>\s*km/i.test(txt) || (/<(?:NUM|DEC):/.test(txt) && /km|mileage|range/.test(idL));
    const hasPureNum = /^<(?:NUM|DEC):[^>]+>$/.test(txt.trim());
    const hasPct = /<(?:NUM|DEC):[^>]+>\s*%/.test(txt) || txt.trim() === '--%';

    if (/oil|fuel|gas/.test(idL) && (hasNumKm || hasPureNum || hasPct)) {
      const score = 70 + (n.vis === 'V' ? 20 : 0);
      if (score > bestFuelScore) {
        bestFuelScore = score;
        bestFuel = n.id;
      }
      continue;
    }

    if (hasPct || (/soc|elc_unit|battery_pct|bat_percent|tv_soc|power_percent/.test(idL) && (hasPct || hasPureNum))) {
      const score = (hasPct ? 85 : 65) + (/soc|elc|bat/.test(idL) ? 20 : 0) + (n.vis === 'V' ? 15 : 0);
      if (score > bestBatteryScore) {
        bestBatteryScore = score;
        bestBattery = n.id;
      }
      continue;
    }

    if (/ev_range|electric|elc_km|pure_km|ev_km|state_text_1/.test(idL) && (hasNumKm || hasPureNum)) {
      const score = 85 + (n.vis === 'V' ? 15 : 0);
      if (score > bestElectricScore) {
        bestElectricScore = score;
        bestElectric = n.id;
      }
      continue;
    }

    if ((hasNumKm || (hasPureNum && /km|range|total|endurance|mileage/.test(idL))) && !/time|update/.test(idL)) {
      const isTotalHint = /total|comp|all|tv_km$/.test(idL);
      if (isTotalHint) {
        const score = 80 + (n.vis === 'V' ? 15 : 0);
        if (score > bestTotalScore) {
          bestTotalScore = score;
          bestTotal = n.id;
        }
      } else {
        const score = 75 + (n.vis === 'V' ? 15 : 0);
        if (score > bestElectricScore) {
          bestElectricScore = score;
          bestElectric = n.id;
        }
      }
    }

    if (txt.trim().toLowerCase() === 'km' && /unit|km_d/.test(idL)) {
      bestTotalUnit = n.id;
    }
    if (/综合续航|总续航|可续航|^续航$/.test(txt.trim())) {
      bestTotalLabel = n.id;
    }
  }

  if (!bestElectric && !bestTotal && !bestFuel) {
    // Fallback: pick any visible numeric TextView or emit todo placeholder so BrandPack.parse stays valid.
    const fallbackNum = catalog.uniqueById.find((n) => n.cls === 'TextView' && /<NUM:/.test(n.text));
    bestElectric = fallbackNum ? fallbackNum.id : 'todo_range_text';
    reviewNotes.push(`未能确定明确续航字段，已暂映射 fields.electric = "${bestElectric}"，请核对纯电/综合续航节点。`);
  }

  return {
    total: bestTotal ?? '',
    totalUnit: bestTotal ? bestTotalUnit : '',
    totalLabel: bestTotal ? bestTotalLabel : '',
    electric: bestElectric ?? '',
    battery: bestBattery ?? '',
    electricBars,
    fuel: bestFuel ?? '',
    fuelBars,
  };
}

function pickTimeField(catalog, reviewNotes) {
  const candidates = [];
  let timePrecision = 'minute';
  let sampleTimestamp = '更新于：09:30';

  for (const n of catalog.uniqueById) {
    if (n.cls !== 'TextView' && !/chronometer|time/.test(n.id.toLowerCase())) continue;
    const idL = n.id.toLowerCase();
    const txt = n.text;
    let score = 0;

    if (/<HH:MM:SS>/.test(txt)) {
      score += 95;
      timePrecision = 'second';
      sampleTimestamp = '12-18 09:30:15';
    } else if (/<HH:MM>/.test(txt)) {
      score += 90;
      if (txt.includes('更新于：')) sampleTimestamp = '更新于：09:30';
      else if (txt.includes('Updated on')) sampleTimestamp = 'Updated on 09:30';
      else if (txt.includes('<MM-DD>')) sampleTimestamp = '12-18 09:30';
    }
    if (/分钟前|小时前|刚刚|更新于|更新时间|Updated|just now/i.test(txt)) score += 75;
    if (/refresh_time|update_time|chronometer|tv_time|widget.*time/.test(idL)) score += 60;
    else if (idL.includes('time')) score += 35;
    if (n.diffValueChanged) score += 45;
    if (n.vis === 'V') score += 10;

    if (score >= 45) {
      candidates.push({ id: n.id, score });
    }
  }

  candidates.sort((a, b) => b.score - a.score);
  const timeIds = candidates.slice(0, 2).map((c) => c.id);
  if (timeIds.length === 0) {
    timeIds.push('todo_refresh_time');
    reviewNotes.push('未检出带时间戳或相对时间的 TextView，已填入占位 fields.time = "todo_refresh_time"。');
  }
  return { timeIds, timePrecision, sampleTimestamp };
}

function pickStatusFields(catalog, excludedIds, reviewNotes) {
  let bestMotion = '';
  let bestMotionScore = 0;
  const chargeIds = [];

  for (const n of catalog.uniqueById) {
    if (excludedIds.has(n.id) || n.cls !== 'TextView') continue;
    const idL = n.id.toLowerCase();
    const txt = n.text;

    if (/充电|充满|插枪/.test(txt) || /charge/.test(idL)) {
      chargeIds.push(n.id);
    }

    let motionScore = 0;
    if (/已锁|未锁|车锁|驻车|停放|休眠|在线|车窗|守卫|哨兵|充电/.test(txt)) motionScore += 80;
    if (/status|state|motion|tip|alarm|lock_state/.test(idL)) motionScore += 65;
    if (n.vis === 'V') motionScore += 15;

    if (motionScore > bestMotionScore) {
      bestMotionScore = motionScore;
      bestMotion = n.id;
    }
  }

  if (!bestMotion) {
    bestMotion = chargeIds[0] || 'todo_status_text';
    if (bestMotion === 'todo_status_text') {
      reviewNotes.push('未检出明确车辆状态提示字段，已填入占位 fields.motion = "todo_status_text"。');
    }
  }
  const filteredCharge = chargeIds.filter((id) => id !== bestMotion);
  return { motionId: bestMotion, chargeIds: filteredCharge };
}

function pickVehicleNameField(catalog, excludedIds) {
  let best = '';
  let bestScore = 0;
  for (const n of catalog.uniqueById) {
    if (excludedIds.has(n.id) || n.cls !== 'TextView') continue;
    const idL = n.id.toLowerCase();
    let score = 0;
    if (/car_name|vehicle_name|model_name|car_model|widget.*name|tv_name/.test(idL)) score += 85;
    else if (idL.includes('name')) score += 45;
    if (/<PLATE>|<CN:\d+>/.test(n.text) && !/%|km/.test(n.text)) score += 35;
    if (n.bounds && n.bounds[1] < 380) score += 20; // Top third of card
    if (n.vis === 'V') score += 10;

    if (score >= 60 && score > bestScore) {
      bestScore = score;
      best = n.id;
    }
  }
  return best;
}

function pickControlsProfile(catalog, primaryLayout, alternateLayout, meta, snapshot, reviewNotes) {
  const allNodes = catalog.allNodes.filter((n) => n.frameLabel === (snapshot.frames[0]?.label ?? 'frame_a'));
  const byPath = new Map(allNodes.map((n) => [n.path, n]));

  // 1. Discover control button slots (containers with child ImageViews, or direct clickable ImageViews).
  const candidateSlots = [];
  for (const node of allNodes) {
    if (!node.id || !node.click) continue;
    const idL = node.id.toLowerCase();
    if (/refresh|setting|edit|config|time|login|nocar|no_car/.test(idL)) continue;

    // Collect descendant ImageViews and ProgressBars under this clickable node.
    const prefix = `${node.path}/`;
    const childIcons = allNodes.filter(
      (c) => (c.path === node.path || c.path.startsWith(prefix)) && c.cls === 'ImageView' && c.id && !c.imageSkipped
    );
    const childBars = allNodes.filter(
      (c) => c.path.startsWith(prefix) && (c.cls === 'ProgressBar' || c.progress) && c.id
    );

    if (node.cls === 'ImageView' && !node.imageSkipped) {
      candidateSlots.push({
        container: node.id,
        icon: node.id,
        activeIcon: '',
        progress: findSiblingProgressBar(node, allNodes, byPath),
        x: node.bounds ? node.bounds[0] : 9999,
        y: node.bounds ? node.bounds[1] : 9999,
        iconRef: node.iconRef,
        diffIconChanged: node.diffIconChanged,
      });
    } else if (childIcons.length >= 1 && childIcons.length <= 3) {
      // Check if there is a primary icon + active/on overlay icon (like NIO id_cmd_btn_0 & id_cmd_btn_on_0).
      const activeIdx = childIcons.findIndex((ic) => /(?:^|_)on(?:_|\d|$)|active|_sel(?:_|\d|$)/.test(ic.id.toLowerCase()));
      let mainIcon = childIcons[0];
      let activeIcon = '';
      if (childIcons.length === 2 && activeIdx >= 0) {
        activeIcon = childIcons[activeIdx].id;
        mainIcon = childIcons[activeIdx === 0 ? 1 : 0];
      }
      candidateSlots.push({
        container: node.id,
        icon: mainIcon.id,
        activeIcon: activeIcon !== mainIcon.id ? activeIcon : '',
        progress: childBars[0]?.id || findSiblingProgressBar(node, allNodes, byPath),
        x: node.bounds ? node.bounds[0] : (mainIcon.bounds ? mainIcon.bounds[0] : 9999),
        y: node.bounds ? node.bounds[1] : 9999,
        iconRef: mainIcon.iconRef,
        diffIconChanged: mainIcon.diffIconChanged,
      });
    }
  }

  // Deduplicate and sort left-to-right (or by trailing slot index).
  const seenContainers = new Set();
  const seenIcons = new Set();
  const uniqueSlots = [];
  candidateSlots.sort((a, b) => a.x - b.x || a.container.localeCompare(b.container));
  for (const s of candidateSlots) {
    if (seenContainers.has(s.container) || seenIcons.has(s.icon)) continue;
    if (s.activeIcon && seenIcons.has(s.activeIcon)) continue;
    seenContainers.add(s.container);
    seenIcons.add(s.icon);
    if (s.activeIcon) seenIcons.add(s.activeIcon);
    uniqueSlots.push(s);
    if (uniqueSlots.length >= 6) break;
  }

  // 1b. Discover AdapterView (GridView / ListView / StackView) collection slots when static slots are absent.
  if (uniqueSlots.length === 0) {
    const adapterViews = allNodes.filter(
      (n) => n.id && /GridView|ListView|StackView|AdapterView/.test(n.cls)
    );
    for (const av of adapterViews) {
      const avPrefix = `${av.path}/`;
      const directItems = allNodes
        .filter((c) => c.path.startsWith(avPrefix) && c.path.slice(avPrefix.length).indexOf('/') === -1)
        .sort((a, b) => Number(a.path.slice(avPrefix.length)) - Number(b.path.slice(avPrefix.length)));
      for (let itemIdx = 0; itemIdx < directItems.length && uniqueSlots.length < 8; itemIdx++) {
        const itemHost = directItems[itemIdx];
        const itemPrefix = `${itemHost.path}/`;
        const itemSubtree = allNodes.filter((c) => c.path === itemHost.path || c.path.startsWith(itemPrefix));
        const itemIcons = itemSubtree.filter((c) => c.cls === 'ImageView' && c.id && !c.imageSkipped);
        if (itemIcons.length === 0) continue;
        const itemContainerNode = itemSubtree.find((c) => c.id && c.cls !== 'ImageView' && c.cls !== 'ProgressBar');
        const itemBars = itemSubtree.filter((c) => (c.cls === 'ProgressBar' || c.progress) && c.id);
        const mainIcon = itemIcons[0];
        uniqueSlots.push({
          collection: av.id,
          index: itemIdx,
          container: itemContainerNode ? itemContainerNode.id : mainIcon.id,
          icon: mainIcon.id,
          activeIcon: '',
          progress: itemBars[0]?.id || '',
          iconRef: mainIcon.iconRef,
          diffIconChanged: mainIcon.diffIconChanged,
        });
      }
      if (uniqueSlots.length > 0) {
        seenContainers.add(av.id);
        break;
      }
    }
  }

  if (uniqueSlots.length === 0) {
    reviewNotes.push('未在当前帧检出可点击的车控图标槽位，已生成 4 个占位槽位，请确认官方小组件是否处于已登录车主态。');
    for (let i = 1; i <= 4; i++) {
      uniqueSlots.push({
        container: `todo_slot_${i}`,
        icon: `todo_slot_icon_${i}`,
        activeIcon: '',
        progress: '',
      });
    }
  }

  // 2. Pick vehicleContainer: top-level visible ViewGroup with a valid ID that isn't a slot or gate overlay.
  const excludedContainers = new Set([
    meta.loginId,
    ...meta.noCarIds,
    ...uniqueSlots.map((s) => s.container),
  ]);
  const rootGroups = allNodes.filter(
    (n) => n.id && n.vis === 'V' && !excludedContainers.has(n.id)
      && !/TextView|ImageView|ProgressBar/.test(n.cls)
  );
  rootGroups.sort((a, b) => a.depth - b.depth);
  const vehicleContainer = rootGroups[0]?.id || uniqueSlots[0].container;

  // 3. Pick settings, refresh, and loading views.
  const settingsViews = [];
  const refreshViews = [];
  const loadingViews = [];

  for (const n of catalog.uniqueById) {
    if (seenContainers.has(n.id) || seenIcons.has(n.id)) continue;
    const idL = n.id.toLowerCase();
    if (n.click && /setting|edit|config/.test(idL) && settingsViews.length < 4) {
      settingsViews.push(n.id);
    }
    if (n.click && (/refresh|reload|update|fr_sx|iv_sx/.test(idL) || meta.timeIds.includes(n.id))
        && refreshViews.length < 6) {
      refreshViews.push(n.id);
    }
    if ((n.cls === 'ProgressBar' || n.progress)
        && (Boolean(n.progress?.indeterminate) || /loading|refresh/.test(idL))
        && !uniqueSlots.some((s) => s.progress === n.id)
        && loadingViews.length < 6) {
      loadingViews.push(n.id);
    }
  }
  for (const tid of meta.timeIds) {
    if (validRes(tid) && !tid.startsWith('todo_') && !refreshViews.includes(tid) && refreshViews.length < 6) {
      refreshViews.push(tid);
    }
  }
  if (refreshViews.length === 0) {
    refreshViews.push(meta.timeIds[0]);
  }

  // 4. Build valid Schema 2 controls object (omitting empty optional keys per LiAuto.java).
  const slotsJson = uniqueSlots.map((s) => {
    const item = {};
    if (s.collection !== undefined) {
      item.collection = s.collection;
      item.index = s.index;
    }
    item.container = s.container;
    item.icon = s.icon;
    if (s.progress) item.progress = s.progress;
    if (s.activeIcon) item.activeIcon = s.activeIcon;
    return item;
  });

  // Seed default placeholder action mappings tied to captured iconRefs so BrandPack.parse succeeds immediately.
  const defaultActions = buildStarterActions(uniqueSlots, snapshot, reviewNotes);

  const controls = {
    profile: 'icon_buttons',
    vehicleContainer,
  };
  if (alternateLayout) {
    controls.alternateLayout = alternateLayout;
  }
  if (settingsViews.length === 1) controls.settings = settingsViews[0];
  else if (settingsViews.length > 1) controls.settings = settingsViews;
  controls.refresh = refreshViews.length === 1 ? refreshViews[0] : refreshViews;
  controls.iconPrefix = 'ic_widget_';
  controls.timePrecision = meta.timePrecision;
  if (loadingViews.length > 0) {
    controls.loading = loadingViews;
  }
  controls.slots = slotsJson;
  controls.actions = defaultActions;

  return controls;
}

function findSiblingProgressBar(slotNode, allNodes, byPath) {
  const lastSlash = slotNode.path.lastIndexOf('/');
  if (lastSlash <= 0) return '';
  const parentPath = slotNode.path.slice(0, lastSlash);
  const parent = byPath.get(parentPath);
  if (!parent || /LinearLayout/.test(parent.cls)) return '';
  const siblingPrefix = `${parentPath}/`;
  const sib = allNodes.find(
    (c) => c.path.startsWith(siblingPrefix)
      && c.path.slice(siblingPrefix.length).indexOf('/') === -1
      && (c.cls === 'ProgressBar' || c.progress)
      && c.id
  );
  return sib ? sib.id : '';
}

function buildStarterActions(slots, snapshot, reviewNotes) {
  reviewNotes.push(
    '车控图标资源名需对照官方 APK drawable 名称（或后续 Schema 3 digest16 像素摘要）核对替换：当前已按采集槽位数生成可编译的闭锁/空调/后备箱/寻车草案模板。'
  );
  const templates = [
    { id: 'lock', label: '车锁', unlock: ['todo_lock_closed'], lock: ['todo_lock_opened'] },
    { id: 'climate', label: '空调', open: ['todo_air_off'], close: ['todo_air_on'] },
    { id: 'trunk', label: '后备箱', open: ['todo_trunk_off'], close: ['todo_trunk_on'] },
    { id: 'find', label: '寻车', tap: ['todo_find_car'] },
  ];
  return templates.slice(0, Math.max(1, Math.min(4, slots.length)));
}

function generateJunitTestSource(rules, sampleTimestamp) {
  const className = `${toPascalCase(rules.id)}BrandPackDraftTest`;
  const slug = rules.id.toLowerCase();
  const rangeField = rules.fields.total || rules.fields.electric || rules.fields.fuel;
  const expectsTotal = Boolean(rules.fields.total);
  const batteryLine = rules.fields.battery ? `        texts.put("${rules.fields.battery}", "82%");\n` : '';
  const barId = rules.fields.electricBars?.[0] || rules.fields.fuelBars?.[0] || '';
  const barLine = barId ? `        bars.put("${barId}", 82);\n` : '';
  const timeField = Array.isArray(rules.fields.time) ? rules.fields.time[0] : rules.fields.time;
  const noCarField = Array.isArray(rules.fields.noCar) ? rules.fields.noCar[0] : (rules.fields.noCar || '');
  const vehicleLine = rules.fields.vehicleName
    ? `        texts.put("${rules.fields.vehicleName}", "测试车辆");\n`
    : '';

  return `package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ${className} {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path draftJsonPath() {
        return List.of("../../brand-packs/${slug}.json", "../brand-packs/${slug}.json", "brand-packs/${slug}.json")
                .stream().map(Path::of).filter(Files::isRegularFile).findFirst().orElseThrow();
    }

    @Test
    public void parsesGeneratedSchema2RulesAndReadsLoggedInTelemetry() throws Exception {
        JSONObject raw = new JSONObject(Files.readString(draftJsonPath(), StandardCharsets.UTF_8));
        BrandPack pack = BrandPack.parse(raw);
        assertEquals("${rules.id}", pack.id());
        assertEquals("${rules.packageName}", pack.packageName());
        assertEquals("${rules.layout}", pack.layout());
        assertNotNull(pack.controls());
        assertTrue(pack.controls().isIconButtons());

        long now = LocalDateTime.of(2026, 12, 18, 10, 0, 0).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("${rules.controls.vehicleContainer}"));
        Map<String, Integer> bars = new HashMap<>();
${vehicleLine}        texts.put("${rangeField}", "460 km");
${batteryLine}        texts.put("${rules.fields.motion}", "已锁车");
        texts.put("${timeField}", "${sampleTimestamp}");
${barLine}
        VehicleStatus status = pack.read(
                k -> texts.getOrDefault(k, ""),
                visible::contains,
                names -> names.stream().filter(bars::containsKey).map(bars::get).findFirst().orElse(null),
                now, ZONE, true);
        assertEquals(Integer.valueOf(460), ${expectsTotal ? 'status.totalKm()' : 'status.electricKm()'});

        // Gate verification: login overlay must block telemetry reading.
        visible.add("${rules.fields.login}");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                visible::contains,
                names -> null,
                now, ZONE, true));
${noCarField ? `
        visible.remove("${rules.fields.login}");
        visible.add("${noCarField}");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.getOrDefault(k, ""),
                visible::contains,
                names -> null,
                now, ZONE, true));` : ''}
    }
}
`;
}

function validRes(name) {
  if (typeof name !== 'string') return '';
  const trimmed = name.trim();
  if (trimmed.startsWith('android:')) return '';
  return VALID_RES_NAME.test(trimmed) ? trimmed : '';
}

function sanitizePackageName(pkg) {
  const cleaned = String(pkg).trim();
  if (/^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$/.test(cleaned)) {
    return cleaned;
  }
  return 'com.example.carapp';
}

function normalizeProviderClass(pkg, provider) {
  let cleaned = String(provider || '').trim();
  if (cleaned.startsWith('.')) {
    cleaned = `${pkg}${cleaned}`;
  }
  if (/^[A-Za-z_$][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)+$/.test(cleaned)) {
    return cleaned;
  }
  return `${pkg}.WidgetProvider`;
}

function sanitizeVersionName(ver) {
  const cleaned = String(ver || '').trim().replace(/[^0-9A-Za-z._-]/g, '');
  if (/^[0-9A-Za-z][0-9A-Za-z._-]{0,23}$/.test(cleaned)) return cleaned;
  return '1.0.0';
}

function deriveBrandId(rawId, pkg) {
  let candidate = String(rawId || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
  if (!candidate || candidate === 'UNLISTED' || RESERVED_BRAND_IDS.has(candidate)) {
    const parts = pkg.split('.').filter((p) => !['com', 'cn', 'net', 'org', 'app', 'mobile', 'car', 'auto', 'client'].includes(p.toLowerCase()));
    candidate = (parts[0] || 'NEWBRAND').toUpperCase().replace(/[^A-Z0-9]/g, '');
  }
  if (!/^[A-Z]/.test(candidate)) candidate = `B${candidate}`;
  candidate = candidate.slice(0, 24);
  if (candidate.length < 2) candidate = `${candidate}X`;
  if (RESERVED_BRAND_IDS.has(candidate)) candidate = `${candidate}EXT`;
  if (!VALID_BRAND_ID.test(candidate)) return 'NEWBRAND';
  return candidate;
}

function toPascalCase(brandId) {
  return brandId
    .toLowerCase()
    .split('_')
    .filter(Boolean)
    .map((s) => s[0].toUpperCase() + s.slice(1))
    .join('');
}

export function writeCompiledWorkspace(result, outDir) {
  fs.mkdirSync(outDir, { recursive: true });
  const rulesPath = path.join(outDir, `${result.slug}.draft.json`);
  const auditPath = path.join(outDir, `${result.slug}-collision-report.json`);
  const junitPath = path.join(outDir, `${result.junitClassName}.java`);
  const notesPath = path.join(outDir, `${result.slug}-review-notes.txt`);
  const iconsDir = path.join(outDir, 'icons');

  fs.writeFileSync(rulesPath, JSON.stringify(result.rulesJson, null, 2) + '\n', 'utf8');
  fs.writeFileSync(
    auditPath,
    JSON.stringify(
      {
        brandId: result.brandId,
        reviewNotes: result.reviewNotes,
        iconAudit: result.iconAudit,
      },
      null,
      2
    ) + '\n',
    'utf8'
  );
  fs.writeFileSync(junitPath, result.junitSource, 'utf8');
  fs.writeFileSync(notesPath, result.reviewNotes.map((n, idx) => `${idx + 1}. ${n}`).join('\n') + '\n', 'utf8');

  if (result.iconSamples.length > 0) {
    fs.mkdirSync(iconsDir, { recursive: true });
    for (const s of result.iconSamples) {
      const hashShort = crypto.createHash('sha256').update(Buffer.from(s.pixels48.buffer)).digest('hex').slice(0, 8);
      fs.writeFileSync(path.join(iconsDir, `${s.id}_${hashShort}.png`), encodePngArgb(s.pixels48));
    }
  }

  return { rulesPath, auditPath, junitPath, notesPath, iconsDir };
}

function parseArgs(argv) {
  const opts = {
    snapshot: '',
    snapshotB: '',
    id: '',
    name: '',
    version: 1,
    minPhoneVersion: 183,
    iconSha256: '',
    outDir: '',
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--snapshot') opts.snapshot = argv[++i] ?? '';
    else if (arg === '--snapshot-b') opts.snapshotB = argv[++i] ?? '';
    else if (arg === '--id') opts.id = argv[++i] ?? '';
    else if (arg === '--name') opts.name = argv[++i] ?? '';
    else if (arg === '--version') opts.version = Number(argv[++i] ?? 1);
    else if (arg === '--min-phone-version') opts.minPhoneVersion = Number(argv[++i] ?? 183);
    else if (arg === '--icon-sha256') opts.iconSha256 = argv[++i] ?? '';
    else if (arg === '--out-dir') opts.outDir = argv[++i] ?? '';
    else if (arg === '--help' || arg === '-h') opts.help = true;
    else throw new Error(`Unknown argument: ${arg}`);
  }
  return opts;
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help || !opts.snapshot) {
    console.log(
      'Usage:\n' +
      '  node scripts/compile-brand-snapshot.mjs --snapshot <frameA.pccsnap.json> [--snapshot-b <frameB.pccsnap.json>]\n' +
      '       [--id <BRAND_ID>] [--name <中文品牌名>] [--version <1>] [--min-phone-version <183>] [--out-dir <dir>]'
    );
    process.exit(opts.help ? 0 : 1);
  }

  const primary = JSON.parse(fs.readFileSync(opts.snapshot, 'utf8'));
  const secondary = opts.snapshotB ? JSON.parse(fs.readFileSync(opts.snapshotB, 'utf8')) : null;
  const merged = mergeSnapshots(primary, secondary);
  const compiled = compileBrandSnapshot(merged, {
    id: opts.id,
    name: opts.name,
    version: opts.version,
    minPhoneVersionCode: opts.minPhoneVersion,
    iconSha256: opts.iconSha256,
  });

  if (opts.outDir) {
    const paths = writeCompiledWorkspace(compiled, opts.outDir);
    console.log(`[Compiled ${compiled.brandId}]`);
    console.log(`  Draft JSON : ${paths.rulesPath}`);
    console.log(`  JUnit Test : ${paths.junitPath}`);
    console.log(`  Icon Audit : ${paths.auditPath}`);
    console.log(`  Review Note: ${paths.notesPath} (${compiled.reviewNotes.length} items)`);
  } else {
    console.log(JSON.stringify(compiled.rulesJson, null, 2));
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main();
}
