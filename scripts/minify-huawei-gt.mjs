// Invoked synchronously after LegacyCompileLiteJS, before LegacyGenerateLiteCode packs entry-default-unsigned.bin.
import { lowerGtScript, assertGtScript } from './lib/gt-no-regexp.mjs'
import { finishGtViewModel } from './lib/gt-view-model.mjs'
import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import {
  GT_COMPILED_JS_BUDGET_BYTES,
  GT_EXPECTED_COMPILED_BUNDLES,
  GT_FIRMWARE_INPUTJS_LIMIT_BYTES
} from './lib/split-huawei-gt.mjs'

const loader = path.join(process.env.DEVECO_SDK_HOME, 'default/openharmony/js/build-tools/ace-loader')
const loaderReq = createRequire(path.join(loader, 'package.json'))
const { minify } = loaderReq('terser')
const acorn = createRequire(loaderReq.resolve('webpack/package.json'))('acorn')
const img2bin = loaderReq('./lib/lite/lite-image2bin')
const build = path.join(process.env.RUNNER_TEMP, 'gt-stage/entry/build')
const marker = 'loader_out_lite/default/js/MainAbility/'
const files = fs.readdirSync(build, { recursive: true }).filter(f =>
  f.replace(/\\/g, '/').includes(marker) && f.endsWith('.js'))
if (files.length !== GT_EXPECTED_COMPILED_BUNDLES.length) {
  throw new Error(`Expected ${GT_EXPECTED_COMPILED_BUNDLES.length} Lite bundles, found ${files.length}`)
}
for (const rel of files) {
  const file = path.join(build, rel)
  const norm = rel.replace(/\\/g, '/')
  const label = norm.slice(norm.indexOf(marker) + marker.length)
  const code = fs.readFileSync(file, 'utf8')
  const result = await minify(code, { ecma: 5, compress: { passes: 3 }, format: { comments: false } })
  if (!result.code || !result.code.includes('ViewModel')) throw new Error('Invalid Lite bundle: ' + label)
  const lowered = lowerGtScript(result.code, acorn)
  if (lowered !== result.code) {
    result.code = (await minify(lowered, { ecma: 5, compress: false, mangle: false })).code
  }
  result.code = finishGtViewModel(result.code, label)
  assertGtScript(result.code, acorn)
  const outBytes = Buffer.byteLength(result.code)
  if (outBytes > GT_COMPILED_JS_BUDGET_BYTES || outBytes >= GT_FIRMWARE_INPUTJS_LIMIT_BYTES) {
    throw new Error(`Lite bundle ${label} (${outBytes} B) exceeds ${GT_COMPILED_JS_BUDGET_BYTES} B GT6 Error-34 gate`)
  }
  fs.writeFileSync(file, result.code)
  if (fs.existsSync(file + '.map')) fs.unlinkSync(file + '.map')
  console.log('GT script', label, Buffer.byteLength(code), '->', outBytes)
}

// ace-loader's ImageCoverterPlugin hooks webpack `done` via synchronous `tap` without awaiting Jimp promises,
// and skips `<name>.bin` when minPlatformVersion > 6. Deterministically finish UI `.bin` bitmaps and emit
// both `<icon>.bin` and `<icon>.png.bin` for `icon` (114x114) and `icon_small` (41x41) in intermediates/lite_res/default.
process.env.PLATFORM_VERSION_VERSION = '10'
const uiImages = fs.readdirSync(build, { recursive: true }).filter(f =>
  f.replace(/\\/g, '/').includes(marker) &&
  /\.(png|jpg|jpeg|bmp)$/i.test(f))
for (const rel of uiImages) {
  const imgPath = path.join(build, rel)
  const binPath = imgPath + '.bin'
  if (!fs.existsSync(binPath) || fs.statSync(binPath).size <= 8) {
    await img2bin(imgPath)
  }
}

process.env.PLATFORM_VERSION_VERSION = '6'
const iconImages = fs.readdirSync(build, { recursive: true }).filter(f =>
  f.replace(/\\/g, '/').includes('intermediates/lite_res/default/') &&
  /\.(png|jpg|jpeg|bmp)$/i.test(f))
if (iconImages.length < 2) {
  throw new Error('Expected icon.png and icon_small.png in intermediates/lite_res/default, found ' + iconImages.length)
}
for (const rel of iconImages) {
  const imgPath = path.join(build, rel)
  await img2bin(imgPath)
  console.log('GT native icon converted:', path.basename(imgPath))
}

// Normalize HarmonyOS 7 CLI compileSdkVersion (e.g. '26.0.1.130') in restool-processed config.json
// to '5.0.0.71' before LegacyGenerateLiteCode copies it into lite_source and packs the Lite BIN,
// preventing HarmonyOS 5/6 watch GtBundleParser from rejecting API-26 toolchain metadata with Error 40.
const resConfigs = fs.readdirSync(build, { recursive: true }).filter(f =>
  f.replace(/\\/g, '/').endsWith('intermediates/res/default/config.json'))
if (resConfigs.length !== 1) {
  throw new Error('Expected one restool config.json, found ' + resConfigs.length)
}
const resConfigPath = path.join(build, resConfigs[0])
const cfg = JSON.parse(fs.readFileSync(resConfigPath, 'utf8'))
const api = (cfg.app && cfg.app.apiVersion) || {}
if (typeof api.compileSdkVersion === 'string' && !api.compileSdkVersion.startsWith('5.')) {
  console.log('Normalizing Lite compileSdkVersion', api.compileSdkVersion, '-> 5.0.0.71')
  api.compileSdkVersion = '5.0.0.71'
}
const ability = ((cfg.module && cfg.module.abilities) || [])[0] || {}
if (!(ability.iconId > 0) || !(ability.labelId > 0)) {
  throw new Error('restool did not inject positive iconId/labelId into .MainAbility')
}
fs.writeFileSync(resConfigPath, JSON.stringify(cfg, null, '\t'))
