import test from 'node:test'
import { readPageStyles } from './helpers/page-styles.mjs'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import { resolveActionIcon, resolveConfirmIcon } from '../src/lib/appearance.mjs'
import {
  ACTIONS,
  HOLD_STEPS,
  HOLD_STEP_MS,
  PREFS_STORAGE_KEY,
  createGarageController
} from '../src/lib/garage-controller.mjs'
import { stageVivoLiteBuild } from '../scripts/stage-lite.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const watchRoot = path.resolve(__dirname, '..')
const srcRoot = path.join(watchRoot, 'src')

function dirBytes(root) {
  let total = 0
  for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
    const full = path.join(root, entry.name)
    if (entry.isDirectory()) total += dirBytes(full)
    else total += fs.statSync(full).size
  }
  return total
}

test('Garage/lite.ux eliminates gradients, rgba alpha blending, wallpapers, and settings lists', () => {
  const liteUx = fs.readFileSync(path.join(srcRoot, 'Garage/lite.ux'), 'utf8')
  const styleBlock = readPageStyles(path.join(srcRoot, 'Garage/lite.ux'))
  const unsupportedCss = [/\bflex\s*:/, /\bflex-grow\s*:/, /\bflex-shrink\s*:/, /\bmin-height\s*:/, /\bmax-width\s*:/]
  for (const rule of unsupportedCss) {
    assert.equal(rule.test(styleBlock), false, `Garage/lite.ux style contains unsupported BlueOS CSS ${rule}`)
  }

  assert.equal(/linear-gradient\s*\(/i.test(styleBlock), false, 'Lite CSS must not use linear-gradient')
  assert.equal(/rgba\s*\(/i.test(styleBlock), false, 'Lite CSS must use 100% opaque solid colors without rgba()')
  assert.equal(liteUx.includes('<list'), false, 'Lite template must omit settings/theme <list> trees')
  assert.equal(liteUx.includes('<switch'), false, 'Lite template must omit settings <switch> controls')
  assert.equal(liteUx.includes('themeArt'), false, 'Lite template must omit full-screen wallpaper bindings')
  assert.equal(liteUx.includes('day-icons'), false, 'Lite template must not reference day-icons')
  assert.equal(liteUx.includes('settings.png'), false, 'Lite template must not reference stripped settings.png')
  assert.equal(liteUx.includes('back.png'), false, 'Lite template must not reference stripped back.png')
})

test('stageVivoLiteBuild strips ~450 KB of wallpaper/day assets while preserving all night icons and manifest identity', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'pcc-vivo-lite-test-'))
  const stageDir = path.join(tmpRoot, 'stage')
  try {
    stageVivoLiteBuild({ watchDir: watchRoot, stageDir })

    const baseManifest = JSON.parse(fs.readFileSync(path.join(srcRoot, 'manifest.json'), 'utf8'))
    const stagedManifest = JSON.parse(fs.readFileSync(path.join(stageDir, 'src/manifest.json'), 'utf8'))
    assert.equal(stagedManifest.package, baseManifest.package)
    assert.equal(stagedManifest.versionName, baseManifest.versionName)
    assert.equal(stagedManifest.versionCode, baseManifest.versionCode)
    assert.deepEqual(stagedManifest.permissions, baseManifest.permissions)
    assert.equal(baseManifest.features.some(f => f.name === 'blueos.network.fetch'), true)
    assert.equal(baseManifest.features.some(f => f.name === 'blueos.storage.file'), true)
    assert.equal(stagedManifest.features.some(f => f.name === 'blueos.network.fetch'), false, 'Lite must omit blueos.network.fetch')
    assert.equal(stagedManifest.features.some(f => f.name === 'blueos.storage.file'), false, 'Lite must omit blueos.storage.file')

    const stagedRuntime = fs.readFileSync(path.join(stageDir, 'src/lib/runtime.js'), 'utf8')
    assert.equal(stagedRuntime.includes('@blueos.network.fetch'), false, 'Lite runtime.js must strip @blueos.network.fetch import')
    assert.equal(stagedRuntime.includes('@blueos.storage.file'), false, 'Lite runtime.js must strip @blueos.storage.file import')
    const stagedCarCache = fs.readFileSync(path.join(stageDir, 'src/lib/car-image-cache.mjs'), 'utf8')
    assert.equal(stagedCarCache.includes('sha256Bytes'), false, 'Lite must stub out car-image-cache.mjs crypto/cache code')

    const liteFlagText = fs.readFileSync(path.join(stageDir, 'src/lib/lite-flag.mjs'), 'utf8')
    assert.equal(liteFlagText.includes('export const IS_LITE_BUILD = true'), true)

    assert.equal(fs.existsSync(path.join(stageDir, 'src/Garage/index.ux')), true)
    assert.equal(fs.existsSync(path.join(stageDir, 'src/Garage/lite.ux')), false)
    const stagedStyle = readPageStyles(path.join(stageDir, 'src/Garage/index.ux'))
    assert.equal(stagedStyle, readPageStyles(path.join(srcRoot, 'Garage/lite.ux')))
    assert.match(stagedStyle, /\.bezel-ring-underlay\s*\{/)
    assert.match(stagedStyle, /\.sq-perim-underlay\s*\{/)

    assert.equal(
      fs.readFileSync(path.join(stageDir, 'src/Garage/index.ux'), 'utf8'),
      fs.readFileSync(path.join(srcRoot, 'Garage/lite.ux'), 'utf8')
    )

    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/themes')), false)
    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/day-icons')), false)
    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/confirm-icons/day')), false)
    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/images/settings.png')), true, 'settings.png kept for Lynk custom slot fallback')
    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/images/parking-status.png')), false)
    assert.equal(fs.existsSync(path.join(stageDir, 'src/common/images/back.png')), false)

    for (const [actionId] of ACTIONS) {
      const actionRel = resolveActionIcon(actionId, 'open', '', false, false).replace(/^\//, '')
      const confirmRel = resolveConfirmIcon(actionId, 'open', '', false, false).replace(/^\//, '')
      assert.equal(fs.existsSync(path.join(stageDir, 'src', actionRel)), true, `missing Lite action icon ${actionRel}`)
      assert.equal(fs.existsSync(path.join(stageDir, 'src', confirmRel)), true, `missing Lite confirm icon ${confirmRel}`)
    }
    for (const util of ['icon.png', 'images/refresh.png', 'images/chevron-down.png', 'images/energy-electric.png', 'images/energy-fuel.png']) {
      assert.equal(fs.existsSync(path.join(stageDir, 'src/common', util)), true, `missing Lite utility icon ${util}`)
    }

    const fullCommonBytes = dirBytes(path.join(srcRoot, 'common'))
    const liteCommonBytes = dirBytes(path.join(stageDir, 'src/common'))
    assert.ok(
      fullCommonBytes - liteCommonBytes > 350 * 1024 && liteCommonBytes < 64 * 1024,
      `expected Lite staging to strip >85% (>350 KB) of static assets (full=${fullCommonBytes}, lite=${liteCommonBytes})`
    )
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true })
  }
})

test('Lite controller sends hello.lite=true, omits status.themeDay, locks classic night palette, ignores saved auto-exit, and keeps O(1) array references across hold ticks', () => {
  let nowMs = 20000
  let timerSeq = 1
  const timers = new Map()
  const outbound = []
  let exitCount = 0
  const renders = []

  const savedPrefsFromStandard = JSON.stringify({
    followPhoneTheme: false,
    localTheme: { themeId: 'aurora', mode: 'fixed', variant: 'day' },
    phoneTheme: { themeId: 'ridge', mode: 'fixed', variant: 'day' },
    localAutoExitEnabled: true,
    localAutoExitSeconds: 15,
    twoPage: false,
    bandDisplayRevision: 1
  })
  const store = new Map([[PREFS_STORAGE_KEY, savedPrefsFromStandard]])

  const controller = createGarageController({
    lite: true,
    appVersion: '0.7.6',
    appVersionCode: 9,
    deviceType: 'watch-round',
    transport: {
      sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    storage: {
      get(key, cb) { cb(store.get(key) || '') },
      set(key, val) { store.set(key, String(val)) }
    },
    exitApp() { exitCount += 1 },
    onRender(state) { renders.push(state) },
    schedule(fn, ms) {
      const id = timerSeq++
      timers.set(id, { due: nowMs + ms, fn })
      return id
    },
    cancelSchedule(id) { timers.delete(id) },
    now: () => nowMs
  })

  function advance(ms) {
    const end = nowMs + ms
    while (true) {
      let pick = null
      let best = Infinity
      for (const [id, item] of timers.entries()) {
        if (item.due <= end && item.due < best) {
          best = item.due
          pick = id
        }
      }
      if (pick === null) break
      const task = timers.get(pick)
      timers.delete(pick)
      nowMs = task.due
      task.fn()
    }
    nowMs = end
  }

  controller.onShow()
  controller.onConnectionChange(true)

  assert.equal(outbound.length, 1)
  assert.equal(outbound[0].type, 'hello')
  assert.equal(outbound[0].bandApp, '0.7.6')
  assert.equal(outbound[0].lite, true)

  controller.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.8.2',
    protocol: 1,
    brand: 'BYD',
    brandName: '比亚迪',
    haptics: true,
    trigger: 'long_press',
    theme: { themeId: 'aurora', mode: 'fixed', variant: 'day' },
    bandDisplay: { twoPage: false, revision: 2 },
    features: ['confirm', 'cancel', 'refresh', 'band_display', 'compact_execute_ack']
  })

  assert.equal(outbound.length, 2)
  assert.equal(outbound[1].type, 'status')
  assert.equal(Object.prototype.hasOwnProperty.call(outbound[1], 'themeDay'), false, 'Lite status must omit themeDay')

  controller.onPhoneMessage({
    v: 1,
    id: outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'BYD',
    brandName: '比亚迪',
    vehicleName: '钛7',
    lockState: 'unlocked',
    mapped: ['unlock', 'lock', 'climate', 'engine'],
    available: ['unlock', 'lock', 'climate', 'engine'],
    controlDirections: { lock: 'lock', engine: 'close' },
    theme: { themeId: 'aurora', mode: 'fixed', variant: 'day' },
    dial: { rev: 3, scale: 'L', slots: 4 },
    vehicle: {
      totalKm: 312,
      electricPercent: 100,
      fuelPercent: 8,
      motion: '已驻车',
      updatedLabel: '13:20',
      updatedAt: 1700000300000
    }
  })

  const ready = renders[renders.length - 1]
  assert.equal(ready.lite, true)
  assert.equal(ready.themeArt, '')
  assert.equal(ready.themeDay, false)
  assert.equal(ready.themeIconDir, '/common/images/')
  assert.equal(ready.textScale, 'L')
  assert.equal(ready.slots[0].icon, '/common/images/lock-open.png')
  assert.equal(ready.diagnosticLines.length, 0)

  // Live config push with bandDisplay switches Lite to Two-Page immediately without waiting 30s
  controller.onPhoneMessage({
    v: 1,
    id: 'cfg_twopage',
    type: 'config',
    trigger: 'long_press',
    haptics: true,
    bandDisplay: { twoPage: true, revision: 3 }
  })
  const afterTwoPage = renders[renders.length - 1]
  assert.equal(afterTwoPage.useTwoPage, true)

  // Hold progress ticks must reuse exact array references (zero array cloning / JSON.stringify churn)
  const beforeHold = renders[renders.length - 1]
  const startIdx = renders.length
  controller.holdStart('lock')
  advance(HOLD_STEP_MS * (HOLD_STEPS - 2))
  const midRenders = renders.slice(startIdx)
  assert.ok(midRenders.length >= 3)
  for (const snap of midRenders) {
    assert.equal(snap.slotRows, beforeHold.slotRows, 'slotRows reference must stay identical during hold ticks')
    assert.equal(snap.energyItems, beforeHold.energyItems, 'energyItems reference must stay identical during hold ticks')
  }
  controller.holdCancel()

  // Hide for 60s must never auto-exit even though Standard storage had localAutoExitEnabled: true
  controller.onHide()
  advance(60000)
  assert.equal(exitCount, 0)
})
