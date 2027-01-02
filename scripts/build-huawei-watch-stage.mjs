#!/usr/bin/env node
// Cross-platform preflight check, Hvigor Stage HAP compilation, and 1-step hap-sign-tool localSign driver
// for `huawei/watch` (HarmonyOS NEXT Stage Wearable `.hap`, API 18 `5.1.0(18)` pure `stageMode` for HUAWEI WATCH 5 / 6+ / Ultimate 2).
//
// Usage:
//   node scripts/build-huawei-watch-stage.mjs --validate-only
//   node scripts/build-huawei-watch-stage.mjs [--mode release|debug] [--signing-dir <dir>] [--profile-files <p1.p7b,p2.p7b>] [--unsigned-hap <file>] [--output-dir <dir>] [--skip-sign]

import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import {
  WATCH_BUNDLE_NAME,
  deriveProfileGroupSuffixes,
  findUnsignedHapOutput,
  resolveHapSignToolJar,
  resolveHvigorBinary,
  resolveOhpmBinary
} from './build-huawei-watch.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch')

const ALLOWED_MODES = new Set(['debug', 'release'])
const ALLOWED_SIGN_ALGS = new Set(['SHA256withECDSA', 'SHA384withECDSA'])
export const STAGE_MAX_PROFILE_UDIDS = 100

export function parseStageCliOptions(argv, env = process.env, platform = process.platform) {
  const validateOnly = argv.includes('--validate-only')
  const skipSign = argv.includes('--skip-sign')

  function readArgValue(flag, fallback) {
    const idx = argv.indexOf(flag)
    if (idx !== -1) {
      if (!argv[idx + 1]?.trim() || argv[idx + 1].startsWith('--')) {
        throw new Error(`Missing value for ${flag}.`)
      }
      return argv[idx + 1]
    }
    return fallback
  }

  const mode = readArgValue('--mode', 'release')
  if (!ALLOWED_MODES.has(mode)) {
    throw new Error(`Invalid --mode "${mode}": expected "release" or "debug".`)
  }

  const defaultWinSigning = 'D:\\zzz\\huawei-watch-stage-signing'
  const signingDir = readArgValue(
    '--signing-dir',
    env.HUAWEI_STAGE_SIGNING_DIR || env.HUAWEI_WATCH_SIGNING_DIR || (platform === 'win32' ? defaultWinSigning : '')
  )
  const profileFiles = readArgValue(
    '--profile-files',
    env.HUAWEI_STAGE_PROFILE_FILES || env.HUAWEI_WATCH_PROFILE_FILES || ''
  ).trim()
  const unsignedHapRaw = readArgValue('--unsigned-hap', env.HUAWEI_STAGE_UNSIGNED_HAP || '').trim()
  const unsignedHap = unsignedHapRaw ? path.resolve(repoRoot, unsignedHapRaw) : ''
  const outputDir = readArgValue(
    '--output-dir',
    env.HUAWEI_STAGE_OUTPUT_DIR || path.join(repoRoot, 'artifacts', 'huawei-stage')
  )
  const signAlg = (env.HUAWEI_WATCH_SIGN_ALG || 'SHA256withECDSA').trim()
  if (!ALLOWED_SIGN_ALGS.has(signAlg)) {
    throw new Error(`Unsupported HUAWEI_WATCH_SIGN_ALG "${signAlg}": expected SHA256withECDSA or SHA384withECDSA.`)
  }

  const maxUdidsRaw = String(
    readArgValue('--max-profile-udids', env.HUAWEI_STAGE_MAX_PROFILE_UDIDS || String(STAGE_MAX_PROFILE_UDIDS))
  ).trim()
  const maxProfileUdids = Number.parseInt(maxUdidsRaw, 10)
  if (!/^\d+$/.test(maxUdidsRaw) || maxProfileUdids < 1 || maxProfileUdids > STAGE_MAX_PROFILE_UDIDS) {
    throw new Error(`Invalid max profile UDID limit "${maxUdidsRaw}": expected integer 1..${STAGE_MAX_PROFILE_UDIDS}.`)
  }

  return {
    validateOnly,
    skipSign,
    mode,
    signingDir,
    profileFiles,
    unsignedHap,
    outputDir: path.resolve(repoRoot, outputDir),
    signAlg,
    maxProfileUdids
  }
}

export function verifyStageProjectRedlines(targetProjectDir = projectDir) {
  if (fs.existsSync(path.join(targetProjectDir, 'entry/src/main/config.json'))) {
    throw new Error('Legacy FA config.json must not exist in a pure Stage Wearable project')
  }

  const requiredFiles = [
    'AppScope/app.json5',
    'AppScope/resources/base/element/string.json',
    'AppScope/resources/base/media/app_icon.png',
    'build-profile.json5',
    'hvigor/hvigor-config.json5',
    'hvigorfile.ts',
    'oh-package.json5',
    'entry/build-profile.json5',
    'entry/hvigorfile.ts',
    'entry/oh-package.json5',
    'entry/src/main/module.json5',
    'entry/src/main/resources/base/profile/main_pages.json',
    'entry/src/main/resources/base/profile/form_config.json',
    'entry/src/main/ets/entryability/EntryAbility.ets',
    'entry/src/main/ets/entryformability/PocketCarFormAbility.ets',
    'entry/src/main/ets/pages/Index.ets',
    'entry/src/main/ets/widget/pages/WidgetCard.ets'
  ]
  for (const rel of requiredFiles) {
    if (!fs.existsSync(path.join(targetProjectDir, rel))) {
      throw new Error(`Missing required Stage Wearable file: ${rel}`)
    }
  }

  const appJson = JSON.parse(fs.readFileSync(path.join(targetProjectDir, 'AppScope/app.json5'), 'utf8'))
  const buildProfile = JSON.parse(fs.readFileSync(path.join(targetProjectDir, 'build-profile.json5'), 'utf8'))
  const entryProfile = JSON.parse(fs.readFileSync(path.join(targetProjectDir, 'entry/build-profile.json5'), 'utf8'))
  const moduleJson = JSON.parse(fs.readFileSync(path.join(targetProjectDir, 'entry/src/main/module.json5'), 'utf8'))
  const mainPages = JSON.parse(
    fs.readFileSync(path.join(targetProjectDir, 'entry/src/main/resources/base/profile/main_pages.json'), 'utf8')
  )
  const formConfig = JSON.parse(
    fs.readFileSync(path.join(targetProjectDir, 'entry/src/main/resources/base/profile/form_config.json'), 'utf8')
  )

  if (appJson?.app?.bundleName !== WATCH_BUNDLE_NAME) {
    throw new Error(`Stage bundleName mismatch: expected ${WATCH_BUNDLE_NAME}, got ${appJson?.app?.bundleName}`)
  }
  if (!Number.isInteger(appJson?.app?.versionCode) || appJson.app.versionCode < 1) {
    throw new Error(`Invalid Stage versionCode: ${appJson?.app?.versionCode}`)
  }

  const prod = buildProfile?.app?.products?.[0]
  if (!prod || prod.runtimeOS !== 'HarmonyOS') {
    throw new Error('Stage build-profile.json5 product runtimeOS must be "HarmonyOS"')
  }
  if (prod.compatibleSdkVersion !== '5.1.0(18)') {
    throw new Error(`Stage compatibleSdkVersion must be "5.1.0(18)" (Wearable API 18+), got ${prod.compatibleSdkVersion}`)
  }
  if (prod.buildOption?.strictMode?.useNormalizedOHMUrl !== true) {
    throw new Error('Stage build-profile.json5 must enable useNormalizedOHMUrl: true')
  }

  if (entryProfile.apiType !== 'stageMode') {
    throw new Error(`Stage entry/build-profile.json5 apiType must be "stageMode", got ${entryProfile.apiType}`)
  }

  const mod = moduleJson?.module || {}
  if (JSON.stringify(mod.deviceTypes) !== '["wearable"]') {
    throw new Error(`Stage module.json5 deviceTypes must be strictly ["wearable"], got ${JSON.stringify(mod.deviceTypes)}`)
  }
  if (mod.mainElement !== 'EntryAbility') {
    throw new Error(`Stage module.json5 mainElement must be "EntryAbility", got ${mod.mainElement}`)
  }

  const metadataMap = new Map((mod.metadata || []).map((m) => [m.name, m.value]))
  if (metadataMap.get('wearEngineRemoteAppNameList') !== 'com.otrong.carcontrol.phone') {
    throw new Error('Stage module.json5 must declare wearEngineRemoteAppNameList="com.otrong.carcontrol.phone"')
  }
  if (metadataMap.get('wearEngineUIAbilityName') !== 'EntryAbility') {
    throw new Error('Stage module.json5 must declare wearEngineUIAbilityName="EntryAbility"')
  }

  if (!Array.isArray(mainPages.src) || !mainPages.src.includes('pages/Index')) {
    throw new Error('main_pages.json must include "pages/Index"')
  }

  const forms = Array.isArray(formConfig.forms) ? formConfig.forms : []
  const defaultForms = forms.filter((f) => f.isDefault === true)
  if (forms.length === 0 || defaultForms.length !== 1) {
    throw new Error('form_config.json must declare exactly one default Form Kit wrist card')
  }
  for (const f of forms) {
    if (f.updateEnabled && !f.updateDuration && !f.scheduledUpdateTime) {
      throw new Error(`Form ${f.name} enables updateEnabled without updateDuration or scheduledUpdateTime`)
    }
  }

  // Verify every `.js` module imported by `.ets` files has a matching `.d.ts` declaration and zero `any`/`unknown` in `.ets`
  const etsRoot = path.join(targetProjectDir, 'entry/src/main/ets')
  const allEtsFiles = fs.readdirSync(etsRoot, { recursive: true })
    .map((f) => String(f).replace(/\\/g, '/'))
    .filter((f) => f.endsWith('.ets'))
  for (const relEts of allEtsFiles) {
    const fullPath = path.join(etsRoot, relEts)
    const src = fs.readFileSync(fullPath, 'utf8')
    if (/:\s*(?:any|unknown)\b/.test(src)) {
      throw new Error(`ArkTS strict type violation (any/unknown forbidden) in ${relEts}`)
    }
  }
  const libRoot = path.join(etsRoot, 'lib')
  const jsLibs = fs.readdirSync(libRoot).filter((f) => f.endsWith('.js'))
  for (const jsFile of jsLibs) {
    const dtsFile = jsFile.replace(/\.js$/, '.d.ts')
    if (!fs.existsSync(path.join(libRoot, dtsFile))) {
      throw new Error(`Missing strict TypeScript declaration ${dtsFile} for Stage JS module ${jsFile}`)
    }
  }

  console.log('[huawei-watch-stage] Verified pure Stage Wearable API 18 (5.1.0(18)) config, Form Kit card, & ArkTS strict typing.')
  return {
    versionName: String(appJson.app.versionName),
    versionCode: Number(appJson.app.versionCode)
  }
}

function extractPemCertDerList(certPemBuffer) {
  const pemText = certPemBuffer.toString('utf8')
  const matches = [...pemText.matchAll(/-----BEGIN CERTIFICATE-----([\s\S]*?)-----END CERTIFICATE-----/g)]
  return matches.map((m) => Buffer.from(m[1].replace(/\s+/g, ''), 'base64'))
}

function normalizeLeafDer(certText) {
  const trimmed = String(certText || '').trim()
  if (!trimmed) return null
  if (trimmed.includes('BEGIN CERTIFICATE')) {
    const ders = extractPemCertDerList(Buffer.from(trimmed, 'utf8'))
    return ders[0] || null
  }
  const raw = Buffer.from(trimmed.replace(/\s+/g, ''), 'base64')
  if (raw.toString('utf8').includes('BEGIN CERTIFICATE')) {
    const ders = extractPemCertDerList(raw)
    return ders[0] || null
  }
  return raw
}

function parseStageProfilePayload(rawBuffer, label) {
  if (!rawBuffer || rawBuffer.length === 0) {
    throw new Error(`Empty provisioning profile: ${label}`)
  }
  const parseJson = (buf) => {
    try {
      return JSON.parse(buf.toString('utf8'))
    } catch {
      throw new Error('Invalid Stage provisioning profile JSON.')
    }
  }
  if (rawBuffer.toString('utf8').trimStart().startsWith('{')) return parseJson(rawBuffer)
  if (rawBuffer[0] !== 0x30) throw new Error('Expected a CMS (.p7b) provisioning profile.')
  const cms = spawnSync('openssl', ['cms', '-verify', '-binary', '-inform', 'DER', '-noverify'], {
    input: rawBuffer,
    stdio: ['pipe', 'pipe', 'pipe']
  })
  if (cms.status !== 0 || !cms.stdout || cms.stdout.length === 0) {
    throw new Error(`Failed to parse PKCS#7 provisioning profile ${label} via openssl cms.`)
  }
  return parseJson(cms.stdout)
}

export function resolveStageSigningMaterials(signingDir, env = process.env, options = {}) {
  if (!signingDir || !fs.existsSync(signingDir) || !fs.statSync(signingDir).isDirectory()) {
    throw new Error('Signing directory not found. Provide --signing-dir / HUAWEI_STAGE_SIGNING_DIR or pass --skip-sign.')
  }
  const pickSingle = (exts, explicitName, label) => {
    if (explicitName && explicitName.trim()) {
      const full = path.isAbsolute(explicitName.trim()) ? explicitName.trim() : path.join(signingDir, explicitName.trim())
      if (!fs.existsSync(full) || !fs.statSync(full).isFile()) {
        throw new Error(`Missing ${label} file: ${path.basename(full)}`)
      }
      return full
    }
    const found = fs.readdirSync(signingDir).filter((n) => {
      const lower = n.toLowerCase()
      return exts.some((e) => lower.endsWith(e)) && fs.statSync(path.join(signingDir, n)).isFile()
    })
    if (found.length !== 1) {
      throw new Error(`Expected exactly 1 ${label} (${exts.join('/')}) in signing directory, found ${found.length}.`)
    }
    return path.join(signingDir, found[0])
  }

  const keystoreFile = pickSingle(['.p12', '.jks'], env.HUAWEI_STAGE_KEYSTORE_FILE || env.HUAWEI_WATCH_KEYSTORE_FILE, 'keystore')
  const appCertFile = pickSingle(['.cer', '.pem'], env.HUAWEI_STAGE_CERT_FILE || env.HUAWEI_WATCH_CERT_FILE, 'app certificate')

  const rawList = (options.profileFiles || env.HUAWEI_STAGE_PROFILE_FILES || env.HUAWEI_WATCH_PROFILE_FILES || '').trim()
  let profileFiles
  if (rawList) {
    profileFiles = rawList.split(/[,;\r\n]+/).map((s) => s.trim()).filter(Boolean).map((p) => {
      const full = path.isAbsolute(p) ? p : path.join(signingDir, p)
      if (!fs.existsSync(full) || !fs.statSync(full).isFile()) {
        throw new Error(`Missing provisioning profile file: ${path.basename(full)}`)
      }
      return path.resolve(full)
    })
  } else {
    profileFiles = fs.readdirSync(signingDir)
      .filter((n) => n.toLowerCase().endsWith('.p7b') && fs.statSync(path.join(signingDir, n)).isFile())
      .sort((a, b) => a.localeCompare(b, 'en', { numeric: true }))
      .map((n) => path.join(signingDir, n))
  }
  if (profileFiles.length === 0) {
    throw new Error('No provisioning profile (.p7b) found in signing directory.')
  }

  const keystorePwd = (env.HUAWEI_STAGE_KEYSTORE_PASSWORD || env.HUAWEI_WATCH_KEYSTORE_PASSWORD || '').trim()
  const keyAlias = (env.HUAWEI_STAGE_KEY_ALIAS || env.HUAWEI_WATCH_KEY_ALIAS || '').trim()
  const keyPwd = (env.HUAWEI_STAGE_KEY_PASSWORD || env.HUAWEI_WATCH_KEY_PASSWORD || '').trim()
  const missing = []
  if (!keystorePwd) missing.push('HUAWEI_WATCH_KEYSTORE_PASSWORD')
  if (!keyAlias) missing.push('HUAWEI_WATCH_KEY_ALIAS')
  if (!keyPwd) missing.push('HUAWEI_WATCH_KEY_PASSWORD')
  if (missing.length > 0) {
    throw new Error(`Missing required signing environment variables: ${missing.join(', ')}`)
  }

  const maxUdids = options.maxProfileUdids ?? STAGE_MAX_PROFILE_UDIDS
  const certChainDers = extractPemCertDerList(fs.readFileSync(appCertFile))
  if (certChainDers.length === 0) {
    throw new Error('Invalid Stage watch certificate chain.')
  }

  let sharedLeafSha256 = null
  let appIdentifier = ''
  const seenDeviceDigests = new Set()

  for (const [idx, profilePath] of profileFiles.entries()) {
    const label = `#${idx + 1}`
    const payload = parseStageProfilePayload(fs.readFileSync(profilePath), label)
    const now = Date.now() / 1000
    if (!(payload?.validity?.['not-before'] <= now && now <= payload?.validity?.['not-after'])) {
      throw new Error(`Provisioning profile ${label} expired or not yet valid.`)
    }
    const bundleInfo = payload['bundle-info'] || {}
    if (bundleInfo['bundle-name'] !== WATCH_BUNDLE_NAME) {
      throw new Error(`Provisioning profile ${label} bundle-name does not match "${WATCH_BUNDLE_NAME}".`)
    }
    if (typeof bundleInfo['app-identifier'] === 'string' && /^[1-9][0-9]{6,23}$/.test(bundleInfo['app-identifier'].trim())) {
      appIdentifier = bundleInfo['app-identifier'].trim()
    }
    if (payload.type === 'debug') {
      const debugInfo = payload['debug-info'] || {}
      const rawIds = Array.isArray(debugInfo['device-ids']) ? debugInfo['device-ids'] : []
      const normIds = rawIds.map((id) => (typeof id === 'string' ? id.trim().toLowerCase() : '')).filter(Boolean)
      if (normIds.length === 0 || normIds.length > maxUdids || new Set(normIds).size !== normIds.length) {
        throw new Error(`Provisioning profile ${label} must contain 1..${maxUdids} unique watch UDIDs.`)
      }
      for (const normId of normIds) {
        const digest = crypto.createHash('sha256').update(normId).digest('hex')
        if (seenDeviceDigests.has(digest)) {
          throw new Error(`Duplicate watch UDID detected across grouped profiles (${label}).`)
        }
        seenDeviceDigests.add(digest)
      }
    }
    const certField = bundleInfo['development-certificate'] || bundleInfo['distribution-certificate']
    const leafDer = normalizeLeafDer(certField)
    if (!leafDer || !certChainDers.some((c) => c.equals(leafDer))) {
      throw new Error(`Provisioning profile ${label} certificate does not match ${path.basename(appCertFile)}.`)
    }
    const leafSha = crypto.createHash('sha256').update(leafDer).digest('hex')
    if (sharedLeafSha256 && sharedLeafSha256 !== leafSha) {
      throw new Error(`Grouped provisioning profile ${label} uses a different signing certificate.`)
    }
    sharedLeafSha256 = leafSha
  }

  return {
    keystoreFile,
    appCertFile,
    leafSha256: sharedLeafSha256,
    appIdentifier,
    profileFiles,
    keystorePwd,
    keyAlias,
    keyPwd
  }
}

export function runStageHapSignTool({
  javaBin = process.env.JAVA_BIN || 'java',
  hapSignToolJar,
  unsignedHapPath,
  signedHapPath,
  signAlg = 'SHA256withECDSA',
  materials,
  profileFile = materials.profileFiles[0],
  signCode = (process.env.HUAWEI_STAGE_SIGN_CODE || '1').trim()
}) {
  const useWinShell = process.platform === 'win32' && /\.(cmd|bat)$/i.test(javaBin)
  const workTmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-stage-sign-'))
  try {
    const runSdk = (args, label) => {
      const result = spawnSync(javaBin, args, {
        shell: useWinShell,
        stdio: ['ignore', 'pipe', 'pipe']
      })
      if (result.status !== 0) {
        throw new Error(`${label} failed (exit=${result.status}).`)
      }
    }

    const candidate = path.join(workTmpDir, 'entry-stage-signed.hap')
    const signArgs = [
      '-jar', hapSignToolJar, 'sign-app',
      '-mode', 'localSign',
      '-inForm', 'zip',
      '-compatibleVersion', '18',
      '-keyAlias', materials.keyAlias,
      '-signAlg', signAlg,
      '-appCertFile', materials.appCertFile,
      '-profileFile', profileFile,
      '-inFile', unsignedHapPath,
      '-keystoreFile', materials.keystoreFile,
      '-outFile', candidate,
      '-keyPwd', materials.keyPwd,
      '-keystorePwd', materials.keystorePwd
    ]
    if (signCode === '0' || signCode === '1') {
      signArgs.push('-signCode', signCode)
    }
    runSdk(signArgs, 'hap-sign-tool sign-app (stage zip)')

    if (!fs.existsSync(candidate) || fs.statSync(candidate).size <= fs.statSync(unsignedHapPath).size) {
      throw new Error('Missing or truncated signed Stage HAP.')
    }

    const outCertChain = path.join(workTmpDir, 'verify-certchain.cer')
    const outProfile = path.join(workTmpDir, 'verify-profile.p7b')
    runSdk([
      '-jar', hapSignToolJar, 'verify-app',
      '-inForm', 'zip',
      '-inFile', candidate,
      '-outCertChain', outCertChain,
      '-outProfile', outProfile
    ], 'hap-sign-tool verify-app (stage zip)')

    const expectedProfile = fs.readFileSync(profileFile)
    if (!fs.existsSync(outProfile) || !fs.readFileSync(outProfile).equals(expectedProfile)) {
      throw new Error('Verified Stage HAP contains a different provisioning profile.')
    }
    if (!fs.existsSync(outCertChain) || !extractPemCertDerList(fs.readFileSync(outCertChain))
        .some((der) => crypto.createHash('sha256').update(der).digest('hex') === materials.leafSha256)) {
      throw new Error('Verified Stage HAP certificate differs from the profile signer.')
    }
    fs.copyFileSync(candidate, signedHapPath)
  } finally {
    fs.rmSync(workTmpDir, { recursive: true, force: true })
  }
}

function computeSha256Hex(filePath) {
  return crypto.createHash('sha256').update(fs.readFileSync(filePath)).digest('hex')
}

export function executeStagePipeline(argv = process.argv.slice(2), env = process.env, buildDir = projectDir) {
  const opts = parseStageCliOptions(argv, env)
  const meta = verifyStageProjectRedlines(projectDir)

  const testFiles = [
    'test/frames.test.mjs',
    'test/stage-p2p-transport.test.mjs',
    'test/garage-controller.test.mjs',
    'test/protocol-contract.test.mjs',
    'test/stage-project-redlines.test.mjs'
  ].filter((rel) => fs.existsSync(path.join(projectDir, rel)))

  if (env.HUAWEI_STAGE_SKIP_UNIT_TESTS !== '1') {
    const testRun = spawnSync(process.execPath, ['--test', ...testFiles], {
      cwd: projectDir,
      stdio: 'inherit'
    })
    if (testRun.status !== 0) {
      process.exit(testRun.status || 1)
    }
  }

  if (opts.validateOnly) {
    console.log('[huawei-watch-stage] Validation & unit test suite passed.')
    return
  }

  let rawUnsignedHap = ''
  if (opts.unsignedHap) {
    if (!fs.existsSync(opts.unsignedHap) || !fs.statSync(opts.unsignedHap).isFile()) {
      throw new Error(`--unsigned-hap file not found: ${opts.unsignedHap}`)
    }
    rawUnsignedHap = opts.unsignedHap
    console.log(`[huawei-watch-stage] Reusing prebuilt unsigned Stage HAP: ${rawUnsignedHap}`)
  } else {
    const hvigorCmd = resolveHvigorBinary(buildDir, env)
    const checkHvigor = spawnSync(hvigorCmd, ['-v'], {
      cwd: buildDir,
      env,
      shell: process.platform === 'win32',
      stdio: 'pipe'
    })
    if (checkHvigor.status !== 0) {
      console.error(
        '[huawei-watch-stage] DevEco Studio / Command Line Tools hvigorw not found.\n' +
          'Install HarmonyOS Command Line Tools (API 18+) or set COMMANDLINE_TOOL_DIR / HVIGORW_BIN.'
      )
      process.exit(2)
    }

    const ohpmCmd = resolveOhpmBinary(env)
    const checkOhpm = spawnSync(ohpmCmd, ['-v'], {
      cwd: buildDir,
      env,
      shell: process.platform === 'win32',
      stdio: 'pipe'
    })
    if (checkOhpm.status === 0) {
      const ohpmRes = spawnSync(ohpmCmd, ['install', '--all'], {
        cwd: buildDir,
        env,
        shell: process.platform === 'win32',
        stdio: 'inherit'
      })
      if (ohpmRes.status !== 0) {
        process.exit(ohpmRes.status || 1)
      }
    }

    const debuggable = opts.mode === 'debug' ? 'true' : 'false'
    const hvigorArgs = [
      'assembleHap',
      '--mode', 'module',
      '-p', 'product=default',
      '-p', `buildMode=${opts.mode}`,
      '-p', `debuggable=${debuggable}`,
      '--no-daemon'
    ]
    console.log(`[huawei-watch-stage] Running ${hvigorCmd} ${hvigorArgs.join(' ')}`)
    const buildRes = spawnSync(hvigorCmd, hvigorArgs, {
      cwd: buildDir,
      env,
      shell: process.platform === 'win32',
      stdio: 'inherit'
    })
    if (buildRes.status !== 0) {
      process.exit(buildRes.status || 1)
    }
    rawUnsignedHap = findUnsignedHapOutput(buildDir)
  }

  fs.mkdirSync(opts.outputDir, { recursive: true })
  const modeSuffix = opts.mode === 'debug' ? '-debug' : ''
  const unsignedArtifactName = `wrist-car-control-huawei-watch-${meta.versionName}${modeSuffix}-unsigned.hap`
  const unsignedArtifactPath = path.join(opts.outputDir, unsignedArtifactName)
  const checksumLines = []

  if (opts.skipSign) {
    if (path.resolve(rawUnsignedHap) !== path.resolve(unsignedArtifactPath)) {
      fs.copyFileSync(rawUnsignedHap, unsignedArtifactPath)
    }
    const sha = computeSha256Hex(unsignedArtifactPath)
    checksumLines.push(`${sha}  ${unsignedArtifactName}`)
    fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
    console.log(`[huawei-watch-stage] Unsigned Stage HAP staged (--skip-sign): ${unsignedArtifactPath}`)
    return
  }

  const hapSignToolJar = resolveHapSignToolJar(env)
  const materials = resolveStageSigningMaterials(opts.signingDir, env, {
    profileFiles: opts.profileFiles,
    maxProfileUdids: opts.maxProfileUdids
  })
  if (materials.appIdentifier) {
    console.log(`[huawei-watch-stage] Profile appIdentifier (for phone Wear Engine config): ${materials.appIdentifier}`)
  }
  const groupSuffixes = deriveProfileGroupSuffixes(materials.profileFiles)

  for (let i = 0; i < materials.profileFiles.length; i++) {
    const profileFile = materials.profileFiles[i]
    const groupSuffix = groupSuffixes[i]
    const signedArtifactName = `wrist-car-control-huawei-watch-${meta.versionName}${modeSuffix}${groupSuffix}.hap`
    const signedArtifactPath = path.join(opts.outputDir, signedArtifactName)

    runStageHapSignTool({
      javaBin: env.JAVA_BIN || 'java',
      hapSignToolJar,
      unsignedHapPath: rawUnsignedHap,
      signedHapPath: signedArtifactPath,
      signAlg: opts.signAlg,
      materials,
      profileFile
    })

    const signedSha = computeSha256Hex(signedArtifactPath)
    checksumLines.push(`${signedSha}  ${signedArtifactName}`)
    console.log(`[huawei-watch-stage] Signed & verified Stage HAP ready: ${signedArtifactPath} (SHA-256: ${signedSha})`)
  }

  fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
}

const isDirectEntry =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url))

if (isDirectEntry) {
  try {
    executeStagePipeline()
  } catch (err) {
    console.error(`[huawei-watch-stage] Error: ${err instanceof Error ? err.message : String(err)}`)
    process.exit(1)
  }
}
