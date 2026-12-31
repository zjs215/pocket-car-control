import test from 'node:test'
import { readPageStyles } from './helpers/page-styles.mjs'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import {
  buildSquareHudSlots,
  resolveSquareWatchDialSpec
} from '../src/lib/appearance.mjs'
import { createGarageController } from '../src/lib/garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const srcRoot = path.resolve(__dirname, '../src')

test('BlueOS resolveSquareWatchDialSpec isolates round watches and resolves squircle_halo, dual_rail, bento_2x2, and hud_dock', () => {
  const roundSpec = resolveSquareWatchDialSpec(
    true,
    false,
    { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringPct: 85 },
    { vehicleType: 'car' },
    null,
    false
  )
  assert.equal(roundSpec.enabled, false)
  assert.equal(roundSpec.perimeterEnabled, false)

  const haloSpec = resolveSquareWatchDialSpec(
    false,
    false,
    { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringCh: 'ev', ringPct: 88, ringState: 'charging' },
    { vehicleType: 'car' },
    null,
    false
  )
  assert.equal(haloSpec.enabled, true)
  assert.equal(haloSpec.isHalo, true)
  assert.equal(haloSpec.sqLayout, 'bento_2x2')
  assert.equal(haloSpec.primaryColor, '#10b981')
  assert.match(haloSpec.haloClass, /sq-halo-charging/)
  assert.equal(haloSpec.badgeText, '⚡ 88%')

  const dualSpec = resolveSquareWatchDialSpec(
    false,
    true,
    { sqStyle: 'dual_rail', sqLayout: 'hud_dock' },
    {
      vehicleType: 'car',
      motion: '已驻车',
      energyItems: [
        { id: 'electric', hasBar: true, percent: 76 },
        { id: 'fuel', hasBar: true, percent: 59 }
      ]
    },
    null,
    true // ignored in Lite
  )
  assert.equal(dualSpec.isDualRail, true)
  assert.equal(dualSpec.sqLayout, 'hud_dock')
  assert.equal(dualSpec.primaryFillClass, 'sq-fill-ev')
  assert.equal(dualSpec.secondaryFillClass, 'sq-fill-fuel')
  assert.equal(dualSpec.badgeText, '')

  const hud = buildSquareHudSlots([
    { id: 'lock', label: '车锁', icon: '/common/images/lock.png', ready: true },
    { id: 'climate', label: '空调', icon: '/common/images/climate.png', ready: true },
    { id: 'trunk', label: '后备箱', icon: '/common/images/trunk.png', ready: true },
    { id: 'find', label: '寻车', icon: '/common/images/find.png', ready: true },
    { id: 'vent', label: '窗微开', icon: '/common/images/window_vent.png', ready: true }
  ])
  assert.equal(hud.length, 4)

  const phevHalo = resolveSquareWatchDialSpec(
    false,
    false,
    { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2' },
    {
      vehicleType: 'car',
      motion: '已驻车',
      energyItems: [
        { id: 'electric', hasBar: true, percent: 58 },
        { id: 'fuel', hasBar: true, percent: 88 }
      ]
    },
    null,
    false
  )
  assert.equal(phevHalo.channel, 'dual')
  assert.equal(phevHalo.perim.isDual, true)
  assert.equal(phevHalo.perim.bottomLeftPct, 100)
  assert.equal(phevHalo.perim.rightEdgePct, 100)
  assert.equal(phevHalo.badgeText, '电58% · 油88%')
})

test('BlueOS watch-square controller projects squareDial state and Garage/{index,lite}.ux obey 100% opaque Lite rule', () => {
  const outbound = []
  const renders = []
  const ctrl = createGarageController({
    lite: true,
    deviceType: 'watch-square',
    appVersion: '1.1.1',
    appVersionCode: 13,
    transport: {
      sendJson(obj) { outbound.push(obj) },
      resumeForeground() { return true },
      prepareExit() {},
      close() {},
      isServiceReady() { return true },
      lastError() { return '' }
    },
    onRender(s) { renders.push(s) }
  })

  ctrl.onShow()
  ctrl.onConnectionChange(true)
  const hello = outbound[0]
  ctrl.onPhoneMessage({
    v: 1,
    id: hello.id,
    type: 'hello-reply',
    protocol: 1,
    phoneApp: '1.1.2',
    brand: 'GALAXY',
    vehicleId: 'v_gt',
    features: ['confirm', 'cancel', 'refresh'],
    dial: {
      rev: 2,
      sqStyle: 'squircle_halo',
      sqLayout: 'hud_dock',
      ringCh: 'ev',
      ringPct: 81
    }
  })
  const status = outbound[outbound.length - 1]
  ctrl.onPhoneMessage({
    v: 1,
    id: status.id,
    type: 'reply',
    mode: 'live',
    status: 'ready',
    brand: 'GALAXY',
    vehicleId: 'v_gt',
    vehicleName: '星舰7',
    mapped: ['lock', 'climate', 'trunk', 'find'],
    available: ['lock', 'climate', 'trunk', 'find'],
    vehicle: {
      totalKm: 824,
      electricPercent: 81,
      motion: '已驻车',
      updatedLabel: '刚刚',
      updatedAt: 1795482900000
    },
    dial: {
      rev: 2,
      sqStyle: 'squircle_halo',
      sqLayout: 'hud_dock',
      ringCh: 'ev',
      ringPct: 81
    }
  })

  const latest = renders[renders.length - 1]
  assert.equal(latest.isRound, false)
  assert.equal(latest.squareDialEnabled, true)
  assert.equal(latest.squareHaloEnabled, true)
  assert.equal(latest.isSquareHudLayout, true)
  assert.equal(latest.squareHudSlots.length, 4)

  const indexUx = fs.readFileSync(path.join(srcRoot, 'Garage/index.ux'), 'utf8')
  const liteUx = fs.readFileSync(path.join(srcRoot, 'Garage/lite.ux'), 'utf8')
  assert.match(indexUx, /squareHaloClass/)
  assert.match(indexUx, /isSquareHudLayout/)
  assert.match(liteUx, /squareHaloClass/)
  assert.match(liteUx, /isSquareHudLayout/)

  const liteStyle = readPageStyles(path.join(srcRoot, 'Garage/lite.ux'))
  assert.equal(/rgba\s*\(/i.test(liteStyle), false)
})
