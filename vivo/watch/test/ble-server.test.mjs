import test from 'node:test'
import assert from 'node:assert/strict'

import {
  CURSOR_DONE,
  RX_STANDBY_FLAG,
  MAILBOX_UUID,
  SERVICE_UUID,
  TYPE_PHONE_CHUNK,
  TYPE_WATCH_CHUNK,
  TYPE_WATCH_IDLE,
  buildPhoneCursorFrame,
  buildPhoneResetFrame,
  createChunkAssembler,
  packetizeMessage,
  parseFrame
} from '../src/lib/frames.mjs'
import {
  ADVERTISE_DATA,
  ADVERTISE_SETTING,
  CCCD_UUID,
  BACKGROUND_PEER_SILENCE_DISCONNECT_MS,
  DISCONNECT_READVERTISE_MS,
  MANUAL_PULSE_COOLDOWN_MS,
  HEALTH_INTERVAL_MS,
  PEER_SILENCE_DISCONNECT_MS,
  RESUME_STALE_SESSION_MS,
  READVERTISE_AFTER_MS,
  REOPEN_AFTER_MS,
  createAppBleHost,
  createBleMailboxServer,
  isMailboxGattRequest
} from '../src/lib/ble-server-core.mjs'

const VIVO_HEALTH_SERVICE = '00002760-08c2-11e1-9073-0e8ac72e0001'
const VIVO_HEALTH_CHAR = '00002760-08c2-11e1-9073-0e8ac72e1001'

function createFakeBleEnvironment(options = {}) {
  let nowMs = 1000
  let nextTimerId = 1
  const timers = new Map()
  const events = []
  const advertisements = []
  let failAddCount = options.failAddCount || 0
  let addedServiceSpec = null

  let readCb = null
  let writeCb = null
  let descReadCb = null
  let descWriteCb = null
  let connCb = null
  let lastResponse = null
  let advertiseCount = 0
  const notifications = []

  const gattInstance = {
    addService(svc) {
      if (failAddCount > 0) {
        failAddCount -= 1
        return false
      }
      addedServiceSpec = svc
      events.push(['addService', svc.serviceUuid])
      return true
    },
    removeService(uuid) { events.push(['removeService', uuid]) },
    startAdvertising(setting, advData, scanResponse) {
      if (arguments.length >= 3 && scanResponse !== undefined) {
        throw new Error('3-arg scanResponse must not be used when vivo Health shares BLE controller')
      }
      advertiseCount += 1
      const primaryUuid = (advData && Array.isArray(advData.serviceUuids) && advData.serviceUuids[0]) || ''
      advertisements.push({ setting, primaryUuid })
      events.push(['startAdvertising', primaryUuid])
    },
    stopAdvertising() {
      events.push(['stopAdvertising'])
    },
    subscribeCharacteristicRead(obj) { readCb = obj.callback },
    unsubscribeCharacteristicRead() { readCb = null },
    subscribeCharacteristicWrite(obj) { writeCb = obj.callback },
    unsubscribeCharacteristicWrite() { writeCb = null },
    subscribeDescriptorRead(obj) { descReadCb = obj.callback },
    unsubscribeDescriptorRead() { descReadCb = null },
    subscribeDescriptorWrite(obj) { descWriteCb = obj.callback },
    unsubscribeDescriptorWrite() { descWriteCb = null },
    notifyCharacteristicChanged(deviceId, notifySpec) {
      notifications.push({ deviceId, notifySpec })
      events.push(['notify', deviceId, new Uint8Array(notifySpec.characteristicValue).length])
      return true
    },
    subscribeConnectStateChange(obj) { connCb = obj.callback },
    unsubscribeConnectStateChange() { connCb = null },
    sendResponse(resp) {
      lastResponse = resp
      events.push(['sendResponse', resp.transId, resp.status, new Uint8Array(resp.value).length])
    },
    close() {
      events.push(['close'])
    }
  }

  const ble = {
    BLE: {
      createGattServer() {
        events.push(['createGattServer'])
        return gattInstance
      }
    }
  }

  function schedule(fn, delay) {
    const id = nextTimerId++
    timers.set(id, { due: nowMs + delay, fn })
    return id
  }

  function cancelSchedule(id) {
    timers.delete(id)
  }

  function advance(ms) {
    const target = nowMs + ms
    while (true) {
      let earliestId = null
      let earliestDue = Infinity
      for (const [id, entry] of timers.entries()) {
        if (entry.due <= target && entry.due < earliestDue) {
          earliestDue = entry.due
          earliestId = id
        }
      }
      if (earliestId === null) break
      const task = timers.get(earliestId)
      timers.delete(earliestId)
      nowMs = task.due
      task.fn()
    }
    nowMs = target
  }

  return {
    ble,
    schedule,
    cancelSchedule,
    now: () => nowMs,
    advance,
    events,
    advertisements,
    notifications,
    phoneWriteDescriptor(bytes, transId = 3, characteristicUuid = MAILBOX_UUID, serviceUuid = SERVICE_UUID, deviceId = 'AA:BB:CC:DD:EE:FF') {
      lastResponse = null
      if (!descWriteCb) return null
      const copy = new Uint8Array(bytes)
      descWriteCb({
        deviceId,
        transId,
        offset: 0,
        needRsp: true,
        value: copy.buffer,
        descriptorUuid: CCCD_UUID,
        characteristicUuid,
        serviceUuid
      })
      return lastResponse
    },
    getAddedServiceSpec: () => addedServiceSpec,
    getAdvertiseCount: () => advertiseCount,
    triggerConnectUsingTransId(deviceId, stateCode) {
      connCb({ deviceId, transId: stateCode })
    },
    triggerConnectUsingState(deviceId, stateCode) {
      connCb({ deviceId, state: stateCode })
    },
    phoneRead(transId = 1, characteristicUuid = MAILBOX_UUID, serviceUuid = SERVICE_UUID, deviceId = 'AA:BB:CC:DD:EE:FF') {
      lastResponse = null
      readCb({ deviceId, transId, offset: 0, characteristicUuid, serviceUuid })
      return lastResponse ? new Uint8Array(lastResponse.value) : null
    },
    phoneWrite(packet, transId = 2, needRsp = true, characteristicUuid = MAILBOX_UUID, serviceUuid = SERVICE_UUID, deviceId = 'AA:BB:CC:DD:EE:FF') {
      lastResponse = null
      const copy = new Uint8Array(packet)
      writeCb({ deviceId, transId, offset: 0, needRsp, value: copy.buffer, characteristicUuid, serviceUuid })
      return lastResponse
    }
  }
}

test('strictly ignores vivo Health GATT traffic and unsubscribed descriptors so vivo WATCH 6 never deadlocks or reboots', () => {
  assert.equal(isMailboxGattRequest({ characteristicUuid: MAILBOX_UUID.toUpperCase(), serviceUuid: SERVICE_UUID.toUpperCase() }), true)
  assert.equal(isMailboxGattRequest({ characteristicUuid: MAILBOX_UUID }), true)
  assert.equal(isMailboxGattRequest({ characteristicUuid: VIVO_HEALTH_CHAR, serviceUuid: VIVO_HEALTH_SERVICE }), false)
  assert.equal(isMailboxGattRequest({ characteristicUuid: MAILBOX_UUID, serviceUuid: VIVO_HEALTH_SERVICE }), false)
  assert.equal(isMailboxGattRequest({}), false)

  const env = createFakeBleEnvironment()
  const connectionChanges = []
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now,
    hooks: {
      onConnectionChange(online) { connectionChanges.push(online) }
    }
  })

  // Simulate onInit() + onShow() mounting back-to-back in the same tick: must NOT double-fire startAdvertising
  assert.equal(server.start(), true)
  assert.equal(server.resumeForeground(), true)
  assert.equal(env.getAdvertiseCount(), 1, 'onInit + onShow must coalesce into a single startAdvertising call')
  assert.deepEqual(env.advertisements[0].setting, ADVERTISE_SETTING)
  assert.equal(env.advertisements[0].primaryUuid, ADVERTISE_DATA.serviceUuids[0])

  // Characteristic must register zero descriptors ([]) to avoid BlueOS C++ nullptr descriptor callbacks
  const spec = env.getAddedServiceSpec()
  assert.ok(spec)
  assert.deepEqual(spec.characteristics[0].descriptors, [])

  // vivo Health connecting and streaming GATT reads/writes on its own service MUST NOT trigger sendResponse or promote session
  env.triggerConnectUsingState('11:22:33:44:55:66', 2)
  assert.equal(server.isConnected(), false, 'must not promote vivo Health ACL state=2 before MAILBOX_UUID traffic')

  const healthRead = env.phoneRead(901, VIVO_HEALTH_CHAR, VIVO_HEALTH_SERVICE, '11:22:33:44:55:66')
  assert.equal(healthRead, null, 'must never call sendResponse on vivo Health characteristic read')
  const healthWrite = env.phoneWrite(new Uint8Array([1, 2, 3, 4]), 902, true, VIVO_HEALTH_CHAR, VIVO_HEALTH_SERVICE, '11:22:33:44:55:66')
  assert.equal(healthWrite, null, 'must never call sendResponse on vivo Health characteristic write')
  assert.equal(server.isConnected(), false)
  assert.deepEqual(connectionChanges, [])

  // Pocket Car Control writing TYPE_PHONE_RESET to MAILBOX_UUID promotes cleanly without calling stopAdvertising()
  const resetResp = env.phoneWrite(buildPhoneResetFrame(), 10, true, MAILBOX_UUID, SERVICE_UUID, 'AA:BB:CC:DD:EE:FF')
  assert.equal(resetResp.status, 0)
  assert.equal(server.isConnected(), true)
  assert.equal(env.events.some(e => e[0] === 'stopAdvertising'), false, 'must not disturb shared advertiser while running')

  // Unrelated peer disconnect must not drop Pocket Car Control session
  env.triggerConnectUsingState('11:22:33:44:55:66', 0)
  assert.equal(server.isConnected(), true)

  // Actual Pocket Car Control peer disconnect resets session cleanly
  env.triggerConnectUsingState('AA:BB:CC:DD:EE:FF', 0)
  assert.equal(server.isConnected(), false)

  server.close()
  assert.equal(env.events.some(e => e[0] === 'stopAdvertising'), true, 'close() stops advertising on teardown')
})

test('GATT server replies to ATT write synchronously before dispatching reassembled message', () => {
  const env = createFakeBleEnvironment()
  const receivedOrder = []
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now,
    hooks: {
      onMessage(text) {
        const lastEvt = env.events[env.events.length - 1]
        receivedOrder.push({ priorEvent: lastEvt[0], text })
      }
    }
  })

  assert.equal(server.start(), true)
  assert.equal(env.advertisements.length, 1)
  assert.equal(env.advertisements[0].primaryUuid, SERVICE_UUID)

  const replyJson = JSON.stringify({
    v: 1,
    id: 'hello_1',
    type: 'hello-reply',
    phoneApp: '0.6.31',
    protocol: 1,
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  const chunks = packetizeMessage(TYPE_PHONE_CHUNK, 9, replyJson)
  for (let i = 0; i < chunks.length; i++) {
    const resp = env.phoneWrite(chunks[i], 100 + i, true)
    assert.equal(resp.status, 0)
  }
  assert.equal(server.isConnected(), true)
  // Must NOT run heavy JSON/UI onMessage synchronously inside native GATT write callback
  assert.equal(receivedOrder.length, 0)
  env.advance(0)
  assert.equal(receivedOrder.length, 1)
  assert.equal(receivedOrder[0].priorEvent, 'sendResponse')
  assert.equal(receivedOrder[0].text, replyJson)

  server.sendJson({ v: 1, id: 'st_1', type: 'status' })
  const rx = createChunkAssembler(TYPE_WATCH_CHUNK)
  const first = env.phoneRead(201)
  assert.equal(parseFrame(first).type, TYPE_WATCH_CHUNK)
  let step = rx.accept(first)
  while (step.status === 'partial') {
    env.phoneWrite(buildPhoneCursorFrame(step.msgId, step.nextIndex))
    step = rx.accept(env.phoneRead())
  }
  assert.equal(step.status, 'complete')
  assert.equal(JSON.parse(step.text).type, 'status')
  env.phoneWrite(buildPhoneCursorFrame(step.msgId, CURSOR_DONE))

  server.prepareExit()
  assert.equal(server.isConnected(), true)
  const idlePacket = env.phoneRead(299)
  assert.equal(parseFrame(idlePacket).type, TYPE_WATCH_IDLE)
  server.close()
})

test('promotes connection on GATT read/write when BlueOS skips subscribeConnectStateChange over existing ACL link, tolerates 20s vivo Health sync burst, and recovers on 35s silence', () => {
  const env = createFakeBleEnvironment()
  const connectionChanges = []
  let sessionResets = 0
  let server = null

  server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now,
    hooks: {
      onConnectionChange(online) {
        connectionChanges.push(online)
        if (online) {
          server.sendJson({ v: 1, id: 'hello_auto', type: 'hello' })
        }
      },
      onSessionReset() {
        sessionResets += 1
        server.sendJson({ v: 1, id: 'hello_reset', type: 'hello' })
      }
    }
  })

  assert.equal(server.start(), true)
  assert.equal(server.isConnected(), false)
  assert.equal(PEER_SILENCE_DISCONNECT_MS, 35000)

  env.phoneWrite(buildPhoneResetFrame(), 10, true)
  assert.equal(server.isConnected(), true)
  assert.deepEqual(connectionChanges, [true])
  assert.equal(sessionResets, 0)

  const rx1 = createChunkAssembler(TYPE_WATCH_CHUNK)
  let step1 = rx1.accept(env.phoneRead(11))
  while (step1.status === 'partial') {
    env.phoneWrite(buildPhoneCursorFrame(step1.msgId, step1.nextIndex))
    step1 = rx1.accept(env.phoneRead())
  }
  assert.equal(step1.status, 'complete')
  assert.equal(JSON.parse(step1.text).id, 'hello_auto')
  env.phoneWrite(buildPhoneCursorFrame(step1.msgId, CURSOR_DONE))

  env.phoneWrite(buildPhoneResetFrame(), 30, true)
  assert.equal(sessionResets, 0)
  env.advance(0)
  assert.equal(sessionResets, 1)
  const rx2 = createChunkAssembler(TYPE_WATCH_CHUNK)
  let step2 = rx2.accept(env.phoneRead(31))
  while (step2.status === 'partial') {
    env.phoneWrite(buildPhoneCursorFrame(step2.msgId, step2.nextIndex))
    step2 = rx2.accept(env.phoneRead())
  }
  assert.equal(step2.status, 'complete')
  assert.equal(JSON.parse(step2.text).id, 'hello_reset')
  env.phoneWrite(buildPhoneCursorFrame(step2.msgId, CURSOR_DONE))

  // A 22s vivo Health sync pause MUST NOT prematurely mark the watch offline or restart advertising
  const advBeforeSilence = env.getAdvertiseCount()
  env.advance(22000)
  assert.equal(server.isConnected(), true)
  assert.equal(env.getAdvertiseCount(), advBeforeSilence)

  // Genuine peer silence past 35s drops cleanly and re-advertises
  env.advance(PEER_SILENCE_DISCONNECT_MS - 22000 + HEALTH_INTERVAL_MS)
  assert.equal(server.isConnected(), false)
  assert.deepEqual(connectionChanges, [true, false])
  assert.ok(env.getAdvertiseCount() > advBeforeSilence)

  const firstReadPacket = env.phoneRead(50)
  assert.equal(server.isConnected(), true)
  assert.equal(parseFrame(firstReadPacket).type, TYPE_WATCH_CHUNK)
  server.close()
})

test('lost first reads across RESETs expose only the newest handshake, never earlier requests', () => {
  const env = createFakeBleEnvironment()
  let hello = 0
  function handshake() { server.sendJson({ type: 'hello', id: 'fresh_' + (++hello) }) }
  const server = createBleMailboxServer({
    ...env,
    hooks: {
      onConnectionChange(online) { if (online) handshake() },
      onSessionReset: handshake
    }
  })
  server.start()
  const lost = []
  for (let i = 0; i < 2; i++) {
    env.phoneWrite(buildPhoneResetFrame())
    env.advance(0)
    // The watch submitted a response, but the phone never received it and sent no cursor.
    lost.push(parseFrame(env.phoneRead()).msgId)
    server.sendJson({ type: 'refresh', id: 'old_' + i })
  }
  env.phoneWrite(buildPhoneResetFrame())
  env.advance(0)
  const rx = createChunkAssembler(TYPE_WATCH_CHUNK)
  let step = rx.accept(env.phoneRead())
  while (step.status === 'partial') {
    env.phoneWrite(buildPhoneCursorFrame(step.msgId, step.nextIndex))
    step = rx.accept(env.phoneRead())
  }
  assert.equal(step.status, 'complete')
  assert.equal(JSON.parse(step.text).id, 'fresh_3')
  for (const id of lost) env.phoneWrite(buildPhoneCursorFrame(id, CURSOR_DONE))
  assert.equal(parseFrame(env.phoneRead()).msgId, step.msgId)
  env.phoneWrite(buildPhoneCursorFrame(step.msgId, CURSOR_DONE))
  assert.equal(parseFrame(env.phoneRead()).type, TYPE_WATCH_IDLE)
  server.close()
})

test('a valid RESET cancels queued deliveries and closes the gap before the new session callback', () => {
  const env = createFakeBleEnvironment()
  const delivered = []
  const server = createBleMailboxServer({
    ...env,
    allowDynamicMtu: true,
    hooks: {
      onMessage(text) { delivered.push(text) },
      onSessionReset() { delivered.push('reset'); server.sendJson({ type: 'hello', id: 'new' }) }
    }
  })
  server.start()
  env.phoneWrite(buildPhoneResetFrame())
  server.sendJson({ type: 'execute', id: 'old' })
  const original = env.phoneRead()
  const invalid = buildPhoneResetFrame()
  invalid[1] = 0
  env.phoneWrite(invalid)
  env.phoneWrite(buildPhoneResetFrame(), 8, true, VIVO_HEALTH_CHAR, VIVO_HEALTH_SERVICE)
  assert.deepEqual(env.phoneRead(), original, 'unrelated traffic must not cancel a live request')
  for (const packet of packetizeMessage(TYPE_PHONE_CHUNK, 5, 'previous reply')) env.phoneWrite(packet)
  env.phoneWrite(buildPhoneResetFrame())
  env.phoneWrite(buildPhoneResetFrame(244))
  assert.equal(server.sendJson({ type: 'cancel', id: 'expired' }), 0)
  assert.equal(parseFrame(env.phoneRead()).type, TYPE_WATCH_IDLE)
  env.advance(0)
  assert.deepEqual(delivered, ['reset'])
  assert.equal(server.sessionMaxAttBytes(), 244)
  const step = createChunkAssembler(TYPE_WATCH_CHUNK).accept(env.phoneRead())
  assert.equal(step.status, 'complete')
  assert.equal(JSON.parse(step.text).id, 'new')
  server.close()
})

test('disconnect drops unacknowledged actions even if the next client reads before RESET', () => {
  const env = createFakeBleEnvironment()
  const server = createBleMailboxServer(env)
  server.start()
  env.phoneWrite(buildPhoneResetFrame())
  server.sendJson({ type: 'prepare', id: 'old' })
  server.sendJson({ type: 'execute', id: 'old_followup' })
  assert.equal(parseFrame(env.phoneRead()).type, TYPE_WATCH_CHUNK)
  server.prepareExit()
  env.triggerConnectUsingState('AA:BB:CC:DD:EE:FF', 0)
  assert.equal(server.isConnected(), false)
  const next = parseFrame(env.phoneRead())
  assert.equal(next.type, TYPE_WATCH_IDLE)
  assert.notEqual(next.rxState & RX_STANDBY_FLAG, 0)
  server.close()
})

test('prepareExit pauses background re-advertising when disconnected and preserves connected session across Doze', () => {
  const env = createFakeBleEnvironment()
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })

  assert.equal(server.start(), true)
  const initialAdvCount = env.getAdvertiseCount()
  server.prepareExit()
  assert.equal(server.isInBackground(), true)
  assert.equal(server.stage(), 'standby')

  env.advance(READVERTISE_AFTER_MS * 3)
  assert.equal(env.getAdvertiseCount(), initialAdvCount, 'must not spam startAdvertising while screen is off')

  server.resumeForeground()
  assert.equal(server.isInBackground(), false)
  assert.equal(server.stage(), 'advertising')
  assert.equal(env.getAdvertiseCount(), initialAdvCount + 1)

  env.phoneWrite(buildPhoneResetFrame(), 1, true)
  assert.equal(server.isConnected(), true)
  server.prepareExit()
  env.advance(60000)
  assert.equal(server.isConnected(), true)

  env.advance(BACKGROUND_PEER_SILENCE_DISCONNECT_MS + HEALTH_INTERVAL_MS)
  assert.equal(server.isConnected(), false)
  assert.equal(server.stage(), 'standby')
  server.close()
})

test('a failed read or write subscription cannot advertise a ready mailbox and recovers on the watchdog', () => {
  for (const operation of ['Read', 'Write']) {
    const env = createFakeBleEnvironment()
    const gatt = env.ble.BLE.createGattServer()
    const method = 'subscribeCharacteristic' + operation
    const subscribe = gatt[method]
    gatt[method] = opts => opts.fail(null, 71)
    const server = createBleMailboxServer(env)

    assert.equal(server.start(), false)
    assert.equal(server.isServiceReady(), false)
    assert.equal(server.stage(), 'subscribe_failed')
    assert.match(server.lastError(), /71/)
    assert.equal(env.getAdvertiseCount(), 0)
    gatt[method] = subscribe
    env.advance(REOPEN_AFTER_MS - 1)
    assert.equal(env.getAdvertiseCount(), 0)
    env.advance(1)
    assert.equal(server.isServiceReady(), true)
    assert.equal(env.getAdvertiseCount(), 1)
    assert.ok(env.phoneWrite(buildPhoneResetFrame()))
    assert.ok(env.phoneRead())
    server.close()
  }
})

test('late failure tears down a broken subscription once, callbacks from the old registration stay inert', () => {
  const env = createFakeBleEnvironment()
  const gatt = env.ble.BLE.createGattServer()
  const old = {}
  for (const method of ['subscribeCharacteristicRead', 'subscribeCharacteristicWrite', 'subscribeConnectStateChange']) {
    const subscribe = gatt[method]
    gatt[method] = opts => {
      if (!old[method]) old[method] = opts
      subscribe(opts)
    }
  }
  const changes = []
  const server = createBleMailboxServer({
    ...env, hooks: { onConnectionChange: state => changes.push(state) }
  })
  server.start()
  env.phoneWrite(buildPhoneResetFrame())
  server.sendJson({ type: 'refresh', id: 'discard-me' })
  const oldRead = old.subscribeCharacteristicRead
  const oldWrite = old.subscribeCharacteristicWrite
  oldRead.fail(null, 42)
  oldWrite.fail(null, 43)
  assert.equal(server.isServiceReady(), false)
  assert.equal(server.isConnected(), false)
  assert.deepEqual(changes, [true, false])
  assert.match(server.lastError(), /42/)
  env.advance(REOPEN_AFTER_MS)
  assert.equal(env.events.filter(([type]) => type === 'close').length, 1)
  assert.equal(server.isServiceReady(), true)
  assert.equal(env.phoneRead()[0], TYPE_WATCH_IDLE, 'do not replay an old request')
  const count = env.events.length
  const req = { characteristicUuid: MAILBOX_UUID, serviceUuid: SERVICE_UUID, value: buildPhoneResetFrame().buffer }
  oldRead.callback(req)
  oldWrite.callback(req)
  old.subscribeConnectStateChange.callback({ state: 0 })
  oldRead.fail(null, 99)
  assert.equal(env.events.length, count, 'no stale response even when native server object is reused')
  assert.equal(server.isServiceReady(), true)
  assert.equal(server.isConnected(), true)
  assert.equal(server.lastError(), '')
  server.close()
  oldWrite.fail(null, 45)
  env.advance(REOPEN_AFTER_MS * 2)
  assert.equal(server.stage(), 'stopped')
  assert.equal(env.getAdvertiseCount(), 2)
})

test('failed 20-byte reads and write acknowledgements drop the old session before a bounded reopen', () => {
  for (const operation of ['read', 'write']) {
    const env = createFakeBleEnvironment()
    const gatt = env.ble.BLE.createGattServer()
    const respond = gatt.sendResponse
    let failures = 0
    gatt.sendResponse = resp => {
      if ((resp.transId === 1 ? 'read' : 'write') === operation && failures < 2) {
        if (++failures === 1) return false
        throw new Error('response rejected')
      }
      return respond(resp)
    }
    const server = createBleMailboxServer(env)
    server.start()
    for (let i = 0; i < 2; i++) {
      const ack = env.phoneWrite(buildPhoneResetFrame())
      if (operation === 'read') {
        assert.ok(ack)
        server.sendJson({ type: 'hello', id: 'test' })
        assert.equal(env.phoneRead(), null)
      } else {
        assert.equal(ack, null)
      }
      assert.equal(server.isConnected(), false)
      assert.equal(server.stage(), operation + '_response_failed')
      assert.equal(server.isServiceReady(), i === 0, 'give a transient failure one fresh attempt')
    }
    env.advance(REOPEN_AFTER_MS)
    assert.equal(server.isServiceReady(), true)
    assert.ok(env.phoneWrite(buildPhoneResetFrame()))
    assert.equal(env.phoneRead()[0], TYPE_WATCH_IDLE)
    assert.equal(server.isConnected(), true)
    server.close()
  }
})

test('trace distinguishes a received reset from the first accepted read once per handshake', () => {
  const env = createFakeBleEnvironment()
  const lines = []
  const server = createBleMailboxServer({ ...env, hooks: { onDiagnostic: line => lines.push(line) } })
  server.start()
  env.phoneRead(9, VIVO_HEALTH_CHAR, VIVO_HEALTH_SERVICE)
  env.phoneWrite(buildPhoneResetFrame())
  assert.deepEqual(lines, ['蓝牙服务已就绪', '收到手机重置'])
  env.phoneRead()
  env.phoneRead()
  env.phoneWrite(buildPhoneResetFrame())
  env.phoneRead()
  assert.deepEqual(lines.slice(2), ['已提交首读应答', '收到手机重置', '已提交首读应答'])
  server.close()
})

test('a failed background subscription waits for foreground and a quick reopen supersedes deferred close', () => {
  const env = createFakeBleEnvironment()
  const gatt = env.ble.BLE.createGattServer()
  const subscribe = gatt.subscribeCharacteristicWrite
  let fail
  gatt.subscribeCharacteristicWrite = opts => {
    fail = opts.fail
    subscribe(opts)
  }
  const server = createBleMailboxServer(env)
  server.start()
  server.prepareExit()
  fail(null, 12)
  env.advance(REOPEN_AFTER_MS * 2)
  assert.equal(server.isServiceReady(), false)
  assert.equal(env.getAdvertiseCount(), 1)
  assert.equal(server.resumeForeground(), true)
  fail(null, 13)
  assert.equal(server.pulseReconnect(), true)
  env.advance(1)
  assert.ok(env.phoneWrite(buildPhoneResetFrame()))
  assert.equal(server.isConnected(), true)
  assert.equal(env.getAdvertiseCount(), 3)
  server.close()
})

test('one successful response clears the streak and writes without a requested acknowledgement stay valid', () => {
  const env = createFakeBleEnvironment()
  const gatt = env.ble.BLE.createGattServer()
  const respond = gatt.sendResponse
  const server = createBleMailboxServer(env)
  server.start()
  for (let i = 0; i < 3; i++) {
    gatt.sendResponse = () => false
    assert.equal(env.phoneWrite(buildPhoneResetFrame()), null)
    assert.equal(server.isServiceReady(), true)
    assert.equal(server.isConnected(), false)
    assert.equal(env.phoneWrite(buildPhoneResetFrame(), 4, false), null)
    assert.equal(server.isConnected(), true)
    gatt.sendResponse = respond
    assert.ok(env.phoneWrite(buildPhoneResetFrame()))
  }
  server.close()
})

test('watchdog recovers failed addService and re-advertises after idle and disconnect', () => {
  const env = createFakeBleEnvironment({ failAddCount: 1 })
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })

  assert.equal(server.start(), false)
  assert.equal(server.isServiceReady(), false)

  env.advance(REOPEN_AFTER_MS + HEALTH_INTERVAL_MS)
  assert.equal(server.isServiceReady(), true)
  const advAfterRecover = env.getAdvertiseCount()
  assert.ok(advAfterRecover >= 1)

  env.advance(READVERTISE_AFTER_MS + HEALTH_INTERVAL_MS)
  assert.ok(env.getAdvertiseCount() > advAfterRecover)

  env.phoneWrite(buildPhoneResetFrame(), 5, true)
  const advWhileConnected = env.getAdvertiseCount()
  env.advance(PEER_SILENCE_DISCONNECT_MS - HEALTH_INTERVAL_MS)
  assert.equal(env.getAdvertiseCount(), advWhileConnected)

  env.triggerConnectUsingState('AA:BB:CC:DD:EE:FF', 0)
  env.advance(DISCONNECT_READVERTISE_MS + 50)
  assert.equal(env.getAdvertiseCount(), advWhileConnected + 1)
  server.close()
})

test('resumeForeground drops zombie connected state when vivo Health holds ACL open across screen-off and signals standby rxState', () => {
  const env = createFakeBleEnvironment()
  const connectionChanges = []
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now,
    hooks: {
      onConnectionChange(online) {
        connectionChanges.push(online)
      }
    }
  })

  assert.equal(server.start(), true)
  env.phoneWrite(buildPhoneResetFrame(), 1, true)
  assert.equal(server.isConnected(), true)
  assert.deepEqual(connectionChanges, [true])

  // Watch screen turns off -> prepareExit marks standby bit in IDLE frames for phone poll throttling
  server.prepareExit()
  const standbyIdle = parseFrame(env.phoneRead(2))
  assert.equal(standbyIdle.type, TYPE_WATCH_IDLE)
  assert.notEqual(standbyIdle.rxState & RX_STANDBY_FLAG, 0)

  // Phone closes its GATT client during screen-off, while vivo Health holds physical BLE ACL open
  // (so subscribeConnectStateChange(0) never fires) and BlueOS freezes timers for 15s.
  env.advance(RESUME_STALE_SESSION_MS + 5000)
  const advBeforeWake = env.getAdvertiseCount()

  // User wakes watch screen and re-enters app -> must NOT refresh lastClientActivityMs on dead session!
  server.resumeForeground()
  assert.equal(server.isConnected(), false, 'zombie connected state must clear immediately on resumeForeground')
  assert.equal(server.stage(), 'advertising')
  assert.equal(env.getAdvertiseCount(), advBeforeWake + 1, 'must broadcast wakeup advertisement immediately')
  assert.deepEqual(connectionChanges, [true, false])

  // Phone reconnects cleanly and standby bit is cleared in foreground IDLE frames
  env.phoneWrite(buildPhoneResetFrame(), 3, true)
  assert.equal(server.isConnected(), true)
  const fgIdle = parseFrame(env.phoneRead(4))
  assert.equal(fgIdle.type, TYPE_WATCH_IDLE)
  assert.equal(fgIdle.rxState & RX_STANDBY_FLAG, 0)

  // Brief 2s screen-off followed by 5s request timeout with zero phone reads also drops zombie link
  server.prepareExit()
  env.advance(2000)
  server.resumeForeground()
  assert.equal(server.isConnected(), true)
  env.advance(3000)
  const advBeforeTimeout = env.getAdvertiseCount()
  assert.equal(server.notifyRequestTimeout(5000), true)
  assert.equal(server.isConnected(), false)
  assert.equal(env.getAdvertiseCount(), advBeforeTimeout + 1)
  server.close()
})

test('app-level BLE host preserves active GattServer across page unmount and tears down cleanly on app shutdown', () => {
  const env = createFakeBleEnvironment()
  const host = createAppBleHost({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })

  assert.equal(host.boot(), true)
  assert.equal(host.hasServer(), true)
  assert.equal(env.getAdvertiseCount(), 1)

  const page1Messages = []
  const page1Conn = []
  const page1 = host.attachPageSession({
    onMessage(t) { page1Messages.push(t) },
    onConnectionChange(online) { page1Conn.push(online) }
  })
  assert.equal(env.getAdvertiseCount(), 1, 'attaching page session must not duplicate startAdvertising')

  env.phoneWrite(buildPhoneResetFrame(), 1, true)
  assert.equal(page1.isConnected(), true)
  assert.deepEqual(page1Conn, [true])

  // Simulate Garage page unmount (onDestroy -> pageTransport.close()): keeps GattServer open in standby
  page1.close()
  assert.equal(host.hasServer(), true)
  assert.equal(env.events.some(e => e[0] === 'close'), false, 'page unmount must not close app-level GattServer')

  // Re-mounting page attaches seamlessly to existing connected session
  const page2Messages = []
  const page2 = host.attachPageSession({
    onMessage(t) { page2Messages.push(t) }
  })
  assert.equal(page2.isConnected(), true)
  page2.resumeForeground()
  assert.equal(page2.isInBackground(), false)

  // App-level shutdown (app.ux onDestroy) closes GattServer cleanly
  host.shutdown()
  assert.equal(host.hasServer(), false)
  assert.equal(env.events.some(e => e[0] === 'close'), true)
})

test('opt-in enableNotify filters vivo Health CCCD writes strictly by MAILBOX_UUID and pushes notifications', () => {
  const env = createFakeBleEnvironment()
  const server = createBleMailboxServer({
    ble: env.ble,
    enableNotify: true,
    allowDynamicMtu: true,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })

  assert.equal(server.start(), true)
  const spec = env.getAddedServiceSpec()
  assert.equal(spec.characteristics[0].descriptors.length, 1)
  assert.equal(spec.characteristics[0].descriptors[0].descriptorUuid, CCCD_UUID)

  // vivo Health CCCD write on its own characteristic MUST be ignored (zero sendResponse!)
  const healthDescResp = env.phoneWriteDescriptor([0x01, 0x00], 701, VIVO_HEALTH_CHAR, VIVO_HEALTH_SERVICE, '11:22:33:44:55:66')
  assert.equal(healthDescResp, null)
  assert.equal(server.isNotifySubscribed(), false)

  // Pocket Car Control connects with 244B dynamic MTU and enables CCCD notifications on MAILBOX_UUID
  env.phoneWrite(buildPhoneResetFrame(244), 10, true, MAILBOX_UUID, SERVICE_UUID, 'AA:BB:CC:DD:EE:FF')
  assert.equal(server.sessionMaxAttBytes(), 244)
  const ownDescResp = env.phoneWriteDescriptor([0x01, 0x00], 702, MAILBOX_UUID, SERVICE_UUID, 'AA:BB:CC:DD:EE:FF')
  assert.equal(ownDescResp.status, 0)
  assert.equal(server.isNotifySubscribed(), true)

  server.sendJson({ v: 1, id: 'hello_n1', type: 'hello', bandApp: '0.9.0' })
  assert.equal(env.notifications.length, 1)
  assert.equal(env.notifications[0].deviceId, 'AA:BB:CC:DD:EE:FF')
  const pushed = new Uint8Array(env.notifications[0].notifySpec.characteristicValue)
  assert.ok(pushed.length > 20, 'single notified packet carries full >20B hello frame')

  server.close()
})

test('pulseReconnect emits debounced wakeup advertisements within 30s window and resets stale half-open sessions', () => {
  const env = createFakeBleEnvironment()
  const host = createAppBleHost({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })
  const page = host.attachPageSession({})
  assert.equal(env.getAdvertiseCount(), 1)

  // Rapid tap within MANUAL_PULSE_COOLDOWN_MS (2.5s) is debounced so shared BLE controller is never spammed
  env.advance(1000)
  assert.equal(page.pulseReconnect(), false)
  assert.equal(env.getAdvertiseCount(), 1)

  // Tapping refresh after >= 2.5s (well inside READVERTISE_AFTER_MS = 30s) emits an immediate wakeup pulse
  env.advance(MANUAL_PULSE_COOLDOWN_MS)
  assert.equal(page.pulseReconnect(), true)
  assert.equal(env.getAdvertiseCount(), 2)

  // While actively connected with fresh phone traffic, pulseReconnect never drops the live session
  env.phoneWrite(buildPhoneResetFrame(244), 21, true)
  assert.equal(page.isConnected(), true)
  env.advance(3000)
  assert.equal(page.pulseReconnect(), false)
  assert.equal(page.isConnected(), true)

  // If vivo Health held ACL open after phone app went silent (>= RESUME_STALE_SESSION_MS), pulseReconnect recovers immediately
  env.advance(RESUME_STALE_SESSION_MS)
  assert.equal(page.pulseReconnect(), true)
  assert.equal(page.isConnected(), false)
  assert.equal(env.getAdvertiseCount(), 3)

  host.shutdown()
})

test('synchronously downgrades >20B ATT read response to legacy 20B chunks when vivo WATCH GT sendResponse rejects oversized buffers', () => {
  for (const failureMode of ['throw', 'return_false']) {
    const env = createFakeBleEnvironment()
    const rawGatt = env.ble.BLE.createGattServer()
    env.events.length = 0
    const origSendResponse = rawGatt.sendResponse.bind(rawGatt)
    rawGatt.sendResponse = function (resp) {
      if (resp && resp.value && new Uint8Array(resp.value).length > 20) {
        if (failureMode === 'throw') throw new Error('BlueOS GattServer fixed 20B buffer limit')
        return false
      }
      origSendResponse(resp)
      return true
    }

    const server = createBleMailboxServer({
      ble: env.ble,
      allowDynamicMtu: true,
      schedule: env.schedule,
      cancelSchedule: env.cancelSchedule,
      now: env.now
    })
    assert.equal(server.start(), true)

    // Phone negotiates 244B dynamic MTU and watch enqueues a >100B hello payload
    env.phoneWrite(buildPhoneResetFrame(244), 10, true)
    assert.equal(server.sessionMaxAttBytes(), 244)
    const helloJson = JSON.stringify({
      v: 1,
      id: 'hello_gt',
      type: 'hello',
      bandApp: '1.0.0',
      features: ['refresh', 'confirm', 'cancel', 'open_phone']
    })
    server.sendJson(helloJson)

    // First phone ATT read hits >20B sendResponse rejection -> synchronously downgrades to 20B and returns chunk 0!
    const firstChunk = env.phoneRead(11)
    assert.ok(firstChunk, 'must not leave Android readCharacteristic hanging without sendResponse (' + failureMode + ')')
    assert.equal(firstChunk.length, 20)
    assert.equal(server.sessionMaxAttBytes(), 20)

    const rx = createChunkAssembler(TYPE_WATCH_CHUNK)
    let res = rx.accept(firstChunk)
    assert.equal(res.status, 'partial')
    let cursor = 1
    while (res.status === 'partial') {
      env.phoneWrite(buildPhoneCursorFrame(firstChunk[1], cursor), 20 + cursor, true)
      const nextChunk = env.phoneRead(50 + cursor)
      assert.ok(nextChunk && nextChunk.length <= 20)
      res = rx.accept(nextChunk)
      cursor += 1
    }
    assert.equal(res.status, 'complete')
    assert.equal(res.text, helloJson)

    server.close()
  }
})

test('default production BleMailboxServer clamps incoming 244B phone reset to safe 20B ATT chunks and omits MTU negotiated flag', () => {
  const env = createFakeBleEnvironment()
  const server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now
  })
  assert.equal(server.start(), true)

  // Older 1.0.0~1.0.8 phone sends ResetFrame requesting 244B dynamic ATT payload
  env.phoneWrite(buildPhoneResetFrame(244), 10, true)
  assert.equal(server.sessionMaxAttBytes(), 20, 'default server must stay locked at 20B ATT buffer')

  // Idle frame must NOT advertise RX_MTU_NEGOTIATED_FLAG (0x40) so phone keeps TX at 20B too
  const idle = env.phoneRead(11)
  assert.equal(idle.length, 8)
  assert.equal((idle[2] & 0x40), 0, 'must not set RX_MTU_NEGOTIATED_FLAG')

  const helloJson = JSON.stringify({
    v: 1,
    id: 'hello_safe20',
    type: 'hello',
    bandApp: '1.0.8',
    features: ['refresh', 'confirm', 'cancel', 'open_phone']
  })
  server.sendJson(helloJson)

  const rx = createChunkAssembler(TYPE_WATCH_CHUNK)
  const firstChunk = env.phoneRead(12)
  assert.equal(firstChunk.length, 20)
  let res = rx.accept(firstChunk)
  assert.equal(res.status, 'partial')
  let cursor = 1
  while (res.status === 'partial') {
    env.phoneWrite(buildPhoneCursorFrame(firstChunk[1], cursor), 20 + cursor, true)
    const nextChunk = env.phoneRead(60 + cursor)
    assert.ok(nextChunk.length <= 20, 'every watch sendResponse buffer must be <= 20 bytes')
    res = rx.accept(nextChunk)
    cursor += 1
  }
  assert.equal(res.status, 'complete')
  assert.equal(res.text, helloJson)

  server.close()
})
