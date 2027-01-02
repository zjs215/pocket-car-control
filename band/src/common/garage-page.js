import { rangeText, readSnapshot, writeSnapshot, parkingFor } from './snapshot.js'
import { actionIcon } from './action-icons.js'
import { THEME_ASSET, THEME_SYNC_FEATURE, THEME_CHUNK_RETRIES, acceptThemeChunk, createThemeTransfer, readOnlineTheme,
  sameOnlineTheme, saveThemeImage, themeRequest, validThemeToken } from './online-theme.js'
import { clearCachedCarImage, createCarImageCacheState, persistCarImageCache, readCachedCarImage, saveCarImageChunks,
  saveCarImageCheckpoint } from './car-image.js'
import { persistControlIconCache, readCachedControlIcons, saveControlIcon } from './control-icons.js'
import { CLASSIC_THEME, THEME_IDS, THEME_NAMES, parseThemeStorage, readTheme, themeVariant,
  themeDelay, themeImage, themeTimeLabel } from './theme.js'
import { DEFAULT_LAYOUT, detectDeviceProfile, layoutClasses, layoutConfig, variantClass, watchControlsClasses, watchHomeClasses, wireScreenFormFactor } from './layout.js'
import manifest from '../manifest.json'
import { compactWearChargingMotion, vehicleMotionDot, vehicleMotionTone } from './motion-dot.js'
import { buildVelaOrbitalSlots, createDisabledOuterRingSpec, resolveVelaOuterRingSpec } from './circular-ring.js'
import { buildVelaSquareHudSlots, createDisabledSquareBandSpec, resolveVelaSquareBandSpec } from './square-band-dial.js'

const ACTIONS = [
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
  ['lynk_unlock', '功能1'], ['lynk_window', '功能2'],
  ['lynk_kjck', '功能3'], ['lynk_ccqk', '功能4']
]
function homeActions(brand, dial) {
  if (brand === 'JIYUE') return 5
  return dial && typeof dial === 'object' && dial.slots >= 5 ? 5 : 4
}
const ALERT_MOTION_RE = /未驻车|未停车|未关|未闭|未锁|开启|打开|已开|充电|充满|快充|慢充|超充|补能|已插枪|行驶|驾驶|移动|异常|故障|告警|警告/
const gridColumns = count => count === 3 || count === 5 ? 3 : 2
const STATUS_INTERVAL_MS = 12000
const CONNECT_WAIT_INTERVAL_MS = 400
const CONTROL_STATUS_INTERVAL_MS = 1500
const PHONE_CONFIRM_INTERVAL_MS = 2500
const TOAST_DURATION_MS = 2800
const BLOCKED_TOAST_DURATION_MS = 5200

function summarizeBlockedControlNotice(message) {
  const raw = typeof message === 'string' ? message.trim() : ''
  if (!raw) return '未发送：操作被拦截，请在手机核对'
  if (/允许跳转官方\s*App|前台执行/.test(raw)) {
    return '未发送：请在手机开启允许跳转官方 App'
  }
  const body = raw.replace(/^未发送[：:\s]*/, '')
  return '未发送：' + (body.length > 20 ? body.slice(0, 20) + '…' : body)
}

function formatBlockedReceiptToast(message) {
  const raw = typeof message === 'string' ? message.trim() : ''
  if (!raw) return '未发送：操作被拦截，请在手机核对'
  return /^未发送[：:\s]/.test(raw) ? raw : ('未发送：' + raw)
}
const PROTOCOL = 1
const MIN_PHONE_APP = '0.1.14'
const COMPACT_EXECUTE_ACK = 'compact_execute_ack'
const WAITING_UNLOCK_FEATURE = 'waiting_unlock'
const CANCEL_ACK_FEATURE = 'cancel_ack'
const CANCEL_ACK_TIMEOUT_MS = 5000
const HELLO_TIMEOUT_MS = 2000
const READ_RETRY_MS = 500
const MAX_REPLY_BYTES = 2048
const EVENT_LOG_KEY = 'connection-events'
const EVENT_LOG_LIMIT = 20
const HAPTICS_KEY = 'control-haptics'
const TRIGGER_MODE_KEY = 'control-trigger'
const TRIGGER_DIALOG = 'dialog'
const TRIGGER_LONG_PRESS = 'long_press'
const HOLD_STEP_MS = 140
const HOLD_STEPS = 5
const HOLD_SLOP_PX = 12
const CAPSULE_HOLD_SLOP_PX = 18
const HOME_LEFT_SWIPE_MIN_PX = 48
const HOME_VERTICAL_SWIPE_MIN_PX = 46
const HOME_EDGE_BACK_GUARD_PX = 32
const HOME_SWIPE_MAX_DURATION_MS = 700
const HOME_SWIPE_AXIS_RATIO = 1.5
const AUTO_EXIT_KEY = 'auto-exit'
const AUTO_EXIT_MIN_SECONDS = 10
const AUTO_EXIT_MAX_SECONDS = 60
const DEFAULT_AUTO_EXIT_SECONDS = 10
const THEME_LOCAL_KEY = 'theme-local'
const THEME_PHONE_KEY = 'theme-phone'
const THEME_LIBRARY_KEY = 'theme-library'
const THEME_CHECKPOINT_KEY = 'theme-checkpoint'
const THEME_SAVE_TIMEOUT_MS = 8000
const RECT_TWO_PAGE_KEY = 'rect-two-page'
const CIRCLE_TWO_PAGE_KEY = 'circle-two-page'
const STATUS_WAIT_MS = 11000
const REFRESH_WAIT_MS = 14000
const BAND_DISPLAY_FEATURE = 'band_display'
const STARTUP_ASSET_WAIT_MS = 450
const STARTUP_DISPLAY_WAIT_MS = 3200
const CAR_IMAGE_SYNC_RETRIES = 2
const FAILURE_PULSE_GAP_MS = 200
const CONTROLS_PULL_THRESHOLD = 50
const CAPSULE_CONTROLS_PULL_THRESHOLD = 42
function validBandDisplay(value) {
  return value && typeof value.twoPage === 'boolean' && isNonNegativeInt(value.revision)
}

function assetRequest(type) {
  return type === 'car_image' || type === 'control_icon' || type === THEME_ASSET
}

const SWITCH_VEHICLE_FEATURE = 'switch_vehicle'
const CONFIRM_VEHICLE_SWITCH_FEATURE = 'confirm_vehicle_switch'
const TIER3_CONFIRM_SENTINEL = '__confirm_vehicle_switch__'
const VEHICLE_ID_RE = /^[A-Za-z0-9_-]{3,48}$/

const REQUEST_FEATURES = {
  refresh: 'refresh', prepare: 'confirm', execute: 'confirm', cancel: 'cancel', car_image: 'car_image',
  control_icon: 'control_icons', open_phone: 'open_phone',
  switch_vehicle: SWITCH_VEHICLE_FEATURE, confirm_vehicle_switch: SWITCH_VEHICLE_FEATURE
}

function parseWireVehicles(raw, activeId) {
  if (!Array.isArray(raw) || raw.length < 2) return []
  const seen = {}
  const out = []
  for (let i = 0; i < raw.length; i++) {
    const item = raw[i]
    if (!item || typeof item !== 'object') continue
    const id = typeof item.id === 'string' ? item.id.trim() : ''
    if (!VEHICLE_ID_RE.test(id) || seen[id]) continue
    seen[id] = true
    const name = typeof item.name === 'string' && item.name.trim() ? item.name.trim().slice(0, 16) : '我的座驾'
    const type = item.type === 'two_wheel' ? 'two_wheel' : 'car'
    const metric = typeof item.metric === 'string' ? item.metric.trim().slice(0, 16) : ''
    const guard = typeof item.guard === 'string' ? item.guard.trim() : ''
    const isActive = !!(activeId && activeId === id)
    const tags = []
    tags.push(type === 'two_wheel' ? '两轮' : '汽车')
    if (metric) tags.push(metric)
    if (guard === 'tier2_fused') tags.push('异车熔断')
    else if (guard === 'tier3_confirm') tags.push('待确认')
    out.push({
      id,
      name,
      type,
      metric,
      guard,
      active: isActive,
      focused: false,
      badgeText: isActive ? '当前' : '切换',
      subtitle: tags.join(' · ')
    })
  }
  return out.length >= 2 ? out : []
}
const WINDOW_ACTIONS = ['window_vent', 'window_open']
const SWITCH_LABELS = { li_remote: '授权驾驶', li_frunk: '前备厢', li_left: '左侧滑门', li_right: '右侧滑门', li_wheel: '方向盘加热', climate: '空调', heat: '升温', cool: '降温', purify: '净化', defrost: '除霜', engine: '发动机', charge_port: '充电口', sunroof: '天窗', sentry: '哨兵' }
const DEFAULT_VEHICLE_NAME = '我的座驾'
const BUILTIN_REQUIRED_STATUS = ['GALAXY', 'GEELY']
const NO_ACTION = {
  id: '', label: '', displayLabel: '', displayHint: '', labelToneStyle: '', style: '', tileStateStyle: '', icon: '', iconStyle: '', symbolStyle: '', labelStyle: '', hintStyle: '',
  watchOrbStyle: '', watchOrbSizeStyle: '', watchOrbDayStyle: '', watchOrbIconStyle: '', watchCellStyle: '',
  watchCellStateStyle: '', watchCellLabelStyle: '', watchCellHintStyle: '', watchCellCopyStyle: '', hint: ''
}

function normalizeVehicleName(value) {
  if (typeof value !== 'string') return DEFAULT_VEHICLE_NAME
  const trimmed = value.trim()
  return trimmed ? trimmed.slice(0, 24) : DEFAULT_VEHICLE_NAME
}

function versionParts(value) {
  const match = typeof value === 'string' && /^(\d+)\.(\d+)\.(\d+)$/.exec(value)
  return match ? match.slice(1).map(Number) : null
}

function protocolEra(major) {
  // BandMessage protocol v1 spans 0.x (from MIN_PHONE_APP 0.1.14) and 1.x GA harmoniously;
  // major >= 2 is reserved for breaking app-era upgrades.
  return major <= 1 ? 1 : major
}

function compatibilityMessage(reply) {
  if (reply.v !== PROTOCOL || reply.protocol !== PROTOCOL) return '请将手机和手环更新到配套版本'
  const phone = versionParts(reply.phoneApp)
  if (!phone) return ''
  const band = versionParts(manifest.versionName)
  const minimum = versionParts(MIN_PHONE_APP)
  if (band) {
    const phoneEra = protocolEra(phone[0])
    const bandEra = protocolEra(band[0])
    if (phoneEra > bandEra) return '请更新手环端到配套版本'
    if (phoneEra < bandEra) return '请更新手机端到配套版本'
  }
  for (let i = 0; i < minimum.length; i++) {
    if (phone[i] < minimum[i]) return '请更新手机端到配套版本'
    if (phone[i] > minimum[i]) break
  }
  return ''
}

function exceedsReplyLimit(text) {
  if (text.length > MAX_REPLY_BYTES) return true
  let bytes = 0
  for (let i = 0; i < text.length; i++) {
    const unit = text.charCodeAt(i)
    if (unit < 0x80) bytes += 1
    else if (unit < 0x800) bytes += 2
    else {
      const next = text.charCodeAt(i + 1)
      if (unit >= 0xd800 && unit <= 0xdbff && next >= 0xdc00 && next <= 0xdfff) {
        bytes += 4
        i += 1
      } else bytes += 3
    }
    if (bytes > MAX_REPLY_BYTES) return true
  }
  return false
}

function isInt(value) {
  return typeof value === 'number' && isFinite(value) && Math.floor(value) === value
}

function isNonNegativeInt(value) {
  return isInt(value) && value >= 0
}

function validPercent(value) {
  return typeof value === 'number' && value >= 0 && value <= 100 ? value : null
}

function energyReading(km, percent) {
  if (typeof km === 'number' && km >= 0) return { value: String(km), unit: '\u00a0km' }
  if (percent !== null) return { value: String(percent), unit: '%' }
  return { value: '—', unit: '\u00a0km' }
}

function estimateEnergyBarPercent(km, refSpan) {
  if (typeof km !== 'number' || !isFinite(km) || km < 0) return null
  if (km === 0) return 0
  const span = Math.max(km, refSpan)
  return Math.max(1, Math.min(100, Math.round((km * 100) / span)))
}

function totalReading(data, electricPercent, fuelPercent, dial) {
  if (dial && dial.hero === 'elec_pct' && electricPercent !== null) {
    return { value: String(electricPercent), unit: '%' }
  }
  const totalKm = rangeText(data.totalKm)
  if (totalKm !== '—') return { value: totalKm, unit: '\u00a0km' }
  const electricKm = rangeText(data.electricKm)
  const fuelKm = rangeText(data.fuelKm)
  if (electricKm !== '—' && fuelKm !== '—') {
    return { value: String(Number(electricKm) + Number(fuelKm)), unit: '\u00a0km' }
  }
  if (electricKm !== '—' && fuelKm === '—') return { value: electricKm, unit: '\u00a0km' }
  if (electricKm === '—' && fuelKm !== '—') return { value: fuelKm, unit: '\u00a0km' }
  if (electricPercent !== null && fuelPercent === null && fuelKm === '—') {
    return { value: String(electricPercent), unit: '%' }
  }
  if (fuelPercent !== null && electricPercent === null && electricKm === '—' && fuelKm === '—') {
    return { value: String(fuelPercent), unit: '%' }
  }
  return { value: '—', unit: '\u00a0km' }
}

function knownActions(ids) {
  if (!Array.isArray(ids)) return []
  return ids.filter((id, index) => ids.indexOf(id) === index && ACTIONS.some(action => action[0] === id))
}

function needsDirection(action, hasDirectionMap, tapActions) {
  return (!tapActions || !tapActions.includes(action))
    && (action === 'lock' ? hasDirectionMap : WINDOW_ACTIONS.includes(action) || !!SWITCH_LABELS[action])
}

function readControlDirections(directions, lockState) {
  const result = {}
  if (directions) {
    for (const [action] of ACTIONS) {
      const direction = directions[action]
      if (action === 'lock' ? direction === 'lock' || direction === 'unlock'
        : needsDirection(action, true) && (direction === 'open' || direction === 'close')) {
        result[action] = direction
      }
    }
  } else if (lockState === 'locked' || lockState === 'unlocked') {
    result.lock = lockState === 'locked' ? 'unlock' : 'lock'
  }
  return result
}

function controlLabel(action, direction) {
  if (action === 'lock') {
    if (direction === 'lock') return '上锁'
    if (direction === 'unlock') return '解锁'
  }
  if (WINDOW_ACTIONS.includes(action) && direction === 'close') return '关窗'
  if (SWITCH_LABELS[action] && direction) return (direction === 'open' ? '开' : '关') + SWITCH_LABELS[action]
  return ACTIONS.find(item => item[0] === action)[1]
}

function readLynkControlLabels(brand, labels, mapped, states) {
  const result = {}
  if (!labels || typeof labels !== 'object') return result
  for (const action of mapped) {
    if (typeof labels[action] !== 'string') continue
    const isLynkSlot = action.indexOf('lynk_') === 0
    if (isLynkSlot && (brand !== 'LYNKCO' || (states && states[action] === 'unknown'))) continue
    const label = labels[action].trim()
    if (label && Array.from(label).length <= 4 && !/^功能[1-4]$/.test(label) && label !== '待验证') result[action] = label
  }
  return result
}

const STALLED_LOADING_MS = 15000

function readControlStates(states, mapped, confirming = false) {
  const result = {}
  if (!states) return result
  for (const action of mapped) {
    const state = states[action]
    if (state === 'unknown' || (state === 'loading' && !confirming)
        || (state === 'state_unknown' && action.indexOf('lynk_') === 0)) result[action] = state
  }
  return result
}

function convergeStalledLoading(states, mapped, activePending, labels, sinceMap, now) {
  if (!sinceMap) return states
  for (const k of Object.keys(sinceMap)) {
    if (mapped.indexOf(k) < 0 || states[k] !== 'loading') delete sinceMap[k]
  }
  let out = null
  for (const action of mapped) {
    if (states[action] !== 'loading') continue
    if (activePending) {
      sinceMap[action] = now
      continue
    }
    const t0 = typeof sinceMap[action] === 'number' ? sinceMap[action] : (sinceMap[action] = now)
    if (now >= t0 && now - t0 >= STALLED_LOADING_MS) {
      if (!out) out = Object.assign({}, states)
      out[action] = (action.indexOf('lynk_') === 0 && labels && labels[action]) ? 'state_unknown' : 'unknown'
    }
  }
  return out || states
}

function controlHint(action, state) {
  if (state === 'loading') return '加载中'
  if (state === 'state_unknown' || (state === 'unknown' && action.indexOf('lynk_') !== 0)) return '状态未知'
  return ''
}

const UNLOCKED_MOTION = /车锁未关|未上锁|未锁车|未闭锁|车门未锁/

function isVehicleUnlocked(lockState, motion) {
  return lockState === 'unlocked' || (typeof motion === 'string' && UNLOCKED_MOTION.test(motion))
}

function blocksControl(action, labels, states) {
  return states[action] === 'loading' || states[action] === 'unknown' || (action.indexOf('lynk_') === 0 && !labels[action])
}

function isForegroundBlockedCopy(text) {
  return typeof text === 'string' && text.indexOf('允许跳转官方 App 执行') >= 0
}

function actionRows(ids, available, linked, controlPending, directions, profile = DEFAULT_LAYOUT,
  labels = {}, day = false, states = {}, shortRect = false, syncedIcons = null, lockUnlocked = false, textScale = 'M',
  blocked = {}, controlNotice = '') {
  const columns = layoutConfig(profile).columns
  const rowSize = columns === 1 ? 1 : gridColumns(ids.length)
  const watchSize = columns === 1 ? 'single'
    : ids.length <= 1 ? 'hero' : ids.length === 2 ? 'pair' : rowSize === 3 ? 'trio' : 'grid'
  const watchTileClass = base => base + ' ' + base + '-' + watchSize
  const rect = profile === 'rect'
  const capsule = profile === 'capsule'
  const capTier = !capsule ? ''
    : (ids.length <= 2 ? 'hero' : (ids.length === 3 ? 'trio' : (ids.length >= 5 ? 'five' : '')))
  const capScaleSuffix = textScale === 'S' ? 's' : (textScale === 'L' ? 'l' : '')
  const dedicatedUnlock = ids.indexOf('unlock') >= 0
  function tile(id, solo) {
    const unverified = id.indexOf('lynk_') === 0 && !labels[id]
    const label = unverified ? '待验证' : labels[id] || controlLabel(id, directions[id])
    const path = actionIcon(id, directions[id], labels[id], dedicatedUnlock)
    const synced = !unverified && syncedIcons && typeof syncedIcons[id] === 'string' ? syncedIcons[id] : ''
    const icon = synced || (day ? path.replace('/common/images/', '/common/day-icons/') : path)
    const isAvailable = !blocksControl(id, labels, states) && available.indexOf(id) >= 0
    const isActive = isAvailable && (directions[id] === 'close'
      || (id === 'lock' && directions[id] === 'lock' && (!dedicatedUnlock || lockUnlocked)))
    const size = solo ? ' full-tile' : ''
    const state = isAvailable ? 'ready' : linked ? 'paused' : 'unassigned'
    const slotHint = controlHint(id, states[id])
    const isLoading = states[id] === 'loading'
    let hint = ''
    if (!linked) hint = '待连接'
    else if (slotHint) hint = slotHint
    else if (unverified) hint = controlLabel(id, null)
    else if (!isAvailable && !controlPending) {
      hint = (isForegroundBlockedCopy(blocked && blocked[id]) || isForegroundBlockedCopy(controlNotice))
        ? '需开允许跳转' : '暂不可用'
    }
    const displayLabel = isLoading ? '加载中' : label
    const displayHint = isLoading ? '' : hint
    const labelToneStyle = isLoading
      ? (day ? ' watch-cell-label-loading-day' : ' watch-cell-label-loading')
      : (day ? ' theme-ink-day' : '')
    const labelChars = capsule ? Array.from(displayLabel).length : 0
    const capLabelFit = !capsule ? ''
      : (labelChars >= 5 ? ' cap-label-5c' : (labelChars === 4 && textScale === 'L' ? ' cap-label-4c-l' : ''))
    const capTierClass = capTier ? ('-' + capTier) : ''
    const capScaleGroup = capTier === 'hero' || capTier === 'trio'
      ? 'trio-'
      : (capTier === 'five' ? 'five-' : '')
    return {
      id, label, displayLabel, displayHint, labelToneStyle, icon, hint, isAvailable, isActive, isLoading,
      style: variantClass('tile ' + state + size, profile) + (rect ? ' tile-rect' : ''),
      tileStateStyle: day
        ? (isAvailable ? (isActive ? ' tile-active-day' : '') : ' tile-paused-day')
        : (isAvailable ? (isActive ? ' tile-active' : '') : ' tile-paused'),
      iconStyle: variantClass(isAvailable ? 'tile-icon' : 'tile-icon muted-icon', profile) + (rect ? ' tile-icon-rect' : ''),
      symbolStyle: variantClass(isAvailable ? 'tile-symbol symbol-ready' : 'tile-symbol', profile)
        + (rect ? ' tile-symbol-rect' : '')
        + (capsule && day ? ' tile-symbol-capsule-day' : ''),
      labelStyle: variantClass('tile-label', profile)
        + (capScaleSuffix ? (capsule ? (' dial-tile-label-capsule-' + capScaleSuffix) : (' dial-tile-label-' + capScaleSuffix)) : '')
        + capLabelFit,
      copyStyle: variantClass('tile-copy', profile) + (rect ? ' tile-copy-rect' : ''),
      hintStyle: variantClass('tile-hint', profile),
      watchOrbStyle: isAvailable
        ? (isActive ? 'watch-orb watch-orb-ready watch-orb-active' : 'watch-orb watch-orb-ready')
        : linked ? 'watch-orb watch-orb-paused' : 'watch-orb',
      watchOrbSizeStyle: 'watch-orb-' + watchSize
        + (capsule ? (' watch-orb-capsule' + (capTier ? (' watch-orb-capsule' + capTierClass) : '')
          + (isActive ? ' watch-orb-capsule-active' : '')) : ''),
      watchOrbDayStyle: day
        ? ((isAvailable ? (isActive ? ' watch-orb-active-day' : ' watch-orb-ready-day') : ' watch-orb-paused-day')
          + (capsule ? ' watch-orb-capsule-day' : ''))
        : '',
      watchOrbIconStyle: watchTileClass('watch-orb-icon')
        + (capsule ? (' watch-orb-icon-capsule' + (capTier ? (' watch-orb-icon-capsule' + capTierClass) : '')) : '')
        + (isAvailable ? '' : ' muted-icon'),
      watchCellStyle: watchTileClass('watch-cell') + (rect ? ' watch-cell-rect' : '')
        + (capsule ? (' watch-cell-capsule' + (capTier ? (' watch-cell-capsule' + capTierClass) : '')) : '')
        + (shortRect ? ' watch-cell-rect-short' : '')
        + (rect && ids.length === 5 ? ' watch-cell-five' : ''),
      watchCellStateStyle: day
        ? (isAvailable ? (isActive ? ' watch-cell-active-day' : ' watch-cell-ready-day') : ' watch-cell-paused-day')
        : (isAvailable ? (isActive ? ' watch-cell-active' : ' watch-cell-ready') : ' watch-cell-paused'),
      watchCellLabelStyle: watchTileClass('watch-cell-label')
        + (capsule ? (' watch-cell-label-capsule' + (capTier ? (' watch-cell-label-capsule' + capTierClass) : '')) : '')
        + (capScaleSuffix
          ? (capsule ? (' dial-cell-capsule-' + capScaleGroup + capScaleSuffix) : (' dial-cell-' + watchSize + '-' + capScaleSuffix))
          : '')
        + capLabelFit,
      watchCellHintStyle: 'watch-cell-hint' + (capsule ? ' watch-cell-hint-capsule' : ''),
      watchCellCopyStyle: watchTileClass('watch-control-copy') + (capsule ? ' watch-control-copy-capsule' : '')
    }
  }

  const rows = []
  for (let i = 0; i < ids.length; i += rowSize) {
    const second = rowSize >= 2 && ids[i + 1]
    const third = rowSize === 3 && ids[i + 2]
    rows.push({
      id: ids[i],
      first: tile(ids[i], !second),
      second: second ? tile(second, false) : NO_ACTION,
      third: third ? tile(third, false) : NO_ACTION
    })
  }
  return rows
}

/** Build the QuickApp garage page component definition (full or lite variant). */
export function createGaragePage(options = {}) {
  const LITE = !!options.lite
  const LITE_ROUND_PAGE = LITE && !!options.liteRoundPage
  const REDIRECT_TO_ROUND = LITE && !LITE_ROUND_PAGE && typeof options.redirectToRound === 'function'
    ? options.redirectToRound : null
  const INITIAL_LAYOUT = LITE ? (LITE_ROUND_PAGE ? 'circle' : 'rect') : DEFAULT_LAYOUT
  return {
  private: {
    layoutProfile: INITIAL_LAYOUT,
    ui: layoutClasses(INITIAL_LAYOUT),
    watchHomeSize: 'standard',
    shortRect: false,
    deviceScreenWidth: 0,
    watchHomeUi: watchHomeClasses('standard', INITIAL_LAYOUT),
    watchControlsUi: watchControlsClasses(INITIAL_LAYOUT),
    watchPage: 0,
    homeLayoutReady: LITE,
    startupBandDisplayReady: false,
    redirectedToRound: false,
    circleTwoPageLoaded: false,
    carImageChecked: false,
    vehicleReady: false,
    vehicleReceived: false,
    vehicleWaitExpired: false,
    controlsPullText: '',
    controlsPullOffset: 0,
    controlsPullProgress: 0,
    refreshing: false,
    vehicleName: DEFAULT_VEHICLE_NAME,
    vehicleId: '',
    parkingSpot: '',
    parkingDetail: '',
    parkingMinutes: 0,
    vehicleType: 'car',
    vehicleGuard: '',
    vehicles: [],
    vehiclePickerOpen: false,
    pickerFocusId: '',
    switchingVehicleId: '',
    dialScale: 'M',
    dialRingCfg: null,
    cachedOuterRing: null,
    cachedSquareBand: null,
    showSettings: true,
    gestureSettingsOverride: false,
    brand: 'GALAXY',
    externalBrandName: '',
    refreshBeforePrepare: false,
    carImageSrc: '',
    displayRows: [],
    mode: '',
    modeLabel: '待连接',
    showTotalRange: false,
    total: '—',
    totalUnit: '\u00a0km',
    electric: '—',
    electricUnit: '\u00a0km',
    fuel: '—',
    fuelUnit: '\u00a0km',
    electricPercent: null,
    fuelPercent: null,
    electricBarPercent: null,
    fuelBarPercent: null,
    motion: '等待车况',
    updated: '等待车况',
    emptyLabel: '在手机打开「口袋车控」绑定车辆后即可抬腕控车',
    compatibilityNotice: '',
    setupGuideOpen: false,
    settingsOpen: false,
    themeEditorOpen: false,
    themeEditorError: '',
    themeDraftChoice: 0,
    themeDraftMode: 0,
    themeTimesExpanded: false,
    themeDraftDay: '06:00',
    themeDraftNight: '18:00',
    themeNames: ['跟随手机'].concat(THEME_NAMES),
    themeModes: ['自动日夜', '固定日景', '固定夜景'],
    rangeBreakdown: [],
    themeArt: '',
    onlineThemeVisible: false,
    solidTheme: false,
    themeNight: false,
    themeSummary: '跟随手机 · 经典',
    themePhoneSummary: '经典',
    diagnosticLines: [],
    hapticsEnabled: true,
    triggerMode: TRIGGER_DIALOG,
    holdingAction: '',
    holdProgress: 0,
    autoExitEnabled: true,
    autoExitSeconds: DEFAULT_AUTO_EXIT_SECONDS,
    rectTwoPage: false,
    circleTwoPage: true,
    toastText: '',
    busy: false,
    phoneConfirmation: false,
    controlPending: false,
    confirmTitle: '',
    confirmHint: '',
    confirmIcon: ''
  },

  computed: {
    appVersionText() {
      return '当前版本 ' + manifest.versionName + '（#' + manifest.versionCode + '）'
    },
    canSwitchVehicles() {
      return !!(this.linked && Array.isArray(this.vehicles) && this.vehicles.length >= 2
        && this.supportsRequest(SWITCH_VEHICLE_FEATURE))
    },
    vehicleTitleDisplay() {
      if (!this.vehicleName) return ''
      return this.canSwitchVehicles ? (this.vehicleName + ' ▾') : this.vehicleName
    },
    vehicleSwitchSummary() {
      const count = Array.isArray(this.vehicles) ? this.vehicles.length : 0
      return '当前：' + (this.vehicleName || DEFAULT_VEHICLE_NAME) + '（共 ' + count + ' 辆）'
    },
    isCircularShell() {
      return this.isCircularProfile()
    },
    useTwoPageShell() {
      return this.isTwoPageShell()
    },
    showFlatSingle() {
      return !LITE && this.homeLayoutReady && !this.settingsOpen && !this.useTwoPageShell
        && (this.layoutProfile === 'square' || this.layoutProfile === 'rect')
    },
    flatSingleTall() {
      return this.layoutProfile === 'rect' && !this.shortRect
    },
    showRoundSingle() {
      return this.layoutProfile === 'circle' && !this.circleTwoPage && !this.settingsOpen
    },
    homePhase() {
      if (this.compatibilityNotice) return 'unavailable'
      if (this.vehicleReady) {
        // Full RPK can render the saved shell before the phone handshake.
        if (!LITE) return this.homeLayoutReady ? 'ready' : 'loading'
        const roundSingle = this.layoutProfile === 'circle' && !this.circleTwoPage
        const imageReady = !roundSingle || this.carImageChecked || this.hasRealCarImage || this.vehicleWaitExpired
        const displayReady = !this.canSyncBandDisplay() || this.startupBandDisplayReady
        return this.homeLayoutReady && imageReady && displayReady ? 'ready' : 'loading'
      }
      return this.vehicleReceived || this.vehicleWaitExpired ? 'unavailable' : 'loading'
    },
    hasDisplayMotion() {
      return !!(this.motion && this.motion !== '等待车况')
    },
    motionDisplay() {
      return this.hasDisplayMotion ? compactWearChargingMotion(this.motion) : ''
    },
    isLongMotion() {
      return Array.from(this.motionDisplay).length > 6
    },
    isWrapMotion() {
      return Array.from(this.motionDisplay).length > 13
    },
    isReadOnlyNotice() {
      return this.controlNotice === '当前品牌仅支持读取车况' || this.emptyLabel === '当前品牌仅支持读取车况'
    },
    canOpenPhoneSetup() {
      return this.linked && !this.compatibilityNotice && !this.isReadOnlyNotice && this.supportsRequest('open_phone')
    },
    needsLiteSetupCard() {
      return !this.vehicleReady && this.displayRows.length === 0 && !this.compatibilityNotice
    },
    homeStatusMessage() {
      if (this.compatibilityNotice) return this.compatibilityNotice
      if (this.parkingSpot) return '停车 ' + this.parkingSpot
      if (this.modeLabel === '已连接' || this.modeLabel === '演示') return '手机已连接 · 待绑车'
      if (this.modeLabel === '待连接') return '正在连接手机…'
      return '未连上手机端'
    },
    homeStatusDetail() {
      if (this.parkingSpot && !this.compatibilityNotice) return this.parkingDetail
      if (this.compatibilityNotice) return '请将手机与穿戴端升级至配套版本'
      if (this.modeLabel === '已连接' || this.modeLabel === '演示') {
        return this.controlNotice || ('请在手机「口袋车控」添加' + this.brandName() + '组件后同步')
      }
      return '在手机打开「口袋车控」绑定车辆后即可抬腕控车'
    },
    setupPrimaryText() {
      if (this.canOpenPhoneSetup) return '在手机上打开'
      if (this.modeLabel === '已连接' || this.modeLabel === '演示') return '刷新同步'
      return '立即连接'
    },
    hasRealCarImage() {
      return !!this.carImageSrc
    },
    singleControlRows() {
      if (this.compatibilityNotice) return []
      if (this.layoutProfile === 'rect') {
        const tiles = this.displayRows.map(row => row.first)
        const columns = gridColumns(tiles.length)
        const rows = []
        for (let index = 0; index < tiles.length; index += columns) {
          rows.push({ id: tiles[index].id, tiles: tiles.slice(index, index + columns) })
        }
        return rows
      }
      return this.displayRows.map(row => ({
        id: row.id,
        tiles: [row.first, row.second, row.third].filter(tile => tile && tile.id)
      }))
    },
    twoPageChecked() {
      return this.isCircularProfile() ? this.circleTwoPage : this.rectTwoPage
    },
    canChangeDisplay() {
      return LITE ? this.layoutProfile === 'circle' : this.isCircularProfile() || this.canSyncBandDisplay()
    },
    canEditTheme() {
      return !LITE && this.layoutProfile !== 'capsule'
    },
    displayCarImage() {
      return this.carImageSrc || ''
    },
    hasThemeSurface() {
      return LITE ? false : !!this.themeArt
    },
    motionDotColor() {
      return vehicleMotionDot(this.motion, this.themeDay)
    },
    photoMotionDotColor() {
      return vehicleMotionDot(this.motion, false)
    },
    motionDotClass() {
      return 'motion-dot-' + vehicleMotionTone(this.motion)
    },
    themeDay() {
      return this.hasThemeSurface && !this.themeNight
    },
    themeInk() {
      return this.themeDay ? ' theme-ink-day' : ''
    },
    themeMuted() {
      return this.themeDay ? ' theme-muted-day' : ''
    },
    themeControl() {
      return this.themeDay ? ' theme-control-day' : ''
    },
    themeStage() {
      return this.hasThemeSurface ? (this.themeDay ? ' theme-stage-day' : ' theme-stage-night') : ''
    },
    themeIconPath() {
      return this.themeDay ? '/common/day-icons/' : '/common/images/'
    },
    themeConfirmIcon() {
      let icon = this.confirmIcon
      if (icon.indexOf('internal://') === 0 || icon.indexOf('data:') === 0) {
        if (this.controlIconThemeDay === this.themeDay) return icon
        icon = actionIcon(this.confirmAction, this.controlDirections[this.confirmAction], this.lynkControlLabels[this.confirmAction], this.mapped.indexOf('unlock') >= 0)
      }
      const windowGlyph = icon.match(/\/(window_vent|window_open)\.png$/)
      if (windowGlyph) {
        return '/common/confirm-icons/' + (this.themeDay ? 'day/' : 'night/') + windowGlyph[1] + '.png'
      }
      return this.themeDay ? icon.replace('/common/images/', '/common/day-icons/') : icon
    },
    themePanelClass() {
      return this.hasThemeSurface ? (this.themeNight ? ' theme-panel-night' : ' theme-panel-day') : ''
    },
    themeTileClass() {
      return this.hasThemeSurface ? (this.themeNight ? ' theme-tile-night' : ' theme-tile-day') : ''
    },
    themeTileIconClass() {
      return this.hasThemeSurface ? ' theme-tile-icon' : ''
    },
    controlsPullTransform() {
      return JSON.stringify({ translateY: this.controlsPullOffset + 'px' })
    },
    dialScaleTag() {
      return this.dialScale === 'S' ? 's' : (this.dialScale === 'L' ? 'l' : '')
    },
    dialWatchHeroScale() {
      const s = this.dialScaleTag
      if (this.layoutProfile === 'capsule') {
        const fourDigit = String(this.total || '').length > 3
        const base = this.hasRealCarImage
          ? (fourDigit ? ' watch-hero-cap-4d' : '')
          : (fourDigit ? ' watch-hero-cap-nocar-4d' : ' watch-hero-cap-nocar')
        if (!s) return base
        const tier = this.hasRealCarImage
          ? (fourDigit ? 'cap-4d-' : 'cap-')
          : (fourDigit ? 'cap-nocar-4d-' : 'cap-nocar-')
        return base + ' dial-watch-hero-' + tier + s
      }
      if (!s) return ''
      const tall = this.layoutProfile === 'rect'
      if (!this.hasRealCarImage) return tall ? (' dial-watch-hero-tall-nocar-' + s) : (' dial-watch-hero-nocar-' + s)
      return tall ? (' dial-watch-hero-tall-' + s) : (' dial-watch-hero-' + s)
    },
    dialWatchModelScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      if (this.layoutProfile === 'capsule') return ' dial-watch-model-cap-' + s
      return this.layoutProfile === 'rect' ? (' dial-watch-model-tall-' + s) : (' dial-watch-model-' + s)
    },
    dialWatchTopLeftScale() {
      const s = this.dialScaleTag
      return s ? (' dial-watch-topleft-' + s) : ''
    },
    dialWatchEnergyScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      return this.layoutProfile === 'capsule' ? (' dial-watch-energy-cap-' + s) : (' dial-watch-energy-' + s)
    },
    dialScrollModelScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      return this.layoutProfile === 'capsule' ? (' dial-scroll-model-capsule-' + s) : (' dial-scroll-model-' + s)
    },
    dialScrollTotalScale() {
      const s = this.dialScaleTag
      if (this.layoutProfile === 'capsule') {
        return ' range-total-capsule' + (s ? (' dial-range-total-cap-' + s) : '')
      }
      return s ? (' dial-range-total-' + s) : ''
    },
    dialCapsuleTopTextScale() {
      const s = this.dialScaleTag
      return (this.layoutProfile === 'capsule' && s) ? (' dial-cap-top-' + s) : ''
    },
    dialCapsuleMotionScale() {
      const s = this.dialScaleTag
      return (this.layoutProfile === 'capsule' && s && !this.isLongMotion) ? (' dial-cap-motion-' + s) : ''
    },
    isPureFuelPercentHero() {
      return this.totalUnit === '%' && this.fuelPercent !== null && this.electricPercent === null
    },
    dialRoundNameScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      return this.hasRealCarImage ? (' dial-round-name-' + s) : (' dial-round-name-nocar-' + s)
    },
    dialRoundTotalScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      return this.hasRealCarImage ? (' dial-round-total-' + s) : (' dial-round-total-nocar-' + s)
    },
    dialRoundTileScale() {
      const s = this.dialScaleTag
      return s ? (' dial-round-tile-' + s) : ''
    },
    squareBandDial() {
      if (this.layoutProfile === 'circle') return createDisabledSquareBandSpec()
      return resolveVelaSquareBandSpec({
        profile: this.layoutProfile,
        shortRect: this.shortRect,
        lite: LITE,
        twoPage: this.useTwoPageShell,
        screenWidth: this.deviceScreenWidth,
        dial: this.dialRingCfg || this.dial,
        electricPercent: this.electricPercent,
        fuelPercent: this.fuelPercent,
        electricBarPercent: this.electricBarPercent,
        fuelBarPercent: this.fuelBarPercent,
        total: this.total,
        totalUnit: this.totalUnit,
        motion: this.motion,
        vehicleType: this.vehicleType,
        themeDay: this.themeDay && !this.useTwoPageShell,
        cachedSpec: this.cachedSquareBand
      })
    },
    isSquareBentoLayout() {
      return this.layoutProfile !== 'circle' && !this.compatibilityNotice
        && this.squareBandDial.sqLayout === 'bento_2x2'
    },
    isSquareHudLayout() {
      return this.layoutProfile !== 'circle' && !this.compatibilityNotice
        && this.squareBandDial.sqLayout === 'hud_dock'
    },
    squareHudSlots() {
      if (!this.isSquareHudLayout) return []
      return buildVelaSquareHudSlots(this.singleControlRows)
    },
    outerRing() {
      if (this.layoutProfile !== 'circle') return createDisabledOuterRingSpec()
      return resolveVelaOuterRingSpec({
        isRound: true,
        lite: LITE_ROUND_PAGE,
        dial: this.dialRingCfg,
        electricPercent: this.electricPercent,
        fuelPercent: this.fuelPercent,
        electricBarPercent: this.electricBarPercent,
        fuelBarPercent: this.fuelBarPercent,
        total: this.total,
        totalUnit: this.totalUnit,
        motion: this.motion,
        vehicleType: this.vehicleType,
        themeDay: this.themeDay,
        cachedRing: this.cachedOuterRing
      })
    },
    isOrbitalRoundDock() {
      return this.layoutProfile === 'circle' && !this.compatibilityNotice
        && this.outerRing.roundLayout === 'orbital_dock'
    },
    orbitalSlots() {
      if (!this.isOrbitalRoundDock) return []
      return buildVelaOrbitalSlots(this.singleControlRows)
    },
    dialSquareModelScale() {
      const s = this.dialScaleTag
      return s ? (' dial-sq-model-' + s) : ''
    },
    dialSquareRangeScale() {
      const s = this.dialScaleTag
      if (!s) return ''
      const compact = this.total.length > 3
      if (!this.hasRealCarImage) return compact ? (' dial-sq-range-nocar-compact-' + s) : (' dial-sq-range-nocar-' + s)
      return compact ? (' dial-sq-range-compact-' + s) : (' dial-sq-range-' + s)
    },
    dialSquareTileScale() {
      const s = this.dialScaleTag
      return s ? (' dial-sq-tile-' + s) : ''
    },
    refreshText() {
      if (this.phoneConfirmation) return '请在手机确认'
      if (this.controlPending) return '同步中…'
      if (this.refreshing) return '正在刷新…'
      if (this.busy && this.pending && this.pending.type !== 'hello') return '请稍候…'
      if (this.parkingSpot && (!this.linked || !this.hasReply || (LITE_ROUND_PAGE && this.parkingMinutes))) {
        return 'P ' + this.parkingSpot + (this.parkingMinutes ? ' · ' + this.parkingMinutes + '分' : '')
      }
      return this.updated
    }
  },

  onInit() {
    this.available = []
    this.mapped = []
    this.controlNotice = ''
    this.blockedNoticeSticky = ''
    this.blockedControls = {}
    this.cachedVehicle = false
    this.lockUnlocked = false
    this.switchStateCheck = true
    this.controlDirectionsSupported = false
    this.controlDirections = {}
    this.tapActions = []
    this.lynkControlLabels = {}
    this.controlStates = {}
    this.loadingSince = {}
    this.dial = null
    this.rowsKey = ''
    this.confirmAction = ''
    this.confirmToken = ''
    this.waitingUnlockToken = ''
    this.waitingUnlockTimer = null
    this.connection = null
    this.linkOpenState = 0
    this.linkGeneration = 0
    this.handshakeComplete = false
    this.timedOutHelloId = ''
    this.phoneApp = ''
    this.protocol = null
    this.features = null
    this.pending = null
    this.pendingCommand = ''
    this.pendingLongPress = false
    this.triggerLoaded = false
    this.holdTimer = null
    this.holdSession = null
    this.homeTouchGesture = null
    this.suppressTileClickUntil = 0
    this.startTimer = null
    this.openTimer = null
    this.requestTimer = null
    this.retryTimer = null
    this.confirmTimer = null
    this.pollTimer = null
    this.reconnectTimer = null
    this.reconnectAttempt = 0
    this.statusOnly = false
    this.receiptShowing = false
    this.interruptedExecution = false
    this.toastTimer = null
    this.focusTimer = null
    this.sequence = 0
    this.ready = false
    this.visible = false
    this.destroyed = false
    this.linked = false
    this.hasReply = false
    this.reportedLinkIssue = false
    this.storedSnapshot = null
    this.parkingCard = null
    this.parkingTimer = null
    this.snapshotChecked = false
    this.events = []
    this.eventStorage = null
    this.loadingEventLog = false
    this.loadedEventLog = false
    this.savingEventLog = false
    this.eventLogDirty = false
    this.hapticsLoaded = false
    this.autoExitLoaded = false
    this.phoneAutoExitSeconds = null
    this.hiddenAt = 0
    this.autoExitTimer = null
    this.rectTwoPageLoaded = false
    this.rectDisplayTimer = null
    this.startupDisplayTimer = null
    this.circleDisplayTimer = null
    this.displayRevision = 0
    this.displayPending = false
    this.deferredDisplay = null
    this.vibrator = undefined
    this.failurePulseTimer = null
    this.carImageHash = ''
    this.carImageUri = ''
    this.carImageFromCache = false
    this.failedCarImageHash = ''
    this.carImageFailureHash = ''
    this.carImageFailureCount = 0
    this.carImageCacheLoading = false
    this.carImageCache = createCarImageCacheState()
    this.cachedCarImage = null
    this.vehicleWaitTimer = null
    this.imageSync = null
    this.controlIconHashes = {}
    this.controlIconUris = {}
    this.controlIconThemeDay = null
    this.requestedIconThemeDay = null
    this.controlIconFiles = {}
    this.controlIconOrder = []
    this.failedControlIconHashes = {}
    this.iconSyncTargets = {}
    this.iconSyncQueue = []
    this.iconSync = null
    this.controlIconsLoading = false
    this.layoutDetected = false
    this.layoutResolved = false
    this.deviceScreenConfirmed = LITE_ROUND_PAGE
    this.shortRect = false
    this.layoutAssetsExpired = false
    this.layoutReadyTimer = setTimeout(() => {
      this.layoutAssetsExpired = true
      if (LITE && !this.layoutResolved) {
        this.layoutResolved = true
        this.applyLayoutProfile(INITIAL_LAYOUT, 'standard')
      }
      this.updateHomeLayoutReady()
      if (this.linked && !this.pending && !this.controlPending && !this.confirmTitle && this.imageSync && !this.imageSync.paused) {
        this.continueAssetSync()
      }
    }, STARTUP_ASSET_WAIT_MS)
    this.localTheme = CLASSIC_THEME
    this.phoneTheme = CLASSIC_THEME
    this.themeSync = null
    this.onlineThemeOffer = null
    this.previousPhoneTheme = null
    this.themeCheckpoint = null
    this.themeCheckpointSaved = false
    this.themeChunksSinceStatus = 0
    this.followPhoneTheme = true
    this.themeTimer = null
    this.failedThemeArt = ''
    this.localThemeSaved = false
    this.localThemeLoaded = LITE
    this.themeFollowToken = ''
    this.deferredTheme = null
    this.downloadedThemes = []
    this.phoneThemeReceived = false
    this.redirectedToRound = false
    this.redirectTimer = null
    this.detectLayout()
    if (this.destroyed || this.redirectedToRound) return
    this.loadTriggerModeSetting()
    this.updateRangeBreakdown()
    this.loadThemes()
    this.loadSnapshot()
    this.loadCarImageCache()
  },

  loadControlIconCache() {
    if (this.controlIconsLoading || this.destroyed) return
    this.controlIconsLoading = true
    readCachedControlIcons(cached => {
      this.controlIconsLoading = false
      if (this.destroyed) return
      const hashes = Object.keys(cached.files)
      for (let i = 0; i < hashes.length; i++) {
        const hash = hashes[i]
        if (!this.failedControlIconHashes[hash] && !this.controlIconFiles[hash]) {
          this.controlIconFiles[hash] = cached.files[hash]
          if (this.controlIconOrder.indexOf(hash) < 0) this.controlIconOrder.push(hash)
        }
      }
      if (cached.brand === this.brand && typeof cached.themeDay === 'boolean'
          && (this.controlIconThemeDay === null || this.controlIconThemeDay === cached.themeDay)) {
        this.controlIconThemeDay = cached.themeDay
        const actions = Object.keys(cached.actions)
        for (let i = 0; i < actions.length; i++) {
          const action = actions[i]
          const hash = cached.actions[action]
          const uri = this.controlIconFiles[hash]
          if (uri && !this.controlIconHashes[action]) {
            this.controlIconHashes[action] = hash
            this.controlIconUris[action] = uri
          }
        }
        this.updateRows()
      }
    }, () => {
      this.controlIconsLoading = false
    })
  },

  onControlIconError(action) {
    if (!action || this.controlIconThemeDay !== this.themeDay) return
    const uri = this.controlIconUris[action]
    const hash = this.controlIconHashes[action]
    if (!uri) return
    if (hash) {
      this.failedControlIconHashes[hash] = true
      delete this.controlIconFiles[hash]
      const idx = this.controlIconOrder.indexOf(hash)
      if (idx >= 0) this.controlIconOrder.splice(idx, 1)
    }
    const keys = Object.keys(this.controlIconHashes)
    for (let i = 0; i < keys.length; i++) {
      const id = keys[i]
      if (this.controlIconHashes[id] === hash || id === action) {
        delete this.controlIconHashes[id]
        delete this.controlIconUris[id]
      }
    }
    this.saveControlIconCache()
    this.updateRows()
  },

  saveControlIconCache() {
    persistControlIconCache(this.brand, this.controlIconHashes, this.controlIconFiles, this.controlIconOrder, this.controlIconThemeDay)
  },

  loadCarImageCache() {
    if (this.carImageChecked || this.carImageHash || this.carImageCacheLoading || this.destroyed) return
    this.carImageCacheLoading = true
    const finishLoad = () => {
      if (this.destroyed) return
      this.resolveCarImageCache()
      this.updateHomeLayoutReady()
      if (this.linked && !this.pending && !this.controlPending && !this.confirmTitle) {
        this.continueAssetSync()
      }
    }
    readCachedCarImage(loaded => {
      this.carImageCacheLoading = false
      this.carImageChecked = true
      if (this.destroyed) return
      const brands = Object.keys(loaded.entries || {})
      for (let i = 0; i < brands.length; i++) {
        const brand = brands[i]
        if (!this.carImageCache.entries[brand]) {
          this.carImageCache.entries[brand] = loaded.entries[brand]
          this.carImageCache.order.unshift(brand)
        }
      }
      if (!this.carImageCache.partial && loaded.partial && !this.carImageCache.entries[loaded.partial.brand]) {
        this.carImageCache.partial = loaded.partial
      }
      finishLoad()
    }, () => {
      this.carImageCacheLoading = false
      this.carImageChecked = true
      finishLoad()
    })
  },

  prefersCropCarImage(dialOverride) {
    const d = dialOverride !== undefined ? dialOverride : (this.dialRingCfg || this.dial)
    if (!d || typeof d !== 'object' || this.layoutProfile === 'circle') return false
    const bezel = typeof d.bezel === 'string' ? d.bezel.trim().toLowerCase() : ''
    if (bezel === 'square') return false
    if (bezel === 'capsule' || (!bezel && this.layoutProfile === 'capsule')) {
      const capCar = typeof d.capCar === 'string' ? d.capCar : d.bdCar
      return capCar === 'headlight_crop'
    }
    if (bezel === 'rect' || (!bezel && this.layoutProfile === 'rect' && !this.shortRect)) {
      const rectCar = typeof d.rectCar === 'string' ? d.rectCar : d.bdCar
      return rectCar === 'headlight_crop'
    }
    if (!bezel && this.layoutProfile === 'rect' && this.shortRect) {
      if (typeof d.sqStyle === 'string' && d.sqStyle !== 'none') return false
      const rectCar = typeof d.rectCar === 'string' ? d.rectCar : d.bdCar
      return rectCar === 'headlight_crop'
    }
    return false
  },

  carImageCacheKey() {
    const base = this.vehicleId ? (this.brand + '#' + this.vehicleId) : this.brand
    return this.prefersCropCarImage() ? (base + ':crop') : base
  },

  lookupCarImageEntry() {
    const entries = this.carImageCache && this.carImageCache.entries
    if (!entries) return { key: this.brand, entry: null }
    const key = this.carImageCacheKey()
    if (entries[key]) return { key, entry: entries[key] }
    if (key !== this.brand) {
      const prefix = this.brand + '#'
      const allKeys = Object.keys(entries)
      let hasScopedSibling = false
      for (let i = 0; i < allKeys.length; i++) {
        if (allKeys[i].indexOf(prefix) === 0) {
          hasScopedSibling = true
          break
        }
      }
      if (!hasScopedSibling && entries[this.brand]) {
        return { key: this.brand, entry: entries[this.brand] }
      }
    }
    return { key, entry: null }
  },

  syncActiveCachedCarImage() {
    const found = this.lookupCarImageEntry()
    this.cachedCarImage = found.entry ? { uri: found.entry.uri, hash: found.entry.hash, brand: found.key } : null
  },

  resolveCarImageCache() {
    if (this.destroyed) return
    this.syncActiveCachedCarImage()
    if (this.carImageHash) return
    const found = this.lookupCarImageEntry()
    const cached = found.entry
    const hitKey = found.key
    if (cached && this.failedCarImageHash !== cached.hash) {
      const idx = this.carImageCache.order.indexOf(hitKey)
      if (idx >= 0 && idx !== this.carImageCache.order.length - 1) {
        this.carImageCache.order.splice(idx, 1)
        this.carImageCache.order.push(hitKey)
      }
      this.carImageHash = cached.hash
      this.carImageUri = cached.uri
      this.carImageSrc = cached.uri
      this.carImageFromCache = true
      if (this.imageSync && this.imageSync.hash === cached.hash) {
        this.imageSync = null
        if (this.pending && this.pending.type === 'car_image') {
          this.clearRequest()
        }
      }
      return
    }
    const partial = this.carImageCache.partial
    const cacheKey = this.carImageCacheKey()
    if (this.imageSync && partial && (partial.brand === cacheKey || partial.brand === this.brand)
        && partial.hash === this.imageSync.hash && partial.total === this.imageSync.total
        && this.imageSync.chunks.length === 0) {
      this.imageSync.chunks = partial.chunks.slice()
    }
  },

  onCarImageError() {
    if (!this.carImageSrc) return
    if (this.carImageFromCache) {
      const found = this.lookupCarImageEntry()
      delete this.carImageCache.entries[found.key]
      const idx = this.carImageCache.order.indexOf(found.key)
      if (idx >= 0) this.carImageCache.order.splice(idx, 1)
      persistCarImageCache(this.carImageCache)
      this.cachedCarImage = null
      this.carImageUri = ''
      this.carImageHash = ''
      this.carImageFromCache = false
    } else if (this.carImageHash) this.failedCarImageHash = this.carImageHash
    this.carImageSrc = ''
  },

  detectLayout() {
    if (this.layoutDetected) return
    this.layoutDetected = true
    detectDeviceProfile((profile, watchHomeSize, shortRect, confirmed, screenWidth) => {
      if (this.destroyed) return
      if (confirmed) this.deviceScreenConfirmed = true
      if (typeof screenWidth === 'number' && isFinite(screenWidth) && screenWidth > 0) {
        this.deviceScreenWidth = screenWidth
      }
      if (REDIRECT_TO_ROUND && profile === 'circle') {
        this.redirectedToRound = true
        clearTimeout(this.layoutReadyTimer)
        this.layoutReadyTimer = null
        clearTimeout(this.startupDisplayTimer)
        this.startupDisplayTimer = null
        this.stopSession()
        clearTimeout(this.redirectTimer)
        this.redirectTimer = setTimeout(() => {
          this.redirectTimer = null
          if (this.destroyed) return
          let redirected = false
          try {
            redirected = REDIRECT_TO_ROUND() !== false
          } catch (_) {
            redirected = false
          }
          if (redirected) {
            this.onDestroy()
            return
          }
          this.redirectedToRound = false
          this.layoutResolved = true
          this.applyLayoutProfile(profile, watchHomeSize, shortRect)
          this.updateHomeLayoutReady()
          if (this.ready && this.visible) this.startSession()
        }, 0)
        return
      }
      this.layoutResolved = true
      this.applyLayoutProfile(profile, watchHomeSize, shortRect)
      this.updateHomeLayoutReady()
    })
  },

  applyLayoutProfile(profile, watchHomeSize, shortRect = false) {
    const nextSize = watchHomeSize || 'standard'
    const resolved = profile || INITIAL_LAYOUT
    const next = LITE_ROUND_PAGE
      ? 'circle'
      : LITE
        ? (resolved === 'capsule' ? 'capsule' : 'rect')
        : resolved
    if (this.watchHomeSize !== nextSize || this.layoutProfile !== next || this.shortRect !== shortRect) {
      this.shortRect = shortRect
      this.watchHomeSize = nextSize
      this.watchHomeUi = watchHomeClasses(nextSize, next, shortRect)
      this.watchControlsUi = watchControlsClasses(next, shortRect)
    }
    if (this.layoutProfile === next) {
      this.ui = layoutClasses(next)
      this.refreshWatchHomeUi()
      if (this.isCircularProfile() && !this.circleTwoPageLoaded) this.loadCircleTwoPageSetting()
      else if (this.canSyncBandDisplay() && !this.rectTwoPageLoaded) this.loadRectTwoPageSetting()
      if (LITE) this.updateRows()
      return
    }
    this.layoutProfile = next
    this.ui = layoutClasses(next)
    this.updateRows()
    this.refreshTheme()
    this.refreshWatchHomeUi()
    if (this.isCircularProfile()) this.loadCircleTwoPageSetting()
    else if (this.canSyncBandDisplay()) this.loadRectTwoPageSetting()
    if (this.isTwoPageShell()) this.focusWatchSwiper()
    else this.scheduleFocusActive()
  },

  refreshWatchHomeUi() {
    const base = watchHomeClasses(this.watchHomeSize || 'standard', this.layoutProfile, this.shortRect)
    if (this.layoutProfile !== 'circle') {
      const spec = this.squareBandDial
      if (spec && spec.watchMileageClass) base.mileagePage += spec.watchMileageClass
      if (spec && spec.watchCarClass) base.car += spec.watchCarClass
    }
    this.watchHomeUi = base
  },

  isCircularProfile() {
    return this.layoutProfile === 'circle' || this.layoutProfile === 'square'
  },

  canSyncBandDisplay() {
    return this.layoutProfile === 'rect' || this.layoutProfile === 'capsule' || (!LITE && this.isCircularProfile())
  },

  updateHomeLayoutReady() {
    if (!this.layoutResolved || (!(this.snapshotChecked && this.carImageChecked) && !this.layoutAssetsExpired)) return
    if (!this.isCircularProfile() && this.canSyncBandDisplay() && !this.rectTwoPageLoaded) return
    if (!LITE && this.isCircularProfile() && !this.circleTwoPageLoaded) return
    clearTimeout(this.layoutReadyTimer)
    this.homeLayoutReady = true
    this.scheduleFocusActive()
  },

  isTwoPageShell() {
    if (this.isCircularProfile()) return this.circleTwoPage
    return (LITE || this.canSyncBandDisplay()) && this.rectTwoPage
  },

  focusElement(id) {
    try {
      const target = this.$element && this.$element(id)
      if (target && typeof target.focus === 'function') {
        target.focus({ focus: true })
        return true
      }
    } catch (_) {
      // Focus routing is optional across Vela hosts.
    }
    return false
  },

  scheduleFocusActive() {
    if (!this.visible || this.destroyed) return
    const targetId = (this.confirmTitle || this.setupGuideOpen) ? ''
      : LITE ? ''
        : this.settingsOpen ? (this.themeEditorOpen ? 'themeEditorScroll' : 'settingsScroll')
          : this.homePhase !== 'ready' ? 'startupScreen'
            : this.showRoundSingle ? 'circleSingleShell'
              : this.isTwoPageShell() ? 'watchSwiper'
                : this.showFlatSingle ? 'flatSingleShell' : 'homeScroll'
    clearTimeout(this.focusTimer)
    this.focusTimer = null
    if (!targetId) return
    this.focusElement(targetId)
    this.focusTimer = setTimeout(() => {
      this.focusTimer = null
      if (this.visible && !this.destroyed) this.focusElement(targetId)
    }, 60)
  },

  focusWatchSwiper() {
    if (!this.isTwoPageShell() || this.confirmTitle || this.settingsOpen || !this.homeLayoutReady) return
    this.scheduleFocusActive()
  },

  onReady() {
    if (this.destroyed || this.redirectedToRound) return
    this.ready = true
    this.startSession()
  },

  onShow() {
    if (this.destroyed || this.redirectedToRound) return
    if (this.shouldAutoExitOnShow()) {
      this.exitToWatchface()
      return
    }
    this.clearAutoExit()
    this.visible = true
    this.updateParkingClock()
    if (LITE) {
      this.startupBandDisplayReady = false
      clearTimeout(this.startupDisplayTimer)
      this.startupDisplayTimer = setTimeout(() => {
        if (this.linkOpenState === 1 && this.pending) {
          this.startupDisplayTimer = setTimeout(() => this.finishStartupDisplay(), STATUS_WAIT_MS - STARTUP_DISPLAY_WAIT_MS)
        } else {
          this.finishStartupDisplay()
        }
      }, STARTUP_DISPLAY_WAIT_MS)
    }
    if (!this.compatibilityNotice && (!this.vehicleReady || this.homePhase === 'loading')) {
      this.vehicleReceived = false
      this.waitForVehicle()
    }
    this.refreshTheme()
    this.reportedLinkIssue = false
    this.reconnectAttempt = 0
    this.statusOnly = this.hasReply || this.interruptedExecution
    if (this.interruptedExecution) {
      this.interruptedExecution = false
      this.showExecutionReceipt('unknown')
    }
    this.startSession()
    this.scheduleFocusActive()
  },

  startSession() {
    if (!this.ready || !this.visible || this.startTimer !== null
        || this.pollTimer !== null || this.pending) return
    // Let the first frame render before initializing optional native services.
    this.startTimer = setTimeout(() => {
      this.startTimer = null
      if (!this.visible) return
      if (!this.hasReply && this.storedSnapshot === null && !this.snapshotChecked) this.loadSnapshot()
      if (!this.carImageHash && !this.carImageSrc) this.loadCarImageCache()
      if (!Object.keys(this.controlIconUris).length) this.loadControlIconCache()
      if (!LITE) this.loadEventLog()
      this.loadHapticsSetting()
      this.loadTriggerModeSetting()
      this.loadAutoExitSetting()
      this.syncStatus()
    }, 100)
  },

  scheduleStatus() {
    clearTimeout(this.pollTimer)
    this.pollTimer = null
    if (!this.visible || this.pending || this.confirmTitle || this.openTimer !== null || this.reconnectTimer !== null
        || this.compatibilityNotice) return
    const functionPending = this.mapped.some(action => this.controlStates[action] === 'loading')
    this.pollTimer = setTimeout(() => {
      this.pollTimer = null
      this.syncStatus()
    }, !this.handshakeComplete ? CONNECT_WAIT_INTERVAL_MS
      : this.phoneConfirmation ? PHONE_CONFIRM_INTERVAL_MS
      : (this.controlPending || functionPending) ? CONTROL_STATUS_INTERVAL_MS : STATUS_INTERVAL_MS)
  },

  cancelReconnect() {
    clearTimeout(this.reconnectTimer)
    this.reconnectTimer = null
  },

  scheduleReconnect() {
    clearTimeout(this.pollTimer)
    this.pollTimer = null
    if (!this.visible || this.reconnectTimer !== null) return
    const attempt = this.reconnectAttempt
    this.reconnectAttempt = Math.min(5, attempt + 1)
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null
      this.syncStatus()
    }, attempt === 0 ? 0 : 1000 * Math.pow(2, attempt - 1))
  },

  displayParking(vehicle, owner) {
    this.parkingCard = parkingFor(vehicle, owner)
    this.parkingSpot = this.parkingCard ? this.parkingCard.spot : ''
    this.updateParkingClock()
  },

  // Only the phone delivers reminders. This local timer never opens a link or polls status.
  updateParkingClock() {
    clearTimeout(this.parkingTimer)
    this.parkingTimer = null
    const card = this.parkingCard
    const left = card && card.remindAt ? card.remindAt - Date.now() : 0
    this.parkingMinutes = left > 0 ? Math.ceil(left / 60000) : 0
    const countdown = this.parkingMinutes ? '距提醒 ' + this.parkingMinutes + ' 分钟 · ' : ''
    this.parkingDetail = card ? countdown + card.time + (card.note ? ' · ' + card.note : '') : ''
    if (left > 0 && this.visible && !this.destroyed) {
      this.parkingTimer = setTimeout(() => this.updateParkingClock(), (left - 1) % 60000 + 1)
    }
  },

  acceptHelloVehicle(id) {
    if (this.vehicleId && id !== this.vehicleId) {
      this.displayParking(null, '')
      this.storedSnapshot = ''
      writeSnapshot('', () => {})
      this.cachedOuterRing = null
      this.cachedSquareBand = null
    }
    this.vehicleId = id
  },

  loadSnapshot() {
    readSnapshot((snapshot, value) => {
      if (this.destroyed || this.hasReply || this.compatibilityNotice) return
      if (this.vehicleId && snapshot.vehicleId && snapshot.vehicleId !== this.vehicleId) return
      const brand = this.normalizeBrand(snapshot.brand)
      if (typeof snapshot.vehicleId === 'string' && snapshot.vehicleId.trim()) {
        this.vehicleId = snapshot.vehicleId.trim()
      }
      this.vehicleType = snapshot.vehicleType === 'two_wheel' ? 'two_wheel' : 'car'
      this.externalBrandName = this.displayBrandName(snapshot.brandName)
      if (this.brand !== brand) {
        this.brand = brand
        this.carImageHash = ''
        this.carImageUri = ''
        this.carImageFromCache = false
        this.failedCarImageHash = ''
        this.carImageSrc = ''
      }
      if (snapshot.dial && typeof snapshot.dial === 'object') {
        this.dial = snapshot.dial
        this.dialRingCfg = snapshot.dial
        this.dialScale = snapshot.dial.scale === 'S' || snapshot.dial.scale === 'L' ? snapshot.dial.scale : 'M'
        this.showSettings = snapshot.dial.settings !== false
      }
      if (this.dial && this.dial.title === false) {
        this.vehicleName = ''
      } else if (typeof snapshot.vehicleName === 'string' && snapshot.vehicleName.trim()) {
        this.vehicleName = normalizeVehicleName(snapshot.vehicleName)
      }
      this.lockUnlocked = isVehicleUnlocked(snapshot.lockState, snapshot.motion)
      this.displayParking(snapshot, snapshot.vehicleId)
      this.showVehicle(snapshot)
      this.syncOuterRingCache()
      this.storedSnapshot = value
      this.modeLabel = '离线缓存'
      this.mapped = knownActions(snapshot.mapped).slice(0, homeActions(this.brand, this.dial))
      if (this.brand === 'LYNKCO' && snapshot.controlStates) {
        this.controlStates = readControlStates(snapshot.controlStates, this.mapped)
      }
      this.lynkControlLabels = readLynkControlLabels(this.brand, snapshot.controlLabels, this.mapped, this.controlStates)
      this.updateRows()
      this.snapshotChecked = true
      if (!this.dialRingCfg && this.dial) this.dialRingCfg = this.dial
      this.syncSquareBandDialState()
      this.resolveCarImageCache()
      this.updateHomeLayoutReady()
    }, () => {
      this.snapshotChecked = true
      this.resolveCarImageCache()
      this.updateHomeLayoutReady()
    })
  },

  loadEventLog() {
    if (LITE || this.loadedEventLog || this.loadingEventLog) return
    this.loadingEventLog = true
    const loaded = value => {
      let history
      try {
        history = JSON.parse(value)
      } catch (_) {
        history = []
      }
      if (Array.isArray(history)) {
        const entries = history.filter(entry => entry && typeof entry.ts === 'number'
          && typeof entry.event === 'string')
        this.events = entries.concat(this.events).slice(-EVENT_LOG_LIMIT)
      }
      this.loadingEventLog = false
      this.loadedEventLog = true
      if (this.settingsOpen) this.updateDiagnosticLines()
      this.saveEventLog()
    }
    try {
      this.eventStorage = require('@system.storage')
      this.eventStorage.get({ key: EVENT_LOG_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
  },

  recordEvent(event, request, detail = '') {
    if (LITE) return
    this.events.push({
      ts: Date.now(), event, id: request ? request.id : '', type: request ? request.type : '',
      action: request && request.action ? request.action : '', detail
    })
    if (this.events.length > EVENT_LOG_LIMIT) this.events.shift()
    this.eventLogDirty = true
    if (this.settingsOpen) this.updateDiagnosticLines()
    this.saveEventLog()
  },

  saveEventLog() {
    if (!this.eventStorage || !this.loadedEventLog || this.savingEventLog || !this.eventLogDirty) return
    this.eventLogDirty = false
    this.savingEventLog = true
    const saved = () => {
      this.savingEventLog = false
      this.saveEventLog()
    }
    try {
      this.eventStorage.set({ key: EVENT_LOG_KEY, value: JSON.stringify(this.events), complete: saved })
    } catch (_) {
      saved()
    }
  },

  updateDiagnosticLines() {
    this.diagnosticLines = this.events.slice(-3).reverse().map(entry => {
      const time = new Date(entry.ts).toTimeString().slice(0, 8)
      const summary = [time, entry.event, entry.type, entry.detail].filter(Boolean).join(' ')
      return entry.id ? summary + '\n' + entry.id : summary
    })
  },

  onConnectionMetaClick() {
    if (this.showSettings) this.openSettings()
    else this.refresh()
  },

  requestOpenPhone() {
    if (this.busy || this.confirmTitle || this.compatibilityNotice) return
    this.setupGuideOpen = false
    if (!this.linked || !this.handshakeComplete) {
      this.openSetupGuide()
      return
    }
    if (!this.supportsRequest('open_phone')) {
      this.showToast('请在手机打开「口袋车控」添加' + this.brandName() + '组件')
      this.refresh()
      return
    }
    this.vibrateShort()
    this.request('open_phone')
  },

  onEmptyControlsClick() {
    if (this.compatibilityNotice || this.isReadOnlyNotice) {
      this.refresh()
      return
    }
    if (this.canOpenPhoneSetup) {
      this.requestOpenPhone()
      return
    }
    if (this.linked) {
      this.refresh()
      return
    }
    this.openSetupGuide()
  },

  onSetupPrimaryClick() {
    if (this.canOpenPhoneSetup) {
      this.requestOpenPhone()
      return
    }
    if (this.homePhase === 'unavailable') {
      this.retryVehicle()
      return
    }
    this.refresh()
  },

  onSetupSecondaryClick() {
    if (this.linked) {
      this.refresh()
      return
    }
    this.openSetupGuide()
  },

  openSetupGuide() {
    if (this.confirmTitle) return
    this.setupGuideOpen = true
    this.scheduleFocusActive()
  },

  closeSetupGuide() {
    if (!this.setupGuideOpen) return
    this.setupGuideOpen = false
    this.scheduleFocusActive()
  },

  retryFromSetupGuide() {
    this.setupGuideOpen = false
    if (this.homePhase === 'unavailable') this.retryVehicle()
    else this.refresh()
  },

  openSettings() {
    if (LITE || this.confirmTitle || (this.busy && !this.refreshing && (!this.pending || this.pending.type !== 'hello'))) return
    this.cancelHold()
    this.clearControlsPull()
    this.settingsOpen = true
    this.updateDiagnosticLines()
    this.scheduleFocusActive()
  },

  closeSettings() {
    this.settingsOpen = false
    this.gestureSettingsOverride = false
    this.scheduleFocusActive()
  },

  loadThemes() {
    if (LITE) {
      this.localThemeLoaded = true
      return
    }
    const loadLocal = value => {
      if (this.destroyed || this.localThemeLoaded) return
      this.localThemeLoaded = true
      const saved = parseThemeStorage(value)
      this.themeFollowToken = saved && typeof saved.followToken === 'string' ? saved.followToken : ''
      const theme = saved && readTheme(saved.theme)
      if (theme && !this.localThemeSaved) {
        this.followPhoneTheme = saved.followPhone !== false
        this.localTheme = theme
        this.refreshTheme()
      }
      if (!this.deferredTheme) return
      const deferred = this.deferredTheme
      this.deferredTheme = null
      this.receiveTheme(deferred)
      if (this.linked && !this.pending && !this.controlPending && !this.confirmTitle) this.continueAssetSync()
    }
    try {
      this.themeStorage = require('@system.storage')
      if (!LITE) {
        this.themeStorage.get({ key: THEME_CHECKPOINT_KEY, success: value => {
          if (!this.destroyed && !this.themeCheckpointSaved) {
            this.themeCheckpoint = readOnlineTheme(parseThemeStorage(value))
          }
        } })
        this.themeStorage.get({ key: THEME_LOCAL_KEY, success: loadLocal, fail: () => loadLocal('') })
        this.themeStorage.get({ key: THEME_LIBRARY_KEY, success: value => {
          if (this.destroyed) return
          const cached = parseThemeStorage(value)
          if (Array.isArray(cached)) for (const item of cached) this.rememberDownloadedTheme(readOnlineTheme(item))
        } })
      }
      this.themeStorage.get({ key: THEME_PHONE_KEY, success: value => {
        if (this.destroyed || this.phoneThemeReceived) return
        const saved = readTheme(parseThemeStorage(value))
        if (!saved) return
        this.phoneTheme = saved
        if (!LITE) this.rememberDownloadedTheme(saved.online)
        this.refreshTheme()
      } })
    } catch (_) {
      // Older hosts can still use the in-memory settings.
      loadLocal('')
    }
  },

  storeTheme(key, value) {
    try {
      const storage = this.themeStorage || this.eventStorage || require('@system.storage')
      this.themeStorage = storage
      storage.set({ key, value: JSON.stringify(value) })
    } catch (_) {
      // Keep the theme active for the current session.
    }
  },

  receiveTheme(value) {
    if (LITE) return
    const next = readTheme(value)
    if (!next) return
    const token = validThemeToken(value.syncToken) ? value.syncToken : value.followToken || ''
    const needsImages = !LITE && next.online && !sameOnlineTheme(next.online, this.phoneTheme.online)
      && !this.downloadedThemes.some(theme => sameOnlineTheme(theme, next.online))
    if (!LITE && typeof value.followToken === 'string' && value.followToken.length === 36) {
      if (!this.localThemeLoaded) {
        this.deferredTheme = value
        return
      }
      if (value.followToken !== this.themeFollowToken) {
        if (!this.followPhoneTheme && this.canEditTheme && needsImages) this.applyPhoneTheme(this.localTheme)
        this.themeFollowToken = value.followToken
        this.followPhoneTheme = true
        this.saveLocalTheme()
        this.refreshTheme()
      }
    }
    this.onlineThemeOffer = next.online ? { config: next, token } : null
    if (needsImages) {
      if (!this.followPhoneTheme && this.canEditTheme) return
      const current = this.themeSync
      if (!current || !sameOnlineTheme(next.online, current.config.online)) {
        const phase = sameOnlineTheme(next.online, this.themeCheckpoint) ? 'night' : 'day'
        this.themeSync = createThemeTransfer(next, phase, token)
      } else if (current.token !== token && current.failed) {
        this.themeSync = createThemeTransfer(next, current.phase, token)
      } else {
        if (current.token !== token) current.retries = 0
        current.config = next
        current.token = token
      }
      return
    }
    this.themeSync = null
    this.applyPhoneTheme(next)
  },

  applyPhoneTheme(next) {
    const changed = !this.phoneThemeReceived || JSON.stringify(next) !== JSON.stringify(this.phoneTheme)
    this.phoneThemeReceived = true
    if (!changed) return
    if (next.online && !sameOnlineTheme(next.online, this.phoneTheme.online)) this.previousPhoneTheme = this.phoneTheme
    this.phoneTheme = next
    this.storeTheme(THEME_PHONE_KEY, next)
    this.refreshTheme()
  },

  saveThemeCheckpoint(theme) {
    this.themeCheckpoint = theme
    this.themeCheckpointSaved = true
    this.storeTheme(THEME_CHECKPOINT_KEY, theme)
  },

  rememberDownloadedTheme(theme) {
    if (!theme) return
    const existing = this.downloadedThemes.findIndex(item => item.id === theme.id)
    if (existing < 0) this.downloadedThemes.push(theme)
    else if (this.downloadedThemes[existing].version < theme.version) this.downloadedThemes[existing] = theme
  },

  saveLocalTheme() {
    this.localThemeSaved = true
    this.storeTheme(THEME_LOCAL_KEY, { followPhone: this.followPhoneTheme, followToken: this.themeFollowToken, theme: this.localTheme })
  },

  refreshTheme(now = new Date()) {
    clearTimeout(this.themeTimer)
    this.themeTimer = null
    if (LITE) {
      this.themeArt = ''
      this.solidTheme = false
      this.onlineThemeVisible = false
      this.themeNight = false
      this.updateRows()
      return
    }
    const followsPhone = LITE || !this.canEditTheme || this.followPhoneTheme
    const config = followsPhone ? this.phoneTheme : this.localTheme
    const variant = themeVariant(config, now)
    if (LITE) {
      this.themeArt = ''
      this.solidTheme = !!config.online || config.themeId !== 'classic'
    } else {
      const asset = themeImage(config, variant, this.layoutProfile)
      this.themeArt = asset === this.failedThemeArt ? '' : asset
    }
    this.onlineThemeVisible = !!config.online && !!this.themeArt
    this.themeNight = variant === 'night'
    this.updateRows()
    const name = config.online ? config.online.title : THEME_NAMES[THEME_IDS.indexOf(config.themeId)]
    const detail = config.themeId === 'classic' && !config.online ? name : name + ' · ' + (this.themeNight ? '夜景' : '日景')
    this.themeSummary = (followsPhone ? '跟随手机 · ' : '') + detail
    const phoneName = this.phoneTheme.online ? this.phoneTheme.online.title : THEME_NAMES[THEME_IDS.indexOf(this.phoneTheme.themeId)]
    this.themePhoneSummary = '手机的穿戴主题 · ' + phoneName
    const wait = themeDelay(config, now, variant)
    if (this.visible && wait > 0) this.themeTimer = setTimeout(() => this.refreshTheme(), wait)
  },

  onThemeImageError() {
    const offer = this.onlineThemeOffer
    if (this.themeArt && (this.followPhoneTheme || !this.canEditTheme) && offer
        && sameOnlineTheme(offer.config.online, this.phoneTheme.online)) {
      this.downloadedThemes = this.downloadedThemes.filter(theme => !sameOnlineTheme(theme, offer.config.online))
      this.storeTheme(THEME_LIBRARY_KEY, this.downloadedThemes)
      this.saveThemeCheckpoint(null)
      this.themeSync = createThemeTransfer(offer.config, 'day', offer.token)
      this.themeSync.failed = true
      this.phoneTheme = this.previousPhoneTheme || CLASSIC_THEME
      this.previousPhoneTheme = null
      this.storeTheme(THEME_PHONE_KEY, this.phoneTheme)
      this.refreshTheme()
      if (this.linked && !this.pending) this.reportThemeSoon()
      return
    }
    this.failedThemeArt = this.themeArt
    this.themeArt = ''
    this.onlineThemeVisible = false
    this.updateRows()
  },

  openThemeEditor() {
    if (!this.canEditTheme) return
    const localOnline = this.localTheme.online
    this.themeDraftOnline = this.downloadedThemes.map(theme => localOnline && localOnline.id === theme.id ? localOnline : theme)
    if (localOnline && !this.themeDraftOnline.includes(localOnline)) this.themeDraftOnline.push(localOnline)
    this.themeNames = ['跟随手机'].concat(THEME_NAMES, this.themeDraftOnline.map(theme => theme.title))
    this.themeDraftChoice = this.followPhoneTheme ? 0 : localOnline
      ? THEME_IDS.length + 1 + this.themeDraftOnline.indexOf(localOnline) : THEME_IDS.indexOf(this.localTheme.themeId) + 1
    this.themeDraftMode = this.localTheme.mode === 'fixed' ? (this.localTheme.variant === 'night' ? 2 : 1) : 0
    this.themeTimesExpanded = false
    this.themeDraftDay = themeTimeLabel(this.localTheme.dayStartMinute)
    this.themeDraftNight = themeTimeLabel(this.localTheme.nightStartMinute)
    this.themeEditorError = ''
    this.themeEditorOpen = true
    this.scheduleFocusActive()
  },

  closeThemeEditor() {
    this.themeEditorOpen = false
    this.scheduleFocusActive()
  },

  changeThemeChoice(event) {
    const index = Number(event.newSelected)
    if (isInt(index) && index >= 0 && index < this.themeNames.length) this.themeDraftChoice = index
    this.themeTimesExpanded = false
    this.themeEditorError = ''
  },

  changeThemeMode(event) {
    const index = Number(event.newSelected)
    if (isInt(index) && index >= 0 && index < this.themeModes.length) this.themeDraftMode = index
    this.themeTimesExpanded = false
    this.themeEditorError = ''
  },

  toggleThemeTimes() {
    this.themeTimesExpanded = !this.themeTimesExpanded
  },

  changeThemeDay(event) {
    this.changeThemeTime(event, 'themeDraftDay')
  },

  changeThemeNight(event) {
    this.changeThemeTime(event, 'themeDraftNight')
  },

  changeThemeTime(event, field) {
    const hour = Number(event.hour)
    const minute = Number(event.minute)
    if (isInt(hour) && hour >= 0 && hour < 24 && isInt(minute) && minute >= 0 && minute < 60) {
      this[field] = themeTimeLabel(hour * 60 + minute)
      this.themeEditorError = ''
    }
  },

  saveThemeEditor() {
    const follow = this.themeDraftChoice === 0
    if (!follow) {
      const toMinute = value => Number(value.slice(0, 2)) * 60 + Number(value.slice(3))
      const online = this.themeDraftOnline[this.themeDraftChoice - THEME_IDS.length - 1]
      const next = this.themeDraftChoice === 1 ? CLASSIC_THEME : readTheme({
        themeId: online ? 'classic' : THEME_IDS[this.themeDraftChoice - 1], online, mode: this.themeDraftMode === 0 ? 'schedule' : 'fixed',
        variant: this.themeDraftMode === 2 ? 'night' : 'day', dayStartMinute: toMinute(this.themeDraftDay),
        nightStartMinute: toMinute(this.themeDraftNight)
      })
      if (!next) {
        this.themeEditorError = '日景和夜景开始时间需不同'
        return
      }
      this.localTheme = next
    }
    this.followPhoneTheme = follow
    this.saveLocalTheme()
    this.refreshTheme()
    this.closeThemeEditor()
    if (this.linked && !this.pending && !this.controlPending && !this.confirmTitle) this.syncStatus()
  },

  loadHapticsSetting() {
    if (this.hapticsLoaded) return
    const loaded = value => {
      if (this.hapticsLoaded) return
      this.hapticsEnabled = value !== 'off'
      this.hapticsLoaded = true
    }
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.get({ key: HAPTICS_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
  },

  receiveHaptics(enabled) {
    if (!LITE || typeof enabled !== 'boolean') return
    const changed = !this.hapticsLoaded || this.hapticsEnabled !== enabled
    this.hapticsLoaded = true
    this.hapticsEnabled = enabled
    if (!enabled) this.clearFailurePulse()
    if (!changed) return
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.set({ key: HAPTICS_KEY, value: enabled ? 'on' : 'off' })
    } catch (_) {
      // Keep the synced haptics setting active for this session.
    }
  },

  loadTriggerModeSetting() {
    if (this.triggerLoaded) return
    const loaded = value => {
      if (this.triggerLoaded) return
      if (value === TRIGGER_LONG_PRESS || value === TRIGGER_DIALOG) {
        this.triggerMode = value
      }
      this.triggerLoaded = true
    }
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.get({ key: TRIGGER_MODE_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
  },

  receiveTriggerMode(mode) {
    if (mode !== TRIGGER_DIALOG && mode !== TRIGGER_LONG_PRESS) return
    const changed = !this.triggerLoaded || this.triggerMode !== mode
    this.triggerLoaded = true
    if (this.triggerMode !== mode) {
      this.cancelHold()
      this.triggerMode = mode
    }
    if (!changed) return
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.set({ key: TRIGGER_MODE_KEY, value: mode })
    } catch (_) {
      // Keep the synced trigger mode active for this session.
    }
  },

  changeHaptics(event) {
    if (LITE) return
    const enabled = event.checked === true
    if (this.hapticsLoaded && this.hapticsEnabled === enabled) return
    this.hapticsLoaded = true
    this.hapticsEnabled = enabled
    if (!enabled) this.clearFailurePulse()
    try {
      this.eventStorage.set({ key: HAPTICS_KEY, value: enabled ? 'on' : 'off' })
    } catch (_) {
      // The setting still applies while this page is open.
    }
  },

  loadAutoExitSetting() {
    if (this.autoExitLoaded) return
    const loaded = value => {
      if (this.autoExitLoaded) return
      const savedSeconds = /^\d+$/.test(value) ? Number(value) : 0
      this.autoExitEnabled = value !== 'off'
      if (this.phoneAutoExitSeconds !== null) this.autoExitSeconds = this.phoneAutoExitSeconds
      else if (savedSeconds >= AUTO_EXIT_MIN_SECONDS && savedSeconds <= AUTO_EXIT_MAX_SECONDS) {
        this.autoExitSeconds = savedSeconds
      }
      this.autoExitLoaded = true
      if (!this.autoExitEnabled) this.clearAutoExit()
      else if (this.phoneAutoExitSeconds !== null && savedSeconds !== this.autoExitSeconds) this.saveAutoExit()
    }
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.get({ key: AUTO_EXIT_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
  },

  receiveAutoExit(seconds) {
    if (!isNonNegativeInt(seconds)) return
    const clamped = seconds === 0 ? 0 : Math.max(AUTO_EXIT_MIN_SECONDS, Math.min(AUTO_EXIT_MAX_SECONDS, seconds))
    if (!LITE) {
      if (clamped === 0) return
      this.phoneAutoExitSeconds = clamped
      if (this.autoExitSeconds === clamped) return
      this.autoExitSeconds = clamped
      if (this.autoExitLoaded && this.autoExitEnabled) this.saveAutoExit()
      return
    }
    const nextEnabled = clamped > 0
    const nextSeconds = nextEnabled ? clamped : this.autoExitSeconds
    const changed = !this.autoExitLoaded || this.autoExitEnabled !== nextEnabled || this.autoExitSeconds !== nextSeconds
    this.autoExitLoaded = true
    this.autoExitEnabled = nextEnabled
    this.autoExitSeconds = nextSeconds
    if (!nextEnabled) this.clearAutoExit()
    if (changed) this.saveAutoExit()
  },

  changeAutoExit(event) {
    if (LITE) return
    const enabled = event.checked === true
    if (this.autoExitLoaded && this.autoExitEnabled === enabled) return
    this.autoExitLoaded = true
    this.autoExitEnabled = enabled
    if (!enabled) this.clearAutoExit()
    this.saveAutoExit()
  },

  saveAutoExit() {
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.set({ key: AUTO_EXIT_KEY, value: this.autoExitEnabled ? String(this.autoExitSeconds) : 'off' })
    } catch (_) {
      // The setting still applies while this page is open.
    }
  },

  autoExitDelayMs() {
    return this.autoExitSeconds * 1000
  },

  clearAutoExit() {
    clearTimeout(this.autoExitTimer)
    this.autoExitTimer = null
    this.hiddenAt = 0
  },

  shouldAutoExitOnShow() {
    if (!this.autoExitEnabled || !this.hiddenAt) return false
    return Date.now() - this.hiddenAt >= this.autoExitDelayMs()
  },

  scheduleAutoExit() {
    if (!this.autoExitEnabled || this.destroyed) return
    if (!this.hiddenAt) this.hiddenAt = Date.now()
    if (this.autoExitTimer !== null) return
    this.autoExitTimer = setTimeout(() => {
      this.autoExitTimer = null
      if (!this.visible && this.autoExitEnabled && !this.destroyed) {
        this.exitToWatchface()
      }
    }, this.autoExitDelayMs())
  },

  exitToWatchface() {
    this.clearAutoExit()
    if (this.destroyed) return
    if (this.$app && typeof this.$app.exit === 'function') {
      this.$app.exit()
    }
  },

  loadRectTwoPageSetting() {
    if (this.rectTwoPageLoaded || this.rectDisplayTimer !== null) return
    const loaded = value => {
      if (this.rectTwoPageLoaded || this.destroyed) return
      clearTimeout(this.rectDisplayTimer)
      this.rectDisplayTimer = null
      const saved = parseThemeStorage(value)
      if (saved && typeof saved.twoPage === 'boolean' && isNonNegativeInt(saved.revision)) {
        this.displayRevision = saved.revision
        this.displayPending = LITE ? false : saved.pending === true
        this.applyTwoPage(saved.twoPage)
      } else if (value === 'on' || value === 'off') {
        this.displayPending = !LITE
        this.applyTwoPage(value === 'on')
      }
      this.rectTwoPageLoaded = true
      const deferred = this.deferredDisplay
      this.deferredDisplay = null
      if (deferred) this.receiveBandDisplay(deferred)
      this.updateHomeLayoutReady()
    }
    this.rectDisplayTimer = setTimeout(() => loaded(''), STARTUP_DISPLAY_WAIT_MS)
    try {
      const storage = this.eventStorage || require('@system.storage')
      storage.get({ key: RECT_TWO_PAGE_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
  },

  changeRectTwoPage(event) {
    if (!this.canSyncBandDisplay() || LITE) return
    const enabled = event.checked === true
    if (this.rectTwoPageLoaded && this.rectTwoPage === enabled) return
    clearTimeout(this.rectDisplayTimer)
    this.rectDisplayTimer = null
    this.rectTwoPageLoaded = true
    this.displayPending = true
    this.applyTwoPage(enabled)
    this.updateHomeLayoutReady()
    this.saveBandDisplay()
    if (this.linked && !this.pending && this.features && this.features.includes(BAND_DISPLAY_FEATURE)) this.syncStatus()
  },

  loadCircleTwoPageSetting() {
    if (this.circleTwoPageLoaded || this.circleDisplayTimer !== null) {
      if (this.layoutResolved && this.deferredDisplay) {
        const value = this.deferredDisplay
        this.deferredDisplay = null
        this.receiveBandDisplay(value)
      }
      return
    }
    const loaded = value => {
      if (this.circleTwoPageLoaded || this.destroyed) return
      const saved = parseThemeStorage(value)
      if (saved && typeof saved.twoPage === 'boolean' && isNonNegativeInt(saved.revision)) {
        this.displayRevision = saved.revision
        if (!LITE) this.displayPending = saved.pending === true
        this.applyCircleTwoPage(saved.twoPage)
      } else {
        this.applyCircleTwoPage(value !== 'off')
      }
      if (this.deferredDisplay) {
        const deferred = this.deferredDisplay
        this.deferredDisplay = null
        this.receiveBandDisplay(deferred)
      }
    }
    this.circleDisplayTimer = setTimeout(() => loaded(''), STARTUP_DISPLAY_WAIT_MS)
    try {
      const storage = this.eventStorage || require('@system.storage')
      storage.get({ key: CIRCLE_TWO_PAGE_KEY, success: loaded, fail: () => loaded('') })
    } catch (_) {
      loaded('')
    }
    if (!this.circleTwoPageLoaded && this.deferredDisplay) {
      const deferred = this.deferredDisplay
      this.deferredDisplay = null
      this.receiveBandDisplay(deferred)
    }
  },

  applyCircleTwoPage(enabled) {
    clearTimeout(this.circleDisplayTimer)
    this.circleDisplayTimer = null
    this.circleTwoPageLoaded = true
    if (this.circleTwoPage !== enabled) {
      this.circleTwoPage = enabled
      if (!enabled) {
        this.clearControlsPull()
        this.watchPage = 0
      }
      this.updateRows()
      this.syncSquareBandDialState()
    }
    this.updateHomeLayoutReady()
    if (this.isTwoPageShell()) this.focusWatchSwiper()
    else this.scheduleFocusActive()
  },

  changeTwoPage(event) {
    if (!this.canChangeDisplay) return
    if (this.isCircularProfile()) this.changeCircleTwoPage(event.checked === true)
    else this.changeRectTwoPage(event)
  },

  saveCircleDisplay(enabled) {
    if (this.displayRevision > 0 || (!LITE && this.displayPending)) {
      const payload = LITE
        ? { twoPage: enabled, revision: this.displayRevision }
        : { twoPage: enabled, revision: this.displayRevision, pending: this.displayPending }
      this.storeTheme(CIRCLE_TWO_PAGE_KEY, payload)
      return
    }
    try {
      const storage = this.eventStorage || this.themeStorage || require('@system.storage')
      storage.set({ key: CIRCLE_TWO_PAGE_KEY, value: enabled ? 'on' : 'off' })
    } catch (_) {
      // The setting still applies while this page is open.
    }
  },

  changeCircleTwoPage(enabled, fromPhone = false) {
    if (!this.isCircularProfile()) return
    const unchanged = this.circleTwoPageLoaded && this.circleTwoPage === enabled
    if (!unchanged) this.applyCircleTwoPage(enabled)
    else if (!LITE && !fromPhone) return
    if (!LITE && !fromPhone) this.displayPending = true
    this.saveCircleDisplay(enabled)
    if (!LITE && !fromPhone && this.linked && !this.pending && this.features && this.features.includes(BAND_DISPLAY_FEATURE)) {
      this.syncStatus()
    }
  },

  applyTwoPage(enabled) {
    if (this.rectTwoPage === enabled) return
    this.rectTwoPage = enabled
    if (!enabled) {
      this.clearControlsPull()
      this.watchPage = 0
    }
    this.updateRows()
    this.syncSquareBandDialState()
    if (this.isTwoPageShell()) this.focusWatchSwiper()
    else this.scheduleFocusActive()
  },

  saveBandDisplay() {
    this.storeTheme(RECT_TWO_PAGE_KEY, { twoPage: this.rectTwoPage, revision: this.displayRevision, pending: this.displayPending })
  },

  finishStartupDisplay() {
    if (!LITE) return
    clearTimeout(this.startupDisplayTimer)
    this.startupDisplayTimer = null
    if (this.startupBandDisplayReady) return
    const previousHomePhase = this.homePhase
    this.startupBandDisplayReady = true
    if (this.homePhase !== previousHomePhase) this.scheduleFocusActive()
  },

  receiveBandDisplay(value, sent) {
    if (!validBandDisplay(value)) return
    if (this.layoutResolved && this.isCircularProfile() && (LITE || this.canSyncBandDisplay())) {
      if (!this.circleTwoPageLoaded) {
        this.deferredDisplay = value
        return
      }
      if (LITE) {
        if (value.revision === 0) {
          if (this.displayRevision > 0) {
            this.displayRevision = 0
            this.changeCircleTwoPage(true, true)
          }
          return
        }
        if (value.revision < this.displayRevision) return
        if (value.revision === this.displayRevision && value.twoPage === this.circleTwoPage) return
        this.displayRevision = value.revision
        this.changeCircleTwoPage(value.twoPage, true)
        return
      }
      const revision = this.displayRevision
      if (value.revision === 0 && revision > 0) {
        this.displayRevision = 0
        this.displayPending = true
        this.saveCircleDisplay(this.circleTwoPage)
        return
      }
      if (value.revision < revision) return
      if (this.displayPending) {
        if (!sent && value.revision === revision) return
        if (sent && sent.twoPage !== this.circleTwoPage && (value.revision === revision || value.twoPage === sent.twoPage)) {
          this.displayRevision = value.revision
          this.saveCircleDisplay(this.circleTwoPage)
          return
        }
      }
      if (!this.displayPending && value.revision === revision && value.twoPage === this.circleTwoPage) return
      this.displayPending = false
      this.displayRevision = value.revision
      this.changeCircleTwoPage(value.twoPage, true)
      return
    }
    if (this.layoutResolved && !this.canSyncBandDisplay()) return
    if (!this.layoutResolved || !this.rectTwoPageLoaded) {
      this.deferredDisplay = value
      return
    }
    if (LITE) {
      if (value.revision > 0 && value.revision < this.displayRevision) return
      if (value.revision === this.displayRevision && value.twoPage === this.rectTwoPage) return
      this.displayPending = false
      this.displayRevision = value.revision
      this.applyTwoPage(value.twoPage)
      this.saveBandDisplay()
      return
    }
    const revision = this.displayRevision
    if (value.revision === 0 && revision > 0) {
      this.displayRevision = 0
      this.displayPending = true
      this.saveBandDisplay()
      return
    }
    if (value.revision < revision) return
    if (this.displayPending) {
      if (!sent && value.revision === revision) return
      // If the user changes the switch again while its previous value is in flight, keep the newer edit.
      if (sent && sent.twoPage !== this.rectTwoPage && (value.revision === revision || value.twoPage === sent.twoPage)) {
        this.displayRevision = value.revision
        this.saveBandDisplay()
        return
      }
    }
    if (!this.displayPending && value.revision === revision && value.twoPage === this.rectTwoPage) return
    this.displayPending = false
    this.displayRevision = value.revision
    this.applyTwoPage(value.twoPage)
    this.saveBandDisplay()
  },

  vibrateShort() {
    if (!this.visible || !this.hapticsLoaded || !this.hapticsEnabled) return false
    try {
      if (this.vibrator === undefined) {
        const vibrator = require('@system.vibrator')
        this.vibrator = vibrator && typeof vibrator.vibrate === 'function' ? vibrator : null
      }
      if (!this.vibrator) return false
      this.vibrator.vibrate({ mode: 'short' })
      return true
    } catch (_) {
      this.vibrator = null
      return false
    }
  },

  vibrateFailure() {
    if (this.failurePulseTimer !== null || !this.vibrateShort()) return
    this.failurePulseTimer = setTimeout(() => {
      this.failurePulseTimer = null
      this.vibrateShort()
    }, FAILURE_PULSE_GAP_MS)
  },

  clearFailurePulse() {
    clearTimeout(this.failurePulseTimer)
    this.failurePulseTimer = null
  },

  onHide() {
    if (this.imageSync && this.imageSync.chunks.length > 0 && this.imageSync.chunks.length < this.imageSync.total) {
      saveCarImageCheckpoint(this.carImageCache, this.carImageCacheKey(), this.imageSync)
    }
    this.stopSession()
    this.scheduleAutoExit()
  },

  stopSession() {
    clearTimeout(this.parkingTimer)
    this.parkingTimer = null
    this.homeTouchGesture = null
    this.cancelHold()
    this.clearControlsPull()
    this.clearVehicleWait()
    clearTimeout(this.startupDisplayTimer)
    this.startupDisplayTimer = null
    clearTimeout(this.focusTimer)
    this.focusTimer = null
    clearTimeout(this.themeTimer)
    this.themeTimer = null
    if (!this.visible) return
    this.visible = false
    clearTimeout(this.startTimer)
    this.startTimer = null
    clearTimeout(this.pollTimer)
    this.pollTimer = null
    this.clearToast()
    this.clearFailurePulse()
    this.disconnect('', 'hidden')
  },

  onDestroy() {
    this.destroyed = true
    clearTimeout(this.redirectTimer)
    this.redirectTimer = null
    this.clearAutoExit()
    clearTimeout(this.focusTimer)
    this.focusTimer = null
    clearTimeout(this.layoutReadyTimer)
    clearTimeout(this.rectDisplayTimer)
    clearTimeout(this.circleDisplayTimer)
    this.stopSession()
    if (this.connection) {
      this.connection.onopen = null
      this.connection.onclose = null
      this.connection.onerror = null
      this.connection.onmessage = null
    }
  },

  onBackPress() {
    if (this.confirmTitle) {
      this.cancel()
      return true
    }
    if (this.waitingUnlockToken) {
      this.cancelWaitingUnlock()
      return true
    }
    if (this.vehiclePickerOpen) {
      this.closeVehiclePicker()
      return true
    }
    if (this.setupGuideOpen) {
      this.closeSetupGuide()
      return true
    }
    if (this.settingsOpen) {
      if (this.themeEditorOpen) {
        this.closeThemeEditor()
        return true
      }
      this.closeSettings()
      return true
    }
    return false
  },

  onOverlaySwipe(event) {
    if (event && event.direction === 'right') {
      this.onBackPress()
    }
  },

  syncStatus() {
    this.refreshTheme()
    if (this.connect(false)) this.request('status')
    else if (!this.connection) this.scheduleReconnect()
    else this.scheduleStatus()
  },

  clearVehicleWait() {
    clearTimeout(this.vehicleWaitTimer)
    this.vehicleWaitTimer = null
  },

  waitForVehicle(timeout = STATUS_WAIT_MS) {
    this.clearVehicleWait()
    this.vehicleWaitExpired = false
    this.vehicleWaitTimer = setTimeout(() => {
      this.vehicleWaitTimer = null
      this.vehicleWaitExpired = true
      this.scheduleFocusActive()
    }, timeout)
  },

  retryVehicle() {
    if (this.homePhase !== 'unavailable' || this.compatibilityNotice || this.busy || this.confirmTitle) return
    this.vehicleReceived = false
    const canRefresh = this.linked && this.supportsRequest('refresh') && !this.controlPending
    this.waitForVehicle(canRefresh ? REFRESH_WAIT_MS : STATUS_WAIT_MS)
    if (canRefresh) this.refresh()
    else this.syncStatus()
  },

  connect(manual) {
    if (this.compatibilityNotice) {
      if (manual) this.showToast(this.compatibilityNotice)
      return false
    }
    if (!this.connection) {
      try {
        const interconnect = require('@system.interconnect')
        const connection = interconnect.instance()
        this.connection = connection
        connection.onmessage = message => {
          if (message) this.receive(message.data)
        }
        connection.onclose = () => {
          this.linkOpenState = 0
          if (this.visible) this.disconnect('手机连接已断开', 'closed')
        }
        connection.onerror = () => {
          this.linkOpenState = 0
          if (this.visible) this.disconnect('请检查手机上的手环通信服务', 'link_error')
        }
        connection.onopen = () => {
          this.linkOpenState = 1
          if (!this.visible || this.pending || this.confirmTitle) return
          this.cancelReconnect()
          if (this.handshakeComplete) this.syncStatus()
          else this.startHello()
        }
      } catch (error) {
        this.connection = null
        this.linkOpenState = 0
        console.warn('腕上车控通信初始化失败', error && error.message)
        if (manual || !this.reportedLinkIssue) {
          this.reportedLinkIssue = true
          this.recordEvent('disconnect', null, 'init_failed')
          this.showToast('当前固件未能启动手机通信')
        }
        return false
      }
    }
    if (this.handshakeComplete) return true
    if (!this.visible || this.pending || this.openTimer !== null) return false

    // The singleton can already be open when the page registers its callbacks.
    const connection = this.connection
    if (typeof connection.getReadyState === 'function') {
      const timer = setTimeout(() => this.startHello(), 500)
      this.openTimer = timer
      try {
        connection.getReadyState({
          success: state => {
            if (this.openTimer !== timer) return
            const status = state && typeof state.status === 'number' ? state.status : null
            if (status === 1) {
              this.linkOpenState = 1
              this.startHello()
            } else if (status !== null) {
              this.linkOpenState = status
              clearTimeout(this.openTimer)
              this.openTimer = null
              if (manual) this.showToast('请先确认手机已连接手环')
              else this.scheduleStatus()
            }
          },
          fail: () => {
            if (this.openTimer === timer) this.startHello()
          }
        })
      } catch (_) {
        this.startHello()
      }
    } else {
      this.startHello()
    }
    return false
  },

  startHello() {
    clearTimeout(this.openTimer)
    this.openTimer = null
    this.timedOutHelloId = ''
    if (!this.pending && !this.handshakeComplete && !this.compatibilityNotice) this.request('hello')
  },

  applyHelloMetadata(reply) {
    this.phoneApp = reply.phoneApp || ''
    this.protocol = reply.protocol
    this.features = Array.isArray(reply.features) ? reply.features.slice() : []
    this.compatibilityNotice = compatibilityMessage(reply)
    if (this.compatibilityNotice) {
      this.clearRequest()
      this.modeLabel = '版本不符'
      this.showToast(this.compatibilityNotice)
      return false
    }
    this.receiveBandDisplay(reply.bandDisplay)
    if (validBandDisplay(reply.bandDisplay) || !this.features.includes(BAND_DISPLAY_FEATURE)) this.finishStartupDisplay()
    this.receiveTheme(reply.theme)
    this.receiveHaptics(reply.haptics)
    this.receiveTriggerMode(reply.trigger)
    this.receiveAutoExit(reply.autoExitSeconds)
    this.receiveDial(reply.dial)
    return true
  },

  finishHello(reply) {
    this.clearRequest()
    if (reply) {
      this.timedOutHelloId = ''
      if (!this.applyHelloMetadata(reply)) return
    }
    this.handshakeComplete = true
    this.syncStatus()
  },

  supportsRequest(type) {
    if (type === 'status' || type === 'hello') return true
    const feature = REQUEST_FEATURES[type]
    return this.features === null ? typeof feature === 'string' : this.features.indexOf(feature || type) >= 0
  },

  showToast(message, durationMs = TOAST_DURATION_MS) {
    if (!this.visible || !message) return
    this.clearToast()
    this.toastText = message
    const ttl = typeof durationMs === 'number' && durationMs > 0 ? durationMs : TOAST_DURATION_MS
    this.toastTimer = setTimeout(() => this.clearToast(), ttl)
  },

  clearToast() {
    clearTimeout(this.toastTimer)
    this.toastTimer = null
    this.toastText = ''
    this.receiptShowing = false
    this.blockedNoticeSticky = ''
  },

  showExecutionReceipt(status, message, command = '') {
    let text = typeof message === 'string' ? message : ''
    if (status === 'dispatched' && ['', '指令已发送', '已发送命令', '命令已发送'].includes(text)) {
      text = command ? '已发送「' + command + '」' : '指令已发送'
    } else if (status === 'unknown') {
      text = (text ? text + '，' : '') + '结果待核对，请在' + this.brandName() + ' App 查看'
    } else if (status === 'blocked') {
      text = formatBlockedReceiptToast(text)
    }
    if (status === WAITING_UNLOCK_FEATURE && text) {
      text = text + '（右滑/返回可取消）'
    }
    const duration = status === 'blocked' ? BLOCKED_TOAST_DURATION_MS : TOAST_DURATION_MS
    this.showToast(text, duration)
    this.receiptShowing = !!text
    if (status === 'dispatched' || status === WAITING_UNLOCK_FEATURE) this.vibrateShort()
    else this.vibrateFailure()
  },

  normalizeWaitingUnlockMs(rawMs) {
    if (typeof rawMs === 'number' && isFinite(rawMs) && rawMs > 0) {
      return Math.max(1000, Math.min(120000, Math.round(rawMs)))
    }
    return 60000
  },

  clearPendingWaitingCancel() {
    clearTimeout(this.pendingWaitingCancelTimer)
    this.pendingWaitingCancelTimer = null
    this.pendingWaitingCancelId = ''
  },

  armWaitingUnlockCancel(token, remainingMs, queueId) {
    clearTimeout(this.waitingUnlockTimer)
    this.waitingUnlockToken = (typeof token === 'string' && token.length === 36)
      ? token : '00000000-0000-4000-8000-6c6f636b6564'
    this.waitingUnlockQueueId = (typeof queueId === 'number' && isFinite(queueId) && queueId > 0)
      ? Math.round(queueId) : 0
    const ttlMs = this.normalizeWaitingUnlockMs(remainingMs)
    this.waitingUnlockTimer = setTimeout(() => {
      this.waitingUnlockToken = ''
      this.waitingUnlockQueueId = 0
      this.waitingUnlockTimer = null
    }, ttlMs)
  },

  clearWaitingUnlockCancel() {
    clearTimeout(this.waitingUnlockTimer)
    this.waitingUnlockTimer = null
    this.waitingUnlockToken = ''
    this.waitingUnlockQueueId = 0
  },

  cancelWaitingUnlock() {
    if (this.pendingWaitingCancelId) return
    const token = this.waitingUnlockToken
    this.clearWaitingUnlockCancel()
    if (!token) return
    if (!this.linked || !this.connection || !this.supportsRequest('cancel')) {
      this.vibrateFailure()
      this.showToast('取消未送达，请在手机核对')
      this.receiptShowing = true
      return
    }
    if (this.features && this.features.includes(CANCEL_ACK_FEATURE)) {
      const reqId = this.nextId()
      this.pendingWaitingCancelId = reqId
      this.showToast('正在取消…')
      this.receiptShowing = true
      this.pendingWaitingCancelTimer = setTimeout(() => {
        if (this.pendingWaitingCancelId !== reqId) return
        this.clearPendingWaitingCancel()
        this.vibrateFailure()
        this.showToast('取消未送达，请在手机核对')
        this.receiptShowing = true
      }, CANCEL_ACK_TIMEOUT_MS)
      this.sendRequest({ v: PROTOCOL, id: reqId, type: 'cancel', token, ack: true })
      return
    }
    this.sendRequest({ v: PROTOCOL, id: this.nextId(), type: 'cancel', token })
    this.vibrateShort()
    this.showToast('已发送取消请求，请在手机核对')
    this.receiptShowing = true
    this.scheduleStatus()
  },

  onBackdropAbsorb() {},

  toggleRange() {
    if (this.confirmTitle || this.vehiclePickerOpen || !this.rangeBreakdown.length) return
    if (this.suppressRangeToggleUntil && Date.now() < this.suppressRangeToggleUntil) {
      this.suppressRangeToggleUntil = 0
      return
    }
    this.showTotalRange = !this.showTotalRange
  },

  onVehicleTitleClick(event) {
    if (!this.canSwitchVehicles || this.confirmTitle) return
    if (event && typeof event.stopPropagation === 'function') event.stopPropagation()
    this.suppressRangeToggleUntil = Date.now() + 450
    this.openVehiclePicker()
  },

  onVehicleTitleLongPress(event) {
    if (!this.canSwitchVehicles || this.confirmTitle || this.busy || this.switchingVehicleId) return
    if (event && typeof event.stopPropagation === 'function') event.stopPropagation()
    this.suppressRangeToggleUntil = Date.now() + 600
    const list = this.vehicles || []
    if (list.length < 2) return
    let idx = 0
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === this.vehicleId) {
        idx = i
        break
      }
    }
    const next = list[(idx + 1) % list.length]
    if (next) this.requestSwitchVehicle(next.id, next.name)
  },

  resolveRelativeVehicleId(stepOffset = 1) {
    const list = Array.isArray(this.vehicles) ? this.vehicles : []
    if (list.length < 2) return ''
    let currentIdx = -1
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === this.vehicleId) {
        currentIdx = i
        break
      }
    }
    const delta = (typeof stepOffset === 'number' && stepOffset !== 0) ? Math.trunc(stepOffset) : 1
    const baseIdx = currentIdx >= 0 ? currentIdx : 0
    const targetIdx = ((baseIdx + delta) % list.length + list.length) % list.length
    return list[targetIdx] ? list[targetIdx].id : ''
  },

  syncVehiclePickerFocus(focusId) {
    const targetFocus = typeof focusId === 'string' ? focusId : ''
    this.pickerFocusId = targetFocus
    if (!Array.isArray(this.vehicles) || this.vehicles.length < 2) return
    const nextList = []
    for (let i = 0; i < this.vehicles.length; i++) {
      const item = this.vehicles[i]
      const isActive = !!(this.vehicleId && item.id === this.vehicleId)
      const isFocused = !!(targetFocus && item.id === targetFocus && !isActive)
      nextList.push(Object.assign({}, item, {
        active: isActive,
        focused: isFocused,
        badgeText: isActive ? '当前' : (isFocused ? '下一辆' : '切换')
      }))
    }
    this.vehicles = nextList
  },

  openVehiclePicker(focusOffset = 1) {
    if (!this.canSwitchVehicles || this.confirmTitle) return false
    this.cancelHold()
    this.clearControlsPull()
    const offset = typeof focusOffset === 'number' && focusOffset !== 0 ? focusOffset : 1
    this.syncVehiclePickerFocus(this.resolveRelativeVehicleId(offset))
    this.vehiclePickerOpen = true
    return true
  },

  closeVehiclePicker() {
    this.vehiclePickerOpen = false
    this.syncVehiclePickerFocus('')
    this.scheduleFocusActive()
  },

  openSettingsFromPicker() {
    if (LITE || this.confirmTitle) return false
    this.vehiclePickerOpen = false
    this.syncVehiclePickerFocus('')
    this.gestureSettingsOverride = true
    this.vibrateShort()
    this.openSettings()
    if (!this.settingsOpen) this.gestureSettingsOverride = false
    return this.settingsOpen
  },

  isHomeGestureBlocked() {
    if (this.confirmTitle || this.vehiclePickerOpen || this.settingsOpen || this.themeEditorOpen || this.setupGuideOpen) {
      return true
    }
    if (this.busy || this.controlPending || this.switchingVehicleId) return true
    if (this.holdingAction && this.holdProgress >= 35) return true
    return false
  },

  handleHomeLeftSwipe() {
    this.homeTouchGesture = null
    if (this.homePhase !== 'ready' || this.isHomeGestureBlocked()) return false
    this.cancelHold()
    this.clearControlsPull()
    this.suppressTileClickUntil = Date.now() + 500
    this.suppressRangeToggleUntil = Date.now() + 500
    if (this.canSwitchVehicles && this.handshakeComplete) {
      this.vibrateShort()
      return this.openVehiclePicker(1)
    }
    if (!LITE) {
      this.gestureSettingsOverride = true
      this.vibrateShort()
      this.openSettings()
      if (!this.settingsOpen) this.gestureSettingsOverride = false
      return !!this.settingsOpen
    }
    return false
  },

  handleSinglePageVerticalSwipe(direction) {
    this.homeTouchGesture = null
    if (this.homePhase !== 'ready' || this.useTwoPageShell || this.isHomeGestureBlocked()) return false
    if (!this.canSwitchVehicles || !this.handshakeComplete) return false
    this.cancelHold()
    this.clearControlsPull()
    this.suppressTileClickUntil = Date.now() + 500
    this.suppressRangeToggleUntil = Date.now() + 500
    const offset = direction === 'down' ? -1 : 1
    this.vibrateShort()
    return this.openVehiclePicker(offset)
  },

  readTouchCoordinates(touch) {
    if (!touch || typeof touch !== 'object') return null
    const rawX = touch.clientX !== undefined ? touch.clientX : (touch.pageX !== undefined ? touch.pageX : touch.offsetX)
    const rawY = touch.clientY !== undefined ? touch.clientY : (touch.pageY !== undefined ? touch.pageY : touch.offsetY)
    const x = Number(rawX)
    const y = Number(rawY)
    if (!isFinite(x) || !isFinite(y)) return null
    return { x, y }
  },

  extractEndTouchPoint(event, preferredId = null) {
    const list = (event && event.changedTouches && event.changedTouches.length ? event.changedTouches : null)
      || (event && event.touches && event.touches.length ? event.touches : null)
    if (!list) return null
    if (preferredId !== null && preferredId !== undefined) {
      for (let i = 0; i < list.length; i++) {
        if (list[i] && list[i].identifier === preferredId) return list[i]
      }
    }
    return list[0] || null
  },

  startHomeTouchGesture(event, allowVertical) {
    this.homeTouchGesture = null
    if (this.homePhase !== 'ready' || this.isHomeGestureBlocked()) return false
    if (event && event.touches && event.touches.length > 1) return false
    const touch = this.extractTouchPoint(event)
    const pt = this.readTouchCoordinates(touch)
    if (!pt) return false
    if (pt.x >= 0 && pt.x <= HOME_EDGE_BACK_GUARD_PX) return false
    const id = touch && touch.identifier !== undefined ? touch.identifier : 0
    this.homeTouchGesture = { id, startX: pt.x, startY: pt.y, startedAt: Date.now(), allowVertical: !!allowVertical }
    return true
  },

  onHomeScrollTouchStart(event) {
    return this.startHomeTouchGesture(event, false)
  },

  onFixedHomeTouchStart(event) {
    return this.startHomeTouchGesture(event, true)
  },

  onHomeTouchCancel() {
    this.homeTouchGesture = null
  },

  onHomeTouchEnd(event) {
    const gesture = this.homeTouchGesture
    this.homeTouchGesture = null
    if (!gesture || this.homePhase !== 'ready' || this.isHomeGestureBlocked()) return false
    if (Date.now() - gesture.startedAt > HOME_SWIPE_MAX_DURATION_MS) return false
    const touch = this.extractEndTouchPoint(event, gesture.id)
    const pt = this.readTouchCoordinates(touch)
    if (!pt) return false
    const dx = pt.x - gesture.startX
    const dy = pt.y - gesture.startY
    const absDx = Math.abs(dx)
    const absDy = Math.abs(dy)
    if (dx <= -HOME_LEFT_SWIPE_MIN_PX && absDx >= absDy * HOME_SWIPE_AXIS_RATIO) {
      return this.handleHomeLeftSwipe()
    }
    if (gesture.allowVertical && !this.useTwoPageShell && absDy >= HOME_VERTICAL_SWIPE_MIN_PX && absDy >= absDx * HOME_SWIPE_AXIS_RATIO) {
      return this.handleSinglePageVerticalSwipe(dy < 0 ? 'up' : 'down')
    }
    return false
  },

  selectVehicleFromPicker(targetId) {
    if (!targetId) return
    let targetName = ''
    for (let i = 0; i < (this.vehicles || []).length; i++) {
      if (this.vehicles[i].id === targetId) {
        targetName = this.vehicles[i].name
        break
      }
    }
    this.vehiclePickerOpen = false
    this.syncVehiclePickerFocus('')
    if (this.settingsOpen) {
      this.settingsOpen = false
      this.themeEditorOpen = false
    }
    this.requestSwitchVehicle(targetId, targetName)
  },

  requestSwitchVehicle(targetId, targetName) {
    if (!targetId || this.busy || this.confirmTitle) return
    if (!this.linked || !this.handshakeComplete) {
      this.showToast('请先连接手机后切换车辆')
      this.vibrateFailure()
      return
    }
    if (targetId === this.vehicleId) {
      this.showToast('当前已是「' + (targetName || this.vehicleName) + '」')
      return
    }
    this.cancelHold()
    this.switchingVehicleId = targetId
    this.available = []
    this.updateRows()
    this.vibrateShort()
    this.showToast('正在切换至「' + (targetName || '目标车辆') + '」…')
    this.request(SWITCH_VEHICLE_FEATURE, '', targetId)
    if (!this.pending || this.pending.type !== SWITCH_VEHICLE_FEATURE) {
      this.switchingVehicleId = ''
    }
  },

  onWatchPageChange(event) {
    if (event && (event.index === 0 || event.index === 1)) {
      const changed = this.watchPage !== event.index
      this.watchPage = event.index
      if (changed) {
        if (this.holdSession) {
          this.holdSession.moved = true
          this.clearHoldVisual()
        }
        this.clearControlsPull()
        this.vibrateShort()
      }
      this.focusWatchSwiper()
    }
  },

  setWatchPage(index) {
    if (this.confirmTitle) return
    if (index === 0 || index === 1) {
      this.clearControlsPull()
      this.watchPage = index
      try {
        const swiper = this.$element && this.$element('watchSwiper')
        if (swiper && typeof swiper.swipeTo === 'function') swiper.swipeTo({ index })
      } catch (_) {
        // Fallback relies on index binding.
      }
      this.focusWatchSwiper()
    }
  },

  startControlsPull(event) {
    this.clearControlsPull()
    if (this.watchPage !== 1 || this.busy || this.controlPending || this.confirmTitle || !event.touches || event.touches.length !== 1) return
    const touch = event.touches[0]
    this.controlsPullStart = { id: touch.identifier, x: touch.clientX, y: touch.clientY }
  },

  controlsPullDistance(touch) {
    const start = this.controlsPullStart
    if (!start || !touch || touch.identifier !== start.id) return 0
    const distance = start.y - touch.clientY
    return distance > Math.abs(touch.clientX - start.x) ? distance : 0
  },

  moveControlsPull(event) {
    if (!this.controlsPullStart) return
    if (!event.touches || event.touches.length !== 1) {
      this.clearControlsPull()
      return
    }
    const distance = this.controlsPullDistance(event.touches[0])
    const slop = this.layoutProfile === 'capsule' ? CAPSULE_HOLD_SLOP_PX : HOLD_SLOP_PX
    const threshold = this.layoutProfile === 'capsule' ? CAPSULE_CONTROLS_PULL_THRESHOLD : CONTROLS_PULL_THRESHOLD
    if (distance >= slop && this.holdSession) {
      this.holdSession.moved = true
      this.clearHoldVisual()
    }
    this.controlsPullOffset = -Math.min(20, Math.round(distance * 0.25))
    this.controlsPullProgress = Math.min(100, Math.round(distance * 100 / threshold))
    if (distance >= threshold && !this.controlsPullPulsed) {
      this.controlsPullPulsed = true
      this.vibrateShort()
    }
    this.controlsPullText = distance >= threshold ? '松手刷新' : distance >= 12 ? '上拉刷新' : ''
  },

  endControlsPull(event) {
    const distance = this.controlsPullDistance(event.changedTouches && event.changedTouches[0])
    const threshold = this.layoutProfile === 'capsule' ? CAPSULE_CONTROLS_PULL_THRESHOLD : CONTROLS_PULL_THRESHOLD
    this.clearControlsPull()
    if (this.watchPage === 1 && !this.settingsOpen && distance >= threshold) this.refresh()
  },

  clearControlsPull() {
    this.controlsPullStart = null
    this.controlsPullText = ''
    this.controlsPullOffset = 0
    this.controlsPullProgress = 0
    this.controlsPullPulsed = false
  },

  refresh() {
    if (this.busy || this.confirmTitle) return
    if (this.controlPending) {
      this.showToast(this.controlNotice || '正在同步车况')
      this.syncStatus()
      return
    }
    if (!this.connect(true)) return
    this.failedCarImageHash = ''
    this.carImageFailureHash = ''
    this.carImageFailureCount = 0
    if (this.supportsRequest('refresh')) this.showToast('正在刷新车况…')
    this.request('refresh')
  },

  canChargeAction(action) {
    if (!action || this.busy || this.switchingVehicleId || this.vehicleGuard === 'tier3_confirm' || this.confirmTitle) return false
    if (!this.linked || this.controlPending || this.mapped.indexOf(action) < 0) return false
    if (blocksControl(action, this.lynkControlLabels, this.controlStates)) return false
    if (this.mode === 'live' && !this.available.includes(action)) {
      if ((this.blockedControls && typeof this.blockedControls[action] === 'string' && this.blockedControls[action])
          || this.controlNotice) {
        return false
      }
      if (action.indexOf('lynk_') === 0
          || (this.switchStateCheck && (needsDirection(action, this.controlDirectionsSupported, this.tapActions) || action === 'lock' && this.cachedVehicle))) {
        return false
      }
    }
    return true
  },

  extractTouchPoint(event, preferredId = null) {
    const list = (event && event.touches && event.touches.length ? event.touches : null)
      || (event && event.changedTouches && event.changedTouches.length ? event.changedTouches : null)
    if (!list) return null
    if (preferredId !== null && preferredId !== undefined) {
      for (let i = 0; i < list.length; i++) {
        if (list[i] && list[i].identifier === preferredId) return list[i]
      }
    }
    return list[0] || null
  },

  onTileTouchStart(action, event) {
    if (this.triggerMode !== TRIGGER_LONG_PRESS || !action) return
    this.cancelHold()
    if (this.busy || this.confirmTitle) return
    if (event && event.touches && event.touches.length > 1) return
    const touch = this.extractTouchPoint(event)
    const x = touch ? Number(touch.clientX !== undefined ? touch.clientX : touch.pageX || 0) : 0
    const y = touch ? Number(touch.clientY !== undefined ? touch.clientY : touch.pageY || 0) : 0
    const id = touch && touch.identifier !== undefined ? touch.identifier : 0
    if (!this.canChargeAction(action)) {
      this.holdSession = { action, id, startX: x, startY: y, moved: false, completed: false, passthrough: true, step: 0 }
      return
    }
    this.clearToast()
    const session = { action, id, startX: x, startY: y, moved: false, completed: false, passthrough: false, step: 0 }
    this.holdSession = session
    this.holdingAction = action
    this.holdProgress = 16
    this.scheduleHoldStep(session)
  },

  scheduleHoldStep(session) {
    clearTimeout(this.holdTimer)
    this.holdTimer = setTimeout(() => {
      this.holdTimer = null
      if (this.holdSession !== session || session.moved || session.completed || !this.visible || this.destroyed) return
      session.step += 1
      if (session.step < HOLD_STEPS) {
        this.holdProgress = Math.min(96, Math.round(16 + (84 * session.step) / HOLD_STEPS))
        if (this.holdProgress >= 35) {
          this.homeTouchGesture = null
        }
        this.scheduleHoldStep(session)
        return
      }
      this.homeTouchGesture = null
      session.completed = true
      this.holdingAction = ''
      this.holdProgress = 0
      this.suppressTileClickUntil = Date.now() + 800
      this.select(session.action, true)
    }, HOLD_STEP_MS)
  },

  onTileTouchMove(event) {
    const session = this.holdSession
    if (!session || session.completed || session.moved) return
    if (event && event.touches && event.touches.length > 1) {
      session.moved = true
      this.clearHoldVisual()
      return
    }
    const touch = this.extractTouchPoint(event, session.id)
    if (!touch) return
    const x = Number(touch.clientX !== undefined ? touch.clientX : touch.pageX || 0)
    const y = Number(touch.clientY !== undefined ? touch.clientY : touch.pageY || 0)
    const dx = x - session.startX
    const dy = y - session.startY
    const slop = this.layoutProfile === 'capsule' ? CAPSULE_HOLD_SLOP_PX : HOLD_SLOP_PX
    if (Math.abs(dx) > slop || Math.abs(dy) > slop || (dx * dx + dy * dy) > slop * slop) {
      session.moved = true
      this.clearHoldVisual()
    }
  },

  onTileTouchEnd(event) {
    const session = this.holdSession
    if (!session) return
    this.onTileTouchMove(event)
    const wasMoved = session.moved
    const wasCompleted = session.completed
    const wasPassthrough = session.passthrough
    const action = session.action
    this.cancelHold()
    this.suppressTileClickUntil = Date.now() + 800
    if (wasCompleted || wasMoved) return
    if (wasPassthrough) {
      this.select(action, false)
      return
    }
    this.showToast('请长按按钮执行车控')
  },

  onTileTouchCancel() {
    if (!this.holdSession) return
    this.cancelHold()
    this.suppressTileClickUntil = Date.now() + 400
  },

  onTileClick(action) {
    if (this.vehiclePickerOpen || this.settingsOpen) return
    if (Date.now() <= this.suppressTileClickUntil) {
      this.suppressTileClickUntil = 0
      return
    }
    if (this.triggerMode !== TRIGGER_LONG_PRESS) {
      this.select(action, false)
      return
    }
    if (!this.canChargeAction(action)) {
      this.select(action, false)
      return
    }
    this.showToast('请长按按钮执行车控')
  },

  clearHoldVisual() {
    clearTimeout(this.holdTimer)
    this.holdTimer = null
    if (this.holdingAction) this.holdingAction = ''
    if (this.holdProgress) this.holdProgress = 0
  },

  cancelHold() {
    this.clearHoldVisual()
    this.holdSession = null
  },

  select(action, fromLongPress = false) {
    if (this.switchingVehicleId) {
      this.showToast('正在切换车辆，请稍候…')
      return
    }
    if (this.busy || this.confirmTitle) return
    if (!this.linked) {
      this.showToast('请先连接手机')
      this.vibrateFailure()
      return
    }
    if (this.vehicleGuard === 'tier3_confirm' && this.vehicleId) {
      this.clearToast()
      this.confirmAction = action || 'lock'
      this.confirmToken = TIER3_CONFIRM_SENTINEL
      this.confirmIcon = actionIcon('lock', 'unlock', '', false)
      this.confirmHint = ''
      this.confirmTitle = '确认官方App已切至「' + (this.vehicleName || '该车') + '」？'
      return
    }
    if (this.controlPending) {
      this.showToast(this.controlNotice || '正在同步车况')
      this.vibrateFailure()
      this.syncStatus()
      return
    }
    if (this.mapped.indexOf(action) < 0) {
      this.showToast('请在手机核对' + this.brandName() + '小组件配置')
      this.vibrateFailure()
      return
    }
    if (blocksControl(action, this.lynkControlLabels, this.controlStates)) {
      this.showToast(controlHint(action, this.controlStates[action]) || '待验证')
      return
    }
    if (this.mode === 'live' && !this.available.includes(action)) {
      const reason = this.blockedControls && this.blockedControls[action]
      const serverNotice = this.blockedNoticeSticky && this.controlNotice === this.blockedNoticeSticky ? '' : this.controlNotice
      const explicitBlock = (typeof reason === 'string' && reason) || serverNotice || this.controlNotice
      if (explicitBlock) {
        this.showToast(explicitBlock, BLOCKED_TOAST_DURATION_MS)
        this.vibrateFailure()
        return
      }
      if (action.indexOf('lynk_') === 0
          || (this.switchStateCheck && (needsDirection(action, this.controlDirectionsSupported, this.tapActions) || action === 'lock' && this.cachedVehicle))) {
        const notice = this.controlDirectionsSupported || action === 'lock'
          ? '请刷新车况，核对按钮状态'
          : '请更新手机端后使用此项车控'
        this.showToast(notice)
        this.vibrateFailure()
        return
      }
    }
    this.clearToast()
    if (this.supportsRequest('prepare')) this.vibrateShort()
    this.request('prepare', action, undefined, '', fromLongPress)
  },

  execute() {
    this.executeConfirmed(this.confirmTitle, false)
  },

  executeConfirmed(command, skipPulse = false) {
    if (!this.confirmToken) return
    if (this.confirmToken === TIER3_CONFIRM_SENTINEL) {
      const targetVid = this.vehicleId
      this.clearConfirmation()
      if (!skipPulse) this.vibrateShort()
      if (targetVid) {
        this.showToast('正在确认车辆切换…')
        this.request(CONFIRM_VEHICLE_SWITCH_FEATURE, '', targetVid)
      }
      return
    }
    const action = this.confirmAction
    const token = this.confirmToken
    this.loadingSince = {}
    this.clearConfirmation()
    if (!skipPulse) this.vibrateShort()
    this.showToast(this.mode === 'demo' ? '正在执行演示…' : '正在发送「' + command + '」…')
    this.request('execute', action, token, command)
  },

  cancel() {
    const token = this.confirmToken
    this.clearConfirmation()
    if (token === TIER3_CONFIRM_SENTINEL) {
      this.showToast('已取消')
      return
    }
    if (token) this.showToast('已取消操作')
    if (token && this.linked && this.connection && this.supportsRequest('cancel')) {
      this.sendRequest({ v: PROTOCOL, id: this.nextId(), type: 'cancel', token })
    }
    this.scheduleStatus()
  },

  clearConfirmation() {
    clearTimeout(this.confirmTimer)
    this.confirmTimer = null
    this.confirmTitle = ''
    this.confirmHint = ''
    this.confirmIcon = ''
    this.confirmAction = ''
    this.confirmToken = ''
    this.scheduleFocusActive()
  },

  request(type, action, token, command = '', fromLongPress = false) {
    if (!this.connection || !this.visible || this.confirmTitle) return
    if (type !== 'hello' && !this.handshakeComplete) return
    if (!this.supportsRequest(type)) {
      this.showToast('手机端不支持此功能，请更新到配套版本')
      if (type === 'prepare' || type === 'execute') this.vibrateFailure()
      return
    }
    if (this.pending && ((this.pending.type !== 'status' && !assetRequest(this.pending.type))
        || type === 'status' || assetRequest(type))) return
    if (this.pending) {
      if (this.pending.type === 'control_icon') this.iconSync = null
      this.clearRequest()
    }
    clearTimeout(this.pollTimer)
    this.pollTimer = null
    const id = this.nextId()
    const request = { v: PROTOCOL, id, type }
    if (type === 'hello') {
      request.bandApp = manifest.versionName
      request.minPhoneApp = MIN_PHONE_APP
      if (LITE) request.lite = true
      if (this.deviceScreenConfirmed) {
        const screen = wireScreenFormFactor(this.layoutProfile, this.shortRect)
        if (screen) request.screen = screen
      }
    }
    if (type === 'status' && !LITE && this.canSyncBandDisplay() && this.displayPending
        && this.features && this.features.includes(BAND_DISPLAY_FEATURE)) {
      request.bandDisplay = {
        twoPage: this.isCircularProfile() ? this.circleTwoPage : this.rectTwoPage,
        revision: this.displayRevision
      }
    }
    if (type === 'status' && this.supportsRequest('control_icon')) {
      request.themeDay = this.themeDay
      this.requestedIconThemeDay = request.themeDay
    }
    if (!LITE && type === 'status' && this.features && this.features.includes(THEME_SYNC_FEATURE)) {
      request.themeSync = this.themeSyncReport()
    }
    if (type === 'car_image' && this.imageSync) {
      request.hash = this.imageSync.hash
      request.index = this.imageSync.chunks.length
    }
    if (type === 'control_icon' && this.iconSync) {
      request.hash = this.iconSync.hash
      request.index = this.iconSync.chunks.length
    }
    if (type === THEME_ASSET) Object.assign(request, themeRequest(this.themeSync))
    if (action) request.action = action
    if (type === SWITCH_VEHICLE_FEATURE || type === CONFIRM_VEHICLE_SWITCH_FEATURE) {
      request.vehicleId = token
    } else if (token) {
      request.token = token
    }
    if (type === 'execute' && this.features) {
      if (this.features.includes(COMPACT_EXECUTE_ACK)) request.compactAck = true
      if (this.features.includes(WAITING_UNLOCK_FEATURE)) request.supportsWaitingUnlock = true
    }
    if (type === 'prepare') {
      request.brand = this.brand
      if (this.controlDirections[action]) request.controlDirection = this.controlDirections[action]
    }
    if ((type === 'prepare' || type === 'execute') && this.vehicleId) request.vehicleId = this.vehicleId
    this.pending = request
    this.pendingCommand = command
    this.pendingLongPress = type === 'prepare' && fromLongPress === true
    this.busy = type !== 'status' && !assetRequest(type)
    this.refreshing = type === 'refresh'
    const waitsForRefresh = type === 'refresh' || (type === 'prepare' && this.refreshBeforePrepare)
    this.requestTimer = setTimeout(() => {
      if (this.pending !== request) return
      this.recordEvent('timeout', request)
      if (type === 'hello') {
        this.timedOutHelloId = request.id
        this.finishHello()
      }
      else if (type === THEME_ASSET) this.retryThemeChunk()
      else if (assetRequest(type)) this.failAssetSync(type)
      else if (type === SWITCH_VEHICLE_FEATURE || type === CONFIRM_VEHICLE_SWITCH_FEATURE) {
        this.switchingVehicleId = ''
        this.clearRequest()
        this.vibrateFailure()
        this.showToast('连接超时，未切换车辆')
        this.scheduleStatus()
      }
      else this.disconnect('手机回复超时，请检查连接', 'timeout')
    }, type === 'hello' ? HELLO_TIMEOUT_MS : waitsForRefresh ? 13000 : 8000)
    this.sendRequest(request)
  },

  sendRequest(request, retried = false) {
    const generation = this.linkGeneration
    const oneWay = request.type === 'cancel'
    let failed = false
    const fail = () => {
      if (failed || generation !== this.linkGeneration
          || (oneWay ? !this.visible : this.pending !== request)) return
      failed = true
      this.recordEvent('send_failed', request)
      if (request.type === 'hello') {
        if (this.linkOpenState === 1) this.finishHello()
        else this.disconnect('', 'connect_wait', request)
      } else if (request.type === THEME_ASSET) {
        this.retryThemeChunk()
      } else if (assetRequest(request.type)) {
        this.failAssetSync(request.type)
      } else if (!retried && (request.type === 'status' || request.type === 'refresh')) {
        this.retryTimer = setTimeout(() => {
          this.retryTimer = null
          if (this.pending === request) this.sendRequest(request, true)
        }, READ_RETRY_MS)
      } else {
        this.disconnect('发送失败，请检查手机连接', 'send_failed', request)
      }
    }
    try {
      this.recordEvent('send', request, retried ? 'retry' : '')
      this.connection.send({ data: request, fail })
    } catch (_) {
      fail()
    }
  },

  nextId() {
    this.sequence += 1
    return Date.now().toString(36) + '_' + this.sequence.toString(36)
  },

  normalizeBrand(value) {
    return typeof value === 'string' && /^[A-Z][A-Z0-9_]{1,23}$/.test(value) ? value : 'GALAXY'
  },

  brandName() {
    if (this.brand === 'ZEEKR') return '极氪'
    if (this.brand === 'LYNKCO') return '领克'
    if (this.brand === 'GEELY') return '吉利汽车'
    return this.brand === 'GALAXY' ? '银河' : this.externalBrandName || '车辆'
  },

  displayBrandName(name) {
    return typeof name === 'string' && name.length <= 24 && name.trim() ? name.trim() : '车辆'
  },

  applyBrand(value, name, forceVehicleReset = false) {
    const brand = this.normalizeBrand(value)
    this.externalBrandName = this.displayBrandName(name)
    if (!forceVehicleReset && brand === this.brand) {
      if (!this.carImageHash) this.resolveCarImageCache()
      return
    }
    this.brand = brand
    this.clearConfirmation()
    this.carImageUri = ""
    this.carImageFromCache = false
    this.failedCarImageHash = ""
    this.carImageFailureHash = ''
    this.carImageFailureCount = 0
    this.mapped = []
    this.available = []
    this.lockUnlocked = false
    this.switchStateCheck = true
    this.controlDirections = {}
    this.tapActions = []
    this.lynkControlLabels = {}
    this.controlStates = {}
    this.loadingSince = {}
    this.dial = null
    this.dialRingCfg = null
    this.cachedSquareBand = null
    this.dialScale = 'M'
    this.refreshWatchHomeUi()
    this.showSettings = true
    this.imageSync = null
    this.carImageHash = ''
    this.carImageSrc = ''
    this.resolveCarImageCache()
    this.controlIconHashes = {}
    this.controlIconUris = {}
    this.controlIconThemeDay = null
    this.failedControlIconHashes = {}
    this.iconSyncTargets = {}
    this.iconSyncQueue = []
    this.iconSync = null
    this.storedSnapshot = null
    writeSnapshot("", () => {})
    this.displayParking(null, '')
    this.vehicleName = DEFAULT_VEHICLE_NAME
    this.vehicleReceived = false
    this.showVehicle({})
    if (this.visible) this.waitForVehicle()
    this.updateRows()
  },

  receive(raw) {
    if (!this.visible) return
    const request = this.pending
    const command = this.pendingCommand
    const wasLongPress = this.pendingLongPress
    let reply
    try {
      const text = typeof raw === 'string' ? raw : JSON.stringify(raw)
      if (typeof text !== 'string') return
      if (exceedsReplyLimit(text)) {
        this.recordEvent('drop', request, 'too_large')
        return
      }
      reply = typeof raw === 'string' ? JSON.parse(text) : raw
    } catch (_) {
      return
    }
    if (reply && reply.v === PROTOCOL && reply.type === 'config') {
      const hasBrand = typeof reply.brand === 'string' && reply.brand.length > 0
      const pushedVid = typeof reply.vehicleId === 'string' ? reply.vehicleId.trim() : ''
      const sameBrandVidChanged = !!(pushedVid && this.vehicleId && pushedVid !== this.vehicleId)
      const brandChanged = (hasBrand && this.normalizeBrand(reply.brand) !== this.brand) || sameBrandVidChanged
      if (pushedVid) this.acceptHelloVehicle(pushedVid)
      if (brandChanged) {
        this.cancelHold()
        if (this.pending && this.pending.type !== 'hello') {
          if (this.pending.type === 'control_icon') this.iconSync = null
          this.clearRequest()
        }
      }
      if (hasBrand) {
        this.applyBrand(reply.brand, reply.brandName, sameBrandVidChanged)
      }
      const prevThemeReport = !LITE ? JSON.stringify(this.themeSyncReport()) : ''
      const prevThemeSync = this.themeSync
      const prevThemeDay = this.themeDay
      if (reply.theme && typeof reply.theme === 'object') {
        this.receiveTheme(reply.theme)
      }
      const themeTransferChanged = !LITE && this.themeSync !== prevThemeSync
      const themeSyncChanged = !LITE && (
        themeTransferChanged
        || JSON.stringify(this.themeSyncReport()) !== prevThemeReport
        || this.themeDay !== prevThemeDay
      )
      this.receiveTriggerMode(reply.trigger)
      this.receiveHaptics(reply.haptics)
      this.receiveBandDisplay(reply.bandDisplay)
      let dialChanged = false
      if (reply.dial && typeof reply.dial === 'object') {
        const prevRev = this.dial && typeof this.dial.rev === 'number' ? this.dial.rev : -1
        this.receiveDial(reply.dial)
        dialChanged = reply.dial.rev !== prevRev
      }
      if (this.dial && this.dial.title === false) {
        this.vehicleName = ''
      } else if (typeof reply.vehicleName === 'string' && reply.vehicleName.trim()) {
        this.vehicleName = normalizeVehicleName(reply.vehicleName)
      }
      this.updateRows()
      if (brandChanged && this.handshakeComplete) {
        this.syncStatus()
      } else if ((dialChanged || themeSyncChanged) && this.linked && !this.confirmTitle && !this.busy) {
        if (this.pending && (assetRequest(this.pending.type) || (dialChanged && this.pending.type === 'status'))) {
          if (dialChanged || this.pending.type !== THEME_ASSET || themeTransferChanged) {
            if (this.pending.type === 'control_icon') this.iconSync = null
            this.clearRequest()
          }
        }
        this.syncStatus()
      }
      return
    }
    if (reply && reply.type === 'hello-reply' && this.timedOutHelloId && reply.id === this.timedOutHelloId
        && this.features === null && typeof reply.v === 'number' && typeof reply.protocol === 'number') {
      this.timedOutHelloId = ''
      this.recordEvent('recv', { id: reply.id, type: 'hello' }, 'hello-reply:late')
      if (typeof reply.vehicleId === 'string' && reply.vehicleId.trim()) {
        this.acceptHelloVehicle(reply.vehicleId.trim())
      }
      if (reply.vehicleType === 'two_wheel' || reply.vehicleType === 'car') {
        this.vehicleType = reply.vehicleType
      }
      if (!this.hasReply || this.normalizeBrand(reply.brand) !== this.brand) {
        this.applyBrand(reply.brand, reply.brandName)
      }
      if (this.applyHelloMetadata(reply) && !this.pending && this.linked && !this.controlPending && !this.confirmTitle) {
        this.reportThemeSoon()
      }
      return
    }
    if (reply && reply.v === PROTOCOL && reply.type === 'cancel_ack') {
      if (!this.pendingWaitingCancelId || reply.id !== this.pendingWaitingCancelId) return
      this.recordEvent('recv', { id: reply.id, type: 'cancel' }, 'cancel_ack:' + (reply.status || ''))
      this.clearPendingWaitingCancel()
      if (reply.status === 'cancelled') {
        this.vibrateShort()
        this.showToast(reply.message || '已取消锁屏待续发')
      } else if (reply.status === 'already_dispatched') {
        this.vibrateFailure()
        this.showToast(reply.message || '指令已转交官方 App，无法撤回')
      } else {
        this.vibrateFailure()
        this.showToast(reply.message || '锁屏待续发已过期或已结束')
      }
      this.receiptShowing = true
      this.scheduleStatus()
      return
    }
    if (!request || !reply || reply.id !== request.id) return
    if (request.type === THEME_ASSET) {
      this.receiveThemeAsset(reply)
      return
    }
    if (reply.v === PROTOCOL && reply.type === 'reply' && typeof reply.error === 'string' && reply.error) {
      const error = reply.error
      const detail = error === 'too_large' || error === 'internal' ? error : 'unknown_error'
      const message = detail === 'too_large' ? '手机回复超过 2048 B'
        : detail === 'internal' ? '手机端内部错误' : '手机返回未知错误'
      this.recordEvent('recv', request, detail)
      this.disconnect(message, 'reply_error')
      return
    }
    if (request.type === 'hello') {
      if (reply.type === 'hello-reply' && typeof reply.v === 'number' && typeof reply.protocol === 'number') {
        this.recordEvent('recv', request, 'hello-reply')
        if (typeof reply.vehicleId === 'string' && reply.vehicleId.trim()) {
          this.acceptHelloVehicle(reply.vehicleId.trim())
        }
        if (reply.vehicleType === 'two_wheel' || reply.vehicleType === 'car') {
          this.vehicleType = reply.vehicleType
        }
        this.applyBrand(reply.brand, reply.brandName)
        this.finishHello(reply)
      }
      return
    }
    if (request.type === 'execute' && reply.v === PROTOCOL && reply.type === 'execute_ack'
        && ['dispatched', WAITING_UNLOCK_FEATURE, 'unknown', 'blocked', 'phone_confirm'].includes(reply.status)) {
      if (reply.status === WAITING_UNLOCK_FEATURE) this.armWaitingUnlockCancel(request.token, reply.remainingMs, reply.queueId)
      else this.clearWaitingUnlockCancel()
      this.recordEvent('recv', request, 'execute_ack:' + reply.status)
      this.clearRequest()
      this.clearConfirmation()
      if (reply.status === 'blocked') {
        const shortNotice = summarizeBlockedControlNotice(reply.message)
        this.controlPending = false
        this.statusOnly = true
        this.showExecutionReceipt('blocked', reply.message, command)
        this.blockedNoticeSticky = shortNotice
        this.controlNotice = shortNotice
        this.updateRows()
        this.syncStatus()
        return
      }
      this.controlPending = true
      this.controlNotice = ''
      this.available = []
      this.statusOnly = true
      this.updateRows()
      this.showExecutionReceipt(reply.status, reply.status === 'unknown' ? '' : reply.message, command)
      this.syncStatus()
      return
    }
    if (request.type === 'car_image') {
      if (reply.v !== PROTOCOL || reply.type !== 'car_image_reply') return
      if (!this.imageSync || reply.hash !== this.imageSync.hash || reply.index !== this.imageSync.chunks.length
          || reply.total !== this.imageSync.total || typeof reply.data !== 'string' || !reply.data) {
        if (this.imageSync && this.carImageCache.partial && this.carImageCache.partial.hash === this.imageSync.hash) {
          saveCarImageCheckpoint(this.carImageCache, this.brand, null)
        }
        this.failAssetSync(request.type, true)
        return
      }
      this.clearRequest()
      this.imageSync.chunks.push(reply.data)
      this.carImageFailureHash = ''
      this.carImageFailureCount = 0
      if (this.imageSync.chunks.length < reply.total) {
        this.request('car_image')
        return
      }
      const completedHash = this.imageSync.hash
      const completedChunks = this.imageSync.chunks
      this.imageSync = null
      const imageKey = this.carImageCacheKey()
      const previousUri = imageKey === this.carImageCacheKey() ? this.carImageUri : ''
      saveCarImageChunks(completedHash, completedChunks, this.carImageCache, previousUri, (uri, savedHash) => {
        if (this.destroyed || imageKey !== this.carImageCacheKey()) return
        this.cachedCarImage = { uri, hash: savedHash, brand: imageKey }
        this.carImageHash = savedHash
        this.carImageUri = uri
        this.carImageSrc = uri
        this.carImageFromCache = false
        this.failedCarImageHash = ''
        this.carImageFailureHash = ''
        this.carImageFailureCount = 0
      }, imageKey)
      this.continueAssetSync()
      return
    }
    if (request.type === 'control_icon') {
      if (reply.v !== PROTOCOL || reply.type !== 'control_icon_reply') return
      if (!this.iconSync || reply.hash !== this.iconSync.hash || reply.index !== this.iconSync.chunks.length
          || reply.total !== this.iconSync.total || typeof reply.data !== 'string' || !reply.data) {
        this.failAssetSync(request.type)
        return
      }
      this.clearRequest()
      this.iconSync.chunks.push(reply.data)
      if (this.iconSync.chunks.length < reply.total) {
        this.request('control_icon')
        return
      }
      const completedHash = this.iconSync.hash
      const base64Text = this.iconSync.chunks.join('')
      this.iconSync = null
      const iconBrand = this.brand
      saveControlIcon(completedHash, base64Text, {
        actions: this.controlIconHashes,
        files: this.controlIconFiles,
        order: this.controlIconOrder
      }, (uri, savedHash) => {
        if (this.destroyed || iconBrand !== this.brand) return
        this.controlIconFiles[savedHash] = uri
        let updated = false
        for (let i = 0; i < this.mapped.length; i++) {
          const id = this.mapped[i]
          if (this.controlIconHashes[id] === savedHash || this.iconSyncTargets[id] === savedHash) {
            this.controlIconHashes[id] = savedHash
            this.controlIconUris[id] = uri
            if (this.confirmTitle && this.confirmAction === id && this.controlIconThemeDay === this.themeDay) this.confirmIcon = uri
            updated = true
          }
        }
        this.saveControlIconCache()
        if (updated) this.updateRows()
      })
      this.continueAssetSync()
      return
    }
    if (reply.v !== PROTOCOL || reply.type !== 'reply') return
    if (reply.mode !== 'demo' && reply.mode !== 'live') return
    this.recordEvent('recv', request)
    this.reconnectAttempt = 0
    const nextVid = typeof reply.vehicleId === 'string' ? reply.vehicleId.trim() : ''
    const sameBrandVidChanged = !!(nextVid && this.vehicleId && nextVid !== this.vehicleId)
    if (nextVid) this.vehicleId = nextVid
    this.vehicleType = reply.vehicleType === 'two_wheel' ? 'two_wheel' : 'car'
    this.vehicleGuard = typeof reply.vehicleGuard === 'string' ? reply.vehicleGuard.trim() : ''
    this.vehicles = parseWireVehicles(reply.vehicles, this.vehicleId)
    this.switchingVehicleId = ''
    this.applyBrand(reply.brand, reply.brandName, sameBrandVidChanged)
    this.refreshBeforePrepare = typeof reply.refreshBeforePrepare === 'boolean'
      ? reply.refreshBeforePrepare : ['LIXIANG', 'CHANGAN'].includes(this.brand)
    this.receiveTheme(reply.theme)
    this.receiveHaptics(reply.haptics)
    this.receiveTriggerMode(reply.trigger)
    this.receiveAutoExit(reply.autoExitSeconds)
    this.receiveBandDisplay(reply.bandDisplay, request.bandDisplay)
    this.receiveDial(reply.dial)
    const firstReply = !this.linked || this.mode !== reply.mode
    this.clearRequest()
    this.linked = true
    this.hasReply = true
    this.reportedLinkIssue = false
    this.mode = reply.mode
    this.modeLabel = this.mode === 'demo' ? '演示' : '已连接'
    this.phoneConfirmation = reply.phoneConfirmation === true
    const previousNotice = this.controlNotice
    const wasControlPending = this.controlPending
    const incomingNotice = typeof reply.controlNotice === 'string' ? reply.controlNotice : ''
    const nextPending = reply.controlPending === true || this.phoneConfirmation
    if (incomingNotice || nextPending || (request.type === 'execute' && reply.status !== 'blocked')) {
      this.blockedNoticeSticky = ''
      this.controlNotice = incomingNotice
    } else if (request.type === 'status' && this.receiptShowing && this.blockedNoticeSticky) {
      this.controlNotice = this.blockedNoticeSticky
    } else {
      this.blockedNoticeSticky = ''
      this.controlNotice = ''
    }
    this.blockedControls = reply.blocked && typeof reply.blocked === 'object' ? reply.blocked : {}
    this.controlPending = nextPending
    if (this.phoneConfirmation) this.controlNotice = '请在手机确认' + this.brandName() + '操作'
    const externalBrand = !['GALAXY', 'LYNKCO', 'GEELY', 'ZEEKR'].includes(this.brand)
    const forBrand = ids => knownActions(ids).filter(id => {
      if (id.startsWith('li_')) return externalBrand && reply.brandControls === true
      return (this.brand === 'LYNKCO') === id.startsWith('lynk_')
    })
    const available = forBrand(reply.available)
    const mapped = (Array.isArray(reply.mapped) ? forBrand(reply.mapped) : available).slice(0, homeActions(this.brand, this.dial))
    const partialUpdate = this.controlPending && !firstReply && mapped.length < this.mapped.length
      && mapped.every(action => this.mapped.indexOf(action) >= 0)
    if (!partialUpdate) this.mapped = mapped
    if (firstReply) this.loadingSince = {}
    const rawStates = readControlStates(reply.controlStates, this.mapped, this.brand === 'LYNKCO' && this.phoneConfirmation)
    this.lynkControlLabels = readLynkControlLabels(this.brand, reply.controlLabels, this.mapped, rawStates)
    this.controlStates = convergeStalledLoading(
      rawStates, this.mapped, this.controlPending || this.phoneConfirmation,
      this.lynkControlLabels, this.loadingSince || (this.loadingSince = {}), Date.now())
    const reportedDirections = reply.controlDirections
    this.switchStateCheck = reply.switchStateCheck !== false
    this.controlDirectionsSupported = !!reportedDirections && typeof reportedDirections === 'object'
      && !Array.isArray(reportedDirections)
    const cachedVehicle = reply.vehicleCached === true
    this.cachedVehicle = cachedVehicle
    if (!LITE && cachedVehicle && this.mode === 'live') this.modeLabel = '上次车况'
    if (!this.controlPending || firstReply || cachedVehicle || Array.isArray(reply.tapActions)) {
      this.tapActions = cachedVehicle ? [] : forBrand(reply.tapActions)
    }
    const directions = cachedVehicle ? {} : readControlDirections(
      this.controlDirectionsSupported ? reportedDirections : null, reply.lockState)
    this.available = this.controlPending ? [] : available.filter(action => this.mapped.includes(action)
      && !blocksControl(action, this.lynkControlLabels, this.controlStates)
      && (this.mode === 'demo' || !this.switchStateCheck || directions[action]
        || !needsDirection(action, this.controlDirectionsSupported, this.tapActions) && !(action === 'lock' && cachedVehicle)))
    this.controlDirections = this.controlPending && !firstReply && !cachedVehicle
      ? Object.assign({}, this.controlDirections, directions) : directions
    const vehicle = reply.vehicle || {}
    this.lockUnlocked = !cachedVehicle && isVehicleUnlocked(reply.lockState, vehicle.motion)
    this.emptyLabel = externalBrand && reply.brandControls !== true
      ? '当前品牌仅支持读取车况'
      : (this.controlNotice || ('请在手机「口袋车控」添加' + this.brandName() + '组件'))
    this.syncActionIconMetadata(reply.actionIcons)
    this.updateRows()
    if (this.dial && this.dial.title === false) {
      this.vehicleName = ''
    } else if (typeof reply.vehicleName === 'string') {
      this.vehicleName = normalizeVehicleName(reply.vehicleName)
    }
    const previousHomePhase = this.homePhase
    this.displayParking(this.mode === 'live' ? vehicle : null, nextVid)
    this.showVehicle(vehicle)
    if (!cachedVehicle && typeof reply.departureGuard === 'string' && reply.departureGuard.trim()) {
      this.motion = reply.departureGuard.trim()
    }
    this.vehicleReceived = true
    this.finishStartupDisplay()
    if (this.homePhase === 'ready' || this.mapped.length > 0) this.setupGuideOpen = false
    if (this.homePhase === 'ready') this.clearVehicleWait()
    if (this.homePhase !== previousHomePhase) this.scheduleFocusActive()
    if (this.mode === 'live') {
      const cacheReading = Object.assign({}, vehicle)
      if (!this.parkingSpot) delete cacheReading.parking
      const snapshot = vehicle.updatedAt > 0 || this.parkingSpot
        ? JSON.stringify(Object.assign({}, cacheReading, { brand: this.brand, brandName: this.externalBrandName,
          vehicleId: this.vehicleId, vehicleType: this.vehicleType, mapped: this.mapped,
          vehicleName: this.vehicleName, controlLabels: this.lynkControlLabels },
        this.dial ? { dial: this.dial } : {},
        this.brand === 'LYNKCO' ? { controlStates: this.controlStates } : {}))
        : ''
      if (snapshot !== this.storedSnapshot) {
        this.storedSnapshot = snapshot
        writeSnapshot(snapshot, () => {
          if (this.storedSnapshot === snapshot) this.storedSnapshot = null
        })
      }
    }

    if (request.type === 'status' && this.mode === 'live' && this.waitingUnlockToken
        && this.features && this.features.includes(CANCEL_ACK_FEATURE)) {
      const remMs = typeof reply.lockedQueueRemainingMs === 'number' ? reply.lockedQueueRemainingMs : 0
      const activeQid = typeof reply.lockedQueueId === 'number' ? Math.round(reply.lockedQueueId) : 0
      if (remMs > 0 && (!this.waitingUnlockQueueId || !activeQid || activeQid === this.waitingUnlockQueueId)) {
        this.armWaitingUnlockCancel(this.waitingUnlockToken, remMs, activeQid || this.waitingUnlockQueueId)
      } else {
        this.clearWaitingUnlockCancel()
      }
    }
    const directionChanged = request.controlDirection && request.controlDirection !== directions[request.action]
    const allowVoice = !this.statusOnly
    if (request.type === 'status') this.statusOnly = false
    if (request.type === 'status' && allowVoice && this.brand === 'LYNKCO'
        && (reply.voiceAction === 'lynk_unlock' || reply.voiceAction === 'lynk_window')
        && this.available.indexOf(reply.voiceAction) >= 0 && !this.confirmTitle) {
      this.select(reply.voiceAction)
      return
    }
    const lynkTargetUnavailable = request.type === 'prepare' && this.brand === 'LYNKCO' && !this.available.includes(request.action)
    if (request.type === 'prepare' && reply.status === 'confirm' && reply.action === request.action && !directionChanged && !lynkTargetUnavailable
        && (!request.vehicleId || request.vehicleId === this.vehicleId)
        && typeof reply.token === 'string' && reply.token.length === 36
        && typeof reply.message === 'string' && reply.message) {
      this.clearToast()
      this.confirmAction = request.action
      this.confirmToken = reply.token
      if (reply.confirmationRequired === false || (wasLongPress && !this.phoneConfirmation)) {
        this.executeConfirmed(reply.message, wasLongPress)
        return
      }
      const syncedIcon = this.controlIconThemeDay === this.themeDay && this.controlIconUris[request.action]
      this.confirmIcon = syncedIcon || actionIcon(request.action, directions[request.action], this.lynkControlLabels[request.action], this.mapped.indexOf('unlock') >= 0)
      this.confirmHint = '可在手机「车控授权」关闭确认'
      this.confirmTitle = reply.message
      this.confirmTimer = setTimeout(() => {
        this.cancel()
        this.showToast('确认已过期，请重新选择')
        this.vibrateFailure()
      }, 13000)
    } else if (request.type === 'execute' && this.mode === 'live') {
      if (reply.status === WAITING_UNLOCK_FEATURE) this.armWaitingUnlockCancel(request.token, reply.remainingMs, reply.queueId)
      else this.clearWaitingUnlockCancel()
      this.showExecutionReceipt(reply.status, reply.status === 'unknown' ? '' : reply.message, command)
      if (reply.status === 'blocked') {
        const shortNotice = summarizeBlockedControlNotice(reply.message)
        this.blockedNoticeSticky = shortNotice
        this.controlNotice = shortNotice
      }
    } else if (request.type !== 'status') {
      const dispatched = (request.type === 'execute' && reply.status === 'dispatched')
        || (request.type === 'open_phone' && (reply.status === 'opened' || reply.status === 'notified'))
        || ((request.type === SWITCH_VEHICLE_FEATURE || request.type === CONFIRM_VEHICLE_SWITCH_FEATURE) && reply.status === 'ready')
      let message = reply.message
      if (this.controlPending && (this.phoneConfirmation || reply.status !== 'dispatched')) {
        message = this.controlNotice || '正在同步车况'
      } else if (reply.status === 'confirm' && (directionChanged || lynkTargetUnavailable)) {
        message = '按钮状态已变化，请重新选择'
      }
      const duration = (request.type === 'prepare' || request.type === 'execute') && reply.status === 'blocked'
        ? BLOCKED_TOAST_DURATION_MS : TOAST_DURATION_MS
      this.showToast(typeof message === 'string' ? message : '', duration)
      if (dispatched) this.vibrateShort()
      else if (request.type === 'prepare' || request.type === 'execute') this.vibrateFailure()
    } else if ((!this.receiptShowing || this.phoneConfirmation)
        && (firstReply || previousNotice !== this.controlNotice || wasControlPending !== this.controlPending)) {
      this.clearToast()
      if (!this.controlPending || this.phoneConfirmation) this.showToast(this.controlNotice)
    }
    if ((request.type === 'status' || request.type === 'refresh'
        || request.type === SWITCH_VEHICLE_FEATURE || request.type === CONFIRM_VEHICLE_SWITCH_FEATURE)
        && !this.controlPending && !this.confirmTitle) {
      if (request.themeSync) {
        const progress = this.themeSyncReport()
        if (progress[1] !== 'syncing' && (progress[0] !== request.themeSync[0] || progress[1] !== request.themeSync[1])) {
          this.syncStatus()
          return
        }
      }
      this.themeChunksSinceStatus = 0
      const useCropCar = this.prefersCropCarImage()
        && typeof reply.carCropHash === 'string' && reply.carCropHash
        && typeof reply.carCropChunks === 'number' && reply.carCropChunks > 0
      const imageHash = useCropCar
        ? reply.carCropHash
        : (typeof reply.carImageHash === 'string' ? reply.carImageHash : '')
      const imageChunks = useCropCar
        ? reply.carCropChunks
        : (typeof reply.carImageChunks === 'number' ? reply.carImageChunks : 0)
      if (reply.noCarImage === true && !imageHash) {
        this.imageSync = null
        const found = this.lookupCarImageEntry()
        const cachedEntry = found.entry
        const hasBrandPartial = this.carImageCache.partial
          && (this.carImageCache.partial.brand === found.key || this.carImageCache.partial.brand === this.brand)
        if (this.carImageSrc || this.carImageHash || cachedEntry || hasBrandPartial) {
          const staleUri = this.carImageUri || (cachedEntry && cachedEntry.uri) || ''
          this.carImageHash = ''
          this.carImageUri = ''
          this.carImageSrc = ''
          this.carImageFromCache = false
          this.cachedCarImage = null
          clearCachedCarImage(this.carImageCache, found.key, staleUri)
        }
      } else if (this.supportsRequest('car_image') && imageHash && imageChunks > 0
          && imageHash !== this.carImageHash && imageHash !== this.failedCarImageHash) {
        if (this.imageSync && this.imageSync.hash === imageHash && this.imageSync.total === imageChunks) {
          this.imageSync.paused = false
        } else {
          const partial = this.carImageCache.partial
          const cacheKey = this.carImageCacheKey()
          const resumedChunks = partial && (partial.brand === cacheKey || partial.brand === this.brand)
            && partial.hash === imageHash && partial.total === imageChunks
            ? partial.chunks.slice() : []
          if (partial && (partial.brand === cacheKey || partial.brand === this.brand)
              && (partial.hash !== imageHash || partial.total !== imageChunks)) {
            saveCarImageCheckpoint(this.carImageCache, cacheKey, null)
          }
          this.imageSync = { hash: imageHash, total: imageChunks, chunks: resumedChunks, paused: false }
        }
      } else {
        this.imageSync = null
      }
      this.continueAssetSync()
      return
    }
    this.scheduleStatus()
  },

  receiveThemeAsset(reply) {
    this.clearRequest()
    const transfer = this.themeSync
    try {
      if (!transfer || reply.v !== PROTOCOL || reply.type !== 'theme_asset_reply') throw new Error('Unexpected theme reply')
      const image = acceptThemeChunk(transfer, reply)
      if (!image) {
        if (++this.themeChunksSinceStatus >= 12) this.syncStatus()
        else this.continueAssetSync()
        return
      }
      transfer.saving = true
      let savePending = true
      const onFailure = () => {
        if (!savePending) return
        savePending = false
        clearTimeout(saveTimer)
        if (!this.destroyed && this.themeSync === transfer) this.failThemeSync()
      }
      const saveTimer = setTimeout(onFailure, THEME_SAVE_TIMEOUT_MS)
      saveThemeImage(transfer, image, () => {
        if (!savePending) return
        savePending = false
        clearTimeout(saveTimer)
        if (this.destroyed || this.themeSync !== transfer) return
        if (transfer.phase === 'day') {
          this.saveThemeCheckpoint(transfer.config.online)
          this.themeSync = createThemeTransfer(transfer.config, 'night', transfer.token)
        }
        else {
          this.themeSync = null
          this.failedThemeArt = ''
          this.rememberDownloadedTheme(transfer.config.online)
          this.storeTheme(THEME_LIBRARY_KEY, this.downloadedThemes)
          this.saveThemeCheckpoint(null)
          this.applyPhoneTheme(transfer.config)
          if (!this.pending && !this.controlPending && !this.confirmTitle) this.reportThemeSoon()
          return
        }
        if (!this.pending && !this.controlPending && !this.confirmTitle) this.continueAssetSync()
      }, onFailure)
    } catch (_) {
      this.failAssetSync(THEME_ASSET)
    }
  },

  continueAssetSync() {
    if (this.startNextControlIconSync()) return
    if (!LITE && this.themeSync && !this.themeSync.saving && !this.themeSync.failed && this.supportsRequest(THEME_ASSET)
        && (this.followPhoneTheme || !this.canEditTheme)) this.request(THEME_ASSET)
    else if (this.imageSync && !this.imageSync.paused && (!this.carImageCacheLoading || this.layoutAssetsExpired)) this.request('car_image')
    else this.scheduleStatus()
  },

  failAssetSync(type, dropProgress = false) {
    this.clearRequest()
    if (type === 'car_image') {
      const failedHash = this.imageSync ? this.imageSync.hash : ''
      if (failedHash) {
        const count = this.carImageFailureHash === failedHash ? this.carImageFailureCount + 1 : 1
        this.carImageFailureHash = failedHash
        this.carImageFailureCount = count
        if (count >= CAR_IMAGE_SYNC_RETRIES) {
          this.failedCarImageHash = failedHash
          this.imageSync = null
        } else if (dropProgress) {
          this.imageSync = null
        } else if (this.imageSync) {
          this.imageSync.paused = true
        }
      } else {
        this.imageSync = null
      }
    }
    else if (type === THEME_ASSET) {
      this.failThemeSync()
      return
    }
    else this.iconSync = null
    this.continueAssetSync()
  },

  retryThemeChunk() {
    this.clearRequest()
    if (this.themeSync && this.themeSync.retries++ < THEME_CHUNK_RETRIES) this.syncStatus()
    else this.failThemeSync()
  },

  failThemeSync() {
    if (this.themeSync) {
      this.themeSync.failed = true
      this.themeSync.saving = false
      this.themeSync.chunks = []
    }
    if (!this.pending && !this.confirmTitle && !this.controlPending) this.reportThemeSoon()
  },

  themeSyncReport() {
    if (LITE) return []
    const offer = this.onlineThemeOffer
    if (!offer || !validThemeToken(offer.token)) return []
    if (!this.followPhoneTheme && this.canEditTheme) return [offer.token, 'local']
    if (this.themeSync && this.themeSync.failed && this.themeSync.token === offer.token
        && sameOnlineTheme(this.themeSync.config.online, offer.config.online)) return [offer.token, 'failed']
    return [offer.token, sameOnlineTheme(offer.config.online, this.phoneTheme.online) ? 'applied' : 'syncing']
  },

  reportThemeSoon() {
    if (this.features && this.features.includes(THEME_SYNC_FEATURE)) this.syncStatus()
    else this.continueAssetSync()
  },

  syncActionIconMetadata(rawIcons) {
    if (this.requestedIconThemeDay !== this.themeDay || !rawIcons
        || typeof rawIcons !== 'object' || Array.isArray(rawIcons)) return
    if (this.controlIconThemeDay !== this.requestedIconThemeDay) {
      this.controlIconThemeDay = this.requestedIconThemeDay
      this.controlIconHashes = {}
      this.controlIconUris = {}
      this.iconSyncTargets = {}
    }
    const queue = []
    const seenHashes = {}
    let cacheUpdated = false
    for (let i = 0; i < this.mapped.length; i++) {
      const action = this.mapped[i]
      const entry = rawIcons[action]
      if (!Array.isArray(entry) || typeof entry[0] !== 'string' || typeof entry[1] !== 'number') continue
      const hash = entry[0]
      const chunks = entry[1]
      if (!hash || chunks <= 0) continue
      this.iconSyncTargets[action] = hash
      const cachedUri = this.controlIconFiles[hash]
      if (cachedUri) {
        if (this.controlIconHashes[action] !== hash || this.controlIconUris[action] !== cachedUri) {
          this.controlIconHashes[action] = hash
          this.controlIconUris[action] = cachedUri
          cacheUpdated = true
        }
      } else if (!this.failedControlIconHashes[hash] && !seenHashes[hash]) {
        seenHashes[hash] = true
        queue.push({ action, hash, total: chunks, chunks: [] })
      }
    }
    if (cacheUpdated) {
      this.saveControlIconCache()
    }
    if (queue.length > 0 || !this.iconSync) {
      this.iconSyncQueue = queue
    }
  },

  startNextControlIconSync() {
    if (!this.visible || !this.linked || !this.supportsRequest('control_icon') || this.iconSync
        || this.controlIconThemeDay !== this.themeDay) return false
    while (this.iconSyncQueue && this.iconSyncQueue.length > 0) {
      const next = this.iconSyncQueue.shift()
      if (!next || !next.hash || this.controlIconFiles[next.hash] || this.failedControlIconHashes[next.hash]) continue
      this.iconSync = next
      this.request('control_icon')
      return true
    }
    return false
  },

  receiveDial(dial) {
    if (!dial || typeof dial !== 'object') return
    const prevCrop = this.prefersCropCarImage(this.dialRingCfg || this.dial)
    this.dial = dial
    this.dialRingCfg = dial
    this.dialScale = dial.scale === 'S' || dial.scale === 'L' ? dial.scale : 'M'
    this.showSettings = dial.settings !== false
    if (this.showSettings) this.gestureSettingsOverride = false
    if (!this.showSettings && !this.gestureSettingsOverride && this.settingsOpen && this.homePhase === 'ready') {
      this.settingsOpen = false
      this.themeEditorOpen = false
    }
    if (dial.car === 'off') {
      this.imageSync = null
      const cachedEntry = this.carImageCache && this.carImageCache.entries && this.carImageCache.entries[this.brand]
      const hasBrandPartial = this.carImageCache && this.carImageCache.partial && this.carImageCache.partial.brand === this.brand
      if (this.carImageSrc || this.carImageHash || cachedEntry || hasBrandPartial) {
        const staleUri = this.carImageUri || (cachedEntry && cachedEntry.uri) || ''
        this.carImageHash = ''
        this.carImageUri = ''
        this.carImageSrc = ''
        this.carImageFromCache = false
        this.cachedCarImage = null
        clearCachedCarImage(this.carImageCache, this.brand, staleUri)
      }
    }
    if (dial.car !== 'off' && prevCrop !== this.prefersCropCarImage(dial)) {
      this.imageSync = null
      const found = this.lookupCarImageEntry()
      if (found.entry && this.failedCarImageHash !== found.entry.hash) {
        this.carImageHash = found.entry.hash
        this.carImageUri = found.entry.uri
        this.carImageSrc = found.entry.uri
        this.carImageFromCache = true
      } else {
        this.carImageHash = ''
        this.carImageUri = ''
        this.carImageFromCache = false
      }
    }
    if (dial.title === false && this.vehicleName) {
      this.vehicleName = ''
    }
    this.syncOuterRingCache()
    this.syncSquareBandDialState()
  },

  syncSquareBandDialState() {
    if (this.layoutProfile !== 'circle' && (this.dialRingCfg || this.dial)) {
      const next = this.squareBandDial
      if (next && next.perimeterEnabled && next.hasTelemetry) {
        this.cachedSquareBand = next
      }
    }
    this.refreshWatchHomeUi()
  },

  syncOuterRingCache() {
    if (this.layoutProfile !== 'circle' || !this.dialRingCfg) return
    const next = resolveVelaOuterRingSpec({
      isRound: true,
      lite: LITE_ROUND_PAGE,
      dial: this.dialRingCfg,
      electricPercent: this.electricPercent,
      fuelPercent: this.fuelPercent,
      electricBarPercent: this.electricBarPercent,
      fuelBarPercent: this.fuelBarPercent,
      total: this.total,
      totalUnit: this.totalUnit,
      motion: this.motion,
      vehicleType: this.vehicleType,
      themeDay: this.themeDay,
      cachedRing: this.cachedOuterRing
    })
    if (next.enabled && next.hasTelemetry) {
      this.cachedOuterRing = next
    }
  },

  showVehicle(data) {
    this.electricPercent = validPercent(data.electricPercent)
    this.fuelPercent = validPercent(data.fuelPercent)
    const total = totalReading(data, this.electricPercent, this.fuelPercent, this.dial)
    const evKmSource = (typeof data.electricKm === 'number' && data.electricKm >= 0)
      ? data.electricKm
      : (this.dial && typeof this.dial.evKm === 'number' && this.dial.evKm >= 0 ? this.dial.evKm : data.electricKm)
    const evKmNum = (typeof evKmSource === 'number' && isFinite(evKmSource) && evKmSource >= 0) ? evKmSource : null
    const fuelKmNum = (this.vehicleType !== 'two_wheel' && typeof data.fuelKm === 'number' && isFinite(data.fuelKm) && data.fuelKm >= 0)
      ? data.fuelKm
      : null
    this.electricBarPercent = this.electricPercent !== null
      ? this.electricPercent
      : estimateEnergyBarPercent(evKmNum, this.vehicleType === 'two_wheel' ? 100 : 500)
    this.fuelBarPercent = this.vehicleType === 'two_wheel'
      ? null
      : (this.fuelPercent !== null ? this.fuelPercent : estimateEnergyBarPercent(fuelKmNum, 800))
    const electric = energyReading(evKmSource, this.electricPercent)
    const fuel = energyReading(data.fuelKm, this.fuelPercent)
    this.total = total.value
    this.totalUnit = total.unit
    this.electric = electric.value
    this.electricUnit = electric.unit
    this.fuel = fuel.value
    this.fuelUnit = fuel.unit
    const motion = typeof data.motion === 'string' ? data.motion.trim() : ''
    const minMeta = !!(this.dial && this.dial.meta === 'min')
    if (minMeta && !ALERT_MOTION_RE.test(String(motion || '').replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, ''))) {
      this.motion = ''
    } else {
      this.motion = !BUILTIN_REQUIRED_STATUS.includes(this.brand) && ['', '状态未知', '未知', '--', '—'].includes(motion)
        ? '' : motion || '状态未知'
    }
    this.updated = data.updatedLabel || '等待车况'
    this.vehicleReady = data.updatedAt > 0 || total.value !== '—' || electric.value !== '—'
      || fuel.value !== '—' || (!!motion && !['状态未知', '未知', '--', '—', '等待车况'].includes(motion))
    this.updateRangeBreakdown()
    this.syncOuterRingCache()
    this.syncSquareBandDialState()
  },

  updateRangeBreakdown() {
    if (this.dial && this.dial.bars === false) {
      this.rangeBreakdown = []
      this.showTotalRange = false
      return
    }
    const readings = []
    if (this.electric !== '—') {
      readings.push({ id: 'electric', value: this.electric + this.electricUnit, percent: this.electricBarPercent })
    }
    if (this.vehicleType !== 'two_wheel' && this.fuel !== '—') {
      readings.push({ id: 'fuel', value: this.fuel + this.fuelUnit, percent: this.fuelBarPercent })
    }
    this.rangeBreakdown = readings
    if (!readings.length) this.showTotalRange = false
  },

  updateRows() {
    const day = this.themeDay
    const scale = this.dialScale || 'M'
    const syncedIcons = this.controlIconThemeDay === day ? this.controlIconUris : null
    const key = [this.layoutProfile, this.shortRect, this.linked, this.mapped.join(), this.available.join(), this.controlPending, day,
      this.lockUnlocked, scale, isForegroundBlockedCopy(this.controlNotice) ? 'fg1' : '',
      this.mapped.map(action => this.controlDirections[action] || '').join(),
      this.mapped.map(action => this.lynkControlLabels[action] || '').join(),
      this.mapped.map(action => this.controlStates[action] || '').join(),
      this.mapped.map(action => (this.blockedControls && isForegroundBlockedCopy(this.blockedControls[action])) ? '1' : '').join(),
      this.mapped.map(action => syncedIcons && syncedIcons[action] || '').join()].join('|')
    if (key === this.rowsKey) return
    this.rowsKey = key
    this.displayRows = actionRows(
      this.mapped, this.available, this.linked, this.controlPending, this.controlDirections,
      this.layoutProfile, this.lynkControlLabels, day, this.controlStates, this.shortRect, syncedIcons, this.lockUnlocked, scale,
      this.blockedControls, this.controlNotice)
  },

  clearRequest() {
    clearTimeout(this.requestTimer)
    this.requestTimer = null
    clearTimeout(this.retryTimer)
    this.retryTimer = null
    this.pending = null
    this.pendingCommand = ''
    this.busy = false
    this.refreshing = false
  },

  disconnect(message, reason, request = this.pending) {
    const hadPendingCancel = !!this.pendingWaitingCancelId
    this.clearPendingWaitingCancel()
    this.cancelHold()
    const waitingForControl = this.pending && this.pending.type === 'execute'
    const controlInterrupted = this.confirmTitle || (request
      && (request.type === 'prepare' || request.type === 'execute' || request.type === 'cancel'))
    const replyError = reason === 'reply_error'
    const report = replyError || waitingForControl || this.linked || !this.reportedLinkIssue
    if (this.visible || this.linked || request) this.recordEvent('disconnect', request, reason)
    this.clearRequest()
    this.clearConfirmation()
    if (this.imageSync) this.imageSync.paused = true
    this.iconSync = null
    this.iconSyncQueue = []
    this.requestedIconThemeDay = null
    this.linkGeneration += 1
    clearTimeout(this.openTimer)
    this.openTimer = null
    if (!replyError) this.linkOpenState = 0
    this.handshakeComplete = false
    this.timedOutHelloId = ''
    this.phoneApp = ''
    this.protocol = null
    this.features = null
    this.compatibilityNotice = ''
    this.linked = false
    this.phoneConfirmation = false
    this.controlPending = false
    this.cachedVehicle = false
    this.lockUnlocked = false
    this.blockedControls = {}
    this.controlStates = {}
    this.loadingSince = {}
    this.statusOnly = true
    this.switchStateCheck = true
    this.controlDirectionsSupported = false
    this.controlDirections = {}
    this.tapActions = []
    this.modeLabel = this.mode === 'demo' ? '演示离线' : '离线'
    this.emptyLabel = '在手机打开「口袋车控」绑定车辆后即可抬腕控车'
    this.available = []
    this.updateRows()
    if (!this.visible && waitingForControl) this.interruptedExecution = true
    if (controlInterrupted && !waitingForControl && reason !== 'hidden') this.vibrateFailure()
    if (hadPendingCancel && this.visible) {
      this.vibrateFailure()
      this.showToast('取消未送达，请在手机核对')
      this.receiptShowing = true
    } else if (report && this.visible && (message || waitingForControl)) {
      this.reportedLinkIssue = true
      if (waitingForControl) this.showExecutionReceipt('unknown', replyError ? message : '')
      else if (!this.receiptShowing) this.showToast(message)
    }
    if (!this.visible) this.cancelReconnect()
    else if (replyError) this.scheduleStatus()
    else this.scheduleReconnect()
  }
  }
}
