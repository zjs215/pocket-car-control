import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  ACTIONS,
  MIN_PHONE_APP,
  PROTOCOL_VERSION,
  createGarageController
} from '../src/lib/garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '../../..')
const fixtures = JSON.parse(
  fs.readFileSync(path.join(repoRoot, 'protocol/band-message-v1-fixtures.json'), 'utf8')
)

test('BlueOS synced wear-session-core matches canonical protocol/wear-garage-session-core.mjs', () => {
  const canonical = fs.readFileSync(path.join(repoRoot, 'protocol/wear-garage-session-core.mjs'), 'utf8').replace(/\r\n/g, '\n')
  const synced = fs.readFileSync(path.join(__dirname, '../src/lib/wear-session-core.mjs'), 'utf8').replace(/\r\n/g, '\n')
  assert.equal(synced.endsWith(canonical), true, 'run node scripts/sync-wear-session-core.mjs to sync BlueOS session core')
})

test('BlueOS action table and session state machine conform to shared 5-end BandMessage v1 contract', () => {
  assert.equal(PROTOCOL_VERSION, fixtures.meta.protocolVersion)
  assert.equal(MIN_PHONE_APP, fixtures.meta.minPhoneApp)
  assert.deepEqual(
    ACTIONS,
    fixtures.actions.map(item => [item.id, item.wearLabel])
  )

  const outbound = []
  let rendered = null
  let pulses = 0
  const controller = createGarageController({
    appVersion: '0.7.7',
    appVersionCode: 148,
    deviceType: 'watch-square',
    haptics: { short() { pulses += 1 } },
    transport: {
      sendJson(msg) { outbound.push(JSON.parse(JSON.stringify(msg))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    onRender(state) { rendered = state },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 100001
  })

  controller.onShow()
  controller.onConnectionChange(true)
  assert.equal(outbound[0].type, 'hello')
  assert.equal(outbound[0].bandApp, '0.7.7')
  assert.equal(outbound[0].minPhoneApp, fixtures.meta.minPhoneApp)
  assert.equal(outbound[0].screen, 'square')

  controller.onPhoneMessage({ ...fixtures.phoneMessages.helloReply, id: outbound[0].id })
  assert.equal(rendered.connectionOnline, true)
  assert.equal(outbound[1].type, 'status')

  const hybridCase = fixtures.phoneMessages.statusReadyHybrid
  controller.onPhoneMessage({ ...hybridCase.payload, id: outbound[1].id })
  assert.equal(rendered.vehicleName, hybridCase.expected.vehicleName)
  assert.equal(rendered.heroValue, hybridCase.expected.heroValue)
  assert.equal(rendered.heroUnit, hybridCase.expected.heroUnit)
  assert.equal(rendered.motion, hybridCase.expected.motion)
  assert.deepEqual(rendered.slots.map(s => s.id), hybridCase.expected.slotIds)
  assert.deepEqual(rendered.slots.map(s => s.label), hybridCase.expected.slotLabels)

  controller.tapSlot('lock')
  const prep = outbound.at(-1)
  assert.equal(prep.type, 'prepare')
  assert.equal(prep.action, 'lock')
  assert.equal(prep.controlDirection, 'unlock')

  controller.onPhoneMessage({ ...fixtures.phoneMessages.prepareConfirmReply, id: prep.id })
  assert.equal(rendered.confirmVisible, true)
  assert.equal(rendered.confirmToken, fixtures.phoneMessages.prepareConfirmReply.token)

  controller.confirmExecute()
  const exec = outbound.at(-1)
  assert.equal(exec.type, 'execute')
  assert.equal(exec.token, fixtures.phoneMessages.prepareConfirmReply.token)
  assert.equal(exec.compactAck, true)

  const pulsesBeforeAck = pulses
  controller.onPhoneMessage({ ...fixtures.phoneMessages.executeAckDispatched, id: exec.id })
  assert.equal(rendered.confirmVisible, false)
  assert.equal(rendered.toastText, fixtures.phoneMessages.executeAckDispatched.message)
  assert.equal(pulses, pulsesBeforeAck + 1, 'dispatched execute_ack must trigger single success pulse')

  const dialCase = fixtures.phoneMessages.statusReadyDialPct
  controller.onPhoneMessage(dialCase.payload)
  assert.equal(rendered.vehicleName, dialCase.expected.vehicleName)
  assert.equal(rendered.heroValue, dialCase.expected.heroValue)
  assert.equal(rendered.heroUnit, dialCase.expected.heroUnit)
  assert.equal(rendered.energyItems.length, 0)
  assert.equal(rendered.showTitle, dialCase.expected.showTitle)
  assert.equal(rendered.textScale, dialCase.expected.textScale)
  assert.equal(rendered.motion, dialCase.expected.motion)
  assert.deepEqual(rendered.slots.map(s => s.label), dialCase.expected.slotLabels)

  const beforeSwitch = outbound.length
  controller.onPhoneMessage(fixtures.phoneMessages.brandSwitchConfigPush)
  assert.equal(rendered.longPressEnabled, true)
  assert.equal(rendered.hapticsEnabled, false)
  assert.equal(rendered.slots.length, 0)
  assert.equal(outbound.length, beforeSwitch + 1)
  assert.equal(outbound.at(-1).type, 'status')
})

import { acceptsPrepareDirection } from '../src/lib/wear-session-core.mjs'

test('acceptsPrepareDirection matches BandMessage v1 prepareDirections across all 26 actions and omits trunk controlDirection on prepare', () => {
  for (const entry of fixtures.actions) {
    const allowed = new Set(entry.prepareDirections)
    for (const candidate of ['lock', 'unlock', 'open', 'close']) {
      assert.equal(
        acceptsPrepareDirection(entry.id, candidate),
        allowed.has(candidate),
        `prepareDirections mismatch for ${entry.id} (${candidate})`
      )
    }
  }

  const outbound = []
  let rendered = null
  const controller = createGarageController({
    appVersion: '0.7.7',
    appVersionCode: 148,
    deviceType: 'watch-round',
    transport: {
      sendJson(msg) { outbound.push(JSON.parse(JSON.stringify(msg))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    onRender(state) { rendered = state },
    schedule() { return 1 },
    cancelSchedule() {},
    now: () => 200001
  })
  controller.onShow()
  controller.onConnectionChange(true)
  controller.onPhoneMessage({ ...fixtures.phoneMessages.helloReply, id: outbound[0].id })
  // BYD stateless separate-lock with unlock hidden in Dial Studio + directional trunk
  controller.onPhoneMessage({
    v: 1,
    id: outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'BYD',
    brandName: '比亚迪',
    vehicleId: 'veh_byd_1',
    vehicleName: '宋Pro DM-i',
    lockState: '',
    mapped: ['lock', 'trunk', 'climate', 'find'],
    available: ['lock', 'trunk', 'climate', 'find'],
    controlDirections: { lock: 'lock', trunk: 'open', climate: 'open' },
    controlLabels: { lock: '上锁', find: '鸣笛' },
    vehicle: { totalKm: 658, electricPercent: 82, fuelPercent: 59, motion: '', updatedLabel: '08:17', updatedAt: 1767226620000 }
  })

  assert.equal(rendered.slots[0].label, '上锁')
  assert.equal(rendered.slots[0].icon.endsWith('/lock.png'), true, 'stateless separate lock without unlock slot must keep closed lock icon')
  assert.equal(rendered.slots[0].active, false)
  assert.equal(rendered.slots[1].label, '开后备箱')

  controller.tapSlot('trunk')
  const trunkPrep = outbound.at(-1)
  assert.equal(trunkPrep.type, 'prepare')
  assert.equal(trunkPrep.action, 'trunk')
  assert.equal(trunkPrep.controlDirection, undefined)
})
