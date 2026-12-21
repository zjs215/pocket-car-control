import { MAILBOX_UUID, SERVICE_UUID, createWatchMailbox } from './frames.mjs'

export const HEALTH_INTERVAL_MS = 3000
export const READVERTISE_AFTER_MS = 6000
export const REOPEN_AFTER_MS = 10000
export const DISCONNECT_READVERTISE_MS = 400
export const PEER_SILENCE_DISCONNECT_MS = 18000
export const BACKGROUND_PEER_SILENCE_DISCONNECT_MS = 180000

// PROPERTY_READ = 4, PROPERTY_WRITE = 5 in BlueOS @blueos.bluetooth.ble
export const MAILBOX_PROPERTIES = [4, 5]

export const FOREGROUND_SERVICE_DATA = [0x50, 0x43, 0x43, 0x01]
export const STANDBY_SERVICE_DATA = [0x50, 0x43, 0x43, 0x00]

// Use BlueOS documented standard 1s interval (1600 slots) and 2-argument serviceUuids payload
// so advertising peacefully coexists with vivo Health's system BLE daemon on vivo WATCH 6 / GT.
export const ADVERTISE_SETTING = {
  interval: 1600,
  txPower: -7,
  connectable: true
}

export const ADVERTISE_DATA = {
  serviceUuids: [SERVICE_UUID]
}

const TARGET_SERVICE_UUID = SERVICE_UUID.toLowerCase()
const TARGET_MAILBOX_UUID = MAILBOX_UUID.toLowerCase()

function toExactArrayBuffer(u8) {
  const bytes = u8 instanceof Uint8Array ? u8 : new Uint8Array(u8)
  const copy = new Uint8Array(bytes.length)
  for (let i = 0; i < bytes.length; i++) copy[i] = bytes[i]
  return copy.buffer
}

function describeError(err) {
  if (err && typeof err.message === 'string' && err.message) return err.message
  return String(err)
}

function parseConnectionState(evt) {
  if (!evt || typeof evt !== 'object') return -1
  if (typeof evt.state === 'number') return evt.state
  if (typeof evt.transId === 'number') return evt.transId
  if (typeof evt.status === 'number') return evt.status
  if (typeof evt.connected === 'boolean') return evt.connected ? 2 : 0
  return -1
}

export function isMailboxGattRequest(req) {
  if (!req || typeof req !== 'object') return false
  const charUuid = typeof req.characteristicUuid === 'string' ? req.characteristicUuid.trim().toLowerCase() : ''
  const svcUuid = typeof req.serviceUuid === 'string' ? req.serviceUuid.trim().toLowerCase() : ''
  // Critical vivo Health coexistence guard: BlueOS dispatches GATT server callbacks across the
  // watch's shared BLE stack. Never touch or sendResponse() for vivo Health system characteristics!
  if (charUuid !== TARGET_MAILBOX_UUID) return false
  if (svcUuid && svcUuid !== TARGET_SERVICE_UUID) return false
  return true
}

export function createBleMailboxServer(options) {
  const cfg = options || {}
  const ble = cfg.ble
  const hooks = cfg.hooks || {}
  const schedule = cfg.schedule || function (fn, ms) {
    return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null
  }
  const cancelSchedule = cfg.cancelSchedule || function (handle) {
    if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
  }
  const clock = cfg.now || function () { return Date.now() }
  const mailbox = createWatchMailbox(cfg.maxQueue || 16)

  let running = false
  let server = null
  let serviceReady = false
  let connected = false
  let inBackground = false
  let connectedDeviceId = ''
  let lastOpenAttemptMs = 0
  let lastAdvertiseMs = 0
  let lastClientActivityMs = 0
  let watchdogTimer = null
  let readvertiseTimer = null
  let stage = 'stopped'
  let lastError = ''

  function emitState() {
    if (typeof hooks.onState === 'function') {
      hooks.onState({
        running,
        serviceReady,
        connected,
        inBackground,
        stage,
        lastError,
        pendingOutbound: mailbox.pendingCount()
      })
    }
  }

  function requestAdvertising() {
    if (!running || !server || !serviceReady || connected) return
    if (inBackground) {
      stage = 'standby'
      emitState()
      return
    }
    // Never call stopAdvertising() during normal runtime (which can disrupt vivo Health's shared
    // BLE controller advertiser on vivo WATCH 6) and never pass a 3rd scanResponse argument.
    try {
      server.startAdvertising(ADVERTISE_SETTING, ADVERTISE_DATA)
      stage = 'advertising'
      lastAdvertiseMs = clock()
      lastError = ''
    } catch (err) {
      lastError = '广播请求异常: ' + describeError(err)
    }
    emitState()
  }

  function markConnected(deviceId) {
    lastClientActivityMs = clock()
    if (deviceId) connectedDeviceId = deviceId
    if (connected) return false
    connected = true
    stage = 'connected'
    lastError = ''
    cancelSchedule(readvertiseTimer)
    readvertiseTimer = null
    // Do NOT call server.stopAdvertising() here: HealthVivo hardware validation confirmed leaving
    // the controller undisturbed while connected avoids clashing with system BLE services.
    if (typeof hooks.onConnectionChange === 'function') {
      try { hooks.onConnectionChange(true) } catch (_e) {}
    }
    emitState()
    return true
  }

  function markDisconnected(scheduleReadvertise) {
    const wasConnected = connected
    connected = false
    connectedDeviceId = ''
    lastClientActivityMs = 0
    mailbox.resetSession()
    stage = serviceReady ? (inBackground ? 'standby' : 'advertising') : 'disconnected'
    if (wasConnected && typeof hooks.onConnectionChange === 'function') {
      try { hooks.onConnectionChange(false) } catch (_e) {}
    }
    emitState()
    if (scheduleReadvertise && running && serviceReady && !inBackground) {
      cancelSchedule(readvertiseTimer)
      readvertiseTimer = schedule(function () {
        readvertiseTimer = null
        requestAdvertising()
      }, DISCONNECT_READVERTISE_MS)
    }
  }

  function teardownNativeServer() {
    cancelSchedule(readvertiseTimer)
    readvertiseTimer = null
    if (!server) {
      serviceReady = false
      connected = false
      connectedDeviceId = ''
      lastClientActivityMs = 0
      return
    }
    const old = server
    server = null
    serviceReady = false
    connected = false
    connectedDeviceId = ''
    lastClientActivityMs = 0
    try { old.stopAdvertising() } catch (_e) {}
    try { old.unsubscribeCharacteristicRead() } catch (_e) {}
    try { old.unsubscribeCharacteristicWrite() } catch (_e) {}
    try { old.unsubscribeConnectStateChange() } catch (_e) {}
    try { old.removeService(SERVICE_UUID) } catch (_e) {}
    try { old.close() } catch (_e) {}
  }

  function openNativeServer() {
    teardownNativeServer()
    lastOpenAttemptMs = clock()
    if (!ble || !ble.BLE || typeof ble.BLE.createGattServer !== 'function') {
      stage = 'unsupported'
      lastError = '当前固件未开放 @blueos.bluetooth.ble'
      emitState()
      return false
    }

    let created
    try {
      created = ble.BLE.createGattServer()
    } catch (err) {
      stage = 'create_failed'
      lastError = '创建 GATT 服务失败: ' + describeError(err)
      emitState()
      return false
    }
    if (!created) {
      stage = 'create_failed'
      lastError = '创建 GATT 服务返回空实例'
      emitState()
      return false
    }
    server = created

    const initialValue = toExactArrayBuffer(mailbox.readNextPacket())
    // Register strictly empty descriptors ([]) on MAILBOX_UUID: registering a 0x2902 CCCD without
    // descriptor read/write callbacks risks a native nullptr dereference in BlueOS C++ GATT bridge
    // when vivo Health / Android enumerates descriptors on an active link.
    const gattService = {
      serviceUuid: SERVICE_UUID,
      isPrimary: true,
      includeServices: [],
      characteristics: [
        {
          serviceUuid: SERVICE_UUID,
          characteristicUuid: MAILBOX_UUID,
          characteristicValue: initialValue,
          properties: MAILBOX_PROPERTIES.slice(),
          descriptors: []
        }
      ]
    }

    let added = false
    try {
      added = server.addService(gattService) !== false
    } catch (err) {
      stage = 'add_service_failed'
      lastError = '注册蓝牙服务失败: ' + describeError(err)
      teardownNativeServer()
      emitState()
      return false
    }
    if (!added) {
      stage = 'add_service_failed'
      lastError = '注册蓝牙服务返回失败，请检查手表蓝牙权限'
      teardownNativeServer()
      emitState()
      return false
    }

    try {
      server.subscribeCharacteristicRead({
        callback: function (req) {
          if (!server || !isMailboxGattRequest(req)) return
          if (!mailbox.isClosing()) {
            markConnected(req.deviceId || '')
          }
          const packet = mailbox.readNextPacket()
          try {
            server.sendResponse({
              deviceId: req.deviceId || connectedDeviceId || '',
              transId: typeof req.transId === 'number' ? req.transId : 0,
              status: 0,
              offset: typeof req.offset === 'number' ? req.offset : 0,
              value: toExactArrayBuffer(packet)
            })
          } catch (_e) {}
        },
        fail: function (_data, code) {
          lastError = '读回调订阅异常: ' + String(code)
          emitState()
        }
      })

      server.subscribeCharacteristicWrite({
        callback: function (req) {
          if (!server || !isMailboxGattRequest(req)) return
          // Hardware-verified rule: always reply to ATT write synchronously before parsing chunks.
          if (req.needRsp !== false) {
            try {
              server.sendResponse({
                deviceId: req.deviceId || connectedDeviceId || '',
                transId: typeof req.transId === 'number' ? req.transId : 0,
                status: 0,
                offset: typeof req.offset === 'number' ? req.offset : 0,
                value: new ArrayBuffer(0)
              })
            } catch (_e) {}
          }
          if (!req.value) return
          const outcome = mailbox.handleWrite(new Uint8Array(req.value))
          if (outcome.kind === 'invalid') return
          const promoted = !mailbox.isClosing() && markConnected(req.deviceId || '')
          if (!promoted && connected && outcome.kind === 'reset' && typeof hooks.onSessionReset === 'function') {
            hooks.onSessionReset()
          }
          if (outcome.kind === 'message' && typeof hooks.onMessage === 'function') {
            hooks.onMessage(outcome.text)
          } else if (outcome.kind === 'error' && typeof hooks.onProtocolError === 'function') {
            hooks.onProtocolError(outcome.reason)
          }
        },
        fail: function (_data, code) {
          lastError = '写回调订阅异常: ' + String(code)
          emitState()
        }
      })

      server.subscribeConnectStateChange({
        callback: function (evt) {
          const nextState = parseConnectionState(evt)
          const peer = (evt && typeof evt.deviceId === 'string') ? evt.deviceId : ''
          // Note: Do NOT promote connected=true on subscribeConnectStateChange(2) alone because
          // vivo Health connecting to system services on the shared watch stack can emit state=2
          // before Pocket Car Control attaches. Wait for actual MAILBOX_UUID read/write, and only
          // tear down on state=0 if peer matches connectedDeviceId (or connectedDeviceId is empty).
          if (nextState === 0 && connected) {
            if (!connectedDeviceId || !peer || connectedDeviceId.toLowerCase() === peer.toLowerCase()) {
              markDisconnected(true)
            }
          }
        },
        fail: function (_data, code) {
          lastError = '连接状态订阅异常: ' + String(code)
          emitState()
        }
      })
    } catch (err) {
      stage = 'subscribe_failed'
      lastError = '订阅蓝牙回调失败: ' + describeError(err)
      teardownNativeServer()
      emitState()
      return false
    }

    serviceReady = true
    stage = 'ready'
    lastError = ''
    requestAdvertising()
    return true
  }

  function scheduleWatchdog() {
    cancelSchedule(watchdogTimer)
    watchdogTimer = null
    if (!running) return
    watchdogTimer = schedule(function () {
      watchdogTimer = null
      if (!running) return
      const now = clock()
      const elapsedOpen = now - lastOpenAttemptMs
      const elapsedAdv = now - lastAdvertiseMs
      const silenceWindow = inBackground ? BACKGROUND_PEER_SILENCE_DISCONNECT_MS : PEER_SILENCE_DISCONNECT_MS
      if (!serviceReady && elapsedOpen >= REOPEN_AFTER_MS) {
        openNativeServer()
      } else if (connected && lastClientActivityMs > 0 && (now - lastClientActivityMs) >= silenceWindow) {
        markDisconnected(false)
        if (!inBackground) requestAdvertising()
      } else if (serviceReady && !connected && !inBackground && elapsedAdv >= READVERTISE_AFTER_MS) {
        requestAdvertising()
      }
      scheduleWatchdog()
    }, HEALTH_INTERVAL_MS)
  }

  function start() {
    inBackground = false
    mailbox.markClosing(false)
    if (running) {
      if (!serviceReady) openNativeServer()
      else if (!connected && (clock() - lastAdvertiseMs) >= READVERTISE_AFTER_MS) requestAdvertising()
      return serviceReady
    }
    running = true
    const ok = openNativeServer()
    scheduleWatchdog()
    return ok
  }

  function sendJson(obj) {
    if (!running) return 0
    const text = typeof obj === 'string' ? obj : JSON.stringify(obj)
    const id = mailbox.enqueue(text)
    emitState()
    return id
  }

  function prepareExit() {
    inBackground = true
    mailbox.markClosing(false)
    if (!connected && serviceReady) {
      stage = 'standby'
    }
    emitState()
  }

  function resumeForeground() {
    const wasInBackground = inBackground
    inBackground = false
    mailbox.markClosing(false)
    if (!running) return start()
    if (!serviceReady) return openNativeServer()
    if (connected) {
      lastClientActivityMs = clock()
      emitState()
      return true
    }
    // Avoid firing startAdvertising twice in the same millisecond during onInit() + onShow() mount.
    if (wasInBackground || lastAdvertiseMs === 0 || (clock() - lastAdvertiseMs) >= READVERTISE_AFTER_MS) {
      requestAdvertising()
    }
    return true
  }

  function close() {
    running = false
    inBackground = false
    cancelSchedule(watchdogTimer)
    watchdogTimer = null
    mailbox.clearAll()
    teardownNativeServer()
    stage = 'stopped'
    emitState()
  }

  return {
    start,
    sendJson,
    prepareExit,
    resumeForeground,
    close,
    isConnected: function () { return connected },
    isServiceReady: function () { return serviceReady },
    isInBackground: function () { return inBackground },
    stage: function () { return stage },
    lastError: function () { return lastError }
  }
}
