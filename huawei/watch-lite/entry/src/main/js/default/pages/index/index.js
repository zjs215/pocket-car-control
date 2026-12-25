import {
  getSharedWatchController,
  navigateToPage,
  subscribeWatchState
} from '../../lib/runtime.js'

function clampBarPx(percent) {
  var num = typeof percent === 'number' && isFinite(percent) ? percent : 0
  if (num <= 0) return 0
  if (num >= 100) return 150
  return Math.max(8, Math.round((num * 150) / 100))
}

export default {
  data: {
    isRound: true,
    themeDay: false,
    hasThemeArt: false,
    themeArt: '',
    showTitle: true,
    showSettings: true,
    vehicleTitleDisplay: '我的座驾',
    canSwitchVehicles: false,
    motionDotColor: '#8999a6',
    statusLine: '等待连接',
    showSetupSection: true,
    setupTitle: '待连接手机端',
    setupHint: '请在手机「口袋车控 → 穿戴设备」选择华为运动手表并完成授权',
    setupActionLabel: '刷新连接状态',
    showCockpitSection: false,
    showCarImage: false,
    carImage: '',
    heroClass: 'hero-val',
    heroValue: '—',
    hasHeroUnit: false,
    heroUnit: '',
    hasEnergy0: false,
    energy0Text: '',
    energy0BarPx: 0,
    hasEnergy1: false,
    energy1Text: '',
    energy1BarPx: 0,
    updatedLine: '点此连接刷新',
    useTwoPage: false,
    watchPage: 0,
    waitingUnlockCancelable: false,
    showControlsSection: false,
    slotRows: [],
    holdingAction: '',
    holdProgress: 0,
    settingsIcon: 'common/images/settings.png',
    footerSettingsLabel: '车库与设置',
    confirmVisible: false,
    confirmIcon: 'common/images/settings.png',
    confirmTitle: '',
    confirmBody: '',
    executing: false,
    hasToast: false,
    toastText: ''
  },

  onInit: function () {
    var page = this
    this._unsubscribe = subscribeWatchState(function (state) {
      page.applyControllerState(state)
    })
  },

  onShow: function () {
    var ctrl = getSharedWatchController()
    ctrl.onShow()
  },

  onHide: function () {
    var ctrl = getSharedWatchController()
    ctrl.onHide()
  },

  onDestroy: function () {
    if (typeof this._unsubscribe === 'function') {
      this._unsubscribe()
      this._unsubscribe = null
    }
  },

  applyControllerState: function (state) {
    if (!state) return
    this.isRound = !!state.isRound
    this.themeDay = !!state.themeDay
    this.themeArt = state.themeArt || ''
    this.hasThemeArt = !!state.themeArt
    this.showTitle = !!state.showTitle
    this.showSettings = !!state.showSettings
    this.vehicleTitleDisplay = state.vehicleTitleDisplay || state.vehicleName || '我的座驾'
    this.canSwitchVehicles = !!state.canSwitchVehicles
    this.motionDotColor = state.motionDotColor || '#8999a6'

    var motionPart = state.motion ? (' · ' + state.motion) : ''
    this.statusLine = (state.connectionText || '等待连接') + motionPart

    var needsSetup = !!state.needsSetupCard
    this.showSetupSection = needsSetup
    this.setupTitle = state.setupTitle || '待连接手机端'
    this.setupHint = state.setupHint || ''
    this.setupActionLabel = state.setupActionLabel || '刷新连接状态'

    var twoPage = !!state.useTwoPage
    var pageIdx = state.watchPage === 1 ? 1 : 0
    this.useTwoPage = twoPage && !needsSetup
    this.watchPage = pageIdx
    this.showCockpitSection = !needsSetup && (!twoPage || pageIdx === 0)
    this.showCarImage = !!state.showCarImage && !!state.carImage
    this.carImage = state.carImage || ''

    if (state.heroCompact) {
      this.heroClass = 'hero-val-compact'
    } else if (state.textScale === 'L') {
      this.heroClass = 'hero-val-lg'
    } else {
      this.heroClass = 'hero-val'
    }
    this.heroValue = state.heroValue || '—'
    this.heroUnit = state.heroUnit || ''
    this.hasHeroUnit = !!state.heroUnit

    var items = Array.isArray(state.energyItems) ? state.energyItems : []
    this.hasEnergy0 = items.length >= 1
    if (items.length >= 1) {
      this.energy0Text = items[0].text || ''
      this.energy0BarPx = clampBarPx(items[0].percent)
    } else {
      this.energy0Text = ''
      this.energy0BarPx = 0
    }
    this.hasEnergy1 = items.length >= 2
    if (items.length >= 2) {
      this.energy1Text = items[1].text || ''
      this.energy1BarPx = clampBarPx(items[1].percent)
    } else {
      this.energy1Text = ''
      this.energy1BarPx = 0
    }

    this.updatedLine = state.refreshing ? '正在刷新车况…' : (state.updatedText || '')
    this.waitingUnlockCancelable = !!state.waitingUnlockCancelable

    var rows = Array.isArray(state.slotRows) ? state.slotRows : []
    this.slotRows = rows
    this.showControlsSection = !needsSetup && rows.length > 0 && (!twoPage || pageIdx === 1)
    this.holdingAction = state.holdingAction || ''
    this.holdProgress = state.holdProgress || 0

    this.settingsIcon = (state.themeDay ? 'common/day-icons/' : 'common/images/') + 'settings.png'
    this.footerSettingsLabel = state.canSwitchVehicles ? '我的车库与设置' : '穿戴设置'

    this.confirmVisible = !!state.confirmVisible
    this.confirmIcon = state.confirmIcon || this.settingsIcon
    this.confirmTitle = state.confirmTitle || ''
    this.confirmBody = state.confirmBody || ''
    this.executing = !!state.executing
    this.toastText = state.toastText || ''
    this.hasToast = !!state.toastText
  },

  onTitleTap: function () {
    if (this.canSwitchVehicles) {
      navigateToPage('pages/settings/settings')
      return
    }
    this.onRefreshTap()
  },

  onRefreshTap: function () {
    getSharedWatchController().tapRefresh()
  },

  onEmptySetupTap: function () {
    getSharedWatchController().tapEmptySetup()
  },

  onSelectPage0: function () {
    getSharedWatchController().setWatchPage(0)
  },

  onSelectPage1: function () {
    getSharedWatchController().setWatchPage(1)
  },

  onCancelWaitingUnlock: function () {
    getSharedWatchController().cancelWaitingUnlock()
  },

  onSlotTap: function (actionId) {
    if (typeof actionId === 'string' && actionId) {
      getSharedWatchController().tapSlot(actionId)
    }
  },

  onSlotHoldStart: function (actionId) {
    if (typeof actionId === 'string' && actionId) {
      getSharedWatchController().holdStart(actionId)
    }
  },

  onSlotHoldEnd: function () {
    getSharedWatchController().holdCancel()
  },

  onConfirmExecute: function () {
    getSharedWatchController().confirmExecute()
  },

  onDismissConfirm: function () {
    getSharedWatchController().dismissConfirm()
  },

  onOpenSettings: function () {
    navigateToPage('pages/settings/settings')
  }
}
