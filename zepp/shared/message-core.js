import { Deferred } from './defer.js'
import { json2buf, buf2json, bin2hex, str2buf, buf2str } from './data.js'

const DEBUG = false

export const MESSAGE_SIZE = 3600
export const MESSAGE_HEADER = 16
export const MESSAGE_PAYLOAD = MESSAGE_SIZE - MESSAGE_HEADER
export const HM_MESSAGE_PROTO_HEADER = 66
export const HM_MESSAGE_PROTO_PAYLOAD = MESSAGE_PAYLOAD - HM_MESSAGE_PROTO_HEADER
export const SESSION_TTL_MS = 60000

export const MessageFlag = {
  Runtime: 0x0,
  App: 0x1
}

export const MessageType = {
  Shake: 0x1,
  Close: 0x2,
  Heart: 0x3,
  Data: 0x4,
  DataWithSystemTool: 0x5,
  Log: 0x6
}

export const MessageRuntimeType = {
  Invoke: 0x1
}

export const MessageVersion = {
  Version1: 0x1
}

export const MessagePayloadType = {
  Request: 0x1,
  Response: 0x2,
  Notify: 0x3
}

export const DataType = {
  empty: 'empty',
  json: 'json',
  text: 'text',
  bin: 'bin'
}

export const MessagePayloadDataTypeOp = {
  EMPTY: 0x0,
  TEXT: 0x1,
  JSON: 0x2,
  BIN: 0x3
}

export function getDataType(type) {
  switch (String(type || '').toLowerCase()) {
    case DataType.json:
      return MessagePayloadDataTypeOp.JSON
    case DataType.text:
      return MessagePayloadDataTypeOp.TEXT
    case DataType.bin:
      return MessagePayloadDataTypeOp.BIN
    case DataType.empty:
      return MessagePayloadDataTypeOp.EMPTY
    default:
      return MessagePayloadDataTypeOp.TEXT
  }
}

export const MessagePayloadOpCode = {
  Continued: 0x0,
  Finished: 0x1
}

let traceId = 10000
export function genTraceId() {
  return traceId++
}

let spanId = 1000
export function genSpanId() {
  return spanId++
}

export function getTimestamp(t = Date.now()) {
  return t % 10000000
}

const NOOP_LOGGER = {
  debug() {},
  info() {},
  warn() {},
  error() {},
  log() {}
}

function bytesEqual(a, b) {
  if (!a || !b || a.byteLength !== b.byteLength) return false
  for (let i = 0; i < a.byteLength; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

export function createMessageBuilderClass({ EventBus, resolveLogger, sendBySide }) {
  let logger = NOOP_LOGGER

  function initLogger() {
    const resolved = resolveLogger ? resolveLogger() : null
    logger = resolved || NOOP_LOGGER
  }

  class Session extends EventBus {
    constructor(id, type, ctx, nowMs = Date.now()) {
      super()
      this.id = id
      this.type = type
      this.ctx = ctx
      this.tempBuf = null
      this.chunksBySeq = new Map()
      this.receivedBytes = 0
      this.expectedTotalLength = null
      this.count = 0
      this.finishChunk = null
      this.updatedAt = nowMs
    }

    fail(message) {
      logger.error(message)
      this.releaseBuf()
      this.emit('error', Error(message))
    }

    addChunk(payload, nowMs = Date.now()) {
      this.updatedAt = nowMs
      if (!payload || !payload.payload || payload.payloadLength !== payload.payload.byteLength) {
        const expected = payload ? payload.payloadLength : -1
        const actual = payload && payload.payload ? payload.payload.byteLength : -1
        this.fail(`receive chunk data length error, expect ${expected} but ${actual}`)
        return
      }

      const seqId = payload.seqId
      if (!Number.isInteger(seqId) || seqId < 1) {
        this.fail(`receive invalid chunk seqId ${seqId}`)
        return
      }

      if (this.expectedTotalLength === null) {
        this.expectedTotalLength = payload.totalLength
      } else if (this.expectedTotalLength !== payload.totalLength) {
        this.fail(`receive mismatched totalLength, expect ${this.expectedTotalLength} but ${payload.totalLength}`)
        return
      }

      if (this.count > 0 && seqId > this.count) {
        this.fail(`receive out-of-range chunk seqId ${seqId} > ${this.count}`)
        return
      }

      if (payload.opCode === MessagePayloadOpCode.Finished) {
        if (this.count > 0 && this.count !== seqId) {
          this.fail(`receive conflicting finish seqId, expect ${this.count} but ${seqId}`)
          return
        }
        for (const existingSeq of this.chunksBySeq.keys()) {
          if (existingSeq > seqId) {
            this.fail(`receive finish seqId ${seqId} smaller than existing chunk ${existingSeq}`)
            return
          }
        }
        this.count = seqId
        this.finishChunk = payload
      }

      if (this.chunksBySeq.has(seqId)) {
        const previous = this.chunksBySeq.get(seqId)
        if (!bytesEqual(previous, payload.payload)) {
          this.fail(`receive conflicting duplicate chunk at seqId ${seqId}`)
          return
        }
        this.checkIfReceiveAllChunks()
        return
      }

      if (this.receivedBytes + payload.payload.byteLength > this.expectedTotalLength) {
        this.fail(`receive chunks exceeding declared totalLength ${this.expectedTotalLength}`)
        return
      }

      this.chunksBySeq.set(seqId, payload.payload)
      this.receivedBytes += payload.payload.byteLength
      this.checkIfReceiveAllChunks()
    }

    checkIfReceiveAllChunks() {
      if (this.count <= 0 || !this.finishChunk || this.chunksBySeq.size !== this.count) return

      let assembled
      if (this.count === 1) {
        assembled = this.chunksBySeq.get(1)
        if (!assembled) {
          this.fail('receive data error')
          return
        }
      } else {
        const ordered = new Array(this.count)
        for (let i = 1; i <= this.count; i++) {
          const part = this.chunksBySeq.get(i)
          if (!part) {
            this.fail('receive data error')
            return
          }
          ordered[i - 1] = part
        }
        assembled = Buffer.concat(ordered, this.receivedBytes)
      }

      if (this.finishChunk.totalLength !== assembled.byteLength) {
        this.fail(`receive full data length error, expect ${this.finishChunk.totalLength} but ${assembled.byteLength}`)
        return
      }

      this.tempBuf = assembled
      this.finishChunk.payload = assembled
      this.finishChunk.payloadLength = assembled.byteLength
      this.emit('data', this.finishChunk)
    }

    getLength() {
      return this.receivedBytes
    }

    releaseBuf() {
      this.tempBuf = null
      this.chunksBySeq.clear()
      this.receivedBytes = 0
      this.expectedTotalLength = null
      this.finishChunk = null
      this.count = 0
    }
  }

  class SessionMgr {
    constructor(ttlMs = SESSION_TTL_MS) {
      this.sessions = new Map()
      this.completed = new Map()
      this.ttlMs = ttlMs
    }

    key(session) {
      return `${session.id}:${session.type}`
    }

    completedKey(id, type, spanId) {
      return `${id}:${type}:${spanId}`
    }

    pruneExpired(nowMs = Date.now()) {
      if (this.ttlMs > 0) {
        for (const [key, session] of this.sessions.entries()) {
          if (nowMs - session.updatedAt > this.ttlMs) {
            session.releaseBuf()
            this.sessions.delete(key)
          }
        }
        for (const [ckey, atMs] of this.completed.entries()) {
          if (nowMs - atMs > this.ttlMs) {
            this.completed.delete(ckey)
          }
        }
      }
    }

    markCompleted(id, type, spanId, nowMs = Date.now()) {
      const ckey = this.completedKey(id, type, spanId)
      this.completed.delete(ckey)
      this.completed.set(ckey, nowMs)
      while (this.completed.size > 64) {
        const oldest = this.completed.keys().next().value
        this.completed.delete(oldest)
      }
    }

    isCompleted(id, type, spanId, nowMs = Date.now()) {
      const ckey = this.completedKey(id, type, spanId)
      const atMs = this.completed.get(ckey)
      if (atMs === undefined) return false
      if (this.ttlMs > 0 && nowMs - atMs > this.ttlMs) {
        this.completed.delete(ckey)
        return false
      }
      return true
    }

    newSession(id, type, ctx, nowMs = Date.now()) {
      this.pruneExpired(nowMs)
      const newSession = new Session(id, type, ctx, nowMs)
      this.sessions.set(this.key(newSession), newSession)
      return newSession
    }

    destroy(session) {
      session.releaseBuf()
      this.sessions.delete(this.key(session))
    }

    has(id, type) {
      return this.sessions.has(this.key({ id, type }))
    }

    getById(id, type) {
      return this.sessions.get(this.key({ id, type }))
    }

    size() {
      return this.sessions.size
    }

    clear() {
      for (const session of this.sessions.values()) {
        session.releaseBuf()
      }
      this.sessions.clear()
      this.completed.clear()
    }
  }

  return class MessageBuilder extends EventBus {
    constructor(
      { appId = 0, appDevicePort = 20, appSidePort = 0, ble = undefined, sessionTtlMs = SESSION_TTL_MS, clock = Date.now } = {
        appId: 0,
        appDevicePort: 20,
        appSidePort: 0,
        ble: undefined
      }
    ) {
      super()
      initLogger()
      this.isDevice = typeof __ZEPPOS__ !== 'undefined'
      this.isSide = !this.isDevice

      this.appId = appId
      this.appDevicePort = appDevicePort
      this.appSidePort = appSidePort
      this.ble = ble
      this.clock = typeof clock === 'function' ? clock : Date.now
      this.sendMsg = this.getSafeSend()
      this.chunkSize = MESSAGE_PAYLOAD
      this.tempBuf = null
      this.shakeTask = Deferred()
      this.waitingShakePromise = this.shakeTask.promise
      this.sessionMgr = new SessionMgr(sessionTtlMs)
    }

    getMessageSize() {
      return MESSAGE_SIZE
    }

    getMessagePayloadSize() {
      return MESSAGE_PAYLOAD
    }

    getMessageHeaderSize() {
      return MESSAGE_HEADER
    }

    buf2Json(buf) {
      return buf2json(buf)
    }

    json2Buf(json) {
      return json2buf(json)
    }

    now(t = this.clock()) {
      return getTimestamp(t)
    }

    connect(cb) {
      this.on('message', (message) => {
        this.onMessage(message)
      })

      this.ble &&
        this.ble.createConnect((index, data, size) => {
          DEBUG && logger.warn('[RAW] [R] receive index=>%d size=>%d bin=>%s', index, size, bin2hex(data))
          this.onFragmentData(data)
        })

      this.sendShake()
      cb && cb(this)
    }

    disConnect(cb) {
      logger.debug('app ble disconnect')
      this.sendClose()
      this.off('message')
      this.sessionMgr.clear()
      this.ble && this.ble.disConnect()

      cb && cb(this)
    }

    listen(cb) {
      if (typeof messaging === 'undefined') {
        return
      }

      messaging &&
        messaging.peerSocket.addListener('message', (message) => {
          DEBUG && logger.warn('[RAW] [R] receive size=>%d bin=>%s', message.byteLength, bin2hex(message))
          this.onMessage(message)
        })

      this.waitingShakePromise = Promise.resolve()
      cb && cb(this)
    }

    buildBin(data) {
      if (data.payload.byteLength > this.chunkSize) {
        throw new Error(`${data.payload.byteLength} greater than max size of ${this.chunkSize}`)
      }

      const size = this.getMessageHeaderSize() + data.payload.byteLength
      const buf = Buffer.alloc(size)
      let offset = 0

      buf.writeUInt8(data.flag, offset)
      offset += 1

      buf.writeUInt8(data.version, offset)
      offset += 1

      buf.writeUInt16LE(data.type, offset)
      offset += 2

      buf.writeUInt16LE(data.port1, offset)
      offset += 2

      buf.writeUInt16LE(data.port2, offset)
      offset += 2

      buf.writeUInt32LE(data.appId, offset)
      offset += 4

      buf.writeUInt32LE(data.extra, offset)
      offset += 4

      buf.fill(data.payload, offset, data.payload.byteLength + offset)

      return buf
    }

    buildShake() {
      return this.buildBin({
        flag: MessageFlag.App,
        version: MessageVersion.Version1,
        type: MessageType.Shake,
        port1: this.appDevicePort,
        port2: this.appSidePort,
        appId: this.appId,
        extra: 0,
        payload: Buffer.from([this.appId])
      })
    }

    sendShake() {
      if (this.appSidePort === 0) {
        const shake = this.buildShake()
        this.sendMsg(shake)
      }
    }

    buildClose() {
      return this.buildBin({
        flag: MessageFlag.App,
        version: MessageVersion.Version1,
        type: MessageType.Close,
        port1: this.appDevicePort,
        port2: this.appSidePort,
        appId: this.appId,
        extra: 0,
        payload: Buffer.from([this.appId])
      })
    }

    sendClose() {
      if (this.appSidePort !== 0) {
        const close = this.buildClose()
        this.sendMsg(close)
      }
    }

    readBin(arrayBuf) {
      const buf = Buffer.from(arrayBuf)
      let offset = 0

      const flag = buf.readUInt8(offset)
      offset += 1

      const version = buf.readUInt8(offset)
      offset += 1

      const type = buf.readUInt16LE(offset)
      offset += 2

      const port1 = buf.readUInt16LE(offset)
      offset += 2

      const port2 = buf.readUInt16LE(offset)
      offset += 2

      const appId = buf.readUInt32LE(offset)
      offset += 4

      const extra = buf.readUInt32LE(offset)
      offset += 4

      const payload = buf.subarray(offset)

      return {
        flag,
        version,
        type,
        port1,
        port2,
        appId,
        extra,
        payload
      }
    }

    buildData(payload, opts = {}) {
      return this.buildBin({
        flag: MessageFlag.App,
        version: MessageVersion.Version1,
        type: MessageType.Data,
        port1: this.appDevicePort,
        port2: this.appSidePort,
        appId: this.appId,
        extra: 0,
        ...opts,
        payload
      })
    }

    sendBin(buf, debug = DEBUG) {
      debug && logger.warn('[RAW] [S] send size=%d bin=%s', buf.byteLength, bin2hex(buf.buffer))
      const result = this.ble.send(buf.buffer, buf.byteLength)

      if (!result) {
        throw Error('send message error')
      }
    }

    sendBinBySide(buf, debug = DEBUG) {
      debug && logger.warn('[RAW] [S] send size=%d bin=%s', buf.byteLength, bin2hex(buf.buffer))
      sendBySide(buf)
    }

    getSafeSend() {
      if (this.isDevice) {
        return this.sendBin.bind(this)
      } else {
        return this.sendBinBySide.bind(this)
      }
    }

    _logSend(buf) {
      this.sendMsg(buf, false)
    }

    sendHmProtocol({ requestId, dataBin, type, contentType, dataType }, { messageType = MessageType.Data } = {}) {
      const headerSize = 0
      const hmDataSize = HM_MESSAGE_PROTO_PAYLOAD
      const userDataLength = dataBin.byteLength

      let offset = 0
      const _buf = Buffer.alloc(hmDataSize)
      const traceId = requestId ? requestId : genTraceId()
      const spanId = genSpanId()
      let seqId = 1

      const count = Math.ceil(userDataLength / hmDataSize)

      function genSeqId() {
        return seqId++
      }

      for (let i = 1; i <= count; i++) {
        this.errorIfBleDisconnect()
        if (i === count) {
          const tailSize = userDataLength - offset
          const tailBuf = Buffer.alloc(headerSize + tailSize)

          dataBin.copy(tailBuf, headerSize, offset, offset + tailSize)
          offset += tailSize
          this.sendDataWithSession(
            {
              traceId,
              spanId,
              seqId: genSeqId(),
              payload: tailBuf,
              type,
              opCode: MessagePayloadOpCode.Finished,
              totalLength: userDataLength,
              contentType,
              dataType
            },
            {
              messageType
            }
          )

          break
        }

        dataBin.copy(_buf, headerSize, offset, offset + hmDataSize)
        offset += hmDataSize

        this.sendDataWithSession(
          {
            traceId,
            spanId,
            seqId: genSeqId(),
            payload: _buf,
            type,
            opCode: MessagePayloadOpCode.Continued,
            totalLength: userDataLength,
            contentType,
            dataType
          },
          {
            messageType
          }
        )
      }

      if (offset === userDataLength) {
        DEBUG && logger.debug('HmProtocol send ok msgSize=> %d dataSize=> %d', offset, userDataLength)
      } else {
        DEBUG && logger.error('HmProtocol send error msgSize=> %d dataSize=> %d', offset, userDataLength)
      }
    }

    sendSimpleProtocol({ dataBin }, { messageType = MessageType.Data } = {}) {
      const dataSize = this.chunkSize
      const headerSize = 0
      const userDataLength = dataBin.byteLength

      let offset = 0
      const _buf = Buffer.alloc(dataSize)
      const count = Math.ceil(userDataLength / dataSize)

      for (let i = 1; i <= count; i++) {
        if (i === count) {
          const tailSize = userDataLength - offset
          const tailBuf = Buffer.alloc(headerSize + tailSize)

          dataBin.copy(tailBuf, headerSize, offset, offset + tailSize)
          offset += tailSize
          this.sendSimpleData(
            {
              payload: tailBuf
            },
            {
              messageType
            }
          )

          break
        }

        dataBin.copy(_buf, headerSize, offset, offset + dataSize)
        offset += dataSize

        this.sendSimpleData(
          {
            payload: _buf
          },
          {
            messageType
          }
        )
      }
    }

    sendJson({ requestId = 0, json, type = MessagePayloadType.Request, contentType, dataType }) {
      const packageBin = json2buf(json)
      const traceId = requestId ? requestId : genTraceId()

      this.sendHmProtocol({
        requestId: traceId,
        dataBin: packageBin,
        type,
        contentType,
        dataType
      })
    }

    sendBuf({ requestId = 0, buf, type = MessagePayloadType.Request, contentType, dataType }) {
      const traceId = requestId ? requestId : genTraceId()

      return this.sendHmProtocol({
        requestId: traceId,
        dataBin: buf,
        type,
        contentType,
        dataType
      })
    }

    sendLog(str) {
      const packageBuf = str2buf(str)
      this.sendSimpleProtocol(
        {
          dataBin: packageBuf
        },
        {
          messageType: MessageType.Log
        }
      )
    }

    sendDataWithSession({ traceId, spanId, seqId, payload, type, opCode, totalLength, contentType, dataType }, { messageType }) {
      const payloadBin = this.buildPayload({
        traceId,
        spanId,
        seqId,
        totalLength,
        type,
        opCode,
        payload,
        contentType,
        dataType
      })

      const data = this.isDevice
        ? this.buildData(payloadBin, {
          type: messageType
        })
        : payloadBin

      this.sendMsg(data)
    }

    sendSimpleData({ payload }, { messageType }) {
      const data = this.isDevice
        ? this.buildData(payload, {
          type: messageType
        })
        : payload

      this._logSend(data)
    }

    buildPayload(data) {
      const size = HM_MESSAGE_PROTO_HEADER + data.payload.byteLength
      const buf = Buffer.alloc(size)
      let offset = 0

      buf.writeUInt32LE(data.traceId, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(data.spanId, offset)
      offset += 4

      buf.writeUInt32LE(data.seqId, offset)
      offset += 4

      buf.writeUInt32LE(data.totalLength, offset)
      offset += 4

      buf.writeUInt32LE(data.payload.byteLength, offset)
      offset += 4

      buf.writeUInt8(data.type, offset)
      offset += 1

      buf.writeUInt8(data.opCode, offset)
      offset += 1

      buf.writeUInt32LE(this.now(), offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt8(data.contentType, offset)
      offset += 1

      buf.writeUInt8(data.dataType, offset)
      offset += 1

      buf.writeUInt16LE(0, offset)
      offset += 2

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.writeUInt32LE(0, offset)
      offset += 4

      buf.fill(data.payload, offset, data.payload.byteLength + offset)

      return buf
    }

    readPayload(arrayBuf) {
      const buf = Buffer.from(arrayBuf)
      let offset = 0

      const traceId = buf.readUInt32LE(offset)
      offset += 4

      const parentId = buf.readUInt32LE(offset)
      offset += 4

      const spanId = buf.readUInt32LE(offset)
      offset += 4

      const seqId = buf.readUInt32LE(offset)
      offset += 4

      const totalLength = buf.readUInt32LE(offset)
      offset += 4

      const payloadLength = buf.readUInt32LE(offset)
      offset += 4

      const payloadType = buf.readUInt8(offset)
      offset += 1

      const opCode = buf.readUInt8(offset)
      offset += 1

      const timestamp1 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp2 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp3 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp4 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp5 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp6 = buf.readUInt32LE(offset)
      offset += 4

      const timestamp7 = buf.readUInt32LE(offset)
      offset += 4

      const contentType = buf.readUInt8(offset)
      offset += 1

      const dataType = buf.readUInt8(offset)
      offset += 1

      const extra1 = buf.readUInt16LE(offset)
      offset += 2

      const extra2 = buf.readUInt32LE(offset)
      offset += 4

      const extra3 = buf.readUInt32LE(offset)
      offset += 4

      const payload = buf.subarray(offset)

      return {
        traceId,
        parentId,
        spanId,
        seqId,
        totalLength,
        payloadLength,
        payloadType,
        opCode,
        contentType,
        dataType,
        timestamp1,
        timestamp2,
        timestamp3,
        timestamp4,
        timestamp5,
        timestamp6,
        timestamp7,
        extra1,
        extra2,
        extra3,
        payload
      }
    }

    onFragmentData(bin) {
      const data = this.readBin(bin)
      this.emit('raw', bin)

      DEBUG && logger.debug('receive data=>', JSON.stringify(data))
      if (data.flag === MessageFlag.App && data.type === MessageType.Shake) {
        this.sessionMgr.clear()
        this.appSidePort = data.port2
        logger.debug('appSidePort=>', data.port2)
        this.shakeTask.resolve()
      } else if (data.flag === MessageFlag.App && data.type === MessageType.Close) {
        this.sessionMgr.clear()
      } else if (data.flag === MessageFlag.App && data.type === MessageType.Data && data.port2 === this.appSidePort) {
        this.emit('message', data.payload)
        this.emit('read', data)
      } else if (data.flag === MessageFlag.App && data.type === MessageType.DataWithSystemTool && data.port2 === this.appSidePort) {
        this.emit('message', data.payload)
        this.emit('read', data)
      } else if (data.flag === MessageFlag.App && data.type === MessageType.Log && data.port2 === this.appSidePort) {
        this.emit('log', data.payload)
      } else {
        logger.error('error appSidePort=>%d data=>%j', this.appSidePort, data)
      }
    }

    errorIfBleDisconnect() {}

    onMessage(messagePayload) {
      const nowMs = this.clock()
      const payload = this.readPayload(messagePayload)
      if (this.sessionMgr.isCompleted(payload.traceId, payload.payloadType, payload.spanId, nowMs)) {
        return
      }
      let session = this.sessionMgr.getById(payload.traceId, payload.payloadType)

      if (!session) {
        session = this.sessionMgr.newSession(payload.traceId, payload.payloadType, this, nowMs)

        session.on('data', (fullPayload) => {
          if (fullPayload.opCode === MessagePayloadOpCode.Finished) {
            if (fullPayload.payloadType === MessagePayloadType.Request) {
              this.emit('request', {
                request: fullPayload,
                response: ({ data }) => {
                  this.response({
                    requestId: fullPayload.traceId,
                    contentType: fullPayload.contentType,
                    dataType: fullPayload.dataType,
                    data
                  })
                }
              })
            } else if (fullPayload.payloadType === MessagePayloadType.Response) {
              this.emit('response', fullPayload)
            } else if (fullPayload.payloadType === MessagePayloadType.Notify) {
              this.emit('call', fullPayload)
            }

            this.sessionMgr.markCompleted(fullPayload.traceId, fullPayload.payloadType, fullPayload.spanId, this.clock())
            this.emit('data', fullPayload)
            this.sessionMgr.destroy(session)
          }
        })

        session.on('error', (error) => {
          this.sessionMgr.destroy(session)
          this.emit('error', error)
        })
      }

      session.addChunk(payload, nowMs)
    }

    request(data, opts) {
      const _request = () => {
        const defaultOpts = {
          timeout: 60000,
          contentType: 'json',
          dataType: 'json'
        }
        const requestId = genTraceId()
        const defer = Deferred()
        opts = Object.assign(defaultOpts, opts)

        let timer = null
        let settled = false

        const cleanup = () => {
          settled = true
          if (timer !== null) {
            clearTimeout(timer)
            timer = null
          }
          this.off('response', transact)
          this.off('error', onError)
        }

        const onError = (err) => {
          if (settled) return
          cleanup()
          defer.reject(err)
        }

        const transact = ({ traceId, payload, dataType }) => {
          if (settled) return
          this.errorIfBleDisconnect()
          DEBUG && logger.debug('traceId=>%d payload=>%s', traceId, payload.toString('hex'))
          if (traceId === requestId) {
            let result
            switch (dataType) {
              case MessagePayloadDataTypeOp.TEXT:
                result = buf2str(payload)
                break
              case MessagePayloadDataTypeOp.BIN:
                result = payload
                break
              case MessagePayloadDataTypeOp.JSON:
                result = buf2json(payload)
                break
              default:
                result = buf2str(payload)
                break
            }
            DEBUG && logger.debug('request id=>%d payload=>%j', requestId, data)
            DEBUG && logger.debug('response id=>%d payload=>%j', requestId, result)

            cleanup()
            defer.resolve(result)
          }
        }

        this.on('response', transact)
        this.on('error', onError)
        try {
          if (Buffer.isBuffer(data)) {
            this.sendBuf({
              requestId,
              buf: data,
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.BIN,
              dataType: getDataType(opts.dataType)
            })
          } else if (data instanceof ArrayBuffer || ArrayBuffer.isView(data)) {
            this.sendBuf({
              requestId,
              buf: Buffer.from(data),
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.BIN,
              dataType: getDataType(opts.dataType)
            })
          } else {
            this.sendJson({
              requestId,
              json: data,
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.JSON,
              dataType: getDataType(opts.dataType)
            })
          }
        } catch (sendErr) {
          cleanup()
          return Promise.reject(sendErr)
        }

        const timeoutMs = opts.timeout || 1000
        timer = setTimeout(() => {
          timer = null
          if (settled) return
          DEBUG && logger.error(`request timeout in ${timeoutMs}ms error=> %d data=> %j`, requestId, data)
          cleanup()
          defer.reject(Error(`Timed out in ${timeoutMs}ms.`))
        }, timeoutMs)

        return defer.promise
      }

      return this.waitingShakePromise.then(_request)
    }

    requestCb(data, opts, cb) {
      const _requestCb = () => {
        const defaultOpts = {
          timeout: 60000,
          contentType: 'json',
          dataType: 'json'
        }

        if (typeof opts === 'function') {
          cb = opts
          opts = defaultOpts
        } else {
          opts = Object.assign(defaultOpts, opts)
        }

        const requestId = genTraceId()
        let timer1 = null
        let hasReturned = false

        const cleanup = () => {
          hasReturned = true
          if (timer1) {
            clearTimeout(timer1)
            timer1 = null
          }
          this.off('response', transact)
          this.off('error', onError)
        }

        const onError = (err) => {
          if (hasReturned) return
          cleanup()
          cb(err)
        }

        const transact = ({ traceId, payload, dataType }) => {
          if (hasReturned) return
          DEBUG && logger.debug('traceId=>%d payload=>%s', traceId, payload.toString('hex'))
          if (traceId === requestId) {
            let result
            switch (dataType) {
              case MessagePayloadDataTypeOp.TEXT:
                result = buf2str(payload)
                break
              case MessagePayloadDataTypeOp.BIN:
                result = payload
                break
              case MessagePayloadDataTypeOp.JSON:
                result = buf2json(payload)
                break
              default:
                result = buf2str(payload)
                break
            }
            DEBUG && logger.debug('request id=>%d payload=>%j', requestId, data)
            DEBUG && logger.debug('response id=>%d payload=>%j', requestId, result)

            cleanup()
            cb(null, result)
          }
        }

        this.on('response', transact)
        this.on('error', onError)
        try {
          if (Buffer.isBuffer(data)) {
            this.sendBuf({
              requestId,
              buf: data,
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.BIN,
              dataType: getDataType(opts.dataType)
            })
          } else if (data instanceof ArrayBuffer || ArrayBuffer.isView(data)) {
            this.sendBuf({
              requestId,
              buf: Buffer.from(data),
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.BIN,
              dataType: getDataType(opts.dataType)
            })
          } else {
            this.sendJson({
              requestId,
              json: data,
              type: MessagePayloadType.Request,
              contentType: MessagePayloadDataTypeOp.JSON,
              dataType: getDataType(opts.dataType)
            })
          }
        } catch (sendErr) {
          cleanup()
          cb(sendErr)
          return
        }

        timer1 = setTimeout(() => {
          timer1 = null
          if (hasReturned) {
            return
          }

          DEBUG && logger.error(`request time out in ${opts.timeout}ms error=>%d data=>%j`, requestId, data)
          cleanup()
          cb(Error(`Timed out in ${opts.timeout}ms.`))
        }, opts.timeout)
      }

      return this.waitingShakePromise.then(_requestCb)
    }

    response({ requestId, contentType, dataType, data }) {
      if (MessagePayloadDataTypeOp.BIN === dataType) {
        this.sendBuf({
          requestId,
          buf: data,
          type: MessagePayloadType.Response,
          contentType,
          dataType
        })
      } else {
        this.sendJson({
          requestId,
          json: data,
          type: MessagePayloadType.Response,
          contentType,
          dataType
        })
      }
    }

    call(data) {
      return this.waitingShakePromise.then(() => {
        if (Buffer.isBuffer(data)) {
          return this.sendBuf({
            buf: data,
            type: MessagePayloadType.Notify,
            contentType: MessagePayloadDataTypeOp.BIN,
            dataType: MessagePayloadDataTypeOp.EMPTY
          })
        } else if (data instanceof ArrayBuffer || ArrayBuffer.isView(data)) {
          return this.sendBuf({
            buf: Buffer.from(data),
            type: MessagePayloadType.Notify,
            contentType: MessagePayloadDataTypeOp.BIN,
            dataType: MessagePayloadDataTypeOp.EMPTY
          })
        } else {
          return this.sendJson({
            json: data,
            type: MessagePayloadType.Notify,
            contentType: MessagePayloadDataTypeOp.JSON,
            dataType: MessagePayloadDataTypeOp.EMPTY
          })
        }
      })
    }
  }
}
