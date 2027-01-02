// HarmonyOS NEXT Stage Wearable (@kit.WearEngine, Wearable API 18+) P2P transport adapter
// for HUAWEI WATCH 5 / 6+ / WATCH Ultimate 2.
//
// Enforces all Stage Wear Engine production invariants:
// 1. Always queries watch-local `deviceClient.getConnectedDevices()` `randomId` (never reuses across drops -> prevents 1008500010).
// 2. Serializes connect/disconnect/failover transitions via `connectEpoch` + promise queue.
// 3. Keeps exact `(randomId, bundleName, fingerprint)` + identical callback references for `unregister*` cleanup.
// 4. Strictly checks `resultCode === 207` (`P2pResultCode.COMMUNICATION_SUCCESS`); treats `206` resolved promises as failure.
// 5. Supports 3-slot automatic peer credential failover: Android APK v3 SHA-256 -> Android legacy SHA-256 -> HarmonyOS NEXT AGC APP ID.
// 6. Invokes optional API 24+ `startRemoteApp` phone service wakeup on `206` before rotating credentials, and cleans up on `serviceDie`.

import { createFrameAssembler, decodeUtf8Bytes, encodeOutboundFrames, encodeUtf8Bytes } from './frames.js'

export const PEER_PHONE_PACKAGE = 'com.otrong.carcontrol.phone'
export const DEFAULT_HARMONY_PHONE_APP_ID = '120082997'

// Active APK v3.1 rotated release certificate SHA-256 (Android 13+ / API 33+)
export const PHONE_CERT_SHA256_V3 =
  'CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8'

// Legacy APK v1/v2/v3 release certificate SHA-256 (Android 9–12 / API 28–32)
export const PHONE_CERT_SHA256_LEGACY =
  '51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7'

// Stage @kit.WearEngine P2pResultCode constants
export const P2P_RESULT_REMOTE_START_FAIL = 203
export const P2P_RESULT_COMM_FAIL = 206
export const P2P_RESULT_COMM_SUCCESS = 207

export const FINGERPRINT_MODE_AUTO = 'auto'
export const FINGERPRINT_MODE_V3 = 'v3'
export const FINGERPRINT_MODE_LEGACY = 'legacy'
export const FINGERPRINT_MODE_AGC = 'agc'
export const FINGERPRINT_MODE_CUSTOM = 'custom'

const AUTO_SLOTS = ['v3', 'legacy', 'agc']
const WAKEUP_COOLDOWN_MS = 12000

export function normalizeSha256(raw) {
  if (typeof raw !== 'string') return ''
  const cleaned = raw.replace(/[:\-\s]/g, '').toUpperCase()
  return /^[0-9A-F]{64}$/.test(cleaned) ? cleaned : ''
}

export function normalizeAgcAppId(raw) {
  if (typeof raw !== 'string') return ''
  const trimmed = raw.trim()
  return /^[1-9][0-9]{6,23}$/.test(trimmed) ? trimmed : ''
}

export function normalizeStagePeerCredential(raw) {
  const sha = normalizeSha256(raw)
  if (sha) return sha
  return normalizeAgcAppId(raw)
}

export function extractSafeFileName(rawPath) {
  if (typeof rawPath !== 'string' || !rawPath) return ''
  const trimmed = rawPath.trim()
  const slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
  const base = slashIdx >= 0 ? trimmed.slice(slashIdx + 1) : trimmed
  return /^[A-Za-z0-9._-]{4,80}$/.test(base) ? base : ''
}

export function createHuaweiStageP2pTransport(options) {
  const cfg = options || {}
  const bridge = cfg.bridge || null
  const hooks = cfg.hooks || {}
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const peerPackage = typeof cfg.peerPackage === 'string' && cfg.peerPackage.trim()
    ? cfg.peerPackage.trim()
    : PEER_PHONE_PACKAGE
  const harmonyAgcAppId = normalizeAgcAppId(cfg.harmonyAgcAppId) || DEFAULT_HARMONY_PHONE_APP_ID
  const commSuccessCode = typeof cfg.commSuccessCode === 'number'
    ? cfg.commSuccessCode
    : P2P_RESULT_COMM_SUCCESS

  const assembler = createFrameAssembler({ now: clock })
  const outboundQueue = []

  let started = false
  let online = false
  let registered = false
  let sending = false
  let lastErr = ''
  let fpMode = FINGERPRINT_MODE_AUTO
  let customFp = ''
  let autoSlotIndex = 0
  let connectEpoch = 0
  let opQueue = Promise.resolve()
  let lastWakeupAt = 0

  // Exact snapshot of bound parameters so unregister* always matches register* 1:1
  let boundSession = null // { randomId, deviceName, bundleName, fingerprint }

  function slotKey() {
    if (fpMode === FINGERPRINT_MODE_CUSTOM && customFp) return 'custom'
    if (fpMode === FINGERPRINT_MODE_V3) return 'v3'
    if (fpMode === FINGERPRINT_MODE_LEGACY) return 'legacy'
    if (fpMode === FINGERPRINT_MODE_AGC) return 'agc'
    return AUTO_SLOTS[autoSlotIndex % AUTO_SLOTS.length]
  }

  function resolveActiveFingerprint() {
    const slot = slotKey()
    if (slot === 'custom') return customFp
    if (slot === 'legacy') return PHONE_CERT_SHA256_LEGACY
    if (slot === 'agc') return harmonyAgcAppId
    return PHONE_CERT_SHA256_V3
  }

  function isHarmonyAgcSlot() {
    const fp = resolveActiveFingerprint()
    return /^[1-9][0-9]{6,23}$/.test(fp)
  }

  function activeFingerprintLabel() {
    const prefix = fpMode === FINGERPRINT_MODE_AUTO ? '自动 · ' : ''
    const slot = slotKey()
    if (slot === 'custom') {
      const tag = customFp.length > 12 ? (customFp.slice(0, 8) + '…') : customFp
      return '自定义 (' + tag + ')'
    }
    if (slot === 'legacy') return prefix + '安卓旧版 (51219F2D…)'
    if (slot === 'agc') return prefix + '鸿蒙 AGC (' + harmonyAgcAppId + ')'
    return prefix + '安卓 v3 (CC0C3A4B…)'
  }

  function setOnline(nextOnline) {
    const normalized = !!nextOnline
    if (online === normalized) return
    online = normalized
    if (!online) {
      assembler.clear()
      outboundQueue.length = 0
      sending = false
    }
    if (typeof hooks.onConnectionChange === 'function') {
      hooks.onConnectionChange(online)
    }
  }

  // Stable class/closure-level callback references so unregister* always removes the exact listener
  const onInboundMessageRef = function (contentBytes) {
    if (!started || !contentBytes) return
    const rawText = decodeUtf8Bytes(contentBytes)
    if (!rawText) return
    lastErr = ''
    if (!online) {
      setOnline(true)
    }
    const complete = assembler.accept(rawText)
    if (complete && typeof hooks.onMessage === 'function') {
      hooks.onMessage(complete)
    }
  }

  const onInboundFileRef = function (receivedObj) {
    if (!started || !receivedObj || typeof receivedObj !== 'object') return
    const rawName = typeof receivedObj.fileName === 'string' && receivedObj.fileName
      ? receivedObj.fileName
      : (typeof receivedObj.name === 'string' && receivedObj.name
        ? receivedObj.name
        : (receivedObj.file && typeof receivedObj.file.name === 'string'
          ? receivedObj.file.name
          : (receivedObj.file && typeof receivedObj.file.path === 'string' ? receivedObj.file.path : '')))
    const safeName = extractSafeFileName(rawName)
    if (!safeName) {
      if (bridge && typeof bridge.closeRawReceivedFile === 'function') {
        try { bridge.closeRawReceivedFile(receivedObj) } catch (_e) {}
      }
      return
    }
    let localUri = ''
    if (bridge && typeof bridge.persistReceivedFile === 'function') {
      try {
        localUri = bridge.persistReceivedFile(receivedObj, safeName) || ''
      } catch (_e) {
        localUri = ''
      }
    } else if (typeof receivedObj.uri === 'string' && receivedObj.uri) {
      localUri = receivedObj.uri
    }
    if (localUri && typeof hooks.onFileReceived === 'function') {
      hooks.onFileReceived(safeName, localUri)
    }
  }

  const onServiceDieRef = function () {
    boundSession = null
    registered = false
    lastErr = '华为穿戴协同服务已断开，正在等待重连'
    setOnline(false)
  }

  async function unbindCurrentSession() {
    const prev = boundSession
    boundSession = null
    registered = false
    if (!prev || !bridge) return
    if (typeof bridge.unregisterMessageReceiver === 'function') {
      try {
        await bridge.unregisterMessageReceiver(prev.randomId, prev.bundleName, prev.fingerprint, onInboundMessageRef)
      } catch (_e) {}
    }
    if (typeof bridge.unregisterFileReceiver === 'function') {
      try {
        await bridge.unregisterFileReceiver(prev.randomId, prev.bundleName, prev.fingerprint, onInboundFileRef)
      } catch (_e) {}
    }
  }

  async function connectInternal(expectedEpoch) {
    if (!started || expectedEpoch !== connectEpoch) return false
    if (!bridge || typeof bridge.getConnectedDevices !== 'function') {
      lastErr = '当前系统不支持 Stage Wear Engine 模块'
      setOnline(false)
      return false
    }

    await unbindCurrentSession()
    if (!started || expectedEpoch !== connectEpoch) return false

    let devices
    try {
      devices = await bridge.getConnectedDevices()
    } catch (_e) {
      lastErr = '查询手机连接失败，请确认华为运动健康蓝牙在线'
      setOnline(false)
      return false
    }
    if (!started || expectedEpoch !== connectEpoch) return false
    if (!Array.isArray(devices) || devices.length === 0 || !devices[0] || !devices[0].randomId) {
      lastErr = '未发现已连接手机，请检查华为运动健康蓝牙连接'
      setOnline(false)
      return false
    }

    const peer = devices[0]
    const randomId = String(peer.randomId)
    const deviceName = typeof peer.name === 'string' ? peer.name.trim() : ''
    const fp = resolveActiveFingerprint()

    if (typeof bridge.isRemoteAppInstalled === 'function') {
      let installed = false
      try {
        installed = !!(await bridge.isRemoteAppInstalled(randomId, peerPackage))
      } catch (_e) {
        installed = false
      }
      if (!started || expectedEpoch !== connectEpoch) return false
      if (!installed) {
        lastErr = '手机尚未安装「口袋车控」'
        setOnline(false)
        return false
      }
    }

    const candidateSession = {
      randomId: randomId,
      deviceName: deviceName,
      bundleName: peerPackage,
      fingerprint: fp
    }

    try {
      await bridge.registerMessageReceiver(randomId, peerPackage, fp, onInboundMessageRef)
      if (typeof bridge.registerFileReceiver === 'function') {
        await bridge.registerFileReceiver(randomId, peerPackage, fp, onInboundFileRef)
      }
      if (!started || expectedEpoch !== connectEpoch) {
        boundSession = candidateSession
        await unbindCurrentSession()
        return false
      }
      boundSession = candidateSession
      registered = true
      lastErr = ''
      setOnline(true)
      drainOutbound()
      return true
    } catch (_e) {
      boundSession = candidateSession
      await unbindCurrentSession()
      lastErr = '注册手机消息监听失败，请检查 Wear Engine 权限'
      setOnline(false)
      return false
    }
  }

  function enqueueConnect() {
    const epoch = ++connectEpoch
    const next = opQueue.then(function () {
      if (epoch !== connectEpoch || !started) return false
      return connectInternal(epoch)
    })
    opQueue = next.catch(function () { return false })
    return opQueue
  }

  async function tryWakeRemoteOrFailover() {
    if (!started) return
    const now = clock()
    if (boundSession
        && bridge
        && typeof bridge.startRemoteApp === 'function'
        && (lastWakeupAt === 0 || (now - lastWakeupAt) >= WAKEUP_COOLDOWN_MS)) {
      lastWakeupAt = now
      try {
        const wakeCode = await bridge.startRemoteApp(
          boundSession.randomId,
          boundSession.bundleName,
          boundSession.fingerprint,
          isHarmonyAgcSlot()
        )
        if (wakeCode !== P2P_RESULT_REMOTE_START_FAIL) {
          return
        }
      } catch (_e) {}
    }

    if (fpMode === FINGERPRINT_MODE_AUTO) {
      autoSlotIndex = (autoSlotIndex + 1) % AUTO_SLOTS.length
      if (typeof hooks.onFingerprintChanged === 'function') {
        hooks.onFingerprintChanged(fpMode, activeFingerprintLabel())
      }
      await enqueueConnect()
    }
  }

  function drainOutbound() {
    if (sending || outboundQueue.length === 0) return
    if (!registered || !boundSession || !bridge || typeof bridge.sendMessage !== 'function') {
      return
    }
    const activeSession = boundSession
    const frameText = outboundQueue.shift()
    const payloadBytes = encodeUtf8Bytes(frameText)
    sending = true

    Promise.resolve()
      .then(function () {
        return bridge.sendMessage(
          activeSession.randomId,
          activeSession.bundleName,
          activeSession.fingerprint,
          payloadBytes
        )
      })
      .then(function (resultCode) {
        sending = false
        const code = typeof resultCode === 'object' && resultCode !== null
          ? Number(resultCode.code)
          : Number(resultCode)
        // CRITICAL: Stage P2pClient resolves with 206 when peer is not receiving; ONLY 207 is delivered.
        if (code === commSuccessCode) {
          lastErr = ''
          drainOutbound()
          return
        }
        outboundQueue.length = 0
        lastErr = code === P2P_RESULT_COMM_FAIL
          ? '对端口袋车控未就绪 (206)，请打开手机端或核对签名模式'
          : ('发送至手机失败 (' + String(code) + ')')
        tryWakeRemoteOrFailover()
      })
      .catch(function () {
        sending = false
        outboundQueue.length = 0
        lastErr = 'P2P 消息发送异常，正在尝试重连手机'
        setOnline(false)
        enqueueConnect()
      })
  }

  function sendJson(payload) {
    if (!payload) return false
    const text = typeof payload === 'string' ? payload : JSON.stringify(payload)
    let frames
    try {
      frames = encodeOutboundFrames(text)
    } catch (_e) {
      lastErr = '待发送报文超出长度限制'
      return false
    }
    if (frames.length === 0) return false
    for (let i = 0; i < frames.length; i++) {
      outboundQueue.push(frames[i])
    }
    drainOutbound()
    return true
  }

  function start() {
    if (started) return opQueue
    started = true
    if (bridge && typeof bridge.onServiceDie === 'function') {
      try { bridge.onServiceDie(onServiceDieRef) } catch (_e) {}
    }
    return enqueueConnect()
  }

  function resumeForeground() {
    if (!started) {
      start()
      return true
    }
    if (!registered || !online) {
      enqueueConnect()
    }
    return true
  }

  function setFingerprintConfig(mode, customCredential) {
    const cleanCustom = normalizeStagePeerCredential(customCredential)
    if (mode === FINGERPRINT_MODE_CUSTOM && cleanCustom) {
      fpMode = FINGERPRINT_MODE_CUSTOM
      customFp = cleanCustom
    } else if (mode === FINGERPRINT_MODE_V3) {
      fpMode = FINGERPRINT_MODE_V3
    } else if (mode === FINGERPRINT_MODE_LEGACY) {
      fpMode = FINGERPRINT_MODE_LEGACY
    } else if (mode === FINGERPRINT_MODE_AGC) {
      fpMode = FINGERPRINT_MODE_AGC
    } else {
      fpMode = FINGERPRINT_MODE_AUTO
      autoSlotIndex = 0
    }
    if (typeof hooks.onFingerprintChanged === 'function') {
      hooks.onFingerprintChanged(fpMode, activeFingerprintLabel())
    }
    if (started) {
      setOnline(false)
      enqueueConnect()
    }
  }

  function notifyRequestTimeout() {
    tryWakeRemoteOrFailover()
    return false
  }

  async function close() {
    started = false
    connectEpoch += 1
    outboundQueue.length = 0
    sending = false
    assembler.clear()
    if (bridge && typeof bridge.offServiceDie === 'function') {
      try { bridge.offServiceDie(onServiceDieRef) } catch (_e) {}
    }
    await unbindCurrentSession()
    setOnline(false)
  }

  return {
    start: start,
    resumeForeground: resumeForeground,
    prepareExit: function () {},
    close: close,
    sendJson: sendJson,
    notifyRequestTimeout: notifyRequestTimeout,
    setFingerprintConfig: setFingerprintConfig,
    fingerprintMode: function () { return fpMode },
    customFingerprint: function () { return customFp },
    activeFingerprint: resolveActiveFingerprint,
    activeFingerprintLabel: activeFingerprintLabel,
    isServiceReady: function () { return registered },
    isOnline: function () { return online },
    lastError: function () { return lastErr },
    connectedPeerRandomId: function () { return boundSession ? boundSession.randomId : '' }
  }
}
