import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import {
  STAGE_MAX_PROFILE_UDIDS,
  executeStagePipeline,
  parseStageCliOptions,
  resolveStageSigningMaterials,
  verifyStageProjectRedlines
} from '../../../scripts/build-huawei-watch-stage.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '../../..')
const projectDir = path.join(repoRoot, 'huawei/watch')

function createCrossPlatformNodeStub(sandbox, baseName, jsSource) {
  const mjsPath = path.join(sandbox, `${baseName}.mjs`)
  fs.writeFileSync(mjsPath, `#!/usr/bin/env node\n${jsSource}`, { mode: 0o755 })
  if (process.platform === 'win32') {
    const cmdPath = path.join(sandbox, `${baseName}.cmd`)
    fs.writeFileSync(cmdPath, `@echo off\r\n"${process.execPath}" "${mjsPath}" %*\r\n`, 'utf8')
    return cmdPath
  }
  return mjsPath
}

const certPem = '-----BEGIN CERTIFICATE-----\nYWJj\n-----END CERTIFICATE-----\n'
const makeStageProfileJson = (ids, appId = '6918705744784779150', devCert = 'YWJj') =>
  JSON.stringify({
    type: 'debug',
    validity: { 'not-before': 0, 'not-after': 4102444800 },
    'bundle-info': {
      'bundle-name': 'com.otrong.carcontrol.huawei',
      'app-identifier': appId,
      'development-certificate': devCert
    },
    'debug-info': {
      'device-id-type': 'udid',
      'device-ids': ids
    }
  })

test('verifyStageProjectRedlines validates Stage API 18 (5.1.0(18)), wearable deviceTypes, Form Kit card, and strict ArkTS typing', () => {
  const meta = verifyStageProjectRedlines(projectDir)
  assert.equal(meta.versionName, '0.1.0')
  assert.equal(meta.versionCode, 1000100)
  assert.equal(STAGE_MAX_PROFILE_UDIDS, 100)

  const opts = parseStageCliOptions(['--mode', 'debug', '--skip-sign'], {}, 'linux')
  assert.equal(opts.mode, 'debug')
  assert.equal(opts.skipSign, true)
})

test('executeStagePipeline drives 1-step Stage ZIP signing (-compatibleVersion 18) + verify-app and extracts appIdentifier', () => {
  const sandbox = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-stage-pipe-'))
  try {
    const signDir = path.join(sandbox, 'signing')
    const outDir = path.join(sandbox, 'out')
    const logPath = path.join(sandbox, 'calls.json')
    fs.mkdirSync(signDir, { recursive: true })
    fs.writeFileSync(path.join(signDir, 'stage.p12'), Buffer.from('mock-p12'))
    fs.writeFileSync(path.join(signDir, 'stage.cer'), certPem, 'utf8')
    fs.writeFileSync(
      path.join(signDir, 'stage.p7b'),
      makeStageProfileJson(['SYNTH_WATCH5_01', 'SYNTH_WATCH5_02'], '6918705744784779150'),
      'utf8'
    )
    fs.writeFileSync(logPath, '[]', 'utf8')

    const mat = resolveStageSigningMaterials(signDir, {
      HUAWEI_WATCH_KEYSTORE_PASSWORD: 'SYNTH_STORE_INPUT',
      HUAWEI_WATCH_KEY_ALIAS: 'SYNTH_ALIAS_INPUT',
      HUAWEI_WATCH_KEY_PASSWORD: 'SYNTH_KEY_INPUT'
    })
    assert.equal(mat.appIdentifier, '6918705744784779150')

    const unsignedHap = path.join(sandbox, 'entry-default-unsigned.hap')
    fs.writeFileSync(unsignedHap, Buffer.from('PK\x03\x04MOCK_STAGE_UNSIGNED_HAP_ZIP_BYTES'))

    const fakeJar = path.join(sandbox, 'hap-sign-tool.jar')
    fs.writeFileSync(fakeJar, Buffer.from('mock-jar'))

    const fakeJava = createCrossPlatformNodeStub(
      sandbox,
      'mock-java',
      `import fs from 'node:fs';
const args = process.argv.slice(2);
const logs = JSON.parse(fs.readFileSync(${JSON.stringify(logPath)}, 'utf8'));
const cmd = args[2];
logs.push({ cmd, args });
fs.writeFileSync(${JSON.stringify(logPath)}, JSON.stringify(logs), 'utf8');
if (cmd === 'sign-app') {
  const inFile = args[args.indexOf('-inFile') + 1];
  const outFile = args[args.indexOf('-outFile') + 1];
  if (args[args.indexOf('-compatibleVersion') + 1] !== '18') process.exit(4);
  fs.writeFileSync(outFile, Buffer.concat([fs.readFileSync(inFile), Buffer.from('|STAGE_SIGNED')]));
} else if (cmd === 'verify-app') {
  fs.writeFileSync(args[args.indexOf('-outCertChain') + 1], ${JSON.stringify(certPem)});
  fs.copyFileSync(${JSON.stringify(path.join(signDir, 'stage.p7b'))}, args[args.indexOf('-outProfile') + 1]);
}
`
    )

    executeStagePipeline(
      ['--mode', 'release', '--signing-dir', signDir, '--unsigned-hap', unsignedHap, '--output-dir', outDir],
      {
        ...process.env,
        HUAWEI_STAGE_SKIP_UNIT_TESTS: '1',
        HAP_SIGN_TOOL_JAR: fakeJar,
        JAVA_BIN: fakeJava,
        HUAWEI_WATCH_KEYSTORE_PASSWORD: 'SYNTH_STORE_INPUT',
        HUAWEI_WATCH_KEY_ALIAS: 'SYNTH_ALIAS_INPUT',
        HUAWEI_WATCH_KEY_PASSWORD: 'SYNTH_KEY_INPUT'
      }
    )

    const signedPath = path.join(outDir, 'wrist-car-control-huawei-watch-0.1.0.hap')
    assert.equal(fs.existsSync(signedPath), true)
    const expectedSha = createHash('sha256').update(fs.readFileSync(signedPath)).digest('hex')
    assert.equal(
      fs.readFileSync(path.join(outDir, 'SHA256SUMS.txt'), 'utf8'),
      `${expectedSha}  wrist-car-control-huawei-watch-0.1.0.hap\n`
    )

    const logs = JSON.parse(fs.readFileSync(logPath, 'utf8'))
    assert.equal(logs.length, 2)
    assert.equal(logs[0].cmd, 'sign-app')
    assert.equal(logs[1].cmd, 'verify-app')
  } finally {
    fs.rmSync(sandbox, { recursive: true, force: true })
  }
})
