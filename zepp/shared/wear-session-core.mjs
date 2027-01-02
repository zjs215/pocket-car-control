// @generated from protocol/wear-garage-session-core.mjs — DO NOT EDIT DIRECTLY.
// Run `node scripts/sync-wear-session-core.mjs` after modifying the canonical source.

// Pure ES2015 shared BandMessage v1 session state machine & protocol helpers for wearable clients.
// Canonical single source of truth synced to vivo/watch/src/lib/wear-session-core.mjs and
// zepp/shared/wear-session-core.mjs via scripts/sync-wear-session-core.mjs.

export const PROTOCOL_VERSION = 1
export const MIN_PHONE_APP = '0.1.14'
export const PHONE_CONFIRM_POLL_MS = 2500
export const STALLED_SLOT_LOADING_MS = 15000
export const REQUEST_TIMEOUT_MS = 9500
export const HOLD_STEP_MS = 140
export const HOLD_STEPS = 5
export const TIER3_CONFIRM_TOKEN = '__tier3_confirm_vehicle_switch__'
export const TIER3_CONFIRM_ACTION = '__confirm_vehicle_switch__'
export const GESTURE_HOLD_LOCK_PROGRESS = 35
export const HOME_LEFT_SWIPE_MIN_PX = 64
export const HOME_VERTICAL_SWIPE_MIN_PX = 60
export const HOME_EDGE_BACK_GUARD_PX = 40
export const HOME_SWIPE_MAX_DURATION_MS = 700
export const HOME_SWIPE_AXIS_RATIO = 1.5

export function extractWearTouchPoint(evt, preferredId, preferChanged) {
  if (!evt || typeof evt !== 'object') return null
  const primary = preferChanged ? evt.changedTouches : evt.touches
  const secondary = preferChanged ? evt.touches : evt.changedTouches
  const list = (primary && primary.length > 0 ? primary : null) ||
    (secondary && secondary.length > 0 ? secondary : null)
  if (!list) return null
  if (preferredId !== undefined && preferredId !== null) {
    for (let i = 0; i < list.length; i++) {
      if (list[i] && list[i].identifier === preferredId) return list[i]
    }
  }
  return list[0] || null
}

function readWearTouchXY(touch) {
  if (!touch || typeof touch !== 'object') return null
  const rawX = touch.clientX !== undefined ? touch.clientX : (touch.pageX !== undefined ? touch.pageX : touch.offsetX)
  const rawY = touch.clientY !== undefined ? touch.clientY : (touch.pageY !== undefined ? touch.pageY : touch.offsetY)
  const x = Number(rawX)
  const y = Number(rawY)
  if (!Number.isFinite(x) || !Number.isFinite(y)) return null
  return { x: x, y: y }
}
export const DEFAULT_CONFIRM_DISABLE_HINT = '可在手机「车控授权 → 授权确认」关闭二次确认'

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

const VEHICLE_ID_RE = /^[A-Za-z0-9_-]{3,48}$/
const MAX_GARAGE_VEHICLES = 6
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
const CHARGING_INACTIVE_MOTION_RE = /未充电|未插枪|已充满|充电完成|充电结束|补能完成/g
const CHARGING_FORCE_ACTIVE_MOTION_RE = /正在充电|充电中|快充中|慢充中|超充中|充电剩余/
const CHARGING_ACTIVE_MOTION_RE = /正在充电|充电中|^充电$|充电\s*·|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/
const WARNING_SEGMENT_MOTION_RE = /未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/
const BENIGN_CHARGING_SEGMENT_RE = /^(?:已驻车|驻车|已停车|停车|停止行驶|停驶|已锁车|已上锁|已闭锁|已锁|车门已锁|车门已关闭|车窗已关|站岗中|守卫模式|哨兵模式|车辆守卫|已设防|正在充电|充电中|充电|正在补能|补能中|已插枪|快充中|快充|慢充中|慢充|超充中|超充|超级充电|CLTC|WLTC|NEDC)$/i

function wearMotionCharCount(value) {
  return typeof value === 'string' ? Array.from(value).length : 0
}

function extractCompactChargingEta(text) {
  if (!text) return ''
  const dayClock = /(?:预计)?\s*((?:明日|明天|次日|今晚|今日)\s*\d{1,2}(?::\d{2}|点|时)?)\s*充满/.exec(text)
  if (dayClock) {
    return dayClock[1].replace(/\s+/g, '') + '充满'
  }
  const clock = /(?:预计)?\s*(\d{1,2}:\d{2})\s*充满/.exec(text)
  if (clock) {
    return clock[1] + '充满'
  }
  const decH = /(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\s*(\d+\.\d+)\s*(?:小时|时)(?:后)?(?:充满|完成|结束)?/.exec(text)
  if (decH) {
    return '剩' + decH[1] + '小时'
  }
  const hm = /(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)?\s*0*(\d+)\s*(?:小时|时|h|H)\s*(?:0*(\d+)\s*(?:分钟|分|min|m|M)?)?(?:后)?(?:充满|完成|结束)?/.exec(text)
  if (hm) {
    const h = Number(hm[1])
    const hasMin = hm[2] !== undefined && hm[2] !== ''
    const m = hasMin ? Number(hm[2]) : 0
    if (h > 0 && m > 0) return '剩' + h + '小时' + m + '分'
    if (h > 0) return '剩' + h + '小时'
    if (hasMin && m > 0) return '剩' + m + '分'
    return '即将充满'
  }
  const mOnly = /(?:(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\s*0*(\d+)\s*(?:分钟|分|min)(?:后)?(?:充满|完成|结束)?|0*(\d+)\s*(?:分钟|分|min)(?:后)?(?:充满|完成))/.exec(text)
  if (mOnly) {
    const mins = Number(mOnly[1] !== undefined ? mOnly[1] : mOnly[2])
    return mins > 0 ? ('剩' + mins + '分') : '即将充满'
  }
  return ''
}

export function compactWearChargingMotion(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (!value || wearMotionCharCount(value) <= 8) return value
  const activeCheck = CHARGING_FORCE_ACTIVE_MOTION_RE.test(value)
    ? value
    : value.replace(CHARGING_INACTIVE_MOTION_RE, '')
  if (!CHARGING_ACTIVE_MOTION_RE.test(activeCheck)) return value

  const rawParts = value.split(/\s*(?:[·|｜/]|，|,)\s*/)
  const warnings = []
  let speedTag = ''
  let eta = ''
  const extras = []

  for (let i = 0; i < rawParts.length; i++) {
    const part = rawParts[i] ? rawParts[i].trim() : ''
    if (!part) continue
    if (/超充|超级充电/.test(part)) speedTag = '超充'
    else if (!speedTag && /快充/.test(part)) speedTag = '快充'
    else if (!speedTag && /慢充/.test(part)) speedTag = '慢充'

    if (WARNING_SEGMENT_MOTION_RE.test(part)) {
      if (warnings.indexOf(part) === -1) warnings.push(part)
      continue
    }
    const parsedEta = extractCompactChargingEta(part)
    if (parsedEta) {
      if (!eta) eta = parsedEta
      continue
    }
    if (BENIGN_CHARGING_SEGMENT_RE.test(part)) continue
    const kwMatch = /^(\d+(?:\.\d+)?\s*kW)$/i.exec(part)
    if (kwMatch) {
      extras.push(kwMatch[1].replace(/\s+/g, ''))
      continue
    }
    const cleanedPart = part
      .replace(/正在充电|充电中/g, '充电')
      .replace(/预计剩余|充电剩余|剩余时间/g, '剩')
      .replace(/分钟/g, '分')
      .replace(/后充满/g, '充满')
      .trim()
    if (cleanedPart && cleanedPart !== '充电') extras.push(cleanedPart)
  }

  if (!eta) eta = extractCompactChargingEta(value)

  if (eta) {
    if (warnings.length > 0) {
      const chargeTail = eta === '即将充满'
        ? eta
        : ((speedTag || '充') + eta.replace(/^剩/, ''))
      return warnings[0] + ' · ' + chargeTail
    }
    const head = speedTag || (extras.length > 0 && /^\d+(?:\.\d+)?kW$/i.test(extras[0]) ? ('充' + extras[0]) : '充电')
    return head + ' · ' + eta
  }

  const out = []
  if (warnings.length > 0) out.push(warnings[0])
  out.push(speedTag || '充电中')
  for (let j = 0; j < extras.length && out.length < 3; j++) {
    if (out.indexOf(extras[j]) === -1) out.push(extras[j])
  }
  const joined = out.join(' · ')
  return wearMotionCharCount(joined) < wearMotionCharCount(value) ? joined : value
}

export function isValidVehicleId(value) {
  return typeof value === 'string' && VEHICLE_ID_RE.test(value)
}

function parkingCard(vehicle, owner) {
  const raw = vehicle && vehicle.parking
  if (!isValidVehicleId(owner) || !raw || typeof raw.spot !== 'string' ||
      typeof raw.at !== 'number' || !(raw.at > 0 && raw.at < 8640000000000000)) return null
  const spot = raw.spot.trim().replace(/\s+/g, ' ').slice(0, 20)
  if (!spot) return null
  const note = typeof raw.note === 'string' ? raw.note.trim().replace(/\s+/g, ' ').slice(0, 18) : ''
  return { spot: spot, at: raw.at, note: note }
}

function parkingTime(at) {
  const date = new Date(at)
  return (date.getMonth() + 1) + '/' + date.getDate() + ' ' +
    ('0' + date.getHours()).slice(-2) + ':' + ('0' + date.getMinutes()).slice(-2)
}

export function normalizeScreenFormFactor(raw) {
  if (typeof raw !== 'string') return ''
  const cleaned = raw.trim().toLowerCase()
  if (cleaned === 'round' || cleaned === 'circle') return 'round'
  if (cleaned === 'square') return 'square'
  if (cleaned === 'rect') return 'rect'
  if (cleaned === 'capsule' || cleaned === 'pill') return 'capsule'
  return ''
}

export function normalizeVehicleType(value) {
  return value === 'two_wheel' ? 'two_wheel' : 'car'
}

export function normalizeVehicleGuard(value) {
  return value === 'tier2_fused' || value === 'tier3_confirm' ? value : ''
}

function buildVehicleSubtitle(type, metric, guard) {
  const parts = [type === 'two_wheel' ? '两轮' : '四轮']
  if (metric) parts.push(metric)
  if (guard === 'tier2_fused') parts.push('防串车保护')
  else if (guard === 'tier3_confirm') parts.push('待确认车型')
  return parts.join(' · ')
}

export function parseWearVehicleList(rawList, activeId, switchingId) {
  if (!Array.isArray(rawList) || rawList.length < 2) return []
  const out = []
  const seen = {}
  for (let i = 0; i < rawList.length && out.length < MAX_GARAGE_VEHICLES; i++) {
    const item = rawList[i]
    if (!item || typeof item !== 'object' || !isValidVehicleId(item.id) || seen[item.id]) continue
    seen[item.id] = true
    const name = typeof item.name === 'string' && item.name.trim()
      ? item.name.trim().slice(0, 16)
      : '我的座驾'
    const type = normalizeVehicleType(item.type)
    const brandId = typeof item.brand === 'string' ? item.brand : ''
    const metric = typeof item.metric === 'string' ? item.metric.trim().slice(0, 18) : ''
    const guard = normalizeVehicleGuard(item.guard)
    out.push({
      id: item.id,
      name: name,
      type: type,
      brand: brandId,
      metric: metric,
      guard: guard,
      subtitle: buildVehicleSubtitle(type, metric, guard),
      active: !!activeId && item.id === activeId,
      switching: !!switchingId && item.id === switchingId
    })
  }
  return out.length >= 2 ? out : []
}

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

export function acceptsPrepareDirection(action, dir) {
  if (!dir) return false
  if (action === 'lock') return dir === 'lock' || dir === 'unlock'
  if (action === 'trunk') return false
  return (WINDOW_ACTIONS.indexOf(action) !== -1 || !!SWITCH_LABELS[action]) && (dir === 'open' || dir === 'close')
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

export function resolveConfirmBody(rawMessage, actionId, actionLabel, bName, fallbackFn) {
  const text = typeof rawMessage === 'string' ? rawMessage.trim() : ''
  const defaultText = typeof fallbackFn === 'function'
    ? fallbackFn(bName, actionLabel)
    : DEFAULT_CONFIRM_DISABLE_HINT
  if (!text) return defaultText
  if (/[，。！？,.!?；;：:\n]/.test(text)) return text
  const prefix = bName ? (bName + ' · ') : ''
  const stripped = (prefix && text.indexOf(prefix) === 0)
    ? text.slice(prefix.length).trim()
    : text.replace(/^[^·]{1,6}\s*·\s*/, '').trim()
  if (stripped === actionLabel || text === actionLabel) return defaultText
  if (actionId && stripped === baseActionLabel(actionId)) return defaultText
  if (Array.from(stripped).length <= 6 && text.indexOf('请') === -1 && text.indexOf('确认') === -1) {
    return defaultText
  }
  return text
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

export function formatVehicleDisplay(rawVehicle, brand, dial, vehicleType) {
  const data = rawVehicle && typeof rawVehicle === 'object' ? rawVehicle : {}
  const isTwoWheel = vehicleType === 'two_wheel'
  const totalKm = validKm(data.totalKm)
  const rawElectricKm = validKm(data.electricKm)
  const electricKm = rawElectricKm !== null
    ? rawElectricKm
    : (dial && typeof dial === 'object' ? validKm(dial.evKm) : null)
  const fuelKm = isTwoWheel ? null : validKm(data.fuelKm)
  const electricPercent = validPercent(data.electricPercent)
  const fuelPercent = isTwoWheel ? null : validPercent(data.fuelPercent)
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
  } else if (!isTwoWheel && fuelPercent !== null && electricPercent === null && rawElectricKm === null && fuelKm === null) {
    heroValue = String(fuelPercent)
    heroUnit = '%'
  }

  function estimateRangeBarPct(km, refSpan) {
    if (typeof km !== 'number' || !Number.isFinite(km) || km < 0) return null
    if (km === 0) return 0
    const span = Math.max(km, refSpan)
    return Math.max(1, Math.min(100, Math.round((km * 100) / span)))
  }

  const energyItems = []
  if (showBars && (electricKm !== null || electricPercent !== null)) {
    const label = electricKm !== null
      ? ('电 ' + electricKm + ' km' + (electricPercent !== null ? ' · ' + electricPercent + '%' : ''))
      : ('电量 ' + electricPercent + '%')
    const compactValue = electricKm !== null ? (electricKm + ' km') : (electricPercent + '%')
    const evBarPct = electricPercent !== null
      ? electricPercent
      : estimateRangeBarPct(electricKm, isTwoWheel ? 100 : 500)
    energyItems.push({
      id: 'electric',
      text: label,
      compactValue: compactValue,
      percent: evBarPct !== null ? evBarPct : 0,
      hasBar: evBarPct !== null
    })
  }
  if (showBars && !isTwoWheel && (fuelKm !== null || fuelPercent !== null)) {
    const label = fuelKm !== null
      ? ('油 ' + fuelKm + ' km' + (fuelPercent !== null ? ' · ' + fuelPercent + '%' : ''))
      : ('油量 ' + fuelPercent + '%')
    const compactValue = fuelKm !== null ? (fuelKm + ' km') : (fuelPercent + '%')
    const fuelBarPct = fuelPercent !== null
      ? fuelPercent
      : estimateRangeBarPct(fuelKm, 800)
    energyItems.push({
      id: 'fuel',
      text: label,
      compactValue: compactValue,
      percent: fuelBarPct !== null ? fuelBarPct : 0,
      hasBar: fuelBarPct !== null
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

  const motionDisplay = compactWearChargingMotion(motion)
  const motionChars = wearMotionCharCount(motionDisplay)

  return {
    heroValue: heroValue,
    heroUnit: heroValue === '—' ? '' : heroUnit,
    energyItems: energyItems,
    motion: motion,
    motionDisplay: motionDisplay,
    motionLong: motionChars > 6,
    motionWrap: motionChars > 14,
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
  const confirmDefaultBody = cfg.confirmDefaultBody || function () {
    return DEFAULT_CONFIRM_DISABLE_HINT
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
  const resolveScreenFormFactor = typeof cfg.resolveScreenFormFactor === 'function'
    ? cfg.resolveScreenFormFactor
    : function () { return cfg.screenFormFactor || '' }
  const helloTimeoutMs = typeof cfg.helloTimeoutMs === 'number' ? cfg.helloTimeoutMs : 5000
  const helloRetryGraceMs = typeof cfg.helloRetryGraceMs === 'number' && cfg.helloRetryGraceMs > 0
    ? Math.floor(cfg.helloRetryGraceMs)
    : 0
  const maxHelloTimeoutRetries = typeof cfg.maxHelloTimeoutRetries === 'number' && cfg.maxHelloTimeoutRetries >= 0
    ? Math.floor(cfg.maxHelloTimeoutRetries)
    : 2
  const emitConnectingBeforeHello = !!cfg.emitConnectingBeforeHello
  const statusPollMs = typeof cfg.statusPollMs === 'number' ? cfg.statusPollMs : 30000
  const postExecuteSyncMs = typeof cfg.postExecuteSyncMs === 'number' ? cfg.postExecuteSyncMs : 1500
  const toastDurationMs = typeof cfg.toastDurationMs === 'number' ? cfg.toastDurationMs : 2800
  const offlineEmptyText = cfg.offlineEmptyText || '在手机打开「口袋车控」绑定车辆后即可抬腕控车'
  const notConnectedToast = cfg.notConnectedToast || '请先连接手机端口袋车控'
  const disconnectedConfirmToast = cfg.disconnectedConfirmToast || '连接已断开，操作已取消'

  if (typeof view.vehicleId !== 'string') view.vehicleId = ''
  if (typeof view.vehicleType !== 'string') view.vehicleType = 'car'
  if (typeof view.vehicleGuard !== 'string') view.vehicleGuard = ''
  if (!Array.isArray(view.vehicles)) view.vehicles = []
  if (typeof view.canSwitchVehicles !== 'boolean') view.canSwitchVehicles = false
  if (typeof view.vehicleTitleDisplay !== 'string') view.vehicleTitleDisplay = view.vehicleName || '我的座驾'
  if (typeof view.vehicleSwitchSummary !== 'string') view.vehicleSwitchSummary = ''
  if (typeof view.vehiclePickerOpen !== 'boolean') view.vehiclePickerOpen = false
  if (typeof view.pickerFocusId !== 'string') view.pickerFocusId = ''
  if (typeof view.switchingVehicleId !== 'string') view.switchingVehicleId = ''
  if (typeof view.motionDisplay !== 'string') view.motionDisplay = compactWearChargingMotion(view.motion || '')
  if (typeof view.motionLong !== 'boolean') view.motionLong = wearMotionCharCount(view.motionDisplay) > 6
  if (typeof view.motionWrap !== 'boolean') view.motionWrap = wearMotionCharCount(view.motionDisplay) > 14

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
  let vehicleId = isValidVehicleId(view.vehicleId) ? view.vehicleId : ''
  let vehicleType = normalizeVehicleType(view.vehicleType)
  let vehicleGuard = normalizeVehicleGuard(view.vehicleGuard)
  let vehicles = view.vehicles
  let pickerFocusId = view.pickerFocusId || ''
  let gestureSettingsOverride = false
  let switchingVehicleId = ''
  let homeTouchSession = null
  let suppressTapSlotUntil = 0
  let pendingReq = null
  let autoExecuteAction = ''
  let requestTimer = null
  let helloRetryTimer = null
  let helloRetryCount = 0
  const recentHelloIds = []
  let pollTimer = null
  let statusMisses = 0
  const recentReads = []

  function clearHelloRetryTimer() {
    cancelSchedule(helloRetryTimer)
    helloRetryTimer = null
  }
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
  let slotLoadingSince = {}
  let lynkLabels = {}

  function hasActiveLoadingSlot() {
    for (let i = 0; i < mappedActions.length; i++) {
      if (controlStates[mappedActions[i]] === 'loading') return true
    }
    return false
  }

  function normalizeStalledControlStates(rawStates, mapped, activePending) {
    const source = (rawStates && typeof rawStates === 'object') ? rawStates : {}
    const nextSince = {}
    const now = clock()
    let rewritten = null
    for (let i = 0; i < mapped.length; i++) {
      const action = mapped[i]
      if (source[action] !== 'loading') continue
      if (activePending) {
        nextSince[action] = now
        continue
      }
      const started = typeof slotLoadingSince[action] === 'number' ? slotLoadingSince[action] : now
      nextSince[action] = started
      if (now >= started && (now - started) >= STALLED_SLOT_LOADING_MS) {
        if (!rewritten) rewritten = Object.assign({}, source)
        const isLabeledLynk = action.indexOf('lynk_') === 0 && !!lynkLabels[action]
        rewritten[action] = isLabeledLynk ? 'state_unknown' : 'unknown'
      }
    }
    slotLoadingSince = nextSince
    return rewritten || source
  }
  let lockState = ''
  let hasExplicitLockState = false
  let phoneConfirmation = false
  let controlPending = false
  let controlNotice = ''
  let compatibilityError = ''
  let hasVehicleReading = false
  let parking = null

  function nextId(prefix) {
    const id = prefix + '_' + String(seq) + '_' + String(clock() % 1000000)
    seq = seq >= 99999 ? 1 : seq + 1
    return id
  }

  function syncVehiclesActiveState() {
    if (vehicles.length < 2) {
      if (vehicles.length !== 0) vehicles = []
      if (view.vehicles !== vehicles) view.vehicles = vehicles
      return
    }
    let changed = false
    for (let i = 0; i < vehicles.length; i++) {
      const item = vehicles[i]
      const nextActive = !!vehicleId && item.id === vehicleId
      const nextSwitching = !!switchingVehicleId && item.id === switchingVehicleId
      const nextFocused = !!pickerFocusId && item.id === pickerFocusId && !nextActive
      if (item.active !== nextActive || item.switching !== nextSwitching || !!item.focused !== nextFocused) {
        changed = true
        break
      }
    }
    if (changed) {
      const nextList = []
      for (let i = 0; i < vehicles.length; i++) {
        const src = vehicles[i]
        const nextActive = !!vehicleId && src.id === vehicleId
        nextList.push(Object.assign({}, src, {
          active: nextActive,
          switching: !!switchingVehicleId && src.id === switchingVehicleId,
          focused: !!pickerFocusId && src.id === pickerFocusId && !nextActive
        }))
      }
      vehicles = nextList
    }
    view.pickerFocusId = pickerFocusId
    view.vehicles = vehicles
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
    if (!view.showSettings && view.settingsOpen && !view.needsPairingCard && !gestureSettingsOverride) {
      view.settingsOpen = false
      view.themeEditorOpen = false
    }
    view.textScale = dialConfig && (dialConfig.scale === 'S' || dialConfig.scale === 'L') ? dialConfig.scale : 'M'
    view.hapticsEnabled = hapticsEnabled
    view.longPressEnabled = triggerMode === 'long_press'

    const canSwitch = vehicles.length >= 2
    view.vehicleId = vehicleId
    view.vehicleType = vehicleType
    view.vehicleGuard = vehicleGuard
    view.switchingVehicleId = switchingVehicleId
    view.canSwitchVehicles = canSwitch
    if (!canSwitch && view.vehiclePickerOpen) {
      view.vehiclePickerOpen = false
    }
    const baseTitle = view.vehicleName || '我的座驾'
    view.vehicleTitleDisplay = canSwitch
      ? (switchingVehicleId ? (baseTitle + ' · 切换中') : (baseTitle + ' ▾'))
      : baseTitle
    view.vehicleSwitchSummary = canSwitch
      ? (baseTitle + '（共 ' + String(vehicles.length) + ' 辆）')
      : baseTitle

    view.parkingSpot = parking && !compatibilityError && !vehicleGuard && !switchingVehicleId ? parking.spot : ''
    refreshPlatformAppearance({
      activeTheme: activeTheme,
      followPhoneTheme: followPhoneTheme,
      dialConfig: dialConfig
    })
  }

  function emit() {
    refreshAppearanceState()
    const snapshot = Object.assign({}, view)
    // Decorate presentation only. A parking note never counts as a vehicle reading.
    if (snapshot.parkingSpot) {
      const detail = parkingTime(parking.at) + (parking.note ? ' · ' + parking.note : '')
      if (snapshot.needsSetupCard) {
        snapshot.setupTitle = '停车 ' + parking.spot
        snapshot.setupHint = detail
      }
      if (snapshot.isCached || !isTransportOnline() || !handshakeDone || statusMisses >= 3) {
        snapshot.updatedText = 'P ' + parking.spot + ' · ' + detail
      }
    }
    cloneExtraViewArrays(snapshot)
    onRender(snapshot)
  }

  function discardParking() {
    if (!parking) return
    parking = null
    onSaveSnapshot({})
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
    if (vehicleId && parsed.vehicleId && vehicleId !== parsed.vehicleId) return false
    if (typeof parsed.brand === 'string' && parsed.brand) brand = parsed.brand
    if (isValidVehicleId(parsed.vehicleId)) {
      vehicleId = parsed.vehicleId
      view.vehicleId = vehicleId
    }
    if (typeof parsed.vehicleType === 'string') {
      vehicleType = normalizeVehicleType(parsed.vehicleType)
      view.vehicleType = vehicleType
    }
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
    const formatted = formatVehicleDisplay(parsed.vehicle, brand, dialConfig, vehicleType)
    parking = parkingCard(parsed.vehicle, parsed.vehicleId)
    if (!formatted.hasReading && !parking) return false
    hasVehicleReading = formatted.hasReading
    view.heroValue = formatted.heroValue
    view.heroUnit = formatted.heroUnit
    view.energyItems = formatted.energyItems
    view.motion = formatted.motion
    view.motionDisplay = formatted.motionDisplay
    view.motionLong = formatted.motionLong
    view.motionWrap = formatted.motionWrap
    view.updatedText = '缓存 · ' + formatted.updatedLabel
    view.isCached = true
    return true
  }

  function saveCachedSnapshot(vehicleObj) {
    if (!vehicleObj) return
    const record = {
      brand: brand,
      vehicleName: view.vehicleName,
      vehicleType: vehicleType,
      mapped: mappedActions,
      controlLabels: lynkLabels,
      dial: dialConfig,
      vehicle: vehicleObj
    }
    if (vehicleId) record.vehicleId = vehicleId
    onSaveSnapshot(record)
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

  function openTier3SwitchConfirmation() {
    clearHold()
    view.vehiclePickerOpen = false
    view.confirmVisible = true
    view.confirmAction = TIER3_CONFIRM_ACTION
    view.confirmActionLabel = '确认当前车型'
    view.confirmTitle = '确认当前是' + (view.vehicleName || '该车辆') + '？'
    view.confirmBody = '同品牌多车无法自动区分车况，确认官方 App 已切至该车后解除锁定'
    view.confirmToken = TIER3_CONFIRM_TOKEN
    view.confirmIcon = resolveConfirmIcon('lock', 'lock', '', false, view.themeDay)
    view.executing = false
    pulseShort()
    emit()
  }

  function rebuildSlots() {
    refreshAppearanceState()
    const online = isTransportOnline() && handshakeDone && statusMisses < 3
    const rows = []
    const limit = maxHomeActions(brand, dialConfig)
    const unlockedByMotion = typeof view.motion === 'string' && UNLOCKED_MOTION.test(view.motion)
    const vehicleUnlocked = lockState === 'unlocked' || unlockedByMotion
    const dedicatedUnlock = mappedActions.indexOf('unlock') !== -1 ||
      availableActions.indexOf('unlock') !== -1 ||
      (hasExplicitLockState && !lockState && !vehicleUnlocked)

    for (let i = 0; i < mappedActions.length && i < limit; i++) {
      const action = mappedActions[i]
      const dir = controlDirections[action] || ''
      const label = formatControlLabel(action, dir, lynkLabels)
      const state = controlStates[action] || ''
      const blocksByState = state === 'loading' || state === 'unknown' ||
        (action.indexOf('lynk_') === 0 && (state === 'state_unknown' || !lynkLabels[action]))
      const isAvailable = online && !controlPending && !switchingVehicleId &&
        !blocksByState && availableActions.indexOf(action) !== -1
      const isLoading = state === 'loading' || (view.executing && view.confirmAction === action)
      const blocked = blockedReasons[action] || ''
      let hint = ''
      if (isLoading) hint = '执行中'
      else if (switchingVehicleId) hint = '切换中'
      else if (online && vehicleGuard === 'tier3_confirm') hint = '点此确认车型'
      else if (online && vehicleGuard === 'tier2_fused') hint = '防串车保护'
      else if (phoneConfirmation) hint = '待手机确认'
      else if (state === 'state_unknown' || (state === 'unknown' && action.indexOf('lynk_') !== 0)) hint = '状态未知'
      else if (!online) hint = '未连接'
      else if (!isAvailable && ((blocked && blocked.indexOf('允许跳转官方 App 执行') !== -1) ||
        (controlNotice && controlNotice.indexOf('允许跳转官方 App 执行') !== -1))) {
        hint = '需开允许跳转'
      } else if (!isAvailable && blocked) hint = blocked.slice(0, 6)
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
      if (view.confirmAction === TIER3_CONFIRM_ACTION) {
        view.confirmIcon = resolveConfirmIcon('lock', 'lock', '', false, view.themeDay)
      } else {
        const activeDir = controlDirections[view.confirmAction] || ''
        view.confirmIcon = resolveConfirmIcon(
          view.confirmAction,
          activeDir,
          lynkLabels[view.confirmAction] || '',
          dedicatedUnlock,
          view.themeDay
        )
      }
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
    stopStatusPoll()
    clearPendingRequest()
    pendingReq = payload
    if (payload.type === 'status' || payload.type === 'refresh') {
      recentReads.push(payload.id)
      if (recentReads.length > 16) recentReads.shift()
    }
    const effectiveTimeout = timeoutMs || REQUEST_TIMEOUT_MS
    requestTimer = schedule(function () {
      if (pendingReq !== payload) return
      requestTimer = null
      const timedOut = pendingReq
      pendingReq = null
      autoExecuteAction = ''
      view.refreshing = false
      view.executing = false
      if (switchingVehicleId) {
        switchingVehicleId = ''
        view.switchingVehicleId = ''
        syncVehiclesActiveState()
      }
      const handledByAdapter = !!onRequestTimeout(effectiveTimeout)
      if (!handledByAdapter && timedOut && timedOut.type === 'hello' &&
          helloRetryGraceMs > 0 && visible && isTransportOnline() && !handshakeDone &&
          helloRetryCount < maxHelloTimeoutRetries) {
        helloRetryCount += 1
        clearHelloRetryTimer()
        helloRetryTimer = schedule(function () {
          helloRetryTimer = null
          if (visible && isTransportOnline() && !handshakeDone && !pendingReq) {
            requestHello()
          }
        }, helloRetryGraceMs)
      }
      if (!handledByAdapter && timedOut.type === 'status') {
        statusMisses = Math.min(3, statusMisses + 1)
        if (statusMisses >= 3) {
          view.connectionText = '同步中断'
          view.connectionOnline = false
          view.isCached = true
        }
      }
      // Only poll for state. Never retry the operation that timed out.
      if (!handledByAdapter && statusMisses < 3) {
        scheduleStatusPoll(statusMisses ? 2000 * statusMisses : undefined)
      }
      rebuildSlots()
      if (handledByAdapter) {
        showToast('蓝牙连接已断开，正在等待手机自动重连')
      } else if (timedOut && timedOut.type === 'switch_vehicle') {
        pulseFailure()
        showToast('切换车辆超时，请重试')
      } else if (timedOut && (timedOut.type === 'prepare' || timedOut.type === 'execute' || timedOut.type === 'refresh' || timedOut.type === 'confirm_vehicle_switch')) {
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
      : (phoneConfirmation ? PHONE_CONFIRM_POLL_MS
        : ((controlPending || hasActiveLoadingSlot()) ? postExecuteSyncMs : statusPollMs))
    pollTimer = schedule(function () {
      pollTimer = null
      if (!visible || !isTransportOnline() || !handshakeDone || pendingReq || view.confirmVisible || view.vehiclePickerOpen) {
        scheduleStatusPoll()
        return
      }
      requestStatus()
    }, wait)
  }

  function requestHello() {
    if (!isTransportOnline()) return
    clearHelloRetryTimer()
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
    const screen = normalizeScreenFormFactor(resolveScreenFormFactor())
    if (screen) req.screen = screen
    recentHelloIds.push(req.id)
    if (recentHelloIds.length > 4) recentHelloIds.shift()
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
      if (msg.dial.settings === false && (!dialConfig || dialConfig.settings !== false)) {
        gestureSettingsOverride = false
      }
      dialConfig = msg.dial
    }
    if (changed) savePrefs()
  }

  function applyStatePayload(msg) {
    if ((msg.brand && msg.brand !== brand) ||
        (isValidVehicleId(msg.vehicleId) && msg.vehicleId !== vehicleId)) discardParking()
    if (typeof msg.brand === 'string') brand = msg.brand
    if (typeof msg.brandName === 'string') brandName = msg.brandName
    if (isValidVehicleId(msg.vehicleId)) {
      vehicleId = msg.vehicleId
      view.vehicleId = vehicleId
    }
    if (typeof msg.vehicleType === 'string') {
      vehicleType = normalizeVehicleType(msg.vehicleType)
      view.vehicleType = vehicleType
    }
    applyRemoteSettings(msg)

    const hasStateSnapshot = Array.isArray(msg.mapped) || Array.isArray(msg.available) || !!msg.vehicle
    if (typeof msg.vehicleGuard === 'string') {
      vehicleGuard = normalizeVehicleGuard(msg.vehicleGuard)
      view.vehicleGuard = vehicleGuard
    } else if (hasStateSnapshot) {
      vehicleGuard = ''
      view.vehicleGuard = ''
    }

    if (Array.isArray(msg.vehicles)) {
      vehicles = parseWearVehicleList(msg.vehicles, vehicleId, switchingVehicleId)
      view.vehicles = vehicles
    } else if (hasStateSnapshot) {
      vehicles = []
      view.vehicles = vehicles
    } else {
      syncVehiclesActiveState()
    }

    if (typeof msg.vehicleName === 'string' && msg.vehicleName.trim()) {
      view.vehicleName = msg.vehicleName.trim().slice(0, 24)
    }
    let vehicleToPersist = null
    if (msg.vehicle && typeof msg.vehicle === 'object') {
      const formatted = formatVehicleDisplay(msg.vehicle, brand, dialConfig, vehicleType)
      if (formatted.hasReading) hasVehicleReading = true
      view.heroValue = formatted.heroValue
      view.heroUnit = formatted.heroUnit
      view.energyItems = formatted.energyItems
      view.motion = formatted.motion
      view.motionDisplay = formatted.motionDisplay
      view.motionLong = formatted.motionLong
      view.motionWrap = formatted.motionWrap
      view.isCached = !!msg.vehicleCached
      view.updatedText = (view.isCached ? '缓存 · ' : '') + formatted.updatedLabel
      const next = !vehicleGuard && msg.mode !== 'demo' ? parkingCard(msg.vehicle, msg.vehicleId) : null
      if ((formatted.hasReading || next) && !vehicleGuard) {
        vehicleToPersist = Object.assign({}, msg.vehicle)
        if (next) vehicleToPersist.parking = next
        else delete vehicleToPersist.parking
      } else if (!next) {
        discardParking()
      }
      parking = next
    }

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
    if (typeof msg.lockState === 'string') {
      lockState = msg.lockState
      hasExplicitLockState = true
    } else if (hasStateSnapshot) {
      lockState = ''
      hasExplicitLockState = false
    }
    if (msg.controlDirections || typeof msg.lockState === 'string' || hasStateSnapshot) {
      controlDirections = resolveControlDirections(msg.controlDirections, lockState, tapActions)
    }
    let rawStates = controlStates
    if (msg.controlStates && typeof msg.controlStates === 'object') rawStates = msg.controlStates
    else if (hasStateSnapshot) rawStates = {}
    if (typeof msg.controlNotice === 'string') controlNotice = msg.controlNotice
    else if (hasStateSnapshot) controlNotice = ''
    if (typeof msg.phoneConfirmation === 'boolean') phoneConfirmation = msg.phoneConfirmation
    if (typeof msg.controlPending === 'boolean') controlPending = msg.controlPending

    lynkLabels = {}
    if (msg.controlLabels && typeof msg.controlLabels === 'object') {
      for (let i = 0; i < mappedActions.length; i++) {
        const key = mappedActions[i]
        const isLynkSlot = key.indexOf('lynk_') === 0
        if (isLynkSlot && (brand !== 'LYNKCO' || rawStates[key] === 'unknown')) continue
        const rawLabel = msg.controlLabels[key]
        if (typeof rawLabel === 'string') {
          const trimmed = rawLabel.trim()
          if (trimmed && Array.from(trimmed).length <= 4 && !/^功能[1-4]$/.test(trimmed) && trimmed !== '待验证') {
            lynkLabels[key] = trimmed
          }
        }
      }
    }
    if (msg.controlStates || hasStateSnapshot) {
      controlStates = normalizeStalledControlStates(
        rawStates,
        mappedActions,
        controlPending || phoneConfirmation
      )
    }
    if (hasStateSnapshot && waitingUnlockCancelToken && features.indexOf('cancel_ack') !== -1) {
      const remMs = typeof msg.lockedQueueRemainingMs === 'number' ? msg.lockedQueueRemainingMs : 0
      const activeQid = typeof msg.lockedQueueId === 'number' ? Math.round(msg.lockedQueueId) : 0
      if (remMs > 0 && (!waitingUnlockQueueId || !activeQid || activeQid === waitingUnlockQueueId)) {
        armWaitingUnlockToken(waitingUnlockCancelToken, remMs, activeQid || waitingUnlockQueueId)
      } else {
        clearWaitingUnlockToken()
      }
    }
    if (vehicleToPersist) saveCachedSnapshot(vehicleToPersist)
    rebuildSlots()
  }

  let lastExecuteToken = ''
  let waitingUnlockCancelToken = ''
  let waitingUnlockQueueId = 0
  let waitingUnlockExpireTimer = null
  let pendingCancelReqId = ''
  let pendingCancelTimer = null

  function normalizeWaitingUnlockMs(rawMs) {
    if (typeof rawMs === 'number' && isFinite(rawMs) && rawMs > 0) {
      return Math.max(1000, Math.min(120000, Math.round(rawMs)))
    }
    return 60000
  }

  function clearPendingWaitingCancel() {
    cancelSchedule(pendingCancelTimer)
    pendingCancelTimer = null
    pendingCancelReqId = ''
  }

  function armWaitingUnlockToken(token, remainingMs, queueId) {
    cancelSchedule(waitingUnlockExpireTimer)
    waitingUnlockCancelToken = (typeof token === 'string' && token.length === 36)
      ? token : '00000000-0000-4000-8000-6c6f636b6564'
    waitingUnlockQueueId = (typeof queueId === 'number' && isFinite(queueId) && queueId > 0)
      ? Math.round(queueId) : 0
    view.waitingUnlockCancelable = true
    const ttlMs = normalizeWaitingUnlockMs(remainingMs)
    waitingUnlockExpireTimer = schedule(function () {
      waitingUnlockCancelToken = ''
      waitingUnlockQueueId = 0
      waitingUnlockExpireTimer = null
      view.waitingUnlockCancelable = false
      emit()
    }, ttlMs)
  }

  function clearWaitingUnlockToken() {
    cancelSchedule(waitingUnlockExpireTimer)
    waitingUnlockExpireTimer = null
    waitingUnlockCancelToken = ''
    waitingUnlockQueueId = 0
    view.waitingUnlockCancelable = false
  }

  function cancelWaitingUnlock() {
    if (pendingCancelReqId) return true
    const token = waitingUnlockCancelToken
    if (!token) return false
    clearWaitingUnlockToken()
    if (!isTransportOnline() || features.indexOf('cancel') === -1) {
      pulseFailure()
      showToast('取消未送达，请在手机核对')
      emit()
      return true
    }
    if (features.indexOf('cancel_ack') !== -1) {
      const reqId = nextId('cancel')
      pendingCancelReqId = reqId
      showToast('正在取消…')
      emit()
      pendingCancelTimer = schedule(function () {
        if (pendingCancelReqId !== reqId) return
        clearPendingWaitingCancel()
        pulseFailure()
        showToast('取消未送达，请在手机核对')
        emit()
      }, 5000)
      sendCancelWirePayload({ v: PROTOCOL_VERSION, id: reqId, type: 'cancel', token: token, ack: true })
      return true
    }
    sendCancelWirePayload({ v: PROTOCOL_VERSION, id: nextId('cancel'), type: 'cancel', token: token })
    pulseShort()
    showToast('已发送取消请求，请在手机核对')
    emit()
    scheduleStatusPoll(postExecuteSyncMs)
    return true
  }

  function sendExecuteToken(actionId, token) {
    lastExecuteToken = token || ''
    slotLoadingSince = {}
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
    if (vehicleId) payload.vehicleId = vehicleId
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
      const hasIncomingVehicleId = isValidVehicleId(msg.vehicleId)
      const vehicleChanged = hasIncomingVehicleId && !!vehicleId && msg.vehicleId !== vehicleId
      const awaitingSwitchReply = !!(pendingReq && pendingReq.type === 'switch_vehicle')
      const prevRev = dialConfig && typeof dialConfig.rev === 'number' ? dialConfig.rev : -1

      if (hasIncomingVehicleId) {
        vehicleId = msg.vehicleId
        view.vehicleId = vehicleId
      }
      if (typeof msg.vehicleType === 'string') {
        vehicleType = normalizeVehicleType(msg.vehicleType)
        view.vehicleType = vehicleType
      }
      if (Array.isArray(msg.vehicles)) {
        vehicles = parseWearVehicleList(msg.vehicles, vehicleId, switchingVehicleId)
        view.vehicles = vehicles
      } else {
        syncVehiclesActiveState()
      }

      if (brandChanged || vehicleChanged) {
        slotLoadingSince = {}
        discardParking()
        clearHold()
        autoExecuteAction = ''
        if (hasBrand) brand = msg.brand
        brandName = typeof msg.brandName === 'string' ? msg.brandName : brandName
        if (typeof msg.vehicleType !== 'string' && brandChanged) {
          vehicleType = 'car'
          view.vehicleType = 'car'
        }
        vehicleGuard = normalizeVehicleGuard(msg.vehicleGuard)
        view.vehicleGuard = vehicleGuard
        if (!awaitingSwitchReply && pendingReq && pendingReq.type !== 'hello') {
          clearPendingRequest()
        }
        clearConfirmOverlay()
        mappedActions = []
        availableActions = []
        tapActions = []
        blockedReasons = {}
        lockState = ''
        hasExplicitLockState = false
        controlDirections = {}
        controlStates = {}
        lynkLabels = {}
        phoneConfirmation = false
        controlPending = false
        const nextTitle = (typeof msg.vehicleName === 'string' && msg.vehicleName.trim())
          ? msg.vehicleName.trim().slice(0, 24)
          : (brandName || '我的座驾')
        controlNotice = '正在同步' + (nextTitle || '车辆') + '车况…'
        hasVehicleReading = false
        dialConfig = null
        view.vehicleName = nextTitle
        view.heroValue = '--'
        view.heroUnit = 'km'
        view.energyItems = []
        view.motion = ''
        view.motionDisplay = ''
        view.motionLong = false
        view.motionWrap = false
        view.isCached = false
        view.updatedText = '同步中'
      } else {
        if (hasBrand && typeof msg.brandName === 'string') {
          brandName = msg.brandName
        }
        if (typeof msg.vehicleName === 'string' && msg.vehicleName.trim()) {
          view.vehicleName = msg.vehicleName.trim().slice(0, 24)
        }
      }
      applyRemoteSettings(msg)
      rebuildSlots()
      emit()
      if (awaitingSwitchReply) {
        return
      }
      const dialChanged = !!(msg.dial && typeof msg.dial === 'object' && msg.dial.rev !== prevRev)
      if ((brandChanged || vehicleChanged) && isTransportOnline() && handshakeDone) {
        requestStatus()
      } else if (dialChanged && isTransportOnline() && handshakeDone && !pendingReq && !view.confirmVisible) {
        requestStatus()
      }
      return
    }

    if (!visible || !isTransportOnline()) return

    if (msg.type === 'cancel_ack') {
      if (!pendingCancelReqId || msg.id !== pendingCancelReqId) return
      clearPendingWaitingCancel()
      if (msg.status === 'cancelled') {
        pulseShort()
        showToast(msg.message || '已取消锁屏待续发')
      } else if (msg.status === 'already_dispatched') {
        pulseFailure()
        showToast(msg.message || '指令已转交官方 App，无法撤回')
      } else {
        pulseFailure()
        showToast(msg.message || '锁屏待续发已过期或已结束')
      }
      emit()
      scheduleStatusPoll(postExecuteSyncMs)
      return
    }

    const active = pendingReq
    const matchedActive = !!active && msg.id === active.id
    // Over 20B ATT coexistence links, a multi-chunk hello-reply from the current live BLE session can
    // finish reassembling shortly after helloTimeoutMs or after a duplicate hello was queued. Accept any
    // hello-reply matching a hello ID issued within the current unreset session.
    const matchedSessionHello = !matchedActive && !handshakeDone && msg.type === 'hello-reply' &&
      (!active || active.type === 'hello') &&
      typeof msg.id === 'string' && recentHelloIds.indexOf(msg.id) !== -1
    const matched = matchedActive || matchedSessionHello
    if (!matched) {
      // Passive telemetry may arrive during a read. Never consume the request,
      // replay a previous read or cross an active vehicle boundary.
      if ((!active || active.type === 'status') && handshakeDone && !view.confirmVisible && !msg.error &&
          msg.type === 'reply' && msg.status === 'ready' && !msg.token &&
          recentReads.indexOf(msg.id) === -1 &&
          (!vehicleId || !msg.brand || msg.brand === brand) &&
          (!msg.vehicleId || !vehicleId || msg.vehicleId === vehicleId)) {
        applyStatePayload(msg)
        emit()
      }
      return
    }
    if (!msg.error) {
      if (active && active.type === 'hello' && msg.type !== 'hello-reply') return
      if (msg.type === 'hello-reply' && active && active.type !== 'hello') return
      if (msg.type === 'execute_ack' && (!active || active.type !== 'execute')) return
      if (msg.type !== 'reply' && msg.type !== 'hello-reply' && msg.type !== 'execute_ack') return
      if (msg.status === 'confirm' && (!active || active.type !== 'prepare' || msg.type !== 'reply' ||
          !handshakeDone || (msg.action && msg.action !== active.action) ||
          active.brand !== brand || (msg.brand && msg.brand !== brand) ||
          (msg.vehicleId && vehicleId && msg.vehicleId !== vehicleId) ||
          typeof msg.token !== 'string' || msg.token.length !== 36)) return
    }
    clearPendingRequest()
    if (msg.type === 'hello-reply') {
      clearHelloRetryTimer()
    }

    if (msg.error) {
      autoExecuteAction = ''
      view.executing = false
      if (switchingVehicleId) {
        switchingVehicleId = ''
        view.switchingVehicleId = ''
        syncVehiclesActiveState()
      }
      pulseFailure()
      showToast('手机处理异常 (' + String(msg.error) + ')')
      rebuildSlots()
      emit()
      scheduleStatusPoll()
      return
    }

    if (msg.type === 'hello-reply') {
      statusMisses = 0
      compatibilityError = checkCompatibility(msg)
      if ((msg.brand && msg.brand !== brand) ||
          (isValidVehicleId(msg.vehicleId) && msg.vehicleId !== vehicleId)) discardParking()
      if (typeof msg.brand === 'string') brand = msg.brand
      if (typeof msg.brandName === 'string') brandName = msg.brandName
      if (isValidVehicleId(msg.vehicleId)) {
        vehicleId = msg.vehicleId
        view.vehicleId = vehicleId
      }
      if (typeof msg.vehicleType === 'string') {
        vehicleType = normalizeVehicleType(msg.vehicleType)
        view.vehicleType = vehicleType
      }
      if (Array.isArray(msg.vehicles)) {
        vehicles = parseWearVehicleList(msg.vehicles, vehicleId, switchingVehicleId)
        view.vehicles = vehicles
      }
      if (Array.isArray(msg.features)) features = msg.features.slice()
      applyRemoteSettings(msg)
      handshakeDone = !compatibilityError
      helloRetryCount = 0
      recentHelloIds.length = 0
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
      if (msg.status === 'waiting_unlock') armWaitingUnlockToken(lastExecuteToken, msg.remainingMs, msg.queueId)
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
      if ((active.type === 'status' || active.type === 'refresh') &&
          (msg.status === 'ready' || msg.status === 'refreshed')) {
        statusMisses = 0
        view.connectionOnline = true
        view.connectionText = '已连接'
      }
      if (active && active.type === 'switch_vehicle') {
        switchingVehicleId = ''
        view.switchingVehicleId = ''
      }
      applyStatePayload(msg)
      syncVehiclesActiveState()
      const status = msg.status || ''
      if (status === 'confirm' && active && active.type === 'prepare' && (!active.vehicleId || active.vehicleId === vehicleId)
          && typeof msg.token === 'string' && msg.token.length === 36) {
        const actionId = (active && active.action) || (typeof msg.action === 'string' ? msg.action : '')
        const dir = (active && active.controlDirection) || controlDirections[actionId] || ''
        const actionLabel = actionId ? formatControlLabel(actionId, dir, lynkLabels) : '车控操作'
        if ((msg.confirmationRequired === false && !phoneConfirmation)
            || (autoExecuteAction && autoExecuteAction === actionId && !phoneConfirmation)) {
          autoExecuteAction = ''
          view.confirmAction = actionId
          view.confirmActionLabel = actionLabel
          view.confirmToken = msg.token
          sendExecuteToken(actionId, msg.token)
          return
        }
        autoExecuteAction = ''
        const unlockedNow = lockState === 'unlocked' || (typeof view.motion === 'string' && UNLOCKED_MOTION.test(view.motion))
        const dedicatedUnlock = mappedActions.indexOf('unlock') !== -1 ||
          availableActions.indexOf('unlock') !== -1 ||
          (hasExplicitLockState && !lockState && !unlockedNow)
        view.confirmVisible = true
        view.confirmAction = actionId
        view.confirmActionLabel = actionLabel
        view.confirmIcon = resolveConfirmIcon(actionId, dir, lynkLabels[actionId] || '', dedicatedUnlock, view.themeDay)
        view.confirmToken = msg.token
        view.confirmTitle = '确认' + actionLabel + '？'
        view.confirmBody = resolveConfirmBody(msg.message, actionId, actionLabel, brandName, confirmDefaultBody)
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
        if (status === 'waiting_unlock') armWaitingUnlockToken(lastExecuteToken, msg.remainingMs, msg.queueId)
        else clearWaitingUnlockToken()
        const ok = isExecutionSuccessStatus(status)
        if (ok) pulseShort()
        else pulseFailure()
        showToast(msg.message || (ok ? '指令已发送' : '操作未执行'))
        scheduleStatusPoll(postExecuteSyncMs)
        return
      }
      if (active && active.type === 'switch_vehicle') {
        clearConfirmOverlay()
        if (status === 'ready' || status === 'ok') {
          pulseShort()
          showToast(msg.message || ('已切换至' + view.vehicleName))
        } else {
          pulseFailure()
          showToast(msg.message || '切换车辆未完成')
        }
        scheduleStatusPoll()
        return
      }
      if (active && active.type === 'confirm_vehicle_switch') {
        clearConfirmOverlay()
        if (status === 'ready' || status === 'ok') {
          pulseShort()
          showToast(msg.message || ('已确认切换至' + view.vehicleName))
        } else {
          pulseFailure()
          showToast(msg.message || '车型确认未完成')
        }
        scheduleStatusPoll()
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
    statusMisses = 0
    helloRetryCount = 0
    slotLoadingSince = {}
    recentHelloIds.length = 0
    clearHelloRetryTimer()
    const hadPendingCancel = !!pendingCancelReqId
    clearPendingWaitingCancel()
    clearHold()
    if (hadPendingCancel) {
      pulseFailure()
      showToast('取消未送达，请在手机核对')
    }
    autoExecuteAction = ''
    stopStatusPoll()
    clearPendingRequest()
    handshakeDone = false
    view.connectionOnline = false
    view.vehiclePickerOpen = false
    if (switchingVehicleId) {
      switchingVehicleId = ''
      view.switchingVehicleId = ''
      syncVehiclesActiveState()
    }
    clearConfirmOverlay()
  }

  function cancelActiveConfirmation(sendCancelPacket) {
    const token = view.confirmToken
    clearConfirmOverlay()
    if (sendCancelPacket && token && token !== TIER3_CONFIRM_TOKEN && token.length === 36 && isTransportOnline() && features.indexOf('cancel') !== -1) {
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
    homeTouchSession = null
    visible = false
    clearHold()
    autoExecuteAction = ''
    stopStatusPoll()
    view.vehiclePickerOpen = false
    if (switchingVehicleId) {
      switchingVehicleId = ''
      view.switchingVehicleId = ''
      syncVehiclesActiveState()
    }
    if (view.confirmVisible) cancelActiveConfirmation(true)
    clearHelloRetryTimer()
    clearPendingRequest()
    releaseKeepScreenOn()
  }

  function clearToastTimer() {
    cancelSchedule(toastTimer)
    toastTimer = null
  }

  function triggerAuthenticatedRefresh() {
    if (pendingReq || view.executing || switchingVehicleId) return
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
    if (pendingReq || view.executing || view.confirmVisible || switchingVehicleId) return false
    if (features.indexOf('open_phone') !== -1) {
      return sendRequest({ v: PROTOCOL_VERSION, id: nextId('open'), type: 'open_phone' }, REQUEST_TIMEOUT_MS)
    }
    showToast('请在手机打开「口袋车控」完成车辆组件绑定')
    triggerAuthenticatedRefresh()
    return true
  }

  function resolveRelativeVehicleId(stepOffset) {
    if (vehicles.length < 2) return ''
    let currentIdx = -1
    for (let i = 0; i < vehicles.length; i++) {
      if (vehicles[i].id === vehicleId) {
        currentIdx = i
        break
      }
    }
    const delta = (typeof stepOffset === 'number' && stepOffset !== 0) ? Math.trunc(stepOffset) : 1
    const baseIdx = currentIdx >= 0 ? currentIdx : 0
    const targetIdx = ((baseIdx + delta) % vehicles.length + vehicles.length) % vehicles.length
    return vehicles[targetIdx] ? vehicles[targetIdx].id : ''
  }

  function openVehiclePicker(focusOffset) {
    renewKeepScreenOn()
    clearHold()
    if (vehicles.length < 2) return false
    if (!isTransportOnline() || !handshakeDone) {
      showToast(notConnectedToast)
      return false
    }
    if (switchingVehicleId) {
      showToast('正在切换车辆，请稍候')
      return false
    }
    pickerFocusId = resolveRelativeVehicleId(focusOffset)
    syncVehiclesActiveState()
    view.vehiclePickerOpen = true
    view.settingsOpen = false
    view.themeEditorOpen = false
    emit()
    return true
  }

  function closeVehiclePicker() {
    renewKeepScreenOn()
    if (!view.vehiclePickerOpen) return
    view.vehiclePickerOpen = false
    pickerFocusId = ''
    syncVehiclesActiveState()
    emit()
  }

  function stepPickerFocus(delta) {
    renewKeepScreenOn()
    if (!view.vehiclePickerOpen || vehicles.length < 2) return false
    const step = (typeof delta === 'number' && delta < 0) ? -1 : 1
    let currentIdx = -1
    const anchorId = pickerFocusId || vehicleId
    for (let i = 0; i < vehicles.length; i++) {
      if (vehicles[i].id === anchorId) {
        currentIdx = i
        break
      }
    }
    const nextIdx = currentIdx >= 0
      ? ((currentIdx + step) % vehicles.length + vehicles.length) % vehicles.length
      : 0
    pickerFocusId = vehicles[nextIdx] ? vehicles[nextIdx].id : ''
    syncVehiclesActiveState()
    pulseShort()
    emit()
    return true
  }

  function openSettingsFromPicker() {
    if (isLite) return false
    renewKeepScreenOn()
    clearHold()
    gestureSettingsOverride = true
    pickerFocusId = ''
    syncVehiclesActiveState()
    view.vehiclePickerOpen = false
    view.settingsOpen = true
    view.themeEditorOpen = false
    pulseShort()
    emit()
    return true
  }

  function isHomeGestureBlocked() {
    if (view.confirmVisible || view.vehiclePickerOpen || view.settingsOpen || view.themeEditorOpen) return true
    if (view.executing || switchingVehicleId) return true
    if (view.holdingAction && view.holdProgress >= GESTURE_HOLD_LOCK_PROGRESS) return true
    return false
  }

  function handleHomeLeftSwipe() {
    renewKeepScreenOn()
    homeTouchSession = null
    if (isHomeGestureBlocked()) return false
    clearHold()
    if (vehicles.length >= 2 && isTransportOnline() && handshakeDone) {
      suppressTapSlotUntil = clock() + 500
      pulseShort()
      return openVehiclePicker(1)
    }
    if (!isLite) {
      suppressTapSlotUntil = clock() + 500
      gestureSettingsOverride = true
      pulseShort()
      openSettings()
      return true
    }
    if (vehicles.length >= 2) {
      suppressTapSlotUntil = clock() + 500
      return openVehiclePicker(1)
    }
    return false
  }

  function handleSinglePageVerticalSwipe(direction) {
    renewKeepScreenOn()
    homeTouchSession = null
    if (twoPage || isHomeGestureBlocked()) return false
    if (vehicles.length < 2) return false
    clearHold()
    suppressTapSlotUntil = clock() + 500
    const offset = direction === 'down' ? -1 : 1
    pulseShort()
    return openVehiclePicker(offset)
  }

  function onHomeTouchStart(evt) {
    homeTouchSession = null
    if (isHomeGestureBlocked()) return false
    if (evt && evt.touches && evt.touches.length > 1) return false
    const touch = extractWearTouchPoint(evt, null, false)
    const pt = readWearTouchXY(touch)
    if (!pt) return false
    if (pt.x >= 0 && pt.x <= HOME_EDGE_BACK_GUARD_PX) return false
    const id = touch && touch.identifier !== undefined ? touch.identifier : 0
    homeTouchSession = { id: id, startX: pt.x, startY: pt.y, startedAt: clock() }
    return true
  }

  function onHomeTouchEnd(evt) {
    const sessionTouch = homeTouchSession
    homeTouchSession = null
    if (!sessionTouch || isHomeGestureBlocked()) return false
    const elapsed = clock() - sessionTouch.startedAt
    if (elapsed > HOME_SWIPE_MAX_DURATION_MS) return false
    const touch = extractWearTouchPoint(evt, sessionTouch.id, true)
    const pt = readWearTouchXY(touch)
    if (!pt) return false
    const dx = pt.x - sessionTouch.startX
    const dy = pt.y - sessionTouch.startY
    const absDx = Math.abs(dx)
    const absDy = Math.abs(dy)
    if (dx <= -HOME_LEFT_SWIPE_MIN_PX && absDx >= absDy * HOME_SWIPE_AXIS_RATIO) {
      return handleHomeLeftSwipe()
    }
    if (!twoPage && absDy >= HOME_VERTICAL_SWIPE_MIN_PX && absDy >= absDx * HOME_SWIPE_AXIS_RATIO) {
      return handleSinglePageVerticalSwipe(dy < 0 ? 'up' : 'down')
    }
    return false
  }

  function onHomeTouchCancel() {
    homeTouchSession = null
  }

  function selectVehicle(targetId) {
    renewKeepScreenOn()
    clearHold()
    if (!isValidVehicleId(targetId)) return false
    if (!isTransportOnline() || !handshakeDone) {
      view.vehiclePickerOpen = false
      showToast(notConnectedToast)
      return false
    }
    if (targetId === vehicleId && !switchingVehicleId) {
      if (view.vehiclePickerOpen) {
        view.vehiclePickerOpen = false
        emit()
      }
      return false
    }
    if (switchingVehicleId || pendingReq || view.executing) {
      showToast('正在切换车辆，请稍候')
      return false
    }
    let found = null
    for (let i = 0; i < vehicles.length; i++) {
      if (vehicles[i].id === targetId) {
        found = vehicles[i]
        break
      }
    }
    if (vehicles.length > 0 && !found) return false

    view.vehiclePickerOpen = false
    clearConfirmOverlay()
    clearWaitingUnlockToken()
    switchingVehicleId = targetId
    view.switchingVehicleId = targetId
    view.refreshing = true
    syncVehiclesActiveState()
    rebuildSlots()
    emit()
    return sendRequest({
      v: PROTOCOL_VERSION,
      id: nextId('switch'),
      type: 'switch_vehicle',
      vehicleId: targetId
    }, REQUEST_TIMEOUT_MS)
  }

  function cycleNextVehicle() {
    renewKeepScreenOn()
    clearHold()
    if (vehicles.length < 2) return false
    if (!isTransportOnline() || !handshakeDone) {
      showToast(notConnectedToast)
      return false
    }
    if (switchingVehicleId || pendingReq || view.executing) {
      showToast('正在切换车辆，请稍候')
      return false
    }
    let currentIdx = -1
    for (let i = 0; i < vehicles.length; i++) {
      if (vehicles[i].id === vehicleId) {
        currentIdx = i
        break
      }
    }
    const nextIdx = currentIdx >= 0 ? (currentIdx + 1) % vehicles.length : 0
    pulseShort()
    return selectVehicle(vehicles[nextIdx].id)
  }

  function dispatchPrepare(actionId, autoExec) {
    if (!visible || !actionId || !isTransportOnline() || !handshakeDone || statusMisses >= 3) {
      showToast(notConnectedToast)
      return false
    }
    if (switchingVehicleId) {
      showToast('正在切换车辆，请稍候')
      return false
    }
    if (pendingReq || view.executing || view.confirmVisible) return false
    if (vehicleGuard === 'tier3_confirm') {
      openTier3SwitchConfirmation()
      return false
    }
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
    if (acceptsPrepareDirection(actionId, dir)) payload.controlDirection = dir
    if (vehicleId) payload.vehicleId = vehicleId
    return sendRequest(payload, REQUEST_TIMEOUT_MS)
  }

  function tapSlot(actionId) {
    renewKeepScreenOn()
    if (view.vehiclePickerOpen || view.settingsOpen) return
    if (suppressTapSlotUntil > 0 && clock() <= suppressTapSlotUntil) {
      suppressTapSlotUntil = 0
      return
    }
    if (switchingVehicleId) {
      showToast('正在切换车辆，请稍候')
      return
    }
    if (isTransportOnline() && handshakeDone && vehicleGuard === 'tier3_confirm') {
      openTier3SwitchConfirmation()
      return
    }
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
    if (!actionId || !isTransportOnline() || !handshakeDone || pendingReq || view.executing || view.confirmVisible || switchingVehicleId) {
      return
    }
    if (vehicleGuard === 'tier3_confirm') {
      openTier3SwitchConfirmation()
      return
    }
    if (availableActions.indexOf(actionId) === -1) return
    view.holdingAction = actionId
    holdStep = 0
    const startedAt = clock()
    view.holdProgress = Math.round((100 * holdStep) / HOLD_STEPS)
    emit()

    function stepTick() {
      holdTimer = schedule(function () {
        holdTimer = null
        if (!visible || view.holdingAction !== actionId) return
        holdStep += 1
        view.holdProgress = Math.min(99, Math.round((100 * holdStep) / HOLD_STEPS))
        if (view.holdProgress >= GESTURE_HOLD_LOCK_PROGRESS) {
          homeTouchSession = null
        }
        if (holdStep >= HOLD_STEPS && clock() - startedAt >= HOLD_STEP_MS * HOLD_STEPS) {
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
    if (!visible) return
    renewKeepScreenOn()
    if (!view.confirmVisible || !view.confirmToken || !view.confirmAction || view.executing) return
    if (!isTransportOnline() || !handshakeDone) {
      cancelActiveConfirmation(false)
      showToast(disconnectedConfirmToast)
      return
    }
    if (view.confirmToken === TIER3_CONFIRM_TOKEN) {
      view.executing = true
      emit()
      sendRequest({
        v: PROTOCOL_VERSION,
        id: nextId('cfmsw'),
        type: 'confirm_vehicle_switch',
        vehicleId: vehicleId
      }, REQUEST_TIMEOUT_MS)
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
    view.vehiclePickerOpen = false
    view.settingsOpen = true
    view.themeEditorOpen = false
    emit()
  }

  function closeSettings() {
    if (isLite) return
    renewKeepScreenOn()
    gestureSettingsOverride = false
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
    openVehiclePicker: openVehiclePicker,
    closeVehiclePicker: closeVehiclePicker,
    stepPickerFocus: stepPickerFocus,
    openSettingsFromPicker: openSettingsFromPicker,
    handleHomeLeftSwipe: handleHomeLeftSwipe,
    handleSinglePageVerticalSwipe: handleSinglePageVerticalSwipe,
    onHomeTouchStart: onHomeTouchStart,
    onHomeTouchEnd: onHomeTouchEnd,
    onHomeTouchCancel: onHomeTouchCancel,
    selectVehicle: selectVehicle,
    cycleNextVehicle: cycleNextVehicle,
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
