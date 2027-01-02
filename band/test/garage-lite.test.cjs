const assert = require('node:assert/strict')
const { existsSync, readFileSync, statSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

const compiledGarage = readFileSync(path.join(__dirname, '../build-lite/pages/garage/index.js'), 'utf8')
  .trim().replace(/^export default /, '')
const compiledRound = readFileSync(path.join(__dirname, '../build-lite/pages/round/index.js'), 'utf8')
  .trim().replace(/^export default /, '')

function startLite(options = {}) {
  const sent = []
  const routed = []
  const stored = new Map(Object.entries(options.stored || {}))
  const pulses = []
  const connection = {
    send(message) {
      sent.push(message)
      if (options.send) options.send(message)
    },
    getReadyState({ success }) {
      if (options.alreadyOpen !== false) success({ status: 1 })
    }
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
  const deviceInfo = options.deviceInfo || (options.route === 'round'
    ? { screenWidth: 466, screenHeight: 466, screenShape: 'circle' }
    : { screenWidth: 336, screenHeight: 480 })
  const native = {
    '@app-module/system.interconnect': { instance: () => connection },
    '@app-module/system.storage': storage,
    '@app-module/system.device': { getInfo: ({ success }) => success(deviceInfo) },
    '@app-module/system.vibrator': { vibrate: ({ mode }) => pulses.push(mode) },
    '@app-module/system.router': { replace: ({ uri }) => routed.push(uri) },
    ...options.native
  }

  let clock = 0
  let translateStyleCalls = 0
  let timerId = 0
  const timers = new Map()
  const evaluate = value => typeof value === 'function' ? value() : value
  const runtime = {
    aiot: {
      __ce__(tag, { __opts__: opts }, children) {
        const show = opts.show === undefined ? true : Boolean(evaluate(opts.show))
        return { tag, id: opts.id, show, text: evaluate(opts.value), src: evaluate(opts.src), classes: evaluate(opts.classList) || [], style: evaluate(opts.style), events: opts.events, children }
      },
      __ci__({ __opts__: opts }, build) {
        return evaluate(opts.shown) ? build() : []
      },
      __cf__({ __opts__: opts }, build) {
        const items = evaluate(opts.exp)
        return Array.from(items.__list__ || items).flatMap((item, index) => build(index, item))
      }
    },
    $translateStyle$(value) {
      translateStyleCalls += 1
      return value
    },
    ...(options.now === undefined ? {} : {
      Date: class extends Date {
        constructor(...args) { super(...(args.length ? args : [options.now + clock])) }
        static now() { return options.now + clock }
      }
    }),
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
      const [id, timer] = [...timers].sort((left, right) => left[1].due - right[1].due)[0]
      if (timer.due > end) break
      timers.delete(id)
      clock = timer.due
      timer.callback()
    }
    clock = end
  }

  const bundle = options.route === 'round' ? compiledRound : compiledGarage
  const exports = {}
  vm.runInNewContext('(' + bundle + ')', runtime)(runtime, runtime, runtime, exports, null)
  const component = {}
  exports.entry(component)
  const page = Object.assign(component.default, component.default.data)
  for (const [key, fn] of Object.entries(component.default.computed || {})) {
    Object.defineProperty(page, key, { get: fn, enumerable: true, configurable: true })
  }
  page.onInit()
  page.onShow()
  page.onReady()
  if (options.beforeSession) options.beforeSession(page)
  advance(100)

  function receive(reply) {
    connection.onmessage({ data: JSON.stringify(reply) })
  }
  function hello(overrides = {}) {
    receive({ v: 1, id: sent[0].data.id, type: 'hello-reply', phoneApp: '0.2.10',
      protocol: 1, features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'control_icons'], ...overrides })
  }
  function reply(overrides = {}) {
    receive({ v: 1, id: sent.at(-1).data.id, type: 'reply', mode: 'live', status: 'ready',
      mapped: ['climate'], available: ['climate'], controlDirections: { climate: 'open' }, ...overrides })
  }
  return { page, sent, routed, stored, pulses, timersCount: () => timers.size, translateStyleCalls: () => translateStyleCalls, resetTranslateStyleCalls() { translateStyleCalls = 0 }, advance, receive, hello, reply }
}

test('Lite persists a car-bound parking spot and removes it on a same-brand hello switch', () => {
  const online = startLite()
  online.hello({ vehicleId: 'car_a' })
  online.reply({ vehicleId: 'car_a', vehicle: { totalKm: 221, updatedAt: 1800000000000,
    parking: { spot: 'B2 C-058', at: 1800000000000 } } })
  const raw = online.stored.get('vehicle-snapshot')
  const offline = startLite({ stored: { 'vehicle-snapshot': raw } })
  assert.equal(offline.page.parkingSpot, 'B2 C-058')
  assert.equal(offline.page.refreshText, 'P B2 C-058')
  offline.hello({ vehicleId: 'car_b' })
  assert.equal(offline.page.parkingSpot, '')
  assert.equal(offline.stored.get('vehicle-snapshot'), '')
})

function startLiteRound(options = {}) {
  return startLite({ ...options, route: 'round' })
}

test('Lite and Lite round keep the parking deadline offline and cancel on hide, switch or destroy', () => {
  const now = 1800000000000
  const parking = { spot: 'C-058', at: now - 1000, remindAt: now + 61100 }
  for (const start of [startLite, startLiteRound]) {
    const snapshot = JSON.stringify({ parking, vehicleId: 'car_a' })
    const link = start({ now, stored: { 'vehicle-snapshot': snapshot } })
    assert.equal(link.page.refreshText, 'P C-058 · 2分')
    const messages = link.sent.length
    link.advance(1000)
    assert.match(link.page.parkingDetail, /距提醒 1 分钟/)
    assert.equal(link.sent.length, messages)
    link.page.onHide()
    assert.equal(link.page.parkingTimer, null)
    link.page.onShow()
    assert.notEqual(link.page.parkingTimer, null)
    link.page.acceptHelloVehicle('car_b')
    assert.equal(link.page.parkingTimer, null)
    assert.equal(link.page.parkingMinutes, 0)
    link.page.displayParking({ parking }, 'car_b')
    link.page.onDestroy()
    assert.equal(link.page.parkingTimer, null)
  }
})

function walk(nodes) {
  return nodes.flat(Infinity).filter(Boolean).flatMap(node => [node, ...walk(node.children || [])])
}

function walkVisible(nodes) {
  return nodes.flat(Infinity).filter(node => node && node.show !== false)
    .flatMap(node => [node, ...walkVisible(node.children || [])])
}

test('Lite renders the 9 Pro main screen immediately after homeLayoutReady without phone connection', () => {
  const { page } = startLite({ alreadyOpen: false, deviceInfo: {
    screenWidth: 336, screenHeight: 480, screenShape: 'rect'
  } })
  const render = () => walk([page.template(page)])
  assert.equal(page.homeLayoutReady, true)
  assert.ok(render().some(node => node.text === '待连接'))
  assert.ok(render().some(node => node.text === '在手机打开「口袋车控」绑定车辆后即可抬腕控车'))
  page.openSettings()
  assert.ok(render().every(node => node.id !== 'settingsScroll' && node.text !== '设置'))
  assert.equal(page.settingsOpen, false)
})

test('Lite reads layout and caches during initialization without crashing', () => {
  const reads = []
  const link = startLite({
    native: {
      '@app-module/system.device': { getInfo({ success }) {
        reads.push('display')
        success({ screenWidth: 336, screenHeight: 480 })
      } },
      '@app-module/system.storage': { get({ key, fail }) {
        reads.push(key)
        fail()
      } }
    },
    beforeSession(page) {
      assert.ok(reads.includes('display'))
      assert.ok(walk([page.template(page)]).length > 0)
    }
  })
  assert.equal(link.page.layoutProfile, 'rect')
  assert.ok(reads.includes('vehicle-snapshot'))
  assert.ok(reads.includes('car-image-cache'))
})

test('Lite waits for vehicle data and accepts a zero reading after retry', () => {
  const link = startLite({ deviceInfo: { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' } })
  assert.equal(link.page.homePhase, 'loading')
  link.hello()
  assert.equal(link.page.homePhase, 'loading')
  link.reply({ vehicle: { motion: '状态未知' } })
  assert.equal(link.page.homePhase, 'unavailable')
  link.page.retryVehicle()
  assert.equal(link.page.homePhase, 'loading')
  assert.equal(link.sent.at(-1).data.type, 'refresh')
  link.reply({ vehicle: { electricPercent: 0 } })
  assert.equal(link.page.homePhase, 'ready')
})

test('Lite waits for the phone layout before showing cached data', () => {
  const link = startLite({ stored: {
    'vehicle-snapshot': JSON.stringify({ totalKm: 320, updatedAt: 1795482900000 }),
    'rect-two-page': JSON.stringify({ twoPage: false, revision: 2, pending: false })
  } })
  link.advance(700)
  assert.equal(link.page.homePhase, 'loading')
  link.hello({ bandDisplay: { twoPage: true, revision: 3 } })
  assert.equal(link.page.homePhase, 'ready')
  assert.equal(link.page.useTwoPageShell, true)
})

test('Lite opens the phone layout when device and storage callbacks stall', () => {
  const link = startLite({ native: {
    '@app-module/system.device': { getInfo() {} },
    '@app-module/system.storage': { get() {}, set() {} }
  } })
  link.hello({ bandDisplay: { twoPage: true, revision: 3 } })
  link.reply({ vehicle: { totalKm: 320 } })
  assert.equal(link.page.homePhase, 'ready')
  link.advance(350)
  assert.equal(link.page.layoutResolved, true)
  assert.equal(link.page.layoutProfile, 'rect')
  assert.equal(link.page.homePhase, 'ready')
  link.advance(3200)
  assert.equal(link.page.homePhase, 'ready')
  assert.equal(link.page.useTwoPageShell, true)
})

test('Lite syncs and persists screen-off exit duration and switch', () => {
  let exits = 0
  const link = startLite({ now: 1700000000000 })
  link.page.$app = { exit() { exits += 1 } }
  assert.equal(link.page.autoExitSeconds, 10)
  link.hello({ autoExitSeconds: 25 })
  link.reply()
  assert.equal(link.page.autoExitEnabled, true)
  assert.equal(link.stored.get('auto-exit'), '25')
  link.page.onHide()
  link.advance(24999)
  assert.equal(exits, 0)
  link.advance(1)
  assert.equal(exits, 1)

  const reopened = startLite({ now: 1700000100000, stored: { 'auto-exit': '25' } })
  reopened.page.$app = { exit() { exits += 1 } }
  assert.equal(reopened.page.autoExitSeconds, 25)
  reopened.hello()
  reopened.reply({ autoExitSeconds: 0 })
  assert.equal(reopened.page.autoExitEnabled, false)
  assert.equal(reopened.stored.get('auto-exit'), 'off')
  reopened.page.onHide()
  reopened.advance(60000)
  assert.equal(exits, 1)
})

test('Lite reports lite=true and resolved screen form-factor in hello, ignores phone themes, and never requests theme assets', () => {
  const link = startLite()
  assert.equal(link.sent[0].data.type, 'hello')
  assert.equal(link.sent[0].data.screen, 'rect')
  const roundLite = startLiteRound()
  assert.equal(roundLite.sent[0].data.screen, 'round')
  const capLite = startLite({ deviceInfo: { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' } })
  assert.equal(capLite.sent[0].data.screen, 'capsule')
  assert.equal(link.sent[0].data.lite, true)
  const token = '00000000-0000-0000-0000-000000000001'
  const theme = { themeId: 'classic', mode: 'fixed', variant: 'night', dayStartMinute: 360, nightStartMinute: 1080,
    followToken: token, online: { id: 'preview-asset', version: 1, title: 'Preview asset' } }
  link.hello({ features: ['refresh', 'theme_asset', 'theme_sync_status'], theme })
  assert.deepEqual(Array.from(link.page.themeSyncReport()), [])
  assert.equal(link.sent.some(request => request.data.type === 'theme_asset'), false)
  assert.equal(link.sent.some(request => Array.isArray(request.data.themeSync)), false)
  assert.equal(link.page.hasThemeSurface, false)
  assert.equal(link.page.themeStage, '')
})

test('Lite syncs phone bandDisplay across both rectangular and narrow capsule bands without local settings UI', () => {
  const rect = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480 } })
  assert.equal(rect.page.layoutProfile, 'rect')
  assert.equal(rect.page.canChangeDisplay, false)
  assert.equal(rect.page.canSyncBandDisplay(), true)
  assert.equal(rect.page.canEditTheme, false)

  for (const deviceInfo of [
    { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' },
    { screenWidth: 192, screenHeight: 490, screenShape: 'rect' },
    { screenWidth: 172, screenHeight: 320, screenShape: 'rect' },
    { screenWidth: 240, screenHeight: 456 }
  ]) {
    const capsule = startLite({ deviceInfo })
    assert.equal(capsule.page.layoutProfile, 'capsule')
    assert.equal(capsule.page.canChangeDisplay, false)
    assert.equal(capsule.page.canSyncBandDisplay(), true)
    assert.equal(capsule.page.useTwoPageShell, false)
  }

  const square = startLite({ deviceInfo: { screenWidth: 390, screenHeight: 390, screenShape: 'rect' } })
  assert.equal(square.page.layoutProfile, 'rect')
})

test('Lite defaults capsule to single-column vertical cards and enters two-page shell when phone bandDisplay.twoPage is enabled', () => {
  const mapped = ['lock', 'climate', 'find', 'trunk']

  const rect = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' } })
  rect.hello({ bandDisplay: { twoPage: true, revision: 3 } })
  rect.reply({ mapped, available: mapped, controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 320 } })
  assert.equal(rect.page.layoutProfile, 'rect')
  assert.equal(rect.page.useTwoPageShell, true)
  assert.equal(rect.page.canSyncBandDisplay(), true)
  const rectScreen = walk([rect.page.template(rect.page)])
  assert.ok(rectScreen.some(node => node.id === 'watchSwiper'))
  assert.equal(rectScreen.filter(node => node.classes.includes('watch-cell')).map(node =>
    walk(node.children).find(child => child.classes.includes('watch-cell-label')).text).join('|'),
  '解锁|开空调|寻车|后备箱')
  rect.page.setWatchPage(1)
  assert.equal(rect.page.watchPage, 1)
  rect.page.openSettings()
  assert.equal(rect.page.settingsOpen, false)
  rect.page.setWatchPage(0)
  assert.equal(rect.page.watchPage, 0)

  // 1. Default / single-page mode on Xiaomi Smart Band 9 / 9 NFC (192x490): vertical scroll with 4 .tile-capsule cards
  const capsuleSingle = startLite({ deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'rect' } })
  capsuleSingle.hello({ bandDisplay: { twoPage: false, revision: 1 } })
  capsuleSingle.reply({ mapped, available: mapped, controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 320 } })
  assert.equal(capsuleSingle.page.layoutProfile, 'capsule')
  assert.equal(capsuleSingle.page.canSyncBandDisplay(), true)
  assert.equal(capsuleSingle.page.useTwoPageShell, false)
  const capsuleSingleVisible = walkVisible([capsuleSingle.page.template(capsuleSingle.page)])
  assert.equal(capsuleSingleVisible.some(node => node.id === 'watchSwiper'), false)
  assert.ok(walk([capsuleSingle.page.template(capsuleSingle.page)]).some(node => node.id === 'watchSwiper'))
  const capsuleTiles = capsuleSingleVisible.filter(node => node.classes.includes('tile-capsule'))
  assert.equal(capsuleTiles.length, 4)
  assert.equal(capsuleTiles.map(node =>
    walk(node.children).find(child => child.classes.includes('tile-label-capsule')).text).join('|'),
  '解锁|开空调|寻车|后备箱')

  // 2. Two-page mode on Xiaomi Smart Band 9 / 9 NFC (192x490): watchSwiper visible, centered header, 4 vertical .watch-cell-capsule pills
  const capsuleDual = startLite({ deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' } })
  capsuleDual.hello({ bandDisplay: { twoPage: true, revision: 3 } })
  capsuleDual.reply({ mapped, available: mapped, vehicleName: 'MG 07',
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 174, electricPercent: 41 } })
  assert.equal(capsuleDual.page.layoutProfile, 'capsule')
  assert.equal(capsuleDual.page.useTwoPageShell, true)
  assert.deepEqual(JSON.parse(capsuleDual.stored.get('rect-two-page')), { twoPage: true, revision: 3, pending: false })
  const capsuleDualVisible = walkVisible([capsuleDual.page.template(capsuleDual.page)])
  assert.ok(capsuleDualVisible.some(node => node.id === 'watchSwiper'))
  assert.ok(capsuleDualVisible.some(node => node.classes.includes('watch-connection-row-sb-center')))
  assert.ok(capsuleDualVisible.some(node => node.text === 'MG 07' && node.classes.includes('watch-model-capsule')))
  const capsuleCells = capsuleDualVisible.filter(node => node.classes.includes('watch-cell-capsule'))
  assert.equal(capsuleCells.length, 4)
  assert.equal(capsuleCells.map(node =>
    walk(node.children).find(child => child.classes.includes('watch-cell-label-capsule')).text).join('|'),
  '解锁|开空调|寻车|后备箱')

  // 3. Offline cold reload preserves two-page capsule mode from persisted storage, and live config push toggles back cleanly
  const capsuleOffline = startLite({
    deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' },
    stored: Object.fromEntries(capsuleDual.stored)
  })
  assert.equal(capsuleOffline.page.useTwoPageShell, true)
  capsuleDual.receive({ v: 1, id: 'cfg_cap_off', type: 'config', bandDisplay: { twoPage: false, revision: 4 } })
  assert.equal(capsuleDual.page.useTwoPageShell, false)
  assert.deepEqual(JSON.parse(capsuleDual.stored.get('rect-two-page')), { twoPage: false, revision: 4, pending: false })
})

test('Lite syncs car image and control icons without requesting themes', () => {
  const link = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' } })
  const png = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82])
  link.hello({ features: ['car_image', 'control_icons', 'band_display'] })
  link.reply({
    mapped: ['climate'], available: ['climate'], controlDirections: { climate: 'open' },
    carImageHash: 'car-9pro', carImageChunks: 1,
    actionIcons: { climate: ['climate-9pro', 1] }
  })
  const iconReq = link.sent.at(-1).data
  assert.equal(iconReq.type, 'control_icon')
  assert.equal(iconReq.hash, 'climate-9pro')
  link.receive({ v: 1, id: iconReq.id, type: 'control_icon_reply', hash: 'climate-9pro', index: 0, total: 1,
    data: png.toString('base64') })
  const carReq = link.sent.at(-1).data
  assert.equal(carReq.type, 'car_image')
  assert.equal(carReq.hash, 'car-9pro')
  link.receive({ v: 1, id: carReq.id, type: 'car_image_reply', hash: 'car-9pro', index: 0, total: 1,
    data: png.toString('base64') })
  assert.equal(link.page.carImageHash, 'car-9pro')
  assert.ok(link.page.controlIconUris.climate)
})

test('Lite entry pages/garage redirects circular watches to /round without leaking timers or interconnect traffic', () => {
  for (const deviceInfo of [
    { screenWidth: 466, screenHeight: 466, screenShape: 'circle' },
    { screenWidth: 466, screenHeight: 466 }
  ]) {
    let checkedBeforeMacrotask = false
    const entry = startLite({
      deviceInfo,
      beforeSession(page) {
        // FB-270101-9X8M (Watch H1 E Vela 1.0 SPP_V1): router.replace & onDestroy must NOT fire synchronously inside onInit/onShow/onReady,
        // and Frame 0 before macrotask redirect must mount only 1 root <stack class="page"> (zero scroll/swiper/lv_arc nodes).
        assert.equal(page.redirectedToRound, true)
        assert.equal(page.destroyed, false, 'Page teardown must defer past onInit/onShow/onReady stack')
        const frame0Nodes = walk([page.template(page)])
        assert.equal(frame0Nodes.length, 1, 'Circular redirect entry must mount only root <stack class="page">')
        assert.equal(frame0Nodes[0].classes.includes('page'), true)
        checkedBeforeMacrotask = true
      }
    })
    assert.equal(checkedBeforeMacrotask, true)
    assert.deepEqual(entry.routed, ['/round'])
    assert.equal(entry.page.redirectedToRound, true)
    assert.equal(entry.page.destroyed, true)
    assert.equal(entry.sent.length, 0)
    entry.advance(5000)
    assert.equal(entry.sent.length, 0)
    assert.equal(entry.timersCount(), 0)
  }

  // Deferred async device.getInfo callback (resolving 30ms after onInit/onShow/onReady) also tears down cleanly before 100ms startSession.
  let deferredDeviceSuccess = null
  const delayed = startLite({
    native: {
      '@app-module/system.device': { getInfo({ success }) { deferredDeviceSuccess = success } }
    },
    beforeSession() {
      deferredDeviceSuccess({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' })
    }
  })
  assert.deepEqual(delayed.routed, ['/round'])
  assert.equal(delayed.page.redirectedToRound, true)
  assert.equal(delayed.page.destroyed, true)
  delayed.advance(5000)
  assert.equal(delayed.sent.length, 0)
  assert.equal(delayed.timersCount(), 0)
})

test('Lite pages/round adapts circular watches to native two-page cockpit and multi-column control grid without blocking on stalled storage', () => {
  let resolveStalledCircleDisplay = null
  const link = startLiteRound({
    deviceInfo: { screenWidth: 466, screenHeight: 466, screenShape: 'circle' },
    native: { '@app-module/system.storage': {
      get({ key, success, fail }) {
        if (key === 'circle-two-page') resolveStalledCircleDisplay = success
        else fail()
      },
      set() {}
    } }
  })
  const mapped4 = ['lock', 'cool', 'find', 'window_vent']
  link.hello({ bandDisplay: { twoPage: false, revision: 0 } })
  link.reply({
    mapped: mapped4,
    available: mapped4,
    controlDirections: { lock: 'lock', cool: 'open' },
    vehicle: { totalKm: 775, electricPercent: 86, fuelKm: 673, motion: '已驻车' }
  })
  assert.equal(link.page.layoutProfile, 'circle')
  assert.equal(link.page.homePhase, 'ready')
  assert.equal(link.page.useTwoPageShell, true)
  assert.equal(link.page.showRoundSingle, false)
  assert.match(link.page.ui.confirmation, /confirmation-circle/)
  assert.match(link.page.ui.toast, /toast-circle/)

  const screen = walk([link.page.template(link.page)])
  assert.ok(screen.some(node => node.id === 'watchSwiper'))
  assert.ok(screen.some(node => node.classes.includes('watch-connection-row-circle')))
  assert.ok(screen.some(node => node.classes.includes('watch-controls-spacer')))
  const gridCells = screen.filter(node => node.classes.includes('watch-cell-grid'))
  assert.equal(gridCells.length, 4)
  assert.equal(gridCells.map(node =>
    walk(node.children).find(child => child.classes.includes('watch-cell-label')).text).join('|'),
  '上锁|开降温|寻车|窗微开')

  // 5 mapped controls (Jiyue 3 + 2) render trio cells on circular Page 2 without dropping second/third columns.
  const mapped5 = ['lock', 'climate', 'charge_port', 'trunk', 'window_open']
  link.page.refresh()
  link.reply({
    brand: 'JIYUE',
    mapped: mapped5,
    available: mapped5,
    controlDirections: { lock: 'lock', climate: 'open', charge_port: 'open', window_open: 'open' },
    vehicle: { totalKm: 520, electricPercent: 82, motion: '已驻车' }
  })
  const trioCells = walk([link.page.template(link.page)]).filter(node => node.classes.includes('watch-cell-trio'))
  assert.equal(trioCells.length, 5)

  // Phone explicit single-page switch wins even if stalled storage responds afterwards.
  link.page.refresh()
  link.reply({ bandDisplay: { twoPage: false, revision: 2 }, mapped: mapped4, available: mapped4,
    controlDirections: { lock: 'lock', cool: 'open' } })
  if (resolveStalledCircleDisplay) resolveStalledCircleDisplay('on')
  assert.equal(link.page.useTwoPageShell, false)
  assert.equal(link.page.showRoundSingle, true)

  // Round devices that omit screenShape or stall device.getInfo stay on circle in pages/round from Frame 0.
  const shapeOmitted = startLiteRound({ deviceInfo: { screenWidth: 466, screenHeight: 466 } })
  assert.equal(shapeOmitted.page.layoutProfile, 'circle')
  assert.equal(shapeOmitted.page.useTwoPageShell, true)

  const stalledDevice = startLiteRound({
    native: { '@app-module/system.device': { getInfo() {} } }
  })
  assert.equal(stalledDevice.page.layoutProfile, 'circle')
  stalledDevice.advance(500)
  assert.equal(stalledDevice.page.layoutProfile, 'circle')
  assert.equal(stalledDevice.page.useTwoPageShell, true)
})

test('round Lite syncs single-screen round dial and persists display preference across offline restarts', () => {
  const mapped = ['lock', 'cool', 'find', 'window_vent']
  for (const [diameter, expectedTier] of [[390, 'watch-mileage-page-compact'], [466, 'watch-mileage-page'], [480, 'watch-mileage-page-large']]) {
    const link = startLiteRound({ deviceInfo: { screenWidth: diameter, screenHeight: diameter, screenShape: 'circle' } })
    link.hello({ bandDisplay: { twoPage: true, revision: 2 } })
    link.reply({
      mapped,
      available: mapped,
      controlDirections: { lock: 'unlock', cool: 'open' },
      vehicle: { totalKm: 775, electricPercent: 86, fuelKm: 673, motion: '已驻车' }
    })
    assert.equal(link.page.layoutProfile, 'circle')
    assert.equal(link.page.homePhase, 'ready')
    assert.equal(link.page.useTwoPageShell, true)
    assert.ok(link.page.watchHomeUi.mileagePage.split(' ').includes(expectedTier))
    assert.match(link.page.watchHomeUi.car, /watch-car-circle/)

    // Switch from phone to single-screen circular dial (.round-dial).
    link.page.refresh()
    link.reply({
      bandDisplay: { twoPage: false, revision: 3 },
      mapped,
      available: mapped,
      controlDirections: { lock: 'unlock', cool: 'open' },
      vehicle: { totalKm: 775, electricPercent: 86, fuelKm: 673, motion: '已驻车' }
    })
    assert.equal(link.page.useTwoPageShell, false)
    assert.equal(link.page.showRoundSingle, true)
    const singleNodes = walkVisible([link.page.template(link.page)])
    assert.ok(singleNodes.some(node => node.id === 'circleSingleShell'))
    assert.equal(singleNodes.some(node => node.id === 'watchSwiper'), false)
    assert.ok(walk([link.page.template(link.page)]).some(node => node.id === 'watchSwiper'))
    assert.equal(walk([link.page.template(link.page)]).some(node => node.classes.includes('scroll-page')), false)
    const roundTiles = singleNodes.filter(node => node.classes.includes('round-tile'))
    assert.equal(roundTiles.length, 4)
    assert.equal(roundTiles.filter(node => node.classes.includes('round-tile-lower')).length, 2)
    assert.equal(roundTiles.map(node =>
      walk(node.children).find(child => child.classes.includes('round-tile-label')).text).join('|'),
    '解锁|开降温|寻车|窗微开')

    // Saved preference restores single-screen round dial offline on reopen.
    const savedCircle = link.stored.get('circle-two-page')
    assert.equal(savedCircle, JSON.stringify({ twoPage: false, revision: 3 }))
    const offlineReopen = startLiteRound({
      alreadyOpen: false,
      deviceInfo: { screenWidth: diameter, screenHeight: diameter, screenShape: 'circle' },
      stored: {
        'circle-two-page': savedCircle,
        'vehicle-snapshot': JSON.stringify({ totalKm: 775, electricPercent: 86, fuelKm: 673, motion: '已驻车', updatedAt: 1795482900000 })
      }
    })
    assert.equal(offlineReopen.page.layoutProfile, 'circle')
    assert.equal(offlineReopen.page.useTwoPageShell, false)
    assert.equal(offlineReopen.page.showRoundSingle, true)
    assert.ok(walkVisible([offlineReopen.page.template(offlineReopen.page)]).some(node => node.id === 'circleSingleShell'))
  }
})

test('lite stays on classic dark theme regardless of phone theme updates', () => {
  const link = startLite({ now: new Date(2026, 3, 1, 12, 0).getTime() })
  assert.equal(link.page.hasThemeSurface, false)
  assert.equal(link.page.themeStage, '')

  link.hello({ theme: { themeId: 'alpine', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 } })
  assert.equal(link.page.themeArt, '')
  assert.equal(link.page.hasThemeSurface, false)
  assert.equal(link.page.themeDay, false)
  assert.equal(link.page.themeStage, '')
  assert.equal(link.page.themeIconPath, '/common/images/')

  link.reply({ theme: { themeId: 'alpine', mode: 'fixed', variant: 'night', dayStartMinute: 360, nightStartMinute: 1080 } })
  assert.equal(link.page.themeArt, '')
  assert.equal(link.page.hasThemeSurface, false)
  assert.equal(link.page.themeDay, false)
  assert.equal(link.page.themeStage, '')
  assert.equal(link.page.themeIconPath, '/common/images/')
})

test('lite disables local settings and syncs preferences from the phone', () => {
  const link = startLite({
    stored: {
      'rect-two-page': JSON.stringify({ twoPage: false, revision: 1, pending: true }),
      'control-haptics': 'on'
    }
  })
  assert.equal(link.page.displayPending, false)
  link.page.openSettings()
  link.page.openThemeEditor()
  assert.equal(link.page.settingsOpen, false)
  assert.equal(link.page.themeEditorOpen, false)
  assert.equal(link.page.onBackPress(), false)

  link.hello({ haptics: false, bandDisplay: { twoPage: true, revision: 2 } })
  assert.equal(link.page.hapticsEnabled, false)
  assert.equal(link.stored.get('control-haptics'), 'off')
  assert.equal(link.page.rectTwoPage, true)
  assert.equal(link.page.useTwoPageShell, true)

  // Status sent by lite never pushes local displayPending back to phone.
  const statusReq = link.sent.find(item => item.data.type === 'status')
  assert.equal(statusReq.data.bandDisplay, undefined)

  link.page.select('climate')
  assert.deepEqual(link.pulses, [])

  link.reply({ haptics: true, bandDisplay: { twoPage: false, revision: 0 } })
  assert.equal(link.page.hapticsEnabled, true)
  assert.equal(link.stored.get('control-haptics'), 'on')
  assert.equal(link.page.rectTwoPage, false)

  link.page.select('climate')
  assert.deepEqual(link.pulses, ['short'])

  const liteSource = readFileSync(path.join(__dirname, '../src/pages/garage/lite.ux'), 'utf8')
  const liteRoundSource = readFileSync(path.join(__dirname, '../src/pages/garage/lite-round.ux'), 'utf8')
  const sharedBaseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')
  for (const source of [liteSource, liteRoundSource]) {
    assert.equal(/focusable=|enableswipe=|position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:|background-color:\s*\{\{/.test(source), false)
    assert.match(source, /show="\{\{ !useTwoPageShell \}\}"/)
    assert.match(source, /show="\{\{ useTwoPageShell \}\}"/)
  }
  assert.equal(/circleSingleShell|round-dial|\.round-|-circle/.test(liteSource), false)
  assert.equal(/scroll-page|tile-capsule|watch-cell-rect/.test(liteRoundSource), false)
  assert.equal(/position:\s*absolute|letter-spacing:|transform:|flex:|flex-grow:/.test(sharedBaseCss), false)
  assert.equal(/flex:\s*1|flexGrow:\s*0/.test(compiledGarage), false)
  assert.equal(/flex:\s*1|flexGrow:\s*0/.test(compiledRound), false)
  const { package: appPackage, features: fullFeatures, router: fullRouter } = require('../src/manifest.json')
  assert.equal(fullFeatures.some(item => item.name === 'system.router'), false)
  assert.deepEqual(Object.keys(fullRouter.pages), ['pages/garage'])
  const { versionName } = require('../lite-version.json')
  const liteRpkPath = path.join(__dirname, `../dist/${appPackage}.lite.${versionName}.rpk`)
  assert.equal(existsSync(liteRpkPath), true)
  assert.ok(statSync(liteRpkPath).size < 512 * 1024)
})

test('wearable motion dots distinguish parked, driving, charging, warning and unknown states', () => {
  const link = startLite()
  for (const [motion, color, dotClass] of [
    ['已驻车', '#53b9f5', 'motion-dot-parked'],
    ['行驶中', '#55d8c8', 'motion-dot-driving'],
    ['正在充电', '#c7a7ff', 'motion-dot-charging'],
    ['已驻车 · 车窗未关', '#ffb16a', 'motion-dot-warning'],
    ['状态未知', '#8999a6', 'motion-dot-unknown']
  ]) {
    link.page.showVehicle({ motion })
    assert.equal(link.page.motionDotColor, color)
    assert.equal(link.page.motionDotClass, dotClass)
  }
})


test('external brand receives read-only vehicle status', () => {
  const link = startLite()
  link.hello({ brand: 'LIXIANG', brandName: '理想汽车' })
  const wire = process.env.POCKET_BRAND_PACK_V1_WIRE
  link.reply(wire ? { ...JSON.parse(Buffer.from(wire, 'base64').toString('utf8')), id: link.sent.at(-1).data.id }
    : { brand: 'LIXIANG', brandName: '理想汽车', available: [], mapped: [],
    controlNotice: '当前品牌仅支持读取车况',
    vehicle: { electricKm: 123, fuelKm: 456, electricPercent: 71, updatedAt: 1700000000000 } })
  assert.equal(link.page.brand, 'LIXIANG')
  assert.equal(link.page.brandName(), '理想汽车')
  assert.equal(link.page.available.length, 0)
  assert.equal(link.page.mapped.length, 0)
  assert.equal(link.page.electric, '123')
  assert.equal(link.page.fuel, '456')
  assert.equal(link.page.electricPercent, 71)
})

test('Changan dual-lock and climate_toggle render all four tiles without false active lock highlight', () => {
  const link = startLite()
  link.hello({ brand: 'CHANGAN', brandName: '长安引力域' })
  const mapped = ['lock', 'unlock', 'climate_toggle', 'find']
  link.reply({
    brand: 'CHANGAN',
    brandName: '长安引力域',
    brandControls: true,
    mapped,
    available: mapped,
    lockState: '',
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 289, fuelPercent: 45, motion: '', updatedAt: 1766015520000, updatedLabel: '更新于 2026.12.18 07:52' }
  })
  const tiles = Array.from(link.page.displayRows).flatMap(r => [r.first, r.second, r.third]).filter(t => t && t.id)
  assert.deepEqual(JSON.parse(JSON.stringify(tiles.map(t => [t.id, t.label, t.isAvailable, t.isActive]))), [
    ['lock', '上锁', true, false],
    ['unlock', '解锁', true, false],
    ['climate_toggle', '空调', true, false],
    ['find', '寻车', true, false]
  ])
  assert.equal(tiles[0].icon, '/common/images/lock.png')
  assert.equal(tiles[1].icon, '/common/images/lock-open.png')
  assert.equal(tiles[2].icon, '/common/images/climate.png')
  assert.equal(tiles[3].icon, '/common/images/find.png')

  link.advance(12000)
  link.reply({
    brand: 'CHANGAN',
    brandName: '长安引力域',
    brandControls: true,
    mapped,
    available: mapped,
    lockState: '',
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 510, fuelPercent: 65, motion: '车锁未关', updatedAt: 1766026980000, updatedLabel: '更新于 2026.12.18 11:03' }
  })
  const unlockedTiles = Array.from(link.page.displayRows).flatMap(r => [r.first, r.second, r.third]).filter(t => t && t.id)
  assert.equal(unlockedTiles[0].isActive, true)
  assert.equal(unlockedTiles[1].isActive, false)
})

test('slow Changan prepare survives 8 seconds and expires at 13 seconds', () => {
  for (const [capability, timeout] of [[true, 13000], [undefined, 13000], [false, 8000]]) {
    const link = startLite()
    link.hello({ brand: 'CHANGAN' })
    link.reply({ brand: 'CHANGAN', brandControls: true, refreshBeforePrepare: capability,
      available: ['unlock'], mapped: ['unlock'], vehicle: { electricKm: 123 } })
    link.page.select('unlock')
    const request = link.sent.at(-1).data
    assert.equal(request.type, 'prepare')
    assert.equal(request.brand, 'CHANGAN')
    link.advance(timeout - 1)
    assert.equal(link.page.pending?.id, request.id)
    link.advance(1)
    assert.notEqual(link.page.pending?.id, request.id)
  }
})

test('control-enabled Li Auto pack shows authorized driving with explicit direction', () => {
  const link = startLite()
  link.hello({ brand: 'LIXIANG', brandName: '理想汽车' })
  const wire = process.env.POCKET_BRAND_PACK_WIRE
  link.reply(wire ? { ...JSON.parse(Buffer.from(wire, 'base64').toString('utf8')), id: link.sent.at(-1).data.id }
    : { brand: 'LIXIANG', brandName: '理想汽车', brandControls: true, available: ['li_remote'], mapped: ['li_remote'],
      controlDirections: { li_remote: 'open' }, vehicle: { electricKm: 123, electricPercent: 71 } })
  assert.equal(link.page.brand, 'LIXIANG')
  assert.ok(link.page.available.includes('li_remote'))
  assert.ok(link.page.mapped.includes('li_remote'))
  assert.equal(link.page.controlDirections.li_remote, 'open')
  link.page.select('li_remote')
  const prepare = link.sent.at(-1).data
  assert.equal(prepare.type, 'prepare')
  assert.equal(prepare.brand, 'LIXIANG')
  assert.equal(prepare.controlDirection, 'open')
  const token = 'a'.repeat(36)
  link.reply({ brand: 'LIXIANG', brandControls: true, available: ['li_remote'], mapped: ['li_remote'],
    controlDirections: { li_remote: 'open' }, status: 'confirm', confirmationRequired: true,
    action: 'li_remote', token, message: '授权驾驶' })
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.token, token)
})

test('Chery external pack renders directional engine and sunroof switches in Lite', () => {
  const link = startLite()
  link.hello({ brand: 'CHERY', brandName: '奇瑞汽车' })
  const mapped = ['engine', 'lock', 'climate', 'sunroof']
  link.reply({
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    brandControls: true,
    mapped,
    available: mapped,
    lockState: 'locked',
    controlDirections: { engine: 'open', lock: 'unlock', climate: 'close', sunroof: 'close' },
    vehicle: { totalKm: 288, fuelPercent: 78, electricPercent: 19, motion: '车窗未关', updatedAt: 1762164000000, updatedLabel: '11/03 18:00更新' }
  })
  const tiles = Array.from(link.page.displayRows).map(r => r.first).filter(t => t && t.id)
  assert.deepEqual(JSON.parse(JSON.stringify(tiles.map(t => [t.id, t.label, t.isAvailable, t.isActive]))), [
    ['engine', '开发动机', true, false],
    ['lock', '解锁', true, false],
    ['climate', '关空调', true, true],
    ['sunroof', '关天窗', true, true]
  ])
})

test('Jiyue keeps the charge port and window and refuses missing direction', () => {
  const mapped = ['lock', 'trunk', 'find', 'charge_port', 'window_vent']
  for (const direction of ['open', 'close', undefined]) {
    const link = startLite({ deviceInfo: { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' } })
    assert.equal(link.page.layoutProfile, 'capsule')
    link.hello({ brand: 'JIYUE', brandName: '极越汽车' })
    const controls = { brand: 'JIYUE', brandControls: true, mapped, available: mapped,
      controlDirections: { lock: 'unlock', window_vent: 'open', charge_port: direction } }
    link.reply(controls)
    const tiles = Array.from(link.page.displayRows).flatMap(row => [row.first, row.second, row.third]).filter(t => t && t.id)
    assert.deepEqual(tiles.map(t => t.id), mapped)
    const port = tiles[3]
    assert.match(port.icon, /lynk-charge-port[.]png$/)
    assert.equal(port.isActive, direction === 'close')
    const before = link.sent.length
    link.page.select(port.id)
    if (!direction) {
      assert.equal(link.sent.length, before)
      continue
    }
    assert.equal(port.label, direction === 'open' ? '开充电口' : '关充电口')
    const prepare = link.sent.at(-1).data
    assert.equal(prepare.type, 'prepare')
    assert.equal(prepare.brand, 'JIYUE')
    assert.equal(prepare.controlDirection, direction)
    link.reply({ ...controls, status: 'confirm', action: port.id, token: 'c'.repeat(36), message: port.label })
    link.page.cancel()
    assert.equal(link.sent.at(-1).data.type, 'cancel')
    assert.equal(link.sent.some(item => item.data.type === 'execute'), false)
  }
})

test('Lite keeps five offline slots only for Jiyue and cannot prepare from cached data', () => {
  const mapped = ['lock', 'trunk', 'find', 'charge_port', 'window_vent']
  for (const brand of ['JIYUE', 'CHERY']) {
    const link = startLite({ alreadyOpen: false, stored: {
      'vehicle-snapshot': JSON.stringify({ brand, mapped, electricKm: 88, updatedAt: 1795482900000 })
    } })
    assert.deepEqual(Array.from(link.page.mapped), brand === 'JIYUE' ? mapped : mapped.slice(0, 4))
    link.page.select('charge_port')
    assert.equal(link.sent.some(item => ['prepare', 'execute'].includes(item.data.type)), false)
  }
})

test('Lite keeps watchSwiper permanently mounted from Frame 0 and switches single and dual screen visibility with show', () => {
  const link = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' } })
  const allNodes = () => walk([link.page.template(link.page)])
  const visible = () => walkVisible([link.page.template(link.page)])

  // Frame 0 before phone reply: watchSwiper is already mounted in the VDOM tree (hidden via show=false).
  assert.ok(allNodes().some(node => node.id === 'watchSwiper'))
  assert.equal(visible().some(node => node.id === 'watchSwiper'), false)
  assert.ok(visible().some(node => node.classes.includes('home-screen')))

  link.hello({ bandDisplay: { twoPage: false, revision: 1 } })
  link.reply({ vehicle: { totalKm: 280 } })
  assert.equal(link.page.useTwoPageShell, false)
  assert.ok(allNodes().some(node => node.id === 'watchSwiper'))
  assert.equal(visible().some(node => node.id === 'watchSwiper'), false)
  assert.ok(visible().some(node => node.classes.includes('home-screen')))

  link.page.syncStatus()
  link.reply({ bandDisplay: { twoPage: true, revision: 2 } })
  assert.equal(link.page.useTwoPageShell, true)
  assert.ok(visible().some(node => node.id === 'watchSwiper'))
  assert.equal(visible().some(node => node.classes.includes('home-screen')), false)

  link.page.syncStatus()
  link.reply({ bandDisplay: { twoPage: false, revision: 3 } })
  assert.equal(link.page.useTwoPageShell, false)
  assert.ok(allNodes().some(node => node.id === 'watchSwiper'))
  assert.equal(visible().some(node => node.id === 'watchSwiper'), false)
  assert.ok(visible().some(node => node.classes.includes('home-screen')))
})

test('disabling switchStateCheck and wearable confirmation dispatches directionless control in one tap', () => {
  const link = startLite()
  link.hello({ brand: 'BYD', brandName: '比亚迪' })
  link.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    refreshBeforePrepare: false,
    switchStateCheck: false,
    mapped: ['lock', 'climate', 'find'],
    available: ['lock', 'climate', 'find'],
    controlDirections: {},
    vehicle: { totalKm: 410, electricPercent: 82, motion: '驻车', updatedAt: 1762164000000 }
  })
  assert.deepEqual(Array.from(link.page.available), ['lock', 'climate', 'find'])
  link.page.select('lock')
  const prepare = link.sent.at(-1).data
  assert.equal(prepare.type, 'prepare')
  assert.equal(prepare.action, 'lock')
  const token = 'b'.repeat(36)
  link.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    switchStateCheck: false,
    mapped: ['lock', 'climate', 'find'],
    available: ['lock', 'climate', 'find'],
    controlDirections: {},
    status: 'confirm',
    confirmationRequired: false,
    action: 'lock',
    token,
    message: '闭锁'
  })
  const execute = link.sent.at(-1).data
  assert.equal(execute.type, 'execute')
  assert.equal(execute.action, 'lock')
  assert.equal(execute.token, token)
})

test('Lite capsule CSS uses concentric horizontal stadium pills with frosted circular icon orbs and 90px stadium confirmation buttons', () => {
  const sharedBaseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')
  const liteSource = readFileSync(path.join(__dirname, '../src/pages/garage/lite.ux'), 'utf8')
  assert.match(sharedBaseCss, /\.tile-capsule\s*\{[^}]*width:\s*298px;[^}]*height:\s*132px;[^}]*border-radius:\s*48px;[^}]*flex-direction:\s*row;/)
  assert.match(sharedBaseCss, /\.tile-symbol-capsule\s*\{[^}]*width:\s*68px;[^}]*height:\s*68px;[^}]*border-radius:\s*34px;/)
  assert.match(sharedBaseCss, /\.confirm-actions-capsule\s*\{[^}]*flex-direction:\s*column;/)
  assert.match(sharedBaseCss, /\.cancel-button-capsule\s*\{[^}]*margin-top:\s*14px;/)
  assert.match(liteSource, /\.confirm-button-capsule,\s*\.cancel-button-capsule\s*\{[^}]*width:\s*100%;[^}]*height:\s*90px;[^}]*border-radius:\s*45px;/)
})

test('Lite syncs long_press trigger mode, charges for 700ms to auto-execute without dialog, cancels on scroll, and hints on short tap', () => {
  const link = startLite({
    now: 1700000000000,
    deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'rect' }
  })
  link.hello({ trigger: 'long_press' })
  link.reply({
    mapped: ['climate', 'trunk'],
    available: ['climate', 'trunk'],
    controlDirections: { climate: 'open' },
    vehicle: { totalKm: 360 }
  })
  assert.equal(link.page.triggerMode, 'long_press')
  assert.equal(link.stored.get('control-trigger'), 'long_press')

  const findClimateTile = () => walk([link.page.template(link.page)]).find(node =>
    node.classes.includes('tile-capsule')
    && walk(node.children).some(child => child.text === '开空调'))

  // 1. Short tap (< 700ms) does not dispatch and shows friendly hint
  let tile = findClimateTile()
  tile.events.touchstart({ touches: [{ identifier: 1, clientX: 80, clientY: 200 }] })
  assert.equal(link.page.holdingAction, 'climate')
  assert.ok(link.page.holdProgress > 0)
  link.advance(280)
  tile.events.touchend({ changedTouches: [{ identifier: 1, clientX: 82, clientY: 203 }] })
  tile.events.click({})
  assert.equal(link.page.holdingAction, '')
  assert.equal(link.page.holdProgress, 0)
  assert.equal(link.page.toastText, '请长按按钮执行车控')
  assert.equal(link.sent.some(item => item.data.type === 'prepare'), false)

  // 2. Scroll move (> 12px) cancels hold immediately without toast or dispatch
  link.advance(900)
  link.page.clearToast()
  tile = findClimateTile()
  tile.events.touchstart({ touches: [{ identifier: 2, clientX: 80, clientY: 200 }] })
  link.advance(140)
  assert.ok(link.page.holdProgress > 16)
  tile.events.touchmove({ touches: [{ identifier: 2, clientX: 80, clientY: 220 }] })
  assert.equal(link.page.holdingAction, '')
  assert.equal(link.page.holdProgress, 0)
  link.advance(800)
  tile.events.touchend({ changedTouches: [{ identifier: 2, clientX: 80, clientY: 220 }] })
  assert.equal(link.page.toastText, '')
  assert.equal(link.sent.some(item => item.data.type === 'prepare'), false)

  // 3. Full 700ms hold (140ms * 5) vibrates, sends prepare, and auto-chains execute without confirm dialog
  link.advance(900)
  tile = findClimateTile()
  tile.events.touchstart({ touches: [{ identifier: 3, clientX: 80, clientY: 200 }] })
  link.advance(140 * 4)
  assert.equal(link.sent.some(item => item.data.type === 'prepare'), false)
  assert.ok(walk([link.page.template(link.page)]).some(node => node.classes.includes('tile-hold-fill')))
  link.advance(140)
  tile.events.touchend({ changedTouches: [{ identifier: 3, clientX: 80, clientY: 200 }] })
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  assert.equal(link.sent.at(-1).data.action, 'climate')
  const token = 'd'.repeat(36)
  link.reply({
    mapped: ['climate', 'trunk'],
    available: ['climate', 'trunk'],
    controlDirections: { climate: 'open' },
    status: 'confirm',
    confirmationRequired: true,
    action: 'climate',
    token,
    message: '开启空调'
  })
  assert.equal(link.page.confirmTitle, '')
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.token, token)
  link.reply({ status: 'dispatched', message: '已发送命令' })
  assert.equal(link.page.toastText, '已发送「开启空调」')

  // 4. Live config push switches back to dialog mode immediately and persists
  link.receive({ v: 1, id: 'cfg_live01', type: 'config', trigger: 'dialog', haptics: true })
  assert.equal(link.page.triggerMode, 'dialog')
  assert.equal(link.stored.get('control-trigger'), 'dialog')
  link.advance(900)
  findClimateTile().events.click({})
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  link.reply({
    mapped: ['climate', 'trunk'],
    available: ['climate', 'trunk'],
    controlDirections: { climate: 'open' },
    status: 'confirm',
    confirmationRequired: true,
    action: 'climate',
    token: 'e'.repeat(36),
    message: '开启空调'
  })
  assert.equal(link.page.confirmTitle, '开启空调')
})

test('Lite exposes stateless tapActions and li_wheel on external brandpacks with switchStateCheck enabled', () => {
  const link = startLite()
  link.hello({ brand: 'HAJIRUI', brandName: '哈基瑞（奇瑞）' })
  link.reply({
    brand: 'HAJIRUI',
    brandName: '哈基瑞（奇瑞）',
    brandControls: true,
    refreshBeforePrepare: false,
    mapped: ['lock', 'unlock', 'defrost', 'li_wheel'],
    available: ['lock', 'unlock', 'defrost', 'li_wheel'],
    tapActions: ['defrost', 'li_wheel'],
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 417, electricPercent: 85, motion: '已锁车 · 车窗已关', updatedAt: 1762164000000 }
  })
  assert.deepEqual(Array.from(link.page.mapped), ['lock', 'unlock', 'defrost', 'li_wheel'])
  assert.deepEqual(Array.from(link.page.available), ['lock', 'unlock', 'defrost', 'li_wheel'])
  link.page.select('defrost')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  assert.equal(link.sent.at(-1).data.action, 'defrost')
})

test('Lite omits fake default car images across capsule scroll and two-page shells until a real car image syncs', () => {
  const files = new Map()
  const capsule = startLite({
    deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' },
    native: {
      '@app-module/system.file': {
        writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() }
      }
    }
  })
  capsule.hello({ brand: 'CHANGAN', brandName: '长安引力域', features: ['confirm', 'car_image'] })
  capsule.reply({
    brand: 'CHANGAN',
    brandName: '长安引力域',
    brandControls: true,
    mapped: ['lock', 'unlock'],
    available: ['lock', 'unlock'],
    vehicle: { totalKm: 320, fuelPercent: 55, updatedAt: 1766026980000 }
  })
  const render = link => walk([link.page.template(link.page)])
  const capsuleNodes = render(capsule)
  assert.equal(capsule.page.hasRealCarImage, false)
  assert.equal(capsuleNodes.some(node => node.classes.includes('vehicle-image')), false)
  assert.ok(capsuleNodes.some(node => node.classes.includes('range-no-car') && node.classes.includes('range-capsule-no-car')))

  const dual = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' },
    native: {
      '@app-module/system.file': {
        writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() }
      }
    }
  })
  dual.hello({ features: ['confirm', 'car_image'], bandDisplay: { twoPage: true, revision: 1 } })
  dual.reply({ vehicle: { totalKm: 520, electricKm: 120, fuelKm: 400 }, carImageHash: 'litephoto1', carImageChunks: 1 })
  const beforeSync = render(dual)
  assert.equal(beforeSync.some(node => node.classes.includes('watch-car')), false)
  assert.ok(beforeSync.some(node => node.classes.includes('watch-home-top-no-car')))
  assert.ok(beforeSync.some(node => node.classes.includes('watch-hero-header-no-car')))

  dual.receive({ v: 1, id: dual.sent.at(-1).data.id, type: 'car_image_reply', hash: 'litephoto1', index: 0, total: 1, data: 'YWJj' })
  const afterSync = render(dual)
  assert.equal(dual.page.hasRealCarImage, true)
  assert.equal(afterSync.find(node => node.classes.includes('watch-car')).src, 'internal://files/car_litephoto1.png')
  assert.equal(afterSync.some(node => node.classes.includes('watch-home-top-no-car')), false)
})

test('Lite resumes interrupted car image chunks across 30s screen-off auto-exit without re-requesting chunk 0', () => {
  const files = new Map()
  const makeFileApi = () => ({
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() },
      delete({ uri }) { files.delete(uri) }
    }
  })

  const first = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' },
    native: makeFileApi()
  })
  first.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'car_image'], autoExitSeconds: 30, trigger: 'long_press' })
  first.reply({
    brand: 'ZEEKR', brandName: '极氪',
    mapped: ['find'], available: ['find'],
    vehicle: { totalKm: 212, updatedAt: 1766027000000 },
    carImageHash: 'zeekr_87', carImageChunks: 3
  })
  let req = first.sent.at(-1).data
  assert.equal(req.type, 'car_image')
  assert.equal(req.index, 0)
  first.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'zeekr_87', index: 0, total: 3, data: 'YWJj' })
  req = first.sent.at(-1).data
  assert.equal(req.index, 1)
  first.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'zeekr_87', index: 1, total: 3, data: 'ZGVm' })

  // User drops wrist before chunk 2 finishes; 30s auto-exit closes app and next launch cold-starts from stored state
  first.page.onHide()

  const second = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' },
    stored: Object.fromEntries(first.stored),
    native: makeFileApi()
  })
  second.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'car_image'], autoExitSeconds: 30 })
  second.reply({
    brand: 'ZEEKR', brandName: '极氪',
    mapped: ['find'], available: ['find'],
    vehicle: { totalKm: 212, updatedAt: 1766027000000 },
    carImageHash: 'zeekr_87', carImageChunks: 3
  })
  req = second.sent.at(-1).data
  assert.equal(req.type, 'car_image')
  assert.equal(req.index, 2, 'Lite cold start must resume at chunk 2 instead of re-downloading chunk 0')
  second.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'zeekr_87', index: 2, total: 3, data: 'Z2hp' })
  assert.equal(second.page.carImageSrc, 'internal://files/car_zeekr_87.png')

  // Subsequent cold start hits saved cache immediately with zero car_image requests
  const third = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' },
    stored: Object.fromEntries(second.stored),
    native: makeFileApi()
  })
  third.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'car_image'], autoExitSeconds: 30 })
  third.reply({
    brand: 'ZEEKR', brandName: '极氪',
    mapped: ['find'], available: ['find'],
    vehicle: { totalKm: 212, updatedAt: 1766027000000 },
    carImageHash: 'zeekr_87', carImageChunks: 3
  })
  assert.equal(third.sent.some(item => item.data.type === 'car_image'), false)
  assert.equal(third.page.carImageSrc, 'internal://files/car_zeekr_87.png')
})

test('garage templates label cruising range as 总续航 instead of 总里程', () => {
  const fs = require('node:fs')
  const path = require('node:path')
  for (const file of ['index.ux', 'lite.ux']) {
    const template = fs.readFileSync(path.join(__dirname, '..', 'src', 'pages', 'garage', file), 'utf8')
    assert.ok(template.includes('总续航:'), `${file} must label totalKm as 总续航`)
    assert.ok(!template.includes('总里程:'), `${file} must not mislabel totalKm as 总里程`)
  }
})

test('GWM pure-fuel 4x2 without range km (FB-261229-Y625/PY3Z) falls back to fuelPercent hero across Lite 9 Pro and Standard instead of — km', () => {
  const liteBand9Pro = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' }
  })
  liteBand9Pro.hello({ brand: 'GWM', brandName: '长城汽车' })
  liteBand9Pro.reply({
    brand: 'GWM',
    brandName: '长城汽车',
    vehicleName: '哈弗大狗',
    dial: { rev: 1, rectStyle: 'crown_arc' },
    vehicle: {
      fuelPercent: 50,
      motion: '已锁车',
      updatedLabel: '19:22',
      updatedAt: 1800000050000
    }
  })
  assert.equal(liteBand9Pro.page.total, '50')
  assert.equal(liteBand9Pro.page.totalUnit, '%')
  assert.equal(liteBand9Pro.page.isPureFuelPercentHero, true)
  const scrollNodes = walkVisible([liteBand9Pro.page.template(liteBand9Pro.page)])
  assert.ok(scrollNodes.some(n => typeof n.text === 'string' && n.text.includes('当前油量:')))
  assert.ok(scrollNodes.some(n => n.text === '50'))
  assert.equal(scrollNodes.some(n => typeof n.text === 'string' && n.text.includes('总续航:')), false)

  // Switching Band 9 Pro to two-page crown_arc keeps hero 50% and maps perimeter arc to fuel channel (never ev!)
  liteBand9Pro.page.refresh()
  liteBand9Pro.reply({
    brand: 'GWM',
    brandName: '长城汽车',
    vehicleName: '哈弗大狗',
    bandDisplay: { twoPage: true, revision: 2 },
    dial: { rev: 2, rectStyle: 'crown_arc' },
    vehicle: {
      fuelPercent: 50,
      motion: '已锁车',
      updatedLabel: '19:22',
      updatedAt: 1800000051000
    }
  })
  assert.equal(liteBand9Pro.page.useTwoPageShell, true)
  assert.equal(liteBand9Pro.page.total, '50')
  assert.equal(liteBand9Pro.page.totalUnit, '%')
  assert.equal(liteBand9Pro.page.squareBandDial.channel, 'fuel')
  assert.equal(liteBand9Pro.page.squareBandDial.primaryPct, 50)
})

test('GWM PHEV falls back to electricKm + fuelKm when totalKm is omitted due to odometer label', () => {
  const link = startLite()
  link.hello({ brand: 'GWM', brandName: '长城汽车' })
  link.reply({
    brand: 'GWM',
    brandName: '长城汽车',
    brandControls: true,
    mapped: ['unlock', 'lock', 'climate'],
    available: ['unlock', 'lock', 'climate'],
    vehicle: { electricKm: 120, fuelKm: 650, electricPercent: 80, updatedAt: 1766484846000, updatedLabel: '12-23 18:14' }
  })
  assert.equal(link.page.total, '770')
  assert.equal(link.page.totalUnit, '\u00a0km')
  assert.equal(link.page.electric, '120')
  assert.equal(link.page.fuel, '650')
})

test('Lite hides empty range skeleton on first open, opens 3-step setup guide, and triggers open_phone when connected without widget', () => {
  const link = startLite({ alreadyOpen: true, deviceInfo: {
    screenWidth: 336, screenHeight: 480, screenShape: 'rect'
  } })
  const render = () => walkVisible([link.page.template(link.page)])
  assert.equal(link.page.needsLiteSetupCard, true)
  // Empty cruising range card and duplicate 等待车况 must not be exposed on uninitialized screen
  assert.equal(render().some(n => n.text === '等待车况'), false)
  assert.ok(render().some(n => n.text === '点击同步'))
  const guideBtn = render().find(n => n.text === '设置指引')
  assert.ok(guideBtn)
  guideBtn.events.click({})
  assert.equal(link.page.setupGuideOpen, true)
  assert.ok(render().some(n => typeof n.text === 'string' && n.text.includes('otrong.com')))
  link.page.closeSetupGuide()
  assert.equal(link.page.setupGuideOpen, false)

  // Connect to phone that has not configured any car widget yet -> offers 在手机上打开
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'open_phone'], brand: 'ZEEKR', brandName: '极氪' })
  link.reply({ brand: 'ZEEKR', brandName: '极氪', mapped: [], available: [], vehicle: {} })
  assert.equal(link.page.needsLiteSetupCard, true)
  assert.ok(render().some(n => n.text === '手机已连接 · 待绑车'))
  const openPhoneBtn = render().find(n => n.text === '在手机上打开')
  assert.ok(openPhoneBtn)
  openPhoneBtn.events.click({})
  assert.equal(link.sent.at(-1).data.type, 'open_phone')
  link.reply({ brand: 'ZEEKR', brandName: '极氪', status: 'notified', message: '已向手机发送通知，点开即可绑定极氪组件', mapped: [], available: [], vehicle: {} })
  assert.equal(link.page.toastText, '已向手机发送通知，点开即可绑定极氪组件')
})


test('Lite supports multi-vehicle top-title wrist garage switching and long-press quick cycle', () => {
  const link = startLite({ alreadyOpen: true, deviceInfo: {
    screenWidth: 192, screenHeight: 490, screenShape: 'rect'
  } })
  link.hello({
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle'],
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_galaxy'
  })
  link.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_galaxy',
    vehicleName: '星耀8',
    vehicles: [
      { id: 'veh_galaxy', name: '星耀8', type: 'car', metric: '1308 km' },
      { id: 'veh_yadea', name: '雅迪冠能', type: 'two_wheel', metric: '72 km' }
    ],
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' },
    vehicle: { totalKm: 1308, updatedAt: 1700001400000, updatedLabel: '10:05' }
  })
  assert.equal(link.page.canSwitchVehicles, true)
  assert.equal(link.page.vehicleTitleDisplay, '星耀8 ▾')
  link.page.onVehicleTitleLongPress({})
  assert.equal(link.sent.at(-1).data.type, 'switch_vehicle')
  assert.equal(link.sent.at(-1).data.vehicleId, 'veh_yadea')
})

test('Lite applies bandDisplay, vehicleName, and in-flight status preemption on live config push and bundles settings.png fallback', () => {
  const link = startLite({ alreadyOpen: true, deviceInfo: {
    screenWidth: 336, screenHeight: 480, screenShape: 'rect'
  } })
  link.hello({
    features: ['confirm', 'cancel', 'refresh', 'band_display'],
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk08'
  })
  link.reply({
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk08',
    vehicleName: '我的座驾',
    bandDisplay: { twoPage: false, revision: 1 },
    dial: { rev: 1, title: true },
    mapped: ['lynk_unlock', 'lynk_window', 'lynk_kjck'],
    available: ['lynk_unlock', 'lynk_window', 'lynk_kjck'],
    controlLabels: { lynk_unlock: '通风', lynk_window: '寻车', lynk_kjck: '车锁' },
    controlStates: { lynk_unlock: 'open', lynk_window: 'ready', lynk_kjck: 'unlocked' },
    vehicle: { totalKm: 920, electricKm: 185, electricPercent: 80, fuelKm: 735, updatedAt: 1735142000000 }
  })
  assert.equal(link.page.useTwoPageShell, false)
  assert.equal(link.page.vehicleName, '我的座驾')
  // Custom Lynk short label not in LYNK_ICONS falls back to /common/images/settings.png
  assert.equal(link.page.displayRows[0].first.icon, '/common/images/settings.png')

  // 1) Live config push toggles twoPage + updates vehicleName immediately without dial.rev bump
  link.receive({
    v: 1,
    id: 'cfg_mzlx_display',
    type: 'config',
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk08',
    vehicleName: '领克 08',
    trigger: 'dialog',
    haptics: true,
    bandDisplay: { twoPage: true, revision: 2 },
    dial: { rev: 1, title: true }
  })
  assert.equal(link.page.rectTwoPage, true)
  assert.equal(link.page.useTwoPageShell, true)
  assert.equal(link.page.vehicleName, '领克 08')

  // 2) If a status poll is already in flight when phone pushes dial.rev=2, pre-empt stale status immediately
  link.page.syncStatus()
  const staleStatusId = link.sent.at(-1).data.id
  assert.equal(link.sent.at(-1).data.type, 'status')
  link.receive({
    v: 1,
    id: 'cfg_mzlx_rev2',
    type: 'config',
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk08',
    vehicleName: '领克 08 EM-P',
    trigger: 'dialog',
    haptics: true,
    bandDisplay: { twoPage: true, revision: 2 },
    dial: { rev: 2, scale: 'L', title: true }
  })
  assert.equal(link.page.dialScale, 'L')
  assert.equal(link.page.vehicleName, '领克 08 EM-P')
  assert.equal(link.sent.at(-1).data.type, 'status')
  assert.notEqual(link.sent.at(-1).data.id, staleStatusId)

  // 3) Verify built Lite RPK bundles common/images/settings.png for custom Lynk slots while omitting back.png (pure JS ZIP parser, Windows/POSIX safe)
  const { package: appPackage } = require('../src/manifest.json')
  const { versionName } = require('../lite-version.json')
  const liteRpkPath = path.join(__dirname, `../dist/${appPackage}.lite.${versionName}.rpk`)
  const zipBuf = readFileSync(liteRpkPath)
  let eocd = -1
  for (let i = zipBuf.length - 22; i >= Math.max(0, zipBuf.length - 65557); i--) {
    if (zipBuf.readUInt32LE(i) === 0x06054b50) { eocd = i; break }
  }
  assert.ok(eocd >= 0, 'Lite RPK must contain valid ZIP EOCD header')
  const cdCount = zipBuf.readUInt16LE(eocd + 10)
  let cdOffset = zipBuf.readUInt32LE(eocd + 16)
  const entries = []
  for (let n = 0; n < cdCount; n++) {
    assert.equal(zipBuf.readUInt32LE(cdOffset), 0x02014b50)
    const nameLen = zipBuf.readUInt16LE(cdOffset + 28)
    const extraLen = zipBuf.readUInt16LE(cdOffset + 30)
    const commentLen = zipBuf.readUInt16LE(cdOffset + 32)
    entries.push(zipBuf.slice(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8'))
    cdOffset += 46 + nameLen + extraLen + commentLen
  }
  assert.equal(entries.includes('common/images/settings.png'), true)
  assert.equal(entries.includes('common/images/back.png'), false)
})

test('Lite left-swipe opens pre-focused vehicle picker for multi-car fleets and ignores settings fallback on single-car fleets', () => {
  const link = startLite({
    deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' }
  })
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'switch_vehicle'] })
  link.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1200, updatedAt: 1700001500000 }
  })
  // Single car in Lite: no settings screen exists -> left swipe safely returns false
  assert.equal(link.page.handleHomeLeftSwipe(), false)
  assert.equal(link.page.vehiclePickerOpen, false)

  link.page.syncStatus()
  link.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    vehicles: [
      { id: 'veh_1', name: '星耀8', type: 'car', metric: '1200 km' },
      { id: 'veh_2', name: '九号 F90M', type: 'two_wheel', metric: '65 km' }
    ],
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1200, updatedAt: 1700001505000 }
  })
  // Home screen must NOT bind @swipe on any visible node so Vela native right-swipe-to-watchface works
  const homeNodes = walk([link.page.template(link.page)])
  assert.equal(homeNodes.some(n => n.events && n.events.swipe), false)
  assert.equal(link.page.onBackPress(), false)

  // Right-swipe and left-edge start are ignored by JS touch recognizer so system back exits cleanly
  link.page.onHomeScrollTouchStart({ touches: [{ identifier: 0, clientX: 16, clientY: 200 }] })
  assert.equal(link.page.onHomeTouchEnd({ changedTouches: [{ identifier: 0, clientX: 180, clientY: 202 }] }), false)
  link.page.onHomeScrollTouchStart({ touches: [{ identifier: 0, clientX: 80, clientY: 200 }] })
  assert.equal(link.page.onHomeTouchEnd({ changedTouches: [{ identifier: 0, clientX: 220, clientY: 204 }] }), false)
  assert.equal(link.page.vehiclePickerOpen, false)

  // Left-swipe via touchstart + touchend opens pre-focused vehicle picker
  link.page.onHomeScrollTouchStart({ touches: [{ identifier: 0, clientX: 260, clientY: 200 }] })
  assert.equal(link.page.onHomeTouchEnd({ changedTouches: [{ identifier: 0, clientX: 140, clientY: 205 }] }), true)
  assert.equal(link.page.vehiclePickerOpen, true)
  assert.equal(link.page.pickerFocusId, 'veh_2')
  assert.equal(link.page.vehicles[1].badgeText, '下一辆')
  assert.equal(link.page.openSettingsFromPicker(), false)
  link.page.onOverlaySwipe({ direction: 'right' })
  assert.equal(link.page.vehiclePickerOpen, false)
  for (const rel of ['../src/pages/garage/lite.ux', '../src/pages/garage/lite-round.ux']) {
    const raw = readFileSync(path.join(__dirname, rel), 'utf8')
    assert.equal(raw.includes('onHomeScrollSwipe'), false)
    assert.equal(raw.includes('onFixedSingleHomeSwipe'), false)
  }
})

test('Lite honors cancel_ack three-state receipts, 5s timeout, disconnect fallback, and dynamic waiting_unlock remainingMs', () => {
  const baseStatus = {
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    brandControls: true,
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' },
    vehicle: { totalKm: 420 }
  }

  function makeArmedLite(token, remainingMs = 20000, queueId = 101) {
    const link = startLite({ alreadyOpen: true })
    link.hello({
      features: ['confirm', 'cancel', 'cancel_ack', 'refresh', 'compact_execute_ack', 'waiting_unlock'],
      brand: 'CHERY',
      brandName: '奇瑞汽车'
    })
    link.reply(baseStatus)
    link.page.select('lock')
    const prep = link.sent.at(-1).data
    assert.equal(prep.type, 'prepare')
    link.reply({
      ...baseStatus,
      status: 'confirm',
      confirmationRequired: true,
      action: 'lock',
      token,
      message: '解锁'
    })
    link.page.execute()
    const exec = link.sent.at(-1).data
    assert.equal(exec.type, 'execute')
    link.receive({
      v: 1,
      id: exec.id,
      type: 'execute_ack',
      status: 'waiting_unlock',
      remainingMs,
      queueId,
      message: '等待手机解锁'
    })
    if (link.page.pending && link.page.pending.type === 'status') {
      link.receive({
        v: 1,
        id: link.page.pending.id,
        type: 'reply',
        mode: 'live',
        status: 'ready',
        ...baseStatus,
        lockedQueueRemainingMs: remainingMs,
        lockedQueueId: queueId
      })
    }
    return link
  }

  // 1) cancelled ack
  {
    const tok = '11111111-2222-4333-8444-555555555555'
    const link = makeArmedLite(tok, 20000, 101)
    assert.equal(link.page.waitingUnlockToken, tok)
    assert.equal(link.page.onBackPress(), true)
    const cancel = link.sent.at(-1).data
    assert.equal(cancel.type, 'cancel')
    assert.equal(cancel.ack, true)
    assert.equal(link.page.toastText, '正在取消…')
    link.receive({ v: 1, id: cancel.id, type: 'cancel_ack', status: 'cancelled', message: '已取消锁屏待续发' })
    assert.equal(link.page.toastText, '已取消锁屏待续发')
  }

  // 2) already_dispatched ack
  {
    const link = makeArmedLite('22222222-3333-4444-8555-666666666666', 30000, 102)
    assert.equal(link.page.onBackPress(), true)
    const cancel = link.sent.at(-1).data
    link.receive({ v: 1, id: cancel.id, type: 'cancel_ack', status: 'already_dispatched' })
    assert.equal(link.page.toastText, '指令已转交官方 App，无法撤回')
  }

  // 3) expired ack
  {
    const link = makeArmedLite('33333333-4444-4555-8666-777777777777', 30000, 103)
    assert.equal(link.page.onBackPress(), true)
    const cancel = link.sent.at(-1).data
    link.receive({ v: 1, id: cancel.id, type: 'cancel_ack', status: 'expired' })
    assert.equal(link.page.toastText, '锁屏待续发已过期或已结束')
  }

  // 4) 5s ack timeout -> '取消未送达，请在手机核对'
  {
    const link = makeArmedLite('44444444-5555-4666-8777-888888888888', 20000, 104)
    assert.equal(link.page.onBackPress(), true)
    assert.equal(link.page.toastText, '正在取消…')
    link.advance(5000)
    assert.equal(link.page.toastText, '取消未送达，请在手机核对')
  }

  // 5) Dynamic 20s remainingMs expires at 20s instead of hardcoded 60s
  {
    const tok = '55555555-6666-4777-8888-999999999999'
    const link = makeArmedLite(tok, 20000, 105)
    // Reply to intermediate 12s poll so connection stays live while testing 20s TTL
    link.advance(12000)
    if (link.page.pending && link.page.pending.type === 'status') {
      link.receive({
        v: 1,
        id: link.page.pending.id,
        type: 'reply',
        mode: 'live',
        status: 'ready',
        ...baseStatus,
        lockedQueueRemainingMs: 8000,
        lockedQueueId: 105
      })
    }
    link.advance(7999)
    assert.equal(link.page.waitingUnlockToken, tok)
    link.advance(1)
    assert.equal(link.page.waitingUnlockToken, '')
  }

  // 6) Status reply lockedQueueRemainingMs = 0 clears waitingUnlockToken immediately
  {
    const tok = '66666666-7777-4888-8999-aaaaaaaaaaaa'
    const link = makeArmedLite(tok, 30000, 106)
    assert.equal(link.page.waitingUnlockToken, tok)
    link.page.syncStatus()
    link.reply({
      ...baseStatus,
      lockedQueueRemainingMs: 0,
      lockedQueueId: 0
    })
    assert.equal(link.page.waitingUnlockToken, '')
  }
})

test('all wearable .ux stylesheets keep @import before selector rules and compile garage-base.css into Lite bytecode', () => {
  const { readdirSync } = require('node:fs')
  function collectUxFiles(dir) {
    const out = []
    if (!existsSync(dir)) return out
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name)
      if (entry.isDirectory()) out.push(...collectUxFiles(full))
      else if (entry.isFile() && entry.name.endsWith('.ux')) out.push(full)
    }
    return out
  }

  const uxFiles = [
    ...collectUxFiles(path.join(__dirname, '../src')),
    ...collectUxFiles(path.join(__dirname, '../../vivo/watch/src'))
  ]
  assert.ok(uxFiles.length >= 5, 'Expected wearable .ux templates to be scanned')

  for (const file of uxFiles) {
    const content = readFileSync(file, 'utf8')
    const styleRegex = /<style[^>]*>([\s\S]*?)<\/style>/gi
    let match
    while ((match = styleRegex.exec(content)) !== null) {
      const css = match[1].replace(/\/\*[\s\S]*?\*\//g, '')
      const firstBrace = css.indexOf('{')
      const importRegex = /@import\s+[^;]+;/g
      let imp
      while ((imp = importRegex.exec(css)) !== null) {
        assert.ok(
          firstBrace === -1 || imp.index < firstBrace,
          `${path.relative(path.join(__dirname, '../..'), file)} places @import after a CSS rule; aiot-toolkit drops @import rules that do not precede all selectors`
        )
      }
    }
  }

  function loadCompiledStyleMap(bundleSource) {
    const runtime = { aiot: {}, $translateStyle$: v => v, $app_require$: () => ({}) }
    const exports = {}
    vm.runInNewContext('(' + bundleSource + ')', runtime)(runtime, runtime, runtime, exports, null)
    const component = {}
    exports.entry(component)
    const rules = (component.default && component.default.style) || []
    const bySingleClass = new Map()
    const allClasses = new Set()
    for (const rule of rules) {
      const selectorList = Array.isArray(rule[0]) ? rule[0] : []
      const props = rule[1] || {}
      for (const chain of selectorList) {
        if (!Array.isArray(chain)) continue
        if (chain.length === 2 && chain[0] === 0 && typeof chain[1] === 'string') {
          allClasses.add(chain[1])
          bySingleClass.set(chain[1], { ...(bySingleClass.get(chain[1]) || {}), ...props })
        } else {
          for (let i = 0; i < chain.length; i += 2) {
            if (chain[i] === 0 && typeof chain[i + 1] === 'string') {
              allClasses.add(chain[i + 1])
            }
          }
        }
      }
    }
    function resolveCascade(classListText) {
      const active = new Set(String(classListText || '').trim().split(/\s+/).filter(Boolean))
      const merged = {}
      for (const rule of rules) {
        const selectorList = Array.isArray(rule[0]) ? rule[0] : []
        const props = rule[1] || {}
        let matched = false
        for (const chain of selectorList) {
          if (Array.isArray(chain) && chain.length === 2 && chain[0] === 0 && active.has(chain[1])) {
            matched = true
            break
          }
        }
        if (matched) Object.assign(merged, props)
      }
      return merged
    }
    return { ruleCount: rules.length, allClasses, bySingleClass, resolveCascade }
  }

  function assertCapsuleCascadeInvariants(styles, label) {
    const cellHero = styles.resolveCascade('watch-cell watch-cell-single watch-cell-capsule watch-cell-capsule-hero watch-cell-ready')
    assert.equal(cellHero.flexDirection, 'row', label + ' .watch-cell-capsule-hero horizontal stadium layout')
    assert.equal(cellHero.width, '292px', label + ' .watch-cell-capsule-hero width')
    assert.equal(cellHero.height, '170px', label + ' .watch-cell-capsule-hero 1-2 slot height')
    assert.equal(cellHero.borderRadius, '54px', label + ' .watch-cell-capsule-hero stadium radius')

    const cellTrio = styles.resolveCascade('watch-cell watch-cell-single watch-cell-capsule watch-cell-capsule-trio watch-cell-ready')
    assert.equal(cellTrio.height, '160px', label + ' .watch-cell-capsule-trio 3-slot height')
    assert.equal(cellTrio.borderRadius, '52px', label + ' .watch-cell-capsule-trio stadium radius')

    const cell4 = styles.resolveCascade('watch-cell watch-cell-single watch-cell-capsule watch-cell-ready')
    assert.equal(cell4.flexDirection, 'row', label + ' .watch-cell-capsule horizontal stadium layout')
    assert.equal(cell4.width, '292px', label + ' .watch-cell-capsule width')
    assert.equal(cell4.height, '132px', label + ' .watch-cell-capsule 4-slot height')
    assert.equal(cell4.borderRadius, '46px', label + ' .watch-cell-capsule stadium radius')

    const cell5 = styles.resolveCascade('watch-cell watch-cell-single watch-cell-capsule watch-cell-capsule-five watch-cell-ready')
    assert.equal(cell5.height, '106px', label + ' .watch-cell-capsule-five 5-slot height')
    assert.equal(cell5.borderRadius, '38px', label + ' .watch-cell-capsule-five stadium radius')

    const orbTrio = styles.resolveCascade('watch-orb watch-orb-ready watch-orb-single watch-orb-capsule watch-orb-capsule-trio')
    assert.equal(orbTrio.width, '76px', label + ' .watch-orb-capsule-trio width')
    assert.equal(orbTrio.height, '76px', label + ' .watch-orb-capsule-trio height')
    assert.equal(orbTrio.borderRadius, '38px', label + ' .watch-orb-capsule-trio circular radius')

    const orb4 = styles.resolveCascade('watch-orb watch-orb-ready watch-orb-single watch-orb-capsule')
    assert.equal(orb4.width, '68px', label + ' .watch-orb-capsule width')
    assert.equal(orb4.height, '68px', label + ' .watch-orb-capsule height')
    assert.equal(orb4.marginRight, '14px', label + ' .watch-orb-capsule marginRight')

    const iconTrio = styles.resolveCascade('watch-orb-icon watch-orb-icon-single watch-orb-icon-capsule watch-orb-icon-capsule-trio')
    assert.equal(iconTrio.width, '48px', label + ' .watch-orb-icon-capsule-trio width')
    assert.equal(iconTrio.height, '48px', label + ' .watch-orb-icon-capsule-trio height')

    const cellLabel = styles.resolveCascade('watch-cell-label watch-cell-label-single watch-cell-label-capsule')
    assert.equal(cellLabel.fontSize, '37px', label + ' .watch-cell-label-capsule M fontSize')
    assert.equal(cellLabel.width, '172px', label + ' .watch-cell-label-capsule width')
    assert.equal(cellLabel.textAlign, 'left', label + ' .watch-cell-label-capsule textAlign')

    const cellLabelTrioL = styles.resolveCascade('watch-cell-label watch-cell-label-single watch-cell-label-capsule watch-cell-label-capsule-trio dial-cell-capsule-trio-l')
    assert.equal(cellLabelTrioL.fontSize, '45px', label + ' .dial-cell-capsule-trio-l L fontSize for 1-3 char labels')

    const cellLabel4cL = styles.resolveCascade('watch-cell-label watch-cell-label-single watch-cell-label-capsule watch-cell-label-capsule-trio dial-cell-capsule-trio-l cap-label-4c-l')
    assert.equal(cellLabel4cL.fontSize, '40px', label + ' .cap-label-4c-l clamps 4-char L labels to fit 172px without ellipsis')

    const cellLabel5cL = styles.resolveCascade('watch-cell-label watch-cell-label-single watch-cell-label-capsule watch-cell-label-capsule-trio dial-cell-capsule-trio-l cap-label-5c')
    assert.equal(cellLabel5cL.fontSize, '28px', label + ' .cap-label-5c fits 5-6 char labels cleanly')

    const connCenter = styles.resolveCascade('watch-connection-row watch-connection-row-sb-center watch-connection-row-capsule')
    assert.equal(connCenter.justifyContent, 'center', label + ' .watch-connection-row-sb-center must center connection pill')
    assert.equal(connCenter.height, '32px', label + ' .watch-connection-row-capsule height')

    const mileagePerim = styles.resolveCascade('watch-mileage-page watch-mileage-page-tall watch-mileage-page-capsule watch-mileage-sb-clear watch-mileage-sb-crown')
    assert.equal(mileagePerim.paddingTop, '36px', label + ' .watch-mileage-page-capsule dome top padding')
    assert.equal(mileagePerim.paddingLeft, '20px', label + ' .watch-mileage-page-capsule horizontal padding')
    assert.equal(mileagePerim.paddingBottom, '30px', label + ' .watch-mileage-page-capsule dome bottom padding')

    const carCrop = styles.resolveCascade('watch-car watch-car-tall watch-car-capsule watch-car-headlight')
    assert.equal(carCrop.width, '272px', label + ' .watch-car-capsule must clamp headlight crop width inside capsule rails')
    assert.equal(carCrop.height, '164px', label + ' .watch-car-headlight height preserved on capsule')
    assert.equal(carCrop.marginTop, '34px', label + ' .watch-car-capsule marginTop')
  }

  const rectStyles = loadCompiledStyleMap(compiledGarage)
  assertCapsuleCascadeInvariants(rectStyles, 'Lite')
  for (const requiredClass of [
    'page', 'scroll-page', 'home-screen', 'range', 'range-header', 'model',
    'distance', 'total-label', 'unit', 'range-breakdown', 'vehicle-meta',
    'control-row', 'tile', 'watch-shell', 'watch-swiper', 'watch-mileage-page',
    'watch-controls-page', 'watch-grid', 'watch-cell', 'vehicle-picker-overlay',
    'toast', 'parking-line', 'range-total', 'setup-card'
  ]) {
    assert.equal(
      rectStyles.allClasses.has(requiredClass),
      true,
      `Lite rect compiled bundle is missing .${requiredClass} (garage-base.css @import dropped)`
    )
  }
  assert.equal(rectStyles.bySingleClass.get('page').backgroundColor, '#10161b')
  assert.equal(rectStyles.bySingleClass.get('home-screen').flexDirection, 'column')
  assert.equal(rectStyles.bySingleClass.get('range').flexDirection, 'column')
  assert.equal(rectStyles.bySingleClass.get('total-label').fontSize, '18px')
  assert.equal(rectStyles.bySingleClass.get('unit').fontSize, '15px')
  assert.equal(rectStyles.bySingleClass.get('parking-line').color, '#9cdecb')

  const roundStyles = loadCompiledStyleMap(compiledRound)
  for (const requiredClass of [
    'page', 'watch-shell', 'watch-swiper', 'watch-mileage-page',
    'watch-controls-page', 'vehicle-picker-overlay', 'toast', 'round-dial'
  ]) {
    assert.equal(
      roundStyles.allClasses.has(requiredClass),
      true,
      `Lite round compiled bundle is missing .${requiredClass}`
    )
  }

  const fullBuildPath = path.join(__dirname, '../build/pages/garage/index.js')
  if (existsSync(fullBuildPath)) {
    const fullCompiled = readFileSync(fullBuildPath, 'utf8').trim().replace(/^export default /, '')
    const fullStyles = loadCompiledStyleMap(fullCompiled)
    assert.equal(fullStyles.allClasses.has('page'), true)
    assert.equal(fullStyles.allClasses.has('home-screen'), true)
    assert.equal(fullStyles.allClasses.has('watch-shell'), true)
    assertCapsuleCascadeInvariants(fullStyles, 'Full')
  }
})

test('Issue #674: Band 8 Pro (336x480 Vela 1000) cold boot mounts zero hidden lv_arc progress nodes, polyfills Object.fromEntries for $translateStyle$, and keeps Lite bundle memory lean', () => {
  const zlib = require('node:zlib')

  // 1) Cold-boot & default single-page on Band 8 Pro (336x480 rect) and Band 9/10 (192x490 capsule)
  for (const [deviceInfo, expectedProfile] of [
    [{ screenWidth: 336, screenHeight: 480 }, 'rect'],
    [{ screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' }, 'capsule']
  ]) {
    const link = startLite({ deviceInfo })
    assert.equal(link.page.layoutProfile, expectedProfile)
    assert.equal(link.page.useTwoPageShell, false)

    link.resetTranslateStyleCalls()
    const coldNodes = walk([link.page.template(link.page)])
    assert.equal(link.translateStyleCalls(), 0, 'Cold-boot Frame 0 must not invoke $translateStyle$')
    assert.equal(coldNodes.filter(n => n.tag === 'progress').length, 0, 'Cold-boot Frame 0 must mount 0 <progress type="arc"> nodes')
    assert.ok(coldNodes.length <= 55, `Cold-boot Frame 0 VDOM count (${coldNodes.length}) must stay <= 55 (regression from 108)`)
    assert.equal(coldNodes[0].classes.includes('page'), true)

    // Verify 100ms hello handshake still fires with lite=true and resolved screen dimensions
    assert.equal(link.sent.length, 1)
    assert.equal(link.sent[0].data.type, 'hello')
    assert.equal(link.sent[0].data.lite, true)
    assert.equal(link.sent[0].data.screen, expectedProfile)

    // Single-page live vehicle telemetry keeps 0 <progress> nodes mounted even when phone sends dial styles
    link.hello({ bandDisplay: { twoPage: false, revision: 1 } })
    link.reply({
      brand: 'GALAXY',
      vehicleName: '银河E5',
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      controlDirections: { lock: 'lock', climate: 'open' },
      dial: { rev: 1, rectStyle: 'perimeter_ring', capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 80 },
      vehicle: { totalKm: 440, electricPercent: 80, motion: '已驻车', updatedAt: 1700002000000 }
    })
    const singlePageAllNodes = walk([link.page.template(link.page)])
    assert.equal(singlePageAllNodes.filter(n => n.tag === 'progress').length, 0,
      'Single-page mode must keep 0 <progress> nodes in the entire VDOM tree')
  }

  // 2) Round Lite cold boot also mounts 0 <progress> nodes and 0 $translateStyle$ calls when outerRing is disabled
  const roundCold = startLiteRound({ deviceInfo: { screenWidth: 466, screenHeight: 466, screenShape: 'circle' } })
  roundCold.resetTranslateStyleCalls()
  const roundColdNodes = walk([roundCold.page.template(roundCold.page)])
  assert.equal(roundCold.translateStyleCalls(), 0)
  assert.equal(roundColdNodes.filter(n => n.tag === 'progress').length, 0)

  // 3) Dynamic Two-Page perimeter_ring / crown_arc on Band 8 Pro (336x480) preserves Child-0 sb-watch-underlay Z-order
  //    below Child-1 watchSwiper while mounting only the active geometry's <progress> arcs (4 or 2, never all 10)
  const twoPageBand8Pro = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480 } })
  twoPageBand8Pro.hello({
    bandDisplay: { twoPage: true, revision: 2 },
    dial: { rev: 2, rectStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 76 }
  })
  twoPageBand8Pro.reply({
    brand: 'GALAXY',
    vehicleName: '星舰7',
    mapped: ['lock', 'climate', 'trunk', 'find'],
    available: ['lock', 'climate', 'trunk', 'find'],
    controlDirections: { lock: 'lock', climate: 'open' },
    dial: { rev: 2, rectStyle: 'perimeter_ring', ringCh: 'dual', ringPct: 76, ringSubPct: 62 },
    vehicle: { totalKm: 920, electricKm: 130, fuelKm: 790, electricPercent: 76, fuelPercent: 62, motion: '已驻车', updatedAt: 1700002100000 }
  })
  assert.equal(twoPageBand8Pro.page.useTwoPageShell, true)
  const rootP0 = twoPageBand8Pro.page.template(twoPageBand8Pro.page)
  const watchShell = walk([rootP0]).find(n => n.classes.includes('watch-shell'))
  const shellChildren = watchShell.children.flat(Infinity).filter(Boolean)
  assert.equal(shellChildren[0].classes.includes('sb-watch-underlay'), true, 'sb-watch-underlay must stay permanently at Child 0')
  assert.equal(shellChildren[0].show, true)
  assert.equal(shellChildren[1].id, 'watchSwiper', 'watchSwiper must stay above sb-watch-underlay at Child 1')
  assert.equal(walk([rootP0]).filter(n => n.tag === 'progress').length, 4,
    'Rect perimeter_ring must mount only the 4 corner <progress> arcs (not capsule domes or crown arcs)')

  // Swiping to Page 1 hides sb-watch-underlay via show=false without altering Child 0 / Child 1 Z-order
  twoPageBand8Pro.page.onWatchPageChange({ index: 1 })
  const shellP1 = walk([twoPageBand8Pro.page.template(twoPageBand8Pro.page)]).find(n => n.classes.includes('watch-shell'))
  const childrenP1 = shellP1.children.flat(Infinity).filter(Boolean)
  assert.equal(childrenP1[0].classes.includes('sb-watch-underlay'), true)
  assert.equal(childrenP1[0].show, false)
  assert.equal(childrenP1[1].id, 'watchSwiper')

  // Switching to crown_arc unmounts rect perimeter corners and mounts only the 2 crown skyline arcs
  twoPageBand8Pro.page.onWatchPageChange({ index: 0 })
  twoPageBand8Pro.receive({
    v: 1,
    id: 'cfg_crown',
    type: 'config',
    dial: { rev: 3, rectStyle: 'crown_arc', ringCh: 'dual', ringPct: 76, ringSubPct: 62 }
  })
  assert.equal(walk([twoPageBand8Pro.page.template(twoPageBand8Pro.page)]).filter(n => n.tag === 'progress').length, 2)

  // 4) Packaged Lite RPK app.js polyfills Object.fromEntries before global.$translateStyle$ runs on pre-ES2019 Vela 1000 engines,
  //    contains zero leaked JS/CSS files under common/, and keeps compiled page bundles lean
  const garageBytes = statSync(path.join(__dirname, '../build-lite/pages/garage/index.js')).size
  const roundBytes = statSync(path.join(__dirname, '../build-lite/pages/round/index.js')).size
  assert.ok(garageBytes <= 250 * 1024, `Lite pages/garage/index.js (${garageBytes} B) must stay <= 250 KiB (256,000 B) for Band 11 NFC q66 installer`)
  assert.ok(roundBytes <= 225 * 1024, `Lite pages/round/index.js (${roundBytes} B) must stay <= 225 KiB (230,400 B)`)
  assert.equal(compiledGarage.includes('Invalid theme chunk'), false, 'Lite bundle must strip online theme downloader')
  assert.equal(compiledRound.includes('Invalid theme chunk'), false, 'Lite round bundle must strip online theme downloader')

  const { package: appPackage } = require('../src/manifest.json')
  const { versionName } = require('../lite-version.json')
  const liteRpkPath = path.join(__dirname, `../dist/${appPackage}.lite.${versionName}.rpk`)
  const zipBuf = readFileSync(liteRpkPath)
  let eocd = -1
  for (let i = zipBuf.length - 22; i >= Math.max(0, zipBuf.length - 65557); i--) {
    if (zipBuf.readUInt32LE(i) === 0x06054b50) { eocd = i; break }
  }
  assert.ok(eocd >= 0)
  const cdCount = zipBuf.readUInt16LE(eocd + 10)
  let cdOffset = zipBuf.readUInt32LE(eocd + 16)
  let appJsSource = ''
  const entryNames = []
  for (let n = 0; n < cdCount; n++) {
    const method = zipBuf.readUInt16LE(cdOffset + 10)
    const compSize = zipBuf.readUInt32LE(cdOffset + 20)
    const nameLen = zipBuf.readUInt16LE(cdOffset + 28)
    const extraLen = zipBuf.readUInt16LE(cdOffset + 30)
    const commentLen = zipBuf.readUInt16LE(cdOffset + 32)
    const localOff = zipBuf.readUInt32LE(cdOffset + 42)
    const name = zipBuf.slice(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8')
    entryNames.push(name)
    if (name === 'app.js') {
      const lNameLen = zipBuf.readUInt16LE(localOff + 26)
      const lExtraLen = zipBuf.readUInt16LE(localOff + 28)
      const dataStart = localOff + 30 + lNameLen + lExtraLen
      const rawSlice = zipBuf.slice(dataStart, dataStart + compSize)
      appJsSource = (method === 8 ? zlib.inflateRawSync(rawSlice) : rawSlice).toString('utf8')
    }
    cdOffset += 46 + nameLen + extraLen + commentLen
  }
  assert.equal(entryNames.some(name => name.startsWith('common-round/')), false, 'Staging common-round/ must never leak into Lite RPK')
  assert.equal(entryNames.some(name => name.startsWith('common/') && (/\.js$|\.css$/).test(name)), false, 'Raw JS/CSS must not leak under common/')
  assert.ok(appJsSource.length > 0, 'Lite RPK must contain app.js')

  // Execute packaged app.js in a sandboxed VM whose Object.fromEntries is removed (simulating pre-ES2019 Vela 1000 engine)
  const vela1000Ctx = vm.createContext({ $app_require$: () => ({}) })
  const vela1000Global = vm.runInContext('delete Object.fromEntries; this.global = this; this.globalThis = this; this.window = this; this', vela1000Ctx)
  assert.equal(vm.runInContext('typeof Object.fromEntries', vela1000Ctx), 'undefined')
  const appFn = vm.runInContext('(' + appJsSource.trim().replace(/^export default /, '') + ')', vela1000Ctx)
  const appExports = {}
  appFn(vela1000Global, vela1000Global, vela1000Global, appExports, null)
  assert.equal(vm.runInContext('typeof Object.fromEntries', vela1000Ctx), 'function', 'app.js must polyfill Object.fromEntries on Vela 1000')
  assert.equal(typeof vela1000Global.$translateStyle$, 'function')
  const translated = vela1000Global.$translateStyle$('color: #34d399; layer-color: #192b40')
  assert.equal(translated.color, '#34d399')
  assert.equal(translated.layerColor, '#192b40')
})

test('FB-261231-PWQ6: Vela Lite & Lite Round compact long charging ETA across capsule scroll, rect two-page, and round single/two-page without adding cold-boot progress nodes', () => {
  const longCharging = '站岗中 · 正在充电 · 预计剩余 2 小时 15 分钟充满'
  const expectedCompact = '充电 · 剩2小时15分'

  // Capsule scroll Lite
  const cap = startLite({ deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' } })
  cap.hello({ brand: 'DEEPAL', bandDisplay: { twoPage: false, revision: 1 } })
  cap.reply({ brand: 'DEEPAL', vehicleName: '深蓝L07', vehicle: { totalKm: 350, electricPercent: 53, motion: longCharging, updatedAt: 1767150000000 } })
  const capNodes = walk([cap.page.template(cap.page)])
  assert.equal(capNodes.filter(n => n.tag === 'progress').length, 0)
  const capMotion = capNodes.find(n => n.classes && n.classes.includes('motion-capsule-long'))
  assert.ok(capMotion)
  assert.equal(capMotion.text, expectedCompact)

  // Round Lite single-screen & two-page
  const rl = startLiteRound({ stored: { 'circle-two-page': 'off' } })
  rl.hello({ brand: 'DEEPAL' })
  rl.reply({ brand: 'DEEPAL', vehicleName: '深蓝L07', vehicle: { totalKm: 350, electricPercent: 53, motion: longCharging, updatedAt: 1767150000000 } })
  assert.equal(rl.page.useTwoPageShell, false)
  const rlSingleNodes = walkVisible([rl.page.template(rl.page)])
  const rlSingleMotion = rlSingleNodes.find(n => n.classes && n.classes.includes('round-motion-long'))
  assert.ok(rlSingleMotion)
  assert.equal(rlSingleMotion.text, expectedCompact)

  // Round Lite two-page (default) & Rect two-page Lite
  const rlTwo = startLiteRound()
  rlTwo.hello({ brand: 'DEEPAL' })
  rlTwo.reply({ brand: 'DEEPAL', vehicleName: '深蓝L07', vehicle: { totalKm: 350, electricPercent: 53, motion: longCharging, updatedAt: 1767150000000 } })
  assert.equal(rlTwo.page.useTwoPageShell, true)
  const rlTwoNodes = walkVisible([rlTwo.page.template(rlTwo.page)])
  const rlTwoMotion = rlTwoNodes.find(n => n.classes && n.classes.includes('watch-motion-long'))
  assert.ok(rlTwoMotion)
  assert.equal(rlTwoMotion.text, expectedCompact)

  const rect = startLite({ deviceInfo: { screenWidth: 336, screenHeight: 480, screenShape: 'rect' } })
  rect.hello({ brand: 'DEEPAL', bandDisplay: { twoPage: true, revision: 1 } })
  rect.reply({ brand: 'DEEPAL', vehicleName: '深蓝L07', vehicle: { totalKm: 350, electricPercent: 53, motion: '车门未锁 · 正在充电 · 预计剩余 1 小时 25 分钟充满', updatedAt: 1767150000000 } })
  const rectNodes = walkVisible([rect.page.template(rect.page)])
  const rectMotion = rectNodes.find(n => n.classes && n.classes.includes('watch-motion-wrap'))
  assert.ok(rectMotion)
  assert.equal(rectMotion.text, '车门未锁 · 充1小时25分')
})

test('FB-270101-HP7M / 75US: Band 11 NFC (q66) Lite RPK enforces <= 250 KiB (256,000 B) single-entry uncompressed ceiling via identifier mangling without breaking protocol fields or debug logs', () => {
  const zlib = require('node:zlib')
  const quickappConfig = require('../quickapp.config.js')
  assert.equal(typeof quickappConfig.postHook, 'function')

  function FakeMinimizer(opts) { this.opts = opts }
  const fakeWebpackCfg = { optimization: { minimizer: [new FakeMinimizer({})] } }
  quickappConfig.postHook(fakeWebpackCfg)
  const minOpts = fakeWebpackCfg.optimization.minimizer[0].opts.minimizerOptions
  assert.equal(minOpts.mangle, true, 'quickapp.config.js must enable SWC lexical identifier mangling')
  assert.equal(Boolean(minOpts.compress && minOpts.compress.drop_console), false, 'console error/warn diagnostics must remain enabled')

  // 1) Audit every entry in packaged Lite RPK central directory against the 250 KiB (256,000 B) single-file gate
  const LITE_ENTRY_LIMIT = 250 * 1024 // 256,000 B (< 256 KiB = 262,144 B q66 unpack ceiling)
  const { package: appPackage } = require('../src/manifest.json')
  const { versionName } = require('../lite-version.json')
  const liteRpkPath = path.join(__dirname, `../dist/${appPackage}.lite.${versionName}.rpk`)
  const zipBuf = readFileSync(liteRpkPath)
  assert.ok(zipBuf.length <= 512 * 1024, `Lite RPK (${zipBuf.length} B) must stay <= 512 KiB`)

  let eocd = -1
  for (let i = zipBuf.length - 22; i >= Math.max(0, zipBuf.length - 65557); i--) {
    if (zipBuf.readUInt32LE(i) === 0x06054b50) { eocd = i; break }
  }
  assert.ok(eocd >= 0)
  const cdCount = zipBuf.readUInt16LE(eocd + 10)
  let cdOffset = zipBuf.readUInt32LE(eocd + 16)
  const extracted = new Map()
  for (let n = 0; n < cdCount; n++) {
    assert.equal(zipBuf.readUInt32LE(cdOffset), 0x02014b50)
    const method = zipBuf.readUInt16LE(cdOffset + 10)
    const compSize = zipBuf.readUInt32LE(cdOffset + 20)
    const uncompSize = zipBuf.readUInt32LE(cdOffset + 24)
    const nameLen = zipBuf.readUInt16LE(cdOffset + 28)
    const extraLen = zipBuf.readUInt16LE(cdOffset + 30)
    const commentLen = zipBuf.readUInt16LE(cdOffset + 32)
    const localOff = zipBuf.readUInt32LE(cdOffset + 42)
    const name = zipBuf.slice(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8')
    assert.ok(
      uncompSize <= LITE_ENTRY_LIMIT,
      `Lite RPK entry ${name} uncompressed size (${uncompSize} B) exceeds 250 KiB (${LITE_ENTRY_LIMIT} B) q66 ceiling`
    )
    if (name === 'app.js' || name === 'pages/garage/index.js' || name === 'pages/round/index.js') {
      const lNameLen = zipBuf.readUInt16LE(localOff + 26)
      const lExtraLen = zipBuf.readUInt16LE(localOff + 28)
      const dataStart = localOff + 30 + lNameLen + lExtraLen
      const rawSlice = zipBuf.slice(dataStart, dataStart + compSize)
      const buf = method === 8 ? zlib.inflateRawSync(rawSlice) : rawSlice
      assert.equal(buf.length, uncompSize)
      extracted.set(name, buf.toString('utf8'))
    }
    cdOffset += 46 + nameLen + extraLen + commentLen
  }
  assert.equal(Buffer.byteLength(extracted.get('pages/garage/index.js'), 'utf8'), statSync(path.join(__dirname, '../build-lite/pages/garage/index.js')).size)
  assert.equal(Buffer.byteLength(extracted.get('pages/round/index.js'), 'utf8'), statSync(path.join(__dirname, '../build-lite/pages/round/index.js')).size)

  // 2) Verify Band 11 NFC (q66, 212x520 pill-shaped capsule) protocol fields, prepare/confirm/cancel, and multi-car switch under mangling
  const q66 = startLite({ deviceInfo: { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' } })
  assert.equal(q66.sent.length, 1)
  assert.deepEqual(
    Object.keys(q66.sent[0].data).sort(),
    ['bandApp', 'id', 'lite', 'minPhoneApp', 'screen', 'type', 'v']
  )
  assert.equal(q66.sent[0].data.type, 'hello')
  assert.equal(q66.sent[0].data.lite, true)
  assert.equal(q66.sent[0].data.screen, 'capsule')

  q66.hello({
    features: ['confirm', 'cancel', 'cancel_ack', 'refresh', 'band_display', 'switch_vehicle'],
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'galaxy_1',
    bandDisplay: { twoPage: true, revision: 1 },
    dial: { rev: 1, capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 82 }
  })
  q66.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'galaxy_1',
    vehicleName: '银河E5',
    vehicles: [
      { id: 'galaxy_1', name: '银河E5', type: 'car', metric: '430 km' },
      { id: 'galaxy_2', name: '星舰7', type: 'car', metric: '920 km' }
    ],
    mapped: ['lock', 'find', 'climate', 'trunk'],
    available: ['lock', 'find', 'climate', 'trunk'],
    controlDirections: { lock: 'lock', climate: 'open' },
    dial: { rev: 1, capStyle: 'perimeter_ring', ringCh: 'ev', ringPct: 82 },
    vehicle: { totalKm: 430, electricPercent: 82, motion: '已驻车', updatedAt: 1767200000000 }
  })
  assert.equal(q66.page.useTwoPageShell, true)
  assert.equal(q66.page.canSwitchVehicles, true)

  // Trigger lock -> prepare -> confirm -> cancel (verifying wire fields survive mangling)
  const tokQ66 = '11111111-2222-4333-8444-666666666666'
  q66.page.select('lock')
  const prepReq = q66.sent.at(-1).data
  assert.equal(prepReq.type, 'prepare')
  assert.equal(prepReq.action, 'lock')
  assert.equal(prepReq.brand, 'GALAXY')
  assert.equal(prepReq.controlDirection, 'lock')
  assert.equal(prepReq.vehicleId, 'galaxy_1')
  q66.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'galaxy_1',
    vehicleName: '银河E5',
    vehicles: [
      { id: 'galaxy_1', name: '银河E5', type: 'car', metric: '430 km' },
      { id: 'galaxy_2', name: '星舰7', type: 'car', metric: '920 km' }
    ],
    status: 'confirm',
    confirmationRequired: true,
    action: 'lock',
    token: tokQ66,
    message: '闭锁',
    mapped: ['lock', 'find', 'climate', 'trunk'],
    available: ['lock', 'find', 'climate', 'trunk'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 430, electricPercent: 82, motion: '已驻车', updatedAt: 1767200000000 }
  })
  assert.ok(q66.page.confirmTitle.includes('闭锁'))
  q66.page.cancel()
  const cancelReq = q66.sent.at(-1).data
  assert.equal(cancelReq.type, 'cancel')
  assert.equal(cancelReq.token, tokQ66)

  // Switch vehicle in 2-car garage
  q66.page.onVehicleTitleLongPress({})
  const switchReq = q66.sent.at(-1).data
  assert.equal(switchReq.type, 'switch_vehicle')
  assert.equal(switchReq.vehicleId, 'galaxy_2')

  // 3) Verify app.js onError console logging and pre-ES2020 undefined globalThis fallback remain intact under mangling
  const loggedErrors = []
  const appCtx = vm.createContext({
    $app_require$: () => ({}),
    console: { error: (...args) => loggedErrors.push(args) }
  })
  const appGlobal = vm.runInContext('delete Object.fromEntries; this.window = this; this', appCtx)
  const appFn = vm.runInContext('(' + extracted.get('app.js').trim().replace(/^export default /, '') + ')', appCtx)
  const appExports = {}
  // Pass undefined for positional globalThis (2nd parameter) to simulate pre-ES2020 Vela JS engines
  appFn(appGlobal, undefined, appGlobal, appExports, null)
  assert.equal(typeof appGlobal.$translateStyle$, 'function')
  assert.equal(appGlobal.$translateStyle$('width: 192px').width, '192px')
  assert.equal(typeof appExports.default.onError, 'function')
  appExports.default.onError(new Error('q66 install smoke'))
  assert.equal(loggedErrors.length, 1)
  assert.equal(loggedErrors[0][0], '腕上车控运行异常')
  assert.equal(loggedErrors[0][1], 'q66 install smoke')

  // 4) Verify Full bundle console.warn and diagnosticLines survive mangling
  const fullBuildPath = path.join(__dirname, '../build/pages/garage/index.js')
  if (existsSync(fullBuildPath)) {
    const fullBundle = readFileSync(fullBuildPath, 'utf8').trim().replace(/^export default /, '')
    const warnLogs = []
    const fullRuntime = {
      aiot: {
        __ce__: (tag, { __opts__: opts }, children) => ({ tag, opts, children }),
        __ci__: () => [],
        __cf__: () => []
      },
      $translateStyle$: v => v,
      console: { warn: (...args) => warnLogs.push(args) },
      $app_require$(name) {
        if (name === '@app-module/system.interconnect') {
          return { instance() { throw new Error('mock interconnect init failure') } }
        }
        return { get: ({ fail }) => fail && fail(), set: ({ complete }) => complete && complete(), getInfo: ({ success }) => success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
      },
      setTimeout: () => 1,
      clearTimeout: () => {}
    }
    const fullCtx = vm.createContext(fullRuntime)
    Object.defineProperty(fullCtx, 'console', { value: { warn: (...args) => warnLogs.push(args) }, configurable: true })
    const fullExports = {}
    vm.runInContext('(' + fullBundle + ')', fullCtx)(fullCtx, fullCtx, fullCtx, fullExports, null)
    const fullComp = {}
    fullExports.entry(fullComp)
    const fullPage = Object.assign(fullComp.default, fullComp.default.data)
    for (const [k, fn] of Object.entries(fullComp.default.computed || {})) {
      Object.defineProperty(fullPage, k, { get: fn, enumerable: true, configurable: true })
    }
    fullPage.onInit()
    fullPage.onShow()
    fullPage.connect(true)
    assert.equal(warnLogs.length, 1)
    assert.equal(warnLogs[0][0], '腕上车控通信初始化失败')
    assert.equal(warnLogs[0][1], 'mock interconnect init failure')
    fullPage.openSettings()
    assert.ok(Array.isArray(fullPage.diagnosticLines) && fullPage.diagnosticLines.some(line => line.includes('init_failed')))
  }
})

test('Lite capsule adapts Screen 2 slot density (2/3/4/5 actions), dialScale S/M/L typography, 4-6 char label auto-fit, and 18px/42px touch ergonomics', () => {
  const link = startLite({
    now: 1700000000000,
    stored: { 'rect-two-page': 'on', 'dial-text-scale': 'L', 'control-trigger': 'long_press', 'rect-display-rev': '1' },
    deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' }
  })
  assert.equal(link.page.layoutProfile, 'capsule')
  assert.equal(link.page.useTwoPageShell, true)

  link.hello({ trigger: 'long_press', dialScale: 'L' })

  // 1) 3-action layout (matching Xiaomi Smart Band 9 NFC screenshot: 解锁 / 上锁 / 鸣笛)
  link.reply({
    mapped: ['unlock', 'lock', 'find'],
    available: ['unlock', 'lock', 'find'],
    vehicle: { totalKm: 486, electricKm: 168, fuelKm: 318, electricPercent: 78, fuelPercent: 64, motion: '已驻车', model: '深蓝 S07' },
    dial: { scale: 'L', slots: 5 }
  })
  assert.equal(link.page.displayRows.length, 3)
  assert.match(link.page.displayRows[0].first.watchCellStyle, /watch-cell-capsule-trio/)
  assert.match(link.page.displayRows[0].first.watchOrbSizeStyle, /watch-orb-capsule-trio/)
  assert.match(link.page.displayRows[0].first.watchOrbIconStyle, /watch-orb-icon-capsule-trio/)
  assert.match(link.page.displayRows[0].first.watchCellLabelStyle, /dial-cell-capsule-trio-l/)
  assert.match(link.page.dialWatchHeroScale, /dial-watch-hero-cap-nocar-l/)
  assert.match(link.page.dialWatchModelScale, /dial-watch-model-cap-l/)
  assert.match(link.page.dialWatchEnergyScale, /dial-watch-energy-cap-l/)
  assert.match(link.page.dialCapsuleTopTextScale, /dial-cap-top-l/)
  assert.match(link.page.dialCapsuleMotionScale, /dial-cap-motion-l/)

  // 2) 2-action hero tier + long 4-char & 6-char labels auto-fit without overflow
  link.page.refresh()
  link.reply({
    mapped: ['charge_port', 'li_wheel'],
    available: ['charge_port', 'li_wheel'],
    brand: 'LI',
    brandControls: true,
    controlDirections: { li_wheel: 'close' },
    controlStates: { li_wheel: 'on' },
    vehicle: { totalKm: 1280 },
    dial: { scale: 'L', slots: 5 }
  })
  assert.equal(link.page.displayRows.length, 2)
  const chargeTile = link.page.displayRows[0].first
  const steerTile = link.page.displayRows[1].first
  assert.match(chargeTile.watchCellStyle, /watch-cell-capsule-hero/)
  assert.equal(chargeTile.displayLabel, '充电口盖')
  assert.match(chargeTile.watchCellLabelStyle, /cap-label-4c-l/)
  assert.equal(steerTile.displayLabel, '关方向盘加热')
  assert.match(steerTile.watchCellLabelStyle, /cap-label-5c/)
  assert.match(steerTile.watchOrbSizeStyle, /watch-orb-capsule-active/)
  assert.match(link.page.dialWatchHeroScale, /watch-hero-cap-nocar-4d dial-watch-hero-cap-nocar-4d-l/)

  // 3) 4-action base tier & 5-action compact tier
  link.page.refresh()
  link.reply({
    mapped: ['unlock', 'lock', 'climate', 'trunk'],
    available: ['unlock', 'lock', 'climate', 'trunk'],
    vehicle: { totalKm: 520 },
    dial: { scale: 'S' }
  })
  assert.equal(link.page.displayRows.length, 4)
  assert.doesNotMatch(link.page.displayRows[0].first.watchCellStyle, /watch-cell-capsule-(hero|trio|five)/)
  assert.match(link.page.displayRows[0].first.watchCellLabelStyle, /dial-cell-capsule-s/)

  link.page.refresh()
  link.reply({
    mapped: ['unlock', 'lock', 'climate', 'trunk', 'find'],
    available: ['unlock', 'lock', 'climate', 'trunk', 'find'],
    vehicle: { totalKm: 520 },
    dial: { scale: 'L', slots: 5 }
  })
  assert.equal(link.page.displayRows.length, 5)
  assert.match(link.page.displayRows[0].first.watchCellStyle, /watch-cell-capsule-five/)
  assert.match(link.page.displayRows[0].first.watchOrbSizeStyle, /watch-orb-capsule-five/)
  assert.match(link.page.displayRows[0].first.watchOrbIconStyle, /watch-orb-icon-capsule-five/)
  assert.match(link.page.displayRows[0].first.watchCellLabelStyle, /dial-cell-capsule-five-l/)

  // 4) Capsule hold slop (18px) tolerates 16px natural thumb roll on 192px narrow screen, cancels at 20px
  link.page.setWatchPage(1)
  const findFirstWatchCell = () => walk([link.page.template(link.page)]).find(node =>
    node.classes.includes('watch-cell-capsule'))
  let cell = findFirstWatchCell()
  cell.events.touchstart({ touches: [{ identifier: 7, clientX: 140, clientY: 220 }] })
  assert.equal(link.page.holdingAction, 'unlock')
  cell.events.touchmove({ touches: [{ identifier: 7, clientX: 140, clientY: 236 }] }) // 16px <= 18px
  assert.equal(link.page.holdingAction, 'unlock', '16px thumb roll on narrow capsule band must not abort long-press')
  cell.events.touchmove({ touches: [{ identifier: 7, clientX: 140, clientY: 241 }] }) // 21px > 18px
  assert.equal(link.page.holdingAction, '', '21px swipe on capsule band must cancel long-press')

  // 5) Capsule Screen 2 pull-up-to-refresh triggers at 42px threshold (vs 50px on watches)
  link.page.startControlsPull({ touches: [{ identifier: 9, clientX: 150, clientY: 260 }] })
  link.page.moveControlsPull({ touches: [{ identifier: 9, clientX: 150, clientY: 216 }] }) // 44px >= 42px
  assert.equal(link.page.controlsPullProgress, 100)
  assert.equal(link.page.controlsPullText, '松手刷新')
  const sentBefore = link.sent.length
  link.page.endControlsPull({ changedTouches: [{ identifier: 9, clientX: 150, clientY: 216 }] })
  assert.equal(link.sent.length, sentBefore + 1)
  assert.equal(link.sent.at(-1).data.type, 'refresh')
})

test('Lite surfaces foreground-launch block hints, blocks bogus hold charging, and uses controlNotice for empty state (FB-270102-PVRP)', () => {
  const notice = '需跳蔚来执行，请在手机「车控授权」开启「允许跳转官方 App 执行」'
  const link = startLite({
    now: 1700000000000,
    stored: { 'rect-two-page': 'on', 'control-trigger': 'long_press', 'rect-display-rev': '1' },
    deviceInfo: { screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' }
  })
  link.hello({ brand: 'NIO', brandName: '蔚来', brandControls: true, trigger: 'long_press' })
  link.reply({
    brand: 'NIO',
    brandName: '蔚来',
    brandControls: true,
    mapped: ['unlock', 'trunk'],
    available: [],
    blocked: { unlock: notice, trunk: notice },
    controlNotice: notice,
    vehicle: { totalKm: 410 }
  })

  assert.equal(link.page.displayRows.length, 2)
  assert.equal(link.page.displayRows[0].first.displayHint, '需开允许跳转')
  assert.equal(link.page.displayRows[1].first.displayHint, '需开允许跳转')

  link.page.setWatchPage(1)
  const cells = walk([link.page.template(link.page)]).filter(node =>
    node.classes.includes('watch-cell-capsule'))
  assert.equal(cells.length, 2)

  const sentBefore = link.sent.length
  cells[1].events.touchstart({ touches: [{ identifier: 1, clientX: 96, clientY: 320 }] })
  assert.equal(link.page.holdingAction, '')
  cells[1].events.click()
  assert.equal(link.page.toastText, notice)
  assert.equal(link.sent.length, sentBefore)

  link.page.refresh()
  link.reply({
    brand: 'NIO',
    brandName: '蔚来',
    brandControls: true,
    mapped: [],
    available: [],
    controlNotice: notice,
    vehicle: { totalKm: 410 }
  })
  assert.equal(link.page.emptyLabel, notice)
})
