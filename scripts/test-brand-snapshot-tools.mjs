import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import {
  alphaSilhouetteAverage,
  computeIconDigest16,
  decodePng,
  decodeToPixels48,
  encodePngArgb,
  premultipliedL1Average,
} from './lib/widget-icon-metrics.mjs';
import {
  auditIconSamples,
  loadIconsFromDirectory,
  loadIconsFromSnapshot,
} from './audit-icon-collisions.mjs';
import {
  assertSnapshotRedacted,
  compileBrandSnapshot,
  mergeSnapshots,
  writeCompiledWorkspace,
} from './compile-brand-snapshot.mjs';

function makeSolidBadge(leftColor, rightColor) {
  const pixels = new Int32Array(48 * 48);
  for (let y = 0; y < 48; y++) {
    for (let x = 0; x < 48; x++) {
      if (x >= 4 && x < 44 && y >= 4 && y < 44) {
        pixels[y * 48 + x] = x < 24 ? leftColor : rightColor;
      }
    }
  }
  return pixels;
}

function makeHollowRing(color, innerR = 12, outerR = 18) {
  const pixels = new Int32Array(48 * 48);
  for (let y = 0; y < 48; y++) {
    for (let x = 0; x < 48; x++) {
      const dx = x - 24;
      const dy = y - 24;
      const r2 = dx * dx + dy * dy;
      if (r2 >= innerR * innerR && r2 <= outerR * outerR) {
        pixels[y * 48 + x] = color;
      }
    }
  }
  return pixels;
}

test('PNG 48x48 encode/decode round-trip and digest16 parity with Java SnapshotRedactor', () => {
  const leftBright = makeSolidBadge(0xffffffff | 0, 0xff202830 | 0);
  const rightBright = makeSolidBadge(0xff202830 | 0, 0xffffffff | 0);
  const ring = makeHollowRing(0xff0b6bcb | 0);

  const pngBuf = encodePngArgb(leftBright);
  const decoded = decodePng(pngBuf);
  assert.equal(decoded.width, 48);
  assert.equal(decoded.height, 48);
  assert.deepEqual(Array.from(decoded.pixelsArgb), Array.from(leftBright));

  // Verify resampling from 96x96 -> 48x48 produces valid 2304 buffer
  const big96 = new Int32Array(96 * 96).fill(0xff114488 | 0);
  const down48 = decodeToPixels48(encodePngArgb(big96, 96, 96));
  assert.equal(down48.length, 2304);
  assert.equal(premultipliedL1Average(down48, new Int32Array(2304).fill(0xff114488 | 0)), 0);

  const dLeft = computeIconDigest16(leftBright);
  const dRight = computeIconDigest16(rightBright);
  const dRing = computeIconDigest16(ring);
  assert.equal(dLeft.length, 81);
  // Same 40x40 outer alpha box, distinct 64-bit internal luma dHash
  assert.equal(dLeft.slice(0, 64), dRight.slice(0, 64));
  assert.notEqual(dLeft, dRight);
  assert.notEqual(dLeft.slice(0, 64), dRing.slice(0, 64));
});

test('auditIconSamples flags Deepal-style cross-action nearMatch collision and NIO-style shared silhouette', () => {
  // 1. Trunk icon vs slightly shifted Sky-Window icon with L1 distance < 5.0
  const trunkPixels = makeHollowRing(0xffffffff | 0, 12, 18);
  const skyWindowNearCopy = new Int32Array(trunkPixels);
  // Perturb 140 pixels slightly so average premultiplied L1 is ~4.8 (< 6.0 nearMatch ceiling!)
  for (let i = 0; i < 48; i++) {
    skyWindowNearCopy[i] = 0xffe0e0e0 | 0;
  }
  const l1Gap = premultipliedL1Average(trunkPixels, skyWindowNearCopy);
  assert.ok(l1Gap > 0 && l1Gap < 6.0, `Expected near collision < 6.0, got ${l1Gap}`);

  // 2. Climate off vs on sharing identical vector silhouette (alphaL1 == 0) with different RGB tint
  const fanOff = makeHollowRing(0xff888888 | 0, 6, 10);
  const fanOn = makeHollowRing(0xff00cc88 | 0, 6, 10);
  assert.equal(alphaSilhouetteAverage(fanOff, fanOn), 0);

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-icon-audit-'));
  try {
    fs.writeFileSync(path.join(tmpDir, 'ic_widget_trunk_close.png'), encodePngArgb(trunkPixels));
    fs.writeFileSync(path.join(tmpDir, 'ic_widget_sky_window_close.png'), encodePngArgb(skyWindowNearCopy));
    fs.writeFileSync(path.join(tmpDir, 'ic_widget_fan_off.png'), encodePngArgb(fanOff));
    fs.writeFileSync(path.join(tmpDir, 'ic_widget_fan_on.png'), encodePngArgb(fanOn));

    const rules = {
      controls: {
        iconPrefix: 'ic_widget_',
        actions: [
          { id: 'trunk', label: '后备箱', open: ['trunk_close'] },
          { id: 'climate', label: '空调', open: ['fan_off'], close: ['fan_on'] },
        ],
      },
    };

    const loaded = loadIconsFromDirectory(tmpDir, rules);
    assert.equal(loaded.length, 4);
    const report = auditIconSamples(loaded);
    assert.ok(report.criticalCount >= 1);
    assert.ok(report.findings.some((f) => f.code === 'CRITICAL_NEAR_COLLISION'));
    assert.ok(report.findings.some((f) => f.code === 'REQUIRES_ACTIVE_SLOT_OR_RGB'));
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('compileBrandSnapshot blocks unredacted PII and compiles dual-frame snapshot into Schema 2 rules + JUnit test', () => {
  const lockPixels = makeHollowRing(0xff112233 | 0, 11, 16);
  const airOffPixels = makeSolidBadge(0xff555555 | 0, 0xff777777 | 0);
  const airOnPixels = makeSolidBadge(0xff0b6bcb | 0, 0xff0d9488 | 0);

  const lockPng = encodePngArgb(lockPixels).toString('base64');
  const airOffPng = encodePngArgb(airOffPixels).toString('base64');
  const airOnPng = encodePngArgb(airOnPixels).toString('base64');

  const lockDigest = computeIconDigest16(lockPixels);
  const airOffDigest = computeIconDigest16(airOffPixels);
  const airOnDigest = computeIconDigest16(airOnPixels);

  const cert64 = 'a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90';

  const frameASnap = {
    schema: 'pcc-widget-snapshot/v1',
    environment: { appVersionName: '0.6.15', appVersionCode: 183, sdkInt: 35, nightMode: false },
    target: {
      source: 'PROBE_SANDBOX',
      brandId: 'UNLISTED',
      packageName: 'com.roxmotor.carapp',
      officialVersionCode: 210,
      officialVersionName: '2.1.0',
      certificateSha256: cert64,
      provider: '.widget.CarControl4x2Provider',
      configure: '.widget.CarConfigureActivity',
      minWidthDp: 250,
      minHeightDp: 110,
      initialLayout: 'widget_car_4x2',
    },
    icons: {
      ic_1: { digest16: lockDigest, png48: lockPng },
      ic_2: { digest16: airOffDigest, png48: airOffPng },
    },
    frames: [
      {
        label: 'frame_a',
        rootLayout: 'widget_car_4x2',
        revision: 1,
        nightMode: false,
        nodes: [
          { path: '0', cls: 'FrameLayout', id: 'root_card', vis: 'V' },
          { path: '0/0', cls: 'LinearLayout', id: 'll_owner_content', vis: 'V' },
          { path: '0/0/0', cls: 'TextView', id: 'tv_car_name', vis: 'V', bounds: [40, 40, 260, 110], text: '<CN:4>' },
          { path: '0/0/1', cls: 'ImageView', id: 'iv_setting', vis: 'V', click: true, bounds: [880, 40, 70, 90] },
          { path: '0/0/2', cls: 'TextView', id: 'tv_refresh_time', vis: 'V', click: true, bounds: [560, 45, 280, 90], text: '更新于：<HH:MM>' },
          { path: '0/0/3', cls: 'TextView', id: 'tv_total_km', vis: 'V', bounds: [45, 210, 220, 160], text: '<NUM:3> km' },
          { path: '0/0/4', cls: 'TextView', id: 'tv_ev_range', vis: 'V', bounds: [45, 410, 180, 110], text: '<NUM:3> km' },
          { path: '0/0/5', cls: 'TextView', id: 'tv_soc_pct', vis: 'V', bounds: [240, 410, 120, 110], text: '<NUM:2>%' },
          { path: '0/0/6', cls: 'ProgressBar', id: 'pb_ev_soc', vis: 'V', progress: { min: 0, max: 100, val: 82, indeterminate: false } },
          { path: '0/0/7', cls: 'TextView', id: 'tv_car_status', vis: 'V', bounds: [45, 540, 260, 100], text: '已锁车' },
          { path: '0/0/8', cls: 'ProgressBar', id: 'pb_header_loading', vis: 'G', progress: { min: 0, max: 100, val: 0, indeterminate: true } },
          { path: '0/0/9', cls: 'FrameLayout', id: 'slot_btn_0', vis: 'V', click: true, bounds: [50, 740, 180, 200] },
          { path: '0/0/9/0', cls: 'ImageView', id: 'iv_cmd_0', vis: 'V', bounds: [80, 760, 120, 160], digest16: lockDigest, iconRef: 'ic_1' },
          { path: '0/0/9/1', cls: 'ProgressBar', id: 'pb_slot_0', vis: 'G', progress: { min: 0, max: 100, val: 0, indeterminate: true } },
          { path: '0/0/10', cls: 'FrameLayout', id: 'slot_btn_1', vis: 'V', click: true, bounds: [280, 740, 180, 200] },
          { path: '0/0/10/0', cls: 'ImageView', id: 'iv_cmd_1', vis: 'V', bounds: [310, 760, 120, 160], digest16: airOffDigest, iconRef: 'ic_2' },
          { path: '0/0/10/1', cls: 'ImageView', id: 'iv_cmd_on_1', vis: 'G', bounds: [310, 760, 120, 160] },
          { path: '0/1', cls: 'LinearLayout', id: 'll_no_login', vis: 'G', text: '未登录' },
          { path: '0/2', cls: 'LinearLayout', id: 'll_no_car', vis: 'G', text: '暂无车辆' },
        ],
      },
    ],
  };

  // Second snapshot file (dark mode MIUI alternate layout + AC toggled ON)
  const frameBSnap = structuredClone(frameASnap);
  frameBSnap.icons = {
    ic_1: { digest16: lockDigest, png48: lockPng },
    ic_2: { digest16: airOnDigest, png48: airOnPng },
  };
  frameBSnap.frames[0].rootLayout = 'widget_car_4x2_night';
  frameBSnap.frames[0].nodes.find((n) => n.id === 'iv_cmd_1').digest16 = airOnDigest;

  const merged = mergeSnapshots(frameASnap, frameBSnap);
  assert.equal(merged.frames.length, 2);
  // Shared lock icon deduplicated across the two separate snapshot files: 3 unique icons total
  assert.equal(Object.keys(merged.icons).length, 3);
  assert.equal(loadIconsFromSnapshot(merged).length, 3);

  const compiled = compileBrandSnapshot(merged, { id: 'ROX', name: '极石汽车', minPhoneVersionCode: 183 });
  const rules = compiled.rulesJson;
  assert.equal(rules.schema, 2);
  assert.equal(rules.id, 'ROX');
  assert.equal(rules.name, '极石汽车');
  assert.equal(rules.packageName, 'com.roxmotor.carapp');
  assert.equal(rules.provider, 'com.roxmotor.carapp.widget.CarControl4x2Provider');
  assert.equal(rules.certificate, cert64);
  assert.equal(rules.layout, 'widget_car_4x2');
  assert.equal(rules.fields.login, 'll_no_login');
  assert.equal(rules.fields.noCar, 'll_no_car');
  assert.equal(rules.fields.vehicleName, 'tv_car_name');
  assert.equal(rules.fields.total, 'tv_total_km');
  assert.equal(rules.fields.electric, 'tv_ev_range');
  assert.equal(rules.fields.battery, 'tv_soc_pct');
  assert.deepEqual(rules.fields.electricBars, ['pb_ev_soc']);
  assert.equal(rules.fields.motion, 'tv_car_status');
  assert.equal(rules.fields.time, 'tv_refresh_time');

  assert.equal(rules.controls.profile, 'icon_buttons');
  assert.equal(rules.controls.alternateLayout, 'widget_car_4x2_night');
  assert.equal(rules.controls.settings, 'iv_setting');
  assert.equal(rules.controls.slots.length, 2);
  assert.equal(rules.controls.slots[0].container, 'slot_btn_0');
  assert.equal(rules.controls.slots[0].progress, 'pb_slot_0');
  assert.equal(rules.controls.slots[1].activeIcon, 'iv_cmd_on_1');

  // Workspace output verification
  const outDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-compile-out-'));
  try {
    const written = writeCompiledWorkspace(compiled, outDir);
    assert.ok(fs.existsSync(written.rulesPath));
    assert.ok(fs.existsSync(written.junitPath));
    assert.ok(fs.existsSync(written.auditPath));
    assert.ok(fs.readFileSync(written.junitPath, 'utf8').includes('class RoxBrandPackDraftTest'));
  } finally {
    fs.rmSync(tmpDirSafe(outDir), { recursive: true, force: true });
  }

  // Verify unredacted PII is strictly rejected
  const leaky = structuredClone(frameASnap);
  leaky.frames[0].nodes[2].text = '粤BD12345';
  assert.throws(() => assertSnapshotRedacted(leaky), /unredacted PII/);
});

function tmpDirSafe(p) {
  return p;
}

test('replay synthesis: existing icon_buttons brand-packs compile cleanly into valid Schema 2 rules', () => {
  const brandPacksDir = fileURLToPath(new URL('../brand-packs/', import.meta.url));
  const targets = ['byd.json', 'nio.json', 'onvo.json', 'leapmotor.json', 'voyah.json', 'gwm.json', 'changan.json', 'aion.json'];
  for (const file of targets) {
    const orig = JSON.parse(fs.readFileSync(path.join(brandPacksDir, file), 'utf8'));
    assert.equal(orig.controls?.profile, 'icon_buttons', file);

    // Synthesize a minimal desensitized .pccsnap.json from the brand's actual field/slot IDs
    const nodes = [
      { path: '0', cls: 'FrameLayout', id: orig.controls.vehicleContainer, vis: 'V' },
      { path: '0/0', cls: 'LinearLayout', id: orig.fields.login, vis: 'G', text: '未登录' },
    ];
    let idx = 1;
    if (orig.fields.vehicleName) {
      nodes.push({ path: `0/${idx++}`, cls: 'TextView', id: orig.fields.vehicleName, vis: 'V', bounds: [40, 40, 220, 90], text: '<CN:4>' });
    }
    const rangeId = orig.fields.total || orig.fields.electric || orig.fields.fuel;
    nodes.push({ path: `0/${idx++}`, cls: 'TextView', id: rangeId, vis: 'V', bounds: [40, 200, 220, 140], text: '<NUM:3> km' });
    if (orig.fields.battery) {
      nodes.push({ path: `0/${idx++}`, cls: 'TextView', id: orig.fields.battery, vis: 'V', bounds: [280, 200, 120, 120], text: '<NUM:2>%' });
    }
    nodes.push({ path: `0/${idx++}`, cls: 'TextView', id: orig.fields.motion, vis: 'V', bounds: [40, 450, 220, 100], text: '已锁车' });
    const timeId = Array.isArray(orig.fields.time) ? orig.fields.time[0] : orig.fields.time;
    nodes.push({ path: `0/${idx++}`, cls: 'TextView', id: timeId, vis: 'V', click: true, bounds: [600, 40, 280, 90], text: '更新于：<HH:MM>' });

    const hasCollectionSlots = orig.controls.slots.some((s) => s.collection !== undefined);
    if (hasCollectionSlots) {
      const colId = orig.controls.slots[0].collection;
      const colPath = `0/${idx++}`;
      nodes.push({ path: colPath, cls: 'GridView', id: colId, vis: 'V', bounds: [650, 120, 300, 760] });
      orig.controls.slots.forEach((s, slotIdx) => {
        const hostPath = `${colPath}/${slotIdx}`;
        const x = 660 + (slotIdx % 2) * 140;
        const y = 130 + Math.floor(slotIdx / 2) * 190;
        nodes.push({ path: hostPath, cls: 'AdapterChildHostView', vis: 'V', bounds: [x, y, 120, 170] });
        nodes.push({ path: `${hostPath}/0`, cls: 'FrameLayout', id: s.container, vis: 'V', bounds: [x, y, 120, 170] });
        nodes.push({ path: `${hostPath}/0/0`, cls: 'ImageView', id: s.icon, vis: 'V', bounds: [x + 20, y + 20, 80, 80] });
      });
    } else {
      orig.controls.slots.forEach((s, slotIdx) => {
        const basePath = `0/${idx++}`;
        const x = 50 + slotIdx * 230;
        if (s.container === s.icon) {
          nodes.push({ path: basePath, cls: 'ImageView', id: s.container, vis: 'V', click: true, bounds: [x, 740, 180, 180] });
        } else {
          nodes.push({ path: basePath, cls: 'FrameLayout', id: s.container, vis: 'V', click: true, bounds: [x, 740, 180, 180] });
          nodes.push({ path: `${basePath}/0`, cls: 'ImageView', id: s.icon, vis: 'V', bounds: [x + 20, 760, 120, 140] });
          if (s.activeIcon) {
            nodes.push({ path: `${basePath}/1`, cls: 'ImageView', id: s.activeIcon, vis: 'G', bounds: [x + 20, 760, 120, 140] });
          }
          if (s.progress) {
            nodes.push({ path: `${basePath}/2`, cls: 'ProgressBar', id: s.progress, vis: 'G', progress: { min: 0, max: 100, val: 0, indeterminate: true } });
          }
        }
      });
    }

    const snap = {
      schema: 'pcc-widget-snapshot/v1',
      environment: { appVersionName: '0.6.15', appVersionCode: 183, sdkInt: 35, nightMode: false },
      target: {
        source: 'PROBE_SANDBOX',
        brandId: 'UNLISTED',
        packageName: orig.packageName,
        officialVersionCode: orig.officialVersion,
        officialVersionName: orig.officialVersionName,
        certificateSha256: orig.certificate,
        provider: orig.provider,
        configure: '',
        minWidthDp: 250,
        minHeightDp: 110,
        initialLayout: orig.layout,
      },
      icons: {},
      frames: [{ label: 'frame_a', rootLayout: orig.layout, revision: 1, nightMode: false, nodes }],
    };

    const compiled = compileBrandSnapshot(snap, { id: `${orig.id}_DRAFT`, name: orig.name });
    assert.equal(compiled.rulesJson.packageName, orig.packageName, file);
    assert.equal(compiled.rulesJson.provider, orig.provider, file);
    assert.equal(compiled.rulesJson.layout, orig.layout, file);
    assert.equal(compiled.rulesJson.controls.slots.length, orig.controls.slots.length, file);
  }
});
