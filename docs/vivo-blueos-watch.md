# vivo / iQOO 蓝河手表（BlueOS）蓝牙直连适配

本模块为搭载**蓝河操作系统（BlueOS）**的手表（如 vivo WATCH GT / GT 2 系列、iQOO WATCH GT 系列、vivo WATCH 3 / 5 / 6 系列）提供原生 BLE GATT 直连支持，并与原有「腕上车控」穿戴端视觉与交互全面对齐：

- **零厂商鉴权、不挑手机品牌**：不依赖 vivo 开放平台企业密钥（`appid` / `encryStr`）与官方 `interconnect` 桥接，运行期也不依赖 `vivo 运动健康` 或安装器后台；任意 Android 9+ 手机安装「口袋车控」APK 即可与已配对的蓝河手表直连。
- **既有系统 BLE 链路即连即握手**：针对 vivo / iQOO 手机与蓝河手表已保持系统级 BLE ACL 连接时固件可能跳过 `subscribeConnectStateChange(2)` 的特性，手表端在收到手机首次 GATT 读写（`0xB4` 重置帧或特征值轮询）时即时晋升连接并自动发起 `hello → status` 握手，重连与静默超时均可自愈恢复。
- **全面对齐「腕上车控」视觉与交互（`0.9.0`）**：
  - 按 `$device.deviceType` 自动适配**方表/矩形全屏布局**（`watch-square`，如 iQOO WATCH GT `390×450` 全高铺满无黑边、无孤字折行）与**圆表安全弦宽表盘布局**（`watch-round`，如 vivo WATCH 3 / 5 / 6 `466×466`）；
  - 内置全部 6 套穿戴主题（`经典`、`蓝天与星空`、`山脊营地`、`城市天际线`、`海岸灯塔`、`雪山映湖` 日景/夜景壁纸与玻璃拟态卡片）、车型插画、油电双进度条及全部 22 组日夜车控图标；
  - 支持与手机端实时同步**单屏 / 双屏纵向滑动布局**、**弹框确认 / 长按蓄力直发车控**、**车控震动**、**息屏自动退出**及无状态 `tap` 车控开关，表端设置页原生支持物理表冠旋转滚动。
- **短会话防卡顿与零额外待机耗电**：未绑定蓝河手表时手机端 `BlueOsWatchLink` 完全休眠；表端声明 `config.background.features: ["blueos.bluetooth.ble"]` 并在 `app.ux` 常驻托管 `GattServer`，落腕息屏时通过 `RX_STANDBY_FLAG` 通知手机降频轮询（支持 `requestMtu(247)` 动态大分片协商与 `vivo 运动健康` 共享链路无损共存）。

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
   - 方表（如 iQOO WATCH GT / vivo WATCH GT）与圆表（如 vivo WATCH 3 / 5 / 6）共用自适应包 `artifacts\vivo\wrist-car-control-vivo-0.9.0.rpk`；若目标侧载器要求细分设备类型，可附加 `-DeviceType watch-square` 或 `-DeviceType watch-round`。

## 2. 车友安装与真机联调步骤

1. **无线侧载手表 RPK**：
   - 将手表与安卓手机正常蓝牙配对。
   - 在安卓手机使用社区免费工具 **OrbitV** 连接手表蓝牙，选择 `wrist-car-control-vivo-0.9.0.rpk` 无线推送安装到手表（安装完成后即可关闭 OrbitV）。
2. **手机端绑定并连接**：
   - 在手表打开「腕上车控」并保持亮屏（首次打开时允许手表蓝牙权限）。
   - 在手机端「口袋车控」滑到「穿戴设备」卡片 → 将「穿戴设备类型」选为 **「蓝河手表（vivo / iQOO）」** → 点击选择带 `★` 标记的已配对手表并启动通信。
3. **验证清单**：
   - 核对手表右上角状态圆点变绿并显示 `已连接`，同步展示手机端所选穿戴主题（如「山脊营地 · 夜景」）、车型插画、总续航、油电进度条与带图标的车控网格。
   - 在手机或手表「设置」中切换「单屏 / 双屏显示」与「弹框确认 / 长按直发」，验证半透明图标确认框与长按进度条直发回执。

## 3. 常见排障：提示「未发现蓝河车控服务」

Android 系统会按**已配对蓝牙设备**持久化缓存 GATT 服务目录。如果在手表尚未安装或未打开「腕上车控」时手机先做过一次 BLE 服务发现，部分 ROM 可能缓存不含 `c7a45200-6b3e-4d91-a812-5f0e9c3d4b10` 的旧服务表：

1. 先确保手表已打开「腕上车控」停留在前台，再在手机点击「蓝河手表 → 立即重连手表」。
2. 若仍提示未发现服务，在手机系统蓝牙设置（或 vivo 运动健康）中对该手表**取消配对并重新配对一次**，保持手表「腕上车控」处于打开状态再连即可刷新服务缓存。

## 4. 自动化回归验证

- **手表端协议、GATT 状态机、车控控制器与蓝河运行时/CSS/资源守卫**：
  ```bash
  cd vivo/watch && node --test test/*.test.mjs
  ```
- **手机端跨语言字节向量对照与穿戴控制器单测**：
  ```powershell
  cd android && .\gradlew.bat :app:testDebugUnitTest --tests "com.otrong.carcontrol.phone.BlueOs*" --tests "com.otrong.carcontrol.phone.PhoneControllersTest"
  ```
