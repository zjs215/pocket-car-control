// Pure ES2015 visual & theme helpers for Zepp OS watches (round 480px & square 390px),
// aligned with pocket-car-control's 6 built-in wearable scenes and action icon conventions.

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
  nightStartMinute: 1080
}

const MINUTES_PER_DAY = 1440

const SCENE_PALETTES = {
  classic: {
    night: {
      bg: 0x0b121c,
      heroBg: 0x131f2f,
      cardBg: 0x162436,
      cardPress: 0x20344d,
      cardActive: 0x163c59,
      cardDisabled: 0x101926,
      overlayBg: 0x0e1724,
      ink: 0xf2f7fc,
      muted: 0x8fa3b8,
      accent: 0x4db6f7,
      success: 0x4cd6a8,
      warning: 0xffb16a,
      danger: 0xef5f67
    },
    day: {
      bg: 0x0b121c,
      heroBg: 0x131f2f,
      cardBg: 0x162436,
      cardPress: 0x20344d,
      cardActive: 0x163c59,
      cardDisabled: 0x101926,
      overlayBg: 0x0e1724,
      ink: 0xf2f7fc,
      muted: 0x8fa3b8,
      accent: 0x4db6f7,
      success: 0x4cd6a8,
      warning: 0xffb16a,
      danger: 0xef5f67
    }
  },
  sky: {
    night: {
      bg: 0x091326,
      heroBg: 0x112240,
      cardBg: 0x15294b,
      cardPress: 0x1f3a68,
      cardActive: 0x1b4578,
      cardDisabled: 0x0d1930,
      overlayBg: 0x0c182e,
      ink: 0xf3f8ff,
      muted: 0x94acd0,
      accent: 0x62b8ff,
      success: 0x52dbb2,
      warning: 0xffb670,
      danger: 0xf0656d
    },
    day: {
      bg: 0xe7f1fb,
      heroBg: 0xd3e6f8,
      cardBg: 0xd9eaf9,
      cardPress: 0xc2dcf4,
      cardActive: 0xb5d7f8,
      cardDisabled: 0xdfe9f3,
      overlayBg: 0xedf4fc,
      ink: 0x10253b,
      muted: 0x4f6b88,
      accent: 0x1674c4,
      success: 0x168562,
      warning: 0xb05a17,
      danger: 0xcf3d47
    }
  },
  ridge: {
    night: {
      bg: 0x0d1715,
      heroBg: 0x152622,
      cardBg: 0x192d28,
      cardPress: 0x244039,
      cardActive: 0x1f4b40,
      cardDisabled: 0x111e1b,
      overlayBg: 0x101c19,
      ink: 0xf1f8f5,
      muted: 0x8fb0a6,
      accent: 0x52cfa8,
      success: 0x55d8b0,
      warning: 0xffb46e,
      danger: 0xee6464
    },
    day: {
      bg: 0xe9f2ee,
      heroBg: 0xd6e8e0,
      cardBg: 0xdbece4,
      cardPress: 0xc5dfd3,
      cardActive: 0xb8dfd0,
      cardDisabled: 0xe1ebe6,
      overlayBg: 0xf0f6f3,
      ink: 0x132922,
      muted: 0x4f6e64,
      accent: 0x187d5f,
      success: 0x17825f,
      warning: 0xa85819,
      danger: 0xc93f45
    }
  },
  city: {
    night: {
      bg: 0x111320,
      heroBg: 0x1a1e33,
      cardBg: 0x1f243d,
      cardPress: 0x2c3354,
      cardActive: 0x2a3766,
      cardDisabled: 0x151829,
      overlayBg: 0x141728,
      ink: 0xf4f5fc,
      muted: 0x9aa0bf,
      accent: 0x7c97ff,
      success: 0x53d6ad,
      warning: 0xffb570,
      danger: 0xf06572
    },
    day: {
      bg: 0xecedfa,
      heroBg: 0xdbe0f7,
      cardBg: 0xe0e4f8,
      cardPress: 0xcbd1f0,
      cardActive: 0xc1caf5,
      cardDisabled: 0xe3e5f2,
      overlayBg: 0xf2f3fc,
      ink: 0x181d38,
      muted: 0x596085,
      accent: 0x3b55c9,
      success: 0x198261,
      warning: 0xad5818,
      danger: 0xcc3e4b
    }
  },
  coast: {
    night: {
      bg: 0x091720,
      heroBg: 0x102736,
      cardBg: 0x143042,
      cardPress: 0x1d435c,
      cardActive: 0x184f6b,
      cardDisabled: 0x0d1e2a,
      overlayBg: 0x0c1d28,
      ink: 0xf0f8fc,
      muted: 0x8db0c2,
      accent: 0x45c8e8,
      success: 0x4dd6b0,
      warning: 0xffb36b,
      danger: 0xef6268
    },
    day: {
      bg: 0xe6f4f7,
      heroBg: 0xd1eaef,
      cardBg: 0xd7eef2,
      cardPress: 0xbfdfe6,
      cardActive: 0xb1dfea,
      cardDisabled: 0xdeecef,
      overlayBg: 0xedf7f9,
      ink: 0x102833,
      muted: 0x4c6e7d,
      accent: 0x127b99,
      success: 0x168364,
      warning: 0xab5917,
      danger: 0xcb3e46
    }
  },
  alpine: {
    night: {
      bg: 0x0c1420,
      heroBg: 0x142336,
      cardBg: 0x192b42,
      cardPress: 0x243d5c,
      cardActive: 0x1f486e,
      cardDisabled: 0x101b2b,
      overlayBg: 0x0f1a29,
      ink: 0xf2f7fc,
      muted: 0x92a8bf,
      accent: 0x66c2ff,
      success: 0x52d9b0,
      warning: 0xffb56e,
      danger: 0xef636b
    },
    day: {
      bg: 0xeaf1f7,
      heroBg: 0xd8e5f1,
      cardBg: 0xdde9f4,
      cardPress: 0xc8daea,
      cardActive: 0xbad4ed,
      cardDisabled: 0xe2eaf1,
      overlayBg: 0xf1f6fa,
      ink: 0x132436,
      muted: 0x526980,
      accent: 0x1c6fb8,
      success: 0x178361,
      warning: 0xac5918,
      danger: 0xcc3e47
    }
  }
}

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

export function resolveThemePalette(config, variant) {
  const active = config || CLASSIC_THEME
  const scene = SCENE_PALETTES[active.themeId] || SCENE_PALETTES.classic
  const isDay = active.themeId !== 'classic' && variant === 'day'
  return isDay ? scene.day : scene.night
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
  const dir = themeDay ? 'day-icons/' : 'icons/'
  return dir + glyph + '.png'
}

export function resolveMotionDotColor(motion, themeDay) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (/未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/.test(value)) {
    return themeDay ? 0x9f4a13 : 0xffb16a
  }
  if ((!/未充电|未插枪|已充满|充电完成|充电结束|补能完成/.test(value) || /正在充电|充电中|快充中|慢充中|超充中|充电剩余/.test(value)) && /正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(value)) {
    return themeDay ? 0x683bbc : 0xc7a7ff
  }
  if (/已驻车|^驻车$|驻车|已停车|^停车$|停止行驶|停驶|已锁/.test(value)) {
    return themeDay ? 0x17648f : 0x53b9f5
  }
  if (/行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$/.test(value)) {
    return themeDay ? 0x176e63 : 0x55d8c8
  }
  return themeDay ? 0x667787 : 0x8999a6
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

const OUTER_RING_STYLES = ['none', 'arc_270', 'dual_split', 'ticks_360']
const ROUND_LAYOUTS = ['classic_stack', 'cockpit_card', 'chrono_numeral', 'orbital_dock']
const TOTAL_ZEPP_TICKS = 18

function clampPct(val) {
  if (typeof val !== 'number' || !isFinite(val)) return 0
  return Math.max(0, Math.min(100, Math.round(val)))
}

function isChargingText(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (!value) return false
  const cleaned = value.replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, '')
  return /正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(cleaned)
}

export function resolveCircularOuterRingSpec(isRound, dialConfig, viewState, cachedRing, themeDay) {
  const disabled = {
    enabled: false,
    hasTelemetry: false,
    style: 'none',
    roundLayout: 'classic_stack',
    channel: 'ev',
    primaryPct: 0,
    secondaryPct: -1,
    state: 'normal',
    primaryLow: false,
    secondaryLow: false,
    primaryColor: 0,
    secondaryColor: 0,
    trackColor: 0,
    badgeText: '',
    activeSegments: 0,
    totalSegments: TOTAL_ZEPP_TICKS
  }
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
    // Fallback for live config push (where dial omits ringPct): inspect viewState energyItems / hero / cachedRing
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
      if (!twoWheel && style === 'dual_split' && secondaryPct >= 0) channel = 'dual'
      else if (channel === 'dual' && style !== 'dual_split' && dialConfig.ringMetric !== 'dual_energy') {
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
    primaryColor = themeDay ? 0x059669 : 0x10b981
  } else if (primaryLow || state === 'low') {
    primaryColor = primaryPct <= 8 ? 0xf97066 : 0xf59e0b
  } else if (channel === 'fuel') {
    primaryColor = themeDay ? 0x2563eb : 0x60a5fa
  } else {
    primaryColor = themeDay ? 0x0d9488 : 0x34d399
  }

  let secondaryColor
  if (charging) {
    secondaryColor = themeDay ? 0x0284c7 : 0x38bdf8
  } else if (secondaryLow) {
    secondaryColor = 0xf59e0b
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryColor = themeDay ? 0x2563eb : 0x60a5fa
  } else {
    secondaryColor = primaryColor
  }

  const trackColor = themeDay ? 0xc6d5e6 : 0x223349
  const enabled = style !== 'none'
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

  const activeSegments = !enabled || primaryPct <= 0
    ? 0
    : Math.max(1, Math.round(TOTAL_ZEPP_TICKS * (primaryPct / 100)))

  return {
    enabled: enabled,
    hasTelemetry: hasTelemetry,
    style: style,
    roundLayout: roundLayout,
    channel: channel,
    primaryPct: primaryPct,
    secondaryPct: secondaryPct,
    state: state,
    primaryLow: primaryLow,
    secondaryLow: secondaryLow,
    primaryEstimated: primaryEstimated,
    secondaryEstimated: secondaryEstimated,
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    badgeText: badgeText,
    activeSegments: activeSegments,
    totalSegments: TOTAL_ZEPP_TICKS
  }
}

export function computeOrbitalButtonCenters(screenW, screenH, count) {
  const n = Math.max(0, Math.min(4, Math.floor(count || 0)))
  if (n === 0) return []
  const size = Math.min(screenW || 480, screenH || 480)
  const cx = (screenW || 480) / 2
  const cy = (screenH || 480) / 2
  const scale = size / 480
  const orbitR = Math.round(146 * scale)
  const diameter = Math.round((n >= 4 ? 82 : 88) * scale)
  const angles = n === 1
    ? [90]
    : (n === 2 ? [116, 64] : (n === 3 ? [130, 90, 50] : [142, 107, 73, 38]))
  const out = []
  for (let i = 0; i < n; i++) {
    const rad = angles[i] * Math.PI / 180
    out.push({
      cx: Math.round(cx + Math.cos(rad) * orbitR),
      cy: Math.round(cy + Math.sin(rad) * orbitR - Math.round(22 * scale)),
      diameter: diameter
    })
  }
  return out
}

const SQUARE_STYLES = ['none', 'squircle_halo', 'dual_rail']
const SQUARE_LAYOUTS = ['classic', 'bento_2x2', 'hud_dock']

export function resolveSquareWatchDialSpec(isRound, dialConfig, viewState, cachedSpec, themeDay) {
  const disabled = {
    enabled: false,
    perimeterEnabled: false,
    hasTelemetry: false,
    sqStyle: 'none',
    sqLayout: 'classic',
    channel: 'ev',
    primaryPct: 0,
    secondaryPct: -1,
    secondaryRenderPct: 0,
    state: 'normal',
    primaryLow: false,
    secondaryLow: false,
    primaryColor: 0,
    secondaryColor: 0,
    trackColor: 0,
    badgeText: ''
  }
  if (isRound || !dialConfig || typeof dialConfig !== 'object') {
    return disabled
  }
  const rawStyle = typeof dialConfig.sqStyle === 'string' ? dialConfig.sqStyle.trim().toLowerCase() : 'none'
  const sqStyle = SQUARE_STYLES.indexOf(rawStyle) !== -1 ? rawStyle : 'none'
  const rawLayout = typeof dialConfig.sqLayout === 'string' ? dialConfig.sqLayout.trim().toLowerCase() : 'classic'
  const sqLayout = SQUARE_LAYOUTS.indexOf(rawLayout) !== -1 ? rawLayout : 'classic'
  const perimeterEnabled = sqStyle !== 'none'
  const enabled = perimeterEnabled || sqLayout !== 'classic'
  if (!enabled) {
    return disabled
  }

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
      if (!twoWheel && perimeterEnabled && !explicitSingle && secondaryPct >= 0) channel = 'dual'
      else if (channel === 'dual' && explicitSingle) {
        channel = rawMetric === 'fuel_pct' ? 'fuel' : 'ev'
        secondaryPct = -1
      }
      state = cachedSpec.state
      primaryLow = cachedSpec.primaryLow
      secondaryLow = channel === 'dual' && cachedSpec.secondaryLow
    }
  }

  const charging = state === 'charging'
  let primaryColor
  if (charging) {
    primaryColor = themeDay ? 0x059669 : 0x10b981
  } else if (primaryLow || state === 'low') {
    primaryColor = primaryPct <= 8 ? 0xf97066 : 0xf59e0b
  } else if (channel === 'fuel') {
    primaryColor = themeDay ? 0x2563eb : 0x60a5fa
  } else {
    primaryColor = themeDay ? 0x0d9488 : 0x34d399
  }

  let secondaryColor
  if (charging) {
    secondaryColor = themeDay ? 0x0284c7 : 0x38bdf8
  } else if (secondaryLow) {
    secondaryColor = 0xf59e0b
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryColor = themeDay ? 0x2563eb : 0x60a5fa
  } else {
    secondaryColor = primaryColor
  }

  const trackColor = themeDay ? 0xc6d5e6 : 0x223349
  const secondaryRenderPct = (channel === 'dual' && secondaryPct >= 0) ? secondaryPct : primaryPct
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
  let badgeText = ''
  if (perimeterEnabled && hasTelemetry && sqLayout !== 'hud_dock') {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    if (perimeterEnabled && channel === 'dual' && secondaryPct >= 0) {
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

  return {
    enabled: enabled,
    perimeterEnabled: perimeterEnabled,
    hasTelemetry: hasTelemetry,
    sqStyle: sqStyle,
    sqLayout: sqLayout,
    channel: channel,
    primaryPct: primaryPct,
    secondaryPct: secondaryPct,
    secondaryRenderPct: secondaryRenderPct,
    state: state,
    primaryLow: primaryLow,
    secondaryLow: secondaryLow,
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    badgeText: badgeText
  }
}
