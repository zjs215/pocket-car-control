import { getSharedWatchController } from './lib/runtime.js'

export default {
  data: {
    ready: true
  },
  onCreate: function () {
    getSharedWatchController()
  },
  onDestroy: function () {
    var ctrl = getSharedWatchController()
    if (ctrl) ctrl.onDestroy()
  }
}
