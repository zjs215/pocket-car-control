import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import * as protocol from '../entry/src/main/ets/lib/wear-session-core.js'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '../../..')
const fixtures = JSON.parse(fs.readFileSync(path.join(repoRoot, 'protocol/band-message-v1-fixtures.json'), 'utf8'))

test('Huawei Stage Wearable synced wear-session-core.js matches canonical protocol/wear-garage-session-core.mjs', () => {
  const canonical = fs.readFileSync(path.join(repoRoot, 'protocol/wear-garage-session-core.mjs'), 'utf8').replace(/\r\n/g, '\n')
  const synced = fs.readFileSync(path.join(__dirname, '../entry/src/main/ets/lib/wear-session-core.js'), 'utf8').replace(/\r\n/g, '\n')
  assert.ok(synced.endsWith(canonical))
  assert.equal(protocol.PROTOCOL_VERSION, fixtures.meta.protocolVersion)
  assert.equal(protocol.MIN_PHONE_APP, fixtures.meta.minPhoneApp)
  assert.deepEqual(
    protocol.ACTIONS,
    fixtures.actions.map((item) => [item.id, item.wearLabel])
  )
})

test('Huawei Stage Wearable acceptsPrepareDirection matches all 26 BandMessage v1 prepareDirections contracts', () => {
  assert.ok(fixtures.actions.length >= 26)
  for (const item of fixtures.actions) {
    const allowed = item.prepareDirections || []
    for (const dir of ['lock', 'unlock', 'open', 'close']) {
      assert.equal(
        protocol.acceptsPrepareDirection(item.id, dir),
        allowed.includes(dir),
        `${item.id}:${dir} must match BandMessage.java acceptsDirection`
      )
    }
    assert.equal(protocol.acceptsPrepareDirection(item.id, ''), false)
  }
})
