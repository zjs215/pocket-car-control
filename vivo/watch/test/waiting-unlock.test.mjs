import test from 'node:test'
import assert from 'node:assert/strict'
import { createGarageController } from '../src/lib/garage-controller.mjs'

function makeTimedHarness() {
  let nowMs = 10000
  let seq = 1
  const timers = new Map()
  const outbound = []
  let shortCount = 0
  let lastRender = null
  let serviceReady = true

  const controller = createGarageController({
    transport: {
      sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))); return outbound.length },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return serviceReady },
      lastError() { return '' }
    },
    storage: {
      get(_k, cb) { cb('') },
      set() {}
    },
    appVersion: '0.9.0',
    appVersionCode: 10,
    deviceType: 'watch-square',
    exitApp() {},
    haptics: {
      short() { shortCount += 1 }
    },
    brightness: { setKeepScreenOn() {} },
    onRender(state) { lastRender = state },
    schedule(fn, ms) {
      const id = seq++
      timers.set(id, { due: nowMs + ms, fn })
      return id
    },
    cancelSchedule(id) { timers.delete(id) },
    now: () => nowMs
  })

  function advance(ms) {
    const end = nowMs + ms
    while (true) {
      let pickId = null
      let bestDue = Infinity
      for (const [id, item] of timers.entries()) {
        if (item.due <= end && item.due < bestDue) {
          bestDue = item.due
          pickId = id
        }
      }
      if (pickId === null) break
      const picked = timers.get(pickId)
      timers.delete(pickId)
      nowMs = picked.due
      picked.fn()
    }
    nowMs = end
  }

  return {
    controller,
    outbound,
    advance,
    getShortCount: () => shortCount,
    getRender: () => lastRender,
    setServiceReady(v) { serviceReady = v }
  }
}

function connectAndReady(h, features) {
  h.controller.onShow()
  h.controller.onConnectionChange(true)
  const helloReq = h.outbound[h.outbound.length - 1]
  assert.equal(helloReq.type, 'hello')

  h.controller.onPhoneMessage({
    v: 1,
    id: helloReq.id,
    type: 'hello-reply',
    phoneApp: '0.10.9',
    protocol: 1,
    features,
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    trigger: 'dialog',
    haptics: true
  })

  const statusReq = h.outbound[h.outbound.length - 1]
  h.controller.onPhoneMessage({
    v: 1,
    id: statusReq.id,
    type: 'reply',
    status: 'ready',
    mode: 'live',
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    vehicleName: '瑞虎8',
    mapped: ['lock'],
    available: ['lock'],
    controlLabels: { lock: '车锁' },
    controlDirections: { lock: 'unlock' },
    controlStates: { lock: 'ready' },
    vehicle: { totalKm: 420, motion: '已闭锁' }
  })
}

function queueWaitingUnlock(h, token, ackFields = {}) {
  h.controller.tapSlot('lock')
  const prepReq = h.outbound[h.outbound.length - 1]
  assert.equal(prepReq.type, 'prepare')

  h.controller.onPhoneMessage({
    v: 1,
    id: prepReq.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token,
    message: '解锁'
  })

  h.controller.confirmExecute()
  const execReq = h.outbound[h.outbound.length - 1]
  assert.equal(execReq.type, 'execute')
  assert.equal(execReq.supportsWaitingUnlock, true)

  const beforeAckShort = h.getShortCount()
  h.controller.onPhoneMessage({
    v: 1,
    id: execReq.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    message: '等待手机解锁 · 请在 20 秒内解锁手机',
    ...ackFields
  })
  assert.equal(h.getShortCount() - beforeAckShort, 1)
}

test('legacy phone without cancel_ack sends unconfirmed cancel hint instead of claiming cancelled prematurely', () => {
  const h = makeTimedHarness()
  connectAndReady(h, ['confirm', 'cancel', 'refresh', 'compact_execute_ack', 'waiting_unlock'])
  const token = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee'
  queueWaitingUnlock(h, token)
  assert.equal(h.getRender().waitingUnlockCancelable, true)

  h.controller.dismissConfirm()
  const cancelReq = h.outbound[h.outbound.length - 1]
  assert.equal(cancelReq.type, 'cancel')
  assert.equal(cancelReq.token, token)
  assert.equal(cancelReq.ack, undefined)
  assert.equal(h.getRender().waitingUnlockCancelable, false)
  assert.equal(h.getRender().toastText, '已发送取消请求，请在手机核对')
})

test('cancel_ack handshake waits for phone ack and distinguishes cancelled, already_dispatched, expired, timeout, dynamic TTL, and offline', () => {
  const fullFeatures = ['confirm', 'cancel', 'cancel_ack', 'refresh', 'compact_execute_ack', 'waiting_unlock']

  // 1) cancelled ack -> 1 short haptic pulse
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '11111111-2222-4333-8444-555555555555', { remainingMs: 20000, queueId: 7 })
    assert.equal(h.getRender().waitingUnlockCancelable, true)

    h.controller.dismissConfirm()
    const cancelReq = h.outbound[h.outbound.length - 1]
    assert.equal(cancelReq.type, 'cancel')
    assert.equal(cancelReq.ack, true)
    assert.equal(h.getRender().toastText, '正在取消…')

    const prevShort = h.getShortCount()
    h.controller.onPhoneMessage({
      v: 1,
      id: cancelReq.id,
      type: 'cancel_ack',
      status: 'cancelled',
      message: '已取消锁屏待续发'
    })
    h.advance(200)
    assert.equal(h.getRender().toastText, '已取消锁屏待续发')
    assert.equal(h.getShortCount() - prevShort, 1)
  }

  // 2) already_dispatched ack -> double-pulse failure haptic
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '22222222-3333-4444-8555-666666666666', { remainingMs: 30000, queueId: 8 })
    h.controller.dismissConfirm()
    const cancelReq = h.outbound[h.outbound.length - 1]
    const prevShort = h.getShortCount()
    h.controller.onPhoneMessage({
      v: 1,
      id: cancelReq.id,
      type: 'cancel_ack',
      status: 'already_dispatched'
    })
    h.advance(200)
    assert.equal(h.getRender().toastText, '指令已转交官方 App，无法撤回')
    assert.equal(h.getShortCount() - prevShort, 2)
  }

  // 3) expired ack -> double-pulse failure haptic
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '33333333-4444-4555-8666-777777777777', { remainingMs: 30000, queueId: 9 })
    h.controller.dismissConfirm()
    const cancelReq = h.outbound[h.outbound.length - 1]
    const prevShort = h.getShortCount()
    h.controller.onPhoneMessage({
      v: 1,
      id: cancelReq.id,
      type: 'cancel_ack',
      status: 'expired'
    })
    h.advance(200)
    assert.equal(h.getRender().toastText, '锁屏待续发已过期或已结束')
    assert.equal(h.getShortCount() - prevShort, 2)
  }

  // 4) 5s ack timeout -> '取消未送达，请在手机核对'
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '44444444-5555-4666-8777-888888888888', { remainingMs: 20000, queueId: 10 })
    h.controller.dismissConfirm()
    assert.equal(h.getRender().toastText, '正在取消…')
    const prevShort = h.getShortCount()
    h.advance(5200)
    assert.equal(h.getRender().toastText, '取消未送达，请在手机核对')
    assert.equal(h.getShortCount() - prevShort, 2)
  }

  // 5) Dynamic 20s TTL expiry (instead of hardcoded 60s)
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '55555555-6666-4777-8888-999999999999', { remainingMs: 20000, queueId: 11 })
    assert.equal(h.getRender().waitingUnlockCancelable, true)
    h.advance(1500)
    const statusPoll = h.outbound[h.outbound.length - 1]
    if (statusPoll.type === 'status') {
      h.controller.onPhoneMessage({
        v: 1,
        id: statusPoll.id,
        type: 'reply',
        status: 'ready',
        mode: 'live',
        brand: 'CHERY',
        lockedQueueRemainingMs: 18500,
        lockedQueueId: 11,
        mapped: ['lock'],
        available: ['lock'],
        controlDirections: { lock: 'unlock' },
        vehicle: { totalKm: 420 }
      })
    }
    h.advance(18499)
    assert.equal(h.getRender().waitingUnlockCancelable, true)
    h.advance(1)
    assert.equal(h.getRender().waitingUnlockCancelable, false)
  }

  // 6) Offline before cancel immediately reports undelivered without sending wire packet
  {
    const h = makeTimedHarness()
    connectAndReady(h, fullFeatures)
    queueWaitingUnlock(h, '66666666-7777-4888-8999-000000000000', { remainingMs: 20000, queueId: 12 })
    h.controller.onConnectionChange(false)
    const countBefore = h.outbound.length
    h.controller.dismissConfirm()
    assert.equal(h.outbound.length, countBefore)
    assert.equal(h.getRender().toastText, '取消未送达，请在手机核对')
  }
})
