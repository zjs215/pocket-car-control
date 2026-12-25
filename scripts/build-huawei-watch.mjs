#!/usr/bin/env node
// Cross-platform preflight check, signing injection, and Hvigor build driver for `huawei/watch-lite`
// (HarmonyOS Lite Wearable `.hap`, API 18 `5.1.0(18)` `faMode`).
//
// Usage:
//   node scripts/build-huawei-watch.mjs --validate-only
//   node scripts/build-huawei-watch.mjs [--signing-dir D:\zzz\huawei-watch-signing] [--mode debug|release]

import fs from 'node:fs'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '..')
const projectDir = path.join(repoRoot, 'huawei', 'watch-lite')

const args = process.argv.slice(2)
const validateOnly = args.includes('--validate-only')

function readArgValue(flag, fallback) {
  const idx = args.indexOf(flag)
  if (idx !== -1 && idx + 1 < args.length) return args[idx + 1]
  return fallback
}

const buildMode = readArgValue('--mode', 'release')
const defaultWinSigning = 'D:\\zzz\\huawei-watch-signing'
const signingDir = readArgValue(
  '--signing-dir',
  process.env.HUAWEI_WATCH_SIGNING_DIR || (process.platform === 'win32' ? defaultWinSigning : '')
)

function verifyProjectRedlines() {
  const configPath = path.join(projectDir, 'entry/src/main/config.json')
  const buildProfilePath = path.join(projectDir, 'build-profile.json5')
  const entryProfilePath = path.join(projectDir, 'entry/build-profile.json5')

  const config = JSON.parse(fs.readFileSync(configPath, 'utf8'))
  const buildProfile = JSON.parse(fs.readFileSync(buildProfilePath, 'utf8'))
  const entryProfile = JSON.parse(fs.readFileSync(entryProfilePath, 'utf8'))

  if (config.app.bundleName !== 'com.otrong.carcontrol.phone') {
    throw new Error(`bundleName mismatch: ${config.app.bundleName}`)
  }
  if (config.app.bundleName.length > 30) {
    throw new Error(`bundleName exceeds 30-char Lite Wearable limit: ${config.app.bundleName.length}`)
  }
  if (config.app.apiVersion.target >= 20 || config.app.apiVersion.target !== 18) {
    throw new Error(`Invalid target apiVersion ${config.app.apiVersion.target}: must stay 18 to avoid GT6 Error 40`)
  }
  if (JSON.stringify(config.module.deviceType) !== '["liteWearable"]') {
    throw new Error(`deviceType must be strictly ["liteWearable"], got ${JSON.stringify(config.module.deviceType)}`)
  }
  if (entryProfile.apiType !== 'faMode') {
    throw new Error(`entry apiType must be faMode, got ${entryProfile.apiType}`)
  }
  const prod = buildProfile.app.products[0]
  if (prod.targetSdkVersion !== '5.1.0(18)') {
    throw new Error(`product targetSdkVersion must be 5.1.0(18), got ${prod.targetSdkVersion}`)
  }

  for (const page of config.module.js[0].pages) {
    const pageBase = path.join(projectDir, 'entry/src/main/js/default', page)
    let pageBytes = 0
    for (const ext of ['.hml', '.css', '.js']) {
      const f = pageBase + ext
      if (!fs.existsSync(f)) throw new Error(`Missing page file: ${f}`)
      pageBytes += fs.statSync(f).size
    }
    if (pageBytes > 48 * 1024) {
      throw new Error(`Page ${page} exceeds 48 KB Lite Wearable ceiling (${pageBytes} B)`)
    }
  }
  console.log(`[huawei-watch-lite] Verified Lite Wearable API 18 (faMode) config & <=48 KB page budgets.`)
}

verifyProjectRedlines()

const testRun = spawnSync(
  process.execPath,
  [
    '--test',
    'test/runtime-guards.test.mjs',
    'test/frames.test.mjs',
    'test/p2p-transport.test.mjs',
    'test/garage-controller.test.mjs',
    'test/protocol-contract.test.mjs'
  ],
  { cwd: projectDir, stdio: 'inherit' }
)
if (testRun.status !== 0) {
  process.exit(testRun.status || 1)
}

if (validateOnly) {
  console.log('[huawei-watch-lite] Validation & unit test suite passed.')
  process.exit(0)
}

const hvigorCmd = process.env.HVIGORW_BIN
  || (fs.existsSync(path.join(projectDir, process.platform === 'win32' ? 'hvigorw.bat' : 'hvigorw'))
    ? path.join(projectDir, process.platform === 'win32' ? 'hvigorw.bat' : 'hvigorw')
    : 'hvigorw')

const checkHvigor = spawnSync(hvigorCmd, ['--version'], {
  cwd: projectDir,
  shell: process.platform === 'win32',
  stdio: 'pipe'
})

if (checkHvigor.status !== 0) {
  console.error(
    '[huawei-watch-lite] DevEco Studio / hvigorw CLI not found on PATH.\n' +
    'Install DevEco Studio 6.0+ (HarmonyOS SDK 5.1.0(18)) or set HVIGORW_BIN to build the .hap binary.\n' +
    (signingDir ? `Expected signing directory when building signed .hap: ${signingDir}\n` : '')
  )
  process.exit(2)
}

const hvigorArgs = [
  'assembleHap',
  '--mode',
  'module',
  '-p',
  'product=default',
  '-p',
  `buildMode=${buildMode}`,
  '--no-daemon'
]

console.log(`[huawei-watch-lite] Running ${hvigorCmd} ${hvigorArgs.join(' ')}`)
const buildRes = spawnSync(hvigorCmd, hvigorArgs, {
  cwd: projectDir,
  shell: process.platform === 'win32',
  stdio: 'inherit'
})
process.exit(buildRes.status || 0)
