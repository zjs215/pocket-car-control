// Pure ES2015 circular watchface outer-ring & orbital-dock spec resolver for Xiaomi Vela (Standard + Lite Round).
// Keeps non-round screens untouched and degrades 18-segment ticks_360 to a 1-node smooth 360-deg arc on Lite Round.

const OUTER_RING_STYLES = ['none', 'arc_270', 'dual_split', 'ticks_360']
const ROUND_LAYOUTS = ['classic_stack', 'cockpit_card', 'chrono_numeral', 'orbital_dock']
const TOTAL_RING_TICKS = 18

function clampPct(val) {
  if (typeof val !== 'number' || !isFinite(val)) return 0
  return Math.max(0, Math.min(100, Math.round(val)))
}

export function isChargingMotionText(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (!value) return false
  const cleaned = value.replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, '')
  return /正在充电|充电中|^充电$|充电\s*·|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(cleaned)
}

export function createDisabledOuterRingSpec() {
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
    totalSegments: TOTAL_RING_TICKS,
    ticks: []
  }
}

export function resolveVelaOuterRingSpec(options) {
  const opts = options || {}
  const disabled = createDisabledOuterRingSpec()
  const dial = opts.dial
  if (!opts.isRound || !dial || typeof dial !== 'object') {
    return disabled
  }

  const rawStyle = typeof dial.ring === 'string' ? dial.ring.trim().toLowerCase() : 'none'
  const style = OUTER_RING_STYLES.indexOf(rawStyle) !== -1 ? rawStyle : 'none'
  const rawLayout = typeof dial.roundLayout === 'string' ? dial.roundLayout.trim().toLowerCase() : 'classic_stack'
  const roundLayout = ROUND_LAYOUTS.indexOf(rawLayout) !== -1 ? rawLayout : 'classic_stack'

  if (style === 'none' && roundLayout === 'classic_stack') {
    return disabled
  }

  const lite = !!opts.lite
  const themeDay = !lite && !!opts.themeDay
  const twoWheel = opts.vehicleType === 'two_wheel'
  const cachedRing = opts.cachedRing || null

  let hasTelemetry = false
  let channel = 'ev'
  let primaryPct = 0
  let secondaryPct = -1
  let state = 'normal'
  let primaryLow = false
  let secondaryLow = false
  let primaryEstimated = false
  let secondaryEstimated = false

  if (typeof dial.ringPct === 'number' && isFinite(dial.ringPct)) {
    hasTelemetry = true
    const rawCh = typeof dial.ringCh === 'string' ? dial.ringCh.trim().toLowerCase() : 'ev'
    channel = twoWheel ? 'ev' : ((rawCh === 'fuel' || rawCh === 'dual') ? rawCh : 'ev')
    primaryPct = clampPct(dial.ringPct)
    primaryEstimated = dial.ringEst === true
    if (!twoWheel && channel === 'dual' && typeof dial.ringSubPct === 'number' && isFinite(dial.ringSubPct) && dial.ringSubPct >= 0) {
      secondaryPct = clampPct(dial.ringSubPct)
      secondaryEstimated = dial.ringSubEst === true
    } else if (channel === 'dual') {
      channel = 'ev'
    }
    const rawSt = typeof dial.ringState === 'string' ? dial.ringState.trim().toLowerCase() : 'normal'
    state = (rawSt === 'charging' || rawSt === 'low') ? rawSt : 'normal'
    primaryLow = dial.ringLow === true || state === 'low' || primaryPct < (channel === 'fuel' ? 15 : 20)
    secondaryLow = channel === 'dual' && (dial.ringSubLow === true || (secondaryPct >= 0 && secondaryPct < 15))
  } else {
    let evPct = (typeof opts.electricPercent === 'number' && isFinite(opts.electricPercent))
      ? clampPct(opts.electricPercent)
      : ((typeof opts.electricBarPercent === 'number' && isFinite(opts.electricBarPercent)) ? clampPct(opts.electricBarPercent) : null)
    let fuelPct = (!twoWheel && typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent))
      ? clampPct(opts.fuelPercent)
      : ((!twoWheel && typeof opts.fuelBarPercent === 'number' && isFinite(opts.fuelBarPercent)) ? clampPct(opts.fuelBarPercent) : null)
    if (evPct === null && fuelPct === null && opts.totalUnit === '%' && /^\d+$/.test(String(opts.total || ''))) {
      evPct = clampPct(Number(opts.total))
    }
    if (evPct !== null || fuelPct !== null) {
      hasTelemetry = true
      const charging = isChargingMotionText(opts.motion)
      const wantsDual = !twoWheel && (style === 'dual_split' || dial.ringMetric === 'dual_energy') && evPct !== null && fuelPct !== null
      if (wantsDual) {
        channel = 'dual'
        primaryPct = evPct
        secondaryPct = fuelPct
        primaryLow = evPct < 20
        secondaryLow = fuelPct < 15
        state = charging ? 'charging' : ((primaryLow && secondaryLow) ? 'low' : 'normal')
      } else if (!twoWheel && (dial.ringMetric === 'fuel_pct' || evPct === null) && fuelPct !== null) {
        channel = 'fuel'
        primaryPct = fuelPct
        primaryLow = fuelPct < 15
        state = charging ? 'charging' : (primaryLow ? 'low' : 'normal')
      } else {
        channel = 'ev'
        primaryPct = evPct !== null ? evPct : fuelPct
        primaryLow = primaryPct < 20
        state = charging ? 'charging' : (primaryLow ? 'low' : 'normal')
      }
    } else if (cachedRing && cachedRing.hasTelemetry) {
      hasTelemetry = true
      channel = twoWheel ? 'ev' : cachedRing.channel
      primaryPct = clampPct(cachedRing.primaryPct)
      secondaryPct = (!twoWheel && cachedRing.secondaryPct >= 0) ? clampPct(cachedRing.secondaryPct) : -1
      if (!twoWheel && style === 'dual_split' && secondaryPct >= 0) {
        channel = 'dual'
      } else if (channel === 'dual' && style !== 'dual_split' && dial.ringMetric !== 'dual_energy') {
        channel = 'ev'
        secondaryPct = -1
      }
      state = cachedRing.state
      primaryLow = cachedRing.primaryLow
      secondaryLow = channel === 'dual' && cachedRing.secondaryLow
    }
  }

  const charging = state === 'charging'
  let primaryColor
  if (charging) {
    primaryColor = themeDay ? '#059669' : '#10b981'
  } else if (primaryLow || state === 'low') {
    primaryColor = primaryPct <= 8 ? '#f97066' : '#f59e0b'
  } else if (channel === 'fuel') {
    primaryColor = themeDay ? '#2563eb' : '#60a5fa'
  } else {
    primaryColor = themeDay ? '#0d9488' : '#34d399'
  }

  let secondaryColor
  if (charging) {
    secondaryColor = themeDay ? '#0284c7' : '#38bdf8'
  } else if (secondaryLow) {
    secondaryColor = '#f59e0b'
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryColor = themeDay ? '#2563eb' : '#60a5fa'
  } else {
    secondaryColor = primaryColor
  }

  const trackColor = themeDay ? '#c6d5e6' : '#223349'
  const enabled = style !== 'none'
  const renderStyle = !enabled
    ? 'none'
    : ((lite && style === 'ticks_360') ? 'arc_360_lite' : style)
  const secondaryRenderPct = (channel === 'dual' && secondaryPct >= 0) ? secondaryPct : primaryPct

  if (typeof dial.ringPct !== 'number' || !isFinite(dial.ringPct)) {
    const hasExactFuel = !twoWheel && typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent)
    const hasExactEv = (typeof opts.electricPercent === 'number' && isFinite(opts.electricPercent))
      || (!hasExactFuel && opts.totalUnit === '%' && /^\d+$/.test(String(opts.total || '')))
    if (hasExactEv || hasExactFuel || typeof opts.electricBarPercent === 'number' || typeof opts.fuelBarPercent === 'number') {
      if (channel === 'dual') {
        primaryEstimated = !hasExactEv
        secondaryEstimated = !hasExactFuel
      } else if (channel === 'fuel') {
        primaryEstimated = !hasExactFuel
      } else {
        primaryEstimated = !hasExactEv && !hasExactFuel
      }
    } else if (cachedRing && cachedRing.hasTelemetry) {
      primaryEstimated = cachedRing.primaryEstimated === true
      secondaryEstimated = channel === 'dual' && cachedRing.secondaryEstimated === true
    }
  }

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
    ? (themeDay ? '#365068' : '#b8cde0')
    : primaryColor

  const activeSegments = !enabled || primaryPct <= 0
    ? 0
    : Math.max(1, Math.round(TOTAL_RING_TICKS * (primaryPct / 100)))

  const ticks = []
  if (enabled && renderStyle === 'ticks_360') {
    for (let i = 0; i < TOTAL_RING_TICKS; i++) {
      ticks.push({
        id: 'tick_' + i,
        tickClass: 'round-ring-tick ring-tick-' + i,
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
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    primaryEstimated: primaryEstimated,
    secondaryEstimated: secondaryEstimated,
    badgeText: badgeText,
    badgeColor: badgeColor,
    activeSegments: activeSegments,
    totalSegments: TOTAL_RING_TICKS,
    ticks: ticks
  }
}

export function buildVelaOrbitalSlots(singleControlRows) {
  const rows = Array.isArray(singleControlRows) ? singleControlRows : []
  const flat = []
  for (let r = 0; r < rows.length; r++) {
    const tiles = rows[r] && Array.isArray(rows[r].tiles) ? rows[r].tiles : []
    for (let t = 0; t < tiles.length && flat.length < 4; t++) {
      if (tiles[t] && tiles[t].id) flat.push(tiles[t])
    }
  }
  const count = flat.length
  const out = []
  for (let i = 0; i < count; i++) {
    const tile = flat[i]
    let posClass = ' round-orb-center'
    if (count >= 3) {
      posClass = (i === 0 || i === count - 1) ? ' round-orb-outer' : ' round-orb-inner'
    }
    out.push({
      id: tile.id,
      icon: tile.icon,
      displayLabel: tile.displayLabel,
      displayHint: tile.displayHint,
      watchCellStateStyle: tile.watchCellStateStyle || '',
      watchOrbIconStyle: tile.watchOrbIconStyle || '',
      labelToneStyle: tile.labelToneStyle || '',
      isActive: !!tile.isActive,
      isLoading: !!tile.isLoading,
      orbPosClass: posClass
    })
  }
  return out
}
