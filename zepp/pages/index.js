import { createWidget, deleteWidget, widget, align, text_style, event, setStatusBarVisible } from '@zos/ui'
import { getDeviceInfo, SCREEN_SHAPE_ROUND } from '@zos/device'
import { localStorage } from '@zos/storage'
import { Vibrator, VIBRATOR_SCENE_SHORT_LIGHT } from '@zos/sensor'
import { setPageBrightTime, resetPageBrightTime } from '@zos/display'
import { px } from '@zos/utils'
import { onGesture, offGesture, GESTURE_LEFT, GESTURE_RIGHT } from '@zos/interaction'
import { createZeppGarageController } from '../shared/zepp-garage-controller.mjs'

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

    const sidePad = isRound ? px(44) : px(20)
    const contentW = W - sidePad * 2
    const topPad = isRound ? px(34) : px(18)

    // Full-screen background
    this.track(createWidget(widget.FILL_RECT, {
      x: 0,
      y: 0,
      w: W,
      h: Math.max(H, px(980)),
      color: p.bg
    }))

    if (v.confirmVisible) {
      this.renderConfirmOverlay(v, W, H, isRound, p, ctrl)
      this.renderToast(v, W, isRound, p)
      return
    }

    if (v.vehiclePickerOpen) {
      this.renderVehiclePicker(v, W, H, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderToast(v, W, isRound, p)
      return
    }

    if (v.themeEditorOpen) {
      this.renderThemeEditor(v, W, H, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderToast(v, W, isRound, p)
      return
    }

    if (v.settingsOpen) {
      this.renderSettingsOverlay(v, W, H, sidePad, contentW, topPad, isRound, p, ctrl)
      this.renderToast(v, W, isRound, p)
      return
    }

    let cursorY = topPad

    // Top Header: Vehicle Name + Connection Pill + Settings Gear
    const fontScale = v.textScale === 'S' ? 0.90 : (v.textScale === 'L' ? 1.14 : 1.0)
    const showGear = v.showSettings !== false || v.needsPairingCard
    const gearSize = px(48)
    const headerW = showGear ? (contentW - gearSize - px(10)) : contentW
    if (v.showTitle !== false || v.canSwitchVehicles) {
      const titleWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad,
        y: cursorY - px(4),
        w: headerW,
        h: px(40),
        text: v.vehicleTitleDisplay || v.vehicleName,
        text_size: px(Math.round(24 * fontScale)),
        color: p.ink,
        align_h: align.LEFT,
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

    const dotColor = v.connectionOnline ? p.success : (v.bridgeState === 'pair_pending' ? p.warning : p.muted)
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: cursorY + px(40),
      w: px(10),
      h: px(10),
      radius: px(5),
      color: dotColor
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(16),
      y: cursorY + px(32),
      w: headerW - px(16),
      h: px(26),
      text: v.connectionText + (v.holdingAction ? (' · 蓄力 ' + v.holdProgress + '%') : ''),
      text_size: px(19),
      color: p.muted,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    // Settings button (honors dial.settings toggle while keeping fallback when unpaired)
    if (showGear) {
      const gearX = sidePad + contentW - gearSize
      const gearY = cursorY + px(8)
      const gearBg = this.track(createWidget(widget.FILL_RECT, {
        x: gearX,
        y: gearY,
        w: gearSize,
        h: gearSize,
        radius: px(24),
        color: p.cardBg
      }))
      const gearIcon = this.track(createWidget(widget.IMG, {
        x: gearX + px(10),
        y: gearY + px(10),
        src: v.themeDay ? 'day-icons/settings.png' : 'icons/settings.png'
      }))
      const openSettingsFn = function () { ctrl.openSettings() }
      gearBg.addEventListener(event.CLICK_UP, openSettingsFn)
      gearIcon.addEventListener(event.CLICK_UP, openSettingsFn)
    }

    cursorY += px(68)

    // Pairing card if unpaired / waiting approval / unreachable without cached data
    if (v.needsPairingCard) {
      cursorY = this.renderPairingCard(v, sidePad, contentW, cursorY, isRound, p, ctrl)
      this.addBottomSpacer(cursorY, W, isRound, p)
      this.renderToast(v, W, isRound, p)
      return
    }

    // Paired & connected to phone, but no vehicle data or mapped controls configured yet
    if (v.needsSetupCard) {
      cursorY = this.renderSetupCard(v, sidePad, contentW, cursorY, isRound, p, ctrl)
      this.addBottomSpacer(cursorY, W, isRound, p)
      this.renderToast(v, W, isRound, p)
      return
    }

    // Two-page switcher pill (`车况` / `车控`)
    if (v.useTwoPage) {
      const tabGap = px(10)
      const tabW = Math.floor((contentW - tabGap) / 2)
      const tabH = px(44)
      this.track(createWidget(widget.BUTTON, {
        x: sidePad,
        y: cursorY,
        w: tabW,
        h: tabH,
        radius: px(22),
        text: '车况',
        text_size: px(21),
        color: v.watchPage === 0 ? p.ink : p.muted,
        normal_color: v.watchPage === 0 ? p.cardActive : p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.setWatchPage(0) }
      }))
      this.track(createWidget(widget.BUTTON, {
        x: sidePad + tabW + tabGap,
        y: cursorY,
        w: tabW,
        h: tabH,
        radius: px(22),
        text: '车控',
        text_size: px(21),
        color: v.watchPage === 1 ? p.ink : p.muted,
        normal_color: v.watchPage === 1 ? p.cardActive : p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.setWatchPage(1) }
      }))
      cursorY += tabH + px(12)
    }

    // Page 0 (or Single-page): Vehicle Hero & Energy Card
    if (!v.useTwoPage || v.watchPage === 0) {
      cursorY = this.renderVehicleCard(v, sidePad, contentW, cursorY, p, ctrl)
    }

    // Page 1 (or Single-page): Control Grid
    if (!v.useTwoPage || v.watchPage === 1) {
      cursorY = this.renderControlGrid(v, sidePad, contentW, cursorY, p, ctrl)
    }

    this.addBottomSpacer(cursorY, W, isRound, p)
    this.renderToast(v, W, isRound, p)
  },

  renderPairingCard(v, sidePad, contentW, startY, isRound, p, ctrl) {
    const cardH = isRound ? px(252) : px(266)
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(24),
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
      align_v: align.CENTER_V
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(58),
      w: contentW - px(36),
      h: px(112),
      text: v.pairingHint,
      text_size: px(20),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const btnW = contentW - px(36)
    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(68),
      w: btnW,
      h: px(52),
      radius: px(26),
      text: v.pairingActionLabel,
      text_size: px(22),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapPairingAction() }
    }))

    return startY + cardH + px(14)
  },

  renderSetupCard(v, sidePad, contentW, startY, isRound, p, ctrl) {
    const cardH = isRound ? px(266) : px(278)
    this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(24),
      color: p.heroBg
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(16),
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
      y: startY + px(56),
      w: contentW - px(36),
      h: px(108),
      text: v.setupHint || v.emptyText,
      text_size: px(19),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const gap = px(10)
    const innerW = contentW - px(36)
    const primaryW = Math.floor(innerW * 0.62)
    const secondaryW = innerW - primaryW - gap

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18),
      y: startY + cardH - px(68),
      w: primaryW,
      h: px(50),
      radius: px(25),
      text: v.setupActionLabel || '在手机上打开',
      text_size: px(20),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapOpenPhone() }
    }))

    this.track(createWidget(widget.BUTTON, {
      x: sidePad + px(18) + primaryW + gap,
      y: startY + cardH - px(68),
      w: secondaryW,
      h: px(50),
      radius: px(25),
      text: '刷新',
      text_size: px(20),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardActive,
      click_func: function () { ctrl.tapRefresh() }
    }))

    return startY + cardH + px(14)
  },

  renderVehicleCard(v, sidePad, contentW, startY, p, ctrl) {
    const energyCount = v.energyItems.length
    const cardH = px(136) + (energyCount > 0 ? energyCount * px(40) + px(6) : 0)
    const heroRect = this.track(createWidget(widget.FILL_RECT, {
      x: sidePad,
      y: startY,
      w: contentW,
      h: cardH,
      radius: px(24),
      color: p.heroBg
    }))

    // Hero range value + unit
    const fontScale = v.textScale === 'S' ? 0.90 : (v.textScale === 'L' ? 1.14 : 1.0)
    const heroDisplay = v.heroUnit ? (v.heroValue + ' ' + v.heroUnit) : v.heroValue
    const heroText = this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + px(12),
      w: contentW - px(36),
      h: px(54),
      text: heroDisplay,
      text_size: px(Math.round(42 * fontScale)),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    // Motion status pill on top-right if present
    if (v.motion) {
      this.track(createWidget(widget.FILL_RECT, {
        x: sidePad + contentW - px(138),
        y: startY + px(28),
        w: px(10),
        h: px(10),
        radius: px(5),
        color: v.motionDotColor
      }))
      this.track(createWidget(widget.TEXT, {
        x: sidePad + contentW - px(122),
        y: startY + px(18),
        w: px(106),
        h: px(30),
        text: v.motion,
        text_size: px(20),
        color: p.muted,
        align_h: align.RIGHT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
    }

    let innerY = startY + px(72)
    for (let i = 0; i < energyCount; i++) {
      const item = v.energyItems[i]
      this.track(createWidget(widget.TEXT, {
        x: sidePad + px(18),
        y: innerY,
        w: contentW - px(36),
        h: px(24),
        text: item.text,
        text_size: px(19),
        color: p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      if (item.hasBar) {
        const barW = contentW - px(36)
        this.track(createWidget(widget.FILL_RECT, {
          x: sidePad + px(18),
          y: innerY + px(27),
          w: barW,
          h: px(6),
          radius: px(3),
          color: p.cardDisabled
        }))
        const fillW = Math.max(px(8), Math.round((barW * Math.max(0, Math.min(100, item.percent))) / 100))
        this.track(createWidget(widget.FILL_RECT, {
          x: sidePad + px(18),
          y: innerY + px(27),
          w: fillW,
          h: px(6),
          radius: px(3),
          color: item.id === 'fuel' ? p.warning : p.accent
        }))
      }
      innerY += px(40)
    }

    // Refresh footer row inside hero card
    const refreshText = v.refreshing ? '正在通知手机刷新车况…' : (v.updatedText + ' · 点此刷新')
    const footerWidget = this.track(createWidget(widget.TEXT, {
      x: sidePad + px(18),
      y: startY + cardH - px(42),
      w: contentW - px(36),
      h: px(30),
      text: refreshText,
      text_size: px(18),
      color: v.refreshing ? p.accent : p.muted,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    const onTapRefresh = function () { ctrl.tapRefresh() }
    heroRect.addEventListener(event.CLICK_UP, onTapRefresh)
    heroText.addEventListener(event.CLICK_UP, onTapRefresh)
    footerWidget.addEventListener(event.CLICK_UP, onTapRefresh)

    return startY + cardH + px(12)
  },

  renderControlGrid(v, sidePad, contentW, startY, p, ctrl) {
    if (!v.slotRows || v.slotRows.length === 0) {
      const emptyBg = this.track(createWidget(widget.FILL_RECT, {
        x: sidePad,
        y: startY,
        w: contentW,
        h: px(108),
        radius: px(20),
        color: p.cardBg
      }))
      const emptyLabel = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(16),
        y: startY + px(12),
        w: contentW - px(32),
        h: px(54),
        text: v.emptyText,
        text_size: px(20),
        color: p.ink,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.WRAP
      }))
      const emptySub = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(16),
        y: startY + px(68),
        w: contentW - px(32),
        h: px(26),
        text: v.emptySubText || '点此在手机打开或刷新',
        text_size: px(17),
        color: p.accent,
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const onTapEmpty = function () { ctrl.tapOpenPhone() }
      emptyBg.addEventListener(event.CLICK_UP, onTapEmpty)
      emptyLabel.addEventListener(event.CLICK_UP, onTapEmpty)
      emptySub.addEventListener(event.CLICK_UP, onTapEmpty)
      return startY + px(120)
    }

    let y = startY
    const gap = px(10)
    const tileH = px(94)

    for (let r = 0; r < v.slotRows.length; r++) {
      const row = v.slotRows[r]
      const cols = row.tiles.length
      const tileW = Math.floor((contentW - gap * (cols - 1)) / cols)

      for (let c = 0; c < cols; c++) {
        const slot = row.tiles[c]
        const tileX = sidePad + c * (tileW + gap)
        const isHolding = v.holdingAction === slot.id
        const bgColor = isHolding
          ? p.accent
          : (slot.active ? p.cardActive : (slot.ready ? p.cardBg : p.cardDisabled))

        const rect = this.track(createWidget(widget.FILL_RECT, {
          x: tileX,
          y: y,
          w: tileW,
          h: tileH,
          radius: px(20),
          color: bgColor
        }))

        const iconWidget = this.track(createWidget(widget.IMG, {
          x: tileX + px(14),
          y: y + px(12),
          src: slot.icon
        }))

        const tileScale = v.textScale === 'S' ? 0.90 : (v.textScale === 'L' ? 1.12 : 1.0)
        const labelWidget = this.track(createWidget(widget.TEXT, {
          x: tileX + px(14),
          y: y + px(48),
          w: tileW - px(24),
          h: px(24),
          text: slot.label,
          text_size: px(Math.round((cols >= 3 ? 19 : 21) * tileScale)),
          color: slot.ready || slot.loading ? p.ink : p.muted,
          align_h: align.LEFT,
          align_v: align.CENTER_V,
          text_style: text_style.ELLIPSIS
        }))

        let hintWidget = null
        if (slot.hint) {
          hintWidget = this.track(createWidget(widget.TEXT, {
            x: tileX + px(54),
            y: y + px(16),
            w: tileW - px(64),
            h: px(24),
            text: slot.hint,
            text_size: px(16),
            color: slot.active ? p.accent : p.muted,
            align_h: align.RIGHT,
            align_v: align.CENTER_V,
            text_style: text_style.ELLIPSIS
          }))
        }

        this.bindSlotEvents([rect, iconWidget, labelWidget, hintWidget], slot.id, v.longPressEnabled, ctrl)
      }

      y += tileH + gap
    }

    return y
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

  renderConfirmOverlay(v, W, H, isRound, p, ctrl) {
    const sidePad = isRound ? px(46) : px(22)
    const contentW = W - sidePad * 2
    const topY = isRound ? px(66) : px(46)

    this.track(createWidget(widget.IMG, {
      x: Math.floor((W - px(40)) / 2),
      y: topY,
      src: v.confirmIcon
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY + px(48),
      w: contentW,
      h: px(40),
      text: v.confirmTitle,
      text_size: px(28),
      color: p.ink,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: topY + px(96),
      w: contentW,
      h: px(96),
      text: v.executing ? '正在发送车控指令…' : v.confirmBody,
      text_size: px(21),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V,
      text_style: text_style.WRAP
    }))

    const gap = px(12)
    const btnW = Math.floor((contentW - gap) / 2)
    const btnY = topY + px(210)
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: btnY,
      w: btnW,
      h: px(56),
      radius: px(28),
      text: '取消',
      text_size: px(22),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.dismissConfirm() }
    }))
    this.track(createWidget(widget.BUTTON, {
      x: sidePad + btnW + gap,
      y: btnY,
      w: btnW,
      h: px(56),
      radius: px(28),
      text: v.executing ? '执行中' : '确认',
      text_size: px(22),
      color: 0xffffff,
      normal_color: p.accent,
      press_color: p.cardActive,
      click_func: function () { ctrl.confirmExecute() }
    }))
  },

  renderVehiclePicker(v, W, _H, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(112),
      h: px(44),
      radius: px(22),
      text: '← 返回',
      text_size: px(20),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeVehiclePicker() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(122),
      y: y,
      w: contentW - px(122),
      h: px(44),
      text: '切换车辆',
      text_size: px(24),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(52)

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: y,
      w: contentW,
      h: px(26),
      text: v.vehicleSwitchSummary || '',
      text_size: px(18),
      color: p.muted,
      align_h: align.LEFT,
      align_v: align.CENTER_V,
      text_style: text_style.ELLIPSIS
    }))
    y += px(34)

    const list = Array.isArray(v.vehicles) ? v.vehicles : []
    for (let i = 0; i < list.length; i++) {
      const car = list[i]
      const cardH = px(78)
      const cardBg = this.track(createWidget(widget.FILL_RECT, {
        x: sidePad,
        y: y,
        w: contentW,
        h: cardH,
        radius: px(20),
        color: car.active ? p.cardActive : (car.focused ? p.cardPress : p.cardBg)
      }))
      const tagW = px(82)
      const nameWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + px(16),
        y: y + px(10),
        w: contentW - tagW - px(28),
        h: px(30),
        text: (car.active ? '✓ ' : (car.focused ? '→ ' : '')) + car.name,
        text_size: px(21),
        color: p.ink,
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text_style: text_style.ELLIPSIS
      }))
      const tagWidget = this.track(createWidget(widget.TEXT, {
        x: sidePad + contentW - tagW - px(14),
        y: y + px(10),
        w: tagW,
        h: px(30),
        text: car.switching ? '切换中' : (car.active ? '当前' : (car.focused ? '下一辆' : '切换')),
        text_size: px(18),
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
        text_size: px(17),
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
      h: px(52),
      radius: px(18),
      text: '⚙ 进入穿戴设置',
      text_size: px(20),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.openSettingsFromPicker() }
    }))
    y += px(64)

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderSettingsOverlay(v, W, _H, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(112),
      h: px(44),
      radius: px(22),
      text: '← 返回',
      text_size: px(20),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeSettings() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(122),
      y: y,
      w: contentW - px(122),
      h: px(44),
      text: '穿戴设置',
      text_size: px(24),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(58)

    const items = []
    if (v.canSwitchVehicles) {
      items.push({
        label: '切换车辆 · ' + v.vehicleName + '（' + v.vehicles.length + '）',
        onClick: function () { ctrl.openVehiclePicker() }
      })
    }
    items.push(
      {
        label: '穿戴布局 · ' + (v.useTwoPage ? '双屏' : '单屏'),
        onClick: function () { ctrl.setTwoPageEnabled(!v.useTwoPage) }
      },
      {
        label: '触发方式 · ' + (v.longPressEnabled ? '长按蓄力' : '弹框确认'),
        onClick: function () { ctrl.setLongPressEnabled(!v.longPressEnabled) }
      },
      {
        label: '车控震动 · ' + (v.hapticsEnabled ? '开启' : '关闭'),
        onClick: function () { ctrl.setHapticsEnabled(!v.hapticsEnabled) }
      },
      {
        label: '主题 · ' + v.themeSummary,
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
        h: px(56),
        radius: px(18),
        text: entry.label,
        text_size: px(20),
        color: entry.danger ? p.danger : p.ink,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: entry.onClick
      }))
      y += px(66)
    }

    this.track(createWidget(widget.TEXT, {
      x: sidePad,
      y: y + px(4),
      w: contentW,
      h: px(32),
      text: v.versionText,
      text_size: px(17),
      color: p.muted,
      align_h: align.CENTER_H,
      align_v: align.CENTER_V
    }))
    this.addBottomSpacer(y + px(42), W, isRound, p)
  },

  renderThemeEditor(v, W, _H, sidePad, contentW, topPad, isRound, p, ctrl) {
    let y = topPad
    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: px(112),
      h: px(44),
      radius: px(22),
      text: '← 返回',
      text_size: px(20),
      color: p.ink,
      normal_color: p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.closeThemeEditor() }
    }))
    this.track(createWidget(widget.TEXT, {
      x: sidePad + px(122),
      y: y,
      w: contentW - px(122),
      h: px(44),
      text: '穿戴主题',
      text_size: px(24),
      color: p.ink,
      align_h: align.LEFT,
      align_v: align.CENTER_V
    }))
    y += px(58)

    this.track(createWidget(widget.BUTTON, {
      x: sidePad,
      y: y,
      w: contentW,
      h: px(52),
      radius: px(18),
      text: (v.followPhoneTheme ? '✓ ' : '') + '跟随手机主题',
      text_size: px(20),
      color: p.ink,
      normal_color: v.followPhoneTheme ? p.cardActive : p.cardBg,
      press_color: p.cardPress,
      click_func: function () { ctrl.selectThemeSource(true, '') }
    }))
    y += px(62)

    for (let i = 0; i < v.themeScenes.length; i++) {
      const scene = v.themeScenes[i]
      const active = !v.followPhoneTheme && v.activeThemeId === scene.id
      this.track(createWidget(widget.BUTTON, {
        x: sidePad,
        y: y,
        w: contentW,
        h: px(50),
        radius: px(16),
        text: (active ? '✓ ' : '') + scene.name,
        text_size: px(20),
        color: p.ink,
        normal_color: active ? p.cardActive : p.cardBg,
        press_color: p.cardPress,
        click_func: function () { ctrl.selectThemeSource(false, scene.id) }
      }))
      y += px(58)
    }

    if (!v.followPhoneTheme && v.activeThemeId !== 'classic') {
      const modeLabel = v.activeThemeMode === 'schedule'
        ? '日夜切换 · 自动（06:00-18:00 日景）'
        : ('日夜切换 · 固定' + (v.activeThemeVariant === 'day' ? '日景' : '夜景'))
      this.track(createWidget(widget.BUTTON, {
        x: sidePad,
        y: y + px(4),
        w: contentW,
        h: px(52),
        radius: px(18),
        text: modeLabel,
        text_size: px(19),
        color: p.accent,
        normal_color: p.cardBg,
        press_color: p.cardPress,
        click_func: function () {
          if (v.activeThemeMode === 'schedule') ctrl.selectLocalThemeMode('fixed', 'night')
          else if (v.activeThemeVariant === 'night') ctrl.selectLocalThemeMode('fixed', 'day')
          else ctrl.selectLocalThemeMode('schedule', 'night')
        }
      }))
      y += px(64)
    }

    this.addBottomSpacer(y, W, isRound, p)
  },

  renderToast(v, W, isRound, p) {
    if (!v.toastText) return
    const pad = isRound ? px(56) : px(24)
    const toastW = W - pad * 2
    const toastY = isRound ? px(28) : px(14)
    this.track(createWidget(widget.FILL_RECT, {
      x: pad,
      y: toastY,
      w: toastW,
      h: px(54),
      radius: px(27),
      color: p.overlayBg
    }))
    this.track(createWidget(widget.TEXT, {
      x: pad + px(14),
      y: toastY + px(6),
      w: toastW - px(28),
      h: px(42),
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
      h: isRound ? px(74) : px(36),
      color: p.bg
    }))
  }
})
