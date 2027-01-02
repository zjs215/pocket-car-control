import test from 'node:test'
import assert from 'node:assert/strict'

import * as protocol from '../entry/src/main/js/MainAbility/lib/wear-session-core.mjs'
import { createGarageController as createController } from '../entry/src/main/js/MainAbility/lib/garage-controller.mjs'

const { TIER3_CONFIRM_TOKEN } = protocol
const createGarageController = options => createController(options, protocol)

function createHarness() {
  const outbound = []
  const unlinked = []
  const kv = {}
  let rendered = null
  let pulses = 0

  const controller = createGarageController({
    appVersion: '0.1.0',
    appVersionCode: 1,
    deviceType: 'watch-round',
    haptics: { short() { pulses += 1 } },
    storage: {
      get(key, cb) { cb(kv[key] || '') },
      set(key, val) { kv[key] = val }
    },
    fileStore: {
      unlink(uri) { unlinked.push(uri) }
    },
    transport: {
      sendJson(msg) { outbound.push(JSON.parse(JSON.stringify(msg))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      fingerprintMode() { return 'auto' },
      activeFingerprintLabel() { return '自动 · v3 签名 (CC0C3A4B…)' },
      setFingerprintConfig() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    onRender(state) { rendered = state },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 1700000000000
  })

  controller.onShow()
  controller.onConnectionChange(true)
  const helloId = outbound[0].id
  controller.onPhoneMessage({
    v: 1,
    id: helloId,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '0.10.7',
    brand: 'GEELY',
    brandName: '吉利银河',
    features: [
      'confirm', 'cancel', 'refresh', 'car_image', 'theme', 'band_display',
      'theme_asset', 'open_phone', 'compact_execute_ack', 'theme_sync_status',
      'waiting_unlock', 'switch_vehicle'
    ]
  })
  return { controller, outbound, unlinked, kv, getRendered: () => rendered, getPulses: () => pulses }
}

test('syncs real vehicle cutout PNG via MESSAGE_TYPE_FILE and enforces 4-car LRU unlink eviction', () => {
  const h = createHarness()
  const statusReqId = h.outbound.at(-1).id

  h.controller.onPhoneMessage({
    v: 1,
    id: statusReqId,
    type: 'reply',
    status: 'ready',
    vehicleName: '银河 E5',
    carImageHash: 'hashCar001',
    vehicle: { totalKm: 420, electricKm: 420, electricPercent: 84, updatedAt: 1700000000000 },
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate']
  })

  // Must send car_image request
  const carReq = h.outbound.find(m => m.type === 'car_image' && m.hash === 'hashCar001')
  assert.ok(carReq, 'expected car_image request for hashCar001')
  assert.equal(h.getRendered().showCarImage, false)

  // Deliver file via Wear Engine MESSAGE_TYPE_FILE
  h.controller.onFileReceived('pcc_car_hashCar001.png', 'internal://app/pcc_car_hashCar001.png')
  assert.equal(h.getRendered().showCarImage, true)
  assert.equal(h.getRendered().carImage, 'internal://app/pcc_car_hashCar001.png')

  // Cycle through 4 more cars -> 5th car must evict hashCar001 from disk via fileStore.unlink!
  for (const nextHash of ['hashCar002', 'hashCar003', 'hashCar004', 'hashCar005']) {
    h.controller.onPhoneMessage({
      v: 1,
      id: 'push',
      type: 'reply',
      status: 'ready',
      carImageHash: nextHash,
      vehicle: { totalKm: 300, updatedAt: 1700000000000 },
      mapped: ['lock'],
      available: ['lock']
    })
    h.controller.onFileReceived(`pcc_car_${nextHash}.png`, `internal://app/pcc_car_${nextHash}.png`)
  }
  assert.deepEqual(h.unlinked, ['internal://app/pcc_car_hashCar001.png'])
  assert.equal(h.getRendered().carImage, 'internal://app/pcc_car_hashCar005.png')
})

test('syncs online theme day+night wallpapers via MESSAGE_TYPE_FILE and reports themeSync applied status', () => {
  const h = createHarness()
  const syncToken = '123e4567-e89b-12d3-a456-426614174099'

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    theme: {
      themeId: 'classic',
      mode: 'fixed',
      variant: 'day',
      dayStartMinute: 360,
      nightStartMinute: 1080,
      syncToken,
      online: { id: 'aurora-lake', version: 2, title: '极光冰湖' }
    },
    vehicle: { totalKm: 510, updatedAt: 1700000000000 },
    mapped: ['lock'],
    available: ['lock']
  })

  const themeReqs = h.outbound.filter(m => m.type === 'theme_asset')
  assert.equal(themeReqs.length, 2)
  assert.deepEqual(themeReqs.map(r => r.role).sort(), ['vela-day', 'vela-night'])

  // Deliver day & night PNG files -> controller auto-reports themeSync: [syncToken, 'applied']
  h.controller.onFileReceived('pcc_theme_aurora-lake_v2_day.png', 'internal://app/pcc_theme_aurora-lake_v2_day.png')
  h.controller.onFileReceived('pcc_theme_aurora-lake_v2_night.png', 'internal://app/pcc_theme_aurora-lake_v2_night.png')

  assert.equal(h.getRendered().themeArt, 'internal://app/pcc_theme_aurora-lake_v2_day.png')
  assert.equal(h.getRendered().themeDay, true)
  const reportStatus = h.outbound.at(-1)
  assert.equal(reportStatus.type, 'status')
  assert.deepEqual(reportStatus.themeSync, [syncToken, 'applied'])
})

test('supports #429 direct confirmation-free execution, #401 waiting_unlock cancel, #407 multi-vehicle switch & tier3_confirm, and two_wheel scooter bars', () => {
  const h = createHarness()

  // Two-wheel scooter + multi-vehicle roster + tier3_confirm guard
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    vehicleId: 'veh_1',
    vehicleName: '九号猎户座',
    vehicleType: 'two_wheel',
    vehicleGuard: 'tier3_confirm',
    vehicles: [
      { id: 'veh_1', name: '九号猎户座', type: 'two_wheel', metric: '68 km', guard: 'tier3_confirm' },
      { id: 'veh_2', name: '极氪 001', type: 'car', metric: '520 km' }
    ],
    vehicle: { totalKm: 68, electricKm: 68, electricPercent: 85, fuelKm: 300, fuelPercent: 50, updatedAt: 1700000000000 },
    mapped: ['lock'],
    available: ['lock']
  })

  // Two-wheel vehicle must strip fuel bars
  assert.equal(h.getRendered().energyItems.length, 1)
  assert.equal(h.getRendered().energyItems[0].id, 'electric')
  assert.equal(h.getRendered().canSwitchVehicles, true)

  // Tapping slot under tier3_confirm opens twin-vehicle switch confirmation modal instead of prepare
  h.controller.tapSlot('lock')
  assert.equal(h.getRendered().confirmVisible, true)
  assert.equal(h.getRendered().confirmToken, TIER3_CONFIRM_TOKEN)
  h.controller.confirmExecute()
  const cfmSw = h.outbound.at(-1)
  assert.equal(cfmSw.type, 'confirm_vehicle_switch')
  assert.equal(cfmSw.vehicleId, 'veh_1')

  // Clear guard and test #429 confirmationRequired: false direct execution + #401 waiting_unlock cancel
  h.controller.onPhoneMessage({
    v: 1,
    id: cfmSw.id,
    type: 'reply',
    status: 'ready',
    vehicleId: 'veh_1',
    vehicleGuard: '',
    vehicle: { totalKm: 68, electricPercent: 85, updatedAt: 1700000000000 },
    mapped: ['lock'],
    available: ['lock'],
    lockState: 'locked'
  })

  h.controller.tapSlot('lock')
  const prep = h.outbound.at(-1)
  assert.equal(prep.type, 'prepare')
  const execToken = '123e4567-e89b-12d3-a456-426614174088'
  // Phone returns confirmationRequired: false -> watch immediately sends execute without showing confirm dialog!
  h.controller.onPhoneMessage({
    v: 1,
    id: prep.id,
    type: 'reply',
    status: 'confirm',
    token: execToken,
    confirmationRequired: false
  })
  assert.equal(h.getRendered().confirmVisible, false)
  const exec = h.outbound.at(-1)
  assert.equal(exec.type, 'execute')
  assert.equal(exec.token, execToken)
  assert.equal(exec.supportsWaitingUnlock, true)

  // Phone is locked -> returns waiting_unlock -> watch arms 60s cancel banner
  h.controller.onPhoneMessage({
    v: 1,
    id: exec.id,
    type: 'execute_ack',
    status: 'waiting_unlock',
    message: '手机已锁屏，解锁后 60 秒内自动执行'
  })
  assert.equal(h.getRendered().waitingUnlockCancelable, true)

  // User taps cancel banner on watch -> sends cancel packet with execToken
  assert.equal(h.controller.cancelWaitingUnlock(), true)
  const cancelMsg = h.outbound.at(-1)
  assert.equal(cancelMsg.type, 'cancel')
  assert.equal(cancelMsg.token, execToken)
  assert.equal(h.getRendered().waitingUnlockCancelable, false)

  // Multi-vehicle switch from wrist garage
  assert.equal(h.controller.selectVehicle('veh_2'), true)
  const swMsg = h.outbound.at(-1)
  assert.equal(swMsg.type, 'switch_vehicle')
  assert.equal(swMsg.vehicleId, 'veh_2')
})

test('handles BYD stateless SEPARATE_BUTTONS dual-lock and Landian companion controlLabels icons', () => {
  const h = createHarness()

  // 1. BYD stateless dual-lock (lockState = '')
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    brand: 'BYD',
    brandName: '比亚迪',
    vehicleName: '秦L DM-i',
    lockState: '',
    vehicle: { totalKm: 836, electricPercent: 90, fuelPercent: 80, updatedAt: 1700000000000 },
    mapped: ['unlock', 'lock', 'climate', 'find'],
    available: ['unlock', 'lock', 'climate', 'find'],
    controlDirections: { lock: 'lock', climate: 'open' },
    controlLabels: { lock: '上锁', climate: '开空调', find: '鸣笛' }
  })

  const bydSlots = h.getRendered().slots
  assert.deepEqual(bydSlots.map(s => [s.id, s.label, s.ready, s.active, s.icon]), [
    ['unlock', '解锁', true, false, 'common/images/lock-open.png'],
    ['lock', '上锁', true, false, 'common/images/lock.png'],
    ['climate', '开空调', true, false, 'common/images/climate.png'],
    ['find', '鸣笛', true, false, 'common/images/find.png']
  ])

  h.controller.tapSlot('unlock')
  assert.equal(h.outbound.at(-1).type, 'prepare')
  assert.equal(h.outbound.at(-1).action, 'unlock')
  assert.equal(h.outbound.at(-1).controlDirection, undefined)

  // 2. Seres Landian 5-slot with companion li_left = '鸣笛'
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'blocked',
    message: 'reset'
  })
  h.controller.onPhoneMessage({
    v: 1,
    id: 'push_landian',
    type: 'reply',
    status: 'ready',
    brand: 'LANDIAN',
    brandName: '赛力斯蓝电',
    vehicleName: '蓝电 E5',
    lockState: 'unlocked',
    dial: { slots: 5 },
    vehicle: { totalKm: 620, updatedAt: 1700000001000 },
    mapped: ['climate', 'lock', 'window_open', 'find', 'li_left'],
    available: ['climate', 'lock', 'window_open', 'find', 'li_left'],
    controlDirections: { climate: 'open', lock: 'lock', window_open: 'open' },
    tapActions: ['li_left'],
    controlLabels: { find: '闪灯', li_left: '鸣笛' }
  })

  const ldSlots = h.getRendered().slots
  assert.deepEqual(ldSlots.map(s => [s.id, s.label, s.active, s.icon]), [
    ['climate', '开空调', false, 'common/images/climate.png'],
    ['lock', '上锁', true, 'common/images/lock-open.png'],
    ['window_open', '窗全开', false, 'common/images/window_open.png'],
    ['find', '闪灯', false, 'common/images/find.png'],
    ['li_left', '鸣笛', false, 'common/images/find.png']
  ])
})

test('dial.car === "off" suppresses car_image requests and hides previously received car photo', () => {
  const h = createHarness()
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound.at(-1).id,
    type: 'reply',
    status: 'ready',
    vehicleName: '银河 E5',
    carImageHash: 'hashOff001',
    dial: { car: 'off' },
    vehicle: { totalKm: 420, motion: '正在充电 · 预计剩余 1 小时 25 分钟充满', updatedAt: 1700000000000 },
    mapped: ['lock'],
    available: ['lock']
  })
  assert.equal(h.outbound.some(m => m.type === 'car_image'), false)
  assert.equal(h.getRendered().showCarImage, false)
  assert.equal(h.getRendered().motionDisplay, '充电 · 剩1小时25分')
})
