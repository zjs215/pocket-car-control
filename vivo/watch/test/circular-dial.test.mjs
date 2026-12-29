import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  HOLD_STEPS,
  HOLD_STEP_MS,
  createGarageController
} from '../src/lib/garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const srcRoot = path.resolve(__dirname, '../src')

function bootController(options = {}) {
  let nowMs = 50000
  let seq = 1
  let lastRepliedOutboundIdx = -1
  const timers = new Map()
  const outbound = []
  const renders = []

  const controller = createGarageController({
    lite: !!options.lite,
    appVersion: '1.1.0',
    appVersionCode: 16,
    deviceType: options.deviceType || 'watch-round',
    transport: {
      sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    onRender(state) { renders.push(state) },
    schedule(fn, ms) {
      const id = seq++
      timers.set(id, { due: nowMs + ms, fn })
      return id
    },
    cancelSchedule(id) { timers.delete(id) },
    now: () => nowMs,
    nowDate: options.nowDate || (() => new Date(2026, 11, 28, 12, 0, 0))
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

  controller.onShow()
  controller.onConnectionChange(true)
  controller.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    phoneApp: '1.1.1',
    protocol: 1,
    brand: 'XPENG',
    brandName: '小鹏汽车',
    trigger: 'long_press',
    bandDisplay: { twoPage: false, revision: 1 },
    features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'compact_execute_ack']
  })
  lastRepliedOutboundIdx = 0

  function pushStatus(overrides = {}) {
    if (outbound.length - 1 <= lastRepliedOutboundIdx) {
      controller.tapRefresh()
    }
    const idx = outbound.length - 1
    const reqId = outbound[idx].id
    lastRepliedOutboundIdx = idx
    controller.onPhoneMessage({
      v: 1,
      id: reqId,
      type: 'reply',
      status: 'ready',
      brand: 'XPENG',
      brandName: '小鹏汽车',
      vehicleId: 'veh_xpeng_1',
      vehicleName: '小鹏 P7+',
      mapped: ['lock', 'climate', 'trunk', 'find'],
      available: ['lock', 'climate', 'trunk', 'find'],
      controlDirections: { lock: 'unlock', climate: 'open' },
      vehicle: {
        totalKm: 520,
        electricKm: 520,
        electricPercent: 78,
        motion: '已驻车',
        updatedLabel: '14:26',
        updatedAt: 1800000000000
      },
      ...overrides
    })
    return renders[renders.length - 1]
  }

  return { controller, outbound, renders, advance, pushStatus }
}

test('BlueOS default dial keeps outerRing disabled and isolates watch-square from round outer-ring configs', () => {
  const round = bootController({ deviceType: 'watch-round' })
  const def = round.pushStatus()
  assert.equal(def.outerRingEnabled, false)
  assert.equal(def.outerRingRenderStyle, 'none')
  assert.equal(def.outerRingTicks.length, 0)
  assert.equal(def.isOrbitalRoundDock, false)
  assert.equal(def.orbitalSlots.length, 0)

  const square = bootController({ deviceType: 'watch-square' })
  const sqState = square.pushStatus({
    dial: { rev: 2, ring: 'arc_270', ringPct: 81, roundLayout: 'orbital_dock' }
  })
  assert.equal(sqState.outerRingEnabled, false)
  assert.equal(sqState.isOrbitalRoundDock, false)
  assert.equal(sqState.orbitalSlots.length, 0)
})

test('BlueOS Standard resolves arc_270, charging/low-battery colors, daylight theme, dual_split EREV twin arcs, and 18-tick ticks_360', () => {
  const env = bootController({ deviceType: 'watch-round', lite: false })

  let st = env.pushStatus({
    dial: { rev: 3, ring: 'arc_270', ringCh: 'ev', ringPct: 78, ringState: 'normal' }
  })
  assert.equal(st.outerRingEnabled, true)
  assert.equal(st.outerRingRenderStyle, 'arc_270')
  assert.equal(st.outerRingPrimaryPct, 78)
  assert.equal(st.outerRingPrimaryColor, '#34d399')
  assert.equal(st.outerRingBadgeText, '78%')

  // Fast-charging green + lightning prefix
  st = env.pushStatus({
    dial: { rev: 4, ring: 'arc_270', ringCh: 'ev', ringPct: 86, ringState: 'charging' },
    vehicle: { totalKm: 560, electricPercent: 86, motion: '快充中', updatedAt: 1800000001000 }
  })
  assert.equal(st.outerRingPrimaryColor, '#10b981')
  assert.equal(st.outerRingBadgeText, '⚡ 86%')

  // Low-battery <20% amber + warning prefix
  st = env.pushStatus({
    dial: { rev: 5, ring: 'arc_270', ringCh: 'ev', ringPct: 14, ringState: 'low', ringLow: true },
    vehicle: { totalKm: 88, electricPercent: 14, motion: '已驻车', updatedAt: 1800000002000 }
  })
  assert.equal(st.outerRingPrimaryColor, '#f59e0b')
  assert.equal(st.outerRingBadgeText, '⚠ 14%')

  // Daylight wallpaper adapts primary & track colors
  st = env.pushStatus({
    theme: { themeId: 'sky', mode: 'fixed', variant: 'day' },
    dial: { rev: 6, ring: 'arc_270', ringCh: 'ev', ringPct: 72, ringState: 'normal' }
  })
  assert.equal(st.themeDay, true)
  assert.equal(st.outerRingPrimaryColor, '#0d9488')
  assert.equal(st.outerRingTrackColor, '#c6d5e6')

  // EREV / PHEV dual_split left EV + right Fuel twin arcs
  st = env.pushStatus({
    theme: { themeId: 'classic', mode: 'schedule', variant: 'night' },
    dial: {
      rev: 7,
      ring: 'dual_split',
      ringMetric: 'dual_energy',
      ringCh: 'dual',
      ringPct: 76,
      ringSubPct: 58,
      ringState: 'normal'
    },
    vehicle: {
      totalKm: 980,
      electricKm: 190,
      fuelKm: 790,
      electricPercent: 76,
      fuelPercent: 58,
      motion: '已驻车',
      updatedAt: 1800000003000
    }
  })
  assert.equal(st.outerRingRenderStyle, 'dual_split')
  assert.equal(st.outerRingPrimaryPct, 76)
  assert.equal(st.outerRingSecondaryPct, 58)
  assert.equal(st.outerRingPrimaryColor, '#34d399')
  assert.equal(st.outerRingSecondaryColor, '#60a5fa')
  assert.equal(st.outerRingBadgeText, '电76% · 油58%')

  // Honest % badge rules (FB-261229-D8KW): suppress km-estimated % text while keeping arc lengths, and label 电/油
  st = env.pushStatus({
    dial: { rev: 71, ring: 'dual_split', ringCh: 'dual', ringPct: 53, ringSubPct: 28, ringSubEst: true, ringState: 'normal' },
    vehicle: { electricKm: 125, electricPercent: 53, fuelKm: 225, motion: '站岗中', updatedAt: 1800000003100 }
  })
  assert.equal(st.outerRingPrimaryPct, 53)
  assert.equal(st.outerRingSecondaryPct, 28)
  assert.equal(st.outerRingBadgeText, '电53%')

  st = env.pushStatus({
    dial: { rev: 72, ring: 'dual_split', ringCh: 'dual', ringPct: 34, ringEst: true, ringSubPct: 1, ringSubEst: true, ringState: 'normal' },
    vehicle: { totalKm: 178, electricKm: 170, fuelKm: 8, motion: '已驻车', updatedAt: 1800000003150 }
  })
  assert.equal(st.outerRingPrimaryPct, 34)
  assert.equal(st.outerRingBadgeText, '')

  st = env.pushStatus({
    dial: { rev: 73, ring: 'arc_270', ringCh: 'fuel', ringPct: 71, ringState: 'normal' },
    vehicle: { totalKm: 553, fuelKm: 553, fuelPercent: 71, motion: '已驻车', updatedAt: 1800000003200 }
  })
  assert.equal(st.outerRingBadgeText, '油71%')

  // 18-segment ticks_360 in Standard edition
  st = env.pushStatus({
    dial: { rev: 8, ring: 'ticks_360', ringCh: 'ev', ringPct: 50, ringState: 'normal' }
  })
  assert.equal(st.outerRingRenderStyle, 'ticks_360')
  assert.equal(st.outerRingTicks.length, 18)
  assert.equal(st.outerRing.activeSegments, 9)
  assert.equal(st.outerRingTicks[0].color, '#34d399')
  assert.equal(st.outerRingTicks[17].color, '#223349')
})

test('BlueOS Lite degrades ticks_360 to 1-node arc_360_lite, builds 4-slot orbital_dock, caches bars=false telemetry, and preserves O(1) array references across hold ticks', () => {
  const env = bootController({ deviceType: 'watch-round', lite: true })

  let st = env.pushStatus({
    dial: {
      rev: 9,
      bars: false,
      ring: 'ticks_360',
      roundLayout: 'orbital_dock',
      ringCh: 'ev',
      ringPct: 66,
      ringState: 'normal'
    },
    vehicle: {
      totalKm: 412,
      motion: '已驻车',
      updatedLabel: '14:35',
      updatedAt: 1800000004000
    }
  })
  assert.equal(st.outerRingEnabled, true)
  assert.equal(st.outerRingRenderStyle, 'arc_360_lite')
  assert.equal(st.outerRingTicks.length, 0, 'BlueOS Lite must omit 18-tick array and use single smooth 360-deg arc')
  assert.equal(st.isOrbitalRoundDock, true)
  assert.equal(st.orbitalSlots.length, 4)
  assert.equal(st.orbitalSlots[0].posClass, ' round-orb-outer')
  assert.equal(st.orbitalSlots[1].posClass, ' round-orb-inner')
  assert.equal(st.orbitalSlots[2].posClass, ' round-orb-inner')
  assert.equal(st.orbitalSlots[3].posClass, ' round-orb-outer')

  // Hold ticks keep exact object/array references (zero JSON.stringify churn in Garage/lite.ux syncArray)
  const beforeHold = env.renders[env.renders.length - 1]
  const startIdx = env.renders.length
  env.controller.holdStart('lock')
  env.advance(HOLD_STEP_MS * (HOLD_STEPS - 2))
  const holdSnaps = env.renders.slice(startIdx)
  assert.ok(holdSnaps.length >= 3)
  for (const snap of holdSnaps) {
    assert.equal(snap.outerRing, beforeHold.outerRing)
    assert.equal(snap.outerRingTicks, beforeHold.outerRingTicks)
    assert.equal(snap.orbitalSlots, beforeHold.orbitalSlots)
  }
  env.controller.holdCancel()

  // Live config push without ringPct while bars=false omitted energyItems: recovers 66% from cached ring
  env.controller.onPhoneMessage({
    v: 1,
    id: 'cfg_push_lite',
    type: 'config',
    dial: {
      rev: 10,
      bars: false,
      ring: 'arc_270',
      roundLayout: 'orbital_dock'
    }
  })
  st = env.renders[env.renders.length - 1]
  assert.equal(st.outerRingRenderStyle, 'arc_270')
  assert.equal(st.outerRingPrimaryPct, 66)
})

test('Garage/index.ux and Garage/lite.ux bind all circular outer-ring and orbital-dock fields cleanly', () => {
  const stdUx = fs.readFileSync(path.join(srcRoot, 'Garage/index.ux'), 'utf8')
  const liteUx = fs.readFileSync(path.join(srcRoot, 'Garage/lite.ux'), 'utf8')

  for (const ux of [stdUx, liteUx]) {
    assert.equal(ux.includes('type="arc"'), true)
    assert.equal(ux.includes('ring-arc-270'), true)
    assert.equal(ux.includes('ring-arc-dual-left'), true)
    assert.equal(ux.includes('ring-arc-dual-right'), true)
    assert.equal(ux.includes('round-orbital-dock'), true)
    assert.equal(ux.includes("syncArray('orbitalSlots', state.orbitalSlots)"), true)
  }
  assert.equal(stdUx.includes("syncArray('outerRingTicks', state.outerRingTicks)"), true)
  assert.equal(liteUx.includes("outerRingRenderStyle === 'arc_360_lite'"), true)
  assert.equal(liteUx.includes('outerRingTicks'), false, 'Garage/lite.ux must not allocate or bind 18-node outerRingTicks')
})

test('BlueOS Garage templates keep bezel-ring-underlay statically mounted with show= and foreground backdrop click absorption', () => {
  const stdUx = fs.readFileSync(path.join(srcRoot, 'Garage/index.ux'), 'utf8')
  const liteUx = fs.readFileSync(path.join(srcRoot, 'Garage/lite.ux'), 'utf8')

  for (const ux of [stdUx, liteUx]) {
    assert.equal(/class="bezel-ring-underlay"[\s\S]{0,160}\bif=/.test(ux), false, 'bezel-ring-underlay must use show= instead of if=')
    assert.equal(/class="bezel-ring-underlay"[\s\S]{0,160}\bshow=/.test(ux), true)
    assert.equal(ux.includes('onclick="onBackdropAbsorb"'), true)
    assert.equal(ux.includes('onBackdropAbsorb() {}'), true)
  }
})
