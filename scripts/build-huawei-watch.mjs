#!/usr/bin/env node
// Cross-platform preflight check, Hvigor HAP compilation, and hap-sign-tool localSign driver
// for `huawei/watch-lite` (HarmonyOS Lite Wearable `.hap`, API 12 `5.0.0(12)` / compatible `4.0.0(10)` pure `faMode`).
//
// Usage:
//   node scripts/build-huawei-watch.mjs --validate-only
//   node scripts/build-huawei-watch.mjs [--mode release|debug] [--signing-dir <dir>] [--output-dir <dir>] [--skip-sign]

import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { GT_FIRMWARE_INPUTJS_LIMIT_BYTES } from './lib/split-huawei-gt.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch-lite')

const ALLOWED_MODES = new Set(['debug', 'release'])
const ALLOWED_SIGN_ALGS = new Set(['SHA256withECDSA', 'SHA384withECDSA'])

export function parseCliOptions(argv, env = process.env, platform = process.platform) {
  const validateOnly = argv.includes('--validate-only')
  const skipSign = argv.includes('--skip-sign')

  function readArgValue(flag, fallback) {
    const idx = argv.indexOf(flag)
    if (idx !== -1 && idx + 1 < argv.length) return argv[idx + 1]
    return fallback
  }

  const mode = readArgValue('--mode', 'release')
  if (!ALLOWED_MODES.has(mode)) {
    throw new Error(`Invalid --mode "${mode}": expected "release" or "debug".`)
  }

  const defaultWinSigning = 'D:\\zzz\\huawei-watch-signing'
  const signingDir = readArgValue(
    '--signing-dir',
    env.HUAWEI_WATCH_SIGNING_DIR || (platform === 'win32' ? defaultWinSigning : '')
  )
  const outputDir = readArgValue(
    '--output-dir',
    env.HUAWEI_WATCH_OUTPUT_DIR || path.join(repoRoot, 'artifacts', 'huawei')
  )
  const signAlg = (env.HUAWEI_WATCH_SIGN_ALG || 'SHA256withECDSA').trim()
  if (!ALLOWED_SIGN_ALGS.has(signAlg)) {
    throw new Error(`Unsupported HUAWEI_WATCH_SIGN_ALG "${signAlg}": expected SHA256withECDSA or SHA384withECDSA.`)
  }

  return {
    validateOnly,
    skipSign,
    mode,
    signingDir,
    outputDir: path.resolve(repoRoot, outputDir),
    signAlg
  }
}

export function scrubSecrets(text, secretValues) {
  let out = String(text || '')
  for (const val of secretValues) {
    const s = typeof val === 'string' ? val.trim() : ''
    if (s.length >= 2) {
      out = out.split(s).join('***')
    }
  }
  return out
}

export function verifyProjectRedlines(targetProjectDir = projectDir) {
  if (fs.existsSync(path.join(targetProjectDir, 'AppScope'))) {
    throw new Error('Stage-mode AppScope/ must not exist in a pure FA Lite Wearable project (triggers GT Error 40)')
  }
  const configPath = path.join(targetProjectDir, 'entry/src/main/config.json')
  const buildProfilePath = path.join(targetProjectDir, 'build-profile.json5')
  const entryProfilePath = path.join(targetProjectDir, 'entry/build-profile.json5')
  const hvigorConfigPath = path.join(targetProjectDir, 'hvigor/hvigor-config.json5')
  for (const manifest of ['oh-package.json5', 'entry/oh-package.json5', 'entry/src/main/js/package.json']) {
    if (!fs.existsSync(path.join(targetProjectDir, manifest))) {
      throw new Error(`Missing ${manifest} required by ohpm / FA Lite JS loader`)
    }
  }

  const config = JSON.parse(fs.readFileSync(configPath, 'utf8'))
  const buildProfile = JSON.parse(fs.readFileSync(buildProfilePath, 'utf8'))
  const entryProfile = JSON.parse(fs.readFileSync(entryProfilePath, 'utf8'))
  if (!fs.existsSync(hvigorConfigPath)) {
    throw new Error('Missing hvigor/hvigor-config.json5 required by standalone Command Line Tools hvigorw')
  }
  const hvigorConfig = JSON.parse(fs.readFileSync(hvigorConfigPath, 'utf8'))
  if (!hvigorConfig.modelVersion || typeof hvigorConfig.dependencies !== 'object') {
    throw new Error('Invalid hvigor/hvigor-config.json5: modelVersion and dependencies are mandatory')
  }

  if (config.app.bundleName !== 'com.otrong.carcontrol.huawei') {
    throw new Error(`bundleName mismatch: ${config.app.bundleName}`)
  }
  if (config.app.bundleName.length > 30) {
    throw new Error(`bundleName exceeds 30-char Lite Wearable limit: ${config.app.bundleName.length}`)
  }
  if (config.app.apiVersion.compatible !== 10 || config.app.apiVersion.target !== 12) {
    throw new Error(
      `Invalid apiVersion compatible=${config.app.apiVersion.compatible} target=${config.app.apiVersion.target}: expected 10/12 to avoid GT Error 40`
    )
  }
  if (JSON.stringify(config.module.deviceType) !== '["liteWearable"]') {
    throw new Error(`deviceType must be strictly ["liteWearable"], got ${JSON.stringify(config.module.deviceType)}`)
  }
  const ability = (config.module.abilities || [])[0] || {}
  const jsComp = (config.module.js || [])[0] || {}
  if (ability.name !== '.MainAbility' || ability.srcPath !== 'MainAbility' || ability.srcLanguage !== 'js' || jsComp.name !== '.MainAbility') {
    throw new Error('Lite Wearable FA entry must use .MainAbility with srcPath="MainAbility" and srcLanguage="js"')
  }
  if ('visible' in ability || 'window' in jsComp) {
    throw new Error('Lite Wearable FA config.json must not include Rich-Wearable ability.visible or js.window')
  }
  if (entryProfile.apiType !== 'faMode') {
    throw new Error(`entry apiType must be faMode, got ${entryProfile.apiType}`)
  }
  const prod = buildProfile.app.products[0]
  if (prod.compatibleSdkVersion !== '4.0.0(10)' || prod.targetSdkVersion !== '5.0.0(12)') {
    throw new Error(
      `product SDK pair must be 4.0.0(10) -> 5.0.0(12), got ${prod.compatibleSdkVersion} -> ${prod.targetSdkVersion}`
    )
  }

  for (const page of jsComp.pages) {
    const pageBase = path.join(targetProjectDir, 'entry/src/main/js/MainAbility', page)
    let pageBytes = 0
    for (const ext of ['.hml', '.css', '.js']) {
      const f = pageBase + ext
      if (!fs.existsSync(f)) throw new Error(`Missing page file: ${f}`)
      pageBytes += fs.statSync(f).size
    }
    if (pageBytes >= GT_FIRMWARE_INPUTJS_LIMIT_BYTES) {
      throw new Error(`Page ${page} exceeds 32 KB Lite Wearable INPUTJS_BUFFER_SIZE ceiling (${pageBytes} B)`)
    }
  }
  console.log('[huawei-watch-lite] Verified pure FA Lite Wearable API 12 (5.0.0(12)) config & <32 KB INPUTJS_BUFFER_SIZE page budgets.')
  return {
    versionName: String(config.app.version.name),
    versionCode: Number(config.app.version.code)
  }
}

export function resolveCommandLineToolRoots(env = process.env) {
  const roots = []
  if (env.COMMANDLINE_TOOL_DIR) {
    roots.push(path.join(env.COMMANDLINE_TOOL_DIR, 'command-line-tools'))
    roots.push(env.COMMANDLINE_TOOL_DIR)
  }
  if (env.HUAWEI_CMDLINE_TOOLS_DIR) {
    roots.push(path.join(env.HUAWEI_CMDLINE_TOOLS_DIR, 'command-line-tools'))
    roots.push(env.HUAWEI_CMDLINE_TOOLS_DIR)
  }
  return roots
}

export function resolveHvigorBinary(targetProjectDir = projectDir, env = process.env, platform = process.platform) {
  if (env.HVIGORW_BIN && env.HVIGORW_BIN.trim()) {
    return env.HVIGORW_BIN.trim()
  }
  const exeName = platform === 'win32' ? 'hvigorw.bat' : 'hvigorw'
  const localWrapper = path.join(targetProjectDir, exeName)
  if (fs.existsSync(localWrapper)) {
    return localWrapper
  }
  for (const root of resolveCommandLineToolRoots(env)) {
    const candidate = path.join(root, 'bin', exeName)
    if (fs.existsSync(candidate)) {
      return candidate
    }
  }
  return 'hvigorw'
}

export function resolveOhpmBinary(env = process.env, platform = process.platform) {
  if (env.OHPM_BIN && env.OHPM_BIN.trim()) {
    return env.OHPM_BIN.trim()
  }
  const exeName = platform === 'win32' ? 'ohpm.bat' : 'ohpm'
  for (const root of resolveCommandLineToolRoots(env)) {
    const candidate = path.join(root, 'bin', exeName)
    if (fs.existsSync(candidate)) {
      return candidate
    }
  }
  return 'ohpm'
}

export function resolveHapSignToolJar(env = process.env) {
  if (env.HAP_SIGN_TOOL_JAR && env.HAP_SIGN_TOOL_JAR.trim()) {
    const explicit = env.HAP_SIGN_TOOL_JAR.trim()
    if (!fs.existsSync(explicit)) {
      throw new Error(`HAP_SIGN_TOOL_JAR does not exist: ${explicit}`)
    }
    return explicit
  }
  const candidates = []
  if (env.DEVECO_SDK_HOME) {
    candidates.push(path.join(env.DEVECO_SDK_HOME, 'default/openharmony/toolchains/lib/hap-sign-tool.jar'))
    candidates.push(path.join(env.DEVECO_SDK_HOME, 'openharmony/toolchains/lib/hap-sign-tool.jar'))
  }
  for (const root of resolveCommandLineToolRoots(env)) {
    candidates.push(path.join(root, 'sdk/default/openharmony/toolchains/lib/hap-sign-tool.jar'))
  }
  for (const c of candidates) {
    if (fs.existsSync(c)) return c
  }
  throw new Error(
    'Unable to locate hap-sign-tool.jar. Set HAP_SIGN_TOOL_JAR, DEVECO_SDK_HOME, or COMMANDLINE_TOOL_DIR.'
  )
}

function findSingleFileByExt(dirPath, extensions, explicitFileName, label) {
  if (explicitFileName && explicitFileName.trim()) {
    const full = path.isAbsolute(explicitFileName.trim())
      ? explicitFileName.trim()
      : path.join(dirPath, explicitFileName.trim())
    if (!fs.existsSync(full) || !fs.statSync(full).isFile()) {
      throw new Error(`Missing ${label} file in signing directory: ${path.basename(full)}`)
    }
    return full
  }
  const entries = fs.readdirSync(dirPath).filter((name) => {
    const lower = name.toLowerCase()
    return extensions.some((ext) => lower.endsWith(ext)) && fs.statSync(path.join(dirPath, name)).isFile()
  })
  if (entries.length === 0) {
    throw new Error(`No ${label} (${extensions.join('/')}) found in signing directory.`)
  }
  if (entries.length > 1) {
    throw new Error(
      `Multiple ${label} files found in signing directory (${entries.length} matches); specify exact filename via env.`
    )
  }
  return path.join(dirPath, entries[0])
}

export function resolveSigningMaterials(signingDir, env = process.env) {
  if (!signingDir || !fs.existsSync(signingDir) || !fs.statSync(signingDir).isDirectory()) {
    throw new Error(
      'Signing directory not found. Provide --signing-dir / HUAWEI_WATCH_SIGNING_DIR or pass --skip-sign.'
    )
  }
  const keystoreFile = findSingleFileByExt(
    signingDir,
    ['.p12', '.jks'],
    env.HUAWEI_WATCH_KEYSTORE_FILE,
    'keystore'
  )
  const appCertFile = findSingleFileByExt(
    signingDir,
    ['.cer', '.pem'],
    env.HUAWEI_WATCH_CERT_FILE,
    'app certificate'
  )
  const profileFile = findSingleFileByExt(
    signingDir,
    ['.p7b'],
    env.HUAWEI_WATCH_PROFILE_FILE,
    'provisioning profile'
  )

  const missingSecrets = []
  const keystorePwd = (env.HUAWEI_WATCH_KEYSTORE_PASSWORD || '').trim()
  const keyAlias = (env.HUAWEI_WATCH_KEY_ALIAS || '').trim()
  const keyPwd = (env.HUAWEI_WATCH_KEY_PASSWORD || '').trim()

  if (!keystorePwd) missingSecrets.push('HUAWEI_WATCH_KEYSTORE_PASSWORD')
  if (!keyAlias) missingSecrets.push('HUAWEI_WATCH_KEY_ALIAS')
  if (!keyPwd) missingSecrets.push('HUAWEI_WATCH_KEY_PASSWORD')

  if (missingSecrets.length > 0) {
    throw new Error(`Missing required signing environment variables: ${missingSecrets.join(', ')}`)
  }

  return {
    keystoreFile,
    appCertFile,
    profileFile,
    keystorePwd,
    keyAlias,
    keyPwd
  }
}

export function findUnsignedHapOutput(targetProjectDir = projectDir) {
  const outDir = path.join(targetProjectDir, 'entry/build/default/outputs/default')
  if (!fs.existsSync(outDir)) {
    throw new Error(`Hvigor output directory not found: ${outDir}`)
  }
  const preferred = path.join(outDir, 'entry-default-unsigned.hap')
  if (fs.existsSync(preferred)) return preferred
  const haps = fs.readdirSync(outDir).filter((f) => f.endsWith('.hap'))
  const unsigned = haps.find((f) => f.includes('unsigned')) || haps[0]
  if (!unsigned) {
    throw new Error(`No .hap produced in ${outDir}`)
  }
  return path.join(outDir, unsigned)
}

function computeSha256Hex(filePath) {
  const hash = crypto.createHash('sha256')
  hash.update(fs.readFileSync(filePath))
  return hash.digest('hex')
}

export function runHapSignTool({
  javaBin = process.env.JAVA_BIN || 'java',
  hapSignToolJar,
  unsignedHapPath,
  signedHapPath,
  signAlg = 'SHA256withECDSA',
  materials,
  signCode = (process.env.HUAWEI_WATCH_SIGN_CODE || '').trim()
}) {
  const secretsToScrub = [materials.keystorePwd, materials.keyPwd, materials.keyAlias]

  const signArgs = [
    '-jar',
    hapSignToolJar,
    'sign-app',
    '-mode',
    'localSign',
    '-compatibleVersion',
    '10',
    '-keyAlias',
    materials.keyAlias,
    '-signAlg',
    signAlg,
    '-appCertFile',
    materials.appCertFile,
    '-profileFile',
    materials.profileFile,
    '-inFile',
    unsignedHapPath,
    '-keystoreFile',
    materials.keystoreFile,
    '-outFile',
    signedHapPath,
    '-keyPwd',
    materials.keyPwd,
    '-keystorePwd',
    materials.keystorePwd
  ]
  if (signCode === '0' || signCode === '1') {
    signArgs.push('-signCode', signCode)
  }

  console.log(`[huawei-watch-lite] Signing HAP with hap-sign-tool (mode=localSign, signAlg=${signAlg})...`)
  const useWinShell = process.platform === 'win32' && /\.(cmd|bat)$/i.test(javaBin)
  const signRes = spawnSync(javaBin, signArgs, {
    shell: useWinShell,
    stdio: ['ignore', 'pipe', 'pipe'],
    encoding: 'utf8'
  })

  if (signRes.status !== 0 || !fs.existsSync(signedHapPath) || fs.statSync(signedHapPath).size === 0) {
    const safeOut = scrubSecrets(`${signRes.stdout || ''}\n${signRes.stderr || ''}`, secretsToScrub).trim()
    throw new Error(`hap-sign-tool sign-app failed (exit=${signRes.status}): ${safeOut}`)
  }

  // Cryptographically verify the signed HAP without ever logging profile/certificate contents (protects UDIDs).
  const verifyTmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-verify-'))
  try {
    const outCertChain = path.join(verifyTmpDir, 'verify-certchain.cer')
    const outProfile = path.join(verifyTmpDir, 'verify-profile.json')
    const verifyRes = spawnSync(
      javaBin,
      [
        '-jar',
        hapSignToolJar,
        'verify-app',
        '-inFile',
        signedHapPath,
        '-outCertChain',
        outCertChain,
        '-outProfile',
        outProfile
      ],
      { shell: useWinShell, stdio: ['ignore', 'pipe', 'pipe'], encoding: 'utf8' }
    )
    if (verifyRes.status !== 0) {
      const safeVerifyErr = scrubSecrets(`${verifyRes.stdout || ''}\n${verifyRes.stderr || ''}`, secretsToScrub).trim()
      throw new Error(`hap-sign-tool verify-app failed (exit=${verifyRes.status}): ${safeVerifyErr}`)
    }
  } finally {
    fs.rmSync(verifyTmpDir, { recursive: true, force: true })
  }
}

export function executePipeline(argv = process.argv.slice(2), env = process.env, buildDir = projectDir) {
  const opts = parseCliOptions(argv, env)
  const meta = verifyProjectRedlines(projectDir)

  const testFiles = [
    'test/runtime-guards.test.mjs',
    'test/frames.test.mjs',
    'test/p2p-transport.test.mjs',
    'test/garage-controller.test.mjs',
    'test/protocol-contract.test.mjs',
    'test/gt-view-model.test.mjs',
    'test/build-pipeline.test.mjs'
  ].filter((rel) => fs.existsSync(path.join(projectDir, rel)))

  if (env.HUAWEI_WATCH_SKIP_UNIT_TESTS !== '1') {
    const testRun = spawnSync(process.execPath, ['--test', ...testFiles], {
      cwd: projectDir,
      stdio: 'inherit'
    })
    if (testRun.status !== 0) {
      process.exit(testRun.status || 1)
    }
  }

  if (opts.validateOnly) {
    console.log('[huawei-watch-lite] Validation & unit test suite passed.')
    return
  }

  const hvigorCmd = resolveHvigorBinary(buildDir, env)
  const checkHvigor = spawnSync(hvigorCmd, ['-v'], {
    cwd: buildDir,
    env,
    shell: process.platform === 'win32',
    stdio: 'pipe'
  })

  if (checkHvigor.status !== 0) {
    console.error(
      '[huawei-watch-lite] DevEco Studio / Command Line Tools hvigorw not found.\n' +
        'Install HarmonyOS Command Line Tools (HarmonyOS SDK) or set COMMANDLINE_TOOL_DIR / HVIGORW_BIN.'
    )
    process.exit(2)
  }

  // Install ohpm dependencies when ohpm is present in Command Line Tools
  const ohpmCmd = resolveOhpmBinary(env)
  const checkOhpm = spawnSync(ohpmCmd, ['-v'], {
    cwd: buildDir,
    env,
    shell: process.platform === 'win32',
    stdio: 'pipe'
  })
  if (checkOhpm.status === 0) {
    console.log('[huawei-watch-lite] Running ohpm install --all...')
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
    '--mode',
    'module',
    '-p',
    'product=default',
    '-p',
    `buildMode=${opts.mode}`,
    '-p',
    `debuggable=${debuggable}`,
    '--no-daemon'
  ]

  console.log(`[huawei-watch-lite] Running ${hvigorCmd} ${hvigorArgs.join(' ')}`)
  const buildRes = spawnSync(hvigorCmd, hvigorArgs, {
    cwd: buildDir,
    env,
    shell: process.platform === 'win32',
    stdio: 'inherit'
  })
  if (buildRes.status !== 0) {
    process.exit(buildRes.status || 1)
  }

  const rawUnsignedHap = findUnsignedHapOutput(buildDir)
  fs.mkdirSync(opts.outputDir, { recursive: true })

  const modeSuffix = opts.mode === 'debug' ? '-debug' : ''
  const unsignedArtifactName = `wrist-car-control-huawei-lite-${meta.versionName}${modeSuffix}-unsigned.hap`
  const unsignedArtifactPath = path.join(opts.outputDir, unsignedArtifactName)
  fs.copyFileSync(rawUnsignedHap, unsignedArtifactPath)

  const checksumLines = []

  if (opts.skipSign) {
    const sha = computeSha256Hex(unsignedArtifactPath)
    checksumLines.push(`${sha}  ${unsignedArtifactName}`)
    fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
    console.log(`[huawei-watch-lite] Unsigned HAP staged (--skip-sign): ${unsignedArtifactPath}`)
    return
  }

  const hapSignToolJar = resolveHapSignToolJar(env)
  const materials = resolveSigningMaterials(opts.signingDir, env)
  const signedArtifactName = `wrist-car-control-huawei-lite-${meta.versionName}${modeSuffix}.hap`
  const signedArtifactPath = path.join(opts.outputDir, signedArtifactName)

  runHapSignTool({
    javaBin: env.JAVA_BIN || 'java',
    hapSignToolJar,
    unsignedHapPath: rawUnsignedHap,
    signedHapPath: signedArtifactPath,
    signAlg: opts.signAlg,
    materials
  })

  // Keep only the signed deliverable + SHA256SUMS.txt when signing succeeds so users never sideload an unsigned HAP by mistake.
  fs.rmSync(unsignedArtifactPath, { force: true })
  const signedSha = computeSha256Hex(signedArtifactPath)
  checksumLines.push(`${signedSha}  ${signedArtifactName}`)
  fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
  console.log(`[huawei-watch-lite] Signed & verified HAP ready: ${signedArtifactPath} (SHA-256: ${signedSha})`)
}

const isDirectEntry =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url))

if (isDirectEntry) {
  try {
    executePipeline()
  } catch (err) {
    console.error(`[huawei-watch-lite] Error: ${err instanceof Error ? err.message : String(err)}`)
    process.exit(1)
  }
}
