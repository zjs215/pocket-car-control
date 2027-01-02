const fs = require('fs')
const path = require('path')
const { execSync } = require('child_process')

const bandDir = path.resolve(__dirname, '..')
const stageRoot = path.join(bandDir, '.lite-build')
const stageDir = path.join(stageRoot, 'lite')
const srcDir = path.join(bandDir, 'src')
const stageSrc = path.join(stageDir, 'src')
const stageRoundCommon = path.join(stageDir, 'common-round')

// Hard budgets for Lite RPK:
// - Total compressed RPK must stay <= 512 KiB (524,288 B) for low-memory Vela bands.
// - Every individual ZIP entry's uncompressed size must stay <= 250 KiB (256,000 B),
//   leaving a 6 KiB safety margin below the ~256 KB (262,144 B) single-file unpack ceiling
//   on Xiaomi Smart Band 11 NFC (miwear.watch.q66) new firmware installer.
const LITE_MAX_RPK_BYTES = 512 * 1024
const LITE_MAX_ENTRY_UNCOMPRESSED_BYTES = 250 * 1024

function verifyLiteRpkSizeBudgets(rpkPath) {
  const zipBuf = fs.readFileSync(rpkPath)
  if (zipBuf.length > LITE_MAX_RPK_BYTES) {
    throw new Error(
      `Lite RPK size budget exceeded: ${path.basename(rpkPath)} is ${zipBuf.length} B `
      + `(limit ${LITE_MAX_RPK_BYTES} B / 512 KiB)`
    )
  }
  let eocd = -1
  for (let i = zipBuf.length - 22; i >= Math.max(0, zipBuf.length - 65557); i--) {
    if (zipBuf.readUInt32LE(i) === 0x06054b50) {
      eocd = i
      break
    }
  }
  if (eocd < 0) {
    throw new Error(`Invalid Lite RPK ZIP archive (missing EOCD): ${rpkPath}`)
  }
  const cdCount = zipBuf.readUInt16LE(eocd + 10)
  let cdOffset = zipBuf.readUInt32LE(eocd + 16)
  let largestName = ''
  let largestBytes = 0
  const oversized = []
  for (let n = 0; n < cdCount; n++) {
    if (zipBuf.readUInt32LE(cdOffset) !== 0x02014b50) {
      throw new Error(`Invalid ZIP central directory signature at offset ${cdOffset} in ${rpkPath}`)
    }
    const uncompBytes = zipBuf.readUInt32LE(cdOffset + 24)
    const nameLen = zipBuf.readUInt16LE(cdOffset + 28)
    const extraLen = zipBuf.readUInt16LE(cdOffset + 30)
    const commentLen = zipBuf.readUInt16LE(cdOffset + 32)
    const name = zipBuf.slice(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8')
    if (uncompBytes > largestBytes) {
      largestBytes = uncompBytes
      largestName = name
    }
    if (uncompBytes > LITE_MAX_ENTRY_UNCOMPRESSED_BYTES) {
      oversized.push(`${name} (${uncompBytes} B / ${(uncompBytes / 1024).toFixed(1)} KiB)`)
    }
    cdOffset += 46 + nameLen + extraLen + commentLen
  }
  if (oversized.length > 0) {
    throw new Error(
      `Lite RPK single-entry uncompressed size budget (${LITE_MAX_ENTRY_UNCOMPRESSED_BYTES} B / 250 KiB, `
      + `q66 256 KB installer ceiling) exceeded in ${path.basename(rpkPath)}: ${oversized.join(', ')}`
    )
  }
  return { totalBytes: zipBuf.length, largestName, largestBytes }
}

function fullOnlyClass(cls) {
  return cls.endsWith('-day') || cls.includes('-day-')
    || cls.startsWith('theme-') || cls.startsWith('settings-')
    || cls.startsWith('flat-') || cls.startsWith('square-')
    || cls.startsWith('sb-cperim-') || cls.startsWith('sb-range-') || cls === 'range-sb-clear'
    || cls === 'vehicle-picker-settings' || cls === 'vehicle-picker-sheet-dial'
}

function roundOnlyClass(cls) {
  return cls.startsWith('round-') || cls.startsWith('ring-arc-') || cls.startsWith('ring-tick-')
    || cls.endsWith('-circle') || cls.includes('-circle-')
}

function rectOnlyClass(cls) {
  return cls.startsWith('sb-perim-') || cls.startsWith('sb-parc') || cls.startsWith('sb-cap-')
    || cls.startsWith('sb-crown-') || cls.startsWith('sb-watch-') || cls.startsWith('sb-halo-')
    || cls.startsWith('sb-pill-') || cls.startsWith('sb-fill-') || cls.startsWith('sb-badge-')
    || cls.endsWith('-capsule') || cls.includes('-capsule-') || cls.startsWith('cap-label-')
}

function litePageStyles(cssText) {
  const rectRules = []
  const roundRules = []
  let i = 0
  while (i < cssText.length) {
    while (i < cssText.length && /\s/.test(cssText[i])) i++
    if (i >= cssText.length) break
    if (cssText.slice(i, i + 2) === '/*') {
      const end = cssText.indexOf('*/', i + 2)
      i = end === -1 ? cssText.length : end + 2
      continue
    }
    const open = cssText.indexOf('{', i)
    if (open === -1) break
    const close = cssText.indexOf('}', open + 1)
    if (close === -1) break
    const selectorRaw = cssText.slice(i, open).trim()
    const body = cssText.slice(open, close + 1)
    i = close + 1
    const rectSelectors = []
    const roundSelectors = []
    for (const raw of selectorRaw.split(',')) {
      const selector = raw.trim()
      if (!selector) continue
      const classes = (selector.match(/\.[a-zA-Z0-9_-]+/g) || []).map(c => c.slice(1))
      if (classes.some(fullOnlyClass)) continue
      if (!classes.some(roundOnlyClass)) rectSelectors.push(selector)
      if (!classes.some(rectOnlyClass)) roundSelectors.push(selector)
    }
    if (rectSelectors.length) rectRules.push(rectSelectors.join(', ') + ' ' + body)
    if (roundSelectors.length) roundRules.push(roundSelectors.join(', ') + ' ' + body)
  }
  return { rect: rectRules.join('\n') + '\n', round: roundRules.join('\n') + '\n' }
}

const LITE_ONLINE_THEME_STUB = [
  "export const THEME_ASSET = 'theme_asset'",
  "export const THEME_SYNC_FEATURE = 'theme_sync_status'",
  'export const THEME_CHUNK_RETRIES = 0',
  'export function validThemeToken() { return false }',
  'export function readOnlineTheme() { return null }',
  'export function sameOnlineTheme() { return false }',
  "export function onlineThemeFile() { return '' }",
  'export function createThemeTransfer() { return null }',
  'export function themeRequest() { return {} }',
  'export function acceptThemeChunk() { return null }',
  'export function saveThemeImage(_t, _b, _s, onFailure) { if (onFailure) onFailure() }',
  ''
].join('\n')

const LITE_THEME_STUB = [
  "export const THEME_IDS = ['classic']",
  "export const THEME_NAMES = ['经典']",
  "export const CLASSIC_THEME = { themeId: 'classic', mode: 'schedule', variant: 'day', dayStartMinute: 360, nightStartMinute: 1080 }",
  'export function readTheme() { return null }',
  'export function parseThemeStorage(value) { try { return JSON.parse(value) } catch (_) { return null } }',
  "export function themeVariant() { return 'night' }",
  'export function themeDelay() { return 0 }',
  "export function themeImage() { return '' }",
  "export function themeTimeLabel() { return '06:00' }",
  ''
].join('\n')

const LITE_RECT_CIRCULAR_RING_STUB = [
  'export function isChargingMotionText(motion) {',
  "  const value = typeof motion === 'string' ? motion.trim() : ''",
  '  if (!value) return false',
  "  const cleaned = value.replace(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g, '')",
  '  return /正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|\\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/.test(cleaned)',
  '}',
  'const DISABLED_RING = {',
  "  enabled: false, hasTelemetry: false, style: 'none', renderStyle: 'none', roundLayout: 'classic_stack',",
  "  channel: 'ev', primaryPct: 0, secondaryPct: -1, secondaryRenderPct: 0, state: 'normal',",
  "  primaryLow: false, secondaryLow: false, primaryColor: '#34d399', secondaryColor: '#60a5fa',",
  "  trackColor: '#223349', badgeText: '', badgeColor: '#34d399', activeSegments: 0, totalSegments: 18, ticks: []",
  '}',
  'export function createDisabledOuterRingSpec() { return DISABLED_RING }',
  'export function resolveVelaOuterRingSpec() { return DISABLED_RING }',
  'export function buildVelaOrbitalSlots() { return [] }',
  ''
].join('\n')

const LITE_ROUND_SQUARE_BAND_STUB = [
  'const DISABLED_SB = {',
  "  enabled: false, perimeterEnabled: false, hasTelemetry: false, profile: 'circle',",
  "  sqStyle: 'none', sqLayout: 'classic', bdStyle: 'none', bdCar: 'standard', renderStyle: 'none',",
  '  isHalo: false, isPerimeterRing: false, isDualRail: false, isCrownArc: false, isSidePillar: false,',
  '  isDualChannel: false, crownTopShow: false, crownBottomShow: false,',
  "  crownTopShapeClass: 'sb-crown-rect-top', crownBottomShapeClass: 'sb-crown-rect-bottom',",
  '  crownSingleShow: false, crownDualShow: false,',
  "  crownSingleShapeClass: 'sb-crown-rect-top', crownLeftShapeClass: 'sb-crown-rect-top', crownRightShapeClass: 'sb-crown-rect-bottom',",
  "  showWatchBar: false, channel: 'ev', primaryPct: 0, secondaryPct: -1, secondaryRenderPct: 0, leftPct: 0, rightPct: 0,",
  "  state: 'normal', primaryLow: false, secondaryLow: false, primaryTone: 'ev', secondaryTone: 'ev',",
  "  primaryColor: '#34d399', secondaryColor: '#38bdf8', trackColor: '#192b40',",
  "  primaryFillClass: 'sb-fill-ev', secondaryFillClass: 'sb-fill-ev',",
  "  haloFrameClass: '', watchMileageClass: '', prefersCropCar: false, scrollCarClass: '', watchCarClass: '', flatCarClass: '',",
  "  badgeText: '', badgeColor: '#4ade80', badgeToneClass: 'sb-badge-ev',",
  "  badgePrimaryText: '', badgeSecondaryText: '', badgeBottomText: '',",
  "  badgePrimaryClass: 'sb-pill-ev', badgeSecondaryClass: '', badgeBottomClass: '',",
  '  perim: {}, cardPerim: {}',
  '}',
  'export function createDisabledSquareBandSpec() { return DISABLED_SB }',
  'export function resolveVelaSquareBandSpec() { return DISABLED_SB }',
  'export function buildVelaSquareHudSlots() { return [] }',
  ''
].join('\n')

fs.rmSync(stageRoot, { recursive: true, force: true })
fs.mkdirSync(stageSrc, { recursive: true })
fs.mkdirSync(stageRoundCommon, { recursive: true })

fs.copyFileSync(path.join(bandDir, 'package.json'), path.join(stageDir, 'package.json'))
if (fs.existsSync(path.join(bandDir, 'quickapp.config.js'))) {
  fs.copyFileSync(path.join(bandDir, 'quickapp.config.js'), path.join(stageDir, 'quickapp.config.js'))
}
if (fs.existsSync(path.join(bandDir, 'sign'))) {
  fs.cpSync(path.join(bandDir, 'sign'), path.join(stageDir, 'sign'), { recursive: true })
}
if (fs.existsSync(path.join(bandDir, 'node_modules'))) {
  fs.symlinkSync(path.join(bandDir, 'node_modules'), path.join(stageDir, 'node_modules'), 'junction')
}

const baseManifest = JSON.parse(fs.readFileSync(path.join(srcDir, 'manifest.json'), 'utf8'))
const liteVersion = JSON.parse(fs.readFileSync(path.join(bandDir, 'lite-version.json'), 'utf8'))
const features = Array.isArray(baseManifest.features) ? baseManifest.features.slice() : []
if (!features.some(item => item && item.name === 'system.router')) {
  features.push({ name: 'system.router' })
}
const manifest = {
  ...baseManifest,
  ...liteVersion,
  features,
  router: {
    ...baseManifest.router,
    pages: {
      ...(baseManifest.router && baseManifest.router.pages),
      'pages/round': { component: 'index', path: '/round' }
    }
  }
}
fs.writeFileSync(path.join(stageSrc, 'manifest.json'), JSON.stringify(manifest, null, 2))
fs.copyFileSync(path.join(srcDir, 'app.ux'), path.join(stageSrc, 'app.ux'))
fs.mkdirSync(path.join(stageSrc, 'pages/garage'), { recursive: true })
fs.copyFileSync(path.join(srcDir, 'pages/garage/lite.ux'), path.join(stageSrc, 'pages/garage/index.ux'))
fs.mkdirSync(path.join(stageSrc, 'pages/round'), { recursive: true })
const liteRoundUx = fs.readFileSync(path.join(srcDir, 'pages/garage/lite-round.ux'), 'utf8')
  .replace(/from '\.\.\/\.\.\/common\//g, "from '../../../common-round/")
  .replace(/@import '\.\.\/\.\.\/common\//g, "@import '../../../common-round/")
fs.writeFileSync(path.join(stageSrc, 'pages/round/index.ux'), liteRoundUx)

// Copy common scripts and icons without bundled theme wallpapers, day icons, or dead Lite modules.
const stageCommon = path.join(stageSrc, 'common')
fs.mkdirSync(stageCommon, { recursive: true })
const styles = litePageStyles(fs.readFileSync(path.join(srcDir, 'common', 'garage-base.css'), 'utf8'))
for (const entry of fs.readdirSync(path.join(srcDir, 'common'), { withFileTypes: true })) {
  const from = path.join(srcDir, 'common', entry.name)
  const to = path.join(stageCommon, entry.name)
  if (entry.isFile()) {
    if (entry.name === 'sha256.js' || entry.name === 'online-theme.js' || entry.name === 'theme.js'
        || entry.name === 'garage-base.css') continue
    if (entry.name === 'garage-page.js') {
      const rawPageJs = fs.readFileSync(from, 'utf8')
      const rectPageJs = rawPageJs
        .replace('const LITE = !!options.lite', 'const LITE = true')
        .replace('const LITE_ROUND_PAGE = LITE && !!options.liteRoundPage', 'const LITE_ROUND_PAGE = false')
      fs.writeFileSync(to, rectPageJs)
      const roundPageJs = rawPageJs
        .replace("import manifest from '../manifest.json'", "import manifest from '../src/manifest.json'")
        .replace('const LITE = !!options.lite', 'const LITE = true')
        .replace('const LITE_ROUND_PAGE = LITE && !!options.liteRoundPage', 'const LITE_ROUND_PAGE = true')
      fs.writeFileSync(path.join(stageRoundCommon, entry.name), roundPageJs)
      continue
    }
    if (entry.name !== 'circular-ring.js') {
      fs.copyFileSync(from, to)
    }
    if (entry.name !== 'square-band-dial.js') {
      fs.copyFileSync(from, path.join(stageRoundCommon, entry.name))
    }
    continue
  }
  if (entry.name === 'themes' || entry.name === 'day-icons') continue
  fs.cpSync(from, to, {
    recursive: true,
    filter: item => {
      const base = path.basename(item)
      const normalized = item.replace(/\\/g, '/')
      return base !== 'back.png' && !normalized.includes('/confirm-icons/day')
    }
  })
}

fs.writeFileSync(path.join(stageCommon, 'online-theme.js'), LITE_ONLINE_THEME_STUB)
fs.writeFileSync(path.join(stageCommon, 'theme.js'), LITE_THEME_STUB)
fs.writeFileSync(path.join(stageCommon, 'circular-ring.js'), LITE_RECT_CIRCULAR_RING_STUB)
fs.writeFileSync(path.join(stageCommon, 'garage-base.css'), styles.rect)

fs.writeFileSync(path.join(stageRoundCommon, 'online-theme.js'), LITE_ONLINE_THEME_STUB)
fs.writeFileSync(path.join(stageRoundCommon, 'theme.js'), LITE_THEME_STUB)
fs.writeFileSync(path.join(stageRoundCommon, 'square-band-dial.js'), LITE_ROUND_SQUARE_BAND_STUB)
fs.writeFileSync(path.join(stageRoundCommon, 'garage-base.css'), styles.round)

fs.writeFileSync(path.join(stageCommon, 'lite-router.js'), [
  'export function redirectToLiteRound() {',
  '  try {',
  "    const router = require('@system.router')",
  "    if (!router || typeof router.replace !== 'function') return false",
  "    router.replace({ uri: '/round' })",
  '    return true',
  '  } catch (_) {',
  '    return false',
  '  }',
  '}',
  ''
].join('\n'))

const aiotBin = path.join(bandDir, 'node_modules/.bin', process.platform === 'win32' ? 'aiot.cmd' : 'aiot')
execSync(`"${aiotBin}" build`, { cwd: stageDir, stdio: 'inherit' })

const builtRpk = path.join(stageDir, 'dist', `${manifest.package}.debug.${manifest.versionName}.rpk`)
const outDist = path.join(bandDir, 'dist')
fs.mkdirSync(outDist, { recursive: true })
const outRpk = path.join(outDist, `${manifest.package}.lite.${manifest.versionName}.rpk`)
fs.copyFileSync(builtRpk, outRpk)

for (const route of ['pages/garage', 'pages/round']) {
  const outBuildJsDir = path.join(bandDir, 'build-lite', route)
  fs.mkdirSync(outBuildJsDir, { recursive: true })
  fs.copyFileSync(path.join(stageDir, 'build', route, 'index.js'), path.join(outBuildJsDir, 'index.js'))
}

fs.rmSync(stageRoot, { recursive: true, force: true })
const audit = verifyLiteRpkSizeBudgets(outRpk)
console.log(
  `Lite RPK built: ${outRpk} (${audit.totalBytes} B; max entry ${audit.largestName} = `
  + `${audit.largestBytes} B / ${(audit.largestBytes / 1024).toFixed(1)} KiB, `
  + `limit ${LITE_MAX_ENTRY_UNCOMPRESSED_BYTES} B / 250 KiB)`
)
