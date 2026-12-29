// Pure ES2015 Huawei Wear Engine P2P transport adapter for HarmonyOS Lite Wearable.
// Handles dual official phone certificate SHA-256 failover (v3 <-> legacy), optional dev override,
// sequential multi-frame outbound queuing via Builder.setDescription(str), 1 KB inbound reassembly,
// and MESSAGE_TYPE_FILE asset delivery routing (`internal://app/<fileName>`).

import { createFrameAssembler, encodeOutboundFrames } from './frames.mjs'

export const PEER_PHONE_PACKAGE = 'com.otrong.carcontrol.phone'

// Active APK v3.1 rotated release certificate SHA-256 (Android 13+ / API 33+)
export const PHONE_CERT_SHA256_V3 =
  'CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8'

// Legacy APK v1/v2/v3 release certificate SHA-256 (Android 9–12 / API 28–32)
export const PHONE_CERT_SHA256_LEGACY =
  '51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7'

export const PING_CODE_APP_NOT_INSTALLED = 200
export const PING_CODE_APP_NOT_RUNNING = 201
export const PING_CODE_APP_RUNNING = 202
export const PING_CODE_WATCH_READY = 205
export const SEND_CODE_SUCCESS = 206
export const SEND_CODE_FAIL = 207

export const FINGERPRINT_MODE_AUTO = 'auto'
export const FINGERPRINT_MODE_V3 = 'v3'
export const FINGERPRINT_MODE_LEGACY = 'legacy'
export const FINGERPRINT_MODE_CUSTOM = 'custom'

export function normalizeSha256(raw) {
  if (typeof raw !== 'string') return ''
  const cleaned = raw.replace(/[:\-\s]/g, '').toUpperCase()
  return /^[0-9A-F]{64}$/.test(cleaned) ? cleaned : ''
}

export function extractSafeFileName(rawPath) {
  if (typeof rawPath !== 'string' || !rawPath) return ''
  const trimmed = rawPath.trim()
  const slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
  const base = slashIdx >= 0 ? trimmed.slice(slashIdx + 1) : trimmed
  return /^[A-Za-z0-9._-]{4,80}$/.test(base) ? base : ''
}

export function createHuaweiP2pTransport(options) {
  const cfg = options || {}
  const p2pFactory = cfg.createP2pClient
  const buildTextMessage = cfg.buildTextMessage
  const hooks = cfg.hooks || {}
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const peerPackage = typeof cfg.peerPackage === 'string' && cfg.peerPackage.trim()
    ? cfg.peerPackage.trim()
    : PEER_PHONE_PACKAGE

  const assembler = createFrameAssembler({ now: clock })
  const outboundQueue = []

  let client = null
  let receiverCallback = null
  let started = false
  let online = false
  let sending = false
  let lastErr = ''
  let fpMode = FINGERPRINT_MODE_AUTO
  let customFp = ''
  let activeAutoSlot = 'v3'
  let consecutiveSendFailures = 0

  function resolveActiveFingerprint() {
    if (fpMode === FINGERPRINT_MODE_CUSTOM && customFp) return customFp
    if (fpMode === FINGERPRINT_MODE_LEGACY) return PHONE_CERT_SHA256_LEGACY
    if (fpMode === FINGERPRINT_MODE_V3) return PHONE_CERT_SHA256_V3
    return activeAutoSlot === 'legacy' ? PHONE_CERT_SHA256_LEGACY : PHONE_CERT_SHA256_V3
  }

  function activeFingerprintLabel() {
    if (fpMode === FINGERPRINT_MODE_CUSTOM && customFp) {
      return '自定义 (' + customFp.slice(0, 8) + '…)'
    }
    if (fpMode === FINGERPRINT_MODE_LEGACY) return '旧版签名 (51219F2D…)'
    if (fpMode === FINGERPRINT_MODE_V3) return 'v3 签名 (CC0C3A4B…)'
    return activeAutoSlot === 'legacy'
      ? '自动 · 旧版签名 (51219F2D…)'
      : '自动 · v3 签名 (CC0C3A4B…)'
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

  function handleInboundPacket(data) {
    if (data === null || data === undefined) return
    const isFile = typeof data === 'object' && (data.isFileType === true || data.type === 1)
    if (isFile) {
      const candidate = typeof data.name === 'string' && data.name
        ? data.name
        : (typeof data.data === 'string' ? data.data : '')
      const fileName = extractSafeFileName(candidate)
      if (fileName && typeof hooks.onFileReceived === 'function') {
        const uri = candidate.indexOf('internal://') === 0
          ? candidate
          : ('internal://app/' + fileName)
        hooks.onFileReceived(fileName, uri)
      }
      return
    }
    const rawText = typeof data === 'string'
      ? data
      : (typeof data === 'object' && typeof data.data === 'string' ? data.data : '')
    if (!rawText) return
    consecutiveSendFailures = 0
    lastErr = ''
    if (!online) {
      setOnline(true)
    }
    const complete = assembler.accept(rawText)
    if (complete && typeof hooks.onMessage === 'function') {
      hooks.onMessage(complete)
    }
  }

  function bindClientAndReceiver() {
    if (typeof p2pFactory !== 'function') {
      lastErr = '当前系统不支持华为穿戴 P2P 模块'
      return false
    }
    try {
      if (!client) {
        client = p2pFactory()
      }
      if (!client) {
        lastErr = '未获取到 Wear Engine P2P 实例'
        return false
      }
      client.setPeerPkgName(peerPackage)
      client.setPeerFingerPrint(resolveActiveFingerprint())
      if (receiverCallback && typeof client.unregisterReceiver === 'function') {
        try {
          client.unregisterReceiver({ onSuccess: function () {} })
        } catch (_e) {}
      }
      receiverCallback = {
        onSuccess: function () {
          lastErr = ''
        },
        onFailure: function () {
          lastErr = '注册手机消息监听失败'
        },
        onReceiveMessage: function (data) {
          handleInboundPacket(data)
        }
      }
      client.registerReceiver(receiverCallback)
      return true
    } catch (_e) {
      lastErr = '初始化穿戴通信异常'
      return false
    }
  }

  function tryFailoverAutoFingerprint() {
    if (fpMode !== FINGERPRINT_MODE_AUTO) return false
    activeAutoSlot = activeAutoSlot === 'v3' ? 'legacy' : 'v3'
    consecutiveSendFailures = 0
    if (client) {
      try {
        client.setPeerFingerPrint(resolveActiveFingerprint())
        if (receiverCallback) client.registerReceiver(receiverCallback)
      } catch (_e) {}
    }
    if (typeof hooks.onFingerprintChanged === 'function') {
      hooks.onFingerprintChanged(fpMode, activeFingerprintLabel())
    }
    return true
  }

  function pingPhone() {
    if (!client || typeof client.ping !== 'function') return
    try {
      client.setPeerPkgName(peerPackage)
      client.setPeerFingerPrint(resolveActiveFingerprint())
      client.ping({
        onSuccess: function () {},
        onFailure: function () {
          lastErr = '请保持华为运动健康蓝牙已连接'
          setOnline(false)
        },
        onPingResult: function (resultCode) {
          const code = typeof resultCode === 'object' && resultCode !== null
            ? Number(resultCode.code)
            : Number(resultCode)
          if (code === PING_CODE_APP_NOT_INSTALLED) {
            lastErr = '手机尚未安装「口袋车控」'
            setOnline(false)
            return
          }
          if (code === PING_CODE_APP_RUNNING || code === PING_CODE_APP_NOT_RUNNING || code === PING_CODE_WATCH_READY) {
            lastErr = ''
            setOnline(true)
          }
        }
      })
    } catch (_e) {
      lastErr = '探测手机连接失败'
    }
  }

  function drainOutbound() {
    if (sending || outboundQueue.length === 0) return
    if (!client || typeof buildTextMessage !== 'function') {
      outboundQueue.length = 0
      return
    }
    const frameText = outboundQueue.shift()
    sending = true
    let finished = false
    function finishFrame(ok) {
      if (finished) return
      finished = true
      sending = false
      if (ok) {
        consecutiveSendFailures = 0
        drainOutbound()
      } else {
        consecutiveSendFailures += 1
        outboundQueue.length = 0
        if (consecutiveSendFailures >= 1 && tryFailoverAutoFingerprint()) {
          // Retrying on next hello/timeout tick with alternate official phone cert
          return
        }
        lastErr = '发送消息至手机失败，请核对运动健康与口袋车控连接'
      }
    }
    try {
      client.setPeerPkgName(peerPackage)
      client.setPeerFingerPrint(resolveActiveFingerprint())
      const msg = buildTextMessage(frameText)
      client.send(msg, {
        onSuccess: function () {},
        onFailure: function () {
          finishFrame(false)
        },
        onSendResult: function (resultObj) {
          const code = typeof resultObj === 'object' && resultObj !== null
            ? Number(resultObj.code)
            : Number(resultObj)
          finishFrame(code === SEND_CODE_SUCCESS)
        },
        onSendProgress: function () {}
      })
    } catch (_e) {
      finishFrame(false)
    }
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
    if (started) return
    started = true
    if (bindClientAndReceiver()) {
      pingPhone()
    }
  }

  function resumeForeground() {
    if (!started) {
      start()
      return true
    }
    if (!client) {
      bindClientAndReceiver()
    }
    pingPhone()
    return true
  }

  function setFingerprintConfig(mode, customSha256) {
    const cleanCustom = normalizeSha256(customSha256)
    if (mode === FINGERPRINT_MODE_CUSTOM && cleanCustom) {
      fpMode = FINGERPRINT_MODE_CUSTOM
      customFp = cleanCustom
    } else if (mode === FINGERPRINT_MODE_V3) {
      fpMode = FINGERPRINT_MODE_V3
    } else if (mode === FINGERPRINT_MODE_LEGACY) {
      fpMode = FINGERPRINT_MODE_LEGACY
    } else {
      fpMode = FINGERPRINT_MODE_AUTO
    }
    consecutiveSendFailures = 0
    if (started) {
      const wasOnline = online
      if (wasOnline) setOnline(false)
      bindClientAndReceiver()
      pingPhone()
    }
    if (typeof hooks.onFingerprintChanged === 'function') {
      hooks.onFingerprintChanged(fpMode, activeFingerprintLabel())
    }
  }

  function notifyRequestTimeout() {
    if (fpMode === FINGERPRINT_MODE_AUTO) {
      tryFailoverAutoFingerprint()
    }
    pingPhone()
    return false
  }

  function close() {
    started = false
    outboundQueue.length = 0
    sending = false
    assembler.clear()
    if (client && receiverCallback && typeof client.unregisterReceiver === 'function') {
      try {
        client.unregisterReceiver({ onSuccess: function () {} })
      } catch (_e) {}
    }
    receiverCallback = null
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
    isServiceReady: function () { return !!client },
    isOnline: function () { return online },
    lastError: function () { return lastErr }
  }
}
