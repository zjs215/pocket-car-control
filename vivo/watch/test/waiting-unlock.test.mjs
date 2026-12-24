import test from 'node:test'
import assert from 'node:assert/strict'
import { createGarageController } from '../src/lib/garage-controller.mjs'

test('waiting_unlock capability negotiates in execute, fires short haptic, and cancels queued phone action', () => {
  const outbound = []
  let shortCount = 0
  let failCount = 0
  let lastRender = null

  const controller = createGarageController({
    transport: {
      sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))); return outbound.length },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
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
      short() { shortCount += 1 },
      failure() { failCount += 1 }
    },
    brightness: { setKeepScreenOn() {} },
    onRender(state) { lastRender = state },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 10000
  })

  controller.onShow()
  controller.onConnectionChange(true)
  const helloReq = outbound[outbound.length - 1]
  assert.equal(helloReq.type, 'hello')

  controller.onPhoneMessage({
    v: 1,
    id: helloReq.id,
    type: 'hello-reply',
    phoneApp: '0.10.1',
    protocol: 1,
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack', 'waiting_unlock'],
    brand: 'CHERY',
    brandName: '奇瑞汽车',
    trigger: 'dialog',
    haptics: true
  })

  const statusReq = outbound[outbound.length - 1]
  controller.onPhoneMessage({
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

  controller.tapSlot('lock')
  const prepReq = outbound[outbound.length - 1]
  assert.equal(prepReq.type, 'prepare')

  const token = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee'
  controller.onPhoneMessage({
    v: 1,
    id: prepReq.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token,
    message: '解锁'
  })

  controller.confirmExecute()
  const execReq = outbound[outbound.length - 1]
  assert.equal(execReq.type, 'execute')
  assert.equal(execReq.supportsWaitingUnlock, true)

  const prevShort = shortCount
  controller.onPhoneMessage({
    v: 1,
    id: execReq.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    message: '等待手机解锁 · 请在 30 秒内解锁手机'
  })

  assert.equal(failCount, 0)
  assert.ok(shortCount > prevShort)
  assert.equal(lastRender.waitingUnlockCancelable, true)

  controller.dismissConfirm()
  const cancelReq = outbound[outbound.length - 1]
  assert.equal(cancelReq.type, 'cancel')
  assert.equal(cancelReq.token, token)
  assert.equal(lastRender.waitingUnlockCancelable, false)
})
