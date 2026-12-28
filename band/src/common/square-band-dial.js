// Pure ES2015 square watch ('square'), narrow-rect smart band ('rect'),
// and pill capsule smart band ('capsule') dial spec resolver for Xiaomi Vela (Standard + Lite).
// Exposes static solid-color CSS classes so Vela Lite avoids dynamic inline background-color bindings.

import { isChargingMotionText } from './circular-ring.js'

const SQUARE_STYLES = ['none', 'squircle_halo', 'dual_rail']
const SQUARE_LAYOUTS = ['classic', 'bento_2x2', 'hud_dock']
const BAND_STYLES = ['none', 'twin_rail', 'crown_arc', 'side_pillar']
const BAND_CAR_VIEWS = ['standard', 'headlight_crop', 'topdown_aero']

function clampPct(val) {
  if (typeof val !== 'number' || !isFinite(val)) return 0
  return Math.max(0, Math.min(100, Math.round(val)))
}

export function createDisabledSquareBandSpec() {
  return {
    enabled: false,
    perimeterEnabled: false,
    hasTelemetry: false,
    profile: 'square',
    sqStyle: 'none',
    sqLayout: 'classic',
    bdStyle: 'none',
    bdCar: 'standard',
    renderStyle: 'none',
    isHalo: false,
    isDualRail: false,
    isCrownArc: false,
    isSidePillar: false,
    showWatchBar: false,
    channel: 'ev',
    primaryPct: 0,
    secondaryPct: -1,
    secondaryRenderPct: 0,
    leftPct: 0,
    rightPct: 0,
    state: 'normal',
    primaryLow: false,
    secondaryLow: false,
    primaryTone: 'ev',
    secondaryTone: 'ev',
    primaryColor: '#34d399',
    secondaryColor: '#60a5fa',
    trackColor: '#223349',
    primaryFillClass: 'sb-fill-ev',
    secondaryFillClass: 'sb-fill-ev',
    haloFrameClass: '',
    watchMileageClass: '',
    prefersCropCar: false,
    scrollCarClass: '',
    watchCarClass: '',
    flatCarClass: '',
    badgeText: '',
    badgeColor: '#34d399',
    badgeToneClass: 'sb-badge-ev'
  }
}

export function resolveVelaSquareBandSpec(options) {
  const opts = options || {}
  const disabled = createDisabledSquareBandSpec()
  const profile = typeof opts.profile === 'string' ? opts.profile : ''
  if (profile !== 'square' && profile !== 'rect' && profile !== 'capsule') {
    return disabled
  }
  const dial = opts.dial
  if (!dial || typeof dial !== 'object') {
    disabled.profile = profile
    return disabled
  }

  const lite = !!opts.lite
  const isSquare = profile === 'square'
  const rawSqStyle = typeof dial.sqStyle === 'string' ? dial.sqStyle.trim().toLowerCase() : 'none'
  const validSqStyle = SQUARE_STYLES.indexOf(rawSqStyle) !== -1 ? rawSqStyle : 'none'
  const sqStyle = isSquare ? validSqStyle : 'none'
  const rawSqLayout = typeof dial.sqLayout === 'string' ? dial.sqLayout.trim().toLowerCase() : 'classic'
  const sqLayout = isSquare && SQUARE_LAYOUTS.indexOf(rawSqLayout) !== -1 ? rawSqLayout : 'classic'

  const rawBdStyle = typeof dial.bdStyle === 'string' ? dial.bdStyle.trim().toLowerCase() : 'none'
  const bdStyle = !isSquare && BAND_STYLES.indexOf(rawBdStyle) !== -1 ? rawBdStyle : 'none'
  const rawBdCar = typeof dial.bdCar === 'string' ? dial.bdCar.trim().toLowerCase() : 'standard'
  const bdCar = !isSquare && BAND_CAR_VIEWS.indexOf(rawBdCar) !== -1 ? rawBdCar : 'standard'

  // On Vela Lite, square watches map layoutProfile to 'rect'; honor sqStyle when bdStyle is unset.
  const renderStyle = isSquare
    ? sqStyle
    : ((lite && profile === 'rect' && bdStyle === 'none' && validSqStyle !== 'none') ? validSqStyle : bdStyle)
  const perimeterEnabled = renderStyle !== 'none'
  const enabled = perimeterEnabled || sqLayout !== 'classic' || bdCar !== 'standard'
  if (!enabled) {
    disabled.profile = profile
    return disabled
  }

  const themeDay = !lite && !!opts.themeDay
  const twoWheel = opts.vehicleType === 'two_wheel'
  const cached = opts.cachedSpec || null
  const wantsDualStyle = renderStyle === 'dual_rail' || renderStyle === 'twin_rail'

  let hasTelemetry = false
  let channel = 'ev'
  let primaryPct = 0
  let secondaryPct = -1
  let state = 'normal'
  let primaryLow = false
  let secondaryLow = false

  if (typeof dial.ringPct === 'number' && isFinite(dial.ringPct)) {
    hasTelemetry = true
    const rawCh = typeof dial.ringCh === 'string' ? dial.ringCh.trim().toLowerCase() : 'ev'
    channel = twoWheel ? 'ev' : ((rawCh === 'fuel' || rawCh === 'dual') ? rawCh : 'ev')
    primaryPct = clampPct(dial.ringPct)
    if (!twoWheel && channel === 'dual' && typeof dial.ringSubPct === 'number' && isFinite(dial.ringSubPct) && dial.ringSubPct >= 0) {
      secondaryPct = clampPct(dial.ringSubPct)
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
      : null
    let fuelPct = (!twoWheel && typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent))
      ? clampPct(opts.fuelPercent)
      : null
    if (evPct === null && opts.totalUnit === '%' && /^\d+$/.test(String(opts.total || ''))) {
      evPct = clampPct(Number(opts.total))
    }
    if (evPct !== null || fuelPct !== null) {
      hasTelemetry = true
      const chargingNow = isChargingMotionText(opts.motion)
      const wantsDual = !twoWheel && (wantsDualStyle || dial.ringMetric === 'dual_energy') && evPct !== null && fuelPct !== null
      if (wantsDual) {
        channel = 'dual'
        primaryPct = evPct
        secondaryPct = fuelPct
        primaryLow = evPct < 20
        secondaryLow = fuelPct < 15
        state = chargingNow ? 'charging' : ((primaryLow && secondaryLow) ? 'low' : 'normal')
      } else if (!twoWheel && (dial.ringMetric === 'fuel_pct' || evPct === null) && fuelPct !== null) {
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
    } else if (cached && cached.hasTelemetry) {
      hasTelemetry = true
      channel = twoWheel ? 'ev' : cached.channel
      primaryPct = clampPct(cached.primaryPct)
      secondaryPct = (!twoWheel && cached.secondaryPct >= 0) ? clampPct(cached.secondaryPct) : -1
      if (!twoWheel && wantsDualStyle && secondaryPct >= 0) {
        channel = 'dual'
      } else if (channel === 'dual' && !wantsDualStyle && dial.ringMetric !== 'dual_energy') {
        channel = 'ev'
        secondaryPct = -1
      }
      state = cached.state
      primaryLow = cached.primaryLow
      secondaryLow = channel === 'dual' && cached.secondaryLow
    }
  }

  const charging = state === 'charging'
  let primaryTone
  let primaryColor
  if (charging) {
    primaryTone = 'charging'
    primaryColor = themeDay ? '#059669' : '#10b981'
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
    primaryColor = themeDay ? '#2563eb' : '#60a5fa'
  } else {
    primaryTone = 'ev'
    primaryColor = themeDay ? '#0d9488' : '#34d399'
  }

  let secondaryTone
  let secondaryColor
  if (charging) {
    secondaryTone = 'charging'
    secondaryColor = themeDay ? '#0284c7' : '#38bdf8'
  } else if (secondaryLow) {
    secondaryTone = 'low'
    secondaryColor = '#f59e0b'
  } else if (channel === 'dual' && secondaryPct >= 0) {
    secondaryTone = 'fuel'
    secondaryColor = themeDay ? '#2563eb' : '#60a5fa'
  } else {
    secondaryTone = primaryTone === 'critical' ? 'low' : primaryTone
    secondaryColor = primaryColor
  }

  const daySuffix = themeDay ? '-day' : ''
  const trackColor = themeDay ? '#c6d5e6' : '#223349'
  const secondaryRenderPct = (channel === 'dual' && secondaryPct >= 0) ? secondaryPct : primaryPct
  const isHalo = renderStyle === 'squircle_halo'
  const isDualRail = wantsDualStyle
  const isCrownArc = renderStyle === 'crown_arc'
  const isSidePillar = renderStyle === 'side_pillar'
  const showWatchBar = isCrownArc || isDualRail || isSidePillar

  let badgeText = ''
  if (perimeterEnabled && hasTelemetry) {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    badgeText = (isDualRail && channel === 'dual' && secondaryPct >= 0)
      ? (prefix + '电' + primaryPct + '% · 油' + secondaryPct + '%')
      : (prefix + primaryPct + '%')
  }
  const isDualBadge = isDualRail && channel === 'dual' && secondaryPct >= 0
  const badgeColor = isDualBadge ? (themeDay ? '#365068' : '#b8cde0') : primaryColor
  const badgeToneClass = 'sb-badge-' + (isDualBadge ? 'dual' : primaryTone) + daySuffix

  const haloFrameClass = isHalo ? (' sb-halo-frame sb-halo-' + primaryTone + daySuffix) : ''
  const watchMileageClass = isHalo
    ? (' watch-mileage-sb-halo sb-halo-' + primaryTone + daySuffix)
    : (perimeterEnabled ? ' watch-mileage-sb-inset' : '')

  const prefersCropCar = !isSquare && bdCar === 'headlight_crop'
  const scrollCarClass = bdCar === 'headlight_crop'
    ? ' vehicle-image-headlight'
    : (bdCar === 'topdown_aero' ? ' vehicle-image-aero' : '')
  const watchCarClass = bdCar === 'headlight_crop'
    ? ' watch-car-headlight'
    : (bdCar === 'topdown_aero' ? ' watch-car-aero' : '')
  const flatCarClass = bdCar === 'headlight_crop'
    ? ' flat-car-headlight'
    : (bdCar === 'topdown_aero' ? ' flat-car-aero' : '')

  return {
    enabled: enabled,
    perimeterEnabled: perimeterEnabled,
    hasTelemetry: hasTelemetry,
    profile: profile,
    sqStyle: sqStyle,
    sqLayout: sqLayout,
    bdStyle: bdStyle,
    bdCar: bdCar,
    renderStyle: renderStyle,
    isHalo: isHalo,
    isDualRail: isDualRail,
    isCrownArc: isCrownArc,
    isSidePillar: isSidePillar,
    showWatchBar: showWatchBar,
    channel: channel,
    primaryPct: primaryPct,
    secondaryPct: secondaryPct,
    secondaryRenderPct: secondaryRenderPct,
    leftPct: primaryPct,
    rightPct: secondaryRenderPct,
    state: state,
    primaryLow: primaryLow,
    secondaryLow: secondaryLow,
    primaryTone: primaryTone,
    secondaryTone: secondaryTone,
    primaryColor: primaryColor,
    secondaryColor: secondaryColor,
    trackColor: trackColor,
    primaryFillClass: 'sb-fill-' + primaryTone + daySuffix,
    secondaryFillClass: 'sb-fill-' + secondaryTone + daySuffix,
    haloFrameClass: haloFrameClass,
    watchMileageClass: watchMileageClass,
    prefersCropCar: prefersCropCar,
    scrollCarClass: scrollCarClass,
    watchCarClass: watchCarClass,
    flatCarClass: flatCarClass,
    badgeText: badgeText,
    badgeColor: badgeColor,
    badgeToneClass: badgeToneClass
  }
}

export function buildVelaSquareHudSlots(singleControlRows) {
  const rows = Array.isArray(singleControlRows) ? singleControlRows : []
  const out = []
  for (let r = 0; r < rows.length; r++) {
    const tiles = rows[r] && Array.isArray(rows[r].tiles) ? rows[r].tiles : []
    for (let t = 0; t < tiles.length && out.length < 4; t++) {
      const tile = tiles[t]
      if (!tile || !tile.id) continue
      out.push({
        id: tile.id,
        icon: tile.icon,
        displayLabel: tile.displayLabel,
        displayHint: tile.displayHint,
        isActive: !!tile.isActive,
        isLoading: !!tile.isLoading,
        watchOrbIconStyle: tile.watchOrbIconStyle || '',
        labelToneStyle: tile.labelToneStyle || ''
      })
    }
  }
  return out
}
