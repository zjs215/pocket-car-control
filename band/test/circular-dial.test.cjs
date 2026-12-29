const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

const compiledFull = readFileSync(path.join(__dirname, '../build/pages/garage/index.js'), 'utf8')
  .trim().replace(/^export default /, '')
const compiledLiteRound = readFileSync(path.join(__dirname, '../build-lite/pages/round/index.js'), 'utf8')
  .trim().replace(/^export default /, '')

function bootBundle(bundleSource, options = {}) {
  const sent = []
  const stored = new Map(Object.entries(options.stored || {}))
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
  const deviceInfo = options.deviceInfo || { screenWidth: 466, screenHeight: 466, screenShape: 'circle' }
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
        const show = opts.show === undefined ? true : Boolean(evaluate(opts.show))
        const rawAttrs = opts.attrs || {}
        const attrs = {}
        for (const [k, v] of Object.entries(rawAttrs)) attrs[k] = evaluate(v)
        return {
          tag,
          id: opts.id,
          show,
          attrs,
          percent: opts.percent !== undefined ? evaluate(opts.percent) : attrs.percent,
          type: opts.type !== undefined ? evaluate(opts.type) : attrs.type,
          text: evaluate(opts.value),
          src: evaluate(opts.src),
          classes: evaluate(opts.classList) || [],
          style: evaluate(opts.style) || {},
          events: opts.events || {},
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
    $app_require$(name) {
      if (!(name in native)) throw new Error('Unknown native module ' + name)
      return native[name]
    },
    setTimeout(callback, delay) {
      timers.set(++timerId, { callback, due: clock + delay })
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
  page.onInit()
  page.onShow()
  page.onReady()
  advance(100)

  function receive(payload) {
    connection.onmessage({ data: JSON.stringify(payload) })
  }
  function hello(overrides = {}) {
    receive({
      v: 1,
      id: sent[0].data.id,
      type: 'hello-reply',
      phoneApp: '1.1.1',
      protocol: 1,
      bandDisplay: { twoPage: false, revision: 1 },
      features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'control_icons'],
      ...overrides
    })
  }
  function reply(overrides = {}) {
    if (!page.pending) page.refresh()
    receive({
      v: 1,
      id: sent.at(-1).data.id,
      type: 'reply',
      mode: 'live',
      status: 'ready',
      vehicleId: 'veh_1',
      vehicleName: '小鹏 P7+',
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      controlDirections: { lock: 'unlock', climate: 'open' },
      vehicle: {
        totalKm: 518,
        electricKm: 518,
        electricPercent: 78,
        motion: '已驻车',
        updatedLabel: '14:26',
        updatedAt: 1800000000000
      },
      ...overrides
    })
  }
  function walkVisible(nodes) {
    return nodes.flat(Infinity).filter(node => node && node.show !== false)
      .flatMap(node => [node, ...walkVisible(node.children || [])])
  }
  return {
    page,
    sent,
    advance,
    receive,
    hello,
    reply,
    renderVisible: () => walkVisible([page.template(page)])
  }
}

test('Vela default dial mounts zero outer-ring progress nodes and keeps non-round screens isolated', () => {
  const roundLink = bootBundle(compiledFull, { stored: { 'circle-two-page': 'off' } })
  roundLink.hello()
  roundLink.reply()
  const roundNodes = roundLink.renderVisible()
  assert.equal(roundLink.page.outerRing.enabled, false)
  assert.equal(roundNodes.filter(n => n.tag === 'progress').length, 0)
  assert.equal(roundNodes.some(n => n.classes.includes('round-orbital-dock')), false)
  assert.equal(roundNodes.filter(n => n.classes.includes('round-tile')).length, 4)

  const rectLink = bootBundle(compiledFull, {
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' }
  })
  rectLink.hello({ dial: { rev: 2, ring: 'arc_270', ringPct: 82, roundLayout: 'orbital_dock' } })
  rectLink.reply({ dial: { rev: 2, ring: 'arc_270', ringPct: 82, roundLayout: 'orbital_dock' } })
  const rectNodes = rectLink.renderVisible()
  assert.equal(rectLink.page.outerRing.enabled, false)
  assert.equal(rectNodes.filter(n => n.tag === 'progress').length, 0)
  assert.equal(rectNodes.some(n => n.classes.includes('round-orbital-dock')), false)
})

test('Vela Standard renders arc_270, charging/low-battery states, dual_split EREV twin arcs, and 18-tick ticks_360', () => {
  const link = bootBundle(compiledFull, { stored: { 'circle-two-page': 'off' } })
  link.hello()
  link.reply({
    dial: {
      rev: 3,
      ring: 'arc_270',
      ringCh: 'ev',
      ringPct: 78,
      ringState: 'normal',
      ringLow: false
    }
  })

  let nodes = link.renderVisible()
  let arcs = nodes.filter(n => n.tag === 'progress')
  assert.equal(arcs.length, 1)
  assert.ok(arcs[0].classes.includes('ring-arc-270'))
  assert.equal(Number(arcs[0].percent), 78)
  assert.equal(link.page.outerRing.primaryColor, '#34d399')
  assert.ok(nodes.some(n => n.text === '78%'))

  // Fast charging & low-battery state colors + prefixes
  link.reply({
    dial: { rev: 4, ring: 'arc_270', ringCh: 'ev', ringPct: 84, ringState: 'charging', ringLow: false },
    vehicle: { totalKm: 540, electricPercent: 84, motion: '快充中', updatedAt: 1800000001000 }
  })
  assert.equal(link.page.outerRing.primaryColor, '#10b981')
  assert.ok(link.renderVisible().some(n => n.text === '⚡ 84%'))

  link.reply({
    dial: { rev: 5, ring: 'arc_270', ringCh: 'ev', ringPct: 15, ringState: 'low', ringLow: true },
    vehicle: { totalKm: 92, electricPercent: 15, motion: '已驻车', updatedAt: 1800000002000 }
  })
  assert.equal(link.page.outerRing.primaryColor, '#f59e0b')
  assert.ok(link.renderVisible().some(n => n.text === '⚠ 15%'))

  // Dual-split EREV / PHEV twin arcs
  link.reply({
    dial: {
      rev: 6,
      ring: 'dual_split',
      ringMetric: 'dual_energy',
      ringCh: 'dual',
      ringPct: 74,
      ringSubPct: 61,
      ringState: 'normal',
      ringLow: false,
      ringSubLow: false
    },
    vehicle: {
      totalKm: 920,
      electricKm: 180,
      fuelKm: 740,
      electricPercent: 74,
      fuelPercent: 61,
      motion: '已驻车',
      updatedAt: 1800000003000
    }
  })
  nodes = link.renderVisible()
  arcs = nodes.filter(n => n.tag === 'progress')
  assert.equal(arcs.length, 2)
  assert.ok(arcs[0].classes.includes('ring-arc-dual-left'))
  assert.ok(arcs[1].classes.includes('ring-arc-dual-right'))
  assert.equal(Number(arcs[0].percent), 74)
  assert.equal(Number(arcs[1].percent), 61)
  assert.ok(nodes.some(n => n.text === '电74% · 油61%'))

  // 18-segment ticks_360 in Standard edition
  link.reply({
    dial: { rev: 7, ring: 'ticks_360', ringCh: 'ev', ringPct: 50, ringState: 'normal' }
  })
  nodes = link.renderVisible()
  arcs = nodes.filter(n => n.tag === 'progress')
  assert.equal(arcs.length, 18)
  assert.equal(link.page.outerRing.activeSegments, 9)
  assert.ok(arcs[0].classes.includes('ring-tick-0'))
  assert.ok(arcs[17].classes.includes('ring-tick-17'))
})

test('Vela Lite Round degrades ticks_360 to a single smooth 360-deg arc while preserving orbital_dock and cached ring fallback', () => {
  const lite = bootBundle(compiledLiteRound, { stored: { 'circle-two-page': 'off' } })
  lite.hello({ bandDisplay: { twoPage: false, revision: 1 } })
  lite.reply({
    dial: {
      rev: 8,
      bars: false,
      ring: 'ticks_360',
      roundLayout: 'orbital_dock',
      ringCh: 'ev',
      ringPct: 68,
      ringState: 'normal'
    },
    vehicle: {
      totalKm: 410,
      motion: '已驻车',
      updatedLabel: '14:30',
      updatedAt: 1800000005000
    }
  })

  let nodes = lite.renderVisible()
  let arcs = nodes.filter(n => n.tag === 'progress')
  assert.equal(lite.page.outerRing.renderStyle, 'arc_360_lite')
  assert.equal(lite.page.outerRing.ticks.length, 0)
  assert.equal(arcs.length, 1, 'Lite Round must degrade ticks_360 to 1 smooth 360-deg progress node')
  assert.ok(arcs[0].classes.includes('ring-arc-360'))
  assert.equal(Number(arcs[0].percent), 68)

  // Orbital lower-arc 4-button dock replaces rectangular round-grid and dispatches prepare on click
  assert.equal(nodes.some(n => n.classes.includes('round-grid')), false)
  const orbs = nodes.filter(n => n.classes.includes('round-orbital-orb'))
  assert.equal(orbs.length, 4)
  assert.ok(orbs[0].classes.includes('round-orb-outer'))
  assert.ok(orbs[1].classes.includes('round-orb-inner'))
  assert.ok(orbs[2].classes.includes('round-orb-inner'))
  assert.ok(orbs[3].classes.includes('round-orb-outer'))
  orbs[1].events.click({})
  assert.equal(lite.sent.at(-1).data.type, 'prepare')
  assert.equal(lite.sent.at(-1).data.action, 'climate')

  // Live config push omits ringPct while bars=false stripped electricPercent: falls back to cachedOuterRing
  lite.receive({
    v: 1,
    id: 'push_cfg_1',
    type: 'config',
    dial: {
      rev: 9,
      bars: false,
      ring: 'arc_270',
      roundLayout: 'orbital_dock'
    }
  })
  nodes = lite.renderVisible()
  arcs = nodes.filter(n => n.tag === 'progress')
  assert.equal(arcs.length, 1)
  assert.ok(arcs[0].classes.includes('ring-arc-270'))
  assert.equal(lite.page.outerRing.primaryPct, 68)
})

test('Vela circular outer-ring stays permanently at index 0 via show (never dynamic if above swiper/round-dial), restores cached dial on cold boot, and avoids flex:1 car push-down', () => {
  const indexUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const liteRoundUx = readFileSync(path.join(__dirname, '../src/pages/garage/lite-round.ux'), 'utf8')
  const baseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')

  for (const ux of [indexUx, liteRoundUx]) {
    assert.equal(/class="round-ring-underlay"[^>]*\bif=/.test(ux), false, 'round-ring-underlay must use show= instead of if= to prevent LvGL z-order inversion')
    assert.equal(ux.includes('class="round-ring-underlay" show="{{'), true)
    assert.equal(ux.includes('@click="onBackdropAbsorb"'), true)
  }
  assert.match(baseCss, /\.watch-hero-header\s*\{[^}]*flex-shrink:\s*0;/s)
  const noCarMatch = indexUx.match(/\.watch-hero-header-no-car\s*\{([^}]*)\}/)
  assert.ok(noCarMatch, 'watch-hero-header-no-car rule must exist')
  assert.equal(/\bflex:\s*1\b/.test(noCarMatch[1]), false, 'watch-hero-header-no-car must not set flex:1 which sticks after car image loads')

  // Cold-boot with cached vehicle-snapshot containing dial ring before Bluetooth hello-reply arrives
  const cachedSnapshot = JSON.stringify({
    brand: 'GALAXY',
    vehicleId: 'veh_starship7',
    vehicleName: '星舰7',
    totalKm: 824,
    electricKm: 135,
    fuelKm: 689,
    electricPercent: 85,
    fuelPercent: 72,
    motion: '已插枪',
    updatedLabel: '18:20',
    updatedAt: 1800000010000,
    mapped: ['lock', 'climate', 'window_open', 'trunk'],
    dial: {
      rev: 12,
      bars: false,
      ring: 'dual_split',
      ringMetric: 'dual_energy',
      ringCh: 'dual',
      ringPct: 85,
      ringSubPct: 72,
      ringState: 'charging'
    }
  })
  const twoPageLink = bootBundle(compiledFull, {
    stored: { 'circle-two-page': 'on', 'vehicle-snapshot': cachedSnapshot }
  })
  assert.equal(twoPageLink.page.outerRing.enabled, true, 'loadSnapshot must restore dialRingCfg immediately on cold boot')
  const rootTree = twoPageLink.page.template(twoPageLink.page)
  const flatTree = (nodes) => nodes.flat(Infinity).filter(Boolean).flatMap(n => [n, ...flatTree(n.children || [])])
  const watchShell = flatTree([rootTree]).find(n => n.classes && n.classes.includes('watch-shell'))
  assert.ok(watchShell, 'two-page watch-shell must be mounted')
  const shellChildren = watchShell.children.flat(Infinity).filter(Boolean)
  assert.ok(shellChildren[0].classes.includes('round-ring-underlay'), 'round-ring-underlay must remain permanently at child index 0')
  assert.equal(shellChildren[1].id, 'watchSwiper', 'watchSwiper must remain above round-ring-underlay at child index 1')

  // Swiping watchSwiper to page 1 hides round-ring-underlay via show=false while keeping it at index 0, and returning to page 0 keeps watchSwiper at index 1
  twoPageLink.page.onWatchPageChange({ index: 1 })
  const shellAfterP1 = flatTree([twoPageLink.page.template(twoPageLink.page)]).find(n => n.classes && n.classes.includes('watch-shell'))
  const childrenP1 = shellAfterP1.children.flat(Infinity).filter(Boolean)
  assert.equal(childrenP1[0].show, false)
  assert.equal(childrenP1[1].id, 'watchSwiper')

  twoPageLink.page.onWatchPageChange({ index: 0 })
  const shellBackP0 = flatTree([twoPageLink.page.template(twoPageLink.page)]).find(n => n.classes && n.classes.includes('watch-shell'))
  const childrenBackP0 = shellBackP0.children.flat(Infinity).filter(Boolean)
  assert.equal(childrenBackP0[0].show, true)
  assert.equal(childrenBackP0[1].id, 'watchSwiper')

  // Single-screen mode: round-ring-underlay stays at index 0, round-dial at index 1, and tile click dispatches prepare cleanly
  const singleLink = bootBundle(compiledFull, { stored: { 'circle-two-page': 'off' } })
  singleLink.hello()
  singleLink.reply({
    dial: { rev: 13, bars: false, ring: 'dual_split', ringCh: 'dual', ringPct: 85, ringSubPct: 72 }
  })
  const stageStack = flatTree([singleLink.page.template(singleLink.page)]).find(n => n.classes && n.classes.includes('round-stage-stack'))
  const stageChildren = stageStack.children.flat(Infinity).filter(Boolean)
  assert.ok(stageChildren[0].classes.includes('round-ring-underlay'))
  assert.ok(stageChildren[1].classes.includes('round-dial'))
  assert.equal(typeof stageChildren[1].events.click, 'function', 'round-dial must absorb background clicks above lv_arc')
  const tiles = singleLink.renderVisible().filter(n => n.classes.includes('round-tile'))
  assert.equal(tiles.length, 4)
  tiles[0].events.click({})
  assert.equal(singleLink.sent.at(-1).data.type, 'prepare')
  assert.equal(singleLink.sent.at(-1).data.action, 'lock')
})

test('Vela RPK two-page car image resets no-car marginTop to 0px in bytecode and clears footer motion/chevron across 336x336 round & square watches', () => {
  const compiledLiteRect = readFileSync(path.join(__dirname, '../build-lite/pages/garage/index.js'), 'utf8')
    .trim().replace(/^export default /, '')

  function loadStyleMap(bundleSource) {
    const rt = { aiot: {}, $translateStyle$: v => v, $app_require$: () => ({}) }
    const exp = {}
    vm.runInNewContext('(' + bundleSource + ')', rt)(rt, rt, rt, exp, null)
    const comp = {}
    exp.entry(comp)
    const map = new Map()
    for (const rule of (comp.default && comp.default.style) || []) {
      const sel = rule && rule[0] && rule[0][0] && rule[0][0][1]
      if (sel) map.set(sel, { ...(map.get(sel) || {}), ...(rule[1] || {}) })
    }
    return map
  }

  const fullStyles = loadStyleMap(compiledFull)
  const liteRoundStyles = loadStyleMap(compiledLiteRound)
  const liteRectStyles = loadStyleMap(compiledLiteRect)

  // 1. Bytecode explicit 0px resets prevent Vela LvGL sticky marginTop (38px / 76px) & paddingTop after BLE car_image sync finishes
  for (const [label, styles] of [['full', fullStyles], ['lite-round', liteRoundStyles], ['lite-rect', liteRectStyles]]) {
    assert.equal(styles.get('watch-hero-header').marginTop, '0px', `${label} watch-hero-header must explicitly reset marginTop to 0px`)
    assert.equal(styles.get('watch-hero-header-with-car').marginTop, '0px', `${label} watch-hero-header-with-car must explicitly reset marginTop to 0px`)
    assert.equal(styles.get('watch-hero-header-with-car').justifyContent, 'flex-start')
    assert.ok(styles.get('watch-energy-summary-with-car').marginTop, `${label} watch-energy-summary-with-car must explicitly reset marginTop`)
  }
  for (const [label, styles] of [['lite-round', liteRoundStyles], ['lite-rect', liteRectStyles]]) {
    assert.equal(styles.get('watch-home-top').paddingTop, '0px', `${label} watch-home-top must explicitly reset paddingTop to 0px`)
    assert.equal(styles.get('watch-home-top-with-car').paddingTop, '0px', `${label} watch-home-top-with-car must explicitly reset paddingTop to 0px`)
  }

  // 2. Vertical budget check on 336x336 round screens (466x466 standard + 480x480 large + scale L + outerRing)
  const px = val => parseInt(String(val || '0'), 10)
  const padTop = val => px(String(val || '0').trim().split(/\s+/)[0])
  const connH = px(fullStyles.get('watch-connection-row').height)
  const modelH = px(fullStyles.get('watch-model').height)
  const energyH = px(fullStyles.get('watch-energy-summary').height) + px(fullStyles.get('watch-energy-summary').marginTop)
  const footerH = px(fullStyles.get('watch-motion-group').height)
    + px(fullStyles.get('watch-motion-group').marginBottom)
    + px(fullStyles.get('watch-next-page').height)
  const footerTopStandard = 336 - px(fullStyles.get('watch-home-footer').bottom) - footerH
  const footerTopRing = 336 - px(fullStyles.get('watch-home-footer-ring').bottom) - footerH

  const carCircleBottomLargeL = padTop(fullStyles.get('watch-mileage-page-large').paddingTop || fullStyles.get('watch-mileage-page-large').padding)
    + connH + modelH + 60 + energyH
    + px(fullStyles.get('watch-car-circle').marginTop) + px(fullStyles.get('watch-car-circle').height)
  assert.ok(carCircleBottomLargeL <= footerTopStandard - 15,
    `Round two-page car bottom (${carCircleBottomLargeL}px) must stay >= 15px above footer motion/chevron (${footerTopStandard}px)`)

  const carRingBottomLargeL = padTop(fullStyles.get('watch-mileage-ring-inset').paddingTop || fullStyles.get('watch-mileage-ring-inset').padding)
    + connH + modelH + 60 + energyH
    + px(fullStyles.get('watch-car-ring').marginTop) + px(fullStyles.get('watch-car-ring').height)
  assert.ok(carRingBottomLargeL <= footerTopRing - 15,
    `Outer-ring two-page car bottom (${carRingBottomLargeL}px) must stay >= 15px above ring footer (${footerTopRing}px)`)

  // 3. Live BLE car_image transition (Chery Arrizo 8 / 763 km / 85% fuel / 已锁车) flips no-car -> with-car classes cleanly
  for (const [bundle, isLiteRound] of [[compiledFull, false], [compiledLiteRound, true]]) {
    const link = bootBundle(bundle, {
      deviceInfo: { screenWidth: 466, screenHeight: 466, screenShape: 'circle' },
      stored: { 'circle-two-page': 'on' }
    })
    link.hello({
      brand: 'CHERY',
      brandName: '奇瑞汽车',
      bandDisplay: { twoPage: true, revision: 1 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image']
    })
    link.reply({
      brand: 'CHERY',
      brandName: '奇瑞汽车',
      vehicleId: 'veh_arrizo8',
      vehicleName: '艾瑞泽8',
      carImageHash: 'arrizo8_hash',
      carImageChunks: 1,
      vehicle: {
        totalKm: 763,
        fuelPercent: 85,
        motion: '已锁车',
        updatedLabel: '刚刚',
        updatedAt: 1800000020000
      }
    })
    const beforeCar = link.renderVisible()
    assert.equal(link.page.hasRealCarImage, false)
    assert.ok(beforeCar.some(n => n.classes.includes('watch-hero-header-no-car')))
    assert.equal(beforeCar.some(n => n.classes.includes('watch-hero-header-with-car')), false)

    const carReq = link.sent.find(m => m.data && m.data.type === 'car_image')
    assert.ok(carReq, 'expected car_image chunk request')
    link.receive({
      v: 1,
      id: carReq.data.id,
      type: 'car_image_reply',
      hash: 'arrizo8_hash',
      index: 0,
      total: 1,
      data: 'YWJj'
    })

    const afterCar = link.renderVisible()
    assert.equal(link.page.hasRealCarImage, true)
    assert.equal(afterCar.some(n => n.classes.includes('watch-hero-header-no-car')), false)
    assert.ok(afterCar.some(n => n.classes.includes('watch-hero-header-with-car')))
    assert.ok(afterCar.some(n => n.classes.includes('watch-energy-summary-with-car')))
    if (isLiteRound) {
      assert.equal(afterCar.some(n => n.classes.includes('watch-home-top-no-car')), false)
      assert.ok(afterCar.some(n => n.classes.includes('watch-home-top-with-car')))
    }
    const carNode = afterCar.find(n => n.classes.includes('watch-car-circle'))
    assert.ok(carNode && carNode.src === 'internal://files/car_arrizo8_hash.png')
  }

  // 4. 1:1 Square Watch (400x400 -> 336x336) with squircle_halo uses compact watch-car-sq-framed instead of 150px tall band car
  const sqLink = bootBundle(compiledFull, {
    deviceInfo: { screenWidth: 400, screenHeight: 400, screenShape: 'rect' },
    stored: { 'circle-two-page': 'on' }
  })
  sqLink.hello({ bandDisplay: { twoPage: true, revision: 1 } })
  sqLink.reply({
    dial: { rev: 2, sqStyle: 'squircle_halo', ringPct: 80 },
    vehicle: { totalKm: 520, electricPercent: 80, motion: '已驻车', updatedAt: 1800000025000 }
  })
  assert.equal(sqLink.page.layoutProfile, 'square')
  assert.equal(sqLink.page.squareBandDial.watchCarClass, ' watch-car-sq-framed')
  assert.ok(px(fullStyles.get('watch-car-sq-framed').height) <= 84)

  // 5. Round dual_split single-screen & two-page (FB-261229-589F):
  //    (a) single-screen no-car -> with-car resets sticky LvGL padding/margins via explicit -with-car classes;
  //    (b) hidden/empty vehicleTitleDisplay (dial.title=false) collapses 30px/21px header box so upper half never looks empty;
  //    (c) Lite Round two-page outerRing applies watch-home-footer-ring (bottom: 14px) matching Standard edition.
  for (const [label, styles] of [['full', fullStyles], ['lite-round', liteRoundStyles]]) {
    assert.equal(styles.get('round-dial-with-car').paddingTop, '30px', `${label} round-dial-with-car must reset paddingTop`)
    assert.equal(styles.get('round-summary-with-car').height, '25px', `${label} round-summary-with-car must reset height`)
    assert.ok(styles.get('round-meta-with-car').marginBottom, `${label} round-meta-with-car must reset marginBottom`)
    assert.equal(styles.get('round-tile-with-car').height, '44px', `${label} round-tile-with-car must reset height`)
    assert.ok(styles.get('watch-home-footer-ring').bottom === '14px' || styles.get('watch-home-footer-ring').paddingBottom === '2px', `${label} watch-home-footer-ring must lift above bottom ring notch`)
  }

  for (const [bundle] of [[compiledFull], [compiledLiteRound]]) {
    const dualSingle = bootBundle(bundle, {
      deviceInfo: { screenWidth: 466, screenHeight: 466, screenShape: 'circle' },
      stored: { 'circle-two-page': 'off' }
    })
    dualSingle.hello({
      brand: 'DEEPAL',
      brandName: '深蓝汽车',
      bandDisplay: { twoPage: false, revision: 2 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image']
    })
    dualSingle.reply({
      brand: 'DEEPAL',
      brandName: '深蓝汽车',
      vehicleId: 'veh_deepal_589f',
      vehicleName: '深蓝L07',
      carImageHash: 'deepal589f_hash',
      carImageChunks: 1,
      dial: { rev: 5, title: false, bars: false, ring: 'dual_split', ringCh: 'dual', ringPct: 53, ringSubPct: 28, ringSubEst: true },
      vehicle: { electricKm: 125, electricPercent: 53, fuelKm: 225, motion: '已驻车', updatedLabel: '刚刚', updatedAt: 1800000030000 }
    })
    const beforeSingle = dualSingle.renderVisible()
    assert.ok(beforeSingle.some(n => n.classes.includes('round-dial-no-car')))
    assert.equal(beforeSingle.some(n => n.classes.includes('round-name')), false, 'hidden title must collapse round-name node')

    const singleCarReq = dualSingle.sent.find(m => m.data && m.data.type === 'car_image')
    assert.ok(singleCarReq)
    dualSingle.receive({ v: 1, id: singleCarReq.data.id, type: 'car_image_reply', hash: 'deepal589f_hash', index: 0, total: 1, data: 'YWJj' })
    const afterSingle = dualSingle.renderVisible()
    assert.equal(afterSingle.some(n => n.classes.includes('round-dial-no-car')), false)
    assert.ok(afterSingle.some(n => n.classes.includes('round-dial-with-car')))
    assert.ok(afterSingle.some(n => n.classes.includes('round-dial-ring-inset')))
    assert.ok(afterSingle.some(n => n.classes.includes('round-summary-with-car')))
    assert.ok(afterSingle.some(n => n.classes.includes('round-meta-with-car')))

    // Switch to two-page dual_split with title=false -> watch-model node collapses cleanly & footer uses watch-home-footer-ring
    const dualTwoPage = bootBundle(bundle, {
      deviceInfo: { screenWidth: 466, screenHeight: 466, screenShape: 'circle' },
      stored: { 'circle-two-page': 'on' }
    })
    dualTwoPage.hello({
      brand: 'DEEPAL',
      brandName: '深蓝汽车',
      bandDisplay: { twoPage: true, revision: 3 },
      features: ['confirm', 'cancel', 'refresh', 'band_display', 'car_image']
    })
    dualTwoPage.reply({
      brand: 'DEEPAL',
      brandName: '深蓝汽车',
      vehicleId: 'veh_deepal_589f',
      vehicleName: '深蓝L07',
      dial: { rev: 6, title: false, bars: false, ring: 'dual_split', ringCh: 'dual', ringPct: 53, ringSubPct: 28, ringSubEst: true },
      vehicle: { electricKm: 125, electricPercent: 53, fuelKm: 225, motion: '已驻车', updatedLabel: '刚刚', updatedAt: 1800000031000 }
    })
    const twoPageNodes = dualTwoPage.renderVisible()
    assert.equal(twoPageNodes.some(n => n.classes.includes('watch-model')), false, 'hidden title must collapse 30px watch-model box')
    assert.ok(twoPageNodes.some(n => n.classes.includes('watch-home-footer-ring')))
  }
})
