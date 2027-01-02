import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import zlib from 'node:zlib';

import {
  analyzeIconCollisionMatrix,
  buildBrandPackFromInputs,
  computeIconDigest16,
  decodePngRgba,
  inspectBrandIconBuffer,
  premultipliedL1Average,
  runCli,
  scanUnpackedApkDir,
  signBrandPackEnvelope,
  simulatePackAgainstSnapshot,
  toArgb48Pixels,
} from './brandpack-builder.mjs';

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function makePngChunk(type, data) {
  const typeBuf = Buffer.from(type, 'ascii');
  const lenBuf = Buffer.alloc(4);
  lenBuf.writeUInt32BE(data.length, 0);
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([lenBuf, typeBuf, data, crcBuf]);
}

function encodeRgbaPng(width, height, painter) {
  const sig = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 6; // RGBA
  const raw = Buffer.alloc(height * (1 + width * 4));
  for (let y = 0; y < height; y++) {
    const rowOff = y * (1 + width * 4);
    raw[rowOff] = 0; // filter None
    for (let x = 0; x < width; x++) {
      const [r, g, b, a] = painter(x, y);
      const px = rowOff + 1 + x * 4;
      raw[px] = r;
      raw[px + 1] = g;
      raw[px + 2] = b;
      raw[px + 3] = a;
    }
  }
  const idat = zlib.deflateSync(raw);
  return Buffer.concat([
    sig,
    makePngChunk('IHDR', ihdr),
    makePngChunk('IDAT', idat),
    makePngChunk('IEND', Buffer.alloc(0)),
  ]);
}

const SAMPLE_CERT = 'a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90';

function makeLockClosedPng48() {
  return encodeRgbaPng(48, 48, (x, y) => {
    const inShackle = y >= 8 && y < 22 && x >= 15 && x < 33 && (x < 19 || x >= 29 || y < 12);
    const inBody = y >= 22 && y < 40 && x >= 12 && x < 36;
    if (inShackle || inBody) return [30, 140, 250, 255];
    return [0, 0, 0, 0];
  });
}

function makeLockOpenedPng48() {
  return encodeRgbaPng(48, 48, (x, y) => {
    const inOpenShackle = y >= 6 && y < 22 && x >= 28 && x < 42 && (x >= 38 || y < 10);
    const inBody = y >= 22 && y < 40 && x >= 12 && x < 36;
    if (inOpenShackle || inBody) return [40, 210, 110, 255];
    return [0, 0, 0, 0];
  });
}

function makeClimatePng48() {
  return encodeRgbaPng(48, 48, (x, y) => {
    const dx = x - 24;
    const dy = y - 24;
    const ring = dx * dx + dy * dy <= 16 * 16 && dx * dx + dy * dy >= 8 * 8;
    const cross = (Math.abs(dx) <= 2 && Math.abs(dy) <= 18) || (Math.abs(dy) <= 2 && Math.abs(dx) <= 18);
    if (ring || cross) return [240, 180, 40, 255];
    return [0, 0, 0, 0];
  });
}

test('PNG 48x48 decoder, computeIconDigest16, and premultiplied L1 collision matrix', () => {
  const closedPng = makeLockClosedPng48();
  const openedPng = makeLockOpenedPng48();
  const closedDisabledNearCopy = encodeRgbaPng(48, 48, (x, y) => {
    const inShackle = y >= 8 && y < 22 && x >= 15 && x < 33 && (x < 19 || x >= 29 || y < 12);
    const inBody = y >= 22 && y < 40 && x >= 12 && x < 36;
    if (inShackle || inBody) return [32, 142, 248, 252];
    return [0, 0, 0, 0];
  });

  const pxClosed = toArgb48Pixels(decodePngRgba(closedPng));
  const pxOpened = toArgb48Pixels(decodePngRgba(openedPng));
  const digestClosed = computeIconDigest16(pxClosed);
  const digestOpened = computeIconDigest16(pxOpened);

  assert.equal(digestClosed.length, 81);
  assert.equal(digestClosed[64], ':');
  assert.notEqual(digestClosed, digestOpened);
  assert.equal(premultipliedL1Average(pxClosed, pxClosed), 0);
  assert.ok(premultipliedL1Average(pxClosed, pxOpened) > 8.0);

  const matrix = analyzeIconCollisionMatrix([
    { name: 'ic_lock_closed', pngBuffer: closedPng },
    { name: 'ic_lock_closed_disabled', pngBuffer: closedDisabledNearCopy },
    { name: 'ic_lock_opened', pngBuffer: openedPng },
  ]);
  assert.equal(matrix.collisions.length, 1);
  assert.deepEqual(matrix.recommendedExcludeIcons, ['ic_lock_closed_disabled']);
});

test('scanUnpackedApkDir detects foreground vs background vs mixed PendingIntent semantics', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-apk-scan-'));
  try {
    // 1. Pure foreground getActivity widget
    const fgDir = path.join(tmpRoot, 'fg');
    fs.mkdirSync(path.join(fgDir, 'smali/com/oem/demo/widget'), { recursive: true });
    fs.writeFileSync(
      path.join(fgDir, 'AndroidManifest.xml'),
      `<manifest package="com.oem.demo" android:versionCode="410" android:versionName="4.1.0">
        <application>
          <receiver android:name=".widget.CarWidgetProvider">
            <intent-filter><action android:name="android.appwidget.action.APPWIDGET_UPDATE"/></intent-filter>
          </receiver>
        </application>
      </manifest>`,
    );
    fs.writeFileSync(
      path.join(fgDir, 'smali/com/oem/demo/widget/CarWidgetProvider.smali'),
      `.class public Lcom/oem/demo/widget/CarWidgetProvider;
       invoke-static {p0, v0, v1, v2}, Landroid/app/PendingIntent;->getActivity(Landroid/content/Context;ILandroid/content/Intent;I)Landroid/app/PendingIntent;
       invoke-virtual {v3, v4, v5}, Landroid/widget/RemoteViews;->setOnClickPendingIntent(ILandroid/app/PendingIntent;)V`,
    );
    const fgScan = scanUnpackedApkDir(fgDir);
    assert.equal(fgScan.packageName, 'com.oem.demo');
    assert.equal(fgScan.officialVersion, 410);
    assert.deepEqual(fgScan.providers, ['com.oem.demo.widget.CarWidgetProvider']);
    assert.equal(fgScan.executionModeReport.recommendedExecutionMode, 'foreground');

    // 2. Pure background getBroadcast widget
    const bgDir = path.join(tmpRoot, 'bg');
    fs.mkdirSync(path.join(bgDir, 'smali/com/oem/bg/widget'), { recursive: true });
    fs.writeFileSync(
      path.join(bgDir, 'smali/com/oem/bg/widget/SilentWidgetProvider.smali'),
      `.class public Lcom/oem/bg/widget/SilentWidgetProvider;
       invoke-static {p0, v0, v1, v2}, Landroid/app/PendingIntent;->getBroadcast(Landroid/content/Context;ILandroid/content/Intent;I)Landroid/app/PendingIntent;
       invoke-virtual {v3, v4, v5}, Landroid/widget/RemoteViews;->setOnClickPendingIntent(ILandroid/app/PendingIntent;)V`,
    );
    const bgScan = scanUnpackedApkDir(bgDir);
    assert.equal(bgScan.executionModeReport.recommendedExecutionMode, 'background');

    // 3. Mixed getActivity + getBroadcast widget -> recommends executionMode="auto"
    fs.appendFileSync(
      path.join(bgDir, 'smali/com/oem/bg/widget/SilentWidgetProvider.smali'),
      '\ninvoke-static {p0, v0, v1, v2}, Landroid/app/PendingIntent;->getActivity(Landroid/content/Context;ILandroid/content/Intent;I)Landroid/app/PendingIntent;\n',
    );
    const mixedScan = scanUnpackedApkDir(bgDir);
    assert.equal(mixedScan.executionModeReport.recommendedExecutionMode, 'auto');
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test('buildBrandPackFromInputs synthesizes schema 3 self-contained rules, pairs A/B stateful lock icons, and passes simulation', () => {
  const closedPng = makeLockClosedPng48();
  const openedPng = makeLockOpenedPng48();
  const climatePng = makeClimatePng48();
  const brandLogoPng = encodeRgbaPng(64, 64, (x, y) => [20, 90, 220, x > 4 && y > 4 ? 255 : 0]);

  const digestClosed = computeIconDigest16(toArgb48Pixels(decodePngRgba(closedPng)));
  const digestOpened = computeIconDigest16(toArgb48Pixels(decodePngRgba(openedPng)));
  const digestClimate = computeIconDigest16(toArgb48Pixels(decodePngRgba(climatePng)));

  const sampleSnapshot = {
    schema: 'pcc-widget-snapshot/v1',
    redirectedToOfficialApp: false,
    environment: { appVersionCode: 220, sdkInt: 35, densityDpi: 480, hostWidthDp: 360, hostHeightDp: 172 },
    target: {
      source: 'PROBE_SANDBOX',
      brandId: 'UNLISTED',
      appLabel: '星辰汽车',
      packageName: 'com.xingchen.auto',
      officialVersionCode: 30500,
      officialVersionName: '3.5.0',
      certificateSha256: SAMPLE_CERT,
      provider: 'com.xingchen.auto.widget.CarControl4x2Provider',
      initialLayout: 'widget_xingchen_4x2',
    },
    icons: {
      ic_1: { digest16: digestClosed, png48: closedPng.toString('base64') },
      ic_2: { digest16: digestClimate, png48: climatePng.toString('base64') },
      ic_3: { digest16: digestOpened, png48: openedPng.toString('base64') },
    },
    frames: [
      {
        label: 'frame_a',
        rootLayout: 'widget_xingchen_4x2',
        revision: 3,
        nodes: [
          { path: '0', cls: 'FrameLayout', vis: 'V', id: 'root_card' },
          { path: '0.0', cls: 'LinearLayout', vis: 'G', id: 'll_no_login', hints: ['login_gate'] },
          { path: '0.1', cls: 'LinearLayout', vis: 'V', id: 'll_owner_panel' },
          { path: '0.1.0', cls: 'TextView', vis: 'V', id: 'tv_car_name', text: '<CN:3>' },
          { path: '0.1.1', cls: 'TextView', vis: 'V', id: 'tv_ev_range', text: '<NUM:3>km' },
          { path: '0.1.2', cls: 'TextView', vis: 'V', id: 'tv_soc_pct', text: '<NUM:2>%' },
          { path: '0.1.3', cls: 'TextView', vis: 'V', id: 'tv_car_status', text: '已锁车' },
          { path: '0.1.4', cls: 'TextView', vis: 'V', id: 'tv_update_time', click: true, text: '更新于 <HH:MM>' },
          { path: '0.1.5', cls: 'ImageView', vis: 'V', id: 'iv_car_hero', imageSkipped: 'LARGE_HERO_IMAGE' },
          { path: '0.1.6', cls: 'FrameLayout', vis: 'V', id: 'btn_slot_lock', click: true },
          { path: '0.1.6.0', cls: 'ImageView', vis: 'V', id: 'iv_slot_lock', iconRef: 'ic_1', digest16: digestClosed },
          { path: '0.1.6.1', cls: 'TextView', vis: 'V', id: 'tv_slot_lock', text: '车锁' },
          { path: '0.1.7', cls: 'FrameLayout', vis: 'V', id: 'btn_slot_climate', click: true },
          { path: '0.1.7.0', cls: 'ImageView', vis: 'V', id: 'iv_slot_climate', iconRef: 'ic_2', digest16: digestClimate },
          { path: '0.1.7.1', cls: 'TextView', vis: 'V', id: 'tv_slot_climate', text: '空调' },
        ],
      },
      {
        label: 'frame_b',
        rootLayout: 'widget_xingchen_4x2',
        revision: 4,
        nodes: [
          { path: '0', cls: 'FrameLayout', vis: 'V', id: 'root_card' },
          { path: '0.0', cls: 'LinearLayout', vis: 'G', id: 'll_no_login' },
          { path: '0.1', cls: 'LinearLayout', vis: 'V', id: 'll_owner_panel' },
          { path: '0.1.0', cls: 'TextView', vis: 'V', id: 'tv_car_name', text: '<CN:3>' },
          { path: '0.1.1', cls: 'TextView', vis: 'V', id: 'tv_ev_range', text: '<NUM:3>km' },
          { path: '0.1.2', cls: 'TextView', vis: 'V', id: 'tv_soc_pct', text: '<NUM:2>%' },
          { path: '0.1.3', cls: 'TextView', vis: 'V', id: 'tv_car_status', text: '已解锁' },
          { path: '0.1.4', cls: 'TextView', vis: 'V', id: 'tv_update_time', click: true, text: '刚刚' },
          { path: '0.1.6', cls: 'FrameLayout', vis: 'V', id: 'btn_slot_lock', click: true },
          { path: '0.1.6.0', cls: 'ImageView', vis: 'V', id: 'iv_slot_lock', iconRef: 'ic_3', digest16: digestOpened },
          { path: '0.1.6.1', cls: 'TextView', vis: 'V', id: 'tv_slot_lock', text: '车锁' },
          { path: '0.1.7', cls: 'FrameLayout', vis: 'V', id: 'btn_slot_climate', click: true },
          { path: '0.1.7.0', cls: 'ImageView', vis: 'V', id: 'iv_slot_climate', iconRef: 'ic_2', digest16: digestClimate },
          { path: '0.1.7.1', cls: 'TextView', vis: 'V', id: 'tv_slot_climate', text: '空调' },
        ],
      },
    ],
  };

  const { rules, report } = buildBrandPackFromInputs({
    snapshot: sampleSnapshot,
    id: 'XINGCHEN',
    iconBuffer: brandLogoPng,
    carAudioKeywords: ['XINGCHEN_BT'],
  });

  assert.equal(rules.schema, 3);
  assert.equal(rules.id, 'XINGCHEN');
  assert.equal(rules.name, '星辰汽车');
  assert.ok(rules.iconInline.startsWith('data:image/png;base64,'));
  assert.equal(rules.fields.login, 'll_no_login');
  assert.equal(rules.fields.electric, 'tv_ev_range');
  assert.equal(rules.fields.battery, 'tv_soc_pct');
  assert.equal(rules.fields.time, 'tv_update_time');
  assert.equal(rules.controls.executionMode, 'auto');
  assert.equal(rules.controls.slots.length, 2);

  // Frame A -> Frame B transition automatically paired unlock (closed padlock) + lock (opened padlock)!
  const lockAction = rules.controls.actions.find((a) => a.id === 'lock');
  assert.ok(lockAction);
  assert.deepEqual(lockAction.unlock, [`digest16:${digestClosed}`]);
  assert.deepEqual(lockAction.lock, [`digest16:${digestOpened}`]);
  assert.deepEqual(rules.companionHints.carAudioKeywords, ['XINGCHEN_BT']);

  assert.equal(report.simulation.passed, true);
  assert.equal(report.simulation.matchedSlots, 2);

  // Negative simulation check: unlogged frame with ll_no_login visible is properly blocked
  const unloggedSim = simulatePackAgainstSnapshot(rules, {
    icons: sampleSnapshot.icons,
    frames: [
      {
        label: 'unlogged',
        rootLayout: 'widget_xingchen_4x2',
        nodes: [
          { path: '0', cls: 'FrameLayout', vis: 'V', id: 'root_card' },
          { path: '0.0', cls: 'LinearLayout', vis: 'V', id: 'll_no_login' },
        ],
      },
    ],
  });
  assert.equal(unloggedSim.passed, false);
  assert.equal(unloggedSim.frameReports[0].blockedByOverlay, true);
});

test('CLI generates schema 3 JSON, report, and valid ECDSA signed .brandpack envelope', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-builder-cli-'));
  try {
    const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
    const keyPath = path.join(tmpDir, 'trial-sign.pem');
    fs.writeFileSync(keyPath, privateKey.export({ type: 'pkcs8', format: 'pem' }), 'utf8');

    const lockPng = makeLockClosedPng48();
    const digestLock = computeIconDigest16(toArgb48Pixels(decodePngRgba(lockPng)));
    const snapPath = path.join(tmpDir, 'control-only.pccsnap.json');
    fs.writeFileSync(
      snapPath,
      JSON.stringify({
        schema: 'pcc-widget-snapshot/v1',
        redirectedToOfficialApp: true,
        target: {
          appLabel: '极简钥匙',
          packageName: 'com.minimal.key',
          officialVersionCode: 120,
          officialVersionName: '1.2.0',
          certificateSha256: SAMPLE_CERT,
          provider: 'com.minimal.key.KeyWidgetProvider',
          initialLayout: 'widget_key_only',
        },
        icons: { ic_1: { digest16: digestLock, png48: lockPng.toString('base64') } },
        frames: [
          {
            label: 'frame_a',
            rootLayout: 'widget_key_only',
            revision: 2,
            nodes: [
              { path: '0', cls: 'LinearLayout', vis: 'V', id: 'll_key_card' },
              { path: '0.0', cls: 'FrameLayout', vis: 'V', id: 'btn_lock', click: true },
              { path: '0.0.0', cls: 'ImageView', vis: 'V', id: 'iv_lock', iconRef: 'ic_1', digest16: digestLock },
            ],
          },
        ],
      }),
      'utf8',
    );

    const outJson = path.join(tmpDir, 'minkey.json');
    const outPack = path.join(tmpDir, 'minkey-v1.brandpack');
    const outReport = path.join(tmpDir, 'minkey-report.json');

    const exitCode = runCli([
      '--snapshot', snapPath,
      '--id', 'MINKEY',
      '--sign-key', keyPath,
      '--out', outJson,
      '--out-pack', outPack,
      '--report', outReport,
    ]);
    assert.equal(exitCode, 0);

    const generated = JSON.parse(fs.readFileSync(outJson, 'utf8'));
    assert.equal(generated.fields.telemetryPolicy, 'control_only');
    assert.equal(generated.controls.foregroundLaunch, true);
    assert.equal(generated.controls.executionMode, 'foreground');

    const envelope = JSON.parse(fs.readFileSync(outPack, 'utf8'));
    const pubDer = publicKey.export({ type: 'spki', format: 'der' });
    const expectedKid = crypto.createHash('sha256').update(pubDer).digest('hex').slice(0, 16);
    assert.equal(envelope.kid, expectedKid);
    const verified = crypto.verify(
      'sha256',
      Buffer.from(envelope.payload, 'base64'),
      publicKey,
      Buffer.from(envelope.signature, 'base64'),
    );
    assert.equal(verified, true);

    // Oversized > 12KB inline icon is rejected
    assert.throws(() => inspectBrandIconBuffer(Buffer.alloc(13 * 1024, 1)), /12KB/);
    // Envelope helper direct test
    const directEnv = signBrandPackEnvelope(generated, fs.readFileSync(keyPath, 'utf8'));
    assert.equal(directEnv.kid, expectedKid);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
