// Compile a disposable Lite project using the same image decoder as the pinned Huawei SDK.
import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import { executePipeline } from './build-huawei-watch.mjs'
import {
  GT_COMPILED_JS_BUDGET_BYTES,
  GT_EXPECTED_COMPILED_BUNDLES,
  GT_FIRMWARE_INPUTJS_LIMIT_BYTES,
  stageHuaweiGtBundles
} from './lib/split-huawei-gt.mjs'

const root = process.env.RUNNER_TEMP
const stage = path.join(root, 'gt-stage')
const loader = path.join(process.env.DEVECO_SDK_HOME, 'default/openharmony/js/build-tools/ace-loader')
const Jimp = createRequire(path.join(loader, 'package.json'))('jimp')
fs.mkdirSync(stage)
fs.cpSync('huawei/watch-lite', stage, { recursive: true })

// Stage 6 self-contained bundles (`app.js` + `index` -> `session` -> `loader` -> `home` + `settings`)
// so every compiled `.js` stays <= 26 KB (< 32 KB `INPUTJS_BUFFER_SIZE`) and every watch-generated
// JerryScript `.bc` snapshot stays <= 21 KB (< 24 KB `SNAPSHOT_BUFFER_SIZE`), eliminating Error 34.
stageHuaweiGtBundles(stage)

const js = path.join(stage, 'entry/src/main/js/MainAbility')

// Lite's img2bin emits an extra uncompressed 4 bytes/pixel, irrespective of JPEG quality.
// Preserve scene aspect ratios, icons at their largest rendered size, and native app icons.
let count = 0
let pixels = 0
for (const file of fs.readdirSync(path.join(js, 'common'), { recursive: true })) {
  if (!/\.(jpg|png)$/.test(file)) continue
  const src = path.join(js, 'common', file)
  const image = await Jimp.read(src)
  const max = file.endsWith('.jpg') ? 108 : 44
  if (Math.max(image.bitmap.width, image.bitmap.height) > max) {
    image.scaleToFit(max, max).quality(85)
    await image.writeAsync(src)
  }
  pixels += image.bitmap.width * image.bitmap.height
  count++
}
console.log('GT UI images:', count, 'estimated bitmap bytes:', pixels * 4 + count * 8)
if (!count || pixels * 4 > 1_300_000) throw new Error('Unexpected Lite resource budget')

// Keep JavaScript for the debug profile and normalize compiled Lite metadata before BIN packing.
const entryBuild = path.join(stage, 'entry/hvigorfile.ts')
const entryConfig = fs.readFileSync(entryBuild, 'utf8')
if (!entryConfig.includes('plugins: []')) throw new Error('Unexpected Lite plugins')
fs.writeFileSync(entryBuild, `
import { execFileSync } from 'node:child_process'
const gtCompact = {
  pluginId: 'otrong.gt.compact',
  apply(node) {
    node.afterNodeEvaluate(() => {
      const task = node.getTaskByName('default@LegacyCompileLiteJS')
      if (!task) throw new Error('Lite compiler task unavailable')
      task.afterRun(() => {
        execFileSync(process.execPath, [${JSON.stringify(path.resolve('scripts/minify-huawei-gt.mjs'))}], { stdio: 'inherit' })
      })
    })
  }
}
` + entryConfig.replace('plugins: []', 'plugins: [gtCompact]'))
executePipeline(['--mode', 'debug', '--skip-sign', '--output-dir', path.join(root, 'huawei-out')], process.env, stage)

const build = path.join(stage, 'entry/build')
const paths = fs.readdirSync(build, { recursive: true })
  .filter(f => f.replace(/\\/g, '/').endsWith('assets/js/MainAbility/app.js') && f.includes('lite_source'))
if (paths.length !== 1) throw new Error('Expected one compiled Lite app under MainAbility')
const compiled = path.dirname(path.join(build, paths[0]))

// Watch firmware `walk_directory` visits EVERY `.js` file under `assets/js/MainAbility` recursively.
// Ensure zero stray `.js`/`.mjs` files exist and every expected bundle satisfies the 26 KB gate (< 32 KB C buffer).
const emittedScripts = fs.readdirSync(compiled, { recursive: true })
  .map(f => f.replace(/\\/g, '/'))
  .filter(f => /\.(?:m?js|bc)$/.test(f))
  .sort()
const expectedSorted = GT_EXPECTED_COMPILED_BUNDLES.slice().sort()
if (JSON.stringify(emittedScripts) !== JSON.stringify(expectedSorted)) {
  throw new Error(`Unexpected Lite script set in MainAbility: ${JSON.stringify(emittedScripts)}`)
}

const bundles = GT_EXPECTED_COMPILED_BUNDLES.map(name => {
  const source = fs.readFileSync(path.join(compiled, name), 'utf8')
  const bytes = Buffer.byteLength(source)
  console.log('Compiled Lite JS', name, bytes)
  if (bytes > GT_COMPILED_JS_BUDGET_BYTES || bytes >= GT_FIRMWARE_INPUTJS_LIMIT_BYTES) {
    throw new Error(`Compiled Lite JS ${name} (${bytes} B) exceeds ${GT_COMPILED_JS_BUDGET_BYTES} B GT6 Error-34 gate`)
  }
  return source
})
if (
  bundles.some(source => /\brequire\(['"](?:!!|\.\.?\/)/.test(source)) ||
  !bundles[0].includes('com.otrong.carcontrol.phone') ||
  !bundles[0].includes('wearengine')
) {
  throw new Error('Missing compiled Lite runtime or unresolved local module')
}

// Verify restool & img2bin emitted resources.index and both .bin/.png.bin icon variants inside lite_source
const liteAssetsDir = path.resolve(compiled, '../..')
for (const reqRel of [
  'entry/resources.index',
  'entry/resources/base/media/icon.bin',
  'entry/resources/base/media/icon.png.bin',
  'entry/resources/base/media/icon_small.bin',
  'entry/resources/base/media/icon_small.png.bin'
]) {
  const full = path.join(liteAssetsDir, reqRel)
  if (!fs.existsSync(full) || fs.statSync(full).size <= 8) {
    throw new Error('Missing compiled Lite native resource: ' + reqRel)
  }
}
