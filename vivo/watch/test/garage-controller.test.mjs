import test from 'node:test'
import assert from 'node:assert/strict'
import { readPageStyles } from './helpers/page-styles.mjs'

import { buildPhoneCursorFrame, buildPhoneResetFrame, createChunkAssembler, CURSOR_DONE, packetizeMessage, TYPE_PHONE_CHUNK, TYPE_WATCH_CHUNK } from '../src/lib/frames.mjs'
import { createBleMailboxServer, RESUME_STALE_SESSION_MS } from '../src/lib/ble-server-core.mjs'
import {
  BLUEOS_HELLO_RETRY_GRACE_MS,
  BLUEOS_HELLO_TIMEOUT_MS,
  HOLD_STEPS,
  HOLD_STEP_MS,
  PREFS_STORAGE_KEY,
  SNAPSHOT_STORAGE_KEY,
  createGarageController
} from '../src/lib/garage-controller.mjs'

function createHarness(options = {}) {
  let nowMs = 10000
  let timerSeq = 1
  const timers = new Map()
  const outbound = []
  const store = new Map(Object.entries(options.initialStorage || {}))
  let hapticsCount = 0
  let keepScreenState = false
  let exitCount = 0
  let lastRender = null

  const transport = {
    resumed: 0,
    pulsed: 0,
    exited: 0,
    closed: 0,
    sendJson(obj) {
      outbound.push(JSON.parse(JSON.stringify(obj)))
      return outbound.length
    },
    resumeForeground() {
      this.resumed += 1
      return true
    },
    pulseReconnect() {
      this.pulsed += 1
      return true
    },
    prepareExit() {
      this.exited += 1
    },
    close() {
      this.closed += 1
    },
    isServiceReady() { return true },
    lastError() { return '' }
  }

  const storage = options.throwingStorage
    ? {
        get() { throw new Error('storage corrupted') },
        set() { throw new Error('storage full') }
      }
    : {
        get(key, cb) { cb(store.get(key) || '') },
        set(key, val) { store.set(key, String(val)) }
      }

  const controller = createGarageController({
    transport,
    storage,
    appVersion: options.appVersion || '',
    appVersionCode: options.appVersionCode || 0,
    deviceType: options.deviceType || 'watch-square',
    exitApp() { exitCount += 1 },
    haptics: { short() { hapticsCount += 1 } },
    brightness: { setKeepScreenOn(flag) { keepScreenState = flag } },
    onRender(state) { lastRender = state },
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

  return {
    controller,
    transport,
    outbound,
    store,
    advance,
    getRender: () => lastRender,
    getHapticsCount: () => hapticsCount,
    getKeepScreen: () => keepScreenState,
    getExitCount: () => exitCount
  }
}

for (const hidden of [false, true]) {
  test(`destroying a ${hidden ? 'hidden' : 'visible'} page cancels auto-exit`, () => {
    const h = createHarness()
    h.controller.onShow()
    h.controller.setAutoExitEnabled(true)
    if (hidden) {
      h.controller.onHide()
      h.advance(29000)
    }
    h.controller.onDestroy()
    h.advance(61000)
    assert.equal(h.getExitCount(), 0)
    assert.equal(h.transport.closed, 1)
    assert.equal(h.getKeepScreen(), false)
  })
}

test('waking the watch cancels the old deadline and the next hide starts a fresh one', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.setAutoExitEnabled(true)
  h.controller.onHide()
  h.advance(29000)
  h.controller.onShow()
  h.advance(2000)
  assert.equal(h.getExitCount(), 0)
  h.controller.onHide()
  h.advance(29999)
  assert.equal(h.getExitCount(), 0)
  h.advance(1)
  assert.equal(h.getExitCount(), 1)
})

function connectedForReplyChecks() {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  const identity = { v: 1, brand: 'GALAXY', vehicleId: 'car_1' }
  h.controller.onPhoneMessage({ ...identity, id: h.outbound.at(-1).id, type: 'hello-reply',
    protocol: 1, phoneApp: '1.0.0', features: ['confirm', 'cancel', 'refresh'] })
  h.controller.onPhoneMessage({ ...identity, id: h.outbound.at(-1).id, type: 'reply',
    status: 'ready', mapped: ['find'], available: ['find'] })
  return h
}

test('late prepare cannot re-open or execute a cancelled interaction or consume a newer request', () => {
  for (const cause of ['hide', 'timeout', 'switch', 'reset', 'another action', 'different id', 'different car', 'duplicate']) {
    const h = connectedForReplyChecks()
    h.controller.tapSlot('find')
    const prep = h.outbound.at(-1)
    assert.equal(prep.type, 'prepare')
    const reply = { v: 1, id: prep.id, type: 'reply', status: 'confirm', action: 'find',
      token: '11111111-2222-4333-8444-555555555555', confirmationRequired: false }
    if (cause === 'hide') h.controller.onHide()
    if (cause === 'timeout') h.advance(9600)
    if (cause === 'switch') h.controller.onPhoneMessage({ v: 1, type: 'config', brand: 'GALAXY', vehicleId: 'car_2' })
    if (cause === 'reset') h.controller.onSessionReset()
    if (cause === 'different id') reply.id = 'old_123'
    if (cause === 'different car') reply.vehicleId = 'car_2'
    if (cause === 'another action') reply.action = 'lock'
    if (cause === 'duplicate') h.controller.onPhoneMessage(reply)
    h.controller.onPhoneMessage(reply)
    h.controller.onPhoneMessage({ ...reply, confirmationRequired: true })
    assert.equal(h.outbound.filter(m => m.type === 'execute').length, cause === 'duplicate' ? 1 : 0, cause)
    assert.equal(h.getRender().confirmVisible, false, cause)
    if (cause === 'different id') {
      h.controller.onPhoneMessage({ ...reply, id: prep.id })
      assert.equal(h.outbound.at(-1).type, 'execute')
    }
  }
})

test('long press needs 700ms even when the progress indicator is already visible', () => {
  for (const ms of [559, 560, 699, 700]) {
    const h = connectedForReplyChecks()
    h.controller.setLongPressEnabled(true)
    h.controller.holdStart('find')
    h.advance(ms)
    h.controller.holdCancel()
    h.advance(1000)
    assert.equal(h.outbound.filter(m => m.type === 'prepare').length, ms === 700 ? 1 : 0)
  }
})

test('status loss retries only reads and stops after a bounded number of misses', () => {
  const h = connectedForReplyChecks()
  h.advance(210000)
  assert.deepEqual(h.outbound.map(m => m.type), ['hello', 'status', 'status', 'status', 'status'])
  assert.equal(h.getRender().connectionOnline, false)
  assert.equal(h.getRender().slots[0].ready, false)
  h.controller.tapSlot('find')
  assert.equal(h.outbound.at(-1).type, 'status')
  h.controller.onHide()
  h.controller.onShow()
  h.controller.onPhoneMessage({ v: 1, type: 'reply', id: h.outbound.at(-1).id, status: 'ready',
    mapped: ['find'], available: ['find'] })
  assert.equal(h.getRender().connectionOnline, true)
  assert.equal(h.getRender().slots[0].ready, true)
})

test('parking survives a cold start separately from telemetry, clears on deletion and never crosses vehicles', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  const identity = { v: 1, brand: 'GALAXY', vehicleId: 'car_1' }
  const hello = client => client.controller.onPhoneMessage({ ...identity, id: client.outbound.at(-1).id,
    type: 'hello-reply', protocol: 1, phoneApp: '1.0.0', features: ['refresh'] })
  const reply = (client, vehicle) => client.controller.onPhoneMessage({ ...identity, id: client.outbound.at(-1).id,
    type: 'reply', status: 'ready', mode: 'live', vehicle, mapped: [], available: [] })
  hello(h)
  reply(h, { updatedAt: 0, parking: { spot: 'B2 C-058', note: '3 号梯', at: 1800000000000 } })
  const record = h.store.get(SNAPSHOT_STORAGE_KEY)
  const boot = value => {
    const client = createHarness({ initialStorage: { [SNAPSHOT_STORAGE_KEY]: value } })
    client.controller.onShow()
    return client
  }
  const cold = boot(record)
  assert.equal(cold.getRender().hasVehicleData, false)
  assert.equal(cold.getRender().setupTitle, '停车 B2 C-058')
  assert.match(cold.getRender().setupHint, /\d+\/\d+ \d\d:\d\d · 3 号梯/)
  cold.controller.onConnectionChange(true)
  hello(cold)
  reply(cold, { updatedAt: 0 })
  assert.doesNotMatch(boot(cold.store.get(SNAPSHOT_STORAGE_KEY)).getRender().setupTitle, /058/)
  h.controller.onPhoneMessage({ ...identity, type: 'config', vehicleId: 'car_2' })
  assert.doesNotMatch(boot(h.store.get(SNAPSHOT_STORAGE_KEY)).getRender().setupTitle, /058/)
  const telemetry = JSON.parse(record)
  telemetry.vehicle.totalKm = 123
  telemetry.vehicle.updatedAt = 1800000001000
  assert.match(boot(JSON.stringify(telemetry)).getRender().updatedText, /^P B2 C-058/)
  delete telemetry.vehicleId
  assert.doesNotMatch(boot(JSON.stringify(telemetry)).getRender().updatedText, /058/)
})

test('isolated startup restores cached vehicle reading or survives storage failure without blocking BLE', () => {
  const cachedPayload = JSON.stringify({
    brand: 'DEEPAL_EXTERNAL',
    vehicleName: '深蓝 S07',
    vehicle: {
      totalKm: 512,
      electricKm: 185,
      electricPercent: 82,
      fuelKm: 327,
      fuelPercent: 61,
      motion: '已锁车',
      updatedLabel: '10:24',
      updatedAt: 1700000000000
    }
  })
  const h1 = createHarness({ initialStorage: { [SNAPSHOT_STORAGE_KEY]: cachedPayload } })
  h1.controller.onShow()
  assert.equal(h1.transport.resumed, 1)
  assert.equal(h1.getKeepScreen(), true)
  assert.equal(h1.getRender().vehicleName, '深蓝 S07')
  assert.equal(h1.getRender().heroValue, '512')
  assert.equal(h1.getRender().isCached, true)
  assert.equal(h1.getRender().energyItems.length, 2)
  assert.equal(h1.getRender().showCarImage, false)
  assert.equal(h1.getRender().carImage, '')
  assert.equal(h1.getRender().roundCarImage, '')
  assert.equal(h1.getRender().autoExitEnabled, false, 'autoExitEnabled must default to false on BlueOS watches')

  const h2 = createHarness({ throwingStorage: true })
  h2.controller.onShow()
  assert.equal(h2.transport.resumed, 1)
})

test('full handshake, Deepal v4 4-slot direction labels, secondary confirmation, execute, and cancel on hide', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)

  assert.equal(h.outbound.length, 1)
  assert.equal(h.outbound[0].type, 'hello')

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.6.14',
    protocol: 1,
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    haptics: true,
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  assert.equal(h.outbound.length, 2)
  assert.equal(h.outbound[1].type, 'status')

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    vehicleId: 'veh_s07',
    lockState: 'locked',
    mapped: ['lock', 'window_toggle', 'trunk', 'sentry'],
    available: ['lock', 'window_toggle', 'trunk', 'sentry'],
    controlDirections: {
      lock: 'unlock',
      trunk: 'open',
      sentry: 'close'
    },
    vehicle: {
      totalKm: 460,
      electricKm: 160,
      electricPercent: 75,
      motion: '驻车已锁',
      updatedLabel: '刚刚',
      updatedAt: 1700000100000
    }
  })

  const state = h.getRender()
  assert.equal(state.connectionOnline, true)
  assert.deepEqual(
    state.slots.map(s => s.label),
    ['解锁', '切换车窗', '开后备箱', '关哨兵']
  )
  assert.equal(state.slotRows.length, 2)
  assert.equal(state.slots[0].icon, '/common/images/lock.png')
  assert.equal(state.slots[2].icon, '/common/images/trunk.png')

  h.controller.tapSlot('trunk')
  const prepReq = h.outbound[h.outbound.length - 1]
  assert.equal(prepReq.type, 'prepare')
  assert.equal(prepReq.action, 'trunk')
  assert.equal(prepReq.vehicleId, 'veh_s07')
  assert.equal(prepReq.controlDirection, undefined, 'BandMessage v1 prepareDirections for trunk is [], phone binds trunk direction via target ticket')

  const token = '123e4567-e89b-12d3-a456-426614174000'
  h.controller.onPhoneMessage({
    v: 1,
    id: prepReq.id,
    type: 'reply',
    status: 'confirm',
    token,
    message: '请确认车周安全后开启后备箱'
  })
  assert.equal(h.getRender().confirmVisible, true)
  assert.equal(h.getRender().confirmTitle, '确认开后备箱？')
  assert.equal(h.getRender().confirmBody, '请确认车周安全后开启后备箱')
  assert.equal(h.getRender().confirmActionLabel, '开后备箱')
  assert.equal(h.getRender().confirmIcon, '/common/images/trunk.png')

  h.controller.confirmExecute()
  const execReq = h.outbound[h.outbound.length - 1]
  assert.equal(execReq.type, 'execute')
  assert.equal(execReq.action, 'trunk')
  assert.equal(execReq.vehicleId, 'veh_s07')
  assert.equal(execReq.token, token)
  assert.equal(execReq.compactAck, true)

  h.controller.onPhoneMessage({
    v: 1,
    id: execReq.id,
    type: 'execute_ack',
    status: 'triggered',
    message: '指令已发送'
  })
  assert.equal(h.getRender().confirmVisible, false)
  assert.equal(h.getRender().toastText, '指令已发送')
  assert.ok(h.getHapticsCount() >= 2)

  h.controller.tapSlot('lock')
  const lockPrep = h.outbound[h.outbound.length - 1]
  const token2 = '223e4567-e89b-12d3-a456-426614174999'
  h.controller.onPhoneMessage({
    v: 1,
    id: lockPrep.id,
    type: 'reply',
    status: 'confirm',
    token: token2,
    message: '确认解锁车辆'
  })
  assert.equal(h.getRender().confirmVisible, true)

  h.controller.onHide()
  const cancelReq = h.outbound[h.outbound.length - 1]
  assert.equal(cancelReq.type, 'cancel')
  assert.equal(cancelReq.token, token2)
  assert.equal(h.transport.exited, 1)
  assert.equal(h.transport.closed, 0, 'onHide must NOT destroy native BLE GATT server')
  assert.equal(h.getKeepScreen(), false)
})

test('syncs phone theme, two-page bandDisplay, tapActions, live config push, and ignores phone autoExitSeconds unless enabled locally on watch', () => {
  // Simulate upgrading from 0.2.0 storage where phone-v0.6.29 had poisoned autoExitEnabled: true / 10s
  const legacyPoisonedPrefs = JSON.stringify({
    twoPage: true,
    bandDisplayRevision: 1,
    autoExitEnabled: true,
    autoExitSeconds: 10
  })
  const h = createHarness({
    deviceType: 'watch-square',
    initialStorage: { [PREFS_STORAGE_KEY]: legacyPoisonedPrefs }
  })
  h.controller.onShow()
  assert.equal(h.getRender().useTwoPage, true, 'preserves user twoPage preference across 0.2.0 -> 0.2.1 upgrade')
  assert.equal(h.getRender().autoExitEnabled, false, 'discards 0.2.0 phone-poisoned 10s auto-exit flag')
  assert.equal(h.getRender().autoExitSeconds, 30)

  h.controller.onConnectionChange(true)

  // Phone-v0.6.29 replies with autoExitSeconds: 10 -> watch 0.2.1 MUST ignore it!
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.6.29',
    protocol: 1,
    brand: 'CHERY_EXTERNAL',
    brandName: '奇瑞汽车',
    haptics: true,
    trigger: 'dialog',
    autoExitSeconds: 10,
    theme: {
      themeId: 'ridge',
      mode: 'fixed',
      variant: 'night',
      dayStartMinute: 360,
      nightStartMinute: 1080
    },
    bandDisplay: { twoPage: false, revision: 2 },
    features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'compact_execute_ack']
  })

  assert.equal(h.getRender().themeArt, '/common/themes/rect/ridge-night.jpg')
  assert.equal(h.getRender().themeDay, false)
  assert.equal(h.getRender().autoExitEnabled, false, 'must ignore phone hello-reply autoExitSeconds')
  assert.equal(h.getRender().autoExitSeconds, 30)
  assert.equal(h.getRender().useTwoPage, false)

  // Status reply also carries autoExitSeconds: 10 from old phone -> still ignored
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'CHERY_EXTERNAL',
    brandName: '奇瑞汽车',
    vehicleName: '风云 T9',
    autoExitSeconds: 10,
    mapped: ['lock', 'engine', 'sunroof', 'trunk'],
    available: ['lock', 'engine', 'sunroof', 'trunk'],
    tapActions: ['trunk'],
    controlDirections: {
      lock: 'lock',
      engine: 'open',
      sunroof: 'close'
    },
    theme: {
      themeId: 'ridge',
      mode: 'fixed',
      variant: 'day',
      dayStartMinute: 360,
      nightStartMinute: 1080
    },
    vehicle: {
      totalKm: 1120,
      electricKm: 120,
      electricPercent: 88,
      fuelKm: 1000,
      fuelPercent: 90,
      motion: '车窗未关',
      updatedLabel: '22:43',
      updatedAt: 1700000200000
    }
  })

  const dayState = h.getRender()
  assert.equal(dayState.themeDay, true)
  assert.equal(dayState.themeArt, '/common/themes/rect/ridge-day.jpg')
  assert.equal(dayState.heroCompact, true)
  assert.equal(dayState.autoExitEnabled, false)
  assert.deepEqual(dayState.slots.map(s => s.label), ['上锁', '开发动机', '关天窗', '后备箱'])
  assert.equal(dayState.slots[1].icon, '/common/day-icons/lynk-engine.png')
  assert.equal(dayState.slots[2].icon, '/common/day-icons/lynk-sunroof.png')

  // Live config push switches trigger mode to long_press
  h.controller.onPhoneMessage({
    v: 1,
    type: 'config',
    trigger: 'long_press',
    haptics: true,
    autoExitSeconds: 10
  })
  assert.equal(h.getRender().longPressEnabled, true)
  assert.equal(h.getRender().autoExitEnabled, false)

  // Short tap in long_press mode prompts user to long-press
  h.controller.tapSlot('trunk')
  assert.equal(h.getRender().toastText, '请长按按钮触发车控')

  // Long-press hold completes and auto-executes upon confirm token without modal
  const beforeCount = h.outbound.length
  h.controller.holdStart('trunk')
  assert.equal(h.getRender().holdingAction, 'trunk')
  h.advance(HOLD_STEP_MS * HOLD_STEPS + 10)
  assert.equal(h.getRender().holdingAction, '')
  assert.equal(h.outbound.length, beforeCount + 1)
  const autoPrep = h.outbound[h.outbound.length - 1]
  assert.equal(autoPrep.type, 'prepare')
  assert.equal(autoPrep.action, 'trunk')

  const autoToken = '333e4567-e89b-12d3-a456-426614174111'
  h.controller.onPhoneMessage({
    v: 1,
    id: autoPrep.id,
    type: 'reply',
    status: 'confirm',
    token: autoToken
  })
  assert.equal(h.getRender().confirmVisible, false, 'long-press should execute directly without modal')
  const autoExec = h.outbound[h.outbound.length - 1]
  assert.equal(autoExec.type, 'execute')
  assert.equal(autoExec.token, autoToken)

  // Session reset re-sends hello cleanly
  h.controller.onSessionReset()
  assert.equal(h.outbound[h.outbound.length - 1].type, 'hello')

  // Screen off for 120s with default autoExitEnabled === false MUST NOT exit the app!
  h.controller.onHide()
  h.advance(120000)
  assert.equal(h.getExitCount(), 0, 'watch must stay alive in background with GATT service intact')

  // Only when user explicitly turns on local watch Settings auto-exit does it exit after 30s hidden
  h.controller.onShow()
  h.controller.setAutoExitEnabled(true)
  assert.equal(h.getRender().autoExitEnabled, true)
  h.controller.onHide()
  h.advance(29000)
  assert.equal(h.getExitCount(), 0)
  h.advance(1500)
  assert.equal(h.getExitCount(), 1)
})

test('hello handshake reports bandApp version from manifest and exposes dynamic settings versionText', () => {
  const h = createHarness({ appVersion: '0.6.17', appVersionCode: 141 })
  h.controller.onShow()
  assert.equal(h.getRender().versionText, '腕上车控 0.6.17（#141） · 蓝河 BLE')

  h.controller.onConnectionChange(true)
  assert.equal(h.outbound.length, 1)
  assert.equal(h.outbound[0].type, 'hello')
  assert.equal(h.outbound[0].bandApp, '0.6.17')
  assert.equal(h.outbound[0].minPhoneApp, '0.1.14')
})

test('screen-off disconnect over shared vivo Health BLE link self-heals and re-handshakes on screen-on re-entry', () => {
  let nowMs = 50000
  let timerSeq = 1
  const timers = new Map()
  let advertiseCount = 0
  let readCb = null
  let writeCb = null
  let lastResp = null
  let lastState = null

  const ble = {
    BLE: {
      createGattServer() {
        return {
          addService() { return true },
          removeService() {},
          startAdvertising() { advertiseCount += 1 },
          stopAdvertising() {},
          subscribeCharacteristicRead(o) { readCb = o.callback },
          unsubscribeCharacteristicRead() { readCb = null },
          subscribeCharacteristicWrite(o) { writeCb = o.callback },
          unsubscribeCharacteristicWrite() { writeCb = null },
          subscribeConnectStateChange() {},
          unsubscribeConnectStateChange() {},
          sendResponse(r) { lastResp = r },
          close() {}
        }
      }
    }
  }

  function schedule(fn, ms) {
    const id = timerSeq++
    timers.set(id, { due: nowMs + ms, fn })
    return id
  }
  function cancelSchedule(id) {
    timers.delete(id)
  }
  function flushAsync() {
    while (true) {
      let pick = null
      let best = Infinity
      for (const [id, item] of timers.entries()) {
        if (item.due <= nowMs && item.due < best) {
          best = item.due
          pick = id
        }
      }
      if (pick === null) break
      const task = timers.get(pick)
      timers.delete(pick)
      task.fn()
    }
  }

  let controller = null
  const server = createBleMailboxServer({
    ble,
    schedule,
    cancelSchedule,
    now: () => nowMs,
    hooks: {
      onMessage(t) { controller.onPhoneMessage(t) },
      onConnectionChange(online) { controller.onConnectionChange(online) },
      onSessionReset() { controller.onSessionReset() }
    }
  })
  controller = createGarageController({
    transport: server,
    schedule,
    cancelSchedule,
    now: () => nowMs,
    onRender(s) { lastState = s }
  })

  function phoneWriteFrame(u8) {
    const copy = new Uint8Array(u8)
    writeCb({
      deviceId: 'AA:BB:CC:DD:EE:FF',
      transId: 1,
      offset: 0,
      needRsp: true,
      value: copy.buffer,
      characteristicUuid: 'c7a45201-6b3e-4d91-a812-5f0e9c3d4b10',
      serviceUuid: 'c7a45200-6b3e-4d91-a812-5f0e9c3d4b10'
    })
  }

  function phoneReadMessage() {
    const rx = createChunkAssembler(TYPE_WATCH_CHUNK)
    while (true) {
      lastResp = null
      readCb({
        deviceId: 'AA:BB:CC:DD:EE:FF',
        transId: 2,
        offset: 0,
        characteristicUuid: 'c7a45201-6b3e-4d91-a812-5f0e9c3d4b10',
        serviceUuid: 'c7a45200-6b3e-4d91-a812-5f0e9c3d4b10'
      })
      const step = rx.accept(new Uint8Array(lastResp.value))
      if (step.status === 'partial') {
        phoneWriteFrame(buildPhoneCursorFrame(step.msgId, step.nextIndex))
      } else if (step.status === 'complete') {
        phoneWriteFrame(buildPhoneCursorFrame(step.msgId, CURSOR_DONE))
        return JSON.parse(step.text)
      } else {
        return null
      }
    }
  }

  server.start()
  controller.onShow()
  phoneWriteFrame(buildPhoneResetFrame())
  const hello1 = phoneReadMessage()
  assert.equal(hello1.type, 'hello')
  for (const chunk of packetizeMessage(TYPE_PHONE_CHUNK, 1, JSON.stringify({
    v: 1,
    id: hello1.id,
    type: 'hello-reply',
    phoneApp: '0.7.6',
    protocol: 1,
    brand: 'SVW_EXTERNAL',
    brandName: '上汽大众',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  }))) {
    phoneWriteFrame(chunk)
  }
  flushAsync()
  const status1 = phoneReadMessage()
  assert.equal(status1.type, 'status')
  assert.equal(lastState.connectionOnline, true)

  // Simulate watch screen-off for 20s where BlueOS froze timers and phone detached without state=0
  controller.onHide()
  nowMs += RESUME_STALE_SESSION_MS + 10000
  const advBeforeShow = advertiseCount

  // User wakes screen and re-enters watch app
  controller.onShow()
  assert.equal(lastState.connectionOnline, false, 'stale connection must reset cleanly on re-entry')
  assert.equal(advertiseCount, advBeforeShow + 1, 'watch must re-advertise immediately on re-entry')

  // Phone auto-reconnects over BLE GATT -> watch automatically completes fresh hello + status handshake
  phoneWriteFrame(buildPhoneResetFrame())
  const hello2 = phoneReadMessage()
  assert.equal(hello2.type, 'hello')
  for (const chunk of packetizeMessage(TYPE_PHONE_CHUNK, 2, JSON.stringify({
    v: 1,
    id: hello2.id,
    type: 'hello-reply',
    phoneApp: '0.7.6',
    protocol: 1,
    brand: 'SVW_EXTERNAL',
    brandName: '上汽大众',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  }))) {
    phoneWriteFrame(chunk)
  }
  flushAsync()
  assert.equal(lastState.connectionOnline, true)
  assert.equal(phoneReadMessage().type, 'status')
  controller.onDestroy()
})

test('dial customization supports all-brand 4-char labels, 5 slots, car-image off, and % hero on BlueOS', () => {
  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.7.6',
    brand: 'ZEEKR',
    brandName: '极氪'
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'ZEEKR',
    brandName: '极氪',
    vehicleName: '极氪 7X',
    dial: { rev: 1, car: 'off', scale: 'L', hero: 'elec_pct', evKm: 560, bars: false, title: false, meta: 'min', slots: 5 },
    mapped: ['trunk', 'climate', 'lock', 'find', 'sentry'],
    available: ['trunk', 'climate', 'lock', 'find', 'sentry'],
    controlDirections: { climate: 'open', lock: 'unlock', sentry: 'open' },
    controlLabels: { trunk: '电动尾门', climate: '极速降温' },
    vehicle: { electricPercent: 91, motion: '已驻车', updatedLabel: '刚刚', updatedAt: 1700000500000 }
  })
  const view = h.getRender()
  assert.equal(view.showCarImage, false)
  assert.equal(view.showTitle, false)
  assert.equal(view.textScale, 'L')
  assert.equal(view.heroValue, '91')
  assert.equal(view.heroUnit, '%')
  assert.equal(view.energyItems.length, 0)
  assert.equal(view.motion, '')
  assert.equal(view.slots.length, 5)
  assert.equal(view.slots[0].label, '电动尾门')
  assert.equal(view.slots[1].label, '极速降温')
})

test('BlueOS pure-numeric dashboard eliminates cartoon silhouettes while preserving S/M/L textScale', () => {
  const h = createHarness({ deviceType: 'watch-square' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.7.7',
    brand: 'ZEEKR',
    brandName: '极氪'
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'ZEEKR',
    brandName: '极氪',
    vehicleName: '极氪 001',
    dial: { rev: 3, car: 'auto', scale: 'S', hero: 'auto', bars: true, title: true, meta: 'full' },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 650, electricPercent: 85, motion: '已驻车', updatedLabel: '刚刚', updatedAt: 1700000600000 }
  })
  const view = h.getRender()
  assert.equal(view.showCarImage, false)
  assert.equal(view.textScale, 'S')
  assert.equal(view.carImage, '')
  assert.equal(view.roundCarImage, '')
})

test('proactive brand-switch config push clears stale old-brand slots/confirmation and immediately requests new brand status on BlueOS', () => {
  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.7.7',
    brand: 'ZEEKR',
    brandName: '极氪',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'ZEEKR',
    brandName: '极氪',
    vehicleName: '极氪 007GT',
    dial: { rev: 0 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 512, electricPercent: 84, updatedLabel: '刚刚', updatedAt: 1700000700000 }
  })

  // Open confirmation overlay on old brand ZEEKR
  h.controller.tapSlot('lock')
  const prep1 = h.outbound.at(-1)
  assert.equal(prep1.type, 'prepare')
  assert.equal(prep1.brand, 'ZEEKR')
  h.controller.onPhoneMessage({
    v: 1,
    id: prep1.id,
    type: 'reply',
    status: 'confirm',
    brand: 'ZEEKR',
    action: 'lock',
    token: 'b'.repeat(36),
    message: '解锁'
  })
  assert.equal(h.getRender().confirmVisible, true)

  // Phone pushes real-time config switching to DEEPAL (even with dial rev=0)
  const beforeLen = h.outbound.length
  h.controller.onPhoneMessage({
    v: 1,
    id: 'cfg_deepal',
    type: 'config',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    trigger: 'dialog',
    haptics: true,
    dial: { rev: 0 }
  })
  const interim = h.getRender()
  assert.equal(interim.confirmVisible, false)
  assert.equal(interim.slots.length, 0)
  assert.equal(interim.emptyText, '正在同步深蓝汽车车况…')
  assert.equal(h.outbound.length, beforeLen + 1)
  assert.equal(h.outbound.at(-1).type, 'status')

  // Phone replies with DEEPAL state; next prepare carries brand: DEEPAL
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    mapped: ['lock', 'find', 'climate', 'window_toggle'],
    available: ['lock', 'find', 'climate', 'window_toggle'],
    tapActions: ['window_toggle'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { electricKm: 434, electricPercent: 96, updatedLabel: '11:37', updatedAt: 1700000710000 }
  })
  h.controller.tapSlot('lock')
  assert.equal(h.outbound.at(-1).type, 'prepare')
  assert.equal(h.outbound.at(-1).brand, 'DEEPAL')
})

test('deduplicates unchanged Flash snapshot/prefs writes and avoids redundant storage reads on repeated onShow', () => {
  let getCalls = 0
  let setCalls = 0
  const store = new Map()
  const outbound = []
  let lastRender = null
  const controller = createGarageController({
    transport: {
      sendJson(obj) { outbound.push(obj); return outbound.length },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    storage: {
      get(key, cb) { getCalls += 1; cb(store.get(key) || '') },
      set(key, val) { setCalls += 1; store.set(key, String(val)) }
    },
    onRender(s) { lastRender = s },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 20000
  })

  controller.onShow()
  assert.equal(getCalls, 2, 'first onShow loads prefs + snapshot once')
  controller.onHide()
  controller.onShow()
  assert.equal(getCalls, 2, 'subsequent onShow must not re-read storage redundantly')

  controller.onConnectionChange(true)
  controller.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.7.9',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  const setsAfterHello = setCalls
  const replyPayload = {
    v: 1,
    id: outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 500, electricPercent: 80, motion: '已锁车', updatedLabel: '10:00', updatedAt: 1700000000000 }
  }
  controller.onPhoneMessage(replyPayload)
  assert.equal(setCalls, setsAfterHello + 1, 'first vehicle reading persists snapshot once')
  controller.onPhoneMessage(replyPayload)
  assert.equal(setCalls, setsAfterHello + 1, 'identical vehicle reading must NOT rewrite Flash')
  assert.equal(lastRender.heroValue, '500')
})

test('dial.settings toggle updates showSettings, closes open settings when hidden, and keeps photoMotionDotColor bright on day theme', () => {
  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.8.2',
    brand: 'GALAXY',
    brandName: '吉利银河',
    features: ['confirm', 'cancel', 'refresh']
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'GALAXY',
    theme: { themeId: 'sky', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 },
    dial: { rev: 1, settings: true },
    mapped: ['lock'],
    available: ['lock'],
    vehicle: { totalKm: 1311, electricPercent: 60, fuelKm: 1260, motion: '已驻车', updatedAt: 1700000000000 }
  })
  assert.equal(h.getRender().showSettings, true)
  assert.equal(h.getRender().themeDay, true)
  assert.notEqual(h.getRender().photoMotionDotColor, h.getRender().motionDotColor)

  h.controller.openSettings()
  assert.equal(h.getRender().settingsOpen, true)

  h.controller.onPhoneMessage({
    v: 1,
    id: 'cfg_no_settings',
    type: 'config',
    trigger: 'dialog',
    haptics: true,
    dial: { rev: 2, settings: false }
  })
  assert.equal(h.getRender().showSettings, false)
  assert.equal(h.getRender().settingsOpen, false)
})

test('wear-session-core skips redundant savePrefs when incoming remote theme matches current phoneTheme', async () => {
  const { createWearGarageSession } = await import('../src/lib/wear-session-core.mjs')
  const { CLASSIC_THEME, readThemeConfig, groupSlotRows, resolveActionIcon } = await import('../src/lib/appearance.mjs')
  let savePrefsCalls = 0
  const outbound = []
  const session = createWearGarageSession({
    view: { slotRows: [], confirmVisible: false, settingsOpen: false, themeEditorOpen: false, themeDay: true },
    classicTheme: CLASSIC_THEME,
    readThemeConfig,
    groupSlotRows,
    resolveActionIcon,
    isTransportOnline: () => true,
    sendWirePayload: (payload) => outbound.push(typeof payload === 'string' ? JSON.parse(payload) : payload),
    onSavePrefs: () => { savePrefsCalls++ },
    schedule: () => 1,
    cancelSchedule: () => {},
    now: () => 10000
  })
  session.enterForeground()
  session.requestHello()

  const skyDay = { themeId: 'sky', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }
  session.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.8.7',
    brand: 'QIYUAN',
    brandName: '长安启源',
    haptics: true,
    trigger: 'dialog',
    theme: skyDay,
    bandDisplay: { twoPage: false, revision: 0 },
    features: ['confirm', 'cancel', 'refresh', 'theme_config_v1', 'band_display']
  })
  assert.equal(savePrefsCalls, 1, 'initial sky theme persists prefs once')

  // Repeated config/status reply with identical theme must NOT trigger onSavePrefs()
  session.onPhoneMessage({
    v: 1,
    id: 'cfg_repeat_theme',
    type: 'config',
    haptics: true,
    trigger: 'dialog',
    theme: Object.assign({}, skyDay)
  })
  assert.equal(savePrefsCalls, 1, 'unchanged phoneTheme must not trigger savePrefs()')

  // Changing theme variant persists once
  session.onPhoneMessage({
    v: 1,
    id: 'cfg_night_theme',
    type: 'config',
    haptics: true,
    trigger: 'dialog',
    theme: Object.assign({}, skyDay, { variant: 'night' })
  })
  assert.equal(savePrefsCalls, 2, 'changed phoneTheme persists once')
})

test('BlueOS controller distinguishes first-open setup card, connected unconfigured open_phone action, and cached offline reading', () => {
  const outbound = []
  const renders = []
  const store = new Map()
  const ctrl = createGarageController({
    appVersion: '0.7.8',
    appVersionCode: 10,
    deviceType: 'watch-square',
    transport: {
      sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    storage: {
      get(k, cb) { cb(store.get(k) || '') },
      set(k, v) { store.set(k, String(v)) }
    },
    onRender(s) { renders.push(s) }
  })

  ctrl.onShow()
  let cur = renders.at(-1)
  assert.equal(cur.needsSetupCard, true)
  assert.equal(cur.setupTitle, '待连接手机端')

  ctrl.onConnectionChange(true)
  ctrl.onPhoneMessage({
    v: 1,
    id: outbound.at(-1).id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.9.3',
    brand: 'ZEEKR',
    brandName: '极氪',
    features: ['confirm', 'cancel', 'refresh', 'band_display', 'compact_execute_ack', 'open_phone']
  })
  // Status reply with no bound car widget / reading yet
  ctrl.onPhoneMessage({
    v: 1,
    id: outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    brand: 'ZEEKR',
    brandName: '极氪',
    mapped: [],
    available: [],
    vehicle: {}
  })
  cur = renders.at(-1)
  assert.equal(cur.needsSetupCard, true)
  assert.equal(cur.canOpenPhoneSetup, true)
  assert.equal(cur.setupTitle, '手机已连接 · 待绑车')
  assert.equal(cur.setupActionLabel, '在手机上打开')

  ctrl.tapEmptySetup()
  assert.equal(outbound.at(-1).type, 'open_phone')
  ctrl.onPhoneMessage({
    v: 1,
    id: outbound.at(-1).id,
    type: 'reply',
    status: 'notified',
    message: '已向手机发送通知，点开即可绑定极氪组件',
    brand: 'ZEEKR',
    brandName: '极氪',
    mapped: [],
    available: [],
    vehicle: {}
  })
  assert.equal(renders.at(-1).toastText, '已向手机发送通知，点开即可绑定极氪组件')

  // Once real vehicle reading arrives and watch later disconnects, cached dashboard stays visible (needsSetupCard=false)
  ctrl.onPhoneMessage({
    v: 1,
    id: 'status_later',
    type: 'reply',
    status: 'ready',
    brand: 'ZEEKR',
    brandName: '极氪',
    vehicleName: '极氪 007',
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 486, updatedAt: 1700001200000, updatedLabel: '14:00' }
  })
  ctrl.onConnectionChange(false)
  cur = renders.at(-1)
  assert.equal(cur.needsSetupCard, false)
  assert.equal(cur.heroValue, '486')
  assert.equal(cur.connectionText, '离线缓存')
  ctrl.onDestroy()
})

test('charging ETA phrases use purple motion dot and survive minimal dial meta while finished does not', () => {
  const outbound = []
  const renders = []
  const store = new Map()
  const ctrl = createGarageController({
    appVersion: '0.9.0',
    appVersionCode: 10,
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
      get(k, cb) { cb(store.get(k) || '') },
      set(k, v) { store.set(k, String(v)) }
    },
    onRender(s) { renders.push(s) }
  })
  ctrl.onShow()
  ctrl.onConnectionChange(true)
  ctrl.onPhoneMessage({
    v: 1,
    id: outbound.at(-1).id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.10.1',
    brand: 'BYD',
    brandName: '比亚迪',
    features: ['confirm', 'cancel', 'refresh', 'dial_v1']
  })
  ctrl.onPhoneMessage({
    v: 1,
    type: 'config',
    confirmationMode: 'long_press',
    switchStateCheck: true,
    dial: { rev: 1, meta: 'min', car: 'auto', settings: true, slots: ['lock'] }
  })
  ctrl.onPhoneMessage({
    v: 1,
    id: 'chg_eta',
    type: 'reply',
    status: 'ready',
    brand: 'BYD',
    brandName: '比亚迪',
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 410, electricPercent: 78, motion: '预计01小时25分钟充满', updatedAt: 1700001200000, updatedLabel: '20:10' }
  })
  assert.equal(renders.at(-1).motionDotColor, '#c7a7ff')
  assert.equal(renders.at(-1).motion, '预计01小时25分钟充满')

  ctrl.onPhoneMessage({
    v: 1,
    id: 'chg_done',
    type: 'reply',
    status: 'ready',
    brand: 'BYD',
    brandName: '比亚迪',
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'lock' },
    vehicle: { totalKm: 510, electricPercent: 100, motion: '已充满', updatedAt: 1700001260000, updatedLabel: '20:11' }
  })
  assert.equal(renders.at(-1).motionDotColor, '#8999a6')
  ctrl.onDestroy()
})

test('multi-vehicle garage picker, transition control lock, two-wheel fuel bar suppression, and Tier-3 switch confirmation work end-to-end', () => {
  const h = createHarness({ appVersion: '0.9.0', appVersionCode: 10 })
  h.controller.onShow()
  h.controller.onConnectionChange(true)

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.10.2',
    protocol: 1,
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_s07',
    vehicleType: 'car',
    features: ['confirm', 'cancel', 'refresh', 'band_display', 'compact_execute_ack', 'switch_vehicle']
  })

  // 1. Single-vehicle status reply -> zero multi-car UI clutter
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_s07',
    vehicleType: 'car',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    vehicle: { totalKm: 480, electricKm: 180, electricPercent: 80, fuelKm: 300, fuelPercent: 60, updatedAt: 1700002000000 }
  })
  assert.equal(h.getRender().canSwitchVehicles, false)
  assert.equal(h.getRender().vehicleTitleDisplay, '深蓝 S07')
  assert.equal(h.controller.openVehiclePicker(), false)

  // 2. Multi-vehicle status reply (4-wheel car + 2-wheel Ninebot scooter + twin Deepal)
  h.controller.onPhoneMessage({
    v: 1,
    id: 'st_multi',
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_s07',
    vehicleType: 'car',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    vehicles: [
      { id: 'veh_s07', name: '深蓝 S07', type: 'car', metric: '480 km' },
      { id: 'veh_ninebot', name: '九号 M95c', type: 'two_wheel', metric: '68 km' },
      { id: 'veh_s07_twin', name: '家里 S07', type: 'car', metric: '410 km', guard: 'tier3_confirm' }
    ],
    vehicle: { totalKm: 480, electricKm: 180, electricPercent: 80, fuelKm: 300, fuelPercent: 60, updatedAt: 1700002000000 }
  })

  let st = h.getRender()
  assert.equal(st.canSwitchVehicles, true)
  assert.equal(st.vehicleTitleDisplay, '深蓝 S07 ▾')
  assert.equal(st.vehicleSwitchSummary, '深蓝 S07（共 3 辆）')
  assert.equal(st.vehicles.length, 3)
  assert.equal(st.vehicles[0].active, true)
  assert.equal(st.vehicles[1].subtitle, '两轮 · 68 km')
  assert.equal(st.vehicles[2].subtitle, '四轮 · 410 km · 待确认车型')

  // Opening settings & switching to vehicle picker closes settings cleanly
  h.controller.openSettings()
  assert.equal(h.getRender().settingsOpen, true)
  assert.equal(h.controller.openVehiclePicker(), true)
  assert.equal(h.getRender().vehiclePickerOpen, true)
  assert.equal(h.getRender().settingsOpen, false)

  // Selecting current active vehicle closes picker without wire traffic
  const beforeNoop = h.outbound.length
  assert.equal(h.controller.selectVehicle('veh_s07'), false)
  assert.equal(h.getRender().vehiclePickerOpen, false)
  assert.equal(h.outbound.length, beforeNoop)

  // 3. Switch to two-wheel scooter -> transition lock blocks control dispatch & absorbs mid-switch config push
  h.controller.openVehiclePicker()
  assert.equal(h.controller.selectVehicle('veh_ninebot'), true)
  const switchReq = h.outbound.at(-1)
  assert.equal(switchReq.type, 'switch_vehicle')
  assert.equal(switchReq.vehicleId, 'veh_ninebot')
  assert.equal(h.getRender().switchingVehicleId, 'veh_ninebot')
  assert.equal(h.getRender().slots[0].ready, false)
  assert.equal(h.getRender().slots[0].hint, '切换中')

  const countDuringLock = h.outbound.length
  h.controller.tapSlot('lock')
  assert.equal(h.outbound.length, countDuringLock, 'must block control prepare during vehicle switch')
  assert.equal(h.getRender().toastText, '正在切换车辆，请稍候')

  // Phone switchToVehicle broadcasts config push right before switch_vehicle reply
  h.controller.onPhoneMessage({
    v: 1,
    type: 'config',
    brand: 'NINEBOT',
    brandName: '九号出行',
    vehicleId: 'veh_ninebot',
    vehicleType: 'two_wheel'
  })
  assert.equal(h.outbound.length, countDuringLock, 'mid-switch config push must not emit redundant status')

  h.controller.onPhoneMessage({
    v: 1,
    id: switchReq.id,
    type: 'reply',
    status: 'ready',
    message: '已切换至九号 M95c',
    brand: 'NINEBOT',
    brandName: '九号出行',
    vehicleId: 'veh_ninebot',
    vehicleType: 'two_wheel',
    vehicleName: '九号 M95c',
    mapped: ['lock', 'trunk'],
    available: ['lock', 'trunk'],
    vehicles: [
      { id: 'veh_s07', name: '深蓝 S07', type: 'car', metric: '480 km' },
      { id: 'veh_ninebot', name: '九号 M95c', type: 'two_wheel', metric: '68 km' },
      { id: 'veh_s07_twin', name: '家里 S07', type: 'car', metric: '410 km', guard: 'tier3_confirm' }
    ],
    vehicle: {
      electricKm: 68,
      electricPercent: 86,
      fuelKm: 999,
      fuelPercent: 50,
      motion: '已设防',
      updatedAt: 1700002050000,
      updatedLabel: '刚刚'
    }
  })

  st = h.getRender()
  assert.equal(st.switchingVehicleId, '')
  assert.equal(st.vehicleId, 'veh_ninebot')
  assert.equal(st.vehicleType, 'two_wheel')
  assert.equal(st.toastText, '已切换至九号 M95c')
  assert.equal(st.energyItems.length, 1, 'two_wheel vehicle must never render fuel energy bar')
  assert.equal(st.energyItems[0].id, 'electric')

  // 4. Long-press quick cycle advances to Tier-3 twin vehicle and enforces confirm_vehicle_switch
  assert.equal(h.controller.cycleNextVehicle(), true)
  const cycleReq = h.outbound.at(-1)
  assert.equal(cycleReq.type, 'switch_vehicle')
  assert.equal(cycleReq.vehicleId, 'veh_s07_twin')

  h.controller.onPhoneMessage({
    v: 1,
    id: cycleReq.id,
    type: 'reply',
    status: 'ready',
    message: '已切换至家里 S07',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_s07_twin',
    vehicleType: 'car',
    vehicleGuard: 'tier3_confirm',
    vehicleName: '家里 S07',
    mapped: ['lock'],
    available: [],
    controlNotice: '请在官方 App 确认当前车辆后解除锁定',
    vehicles: [
      { id: 'veh_s07', name: '深蓝 S07', type: 'car', metric: '480 km' },
      { id: 'veh_ninebot', name: '九号 M95c', type: 'two_wheel', metric: '68 km' },
      { id: 'veh_s07_twin', name: '家里 S07', type: 'car', metric: '410 km', guard: 'tier3_confirm' }
    ],
    vehicle: { totalKm: 410, electricPercent: 72, updatedAt: 1700002080000, updatedLabel: '12:00' }
  })

  assert.equal(h.getRender().vehicleGuard, 'tier3_confirm')
  assert.equal(h.getRender().slots[0].hint, '点此确认车型')

  // Tapping locked control slot opens Tier-3 vehicle confirmation overlay
  h.controller.tapSlot('lock')
  assert.equal(h.getRender().confirmVisible, true)
  assert.equal(h.getRender().confirmActionLabel, '确认当前车型')

  h.controller.confirmExecute()
  const cfmReq = h.outbound.at(-1)
  assert.equal(cfmReq.type, 'confirm_vehicle_switch')
  assert.equal(cfmReq.vehicleId, 'veh_s07_twin')

  h.controller.onPhoneMessage({
    v: 1,
    id: cfmReq.id,
    type: 'reply',
    status: 'ready',
    message: '已确认切换至家里 S07',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_s07_twin',
    vehicleType: 'car',
    vehicleName: '家里 S07',
    mapped: ['lock'],
    available: ['lock'],
    vehicles: [
      { id: 'veh_s07', name: '深蓝 S07', type: 'car', metric: '480 km' },
      { id: 'veh_ninebot', name: '九号 M95c', type: 'two_wheel', metric: '68 km' },
      { id: 'veh_s07_twin', name: '家里 S07', type: 'car', metric: '410 km' }
    ],
    vehicle: { totalKm: 410, electricPercent: 72, updatedAt: 1700002090000, updatedLabel: '刚刚' }
  })
  assert.equal(h.getRender().confirmVisible, false)
  assert.equal(h.getRender().vehicleGuard, '')
  assert.equal(h.getRender().slots[0].ready, true)
})

test('BlueOS skips confirm overlay when confirmationRequired === false (unless phoneConfirmation === true) and shows auth-disable hint on short titles', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.10.4',
    protocol: 1,
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    mapped: ['lock', 'find', 'climate'],
    available: ['lock', 'find', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700003000000, updatedLabel: '刚刚' }
  })

  // 1. confirmationRequired === false && !phoneConfirmation -> auto-sends execute without modal
  h.controller.tapSlot('find')
  const findPrep = h.outbound.at(-1)
  assert.equal(findPrep.type, 'prepare')
  assert.equal(findPrep.action, 'find')
  const directToken = '11111111-2222-4333-8444-555555555555'
  h.controller.onPhoneMessage({
    v: 1,
    id: findPrep.id,
    type: 'reply',
    status: 'confirm',
    action: 'find',
    token: directToken,
    message: '寻车',
    confirmationRequired: false
  })
  assert.equal(h.getRender().confirmVisible, false)
  assert.equal(h.outbound.at(-1).type, 'execute')
  assert.equal(h.outbound.at(-1).action, 'find')
  assert.equal(h.outbound.at(-1).token, directToken)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'execute_ack',
    status: 'dispatched',
    message: '已发送「寻车」'
  })

  // 2. Short title ("开启空调") upgrades confirmBody to phone auth-disable hint
  h.controller.tapSlot('climate')
  const climatePrep = h.outbound.at(-1)
  const climateToken = '22222222-3333-4444-8555-666666666666'
  h.controller.onPhoneMessage({
    v: 1,
    id: climatePrep.id,
    type: 'reply',
    status: 'confirm',
    action: 'climate',
    token: climateToken,
    message: '开启空调',
    confirmationRequired: true
  })
  assert.equal(h.getRender().confirmVisible, true)
  assert.equal(h.getRender().confirmTitle, '确认开空调？')
  assert.equal(h.getRender().confirmBody, '可在手机「车控授权 → 授权确认」关闭二次确认')
  h.controller.dismissConfirm()

  // 3. phoneConfirmation === true preserves confirmation gate even when confirmationRequired === false
  h.controller.tapSlot('lock')
  const lockPrep = h.outbound.at(-1)
  const gatedToken = '33333333-4444-4555-8666-777777777777'
  h.controller.onPhoneMessage({
    v: 1,
    id: lockPrep.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token: gatedToken,
    message: '解锁',
    phoneConfirmation: true,
    confirmationRequired: false
  })
  assert.equal(h.getRender().confirmVisible, true, 'phoneConfirmation === true must preserve confirmation gate')
  assert.equal(h.outbound.at(-1).type, 'prepare')
  h.controller.dismissConfirm()
  h.controller.onHide()
})

test('tapping setup refresh while offline triggers pulseReconnect wakeup advertisement and records diagnostic', () => {
  const h = createHarness()
  h.controller.onShow()
  assert.equal(h.transport.resumed, 1)
  assert.equal(h.transport.pulsed, 0)

  h.controller.tapEmptySetup()
  assert.equal(h.transport.pulsed, 1)
  assert.ok(h.getRender().diagnosticLines.some(line => line.includes('已发送蓝牙唤醒广播')))
  assert.ok(h.getRender().toastText.includes('连接蓝河手表'))
})

test('BlueOS left-swipe and single-page vertical swipe open pre-focused garage drawer, jump to settings under hidden gear, and obey 35% hold lock', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '1.0.0',
    protocol: 1,
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle', 'confirm_vehicle_switch']
  })

  // Single-vehicle + hidden settings gear: left-swipe opens Settings directly and survives background status poll
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_1',
    vehicleName: '深蓝 S07',
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700005000000, updatedLabel: '刚刚' }
  })
  assert.equal(h.getRender().showSettings, false)
  assert.equal(h.controller.handleHomeLeftSwipe(), true)
  assert.equal(h.getRender().settingsOpen, true)
  // Background status poll with dial.settings=false must not auto-close gesture-opened Settings
  h.controller.onPhoneMessage({
    v: 1,
    id: 'poll_1',
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_1',
    vehicleName: '深蓝 S07',
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700005005000, updatedLabel: '刚刚' }
  })
  assert.equal(h.getRender().settingsOpen, true)
  h.controller.closeSettings()
  assert.equal(h.getRender().settingsOpen, false)

  // Multi-vehicle: left-swipe opens pre-focused drawer (+1), stepPickerFocus cycles, openSettingsFromPicker enters Settings
  const fleet = [
    { id: 'veh_1', name: '深蓝 S07', type: 'car', metric: '480 km' },
    { id: 'veh_2', name: '九号 M95c', type: 'two_wheel', metric: '68 km' },
    { id: 'veh_3', name: '小米 SU7', type: 'car', metric: '660 km' }
  ]
  h.controller.onPhoneMessage({
    v: 1,
    id: 'poll_2',
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_1',
    vehicleName: '深蓝 S07',
    vehicles: fleet,
    dial: { rev: 1, settings: false },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700005010000, updatedLabel: '刚刚' }
  })
  assert.equal(h.controller.handleHomeLeftSwipe(), true)
  assert.equal(h.getRender().vehiclePickerOpen, true)
  assert.equal(h.getRender().pickerFocusId, 'veh_2')
  assert.equal(h.getRender().vehicles[1].focused, true)
  assert.equal(h.controller.stepPickerFocus(1), true)
  assert.equal(h.getRender().pickerFocusId, 'veh_3')
  assert.equal(h.getRender().vehicles[2].focused, true)
  assert.equal(h.controller.openSettingsFromPicker(), true)
  assert.equal(h.getRender().vehiclePickerOpen, false)
  assert.equal(h.getRender().settingsOpen, true)
  h.controller.closeSettings()

  // Single-page vertical swipe: disabled in two-page mode, enabled in single-page mode (up=+1, down=-1)
  h.controller.setTwoPageEnabled(true)
  assert.equal(h.controller.handleSinglePageVerticalSwipe('up'), false)
  h.controller.setTwoPageEnabled(false)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_1',
    vehicleName: '深蓝 S07',
    vehicles: fleet,
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700005015000, updatedLabel: '刚刚' }
  })
  assert.equal(h.controller.handleSinglePageVerticalSwipe('down'), true)
  assert.equal(h.getRender().pickerFocusId, 'veh_3')
  h.controller.closeVehiclePicker()
  assert.equal(h.getRender().vehiclePickerOpen, false)

  // Hold-lock gate: >= 35% blocks gesture; < 35% cancels hold and opens drawer
  h.controller.setLongPressEnabled(true)
  h.controller.holdStart('lock')
  h.advance(300)
  assert.ok(h.getRender().holdProgress >= 35)
  assert.equal(h.controller.handleHomeLeftSwipe(), false)
  assert.equal(h.getRender().vehiclePickerOpen, false)
  h.controller.holdCancel()

  h.controller.holdStart('lock')
  h.advance(40)
  assert.ok(h.getRender().holdProgress < 35)
  assert.equal(h.controller.handleHomeLeftSwipe(), true)
  assert.equal(h.getRender().holdingAction, '')
  assert.equal(h.getRender().vehiclePickerOpen, true)
})

test('lockedQueueRemainingMs status sync clears or extends waitingUnlockCancelable and cancel_ack handles mid-flight disconnect', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  const helloReq = h.outbound.at(-1)
  h.controller.onPhoneMessage({
    v: 1,
    id: helloReq.id,
    type: 'hello-reply',
    phoneApp: '0.10.9',
    protocol: 1,
    features: ['confirm', 'cancel', 'cancel_ack', 'refresh', 'compact_execute_ack', 'waiting_unlock'],
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    trigger: 'dialog',
    haptics: true
  })
  const initStatus = h.outbound.at(-1)
  h.controller.onPhoneMessage({
    v: 1,
    id: initStatus.id,
    type: 'reply',
    status: 'ready',
    mode: 'live',
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    mapped: ['lock'],
    available: ['lock'],
    controlDirections: { lock: 'unlock' },
    vehicle: { totalKm: 420 }
  })

  // Queue waiting_unlock with 20s remainingMs & queueId 51
  h.controller.tapSlot('lock')
  const prep = h.outbound.at(-1)
  const tok = '77777777-8888-4999-8aaa-bbbbbbbbbbbb'
  h.controller.onPhoneMessage({
    v: 1,
    id: prep.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token: tok,
    message: '解锁'
  })
  h.controller.confirmExecute()
  const exec = h.outbound.at(-1)
  h.controller.onPhoneMessage({
    v: 1,
    id: exec.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    remainingMs: 20000,
    queueId: 51,
    message: '等待手机解锁'
  })
  assert.equal(h.getRender().waitingUnlockCancelable, true)

  // Status poll returns lockedQueueRemainingMs = 0 (phone already unlocked/expired) -> clears cancelable state
  const pollStatus = h.outbound.at(-1)
  if (pollStatus.type === 'status') {
    h.controller.onPhoneMessage({
      v: 1,
      id: pollStatus.id,
      type: 'reply',
      status: 'ready',
      mode: 'live',
      brand: 'CHERY',
      lockedQueueRemainingMs: 0,
      lockedQueueId: 0,
      mapped: ['lock'],
      available: ['lock'],
      controlDirections: { lock: 'unlock' },
      vehicle: { totalKm: 420 }
    })
    assert.equal(h.getRender().waitingUnlockCancelable, false)
  }

  // Re-arm and disconnect mid-flight while waiting for cancel_ack -> reports undelivered immediately
  h.controller.tapSlot('lock')
  const prep2 = h.outbound.at(-1)
  const tok2 = '88888888-9999-4aaa-8bbb-cccccccccccc'
  h.controller.onPhoneMessage({
    v: 1,
    id: prep2.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token: tok2,
    message: '解锁'
  })
  h.controller.confirmExecute()
  const exec2 = h.outbound.at(-1)
  h.controller.onPhoneMessage({
    v: 1,
    id: exec2.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    remainingMs: 20000,
    queueId: 52,
    message: '等待手机解锁'
  })
  h.controller.dismissConfirm()
  assert.equal(h.getRender().toastText, '正在取消…')
  h.controller.onConnectionChange(false)
  assert.equal(h.getRender().toastText, '取消未送达，请在手机核对')
})

test('BlueOS touch-based home gesture recognizer preserves right-swipe exit, guards left edge, and suppresses post-swipe tap', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '1.0.2',
    protocol: 1,
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    features: ['confirm', 'cancel', 'refresh', 'switch_vehicle']
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleId: 'veh_1',
    vehicleName: '深蓝 S07',
    vehicles: [
      { id: 'veh_1', name: '深蓝 S07', type: 'car', metric: '480 km' },
      { id: 'veh_2', name: '九号 M95c', type: 'two_wheel', metric: '68 km' }
    ],
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    vehicle: { totalKm: 480, updatedAt: 1700005100000, updatedLabel: '刚刚' }
  })

  // 1) Left-edge start (x <= 40) and right-swipe (dx > 0) return false without side effects
  assert.equal(h.controller.onHomeTouchStart({ touches: [{ identifier: 0, clientX: 24, clientY: 220 }] }), false)
  assert.equal(h.controller.onHomeTouchEnd({ changedTouches: [{ identifier: 0, clientX: 260, clientY: 220 }] }), false)
  assert.equal(h.controller.onHomeTouchStart({ touches: [{ identifier: 1, clientX: 90, clientY: 220 }] }), true)
  assert.equal(h.controller.onHomeTouchEnd({ changedTouches: [{ identifier: 1, clientX: 280, clientY: 225 }] }), false)
  assert.equal(h.getRender().vehiclePickerOpen, false)

  // 2) Left-swipe via touchstart + touchend opens drawer and suppresses trailing tapSlot
  const outboundBefore = h.outbound.length
  assert.equal(h.controller.onHomeTouchStart({ touches: [{ identifier: 2, clientX: 340, clientY: 230 }] }), true)
  assert.equal(h.controller.onHomeTouchEnd({ changedTouches: [{ identifier: 2, clientX: 210, clientY: 236 }] }), true)
  assert.equal(h.getRender().vehiclePickerOpen, true)
  assert.equal(h.getRender().pickerFocusId, 'veh_2')
  h.controller.tapSlot('lock')
  assert.equal(h.outbound.length, outboundBefore, 'trailing click after swipe must not dispatch prepare')
  h.controller.closeVehiclePicker()

  // 3) Single-page vertical touch swipe selects prev/next vehicle; two-page mode ignores vertical touch swipe
  h.controller.setTwoPageEnabled(false)
  assert.equal(h.controller.onHomeTouchStart({ touches: [{ identifier: 3, clientX: 233, clientY: 140 }] }), true)
  assert.equal(h.controller.onHomeTouchEnd({ changedTouches: [{ identifier: 3, clientX: 236, clientY: 250 }] }), true)
  assert.equal(h.getRender().vehiclePickerOpen, true)
  h.controller.closeVehiclePicker()

  // 4) Long-press >= 35% clears homeTouchSession so releasing finger horizontally after hold lock does not open drawer
  h.controller.setLongPressEnabled(true)
  assert.equal(h.controller.onHomeTouchStart({ touches: [{ identifier: 4, clientX: 320, clientY: 240 }] }), true)
  h.controller.holdStart('lock')
  h.advance(300)
  assert.ok(h.getRender().holdProgress >= 35)
  h.controller.holdCancel()
  assert.equal(h.controller.onHomeTouchEnd({ changedTouches: [{ identifier: 4, clientX: 150, clientY: 242 }] }), false)
  assert.equal(h.getRender().vehiclePickerOpen, false)
})

test('BlueOS 12s hello timeout, late same-session hello-reply acceptance, and compact 20B hello-reply + status hydration prevent 6s loop', () => {
  assert.equal(BLUEOS_HELLO_TIMEOUT_MS, 12000)
  assert.equal(BLUEOS_HELLO_RETRY_GRACE_MS, 2500)

  const h = createHarness({ appVersion: '1.1.0', deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  assert.equal(h.outbound.length, 1)
  const firstHelloId = h.outbound[0].id
  assert.equal(h.outbound[0].type, 'hello')
  assert.equal(h.getRender().connectionText, '握手中')

  // Even after 12s helloTimeoutMs fires while BLE chunks are still streaming (notifyRequestTimeout === false),
  // a late hello-reply carrying firstHelloId within the grace window completes handshake immediately!
  h.advance(12100)
  assert.equal(h.outbound.length, 1, 'must wait grace window before re-sending hello over active BLE stream')

  // User or grace timer triggers a second hello_2, then phone finishes delivering hello-reply for firstHelloId
  h.advance(2500)
  assert.equal(h.outbound.length, 2)
  assert.equal(h.outbound[1].type, 'hello')
  assert.notEqual(h.outbound[1].id, firstHelloId)

  // Compact 20B hello-reply carrying firstHelloId (omitting dial/theme/bandDisplay) MUST still be accepted!
  h.controller.onPhoneMessage({
    v: 1,
    id: firstHelloId,
    type: 'hello-reply',
    phoneApp: '1.1.1',
    protocol: 1,
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_1',
    features: ['confirm', 'cancel', 'refresh', 'theme', 'band_display', 'compact_execute_ack', 'open_phone', 'waiting_unlock', 'cancel_ack', 'switch_vehicle']
  })
  assert.equal(h.getRender().connectionOnline, true)
  assert.equal(h.getRender().connectionText, '已连接')
  assert.equal(h.outbound.length, 3)
  assert.equal(h.outbound[2].type, 'status')

  // Follow-up status reply delivers deferred theme, dial, bandDisplay, haptics, and trigger cleanly
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[2].id,
    type: 'reply',
    status: 'ready',
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_1',
    vehicleName: '领克 08',
    haptics: true,
    trigger: 'long_press',
    theme: { themeId: 'sky', mode: 'fixed', variant: 'night', dayStartMinute: 360, nightStartMinute: 1080 },
    bandDisplay: { twoPage: true, revision: 4 },
    dial: { v: 1, rev: 3, car: 'auto', title: true, settings: true, scale: 'L', hero: 'range', slots: ['lynk_kjck', 'lynk_window'] },
    mapped: ['lynk_kjck', 'lynk_window'],
    available: ['lynk_kjck', 'lynk_window'],
    controlLabels: { lynk_kjck: '解锁', lynk_window: '寻车' },
    controlDirections: { lynk_kjck: 'unlock' },
    vehicle: { totalKm: 620, electricPercent: 85, updatedAt: 1700009000000, updatedLabel: '刚刚' }
  })
  assert.equal(h.getRender().useTwoPage, true)
  assert.equal(h.getRender().textScale, 'L')
  assert.equal(h.getRender().longPressEnabled, true)
  assert.equal(h.getRender().activeThemeId, 'sky')

  // Across an explicit BLE session reset (0xB4 ResetFrame), stale hello IDs from the previous session are rejected
  h.controller.onSessionReset()
  const postResetHelloId = h.outbound.at(-1).id
  assert.notEqual(postResetHelloId, firstHelloId)
  h.controller.onPhoneMessage({
    v: 1,
    id: firstHelloId,
    type: 'hello-reply',
    phoneApp: '1.1.1',
    protocol: 1,
    brand: 'LYNKCO',
    brandName: '领克'
  })
  assert.equal(h.getRender().connectionOnline, false, 'stale hello-reply from prior reset session must stay rejected')
})


test('BlueOS renders estimated fuel progress bar for Deepal km-only fuel reading without fabricating % text', () => {
  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '1.1.3',
    brand: 'DEEPAL',
    brandName: '深蓝汽车'
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝L07',
    vehicle: {
      electricKm: 125,
      electricPercent: 53,
      fuelKm: 225,
      motion: '站岗中',
      updatedAt: 1766950000000,
      updatedLabel: '15:20'
    }
  })
  const view = h.getRender()
  assert.equal(view.heroValue, '350')
  assert.equal(view.energyItems.length, 2)
  assert.equal(view.energyItems[0].percent, 53)
  assert.equal(view.energyItems[0].hasBar, true)
  assert.equal(view.energyItems[1].id, 'fuel')
  assert.equal(view.energyItems[1].compactValue, '225 km')
  assert.equal(view.energyItems[1].text, '油 225 km')
  assert.equal(view.energyItems[1].hasBar, true)
  assert.equal(view.energyItems[1].percent, 28)
})

test('FB-261231-PWQ6: BlueOS compacts verbose multi-segment charging ETA without truncating remaining hours/minutes and preserves lock/window alerts', async () => {
  const { compactWearChargingMotion } = await import('../src/lib/garage-controller.mjs')
  const fs = await import('node:fs')
  const path = await import('node:path')
  const { fileURLToPath } = await import('node:url')
  const testDir = path.dirname(fileURLToPath(import.meta.url))

  assert.equal(compactWearChargingMotion('已驻车'), '已驻车')
  assert.equal(compactWearChargingMotion('正在充电'), '正在充电')
  assert.equal(compactWearChargingMotion('已充满'), '已充满')
  assert.equal(compactWearChargingMotion('正在充电 · 预计剩余 1 小时 25 分钟充满'), '充电 · 剩1小时25分')
  assert.equal(compactWearChargingMotion('站岗中 · 正在充电 · 预计剩余 2 小时 10 分钟充满'), '充电 · 剩2小时10分')
  assert.equal(compactWearChargingMotion('站岗中 · 充电中，需25分'), '充电 · 剩25分')
  assert.equal(compactWearChargingMotion('充电中 · 快充 · 28分钟后充满'), '快充 · 剩28分')
  assert.equal(compactWearChargingMotion('已驻车 · 超充中 · 预计剩余 1 小时 05 分钟充满'), '超充 · 剩1小时5分')
  assert.equal(compactWearChargingMotion('车门未锁 · 正在充电 · 预计剩余 1 小时 25 分钟充满'), '车门未锁 · 充1小时25分')
  assert.equal(compactWearChargingMotion('正在充电 · 预计 22:30 充满'), '充电 · 22:30充满')

  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '1.1.6',
    brand: 'DEEPAL',
    brandName: '深蓝汽车'
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    dial: { rev: 2, ring: 'dual_split', meta: 'min' },
    vehicle: {
      electricKm: 135,
      electricPercent: 62,
      fuelKm: 310,
      motion: '正在充电 · 预计剩余 1 小时 25 分钟充满',
      updatedAt: 1767150000000,
      updatedLabel: '13:26'
    }
  })
  const view = h.getRender()
  assert.equal(view.motion, '正在充电 · 预计剩余 1 小时 25 分钟充满')
  assert.equal(view.motionDisplay, '充电 · 剩1小时25分')
  assert.equal(view.motionLong, true)
  assert.equal(view.motionWrap, false)
  assert.equal(view.motionDotColor, '#c7a7ff')
  assert.equal(view.outerRingEnabled, true)

  for (const rel of ['../src/Garage/index.ux', '../src/Garage/lite.ux']) {
    const ux = fs.readFileSync(path.join(testDir, rel), 'utf8')
    assert.equal(ux.includes('{{motionDisplay}}'), true, `${rel} must render {{motionDisplay}}`)
    assert.equal(ux.includes('square-motion-text-long'), true, `${rel} must define square-motion-text-long`)
    assert.equal(ux.includes('round-motion-long'), true, `${rel} must define round-motion-long`)
    assert.equal(ux.includes('tp-motion-text-long'), true, `${rel} must define tp-motion-text-long`)
  }
})

test('FB-261231-KJPF: BlueOS Garage/index.ux hardens two-page tp-home & squircle_halo daylight scrim and dark-ink contrast under themeDay=true', async () => {
  const fs = await import('node:fs')
  const path = await import('node:path')
  const { fileURLToPath } = await import('node:url')
  const testDir = path.dirname(fileURLToPath(import.meta.url))
  const pagePath = path.join(testDir, '../src/Garage/index.ux')
  const ux = fs.readFileSync(pagePath, 'utf8')

  // 1. Frosted daylight scrim covers both bezel-bg-layer (under squircle_halo/outerRing on page 0) and twopage-shell
  assert.match(ux, /themeDay\s*\?\s*\(useTwoPage\s*\?\s*'bezel-bg-layer tp-shell-day'/)
  assert.match(ux, /'twopage-shell tp-shell-day'/)
  assert.match(readPageStyles(pagePath), /\.tp-shell-day\s*\{\s*background-color:\s*rgba\(231,\s*244,\s*247,\s*0\.85\);/)
  assert.match(ux, /sq-perim-track-day/)
  assert.match(ux, /tp-home-halo/)
  assert.match(ux, /watch-swiper-day/)

  // 2. Extract tp-home block and verify every text/pill/energy/chevron surface binds themeDay contrast classes/icons
  const tpHomeStart = ux.indexOf("tp-home tp-home-round")
  const tpControlsStart = ux.indexOf("tp-controls tp-controls-round")
  assert.ok(tpHomeStart > 0 && tpControlsStart > tpHomeStart)
  const tpHomeSlice = ux.slice(tpHomeStart, tpControlsStart)

  assert.match(tpHomeSlice, /tp-model-left[\s\S]{0,120}ink-day/)
  assert.match(tpHomeSlice, /tp-conn-pill-day/)
  assert.match(tpHomeSlice, /dot-online-day/)
  assert.match(tpHomeSlice, /tp-conn-text ink-day/)
  assert.match(tpHomeSlice, /tp-model-center[\s\S]{0,90}ink-day/)
  assert.match(tpHomeSlice, /tp-hero-num[\s\S]{0,90}ink-day/)
  assert.match(tpHomeSlice, /tp-hero-unit muted-day/)
  assert.match(tpHomeSlice, /themeIconDir \+ 'energy-' \+ item\.id \+ '\.png'/)
  assert.match(tpHomeSlice, /tp-track track-day/)
  assert.match(tpHomeSlice, /fill-elec-day/)
  assert.match(tpHomeSlice, /fill-fuel-day/)
  assert.match(tpHomeSlice, /tp-motion-pill-day/)
  assert.match(tpHomeSlice, /themeDay \? motionDotColor : photoMotionDotColor/)
  assert.match(tpHomeSlice, /tp-motion-text-day ink-day/)
  assert.match(tpHomeSlice, /themeIconDir \+ 'chevron-down\.png'/)

  // 3. Controller in watch-square + twoPage + squircle_halo + fixed day theme resolves daylight halo & motionDotColor
  const h = createHarness({ deviceType: 'watch-square' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '1.1.6',
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    bandDisplay: { twoPage: true, revision: 2 },
    theme: { themeId: 'sky', mode: 'fixed', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 },
    features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display']
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    vehicleName: '风云 T9',
    dial: { rev: 2, sqStyle: 'squircle_halo', sqLayout: 'bento_2x2' },
    mapped: ['lock', 'climate', 'trunk', 'find'],
    available: ['lock', 'climate', 'trunk', 'find'],
    vehicle: {
      totalKm: 960,
      electricKm: 130,
      electricPercent: 78,
      fuelKm: 830,
      fuelPercent: 85,
      motion: '正在充电 · 预计剩余 1 小时 15 分钟充满',
      updatedAt: 1767150200000,
      updatedLabel: '13:52'
    }
  })
  const dayHalo = h.getRender()
  assert.equal(dayHalo.themeDay, true)
  assert.equal(dayHalo.useTwoPage, true)
  assert.equal(dayHalo.squareHaloEnabled, true)
  assert.match(dayHalo.squareHaloClass, /sq-halo-charging-day/)
  assert.equal(dayHalo.squarePerim.trackColor, '#c6d5e6')
  assert.equal(dayHalo.themeIconDir, '/common/day-icons/')
  assert.equal(dayHalo.motionDotColor, '#683bbc')
  assert.equal(dayHalo.motionDisplay, '充电 · 剩1小时15分')
})

test('FB-270102-X32Z: stalled slot loading fast-polls boundedly then converges to non-ready 状态未知 without bypassing confirmation', () => {
  const h = createHarness({ deviceType: 'watch-round' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '1.1.12',
    brand: 'GALAXY',
    brandName: '吉利银河',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })

  // Phone finished 5s observation (controlPending: false), but official widget left window_vent in loading
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    mode: 'live',
    status: 'ready',
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleName: '银河 E5',
    mapped: ['lock', 'find', 'climate', 'window_vent'],
    available: ['lock', 'find', 'climate'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    controlStates: { window_vent: 'loading' },
    blocked: { window_vent: '加载中' },
    controlPending: false,
    phoneConfirmation: false,
    vehicle: { totalKm: 420, electricPercent: 82, motion: '已插枪', updatedAt: 1767321960000, updatedLabel: '10:46' }
  })

  let ventSlot = h.getRender().slots.find(s => s.id === 'window_vent')
  assert.equal(ventSlot.loading, true)
  assert.equal(ventSlot.hint, '执行中')
  assert.equal(ventSlot.ready, false)

  // Active loading slot schedules fast status poll at postExecuteSyncMs (1500ms) instead of waiting 30s
  const beforeFastPollCount = h.outbound.length
  h.advance(1500)
  assert.equal(h.outbound.length, beforeFastPollCount + 1)
  assert.equal(h.outbound.at(-1).type, 'status')

  // After 15s of stuck loading with controlPending === false, watch converges out of loading spinner
  // and keeps the slot non-ready (even if a buggy peer omitted removing it from available!)
  h.advance(14000)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    mode: 'live',
    status: 'ready',
    brand: 'GALAXY',
    brandName: '吉利银河',
    vehicleName: '银河 E5',
    mapped: ['lock', 'find', 'climate', 'window_vent'],
    available: ['lock', 'find', 'climate', 'window_vent'],
    controlDirections: { lock: 'unlock', climate: 'open' },
    controlStates: { window_vent: 'loading' },
    blocked: { window_vent: '状态待确认，请刷新车况' },
    controlPending: false,
    phoneConfirmation: false,
    vehicle: { totalKm: 420, electricPercent: 82, motion: '已插枪', updatedAt: 1767321960000, updatedLabel: '10:46' }
  })

  ventSlot = h.getRender().slots.find(s => s.id === 'window_vent')
  assert.equal(ventSlot.loading, false, 'must exit perpetual loading spinner after 15s')
  assert.equal(ventSlot.hint, '状态未知')
  assert.equal(ventSlot.ready, false, 'must NEVER blindly mark unverified stalled slot ready')

  // Polling backs off from 1500ms to normal statusPollMs (30000ms)
  const afterConvergeCount = h.outbound.length
  h.advance(2000)
  assert.equal(h.outbound.length, afterConvergeCount, '1.5s fast-poll loop must stop once converged')
})
