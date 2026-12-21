import test from 'node:test'
import assert from 'node:assert/strict'

import {
  CURSOR_DONE,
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
  ADVERTISE_SETTING,
  BACKGROUND_ADVERTISE_SETTING,
  BACKGROUND_PEER_SILENCE_DISCONNECT_MS,
  DISCONNECT_READVERTISE_MS,
  FOREGROUND_SERVICE_DATA,
  HEALTH_INTERVAL_MS,
  PEER_SILENCE_DISCONNECT_MS,
  READVERTISE_AFTER_MS,
  REOPEN_AFTER_MS,
  STANDBY_SERVICE_DATA,
  createBleMailboxServer
} from '../src/lib/ble-server-core.mjs'

function createFakeBleEnvironment(options = {}) {
  let nowMs = 1000
  let nextTimerId = 1
  const timers = new Map()
  const events = []
  const advertisements = []
  let failAddCount = options.failAddCount || 0
  const rejectThreeArgAdv = !!options.rejectThreeArgAdv
  const strictSingleAdvertise = options.strictSingleAdvertise !== false

  let readCb = null
  let writeCb = null
  let connCb = null
  let lastResponse = null
  let advertiseCount = 0
  let currentlyAdvertising = false

  const gattInstance = {
    addService(svc) {
      if (failAddCount > 0) {
        failAddCount -= 1
        return false
      }
      events.push(['addService', svc.serviceUuid])
      return true
    },
    removeService(uuid) { events.push(['removeService', uuid]) },
    startAdvertising(setting, advData, scanResponse) {
      if (strictSingleAdvertise && currentlyAdvertising) {
        throw new Error('ADVERTISE_FAILED_ALREADY_STARTED')
      }
      if (rejectThreeArgAdv && arguments.length >= 3) {
        throw new Error('3-arg startAdvertising unsupported on legacy firmware')
      }
      currentlyAdvertising = true
      advertiseCount += 1
      const primaryUuid = (advData && Array.isArray(advData.serviceUuids) && advData.serviceUuids[0]) || ''
      const svcDataList = (scanResponse && scanResponse.serviceData) || (advData && advData.serviceData) || []
      const markerBytes = svcDataList.length > 0 ? Array.from(new Uint8Array(svcDataList[0].serviceValue)) : []
      advertisements.push({ setting, primaryUuid, markerBytes, hasScanResponse: !!scanResponse })
      events.push(['startAdvertising', primaryUuid || 'standby'])
    },
    stopAdvertising() {
      currentlyAdvertising = false
      events.push(['stopAdvertising'])
    },
    subscribeCharacteristicRead(obj) { readCb = obj.callback },
    unsubscribeCharacteristicRead() { readCb = null },
    subscribeCharacteristicWrite(obj) { writeCb = obj.callback },
    unsubscribeCharacteristicWrite() { writeCb = null },
    subscribeConnectStateChange(obj) { connCb = obj.callback },
    unsubscribeConnectStateChange() { connCb = null },
    sendResponse(resp) {
      lastResponse = resp
      events.push(['sendResponse', resp.transId, resp.status, new Uint8Array(resp.value).length])
    },
    close() {
      currentlyAdvertising = false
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
    getAdvertiseCount: () => advertiseCount,
    triggerConnectUsingTransId(deviceId, stateCode) {
      connCb({ deviceId, transId: stateCode })
    },
    triggerConnectUsingState(deviceId, stateCode) {
      connCb({ deviceId, state: stateCode })
    },
    phoneRead(transId = 1) {
      lastResponse = null
      readCb({ deviceId: 'AA:BB:CC:DD:EE:FF', transId, offset: 0 })
      return new Uint8Array(lastResponse.value)
    },
    phoneWrite(packet, transId = 2, needRsp = true) {
      lastResponse = null
      const copy = new Uint8Array(packet)
      writeCb({ deviceId: 'AA:BB:CC:DD:EE:FF', transId, offset: 0, needRsp, value: copy.buffer })
      return lastResponse
    }
  }
}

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
  assert.deepEqual(env.advertisements[0].markerBytes, FOREGROUND_SERVICE_DATA)
  assert.deepEqual(env.advertisements[0].setting, ADVERTISE_SETTING)

  env.triggerConnectUsingTransId('AA:BB:CC:DD:EE:FF', 2)
  assert.equal(server.isConnected(), true)

  const replyJson = JSON.stringify({
    v: 1,
    id: 'hello_1',
    type: 'hello-reply',
    phoneApp: '0.6.14',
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

  // Screen-off standby keeps connected session alive with IDLE frames rather than force-closing via BYE
  server.prepareExit()
  assert.equal(server.isConnected(), true)
  const idlePacket = env.phoneRead(299)
  assert.equal(parseFrame(idlePacket).type, TYPE_WATCH_IDLE)
  server.close()
})

test('promotes connection on GATT read/write when BlueOS skips subscribeConnectStateChange over existing ACL link, and recovers on peer silence', () => {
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

  // Case A: Phone attaches over pre-existing system BLE ACL link (no subscribeConnectStateChange fired)
  // and immediately writes TYPE_PHONE_RESET followed by reading MAILBOX_UUID.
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

  // Case B: Phone reconnects and writes TYPE_PHONE_RESET while watch still thought it was connected
  env.phoneWrite(buildPhoneResetFrame(), 30, true)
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

  // Case C: Phone stops polling in foreground -> watchdog recovers after PEER_SILENCE_DISCONNECT_MS
  const advBeforeSilence = env.getAdvertiseCount()
  env.advance(PEER_SILENCE_DISCONNECT_MS + HEALTH_INTERVAL_MS)
  assert.equal(server.isConnected(), false)
  assert.deepEqual(connectionChanges, [true, false])
  assert.ok(env.getAdvertiseCount() > advBeforeSilence)

  // Case D: Direct GATT read without prior write also promotes immediately and returns hello chunk 0 on first read
  const firstReadPacket = env.phoneRead(50)
  assert.equal(server.isConnected(), true)
  assert.equal(parseFrame(firstReadPacket).type, TYPE_WATCH_CHUNK)
  server.close()
})

test('prepareExit keeps connected GATT session alive across standby Doze, and stops old advertiser before switching standby <-> foreground', () => {
  const env = createFakeBleEnvironment({ rejectThreeArgAdv: true, strictSingleAdvertise: true })
  const connectionChanges = []
  let server = null
  server = createBleMailboxServer({
    ble: env.ble,
    schedule: env.schedule,
    cancelSchedule: env.cancelSchedule,
    now: env.now,
    hooks: {
      onConnectionChange(online) {
        connectionChanges.push(online)
        if (online) server.sendJson({ v: 1, id: 'hello_wake', type: 'hello' })
      }
    }
  })

  assert.equal(server.start(), true)
  assert.equal(server.lastError(), '')
  assert.equal(env.advertisements[env.advertisements.length - 1].primaryUuid, SERVICE_UUID)

  // 1. Disconnected screen-off switches cleanly from foreground to standby (calling stopAdvertising first!)
  server.prepareExit()
  assert.equal(server.isInBackground(), true)
  assert.equal(server.lastError(), '')
  assert.equal(server.stage(), 'standby_advertising')
  const standbyAdv = env.advertisements[env.advertisements.length - 1]
  assert.equal(standbyAdv.primaryUuid, '')
  assert.deepEqual(standbyAdv.markerBytes, STANDBY_SERVICE_DATA)
  assert.deepEqual(standbyAdv.setting, BACKGROUND_ADVERTISE_SETTING)

  // 2. Raising wrist while disconnected stops standby advertising first and switches back to SERVICE_UUID
  server.resumeForeground()
  assert.equal(server.isInBackground(), false)
  assert.equal(server.lastError(), '')
  assert.equal(server.stage(), 'advertising')
  const wakeAdv = env.advertisements[env.advertisements.length - 1]
  assert.equal(wakeAdv.primaryUuid, SERVICE_UUID)
  assert.deepEqual(wakeAdv.setting, ADVERTISE_SETTING)

  // 3. Once connected, screen-off standby keeps GATT connected even across 60s of phone Doze timer batching
  env.phoneWrite(buildPhoneResetFrame(), 1, true)
  assert.equal(server.isConnected(), true)
  server.prepareExit()
  assert.equal(server.isInBackground(), true)
  assert.equal(server.isServiceReady(), true)
  assert.equal(server.isConnected(), true)
  assert.equal(env.events.some(e => e[0] === 'removeService'), false)

  env.advance(60000)
  assert.equal(server.isConnected(), true, 'must tolerate phone screen-off Doze timer batching > 18s')

  // Raising wrist while still connected stays online immediately with zero reconnect gap
  server.resumeForeground()
  assert.equal(server.isConnected(), true)
  server.sendJson({ v: 1, id: 'status_instant', type: 'status' })
  const statusChunk = env.phoneRead(21)
  assert.equal(parseFrame(statusChunk).type, TYPE_WATCH_CHUNK)

  // If phone genuinely vanishes in background beyond BACKGROUND_PEER_SILENCE_DISCONNECT_MS, server recovers
  server.prepareExit()
  env.advance(BACKGROUND_PEER_SILENCE_DISCONNECT_MS + HEALTH_INTERVAL_MS)
  assert.equal(server.isConnected(), false)
  assert.equal(server.stage(), 'standby_advertising')
  assert.equal(server.lastError(), '')

  server.close()
  assert.equal(env.events.some(e => e[0] === 'removeService'), true, 'only close() unregisters SERVICE_UUID')
})

test('watchdog recovers failed addService and re-advertises after idle and disconnect without ALREADY_STARTED errors', () => {
  const env = createFakeBleEnvironment({ failAddCount: 1, strictSingleAdvertise: true })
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
  assert.equal(server.lastError(), '')
  const advAfterRecover = env.getAdvertiseCount()
  assert.ok(advAfterRecover >= 1)

  env.advance(READVERTISE_AFTER_MS + HEALTH_INTERVAL_MS)
  assert.equal(server.lastError(), '')
  assert.ok(env.getAdvertiseCount() > advAfterRecover)

  env.triggerConnectUsingState('AA:BB:CC:DD:EE:FF', 2)
  const advWhileConnected = env.getAdvertiseCount()
  env.advance(READVERTISE_AFTER_MS * 2)
  assert.equal(env.getAdvertiseCount(), advWhileConnected, 'must not re-advertise while connected')

  env.triggerConnectUsingState('AA:BB:CC:DD:EE:FF', 0)
  env.advance(DISCONNECT_READVERTISE_MS + 50)
  assert.equal(server.lastError(), '')
  assert.equal(env.getAdvertiseCount(), advWhileConnected + 1)
  server.close()
})
