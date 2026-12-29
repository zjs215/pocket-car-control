import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import { resolveSquareWatchDialSpec } from '../shared/appearance.mjs'
import { createZeppGarageController } from '../shared/zepp-garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const zeppRoot = path.resolve(__dirname, '..')

test('Zepp OS resolveSquareWatchDialSpec supports all square Amazfit targets while isolating circular targets', () => {
  const appJson = JSON.parse(fs.readFileSync(path.join(zeppRoot, 'app.json'), 'utf8'))
  const squarePlatforms = Object.entries(appJson.targets || {}).filter(([k]) => /-s\d|square|rect/i.test(k) || !/-r\d/i.test(k)).flatMap(([, v]) => v.platforms || [])
  assert.ok(squarePlatforms.length >= 17)

  const roundIgnored = resolveSquareWatchDialSpec(
    true,
    { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringPct: 80 },
    { vehicleType: 'car' },
    null,
    false
  )
  assert.equal(roundIgnored.enabled, false)

  const halo = resolveSquareWatchDialSpec(
    false,
    { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringCh: 'ev', ringPct: 83, ringState: 'charging' },
    { vehicleType: 'car' },
    null,
    false
  )
  assert.equal(halo.enabled, true)
  assert.equal(halo.perimeterEnabled, true)
  assert.equal(halo.primaryColor, 0x10b981)
  assert.equal(halo.badgeText, '⚡ 83%')

  const dual = resolveSquareWatchDialSpec(
    false,
    { sqStyle: 'dual_rail', sqLayout: 'hud_dock' },
    {
      vehicleType: 'car',
      motion: '已驻车',
      energyItems: [
        { id: 'electric', hasBar: true, percent: 72 },
        { id: 'fuel', hasBar: true, percent: 64 }
      ]
    },
    null,
    false
  )
  assert.equal(dual.enabled, true)
  assert.equal(dual.channel, 'dual')
  assert.equal(dual.primaryPct, 72)
  assert.equal(dual.secondaryRenderPct, 64)
  assert.equal(dual.primaryColor, 0x34d399)
  assert.equal(dual.secondaryColor, 0x60a5fa)
  assert.equal(dual.badgeText, '')

  const phevHalo = resolveSquareWatchDialSpec(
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
  assert.equal(phevHalo.primaryPct, 58)
  assert.equal(phevHalo.secondaryRenderPct, 88)
  assert.equal(phevHalo.badgeText, '电58% · 油88%')
})

test('Zepp OS square controller projects squareDial and pages/index.js sets enable: false on decorative perimeter widgets', async () => {
  let latestView = null
  const ctrl = createZeppGarageController({
    isRound: false,
    appVersion: '0.2.2',
    appVersionCode: 4,
    deviceName: 'Amazfit Active',
    deviceSource: 8519937,
    bridge: {
      async request(req) {
        if (req.method === 'BRIDGE_HELLO') return { ok: true, state: 'paired' }
        if (req.method === 'BAND_MESSAGE') {
          const parsed = JSON.parse(req.payload)
          if (parsed.type === 'hello') {
            return {
              ok: true,
              messages: [{
                v: 1,
                id: parsed.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '1.1.2',
                brand: 'GALAXY',
                vehicleId: 'v_sq',
                features: ['confirm', 'cancel', 'refresh'],
                dial: {
                  rev: 4,
                  sqStyle: 'dual_rail',
                  sqLayout: 'bento_2x2',
                  ringCh: 'dual',
                  ringPct: 77,
                  ringSubPct: 55
                }
              }]
            }
          }
          return { ok: true, messages: [] }
        }
        return { ok: true }
      }
    },
    onRender(view) { latestView = view }
  })

  ctrl.onShow()
  await new Promise(r => setTimeout(r, 35))
  ctrl.onDestroy()

  assert.ok(latestView)
  assert.equal(latestView.isRound, false)
  assert.equal(latestView.squareDial.enabled, true)
  assert.equal(latestView.squareDial.sqStyle, 'dual_rail')
  assert.equal(latestView.squareDial.sqLayout, 'bento_2x2')
  assert.equal(latestView.squareDial.primaryPct, 77)
  assert.equal(latestView.squareDial.secondaryRenderPct, 55)

  const pageSrc = fs.readFileSync(path.join(zeppRoot, 'pages/index.js'), 'utf8')
  const fnIdx = pageSrc.indexOf('renderSquareOuterFrame(sq, W, H)')
  assert.ok(fnIdx > 0)
  const fnSlice = pageSrc.slice(fnIdx, pageSrc.indexOf('renderSquareHudControlButtons', fnIdx))
  const createCalls = (fnSlice.match(/createWidget\(/g) || []).length
  const disableCalls = (fnSlice.match(/enable:\s*false/g) || []).length
  assert.ok(createCalls >= 8)
  assert.equal(disableCalls, createCalls, 'Every decorative square perimeter widget in Zepp OS must pass enable: false')
})
