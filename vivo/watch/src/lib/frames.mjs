import { crc16Ccitt, decodeUtf8, encodeUtf8 } from './utf8.mjs'

export const SERVICE_UUID = 'c7a45200-6b3e-4d91-a812-5f0e9c3d4b10'
export const MAILBOX_UUID = 'c7a45201-6b3e-4d91-a812-5f0e9c3d4b10'

export const PROTOCOL_VERSION = 1
export const MAX_ATT_BYTES = 20
export const MAX_NEGOTIATED_ATT_BYTES = 244
export const HEADER_BYTES = 4
export const MAX_CHUNK_DATA = 16
export const MAX_NEGOTIATED_CHUNK_DATA = MAX_NEGOTIATED_ATT_BYTES - HEADER_BYTES
export const CRC_BYTES = 2
export const MAX_MESSAGE_BYTES = 2048
export const MAX_CHUNKS = 129

export const TYPE_WATCH_IDLE = 0xb0
export const TYPE_WATCH_CHUNK = 0xb1
export const TYPE_PHONE_CURSOR = 0xb2
export const TYPE_PHONE_CHUNK = 0xb3
export const TYPE_PHONE_RESET = 0xb4
export const TYPE_WATCH_BYE = 0xbf

export const CURSOR_DONE = 0xff

export const RX_IDLE = 0x00
export const RX_PARTIAL = 0x01
export const RX_DELIVERED = 0x02
export const RX_STANDBY_FLAG = 0x10
export const RX_MTU_NEGOTIATED_FLAG = 0x40
export const RX_CRC_ERROR = 0xee

export function clampMaxAttBytes(rawAttBytes) {
  if (typeof rawAttBytes !== 'number' || !(rawAttBytes > MAX_ATT_BYTES)) {
    return MAX_ATT_BYTES
  }
  const floored = Math.floor(rawAttBytes)
  return floored > MAX_NEGOTIATED_ATT_BYTES ? MAX_NEGOTIATED_ATT_BYTES : floored
}

const MAGIC_TAG = [0x50, 0x43, 0x43, 0x31] // "PCC1"

export function buildIdleFrame(rxState, lastRxMsgId) {
  return new Uint8Array([
    TYPE_WATCH_IDLE,
    PROTOCOL_VERSION,
    (rxState || 0) & 0xff,
    (lastRxMsgId || 0) & 0xff,
    MAGIC_TAG[0],
    MAGIC_TAG[1],
    MAGIC_TAG[2],
    MAGIC_TAG[3]
  ])
}

export function buildByeFrame() {
  return new Uint8Array([
    TYPE_WATCH_BYE,
    PROTOCOL_VERSION,
    0x00,
    0x00,
    MAGIC_TAG[0],
    MAGIC_TAG[1],
    MAGIC_TAG[2],
    MAGIC_TAG[3]
  ])
}

export function buildPhoneCursorFrame(msgId, cursorOrDone) {
  return new Uint8Array([
    TYPE_PHONE_CURSOR,
    msgId & 0xff,
    cursorOrDone & 0xff,
    0x00
  ])
}

export function buildPhoneResetFrame(requestedMaxAttBytes) {
  const encodedAtt = (typeof requestedMaxAttBytes === 'number' && requestedMaxAttBytes > MAX_ATT_BYTES)
    ? (clampMaxAttBytes(requestedMaxAttBytes) & 0xff)
    : 0x00
  return new Uint8Array([TYPE_PHONE_RESET, PROTOCOL_VERSION, encodedAtt, 0x00])
}

export function packetizeMessage(typeByte, msgId, text, maxAttBytes) {
  if (typeByte !== TYPE_WATCH_CHUNK && typeByte !== TYPE_PHONE_CHUNK) {
    throw new Error('Unsupported chunk frame type')
  }
  const id = msgId & 0xff
  if (id < 1 || id > 255) throw new Error('Message ID must be 1..255')
  const payload = encodeUtf8(text)
  if (payload.length === 0 || payload.length > MAX_MESSAGE_BYTES) {
    throw new Error('Payload size out of bounds: ' + payload.length)
  }
  const crc = crc16Ccitt(payload, 0, payload.length)
  const framed = new Uint8Array(payload.length + CRC_BYTES)
  framed.set(payload, 0)
  framed[payload.length] = (crc >> 8) & 0xff
  framed[payload.length + 1] = crc & 0xff

  const chunkCap = clampMaxAttBytes(maxAttBytes) - HEADER_BYTES
  const totalChunks = Math.ceil(framed.length / chunkCap)
  const chunks = []
  for (let index = 0; index < totalChunks; index++) {
    const start = index * chunkCap
    const end = Math.min(framed.length, start + chunkCap)
    const sliceLen = end - start
    const packet = new Uint8Array(HEADER_BYTES + sliceLen)
    packet[0] = typeByte
    packet[1] = id
    packet[2] = index & 0xff
    packet[3] = totalChunks & 0xff
    for (let k = 0; k < sliceLen; k++) {
      packet[HEADER_BYTES + k] = framed[start + k]
    }
    chunks.push(packet)
  }
  return chunks
}

export function parseFrame(rawInput, maxAllowedAttBytes) {
  if (!rawInput) return null
  const bytes = rawInput instanceof Uint8Array ? rawInput : new Uint8Array(rawInput)
  const allowedAtt = typeof maxAllowedAttBytes === 'number' && maxAllowedAttBytes >= MAX_ATT_BYTES
    ? clampMaxAttBytes(maxAllowedAttBytes)
    : MAX_NEGOTIATED_ATT_BYTES
  if (bytes.length < HEADER_BYTES || bytes.length > allowedAtt) return null
  const type = bytes[0]
  if (type === TYPE_WATCH_IDLE || type === TYPE_WATCH_BYE) {
    if (bytes.length !== 8 || bytes[1] !== PROTOCOL_VERSION) return null
    if (
      bytes[4] !== MAGIC_TAG[0] ||
      bytes[5] !== MAGIC_TAG[1] ||
      bytes[6] !== MAGIC_TAG[2] ||
      bytes[7] !== MAGIC_TAG[3]
    ) {
      return null
    }
    return {
      type,
      version: bytes[1],
      rxState: bytes[2],
      lastRxMsgId: bytes[3]
    }
  }
  if (type === TYPE_PHONE_CURSOR) {
    if (bytes.length !== 4 || bytes[1] === 0) return null
    const cursor = bytes[2]
    if (cursor !== CURSOR_DONE && cursor >= MAX_CHUNKS) return null
    return { type, msgId: bytes[1], cursor }
  }
  if (type === TYPE_PHONE_RESET) {
    if (bytes.length !== 4 || bytes[1] !== PROTOCOL_VERSION) return null
    const rawReq = bytes[2] & 0xff
    const requestedMaxAttBytes = rawReq > MAX_ATT_BYTES ? clampMaxAttBytes(rawReq) : 0
    return { type, version: bytes[1], requestedMaxAttBytes }
  }
  if (type === TYPE_WATCH_CHUNK || type === TYPE_PHONE_CHUNK) {
    const msgId = bytes[1]
    const index = bytes[2]
    const total = bytes[3]
    const dataLen = bytes.length - HEADER_BYTES
    const allowedChunkData = allowedAtt - HEADER_BYTES
    if (msgId == 0 || total < 1 || total > MAX_CHUNKS || index >= total || dataLen < 1 || dataLen > allowedChunkData) return null
    if (index < total - 1 && dataLen < MAX_CHUNK_DATA) return null
    return {
      type,
      msgId,
      index,
      total,
      data: bytes.slice(HEADER_BYTES)
    }
  }
  return null
}

export function createChunkAssembler(expectedType) {
  let activeMsgId = 0
  let activeTotal = 0
  let activeStride = 0
  let parts = null
  let receivedCount = 0

  function reset() {
    activeMsgId = 0
    activeTotal = 0
    activeStride = 0
    parts = null
    receivedCount = 0
  }

  function accept(rawPacket) {
    const parsed = parseFrame(rawPacket)
    if (!parsed || parsed.type !== expectedType) return { status: 'invalid', msgId: 0 }
    if (parsed.msgId !== activeMsgId || parsed.total !== activeTotal || (parsed.index === 0 && receivedCount === 0)) {
      if (parsed.msgId !== activeMsgId || parsed.total !== activeTotal) {
        activeMsgId = parsed.msgId
        activeTotal = parsed.total
        activeStride = 0
        parts = new Array(parsed.total)
        receivedCount = 0
      }
    }
    const dataLen = parsed.data.length
    if (parsed.index < parsed.total - 1) {
      if (activeStride === 0) activeStride = dataLen
      else if (dataLen !== activeStride) return { status: 'invalid', msgId: 0 }
    } else if (activeStride > 0 && dataLen > activeStride) {
      return { status: 'invalid', msgId: 0 }
    }
    if (!parts[parsed.index]) {
      parts[parsed.index] = parsed.data
      receivedCount += 1
    } else {
      parts[parsed.index] = parsed.data
    }

    let nextMissing = -1
    for (let i = 0; i < activeTotal; i++) {
      if (!parts[i]) {
        nextMissing = i
        break
      }
    }
    if (nextMissing !== -1) {
      return { status: 'partial', msgId: activeMsgId, nextIndex: nextMissing }
    }

    let totalBytes = 0
    for (let i = 0; i < activeTotal; i++) totalBytes += parts[i].length
    const msgId = activeMsgId
    if (totalBytes <= CRC_BYTES || totalBytes > MAX_MESSAGE_BYTES + CRC_BYTES) {
      reset()
      return { status: 'bounds_error', msgId }
    }
    const merged = new Uint8Array(totalBytes)
    let offset = 0
    for (let i = 0; i < activeTotal; i++) {
      merged.set(parts[i], offset)
      offset += parts[i].length
    }
    reset()
    const payloadLen = totalBytes - CRC_BYTES
    const expectedCrc = ((merged[payloadLen] & 0xff) << 8) | (merged[payloadLen + 1] & 0xff)
    const actualCrc = crc16Ccitt(merged, 0, payloadLen)
    if (expectedCrc !== actualCrc) {
      return { status: 'crc_error', msgId }
    }
    const payloadBytes = merged.slice(0, payloadLen)
    const text = decodeUtf8(payloadBytes)
    if (text === null) return { status: 'utf8_error', msgId }
    return { status: 'complete', msgId, text, bytes: payloadBytes }
  }

  return { accept, reset }
}

export function createWatchMailbox(maxQueue) {
  const limit = typeof maxQueue === 'number' && maxQueue > 0 ? maxQueue : 16
  const queue = []
  let nextTxId = 1
  let closing = false
  let standby = false
  let sessionMaxAttBytes = MAX_ATT_BYTES
  let mtuNegotiated = false
  let rxState = RX_IDLE
  let lastRxMsgId = 0
  const inbound = createChunkAssembler(TYPE_PHONE_CHUNK)

  function allocateMsgId() {
    const id = nextTxId
    nextTxId = nextTxId >= 255 ? 1 : nextTxId + 1
    return id
  }

  function repacketizeQueuedMessages(nextMaxAttBytes) {
    for (let i = 0; i < queue.length; i++) {
      const item = queue[i]
      item.chunks = packetizeMessage(TYPE_WATCH_CHUNK, item.msgId, item.text, nextMaxAttBytes)
      item.cursor = 0
    }
  }

  function isHelloPayloadText(text) {
    return typeof text === 'string' && text.indexOf('"type":"hello"') !== -1
  }

  function enqueue(text) {
    if (closing) return 0
    if (isHelloPayloadText(text)) {
      for (let i = queue.length - 1; i >= 0; i--) {
        if (!queue[i].readStarted && queue[i].cursor === 0 && isHelloPayloadText(queue[i].text)) {
          queue.splice(i, 1)
        }
      }
    }
    const id = allocateMsgId()
    const chunks = packetizeMessage(TYPE_WATCH_CHUNK, id, text, sessionMaxAttBytes)
    if (queue.length >= limit) queue.shift()
    queue.push({ msgId: id, text, chunks, cursor: 0, readStarted: false })
    return id
  }

  function readNextPacket() {
    if (closing) return buildByeFrame()
    if (queue.length === 0) {
      let effectiveRxState = rxState
      if (rxState !== RX_CRC_ERROR) {
        if (standby) effectiveRxState |= RX_STANDBY_FLAG
        if (mtuNegotiated) effectiveRxState |= RX_MTU_NEGOTIATED_FLAG
      }
      return buildIdleFrame(effectiveRxState, lastRxMsgId)
    }
    const head = queue[0]
    head.readStarted = true
    const index = head.cursor >= 0 && head.cursor < head.chunks.length ? head.cursor : 0
    return head.chunks[index]
  }

  function handleWrite(rawPacket) {
    const parsed = parseFrame(rawPacket, sessionMaxAttBytes > MAX_ATT_BYTES ? sessionMaxAttBytes : MAX_NEGOTIATED_ATT_BYTES)
    if (!parsed) return { kind: 'invalid' }
    if (parsed.type === TYPE_PHONE_RESET) {
      closing = false
      inbound.reset()
      rxState = RX_IDLE
      lastRxMsgId = 0
      const nextAtt = parsed.requestedMaxAttBytes > MAX_ATT_BYTES
        ? clampMaxAttBytes(parsed.requestedMaxAttBytes)
        : MAX_ATT_BYTES
      const nextNegotiated = parsed.requestedMaxAttBytes > MAX_ATT_BYTES
      if (nextAtt !== sessionMaxAttBytes) {
        sessionMaxAttBytes = nextAtt
        repacketizeQueuedMessages(sessionMaxAttBytes)
      } else if (queue.length > 0) {
        queue[0].cursor = 0
      }
      mtuNegotiated = nextNegotiated
      return { kind: 'reset', maxAttBytes: sessionMaxAttBytes }
    }
    if (parsed.type === TYPE_PHONE_CURSOR) {
      if (queue.length > 0 && queue[0].msgId === parsed.msgId) {
        if (parsed.cursor === CURSOR_DONE) {
          queue.shift()
          return { kind: 'dequeued', msgId: parsed.msgId }
        }
        if (parsed.cursor < queue[0].chunks.length) {
          queue[0].cursor = parsed.cursor
          return { kind: 'cursor', msgId: parsed.msgId, cursor: parsed.cursor }
        }
      }
      return { kind: 'stale_cursor', msgId: parsed.msgId }
    }
    if (parsed.type === TYPE_PHONE_CHUNK) {
      const result = inbound.accept(rawPacket)
      if (result.status === 'partial') {
        rxState = RX_PARTIAL
        lastRxMsgId = result.msgId
        return { kind: 'partial', msgId: result.msgId }
      }
      if (result.status === 'complete') {
        rxState = RX_DELIVERED
        lastRxMsgId = result.msgId
        return { kind: 'message', msgId: result.msgId, text: result.text }
      }
      rxState = RX_CRC_ERROR
      lastRxMsgId = result.msgId
      return { kind: 'error', reason: result.status, msgId: result.msgId }
    }
    return { kind: 'ignored' }
  }

  function markClosing(flag) {
    closing = !!flag
    if (closing) {
      queue.length = 0
      inbound.reset()
    }
  }

  function setStandby(flag) {
    standby = !!flag
  }

  function resetSession() {
    closing = false
    rxState = RX_IDLE
    lastRxMsgId = 0
    if (sessionMaxAttBytes !== MAX_ATT_BYTES) {
      sessionMaxAttBytes = MAX_ATT_BYTES
      repacketizeQueuedMessages(MAX_ATT_BYTES)
    } else if (queue.length > 0) {
      queue[0].cursor = 0
    }
    mtuNegotiated = false
    inbound.reset()
  }

  function downgradeToLegacyAtt() {
    if (sessionMaxAttBytes !== MAX_ATT_BYTES) {
      sessionMaxAttBytes = MAX_ATT_BYTES
      repacketizeQueuedMessages(MAX_ATT_BYTES)
    }
    mtuNegotiated = false
    return readNextPacket()
  }

  // The application may start a new session after RESET without undoing its MTU negotiation.
  function discardOutbound() {
    queue.length = 0
  }

  function clearAll() {
    discardOutbound()
    standby = false
    resetSession()
  }

  return {
    enqueue,
    readNextPacket,
    handleWrite,
    markClosing,
    setStandby,
    resetSession,
    downgradeToLegacyAtt,
    discardOutbound,
    clearAll,
    isClosing: function () { return closing },
    isStandby: function () { return standby },
    maxAttBytes: function () { return sessionMaxAttBytes },
    isMtuNegotiated: function () { return mtuNegotiated },
    pendingCount: function () { return queue.length }
  }
}
