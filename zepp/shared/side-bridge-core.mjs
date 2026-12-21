// Pure ES2015 companion bridge core running inside Zepp App's headless `app-side` service.
// Connects the watch's BLE MessageBuilder channel to Pocket Car Control's Android loopback server
// at http://127.0.0.1:45872 using 256-bit bearer token auth, inline reply coalescing, and 7s long-polling.

export const DEFAULT_BASE_URL = 'http://127.0.0.1:45872'
export const TOKEN_STORAGE_KEY = 'pcc.loopback.token.v1'
export const NONCE_STORAGE_KEY = 'pcc.loopback.nonce.v1'
export const HEADER_TOKEN = 'X-PocketCar-Token'
export const INLINE_WAIT_REPLY_MS = 7500
export const LONG_POLL_WAIT_MS = 7000
export const IDLE_STOP_MS = 60000
export const POLL_ERROR_BACKOFF_MS = 1500
export const MAX_POLL_CONSECUTIVE_ERRORS = 4

function createMemoryStorage() {
  const map = {}
  return {
    getItem: function (key) {
      return Object.prototype.hasOwnProperty.call(map, key) ? map[key] : ''
    },
    setItem: function (key, value) {
      map[key] = String(value)
    },
    removeItem: function (key) {
      delete map[key]
    }
  }
}

function generateRandomNonce(clockFn) {
  let out = 'zp_' + String(clockFn() % 100000000) + '_'
  const alphabet = '0123456789abcdef'
  for (let i = 0; i < 16; i++) {
    out += alphabet.charAt(Math.floor(Math.random() * alphabet.length))
  }
  return out
}

function normalizeHttpResponse(res) {
  if (!res || typeof res !== 'object') {
    return { status: 0, data: null }
  }
  const status = typeof res.status === 'number' ? res.status : 200
  let rawBody = res.body
  if (typeof rawBody === 'function') {
    rawBody = null
  }
  if (typeof rawBody === 'string') {
    const trimmed = rawBody.trim()
    if (!trimmed) return { status: status, data: {} }
    try {
      return { status: status, data: JSON.parse(trimmed) }
    } catch (_e) {
      return { status: status, data: null }
    }
  }
  if (rawBody && typeof rawBody === 'object') {
    return { status: status, data: rawBody }
  }
  return { status: status, data: {} }
}

export function createSideBridge(options) {
  const cfg = options || {}
  const baseUrl = typeof cfg.baseUrl === 'string' && cfg.baseUrl
    ? cfg.baseUrl.replace(/\/+$/, '')
    : DEFAULT_BASE_URL
  const fetchFn = cfg.fetchFn
  const storage = cfg.storage || createMemoryStorage()
  const pushToWatch = typeof cfg.pushToWatch === 'function' ? cfg.pushToWatch : function () {}
  const now = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const schedule = typeof cfg.schedule === 'function'
    ? cfg.schedule
    : function (fn, ms) { return setTimeout(fn, ms) }
  const cancelSchedule = typeof cfg.cancelSchedule === 'function'
    ? cfg.cancelSchedule
    : function (id) { if (id !== null && id !== undefined) clearTimeout(id) }
  const idleStopMs = typeof cfg.idleStopMs === 'number' && cfg.idleStopMs > 0
    ? cfg.idleStopMs
    : IDLE_STOP_MS
  const pollWaitMs = typeof cfg.pollWaitMs === 'number' && cfg.pollWaitMs >= 0
    ? cfg.pollWaitMs
    : LONG_POLL_WAIT_MS
  const inlineWaitMs = typeof cfg.inlineWaitMs === 'number' && cfg.inlineWaitMs >= 0
    ? cfg.inlineWaitMs
    : INLINE_WAIT_REPLY_MS

  let destroyed = false
  let pollRunning = false
  let pollGeneration = 0
  let retryTimer = null
  let lastWatchActivityMs = 0

  function readToken() {
    try {
      const val = storage.getItem(TOKEN_STORAGE_KEY)
      return typeof val === 'string' ? val.trim() : ''
    } catch (_e) {
      return ''
    }
  }

  function saveToken(token) {
    try {
      if (!token) storage.removeItem(TOKEN_STORAGE_KEY)
      else storage.setItem(TOKEN_STORAGE_KEY, String(token).trim())
    } catch (_e) {}
  }

  function readOrCreateNonce() {
    try {
      const existing = storage.getItem(NONCE_STORAGE_KEY)
      if (typeof existing === 'string' && existing.trim().length >= 8) {
        return existing.trim()
      }
    } catch (_e) {}
    const minted = generateRandomNonce(now)
    try { storage.setItem(NONCE_STORAGE_KEY, minted) } catch (_e) {}
    return minted
  }

  function clearNonce() {
    try { storage.removeItem(NONCE_STORAGE_KEY) } catch (_e) {}
  }

  async function requestLoopback(method, pathAndQuery, token, bodyObjOrStr) {
    if (typeof fetchFn !== 'function') {
      throw new Error('fetch_unavailable')
    }
    const headers = {
      'Accept': 'application/json'
    }
    if (token) {
      headers[HEADER_TOKEN] = token
    }
    let bodyStr
    if (bodyObjOrStr !== undefined && bodyObjOrStr !== null) {
      headers['Content-Type'] = 'application/json; charset=utf-8'
      bodyStr = typeof bodyObjOrStr === 'string' ? bodyObjOrStr : JSON.stringify(bodyObjOrStr)
    }

    // Zepp OS Side Service `fetch` takes a single options object `{ url, method, headers, body }`.
    const reqSpec = {
      url: baseUrl + pathAndQuery,
      method: method,
      headers: headers
    }
    if (bodyStr !== undefined) {
      reqSpec.body = bodyStr
    }
    const rawRes = await fetchFn(reqSpec)
    if (rawRes && typeof rawRes.text === 'function' && rawRes.body === undefined) {
      const text = await rawRes.text()
      return normalizeHttpResponse({ status: rawRes.status, body: text })
    }
    return normalizeHttpResponse(rawRes)
  }

  function stopPolling() {
    pollRunning = false
    pollGeneration += 1
    cancelSchedule(retryTimer)
    retryTimer = null
  }

  function ensurePolling() {
    if (destroyed || pollRunning) return
    const token = readToken()
    if (!token) return
    pollRunning = true
    const gen = ++pollGeneration
    runPollCycle(gen, 0)
  }

  async function runPollCycle(gen, errorCount) {
    if (destroyed || !pollRunning || gen !== pollGeneration) return
    if (now() - lastWatchActivityMs >= idleStopMs) {
      stopPolling()
      return
    }
    const token = readToken()
    if (!token) {
      stopPolling()
      return
    }
    try {
      const res = await requestLoopback('GET', '/v1/poll?waitMs=' + String(pollWaitMs), token, null)
      if (destroyed || !pollRunning || gen !== pollGeneration) return
      if (res.status === 401) {
        saveToken('')
        stopPolling()
        pushToWatch({ type: 'BRIDGE_STATE', state: 'unpaired' })
        return
      }
      if (res.status === 200 && res.data && Array.isArray(res.data.messages) && res.data.messages.length > 0) {
        lastWatchActivityMs = now()
        pushToWatch({ type: 'PHONE_PUSH', messages: res.data.messages.slice() })
      }
      if (res.status === 200) {
        runPollCycle(gen, 0)
        return
      }
    } catch (_err) {
      // Transient loopback hiccup; retry with short backoff below.
    }

    if (destroyed || !pollRunning || gen !== pollGeneration) return
    const nextErrors = errorCount + 1
    if (nextErrors >= MAX_POLL_CONSECUTIVE_ERRORS) {
      stopPolling()
      pushToWatch({ type: 'BRIDGE_STATE', state: 'phone_unreachable' })
      return
    }
    retryTimer = schedule(function () {
      retryTimer = null
      runPollCycle(gen, nextErrors)
    }, POLL_ERROR_BACKOFF_MS)
  }

  async function handleBridgeHello() {
    lastWatchActivityMs = now()
    const token = readToken()
    try {
      const res = await requestLoopback('GET', '/v1/ping', token, null)
      if (res.status !== 200 || !res.data || res.data.ok !== true) {
        stopPolling()
        return {
          ok: false,
          state: 'phone_unreachable',
          message: '请在手机打开「口袋车控」并启动华米穿戴通信'
        }
      }
      if (res.data.paired === true && token) {
        clearNonce()
        ensurePolling()
        return { ok: true, state: 'paired' }
      }
      if (token) saveToken('')
      stopPolling()
      return {
        ok: true,
        state: res.data.pendingApproval ? 'pair_pending' : 'unpaired'
      }
    } catch (_e) {
      stopPolling()
      return {
        ok: false,
        state: 'phone_unreachable',
        message: '未连上手机端，请确认手机「口袋车控」已启动穿戴通信'
      }
    }
  }

  async function handleBridgePair(req) {
    lastWatchActivityMs = now()
    const nonce = readOrCreateNonce()
    const deviceName = typeof req.deviceName === 'string' && req.deviceName.trim()
      ? req.deviceName.trim().slice(0, 40)
      : 'Amazfit 手表'
    const deviceSource = typeof req.deviceSource === 'number' && req.deviceSource > 0
      ? Math.floor(req.deviceSource)
      : 0

    try {
      const res = await requestLoopback('POST', '/v1/pair', '', {
        nonce: nonce,
        deviceName: deviceName,
        deviceSource: deviceSource
      })
      if (res.status !== 200 || !res.data) {
        return {
          ok: false,
          state: 'phone_unreachable',
          message: '手机端未响应配对，请确认已开启华米穿戴通信'
        }
      }
      const status = res.data.status
      if (status === 'paired' && typeof res.data.token === 'string' && res.data.token.length >= 32) {
        saveToken(res.data.token)
        clearNonce()
        ensurePolling()
        return {
          ok: true,
          state: 'paired',
          node: res.data.node || ''
        }
      }
      if (status === 'denied') {
        clearNonce()
        saveToken('')
        stopPolling()
        return {
          ok: false,
          state: 'pair_denied',
          message: '手机端已拒绝绑定，可重新发起配对'
        }
      }
      return {
        ok: true,
        state: 'pair_pending',
        message: '请在手机通知栏或「口袋车控」点击「允许绑定」'
      }
    } catch (_e) {
      return {
        ok: false,
        state: 'phone_unreachable',
        message: '未连上手机端，请在手机开启华米穿戴通信'
      }
    }
  }

  async function handleBandMessage(req) {
    lastWatchActivityMs = now()
    const token = readToken()
    if (!token) {
      stopPolling()
      return { ok: false, state: 'unpaired', error: 'unpaired' }
    }
    const rawPayload = typeof req.payload === 'string'
      ? req.payload
      : JSON.stringify(req.payload || {})
    try {
      const res = await requestLoopback(
        'POST',
        '/v1/message?waitReplyMs=' + String(inlineWaitMs),
        token,
        rawPayload
      )
      if (res.status === 401) {
        saveToken('')
        stopPolling()
        return { ok: false, state: 'unpaired', error: 'unpaired' }
      }
      if (res.status !== 200 || !res.data || res.data.ok !== true) {
        return { ok: false, state: 'error', error: (res.data && res.data.error) || ('http_' + String(res.status)) }
      }
      ensurePolling()
      return {
        ok: true,
        state: 'paired',
        messages: Array.isArray(res.data.messages) ? res.data.messages : []
      }
    } catch (_e) {
      stopPolling()
      return {
        ok: false,
        state: 'phone_unreachable',
        error: 'phone_unreachable'
      }
    }
  }

  async function handleBridgeBye() {
    stopPolling()
    const token = readToken()
    if (token) {
      try {
        await requestLoopback('POST', '/v1/bye', token, '{}')
      } catch (_e) {}
    }
    return { ok: true }
  }

  async function handleBridgeUnpair() {
    stopPolling()
    const token = readToken()
    saveToken('')
    clearNonce()
    if (token) {
      try {
        await requestLoopback('POST', '/v1/bye', token, '{}')
      } catch (_e) {}
    }
    return { ok: true, state: 'unpaired' }
  }

  async function handleWatchRequest(rawReq) {
    const req = rawReq && typeof rawReq === 'object' ? rawReq : {}
    switch (req.method) {
      case 'BRIDGE_HELLO':
        return handleBridgeHello()
      case 'BRIDGE_PAIR':
        return handleBridgePair(req)
      case 'BAND_MESSAGE':
        return handleBandMessage(req)
      case 'BRIDGE_BYE':
        return handleBridgeBye()
      case 'BRIDGE_UNPAIR':
        return handleBridgeUnpair()
      default:
        return { ok: false, error: 'unknown_method' }
    }
  }

  function destroy() {
    destroyed = true
    stopPolling()
  }

  return {
    handleWatchRequest: handleWatchRequest,
    isPolling: function () { return pollRunning },
    hasToken: function () { return !!readToken() },
    destroy: destroy
  }
}
