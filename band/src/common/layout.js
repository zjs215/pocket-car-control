export const DEFAULT_LAYOUT = 'square'

const PROFILES = {
  square: { profile: 'square', columns: 2, stackSplit: false, needsScroll: false },
  rect: { profile: 'rect', columns: 1, stackSplit: false, needsScroll: true },
  capsule: { profile: 'capsule', columns: 1, stackSplit: true, needsScroll: true },
  circle: { profile: 'circle', columns: 2, stackSplit: false, needsScroll: true }
}

const CLASS_KEYS = [
  'scrollPage', 'homeScreen', 'range', 'rangeHeader', 'model', 'motion',
  'vehicleImage', 'split', 'energy', 'totalEnergy', 'energyReading',
  'energyIcon', 'distance', 'distanceCompact', 'totalLabel', 'unit',
  'energyTrack', 'energyFill', 'rangeIndicators', 'rangeDot',
  'activeRangeDot', 'vehicleMeta', 'refresh', 'refreshIcon', 'updated',
  'metaDivider', 'connection', 'connectionStatus', 'dot', 'mode', 'settingsIcon', 'empty',
  'grid', 'controlRow', 'toast', 'toastText', 'confirmation',
  'confirmAction', 'confirmIcon', 'confirmTitle', 'confirmHint', 'confirmActions', 'confirmButton',
  'cancelButton', 'settingsScreen', 'settingsTitle', 'hapticsSetting',
  'hapticsLabel', 'hapticsSwitch', 'diagnostics', 'diagnosticsTitle',
  'diagnosticsLine', 'settingsBack', 'settingsBackIcon', 'settingsBackText'
]

const BASE_NAMES = {
  scrollPage: 'scroll-page',
  homeScreen: 'home-screen',
  range: 'range',
  rangeHeader: 'range-header',
  model: 'model',
  motion: 'motion',
  vehicleImage: 'vehicle-image',
  split: 'split',
  energy: 'energy',
  totalEnergy: 'energy total-energy',
  energyReading: 'energy-reading',
  energyIcon: 'energy-icon',
  distance: 'distance',
  distanceCompact: 'distance compact',
  totalLabel: 'total-label',
  unit: 'unit',
  energyTrack: 'energy-track',
  energyFill: 'energy-fill',
  rangeIndicators: 'range-indicators',
  rangeDot: 'range-dot',
  activeRangeDot: 'range-dot active-range-dot',
  vehicleMeta: 'vehicle-meta',
  refresh: 'refresh',
  refreshIcon: 'refresh-icon',
  updated: 'updated',
  metaDivider: 'meta-divider',
  connection: 'connection',
  connectionStatus: 'connection-status',
  dot: 'dot',
  mode: 'mode',
  settingsIcon: 'settings-icon',
  empty: 'empty',
  grid: 'grid',
  controlRow: 'control-row',
  toast: 'toast',
  toastText: 'toast-text',
  confirmation: 'confirmation',
  confirmAction: 'confirm-action',
  confirmIcon: 'confirm-icon',
  confirmTitle: 'confirm-title',
  confirmHint: 'confirm-hint',
  confirmActions: 'confirm-actions',
  confirmButton: 'confirm-button',
  cancelButton: 'cancel-button',
  settingsScreen: 'settings-screen',
  settingsTitle: 'settings-title',
  hapticsSetting: 'haptics-setting',
  hapticsLabel: 'haptics-label',
  hapticsSwitch: 'haptics-switch',
  diagnostics: 'diagnostics',
  diagnosticsTitle: 'diagnostics-title',
  diagnosticsLine: 'diagnostics-line',
  settingsBack: 'settings-back',
  settingsBackIcon: 'settings-back-icon',
  settingsBackText: 'settings-back-text'
}

export function resolveLayoutProfile(info) {
  if (!info || typeof info !== 'object') return DEFAULT_LAYOUT
  const width = Number(info.screenWidth || info.windowWidth) || 0
  const height = Number(info.screenHeight || info.windowHeight) || 0
  const shape = typeof info.screenShape === 'string' ? info.screenShape.toLowerCase() : ''
  if (shape === 'circle' || shape === 'round') return 'circle'
  if (shape === 'pill-shaped' || shape === 'pill' || shape === 'capsule') {
    if (width <= 0 || height <= 0 || width <= 300 || height / width >= 1.5) return 'capsule'
  }
  if (width <= 0 || height <= 0) return DEFAULT_LAYOUT
  if ((width <= 260 && height / width >= 1.6) || height / width >= 1.85) return 'capsule'
  if (Math.abs(width - height) <= Math.max(2, Math.min(width, height) / 50)) {
    return !shape && width >= 200 ? 'circle' : 'square'
  }
  return 'rect'
}

export function layoutConfig(profile) {
  return PROFILES[profile] || PROFILES[DEFAULT_LAYOUT]
}

export function variantClass(base, profile) {
  if (!profile || profile === 'square' || profile === 'rect') return base
  const suffix = '-' + profile
  return base + ' ' + base.split(' ').map(name => name + suffix).join(' ')
}

const CAPSULE_SIMPLE_BASES = {
  parkingLine: 'parking-line',
  setupCard: 'setup-card',
  setupTitle: 'setup-card-title',
  setupHint: 'setup-card-hint',
  setupActions: 'setup-card-actions',
  pickerSheet: 'vehicle-picker-sheet',
  pickerTitle: 'vehicle-picker-title',
  pickerRow: 'vehicle-picker-row',
  pickerName: 'vehicle-picker-name',
  pickerSub: 'vehicle-picker-sub',
  guideCard: 'guide-card',
  guideTitle: 'guide-title',
  guideStep: 'guide-step',
  guideActions: 'guide-actions'
}

const CAPSULE_CUSTOM_BASES = {
  setupPrimary: ['setup-btn-primary', 'setup-btn-capsule'],
  setupSecondary: ['setup-btn-secondary', 'setup-btn-capsule setup-btn-gap-capsule'],
  pickerCopy: ['vehicle-picker-copy', 'vehicle-picker-copy-wide'],
  pickerClose: ['vehicle-picker-close', 'vehicle-picker-btn-capsule'],
  guidePrimary: ['guide-btn-primary', 'guide-btn-capsule'],
  guideClose: ['guide-btn-close', 'guide-btn-capsule guide-btn-close-capsule'],
  holdTrackCompact: ['tile-hold-track-compact', 'tile-hold-track-capsule'],
  breakdownIcon: ['range-breakdown-icon', 'range-breakdown-icon-narrow'],
  breakdownValue: ['range-breakdown-value', 'range-breakdown-value-narrow']
}

export function layoutClasses(profile) {
  const active = PROFILES[profile] ? profile : DEFAULT_LAYOUT
  const result = {}
  for (const key of CLASS_KEYS) {
    result[key] = variantClass(BASE_NAMES[key], active)
  }
  const isCap = active === 'capsule'
  const capMode = isCap ? 'capsule' : 'rect'
  for (const key of Object.keys(CAPSULE_SIMPLE_BASES)) {
    result[key] = variantClass(CAPSULE_SIMPLE_BASES[key], capMode)
  }
  for (const key of Object.keys(CAPSULE_CUSTOM_BASES)) {
    const pair = CAPSULE_CUSTOM_BASES[key]
    result[key] = isCap ? pair[0] + ' ' + pair[1] : pair[0]
  }
  return result
}

export function resolveWatchHomeSize(info) {
  if (!info || typeof info !== 'object') return 'standard'
  const width = Number(info.screenWidth || info.windowWidth) || 0
  const height = Number(info.screenHeight || info.windowHeight) || 0
  const diameter = width > 0 && height > 0 ? Math.min(width, height) : (width || height)
  if (diameter > 0 && diameter <= 400) return 'compact'
  if (diameter >= 473) return 'large'
  return 'standard'
}

const WATCH_HOME_BASES = {
  mileagePage: 'watch-page watch-mileage-page',
  heroHeader: 'watch-hero-header',
  model: 'watch-model',
  hero: 'watch-hero',
  heroUnit: 'watch-hero-unit',
  heroUnitGhost: 'watch-hero-unit-ghost',
  car: 'watch-car',
  connection: 'watch-connection',
  connectionText: 'watch-connection-text',
  energySummary: 'watch-energy-summary',
  energyItem: 'watch-energy-item',
  energyReading: 'watch-energy-reading',
  energyIcon: 'watch-energy-icon',
  energyValue: 'watch-energy-value',
  energyTrack: 'watch-energy-track',
  energyFill: 'watch-energy-fill',
  footer: 'watch-home-footer',
  motionGroup: 'watch-motion-group',
  motionIcon: 'watch-motion-icon',
  nextPage: 'watch-next-page',
  nextIcon: 'watch-next-icon',
  badgeRow: 'sb-watch-badge-row',
  badgePill: 'sb-watch-badge-pill',
  bottomBadgeRow: 'sb-watch-bottom-badge-row',
  bottomBadgePill: 'sb-watch-bottom-badge-pill',
  pillText: 'sb-pill-text',
  pillSep: 'sb-pill-sep',
  dot: 'dot',
  motionDot: 'vehicle-motion-dot'
}

const WATCH_CONTROLS_BASES = {
  controlsPage: 'watch-page watch-controls-page',
  topPill: 'watch-top-pill',
  refreshIcon: 'watch-refresh-icon',
  topText: 'watch-top-text',
  empty: 'watch-empty',
  grid: 'watch-grid',
  controlRow: 'watch-control-row',
  settingsPill: 'watch-settings-pill',
  settingsIcon: 'watch-settings-icon',
  settingsText: 'watch-settings-text',
  pager: 'watch-pager',
  topPillRow: 'watch-top-pill-row',
  pagerDot: 'watch-pager-dot',
  pagerDotActive: 'watch-pager-dot watch-pager-active'
}

const WATCH_HOME_TIERED = ['mileagePage', 'heroHeader', 'model', 'hero', 'heroUnit', 'heroUnitGhost', 'car']

export function watchHomeClasses(size, profile = 'circle', shortRect = false) {
  const tier = profile === 'rect' || profile === 'capsule'
    ? 'tall'
    : (size === 'compact' || size === 'large' ? size : 'standard')
  const result = {}
  for (const key of Object.keys(WATCH_HOME_BASES)) {
    const base = WATCH_HOME_BASES[key]
    if (tier === 'standard' || WATCH_HOME_TIERED.indexOf(key) < 0) {
      result[key] = base
    } else {
      const target = key === 'mileagePage' ? 'watch-mileage-page' : base
      result[key] = base + ' ' + target + '-' + tier
    }
  }
  if (profile === 'capsule') {
    result.mileagePage += ' watch-mileage-page-capsule'
    result.heroHeader += ' watch-hero-header-capsule'
    result.model += ' watch-model-capsule'
    result.hero += ' watch-hero-capsule'
    result.heroUnit += ' watch-hero-unit-capsule'
    result.heroUnitGhost += ' watch-hero-unit-ghost-capsule'
    result.car += ' watch-car-capsule'
    result.connection += ' watch-connection-capsule'
    result.connectionText += ' watch-connection-text-capsule'
    result.energySummary += ' watch-energy-summary-capsule'
    result.energyItem += ' watch-energy-item-capsule'
    result.energyReading += ' watch-energy-reading-capsule'
    result.energyIcon += ' watch-energy-icon-capsule'
    result.energyValue += ' watch-energy-value-capsule'
    result.energyTrack += ' watch-energy-track-capsule'
    result.energyFill += ' watch-energy-fill-capsule'
    result.footer += ' watch-home-footer-capsule'
    result.motionGroup += ' watch-motion-group-capsule'
    result.motionIcon += ' watch-motion-icon-capsule'
    result.nextPage += ' watch-next-page-capsule'
    result.nextIcon += ' watch-next-icon-capsule'
    result.badgeRow += ' sb-watch-badge-row-capsule'
    result.badgePill += ' sb-watch-badge-pill-capsule'
    result.bottomBadgeRow += ' sb-watch-bottom-badge-row-capsule'
    result.bottomBadgePill += ' sb-watch-bottom-badge-pill-capsule'
    result.pillText += ' sb-pill-text-capsule'
    result.pillSep += ' sb-pill-text-capsule'
    result.dot += ' dot-watch-capsule'
    result.motionDot += ' dot-watch-capsule'
  }
  if (profile === 'rect' || profile === 'square') {
    result.energyItem += ' watch-energy-item-wide'
    result.energyValue += ' watch-energy-value-wide'
  }
  if (shortRect) result.car += ' watch-car-short'
  if (profile === 'circle' || profile === 'square') result.car += ' watch-car-circle'
  return result
}

export function watchControlsClasses(profile = 'circle', shortRect = false) {
  const tall = profile === 'rect' || profile === 'capsule'
  const result = {}
  for (const key of Object.keys(WATCH_CONTROLS_BASES)) {
    const base = WATCH_CONTROLS_BASES[key]
    if (!tall || key === 'topPillRow' || key === 'pagerDot' || key === 'pagerDotActive') {
      result[key] = base
    } else {
      const target = key === 'controlsPage' ? 'watch-controls-page' : base
      result[key] = base + ' ' + target + '-tall'
    }
  }
  if (profile === 'capsule') {
    result.controlsPage += ' watch-controls-page-capsule'
    result.topPill += ' watch-top-pill-capsule'
    result.refreshIcon += ' watch-refresh-icon-capsule'
    result.topText += ' watch-top-text-capsule'
    result.empty += ' watch-empty-capsule'
    result.grid += ' watch-grid-capsule'
    result.controlRow += ' watch-control-row-capsule'
    result.settingsPill += ' watch-settings-pill-capsule'
    result.settingsIcon += ' watch-settings-icon-capsule'
    result.settingsText += ' watch-settings-text-capsule'
    result.pager += ' watch-pager-capsule'
    result.topPillRow += ' watch-top-pill-row-capsule'
    result.pagerDot += ' watch-pager-dot-capsule'
    result.pagerDotActive += ' watch-pager-dot-capsule watch-pager-active-capsule'
  }
  if (shortRect) {
    result.controlsPage += ' watch-controls-page-short'
    result.settingsPill += ' watch-settings-pill-short'
  }
  return result
}

export function wireScreenFormFactor(profile, shortRect = false) {
  if (profile === 'circle' || profile === 'round') return 'round'
  if (profile === 'square' || (profile === 'rect' && shortRect)) return 'square'
  if (profile === 'rect') return 'rect'
  if (profile === 'capsule') return 'capsule'
  return ''
}

export function detectDeviceProfile(onResolved) {
  try {
    const device = require('@system.device')
    if (!device || typeof device.getInfo !== 'function') {
      onResolved(DEFAULT_LAYOUT, 'standard', false, false, 0)
      return
    }
    device.getInfo({
      success: info => {
        const profile = resolveLayoutProfile(info)
        const width = Number(info && (info.screenWidth || info.windowWidth))
        const height = Number(info && (info.screenHeight || info.windowHeight))
        const shortRect = profile === 'rect' && width > 0 && height > 0 && (height / width) * 336 < 440
        const hasInfo = Boolean(info && typeof info === 'object'
          && (info.screenShape || width > 0 || height > 0))
        const screenW = width > 0 && isFinite(width) ? Math.round(width) : 0
        onResolved(profile, resolveWatchHomeSize(info), shortRect, hasInfo, screenW)
      },
      fail: () => onResolved(DEFAULT_LAYOUT, 'standard', false, false, 0)
    })
  } catch (_) {
    onResolved(DEFAULT_LAYOUT, 'standard', false, false, 0)
  }
}
