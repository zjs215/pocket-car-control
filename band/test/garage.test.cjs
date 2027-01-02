const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

const manifest = require('../src/manifest.json')
const compiled = readFileSync(path.join(__dirname, '../build/pages/garage/index.js'), 'utf8')
  .trim().replace(/^export default /, '')

function start(options = {}) {
  const sent = []
  const connection = {
    send(message) {
      sent.push(message)
      if (options.send) options.send(message)
    },
    getReadyState({ success }) {
      if (options.alreadyOpen !== false) success({ status: 1 })
    }
  }
  const native = { '@app-module/system.interconnect': { instance: () => connection }, ...options.native }

  let clock = 0
  let timerId = 0
  const timers = new Map()
  const evaluate = value => typeof value === 'function' ? value() : value
  const runtime = {
    aiot: {
      __ce__(tag, { __opts__: opts }, children) {
        return { tag, children, id: opts.id, classes: evaluate(opts.classList) || [],
          text: evaluate(opts.value), src: evaluate(opts.src), style: evaluate(opts.style), events: opts.events }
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
    ...(options.now === undefined ? {} : { Date: class extends Date {
      constructor(...args) { super(...(args.length ? args : [options.now + clock])) }
      static now() { return options.now + clock }
    } }),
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

  const exports = {}
  vm.runInNewContext('(' + compiled + ')', runtime)(runtime, runtime, runtime, exports, null)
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

  function receive(reply) {
    connection.onmessage({ data: JSON.stringify(reply) })
  }
  function hello(overrides = {}) {
    receive({ v: 1, id: sent[0].data.id, type: 'hello-reply', phoneApp: '0.1.17',
      protocol: 1, features: ['confirm', 'cancel', 'refresh'], ...overrides })
  }
  function reply(overrides = {}) {
    receive({ v: 1, id: sent.at(-1).data.id, type: 'reply', mode: 'live', status: 'ready',
      mapped: ['climate'], available: ['climate'], controlDirections: { climate: 'open' }, ...overrides })
  }
  return { page, connection, sent, advance, receive, hello, reply,
    types: () => sent.map(item => item.data.type), render: () => page.template(page) }
}

function walk(nodes) {
  return nodes.flat(Infinity).flatMap(node => [node, ...walk(node.children || [])])
}

function assertStartup(link) {
  const nodes = walk([link.render()])
  assert.ok(nodes.some(node => node.text === '腕上车控'))
  assert.ok(nodes.every(node => node.text !== '设置' && node.text !== '重试'))
  assert.ok(nodes.every(node => !['homeScroll', 'watchSwiper', 'flatSingleShell', 'circleSingleShell'].includes(node.id)))
  assert.ok(nodes.every(node => !node.classes.some(name => name.includes('skeleton'))))
}

function shellElements(link, id) {
  const shell = walk([link.render()]).find(node => node.id === id)
  assert.ok(shell, id + ' is visible')
  return walk(shell.children)
}

function roundElements(link) {
  return shellElements(link, 'circleSingleShell')
}

test('square single screen renders the larger car, number-only range and every mapped action', () => {
  const fixture = hapticsFixture(new Map([['circle-two-page', 'off']]))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 400, screenHeight: 400, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  const square = () => shellElements(link, 'flatSingleShell')
  const lockTile = () => square().find(node => node.classes.includes('square-tile'))
  const theme = { themeId: 'coast', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  const status = { vehicleName: '银河星耀 8',
    vehicle: { totalKm: 682, electricKm: 114, fuelKm: 568, electricPercent: 72, fuelPercent: 63,
      motion: '已驻车', updatedLabel: '10:28' },
    controlDirections: { lock: 'unlock', climate: 'open', window_vent: 'open' } }

  assertStartup(link)
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'theme_v1'], theme })
  for (const mapped of [
    ['lock', 'climate', 'window_vent', 'trunk'],
    ['lock', 'climate', 'trunk']
  ]) {
    const reply = { ...status, mapped, available: mapped, theme }
    if (!link.page.pending) link.page.syncStatus()
    link.reply(reply)
    const home = square()
    const flatShell = walk([link.render()]).find(node => node.id === 'flatSingleShell')
    assert.equal(home.some(node => node.classes.includes('square-car')), false)
    assert.ok(flatShell.classes.includes('square-shell-no-car'))
    assert.ok(home.some(node => node.classes.includes('square-summary-no-car')))
    assert.ok(home.some(node => node.classes.includes('square-dot-online')))
    assert.ok(home.every(node => !['油', '电', '总续航'].includes(node.text)))
    for (const label of ['银河星耀 8', '已驻车', '682', '\u00a0km', '114\u00a0km', '568\u00a0km', '10:28']) {
      assert.ok(home.some(node => node.text === label), label)
    }
    const icons = home.filter(node => /energy-(electric|fuel)\.png$/.test(node.src || ''))
    assert.deepEqual(Array.from(icons, node => node.src), [
      '/common/day-icons/energy-electric.png', '/common/day-icons/energy-fuel.png'
    ])
    const tiles = home.filter(node => node.classes.includes('square-tile'))
    assert.equal(tiles.length, mapped.length)
    assert.equal(tiles.filter(node => node.classes.includes('square-tile-trio')).length, mapped.length === 3 ? 3 : 0)
    for (const [index, tile] of tiles.entries()) {
      tile.events.click({})
      assert.equal(link.sent.at(-1).data.type, 'prepare')
      assert.equal(link.sent.at(-1).data.action, mapped[index])
      link.reply(reply)
    }
  }
  const settings = square().find(node => node.classes.includes('square-settings'))
  square().find(node => node.classes.includes('square-refresh')).events.click({})
  assert.equal(link.types().at(-1), 'refresh')
  assert.equal(link.page.refreshing, true)
  settings.events.click({})
  assert.equal(link.page.settingsOpen, true)
  link.page.closeSettings()
  const mapped = ['lock', 'climate', 'window_vent', 'trunk']
  const labels = () => Array.from(square().filter(node => node.classes.includes('square-tile-label')), node => node.style.slice("color: ".length))
  link.reply({ ...status, theme, mapped, available: mapped, controlStates: { trunk: 'loading' } })
  assert.deepEqual(labels(), ['#152c3c', '#152c3c', '#152c3c', '#415b6c'])
  square().find(node => node.classes.includes('square-refresh')).events.click({})
  link.reply({ ...status, theme, mapped, available: mapped })
  assert.deepEqual(labels(), Array(4).fill('#152c3c'))
  assert.ok(square().some(node => node.text === '解锁'))
  assert.ok(!lockTile().classes.includes('square-key-day'))
  const night = { ...theme, variant: 'night' }
  link.page.receiveTheme(night)
  assert.deepEqual(labels(), Array(4).fill('#f2f7fa'))
  assert.ok(!lockTile().classes.includes('square-key'))
  square().find(node => node.classes.includes('square-refresh')).events.click({})
  link.reply({
    ...status, theme: night, mapped, available: mapped,
    controlDirections: { ...status.controlDirections, lock: 'lock' }
  })
  assert.ok(square().some(node => node.text === '上锁'))
  assert.ok(lockTile().classes.includes('square-key'))
  link.page.receiveTheme(theme)
  assert.ok(lockTile().classes.includes('square-key-day'))
  square().find(node => node.classes.includes('square-settings')).events.click({})
  assert.equal(link.page.settingsOpen, true)
  assert.ok(shellElements(link, 'settingsScroll').some(node =>
    node.text === '当前版本 ' + manifest.versionName + '（#' + manifest.versionCode + '）'))
  link.page.closeSettings()
  assert.ok(square().length > 0)
})

test('non-square rectangular single screens use the flat dashboard and preserve mapped slot order', () => {
  for (const height of [396, 480]) {
    const fixture = hapticsFixture(new Map([['rect-two-page', 'off']]))
    fixture.native['@app-module/system.device'] = {
      getInfo({ success }) { success({ screenWidth: 336, screenHeight: height, screenShape: 'rect' }) }
    }
    const link = start(fixture)
    assert.equal(link.page.layoutProfile, 'rect')
    assert.equal(link.page.showFlatSingle, true)
    assert.equal(link.page.flatSingleTall, height === 480)
    const home = () => shellElements(link, 'flatSingleShell')
    assertStartup(link)

    const theme = { themeId: 'coast', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
    link.hello({ features: ['confirm', 'cancel', 'refresh', 'theme_v1'], theme })
    for (const mapped of [
      ['lock', 'find', 'climate', 'trunk'],
      ['lock', 'find', 'climate']
    ]) {
      const fixtureStatus = { mapped, available: mapped, theme, vehicleName: '银河星耀长续航旗舰版座驾',
        controlDirections: { lock: 'unlock', climate: 'open' },
        vehicle: { totalKm: 698, electricPercent: 49, fuelKm: 656, fuelPercent: 68, motion: '已驻车' } }
      if (!link.page.pending) link.page.syncStatus()
      link.reply(fixtureStatus)
      const nodes = home()
      const flatShell = walk([link.render()]).find(node => node.id === 'flatSingleShell')
      assert.equal(nodes.some(node => node.classes.includes('square-car')), false)
      assert.equal(nodes.some(node => node.classes.includes('flat-hero-rect')), false)
      assert.ok(flatShell.classes.includes('square-shell-no-car'))
      assert.ok(nodes.some(node => node.classes.includes('square-summary-no-car')))
      assert.equal(nodes.find(node => node.classes.includes('square-model')).text, fixtureStatus.vehicleName)
      assert.ok(nodes.some(node => node.text === '698'))
      assert.ok(nodes.some(node => node.classes.includes('vehicle-motion-dot')))
      assert.equal(link.page.motionDotColor, '#17648f')
      assert.ok(nodes.some(node => node.text === '49%'))
      assert.ok(nodes.some(node => node.text === '656\u00a0km'))
      assert.ok(nodes.every(node => !['油', '电', '总续航', '总里程'].includes(node.text)))
      const tiles = nodes.filter(node => node.classes.includes('square-tile'))
      assert.equal(tiles.length, mapped.length)
      assert.equal(tiles.filter(node => node.classes.includes('square-tile-trio')).length, mapped.length === 3 ? 3 : 0)
      assert.equal(nodes.filter(node => node.classes.includes('square-row')).length, mapped.length === 3 ? 1 : 2)
      for (const [index, tile] of tiles.entries()) {
        tile.events.click({})
        assert.equal(link.sent.at(-1).data.type, 'prepare')
        assert.equal(link.sent.at(-1).data.action, mapped[index])
        link.reply(fixtureStatus)
      }
    }
    link.page.changeRectTwoPage({ checked: true })
    assert.equal(link.page.useTwoPageShell, true)
    assert.equal(link.page.showFlatSingle, false)
  }
})

function roundSingleFixture() {
  const fixture = hapticsFixture()
  fixture.values.set('circle-two-page', 'off')
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
  }
  return fixture
}

test('round single screen shows a loading message, then every mapped tile in the original order', () => {
  const vehicle = { totalKm: 641, electricKm: 124, fuelPercent: 70, motion: '已驻车', updatedLabel: '11/30 20:01' }
  for (const mapped of [
    ['lock', 'climate', 'window_vent', 'trunk'],
    ['climate', 'find', 'trunk']
  ]) {
    const link = start(roundSingleFixture())
    assertStartup(link)
    link.hello()
    assertStartup(link)
    const status = { mapped, available: mapped, controlDirections: { lock: 'unlock', climate: 'open', window_vent: 'open' },
      vehicleName: '吉利银河 L7', vehicle }
    link.reply(status)
    const ready = roundElements(link)
    assert.ok(ready.every(node => node.tag !== 'scroll' && !node.classes.includes('round-skeleton')))
    assert.equal(ready.some(node => node.classes.includes('round-car')), false)
    assert.ok(ready.some(node => node.classes.includes('round-dial-no-car')))
    assert.ok(ready.some(node => node.classes.includes('round-summary-no-car')))
    for (const label of ['续航 641 km', '124 km', '70%', '已驻车', '11/30 20:01']) {
      assert.ok(ready.some(node => node.text === label), label)
    }
    const tiles = ready.filter(node => node.classes.includes('round-tile'))
    assert.equal(tiles.length, mapped.length)
    assert.equal(tiles.filter(node => node.classes.includes('round-tile-lower')).length, mapped.length === 4 ? 2 : 0)
    for (const [index, tile] of tiles.entries()) {
      tile.events.click({})
      assert.equal(link.sent.at(-1).data.type, 'prepare')
      assert.equal(link.sent.at(-1).data.action, mapped[index])
      link.reply(status)
    }
  }
})

test('round single screen waits for its cached image, recovers from timeout and retries an empty reply', () => {
  const fixture = roundSingleFixture()
  const uri = 'internal://files/car_round-photo.png'
  fixture.values.set('car-image-cache', JSON.stringify({ uri, hash: 'round-photo', brand: 'GALAXY' }))
  const load = fixture.native['@app-module/system.storage'].get
  let loadImage
  fixture.native['@app-module/system.storage'].get = request => {
    if (request.key === 'car-image-cache') loadImage = () => load(request)
    else load(request)
  }
  const link = start(fixture)
  link.hello()
  link.reply()
  assert.equal(link.page.homePhase, 'unavailable')
  assert.ok(shellElements(link, 'startupScreen').some(node => node.text === '手机已连接 · 待绑车'))
  shellElements(link, 'startupScreen').find(node => node.text === '重试').events.click({})
  assert.equal(link.types().at(-1), 'refresh')
  assert.equal(link.page.homePhase, 'loading')
  link.reply({ vehicle: { updatedAt: 1700000000000, electricKm: 190 }, vehicleName: '吉利银河 E8' })
  assert.equal(link.page.homePhase, 'loading')
  loadImage()
  const car = roundElements(link).find(node => node.classes.includes('round-car'))
  assert.equal(car.src, uri)
  assert.equal(roundElements(link).some(node => node.classes.includes('round-dial-no-car')), false)
  car.events.error({})
  assert.equal(roundElements(link).some(node => node.classes.includes('round-car')), false)
  assert.ok(roundElements(link).some(node => node.classes.includes('round-dial-no-car')))

  const unresponsive = start(roundSingleFixture())
  unresponsive.advance(12000)
  assert.equal(unresponsive.page.homePhase, 'unavailable')
  assert.ok(shellElements(unresponsive, 'startupScreen').some(node => node.text === '未连上手机端'))
  assert.ok(shellElements(unresponsive, 'startupScreen').some(node => node.text === '重试'))
  assert.ok(shellElements(unresponsive, 'startupScreen').every(node => !node.classes.includes('round-car')))
})

test('capsule and two-page layouts reveal a dashboard only after usable data', () => {
  for (const [info, storageKey, shellId] of [
    [{ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' }, 'rect-two-page', 'homeScroll'],
    [{ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }, 'circle-two-page', 'watchSwiper']
  ]) {
    const fixture = hapticsFixture(new Map([[storageKey, shellId === 'watchSwiper' ? 'on' : 'off']]))
    fixture.native['@app-module/system.device'] = { getInfo: ({ success }) => success(info) }
    const link = start(fixture)
    assertStartup(link)
    link.hello()
    assertStartup(link)
    link.reply({ vehicle: { fuelKm: 0 } })
    assert.equal(link.page.homePhase, 'ready')
    assert.ok(shellElements(link, shellId).length)
  }
})

test('a ready link negotiates before the first read and records the advertised capabilities', () => {
  const link = start({ alreadyOpen: false })
  assert.deepEqual(link.types(), [])
  link.connection.onopen()
  assert.deepEqual(link.types(), ['hello'])
  assert.equal(link.sent[0].data.bandApp, manifest.versionName)
  assert.equal(link.sent[0].data.minPhoneApp, '0.1.14')
  link.receive({ v: 1, type: 'hello-reply', id: 'unrelated', phoneApp: '1.1.0', protocol: 2 })
  assert.deepEqual(link.types(), ['hello'])
  link.hello()
  assert.deepEqual(link.types(), ['hello', 'status'])
  assert.equal(link.page.phoneApp, '0.1.17')
  assert.equal(link.page.protocol, 1)
  assert.deepEqual(Array.from(link.page.features), ['confirm', 'cancel', 'refresh'])
  link.reply()
  link.connection.onclose()
  link.connection.onopen()
  assert.deepEqual(link.types(), ['hello', 'status', 'hello'])
})

test('late hello-reply arriving after 2s BLE cold-wake timeout restores capabilities without interrupting status', () => {
  const link = start({ alreadyOpen: false })
  link.connection.onopen()
  assert.deepEqual(link.types(), ['hello'])
  const helloId = link.sent[0].data.id

  // Cold BLE wake exceeds 2000ms: watch falls back to status with features === null
  link.advance(2100)
  assert.deepEqual(link.types(), ['hello', 'status'])
  assert.equal(link.page.features, null)
  assert.equal(link.sent[1].data.themeSync, undefined)

  // Unrelated late hello-reply id is still ignored
  link.receive({ v: 1, type: 'hello-reply', id: 'wrong_hello_id', phoneApp: '0.10.5', protocol: 1,
    features: ['confirm', 'cancel', 'refresh', 'theme_sync_status', 'switch_vehicle'] })
  assert.equal(link.page.features, null)

  // Genuine late hello-reply for timed-out helloId arrives at 2.9s while status is in flight
  link.receive({ v: 1, type: 'hello-reply', id: helloId, phoneApp: '0.10.5', protocol: 1,
    brand: 'XPENG', brandName: '小鹏汽车',
    features: ['confirm', 'cancel', 'refresh', 'car_image', 'theme', 'band_display',
      'control_icons', 'theme_asset', 'open_phone', 'compact_execute_ack',
      'theme_sync_status', 'waiting_unlock', 'switch_vehicle'] })
  assert.equal(link.page.phoneApp, '0.10.5')
  assert.ok(Array.isArray(link.page.features) && link.page.features.includes('theme_sync_status'))
  assert.ok(link.page.features.includes('switch_vehicle'))
  assert.equal(link.page.pending.type, 'status', 'in-flight status request must stay intact')

  // Status completes and next status poll includes themeSync=[] so phone keeps Full RPK mode
  link.reply({ brand: 'XPENG', brandName: '小鹏汽车', mapped: ['lock', 'climate', 'find'],
    available: ['lock', 'climate', 'find'], vehicle: { totalKm: 460, electricPercent: 80, updatedAt: 1700001200000, updatedLabel: '13:21' } })
  link.advance(12000)
  assert.equal(link.sent.at(-1).data.type, 'status')
  assert.deepEqual(Array.from(link.sent.at(-1).data.themeSync), [])
})

test('an explicit mismatch stops polling and shows a persistent upgrade message', () => {
  for (const [overrides, message] of [
    [{ protocol: 2 }, '请将手机和手环更新到配套版本'],
    [{ v: 2 }, '请将手机和手环更新到配套版本'],
    [{ phoneApp: '2.0.0' }, '请更新手环端到配套版本'],
    [{ phoneApp: '0.1.9' }, '请更新手机端到配套版本']
  ]) {
    const link = start()
    link.hello(overrides)
    assert.equal(link.page.modeLabel, '版本不符')
    assert.equal(link.page.compatibilityNotice, message)
    link.advance(30000)
    link.page.refresh()
    assert.deepEqual(link.types(), ['hello'])
  }
})

test('legacy peers that ignore or reject hello can still read and refresh', () => {
  for (const failImmediately of [false, true]) {
    const link = start({ send: message => {
      if (failImmediately && message.data.type === 'hello') message.fail()
    } })
    if (!failImmediately) {
      link.advance(1999)
      assert.deepEqual(link.types(), ['hello'])
      link.advance(1)
    }
    assert.deepEqual(link.types(), ['hello', 'status'])
    link.reply()
    link.page.refresh()
    assert.deepEqual(link.types(), ['hello', 'status', 'refresh'])
  }
})

test('a negotiated peer only gets requests it advertises', () => {
  const link = start()
  link.hello({ features: ['custom_read'] })
  link.reply()
  link.page.refresh()
  link.page.select('climate')
  link.page.request('unknown_request')
  assert.deepEqual(link.types(), ['hello', 'status'])
  assert.match(link.page.toastText, /手机端不支持/)
  link.page.request('custom_read')
  assert.deepEqual(link.types(), ['hello', 'status', 'custom_read'])
})

const CLIMATE_CONFIRMATION = {
  status: 'confirm', action: 'climate', token: 'a'.repeat(36), message: '开启空调'
}

test('a valid wearable ticket skips the prompt only when the phone explicitly disables confirmation', () => {
  for (const confirmationRequired of [true, undefined, 'false', false]) {
    const link = start()
    link.hello()
    link.reply()
    link.page.select('climate')
    link.reply({ ...CLIMATE_CONFIRMATION, confirmationRequired })
    if (confirmationRequired === false) {
      assert.equal(link.page.confirmTitle, '')
      assert.equal(link.sent.at(-1).data.type, 'execute')
      assert.equal(link.sent.at(-1).data.token, CLIMATE_CONFIRMATION.token)
      assert.equal(link.sent.at(-1).data.action, 'climate')
      assert.equal(link.types().filter(type => type === 'execute').length, 1)
      assert.equal(link.page.toastText, '正在发送「开启空调」…')
      link.reply({ status: 'dispatched', message: '已发送命令' })
      assert.equal(link.page.toastText, '已发送「开启空调」')
    } else {
      assert.equal(link.page.confirmTitle, CLIMATE_CONFIRMATION.message)
      assert.equal(link.sent.at(-1).data.type, 'prepare')
    }
  }
  const changed = start()
  changed.hello()
  changed.reply()
  changed.page.select('climate')
  changed.reply({ ...CLIMATE_CONFIRMATION, confirmationRequired: false, controlDirections: { climate: 'close' } })
  assert.equal(changed.page.confirmTitle, '')
  assert.equal(changed.sent.at(-1).data.type, 'prepare')
})

function confirmClimate(link) {
  link.page.select('climate')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  link.reply(CLIMATE_CONFIRMATION)
  assert.equal(link.page.confirmTitle, CLIMATE_CONFIRMATION.message)
}

test('window controls follow the phone directions and prepare the action shown on the tile', () => {
  const link = start()
  link.hello()
  const windows = ['window_vent', 'window_open']
  const openActions = { mapped: windows, available: windows, controlDirections: { window_vent: 'open', window_open: 'open' } }
  const closeAction = { mapped: windows, available: ['window_vent'], controlDirections: { window_vent: 'close' },
    blocked: { window_open: '车窗未关，当前卡片按钮未显示关窗方向' } }
  link.reply(openActions)
  assert.equal(link.page.displayRows[0].first.label, '窗微开')
  assert.equal(link.page.displayRows[0].second.label, '窗全开')
  link.page.select('window_vent')
  assert.equal(link.sent.at(-1).data.controlDirection, 'open')
  link.reply({ ...closeAction, status: 'blocked', message: '按钮状态已变化，请重新选择' })
  assert.equal(link.page.displayRows[0].first.label, '关窗')
  assert.equal(link.page.displayRows[0].second.hint, '暂不可用')
  const before = link.sent.length
  link.page.select('window_open')
  assert.equal(link.sent.length, before)
  assert.match(link.page.toastText, /未显示关窗方向/)
  link.page.setWatchPage(1)
  link.page.select('window_vent')
  assert.equal(link.sent.at(-1).data.controlDirection, 'close')
  const token = 'b'.repeat(36)
  link.reply({ ...closeAction, status: 'confirm', action: 'window_vent', message: '关闭车窗', token })
  assert.equal(link.page.confirmTitle, '关闭车窗')
  assert.equal(link.page.themeConfirmIcon, '/common/confirm-icons/night/window_vent.png')
  link.page.setWatchPage(0)
  assert.equal(link.page.watchPage, 1)
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.token, token)
  link.reply({ mapped: windows, available: [], controlDirections: {}, status: 'dispatched', controlPending: true })
  assert.equal(link.page.displayRows[0].first.label, '关窗')
  link.advance(1500)
  link.reply(openActions)
  assert.equal(link.page.displayRows[0].first.label, '窗微开')
})

test('cached and offline replies clear directional labels and availability', () => {
  const link = start()
  link.hello()
  const mapped = ['window_open', 'climate', 'lock']
  const controls = { mapped, available: mapped, controlDirections: { window_open: 'close', climate: 'close', lock: 'lock' } }
  link.reply(controls)
  assert.equal(link.page.displayRows[0].first.label, '关窗')
  link.page.refresh()
  link.reply({ ...controls, vehicleCached: true })
  assert.equal(link.page.displayRows[0].first.label, '窗全开')
  assert.equal(link.page.displayRows[0].second.label, '空调')
  assert.equal(link.page.displayRows[0].third.label, '车锁')
  assert.match(link.page.displayRows[0].first.style, /paused/)
  assert.deepEqual(Array.from(link.page.available), [])
  link.page.syncStatus()
  link.reply(controls)
  link.connection.onclose()
  assert.equal(link.page.displayRows[0].second.label, '空调')
  assert.deepEqual(Array.from(link.page.available), [])
})

test('live window and switch tiles request an upgrade when the phone cannot check the direction', () => {
  const link = start()
  link.hello({ phoneApp: '0.1.16' })
  const mapped = ['window_vent', 'climate']
  link.reply({ mapped, available: mapped, controlDirections: undefined })
  assert.equal(link.page.displayRows[0].first.hint, '暂不可用')
  assert.equal(link.page.displayRows[0].second.hint, '暂不可用')
  link.page.select('window_vent')
  assert.equal(link.page.toastText, '请更新手机端后使用此项车控')
  link.page.select('climate')
  assert.deepEqual(link.types(), ['hello', 'status'])
})

test('lock tiles carry the displayed action into prepare with both new and legacy phone replies', () => {
  const link = start()
  link.hello()
  const mapped = ['lock']
  for (const [lockState, direction, label, map] of [
    ['locked', 'unlock', '解锁', { lock: 'unlock' }], ['unlocked', 'lock', '上锁', undefined]
  ]) {
    link.reply({ mapped, available: mapped, lockState, controlDirections: map })
    assert.equal(link.page.displayRows[0].first.label, label)
    link.page.select('lock')
    assert.equal(link.sent.at(-1).data.controlDirection, direction)
  }
  link.reply({ mapped, available: mapped, lockState: 'locked', controlDirections: undefined,
    status: 'confirm', action: 'lock', token: 'a'.repeat(36), message: '解锁车门' })
  assert.equal(link.page.confirmTitle, '')
  assert.equal(link.page.displayRows[0].first.label, '解锁')
  assert.match(link.page.toastText, /按钮状态已变化/)
})

for (const [action, shortName, fullName] of [
  ['climate', '空调', '空调'], ['purify', '净化', '净化'], ['heat', '升温', '极速升温'],
  ['cool', '降温', '极速降温'], ['defrost', '除霜', '除霜'], ['sentry', '哨兵', '哨兵模式'],
  ['charge_port', '充电口', '充电口盖']
]) {
  test(`${action} ties both tile labels and confirmation prompts to the requested direction`, () => {
    const link = start()
    link.hello()
    const mapped = [action]
    for (const [direction, tilePrefix, confirmPrefix] of [['open', '开', '开启'], ['close', '关', '关闭']]) {
      const controls = { mapped, available: mapped, controlDirections: { [action]: direction } }
      link.reply(controls)
      assert.equal(link.page.displayRows[0].first.label, tilePrefix + shortName)
      link.page.select(action)
      assert.equal(link.sent.at(-1).data.controlDirection, direction)
      const token = 'c'.repeat(36)
      const message = confirmPrefix + fullName
      link.reply({ ...controls, status: 'confirm', action, token, message })
      assert.equal(link.page.confirmTitle, message)
      link.page.execute()
      assert.equal(link.sent.at(-1).data.type, 'execute')
      assert.equal(link.sent.at(-1).data.token, token)
      assert.equal(link.sent.at(-1).data.controlDirection, undefined, 'The ticket binds the execution direction')
    }
    link.reply({ mapped, available: mapped, controlDirections: { [action]: 'toggle' },
      blocked: { [action]: '请在手机核对开关状态' } })
    assert.equal(link.page.displayRows[0].first.hint, '暂不可用')
    const before = link.sent.length
    link.page.select(action)
    assert.equal(link.sent.length, before)
    assert.match(link.page.toastText, /核对开关状态/)
  })
}

test('only a failed read send retries after 500 ms with the original request ID', () => {
  for (const type of ['status', 'refresh']) {
    const link = start()
    link.hello()
    if (type === 'refresh') {
      link.reply()
      link.page.refresh()
    }
    const first = link.sent.at(-1)
    assert.equal(first.data.type, type)
    const count = link.sent.length
    first.fail()
    first.fail()
    link.advance(499)
    assert.equal(link.sent.length, count)
    link.advance(1)
    const second = link.sent.at(-1)
    assert.equal(link.sent.length, count + 1)
    assert.equal(second.data.id, first.data.id)
    first.fail()
    second.fail()
    assert.equal(link.page.modeLabel, '离线')
    link.advance(501)
    assert.equal(link.sent.length, count + 2)
    assert.equal(link.types().at(-1), 'hello')
    assert.equal(link.sent.filter(message => message.data.id === first.data.id).length, 2)
  }
})

test('a reply, a superseding request, or leaving the screen cancels a pending read retry', () => {
  for (const resolve of [link => link.reply(), link => link.page.refresh(), link => link.page.onHide()]) {
    const link = start()
    link.hello()
    link.sent.at(-1).fail()
    resolve(link)
    const count = link.sent.length
    link.advance(500)
    assert.equal(link.sent.length, count)
  }
})

test('Galaxy and Lynk keep loading and unknown slots in place and cannot prepare them', () => {
  for (const [brand, ids] of [
    ['GALAXY', ['climate', 'heat', 'trunk', 'find']],
    ['LYNKCO', ['lynk_unlock', 'lynk_window', 'lynk_kjck', 'lynk_ccqk']]
  ]) {
    const link = start()
    link.hello({ brand })
    link.reply({ brand, mapped: ids, available: ids, controlStates: { [ids[0]]: 'loading', [ids[1]]: 'unknown' } })
    const tiles = link.page.displayRows.flatMap(row => [row.first, row.second]).filter(tile => tile.id)
    assert.deepEqual(Array.from(tiles, tile => tile.id), ids)
    const unknownHint = brand === 'LYNKCO' ? '功能2' : '状态未知'
    assert.deepEqual(Array.from(tiles.slice(0, 2), tile => tile.hint), ['加载中', unknownHint])
    assert.equal(tiles[0].displayLabel, '加载中')
    assert.equal(tiles[0].displayHint, '')
    assert.equal(tiles[1].displayHint, unknownHint)
    if (brand === 'LYNKCO') assert.equal(tiles[1].displayLabel, '待验证')
    const count = link.sent.length
    link.page.select(ids[0])
    link.page.select(ids[1])
    assert.equal(link.sent.length, count)
    assert.equal(link.page.toastText, brand === 'LYNKCO' ? '待验证' : '状态未知')
  }
})

test('a compact execution acknowledgment shows the result while a separate request reads vehicle state', () => {
  for (const status of ['dispatched', 'unknown']) {
    const link = start()
    link.hello({ features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack'] })
    link.reply()
    confirmClimate(link)
    link.page.execute()
    const { id, compactAck } = link.sent.at(-1).data
    assert.equal(compactAck, true)
    link.receive({ v: 1, type: 'execute_ack', id: 'other-id', status })
    assert.equal(link.page.pending.id, id)
    link.receive({ v: 1, type: 'execute_ack', id, status })
    assert.deepEqual(link.types().slice(-2), ['execute', 'status'])
    assert.equal(link.page.controlPending, true)
    const receipt = link.page.toastText
    if (status === 'dispatched') assert.equal(receipt, '已发送「开启空调」')
    else assert.match(receipt, /结果待核对/)
    link.reply()
    assert.equal(link.page.toastText, receipt)
  }
})

test('Galaxy allows another confirmed command while related controls are still processing', () => {
  const link = start()
  link.hello({ brand: 'GALAXY', features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack'] })
  const ready = {
    mapped: ['climate', 'heat', 'find'], available: ['climate', 'heat', 'find'],
    controlDirections: { climate: 'open', heat: 'open' }
  }
  const processing = {
    ...ready, available: ['find'], controlStates: { climate: 'loading', heat: 'loading' }
  }
  link.reply(ready)
  link.page.select('climate')
  link.reply({ ...ready, ...CLIMATE_CONFIRMATION })
  link.page.execute()
  link.receive({ v: 1, type: 'execute_ack', id: link.sent.at(-1).data.id, status: 'dispatched' })
  link.reply(processing)

  assert.equal(link.page.controlPending, false)
  assert.deepEqual(Array.from(link.page.available), ['find'])
  const requests = link.sent.length
  link.page.select('heat')
  assert.equal(link.sent.length, requests)
  link.advance(1499)
  assert.equal(link.sent.length, requests)
  link.advance(1)
  assert.equal(link.sent.at(-1).data.type, 'status')
  link.reply(processing)

  link.page.select('find')
  assert.equal(link.sent.at(-1).data.action, 'find')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  link.reply({ ...processing, status: 'confirm', action: 'find', token: 'b'.repeat(36), message: '寻车' })
  assert.equal(link.page.confirmTitle, '寻车')
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.action, 'find')
})

test('control requests carry vehicle identity and a changed car cannot auto-confirm', () => {
  const link = start()
  link.hello()
  link.reply({ vehicleId: 'veh_aaa' })
  link.page.select('climate')
  assert.equal(link.sent.at(-1).data.vehicleId, 'veh_aaa')
  link.reply({ ...CLIMATE_CONFIRMATION, vehicleId: 'veh_aaa' })
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.vehicleId, 'veh_aaa')

  const changed = start()
  changed.hello()
  changed.reply({ vehicleId: 'veh_aaa' })
  changed.page.select('climate')
  changed.reply({ ...CLIMATE_CONFIRMATION, vehicleId: 'veh_bbb', confirmationRequired: false })
  assert.equal(changed.sent.some(entry => entry.data.type === 'execute'), false)
  assert.equal(changed.page.confirmToken, '')
})

test('disconnect reconnects immediately, backs off, and clears the old confirmation', () => {
  const link = start()
  link.hello()
  link.reply()
  confirmClimate(link)
  assert.ok(link.page.confirmToken)
  link.connection.onclose()
  assert.equal(link.page.confirmToken, '')
  link.advance(0)
  assert.equal(link.types().at(-1), 'hello')
  link.connection.onclose()
  const count = link.sent.length
  link.advance(999)
  assert.equal(link.sent.length, count)
  link.advance(1)
  assert.equal(link.types().at(-1), 'hello')
  link.receive({ v: 1, type: 'hello-reply', id: link.sent.at(-1).data.id,
    protocol: 1, phoneApp: manifest.versionName, features: ['confirm', 'cancel'] })
  assert.equal(link.types().at(-1), 'status')
  link.reply()
  assert.equal(link.page.reconnectAttempt, 0)
  assert.ok(!link.types().includes('execute'))
})

test('prepare, execute, and cancel each get one attempt on send failure or exception', () => {
  for (const type of ['prepare', 'execute', 'cancel']) {
    for (const throwInstead of [false, true]) {
      const link = start({ send: message => {
        if (throwInstead && message.data.type === type) throw new Error('transport down')
      } })
      link.hello()
      link.reply()
      if (type === 'prepare') link.page.select('climate')
      else {
        confirmClimate(link)
        link.page[type]()
      }
      const failed = link.sent.at(-1)
      assert.equal(failed.data.type, type)
      if (!throwInstead) failed.fail()
      assert.equal(link.page.modeLabel, '离线')
      if (type === 'execute') assert.match(link.page.toastText, /结果待核对/)
      link.advance(500)
      assert.equal(link.types().filter(sentType => sentType === type).length, 1)
    }
  }
})

test('read response deadlines stay at 8 and 13 seconds and do not trigger a resend', () => {
  for (const [type, timeout] of [['status', 8000], ['refresh', 13000]]) {
    const link = start()
    link.hello()
    if (type === 'refresh') {
      link.reply()
      link.page.refresh()
    }
    const count = link.sent.length
    link.advance(timeout - 1)
    assert.equal(link.page.pending.type, type)
    link.advance(1)
    assert.equal(link.page.pending.type, 'hello')
    assert.equal(link.page.modeLabel, '离线')
    assert.equal(link.sent.length, count + 1)
  }
})

test('the event ring restores history, caps persistence at 20, and shows the latest three rows', () => {
  let restore
  let stored
  const writes = []
  const link = start({ native: { '@app-module/system.storage': {
    get({ key, success }) {
      if (key === 'connection-events') restore = success
      else success('')
    },
    set({ key, value, complete }) {
      assert.equal(key, 'connection-events')
      stored = JSON.parse(value)
      writes.push(complete)
    }
  } } })
  link.hello()
  link.reply()
  assert.equal(writes.length, 0)
  restore(JSON.stringify([{ ts: 123, event: 'disconnect', id: 'old-id', type: 'status' }]))
  assert.deepEqual(stored.map(entry => entry.event), ['disconnect', 'send', 'recv', 'send', 'recv'])
  assert.equal(stored[0].id, 'old-id')
  confirmClimate(link)
  link.page.cancel()
  for (let i = 0; i < 10; i++) {
    link.page.syncStatus()
    link.reply()
  }
  link.page.syncStatus()
  const id = link.sent.at(-1).data.id
  link.advance(8000)
  assert.equal(writes.length, 1, 'Only one storage write may be in flight')
  writes.shift()()
  assert.equal(stored.length, 20)
  assert.deepEqual(stored.slice(-3).map(entry => [entry.event, entry.id]), [
    ['timeout', id], ['disconnect', id], ['send', link.sent.at(-1).data.id]
  ])
  assert.ok(stored.every(entry => typeof entry.ts === 'number' && !('token' in entry)))
  link.page.openSettings()
  assert.equal(link.page.settingsOpen, true)
  assert.equal(link.page.diagnosticLines.length, 3)
  assert.match(link.page.diagnosticLines[1], /disconnect status timeout/)
  assert.equal(link.page.onBackPress(), true)
  assert.equal(link.page.settingsOpen, false)
})

test('oversized replies are logged before parsing and 2048 UTF-8 bytes are accepted', () => {
  const link = start()
  link.hello()
  const id = link.sent.at(-1).data.id
  link.connection.onmessage({ data: '中'.repeat(683) })
  assert.equal(link.page.pending.id, id)
  assert.equal(link.page.events.at(-1).event, 'drop')
  assert.equal(link.page.events.at(-1).detail, 'too_large')
  const reply = { v: 1, id, type: 'reply', mode: 'live', status: 'ready', message: '' }
  const room = 2048 - Buffer.byteLength(JSON.stringify(reply), 'utf8')
  reply.message = '🙂'.repeat(Math.floor(room / 4)) + 'x'.repeat(room % 4)
  assert.equal(Buffer.byteLength(JSON.stringify(reply), 'utf8'), 2048)
  link.connection.onmessage({ data: { ...reply, message: reply.message + 'x' } })
  assert.equal(link.page.pending.id, id)
  assert.equal(link.page.events.at(-1).event, 'drop')
  link.receive(reply)
  assert.equal(link.page.pending, null)
  assert.equal(link.page.modeLabel, '已连接')
})

test('error-only envelopes report their cause immediately, including for execute', () => {
  for (const [error, message] of [['too_large', /2048 B/], ['internal', /手机端内部错误/]]) {
    const link = start()
    link.hello()
    link.reply()
    confirmClimate(link)
    link.page.execute()
    const id = link.sent.at(-1).data.id
    link.receive({ v: 1, type: 'reply', id: 'other-id', error })
    assert.equal(link.page.pending.id, id)
    link.receive({ v: 1, type: 'reply', id, error })
    assert.equal(link.page.pending, null)
    assert.equal(link.page.modeLabel, '离线')
    assert.match(link.page.toastText, message)
    assert.match(link.page.toastText, /结果待核对/)
    assert.equal(link.page.events.at(-2).detail, error)
    assert.equal(link.page.events.at(-1).event, 'disconnect')
  }
  const hello = start()
  hello.receive({ v: 1, type: 'reply', id: hello.sent[0].data.id, error: 'internal' })
  assert.equal(hello.page.pending, null)
  assert.match(hello.page.toastText, /手机端内部错误/)
  assert.deepEqual(hello.types(), ['hello'])
})

function hapticsFixture(values = new Map()) {
  const pulses = []
  const native = {
    '@app-module/system.storage': {
      get({ key, success }) { success(values.get(key) || '') },
      set({ key, value, complete }) {
        values.set(key, value)
        if (complete) complete()
      }
    },
    '@app-module/system.vibrator': {
      vibrate({ mode }) { pulses.push(mode) }
    }
  }
  return { native, pulses, values }
}

test('the confirmation prompt is silent and control tap, confirmation tap and dispatch each pulse once', () => {
  const fixture = hapticsFixture()
  const link = start(fixture)
  link.hello()
  link.reply()
  link.page.openSettings()
  link.page.closeSettings()
  link.page.toggleRange()
  link.advance(12000)
  link.reply({ controlPending: true, phoneConfirmation: true })
  link.advance(2500)
  link.reply()
  assert.deepEqual(fixture.pulses, [], 'polling and screen changes are silent')
  assert.equal(link.page.hapticsEnabled, true)
  link.page.select('climate')
  assert.deepEqual(fixture.pulses, ['short'], 'control tap pulses')
  link.reply(CLIMATE_CONFIRMATION)
  assert.equal(link.page.confirmTitle, CLIMATE_CONFIRMATION.message)
  assert.deepEqual(fixture.pulses, ['short'], 'opening the confirmation adds no pulse')
  link.page.execute()
  assert.deepEqual(fixture.pulses, ['short', 'short'])
  link.reply({ status: 'dispatched', controlPending: true, message: '已发送命令' })
  assert.equal(link.page.toastText, '已发送「开启空调」')
  assert.deepEqual(fixture.pulses, ['short', 'short', 'short'])
  link.advance(1500)
  link.reply({ phoneConfirmation: true })
  assert.equal(link.page.toastText, '请在手机确认银河操作')
  assert.equal(fixture.pulses.length, 3)
})

test('blocked controls, response timeouts and expired confirmations give two short pulses', () => {
  const actions = [
    link => {
      link.page.select('climate')
      return () => link.reply({ status: 'blocked' })
    },
    link => {
      confirmClimate(link)
      link.page.execute()
      return () => link.advance(8000)
    },
    link => {
      confirmClimate(link)
      return () => link.advance(13000)
    }
  ]
  for (const act of actions) {
    const fixture = hapticsFixture()
    const link = start(fixture)
    link.hello()
    link.reply()
    const fail = act(link)
    const before = fixture.pulses.length
    fail()
    assert.equal(fixture.pulses.length, before + 1)
    link.advance(199)
    assert.equal(fixture.pulses.length, before + 1)
    link.advance(1)
    assert.deepEqual(fixture.pulses.slice(before), ['short', 'short'])
  }
})

test('disabling haptics stops a pending pulse and persists across page creation', () => {
  const fixture = hapticsFixture()
  const link = start(fixture)
  link.hello()
  link.reply()
  link.page.select('climate')
  link.reply({ status: 'blocked' })
  assert.equal(fixture.pulses.length, 2)
  link.page.changeHaptics({ checked: false })
  link.advance(200)
  assert.equal(fixture.pulses.length, 2)
  assert.equal(fixture.values.get('control-haptics'), 'off')
  const reopened = start(fixture)
  assert.equal(reopened.page.hapticsEnabled, false)
  reopened.hello()
  reopened.reply()
  confirmClimate(reopened)
  reopened.page.execute()
  reopened.reply({ status: 'dispatched' })
  assert.equal(fixture.pulses.length, 2)
  reopened.page.changeHaptics({ checked: true })
  confirmClimate(reopened)
  assert.equal(fixture.pulses.length, 3)
})

test('a missing vibrator leaves confirmations and dispatch usable', () => {
  const link = start()
  link.hello()
  link.reply()
  confirmClimate(link)
  link.page.execute()
  link.reply({ status: 'dispatched', message: '已发送命令' })
  assert.equal(link.page.toastText, '已发送「开启空调」')
  assert.equal(link.page.vibrator, null)
})

test('layout keeps two columns for round and square displays and one for tall displays', () => {
  const capsule = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' })
        }
      }
    }
  })
  assert.equal(capsule.page.layoutProfile, 'capsule')
  assert.equal(capsule.page.ui.range, 'range range-capsule')
  assert.equal(capsule.page.ui.split, 'split split-capsule')
  assert.equal(capsule.page.ui.confirmation, 'confirmation confirmation-capsule')
  assert.equal(capsule.page.ui.confirmActions, 'confirm-actions confirm-actions-capsule')
  capsule.hello()
  capsule.reply({ mapped: ['lock', 'climate', 'window_vent', 'trunk'], available: ['climate'] })
  assert.equal(capsule.page.displayRows.length, 4)
  assert.ok(capsule.page.displayRows.every(row => row.second.id === '' && /full-tile/.test(row.first.style) && /tile-capsule/.test(row.first.style)))
  assert.match(capsule.page.displayRows[1].first.labelStyle, /tile-label-capsule/)

  for (const [deviceInfo, expectedHomeSize] of [
    [{ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }, 'large'],
    [{ screenWidth: 466, screenHeight: 466 }, 'standard'],
    [{ screenWidth: 240, screenHeight: 240 }, 'compact']
  ]) {
    const circle = start({
      native: {
        '@app-module/system.device': {
          getInfo({ success }) { success(deviceInfo) }
        }
      }
    })
    assert.equal(circle.page.layoutProfile, 'circle')
    assert.equal(circle.page.watchHomeSize, expectedHomeSize)
    assert.equal(circle.page.ui.homeScreen, 'home-screen home-screen-circle')
    assert.equal(circle.page.ui.confirmation, 'confirmation confirmation-circle')
    assert.equal(circle.page.ui.confirmActions, 'confirm-actions confirm-actions-circle')
    assert.equal(
      circle.page.watchHomeUi.car,
      (expectedHomeSize === 'standard' ? 'watch-car' : 'watch-car watch-car-' + expectedHomeSize) + ' watch-car-circle'
    )
    circle.hello()
    circle.reply({ mapped: ['lock', 'climate', 'window_vent', 'trunk'], available: ['climate'] })
    assert.equal(circle.page.displayRows.length, 2)
    assert.match(circle.page.displayRows[0].first.style, /tile-circle/)
    assert.match(circle.page.displayRows[0].second.style, /tile-circle/)
    assert.equal(circle.page.displayRows[0].first.watchOrbStyle, 'watch-orb watch-orb-paused')
    assert.equal(circle.page.displayRows[0].second.watchOrbStyle, 'watch-orb watch-orb-ready')
    assert.equal(circle.page.watchPage, 0)
    circle.page.onWatchPageChange({ index: 1 })
    assert.equal(circle.page.watchPage, 1)
    circle.page.setWatchPage(0)
    assert.equal(circle.page.watchPage, 0)
  }

  for (const [width, height, profile, count] of [
    [400, 400, 'square', 2], [336, 396, 'rect', 4], [336, 480, 'rect', 4], [192, 490, 'capsule', 4]
  ]) {
    const link = start({ native: {
      '@app-module/system.device': { getInfo({ success }) { success({ screenWidth: width, screenHeight: height, screenShape: 'rect' }) } }
    } })
    assert.equal(link.page.layoutProfile, profile)
    if (profile === 'rect' || profile === 'square') assert.equal(link.page.ui.confirmActions, 'confirm-actions')
    assert.equal(link.page.useTwoPageShell, profile === 'square')
    link.hello()
    const mapped = ['lock', 'climate', 'window_vent', 'trunk']
    link.reply({ mapped, available: ['climate'] })
    assert.equal(link.page.displayRows.length, count)
    assert.deepEqual(Array.from(link.page.displayRows).flatMap(row => [row.first.id, row.second.id].filter(Boolean)), mapped)
  }
  assert.equal(start().page.layoutProfile, 'square')
})

test('round RPK restores single-page mode on reopen even when storage responds after startup', () => {
  const fixture = hapticsFixture()
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
  }
  const first = start(fixture)
  assert.equal(first.page.layoutProfile, 'circle')
  assert.equal(first.page.useTwoPageShell, true)
  first.page.openSettings()
  first.page.changeTwoPage({ checked: false })
  assert.equal(first.page.useTwoPageShell, false)
  assert.deepEqual(JSON.parse(fixture.values.get('circle-two-page')), { twoPage: false, revision: 0, pending: true })
  first.page.onDestroy()

  const storage = fixture.native['@app-module/system.storage']
  const get = storage.get
  let restoreDisplay
  storage.get = request => {
    if (request.key === 'circle-two-page') restoreDisplay = () => get(request)
    else get(request)
  }
  const reopened = start(fixture)
  reopened.advance(400)
  assert.equal(reopened.page.homeLayoutReady, false)
  assertStartup(reopened)
  restoreDisplay()
  assert.equal(reopened.page.homeLayoutReady, true)
  assert.equal(reopened.page.useTwoPageShell, false)
  assert.equal(reopened.page.twoPageChecked, false)
  reopened.hello({ features: ['band_display'], bandDisplay: { twoPage: true, revision: 5 } })
  reopened.reply({ bandDisplay: { twoPage: true, revision: 5 } })
  assert.equal(reopened.page.useTwoPageShell, true)
})

test('a round display change made during startup wins over a delayed storage read', () => {
  const fixture = hapticsFixture()
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
  }
  const storage = fixture.native['@app-module/system.storage']
  const get = storage.get
  let restoreDisplay
  storage.get = request => {
    if (request.key === 'circle-two-page') restoreDisplay = request.success
    else get(request)
  }
  const link = start(fixture)
  link.advance(400)
  link.page.changeTwoPage({ checked: false })
  restoreDisplay('on')
  assert.equal(link.page.useTwoPageShell, false)
  assert.deepEqual(JSON.parse(fixture.values.get('circle-two-page')), { twoPage: false, revision: 0, pending: true })
})

test('rect profile can toggle 2-page watch mode in Settings and persists across reopen', () => {
  const fixture = hapticsFixture()
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
  }
  const sourceUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  assert.match(sourceUx, /if="\{\{ canChangeDisplay \}\}">[\s\S]*双屏显示/)
  assert.match(sourceUx, /if="\{\{ homePhase === 'ready' && !settingsOpen && useTwoPageShell \}\}"/)
  assert.match(sourceUx, /class="confirm-overlay" if="\{\{ confirmTitle \}\}"/)
  assert.match(sourceUx, /@click="execute">确认<\/text>\s*<text[^>]+@click="cancel">取消<\/text>/)

  const link = start(fixture)
  assert.equal(link.page.layoutProfile, 'rect')
  assert.equal(link.page.rectTwoPage, false)
  assert.equal(link.page.useTwoPageShell, false)
  link.hello()
  link.reply({ mapped: ['lock', 'climate'], available: ['climate'] })
  assert.equal(link.page.displayRows.length, 2)
  assert.match(link.page.displayRows[0].first.style, /tile-rect/)
  assert.match(link.page.displayRows[0].first.watchCellStyle, /watch-cell-single watch-cell-rect/)
  assert.equal(link.page.displayRows[0].first.watchCellCopyStyle, 'watch-control-copy watch-control-copy-single')
  assert.equal(link.page.displayRows[1].first.watchCellCopyStyle, link.page.displayRows[0].first.watchCellCopyStyle)
  assert.equal(link.page.displayRows[0].second.id, '')
  assert.equal(link.page.displayRows[0].first.watchOrbSizeStyle, 'watch-orb-single')

  link.page.openSettings()
  link.page.changeRectTwoPage({ checked: true })
  assert.equal(link.page.rectTwoPage, true)
  assert.equal(link.page.useTwoPageShell, true)
  assert.equal(link.page.displayRows.length, 2)
  assert.equal(link.page.displayRows[1].first.id, 'climate')
  assert.equal(JSON.parse(fixture.values.get('rect-two-page')).twoPage, true)
  link.page.closeSettings()

  link.page.onWatchPageChange({ index: 1 })
  assert.equal(link.page.watchPage, 1)
  assert.deepEqual(fixture.pulses, ['short'])
  link.page.setWatchPage(0)
  assert.equal(link.page.watchPage, 0)

  const reopened = start(fixture)
  assert.equal(reopened.page.layoutProfile, 'rect')
  assert.equal(reopened.page.rectTwoPage, true)
  assert.equal(reopened.page.useTwoPageShell, true)

  reopened.page.changeRectTwoPage({ checked: false })
  assert.equal(reopened.page.rectTwoPage, false)
  assert.equal(reopened.page.useTwoPageShell, false)
  assert.equal(reopened.page.watchPage, 0)
  assert.equal(JSON.parse(fixture.values.get('rect-two-page')).twoPage, false)
})

test('startup waits for the saved tall-screen mode before exposing the home layout', () => {
  let receiveDevice
  let receiveDisplay
  const link = start({ native: {
    '@app-module/system.device': { getInfo({ success }) { receiveDevice = success } },
    '@app-module/system.storage': {
      get({ key, success }) {
        if (key === 'rect-two-page') receiveDisplay = success
        else success('')
      },
      set() {}
    }
  } })
  assert.equal(link.page.homeLayoutReady, false)
  receiveDevice({ screenWidth: 336, screenHeight: 396, screenShape: 'rect' })
  assert.equal(link.page.homeLayoutReady, false)
  receiveDisplay('on')
  assert.equal(link.page.homeLayoutReady, true)
  assert.equal(link.page.useTwoPageShell, true)
  assert.match(link.page.watchControlsUi.settingsPill, /watch-settings-pill-short/)
  assert.equal(link.page.total, '—')
  link.hello()
  link.reply({ vehicle: { totalKm: 298, updatedAt: 1795482900000 } })
  assert.equal(link.page.total, '298')
  assert.equal(link.page.useTwoPageShell, true)
  assert.match(link.page.displayRows[0].first.watchCellStyle, /watch-cell-rect-short/)
})

test('a late screen profile and saved mode never reveal a provisional home layout', () => {
  const values = new Map([
    ['vehicle-snapshot', JSON.stringify({ totalKm: 320, updatedAt: 1795482900000 })],
    ['rect-two-page', JSON.stringify({ twoPage: false, revision: 3, pending: false })]
  ])
  const fixture = hapticsFixture(values)
  let resolveDevice
  let resolveDisplay
  fixture.native['@app-module/system.device'] = { getInfo: ({ success }) => { resolveDevice = success } }
  const storage = fixture.native['@app-module/system.storage']
  const load = storage.get
  storage.get = request => {
    if (request.key === 'rect-two-page') resolveDisplay = () => load(request)
    else load(request)
  }

  const link = start(fixture)
  link.hello({ features: ['band_display'], bandDisplay: { twoPage: true, revision: 4 } })
  link.advance(500)
  assertStartup(link)
  resolveDevice({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' })
  link.advance(500)
  assertStartup(link)
  resolveDisplay()

  assert.equal(link.page.homePhase, 'ready')
  assert.equal(link.page.watchPage, 0)
  assert.ok(shellElements(link, 'watchSwiper').some(node => node.text === '320'))
  assert.ok(walk([link.render()]).every(node => node.id !== 'flatSingleShell'))
})

test('cached vehicle uses local layout immediately and stays visible on resume', () => {
  const fixture = hapticsFixture(new Map([
    ['vehicle-snapshot', JSON.stringify({ totalKm: 320, updatedAt: 1795482900000 })],
    ['rect-two-page', JSON.stringify({ twoPage: false, revision: 2, pending: false })]
  ]))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  link.advance(700)
  assert.ok(shellElements(link, 'flatSingleShell').some(node => node.text === '320'))
  assert.deepEqual(Array.from(link.page.available), [])
  link.hello({ features: ['band_display'], bandDisplay: { twoPage: true, revision: 3 } })
  assert.ok(shellElements(link, 'watchSwiper').length)
  assert.equal(JSON.parse(fixture.values.get('rect-two-page')).twoPage, true)

  link.page.onHide()
  fixture.alreadyOpen = false
  link.page.onShow()
  link.advance(100)
  assert.ok(shellElements(link, 'watchSwiper').length)
  link.advance(3200)
  assert.ok(shellElements(link, 'watchSwiper').length)
  assert.ok(walk([link.render()]).every(node => node.id !== 'flatSingleShell'))
})

test('a connected band shows cached readings while waiting for status', () => {
  const fixture = hapticsFixture(new Map([
    ['vehicle-snapshot', JSON.stringify({ totalKm: 320, updatedAt: 1795482900000 })],
    ['rect-two-page', JSON.stringify({ twoPage: false, revision: 2, pending: false })]
  ]))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  link.hello({ features: ['band_display'] })
  link.advance(4500)
  assert.equal(link.page.homePhase, 'ready')
  link.reply({ bandDisplay: { twoPage: true, revision: 3 }, vehicle: { totalKm: 321 } })
  assert.ok(shellElements(link, 'watchSwiper').some(node => node.text === '321'))
})

test('phone and rectangular band synchronize display choices without replacing a newer phone change', () => {
  const fixture = hapticsFixture()
  fixture.values.set('rect-two-page', 'on')
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  link.hello({ features: ['confirm', 'band_display'], bandDisplay: { twoPage: false, revision: 0 } })
  assert.equal(link.sent.at(-1).data.bandDisplay.twoPage, true)
  assert.equal(link.sent.at(-1).data.bandDisplay.revision, 0)
  link.reply({ bandDisplay: { twoPage: true, revision: 1 } })
  assert.equal(link.page.useTwoPageShell, true)
  link.page.syncStatus()
  link.reply({ bandDisplay: { twoPage: false, revision: 2 } })
  assert.equal(link.page.useTwoPageShell, false)

  link.page.changeRectTwoPage({ checked: true })
  assert.equal(link.sent.at(-1).data.bandDisplay.revision, 2)
  link.page.changeRectTwoPage({ checked: false })
  link.reply({ bandDisplay: { twoPage: true, revision: 3 } })
  assert.equal(link.page.useTwoPageShell, false)
  link.page.syncStatus()
  assert.equal(link.sent.at(-1).data.bandDisplay.revision, 3)
  assert.equal(link.sent.at(-1).data.bandDisplay.twoPage, false)
  link.reply({ bandDisplay: { twoPage: false, revision: 4 } })
  assert.deepEqual(JSON.parse(fixture.values.get('rect-two-page')), { twoPage: false, revision: 4, pending: false })
})

test('second-page upward pull refreshes once on release and leaves down gestures to the pager', () => {
  const link = start()
  link.hello()
  link.reply()
  const touch = (x, y, identifier = 0) => ({ clientX: x, clientY: y, identifier })
  const begin = () => link.page.startControlsPull({ touches: [touch(160, 260)] })
  const move = (x, y) => link.page.moveControlsPull({ touches: [touch(x, y)] })
  const end = (x, y) => link.page.endControlsPull({ changedTouches: [touch(x, y)] })
  const before = link.sent.length
  begin()
  end(160, 180)
  link.page.setWatchPage(1)
  begin()
  move(163, 230)
  assert.equal(link.page.controlsPullText, '上拉刷新')
  assert.ok(link.page.controlsPullOffset < 0 && link.page.controlsPullProgress > 0)
  end(163, 230)
  begin()
  end(160, 334)
  begin()
  end(260, 180)
  assert.equal(link.sent.length, before)
  begin()
  move(164, 184)
  assert.equal(link.page.controlsPullText, '松手刷新')
  assert.equal(link.page.controlsPullProgress, 100)
  assert.deepEqual(JSON.parse(link.page.controlsPullTransform), { translateY: '-19px' })
  assert.equal(link.sent.length, before)
  end(164, 184)
  assert.equal(link.page.watchPage, 1)
  assert.equal(link.sent.at(-1).data.type, 'refresh')
  assert.equal(link.page.controlsPullText, '')
  assert.equal(link.page.controlsPullOffset, 0)
  assert.deepEqual(JSON.parse(link.page.controlsPullTransform), { translateY: '0px' })
  assert.equal(link.page.refreshing, true)
  end(164, 184)
  assert.equal(link.sent.length, before + 1)
  link.reply()
  assert.equal(link.page.refreshing, false)
  begin()
  move(164, 184)
  link.page.onWatchPageChange({ index: 0 })
  end(164, 184)
  assert.equal(link.sent.length, before + 1)
})

test('capsule uses phone themes without a local editor and keeps the theme behind the controls', () => {
  const fixture = hapticsFixture()
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' }) }
  }
  const link = start(fixture)
  const fixed = { themeId: 'coast', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  link.hello({ features: ['confirm', 'band_display'], bandDisplay: { twoPage: true, revision: 1 }, theme: fixed })
  link.reply()
  link.page.openThemeEditor()
  assert.equal(link.page.themeEditorOpen, false)
  assert.equal(link.page.useTwoPageShell, true)
  assert.match(link.page.themeArt, /capsule\/coast-day\.jpg$/)
  assert.equal(link.page.themeDay, true)
  link.page.syncStatus()
  link.reply({ theme: { ...fixed, variant: 'night' } })
  assert.match(link.page.themeArt, /capsule\/coast-night\.jpg$/)
  assert.equal(link.page.themeDay, false)
  link.page.receiveTheme({ ...fixed, themeId: 'alpine', variant: 'night' })
  assert.match(link.page.themeArt, /capsule\/alpine-night\.jpg$/)
  assert.equal(link.page.themeDay, false)
  const source = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  assert.match(source, /<stack class="page">\s*<stack class="theme-layer">[\s\S]*?<\/stack>\s*<div id="startupScreen"/)
  assert.doesNotMatch(source, /theme-scrim|theme-active-(day|night)/)
})

test('themes switch at a local clock boundary and persist an independent fixed choice offline', () => {
  const fixture = hapticsFixture()
  fixture.now = new Date(2026, 10, 26, 17, 59, 59).getTime()
  const link = start(fixture)
  const phone = { themeId: 'sky', mode: 'schedule', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  link.hello({ theme: phone })
  link.reply()
  assert.match(link.page.themeArt, /square\/sky-day\.jpg$/)
  link.advance(900)
  assert.match(link.page.themeArt, /square\/sky-night\.jpg$/)

  link.page.openSettings()
  link.page.openThemeEditor()
  assert.equal(link.page.themeDraftChoice, 0)
  link.page.changeThemeChoice({ newSelected: 3 })
  assert.equal(link.page.themeTimesExpanded, false)
  link.page.toggleThemeTimes()
  assert.equal(link.page.themeTimesExpanded, true)
  link.page.changeThemeNight({ hour: '06', minute: '00' })
  link.page.saveThemeEditor()
  assert.ok(link.page.themeEditorError)
  link.page.changeThemeDay({ hour: '23', minute: '30' })
  link.page.changeThemeNight({ hour: '06', minute: '15' })
  link.page.saveThemeEditor()
  link.page.refreshTheme(new Date(2026, 10, 27, 5, 59))
  assert.match(link.page.themeArt, /ridge-day\.jpg$/)
  link.page.refreshTheme(new Date(2026, 10, 27, 6, 15))
  assert.match(link.page.themeArt, /ridge-night\.jpg$/)

  link.page.openThemeEditor()
  link.page.changeThemeMode({ newSelected: 2 })
  assert.equal(link.page.themeTimesExpanded, false)
  link.page.saveThemeEditor()
  link.page.receiveTheme({ ...phone, themeId: 'city' })
  assert.match(link.page.themeArt, /ridge-night\.jpg$/)
  assert.equal(link.page.themeTimer, null)
  const reopened = start(fixture)
  assert.match(reopened.page.themeArt, /ridge-night\.jpg$/)
  reopened.page.openSettings()
  reopened.page.openThemeEditor()
  reopened.page.changeThemeChoice({ newSelected: 0 })
  reopened.page.saveThemeEditor()
  assert.match(reopened.page.themeArt, /city-day\.jpg$/)
  reopened.page.receiveTheme({ ...phone, themeId: 'unknown' })
  assert.match(reopened.page.themeArt, /city-day\.jpg$/)
  reopened.page.onHide()
  assert.equal(reopened.page.themeTimer, null)
})

test('car image sync pulls chunks when hash changes, caches via system.file, and yields to user controls', () => {
  const files = new Map()
  const storage = new Map()
  const pngBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 1, 2, 3, 4, 5, 6, 7, 8])
  const b64 = pngBytes.toString('base64')
  const part0 = b64.slice(0, 8)
  const part1 = b64.slice(8)
  const link = start({
    native: {
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      },
      '@app-module/system.file': {
        writeArrayBuffer({ uri, buffer, success }) {
          files.set(uri, Buffer.from(buffer))
          success()
        },
        delete({ uri }) { files.delete(uri) }
      }
    }
  })
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'car_image'] })
  link.reply({ carImageHash: 'carhash01234', carImageChunks: 2 })
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  assert.equal(link.sent.at(-1).data.hash, 'carhash01234')
  assert.equal(link.sent.at(-1).data.index, 0)
  assert.equal(link.page.busy, false)

  link.receive({ v: 1, id: link.sent.at(-1).data.id, type: 'car_image_reply', hash: 'carhash01234', index: 0, total: 2, data: part0 })
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  assert.equal(link.sent.at(-1).data.index, 1)

  link.receive({ v: 1, id: link.sent.at(-1).data.id, type: 'car_image_reply', hash: 'carhash01234', index: 1, total: 2, data: part1 })
  assert.equal(link.page.carImageSrc, 'internal://files/car_carhash01234.png')
  assert.deepEqual(files.get('internal://files/car_carhash01234.png'), pngBytes)

  link.page.syncStatus()
  link.reply({ carImageHash: 'newhash99999', carImageChunks: 1 })
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  link.page.select('climate')
  assert.equal(link.sent.at(-1).data.type, 'prepare', 'User control must supersede background car_image fetch')
  link.reply(CLIMATE_CONFIRMATION)
  link.page.cancel()

  link.page.onCarImageError()
  assert.equal(link.page.carImageSrc, '')
  assert.equal(link.page.hasRealCarImage, false)
})

test('cold sync makes widget icons visible before requesting a large vehicle image', () => {
  const files = new Map()
  const png = Buffer.from([0x89, 0x50, 0x4e, 0x47, 1, 2, 3, 4])
  const link = start({ native: {
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() }
    }
  } })
  link.hello({ features: ['car_image', 'control_icons'] })
  link.reply({ carImageHash: 'vehicle-photo', carImageChunks: 96,
    actionIcons: { climate: ['climate-icon', 1] } })
  const icon = link.sent.at(-1).data
  assert.equal(icon.type, 'control_icon')
  link.receive({ v: 1, id: icon.id, type: 'control_icon_reply', hash: icon.hash, index: 0, total: 1,
    data: png.toString('base64') })
  assert.deepEqual(files.get('internal://files/cicon_climate-icon.png'), png)
  const image = link.sent.at(-1).data
  assert.equal(image.type, 'car_image')
  assert.equal(image.hash, 'vehicle-photo')
  assert.equal(image.index, 0)
})

test('an asset timeout keeps the connection and continues with the other asset', () => {
  const link = start()
  link.hello({ features: ['car_image', 'control_icons'] })
  link.reply({ carImageHash: 'vehicle-photo', carImageChunks: 2,
    actionIcons: { climate: ['climate-icon', 1] } })
  assert.equal(link.sent.at(-1).data.type, 'control_icon')
  link.advance(8000)
  assert.equal(link.page.linked, true)
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  link.advance(8000)
  assert.equal(link.page.linked, true)
  assert.equal(link.page.pending, null)
  assert.equal(link.types().filter(type => type === 'hello').length, 1)
})

test('repeated car image transfer failures stop polling the same hash until user refresh', () => {
  const link = start()
  link.hello({ features: ['car_image', 'refresh'] })
  const payload = { carImageHash: 'vehicle-photo', carImageChunks: 3 }
  link.reply(payload)
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  link.advance(8000)

  link.advance(12000)
  link.reply(payload)
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  link.advance(8000)
  assert.equal(link.page.failedCarImageHash, 'vehicle-photo')

  const before = link.sent.filter(item => item.data.type === 'car_image').length
  link.advance(12000)
  link.reply(payload)
  assert.equal(link.sent.filter(item => item.data.type === 'car_image').length, before)

  link.page.refresh()
  assert.equal(link.sent.at(-1).data.type, 'refresh')
  link.reply({ ...payload, status: 'refreshed' })
  assert.equal(link.sent.at(-1).data.type, 'car_image')
})

test('a user refresh can preempt and restart a background icon download', () => {
  const link = start()
  link.hello({ features: ['refresh', 'control_icons'] })
  const assets = { actionIcons: { climate: ['climate-icon', 2] } }
  link.reply(assets)
  const old = link.sent.at(-1).data
  assert.equal(old.type, 'control_icon')
  link.page.refresh()
  assert.equal(link.sent.at(-1).data.type, 'refresh')
  link.receive({ v: 1, id: old.id, type: 'control_icon_reply', hash: old.hash, index: 0, total: 2, data: 'old' })
  link.reply({ ...assets, status: 'refreshed' })
  const current = link.sent.at(-1).data
  assert.equal(current.type, 'control_icon')
  assert.equal(current.hash, old.hash)
  assert.notEqual(current.id, old.id)
  assert.equal(current.index, 0)
})

test('departure warning is display-only and disappears on the next normal or cached reading', () => {
  const link = start(hapticsFixture())
  link.hello()
  const vehicle = { motion: '已上锁', totalKm: 520, updatedAt: 1700000000000 }
  link.reply({ vehicle, departureGuard: '天窗未关' })
  assert.equal(link.page.motion, '天窗未关')
  assert.equal(link.page.lockUnlocked, false)
  assert.equal(vehicle.motion, '已上锁')
  link.page.refresh()
  link.reply({ vehicle, vehicleCached: true, departureGuard: '未上锁' })
  assert.equal(link.page.motion, '已上锁')
  link.advance(12000)
  link.reply({ vehicle })
  assert.equal(link.page.motion, '已上锁')
})

test('offline parking countdown follows minute boundaries without a status request or haptic', () => {
  const now = 1800000000000
  const parking = { spot: 'B2', at: now - 1000, note: '东门', remindAt: now + 61100 }
  const stored = new Map([['vehicle-snapshot', JSON.stringify({ parking, vehicleId: 'car_a' })]])
  const fixture = hapticsFixture(stored)
  const link = start({ ...fixture, now })
  const control = start({ ...hapticsFixture(), now })
  assert.equal(link.page.parkingMinutes, 2)
  assert.match(link.page.parkingDetail, /距提醒 2 分钟.*东门/)
  link.advance(999)
  assert.equal(link.page.parkingMinutes, 2)
  link.advance(1)
  assert.equal(link.page.parkingMinutes, 1)
  link.advance(60000)
  control.advance(61000)
  assert.equal(link.page.parkingMinutes, 0)
  assert.equal(link.page.parkingTimer, null)
  assert.doesNotMatch(link.page.parkingDetail, /距提醒/)
  assert.equal(link.page.parkingSpot, 'B2')
  assert.equal(link.sent.length, control.sent.length)
  assert.equal(fixture.pulses.length, 0)
})

test('parking edits, invalid reminders and same-brand switch replace or cancel a visible timer', () => {
  const now = 1800000000000
  const link = start({ now })
  const card = { spot: 'A1', at: now, remindAt: now + 120000 }
  link.hello({ vehicleId: 'car_a' })
  link.reply({ vehicleId: 'car_a', vehicle: { parking: card } })
  assert.equal(link.page.parkingMinutes, 2)
  link.page.displayParking({ parking: { ...card, remindAt: now + 1100 } }, 'car_a')
  assert.equal(link.page.parkingMinutes, 1)
  link.page.onHide()
  assert.equal(link.page.parkingTimer, null)
  link.advance(1100)
  link.page.onShow()
  assert.equal(link.page.parkingMinutes, 0)
  for (const remindAt of [undefined, now, '1800000001000', now + 2222.5, 1e13]) {
    link.page.displayParking({ parking: { ...card, remindAt } }, 'car_a')
    assert.equal(link.page.parkingTimer, null)
    assert.equal(link.page.parkingSpot, 'A1')
  }
  link.page.displayParking({ parking: card }, 'car_a')
  assert.notEqual(link.page.parkingTimer, null)
  link.page.acceptHelloVehicle('car_b')
  assert.equal(link.page.parkingSpot, '')
  assert.equal(link.page.parkingTimer, null)
})

test('parking note survives a cold start without manufacturing vehicle telemetry and clears on the next reply', () => {
  const vehicle = { updatedAt: 0, parking: { spot: 'B2 C-058', at: 1800000000000, note: '3 号梯' } }
  const stored = new Map([['vehicle-snapshot', JSON.stringify({ ...vehicle, vehicleId: 'car_a' })]])
  const link = start(hapticsFixture(stored))
  assert.equal(link.page.parkingSpot, 'B2 C-058')
  assert.equal(link.page.vehicleReady, false)
  assert.match(link.page.parkingDetail, /3 号梯/)
  link.hello({ vehicleId: 'car_a' })
  link.reply({ vehicleId: 'car_a', vehicle: { totalKm: 120, updatedAt: 1800000000001 } })
  assert.equal(link.page.parkingSpot, '')
  assert.equal(JSON.parse(stored.get('vehicle-snapshot')).parking, undefined)
})

test('square startup keeps the displayed time through hello and cache-to-live status', () => {
  const vehicle = { updatedAt: 1700000000000, updatedLabel: '11-29 19:20', totalKm: 520 }
  const fixture = hapticsFixture(new Map([['vehicle-snapshot', JSON.stringify(vehicle)]]))
  const link = start(fixture)
  assert.equal(link.page.layoutProfile, 'square')
  assert.equal(link.page.modeLabel, '离线缓存')
  assert.equal(link.page.refreshText, vehicle.updatedLabel)
  link.hello()
  assert.equal(link.page.refreshText, vehicle.updatedLabel)
  link.reply({ vehicle, vehicleCached: true })
  assert.equal(link.page.refreshText, vehicle.updatedLabel)
  link.advance(12000)
  link.reply({ vehicle })
  assert.equal(link.page.refreshText, vehicle.updatedLabel)
  link.page.refresh()
  assert.equal(link.page.refreshText, '正在刷新…')
  const updatedVehicle = { ...vehicle, updatedAt: vehicle.updatedAt + 60000, updatedLabel: '11-29 19:21' }
  link.reply({ vehicle: updatedVehicle })
  assert.equal(link.page.refreshText, updatedVehicle.updatedLabel)
})

test('startup loads cached car image directly without flashing the bundled default car image', () => {
  const storage = new Map([
    ['vehicle-snapshot', JSON.stringify({ brand: 'GALAXY', updatedAt: 1700000000000, totalKm: 520 })],
    ['car-image-cache', JSON.stringify({ hash: 'cached777', uri: 'internal://files/car_cached777.png', brand: 'GALAXY' })]
  ])
  let deliverImageCache = null
  const link = start({
    native: {
      '@app-module/system.storage': {
        get({ key, success }) {
          if (key === 'car-image-cache') {
            deliverImageCache = () => success(storage.get(key) || '')
            return
          }
          success(storage.get(key) || '')
        },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  assert.equal(link.page.carImageSrc, '')
  deliverImageCache()
  assert.equal(link.page.carImageSrc, 'internal://files/car_cached777.png')
  assert.equal(link.page.carImageHash, 'cached777')

  const lynkStorage = new Map([
    ['vehicle-snapshot', JSON.stringify({ brand: 'LYNKCO', updatedAt: 1700000000000, totalKm: 410 })],
    ['car-image-cache', JSON.stringify({ hash: 'lynk888', uri: 'internal://files/car_lynk888.png', brand: 'LYNKCO' })]
  ])
  let deliverSnapshot = null
  const lynk = start({
    native: {
      '@app-module/system.storage': {
        get({ key, success }) {
          if (key === 'vehicle-snapshot') {
            deliverSnapshot = () => success(lynkStorage.get(key) || '')
            return
          }
          success(lynkStorage.get(key) || '')
        },
        set({ key, value, complete }) { lynkStorage.set(key, value); if (complete) complete() }
      }
    }
  })
  assert.equal(lynk.page.carImageSrc, '')
  deliverSnapshot()
  assert.equal(lynk.page.brand, 'LYNKCO')
  assert.equal(lynk.page.carImageSrc, 'internal://files/car_lynk888.png')

  let deliverCircleCache = null
  const circle = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) {
          if (key === 'car-image-cache') {
            deliverCircleCache = () => success(storage.get(key) || '')
            return
          }
          success(storage.get(key) || '')
        },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  assert.equal(circle.page.homeLayoutReady, false)
  assert.equal(circle.page.carImageSrc, '')
  deliverCircleCache()
  assert.equal(circle.page.homeLayoutReady, true)
  assert.equal(circle.page.carImageSrc, 'internal://files/car_cached777.png')
})

test('both home layouts keep a vehicle image when themes change and recover a broken cache without fake fallback', () => {
  const cached = 'internal://files/car_theme888.png'
  const fixture = hapticsFixture()
  fixture.values.set('vehicle-snapshot', JSON.stringify({ brand: 'LYNKCO', updatedAt: 1700000000000, totalKm: 207 }))
  fixture.values.set('car-image-cache', JSON.stringify({ hash: 'theme888', uri: cached, brand: 'LYNKCO' }))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  const theme = { themeId: 'coast', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  link.hello({ brand: 'LYNKCO', features: ['confirm', 'car_image'], theme })
  link.reply({ brand: 'LYNKCO' })
  assert.equal(link.page.displayCarImage, cached)
  assert.equal(link.page.hasRealCarImage, true)
  assert.equal(link.page.themeTileClass, ' theme-tile-day')
  link.page.changeRectTwoPage({ checked: true })
  link.page.receiveTheme({ ...theme, themeId: 'alpine', variant: 'night' })
  assert.equal(link.page.displayCarImage, cached)
  assert.equal(link.page.themeTileClass, ' theme-tile-night')
  link.page.onCarImageError()
  assert.equal(link.page.displayCarImage, '')
  assert.equal(link.page.hasRealCarImage, false)
  link.page.syncStatus()
  link.reply({ brand: 'LYNKCO', carImageHash: 'theme888', carImageChunks: 1 })
  assert.equal(link.sent.at(-1).data.type, 'car_image')
  assert.equal(link.sent.at(-1).data.hash, 'theme888')

  const waiting = start({
    native: { '@app-module/system.storage': { get() {}, set() {} } }
  })
  assert.equal(waiting.page.displayCarImage, '')
  assert.equal(waiting.page.hasRealCarImage, false)
  waiting.page.receiveTheme(theme)
  assert.equal(waiting.page.displayCarImage, '')
})

test('vehicle name defaults to generic label, syncs from phone, persists in snapshot, and circular orbs adapt to count and active state', () => {
  const storage = new Map()
  const circle = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' })
        }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  assert.equal(circle.page.vehicleName, '我的座驾')
  circle.hello()
  circle.reply({
    vehicleName: '  俊哥的星耀8  ',
    vehicle: { totalKm: 470, electricKm: 120, fuelKm: 350, motion: '已驻车', updatedAt: 1700000000000, updatedLabel: '20:00' },
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' }
  })
  assert.equal(circle.page.vehicleName, '俊哥的星耀8')
  assert.equal(circle.page.displayRows[0].first.watchOrbSizeStyle, 'watch-orb-hero')
  assert.equal(circle.page.displayRows[0].first.watchOrbStyle, 'watch-orb watch-orb-ready')

  circle.page.syncStatus()
  circle.reply({
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'close' }
  })
  assert.equal(circle.page.displayRows[0].first.watchOrbSizeStyle, 'watch-orb-pair')
  assert.equal(circle.page.displayRows[0].first.watchOrbStyle, 'watch-orb watch-orb-ready watch-orb-active')
  assert.equal(circle.page.displayRows[0].second.watchOrbStyle, 'watch-orb watch-orb-ready watch-orb-active')

  circle.page.syncStatus()
  circle.reply({
    vehicleName: '   ',
    mapped: ['lock', 'climate', 'window_vent', 'trunk'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' }
  })
  assert.equal(circle.page.vehicleName, '我的座驾')
  assert.equal(circle.page.displayRows[0].first.watchOrbSizeStyle, 'watch-orb-grid')

  const reopened = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  assert.equal(reopened.page.vehicleName, '我的座驾')
})

test('energy readings fall back to battery percentage when kilometers are unavailable', () => {
  const link = start()
  const breakdown = () => Array.from(link.page.rangeBreakdown, ({ id, value }) => [id, value])
  assert.deepEqual(breakdown(), [])
  link.hello()
  link.reply({
    vehicle: { totalKm: 643, electricPercent: 97, fuelKm: 517, fuelPercent: 48, motion: '已驻车', updatedAt: 1700000000000, updatedLabel: '20:20' }
  })
  assert.equal(link.page.total, '643')
  assert.equal(link.page.totalUnit, '\u00a0km')
  assert.equal(link.page.electric, '97')
  assert.equal(link.page.electricUnit, '%')
  assert.equal(link.page.fuel, '517')
  assert.equal(link.page.fuelUnit, '\u00a0km')
  assert.deepEqual(breakdown(), [['electric', '97%'], ['fuel', '517\u00a0km']])
  assert.deepEqual(Array.from(link.page.rangeBreakdown, reading => reading.percent), [97, 48])

  link.page.syncStatus()
  link.reply({
    vehicle: { electricPercent: 85, motion: '充电中', updatedAt: 1700000060000, updatedLabel: '20:21' }
  })
  assert.equal(link.page.total, '85')
  assert.equal(link.page.totalUnit, '%')
  assert.equal(link.page.electric, '85')
  assert.equal(link.page.electricUnit, '%')
  assert.deepEqual(breakdown(), [['electric', '85%']])
  assert.equal(link.page.rangeBreakdown[0].percent, 85)
})


test('Lynk distinguishes category from vehicle state and keeps stable IDs for verified controls', () => {
  const link = start()
  link.hello({ brand: 'LYNKCO' })
  const state = { brand: 'LYNKCO', mapped: ['lynk_unlock', 'lynk_window', 'lynk_kjck', 'lynk_ccqk'],
    available: ['lynk_unlock', 'lynk_window', 'lynk_kjck', 'lynk_ccqk'], controlDirections: {},
    controlLabels: { lynk_unlock: '车锁', lynk_kjck: '后备箱', lynk_window: '车窗' },
    controlStates: { lynk_unlock: 'state_unknown', lynk_window: 'unknown', lynk_kjck: 'state_unknown' } }
  link.reply(state)
  assert.equal(link.page.brand, 'LYNKCO')
  assert.equal(link.page.displayRows[0].first.label, '车锁')
  assert.equal(link.page.displayRows[0].first.hint, '状态未知')
  assert.equal(link.page.displayRows[0].second.displayLabel, '待验证')
  assert.equal(link.page.displayRows[0].second.displayHint, '功能2')
  assert.equal(link.page.displayRows[1].second.displayLabel, '待验证')
  assert.equal(link.page.displayRows[1].first.label, '后备箱')
  const before = link.sent.length
  link.page.select('lynk_window')
  link.page.select('lynk_ccqk')
  link.page.execute()
  assert.equal(link.sent.length, before)
  link.page.select('lynk_kjck')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  assert.equal(link.sent.at(-1).data.action, 'lynk_kjck')
  assert.equal(link.sent.at(-1).data.controlDirection, undefined)
  link.reply({ ...state, status: 'confirm', action: 'lynk_kjck', token: 'a'.repeat(36), message: '后备箱' })
  assert.equal(link.page.confirmTitle, '后备箱')
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, "execute")
  assert.equal(link.sent.at(-1).data.token, "a".repeat(36))
  assert.equal(link.sent.at(-1).data.action, "lynk_kjck")
})

test('Lynk drops a hidden slot and ignores a confirmation after the requested slot becomes unverified', () => {
  const link = start()
  link.hello({ brand: 'LYNKCO' })
  const state = { brand: 'LYNKCO', mapped: ['lynk_unlock', 'lynk_window'], available: ['lynk_unlock', 'lynk_window'],
    controlLabels: { lynk_unlock: '车锁', lynk_window: '车窗', lynk_ccqk: '后备箱' } }
  link.reply(state)
  assert.deepEqual(Array.from(link.page.mapped), ['lynk_unlock', 'lynk_window'])
  link.page.select('lynk_window')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  const before = link.sent.length
  link.reply({ ...state, status: 'confirm', action: 'lynk_window', token: 'b'.repeat(36), message: '车窗',
    confirmationRequired: false, controlStates: { lynk_window: 'unknown' } })
  link.page.execute()
  assert.equal(link.sent.length, before)
  assert.equal(link.page.confirmTitle, '')
})

test('brand changes drop Galaxy actions, old vehicle state and image identity', () => {
  const link = start()
  link.hello()
  link.reply({ vehicle: { totalKm: 600, updatedAt: 1700000000000 }, mapped: ['climate'], available: ['climate'] })
  link.page.carImageHash = 'galaxy-image'
  link.page.syncStatus()
  link.reply({ brand: 'LYNKCO', mapped: ['climate', 'lynk_ccqk'], available: ['climate', 'lynk_ccqk'], controlDirections: {} })
  assert.deepEqual(Array.from(link.page.mapped), ['lynk_ccqk'])
  assert.equal(link.page.carImageHash, '')
  assert.equal(link.page.total, '—')
  link.page.syncStatus()
  link.reply({ mapped: ['lynk_kjck', 'climate'], available: ['lynk_kjck', 'climate'] })
  assert.equal(link.page.brand, 'GALAXY')
  assert.deepEqual(Array.from(link.page.mapped), ['climate'])
})

test('Lynk official confirmation suspends fixed controls and expires the local prompt', () => {
  const link = start()
  link.hello({ brand: 'LYNKCO' })
  link.reply({ brand: 'LYNKCO', mapped: ['lynk_kjck'], available: ['lynk_kjck'], phoneConfirmation: true })
  const before = link.sent.length
  link.page.select('lynk_kjck')
  assert.equal(link.page.phoneConfirmation, true)
  assert.match(link.page.controlNotice, /领克/)
  assert.ok(link.sent.slice(before).every(item => item.data.type !== 'prepare' && item.data.type !== 'execute'))
})

test('Geely has its own vehicle cache and presents its official confirmation', () => {
  const link = start()
  link.hello()
  link.reply({ vehicle: { totalKm: 600, updatedAt: 1700000000000 }, mapped: ['climate'], available: ['climate'] })
  link.page.carImageHash = 'galaxy-image'
  link.page.syncStatus()
  link.reply({ brand: 'GEELY', vehicle: { fuelPercent: 52, updatedAt: 1700000000000 },
    mapped: ['find', 'lynk_window'], available: ['find', 'lynk_window'], phoneConfirmation: true })
  assert.equal(link.page.brand, 'GEELY')
  assert.equal(link.page.total, '52')
  assert.equal(link.page.totalUnit, '%')
  assert.equal(link.page.carImageHash, '')
  assert.deepEqual(Array.from(link.page.mapped), ['find'])
  assert.match(link.page.controlNotice, /吉利汽车/)
  link.page.syncStatus()
  link.reply({ brand: 'GEELY', mapped: ['find'], available: ['find'], armed: true })
  link.page.select('find')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  assert.equal(link.sent.at(-1).data.brand, 'GEELY')
})

test('Zeekr keeps a single range reading without placeholder breakdown or status', () => {
  const fixture = hapticsFixture()
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' }) }
  }
  const link = start(fixture)
  link.hello({ brand: 'ZEEKR' })
  assert.equal(link.page.brand, 'ZEEKR')
  link.reply({ brand: 'ZEEKR', vehicle: { totalKm: 277, updatedAt: 1700000000000, updatedLabel: '20:20' } })
  assert.equal(link.page.total, '277')
  assert.equal(link.page.totalUnit, '\u00a0km')
  assert.deepEqual(Array.from(link.page.rangeBreakdown), [])
  assert.equal(link.page.motion, '')
  link.page.toggleRange()
  assert.equal(link.page.showTotalRange, false)
  const nodes = shellElements(link, 'homeScroll')
  assert.ok(nodes.some(node => node.classes.includes('range-total')))
  assert.ok(nodes.every(node => !node.classes.some(name => ['range-breakdown', 'vehicle-motion-tag', 'split'].includes(name))))
})

test('Zeekr switches brand and requires confirmation before targeting its current slot', () => {
  const link = start()
  link.hello()
  link.reply({ vehicle: { totalKm: 600, updatedAt: 1700000000000 }, mapped: ['lock'], available: ['lock'] })
  link.page.carImageHash = 'old-vehicle'
  link.page.syncStatus()
  const state = { brand: 'ZEEKR', mapped: ['find', 'climate'], available: ['find'], armed: true }
  link.reply(state)
  assert.equal(link.page.brand, 'ZEEKR')
  assert.equal(link.page.carImageHash, '')
  assert.equal(link.page.carImageSrc, '')
  assert.equal(link.page.hasRealCarImage, false)
  assert.match(link.page.emptyLabel, /极氪/)
  link.page.select('find')
  assert.equal(link.sent.at(-1).data.type, 'prepare')
  assert.equal(link.sent.at(-1).data.brand, 'ZEEKR')
  link.reply({ ...state, status: 'confirm', action: 'find', token: 'z'.repeat(36), message: '寻车' })
  assert.equal(link.page.confirmTitle, '寻车')
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'execute')
  assert.equal(link.sent.at(-1).data.token, 'z'.repeat(36))
})


test('Lynk voice routes only lock and window through prepare and wearable confirmation', () => {
  for (const action of ['lynk_unlock', 'lynk_window']) {
    const link = start()
    link.hello({ brand: 'LYNKCO' })
    const state = { brand: 'LYNKCO', mapped: [action], available: [action],
      controlLabels: { [action]: action === 'lynk_unlock' ? '车锁' : '车窗' }, controlStates: { [action]: 'state_unknown' } }
    link.reply({ ...state, voiceAction: action })
    assert.equal(link.sent.at(-1).data.type, 'prepare')
    assert.equal(link.sent.at(-1).data.action, action)
    link.reply({ ...state, status: 'confirm', action,
      token: 'v'.repeat(36), message: '领克语音 · 核对当前卡片' })
    assert.match(link.page.confirmTitle, /核对/)
    assert.notEqual(link.sent.at(-1).data.type, 'execute')
    link.page.execute()
    assert.equal(link.sent.at(-1).data.type, 'execute')
    assert.equal(link.sent.at(-1).data.token, 'v'.repeat(36))
  }
  for (const action of ['TEST', 'lynk_kjck', 'lynk_ccqk', 'engine', 'heat', 'cool', 'sunroof', 'trunk', 'find']) {
    const link = start()
    link.hello({ brand: 'LYNKCO' })
    link.reply({ brand: 'LYNKCO', mapped: ['lynk_kjck', 'lynk_ccqk'], available: ['lynk_kjck', 'lynk_ccqk'],
      controlLabels: { lynk_kjck: '后备箱', lynk_ccqk: '天窗' }, voiceAction: action })
    assert.equal(link.sent.at(-1).data.type, 'status')
    assert.equal(link.page.confirmTitle, '')
  }
  const galaxy = start()
  galaxy.hello()
  galaxy.reply({ voiceAction: 'lynk_unlock' })
  assert.equal(galaxy.sent.at(-1).data.type, 'status')
})


test('configurable Lynk slot and owner mark contracts remain separate from Galaxy icon catalog', () => {
  const source = name => readFileSync(path.join(__dirname, '../../android/app/src/main/java/com/otrong/carcontrol/phone/', name), 'utf8')
  const config = source('BrandConfig.java')
  for (const [container, icon, progress] of [['fr_unlock', 'unlock', 'pb_unlock'], ['fr_window', 'window', 'pb_window'],
      ['fr_kjck', 'kjck', 'pb_kjck'], ['fr_ccqk', 'ccqk_on', 'pb_ccqk_on']]) {
    assert.ok(config.includes('new Slot("' + container + '", "' + icon + '", "' + progress + '")'))
  }
  assert.ok(config.includes("lynk ? SlotMode.CONFIGURABLE : SlotMode.DYNAMIC"))
  const mark = source('LynkMark.java')
  assert.ok(mark.includes("this.fingerprint.equals(fingerprint)"))
  assert.ok(mark.includes("this.description.equals(description)"))
  assert.doesNotMatch(mark, /car_wg_funicon_/)
  assert.match(source('GalaxyWidgets.java'), /binding\.mark\(\)\.observe\(slot, button\.fingerprint\(\), button\.label\(\)\) == LynkMark\.Observation\.SIGNATURE_CHANGED/)
})

test('crown focus follows homeLayoutReady, settings, confirmation, and two-page transitions', () => {
  const rect = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
      }
    }
  })
  const focused = []
  rect.page.$element = id => ({
    focus(options) { focused.push([id, options && options.focus]) }
  })

  rect.page.homeLayoutReady = false
  rect.page.rectTwoPageLoaded = true
  rect.page.updateHomeLayoutReady()
  assert.deepEqual(focused, [['startupScreen', true]])
  focused.length = 0
  rect.hello()
  rect.reply({ vehicle: { totalKm: 100 } })
  assert.deepEqual(focused, [['flatSingleShell', true]])
  rect.advance(60)
  assert.deepEqual(focused, [['flatSingleShell', true], ['flatSingleShell', true]])

  focused.length = 0
  rect.page.openSettings()
  rect.advance(60)
  assert.deepEqual(focused, [['settingsScroll', true], ['settingsScroll', true]])

  focused.length = 0
  rect.page.changeRectTwoPage({ checked: true })
  rect.advance(60)
  assert.deepEqual(focused, [['settingsScroll', true], ['settingsScroll', true]])

  focused.length = 0
  rect.page.openThemeEditor()
  rect.advance(60)
  assert.deepEqual(focused, [['themeEditorScroll', true], ['themeEditorScroll', true]])

  focused.length = 0
  rect.page.closeThemeEditor()
  rect.advance(60)
  assert.deepEqual(focused, [['settingsScroll', true], ['settingsScroll', true]])

  focused.length = 0
  rect.page.closeSettings()
  rect.advance(60)
  assert.deepEqual(focused, [['watchSwiper', true], ['watchSwiper', true]])

  focused.length = 0
  rect.page.confirmTitle = '确认解锁？'
  rect.page.clearConfirmation()
  rect.advance(60)
  assert.deepEqual(focused, [['watchSwiper', true], ['watchSwiper', true]])
})

test('watch controls keep distinct background and orb states across night and day themes', () => {
  const storage = new Map()
  const circle = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  circle.hello()
  circle.reply({
    mapped: ['lock', 'climate', 'trunk'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' }
  })
  circle.page.themeArt = '/common/themes/alpine-circle-night.jpg'
  circle.page.themeNight = true
  circle.page.updateRows()
  assert.equal(circle.page.displayRows[0].first.watchCellStateStyle, ' watch-cell-active')
  assert.equal(circle.page.displayRows[0].second.watchCellStateStyle, ' watch-cell-ready')
  assert.equal(circle.page.displayRows[0].third.watchCellStateStyle, ' watch-cell-paused')
  assert.equal(circle.page.displayRows[0].first.watchOrbDayStyle, '')

  circle.page.themeArt = '/common/themes/alpine-circle-day.jpg'
  circle.page.themeNight = false
  circle.page.updateRows()
  assert.equal(circle.page.displayRows[0].first.watchCellStateStyle, ' watch-cell-active-day')
  assert.equal(circle.page.displayRows[0].second.watchCellStateStyle, ' watch-cell-ready-day')
  assert.equal(circle.page.displayRows[0].third.watchCellStateStyle, ' watch-cell-paused-day')
  assert.equal(circle.page.displayRows[0].first.watchOrbDayStyle, ' watch-orb-active-day')
  assert.equal(circle.page.displayRows[0].second.watchOrbDayStyle, ' watch-orb-ready-day')

  circle.page.syncStatus()
  circle.reply({
    theme: { themeId: 'alpine', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 },
    mapped: ['lock', 'climate', 'trunk'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'close' }
  })
  assert.equal(circle.page.displayRows[0].first.watchCellStateStyle, ' watch-cell-ready-day')
  assert.equal(circle.page.displayRows[0].second.watchCellStateStyle, ' watch-cell-active-day')
})

test('first status requests icons in the theme received during hello', () => {
  const day = { themeId: 'sky', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  const link = start()
  link.hello({ features: ['control_icons'], theme: day })
  assert.equal(link.sent.at(-1).data.themeDay, true)
  link.reply()
  assert.equal(link.page.displayRows[0].first.icon, '/common/day-icons/climate.png')
  assert.equal(link.page.displayRows[0].first.labelToneStyle, ' theme-ink-day')
})

test('cold startup only shows cached or returned control icons for the active palette', () => {
  const day = { themeId: 'sky', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  const nightIcon = 'internal://files/cicon_nighthash.png'
  const dayIcon = 'internal://files/cicon_dayhash.png'
  const fixture = hapticsFixture(new Map([
    ['vehicle-snapshot', JSON.stringify({ updatedAt: 1700000000000, mapped: ['climate'] })],
    ['control-icon-cache', JSON.stringify({ brand: 'GALAXY', themeDay: false, actions: { climate: 'nighthash' },
      files: { nighthash: nightIcon, dayhash: dayIcon } })]
  ]))
  const link = start(fixture)
  assert.equal(link.page.displayRows[0].first.icon, nightIcon)
  link.hello({ features: ['control_icons'] })
  assert.equal(link.sent.at(-1).data.themeDay, false)
  link.reply({ theme: day, actionIcons: { climate: ['nighthash', 1] } })
  assert.equal(link.page.displayRows[0].first.icon, '/common/day-icons/climate.png')
  assert.equal(link.page.displayRows[0].first.labelToneStyle, ' theme-ink-day')
  link.advance(12000)
  assert.equal(link.sent.at(-1).data.themeDay, true)
  link.reply({ actionIcons: { climate: ['dayhash', 1] } })
  assert.equal(link.page.displayRows[0].first.icon, dayIcon)
  assert.equal(JSON.parse(fixture.values.get('control-icon-cache')).themeDay, true)
})

test('control icon sync pulls widget icons by hash, caches them, and falls back cleanly on error', () => {
  const files = new Map()
  const storage = new Map()
  const pngBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 1, 2, 3, 4])
  const b64 = pngBytes.toString('base64')
  const part0 = b64.slice(0, 6)
  const part1 = b64.slice(6)
  const native = {
    '@app-module/system.device': {
      getInfo({ success }) { success({ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }) }
    },
    '@app-module/system.storage': {
      get({ key, success }) { success(storage.get(key) || '') },
      set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
    },
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() },
      delete({ uri }) { files.delete(uri) }
    }
  }
  const link = start({ native })
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'car_image', 'control_icons'] })
  assert.equal(link.sent.at(-1).data.type, 'status')
  assert.equal(link.sent.at(-1).data.themeDay, false)

  link.reply({
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    controlDirections: { lock: 'unlock' },
    actionIcons: { trunk: ['trunkhash123', 2] }
  })
  assert.equal(link.sent.at(-1).data.type, 'control_icon')
  assert.equal(link.sent.at(-1).data.hash, 'trunkhash123')
  assert.equal(link.sent.at(-1).data.index, 0)

  link.receive({ v: 1, id: link.sent.at(-1).data.id, type: 'control_icon_reply', hash: 'trunkhash123', index: 0, total: 2, data: part0 })
  assert.equal(link.sent.at(-1).data.type, 'control_icon')
  assert.equal(link.sent.at(-1).data.index, 1)

  link.receive({ v: 1, id: link.sent.at(-1).data.id, type: 'control_icon_reply', hash: 'trunkhash123', index: 1, total: 2, data: part1 })
  assert.equal(files.get('internal://files/cicon_trunkhash123.png').equals(pngBytes), true)
  assert.equal(link.page.displayRows[0].second.icon, 'internal://files/cicon_trunkhash123.png')

  link.page.select('trunk')
  link.reply({ status: 'confirm', action: 'trunk', token: 't'.repeat(36), message: '打开后备箱' })
  assert.equal(link.page.themeConfirmIcon, 'internal://files/cicon_trunkhash123.png')
  link.page.cancel()

  const reopened = start({ native })
  reopened.hello({ features: ['confirm', 'cancel', 'refresh', 'car_image', 'control_icons'] })
  reopened.reply({
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    controlDirections: { lock: 'unlock' },
    actionIcons: { trunk: ['trunkhash123', 2] }
  })
  assert.equal(reopened.page.displayRows[0].second.icon, 'internal://files/cicon_trunkhash123.png')
  assert.equal(reopened.types().includes('control_icon'), false)

  reopened.page.onControlIconError('trunk')
  assert.equal(reopened.page.displayRows[0].second.icon, '/common/images/trunk.png')
})

test('startup waits for late interconnect onopen without false send failure toast', () => {
  let state = 2
  const sent = []
  const focused = []
  const connection = {
    send(message) {
      sent.push(message)
      if (state !== 1) message.fail()
    },
    getReadyState({ success }) {
      success({ status: state })
    }
  }
  const link = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
      },
      '@app-module/system.interconnect': {
        instance: () => connection
      }
    }
  })
  link.page.$element = id => ({
    focus(options) { focused.push([id, options && options.focus]) }
  })
  assert.equal(link.page.homeLayoutReady, true)
  link.advance(1000)
  assert.equal(sent.length, 0)
  assert.equal(link.page.toastText, '')
  assert.equal(link.page.handshakeComplete, false)

  state = 1
  connection.onopen()
  assert.equal(sent.length, 1)
  assert.equal(sent[0].data.type, 'hello')
  assert.equal(link.page.toastText, '')

  connection.onmessage({
    data: JSON.stringify({ v: 1, id: sent[0].data.id, type: 'hello-reply', phoneApp: '0.2.8', protocol: 1, features: ['confirm'] })
  })
  assert.equal(sent.length, 2)
  assert.equal(sent[1].data.type, 'status')
  assert.equal(link.page.toastText, '')
})

test('unready openTimer fallback hello failure does not mark handshake complete or falsely toast', () => {
  let state = 0
  const sent = []
  const connection = {
    send(message) {
      sent.push(message)
      if (state !== 1) message.fail()
    },
    getReadyState() {}
  }
  const link = start({
    native: {
      '@app-module/system.interconnect': { instance: () => connection }
    }
  })
  link.advance(600)
  assert.equal(sent.length, 1)
  assert.equal(sent[0].data.type, 'hello')
  assert.equal(link.page.handshakeComplete, false)
  assert.equal(link.page.toastText, '')

  state = 1
  connection.onopen()
  assert.equal(sent.at(-1).data.type, 'hello')
  connection.onmessage({
    data: JSON.stringify({ v: 1, id: sent.at(-1).data.id, type: 'hello-reply', phoneApp: '0.2.8', protocol: 1, features: ['confirm'] })
  })
  assert.equal(sent.at(-1).data.type, 'status')
  assert.equal(link.page.toastText, '')
})

test('circular screen supports trio 3-button row, 2x2 quad, and optional single-screen mode defaulting to 2-page', () => {
  const storage = new Map()
  const native = {
    '@app-module/system.device': {
      getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
    },
    '@app-module/system.storage': {
      get({ key, success }) { success(storage.get(key) || '') },
      set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
    }
  }
  const circle = start({ native })
  assert.equal(circle.page.layoutProfile, 'circle')
  assert.equal(circle.page.canChangeDisplay, true)
  assert.equal(circle.page.circleTwoPage, true)
  assert.equal(circle.page.twoPageChecked, true)
  assert.equal(circle.page.useTwoPageShell, true)
  assert.equal(circle.page.canSyncBandDisplay(), true)

  circle.hello({ features: ['confirm', 'cancel', 'refresh', 'band_display'], bandDisplay: { twoPage: false, revision: 3 } })
  circle.reply({
    brand: 'LYNKCO',
    mapped: ['lynk_window', 'lynk_unlock', 'lynk_kjck'],
    available: ['lynk_window', 'lynk_unlock', 'lynk_kjck'],
    controlDirections: {},
    controlLabels: { lynk_window: '车窗', lynk_unlock: '车锁', lynk_kjck: '后备箱' },
    vehicle: { updatedAt: 1700000000000, updatedLabel: '11/26 20:01' }
  })
  assert.equal(circle.page.circleTwoPage, false)
  assert.equal(circle.page.useTwoPageShell, false)
  assert.equal(circle.page.displayRevision, 3)
  assert.equal(circle.page.displayRows.length, 1)
  assert.equal(circle.page.displayRows[0].first.label, '车窗')
  assert.equal(circle.page.displayRows[0].second.label, '车锁')
  assert.equal(circle.page.displayRows[0].third.label, '后备箱')
  assert.equal(circle.page.displayRows[0].first.watchOrbSizeStyle, 'watch-orb-trio')
  assert.deepEqual(JSON.parse(storage.get('circle-two-page')), { twoPage: false, revision: 3, pending: false })

  circle.page.openSettings()
  circle.page.changeTwoPage({ checked: true })
  assert.equal(circle.page.circleTwoPage, true)
  assert.equal(circle.page.twoPageChecked, true)
  assert.equal(circle.page.useTwoPageShell, true)
  assert.equal(circle.page.displayPending, true)
  assert.deepEqual(JSON.parse(storage.get('circle-two-page')), { twoPage: true, revision: 3, pending: true })
  circle.page.changeTwoPage({ checked: false })
  assert.equal(circle.page.circleTwoPage, false)
  assert.equal(circle.page.useTwoPageShell, false)
  circle.page.closeSettings()

  const reopened = start({ native })
  assert.equal(reopened.page.circleTwoPage, false)
  assert.equal(reopened.page.useTwoPageShell, false)
  assert.equal(reopened.page.displayRevision, 3)

  reopened.hello({ features: ['confirm', 'cancel', 'refresh'] })
  reopened.reply({
    brand: 'GALAXY',
    mapped: ['lock', 'climate', 'window_vent', 'trunk'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 641, electricKm: 124, fuelKm: 517, updatedAt: 1700000000000, updatedLabel: '10:00' }
  })
  assert.equal(reopened.page.displayRows.length, 2)
  assert.equal(reopened.page.displayRows[0].third.id, '')

  reopened.page.openSettings()
  assert.equal(reopened.page.settingsOpen, true)
  reopened.page.onOverlaySwipe({ direction: 'right' })
  assert.equal(reopened.page.settingsOpen, false)
})

const { createHash } = require('node:crypto')
const onlineFixtureFile = process.env.ONLINE_THEME_WIRE_FILE

const THEME_SELECTION = '00000000-0000-0000-0000-000000000001'
const THEME_RETRY = '00000000-0000-0000-0000-000000000002'
const SYNC_FEATURES = ['refresh', 'theme_asset', 'theme_sync_status']
const PREVIOUS_THEME = { themeId: 'ridge', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
const ONLINE_OFFER = { ...PREVIOUS_THEME, themeId: 'classic', followToken: THEME_SELECTION,
  online: { id: 'resume-fixture', version: 1, title: 'Resume fixture' } }
const SAMPLE_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a9G0AAAAASUVORK5CYII=', 'base64')

function themeSyncLink() {
  const files = {}
  const link = start({ native: {
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { files[uri] = Buffer.from(buffer); success() }
    }
  } })
  link.hello({ features: SYNC_FEATURES, theme: PREVIOUS_THEME })
  link.reply({ theme: ONLINE_OFFER })
  return { ...link, files }
}

function sendThemeFrame(link, image, overrides = {}) {
  const request = link.page.pending
  assert.equal(request.type, 'theme_asset')
  const base64 = image.toString('base64')
  const begin = request.index * 1400
  link.receive({ id: request.id, v: 1, type: 'theme_asset_reply', index: request.index,
    total: Math.ceil(base64.length / 1400), bytes: image.length, data: base64.slice(begin, begin + 1400),
    sha256: createHash('sha256').update(image).digest('hex'), ...overrides })
}

test('online theme resumes the same chunk after reconnection and acknowledges only the complete pair', () => {
  const link = themeSyncLink()
  const padded = Buffer.concat([SAMPLE_PNG, Buffer.alloc(1400)])
  sendThemeFrame(link, padded)
  assert.equal(link.page.pending.index, 1)
  const oldRequest = link.page.pending.id
  link.connection.onclose()
  link.advance(0)
  assert.equal(link.page.pending.type, 'hello')
  link.receive({ v: 1, id: link.page.pending.id, type: 'hello-reply', protocol: 1, phoneApp: '0.5.2',
    features: SYNC_FEATURES, theme: ONLINE_OFFER })
  assert.deepEqual(Array.from(link.page.pending.themeSync), [THEME_SELECTION, 'syncing'])
  link.reply({ theme: ONLINE_OFFER })
  assert.equal(link.page.pending.index, 1)
  assert.notEqual(link.page.pending.id, oldRequest)
  sendThemeFrame(link, padded)
  assert.equal(link.page.phoneTheme.themeId, 'ridge')
  assert.equal(link.page.pending.role, 'vela-night')
  sendThemeFrame(link, SAMPLE_PNG)
  assert.deepEqual(Array.from(link.page.pending.themeSync), [THEME_SELECTION, 'applied'])
  assert.equal(Object.keys(link.files).length, 2)
})

test('invalid theme stays failed without replacing the old theme and retries only the unfinished image', () => {
  const link = themeSyncLink()
  sendThemeFrame(link, SAMPLE_PNG)
  assert.equal(link.page.pending.role, 'vela-night')
  sendThemeFrame(link, SAMPLE_PNG, { sha256: '0'.repeat(64) })
  assert.equal(link.page.phoneTheme.themeId, 'ridge')
  assert.deepEqual(Array.from(link.page.pending.themeSync), [THEME_SELECTION, 'failed'])
  link.reply({ theme: ONLINE_OFFER })
  assert.equal(link.page.pending, null)
  link.page.syncStatus()
  link.reply({ theme: { ...ONLINE_OFFER, syncToken: THEME_RETRY } })
  assert.equal(link.page.pending.role, 'vela-night')
  assert.equal(link.page.pending.index, 0)
  sendThemeFrame(link, SAMPLE_PNG)
  assert.deepEqual(Array.from(link.page.pending.themeSync), [THEME_RETRY, 'applied'])
  link.reply({ theme: { ...ONLINE_OFFER, syncToken: THEME_RETRY } })
  link.page.onThemeImageError()
  assert.equal(link.page.phoneTheme.themeId, 'ridge')
  assert.deepEqual(Array.from(link.page.pending.themeSync), [THEME_RETRY, 'failed'])
})

test('theme download timeouts retry two times at the same chunk and leave other status requests available', () => {
  const link = themeSyncLink()
  for (let attempt = 0; attempt < 3; attempt++) {
    assert.equal(link.page.pending.type, 'theme_asset')
    assert.equal(link.page.pending.index, 0)
    link.advance(8000)
    assert.deepEqual(Array.from(link.page.pending.themeSync),
      [THEME_SELECTION, attempt < 2 ? 'syncing' : 'failed'])
    link.reply({ theme: ONLINE_OFFER })
  }
  assert.equal(link.page.pending, null)
  assert.equal(link.page.phoneTheme.themeId, 'ridge')
})

test('a fresh Vela page resumes at night after saving the verified day image', () => {
  const values = {}
  const native = {
    '@app-module/system.storage': {
      get({ key, success }) { success(values[key]) },
      set({ key, value }) { values[key] = value }
    },
    '@app-module/system.file': {
      writeArrayBuffer({ success }) { success() }
    }
  }
  const first = start({ native })
  first.hello({ features: SYNC_FEATURES, theme: PREVIOUS_THEME })
  first.reply({ theme: ONLINE_OFFER })
  sendThemeFrame(first, SAMPLE_PNG)
  assert.equal(first.page.pending.role, 'vela-night')
  const reopened = start({ native })
  reopened.hello({ features: SYNC_FEATURES, theme: ONLINE_OFFER })
  reopened.reply({ theme: ONLINE_OFFER })
  assert.equal(reopened.page.phoneTheme.themeId, 'ridge')
  assert.equal(reopened.page.pending.role, 'vela-night')
})

test('Band 10 Pro uses both downloaded theme images and keeps them after reopening', () => {
  const values = { 'rect-two-page': 'off' }
  const files = {}
  const native = {
    '@app-module/system.device': {
      getInfo({ success }) { success({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }) }
    },
    '@app-module/system.storage': {
      get({ key, success }) { success(values[key]) },
      set({ key, value, success }) { values[key] = value; success?.() }
    },
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { files[uri] = Buffer.from(buffer); success() }
    }
  }
  const link = start({ native, now: new Date(2026, 11, 1, 12).getTime() })
  assert.equal(link.page.layoutProfile, 'rect')
  assert.equal(link.page.showFlatSingle, true)
  assert.equal(link.page.flatSingleTall, true)
  const preset = { themeId: 'ridge', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  link.hello({ features: ['refresh', 'theme_asset'], theme: preset })
  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a9G0AAAAASUVORK5CYII=', 'base64')
  const offlineFixture = {
    theme: { ...preset, themeId: 'classic', online: { id: 'preview-asset', version: 1, title: 'Preview asset' } },
    assets: Object.fromEntries(['vela-day', 'vela-night'].map(role => [role, [{
      v: 1, type: 'theme_asset_reply', index: 0, total: 1, bytes: png.length,
      sha256: createHash('sha256').update(png).digest('hex'), data: png.toString('base64')
    }]]))
  }
  const fixture = onlineFixtureFile ? JSON.parse(readFileSync(onlineFixtureFile, 'utf8')) : offlineFixture
  link.reply({ theme: fixture.theme })
  assert.match(link.page.themeArt, /ridge-day\.jpg$/)
  assert.equal(link.page.onlineThemeVisible, false)

  let frameCount = 0
  for (let step = 0; step < 300; step++) {
    const request = link.page.pending
    if (!request) {
      if (Object.keys(files).length === 2) break
      link.advance(5000)
      continue
    }
    if (request.type === 'status') {
      link.reply({ theme: fixture.theme })
      continue
    }
    assert.equal(request.type, 'theme_asset')
    assert.equal(request.themeId, fixture.theme.online.id)
    assert(++frameCount < 110, 'theme transfer did not complete')
    link.receive({ ...fixture.assets[request.role][request.index], id: request.id })
    if (request.role === 'vela-day') assert.match(link.page.themeArt, /ridge-day\.jpg$/)
  }
  const base = 'internal://files/theme_' + fixture.theme.online.id + '_v' + fixture.theme.online.version
  const active = fixture.theme.mode === 'fixed' ? fixture.theme.variant : 'day'
  assert.equal(link.page.themeArt, base + '_' + active + '.png')
  assert.equal(link.page.onlineThemeVisible, true)
  for (const phase of ['day', 'night']) {
    assert.equal(createHash('sha256').update(files[base + '_' + phase + '.png']).digest('hex'),
      fixture.assets['vela-' + phase][0].sha256)
  }
  const reopened = start({ native })
  assert.ok(reopened.page.themeArt.startsWith(base))
  reopened.page.receiveTheme({ ...fixture.theme, mode: 'fixed', variant: 'night' })
  assert.equal(reopened.page.themeArt, base + '_night.png')
  assert.equal(reopened.page.onlineThemeVisible, true)
  assert.equal(reopened.types().filter(type => type === 'theme_asset').length, 0)
  reopened.page.onThemeImageError()
  assert.equal(reopened.page.onlineThemeVisible, false)
})

test('online theme accepts the next batch without waiting for the normal status timer', () => {
  const link = start()
  link.hello({ features: ['refresh', 'theme_asset'] })
  const theme = {
    themeId: 'classic', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080,
    online: { id: 'preview-asset', version: 1, title: 'Preview asset' }
  }
  link.reply({ theme })
  for (let index = 0; index < 12; index++) {
    const request = link.page.pending
    assert.equal(request.type, 'theme_asset')
    assert.equal(request.index, index)
    link.receive({
      id: request.id, v: 1, type: 'theme_asset_reply', index, bytes: 13000, total: 13,
      sha256: '0'.repeat(64), data: 'A'.repeat(1400)
    })
  }
  assert.equal(link.page.pending.type, 'status')
  link.reply({ theme })
  assert.equal(link.page.pending.type, 'theme_asset')
  assert.equal(link.page.pending.index, 12)
})

test('auto-exit returns to watchface after 10 seconds hidden and can be toggled in Settings', () => {
  const storage = new Map()
  const native = {
    '@app-module/system.storage': {
      get({ key, success }) { success(storage.has(key) ? storage.get(key) : '') },
      set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
    }
  }
  let exits = 0
  const link = start({ native, now: 1700000000000 })
  link.page.$app = { exit() { exits += 1 } }
  assert.equal(link.page.autoExitEnabled, true)

  // Resuming within 10s cancels the exit timer and stays in the app.
  link.page.onHide()
  link.advance(5000)
  link.page.onShow()
  assert.equal(exits, 0)
  assert.equal(link.page.visible, true)
  link.advance(10000)
  assert.equal(exits, 0)

  // Staying hidden for 10s exits automatically.
  link.page.onHide()
  link.advance(10000)
  assert.equal(exits, 1)

  // Even if background timers are suspended during sleep, onShow exits once >= 10s have elapsed.
  link.page.onShow()
  link.page.onHide()
  link.page.hiddenAt -= 10000
  link.page.onShow()
  assert.equal(exits, 2)
  assert.equal(link.page.visible, false)

  // Disabling the toggle persists across reopen and stops auto-exit.
  link.page.onShow()
  link.page.openSettings()
  link.page.changeAutoExit({ checked: false })
  assert.equal(link.page.autoExitEnabled, false)
  assert.equal(storage.get('auto-exit'), 'off')
  link.page.closeSettings()
  link.page.onHide()
  link.advance(15000)
  assert.equal(exits, 2)

  const reopened = start({ native, now: 1700000100000 })
  reopened.page.$app = { exit() { exits += 1 } }
  assert.equal(reopened.page.autoExitEnabled, false)
  reopened.page.onHide()
  reopened.advance(15000)
  assert.equal(exits, 2)
})

test('full app syncs duration without overriding its local auto-exit switch', () => {
  const stored = new Map([['auto-exit', 'off']])
  let loadAutoExit
  const native = {
    '@app-module/system.storage': {
      get({ key, success }) {
        if (key === 'auto-exit') loadAutoExit = () => success(stored.get(key))
        else success(stored.get(key) || '')
      },
      set({ key, value, complete }) { stored.set(key, value); if (complete) complete() }
    }
  }
  const link = start({ native })
  link.hello({ autoExitSeconds: 30 })
  loadAutoExit()
  assert.equal(link.page.autoExitSeconds, 30)
  assert.equal(link.page.autoExitEnabled, false)
  assert.equal(stored.get('auto-exit'), 'off')
  link.page.changeAutoExit({ checked: true })
  assert.equal(stored.get('auto-exit'), '30')
  link.reply({ autoExitSeconds: 0 })
  assert.equal(link.page.autoExitEnabled, true)
  assert.equal(link.page.autoExitSeconds, 30)
})

test('external brand receives read-only vehicle status', () => {
  const link = start()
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
  const link = start()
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
    const link = start()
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
  const link = start()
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

test('Redmi square home isolates fallback errors and restores the synced photo without changing theme', () => {
  const values = new Map([['circle-two-page', 'off']])
  function open() {
    const fixture = hapticsFixture(values)
    fixture.native['@app-module/system.device'] = {
      getInfo({ success }) { success({ screenWidth: 400, screenHeight: 400, screenShape: 'rect' }) }
    }
    fixture.native['@app-module/system.file'] = { writeArrayBuffer({ success }) { success() } }
    return start(fixture)
  }
  function cars(link) {
    return shellElements(link, 'flatSingleShell').filter(node => node.classes.includes('square-car'))
  }
  const link = open()
  link.hello({ features: ['confirm', 'car_image'] })
  link.reply({ vehicle: { totalKm: 310, updatedAt: Date.now() }, carImageHash: 'redmi888', carImageChunks: 1 })
  assert.equal(cars(link).length, 0)
  assert.ok(walk([link.render()]).find(node => node.id === 'flatSingleShell').classes.includes('square-shell-no-car'))
  assert.ok(shellElements(link, 'flatSingleShell').some(node => node.classes.includes('square-summary-no-car')))
  link.receive({ v: 1, id: link.sent.at(-1).data.id, type: 'car_image_reply',
    hash: 'redmi888', index: 0, total: 1, data: 'YWJj' })
  assert.equal(cars(link).length, 1)
  assert.equal(cars(link)[0].src, 'internal://files/car_redmi888.png')
  assert.ok(cars(link)[0].events?.error)
  assert.equal(walk([link.render()]).find(node => node.id === 'flatSingleShell').classes.includes('square-shell-no-car'), false)
  assert.equal(shellElements(link, 'flatSingleShell').some(node => node.classes.includes('square-summary-no-car')), false)
  link.page.onDestroy()
  const reopened = open()
  assert.equal(cars(reopened).length, 1)
  assert.equal(cars(reopened)[0].src, 'internal://files/car_redmi888.png')
})

test('Lynk three-slot engine, climate, and lock layout maps built-in icons without unverified fallback', () => {
  const link = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
      }
    }
  })
  link.hello({ brand: 'LYNKCO' })
  link.reply({
    brand: 'LYNKCO',
    mapped: ['lynk_unlock', 'lynk_window', 'lynk_kjck'],
    available: ['lynk_unlock', 'lynk_window', 'lynk_kjck'],
    controlLabels: { lynk_unlock: '发动机', lynk_window: '空调', lynk_kjck: '解锁' }
  })
  const row = link.page.displayRows[0]
  assert.equal(row.first.displayLabel, '发动机')
  assert.equal(row.first.icon, '/common/images/lynk-engine.png')
  assert.equal(row.second.displayLabel, '空调')
  assert.equal(row.second.icon, '/common/images/climate.png')
  assert.equal(row.third.displayLabel, '解锁')
  assert.equal(row.third.icon, '/common/images/lock.png')

  link.page.syncStatus()
  link.reply({
    brand: 'LYNKCO',
    mapped: ['lynk_unlock', 'lynk_window', 'lynk_kjck', 'lynk_ccqk'],
    available: ['lynk_unlock', 'lynk_window', 'lynk_kjck', 'lynk_ccqk'],
    controlLabels: { lynk_unlock: '遮阳帘', lynk_window: '净化', lynk_kjck: '除霜', lynk_ccqk: '哨兵' }
  })
  assert.equal(link.page.displayRows[0].first.icon, '/common/images/lynk-sunroof.png')
  assert.equal(link.page.displayRows[0].second.icon, '/common/images/purify.png')
  assert.equal(link.page.displayRows[1].first.icon, '/common/images/defrost.png')
  assert.equal(link.page.displayRows[1].second.icon, '/common/images/sentry.png')
})

test('Chery external pack renders directional engine and sunroof switches with built-in fallback icons', () => {
  const link = start()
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
  const tiles = Array.from(link.page.displayRows).flatMap(r => [r.first, r.second, r.third]).filter(t => t && t.id)
  assert.deepEqual(JSON.parse(JSON.stringify(tiles.map(t => [t.id, t.label, t.isAvailable, t.isActive, t.icon]))), [
    ['engine', '开发动机', true, false, '/common/images/lynk-engine.png'],
    ['lock', '解锁', true, false, '/common/images/lock.png'],
    ['climate', '关空调', true, true, '/common/images/climate.png'],
    ['sunroof', '关天窗', true, true, '/common/images/lynk-sunroof.png']
  ])
})

test('Jiyue uses three plus two controls on round and square screens without changing other brands', () => {
  const mapped = ['lock', 'trunk', 'find', 'charge_port', 'window_vent']
  for (const [screenShape, screenHeight] of [['rect', 400], ['rect', 480], ['rect', 396], ['circle', 400]]) {
    for (const brand of ['JIYUE', 'CHERY']) {
      const fixture = hapticsFixture(new Map([['circle-two-page', 'off'], ['rect-two-page', 'off']]))
      fixture.native['@app-module/system.device'] = {
        getInfo({ success }) { success({ screenWidth: screenHeight === 400 ? 400 : 336, screenHeight, screenShape }) }
      }
      const link = start(fixture)
      link.hello({ brand })
      link.reply({ brand, brandControls: true, mapped, available: mapped, vehicle: { electricKm: 88 } })
      if (screenShape === 'rect') {
        const tiles = shellElements(link, 'flatSingleShell').filter(node => node.classes.includes('square-tile'))
        assert.equal(tiles.length, brand === 'JIYUE' ? 5 : 4)
        assert.equal(tiles.filter(t => t.classes.includes('square-tile-compact')).length, brand === 'JIYUE' ? 3 : 0)
        assert.ok(tiles.every(t => !t.classes.includes('square-tile-trio') && !t.classes.includes('flat-trio-tall')))
      }
      const rows = Array.from(link.page.singleControlRows, row => Array.from(row.tiles, tile => tile.id))
      assert.deepEqual(rows, brand === 'JIYUE'
        ? [mapped.slice(0, 3), mapped.slice(3)] : [mapped.slice(0, 2), mapped.slice(2, 4)])
    }
  }
})

test('Jiyue five controls fit the short rectangular two-page screen with settings', () => {
  const fixture = hapticsFixture(new Map([['rect-two-page', 'on']]))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 336, screenHeight: 396, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  const mapped = ['lock', 'trunk', 'find', 'charge_port', 'window_vent']
  link.hello({ brand: 'JIYUE' })
  link.reply({ brand: 'JIYUE', brandControls: true, mapped, available: mapped, vehicle: { electricKm: 88 } })
  assert.equal(link.page.useTwoPageShell, true)
  const nodes = walk([link.render()])
  assert.ok(nodes.some(n => n.classes.includes('watch-settings-pill-short')))
  const cells = nodes.filter(n => n.classes.includes('watch-cell-five'))
  assert.equal(cells.length, 5)
  const ux = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const height = Number(ux.match(/[.]watch-cell-five\s*\{\s*height:\s*(\d+)px/)[1])
  assert.ok(28 + 32 + cells.length * (8 + height) + 44 <= 396)
})

test('REDMI Watch 5 / 6 (432x514) four-control shortRect shells avoid CSS cascade override and vertical clipping', () => {
  const fixture = hapticsFixture(new Map([['rect-two-page', 'on']]))
  fixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 432, screenHeight: 514, screenShape: 'rect' }) }
  }
  const link = start(fixture)
  const mapped = ['lock', 'climate', 'trunk', 'sentry']
  link.hello({ brand: 'ZEEKR' })
  link.reply({ brand: 'ZEEKR', brandControls: true, mapped, available: mapped, vehicle: { electricKm: 452, motion: '已驻车' } })
  assert.equal(link.page.useTwoPageShell, true)
  assert.equal(link.page.shortRect, true)
  assert.match(link.page.watchControlsUi.controlsPage, /watch-controls-page-short/)
  const nodes = walk([link.render()])
  const cells = nodes.filter(n => n.classes.includes('watch-cell-rect-short'))
  assert.equal(cells.length, 4)

  for (const uxRel of ['../src/pages/garage/index.ux', '../src/pages/garage/lite.ux']) {
    const ux = readFileSync(path.join(__dirname, uxRel), 'utf8')
    const rectPos = ux.indexOf('.watch-cell-rect {')
    const shortPos = ux.indexOf('.watch-cell-rect-short {')
    const fivePos = ux.indexOf('.watch-cell-five {')
    assert.ok(rectPos > 0 && shortPos > rectPos && fivePos > shortPos,
      `${uxRel} must keep .watch-cell-rect < .watch-cell-rect-short < .watch-cell-five cascade order`)
  }

  const indexUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const shortCellH = Number(indexUx.match(/[.]watch-cell-rect-short\s*\{\s*height:\s*(\d+)px/)[1])
  const shortSettingsBlock = indexUx.match(/[.]watch-settings-pill-short\s*\{([^}]+)\}/)[1]
  const shortSettingsH = Number(shortSettingsBlock.match(/height:\s*(\d+)px/)[1])
  const shortSettingsMt = Number(shortSettingsBlock.match(/margin-top:\s*(\d+)px/)[1])
  // Must fit REDMI Watch 5 / 6 (399.8 design px) compact shortRect vertical budget
  const controlsTotal = 12 + 32 + 4 * (8 + shortCellH) + shortSettingsMt + shortSettingsH + 16
  assert.ok(controlsTotal <= 387, `shortRect 4-control height ${controlsTotal} exceeds 387px budget`)

  const compiledStyles = new Map(link.page.style.map(e => [e && e[0] && e[0][0] && e[0][0][1], e[1]]))
  const rectIdx = link.page.style.findIndex(e => e && e[0] && e[0][0] && e[0][0][1] === 'watch-cell-rect')
  const shortIdx = link.page.style.findIndex(e => e && e[0] && e[0][0] && e[0][0][1] === 'watch-cell-rect-short')
  const fiveIdx = link.page.style.findIndex(e => e && e[0] && e[0][0] && e[0][0][1] === 'watch-cell-five')
  assert.ok(rectIdx >= 0 && shortIdx > rectIdx && fiveIdx > shortIdx,
    'compiled style table must keep watch-cell-rect < watch-cell-rect-short < watch-cell-five')
  assert.equal(compiledStyles.get('watch-cell-rect-short').height, '56px')
})

test('Full RPK capsule layout recognizes narrow strip screens and stacks vertical cards and confirmation buttons', () => {
  for (const info of [
    { screenWidth: 192, screenHeight: 490, screenShape: 'rect' },
    { screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' },
    { screenWidth: 172, screenHeight: 320, screenShape: 'rect' }
  ]) {
    const fixture = hapticsFixture(new Map([['rect-two-page', 'off']]))
    fixture.native['@app-module/system.device'] = { getInfo: ({ success }) => success(info) }
    const link = start(fixture)
    assert.equal(link.page.layoutProfile, 'capsule')
    link.hello()
    link.reply({
      mapped: ['lock', 'climate', 'window_vent', 'trunk'],
      available: ['lock', 'climate', 'window_vent', 'trunk'],
      controlDirections: { lock: 'unlock', climate: 'open', window_vent: 'open' },
      vehicle: { totalKm: 520 }
    })
    const home = shellElements(link, 'homeScroll')
    assert.equal(home.filter(node => node.classes.includes('tile-capsule')).length, 4)
  }
  const ux = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  const baseCss = readFileSync(path.join(__dirname, '../src/common/garage-base.css'), 'utf8')
  assert.match(baseCss, /\.watch-cell-capsule\s*\{[^}]*width:\s*292px;[^}]*height:\s*132px;[^}]*border-radius:\s*46px;[^}]*flex-direction:\s*row;/)
  assert.match(ux, /\.confirm-button-capsule,\s*\.cancel-button-capsule\s*\{[^}]*width:\s*100%;[^}]*height:\s*90px;[^}]*border-radius:\s*45px;/)
})

test('Full RPK long_press charges across round, square, two-page, and capsule shells and never bypasses phoneConfirmation', () => {
  for (const [info, twoPageKey, twoPageVal, shellId, tileClass] of [
    [{ screenWidth: 400, screenHeight: 400, screenShape: 'rect' }, 'circle-two-page', 'off', 'flatSingleShell', 'square-tile'],
    [{ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }, 'circle-two-page', 'off', 'circleSingleShell', 'round-tile'],
    [{ screenWidth: 336, screenHeight: 480, screenShape: 'rect' }, 'rect-two-page', 'on', 'watchSwiper', 'watch-cell'],
    [{ screenWidth: 192, screenHeight: 490, screenShape: 'rect' }, 'rect-two-page', 'off', 'homeScroll', 'tile-capsule']
  ]) {
    const fixture = hapticsFixture(new Map([[twoPageKey, twoPageVal], ['control-trigger', 'long_press']]))
    fixture.now = 1700000000000
    fixture.native['@app-module/system.device'] = { getInfo: ({ success }) => success(info) }
    const link = start(fixture)
    assert.equal(link.page.triggerMode, 'long_press')
    link.hello({ trigger: 'long_press' })
    link.reply({
      mapped: ['climate', 'trunk'],
      available: ['climate', 'trunk'],
      controlDirections: { climate: 'open' },
      vehicle: { totalKm: 500 }
    })
    const findFirstTile = () => shellElements(link, shellId).find(node => node.classes.includes(tileClass))

    // Short tap shows hint without prepare
    let tile = findFirstTile()
    tile.events.touchstart({ touches: [{ identifier: 1, clientX: 100, clientY: 160 }] })
    link.advance(140)
    tile.events.touchend({ changedTouches: [{ identifier: 1, clientX: 101, clientY: 161 }] })
    tile.events.click({})
    assert.equal(link.page.toastText, '请长按按钮执行车控')
    assert.equal(link.types().includes('prepare'), false)

    // Scroll move (> 12px) cancels hold immediately without toast or prepare
    link.advance(900)
    link.page.clearToast()
    tile = findFirstTile()
    tile.events.touchstart({ touches: [{ identifier: 5, clientX: 100, clientY: 160 }] })
    link.advance(140)
    assert.equal(link.page.holdingAction, 'climate')
    tile.events.touchmove({ touches: [{ identifier: 5, clientX: 100, clientY: 180 }] })
    assert.equal(link.page.holdingAction, '')
    assert.equal(link.page.holdProgress, 0)
    link.advance(700)
    tile.events.touchend({ changedTouches: [{ identifier: 5, clientX: 100, clientY: 180 }] })
    assert.equal(link.page.toastText, '')
    assert.equal(link.types().includes('prepare'), false)

    // Full 700ms hold auto-executes wearable confirmation
    link.advance(900)
    tile = findFirstTile()
    tile.events.touchstart({ touches: [{ identifier: 2, clientX: 100, clientY: 160 }] })
    link.advance(700)
    tile.events.touchend({ changedTouches: [{ identifier: 2, clientX: 100, clientY: 160 }] })
    assert.equal(link.types().at(-1), 'prepare')
    const token = 'f'.repeat(36)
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
    assert.equal(link.types().at(-1), 'execute')
    assert.equal(link.sent.at(-1).data.token, token)
    link.reply({ status: 'dispatched', message: '已发送命令' })
  }

  // Guard: phoneConfirmation must never auto-chain execute even on long_press
  const guardFixture = hapticsFixture(new Map([['control-trigger', 'long_press'], ['circle-two-page', 'off']]))
  guardFixture.now = 1700000000000
  guardFixture.native['@app-module/system.device'] = {
    getInfo: ({ success }) => success({ screenWidth: 400, screenHeight: 400, screenShape: 'rect' })
  }
  const guarded = start(guardFixture)
  guarded.hello({ trigger: 'long_press' })
  guarded.reply({
    mapped: ['climate'],
    available: ['climate'],
    controlDirections: { climate: 'open' },
    vehicle: { totalKm: 420 }
  })
  const tile = shellElements(guarded, 'flatSingleShell').find(node => node.classes.includes('square-tile'))
  tile.events.touchstart({ touches: [{ identifier: 9, clientX: 60, clientY: 60 }] })
  guarded.advance(700)
  tile.events.touchend({ changedTouches: [{ identifier: 9, clientX: 60, clientY: 60 }] })
  assert.equal(guarded.types().at(-1), 'prepare')
  guarded.reply({
    mapped: ['climate'],
    available: ['climate'],
    controlDirections: { climate: 'open' },
    phoneConfirmation: true,
    status: 'confirm',
    confirmationRequired: true,
    action: 'climate',
    token: '9'.repeat(36),
    message: '开启空调'
  })
  assert.equal(guarded.types().includes('execute'), false)
})

test('stateless tapActions and li_wheel on non-Li external brandpacks work with switchStateCheck enabled', () => {
  const link = start()
  link.hello({ brand: 'HAJIRUI', brandName: '哈基瑞（奇瑞）' })
  link.reply({
    brand: 'HAJIRUI',
    brandName: '哈基瑞（奇瑞）',
    brandControls: true,
    refreshBeforePrepare: false,
    mapped: ['lock', 'unlock', 'trunk', 'li_wheel'],
    available: ['lock', 'unlock', 'trunk', 'li_wheel'],
    tapActions: ['li_wheel'],
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 417, electricPercent: 85, motion: '已锁车 · 车窗已关', updatedAt: 1762164000000 }
  })
  assert.deepEqual(Array.from(link.page.mapped), ['lock', 'unlock', 'trunk', 'li_wheel'])
  assert.deepEqual(Array.from(link.page.available), ['lock', 'unlock', 'trunk', 'li_wheel'])
  assert.equal(link.page.canChargeAction('trunk'), true)
  assert.equal(link.page.canChargeAction('li_wheel'), true)
  link.page.select('li_wheel')
  const prepare = link.sent.at(-1).data
  assert.equal(prepare.type, 'prepare')
  assert.equal(prepare.brand, 'HAJIRUI')
  assert.equal(prepare.action, 'li_wheel')
  assert.equal(prepare.controlDirection, undefined)
})

test('Full RPK omits fake car images across capsule scroll and two-page shells and restores matching brand cache on brand switch', () => {
  const files = new Map()
  const storage = new Map([
    ['car-image-cache', JSON.stringify({ hash: 'lynk_cached_99', uri: 'internal://files/car_lynk_cached_99.png', brand: 'LYNKCO' })]
  ])
  const capsule = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      },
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
  assert.equal(capsule.page.hasRealCarImage, false)
  const scrollNodes = shellElements(capsule, 'homeScroll')
  assert.equal(scrollNodes.some(node => node.classes.includes('vehicle-image')), false)
  assert.ok(scrollNodes.some(node => node.classes.includes('range-no-car') && node.classes.includes('range-capsule-no-car')))

  // Switching to LYNKCO restores the cached LYNKCO real car image without fake fallback
  capsule.page.syncStatus()
  capsule.reply({
    brand: 'LYNKCO',
    mapped: ['lynk_unlock'],
    available: ['lynk_unlock'],
    controlLabels: { lynk_unlock: '车锁' },
    vehicle: { totalKm: 480, electricKm: 120, fuelKm: 360, updatedAt: 1766026990000 }
  })
  assert.equal(capsule.page.hasRealCarImage, true)
  const lynkNodes = shellElements(capsule, 'homeScroll')
  assert.equal(lynkNodes.find(node => node.classes.includes('vehicle-image')).src, 'internal://files/car_lynk_cached_99.png')
  assert.equal(lynkNodes.some(node => node.classes.includes('range-no-car')), false)

  // Two-page watchSwiper renders centered hero layout without watch-car when no car image exists
  const dual = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
      }
    }
  })
  dual.hello({ brand: 'BYD', brandName: '比亚迪', features: ['confirm', 'car_image'] })
  dual.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    mapped: ['lock'],
    available: ['lock'],
    vehicle: { totalKm: 410, electricPercent: 82, updatedAt: 1766026980000 }
  })
  const swiperNodes = shellElements(dual, 'watchSwiper')
  assert.equal(swiperNodes.some(node => node.classes.includes('watch-car')), false)
  assert.ok(swiperNodes.some(node => node.classes.includes('watch-hero-header-no-car')))
  assert.ok(swiperNodes.some(node => node.classes.includes('watch-hero-no-car')))
})

test('noCarImage status reply evicts stale cached decorative car image and switches to pure numeric dashboard', () => {
  const files = new Map([['internal://files/car_stale_lumo.png', Buffer.from([1, 2, 3])]])
  const storage = new Map([[
    'car-image-cache',
    JSON.stringify({ uri: 'internal://files/car_stale_lumo.png', hash: 'stale_lumo', brand: 'ONVO' })
  ]])
  const link = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 390, screenHeight: 450, screenShape: 'rect' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() },
        delete({ key, complete }) { storage.delete(key); if (complete) complete() }
      },
      '@app-module/system.file': {
        delete({ uri }) { files.delete(uri) }
      }
    }
  })
  link.hello({ brand: 'ONVO', brandName: '乐道', features: ['confirm', 'car_image'] })
  assert.equal(link.page.hasRealCarImage, true)
  link.reply({
    brand: 'ONVO',
    brandName: '乐道',
    brandControls: true,
    noCarImage: true,
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 505, electricPercent: 88, updatedAt: 1766026995000 }
  })
  assert.equal(link.page.hasRealCarImage, false)
  assert.equal(link.page.carImageSrc, '')
  assert.equal(storage.has('car-image-cache'), false)
  assert.equal(files.has('internal://files/car_stale_lumo.png'), false)
})

test('Redmi Watch 6 single-screen BYD PHEV keeps electric and fuel readings across dynamic car-image and cache races', () => {
  const indexUx = readFileSync(path.join(__dirname, '../src/pages/garage/index.ux'), 'utf8')
  assert.match(indexUx, /<div class="square-summary" if="\{\{ hasRealCarImage \}\}">/)
  assert.match(indexUx, /<div class="square-summary-no-car" if="\{\{ !hasRealCarImage \}\}">/)
  assert.equal(indexUx.includes("hasRealCarImage ? 'square-summary' : 'square-summary-no-car'"), false)
  assert.match(indexUx, /\.square-summary\s*\{[^}]*flex-direction:\s*row;/)
  assert.match(indexUx, /\.square-energy-reading\s*\{[^}]*width:\s*100%;[^}]*flex-direction:\s*row;/)

  const files = new Map()
  const storage = new Map()
  const redmi = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 432, screenHeight: 514, screenShape: 'rect' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) { success(storage.get(key) || '') },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() },
        delete({ key, complete }) { storage.delete(key); if (complete) complete() }
      },
      '@app-module/system.file': {
        writeArrayBuffer({ uri, buffer, success }) { files.set(uri, Buffer.from(buffer)); success() },
        delete({ uri }) { files.delete(uri) }
      }
    }
  })

  function assertBydPhevSummary(link, expectCar) {
    const flatNodes = shellElements(link, 'flatSingleShell')
    assert.equal(flatNodes.some(node => node.classes.includes('square-summary')), expectCar)
    assert.equal(flatNodes.some(node => node.classes.includes('square-summary-no-car')), !expectCar)
    assert.equal(flatNodes.some(node => node.classes.includes('square-car')), expectCar)
    assert.ok(flatNodes.some(node => node.text === '1128'))
    assert.ok(flatNodes.some(node => node.text === '90%'))
    assert.ok(flatNodes.some(node => node.text === '80%'))
    assert.ok(flatNodes.some(node => node.classes.includes('square-fill-electric')))
    assert.ok(flatNodes.some(node => node.classes.includes('square-fill-fuel')))
  }

  redmi.hello({ brand: 'BYD', brandName: '比亚迪', features: ['confirm', 'car_image', 'band_display'] })
  redmi.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    mapped: ['lock', 'climate', 'windows', 'horn'],
    available: ['lock', 'climate', 'windows', 'horn'],
    carImageHash: 'byd_phev_01',
    carImageChunks: 1,
    vehicle: { totalKm: 1128, electricPercent: 90, fuelPercent: 80, updatedAt: 1766027000000 }
  })
  assert.equal(redmi.page.showFlatSingle, true)
  assert.equal(redmi.page.hasRealCarImage, false)
  assertBydPhevSummary(redmi, false)

  // Flip false -> true when car_image_reply finishes saving
  assert.equal(redmi.sent.at(-1).data.type, 'car_image')
  redmi.receive({
    v: 1,
    id: redmi.sent.at(-1).data.id,
    type: 'car_image_reply',
    hash: 'byd_phev_01',
    index: 0,
    total: 1,
    data: 'YWJj'
  })
  assert.equal(redmi.page.hasRealCarImage, true)
  assert.deepEqual({ ...redmi.page.cachedCarImage }, {
    uri: 'internal://files/car_byd_phev_01.png',
    hash: 'byd_phev_01',
    brand: 'BYD'
  })
  assertBydPhevSummary(redmi, true)

  // Flip true -> false when phone evicts decorative car image via noCarImage: true
  redmi.page.syncStatus()
  redmi.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    noCarImage: true,
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 1128, electricPercent: 90, fuelPercent: 80, updatedAt: 1766027010000 }
  })
  assert.equal(redmi.page.hasRealCarImage, false)
  assertBydPhevSummary(redmi, false)

  // Cold-start race: slow car-image-cache resolving after status reply already set brand='BYD' and queued imageSync
  const raceStorage = new Map([
    ['vehicle-snapshot', JSON.stringify({
      brand: 'BYD', brandName: '比亚迪', updatedAt: 1766027010000,
      totalKm: 1128, electricPercent: 90, fuelPercent: 80, mapped: ['lock', 'climate']
    })],
    ['car-image-cache', JSON.stringify({
      hash: 'byd_cached_77', uri: 'internal://files/car_byd_cached_77.png', brand: 'BYD'
    })]
  ])
  let deliverSlowCarCache = null
  const raced = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 432, screenHeight: 514, screenShape: 'rect' }) }
      },
      '@app-module/system.storage': {
        get({ key, success }) {
          if (key === 'car-image-cache') {
            deliverSlowCarCache = () => success(raceStorage.get(key) || '')
            return
          }
          success(raceStorage.get(key) || '')
        },
        set({ key, value, complete }) { raceStorage.set(key, value); if (complete) complete() }
      }
    }
  })
  raced.advance(400)
  assert.equal(raced.page.brand, 'BYD')
  assert.equal(raced.page.hasRealCarImage, false)
  assertBydPhevSummary(raced, false)

  deliverSlowCarCache()
  assert.equal(raced.page.hasRealCarImage, true)
  assert.equal(raced.page.carImageSrc, 'internal://files/car_byd_cached_77.png')
  assertBydPhevSummary(raced, true)

  // applyBrand() when brand is already 'BYD' re-binds cachedCarImage if carImageHash was previously cleared
  raced.page.carImageHash = ''
  raced.page.carImageSrc = ''
  raced.page.applyBrand('BYD', '比亚迪')
  assert.equal(raced.page.carImageHash, 'byd_cached_77')
  assert.equal(raced.page.hasRealCarImage, true)
})

test('multi-brand car image cache retains up to four brands, cleans evicted files, and self-heals orphan quota failures', () => {
  const storage = new Map()
  const files = new Map([
    ['internal://files/car_leaked_orphan.png', Buffer.from('stale')]
  ])
  let failNextWrite = false
  const native = {
    '@app-module/system.storage': {
      get({ key, success }) { success(storage.get(key) || '') },
      set({ key, value, complete }) { storage.set(key, value); if (complete) complete() },
      delete({ key }) { storage.delete(key) }
    },
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success, fail }) {
        if (failNextWrite) {
          failNextWrite = false
          fail('quota_exceeded', 300)
          return
        }
        files.set(uri, Buffer.from(buffer))
        success()
      },
      list({ success }) {
        success({ fileList: [...files.keys()].map(uri => ({ uri, length: files.get(uri).length })) })
      },
      delete({ uri }) { files.delete(uri) }
    }
  }

  const link = start({ native })
  link.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'car_image'] })

  const syncBrandImage = (brand, brandName, hash) => {
    link.page.syncStatus()
    link.reply({ brand, brandName, carImageHash: hash, carImageChunks: 1, vehicle: { totalKm: 400, updatedAt: 1766027000000 } })
    const req = link.sent.at(-1).data
    assert.equal(req.type, 'car_image')
    assert.equal(req.hash, hash)
    link.receive({ v: 1, id: req.id, type: 'car_image_reply', hash, index: 0, total: 1, data: 'YWJj' })
    assert.equal(link.page.carImageSrc, 'internal://files/car_' + hash + '.png')
  }

  failNextWrite = true
  syncBrandImage('ZEEKR', '极氪', 'zeekr_01')
  assert.equal(files.has('internal://files/car_leaked_orphan.png'), false, 'Orphan car_*.png must be swept on quota recovery')
  assert.equal(files.has('internal://files/car_zeekr_01.png'), true)

  syncBrandImage('ONVO', '乐道', 'onvo_01')
  syncBrandImage('CHERY', '奇瑞汽车', 'chery_01')
  syncBrandImage('BYD', '比亚迪', 'byd_01')

  // Switching back to ZEEKR must hit the multi-brand cache immediately with zero car_image requests
  const beforeSwitchBack = link.sent.filter(item => item.data.type === 'car_image').length
  link.page.syncStatus()
  link.reply({ brand: 'ZEEKR', brandName: '极氪', carImageHash: 'zeekr_01', carImageChunks: 1, vehicle: { totalKm: 412, updatedAt: 1766027050000 } })
  assert.equal(link.sent.filter(item => item.data.type === 'car_image').length, beforeSwitchBack)
  assert.equal(link.page.carImageSrc, 'internal://files/car_zeekr_01.png')

  // Adding a 5th brand (ARCFOX) must evict least-recently-used ONVO and delete its PNG file
  syncBrandImage('ARCFOX', '极狐', 'arcfox_01')
  assert.equal(files.has('internal://files/car_onvo_01.png'), false, 'Evicted 5th brand PNG must be deleted from internal://files')
  assert.equal(files.has('internal://files/car_zeekr_01.png'), true)
  assert.equal(files.has('internal://files/car_chery_01.png'), true)
  assert.equal(files.has('internal://files/car_byd_01.png'), true)
  assert.equal(files.has('internal://files/car_arcfox_01.png'), true)
})

test('car image transfer waits for slow cold-start cache read and resumes unfinished chunks across timeout, screen-off, and cold exit', () => {
  const storage = new Map([
    ['car-image-cache', JSON.stringify({
      brand: 'ZEEKR', hash: 'zeekr_cached', uri: 'internal://files/car_zeekr_cached.png'
    })]
  ])
  const files = new Map([
    ['internal://files/car_zeekr_cached.png', Buffer.from('abc')]
  ])
  let deliverCache = null
  const slowCache = start({
    native: {
      '@app-module/system.storage': {
        get({ key, success }) {
          if (key === 'car-image-cache') {
            deliverCache = () => success(storage.get(key) || '')
            return
          }
          success(storage.get(key) || '')
        },
        set({ key, value, complete }) { storage.set(key, value); if (complete) complete() }
      }
    }
  })
  slowCache.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'car_image'] })
  slowCache.reply({ brand: 'ZEEKR', brandName: '极氪', carImageHash: 'zeekr_cached', carImageChunks: 87, vehicle: { totalKm: 510, updatedAt: 1766027000000 } })
  assert.equal(slowCache.sent.some(item => item.data.type === 'car_image'), false,
    'Must not request car_image index=0 while cold-start car-image-cache read is still pending')
  deliverCache()
  assert.equal(slowCache.sent.some(item => item.data.type === 'car_image'), false,
    'Must cancel queued imageSync once cold-start cache resolves with the same hash')
  assert.equal(slowCache.page.carImageSrc, 'internal://files/car_zeekr_cached.png')

  // Multi-chunk transfer interrupted by chunk timeout, screen-off, and cold restart must resume from last received chunk index
  const resumeStorage = new Map()
  const resumeFiles = new Map()
  const makeNative = () => ({
    '@app-module/system.storage': {
      get({ key, success }) { success(resumeStorage.get(key) || '') },
      set({ key, value, complete }) { resumeStorage.set(key, value); if (complete) complete() }
    },
    '@app-module/system.file': {
      writeArrayBuffer({ uri, buffer, success }) { resumeFiles.set(uri, Buffer.from(buffer)); success() },
      delete({ uri }) { resumeFiles.delete(uri) }
    }
  })

  const first = start({ native: makeNative() })
  first.hello({ brand: 'CHERY', brandName: '奇瑞汽车', features: ['confirm', 'car_image'] })
  first.reply({ brand: 'CHERY', brandName: '奇瑞汽车', carImageHash: 'chery_64', carImageChunks: 4, vehicle: { totalKm: 600, updatedAt: 1766027000000 } })
  let req = first.sent.at(-1).data
  assert.equal(req.type, 'car_image')
  assert.equal(req.index, 0)
  first.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'chery_64', index: 0, total: 4, data: 'YWJj' })

  // Chunk 1 times out -> next status poll must resume at index=1 (not index=0!)
  req = first.sent.at(-1).data
  assert.equal(req.index, 1)
  first.advance(8000)
  first.advance(12000)
  first.reply({ brand: 'CHERY', brandName: '奇瑞汽车', carImageHash: 'chery_64', carImageChunks: 4, vehicle: { totalKm: 600, updatedAt: 1766027000000 } })
  req = first.sent.at(-1).data
  assert.equal(req.type, 'car_image')
  assert.equal(req.index, 1, 'Timed-out mid-transfer chunk must resume from index=1 without restarting at index=0')
  first.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'chery_64', index: 1, total: 4, data: 'ZGVm' })

  // Screen turns off at chunk 2 (persisting partial chunks [0, 1]) and app cold-restarts after auto-exit
  assert.equal(first.sent.at(-1).data.index, 2)
  first.page.onHide()

  const second = start({ native: makeNative() })
  second.hello({ brand: 'CHERY', brandName: '奇瑞汽车', features: ['confirm', 'car_image'] })
  second.reply({ brand: 'CHERY', brandName: '奇瑞汽车', carImageHash: 'chery_64', carImageChunks: 4, vehicle: { totalKm: 600, updatedAt: 1766027000000 } })
  req = second.sent.at(-1).data
  assert.equal(req.type, 'car_image')
  assert.equal(req.index, 2, 'Cold start after auto-exit must resume from persisted chunk index=2')
  second.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'chery_64', index: 2, total: 4, data: 'Z2hp' })
  req = second.sent.at(-1).data
  assert.equal(req.index, 3)
  second.receive({ v: 1, id: req.id, type: 'car_image_reply', hash: 'chery_64', index: 3, total: 4, data: 'amts' })
  assert.equal(second.page.carImageSrc, 'internal://files/car_chery_64.png')
  assert.equal(resumeFiles.get('internal://files/car_chery_64.png').toString('utf8'), 'abcdefghijkl')
  assert.equal(JSON.parse(resumeStorage.get('car-image-cache')).partial, undefined)
})

test('dial customization unlocks all-brand 4-char labels, 5 slots, % hero, car off, and instant config sync', () => {
  const link = start()
  link.hello({ brand: 'LIXIANG', brandName: '理想汽车' })
  link.reply({
    brand: 'LIXIANG',
    brandName: '理想汽车',
    brandControls: true,
    vehicleName: '理想 L6',
    noCarImage: true,
    dial: { rev: 1, car: 'off', scale: 'L', hero: 'elec_pct', evKm: 182, bars: true, title: false, meta: 'min', slots: 5 },
    mapped: ['trunk', 'climate', 'lock', 'li_frunk', 'find'],
    available: ['trunk', 'climate', 'lock', 'li_frunk', 'find'],
    controlDirections: { climate: 'open', lock: 'unlock', li_frunk: 'open' },
    controlLabels: { trunk: '电尾门', climate: '极速降温' },
    vehicle: { totalKm: 1120, electricPercent: 86, fuelKm: 938, fuelPercent: 78, motion: '已驻车', updatedAt: 1766028000000 }
  })
  assert.equal(link.page.mapped.length, 5)
  assert.equal(link.page.vehicleName, '')
  assert.equal(link.page.total, '86')
  assert.equal(link.page.totalUnit, '%')
  assert.equal(link.page.electric, '182')
  assert.equal(link.page.motion, '')
  assert.equal(link.page.displayRows[0].first.displayLabel, '电尾门')
  assert.equal(link.page.displayRows[0].second.displayLabel, '极速降温')

  // Live config push with incremented dial.rev immediately triggers a status refresh
  const sentBefore = link.sent.length
  link.receive({ v: 1, id: 'cfg_99', type: 'config', trigger: 'long_press', haptics: true, dial: { rev: 2, car: 'off', bars: false } })
  assert.equal(link.sent.length, sentBefore + 1)
  assert.equal(link.sent.at(-1).data.type, 'status')
})

test('dial S/M/L typography scale updates reactive scale classes and config push pre-empts in-flight car_image sync', () => {
  const link = start()
  link.hello({ brand: 'GALAXY', features: ['confirm', 'car_image'] })
  link.reply({
    brand: 'GALAXY',
    vehicleName: '银河 E5',
    carImageHash: 'official_heavy_40',
    carImageChunks: 40,
    dial: { rev: 1, car: 'auto', scale: 'S', hero: 'auto', bars: true, title: true, meta: 'full' },
    mapped: ['lock', 'climate', 'trunk', 'window_vent'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 530, electricPercent: 88, motion: '已驻车', updatedAt: 1766029000000 }
  })

  assert.equal(link.page.dialScale, 'S')
  assert.ok(link.page.dialWatchHeroScale.includes('dial-watch-hero-nocar-s'))
  assert.ok(link.page.displayRows[0].first.labelStyle.includes('dial-tile-label-s'))
  assert.ok(link.page.displayRows[0].first.watchCellLabelStyle.includes('dial-cell-grid-s'))
  assert.equal(link.sent.at(-1).data.type, 'car_image')

  // While chunk 0 of official_heavy_40 is still pending/busy, phone pushes config rev=2 switching scale='L' & car='custom'
  link.receive({
    v: 1,
    id: 'cfg_p2',
    type: 'config',
    trigger: 'dialog',
    haptics: true,
    dial: { rev: 2, car: 'custom', scale: 'L', hero: 'auto', bars: true, title: true, meta: 'full' }
  })
  assert.equal(link.page.dialScale, 'L')
  assert.ok(link.page.dialWatchHeroScale.includes('dial-watch-hero-nocar-l'))
  assert.ok(link.page.displayRows[0].first.labelStyle.includes('dial-tile-label-l'))
  assert.ok(link.page.displayRows[0].first.watchCellLabelStyle.includes('dial-cell-grid-l'))
  assert.equal(link.sent.at(-1).data.type, 'status', 'Config push must pre-empt in-flight car_image request immediately')
})

test('proactive brand-switch config push cancels old confirmation/hold, pre-empts car_image, and syncs new brand even at dial rev 0', () => {
  const link = start()
  link.hello({ brand: 'ZEEKR', brandName: '极氪', features: ['confirm', 'cancel', 'car_image'] })
  link.reply({
    brand: 'ZEEKR',
    brandName: '极氪',
    vehicleName: '极氪 007GT',
    carImageHash: 'zeekr_heavy_20',
    carImageChunks: 20,
    dial: { rev: 0 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 520, electricPercent: 80, updatedAt: 1766030000000 }
  })
  assert.equal(link.sent.at(-1).data.type, 'car_image')

  // Simulate active confirmation dialog from old brand ZEEKR
  link.page.confirmTitle = '确认解锁？'
  link.page.confirmAction = 'lock'
  link.page.confirmToken = 'a'.repeat(36)

  // Phone user switches brand from ZEEKR -> DEEPAL (both at default dial rev=0)
  link.receive({
    v: 1,
    id: 'cfg_brand_deepal',
    type: 'config',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    trigger: 'long_press',
    haptics: true,
    dial: { rev: 0 }
  })

  assert.equal(link.page.brand, 'DEEPAL')
  assert.equal(link.page.brandName(), '深蓝汽车')
  assert.equal(link.page.confirmTitle, '')
  assert.equal(link.page.confirmToken, '')
  assert.equal(link.page.mapped.length, 0)
  assert.equal(link.sent.at(-1).data.type, 'status', 'Brand switch config push must immediately pull fresh status')

  // Phone replies with DEEPAL state; next prepare carries brand: DEEPAL (no brand-mismatch rejection)
  link.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    brandControls: true,
    mapped: ['lock', 'find', 'climate', 'window_toggle'],
    available: ['lock', 'find', 'climate', 'window_toggle'],
    tapActions: ['window_toggle'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { electricKm: 434, electricPercent: 96, updatedAt: 1766030010000 }
  })
  link.page.select('lock', true)
  const prepare = link.sent.at(-1).data
  assert.equal(prepare.type, 'prepare')
  assert.equal(prepare.brand, 'DEEPAL')
})

test('proactive theme config push switches round-watch built-in daylight wallpaper and two-page daylight ink/icons immediately without waiting 12s', () => {
  const link = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' })
        }
      }
    }
  })
  link.hello({
    features: ['confirm', 'cancel', 'refresh', 'car_image', 'theme_config', 'band_display', 'control_icons', 'theme_asset', 'theme_sync_status'],
    bandDisplay: { twoPage: true, revision: 2 }
  })
  link.reply({
    bandDisplay: { twoPage: true, revision: 2 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 410, electricKm: 410, electricPercent: 86, motion: '已驻车', updatedAt: 1766030000000 }
  })
  assert.equal(link.page.layoutProfile, 'circle')
  assert.equal(link.page.useTwoPageShell, true)
  assert.equal(link.page.themeArt, '')
  const countBeforePush = link.sent.length

  // Phone user switches wearable theme to built-in Sky Fixed Day -> pushes config immediately
  link.receive({
    v: 1,
    id: 'cfg_theme_sky_day',
    type: 'config',
    trigger: 'dialog',
    haptics: true,
    theme: {
      themeId: 'sky',
      mode: 'fixed',
      variant: 'day',
      dayStartMinute: 360,
      nightStartMinute: 1080,
      followToken: '00000000-0000-0000-0000-000000000011'
    }
  })

  assert.equal(link.page.themeArt, '/common/themes/square/sky-day.jpg')
  assert.equal(link.page.themeDay, true)
  assert.equal(link.sent.length, countBeforePush + 1)
  assert.equal(link.sent.at(-1).data.type, 'status', 'Day/night flip must immediately pull day-contrasted status/icons')
  assert.equal(link.sent.at(-1).data.themeDay, true)

  // Verify Two-Page Swiper Page 0 keeps crisp light photo ink + subtle day scrim on bare sky-day photo,
  // while Page 1 frosted pills & tiles use round-surface-day + dark theme-ink-day
  const nodes = walk([link.page.template(link.page)])
  const mileagePageNode = nodes.find(n => n.classes && n.classes.includes('watch-mileage-page'))
  assert.ok(mileagePageNode && mileagePageNode.classes.includes('watch-photo-scrim-day'))
  const heroNode = nodes.find(n => n.classes && n.classes.includes('watch-hero'))
  assert.ok(heroNode && !heroNode.classes.includes('theme-ink-day'))
  const heroUnitNode = nodes.find(n => n.classes && n.classes.includes('watch-hero-unit'))
  assert.ok(heroUnitNode && !heroUnitNode.classes.includes('theme-muted-day'))
  const connTextNode = nodes.find(n => n.classes && n.classes.includes('watch-connection-text'))
  assert.ok(connTextNode && !connTextNode.classes.includes('theme-ink-day'))
  const topTextNode = nodes.find(n => n.classes && n.classes.includes('watch-top-text'))
  assert.ok(topTextNode && topTextNode.classes.includes('theme-ink-day'))
  const topPillNode = nodes.find(n => n.classes && n.classes.includes('watch-top-pill'))
  assert.ok(topPillNode && topPillNode.classes.includes('round-surface-day'))
  const settingsPillNode = nodes.find(n => n.classes && n.classes.includes('watch-settings-pill'))
  assert.ok(settingsPillNode && settingsPillNode.classes.includes('round-surface-day'))
  const chevronNode = nodes.find(n => n.classes && n.classes.includes('watch-next-icon'))
  assert.equal(chevronNode.src, '/common/images/chevron-down.png')
})

test('proactive online-theme config push pre-empts car_image and immediately starts theme_asset sync before 10s screen-off exit', () => {
  const link = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' })
        }
      }
    }
  })
  const token = '00000000-0000-0000-0000-000000000022'
  link.hello({
    features: ['confirm', 'cancel', 'refresh', 'car_image', 'theme_config', 'theme_asset', 'theme_sync_status']
  })
  link.reply({
    carImageHash: 'car_heavy_30',
    carImageChunks: 30,
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' },
    vehicle: { totalKm: 350, electricPercent: 80, updatedAt: 1766030000000 }
  })
  assert.equal(link.sent.at(-1).data.type, 'car_image')

  // Phone user selects online wallpaper 'bamboo' -> pushes config immediately without waiting for 12s poll
  const bambooTheme = {
    themeId: 'classic',
    mode: 'fixed',
    variant: 'night',
    dayStartMinute: 360,
    nightStartMinute: 1080,
    followToken: token,
    online: { id: 'bamboo', version: 1, title: '翠竹' }
  }
  link.receive({
    v: 1,
    id: 'cfg_theme_bamboo',
    type: 'config',
    trigger: 'dialog',
    haptics: true,
    theme: bambooTheme
  })

  // Watch immediately pre-empts car_image and reports themeSync=[token, 'syncing'] via status
  const statusReq = link.sent.at(-1).data
  assert.equal(statusReq.type, 'status')
  assert.deepEqual(Array.from(statusReq.themeSync), [token, 'syncing'])

  // Phone replies to status -> watch immediately sends theme_asset chunk 0
  link.reply({ theme: bambooTheme, mapped: ['lock'], available: ['lock'], controlDirections: { lock: 'unlock' },
    vehicle: { totalKm: 350, electricPercent: 80, updatedAt: 1766030000000 } })
  const assetReq = link.sent.at(-1).data
  assert.equal(assetReq.type, 'theme_asset')
  assert.equal(assetReq.themeId, 'bamboo')
  assert.equal(assetReq.index, 0)

  // Non-theme config push (e.g. toggling haptics) while theme_asset chunk 0 is in-flight must NOT abort theme_asset
  const sentBeforeHapticsPush = link.sent.length
  link.receive({
    v: 1,
    id: 'cfg_haptics_only',
    type: 'config',
    trigger: 'long_press',
    haptics: false,
    theme: bambooTheme
  })
  assert.equal(link.page.triggerMode, 'long_press')
  assert.equal(link.sent.length, sentBeforeHapticsPush)
  assert.equal(link.page.pending.type, 'theme_asset')
})

test('rectangular single-screen car hero centers full-width flow image without 73px stack collapse', () => {
  function openWithCar(info) {
    const storage = new Map([
      ['rect-two-page', 'off'],
      ['circle-two-page', 'off'],
      ['car-image-cache', JSON.stringify({
        hash: 'arcfox_as5_01',
        uri: 'internal://files/car_arcfox_as5_01.png',
        brand: 'ARCFOX'
      })]
    ])
    const fixture = hapticsFixture(storage)
    fixture.native['@app-module/system.device'] = { getInfo({ success }) { success(info) } }
    const link = start(fixture)
    link.hello({ brand: 'ARCFOX', brandName: '极狐', features: ['confirm', 'car_image'] })
    link.reply({
      brand: 'ARCFOX',
      brandName: '极狐',
      vehicleName: '极狐αS5',
      brandControls: true,
      mapped: ['lock', 'climate', 'window_open', 'find'],
      available: ['lock', 'climate', 'window_open', 'find'],
      controlDirections: { lock: 'unlock', climate: 'open', window_open: 'open' },
      carImageHash: 'arcfox_as5_01',
      carImageChunks: 1,
      vehicle: { electricPercent: 76, electricKm: 364, updatedAt: 1766030100000, updatedLabel: '同步于 09:01' }
    })
    return link
  }

  function styleMap(page) {
    const map = new Map()
    for (const entry of page.style) {
      const selector = entry && entry[0] && entry[0][0] && entry[0][0][1]
      if (selector) map.set(selector, entry[1])
    }
    return map
  }

  // Tall rectangular single-screen (Xiaomi Smart Band 8 Pro / 9 Pro 336x480)
  const tall = openWithCar({ screenWidth: 336, screenHeight: 480, screenShape: 'rect' })
  assert.equal(tall.page.layoutProfile, 'rect')
  assert.equal(tall.page.flatSingleTall, true)
  const tallNodes = shellElements(tall, 'flatSingleShell')
  const tallHero = tallNodes.find(node => node.classes.includes('flat-hero-rect'))
  assert.ok(tallHero)
  assert.equal(tallHero.tag, 'div')
  assert.equal(tallHero.classes.includes('square-hero'), false)
  const tallCar = tallNodes.find(node => node.classes.includes('square-car'))
  assert.ok(tallCar)
  assert.deepEqual([...tallCar.classes], ['square-car', 'flat-car-rect', 'flat-car-tall'])

  const styles = styleMap(tall.page)
  assert.equal(styles.get('flat-hero-rect').height, undefined)
  assert.equal(styles.get('flat-hero-rect').flex, 1)
  assert.equal(styles.get('flat-hero-rect').alignItems, 'center')
  assert.equal(styles.get('flat-hero-rect').justifyContent, 'center')
  assert.equal(styles.get('square-car').position, undefined)
  assert.equal(styles.get('flat-car-rect').position, undefined)
  assert.equal(styles.get('flat-car-tall').position, undefined)
  assert.equal(styles.get('flat-car-rect').width, '276px')
  assert.equal(styles.get('flat-car-rect').height, '102px')
  assert.equal(styles.get('flat-car-tall').width, '298px')
  assert.equal(styles.get('flat-car-tall').height, '134px')

  // Short rectangular single-screen (compact 390x450 and REDMI Watch 5 / 6 432x514)
  for (const info of [
    { screenWidth: 390, screenHeight: 450, screenShape: 'rect' },
    { screenWidth: 432, screenHeight: 514, screenShape: 'rect' }
  ]) {
    const shortLink = openWithCar(info)
    assert.equal(shortLink.page.layoutProfile, 'rect')
    assert.equal(shortLink.page.flatSingleTall, false)
    const shortNodes = shellElements(shortLink, 'flatSingleShell')
    const shortHero = shortNodes.find(node => node.classes.includes('flat-hero-rect'))
    assert.ok(shortHero)
    assert.equal(shortHero.tag, 'div')
    assert.equal(shortHero.classes.includes('square-hero'), false)
    const shortCar = shortNodes.find(node => node.classes.includes('square-car'))
    assert.deepEqual([...shortCar.classes], ['square-car', 'flat-car-rect'])

    const scaledHeight = (info.screenHeight / info.screenWidth) * 336
    const availableHero = scaledHeight - (16 + 12) - (92 + 49 + 8 + 103)
    assert.ok(parseInt(styles.get('flat-car-rect').height, 10) <= availableHero)
  }

  // 1:1 square single-screen (400x400) keeps stack + absolute bleed untouched
  const squareLink = openWithCar({ screenWidth: 400, screenHeight: 400, screenShape: 'rect' })
  assert.equal(squareLink.page.layoutProfile, 'square')
  const squareNodes = shellElements(squareLink, 'flatSingleShell')
  const squareHero = squareNodes.find(node => node.classes.includes('square-hero'))
  assert.ok(squareHero)
  assert.equal(squareHero.tag, 'stack')
  const squareCar = squareNodes.find(node => node.classes.includes('square-car'))
  assert.deepEqual([...squareCar.classes], ['square-car', 'square-car-bleed'])
  assert.equal(styles.get('square-car-bleed').position, 'absolute')
  assert.equal(styles.get('square-car-bleed').top, '-18px')
  assert.equal(styles.get('square-car-bleed').height, '112px')
})

test('dial.settings toggle hides and restores settings entry across two-page and single-screen shells while keeping unavailable startup fallback', () => {
  // 1. Unavailable startup screen always keeps fallback Settings visible even before/without vehicle
  const unavailableLink = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 390, screenHeight: 450, screenShape: 'rect' })
        }
      }
    }
  })
  unavailableLink.hello()
  unavailableLink.reply({
    status: 'widget_missing',
    dial: { rev: 1, settings: false },
    mapped: [],
    available: [],
    vehicle: {}
  })
  assert.equal(unavailableLink.page.homePhase, 'unavailable')
  assert.equal(unavailableLink.page.showSettings, false)
  const startupNodes = shellElements(unavailableLink, 'startupScreen')
  assert.ok(startupNodes.some(n => n.classes && n.classes.includes('startup-button') && n.text === '设置'))

  // 2. Ready flatSingleShell & Two-Page Swiper hide settings button when dial.settings === false and auto-close open settings
  const rectLink = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 390, screenHeight: 450, screenShape: 'rect' })
        }
      }
    }
  })
  rectLink.hello({ features: ['confirm', 'cancel', 'refresh', 'band_display'] })
  rectLink.reply({
    bandDisplay: { twoPage: false, revision: 1 },
    dial: { rev: 1, settings: true },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 1311, electricPercent: 60, fuelKm: 1260, fuelPercent: 92, motion: '已驻车', updatedAt: 1766030000000 }
  })
  assert.equal(rectLink.page.showSettings, true)
  let flatNodes = shellElements(rectLink, 'flatSingleShell')
  assert.ok(flatNodes.some(n => n.classes && n.classes.includes('square-settings')))

  // Open settings on watch, then push dial.settings = false from phone -> settings closes and button disappears
  rectLink.page.openSettings()
  assert.equal(rectLink.page.settingsOpen, true)
  rectLink.receive({
    v: 1,
    id: 'cfg_hide_settings',
    type: 'config',
    trigger: 'dialog',
    haptics: true,
    dial: { rev: 2, settings: false }
  })
  assert.equal(rectLink.page.showSettings, false)
  assert.equal(rectLink.page.settingsOpen, false)
  flatNodes = shellElements(rectLink, 'flatSingleShell')
  assert.equal(flatNodes.some(n => n.classes && n.classes.includes('square-settings')), false)

  // Switch to two-page -> Page 1 renders watch-controls-spacer instead of watch-settings-pill, and 1260 km energy width is >= 104px
  rectLink.page.rectTwoPage = true
  const swiperNodes = walk([rectLink.page.template(rectLink.page)])
  assert.equal(swiperNodes.some(n => n.classes && n.classes.includes('watch-settings-pill')), false)
  assert.ok(swiperNodes.some(n => n.classes && n.classes.includes('watch-controls-spacer')))
  assert.ok(swiperNodes.some(n => n.classes && n.classes.includes('watch-energy-value-wide')))
})

test('unavailable startup screen offers open_phone when linked and 3-step setup guide when offline', () => {
  const link = start(roundSingleFixture())
  link.hello({ features: ['confirm', 'cancel', 'refresh', 'open_phone'] })
  link.reply({ mapped: [], available: [], vehicle: {} })
  assert.equal(link.page.homePhase, 'unavailable')
  const connectedNodes = shellElements(link, 'startupScreen')
  assert.ok(connectedNodes.some(n => n.text === '手机已连接 · 待绑车'))
  const openBtn = connectedNodes.find(n => n.text === '在手机上打开')
  assert.ok(openBtn, 'expected 在手机上打开 CTA when linked with open_phone capability')
  openBtn.events.click({})
  assert.equal(link.types().at(-1), 'open_phone')
  link.reply({ status: 'notified', message: '已向手机发送通知，点开即可绑定吉利银河组件' })
  assert.equal(link.page.toastText, '已向手机发送通知，点开即可绑定吉利银河组件')

  const offline = start(roundSingleFixture())
  offline.advance(12000)
  assert.equal(offline.page.homePhase, 'unavailable')
  const offlineNodes = shellElements(offline, 'startupScreen')
  const guideBtn = offlineNodes.find(n => n.text === '设置指引')
  assert.ok(guideBtn, 'expected 设置指引 button when offline')
  guideBtn.events.click({})
  assert.equal(offline.page.setupGuideOpen, true)
  const guideNodes = walk([offline.page.template(offline.page)])
  assert.ok(guideNodes.some(n => typeof n.text === 'string' && n.text.includes('otrong.com')))
  assert.equal(offline.page.onBackPress(), true)
  assert.equal(offline.page.setupGuideOpen, false)
})

test('charging ETA phrases render purple charging dot and remain visible under minimal dial meta', () => {
  const link = start(roundSingleFixture())
  link.hello({ brand: 'BYD', brandName: '比亚迪', features: ['confirm', 'cancel', 'refresh'] })
  link.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    dial: { rev: 1, car: 'auto', scale: 'M', hero: 'auto', bars: true, title: true, meta: 'min', slots: 2 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 410, electricPercent: 78, motion: '预计01小时25分钟充满', updatedAt: 1700001200000, updatedLabel: '20:10' }
  })
  assert.equal(link.page.motionDotColor, '#c7a7ff')
  assert.equal(link.page.motion, '预计01小时25分钟充满')

  const doneLink = start(roundSingleFixture())
  doneLink.hello({ brand: 'BYD', brandName: '比亚迪', features: ['confirm', 'cancel', 'refresh'] })
  doneLink.reply({
    brand: 'BYD',
    brandName: '比亚迪',
    brandControls: true,
    dial: { rev: 1, car: 'auto', scale: 'M', hero: 'auto', bars: true, title: true, meta: 'min', slots: 2 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 510, electricPercent: 100, motion: '已充满', updatedAt: 1700001260000, updatedLabel: '20:11' }
  })
  assert.equal(doneLink.page.motion, '')
  assert.equal(doneLink.page.motionDotColor, '#8999a6')
})


test('multi-vehicle wrist garage picker opens on top title tap, locks controls in transition, handles Tier-3 guard, and hides two-wheel fuel bar', () => {
  const link = start(roundSingleFixture())
  link.hello({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_galaxy',
    vehicleType: 'car',
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle']
  })
  // Single car: no switch indicator or picker
  link.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_galaxy',
    vehicleName: '星耀8',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, electricKm: 118, fuelKm: 1190, updatedAt: 1700001300000, updatedLabel: '10:00' }
  })
  assert.equal(link.page.canSwitchVehicles, false)
  assert.equal(link.page.vehicleTitleDisplay, '星耀8')
  link.page.onVehicleTitleClick({})
  assert.equal(link.page.vehiclePickerOpen, false)

  // Multi-car mixed fleet: top title gets micro-chevron and opens wrist garage
  link.page.syncStatus()
  link.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_galaxy',
    vehicleType: 'car',
    vehicleName: '星耀8',
    vehicles: [
      { id: 'veh_galaxy', name: '星耀8', type: 'car', metric: '1308 km' },
      { id: 'veh_ninebot', name: '九号 F90M', type: 'two_wheel', metric: '68 km' }
    ],
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, electricKm: 118, fuelKm: 1190, updatedAt: 1700001310000, updatedLabel: '10:01' }
  })
  assert.equal(link.page.canSwitchVehicles, true)
  assert.equal(link.page.vehicleTitleDisplay, '星耀8 ▾')
  link.page.onVehicleTitleClick({})
  assert.equal(link.page.vehiclePickerOpen, true)
  assert.equal(link.page.onBackPress(), true)
  assert.equal(link.page.vehiclePickerOpen, false)

  // Select second vehicle (two-wheel) -> sends switch_vehicle and locks controls during flight
  link.page.openVehiclePicker()
  link.page.selectVehicleFromPicker('veh_ninebot')
  assert.equal(link.page.vehiclePickerOpen, false)
  assert.equal(link.page.switchingVehicleId, 'veh_ninebot')
  assert.equal(link.sent.at(-1).data.type, 'switch_vehicle')
  assert.equal(link.sent.at(-1).data.vehicleId, 'veh_ninebot')

  const countDuringLock = link.sent.length
  link.page.select('lock')
  assert.equal(link.sent.length, countDuringLock, 'controls must stay locked while switch_vehicle is in flight')

  link.reply({
    brand: 'NINEBOT',
    brandName: '九号出行',
    brandControls: true,
    vehicleId: 'veh_ninebot',
    vehicleType: 'two_wheel',
    vehicleName: '九号 F90M',
    vehicleGuard: 'tier3_confirm',
    vehicles: [
      { id: 'veh_galaxy', name: '星耀8', type: 'car', metric: '1308 km' },
      { id: 'veh_ninebot', name: '九号 F90M', type: 'two_wheel', metric: '68 km', guard: 'tier3_confirm' }
    ],
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    controlDirections: { lock: 'unlock' },
    controlLabels: { trunk: '开座桶' },
    vehicle: { electricKm: 68, electricPercent: 84, fuelKm: 500, updatedAt: 1700001320000, updatedLabel: '刚刚' }
  })
  assert.equal(link.page.switchingVehicleId, '')
  assert.equal(link.page.vehicleName, '九号 F90M')
  assert.equal(link.page.rangeBreakdown.some(item => item.id === 'fuel'), false, 'two_wheel must hide fuel bar')

  // Tier-3 confirmation prompt on first control tap (must NOT show regular auth disable hint)
  link.page.select('lock')
  assert.ok(link.page.confirmTitle.includes('九号 F90M'))
  assert.equal(link.page.confirmHint, '')
  link.page.execute()
  assert.equal(link.sent.at(-1).data.type, 'confirm_vehicle_switch')
  assert.equal(link.sent.at(-1).data.vehicleId, 'veh_ninebot')
})

test('regular confirmation overlay shows phone auth disable hint and clears it on execute, cancel, or tier3 switch', () => {
  for (const [deviceInfo, expectedHintClass] of [
    [{ screenWidth: 400, screenHeight: 400, screenShape: 'rect' }, 'confirm-hint'],
    [{ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' }, 'confirm-hint confirm-hint-capsule'],
    [{ screenWidth: 480, screenHeight: 480, screenShape: 'circle' }, 'confirm-hint confirm-hint-circle']
  ]) {
    const link = start({
      native: {
        '@app-module/system.device': {
          getInfo({ success }) { success(deviceInfo) }
        }
      }
    })
    assert.equal(link.page.ui.confirmHint, expectedHintClass)
    link.hello()
    link.reply({ mapped: ['climate'], available: ['climate'], controlDirections: { climate: 'open' }, vehicle: { totalKm: 420 } })
    link.page.select('climate')
    link.reply(CLIMATE_CONFIRMATION)
    assert.equal(link.page.confirmTitle, '开启空调')
    assert.equal(link.page.confirmHint, '可在手机「车控授权」关闭确认')
    assert.ok(walk([link.render()]).some(node => node.text === '可在手机「车控授权」关闭确认'))
    link.page.cancel()
    assert.equal(link.page.confirmTitle, '')
    assert.equal(link.page.confirmHint, '')
  }
})

test('home left-swipe and fixed single-page vertical swipe route multi-car drawer, pre-focus next/prev vehicle, reach settings under hidden gear, and obey 35% hold lock', () => {
  // 1) Round two-page shell (Watch S3 / Watch 4): left-swipe on Page 0 & Page 1
  const roundDual = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
      }
    }
  })
  roundDual.hello({
    phoneApp: '0.10.9',
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle', 'confirm_vehicle_switch']
  })
  // Single-vehicle + minimalist dial (settings: false): left-swipe opens Settings directly and survives background status poll
  roundDual.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, updatedAt: 1700001400000, updatedLabel: '10:00' }
  })
  assert.equal(roundDual.page.useTwoPageShell, true)
  assert.equal(roundDual.page.showSettings, false)
  assert.equal(roundDual.page.canSwitchVehicles, false)
  // Vertical swipe helper must NOT hijack two-page vertical swiper
  assert.equal(roundDual.page.handleSinglePageVerticalSwipe('up'), false)

  // Home DOM must never register @swipe (which blocks Vela system right-swipe exit to watchface)
  const dualHomeNodes = walk([roundDual.render()])
  assert.equal(dualHomeNodes.some(node => node.events && node.events.swipe), false)
  assert.equal(roundDual.page.onBackPress(), false)

  // Right-swipe on home screen is untouched (returns false) so Vela system exits to watchface
  roundDual.page.onHomeScrollTouchStart({ touches: [{ identifier: 1, clientX: 60, clientY: 220 }] })
  assert.equal(roundDual.page.onHomeTouchEnd({ changedTouches: [{ identifier: 1, clientX: 240, clientY: 224 }] }), false)
  assert.equal(roundDual.page.settingsOpen, false)

  // Left-swipe via touchstart/touchend opens Settings directly under minimalist dial
  roundDual.page.onHomeScrollTouchStart({ touches: [{ identifier: 2, clientX: 320, clientY: 220 }] })
  assert.equal(roundDual.page.onHomeTouchEnd({ changedTouches: [{ identifier: 2, clientX: 180, clientY: 226 }] }), true)
  assert.equal(roundDual.page.settingsOpen, true)
  assert.equal(roundDual.page.gestureSettingsOverride, true)
  // Background status poll with dial.settings=false must NOT kick user out of gesture-opened Settings
  roundDual.page.syncStatus()
  roundDual.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, updatedAt: 1700001405000, updatedLabel: '10:01' }
  })
  assert.equal(roundDual.page.settingsOpen, true)
  roundDual.page.onOverlaySwipe({ direction: 'right' })
  assert.equal(roundDual.page.settingsOpen, false)
  assert.equal(roundDual.page.gestureSettingsOverride, false)

  // Upgrade fleet to 3 vehicles: left-swipe opens Quick Garage Drawer pre-focused on next vehicle (+1)
  const fleet = [
    { id: 'veh_1', name: '星耀8', type: 'car', metric: '1308 km' },
    { id: 'veh_2', name: '小米 SU7', type: 'car', metric: '680 km' },
    { id: 'veh_3', name: '九号 F90M', type: 'two_wheel', metric: '68 km' }
  ]
  roundDual.page.syncStatus()
  roundDual.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    vehicles: fleet,
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, updatedAt: 1700001410000, updatedLabel: '10:02' }
  })
  assert.equal(roundDual.page.canSwitchVehicles, true)
  roundDual.page.onWatchPageChange({ index: 1 })
  assert.equal(roundDual.page.watchPage, 1)
  roundDual.page.onHomeScrollTouchStart({ touches: [{ identifier: 3, clientX: 320, clientY: 230 }] })
  roundDual.page.onHomeTouchEnd({ changedTouches: [{ identifier: 3, clientX: 170, clientY: 234 }] })
  assert.equal(roundDual.page.vehiclePickerOpen, true)
  assert.equal(roundDual.page.pickerFocusId, 'veh_2')
  assert.equal(roundDual.page.vehicles[0].badgeText, '当前')
  assert.equal(roundDual.page.vehicles[1].focused, true)
  assert.equal(roundDual.page.vehicles[1].badgeText, '下一辆')
  assert.equal(roundDual.page.vehicles[2].badgeText, '切换')
  const pickerNodes = walk([roundDual.render()])
  assert.ok(pickerNodes.some(node => node.text === '下一辆'))
  assert.ok(pickerNodes.some(node => node.text === '进入设置'))

  // Right-swipe on drawer dismisses back to Page 1 without exiting app
  roundDual.page.onOverlaySwipe({ direction: 'right' })
  assert.equal(roundDual.page.vehiclePickerOpen, false)
  assert.equal(roundDual.page.watchPage, 1)

  // Reopen drawer on Page 0 -> tap '进入设置' reaches Settings in 2 steps even when dial.settings=false
  roundDual.page.onWatchPageChange({ index: 0 })
  roundDual.page.onHomeScrollTouchStart({ touches: [{ identifier: 3, clientX: 320, clientY: 230 }] })
  roundDual.page.onHomeTouchEnd({ changedTouches: [{ identifier: 3, clientX: 170, clientY: 234 }] })
  assert.equal(roundDual.page.vehiclePickerOpen, true)
  roundDual.page.openSettingsFromPicker()
  assert.equal(roundDual.page.vehiclePickerOpen, false)
  assert.equal(roundDual.page.settingsOpen, true)
  roundDual.page.closeSettings()

  // Hold-lock gate: >= 35% hold blocks left-swipe; < 35% hold cancels active hold and opens drawer
  roundDual.page.holdingAction = 'lock'
  roundDual.page.holdProgress = 40
  assert.equal(roundDual.page.handleHomeLeftSwipe(), false)
  assert.equal(roundDual.page.vehiclePickerOpen, false)

  roundDual.page.holdProgress = 20
  assert.equal(roundDual.page.handleHomeLeftSwipe(), true)
  assert.equal(roundDual.page.holdingAction, '')
  assert.equal(roundDual.page.vehiclePickerOpen, true)
  roundDual.page.closeVehiclePicker()

  // Busy / confirmation gate blocks left-swipe
  roundDual.page.confirmTitle = '解锁车辆'
  assert.equal(roundDual.page.handleHomeLeftSwipe(), false)
  roundDual.page.confirmTitle = ''

  // 2) Fixed single-page round shell (circle-two-page = off): up/down swipes pre-focus next (+1) and prev (-1)
  const singleFixture = hapticsFixture(new Map([['circle-two-page', 'off']]))
  singleFixture.native['@app-module/system.device'] = {
    getInfo({ success }) { success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' }) }
  }
  const roundSingle = start(singleFixture)
  roundSingle.hello({
    phoneApp: '1.0.0',
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle']
  })
  roundSingle.reply({
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleId: 'veh_1',
    vehicleName: '星耀8',
    vehicles: fleet,
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 1308, updatedAt: 1700001420000, updatedLabel: '10:05' }
  })
  assert.equal(roundSingle.page.useTwoPageShell, false)
  assert.equal(walk([roundSingle.render()]).some(node => node.events && node.events.swipe), false)

  roundSingle.page.onFixedHomeTouchStart({ touches: [{ identifier: 4, clientX: 233, clientY: 280 }] })
  assert.equal(roundSingle.page.onHomeTouchEnd({ changedTouches: [{ identifier: 4, clientX: 236, clientY: 160 }] }), true)
  assert.equal(roundSingle.page.vehiclePickerOpen, true)
  assert.equal(roundSingle.page.pickerFocusId, 'veh_2')
  roundSingle.page.closeVehiclePicker()

  roundSingle.page.onFixedHomeTouchStart({ touches: [{ identifier: 5, clientX: 233, clientY: 150 }] })
  assert.equal(roundSingle.page.onHomeTouchEnd({ changedTouches: [{ identifier: 5, clientX: 230, clientY: 270 }] }), true)
  assert.equal(roundSingle.page.vehiclePickerOpen, true)
  assert.equal(roundSingle.page.pickerFocusId, 'veh_3')
  roundSingle.page.closeVehiclePicker()

  // Long-press hold >= 35% invalidates homeTouchGesture so touchend bubble never opens drawer
  roundSingle.page.triggerMode = 'long_press'
  roundSingle.page.onFixedHomeTouchStart({ touches: [{ identifier: 6, clientX: 280, clientY: 240 }] })
  roundSingle.page.onTileTouchStart('lock', { touches: [{ identifier: 6, clientX: 280, clientY: 240 }] })
  roundSingle.advance(300)
  assert.ok(roundSingle.page.holdProgress >= 35)
  roundSingle.page.onTileTouchEnd({ changedTouches: [{ identifier: 6, clientX: 140, clientY: 242 }] })
  assert.equal(roundSingle.page.onHomeTouchEnd({ changedTouches: [{ identifier: 6, clientX: 140, clientY: 242 }] }), false)
  assert.equal(roundSingle.page.vehiclePickerOpen, false)
})

test('promoted find companion li_left renders find icon and flash label instead of sliding door', () => {
  const link = start()
  link.hello({ brand: 'FAWVW', brandName: '一汽大众', features: ['confirm', 'cancel', 'refresh'] })
  link.reply({
    brand: 'FAWVW',
    brandName: '一汽大众',
    brandControls: true,
    mapped: ['find', 'lock', 'li_left', 'climate'],
    available: ['find', 'lock', 'li_left', 'climate'],
    tapActions: ['find', 'li_left'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    controlLabels: { find: '鸣笛', li_left: '闪灯' },
    vehicle: { totalKm: 456, electricPercent: 78, motion: '', updatedAt: 1766750000000, updatedLabel: '12/26 22:05' }
  })
  const tiles = Array.from(link.page.displayRows).flatMap(r => [r.first, r.second, r.third]).filter(t => t && t.id)
  const flashTile = tiles.find(t => t.id === 'li_left')
  assert.ok(flashTile)
  assert.equal(flashTile.label, '闪灯')
  assert.equal(flashTile.icon, '/common/images/find.png')
})

test('blocked execute_ack never enters controlPending sync state, preserves short controlNotice, and extends toast duration (FB-261228-GBSS)', () => {
  const fixture = hapticsFixture()
  const link = start(fixture)
  link.hello({
    brand: 'BAOJUN',
    brandName: '宝骏汽车+',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  const baseReply = {
    brand: 'BAOJUN',
    brandName: '宝骏汽车+',
    brandControls: true,
    mapped: ['lock', 'climate', 'find'],
    available: ['lock', 'climate', 'find'],
    tapActions: ['find'],
    controlDirections: { lock: 'lock', climate: 'open' },
    vehicle: { totalKm: 410, electricPercent: 82, motion: '已解锁', updatedAt: 1766850000000, updatedLabel: '12:00' }
  }
  link.reply(baseReply)
  link.page.select('lock')
  link.reply({
    ...baseReply,
    status: 'confirm',
    action: 'lock',
    token: 'a'.repeat(36),
    message: '关闭车锁'
  })
  fixture.pulses.length = 0
  link.page.execute()
  assert.equal(link.page.toastText, '正在发送「关闭车锁」…')
  const execId = link.sent.at(-1).data.id

  // Phone returns execute_ack(status='blocked') when foregroundLaunch switch is off
  link.receive({
    v: 1,
    type: 'execute_ack',
    id: execId,
    status: 'blocked',
    message: '该操作会跳转宝骏汽车+前台执行，请在授权确认中开启「允许跳转官方 App 执行」'
  })

  // Must NOT enter pending/syncing state or wipe available buttons
  assert.equal(link.page.controlPending, false)
  assert.notEqual(link.page.refreshText, '同步中…')
  assert.deepEqual(Array.from(link.page.available), ['lock', 'climate', 'find'])
  assert.equal(link.page.controlNotice, '未发送：请在手机开启允许跳转官方 App')
  assert.match(link.page.toastText, /^未发送：/)
  assert.match(link.page.toastText, /允许跳转官方 App 执行/)

  // Failure double-pulse haptics (2nd pulse after 200ms)
  link.advance(200)
  assert.equal(fixture.pulses.length >= 2, true)

  // Immediate post-ack status reply without controlNotice must NOT wipe sticky blocked notice or toast
  assert.equal(link.sent.at(-1).data.type, 'status')
  link.reply(baseReply)
  assert.equal(link.page.controlPending, false)
  assert.equal(link.page.controlNotice, '未发送：请在手机开启允许跳转官方 App')
  assert.match(link.page.toastText, /^未发送：/)

  // Blocked toast stays readable past normal 2800ms duration and clears after 5200ms
  link.advance(2800)
  assert.match(link.page.toastText, /^未发送：/)
  assert.equal(link.page.controlNotice, '未发送：请在手机开启允许跳转官方 App')
  link.advance(2300)
  assert.equal(link.page.toastText, '')
  assert.equal(link.page.blockedNoticeSticky, '')
})

test('blocked prepare reply for foreground-required brand never opens confirm dialog and keeps extended toast', () => {
  const link = start()
  link.hello({
    brand: 'BAOJUN',
    brandName: '宝骏汽车+',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  const baseReply = {
    brand: 'BAOJUN',
    brandName: '宝骏汽车+',
    brandControls: true,
    mapped: ['lock', 'find'],
    available: ['lock', 'find'],
    tapActions: ['find'],
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 410, electricPercent: 82, motion: '已解锁', updatedAt: 1766850000000, updatedLabel: '12:00' }
  }
  link.reply(baseReply)
  link.page.select('lock')
  assert.equal(link.sent.at(-1).data.type, 'prepare')

  link.reply({
    ...baseReply,
    status: 'blocked',
    message: '未发送：需跳宝骏汽车+执行，请在手机开启「允许跳转官方 App 执行」'
  })
  assert.equal(link.page.confirmTitle, '')
  assert.equal(link.page.confirmToken, '')
  assert.equal(link.page.controlPending, false)
  assert.equal(link.page.toastText, '未发送：需跳宝骏汽车+执行，请在手机开启「允许跳转官方 App 执行」')

  // Remains visible past normal 2800ms toast TTL
  link.advance(3000)
  assert.equal(link.page.toastText, '未发送：需跳宝骏汽车+执行，请在手机开启「允许跳转官方 App 执行」')
  link.advance(2300)
  assert.equal(link.page.toastText, '')
})


test('Deepal EREV without fuelPercent renders estimated 28% blue fuel progress bar under hero mileage without fabricating % text', () => {
  const link = start({ screenShape: 'circle', screenWidth: 466, screenHeight: 466 })
  link.hello({ brand: 'DEEPAL', brandName: '深蓝汽车' })
  link.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝L07',
    mapped: ['lock', 'climate', 'trunk', 'sentry'],
    available: ['lock', 'climate', 'trunk', 'sentry'],
    dial: {
      rev: 3,
      ring: 'dual_split',
      ringMetric: 'dual_energy',
      ringCh: 'dual',
      ringPct: 53,
      ringSubPct: 28,
      ringState: 'normal'
    },
    vehicle: {
      electricKm: 125,
      electricPercent: 53,
      fuelKm: 225,
      motion: '站岗中',
      updatedAt: 1766950000000,
      updatedLabel: '15:20'
    }
  })

  assert.equal(link.page.total, '350')
  assert.equal(link.page.electric, '125')
  assert.equal(link.page.fuel, '225')
  assert.equal(link.page.fuelUnit, '\u00a0km')
  assert.equal(link.page.fuelPercent, null)
  assert.equal(link.page.fuelBarPercent, 28)
  assert.deepEqual(
    Array.from(link.page.rangeBreakdown, ({ id, value, percent }) => [id, value, percent]),
    [['electric', '125\u00a0km', 53], ['fuel', '225\u00a0km', 28]]
  )

  // Zero fuelKm renders empty 0% bar; tiny positive fuelKm clamps to >= 1%
  link.page.syncStatus()
  link.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicle: { electricKm: 120, fuelKm: 0, updatedAt: 1766950060000 }
  })
  assert.equal(link.page.electricBarPercent, 24)
  assert.equal(link.page.fuelBarPercent, 0)

  link.page.syncStatus()
  link.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicle: { electricKm: 3, fuelKm: 3, updatedAt: 1766950120000 }
  })
  assert.equal(link.page.electricBarPercent, 1)
  assert.equal(link.page.fuelBarPercent, 1)
})

test('FB-261231-PWQ6: Vela Standard compacts long charging status across round, square, rect, capsule, single-page, and two-page shells without truncating remaining time', () => {
  const longCharging = '正在充电 · 预计剩余 1 小时 25 分钟充满'
  const expectedCompact = '充电 · 剩1小时25分'

  // 1) Round single-screen (circleSingleShell)
  const roundSingle = start(roundSingleFixture())
  roundSingle.hello({ brand: 'DEEPAL', brandName: '深蓝汽车', features: ['confirm', 'cancel', 'refresh'] })
  roundSingle.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 385, electricPercent: 62, motion: longCharging, updatedAt: 1767150000000, updatedLabel: '13:26' }
  })
  assert.equal(roundSingle.page.motion, longCharging)
  assert.equal(roundSingle.page.motionDisplay, expectedCompact)
  assert.equal(roundSingle.page.isLongMotion, true)
  assert.equal(roundSingle.page.motionDotColor, '#c7a7ff')
  const roundSingleNodes = walk([roundSingle.page.template(roundSingle.page)])
  const roundMotionNode = roundSingleNodes.find(n => n.classes && n.classes.includes('round-motion'))
  assert.ok(roundMotionNode, 'round-motion node must render')
  assert.equal(roundMotionNode.text, expectedCompact)
  assert.equal(roundMotionNode.classes.includes('round-motion-long'), true)

  // 2) Round two-page (watchSwiper)
  const roundTwo = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' })
        }
      }
    }
  })
  roundTwo.hello({ brand: 'DEEPAL', brandName: '深蓝汽车', features: ['confirm', 'cancel', 'refresh'] })
  roundTwo.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 385, electricPercent: 62, motion: longCharging, updatedAt: 1767150000000, updatedLabel: '13:26' }
  })
  const roundTwoNodes = walk([roundTwo.page.template(roundTwo.page)])
  const watchMotionNode = roundTwoNodes.find(n => n.classes && n.classes.includes('watch-motion'))
  assert.ok(watchMotionNode, 'watch-motion node must render on two-page home')
  assert.equal(watchMotionNode.text, expectedCompact)
  assert.equal(watchMotionNode.classes.includes('watch-motion-long'), true)

  // 3) Flat single-screen (square/rect watch) with compound unlocked + charging alert
  const unlockedCharging = '车门未锁 · 正在充电 · 预计剩余 1 小时 05 分钟充满'
  const flatSquare = start({
    stored: { 'rect-two-page': 'off' },
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 390, screenHeight: 450, screenShape: 'rect' })
        }
      }
    }
  })
  flatSquare.hello({ brand: 'DEEPAL', brandName: '深蓝汽车', features: ['confirm', 'cancel', 'refresh'] })
  flatSquare.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 385, electricPercent: 62, motion: unlockedCharging, updatedAt: 1767150000000, updatedLabel: '13:26' }
  })
  assert.equal(flatSquare.page.lockUnlocked, true)
  assert.equal(flatSquare.page.motionDisplay, '车门未锁 · 充1小时5分')
  const flatNodes = walk([flatSquare.page.template(flatSquare.page)])
  const sqMotionNode = flatNodes.find(n => n.classes && n.classes.includes('square-state-text-long'))
  assert.ok(sqMotionNode, 'square-state-text-long must render on flat single-screen')
  assert.equal(sqMotionNode.text, '车门未锁 · 充1小时5分')

  // 4) Capsule scrollable band (Band 9/10)
  const capBand = start({
    native: {
      '@app-module/system.device': {
        getInfo({ success }) {
          success({ screenWidth: 192, screenHeight: 490, screenShape: 'pill-shaped' })
        }
      }
    }
  })
  capBand.hello({ brand: 'DEEPAL', brandName: '深蓝汽车', bandDisplay: { twoPage: false, revision: 1 }, features: ['confirm', 'cancel', 'refresh', 'band_display'] })
  capBand.reply({
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    vehicle: { totalKm: 385, electricPercent: 62, motion: longCharging, updatedAt: 1767150000000, updatedLabel: '13:26' }
  })
  const capNodes = walk([capBand.page.template(capBand.page)])
  const capMotionNode = capNodes.find(n => n.classes && n.classes.includes('motion-capsule-long'))
  assert.ok(capMotionNode, 'motion-capsule-long must render on capsule band')
  assert.equal(capMotionNode.text, expectedCompact)
})

test('FB-270102-X32Z: Vela converges stalled slot loading after 15s without bypassing control block or spinning forever', () => {
  const link = start({ now: 1767322000000 })
  link.hello({ brand: 'GALAXY', brandName: '吉利银河', features: ['confirm', 'cancel', 'refresh'] })
  const stuckReply = {
    brand: 'GALAXY',
    brandName: '吉利银河',
    mapped: ['lock', 'find', 'climate', 'window_vent'],
    available: ['lock', 'find', 'climate', 'window_vent'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    controlStates: { window_vent: 'loading' },
    blocked: { window_vent: '加载中' },
    controlPending: false,
    phoneConfirmation: false,
    vehicle: { totalKm: 420, electricPercent: 82, motion: '已插枪', updatedAt: 1767321960000, updatedLabel: '10:46' }
  }
  link.reply(stuckReply)

  const readVent = () => link.page.displayRows
    .flatMap(row => [row.first, row.second, row.third])
    .find(tile => tile && tile.id === 'window_vent')

  let vent = readVent()
  assert.equal(vent.isLoading, true)
  assert.equal(vent.displayLabel, '加载中')
  assert.equal(vent.isAvailable, false)

  // Across 9 fast polls (9 * 1500ms = 13.5s < 15s), functionPending fast-polls at 1.5s
  for (let i = 0; i < 9; i++) {
    link.advance(1500)
    assert.equal(link.page.pending.type, 'status')
    link.reply(stuckReply)
  }
  assert.equal(readVent().isLoading, true)

  // At 10th poll (10 * 1500ms = 15.0s >= STALLED_LOADING_MS), stalled loading converges to 'unknown'
  link.advance(1500)
  assert.equal(link.page.pending.type, 'status')
  link.reply(stuckReply)

  vent = readVent()
  assert.equal(vent.isLoading, false)
  assert.notEqual(vent.displayLabel, '加载中')
  assert.equal(vent.displayHint, '状态未知')
  assert.equal(vent.isAvailable, false, 'converged stalled slot must stay blocked from blind execution')

  // Fast 1500ms functionPending poll stops and backs off to normal STATUS_INTERVAL_MS
  assert.equal(link.page.pending, null)
  link.advance(2000)
  assert.equal(link.page.pending, null)
})

test('Full RPK capsule Single-Page and Two-Page modes scale dialScale S/M/L, isolate 18px/42px touch thresholds from standard watches, and style day/night frosted icon orbs', () => {
  const capSingleFixture = hapticsFixture(new Map([
    ['rect-two-page', 'off'],
    ['dial-text-scale', 'L'],
    ['control-trigger', 'long_press']
  ]))
  capSingleFixture.native['@app-module/system.device'] = {
    getInfo: ({ success }) => success({ screenWidth: 212, screenHeight: 520, screenShape: 'pill-shaped' })
  }
  const capSingle = start(capSingleFixture)
  assert.equal(capSingle.page.layoutProfile, 'capsule')
  capSingle.hello({ trigger: 'long_press', dialScale: 'L' })
  capSingle.reply({
    mapped: ['unlock', 'charge_port', 'li_wheel'],
    available: ['unlock', 'charge_port', 'li_wheel'],
    brand: 'LI',
    brandControls: true,
    controlDirections: { li_wheel: 'open' },
    vehicle: { totalKm: 512 },
    dial: { scale: 'L' }
  })
  assert.match(capSingle.page.dialScrollTotalScale, /range-total-capsule dial-range-total-cap-l/)
  assert.match(capSingle.page.displayRows[0].first.labelStyle, /dial-tile-label-capsule-l/)
  assert.match(capSingle.page.displayRows[1].first.labelStyle, /cap-label-4c-l/)
  assert.match(capSingle.page.displayRows[2].first.labelStyle, /cap-label-5c/)

  // Verify standard circular watch retains strict 12px hold slop and 50px pull threshold
  const roundFixture = hapticsFixture(new Map([
    ['circle-two-page', 'on'],
    ['circle-display-rev', '1'],
    ['control-trigger', 'long_press']
  ]))
  roundFixture.native['@app-module/system.device'] = {
    getInfo: ({ success }) => success({ screenWidth: 466, screenHeight: 466, screenShape: 'circle' })
  }
  const roundLink = start(roundFixture)
  roundLink.hello({ trigger: 'long_press' })
  roundLink.reply({ mapped: ['unlock', 'lock'], available: ['unlock', 'lock'], vehicle: { totalKm: 500 } })
  roundLink.page.setWatchPage(1)
  const roundCell = shellElements(roundLink, 'watchSwiper').find(n => n.classes.includes('watch-cell'))
  roundCell.events.touchstart({ touches: [{ identifier: 1, clientX: 100, clientY: 160 }] })
  assert.equal(roundLink.page.holdingAction, 'unlock')
  roundCell.events.touchmove({ touches: [{ identifier: 1, clientX: 100, clientY: 176 }] }) // 16px > 12px on watch
  assert.equal(roundLink.page.holdingAction, '', 'standard watch must preserve 12px hold slop')
  roundLink.page.startControlsPull({ touches: [{ identifier: 9, clientX: 180, clientY: 260 }] })
  roundLink.page.moveControlsPull({ touches: [{ identifier: 9, clientX: 180, clientY: 216 }] }) // 44px < 50px on watch
  assert.equal(roundLink.page.controlsPullText, '上拉刷新', 'standard watch must preserve 50px pull threshold')
})
