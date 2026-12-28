import {
  getSharedWatchController,
  navigateToPage,
  subscribeWatchState
} from '../../lib/runtime.js'

var SCENE_CYCLE = ['follow', 'classic', 'sky', 'ridge', 'city', 'coast', 'alpine']
var FP_CYCLE = ['auto', 'v3', 'legacy']

export default {
  data: {
    isRound: true,
    hasVehicles: false,
    vehicles: [],
    longPressEnabled: false,
    useTwoPage: false,
    hapticsEnabled: true,
    followPhoneTheme: true,
    activeThemeId: 'classic',
    themeSummary: '跟随手机 · 经典',
    fingerprintMode: 'auto',
    fingerprintLabel: '自动 · v3 签名 (CC0C3A4B…)',
    versionText: '腕上车控 · 华为轻鸿蒙',
    latestDiagnostic: ''
  },

  onInit: function () {
    var page = this
    this._unsubscribe = subscribeWatchState(function (state) {
      page.applyState(state)
    })
  },

  onShow: function () {
    getSharedWatchController().onShow()
  },

  onDestroy: function () {
    if (typeof this._unsubscribe === 'function') {
      this._unsubscribe()
      this._unsubscribe = null
    }
  },

  applyState: function (state) {
    if (!state) return
    this.isRound = !!state.isRound
    var list = Array.isArray(state.vehicles) ? state.vehicles : []
    this.hasVehicles = list.length >= 2
    this.vehicles = this.hasVehicles ? list : []
    this.longPressEnabled = !!state.longPressEnabled
    this.useTwoPage = !!state.useTwoPage
    this.hapticsEnabled = !!state.hapticsEnabled
    this.followPhoneTheme = !!state.followPhoneTheme
    this.activeThemeId = state.activeThemeId || 'classic'
    this.themeSummary = state.themeSummary || '跟随手机 · 经典'
    this.fingerprintMode = state.fingerprintMode || 'auto'
    this.fingerprintLabel = state.fingerprintLabel || '自动 · v3 签名 (CC0C3A4B…)'
    this.versionText = state.versionText || '腕上车控 · 华为轻鸿蒙'
    var diags = Array.isArray(state.diagnosticLines) ? state.diagnosticLines : []
    this.latestDiagnostic = diags.length > 0 ? diags[0] : '连接状态正常'
  },

  onBackHome: function () {
    navigateToPage('pages/index/index')
  },

  onPickVehicle: function (vehicleId) {
    if (typeof vehicleId === 'string' && vehicleId) {
      var switched = getSharedWatchController().selectVehicle(vehicleId)
      if (switched) {
        navigateToPage('pages/index/index')
      }
    }
  },

  onToggleTrigger: function () {
    getSharedWatchController().setLongPressEnabled(!this.longPressEnabled)
  },

  onToggleTwoPage: function () {
    getSharedWatchController().setTwoPageEnabled(!this.useTwoPage)
  },

  onToggleHaptics: function () {
    getSharedWatchController().setHapticsEnabled(!this.hapticsEnabled)
  },

  onCycleTheme: function () {
    var ctrl = getSharedWatchController()
    var currentKey = this.followPhoneTheme ? 'follow' : (this.activeThemeId || 'classic')
    var idx = SCENE_CYCLE.indexOf(currentKey)
    var nextKey = SCENE_CYCLE[(idx + 1) % SCENE_CYCLE.length]
    if (nextKey === 'follow') {
      ctrl.selectThemeSource(true, '')
    } else {
      ctrl.selectThemeSource(false, nextKey)
    }
  },

  onCycleFingerprint: function () {
    var idx = FP_CYCLE.indexOf(this.fingerprintMode)
    var nextMode = FP_CYCLE[(idx + 1) % FP_CYCLE.length]
    getSharedWatchController().setFingerprintMode(nextMode)
  },

  onReconnectNow: function () {
    getSharedWatchController().reconnectNow()
    navigateToPage('pages/index/index')
  }
}
