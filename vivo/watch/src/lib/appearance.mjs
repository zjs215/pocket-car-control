// Pure ES2015 visual & theme helpers aligned with band/src/common/{theme,action-icons,motion-dot,circular-ring}.js.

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

const OUTER_RING_STYLES = ['none', 'arc_270', 'dual_split', 'ticks_360']
const ROUND_LAYOUTS = ['classic_stack', 'cockpit_card', 'chrono_numeral', 'orbital_dock']
const TOTAL_BLUEOS_TICKS = 18

function validMinute(value) {
  return typeof value === 'number' && isFinite(value) && Math.floor(value) === value && value >= 0 && value < MINUTES_PER_DAY
}

function clampPct(val) {
  if (typeof val !== 'number' || !isFinite(val)) return 0
  return Math.max(0, Math.min(100, Math.round(val)))
}

function isChargingText(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (!value) return false
  const cleaned = value.replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, '')
  return /正在充电|充电中|^充电$|充电\s*·|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(cleaned)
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
    if (action === 'li_left' && typeof lynkLabel === 'string' && /闪灯|双闪|鸣笛|喇叭|寻车|位置/.test(lynkLabel)) {
      return 'find'
    }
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
  if ((!/未充电|未插枪|已充满|充电完成|充电结束|补能完成/.test(value) || /正在充电|充电中|快充中|慢充中|超充中|充电剩余/.test(value)) && /正在充电|充电中|^充电$|充电\s*·|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(value)) {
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

export function createDisabledCircularOuterRingSpec() {
  return {
    enabled: false,
    hasTelemetry: false,
    style: 'none',
    renderStyle: 'none',
    roundLayout: 'classic_stack',
    channel: 'ev',
    primaryPct: 0,
    secondaryPct: -1,
    secondaryRenderPct: 0,
    state: 'normal',
    primaryLow: false,
    secondaryLow: false,
    primaryColor: '#34d399',
    secondaryColor: '#60a5fa',
    trackColor: '#223349',
    badgeText: '',
    badgeColor: '#34d399',
    activeSegments: 0,
    totalSegments: TOTAL_BLUEOS_TICKS,
    ticks: []
  }
}

export function resolveCircularOuterRingSpec(isRound, isLite, dialConfig, viewState, cachedRing, themeDay) {
  const disabled = createDisabledCircularOuterRingSpec()
  if (!isRound || !dialConfig || typeof dialConfig !== 'object') {
    return disabled
  }
  const rawStyle = typeof dialConfig.ring === 'string' ? dialConfig.ring.trim().toLowerCase() : 'none'
  const style = OUTER_RING_STYLES.indexOf(rawStyle) !== -1 ? rawStyle : 'none'
  const rawLayout = typeof dialConfig.roundLayout === 'string' ? dialConfig.roundLayout.trim().toLowerCase() : 'classic_stack'
  const roundLayout = ROUND_LAYOUTS.indexOf(rawLayout) !== -1 ? rawLayout : 'classic_stack'

  if (style === 'none' && roundLayout === 'classic_stack') {
    return disabled
  }

  const lite = !!isLite
  const effectiveDay = !lite && !!themeDay
  const twoWheel = !!(viewState && viewState.vehicleType === 'two_wheel')
  let hasTelemetry = false
  let channel = 'ev'
  let primaryPct = 0
  let secondaryPct = -1
  let state = 'normal'
  let primaryLow = false
  let secondaryLow = false
  let primaryEstimated = false
  let secondaryEstimated = false

  if (typeof dialConfig.ringPct === 'number' && isFinite(dialConfig.ringPct)) {
    hasTelemetry = true
    const rawCh = typeof dialConfig.ringCh === 'string' ? dialConfig.ringCh.trim().toLowerCase() : 'ev'
    channel = twoWheel ? 'ev' : ((rawCh === 'fuel' || rawCh === 'dual') ? rawCh : 'ev')
    primaryPct = clampPct(dialConfig.ringPct)
    primaryEstimated = dialConfig.ringEst === true
    if (!twoWheel && channel === 'dual' && typeof dialConfig.ringSubPct === 'number' && isFinite(dialConfig.ringSubPct) && dialConfig.ringSubPct >= 0) {
      secondaryPct = clampPct(dialConfig.ringSubPct)
      secondaryEstimated = dialConfig.ringSubEst === true
    } else if (channel === 'dual') {
      channel = 'ev'
    }
    const rawSt = typeof dialConfig.ringState === 'string' ? dialConfig.ringState.trim().toLowerCase() : 'normal'
    state = (rawSt === 'charging' || rawSt === 'low') ? rawSt : 'normal'
    primaryLow = dialConfig.ringLow === true || state === 'low' || primaryPct < (channel === 'fuel' ? 15 : 20)
    secondaryLow = channel === 'dual' && (dialConfig.ringSubLow === true || (secondaryPct >= 0 && secondaryPct < 15))
  } else {
    let evPct = null
    let fuelPct = null
    let evEst = false
    let fuelEst = false
    const items = (viewState && Array.isArray(viewState.energyItems)) ? viewState.energyItems : []
    for (let i = 0; i < items.length; i++) {
      const it = items[i]
      if (!it || typeof it !== 'object') continue
      if (it.id === 'electric' && it.hasBar && typeof it.percent === 'number') {
        evPct = clampPct(it.percent)
        evEst = typeof it.text === 'string' && it.text.length > 0 && it.text.indexOf('%') < 0
      }
      if (!twoWheel && it.id === 'fuel' && it.hasBar && typeof it.percent === 'number') {
        fuelPct = clampPct(it.percent)
        fuelEst = typeof it.text === 'string' && it.text.length > 0 && it.text.indexOf('%') < 0
      }
    }
    if (evPct === null && fuelPct === null && viewState && viewState.heroUnit === '%' && /^\d+$/.test(String(viewState.heroValue || ''))) {
      evPct = clampPct(Number(viewState.heroValue))
    }
    if (evPct !== null || fuelPct !== null) {
      hasTelemetry = true
      const charging = isChargingText(viewState && viewState.motion)
      const wantsDual = !twoWheel && (style === 'dual_split' || dialConfig.ringMetric === 'dual_energy') && evPct !== null && fuelPct !== null
      if (wantsDual) {
        channel = 'dual'
        primaryPct = evPct
        secondaryPct = fuelPct
        primaryEstimated = evEst
        secondaryEstimated = fuelEst
        primaryLow = evPct < 20
        secondaryLow = fuelPct < 15
        state = charging ? 'charging' : ((primaryLow && secondaryLow) ? 'low' : 'normal')
      } else if (!twoWheel && (dialConfig.ringMetric === 'fuel_pct' || evPct === null) && fuelPct !== null) {
        channel = 'fuel'
        primaryPct = fuelPct
        primaryEstimated = fuelEst
        primaryLow = fuelPct < 15
        state = charging ? 'charging' : (primaryLow ? 'low' : 'normal')
      } else {
        channel = 'ev'
        primaryPct = evPct !== null ? evPct : fuelPct
        primaryEstimated = evPct !== null ? evEst : fuelEst
        primaryLow = primaryPct < 20
        state = charging ? 'charging' : (primaryLow ? 'low' : 'normal')
      }
    } else if (cachedRing && cachedRing.hasTelemetry) {
      hasTelemetry = true
      channel = twoWheel ? 'ev' : cachedRing.channel
      primaryPct = clampPct(cachedRing.primaryPct)
      secondaryPct = (!twoWheel && cachedRing.secondaryPct >= 0) ? clampPct(cachedRing.secondaryPct) : -1
      primaryEstimated = cachedRing.primaryEstimated === true
      secondaryEstimated = cachedRing.secondaryEstimated === true
      if (!twoWheel && style === 'dual_split' && secondaryPct >= 0) {
        channel = 'dual'
      } else if (channel === 'dual' && style !== 'dual_split' && dialConfig.ringMetric !== 'dual_energy') {
        channel = 'ev'
        secondaryPct = -1
        secondaryEstimated = false
      }
      state = cachedRing.state
      primaryLow = cachedRing.primaryLow
      secondaryLow = channel === 'dual' && cachedRing.secondaryLow
    }
  }

  const charging = state === 'charging'
  let primaryColor
  if (charging) {
    primaryColor = effectiveDay ? '#059669' : '#10b981'
  } else if (primaryLow || state === 'low') {
    primaryColor = primaryPct <= 8 ? '#f97066' : '#f59e0b'
  } else if (channel === 'fuel') {
    primaryColor = effectiveDay ? '#2563eb' : '#60a5fa'
  } else {
    primaryColor = effectiveDay ? '#0d9488' : '#34d399'
  }

  let secondaryColor
  if (charging) {
    secondaryColor = effectiveDay ? '#0284c7' : '#38bdf8'
  } else if (secondaryLow) {
    secondaryColor = '#f59e0b'
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryColor = effectiveDay ? '#2563eb' : '#60a5fa'
  } else {
    secondaryColor = primaryColor
  }

  const trackColor = effectiveDay ? '#c6d5e6' : '#223349'
  const enabled = style !== 'none'
  const renderStyle = !enabled
    ? 'none'
    : ((lite && style === 'ticks_360') ? 'arc_360_lite' : style)
  const secondaryRenderPct = (channel === 'dual' && secondaryPct >= 0) ? secondaryPct : primaryPct

  let badgeText = ''
  if (enabled && hasTelemetry && style !== 'ticks_360' && roundLayout !== 'orbital_dock') {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    if (style === 'dual_split' && channel === 'dual' && secondaryPct >= 0) {
      if (!primaryEstimated && !secondaryEstimated) {
        badgeText = prefix + '电' + primaryPct + '% · 油' + secondaryPct + '%'
      } else if (!primaryEstimated) {
        badgeText = prefix + '电' + primaryPct + '%'
      } else if (!secondaryEstimated) {
        badgeText = (secondaryLow ? '⚠ ' : '') + '油' + secondaryPct + '%'
      }
    } else if (!primaryEstimated) {
      if (!twoWheel && channel === 'fuel') {
        badgeText = prefix + '油' + primaryPct + '%'
      } else if (!twoWheel && style === 'dual_split') {
        badgeText = prefix + '电' + primaryPct + '%'
      } else {
        badgeText = prefix + primaryPct + '%'
      }
    }
  }
  const badgeColor = style === 'dual_split'
    ? (effectiveDay ? '#365068' : '#b8cde0')
    : primaryColor

  const activeSegments = !enabled || primaryPct <= 0
    ? 0
    : Math.max(1, Math.round(TOTAL_BLUEOS_TICKS * (primaryPct / 100)))

  const ticks = []
  if (enabled && renderStyle === 'ticks_360') {
    for (let i = 0; i < TOTAL_BLUEOS_TICKS; i++) {
      ticks.push({
        id: 'tick_' + String(i),
        tickClass: 'bezel-ring-tick ring-tick-' + String(i),
        color: i < activeSegments ? primaryColor : trackColor
      })
    }
  }

  return {
    enabled: enabled,
    hasTelemetry: hasTelemetry,
    style: style,
    renderStyle: renderStyle,
    roundLayout: roundLayout,
    channel: channel,
    primaryPct: primaryPct,
    secondaryPct: secondaryPct,
    secondaryRenderPct: secondaryRenderPct,
    state: state,
    primaryLow: primaryLow,
    secondaryLow: secondaryLow,
    primaryEstimated: primaryEstimated,
    secondaryEstimated: secondaryEstimated,
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    badgeText: badgeText,
    badgeColor: badgeColor,
    activeSegments: activeSegments,
    totalSegments: TOTAL_BLUEOS_TICKS,
    ticks: ticks
  }
}

export function buildOrbitalDockSlots(slots) {
  const list = Array.isArray(slots) ? slots.slice(0, 4) : []
  const count = list.length
  if (count === 0) return []
  const out = []
  for (let i = 0; i < count; i++) {
    const item = list[i]
    let posClass = ' round-orb-center'
    if (count >= 3) {
      posClass = (i === 0 || i === count - 1) ? ' round-orb-outer' : ' round-orb-inner'
    }
    out.push({
      id: item.id,
      label: item.label,
      hint: item.hint,
      icon: item.icon,
      ready: !!item.ready,
      active: !!item.active,
      loading: !!item.loading,
      posClass: posClass
    })
  }
  return out
}

const SQUARE_WATCH_STYLES = ['none', 'squircle_halo', 'dual_rail']
const SQUARE_WATCH_LAYOUTS = ['classic', 'bento_2x2', 'hud_dock']

function splitSquarePerimChain(pct, lengths) {
  const clamped = clampPct(pct)
  const out = []
  let total = 0
  for (let i = 0; i < lengths.length; i++) total += lengths[i]
  if (clamped <= 0 || total <= 0) {
    for (let i = 0; i < lengths.length; i++) out.push(0)
    return out
  }
  if (clamped >= 100) {
    for (let i = 0; i < lengths.length; i++) out.push(lengths[i] > 0 ? 100 : 0)
    return out
  }
  let rem = total * (clamped / 100)
  for (let i = 0; i < lengths.length; i++) {
    const segLen = lengths[i]
    if (segLen <= 0 || rem <= 0) {
      out.push(0)
    } else if (rem >= segLen) {
      out.push(100)
      rem -= segLen
    } else {
      out.push(Math.max(1, Math.min(100, Math.round((rem / segLen) * 100))))
      rem = 0
    }
  }
  return out
}

export function computeSquarePerimeterSegments(options) {
  const opts = options || {}
  const isDual = !!opts.isDual
  const primaryPct = clampPct(opts.primaryPct)
  const secondaryPct = isDual ? clampPct(opts.secondaryPct) : primaryPct
  const primaryColor = opts.primaryColor || '#34d399'
  const secondaryColor = isDual ? (opts.secondaryColor || '#60a5fa') : primaryColor
  const trackColor = opts.trackColor || '#223349'
  const primaryFillClass = opts.primaryFillClass || 'sq-fill-ev'
  const rightFillClass = isDual ? (opts.secondaryFillClass || 'sq-fill-fuel') : primaryFillClass

  const r = 54
  const halfSpan = Math.max(24, 226 - r - (isDual ? 10 : 0))
  const cornerLen = 0.5 * Math.PI * r
  const sideLen = 420

  let topLeftPct = 0
  let topRightPct = 0
  let cornerTlPct = 0
  let cornerTrPct = 0
  let cornerBrPct = 0
  let cornerBlPct = 0
  let leftEdgePct = 0
  let rightEdgePct = 0
  let bottomLeftPct = 0
  let bottomRightPct = 0

  if (isDual) {
    const l = splitSquarePerimChain(primaryPct, [halfSpan, cornerLen, sideLen, cornerLen, halfSpan])
    bottomLeftPct = l[0]
    cornerBlPct = l[1]
    leftEdgePct = l[2]
    cornerTlPct = l[3]
    topLeftPct = l[4]
    const rt = splitSquarePerimChain(secondaryPct, [halfSpan, cornerLen, sideLen, cornerLen, halfSpan])
    bottomRightPct = rt[0]
    cornerBrPct = rt[1]
    rightEdgePct = rt[2]
    cornerTrPct = rt[3]
    topRightPct = rt[4]
  } else {
    const cw = splitSquarePerimChain(primaryPct, [
      halfSpan, cornerLen, sideLen, cornerLen, halfSpan,
      halfSpan, cornerLen, sideLen, cornerLen, halfSpan
    ])
    topRightPct = cw[0]
    cornerTrPct = cw[1]
    rightEdgePct = cw[2]
    cornerBrPct = cw[3]
    bottomRightPct = cw[4]
    bottomLeftPct = cw[5]
    cornerBlPct = cw[6]
    leftEdgePct = cw[7]
    cornerTlPct = cw[8]
    topLeftPct = cw[9]
  }

  return {
    isDual: isDual,
    halfBarWidthClass: isDual ? 'sq-perim-half-dual' : 'sq-perim-half-full',
    topRightDirClass: isDual ? 'sq-perim-hbar-end' : 'sq-perim-hbar-start',
    bottomRightDirClass: isDual ? 'sq-perim-hbar-start' : 'sq-perim-hbar-end',
    rightEdgeDirClass: isDual ? 'sq-perim-vbar-up' : 'sq-perim-vbar-down',
    tlArcClass: 'sq-parc-tl',
    trArcClass: isDual ? 'sq-parc-tr-ccw' : 'sq-parc-tr-cw',
    brArcClass: isDual ? 'sq-parc-br-ccw' : 'sq-parc-br-cw',
    blArcClass: 'sq-parc-bl',
    topLeftPct: topLeftPct,
    topRightPct: topRightPct,
    cornerTlPct: cornerTlPct,
    cornerTrPct: cornerTrPct,
    cornerBrPct: cornerBrPct,
    cornerBlPct: cornerBlPct,
    leftEdgePct: leftEdgePct,
    rightEdgePct: rightEdgePct,
    bottomLeftPct: bottomLeftPct,
    bottomRightPct: bottomRightPct,
    leftColor: primaryColor,
    rightColor: secondaryColor,
    trackColor: trackColor,
    leftFillClass: primaryFillClass,
    rightFillClass: rightFillClass
  }
}

export function createDisabledSquareDialSpec() {
  return {
    enabled: false,
    perimeterEnabled: false,
    hasTelemetry: false,
    sqStyle: 'none',
    sqLayout: 'classic',
    isHalo: false,
    isDualRail: false,
    channel: 'ev',
    primaryPct: 0,
    secondaryPct: -1,
    secondaryRenderPct: 0,
    state: 'normal',
    primaryLow: false,
    secondaryLow: false,
    primaryTone: 'ev',
    secondaryTone: 'ev',
    primaryColor: '#34d399',
    secondaryColor: '#60a5fa',
    trackColor: '#223349',
    haloClass: '',
    primaryFillClass: 'sq-fill-ev',
    secondaryFillClass: 'sq-fill-ev',
    badgeText: '',
    badgeColor: '#34d399',
    badgeToneClass: 'sq-badge-ev',
    perim: computeSquarePerimeterSegments({ isDual: false, primaryPct: 0 })
  }
}

export function resolveSquareWatchDialSpec(isRound, isLite, dialConfig, viewState, cachedSpec, themeDay) {
  const disabled = createDisabledSquareDialSpec()
  if (isRound || !dialConfig || typeof dialConfig !== 'object') {
    return disabled
  }
  const rawStyle = typeof dialConfig.sqStyle === 'string' ? dialConfig.sqStyle.trim().toLowerCase() : 'none'
  const sqStyle = SQUARE_WATCH_STYLES.indexOf(rawStyle) !== -1 ? rawStyle : 'none'
  const rawLayout = typeof dialConfig.sqLayout === 'string' ? dialConfig.sqLayout.trim().toLowerCase() : 'classic'
  const sqLayout = SQUARE_WATCH_LAYOUTS.indexOf(rawLayout) !== -1 ? rawLayout : 'classic'
  const perimeterEnabled = sqStyle !== 'none'
  const enabled = perimeterEnabled || sqLayout !== 'classic'
  if (!enabled) {
    return disabled
  }

  const lite = !!isLite
  const effectiveDay = !lite && !!themeDay
  const twoWheel = !!(viewState && viewState.vehicleType === 'two_wheel')
  const isDualRail = sqStyle === 'dual_rail'

  let hasTelemetry = false
  let channel = 'ev'
  let primaryPct = 0
  let secondaryPct = -1
  let state = 'normal'
  let primaryLow = false
  let secondaryLow = false

  if (typeof dialConfig.ringPct === 'number' && isFinite(dialConfig.ringPct)) {
    hasTelemetry = true
    const rawCh = typeof dialConfig.ringCh === 'string' ? dialConfig.ringCh.trim().toLowerCase() : 'ev'
    channel = twoWheel ? 'ev' : ((rawCh === 'fuel' || rawCh === 'dual') ? rawCh : 'ev')
    primaryPct = clampPct(dialConfig.ringPct)
    if (!twoWheel && channel === 'dual' && typeof dialConfig.ringSubPct === 'number' && isFinite(dialConfig.ringSubPct) && dialConfig.ringSubPct >= 0) {
      secondaryPct = clampPct(dialConfig.ringSubPct)
    } else if (channel === 'dual') {
      channel = 'ev'
    }
    const rawSt = typeof dialConfig.ringState === 'string' ? dialConfig.ringState.trim().toLowerCase() : 'normal'
    state = (rawSt === 'charging' || rawSt === 'low') ? rawSt : 'normal'
    primaryLow = dialConfig.ringLow === true || state === 'low' || primaryPct < (channel === 'fuel' ? 15 : 20)
    secondaryLow = channel === 'dual' && (dialConfig.ringSubLow === true || (secondaryPct >= 0 && secondaryPct < 15))
  } else {
    let evPct = null
    let fuelPct = null
    const items = (viewState && Array.isArray(viewState.energyItems)) ? viewState.energyItems : []
    for (let i = 0; i < items.length; i++) {
      const it = items[i]
      if (!it || typeof it !== 'object') continue
      if (it.id === 'electric' && it.hasBar && typeof it.percent === 'number') evPct = clampPct(it.percent)
      if (!twoWheel && it.id === 'fuel' && it.hasBar && typeof it.percent === 'number') fuelPct = clampPct(it.percent)
    }
    if (evPct === null && viewState && viewState.heroUnit === '%' && /^\d+$/.test(String(viewState.heroValue || ''))) {
      evPct = clampPct(Number(viewState.heroValue))
    }
    if (evPct !== null || fuelPct !== null) {
      hasTelemetry = true
      const chargingNow = isChargingText(viewState && viewState.motion)
      const rawMetric = typeof dialConfig.ringMetric === 'string' ? dialConfig.ringMetric.trim().toLowerCase() : 'auto'
      const explicitSingle = rawMetric === 'elec_pct' || rawMetric === 'fuel_pct'
      const wantsDual = !twoWheel && !explicitSingle && (perimeterEnabled || rawMetric === 'dual_energy') && evPct !== null && fuelPct !== null
      if (wantsDual) {
        channel = 'dual'
        primaryPct = evPct
        secondaryPct = fuelPct
        primaryLow = evPct < 20
        secondaryLow = fuelPct < 15
        state = chargingNow ? 'charging' : ((primaryLow && secondaryLow) ? 'low' : 'normal')
      } else if (!twoWheel && (dialConfig.ringMetric === 'fuel_pct' || evPct === null) && fuelPct !== null) {
        channel = 'fuel'
        primaryPct = fuelPct
        primaryLow = fuelPct < 15
        state = chargingNow ? 'charging' : (primaryLow ? 'low' : 'normal')
      } else {
        channel = 'ev'
        primaryPct = evPct !== null ? evPct : fuelPct
        primaryLow = primaryPct < 20
        state = chargingNow ? 'charging' : (primaryLow ? 'low' : 'normal')
      }
    } else if (cachedSpec && cachedSpec.hasTelemetry) {
      hasTelemetry = true
      channel = twoWheel ? 'ev' : cachedSpec.channel
      primaryPct = clampPct(cachedSpec.primaryPct)
      secondaryPct = (!twoWheel && cachedSpec.secondaryPct >= 0) ? clampPct(cachedSpec.secondaryPct) : -1
      const rawMetric = typeof dialConfig.ringMetric === 'string' ? dialConfig.ringMetric.trim().toLowerCase() : 'auto'
      const explicitSingle = rawMetric === 'elec_pct' || rawMetric === 'fuel_pct'
      if (!twoWheel && perimeterEnabled && !explicitSingle && secondaryPct >= 0) {
        channel = 'dual'
      } else if (channel === 'dual' && explicitSingle) {
        channel = rawMetric === 'fuel_pct' ? 'fuel' : 'ev'
        secondaryPct = -1
      }
      state = cachedSpec.state
      primaryLow = cachedSpec.primaryLow
      secondaryLow = channel === 'dual' && cachedSpec.secondaryLow
    }
  }

  const charging = state === 'charging'
  let primaryTone
  let primaryColor
  if (charging) {
    primaryTone = 'charging'
    primaryColor = effectiveDay ? '#059669' : '#10b981'
  } else if (primaryLow || state === 'low') {
    if (primaryPct <= 8) {
      primaryTone = 'critical'
      primaryColor = '#f97066'
    } else {
      primaryTone = 'low'
      primaryColor = '#f59e0b'
    }
  } else if (channel === 'fuel') {
    primaryTone = 'fuel'
    primaryColor = effectiveDay ? '#2563eb' : '#60a5fa'
  } else {
    primaryTone = 'ev'
    primaryColor = effectiveDay ? '#0d9488' : '#34d399'
  }

  let secondaryTone
  let secondaryColor
  if (charging) {
    secondaryTone = 'charging'
    secondaryColor = effectiveDay ? '#0284c7' : '#38bdf8'
  } else if (secondaryLow) {
    secondaryTone = 'low'
    secondaryColor = '#f59e0b'
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryTone = 'fuel'
    secondaryColor = effectiveDay ? '#2563eb' : '#60a5fa'
  } else {
    secondaryTone = primaryTone === 'critical' ? 'low' : primaryTone
    secondaryColor = primaryColor
  }

  const daySuffix = effectiveDay ? '-day' : ''
  const trackColor = effectiveDay ? '#c6d5e6' : '#223349'
  const secondaryRenderPct = (channel === 'dual' && secondaryPct >= 0) ? secondaryPct : primaryPct
  const isHalo = sqStyle === 'squircle_halo'

  let sqPrimaryEst = dialConfig.ringEst === true
  let sqSecondaryEst = dialConfig.ringSubEst === true
  if (typeof dialConfig.ringPct !== 'number' || !isFinite(dialConfig.ringPct)) {
    const items = (viewState && Array.isArray(viewState.energyItems)) ? viewState.energyItems : []
    let evEst = false
    let fuelEst = false
    let sawEv = false
    let sawFuel = false
    for (let i = 0; i < items.length; i++) {
      const it = items[i]
      if (!it || typeof it !== 'object') continue
      if (it.id === 'electric' && it.hasBar) {
        sawEv = true
        evEst = typeof it.text === 'string' && it.text.length > 0 && it.text.indexOf('%') < 0
      }
      if (!twoWheel && it.id === 'fuel' && it.hasBar) {
        sawFuel = true
        fuelEst = typeof it.text === 'string' && it.text.length > 0 && it.text.indexOf('%') < 0
      }
    }
    if (sawEv || sawFuel) {
      sqPrimaryEst = channel === 'fuel' ? fuelEst : evEst
      sqSecondaryEst = fuelEst
    }
  }
  const isDualChannel = !twoWheel && channel === 'dual' && secondaryPct >= 0
  let badgeText = ''
  if (perimeterEnabled && hasTelemetry && sqLayout !== 'hud_dock') {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    if (perimeterEnabled && isDualChannel) {
      if (!sqPrimaryEst && !sqSecondaryEst) {
        badgeText = prefix + '电' + primaryPct + '% · 油' + secondaryPct + '%'
      } else if (!sqPrimaryEst) {
        badgeText = prefix + '电' + primaryPct + '%'
      } else if (!sqSecondaryEst) {
        badgeText = (secondaryLow ? '⚠ ' : '') + '油' + secondaryPct + '%'
      }
    } else if (!sqPrimaryEst) {
      badgeText = (!twoWheel && channel === 'fuel') ? (prefix + '油' + primaryPct + '%') : (prefix + primaryPct + '%')
    }
  }
  const isDualBadge = perimeterEnabled && isDualChannel
  const badgeColor = isDualBadge ? (effectiveDay ? '#365068' : '#b8cde0') : primaryColor
  const badgeToneClass = 'sq-badge-' + (isDualBadge ? 'dual' : primaryTone) + daySuffix
  const haloClass = isHalo ? (' sq-halo-frame sq-halo-' + primaryTone + daySuffix) : ''
  const primaryFillClass = 'sq-fill-' + primaryTone + daySuffix
  const secondaryFillClass = 'sq-fill-' + secondaryTone + daySuffix
  const perim = isHalo
    ? computeSquarePerimeterSegments({
      isDual: isDualChannel,
      primaryPct: primaryPct,
      secondaryPct: secondaryRenderPct,
      primaryColor: primaryColor,
      secondaryColor: secondaryColor,
      trackColor: trackColor,
      primaryFillClass: primaryFillClass,
      secondaryFillClass: secondaryFillClass
    })
    : disabled.perim

  return {
    enabled: enabled,
    perimeterEnabled: perimeterEnabled,
    hasTelemetry: hasTelemetry,
    sqStyle: sqStyle,
    sqLayout: sqLayout,
    isHalo: isHalo,
    isDualRail: isDualRail,
    channel: channel,
    primaryPct: primaryPct,
    secondaryPct: secondaryPct,
    secondaryRenderPct: secondaryRenderPct,
    state: state,
    primaryLow: primaryLow,
    secondaryLow: secondaryLow,
    primaryTone: primaryTone,
    secondaryTone: secondaryTone,
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    haloClass: haloClass,
    primaryFillClass: primaryFillClass,
    secondaryFillClass: secondaryFillClass,
    badgeText: badgeText,
    badgeColor: badgeColor,
    badgeToneClass: badgeToneClass,
    perim: perim
  }
}

export function buildSquareHudSlots(slots) {
  const list = Array.isArray(slots) ? slots.slice(0, 4) : []
  const out = []
  for (let i = 0; i < list.length; i++) {
    const item = list[i]
    if (!item || !item.id) continue
    out.push({
      id: item.id,
      label: item.label,
      hint: item.hint,
      icon: item.icon,
      ready: !!item.ready,
      active: !!item.active,
      loading: !!item.loading
    })
  }
  return out
}
