// Thin BlueOS platform adapter over the shared BandMessage v1 session state machine (`wear-session-core.mjs`).
// Keeps only BlueOS-specific BLE GATT lifecycle, async Flash storage deduplication, diagnostics ring buffer,
// wallpaper art resolution, and local screen-off auto-exit policy.

import {
  CLASSIC_THEME,
  THEME_SCENES,
  buildOrbitalDockSlots,
  buildSquareHudSlots,
  createDisabledCircularOuterRingSpec,
  createDisabledSquareDialSpec,
  describeThemeSummary,
  groupSlotRows,
  readThemeConfig,
  resolveActionIcon,
  resolveCircularOuterRingSpec,
  resolveSquareWatchDialSpec,
  resolveConfirmIcon,
  resolveMotionDot,
  resolveThemeArt,
  resolveThemeVariant
} from './appearance.mjs'
import { createCarImageCache } from './car-image-cache.mjs'
import {
  ACTIONS,
  HOLD_STEPS,
  HOLD_STEP_MS,
  MIN_PHONE_APP,
  PHONE_CONFIRM_POLL_MS,
  PROTOCOL_VERSION,
  REQUEST_TIMEOUT_MS,
  TIER3_CONFIRM_ACTION,
  TIER3_CONFIRM_TOKEN,
  compactWearChargingMotion,
  createWearGarageSession,
  formatControlLabel,
  formatVehicleDisplay,
  normalizeAutoExit,
  parseWearVehicleList,
  resolveControlDirections
} from './wear-session-core.mjs'

export {
  ACTIONS,
  HOLD_STEPS,
  HOLD_STEP_MS,
  MIN_PHONE_APP,
  PHONE_CONFIRM_POLL_MS,
  PROTOCOL_VERSION,
  REQUEST_TIMEOUT_MS,
  TIER3_CONFIRM_ACTION,
  TIER3_CONFIRM_TOKEN,
  compactWearChargingMotion,
  formatControlLabel,
  formatVehicleDisplay,
  parseWearVehicleList,
  resolveControlDirections
}

export const SNAPSHOT_STORAGE_KEY = 'pcc.snapshot.v1'
export const PREFS_STORAGE_KEY = 'pcc.prefs.v2'
export const BLUEOS_HELLO_TIMEOUT_MS = 12000
export const BLUEOS_HELLO_RETRY_GRACE_MS = 2500
export const STATUS_POLL_MS = 30000
export const POST_EXECUTE_SYNC_MS = 1500
export const TOAST_DURATION_MS = 2800

export function createGarageController(options) {
  const cfg = options || {}
  const isLite = !!cfg.lite
  const transport = cfg.transport
  const storage = cfg.storage || null
  const exitApp = typeof cfg.exitApp === 'function' ? cfg.exitApp : null
  const schedule = cfg.schedule || function (fn, ms) {
    return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null
  }
  const cancelSchedule = cfg.cancelSchedule || function (handle) {
    if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
  }
  const clock = cfg.now || function () { return Date.now() }
  const nowDateFn = cfg.nowDate || function () { return new Date(clock()) }
  const appVersion = typeof cfg.appVersion === 'string' ? cfg.appVersion.trim() : ''
  const appVersionCode = typeof cfg.appVersionCode === 'number' && cfg.appVersionCode > 0
    ? Math.floor(cfg.appVersionCode)
    : 0
  const editionSuffix = isLite ? ' · 蓝河 Lite' : ' · 蓝河 BLE'
  const versionText = appVersion
    ? ('腕上车控 ' + appVersion + (appVersionCode > 0 ? '（#' + appVersionCode + '）' : '') + editionSuffix)
    : ('腕上车控' + editionSuffix)

  let isRound = cfg.deviceType === 'watch-round'
  let bleConnected = false
  let autoExitEnabled = false
  let autoExitSeconds = 30
  let autoExitTimer = null
  let prefsLoaded = false
  let snapshotLoaded = false
  let lastSavedPrefsJson = ''
  let lastSavedSnapshotJson = ''
  let lastCachedOuterRing = null
  let lastOuterRingVehicleId = ''
  let lastOuterRingSig = ''
  let lastTicksSig = ''
  let lastOrbitalSig = ''
  let lastCachedSquareDial = null
  let lastSquareDialVehicleId = ''
  let lastSquareDialSig = ''
  let lastSquareHudSig = ''
  let activeCarImageUri = ''
  let carCache = null
  const diagnostics = []
  const initialOuterRing = createDisabledCircularOuterRingSpec()
  const initialSquareDial = createDisabledSquareDialSpec()

  const view = {
    isRound: isRound,
    lite: isLite,
    useTwoPage: false,
    watchPage: 0,
    themeArt: '',
    themeDay: false,
    themeIconDir: '/common/images/',
    themeSummary: isLite ? '轻量纯色深色' : '跟随手机 · 经典',
    followPhoneTheme: true,
    activeThemeId: 'classic',
    activeThemeMode: 'schedule',
    activeThemeVariant: 'night',
    themeScenes: isLite ? [] : THEME_SCENES.map(function (item) {
      return { id: item[0], name: item[1] }
    }),
    carImage: '',
    roundCarImage: '',
    showCarImage: false,
    showTitle: true,
    showSettings: true,
    textScale: 'M',
    outerRing: initialOuterRing,
    outerRingEnabled: false,
    outerRingRenderStyle: 'none',
    outerRingPrimaryPct: 0,
    outerRingSecondaryPct: 0,
    outerRingPrimaryColor: '#34d399',
    outerRingSecondaryColor: '#60a5fa',
    outerRingTrackColor: '#223349',
    outerRingBadgeText: '',
    outerRingBadgeColor: '#34d399',
    outerRingTicks: initialOuterRing.ticks,
    isOrbitalRoundDock: false,
    orbitalSlots: [],
    squareDial: initialSquareDial,
    squareDialEnabled: false,
    squareHaloEnabled: false,
    squareDualRail: false,
    squareHaloClass: '',
    squarePrimaryPct: 0,
    squareSecondaryPct: 0,
    squarePrimaryFillClass: 'sq-fill-ev',
    squareSecondaryFillClass: 'sq-fill-ev',
    squareBadgeText: '',
    squareBadgeToneClass: 'sq-badge-ev',
    squarePerim: initialSquareDial.perim,
    isSquareBentoLayout: false,
    isSquareHudLayout: false,
    squareHudSlots: [],
    vehicleId: '',
    vehicleType: 'car',
    vehicleGuard: '',
    vehicles: [],
    canSwitchVehicles: false,
    vehicleName: '我的座驾',
    vehicleTitleDisplay: '我的座驾',
    vehicleSwitchSummary: '我的座驾',
    vehiclePickerOpen: false,
    pickerFocusId: '',
    switchingVehicleId: '',
    connectionText: '等待连接',
    connectionOnline: false,
    heroValue: '—',
    heroUnit: '',
    heroCompact: false,
    motion: '',
    motionDisplay: '',
    motionLong: false,
    motionWrap: false,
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
    emptyText: '请在手机「穿戴设备」连接蓝河手表',
    emptySubText: '打开手机「口袋车控」后点此刷新（下载：otrong.com）',
    setupTitle: '待连接手机端',
    setupHint: '请在手机「口袋车控」连接蓝河手表并添加车辆组件（手机端下载：otrong.com）',
    setupActionLabel: '刷新连接状态',
    holdingAction: '',
    holdProgress: 0,
    confirmVisible: false,
    confirmAction: '',
    confirmActionLabel: '',
    confirmIcon: isLite ? '/common/images/lock.png' : '/common/images/settings.png',
    confirmToken: '',
    confirmTitle: '',
    confirmBody: '',
    executing: false,
    toastText: '',
    settingsOpen: false,
    themeEditorOpen: false,
    hapticsEnabled: true,
    longPressEnabled: false,
    autoExitEnabled: false,
    autoExitSeconds: 30,
    versionText: versionText,
    diagnosticLines: []
  }

  function recordDiagnostic(line) {
    if (isLite || !line) return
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

  const session = createWearGarageSession({
    view: view,
    lite: isLite,
    classicTheme: CLASSIC_THEME,
    readThemeConfig: readThemeConfig,
    groupSlotRows: groupSlotRows,
    resolveActionIcon: resolveActionIcon,
    resolveConfirmIcon: resolveConfirmIcon,
    haptics: cfg.haptics || null,
    brightness: cfg.brightness || null,
    onRender: cfg.onRender,
    schedule: schedule,
    cancelSchedule: cancelSchedule,
    now: clock,
    appVersion: appVersion,
    alwaysSendBandApp: false,
    advertiseCarFetch: !isLite && !!(cfg.fileStore && cfg.httpFetch),
    resolveScreenFormFactor: function () {
      return isRound ? 'round' : 'square'
    },
    helloTimeoutMs: typeof cfg.helloTimeoutMs === 'number' ? cfg.helloTimeoutMs : BLUEOS_HELLO_TIMEOUT_MS,
    helloRetryGraceMs: typeof cfg.helloRetryGraceMs === 'number' ? cfg.helloRetryGraceMs : BLUEOS_HELLO_RETRY_GRACE_MS,
    emitConnectingBeforeHello: false,
    statusPollMs: STATUS_POLL_MS,
    postExecuteSyncMs: POST_EXECUTE_SYNC_MS,
    toastDurationMs: TOAST_DURATION_MS,
    offlineEmptyText: '请在手机「穿戴设备」连接蓝河手表',
    notConnectedToast: '请先在手机连接蓝河手表',
    disconnectedConfirmToast: '蓝牙已断开，操作已取消',
    confirmDefaultBody: function () {
      return '可在手机「车控授权 → 授权确认」关闭二次确认'
    },
    isTransportOnline: function () {
      return !!(transport && bleConnected)
    },
    sendWirePayload: function (payload) {
      if (transport) transport.sendJson(payload)
    },
    onRequestTimeout: function (effectiveTimeout) {
      return !!(transport && typeof transport.notifyRequestTimeout === 'function'
        && transport.notifyRequestTimeout(effectiveTimeout))
    },
    onHandshakeResult: function (ok, bName) {
      recordDiagnostic(ok ? ('已连接手机' + (bName ? ' · ' + bName : '')) : '版本不匹配')
    },
    onStateCarImageHint: function (hint) {
      if (carCache) carCache.onStateHint(hint)
    },
    resolveSnapshotCarMeta: function () {
      return carCache ? carCache.snapshotMeta() : null
    },
    refreshPlatformAppearance: function (ctx) {
      function syncCircularDialAppearance(dayMode) {
        if (view.vehicleId && lastOuterRingVehicleId && view.vehicleId !== lastOuterRingVehicleId) {
          lastCachedOuterRing = null
        }
        if (view.vehicleId) {
          lastOuterRingVehicleId = view.vehicleId
        }
        const nextRing = resolveCircularOuterRingSpec(isRound, isLite, ctx.dialConfig, view, lastCachedOuterRing, dayMode)
        if (nextRing.enabled && nextRing.hasTelemetry) {
          lastCachedOuterRing = nextRing
        }
        const ringSig = [
          nextRing.enabled, nextRing.renderStyle, nextRing.roundLayout, nextRing.channel,
          nextRing.primaryPct, nextRing.secondaryRenderPct, nextRing.primaryColor,
          nextRing.secondaryColor, nextRing.trackColor, nextRing.badgeText, nextRing.badgeColor,
          nextRing.activeSegments
        ].join('|')
        if (ringSig !== lastOuterRingSig) {
          lastOuterRingSig = ringSig
          view.outerRing = nextRing
        }
        view.outerRingEnabled = nextRing.enabled
        view.outerRingRenderStyle = nextRing.renderStyle
        view.outerRingPrimaryPct = nextRing.primaryPct
        view.outerRingSecondaryPct = nextRing.secondaryRenderPct
        view.outerRingPrimaryColor = nextRing.primaryColor
        view.outerRingSecondaryColor = nextRing.secondaryColor
        view.outerRingTrackColor = nextRing.trackColor
        view.outerRingBadgeText = nextRing.badgeText
        view.outerRingBadgeColor = nextRing.badgeColor
        const ticksSig = nextRing.renderStyle === 'ticks_360'
          ? (nextRing.activeSegments + '|' + nextRing.primaryColor + '|' + nextRing.trackColor)
          : ''
        if (ticksSig !== lastTicksSig) {
          lastTicksSig = ticksSig
          view.outerRingTicks = nextRing.ticks
        }
        const orbitalActive = !!(isRound && nextRing.roundLayout === 'orbital_dock')
        view.isOrbitalRoundDock = orbitalActive
        if (!orbitalActive) {
          if (lastOrbitalSig !== '') {
            lastOrbitalSig = ''
            view.orbitalSlots = []
          }
        } else {
          const nextOrbital = buildOrbitalDockSlots(view.slots)
          const orbSig = JSON.stringify(nextOrbital)
          if (orbSig !== lastOrbitalSig) {
            lastOrbitalSig = orbSig
            view.orbitalSlots = nextOrbital
          }
        }
      }
      function syncSquareDialAppearance(dayMode) {
        if (view.vehicleId && lastSquareDialVehicleId && view.vehicleId !== lastSquareDialVehicleId) {
          lastCachedSquareDial = null
        }
        if (view.vehicleId) {
          lastSquareDialVehicleId = view.vehicleId
        }
        const nextSq = resolveSquareWatchDialSpec(isRound, isLite, ctx.dialConfig, view, lastCachedSquareDial, dayMode)
        if (nextSq.perimeterEnabled && nextSq.hasTelemetry) {
          lastCachedSquareDial = nextSq
        }
        const sqSig = [
          nextSq.enabled, nextSq.perimeterEnabled, nextSq.sqStyle, nextSq.sqLayout,
          nextSq.primaryPct, nextSq.secondaryRenderPct, nextSq.haloClass,
          nextSq.primaryFillClass, nextSq.secondaryFillClass, nextSq.badgeText, nextSq.badgeToneClass
        ].join('|')
        if (sqSig !== lastSquareDialSig) {
          lastSquareDialSig = sqSig
          view.squareDial = nextSq
        }
        view.squareDialEnabled = nextSq.perimeterEnabled
        view.squareHaloEnabled = nextSq.isHalo
        view.squareDualRail = nextSq.isDualRail
        view.squareHaloClass = nextSq.haloClass
        view.squarePrimaryPct = nextSq.primaryPct
        view.squareSecondaryPct = nextSq.secondaryRenderPct
        view.squarePrimaryFillClass = nextSq.primaryFillClass
        view.squareSecondaryFillClass = nextSq.secondaryFillClass
        view.squareBadgeText = nextSq.badgeText
        view.squareBadgeToneClass = nextSq.badgeToneClass
        view.squarePerim = nextSq.perim
        view.isSquareBentoLayout = !!(!isRound && nextSq.sqLayout === 'bento_2x2')
        const hudActive = !!(!isRound && nextSq.sqLayout === 'hud_dock')
        view.isSquareHudLayout = hudActive
        if (!hudActive) {
          if (lastSquareHudSig !== '') {
            lastSquareHudSig = ''
            view.squareHudSlots = []
          }
        } else {
          const nextHud = buildSquareHudSlots(view.slots)
          const hudSig = JSON.stringify(nextHud)
          if (hudSig !== lastSquareHudSig) {
            lastSquareHudSig = hudSig
            view.squareHudSlots = nextHud
          }
        }
      }
      if (isLite) {
        view.isRound = isRound
        view.themeArt = ''
        view.themeDay = false
        view.themeIconDir = '/common/images/'
        view.carImage = ''
        view.roundCarImage = ''
        view.showCarImage = false
        view.motionDotColor = resolveMotionDot(view.motion, false)
        view.heroCompact = view.heroValue.length >= 4
        view.autoExitEnabled = false
        view.autoExitSeconds = 30
        syncCircularDialAppearance(false)
        syncSquareDialAppearance(false)
        return
      }
      const variant = resolveThemeVariant(ctx.activeTheme, nowDateFn())
      const art = resolveThemeArt(ctx.activeTheme, variant, isRound)
      const isDay = !!art && variant === 'day'
      view.isRound = isRound
      view.themeArt = art
      view.themeDay = isDay
      view.themeIconDir = isDay ? '/common/day-icons/' : '/common/images/'
      view.themeSummary = describeThemeSummary(ctx.followPhoneTheme, ctx.activeTheme, variant)
      const showCar = !!activeCarImageUri && !(ctx.dialConfig && ctx.dialConfig.car === 'off') && !view.needsSetupCard
      view.carImage = showCar ? activeCarImageUri : ''
      view.roundCarImage = showCar ? activeCarImageUri : ''
      view.showCarImage = showCar
      view.motionDotColor = resolveMotionDot(view.motion, isDay)
      view.photoMotionDotColor = resolveMotionDot(view.motion, false)
      view.heroCompact = view.heroValue.length >= 4
      view.autoExitEnabled = autoExitEnabled
      view.autoExitSeconds = autoExitSeconds > 0 ? autoExitSeconds : 30
      syncCircularDialAppearance(isDay)
      syncSquareDialAppearance(isDay)
    },
    cloneExtraViewArrays: function (snapshot) {
      if (!isLite) snapshot.diagnosticLines = view.diagnosticLines
    },
    onSavePrefs: function (basePrefs) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        const record = JSON.stringify(Object.assign({}, basePrefs, {
          localAutoExitEnabled: autoExitEnabled,
          localAutoExitSeconds: autoExitSeconds
        }))
        if (record === lastSavedPrefsJson) return
        lastSavedPrefsJson = record
        storage.set(PREFS_STORAGE_KEY, record)
      } catch (_e) {}
    },
    onSaveSnapshot: function (snapshotObj) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        const record = JSON.stringify(snapshotObj)
        if (record === lastSavedSnapshotJson) return
        lastSavedSnapshotJson = record
        storage.set(SNAPSHOT_STORAGE_KEY, record)
      } catch (_e) {}
    }
  })

  if (!isLite && cfg.fileStore) {
    carCache = createCarImageCache({
      lite: isLite,
      storage: storage,
      fileStore: cfg.fileStore,
      httpFetch: cfg.httpFetch || null,
      schedule: schedule,
      cancelSchedule: cancelSchedule,
      now: clock,
      onDiagnostic: recordDiagnostic,
      sendBleJson: function (payload) {
        if (transport && bleConnected) transport.sendJson(payload)
      },
      isReadyToFetch: function () {
        return !!(transport && bleConnected && session.isVisible() && session.isHandshakeDone() && session.isControlIdle())
      },
      onResolvedUri: function (uri) {
        if (activeCarImageUri === uri) return
        activeCarImageUri = uri || ''
        session.rebuildSlots()
        session.emit()
      }
    })
  }

  function loadPrefs() {
    if (!storage || typeof storage.get !== 'function') return
    try {
      storage.get(PREFS_STORAGE_KEY, function (raw) {
        if (!raw) return
        try {
          const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
          if (!session.applyPrefsObject(parsed)) return
          if (!isLite) {
            if (typeof parsed.localAutoExitEnabled === 'boolean') autoExitEnabled = parsed.localAutoExitEnabled
            if (typeof parsed.localAutoExitSeconds === 'number') {
              const normalized = normalizeAutoExit(parsed.localAutoExitSeconds)
              if (normalized > 0) autoExitSeconds = normalized
            }
          }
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
          if (session.applyCachedSnapshotObject(parsed)) {
            if (!bleConnected) view.connectionText = '离线缓存'
            session.rebuildSlots()
            session.emit()
          }
        } catch (_e) {}
      })
    } catch (_e) {}
  }

  function onConnectionChange(isOnline) {
    bleConnected = !!isOnline
    session.resetHandshakeAndTransientState()
    if (bleConnected) {
      view.connectionText = '握手中'
      recordDiagnostic('BLE 链路已建立，正在握手')
      session.emit()
      session.requestHello()
    } else {
      if (carCache) carCache.onDisconnectOrHide()
      view.connectionText = view.isCached || view.heroValue !== '—' ? '离线缓存' : '等待连接'
      recordDiagnostic('蓝牙连接已断开')
      session.rebuildSlots()
      session.emit()
    }
  }

  function onSessionReset() {
    if (!bleConnected) return
    session.resetHandshakeAndTransientState()
    view.connectionText = '握手中'
    recordDiagnostic('收到手机重连握手重置')
    session.rebuildSlots()
    session.emit()
    session.requestHello()
  }

  function setDeviceType(deviceType) {
    const nextRound = deviceType === 'watch-round'
    if (isRound !== nextRound) {
      isRound = nextRound
      session.rebuildSlots()
      session.emit()
    }
  }

  function cancelAutoExit() {
    cancelSchedule(autoExitTimer)
    autoExitTimer = null
  }

  function onShow() {
    cancelAutoExit()
    if (carCache) carCache.onShow()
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
      if (!bleConnected && !transport.isServiceReady() && transport.lastError()) {
        view.updatedText = transport.lastError()
        recordDiagnostic(transport.lastError())
      } else if (!isLite && diagnostics.length === 0) {
        recordDiagnostic('BLE 服务就绪，等待连接')
      }
    }
    session.rebuildSlots()
    session.emit()
    if (bleConnected) {
      if (session.isHandshakeDone()) session.requestStatus()
      else session.requestHello()
    }
  }

  function leaveForeground() {
    if (carCache) carCache.onDisconnectOrHide()
    session.leaveForeground()
    if (transport) transport.prepareExit()
    cancelAutoExit()
  }

  function onHide() {
    leaveForeground()
    if (!isLite && exitApp && autoExitEnabled && autoExitSeconds >= 10) {
      autoExitTimer = schedule(function () {
        autoExitTimer = null
        if (!session.isVisible()) {
          try { exitApp() } catch (_e) {}
        }
      }, autoExitSeconds * 1000)
    }
  }

  function onDestroy() {
    leaveForeground()
    session.clearToastTimer()
    if (transport) transport.close()
  }

  function tapRefresh() {
    if (carCache) carCache.notifyControlActivity()
    session.renewKeepScreenOn()
    if (!bleConnected) {
      if (transport) {
        const pulsed = typeof transport.pulseReconnect === 'function'
          ? transport.pulseReconnect()
          : transport.resumeForeground()
        if (pulsed) {
          recordDiagnostic('已发送蓝牙唤醒广播')
        }
      }
      session.showToast('请在手机「口袋车控 → 穿戴」连接蓝河手表并允许后台运行')
      return
    }
    if (!session.isHandshakeDone()) {
      session.requestHello()
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function tapEmptySetup() {
    if (carCache) carCache.notifyControlActivity()
    session.renewKeepScreenOn()
    if (!bleConnected || !session.isHandshakeDone()) {
      tapRefresh()
      return
    }
    if (view.canOpenPhoneSetup && session.requestOpenPhone()) {
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function setAutoExitEnabled(enabled) {
    if (isLite) return
    session.renewKeepScreenOn()
    autoExitEnabled = !!enabled
    if (autoExitEnabled && autoExitSeconds < 10) autoExitSeconds = 30
    session.savePrefs()
    session.emit()
  }

  return {
    onShow: onShow,
    recordDiagnostic: recordDiagnostic,
    onHide: onHide,
    onDestroy: onDestroy,
    onPhoneMessage: function (rawText) {
      if (carCache) {
        let parsed = null
        try {
          parsed = typeof rawText === 'string' ? JSON.parse(rawText) : rawText
        } catch (_e) {}
        if (parsed && parsed.type === 'car_fetch_reply') {
          carCache.handleCarFetchReply(parsed)
          return
        }
      }
      session.onPhoneMessage(rawText)
    },
    onConnectionChange: onConnectionChange,
    onSessionReset: onSessionReset,
    setDeviceType: setDeviceType,
    tapRefresh: tapRefresh,
    tapEmptySetup: tapEmptySetup,
    openVehiclePicker: session.openVehiclePicker,
    closeVehiclePicker: session.closeVehiclePicker,
    stepPickerFocus: session.stepPickerFocus,
    openSettingsFromPicker: session.openSettingsFromPicker,
    handleHomeLeftSwipe: session.handleHomeLeftSwipe,
    handleSinglePageVerticalSwipe: session.handleSinglePageVerticalSwipe,
    onHomeTouchStart: session.onHomeTouchStart,
    onHomeTouchEnd: session.onHomeTouchEnd,
    onHomeTouchCancel: session.onHomeTouchCancel,
    selectVehicle: function (targetId) {
      if (carCache) carCache.notifyControlActivity()
      return session.selectVehicle(targetId)
    },
    cycleNextVehicle: function () {
      if (carCache) carCache.notifyControlActivity()
      return session.cycleNextVehicle()
    },
    tapSlot: function (actionId) {
      if (carCache) carCache.notifyControlActivity()
      return session.tapSlot(actionId)
    },
    holdStart: function (actionId) {
      if (carCache) carCache.notifyControlActivity()
      return session.holdStart(actionId)
    },
    holdCancel: session.holdCancel,
    confirmExecute: function () {
      if (carCache) carCache.notifyControlActivity()
      return session.confirmExecute()
    },
    dismissConfirm: function () {
      if (carCache) carCache.notifyControlActivity()
      return session.dismissConfirm()
    },
    setWatchPage: session.setWatchPage,
    openSettings: session.openSettings,
    closeSettings: session.closeSettings,
    openThemeEditor: session.openThemeEditor,
    closeThemeEditor: session.closeThemeEditor,
    selectThemeSource: session.selectThemeSource,
    selectLocalThemeMode: session.selectLocalThemeMode,
    setHapticsEnabled: session.setHapticsEnabled,
    setLongPressEnabled: session.setLongPressEnabled,
    setAutoExitEnabled: setAutoExitEnabled,
    setTwoPageEnabled: session.setTwoPageEnabled,
    getState: function () { return Object.assign({}, view) }
  }
}
