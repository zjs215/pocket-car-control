import test from 'node:test'
import assert from 'node:assert/strict'

import {
  MAX_DIRECT_UTF8_BYTES,
  MAX_ENVELOPE_UTF8_BYTES,
  WEAR_ENGINE_P2P_MAX_BYTES,
  createFrameAssembler,
  encodeOutboundFrames,
  utf8ByteLength
} from '../entry/src/main/js/MainAbility/lib/frames.mjs'

test('small UTF-8 payloads pass through in a single direct packet', () => {
  const compact = JSON.stringify({ v: 1, id: 'hello_1', type: 'hello', bandApp: '0.1.0', minPhoneApp: '0.1.14' })
  assert.ok(utf8ByteLength(compact) < MAX_DIRECT_UTF8_BYTES)
  const frames = encodeOutboundFrames(compact)
  assert.equal(frames.length, 1)
  assert.equal(frames[0], compact)

  const assembler = createFrameAssembler()
  assert.equal(assembler.accept(frames[0], 1000), compact)
  assert.equal(assembler.inflightCount(), 0)
})

test('large multi-byte Chinese + emoji + escaped JSON payloads chunk under 1 KB and reassemble out of order', () => {
  let notes = ''
  for (let i = 0; i < 36; i++) {
    notes += `银河E5-第${i}台座驾"引号\\反斜杠"🚗|`
  }
  const large = JSON.stringify({
    v: 1,
    id: 'st_88',
    type: 'reply',
    status: 'ready',
    vehicleName: '吉利银河 E5 探索+ 旗舰版',
    notes
  })
  assert.ok(utf8ByteLength(large) > MAX_DIRECT_UTF8_BYTES)

  const frames = encodeOutboundFrames(large, 'msg_gt6')
  assert.ok(frames.length >= 2)
  for (const frame of frames) {
    const bytes = utf8ByteLength(frame)
    assert.ok(bytes <= MAX_ENVELOPE_UTF8_BYTES, `envelope exceeded 980B safety cap: ${bytes}`)
    assert.ok(bytes < WEAR_ENGINE_P2P_MAX_BYTES)
    assert.equal(bytes, Buffer.byteLength(frame, 'utf8'))
  }

  const assembler = createFrameAssembler()
  // Out of order + duplicate chunk
  assert.equal(assembler.accept(frames.at(-1), 2000), null)
  assert.equal(assembler.inflightCount(), 1)
  assert.equal(assembler.accept(frames.at(-1), 2010), null)
  for (let i = 0; i < frames.length - 2; i++) {
    assert.equal(assembler.accept(frames[i], 2020 + i), null)
  }
  assert.equal(assembler.accept(frames.at(-2), 2050), large)
  assert.equal(assembler.inflightCount(), 0)
})

test('payload containing literal "_hwf" marker wraps safely and expired partial assemblies evict after TTL', () => {
  const withMarker = '{"_hwf":99,"vehicleName":"test"}'
  const frames = encodeOutboundFrames(withMarker, 'lit1')
  assert.equal(frames.length, 1)
  const assembler = createFrameAssembler()
  assert.equal(assembler.accept(frames[0], 100), withMarker)

  const big = 'X'.repeat(1700)
  const bigFrames = encodeOutboundFrames(big, 'ttl1')
  assert.equal(bigFrames.length, 3)
  assert.equal(assembler.accept(bigFrames[0], 1000), null)
  assert.equal(assembler.inflightCount(), 1)

  // Arrive after 3000ms TTL -> evicted
  const quick = '{"v":1,"id":"2","type":"status"}'
  assert.equal(assembler.accept(quick, 5000), quick)
  assert.equal(assembler.inflightCount(), 0)
})
