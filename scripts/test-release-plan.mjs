import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  ALLOWED_CHANNELS,
  COMPANION_ASSET_NAMES,
  buildReleasePlan,
  bumpPatchSemver,
  channelsAffectedByFile,
  collectRepoChannelChanges,
  compareSemver,
  decideReleasePrCiAction,
  evaluateReleasePrChecks,
  findLatestChannelTags,
  formatBeijingTime,
  inferChangedChannels,
  orchestrateReleasePrChecks,
  parseChannelKeyValueMap,
  parseChannels,
  parseGradleVersion,
  parseSemver,
  parseZeppVersion,
  readRepoReleaseState,
  redactTokens,
  resolveVersionCode,
  selectRootAndShownAssets,
  validateBrandPackInputs,
  validateChecksumLine,
  validateReleaseTag,
  verifyActiveBrandCatalog,
  verifyManifestIsolationAndFreshness,
} from './lib/release-plan.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, '..');

test('parseSemver accepts strict X.Y.Z and rejects malformed versions', () => {
  assert.equal(parseSemver('0.8.1'), '0.8.1');
  assert.equal(parseSemver(' 1.2.3 '), '1.2.3');
  assert.equal(bumpPatchSemver('1.1.9'), '1.1.10');
  assert.throws(() => parseSemver('v0.8.1'), /无效版本号/);
  assert.throws(() => parseSemver('0.8'), /无效版本号/);
  assert.throws(() => parseSemver('0.8.1-beta.1'), /无效版本号/);
  assert.throws(() => parseSemver(''), /无效版本号/);
  assert.throws(() => parseSemver('0.8.1; rm -rf /'), /无效版本号/);
});

test('compareSemver compares numeric segments properly', () => {
  assert.equal(compareSemver('0.8.1', '0.7.10'), 1);
  assert.equal(compareSemver('0.7.10', '0.8.1'), -1);
  assert.equal(compareSemver('1.0.0', '1.0.0'), 0);
  assert.equal(compareSemver('0.7.9', '0.7.10'), -1);
});

test('parseChannels enforces strict 5-channel ordering, deduplication, and rejects unknown channels', () => {
  assert.deepEqual(ALLOWED_CHANNELS, ['phone', 'wear', 'vivo', 'installer', 'zepp']);
  assert.deepEqual(parseChannels('wear,phone'), ['phone', 'wear']);
  assert.deepEqual(parseChannels('vivo，wear phone, phone'), ['phone', 'wear', 'vivo']);
  assert.deepEqual(
    parseChannels('zepp, installer, wear, phone, vivo, zepp'),
    ['phone', 'wear', 'vivo', 'installer', 'zepp'],
  );
  assert.throws(() => parseChannels(''), /不能为空/);
  assert.throws(() => parseChannels('huawei'), /未知通道/);
  assert.throws(() => parseChannels('phone,auto'), /未知通道/);
});

test('resolveVersionCode increments when blank and rejects non-increasing/invalid values', () => {
  assert.equal(resolveVersionCode('', 211, 'phone'), 212);
  assert.equal(resolveVersionCode('220', 211, 'phone'), 220);
  assert.throws(() => resolveVersionCode('211', 211, 'phone'), /严格大于/);
  assert.throws(() => resolveVersionCode('210', 211, 'phone'), /严格大于/);
  assert.throws(() => resolveVersionCode('0', 211, 'phone'), /正整数|严格大于/);
  assert.throws(() => resolveVersionCode('-5', 211, 'phone'), /正整数/);
  assert.throws(() => resolveVersionCode('212.5', 211, 'phone'), /正整数/);
});

test('parseGradleVersion and parseZeppVersion parse top-level versions and reject missing fields', () => {
  const sample = `
    android {
      defaultConfig {
        versionCode 211
        versionName '0.8.1'
      }
      productFlavors {
        legacy {
          versionCode 199
          versionName '0.6.0'
        }
      }
    }
  `;
  assert.deepEqual(parseGradleVersion(sample), { versionCode: 211, versionName: '0.8.1' });
  assert.throws(() => parseGradleVersion('android {}', 'bad.gradle'), /无法从 bad.gradle 解析/);

  const zeppJson = JSON.stringify({
    configVersion: 'v2',
    app: { appId: 1144076, version: { code: 9, name: '1.0.1' } },
  });
  assert.deepEqual(parseZeppVersion(zeppJson), { versionCode: 9, versionName: '1.0.1' });
  assert.throws(() => parseZeppVersion('{}'), /无法从 zepp\/app\.json 解析/);
});

test('validateBrandPackInputs validates filenames, existence, minPhoneVersionCode, and secret mode', () => {
  const ok = validateBrandPackInputs({
    brandPacksRaw: ' aion.json   arcfox.json ',
    minPhoneVersionCode: '203',
    existingFiles: ['aion.json', 'arcfox.json'],
    hasBrandpackKey: true,
    dryRun: false,
  });
  assert.equal(ok.brandPacks, 'aion.json arcfox.json');
  assert.equal(ok.runSignBrandPacks, true);
  assert.equal(ok.errors.length, 0);

  const dryNoKey = validateBrandPackInputs({
    brandPacksRaw: 'aion.json',
    existingFiles: ['aion.json'],
    hasBrandpackKey: false,
    dryRun: true,
  });
  assert.equal(dryNoKey.runSignBrandPacks, false);
  assert.equal(dryNoKey.warnings.length, 1);
  assert.equal(dryNoKey.errors.length, 0);

  const liveNoKey = validateBrandPackInputs({
    brandPacksRaw: 'aion.json',
    existingFiles: ['aion.json'],
    hasBrandpackKey: false,
    dryRun: false,
  });
  assert.equal(liveNoKey.errors.length, 1);

  assert.throws(() => validateBrandPackInputs({
    brandPacksRaw: '../secret.json',
    existingFiles: ['secret.json'],
  }), /仅接受 brand-packs\//);
  assert.throws(() => validateBrandPackInputs({
    brandPacksRaw: 'sub/aion.json',
    existingFiles: ['sub/aion.json'],
  }), /仅接受 brand-packs\//);
  assert.throws(() => validateBrandPackInputs({
    brandPacksRaw: 'aion.brandpack',
    existingFiles: ['aion.brandpack'],
  }), /仅接受 brand-packs\//);
  assert.throws(() => validateBrandPackInputs({
    brandPacksRaw: 'missing.json',
    existingFiles: ['aion.json'],
  }), /不存在/);
  assert.throws(() => validateBrandPackInputs({
    minPhoneVersionCode: '0',
  }), /正整数/);
});

test('validateReleaseTag strictly isolates every channel tag pattern', () => {
  assert.deepEqual(validateReleaseTag('companion', 'v0.8.1'), { kind: 'companion', tag: 'v0.8.1', version: '0.8.1' });
  assert.deepEqual(validateReleaseTag('installer', 'installer-v0.6.6'), { kind: 'installer', tag: 'installer-v0.6.6', version: '0.6.6' });
  assert.deepEqual(validateReleaseTag('vivo', 'vivo-v0.7.6'), { kind: 'vivo', tag: 'vivo-v0.7.6', version: '0.7.6' });
  assert.deepEqual(validateReleaseTag('zepp', 'zepp-v0.1.0'), { kind: 'zepp', tag: 'zepp-v0.1.0', version: '0.1.0' });
  assert.deepEqual(validateReleaseTag('archive', 'phone-v0.8.1'), { kind: 'archive', tag: 'phone-v0.8.1', version: '0.8.1' });

  assert.throws(() => validateReleaseTag('companion', 'phone-v0.8.1'), /Invalid companion release tag/);
  assert.throws(() => validateReleaseTag('vivo', 'v0.7.6'), /Invalid vivo release tag/);
  assert.throws(() => validateReleaseTag('vivo', 'zepp-v0.1.0'), /Invalid vivo release tag/);
  assert.throws(() => validateReleaseTag('zepp', 'wear-v0.7.7'), /Invalid zepp release tag/);
  assert.throws(() => validateReleaseTag('archive', 'vivo-v0.7.6'), /Invalid archive release tag/);
  assert.throws(() => validateReleaseTag('archive', 'zepp-v0.1.0'), /Invalid archive release tag/);
});

test('validateChecksumLine enforces exact SHA-256 and English-only asset filenames (rejecting Chinese zepp .zab names)', () => {
  const hash = 'a'.repeat(64);
  assert.deepEqual(validateChecksumLine(`${hash}  pocket-car-control.apk`), {
    digest: hash,
    name: 'pocket-car-control.apk',
    ext: 'apk',
    isBrandpack: false,
  });
  assert.equal(validateChecksumLine(`${hash}  aion-v1.brandpack`).isBrandpack, true);
  assert.equal(validateChecksumLine(`${hash}  wrist-car-control-zepp-0.1.0.zab`).ext, 'zab');

  assert.throws(() => validateChecksumLine(`${hash}  1144076-口袋车控-1.0.1-20261231.zab`), /Invalid checksum line/);
  assert.throws(() => validateChecksumLine(`${'a'.repeat(63)}  pocket-car-control.apk`), /Invalid checksum line/);
  assert.throws(() => validateChecksumLine(`${hash}  ../evil.apk`), /Invalid checksum line/);
  assert.throws(() => validateChecksumLine(`${hash}  script.sh`), /Invalid checksum line/);
});

test('selectRootAndShownAssets tracks newest phone-v* and excludes vivo/zepp/.brandpack', () => {
  const companion = {
    tag_name: 'v0.7.2',
    assets: [
      { name: 'pocket-car-control.apk' },
      { name: 'wrist-car-control-watch.apk' },
      { name: 'wrist-car-control.rpk' },
      { name: 'wrist-car-control-lite.rpk' },
      { name: 'aion-v1.brandpack' },
    ],
  };
  const phoneNew = {
    tag_name: 'phone-v0.8.1',
    assets: [
      { name: 'pocket-car-control.apk' },
      { name: 'wrist-car-control-vivo-0.7.6.rpk' },
      { name: 'wrist-car-control-vivo-lite-0.7.6.rpk' },
      { name: 'wrist-car-control-zepp-0.1.0.zab' },
    ],
  };
  const wearNew = {
    tag_name: 'wear-v0.7.7',
    assets: [
      { name: 'wrist-car-control-watch.apk' },
      { name: 'wrist-car-control.rpk' },
      { name: 'wrist-car-control-lite.rpk' },
    ],
  };

  const result = selectRootAndShownAssets({
    companionRelease: companion,
    channelReleases: [wearNew, phoneNew],
  });

  assert.equal(result.rootRelease.tag_name, 'phone-v0.8.1');
  assert.deepEqual(
    result.rootRelease.assets.map((a) => a.name),
    ['pocket-car-control.apk'],
  );
  assert.equal(result.shownAssets['pocket-car-control.apk'].tag, 'phone-v0.8.1');
  assert.equal(result.shownAssets['wrist-car-control.rpk'].tag, 'wear-v0.7.7');
  assert.equal(JSON.stringify(result.updatesCatalogReleases).includes('brandpack'), false);
  assert.equal(JSON.stringify(result.updatesCatalogReleases).includes('vivo'), false);
  assert.equal(JSON.stringify(result.updatesCatalogReleases).includes('zepp'), false);

  assert.throws(() => selectRootAndShownAssets({
    companionRelease: { tag_name: 'v0.7.2', assets: [{ name: 'pocket-car-control.apk' }] },
    channelReleases: [],
    companionNames: COMPANION_ASSET_NAMES,
  }), /Missing latest release asset/);
});

test('verifyManifestIsolationAndFreshness catches vivo/zepp/.brandpack leaks, stale versions, and bad JSON', () => {
  const cleanMain = JSON.stringify({ tag_name: 'phone-v0.8.1', assets: [{ name: 'pocket-car-control.apk' }] });
  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: cleanMain,
    forbidLeak: true,
    targetVersion: '0.8.1',
  }).ok, true);

  const vivoLeak = JSON.stringify({ tag_name: 'phone-v0.8.1', assets: [{ name: 'wrist-car-control-vivo-0.7.6.rpk' }] });
  const vivoRes = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: vivoLeak,
    forbidLeak: true,
    targetVersion: '0.8.1',
  });
  assert.equal(vivoRes.ok, false);
  assert.match(vivoRes.errors[0], /vivo/);

  const validVivoLatest = JSON.stringify({
    tag_name: 'vivo-v0.7.7',
    prerelease: true,
    assets: [
      { name: 'wrist-car-control-vivo-0.7.7.rpk' },
      { name: 'wrist-car-control-vivo-lite-0.7.7.rpk' },
    ],
  });
  const vivoLatestCheck = verifyManifestIsolationAndFreshness({
    name: 'vivo latest.json',
    rawText: validVivoLatest,
    forbidLeak: false,
    targetVersion: '0.7.7',
    runVivo: true,
  });
  assert.equal(vivoLatestCheck.ok, true);
  assert.match(vivoLatestCheck.note, /含标准版 \+ Lite 双包/);

  const bpLeak = JSON.stringify({ tag_name: 'phone-v0.8.1', assets: [{ name: 'aion-v1.brandpack' }] });
  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: bpLeak,
    forbidLeak: true,
    targetVersion: '0.8.1',
  }).ok, false);

  const zeppLeak = JSON.stringify({ tag_name: 'phone-v0.8.1', assets: [{ name: 'wrist-car-control-zepp-0.1.0.zab' }] });
  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: zeppLeak,
    forbidLeak: true,
    targetVersion: '0.8.1',
  }).ok, false);

  const rcLeak = JSON.stringify({ tag_name: 'phone-v0.8.1-rc.1', assets: [{ name: 'pocket-car-control.apk' }] });
  const rcLeakRes = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: rcLeak,
    forbidLeak: true,
    targetVersion: '0.8.1',
  });
  assert.equal(rcLeakRes.ok, false);
  assert.match(rcLeakRes.errors[0], /-rc\./);

  const prereleaseLeak = JSON.stringify({
    releases: [{ tag_name: 'phone-v0.8.1', prerelease: true, assets: [{ name: 'pocket-car-control.apk' }] }],
  });
  const prereleaseRes = verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: prereleaseLeak,
    forbidLeak: true,
    targetVersion: '0.8.1',
  });
  assert.equal(prereleaseRes.ok, false);
  assert.match(prereleaseRes.errors[0], /prerelease/);

  const stale = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: JSON.stringify({ tag_name: 'phone-v0.8.0' }),
    forbidLeak: true,
    targetVersion: '0.8.1',
  });
  assert.equal(stale.ok, false);
  assert.match(stale.errors[0], /版本不新鲜/);

  const badJson = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: '<html>502</html>',
    forbidLeak: true,
  });
  assert.equal(badJson.ok, false);
  assert.match(badJson.errors[0], /JSON 解析失败/);
});

test('per-channel diff inference: modifying only android/app/ bumps ONLY phone and skips all wearable/installer channels', () => {
  const allVersions = {
    phone: { versionName: '1.1.9', versionCode: 273 },
    wear: { versionName: '1.1.9', versionCode: 195 },
    vivo: { versionName: '1.1.9', versionCode: 31 },
    installer: { versionName: '1.0.5', versionCode: 110 },
    zepp: { versionName: '1.0.1', versionCode: 9 },
  };

  assert.deepEqual(
    channelsAffectedByFile('android/app/src/main/java/com/otrong/carcontrol/phone/ActionRouter.java'),
    ['phone'],
  );

  const inferred = inferChangedChannels({
    changedFiles: [
      'android/app/src/main/java/com/otrong/carcontrol/phone/ActionRouter.java',
      'android/app/src/test/java/com/otrong/carcontrol/phone/ActionRouterTest.java',
      'CHANGELOG.md',
    ],
  });
  assert.deepEqual(inferred.channels, ['phone']);

  // End-to-end verification in a temporary git repository with real per-channel tags
  const tmpRepo = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-diff-phone-only-'));
  try {
    const git = (...args) => execFileSync('git', args, { cwd: tmpRepo, encoding: 'utf8' });
    git('init');
    git('config', 'user.name', 'test');
    git('config', 'user.email', 'test@example.com');
    for (const rel of [
      'android/app/src/main/java/App.java',
      'android/watch/src/main/java/Watch.java',
      'band/src/manifest.json',
      'vivo/watch/src/manifest.json',
      'android/installer/src/main/java/Inst.java',
      'zepp/app.json',
      'protocol/band-message-v1-fixtures.json',
    ]) {
      fs.mkdirSync(path.join(tmpRepo, path.dirname(rel)), { recursive: true });
      fs.writeFileSync(path.join(tmpRepo, rel), 'baseline\n', 'utf8');
    }
    git('add', '-A');
    git('commit', '-m', 'baseline');
    git('tag', 'phone-v1.1.9');
    git('tag', 'wear-v1.1.9');
    git('tag', 'vivo-v1.1.9');
    git('tag', 'installer-v1.0.5');
    git('tag', 'zepp-v1.0.1');

    // Commit touching ONLY android/app/
    fs.writeFileSync(path.join(tmpRepo, 'android/app/src/main/java/App.java'), 'phone-change\n', 'utf8');
    git('add', '-A');
    git('commit', '-m', 'feat(phone): update cockpit');

    const repoDiff = collectRepoChannelChanges(tmpRepo);
    assert.deepEqual(repoDiff.inferredChannels, ['phone']);

    const plan = buildReleasePlan({
      channelsRaw: 'auto',
      changedFilesByChannel: repoDiff.changedFilesByChannel,
      lastTags: repoDiff.lastTags,
      lastTagVersions: repoDiff.lastTagVersions,
      currentVersions: allVersions,
      dryRun: false,
      mainCiOk: true,
    });

    assert.equal(plan.errors.length, 0);
    assert.deepEqual(plan.channels, ['phone']);
    assert.deepEqual(plan.targets, { phone: '1.1.10' });
    assert.equal(plan.runPhone, true);
    assert.equal(plan.runWear, false);
    assert.equal(plan.runVivo, false);
    assert.equal(plan.runInstaller, false);
    assert.equal(plan.runZepp, false);
    assert.equal(plan.phoneCode, 274);
    assert.equal(plan.wearCode, null);
    assert.equal(plan.vivoCode, null);
    assert.equal(plan.installerCode, null);
    assert.equal(plan.zeppCode, null);
    assert.equal(plan.githubOutputs.targets_json, '{"phone":"1.1.10"}');
  } finally {
    fs.rmSync(tmpRepo, { recursive: true, force: true });
  }
});

test('per-channel diff inference: protocol/ changes automatically link dependent wearable channels with independent per-channel targets', () => {
  const allVersions = {
    phone: { versionName: '1.1.9', versionCode: 273 },
    wear: { versionName: '1.1.9', versionCode: 195 },
    vivo: { versionName: '1.1.9', versionCode: 31 },
    installer: { versionName: '1.0.5', versionCode: 110 },
    zepp: { versionName: '1.0.1', versionCode: 9 },
  };

  // 1. protocol/wear-garage-session-core.mjs links its synced wearable dependents (vivo + zepp)
  const sessionCorePlan = buildReleasePlan({
    channelsRaw: 'auto',
    changedFiles: ['protocol/wear-garage-session-core.mjs'],
    currentVersions: allVersions,
    hasVivoCreds: true,
    dryRun: false,
    mainCiOk: true,
  });
  assert.equal(sessionCorePlan.errors.length, 0);
  assert.deepEqual(sessionCorePlan.channels, ['vivo', 'zepp']);
  assert.deepEqual(sessionCorePlan.targets, {
    vivo: '1.1.10',
    zepp: '1.0.2',
  });
  assert.equal(sessionCorePlan.runPhone, false);
  assert.equal(sessionCorePlan.runWear, false);
  assert.equal(sessionCorePlan.runInstaller, false);
  assert.equal(sessionCorePlan.runVivo, true);
  assert.equal(sessionCorePlan.runZepp, true);
  assert.equal(sessionCorePlan.vivoCode, 32);
  assert.equal(sessionCorePlan.zeppCode, 10);

  // 2. protocol/band-message-v1-fixtures.json links all three wearable channels (wear + vivo + zepp)
  const contractPlan = buildReleasePlan({
    channelsRaw: 'auto',
    changedFiles: ['protocol/band-message-v1-fixtures.json'],
    currentVersions: allVersions,
    hasVivoCreds: true,
    dryRun: false,
    mainCiOk: true,
  });
  assert.equal(contractPlan.errors.length, 0);
  assert.deepEqual(contractPlan.channels, ['wear', 'vivo', 'zepp']);
  assert.deepEqual(contractPlan.targets, {
    wear: '1.1.10',
    vivo: '1.1.10',
    zepp: '1.0.2',
  });
  assert.equal(contractPlan.releaseBranch, 'release/wear-v1.1.10-vivo-v1.1.10-zepp-v1.0.2');

  // 3. Divergent per-channel tags: vivo already tagged at HEAD while zepp lags behind protocol/ commit -> only zepp bumps
  const divergentPlan = buildReleasePlan({
    channelsRaw: 'auto',
    changedFilesByChannel: {
      phone: [],
      wear: [],
      vivo: [],
      installer: [],
      zepp: ['protocol/wear-garage-session-core.mjs', 'zepp/shared/wear-session-core.mjs'],
    },
    channelVersions: 'zepp=1.1.0',
    channelVersionCodes: 'zepp=12',
    currentVersions: allVersions,
    dryRun: false,
    mainCiOk: true,
  });
  assert.deepEqual(divergentPlan.channels, ['zepp']);
  assert.deepEqual(divergentPlan.targets, { zepp: '1.1.0' });
  assert.equal(divergentPlan.zeppCode, 12);
  assert.deepEqual(parseChannelKeyValueMap('phone=1.2.0, installer=1.0.6'), {
    phone: '1.2.0',
    installer: '1.0.6',
  });

  // 4. findLatestChannelTags ignores -rc.N preview tags and picks highest SemVer per channel
  const tagLookup = findLatestChannelTags([
    'v1.0.8',
    'phone-v1.1.9',
    'phone-v1.1.10-rc.1',
    'wear-v1.1.8',
    'wear-v1.1.9',
    'vivo-v1.1.9',
    'installer-v1.0.5',
    'installer-v1.1.7-rc.1',
    'zepp-v1.0.0',
    'zepp-v1.0.1',
  ]);
  assert.deepEqual(tagLookup.lastTags, {
    phone: 'phone-v1.1.9',
    wear: 'wear-v1.1.9',
    vivo: 'vivo-v1.1.9',
    installer: 'installer-v1.0.5',
    zepp: 'zepp-v1.0.1',
  });
});

test('verifyManifestIsolationAndFreshness independently checks freshness per targets[ch] and skips unchanged channels', () => {
  // Scenario A: Only phone bumped to 1.1.10; wear (1.1.9), installer (1.0.5), vivo (1.1.9), zepp (1.0.1) unchanged.
  const phoneOnlyTargets = { phone: '1.1.10' };

  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: JSON.stringify({ tag_name: 'phone-v1.1.10', assets: [{ name: 'pocket-car-control.apk' }] }),
    forbidLeak: true,
    targets: phoneOnlyTargets,
  }).ok, true);

  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: JSON.stringify({ tag_name: 'phone-v1.1.9', assets: [{ name: 'pocket-car-control.apk' }] }),
    forbidLeak: true,
    targets: phoneOnlyTargets,
  }).ok, false);

  // updates/latest.json has phone-v1.1.10 + unchanged wear-v1.1.9 -> passes!
  const updatesWithUnchangedWear = JSON.stringify({
    releases: [
      { tag_name: 'phone-v1.1.10', prerelease: false, assets: [{ name: 'pocket-car-control.apk' }] },
      { tag_name: 'wear-v1.1.9', prerelease: false, assets: [{ name: 'wrist-car-control.rpk' }] },
    ],
  });
  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: updatesWithUnchangedWear,
    forbidLeak: true,
    targets: phoneOnlyTargets,
  }).ok, true);

  // Unchanged installer, vivo, zepp skip freshness checks and pass cleanly while keeping isolation rules intact.
  const unchangedInstaller = verifyManifestIsolationAndFreshness({
    name: 'installer latest.json',
    rawText: JSON.stringify({ tag_name: 'installer-v1.0.5', prerelease: false, assets: [{ name: 'wrist-car-control-installer.apk' }] }),
    forbidLeak: true,
    targets: phoneOnlyTargets,
  });
  assert.equal(unchangedInstaller.ok, true);
  assert.match(unchangedInstaller.note, /installer 未变更跳过新鲜度校验/);

  const unchangedVivo = verifyManifestIsolationAndFreshness({
    name: 'vivo latest.json',
    rawText: JSON.stringify({
      tag_name: 'vivo-v1.1.9',
      prerelease: true,
      assets: [
        { name: 'wrist-car-control-vivo-1.1.9.rpk' },
        { name: 'wrist-car-control-vivo-lite-1.1.9.rpk' },
      ],
    }),
    forbidLeak: false,
    targets: phoneOnlyTargets,
  });
  assert.equal(unchangedVivo.ok, true);
  assert.match(unchangedVivo.note, /vivo 未变更跳过新鲜度校验/);

  const unchangedZepp = verifyManifestIsolationAndFreshness({
    name: 'zepp latest.json',
    rawText: JSON.stringify({
      tag_name: 'zepp-v1.0.1',
      prerelease: true,
      assets: [{ name: 'wrist-car-control-zepp-1.0.1.zab' }],
    }),
    forbidLeak: false,
    targets: phoneOnlyTargets,
  });
  assert.equal(unchangedZepp.ok, true);
  assert.match(unchangedZepp.note, /zepp 未变更跳过新鲜度校验/);

  // Scenario B: Only wear bumped to 1.1.10 while phone stays at 1.1.9 (or phone is already 1.1.10 and wear is stale 1.1.9)
  const wearOnlyTargets = { wear: '1.1.10' };
  const mainSkippedWhenPhoneUnchanged = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: JSON.stringify({ tag_name: 'phone-v1.1.9', assets: [{ name: 'pocket-car-control.apk' }] }),
    forbidLeak: true,
    targets: wearOnlyTargets,
  });
  assert.equal(mainSkippedWhenPhoneUnchanged.ok, true);
  assert.match(mainSkippedWhenPhoneUnchanged.note, /phone 未变更跳过新鲜度校验/);

  // Stale wear-v1.1.9 in updates/latest.json MUST fail even though phone-v1.1.10 contains the substring "1.1.10"!
  const staleWearRes = verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: updatesWithUnchangedWear,
    forbidLeak: true,
    targets: wearOnlyTargets,
  });
  assert.equal(staleWearRes.ok, false);
  assert.match(staleWearRes.errors[0], /wear=1\.1\.10/);

  // Scenario C: installer & zepp changed -> verify freshness + prerelease isolation + English .zab filename
  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'installer latest.json',
    rawText: JSON.stringify({ tag_name: 'installer-v1.0.5', prerelease: false }),
    forbidLeak: true,
    targets: { installer: '1.0.6' },
  }).ok, false);

  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'installer latest.json',
    rawText: JSON.stringify({ tag_name: 'installer-v1.0.6', prerelease: false }),
    forbidLeak: true,
    targets: { installer: '1.0.6' },
  }).ok, true);

  assert.equal(verifyManifestIsolationAndFreshness({
    name: 'zepp latest.json',
    rawText: JSON.stringify({
      tag_name: 'zepp-v1.0.2',
      prerelease: true,
      assets: [{ name: 'wrist-car-control-zepp-1.0.2.zab' }],
    }),
    forbidLeak: false,
    targets: { zepp: '1.0.2' },
  }).ok, true);

  // Zepp with prerelease:false violates isolation redline
  const nonPrereleaseZepp = verifyManifestIsolationAndFreshness({
    name: 'zepp latest.json',
    rawText: JSON.stringify({
      tag_name: 'zepp-v1.0.2',
      prerelease: false,
      assets: [{ name: 'wrist-car-control-zepp-1.0.2.zab' }],
    }),
    forbidLeak: false,
    targets: { zepp: '1.0.2' },
  });
  assert.equal(nonPrereleaseZepp.ok, false);
  assert.match(nonPrereleaseZepp.errors[0], /prerelease 必须为 true/);
});

test('buildReleasePlan handles dry-run warnings vs live errors cleanly', () => {
  const baseVersions = {
    phone: { versionName: '0.8.1', versionCode: 211 },
    wear: { versionName: '0.7.7', versionCode: 148 },
    vivo: { versionName: '0.7.6', versionCode: 9 },
  };

  const dry = buildReleasePlan({
    version: '0.8.2',
    channelsRaw: 'vivo,phone',
    dryRun: true,
    hasBrandpackKey: false,
    hasVivoCreds: false,
    existingTags: ['phone-v0.8.2'],
    currentVersions: baseVersions,
    mainCiOk: false,
  });
  assert.equal(dry.channelsCsv, 'phone,vivo');
  assert.deepEqual(dry.targets, { phone: '0.8.2', vivo: '0.8.2' });
  assert.equal(dry.phoneCode, 212);
  assert.equal(dry.vivoCode, 10);
  assert.equal(dry.errors.length, 0);
  assert.equal(dry.warnings.length, 3);
  assert.equal(dry.githubOutputs.run_wear, 'false');
  assert.match(dry.summaryMarkdown, /显式 `workflow_dispatch` 触发 `build\.yml`/);

  const withPat = buildReleasePlan({
    version: '0.8.2',
    channelsRaw: 'phone',
    dryRun: true,
    hasReleaseTrainToken: true,
    currentVersions: baseVersions,
    mainCiOk: true,
  });
  assert.equal(withPat.hasReleaseTrainToken, true);
  assert.match(withPat.summaryMarkdown, /RELEASE_TRAIN_TOKEN/);

  const live = buildReleasePlan({
    version: '0.8.2',
    channelsRaw: 'vivo,phone',
    dryRun: false,
    hasBrandpackKey: false,
    hasVivoCreds: false,
    existingTags: ['phone-v0.8.2'],
    currentVersions: baseVersions,
    mainCiOk: false,
  });
  assert.equal(live.errors.length, 3);
});

test('verifyActiveBrandCatalog validates real repository active-brands.json and detects anomalies', () => {
  const active = JSON.parse(fs.readFileSync(path.join(REPO_ROOT, 'brand-packs/active-brands.json'), 'utf8'));
  const realCheck = verifyActiveBrandCatalog({ activeBrandIds: active.brands });
  assert.equal(realCheck.ok, true);
  assert.ok(realCheck.count >= 33);

  assert.equal(verifyActiveBrandCatalog({ activeBrandIds: ['byd', 'byd'] }).ok, false);
  assert.equal(verifyActiveBrandCatalog({ activeBrandIds: ['BYD'] }).ok, false);
  assert.equal(verifyActiveBrandCatalog({ activeBrandIds: ['byd', 'nio'], maxBrands: 1 }).ok, false);
  assert.equal(verifyActiveBrandCatalog({ activeBrandIds: ['byd', 'nio'], catalogBrandIds: ['byd'] }).ok, false);
  assert.equal(verifyActiveBrandCatalog({ activeBrandIds: ['byd'], catalogBrandIds: ['byd', 'extra'] }).ok, false);

  const mixedCheck = verifyActiveBrandCatalog({
    activeBrandIds: [
      'byd',
      { id: 'ninebot', vehicle_type: 'two_wheel', minPhoneVersionCode: 218 },
      { id: 'yadea', vehicle_type: 'two_wheel', minPhoneVersionCode: 218 },
      { id: 'nio' },
    ],
    catalogBrandIds: ['byd', 'ninebot', 'yadea', 'nio'],
  });
  assert.equal(mixedCheck.ok, true);
  assert.equal(mixedCheck.entries[0].vehicleType, 'car');
  assert.equal(mixedCheck.entries[1].vehicleType, 'two_wheel');
  assert.equal(mixedCheck.entries[1].minPhoneVersionCode, 218);
  assert.equal(mixedCheck.entries[3].vehicleType, 'car');

  assert.equal(verifyActiveBrandCatalog({
    activeBrandIds: [{ id: 'ninebot', vehicle_type: 'bicycle' }],
  }).ok, false);
  assert.equal(verifyActiveBrandCatalog({
    activeBrandIds: [{ id: 'ninebot', vehicle_type: 'two_wheel', minPhoneVersionCode: 0 }],
  }).ok, false);
});

test('readRepoReleaseState and CLI plan dry-run work on real repo across all 5 channels without side effects', () => {
  const state = readRepoReleaseState(REPO_ROOT);
  assert.ok(state.currentVersions.phone.versionCode > 0);
  assert.ok(state.currentVersions.wear.versionCode > 0);
  assert.ok(state.currentVersions.vivo.versionCode > 0);
  assert.ok(state.currentVersions.installer.versionCode > 0);
  assert.ok(state.currentVersions.zepp.versionCode > 0);
  assert.ok(state.existingBrandPackFiles.includes('aion.json'));

  const stdout = execFileSync(
    process.execPath,
    [path.join(REPO_ROOT, 'scripts/lib/release-plan.mjs'), 'plan', '--repo-root', REPO_ROOT],
    {
      encoding: 'utf8',
      env: {
        ...process.env,
        INPUT_VERSION: '99.0.0',
        INPUT_CHANNELS: 'phone,wear,installer,zepp',
        DRY_RUN: 'true',
        MAIN_CI_OK: 'true',
        HAS_BRANDPACK_KEY: 'false',
        HAS_VIVO_CREDS: 'false',
        HAS_INSTALLER_CREDS: 'true',
        GITHUB_OUTPUT: '',
        GITHUB_STEP_SUMMARY: '',
      },
    },
  );
  assert.match(stdout, /Release Train 编排计划/);
  assert.match(stdout, /phone-v99\.0\.0/);
  assert.match(stdout, /wear-v99\.0\.0/);
  assert.match(stdout, /installer-v99\.0\.0/);
  assert.match(stdout, /zepp-v99\.0\.0/);
});

test('release-cf.yml and publish-cf-pages.ps1 guard against oversized historical archive assets', () => {
  const wf = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/release-cf.yml'), 'utf8');
  assert.match(wf, /\$cfMaxAssetBytes\s*=\s*25690112/);
  assert.match(wf, /\$activeTags\.Contains\(\$rec\.tag_name\)/);
  assert.match(wf, /Write-Warning\s+"Skipping historical archive release/);

  const ps = fs.readFileSync(path.join(REPO_ROOT, 'scripts/publish-cf-pages.ps1'), 'utf8');
  assert.match(ps, /\[int64\]\$MaxAssetBytes\s*=\s*25690112/);
  assert.match(ps, /function Copy-VerifiedRelease\([^)]*\[switch\]\$AllowOversizedSkip\)/);
  assert.match(ps, /Write-Warning\s+"Skipping oversized historical archive asset/);
  assert.match(ps, /throw\s+"Active release asset \$ReleaseTag\/\$name exceeds Cloudflare Pages single-file limit/);
  assert.match(ps, /-AllowOversizedSkip:\(-not \$isActiveArchive\)/);
  assert.match(ps, /Remove-Item\s+-LiteralPath\s+\$versionDir\s+-Recurse\s+-Force/);
});

test('formatBeijingTime and redactTokens enforce UTC+8 timestamps and token scrubbing', () => {
  const ts = Date.UTC(2026, 11, 29, 6, 42, 23); // 2026-12-29T06:42:23Z -> 14:42:23 UTC+8
  assert.equal(formatBeijingTime(ts), '2026-12-29 14:42:23 UTC+8');

  const sample = 'err with ghp_1234567890abcdefABCDEF and ghs_secretToken99 and github_pat_11AABB_xyz';
  const scrubbed = redactTokens(sample);
  assert.equal(scrubbed.includes('ghp_'), false);
  assert.equal(scrubbed.includes('ghs_'), false);
  assert.equal(scrubbed.includes('github_pat_'), false);
  assert.match(scrubbed, /\[REDACTED_TOKEN\]/);
});

test('decideReleasePrCiAction handles GITHUB_TOKEN zero-run, action_required, PAT approval, and real failure', () => {
  const sha = 'a14687f7cb968596323bdcf04f4f78beaf831baf';

  // 1. No runs and no check-runs triggered by GITHUB_TOKEN
  const noCi = decideReleasePrCiAction({ workflowRuns: [], checkRuns: [], headSha: sha });
  assert.equal(noCi.action, 'dispatch_workflow');
  assert.equal(noCi.reason, 'no_ci_triggered_by_pr_token');

  // 2. Exact 1.1.3 PR #615 state: pull_request run in action_required with 0 check-runs under GITHUB_TOKEN
  const actionReqDefault = decideReleasePrCiAction({
    workflowRuns: [{ id: 52466544630, head_sha: sha, status: 'completed', conclusion: 'action_required' }],
    checkRuns: [],
    headSha: sha,
    canApproveRuns: false,
  });
  assert.equal(actionReqDefault.action, 'dispatch_workflow');
  assert.equal(actionReqDefault.reason, 'pull_request_run_action_required_fallback_dispatch');
  assert.equal(actionReqDefault.blockedRunId, 52466544630);

  // 3. PAT / App token can try approving once, then fall back to dispatch if already attempted
  const actionReqPat = decideReleasePrCiAction({
    workflowRuns: [{ id: 52466544630, head_sha: sha, status: 'completed', conclusion: 'action_required' }],
    checkRuns: [],
    headSha: sha,
    canApproveRuns: true,
    attemptedApprovalRunIds: new Set(),
  });
  assert.equal(actionReqPat.action, 'approve_run');
  assert.equal(actionReqPat.runId, 52466544630);

  const actionReqAfterAttempt = decideReleasePrCiAction({
    workflowRuns: [{ id: 52466544630, head_sha: sha, status: 'completed', conclusion: 'action_required' }],
    checkRuns: [],
    headSha: sha,
    canApproveRuns: true,
    attemptedApprovalRunIds: new Set([52466544630]),
  });
  assert.equal(actionReqAfterAttempt.action, 'dispatch_workflow');

  // 4. Active native pull_request run -> reuse without duplicate dispatch
  const active = decideReleasePrCiAction({
    workflowRuns: [{ id: 1001, head_sha: sha, status: 'in_progress', conclusion: null }],
    checkRuns: [],
    headSha: sha,
  });
  assert.equal(active.action, 'none');
  assert.equal(active.runId, 1001);

  // 5. Real failed 'build' check-run -> do not re-dispatch infinitely
  const failed = decideReleasePrCiAction({
    workflowRuns: [{ id: 1002, head_sha: sha, status: 'completed', conclusion: 'failure' }],
    checkRuns: [{ id: 2002, name: 'build', status: 'completed', conclusion: 'failure', app: { slug: 'github-actions' } }],
    headSha: sha,
  });
  assert.equal(failed.action, 'none');
  assert.equal(failed.reason, 'existing_required_check_completed_non_success');
});

test('evaluateReleasePrChecks waits cleanly on 0 check-runs, ignores 3rd-party ghost apps, and catches tracked workflow failure', () => {
  // 0 check-runs right after dispatch (fixes `gh pr checks --watch` exit code 1!)
  const waitingJob = evaluateReleasePrChecks({
    checkRuns: [],
    trackedRun: { id: 52466694241, status: 'queued', conclusion: null, html_url: 'https://example.com/run/1' },
  });
  assert.equal(waitingJob.state, 'pending');
  assert.match(waitingJob.summaryLine, /waiting_for_job_registration/);

  // Tracked workflow failed before creating check-run -> fail fast
  const startupFail = evaluateReleasePrChecks({
    checkRuns: [],
    trackedRun: { id: 52466694241, status: 'completed', conclusion: 'startup_failure', html_url: 'https://example.com/run/1' },
  });
  assert.equal(startupFail.state, 'failed');
  assert.match(startupFail.failureReason, /tracked_workflow_startup_failure/);

  // Non-GitHub-Actions queued check-runs (e.g. vercel / travis-ci) do NOT block when required 'build' passes
  const passedWithThirdParty = evaluateReleasePrChecks({
    checkRuns: [
      { id: 10, name: 'Vercel Preview', status: 'queued', conclusion: null, app: { slug: 'vercel' } },
      { id: 11, name: 'Stacked dry-run merge check', status: 'completed', conclusion: 'success', app: { slug: 'github-actions' } },
      { id: 12, name: 'build', status: 'completed', conclusion: 'success', app: { slug: 'github-actions' } },
    ],
  });
  assert.equal(passedWithThirdParty.state, 'passed');
  assert.match(passedWithThirdParty.summaryLine, /Stacked dry-run merge check:completed\/success/);
});

test('orchestrateReleasePrChecks reproduces 1.1.3 GITHUB_TOKEN scenario and passes via explicit workflow_dispatch', async () => {
  const sha = 'a14687f7cb968596323bdcf04f4f78beaf831baf';
  let fakeNow = Date.UTC(2026, 11, 29, 6, 42, 23);
  const dispatched = [];
  const logs = [];
  const summaries = [];

  let wfStage = 0;
  let checkStage = 0;

  const result = await orchestrateReleasePrChecks({
    repo: 'zjs215/pocket-car-control',
    prNumber: 615,
    prUrl: 'https://github.com/zjs215/pocket-car-control/pull/615',
    branch: 'release/v1.1.3',
    headSha: sha,
    tokenSource: 'GITHUB_TOKEN',
    timeoutMs: 600_000,
    pollIntervalMs: 20_000,
    io: {
      now: () => fakeNow,
      sleep: async (ms) => { fakeNow += ms; },
      log: (msg) => logs.push(msg),
      writeSummary: (md) => summaries.push(md),
      dispatchWorkflow: async (wf, ref) => {
        dispatched.push({ wf, ref });
        if (wf === 'build.yml') wfStage = 1;
      },
      listWorkflowRuns: async () => {
        if (wfStage === 0) {
          return [{
            id: 52466544630,
            event: 'pull_request',
            head_sha: sha,
            status: 'completed',
            conclusion: 'action_required',
            html_url: 'https://github.com/zjs215/pocket-car-control/actions/runs/52466544630',
          }];
        }
        return [
          {
            id: 52466694241,
            event: 'workflow_dispatch',
            head_sha: sha,
            status: checkStage >= 2 ? 'completed' : 'in_progress',
            conclusion: checkStage >= 2 ? 'success' : null,
            html_url: 'https://github.com/zjs215/pocket-car-control/actions/runs/52466694241',
          },
          {
            id: 52466544630,
            event: 'pull_request',
            head_sha: sha,
            status: 'completed',
            conclusion: 'action_required',
          },
        ];
      },
      listCheckRuns: async () => {
        checkStage += 1;
        if (checkStage <= 2) return []; // 0 check-runs initially!
        if (checkStage === 3) {
          return [{
            id: 162308320194,
            name: 'build',
            status: 'in_progress',
            conclusion: null,
            app: { slug: 'github-actions' },
          }];
        }
        return [{
          id: 162308320194,
          name: 'build',
          status: 'completed',
          conclusion: 'success',
          app: { slug: 'github-actions' },
          html_url: 'https://github.com/zjs215/pocket-car-control/actions/runs/52466694241/job/162308320194',
        }];
      },
    },
  });

  assert.equal(result.ok, true);
  assert.equal(result.dispatched, true);
  assert.equal(result.trackedRunId, 52466694241);
  assert.deepEqual(dispatched, [
    { wf: 'build.yml', ref: 'release/v1.1.3' },
    { wf: 'train-conflict-check.yml', ref: 'release/v1.1.3' },
  ]);
  assert.ok(logs.every((l) => l.includes('UTC+8')));
  assert.ok(summaries.some((s) => s.includes('升号 PR 必选检查已通过')));
});

test('orchestrateReleasePrChecks reuses native PAT pull_request checks and enforces timeout/failure diagnostics', async () => {
  const sha = '0c38c6e76ce08ba592bb5767c71b2cdf505992ce';
  let fakeNow = Date.UTC(2026, 11, 29, 6, 50, 0);
  let dispatchCalls = 0;

  // Native PAT run passes without dispatching workflow_dispatch
  const patOk = await orchestrateReleasePrChecks({
    repo: 'zjs215/pocket-car-control',
    prNumber: 615,
    branch: 'release/v1.1.3',
    headSha: sha,
    tokenSource: 'RELEASE_TRAIN_TOKEN',
    io: {
      now: () => fakeNow,
      sleep: async (ms) => { fakeNow += ms; },
      log: () => {},
      dispatchWorkflow: async () => { dispatchCalls += 1; },
      listWorkflowRuns: async () => [{
        id: 52467618886,
        event: 'pull_request',
        head_sha: sha,
        status: 'completed',
        conclusion: 'success',
      }],
      listCheckRuns: async () => [{
        id: 162311349134,
        name: 'build',
        status: 'completed',
        conclusion: 'success',
        app: { slug: 'github-actions' },
      }],
    },
  });
  assert.equal(patOk.ok, true);
  assert.equal(patOk.dispatched, false);
  assert.equal(dispatchCalls, 0);

  // Timeout scenario produces structured UTC+8 summary and throws instead of hanging silently
  let timeoutClock = Date.UTC(2026, 11, 29, 7, 0, 0);
  const timeoutSummaries = [];
  await assert.rejects(
    () => orchestrateReleasePrChecks({
      repo: 'zjs215/pocket-car-control',
      prNumber: 615,
      branch: 'release/v1.1.3',
      headSha: sha,
      tokenSource: 'GITHUB_TOKEN',
      timeoutMs: 60_000,
      pollIntervalMs: 20_000,
      io: {
        now: () => timeoutClock,
        sleep: async (ms) => { timeoutClock += ms; },
        log: () => {},
        writeSummary: (md) => timeoutSummaries.push(md),
        dispatchWorkflow: async () => {},
        listWorkflowRuns: async () => [{
          id: 9999,
          event: 'workflow_dispatch',
          head_sha: sha,
          status: 'in_progress',
          conclusion: null,
        }],
        listCheckRuns: async () => [{
          id: 8888,
          name: 'build',
          status: 'in_progress',
          conclusion: null,
          app: { slug: 'github-actions' },
        }],
      },
    }),
    /等待升号 PR #615.*超时/,
  );
  assert.equal(timeoutSummaries.length, 1);
  assert.match(timeoutSummaries[0], /等待必选检查超时/);
  assert.match(timeoutSummaries[0], /UTC\+8/);
});

test('release-train.yml, quick-release.yml, and sign-brand-pack.yml enforce safe CI dispatch, -PwearablePackageDir, English zepp SHA256SUMS, and vivo/zepp prerelease isolation', () => {
  const trainYml = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/release-train.yml'), 'utf8').replace(/\r\n/g, '\n');
  assert.equal(trainYml.includes('gh pr checks'), false, 'release-train.yml must not use fragile gh pr checks --watch');
  assert.match(trainYml, /node scripts\/lib\/release-plan\.mjs wait-pr-checks/);
  assert.match(trainYml, /secrets\.RELEASE_TRAIN_TOKEN \|\| github\.token/);
  assert.match(trainYml, /ACTIONS_DISPATCH_TOKEN:\s*\$\{\{\s*github\.token\s*\}\}/);
  assert.match(trainYml, /--match-head-commit "\$\{HEAD_SHA\}"/);
  assert.match(trainYml, /default:\s*'auto'/);
  assert.match(trainYml, /-PwearablePackageDir=\$\{WEAR_PKG_DIR\}/);
  assert.match(trainYml, /ZAB_NAME="wrist-car-control-zepp-\$\{TARGET_VERSION\}\.zab"/);
  assert.match(trainYml, /\(cd "\$\{STAGE_DIR\}" && sha256sum "\$\{ZAB_NAME\}" > SHA256SUMS\.txt\)/);
  assert.equal(/gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,}/.test(trainYml), false);

  // Enforce GitHub Actions hard limit of <= 10 workflow_dispatch inputs
  const inputsSection = trainYml.split('\npermissions:')[0];
  const inputKeys = (inputsSection.match(/^      [a-z0-9_]+:\s*$/gm) || []);
  assert.ok(
    inputKeys.length >= 4 && inputKeys.length <= 10,
    `workflow_dispatch allows at most 10 inputs, found ${inputKeys.length}: ${inputKeys.join(', ')}`,
  );

  // Verify both release-vivo and release-zepp strictly carry --prerelease and --latest=false
  for (const jobId of ['release-vivo', 'release-zepp']) {
    const blockMatch = trainYml.match(new RegExp(`^  ${jobId}:\\n(?:    .+\\n|\\n)+`, 'm'));
    assert.ok(blockMatch, `Missing ${jobId} job in release-train.yml`);
    assert.match(blockMatch[0], /--prerelease\b/, `${jobId} must publish with --prerelease`);
    assert.match(blockMatch[0], /--latest=false\b/, `${jobId} must publish with --latest=false`);
  }

  const quickYml = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/quick-release.yml'), 'utf8').replace(/\r\n/g, '\n');
  assert.match(quickYml, /^\s*-\s*zepp\s*$/m);
  for (const jobId of ['build-and-release-vivo', 'build-and-release-zepp']) {
    const blockMatch = quickYml.match(new RegExp(`^  ${jobId}:\\n(?:    .+\\n|\\n)+`, 'm'));
    assert.ok(blockMatch, `Missing ${jobId} job in quick-release.yml`);
    assert.match(blockMatch[0], /--prerelease\b/, `${jobId} must publish with --prerelease`);
    assert.match(blockMatch[0], /--latest=false\b/, `${jobId} must publish with --latest=false`);
  }
  assert.match(quickYml, /ZAB_NAME="wrist-car-control-zepp-\$\{TARGET_VERSION\}\.zab"/);

  const signYml = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/sign-brand-pack.yml'), 'utf8');
  assert.match(signYml, /actions:\s*write/);
  assert.match(signYml, /gh workflow run build\.yml --repo "\$\{GITHUB_REPOSITORY\}" --ref "\$BRANCH"/);
  assert.equal(/gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,}/.test(signYml), false);
});

test('buildReleasePlan and resolveVersionCode stay idempotent on rerun after release PR merge (#837), including auto mode', () => {
  // First run: 1.1.3 (255/178/24) -> 1.1.4 increments all selected channels by +1
  const beforeMerge = {
    phone: { versionName: '1.1.3', versionCode: 255 },
    wear: { versionName: '1.1.3', versionCode: 178 },
    vivo: { versionName: '1.1.3', versionCode: 24 },
  };
  const firstPlan = buildReleasePlan({
    version: '1.1.4',
    channelsRaw: 'phone,wear,vivo',
    dryRun: false,
    hasVivoCreds: true,
    existingTags: [],
    currentVersions: beforeMerge,
    mainCiOk: true,
  });
  assert.equal(firstPlan.errors.length, 0);
  assert.equal(firstPlan.phoneCode, 256);
  assert.equal(firstPlan.wearCode, 179);
  assert.equal(firstPlan.vivoCode, 25);

  // Rerun after manual merge of PR #626: main is already at 1.1.4 (256/179/25), tags not yet published.
  // Must reuse 256/179/25 instead of bumping a second time to 257/180/26 (PR #627 regression).
  const afterManualMerge = {
    phone: { versionName: '1.1.4', versionCode: 256 },
    wear: { versionName: '1.1.4', versionCode: 179 },
    vivo: { versionName: '1.1.4', versionCode: 25 },
  };
  const rerunPlan = buildReleasePlan({
    version: '1.1.4',
    channelsRaw: 'phone,wear,vivo',
    dryRun: false,
    hasVivoCreds: true,
    existingTags: [],
    currentVersions: afterManualMerge,
    mainCiOk: true,
  });
  assert.equal(rerunPlan.errors.length, 0);
  assert.equal(rerunPlan.phoneCode, 256);
  assert.equal(rerunPlan.wearCode, 179);
  assert.equal(rerunPlan.vivoCode, 25);
  assert.match(rerunPlan.summaryMarkdown, /已就位幂等复用/);

  // Auto mode rerun without explicit `version`: lastTag is still phone-v1.1.3 while main is already bumped to 1.1.4 (256)
  const autoRerunPlan = buildReleasePlan({
    channelsRaw: 'auto',
    changedFilesByChannel: { phone: ['android/app/build.gradle', 'android/app/src/main/java/Foo.java'] },
    lastTagVersions: { phone: '1.1.3' },
    existingTags: ['phone-v1.1.3'],
    currentVersions: afterManualMerge,
    dryRun: false,
    mainCiOk: true,
  });
  assert.deepEqual(autoRerunPlan.targets, { phone: '1.1.4' });
  assert.equal(autoRerunPlan.phoneCode, 256);

  // Explicit versionCode matching current on an already-bumped versionName is also accepted idempotently
  assert.equal(resolveVersionCode('256', 256, 'phone', { alreadyAtTargetVersion: true }), 256);
  assert.equal(resolveVersionCode('260', 256, 'phone', { alreadyAtTargetVersion: true }), 260);
  assert.throws(
    () => resolveVersionCode('255', 256, 'phone', { alreadyAtTargetVersion: true }),
    /大于或等于/,
  );
});

test('release-train.yml protects every post-preflight job if-condition with !cancelled() so skipped sign-brand-packs never skips downstream channel jobs (#837)', () => {
  const trainYml = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/release-train.yml'), 'utf8').replace(/\r\n/g, '\n');
  const requiredGuardedJobs = [
    'sign-brand-packs',
    'bump-and-tag',
    'release-phone',
    'release-wear',
    'release-installer',
    'release-vivo',
    'release-zepp',
    'sync-and-verify',
  ];
  for (const jobId of requiredGuardedJobs) {
    const jobBlockRe = new RegExp(`^  ${jobId}:\\n(?:    .+\\n)+`, 'm');
    const match = trainYml.match(jobBlockRe);
    assert.ok(match, `Missing job block '${jobId}' in release-train.yml`);
    const ifLine = match[0].split('\n').find((line) => /^    if:\s*/.test(line));
    assert.ok(ifLine, `Missing job-level if condition on '${jobId}'`);
    assert.match(
      ifLine,
      /^    if:\s*\$\{\{\s*!cancelled\(\)\s*&&/,
      `Job '${jobId}' must start its if condition with !cancelled() && to avoid transitive skipped-dependency skips: ${ifLine}`,
    );
  }
});

test('evaluateReleasePrChecks and decideReleasePrCiAction wait for all duplicate-named build check-runs across distinct suites while allowing same-suite reruns (PR #667/#684/#710)', async () => {
  const sha = '48f185ee6478f823dba0c577c45e0522c8f4677a';

  // Exact Run 52925482176 / PR #710 at 07:44:04Z:
  // build.yml completed/success in 24s, while build-vivo-watch.yml ('build' in distinct check_suite) is still in_progress.
  const duplicateOneDoneOneRunning = [
    {
      id: 163855667666,
      name: 'build',
      status: 'completed',
      conclusion: 'success',
      check_suite: { id: 143149564568 },
      app: { slug: 'github-actions' },
      html_url: 'https://github.com/zjs215/pocket-car-control/actions/runs/52925546758/job/163855667666',
    },
    {
      id: 163855667655,
      name: 'Stacked dry-run merge check',
      status: 'completed',
      conclusion: 'success',
      check_suite: { id: 143149564849 },
      app: { slug: 'github-actions' },
    },
    {
      id: 163855639387,
      name: 'build',
      status: 'in_progress',
      conclusion: null,
      check_suite: { id: 143149541534 },
      app: { slug: 'github-actions' },
      html_url: 'https://github.com/zjs215/pocket-car-control/actions/runs/52925538343/job/163855639387',
    },
  ];

  const decisionWhileSecondActive = decideReleasePrCiAction({
    workflowRuns: [{ id: 52925546758, head_sha: sha, status: 'completed', conclusion: 'success' }],
    checkRuns: duplicateOneDoneOneRunning,
    headSha: sha,
  });
  assert.equal(decisionWhileSecondActive.action, 'none');
  assert.match(decisionWhileSecondActive.reason, /^required_check_active:build\(in_progress\)$/);

  const evalWhileSecondActive = evaluateReleasePrChecks({
    checkRuns: duplicateOneDoneOneRunning,
  });
  assert.equal(evalWhileSecondActive.state, 'pending');
  assert.match(evalWhileSecondActive.summaryLine, /build=in_progress\(1\/2\)/);

  // If the second suite's 'build' fails, it must fail rather than being masked by the first suite's success.
  const duplicateOneDoneOneFailed = [
    duplicateOneDoneOneRunning[0],
    {
      ...duplicateOneDoneOneRunning[2],
      status: 'completed',
      conclusion: 'failure',
    },
  ];
  const evalSecondFailed = evaluateReleasePrChecks({
    checkRuns: duplicateOneDoneOneFailed,
  });
  assert.equal(evalSecondFailed.state, 'failed');
  assert.match(evalSecondFailed.failureReason, /completed\/failure/);

  // Once both distinct check-suites complete with success, state transitions to passed.
  const duplicateBothPassed = [
    duplicateOneDoneOneRunning[0],
    {
      ...duplicateOneDoneOneRunning[2],
      status: 'completed',
      conclusion: 'success',
    },
  ];
  const evalBothPassed = evaluateReleasePrChecks({
    checkRuns: duplicateBothPassed,
  });
  assert.equal(evalBothPassed.state, 'passed');
  assert.match(evalBothPassed.summaryLine, /build=completed\/success\(2\/2\)/);

  // In-place rerun within the SAME check_suite.id supersedes an earlier failure in that suite.
  const sameSuiteRerun = evaluateReleasePrChecks({
    checkRuns: [
      {
        id: 100,
        name: 'build',
        status: 'completed',
        conclusion: 'failure',
        check_suite: { id: 999001 },
        app: { slug: 'github-actions' },
      },
      {
        id: 200,
        name: 'build',
        status: 'completed',
        conclusion: 'success',
        check_suite: { id: 999001 },
        app: { slug: 'github-actions' },
      },
    ],
  });
  assert.equal(sameSuiteRerun.state, 'passed');

  // End-to-end orchestrateReleasePrChecks waits through poll #1 (1/2 completed) until poll #2 (2/2 completed).
  let fakeNow = Date.UTC(2026, 11, 31, 7, 43, 14);
  let polls = 0;
  const orch = await orchestrateReleasePrChecks({
    repo: 'zjs215/pocket-car-control',
    prNumber: 710,
    prUrl: 'https://github.com/zjs215/pocket-car-control/pull/710',
    branch: 'release/v1.1.7',
    headSha: sha,
    tokenSource: 'RELEASE_TRAIN_TOKEN',
    io: {
      now: () => fakeNow,
      sleep: async (ms) => { fakeNow += ms; },
      log: () => {},
      writeSummary: () => {},
      dispatchWorkflow: async () => {
        throw new Error('should not dispatch extra workflow when native checks are running');
      },
      listWorkflowRuns: async () => [{
        id: 52925546758,
        event: 'pull_request',
        head_sha: sha,
        status: 'completed',
        conclusion: 'success',
      }],
      listCheckRuns: async () => {
        polls += 1;
        return polls < 3 ? duplicateOneDoneOneRunning : duplicateBothPassed;
      },
    },
  });
  assert.equal(orch.ok, true);
  assert.ok(orch.pollCount >= 3);
});

test('build.yml is the sole workflow emitting required check-run context name "build" across .github/workflows', () => {
  const wfDir = path.join(REPO_ROOT, '.github/workflows');
  const wfFiles = fs.readdirSync(wfDir).filter((f) => f.endsWith('.yml') || f.endsWith('.yaml')).sort();
  const buildContextEmitters = [];

  for (const wfFile of wfFiles) {
    const lines = fs.readFileSync(path.join(wfDir, wfFile), 'utf8').replace(/\r\n/g, '\n').split('\n');
    let inJobs = false;
    let currentJobId = null;
    let currentJobDisplayName = null;

    const flushJob = () => {
      if (!currentJobId) return;
      const effectiveName = (currentJobDisplayName ?? currentJobId).trim();
      if (effectiveName === 'build') {
        buildContextEmitters.push(`${wfFile}#${currentJobId}`);
      }
      currentJobId = null;
      currentJobDisplayName = null;
    };

    for (const line of lines) {
      if (/^jobs:\s*$/.test(line)) {
        inJobs = true;
        continue;
      }
      if (!inJobs) continue;
      if (/^\S/.test(line) && !/^#/.test(line)) {
        flushJob();
        inJobs = false;
        continue;
      }
      const jobMatch = line.match(/^  ([A-Za-z0-9_-]+):\s*(?:#.*)?$/);
      if (jobMatch) {
        flushJob();
        currentJobId = jobMatch[1];
        continue;
      }
      if (currentJobId && currentJobDisplayName === null) {
        const nameMatch = line.match(/^    name:\s*(.+?)\s*$/);
        if (nameMatch) {
          currentJobDisplayName = nameMatch[1].replace(/^['"]|['"]$/g, '');
        }
      }
    }
    flushJob();
  }

  assert.deepEqual(
    buildContextEmitters,
    ['build.yml#build'],
    `Only build.yml#build may emit required status check context 'build'; found: ${buildContextEmitters.join(', ')}`,
  );
});

test('verifyManifestIsolationAndFreshness ignores prose mentions in release body while catching real structural tag/asset leaks (Run 52925815309)', () => {
  // Exact Run 52925815309 live updates/latest.json scenario: v1.0.8 companion release body mentions 'vivo' in prose.
  const liveUpdatesCatalog = JSON.stringify({
    releases: [
      {
        tag_name: 'phone-v1.1.7',
        name: 'phone-v1.1.7',
        draft: false,
        prerelease: false,
        body: '- 新增新大洲本田两轮品牌适配包（sundirohonda.brandpack 在线同步），合并 v1.1.7-rc.2 以来修复。',
        assets: [
          {
            name: 'pocket-car-control.apk',
            browser_download_url: 'https://car.otrong.com/phone-v1.1.7/pocket-car-control.apk',
          },
        ],
      },
      {
        tag_name: 'wear-v1.1.7',
        name: 'wear-v1.1.7',
        draft: false,
        prerelease: false,
        body: '- 修复小米手环 8 Pro Lite 版冷启动灰屏。',
        assets: [
          {
            name: 'wrist-car-control-lite.rpk',
            browser_download_url: 'https://car.otrong.com/wear-v1.1.7/wrist-car-control-lite.rpk',
          },
        ],
      },
      {
        tag_name: 'v1.0.8',
        name: 'v1.0.8',
        draft: false,
        prerelease: false,
        body: '受影响用户升级至 1.0.8 即可恢复；完整版、圆表 Lite 与 vivo 不受此回归影响（zepp-v1.0.0 / .zab 独立发布）。',
        assets: [
          {
            name: 'pocket-car-control.apk',
            browser_download_url: 'https://car.otrong.com/v1.0.8/pocket-car-control.apk',
          },
        ],
      },
    ],
  });

  const cleanRes = verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: liveUpdatesCatalog,
    forbidLeak: true,
    targetVersion: '1.1.7',
  });
  assert.equal(cleanRes.ok, true, `Expected no leak on prose body, got: ${cleanRes.errors.join('; ')}`);
  assert.match(cleanRes.note, /零 vivo.*泄漏；含目标版本 1\.1\.7/);

  // Stale tag must NOT pass merely because prose body mentions 1.1.7.
  const staleTagWithBodyMention = JSON.stringify({
    tag_name: 'phone-v1.1.6',
    name: 'phone-v1.1.6',
    prerelease: false,
    body: '下一版 1.1.7 预告',
    assets: [{ name: 'pocket-car-control.apk' }],
  });
  const staleRes = verifyManifestIsolationAndFreshness({
    name: 'main latest.json',
    rawText: staleTagWithBodyMention,
    forbidLeak: true,
    targetVersion: '1.1.7',
  });
  assert.equal(staleRes.ok, false);
  assert.match(staleRes.errors[0], /版本不新鲜/);

  // Real structural vivo tag or URL leak in updates/latest.json MUST still be caught!
  const realVivoTagLeak = JSON.stringify({
    releases: [
      {
        tag_name: 'vivo-v1.1.7',
        name: 'vivo-v1.1.7',
        prerelease: false,
        body: 'clean body',
        assets: [{ name: 'wrist-car-control.rpk' }],
      },
    ],
  });
  const leakRes = verifyManifestIsolationAndFreshness({
    name: 'updates latest.json',
    rawText: realVivoTagLeak,
    forbidLeak: true,
    targetVersion: '1.1.7',
  });
  assert.equal(leakRes.ok, false);
  assert.match(leakRes.errors[0], /vivo/);
});
