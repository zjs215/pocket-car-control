import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import {
  QUICK_MODES,
  QUICK_CHANNELS,
  parseMode,
  parseChannel,
  channelVersionFiles,
  expectedReleaseTag,
  validateSourceRef,
  validateConfirmToken,
  validateMonotonicBump,
  updateGradleVersionText,
  applyVersionBump,
  readChannelVersionFromDir,
  readChannelVersionFromGit,
  verifyChecksumsFile,
  buildQuickReleasePlan,
  isVersionMetadataOnlyChange,
} from './lib/quick-release.mjs';

const REPO_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

test('parseMode and parseChannel enforce strict allowlists including zepp', () => {
  assert.deepEqual(QUICK_MODES, ['rollback', 'hotfix']);
  assert.deepEqual(QUICK_CHANNELS, ['phone', 'wear', 'installer', 'vivo', 'zepp']);
  assert.equal(parseMode('rollback'), 'rollback');
  assert.equal(parseMode(' HOTFIX '), 'hotfix');
  assert.throws(() => parseMode('canary'));
  assert.equal(parseChannel('phone'), 'phone');
  assert.equal(parseChannel('WEAR'), 'wear');
  assert.equal(parseChannel('installer'), 'installer');
  assert.equal(parseChannel('vivo'), 'vivo');
  assert.equal(parseChannel('ZEPP'), 'zepp');
  assert.deepEqual(channelVersionFiles('zepp'), ['zepp/app.json']);
  assert.throws(() => parseChannel('companion'));
  assert.throws(() => parseChannel('huawei'));
  assert.throws(() => parseChannel(''));
});

test('expectedReleaseTag formats channel-specific tags', () => {
  assert.equal(expectedReleaseTag('phone', '0.10.6'), 'phone-v0.10.6');
  assert.equal(expectedReleaseTag('wear', '0.9.7'), 'wear-v0.9.7');
  assert.equal(expectedReleaseTag('installer', '0.9.2'), 'installer-v0.9.2');
  assert.equal(expectedReleaseTag('vivo', '0.9.1'), 'vivo-v0.9.1');
  assert.equal(expectedReleaseTag('zepp', '1.0.2'), 'zepp-v1.0.2');
  assert.throws(() => expectedReleaseTag('phone', 'v0.10.6'));
});

test('validateSourceRef isolates rollback tags from arbitrary hotfix refs and blocks unsafe strings', () => {
  assert.equal(validateSourceRef('rollback', 'phone', 'phone-v0.10.4'), 'phone-v0.10.4');
  assert.equal(validateSourceRef('rollback', 'phone', 'v0.10.4'), 'v0.10.4');
  assert.equal(validateSourceRef('rollback', 'wear', 'wear-v0.9.5'), 'wear-v0.9.5');
  assert.equal(validateSourceRef('rollback', 'wear', 'v0.9.5'), 'v0.9.5');
  assert.equal(validateSourceRef('rollback', 'installer', 'installer-v0.9.1'), 'installer-v0.9.1');
  assert.equal(validateSourceRef('rollback', 'vivo', 'vivo-v0.9.0'), 'vivo-v0.9.0');
  assert.equal(validateSourceRef('rollback', 'zepp', 'zepp-v1.0.1'), 'zepp-v1.0.1');

  assert.throws(() => validateSourceRef('rollback', 'phone', 'main'));
  assert.throws(() => validateSourceRef('rollback', 'phone', 'wear-v0.9.5'));
  assert.throws(() => validateSourceRef('rollback', 'vivo', 'v0.9.0'));
  assert.throws(() => validateSourceRef('rollback', 'zepp', 'v1.0.1'));
  assert.throws(() => validateSourceRef('rollback', 'installer', 'v0.9.1'));

  assert.equal(validateSourceRef('hotfix', 'phone', 'fix/phone-0105-npe'), 'fix/phone-0105-npe');
  assert.equal(validateSourceRef('hotfix', 'phone', '903b267d'), '903b267d');
  assert.equal(validateSourceRef('hotfix', 'phone', 'phone-v0.10.5'), 'phone-v0.10.5');

  assert.throws(() => validateSourceRef('hotfix', 'phone', 'main..HEAD'));
  assert.throws(() => validateSourceRef('hotfix', 'phone', '--upload-pack=bad'));
  assert.throws(() => validateSourceRef('hotfix', 'phone', 'fix;rm -rf /'));
  assert.throws(() => validateSourceRef('hotfix', 'phone', 'bad ref'));
});

test('validateConfirmToken enforces confirmation only when dryRun=false', () => {
  assert.deepEqual(
    validateConfirmToken({ dryRun: true, confirmRelease: '', targetTag: 'phone-v0.10.6' }),
    { required: false, ok: true },
  );
  assert.throws(() =>
    validateConfirmToken({ dryRun: false, confirmRelease: '', targetTag: 'phone-v0.10.6' }),
  );
  assert.throws(() =>
    validateConfirmToken({ dryRun: false, confirmRelease: 'phone-v0.10.5', targetTag: 'phone-v0.10.6' }),
  );
  assert.deepEqual(
    validateConfirmToken({ dryRun: false, confirmRelease: 'phone-v0.10.6', targetTag: 'phone-v0.10.6' }),
    { required: true, ok: true },
  );
  assert.deepEqual(
    validateConfirmToken({ dryRun: false, confirmRelease: 'CONFIRM', targetTag: 'phone-v0.10.6' }),
    { required: true, ok: true },
  );
});

test('validateMonotonicBump enforces strictly increasing semver and versionCode', () => {
  const auto = validateMonotonicBump({
    channel: 'phone',
    targetVersion: '0.10.6',
    targetVersionCode: '',
    sourceVersion: '0.10.4',
    sourceVersionCode: 234,
    latestVersion: '0.10.5',
    latestVersionCode: 235,
  });
  assert.equal(auto.version, '0.10.6');
  assert.equal(auto.versionCode, 236);
  assert.equal(auto.autoIncrementedCode, true);

  const explicit = validateMonotonicBump({
    channel: 'phone',
    targetVersion: '0.10.6',
    targetVersionCode: '240',
    sourceVersion: '0.10.4',
    sourceVersionCode: 234,
    latestVersion: '0.10.5',
    latestVersionCode: 235,
  });
  assert.equal(explicit.versionCode, 240);
  assert.equal(explicit.autoIncrementedCode, false);

  assert.throws(() => validateMonotonicBump({
    channel: 'phone',
    targetVersion: '0.10.5',
    targetVersionCode: '',
    sourceVersion: '0.10.4',
    sourceVersionCode: 234,
    latestVersion: '0.10.5',
    latestVersionCode: 235,
  }));
  assert.throws(() => validateMonotonicBump({
    channel: 'phone',
    targetVersion: '0.10.6',
    targetVersionCode: '235',
    sourceVersion: '0.10.4',
    sourceVersionCode: 234,
    latestVersion: '0.10.5',
    latestVersionCode: 235,
  }));
  assert.throws(() => validateMonotonicBump({
    channel: 'phone',
    targetVersion: '0.10.6',
    targetVersionCode: '235.5',
    sourceVersion: '0.10.4',
    sourceVersionCode: 234,
    latestVersion: '0.10.5',
    latestVersionCode: 235,
  }));
});

test('updateGradleVersionText only updates top-level defaultConfig and preserves flavor overrides', () => {
  const sample = `
android {
  defaultConfig {
    versionCode 160
    versionName '0.9.6'
  }
  productFlavors {
    legacy {
      versionCode 112
      versionName '0.8.0'
    }
  }
}
`;
  const updated = updateGradleVersionText(sample, '0.9.7', 161, 'android/watch/build.gradle');
  assert.match(updated, /defaultConfig\s*\{\s*versionCode 161\s*versionName '0.9.7'/);
  assert.match(updated, /legacy\s*\{\s*versionCode 112\s*versionName '0.8.0'/);
});

test('applyVersionBump modifies only target channel files (including zepp/app.json) in isolated temp directory', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-quick-release-'));
  try {
    const copy = (rel) => {
      const dst = path.join(tmp, rel);
      fs.mkdirSync(path.dirname(dst), { recursive: true });
      fs.copyFileSync(path.join(REPO_ROOT, rel), dst);
    };
    const files = [
      'android/app/build.gradle',
      'android/watch/build.gradle',
      'android/installer/build.gradle',
      'band/src/manifest.json',
      'band/lite-version.json',
      'band/package.json',
      'vivo/watch/src/manifest.json',
      'vivo/watch/package.json',
      'zepp/app.json',
    ];
    for (const f of files) copy(f);

    const touchedPhone = applyVersionBump(tmp, 'phone', '0.10.6', 236);
    assert.deepEqual(touchedPhone, ['android/app/build.gradle']);
    assert.deepEqual(readChannelVersionFromDir(tmp, 'phone'), { version: '0.10.6', versionCode: 236 });

    const touchedWear = applyVersionBump(tmp, 'wear', '0.9.7', 161);
    assert.deepEqual(touchedWear, [
      'android/watch/build.gradle',
      'band/src/manifest.json',
      'band/lite-version.json',
      'band/package.json',
    ]);
    assert.deepEqual(readChannelVersionFromDir(tmp, 'wear'), { version: '0.9.7', versionCode: 161 });
    assert.equal(JSON.parse(fs.readFileSync(path.join(tmp, 'band/package.json'), 'utf8')).version, '0.9.7');

    const touchedInst = applyVersionBump(tmp, 'installer', '0.9.2', 96);
    assert.deepEqual(touchedInst, ['android/installer/build.gradle']);
    assert.deepEqual(readChannelVersionFromDir(tmp, 'installer'), { version: '0.9.2', versionCode: 96 });

    const touchedVivo = applyVersionBump(tmp, 'vivo', '0.9.1', 11);
    assert.deepEqual(touchedVivo, ['vivo/watch/src/manifest.json', 'vivo/watch/package.json']);
    assert.deepEqual(readChannelVersionFromDir(tmp, 'vivo'), { version: '0.9.1', versionCode: 11 });
    assert.equal(JSON.parse(fs.readFileSync(path.join(tmp, 'vivo/watch/package.json'), 'utf8')).version, '0.9.1');

    const touchedZepp = applyVersionBump(tmp, 'zepp', '1.0.2', 10);
    assert.deepEqual(touchedZepp, ['zepp/app.json']);
    assert.deepEqual(readChannelVersionFromDir(tmp, 'zepp'), { version: '1.0.2', versionCode: 10 });
    const parsedZepp = JSON.parse(fs.readFileSync(path.join(tmp, 'zepp/app.json'), 'utf8'));
    assert.equal(parsedZepp.app.version.name, '1.0.2');
    assert.equal(parsedZepp.app.version.code, 10);
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('verifyChecksumsFile validates SHA256SUMS.txt lines strictly (rejecting non-ASCII zepp filenames)', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-sums-'));
  try {
    const valid = path.join(tmp, 'SHA256SUMS.txt');
    const hash = 'a'.repeat(64);
    fs.writeFileSync(
      valid,
      `${hash}  pocket-car-control.apk\n${hash}  wrist-car-control-vivo-0.9.1.rpk\n${hash}  wrist-car-control-zepp-1.0.2.zab\n`,
      'utf8',
    );
    assert.equal(verifyChecksumsFile(valid).length, 3);

    const chineseZab = path.join(tmp, 'CHINESE.txt');
    fs.writeFileSync(chineseZab, `${hash}  1144076-口袋车控-1.0.2-20270101.zab\n`, 'utf8');
    assert.throws(() => verifyChecksumsFile(chineseZab));

    const invalid = path.join(tmp, 'BAD.txt');
    fs.writeFileSync(invalid, 'not-a-hash  pocket-car-control.apk\n', 'utf8');
    assert.throws(() => verifyChecksumsFile(invalid));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
});

test('buildQuickReleasePlan sets prerelease=true for vivo and zepp and rejects existing tag conflict', () => {
  const vivoPlan = buildQuickReleasePlan({
    mode: 'rollback',
    channel: 'vivo',
    sourceRef: 'vivo-v0.9.0',
    newVersion: '0.9.1',
    dryRun: true,
    sourceState: { version: '0.9.0', versionCode: 10 },
    latestState: { version: '0.9.0', versionCode: 10 },
  });
  assert.equal(vivoPlan.prerelease, true);
  assert.equal(vivoPlan.latestFlag, false);
  assert.equal(vivoPlan.targetTag, 'vivo-v0.9.1');
  assert.equal(vivoPlan.targetVersionCode, 11);

  const zeppPlan = buildQuickReleasePlan({
    mode: 'rollback',
    channel: 'zepp',
    sourceRef: 'zepp-v1.0.1',
    newVersion: '1.0.2',
    dryRun: true,
    sourceState: { version: '1.0.1', versionCode: 9 },
    latestState: { version: '1.0.1', versionCode: 9 },
  });
  assert.equal(zeppPlan.prerelease, true);
  assert.equal(zeppPlan.latestFlag, false);
  assert.equal(zeppPlan.targetTag, 'zepp-v1.0.2');
  assert.equal(zeppPlan.targetVersionCode, 10);
  assert.deepEqual(zeppPlan.versionFiles, ['zepp/app.json']);

  assert.throws(() => buildQuickReleasePlan({
    mode: 'rollback',
    channel: 'phone',
    sourceRef: 'phone-v0.10.4',
    newVersion: '0.10.6',
    dryRun: true,
    sourceState: { version: '0.10.4', versionCode: 234 },
    latestState: { version: '0.10.5', versionCode: 235 },
    existingTagConflict: true,
  }));
});

test('CLI plan dry-run works on real repository without modifying files', () => {
  const tagsRaw = execFileSync('git', ['tag', '-l', 'phone-v*', '--sort=v:refname'], {
    cwd: REPO_ROOT,
    encoding: 'utf8',
  }).trim();
  const phoneTags = tagsRaw
    ? tagsRaw.split(/\r?\n/).map((t) => t.trim()).filter((t) => /^phone-v\d+\.\d+\.\d+$/.test(t))
    : [];
  assert.ok(phoneTags.length > 0, 'Expected at least one retained formal phone-v* tag in repository');
  const sourceTag = phoneTags[0];
  const sourceInfo = readChannelVersionFromGit(REPO_ROOT, sourceTag, 'phone');
  assert.ok(sourceInfo && sourceInfo.version, `Expected readable phone version at ${sourceTag}`);
  const expectedVersion = sourceInfo.version;

  const out = execFileSync(
    process.execPath,
    [
      path.join(REPO_ROOT, 'scripts/lib/quick-release.mjs'),
      'plan',
      '--mode', 'rollback',
      '--channel', 'phone',
      '--source-ref', sourceTag,
      '--new-version', '99.0.0',
      '--dry-run', 'true',
      '--root', REPO_ROOT,
    ],
    { encoding: 'utf8' },
  );
  const plan = JSON.parse(out);
  assert.equal(plan.mode, 'rollback');
  assert.equal(plan.channel, 'phone');
  assert.equal(plan.sourceRef, sourceTag);
  assert.equal(plan.sourceVersion, expectedVersion);
  assert.equal(plan.targetTag, 'phone-v99.0.0');
  assert.ok(plan.targetVersionCode > plan.latestVersionCode);
});

test('isVersionMetadataOnlyChange allows pure version/CHANGELOG bumps (including zepp/app.json) and rejects non-version changes', () => {
  const ok = isVersionMetadataOnlyChange({
    files: ['android/app/build.gradle', 'band/src/manifest.json', 'zepp/app.json', 'CHANGELOG.md'],
    diffByFile: {
      'android/app/build.gradle': [
        '--- a/android/app/build.gradle',
        '+++ b/android/app/build.gradle',
        '@@ -10,2 +10,2 @@',
        '-        versionCode 235',
        '+        versionCode 236',
        "-        versionName '0.10.5'",
        "+        versionName '0.10.6'",
      ].join('\n'),
      'band/src/manifest.json': [
        '--- a/band/src/manifest.json',
        '+++ b/band/src/manifest.json',
        '@@ -3,2 +3,2 @@',
        '-  "versionName": "0.9.6",',
        '+  "versionName": "0.9.7",',
        '-  "versionCode": 160,',
        '+  "versionCode": 161,',
      ].join('\n'),
      'zepp/app.json': [
        '--- a/zepp/app.json',
        '+++ b/zepp/app.json',
        '@@ -8,2 +8,2 @@',
        '-      "code": 9,',
        '+      "code": 10,',
        '-      "name": "1.0.1"',
        '+      "name": "1.0.2"',
      ].join('\n'),
    },
  });
  assert.equal(ok.versionOnly, true);

  const zeppPlatformTamper = isVersionMetadataOnlyChange({
    files: ['zepp/app.json'],
    diffByFile: {
      'zepp/app.json': [
        '-          "name": "balance-3-11141379",',
        '+          "name": "balance-4-99999999",',
      ].join('\n'),
    },
  });
  assert.equal(zeppPlatformTamper.versionOnly, false);
  assert.match(zeppPlatformTamper.reason, /^non_version_hunk:zepp\/app\.json$/);

  const nonAllowedFile = isVersionMetadataOnlyChange({
    files: ['android/app/build.gradle', 'android/app/src/main/java/Foo.java'],
    diffByFile: {},
  });
  assert.equal(nonAllowedFile.versionOnly, false);
  assert.match(nonAllowedFile.reason, /^non_version_file:/);

  const gradleDepChange = isVersionMetadataOnlyChange({
    files: ['android/app/build.gradle'],
    diffByFile: {
      'android/app/build.gradle': [
        '-        versionCode 235',
        '+        versionCode 236',
        "+        implementation 'com.example:lib:1.0'",
      ].join('\n'),
    },
  });
  assert.equal(gradleDepChange.versionOnly, false);
  assert.match(gradleDepChange.reason, /^non_version_hunk:/);

  const jsonExtraKey = isVersionMetadataOnlyChange({
    files: ['band/src/manifest.json'],
    diffByFile: {
      'band/src/manifest.json': [
        '-  "minPlatformVersion": 1,',
        '+  "minPlatformVersion": 2,',
      ].join('\n'),
    },
  });
  assert.equal(jsonExtraKey.versionOnly, false);
  assert.match(jsonExtraKey.reason, /^non_version_hunk:/);

  const empty = isVersionMetadataOnlyChange({ files: [], diffByFile: {} });
  assert.equal(empty.versionOnly, false);
});
