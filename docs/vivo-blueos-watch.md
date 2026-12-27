# vivo / iQOO 蓝河手表（BlueOS）蓝牙直连适配

本模块为搭载**蓝河操作系统（BlueOS）**的手表（如 vivo WATCH GT / GT 2 系列、iQOO WATCH GT 系列、vivo WATCH 3 / 5 / 6 系列）提供原生 BLE GATT 直连支持，并与 `vivo 运动健康` 共享系统 BLE GATT 链路无损共存：

- **零厂商鉴权、不挑手机品牌**：不依赖 vivo 开放平台企业密钥（`appid` / `encryStr`）与官方 `interconnect` 桥接，运行期也不依赖安装器后台；任意 Android 9+ 手机（含 vivo OriginOS、小米澎湃 HyperOS、OPPO ColorOS、荣耀/华为 MagicOS 等）安装「口袋车控」APK 即可与已配对的蓝河手表直连，且不断开 `vivo 运动健康` 通知同步。
- **既有系统 BLE 链路即连即握手与跨 ROM 空名称 RPA 自动认领**：
  - 针对蓝河手表保持系统级 BLE ACL 连接时固件可能跳过 `subscribeConnectStateChange(2)` 或压制空中广播的特性，手表端在收到手机首次 `MAILBOX_UUID` GATT 读写时即时晋升连接并自动发起 `hello → status` 握手，手动点击手表「刷新连接状态」也会发出节流唤醒广播脉冲；
  - 针对第三方手机 ROM 上 `vivo 运动健康` 占用未绑定随机 BLE RPA（`BluetoothDevice.getName()` 为空）的场景，手机端在严格排除已配置汽车蓝牙钥匙、车载音频与非手表已配对外设后，执行只读 `SERVICE_UUID` 服务探测，命中 `MAILBOX_UUID` 后自动认领持久化 RPA 并采用零 `ATT_EXCHANGE_MTU_REQ` 的 `20B` 标准 ATT 安全分片握手（避免共享 ACL 链路 MTU 变更或 `>20B` 原生响应缓冲异常，息屏零周期性 GATT 缓存刷新）。
- **全面对齐「腕上车控」视觉与交互（`0.9.0`）**：
  - 按 `$device.deviceType` 自动适配**方表/矩形全屏布局**（`watch-square`，如 iQOO WATCH GT / vivo WATCH GT 2 `390×450` 全高铺满无黑边、无孤字折行）与**圆表安全弦宽表盘布局**（`watch-round`，如 vivo WATCH 3 / 5 / 6 `466×466`）；
  - 内置全部 6 套穿戴主题（`经典`、`蓝天与星空`、`山脊营地`、`城市天际线`、`海岸灯塔`、`雪山映湖` 日景/夜景壁纸与玻璃拟态卡片）、油电双进度条及全部 22 组日夜车控图标，并提供 `Lite` 轻量纯色流畅包；
  - 支持与手机端实时同步**单屏 / 双屏纵向滑动布局**、**弹框确认 / 长按蓄力直发车控**、**车控震动**、**息屏自动退出**及无状态 `tap` 车控开关，表端设置页原生支持物理表冠旋转滚动。
- **短会话防卡顿与零额外待机耗电**：未绑定蓝河手表时手机端 `BlueOsWatchLink` 完全休眠；表端严格保持 `Garage` 页面级单实例 `GattServer`（`app.ux` 零蓝牙引入避免 `blueos-pack` 多入口打包产生双 `GattServer` 冲突，退出页面即 `close()` 干净释放，落腕息屏 `onHide` 时通过 `RX_STANDBY_FLAG` 通知手机降频轮询）。

## 1. 构建手机 APK 与手表 RPK

1. **构建手机 APK**：
   - 在本地运行 `.\scripts\prepare.ps1`，随后在 `android` 目录执行：
     ```powershell
     .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
     ```
2. **构建蓝河手表 RPK**：
   - 在 Windows / macOS 安装官方免费的 [BlueOS Studio](https://blueos.vivo.com/develop)，在仓库根目录执行：
     ```powershell
     .\scripts\build-vivo-watch.ps1 -Release
     ```
   - 方表（如 iQOO WATCH GT / vivo WATCH GT / GT 2）与圆表（如 vivo WATCH 3 / 5 / 6）共用自适应包 `artifacts\vivo\wrist-car-control-vivo-0.9.0.rpk`（及轻量版 `wrist-car-control-vivo-lite-0.9.0.rpk`）。

## 2. 车友安装与真机联调步骤

1. **无线侧载手表 RPK**：
   - 将手表与安卓手机正常蓝牙配对并保持 `vivo 运动健康` 正常连接。
   - 在安卓手机使用社区免费工具 **OrbitV** 或「车控安装助手」无线推送安装 RPK 到手表（安装完成后即可关闭安装工具）。
2. **手机端绑定并连接**：
   - 在手表打开「腕上车控」并保持亮屏（首次打开时允许手表蓝牙权限）。
   - 打开手机端「口袋车控」（默认「自动」模式下检测到已配对 `vivo / iQOO WATCH` 会直接浮现 **「一键切换蓝河直连」** 快捷入口；也可在「穿戴设备」卡片手动切换并选择带 `★` 标记的手表）。
3. **双连共存验收清单**：
   - 保持 `vivo 运动健康` 在线连接，在手表打开「腕上车控」，核对手表右上角状态变绿显示 `已连接` 并正常刷新续航与车控网格。
   - 退出手表「腕上车控」回到表盘，验证手机测试消息/微信通知仍实时推送到手表，无需手动重连 `vivo 运动健康`。

## 3. 常见排障：提示「未发现蓝河车控服务」

Android 系统会按蓝牙设备缓存 GATT 服务目录。若手表尚未打开「腕上车控」时系统已缓存旧服务表，手机端在亮屏前台返回或点击重连时会自动触发受限门控的 GATT 服务表刷新（不会反复擦除影响 `vivo 运动健康`）：

1. 先确保手表已打开「腕上车控」停留在前台（可点击表端「刷新连接状态」触发唤醒广播），再切回手机「口袋车控」前台或点击「穿戴设备 → 立即重连手表」。
2. 若个别定制 ROM 固件仍锁死旧缓存，可在手机关闭再开启一次系统蓝牙开关，保持手表「腕上车控」处于前台即可自动恢复。

## 4. 自动化回归验证

- **手表端协议、GATT 状态机、车控控制器与蓝河运行时/CSS/资源守卫**：
  ```bash
  cd vivo/watch && node --test test/*.test.mjs
  ```
- **手机端跨语言字节向量对照、双连共存策略与穿戴控制器单测**：
  ```powershell
  cd android && .\gradlew.bat :app:testDebugUnitTest --tests "com.otrong.carcontrol.phone.BlueOs*" --tests "com.otrong.carcontrol.phone.PhoneControllersTest"
  ```
