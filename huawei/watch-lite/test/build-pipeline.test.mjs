import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'
import vm from 'node:vm'

import {
  GT_TEST_MAX_PROFILE_UDIDS,
  deriveProfileGroupSuffixes,
  executePipeline,
  parseCliOptions,
  resolveSigningMaterials,
  scrubSecrets,
  validateProvisioningProfiles
} from '../../../scripts/build-huawei-watch.mjs'
import {
  GT_COMPILED_JS_BUDGET_BYTES,
  GT_EXPECTED_COMPILED_BUNDLES,
  GT_FIRMWARE_INPUTJS_LIMIT_BYTES,
  GT_FIRMWARE_SNAPSHOT_LIMIT_BYTES,
  stageHuaweiGtBundles
} from '../../../scripts/lib/split-huawei-gt.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..', '..', '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch-lite')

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

function buildSingleEntryStoredZip(entryName, payloadBuffer, commentText = '') {
  const nameBuf = Buffer.from(entryName, 'utf8')
  const commentBuf = Buffer.from(commentText, 'utf8')
  const localHeader = Buffer.alloc(30)
  localHeader.writeUInt32LE(0x04034b50, 0)
  localHeader.writeUInt16LE(20, 4)
  localHeader.writeUInt16LE(0, 8) // method = 0 (STORE)
  localHeader.writeUInt32LE(payloadBuffer.length, 18)
  localHeader.writeUInt32LE(payloadBuffer.length, 22)
  localHeader.writeUInt16LE(nameBuf.length, 26)

  const cdOffset = localHeader.length + nameBuf.length + payloadBuffer.length
  const centralHeader = Buffer.alloc(46)
  centralHeader.writeUInt32LE(0x02014b50, 0)
  centralHeader.writeUInt16LE(20, 4)
  centralHeader.writeUInt16LE(20, 6)
  centralHeader.writeUInt16LE(0, 10)
  centralHeader.writeUInt32LE(payloadBuffer.length, 20)
  centralHeader.writeUInt32LE(payloadBuffer.length, 24)
  centralHeader.writeUInt16LE(nameBuf.length, 28)
  centralHeader.writeUInt32LE(0, 42)

  const eocd = Buffer.alloc(22)
  eocd.writeUInt32LE(0x06054b50, 0)
  eocd.writeUInt16LE(1, 8)
  eocd.writeUInt16LE(1, 10)
  eocd.writeUInt32LE(centralHeader.length + nameBuf.length, 12)
  eocd.writeUInt32LE(cdOffset, 16)
  eocd.writeUInt16LE(commentBuf.length, 20)

  return Buffer.concat([localHeader, nameBuf, payloadBuffer, centralHeader, nameBuf, eocd, commentBuf])
}

test('parseCliOptions aligns 1:1 with scripts/build-huawei-watch.ps1 flags and rejects invalid modes', () => {
  const winOpts = parseCliOptions(['--mode', 'debug'], {}, 'win32')
  assert.equal(winOpts.mode, 'debug')
  assert.equal(winOpts.signingDir, 'D:\\zzz\\huawei-watch-signing')
  assert.equal(winOpts.validateOnly, false)
  assert.equal(winOpts.skipSign, false)
  assert.equal(winOpts.maxProfileUdids, 10)

  const linuxOpts = parseCliOptions(
    ['--mode', 'release', '--signing-dir', '/tmp/hw-sign', '--output-dir', 'artifacts/huawei', '--skip-sign'],
    {},
    'linux'
  )
  assert.equal(linuxOpts.mode, 'release')
  assert.equal(linuxOpts.signingDir, '/tmp/hw-sign')
  assert.equal(linuxOpts.skipSign, true)
  assert.equal(linuxOpts.outputDir, path.join(repoRoot, 'artifacts', 'huawei'))

  assert.throws(() => parseCliOptions(['--mode', 'staging']), /Invalid --mode/)
  assert.throws(() => parseCliOptions(['--max-profile-udids', '20']), /GT test group/)
  assert.throws(() => parseCliOptions(['--profile-files', '--skip-sign']), /Missing value/)
})

const certPem = '-----BEGIN CERTIFICATE-----\nYWJj\n-----END CERTIFICATE-----\n'
const makeProfileJson = (ids, devCert = 'YWJj') =>
  JSON.stringify({
    type: 'debug',
    validity: { 'not-before': 0, 'not-after': 4102444800 },
    'bundle-info': {
      'bundle-name': 'com.otrong.carcontrol.huawei',
      'development-certificate': devCert
    },
    'debug-info': {
      'device-id-type': 'udid',
      'device-ids': ids
    }
  })

function createMockSigner(sandbox, signDir, logFile) {
  const buildZipHelperSrc = buildSingleEntryStoredZip.toString()
  return createCrossPlatformNodeStub(
    sandbox,
    'mock-java-3step',
    `import fs from 'node:fs';
import path from 'node:path';
${buildZipHelperSrc}
const args = process.argv.slice(2);
const jar = path.basename(args[1]);
const logPath = ${JSON.stringify(logFile)};
const logs = JSON.parse(fs.readFileSync(logPath, 'utf8'));
if (jar === 'app_packing_tool.jar') {
  const binPath = args[args.indexOf('--bin-path') + 1];
  const outPath = args[args.indexOf('--out-path') + 1];
  logs.push({ jar, mode: 'hap' });
  fs.writeFileSync(logPath, JSON.stringify(logs), 'utf8');
  fs.writeFileSync(outPath, buildSingleEntryStoredZip('entry-default-signed.bin', fs.readFileSync(binPath)));
  process.exit(0);
}
const cmd = args[2];
const inFormIdx = args.indexOf('-inForm');
const inForm = inFormIdx !== -1 ? args[inFormIdx + 1] : '';
logs.push({ tool: 'java', jar, cmd, inForm, hasLocalSign: args.includes('localSign'), signAlg: args[args.indexOf('-signAlg') + 1] });
fs.writeFileSync(logPath, JSON.stringify(logs), 'utf8');
if (cmd === 'sign-app') {
  const inFile = args[args.indexOf('-inFile') + 1];
  const outFile = args[args.indexOf('-outFile') + 1];
  const prof = path.basename(args[args.indexOf('-profileFile') + 1]);
  if (inForm === 'bin') {
    if (args[args.indexOf('-profileSigned') + 1] !== '1') process.exit(3);
    fs.writeFileSync(outFile, Buffer.concat([fs.readFileSync(inFile), Buffer.from('|BIN_SIG:' + prof), fs.readFileSync(args[args.indexOf('-profileFile') + 1])]));
  } else {
    if (args[args.indexOf('-compatibleVersion') + 1] !== '10') process.exit(4);
    // Preserve inner entry-default-signed.bin while appending HAP signature comment
    const rawZip = fs.readFileSync(inFile);
    const eocdPos = rawZip.lastIndexOf(Buffer.from([0x50, 0x4b, 0x05, 0x06]));
    const comment = Buffer.from('HAP_SIG:' + prof);
    const outZip = Buffer.concat([rawZip.subarray(0, eocdPos + 20), Buffer.alloc(2), comment]);
    outZip.writeUInt16LE(comment.length, eocdPos + 20);
    fs.writeFileSync(outFile, outZip);
  }
} else if (cmd === 'verify-app') {
  fs.writeFileSync(args[args.indexOf('-outCertChain') + 1], ${JSON.stringify(certPem)});
  const hap = fs.readFileSync(args[args.indexOf('-inFile') + 1]);
  const profile = hap.subarray(hap.lastIndexOf('HAP_SIG:') + 8).toString();
  fs.copyFileSync(path.join(${JSON.stringify(signDir)}, profile), args[args.indexOf('-outProfile') + 1]);
}
process.exit(0);
`
  )
}

test('resolveSigningMaterials enforces zero-default secrets and scrubSecrets redacts sensitive substrings', () => {
  const tmpSignDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-sign-unit-'))
  try {
    fs.writeFileSync(path.join(tmpSignDir, 'watch.p12'), Buffer.from('mock-store-bytes'))
    fs.writeFileSync(path.join(tmpSignDir, 'watch.cer'), certPem)
    fs.writeFileSync(path.join(tmpSignDir, 'watch.p7b'), makeProfileJson(['mock']))

    assert.throws(
      () => resolveSigningMaterials(tmpSignDir, {}),
      /Missing required signing environment variables: HUAWEI_WATCH_KEYSTORE_PASSWORD, HUAWEI_WATCH_KEY_ALIAS, HUAWEI_WATCH_KEY_PASSWORD/
    )

    const mockStoreInput = 'SYNTHETIC_UNIT_STORE_INPUT'
    const mockAliasInput = 'SYNTHETIC_UNIT_ALIAS_INPUT'
    const mockKeyInput = 'SYNTHETIC_UNIT_KEY_INPUT'

    const mat = resolveSigningMaterials(tmpSignDir, {
      HUAWEI_WATCH_KEYSTORE_PASSWORD: mockStoreInput,
      HUAWEI_WATCH_KEY_ALIAS: mockAliasInput,
      HUAWEI_WATCH_KEY_PASSWORD: mockKeyInput
    })
    assert.ok(mat.keystoreFile.endsWith('watch.p12'))
    assert.ok(mat.appCertFile.endsWith('watch.cer'))
    assert.ok(mat.profileFile.endsWith('watch.p7b'))
    assert.equal(mat.profileFiles.length, 1)

    const scrubbed = scrubSecrets(
      `sign failed for alias=${mockAliasInput} store=${mockStoreInput} key=${mockKeyInput}`,
      [mockStoreInput, mockAliasInput, mockKeyInput]
    )
    assert.equal(scrubbed.includes(mockStoreInput), false)
    assert.equal(scrubbed.includes(mockAliasInput), false)
    assert.equal(scrubbed.includes(mockKeyInput), false)
    assert.match(scrubbed, /\*\*\*/)
  } finally {
    fs.rmSync(tmpSignDir, { recursive: true, force: true })
  }
})

test('executePipeline drives hvigorw assembleHap + hap-sign-tool localSign + verify-app and cleans unsigned HAP', () => {
  const sandbox = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-pipeline-'))
  try {
    const signDir = path.join(sandbox, 'signing')
    const artifactsDir = path.join(sandbox, 'out')
    const logFile = path.join(sandbox, 'invocations.json')
    fs.mkdirSync(signDir, { recursive: true })
    fs.writeFileSync(path.join(signDir, 'watch.p12'), Buffer.from('mock-p12'))
    fs.writeFileSync(path.join(signDir, 'watch.cer'), certPem)
    fs.writeFileSync(path.join(signDir, 'watch.p7b'), makeProfileJson(['mock']))
    fs.writeFileSync(logFile, '[]', 'utf8')

    const fakeJar = path.join(sandbox, 'hap-sign-tool.jar')
    fs.writeFileSync(fakeJar, Buffer.from('mock-jar'))

    const fakeHvigor = createCrossPlatformNodeStub(
      sandbox,
      'mock-hvigorw',
      `import fs from 'node:fs';
import path from 'node:path';
const args = process.argv.slice(2);
const logPath = ${JSON.stringify(logFile)};
const logs = JSON.parse(fs.readFileSync(logPath, 'utf8'));
logs.push({ tool: 'hvigorw', args });
fs.writeFileSync(logPath, JSON.stringify(logs), 'utf8');
if (args.includes('assembleHap')) {
  const dir = path.join(process.cwd(), 'entry/build/default/outputs/default');
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'entry-default-unsigned.hap'), Buffer.from('${buildSingleEntryStoredZip('entry-default-unsigned.bin', Buffer.from('mock')).toString('base64')}', 'base64'));
}
process.exit(0);
`
    )

    fs.writeFileSync(path.join(sandbox, 'app_packing_tool.jar'), 'mock-jar')
    const fakeJava = createMockSigner(sandbox, signDir, logFile)

    executePipeline(
      ['--mode', 'release', '--signing-dir', signDir, '--output-dir', artifactsDir],
      {
        ...process.env,
        HUAWEI_WATCH_SKIP_UNIT_TESTS: '1',
        HVIGORW_BIN: fakeHvigor,
        OHPM_BIN: path.join(sandbox, 'nonexistent-ohpm'),
        HAP_SIGN_TOOL_JAR: fakeJar,
        JAVA_BIN: fakeJava,
        HUAWEI_WATCH_KEYSTORE_PASSWORD: 'SYNTHETIC_UNIT_STORE_INPUT',
        HUAWEI_WATCH_KEY_ALIAS: 'SYNTHETIC_UNIT_ALIAS_INPUT',
        HUAWEI_WATCH_KEY_PASSWORD: 'SYNTHETIC_UNIT_KEY_INPUT'
      },
      sandbox
    )

    const { app } = JSON.parse(fs.readFileSync(path.join(projectDir, 'entry/src/main/config.json'), 'utf8'))
    const name = `wrist-car-control-huawei-lite-${app.version.name}`
    const signedOut = path.join(artifactsDir, `${name}.hap`)
    const unsignedOut = path.join(artifactsDir, `${name}-unsigned.hap`)
    const sumsOut = path.join(artifactsDir, 'SHA256SUMS.txt')
    assert.equal(fs.existsSync(signedOut), true)
    assert.equal(fs.existsSync(unsignedOut), false)
    assert.equal(fs.existsSync(sumsOut), true)
    const digest = createHash('sha256').update(fs.readFileSync(signedOut)).digest('hex')
    assert.equal(fs.readFileSync(sumsOut, 'utf8'), `${digest}  ${name}.hap\n`)

    const invocations = JSON.parse(fs.readFileSync(logFile, 'utf8'))
    const assembleCall = invocations.find((i) => i.tool === 'hvigorw' && i.args.includes('assembleHap'))
    assert.ok(assembleCall)
    assert.ok(assembleCall.args.includes('buildMode=release'))
    const signCall = invocations.find((i) => i.tool === 'java' && i.cmd === 'sign-app')
    assert.ok(signCall && signCall.hasLocalSign)
    assert.equal(signCall.signAlg, 'SHA256withECDSA')
    const verifyCall = invocations.find((i) => i.tool === 'java' && i.cmd === 'verify-app')
    assert.ok(verifyCall)
  } finally {
    fs.rmSync(sandbox, { recursive: true, force: true })
  }
})

test('multi-profile (<=10 UDIDs/group) signing emits 3-step signed g1/g2 HAPs', () => {
  assert.equal(GT_TEST_MAX_PROFILE_UDIDS, 10)
  assert.deepEqual(deriveProfileGroupSuffixes(['/tmp/watch-g1.p7b', '/tmp/watch-g2.p7b']), ['-g1', '-g2'])
  assert.deepEqual(deriveProfileGroupSuffixes(['/tmp/alpha.p7b', '/tmp/beta.p7b']), ['-g1', '-g2'])

  const sandbox = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-multiprofile-'))
  try {
    const signDir = path.join(sandbox, 'signing')
    const artifactsDir = path.join(sandbox, 'out')
    const logFile = path.join(sandbox, 'invocations.json')
    fs.mkdirSync(signDir, { recursive: true })
    fs.writeFileSync(logFile, '[]', 'utf8')


    fs.writeFileSync(path.join(signDir, 'watch.p12'), Buffer.from('mock-p12'))
    fs.writeFileSync(path.join(signDir, 'watch.cer'), certPem, 'utf8')

    // 1. Oversized 20-UDID single `.p7b` is rejected upfront before flashing without leaking UDIDs
    const oversizedPath = path.join(sandbox, 'oversized-20.p7b')
    fs.writeFileSync(
      oversizedPath,
      makeProfileJson(Array.from({ length: 20 }, (_, i) => `SYNTH_SECRET_DEVICE_${i}`)),
      'utf8'
    )
    assert.throws(
      () => validateProvisioningProfiles([oversizedPath], { appCertFile: path.join(signDir, 'watch.cer') }),
      (err) => {
        assert.match(err.message, /contains 20 UDIDs, exceeding the <= 10/)
        assert.match(err.message, /GT test group/)
        assert.equal(err.message.includes('SYNTH_SECRET_DEVICE_'), false)
        return true
      }
    )

    fs.writeFileSync(oversizedPath, 'bad-profile')
    assert.throws(() => validateProvisioningProfiles([oversizedPath]), /CMS/)
    fs.writeFileSync(oversizedPath, makeProfileJson(['mock']).replace('4102444800', '1'))
    assert.throws(() => validateProvisioningProfiles([oversizedPath]), /expired/)
    fs.writeFileSync(oversizedPath, makeProfileJson(['mock'], ''))
    assert.throws(() => validateProvisioningProfiles([oversizedPath]), /development-certificate/)
    fs.writeFileSync(oversizedPath, makeProfileJson(['mock']))
    assert.throws(() => validateProvisioningProfiles([oversizedPath, oversizedPath]), /Duplicate watch/)
    assert.throws(() => validateProvisioningProfiles([oversizedPath], { maxUdids: 20 }), /group size/)

    // 2. Two split 10-UDID profiles (`g1` + `g2` = 20 watches) sharing the same `.cer` pass validation and batch-sign
    const g1Path = path.join(signDir, 'watch-g1.p7b')
    const g2Path = path.join(signDir, 'watch-g2.p7b')
    fs.writeFileSync(
      g1Path,
      makeProfileJson(Array.from({ length: 10 }, (_, i) => `SYNTH_G1_WATCH_${i}`)),
      'utf8'
    )
    fs.writeFileSync(
      g2Path,
      makeProfileJson(Array.from({ length: 10 }, (_, i) => `SYNTH_G2_WATCH_${i}`)),
      'utf8'
    )

    const prebuiltUnsigned = path.join(sandbox, 'prebuilt-unsigned.hap')
    fs.writeFileSync(
      prebuiltUnsigned,
      buildSingleEntryStoredZip('entry-default-unsigned.bin', Buffer.from('RAW_LITE_WEARABLE_BIN_PAYLOAD'))
    )

    const fakeSignJar = path.join(sandbox, 'hap-sign-tool.jar')
    const fakePackJar = path.join(sandbox, 'app_packing_tool.jar')
    fs.writeFileSync(fakeSignJar, Buffer.from('mock-sign-jar'))
    fs.writeFileSync(fakePackJar, Buffer.from('mock-pack-jar'))

    const fakeJava = createMockSigner(sandbox, signDir, logFile)

    executePipeline(
      ['--mode', 'debug', '--signing-dir', signDir, '--unsigned-hap', prebuiltUnsigned, '--output-dir', artifactsDir],
      {
        ...process.env,
        HUAWEI_WATCH_SKIP_UNIT_TESTS: '1',
        HAP_SIGN_TOOL_JAR: fakeSignJar,
        JAVA_BIN: fakeJava,
        HUAWEI_WATCH_KEYSTORE_PASSWORD: 'SYNTHETIC_UNIT_STORE_INPUT',
        HUAWEI_WATCH_KEY_ALIAS: 'SYNTHETIC_UNIT_ALIAS_INPUT',
        HUAWEI_WATCH_KEY_PASSWORD: 'SYNTHETIC_UNIT_KEY_INPUT'
      }
    )

    const { app } = JSON.parse(fs.readFileSync(path.join(projectDir, 'entry/src/main/config.json'), 'utf8'))
    const g1Hap = path.join(artifactsDir, `wrist-car-control-huawei-lite-${app.version.name}-debug-g1.hap`)
    const g2Hap = path.join(artifactsDir, `wrist-car-control-huawei-lite-${app.version.name}-debug-g2.hap`)
    assert.equal(fs.existsSync(g1Hap), true)
    assert.equal(fs.existsSync(g2Hap), true)
    assert.notEqual(
      createHash('sha256').update(fs.readFileSync(g1Hap)).digest('hex'),
      createHash('sha256').update(fs.readFileSync(g2Hap)).digest('hex')
    )
    const sums = fs.readFileSync(path.join(artifactsDir, 'SHA256SUMS.txt'), 'utf8').trim().split('\n')
    assert.equal(sums.length, 2)

    const invocations = JSON.parse(fs.readFileSync(logFile, 'utf8'))
    assert.equal(invocations.filter((i) => i.cmd === 'sign-app' && i.inForm === 'bin').length, 2)
    assert.equal(invocations.filter((i) => i.jar === 'app_packing_tool.jar').length, 2)
    assert.equal(invocations.filter((i) => i.cmd === 'sign-app' && i.inForm === 'zip').length, 2)
    assert.equal(invocations.filter((i) => i.cmd === 'verify-app' && i.inForm === 'zip').length, 2)
  } finally {
    fs.rmSync(sandbox, { recursive: true, force: true })
  }
})

test('stageHuaweiGtBundles splits runtime into 6 self-contained Error-34-safe bundles and preserves full BandMessage v1 E2E behavior', () => {
  assert.equal(GT_FIRMWARE_INPUTJS_LIMIT_BYTES, 32 * 1024)
  assert.equal(GT_FIRMWARE_SNAPSHOT_LIMIT_BYTES, 24 * 1024)
  assert.ok(GT_COMPILED_JS_BUDGET_BYTES <= 26 * 1024)

  const stage = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-gt6-split-unit-'))
  try {
    fs.cpSync(projectDir, stage, { recursive: true })
    stageHuaweiGtBundles(stage)

    const jsDir = path.join(stage, 'entry/src/main/js/MainAbility')
    assert.equal(fs.existsSync(path.join(jsDir, 'lib')), false, 'lib/ must not ship in gt-stage')
    const stagedConfig = JSON.parse(fs.readFileSync(path.join(stage, 'entry/src/main/config.json'), 'utf8'))
    assert.deepEqual(stagedConfig.module.js[0].pages, [
      'pages/index/index',
      'pages/session/session',
      'pages/loader/loader',
      'pages/home/home',
      'pages/settings/settings'
    ])

    const allScripts = fs.readdirSync(jsDir, { recursive: true })
      .map((f) => f.replace(/\\/g, '/'))
      .filter((f) => /\.m?js$/.test(f))
      .sort()
    assert.deepEqual(allScripts, GT_EXPECTED_COMPILED_BUNDLES.slice().sort())

    const runnableBundles = {}
    for (const rel of GT_EXPECTED_COMPILED_BUNDLES) {
      const src = fs.readFileSync(path.join(jsDir, rel), 'utf8')
      assert.doesNotMatch(src, /from\s+['"]\./, `${rel} must contain zero relative imports`)
      runnableBundles[rel] = src
        .replace(
          /^\s*import\s+([A-Za-z0-9_$]+)\s+from\s+['"]@system\.([A-Za-z0-9_]+)['"]\s*;?\s*$/gm,
          'var $1 = __requireNative("system.$2");'
        )
        .replace(/^\s*export\s+default\s+/gm, '__exportDefault = ')
    }

    const routes = []
    let subscribedMsgCb = null
    const sentWireFrames = []
    const unlinkedUris = []
    const kvStore = {}
    const nativeMocks = {
      'system.router': { replace(arg) { routes.push(arg.uri) } },
      'system.wearengine': {
        getWearEngineVersion(o) { o.complete({ data: '401' }) },
        subscribeMsg(o) { subscribedMsgCb = o.success },
        ping(o) { o.complete({ code: 202 }) },
        sendMsg(o) { sentWireFrames.push(o.message); o.success() },
        unsubscribeMsg(o) { o.success() }
      },
      'system.storage': {
        get(o) { o.success(kvStore[o.key] || '') },
        set(o) { kvStore[o.key] = o.value; o.success() }
      },
      'system.file': { delete(o) { unlinkedUris.push(o.uri); o.success() } },
      'system.vibrator': { vibrate() {} },
      'system.brightness': { setKeepScreenOn() {} },
      'system.device': { getInfo(o) { o.success({ screenShape: 'circle', width: 466, height: 466 }) } },
      'system.app': { terminate() {} }
    }

    let appInstance = null
    const ctx = vm.createContext({
      __requireNative: (name) => nativeMocks[name] || {},
      __exportDefault: null,
      getApp: () => appInstance,
      setTimeout: () => 1,
      clearTimeout: () => {},
      Date, Math, Number, String, Boolean, Array, Object, RegExp, JSON, Error, TypeError, isFinite
    })

    function loadPage(rel) {
      ctx.__exportDefault = null
      vm.runInContext(runnableBundles[rel], ctx)
      const def = ctx.__exportDefault
      assert.ok(def && typeof def === 'object', `Expected default export in ${rel}`)
      return Object.assign({}, def.data || {}, def)
    }

    const parseLastSent = () => {
      const raw = sentWireFrames.at(-1)
      return JSON.parse(raw.slice(raw.indexOf('{')))
    }

    // Cold-start bootstrap chain: app -> index -> session -> loader -> home
    appInstance = loadPage('app.js')
    appInstance.onCreate()

    const pIndex = loadPage('pages/index/index.js')
    pIndex.onInit()
    pIndex.onShow()
    assert.equal(routes.at(-1), 'pages/session/session')

    const pSession = loadPage('pages/session/session.js')
    pSession.onInit()
    pSession.onShow()
    assert.equal(routes.at(-1), 'pages/loader/loader')

    const pLoader = loadPage('pages/loader/loader.js')
    pLoader.onInit()
    pLoader.onShow()
    assert.equal(routes.at(-1), 'pages/home/home')

    // Warm re-entry into pages/index/index jumps straight to pages/home/home
    pIndex.onShow()
    assert.equal(routes.at(-1), 'pages/home/home')

    const pHome = loadPage('pages/home/home.js')
    pHome.onInit()
    pHome.onShow()

    const fixtures = JSON.parse(fs.readFileSync(path.join(repoRoot, 'protocol/band-message-v1-fixtures.json'), 'utf8'))
    const helloFrame = parseLastSent()
    assert.equal(helloFrame.type, 'hello')
    assert.equal(helloFrame.bandApp, '0.1.6')

    subscribedMsgCb({ data: JSON.stringify({ ...fixtures.phoneMessages.helloReply, id: helloFrame.id }) })
    const statusFrame = parseLastSent()
    assert.equal(statusFrame.type, 'status')

    subscribedMsgCb({
      data: JSON.stringify({
        ...fixtures.phoneMessages.statusReadyHybrid.payload,
        id: statusFrame.id,
        vehicleId: 'car_1',
        vehicles: [
          { id: 'car_1', name: '星舰 7', type: 'car', brand: 'GEELY', metric: '520 km' },
          { id: 'car_2', name: '极氪 007', type: 'car', brand: 'ZEEKR', metric: '610 km' }
        ]
      })
    })
    assert.equal(pHome.heroValue, fixtures.phoneMessages.statusReadyHybrid.expected.heroValue)
    assert.equal(pHome.canSwitchVehicles, true)
    assert.equal(pHome.slotRows.length, 2)

    // Control prepare -> confirm -> execute -> waiting_unlock -> cancel
    pHome.onSlotTap('lock')
    const prepFrame = parseLastSent()
    assert.equal(prepFrame.type, 'prepare')
    subscribedMsgCb({ data: JSON.stringify({ ...fixtures.phoneMessages.prepareConfirmReply, id: prepFrame.id }) })
    assert.equal(pHome.confirmVisible, true)
    pHome.onConfirmExecute()
    const execFrame = parseLastSent()
    assert.equal(execFrame.type, 'execute')
    subscribedMsgCb({
      data: JSON.stringify({
        v: 1,
        id: execFrame.id,
        type: 'execute_ack',
        status: 'waiting_unlock',
        remainingMs: 30000,
        queueId: 3,
        message: '请解锁手机继续执行'
      })
    })
    assert.equal(pHome.waitingUnlockCancelable, true)
    pHome.onCancelWaitingUnlock()
    assert.equal(parseLastSent().type, 'cancel')

    // 4-car LRU unlink eviction
    for (const h of ['hashCar001', 'hashCar002', 'hashCar003', 'hashCar004', 'hashCar005']) {
      subscribedMsgCb({
        data: JSON.stringify({
          v: 1,
          id: 'push_' + h,
          type: 'reply',
          status: 'ready',
          carImageHash: h,
          vehicle: { totalKm: 320, updatedAt: 1700000000000 },
          mapped: ['lock'],
          available: ['lock']
        })
      })
      subscribedMsgCb({ isFileType: true, name: `pcc_car_${h}.png` })
    }
    assert.deepEqual(unlinkedUris, ['internal://app/pcc_car_hashCar001.png'])

    // Settings navigation & return mapping ('pages/index/index' -> 'pages/home/home')
    pHome.onOpenSettings()
    assert.equal(routes.at(-1), 'pages/settings/settings')
    const pSettings = loadPage('pages/settings/settings.js')
    pSettings.onInit()
    pSettings.onShow()
    const settingsStatus = parseLastSent()
    assert.equal(settingsStatus.type, 'status')
    subscribedMsgCb({
      data: JSON.stringify({
        ...fixtures.phoneMessages.statusReadyHybrid.payload,
        id: settingsStatus.id,
        vehicleId: 'car_1',
        vehicles: [
          { id: 'car_1', name: '星舰 7', type: 'car', brand: 'GEELY', metric: '520 km' },
          { id: 'car_2', name: '极氪 007', type: 'car', brand: 'ZEEKR', metric: '610 km' }
        ]
      })
    })
    pSettings.onPickVehicle('car_2')
    const switchFrame = parseLastSent()
    assert.equal(switchFrame.type, 'switch_vehicle')
    assert.equal(switchFrame.vehicleId, 'car_2')
    assert.equal(routes.at(-1), 'pages/home/home')
  } finally {
    fs.rmSync(stage, { recursive: true, force: true })
  }
})

test('workflow_dispatch build-huawei-watch.yml and PowerShell wrapper stay strictly aligned and secret-safe', () => {
  const wfPath = path.join(repoRoot, '.github/workflows/build-huawei-watch.yml')
  const psPath = path.join(repoRoot, 'scripts/build-huawei-watch.ps1')
  const validate = fs.readFileSync(wfPath, 'utf8')
  const dispatch = fs.readFileSync(path.join(repoRoot, '.github/workflows/build.yml'), 'utf8')
  assert.doesNotMatch(validate, /secrets\.|id-token: write|environment: huawei-gt-test/)
  assert.match(dispatch, /uses: \.\/\.github\/workflows\/build-huawei-watch\.yml/)
  const start = dispatch.indexOf('\n  gt-package:')
  const end = dispatch.indexOf('\n  build:', start)
  assert.ok(start > 0 && end > start)
  const wf = validate + dispatch.slice(start, end)
  assert.match(wf, /needs: gt/)
  assert.match(wf, /inputs\.huawei_test == 'unsigned' \|\| inputs\.huawei_test == 'signed'/)
  assert.match(wf, /access_token_scopes: https:\/\/www\.googleapis\.com\/auth\/drive\.readonly\s*\n/)
  assert.doesNotMatch(wf, /HUAWEI_DRIVE_READ_TOKEN|credentials_json/)
  const ps = fs.readFileSync(psPath, 'utf8')

  assert.match(wf, /workflow_dispatch:/)
  assert.equal(/\n\s*push:/.test(wf), false, 'no build on push')
  assert.match(wf, /workflow_call:/)
  assert.match(wf, /github.event_name == 'workflow_dispatch'/)
  assert.match(wf, /github\.actor == github\.repository_owner/)
  assert.match(wf, /github\.triggering_actor == github\.repository_owner/)
  assert.match(wf, /environment: huawei-gt-test/)
  assert.match(wf, /github\.ref == 'refs\/heads\/ci\/huawei-gt-private-test'/)
  assert.doesNotMatch(wf, /actions\/cache@|self-hosted|pull_request_target:|secrets: inherit/)
  const uploads = wf.split('uses: actions/upload-artifact@')
  assert.equal(uploads.length, 3)
  assert.match(uploads[1], /path: .*\/gt-output\.cms\s*\n/)
  assert.match(uploads[2], /path: .*\/gt-verify\.cms\s*\n/)
  assert.doesNotMatch(uploads.slice(1).join(''), /\.hap|\.p7b|\.p12|\.zip/)
  const compile = wf.slice(wf.indexOf('name: Compile'), wf.indexOf('name: Sign,'))
  assert.match(compile, /node scripts\/compile-huawei-gt\.mjs/)
  const staging = fs.readFileSync(new URL('../../../scripts/compile-huawei-gt.mjs', import.meta.url), 'utf8')
  assert.match(staging, /executePipeline\(\['--mode', 'debug', '--skip-sign'/)
  assert.doesNotMatch(staging, /HUAWEI_WATCH_(?:P12|PROFILE|KEYSTORE|KEY_PASSWORD)/)
  assert.doesNotMatch(compile, /secrets\./)
  assert.equal(/\n\s*pull_request:/.test(wf), false, 'build-huawei-watch.yml must not auto-run on pull_request')
  assert.match(wf, /scripts\/build-huawei-watch\.ps1/)
  assert.match(ps, /\[switch\]\$ValidateOnly/)
  assert.match(ps, /\[string\]\$Mode\s*=\s*'release'/)
  assert.match(ps, /\[string\]\$SigningDir/)
  assert.match(ps, /\[string\]\$ProfileFiles/)
  assert.match(ps, /\[string\]\$UnsignedHap/)
  assert.match(ps, /\[string\]\$OutputDir/)
  assert.match(ps, /\[switch\]\$SkipSign/)

  for (const secretName of [
    'HUAWEI_WATCH_P12_BASE64',
    'HUAWEI_WATCH_KEYSTORE_PASSWORD',
    'HUAWEI_WATCH_KEY_ALIAS',
    'HUAWEI_WATCH_KEY_PASSWORD',
    'HUAWEI_WATCH_CERT_BASE64',
    'HUAWEI_WATCH_PROFILE_P7B_BASE64',
    'HUAWEI_DRIVE_FILE_ID',
    'HUAWEI_OUTPUT_RECIPIENT_CERT_BASE64',
    'HUAWEI_CMDLINE_TOOLS_SHA256'
  ]) {
    assert.ok(wf.includes(`secrets.${secretName}`), `Workflow must reference secrets.${secretName}`)
  }
})
