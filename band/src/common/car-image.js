const CACHE_KEY = 'car-image-cache'
export const MAX_CACHED_CAR_IMAGES = 4
const B64_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
const B64_LOOKUP = (() => {
  const table = new Int8Array(128)
  for (let i = 0; i < 128; i++) table[i] = -1
  for (let i = 0; i < B64_ALPHABET.length; i++) table[B64_ALPHABET.charCodeAt(i)] = i
  return table
})()
let orphanSweepDone = false

function lookupBase64Code(code) {
  return code >= 0 && code < 128 ? B64_LOOKUP[code] : -1
}

export function decodeBase64Chunks(chunks) {
  if (!Array.isArray(chunks) || !chunks.length) return new Uint8Array(0)
  let totalChars = 0
  let padChars = 0
  let lastNonEmpty = -1
  for (let c = 0; c < chunks.length; c++) {
    const part = chunks[c]
    if (typeof part !== 'string') return new Uint8Array(0)
    if (part.length > 0) {
      totalChars += part.length
      lastNonEmpty = c
    }
  }
  if (totalChars === 0 || lastNonEmpty < 0) return new Uint8Array(0)
  const tail = chunks[lastNonEmpty]
  for (let k = tail.length - 1; k >= 0 && tail.charCodeAt(k) === 61; k--) {
    padChars++
  }
  const cleanLength = totalChars - padChars
  if (cleanLength <= 0 || cleanLength % 4 === 1) return new Uint8Array(0)
  const out = new Uint8Array(Math.floor((cleanLength * 3) / 4))
  let pos = 0
  let quad = 0
  let quadCount = 0
  let seen = 0
  for (let c = 0; c < chunks.length && seen < cleanLength; c++) {
    const part = chunks[c]
    const limit = Math.min(part.length, cleanLength - seen)
    for (let i = 0; i < limit; i++) {
      const val = lookupBase64Code(part.charCodeAt(i))
      if (val < 0) return new Uint8Array(0)
      quad = (quad << 6) | val
      quadCount++
      if (quadCount === 4) {
        out[pos++] = (quad >> 16) & 0xff
        out[pos++] = (quad >> 8) & 0xff
        out[pos++] = quad & 0xff
        quad = 0
        quadCount = 0
      }
    }
    seen += limit
  }
  if (quadCount === 2) {
    out[pos++] = (quad >> 4) & 0xff
  } else if (quadCount === 3) {
    out[pos++] = (quad >> 10) & 0xff
    out[pos++] = (quad >> 2) & 0xff
  }
  return out
}

export function decodeBase64(input) {
  if (typeof input !== 'string' || !input.length) return new Uint8Array(0)
  return decodeBase64Chunks([input])
}

function encodeBase64DataUri(bytes) {
  if (!bytes || !bytes.length) return ''
  const parts = ['data:image/png;base64,']
  let i = 0
  for (; i + 2 < bytes.length; i += 3) {
    const triple = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2]
    parts.push(
      B64_ALPHABET[(triple >> 18) & 0x3f]
      + B64_ALPHABET[(triple >> 12) & 0x3f]
      + B64_ALPHABET[(triple >> 6) & 0x3f]
      + B64_ALPHABET[triple & 0x3f]
    )
  }
  const rem = bytes.length - i
  if (rem === 1) {
    const v = bytes[i]
    parts.push(B64_ALPHABET[(v >> 2) & 0x3f] + B64_ALPHABET[(v << 4) & 0x3f] + '==')
  } else if (rem === 2) {
    const v = (bytes[i] << 8) | bytes[i + 1]
    parts.push(B64_ALPHABET[(v >> 10) & 0x3f] + B64_ALPHABET[(v >> 4) & 0x3f] + B64_ALPHABET[(v << 2) & 0x3f] + '=')
  }
  return parts.join('')
}

function validPartial(partial) {
  return !!(partial
    && typeof partial.brand === 'string' && partial.brand
    && typeof partial.hash === 'string' && partial.hash
    && typeof partial.total === 'number' && partial.total > 1
    && Array.isArray(partial.chunks)
    && partial.chunks.length > 0 && partial.chunks.length < partial.total
    && partial.chunks.every(chunk => typeof chunk === 'string' && chunk.length > 0))
}

export function createCarImageCacheState() {
  return { entries: {}, order: [], partial: null }
}

export function parseCarImageCache(value) {
  const state = createCarImageCacheState()
  if (typeof value !== 'string' || !value) return state
  try {
    const parsed = JSON.parse(value)
    if (!parsed || typeof parsed !== 'object') return state
    const addEntry = (brand, entry) => {
      if (typeof brand !== 'string' || !brand || !entry || typeof entry !== 'object') return
      if (typeof entry.hash !== 'string' || !entry.hash || typeof entry.uri !== 'string' || !entry.uri) return
      state.entries[brand] = { hash: entry.hash, uri: entry.uri }
      const existing = state.order.indexOf(brand)
      if (existing >= 0) state.order.splice(existing, 1)
      state.order.push(brand)
    }
    const rawEntries = parsed.entries && typeof parsed.entries === 'object' ? parsed.entries : null
    if (rawEntries) {
      const rawOrder = Array.isArray(parsed.order) ? parsed.order : Object.keys(rawEntries)
      for (let i = 0; i < rawOrder.length; i++) {
        const brand = rawOrder[i]
        addEntry(brand, rawEntries[brand])
      }
      const extraBrands = Object.keys(rawEntries)
      for (let i = 0; i < extraBrands.length; i++) {
        const brand = extraBrands[i]
        if (!state.entries[brand]) addEntry(brand, rawEntries[brand])
      }
    }
    if (typeof parsed.hash === 'string' && parsed.hash && typeof parsed.uri === 'string' && parsed.uri) {
      const legacyBrand = typeof parsed.brand === 'string' && parsed.brand ? parsed.brand : 'GALAXY'
      if (!state.entries[legacyBrand]) {
        addEntry(legacyBrand, { hash: parsed.hash, uri: parsed.uri })
      }
    }
    if (validPartial(parsed.partial)) {
      state.partial = {
        brand: parsed.partial.brand,
        hash: parsed.partial.hash,
        total: parsed.partial.total,
        chunks: parsed.partial.chunks.slice()
      }
    }
  } catch (_) {
    // Ignore malformed cache.
  }
  return state
}

export function readCachedCarImage(onRead, onMissing) {
  let finished = false
  const miss = () => {
    if (finished) return
    finished = true
    if (typeof onMissing === 'function') onMissing()
  }
  try {
    const storage = require('@system.storage')
    storage.get({
      key: CACHE_KEY,
      success: value => {
        if (!value) {
          miss()
          return
        }
        const state = parseCarImageCache(value)
        if (state.order.length > 0 || state.partial) {
          finished = true
          onRead(state)
          return
        }
        miss()
      },
      fail: miss
    })
  } catch (_) {
    // Storage unavailable; keep empty image state until phone syncs.
    miss()
  }
}

function activeUriMap(entries) {
  const map = {}
  const brands = Object.keys(entries || {})
  for (let i = 0; i < brands.length; i++) {
    const entry = entries[brands[i]]
    if (entry && typeof entry.uri === 'string' && entry.uri.indexOf('internal://') === 0) {
      map[entry.uri] = true
    }
  }
  return map
}

function deleteUnreferencedUris(candidates, entries, fileApi) {
  if (!fileApi || typeof fileApi.delete !== 'function') return
  const active = activeUriMap(entries)
  const deleted = {}
  for (let i = 0; i < candidates.length; i++) {
    const uri = candidates[i]
    if (typeof uri === 'string' && uri.indexOf('internal://') === 0 && !active[uri] && !deleted[uri]) {
      deleted[uri] = true
      try {
        fileApi.delete({ uri })
      } catch (_) {
        // Ignore cleanup failures.
      }
    }
  }
}

function sweepOrphanCarFiles(entries, targetUri, fileApi, onComplete) {
  const done = reclaimed => {
    if (typeof onComplete === 'function') onComplete(reclaimed)
  }
  if (!fileApi || typeof fileApi.list !== 'function' || typeof fileApi.delete !== 'function') {
    done(false)
    return
  }
  const active = activeUriMap(entries)
  if (targetUri) active[targetUri] = true
  try {
    fileApi.list({
      uri: 'internal://files/',
      success: data => {
        const list = data && Array.isArray(data.fileList) ? data.fileList : []
        let removed = false
        for (let i = 0; i < list.length; i++) {
          const item = list[i]
          const rawUri = item && typeof item.uri === 'string' ? item.uri : ''
          if (!rawUri) continue
          const uri = rawUri.indexOf('internal://') === 0 ? rawUri : 'internal://files/' + rawUri.replace(/^\/+/, '')
          if (/^internal:\/\/files\/car_[^/]+\.png$/.test(uri) && !active[uri]) {
            removed = true
            try {
              fileApi.delete({ uri })
            } catch (_) {
              // Ignore cleanup failures.
            }
          }
        }
        done(removed)
      },
      fail: () => done(false)
    })
  } catch (_) {
    done(false)
  }
}

export function persistCarImageCache(cacheState) {
  if (!cacheState) return
  try {
    const storage = require('@system.storage')
    const persistedEntries = {}
    const persistedOrder = []
    const order = Array.isArray(cacheState.order) ? cacheState.order : Object.keys(cacheState.entries || {})
    for (let i = 0; i < order.length; i++) {
      const brand = order[i]
      const entry = cacheState.entries && cacheState.entries[brand]
      if (entry && typeof entry.hash === 'string' && entry.hash
          && typeof entry.uri === 'string' && entry.uri.indexOf('internal://') === 0
          && !persistedEntries[brand]) {
        persistedEntries[brand] = { hash: entry.hash, uri: entry.uri }
        persistedOrder.push(brand)
      }
    }
    const partial = validPartial(cacheState.partial) ? {
      brand: cacheState.partial.brand,
      hash: cacheState.partial.hash,
      total: cacheState.partial.total,
      chunks: cacheState.partial.chunks.slice()
    } : null
    if (!persistedOrder.length && !partial) {
      if (storage && typeof storage.delete === 'function') storage.delete({ key: CACHE_KEY })
      else if (storage && typeof storage.set === 'function') storage.set({ key: CACHE_KEY, value: '' })
      return
    }
    const payload = { entries: persistedEntries, order: persistedOrder }
    if (persistedOrder.length) {
      const latestBrand = persistedOrder[persistedOrder.length - 1]
      const latest = persistedEntries[latestBrand]
      payload.brand = latestBrand
      payload.hash = latest.hash
      payload.uri = latest.uri
    }
    if (partial) payload.partial = partial
    storage.set({ key: CACHE_KEY, value: JSON.stringify(payload) })
  } catch (_) {
    // Cache persistence is optional.
  }
}

export function saveCarImageCheckpoint(cacheState, brand, sync) {
  if (!cacheState) return
  const activeBrand = brand || 'GALAXY'
  if (sync && typeof sync.hash === 'string' && sync.hash && typeof sync.total === 'number' && sync.total > 1
      && Array.isArray(sync.chunks) && sync.chunks.length > 0 && sync.chunks.length < sync.total) {
    cacheState.partial = {
      brand: activeBrand,
      hash: sync.hash,
      total: sync.total,
      chunks: sync.chunks.slice()
    }
  } else if (cacheState.partial && (!sync || cacheState.partial.brand === activeBrand)) {
    cacheState.partial = null
  } else {
    return
  }
  persistCarImageCache(cacheState)
}

export function saveCarImage(hash, base64Text, cacheState, previousUri, onSaved, brand = 'GALAXY') {
  if (typeof base64Text !== 'string' || !base64Text.length) return
  saveCarImageChunks(hash, [base64Text], cacheState, previousUri, onSaved, brand)
}

export function saveCarImageChunks(hash, chunks, cacheState, previousUri, onSaved, brand = 'GALAXY') {
  const bytes = decodeBase64Chunks(chunks)
  if (Array.isArray(chunks)) chunks.length = 0
  if (!bytes.length) return
  const state = cacheState || createCarImageCacheState()
  const activeBrand = brand || 'GALAXY'
  const targetUri = 'internal://files/car_' + hash + '.png'
  let fallbackDataUri = ''
  const resolveFallbackDataUri = () => {
    if (!fallbackDataUri) fallbackDataUri = encodeBase64DataUri(bytes)
    return fallbackDataUri
  }

  const finalize = (uri, fileApi) => {
    const staleCandidates = []
    if (previousUri) staleCandidates.push(previousUri)
    const oldEntry = state.entries[activeBrand]
    if (oldEntry && oldEntry.uri) staleCandidates.push(oldEntry.uri)
    if (uri.indexOf('internal://') === 0) {
      state.entries[activeBrand] = { hash, uri }
      const existing = state.order.indexOf(activeBrand)
      if (existing >= 0) state.order.splice(existing, 1)
      state.order.push(activeBrand)
      while (state.order.length > MAX_CACHED_CAR_IMAGES) {
        const evictedBrand = state.order.shift()
        const evicted = state.entries[evictedBrand]
        delete state.entries[evictedBrand]
        if (evicted && evicted.uri) staleCandidates.push(evicted.uri)
      }
    }
    if (state.partial && (state.partial.brand === activeBrand || state.partial.hash === hash)) {
      state.partial = null
    }
    if (fileApi) {
      deleteUnreferencedUris(staleCandidates, state.entries, fileApi)
      if (!orphanSweepDone) {
        orphanSweepDone = true
        sweepOrphanCarFiles(state.entries, uri, fileApi)
      }
    }
    if (uri.indexOf('internal://') === 0) {
      persistCarImageCache(state)
    }
    onSaved(uri, hash)
  }

  try {
    const file = require('@system.file')
    if (file && typeof file.writeArrayBuffer === 'function') {
      const writeOnce = allowRecovery => {
        file.writeArrayBuffer({
          uri: targetUri,
          buffer: bytes,
          success: () => finalize(targetUri, file),
          fail: () => {
            if (!allowRecovery) {
              finalize(resolveFallbackDataUri(), null)
              return
            }
            const evictedUris = []
            if (state.order.length > 0) {
              const oldestBrand = state.order[0] !== activeBrand ? state.order[0]
                : (state.order.length > 1 ? state.order[1] : state.order[0])
              const idx = state.order.indexOf(oldestBrand)
              if (idx >= 0) state.order.splice(idx, 1)
              const evicted = state.entries[oldestBrand]
              delete state.entries[oldestBrand]
              if (evicted && evicted.uri && evicted.uri !== targetUri) evictedUris.push(evicted.uri)
            }
            if (previousUri && previousUri !== targetUri) evictedUris.push(previousUri)
            deleteUnreferencedUris(evictedUris, state.entries, file)
            sweepOrphanCarFiles(state.entries, targetUri, file, reclaimed => {
              if (reclaimed || evictedUris.length > 0) {
                writeOnce(false)
              } else {
                finalize(resolveFallbackDataUri(), null)
              }
            })
          }
        })
      }
      writeOnce(true)
      return
    }
  } catch (_) {
    // File API unavailable; fall back to inline data URI for current session.
  }
  finalize(resolveFallbackDataUri(), null)
}

export function clearCachedCarImage(cacheState, brand, previousUri) {
  const state = cacheState && typeof cacheState === 'object' && cacheState.entries ? cacheState : null
  const staleUris = []
  if (typeof previousUri === 'string' && previousUri) staleUris.push(previousUri)
  if (state) {
    const activeBrand = brand || 'GALAXY'
    const entry = state.entries[activeBrand]
    if (entry && entry.uri) staleUris.push(entry.uri)
    delete state.entries[activeBrand]
    const idx = state.order.indexOf(activeBrand)
    if (idx >= 0) state.order.splice(idx, 1)
    if (state.partial && state.partial.brand === activeBrand) state.partial = null
    persistCarImageCache(state)
  } else {
    try {
      const storage = require('@system.storage')
      if (storage && typeof storage.delete === 'function') {
        storage.delete({ key: CACHE_KEY })
      }
    } catch (_) {
      // Ignore storage cleanup failures.
    }
  }
  try {
    const file = require('@system.file')
    deleteUnreferencedUris(staleUris, state ? state.entries : {}, file)
  } catch (_) {
    // Ignore file cleanup failures.
  }
}
