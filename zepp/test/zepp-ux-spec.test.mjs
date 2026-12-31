import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import vm from 'node:vm'
import zlib from 'node:zlib'
import { fileURLToPath } from 'node:url'

import {
  THEME_IDS,
  formatHeroFooterStatus,
  groupSlotRows,
  resolveCircularOuterRingSpec,
  resolveSquareWatchDialSpec,
  resolveThemePalette,
  themeSwatchById
} from '../shared/appearance.mjs'
import {
  computeOrbitalButtonCenters,
  createZeppGarageController
} from '../shared/zepp-garage-controller.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const zeppRoot = path.resolve(__dirname, '..')

function srgbChannelToLinear(c) {
  const s = c / 255
  return s <= 0.04045 ? (s / 12.92) : Math.pow((s + 0.055) / 1.055, 2.4)
}

function relativeLuminance(hexColor) {
  const r = (hexColor >> 16) & 0xff
  const g = (hexColor >> 8) & 0xff
  const b = hexColor & 0xff
  return 0.2126 * srgbChannelToLinear(r) + 0.7152 * srgbChannelToLinear(g) + 0.0722 * srgbChannelToLinear(b)
}

function contrastRatio(hexA, hexB) {
  const l1 = relativeLuminance(hexA)
  const l2 = relativeLuminance(hexB)
  const lighter = Math.max(l1, l2)
  const darker = Math.min(l1, l2)
  return (lighter + 0.05) / (darker + 0.05)
}

function decodePngRgba(filePath) {
  const buf = fs.readFileSync(filePath)
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  assert.equal(buf.subarray(0, 8).equals(sig), true, `invalid PNG signature: ${filePath}`)
  let offset = 8
  let width = 0
  let height = 0
  let bitDepth = 0
  let colorType = 0
  const idatChunks = []

  while (offset < buf.length) {
    const len = buf.readUInt32BE(offset)
    const type = buf.toString('ascii', offset + 4, offset + 8)
    const data = buf.subarray(offset + 8, offset + 8 + len)
    offset += 12 + len
    if (type === 'IHDR') {
      width = data.readUInt32BE(0)
      height = data.readUInt32BE(4)
      bitDepth = data[8]
      colorType = data[9]
    } else if (type === 'IDAT') {
      idatChunks.push(data)
    } else if (type === 'IEND') {
      break
    }
  }

  assert.equal(bitDepth, 8, `expected 8-bit PNG: ${filePath}`)
  assert.equal(colorType, 6, `expected RGBA PNG (colorType 6): ${filePath}`)
  const raw = zlib.inflateSync(Buffer.concat(idatChunks))
  const bpp = 4
  const stride = width * bpp
  const pixels = Buffer.alloc(height * stride)

  function paeth(a, b, c) {
    const p = a + b - c
    const pa = Math.abs(p - a)
    const pb = Math.abs(p - b)
    const pc = Math.abs(p - c)
    if (pa <= pb && pa <= pc) return a
    return pb <= pc ? b : c
  }

  let srcPos = 0
  for (let y = 0; y < height; y++) {
    const filter = raw[srcPos++]
    const rowStart = y * stride
    const prevRowStart = (y - 1) * stride
    for (let x = 0; x < stride; x++) {
      const byte = raw[srcPos++]
      const left = x >= bpp ? pixels[rowStart + x - bpp] : 0
      const up = y > 0 ? pixels[prevRowStart + x] : 0
      const upLeft = (y > 0 && x >= bpp) ? pixels[prevRowStart + x - bpp] : 0
      let recon = byte
      if (filter === 1) recon = (byte + left) & 0xff
      else if (filter === 2) recon = (byte + up) & 0xff
      else if (filter === 3) recon = (byte + Math.floor((left + up) / 2)) & 0xff
      else if (filter === 4) recon = (byte + paeth(left, up, upLeft)) & 0xff
      pixels[rowStart + x] = recon
    }
  }

  return { width, height, pixels }
}

test('Zepp OS Designer Self-Checklist: all 84 bundled PNG icons are 40x40 RGBA with >=2px blank transparent safe margin', () => {
  let checkedCount = 0
  for (const target of ['round', 'square']) {
    for (const dir of ['icons', 'day-icons']) {
      const folder = path.join(zeppRoot, 'assets', target, dir)
      const files = fs.readdirSync(folder).filter((f) => f.endsWith('.png')).sort()
      assert.equal(files.length, 21, `expected 21 bundled icons in ${target}/${dir}`)
      for (const file of files) {
        const fullPath = path.join(folder, file)
        const { width, height, pixels } = decodePngRgba(fullPath)
        assert.equal(width, 40, `${target}/${dir}/${file} width must be 40`)
        assert.equal(height, 40, `${target}/${dir}/${file} height must be 40`)
        for (let y = 0; y < height; y++) {
          for (let x = 0; x < width; x++) {
            if (x < 2 || x >= width - 2 || y < 2 || y >= height - 2) {
              const alpha = pixels[(y * width + x) * 4 + 3]
              assert.equal(
                alpha,
                0,
                `Zepp OS 2px icon safe margin violated at (${x},${y}) alpha=${alpha} in ${target}/${dir}/${file}`
              )
            }
          }
        }
        checkedCount++
      }
    }
  }
  assert.equal(checkedCount, 84)
})

test('Zepp OS v3+ Color Specification: AMOLED pure-black night canvas and >=3:1 contrast across all 6 scenes', () => {
  for (const themeId of THEME_IDS) {
    const night = resolveThemePalette({ themeId, mode: 'fixed', variant: 'night' }, 'night')
    assert.equal(night.bg, 0x000000, `${themeId} night palette should use pure AMOLED black 0x000000`)
    assert.ok(contrastRatio(night.ink, night.heroBg) >= 4.5, `${themeId} night ink/heroBg contrast < 4.5`)
    assert.ok(contrastRatio(night.ink, night.cardBg) >= 4.5, `${themeId} night ink/cardBg contrast < 4.5`)
    assert.ok(contrastRatio(night.subInk, night.cardBg) >= 3.0, `${themeId} night subInk/cardBg contrast < 3.0`)
    assert.ok(contrastRatio(night.accent, night.cardBg) >= 3.0, `${themeId} night accent/cardBg contrast < 3.0`)
    assert.equal(typeof themeSwatchById(themeId, false), 'number')

    const day = resolveThemePalette({ themeId, mode: 'fixed', variant: 'day' }, 'day')
    assert.ok(contrastRatio(day.ink, day.heroBg) >= 4.5, `${themeId} day ink/heroBg contrast < 4.5`)
    assert.ok(contrastRatio(day.ink, day.cardBg) >= 4.5, `${themeId} day ink/cardBg contrast < 4.5`)
    assert.ok(contrastRatio(day.subInk, day.cardBg) >= 3.0, `${themeId} day subInk/cardBg contrast < 3.0`)
    assert.ok(contrastRatio(day.accent, day.cardBg) >= 3.0, `${themeId} day accent/cardBg contrast < 3.0`)
  }
})

test('Zepp OS Bento row grouping and hero status formatter eliminate multi-row squeeze and duplicate offline cache strings', () => {
  const mkSlots = (n) => Array.from({ length: n }, (_, i) => ({ id: `s${i}`, label: `操作${i}` }))
  assert.deepEqual(groupSlotRows(mkSlots(1)).map((r) => r.tiles.length), [1])
  assert.deepEqual(groupSlotRows(mkSlots(2)).map((r) => r.tiles.length), [2])
  assert.deepEqual(groupSlotRows(mkSlots(3)).map((r) => r.tiles.length), [2, 1])
  assert.deepEqual(groupSlotRows(mkSlots(4)).map((r) => r.tiles.length), [2, 2])
  assert.deepEqual(groupSlotRows(mkSlots(5)).map((r) => r.tiles.length), [3, 2])
  assert.deepEqual(groupSlotRows(mkSlots(6)).map((r) => r.tiles.length), [3, 3])

  // Exact duplicate offline string scenario from user photo ("当前为离线缓存车况" + "缓存 · 更新于 12/31 10:12 · 点此刷新")
  const offline = formatHeroFooterStatus({
    isCached: true,
    refreshing: false,
    toastText: '',
    updatedText: '缓存 · 更新于 12/31 10:12 · 点此刷新'
  })
  assert.equal(offline.text, '离线缓存 · 12/31 10:12')
  assert.equal(offline.highlight, false)
  assert.equal(offline.text.includes('点此刷新'), false)

  const liveJustNow = formatHeroFooterStatus({
    isCached: false,
    refreshing: false,
    toastText: '',
    updatedText: '刚刚 · 点此刷新'
  })
  assert.equal(liveJustNow.text, '刚刚更新')
})

function instantiateIndexPageHarness(deviceSpec) {
  const createdWidgets = []
  const designWidth = deviceSpec.isRound ? 480 : 390
  const pxFn = (val) => Math.round((val * deviceSpec.width) / designWidth)

  let pageDef = null
  const pageSrc = fs.readFileSync(path.join(zeppRoot, 'pages', 'index.js'), 'utf8')
  const transformed = pageSrc
    .replace(/^import[\s\S]*?from\s+['"][^'"]+['"]\s*$/gm, '')
    .replace(/^Page\(/m, '__capturePage(')

  const widgetTypes = {
    FILL_RECT: 'FILL_RECT',
    STROKE_RECT: 'STROKE_RECT',
    TEXT: 'TEXT',
    IMG: 'IMG',
    BUTTON: 'BUTTON',
    ARC: 'ARC'
  }
  const alignConsts = {
    LEFT: 'LEFT',
    RIGHT: 'RIGHT',
    CENTER_H: 'CENTER_H',
    CENTER_V: 'CENTER_V'
  }
  const textStyleConsts = {
    NONE: 0,
    WRAP: 1,
    ELLIPSIS: 2
  }

  const sandbox = {
    Math,
    Number,
    String,
    Boolean,
    Array,
    Object,
    Date,
    RegExp,
    isFinite,
    __capturePage(def) { pageDef = def },
    createWidget(type, props) {
      const node = {
        type,
        props: Object.assign({}, props),
        listeners: {},
        deleted: false,
        addEventListener(evt, fn) { this.listeners[evt] = fn },
        setProperty(_propId, nextProps) { Object.assign(this.props, nextProps) }
      }
      createdWidgets.push(node)
      return node
    },
    deleteWidget(node) {
      if (node) node.deleted = true
    },
    widget: widgetTypes,
    align: alignConsts,
    text_style: textStyleConsts,
    event: { CLICK_DOWN: 'CLICK_DOWN', CLICK_UP: 'CLICK_UP', CLICK_OUT: 'CLICK_OUT' },
    prop: { MORE: 'MORE' },
    setStatusBarVisible() {},
    getTextLayout: undefined,
    getDeviceInfo: () => ({
      width: deviceSpec.width,
      height: deviceSpec.height,
      screenShape: deviceSpec.isRound ? 1 : 0,
      deviceName: deviceSpec.name,
      deviceSource: 9765120
    }),
    SCREEN_SHAPE_ROUND: 1,
    localStorage: { getItem: () => '', setItem: () => {} },
    Vibrator: function () {
      this.stop = () => {}
      this.setMode = () => {}
      this.start = () => {}
    },
    VIBRATOR_SCENE_SHORT_LIGHT: 1,
    setPageBrightTime() {},
    resetPageBrightTime() {},
    px: pxFn,
    onGesture() {},
    offGesture() {},
    GESTURE_LEFT: 1,
    GESTURE_RIGHT: 2,
    formatHeroFooterStatus,
    themeSwatchById,
    computeOrbitalButtonCenters,
    createZeppGarageController,
    getApp: () => ({ globalData: { packageInfo: { version: { name: '1.0.0', code: 8 } } } })
  }

  vm.runInNewContext(transformed, sandbox, { filename: 'pages/index.js' })
  assert.ok(pageDef, 'Page definition should be captured')

  const instance = Object.assign({}, pageDef, {
    state: {
      widgets: [],
      controller: {
        openSettings() {},
        closeSettings() {},
        openVehiclePicker() {},
        closeVehiclePicker() {},
        openSettingsFromPicker() {},
        selectVehicle() {},
        cycleNextVehicle() {},
        openThemeEditor() {},
        closeThemeEditor() {},
        selectThemeSource() {},
        setLongPressEnabled() {},
        setHapticsEnabled() {},
        unpairFromPhone() {},
        tapPairingAction() {},
        tapOpenPhone() {},
        tapRefresh() {},
        tapSlot() {},
        holdStart() {},
        holdCancel() {},
        dismissConfirm() {},
        confirmExecute() {},
        getState() { return instance.state.lastView || {} }
      },
      callHandler: null,
      screenWidth: deviceSpec.width,
      screenHeight: deviceSpec.height,
      isRound: deviceSpec.isRound,
      lastView: null
    }
  })

  return {
    render(viewState) {
      createdWidgets.length = 0
      instance.renderView(viewState)
      return createdWidgets.filter((w) => !w.deleted)
    }
  }
}

function estimateRenderedTextBounds(props) {
  const str = String(props.text || '')
  const fontSize = props.text_size || 20
  let estW = 0
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i)
    if (code === 32) estW += fontSize * 0.30
    else if (code >= 48 && code <= 57) estW += fontSize * 0.60
    else if (code < 128) estW += fontSize * 0.56
    else estW += fontSize * 1.0
  }
  const drawW = Math.min(props.w, Math.ceil(estW))
  let drawX = props.x
  if (props.align_h === 'CENTER_H') {
    drawX = props.x + Math.max(0, Math.floor((props.w - drawW) / 2))
  } else if (props.align_h === 'RIGHT') {
    drawX = props.x + Math.max(0, props.w - drawW)
  }
  const drawH = Math.min(props.h, Math.ceil(fontSize * 1.05))
  const drawY = props.align_v === 'CENTER_V'
    ? (props.y + Math.max(0, Math.floor((props.h - drawH) / 2)))
    : props.y
  return { x: drawX, y: drawY, w: drawW, h: drawH, radius: 0 }
}

function checkRoundedScreenBounds(box, screenW, screenH, screenCornerR, isRound, tolerancePx = 0) {
  const rw = Math.max(0, Math.min(box.radius || 0, box.w / 2, box.h / 2))
  if (box.x < -tolerancePx || box.y < -tolerancePx || box.x + box.w > screenW + tolerancePx || box.y + box.h > screenH + tolerancePx) {
    return `out of linear screen bounds [0..${screenW}, 0..${screenH}]: (${box.x},${box.y},${box.w}x${box.h})`
  }
  if (isRound) {
    const cx = screenW / 2
    const cy = screenH / 2
    const R = Math.min(screenW, screenH) / 2
    const corners = [
      [box.x + rw, box.y + rw],
      [box.x + box.w - rw, box.y + rw],
      [box.x + rw, box.y + box.h - rw],
      [box.x + box.w - rw, box.y + box.h - rw]
    ]
    for (const [px0, py0] of corners) {
      const dist = Math.hypot(px0 - cx, py0 - cy) + rw
      if (dist > R + tolerancePx) {
        return `protrudes outside circular bezel R=${R} by ${(dist - R).toFixed(1)}px at (${px0},${py0}) r=${rw}`
      }
    }
    return null
  }

  // Square screen with rounded physical corners of radius screenCornerR (e.g. R=86px on 390x450)
  const Rs = screenCornerR
  const quadrants = [
    { cx: Rs, cy: Rs, sx: -1, sy: -1, wx: box.x + rw, wy: box.y + rw },
    { cx: screenW - Rs, cy: Rs, sx: 1, sy: -1, wx: box.x + box.w - rw, wy: box.y + rw },
    { cx: Rs, cy: screenH - Rs, sx: -1, sy: 1, wx: box.x + rw, wy: box.y + box.h - rw },
    { cx: screenW - Rs, cy: screenH - Rs, sx: 1, sy: 1, wx: box.x + box.w - rw, wy: box.y + box.h - rw }
  ]
  for (const q of quadrants) {
    const dx = (q.wx - q.cx) * q.sx
    const dy = (q.wy - q.cy) * q.sy
    if (dx > 0 && dy > 0) {
      const dist = Math.hypot(dx, dy) + rw
      if (dist > Rs + tolerancePx) {
        return `clipped by square bezel corner R=${Rs} by ${(dist - Rs).toFixed(1)}px at (${q.wx},${q.wy}) r=${rw}`
      }
    }
  }
  return null
}

function buildMockViewState(overrides = {}) {
  const isRound = !!overrides.isRound
  const palette = resolveThemePalette({ themeId: 'classic', mode: 'fixed', variant: 'night' }, 'night')
  const slots = overrides.slots || [
    { id: 'lock', label: '车锁', hint: '未连接', icon: 'icons/lock.png', ready: false, active: false, loading: false },
    { id: 'trunk', label: '后备箱', hint: '未连接', icon: 'icons/trunk.png', ready: false, active: false, loading: false }
  ]
  const energyItems = overrides.energyItems || []
  const base = {
    isRound,
    palette,
    themeDay: false,
    textScale: 'M',
    showSettings: true,
    showTitle: true,
    canSwitchVehicles: false,
    vehicleName: 'Xiaomi Su5',
    vehicleTitleDisplay: 'Xiaomi Su5',
    connectionOnline: false,
    bridgeState: 'checking',
    connectionText: '握手中',
    holdingAction: '',
    holdProgress: 0,
    needsPairingCard: false,
    needsSetupCard: false,
    confirmVisible: false,
    vehiclePickerOpen: false,
    themeEditorOpen: false,
    settingsOpen: false,
    heroValue: '439',
    heroUnit: 'km',
    motion: '',
    motionDotColor: 0x53b9f5,
    parkingSpot: '',
    isCached: true,
    refreshing: false,
    toastText: '',
    updatedText: '缓存 · 更新于 12/31 10:12 · 点此刷新',
    energyItems,
    slots,
    slotRows: groupSlotRows(slots),
    longPressEnabled: false,
    hapticsEnabled: true,
    followPhoneTheme: true,
    activeThemeId: 'classic',
    themeSummary: '跟随手机 · 经典',
    themeScenes: [
      { id: 'classic', name: '经典' },
      { id: 'sky', name: '蓝天与星空' }
    ],
    versionText: '口袋车控 Zepp v1.0.0 (8)',
    outerRing: null,
    squareDial: null
  }
  return Object.assign(base, overrides)
}

test('Zepp OS physical rounded-bezel safe-area geometry: zero corner clipping across Square (R=86/69/106) & Round (R=240/233/180) screens', () => {
  const devices = [
    // Exact hardware geometry of Amazfit Bip 6 / Active 2 Square / GTS 4 (from user's real watch photo)
    { name: 'Amazfit Active 2 Square (390x450 R=86)', width: 390, height: 450, cornerR: 86, isRound: false },
    { name: 'Amazfit Bip 5 (320x380 R=69)', width: 320, height: 380, cornerR: 69, isRound: false },
    { name: 'Amazfit Bip Max (432x514 R=106)', width: 432, height: 514, cornerR: 106, isRound: false },
    { name: 'Amazfit Balance / T-Rex 3 (480x480 R=240)', width: 480, height: 480, cornerR: 240, isRound: true },
    { name: 'Amazfit GTR 4 / Active 2 Round (466x466 R=233)', width: 466, height: 466, cornerR: 233, isRound: true },
    { name: 'Amazfit Active Edge (360x360 R=180)', width: 360, height: 360, cornerR: 180, isRound: true }
  ]

  const sixSlots = [
    { id: 'lock', label: '解锁', hint: '当前已锁', icon: 'icons/lock.png', ready: true, active: false },
    { id: 'climate', label: '开空调', hint: '已开启', icon: 'icons/climate.png', ready: true, active: true },
    { id: 'trunk', label: '后备箱', hint: '', icon: 'icons/trunk.png', ready: true, active: false },
    { id: 'find', label: '寻车', hint: '', icon: 'icons/find.png', ready: true, active: false },
    { id: 'window_vent', label: '窗微开', hint: '', icon: 'icons/window_vent.png', ready: true, active: false },
    { id: 'sentry', label: '哨兵', hint: '', icon: 'icons/sentry.png', ready: true, active: false }
  ]
  const dualEnergy = [
    { id: 'electric', text: '电 84% · 185 km', percent: 84, hasBar: true },
    { id: 'fuel', text: '油 72% · 640 km', percent: 72, hasBar: true }
  ]

  for (const dev of devices) {
    const harness = instantiateIndexPageHarness(dev)
    const scenarios = [
      { label: 'user-photo-offline-2slots', view: buildMockViewState({ isRound: dev.isRound }) },
      { label: 'online-4slots-dual-energy', view: buildMockViewState({
        isRound: dev.isRound,
        connectionOnline: true,
        connectionText: '已连接',
        isCached: false,
        heroValue: '825',
        motion: '已驻车',
        energyItems: dualEnergy,
        slots: sixSlots.slice(0, 4),
        slotRows: groupSlotRows(sixSlots.slice(0, 4))
      }) },
      { label: 'online-3slots-asymmetric', view: buildMockViewState({
        isRound: dev.isRound,
        connectionOnline: true,
        connectionText: '已连接',
        isCached: false,
        slots: sixSlots.slice(0, 3),
        slotRows: groupSlotRows(sixSlots.slice(0, 3))
      }) },
      { label: 'online-6slots-compact', view: buildMockViewState({
        isRound: dev.isRound,
        connectionOnline: true,
        connectionText: '已连接',
        isCached: false,
        slots: sixSlots,
        slotRows: groupSlotRows(sixSlots)
      }) },
      { label: 'confirm-modal', view: buildMockViewState({
        isRound: dev.isRound,
        confirmVisible: true,
        confirmTitle: '确认解锁？',
        confirmBody: '确认向 Xiaomi Su5 发送解锁指令？',
        confirmIcon: 'icons/lock-open.png'
      }) }
    ]

    if (dev.isRound) {
      const dualRing = resolveCircularOuterRingSpec(
        true,
        { ring: 'dual_split', roundLayout: 'chrono_numeral', ringCh: 'dual', ringPct: 84, ringSubPct: 72 },
        { vehicleType: 'car' },
        null,
        false
      )
      scenarios.push({
        label: 'round-dual-split-ring',
        view: buildMockViewState({
          isRound: true,
          connectionOnline: true,
          connectionText: '已连接',
          isCached: false,
          energyItems: dualEnergy,
          slots: sixSlots.slice(0, 4),
          slotRows: groupSlotRows(sixSlots.slice(0, 4)),
          outerRing: dualRing
        })
      })
      const orbitalRing = resolveCircularOuterRingSpec(
        true,
        { ring: 'ticks_360', roundLayout: 'orbital_dock', ringCh: 'ev', ringPct: 84 },
        { vehicleType: 'car' },
        null,
        false
      )
      scenarios.push({
        label: 'round-orbital-dock',
        view: buildMockViewState({
          isRound: true,
          connectionOnline: true,
          connectionText: '已连接',
          isCached: false,
          slots: sixSlots.slice(0, 5),
          slotRows: groupSlotRows(sixSlots.slice(0, 5)),
          outerRing: orbitalRing
        })
      })
    } else {
      const sqHalo = resolveSquareWatchDialSpec(
        false,
        { sqStyle: 'squircle_halo', sqLayout: 'bento_2x2', ringCh: 'dual', ringPct: 84, ringSubPct: 72 },
        { vehicleType: 'car' },
        null,
        false
      )
      scenarios.push({
        label: 'square-squircle-halo',
        view: buildMockViewState({
          isRound: false,
          connectionOnline: true,
          connectionText: '已连接',
          isCached: false,
          energyItems: dualEnergy,
          slots: sixSlots.slice(0, 4),
          slotRows: groupSlotRows(sixSlots.slice(0, 4)),
          squareDial: sqHalo
        })
      })
      const sqHud = resolveSquareWatchDialSpec(
        false,
        { sqStyle: 'dual_rail', sqLayout: 'hud_dock', ringCh: 'dual', ringPct: 84, ringSubPct: 72 },
        { vehicleType: 'car' },
        null,
        false
      )
      scenarios.push({
        label: 'square-hud-dock',
        view: buildMockViewState({
          isRound: false,
          connectionOnline: true,
          connectionText: '已连接',
          isCached: false,
          energyItems: dualEnergy,
          slots: sixSlots.slice(0, 4),
          slotRows: groupSlotRows(sixSlots.slice(0, 4)),
          squareDial: sqHud
        })
      })
    }

    for (const sc of scenarios) {
      const widgets = harness.render(sc.view)
      assert.ok(widgets.length >= 6, `${dev.name} [${sc.label}] should render widgets`)
      for (let idx = 0; idx < widgets.length; idx++) {
        const w = widgets[idx]
        const p = w.props
        // Skip full-screen background canvas FILL_RECT (x=0, y=0, w=W)
        if (idx === 0 && w.type === 'FILL_RECT' && p.x === 0 && p.y === 0) continue
        // Skip decorative perimeter strokes/arcs (explicitly disabled and concentric with outer bezel)
        if (p.enable === false && (w.type === 'ARC' || w.type === 'STROKE_RECT' || p.w <= 8 || p.h <= 8)) continue

        const box = w.type === 'TEXT'
          ? estimateRenderedTextBounds(p)
          : { x: p.x, y: p.y, w: p.w, h: p.h, radius: p.radius || 0 }
        const err = checkRoundedScreenBounds(box, dev.width, dev.height, dev.cornerR, dev.isRound)
        assert.equal(
          err,
          null,
          `${dev.name} [${sc.label}] widget#${idx} (${w.type}${p.text ? ` "${p.text}"` : ''}): ${err}`
        )
      }
    }
  }
})
