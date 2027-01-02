#!/usr/bin/env node
// Cross-platform preflight check, Hvigor HAP compilation, and hap-sign-tool localSign driver
// for `huawei/watch-lite` (HarmonyOS Lite Wearable `.hap`, API 12 `5.0.0(12)` / compatible `4.0.0(10)` pure `faMode`).
//
// GT test batches use up to 10 watches per debug profile with the same certificate.
// This is a project policy for investigating installation error 31.
//
// Usage:
//   node scripts/build-huawei-watch.mjs --validate-only
//   node scripts/build-huawei-watch.mjs [--mode release|debug] [--signing-dir <dir>] [--profile-files <g1.p7b,g2.p7b>] [--unsigned-hap <file>] [--output-dir <dir>] [--skip-sign]

import crypto from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import { inflateRawSync } from 'node:zlib'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { GT_FIRMWARE_INPUTJS_LIMIT_BYTES } from './lib/split-huawei-gt.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch-lite')

const ALLOWED_MODES = new Set(['debug', 'release'])
const ALLOWED_SIGN_ALGS = new Set(['SHA256withECDSA', 'SHA384withECDSA'])
export const WATCH_BUNDLE_NAME = 'com.otrong.carcontrol.huawei'
export const GT_TEST_MAX_PROFILE_UDIDS = 10

export function parseCliOptions(argv, env = process.env, platform = process.platform) {
  const validateOnly = argv.includes('--validate-only')
  const skipSign = argv.includes('--skip-sign')

  function readArgValue(flag, fallback) {
    const idx = argv.indexOf(flag)
    if (idx !== -1) {
      if (!argv[idx + 1]?.trim() || argv[idx + 1].startsWith('--')) throw new Error(`Missing value for ${flag}.`)
      return argv[idx + 1]
    }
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
  const profileFiles = readArgValue('--profile-files', env.HUAWEI_WATCH_PROFILE_FILES || '').trim()
  const unsignedHapRaw = readArgValue('--unsigned-hap', env.HUAWEI_WATCH_UNSIGNED_HAP || '').trim()
  const unsignedHap = unsignedHapRaw ? path.resolve(repoRoot, unsignedHapRaw) : ''
  const outputDir = readArgValue(
    '--output-dir',
    env.HUAWEI_WATCH_OUTPUT_DIR || path.join(repoRoot, 'artifacts', 'huawei')
  )
  const signAlg = (env.HUAWEI_WATCH_SIGN_ALG || 'SHA256withECDSA').trim()
  if (!ALLOWED_SIGN_ALGS.has(signAlg)) {
    throw new Error(`Unsupported HUAWEI_WATCH_SIGN_ALG "${signAlg}": expected SHA256withECDSA or SHA384withECDSA.`)
  }

  const maxUdidsRaw = String(
    readArgValue('--max-profile-udids', env.HUAWEI_WATCH_MAX_PROFILE_UDIDS || String(GT_TEST_MAX_PROFILE_UDIDS))
  ).trim()
  const maxProfileUdids = Number.parseInt(maxUdidsRaw, 10)
  if (!/^\d+$/.test(maxUdidsRaw) || maxProfileUdids < 1 || maxProfileUdids > GT_TEST_MAX_PROFILE_UDIDS) {
    throw new Error(
      `Invalid max profile UDID limit "${maxUdidsRaw}": expected integer 1..${GT_TEST_MAX_PROFILE_UDIDS} for GT test groups.`
    )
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

  if (config.app.bundleName !== WATCH_BUNDLE_NAME) {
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

export function resolveAppPackingToolJar(hapSignToolJar, env = process.env) {
  if (env.APP_PACKING_TOOL_JAR && env.APP_PACKING_TOOL_JAR.trim()) {
    const explicit = env.APP_PACKING_TOOL_JAR.trim()
    if (!fs.existsSync(explicit)) {
      throw new Error(`APP_PACKING_TOOL_JAR does not exist: ${explicit}`)
    }
    return explicit
  }
  const candidates = []
  if (hapSignToolJar) {
    candidates.push(path.join(path.dirname(hapSignToolJar), 'app_packing_tool.jar'))
  }
  if (env.DEVECO_SDK_HOME) {
    candidates.push(path.join(env.DEVECO_SDK_HOME, 'default/openharmony/toolchains/lib/app_packing_tool.jar'))
    candidates.push(path.join(env.DEVECO_SDK_HOME, 'openharmony/toolchains/lib/app_packing_tool.jar'))
  }
  for (const root of resolveCommandLineToolRoots(env)) {
    candidates.push(path.join(root, 'sdk/default/openharmony/toolchains/lib/app_packing_tool.jar'))
  }
  for (const c of candidates) {
    if (fs.existsSync(c)) return c
  }
  return null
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

function findProfileFiles(dirPath, explicitList, explicitSingle) {
  if (explicitList && explicitList.trim()) {
    const parts = explicitList
      .split(/[,;\r\n]+/)
      .map((s) => s.trim())
      .filter(Boolean)
    if (parts.length === 0) {
      throw new Error('No provisioning profile (.p7b) specified in --profile-files / HUAWEI_WATCH_PROFILE_FILES.')
    }
    const resolved = parts.map((item) => {
      const full = path.isAbsolute(item) ? item : path.join(dirPath, item)
      if (!fs.existsSync(full) || !fs.statSync(full).isFile()) {
        throw new Error(`Missing provisioning profile file: ${path.basename(full)}`)
      }
      return path.resolve(full)
    })
    if (new Set(resolved).size !== resolved.length) {
      throw new Error('Duplicate provisioning profile file paths specified in --profile-files.')
    }
    return resolved
  }
  if (explicitSingle && explicitSingle.trim()) {
    return [findSingleFileByExt(dirPath, ['.p7b'], explicitSingle, 'provisioning profile')]
  }
  const entries = fs
    .readdirSync(dirPath)
    .filter((name) => name.toLowerCase().endsWith('.p7b') && fs.statSync(path.join(dirPath, name)).isFile())
    .sort((a, b) => a.localeCompare(b, 'en', { numeric: true }))
  if (entries.length === 0) {
    throw new Error('No provisioning profile (.p7b) found in signing directory.')
  }
  return entries.map((name) => path.join(dirPath, name))
}

function extractPemCertDerList(certPemBuffer) {
  const pemText = certPemBuffer.toString('utf8')
  const matches = [...pemText.matchAll(/-----BEGIN CERTIFICATE-----([\s\S]*?)-----END CERTIFICATE-----/g)]
  return matches.map((m) => Buffer.from(m[1].replace(/\s+/g, ''), 'base64'))
}

function normalizeProfileLeafDer(devCertText) {
  const trimmed = String(devCertText || '').trim()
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

function parseProvisioningProfilePayload(rawBuffer, label) {
  if (!rawBuffer || rawBuffer.length === 0) {
    throw new Error(`Empty provisioning profile: ${label}`)
  }
  // JSON fixtures are also used by the offline validation tests. Never echo a parse exception.
  const parse = (data) => {
    try {
      return JSON.parse(data.toString('utf8'))
    } catch {
      throw new Error('Invalid provisioning profile JSON.')
    }
  }
  if (rawBuffer.toString('utf8').trimStart().startsWith('{')) return parse(rawBuffer)
  if (rawBuffer[0] !== 0x30) throw new Error('Expected a CMS provisioning profile.')
  const cms = spawnSync('openssl', ['cms', '-verify', '-binary', '-inform', 'DER', '-noverify'], {
    input: rawBuffer,
    stdio: ['pipe', 'pipe', 'pipe']
  })
  if (cms.error && cms.error.code === 'ENOENT') {
    throw new Error('OpenSSL is required to check the provisioning profile.')
  }
  if (cms.status !== 0 || !cms.stdout || cms.stdout.length === 0) {
    throw new Error(`Failed to parse PKCS#7 provisioning profile ${label} via openssl cms.`)
  }
  return parse(cms.stdout)
}

export function validateProvisioningProfiles(
  profileFiles,
  { appCertFile, maxUdids = GT_TEST_MAX_PROFILE_UDIDS } = {}
) {
  const certChainDers =
    appCertFile && fs.existsSync(appCertFile) ? extractPemCertDerList(fs.readFileSync(appCertFile)) : []
  if (!Number.isInteger(maxUdids) || maxUdids < 1 || maxUdids > GT_TEST_MAX_PROFILE_UDIDS) {
    throw new Error('Invalid GT test group size.')
  }
  if (profileFiles.length < 1 || profileFiles.length > 10) throw new Error('Expected 1..10 GT profiles.')
  if (appCertFile && !certChainDers.length) throw new Error('Invalid watch certificate chain.')
  let sharedLeafSha256 = null
  const seenDeviceDigests = new Set()

  for (const [index, profilePath] of profileFiles.entries()) {
    const label = `#${index + 1}`
    const payload = parseProvisioningProfilePayload(fs.readFileSync(profilePath), label)
    if (payload?.type !== 'debug') throw new Error('Debug provisioning required for GT testing.')
    const now = Date.now() / 1000
    const validity = payload.validity
    if (!(validity?.['not-before'] <= now && now <= validity?.['not-after'])) {
      throw new Error('Profile expired or not yet valid.')
    }

    const bundleInfo = payload['bundle-info'] || {}
    if (bundleInfo['bundle-name'] !== WATCH_BUNDLE_NAME) {
      throw new Error(
        `Provisioning profile ${label} bundle-name does not match "${WATCH_BUNDLE_NAME}".`
      )
    }

    const debugInfo = payload['debug-info'] || {}
    if (String(debugInfo['device-id-type'] || '').toLowerCase() !== 'udid') {
      throw new Error(`Provisioning profile ${label} must use device-id-type "udid".`)
    }
    const rawIds = Array.isArray(debugInfo['device-ids']) ? debugInfo['device-ids'] : []
    const normalizedIds = rawIds.map((id) => (typeof id === 'string' ? id.trim().toLowerCase() : '')).filter(Boolean)
    if (normalizedIds.length === 0 || normalizedIds.length !== rawIds.length) {
      throw new Error(`Provisioning profile ${label} contains empty or missing watch UDID entries.`)
    }
    const uniqueInProfile = new Set(normalizedIds)
    if (uniqueInProfile.size !== normalizedIds.length) {
      throw new Error(`Provisioning profile ${label} contains duplicate watch UDID entries.`)
    }
    if (normalizedIds.length > maxUdids) {
      throw new Error(
        `Provisioning profile ${label} contains ${normalizedIds.length} UDIDs, exceeding the <= ${maxUdids} GT test group limit. Split UDIDs across multiple .p7b profiles (<= ${maxUdids} UDIDs each) bound to the same debug certificate.`
      )
    }
    // Hash normalized IDs before cross-group dedup check so raw UDIDs are never retained or printed.
    for (const normId of normalizedIds) {
      const idDigest = crypto.createHash('sha256').update(normId).digest('hex')
      if (seenDeviceDigests.has(idDigest)) {
        throw new Error(
          `Duplicate watch UDID detected across grouped provisioning profiles (check ${label} so each watch appears in only one group).`
        )
      }
      seenDeviceDigests.add(idDigest)
    }

    const leafDer = normalizeProfileLeafDer(bundleInfo['development-certificate'])
    if (!leafDer || leafDer.length === 0) {
      throw new Error(`Provisioning profile ${label} is missing a valid development-certificate.`)
    }
    if (certChainDers.length > 0 && !certChainDers.some((c) => c.equals(leafDer))) {
      throw new Error(`Provisioning profile ${label} development-certificate does not match ${path.basename(appCertFile)}.`)
    }
    const leafSha = crypto.createHash('sha256').update(leafDer).digest('hex')
    if (sharedLeafSha256 && sharedLeafSha256 !== leafSha) {
      throw new Error(
        `Grouped provisioning profile ${label} uses a different development-certificate; bind all split .p7b profiles to the same debug .cer so watch certificate SHA-256 fingerprint stays identical.`
      )
    }
    sharedLeafSha256 = leafSha
  }
  return sharedLeafSha256
}

export function deriveProfileGroupSuffixes(profileFiles) {
  if (profileFiles.length <= 1) return ['']
  const candidateTags = profileFiles.map((file, idx) => {
    const stem = path.basename(file, path.extname(file))
    const match = stem.match(/(?:^|[-_.])(g\d+|group\d+)$/i)
    return match ? `-${match[1].toLowerCase().replace(/^group/, 'g')}` : `-g${idx + 1}`
  })
  if (new Set(candidateTags).size === candidateTags.length) {
    return candidateTags
  }
  return profileFiles.map((_, idx) => `-g${idx + 1}`)
}

export function resolveSigningMaterials(signingDir, env = process.env, options = {}) {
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
  const profileFiles = findProfileFiles(
    signingDir,
    options.profileFiles || env.HUAWEI_WATCH_PROFILE_FILES,
    env.HUAWEI_WATCH_PROFILE_FILE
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

  const maxUdids = options.maxProfileUdids ?? GT_TEST_MAX_PROFILE_UDIDS
  const leafSha256 = validateProvisioningProfiles(profileFiles, { appCertFile, maxUdids })

  return {
    keystoreFile,
    appCertFile,
    leafSha256,
    profileFile: profileFiles[0],
    profileFiles,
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
  const unsigned = haps.find((f) => f.endsWith('-unsigned.hap'))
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

// Minimal Store/Deflate single-entry ZIP extractor for `entry-default-unsigned.bin` / `entry-default-signed.bin`
// so 3-step Lite Wearable nested BIN+HAP signing works cross-platform in pure Node without external unzip binaries.
function tryExtractSingleZipEntry(zipPath, expectedEntryName) {
  const buf = fs.readFileSync(zipPath)
  if (buf.length < 30 || buf.readUInt32LE(0) !== 0x04034b50) return null
  // Locate End of Central Directory (0x06054b50)
  let eocdOffset = -1
  const minSearch = Math.max(0, buf.length - 65557)
  for (let i = buf.length - 22; i >= minSearch; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      eocdOffset = i
      break
    }
  }
  if (eocdOffset === -1) return null
  const totalEntries = buf.readUInt16LE(eocdOffset + 10)
  const cdOffset = buf.readUInt32LE(eocdOffset + 16)
  if (totalEntries !== 1 || cdOffset >= buf.length) return null

  const ptr = cdOffset
  if (ptr + 46 > eocdOffset || buf.readUInt32LE(ptr) !== 0x02014b50) return null
  const method = buf.readUInt16LE(ptr + 10)
  const compSize = buf.readUInt32LE(ptr + 20)
  const size = buf.readUInt32LE(ptr + 24)
  const nameLen = buf.readUInt16LE(ptr + 28)
  if (buf.readUInt32LE(ptr + 42) !== 0 || method !== buf.readUInt16LE(8)) return null
  if (buf.subarray(ptr + 46, ptr + 46 + nameLen).toString('utf8') !== expectedEntryName) return null
  if (buf.subarray(30, 30 + buf.readUInt16LE(26)).toString('utf8') !== expectedEntryName) return null
  const start = 30 + buf.readUInt16LE(26) + buf.readUInt16LE(28)
  if (!size || size > 2_000_000 || start + compSize > cdOffset) return null
  const data = buf.subarray(start, start + compSize)
  const raw = method === 8 ? inflateRawSync(data, { maxOutputLength: size }) : method === 0 ? data : null
  return raw?.length === size ? raw : null
}

export function runHapSignTool({
  javaBin = process.env.JAVA_BIN || 'java',
  hapSignToolJar,
  appPackingToolJar = null,
  unsignedHapPath,
  signedHapPath,
  signAlg = 'SHA256withECDSA',
  materials,
  profileFile = materials.profileFile,
  signCode = (process.env.HUAWEI_WATCH_SIGN_CODE || '').trim()
}) {
  const useWinShell = process.platform === 'win32' && /\.(cmd|bat)$/i.test(javaBin)
  const resolvedPackerJar = appPackingToolJar || resolveAppPackingToolJar(hapSignToolJar)
  if (!resolvedPackerJar) throw new Error('Lite signing requires app_packing_tool.jar.')
  const innerUnsignedBin = tryExtractSingleZipEntry(unsignedHapPath, 'entry-default-unsigned.bin')
  if (!innerUnsignedBin) throw new Error('Expected exactly one unsigned Lite BIN in the HAP.')

  const workTmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-hw-sign-'))
  try {
    // Follow Hvigor LegacySignLiteBin -> LegacyPackageHap -> SignHap.
    const rawBinPath = path.join(workTmpDir, 'entry-default-unsigned.bin')
    const signedBinPath = path.join(workTmpDir, 'entry-default-signed.bin')
    const repackedHapPath = path.join(workTmpDir, 'entry-default-repacked.hap')
    fs.writeFileSync(rawBinPath, innerUnsignedBin)

    // Capture all SDK output privately. Tool diagnostics may contain device identifiers.
    const runSdk = (args, label) => {
      const result = spawnSync(javaBin, args, {
        shell: useWinShell,
        stdio: ['ignore', 'pipe', 'pipe']
      })
      if (result.status !== 0) throw new Error(`${label} failed (exit=${result.status}).`)
    }
    const sign = (form, input, output) => {
      const options = form === 'bin' ? ['-profileSigned', '1'] : ['-compatibleVersion', '10']
      if (form === 'zip' && (signCode === '0' || signCode === '1')) options.push('-signCode', signCode)
      runSdk([
        '-jar', hapSignToolJar, 'sign-app', '-mode', 'localSign', '-inForm', form, ...options,
        '-keyAlias', materials.keyAlias, '-signAlg', signAlg, '-appCertFile', materials.appCertFile,
        '-profileFile', profileFile, '-inFile', input, '-keystoreFile', materials.keystoreFile,
        '-outFile', output, '-keyPwd', materials.keyPwd, '-keystorePwd', materials.keystorePwd
      ], `hap-sign-tool sign-app (${form})`)
      if (!fs.existsSync(output) || fs.statSync(output).size <= fs.statSync(input).size) {
        throw new Error(`Missing or truncated signed ${form}.`)
      }
    }
    sign('bin', rawBinPath, signedBinPath)
    const expectedSignedBin = fs.readFileSync(signedBinPath)
    const expectedProfile = fs.readFileSync(profileFile)
    if (!expectedSignedBin.subarray(0, innerUnsignedBin.length).equals(innerUnsignedBin) ||
        !expectedSignedBin.subarray(innerUnsignedBin.length).includes(expectedProfile)) {
      throw new Error('Signed Lite BIN data or embedded Profile differs.')
    }

    runSdk([
      '-jar', resolvedPackerJar, '--mode', 'hap', '--bin-path', signedBinPath,
      '--out-path', repackedHapPath, '--force', 'true'
    ], 'app_packing_tool Lite HAP repack')
    const candidate = path.join(workTmpDir, 'entry-default-signed.hap')
    sign('zip', repackedHapPath, candidate)
    const outCertChain = path.join(workTmpDir, 'verify-certchain.cer')
    const outProfile = path.join(workTmpDir, 'verify-profile.p7b')
    runSdk([
      '-jar', hapSignToolJar, 'verify-app', '-inForm', 'zip', '-inFile', candidate,
      '-outCertChain', outCertChain, '-outProfile', outProfile
    ], 'hap-sign-tool verify-app')
    if (!fs.existsSync(outProfile) || !fs.readFileSync(outProfile).equals(expectedProfile)) {
      throw new Error('Verified HAP contains a different provisioning profile.')
    }
    if (!fs.existsSync(outCertChain) || !extractPemCertDerList(fs.readFileSync(outCertChain))
        .some((der) => crypto.createHash('sha256').update(der).digest('hex') === materials.leafSha256)) {
      throw new Error('Verified HAP certificate differs from the profile signer.')
    }
    const embeddedSignedBin = tryExtractSingleZipEntry(candidate, 'entry-default-signed.bin')
    if (!embeddedSignedBin || !embeddedSignedBin.equals(expectedSignedBin)) {
      throw new Error('Final signed Lite HAP does not contain the exact signed inner entry-default-signed.bin.')
    }
    if (fs.statSync(candidate).size > 2_000_000) throw new Error('GT installation test budget exceeded.')
    fs.copyFileSync(candidate, signedHapPath)
  } finally {
    fs.rmSync(workTmpDir, { recursive: true, force: true })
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

  let rawUnsignedHap = ''
  if (opts.unsignedHap) {
    if (!fs.existsSync(opts.unsignedHap) || !fs.statSync(opts.unsignedHap).isFile()) {
      throw new Error(`--unsigned-hap file not found: ${opts.unsignedHap}`)
    }
    rawUnsignedHap = opts.unsignedHap
    console.log(`[huawei-watch-lite] Reusing prebuilt unsigned HAP: ${rawUnsignedHap}`)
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

    rawUnsignedHap = findUnsignedHapOutput(buildDir)
  }

  fs.mkdirSync(opts.outputDir, { recursive: true })

  const modeSuffix = opts.mode === 'debug' ? '-debug' : ''
  const unsignedArtifactName = `wrist-car-control-huawei-lite-${meta.versionName}${modeSuffix}-unsigned.hap`
  const unsignedArtifactPath = path.join(opts.outputDir, unsignedArtifactName)
  const checksumLines = []

  if (opts.skipSign) {
    if (path.resolve(rawUnsignedHap) !== path.resolve(unsignedArtifactPath)) {
      fs.copyFileSync(rawUnsignedHap, unsignedArtifactPath)
    }
    const sha = computeSha256Hex(unsignedArtifactPath)
    checksumLines.push(`${sha}  ${unsignedArtifactName}`)
    fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
    console.log(`[huawei-watch-lite] Unsigned HAP staged (--skip-sign): ${unsignedArtifactPath}`)
    return
  }

  const hapSignToolJar = resolveHapSignToolJar(env)
  const appPackingToolJar = resolveAppPackingToolJar(hapSignToolJar, env)
  const materials = resolveSigningMaterials(opts.signingDir, env, {
    profileFiles: opts.profileFiles,
    maxProfileUdids: opts.maxProfileUdids
  })
  const groupSuffixes = deriveProfileGroupSuffixes(materials.profileFiles)

  for (let i = 0; i < materials.profileFiles.length; i++) {
    const profileFile = materials.profileFiles[i]
    const groupSuffix = groupSuffixes[i]
    const signedArtifactName = `wrist-car-control-huawei-lite-${meta.versionName}${modeSuffix}${groupSuffix}.hap`
    const signedArtifactPath = path.join(opts.outputDir, signedArtifactName)

    runHapSignTool({
      javaBin: env.JAVA_BIN || 'java',
      hapSignToolJar,
      appPackingToolJar,
      unsignedHapPath: rawUnsignedHap,
      signedHapPath: signedArtifactPath,
      signAlg: opts.signAlg,
      materials,
      profileFile
    })

    const signedSha = computeSha256Hex(signedArtifactPath)
    checksumLines.push(`${signedSha}  ${signedArtifactName}`)
    console.log(`[huawei-watch-lite] Signed & verified HAP ready: ${signedArtifactPath} (SHA-256: ${signedSha})`)
  }

  fs.writeFileSync(path.join(opts.outputDir, 'SHA256SUMS.txt'), checksumLines.join('\n') + '\n', 'utf8')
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
