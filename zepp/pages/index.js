import { createWidget, deleteWidget, widget, align, text_style, event, setStatusBarVisible } from '@zos/ui'
import { getDeviceInfo, SCREEN_SHAPE_ROUND } from '@zos/device'
import { localStorage } from '@zos/storage'
import { Vibrator, VIBRATOR_SCENE_SHORT_LIGHT } from '@zos/sensor'
import { setPageBrightTime, resetPageBrightTime } from '@zos/display'
import { px } from '@zos/utils'
import { onGesture, offGesture, GESTURE_LEFT, GESTURE_RIGHT } from '@zos/interaction'
import { computeOrbitalButtonCenters, createZeppGarageController } from '../shared/zepp-garage-controller.mjs'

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
      appVersion: typeof versionObj.name === 'string' && versionObj.name ? versionObj.name : '0.2.0',
      appVersionCode: typeof versionObj.code === 'number' ? versionObj.code : 2,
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
    const orbitalDock = !!(isRound && v.outerRing && v.outerRing.roundLayout === 'orbital_dock')
    const squareDial = (!isRound && v.squareDial && v.squareDial.enabled) ? v.squareDial : null
    const squarePerimeter = !!(squareDial && squareDial.perimeterEnabled)
    const squareLayout = squareDial ? squareDial.sqLayout : 'classic'
    const sidePad = isRound ? (outerRing ? px(52) : px(44)) : (squarePerimeter ? px(24) : px(20))
    const contentW = W - sidePad * 2
    const topPad = isRound ? (outerRing ? px(38) : px(32)) : (squarePerimeter ? px(18) : px(14))

    const isOverlay = !!(v.confirmVisible || v.vehiclePickerOpen || v.themeEditorOpen || v.settingsOpen)
    // Pure-text single-screen main view fills exact screen height with no scrolling.
    this.track(createWidget(widget.FILL_RECT, {
      x: 0,
      y: 0,
      w: W,
      h: isOverlay ? Math.max(H, px(760)) : H,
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

    // Main pure-text single-screen layout (no image widgets or car-photo alignment)
    const fontScale = v.textScale === 'S' ? 0.90 : (v.textScale === 'L' ? 1.10 : 1.0)
    const showGear = v.showSettings !== false || v.needsPairingCard

    // 1. Header: vehicle title + connection text
    const headerX = isRound ? Math.floor((W - px(264)) / 2) : sidePad
    const headerW = isRound ? px(264) : (showGear ? contentW - px(82) : contentW)
    const headerAlign = isRound ? align.CENTER_H : align.LEFT

    if (v.showTitle !== false || v.canSwitchVehicles) {
      const titleWidget = this.track(createWidget(widget.TEXT, {
        x: headerX,
        y: topPad,
        w: headerW,
        h: px(28),
        text: v.vehicleTitleDisplay || v.vehicleName,
        text_size: px(Math.round(22 * fontScale)),
        color: p.ink,
        align_h: headerAlign,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      if (v.canSwitchVehicles) {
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
      }
    }

    const connColor = v.connectionOnline ? p.success : (v.bridgeState === 'pair_pending' ? p.warning : p.muted)
    const connLine = (v.connectionText || '连接中')
      + (v.holdingAction ? (' · 蓄力 ' + v.holdProgress + '%') : '')
    this.track(createWidget(widget.TEXT, {
      x: isRound ? Math.floor((W - px(292)) / 2) : sidePad,
      y: topPad + px(28),
      w: isRound ? px(292) : headerW,
      h: px(22),
      text: connLine,
      text_size: px(16),
      color: connColor,
      align_h: headerAlign,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    // Square screen keeps compact top-right text Settings button
    if (!isRound && showGear) {
      this.track(createWidget(widget.BUTTON, {
        x: sidePad + contentW - px(74),
        y: topPad + px(6),
        w: px(74),
        h: px(38),
        radius: px(19),
        text: '设置',
        text_size: px(17),
        color: p.ink,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.openSettings() }
      }))
    }

    let cursorY = topPad + (isRound ? px(56) : px(56))

    // Pairing card if unpaired / waiting approval / unreachable without cached data
    if (v.needsPairingCard) {
      cursorY = this.renderPairingCard(v, sidePad, contentW, cursorY, isRound, p, ctrl)
      this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear)
      return
    }

    // Paired & connected to phone, but no vehicle data or mapped controls configured yet
    if (v.needsSetupCard) {
      cursorY = this.renderSetupCard(v, sidePad, contentW, cursorY, isRound, p, ctrl)
      this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear)
      return
    }

    // 2. Pure-text Status Echo Box (vehicle range/motion + energy summary + command/refresh echo)
    const statusBoxX = isRound ? (outerRing ? px(66) : px(58)) : sidePad
    const statusBoxW = isRound ? (W - (outerRing ? px(132) : px(116))) : contentW
    const statusBoxH = isRound ? (orbitalDock ? px(88) : px(82)) : px(84)
    cursorY = this.renderStatusEchoBox(v, statusBoxX, statusBoxW, cursorY, statusBoxH, isRound, p, ctrl, fontScale)

    // 3. Control Action Buttons (Orbital lower-arc circular dock when roundLayout === 'orbital_dock', otherwise standard grid)
    const hasNotchBadge = !!(outerRing && outerRing.badgeText)
    const hasSquareBadge = !!(squarePerimeter && squareDial.badgeText)
    const bottomBarY = isRound
      ? (hasNotchBadge ? (H - px(74)) : (outerRing ? (H - px(64)) : (H - px(58))))
      : (hasSquareBadge ? (H - px(60)) : (H - px(50)))
    if (orbitalDock && Array.isArray(v.slots) && v.slots.length > 0) {
      this.renderOrbitalControlButtons(v, W, H, cursorY, bottomBarY, p, ctrl, fontScale)
    } else if (!isRound && squareLayout === 'hud_dock' && Array.isArray(v.slots) && v.slots.length > 0) {
      this.renderSquareHudControlButtons(v, sidePad, contentW, cursorY, bottomBarY, p, ctrl, fontScale)
    } else {
      const controlsMaxH = Math.max(px(112), bottomBarY - cursorY - px(10))
      const controlsX = isRound ? (outerRing ? px(52) : px(44)) : sidePad
      const controlsW = isRound ? (W - (outerRing ? px(104) : px(88))) : contentW
      this.renderControlTextButtons(v, controlsX, controlsW, cursorY, controlsMaxH, p, ctrl, fontScale, !isRound && squareLayout === 'bento_2x2')
    }

    // 4. Bottom pure-text action bar (`刷新` / `设置`)
    this.renderBottomBar(v, W, H, isRound, p, ctrl, showGear, bottomBarY)
  },

  renderStatusEchoBox(v, x, w, startY, boxH, isRound, p, ctrl, fontScale) {
    const hasToast = !!(v.toastText && v.toastText.trim())
    const bgRect = this.track(createWidget(widget.FILL_RECT, {
      x: x,
      y: startY,
      w: w,
      h: boxH,
      radius: px(18),
      color: p.heroBg
    }))

    const heroDisplay = v.heroUnit ? (v.heroValue + ' ' + v.heroUnit) : v.heroValue
    const primaryStatus = v.motion ? (heroDisplay + ' · ' + v.motion) : heroDisplay
    const alignH = isRound ? align.CENTER_H : align.LEFT
    const textX = x + px(14)
    const textW = w - px(28)

    const primaryWidget = this.track(createWidget(widget.TEXT, {
      x: textX,
      y: startY + px(6),
      w: textW,
      h: px(30),
      text: primaryStatus,
      text_size: px(Math.round(24 * fontScale)),
      color: p.ink,
      align_h: alignH,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    const energyText = buildEnergySummaryText(v.energyItems)
    const energyWidget = this.track(createWidget(widget.TEXT, {
      x: textX,
      y: startY + px(36),
      w: textW,
      h: px(20),
      text: energyText || (v.isCached ? '当前为离线缓存车况' : '暂无分项能源信息'),
      text_size: px(15),
      color: energyText ? p.ink : p.muted,
      align_h: alignH,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    const echoText = hasToast
      ? v.toastText.trim()
      : (v.refreshing ? '正在刷新车况…' : ((v.updatedText || '待刷新') + ' · 点此刷新'))
    const echoColor = hasToast ? p.accent : (v.refreshing ? p.accent : p.muted)
    const echoWidget = this.track(createWidget(widget.TEXT, {
      x: textX,
      y: startY + px(56),
      w: textW,
      h: px(20),
      text: echoText,
      text_size: px(15),
      color: echoColor,
      align_h: alignH,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    const onTapRefresh = function () { ctrl.tapRefresh() }
    bgRect.addEventListener(event.CLICK_UP, onTapRefresh)
    primaryWidget.addEventListener(event.CLICK_UP, onTapRefresh)
    energyWidget.addEventListener(event.CLICK_UP, onTapRefresh)
    echoWidget.addEventListener(event.CLICK_UP, onTapRefresh)

    return startY + boxH + px(12)
  },

  renderControlTextButtons(v, x, w, startY, maxH, p, ctrl, fontScale, bentoMode) {
    const rows = Array.isArray(v.slotRows) ? v.slotRows : []
    if (rows.length === 0) {
      const emptyH = Math.min(maxH, px(128))
      const emptyBg = this.track(createWidget(widget.FILL_RECT, {
        x: x,
        y: startY,
        w: w,
        h: emptyH,
        radius: px(18),
        color: p.cardBg
      }))
      const emptyText = this.track(createWidget(widget.TEXT, {
        x: x + px(16),
        y: startY + px(14),
        w: w - px(32),
        h: px(60),
        text: v.emptyText || '暂无可用控车操作',
        text_size: px(18),
        color: p.ink,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.WRAP
      }))
      const emptySub = this.track(createWidget(widget.TEXT, {
        x: x + px(16),
        y: startY + emptyH - px(36),
        w: w - px(32),
        h: px(24),
        text: v.toastText || v.emptySubText || '点此在手机打开或刷新',
        text_size: px(15),
        color: p.accent,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const onTapEmpty = function () { ctrl.tapOpenPhone() }
      emptyBg.addEventListener(event.CLICK_UP, onTapEmpty)
      emptyText.addEventListener(event.CLICK_UP, onTapEmpty)
      emptySub.addEventListener(event.CLICK_UP, onTapEmpty)
      return startY + emptyH
    }

    const rowCount = rows.length
    const gap = rowCount >= 3 ? px(8) : px(10)
    const rawTileH = Math.floor((maxH - gap * (rowCount - 1)) / rowCount)
    const tileH = Math.max(px(52), Math.min(rowCount === 1 ? px(100) : px(90), rawTileH))
    const totalH = tileH * rowCount + gap * (rowCount - 1)
    let y = startY + (rowCount === 1 ? Math.max(0, Math.floor((maxH - totalH) / 2)) : 0)

    for (let r = 0; r < rowCount; r++) {
      const row = rows[r]
      const cols = row.tiles.length
      const tileW = Math.floor((w - gap * (cols - 1)) / cols)

      for (let c = 0; c < cols; c++) {
        const slot = row.tiles[c]
        const tileX = x + c * (tileW + gap)
        const isHolding = v.holdingAction === slot.id
        const bgColor = isHolding
          ? p.accent
          : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))

        const rect = this.track(createWidget(widget.FILL_RECT, {
          x: tileX,
          y: y,
          w: tileW,
          h: tileH,
          radius: bentoMode ? px(24) : px(18),
          color: bgColor
        }))

        const statusHint = isHolding
          ? ('蓄力 ' + v.holdProgress + '%')
          : (typeof slot.hint === 'string' ? slot.hint.trim() : '')
        const labelSize = Math.round((cols >= 3 ? 18 : 21) * fontScale)
        const labelColor = isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : p.muted)

        let labelWidget = null
        let hintWidget = null
        if (statusHint && tileH >= px(64)) {
          labelWidget = this.track(createWidget(widget.TEXT, {
            x: tileX + px(8),
            y: y + Math.floor(tileH * 0.16),
            w: tileW - px(16),
            h: px(28),
            text: slot.label,
            text_size: px(labelSize),
            color: labelColor,
            align_h: align.CENTER_H,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
          hintWidget = this.track(createWidget(widget.TEXT, {
            x: tileX + px(8),
            y: y + Math.floor(tileH * 0.56),
            w: tileW - px(16),
            h: px(22),
            text: statusHint,
            text_size: px(15),
            color: isHolding ? 0xffffff : (slot.active ? p.accent : p.muted),
            align_h: align.CENTER_H,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
        } else {
          const singleText = statusHint ? (slot.label + '·' + statusHint) : slot.label
          labelWidget = this.track(createWidget(widget.TEXT, {
            x: tileX + px(6),
            y: y + px(4),
            w: tileW - px(12),
            h: tileH - px(8),
            text: singleText,
            text_size: px(labelSize),
            color: labelColor,
            align_h: align.CENTER_H,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
        }

        this.bindSlotEvents([rect, labelWidget, hintWidget], slot.id, v.longPressEnabled, ctrl)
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
      // Left EV flank (114°..246° clockwise upward) + Right Fuel flank (294°..426° upward from 426°)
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
        x: Math.floor((W - px(184)) / 2),
        y: H - px(28),
        w: px(184),
        h: px(20),
        text: ring.badgeText,
        text_size: px(14),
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

      const orb = this.track(createWidget(widget.FILL_RECT, {
        x: bx,
        y: by,
        w: d,
        h: d,
        radius: Math.floor(d / 2),
        color: bgColor
      }))
      const shortLabel = isHolding
        ? (v.holdProgress + '%')
        : (slot.label.length > 3 ? slot.label.slice(0, 3) : slot.label)
      const lbl = this.track(createWidget(widget.TEXT, {
        x: bx + px(6),
        y: by + Math.floor(d * 0.24),
        w: d - px(12),
        h: Math.floor(d * 0.52),
        text: shortLabel,
        text_size: px(Math.round(18 * Math.min(1.06, fontScale))),
        color: isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents([orb, lbl], slot.id, v.longPressEnabled, ctrl)
    }

    if (slots.length >= 5) {
      const extra = slots[4]
      const pillW = px(116)
      const pillH = px(38)
      const px0 = Math.floor((W - pillW) / 2)
      const py0 = Math.max(startY, bottomBarY - px(136))
      const isHolding = v.holdingAction === extra.id
      const bg = this.track(createWidget(widget.FILL_RECT, {
        x: px0,
        y: py0,
        w: pillW,
        h: pillH,
        radius: px(19),
        color: isHolding ? p.accent : (extra.active ? p.cardActive : (extra.ready ? p.cardBg : p.cardDisabled))
      }))
      const txt = this.track(createWidget(widget.TEXT, {
        x: px0 + px(8),
        y: py0 + px(4),
        w: pillW - px(16),
        h: pillH - px(8),
        text: isHolding ? ('蓄力 ' + v.holdProgress + '%') : extra.label,
        text_size: px(16),
        color: isHolding ? 0xffffff : (extra.ready ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents([bg, txt], extra.id, v.longPressEnabled, ctrl)
    }
  },

  renderBottomBar(v, W, H, isRound, p, ctrl, showGear, overrideBarY) {
    const barH = px(40)
    const barY = typeof overrideBarY === 'number' ? overrideBarY : (isRound ? (H - px(58)) : (H - px(50)))
    const gap = px(12)

    if (isRound && showGear) {
      const btnW = px(112)
      const startX = Math.floor((W - (btnW * 2 + gap)) / 2)
      this.track(createWidget(widget.BUTTON, {
        x: startX,
        y: barY,
        w: btnW,
        h: barH,
        radius: px(20),
        text: v.refreshing ? '刷新中' : '刷新',
        text_size: px(17),
        color: p.ink,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.tapRefresh() }
      }))
      this.track(createWidget(widget.BUTTON, {
        x: startX + btnW + gap,
        y: barY,
        w: btnW,
        h: barH,
        radius: px(20),
        text: '设置',
        text_size: px(17),
        color: p.ink,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.openSettings() }
      }))
      return
    }

    const btnW = isRound ? px(160) : (W - px(40))
    const startX = Math.floor((W - btnW) / 2)
    this.track(createWidget(widget.BUTTON, {
      x: startX,
      y: barY,
      w: btnW,
      h: barH,
      radius: px(20),
      text: v.refreshing ? '刷新中…' : '刷新车况',
      text_size: px(17),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.tapRefresh() }
    }))
  },

  renderPairingCard(v, sidePad, contentW, startY, isRound, p, ctrl) {
    const cardH = isRound ? px(244) : px(256)
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(22),
      color: p.heroBg
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(16),
      w: contentW - px(36),
      h: px(34),
      text: v.pairingTitle,
      text_size: px(23),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(54),
      w: contentW - px(36),
      h: px(108),
      text: v.toastText || v.pairingHint,
      text_size: px(18),
      color: v.toastText ? p.accent : p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(64),
      w: contentW - px(36),
      h: px(48),
      radius: px(24),
      text: v.pairingActionLabel,
      text_size: px(20),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapPairingAction() }
    }))

    return startY + cardH + px(12)
  },

  renderSetupCard(v, sidePad, contentW, startY, isRound, p, ctrl) {
    const cardH = isRound ? px(244) : px(256)
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(22),
      color: p.heroBg
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(16),
      w: contentW - px(36),
      h: px(34),
      text: v.setupTitle || '手机已连接 · 待绑车',
      text_size: px(22),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(54),
      w: contentW - px(36),
      h: px(108),
      text: v.toastText || v.setupHint || v.emptyText,
      text_size: px(18),
      color: v.toastText ? p.accent : p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(64),
      w: contentW - px(36),
      h: px(48),
      radius: px(24),
      text: v.setupActionLabel || '在手机上打开',
      text_size: px(20),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapOpenPhone() }
    }))

    return startY + cardH + px(12)
  },

  bindSlotEvents(widgetsList, actionId, longPressEnabled, ctrl) {
    for (let i = 0; i < widgetsList.length; i++) {
      const target = widgetsList[i]
      if (!target) continue
      if (longPressEnabled) {
        target.addEventListener(event.CLICK_DOWN, function () {
          ctrl.holdStart(actionId)
        })
        target.addEventListener(event.CLICK_UP, function () {
          if (ctrl.getState().holdingAction === actionId) {
            ctrl.holdCancel()
            ctrl.tapSlot(actionId)
          }
        })
      } else {
        target.addEventListener(event.CLICK_UP, function () {
          ctrl.tapSlot(actionId)
        })
      }
    }
  },

  renderConfirmOverlay(v, W, _H, isRound, p, ctrl) {
    const sidePad = isRound ? px(46) : px(22)
    const contentW = W - sidePad * 2
    const topY = isRound ? px(82) : px(64)

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY,
      w: contentW,
      h: px(40),
      text: v.confirmTitle,
      text_size: px(26),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY + px(48),
      w: contentW,
      h: px(104),
      text: v.executing ? '正在发送车控指令…' : v.confirmBody,
      text_size: px(20),
      color: v.executing ? p.accent : p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const gap = px(12)
    const btnW = Math.floor((contentW - gap) / 2)
    const btnY = topY + px(174)
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: btnY,
      w: btnW,
      h: px(54),
      radius: px(27),
      text: '取消',
      text_size: px(21),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.dismissConfirm() }
    }))
    this.track(createWidget(widget.BUTTON, {
      x: sidePad + btnW + gap,
      y: btnY,
      w: btnW,
      h: px(54),
      radius: px(27),
      text: v.executing ? '执行中' : '确认',
      text_size: px(21),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.confirmExecute() }
    }))
  },

  renderVehiclePicker(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(104),
      h: px(42),
      radius: px(21),
      text: '← 返回',
      text_size: px(18),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeVehiclePicker() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(114),
      y: y,
      w: contentW - px(114),
      h: px(42),
      text: '切换车辆',
      text_size: px(22),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(50)

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: y,
      w: contentW,
      h: px(24),
      text: v.vehicleSwitchSummary || '',
      text_size: px(16),
      color: p.muted,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    y += px(30)

    const list = Array.isArray(v.vehicles) ? v.vehicles : []
    for (let i = 0; i < list.length; i++) {
      const car = list[i]
      const cardH = px(72)
      const cardBg = this.track(createWidget(widget.FILL_RECT, {
        x: sidePad,
        y: y,
        w: contentW,
        h: cardH,
        radius: px(18),
        color: car.active ? p.cardActive : (car.focused ? p.cardPress : p.cardBg)
      }))
      const tagW = px(82)
      const nameWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(14),
        y: y + px(8),
        w: contentW - tagW - px(24),
        h: px(28),
        text: (car.active ? '✓ ' : (car.focused ? '→ ' : '')) + car.name,
        text_size: px(20),
        color: p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const tagWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + contentW - tagW - px(12),
        y: y + px(8),
        w: tagW,
        h: px(28),
        text: car.switching ? '切换中' : (car.active ? '当前' : (car.focused ? '下一辆' : '切换')),
        text_size: px(16),
        color: (car.active || car.focused) ? p.accent : p.muted,
        align_h: align.RIGHT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const subWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(14),
        y: y + px(38),
        w: contentW - px(28),
        h: px(24),
        text: car.subtitle || '',
        text_size: px(16),
        color: p.muted,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const selectFn = (function (targetId) {
        return function () { ctrl.selectVehicle(targetId) }
      })(car.id)
      cardBg.addEventListener(event.CLICK_UP, selectFn)
      nameWidget.addEventListener(event.CLICK_UP, selectFn)
      tagWidget.addEventListener(event.CLICK_UP, selectFn)
      subWidget.addEventListener(event.CLICK_UP, selectFn)
      y += cardH + px(10)
    }

    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y + px(4),
      w: contentW,
      h: px(48),
      radius: px(16),
      text: '进入设置',
      text_size: px(19),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.openSettingsFromPicker() }
    }))
    y += px(60)

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderSettingsOverlay(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(104),
      h: px(42),
      radius: px(21),
      text: '← 返回',
      text_size: px(18),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeSettings() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(114),
      y: y,
      w: contentW - px(114),
      h: px(42),
      text: '设置',
      text_size: px(22),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(54)

    const items = []
    if (v.canSwitchVehicles) {
      items.push({
        label: '切换车辆 · ' + v.vehicleName + '（' + v.vehicles.length + '）',
        onClick: function () { ctrl.openVehiclePicker() }
      })
    }
    items.push(
      {
        label: '触发方式 · ' + (v.longPressEnabled ? '长按蓄力' : '弹框确认'),
        onClick: function () { ctrl.setLongPressEnabled(!v.longPressEnabled) }
      },
      {
        label: '车控震动 · ' + (v.hapticsEnabled ? '开启' : '关闭'),
        onClick: function () { ctrl.setHapticsEnabled(!v.hapticsEnabled) }
      },
      {
        label: '配色 · ' + v.themeSummary,
        onClick: function () { ctrl.openThemeEditor() }
      },
      {
        label: v.bridgeState === 'paired' ? '解除手机配对' : '重新发起手机配对',
        danger: v.bridgeState === 'paired',
        onClick: function () {
          if (v.bridgeState === 'paired') ctrl.unpairFromPhone()
          else {
            ctrl.closeSettings()
            ctrl.tapPairingAction()
          }
        }
      }
    )

    for (let i = 0; i < items.length; i++) {
      const entry = items[i]
      this.track(createWidget(widget.BUTTON, {
        x: sidePad,
        y: y,
        w: contentW,
        h: px(52),
        radius: px(16),
        text: entry.label,
        text_size: px(19),
        color: entry.danger ? p.danger : p.ink,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: entry.onClick
      }))
      y += px(62)
    }

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: y + px(4),
      w: contentW,
      h: px(28),
      text: v.versionText + ' · 纯文本单屏',
      text_size: px(15),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V
    }))
    this.addBottomSpacer(y + px(38), W, isRound, p)
  },

  renderThemeEditor(v, W, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(104),
      h: px(42),
      radius: px(21),
      text: '← 返回',
      text_size: px(18),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeThemeEditor() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(114),
      y: y,
      w: contentW - px(114),
      h: px(42),
      text: '配色主题',
      text_size: px(22),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(54)

    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: contentW,
      h: px(50),
      radius: px(16),
      text: (v.followPhoneTheme ? '✓ ' : '') + '跟随手机配色',
      text_size: px(19),
      color: p.ink,
      normal_color: v.followPhoneTheme ? p.cardActive : p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.selectThemeSource(true, '') }
    }))
    y += px(58)

    for (let i = 0; i < v.themeScenes.length; i++) {
      const scene = v.themeScenes[i]
      const active = !v.followPhoneTheme && v.activeThemeId === scene.id
      this.track(createWidget(widget.BUTTON, {
        x: sidePad,
        y: y,
        w: contentW,
        h: px(48),
        radius: px(16),
        text: (active ? '✓ ' : '') + scene.name,
        text_size: px(19),
        color: p.ink,
        normal_color: active ? p.cardActive : p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.selectThemeSource(false, scene.id) }
      }))
      y += px(56)
    }

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderOverlayToast(v, W, isRound, p) {
    if (!v.toastText) return
    const pad = isRound ? px(56) : px(24)
    const toastW = W - pad * 2
    const toastY = isRound ? px(24) : px(12)
    this.track(createWidget(widget.FILL_RECT, {
      x: pad,
      y: toastY,
      w: toastW,
      h: px(46),
      radius: px(23),
      color: p.overlayBg
    }))
    this.track(createWidget(widget.TEXT, {
      x: pad + px(14),
      y: toastY + px(4),
      w: toastW - px(28),
      h: px(38),
      text: v.toastText,
      text_size: px(17),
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
      h: isRound ? px(70) : px(34),
      color: p.bg
    }))
  },

  renderSquareOuterFrame(sq, W, H) {
    const pad = px(4)
    const lineW = px(5)
    const pPct = Math.max(0, Math.min(100, sq.primaryPct || 0))
    const sPct = Math.max(0, Math.min(100, sq.secondaryRenderPct || 0))

    if (sq.sqStyle === 'squircle_halo') {
      const boxW = W - pad * 2
      const boxH = H - pad * 2
      const cornerR = px(32)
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
      const railY = px(56)
      const railH = Math.max(px(120), H - px(112))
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
        x: Math.floor((W - px(210)) / 2),
        y: H - px(22),
        w: px(210),
        h: px(18),
        text: sq.badgeText,
        text_size: px(13),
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
    const dockH = px(74)
    const dockY = Math.max(startY, bottomBarY - dockH - px(10))
    const gap = px(8)
    const pillW = Math.floor((w - gap * (count - 1)) / count)

    for (let i = 0; i < count; i++) {
      const slot = slots[i]
      const px0 = x + i * (pillW + gap)
      const isHolding = v.holdingAction === slot.id
      const bgColor = isHolding
        ? p.accent
        : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))

      const pill = this.track(createWidget(widget.FILL_RECT, {
        x: px0,
        y: dockY,
        w: pillW,
        h: dockH,
        radius: px(22),
        color: bgColor
      }))
      const shortText = isHolding
        ? (v.holdProgress + '%')
        : (slot.label.length > 4 ? slot.label.slice(0, 4) : slot.label)
      const lbl = this.track(createWidget(widget.TEXT, {
        x: px0 + px(4),
        y: dockY + px(16),
        w: pillW - px(8),
        h: dockH - px(32),
        text: shortText,
        text_size: px(Math.round(18 * Math.min(1.06, fontScale))),
        color: isHolding ? 0xffffff : ((slot.ready || slot.loading) ? p.ink : p.muted),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      this.bindSlotEvents([pill, lbl], slot.id, v.longPressEnabled, ctrl)
    }
  }
})
