import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  ACTIONS,
  MIN_PHONE_APP,
  PROTOCOL_VERSION,
  createZeppGarageController
} from '../shared/zepp-garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '../..')
const fixtures = JSON.parse(
  fs.readFileSync(path.join(repoRoot, 'protocol/band-message-v1-fixtures.json'), 'utf8')
)

test('Zepp synced wear-session-core matches canonical protocol/wear-garage-session-core.mjs', () => {
  const canonical = fs.readFileSync(path.join(repoRoot, 'protocol/wear-garage-session-core.mjs'), 'utf8').replace(/\r\n/g, '\n')
  const synced = fs.readFileSync(path.join(__dirname, '../shared/wear-session-core.mjs'), 'utf8').replace(/\r\n/g, '\n')
  assert.equal(synced.endsWith(canonical), true, 'run node scripts/sync-wear-session-core.mjs to sync Zepp session core')
})

test('Zepp action table and session state machine conform to shared 5-end BandMessage v1 contract', async () => {
  assert.equal(PROTOCOL_VERSION, fixtures.meta.protocolVersion)
  assert.equal(MIN_PHONE_APP, fixtures.meta.minPhoneApp)
  assert.deepEqual(
    ACTIONS,
    fixtures.actions.map(item => [item.id, item.wearLabel])
  )

  const wireOutbound = []
  let pulses = 0
  let nextReplyFactory = null
  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.1.0',
    appVersionCode: 1,
    haptics: { short() { pulses += 1 } },
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') {
          return { ok: true, state: 'paired' }
        }
        if (req.method === 'BAND_MESSAGE') {
          const parsed = JSON.parse(req.payload)
          wireOutbound.push(parsed)
          if (nextReplyFactory) {
            const messages = nextReplyFactory(parsed)
            if (messages) return { ok: true, state: 'paired', messages }
          }
          return { ok: true, state: 'paired', messages: [] }
        }
        return { ok: true }
      }
    },
    schedule: () => 1,
    cancelSchedule: () => {},
    now: () => 100001
  })

  nextReplyFactory = (msg) => {
    if (msg.type === 'hello') {
      return [JSON.stringify({ ...fixtures.phoneMessages.helloReply, id: msg.id })]
    }
    if (msg.type === 'status') {
      return [JSON.stringify({ ...fixtures.phoneMessages.statusReadyHybrid.payload, id: msg.id })]
    }
    return []
  }

  ctrl.onShow()
  await new Promise(r => setTimeout(r, 20))
  assert.equal(wireOutbound[0].type, 'hello')
  assert.equal(wireOutbound[0].screen, 'round')

  const hybridExpected = fixtures.phoneMessages.statusReadyHybrid.expected
  let state = ctrl.getState()
  assert.equal(state.connectionOnline, true)
  assert.equal(state.vehicleName, hybridExpected.vehicleName)
  assert.equal(state.heroValue, hybridExpected.heroValue)
  assert.equal(state.heroUnit, hybridExpected.heroUnit)
  assert.equal(state.motion, hybridExpected.motion)
  assert.deepEqual(state.slots.map(s => s.id), hybridExpected.slotIds)
  assert.deepEqual(state.slots.map(s => s.label), hybridExpected.slotLabels)

  nextReplyFactory = (msg) => {
    if (msg.type === 'prepare') {
      return [JSON.stringify({ ...fixtures.phoneMessages.prepareConfirmReply, id: msg.id })]
    }
    if (msg.type === 'execute') {
      return [JSON.stringify({ ...fixtures.phoneMessages.executeAckDispatched, id: msg.id })]
    }
    return []
  }

  ctrl.tapSlot('lock')
  await new Promise(r => setTimeout(r, 15))
  assert.equal(ctrl.getState().confirmVisible, true)
  assert.equal(ctrl.getState().confirmToken, fixtures.phoneMessages.prepareConfirmReply.token)

  const pulsesBeforeAck = pulses
  ctrl.confirmExecute()
  await new Promise(r => setTimeout(r, 15))
  assert.equal(ctrl.getState().confirmVisible, false)
  assert.equal(ctrl.getState().toastText, fixtures.phoneMessages.executeAckDispatched.message)
  assert.equal(pulses, pulsesBeforeAck + 1, 'dispatched execute_ack must trigger single success pulse')

  const dialCase = fixtures.phoneMessages.statusReadyDialPct
  ctrl.onPhoneMessage(dialCase.payload)
  state = ctrl.getState()
  assert.equal(state.vehicleName, dialCase.expected.vehicleName)
  assert.equal(state.heroValue, dialCase.expected.heroValue)
  assert.equal(state.heroUnit, dialCase.expected.heroUnit)
  assert.equal(state.energyItems.length, 0)
  assert.equal(state.showTitle, dialCase.expected.showTitle)
  assert.equal(state.textScale, dialCase.expected.textScale)
  assert.equal(state.motion, dialCase.expected.motion)
  assert.deepEqual(state.slots.map(s => s.label), dialCase.expected.slotLabels)

  nextReplyFactory = null
  const beforeSwitch = wireOutbound.length
  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify(fixtures.phoneMessages.brandSwitchConfigPush)]
  })
  await new Promise(r => setTimeout(r, 15))
  state = ctrl.getState()
  assert.equal(state.longPressEnabled, true)
  assert.equal(state.hapticsEnabled, false)
  assert.equal(state.slots.length, 0)
  assert.equal(wireOutbound.length, beforeSwitch + 1)
  assert.equal(wireOutbound.at(-1).type, 'status')
})

import { acceptsPrepareDirection } from '../shared/wear-session-core.mjs'

test('Zepp acceptsPrepareDirection matches BandMessage v1 prepareDirections across all 26 actions', () => {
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
})
