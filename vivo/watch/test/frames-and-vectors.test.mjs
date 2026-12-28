import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import { crc16Ccitt, decodeUtf8, encodeUtf8 } from '../src/lib/utf8.mjs'
import {
  CURSOR_DONE,
  MAX_ATT_BYTES,
  MAX_NEGOTIATED_ATT_BYTES,
  MAX_MESSAGE_BYTES,
  RX_DELIVERED,
  RX_MTU_NEGOTIATED_FLAG,
  buildPhoneResetFrame,
  TYPE_PHONE_CHUNK,
  TYPE_WATCH_BYE,
  TYPE_WATCH_CHUNK,
  TYPE_WATCH_IDLE,
  buildByeFrame,
  buildIdleFrame,
  buildPhoneCursorFrame,
  createChunkAssembler,
  createWatchMailbox,
  packetizeMessage,
  parseFrame
} from '../src/lib/frames.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const vectorPath = path.join(__dirname, 'fixtures/ble-vectors.json')

test('UTF-8 and CRC-16/CCITT-FALSE match standard test vectors including surrogate pairs', () => {
  const check = encodeUtf8('123456789')
  assert.equal(crc16Ccitt(check), 0x29b1)

  const samples = [
    '{"v":1,"id":"hello_1","type":"hello"}',
    '{"v":1,"id":"st_2","type":"reply","status":"ready","vehicleName":"深蓝S07🚗","message":"已读取手机车况"}',
    '边界长度测试_' + '甲乙丙丁'.repeat(120)
  ]
  for (const sample of samples) {
    const encoded = encodeUtf8(sample)
    assert.deepEqual(Array.from(encoded), Array.from(Buffer.from(sample, 'utf8')))
    assert.equal(decodeUtf8(encoded), sample)
  }

  // Reject invalid UTF-8 sequences cleanly
  assert.equal(decodeUtf8(new Uint8Array([0xc0, 0xaf])), null)
  assert.equal(decodeUtf8(new Uint8Array([0xed, 0xa0, 0x80])), null)
})

test('20-byte chunk packetizer and assembler handle boundaries and reject corruption', () => {
  const maxPayload = 'x'.repeat(MAX_MESSAGE_BYTES)
  const chunks = packetizeMessage(TYPE_PHONE_CHUNK, 42, maxPayload)
  assert.equal(chunks.length, 129)
  for (const packet of chunks) {
    assert.ok(packet.length <= MAX_ATT_BYTES)
  }

  const assembler = createChunkAssembler(TYPE_PHONE_CHUNK)
  for (let i = 0; i < chunks.length - 1; i++) {
    const step = assembler.accept(chunks[i])
    assert.equal(step.status, 'partial')
    assert.equal(step.nextIndex, i + 1)
  }
  const done = assembler.accept(chunks[chunks.length - 1])
  assert.equal(done.status, 'complete')
  assert.equal(done.msgId, 42)
  assert.equal(done.text, maxPayload)

  // Tamper one byte -> must report crc_error
  const badChunks = packetizeMessage(TYPE_PHONE_CHUNK, 7, '{"v":1,"id":"hello_7","type":"hello"}')
  badChunks[0][5] ^= 0xff
  for (let i = 0; i < badChunks.length - 1; i++) assembler.accept(badChunks[i])
  const corrupted = assembler.accept(badChunks[badChunks.length - 1])
  assert.equal(corrupted.status, 'crc_error')
})

test('watch mailbox supports idempotent cursor reads, dequeue, and BYE closing marker', () => {
  const mailbox = createWatchMailbox(4)
  assert.equal(parseFrame(mailbox.readNextPacket()).type, TYPE_WATCH_IDLE)

  const msg = '{"v":1,"id":"prep_101","type":"prepare","action":"trunk","brand":"DEEPAL_EXTERNAL","controlDirection":"open"}'
  const id = mailbox.enqueue(msg)
  assert.equal(id, 1)

  // Duplicate read without cursor advance returns chunk 0 again (idempotent on BLE retry)
  const firstRead = parseFrame(mailbox.readNextPacket())
  const duplicateRead = parseFrame(mailbox.readNextPacket())
  assert.equal(firstRead.type, TYPE_WATCH_CHUNK)
  assert.equal(firstRead.index, 0)
  assert.equal(duplicateRead.index, 0)

  const assembler = createChunkAssembler(TYPE_WATCH_CHUNK)
  let step = assembler.accept(mailbox.readNextPacket())
  while (step.status === 'partial') {
    mailbox.handleWrite(buildPhoneCursorFrame(id, step.nextIndex))
    step = assembler.accept(mailbox.readNextPacket())
  }
  assert.equal(step.status, 'complete')
  assert.equal(step.text, msg)

  mailbox.handleWrite(buildPhoneCursorFrame(id, CURSOR_DONE))
  assert.equal(mailbox.pendingCount(), 0)
  assert.equal(parseFrame(mailbox.readNextPacket()).type, TYPE_WATCH_IDLE)

  mailbox.markClosing(true)
  assert.equal(parseFrame(mailbox.readNextPacket()).type, TYPE_WATCH_BYE)
  assert.deepEqual(Array.from(mailbox.readNextPacket()), Array.from(buildByeFrame()))
})

test('cross-language BLE wire vectors match fixture byte-for-byte', () => {
  assert.equal(fs.existsSync(vectorPath), true, 'ble-vectors.json fixture must exist')
  const fixture = JSON.parse(fs.readFileSync(vectorPath, 'utf8'))

  assert.equal(
    Buffer.from(buildIdleFrame(RX_DELIVERED, 19)).toString('hex'),
    fixture.idleDelivered19Hex
  )
  assert.equal(Buffer.from(buildByeFrame()).toString('hex'), fixture.byeHex)
  assert.equal(
    Buffer.from(buildPhoneCursorFrame(5, CURSOR_DONE)).toString('hex'),
    fixture.cursorDone5Hex
  )

  for (const item of fixture.messages) {
    const bytes = encodeUtf8(item.text)
    assert.equal(crc16Ccitt(bytes), item.crc16)
    const watchChunks = packetizeMessage(TYPE_WATCH_CHUNK, item.msgId, item.text).map(c => Buffer.from(c).toString('hex'))
    const phoneChunks = packetizeMessage(TYPE_PHONE_CHUNK, item.msgId, item.text).map(c => Buffer.from(c).toString('hex'))
    assert.deepEqual(watchChunks, item.watchChunksHex)
    assert.deepEqual(phoneChunks, item.phoneChunksHex)
  }
})

test('dynamic MTU negotiation upgrades chunk size up to 244B while preserving 20B compatibility with legacy peers', () => {
  const largeStatus = JSON.stringify({
    v: 1,
    id: 'st_99',
    type: 'reply',
    status: 'ready',
    brand: 'CHANGAN',
    brandName: '长安引力域',
    vehicleName: '长安 UNI-Z 智电 iDD',
    mapped: ['lock', 'unlock', 'climate_toggle', 'find'],
    available: ['lock', 'unlock', 'climate_toggle', 'find'],
    note: '共享链路大分片减压回归_' + '车况正常_'.repeat(60)
  })

  const legacyChunks = packetizeMessage(TYPE_PHONE_CHUNK, 11, largeStatus)
  const fastChunks = packetizeMessage(TYPE_PHONE_CHUNK, 11, largeStatus, MAX_NEGOTIATED_ATT_BYTES)
  assert.ok(legacyChunks.length >= 60)
  assert.ok(
    fastChunks.length <= 5 && fastChunks.length * 10 < legacyChunks.length,
    '244B ATT payload must cut chunk count by >90%'
  )

  const rx = createChunkAssembler(TYPE_PHONE_CHUNK)
  for (let i = 0; i < fastChunks.length - 1; i++) {
    assert.equal(rx.accept(fastChunks[i]).status, 'partial')
  }
  const done = rx.accept(fastChunks[fastChunks.length - 1])
  assert.equal(done.status, 'complete')
  assert.equal(done.text, largeStatus)

  // Mailbox queued BEFORE phone reset re-packetizes automatically when phone negotiates 244B
  const mailbox = createWatchMailbox(4)
  mailbox.enqueue(largeStatus)
  assert.equal(mailbox.readNextPacket().length, MAX_ATT_BYTES, 'defaults to 20B before RESET negotiation')

  const resetRes = mailbox.handleWrite(buildPhoneResetFrame(244))
  assert.equal(resetRes.kind, 'reset')
  assert.equal(resetRes.maxAttBytes, 244)
  assert.equal(mailbox.isMtuNegotiated(), true)
  assert.equal(mailbox.readNextPacket().length, MAX_NEGOTIATED_ATT_BYTES, 'repacketizes queued head to 244B')

  const watchRx = createChunkAssembler(TYPE_WATCH_CHUNK)
  let step = watchRx.accept(mailbox.readNextPacket())
  while (step.status === 'partial') {
    mailbox.handleWrite(buildPhoneCursorFrame(1, step.nextIndex))
    step = watchRx.accept(mailbox.readNextPacket())
  }
  assert.equal(step.status, 'complete')
  assert.equal(step.text, largeStatus)
  mailbox.handleWrite(buildPhoneCursorFrame(1, CURSOR_DONE))

  const negotiatedIdle = parseFrame(mailbox.readNextPacket())
  assert.equal(negotiatedIdle.type, TYPE_WATCH_IDLE)
  assert.notEqual(negotiatedIdle.rxState & RX_MTU_NEGOTIATED_FLAG, 0)

  // Legacy 0-arg RESET drops back to 20B cleanly
  mailbox.handleWrite(buildPhoneResetFrame())
  assert.equal(mailbox.maxAttBytes(), MAX_ATT_BYTES)
  assert.equal(mailbox.isMtuNegotiated(), false)
})

test('watch mailbox coalesces unread queued hello requests while preserving partially read head stream', () => {
  const mailbox = createWatchMailbox(8)
  const id1 = mailbox.enqueue(JSON.stringify({ v: 1, id: 'hello_1', type: 'hello' }))
  const id2 = mailbox.enqueue(JSON.stringify({ v: 1, id: 'hello_2', type: 'hello' }))
  assert.notEqual(id1, id2)
  assert.equal(mailbox.pendingCount(), 1, 'unread hello_1 must be superseded in-place by hello_2')

  // Once phone starts reading chunk 0 of hello_2, a subsequent hello_3 queues behind without corrupting head msgId
  const firstChunk = parseFrame(mailbox.readNextPacket())
  assert.equal(firstChunk.msgId, id2)
  const id3 = mailbox.enqueue(JSON.stringify({ v: 1, id: 'hello_3', type: 'hello' }))
  const id4 = mailbox.enqueue(JSON.stringify({ v: 1, id: 'hello_4', type: 'hello' }))
  assert.equal(mailbox.pendingCount(), 2, 'unread hello_3 is replaced by hello_4 while in-flight hello_2 stays intact')
  assert.equal(parseFrame(mailbox.readNextPacket()).msgId, id2)
  mailbox.handleWrite(buildPhoneCursorFrame(id2, CURSOR_DONE))
  assert.equal(parseFrame(mailbox.readNextPacket()).msgId, id4)
})
