import {
  createWidget,
  deleteWidget,
  widget,
  align,
  text_style,
  event,
  prop,
  setStatusBarVisible,
  getTextLayout
} from '@zos/ui'
import { getDeviceInfo, SCREEN_SHAPE_ROUND } from '@zos/device'
import { localStorage } from '@zos/storage'
import { Vibrator, VIBRATOR_SCENE_SHORT_LIGHT } from '@zos/sensor'
import { setPageBrightTime, resetPageBrightTime } from '@zos/display'
import { px } from '@zos/utils'
import { onGesture, offGesture, GESTURE_LEFT, GESTURE_RIGHT } from '@zos/interaction'
import {
  formatHeroFooterStatus,
  themeSwatchById
} from '../shared/appearance.mjs'
import {
  computeOrbitalButtonCenters,
  createZeppGarageController
} from '../shared/zepp-garage-controller.mjs'

function safeDeviceInfo() {
  try {
    return getDeviceInfo() || {}
  } catch (_e) {
    return { width: 480, height: 480, screenShape: 1, deviceName: 'Amazfit Watch', deviceSource: 0 }
  }
}

function createHapticsAdapter() {
  let vibrator = null
  try {
    vibrator = new Vibrator()
  } catch (_e) {}
  return {
    short: function () {
      if (!vibrator) return
      try {
        vibrator.stop()
        if (typeof vibrator.setMode === 'function' && VIBRATOR_SCENE_SHORT_LIGHT !== undefined) {
          vibrator.setMode(VIBRATOR_SCENE_SHORT_LIGHT)
        }
        vibrator.start()
      } catch (_e) {}
    }
  }
}

function createStorageAdapter() {
  return {
    get: function (key) {
      try {
        return localStorage.getItem(key) || ''
      } catch (_e) {
        return ''
      }
    },
    set: function (key, value) {
      try {
        localStorage.setItem(key, String(value))
      } catch (_e) {}
    }
  }
}

function createBrightnessAdapter() {
  return {
    setKeepScreenOn: function (enabled) {
      try {
        if (enabled) setPageBrightTime({ brightTime: 90000 })
        else resetPageBrightTime()
      } catch (_e) {}
    }
  }
}

function estimateTextWidth(text, fontSize) {
  const str = String(text || '')
  if (!str) return 0
  if (typeof getTextLayout === 'function') {
    try {
      const measured = getTextLayout(str, { text_size: fontSize, text_width: 0, wrapped: 0 })
      if (measured && typeof measured.width === 'number' && measured.width > 0) {
        return Math.ceil(measured.width)
      }
    } catch (_e) {}
  }
  let width = 0
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i)
    if (code === 32) width += fontSize * 0.30
    else if (code >= 48 && code <= 57) width += fontSize * 0.60
    else if (code < 128) width += fontSize * 0.56
    else width += fontSize * 1.0
  }
  return Math.ceil(width)
}

function buildEnergySummaryText(energyItems) {
  const list = Array.isArray(energyItems) ? energyItems : []
  if (list.length === 0) return ''
  const parts = []
  for (let i = 0; i < list.length; i++) {
    const item = list[i]
    if (item && typeof item.text === 'string' && item.text.trim()) {
      parts.push(item.text.trim())
    }
  }
  return parts.join(' · ')
}

function compactSingleEnergyChannelText(item) {
  if (!item || typeof item.text !== 'string') return ''
  return item.text.trim().replace(/\s+km\b/g, 'km')
}

function compactSlotHint(rawHint, isOnline) {
  const hint = typeof rawHint === 'string' ? rawHint.trim() : ''
  if (!hint) return ''
  if (!isOnline && hint === '未连接') return '离线'
  return hint
    .replace(/^当前已锁$/, '已上锁')
    .replace(/^当前未锁$/, '未上锁')
    .replace(/^当前已开$/, '已开启')
}

function updateRectFill(rectWidget, spec, color) {
  if (!rectWidget || typeof rectWidget.setProperty !== 'function' || !prop || prop.MORE === undefined) {
    return
  }
  try {
    rectWidget.setProperty(prop.MORE, {
      x: spec.x,
      y: spec.y,
      w: spec.w,
      h: spec.h,
      radius: spec.radius || 0,
      color: color
    })
  } catch (_e) {}
}

Page({
  state: {
    widgets: [],
    controller: null,
    callHandler: null,
    screenWidth: 480,
    screenHeight: 480,
    isRound: true,
    lastView: null
  },

  onInit() {
    const info = safeDeviceInfo()
    const width = typeof info.width === 'number' && info.width > 0 ? info.width : 480
    const height = typeof info.height === 'number' && info.height > 0 ? info.height : width
    const isRound = info.screenShape === SCREEN_SHAPE_ROUND || info.screenShape === 1 || width === height
    this.state.screenWidth = width
    this.state.screenHeight = height
    this.state.isRound = isRound

    try {
      setStatusBarVisible(false)
    } catch (_e) {}

    const app = getApp()
    const globalData = (app && app._options && app._options.globalData) || (app && app.globalData) || {}
    const messageBuilder = globalData.messageBuilder
    const pkg = globalData.packageInfo || {}
    const versionObj = (pkg && pkg.version) || {}

    const self = this
    if (messageBuilder) {
      const handler = function (fullPayload) {
        if (!self.state.controller) return
        try {
          const packet = messageBuilder.buf2Json(fullPayload.payload)
          self.state.controller.onSidePush(packet)
        } catch (_e) {}
      }
      this.state.callHandler = handler
      messageBuilder.on('call', handler)
    }

    this.state.controller = createZeppGarageController({
      isRound: isRound,
      appVersion: typeof versionObj.name === 'string' && versionObj.name ? versionObj.name : '1.0.0',
      appVersionCode: typeof versionObj.code === 'number' ? versionObj.code : 8,
      deviceName: info.deviceName || info.productName || 'Amazfit 手表',
      deviceSource: typeof info.deviceSource === 'number' ? info.deviceSource : 0,
      bridge: {
        request: function (payload) {
          if (!messageBuilder) return Promise.reject(new Error('ble_unavailable'))
          return messageBuilder.request(payload, { timeout: 11000 })
        }
      },
      storage: createStorageAdapter(),
      haptics: createHapticsAdapter(),
      brightness: createBrightnessAdapter(),
      onRender: function (viewState) {
        self.renderView(viewState)
      }
    })
  },

  build() {
    const self = this
    try {
      onGesture({
        callback: function (evt) {
          const ctrl = self.state.controller
          const v = self.state.lastView
          if (!ctrl || !v) return false
          if (evt === GESTURE_LEFT) {
            return !!ctrl.handleHomeLeftSwipe()
          }
          if (evt === GESTURE_RIGHT) {
            if (v.confirmVisible) {
              ctrl.dismissConfirm()
              return true
            }
            if (v.vehiclePickerOpen) {
              ctrl.closeVehiclePicker()
              return true
            }
            if (v.themeEditorOpen) {
              ctrl.closeThemeEditor()
              return true
            }
            if (v.settingsOpen) {
              ctrl.closeSettings()
              return true
            }
          }
          return false
        }
      })
    } catch (_e) {}
    if (this.state.controller) {
      this.state.controller.onShow()
    }
  },

  onDestroy() {
    try {
      offGesture()
    } catch (_e) {}
    const app = getApp()
    const globalData = (app && app._options && app._options.globalData) || (app && app.globalData) || {}
    if (globalData.messageBuilder && this.state.callHandler) {
      try {
        globalData.messageBuilder.off('call', this.state.callHandler)
      } catch (_e) {}
      this.state.callHandler = null
    }
    if (this.state.controller) {
      this.state.controller.onDestroy()
      this.state.controller = null
    }
    this.clearWidgets()
  },

  clearWidgets() {
    const list = this.state.widgets
    for (let i = list.length - 1; i >= 0; i--) {
      try {
        deleteWidget(list[i])
      } catch (_e) {}
    }
    this.state.widgets = []
  },

  track(w) {
    if (w) this.state.widgets.push(w)
    return w
  },

  bindTapWithPress(rectWidget, rectSpec, normalColor, pressColor, targets, onTap) {
    let pressed = false
    const downFn = function () {
      pressed = true
      updateRectFill(rectWidget, rectSpec, pressColor)
    }
    const upFn = function () {
      if (pressed) {
        pressed = false
        updateRectFill(rectWidget, rectSpec, normalColor)
      }
      if (typeof onTap === 'function') onTap()
    }
    const cancelFn = function () {
      if (pressed) {
        pressed = false
        updateRectFill(rectWidget, rectSpec, normalColor)
      }
    }
    for (let i = 0; i < targets.length; i++) {
      const target = targets[i]
      if (!target || typeof target.addEventListener !== 'function') continue
      target.addEventListener(event.CLICK_DOWN, downFn)
      target.addEventListener(event.CLICK_UP, upFn)
      if (event.CLICK_OUT !== undefined) {
        target.addEventListener(event.CLICK_OUT, cancelFn)
      }
    }
  },

  renderView(v) {
    this.state.lastView = v
    this.clearWidgets()
    const W = this.state.screenWidth
    const H = this.state.screenHeight
    const isRound = this.state.isRound
    const p = v.palette
    const ctrl = this.state.controller
    if (!ctrl) return

    const outerRing = (isRound && v.outerRing && v.outerRing.enabled) ? v.outerRing : null
    const roundLayout = (isRound && v.outerRing && v.outerRing.roundLayout) ? v.outerRing.roundLayout : 'classic_stack'
    const orbitalDock = !!(isRound && roundLayout === 'orbital_dock')
    const squareDial = (!isRound && v.squareDial && v.squareDial.enabled) ? v.squareDial : null
    const squarePerimeter = !!(squareDial && squareDial.perimeterEnabled)
    const squareLayout = squareDial ? squareDial.sqLayout : 'classic'

    // Zepp OS safe margins:
    // - Square (390x450, physical corner radius R=86px..96px): body cards use 18..22px horizontal margin,
    //   while top header & bottom controls inset inside the safe rounded-bezel chord.
    // - Round (480x480, R=240px): body cards use chord-safe margins inside circular outer ring.
    const sidePad = isRound ? (outerRing ? px(56) : px(48)) : (squarePerimeter ? px(22) : px(18))
    const contentW = W - sidePad * 2
    const topPad = isRound ? (outerRing ? px(36) : px(30)) : (squarePerimeter ? px(22) : px(20))

    const isOverlay = !!(v.confirmVisible || v.vehiclePickerOpen || v.themeEditorOpen || v.settingsOpen)
    this.track(createWidget(widget.FILL_RECT, {
      x: 0,
      y: 0,
      w: W,
      h: isOverlay ? Math.max(H, px(780)) : H,
      color: p.bg
    }))

    if (!isOverlay && outerRing && !v.needsPairingCard && !v.needsSetupCard) {
      this.renderCircularOuterRing(outerRing, W, H)
    }
    if (!isOverlay && squarePerimeter && !v.needsPairingCard && !v.needsSetupCard) {
      this.renderSquareOuterFrame(squareDial, W, H)
    }

    if (v.confirmVisible) {
      this.renderConfirmOverlay(v, W, H, isRound, p, ctrl)
      this.renderOverlayToast(v, W, isRound, p)
      return
    }

    if (v.vehiclePickerOpen) {
      this.renderVehiclePicker(v, W, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderOverlayToast(v, W, isRound, p)
      return
    }

    if (v.themeEditorOpen) {
      this.renderThemeEditor(v, W, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderOverlayToast(v, W, isRound, p)
      return
    }

    if (v.settingsOpen) {
      this.renderSettingsOverlay(v, W, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderOverlayToast(v, W, isRound, p)
      return
    }

    const fontScale = v.textScale === 'S' ? 0.92 : (v.textScale === 'L' ? 1.08 : 1.0)
    const showGear = v.showSettings !== false || v.needsPairingCard
    const showTitleLine = v.showTitle !== false || v.canSwitchVehicles
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'

    // 1. Top Header (strictly inside R=86..96px square corners & R=240px round chord)
    const connDotColor = v.connectionOnline
      ? p.success
      : ((v.bridgeState === 'pair_pending' || v.bridgeState === 'checking') ? p.warning : p.muted)
    const connLine = (v.connectionText || '连接中')
      + (v.holdingAction ? (' · 蓄力 ' + v.holdProgress + '%') : '')
    const connTextColor = v.holdingAction ? p.accent : (v.connectionOnline ? p.subInk : p.muted)

    let cursorY = topPad
    if (isRound) {
      const roundTitleW = px(224)
      const roundTitleX = Math.floor((W - roundTitleW) / 2)
      if (showTitleLine) {
        const titleWidget = this.track(createWidget(widget.TEXT, {
          x: roundTitleX,
          y: topPad,
          w: roundTitleW,
          h: px(34),
          text: String(v.vehicleTitleDisplay || v.vehicleName || '').replace(/\s*\u25be$/, ' ›'),
          text_size: px(Math.round(25 * fontScale)),
          color: p.ink,
          align_h: align.CENTER_H,
          align_v: align.CENTER_V,
          text_style: text_style.ELLIPSIS
        }))
        this.bindVehicleTitleEvents(titleWidget, v.canSwitchVehicles, ctrl)
      }
      const statusY = showTitleLine ? (topPad + px(33)) : (topPad + px(10))
      const statusTextW = Math.min(px(268), estimateTextWidth(connLine, px(20)) + px(8))
      const dotSize = px(8)
      const totalStatusW = dotSize + px(6) + statusTextW
      const statusStartX = Math.floor((W - totalStatusW) / 2)
      this.track(createWidget(widget.FILL_RECT, {
        x: statusStartX,
        y: statusY + px(9),
        w: dotSize,
        h: dotSize,
        radius: Math.floor(dotSize / 2),
        color: connDotColor
      }))
      this.track(createWidget(widget.TEXT, {
        x: statusStartX + dotSize + px(6),
        y: statusY,
        w: statusTextW,
        h: px(26),
        text: connLine,
        text_size: px(20),
        color: connTextColor,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      cursorY = showTitleLine ? (topPad + px(64)) : (topPad + px(42))
    } else {
      // Square screen safe-area header:
      // Top-left starts at x=px(44), y=px(20) -> 16px inside R=86px corner arc (zero "X" clipping!)
      // Top-right circular 44x44 settings icon pill sits concentrically inside top-right R=86px corner.
      const headerLeftX = px(44)
      const gearSize = px(44)
      const gearX = W - px(28) - gearSize
      const gearY = topPad + px(2)
      const headerW = showGear ? (gearX - headerLeftX - px(10)) : (W - headerLeftX * 2)

      if (showTitleLine) {
        const titleWidget = this.track(createWidget(widget.TEXT, {
          x: headerLeftX,
          y: topPad - px(2),
          w: headerW,
          h: px(32),
          text: String(v.vehicleTitleDisplay || v.vehicleName || '').replace(/\s*\u25be$/, ' ›'),
          text_size: px(Math.round(25 * fontScale)),
          color: p.ink,
          align_h: align.LEFT,
          align_v: align.CENTER_V,
          text_style: text_style.ELLIPSIS
        }))
        this.bindVehicleTitleEvents(titleWidget, v.canSwitchVehicles, ctrl)
      }

      const sqStatusY = showTitleLine ? (topPad + px(30)) : (topPad + px(10))
      const dotSize = px(8)
      this.track(createWidget(widget.FILL_RECT, {
        x: headerLeftX,
        y: sqStatusY + px(8),
        w: dotSize,
        h: dotSize,
        radius: Math.floor(dotSize / 2),
        color: connDotColor
      }))
      this.track(createWidget(widget.TEXT, {
        x: headerLeftX + dotSize + px(6),
        y: sqStatusY,
        w: headerW - dotSize - px(6),
        h: px(24),
        text: connLine,
        text_size: px(19),
        color: connTextColor,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))

      if (showGear) {
        const gearSpec = { x: gearX, y: gearY, w: gearSize, h: gearSize, radius: Math.floor(gearSize / 2) }
        const gearBg = this.track(createWidget(widget.FILL_RECT, {
          x: gearSpec.x,
          y: gearSpec.y,
          w: gearSpec.w,
          h: gearSpec.h,
          radius: gearSpec.radius,
          color: p.cardBg
        }))
        const gearIconSize = px(22)
        const gearIcon = this.track(createWidget(widget.IMG, {
          x: gearX + Math.floor((gearSize - gearIconSize) / 2),
          y: gearY + Math.floor((gearSize - gearIconSize) / 2),
          w: gearIconSize,
          h: gearIconSize,
          auto_scale: true,
          src: iconDir + 'settings.png'
        }))
        this.bindTapWithPress(gearBg, gearSpec, p.cardBg, p.cardPress, [gearBg, gearIcon], function () {
          ctrl.openSettings()
        })
      }
      cursorY = topPad + px(62)
    }

    // Pairing card if unpaired / waiting approval / unreachable without cached data
    if (v.needsPairingCard) {
      this.renderPairingCard(v, sidePad, contentW, cursorY, H, isRound, p, ctrl)
      if (isRound && showGear) {
        this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear, H - px(68), true, false)
      }
      return
    }

    // Paired & connected to phone, but no vehicle data or mapped controls configured yet
    if (v.needsSetupCard) {
      this.renderSetupCard(v, sidePad, contentW, cursorY, H, isRound, p, ctrl)
      if (isRound && showGear) {
        this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear, H - px(68), true, false)
      }
      return
    }

    // 2. Hero Telemetry Instrument Card (large display numeral + unit + energy bar + inline refresh)
    const rowCount = Array.isArray(v.slotRows) ? v.slotRows.length : 0
    const hasNotchBadge = !!(outerRing && outerRing.badgeText)
    const hasSquareBadge = !!(squarePerimeter && squareDial.badgeText)
    const isHudDock = !isRound && squareLayout === 'hud_dock' && Array.isArray(v.slots) && v.slots.length > 0
    const showBottomBar = isRound || rowCount <= 1 || isHudDock

    const statusBoxX = isRound ? (outerRing ? px(58) : px(50)) : sidePad
    const statusBoxW = isRound ? (W - statusBoxX * 2) : contentW
    let statusBoxH
    if (isRound) {
      statusBoxH = orbitalDock ? px(106) : (rowCount <= 1 ? px(112) : px(98))
    } else if (isHudDock) {
      statusBoxH = px(136)
    } else {
      statusBoxH = rowCount <= 1 ? px(118) : px(108)
    }

    cursorY = this.renderStatusEchoBox(
      v,
      statusBoxX,
      statusBoxW,
      cursorY,
      statusBoxH,
      isRound,
      p,
      ctrl,
      fontScale,
      roundLayout === 'chrono_numeral'
    )

    // 3. Control Action Bento Grid / Orbital Dock / HUD Dock
    const bottomBarY = isRound
      ? (hasNotchBadge ? (H - px(82)) : (outerRing ? (H - px(72)) : (H - px(68))))
      : (hasSquareBadge ? (H - px(72)) : (H - px(60)))
    const gridBottomLimit = showBottomBar
      ? (bottomBarY - px(10))
      : (H - (hasSquareBadge ? px(46) : px(36)))

    if (orbitalDock && Array.isArray(v.slots) && v.slots.length > 0) {
      this.renderOrbitalControlButtons(v, W, H, cursorY, bottomBarY, p, ctrl, fontScale)
    } else if (isHudDock) {
      this.renderSquareHudControlButtons(v, sidePad, contentW, cursorY, bottomBarY, p, ctrl, fontScale)
    } else {
      const controlsMaxH = Math.max(px(108), gridBottomLimit - cursorY)
      const controlsX = isRound ? (outerRing ? px(56) : px(48)) : sidePad
      const controlsW = isRound ? (W - controlsX * 2) : contentW
      this.renderControlTextButtons(
        v,
        controlsX,
        controlsW,
        cursorY,
        controlsMaxH,
        p,
        ctrl,
        fontScale,
        !isRound && squareLayout === 'bento_2x2',
        isRound
      )
    }

    // 4. Bottom Action Capsule(s) (centered safely inside bezel curvature)
    if (showBottomBar) {
      this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear, bottomBarY, false, hasNotchBadge)
    }
  },

  bindVehicleTitleEvents(titleWidget, canSwitchVehicles, ctrl) {
    if (!titleWidget || !canSwitchVehicles) return
    let titleDownAt = 0
    titleWidget.addEventListener(event.CLICK_DOWN, function () {
      titleDownAt = Date.now()
    })
    titleWidget.addEventListener(event.CLICK_UP, function () {
      const heldMs = titleDownAt > 0 ? (Date.now() - titleDownAt) : 0
      titleDownAt = 0
      if (heldMs >= 520) ctrl.cycleNextVehicle()
      else ctrl.openVehiclePicker()
    })
  },

  renderStatusEchoBox(v, x, w, startY, boxH, isRound, p, ctrl, fontScale, isChrono) {
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'
    const radius = isRound ? px(28) : px(26)
    const cardSpec = { x: x, y: startY, w: w, h: boxH, radius: radius }
    const bgRect = this.track(createWidget(widget.FILL_RECT, {
      x: cardSpec.x,
      y: cardSpec.y,
      w: cardSpec.w,
      h: cardSpec.h,
      radius: cardSpec.radius,
      color: p.heroBg
    }))

    const padX = px(16)
    const refreshSize = px(36)
    const refreshX = x + w - padX - refreshSize
    const refreshY = startY + px(12)
    const refreshBg = this.track(createWidget(widget.FILL_RECT, {
      x: refreshX,
      y: refreshY,
      w: refreshSize,
      h: refreshSize,
      radius: Math.floor(refreshSize / 2),
      color: v.refreshing ? (p.badgeActiveBg || p.cardActive) : (p.badgeBg || p.cardBg)
    }))
    const refreshIconSize = px(20)
    const refreshIcon = this.track(createWidget(widget.IMG, {
      x: refreshX + Math.floor((refreshSize - refreshIconSize) / 2),
      y: refreshY + Math.floor((refreshSize - refreshIconSize) / 2),
      w: refreshIconSize,
      h: refreshIconSize,
      auto_scale: true,
      src: iconDir + 'refresh.png'
    }))

    const rawNum = String(v.heroValue || '—')
    const rawUnit = typeof v.heroUnit === 'string' ? v.heroUnit.trim() : ''
    const baseNumPx = isChrono ? 48 : (boxH >= px(112) ? 46 : 42)
    const numSize = px(Math.round(baseNumPx * fontScale))
    const unitSize = px(Math.round(21 * Math.min(1.06, fontScale)))

    const clickable = [bgRect, refreshBg, refreshIcon]

    if (isRound) {
      // Centered hero numeral + baseline unit for round watch dials
      const numW = Math.min(w - px(120), estimateTextWidth(rawNum, numSize) + px(6))
      const unitW = rawUnit ? (estimateTextWidth(rawUnit, unitSize) + px(6)) : 0
      const pairGap = rawUnit ? px(6) : 0
      const totalPairW = numW + pairGap + unitW
      const pairStartX = x + Math.max(padX, Math.floor((w - totalPairW) / 2))

      const numWidget = this.track(createWidget(widget.TEXT, {
        x: pairStartX,
        y: startY + px(6),
        w: numW,
        h: px(48),
        text: rawNum,
        text_size: numSize,
        color: p.ink,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      clickable.push(numWidget)

      if (rawUnit) {
        const unitWidget = this.track(createWidget(widget.TEXT, {
          x: pairStartX + numW + pairGap,
          y: startY + px(19),
          w: unitW + px(6),
          h: px(28),
          text: rawUnit,
          text_size: unitSize,
          color: p.subInk || p.muted,
          align_h: align.LEFT,
          align_v: align.CENTER_V
        }))
        clickable.push(unitWidget)
      }
    } else {
      // Left-aligned hero numeral + baseline unit + right-side motion pill for square watch cards
      const maxHeroSpan = refreshX - (x + padX) - px(8)
      const unitW = rawUnit ? (estimateTextWidth(rawUnit, unitSize) + px(6)) : 0
      const numW = Math.min(maxHeroSpan - unitW - px(6), estimateTextWidth(rawNum, numSize) + px(6))
      const numWidget = this.track(createWidget(widget.TEXT, {
        x: x + padX,
        y: startY + px(8),
        w: Math.max(px(44), numW),
        h: px(50),
        text: rawNum,
        text_size: numSize,
        color: p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      clickable.push(numWidget)

      let afterHeroX = x + padX + Math.max(px(44), numW)
      if (rawUnit) {
        const unitWidget = this.track(createWidget(widget.TEXT, {
          x: afterHeroX + px(4),
          y: startY + px(21),
          w: unitW + px(6),
          h: px(30),
          text: rawUnit,
          text_size: unitSize,
          color: p.subInk || p.muted,
          align_h: align.LEFT,
          align_v: align.CENTER_V
        }))
        clickable.push(unitWidget)
        afterHeroX += unitW + px(12)
      }

      const rawDispMotion = (v.motionDisplay && v.motionDisplay.trim()) ? v.motionDisplay.trim() : (v.motion ? v.motion.trim() : '')
      const motionTag = rawDispMotion
        ? rawDispMotion
        : ((v.parkingSpot && !v.isCached) ? ('P ' + v.parkingSpot) : '')
      const availMotionW = refreshX - afterHeroX - px(8)
      if (motionTag && availMotionW >= px(58)) {
        const mTextW = Math.min(availMotionW - px(14), estimateTextWidth(motionTag, px(19)) + px(4))
        const mRight = refreshX - px(10)
        const mTextX = mRight - mTextW
        this.track(createWidget(widget.FILL_RECT, {
          x: mTextX - px(13),
          y: startY + px(26),
          w: px(8),
          h: px(8),
          radius: px(4),
          color: v.motion ? v.motionDotColor : p.accent
        }))
        const motionWidget = this.track(createWidget(widget.TEXT, {
          x: mTextX,
          y: startY + px(17),
          w: mTextW,
          h: px(26),
          text: motionTag,
          text_size: px(19),
          color: p.subInk || p.ink,
          align_h: align.RIGHT,
          align_v: align.CENTER_V,
          text_style: text_style.ELLIPSIS
        }))
        clickable.push(motionWidget)
      }
    }

    // Middle visual progress bar(s)
    const energyList = Array.isArray(v.energyItems) ? v.energyItems : []
    const barX = x + padX
    const barW = w - padX * 2
    const barY = startY + boxH - px(41)
    const trackColor = p.trackBg || p.cardDisabled
    const dualGap = px(12)
    const dualHalfW = Math.floor((barW - dualGap) / 2)

    if (energyList.length >= 2) {
      for (let i = 0; i < 2; i++) {
        const item = energyList[i]
        const segX = barX + i * (dualHalfW + dualGap)
        this.track(createWidget(widget.FILL_RECT, {
          x: segX,
          y: barY,
          w: dualHalfW,
          h: px(6),
          radius: px(3),
          color: trackColor
        }))
        const pct = (item && typeof item.percent === 'number') ? Math.max(0, Math.min(100, item.percent)) : 0
        if (pct > 0) {
          const fillW = Math.max(px(8), Math.round((dualHalfW * pct) / 100))
          this.track(createWidget(widget.FILL_RECT, {
            x: segX,
            y: barY,
            w: fillW,
            h: px(6),
            radius: px(3),
            color: (item && item.id === 'fuel') ? p.accent : p.success
          }))
        }
      }
    } else if (energyList.length === 1 && energyList[0] && energyList[0].hasBar) {
      const single = energyList[0]
      this.track(createWidget(widget.FILL_RECT, {
        x: barX,
        y: barY,
        w: barW,
        h: px(6),
        radius: px(3),
        color: trackColor
      }))
      const pct = typeof single.percent === 'number' ? Math.max(0, Math.min(100, single.percent)) : 0
      if (pct > 0) {
        const fillW = Math.max(px(10), Math.round((barW * pct) / 100))
        this.track(createWidget(widget.FILL_RECT, {
          x: barX,
          y: barY,
          w: fillW,
          h: px(6),
          radius: px(3),
          color: single.id === 'fuel' ? p.accent : p.success
        }))
      }
    } else {
      this.track(createWidget(widget.FILL_RECT, {
        x: barX,
        y: barY + px(2),
        w: barW,
        h: px(3),
        radius: px(2),
        color: trackColor
      }))
      if (v.refreshing || v.connectionOnline) {
        this.track(createWidget(widget.FILL_RECT, {
          x: barX,
          y: barY + px(2),
          w: v.refreshing ? Math.floor(barW * 0.45) : Math.floor(barW * 0.28),
          h: px(3),
          radius: px(2),
          color: v.refreshing ? p.accent : p.success
        }))
      }
    }

    // Footer metadata line:
    // - When dual energy (EV + Fuel) is active without transient toast/refresh, align each label 1:1 beneath its own bar!
    const footer = formatHeroFooterStatus(v)
    if (!footer.highlight && energyList.length >= 2) {
      const leftLabel = compactSingleEnergyChannelText(energyList[0])
      const rightLabel = compactSingleEnergyChannelText(energyList[1])
      const leftW = this.track(createWidget(widget.TEXT, {
        x: barX,
        y: startY + boxH - px(31),
        w: dualHalfW,
        h: px(24),
        text: leftLabel,
        text_size: px(18),
        color: p.subInk || p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const rightW = this.track(createWidget(widget.TEXT, {
        x: barX + dualHalfW + dualGap,
        y: startY + boxH - px(31),
        w: dualHalfW,
        h: px(24),
        text: rightLabel,
        text_size: px(18),
        color: p.subInk || p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      clickable.push(leftW, rightW)
    } else {
      const energySummary = buildEnergySummaryText(energyList)
      let footerText = footer.text
      let footerColor = footer.highlight ? p.accent : p.muted

      const roundMotionTag = (v.motionDisplay && v.motionDisplay.trim()) ? v.motionDisplay.trim() : (v.motion ? v.motion.trim() : '')
      if (!footer.highlight && energySummary) {
        if (isRound && roundMotionTag) {
          footerText = roundMotionTag + ' · ' + energySummary
        } else {
          footerText = energySummary + (v.isCached ? ' · 离线' : '')
        }
        footerColor = p.subInk || p.ink
      } else if (!footer.highlight && isRound && roundMotionTag) {
        footerText = roundMotionTag + ' · ' + footer.text
      }

      const footerWidget = this.track(createWidget(widget.TEXT, {
        x: barX,
        y: startY + boxH - px(32),
        w: barW,
        h: px(25),
        text: footerText,
        text_size: px(19),
        color: footerColor,
        align_h: isRound ? align.CENTER_H : align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      clickable.push(footerWidget)
    }

    this.bindTapWithPress(bgRect, cardSpec, p.heroBg, p.cardPress, clickable, function () {
      ctrl.tapRefresh()
    })

    return startY + boxH + px(10)
  },

  renderControlTextButtons(v, x, w, startY, maxH, p, ctrl, fontScale, bentoMode, isRound) {
    const rows = Array.isArray(v.slotRows) ? v.slotRows : []
    if (rows.length === 0) {
      const emptyH = Math.min(maxH, px(132))
      const emptySpec = { x: x, y: startY, w: w, h: emptyH, radius: px(24) }
      const emptyBg = this.track(createWidget(widget.FILL_RECT, {
        x: emptySpec.x,
        y: emptySpec.y,
        w: emptySpec.w,
        h: emptySpec.h,
        radius: emptySpec.radius,
        color: p.cardBg
      }))
      const emptyText = this.track(createWidget(widget.TEXT, {
        x: x + px(16),
        y: startY + px(14),
        w: w - px(32),
        h: px(64),
        text: v.emptyText || '暂无可用控车操作',
        text_size: px(21),
        color: p.ink,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.WRAP
      }))
      const emptySub = this.track(createWidget(widget.TEXT, {
        x: x + px(16),
        y: startY + emptyH - px(40),
        w: w - px(32),
        h: px(26),
        text: v.toastText || v.emptySubText || '轻点在手机打开或同步',
        text_size: px(19),
        color: p.accent,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindTapWithPress(emptyBg, emptySpec, p.cardBg, p.cardPress, [emptyBg, emptyText, emptySub], function () {
        ctrl.tapOpenPhone()
      })
      return startY + emptyH
    }

    const rowCount = rows.length
    const gap = isRound ? px(10) : px(12)
    const rawTileH = Math.floor((maxH - gap * (rowCount - 1)) / rowCount)
    const maxSingleRowH = isRound ? px(116) : px(146)
    const maxMultiRowH = isRound ? px(82) : px(100)
    const tileH = Math.max(px(64), Math.min(rowCount === 1 ? maxSingleRowH : maxMultiRowH, rawTileH))
    const totalGridH = tileH * rowCount + gap * (rowCount - 1)
    const extraTop = (!isRound && rowCount === 1 && maxH > totalGridH + px(8))
      ? Math.min(px(12), Math.floor((maxH - totalGridH) / 2))
      : 0
    let y = startY + extraTop

    for (let r = 0; r < rowCount; r++) {
      const row = rows[r]
      const cols = row.tiles.length
      // On circular watches, narrow the lower row to follow the circular chord without bezel clipping
      const rowInset = (isRound && rowCount >= 2 && r === rowCount - 1) ? px(22) : 0
      const rowX = x + rowInset
      const rowW = w - rowInset * 2
      const tileW = Math.floor((rowW - gap * (cols - 1)) / cols)

      for (let c = 0; c < cols; c++) {
        const slot = row.tiles[c]
        const tileX = rowX + c * (tileW + gap)
        const isHolding = v.holdingAction === slot.id
        const bgColor = isHolding
          ? p.accent
          : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))
        const badgeColor = isHolding
          ? (p.badgeActiveBg || p.cardActive)
          : (slot.active ? (p.badgeActiveBg || p.cardPress) : (slot.ready ? (p.badgeBg || p.cardPress) : (p.badgeDisabledBg || p.heroBg)))
        const tileRadius = bentoMode ? px(28) : (tileH >= px(96) ? px(26) : px(24))
        const tileSpec = { x: tileX, y: y, w: tileW, h: tileH, radius: tileRadius }

        const rect = this.track(createWidget(widget.FILL_RECT, {
          x: tileSpec.x,
          y: tileSpec.y,
          w: tileSpec.w,
          h: tileSpec.h,
          radius: tileSpec.radius,
          color: bgColor
        }))

        const statusHint = isHolding
          ? ('蓄力 ' + v.holdProgress + '%')
          : compactSlotHint(slot.hint, v.connectionOnline)
        const labelColor = isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : (p.subInk || p.muted))
        const hintColor = isHolding ? 0xffffff : (slot.active ? p.accent : p.muted)
        const iconAlpha = isHolding || slot.ready || slot.loading ? 255 : 145
        const iconSrc = slot.icon || (v.themeDay ? 'day-icons/settings.png' : 'icons/settings.png')

        const slotTargets = [rect]

        if (cols >= 3) {
          // Compact 3-column vertical icon + label tile (for 5-6 mapped actions)
          const badgeD = px(34)
          const badgeX = tileX + Math.floor((tileW - badgeD) / 2)
          const badgeY = y + px(10)
          const badge = this.track(createWidget(widget.FILL_RECT, {
            x: badgeX,
            y: badgeY,
            w: badgeD,
            h: badgeD,
            radius: Math.floor(badgeD / 2),
            color: badgeColor
          }))
          const icoD = px(20)
          const ico = this.track(createWidget(widget.IMG, {
            x: badgeX + Math.floor((badgeD - icoD) / 2),
            y: badgeY + Math.floor((badgeD - icoD) / 2),
            w: icoD,
            h: icoD,
            alpha: iconAlpha,
            auto_scale: true,
            src: iconSrc
          }))
          const lbl = this.track(createWidget(widget.TEXT, {
            x: tileX + px(6),
            y: y + tileH - px(38),
            w: tileW - px(12),
            h: px(28),
            text: isHolding ? (v.holdProgress + '%') : slot.label,
            text_size: px(Math.round(20 * fontScale)),
            color: labelColor,
            align_h: align.CENTER_H,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
          slotTargets.push(badge, ico, lbl)
        } else if (cols === 1 || tileH < px(88)) {
          // Horizontal icon-left + text-right pill (1-col wide card or circular watch 2-row chord pill)
          const badgeD = px(38)
          const badgeX = tileX + px(12)
          const badgeY = y + Math.floor((tileH - badgeD) / 2)
          const badge = this.track(createWidget(widget.FILL_RECT, {
            x: badgeX,
            y: badgeY,
            w: badgeD,
            h: badgeD,
            radius: Math.floor(badgeD / 2),
            color: badgeColor
          }))
          const icoD = px(22)
          const ico = this.track(createWidget(widget.IMG, {
            x: badgeX + Math.floor((badgeD - icoD) / 2),
            y: badgeY + Math.floor((badgeD - icoD) / 2),
            w: icoD,
            h: icoD,
            alpha: iconAlpha,
            auto_scale: true,
            src: iconSrc
          }))
          slotTargets.push(badge, ico)

          const textLeft = badgeX + badgeD + px(10)
          const textW = tileW - (textLeft - tileX) - px(12)
          if (cols === 1 && statusHint) {
            const hintW = Math.min(px(92), estimateTextWidth(statusHint, px(19)) + px(8))
            const lbl = this.track(createWidget(widget.TEXT, {
              x: textLeft,
              y: y + Math.floor((tileH - px(30)) / 2),
              w: textW - hintW - px(6),
              h: px(30),
              text: slot.label,
              text_size: px(Math.round(24 * fontScale)),
              color: labelColor,
              align_h: align.LEFT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            const hnt = this.track(createWidget(widget.TEXT, {
              x: tileX + tileW - hintW - px(14),
              y: y + Math.floor((tileH - px(26)) / 2),
              w: hintW,
              h: px(26),
              text: statusHint,
              text_size: px(19),
              color: hintColor,
              align_h: align.RIGHT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            slotTargets.push(lbl, hnt)
          } else if (statusHint) {
            const topY = Math.max(y + px(8), y + Math.floor((tileH - px(48)) / 2))
            const lbl = this.track(createWidget(widget.TEXT, {
              x: textLeft,
              y: topY,
              w: textW,
              h: px(26),
              text: slot.label,
              text_size: px(Math.round(22 * fontScale)),
              color: labelColor,
              align_h: align.LEFT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            const hnt = this.track(createWidget(widget.TEXT, {
              x: textLeft,
              y: topY + px(26),
              w: textW,
              h: px(22),
              text: statusHint,
              text_size: px(18),
              color: hintColor,
              align_h: align.LEFT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            slotTargets.push(lbl, hnt)
          } else {
            const lbl = this.track(createWidget(widget.TEXT, {
              x: textLeft,
              y: y + Math.floor((tileH - px(30)) / 2),
              w: textW,
              h: px(30),
              text: slot.label,
              text_size: px(Math.round(23 * fontScale)),
              color: labelColor,
              align_h: align.LEFT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            slotTargets.push(lbl)
          }
        } else if (tileH >= px(110)) {
          // Tall 2-column Bento Card (1-row 2-action layout, e.g. Lock + Trunk)
          const badgeD = px(44)
          const badgeX = tileX + px(14)
          const badgeY = y + px(14)
          const badge = this.track(createWidget(widget.FILL_RECT, {
            x: badgeX,
            y: badgeY,
            w: badgeD,
            h: badgeD,
            radius: Math.floor(badgeD / 2),
            color: badgeColor
          }))
          const icoD = px(24)
          const ico = this.track(createWidget(widget.IMG, {
            x: badgeX + Math.floor((badgeD - icoD) / 2),
            y: badgeY + Math.floor((badgeD - icoD) / 2),
            w: icoD,
            h: icoD,
            alpha: iconAlpha,
            auto_scale: true,
            src: iconSrc
          }))
          slotTargets.push(badge, ico)

          if (slot.active || isHolding) {
            this.track(createWidget(widget.FILL_RECT, {
              x: tileX + tileW - px(22),
              y: y + px(20),
              w: px(8),
              h: px(8),
              radius: px(4),
              color: isHolding ? 0xffffff : p.accent
            }))
          }

          const lbl = this.track(createWidget(widget.TEXT, {
            x: tileX + px(14),
            y: y + tileH - (statusHint ? px(64) : px(44)),
            w: tileW - px(28),
            h: px(30),
            text: slot.label,
            text_size: px(Math.round(24 * fontScale)),
            color: labelColor,
            align_h: align.LEFT,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
          slotTargets.push(lbl)

          if (statusHint) {
            const hnt = this.track(createWidget(widget.TEXT, {
              x: tileX + px(14),
              y: y + tileH - px(34),
              w: tileW - px(28),
              h: px(24),
              text: statusHint,
              text_size: px(19),
              color: hintColor,
              align_h: align.LEFT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            slotTargets.push(hnt)
          }
        } else {
          // Standard 2x2 Bento Card (top-left icon badge + top-right state hint + full-width bottom label)
          const badgeD = px(38)
          const badgeX = tileX + px(14)
          const badgeY = y + px(12)
          const badge = this.track(createWidget(widget.FILL_RECT, {
            x: badgeX,
            y: badgeY,
            w: badgeD,
            h: badgeD,
            radius: Math.floor(badgeD / 2),
            color: badgeColor
          }))
          const icoD = px(22)
          const ico = this.track(createWidget(widget.IMG, {
            x: badgeX + Math.floor((badgeD - icoD) / 2),
            y: badgeY + Math.floor((badgeD - icoD) / 2),
            w: icoD,
            h: icoD,
            alpha: iconAlpha,
            auto_scale: true,
            src: iconSrc
          }))
          slotTargets.push(badge, ico)

          if (statusHint) {
            const hnt = this.track(createWidget(widget.TEXT, {
              x: badgeX + badgeD + px(6),
              y: badgeY + px(6),
              w: tileW - (badgeD + px(34)),
              h: px(24),
              text: statusHint,
              text_size: px(18),
              color: hintColor,
              align_h: align.RIGHT,
              align_v: align.CENTER_V,
              text_style: text_style.ELLIPSIS
            }))
            slotTargets.push(hnt)
          }

          const lbl = this.track(createWidget(widget.TEXT, {
            x: tileX + px(14),
            y: y + tileH - px(40),
            w: tileW - px(28),
            h: px(30),
            text: slot.label,
            text_size: px(Math.round(23 * fontScale)),
            color: labelColor,
            align_h: align.LEFT,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
          slotTargets.push(lbl)
        }

        this.bindSlotEvents(rect, tileSpec, bgColor, p.cardPress, slotTargets, slot.id, v.longPressEnabled, ctrl)
      }

      y += tileH + gap
    }

    return y
  },

  renderCircularOuterRing(ring, W, H) {
    const inset = px(7)
    const size = Math.min(W, H) - inset * 2
    const arcX = Math.floor((W - size) / 2)
    const arcY = Math.floor((H - size) / 2)
    const lineW = px(12)
    const pPct = ring.primaryPct
    const sPct = (ring.channel === 'dual' && ring.secondaryPct >= 0) ? ring.secondaryPct : pPct

    if (ring.style === 'arc_270') {
      this.track(createWidget(widget.ARC, {
        x: arcX,
        y: arcY,
        w: size,
        h: size,
        start_angle: 135,
        end_angle: 405,
        color: ring.trackColor,
        line_width: lineW,
        enable: false
      }))
      if (pPct > 0) {
        const sweep = Math.max(6, Math.round(270 * (pPct / 100)))
        this.track(createWidget(widget.ARC, {
          x: arcX,
          y: arcY,
          w: size,
          h: size,
          start_angle: 135,
          end_angle: 135 + sweep,
          color: ring.primaryColor,
          line_width: lineW,
          enable: false
        }))
      }
    } else if (ring.style === 'dual_split') {
      this.track(createWidget(widget.ARC, {
        x: arcX,
        y: arcY,
        w: size,
        h: size,
        start_angle: 114,
        end_angle: 246,
        color: ring.trackColor,
        line_width: lineW,
        enable: false
      }))
      this.track(createWidget(widget.ARC, {
        x: arcX,
        y: arcY,
        w: size,
        h: size,
        start_angle: 294,
        end_angle: 426,
        color: ring.trackColor,
        line_width: lineW,
        enable: false
      }))
      if (pPct > 0) {
        const leftSweep = Math.max(5, Math.round(132 * (pPct / 100)))
        this.track(createWidget(widget.ARC, {
          x: arcX,
          y: arcY,
          w: size,
          h: size,
          start_angle: 114,
          end_angle: 114 + leftSweep,
          color: ring.primaryColor,
          line_width: lineW,
          enable: false
        }))
      }
      if (sPct > 0) {
        const rightSweep = Math.max(5, Math.round(132 * (sPct / 100)))
        this.track(createWidget(widget.ARC, {
          x: arcX,
          y: arcY,
          w: size,
          h: size,
          start_angle: 426 - rightSweep,
          end_angle: 426,
          color: ring.secondaryColor,
          line_width: lineW,
          enable: false
        }))
      }
    } else if (ring.style === 'ticks_360') {
      const total = ring.totalSegments || 18
      const active = ring.activeSegments || 0
      const step = 360 / total
      const tickSpan = Math.max(8, Math.floor(step - 6))
      for (let i = 0; i < total; i++) {
        const startA = Math.round(-90 + i * step)
        this.track(createWidget(widget.ARC, {
          x: arcX,
          y: arcY,
          w: size,
          h: size,
          start_angle: startA,
          end_angle: startA + tickSpan,
          color: i < active ? ring.primaryColor : ring.trackColor,
          line_width: px(11),
          enable: false
        }))
      }
    }

    if (ring.badgeText) {
      this.track(createWidget(widget.TEXT, {
        x: Math.floor((W - px(180)) / 2),
        y: H - px(36),
        w: px(180),
        h: px(22),
        text: ring.badgeText,
        text_size: px(17),
        color: ring.style === 'dual_split' ? 0xb8cde0 : ring.primaryColor,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
    }
  },

  renderOrbitalControlButtons(v, W, H, startY, bottomBarY, p, ctrl, fontScale) {
    const slots = Array.isArray(v.slots) ? v.slots : []
    const dockSlots = slots.slice(0, 4)
    const centers = computeOrbitalButtonCenters(W, H, dockSlots.length)
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'

    for (let i = 0; i < dockSlots.length && i < centers.length; i++) {
      const slot = dockSlots[i]
      const c = centers[i]
      const d = c.diameter
      const bx = Math.round(c.cx - d / 2)
      const by = Math.min(bottomBarY - d - px(6), Math.max(startY, Math.round(c.cy - d / 2)))
      const isHolding = v.holdingAction === slot.id
      const bgColor = isHolding
        ? p.accent
        : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))
      const orbSpec = { x: bx, y: by, w: d, h: d, radius: Math.floor(d / 2) }

      const orb = this.track(createWidget(widget.FILL_RECT, {
        x: orbSpec.x,
        y: orbSpec.y,
        w: orbSpec.w,
        h: orbSpec.h,
        radius: orbSpec.radius,
        color: bgColor
      }))
      const icoD = px(26)
      const ico = this.track(createWidget(widget.IMG, {
        x: bx + Math.floor((d - icoD) / 2),
        y: by + px(13),
        w: icoD,
        h: icoD,
        alpha: isHolding || slot.ready || slot.loading ? 255 : 145,
        auto_scale: true,
        src: slot.icon || (iconDir + 'settings.png')
      }))
      const shortLabel = isHolding
        ? (v.holdProgress + '%')
        : (slot.label.length > 3 ? slot.label.slice(0, 3) : slot.label)
      const lbl = this.track(createWidget(widget.TEXT, {
        x: bx + px(6),
        y: by + d - px(36),
        w: d - px(12),
        h: px(24),
        text: shortLabel,
        text_size: px(Math.round(19 * Math.min(1.06, fontScale))),
        color: isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents(orb, orbSpec, bgColor, p.cardPress, [orb, ico, lbl], slot.id, v.longPressEnabled, ctrl)
    }

    if (slots.length >= 5) {
      const extra = slots[4]
      const pillW = px(124)
      const pillH = px(40)
      const px0 = Math.floor((W - pillW) / 2)
      const py0 = Math.max(startY, bottomBarY - px(138))
      const isHolding = v.holdingAction === extra.id
      const bgColor = isHolding ? p.accent : (extra.active ? p.cardActive : (extra.ready ? p.cardBg : p.cardDisabled))
      const pillSpec = { x: px0, y: py0, w: pillW, h: pillH, radius: px(20) }
      const bg = this.track(createWidget(widget.FILL_RECT, {
        x: pillSpec.x,
        y: pillSpec.y,
        w: pillSpec.w,
        h: pillSpec.h,
        radius: pillSpec.radius,
        color: bgColor
      }))
      const txt = this.track(createWidget(widget.TEXT, {
        x: px0 + px(8),
        y: py0 + px(4),
        w: pillW - px(16),
        h: pillH - px(8),
        text: isHolding ? ('蓄力 ' + v.holdProgress + '%') : extra.label,
        text_size: px(19),
        color: isHolding ? 0xffffff : (extra.ready ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents(bg, pillSpec, bgColor, p.cardPress, [bg, txt], extra.id, v.longPressEnabled, ctrl)
    }
  },

  renderBottomBar(v, W, H, isRound, p, ctrl, showGear, overrideBarY, settingsOnly, compactNotchMode) {
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'
    const barH = compactNotchMode ? px(40) : px(42)
    const barY = typeof overrideBarY === 'number'
      ? overrideBarY
      : (isRound ? (H - px(68)) : (H - px(60)))

    if (isRound && settingsOnly && showGear) {
      const btnW = px(118)
      const startX = Math.floor((W - btnW) / 2)
      this.renderIconCapsuleButton(
        startX,
        barY,
        btnW,
        barH,
        iconDir + 'settings.png',
        '设置',
        p,
        function () { ctrl.openSettings() }
      )
      return
    }

    if (isRound && showGear) {
      const gap = px(10)
      const btnW = compactNotchMode ? px(92) : px(98)
      const startX = Math.floor((W - (btnW * 2 + gap)) / 2)
      this.renderIconCapsuleButton(
        startX,
        barY,
        btnW,
        barH,
        iconDir + 'refresh.png',
        v.refreshing ? '同步' : '刷新',
        p,
        function () { ctrl.tapRefresh() }
      )
      this.renderIconCapsuleButton(
        startX + btnW + gap,
        barY,
        btnW,
        barH,
        iconDir + 'settings.png',
        '设置',
        p,
        function () { ctrl.openSettings() }
      )
      return
    }

    const btnW = isRound ? (compactNotchMode ? px(136) : px(152)) : px(184)
    const startX = Math.floor((W - btnW) / 2)
    this.renderIconCapsuleButton(
      startX,
      barY,
      btnW,
      barH,
      iconDir + 'refresh.png',
      v.refreshing ? '同步中…' : '刷新车况',
      p,
      function () { ctrl.tapRefresh() }
    )
  },

  renderIconCapsuleButton(x, y, w, h, iconSrc, label, p, onTap) {
    const spec = { x: x, y: y, w: w, h: h, radius: Math.floor(h / 2) }
    const bg = this.track(createWidget(widget.FILL_RECT, {
      x: spec.x,
      y: spec.y,
      w: spec.w,
      h: spec.h,
      radius: spec.radius,
      color: p.cardBg
    }))
    const icoD = px(19)
    const textSize = px(19)
    const textW = Math.min(w - icoD - px(20), estimateTextWidth(label, textSize) + px(6))
    const innerGap = px(5)
    const groupW = icoD + innerGap + textW
    const gx = x + Math.max(px(10), Math.floor((w - groupW) / 2))

    const ico = this.track(createWidget(widget.IMG, {
      x: gx,
      y: y + Math.floor((h - icoD) / 2),
      w: icoD,
      h: icoD,
      auto_scale: true,
      src: iconSrc
    }))
    const txt = this.track(createWidget(widget.TEXT, {
      x: gx + icoD + innerGap,
      y: y + px(2),
      w: textW + px(4),
      h: h - px(4),
      text: label,
      text_size: textSize,
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    this.bindTapWithPress(bg, spec, p.cardBg, p.cardPress, [bg, ico, txt], onTap)
  },

  renderPairingCard(v, sidePad, contentW, startY, H, isRound, p, ctrl) {
    const maxCardH = isRound ? (H - startY - px(72)) : (H - startY - px(42))
    const cardH = Math.max(px(216), Math.min(isRound ? px(248) : px(266), maxCardH))
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(28),
      color: p.heroBg
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(18),
      w: contentW - px(36),
      h: px(36),
      text: v.pairingTitle,
      text_size: px(25),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(58),
      w: contentW - px(36),
      h: cardH - px(132),
      text: v.toastText || v.pairingHint,
      text_size: px(20),
      color: v.toastText ? p.accent : (p.subInk || p.muted),
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const btnW = contentW - px(36)
    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(66),
      w: btnW,
      h: px(50),
      radius: px(25),
      text: v.pairingActionLabel,
      text_size: px(21),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapPairingAction() }
    }))

    return startY + cardH + px(12)
  },

  renderSetupCard(v, sidePad, contentW, startY, H, isRound, p, ctrl) {
    const maxCardH = isRound ? (H - startY - px(72)) : (H - startY - px(42))
    const cardH = Math.max(px(216), Math.min(isRound ? px(248) : px(266), maxCardH))
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(28),
      color: p.heroBg
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(18),
      w: contentW - px(36),
      h: px(36),
      text: v.setupTitle || '手机已连接 · 待绑车',
      text_size: px(24),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(58),
      w: contentW - px(36),
      h: cardH - px(132),
      text: v.toastText || v.setupHint || v.emptyText,
      text_size: px(20),
      color: v.toastText ? p.accent : (p.subInk || p.muted),
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const gap = px(10)
    const innerW = contentW - px(36)
    const primaryW = Math.floor(innerW * 0.64)
    const secondaryW = innerW - primaryW - gap

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(66),
      w: primaryW,
      h: px(50),
      radius: px(25),
      text: v.setupActionLabel || '手机打开',
      text_size: px(20),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapOpenPhone() }
    }))

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18) + primaryW + gap,
      y: startY + cardH - px(66),
      w: secondaryW,
      h: px(50),
      radius: px(25),
      text: '刷新',
      text_size: px(20),
      color: p.ink,
      normal_color: p.badgeBg || p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.tapRefresh() }
    }))

    return startY + cardH + px(12)
  },

  bindSlotEvents(rectWidget, rectSpec, normalColor, pressColor, widgetsList, actionId, longPressEnabled, ctrl) {
    if (longPressEnabled) {
      for (let i = 0; i < widgetsList.length; i++) {
        const target = widgetsList[i]
        if (!target || typeof target.addEventListener !== 'function') continue
        target.addEventListener(event.CLICK_DOWN, function () {
          ctrl.holdStart(actionId)
        })
        target.addEventListener(event.CLICK_UP, function () {
          if (ctrl.getState().holdingAction === actionId) {
            ctrl.holdCancel()
            ctrl.tapSlot(actionId)
          }
        })
        if (event.CLICK_OUT !== undefined) {
          target.addEventListener(event.CLICK_OUT, function () {
            if (ctrl.getState().holdingAction === actionId) {
              ctrl.holdCancel()
            }
          })
        }
      }
      return
    }
    this.bindTapWithPress(rectWidget, rectSpec, normalColor, pressColor, widgetsList, function () {
      ctrl.tapSlot(actionId)
    })
  },

  renderConfirmOverlay(v, W, H, isRound, p, ctrl) {
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'
    const sidePad = isRound ? px(58) : px(28)
    const contentW = W - sidePad * 2
    const topY = isRound ? px(54) : px(40)

    const badgeD = px(56)
    const badgeX = Math.floor((W - badgeD) / 2)
    this.track(createWidget(widget.FILL_RECT, {
      x: badgeX,
      y: topY,
      w: badgeD,
      h: badgeD,
      radius: Math.floor(badgeD / 2),
      color: p.badgeActiveBg || p.cardActive
    }))
    const icoD = px(30)
    this.track(createWidget(widget.IMG, {
      x: badgeX + Math.floor((badgeD - icoD) / 2),
      y: topY + Math.floor((badgeD - icoD) / 2),
      w: icoD,
      h: icoD,
      auto_scale: true,
      src: v.confirmIcon || (iconDir + 'settings.png')
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY + px(68),
      w: contentW,
      h: px(38),
      text: v.confirmTitle,
      text_size: px(26),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY + px(112),
      w: contentW,
      h: px(98),
      text: v.executing ? '正在发送车控指令…' : v.confirmBody,
      text_size: px(20),
      color: v.executing ? p.accent : (p.subInk || p.muted),
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const btnPad = isRound ? px(68) : px(32)
    const btnAreaW = W - btnPad * 2
    const gap = px(12)
    const btnW = Math.floor((btnAreaW - gap) / 2)
    const btnH = px(54)
    const btnY = isRound ? Math.min(H - px(108), topY + px(236)) : Math.min(H - px(80), topY + px(244))

    this.track(createWidget(widget.BUTTON, {
      x: btnPad,
      y: btnY,
      w: btnW,
      h: btnH,
      radius: Math.floor(btnH / 2),
      text: '取消',
      text_size: px(22),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.dismissConfirm() }
    }))
    this.track(createWidget(widget.BUTTON, {
      x: btnPad + btnW + gap,
      y: btnY,
      w: btnW,
      h: btnH,
      radius: Math.floor(btnH / 2),
      text: v.executing ? '执行中' : '确认',
      text_size: px(22),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.confirmExecute() }
    }))
  },

  renderSubPageHeader(title, onBack, W, _sidePad, _contentW, _topPad, isRound, p, themeDay) {
    const iconDir = themeDay ? 'day-icons/' : 'icons/'
    const y = isRound ? px(44) : px(24)
    const backX = isRound ? px(96) : px(34)
    const btnSize = px(44)
    const backSpec = { x: backX, y: y, w: btnSize, h: btnSize, radius: Math.floor(btnSize / 2) }
    const backBg = this.track(createWidget(widget.FILL_RECT, {
      x: backSpec.x,
      y: backSpec.y,
      w: backSpec.w,
      h: backSpec.h,
      radius: backSpec.radius,
      color: p.cardBg
    }))
    const icoD = px(22)
    const backIco = this.track(createWidget(widget.IMG, {
      x: backX + Math.floor((btnSize - icoD) / 2),
      y: y + Math.floor((btnSize - icoD) / 2),
      w: icoD,
      h: icoD,
      auto_scale: true,
      src: iconDir + 'back.png'
    }))
    this.bindTapWithPress(backBg, backSpec, p.cardBg, p.cardPress, [backBg, backIco], onBack)

    const titleX = backX + btnSize + px(14)
    const rightLimit = isRound ? (W - px(88)) : (W - px(34))
    this.track(createWidget(widget.TEXT, {
      x: titleX,
      y: y + px(2),
      w: Math.max(px(120), rightLimit - titleX),
      h: btnSize - px(4),
      text: title,
      text_size: px(25),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    return y + btnSize + px(14)
  },

  renderVehiclePicker(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = this.renderSubPageHeader(
      '切换车辆',
      function () { ctrl.closeVehiclePicker() },
      W,
      sidePad,
      contentW,
      topPad,
      isRound,
      p,
      v.themeDay
    )

    if (v.vehicleSwitchSummary) {
      this.track(createWidget(widget.TEXT, {
        x: sidePad + px(6),
        y: y - px(4),
        w: contentW - px(12),
        h: px(26),
        text: v.vehicleSwitchSummary,
        text_size: px(19),
        color: p.muted,
        align_h: isRound ? align.CENTER_H : align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      y += px(28)
    }

    const list = Array.isArray(v.vehicles) ? v.vehicles : []
    const listGap = px(8) // Zepp OS List specification: 8px uniform item spacing
    for (let i = 0; i < list.length; i++) {
      const car = list[i]
      const cardH = px(76)
      const normalColor = car.active ? p.cardActive : (car.focused ? (p.badgeBg || p.cardPress) : p.cardBg)
      const cardSpec = { x: sidePad, y: y, w: contentW, h: cardH, radius: px(22) }
      const cardBg = this.track(createWidget(widget.FILL_RECT, {
        x: cardSpec.x,
        y: cardSpec.y,
        w: cardSpec.w,
        h: cardSpec.h,
        radius: cardSpec.radius,
        color: normalColor
      }))
      const tagW = px(78)
      const nameWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(16),
        y: y + px(10),
        w: contentW - tagW - px(32),
        h: px(28),
        text: car.name,
        text_size: px(23),
        color: p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const tagText = car.switching ? '切换中' : (car.active ? '当前' : (car.focused ? '下一辆' : '切换'))
      const tagWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + contentW - tagW - px(16),
        y: y + px(10),
        w: tagW,
        h: px(28),
        text: tagText,
        text_size: px(19),
        color: (car.active || car.focused) ? p.accent : p.muted,
        align_h: align.RIGHT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const subWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(16),
        y: y + px(42),
        w: contentW - px(32),
        h: px(24),
        text: car.subtitle || '',
        text_size: px(18),
        color: p.subInk || p.muted,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const selectFn = (function (targetId) {
        return function () { ctrl.selectVehicle(targetId) }
      })(car.id)
      this.bindTapWithPress(cardBg, cardSpec, normalColor, p.cardPress, [cardBg, nameWidget, tagWidget, subWidget], selectFn)
      y += cardH + listGap
    }

    const btnW = isRound ? Math.min(contentW, px(240)) : contentW
    const btnX = Math.floor((W - btnW) / 2)
    this.track(createWidget(widget.BUTTON, {
      x: btnX,
      y: y + px(6),
      w: btnW,
      h: px(50),
      radius: px(25),
      text: '进入设置',
      text_size: px(21),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.openSettingsFromPicker() }
    }))
    y += px(64)

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderSettingsOverlay(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = this.renderSubPageHeader(
      '设置',
      function () { ctrl.closeSettings() },
      W,
      sidePad,
      contentW,
      topPad,
      isRound,
      p,
      v.themeDay
    )

    const listGap = px(8) // Zepp OS List specification: 8px spacing

    if (v.canSwitchVehicles) {
      y = this.renderZeppSettingRow({
        x: sidePad,
        y: y,
        w: contentW,
        title: '切换车辆',
        subtitle: v.vehicleName + '（共 ' + v.vehicles.length + ' 辆）',
        rightType: 'chevron',
        rightText: '切换',
        p: p,
        onClick: function () { ctrl.openVehiclePicker() }
      }) + listGap
    }

    y = this.renderZeppSettingRow({
      x: sidePad,
      y: y,
      w: contentW,
      title: '控车触发',
      subtitle: v.longPressEnabled ? '长按蓄力防误触' : '点击弹窗二次确认',
      rightType: 'pill',
      rightText: v.longPressEnabled ? '长按' : '弹窗',
      rightActive: v.longPressEnabled,
      p: p,
      onClick: function () { ctrl.setLongPressEnabled(!v.longPressEnabled) }
    }) + listGap

    y = this.renderZeppSettingRow({
      x: sidePad,
      y: y,
      w: contentW,
      title: '触感震动',
      subtitle: v.hapticsEnabled ? '控车与蓄力短震反馈' : '已关闭腕上震动',
      rightType: 'switch',
      rightActive: v.hapticsEnabled,
      p: p,
      onClick: function () { ctrl.setHapticsEnabled(!v.hapticsEnabled) }
    }) + listGap

    y = this.renderZeppSettingRow({
      x: sidePad,
      y: y,
      w: contentW,
      title: '配色主题',
      subtitle: v.themeSummary,
      rightType: 'chevron',
      rightText: '选择',
      p: p,
      onClick: function () { ctrl.openThemeEditor() }
    }) + listGap

    const isPaired = v.bridgeState === 'paired'
    const pairBtnW = isRound ? Math.min(contentW, px(260)) : contentW
    const pairBtnX = Math.floor((W - pairBtnW) / 2)
    this.track(createWidget(widget.BUTTON, {
      x: pairBtnX,
      y: y + px(6),
      w: pairBtnW,
      h: px(52),
      radius: px(26),
      text: isPaired ? '解除手机配对' : '重新发起手机配对',
      text_size: px(21),
      color: isPaired ? p.danger : 0xffffff,
      normal_color: isPaired ? p.cardBg : p.accent,
      press_color: p.cardPress,
      click_func: function () {
        if (isPaired) ctrl.unpairFromPhone()
        else {
          ctrl.closeSettings()
          ctrl.tapPairingAction()
        }
      }
    }))
    y += px(68)

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: y,
      w: contentW,
      h: px(28),
      text: v.versionText,
      text_size: px(18),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    this.addBottomSpacer(y + px(36), W, isRound, p)
  },

  renderZeppSettingRow(opts) {
    const p = opts.p
    const rowH = opts.subtitle ? px(74) : px(62)
    const spec = { x: opts.x, y: opts.y, w: opts.w, h: rowH, radius: px(22) }
    const bg = this.track(createWidget(widget.FILL_RECT, {
      x: spec.x,
      y: spec.y,
      w: spec.w,
      h: spec.h,
      radius: spec.radius,
      color: p.cardBg
    }))

    const rightReserve = opts.rightType === 'switch' ? px(78) : px(86)
    const textW = opts.w - px(32) - rightReserve
    const targets = [bg]

    const titleW = this.track(createWidget(widget.TEXT, {
      x: opts.x + px(16),
      y: opts.subtitle ? (opts.y + px(10)) : (opts.y + Math.floor((rowH - px(30)) / 2)),
      w: textW,
      h: px(28),
      text: opts.title,
      text_size: px(22),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    targets.push(titleW)

    if (opts.subtitle) {
      const subW = this.track(createWidget(widget.TEXT, {
        x: opts.x + px(16),
        y: opts.y + px(40),
        w: textW,
        h: px(24),
        text: opts.subtitle,
        text_size: px(18),
        color: p.muted,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      targets.push(subW)
    }

    // Zepp OS right-aligned Switch / Pill / Chevron control
    if (opts.rightType === 'switch') {
      const swW = px(60)
      const swH = px(32)
      const swX = opts.x + opts.w - px(16) - swW
      const swY = opts.y + Math.floor((rowH - swH) / 2)
      const swTrack = this.track(createWidget(widget.FILL_RECT, {
        x: swX,
        y: swY,
        w: swW,
        h: swH,
        radius: Math.floor(swH / 2),
        color: opts.rightActive ? p.accent : (p.trackBg || p.cardDisabled)
      }))
      const knobD = px(24)
      const knob = this.track(createWidget(widget.FILL_RECT, {
        x: opts.rightActive ? (swX + swW - knobD - px(4)) : (swX + px(4)),
        y: swY + Math.floor((swH - knobD) / 2),
        w: knobD,
        h: knobD,
        radius: Math.floor(knobD / 2),
        color: 0xffffff
      }))
      targets.push(swTrack, knob)
    } else if (opts.rightType === 'pill') {
      const pillW = px(68)
      const pillH = px(34)
      const pillX = opts.x + opts.w - px(16) - pillW
      const pillY = opts.y + Math.floor((rowH - pillH) / 2)
      const pillBg = this.track(createWidget(widget.FILL_RECT, {
        x: pillX,
        y: pillY,
        w: pillW,
        h: pillH,
        radius: Math.floor(pillH / 2),
        color: opts.rightActive ? (p.badgeActiveBg || p.cardActive) : (p.badgeBg || p.heroBg)
      }))
      const pillTxt = this.track(createWidget(widget.TEXT, {
        x: pillX + px(4),
        y: pillY + px(2),
        w: pillW - px(8),
        h: pillH - px(4),
        text: opts.rightText || '',
        text_size: px(19),
        color: opts.rightActive ? p.ink : (p.subInk || p.ink),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V
      }))
      targets.push(pillBg, pillTxt)
    } else {
      const chev = this.track(createWidget(widget.TEXT, {
        x: opts.x + opts.w - px(90),
        y: opts.y + Math.floor((rowH - px(28)) / 2),
        w: px(74),
        h: px(28),
        text: (opts.rightText ? (opts.rightText + ' ›') : '›'),
        text_size: px(19),
        color: p.accent,
        align_h: align.RIGHT,
        align_v: align.CENTER_V
      }))
      targets.push(chev)
    }

    this.bindTapWithPress(bg, spec, p.cardBg, p.cardPress, targets, opts.onClick)
    return opts.y + rowH
  },

  renderThemeEditor(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = this.renderSubPageHeader(
      '配色主题',
      function () { ctrl.closeThemeEditor() },
      W,
      sidePad,
      contentW,
      topPad,
      isRound,
      p,
      v.themeDay
    )

    const listGap = px(8) // Zepp OS List specification: 8px spacing
    y = this.renderZeppRadioRow({
      x: sidePad,
      y: y,
      w: contentW,
      label: '跟随手机配色',
      selected: !!v.followPhoneTheme,
      swatchColor: p.accent,
      p: p,
      onClick: function () { ctrl.selectThemeSource(true, '') }
    }) + listGap

    for (let i = 0; i < v.themeScenes.length; i++) {
      const scene = v.themeScenes[i]
      const active = !v.followPhoneTheme && v.activeThemeId === scene.id
      y = this.renderZeppRadioRow({
        x: sidePad,
        y: y,
        w: contentW,
        label: scene.name,
        selected: active,
        swatchColor: themeSwatchById(scene.id, v.themeDay),
        p: p,
        onClick: (function (sceneId) {
          return function () { ctrl.selectThemeSource(false, sceneId) }
        })(scene.id)
      }) + listGap
    }

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderZeppRadioRow(opts) {
    const p = opts.p
    const rowH = px(60)
    const normalColor = opts.selected ? p.cardActive : p.cardBg
    const spec = { x: opts.x, y: opts.y, w: opts.w, h: rowH, radius: px(20) }
    const bg = this.track(createWidget(widget.FILL_RECT, {
      x: spec.x,
      y: spec.y,
      w: spec.w,
      h: spec.h,
      radius: spec.radius,
      color: normalColor
    }))

    const swatchD = px(12)
    const swatch = this.track(createWidget(widget.FILL_RECT, {
      x: opts.x + px(16),
      y: opts.y + Math.floor((rowH - swatchD) / 2),
      w: swatchD,
      h: swatchD,
      radius: Math.floor(swatchD / 2),
      color: opts.swatchColor
    }))

    const radioD = px(24)
    const radioX = opts.x + opts.w - px(16) - radioD
    const radioY = opts.y + Math.floor((rowH - radioD) / 2)
    const lbl = this.track(createWidget(widget.TEXT, {
      x: opts.x + px(38),
      y: opts.y + Math.floor((rowH - px(30)) / 2),
      w: radioX - (opts.x + px(46)),
      h: px(30),
      text: opts.label,
      text_size: px(22),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    // Zepp OS right-aligned Radio Button indicator
    const radioOuter = this.track(createWidget(widget.FILL_RECT, {
      x: radioX,
      y: radioY,
      w: radioD,
      h: radioD,
      radius: Math.floor(radioD / 2),
      color: opts.selected ? p.accent : (p.trackBg || p.badgeBg)
    }))
    const innerD = opts.selected ? px(10) : px(16)
    const radioInner = this.track(createWidget(widget.FILL_RECT, {
      x: radioX + Math.floor((radioD - innerD) / 2),
      y: radioY + Math.floor((radioD - innerD) / 2),
      w: innerD,
      h: innerD,
      radius: Math.floor(innerD / 2),
      color: opts.selected ? 0xffffff : normalColor
    }))

    this.bindTapWithPress(bg, spec, normalColor, p.cardPress, [bg, swatch, lbl, radioOuter, radioInner], opts.onClick)
    return opts.y + rowH
  },

  renderOverlayToast(v, W, isRound, p) {
    if (!v.toastText) return
    const pad = isRound ? px(64) : px(36)
    const toastW = W - pad * 2
    const toastY = isRound ? px(30) : px(20)
    this.track(createWidget(widget.FILL_RECT, {
      x: pad,
      y: toastY,
      w: toastW,
      h: px(48),
      radius: px(24),
      color: p.overlayBg
    }))
    this.track(createWidget(widget.TEXT, {
      x: pad + px(16),
      y: toastY + px(4),
      w: toastW - px(32),
      h: px(40),
      text: v.toastText,
      text_size: px(19),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
  },

  addBottomSpacer(cursorY, W, isRound, p) {
    this.track(createWidget(widget.FILL_RECT, {
      x: 0,
      y: cursorY,
      w: W,
      h: isRound ? px(76) : px(46),
      color: p.bg
    }))
  },

  renderSquareOuterFrame(sq, W, H) {
    const pad = px(5)
    const lineW = px(5)
    const pPct = Math.max(0, Math.min(100, sq.primaryPct || 0))
    const sPct = Math.max(0, Math.min(100, sq.secondaryRenderPct || 0))

    if (sq.sqStyle === 'squircle_halo') {
      const boxW = W - pad * 2
      const boxH = H - pad * 2
      // Concentric corner radius matching Amazfit square watches (R=86px physical screen -> ~78px at 5px inset)
      const cornerR = Math.min(px(78), Math.floor(Math.min(boxW, boxH) * 0.21))
      const cornerD = cornerR * 2
      const arcLen = Math.round(0.5 * Math.PI * cornerR)
      const isDual = sq.channel === 'dual' && sq.secondaryPct >= 0
      if (widget.STROKE_RECT) {
        this.track(createWidget(widget.STROKE_RECT, {
          x: pad,
          y: pad,
          w: boxW,
          h: boxH,
          radius: cornerR,
          line_width: lineW,
          color: sq.trackColor,
          enable: false
        }))
      }
      if (isDual) {
        const gapHalf = px(8)
        const halfSpan = Math.max(px(10), Math.floor(W / 2) - gapHalf - (pad + cornerR))
        const sideSpan = Math.max(px(16), boxH - cornerD)
        const cPerim = halfSpan * 2 + sideSpan + arcLen * 2

        if (pPct > 0) {
          let remL = Math.round(cPerim * (pPct / 100))
          const bL = Math.min(remL, halfSpan)
          if (bL > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: Math.floor(W / 2) - gapHalf - bL, y: H - pad - lineW, w: bL, h: lineW,
              radius: px(2), color: sq.primaryColor, enable: false
            }))
            remL -= bL
          }
          const aBL = Math.min(remL, arcLen)
          if (aBL > 0 && widget.ARC) {
            const deg = Math.max(6, Math.round(90 * (aBL / arcLen)))
            this.track(createWidget(widget.ARC, {
              x: pad, y: H - pad - cornerD, w: cornerD, h: cornerD,
              start_angle: 90, end_angle: 90 + deg, line_width: lineW, color: sq.primaryColor, enable: false
            }))
            remL -= aBL
          }
          const sL = Math.min(remL, sideSpan)
          if (sL > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: pad, y: H - pad - cornerR - sL, w: lineW, h: sL,
              radius: px(2), color: sq.primaryColor, enable: false
            }))
            remL -= sL
          }
          const aTL = Math.min(remL, arcLen)
          if (aTL > 0 && widget.ARC) {
            const deg = Math.max(6, Math.round(90 * (aTL / arcLen)))
            this.track(createWidget(widget.ARC, {
              x: pad, y: pad, w: cornerD, h: cornerD,
              start_angle: 180, end_angle: 180 + deg, line_width: lineW, color: sq.primaryColor, enable: false
            }))
            remL -= aTL
          }
          const tL = Math.min(remL, halfSpan)
          if (tL > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: pad + cornerR, y: pad, w: tL, h: lineW,
              radius: px(2), color: sq.primaryColor, enable: false
            }))
          }
        }

        if (sPct > 0) {
          let remR = Math.round(cPerim * (sPct / 100))
          const bR = Math.min(remR, halfSpan)
          if (bR > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: Math.floor(W / 2) + gapHalf, y: H - pad - lineW, w: bR, h: lineW,
              radius: px(2), color: sq.secondaryColor, enable: false
            }))
            remR -= bR
          }
          const aBR = Math.min(remR, arcLen)
          if (aBR > 0 && widget.ARC) {
            const deg = Math.max(6, Math.round(90 * (aBR / arcLen)))
            this.track(createWidget(widget.ARC, {
              x: W - pad - cornerD, y: H - pad - cornerD, w: cornerD, h: cornerD,
              start_angle: 90 - deg, end_angle: 90, line_width: lineW, color: sq.secondaryColor, enable: false
            }))
            remR -= aBR
          }
          const sR = Math.min(remR, sideSpan)
          if (sR > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: W - pad - lineW, y: H - pad - cornerR - sR, w: lineW, h: sR,
              radius: px(2), color: sq.secondaryColor, enable: false
            }))
            remR -= sR
          }
          const aTR = Math.min(remR, arcLen)
          if (aTR > 0 && widget.ARC) {
            const deg = Math.max(6, Math.round(90 * (aTR / arcLen)))
            this.track(createWidget(widget.ARC, {
              x: W - pad - cornerD, y: pad, w: cornerD, h: cornerD,
              start_angle: 360 - deg, end_angle: 360, line_width: lineW, color: sq.secondaryColor, enable: false
            }))
            remR -= aTR
          }
          const tR = Math.min(remR, halfSpan)
          if (tR > 0) {
            this.track(createWidget(widget.FILL_RECT, {
              x: W - pad - cornerR - tR, y: pad, w: tR, h: lineW,
              radius: px(2), color: sq.secondaryColor, enable: false
            }))
          }
        }
      } else if (pPct > 0) {
        const topHalf = Math.max(px(12), Math.floor((boxW - cornerD) / 2))
        const sideSpan = Math.max(px(16), boxH - cornerD)
        const botSpan = Math.max(px(24), boxW - cornerD)
        const totalPerim = topHalf * 2 + sideSpan * 2 + botSpan + arcLen * 4
        let rem = Math.round(totalPerim * (pPct / 100))

        const seg1 = Math.min(rem, topHalf)
        if (seg1 > 0) {
          this.track(createWidget(widget.FILL_RECT, {
            x: Math.floor(W / 2), y: pad, w: seg1, h: lineW,
            radius: px(2), color: sq.primaryColor, enable: false
          }))
          rem -= seg1
        }
        const aTR = Math.min(rem, arcLen)
        if (aTR > 0 && widget.ARC) {
          const deg = Math.max(6, Math.round(90 * (aTR / arcLen)))
          this.track(createWidget(widget.ARC, {
            x: W - pad - cornerD, y: pad, w: cornerD, h: cornerD,
            start_angle: 270, end_angle: 270 + deg, line_width: lineW, color: sq.primaryColor, enable: false
          }))
          rem -= aTR
        }
        const seg2 = Math.min(rem, sideSpan)
        if (seg2 > 0) {
          this.track(createWidget(widget.FILL_RECT, {
            x: W - pad - lineW, y: pad + cornerR, w: lineW, h: seg2,
            radius: px(2), color: sq.primaryColor, enable: false
          }))
          rem -= seg2
        }
        const aBR = Math.min(rem, arcLen)
        if (aBR > 0 && widget.ARC) {
          const deg = Math.max(6, Math.round(90 * (aBR / arcLen)))
          this.track(createWidget(widget.ARC, {
            x: W - pad - cornerD, y: H - pad - cornerD, w: cornerD, h: cornerD,
            start_angle: 0, end_angle: deg, line_width: lineW, color: sq.primaryColor, enable: false
          }))
          rem -= aBR
        }
        const seg3 = Math.min(rem, botSpan)
        if (seg3 > 0) {
          this.track(createWidget(widget.FILL_RECT, {
            x: W - pad - cornerR - seg3, y: H - pad - lineW, w: seg3, h: lineW,
            radius: px(2), color: sq.primaryColor, enable: false
          }))
          rem -= seg3
        }
        const aBL = Math.min(rem, arcLen)
        if (aBL > 0 && widget.ARC) {
          const deg = Math.max(6, Math.round(90 * (aBL / arcLen)))
          this.track(createWidget(widget.ARC, {
            x: pad, y: H - pad - cornerD, w: cornerD, h: cornerD,
            start_angle: 90, end_angle: 90 + deg, line_width: lineW, color: sq.primaryColor, enable: false
          }))
          rem -= aBL
        }
        const seg4 = Math.min(rem, sideSpan)
        if (seg4 > 0) {
          this.track(createWidget(widget.FILL_RECT, {
            x: pad, y: H - pad - cornerR - seg4, w: lineW, h: seg4,
            radius: px(2), color: sq.primaryColor, enable: false
          }))
          rem -= seg4
        }
        const aTL = Math.min(rem, arcLen)
        if (aTL > 0 && widget.ARC) {
          const deg = Math.max(6, Math.round(90 * (aTL / arcLen)))
          this.track(createWidget(widget.ARC, {
            x: pad, y: pad, w: cornerD, h: cornerD,
            start_angle: 180, end_angle: 180 + deg, line_width: lineW, color: sq.primaryColor, enable: false
          }))
          rem -= aTL
        }
        const seg5 = Math.min(rem, topHalf)
        if (seg5 > 0) {
          this.track(createWidget(widget.FILL_RECT, {
            x: pad + cornerR, y: pad, w: seg5, h: lineW,
            radius: px(2), color: sq.primaryColor, enable: false
          }))
        }
      }
    } else if (sq.sqStyle === 'dual_rail') {
      const railY = px(82)
      const railH = Math.max(px(120), H - px(164))
      const leftX = pad
      const rightX = W - pad - lineW
      this.track(createWidget(widget.FILL_RECT, {
        x: leftX,
        y: railY,
        w: lineW,
        h: railH,
        radius: px(3),
        color: sq.trackColor,
        enable: false
      }))
      this.track(createWidget(widget.FILL_RECT, {
        x: rightX,
        y: railY,
        w: lineW,
        h: railH,
        radius: px(3),
        color: sq.trackColor,
        enable: false
      }))
      if (pPct > 0) {
        const leftFill = Math.max(lineW, Math.round(railH * (pPct / 100)))
        this.track(createWidget(widget.FILL_RECT, {
          x: leftX,
          y: railY + railH - leftFill,
          w: lineW,
          h: leftFill,
          radius: px(3),
          color: sq.primaryColor,
          enable: false
        }))
      }
      if (sPct > 0) {
        const rightFill = Math.max(lineW, Math.round(railH * (sPct / 100)))
        this.track(createWidget(widget.FILL_RECT, {
          x: rightX,
          y: railY + railH - rightFill,
          w: lineW,
          h: rightFill,
          radius: px(3),
          color: sq.secondaryColor,
          enable: false
        }))
      }
    }

    if (sq.badgeText) {
      this.track(createWidget(widget.TEXT, {
        x: Math.floor((W - px(196)) / 2),
        y: H - px(34),
        w: px(196),
        h: px(22),
        text: sq.badgeText,
        text_size: px(17),
        color: sq.sqStyle === 'dual_rail' ? 0xb8cde0 : sq.primaryColor,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS,
        enable: false
      }))
    }
  },

  renderSquareHudControlButtons(v, x, w, startY, bottomBarY, p, ctrl, fontScale) {
    const slots = Array.isArray(v.slots) ? v.slots.slice(0, 4) : []
    const count = slots.length
    if (count === 0) return
    const iconDir = v.themeDay ? 'day-icons/' : 'icons/'
    const availH = Math.max(px(88), bottomBarY - startY - px(12))
    const dockH = Math.min(px(108), availH)
    const dockY = startY + Math.floor((availH - dockH) / 2)
    const gap = px(8)
    const pillW = Math.floor((w - gap * (count - 1)) / count)

    for (let i = 0; i < count; i++) {
      const slot = slots[i]
      const px0 = x + i * (pillW + gap)
      const isHolding = v.holdingAction === slot.id
      const bgColor = isHolding
        ? p.accent
        : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))
      const badgeColor = isHolding
        ? (p.badgeActiveBg || p.cardActive)
        : (slot.active ? (p.badgeActiveBg || p.cardPress) : (slot.ready ? (p.badgeBg || p.cardPress) : (p.badgeDisabledBg || p.heroBg)))
      const pillSpec = { x: px0, y: dockY, w: pillW, h: dockH, radius: px(24) }

      const pill = this.track(createWidget(widget.FILL_RECT, {
        x: pillSpec.x,
        y: pillSpec.y,
        w: pillSpec.w,
        h: pillSpec.h,
        radius: pillSpec.radius,
        color: bgColor
      }))
      const badgeD = px(36)
      const badgeX = px0 + Math.floor((pillW - badgeD) / 2)
      const badgeY = dockY + px(12)
      const badge = this.track(createWidget(widget.FILL_RECT, {
        x: badgeX,
        y: badgeY,
        w: badgeD,
        h: badgeD,
        radius: Math.floor(badgeD / 2),
        color: badgeColor
      }))
      const icoD = px(20)
      const ico = this.track(createWidget(widget.IMG, {
        x: badgeX + Math.floor((badgeD - icoD) / 2),
        y: badgeY + Math.floor((badgeD - icoD) / 2),
        w: icoD,
        h: icoD,
        alpha: isHolding || slot.ready || slot.loading ? 255 : 145,
        auto_scale: true,
        src: slot.icon || (iconDir + 'settings.png')
      }))
      const shortText = isHolding
        ? (v.holdProgress + '%')
        : (slot.label.length > 4 ? slot.label.slice(0, 4) : slot.label)
      const lbl = this.track(createWidget(widget.TEXT, {
        x: px0 + px(4),
        y: dockY + dockH - px(38),
        w: pillW - px(8),
        h: px(26),
        text: shortText,
        text_size: px(Math.round(19 * Math.min(1.06, fontScale))),
        color: isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents(pill, pillSpec, bgColor, p.cardPress, [pill, badge, ico, lbl], slot.id, v.longPressEnabled, ctrl)
    }
  }
})
