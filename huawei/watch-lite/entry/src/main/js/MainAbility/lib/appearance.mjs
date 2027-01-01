// Pure ES2015 visual, icon, motion-dot, 6 built-in scenes & online wallpaper helpers for
// HarmonyOS Lite Wearable (`common/...` relative paths + `internal://app/...` P2P files).

export const THEME_SCENES = [
  ['classic', '经典'],
  ['sky', '蓝天与星空'],
  ['ridge', '山脊营地'],
  ['city', '城市天际线'],
  ['coast', '海岸灯塔'],
  ['alpine', '雪山映湖']
]

export const THEME_IDS = THEME_SCENES.map(function (item) { return item[0] })

export const CLASSIC_THEME = {
  themeId: 'classic',
  mode: 'schedule',
  variant: 'night',
  dayStartMinute: 360,
  nightStartMinute: 1080,
  online: null
}

const MINUTES_PER_DAY = 1440

const LYNK_ICONS = {
  '车锁': 'lock',
  '上锁': 'lock-open',
  '解锁': 'lock',
  '空调': 'climate',
  '开空调': 'climate',
  '关空调': 'climate',
  '车窗': 'window_open',
  '窗全开': 'window_open',
  '开窗': 'window_open',
  '窗微开': 'window_vent',
  '透气': 'window_vent',
  '关窗': 'window_open',
  '后备箱': 'trunk',
  '开后备箱': 'trunk',
  '关后备箱': 'trunk',
  '开座桶': 'trunk',
  '关座桶': 'trunk',
  '寻车': 'find',
  '闪灯': 'find',
  '鸣笛': 'find',
  '闪灯鸣笛': 'find',
  '快升温': 'heat',
  '升温': 'heat',
  '快降温': 'cool',
  '降温': 'cool',
  '发动机': 'lynk-engine',
  '启动': 'lynk-engine',
  '远程启动': 'lynk-engine',
  '熄火': 'lynk-engine',
  '一键熄火': 'lynk-engine',
  '电驱启停': 'lynk-engine',
  '启动电驱': 'lynk-engine',
  '关闭电驱': 'lynk-engine',
  '天窗': 'lynk-sunroof',
  '遮阳帘': 'lynk-sunroof',
  '净化': 'purify',
  '除霜': 'defrost',
  '哨兵': 'sentry',
  '充电口': 'lynk-charge-port',
  '充电口盖': 'lynk-charge-port'
}

const KNOWN_GLYPHS = [
  'climate', 'cool', 'defrost', 'find', 'heat', 'lock', 'lock-open',
  'lynk-charge-port', 'lynk-engine', 'lynk-sunroof', 'purify',
  'sentry', 'settings', 'trunk', 'window_open', 'window_vent'
]

function validMinute(value) {
  return typeof value === 'number' && isFinite(value) && Math.floor(value) === value && value >= 0 && value < MINUTES_PER_DAY
}

export function validThemeToken(token) {
  return typeof token === 'string' && /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(token)
}

export function readOnlineTheme(value) {
  if (!value || typeof value !== 'object') return null
  const id = typeof value.id === 'string' ? value.id : ''
  const version = typeof value.version === 'number' ? value.version : -1
  const title = typeof value.title === 'string' ? value.title.trim() : ''
  if (!id || id === 'classic' || !/^[a-z0-9][a-z0-9-]{0,31}$/.test(id)) return null
  if (version < 1 || version > 2147483647 || Math.floor(version) !== version) return null
  if (!title || title.length > 40) return null
  return { id: id, version: version, title: title }
}

export function sameOnlineTheme(left, right) {
  return !!left && !!right && left.id === right.id && left.version === right.version
}

export function onlineThemeFileName(onlineTheme, variant) {
  if (!onlineTheme) return ''
  const suffix = variant === 'day' ? '_day.png' : '_night.png'
  return 'pcc_theme_' + onlineTheme.id + '_v' + String(onlineTheme.version) + suffix
}

export function carImageFileName(hash) {
  if (typeof hash !== 'string' || !/^[A-Za-z0-9_-]{6,32}$/.test(hash)) return ''
  return 'pcc_car_' + hash + '.png'
}

export function themeNameById(themeId) {
  for (let i = 0; i < THEME_SCENES.length; i++) {
    if (THEME_SCENES[i][0] === themeId) return THEME_SCENES[i][1]
  }
  return '经典'
}

export function readThemeConfig(value) {
  if (!value || typeof value !== 'object') return null
  const themeId = typeof value.themeId === 'string' ? value.themeId : ''
  if (THEME_IDS.indexOf(themeId) === -1) return null
  const mode = value.mode === 'fixed' ? 'fixed' : (value.mode === 'schedule' ? 'schedule' : '')
  const variant = value.variant === 'day' ? 'day' : (value.variant === 'night' ? 'night' : '')
  if (!mode || !variant) return null
  const dayStartMinute = validMinute(value.dayStartMinute) ? value.dayStartMinute : 360
  const nightStartMinute = validMinute(value.nightStartMinute) ? value.nightStartMinute : 1080
  if (mode === 'schedule' && dayStartMinute === nightStartMinute) return null
  return {
    themeId: themeId,
    mode: mode,
    variant: variant,
    dayStartMinute: dayStartMinute,
    nightStartMinute: nightStartMinute,
    online: readOnlineTheme(value.online)
  }
}

export function resolveThemeVariant(config, nowDate) {
  const active = config || CLASSIC_THEME
  const hasVisualScene = (active.themeId && active.themeId !== 'classic') || !!active.online
  if (!hasVisualScene) return 'night'
  if (active.mode === 'fixed') return active.variant === 'day' ? 'day' : 'night'
  const date = nowDate instanceof Date ? nowDate : new Date()
  const currentMinute = date.getHours() * 60 + date.getMinutes()
  const elapsed = (currentMinute - active.dayStartMinute + MINUTES_PER_DAY) % MINUTES_PER_DAY
  const duration = (active.nightStartMinute - active.dayStartMinute + MINUTES_PER_DAY) % MINUTES_PER_DAY
  return elapsed < duration ? 'day' : 'night'
}

export function resolveThemeArt(config, variant, isRound, onlineUriResolver) {
  const active = config || CLASSIC_THEME
  if (active.online && typeof onlineUriResolver === 'function') {
    const onlineUri = onlineUriResolver(active.online, variant)
    if (onlineUri) return onlineUri
  }
  if (!active.themeId || active.themeId === 'classic' || THEME_IDS.indexOf(active.themeId) <= 0) {
    return ''
  }
  const folder = isRound ? 'square' : 'rect'
  const suffix = variant === 'day' ? 'day' : 'night'
  return 'common/themes/' + folder + '/' + active.themeId + '-' + suffix + '.jpg'
}

export function describeThemeSummary(followPhone, activeConfig, variant) {
  const cfg = activeConfig || CLASSIC_THEME
  const sceneName = cfg.online ? cfg.online.title : themeNameById(cfg.themeId)
  if (!cfg.online && cfg.themeId === 'classic') {
    return (followPhone ? '跟随手机 · ' : '') + sceneName
  }
  const variantText = variant === 'day' ? '日景' : '夜景'
  const modeText = cfg.mode === 'fixed' ? ('固定' + variantText) : ('自动 · ' + variantText)
  return (followPhone ? '跟随手机 · ' : '') + sceneName + ' · ' + modeText
}

function baseGlyphForAction(action, direction, lynkLabel, dedicatedUnlock) {
  if (action === 'window_toggle') return 'window_open'
  if (action === 'lock') return (dedicatedUnlock || direction !== 'lock') ? 'lock' : 'lock-open'
  if (action === 'unlock') return 'lock-open'
  if (action === 'climate_toggle') return 'climate'
  if (action === 'engine') return 'lynk-engine'
  if (action === 'charge_port') return 'lynk-charge-port'
  if (action === 'sunroof' || action === 'sunshade') return 'lynk-sunroof'
  if (typeof action === 'string' && action.indexOf('lynk_') === 0) {
    return Object.prototype.hasOwnProperty.call(LYNK_ICONS, lynkLabel) ? LYNK_ICONS[lynkLabel] : 'settings'
  }
  if (typeof action === 'string' && action.indexOf('li_') === 0) {
    if (lynkLabel && Object.prototype.hasOwnProperty.call(LYNK_ICONS, lynkLabel)) {
      return LYNK_ICONS[lynkLabel]
    }
    const map = { li_remote: 'lynk-engine', li_frunk: 'trunk', li_wheel: 'heat' }
    return map[action] || 'window_open'
  }
  return KNOWN_GLYPHS.indexOf(action) !== -1 ? action : 'settings'
}

export function resolveActionIcon(action, direction, lynkLabel, dedicatedUnlock, themeDay) {
  const glyph = baseGlyphForAction(action, direction, lynkLabel, dedicatedUnlock)
  const dir = themeDay ? 'common/day-icons/' : 'common/images/'
  return dir + glyph + '.png'
}

export function resolveConfirmIcon(action, direction, lynkLabel, dedicatedUnlock, themeDay) {
  const glyph = baseGlyphForAction(action, direction, lynkLabel, dedicatedUnlock)
  if (glyph === 'window_open' || glyph === 'window_vent') {
    return 'common/confirm-icons/' + (themeDay ? 'day/' : 'night/') + glyph + '.png'
  }
  return (themeDay ? 'common/day-icons/' : 'common/images/') + glyph + '.png'
}

export function resolveMotionDot(motion, themeDay) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (/未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/.test(value)) {
    return themeDay ? '#9f4a13' : '#ffb16a'
  }
  if ((!/未充电|未插枪|已充满|充电完成|充电结束|补能完成/.test(value) || /正在充电|充电中|快充中|慢充中|超充中|充电剩余/.test(value)) && /正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(value)) {
    return themeDay ? '#683bbc' : '#c7a7ff'
  }
  if (/已驻车|^驻车$|驻车|已停车|^停车$|停止行驶|停驶|已锁/.test(value)) {
    return themeDay ? '#17648f' : '#53b9f5'
  }
  if (/行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$/.test(value)) {
    return themeDay ? '#176e63' : '#55d8c8'
  }
  return themeDay ? '#667787' : '#8999a6'
}

export function groupSlotRows(slots) {
  const list = Array.isArray(slots) ? slots : []
  if (list.length === 0) return []
  const columns = (list.length === 3 || list.length === 5) ? 3 : 2
  const rows = []
  for (let i = 0; i < list.length; i += columns) {
    const slice = list.slice(i, i + columns)
    rows.push({
      id: 'row_' + String(i),
      rowIndex: rows.length,
      isLower: rows.length > 0,
      isSingleRow: list.length <= columns,
      isTrio: slice.length === 3,
      isSingleTile: slice.length === 1,
      tiles: slice
    })
  }
  return rows
}
