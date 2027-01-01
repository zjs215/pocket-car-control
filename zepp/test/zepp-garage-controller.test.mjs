import { resolveActionIcon, resolveMotionDotColor } from '../shared/appearance.mjs'
import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  computeOrbitalButtonCenters,
  createZeppGarageController,
  SNAPSHOT_STORAGE_KEY,
  formatControlLabel,
  formatVehicleDisplay,
  resolveCircularOuterRingSpec,
  resolveControlDirections
} from '../shared/zepp-garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

test('Zepp can read the cached parking sign before the bridge connects, even without a range', () => {
  const saved = JSON.stringify({ vehicleId: 'car_a', brand: 'GALAXY',
    vehicle: { updatedAt: 0, parking: { spot: 'B2 C-058', at: 1800000000000, note: '3 号梯' } } })
  let screen
  const ctrl = createZeppGarageController({
    storage: { get: key => key === SNAPSHOT_STORAGE_KEY ? saved : '' },
    onRender: value => { screen = value }
  })
  ctrl.onShow()
  assert.equal(screen.needsPairingCard, false)
  assert.equal(screen.needsSetupCard, true)
  assert.equal(screen.hasVehicleData, false)
  assert.equal(screen.setupTitle, '停车 B2 C-058')
  assert.match(screen.setupHint, /3 号梯/)
  ctrl.onDestroy()
})

test('app.json declares valid Zepp OS v2 manifest with non-overlapping round and square deviceSource targets', () => {
  const appJson = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'app.json'), 'utf8'))
  assert.equal(appJson.configVersion, 'v2')
  assert.equal(appJson.runtime.apiVersion.minVersion, '2.0')
  assert.equal(appJson.targets.round.designWidth, 480)
  assert.equal(appJson.targets.square.designWidth, 390)

  const seenSources = new Set()
  for (const targetName of ['round', 'square']) {
    const platforms = appJson.targets[targetName].platforms
    assert.ok(platforms.length >= 15, `${targetName} should cover mainstream Amazfit models`)
    for (const p of platforms) {
      assert.equal(typeof p.deviceSource, 'number')
      assert.ok(!seenSources.has(p.deviceSource), `duplicate deviceSource ${p.deviceSource}`)
      seenSources.add(p.deviceSource)
    }
  }
})

test('quick-pair auto-connects on open, performs BandMessage v1 handshake, renders vehicle & controls, and executes confirm flow', async () => {
  const sentRequests = []
  const store = new Map()
  let vibrations = 0
  const confirmToken = '123e4567-e89b-12d3-a456-426614174000'

  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.1.0',
    appVersionCode: 1,
    deviceName: 'Amazfit T-Rex 3',
    deviceSource: 8716544,
    storage: {
      get: (k) => store.get(k) || '',
      set: (k, v) => store.set(k, v)
    },
    haptics: {
      short: () => { vibrations += 1 }
    },
    bridge: {
      async request(req) {
        sentRequests.push(req)
        if (req.method === 'BRIDGE_HELLO') {
          return { ok: true, state: 'unpaired' }
        }
        if (req.method === 'BRIDGE_PAIR') {
          // Simulates phone having armed 90-second quick-pair window
          return { ok: true, state: 'paired', node: 'zepp:8716544' }
        }
        if (req.method === 'BAND_MESSAGE') {
          const payload = JSON.parse(req.payload)
          if (payload.type === 'hello') {
            assert.equal(payload.bandApp, '0.1.0')
            return {
              ok: true,
              state: 'paired',
              messages: [
                JSON.stringify({
                  v: 1,
                  id: payload.id,
                  type: 'hello-reply',
                  protocol: 1,
                  phoneApp: '0.7.1',
                  brand: 'ZEEKR',
                  brandName: '极氪',
                  haptics: true,
                  trigger: 'dialog',
                  features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'compact_execute_ack'],
                  theme: { themeId: 'sky', mode: 'fixed', variant: 'night', dayStartMinute: 360, nightStartMinute: 1080 },
                  bandDisplay: { twoPage: false, revision: 2 }
                })
              ]
            }
          }
          if (payload.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [
                JSON.stringify({
                  v: 1,
                  id: payload.id,
                  type: 'reply',
                  status: 'ready',
                  brand: 'ZEEKR',
                  brandName: '极氪',
                  vehicleName: '极氪 007',
                  lockState: 'locked',
                  mapped: ['lock', 'climate', 'trunk', 'find'],
                  available: ['lock', 'climate', 'trunk', 'find'],
                  controlDirections: { lock: 'unlock', climate: 'open' },
                  vehicle: {
                    totalKm: 518,
                    electricKm: 518,
                    electricPercent: 84,
                    motion: '已驻车',
                    updatedAt: 1700000000000,
                    updatedLabel: '刚刚'
                  }
                })
              ]
            }
          }
          if (payload.type === 'prepare') {
            assert.equal(payload.action, 'lock')
            assert.equal(payload.controlDirection, 'unlock')
            return {
              ok: true,
              state: 'paired',
              messages: [
                JSON.stringify({
                  v: 1,
                  id: payload.id,
                  type: 'reply',
                  status: 'confirm',
                  token: confirmToken,
                  message: '确认向极氪发送解锁指令？'
                })
              ]
            }
          }
          if (payload.type === 'execute') {
            assert.equal(payload.token, confirmToken)
            assert.equal(payload.compactAck, true)
            return {
              ok: true,
              state: 'paired',
              messages: [
                JSON.stringify({
                  v: 1,
                  id: payload.id,
                  type: 'execute_ack',
                  status: 'triggered',
                  message: '指令已发送'
                })
              ]
            }
          }
        }
        return { ok: true }
      }
    }
  })

  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 30))

  const readyState = ctrl.getState()
  assert.equal(readyState.connectionOnline, true)
  assert.equal(readyState.needsPairingCard, false)
  assert.equal(readyState.vehicleName, '极氪 007')
  assert.equal(readyState.heroValue, '518')
  assert.equal(readyState.heroUnit, 'km')
  assert.equal(readyState.slots.length, 4)
  assert.equal(readyState.slots[0].label, '解锁')
  assert.equal(readyState.slots[0].hint, '当前已锁')
  assert.equal(readyState.slots[1].label, '开空调')

  // Tap unlock slot -> opens confirmation overlay
  ctrl.tapSlot('lock')
  await new Promise((r) => setTimeout(r, 20))
  const confirmState = ctrl.getState()
  assert.equal(confirmState.confirmVisible, true)
  assert.equal(confirmState.confirmTitle, '确认解锁？')
  assert.equal(confirmState.confirmBody, '确认向极氪发送解锁指令？')

  // Confirm execution -> sends execute packet and closes overlay
  ctrl.confirmExecute()
  await new Promise((r) => setTimeout(r, 20))
  const afterExec = ctrl.getState()
  assert.equal(afterExec.confirmVisible, false)
  assert.equal(afterExec.toastText, '指令已发送')
  assert.ok(vibrations >= 2)

  // Live config push from phone long-poll updates triggerMode and vehicleName immediately
  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify({ v: 1, type: 'config', trigger: 'long_press', haptics: false, vehicleName: '极氪 001 FR' })]
  })
  assert.equal(ctrl.getState().longPressEnabled, true)
  assert.equal(ctrl.getState().hapticsEnabled, false)
  assert.equal(ctrl.getState().vehicleName, '极氪 001 FR')

  // Live brand-switch config push clears old ZEEKR slots and pulls fresh status even when dial.rev is unchanged
  const sentBeforeSwitch = sentRequests.filter((r) => r.method === 'BAND_MESSAGE').length
  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify({
      v: 1,
      id: 'cfg_deepal',
      type: 'config',
      brand: 'DEEPAL',
      brandName: '深蓝汽车',
      trigger: 'dialog',
      haptics: true,
      dial: { rev: 0 }
    })]
  })
  const sentAfterSwitch = sentRequests.filter((r) => r.method === 'BAND_MESSAGE')
  assert.equal(sentAfterSwitch.length, sentBeforeSwitch + 1)
  assert.equal(JSON.parse(sentAfterSwitch.at(-1).payload).type, 'status')
  await new Promise((r) => setTimeout(r, 20))

  ctrl.onDestroy()
})

test('direction and vehicle display helpers handle stateless tapActions and dual-fuel hybrids', () => {
  const dirs = resolveControlDirections({ lock: 'lock', climate: 'open', window_open: 'close' }, 'unlocked', ['climate'])
  assert.equal(dirs.lock, 'lock')
  assert.equal(dirs.climate, undefined, 'stateless tapActions should not carry open/close direction')
  assert.equal(dirs.window_open, 'close')
  assert.equal(formatControlLabel('window_open', 'close', {}), '关窗')

  const hybrid = formatVehicleDisplay({
    totalKm: 980,
    electricKm: 165,
    electricPercent: 78,
    fuelKm: 815,
    fuelPercent: 90,
    motion: '正在充电',
    updatedLabel: '1 分钟前'
  }, 'GALAXY')
  assert.equal(hybrid.heroValue, '980')
  assert.equal(hybrid.energyItems.length, 2)
  assert.equal(hybrid.motion, '正在充电')
})

test('formatVehicleDisplay honors dial hero elec_pct, evKm preservation, hidden bars, and minimal meta', () => {
  const dial = { rev: 2, scale: 'L', hero: 'elec_pct', evKm: 430, bars: true, title: false, meta: 'min' }
  const ev = formatVehicleDisplay({
    electricPercent: 84,
    motion: '已驻车',
    updatedLabel: '刚刚',
    updatedAt: 1700000900000
  }, 'ZEEKR', dial)
  assert.equal(ev.heroValue, '84')
  assert.equal(ev.heroUnit, '%')
  assert.equal(ev.energyItems.length, 1)
  assert.ok(ev.energyItems[0].text.includes('430 km'))
  assert.equal(ev.motion, '')

  const hiddenBars = formatVehicleDisplay({
    totalKm: 620,
    electricKm: 180,
    electricPercent: 84,
    fuelKm: 440,
    motion: '车门未锁',
    updatedAt: 1700000900000
  }, 'GALAXY', { bars: false, meta: 'min' })
  assert.equal(hiddenBars.heroValue, '620')
  const erevNoTotal = formatVehicleDisplay({
    electricKm: 85,
    electricPercent: 27,
    fuelKm: 620,
    updatedLabel: '12:10'
  }, 'DEEPAL', { rev: 1 })
  assert.equal(erevNoTotal.heroValue, '705')
  assert.equal(erevNoTotal.heroUnit, 'km')
  assert.equal(erevNoTotal.energyItems.length, 2)
  assert.equal(erevNoTotal.energyItems[1].id, 'fuel')
  assert.equal(erevNoTotal.energyItems[1].text, '油 620 km')
  assert.equal(erevNoTotal.energyItems[1].compactValue, '620 km')
  assert.equal(erevNoTotal.energyItems[1].hasBar, true)
  assert.equal(erevNoTotal.energyItems[1].percent, 78)

  const iceFuelOnly = formatVehicleDisplay({
    fuelKm: 540,
    fuelPercent: 75
  }, 'CHERY', { rev: 1 })
  assert.equal(iceFuelOnly.heroValue, '540')

  const gwmFuelPctOnly = formatVehicleDisplay({
    fuelPercent: 50
  }, 'GWM', { rev: 1 })
  assert.equal(gwmFuelPctOnly.heroValue, '50')
  assert.equal(gwmFuelPctOnly.heroUnit, '%')
  assert.equal(hiddenBars.energyItems.length, 0)
  assert.equal(hiddenBars.motion, '车门未锁')
})

test('Zepp controller honors dial.settings toggle and auto-closes settings when paired', async () => {
  const ctrl = createZeppGarageController({
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') {
          return { ok: true, state: 'paired', node: 'zepp:8716544' }
        }
        if (req.method === 'BAND_MESSAGE') {
          const payload = JSON.parse(req.payload)
          if (payload.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({ v: 1, id: payload.id, type: 'hello-reply', protocol: 1, phoneApp: '0.8.2', brand: 'GALAXY' })]
            }
          }
          if (payload.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: payload.id,
                type: 'reply',
                status: 'ready',
                brand: 'GALAXY',
                dial: { rev: 1, settings: true },
                mapped: ['lock'],
                available: ['lock'],
                vehicle: { totalKm: 520, updatedAt: 1700000100000 }
              })]
            }
          }
        }
        return { ok: true }
      }
    }
  })
  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 30))
  assert.equal(ctrl.getState().showSettings, true)
  ctrl.openSettings()
  assert.equal(ctrl.getState().settingsOpen, true)

  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify({
      v: 1,
      id: 'cfg_zepp_hide_gear',
      type: 'config',
      trigger: 'dialog',
      haptics: true,
      dial: { rev: 2, settings: false }
    })]
  })
  assert.equal(ctrl.getState().showSettings, false)
  assert.equal(ctrl.getState().settingsOpen, false)
  ctrl.onDestroy()
})

test('Zepp controller shows phone setup card when paired without vehicle widget and sends open_phone request', async () => {
  const sentBandPayloads = []
  const ctrl = createZeppGarageController({
    isRound: false,
    appVersion: '0.1.0',
    appVersionCode: 1,
    deviceName: 'Amazfit Active',
    deviceSource: 8519936,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') {
          return { ok: true, state: 'paired', node: 'zepp:8519936' }
        }
        if (req.method === 'BAND_MESSAGE') {
          const msg = JSON.parse(req.payload)
          sentBandPayloads.push(msg)
          if (msg.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '0.9.3',
                brand: 'GALAXY',
                brandName: '吉利银河',
                features: ['confirm', 'cancel', 'refresh', 'band_display', 'compact_execute_ack', 'open_phone']
              })]
            }
          }
          if (msg.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                brand: 'GALAXY',
                brandName: '吉利银河',
                mapped: [],
                available: [],
                vehicle: {}
              })]
            }
          }
          if (msg.type === 'open_phone') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'notified',
                message: '已向手机发送通知，点开即可绑定吉利银河组件',
                brand: 'GALAXY',
                brandName: '吉利银河',
                mapped: [],
                available: [],
                vehicle: {}
              })]
            }
          }
        }
        return { ok: true }
      }
    }
  })

  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 30))

  const st = ctrl.getState()
  assert.equal(st.needsPairingCard, false)
  assert.equal(st.needsSetupCard, true)
  assert.equal(st.setupTitle, '手机已连接 · 待绑车')
  assert.equal(st.setupActionLabel, '在手机上打开')

  ctrl.tapOpenPhone()
  await new Promise((r) => setTimeout(r, 20))
  assert.equal(sentBandPayloads.at(-1).type, 'open_phone')
  assert.equal(ctrl.getState().toastText, '已向手机发送通知，点开即可绑定吉利银河组件')
  ctrl.onDestroy()
})

test('charging ETA phrases resolve purple charging dot color while finished or unplugged do not', () => {
  assert.equal(resolveMotionDotColor('预计01小时25分钟充满', false), 0xc7a7ff)
  assert.equal(resolveMotionDotColor('剩余35分钟充满', true), 0x683bbc)
  assert.equal(resolveMotionDotColor('已插枪', false), 0xc7a7ff)
  assert.equal(resolveMotionDotColor('已充满', false), 0x8999a6)
  assert.equal(resolveMotionDotColor('未充电', false), 0x8999a6)
})

test('Zepp multi-vehicle switching, same-brand vehicleId config sync, and switch timeout recovery', async () => {
  const sentPayloads = []
  let replyMode = 'normal'
  let nowMs = 50000
  let timerSeq = 1
  const timers = new Map()

  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.2.0',
    appVersionCode: 2,
    schedule(fn, ms) {
      const id = timerSeq++
      timers.set(id, { due: nowMs + ms, fn })
      return id
    },
    cancelSchedule(id) {
      timers.delete(id)
    },
    now: () => nowMs,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') {
          return { ok: true, state: 'paired', node: 'zepp:8716544' }
        }
        if (req.method === 'BAND_MESSAGE') {
          const msg = JSON.parse(req.payload)
          sentPayloads.push(msg)
          if (msg.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '0.10.2',
                brand: 'ZEEKR',
                brandName: '极氪',
                vehicleId: 'veh_z007',
                vehicleType: 'car',
                features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack', 'switch_vehicle']
              })]
            }
          }
          if (msg.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                brand: 'ZEEKR',
                brandName: '极氪',
                vehicleId: 'veh_z007',
                vehicleType: 'car',
                vehicleName: '极氪 007',
                mapped: ['lock'],
                available: ['lock'],
                vehicles: [
                  { id: 'veh_z007', name: '极氪 007', type: 'car', metric: '518 km' },
                  { id: 'veh_z7x', name: '极氪 7X', type: 'car', metric: '605 km' }
                ],
                vehicle: { totalKm: 518, electricPercent: 84, updatedAt: 1700003000000, updatedLabel: '刚刚' }
              })]
            }
          }
          if (msg.type === 'switch_vehicle') {
            if (replyMode === 'timeout') {
              return { ok: true, state: 'paired', messages: [] }
            }
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                message: '已切换至极氪 7X',
                brand: 'ZEEKR',
                brandName: '极氪',
                vehicleId: 'veh_z7x',
                vehicleType: 'car',
                vehicleName: '极氪 7X',
                mapped: ['lock', 'trunk'],
                available: ['lock', 'trunk'],
                vehicles: [
                  { id: 'veh_z007', name: '极氪 007', type: 'car', metric: '518 km' },
                  { id: 'veh_z7x', name: '极氪 7X', type: 'car', metric: '605 km' }
                ],
                vehicle: { totalKm: 605, electricPercent: 91, updatedAt: 1700003010000, updatedLabel: '刚刚' }
              })]
            }
          }
        }
        return { ok: true }
      }
    }
  })

  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 25))

  assert.equal(ctrl.getState().canSwitchVehicles, true)
  assert.equal(ctrl.getState().vehicleTitleDisplay, '极氪 007 ▾')

  // 1. Timeout during switch_vehicle recovers cleanly and unlocks state
  replyMode = 'timeout'
  assert.equal(ctrl.selectVehicle('veh_z7x'), true)
  assert.equal(ctrl.getState().switchingVehicleId, 'veh_z7x')
  for (const [id, item] of [...timers.entries()]) {
    if (item.due <= nowMs + 10000) {
      timers.delete(id)
      nowMs = item.due
      item.fn()
    }
  }
  assert.equal(ctrl.getState().switchingVehicleId, '')
  assert.equal(ctrl.getState().toastText, '切换车辆超时，请重试')

  // 2. Retry switch_vehicle succeeds
  replyMode = 'normal'
  assert.equal(ctrl.selectVehicle('veh_z7x'), true)
  await new Promise((r) => setTimeout(r, 25))
  assert.equal(ctrl.getState().vehicleId, 'veh_z7x')
  assert.equal(ctrl.getState().vehicleName, '极氪 7X')
  assert.equal(ctrl.getState().slots.length, 2)

  // 3. Phone-initiated same-brand switch (ZEEKR -> ZEEKR, different vehicleId) triggers status pull
  const beforePushCount = sentPayloads.length
  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify({
      v: 1,
      id: 'cfg_same_brand_switch',
      type: 'config',
      brand: 'ZEEKR',
      brandName: '极氪',
      vehicleId: 'veh_z007',
      vehicleName: '极氪 007'
    })]
  })
  await new Promise((r) => setTimeout(r, 25))
  assert.equal(sentPayloads.length, beforePushCount + 1)
  assert.equal(sentPayloads.at(-1).type, 'status')
  assert.equal(ctrl.getState().vehicleId, 'veh_z007')
  ctrl.onDestroy()
})

test('Zepp ignores a pending bridge confirmation delivered after onHide', async () => {
  let finish
  const sent = []
  const ctrl = createZeppGarageController({
    bridge: { async request(req) {
      const paired = { ok: true, state: 'paired' }
      if (req.method !== 'BAND_MESSAGE') return paired
      const m = JSON.parse(req.payload)
      sent.push(m.type)
      const reply = { v: 1, id: m.id, type: 'reply', brand: 'GALAXY' }
      if (m.type === 'hello') Object.assign(reply, { type: 'hello-reply', protocol: 1, phoneApp: '1.0.0' })
      if (m.type === 'status') Object.assign(reply, { status: 'ready', mapped: ['find'], available: ['find'] })
      if (m.type === 'prepare') {
        await new Promise(resolve => { finish = resolve })
        Object.assign(reply, { status: 'confirm', action: 'find', confirmationRequired: false,
          token: '11111111-2222-4333-8444-555555555555' })
      }
      return { ...paired, messages: [JSON.stringify(reply)] }
    } }
  })
  try {
    ctrl.onShow()
    await new Promise(resolve => setImmediate(resolve))
    ctrl.tapSlot('find')
    assert.equal(sent.at(-1), 'prepare')
    ctrl.onHide()
    finish()
    await new Promise(resolve => setImmediate(resolve))
    assert.equal(sent.includes('execute'), false)
    assert.equal(ctrl.getState().confirmVisible, false)
  } finally { ctrl.onDestroy() }
})

test('Zepp auto-executes when confirmationRequired === false (preserving gate on phoneConfirmation) and shows auth-disable hint on short titles', async () => {
  const sentPayloads = []
  let nextPrepareReply = null

  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.2.0',
    appVersionCode: 2,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') return { ok: true, state: 'paired', node: 'zepp:8716544' }
        if (req.method === 'BAND_MESSAGE') {
          const msg = JSON.parse(req.payload)
          sentPayloads.push(msg)
          if (msg.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '0.10.4',
                brand: 'GALAXY',
                brandName: '吉利银河',
                features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
              })]
            }
          }
          if (msg.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                brand: 'GALAXY',
                brandName: '吉利银河',
                vehicleName: '星舰7',
                mapped: ['find', 'climate', 'lock'],
                available: ['find', 'climate', 'lock'],
                controlDirections: { climate: 'open', lock: 'unlock' },
                vehicle: { totalKm: 620, updatedAt: 1700004000000, updatedLabel: '刚刚' }
              })]
            }
          }
          if (msg.type === 'prepare') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify(Object.assign({ v: 1, id: msg.id, type: 'reply' }, nextPrepareReply))]
            }
          }
          if (msg.type === 'execute') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'execute_ack',
                status: 'dispatched',
                message: '已发送「寻车」'
              })]
            }
          }
        }
        return { ok: true }
      }
    }
  })

  try {
  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 25))

  // 1. Direct execution without modal when confirmationRequired === false && !phoneConfirmation
  const directToken = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee'
  nextPrepareReply = {
    status: 'confirm',
    action: 'find',
    token: directToken,
    message: '寻车',
    confirmationRequired: false
  }
  ctrl.tapSlot('find')
  await new Promise((r) => setTimeout(r, 25))
  assert.equal(ctrl.getState().confirmVisible, false)
  assert.equal(sentPayloads.some((p) => p.type === 'execute' && p.token === directToken), true)
  assert.equal(ctrl.getState().toastText, '已发送「寻车」')

  // 2. Short action title ("领克 · 开启空调") shows disable hint instead of repeating title
  const confirmToken = 'bbbbbbbb-cccc-4ddd-8eee-ffffffffffff'
  nextPrepareReply = {
    status: 'confirm',
    action: 'climate',
    token: confirmToken,
    message: '领克 · 开启空调',
    confirmationRequired: true
  }
  ctrl.tapSlot('climate')
  await new Promise((r) => setTimeout(r, 20))
  assert.equal(ctrl.getState().confirmVisible, true)
  assert.equal(ctrl.getState().confirmBody, '可在手机「车控授权 → 授权确认」关闭二次确认')
  ctrl.dismissConfirm()
  await new Promise((r) => setTimeout(r, 10))

  // 3. phoneConfirmation === true preserves confirmation gate even if confirmationRequired === false
  const gatedToken = 'cccccccc-dddd-4eee-8fff-111111111111'
  nextPrepareReply = {
    status: 'confirm',
    action: 'lock',
    token: gatedToken,
    message: '解锁',
    phoneConfirmation: true,
    confirmationRequired: false
  }
  const execCountBefore = sentPayloads.filter((p) => p.type === 'execute').length
  ctrl.tapSlot('lock')
  await new Promise((r) => setTimeout(r, 20))
  assert.equal(ctrl.getState().confirmVisible, true)
  assert.equal(sentPayloads.filter((p) => p.type === 'execute').length, execCountBefore)
  ctrl.dismissConfirm()
  } finally {
    ctrl.onDestroy()
  }
})

test('Zepp left-swipe opens pre-focused vehicle picker on multi-car fleets, jumps to settings via drawer or single-car fallback, and respects back navigation', async () => {
  let vehiclesPayload = []
  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.2.0',
    appVersionCode: 2,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') return { ok: true, state: 'paired', node: 'zepp:8716544' }
        if (req.method === 'BAND_MESSAGE') {
          const msg = JSON.parse(req.payload)
          if (msg.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '1.0.0',
                brand: 'GALAXY',
                brandName: '吉利银河',
                features: ['confirm', 'cancel', 'refresh', 'switch_vehicle']
              })]
            }
          }
          if (msg.type === 'status' || msg.type === 'refresh') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                brand: 'GALAXY',
                brandName: '吉利银河',
                vehicleId: 'veh_1',
                vehicleName: '星舰7',
                vehicles: vehiclesPayload,
                dial: { rev: 1, settings: false },
                mapped: ['lock', 'climate'],
                available: ['lock', 'climate'],
                controlDirections: { lock: 'unlock', climate: 'open' },
                vehicle: { totalKm: 620, updatedAt: 1700006000000, updatedLabel: '刚刚' }
              })]
            }
          }
        }
        return { ok: true, state: 'paired', messages: [] }
      }
    }
  })

  ctrl.onShow()
  await new Promise(resolve => setTimeout(resolve, 20))
  // Single vehicle: left-swipe opens settings directly even when dial.settings=false
  assert.equal(ctrl.handleHomeLeftSwipe(), true)
  assert.equal(ctrl.getState().settingsOpen, true)
  ctrl.closeSettings()
  assert.equal(ctrl.getState().settingsOpen, false)

  // Multi-vehicle: left-swipe opens picker pre-focused on next vehicle (+1)
  vehiclesPayload = [
    { id: 'veh_1', name: '星舰7', type: 'car', metric: '620 km' },
    { id: 'veh_2', name: '极氪 007', type: 'car', metric: '540 km' }
  ]
  ctrl.tapRefresh()
  await new Promise(resolve => setTimeout(resolve, 20))
  assert.equal(ctrl.getState().canSwitchVehicles, true)
  assert.equal(ctrl.handleHomeLeftSwipe(), true)
  assert.equal(ctrl.getState().vehiclePickerOpen, true)
  assert.equal(ctrl.getState().pickerFocusId, 'veh_2')
  assert.equal(ctrl.getState().vehicles[1].focused, true)

  // Enter settings directly from picker
  assert.equal(ctrl.openSettingsFromPicker(), true)
  assert.equal(ctrl.getState().vehiclePickerOpen, false)
  assert.equal(ctrl.getState().settingsOpen, true)
  ctrl.closeSettings()
  assert.equal(ctrl.getState().settingsOpen, false)
  ctrl.onDestroy()
})

test('pages/index.js renders local bundled Zepp OS vector icons with auto_scale and zero remote/car-photo dependencies', () => {
  const indexSource = fs.readFileSync(path.join(__dirname, '..', 'pages', 'index.js'), 'utf8')
  assert.equal(indexSource.includes('widget.IMG'), true, 'watch UI should render local bundled action & navigation icons')
  assert.equal(/https?:\/\/|data:image|car[_-]?image|vehicle[_-]?photo/i.test(indexSource), false, 'watch UI must not depend on remote or dynamic car images')

  const imgBlocks = indexSource.split('createWidget(widget.IMG,').slice(1)
  assert.ok(imgBlocks.length >= 6, 'expected widget.IMG usage across header, hero refresh, Bento tiles, dock, confirm, and subpage back')
  for (const block of imgBlocks) {
    const propsSlice = block.slice(0, block.indexOf('})'))
    assert.match(propsSlice, /auto_scale:\s*true/, 'every Zepp OS v2+ widget.IMG must enable auto_scale: true across target resolutions')
  }

  for (const target of ['round', 'square']) {
    for (const variantDir of ['icons', 'day-icons']) {
      for (const requiredIcon of ['settings.png', 'refresh.png', 'back.png', 'lock.png', 'lock-open.png', 'trunk.png', 'climate.png', 'find.png']) {
        const fullPath = path.join(__dirname, '..', 'assets', target, variantDir, requiredIcon)
        assert.equal(fs.existsSync(fullPath), true, `missing bundled Zepp icon: ${fullPath}`)
      }
    }
  }
})

test('Zepp controller locks single-screen pure-text mode even when phone sends twoPage bandDisplay', async () => {
  let latestView = null
  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.2.0',
    appVersionCode: 2,
    deviceName: 'Amazfit Balance',
    deviceSource: 8519936,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') return { ok: true, state: 'paired' }
        if (req.method === 'BAND_MESSAGE') {
          const parsed = JSON.parse(req.payload)
          if (parsed.type === 'hello') {
            return {
              ok: true,
              messages: [{
                type: 'config',
                v: 1,
                id: parsed.id,
                bandDisplay: { twoPage: true, revision: 9 },
                vehicleName: '测试车'
              }]
            }
          }
          return { ok: true, messages: [] }
        }
        return { ok: true }
      }
    },
    onRender(view) {
      latestView = view
    }
  })

  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 30))

  assert.equal(latestView.pureTextMode, true)
  assert.equal(latestView.useTwoPage, false)
  assert.equal(latestView.watchPage, 0)

  ctrl.setTwoPageEnabled(true)
  ctrl.setWatchPage(1)
  assert.equal(latestView.pureTextMode, true)
  assert.equal(latestView.useTwoPage, false)
  assert.equal(latestView.watchPage, 0)

  ctrl.onDestroy()
})

test('Zepp resolves promoted find companion li_left to find glyph while keeping sliding door fallback', () => {
  assert.equal(resolveActionIcon('li_left', '', '闪灯', false, false), 'icons/find.png')
  assert.equal(resolveActionIcon('li_left', '', '喇叭', false, true), 'day-icons/find.png')
  assert.equal(resolveActionIcon('li_left', 'open', '左侧滑门', false, false), 'icons/window_open.png')
})

test('Zepp circular outer-ring spec supports arc_270, dual_split, ticks_360, cached config-push fallback, and square disablement', async () => {
  // 1. Disabled by default or on square watches
  assert.equal(resolveCircularOuterRingSpec(true, { rev: 1, ring: 'none' }, {}, null, false).enabled, false)
  assert.equal(resolveCircularOuterRingSpec(false, { rev: 1, ring: 'arc_270', ringPct: 82 }, {}, null, false).enabled, false)

  // 2. Round Zepp controller receives dual_split status and preserves percentages across live config push
  const ctrl = createZeppGarageController({
    isRound: true,
    appVersion: '0.2.1',
    appVersionCode: 3,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') return { ok: true, state: 'paired', node: 'zepp:8716544' }
        if (req.method === 'BAND_MESSAGE') {
          const msg = JSON.parse(req.payload)
          if (msg.type === 'hello') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({ v: 1, id: msg.id, type: 'hello-reply', protocol: 1, phoneApp: '1.1.1', brand: 'GALAXY' })]
            }
          }
          if (msg.type === 'status') {
            return {
              ok: true,
              state: 'paired',
              messages: [JSON.stringify({
                v: 1,
                id: msg.id,
                type: 'reply',
                status: 'ready',
                brand: 'GALAXY',
                vehicleName: '银河星耀8',
                dial: {
                  rev: 3,
                  bars: false,
                  ring: 'dual_split',
                  ringMetric: 'dual_energy',
                  roundLayout: 'chrono_numeral',
                  ringCh: 'dual',
                  ringPct: 16,
                  ringSubPct: 74,
                  ringState: 'normal',
                  ringLow: true,
                  ringSubLow: false
                },
                mapped: ['lock', 'climate', 'window_vent', 'trunk'],
                available: ['lock', 'climate', 'window_vent', 'trunk'],
                vehicle: { totalKm: 920, updatedAt: 1766900000000, updatedLabel: '刚刚' }
              })]
            }
          }
        }
        return { ok: true }
      }
    }
  })

  ctrl.onShow()
  await new Promise((r) => setTimeout(r, 25))
  let st = ctrl.getState()
  assert.equal(st.outerRing.enabled, true)
  assert.equal(st.outerRing.style, 'dual_split')
  assert.equal(st.outerRing.channel, 'dual')
  assert.equal(st.outerRing.primaryPct, 16)
  assert.equal(st.outerRing.secondaryPct, 74)
  assert.equal(st.outerRing.primaryColor, 0xf59e0b)
  assert.equal(st.outerRing.secondaryColor, 0x60a5fa)
  assert.match(st.outerRing.badgeText, /电16% · 油74%/)

  // Live Studio 2.0 config push switching to ticks_360 + orbital_dock (without ringPct) preserves cached 16% telemetry
  ctrl.onSidePush({
    type: 'PHONE_PUSH',
    messages: [JSON.stringify({
      v: 1,
      id: 'cfg_zepp_orbital',
      type: 'config',
      trigger: 'dialog',
      haptics: true,
      dial: { rev: 4, ring: 'ticks_360', roundLayout: 'orbital_dock', bars: false, title: false, meta: 'min' }
    })]
  })
  st = ctrl.getState()
  assert.equal(st.outerRing.enabled, true)
  assert.equal(st.outerRing.style, 'ticks_360')
  assert.equal(st.outerRing.roundLayout, 'orbital_dock')
  assert.equal(st.outerRing.primaryPct, 16)
  assert.ok(st.outerRing.activeSegments >= 1)
  assert.equal(st.outerRing.badgeText, '')

  // Orbital lower-arc button centers stay inside 480x480 circular screen bounds in curved symmetry
  const centers = computeOrbitalButtonCenters(480, 480, 4)
  assert.equal(centers.length, 4)
  assert.equal(centers[0].cy, centers[3].cy)
  assert.equal(centers[1].cy, centers[2].cy)
  assert.ok(centers[0].cy < centers[1].cy, 'outer orbital buttons curve upward along circular bezel')
  ctrl.onDestroy()
})

test('FB-261231-PWQ6: Zepp formatVehicleDisplay compacts verbose charging ETA into motionDisplay while keeping raw motion and alerts intact', () => {
  const disp = formatVehicleDisplay({
    totalKm: 350,
    electricPercent: 53,
    motion: '正在充电 · 预计剩余 1 小时 45 分钟充满',
    updatedLabel: '刚刚'
  })
  assert.equal(disp.motion, '正在充电 · 预计剩余 1 小时 45 分钟充满')
  assert.equal(disp.motionDisplay, '充电 · 剩1小时45分')
  assert.equal(resolveMotionDotColor(disp.motion, false), 0xc7a7ff)
  assert.equal(resolveMotionDotColor(disp.motionDisplay, false), 0xc7a7ff)

  const unlockedDisp = formatVehicleDisplay({
    totalKm: 350,
    electricPercent: 53,
    motion: '车门未锁 · 正在充电 · 预计剩余 40 分钟充满'
  })
  assert.equal(unlockedDisp.motionDisplay, '车门未锁 · 充40分')
})
