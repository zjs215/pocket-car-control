import assert from 'node:assert/strict'
import test from 'node:test'

import {
  createFrameAssembler,
  decodeUtf8Bytes,
  encodeOutboundFrames,
  encodeUtf8Bytes,
  utf8ByteLength
} from '../entry/src/main/ets/lib/frames.js'

test('UTF-8 Uint8Array round-trip handles ASCII, Chinese vehicle names, and surrogate-pair emoji losslessly', () => {
  const sample = '{"v":1,"vehicle":"问界 M9 🚗 · 银河星舰7","status":"已上锁"}'
  const bytes = encodeUtf8Bytes(sample)
  assert.equal(bytes instanceof Uint8Array, true)
  assert.equal(bytes.length, utf8ByteLength(sample))
  assert.equal(decodeUtf8Bytes(bytes), sample)
})

test('large multi-vehicle JSON chunks under 1 KB and reassembles out-of-order Uint8Array packets', () => {
  const roster = Array.from({ length: 12 }, (_, idx) => ({
    id: `veh_${idx}`,
    name: `测试车辆-${idx}-长名称座舱`,
    brand: 'AITO',
    metric: `${420 + idx * 15} km`
  }))
  const bigJson = JSON.stringify({
    v: 1,
    id: 'msg_stage_01',
    type: 'reply',
    status: 'ready',
    vehicles: roster
  })
  const frames = encodeOutboundFrames(bigJson, 'stage01')
  assert.ok(frames.length >= 2)
  for (const frame of frames) {
    assert.ok(utf8ByteLength(frame) <= 980)
  }

  const assembler = createFrameAssembler({ now: () => 1000 })
  for (let i = frames.length - 1; i >= 1; i--) {
    assert.equal(assembler.accept(encodeUtf8Bytes(frames[i]), 1000), null)
  }
  const reassembled = assembler.accept(encodeUtf8Bytes(frames[0]), 1005)
  assert.equal(reassembled, bigJson)
  assert.equal(assembler.inflightCount(), 0)
})
