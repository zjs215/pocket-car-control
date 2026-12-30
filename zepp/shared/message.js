import { EventBus, log as Logger } from '@zos/utils'
import { createMessageBuilderClass } from './message-core.js'

export * from './message-core.js'

export const MessageBuilder = createMessageBuilderClass({
  EventBus,
  resolveLogger() {
    if (typeof __ZEPPOS__ !== 'undefined') {
      return Logger.getLogger('device-message')
    }
    return Logger.getLogger('side-message')
  },
  sendBySide(buf) {
    messaging.peerSocket.send(buf.buffer)
  }
})
