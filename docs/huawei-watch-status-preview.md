# WATCH GT 6 只读车况联调

手机端使用 Android 试装 APK，包名为 `com.otrong.carcontrol.phone`，Wear Engine App ID 为 `120082997`。手表端为 Lite Wearable HAP，使用同名的 HarmonyOS 应用条目，首轮目标为国行 HUAWEI WATCH GT 6。手表显示续航、可用的油电、车锁状态和更新时间，并可手动请求刷新。设备断开时可查看上次车况。联调范围为车况查看和刷新。

## 构建手机 APK 和表端工程

1. 在工作树的 `.local` 使用维护者保管的手机签名及现有 Android 构建依赖。APK 签名证书的 SHA-256 必须与华为当前 App ID 登记的指纹一致。
2. 在 `android` 运行 `./gradlew.bat :app:assembleHuaweiPreview`。输出位于 `app/build/outputs/apk/huaweiPreview/app-huaweiPreview.apk`。该 APK 可以先检查运动健康是否可用以及手机端权限状态。两端通信需要表端签名指纹。
3. 从仓库根执行下方命令。脚本校验已签名手机 APK 的应用标识，从 APK 提取手机证书指纹，并从官方校验过的 Lite Wearable SDK ZIP 安装 JS 适配文件。目标目录须为新目录。已有官方下载的 ZIP 可用 `-WearEngineSdkZip` 提供。

   ```powershell
   .\scripts\prepare-huawei-watch.ps1 -PhoneApk .\android\app\build\outputs\apk\huaweiPreview\app-huaweiPreview.apk
   ```

## 签名和真机安装

1. 用支持 Lite Wearable 的 DevEco Studio 打开准备好的工程。按华为签名流程使用手表应用包名 `com.otrong.carcontrol.phone` 对应的 HarmonyOS 应用条目。在应用调测助手读取目标表的 **UDID**，在开发者中心登记，并申请包含该 UDID 的调试 Profile。使用匹配的调试证书及本地签名密钥配置 DevEco，构建签名 HAP。签名材料和 Profile 留在本机。 [Lite Wearable 调试指南](https://developer.huawei.com/consumer/cn/doc/lite-wearable-guides/lite-wearable-bpta-guide/)
2. 按华为指引从签名 HAP 使用的证书提取公钥指纹。在仓库的 `.local/huawei-watch-status.properties` 设置 `watchFingerprint=com.otrong.carcontrol.phone_<证书公钥字节的 Base64>`，重新构建手机 APK。表端工程已经记录手机包名及原 APK 指纹。若更换手机签名，需重新生成表端工程。 [表端证书指纹](https://developer.huawei.com/consumer/en/doc/connectivity-guides/signature-0000001053969657/)
3. 用 HarmonyOS 5 之前的华为手机经运动健康配对 GT 6，用应用调测助手安装签名 HAP，并安装配套手机 APK。手机打开「穿戴设备」里的「启动华为手表车况预览」，按需点击「授权华为手表通信」，然后在表端打开「腕上车控」。联调时手机和手表应用保持在前台。
4. 先核对首次握手和车况时间，再点击手表「刷新」，确认显示的车况与手机官方组件一致。将手机应用退到后台或暂时断开蓝牙，确认表端提示连接异常和上次车况时间。回到前台、恢复连接后重新读取。

## 定向回归

- 在 `android` 运行 `./gradlew.bat :app:testDebugUnitTest --tests 'com.otrong.carcontrol.phone.HuaweiStatusProtocolTest'`，覆盖握手、精简车况、刷新和拒绝动作类消息。
- 在准备好的表端工程运行 `node --experimental-vm-modules --test test/vehicle-status.test.cjs`。用官方 JS 适配文件和模拟系统接口检验握手、读取、刷新、缓存和退出页面。

华为 SDK 仅用于联调 APK 和本机准备的表端工程。手表的安装回执和双端往返需以目标设备实测为准。
