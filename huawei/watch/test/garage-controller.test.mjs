import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import { FORM_CARD_STORAGE_KEY, createGarageController } from '../entry/src/main/ets/lib/garage-controller.js'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const fixturesPath = path.resolve(__dirname, '../../../protocol/band-message-v1-fixtures.json')
const fixtures = JSON.parse(fs.readFileSync(fixturesPath, 'utf8'))

test('Stage GarageController runs full BandMessage v1 E2E, syncs Form Kit wrist card, and handles Crown + Smart Gesture pinch', () => {
  const sentPayloads = []
  const kvStore = {}
  const unlinkedFiles = []
  const cardSnapshots = []

  const mockTransport = {
    resumeForeground() { return true },
    prepareExit() {},
    close() {},
    sendJson(obj) {
      sentPayloads.push(typeof obj === 'string' ? JSON.parse(obj) : JSON.parse(JSON.stringify(obj)))
      return true
    },
    notifyRequestTimeout() { return false },
    setFingerprintConfig() {},
    fingerprintMode() { return 'auto' },
    customFingerprint() { return '' },
    activeFingerprintLabel() { return '自动 · 安卓 v3 (CC0C3A4B…)' },
    lastError() { return '' }
  }

  const ctrl = createGarageController({
    transport: mockTransport,
    storage: {
      get(k, cb) { cb(kvStore[k] || '') },
      set(k, v) { kvStore[k] = v }
    },
    fileStore: {
      unlink(uri) { unlinkedFiles.push(uri) }
    },
    formCardSink: {
      publishCardSnapshot(summary) { cardSnapshots.push(summary) }
    },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 1700000005000,
    deviceType: 'watch-round',
    appVersion: '0.1.0',
    appVersionCode: 1000100
  })

  ctrl.onShow()
  ctrl.onConnectionChange(true)
  assert.equal(sentPayloads.at(-1).type, 'hello')
  assert.equal(sentPayloads.at(-1).bandApp, '0.1.0')

  ctrl.onPhoneMessage(JSON.stringify({
    ...fixtures.phoneMessages.helloReply,
    id: sentPayloads.at(-1).id
  }))
  assert.equal(sentPayloads.at(-1).type, 'status')

  ctrl.onPhoneMessage(JSON.stringify({
    ...fixtures.phoneMessages.statusReadyHybrid.payload,
    id: sentPayloads.at(-1).id,
    vehicleId: 'car_1',
    vehicles: [
      { id: 'car_1', name: '问界 M9', type: 'car', brand: 'AITO', metric: '612 km' },
      { id: 'car_2', name: '星舰 7', type: 'car', brand: 'GEELY', metric: '520 km' }
    ]
  }))

  const state = ctrl.getState()
  assert.equal(state.hasVehicleData, true)
  assert.equal(state.heroValue, fixtures.phoneMessages.statusReadyHybrid.expected.heroValue)
  assert.equal(state.canSwitchVehicles, true)

  // Verify Form Kit wrist card snapshot published & persisted
  assert.ok(cardSnapshots.length >= 1)
  assert.equal(cardSnapshots.at(-1).hasVehicleData, true)
  assert.equal(cardSnapshots.at(-1).heroValue, state.heroValue)
  assert.ok(kvStore[FORM_CARD_STORAGE_KEY].includes(state.heroValue))

  // Verify Digital Crown flips two-page cockpit cleanly
  ctrl.setTwoPageEnabled(true)
  if (sentPayloads.at(-1).type === 'status') {
    ctrl.onPhoneMessage(JSON.stringify({
      ...fixtures.phoneMessages.statusReadyHybrid.payload,
      id: sentPayloads.at(-1).id
    }))
  }
  assert.equal(ctrl.getState().watchPage, 0)
  assert.equal(ctrl.onCrownRotate(20), false)
  assert.equal(ctrl.onCrownRotate(20), true) // 40 deg >= 36 threshold -> flips to page 1 (controls)
  assert.equal(ctrl.getState().watchPage, 1)
  assert.equal(ctrl.onCrownRotate(-40), true)
  assert.equal(ctrl.getState().watchPage, 0)
  ctrl.setTwoPageEnabled(false)
  if (sentPayloads.at(-1).type === 'status') {
    ctrl.onPhoneMessage(JSON.stringify({
      ...fixtures.phoneMessages.statusReadyHybrid.payload,
      id: sentPayloads.at(-1).id
    }))
  }

  // Verify Smart Gesture double-pinch confirms pending control dialog
  ctrl.tapSlot('lock')
  const prep = sentPayloads.at(-1)
  assert.equal(prep.type, 'prepare')
  ctrl.onPhoneMessage(JSON.stringify({
    ...fixtures.phoneMessages.prepareConfirmReply,
    id: prep.id
  }))
  assert.equal(ctrl.getState().confirmVisible, true)
  assert.equal(ctrl.onSmartGestureConfirm(), true)
  const exec = sentPayloads.at(-1)
  assert.equal(exec.type, 'execute')

  // Verify waiting_unlock + Smart Gesture pinch cancel
  ctrl.onPhoneMessage(JSON.stringify({
    v: 1,
    id: exec.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    remainingMs: 30000,
    queueId: 5,
    message: '请解锁手机继续执行'
  }))
  assert.equal(ctrl.getState().waitingUnlockCancelable, true)
  assert.equal(ctrl.onSmartGestureConfirm(), true)
  assert.equal(sentPayloads.at(-1).type, 'cancel')

  // Verify 4-car LRU sandbox file:// eviction
  for (const h of ['carHash01', 'carHash02', 'carHash03', 'carHash04', 'carHash05']) {
    ctrl.onPhoneMessage(JSON.stringify({
      v: 1,
      id: 'push_' + h,
      type: 'reply',
      status: 'ready',
      carImageHash: h,
      vehicle: { totalKm: 500, updatedAt: 1700000000000 },
      mapped: ['lock'],
      available: ['lock']
    }))
    ctrl.onFileReceived(`pcc_car_${h}.png`, `file:///data/storage/el2/base/haps/entry/files/pcc_assets/pcc_car_${h}.png`)
  }
  assert.deepEqual(unlinkedFiles, ['file:///data/storage/el2/base/haps/entry/files/pcc_assets/pcc_car_carHash01.png'])
  assert.equal(ctrl.getState().carImage, 'file:///data/storage/el2/base/haps/entry/files/pcc_assets/pcc_car_carHash05.png')
  ctrl.onDestroy()
})
