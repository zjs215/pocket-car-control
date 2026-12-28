const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

function loadSquareBandModule() {
  const ringSrc = readFileSync(path.join(__dirname, '../src/common/circular-ring.js'), 'utf8')
    .replace(/export\s+function\s+/g, 'function ')
  const sbSrc = readFileSync(path.join(__dirname, '../src/common/square-band-dial.js'), 'utf8')
    .replace(/^import\s+.*$/gm, '')
    .replace(/export\s+function\s+/g, 'function ')
  const ctx = {}
  vm.runInNewContext(
    ringSrc + '\n' + sbSrc + '\nthis.__exports = { createDisabledSquareBandSpec, resolveVelaSquareBandSpec, buildVelaSquareHudSlots };',
    ctx
  )
  return ctx.__exports
}

function bootCompiledPage(bundlePath, deviceInfo) {
  const bundleSource = readFileSync(bundlePath, 'utf8').trim().replace(/^export default /, '')
  const sent = []
  const stored = new Map()
  const connection = {
    send(message) { sent.push(message) },
    getReadyState({ success }) { success({ status: 1 }) }
  }
  const storage = {
    get({ key, success, fail }) {
      if (stored.has(key)) success(stored.get(key))
      else if (fail) fail()
      else success('')
    },
    set({ key, value, complete }) {
      stored.set(key, value)
      if (complete) complete()
    }
  }
  const native = {
    '@app-module/system.interconnect': { instance: () => connection },
    '@app-module/system.storage': storage,
    '@app-module/system.device': { getInfo: ({ success }) => success(deviceInfo) },
    '@app-module/system.vibrator': { vibrate() {} },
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
        return {
          tag,
          id: opts.id,
          show: opts.show === undefined ? true : Boolean(evaluate(opts.show)),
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
  return { page, sent, connection, advance }
}

test('resolveVelaSquareBandSpec stays disabled on circular profile or default dial', () => {
  const { resolveVelaSquareBandSpec } = loadSquareBandModule()
  const circleSpec = resolveVelaSquareBandSpec({
    profile: 'circle',
    dial: { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringPct: 82 }
  })
  assert.equal(circleSpec.enabled, false)
  assert.equal(circleSpec.perimeterEnabled, false)

  const defaultSquare = resolveVelaSquareBandSpec({
    profile: 'square',
    dial: {}
  })
  assert.equal(defaultSquare.enabled, false)
  assert.equal(defaultSquare.perimeterEnabled, false)
  assert.equal(defaultSquare.watchMileageClass, '')
  assert.equal(defaultSquare.watchCarClass, '')
})

test('Square Watch resolves squircle_halo + bento_2x2 and dual_rail + hud_dock specs accurately', () => {
  const { resolveVelaSquareBandSpec, buildVelaSquareHudSlots } = loadSquareBandModule()
  const halo = resolveVelaSquareBandSpec({
    profile: 'square',
    lite: false,
    dial: {
      sqStyle: 'squircle_halo',
      sqLayout: 'bento_2x2',
      ringCh: 'ev',
      ringPct: 84,
      ringState: 'charging'
    }
  })
  assert.equal(halo.enabled, true)
  assert.equal(halo.perimeterEnabled, true)
  assert.equal(halo.isHalo, true)
  assert.equal(halo.sqLayout, 'bento_2x2')
  assert.equal(halo.primaryTone, 'charging')
  assert.equal(halo.primaryColor, '#10b981')
  assert.match(halo.haloFrameClass, /sb-halo-charging/)
  assert.match(halo.watchMileageClass, /watch-mileage-sb-halo sb-halo-charging/)
  assert.equal(halo.badgeText, '⚡ 84%')

  const dualHud = resolveVelaSquareBandSpec({
    profile: 'square',
    lite: false,
    dial: {
      sqStyle: 'dual_rail',
      sqLayout: 'hud_dock'
    },
    electricPercent: 78,
    fuelPercent: 61,
    motion: '已驻车'
  })
  assert.equal(dualHud.isDualRail, true)
  assert.equal(dualHud.sqLayout, 'hud_dock')
  assert.equal(dualHud.channel, 'dual')
  assert.equal(dualHud.leftPct, 78)
  assert.equal(dualHud.rightPct, 61)
  assert.equal(dualHud.primaryFillClass, 'sb-fill-ev')
  assert.equal(dualHud.secondaryFillClass, 'sb-fill-fuel')
  assert.equal(dualHud.badgeText, '电78% · 油61%')

  const hudSlots = Array.from(buildVelaSquareHudSlots([
    { id: 'r0', tiles: [{ id: 'lock', displayLabel: '车锁' }, { id: 'climate', displayLabel: '空调' }] },
    { id: 'r1', tiles: [{ id: 'trunk', displayLabel: '后备箱' }, { id: 'find', displayLabel: '寻车' }, { id: 'vent', displayLabel: '窗微开' }] }
  ]))
  assert.equal(hudSlots.length, 4)
  assert.deepEqual(hudSlots.map(s => s.id), ['lock', 'climate', 'trunk', 'find'])
})

test('Narrow-Rect and Capsule Band resolve twin_rail, crown_arc, side_pillar, and fetch carCropHash in compiled runtime', () => {
  const { resolveVelaSquareBandSpec } = loadSquareBandModule()

  const rectSpec = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    dial: {
      bdStyle: 'twin_rail',
      bdCar: 'topdown_aero',
      ringCh: 'dual',
      ringPct: 16,
      ringSubPct: 54,
      ringLow: true
    }
  })
  assert.equal(rectSpec.isDualRail, true)
  assert.equal(rectSpec.primaryTone, 'low')
  assert.equal(rectSpec.secondaryTone, 'fuel')
  assert.equal(rectSpec.flatCarClass, ' flat-car-aero')
  assert.equal(rectSpec.prefersCropCar, false)

  const capsuleSpec = resolveVelaSquareBandSpec({
    profile: 'capsule',
    lite: true,
    dial: {
      bdStyle: 'crown_arc',
      bdCar: 'headlight_crop',
      ringPct: 68,
      ringCh: 'ev'
    }
  })
  assert.equal(capsuleSpec.isCrownArc, true)
  assert.equal(capsuleSpec.showWatchBar, true)
  assert.equal(capsuleSpec.prefersCropCar, true)
  assert.equal(capsuleSpec.scrollCarClass, ' vehicle-image-headlight')
  assert.equal(capsuleSpec.watchCarClass, ' watch-car-headlight')

  const liteSquareFallback = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: true,
    dial: {
      sqStyle: 'squircle_halo',
      ringPct: 6,
      ringLow: true
    }
  })
  assert.equal(liteSquareFallback.isHalo, true)
  assert.equal(liteSquareFallback.primaryTone, 'critical')
  assert.match(liteSquareFallback.watchMileageClass, /sb-halo-critical/)

  const liteBundlePath = path.join(__dirname, '../build-lite/pages/garage/index.js')
  const runtime = bootCompiledPage(liteBundlePath, {
    screenWidth: 192,
    screenHeight: 490,
    screenShape: 'pill-shaped'
  })
  assert.equal(runtime.page.layoutProfile, 'capsule')
  const helloReq = runtime.sent.find(m => m.data && m.data.type === 'hello')
  assert.ok(helloReq)
  runtime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: helloReq.data.id,
      type: 'hello-reply',
      protocol: 1,
      phoneApp: '1.1.2',
      brand: 'GALAXY',
      vehicleId: 'v_starship7',
      features: ['confirm', 'cancel', 'refresh', 'car_image', 'car_image_v1', 'control_icon', 'control_icons', 'compact_execute_ack'],
      dial: {
        rev: 3,
        bdStyle: 'crown_arc',
        bdCar: 'headlight_crop',
        ringCh: 'ev',
        ringPct: 79
      }
    })
  })
  runtime.advance(500)
  const statusReq = runtime.sent.filter(m => m.data && m.data.type === 'status').pop()
  assert.ok(statusReq)
  runtime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: statusReq.data.id,
      type: 'reply',
      mode: 'live',
      status: 'ready',
      brand: 'GALAXY',
      vehicleId: 'v_starship7',
      vehicleName: '星舰7',
      vehicle: {
        totalKm: 824,
        electricPercent: 79,
        motion: '已驻车',
        updatedLabel: '刚刚',
        updatedAt: 1795482900000
      },
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      carImageHash: 'fullcar12345',
      carImageChunks: 34,
      carCropHash: 'cropfront58a',
      carCropChunks: 18,
      dial: {
        rev: 3,
        bdStyle: 'crown_arc',
        bdCar: 'headlight_crop',
        ringCh: 'ev',
        ringPct: 79
      }
    })
  })
  runtime.advance(500)
  const carImgReq = runtime.sent.find(m => m.data && m.data.type === 'car_image')
  assert.ok(carImgReq, 'expected car_image chunk request')
  assert.equal(carImgReq.data.hash, 'cropfront58a')
  assert.equal(runtime.page.carImageCacheKey(), 'GALAXY#v_starship7:crop')
  assert.equal(runtime.page.squareBandDial.isCrownArc, true)
  assert.equal(runtime.page.squareBandDial.scrollCarClass, ' vehicle-image-headlight')
})

test('Vela Standard and Lite templates mount non-clickable Child 0 square/band perimeter underlays and obey Lite CSS guards', () => {
  const indexUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const liteUx = readFileSync(path.join(__dirname, '../src/pages/garage/lite.ux'), 'utf8')
  const baseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')
  const garagePage = readFileSync(path.join(__dirname, '../src/common/garage-page.js'), 'utf8')

  const flatStackIdx = indexUx.indexOf('<stack class="flat-stage-stack">')
  const flatUnderlayIdx = indexUx.indexOf('<stack class="sb-flat-underlay" show="{{ squareBandDial.perimeterEnabled }}">')
  const flatBodyIdx = indexUx.indexOf('<div class="{{ \'flat-stage-body\'')
  assert.ok(flatStackIdx > 0 && flatUnderlayIdx > flatStackIdx && flatBodyIdx > flatUnderlayIdx)
  assert.match(indexUx, /isSquareHudLayout/)
  assert.match(indexUx, /isSquareBentoLayout/)

  assert.match(garagePage, /reply\.carCropHash/)
  assert.match(garagePage, /reply\.carCropChunks/)
  assert.match(garagePage, /prefersCropCarImage/)

  const styleBlock = liteUx.slice(liteUx.indexOf('<style>') + '<style>'.length).trimStart()
  assert.ok(styleBlock.startsWith("@import '../../common/garage-base.css';"))
  assert.equal(/focusable=|enableswipe=|position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:|background-color:\s*\{\{/.test(liteUx), false)
  assert.equal(/circleSingleShell|round-dial|\.round-|-circle/.test(liteUx), false)
  assert.equal(/position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:/.test(baseCss), false)
})
