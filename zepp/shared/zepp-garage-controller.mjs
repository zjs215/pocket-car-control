// Pure ES2015 car-control & pairing state machine for Huami / Amazfit (Zepp OS 2.0-5.0) watches.
// Speaks the standard pocket-car-control BandMessage v1 JSON protocol via Zepp's companion app-side
// bridge, supporting one-tap pairing, cached offline snapshots, themes, single/two-page layout,
// dialog vs long-press triggers, and haptics.

import {
  CLASSIC_THEME,
  THEME_SCENES,
  describeThemeSummary,
  groupSlotRows,
  readThemeConfig,
  resolveActionIcon,
  resolveMotionDotColor,
  resolveThemePalette,
  resolveThemeVariant
} from './appearance.mjs'

export const PROTOCOL_VERSION = 1
export const MIN_PHONE_APP = '0.1.14'
export const SNAPSHOT_STORAGE_KEY = 'pcc.zepp.snapshot.v1'
export const PREFS_STORAGE_KEY = 'pcc.zepp.prefs.v1'
export const STATUS_POLL_MS = 10000
export const PHONE_CONFIRM_POLL_MS = 2500
export const POST_EXECUTE_SYNC_MS = 1400
export const PAIR_POLL_MS = 1800
export const REQUEST_TIMEOUT_MS = 9500
export const TOAST_DURATION_MS = 2600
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
const ALERT_MOTION_RE = /未驻车|未停车|未关|未闭|未锁|开启|打开|已开|充电|行驶|驾驶|移动|异常|故障|告警|警告/

function maxHomeActions(brand, dial) {
  if (brand === 'JIYUE') return 5
  return dial && typeof dial === 'object' && dial.slots >= 5 ? 5 : 4
}

function isKnownAction(id) {
  for (let i = 0; i < ACTIONS.length; i++) {
    if (ACTIONS[i][0] === id) return true
  }
  return false
}

function baseActionLabel(id) {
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

function checkCompatibility(reply) {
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
  } else if (rawElectricKm !== null && fuelKm === null) {
    heroValue = String(rawElectricKm)
  } else if (electricPercent !== null && fuelPercent === null && fuelKm === null) {
    heroValue = String(electricPercent)
    heroUnit = '%'
  }

  const energyItems = []
  if (showBars && (electricKm !== null || electricPercent !== null)) {
    const label = electricKm !== null
      ? ('电 ' + electricKm + ' km' + (electricPercent !== null ? ' · ' + electricPercent + '%' : ''))
      : ('电量 ' + electricPercent + '%')
    energyItems.push({
      id: 'electric',
      text: label,
      percent: electricPercent !== null ? electricPercent : 0,
      hasBar: electricPercent !== null
    })
  }
  if (showBars && (fuelKm !== null || fuelPercent !== null)) {
    const label = fuelKm !== null
      ? ('油 ' + fuelKm + ' km' + (fuelPercent !== null ? ' · ' + fuelPercent + '%' : ''))
      : ('油量 ' + fuelPercent + '%')
    energyItems.push({
      id: 'fuel',
      text: label,
      percent: fuelPercent !== null ? fuelPercent : 0,
      hasBar: fuelPercent !== null
    })
  }

  const rawMotion = typeof data.motion === 'string' ? data.motion.trim() : ''
  const ignoredMotions = ['', '状态未知', '未知', '--', '—']
  const minMeta = !!(dial && dial.meta === 'min')
  const motion = (minMeta && !ALERT_MOTION_RE.test(rawMotion))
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

export function createZeppGarageController(options) {
  const cfg = options || {}
  const bridge = cfg.bridge // { request(payload): Promise<res> }
  const storage = cfg.storage || null // { get(key): string, set(key, val) }
  const haptics = cfg.haptics || null // { short() }
  const brightness = cfg.brightness || null // { setKeepScreenOn(bool) }
  const onRender = typeof cfg.onRender === 'function' ? cfg.onRender : function () {}
  const schedule = typeof cfg.schedule === 'function'
    ? cfg.schedule
    : function (fn, ms) { return setTimeout(fn, ms) }
  const cancelSchedule = typeof cfg.cancelSchedule === 'function'
    ? cfg.cancelSchedule
    : function (id) { if (id !== null && id !== undefined) clearTimeout(id) }
  const clock = typeof cfg.now === 'function' ? cfg.now : function () { return Date.now() }
  const nowDateFn = typeof cfg.nowDate === 'function' ? cfg.nowDate : function () { return new Date(clock()) }

  const appVersion = typeof cfg.appVersion === 'string' && cfg.appVersion.trim() ? cfg.appVersion.trim() : '0.1.0'
  const appVersionCode = typeof cfg.appVersionCode === 'number' && cfg.appVersionCode > 0
    ? Math.floor(cfg.appVersionCode)
    : 1
  const deviceName = typeof cfg.deviceName === 'string' && cfg.deviceName.trim()
    ? cfg.deviceName.trim()
    : 'Amazfit 手表'
  const deviceSource = typeof cfg.deviceSource === 'number' && cfg.deviceSource > 0
    ? Math.floor(cfg.deviceSource)
    : 0
  const isRound = cfg.isRound !== false

  const versionText = '口袋车控 ' + appVersion + '（#' + appVersionCode + '）· Zepp OS'

  let seq = 1
  let visible = false
  // bridgeState: 'checking' | 'phone_unreachable' | 'unpaired' | 'pair_pending' | 'pair_denied' | 'paired'
  let bridgeState = 'checking'
  let handshakeDone = false
  let hapticsEnabled = true
  let triggerMode = 'dialog'
  let followPhoneTheme = true
  let phoneTheme = Object.assign({}, CLASSIC_THEME)
  let localTheme = Object.assign({}, CLASSIC_THEME)
  let twoPage = false
  let bandDisplayRevision = 0
  let bandDisplayDirty = false
  let dialConfig = null

  let features = ['confirm', 'cancel', 'refresh']
  let brand = ''
  let brandName = ''
  let pendingReq = null
  let autoExecuteAction = ''
  let requestTimer = null
  let pollTimer = null
  let pairPollTimer = null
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

  const view = {
    isRound: isRound,
    bridgeState: 'checking',
    needsPairingCard: false,
    pairingTitle: '正在连接手机…',
    pairingHint: '请确认手机 Zepp 与口袋车控正在运行',
    pairingActionLabel: '重试连接',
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
    textScale: 'M',
    vehicleName: '我的座驾',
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
    emptyText: '请在手机绑定官方车控小组件',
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

  function nextId(prefix) {
    const id = prefix + '_' + String(seq) + '_' + String(clock() % 1000000)
    seq = seq >= 99999 ? 1 : seq + 1
    return id
  }

  function syncPairingCopy() {
    view.bridgeState = bridgeState
    if (bridgeState === 'paired') {
      view.needsPairingCard = false
      return
    }
    // Show pairing card whenever unpaired/pending/denied, OR when phone is unreachable and we have no cached car snapshot yet.
    const hasCachedHero = view.heroValue !== '—' || view.energyItems.length > 0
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
      // phone_unreachable
      view.needsPairingCard = !hasCachedHero
      view.pairingTitle = '未连上手机端'
      view.pairingHint = '请保持 Zepp 在后台运行，并在手机「口袋车控」选择华米手表后点击「启动通信」'
      view.pairingActionLabel = '重试连接'
    }
  }

  function refreshAppearanceState() {
    const activeTheme = followPhoneTheme ? phoneTheme : localTheme
    const variant = resolveThemeVariant(activeTheme, nowDateFn())
    const isDay = activeTheme.themeId !== 'classic' && variant === 'day'
    view.useTwoPage = twoPage
    view.themeDay = isDay
    view.palette = resolveThemePalette(activeTheme, variant)
    view.themeSummary = describeThemeSummary(followPhoneTheme, activeTheme, variant)
    view.followPhoneTheme = followPhoneTheme
    view.activeThemeId = activeTheme.themeId
    view.activeThemeMode = activeTheme.mode
    view.activeThemeVariant = activeTheme.variant
    view.motionDotColor = resolveMotionDotColor(view.motion, isDay)
    view.hapticsEnabled = hapticsEnabled
    view.longPressEnabled = triggerMode === 'long_press'
    syncPairingCopy()
  }

  function emit() {
    refreshAppearanceState()
    onRender(Object.assign({}, view, {
      energyItems: view.energyItems.slice(),
      slots: view.slots.slice(),
      slotRows: view.slotRows.slice(),
      themeScenes: view.themeScenes.slice()
    }))
  }

  function savePrefs() {
    if (!storage || typeof storage.set !== 'function') return
    try {
      storage.set(PREFS_STORAGE_KEY, JSON.stringify({
        followPhoneTheme: followPhoneTheme,
        phoneTheme: phoneTheme,
        localTheme: localTheme,
        twoPage: twoPage,
        bandDisplayRevision: bandDisplayRevision,
        hapticsEnabled: hapticsEnabled,
        triggerMode: triggerMode
      }))
    } catch (_e) {}
  }

  function loadPrefs() {
    if (!storage || typeof storage.get !== 'function') return
    try {
      const raw = storage.get(PREFS_STORAGE_KEY)
      if (!raw) return
      const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
      if (!parsed || typeof parsed !== 'object') return
      if (typeof parsed.followPhoneTheme === 'boolean') followPhoneTheme = parsed.followPhoneTheme
      const savedPhoneTheme = readThemeConfig(parsed.phoneTheme)
      if (savedPhoneTheme) phoneTheme = savedPhoneTheme
      const savedLocalTheme = readThemeConfig(parsed.localTheme)
      if (savedLocalTheme) localTheme = savedLocalTheme
      if (typeof parsed.twoPage === 'boolean') twoPage = parsed.twoPage
      if (typeof parsed.bandDisplayRevision === 'number' && parsed.bandDisplayRevision >= 0) {
        bandDisplayRevision = Math.floor(parsed.bandDisplayRevision)
      }
      if (typeof parsed.hapticsEnabled === 'boolean') hapticsEnabled = parsed.hapticsEnabled
      if (parsed.triggerMode === 'long_press' || parsed.triggerMode === 'dialog') {
        triggerMode = parsed.triggerMode
      }
    } catch (_e) {}
  }

  function loadCachedSnapshot() {
    if (!storage || typeof storage.get !== 'function' || handshakeDone) return
    try {
      const raw = storage.get(SNAPSHOT_STORAGE_KEY)
      if (!raw) return
      const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
      if (!parsed || typeof parsed !== 'object') return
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
      if (formatted.hasReading) {
        view.heroValue = formatted.heroValue
        view.heroUnit = formatted.heroUnit
        view.energyItems = formatted.energyItems
        view.motion = formatted.motion
        view.updatedText = '缓存 · ' + formatted.updatedLabel
        view.isCached = true
      }
    } catch (_e) {}
  }

  function saveCachedSnapshot(vehicleObj) {
    if (!storage || typeof storage.set !== 'function' || !vehicleObj) return
    try {
      storage.set(SNAPSHOT_STORAGE_KEY, JSON.stringify({
        brand: brand,
        vehicleName: view.vehicleName,
        mapped: mappedActions,
        controlLabels: lynkLabels,
        dial: dialConfig,
        vehicle: vehicleObj
      }))
    } catch (_e) {}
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
    }, TOAST_DURATION_MS)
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
    view.holdingAction = ''
    view.holdProgress = 0
  }

  function clearPendingRequest() {
    cancelSchedule(requestTimer)
    requestTimer = null
    pendingReq = null
    view.refreshing = false
  }

  function stopPairPoll() {
    cancelSchedule(pairPollTimer)
    pairPollTimer = null
  }

  function schedulePairPoll() {
    stopPairPoll()
    if (!visible || bridgeState !== 'pair_pending') return
    pairPollTimer = schedule(function () {
      pairPollTimer = null
      if (!visible || bridgeState !== 'pair_pending') return
      requestPairing(true)
    }, PAIR_POLL_MS)
  }

  function rebuildSlots() {
    refreshAppearanceState()
    const online = bridgeState === 'paired' && handshakeDone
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
      view.confirmIcon = resolveActionIcon(
        view.confirmAction,
        activeDir,
        lynkLabels[view.confirmAction] || '',
        dedicatedUnlock,
        view.themeDay
      )
    }

    if (compatibilityError) {
      view.emptyText = compatibilityError
    } else if (controlNotice) {
      view.emptyText = controlNotice
    } else if (!online) {
      view.emptyText = '连接手机端后自动加载车控按钮'
    } else {
      view.emptyText = '请在手机绑定官方车控小组件'
    }
  }

  function transitionBridgeState(nextState) {
    bridgeState = nextState
    if (nextState !== 'pair_pending') {
      stopPairPoll()
    }
    if (nextState !== 'paired') {
      handshakeDone = false
      cancelSchedule(pollTimer)
      pollTimer = null
      clearPendingRequest()
      view.connectionOnline = false
      view.confirmVisible = false
      view.confirmToken = ''
      view.confirmAction = ''
      view.executing = false
      if (nextState === 'pair_pending') view.connectionText = '待确认'
      else if (nextState === 'unpaired' || nextState === 'pair_denied') view.connectionText = '未配对'
      else if (nextState === 'checking') view.connectionText = '连接中'
      else view.connectionText = view.isCached ? '离线缓存' : '未连接'
    }
    rebuildSlots()
  }

  function sendBandRequest(payload, timeoutMs) {
    if (!bridge || typeof bridge.request !== 'function' || bridgeState !== 'paired') return false
    clearPendingRequest()
    pendingReq = payload
    requestTimer = schedule(function () {
      requestTimer = null
      const timedOut = pendingReq
      pendingReq = null
      autoExecuteAction = ''
      view.refreshing = false
      view.executing = false
      rebuildSlots()
      if (timedOut && (timedOut.type === 'prepare' || timedOut.type === 'execute' || timedOut.type === 'refresh')) {
        pulseFailure()
        showToast(timedOut.type === 'execute' ? '未收到手机回执，请核对车辆状态' : '手机响应超时，请重试')
      } else {
        emit()
      }
    }, timeoutMs || REQUEST_TIMEOUT_MS)

    bridge.request({
      method: 'BAND_MESSAGE',
      payload: JSON.stringify(payload)
    }).then(function (res) {
      if (!res || typeof res !== 'object') return
      if (res.state === 'unpaired') {
        transitionBridgeState('unpaired')
        emit()
        return
      }
      if (res.state === 'phone_unreachable') {
        transitionBridgeState('phone_unreachable')
        emit()
        return
      }
      if (res.ok && Array.isArray(res.messages)) {
        for (let i = 0; i < res.messages.length; i++) {
          onPhoneMessage(res.messages[i])
        }
      }
    }).catch(function () {
      // Handled by requestTimer if no push arrives.
    })
    return true
  }

  function scheduleStatusPoll(delayMs) {
    cancelSchedule(pollTimer)
    pollTimer = null
    if (!visible || bridgeState !== 'paired' || !handshakeDone || compatibilityError) return
    const wait = typeof delayMs === 'number'
      ? delayMs
      : (phoneConfirmation ? PHONE_CONFIRM_POLL_MS : STATUS_POLL_MS)
    pollTimer = schedule(function () {
      pollTimer = null
      if (!visible || bridgeState !== 'paired' || !handshakeDone || pendingReq || view.confirmVisible) {
        scheduleStatusPoll()
        return
      }
      requestStatus()
    }, wait)
  }

  function requestHello() {
    if (bridgeState !== 'paired') return
    view.connectionText = '握手中'
    emit()
    sendBandRequest({
      v: PROTOCOL_VERSION,
      id: nextId('hello'),
      type: 'hello',
      bandApp: appVersion,
      minPhoneApp: MIN_PHONE_APP
    }, 6500)
  }

  function requestStatus() {
    if (bridgeState !== 'paired' || !handshakeDone) return
    const req = {
      v: PROTOCOL_VERSION,
      id: nextId('status'),
      type: 'status',
      themeDay: view.themeDay
    }
    if (bandDisplayDirty && features.indexOf('band_display') !== -1) {
      req.bandDisplay = { twoPage: twoPage, revision: bandDisplayRevision }
      bandDisplayDirty = false
    }
    sendBandRequest(req, REQUEST_TIMEOUT_MS)
  }

  function probeBridge() {
    if (!bridge || typeof bridge.request !== 'function') return
    transitionBridgeState('checking')
    emit()
    bridge.request({
      method: 'BRIDGE_HELLO',
      deviceName: deviceName,
      deviceSource: deviceSource,
      appVersion: appVersion
    }).then(function (res) {
      if (!visible) return
      if (!res || typeof res !== 'object') {
        transitionBridgeState('phone_unreachable')
        emit()
        return
      }
      if (res.state === 'paired') {
        bridgeState = 'paired'
        stopPairPoll()
        requestHello()
        return
      }
      if (res.state === 'pair_pending') {
        transitionBridgeState('pair_pending')
        emit()
        schedulePairPoll()
        return
      }
      if (res.state === 'unpaired') {
        // Attempt an automatic pair check once: if the user armed the 90s quick-pair window on phone,
        // opening the watch app pairs and connects seamlessly with zero extra taps!
        requestPairing(true)
        return
      }
      transitionBridgeState('phone_unreachable')
      emit()
    }).catch(function () {
      if (!visible) return
      transitionBridgeState('phone_unreachable')
      emit()
    })
  }

  function requestPairing(silentIfPending) {
    if (!bridge || typeof bridge.request !== 'function') return
    bridge.request({
      method: 'BRIDGE_PAIR',
      deviceName: deviceName,
      deviceSource: deviceSource
    }).then(function (res) {
      if (!visible) return
      if (!res || typeof res !== 'object') {
        transitionBridgeState('phone_unreachable')
        emit()
        return
      }
      if (res.state === 'paired') {
        bridgeState = 'paired'
        stopPairPoll()
        pulseShort()
        requestHello()
        return
      }
      if (res.state === 'pair_denied') {
        transitionBridgeState('pair_denied')
        pulseFailure()
        if (res.message) showToast(res.message)
        else emit()
        return
      }
      if (res.state === 'pair_pending') {
        transitionBridgeState('pair_pending')
        if (!silentIfPending) pulseShort()
        emit()
        schedulePairPoll()
        return
      }
      transitionBridgeState('phone_unreachable')
      if (!silentIfPending && res.message) showToast(res.message)
      else emit()
    }).catch(function () {
      if (!visible) return
      transitionBridgeState('phone_unreachable')
      emit()
    })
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
    if (msg.theme && typeof msg.theme === 'object') {
      const parsedTheme = readThemeConfig(msg.theme)
      if (parsedTheme) {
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
      view.showTitle = dialConfig.title !== false
      view.textScale = (dialConfig.scale === 'S' || dialConfig.scale === 'L') ? dialConfig.scale : 'M'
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
    if (msg.vehicle && typeof msg.vehicle === 'object') {
      const formatted = formatVehicleDisplay(msg.vehicle, brand, dialConfig)
      view.heroValue = formatted.heroValue
      view.heroUnit = formatted.heroUnit
      view.energyItems = formatted.energyItems
      view.motion = formatted.motion
      view.isCached = !!msg.vehicleCached
      view.updatedText = (view.isCached ? '缓存 · ' : '') + formatted.updatedLabel
      if (formatted.hasReading) saveCachedSnapshot(msg.vehicle)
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
    rebuildSlots()
  }

  function sendExecuteToken(actionId, token) {
    view.executing = true
    rebuildSlots()
    emit()
    sendBandRequest({
      v: PROTOCOL_VERSION,
      id: nextId('exec'),
      type: 'execute',
      action: actionId,
      token: token,
      compactAck: features.indexOf('compact_execute_ack') !== -1
    }, 12000)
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
        view.confirmVisible = false
        view.confirmToken = ''
        view.confirmAction = ''
        view.confirmActionLabel = ''
        view.confirmTitle = ''
        view.confirmBody = ''
        view.executing = false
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
      if (brandChanged && bridgeState === 'paired' && handshakeDone) {
        requestStatus()
      } else if (dialChanged && bridgeState === 'paired' && handshakeDone && !pendingReq && !view.confirmVisible) {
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
      rebuildSlots()
      emit()
      if (handshakeDone) requestStatus()
      return
    }

    if (msg.type === 'execute_ack') {
      autoExecuteAction = ''
      view.executing = false
      view.confirmVisible = false
      view.confirmToken = ''
      view.confirmAction = ''
      view.confirmActionLabel = ''
      const ok = msg.status === 'triggered' || msg.status === 'ok' || msg.status === 'ready'
      if (ok) pulseShort()
      else pulseFailure()
      showToast(msg.message || (ok ? '指令已发送' : '车控未执行'))
      rebuildSlots()
      emit()
      scheduleStatusPoll(POST_EXECUTE_SYNC_MS)
      return
    }

    if (msg.type === 'reply') {
      applyStatePayload(msg)
      const status = msg.status || ''
      if (status === 'confirm' && typeof msg.token === 'string' && msg.token.length === 36) {
        const actionId = active && active.action ? active.action : ''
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
        view.confirmIcon = resolveActionIcon(actionId, dir, lynkLabels[actionId] || '', dedicatedUnlock, view.themeDay)
        view.confirmToken = msg.token
        view.confirmTitle = '确认' + actionLabel + '？'
        view.confirmBody = msg.message || ('将向' + (brandName || '手机') + '发送「' + actionLabel + '」指令')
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
        view.executing = false
        view.confirmVisible = false
        view.confirmToken = ''
        view.confirmAction = ''
        view.confirmActionLabel = ''
        const ok = status === 'triggered' || status === 'ok' || status === 'ready'
        if (ok) pulseShort()
        else pulseFailure()
        showToast(msg.message || (ok ? '指令已发送' : '操作未执行'))
        scheduleStatusPoll(POST_EXECUTE_SYNC_MS)
        return
      }
      if (active && active.type === 'prepare' && status !== 'confirm') {
        pulseFailure()
        showToast(msg.message || '当前不可执行该操作')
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

  function onSidePush(packet) {
    if (!packet || typeof packet !== 'object') return
    if (packet.type === 'BRIDGE_STATE') {
      if (packet.state === 'unpaired' || packet.state === 'phone_unreachable') {
        transitionBridgeState(packet.state)
        emit()
      }
      return
    }
    if (packet.type === 'PHONE_PUSH' && Array.isArray(packet.messages)) {
      for (let i = 0; i < packet.messages.length; i++) {
        onPhoneMessage(packet.messages[i])
      }
    }
  }

  function cancelActiveConfirmation(sendCancelPacket) {
    const token = view.confirmToken
    view.confirmVisible = false
    view.confirmToken = ''
    view.confirmAction = ''
    view.confirmActionLabel = ''
    view.confirmTitle = ''
    view.confirmBody = ''
    view.executing = false
    if (sendCancelPacket && token && token.length === 36 && bridgeState === 'paired' && features.indexOf('cancel') !== -1) {
      bridge.request({
        method: 'BAND_MESSAGE',
        payload: JSON.stringify({ v: PROTOCOL_VERSION, id: nextId('cancel'), type: 'cancel', token: token })
      }).catch(function () {})
    }
    rebuildSlots()
    emit()
    scheduleStatusPoll()
  }

  function onShow() {
    visible = true
    loadPrefs()
    loadCachedSnapshot()
    renewKeepScreenOn()
    rebuildSlots()
    emit()
    probeBridge()
  }

  function onHide() {
    visible = false
    clearHold()
    autoExecuteAction = ''
    stopPairPoll()
    cancelSchedule(pollTimer)
    pollTimer = null
    if (view.confirmVisible) cancelActiveConfirmation(true)
    clearPendingRequest()
    releaseKeepScreenOn()
    if (bridge && typeof bridge.request === 'function') {
      bridge.request({ method: 'BRIDGE_BYE' }).catch(function () {})
    }
  }

  function onDestroy() {
    onHide()
    cancelSchedule(toastTimer)
    toastTimer = null
  }

  function tapPairingAction() {
    renewKeepScreenOn()
    if (bridgeState === 'unpaired' || bridgeState === 'pair_denied' || bridgeState === 'pair_pending') {
      requestPairing(false)
      return
    }
    probeBridge()
  }

  function tapRefresh() {
    renewKeepScreenOn()
    if (bridgeState !== 'paired') {
      probeBridge()
      return
    }
    if (!handshakeDone) {
      requestHello()
      return
    }
    if (pendingReq || view.executing) return
    view.refreshing = true
    emit()
    if (features.indexOf('refresh') !== -1) {
      sendBandRequest({ v: PROTOCOL_VERSION, id: nextId('refresh'), type: 'refresh' }, 14000)
    } else {
      requestStatus()
    }
  }

  function dispatchPrepare(actionId, autoExec) {
    if (!actionId || bridgeState !== 'paired' || !handshakeDone) {
      showToast('请先连接手机端口袋车控')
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
    return sendBandRequest(payload, REQUEST_TIMEOUT_MS)
  }

  function tapSlot(actionId) {
    renewKeepScreenOn()
    if (triggerMode === 'long_press') {
      if (bridgeState !== 'paired' || !handshakeDone) {
        showToast('请先连接手机端口袋车控')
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
    if (!actionId || bridgeState !== 'paired' || !handshakeDone || pendingReq || view.executing || view.confirmVisible) {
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
    if (bridgeState !== 'paired' || !handshakeDone) {
      cancelActiveConfirmation(false)
      showToast('连接已断开，操作已取消')
      return
    }
    sendExecuteToken(view.confirmAction, view.confirmToken)
  }

  function dismissConfirm() {
    renewKeepScreenOn()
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
    renewKeepScreenOn()
    clearHold()
    view.settingsOpen = true
    view.themeEditorOpen = false
    emit()
  }

  function closeSettings() {
    renewKeepScreenOn()
    view.settingsOpen = false
    view.themeEditorOpen = false
    emit()
  }

  function openThemeEditor() {
    renewKeepScreenOn()
    view.themeEditorOpen = true
    emit()
  }

  function closeThemeEditor() {
    renewKeepScreenOn()
    view.themeEditorOpen = false
    emit()
  }

  function selectThemeSource(followPhone, sceneId) {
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
      if (bridgeState === 'paired' && handshakeDone && !pendingReq) {
        requestStatus()
      }
    }
  }

  function unpairFromPhone() {
    renewKeepScreenOn()
    view.settingsOpen = false
    view.themeEditorOpen = false
    if (bridge && typeof bridge.request === 'function') {
      bridge.request({ method: 'BRIDGE_UNPAIR' }).then(function () {
        transitionBridgeState('unpaired')
        showToast('已解除手机绑定')
      }).catch(function () {
        transitionBridgeState('unpaired')
        emit()
      })
    } else {
      transitionBridgeState('unpaired')
      emit()
    }
  }

  return {
    onShow: onShow,
    onHide: onHide,
    onDestroy: onDestroy,
    onPhoneMessage: onPhoneMessage,
    onSidePush: onSidePush,
    tapPairingAction: tapPairingAction,
    tapRefresh: tapRefresh,
    tapSlot: tapSlot,
    holdStart: holdStart,
    holdCancel: holdCancel,
    confirmExecute: confirmExecute,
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
    setTwoPageEnabled: setTwoPageEnabled,
    unpairFromPhone: unpairFromPhone,
    getState: function () { return Object.assign({}, view) }
  }
}
