import './shared/device-polyfill'
import { MessageBuilder } from './shared/message'
import { getPackageInfo } from '@zos/app'
import * as ble from '@zos/ble'

App({
  globalData: {
    messageBuilder: null,
    packageInfo: null
  },

  onCreate() {
    let appId = 1144076
    let pkg = null
    try {
      pkg = getPackageInfo()
      if (pkg && typeof pkg.appId === 'number' && pkg.appId > 0) {
        appId = pkg.appId
      }
    } catch (_e) {}

    const messageBuilder = new MessageBuilder({
      appId: appId,
      appDevicePort: 20,
      appSidePort: 0,
      ble: ble
    })
    this.globalData.packageInfo = pkg
    this.globalData.messageBuilder = messageBuilder
    messageBuilder.connect()
  },

  onDestroy() {
    if (this.globalData.messageBuilder) {
      try {
        this.globalData.messageBuilder.disConnect()
      } catch (_e) {}
      this.globalData.messageBuilder = null
    }
  }
})
