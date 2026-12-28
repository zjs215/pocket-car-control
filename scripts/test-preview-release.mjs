import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  composePreviewReleaseBody,
  extractPreviewMetadata,
  parsePreviewChannels,
  parsePreviewMode,
  parsePreviewTag,
  planPromotePreview,
  planPublishPreview,
  planWithdrawPreview,
  selectActivePreviewReleases,
  verifyDownloadedReleaseAssets,
} from './lib/preview-release.mjs';
import { selectRootAndShownAssets } from './lib/release-plan.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, '..');

function sha256Hex(content) {
  return crypto.createHash('sha256').update(content).digest('hex').toLowerCase();
}

test('parsePreviewTag and parsePreviewChannels strictly isolate phone/wear/installer RC tags', () => {
  assert.equal(parsePreviewMode('publish-preview'), 'publish-preview');
  assert.equal(parsePreviewMode('PROMOTE-PREVIEW'), 'promote-preview');
  assert.equal(parsePreviewMode('withdraw-preview'), 'withdraw-preview');
  assert.throws(() => parsePreviewMode('delete'), /无效预览操作/);

  assert.deepEqual(parsePreviewChannels('wear, phone'), ['phone', 'wear']);
  assert.deepEqual(parsePreviewChannels('all', { allowAll: true }), ['phone', 'wear', 'installer']);
  assert.throws(() => parsePreviewChannels('vivo'), /不支持预览通道/);
  assert.throws(() => parsePreviewChannels('zepp'), /不支持预览通道/);

  const parsed = parsePreviewTag('phone-v1.1.2-rc.3');
  assert.equal(parsed.channel, 'phone');
  assert.equal(parsed.version, '1.1.2');
  assert.equal(parsed.rcNumber, 3);
  assert.equal(parsed.badge, 'RC3');
  assert.equal(parsed.stableTag, 'phone-v1.1.2');

  assert.throws(() => parsePreviewTag('v1.1.2-rc.1'), /非法预览版标签/);
  assert.throws(() => parsePreviewTag('vivo-v1.1.2-rc.1'), /非法预览版标签/);
  assert.throws(() => parsePreviewTag('phone-v1.1.2-rc.0'), /非法预览版标签/);
  assert.throws(() => parsePreviewTag('phone-v1.1.2'), /非法预览版标签/);
});

test('composePreviewReleaseBody and extractPreviewMetadata round-trip cleanly', () => {
  const body = composePreviewReleaseBody('### 本期尝鲜\n- 新增圆形外圈电量表盘全套方案', {
    channel: 'phone',
    targetVersion: '1.1.2',
    versionCode: 261,
    previewSeq: 2,
    previewBadge: 'RC2',
    minInstallerCode: 103,
    knownRisks: '重点验证圆形外圈三态变色',
    withdrawn: false,
  });
  const meta = extractPreviewMetadata({
    tag_name: 'phone-v1.1.2-rc.2',
    name: '口袋车控 1.1.2 预览版 RC2（构建号 #261）',
    body,
  });
  assert.equal(meta.version, '1.1.2');
  assert.equal(meta.versionCode, 261);
  assert.equal(meta.previewSeq, 2);
  assert.equal(meta.previewBadge, 'RC2');
  assert.equal(meta.minInstallerCode, 103);
  assert.equal(meta.knownRisks, '重点验证圆形外圈三态变色');
  assert.equal(meta.withdrawn, false);
  assert.equal(meta.cleanBody, '### 本期尝鲜\n- 新增圆形外圈电量表盘全套方案');
});

test('planPublishPreview auto-increments RC and versionCode monotonically across history', () => {
  const repoVersions = {
    phone: { version: '1.1.1', versionCode: 255 },
    wear: { version: '1.1.1', versionCode: 180 },
    installer: { version: '1.0.2', versionCode: 103 },
  };
  const allReleases = [
    {
      tag_name: 'phone-v1.1.1',
      name: '口袋车控 1.1.1（构建号 255）',
      prerelease: false,
      draft: false,
    },
    {
      tag_name: 'phone-v1.1.2-rc.1',
      name: '口袋车控 1.1.2 预览版 RC1（构建号 #256）',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('RC1', {
        channel: 'phone',
        targetVersion: '1.1.2',
        versionCode: 256,
        previewSeq: 1,
      }),
    },
  ];

  const plan = planPublishPreview({
    targetVersion: '1.1.2',
    rcNumberRaw: '',
    channelsRaw: 'phone,wear',
    minInstallerCodeRaw: '103',
    knownRisks: '圆表外圈双弧压测',
    dryRun: false,
    confirmRelease: 'CONFIRM',
    repoVersions,
    allReleases,
    mainCiOk: true,
  });

  assert.equal(plan.errors.length, 0);
  assert.equal(plan.items.length, 2);
  assert.equal(plan.items[0].tag, 'phone-v1.1.2-rc.2');
  assert.equal(plan.items[0].versionCode, 257);
  assert.equal(plan.items[1].tag, 'wear-v1.1.2-rc.1');
  assert.equal(plan.items[1].versionCode, 181);

  // Rejects target version lower than latest published stable
  assert.throws(() => planPublishPreview({
    targetVersion: '1.1.0',
    channelsRaw: 'phone',
    dryRun: true,
    repoVersions,
    allReleases,
  }), /低于线上最新稳定版/);

  // Requires confirm_release when dryRun=false
  assert.throws(() => planPublishPreview({
    targetVersion: '1.1.2',
    channelsRaw: 'phone',
    dryRun: false,
    confirmRelease: '',
    repoVersions,
    allReleases,
  }), /confirm_release/);
});

test('selectActivePreviewReleases retires promoted RCs and honors withdraw circuit-breaker', () => {
  const mkAssets = (...names) => names.map((name) => ({ name }));
  const releases = [
    {
      tag_name: 'phone-v1.1.1',
      name: '口袋车控 1.1.1（构建号 255）',
      prerelease: false,
      draft: false,
      assets: mkAssets('pocket-car-control.apk', 'SHA256SUMS.txt'),
    },
    {
      tag_name: 'phone-v1.1.1-rc.2',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('promoted rc', {
        channel: 'phone',
        targetVersion: '1.1.1',
        versionCode: 255,
        previewSeq: 2,
      }),
      assets: mkAssets('pocket-car-control.apk', 'SHA256SUMS.txt'),
    },
    {
      tag_name: 'phone-v1.1.2-rc.1',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('active rc1', {
        channel: 'phone',
        targetVersion: '1.1.2',
        versionCode: 256,
        previewSeq: 1,
      }),
      assets: mkAssets('pocket-car-control.apk', 'SHA256SUMS.txt'),
    },
    {
      tag_name: 'phone-v1.1.2-rc.2',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('active rc2', {
        channel: 'phone',
        targetVersion: '1.1.2',
        versionCode: 257,
        previewSeq: 2,
      }),
      assets: mkAssets('pocket-car-control.apk', 'SHA256SUMS.txt'),
    },
    {
      tag_name: 'wear-v1.1.2-rc.1',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('withdrawn wear rc', {
        channel: 'wear',
        targetVersion: '1.1.2',
        versionCode: 182,
        previewSeq: 1,
        withdrawn: true,
      }),
      assets: mkAssets(
        'wrist-car-control-watch.apk',
        'wrist-car-control.rpk',
        'wrist-car-control-lite.rpk',
        'SHA256SUMS.txt',
      ),
    },
  ];

  const active = selectActivePreviewReleases({ allReleases: releases });
  assert.equal(active.active, true);
  assert.equal(active.phone.meta.tag, 'phone-v1.1.2-rc.2');
  assert.equal(active.wear, null);

  // Once phone-v1.1.2 (#257) is promoted to stable, phone-v1.1.2-rc.2 auto-retires!
  const afterPromote = selectActivePreviewReleases({
    allReleases: [
      ...releases,
      {
        tag_name: 'phone-v1.1.2',
        name: '口袋车控 1.1.2（构建号 257）',
        prerelease: false,
        draft: false,
        assets: mkAssets('pocket-car-control.apk', 'SHA256SUMS.txt'),
      },
    ],
  });
  assert.equal(afterPromote.active, false);
  assert.equal(afterPromote.phone, null);

  // Withdraw plan targets active phone-v1.1.2-rc.2
  const withdrawPlan = planWithdrawPreview({
    channelsRaw: 'all',
    reason: '紧急回退测试',
    dryRun: false,
    confirmRelease: 'CONFIRM',
    allReleases: releases,
  });
  assert.equal(withdrawPlan.withdrawAll, true);
  assert.deepEqual(withdrawPlan.targetedTags, ['phone-v1.1.2-rc.2']);

  // Stable asset selector strictly ignores any accidentally passed -rc.N release
  const stableFiltered = selectRootAndShownAssets({
    companionRelease: {
      tag_name: 'v1.1.0',
      prerelease: false,
      assets: [
        { name: 'pocket-car-control.apk' },
        { name: 'wrist-car-control-watch.apk' },
        { name: 'wrist-car-control.rpk' },
        { name: 'wrist-car-control-lite.rpk' },
      ],
    },
    channelReleases: [releases[3]],
  });
  assert.equal(stableFiltered.rootRelease.tag_name, 'v1.1.0');
});

test('planPromotePreview and verifyDownloadedReleaseAssets enforce byte-for-byte SHA-256 integrity', () => {
  const releases = [
    {
      tag_name: 'phone-v1.1.2-rc.2',
      prerelease: true,
      draft: false,
      body: composePreviewReleaseBody('稳定转正说明', {
        channel: 'phone',
        targetVersion: '1.1.2',
        versionCode: 257,
        previewSeq: 2,
      }),
      assets: [{ name: 'pocket-car-control.apk' }, { name: 'SHA256SUMS.txt' }],
    },
  ];

  const plan = planPromotePreview({
    rcTagsRaw: 'phone-v1.1.2-rc.2',
    dryRun: false,
    confirmRelease: 'phone-v1.1.2',
    allReleases: releases,
  });
  assert.equal(plan.errors.length, 0);
  assert.equal(plan.items[0].stableTag, 'phone-v1.1.2');
  assert.equal(plan.items[0].versionCode, 257);

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-promote-test-'));
  try {
    const apkBytes = Buffer.from('signed-official-apk-binary-payload');
    const bpBytes = Buffer.from('signed-brandpack-payload');
    fs.writeFileSync(path.join(tmpDir, 'pocket-car-control.apk'), apkBytes);
    fs.writeFileSync(path.join(tmpDir, 'xpeng-v1.brandpack'), bpBytes);
    fs.writeFileSync(
      path.join(tmpDir, 'SHA256SUMS.txt'),
      `${sha256Hex(apkBytes)}  pocket-car-control.apk\n${sha256Hex(bpBytes)}  xpeng-v1.brandpack\n`,
      'utf8',
    );

    const verified = verifyDownloadedReleaseAssets(tmpDir, 'phone');
    assert.equal(verified['pocket-car-control.apk'], sha256Hex(apkBytes));

    // Tamper 1 byte -> must reject!
    fs.writeFileSync(path.join(tmpDir, 'pocket-car-control.apk'), Buffer.from('tampered-apk'));
    assert.throws(() => verifyDownloadedReleaseAssets(tmpDir, 'phone'), /SHA-256 校验失败/);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('preview-release.yml, release-cf.yml, and publish-cf-pages.ps1 enforce dual-track isolation', () => {
  const previewWf = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/preview-release.yml'), 'utf8');
  assert.match(previewWf, /publish-preview/);
  assert.match(previewWf, /promote-preview/);
  assert.match(previewWf, /withdraw-preview/);
  assert.match(previewWf, /--prerelease/);
  assert.match(previewWf, /--latest=false/);

  const cfWf = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/release-cf.yml'), 'utf8');
  assert.match(cfWf, /preview_active/);
  assert.match(cfWf, /github\.event\.release\.prerelease != true/);

  const cfPs = fs.readFileSync(path.join(REPO_ROOT, 'scripts/publish-cf-pages.ps1'), 'utf8');
  assert.match(cfPs, /preview\.json/);
  assert.match(cfPs, /Cache-Control: no-cache, must-revalidate/);
  assert.match(cfPs, /Preview RC tag leaked into stable surface/);
});
