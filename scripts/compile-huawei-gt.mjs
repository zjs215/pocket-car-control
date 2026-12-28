// Compile a disposable Lite project using the same image decoder as the pinned Huawei SDK.
import fs from 'node:fs'
import path from 'node:path'
import { createRequire } from 'node:module'
import { executePipeline } from './build-huawei-watch.mjs'

const root = process.env.RUNNER_TEMP
const stage = path.join(root, 'gt-stage')
const loader = path.join(process.env.DEVECO_SDK_HOME, 'default/openharmony/js/build-tools/ace-loader')
const Jimp = createRequire(path.join(loader, 'package.json'))('jimp')
fs.mkdirSync(stage)
fs.cpSync('huawei/watch-lite', stage, { recursive: true })

// The Lite loader emits CommonJS require() calls. With type=module the calls are
// left unresolved, including the app entry. .mjs would also ship as raw assets.
const manifest = path.join(stage, 'package.json')
const pkg = JSON.parse(fs.readFileSync(manifest, 'utf8'))
delete pkg.type
fs.writeFileSync(manifest, JSON.stringify(pkg))

const js = path.join(stage, 'entry/src/main/js/MainAbility')

// Flatten app.js (wear-session-core + frames + p2p-transport + app) into a single lexical scope
// before Webpack dev bundling so Terser eliminates unused protocol exports and keeps app.js <= 42 KB.
function stripModuleSyntax(source) {
  return source
    .replace(/^\s*import\s+[\s\S]*?from\s+['"][^'"]+['"]\s*;?\s*$/gm, '')
    .replace(/^\s*export\s+(?!default\b)/gm, '')
}
const flatApp = [
  stripModuleSyntax(fs.readFileSync(path.join(js, 'lib/wear-session-core.mjs'), 'utf8')),
  stripModuleSyntax(fs.readFileSync(path.join(js, 'lib/frames.mjs'), 'utf8')),
  stripModuleSyntax(fs.readFileSync(path.join(js, 'lib/p2p-transport.mjs'), 'utf8')),
  stripModuleSyntax(fs.readFileSync(path.join(js, 'app.js'), 'utf8'))
].join('\n')
fs.writeFileSync(path.join(js, 'app.js'), flatApp)
for (const merged of ['lib/wear-session-core.mjs', 'lib/frames.mjs', 'lib/p2p-transport.mjs']) {
  fs.unlinkSync(path.join(js, merged))
}

// Reuse the active index-loaded runtime instance in settings.js via getApp().data.shared.runtime
// so settings.js stays ~10 KB instead of duplicating 25 KB of WearEngine + controller code.
const settingsPath = path.join(js, 'pages/settings/settings.js')
const settingsBridge = `import router from '@system.router'
function _rt() {
  var inst = typeof getApp === 'function' ? getApp() : null
  var sh = inst && (inst.data || inst).shared
  return (sh && sh.runtime) || null
}
function getSharedWatchController() { var r = _rt(); return r ? r.getSharedWatchController() : null }
function subscribeWatchState(fn) { var r = _rt(); return r ? r.subscribeWatchState(fn) : function () {} }
function navigateToPage(uri) {
  var r = _rt()
  if (r) { r.navigateToPage(uri); return }
  if (router && typeof router.replace === 'function') router.replace({ uri: uri })
}`
fs.writeFileSync(
  settingsPath,
  fs.readFileSync(settingsPath, 'utf8').replace(
    /import\s*\{[\s\S]*?\}\s*from\s*['"]\.\.\/\.\.\/lib\/runtime\.js['"]/,
    settingsBridge
  )
)

for (const file of fs.readdirSync(js, { recursive: true })) {
  if (!/\.m?js$/.test(file)) continue
  const src = path.join(js, file)
  const dest = src.replace(/\.mjs$/, '.js')
  const code = fs.readFileSync(src, 'utf8').replace(/\.mjs(['"])/g, '.js$1')
  fs.writeFileSync(dest, code, { flag: src === dest ? 'w' : 'wx' })
  if (src !== dest) fs.unlinkSync(src)
}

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
const bundles = ['app.js', 'pages/index/index.js', 'pages/settings/settings.js'].map(name => {
  const source = fs.readFileSync(path.join(compiled, name), 'utf8')
  console.log('Compiled Lite JS', name, Buffer.byteLength(source))
  return source
})
if (bundles.some(source => /\brequire\(['"](?:!!|\.\.?\/)/.test(source)) ||
    !bundles[0].includes('com.otrong.carcontrol.phone') || !bundles[1].includes('wearengine')) {
  throw new Error('Missing compiled Lite runtime or unresolved local module')
}
if (bundles.some(source => Buffer.byteLength(source) > 45 * 1024)) {
  throw new Error('Compiled Lite JS 45 KB JerryScript budget exceeded')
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
