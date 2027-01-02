// Pure ES2015 1 KB framing codec & UTF-8 Uint8Array codec for HarmonyOS NEXT Stage Wearable (@kit.WearEngine).
// Byte-for-byte symmetric with android/app/.../HuaweiFrameCodec.java while avoiding TextEncoder/Buffer quirks.

export const WEAR_ENGINE_P2P_MAX_BYTES = 1024
export const STAGE_P2P_HARD_LIMIT_BYTES = 4096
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

export function encodeUtf8Bytes(text) {
  if (typeof text !== 'string' || text.length === 0) return new Uint8Array(0)
  const out = new Uint8Array(utf8ByteLength(text))
  let pos = 0
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i)
    if (code <= 0x7f) {
      out[pos++] = code
    } else if (code <= 0x7ff) {
      out[pos++] = 0xc0 | (code >> 6)
      out[pos++] = 0x80 | (code & 0x3f)
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < text.length) {
      const low = text.charCodeAt(i + 1)
      if (low >= 0xdc00 && low <= 0xdfff) {
        const cp = ((code - 0xd800) << 10) + (low - 0xdc00) + 0x10000
        out[pos++] = 0xf0 | (cp >> 18)
        out[pos++] = 0x80 | ((cp >> 12) & 0x3f)
        out[pos++] = 0x80 | ((cp >> 6) & 0x3f)
        out[pos++] = 0x80 | (cp & 0x3f)
        i += 1
      } else {
        out[pos++] = 0xef
        out[pos++] = 0xbf
        out[pos++] = 0xbd
      }
    } else if (code >= 0xdc00 && code <= 0xdfff) {
      out[pos++] = 0xef
      out[pos++] = 0xbf
      out[pos++] = 0xbd
    } else {
      out[pos++] = 0xe0 | (code >> 12)
      out[pos++] = 0x80 | ((code >> 6) & 0x3f)
      out[pos++] = 0x80 | (code & 0x3f)
    }
  }
  return pos === out.length ? out : out.subarray(0, pos)
}

export function decodeUtf8Bytes(bytes) {
  if (!bytes) return ''
  if (typeof bytes === 'string') return bytes
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
  const len = view.length
  if (len === 0) return ''
  let out = ''
  let i = 0
  while (i < len) {
    const b0 = view[i++]
    if (b0 < 0x80) {
      out += String.fromCharCode(b0)
    } else if ((b0 & 0xe0) === 0xc0 && i < len) {
      const b1 = view[i++] & 0x3f
      out += String.fromCharCode(((b0 & 0x1f) << 6) | b1)
    } else if ((b0 & 0xf0) === 0xe0 && i + 1 < len) {
      const b1 = view[i++] & 0x3f
      const b2 = view[i++] & 0x3f
      out += String.fromCharCode(((b0 & 0x0f) << 12) | (b1 << 6) | b2)
    } else if ((b0 & 0xf8) === 0xf0 && i + 2 < len) {
      const b1 = view[i++] & 0x3f
      const b2 = view[i++] & 0x3f
      const b3 = view[i++] & 0x3f
      const cp = (((b0 & 0x07) << 18) | (b1 << 12) | (b2 << 6) | b3) - 0x10000
      out += String.fromCharCode(0xd800 + (cp >> 10), 0xdc00 + (cp & 0x3ff))
    } else {
      out += '\ufffd'
    }
  }
  return out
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

  function accept(rawInput, explicitNowMs) {
    const rawPacket = rawInput instanceof Uint8Array ? decodeUtf8Bytes(rawInput) : rawInput
    if (typeof rawPacket !== 'string' || rawPacket.length === 0) return null
    const pktBytes = utf8ByteLength(rawPacket)
    if (pktBytes > STAGE_P2P_HARD_LIMIT_BYTES) return null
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
