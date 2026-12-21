import { MessageBuilder } from '../shared/message-side'
import { createSideBridge } from '../shared/side-bridge-core.mjs'

const messageBuilder = new MessageBuilder()
let bridge = null

function resolveSettingsStorage() {
  if (typeof settings !== 'undefined' && settings && settings.settingsStorage) {
    return settings.settingsStorage
  }
  return null
}

AppSideService({
  onInit() {
    bridge = createSideBridge({
      fetchFn: function (req) {
        return fetch(req)
      },
      storage: resolveSettingsStorage(),
      pushToWatch: function (payload) {
        try {
          messageBuilder.call(payload)
        } catch (_e) {}
      }
    })

    messageBuilder.listen(function () {})

    messageBuilder.on('request', function (ctx) {
      let req = {}
      try {
        req = messageBuilder.buf2Json(ctx.request.payload)
      } catch (_e) {}

      Promise.resolve(bridge.handleWatchRequest(req))
        .then(function (data) {
          ctx.response({ data: data || { ok: false, error: 'empty_response' } })
        })
        .catch(function (err) {
          ctx.response({
            data: {
              ok: false,
              state: 'phone_unreachable',
              error: String((err && err.message) || 'side_exception')
            }
          })
        })
    })
  },

  onRun() {},

  onDestroy() {
    if (bridge) {
      bridge.destroy()
      bridge = null
    }
  }
})
