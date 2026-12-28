import { MAILBOX_UUID, SERVICE_UUID, createWatchMailbox } from './frames.mjs'

export const HEALTH_INTERVAL_MS = 5000
export const READVERTISE_AFTER_MS = 30000
export const REOPEN_AFTER_MS = 25000
export const DISCONNECT_READVERTISE_MS = 400
export const MANUAL_PULSE_COOLDOWN_MS = 2500
export const RESUME_STALE_SESSION_MS = 10000
export const PEER_SILENCE_DISCONNECT_MS = 35000
export const BACKGROUND_PEER_SILENCE_DISCONNECT_MS = 180000

// PROPERTY_NOTIFY = 3, PROPERTY_READ = 4, PROPERTY_WRITE = 5 in BlueOS @blueos.bluetooth.ble
export const MAILBOX_PROPERTIES = [4, 5]
export const MAILBOX_NOTIFY_PROPERTIES = [3, 4, 5]
export const CCCD_UUID = '00002902-0000-1000-8000-00805f9b34fb'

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
  const enableNotify = !!cfg.enableNotify
  const allowDynamicMtu = cfg.allowDynamicMtu === true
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
  let serverEpoch = 0
  let serviceReady = false
  let connected = false
  let inBackground = false
  let connectedDeviceId = ''
  let notifySubscribed = false
  let cccdValue = new Uint8Array([0x00, 0x00])
  let lastOpenAttemptMs = 0
  let lastAdvertiseMs = 0
  let advertisingStarted = false
  let lastClientActivityMs = 0
  let watchdogTimer = null
  let readvertiseTimer = null
  let deliveryTimer = null
  let resetPending = false
  const pendingDeliveries = []
  let stage = 'stopped'
  let lastError = ''
  let firstReadPending = true

  // Fixed, local milestones only. Do not include device IDs, payloads or native exceptions.
  function trace(line) {
    if (typeof hooks.onDiagnostic === 'function') {
      try { hooks.onDiagnostic(line) } catch (_e) {}
    }
  }

  function clearPendingDeliveries() {
    cancelSchedule(deliveryTimer)
    deliveryTimer = null
    pendingDeliveries.length = 0
    resetPending = false
  }

  function flushDeliveries() {
    deliveryTimer = null
    while (pendingDeliveries.length > 0) {
      if (!running || !connected) {
        pendingDeliveries.length = 0
        return
      }
      const task = pendingDeliveries.shift()
      try { task() } catch (_e) {}
    }
  }

  function enqueueDelivery(fn) {
    pendingDeliveries.push(fn)
    if (deliveryTimer === null) {
      deliveryTimer = schedule(flushDeliveries, 0)
    }
  }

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
      advertisingStarted = true
      stage = 'advertising'
      lastAdvertiseMs = clock()
      lastError = ''
    } catch (err) {
      lastError = '广播请求异常: ' + describeError(err)
      trace('蓝牙广播请求失败')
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
    firstReadPending = true
    connected = false
    connectedDeviceId = ''
    notifySubscribed = false
    cccdValue = new Uint8Array([0x00, 0x00])
    lastClientActivityMs = 0
    clearPendingDeliveries()
    mailbox.clearAll()
    mailbox.setStandby(inBackground)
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
    serverEpoch++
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
    if (advertisingStarted) {
      advertisingStarted = false
      try { old.stopAdvertising() } catch (_e) {}
    }
    try { old.unsubscribeCharacteristicRead() } catch (_e) {}
    try { old.unsubscribeCharacteristicWrite() } catch (_e) {}
    if (enableNotify) {
      try { if (typeof old.unsubscribeDescriptorRead === 'function') old.unsubscribeDescriptorRead() } catch (_e) {}
      try { if (typeof old.unsubscribeDescriptorWrite === 'function') old.unsubscribeDescriptorWrite() } catch (_e) {}
    }
    try { old.unsubscribeConnectStateChange() } catch (_e) {}
    try { old.removeService(SERVICE_UUID) } catch (_e) {}
    try { old.close() } catch (_e) {}
  }

  function openNativeServer() {
    teardownNativeServer()
    firstReadPending = true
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

    // The native bridge may reuse a server object. Its previous callbacks must never
    // respond on, disconnect, or invalidate a later registration.
    const epoch = serverEpoch
    function isCurrent() {
      return running && serverEpoch === epoch && server === created
    }

    function failMailbox(reason, detail, reopen) {
      if (!isCurrent()) return
      if (reopen) {
        const failedEpoch = ++serverEpoch
        serviceReady = false
        lastOpenAttemptMs = clock()
        // Leave the native callback before removing the service. The existing watchdog
        // owns the retry, and a foreground reopen or close supersedes this teardown.
        schedule(function () {
          if (serverEpoch === failedEpoch) teardownNativeServer()
        }, 0)
      }
      markDisconnected(false)
      stage = reason
      lastError = detail
      emitState()
    }

    function respond(req, value) {
      try {
        return created.sendResponse({
          deviceId: req.deviceId || connectedDeviceId || '',
          transId: typeof req.transId === 'number' ? req.transId : 0,
          status: 0,
          offset: typeof req.offset === 'number' ? req.offset : 0,
          value
        }) !== false
      } catch (_e) {
        return false
      }
    }

    // A successful RESET write between two failed reads is not proof the read path works.
    let failedRead = false
    let failedWrite = false

    const initialValue = toExactArrayBuffer(mailbox.readNextPacket())
    // Register strictly empty descriptors ([]) on MAILBOX_UUID: registering a 0x2902 CCCD without
    // descriptor read/write callbacks risks a native nullptr dereference in BlueOS C++ GATT bridge
    // when vivo Health / Android enumerates descriptors on an active link.
    const descriptors = enableNotify
      ? [
          {
            serviceUuid: SERVICE_UUID,
            characteristicUuid: MAILBOX_UUID,
            descriptorUuid: CCCD_UUID,
            descriptorValue: toExactArrayBuffer(cccdValue)
          }
        ]
      : []
    const gattService = {
      serviceUuid: SERVICE_UUID,
      isPrimary: true,
      includeServices: [],
      characteristics: [
        {
          serviceUuid: SERVICE_UUID,
          characteristicUuid: MAILBOX_UUID,
          characteristicValue: initialValue,
          properties: (enableNotify ? MAILBOX_NOTIFY_PROPERTIES : MAILBOX_PROPERTIES).slice(),
          descriptors: descriptors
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
          if (!isCurrent() || !isMailboxGattRequest(req)) return
          if (!mailbox.isClosing()) {
            markConnected(req.deviceId || '')
          }
          let packet = mailbox.readNextPacket()
          let sent = respond(req, toExactArrayBuffer(packet))
          if (!sent && packet && packet.byteLength > 20 && typeof mailbox.downgradeToLegacyAtt === 'function') {
            packet = mailbox.downgradeToLegacyAtt()
            sent = respond(req, toExactArrayBuffer(packet))
          }
          if (!sent) {
            trace('蓝牙读取应答失败')
            failMailbox('read_response_failed', '蓝牙读取应答失败', failedRead)
          } else if (firstReadPending) {
            firstReadPending = false
            trace('已提交首读应答')
          }
          failedRead = !sent
        },
        fail: function (_data, code) {
          if (!isCurrent()) return
          trace('蓝牙读回调订阅失败')
          failMailbox('subscribe_failed', '读回调订阅异常: ' + String(code), true)
        }
      })
      if (!isCurrent()) return false

      server.subscribeCharacteristicWrite({
        callback: function (req) {
          if (!isCurrent() || !isMailboxGattRequest(req)) return
          // Hardware-verified rule: always reply to ATT write synchronously before parsing chunks.
          if (req.needRsp !== false) {
            if (!respond(req, new ArrayBuffer(0))) {
              trace('蓝牙写入应答失败')
              failMailbox('write_response_failed', '蓝牙写入应答失败', failedWrite)
              failedWrite = true
              return
            }
            failedWrite = false
          }
          if (!req.value) return
          const rawBytes = new Uint8Array(req.value)
          // BlueOS C++ GattServer.sendResponse returns undefined without error when native fixed 20B
          // characteristic buffers drop or overflow >20B ATT responses (vivo WATCH 5 / GT2). Keep watch
          // responses strictly <= 20B unless allowDynamicMtu is explicitly opted into.
          const writeBytes = (!allowDynamicMtu && rawBytes.length === 4 && rawBytes[0] === 0xb4)
            ? new Uint8Array([rawBytes[0], rawBytes[1], 0x00, rawBytes[3]])
            : rawBytes
          const outcome = mailbox.handleWrite(writeBytes)
          if (outcome.kind === 'invalid') return
          if (outcome.kind === 'reset') {
            // A shared ACL can outlive several failed phone sessions. Drop their unacknowledged
            // requests and deferred replies before markConnected can enqueue a fresh HELLO.
            clearPendingDeliveries()
            mailbox.discardOutbound()
            firstReadPending = true
            trace('收到手机重置')
          }
          const promoted = !mailbox.isClosing() && markConnected(req.deviceId || '')
          // Offload JSON parsing, Flash storage writes, and UI re-renders out of the native
          // BlueOS C++ GATT write callback stack so heavy JS work cannot trip the BLE watchdog.
          if (!promoted && connected && outcome.kind === 'reset' && typeof hooks.onSessionReset === 'function') {
            resetPending = true
            enqueueDelivery(function () {
              resetPending = false
              hooks.onSessionReset()
            })
          }
          if (outcome.kind === 'message' && typeof hooks.onMessage === 'function') {
            const text = outcome.text
            enqueueDelivery(function () { hooks.onMessage(text) })
          } else if (outcome.kind === 'error' && typeof hooks.onProtocolError === 'function') {
            const reason = outcome.reason
            enqueueDelivery(function () { hooks.onProtocolError(reason) })
          }
        },
        fail: function (_data, code) {
          if (!isCurrent()) return
          trace('蓝牙写回调订阅失败')
          failMailbox('subscribe_failed', '写回调订阅异常: ' + String(code), true)
        }
      })
      if (!isCurrent()) return false

      if (enableNotify && typeof server.subscribeDescriptorRead === 'function' && typeof server.subscribeDescriptorWrite === 'function') {
        server.subscribeDescriptorRead({
          callback: function (req) {
            // Strict MAILBOX_UUID filter so vivo Health's system descriptors are never hijacked
            if (!isCurrent() || !isMailboxGattRequest(req)) return
            try {
              server.sendResponse({
                deviceId: req.deviceId || connectedDeviceId || '',
                transId: typeof req.transId === 'number' ? req.transId : 0,
                status: 0,
                offset: typeof req.offset === 'number' ? req.offset : 0,
                value: toExactArrayBuffer(cccdValue)
              })
            } catch (_e) {}
          },
          fail: function () {}
        })
        server.subscribeDescriptorWrite({
          callback: function (req) {
            if (!isCurrent() || !isMailboxGattRequest(req)) return
            if (req.value) {
              const incoming = new Uint8Array(req.value)
              if (incoming.length >= 1) {
                cccdValue = new Uint8Array([incoming[0], incoming.length >= 2 ? incoming[1] : 0x00])
                notifySubscribed = (incoming[0] & 0x03) !== 0
              }
            }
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
          },
          fail: function () {}
        })
      }

      server.subscribeConnectStateChange({
        callback: function (evt) {
          if (!isCurrent()) return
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
          if (!isCurrent()) return
          lastError = '连接状态订阅异常: ' + String(code)
          emitState()
        }
      })
    } catch (err) {
      stage = 'subscribe_failed'
      trace('蓝牙回调订阅失败')
      lastError = '订阅蓝牙回调失败: ' + describeError(err)
      teardownNativeServer()
      emitState()
      return false
    }

    if (!isCurrent()) return false
    serviceReady = true
    stage = 'ready'
    lastError = ''
    trace('蓝牙服务已就绪')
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
      if (!serviceReady && !inBackground && elapsedOpen >= REOPEN_AFTER_MS) {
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
    mailbox.setStandby(false)
    if (running) {
      scheduleWatchdog()
      if (!serviceReady) openNativeServer()
      else if (!connected && (clock() - lastAdvertiseMs) >= READVERTISE_AFTER_MS) requestAdvertising()
      return serviceReady
    }
    running = true
    const ok = openNativeServer()
    scheduleWatchdog()
    return ok
  }

  function pushMailboxNotificationIfSubscribed() {
    if (!enableNotify || !notifySubscribed || !connected || !server || !connectedDeviceId) return false
    if (typeof server.notifyCharacteristicChanged !== 'function') return false
    try {
      const packet = mailbox.readNextPacket()
      return server.notifyCharacteristicChanged(connectedDeviceId, {
        serviceUuid: SERVICE_UUID,
        characteristicUuid: MAILBOX_UUID,
        characteristicValue: toExactArrayBuffer(packet),
        confirm: false
      }) !== false
    } catch (_e) {
      notifySubscribed = false
      return false
    }
  }

  function sendJson(obj) {
    if (!running || resetPending) return 0
    const text = typeof obj === 'string' ? obj : JSON.stringify(obj)
    const id = mailbox.enqueue(text)
    pushMailboxNotificationIfSubscribed()
    emitState()
    return id
  }

  function prepareExit() {
    inBackground = true
    mailbox.markClosing(false)
    mailbox.setStandby(true)
    if (!connected && serviceReady) {
      stage = 'standby'
    }
    emitState()
  }

  function resumeForeground() {
    const wasInBackground = inBackground
    inBackground = false
    mailbox.markClosing(false)
    mailbox.setStandby(false)
    if (!running) return start()
    // Re-arm watchdog unconditionally on screen wake in case BlueOS suspended JS timers during sleep.
    scheduleWatchdog()
    if (!serviceReady) return openNativeServer()
    if (connected) {
      const silentMs = lastClientActivityMs > 0 ? (clock() - lastClientActivityMs) : 0
      if (wasInBackground && silentMs >= RESUME_STALE_SESSION_MS) {
        // When vivo Health holds the physical BLE ACL link open, subscribeConnectStateChange(0)
        // never fires when Pocket Car Control detaches during screen-off. Do not refresh
        // lastClientActivityMs on a dead session; clear it immediately and broadcast wakeup adv.
        markDisconnected(false)
        requestAdvertising()
        return true
      }
      emitState()
      return true
    }
    // Avoid firing startAdvertising twice in the same millisecond during onInit() + onShow() mount.
    if (wasInBackground || lastAdvertiseMs === 0 || (clock() - lastAdvertiseMs) >= READVERTISE_AFTER_MS) {
      requestAdvertising()
    }
    return true
  }

  function notifyRequestTimeout(timeoutWindowMs) {
    if (!running || !serviceReady || !connected) return false
    const threshold = typeof timeoutWindowMs === 'number' && timeoutWindowMs > 0
      ? Math.min(RESUME_STALE_SESSION_MS, Math.max(4000, timeoutWindowMs - 500))
      : 4500
    const silentMs = lastClientActivityMs > 0 ? (clock() - lastClientActivityMs) : threshold
    if (silentMs < threshold) return false
    markDisconnected(false)
    if (!inBackground) requestAdvertising()
    return true
  }

  function pulseReconnect() {
    inBackground = false
    mailbox.markClosing(false)
    mailbox.setStandby(false)
    if (!running) return start()
    scheduleWatchdog()
    if (!serviceReady) return openNativeServer()
    if (connected) {
      const silentMs = lastClientActivityMs > 0 ? (clock() - lastClientActivityMs) : 0
      if (silentMs >= RESUME_STALE_SESSION_MS) {
        markDisconnected(false)
        requestAdvertising()
        return true
      }
      emitState()
      return false
    }
    if (lastAdvertiseMs === 0 || (clock() - lastAdvertiseMs) >= MANUAL_PULSE_COOLDOWN_MS) {
      requestAdvertising()
      return true
    }
    return false
  }

  function close() {
    running = false
    inBackground = false
    cancelSchedule(watchdogTimer)
    watchdogTimer = null
    clearPendingDeliveries()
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
    pulseReconnect,
    notifyRequestTimeout,
    close,
    isConnected: function () { return connected },
    isServiceReady: function () { return serviceReady },
    isNotifySubscribed: function () { return notifySubscribed },
    sessionMaxAttBytes: function () { return mailbox.maxAttBytes() },
    isInBackground: function () { return inBackground },
    stage: function () { return stage },
    lastError: function () { return lastError }
  }
}

export function createAppBleHost(options) {
  const cfg = options || {}
  const serverFactory = typeof cfg.createServer === 'function' ? cfg.createServer : createBleMailboxServer
  let activeHooks = null
  let sharedServer = null

  function ensureServer() {
    if (!sharedServer) {
      sharedServer = serverFactory({
        ble: cfg.ble,
        schedule: cfg.schedule,
        cancelSchedule: cfg.cancelSchedule,
        now: cfg.now,
        maxQueue: cfg.maxQueue,
        hooks: {
          onMessage: function (text) {
            if (activeHooks && typeof activeHooks.onMessage === 'function') {
              activeHooks.onMessage(text)
            }
          },
          onConnectionChange: function (isOnline) {
            if (activeHooks && typeof activeHooks.onConnectionChange === 'function') {
              activeHooks.onConnectionChange(isOnline)
            }
          },
          onSessionReset: function () {
            if (activeHooks && typeof activeHooks.onSessionReset === 'function') {
              activeHooks.onSessionReset()
            }
          },
          onState: function (state) {
            if (activeHooks && typeof activeHooks.onState === 'function') {
              activeHooks.onState(state)
            }
          },
          onProtocolError: function (reason) {
            if (activeHooks && typeof activeHooks.onProtocolError === 'function') {
              activeHooks.onProtocolError(reason)
            }
          }
        }
      })
    }
    return sharedServer
  }

  function boot() {
    return ensureServer().start()
  }

  function attachPageSession(pageHooks) {
    const server = ensureServer()
    activeHooks = pageHooks || null
    server.start()
    return {
      start: function () { return server.start() },
      sendJson: function (obj) { return server.sendJson(obj) },
      prepareExit: function () { return server.prepareExit() },
      resumeForeground: function () { return server.resumeForeground() },
      pulseReconnect: function () {
        return typeof server.pulseReconnect === 'function' ? server.pulseReconnect() : server.resumeForeground()
      },
      notifyRequestTimeout: function (ms) { return server.notifyRequestTimeout(ms) },
      // Page unmount detaches UI callbacks and shifts GATT mailbox into background standby
      // without tearing down the app-level GattServer declared under config.background.features.
      close: function () {
        if (activeHooks === pageHooks) {
          activeHooks = null
        }
        server.prepareExit()
      },
      isConnected: function () { return server.isConnected() },
      isServiceReady: function () { return server.isServiceReady() },
      isInBackground: function () { return server.isInBackground() },
      stage: function () { return server.stage() },
      lastError: function () { return server.lastError() }
    }
  }

  function shutdown() {
    activeHooks = null
    if (sharedServer) {
      sharedServer.close()
      sharedServer = null
    }
  }

  return {
    boot: boot,
    attachPageSession: attachPageSession,
    shutdown: shutdown,
    hasServer: function () { return sharedServer !== null }
  }
}
