// Single native binding layer for BlueOS watch modules.
// All protocol, chunking, and UI controller decisions live in pure .mjs files for Node unit testing.
// IMPORTANT: Never instantiate GattServer at module top-level or import runtime.js from app.ux —
// blueos-pack compiles app.ux and Garage/index.ux as isolated QuickJS bundles without shared state.

import bluetooth from '@blueos.bluetooth.ble'
import storage from '@blueos.storage.storage'
import fileStorage from '@blueos.storage.file'
import networkFetch from '@blueos.network.fetch'
import vibrator from '@blueos.hardware.vibrator.vibrator'
import brightness from '@blueos.hardware.display.brightness'
import manifest from '../manifest.json'
import { createBleMailboxServer } from './ble-server-core.mjs'
import { createGarageController } from './garage-controller.mjs'
import { IS_LITE_BUILD } from './lite-flag.mjs'

export function checkRuntimeCapabilities() {
  const missing = []
  if (typeof Uint8Array === 'undefined') missing.push('Uint8Array')
  if (typeof ArrayBuffer === 'undefined') missing.push('ArrayBuffer')
  if (typeof setTimeout === 'undefined' || typeof setTimeout !== 'function') missing.push('setTimeout')
  if (typeof clearTimeout === 'undefined' || typeof clearTimeout !== 'function') missing.push('clearTimeout')
  if (typeof Object.assign !== 'function') missing.push('Object.assign')
  return missing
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

const hapticsAdapter = {
  short: function () {
    if (!vibrator || typeof vibrator.vibrate !== 'function') return
    vibrator.vibrate({ mode: 'short' })
  }
}

const brightnessAdapter = {
  setKeepScreenOn: function (keepOn) {
    if (!brightness || typeof brightness.setKeepScreenOn !== 'function') return
    brightness.setKeepScreenOn({ keepScreenOn: !!keepOn })
  }
}

const fileStorageAdapter = {
  exists: function (uri, callback) {
    if (!fileStorage) { callback(false); return }
    if (typeof fileStorage.access === 'function') {
      fileStorage.access({
        uri: uri,
        success: function () { callback(true) },
        fail: function () { callback(false) }
      })
      return
    }
    if (typeof fileStorage.get === 'function') {
      fileStorage.get({
        uri: uri,
        success: function () { callback(true) },
        fail: function () { callback(false) }
      })
      return
    }
    callback(false)
  },
  writeBytes: function (uri, bytes, callback) {
    if (!fileStorage || typeof fileStorage.writeArrayBuffer !== 'function') {
      callback(false)
      return
    }
    const buf = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
    fileStorage.writeArrayBuffer({
      uri: uri,
      buffer: buf,
      success: function () { callback(true) },
      fail: function () { callback(false) }
    })
  },
  remove: function (uri, callback) {
    if (!fileStorage || typeof fileStorage.delete !== 'function') {
      if (callback) callback(false)
      return
    }
    fileStorage.delete({
      uri: uri,
      success: function () { if (callback) callback(true) },
      fail: function () { if (callback) callback(false) }
    })
  },
  list: function (dirUri, callback) {
    if (!fileStorage || typeof fileStorage.list !== 'function') {
      callback([])
      return
    }
    fileStorage.list({
      uri: dirUri,
      success: function (data) {
        const raw = data && Array.isArray(data.fileList) ? data.fileList : []
        const uris = []
        for (let i = 0; i < raw.length; i++) {
          const item = raw[i]
          const u = item && typeof item.uri === 'string' ? item.uri : ''
          if (!u) continue
          uris.push(u.indexOf('internal://') === 0 ? u : ('internal://files/' + u.replace(/^\/+/, '')))
        }
        callback(uris)
      },
      fail: function () { callback([]) }
    })
  }
}

const httpFetchAdapter = {
  getText: function (url, timeoutMs, callback) {
    if (!networkFetch || typeof networkFetch.fetch !== 'function') {
      callback(false, 0, '')
      return
    }
    networkFetch.fetch({
      url: url,
      method: 'GET',
      responseType: 'text',
      timeout: typeof timeoutMs === 'number' && timeoutMs > 0 ? timeoutMs : 8000,
      success: function (res) {
        const code = res && typeof res.code === 'number' ? res.code : 200
        const body = res && typeof res.data === 'string' ? res.data : ''
        callback(code >= 200 && code < 300, code, body)
      },
      fail: function (_data, code) {
        callback(false, typeof code === 'number' ? code : 0, '')
      }
    })
  }
}

export function createWatchAppSession(onRender, hostHooks) {
  let controller = null
  const missing = checkRuntimeCapabilities()
  const hooks = hostHooks || {}
  const bundledVersion = manifest && typeof manifest.versionName === 'string'
    ? manifest.versionName
    : (typeof hooks.appVersion === 'string' ? hooks.appVersion : '')
  const bundledCode = manifest && typeof manifest.versionCode === 'number'
    ? manifest.versionCode
    : (typeof hooks.appVersionCode === 'number' ? hooks.appVersionCode : 0)
  const isLite = typeof hooks.lite === 'boolean' ? hooks.lite : IS_LITE_BUILD

  const bleServer = createBleMailboxServer({
    ble: bluetooth,
    allowDynamicMtu: false,
    hooks: {
      onDiagnostic: function (line) {
        if (controller) controller.recordDiagnostic(line)
      },
      onMessage: function (text) {
        if (controller) controller.onPhoneMessage(text)
      },
      onConnectionChange: function (isOnline) {
        if (controller) controller.onConnectionChange(isOnline)
      },
      onSessionReset: function () {
        if (controller) controller.onSessionReset()
      }
    }
  })

  controller = createGarageController({
    transport: bleServer,
    storage: storageAdapter,
    fileStore: isLite ? null : fileStorageAdapter,
    httpFetch: isLite ? null : httpFetchAdapter,
    haptics: hapticsAdapter,
    brightness: brightnessAdapter,
    lite: isLite,
    appVersion: bundledVersion,
    appVersionCode: bundledCode,
    deviceType: typeof hooks.deviceType === 'string' ? hooks.deviceType : 'watch-square',
    exitApp: typeof hooks.exitApp === 'function' ? hooks.exitApp : null,
    onRender: function (state) {
      if (missing.length > 0 && !state.connectionOnline) {
        state.updatedText = '缺少: ' + missing.join(', ')
      }
      onRender(state)
    }
  })

  bleServer.start()
  return controller
}
