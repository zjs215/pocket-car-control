import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  THEME_SCENES,
  resolveActionIcon,
  resolveConfirmIcon,
  resolveThemeArt
} from '../src/lib/appearance.mjs'
import { ACTIONS } from '../src/lib/garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const watchRoot = path.resolve(__dirname, '..')
const srcRoot = path.join(watchRoot, 'src')

function collectFiles(dir) {
  const results = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) results.push(...collectFiles(full))
    else if (/\.(js|mjs|ux)$/.test(entry.name)) results.push(full)
  }
  return results
}

function stripComments(source) {
  return source
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
}

test('BlueOS watch source files avoid forbidden runtime globals and unsupported CSS properties', () => {
  const forbidden = [
    /\bglobalThis\b/,
    /\bBigInt\b/,
    /\bTextEncoder\b/,
    /\bTextDecoder\b/,
    /\bBuffer\b/,
    /\bwindow\b/,
    /\bprocess\b/,
    /\bescape\s*\(/,
    /\bunescape\s*\(/,
    /\bsetBigUint64\b/,
    /\bgetBigUint64\b/
  ]
  const files = collectFiles(srcRoot)
  assert.ok(files.length >= 7, 'expected watch source files')
  for (const file of files) {
    const rel = path.relative(watchRoot, file)
    const stripped = stripComments(fs.readFileSync(file, 'utf8'))
    for (const pattern of forbidden) {
      assert.equal(pattern.test(stripped), false, `${rel} contains forbidden BlueOS global matching ${pattern}`)
    }
  }

  const uxText = fs.readFileSync(path.join(srcRoot, 'Garage/index.ux'), 'utf8')
  const styleBlock = uxText.split('<style>')[1].split('</style>')[0]
  const unsupportedCss = [/\bflex\s*:/, /\bflex-grow\s*:/, /\bflex-shrink\s*:/, /\bmin-height\s*:/, /\bmax-width\s*:/]
  for (const rule of unsupportedCss) {
    assert.equal(rule.test(styleBlock), false, `Garage/index.ux style contains unsupported BlueOS CSS ${rule}`)
  }
})

test('only src/lib/runtime.js imports @blueos.* native modules', () => {
  const files = collectFiles(srcRoot)
  for (const file of files) {
    const rel = path.relative(srcRoot, file).replace(/\\/g, '/')
    const text = stripComments(fs.readFileSync(file, 'utf8'))
    const importsNative = /['"]@blueos\./.test(text)
    if (rel === 'lib/runtime.js') {
      assert.equal(importsNative, true, 'lib/runtime.js must bind @blueos.* modules')
    } else {
      assert.equal(importsNative, false, `${rel} must remain pure and free of @blueos.* imports`)
    }
  }
})

test('manifest.json, 114x114 icon.png, and all bundled car/action/theme assets exist on disk', () => {
  const manifest = JSON.parse(fs.readFileSync(path.join(srcRoot, 'manifest.json'), 'utf8'))
  assert.equal(manifest.package, 'com.otrong.carcontrol.vivo')
  assert.notEqual(manifest.package, 'com.otrong.carcontrol.phone', 'BlueOS package must differ from native phone package')
  assert.ok(Array.from(manifest.name).length <= 6, 'BlueOS app name must be <= 6 Chinese chars')
  assert.equal(manifest.config.designWidth, 466)
  assert.equal(
    manifest.config.background,
    undefined,
    'manifest.json must NOT declare config.background: pinning quick-app BLE in background prevents clean teardown and wedges relaunches'
  )
  assert.ok(manifest.permissions.some(p => p.name === 'blueos.permission.BLUETOOTH'))
  assert.ok(manifest.features.some(f => f.name === 'blueos.bluetooth.ble'))
  assert.ok(manifest.features.some(f => f.name === 'blueos.app.app'))

  const iconPath = path.join(srcRoot, 'common/icon.png')
  const png = fs.readFileSync(iconPath)
  assert.equal(png.subarray(0, 8).toString('hex'), '89504e470d0a1a0a')
  assert.equal(png.readUInt32BE(16), 114)
  assert.equal(png.readUInt32BE(20), 114)

  const assertAsset = relUrl => {
    const diskPath = path.join(srcRoot, relUrl.replace(/^\//, ''))
    assert.equal(fs.existsSync(diskPath), true, `missing bundled asset ${relUrl}`)
  }

  assert.equal(fs.existsSync(path.join(srcRoot, 'common/images/default-car.png')), false)
  assert.equal(fs.existsSync(path.join(srcRoot, 'common/round-car')), false)

  for (const [sceneId] of THEME_SCENES) {
    if (sceneId === 'classic') continue
    for (const variant of ['day', 'night']) {
      for (const isRound of [false, true]) {
        assertAsset(resolveThemeArt({ themeId: sceneId, mode: 'fixed', variant }, variant, isRound))
      }
    }
  }

  for (const [actionId] of ACTIONS) {
    for (const themeDay of [false, true]) {
      assertAsset(resolveActionIcon(actionId, 'open', '', false, themeDay))
      assertAsset(resolveConfirmIcon(actionId, 'open', '', false, themeDay))
    }
  }
  for (const util of ['refresh.png', 'settings.png', 'back.png', 'chevron-down.png', 'energy-electric.png', 'energy-fuel.png']) {
    assertAsset('/common/images/' + util)
    assertAsset('/common/day-icons/' + util)
  }
})

test('Garage/index.ux binds dynamic versionText without hardcoding version numbers', () => {
  const uxText = fs.readFileSync(path.join(srcRoot, 'Garage/index.ux'), 'utf8')
  assert.equal(uxText.includes('{{versionText}}'), true, 'Garage/index.ux must render {{versionText}}')
  assert.equal(uxText.includes('page.showCarImage = state.showCarImage'), true, 'Garage/index.ux must bind showCarImage')
  assert.equal(uxText.includes('page.showTitle = state.showTitle'), true, 'Garage/index.ux must bind showTitle')
  assert.equal(uxText.includes('page.textScale = state.textScale'), true, 'Garage/index.ux must bind textScale')
  assert.equal(/腕上车控\s+\d+\.\d+\.\d+/.test(uxText), false, 'Garage/index.ux must not hardcode version strings')
  const runtimeText = fs.readFileSync(path.join(srcRoot, 'lib/runtime.js'), 'utf8')
  assert.equal(runtimeText.includes("import manifest from '../manifest.json'"), true, 'runtime.js must import manifest.json')
})

test('BlueOS Standard and Lite home shells avoid onswipe/@swipe so native right-swipe-to-desktop works', () => {
  for (const rel of ['Garage/index.ux', 'Garage/lite.ux']) {
    const text = fs.readFileSync(path.join(srcRoot, rel), 'utf8')
    const templateBlock = text.split('<template>')[1].split('</template>')[0]
    assert.equal(text.includes('onHomeSwipe'), false, `${rel} must not bind legacy onHomeSwipe`)
    for (const shellClass of ['square-shell', 'round-shell', 'twopage-shell']) {
      const idx = templateBlock.indexOf(shellClass)
      assert.ok(idx >= 0, `${rel} missing ${shellClass}`)
      const openTagEnd = templateBlock.indexOf('>', idx)
      const tagSlice = templateBlock.slice(idx, openTagEnd)
      assert.equal(/\b(?:onswipe|@swipe)\s*=/.test(tagSlice), false, `${rel} ${shellClass} must not bind swipe event`)
      assert.equal(tagSlice.includes('ontouchstart="onHomeTouchStart"'), true, `${rel} ${shellClass} must bind ontouchstart`)
      assert.equal(tagSlice.includes('ontouchend="onHomeTouchEnd"'), true, `${rel} ${shellClass} must bind ontouchend`)
    }
  }
})

test('BlueOS resolves promoted find companion li_left to find glyph while keeping sliding door fallback', () => {
  assert.equal(resolveActionIcon('li_left', '', '闪灯', false, false), '/common/images/find.png')
  assert.equal(resolveActionIcon('li_left', '', '鸣笛', false, true), '/common/day-icons/find.png')
  assert.equal(resolveConfirmIcon('li_left', '', '闪灯', false, false), '/common/images/find.png')
  assert.equal(resolveActionIcon('li_left', 'open', '左侧滑门', false, false), '/common/images/window_open.png')
})

test('app.ux and runtime.js prevent multi-bundle duplicate GattServer instantiation in blueos-pack', () => {
  const appUx = stripComments(fs.readFileSync(path.join(srcRoot, 'app.ux'), 'utf8'))
  assert.equal(/\bimport\b/.test(appUx), false, 'app.ux must not import modules (blueos-pack compiles app.js and Garage/index.js as separate isolated bundles)')
  assert.equal(/bootAppBleHost|createAppBleHost|createBleMailboxServer/.test(appUx), false, 'app.ux must not instantiate a second BLE server')

  const runtimeSrc = stripComments(fs.readFileSync(path.join(srcRoot, 'lib/runtime.js'), 'utf8'))
  assert.equal(/\bcreateAppBleHost\b/.test(runtimeSrc), false, 'runtime.js must not create a module-top-level AppBleHost singleton')
  const fnIdx = runtimeSrc.indexOf('export function createWatchAppSession')
  assert.ok(fnIdx > 0, 'runtime.js must export createWatchAppSession')
  const beforeSessionFn = runtimeSrc.slice(0, fnIdx)
  assert.equal(/createBleMailboxServer\s*\(/.test(beforeSessionFn), false, 'GattServer must only be created inside page-scoped createWatchAppSession')
  const insideSessionFn = runtimeSrc.slice(fnIdx)
  assert.equal(/allowDynamicMtu\s*:\s*false/.test(insideSessionFn), true, 'production runtime must lock 20B ATT responses for BlueOS C++ bridge safety')
})
