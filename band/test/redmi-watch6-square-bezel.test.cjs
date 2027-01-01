const assert = require('node:assert/strict')
const { existsSync, readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

function loadLayoutModule() {
  const src = readFileSync(path.join(__dirname, '../src/common/layout.js'), 'utf8')
    .replace(/export\s+const\s+/g, 'const ')
    .replace(/export\s+function\s+/g, 'function ')
  const ctx = { require }
  vm.runInNewContext(
    src + '\nthis.__exports = { resolveLayoutProfile, wireScreenFormFactor };',
    ctx
  )
  return ctx.__exports
}

function loadSquareBandModule() {
  const ringSrc = readFileSync(path.join(__dirname, '../src/common/circular-ring.js'), 'utf8')
    .replace(/export\s+function\s+/g, 'function ')
  const sbSrc = readFileSync(path.join(__dirname, '../src/common/square-band-dial.js'), 'utf8')
    .replace(/^import\s+.*$/gm, '')
    .replace(/export\s+function\s+/g, 'function ')
  const ctx = {}
  vm.runInNewContext(
    ringSrc + '\n' + sbSrc + '\nthis.__exports = { resolveVelaSquareBandSpec, computePerimeterRingSegments };',
    ctx
  )
  return ctx.__exports
}

function bootCompiledPage(bundlePath, deviceInfo, initialStorage) {
  const bundleSource = readFileSync(bundlePath, 'utf8').trim().replace(/^export default /, '')
  const sent = []
  const stored = new Map(Object.entries(initialStorage || {}))
  const connection = {
    send(message) { sent.push(message) },
    getReadyState({ success }) { success({ status: 1 }) }
  }
  const storage = {
    get({ key, default: fallback = '', success, fail }) {
      if (stored.has(key)) success(stored.get(key))
      else if (fallback !== '') success(fallback)
      else if (fail) fail()
      else success('')
    },
    set({ key, value, success, complete }) {
      stored.set(key, String(value))
      if (success) success()
      if (complete) complete()
    },
    delete({ key, success, complete }) {
      stored.delete(key)
      if (success) success()
      if (complete) complete()
    }
  }
  const native = {
    '@app-module/system.interconnect': { instance: () => connection },
    '@app-module/system.storage': storage,
    '@app-module/system.device': { getInfo: ({ success }) => success(deviceInfo) },
    '@app-module/system.vibrator': { vibrate() {} },
    '@app-module/system.brightness': { setKeepScreenOn() {} },
    '@app-module/system.app': { terminate() {} },
    '@app-module/system.file': {
      access({ fail }) { if (fail) fail('missing', 301) },
      delete({ complete }) { if (complete) complete() },
      writeArrayBuffer({ success }) { if (success) success() }
    },
    '@app-module/system.router': { replace() {} }
  }
  let clock = 0
  let timerId = 0
  const timers = new Map()
  const evaluate = value => typeof value === 'function' ? value() : value
  const runtime = {
    aiot: {
      __ce__(tag, { __opts__: opts }, children) {
        const rawAttrs = opts.attrs || {}
        const attrs = {}
        for (const [k, v] of Object.entries(rawAttrs)) attrs[k] = evaluate(v)
        return {
          tag,
          id: opts.id,
          show: opts.show === undefined ? true : Boolean(evaluate(opts.show)),
          attrs,
          text: evaluate(opts.value),
          classes: evaluate(opts.classList) || [],
          style: evaluate(opts.style) || {},
          children
        }
      },
      __ci__({ __opts__: opts }, build) {
        return evaluate(opts.shown) ? build() : []
      },
      __cf__({ __opts__: opts }, build) {
        const items = evaluate(opts.exp)
        return Array.from(items.__list__ || items).flatMap((item, index) => build(index, item))
      }
    },
    $translateStyle$: value => value,
    $app_require$(name) { return native[name] },
    setTimeout(callback, delay) {
      timers.set(++timerId, { callback, due: clock + (delay || 0) })
      return timerId
    },
    clearTimeout(id) { timers.delete(id) }
  }
  function advance(ms) {
    const end = clock + ms
    while (timers.size) {
      const [id, timer] = [...timers].sort((a, b) => a[1].due - b[1].due)[0]
      if (timer.due > end) break
      timers.delete(id)
      clock = timer.due
      timer.callback()
    }
    clock = end
  }
  function walkVisible(nodes) {
    return nodes.flat(Infinity).filter(node => node && node.show !== false)
      .flatMap(node => [node, ...walkVisible(node.children || [])])
  }
  const exports = {}
  vm.runInNewContext('(' + bundleSource + ')', runtime)(runtime, runtime, runtime, exports, null)
  const component = {}
  exports.entry(component)
  const page = Object.assign(component.default, component.default.data)
  for (const [key, fn] of Object.entries(component.default.computed || {})) {
    Object.defineProperty(page, key, { get: fn, enumerable: true, configurable: true })
  }
  page.$element = () => ({ focus() {} })
  page.$app = { exit() {} }
  page.onInit()
  page.onShow()
  page.onReady()
  advance(200)
  return {
    page,
    sent,
    connection,
    advance,
    renderVisible: () => walkVisible([page.template(page)])
  }
}

test('REDMI Watch 5 / 6 (432x514, 390x450) preserve shortRect CSS layout while reporting hello.screen="square"', () => {
  const { resolveLayoutProfile, wireScreenFormFactor } = loadLayoutModule()

  for (const info of [
    { screenWidth: 432, screenHeight: 514, screenShape: 'rect' },
    { screenWidth: 432, screenHeight: 514, screenShape: 'pill-shaped' },
    { screenWidth: 390, screenHeight: 450, screenShape: 'rect' },
    { screenWidth: 390, screenHeight: 450, screenShape: 'pill-shaped' }
  ]) {
    const profile = resolveLayoutProfile(info)
    const shortRect = profile === 'rect' && (info.screenHeight / info.screenWidth) * 336 < 440
    assert.equal(profile, 'rect')
    assert.equal(shortRect, true)
    assert.equal(wireScreenFormFactor(profile, shortRect), 'square')
  }

  // Smart Band 8/9/10 Pro (336x480) stays rect
  const bandProProfile = resolveLayoutProfile({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' })
  assert.equal(bandProProfile, 'rect')
  assert.equal(wireScreenFormFactor(bandProProfile, false), 'rect')

  // Smart Band 9/10/11 (192x490, 212x520, or widthless pill-shaped) stays capsule
  for (const capInfo of [
    { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' },
    { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' },
    { screenShape: 'pill-shaped' }
  ]) {
    const capProfile = resolveLayoutProfile(capInfo)
    assert.equal(capProfile, 'capsule')
    assert.equal(wireScreenFormFactor(capProfile, false), 'capsule')
  }
})

test('resolveVelaSquareBandSpec applies sqStyle/sqLayout and non-stadium perimeter ring on shortRect REDMI Watch 6 & explicit square bezel', () => {
  const { resolveVelaSquareBandSpec } = loadSquareBandModule()

  // 1. Standard non-Lite RPK on REDMI Watch 6 (profile=rect, shortRect=true, 432px) honors sqStyle + sqLayout
  const rw6Halo = resolveVelaSquareBandSpec({
    profile: 'rect',
    shortRect: true,
    lite: false,
    twoPage: true,
    screenWidth: 432,
    dial: {
      sqStyle: 'squircle_halo',
      sqLayout: 'bento_2x2',
      capStyle: 'crown_arc',
      ringCh: 'ev',
      ringPct: 78,
      ringState: 'charging'
    }
  })
  assert.equal(rw6Halo.enabled, true)
  assert.equal(rw6Halo.perimeterEnabled, true)
  assert.equal(rw6Halo.sqStyle, 'squircle_halo')
  assert.equal(rw6Halo.sqLayout, 'bento_2x2')
  assert.equal(rw6Halo.renderStyle, 'squircle_halo')
  assert.equal(rw6Halo.isHalo, true)
  assert.equal(rw6Halo.isPerimeterRing, true)
  assert.equal(rw6Halo.perim.isStadium, false, 'REDMI Watch 6 perimeter ring must render rounded-rect, never oval stadium')
  assert.equal(rw6Halo.perim.cornerDiamPx, 84)
  assert.equal(rw6Halo.watchCarClass, ' watch-car-sq-framed')

  // 2. Single-page mode on REDMI Watch 6 activates sqLayout (hud_dock / bento_2x2) while suppressing outer perimeter ring
  const rw6SingleHud = resolveVelaSquareBandSpec({
    profile: 'rect',
    shortRect: true,
    lite: false,
    twoPage: false,
    screenWidth: 432,
    dial: {
      sqStyle: 'dual_rail',
      sqLayout: 'hud_dock'
    }
  })
  assert.equal(rw6SingleHud.enabled, true)
  assert.equal(rw6SingleHud.perimeterEnabled, false)
  assert.equal(rw6SingleHud.sqLayout, 'hud_dock')

  // 3. Explicit dial.bezel='square' forces square non-stadium rendering and isolates from band styles even if profile were capsule
  const forcedSquare = resolveVelaSquareBandSpec({
    profile: 'capsule',
    shortRect: false,
    lite: false,
    twoPage: true,
    screenWidth: 432,
    dial: {
      bezel: 'square',
      sqStyle: 'squircle_halo',
      capStyle: 'perimeter_ring',
      capCar: 'headlight_crop',
      ringCh: 'ev',
      ringPct: 65
    }
  })
  assert.equal(forcedSquare.renderStyle, 'squircle_halo')
  assert.equal(forcedSquare.perim.isStadium, false)
  assert.equal(forcedSquare.prefersCropCar, false)
  assert.equal(forcedSquare.bdCar, 'standard')

  // 4. Backward compatibility: legacy REDMI Watch 6 user who previously saved rectStyle without sqStyle keeps ring until sqStyle/bezel is set
  const legacyRectFallback = resolveVelaSquareBandSpec({
    profile: 'rect',
    shortRect: true,
    lite: false,
    twoPage: true,
    screenWidth: 432,
    dial: {
      rectStyle: 'twin_rail',
      ringCh: 'ev',
      ringPct: 60
    }
  })
  assert.equal(legacyRectFallback.renderStyle, 'twin_rail')
  assert.equal(legacyRectFallback.isDualRail, true)
})

test('Compiled Vela runtime on REDMI Watch 6 (432x514) sends hello.screen="square" and renders square non-stadium halo', t => {
  const fullBundlePath = path.join(__dirname, '../build/pages/garage/index.js')
  if (!existsSync(fullBundlePath)) {
    t.skip('Compiled Vela bundle not present outside aiot build environment')
    return
  }
  const rw6 = bootCompiledPage(
    fullBundlePath,
    { screenWidth: 432, screenHeight: 514, screenShape: 'rect' },
    { 'rect-two-page': 'on' }
  )
  const hello = rw6.sent.find(m => m.data && m.data.type === 'hello')
  assert.ok(hello)
  assert.equal(hello.data.screen, 'square')

  rw6.connection.onmessage({
    data: JSON.stringify({
      v: 1, id: hello.data.id, type: 'hello-reply', protocol: 1,
      bandDisplay: { twoPage: true, revision: 2 },
      features: ['confirm', 'cancel', 'refresh', 'band_display'],
      dial: { rev: 2, sqStyle: 'squircle_halo', ringCh: 'ev', ringPct: 82 }
    })
  })
  rw6.advance(200)
  const statusReq = rw6.sent.filter(m => m.data && m.data.type === 'status').pop()
  rw6.connection.onmessage({
    data: JSON.stringify({
      v: 1, id: statusReq.data.id, type: 'reply', mode: 'live', status: 'ready',
      vehicleName: '红米测试车',
      vehicle: { totalKm: 410, electricPercent: 82, motion: '已驻车' },
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      dial: { rev: 2, sqStyle: 'squircle_halo', ringCh: 'ev', ringPct: 82 }
    })
  })
  rw6.advance(200)
  assert.equal(rw6.page.squareBandDial.renderStyle, 'squircle_halo')
  assert.equal(rw6.page.squareBandDial.perim.isStadium, false)
  const visible = rw6.renderVisible()
  assert.ok(visible.some(n => n.classes.includes('sb-perim-rect-wrap')))
  assert.equal(visible.some(n => n.classes.includes('sb-perim-cap-wrap')), false)
})
