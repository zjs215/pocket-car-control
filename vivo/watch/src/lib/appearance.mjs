// Pure ES2015 visual & theme helpers aligned with band/src/common/{theme,action-icons,motion-dot}.js.

export const DEFAULT_CAR_IMAGE = '/common/images/default-car.png'
export const ROUND_CAR_DIR = '/common/round-car/'

export const THEME_SCENES = [
  ['classic', '经典'],
  ['sky', '蓝天与星空'],
  ['ridge', '山脊营地'],
  ['city', '城市天际线'],
  ['coast', '海岸灯塔'],
  ['alpine', '雪山映湖']
]

export const THEME_IDS = THEME_SCENES.map(function (item) { return item[0] })
export const THEME_NAMES = THEME_SCENES.map(function (item) { return item[1] })

export const CLASSIC_THEME = {
  themeId: 'classic',
  mode: 'schedule',
  variant: 'night',
  dayStartMinute: 360,
  nightStartMinute: 1080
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
  '窗微开': 'window_vent',
  '关窗': 'window_open',
  '后备箱': 'trunk',
  '寻车': 'find',
  '快升温': 'heat',
  '快降温': 'cool',
  '发动机': 'lynk-engine',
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
    nightStartMinute: nightStartMinute
  }
}

export function resolveThemeVariant(config, nowDate) {
  const active = config || CLASSIC_THEME
  if (active.themeId === 'classic') return 'night'
  if (active.mode === 'fixed') return active.variant === 'day' ? 'day' : 'night'
  const date = nowDate instanceof Date ? nowDate : new Date()
  const currentMinute = date.getHours() * 60 + date.getMinutes()
  const elapsed = (currentMinute - active.dayStartMinute + MINUTES_PER_DAY) % MINUTES_PER_DAY
  const duration = (active.nightStartMinute - active.dayStartMinute + MINUTES_PER_DAY) % MINUTES_PER_DAY
  return elapsed < duration ? 'day' : 'night'
}

export function resolveThemeArt(config, variant, isRound) {
  const active = config || CLASSIC_THEME
  if (!active.themeId || active.themeId === 'classic' || THEME_IDS.indexOf(active.themeId) <= 0) {
    return ''
  }
  const folder = isRound ? 'square' : 'rect'
  const suffix = variant === 'day' ? 'day' : 'night'
  return '/common/themes/' + folder + '/' + active.themeId + '-' + suffix + '.jpg'
}

export function describeThemeSummary(followPhone, activeConfig, variant) {
  const cfg = activeConfig || CLASSIC_THEME
  const sceneName = themeNameById(cfg.themeId)
  if (cfg.themeId === 'classic') {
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
    const map = { li_remote: 'lynk-engine', li_frunk: 'trunk', li_wheel: 'heat' }
    return map[action] || 'window_open'
  }
  return KNOWN_GLYPHS.indexOf(action) !== -1 ? action : 'settings'
}

export function resolveActionIcon(action, direction, lynkLabel, dedicatedUnlock, themeDay) {
  const glyph = baseGlyphForAction(action, direction, lynkLabel, dedicatedUnlock)
  const dir = themeDay ? '/common/day-icons/' : '/common/images/'
  return dir + glyph + '.png'
}

export function resolveConfirmIcon(action, direction, lynkLabel, dedicatedUnlock, themeDay) {
  const glyph = baseGlyphForAction(action, direction, lynkLabel, dedicatedUnlock)
  if (glyph === 'window_open' || glyph === 'window_vent') {
    return '/common/confirm-icons/' + (themeDay ? 'day/' : 'night/') + glyph + '.png'
  }
  return (themeDay ? '/common/day-icons/' : '/common/images/') + glyph + '.png'
}

export function resolveMotionDot(motion, themeDay) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (/未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/.test(value)) {
    return themeDay ? '#9f4a13' : '#ffb16a'
  }
  if (/正在充电|充电中|^充电$/.test(value)) {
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

export function resolveRoundCarImage(vehicleName, brand) {
  const name = typeof vehicleName === 'string' ? vehicleName.toUpperCase() : ''
  if (/MPV|^极氪\s*(009|MIX)|\b(009|MIX|MEGA|X9|D9)\b|翼真|高山|梦想家/.test(name)) {
    return ROUND_CAR_DIR + 'mpv.png'
  }
  if (/轿跑|跑车|COUPE|\b(001|001FR|SU7\s*ULTRA|MG7|Z9\s*GT|U9|SSR)\b|哪吒GT/.test(name)) {
    return ROUND_CAR_DIR + 'sport.png'
  }
  if (/轿车|星耀|星瑞|帝豪|缤瑞|博瑞|\b(E8|L6|007|007GT|Z10|SU7|P7|S03|L07|ET5|ET7)\b/.test(name)) {
    return ROUND_CAR_DIR + 'sedan.png'
  }
  if (/SUV|星舰|星越|博越|缤越|豪越|\b(E5|L7|L8|L9|7X|9X|Z20|YU7|G6|G9|S05|S07|S09|ES6|ES8|L60)\b/.test(name)
      || (brand === 'LYNKCO' && /\b(01|05|06|08|09)\b/.test(name))) {
    return ROUND_CAR_DIR + 'suv.png'
  }
  return ROUND_CAR_DIR + 'neutral.png'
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
