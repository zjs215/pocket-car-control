// Pure ES2015 square watch ('square'), narrow-rect smart band ('rect'),
// and pill capsule smart band ('capsule') dial spec resolver for Xiaomi Vela (Standard + Lite).
// Supports form-factor isolated styles ('rectStyle'/'capStyle'), tangent-continuous outer perimeter
// progress rings ('squircle_halo' on square + 'perimeter_ring' on rect & capsule stadium) in both
// single-channel 360-deg clockwise mode and PHEV/EREV Left-Electric + Right-Fuel dual C-ring mode,
// symmetric Top (Electric) + Bottom (Fuel) skyline arcs, thickened dual rails, and frosted energy pills.

import { isChargingMotionText } from './circular-ring.js'

const SQUARE_STYLES = ['none', 'squircle_halo', 'dual_rail']
const SQUARE_LAYOUTS = ['classic', 'bento_2x2', 'hud_dock']
const BAND_STYLES = ['none', 'perimeter_ring', 'twin_rail', 'crown_arc', 'side_pillar']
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

function splitPerimeterChain(pct, lengths) {
  const clamped = clampPct(pct)
  const out = []
  let total = 0
  for (let i = 0; i < lengths.length; i++) {
    total += lengths[i]
  }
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

export function resolveCapsuleStadiumSpanPx(screenWidth) {
  const sw = typeof screenWidth === 'number' && isFinite(screenWidth) && screenWidth > 0 ? Math.round(screenWidth) : 0
  if (sw <= 0) return 322
  const cands = [322, 324, 320]
  for (let i = 0; i < cands.length; i++) {
    const c = cands[i]
    const rnd = Math.round((c * sw) / 336)
    const flr = Math.floor((c * sw) / 336)
    if (rnd % 2 === 0 && flr % 2 === 0) return c
  }
  for (let i = 0; i < cands.length; i++) {
    const c = cands[i]
    if (Math.round((c * sw) / 336) % 2 === 0) return c
  }
  return 322
}

export function resolveRectCornerDiameterPx(screenWidth) {
  const sw = typeof screenWidth === 'number' && isFinite(screenWidth) && screenWidth > 0 ? Math.round(screenWidth) : 0
  if (sw <= 0) return 88
  const cands = [88, 84, 86]
  for (let i = 0; i < cands.length; i++) {
    const c = cands[i]
    const rnd = Math.round((c * sw) / 336)
    const flr = Math.floor((c * sw) / 336)
    if (rnd % 2 === 0 && flr % 2 === 0) return c
  }
  for (let i = 0; i < cands.length; i++) {
    const c = cands[i]
    if (Math.round((c * sw) / 336) % 2 === 0) return c
  }
  return 88
}

export function computePerimeterRingSegments(options) {
  const opts = options || {}
  const stadium = !!opts.stadium
  const isDual = !!opts.isDual
  const primaryPct = clampPct(opts.primaryPct)
  const secondaryPct = isDual ? clampPct(opts.secondaryPct) : primaryPct
  const primaryColor = opts.primaryColor || '#34d399'
  const secondaryColor = isDual ? (opts.secondaryColor || '#38bdf8') : primaryColor
  const trackColor = opts.trackColor || '#192b40'
  const primaryFillClass = opts.primaryFillClass || 'sb-fill-ev'
  const rightFillClass = isDual ? (opts.secondaryFillClass || 'sb-fill-fuel') : primaryFillClass

  const capSpanPx = stadium ? resolveCapsuleStadiumSpanPx(opts.screenWidth) : 322
  const cornerDiamPx = stadium ? 88 : resolveRectCornerDiameterPx(opts.screenWidth)
  let topHalfLen
  let cornerLen
  let sideLen
  let botHalfLen
  if (stadium) {
    const r = capSpanPx * 0.5
    const quadDeg = isDual ? 76 : 90
    topHalfLen = 0
    botHalfLen = 0
    cornerLen = (Math.PI / 180) * quadDeg * r
    sideLen = 520
  } else {
    const boxW = typeof opts.boxW === 'number' && opts.boxW > 80 ? opts.boxW : 324
    const boxH = typeof opts.boxH === 'number' && opts.boxH > 80 ? opts.boxH : 440
    const r = (typeof opts.screenWidth === 'number' && opts.screenWidth > 0)
      ? (cornerDiamPx * 0.5)
      : (typeof opts.cornerR === 'number' && opts.cornerR > 8 ? opts.cornerR : 44)
    const halfSpan = Math.max(12, (boxW * 0.5) - r - (isDual ? 8 : 0))
    topHalfLen = halfSpan
    botHalfLen = halfSpan
    cornerLen = 0.5 * Math.PI * r
    sideLen = Math.max(24, boxH - (2 * r))
  }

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
    const leftSegs = splitPerimeterChain(primaryPct, [
      botHalfLen, cornerLen, sideLen, cornerLen, topHalfLen
    ])
    bottomLeftPct = leftSegs[0]
    cornerBlPct = leftSegs[1]
    leftEdgePct = leftSegs[2]
    cornerTlPct = leftSegs[3]
    topLeftPct = leftSegs[4]

    const rightSegs = splitPerimeterChain(secondaryPct, [
      botHalfLen, cornerLen, sideLen, cornerLen, topHalfLen
    ])
    bottomRightPct = rightSegs[0]
    cornerBrPct = rightSegs[1]
    rightEdgePct = rightSegs[2]
    cornerTrPct = rightSegs[3]
    topRightPct = rightSegs[4]
  } else {
    const cwSegs = splitPerimeterChain(primaryPct, [
      topHalfLen, cornerLen, sideLen, cornerLen, botHalfLen,
      botHalfLen, cornerLen, sideLen, cornerLen, topHalfLen
    ])
    topRightPct = cwSegs[0]
    cornerTrPct = cwSegs[1]
    rightEdgePct = cwSegs[2]
    cornerBrPct = cwSegs[3]
    bottomRightPct = cwSegs[4]
    bottomLeftPct = cwSegs[5]
    cornerBlPct = cwSegs[6]
    leftEdgePct = cwSegs[7]
    cornerTlPct = cwSegs[8]
    topLeftPct = cwSegs[9]
  }

  const tlArcClass = stadium
    ? (isDual ? 'sb-parc-cap-tl-dual' : 'sb-parc-tl')
    : 'sb-parc-tl'
  const trArcClass = stadium
    ? (isDual ? 'sb-parc-cap-tr-dual' : 'sb-parc-tr-cw')
    : (isDual ? 'sb-parc-tr-ccw' : 'sb-parc-tr-cw')
  const brArcClass = stadium
    ? (isDual ? 'sb-parc-cap-br-dual' : 'sb-parc-br-cw')
    : (isDual ? 'sb-parc-br-ccw' : 'sb-parc-br-cw')
  const blArcClass = stadium
    ? (isDual ? 'sb-parc-cap-bl-dual' : 'sb-parc-bl')
    : 'sb-parc-bl'

  return {
    isStadium: stadium,
    hasHorizBars: !stadium,
    isDual: isDual,
    capSpanPx: capSpanPx,
    capDomeSizeClass: capSpanPx === 324 ? ' sb-cap-dome-324' : (capSpanPx === 320 ? ' sb-cap-dome-320' : ''),
    capArcSizeClass: capSpanPx === 324 ? ' sb-parc-cap-324' : (capSpanPx === 320 ? ' sb-parc-cap-320' : ''),
    capVbarsSizeClass: capSpanPx === 324 ? ' sb-cap-vbars-324' : (capSpanPx === 320 ? ' sb-cap-vbars-320' : ''),
    cornerDiamPx: cornerDiamPx,
    rectCornersRowSizeClass: cornerDiamPx === 84 ? ' sb-corners-row-84' : (cornerDiamPx === 86 ? ' sb-corners-row-86' : ''),
    rectArcSizeClass: cornerDiamPx === 84 ? ' sb-parc-84' : (cornerDiamPx === 86 ? ' sb-parc-86' : ''),
    rectHbarsPadClass: cornerDiamPx === 84 ? ' sb-hbars-pad-84' : (cornerDiamPx === 86 ? ' sb-hbars-pad-86' : ''),
    rectVbarsPadClass: cornerDiamPx === 84 ? ' sb-vbars-pad-84' : (cornerDiamPx === 86 ? ' sb-vbars-pad-86' : ''),
    halfBarWidthClass: isDual ? 'sb-perim-half-dual' : 'sb-perim-half-full',
    topRightDirClass: isDual ? 'sb-perim-hbar-end' : 'sb-perim-hbar-start',
    bottomRightDirClass: isDual ? 'sb-perim-hbar-start' : 'sb-perim-hbar-end',
    rightEdgeDirClass: isDual ? 'sb-perim-vbar-up' : 'sb-perim-vbar-down',
    tlArcClass: tlArcClass,
    trArcClass: trArcClass,
    brArcClass: brArcClass,
    blArcClass: blArcClass,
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

const EMPTY_PERIM_SPEC = computePerimeterRingSegments({
  stadium: false,
  isDual: false,
  primaryPct: 0
})

export function createDisabledSquareBandSpec() {
  const emptyPerim = EMPTY_PERIM_SPEC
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
    isPerimeterRing: false,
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
    badgeBottomText: '',
    badgePrimaryClass: 'sb-pill-ev',
    badgeSecondaryClass: '',
    badgeBottomClass: '',
    perim: emptyPerim,
    cardPerim: emptyPerim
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
  const rawBezel = (dial && typeof dial === 'object' && typeof dial.bezel === 'string')
    ? dial.bezel.trim().toLowerCase()
    : ''
  const explicitBezel = (rawBezel === 'square' || rawBezel === 'rect' || rawBezel === 'capsule')
    ? rawBezel
    : ''
  const isShortRectWatch = profile === 'rect' && !!opts.shortRect
  const actAsSquare = explicitBezel
    ? explicitBezel === 'square'
    : (profile === 'square' || isShortRectWatch)
  const actAsCapsule = explicitBezel
    ? explicitBezel === 'capsule'
    : (!actAsSquare && profile === 'capsule')
  const topShapeClass = actAsCapsule ? 'sb-crown-cap-top' : 'sb-crown-rect-top'
  const bottomShapeClass = actAsCapsule ? 'sb-crown-cap-bottom' : 'sb-crown-rect-bottom'
  disabled.profile = profile
  disabled.crownTopShapeClass = topShapeClass
  disabled.crownBottomShapeClass = bottomShapeClass
  disabled.crownSingleShapeClass = topShapeClass
  disabled.crownLeftShapeClass = topShapeClass
  disabled.crownRightShapeClass = bottomShapeClass

  if (!dial || typeof dial !== 'object') {
    return disabled
  }

  const lite = !!opts.lite
  const twoPage = opts.twoPage !== false
  const validSqStyle = twoPage ? normalizeChoice(dial.sqStyle, SQUARE_STYLES, 'none') : 'none'
  const sqStyle = actAsSquare ? validSqStyle : 'none'
  const sqLayout = actAsSquare ? normalizeChoice(dial.sqLayout, SQUARE_LAYOUTS, 'classic') : 'classic'

  // Resolve form-factor isolated band style & car view ('rect' vs 'capsule'), falling back to legacy bdStyle/bdCar.
  // Outer perimeter gauges (perimeter_ring / crown_arc / twin_rail / side_pillar / squircle_halo / dual_rail)
  // are strictly gated to Two-Page mode so Single-Page scroll & flat dashboards never collide or overflow.
  // Short-rect square watches (e.g. REDMI Watch 5/6 432x514, 390x450) prioritize sqStyle/sqLayout, while retaining
  // a graceful fallback to rectStyle/rectCar if no square style or explicit square bezel override is set.
  const allowShortRectBandFallback = isShortRectWatch && !explicitBezel && validSqStyle === 'none'
  const allowBandOptions = !actAsSquare || allowShortRectBandFallback
  let rawProfileStyle
  let rawProfileCar
  if (actAsCapsule) {
    rawProfileStyle = typeof dial.capStyle === 'string' ? dial.capStyle : dial.bdStyle
    rawProfileCar = typeof dial.capCar === 'string' ? dial.capCar : dial.bdCar
  } else if (allowBandOptions) {
    rawProfileStyle = typeof dial.rectStyle === 'string' ? dial.rectStyle : dial.bdStyle
    rawProfileCar = typeof dial.rectCar === 'string' ? dial.rectCar : dial.bdCar
  } else {
    rawProfileStyle = 'none'
    rawProfileCar = 'standard'
  }
  const bdStyle = (allowBandOptions && twoPage) ? normalizeChoice(rawProfileStyle, BAND_STYLES, 'none') : 'none'
  const bdCar = allowBandOptions ? normalizeChoice(rawProfileCar, BAND_CAR_VIEWS, 'standard') : 'standard'

  // On Vela Lite, square watches map layoutProfile to 'rect'; honor sqStyle when rect/band style is unset.
  const hasExplicitRectBandOverride = typeof dial.rectStyle === 'string' && bdStyle !== 'none'
  const renderStyle = !twoPage
    ? 'none'
    : (actAsSquare
      ? (sqStyle !== 'none' ? sqStyle : bdStyle)
      : ((lite && profile === 'rect' && !hasExplicitRectBandOverride && bdStyle === 'none' && validSqStyle !== 'none')
        ? validSqStyle
        : bdStyle))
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
  const styleSupportsDual = renderStyle === 'squircle_halo'
    || renderStyle === 'perimeter_ring'
    || renderStyle === 'dual_rail'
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
        && ((typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent))
            || (typeof opts.fuelBarPercent === 'number' && isFinite(opts.fuelBarPercent)))) {
      channel = 'dual'
      secondaryPct = clampPct(typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent) ? opts.fuelPercent : opts.fuelBarPercent)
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
  const isPerimeterRing = isHalo || renderStyle === 'perimeter_ring'
  const isDualRail = renderStyle === 'dual_rail' || renderStyle === 'twin_rail'
  const isCrownArc = renderStyle === 'crown_arc'
  const isSidePillar = renderStyle === 'side_pillar'
  const primaryFillClass = 'sb-fill-' + primaryTone + daySuffix
  const secondaryFillClass = 'sb-fill-' + secondaryTone + daySuffix

  let primaryEstimated = false
  let secondaryEstimated = false
  if (typeof dial.ringPct === 'number' && isFinite(dial.ringPct)) {
    primaryEstimated = dial.ringEst === true
    secondaryEstimated = isDualChannel && dial.ringSubEst === true
  } else {
    const hasExactFuel = !twoWheel && typeof opts.fuelPercent === 'number' && isFinite(opts.fuelPercent)
    const hasExactEv = (typeof opts.electricPercent === 'number' && isFinite(opts.electricPercent))
      || (!hasExactFuel && opts.totalUnit === '%' && /^\d+$/.test(String(opts.total || '')))
    if (hasExactEv || hasExactFuel || typeof opts.electricBarPercent === 'number' || typeof opts.fuelBarPercent === 'number') {
      if (isDualChannel) {
        primaryEstimated = !hasExactEv
        secondaryEstimated = !hasExactFuel
      } else if (channel === 'fuel') {
        primaryEstimated = !hasExactFuel
      } else {
        primaryEstimated = !hasExactEv && !hasExactFuel
      }
    }
  }

  let badgeText = ''
  let badgePrimaryText = ''
  let badgeSecondaryText = ''
  let badgeBottomText = ''
  let badgePrimaryClass = 'sb-pill-ev'
  let badgeSecondaryClass = ''
  let badgeBottomClass = ''
  const isDualBadge = isDualChannel && (isPerimeterRing || isDualRail || isCrownArc || isSidePillar)
  if (perimeterEnabled && hasTelemetry) {
    const prefix = charging ? '⚡ ' : (primaryLow ? '⚠ ' : '')
    if (isDualBadge) {
      const evLabel = (charging ? '⚡ 电 ' : (primaryLow ? '⚠ 电 ' : '电 ')) + primaryPct + '%'
      const fuelLabel = (secondaryLow ? '⚠ 油 ' : '油 ') + secondaryPct + '%'
      const evClass = (primaryLow || state === 'low')
        ? (primaryPct <= 8 ? 'sb-pill-critical' : 'sb-pill-low')
        : 'sb-pill-ev'
      const fuelClass = secondaryLow ? 'sb-pill-low' : 'sb-pill-fuel'
      if (!primaryEstimated && !secondaryEstimated) {
        badgeText = prefix + '电' + primaryPct + '% · 油' + secondaryPct + '%'
        if (isCrownArc) {
          badgePrimaryText = evLabel
          badgePrimaryClass = evClass
          badgeBottomText = fuelLabel
          badgeBottomClass = fuelClass
        } else {
          badgePrimaryText = evLabel
          badgeSecondaryText = fuelLabel
          badgePrimaryClass = evClass
          badgeSecondaryClass = fuelClass
        }
      } else if (!primaryEstimated) {
        badgeText = prefix + '电' + primaryPct + '%'
        badgePrimaryText = evLabel
        badgePrimaryClass = evClass
      } else if (!secondaryEstimated) {
        badgeText = (secondaryLow ? '⚠ ' : '') + '油' + secondaryPct + '%'
        if (isCrownArc) {
          badgeBottomText = fuelLabel
          badgeBottomClass = fuelClass
        } else {
          badgePrimaryText = fuelLabel
          badgePrimaryClass = fuelClass
        }
      }
    } else if (!primaryEstimated) {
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
    watchMileageClass = ' watch-mileage-sb-clear watch-mileage-sb-crown watch-mileage-sb-halo sb-halo-' + primaryTone + daySuffix
  } else if (isPerimeterRing || isCrownArc) {
    watchMileageClass = ' watch-mileage-sb-clear watch-mileage-sb-crown'
  } else if (perimeterEnabled) {
    watchMileageClass = ' watch-mileage-sb-clear watch-mileage-sb-inset'
  }

  const prefersCropCar = !actAsSquare && bdCar === 'headlight_crop'
  const scrollCarClass = bdCar === 'headlight_crop'
    ? ' vehicle-image-headlight'
    : (bdCar === 'topdown_aero' ? ' vehicle-image-aero' : '')
  let watchCarClass = ''
  if (bdCar === 'headlight_crop') {
    watchCarClass = ' watch-car-headlight'
  } else if (bdCar === 'topdown_aero') {
    watchCarClass = ' watch-car-aero'
  } else if (perimeterEnabled) {
    watchCarClass = actAsSquare ? ' watch-car-sq-framed' : ' watch-car-sb-framed'
  }
  const flatCarClass = bdCar === 'headlight_crop'
    ? ' flat-car-headlight'
    : (bdCar === 'topdown_aero' ? ' flat-car-aero' : '')

  const perim = isPerimeterRing
    ? computePerimeterRingSegments({
      stadium: actAsCapsule,
      isDual: isDualChannel,
      screenWidth: opts.screenWidth,
      boxW: 324,
      boxH: (actAsSquare || isShortRectWatch) ? 390 : 468,
      cornerR: 44,
      primaryPct: primaryPct,
      secondaryPct: secondaryRenderPct,
      primaryColor: primaryColor,
      secondaryColor: secondaryColor,
      trackColor: trackColor,
      primaryFillClass: primaryFillClass,
      secondaryFillClass: secondaryFillClass
    })
    : disabled.perim

  const cardPerim = isPerimeterRing
    ? computePerimeterRingSegments({
      stadium: false,
      isDual: isDualChannel,
      boxW: 290,
      boxH: 210,
      cornerR: 30,
      primaryPct: primaryPct,
      secondaryPct: secondaryRenderPct,
      primaryColor: primaryColor,
      secondaryColor: secondaryColor,
      trackColor: trackColor,
      primaryFillClass: primaryFillClass,
      secondaryFillClass: secondaryFillClass
    })
    : disabled.cardPerim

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
    isPerimeterRing: isPerimeterRing,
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
    primaryFillClass: primaryFillClass,
    secondaryFillClass: secondaryFillClass,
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
    badgeBottomText: badgeBottomText,
    badgePrimaryClass: badgePrimaryClass,
    badgeSecondaryClass: badgeSecondaryClass,
    badgeBottomClass: badgeBottomClass,
    perim: perim,
    cardPerim: cardPerim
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
