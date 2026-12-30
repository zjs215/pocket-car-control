import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import { EventBus } from '../shared/event.js'
import {
  HM_MESSAGE_PROTO_HEADER,
  HM_MESSAGE_PROTO_PAYLOAD,
  MESSAGE_HEADER,
  MessageFlag,
  MessagePayloadDataTypeOp,
  MessagePayloadOpCode,
  MessagePayloadType,
  MessageType,
  MessageVersion,
  createMessageBuilderClass
} from '../shared/message-core.js'
import { MessageBuilder as SideMessageBuilder } from '../shared/message-side.js'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const sharedDir = path.resolve(__dirname, '../shared')

function makePayloadFrame({
  traceId = 10001,
  spanId = 1001,
  seqId = 1,
  totalLength,
  payload,
  payloadLength = payload.byteLength,
  payloadType = MessagePayloadType.Request,
  opCode = MessagePayloadOpCode.Finished,
  contentType = MessagePayloadDataTypeOp.BIN,
  dataType = MessagePayloadDataTypeOp.BIN,
  timestamp1 = 123456
}) {
  const buf = Buffer.alloc(HM_MESSAGE_PROTO_HEADER + payload.byteLength)
  let offset = 0
  buf.writeUInt32LE(traceId, offset); offset += 4
  buf.writeUInt32LE(0, offset); offset += 4
  buf.writeUInt32LE(spanId, offset); offset += 4
  buf.writeUInt32LE(seqId, offset); offset += 4
  buf.writeUInt32LE(totalLength, offset); offset += 4
  buf.writeUInt32LE(payloadLength, offset); offset += 4
  buf.writeUInt8(payloadType, offset); offset += 1
  buf.writeUInt8(opCode, offset); offset += 1
  buf.writeUInt32LE(timestamp1, offset); offset += 4
  offset += 24 // timestamp2..timestamp7
  buf.writeUInt8(contentType, offset); offset += 1
  buf.writeUInt8(dataType, offset); offset += 1
  buf.writeUInt16LE(0, offset); offset += 2
  buf.writeUInt32LE(0, offset); offset += 4
  buf.writeUInt32LE(0, offset); offset += 4
  payload.copy(buf, offset)
  return buf
}

test('message-core and message-side never import watch-only @zos modules', () => {
  const coreSrc = fs.readFileSync(path.join(sharedDir, 'message-core.js'), 'utf8')
  const sideSrc = fs.readFileSync(path.join(sharedDir, 'message-side.js'), 'utf8')
  const watchSrc = fs.readFileSync(path.join(sharedDir, 'message.js'), 'utf8')

  assert.equal(coreSrc.includes('@zos/'), false)
  assert.equal(sideSrc.includes('@zos/'), false)
  assert.equal(watchSrc.includes('@zos/utils'), true)
})

test('watch and side MessageBuilder produce identical HmProtocol wire bytes and round-trip 1/2/8/32 chunks', () => {
  const sentBySide = []
  const sentByDevice = []

  const CustomBuilder = createMessageBuilderClass({
    EventBus,
    resolveLogger: () => null,
    sendBySide: (buf) => sentBySide.push(Buffer.from(buf.buffer))
  })

  const side = new CustomBuilder({ clock: () => 424242 })
  side.waitingShakePromise = Promise.resolve()

  const device = new CustomBuilder({
    appId: 1094520,
    appDevicePort: 20,
    appSidePort: 31,
    clock: () => 424242,
    ble: {
      send(arrayBuf, len) {
        sentByDevice.push(Buffer.from(arrayBuf).subarray(0, len))
        return true
      }
    }
  })
  // Simulate device environment flag for framing check
  device.isDevice = true
  device.isSide = false
  device.sendMsg = device.getSafeSend()

  for (const chunkCount of [1, 2, 8, 32]) {
    sentBySide.length = 0
    sentByDevice.length = 0
    const size = chunkCount === 1 ? 512 : (chunkCount - 1) * HM_MESSAGE_PROTO_PAYLOAD + 137
    const source = Buffer.alloc(size)
    for (let i = 0; i < size; i++) source[i] = (i * 31 + chunkCount) & 0xff

    side.sendHmProtocol({
      requestId: 5000 + chunkCount,
      dataBin: source,
      type: MessagePayloadType.Request,
      contentType: MessagePayloadDataTypeOp.BIN,
      dataType: MessagePayloadDataTypeOp.BIN
    })
    device.sendHmProtocol({
      requestId: 5000 + chunkCount,
      dataBin: source,
      type: MessagePayloadType.Request,
      contentType: MessagePayloadDataTypeOp.BIN,
      dataType: MessagePayloadDataTypeOp.BIN
    })

    assert.equal(sentBySide.length, chunkCount)
    assert.equal(sentByDevice.length, chunkCount)

    // Device outer bin wraps the exact 66-byte HmProtocol frame after the 16-byte BLE header
    for (let i = 0; i < chunkCount; i++) {
      const innerFromDevice = sentByDevice[i].subarray(MESSAGE_HEADER)
      // Compare everything except spanId (bytes 8..12) which increments per sendHmProtocol call
      assert.deepEqual(innerFromDevice.subarray(0, 8), sentBySide[i].subarray(0, 8))
      assert.deepEqual(innerFromDevice.subarray(12), sentBySide[i].subarray(12))
    }

    // Feed frames in reverse order with duplicate retransmissions into receiver
    const receiver = new SideMessageBuilder()
    const received = []
    receiver.on('request', ({ request }) => received.push(Buffer.from(request.payload)))

    for (let i = chunkCount - 1; i >= 0; i--) {
      receiver.onMessage(sentBySide[i])
      if (i % 2 === 0) {
        // Idempotent duplicate frame must not double-count or dispatch twice
        receiver.onMessage(sentBySide[i])
      }
    }

    assert.equal(received.length, 1)
    assert.deepEqual(received[0], source)
    assert.equal(receiver.sessionMgr.size(), 0)
  }
})

test('interleaved requests stay isolated while conflicting chunks and bad totalLength abort cleanly without pre-allocating', () => {
  const receiver = new SideMessageBuilder()
  const delivered = []
  const errors = []
  receiver.on('request', ({ request }) => delivered.push({ id: request.traceId, data: request.payload.toString('utf8') }))
  receiver.on('error', (err) => errors.push(err.message))

  const a1 = Buffer.from('hello-')
  const a2 = Buffer.from('world')
  const b1 = Buffer.from('pocket-')
  const b2 = Buffer.from('car')

  receiver.onMessage(makePayloadFrame({ traceId: 7001, seqId: 1, totalLength: 11, payload: a1, opCode: MessagePayloadOpCode.Continued }))
  receiver.onMessage(makePayloadFrame({ traceId: 7002, seqId: 1, totalLength: 10, payload: b1, opCode: MessagePayloadOpCode.Continued }))
  receiver.onMessage(makePayloadFrame({ traceId: 7002, seqId: 2, totalLength: 10, payload: b2, opCode: MessagePayloadOpCode.Finished }))
  receiver.onMessage(makePayloadFrame({ traceId: 7001, seqId: 2, totalLength: 11, payload: a2, opCode: MessagePayloadOpCode.Finished }))

  assert.deepEqual(delivered, [
    { id: 7002, data: 'pocket-car' },
    { id: 7001, data: 'hello-world' }
  ])
  assert.equal(errors.length, 0)

  // Conflicting duplicate chunk (same seqId, different bytes) must abort and never dispatch
  receiver.onMessage(makePayloadFrame({ traceId: 7003, seqId: 1, totalLength: 8, payload: Buffer.from('aaaa'), opCode: MessagePayloadOpCode.Continued }))
  receiver.onMessage(makePayloadFrame({ traceId: 7003, seqId: 1, totalLength: 8, payload: Buffer.from('bbbb'), opCode: MessagePayloadOpCode.Continued }))
  assert.equal(delivered.length, 2)
  assert.equal(errors.length, 1)
  assert.equal(receiver.sessionMgr.size(), 0)

  // Forged huge totalLength with premature Finished aborts without allocating declared size
  receiver.onMessage(makePayloadFrame({ traceId: 7004, seqId: 1, totalLength: 0x7fffffff, payload: Buffer.from('tiny'), opCode: MessagePayloadOpCode.Finished }))
  assert.equal(delivered.length, 2)
  assert.equal(errors.length, 2)
  assert.equal(receiver.sessionMgr.size(), 0)
})

test('request() cleans up both response and error listeners and cancels pending timer on resolve and timeout', async () => {
  const sentFrames = []
  const CustomBuilder = createMessageBuilderClass({
    EventBus,
    resolveLogger: () => null,
    sendBySide: (buf) => sentFrames.push(Buffer.from(buf.buffer))
  })

  const builder = new CustomBuilder()
  builder.waitingShakePromise = Promise.resolve()

  // 1. Timeout path must remove both 'response' and 'error' listeners
  await assert.rejects(
    builder.request({ ping: 1 }, { timeout: 25 }),
    /Timed out in 25ms/
  )
  assert.equal(builder.count('response'), 0)
  assert.equal(builder.count('error'), 0)

  // 2. Fast success path must remove listeners and clear its 60s timer immediately
  sentFrames.length = 0
  const pending = builder.request({ action: 'status' }, { timeout: 60000 })
  await Promise.resolve()
  assert.equal(sentFrames.length, 1)
  const parsedReq = builder.readPayload(sentFrames[0])
  const replyPayload = Buffer.from(JSON.stringify({ ok: true }), 'utf8')
  builder.onMessage(makePayloadFrame({
    traceId: parsedReq.traceId,
    seqId: 1,
    totalLength: replyPayload.byteLength,
    payload: replyPayload,
    payloadType: MessagePayloadType.Response,
    opCode: MessagePayloadOpCode.Finished,
    contentType: MessagePayloadDataTypeOp.JSON,
    dataType: MessagePayloadDataTypeOp.JSON
  }))

  const res = await pending
  assert.deepEqual(res, { ok: true })
  assert.equal(builder.count('response'), 0)
  assert.equal(builder.count('error'), 0)
})

test('disConnect, Close frame, and TTL eviction release unfinished fragment sessions', () => {
  let now = 1000
  const CustomBuilder = createMessageBuilderClass({
    EventBus,
    resolveLogger: () => null,
    sendBySide: () => {}
  })

  const builder = new CustomBuilder({
    appId: 1,
    appDevicePort: 20,
    appSidePort: 30,
    sessionTtlMs: 5000,
    clock: () => now,
    ble: {
      send: () => true,
      disConnect: () => {}
    }
  })

  // Stale session eviction on next session creation
  builder.onMessage(makePayloadFrame({ traceId: 8001, seqId: 1, totalLength: 10, payload: Buffer.from('half1'), opCode: MessagePayloadOpCode.Continued }))
  assert.equal(builder.sessionMgr.size(), 1)
  now += 6000
  builder.onMessage(makePayloadFrame({ traceId: 8002, seqId: 1, totalLength: 10, payload: Buffer.from('half2'), opCode: MessagePayloadOpCode.Continued }))
  assert.equal(builder.sessionMgr.has(8001, MessagePayloadType.Request), false)
  assert.equal(builder.sessionMgr.has(8002, MessagePayloadType.Request), true)

  // Inbound Close frame clears incomplete sessions
  const closeBin = builder.buildBin({
    flag: MessageFlag.App,
    version: MessageVersion.Version1,
    type: MessageType.Close,
    port1: 30,
    port2: 20,
    appId: 1,
    extra: 0,
    payload: Buffer.from([1])
  })
  builder.onFragmentData(closeBin)
  assert.equal(builder.sessionMgr.size(), 0)

  // Explicit disConnect() clears incomplete sessions
  builder.onMessage(makePayloadFrame({ traceId: 8003, seqId: 1, totalLength: 10, payload: Buffer.from('half3'), opCode: MessagePayloadOpCode.Continued }))
  assert.equal(builder.sessionMgr.size(), 1)
  builder.disConnect()
  assert.equal(builder.sessionMgr.size(), 0)
})
