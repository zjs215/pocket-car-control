// HarmonyOS NEXT Stage Wearable platform controller over the shared BandMessage v1 session state machine
// (`wear-session-core.js`) for HUAWEI WATCH 5 / 6+ / WATCH Ultimate 2.
//
// Adds Stage @kit.WearEngine P2P lifecycle, 4-car LRU real cutout image cache (`file://.../pcc_car_<hash>.png`),
// 2-theme LRU online wallpaper cache + `themeSync` reporting, Form Kit wrist card snapshot sync (`FormCardSink`),
// Digital Crown scrolling/page-turn helpers, Smart Gesture double-pinch confirm handler, and cold-start cache restore.

import {
  CLASSIC_THEME,
  THEME_SCENES,
  carImageFileName,
  describeThemeSummary,
  groupSlotRows,
  readOnlineTheme,
  readThemeConfig,
  resolveActionIcon,
  resolveConfirmIcon,
  resolveMotionDot,
  resolveThemeArt,
  resolveThemeVariant,
  validThemeToken
} from './appearance.js'
import { PROTOCOL_VERSION, createWearGarageSession } from './wear-session-core.js'

export const SNAPSHOT_STORAGE_KEY = 'pcc.hw.stage.snapshot.v1'
export const PREFS_STORAGE_KEY = 'pcc.hw.stage.prefs.v1'
export const FORM_CARD_STORAGE_KEY = 'pcc.hw.stage.card.v1'
export const STATUS_POLL_MS = 30000
export const POST_EXECUTE_SYNC_MS = 1500
export const TOAST_DURATION_MS = 2800
export const MAX_CACHED_CAR_IMAGES = 4
export const MAX_CACHED_ONLINE_THEMES = 2

export function createGarageController(options) {
  const cfg = options || {}
  const transport = cfg.transport || null
  const storage = cfg.storage || null
  const fileStore = cfg.fileStore || null
  const formCardSink = cfg.formCardSink || null
  const schedule = cfg.schedule || function (fn, ms) {
    return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null
  }
  const cancelSchedule = cfg.cancelSchedule || function (handle) {
    if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
  }
  const clock = cfg.now || function () { return Date.now() }
  const nowDateFn = cfg.nowDate || function () { return new Date(clock()) }
  const appVersion = typeof cfg.appVersion === 'string' ? cfg.appVersion.trim() : '0.1.0'
  const appVersionCode = typeof cfg.appVersionCode === 'number' && cfg.appVersionCode > 0
    ? Math.floor(cfg.appVersionCode)
    : 0
  const versionText = appVersion
    ? ('腕上车控 ' + appVersion + (appVersionCode > 0 ? '（#' + appVersionCode + '）' : '') + ' · 鸿蒙 Stage')
    : '腕上车控 · 鸿蒙 Stage'

  let isRound = cfg.deviceType !== 'watch-square'
  let p2pConnected = false
  let prefsLoaded = false
  let snapshotLoaded = false
  let lastSavedPrefsJson = ''
  let lastSavedSnapshotJson = ''
  let lastCardSummaryJson = ''
  let assetSeq = 0
  let crownDegreeAccumulator = 0

  // 4-car LRU: [{ hash, fileName, uri }]
  let carImageLru = []
  let activeCarHash = ''
  let activeCarUri = ''
  let carDisabledByWire = false
  let requestedCarHash = ''

  // 2-theme LRU: [{ key: id + '@' + version, id, version, dayUri, nightUri }]
  let onlineThemeLru = []
  let activeOnlineOffer = null
  let requestedThemeKeys = {}

  const diagnostics = []

  const view = {
    isRound: isRound,
    lite: false,
    useTwoPage: false,
    watchPage: 0,
    themeArt: '',
    themeDay: false,
    themeIconDir: 'icons/night/',
    themeSummary: '跟随手机 · 经典',
    followPhoneTheme: true,
    activeThemeId: 'classic',
    activeThemeMode: 'schedule',
    activeThemeVariant: 'night',
    themeScenes: THEME_SCENES.map(function (item) {
      return { id: item[0], name: item[1] }
    }),
    carImage: '',
    roundCarImage: '',
    showCarImage: false,
    showTitle: true,
    showSettings: true,
    textScale: 'M',
    vehicleId: '',
    vehicleType: 'car',
    vehicleGuard: '',
    vehicles: [],
    canSwitchVehicles: false,
    vehicleName: '我的座驾',
    vehicleTitleDisplay: '我的座驾',
    vehicleSwitchSummary: '我的座驾',
    vehiclePickerOpen: false,
    switchingVehicleId: '',
    connectionText: '等待连接',
    connectionOnline: false,
    heroValue: '—',
    heroUnit: '',
    heroCompact: false,
    motion: '',
    motionDisplay: '',
    motionDotColor: '#8999a6',
    photoMotionDotColor: '#8999a6',
    energyItems: [],
    updatedText: '点此连接刷新',
    isCached: false,
    refreshing: false,
    slots: [],
    slotRows: [],
    hasVehicleData: false,
    canOpenPhoneSetup: false,
    needsSetupCard: true,
    emptyText: '请在手机「口袋车控」连接华为手表',
    emptySubText: '打开手机「口袋车控」与华为运动健康后点此刷新',
    setupTitle: '待连接手机端',
    setupHint: '请在手机「口袋车控 → 穿戴设备」选择华为手表并完成授权',
    setupActionLabel: '刷新连接状态',
    holdingAction: '',
    holdProgress: 0,
    confirmVisible: false,
    confirmAction: '',
    confirmActionLabel: '',
    confirmIcon: 'icons/night/settings.png',
    confirmToken: '',
    confirmTitle: '',
    confirmBody: '',
    waitingUnlockCancelable: false,
    executing: false,
    toastText: '',
    settingsOpen: false,
    themeEditorOpen: false,
    hapticsEnabled: true,
    longPressEnabled: false,
    fingerprintMode: transport && typeof transport.fingerprintMode === 'function'
      ? transport.fingerprintMode()
      : 'auto',
    fingerprintLabel: transport && typeof transport.activeFingerprintLabel === 'function'
      ? transport.activeFingerprintLabel()
      : '自动 · 安卓 v3 (CC0C3A4B…)',
    versionText: versionText,
    diagnosticLines: []
  }

  function recordDiagnostic(line) {
    if (!line) return
    const date = nowDateFn()
    const hh = date.getHours() < 10 ? '0' + date.getHours() : String(date.getHours())
    const mm = date.getMinutes() < 10 ? '0' + date.getMinutes() : String(date.getMinutes())
    const ss = date.getSeconds() < 10 ? '0' + date.getSeconds() : String(date.getSeconds())
    const entry = hh + ':' + mm + ':' + ss + ' ' + line
    if (diagnostics.length > 0 && diagnostics[0].slice(9) === line) {
      diagnostics[0] = entry
    } else {
      diagnostics.unshift(entry)
      if (diagnostics.length > 8) diagnostics.length = 8
    }
    view.diagnosticLines = diagnostics.slice()
  }

  function safeUnlink(uri) {
    if (!uri || !fileStore || typeof fileStore.unlink !== 'function') return
    try {
      fileStore.unlink(uri)
    } catch (_e) {}
  }

  function findCarCacheEntry(hash) {
    for (let i = 0; i < carImageLru.length; i++) {
      if (carImageLru[i].hash === hash) return carImageLru[i]
    }
    return null
  }

  function rememberCarImageFile(hash, fileName, uri) {
    const filtered = []
    for (let i = 0; i < carImageLru.length; i++) {
      if (carImageLru[i].hash !== hash) filtered.push(carImageLru[i])
    }
    filtered.push({ hash: hash, fileName: fileName, uri: uri })
    while (filtered.length > MAX_CACHED_CAR_IMAGES) {
      const evicted = filtered.shift()
      if (evicted && evicted.uri) safeUnlink(evicted.uri)
    }
    carImageLru = filtered
  }

  function findOnlineThemeEntry(online) {
    if (!online) return null
    const key = online.id + '@' + String(online.version)
    for (let i = 0; i < onlineThemeLru.length; i++) {
      if (onlineThemeLru[i].key === key) return onlineThemeLru[i]
    }
    return null
  }

  function rememberOnlineThemeFile(id, version, phase, uri) {
    const key = id + '@' + String(version)
    let target = null
    const filtered = []
    for (let i = 0; i < onlineThemeLru.length; i++) {
      if (onlineThemeLru[i].key === key) {
        target = onlineThemeLru[i]
      } else {
        filtered.push(onlineThemeLru[i])
      }
    }
    if (!target) {
      target = { key: key, id: id, version: version, dayUri: '', nightUri: '' }
    }
    if (phase === 'day') target.dayUri = uri
    else target.nightUri = uri
    filtered.push(target)
    while (filtered.length > MAX_CACHED_ONLINE_THEMES) {
      const evicted = filtered.shift()
      if (evicted) {
        if (evicted.dayUri) safeUnlink(evicted.dayUri)
        if (evicted.nightUri) safeUnlink(evicted.nightUri)
      }
    }
    onlineThemeLru = filtered
  }

  function resolveCachedOnlineUri(online, variant) {
    const entry = findOnlineThemeEntry(online)
    if (!entry) return ''
    return variant === 'day' ? (entry.dayUri || entry.nightUri) : (entry.nightUri || entry.dayUri)
  }

  function isOnlineThemeFullyCached(online) {
    const entry = findOnlineThemeEntry(online)
    return !!(entry && entry.dayUri && entry.nightUri)
  }

  function computeThemeSyncReport() {
    if (!activeOnlineOffer || !validThemeToken(activeOnlineOffer.token)) return null
    if (!view.followPhoneTheme) return [activeOnlineOffer.token, 'local']
    if (activeOnlineOffer.failed) return [activeOnlineOffer.token, 'failed']
    if (isOnlineThemeFullyCached(activeOnlineOffer.online)) {
      return [activeOnlineOffer.token, 'applied']
    }
    return [activeOnlineOffer.token, 'syncing']
  }

  function buildFormCardSummary() {
    const motionText = (view.motionDisplay || view.motion || '').trim()
    return {
      vehicleName: view.vehicleTitleDisplay || view.vehicleName || '我的座驾',
      heroValue: view.heroValue || '—',
      heroUnit: view.heroUnit || '',
      motionText: motionText || (view.hasVehicleData ? '车况已同步' : '点此连接手机'),
      motionDotColor: view.motionDotColor || '#8999a6',
      updatedText: view.updatedText || '',
      hasVehicleData: !!view.hasVehicleData
    }
  }

  function publishFormCardSummaryIfChanged() {
    const summary = buildFormCardSummary()
    const encoded = JSON.stringify(summary)
    if (encoded === lastCardSummaryJson) return
    lastCardSummaryJson = encoded
    if (storage && typeof storage.set === 'function') {
      try { storage.set(FORM_CARD_STORAGE_KEY, encoded) } catch (_e) {}
    }
    if (formCardSink && typeof formCardSink.publishCardSnapshot === 'function') {
      try { formCardSink.publishCardSnapshot(summary) } catch (_e) {}
    }
  }

  function forwardRender(renderedView) {
    publishFormCardSummaryIfChanged()
    if (typeof cfg.onRender === 'function') {
      cfg.onRender(renderedView)
    }
  }

  const session = createWearGarageSession({
    view: view,
    lite: false,
    classicTheme: CLASSIC_THEME,
    readThemeConfig: readThemeConfig,
    groupSlotRows: groupSlotRows,
    resolveActionIcon: resolveActionIcon,
    resolveConfirmIcon: resolveConfirmIcon,
    haptics: cfg.haptics || null,
    brightness: cfg.brightness || null,
    onRender: forwardRender,
    schedule: schedule,
    cancelSchedule: cancelSchedule,
    now: clock,
    appVersion: appVersion,
    alwaysSendBandApp: true,
    helloTimeoutMs: 5500,
    emitConnectingBeforeHello: false,
    statusPollMs: STATUS_POLL_MS,
    postExecuteSyncMs: POST_EXECUTE_SYNC_MS,
    toastDurationMs: TOAST_DURATION_MS,
    offlineEmptyText: '请在手机「穿戴设备」连接华为手表',
    notConnectedToast: '请先在手机连接华为手表',
    disconnectedConfirmToast: '手表通信已断开，操作已取消',
    confirmDefaultBody: function () {
      return '可在手机「车控授权 → 授权确认」关闭二次确认（支持双指捏合确认）'
    },
    isTransportOnline: function () {
      return !!(transport && p2pConnected)
    },
    sendWirePayload: function (payload) {
      if (!transport) return
      if (payload && payload.type === 'status') {
        const report = computeThemeSyncReport()
        if (report) {
          payload.themeSync = report
        }
      }
      transport.sendJson(payload)
    },
    onRequestTimeout: function (effectiveTimeout) {
      return !!(transport && typeof transport.notifyRequestTimeout === 'function'
        && transport.notifyRequestTimeout(effectiveTimeout))
    },
    onHandshakeResult: function (ok, bName) {
      recordDiagnostic(ok ? ('已连接手机' + (bName ? ' · ' + bName : '')) : '协议版本不匹配')
    },
    refreshPlatformAppearance: function (ctx) {
      const variant = resolveThemeVariant(ctx.activeTheme, nowDateFn())
      const art = resolveThemeArt(ctx.activeTheme, variant, isRound, resolveCachedOnlineUri)
      const isDay = !!art && variant === 'day'
      view.isRound = isRound
      view.themeArt = art
      view.themeDay = isDay
      view.themeIconDir = isDay ? 'icons/day/' : 'icons/night/'
      view.themeSummary = describeThemeSummary(ctx.followPhoneTheme, ctx.activeTheme, variant)
      const showCar = !carDisabledByWire && !!activeCarUri
      view.carImage = showCar ? activeCarUri : ''
      view.roundCarImage = showCar ? activeCarUri : ''
      view.showCarImage = showCar
      const effectiveMotion = view.motionDisplay || view.motion
      view.motionDotColor = resolveMotionDot(effectiveMotion, isDay)
      view.photoMotionDotColor = resolveMotionDot(effectiveMotion, false)
      view.heroCompact = view.heroValue.length >= 4
      if (transport && typeof transport.fingerprintMode === 'function') {
        view.fingerprintMode = transport.fingerprintMode()
        view.fingerprintLabel = transport.activeFingerprintLabel()
      }
    },
    cloneExtraViewArrays: function (snapshot) {
      snapshot.diagnosticLines = view.diagnosticLines
    },
    onSavePrefs: function (basePrefs) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        const record = JSON.stringify(Object.assign({}, basePrefs, {
          fingerprintMode: transport && typeof transport.fingerprintMode === 'function'
            ? transport.fingerprintMode()
            : 'auto',
          customFingerprint: transport && typeof transport.customFingerprint === 'function'
            ? transport.customFingerprint()
            : '',
          carImageLru: carImageLru,
          onlineThemeLru: onlineThemeLru
        }))
        if (record === lastSavedPrefsJson) return
        lastSavedPrefsJson = record
        storage.set(PREFS_STORAGE_KEY, record)
      } catch (_e) {}
    },
    onSaveSnapshot: function (snapshotObj) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        const record = JSON.stringify(Object.assign({}, snapshotObj, {
          carImageHash: activeCarHash,
          carImageUri: activeCarUri
        }))
        if (record === lastSavedSnapshotJson) return
        lastSavedSnapshotJson = record
        storage.set(SNAPSHOT_STORAGE_KEY, record)
      } catch (_e) {}
    }
  })

  function requestCarImageIfNeeded(hash) {
    if (!p2pConnected || !transport || !hash || !carImageFileName(hash)) return
    const cached = findCarCacheEntry(hash)
    if (cached) {
      activeCarHash = hash
      activeCarUri = cached.uri
      requestedCarHash = ''
      rememberCarImageFile(cached.hash, cached.fileName, cached.uri)
      return
    }
    activeCarHash = hash
    activeCarUri = ''
    if (requestedCarHash === hash) return
    requestedCarHash = hash
    assetSeq += 1
    transport.sendJson({
      v: PROTOCOL_VERSION,
      id: 'car_' + String(assetSeq),
      type: 'car_image',
      hash: hash,
      index: 0
    })
  }

  function requestOnlineThemeAssetsIfNeeded(online) {
    if (!p2pConnected || !transport || !online || !view.followPhoneTheme) return
    const entry = findOnlineThemeEntry(online)
    const phases = ['day', 'night']
    for (let i = 0; i < phases.length; i++) {
      const phase = phases[i]
      const hasPhase = entry && (phase === 'day' ? !!entry.dayUri : !!entry.nightUri)
      const reqKey = online.id + '@' + String(online.version) + ':' + phase
      if (!hasPhase && !requestedThemeKeys[reqKey]) {
        requestedThemeKeys[reqKey] = true
        assetSeq += 1
        transport.sendJson({
          v: PROTOCOL_VERSION,
          id: 'thm_' + String(assetSeq),
          type: 'theme_asset',
          themeId: online.id,
          version: online.version,
          role: 'vela-' + phase,
          index: 0
        })
      }
    }
  }

  function inspectInboundAssets(msg) {
    if (!msg || typeof msg !== 'object') return false
    if (msg.type === 'car_image_reply') {
      if (msg.total === 0 || msg.fileTransfer === false) {
        if (msg.hash === requestedCarHash) requestedCarHash = ''
      }
      return true
    }
    if (msg.type === 'theme_asset_reply') {
      if (msg.total === 0 || msg.fileTransfer === false) {
        if (activeOnlineOffer) {
          activeOnlineOffer.failed = true
          session.emit()
        }
      }
      return true
    }
    if (msg.theme && typeof msg.theme === 'object') {
      const online = readOnlineTheme(msg.theme.online)
      const token = validThemeToken(msg.theme.syncToken)
        ? msg.theme.syncToken
        : (validThemeToken(msg.theme.followToken) ? msg.theme.followToken : '')
      if (online) {
        const prevKey = activeOnlineOffer && activeOnlineOffer.online
          ? (activeOnlineOffer.online.id + '@' + String(activeOnlineOffer.online.version))
          : ''
        const nextKey = online.id + '@' + String(online.version)
        if (prevKey !== nextKey || (activeOnlineOffer && activeOnlineOffer.token !== token)) {
          requestedThemeKeys = {}
        }
        activeOnlineOffer = { online: online, token: token, failed: false }
        requestOnlineThemeAssetsIfNeeded(online)
      } else {
        activeOnlineOffer = null
      }
    }
    if (msg.type === 'reply') {
      const dialDisablesCar = !!(msg.dial && typeof msg.dial === 'object' && (msg.dial.car === 'off' || msg.dial.car === 'none'))
      if (msg.noCarImage === true || dialDisablesCar) {
        carDisabledByWire = true
        activeCarHash = ''
        activeCarUri = ''
        requestedCarHash = ''
      } else if (typeof msg.carImageHash === 'string' && msg.carImageHash) {
        carDisabledByWire = false
        requestCarImageIfNeeded(msg.carImageHash)
      }
    }
    if (msg.type === 'config' && msg.dial && typeof msg.dial === 'object') {
      carDisabledByWire = msg.dial.car === 'off' || msg.dial.car === 'none'
    }
    return false
  }

  function onPhoneMessage(rawText) {
    let parsed = rawText
    if (typeof rawText === 'string') {
      try {
        parsed = JSON.parse(rawText)
      } catch (_e) {
        return
      }
    }
    if (!parsed || typeof parsed !== 'object') return
    if (parsed.type === 'probe' && parsed.v === PROTOCOL_VERSION) {
      recordDiagnostic('收到手机端测试探测包')
      if (!session.isHandshakeDone()) {
        session.requestHello()
      } else {
        session.requestStatus()
      }
      return
    }
    if (parsed.v !== PROTOCOL_VERSION) return
    const handledSideband = inspectInboundAssets(parsed)
    if (handledSideband) return
    session.onPhoneMessage(parsed)
  }

  function onFileReceived(fileName, fileUri) {
    if (typeof fileName !== 'string' || !fileName || typeof fileUri !== 'string' || !fileUri) return
    const carMatch = /^pcc_car_([A-Za-z0-9_-]{6,32})\.png$/.exec(fileName)
    if (carMatch) {
      const hash = carMatch[1]
      rememberCarImageFile(hash, fileName, fileUri)
      if (requestedCarHash === hash) requestedCarHash = ''
      if (activeCarHash === hash && !carDisabledByWire) {
        activeCarUri = fileUri
      }
      recordDiagnostic('已同步实车图')
      session.savePrefs()
      session.rebuildSlots()
      session.emit()
      return
    }
    const themeMatch = /^pcc_theme_([a-z0-9][a-z0-9-]{0,31})_v(\d+)_(day|night)\.png$/.exec(fileName)
    if (themeMatch) {
      const themeId = themeMatch[1]
      const ver = Number(themeMatch[2])
      const phase = themeMatch[3]
      rememberOnlineThemeFile(themeId, ver, phase, fileUri)
      delete requestedThemeKeys[themeId + '@' + String(ver) + ':' + phase]
      recordDiagnostic('已缓存主题壁纸 ' + themeId)
      session.savePrefs()
      session.rebuildSlots()
      session.emit()
      if (activeOnlineOffer
          && activeOnlineOffer.online.id === themeId
          && activeOnlineOffer.online.version === ver
          && isOnlineThemeFullyCached(activeOnlineOffer.online)
          && p2pConnected
          && session.isHandshakeDone()
          && !session.hasPendingRequest()) {
        session.requestStatus()
      }
    }
  }

  function loadPrefs() {
    if (!storage || typeof storage.get !== 'function') return
    try {
      storage.get(PREFS_STORAGE_KEY, function (raw) {
        if (!raw) return
        try {
          const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
          if (!parsed || typeof parsed !== 'object') return
          if (Array.isArray(parsed.carImageLru)) {
            carImageLru = parsed.carImageLru.filter(function (item) {
              return item && typeof item.hash === 'string' && typeof item.uri === 'string'
            }).slice(-MAX_CACHED_CAR_IMAGES)
          }
          if (Array.isArray(parsed.onlineThemeLru)) {
            onlineThemeLru = parsed.onlineThemeLru.filter(function (item) {
              return item && typeof item.key === 'string' && typeof item.id === 'string'
            }).slice(-MAX_CACHED_ONLINE_THEMES)
          }
          if (typeof parsed.fingerprintMode === 'string'
              && transport && typeof transport.setFingerprintConfig === 'function') {
            transport.setFingerprintConfig(
              parsed.fingerprintMode,
              typeof parsed.customFingerprint === 'string' ? parsed.customFingerprint : ''
            )
          }
          session.applyPrefsObject(parsed)
          session.rebuildSlots()
          session.emit()
        } catch (_e) {}
      })
    } catch (_e) {}
  }

  function loadCachedSnapshot() {
    if (!storage || typeof storage.get !== 'function') return
    try {
      storage.get(SNAPSHOT_STORAGE_KEY, function (raw) {
        if (!raw || session.isHandshakeDone()) return
        try {
          const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
          if (!parsed || typeof parsed !== 'object') return
          if (typeof parsed.carImageHash === 'string' && typeof parsed.carImageUri === 'string' && parsed.carImageUri) {
            activeCarHash = parsed.carImageHash
            activeCarUri = parsed.carImageUri
          }
          if (session.applyCachedSnapshotObject(parsed)) {
            if (!p2pConnected) view.connectionText = '离线缓存'
            session.rebuildSlots()
            session.emit()
          }
        } catch (_e) {}
      })
    } catch (_e) {}
  }

  function onConnectionChange(isOnline) {
    p2pConnected = !!isOnline
    requestedCarHash = ''
    requestedThemeKeys = {}
    session.resetHandshakeAndTransientState()
    if (p2pConnected) {
      view.connectionText = '握手中'
      recordDiagnostic('Stage P2P 已就绪，正在握手')
      session.emit()
      session.requestHello()
    } else {
      view.connectionText = view.isCached || view.heroValue !== '—' ? '离线缓存' : '等待连接'
      recordDiagnostic('手表通信已断开')
      session.rebuildSlots()
      session.emit()
    }
  }

  function setDeviceType(deviceType) {
    const nextRound = deviceType !== 'watch-square'
    if (isRound !== nextRound) {
      isRound = nextRound
      session.rebuildSlots()
      session.emit()
    }
  }

  function onShow() {
    if (!prefsLoaded) {
      prefsLoaded = true
      loadPrefs()
    }
    if (!snapshotLoaded) {
      snapshotLoaded = true
      loadCachedSnapshot()
    }
    session.enterForeground()
    if (transport) {
      transport.resumeForeground()
      if (!p2pConnected && transport.lastError()) {
        view.updatedText = transport.lastError()
        recordDiagnostic(transport.lastError())
      } else if (diagnostics.length === 0) {
        recordDiagnostic('Stage P2P 正在查找已连接手机')
      }
    }
    session.rebuildSlots()
    session.emit()
    if (p2pConnected) {
      if (session.isHandshakeDone()) session.requestStatus()
      else session.requestHello()
    }
  }

  function onHide() {
    session.leaveForeground()
    if (transport) transport.prepareExit()
  }

  function onDestroy() {
    onHide()
    session.clearToastTimer()
    if (transport) transport.close()
  }

  function tapRefresh() {
    session.renewKeepScreenOn()
    if (!p2pConnected) {
      if (transport) transport.resumeForeground()
      session.showToast('请在手机「口袋车控 → 穿戴」启动华为穿戴通信')
      return
    }
    if (!session.isHandshakeDone()) {
      session.requestHello()
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function tapEmptySetup() {
    session.renewKeepScreenOn()
    if (!p2pConnected || !session.isHandshakeDone()) {
      tapRefresh()
      return
    }
    if (view.canOpenPhoneSetup && session.requestOpenPhone()) {
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function setFingerprintMode(mode, customCredential) {
    session.renewKeepScreenOn()
    if (transport && typeof transport.setFingerprintConfig === 'function') {
      transport.setFingerprintConfig(mode, customCredential || '')
      recordDiagnostic('已切换对端凭据：' + transport.activeFingerprintLabel())
      session.savePrefs()
      session.rebuildSlots()
      session.emit()
    }
  }

  function reconnectNow() {
    session.renewKeepScreenOn()
    if (transport) {
      transport.resumeForeground()
      session.showToast('正在重新探测手机端口袋车控…')
    }
  }

  // WATCH 5+ Digital Crown page-switch helper when two-page cockpit mode is enabled
  function onCrownRotate(degreeDelta) {
    if (typeof degreeDelta !== 'number' || !isFinite(degreeDelta)) return false
    session.renewKeepScreenOn()
    if (!view.useTwoPage || view.confirmVisible || view.settingsOpen || view.vehiclePickerOpen) {
      crownDegreeAccumulator = 0
      return false
    }
    crownDegreeAccumulator += degreeDelta
    if (crownDegreeAccumulator >= 36) {
      crownDegreeAccumulator = 0
      if (view.watchPage === 0) {
        session.setWatchPage(1)
        return true
      }
    } else if (crownDegreeAccumulator <= -36) {
      crownDegreeAccumulator = 0
      if (view.watchPage === 1) {
        session.setWatchPage(0)
        return true
      }
    }
    return false
  }

  // WATCH 5+ Smart Gesture double-pinch (`KeyCode.KEYCODE_ENTER`) confirm handler
  function onSmartGestureConfirm() {
    session.renewKeepScreenOn()
    if (view.confirmVisible && !view.executing) {
      session.confirmExecute()
      return true
    }
    if (view.waitingUnlockCancelable) {
      session.cancelWaitingUnlock()
      return true
    }
    return false
  }

  return {
    onShow: onShow,
    onHide: onHide,
    onDestroy: onDestroy,
    onPhoneMessage: onPhoneMessage,
    onFileReceived: onFileReceived,
    onConnectionChange: onConnectionChange,
    setDeviceType: setDeviceType,
    tapRefresh: tapRefresh,
    tapEmptySetup: tapEmptySetup,
    openVehiclePicker: session.openVehiclePicker,
    closeVehiclePicker: session.closeVehiclePicker,
    selectVehicle: session.selectVehicle,
    cycleNextVehicle: session.cycleNextVehicle,
    tapSlot: session.tapSlot,
    holdStart: session.holdStart,
    holdCancel: session.holdCancel,
    confirmExecute: session.confirmExecute,
    cancelWaitingUnlock: session.cancelWaitingUnlock,
    dismissConfirm: session.dismissConfirm,
    setWatchPage: session.setWatchPage,
    openSettings: session.openSettings,
    closeSettings: session.closeSettings,
    openThemeEditor: session.openThemeEditor,
    closeThemeEditor: session.closeThemeEditor,
    selectThemeSource: function (followPhone, sceneId) {
      session.selectThemeSource(followPhone, sceneId)
      if (followPhone && activeOnlineOffer && activeOnlineOffer.online) {
        requestOnlineThemeAssetsIfNeeded(activeOnlineOffer.online)
      }
    },
    selectLocalThemeMode: session.selectLocalThemeMode,
    setHapticsEnabled: session.setHapticsEnabled,
    setLongPressEnabled: session.setLongPressEnabled,
    setTwoPageEnabled: session.setTwoPageEnabled,
    setFingerprintMode: setFingerprintMode,
    reconnectNow: reconnectNow,
    onCrownRotate: onCrownRotate,
    onSmartGestureConfirm: onSmartGestureConfirm,
    getFormCardSummary: buildFormCardSummary,
    getState: function () { return Object.assign({}, view) }
  }
}
