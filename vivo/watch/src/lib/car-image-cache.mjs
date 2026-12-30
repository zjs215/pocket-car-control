// Pure ES2015 out-of-band E2EE car-image pull, SHA-256 CTR + Encrypt-then-MAC verification,
// and 4-vehicle LRU persistent file sandbox cache (`internal://files/car_<hash>.png`) for BlueOS Standard.
// Zero @blueos.* imports and zero forbidden QuickJS globals so all logic runs identically in Node unit tests.

export const CAR_CACHE_STORAGE_KEY = 'pcc.car.cache.v1'
export const MAX_CACHED_CAR_IMAGES = 4
export const MAX_CAR_PNG_BYTES = 68 * 1024
export const LAN_HARD_TIMEOUT_MS = 3200
export const RELAY_HARD_TIMEOUT_MS = 8500
export const IDLE_FETCH_DEBOUNCE_MS = 900
export const POST_CONTROL_COOLDOWN_MS = 2500
export const CAR_FETCH_BLE_TIMEOUT_MS = 12000
const RETRY_BACKOFF_MS = [15000, 45000]

const B64URL_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'
const B64_DECODE_TABLE = (function () {
  const table = new Int8Array(128)
  for (let i = 0; i < 128; i++) table[i] = -1
  for (let i = 0; i < B64URL_ALPHABET.length; i++) {
    table[B64URL_ALPHABET.charCodeAt(i)] = i
  }
  table[43] = 62 // '+'
  table[47] = 63 // '/'
  return table
})()

const SHA256_K = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
]

const PNG_SIG = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]
const MAC_PREFIX = [0x50, 0x43, 0x43, 0x31, 0x2d, 0x4d, 0x41, 0x43] // "PCC1-MAC"
const HASH_TOKEN_RE = /^[A-Za-z0-9_-]{6,32}$/

export function sha256Bytes(input) {
  const msg = input instanceof Uint8Array ? input : new Uint8Array(input || 0)
  const len = msg.length
  const bitLenHi = Math.floor((len * 8) / 4294967296) >>> 0
  const bitLenLo = (len * 8) >>> 0
  const totalLen = (((len + 9 + 63) >> 6) << 6)
  const padded = new Uint8Array(totalLen)
  padded.set(msg, 0)
  padded[len] = 0x80
  padded[totalLen - 8] = (bitLenHi >>> 24) & 0xff
  padded[totalLen - 7] = (bitLenHi >>> 16) & 0xff
  padded[totalLen - 6] = (bitLenHi >>> 8) & 0xff
  padded[totalLen - 5] = bitLenHi & 0xff
  padded[totalLen - 4] = (bitLenLo >>> 24) & 0xff
  padded[totalLen - 3] = (bitLenLo >>> 16) & 0xff
  padded[totalLen - 2] = (bitLenLo >>> 8) & 0xff
  padded[totalLen - 1] = bitLenLo & 0xff

  let h0 = 0x6a09e667 | 0
  let h1 = 0xbb67ae85 | 0
  let h2 = 0x3c6ef372 | 0
  let h3 = 0xa54ff53a | 0
  let h4 = 0x510e527f | 0
  let h5 = 0x9b05688c | 0
  let h6 = 0x1f83d9ab | 0
  let h7 = 0x5be0cd19 | 0
  const w = new Int32Array(64)

  for (let offset = 0; offset < totalLen; offset += 64) {
    for (let i = 0; i < 16; i++) {
      const j = offset + (i << 2)
      w[i] = ((padded[j] << 24) | (padded[j + 1] << 16) | (padded[j + 2] << 8) | padded[j + 3]) | 0
    }
    for (let i = 16; i < 64; i++) {
      const v15 = w[i - 15]
      const s0 = ((v15 >>> 7) | (v15 << 25)) ^ ((v15 >>> 18) | (v15 << 14)) ^ (v15 >>> 3)
      const v2 = w[i - 2]
      const s1 = ((v2 >>> 17) | (v2 << 15)) ^ ((v2 >>> 19) | (v2 << 13)) ^ (v2 >>> 10)
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) | 0
    }

    let a = h0
    let b = h1
    let c = h2
    let d = h3
    let e = h4
    let f = h5
    let g = h6
    let h = h7

    for (let i = 0; i < 64; i++) {
      const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7))
      const ch = (e & f) ^ ((~e) & g)
      const temp1 = (h + S1 + ch + SHA256_K[i] + w[i]) | 0
      const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10))
      const maj = (a & b) ^ (a & c) ^ (b & c)
      const temp2 = (S0 + maj) | 0

      h = g
      g = f
      f = e
      e = (d + temp1) | 0
      d = c
      c = b
      b = a
      a = (temp1 + temp2) | 0
    }

    h0 = (h0 + a) | 0
    h1 = (h1 + b) | 0
    h2 = (h2 + c) | 0
    h3 = (h3 + d) | 0
    h4 = (h4 + e) | 0
    h5 = (h5 + f) | 0
    h6 = (h6 + g) | 0
    h7 = (h7 + h) | 0
  }

  const out = new Uint8Array(32)
  const words = [h0, h1, h2, h3, h4, h5, h6, h7]
  for (let i = 0; i < 8; i++) {
    const v = words[i]
    const o = i << 2
    out[o] = (v >>> 24) & 0xff
    out[o + 1] = (v >>> 16) & 0xff
    out[o + 2] = (v >>> 8) & 0xff
    out[o + 3] = v & 0xff
  }
  return out
}

export function bytesToBase64Url(bytes) {
  if (!bytes || !bytes.length) return ''
  const parts = []
  let i = 0
  for (; i + 2 < bytes.length; i += 3) {
    const triple = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2]
    parts.push(
      B64URL_ALPHABET[(triple >> 18) & 0x3f] +
      B64URL_ALPHABET[(triple >> 12) & 0x3f] +
      B64URL_ALPHABET[(triple >> 6) & 0x3f] +
      B64URL_ALPHABET[triple & 0x3f]
    )
  }
  const rem = bytes.length - i
  if (rem === 1) {
    const v = bytes[i]
    parts.push(B64URL_ALPHABET[(v >> 2) & 0x3f] + B64URL_ALPHABET[(v << 4) & 0x3f])
  } else if (rem === 2) {
    const v = (bytes[i] << 8) | bytes[i + 1]
    parts.push(
      B64URL_ALPHABET[(v >> 10) & 0x3f] +
      B64URL_ALPHABET[(v >> 4) & 0x3f] +
      B64URL_ALPHABET[(v << 2) & 0x3f]
    )
  }
  return parts.join('')
}

export function base64UrlToBytes(raw) {
  if (typeof raw !== 'string') return null
  const trimmed = raw.trim()
  if (!trimmed) return null
  let end = trimmed.length
  while (end > 0 && trimmed.charCodeAt(end - 1) === 61) end--
  if (end <= 0 || end % 4 === 1) return null
  const out = new Uint8Array(Math.floor((end * 3) / 4))
  let pos = 0
  let quad = 0
  let count = 0
  for (let i = 0; i < end; i++) {
    const code = trimmed.charCodeAt(i)
    const val = code >= 0 && code < 128 ? B64_DECODE_TABLE[code] : -1
    if (val < 0) return null
    quad = (quad << 6) | val
    count++
    if (count === 4) {
      out[pos++] = (quad >> 16) & 0xff
      out[pos++] = (quad >> 8) & 0xff
      out[pos++] = quad & 0xff
      quad = 0
      count = 0
    }
  }
  if (count === 2) {
    out[pos++] = (quad >> 4) & 0xff
  } else if (count === 3) {
    out[pos++] = (quad >> 10) & 0xff
    out[pos++] = (quad >> 2) & 0xff
  }
  return out
}

export function computeCarImageHash(pngBytes) {
  if (!pngBytes || !pngBytes.length) return ''
  return bytesToBase64Url(sha256Bytes(pngBytes)).slice(0, 12)
}

export function isValidPngBytes(bytes) {
  if (!bytes || bytes.length <= PNG_SIG.length || bytes.length > MAX_CAR_PNG_BYTES) return false
  for (let i = 0; i < PNG_SIG.length; i++) {
    if (bytes[i] !== PNG_SIG[i]) return false
  }
  return true
}

export function decryptCarImageEnvelope(payloadText, keyB64Url, expectedHash) {
  const envelope = base64UrlToBytes(payloadText)
  const key = base64UrlToBytes(keyB64Url)
  if (!envelope || !key || key.length !== 16) {
    return { ok: false, error: 'bad_key_or_b64' }
  }
  if (envelope.length <= 32 + PNG_SIG.length || envelope.length > 32 + MAX_CAR_PNG_BYTES) {
    return { ok: false, error: 'envelope_bounds' }
  }
  if (envelope[0] !== 0x50 || envelope[1] !== 0x43 || envelope[2] !== 0x43 || envelope[3] !== 0x31) {
    return { ok: false, error: 'bad_magic' }
  }
  const cipherLen = envelope.length - 32
  const nonce = envelope.subarray(4, 16)
  const cipher = envelope.subarray(16, 16 + cipherLen)
  const receivedMac = envelope.subarray(16 + cipherLen, envelope.length)

  const macBuf = new Uint8Array(8 + 16 + 12 + cipherLen)
  for (let i = 0; i < 8; i++) macBuf[i] = MAC_PREFIX[i]
  macBuf.set(key, 8)
  macBuf.set(nonce, 24)
  macBuf.set(cipher, 36)
  const fullMac = sha256Bytes(macBuf)
  let diff = 0
  for (let i = 0; i < 16; i++) {
    diff |= (receivedMac[i] ^ fullMac[i])
  }
  if (diff !== 0) {
    return { ok: false, error: 'mac_mismatch' }
  }

  const blockInput = new Uint8Array(32)
  blockInput.set(key, 0)
  blockInput.set(nonce, 16)
  const plain = new Uint8Array(cipherLen)
  let offset = 0
  let counter = 0
  while (offset < cipherLen) {
    blockInput[28] = (counter >>> 24) & 0xff
    blockInput[29] = (counter >>> 16) & 0xff
    blockInput[30] = (counter >>> 8) & 0xff
    blockInput[31] = counter & 0xff
    const stream = sha256Bytes(blockInput)
    const take = cipherLen - offset < 32 ? (cipherLen - offset) : 32
    for (let i = 0; i < take; i++) {
      plain[offset + i] = cipher[offset + i] ^ stream[i]
    }
    offset += take
    counter += 1
  }

  if (!isValidPngBytes(plain)) {
    return { ok: false, error: 'not_png' }
  }
  const actualHash = computeCarImageHash(plain)
  if (expectedHash && actualHash !== expectedHash) {
    return { ok: false, error: 'hash_mismatch' }
  }
  return { ok: true, pngBytes: plain, hash: actualHash }
}

function sanitizeVehicleKey(vehicleId, brand) {
  const raw = (typeof vehicleId === 'string' && vehicleId.trim())
    ? ('v_' + vehicleId.trim())
    : ('b_' + (typeof brand === 'string' && brand.trim() ? brand.trim() : 'DEFAULT'))
  return raw.replace(/[^A-Za-z0-9_-]/g, '_').slice(0, 56)
}

export function parseCarCacheIndex(raw) {
  const clean = { files: [], vehicleHashes: {} }
  if (!raw) return clean
  try {
    const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
    if (!parsed || typeof parsed !== 'object') return clean
    if (Array.isArray(parsed.files)) {
      const seen = {}
      for (let i = 0; i < parsed.files.length; i++) {
        const item = parsed.files[i]
        if (!item || typeof item !== 'object') continue
        const hash = typeof item.hash === 'string' ? item.hash.trim() : ''
        const uri = typeof item.uri === 'string' ? item.uri.trim() : ''
        if (!HASH_TOKEN_RE.test(hash) || uri.indexOf('internal://files/car_') !== 0 || seen[hash]) continue
        seen[hash] = true
        clean.files.push({
          hash: hash,
          uri: uri,
          at: typeof item.at === 'number' && isFinite(item.at) ? item.at : 0
        })
      }
    }
    if (parsed.vehicleHashes && typeof parsed.vehicleHashes === 'object') {
      const keys = Object.keys(parsed.vehicleHashes)
      for (let i = 0; i < keys.length && i < 16; i++) {
        const k = keys[i]
        const h = parsed.vehicleHashes[k]
        if (typeof h === 'string' && HASH_TOKEN_RE.test(h)) {
          clean.vehicleHashes[k] = h
        }
      }
    }
  } catch (_e) {}
  return clean
}

export function createCarImageCache(options) {
  const cfg = options || {}
  if (cfg.lite) return null
  const storage = cfg.storage || null
  const fileStore = cfg.fileStore || null
  const httpFetch = cfg.httpFetch || null
  if (!fileStore || typeof fileStore.writeBytes !== 'function') return null

  const sendBleJson = typeof cfg.sendBleJson === 'function' ? cfg.sendBleJson : function () {}
  const isReadyToFetch = typeof cfg.isReadyToFetch === 'function' ? cfg.isReadyToFetch : function () { return false }
  const onResolvedUri = typeof cfg.onResolvedUri === 'function' ? cfg.onResolvedUri : function () {}
  const onDiagnostic = typeof cfg.onDiagnostic === 'function' ? cfg.onDiagnostic : function () {}
  const schedule = typeof cfg.schedule === 'function'
    ? cfg.schedule
    : function (fn, ms) { return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null }
  const cancelSchedule = typeof cfg.cancelSchedule === 'function'
    ? cfg.cancelSchedule
    : function (handle) {
      if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
    }
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }

  let indexLoaded = false
  let index = { files: [], vehicleHashes: {} }
  const verifiedOnDisk = {}
  let orphanSwept = false
  let lastSavedIndexJson = ''

  let currentVehicleKey = ''
  let desiredHash = ''
  let disabledByPhone = false
  let phoneSupportsCarFetch = false
  let activeUri = ''
  let activeHash = ''

  let reqSeq = 1
  let debounceTimer = null
  let bleWaitTimer = null
  let httpWaitTimer = null
  let pendingBleReqId = ''
  let pendingBleHash = ''
  let downloadingHash = ''
  let downloadGeneration = 0
  const failureCounts = {}
  const nextAllowedAt = {}

  function saveIndex() {
    if (!storage || typeof storage.set !== 'function') return
    try {
      const json = JSON.stringify(index)
      if (json === lastSavedIndexJson) return
      lastSavedIndexJson = json
      storage.set(CAR_CACHE_STORAGE_KEY, json)
    } catch (_e) {}
  }

  function findEntryByHash(hash) {
    if (!hash) return null
    for (let i = 0; i < index.files.length; i++) {
      if (index.files[i].hash === hash) return index.files[i]
    }
    return null
  }

  function touchEntry(hash, uri) {
    const next = []
    for (let i = 0; i < index.files.length; i++) {
      if (index.files[i].hash !== hash) next.push(index.files[i])
    }
    next.push({ hash: hash, uri: uri, at: clock() })
    const evictedUris = []
    while (next.length > MAX_CACHED_CAR_IMAGES) {
      const removed = next.shift()
      if (removed && removed.uri && removed.uri !== uri) {
        evictedUris.push(removed.uri)
      }
      const vKeys = Object.keys(index.vehicleHashes)
      for (let k = 0; k < vKeys.length; k++) {
        if (index.vehicleHashes[vKeys[k]] === removed.hash) {
          delete index.vehicleHashes[vKeys[k]]
        }
      }
      delete verifiedOnDisk[removed.hash]
    }
    index.files = next
    if (currentVehicleKey) {
      index.vehicleHashes[currentVehicleKey] = hash
    }
    saveIndex()
    for (let i = 0; i < evictedUris.length; i++) {
      if (typeof fileStore.remove === 'function') {
        try { fileStore.remove(evictedUris[i], function () {}) } catch (_e) {}
      }
    }
  }

  function sweepOrphansOnce(keepUri) {
    if (orphanSwept || typeof fileStore.list !== 'function' || typeof fileStore.remove !== 'function') return
    orphanSwept = true
    const keepMap = {}
    if (keepUri) keepMap[keepUri] = true
    for (let i = 0; i < index.files.length; i++) {
      keepMap[index.files[i].uri] = true
    }
    try {
      fileStore.list('internal://files/', function (uris) {
        if (!Array.isArray(uris)) return
        for (let i = 0; i < uris.length; i++) {
          const u = uris[i]
          if (typeof u === 'string' && /^internal:\/\/files\/car_[A-Za-z0-9_-]+\.png$/.test(u) && !keepMap[u]) {
            try { fileStore.remove(u, function () {}) } catch (_e) {}
          }
        }
      })
    } catch (_e) {}
  }

  function cancelPendingTimersAndInFlight(keepHttpDownload) {
    cancelSchedule(debounceTimer)
    debounceTimer = null
    cancelSchedule(bleWaitTimer)
    bleWaitTimer = null
    pendingBleReqId = ''
    pendingBleHash = ''
    if (!keepHttpDownload) {
      cancelSchedule(httpWaitTimer)
      httpWaitTimer = null
      downloadingHash = ''
      downloadGeneration += 1
    }
  }

  function applyActiveUri(nextUri, nextHash) {
    if (activeUri === nextUri && activeHash === nextHash) return
    activeUri = nextUri
    activeHash = nextHash
    onResolvedUri(activeUri, activeHash)
  }

  function verifyAndActivateCachedEntry(entry, onMiss) {
    if (!entry || !entry.uri || !entry.hash) {
      if (onMiss) onMiss()
      return
    }
    if (verifiedOnDisk[entry.hash]) {
      if (currentVehicleKey && index.vehicleHashes[currentVehicleKey] !== entry.hash) {
        index.vehicleHashes[currentVehicleKey] = entry.hash
        saveIndex()
      }
      applyActiveUri(entry.uri, entry.hash)
      return
    }
    if (typeof fileStore.exists !== 'function') {
      verifiedOnDisk[entry.hash] = true
      applyActiveUri(entry.uri, entry.hash)
      return
    }
    const checkHash = entry.hash
    const checkUri = entry.uri
    fileStore.exists(checkUri, function (exists) {
      if (exists) {
        verifiedOnDisk[checkHash] = true
        if (!disabledByPhone && (desiredHash === checkHash || (!desiredHash && index.vehicleHashes[currentVehicleKey] === checkHash))) {
          if (currentVehicleKey && index.vehicleHashes[currentVehicleKey] !== checkHash) {
            index.vehicleHashes[currentVehicleKey] = checkHash
            saveIndex()
          }
          applyActiveUri(checkUri, checkHash)
        }
        return
      }
      // Missing from disk: purge stale index entry and fetch fresh copy.
      const filtered = []
      for (let i = 0; i < index.files.length; i++) {
        if (index.files[i].hash !== checkHash) filtered.push(index.files[i])
      }
      index.files = filtered
      delete verifiedOnDisk[checkHash]
      saveIndex()
      if (activeHash === checkHash) {
        applyActiveUri('', '')
      }
      if (onMiss) onMiss()
    })
  }

  function scheduleIdleFetch(delayMs) {
    if (disabledByPhone || !desiredHash || !phoneSupportsCarFetch || !httpFetch) return
    if (activeHash === desiredHash && activeUri) return
    if (pendingBleHash === desiredHash || downloadingHash === desiredHash) return
    const fails = failureCounts[desiredHash] || 0
    if (fails > RETRY_BACKOFF_MS.length) return
    const now = clock()
    const earliest = nextAllowedAt[desiredHash] || 0
    const wait = Math.max(typeof delayMs === 'number' ? delayMs : IDLE_FETCH_DEBOUNCE_MS, earliest > now ? (earliest - now) : 0)
    cancelSchedule(debounceTimer)
    debounceTimer = schedule(function () {
      debounceTimer = null
      tryDispatchCarFetchRequest()
    }, wait)
  }

  function recordFetchFailure(hash, reason) {
    if (!hash) return
    const count = (failureCounts[hash] || 0) + 1
    failureCounts[hash] = count
    if (count <= RETRY_BACKOFF_MS.length) {
      const backoff = RETRY_BACKOFF_MS[count - 1]
      nextAllowedAt[hash] = clock() + backoff
      onDiagnostic('车图待空闲重试 (' + reason + ')')
      scheduleIdleFetch(backoff)
    } else {
      onDiagnostic('车图同步跳过 (' + reason + ')')
    }
  }

  function tryDispatchCarFetchRequest() {
    if (disabledByPhone || !desiredHash || !phoneSupportsCarFetch || !httpFetch) return
    if (activeHash === desiredHash && activeUri) return
    if (pendingBleReqId || downloadingHash) return
    if (!isReadyToFetch()) {
      // Control or BLE handshake busy -> yield completely and re-check later.
      scheduleIdleFetch(POST_CONTROL_COOLDOWN_MS)
      return
    }
    const reqId = 'cf_' + String(reqSeq) + '_' + String(clock() % 100000)
    reqSeq = reqSeq >= 9999 ? 1 : (reqSeq + 1)
    pendingBleReqId = reqId
    pendingBleHash = desiredHash
    bleWaitTimer = schedule(function () {
      if (pendingBleReqId !== reqId) return
      const timedOutHash = pendingBleHash
      pendingBleReqId = ''
      pendingBleHash = ''
      bleWaitTimer = null
      recordFetchFailure(timedOutHash, 'ble_timeout')
    }, CAR_FETCH_BLE_TIMEOUT_MS)
    sendBleJson({
      v: 1,
      id: reqId,
      type: 'car_fetch',
      hash: desiredHash
    })
  }

  function writeVerifiedPngToDisk(hash, pngBytes) {
    const uri = 'internal://files/car_' + hash + '.png'
    const attemptWrite = function (allowEvictRetry) {
      fileStore.writeBytes(uri, pngBytes, function (ok) {
        if (ok) {
          verifiedOnDisk[hash] = true
          delete failureCounts[hash]
          delete nextAllowedAt[hash]
          touchEntry(hash, uri)
          sweepOrphansOnce(uri)
          onDiagnostic('车图已加密落盘 (' + Math.max(1, Math.round(pngBytes.length / 1024)) + ' KB)')
          if (!disabledByPhone && desiredHash === hash) {
            applyActiveUri(uri, hash)
          }
          return
        }
        if (allowEvictRetry && index.files.length > 0 && typeof fileStore.remove === 'function') {
          const oldest = index.files.shift()
          saveIndex()
          if (oldest && oldest.uri && oldest.uri !== uri) {
            fileStore.remove(oldest.uri, function () {
              attemptWrite(false)
            })
            return
          }
        }
        recordFetchFailure(hash, 'disk_write_failed')
      })
    }
    attemptWrite(true)
  }

  function downloadFromEndpoints(hash, urls, keyB64, idx, gen) {
    if (gen !== downloadGeneration || disabledByPhone || desiredHash !== hash) {
      if (downloadingHash === hash) downloadingHash = ''
      return
    }
    if (idx >= urls.length) {
      if (downloadingHash === hash) downloadingHash = ''
      recordFetchFailure(hash, 'network_unreachable')
      return
    }
    const url = urls[idx]
    const isLan = url.indexOf('http://') === 0
    const timeoutMs = isLan ? LAN_HARD_TIMEOUT_MS : RELAY_HARD_TIMEOUT_MS
    let settled = false
    cancelSchedule(httpWaitTimer)
    httpWaitTimer = schedule(function () {
      if (settled || gen !== downloadGeneration) return
      settled = true
      httpWaitTimer = null
      downloadFromEndpoints(hash, urls, keyB64, idx + 1, gen)
    }, timeoutMs)

    try {
      httpFetch.getText(url, timeoutMs, function (ok, statusCode, bodyText) {
        if (settled || gen !== downloadGeneration) return
        settled = true
        cancelSchedule(httpWaitTimer)
        httpWaitTimer = null
        if (!ok || statusCode !== 200 || typeof bodyText !== 'string' || !bodyText) {
          downloadFromEndpoints(hash, urls, keyB64, idx + 1, gen)
          return
        }
        const decrypted = decryptCarImageEnvelope(bodyText, keyB64, hash)
        if (!decrypted.ok) {
          downloadFromEndpoints(hash, urls, keyB64, idx + 1, gen)
          return
        }
        downloadingHash = ''
        writeVerifiedPngToDisk(hash, decrypted.pngBytes)
      })
    } catch (_e) {
      if (settled || gen !== downloadGeneration) return
      settled = true
      cancelSchedule(httpWaitTimer)
      httpWaitTimer = null
      downloadFromEndpoints(hash, urls, keyB64, idx + 1, gen)
    }
  }

  function handleCarFetchReply(msg) {
    if (!msg || msg.type !== 'car_fetch_reply') return false
    if (!pendingBleReqId || msg.id !== pendingBleReqId) return true
    const hash = pendingBleHash
    cancelSchedule(bleWaitTimer)
    bleWaitTimer = null
    pendingBleReqId = ''
    pendingBleHash = ''

    if (disabledByPhone || !hash || desiredHash !== hash) return true
    if (typeof msg.error === 'string' && msg.error) {
      if (msg.error === 'disabled') {
        disabledByPhone = true
        applyActiveUri('', '')
      } else {
        recordFetchFailure(hash, msg.error)
      }
      return true
    }
    const rawUrls = Array.isArray(msg.urls) ? msg.urls : []
    const cleanUrls = []
    for (let i = 0; i < rawUrls.length && cleanUrls.length < 3; i++) {
      const u = typeof rawUrls[i] === 'string' ? rawUrls[i].trim() : ''
      if (u && (u.indexOf('http://') === 0 || u.indexOf('https://') === 0)) {
        cleanUrls.push(u)
      }
    }
    const keyB64 = typeof msg.key === 'string' ? msg.key.trim() : ''
    if (!cleanUrls.length || !keyB64 || !httpFetch) {
      recordFetchFailure(hash, 'empty_ticket')
      return true
    }
    downloadingHash = hash
    downloadGeneration += 1
    const gen = downloadGeneration
    downloadFromEndpoints(hash, cleanUrls, keyB64, 0, gen)
    return true
  }

  function loadIndexIfNeeded() {
    if (indexLoaded) return
    indexLoaded = true
    if (!storage || typeof storage.get !== 'function') return
    try {
      storage.get(CAR_CACHE_STORAGE_KEY, function (raw) {
        if (!raw) return
        index = parseCarCacheIndex(raw)
        lastSavedIndexJson = JSON.stringify(index)
        reconcileCurrentHint()
      })
    } catch (_e) {}
  }

  function reconcileCurrentHint() {
    if (disabledByPhone) {
      cancelPendingTimersAndInFlight(false)
      applyActiveUri('', '')
      return
    }
    if (desiredHash) {
      const hit = findEntryByHash(desiredHash)
      if (hit) {
        verifyAndActivateCachedEntry(hit, function () {
          scheduleIdleFetch(IDLE_FETCH_DEBOUNCE_MS)
        })
        return
      }
      // Desired hash changed to an uncached image -> clear stale car image immediately so wrong car never shows.
      if (activeHash && activeHash !== desiredHash) {
        applyActiveUri('', '')
      }
      scheduleIdleFetch(IDLE_FETCH_DEBOUNCE_MS)
      return
    }
    // Cold boot / vehicle switch before status arrives: check vehicleKey -> cached hash for instant offline render!
    if (currentVehicleKey && index.vehicleHashes[currentVehicleKey]) {
      const mappedHash = index.vehicleHashes[currentVehicleKey]
      const hit = findEntryByHash(mappedHash)
      if (hit) {
        verifyAndActivateCachedEntry(hit, null)
        return
      }
    }
    if (activeUri) {
      applyActiveUri('', '')
    }
  }

  function onStateHint(hint) {
    loadIndexIfNeeded()
    if (!hint || typeof hint !== 'object') return
    const nextVehKey = sanitizeVehicleKey(hint.vehicleId, hint.brand)
    const vehicleSwitched = !!currentVehicleKey && nextVehKey !== currentVehicleKey
    currentVehicleKey = nextVehKey
    if (typeof hint.hasCarFetchFeature === 'boolean') {
      phoneSupportsCarFetch = hint.hasCarFetchFeature
    }
    if (hint.switching) {
      desiredHash = ''
      disabledByPhone = false
      cancelPendingTimersAndInFlight(false)
      reconcileCurrentHint()
      return
    }
    if (vehicleSwitched) {
      cancelPendingTimersAndInFlight(false)
    }
    const off = hint.noCarImage === true || hint.dialCarOff === true
    if (off) {
      disabledByPhone = true
      desiredHash = ''
      reconcileCurrentHint()
      return
    }
    disabledByPhone = false
    const incomingHash = typeof hint.carImageHash === 'string' && HASH_TOKEN_RE.test(hint.carImageHash.trim())
      ? hint.carImageHash.trim()
      : ''
    if (incomingHash) {
      desiredHash = incomingHash
    }
    reconcileCurrentHint()
  }

  function notifyControlActivity() {
    // Immediate preemption: drop any queued/waiting car_fetch BLE exchange so control owns 100% of 20B BLE.
    if (debounceTimer || pendingBleReqId) {
      cancelPendingTimersAndInFlight(true)
    }
    if (!disabledByPhone && desiredHash && activeHash !== desiredHash) {
      scheduleIdleFetch(POST_CONTROL_COOLDOWN_MS)
    }
  }

  function onShow() {
    loadIndexIfNeeded()
    const failedKeys = Object.keys(failureCounts)
    for (let i = 0; i < failedKeys.length; i++) {
      delete failureCounts[failedKeys[i]]
      delete nextAllowedAt[failedKeys[i]]
    }
    reconcileCurrentHint()
  }

  function onDisconnectOrHide() {
    cancelPendingTimersAndInFlight(false)
  }

  return {
    onShow: onShow,
    onStateHint: onStateHint,
    handleCarFetchReply: handleCarFetchReply,
    notifyControlActivity: notifyControlActivity,
    onDisconnectOrHide: onDisconnectOrHide,
    currentUri: function () { return activeUri },
    currentHash: function () { return activeHash },
    snapshotMeta: function () {
      return {
        carImageHash: desiredHash || activeHash || '',
        noCarImage: disabledByPhone
      }
    }
  }
}
