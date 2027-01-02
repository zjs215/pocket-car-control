// Clean Apache-2.0 compatible HarmonyOS Lite Wearable Wear Engine P2P JS wrapper over `@system.wearengine`.
// Supports both SDK P2P style (`peerPkgName`/`peerFingerPrint`/`ping`) and GT firmware native style
// (`setPackageName`/`setFingerprint`/`detect`/`isRegister`/`deviceId: "remote"`).

import wearengine from '@system.wearengine'

export var MessageType = {
  MESSAGE_TYPE_DATA: 0,
  MESSAGE_TYPE_FILE: 1
}

var isTransferring = false
var noop = function () {}

export function Builder() {
  this.messageInfo = ''
}

Builder.prototype.setDescription = function (description) {
  this.messageInfo = typeof description === 'string' ? description : String(description || '')
  this.messageType = MessageType.MESSAGE_TYPE_DATA
  return this
}

Builder.prototype.setPayload = function (data) {
  if (!data) return this
  if (typeof data === 'object' && typeof data.name === 'string') {
    this.messageType = MessageType.MESSAGE_TYPE_FILE
    this.messageInfo = data
    return this
  }
  return this.setDescription(typeof data === 'string' ? data : '')
}

Builder.prototype.build = function () {
  var msg = new Message()
  msg.data = this.messageInfo
  msg.type = this.messageType
  return msg
}

export function Message() {
  this.data = ''
  this.type = MessageType.MESSAGE_TYPE_DATA
}

Message.prototype.getData = function () {
  return this.data
}

Message.prototype.getType = function () {
  return this.type
}

Message.prototype.getDescription = function () {
  return this.type === MessageType.MESSAGE_TYPE_DATA ? this.data : null
}

Message.prototype.getFile = function () {
  return this.type === MessageType.MESSAGE_TYPE_FILE ? this.data : null
}

export function P2pClient() {
  var self = this
  this.peerPkgName = ''
  this.peerFingerPrint = ''
  this.version = (wearengine && typeof wearengine.subscribeMsg === 'function') ? 401 : 200
  if (wearengine && typeof wearengine.getWearEngineVersion === 'function') {
    try {
      wearengine.getWearEngineVersion({
        sdkVersion: '3',
        complete: function (data) {
          var raw = data && typeof data === 'object' ? data.data : data
          var parsed = Number(raw)
          if (parsed > 0) self.version = parsed
        },
        fail: noop
      })
    } catch (_e) {}
  }
}

P2pClient.prototype.setPeerPkgName = function (peerPkgName) {
  this.peerPkgName = peerPkgName || ''
  if (this.peerPkgName && wearengine && typeof wearengine.setPackageName === 'function') {
    try {
      wearengine.setPackageName({
        appName: this.peerPkgName,
        complete: noop,
        fail: noop
      })
    } catch (_e) {}
  }
}

P2pClient.prototype.setPeerFingerPrint = function (fingerPrint) {
  this.peerFingerPrint = fingerPrint || ''
  if (this.peerPkgName && this.peerFingerPrint && wearengine && typeof wearengine.setFingerprint === 'function') {
    try {
      wearengine.setFingerprint({
        appName: this.peerPkgName,
        appCert: this.peerFingerPrint,
        complete: noop,
        fail: noop
      })
    } catch (_e) {}
  }
}

P2pClient.prototype.ping = function (pingCallback) {
  var cb = pingCallback || {}
  var successCall = typeof cb.onSuccess === 'function' ? cb.onSuccess : noop
  var failCall = typeof cb.onFailure === 'function' ? cb.onFailure : noop
  var pingResult = typeof cb.onPingResult === 'function' ? cb.onPingResult : noop

  if (!this.peerPkgName || !wearengine) {
    pingResult({ data: 'ERROR_CODE_INVALID_ARGUMENT', code: 5 })
    failCall()
    return
  }
  if (typeof wearengine.ping === 'function') {
    wearengine.ping({
      peerPkgName: this.peerPkgName,
      bundleName: this.peerPkgName,
      complete: function (ret) {
        successCall()
        pingResult(ret)
      },
      fail: function (_err, code) {
        pingResult({ data: 'ERROR_CODE_PING', code: code || 204 })
        failCall()
      }
    })
    return
  }
  if (typeof wearengine.detect === 'function') {
    wearengine.detect({
      bundleName: this.peerPkgName,
      success: function () {
        successCall()
        pingResult({ code: 202 })
      },
      fail: function (_err, code) {
        pingResult({ data: 'ERROR_CODE_PING', code: code || 204 })
        failCall()
      }
    })
    return
  }
  pingResult({ data: 'ERROR_CODE_INVALID_ARGUMENT', code: 5 })
  failCall()
}

P2pClient.prototype.registerReceiver = function (receiver) {
  var cb = receiver || {}
  var onSuccess = typeof cb.onSuccess === 'function' ? cb.onSuccess : noop
  var onFailure = typeof cb.onFailure === 'function' ? cb.onFailure : noop
  var onReceive = typeof cb.onReceiveMessage === 'function' ? cb.onReceiveMessage : noop

  if (!this.peerPkgName || !wearengine || typeof wearengine.subscribeMsg !== 'function') {
    onFailure()
    return
  }
  wearengine.subscribeMsg({
    peerPkgName: this.peerPkgName,
    peerFingerPrint: this.peerFingerPrint,
    success: function (data) {
      onSuccess()
      if (!data || data.isRegister) return
      if (data.isFileType || data.type === MessageType.MESSAGE_TYPE_FILE) {
        onReceive({
          isFileType: true,
          type: MessageType.MESSAGE_TYPE_FILE,
          name: data.file || data.name || data.data || '',
          mode: data.mode || '',
          mode2: data.mode2 || ''
        })
      } else if (typeof data === 'string') {
        onReceive(data)
      } else if (typeof data.message === 'string') {
        onReceive(data.message)
      } else {
        onReceive(typeof data.data === 'string' ? data.data : data)
      }
    },
    fail: function () {
      onFailure()
    }
  })
}

P2pClient.prototype.send = function (message, sendCallback) {
  var cb = sendCallback || {}
  var onSuccess = typeof cb.onSuccess === 'function' ? cb.onSuccess : noop
  var onFailure = typeof cb.onFailure === 'function' ? cb.onFailure : noop
  var onSendResult = typeof cb.onSendResult === 'function' ? cb.onSendResult : noop
  var onSendProgress = typeof cb.onSendProgress === 'function' ? cb.onSendProgress : noop

  if (!message || !this.peerPkgName || !wearengine) {
    onFailure()
    onSendResult({ data: 'Invalid argument', code: 5 })
    return
  }

  if (message.getType() === MessageType.MESSAGE_TYPE_DATA) {
    if (typeof wearengine.sendMsg !== 'function') {
      onFailure()
      onSendResult({ data: 'sendMsg unavailable', code: 207 })
      return
    }
    wearengine.sendMsg({
      deviceId: 'remote',
      bundleName: this.peerPkgName,
      abilityName: '',
      peerPkgName: this.peerPkgName,
      peerFingerPrint: this.peerFingerPrint,
      message: message.getDescription(),
      success: function () {
        onSuccess()
        onSendResult({ data: 'ERROR_CODE_COMM_SUCCESS', code: 206 })
      },
      fail: function (errData, errCode) {
        onFailure()
        onSendResult({ data: errData || 'ERROR_CODE_COMM_FAIL', code: errCode || 207 })
      }
    })
    return
  }

  if (isTransferring || typeof wearengine.uploadFile !== 'function') {
    onFailure()
    onSendResult({ data: 'File busy or unsupported', code: 10 })
    return
  }
  var fileObj = message.getFile()
  if (!fileObj || !fileObj.name) {
    onFailure()
    onSendResult({ data: 'Invalid file', code: 5 })
    return
  }
  isTransferring = true
  wearengine.uploadFile({
    peerPkgName: this.peerPkgName,
    peerFingerPrint: this.peerFingerPrint,
    file: {
      name: fileObj.name,
      mode: fileObj.mode || 'text',
      mode2: fileObj.mode2 || 'RW'
    },
    success: function () {
      isTransferring = false
      onSuccess()
      onSendResult({ data: 'ERROR_CODE_COMM_SUCCESS', code: 206 })
    },
    progress: function (progressData) {
      onSendProgress(progressData)
    },
    fail: function (errData, errCode) {
      isTransferring = false
      onFailure()
      onSendResult({ data: errData || 'ERROR_CODE_COMM_FAIL', code: errCode || 207 })
    }
  })
}

P2pClient.prototype.unregisterReceiver = function (receiver) {
  var cb = receiver || {}
  var onSuccess = typeof cb.onSuccess === 'function' ? cb.onSuccess : noop
  if (wearengine && typeof wearengine.unsubscribeMsg === 'function') {
    try {
      wearengine.unsubscribeMsg({
        peerPkgName: this.peerPkgName,
        success: function () {
          onSuccess()
        },
        fail: function () {
          onSuccess()
        }
      })
      return
    } catch (_e) {}
  }
  onSuccess()
}
