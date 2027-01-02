import assert from 'node:assert/strict'
import test from 'node:test'

import { decodeUtf8Bytes, encodeUtf8Bytes } from '../entry/src/main/ets/lib/frames.js'
import {
  DEFAULT_HARMONY_PHONE_APP_ID,
  P2P_RESULT_COMM_FAIL,
  P2P_RESULT_COMM_SUCCESS,
  PEER_PHONE_PACKAGE,
  PHONE_CERT_SHA256_LEGACY,
  PHONE_CERT_SHA256_V3,
  createHuaweiStageP2pTransport,
  normalizeAgcAppId,
  normalizeStagePeerCredential
} from '../entry/src/main/ets/lib/stage-p2p-transport.js'

const flushMicrotasks = () => new Promise((resolve) => setTimeout(resolve, 15))

test('normalizes both 64-hex Android SHA-256 and numeric HarmonyOS NEXT AGC App ID credentials', () => {
  assert.equal(normalizeAgcAppId('120082997'), '120082997')
  assert.equal(normalizeAgcAppId('6918705744784779150'), '6918705744784779150')
  assert.equal(normalizeAgcAppId('0123456'), '')
  assert.equal(normalizeAgcAppId('not_numeric'), '')
  assert.equal(normalizeStagePeerCredential('cc:0c:' + '00'.repeat(30)), 'CC0C' + '00'.repeat(30))
  assert.equal(normalizeStagePeerCredential('6918705744784779150'), '6918705744784779150')
})

test('uses watch-local randomId, strictly requires 207 COMMUNICATION_SUCCESS, and fails over v3 -> legacy -> Harmony AGC on 206', async () => {
  const calls = []
  let activeInboundCb = null
  const acceptedFingerprint = DEFAULT_HARMONY_PHONE_APP_ID

  const mockBridge = {
    async getConnectedDevices() {
      return [{ randomId: 'watch_local_rand_01', name: 'HUAWEI Pura 80 Pro' }]
    },
    async isRemoteAppInstalled(randomId, bundleName) {
      calls.push({ op: 'checkInstall', randomId, bundleName })
      return true
    },
    async registerMessageReceiver(randomId, bundleName, fingerprint, cb) {
      calls.push({ op: 'regMsg', randomId, bundleName, fingerprint, cb })
      activeInboundCb = cb
    },
    async unregisterMessageReceiver(randomId, bundleName, fingerprint, cb) {
      calls.push({ op: 'unregMsg', randomId, bundleName, fingerprint, cb })
    },
    async registerFileReceiver(randomId, bundleName, fingerprint, cb) {
      calls.push({ op: 'regFile', randomId, bundleName, fingerprint, cb })
    },
    async unregisterFileReceiver(randomId, bundleName, fingerprint, cb) {
      calls.push({ op: 'unregFile', randomId, bundleName, fingerprint, cb })
    },
    async sendMessage(randomId, bundleName, fingerprint, content) {
      calls.push({ op: 'send', randomId, bundleName, fingerprint, text: decodeUtf8Bytes(content) })
      // Reject v3 & legacy with resolved 206 (silent non-throwing failure), accept Harmony AGC with 207
      return fingerprint === acceptedFingerprint ? P2P_RESULT_COMM_SUCCESS : P2P_RESULT_COMM_FAIL
    }
  }

  const receivedMessages = []
  const fpTransitions = []
  const transport = createHuaweiStageP2pTransport({
    bridge: mockBridge,
    hooks: {
      onMessage: (txt) => receivedMessages.push(txt),
      onFingerprintChanged: (mode, label) => fpTransitions.push({ mode, label })
    }
  })

  await transport.start()
  assert.equal(transport.isOnline(), true)
  assert.equal(transport.connectedPeerRandomId(), 'watch_local_rand_01')
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_V3)

  // First send resolves with 206 (NOT throwing!) -> must NOT treat as delivered; must rotate to legacy
  transport.sendJson({ v: 1, type: 'hello', id: 'h1' })
  await flushMicrotasks()
  assert.equal(transport.activeFingerprint(), PHONE_CERT_SHA256_LEGACY)

  // Confirm unregister used the PREVIOUS v3 fingerprint & exact same callback reference before registering legacy
  const firstReg = calls.find((c) => c.op === 'regMsg' && c.fingerprint === PHONE_CERT_SHA256_V3)
  const firstUnreg = calls.find((c) => c.op === 'unregMsg' && c.fingerprint === PHONE_CERT_SHA256_V3)
  assert.ok(firstReg && firstUnreg)
  assert.equal(firstReg.cb, firstUnreg.cb)

  // Second send on legacy also gets 206 -> rotates to 3rd slot (HarmonyOS NEXT AGC App ID)
  transport.sendJson({ v: 1, type: 'hello', id: 'h2' })
  await flushMicrotasks()
  assert.equal(transport.activeFingerprint(), DEFAULT_HARMONY_PHONE_APP_ID)
  assert.equal(fpTransitions.length, 2)

  // Third send on Harmony AGC returns 207 -> succeeds without rotating!
  transport.sendJson({ v: 1, type: 'hello', id: 'h3' })
  await flushMicrotasks()
  assert.equal(transport.activeFingerprint(), DEFAULT_HARMONY_PHONE_APP_ID)
  assert.equal(transport.lastError(), '')

  // Inbound Uint8Array packet decodes cleanly
  activeInboundCb(encodeUtf8Bytes('{"v":1,"id":"h3","type":"reply"}'))
  assert.deepEqual(receivedMessages, ['{"v":1,"id":"h3","type":"reply"}'])

  await transport.close()
  assert.equal(transport.isOnline(), false)
  assert.equal(transport.isServiceReady(), false)
  assert.equal(calls.filter((c) => c.op === 'regMsg').length, calls.filter((c) => c.op === 'unregMsg').length)
  assert.ok(calls.every((c) => !c.bundleName || c.bundleName === PEER_PHONE_PACKAGE))
})

test('routes received P2pFile through persistReceivedFile and recovers cleanly after serviceDie', async () => {
  let registeredFileCb = null
  let serviceDieCb = null
  const closedRaw = []
  const persisted = []

  const mockBridge = {
    async getConnectedDevices() {
      return [{ randomId: 'rand_watch_5', name: 'Xiaomi 15 Pro' }]
    },
    async isRemoteAppInstalled() {
      return true
    },
    async registerMessageReceiver() {},
    async unregisterMessageReceiver() {},
    async registerFileReceiver(_id, _pkg, _fp, cb) {
      registeredFileCb = cb
    },
    async unregisterFileReceiver() {},
    async sendMessage() {
      return P2P_RESULT_COMM_SUCCESS
    },
    persistReceivedFile(received, safeName) {
      persisted.push(safeName)
      return `file:///data/storage/el2/base/haps/entry/files/pcc_assets/${safeName}`
    },
    closeRawReceivedFile(received) {
      closedRaw.push(received)
    },
    onServiceDie(cb) {
      serviceDieCb = cb
    }
  }

  const files = []
  const transport = createHuaweiStageP2pTransport({
    bridge: mockBridge,
    hooks: {
      onFileReceived: (name, uri) => files.push({ name, uri })
    }
  })

  await transport.start()
  assert.equal(transport.isOnline(), true)

  // Valid car image file
  registeredFileCb({ file: { path: '/tmp/wearengine/pcc_car_AbCd1234.png', fd: 42 } })
  assert.deepEqual(files, [{
    name: 'pcc_car_AbCd1234.png',
    uri: 'file:///data/storage/el2/base/haps/entry/files/pcc_assets/pcc_car_AbCd1234.png'
  }])

  // Unsafe filename is rejected and closed immediately without leaking fd
  const badObj = { file: { name: '../bad$name', fd: 99 } }
  registeredFileCb(badObj)
  assert.equal(closedRaw.length, 1)

  // serviceDie resets online & session state cleanly
  serviceDieCb()
  assert.equal(transport.isOnline(), false)
  assert.equal(transport.connectedPeerRandomId(), '')
})
