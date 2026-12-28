// Single native HarmonyOS Lite Wearable binding layer (`@system.*` + `wearengine.js`).
// All protocol, 1 KB framing, P2P state machine, and UI controller logic live in pure `.mjs` modules.

import storage from '@system.storage'
import file from '@system.file'
import vibrator from '@system.vibrator'
import brightness from '@system.brightness'
import device from '@system.device'
import router from '@system.router'
import app from '@system.app'
import { Builder, P2pClient } from './wearengine.js'
import { createGarageController } from './garage-controller.mjs'

export const WATCH_APP_VERSION = '0.1.4'
export const WATCH_APP_VERSION_CODE = 5

function sharedState() {
  const instance = getApp()
  return (instance.data || instance).shared
}

function notifyListeners(state) {
  const renderListeners = sharedState().listeners
  for (let i = 0; i < renderListeners.length; i++) {
    try {
      renderListeners[i](state)
    } catch (_e) {}
  }
}

const storageAdapter = {
  get: function (key, callback) {
    if (!storage || typeof storage.get !== 'function') return
    storage.get({
      key: key,
      default: '',
      success: function (data) {
        callback(typeof data === 'string' ? data : '')
      },
      fail: function () {}
    })
  },
  set: function (key, value) {
    if (!storage || typeof storage.set !== 'function') return
    storage.set({
      key: key,
      value: String(value),
      success: function () {},
      fail: function () {}
    })
  }
}

const fileAdapter = {
  unlink: function (uri) {
    if (!file || typeof file.delete !== 'function' || !uri) return
    file.delete({
      uri: uri,
      success: function () {},
      fail: function () {}
    })
  }
}

const hapticsAdapter = {
  short: function () {
    if (!vibrator || typeof vibrator.vibrate !== 'function') return
    try {
      vibrator.vibrate({ mode: 'short' })
    } catch (_e) {}
  }
}

const brightnessAdapter = {
  setKeepScreenOn: function (keepOn) {
    if (!brightness || typeof brightness.setKeepScreenOn !== 'function') return
    try {
      brightness.setKeepScreenOn({ keepScreenOn: !!keepOn })
    } catch (_e) {}
  }
}

function detectDeviceShape(controller) {
  if (!device || typeof device.getInfo !== 'function') return
  try {
    device.getInfo({
      success: function (info) {
        if (!info) return
        const shape = typeof info.screenShape === 'string' ? info.screenShape.toLowerCase() : ''
        const w = Number(info.width) || 0
        const h = Number(info.height) || 0
        const isSquare = shape === 'rect' || shape === 'square' || (w > 0 && h > 0 && Math.abs(w - h) >= 24)
        controller.setDeviceType(isSquare ? 'watch-square' : 'watch-round')
      },
      fail: function () {}
    })
  } catch (_e) {}
}

export function getSharedWatchController() {
  registerSharedRuntime()
  const shared = sharedState()
  if (shared.session) return shared.session

  let controller = null
  const transport = shared.createTransport({
    createP2pClient: function () {
      return new P2pClient()
    },
    buildTextMessage: function (text) {
      const builder = new Builder()
      builder.setDescription(text)
      return builder.build()
    },
    hooks: {
      onMessage: function (text) {
        if (controller) controller.onPhoneMessage(text)
      },
      onFileReceived: function (fileName, uri) {
        if (controller) controller.onFileReceived(fileName, uri)
      },
      onConnectionChange: function (online) {
        if (controller) controller.onConnectionChange(online)
      },
      onFingerprintChanged: function () {
        if (controller) notifyListeners(controller.getState())
      }
    }
  })

  controller = createGarageController({
    transport: transport,
    storage: storageAdapter,
    fileStore: fileAdapter,
    haptics: hapticsAdapter,
    brightness: brightnessAdapter,
    appVersion: WATCH_APP_VERSION,
    appVersionCode: WATCH_APP_VERSION_CODE,
    deviceType: 'watch-round',
    onRender: function (state) {
      notifyListeners(state)
    }
  }, shared)

  shared.session = controller
  transport.start()
  detectDeviceShape(controller)
  return controller
}

export function subscribeWatchState(listener) {
  registerSharedRuntime()
  if (typeof listener !== 'function') return function () {}
  const renderListeners = sharedState().listeners
  if (renderListeners.indexOf(listener) === -1) {
    renderListeners.push(listener)
  }
  const ctrl = getSharedWatchController()
  listener(ctrl.getState())
  return function () {
    const idx = renderListeners.indexOf(listener)
    if (idx !== -1) renderListeners.splice(idx, 1)
  }
}

export function navigateToPage(uri) {
  if (!router || typeof router.replace !== 'function') return
  router.replace({ uri: uri })
}

export function terminateWatchApp() {
  if (app && typeof app.terminate === 'function') {
    app.terminate()
  }
}

export function registerSharedRuntime() {
  const shared = sharedState()
  if (shared && !shared.runtime) {
    shared.runtime = {
      getSharedWatchController: getSharedWatchController,
      navigateToPage: navigateToPage,
      subscribeWatchState: subscribeWatchState
    }
  }
}
