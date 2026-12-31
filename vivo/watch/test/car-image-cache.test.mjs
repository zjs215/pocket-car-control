import test from 'node:test'
import assert from 'node:assert/strict'

import {
  CAR_CACHE_STORAGE_KEY,
  IDLE_FETCH_DEBOUNCE_MS,
  LAN_HARD_TIMEOUT_MS,
  MAX_CACHED_CAR_IMAGES,
  POST_CONTROL_COOLDOWN_MS,
  base64UrlToBytes,
  bytesToBase64Url,
  computeCarImageHash,
  createCarImageCache,
  decryptCarImageEnvelope,
  sha256Bytes
} from '../src/lib/car-image-cache.mjs'
import {
  SNAPSHOT_STORAGE_KEY,
  createGarageController
} from '../src/lib/garage-controller.mjs'

const VECTOR_HASH = '6_T2NaF9ENbr'
const VECTOR_KEY_B64U = 'AQIDBAUGBwgJCgsMDQ4PEA'
const VECTOR_PAYLOAD_B64U =
  'UENDMaGio6SlpqeoqaqrrJzMIAfVH61amjyN4An-AXao8QETTVvWMmF0NH_leAb6ejRLI-U8BRiV_Oug4_RYNvqSF6VAvmFxoTMN9qWR-Nt00ZSMCfUHviVFkHG19YuE-JRu'
const VECTOR_PNG_BYTES = new Uint8Array([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
  0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
  0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
  0x08, 0x06, 0x00, 0x00, 0x00, 0x1f, 0x15, 0xc4, 0x89,
  0x00, 0x00, 0x00, 0x0a, 0x49, 0x44, 0x41, 0x54,
  0x78, 0x9c, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
  0x0d, 0x0a, 0x2d, 0xb4,
  0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44,
  0xae, 0x42, 0x60, 0x82
])

function toHex(bytes) {
  let out = ''
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, '0')
  }
  return out
}

function makeEnvelopeForPng(pngBytes, keyBytes, nonceBytes) {
  const cipher = new Uint8Array(pngBytes.length)
  const blockIn = new Uint8Array(32)
  blockIn.set(keyBytes, 0)
  blockIn.set(nonceBytes, 16)
  let offset = 0
  let counter = 0
  while (offset < pngBytes.length) {
    blockIn[28] = (counter >>> 24) & 0xff
    blockIn[29] = (counter >>> 16) & 0xff
    blockIn[30] = (counter >>> 8) & 0xff
    blockIn[31] = counter & 0xff
    const stream = sha256Bytes(blockIn)
    const take = Math.min(32, pngBytes.length - offset)
    for (let i = 0; i < take; i++) {
      cipher[offset + i] = pngBytes[offset + i] ^ stream[i]
    }
    offset += take
    counter += 1
  }
  const macDomain = [0x50, 0x43, 0x43, 0x31, 0x2d, 0x4d, 0x41, 0x43]
  const macIn = new Uint8Array(8 + 16 + 12 + cipher.length)
  for (let i = 0; i < 8; i++) macIn[i] = macDomain[i]
  macIn.set(keyBytes, 8)
  macIn.set(nonceBytes, 24)
  macIn.set(cipher, 36)
  const mac = sha256Bytes(macIn).subarray(0, 16)
  const env = new Uint8Array(4 + 12 + cipher.length + 16)
  env.set([0x50, 0x43, 0x43, 0x31], 0)
  env.set(nonceBytes, 4)
  env.set(cipher, 16)
  env.set(mac, 16 + cipher.length)
  return {
    hash: computeCarImageHash(pngBytes),
    keyB64Url: bytesToBase64Url(keyBytes),
    payloadB64Url: bytesToBase64Url(env)
  }
}

test('pure ES2015 SHA-256, Base64url, and PCC1 E2EE envelope match cross-platform Java 8 test vector', () => {
  assert.equal(
    toHex(sha256Bytes(new Uint8Array(0))),
    'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
  )
  assert.equal(
    toHex(sha256Bytes(new Uint8Array([0x61, 0x62, 0x63]))),
    'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
  )

  assert.equal(computeCarImageHash(VECTOR_PNG_BYTES), VECTOR_HASH)

  const res = decryptCarImageEnvelope(VECTOR_PAYLOAD_B64U, VECTOR_KEY_B64U, VECTOR_HASH)
  assert.equal(res.ok, true)
  assert.equal(res.hash, VECTOR_HASH)
  assert.deepEqual(Array.from(res.pngBytes), Array.from(VECTOR_PNG_BYTES))

  // Tamper 1 bit of ciphertext -> Encrypt-then-MAC must reject before decryption
  const rawEnv = base64UrlToBytes(VECTOR_PAYLOAD_B64U)
  rawEnv[20] ^= 0x01
  const tampered = decryptCarImageEnvelope(bytesToBase64Url(rawEnv), VECTOR_KEY_B64U, VECTOR_HASH)
  assert.equal(tampered.ok, false)
  assert.equal(tampered.error, 'mac_mismatch')

  // Valid MAC & PNG but wrong expected hash -> hash_mismatch
  const wrongHash = decryptCarImageEnvelope(VECTOR_PAYLOAD_B64U, VECTOR_KEY_B64U, 'WrongHash123')
  assert.equal(wrongHash.ok, false)
  assert.equal(wrongHash.error, 'hash_mismatch')
})

test('BlueOS Standard controller pulls E2EE car image once (3.2s LAN stall -> HTTPS relay fallback), persists offline, and yields immediately to car control', () => {
  let nowMs = 50000
  let timerSeq = 1
  const timers = new Map()
  const outbound = []
  const renders = []
  const store = new Map()
  const diskFiles = new Map()
  const fetchCalls = []

  function makeHarness() {
    const controller = createGarageController({
      lite: false,
      appVersion: '1.1.5',
      appVersionCode: 27,
      deviceType: 'watch-round',
      transport: {
        sendJson(obj) { outbound.push(JSON.parse(JSON.stringify(obj))) },
        resumeForeground() { return true },
        prepareExit() {},
        close() {},
        isServiceReady() { return true },
        lastError() { return '' }
      },
      storage: {
        get(key, cb) { cb(store.get(key) || '') },
        set(key, val) { store.set(key, String(val)) }
      },
      fileStore: {
        exists(uri, cb) { cb(diskFiles.has(uri)) },
        writeBytes(uri, bytes, cb) {
          assert.equal(bytes instanceof Uint8Array, true)
          diskFiles.set(uri, new Uint8Array(bytes))
          cb(true)
        },
        remove(uri, cb) {
          diskFiles.delete(uri)
          if (cb) cb(true)
        },
        list(_dir, cb) { cb(Array.from(diskFiles.keys())) }
      },
      httpFetch: {
        getText(url, timeoutMs, cb) {
          fetchCalls.push({ url, timeoutMs, at: nowMs })
          if (url.indexOf('http://192.168.') === 0) {
            // Simulate BlueOS firmware 40s stall on unreachable LAN IP (never invokes cb)
            return
          }
          if (url.indexOf('https://feedback.otrong.com/v1/ephemeral-car/') === 0) {
            cb(true, 200, VECTOR_PAYLOAD_B64U)
            return
          }
          cb(false, 404, '')
        }
      },
      onRender(state) { renders.push(state) },
      schedule(fn, ms) {
        const id = timerSeq++
        timers.set(id, { due: nowMs + ms, fn })
        return id
      },
      cancelSchedule(id) { timers.delete(id) },
      now: () => nowMs
    })
    return controller
  }

  function advance(ms) {
    const end = nowMs + ms
    while (true) {
      let pick = null
      let best = Infinity
      for (const [id, item] of timers.entries()) {
        if (item.due <= end && item.due < best) {
          best = item.due
          pick = id
        }
      }
      if (pick === null) break
      const task = timers.get(pick)
      timers.delete(pick)
      nowMs = task.due
      task.fn()
    }
    nowMs = end
  }

  const controller = makeHarness()
  controller.onShow()
  controller.onConnectionChange(true)

  assert.equal(outbound.length, 1)
  assert.equal(outbound[0].type, 'hello')
  assert.equal(outbound[0].carFetch, true, 'Standard watch must advertise carFetch=true')

  controller.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    phoneApp: '1.1.5',
    protocol: 1,
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_01',
    features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'car_fetch', 'band_display', 'compact_execute_ack']
  })

  assert.equal(outbound.length, 2)
  assert.equal(outbound[1].type, 'status')

  controller.onPhoneMessage({
    v: 1,
    id: outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_01',
    vehicleName: '领克08',
    carImageHash: VECTOR_HASH,
    mapped: ['lock', 'climate'],
    available: ['lock', 'climate'],
    lockState: 'locked',
    vehicle: { totalKm: 520, electricPercent: 86, motion: '已驻车', updatedLabel: '14:00', updatedAt: 1700000000000 }
  })

  // Before 900ms idle debounce expires, user taps 'lock' -> control MUST dispatch immediately without waiting for car_fetch!
  advance(400)
  assert.equal(outbound.filter(m => m.type === 'car_fetch').length, 0)
  controller.tapSlot('lock')
  const prepMsg = outbound[outbound.length - 1]
  assert.equal(prepMsg.type, 'prepare')
  assert.equal(prepMsg.action, 'lock')

  // While confirmation dialog is open, car_fetch MUST stay suppressed (0 BLE contention)
  controller.onPhoneMessage({
    v: 1,
    id: prepMsg.id,
    type: 'reply',
    status: 'confirm',
    action: 'lock',
    token: '12345678-1234-4000-8000-1234567890ab',
    message: '确认解锁？'
  })
  advance(3500)
  assert.equal(outbound.filter(m => m.type === 'car_fetch').length, 0, 'car_fetch must yield while confirm dialog is visible')

  // User dismisses confirm -> after post-control idle cooldown (2500ms), car_fetch fires once
  controller.dismissConfirm()
  advance(POST_CONTROL_COOLDOWN_MS + 50)
  const carFetchReqs = outbound.filter(m => m.type === 'car_fetch')
  assert.equal(carFetchReqs.length, 1)
  assert.equal(carFetchReqs[0].hash, VECTOR_HASH)

  // Phone replies with dual endpoints: stalled LAN HTTP first + HTTPS E2EE relay second
  controller.onPhoneMessage({
    v: 1,
    id: carFetchReqs[0].id,
    type: 'car_fetch_reply',
    hash: VECTOR_HASH,
    urls: [
      'http://192.168.1.88:43120/c/0123456789abcdef0123456789abcdef',
      'https://feedback.otrong.com/v1/ephemeral-car/fedcba9876543210fedcba9876543210?t=0123456789abcdef0123456789abcdef'
    ],
    key: VECTOR_KEY_B64U
  })

  // Immediately tries LAN URL first
  assert.equal(fetchCalls.length, 1)
  assert.equal(fetchCalls[0].url.startsWith('http://192.168.1.88'), true)

  // After 3.2s app-level timer guard, LAN stall is aborted and HTTPS relay succeeds & persists to internal://files/
  advance(LAN_HARD_TIMEOUT_MS + 20)
  assert.equal(fetchCalls.length, 2)
  assert.equal(fetchCalls[1].url.startsWith('https://feedback.otrong.com/v1/ephemeral-car/'), true)

  const expectedUri = 'internal://files/car_' + VECTOR_HASH + '.png'
  assert.equal(diskFiles.has(expectedUri), true)
  const latest = renders[renders.length - 1]
  assert.equal(latest.showCarImage, true)
  assert.equal(latest.carImage, expectedUri)
  assert.equal(latest.roundCarImage, expectedUri)
  assert.equal(store.has(CAR_CACHE_STORAGE_KEY), true)
  assert.equal(store.has(SNAPSHOT_STORAGE_KEY), true)

  // Cold-boot a second controller completely OFFLINE (underground garage, bleConnected=false, zero network)
  outbound.length = 0
  fetchCalls.length = 0
  const offlineController = makeHarness()
  offlineController.onShow()
  const offlineState = renders[renders.length - 1]
  assert.equal(offlineState.connectionOnline, false)
  assert.equal(offlineState.showCarImage, true, 'underground garage offline cold-boot must render persisted car image')
  assert.equal(offlineState.carImage, expectedUri)
  assert.equal(outbound.length, 0)
  assert.equal(fetchCalls.length, 0)

  // Reconnect online with same carImageHash -> 100% cache hit, ZERO car_fetch BLE messages & ZERO HTTP requests!
  offlineController.onConnectionChange(true)
  offlineController.onPhoneMessage({
    v: 1,
    id: outbound[0].id,
    type: 'hello-reply',
    phoneApp: '1.1.5',
    protocol: 1,
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_01',
    features: ['confirm', 'cancel', 'refresh', 'car_fetch']
  })
  offlineController.onPhoneMessage({
    v: 1,
    id: outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'LYNKCO',
    brandName: '领克',
    vehicleId: 'veh_lynk_01',
    carImageHash: VECTOR_HASH,
    mapped: ['lock'],
    available: ['lock'],
    vehicle: { totalKm: 518, updatedLabel: '14:05', updatedAt: 1700000300000 }
  })
  advance(IDLE_FETCH_DEBOUNCE_MS + 5000)
  assert.equal(outbound.filter(m => m.type === 'car_fetch').length, 0, 'cached hash must produce 0 BLE car_fetch traffic')
  assert.equal(fetchCalls.length, 0, 'cached hash must produce 0 HTTP fetches')

  // Phone toggles dial car image OFF (`noCarImage: true`) -> watch hides car image immediately
  offlineController.onPhoneMessage({
    v: 1,
    id: 'push_off',
    type: 'config',
    brand: 'LYNKCO',
    vehicleId: 'veh_lynk_01',
    dial: { rev: 9, car: 'off' }
  })
  assert.equal(renders[renders.length - 1].showCarImage, false)
  assert.equal(renders[renders.length - 1].carImage, '')
})

test('4-vehicle LRU cache evicts and deletes oldest internal://files/car_*.png when 5th distinct car image arrives', () => {
  let nowMs = 1000
  const timers = new Map()
  let seq = 1
  const store = new Map()
  const disk = new Map()
  const deleted = []
  const envelopes = new Map()

  for (let i = 0; i < MAX_CACHED_CAR_IMAGES + 1; i++) {
    const mutatedPng = new Uint8Array(VECTOR_PNG_BYTES.length + 1)
    mutatedPng.set(VECTOR_PNG_BYTES, 0)
    mutatedPng[VECTOR_PNG_BYTES.length] = i + 1
    const key = new Uint8Array(16)
    const nonce = new Uint8Array(12)
    for (let k = 0; k < 16; k++) key[k] = (i + 1) * 7 + k
    for (let n = 0; n < 12; n++) nonce[n] = (i + 1) * 3 + n
    const env = makeEnvelopeForPng(mutatedPng, key, nonce)
    envelopes.set(i, env)
  }

  let lastBleReq = null
  const cache = createCarImageCache({
    lite: false,
    storage: {
      get(k, cb) { cb(store.get(k) || '') },
      set(k, v) { store.set(k, v) }
    },
    fileStore: {
      exists(u, cb) { cb(disk.has(u)) },
      writeBytes(u, b, cb) { disk.set(u, b); cb(true) },
      remove(u, cb) { disk.delete(u); deleted.push(u); if (cb) cb(true) },
      list(_d, cb) { cb(Array.from(disk.keys())) }
    },
    httpFetch: {
      getText(url, _t, cb) {
        const idx = Number(url.split('/').pop())
        cb(true, 200, envelopes.get(idx).payloadB64Url)
      }
    },
    sendBleJson(obj) { lastBleReq = obj },
    isReadyToFetch: () => true,
    schedule(fn, ms) { const id = seq++; timers.set(id, { due: nowMs + ms, fn }); return id },
    cancelSchedule(id) { timers.delete(id) },
    now: () => nowMs
  })

  function flush(ms) {
    const end = nowMs + ms
    for (const [id, t] of Array.from(timers.entries())) {
      if (t.due <= end) {
        timers.delete(id)
        nowMs = t.due
        t.fn()
      }
    }
    nowMs = end
  }

  cache.onShow()
  for (let i = 0; i < MAX_CACHED_CAR_IMAGES + 1; i++) {
    const env = envelopes.get(i)
    lastBleReq = null
    cache.onStateHint({
      vehicleId: 'veh_' + i,
      brand: 'BYD',
      carImageHash: env.hash,
      noCarImage: false,
      hasCarFetchFeature: true
    })
    flush(IDLE_FETCH_DEBOUNCE_MS + 10)
    assert.ok(lastBleReq)
    cache.handleCarFetchReply({
      v: 1,
      id: lastBleReq.id,
      type: 'car_fetch_reply',
      hash: env.hash,
      urls: ['https://feedback.otrong.com/car/' + i],
      key: env.keyB64Url
    })
    nowMs += 100
  }

  const firstUri = 'internal://files/car_' + envelopes.get(0).hash + '.png'
  assert.equal(disk.size, MAX_CACHED_CAR_IMAGES)
  assert.equal(disk.has(firstUri), false, 'oldest 1st vehicle PNG must be evicted on 5th insert')
  assert.equal(deleted.includes(firstUri), true)
})
