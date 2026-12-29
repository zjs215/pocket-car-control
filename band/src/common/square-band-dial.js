// Pure ES2015 square watch ('square'), narrow-rect smart band ('rect'),
// and pill capsule smart band ('capsule') dial spec resolver for Xiaomi Vela (Standard + Lite).
// Separates 'rect' (rectStyle / rectCar) from 'capsule' (capStyle / capCar) with legacy bdStyle / bdCar fallback,
// renders symmetric Top (Electric) + Bottom (Fuel) curved <progress type="arc"> skyline arcs,
// thickened dual rails, and a high-contrast color-coded Electric + Fuel capsule readout pill.

import { isChargingMotionText } from './circular-ring.js'

const SQUARE_STYLES = ['none', 'squircle_halo', 'dual_rail']
const SQUARE_LAYOUTS = ['classic', 'bento_2x2', 'hud_dock']
const BAND_STYLES = ['none', 'twin_rail', 'crown_arc', 'side_pillar']
const BAND_CAR_VIEWS = ['standard', 'headlight_crop', 'topdown_aero']

function clampPct(val) {
  if (typeof val !== 'number' || !isFinite(val)) return 0
  return Math.max(0, Math.min(100, Math.round(val)))
}

function normalizeChoice(raw, allowed, fallback) {
  if (typeof raw !== 'string') return fallback
  const cleaned = raw.trim().toLowerCase()
  return allowed.indexOf(cleaned) !== -1 ? cleaned : fallback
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
    isDualChannel: false,
    crownTopShow: false,
    crownBottomShow: false,
    crownTopShapeClass: 'sb-crown-rect-top',
    crownBottomShapeClass: 'sb-crown-rect-bottom',
    crownSingleShow: false,
    crownDualShow: false,
    crownSingleShapeClass: 'sb-crown-rect-top',
    crownLeftShapeClass: 'sb-crown-rect-top',
    crownRightShapeClass: 'sb-crown-rect-bottom',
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
    secondaryColor: '#38bdf8',
    trackColor: '#192b40',
    primaryFillClass: 'sb-fill-ev',
    secondaryFillClass: 'sb-fill-ev',
    haloFrameClass: '',
    watchMileageClass: '',
    prefersCropCar: false,
    scrollCarClass: '',
    watchCarClass: '',
    flatCarClass: '',
    badgeText: '',
    badgeColor: '#4ade80',
    badgeToneClass: 'sb-badge-ev',
    badgePrimaryText: '',
    badgeSecondaryText: '',
    badgePrimaryClass: 'sb-pill-ev',
    badgeSecondaryClass: ''
  }
}

export function resolveVelaSquareBandSpec(options) {
  const opts = options || {}
  const disabled = createDisabledSquareBandSpec()
  const profile = typeof opts.profile === 'string' ? opts.profile : ''
  if (profile !== 'square' && profile !== 'rect' && profile !== 'capsule') {
    return disabled
  }
  const isCapsule = profile === 'capsule'
  const topShapeClass = isCapsule ? 'sb-crown-cap-top' : 'sb-crown-rect-top'
  const bottomShapeClass = isCapsule ? 'sb-crown-cap-bottom' : 'sb-crown-rect-bottom'
  disabled.profile = profile
  disabled.crownTopShapeClass = topShapeClass
  disabled.crownBottomShapeClass = bottomShapeClass
  disabled.crownSingleShapeClass = topShapeClass
  disabled.crownLeftShapeClass = topShapeClass
  disabled.crownRightShapeClass = bottomShapeClass

  const dial = opts.dial
  if (!dial || typeof dial !== 'object') {
    return disabled
  }

  const lite = !!opts.lite
  const isSquare = profile === 'square'
  const validSqStyle = normalizeChoice(dial.sqStyle, SQUARE_STYLES, 'none')
  const sqStyle = isSquare ? validSqStyle : 'none'
  const sqLayout = isSquare ? normalizeChoice(dial.sqLayout, SQUARE_LAYOUTS, 'classic') : 'classic'

  // Resolve form-factor isolated band style & car view ('rect' vs 'capsule'), falling back to legacy bdStyle/bdCar
  let rawProfileStyle
  let rawProfileCar
  if (isCapsule) {
    rawProfileStyle = typeof dial.capStyle === 'string' ? dial.capStyle : dial.bdStyle
    rawProfileCar = typeof dial.capCar === 'string' ? dial.capCar : dial.bdCar
  } else if (profile === 'rect') {
    rawProfileStyle = typeof dial.rectStyle === 'string' ? dial.rectStyle : dial.bdStyle
    rawProfileCar = typeof dial.rectCar === 'string' ? dial.rectCar : dial.bdCar
  } else {
    rawProfileStyle = 'none'
    rawProfileCar = 'standard'
  }
  const bdStyle = !isSquare ? normalizeChoice(rawProfileStyle, BAND_STYLES, 'none') : 'none'
  const bdCar = !isSquare ? normalizeChoice(rawProfileCar, BAND_CAR_VIEWS, 'standard') : 'standard'

  // On Vela Lite, square watches map layoutProfile to 'rect'; honor sqStyle when rect/band style is unset.
  const hasExplicitRectBandOverride = typeof dial.rectStyle === 'string' && bdStyle !== 'none'
  const renderStyle = isSquare
    ? sqStyle
    : ((lite && profile === 'rect' && !hasExplicitRectBandOverride && bdStyle === 'none' && validSqStyle !== 'none')
      ? validSqStyle
      : bdStyle)
  const perimeterEnabled = renderStyle !== 'none'
  const enabled = perimeterEnabled || sqLayout !== 'classic' || bdCar !== 'standard'
  if (!enabled) {
    return disabled
  }

  const themeDay = !lite && !!opts.themeDay
  const twoWheel = opts.vehicleType === 'two_wheel'
  const cached = opts.cachedSpec || null
  const rawMetric = typeof dial.ringMetric === 'string' ? dial.ringMetric.trim().toLowerCase() : 'auto'
  const explicitSingleMetric = rawMetric === 'elec_pct' || rawMetric === 'fuel_pct'
  const styleSupportsDual = renderStyle === 'dual_rail'
    || renderStyle === 'twin_rail'
    || renderStyle === 'crown_arc'
    || renderStyle === 'side_pillar'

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
    } else if (!twoWheel && !explicitSingleMetric && styleSupportsDual && channel === 'ev'
        && typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent)) {
      channel = 'dual'
      secondaryPct = clampPct(opts.fuelPercent)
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
      const wantsDual = !twoWheel
        && !explicitSingleMetric
        && (styleSupportsDual || rawMetric === 'dual_energy')
        && evPct !== null
        && fuelPct !== null
      if (wantsDual) {
        channel = 'dual'
        primaryPct = evPct
        secondaryPct = fuelPct
        primaryLow = evPct < 20
        secondaryLow = fuelPct < 15
        state = chargingNow ? 'charging' : ((primaryLow && secondaryLow) ? 'low' : 'normal')
      } else if (!twoWheel && (rawMetric === 'fuel_pct' || evPct === null) && fuelPct !== null) {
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
      if (!twoWheel && !explicitSingleMetric && styleSupportsDual && secondaryPct >= 0) {
        channel = 'dual'
      } else if (channel === 'dual' && (explicitSingleMetric || (!styleSupportsDual && rawMetric !== 'dual_energy'))) {
        channel = rawMetric === 'fuel_pct' ? 'fuel' : 'ev'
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
    primaryColor = themeDay ? '#0284c7' : '#38bdf8'
  } else {
    primaryTone = 'ev'
    primaryColor = themeDay ? '#0d9488' : '#34d399'
  }

  const isDualChannel = !twoWheel && channel === 'dual' && secondaryPct >= 0
  let secondaryTone
  let secondaryColor
  if (charging) {
    secondaryTone = 'charging'
    secondaryColor = themeDay ? '#0284c7' : '#38bdf8'
  } else if (secondaryLow) {
    secondaryTone = 'low'
    secondaryColor = '#f59e0b'
  } else if (isDualChannel) {
    secondaryTone = 'fuel'
    secondaryColor = themeDay ? '#0284c7' : '#38bdf8'
  } else {
    secondaryTone = primaryTone === 'critical' ? 'low' : primaryTone
    secondaryColor = primaryColor
  }

  const daySuffix = themeDay ? '-day' : ''
  const trackColor = themeDay ? '#9fb5cc' : '#192b40'
  const secondaryRenderPct = isDualChannel ? secondaryPct : primaryPct
  const isHalo = renderStyle === 'squircle_halo'
  const isDualRail = renderStyle === 'dual_rail' || renderStyle === 'twin_rail'
  const isCrownArc = renderStyle === 'crown_arc'
  const isSidePillar = renderStyle === 'side_pillar'

  let badgeText = ''
  let badgePrimaryText = ''
  let badgeSecondaryText = ''
  let badgePrimaryClass = 'sb-pill-ev'
  let badgeSecondaryClass = ''
  const isDualBadge = isDualChannel && (isDualRail || isCrownArc || isSidePillar)
  if (perimeterEnabled && hasTelemetry) {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    if (isDualBadge) {
      badgeText = prefix + '电' + primaryPct + '% · 油' + secondaryPct + '%'
      badgePrimaryText = (charging ? '⚡ 电 ' : (primaryLow ? '⚠ 电 ' : '电 ')) + primaryPct + '%'
      badgeSecondaryText = (secondaryLow ? '⚠ 油 ' : '油 ') + secondaryPct + '%'
      badgePrimaryClass = (primaryLow || state === 'low')
        ? (primaryPct <= 8 ? 'sb-pill-critical' : 'sb-pill-low')
        : 'sb-pill-ev'
      badgeSecondaryClass = secondaryLow ? 'sb-pill-low' : 'sb-pill-fuel'
    } else {
      badgeText = prefix + primaryPct + '%'
      const singleLabel = charging
        ? ('⚡ ' + (channel === 'fuel' ? '油 ' : '电 ') + primaryPct + '%')
        : ((primaryLow ? ('⚠ ' + (channel === 'fuel' ? '油 ' : '电 ')) : (channel === 'fuel' ? '油 ' : '电 ')) + primaryPct + '%')
      badgePrimaryText = singleLabel
      badgePrimaryClass = (primaryLow || state === 'low')
        ? (primaryPct <= 8 ? 'sb-pill-critical' : 'sb-pill-low')
        : (channel === 'fuel' ? 'sb-pill-fuel' : 'sb-pill-ev')
    }
  }
  const badgeColor = isDualBadge ? '#e2f0fc' : primaryColor
  const badgeToneClass = 'sb-badge-' + (isDualBadge ? 'dual' : primaryTone) + daySuffix

  const haloFrameClass = isHalo ? (' sb-halo-frame sb-halo-' + primaryTone + daySuffix) : ''
  let watchMileageClass = ''
  if (isHalo) {
    watchMileageClass = ' watch-mileage-sb-halo sb-halo-' + primaryTone + daySuffix
  } else if (isCrownArc) {
    watchMileageClass = ' watch-mileage-sb-clear watch-mileage-sb-crown'
  } else if (perimeterEnabled) {
    watchMileageClass = ' watch-mileage-sb-clear watch-mileage-sb-inset'
  }

  const prefersCropCar = !isSquare && bdCar === 'headlight_crop'
  const scrollCarClass = bdCar === 'headlight_crop'
    ? ' vehicle-image-headlight'
    : (bdCar === 'topdown_aero' ? ' vehicle-image-aero' : '')
  let watchCarClass = ''
  if (bdCar === 'headlight_crop') {
    watchCarClass = ' watch-car-headlight'
  } else if (bdCar === 'topdown_aero') {
    watchCarClass = ' watch-car-aero'
  } else if (perimeterEnabled) {
    watchCarClass = ' watch-car-sb-framed'
  }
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
    isDualChannel: isDualChannel,
    crownTopShow: isCrownArc,
    crownBottomShow: isCrownArc && isDualChannel,
    crownTopShapeClass: topShapeClass,
    crownBottomShapeClass: bottomShapeClass,
    crownSingleShow: isCrownArc && !isDualChannel,
    crownDualShow: isCrownArc && isDualChannel,
    crownSingleShapeClass: topShapeClass,
    crownLeftShapeClass: topShapeClass,
    crownRightShapeClass: bottomShapeClass,
    showWatchBar: false,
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
    badgeToneClass: badgeToneClass,
    badgePrimaryText: badgePrimaryText,
    badgeSecondaryText: badgeSecondaryText,
    badgePrimaryClass: badgePrimaryClass,
    badgeSecondaryClass: badgeSecondaryClass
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
