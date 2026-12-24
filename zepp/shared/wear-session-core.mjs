// @generated from protocol/wear-garage-session-core.mjs — DO NOT EDIT DIRECTLY.
// Run `node scripts/sync-wear-session-core.mjs` after modifying the canonical source.

// Pure ES2015 shared BandMessage v1 session state machine & protocol helpers for wearable clients.
// Canonical single source of truth synced to vivo/watch/src/lib/wear-session-core.mjs and
// zepp/shared/wear-session-core.mjs via scripts/sync-wear-session-core.mjs.

export const PROTOCOL_VERSION = 1
export const MIN_PHONE_APP = '0.1.14'
export const PHONE_CONFIRM_POLL_MS = 2500
export const REQUEST_TIMEOUT_MS = 9500
export const HOLD_STEP_MS = 140
export const HOLD_STEPS = 5

export const ACTIONS = [
  ['lock', '车锁'],
  ['climate', '空调'],
  ['window_vent', '窗微开'],
  ['trunk', '后备箱'],
  ['find', '寻车'],
  ['window_open', '窗全开'],
  ['window_toggle', '切换车窗'],
  ['heat', '快升温'],
  ['cool', '快降温'],
  ['purify', '净化'],
  ['defrost', '除霜'],
  ['engine', '发动机'],
  ['charge_port', '充电口盖'],
  ['sunroof', '天窗'],
  ['li_remote', '授权驾驶'],
  ['li_frunk', '前备厢'],
  ['li_left', '左侧滑门'],
  ['li_right', '右侧滑门'],
  ['li_wheel', '方向盘加热'],
  ['sentry', '哨兵'],
  ['unlock', '解锁'],
  ['climate_toggle', '空调'],
  ['lynk_unlock', '功能1'],
  ['lynk_window', '功能2'],
  ['lynk_kjck', '功能3'],
  ['lynk_ccqk', '功能4']
]

const WINDOW_ACTIONS = ['window_vent', 'window_open']
const SWITCH_LABELS = {
  li_remote: '授权驾驶',
  li_frunk: '前备厢',
  li_left: '左侧滑门',
  li_right: '右侧滑门',
  li_wheel: '方向盘加热',
  climate: '空调',
  trunk: '后备箱',
  heat: '升温',
  cool: '降温',
  purify: '净化',
  defrost: '除霜',
  engine: '发动机',
  charge_port: '充电口',
  sunroof: '天窗',
  sentry: '哨兵'
}
const BUILTIN_REQUIRED_STATUS = ['GALAXY', 'GEELY']
const UNLOCKED_MOTION = /车锁未关|未上锁|未锁车|未闭锁|车门未锁/
const ALERT_MOTION_RE = /未驻车|未停车|未关|未闭|未锁|开启|打开|已开|充电|充满|快充|慢充|超充|补能|已插枪|行驶|驾驶|移动|异常|故障|告警|警告/

export function maxHomeActions(brand, dial) {
  if (brand === 'JIYUE') return 5
  return dial && typeof dial === 'object' && dial.slots >= 5 ? 5 : 4
}

export function isKnownAction(id) {
  for (let i = 0; i < ACTIONS.length; i++) {
    if (ACTIONS[i][0] === id) return true
  }
  return false
}

export function baseActionLabel(id) {
  for (let i = 0; i < ACTIONS.length; i++) {
    if (ACTIONS[i][0] === id) return ACTIONS[i][1]
  }
  return id
}

function needsDirection(action, hasDirectionMap, tapActions) {
  if (tapActions && tapActions.indexOf(action) !== -1) return false
  if (action === 'lock') return hasDirectionMap
  return WINDOW_ACTIONS.indexOf(action) !== -1 || !!SWITCH_LABELS[action]
}

export function resolveControlDirections(directions, lockState, tapActions) {
  const out = {}
  if (directions && typeof directions === 'object') {
    for (let i = 0; i < ACTIONS.length; i++) {
      const action = ACTIONS[i][0]
      const dir = directions[action]
      const valid = action === 'lock'
        ? (dir === 'lock' || dir === 'unlock')
        : (needsDirection(action, true, tapActions) && (dir === 'open' || dir === 'close'))
      if (valid) out[action] = dir
    }
  } else if (lockState === 'locked' || lockState === 'unlocked') {
    out.lock = lockState === 'locked' ? 'unlock' : 'lock'
  }
  return out
}

export function formatControlLabel(action, direction, lynkLabels) {
  if (lynkLabels && typeof lynkLabels[action] === 'string' && lynkLabels[action]) {
    return lynkLabels[action]
  }
  if (action === 'lock') {
    if (direction === 'lock') return '上锁'
    if (direction === 'unlock') return '解锁'
  }
  if (WINDOW_ACTIONS.indexOf(action) !== -1 && direction === 'close') return '关窗'
  if (SWITCH_LABELS[action] && (direction === 'open' || direction === 'close')) {
    return (direction === 'open' ? '开' : '关') + SWITCH_LABELS[action]
  }
  return baseActionLabel(action)
}

function parseVersionParts(value) {
  const match = typeof value === 'string' && /^(\d+)\.(\d+)\.(\d+)/.exec(value)
  return match ? [Number(match[1]), Number(match[2]), Number(match[3])] : null
}

export function checkCompatibility(reply) {
  if (reply.v !== PROTOCOL_VERSION || reply.protocol !== PROTOCOL_VERSION) {
    return '请将手机和手表更新到配套版本'
  }
  const phone = parseVersionParts(reply.phoneApp)
  if (!phone) return ''
  const min = parseVersionParts(MIN_PHONE_APP)
  for (let i = 0; i < 3; i++) {
    if (phone[i] < min[i]) return '请更新手机端「口袋车控」版本'
    if (phone[i] > min[i]) break
  }
  return ''
}

function validKm(value) {
  return typeof value === 'number' && isFinite(value) && value >= 0 ? Math.round(value) : null
}

function validPercent(value) {
  return typeof value === 'number' && isFinite(value) && value >= 0 && value <= 100 ? Math.round(value) : null
}

export function normalizeAutoExit(seconds) {
  if (typeof seconds !== 'number' || !isFinite(seconds)) return 30
  const rounded = Math.round(seconds)
  if (rounded <= 0) return 0
  return Math.max(10, Math.min(60, rounded))
}

function isExecutionSuccessStatus(status) {
  return status === 'dispatched' || status === 'waiting_unlock' || status === 'triggered' || status === 'ok' || status === 'ready'
}

export function formatVehicleDisplay(rawVehicle, brand, dial) {
  const data = rawVehicle && typeof rawVehicle === 'object' ? rawVehicle : {}
  const totalKm = validKm(data.totalKm)
  const rawElectricKm = validKm(data.electricKm)
  const electricKm = rawElectricKm !== null
    ? rawElectricKm
    : (dial && typeof dial === 'object' ? validKm(dial.evKm) : null)
  const fuelKm = validKm(data.fuelKm)
  const electricPercent = validPercent(data.electricPercent)
  const fuelPercent = validPercent(data.fuelPercent)
  const showBars = !(dial && dial.bars === false)

  let heroValue = '—'
  let heroUnit = 'km'
  if (dial && dial.hero === 'elec_pct' && electricPercent !== null) {
    heroValue = String(electricPercent)
    heroUnit = '%'
  } else if (totalKm !== null) {
    heroValue = String(totalKm)
  } else if (rawElectricKm !== null && fuelKm !== null) {
    heroValue = String(rawElectricKm + fuelKm)
  } else if (rawElectricKm !== null && fuelKm === null) {
    heroValue = String(rawElectricKm)
  } else if (rawElectricKm === null && electricPercent === null && fuelKm !== null) {
    heroValue = String(fuelKm)
  } else if (electricPercent !== null && fuelPercent === null && fuelKm === null) {
    heroValue = String(electricPercent)
    heroUnit = '%'
  }

  const energyItems = []
  if (showBars && (electricKm !== null || electricPercent !== null)) {
    const label = electricKm !== null
      ? ('电 ' + electricKm + ' km' + (electricPercent !== null ? ' · ' + electricPercent + '%' : ''))
      : ('电量 ' + electricPercent + '%')
    const compactValue = electricKm !== null ? (electricKm + ' km') : (electricPercent + '%')
    energyItems.push({
      id: 'electric',
      text: label,
      compactValue: compactValue,
      percent: electricPercent !== null ? electricPercent : 0,
      hasBar: electricPercent !== null
    })
  }
  if (showBars && (fuelKm !== null || fuelPercent !== null)) {
    const label = fuelKm !== null
      ? ('油 ' + fuelKm + ' km' + (fuelPercent !== null ? ' · ' + fuelPercent + '%' : ''))
      : ('油量 ' + fuelPercent + '%')
    const compactValue = fuelKm !== null ? (fuelKm + ' km') : (fuelPercent + '%')
    energyItems.push({
      id: 'fuel',
      text: label,
      compactValue: compactValue,
      percent: fuelPercent !== null ? fuelPercent : 0,
      hasBar: fuelPercent !== null
    })
  }

  const rawMotion = typeof data.motion === 'string' ? data.motion.trim() : ''
  const ignoredMotions = ['', '状态未知', '未知', '--', '—']
  const minMeta = !!(dial && dial.meta === 'min')
  const motion = (minMeta && !ALERT_MOTION_RE.test(String(rawMotion || '').replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, '')))
    ? ''
    : (BUILTIN_REQUIRED_STATUS.indexOf(brand) === -1 && ignoredMotions.indexOf(rawMotion) !== -1
        ? ''
        : (rawMotion || '状态未知'))

  const updatedLabel = typeof data.updatedLabel === 'string' && data.updatedLabel.trim()
    ? data.updatedLabel.trim()
    : '等待车况'

  return {
    heroValue: heroValue,
    heroUnit: heroValue === '—' ? '' : heroUnit,
    energyItems: energyItems,
    motion: motion,
    updatedLabel: updatedLabel,
    hasReading: (typeof data.updatedAt === 'number' && data.updatedAt > 0) || heroValue !== '—' || energyItems.length > 0
  }
}

export function createWearGarageSession(options) {
  const cfg = options || {}
  const view = cfg.view
  const isLite = !!cfg.lite
  const classicTheme = cfg.classicTheme
  const readThemeConfig = cfg.readThemeConfig
  const groupSlotRows = cfg.groupSlotRows
  const resolveActionIcon = cfg.resolveActionIcon
  const resolveConfirmIcon = cfg.resolveConfirmIcon || cfg.resolveActionIcon
  const refreshPlatformAppearance = cfg.refreshPlatformAppearance || function () {}
  const cloneExtraViewArrays = cfg.cloneExtraViewArrays || function () {}
  const isTransportOnline = cfg.isTransportOnline
  const sendWirePayload = cfg.sendWirePayload
  const sendCancelWirePayload = cfg.sendCancelWirePayload || cfg.sendWirePayload
  const onRequestTimeout = cfg.onRequestTimeout || function () { return false }
  const onSavePrefs = cfg.onSavePrefs || function () {}
  const onSaveSnapshot = cfg.onSaveSnapshot || function () {}
  const onHandshakeResult = cfg.onHandshakeResult || function () {}
  const confirmDefaultBody = cfg.confirmDefaultBody || function (bName, actionLabel) {
    return '将向' + (bName || '手机') + '发送「' + actionLabel + '」指令'
  }

  const haptics = cfg.haptics || null
  const brightness = cfg.brightness || null
  const onRender = typeof cfg.onRender === 'function' ? cfg.onRender : function () {}
  const schedule = typeof cfg.schedule === 'function'
    ? cfg.schedule
    : function (fn, ms) { return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null }
  const cancelSchedule = typeof cfg.cancelSchedule === 'function'
    ? cfg.cancelSchedule
    : function (handle) {
      if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
    }
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }

  const appVersion = typeof cfg.appVersion === 'string' ? cfg.appVersion.trim() : ''
  const alwaysSendBandApp = !!cfg.alwaysSendBandApp
  const helloTimeoutMs = typeof cfg.helloTimeoutMs === 'number' ? cfg.helloTimeoutMs : 5000
  const emitConnectingBeforeHello = !!cfg.emitConnectingBeforeHello
  const statusPollMs = typeof cfg.statusPollMs === 'number' ? cfg.statusPollMs : 30000
  const postExecuteSyncMs = typeof cfg.postExecuteSyncMs === 'number' ? cfg.postExecuteSyncMs : 1500
  const toastDurationMs = typeof cfg.toastDurationMs === 'number' ? cfg.toastDurationMs : 2800
  const offlineEmptyText = cfg.offlineEmptyText || '在手机打开「口袋车控」绑定车辆后即可抬腕控车'
  const notConnectedToast = cfg.notConnectedToast || '请先连接手机端口袋车控'
  const disconnectedConfirmToast = cfg.disconnectedConfirmToast || '连接已断开，操作已取消'

  let seq = 1
  let visible = false
  let handshakeDone = false
  let hapticsEnabled = true
  let triggerMode = 'dialog'
  let followPhoneTheme = true
  let phoneTheme = Object.assign({}, classicTheme)
  let localTheme = Object.assign({}, classicTheme)
  let twoPage = false
  let bandDisplayRevision = 0
  let bandDisplayDirty = false
  let dialConfig = null

  let features = ['confirm', 'cancel', 'refresh']
  let brand = ''
  let brandName = ''
  let pendingReq = null
  let autoExecuteAction = ''
  let lastSentExecuteToken = ''
  let waitingUnlockToken = ''
  let waitingUnlockTimer = null
  let requestTimer = null
  let pollTimer = null
  let toastTimer = null
  let keepScreenTimer = null
  let holdTimer = null
  let holdStep = 0

  let mappedActions = []
  let availableActions = []
  let tapActions = []
  let blockedReasons = {}
  let controlDirections = {}
  let controlStates = {}
  let lynkLabels = {}
  let lockState = ''
  let phoneConfirmation = false
  let controlPending = false
  let controlNotice = ''
  let compatibilityError = ''
  let hasVehicleReading = false

  function nextId(prefix) {
    const id = prefix + '_' + String(seq) + '_' + String(clock() % 1000000)
    seq = seq >= 99999 ? 1 : seq + 1
    return id
  }

  function activeThemeConfig() {
    if (isLite) return classicTheme
    return followPhoneTheme ? phoneTheme : localTheme
  }

  function refreshAppearanceState() {
    const activeTheme = activeThemeConfig()
    view.useTwoPage = twoPage
    view.followPhoneTheme = followPhoneTheme
    view.activeThemeId = activeTheme.themeId
    view.activeThemeMode = activeTheme.mode
    view.activeThemeVariant = activeTheme.variant
    view.showTitle = !(dialConfig && dialConfig.title === false)
    view.showSettings = !(dialConfig && dialConfig.settings === false)
    if (!view.showSettings && view.settingsOpen && !view.needsPairingCard) {
      view.settingsOpen = false
      view.themeEditorOpen = false
    }
    view.textScale = dialConfig && (dialConfig.scale === 'S' || dialConfig.scale === 'L') ? dialConfig.scale : 'M'
    view.hapticsEnabled = hapticsEnabled
    view.longPressEnabled = triggerMode === 'long_press'
    refreshPlatformAppearance({
      activeTheme: activeTheme,
      followPhoneTheme: followPhoneTheme,
      dialConfig: dialConfig
    })
  }

  function emit() {
    refreshAppearanceState()
    const snapshot = Object.assign({}, view)
    cloneExtraViewArrays(snapshot)
    onRender(snapshot)
  }

  function savePrefs() {
    onSavePrefs({
      followPhoneTheme: followPhoneTheme,
      phoneTheme: phoneTheme,
      localTheme: localTheme,
      twoPage: twoPage,
      bandDisplayRevision: bandDisplayRevision,
      hapticsEnabled: hapticsEnabled,
      triggerMode: triggerMode
    })
  }

  function applyPrefsObject(parsed) {
    if (!parsed || typeof parsed !== 'object') return false
    if (!isLite) {
      if (typeof parsed.followPhoneTheme === 'boolean') followPhoneTheme = parsed.followPhoneTheme
      const savedPhoneTheme = readThemeConfig(parsed.phoneTheme)
      if (savedPhoneTheme) phoneTheme = savedPhoneTheme
      const savedLocalTheme = readThemeConfig(parsed.localTheme)
      if (savedLocalTheme) localTheme = savedLocalTheme
    }
    if (typeof parsed.twoPage === 'boolean') twoPage = parsed.twoPage
    if (typeof parsed.bandDisplayRevision === 'number' && parsed.bandDisplayRevision >= 0) {
      bandDisplayRevision = Math.floor(parsed.bandDisplayRevision)
    }
    if (typeof parsed.hapticsEnabled === 'boolean') hapticsEnabled = parsed.hapticsEnabled
    if (parsed.triggerMode === 'long_press' || parsed.triggerMode === 'dialog') {
      triggerMode = parsed.triggerMode
    }
    return true
  }

  function applyCachedSnapshotObject(parsed) {
    if (!parsed || typeof parsed !== 'object' || handshakeDone) return false
    if (typeof parsed.brand === 'string' && parsed.brand) brand = parsed.brand
    if (typeof parsed.vehicleName === 'string' && parsed.vehicleName.trim()) {
      view.vehicleName = parsed.vehicleName.trim().slice(0, 24)
    }
    if (parsed.dial && typeof parsed.dial === 'object') dialConfig = parsed.dial
    if (parsed.controlLabels && typeof parsed.controlLabels === 'object') lynkLabels = parsed.controlLabels
    if (Array.isArray(parsed.mapped)) {
      mappedActions = parsed.mapped.filter(function (id, idx) {
        return typeof id === 'string' && parsed.mapped.indexOf(id) === idx && isKnownAction(id)
      }).slice(0, maxHomeActions(brand, dialConfig))
    }
    const formatted = formatVehicleDisplay(parsed.vehicle, brand, dialConfig)
    if (!formatted.hasReading) return false
    hasVehicleReading = true
    view.heroValue = formatted.heroValue
    view.heroUnit = formatted.heroUnit
    view.energyItems = formatted.energyItems
    view.motion = formatted.motion
    view.updatedText = '缓存 · ' + formatted.updatedLabel
    view.isCached = true
    return true
  }

  function saveCachedSnapshot(vehicleObj) {
    if (!vehicleObj) return
    onSaveSnapshot({
      brand: brand,
      vehicleName: view.vehicleName,
      mapped: mappedActions,
      controlLabels: lynkLabels,
      dial: dialConfig,
      vehicle: vehicleObj
    })
  }

  function pulseShort() {
    if (!hapticsEnabled || !haptics || typeof haptics.short !== 'function') return
    try { haptics.short() } catch (_e) {}
  }

  function pulseFailure() {
    if (!hapticsEnabled || !haptics || typeof haptics.short !== 'function') return
    try {
      haptics.short()
      schedule(function () {
        try { haptics.short() } catch (_e) {}
      }, 180)
    } catch (_e) {}
  }

  function showToast(text) {
    if (!text) return
    cancelSchedule(toastTimer)
    view.toastText = text
    emit()
    toastTimer = schedule(function () {
      toastTimer = null
      view.toastText = ''
      emit()
    }, toastDurationMs)
  }

  function renewKeepScreenOn() {
    if (!visible || !brightness || typeof brightness.setKeepScreenOn !== 'function') return
    cancelSchedule(keepScreenTimer)
    try { brightness.setKeepScreenOn(true) } catch (_e) {}
    keepScreenTimer = schedule(function () {
      keepScreenTimer = null
      try { brightness.setKeepScreenOn(false) } catch (_e) {}
    }, 90000)
  }

  function releaseKeepScreenOn() {
    cancelSchedule(keepScreenTimer)
    keepScreenTimer = null
    if (!brightness || typeof brightness.setKeepScreenOn !== 'function') return
    try { brightness.setKeepScreenOn(false) } catch (_e) {}
  }

  function clearHold() {
    cancelSchedule(holdTimer)
    holdTimer = null
    holdStep = 0
    if (view.holdingAction || view.holdProgress > 0) {
      view.holdingAction = ''
      view.holdProgress = 0
    }
  }

  function clearPendingRequest() {
    cancelSchedule(requestTimer)
    requestTimer = null
    pendingReq = null
    view.refreshing = false
  }

  function clearConfirmOverlay() {
    view.confirmVisible = false
    view.confirmToken = ''
    view.confirmAction = ''
    view.confirmActionLabel = ''
    view.confirmTitle = ''
    view.confirmBody = ''
    view.executing = false
  }

  function rebuildSlots() {
    refreshAppearanceState()
    const online = isTransportOnline() && handshakeDone
    const rows = []
    const limit = maxHomeActions(brand, dialConfig)
    const dedicatedUnlock = mappedActions.indexOf('unlock') !== -1
    const unlockedByMotion = typeof view.motion === 'string' && UNLOCKED_MOTION.test(view.motion)
    const vehicleUnlocked = lockState === 'unlocked' || unlockedByMotion

    for (let i = 0; i < mappedActions.length && i < limit; i++) {
      const action = mappedActions[i]
      const dir = controlDirections[action] || ''
      const label = formatControlLabel(action, dir, lynkLabels)
      const state = controlStates[action] || ''
      const isAvailable = online && !controlPending && availableActions.indexOf(action) !== -1
      const isLoading = state === 'loading' || (view.executing && view.confirmAction === action)
      const blocked = blockedReasons[action] || ''
      let hint = ''
      if (isLoading) hint = '执行中'
      else if (phoneConfirmation) hint = '待手机确认'
      else if (state === 'state_unknown' || (state === 'unknown' && action.indexOf('lynk_') !== 0)) hint = '状态未知'
      else if (!online) hint = '未连接'
      else if (!isAvailable && blocked) hint = blocked.slice(0, 6)
      else if (action === 'lock' && (lockState === 'locked' || vehicleUnlocked)) {
        hint = vehicleUnlocked ? '当前未锁' : '当前已锁'
      } else if (dir === 'close') {
        hint = '当前已开'
      }
      const isActive = dir === 'close' || (action === 'lock' && vehicleUnlocked)
      rows.push({
        id: action,
        label: label,
        hint: hint,
        icon: resolveActionIcon(action, dir, lynkLabels[action] || '', dedicatedUnlock, view.themeDay),
        ready: isAvailable && !isLoading,
        active: isActive,
        loading: isLoading
      })
    }
    view.slots = rows
    view.slotRows = groupSlotRows(rows)

    if (view.confirmVisible && view.confirmAction) {
      const activeDir = controlDirections[view.confirmAction] || ''
      view.confirmIcon = resolveConfirmIcon(
        view.confirmAction,
        activeDir,
        lynkLabels[view.confirmAction] || '',
        dedicatedUnlock,
        view.themeDay
      )
    }

    const readOnlyNotice = controlNotice === '当前品牌仅支持读取车况'
    const canOpenPhone = online && !compatibilityError && !readOnlyNotice && features.indexOf('open_phone') !== -1
    const targetBrand = brandName || '官方'
    view.hasVehicleData = hasVehicleReading
    view.canOpenPhoneSetup = canOpenPhone
    view.needsSetupCard = !hasVehicleReading && rows.length === 0

    if (compatibilityError) {
      view.emptyText = compatibilityError
      view.emptySubText = '请将手机与穿戴端更新至配套版本'
      view.setupTitle = '版本需更新'
      view.setupHint = compatibilityError
      view.setupActionLabel = '重新检测'
    } else if (controlNotice) {
      view.emptyText = controlNotice
      view.emptySubText = readOnlyNotice ? '点此刷新车况' : (canOpenPhone ? '点此在手机打开口袋车控' : '点此重新同步手机车况')
      view.setupTitle = online ? (readOnlyNotice ? '暂无官方车况' : '正在同步车况') : '待连接手机端'
      view.setupHint = controlNotice
      view.setupActionLabel = canOpenPhone ? '在手机上打开' : '刷新同步'
    } else if (!online) {
      view.emptyText = offlineEmptyText
      view.emptySubText = '打开手机「口袋车控」后点此刷新（下载：otrong.com）'
      view.setupTitle = '待连接手机端'
      view.setupHint = offlineEmptyText + '（手机端下载：otrong.com）'
      view.setupActionLabel = '刷新连接状态'
    } else {
      view.emptyText = '请在手机「口袋车控」添加' + targetBrand + '组件'
      view.emptySubText = canOpenPhone ? '点此在手机弹出绑定通知或直达配置' : '添加组件后点此重新同步'
      view.setupTitle = '手机已连接 · 待绑车'
      view.setupHint = '请在手机「口袋车控」添加' + targetBrand + '车控小组件，完成后车况将自动同步'
      view.setupActionLabel = canOpenPhone ? '在手机上打开' : '刷新同步'
    }
  }

  function sendRequest(payload, timeoutMs) {
    if (!isTransportOnline()) return false
    clearPendingRequest()
    pendingReq = payload
    const effectiveTimeout = timeoutMs || REQUEST_TIMEOUT_MS
    requestTimer = schedule(function () {
      requestTimer = null
      const timedOut = pendingReq
      pendingReq = null
      autoExecuteAction = ''
      view.refreshing = false
      view.executing = false
      const handledByAdapter = !!onRequestTimeout(effectiveTimeout)
      rebuildSlots()
      if (handledByAdapter) {
        showToast('蓝牙连接已断开，正在等待手机自动重连')
      } else if (timedOut && (timedOut.type === 'prepare' || timedOut.type === 'execute' || timedOut.type === 'refresh')) {
        pulseFailure()
        showToast(timedOut.type === 'execute' ? '未收到手机回执，请核对车辆状态' : '手机响应超时，请重试')
      } else {
        emit()
      }
    }, effectiveTimeout)
    sendWirePayload(payload)
    return true
  }

  function stopStatusPoll() {
    cancelSchedule(pollTimer)
    pollTimer = null
  }

  function scheduleStatusPoll(delayMs) {
    stopStatusPoll()
    if (!visible || !isTransportOnline() || !handshakeDone || compatibilityError) return
    const wait = typeof delayMs === 'number'
      ? delayMs
      : (phoneConfirmation ? PHONE_CONFIRM_POLL_MS : statusPollMs)
    pollTimer = schedule(function () {
      pollTimer = null
      if (!visible || !isTransportOnline() || !handshakeDone || pendingReq || view.confirmVisible) {
        scheduleStatusPoll()
        return
      }
      requestStatus()
    }, wait)
  }

  function requestHello() {
    if (!isTransportOnline()) return
    if (emitConnectingBeforeHello) {
      view.connectionText = '握手中'
      emit()
    }
    const req = {
      v: PROTOCOL_VERSION,
      id: nextId('hello'),
      type: 'hello',
      minPhoneApp: MIN_PHONE_APP
    }
    if (alwaysSendBandApp || appVersion) req.bandApp = appVersion
    if (isLite) req.lite = true
    sendRequest(req, helloTimeoutMs)
  }

  function requestStatus() {
    if (!isTransportOnline() || !handshakeDone) return
    const req = {
      v: PROTOCOL_VERSION,
      id: nextId('status'),
      type: 'status'
    }
    if (!isLite) req.themeDay = view.themeDay
    if (bandDisplayDirty && features.indexOf('band_display') !== -1) {
      req.bandDisplay = { twoPage: twoPage, revision: bandDisplayRevision }
      bandDisplayDirty = false
    }
    sendRequest(req, REQUEST_TIMEOUT_MS)
  }

  function applyRemoteSettings(msg) {
    let changed = false
    if (typeof msg.haptics === 'boolean' && hapticsEnabled !== msg.haptics) {
      hapticsEnabled = msg.haptics
      changed = true
    }
    if (msg.trigger === 'long_press' || msg.trigger === 'dialog') {
      if (triggerMode !== msg.trigger) {
        triggerMode = msg.trigger
        changed = true
      }
    }
    if (!isLite && msg.theme && typeof msg.theme === 'object') {
      const parsedTheme = readThemeConfig(msg.theme)
      if (parsedTheme && (!phoneTheme
          || phoneTheme.themeId !== parsedTheme.themeId
          || phoneTheme.mode !== parsedTheme.mode
          || phoneTheme.variant !== parsedTheme.variant
          || phoneTheme.dayStartMinute !== parsedTheme.dayStartMinute
          || phoneTheme.nightStartMinute !== parsedTheme.nightStartMinute)) {
        phoneTheme = parsedTheme
        changed = true
      }
    }
    if (msg.bandDisplay && typeof msg.bandDisplay === 'object'
        && typeof msg.bandDisplay.twoPage === 'boolean'
        && typeof msg.bandDisplay.revision === 'number') {
      const remoteRev = Math.floor(msg.bandDisplay.revision)
      if (!bandDisplayDirty && remoteRev >= bandDisplayRevision) {
        if (twoPage !== msg.bandDisplay.twoPage || bandDisplayRevision !== remoteRev) {
          twoPage = msg.bandDisplay.twoPage
          bandDisplayRevision = remoteRev
          changed = true
        }
      }
    }
    if (msg.dial && typeof msg.dial === 'object') {
      dialConfig = msg.dial
    }
    if (changed) savePrefs()
  }

  function applyStatePayload(msg) {
    if (typeof msg.brand === 'string') brand = msg.brand
    if (typeof msg.brandName === 'string') brandName = msg.brandName
    applyRemoteSettings(msg)

    if (typeof msg.vehicleName === 'string' && msg.vehicleName.trim()) {
      view.vehicleName = msg.vehicleName.trim().slice(0, 24)
    }
    let vehicleToPersist = null
    if (msg.vehicle && typeof msg.vehicle === 'object') {
      const formatted = formatVehicleDisplay(msg.vehicle, brand, dialConfig)
      if (formatted.hasReading) hasVehicleReading = true
      view.heroValue = formatted.heroValue
      view.heroUnit = formatted.heroUnit
      view.energyItems = formatted.energyItems
      view.motion = formatted.motion
      view.isCached = !!msg.vehicleCached
      view.updatedText = (view.isCached ? '缓存 · ' : '') + formatted.updatedLabel
      if (formatted.hasReading) vehicleToPersist = msg.vehicle
    }

    const hasStateSnapshot = Array.isArray(msg.mapped) || Array.isArray(msg.available) || !!msg.vehicle
    const limit = maxHomeActions(brand, dialConfig)
    if (Array.isArray(msg.tapActions)) {
      tapActions = msg.tapActions.filter(function (id) { return typeof id === 'string' && isKnownAction(id) })
    } else if (hasStateSnapshot) {
      tapActions = []
    }
    if (Array.isArray(msg.mapped)) {
      mappedActions = msg.mapped.filter(function (id, idx) {
        return typeof id === 'string' && msg.mapped.indexOf(id) === idx && isKnownAction(id)
      }).slice(0, limit)
    }
    if (Array.isArray(msg.available)) {
      availableActions = msg.available.filter(function (id) { return typeof id === 'string' && isKnownAction(id) })
    } else if (hasStateSnapshot) {
      availableActions = []
    }
    if (msg.blocked && typeof msg.blocked === 'object') blockedReasons = msg.blocked
    else if (hasStateSnapshot) blockedReasons = {}
    if (typeof msg.lockState === 'string') lockState = msg.lockState
    else if (hasStateSnapshot) lockState = ''
    if (msg.controlDirections || typeof msg.lockState === 'string' || hasStateSnapshot) {
      controlDirections = resolveControlDirections(msg.controlDirections, lockState, tapActions)
    }
    if (msg.controlStates && typeof msg.controlStates === 'object') controlStates = msg.controlStates
    else if (hasStateSnapshot) controlStates = {}
    if (typeof msg.controlNotice === 'string') controlNotice = msg.controlNotice
    else if (hasStateSnapshot) controlNotice = ''
    if (typeof msg.phoneConfirmation === 'boolean') phoneConfirmation = msg.phoneConfirmation
    if (typeof msg.controlPending === 'boolean') controlPending = msg.controlPending

    lynkLabels = {}
    if (msg.controlLabels && typeof msg.controlLabels === 'object') {
      for (let i = 0; i < mappedActions.length; i++) {
        const key = mappedActions[i]
        const isLynkSlot = key.indexOf('lynk_') === 0
        if (isLynkSlot && (brand !== 'LYNKCO' || controlStates[key] === 'unknown')) continue
        const rawLabel = msg.controlLabels[key]
        if (typeof rawLabel === 'string') {
          const trimmed = rawLabel.trim()
          if (trimmed && Array.from(trimmed).length <= 4 && !/^功能[1-4]$/.test(trimmed) && trimmed !== '待验证') {
            lynkLabels[key] = trimmed
          }
        }
      }
    }
    if (vehicleToPersist) saveCachedSnapshot(vehicleToPersist)
    rebuildSlots()
  }

  let lastExecuteToken = ''
  let waitingUnlockCancelToken = ''
  let waitingUnlockExpireTimer = null

  function armWaitingUnlockToken(token) {
    cancelSchedule(waitingUnlockExpireTimer)
    waitingUnlockCancelToken = (typeof token === 'string' && token.length === 36)
      ? token : '00000000-0000-4000-8000-6c6f636b6564'
    view.waitingUnlockCancelable = true
    waitingUnlockExpireTimer = schedule(() => {
      waitingUnlockCancelToken = ''
      waitingUnlockExpireTimer = null
      view.waitingUnlockCancelable = false
      emit()
    }, 60000)
  }

  function clearWaitingUnlockToken() {
    cancelSchedule(waitingUnlockExpireTimer)
    waitingUnlockExpireTimer = null
    waitingUnlockCancelToken = ''
    view.waitingUnlockCancelable = false
  }

  function cancelWaitingUnlock() {
    const token = waitingUnlockCancelToken
    if (!token) return false
    clearWaitingUnlockToken()
    if (isTransportOnline() && features.indexOf('cancel') !== -1) {
      sendCancelWirePayload({ v: PROTOCOL_VERSION, id: nextId('cancel'), type: 'cancel', token: token })
    }
    pulseShort()
    showToast('已取消手机锁屏待续发操作')
    emit()
    scheduleStatusPoll(postExecuteSyncMs)
    return true
  }

  function sendExecuteToken(actionId, token) {
    lastExecuteToken = token || ''
    view.executing = true
    rebuildSlots()
    emit()
    const payload = {
      v: PROTOCOL_VERSION,
      id: nextId('exec'),
      type: 'execute',
      action: actionId,
      token: token,
      compactAck: features.indexOf('compact_execute_ack') !== -1
    }
    if (features.indexOf('waiting_unlock') !== -1) {
      payload.supportsWaitingUnlock = true
    }
    sendRequest(payload, 12000)
  }

  function onPhoneMessage(rawText) {
    let msg
    try {
      msg = typeof rawText === 'string' ? JSON.parse(rawText) : rawText
    } catch (_e) {
      return
    }
    if (!msg || typeof msg !== 'object' || msg.v !== PROTOCOL_VERSION) return

    if (msg.type === 'config') {
      const hasBrand = typeof msg.brand === 'string' && msg.brand.length > 0
      const brandChanged = hasBrand && msg.brand !== brand
      const prevRev = dialConfig && typeof dialConfig.rev === 'number' ? dialConfig.rev : -1
      if (brandChanged) {
        clearHold()
        autoExecuteAction = ''
        brand = msg.brand
        brandName = typeof msg.brandName === 'string' ? msg.brandName : ''
        if (pendingReq && pendingReq.type !== 'hello') {
          clearPendingRequest()
        }
        clearConfirmOverlay()
        mappedActions = []
        availableActions = []
        tapActions = []
        blockedReasons = {}
        lockState = ''
        controlDirections = {}
        controlStates = {}
        lynkLabels = {}
        phoneConfirmation = false
        controlPending = false
        controlNotice = '正在同步' + (brandName || '车辆') + '车况…'
        hasVehicleReading = false
        dialConfig = null
        view.vehicleName = brandName || '我的座驾'
        view.heroValue = '--'
        view.heroUnit = 'km'
        view.energyItems = []
        view.motion = ''
        view.isCached = false
        view.updatedText = '同步中'
      } else if (hasBrand && typeof msg.brandName === 'string') {
        brandName = msg.brandName
      }
      applyRemoteSettings(msg)
      rebuildSlots()
      emit()
      const dialChanged = !!(msg.dial && typeof msg.dial === 'object' && msg.dial.rev !== prevRev)
      if (brandChanged && isTransportOnline() && handshakeDone) {
        requestStatus()
      } else if (dialChanged && isTransportOnline() && handshakeDone && !pendingReq && !view.confirmVisible) {
        requestStatus()
      }
      return
    }

    const active = pendingReq
    if (active && msg.id === active.id) {
      clearPendingRequest()
    }

    if (msg.error) {
      autoExecuteAction = ''
      view.executing = false
      pulseFailure()
      showToast('手机处理异常 (' + String(msg.error) + ')')
      rebuildSlots()
      emit()
      scheduleStatusPoll()
      return
    }

    if (msg.type === 'hello-reply') {
      compatibilityError = checkCompatibility(msg)
      if (typeof msg.brand === 'string') brand = msg.brand
      if (typeof msg.brandName === 'string') brandName = msg.brandName
      if (Array.isArray(msg.features)) features = msg.features.slice()
      applyRemoteSettings(msg)
      handshakeDone = !compatibilityError
      view.connectionOnline = handshakeDone
      view.connectionText = handshakeDone ? '已连接' : '版本不匹配'
      onHandshakeResult(handshakeDone, brandName)
      rebuildSlots()
      emit()
      if (handshakeDone) requestStatus()
      return
    }

    if (msg.type === 'execute_ack') {
      autoExecuteAction = ''
      clearConfirmOverlay()
      if (msg.status === 'waiting_unlock') armWaitingUnlockToken(lastExecuteToken)
      else clearWaitingUnlockToken()
      const ok = isExecutionSuccessStatus(msg.status)
      if (ok) pulseShort()
      else pulseFailure()
      showToast(msg.message || (ok ? '指令已发送' : '车控未执行'))
      rebuildSlots()
      emit()
      scheduleStatusPoll(postExecuteSyncMs)
      return
    }

    if (msg.type === 'reply') {
      applyStatePayload(msg)
      const status = msg.status || ''
      if (status === 'confirm' && typeof msg.token === 'string' && msg.token.length === 36) {
        const actionId = (active && active.action) || (typeof msg.action === 'string' ? msg.action : '')
        const dir = (active && active.controlDirection) || controlDirections[actionId] || ''
        const actionLabel = actionId ? formatControlLabel(actionId, dir, lynkLabels) : '车控操作'
        if (autoExecuteAction && autoExecuteAction === actionId) {
          autoExecuteAction = ''
          view.confirmAction = actionId
          view.confirmActionLabel = actionLabel
          view.confirmToken = msg.token
          sendExecuteToken(actionId, msg.token)
          return
        }
        autoExecuteAction = ''
        const dedicatedUnlock = mappedActions.indexOf('unlock') !== -1
        view.confirmVisible = true
        view.confirmAction = actionId
        view.confirmActionLabel = actionLabel
        view.confirmIcon = resolveConfirmIcon(actionId, dir, lynkLabels[actionId] || '', dedicatedUnlock, view.themeDay)
        view.confirmToken = msg.token
        view.confirmTitle = '确认' + actionLabel + '？'
        view.confirmBody = msg.message || confirmDefaultBody(brandName, actionLabel)
        view.executing = false
        pulseShort()
        emit()
        return
      }
      autoExecuteAction = ''
      if (status === 'phone_confirm') {
        view.executing = false
        view.confirmVisible = false
        pulseShort()
        showToast(msg.message || '请在手机弹窗中确认操作')
        scheduleStatusPoll(PHONE_CONFIRM_POLL_MS)
        return
      }
      if (active && active.type === 'execute') {
        clearConfirmOverlay()
        if (status === 'waiting_unlock') armWaitingUnlockToken(lastExecuteToken)
        else clearWaitingUnlockToken()
        const ok = isExecutionSuccessStatus(status)
        if (ok) pulseShort()
        else pulseFailure()
        showToast(msg.message || (ok ? '指令已发送' : '操作未执行'))
        scheduleStatusPoll(postExecuteSyncMs)
        return
      }
      if (active && active.type === 'prepare' && status !== 'confirm') {
        pulseFailure()
        showToast(msg.message || '当前不可执行该操作')
      } else if (active && active.type === 'open_phone') {
        pulseShort()
        showToast(msg.message || '已向手机发送设置提示，请在手机查看')
      } else if (active && active.type === 'refresh') {
        if (status === 'refreshed' || status === 'ready') {
          pulseShort()
          showToast(msg.message || '车况已刷新')
        } else {
          pulseFailure()
          showToast(msg.message || '刷新未完成')
        }
      }
      emit()
      scheduleStatusPoll()
    }
  }

  function resetHandshakeAndTransientState() {
    clearHold()
    autoExecuteAction = ''
    stopStatusPoll()
    clearPendingRequest()
    handshakeDone = false
    view.connectionOnline = false
    clearConfirmOverlay()
  }

  function cancelActiveConfirmation(sendCancelPacket) {
    const token = view.confirmToken
    clearConfirmOverlay()
    if (sendCancelPacket && token && token.length === 36 && isTransportOnline() && features.indexOf('cancel') !== -1) {
      sendCancelWirePayload({ v: PROTOCOL_VERSION, id: nextId('cancel'), type: 'cancel', token: token })
    }
    rebuildSlots()
    emit()
    scheduleStatusPoll()
  }

  function enterForeground() {
    visible = true
    renewKeepScreenOn()
  }

  function leaveForeground() {
    visible = false
    clearHold()
    autoExecuteAction = ''
    stopStatusPoll()
    if (view.confirmVisible) cancelActiveConfirmation(true)
    clearPendingRequest()
    releaseKeepScreenOn()
  }

  function clearToastTimer() {
    cancelSchedule(toastTimer)
    toastTimer = null
  }

  function triggerAuthenticatedRefresh() {
    if (pendingReq || view.executing) return
    view.refreshing = true
    emit()
    if (features.indexOf('refresh') !== -1) {
      sendRequest({ v: PROTOCOL_VERSION, id: nextId('refresh'), type: 'refresh' }, 14000)
    } else {
      requestStatus()
    }
  }

  function requestOpenPhone() {
    renewKeepScreenOn()
    if (!isTransportOnline() || !handshakeDone) {
      showToast(notConnectedToast)
      return false
    }
    if (pendingReq || view.executing || view.confirmVisible) return false
    if (features.indexOf('open_phone') !== -1) {
      return sendRequest({ v: PROTOCOL_VERSION, id: nextId('open'), type: 'open_phone' }, REQUEST_TIMEOUT_MS)
    }
    showToast('请在手机打开「口袋车控」完成车辆组件绑定')
    triggerAuthenticatedRefresh()
    return true
  }

  function dispatchPrepare(actionId, autoExec) {
    if (!actionId || !isTransportOnline() || !handshakeDone) {
      showToast(notConnectedToast)
      return false
    }
    if (pendingReq || view.executing || view.confirmVisible) return false
    if (phoneConfirmation) {
      showToast('请在手机弹窗中确认上一项操作')
      return false
    }
    if (availableActions.indexOf(actionId) === -1) {
      const reason = blockedReasons[actionId] || controlNotice || '当前按钮不可操作'
      pulseFailure()
      showToast(reason)
      return false
    }
    autoExecuteAction = autoExec ? actionId : ''
    const payload = {
      v: PROTOCOL_VERSION,
      id: nextId('prep'),
      type: 'prepare',
      action: actionId,
      brand: brand
    }
    const dir = controlDirections[actionId]
    if (dir) payload.controlDirection = dir
    return sendRequest(payload, REQUEST_TIMEOUT_MS)
  }

  function tapSlot(actionId) {
    renewKeepScreenOn()
    if (triggerMode === 'long_press') {
      if (!isTransportOnline() || !handshakeDone) {
        showToast(notConnectedToast)
        return
      }
      if (availableActions.indexOf(actionId) === -1) {
        const reason = blockedReasons[actionId] || controlNotice || '当前按钮不可操作'
        pulseFailure()
        showToast(reason)
        return
      }
      showToast('请长按按钮触发车控')
      return
    }
    dispatchPrepare(actionId, false)
  }

  function holdStart(actionId) {
    renewKeepScreenOn()
    if (triggerMode !== 'long_press') return
    clearHold()
    if (!actionId || !isTransportOnline() || !handshakeDone || pendingReq || view.executing || view.confirmVisible) {
      return
    }
    if (availableActions.indexOf(actionId) === -1) return
    view.holdingAction = actionId
    holdStep = 1
    view.holdProgress = Math.round((100 * holdStep) / HOLD_STEPS)
    emit()

    function stepTick() {
      holdTimer = schedule(function () {
        holdTimer = null
        if (!visible || view.holdingAction !== actionId) return
        holdStep += 1
        view.holdProgress = Math.min(100, Math.round((100 * holdStep) / HOLD_STEPS))
        if (holdStep >= HOLD_STEPS) {
          clearHold()
          pulseShort()
          emit()
          dispatchPrepare(actionId, true)
          return
        }
        emit()
        stepTick()
      }, HOLD_STEP_MS)
    }
    stepTick()
  }

  function holdCancel() {
    if (!view.holdingAction && view.holdProgress === 0) return
    clearHold()
    emit()
  }

  function confirmExecute() {
    renewKeepScreenOn()
    if (!view.confirmVisible || !view.confirmToken || !view.confirmAction || view.executing) return
    if (!isTransportOnline() || !handshakeDone) {
      cancelActiveConfirmation(false)
      showToast(disconnectedConfirmToast)
      return
    }
    sendExecuteToken(view.confirmAction, view.confirmToken)
  }

  function dismissConfirm() {
    renewKeepScreenOn()
    if (!view.confirmVisible && waitingUnlockCancelToken) {
      cancelWaitingUnlock()
      return
    }
    cancelActiveConfirmation(true)
  }

  function setWatchPage(index) {
    renewKeepScreenOn()
    const target = index === 1 ? 1 : 0
    if (view.watchPage !== target) {
      view.watchPage = target
      emit()
    }
  }

  function openSettings() {
    if (isLite) return
    renewKeepScreenOn()
    clearHold()
    view.settingsOpen = true
    view.themeEditorOpen = false
    emit()
  }

  function closeSettings() {
    if (isLite) return
    renewKeepScreenOn()
    view.settingsOpen = false
    view.themeEditorOpen = false
    emit()
  }

  function openThemeEditor() {
    if (isLite) return
    renewKeepScreenOn()
    view.themeEditorOpen = true
    emit()
  }

  function closeThemeEditor() {
    if (isLite) return
    renewKeepScreenOn()
    view.themeEditorOpen = false
    emit()
  }

  function selectThemeSource(followPhone, sceneId) {
    if (isLite) return
    renewKeepScreenOn()
    if (followPhone) {
      followPhoneTheme = true
    } else {
      followPhoneTheme = false
      if (typeof sceneId === 'string' && sceneId) {
        localTheme = Object.assign({}, localTheme, { themeId: sceneId })
      }
    }
    savePrefs()
    rebuildSlots()
    emit()
  }

  function selectLocalThemeMode(mode, variant) {
    if (isLite) return
    renewKeepScreenOn()
    followPhoneTheme = false
    localTheme = Object.assign({}, localTheme, {
      mode: mode === 'fixed' ? 'fixed' : 'schedule',
      variant: variant === 'day' ? 'day' : 'night'
    })
    savePrefs()
    rebuildSlots()
    emit()
  }

  function setHapticsEnabled(enabled) {
    renewKeepScreenOn()
    hapticsEnabled = !!enabled
    savePrefs()
    if (hapticsEnabled) pulseShort()
    emit()
  }

  function setLongPressEnabled(enabled) {
    renewKeepScreenOn()
    clearHold()
    triggerMode = enabled ? 'long_press' : 'dialog'
    savePrefs()
    emit()
  }

  function setTwoPageEnabled(enabled) {
    renewKeepScreenOn()
    const next = !!enabled
    if (twoPage !== next) {
      twoPage = next
      view.watchPage = 0
      bandDisplayRevision += 1
      bandDisplayDirty = true
      savePrefs()
      emit()
      if (isTransportOnline() && handshakeDone && !pendingReq) {
        requestStatus()
      }
    }
  }

  return {
    isVisible: function () { return visible },
    isHandshakeDone: function () { return handshakeDone },
    hasPendingRequest: function () { return !!pendingReq },
    emit: emit,
    savePrefs: savePrefs,
    applyPrefsObject: applyPrefsObject,
    applyCachedSnapshotObject: applyCachedSnapshotObject,
    pulseShort: pulseShort,
    pulseFailure: pulseFailure,
    showToast: showToast,
    renewKeepScreenOn: renewKeepScreenOn,
    clearHold: clearHold,
    rebuildSlots: rebuildSlots,
    requestHello: requestHello,
    requestStatus: requestStatus,
    onPhoneMessage: onPhoneMessage,
    resetHandshakeAndTransientState: resetHandshakeAndTransientState,
    enterForeground: enterForeground,
    leaveForeground: leaveForeground,
    clearToastTimer: clearToastTimer,
    triggerAuthenticatedRefresh: triggerAuthenticatedRefresh,
    requestOpenPhone: requestOpenPhone,
    tapSlot: tapSlot,
    holdStart: holdStart,
    holdCancel: holdCancel,
    confirmExecute: confirmExecute,
    cancelWaitingUnlock: cancelWaitingUnlock,
    dismissConfirm: dismissConfirm,
    setWatchPage: setWatchPage,
    openSettings: openSettings,
    closeSettings: closeSettings,
    openThemeEditor: openThemeEditor,
    closeThemeEditor: closeThemeEditor,
    selectThemeSource: selectThemeSource,
    selectLocalThemeMode: selectLocalThemeMode,
    setHapticsEnabled: setHapticsEnabled,
    setLongPressEnabled: setLongPressEnabled,
    setTwoPageEnabled: setTwoPageEnabled
  }
}
