import { EventBus } from './event.js'
import { createMessageBuilderClass } from './message-core.js'

export * from './message-core.js'

export const MessageBuilder = createMessageBuilderClass({
  EventBus,
  resolveLogger() {
    if (typeof Logger !== 'undefined' && Logger && typeof Logger.getLogger === 'function') {
      return Logger.getLogger('side-message')
    }
    return null
  },
  sendBySide(buf) {
    typeof messaging !== 'undefined' && messaging && messaging.peerSocket.send(buf.buffer)
  }
})
