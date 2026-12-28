import test from 'node:test'
import assert from 'node:assert/strict'

import {
  FINGERPRINT_MODE_AUTO,
  FINGERPRINT_MODE_LEGACY,
  FINGERPRINT_MODE_V3,
  PEER_PHONE_PACKAGE,
  PHONE_CERT_SHA256_LEGACY,
  PHONE_CERT_SHA256_V3,
  PING_CODE_APP_NOT_INSTALLED,
  PING_CODE_APP_RUNNING,
  SEND_CODE_FAIL,
  SEND_CODE_SUCCESS,
  createHuaweiP2pTransport
} from '../entry/src/main/js/MainAbility/lib/p2p-transport.mjs'
import { createFrameAssembler, encodeOutboundFrames } from '../entry/src/main/js/MainAbility/lib/frames.mjs'

test('watch addresses the Android phone package independently of its own bundle', () => {
  assert.equal(PEER_PHONE_PACKAGE, 'com.otrong.carcontrol.phone')
})

function createFakeP2pEnv() {
  const state = {
    peerPkg: '',
    peerFp: '',
    receiver: null,
    pingCode: PING_CODE_APP_RUNNING,
    sendCodeByFp: {},
    sentFrames: []
  }
  const client = {
    setPeerPkgName(pkg) { state.peerPkg = pkg },
    setPeerFingerPrint(fp) { state.peerFp = fp },
    registerReceiver(cb) {
      state.receiver = cb
      if (cb && cb.onSuccess) cb.onSuccess()
    },
    unregisterReceiver(cb) {
      state.receiver = null
      if (cb && cb.onSuccess) cb.onSuccess()
    },
    ping(cb) {
      if (cb && cb.onSuccess) cb.onSuccess()
      if (cb && cb.onPingResult) cb.onPingResult({ code: state.pingCode })
    },
    send(msg, cb) {
      state.sentFrames.push({ fp: state.peerFp, text: msg.text })
      const code = state.sendCodeByFp[state.peerFp] || SEND_CODE_SUCCESS
      if (code === SEND_CODE_SUCCESS) {
        if (cb && cb.onSuccess) cb.onSuccess()
      } else if (cb && cb.onFailure) {
        cb.onFailure()
      }
      if (cb && cb.onSendResult) cb.onSendResult({ code })
    }
  }
  return {
    state,
    createP2pClient: () => client,
    buildTextMessage: text => ({ text })
  }
}

test('defaults to official v3 phone SHA-256 and automatically fails over to legacy phone SHA-256 when v3 send rejects', () => {
  const env = createFakeP2pEnv()
  // Simulate a phone signed with legacy v1/v2/v3 cert (API <= 32 or AGC pre-v3 registration)
  env.state.sendCodeByFp[PHONE_CERT_SHA256_V3] = SEND_CODE_FAIL
  env.state.sendCodeByFp[PHONE_CERT_SHA256_LEGACY] = SEND_CODE_SUCCESS

  const connectionEvents = []
  const fpEvents = []
  const transport = createHuaweiP2pTransport({
    createP2pClient: env.createP2pClient,
    buildTextMessage: env.buildTextMessage,
    hooks: {
      onConnectionChange: online => connectionEvents.push(online),
      onFingerprintChanged: (mode, label) => fpEvents.push({ mode, label })
    }
  })

  transport.start()
  assert.equal(env.state.peerPkg, PEER_PHONE_PACKAGE)
  assert.equal(transport.fingerprintMode(), FINGERPRINT_MODE_AUTO)
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_V3)
  assert.deepEqual(connectionEvents, [true])

  // First send on v3 fails -> auto-failover switches active fingerprint to legacy!
  transport.sendJson({ v: 1, id: 'h1', type: 'hello' })
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_LEGACY)
  assert.equal(fpEvents.length, 1)
  assert.ok(fpEvents[0].label.includes('51219F2D'))

  // Next send succeeds cleanly on legacy cert
  transport.sendJson({ v: 1, id: 'h2', type: 'hello' })
  assert.equal(env.state.sentFrames.at(-1).fp, PHONE_CERT_SHA256_LEGACY)

  // Manual pin to v3 or legacy works deterministically
  transport.setFingerprintConfig(FINGERPRINT_MODE_V3, '')
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_V3)
  transport.setFingerprintConfig(FINGERPRINT_MODE_LEGACY, '')
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_LEGACY)
})

test('reassembles multi-chunk inbound frames, sends multi-chunk outbound frames sequentially, and routes MESSAGE_TYPE_FILE to internal://app/', () => {
  const env = createFakeP2pEnv()
  const receivedTexts = []
  const receivedFiles = []

  const transport = createHuaweiP2pTransport({
    createP2pClient: env.createP2pClient,
    buildTextMessage: env.buildTextMessage,
    hooks: {
      onMessage: text => receivedTexts.push(text),
      onFileReceived: (name, uri) => receivedFiles.push({ name, uri })
    }
  })
  transport.start()

  // Inbound multi-chunk message from phone
  const bigPhoneReply = JSON.stringify({
    v: 1,
    id: 'st_1',
    type: 'reply',
    status: 'ready',
    payload: '极氪001车况数据'.repeat(160)
  })
  const inboundFrames = encodeOutboundFrames(bigPhoneReply, 'ph_9')
  assert.ok(inboundFrames.length >= 2)
  for (const frame of inboundFrames) {
    env.state.receiver.onReceiveMessage({ data: frame })
  }
  assert.deepEqual(receivedTexts, [bigPhoneReply])

  // Inbound MESSAGE_TYPE_FILE from phone
  env.state.receiver.onReceiveMessage({
    isFileType: true,
    name: '/data/app/pcc_car_AbCd123456.png'
  })
  assert.deepEqual(receivedFiles, [
    { name: 'pcc_car_AbCd123456.png', uri: 'internal://app/pcc_car_AbCd123456.png' }
  ])

  // Outbound multi-chunk message from watch
  env.state.sentFrames.length = 0
  const bigOutbound = JSON.stringify({ v: 1, id: 'st_out', type: 'status', pad: 'A'.repeat(1800) })
  transport.sendJson(bigOutbound)
  assert.ok(env.state.sentFrames.length >= 2)
  const verify = createFrameAssembler()
  let reassembled = null
  for (const sent of env.state.sentFrames) {
    reassembled = verify.accept(sent.text, 5000)
  }
  assert.equal(reassembled, bigOutbound)

  // Ping code 200 marks offline with actionable error
  env.state.pingCode = PING_CODE_APP_NOT_INSTALLED
  transport.resumeForeground()
  assert.equal(transport.isOnline(), false)
  assert.ok(transport.lastError().includes('口袋车控'))
})
