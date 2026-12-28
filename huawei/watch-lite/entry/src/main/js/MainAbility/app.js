import { createWearGarageSession, PROTOCOL_VERSION } from './lib/wear-session-core.mjs'
import { createHuaweiP2pTransport } from './lib/p2p-transport.mjs'

// Lite pages are separate bundles. Keep one connection and listener list across router.replace.
const shared = {
  createWearGarageSession: createWearGarageSession,
  PROTOCOL_VERSION: PROTOCOL_VERSION,
  createTransport: createHuaweiP2pTransport,
  session: null,
  listeners: [],
  runtime: null
}

export default {
  data: { shared: shared },
  onCreate: function () {},
  onDestroy: function () {
    if (shared.session) shared.session.onDestroy()
    shared.session = null
    shared.runtime = null
    shared.listeners.length = 0
  }
}
