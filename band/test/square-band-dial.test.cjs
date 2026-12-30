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
    ringSrc + '\n' + sbSrc + '\nthis.__exports = { resolveCapsuleStadiumSpanPx, resolveRectCornerDiameterPx, computePerimeterRingSegments, createDisabledSquareBandSpec, resolveVelaSquareBandSpec, buildVelaSquareHudSlots };',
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
        const rawAttrs = opts.attrs || {}
        const attrs = {}
        for (const [k, v] of Object.entries(rawAttrs)) attrs[k] = evaluate(v)
        return {
          tag,
          id: opts.id,
          show: opts.show === undefined ? true : Boolean(evaluate(opts.show)),
          attrs,
          percent: opts.percent !== undefined ? evaluate(opts.percent) : attrs.percent,
          type: opts.type !== undefined ? evaluate(opts.type) : attrs.type,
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

test('Narrow-Rect and Capsule Band isolate rectStyle/capStyle, render curved <progress type="arc"> crown skyline arcs, and split Electric + Fuel dual energy', () => {
  const { resolveVelaSquareBandSpec } = loadSquareBandModule()

  // 1. Form-factor isolation: simultaneous rectStyle/rectCar and capStyle/capCar never cross-contaminate
  const mixedDial = {
    rectStyle: 'twin_rail',
    rectCar: 'topdown_aero',
    capStyle: 'crown_arc',
    capCar: 'headlight_crop',
    bdStyle: 'crown_arc',
    bdCar: 'headlight_crop',
    ringCh: 'dual',
    ringPct: 16,
    ringSubPct: 54,
    ringLow: true
  }
  const rectSpec = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    dial: mixedDial
  })
  assert.equal(rectSpec.bdStyle, 'twin_rail')
  assert.equal(rectSpec.bdCar, 'topdown_aero')
  assert.equal(rectSpec.isDualRail, true)
  assert.equal(rectSpec.isCrownArc, false)
  assert.equal(rectSpec.primaryTone, 'low')
  assert.equal(rectSpec.secondaryTone, 'fuel')
  assert.equal(rectSpec.flatCarClass, ' flat-car-aero')
  assert.equal(rectSpec.prefersCropCar, false)

  const capsuleFromMixed = resolveVelaSquareBandSpec({
    profile: 'capsule',
    lite: true,
    dial: mixedDial
  })
  assert.equal(capsuleFromMixed.bdStyle, 'crown_arc')
  assert.equal(capsuleFromMixed.bdCar, 'headlight_crop')
  assert.equal(capsuleFromMixed.isCrownArc, true)
  assert.equal(capsuleFromMixed.showWatchBar, false)
  assert.equal(capsuleFromMixed.isDualChannel, true)
  assert.equal(capsuleFromMixed.crownDualShow, true)
  assert.equal(capsuleFromMixed.crownSingleShow, false)
  assert.equal(capsuleFromMixed.crownTopShow, true)
  assert.equal(capsuleFromMixed.crownBottomShow, true)
  assert.equal(capsuleFromMixed.crownTopShapeClass, 'sb-crown-cap-top')
  assert.equal(capsuleFromMixed.crownBottomShapeClass, 'sb-crown-cap-bottom')
  assert.equal(capsuleFromMixed.prefersCropCar, true)
  assert.equal(capsuleFromMixed.scrollCarClass, ' vehicle-image-headlight')
  assert.equal(capsuleFromMixed.watchCarClass, ' watch-car-headlight')
  assert.equal(capsuleFromMixed.badgeText, '⚠ 电16% · 油54%')

  // 2. Crown arc & side pillar auto-resolve Electric + Fuel dual energy on PHEV/EREV, while honoring explicit single metric
  const rectDualCrown = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    dial: {
      rectStyle: 'crown_arc',
      rectCar: 'standard'
    },
    electricPercent: 84,
    fuelPercent: 62,
    motion: '已驻车'
  })
  assert.equal(rectDualCrown.isCrownArc, true)
  assert.equal(rectDualCrown.channel, 'dual')
  assert.equal(rectDualCrown.isDualChannel, true)
  assert.equal(rectDualCrown.crownTopShow, true)
  assert.equal(rectDualCrown.crownBottomShow, true)
  assert.equal(rectDualCrown.crownTopShapeClass, 'sb-crown-rect-top')
  assert.equal(rectDualCrown.crownBottomShapeClass, 'sb-crown-rect-bottom')
  assert.equal(rectDualCrown.leftPct, 84)
  assert.equal(rectDualCrown.rightPct, 62)
  assert.equal(rectDualCrown.primaryColor, '#34d399')
  assert.equal(rectDualCrown.secondaryColor, '#38bdf8')
  assert.equal(rectDualCrown.badgeText, '电84% · 油62%')
  assert.equal(rectDualCrown.badgePrimaryText, '电 84%')
  assert.equal(rectDualCrown.badgeSecondaryText, '')
  assert.equal(rectDualCrown.badgeBottomText, '油 62%')
  assert.equal(rectDualCrown.badgePrimaryClass, 'sb-pill-ev')
  assert.equal(rectDualCrown.badgeBottomClass, 'sb-pill-fuel')

  // Single-page mode (twoPage: false) strictly suppresses square/band outer perimeter gauges
  const singlePageSuppressed = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    twoPage: false,
    dial: {
      rectStyle: 'perimeter_ring',
      rectCar: 'topdown_aero',
      ringCh: 'dual',
      ringPct: 58,
      ringSubPct: 88
    },
    electricPercent: 58,
    fuelPercent: 88
  })
  assert.equal(singlePageSuppressed.perimeterEnabled, false)
  assert.equal(singlePageSuppressed.isPerimeterRing, false)
  assert.equal(singlePageSuppressed.badgePrimaryText, '')
  assert.equal(singlePageSuppressed.badgeBottomText, '')

  const rectExplicitFuelCrown = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    dial: {
      rectStyle: 'crown_arc',
      ringMetric: 'fuel_pct'
    },
    electricPercent: 84,
    fuelPercent: 62,
    motion: '已驻车'
  })
  assert.equal(rectExplicitFuelCrown.channel, 'fuel')
  assert.equal(rectExplicitFuelCrown.isDualChannel, false)
  assert.equal(rectExplicitFuelCrown.crownTopShow, true)
  assert.equal(rectExplicitFuelCrown.crownBottomShow, false)
  assert.equal(rectExplicitFuelCrown.primaryPct, 62)
  assert.equal(rectExplicitFuelCrown.primaryColor, '#38bdf8')
  assert.equal(rectExplicitFuelCrown.badgeText, '62%')
  assert.equal(rectExplicitFuelCrown.badgePrimaryText, '油 62%')
  assert.equal(rectExplicitFuelCrown.badgeSecondaryText, '')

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

  // 3. Compiled Lite Narrow-Rect Two-Page runtime renders split Top Electric + Bottom Fuel crown skyline arcs,
  // top electric pill + bottom fuel pill, and carCropHash, while Single-Page scroll suppresses outer gauges
  const liteBundlePath = path.join(__dirname, '../build-lite/pages/garage/index.js')
  const runtime = bootCompiledPage(liteBundlePath, {
    screenWidth: 336,
    screenHeight: 480,
    screenShape: 'rect'
  })
  assert.equal(runtime.page.layoutProfile, 'rect')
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
      bandDisplay: { twoPage: true, revision: 3 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image', 'car_image_v1', 'control_icon', 'control_icons', 'compact_execute_ack'],
      dial: {
        rev: 3,
        rectStyle: 'crown_arc',
        rectCar: 'headlight_crop',
        capStyle: 'twin_rail',
        capCar: 'standard',
        ringCh: 'dual',
        ringPct: 79,
        ringSubPct: 61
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
        electricKm: 135,
        electricPercent: 79,
        fuelKm: 689,
        fuelPercent: 61,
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
        rectStyle: 'crown_arc',
        rectCar: 'headlight_crop',
        capStyle: 'twin_rail',
        capCar: 'standard',
        ringCh: 'dual',
        ringPct: 79,
        ringSubPct: 61
      }
    })
  })
  runtime.advance(500)
  assert.equal(runtime.page.useTwoPageShell, true)
  const carImgReq = runtime.sent.find(m => m.data && m.data.type === 'car_image')
  assert.ok(carImgReq, 'expected car_image chunk request')
  assert.equal(carImgReq.data.hash, 'cropfront58a')
  assert.equal(runtime.page.carImageCacheKey(), 'GALAXY#v_starship7:crop')
  assert.equal(runtime.page.squareBandDial.isCrownArc, true)
  assert.equal(runtime.page.squareBandDial.isDualChannel, true)
  assert.equal(runtime.page.squareBandDial.watchCarClass, ' watch-car-headlight')

  const liteTwoPageVisible = runtime.renderVisible()
  const liteTwoPageArcs = liteTwoPageVisible.filter(n => n.tag === 'progress')
  assert.equal(liteTwoPageArcs.length, 2, 'PHEV two-page crown_arc must mount Top Electric + Bottom Fuel <progress type="arc"> nodes')
  assert.ok(liteTwoPageArcs[0].classes.includes('sb-crown-rect-top'))
  assert.ok(liteTwoPageArcs[1].classes.includes('sb-crown-rect-bottom'))
  assert.equal(Number(liteTwoPageArcs[0].percent), 79)
  assert.equal(Number(liteTwoPageArcs[1].percent), 61)
  assert.ok(liteTwoPageVisible.some(n => n.classes.includes('sb-watch-badge-pill')))
  assert.ok(liteTwoPageVisible.some(n => n.classes.includes('sb-watch-bottom-badge-pill')))
  assert.ok(liteTwoPageVisible.some(n => n.text === '电 79%' && n.classes.includes('sb-pill-ev')))
  assert.ok(liteTwoPageVisible.some(n => n.text === '油 61%' && n.classes.includes('sb-pill-fuel')))

  // Switching Lite Narrow-Rect to Single-Page (twoPage: false) immediately suppresses all outer gauges
  runtime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: 'cfg_single',
      type: 'config',
      brand: 'GALAXY',
      bandDisplay: { twoPage: false, revision: 4 },
      dial: {
        rev: 4,
        rectStyle: 'crown_arc',
        ringCh: 'dual',
        ringPct: 79,
        ringSubPct: 61
      }
    })
  })
  runtime.advance(100)
  assert.equal(runtime.page.useTwoPageShell, false)
  assert.equal(runtime.page.squareBandDial.perimeterEnabled, false)
  assert.equal(runtime.renderVisible().filter(n => n.tag === 'progress').length, 0)

  // 4. Compiled Standard Narrow-Rect two-page shell mounts curved <progress type="arc"> crown skyline arcs at Child 0 below watchSwiper
  const fullBundlePath = path.join(__dirname, '../build/pages/garage/index.js')
  const rectRuntime = bootCompiledPage(
    fullBundlePath,
    { screenWidth: 336, screenHeight: 480, screenShape: 'rect' },
    { 'tall-two-page': 'on' }
  )
  assert.equal(rectRuntime.page.layoutProfile, 'rect')
  const rectHello = rectRuntime.sent.find(m => m.data && m.data.type === 'hello')
  rectRuntime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: rectHello.data.id,
      type: 'hello-reply',
      protocol: 1,
      phoneApp: '1.1.2',
      brand: 'GALAXY',
      vehicleId: 'v_starship7',
      bandDisplay: { twoPage: true, revision: 2 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image', 'car_image_v1'],
      dial: {
        rev: 4,
        rectStyle: 'crown_arc',
        rectCar: 'topdown_aero',
        capStyle: 'side_pillar',
        capCar: 'standard',
        ringCh: 'dual',
        ringPct: 84,
        ringSubPct: 62
      }
    })
  })
  rectRuntime.advance(300)
  const rectStatus = rectRuntime.sent.filter(m => m.data && m.data.type === 'status').pop()
  rectRuntime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: rectStatus.data.id,
      type: 'reply',
      mode: 'live',
      status: 'ready',
      brand: 'GALAXY',
      vehicleId: 'v_starship7',
      vehicleName: '星舰7',
      vehicle: {
        totalKm: 824,
        electricKm: 145,
        electricPercent: 84,
        fuelKm: 679,
        fuelPercent: 62,
        motion: '已插枪',
        updatedLabel: '刚刚',
        updatedAt: 1795483000000
      },
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      dial: {
        rev: 4,
        rectStyle: 'crown_arc',
        rectCar: 'topdown_aero',
        capStyle: 'side_pillar',
        capCar: 'standard',
        ringCh: 'dual',
        ringPct: 84,
        ringSubPct: 62,
        ringState: 'charging'
      }
    })
  })
  rectRuntime.advance(300)
  assert.equal(rectRuntime.page.useTwoPageShell, true)
  // Even when daytime photo theme is active at 09:12 AM, two-page Page 0 keeps high-contrast dark track & vivid colors
  rectRuntime.page.themeDay = true
  assert.equal(rectRuntime.page.squareBandDial.trackColor, '#192b40')
  assert.equal(rectRuntime.page.squareBandDial.secondaryColor, '#38bdf8')

  const rectVisible = rectRuntime.renderVisible()
  const rectArcs = rectVisible.filter(n => n.tag === 'progress')
  assert.equal(rectArcs.length, 2, 'PHEV narrow-rect crown_arc must mount Top Electric + Bottom Fuel <progress type="arc"> nodes')
  assert.ok(rectArcs[0].classes.includes('sb-crown-rect-top'))
  assert.ok(rectArcs[1].classes.includes('sb-crown-rect-bottom'))
  assert.equal(Number(rectArcs[0].percent), 84)
  assert.equal(Number(rectArcs[1].percent), 62)
  // Vehicle title is centered inside heroHeader (never stuck at top-left watch-model-top-left colliding with top arc)
  assert.equal(rectVisible.some(n => n.classes.includes('watch-model-top-left')), false)
  assert.ok(rectVisible.some(n => n.classes.includes('watch-connection-row-sb-center')))
  assert.ok(rectVisible.some(n => n.text === '星舰7' && n.classes.includes('watch-model-tall')))
  assert.ok(rectVisible.some(n => n.classes.includes('sb-watch-badge-pill')))
  assert.ok(rectVisible.some(n => n.classes.includes('sb-watch-bottom-badge-pill')))
  assert.ok(rectVisible.some(n => n.text === '⚡ 电 84%' && n.classes.includes('sb-pill-ev')))
  assert.ok(rectVisible.some(n => n.text === '油 62%' && n.classes.includes('sb-pill-fuel')))
  assert.ok(rectVisible.some(n => n.classes.includes('watch-home-footer-sb-arc')))

  // Switching Standard Narrow-Rect to Single-Page (flatSingleShell, twoPage: false) hides outer gauges completely
  rectRuntime.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: 'cfg_rect_single',
      type: 'config',
      brand: 'GALAXY',
      bandDisplay: { twoPage: false, revision: 5 },
      dial: {
        rev: 5,
        rectStyle: 'perimeter_ring',
        ringCh: 'dual',
        ringPct: 84,
        ringSubPct: 62
      }
    })
  })
  rectRuntime.advance(100)
  assert.equal(rectRuntime.page.useTwoPageShell, false)
  assert.equal(rectRuntime.page.showFlatSingle, true)
  assert.equal(rectRuntime.page.squareBandDial.perimeterEnabled, false)
  assert.equal(rectRuntime.renderVisible().filter(n => n.tag === 'progress').length, 0)
})

test('Vela Standard and Lite templates mount non-clickable Child 0 square/band perimeter underlays and obey Lite CSS guards', () => {
  const indexUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const liteUx = readFileSync(path.join(__dirname, '../src/pages/garage/lite.ux'), 'utf8')
  const baseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')
  const garagePage = readFileSync(path.join(__dirname, '../src/common/garage-page.js'), 'utf8')

  // Single-page templates (homeScroll & flatSingleShell) never mount outer perimeter underlays
  assert.equal(indexUx.includes('sb-range-underlay'), false)
  assert.equal(indexUx.includes('sb-flat-underlay'), false)
  assert.equal(liteUx.includes('sb-range-underlay'), false)
  assert.match(indexUx, /isSquareHudLayout/)
  assert.match(indexUx, /isSquareBentoLayout/)

  // CSS cascade guard: .watch-connection-row-sb-center and .watch-mileage-sb-crown/.watch-mileage-sb-inset
  // must be declared AFTER .watch-connection-row/.watch-connection-row-rect and .watch-mileage-page-tall in both index.ux and lite.ux
  for (const [label, src] of [['index.ux', indexUx], ['lite.ux', liteUx]]) {
    const styleSection = src.slice(src.indexOf('<style>'))
    const baseConnIdx = styleSection.lastIndexOf('.watch-connection-row {')
    const rectConnIdx = styleSection.lastIndexOf('.watch-connection-row-rect {')
    const centerConnIdx = styleSection.lastIndexOf('.watch-connection-row-sb-center {')
    assert.ok(baseConnIdx > 0 && rectConnIdx > baseConnIdx && centerConnIdx > rectConnIdx,
      label + ' must declare .watch-connection-row-sb-center after .watch-connection-row and .watch-connection-row-rect')

    const tallPageIdx = styleSection.lastIndexOf('.watch-mileage-page-tall {')
    const crownPageIdx = styleSection.lastIndexOf('.watch-mileage-sb-crown {')
    const insetPageIdx = styleSection.lastIndexOf('.watch-mileage-sb-inset {')
    assert.ok(tallPageIdx > 0 && crownPageIdx > tallPageIdx && insetPageIdx > tallPageIdx,
      label + ' must declare .watch-mileage-sb-crown and .watch-mileage-sb-inset after .watch-mileage-page-tall')
  }

  // Verify zero legacy straight horizontal crown bars remain in templates, and twin rails are thickened (>= 12px)
  assert.equal(/sb-watch-bar-row|sb-flat-crown-track|sb-scroll-crown/.test(indexUx), false)
  assert.equal(/sb-watch-bar-row|sb-flat-crown-track|sb-scroll-crown/.test(liteUx), false)
  assert.match(baseCss, /\.sb-watch-rail-track\s*\{[^}]*width:\s*12px;/s)
  assert.match(baseCss, /\.sb-crown-rect-top\s*\{[^}]*start-angle:\s*306deg;[^}]*total-angle:\s*108deg;/s)
  assert.match(baseCss, /\.sb-crown-rect-bottom\s*\{[^}]*start-angle:\s*234deg;[^}]*total-angle:\s*-108deg;/s)

  assert.match(garagePage, /reply\.carCropHash/)
  assert.match(garagePage, /reply\.carCropChunks/)
  assert.match(garagePage, /prefersCropCarImage/)

  const styleBlock = liteUx.slice(liteUx.indexOf('<style>') + '<style>'.length).trimStart()
  assert.ok(styleBlock.startsWith("@import '../../common/garage-base.css';"))
  assert.equal(/focusable=|enableswipe=|position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:|background-color:\s*\{\{/.test(liteUx), false)
  assert.equal(/circleSingleShell|round-dial|\.round-|-circle/.test(liteUx), false)
  assert.equal(/position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:/.test(baseCss), false)
})

test('Outer perimeter progress ring supports Square (squircle_halo), Narrow-Rect (perimeter_ring), and Capsule Stadium (perimeter_ring) in single-360 and PHEV dual C-ring modes', () => {
  const { computePerimeterRingSegments, resolveVelaSquareBandSpec } = loadSquareBandModule()

  // 1. Single-channel 360-deg clockwise rounded-rect at 50%: entire right half filled, left half 0%
  const cw50 = computePerimeterRingSegments({
    stadium: false,
    isDual: false,
    primaryPct: 50
  })
  assert.equal(cw50.isStadium, false)
  assert.equal(cw50.hasHorizBars, true)
  assert.equal(cw50.topRightPct, 100)
  assert.equal(cw50.cornerTrPct, 100)
  assert.equal(cw50.rightEdgePct, 100)
  assert.equal(cw50.cornerBrPct, 100)
  assert.equal(cw50.bottomRightPct, 100)
  assert.equal(cw50.bottomLeftPct, 0)
  assert.equal(cw50.leftEdgePct, 0)
  assert.equal(cw50.topLeftPct, 0)

  // 2. Square Watch squircle_halo on PHEV (电 58% · 油 88%): Left Electric C-ring + Right Fuel C-ring
  const sqDualHalo = resolveVelaSquareBandSpec({
    profile: 'square',
    lite: false,
    dial: { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2' },
    electricPercent: 58,
    fuelPercent: 88,
    motion: '已驻车'
  })
  assert.equal(sqDualHalo.isHalo, true)
  assert.equal(sqDualHalo.isPerimeterRing, true)
  assert.equal(sqDualHalo.isDualChannel, true)
  assert.equal(sqDualHalo.perim.isDual, true)
  assert.equal(sqDualHalo.perim.bottomLeftPct, 100)
  assert.equal(sqDualHalo.perim.cornerBlPct, 100)
  assert.ok(sqDualHalo.perim.leftEdgePct > 40 && sqDualHalo.perim.leftEdgePct < 90)
  assert.equal(sqDualHalo.perim.cornerTlPct, 0)
  assert.equal(sqDualHalo.perim.bottomRightPct, 100)
  assert.equal(sqDualHalo.perim.cornerBrPct, 100)
  assert.equal(sqDualHalo.perim.rightEdgePct, 100)
  assert.equal(sqDualHalo.perim.cornerTrPct, 100)
  assert.ok(sqDualHalo.perim.topRightPct > 0)
  assert.equal(sqDualHalo.badgePrimaryText, '电 58%')
  assert.equal(sqDualHalo.badgeSecondaryText, '油 88%')

  // 3. Narrow-Rect Band perimeter_ring + Capsule Stadium perimeter_ring (180-deg top/bottom domes + vertical rails)
  const rectPerim = resolveVelaSquareBandSpec({
    profile: 'rect',
    lite: false,
    dial: { rectStyle: 'perimeter_ring', capStyle: 'crown_arc', ringCh: 'dual', ringPct: 58, ringSubPct: 88 }
  })
  assert.equal(rectPerim.isPerimeterRing, true)
  assert.equal(rectPerim.perim.isStadium, false)
  assert.equal(rectPerim.perim.hasHorizBars, true)
  assert.equal(rectPerim.perim.trArcClass, 'sb-parc-tr-ccw')

  const capStadium = resolveVelaSquareBandSpec({
    profile: 'capsule',
    lite: true,
    dial: { rectStyle: 'twin_rail', capStyle: 'perimeter_ring', capCar: 'headlight_crop', ringCh: 'dual', ringPct: 58, ringSubPct: 88 }
  })
  assert.equal(capStadium.isPerimeterRing, true)
  assert.equal(capStadium.perim.isStadium, true)
  assert.equal(capStadium.perim.hasHorizBars, false)
  assert.equal(capStadium.perim.tlArcClass, 'sb-parc-cap-tl-dual')
  assert.equal(capStadium.perim.trArcClass, 'sb-parc-cap-tr-dual')
  assert.equal(capStadium.perim.blArcClass, 'sb-parc-cap-bl-dual')
  assert.equal(capStadium.perim.brArcClass, 'sb-parc-cap-br-dual')
  assert.equal(capStadium.cardPerim.hasHorizBars, true)

  // 4. Boot compiled Standard Capsule Two-Page runtime with perimeter_ring and verify 4 stadium dome arcs mount cleanly
  const fullBundlePath = path.join(__dirname, '../build/pages/garage/index.js')
  const capTwoPage = bootCompiledPage(
    fullBundlePath,
    { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' },
    { 'tall-two-page': 'on' }
  )
  const capHello = capTwoPage.sent.find(m => m.data && m.data.type === 'hello')
  capTwoPage.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: capHello.data.id,
      type: 'hello-reply',
      protocol: 1,
      phoneApp: '1.1.2',
      brand: 'GALAXY',
      vehicleId: 'v_yao8',
      bandDisplay: { twoPage: true, revision: 2 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image', 'car_image_v1'],
      dial: {
        rev: 6,
        capStyle: 'perimeter_ring',
        capCar: 'headlight_crop',
        ringCh: 'dual',
        ringPct: 58,
        ringSubPct: 88
      }
    })
  })
  capTwoPage.advance(300)
  const capStatus = capTwoPage.sent.filter(m => m.data && m.data.type === 'status').pop()
  capTwoPage.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: capStatus.data.id,
      type: 'reply',
      mode: 'live',
      status: 'ready',
      brand: 'GALAXY',
      vehicleId: 'v_yao8',
      vehicleName: '星耀8',
      vehicle: {
        totalKm: 1303,
        electricPercent: 58,
        fuelPercent: 88,
        motion: '已驻车',
        updatedLabel: '刚刚',
        updatedAt: 1795482900000
      },
      mapped: ['lock', 'find', 'climate', 'trunk'],
      available: ['lock', 'find', 'climate', 'trunk'],
      dial: {
        rev: 6,
        capStyle: 'perimeter_ring',
        capCar: 'headlight_crop',
        ringCh: 'dual',
        ringPct: 58,
        ringSubPct: 88
      }
    })
  })
  capTwoPage.advance(300)
  const visibleNodes = capTwoPage.renderVisible()
  const stadiumArcs = visibleNodes.filter(n => n.tag === 'progress' && n.classes.includes('sb-parc-cap'))
  assert.equal(stadiumArcs.length, 4, 'Capsule two-page perimeter_ring must mount 4 semicircular dome quadrant arcs')
  assert.ok(visibleNodes.some(n => n.classes.includes('sb-perim-cap-vbars-row')))

  // 5. Boot compiled Lite Capsule Two-Page runtime (Xiaomi Smart Band 9 NFC 192x490) with perimeter_ring + headlight_crop
  const liteBundlePath = path.join(__dirname, '../build-lite/pages/garage/index.js')
  const liteCap = bootCompiledPage(
    liteBundlePath,
    { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' }
  )
  assert.equal(liteCap.page.layoutProfile, 'capsule')
  assert.equal(liteCap.page.useTwoPageShell, false)
  const liteCapHello = liteCap.sent.find(m => m.data && m.data.type === 'hello')
  assert.equal(liteCapHello.data.lite, true)
  assert.equal(liteCapHello.data.screen, 'capsule')
  liteCap.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: liteCapHello.data.id,
      type: 'hello-reply',
      protocol: 1,
      phoneApp: '1.1.5',
      brand: 'MG',
      vehicleId: 'v_mg07',
      bandDisplay: { twoPage: true, revision: 3 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image', 'car_image_v1'],
      dial: {
        rev: 3,
        capStyle: 'perimeter_ring',
        capCar: 'headlight_crop',
        ringCh: 'ev',
        ringPct: 41
      }
    })
  })
  liteCap.advance(300)
  const liteCapStatus = liteCap.sent.filter(m => m.data && m.data.type === 'status').pop()
  liteCap.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: liteCapStatus.data.id,
      type: 'reply',
      mode: 'live',
      status: 'ready',
      brand: 'MG',
      vehicleId: 'v_mg07',
      vehicleName: 'MG 07',
      vehicle: {
        totalKm: 174,
        electricPercent: 41,
        motion: '已驻车',
        updatedLabel: '刚刚',
        updatedAt: 1795483100000
      },
      mapped: ['lock', 'trunk', 'climate', 'find'],
      available: ['lock', 'trunk', 'climate', 'find'],
      carImageHash: 'mg07full',
      carImageChunks: 20,
      carCropHash: 'mg07crop',
      carCropChunks: 12,
      dial: {
        rev: 3,
        capStyle: 'perimeter_ring',
        capCar: 'headlight_crop',
        ringCh: 'ev',
        ringPct: 41
      }
    })
  })
  liteCap.advance(300)
  assert.equal(liteCap.page.useTwoPageShell, true)
  assert.equal(liteCap.page.squareBandDial.isPerimeterRing, true)
  const liteCapImgReq = liteCap.sent.find(m => m.data && m.data.type === 'car_image')
  assert.ok(liteCapImgReq, 'Lite capsule headlight_crop must request carCropHash')
  assert.equal(liteCapImgReq.data.hash, 'mg07crop')

  const liteCapVisible = liteCap.renderVisible()
  const liteStadiumArcs = liteCapVisible.filter(n => n.tag === 'progress' && n.classes.includes('sb-parc-cap'))
  assert.equal(liteStadiumArcs.length, 4, 'Lite capsule two-page perimeter_ring must mount 4 semicircular dome quadrant arcs')
  assert.ok(liteCapVisible.some(n => n.classes.includes('sb-perim-cap-vbars-row')))
  assert.ok(liteCapVisible.some(n => n.classes.includes('watch-connection-row-sb-center')))
  assert.ok(liteCapVisible.some(n => n.text === 'MG 07' && n.classes.includes('watch-model-capsule')))
  assert.ok(liteCapVisible.some(n => n.text === '电 41%' && n.classes.includes('sb-pill-ev')))
  assert.equal(liteCapVisible.filter(n => n.classes.includes('watch-cell-capsule')).length, 4)

  // Switching Lite Capsule back to Single-Page (twoPage: false) hides outer perimeter gauges cleanly
  liteCap.connection.onmessage({
    data: JSON.stringify({
      v: 1,
      id: 'cfg_cap_single',
      type: 'config',
      brand: 'MG',
      bandDisplay: { twoPage: false, revision: 4 },
      dial: {
        rev: 4,
        capStyle: 'perimeter_ring',
        ringCh: 'ev',
        ringPct: 41
      }
    })
  })
  liteCap.advance(100)
  assert.equal(liteCap.page.useTwoPageShell, false)
  assert.equal(liteCap.page.squareBandDial.perimeterEnabled, false)
  assert.equal(liteCap.renderVisible().filter(n => n.tag === 'progress').length, 0)
})

test('Capsule and Narrow-Rect perimeter rings eliminate right-side 2px arc-to-rail step and 1px tangent seam gap across 192/212/336/390/432 displays', () => {
  const {
    resolveCapsuleStadiumSpanPx,
    resolveRectCornerDiameterPx,
    resolveVelaSquareBandSpec
  } = loadSquareBandModule()

  // 1. Even physical pixel diameter parity across all real Xiaomi Vela capsule screens (Mi Band 9 192x490, Band 10/11 212x520, 336 baseline)
  const capsuleScreens = [
    { sw: 192, expectedSpan: 322 },
    { sw: 212, expectedSpan: 324 },
    { sw: 336, expectedSpan: 322 }
  ]
  for (const { sw, expectedSpan } of capsuleScreens) {
    const span = resolveCapsuleStadiumSpanPx(sw)
    assert.equal(span, expectedSpan)
    const vbarPad = (span * 0.5) - 2
    for (const scaleFn of [x => Math.round((x * sw) / 336), x => Math.floor((x * sw) / 336)]) {
      const boxPhys = scaleFn(span)
      const lvArcDiamPhys = 2 * Math.floor(boxPhys / 2)
      assert.equal(boxPhys, lvArcDiamPhys, `sw=${sw} must keep 0px right-edge delta between vbars box (${boxPhys}) and lv_arc diameter (${lvArcDiamPhys})`)
      const cyPhys = Math.floor(boxPhys / 2)
      const vbarStartPhys = scaleFn(vbarPad)
      assert.ok(cyPhys - vbarStartPhys >= 1 && cyPhys - vbarStartPhys <= 3,
        `sw=${sw} must keep 1..3px tangent overlap at dome-to-rail junction (cy=${cyPhys}, vbarStart=${vbarStartPhys})`)
    }
  }

  // 2. Even physical corner arc diameter & positive tangent overlap across Narrow-Rect / Square screens (336, 390, 432)
  const rectScreens = [
    { sw: 336, expectedD: 88 },
    { sw: 390, expectedD: 88 },
    { sw: 432, expectedD: 84 }
  ]
  for (const { sw, expectedD } of rectScreens) {
    const d = resolveRectCornerDiameterPx(sw)
    assert.equal(d, expectedD)
    const barPad = (d * 0.5) - 2
    for (const scaleFn of [x => Math.round((x * sw) / 336), x => Math.floor((x * sw) / 336)]) {
      const dPhys = scaleFn(d)
      const lvArcD = 2 * Math.floor(dPhys / 2)
      assert.equal(dPhys, lvArcD, `sw=${sw} corner arc box (${dPhys}) must match lv_arc even diameter (${lvArcD})`)
      const rPhys = Math.floor(dPhys / 2)
      const barStartPhys = scaleFn(barPad)
      assert.ok(rPhys - barStartPhys >= 1 && rPhys - barStartPhys <= 3,
        `sw=${sw} corner junction must keep 1..3px tangent overlap (r=${rPhys}, barStart=${barStartPhys})`)
    }
  }

  // 3. Verify compiled bytecode rule ordering & z-order (arcs above straight rails) on both Standard and Lite bundles
  for (const rel of ['../build/pages/garage/index.js', '../build-lite/pages/garage/index.js']) {
    const src = readFileSync(path.join(__dirname, rel), 'utf8').trim().replace(/^export default /, '')
    const rt = { $translateStyle$: v => v, $app_require$: () => ({}) }
    const exp = {}
    vm.runInNewContext('(' + src + ')', rt)(rt, rt, rt, exp, null)
    const comp = {}
    exp.entry(comp)
    const idxOf = name => comp.default.style.findIndex(entry => entry[0] && entry[0][0] && entry[0][0][1] === name)
    assert.ok(idxOf('sb-cap-dome-324') > idxOf('sb-perim-cap-dome'), rel + ' must keep sb-cap-dome-324 after sb-perim-cap-dome')
    assert.ok(idxOf('sb-parc-cap-324') > idxOf('sb-parc-cap'), rel + ' must keep sb-parc-cap-324 after sb-parc-cap')
    assert.ok(idxOf('sb-cap-vbars-324') > idxOf('sb-perim-cap-vbars-row'), rel + ' must keep sb-cap-vbars-324 after sb-perim-cap-vbars-row')
    assert.ok(idxOf('sb-parc-84') > idxOf('sb-parc'), rel + ' must keep sb-parc-84 after sb-parc')
    if (rel.includes('../build/')) {
      assert.ok(idxOf('round-ring-underlay-sb') > idxOf('round-ring-underlay'),
        'Standard bundle must declare round-ring-underlay-sb after round-ring-underlay to strip extra 4px padding on non-round bands')
    }
  }

  // 4. Runtime verification on Band 9 (192x490) vs Band 10 (212x520) Lite & Standard bundles
  const liteBundlePath = path.join(__dirname, '../build-lite/pages/garage/index.js')
  const fullBundlePath = path.join(__dirname, '../build/pages/garage/index.js')

  const band9Lite = bootCompiledPage(liteBundlePath, { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' })
  assert.equal(band9Lite.page.deviceScreenWidth, 192)
  const b9Hello = band9Lite.sent.find(m => m.data && m.data.type === 'hello')
  band9Lite.connection.onmessage({
    data: JSON.stringify({
      v: 1, id: b9Hello.data.id, type: 'hello-reply', protocol: 1,
      bandDisplay: { twoPage: true, revision: 1 },
      dial: { rev: 1, capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 41 }
    })
  })
  band9Lite.advance(200)
  assert.equal(band9Lite.page.squareBandDial.perim.capSpanPx, 322)
  const b9Visible = band9Lite.renderVisible()
  const b9CapWrap = b9Visible.find(n => n.classes.includes('sb-perim-cap-wrap'))
  assert.ok(b9CapWrap)
  const b9WrapChildren = b9CapWrap.children.flat(Infinity).filter(Boolean)
  assert.ok(b9WrapChildren[0].classes.includes('sb-perim-cap-vbars-center'), 'Vertical rails must sit underneath semicircular arcs')
  assert.ok(b9WrapChildren[1].classes.includes('sb-perim-cap-col'), 'Semicircular arcs must render on top of tangent overlap seam')

  const band10Full = bootCompiledPage(
    fullBundlePath,
    { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' },
    { 'tall-two-page': 'on' }
  )
  assert.equal(band10Full.page.deviceScreenWidth, 212)
  const b10Hello = band10Full.sent.find(m => m.data && m.data.type === 'hello')
  band10Full.connection.onmessage({
    data: JSON.stringify({
      v: 1, id: b10Hello.data.id, type: 'hello-reply', protocol: 1,
      bandDisplay: { twoPage: true, revision: 2 },
      features: ['confirm', 'cancel', 'refresh', 'band_display'],
      dial: { rev: 2, capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 41 }
    })
  })
  band10Full.advance(200)
  const b10Status = band10Full.sent.filter(m => m.data && m.data.type === 'status').pop()
  band10Full.connection.onmessage({
    data: JSON.stringify({
      v: 1, id: b10Status.data.id, type: 'reply', mode: 'live', status: 'ready',
      vehicleName: '我的座驾',
      vehicle: { totalKm: 171, electricPercent: 41, motion: '在线' },
      mapped: ['lock', 'climate'], available: ['lock', 'climate'],
      dial: { rev: 2, capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 41 }
    })
  })
  band10Full.advance(200)
  assert.equal(band10Full.page.squareBandDial.perim.capSpanPx, 324)
  const b10Visible = band10Full.renderVisible()
  assert.ok(b10Visible.some(n => n.classes.includes('round-ring-underlay-sb')), 'Standard non-circle underlay must zero out extra 4px padding')
  assert.ok(b10Visible.some(n => n.classes.includes('sb-cap-dome-324')))
  assert.ok(b10Visible.some(n => n.classes.includes('sb-parc-cap-324')))
  assert.ok(b10Visible.some(n => n.classes.includes('sb-cap-vbars-324')))
})
