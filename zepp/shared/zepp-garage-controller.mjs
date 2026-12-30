// Thin Zepp OS (Amazfit) platform adapter over the shared BandMessage v1 session state machine (`wear-session-core.mjs`).
// Keeps only Zepp-specific companion app-side bridge pairing states, synchronous storage binding,
// and numeric hex theme palette resolution.

import {
  CLASSIC_THEME,
  THEME_SCENES,
  computeOrbitalButtonCenters,
  describeThemeSummary,
  groupSlotRows,
  readThemeConfig,
  resolveActionIcon,
  resolveCircularOuterRingSpec,
  resolveSquareWatchDialSpec,
  resolveMotionDotColor,
  resolveThemePalette,
  resolveThemeVariant
} from './appearance.mjs'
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
  createWearGarageSession,
  formatControlLabel,
  formatVehicleDisplay,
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
  computeOrbitalButtonCenters,
  formatControlLabel,
  formatVehicleDisplay,
  parseWearVehicleList,
  resolveCircularOuterRingSpec,
  resolveControlDirections
}

export const SNAPSHOT_STORAGE_KEY = 'pcc.zepp.snapshot.v1'
export const PREFS_STORAGE_KEY = 'pcc.zepp.prefs.v1'
export const STATUS_POLL_MS = 10000
export const POST_EXECUTE_SYNC_MS = 1400
export const PAIR_POLL_MS = 1800
export const TOAST_DURATION_MS = 2600

export function createZeppGarageController(options) {
  const cfg = options || {}
  const bridge = cfg.bridge
  const storage = cfg.storage || null
  const schedule = typeof cfg.schedule === 'function'
    ? cfg.schedule
    : function (fn, ms) { return setTimeout(fn, ms) }
  const cancelSchedule = typeof cfg.cancelSchedule === 'function'
    ? cfg.cancelSchedule
    : function (id) { if (id !== null && id !== undefined) clearTimeout(id) }
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const nowDateFn = typeof cfg.nowDate === 'function' ? cfg.nowDate : function () { return new Date(clock()) }

  const appVersion = typeof cfg.appVersion === 'string' && cfg.appVersion.trim() ? cfg.appVersion.trim() : '0.2.0'
  const appVersionCode = typeof cfg.appVersionCode === 'number' && cfg.appVersionCode > 0
    ? Math.floor(cfg.appVersionCode)
    : 2
  const deviceName = typeof cfg.deviceName === 'string' && cfg.deviceName.trim()
    ? cfg.deviceName.trim()
    : 'Amazfit 手表'
  const deviceSource = typeof cfg.deviceSource === 'number' && cfg.deviceSource > 0
    ? Math.floor(cfg.deviceSource)
    : 0
  const isRound = cfg.isRound !== false
  const versionText = '口袋车控 ' + appVersion + '（#' + appVersionCode + '）· Zepp OS'

  // bridgeState: 'checking' | 'phone_unreachable' | 'unpaired' | 'pair_pending' | 'pair_denied' | 'paired'
  let bridgeState = 'checking'
  let pairPollTimer = null
  let lastCachedOuterRing = null
  let lastCachedSquareDial = null

  const view = {
    isRound: isRound,
    bridgeState: 'checking',
    needsPairingCard: false,
    pairingTitle: '正在连接手机…',
    pairingHint: '请确认手机 Zepp 与口袋车控正在运行',
    pairingActionLabel: '重试连接',
    pureTextMode: true,
    useTwoPage: false,
    watchPage: 0,
    themeDay: false,
    palette: resolveThemePalette(CLASSIC_THEME, 'night'),
    themeSummary: '跟随手机 · 经典',
    followPhoneTheme: true,
    activeThemeId: 'classic',
    activeThemeMode: 'schedule',
    activeThemeVariant: 'night',
    themeScenes: THEME_SCENES.map(function (item) { return { id: item[0], name: item[1] } }),
    showTitle: true,
    showSettings: true,
    textScale: 'M',
    outerRing: resolveCircularOuterRingSpec(isRound, null, null, null, false),
    squareDial: resolveSquareWatchDialSpec(isRound, null, null, null, false),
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
    connectionText: '连接中',
    connectionOnline: false,
    heroValue: '—',
    heroUnit: '',
    motion: '',
    motionDotColor: 0x8999a6,
    energyItems: [],
    updatedText: '点此刷新车况',
    isCached: false,
    refreshing: false,
    slots: [],
    slotRows: [],
    hasVehicleData: false,
    canOpenPhoneSetup: false,
    needsSetupCard: true,
    emptyText: '请在手机「口袋车控」添加官方组件',
    emptySubText: '点此在手机弹出绑定通知或直达配置',
    setupTitle: '手机已连接 · 待绑车',
    setupHint: '请在手机「口袋车控」添加官方车控小组件，完成后车况将自动同步',
    setupActionLabel: '在手机上打开',
    holdingAction: '',
    holdProgress: 0,
    confirmVisible: false,
    confirmAction: '',
    confirmActionLabel: '',
    confirmIcon: 'icons/settings.png',
    confirmToken: '',
    confirmTitle: '',
    confirmBody: '',
    executing: false,
    toastText: '',
    settingsOpen: false,
    themeEditorOpen: false,
    hapticsEnabled: true,
    longPressEnabled: false,
    versionText: versionText
  }

  function syncPairingCopy() {
    view.bridgeState = bridgeState
    if (bridgeState === 'paired') {
      view.needsPairingCard = false
      return
    }
    const hasCachedHero = view.heroValue !== '—' || view.energyItems.length > 0 || !!view.parkingSpot
    if (bridgeState === 'checking') {
      view.needsPairingCard = !hasCachedHero
      view.pairingTitle = '正在连接手机…'
      view.pairingHint = '正在通过 Zepp 检测手机端「口袋车控」'
      view.pairingActionLabel = '立即检测'
    } else if (bridgeState === 'unpaired') {
      view.needsPairingCard = true
      view.pairingTitle = '配对口袋车控'
      view.pairingHint = '可在手机端开启「90 秒免确认配对」，或点击下方按钮在手机通知栏允许绑定'
      view.pairingActionLabel = '发起手机配对'
    } else if (bridgeState === 'pair_pending') {
      view.needsPairingCard = true
      view.pairingTitle = '等待手机确认…'
      view.pairingHint = '请在手机通知栏或「口袋车控 → 穿戴设备」点击「允许绑定」'
      view.pairingActionLabel = '重新发送请求'
    } else if (bridgeState === 'pair_denied') {
      view.needsPairingCard = true
      view.pairingTitle = '手机已拒绝绑定'
      view.pairingHint = '如需连接，请重新点击下方按钮并在手机端允许'
      view.pairingActionLabel = '重新发起配对'
    } else {
      view.needsPairingCard = !hasCachedHero
      view.pairingTitle = '未连上手机端'
      view.pairingHint = '请保持 Zepp 在后台运行，并在手机「口袋车控」(otrong.com) 选择华米手表后点击「启动通信」'
      view.pairingActionLabel = '重试连接'
    }
  }

  function stopPairPoll() {
    cancelSchedule(pairPollTimer)
    pairPollTimer = null
  }

  let session = null

  function transitionBridgeState(nextState) {
    bridgeState = nextState
    if (nextState !== 'pair_pending') {
      stopPairPoll()
    }
    if (nextState !== 'paired') {
      session.resetHandshakeAndTransientState()
      if (nextState === 'pair_pending') view.connectionText = '待确认'
      else if (nextState === 'unpaired' || nextState === 'pair_denied') view.connectionText = '未配对'
      else if (nextState === 'checking') view.connectionText = '连接中'
      else view.connectionText = view.isCached ? '离线缓存' : '未连接'
    }
    session.rebuildSlots()
  }

  session = createWearGarageSession({
    view: view,
    classicTheme: CLASSIC_THEME,
    readThemeConfig: readThemeConfig,
    groupSlotRows: groupSlotRows,
    resolveActionIcon: resolveActionIcon,
    resolveConfirmIcon: resolveActionIcon,
    haptics: cfg.haptics || null,
    brightness: cfg.brightness || null,
    onRender: cfg.onRender,
    schedule: schedule,
    cancelSchedule: cancelSchedule,
    now: clock,
    appVersion: appVersion,
    alwaysSendBandApp: true,
    resolveScreenFormFactor: function () {
      return isRound ? 'round' : 'square'
    },
    helloTimeoutMs: 6500,
    emitConnectingBeforeHello: true,
    statusPollMs: STATUS_POLL_MS,
    postExecuteSyncMs: POST_EXECUTE_SYNC_MS,
    toastDurationMs: TOAST_DURATION_MS,
    offlineEmptyText: '在手机打开「口袋车控」绑定车辆后即可抬腕控车',
    notConnectedToast: '请先连接手机端口袋车控',
    disconnectedConfirmToast: '连接已断开，操作已取消',
    confirmDefaultBody: function () {
      return '可在手机「车控授权 → 授权确认」关闭二次确认'
    },
    isTransportOnline: function () {
      return !!(bridge && typeof bridge.request === 'function' && bridgeState === 'paired')
    },
    sendWirePayload: function (payload) {
      if (!bridge || typeof bridge.request !== 'function') return
      bridge.request({
        method: 'BAND_MESSAGE',
        payload: JSON.stringify(payload)
      }).then(function (res) {
        if (!res || typeof res !== 'object') return
        if (res.state === 'unpaired') {
          transitionBridgeState('unpaired')
          session.emit()
          return
        }
        if (res.state === 'phone_unreachable') {
          transitionBridgeState('phone_unreachable')
          session.emit()
          return
        }
        if (res.ok && Array.isArray(res.messages)) {
          for (let i = 0; i < res.messages.length; i++) {
            session.onPhoneMessage(res.messages[i])
          }
        }
      }).catch(function () {
        // Handled by requestTimer in wear-session-core if no push arrives.
      })
    },
    sendCancelWirePayload: function (payload) {
      if (!bridge || typeof bridge.request !== 'function') return
      bridge.request({
        method: 'BAND_MESSAGE',
        payload: JSON.stringify(payload)
      }).catch(function () {})
    },
    refreshPlatformAppearance: function (ctx) {
      // Pure-text single-screen Zepp layout: always keep single screen active.
      view.pureTextMode = true
      view.useTwoPage = false
      view.watchPage = 0
      const variant = resolveThemeVariant(ctx.activeTheme, nowDateFn())
      const isDay = ctx.activeTheme.themeId !== 'classic' && variant === 'day'
      view.themeDay = isDay
      view.palette = resolveThemePalette(ctx.activeTheme, variant)
      view.themeSummary = describeThemeSummary(ctx.followPhoneTheme, ctx.activeTheme, variant)
      view.motionDotColor = resolveMotionDotColor(view.motion, isDay)
      const nextRing = resolveCircularOuterRingSpec(isRound, ctx.dialConfig, view, lastCachedOuterRing, isDay)
      if (nextRing.enabled && nextRing.hasTelemetry) {
        lastCachedOuterRing = nextRing
      }
      view.outerRing = nextRing
      const nextSquareDial = resolveSquareWatchDialSpec(isRound, ctx.dialConfig, view, lastCachedSquareDial, isDay)
      if (nextSquareDial.perimeterEnabled && nextSquareDial.hasTelemetry) {
        lastCachedSquareDial = nextSquareDial
      }
      view.squareDial = nextSquareDial
      syncPairingCopy()
    },
    onSavePrefs: function (basePrefs) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        storage.set(PREFS_STORAGE_KEY, JSON.stringify(basePrefs))
      } catch (_e) {}
    },
    onSaveSnapshot: function (snapshotObj) {
      if (!storage || typeof storage.set !== 'function') return
      try {
        storage.set(SNAPSHOT_STORAGE_KEY, JSON.stringify(snapshotObj))
      } catch (_e) {}
    }
  })

  function loadPrefs() {
    if (!storage || typeof storage.get !== 'function') return
    try {
      const raw = storage.get(PREFS_STORAGE_KEY)
      if (!raw) return
      const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
      session.applyPrefsObject(parsed)
    } catch (_e) {}
  }

  function loadCachedSnapshot() {
    if (!storage || typeof storage.get !== 'function' || session.isHandshakeDone()) return
    try {
      const raw = storage.get(SNAPSHOT_STORAGE_KEY)
      if (!raw) return
      const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
      session.applyCachedSnapshotObject(parsed)
    } catch (_e) {}
  }

  function schedulePairPoll() {
    stopPairPoll()
    if (!session.isVisible() || bridgeState !== 'pair_pending') return
    pairPollTimer = schedule(function () {
      pairPollTimer = null
      if (!session.isVisible() || bridgeState !== 'pair_pending') return
      requestPairing(true)
    }, PAIR_POLL_MS)
  }

  function probeBridge() {
    if (!bridge || typeof bridge.request !== 'function') return
    transitionBridgeState('checking')
    session.emit()
    bridge.request({
      method: 'BRIDGE_HELLO',
      deviceName: deviceName,
      deviceSource: deviceSource,
      appVersion: appVersion
    }).then(function (res) {
      if (!session.isVisible()) return
      if (!res || typeof res !== 'object') {
        transitionBridgeState('phone_unreachable')
        session.emit()
        return
      }
      if (res.state === 'paired') {
        bridgeState = 'paired'
        stopPairPoll()
        session.requestHello()
        return
      }
      if (res.state === 'pair_pending') {
        transitionBridgeState('pair_pending')
        session.emit()
        schedulePairPoll()
        return
      }
      if (res.state === 'unpaired') {
        requestPairing(true)
        return
      }
      transitionBridgeState('phone_unreachable')
      session.emit()
    }).catch(function () {
      if (!session.isVisible()) return
      transitionBridgeState('phone_unreachable')
      session.emit()
    })
  }

  function requestPairing(silentIfPending) {
    if (!bridge || typeof bridge.request !== 'function') return
    bridge.request({
      method: 'BRIDGE_PAIR',
      deviceName: deviceName,
      deviceSource: deviceSource
    }).then(function (res) {
      if (!session.isVisible()) return
      if (!res || typeof res !== 'object') {
        transitionBridgeState('phone_unreachable')
        session.emit()
        return
      }
      if (res.state === 'paired') {
        bridgeState = 'paired'
        stopPairPoll()
        session.pulseShort()
        session.requestHello()
        return
      }
      if (res.state === 'pair_denied') {
        transitionBridgeState('pair_denied')
        session.pulseFailure()
        if (res.message) session.showToast(res.message)
        else session.emit()
        return
      }
      if (res.state === 'pair_pending') {
        transitionBridgeState('pair_pending')
        if (!silentIfPending) session.pulseShort()
        session.emit()
        schedulePairPoll()
        return
      }
      transitionBridgeState('phone_unreachable')
      if (!silentIfPending && res.message) session.showToast(res.message)
      else session.emit()
    }).catch(function () {
      if (!session.isVisible()) return
      transitionBridgeState('phone_unreachable')
      session.emit()
    })
  }

  function onSidePush(packet) {
    if (!packet || typeof packet !== 'object') return
    if (packet.type === 'BRIDGE_STATE') {
      if (packet.state === 'unpaired' || packet.state === 'phone_unreachable') {
        transitionBridgeState(packet.state)
        session.emit()
      }
      return
    }
    if (packet.type === 'PHONE_PUSH' && Array.isArray(packet.messages)) {
      for (let i = 0; i < packet.messages.length; i++) {
        session.onPhoneMessage(packet.messages[i])
      }
    }
  }

  function onShow() {
    loadPrefs()
    loadCachedSnapshot()
    session.enterForeground()
    session.rebuildSlots()
    session.emit()
    probeBridge()
  }

  function onHide() {
    stopPairPoll()
    session.leaveForeground()
    if (bridge && typeof bridge.request === 'function') {
      bridge.request({ method: 'BRIDGE_BYE' }).catch(function () {})
    }
  }

  function onDestroy() {
    onHide()
    session.clearToastTimer()
  }

  function tapPairingAction() {
    session.renewKeepScreenOn()
    if (bridgeState === 'unpaired' || bridgeState === 'pair_denied' || bridgeState === 'pair_pending') {
      requestPairing(false)
      return
    }
    probeBridge()
  }

  function tapRefresh() {
    session.renewKeepScreenOn()
    if (bridgeState !== 'paired') {
      probeBridge()
      return
    }
    if (!session.isHandshakeDone()) {
      session.requestHello()
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function tapOpenPhone() {
    session.renewKeepScreenOn()
    if (bridgeState !== 'paired' || !session.isHandshakeDone()) {
      tapRefresh()
      return
    }
    if (view.canOpenPhoneSetup && session.requestOpenPhone()) {
      return
    }
    session.triggerAuthenticatedRefresh()
  }

  function unpairFromPhone() {
    session.renewKeepScreenOn()
    view.settingsOpen = false
    view.themeEditorOpen = false
    view.vehiclePickerOpen = false
    if (bridge && typeof bridge.request === 'function') {
      bridge.request({ method: 'BRIDGE_UNPAIR' }).then(function () {
        transitionBridgeState('unpaired')
        session.showToast('已解除手机绑定')
      }).catch(function () {
        transitionBridgeState('unpaired')
        session.emit()
      })
    } else {
      transitionBridgeState('unpaired')
      session.emit()
    }
  }

  return {
    onShow: onShow,
    onHide: onHide,
    onDestroy: onDestroy,
    onPhoneMessage: session.onPhoneMessage,
    onSidePush: onSidePush,
    tapPairingAction: tapPairingAction,
    tapRefresh: tapRefresh,
    tapOpenPhone: tapOpenPhone,
    openVehiclePicker: session.openVehiclePicker,
    closeVehiclePicker: session.closeVehiclePicker,
    stepPickerFocus: session.stepPickerFocus,
    openSettingsFromPicker: session.openSettingsFromPicker,
    handleHomeLeftSwipe: session.handleHomeLeftSwipe,
    handleSinglePageVerticalSwipe: session.handleSinglePageVerticalSwipe,
    selectVehicle: session.selectVehicle,
    cycleNextVehicle: session.cycleNextVehicle,
    tapSlot: session.tapSlot,
    holdStart: session.holdStart,
    holdCancel: session.holdCancel,
    confirmExecute: session.confirmExecute,
    dismissConfirm: session.dismissConfirm,
    setWatchPage: function () {
      view.pureTextMode = true
      view.useTwoPage = false
      view.watchPage = 0
      session.emit()
    },
    openSettings: session.openSettings,
    closeSettings: session.closeSettings,
    openThemeEditor: session.openThemeEditor,
    closeThemeEditor: session.closeThemeEditor,
    selectThemeSource: session.selectThemeSource,
    selectLocalThemeMode: session.selectLocalThemeMode,
    setHapticsEnabled: session.setHapticsEnabled,
    setLongPressEnabled: session.setLongPressEnabled,
    setTwoPageEnabled: function () {
      view.pureTextMode = true
      view.useTwoPage = false
      view.watchPage = 0
      session.emit()
    },
    unpairFromPhone: unpairFromPhone,
    getState: function () { return Object.assign({}, view) }
  }
}
