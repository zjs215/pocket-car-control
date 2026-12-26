// Pure ES2015 1 KB framing codec for Huawei Wear Engine P2P MESSAGE_TYPE_DATA payloads.
// Byte-for-byte symmetric with android/app/.../HuaweiFrameCodec.java without relying on TextEncoder or Buffer.

export const WEAR_ENGINE_P2P_MAX_BYTES = 1024
export const MAX_DIRECT_UTF8_BYTES = 900
export const MAX_ENVELOPE_UTF8_BYTES = 980
export const TARGET_SLICE_UTF8_BYTES = 780
export const MAX_REASSEMBLED_UTF8_BYTES = 4096
export const MAX_CHUNKS_PER_MESSAGE = 12
export const MAX_INFLIGHT_ASSEMBLIES = 8
export const ASSEMBLY_TTL_MS = 3000

export const FIELD_MARKER = '_hwf'
export const PROTOCOL_MARKER = 1

let seqCounter = 1

function nextMessageId() {
  seqCounter = seqCounter >= 0xfffff ? 1 : seqCounter + 1
  return seqCounter.toString(36)
}

export function utf8ByteLength(text) {
  if (typeof text !== 'string' || text.length === 0) return 0
  let bytes = 0
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i)
    if (code <= 0x7f) {
      bytes += 1
    } else if (code <= 0x7ff) {
      bytes += 2
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < text.length) {
      const low = text.charCodeAt(i + 1)
      if (low >= 0xdc00 && low <= 0xdfff) {
        bytes += 4
        i += 1
      } else {
        bytes += 3
      }
    } else {
      bytes += 3
    }
  }
  return bytes
}

export function sliceByUtf8Budget(text, maxSliceUtf8Bytes) {
  const budget = typeof maxSliceUtf8Bytes === 'number' && maxSliceUtf8Bytes > 32
    ? Math.floor(maxSliceUtf8Bytes)
    : TARGET_SLICE_UTF8_BYTES
  const out = []
  const len = text.length
  let start = 0
  while (start < len) {
    let end = start
    let bytes = 0
    while (end < len) {
      const ch = text.charCodeAt(end)
      let charBytes = 1
      let step = 1
      if (ch <= 0x7f) {
        charBytes = (ch === 0x22 || ch === 0x5c || ch < 0x20) ? 6 : 1
      } else if (ch <= 0x7ff) {
        charBytes = 2
      } else if (ch >= 0xd800 && ch <= 0xdbff && end + 1 < len) {
        const low = text.charCodeAt(end + 1)
        if (low >= 0xdc00 && low <= 0xdfff) {
          charBytes = 4
          step = 2
        } else {
          charBytes = 3
        }
      } else {
        charBytes = 3
      }
      if (bytes + charBytes > budget && end > start) {
        break
      }
      bytes += charBytes
      end += step
    }
    out.push(text.slice(start, end))
    start = end
  }
  return out
}

function looksLikeChunkEnvelope(text) {
  return typeof text === 'string' && text.indexOf('"_hwf"') !== -1
}

export function encodeOutboundFrames(text, explicitMsgId) {
  if (typeof text !== 'string' || text.length === 0) return []
  const totalUtf8 = utf8ByteLength(text)
  if (totalUtf8 > MAX_REASSEMBLED_UTF8_BYTES) {
    throw new Error('Payload exceeds Huawei P2P frame cap: ' + String(totalUtf8))
  }
  if (totalUtf8 <= MAX_DIRECT_UTF8_BYTES && !looksLikeChunkEnvelope(text)) {
    return [text]
  }
  const msgId = typeof explicitMsgId === 'string' && explicitMsgId.trim()
    ? explicitMsgId.trim()
    : nextMessageId()
  const slices = sliceByUtf8Budget(text, TARGET_SLICE_UTF8_BYTES)
  if (slices.length > MAX_CHUNKS_PER_MESSAGE) {
    throw new Error('Too many Huawei P2P chunks: ' + String(slices.length))
  }
  const frames = []
  const total = slices.length
  for (let i = 0; i < total; i++) {
    const envelope = JSON.stringify({
      _hwf: PROTOCOL_MARKER,
      m: msgId,
      i: i,
      n: total,
      d: slices[i]
    })
    const envBytes = utf8ByteLength(envelope)
    if (envBytes > MAX_ENVELOPE_UTF8_BYTES) {
      throw new Error('Chunk envelope exceeded safety limit: ' + String(envBytes))
    }
    frames.push(envelope)
  }
  return frames
}

export function createFrameAssembler(options) {
  const cfg = options || {}
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const inflightOrder = []
  const inflightMap = {}

  function removeKey(key) {
    delete inflightMap[key]
    const idx = inflightOrder.indexOf(key)
    if (idx !== -1) inflightOrder.splice(idx, 1)
  }

  function evictExpired(nowMs) {
    for (let i = inflightOrder.length - 1; i >= 0; i--) {
      const key = inflightOrder[i]
      const entry = inflightMap[key]
      if (!entry || (nowMs >= entry.createdAtMs && (nowMs - entry.createdAtMs) > ASSEMBLY_TTL_MS)) {
        removeKey(key)
      }
    }
  }

  function accept(rawPacket, explicitNowMs) {
    if (typeof rawPacket !== 'string' || rawPacket.length === 0) return null
    const pktBytes = utf8ByteLength(rawPacket)
    if (pktBytes > WEAR_ENGINE_P2P_MAX_BYTES * 2) return null
    const nowMs = typeof explicitNowMs === 'number' ? explicitNowMs : clock()
    evictExpired(nowMs)

    if (!looksLikeChunkEnvelope(rawPacket)) {
      return pktBytes <= MAX_REASSEMBLED_UTF8_BYTES ? rawPacket : null
    }
    let obj
    try {
      obj = JSON.parse(rawPacket)
    } catch (_e) {
      return null
    }
    if (!obj || typeof obj !== 'object') return null
    if (obj._hwf !== PROTOCOL_MARKER) {
      return pktBytes <= MAX_REASSEMBLED_UTF8_BYTES ? rawPacket : null
    }
    const msgId = typeof obj.m === 'string' ? obj.m.trim() : ''
    const index = typeof obj.i === 'number' ? Math.floor(obj.i) : -1
    const total = typeof obj.n === 'number' ? Math.floor(obj.n) : -1
    if (!msgId || msgId.length > 32
        || total < 1 || total > MAX_CHUNKS_PER_MESSAGE
        || index < 0 || index >= total
        || typeof obj.d !== 'string') {
      return null
    }
    const slice = obj.d
    const sliceBytes = utf8ByteLength(slice)
    if (total === 1) {
      return sliceBytes <= MAX_REASSEMBLED_UTF8_BYTES ? slice : null
    }

    let partial = inflightMap[msgId]
    if (partial && partial.total !== total) {
      removeKey(msgId)
      partial = null
    }
    if (!partial) {
      while (inflightOrder.length >= MAX_INFLIGHT_ASSEMBLIES) {
        removeKey(inflightOrder[0])
      }
      const parts = []
      for (let k = 0; k < total; k++) parts.push(null)
      partial = {
        total: total,
        parts: parts,
        receivedCount: 0,
        accumulatedUtf8Bytes: 0,
        createdAtMs: nowMs
      }
      inflightMap[msgId] = partial
      inflightOrder.push(msgId)
    }
    if (partial.parts[index] === null) {
      if (partial.accumulatedUtf8Bytes + sliceBytes > MAX_REASSEMBLED_UTF8_BYTES) {
        removeKey(msgId)
        return null
      }
      partial.parts[index] = slice
      partial.accumulatedUtf8Bytes += sliceBytes
      partial.receivedCount += 1
    }
    if (partial.receivedCount < partial.total) {
      return null
    }
    removeKey(msgId)
    const full = partial.parts.join('')
    return utf8ByteLength(full) <= MAX_REASSEMBLED_UTF8_BYTES ? full : null
  }

  return {
    accept: accept,
    inflightCount: function () { return inflightOrder.length },
    clear: function () {
      inflightOrder.length = 0
      const keys = Object.keys(inflightMap)
      for (let i = 0; i < keys.length; i++) delete inflightMap[keys[i]]
    }
  }
}
