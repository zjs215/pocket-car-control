import test from 'node:test'
import assert from 'node:assert/strict'
import { createSideBridge, HEADER_TOKEN, TOKEN_STORAGE_KEY } from '../shared/side-bridge-core.mjs'

function makeStorage() {
  const backing = new Map()
  return {
    getItem(k) { return backing.get(k) || '' },
    setItem(k, v) { backing.set(k, String(v)) },
    removeItem(k) { backing.delete(k) }
  }
}

test('BRIDGE_HELLO detects unpaired phone, pairs via BRIDGE_PAIR, forwards BAND_MESSAGE, and pushes long-poll packets', async () => {
  const storage = makeStorage()
  const pushed = []
  let nowMs = 1000
  let pairedToken = ''
  let pendingApproved = false
  let pollCount = 0

  const bridge = createSideBridge({
    storage,
    now: () => nowMs,
    idleStopMs: 60000,
    pollWaitMs: 50,
    inlineWaitMs: 100,
    pushToWatch: (pkt) => pushed.push(pkt),
    fetchFn: async (req) => {
      const token = (req.headers && req.headers[HEADER_TOKEN]) || ''
      if (req.url.endsWith('/v1/ping')) {
        return {
          status: 200,
          body: JSON.stringify({
            ok: true,
            paired: !!pairedToken && token === pairedToken,
            pendingApproval: false
          })
        }
      }
      if (req.url.endsWith('/v1/pair')) {
        const body = JSON.parse(req.body)
        assert.equal(body.deviceName, 'Amazfit Balance 2')
        assert.equal(body.deviceSource, 9568512)
        assert.ok(body.nonce.length >= 10)
        if (!pendingApproved) {
          return { status: 200, body: JSON.stringify({ status: 'pending' }) }
        }
        pairedToken = 'a'.repeat(64)
        return {
          status: 200,
          body: JSON.stringify({ status: 'paired', token: pairedToken, node: 'zepp:9568512' })
        }
      }
      if (req.url.includes('/v1/message')) {
        if (token !== pairedToken) {
          return { status: 401, body: JSON.stringify({ ok: false, error: 'unpaired' }) }
        }
        const inbound = JSON.parse(req.body)
        return {
          status: 200,
          body: JSON.stringify({
            ok: true,
            messages: [
              JSON.stringify({
                v: 1,
                id: inbound.id,
                type: 'hello-reply',
                protocol: 1,
                phoneApp: '0.7.1',
                brand: 'GALAXY'
              })
            ]
          })
        }
      }
      if (req.url.includes('/v1/poll')) {
        if (token !== pairedToken) {
          return { status: 401, body: JSON.stringify({ ok: false, error: 'unpaired' }) }
        }
        pollCount += 1
        if (pollCount === 1) {
          return {
            status: 200,
            body: JSON.stringify({
              ok: true,
              messages: [JSON.stringify({ v: 1, type: 'config', trigger: 'long_press', haptics: false })]
            })
          }
        }
        // Advance idle clock past idleStopMs to exit poll loop cleanly
        nowMs += 70000
        return { status: 200, body: JSON.stringify({ ok: true, messages: [] }) }
      }
      if (req.url.endsWith('/v1/bye')) {
        return { status: 200, body: JSON.stringify({ ok: true }) }
      }
      throw new Error('unexpected url: ' + req.url)
    }
  })

  const helloUnpaired = await bridge.handleWatchRequest({ method: 'BRIDGE_HELLO' })
  assert.equal(helloUnpaired.state, 'unpaired')
  assert.equal(bridge.hasToken(), false)

  const pairPending = await bridge.handleWatchRequest({
    method: 'BRIDGE_PAIR',
    deviceName: 'Amazfit Balance 2',
    deviceSource: 9568512
  })
  assert.equal(pairPending.state, 'pair_pending')

  pendingApproved = true
  const pairApproved = await bridge.handleWatchRequest({
    method: 'BRIDGE_PAIR',
    deviceName: 'Amazfit Balance 2',
    deviceSource: 9568512
  })
  assert.equal(pairApproved.state, 'paired')
  assert.equal(storage.getItem(TOKEN_STORAGE_KEY), 'a'.repeat(64))

  // Wait a microtask tick for long-poll push delivery
  await new Promise((r) => setTimeout(r, 20))
  assert.equal(pushed.length, 1)
  assert.equal(pushed[0].type, 'PHONE_PUSH')

  // Reset clock for active message send
  nowMs = 2000
  const bandRes = await bridge.handleWatchRequest({
    method: 'BAND_MESSAGE',
    payload: JSON.stringify({ v: 1, id: 'hello_1', type: 'hello', bandApp: '0.1.0' })
  })
  assert.equal(bandRes.ok, true)
  assert.equal(bandRes.messages.length, 1)
  assert.equal(JSON.parse(bandRes.messages[0]).brand, 'GALAXY')

  // Unpair clears token and stops polling
  const unpaired = await bridge.handleWatchRequest({ method: 'BRIDGE_UNPAIR' })
  assert.equal(unpaired.state, 'unpaired')
  assert.equal(bridge.hasToken(), false)
  assert.equal(bridge.isPolling(), false)
  bridge.destroy()
})

test('401 on BAND_MESSAGE clears stale token and signals unpaired immediately', async () => {
  const storage = makeStorage()
  storage.setItem(TOKEN_STORAGE_KEY, 'stale_token_value_12345678901234567890')
  const bridge = createSideBridge({
    storage,
    fetchFn: async () => ({ status: 401, body: JSON.stringify({ ok: false, error: 'unpaired' }) })
  })

  const res = await bridge.handleWatchRequest({
    method: 'BAND_MESSAGE',
    payload: '{"v":1,"id":"s1","type":"status"}'
  })
  assert.equal(res.ok, false)
  assert.equal(res.state, 'unpaired')
  assert.equal(bridge.hasToken(), false)
  bridge.destroy()
})
