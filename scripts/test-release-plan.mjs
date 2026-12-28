import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  COMPANION_ASSET_NAMES,
  buildReleasePlan,
  compareSemver,
  parseChannels,
  parseGradleVersion,
  parseSemver,
  readRepoReleaseState,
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

test('parseChannels enforces strict ordering, deduplication, and rejects unknown channels', () => {
  assert.deepEqual(parseChannels('wear,phone'), ['phone', 'wear']);
  assert.deepEqual(parseChannels('vivo，wear phone, phone'), ['phone', 'wear', 'vivo']);
  assert.throws(() => parseChannels(''), /不能为空/);
  assert.throws(() => parseChannels('phone,zepp'), /未知通道/);
  assert.throws(() => parseChannels('huawei'), /未知通道/);
  assert.throws(() => parseChannels('installer'), /未知通道/);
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

test('parseGradleVersion parses top-level defaultConfig and rejects missing fields', () => {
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

test('validateChecksumLine enforces exact SHA-256 and safe asset extensions', () => {
  const hash = 'a'.repeat(64);
  assert.deepEqual(validateChecksumLine(`${hash}  pocket-car-control.apk`), {
    digest: hash,
    name: 'pocket-car-control.apk',
    ext: 'apk',
    isBrandpack: false,
  });
  assert.equal(validateChecksumLine(`${hash}  aion-v1.brandpack`).isBrandpack, true);
  assert.equal(validateChecksumLine(`${hash}  wrist-car-control-zepp-0.1.0.zab`).ext, 'zab');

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
  assert.equal(dry.phoneCode, 212);
  assert.equal(dry.vivoCode, 10);
  assert.equal(dry.errors.length, 0);
  assert.equal(dry.warnings.length, 3);
  assert.equal(dry.githubOutputs.run_wear, 'false');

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

test('readRepoReleaseState and CLI plan dry-run work on real repo without side effects', () => {
  const state = readRepoReleaseState(REPO_ROOT);
  assert.ok(state.currentVersions.phone.versionCode > 0);
  assert.ok(state.currentVersions.wear.versionCode > 0);
  assert.ok(state.currentVersions.vivo.versionCode > 0);
  assert.ok(state.existingBrandPackFiles.includes('aion.json'));

  const stdout = execFileSync(
    process.execPath,
    [path.join(REPO_ROOT, 'scripts/lib/release-plan.mjs'), 'plan', '--repo-root', REPO_ROOT],
    {
      encoding: 'utf8',
      env: {
        ...process.env,
        INPUT_VERSION: '99.0.0',
        INPUT_CHANNELS: 'phone,wear',
        DRY_RUN: 'true',
        MAIN_CI_OK: 'true',
        HAS_BRANDPACK_KEY: 'false',
        HAS_VIVO_CREDS: 'false',
        GITHUB_OUTPUT: '',
        GITHUB_STEP_SUMMARY: '',
      },
    },
  );
  assert.match(stdout, /Release Train 编排计划/);
  assert.match(stdout, /phone-v99\.0\.0/);
  assert.match(stdout, /wear-v99\.0\.0/);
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
