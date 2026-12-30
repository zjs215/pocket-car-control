const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const vm = require('node:vm')

const fixtures = JSON.parse(
  readFileSync(path.join(__dirname, '../../protocol/band-message-v1-fixtures.json'), 'utf8')
)
const manifest = require('../src/manifest.json')
const garageSource = readFileSync(path.join(__dirname, '../src/common/garage-page.js'), 'utf8')
const compiled = readFileSync(path.join(__dirname, '../build/pages/garage/index.js'), 'utf8')
  .trim().replace(/^export default /, '')

function startVelaGarage() {
  const sent = []
  const store = new Map([['circle-two-page', 'off'], ['rect-two-page', 'off']])
  const connection = {
    send(message) { sent.push(message) },
    getReadyState({ success }) { success({ status: 1 }) }
  }
  const native = {
    '@app-module/system.interconnect': { instance: () => connection },
    '@app-module/system.device': {
      getInfo({ success }) {
        success({ screenWidth: 400, screenHeight: 400, screenShape: 'rect' })
      }
    },
    '@app-module/system.storage': {
      get({ key, default: fallback = '', success }) {
        success(store.has(key) ? store.get(key) : fallback)
      },
      set({ key, value, success }) {
        store.set(key, String(value))
        if (success) success()
      },
      delete({ key, success }) {
        store.delete(key)
        if (success) success()
      }
    },
    '@app-module/system.vibrator': { vibrate() {} },
    '@app-module/system.brightness': { setKeepScreenOn() {} },
    '@app-module/system.app': { terminate() {} }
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
          children,
          id: opts.id,
          classes: evaluate(opts.classList) || [],
          text: evaluate(opts.value),
          src: evaluate(opts.src),
          style: evaluate(opts.style),
          events: opts.events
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

  function receive(msg) {
    connection.onmessage({ data: JSON.stringify(msg) })
  }

  return { page, sent, advance, receive, render: () => page.template(page) }
}

function walk(nodes) {
  return nodes.flat(Infinity).flatMap(node => [node, ...walk(node.children || [])])
}

test('Vela garage-page declares all 26 shared contract actions and Default labels', () => {
  for (const item of fixtures.actions) {
    const pattern = new RegExp(`\\['${item.id}',\\s*'${item.wearLabel}'\\]`)
    assert.equal(pattern.test(garageSource), true, `band/src/common/garage-page.js missing [${item.id}, ${item.wearLabel}]`)
  }
})

test('Vela compiled runtime honors shared BandMessage v1 hello, hybrid state, dial 5-slot % state, confirm/execute, and brand-switch config', () => {
  const link = startVelaGarage()

  // 1. Outbound hello matches contract
  const helloReq = link.sent[0].data
  assert.equal(helloReq.v, fixtures.meta.protocolVersion)
  assert.equal(helloReq.type, 'hello')
  assert.equal(helloReq.minPhoneApp, fixtures.meta.minPhoneApp)
  assert.equal(helloReq.bandApp, manifest.versionName)
  assert.equal(helloReq.screen, 'square')

  // 2. Inbound hello-reply triggers status request
  link.receive({ ...fixtures.phoneMessages.helloReply, id: helloReq.id })
  assert.equal(link.sent.at(-1).data.type, 'status')

  // 3. Inbound hybrid status reply renders canonical hero, dual energy, and 4 directional labels
  const hybridCase = fixtures.phoneMessages.statusReadyHybrid
  link.receive({ ...hybridCase.payload, id: link.sent.at(-1).data.id })
  const hybridNodes = walk([link.render()])
  assert.ok(hybridNodes.some(n => n.text === hybridCase.expected.vehicleName))
  assert.ok(hybridNodes.some(n => n.text === hybridCase.expected.heroValue))
  assert.ok(hybridNodes.some(n => n.text === hybridCase.expected.motion))
  assert.ok(hybridNodes.some(n => n.text === hybridCase.expected.electricKm + '\u00a0km'))
  assert.ok(hybridNodes.some(n => n.text === hybridCase.expected.fuelKm + '\u00a0km'))
  for (const expectedLabel of hybridCase.expected.slotLabels) {
    assert.ok(hybridNodes.some(n => n.text === expectedLabel), `missing hybrid slot label ${expectedLabel}`)
  }

  // 4. Prepare -> confirm -> execute -> execute_ack (status=dispatched) contract round-trip
  const unlockTile = hybridNodes.find(n => (n.classes || []).includes('square-tile'))
  unlockTile.events.click({})
  const prepSent = link.sent.at(-1).data
  assert.equal(prepSent.type, 'prepare')
  assert.equal(prepSent.action, 'lock')
  assert.equal(prepSent.controlDirection, 'unlock')

  link.receive({ ...fixtures.phoneMessages.prepareConfirmReply, id: prepSent.id })
  assert.equal(link.page.confirmAction, 'lock')
  assert.equal(link.page.confirmToken, fixtures.phoneMessages.prepareConfirmReply.token)
  link.page.execute()
  const execSent = link.sent.at(-1).data
  assert.equal(execSent.type, 'execute')
  assert.equal(execSent.action, 'lock')
  assert.equal(execSent.token, fixtures.phoneMessages.prepareConfirmReply.token)
  assert.equal(execSent.compactAck, true)

  link.receive({ ...fixtures.phoneMessages.executeAckDispatched, id: execSent.id })
  assert.equal(link.page.confirmToken, '')

  // 5. Inbound 5-slot dial % reply renders 5 custom/stateless slots and % hero
  if (!link.page.pending) link.page.syncStatus()
  const dialCase = fixtures.phoneMessages.statusReadyDialPct
  link.receive({ ...dialCase.payload, id: link.sent.at(-1).data.id })
  const dialNodes = walk([link.render()])
  assert.ok(dialNodes.some(n => n.text === dialCase.expected.heroValue))
  assert.ok(dialNodes.some(n => n.text === dialCase.expected.heroUnit))
  for (const expectedLabel of dialCase.expected.slotLabels) {
    assert.ok(dialNodes.some(n => n.text === expectedLabel), `missing 5-slot label ${expectedLabel}`)
  }

  // 6. Live brand-switch config push updates trigger mode and requests fresh status
  const countBeforeSwitch = link.sent.length
  link.receive(fixtures.phoneMessages.brandSwitchConfigPush)
  assert.equal(link.page.triggerMode, 'long_press')
  assert.ok(link.sent.length > countBeforeSwitch)
  assert.equal(link.sent.at(-1).data.type, 'status')
})
