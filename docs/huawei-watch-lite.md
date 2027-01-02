# 华为轻鸿蒙运动手表端（`huawei/watch-lite`）构建与联调指南

## 1. 适用机型与架构边界
- **适用穿戴设备（轻鸿蒙 Lite Wearable · `.hap`）**：华为 `WATCH GT 3 / 4 / 5 / 6 / 7 / Pro`、`WATCH FIT 2 / 3 / 4`、`WATCH Ultimate`。
- **华为数字系列区分**：`WATCH 3 / 4` 标准模式（HarmonyOS 2–4 完整 Android 兼容运行时）请继续使用手机端「安卓手表 APK」模式，通过车控安装助手无线直装 `android/watch`。
- 手机端是 Android APK，包名为 `com.otrong.carcontrol.phone`。表端是独立的轻量穿戴 HAP，包名为 `com.otrong.carcontrol.huawei`。两端在 Wear Engine 中分别配置对端包名和证书 SHA-256 指纹。

## 2. 公开标识符与双端证书指纹注入
仓库内**不存放任何私钥、口令、UDID 或 `.p12` / `.p7b` / `.cer` 文件**，仅注入公开标识符与公钥证书 SHA-256 摘要：

| 配置项 | 默认值 / 注入方式 | 说明 |
| --- | --- | --- |
| AGC `AppID` | `120082997`（`-PhuaweiAppId=...` 或 `.local/huawei-wear.properties` `appId=`） | 已开通 Wear Engine 基础设备信息（含双向 P2P）权限 |
| 表端 `bundleName` | `com.otrong.carcontrol.huawei` | 与手机端 `huaweiWatchPackage` 及调试 Profile 的包名一致 |
| 手机端 v3 轮换签名 SHA-256 | `CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8` | Android 13+（API 33+）活跃签名，需在 AGC 登记指纹 2 |
| 手机端旧版兼容签名 SHA-256 | `51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7` | Android 9–12（API 28–32）兼容签名；表端 `p2p-transport.mjs` 默认 `auto` 自动双签回退 |
| 表端 `.hap` 公开证书（公钥 Peer ID & SHA-256） | 编译期放置 `.local/huawei-watch.cer`（CI 发版自动读取仓库 `HUAWEI_WATCH_CERT_BASE64` Secret/Variable）或 `-PhuaweiWatchCertFile=...`，构建脚本自动提取叶子 P-256 公钥生成 `HUAWEI_LITE_PEER_ID` 与 `HUAWEI_WATCH_CERT_SHA256`；亦可在手机端「穿戴设备 → 华为运动手表 → 配置表端 .hap 证书公钥 / SHA-256」直接粘贴 `.cer` 文本、公钥 Peer ID 或 SHA-256 运行时生效 | 仅含 X.509 公钥证书链，不含私钥或 UDID |

## 3. 表端编译、签名与 GitHub Actions 流水线

### 按调试 Profile 分组签名

20 台合包曾在手表上报「31. 签名验证失败」。为对照测试，工程将每份调试 Profile 限制在 1 到 10 台。尚无证据确认固件存在固定的设备数量上限。安装失败时先核对测试表所属组别和文件摘要，再记录机型、系统版本和调测助手版本。

1. 在 AGC 为 `com.otrong.carcontrol.huawei` 选用同一张调试证书，按互不重复的名单生成分组 Profile。每份文件放在仓库外，按顺序命名为 `watch-g1.p7b`、`watch-g2.p7b` 等。已有一份签名和有效期均符合要求的 Profile 时可直接复用。
2. 安装 OpenSSL 并备好同一套 SDK 的 `hap-sign-tool.jar` 和 `app_packing_tool.jar`。脚本检查包名、有效期、证书、每组数量及跨组重复。签名目录有旧 Profile 时，使用 `-ProfileFiles 'watch-g1.p7b,watch-g2.p7b'` 明确选择。私有流水线按输入顺序编号。
3. 复用同一份未签名的 Lite BIN，逐组签署 BIN、重新封装、签署 HAP，再回读证书、Profile 和内层 BIN。交付前在本地核对所有组的并集与获准名单完全一致。每台表只安装所属组的 HAP。不要公开调试 HAP、签名材料或设备标识。

### GT 真机联调

定向调试包使用 `huawei/watch-lite/gt-device/index.js` 中的单页实现。主题背景和单屏内容均占满 454 × 454 画布。双页模式在左右各留 38 像素，右侧放分页指示。四键布局的两行按钮尺寸相同。

- 在仓库根执行 `node huawei/watch-lite/gt-device/verify.cjs`，用模拟消息验证握手、状态回读、切车、取消和超时。已安装 Playwright 和 Chromium 的环境还可以执行 `node huawei/watch-lite/gt-device/preview.cjs <仓库外的预览图.png>` 检查布局。
- 安装 `band` 锁定依赖后执行 `node huawei/watch-lite/gt-device/stage.mjs <仓库外的空目录>`，将六个脚本交给私有打包流程。签名后提取脚本核对内容，在无正则运行时复查启动和交互。不要提交签名材料、设备清单或调试 HAP。
- 配套手机构建使用 `huaweiWatchCertSha256` 和 `huaweiWatchCertFile` 指定同一表端证书，生成 Lite 通信所需的对端标识。设备已连接、已收到状态和车辆已执行分别核对。

### 常规 Lite 工程与构建校验

下列命令和手动工作流使用 `entry` 工程。单页真机包需另行执行上面的暂存与签名步骤。

- **API 版本锁定**：`huawei/watch-lite/entry/src/main/config.json`、`hvigor/hvigor-config.json5` 与 `build-profile.json5` 严格锁定 `apiType: "faMode"`、`compatibleSdkVersion: "4.0.0(10)"`、`targetSdkVersion: "5.0.0(12)"`（纯净 FA 工程无 `AppScope/`、`.MainAbility` 标准入口、`114×114` + `41×41` 双图标，并在打包前将高版本 CLI 的 `compileSdkVersion` 归一至 `5.0.0.71`），通配 HarmonyOS 4.0–6.0 各代轻鸿蒙固件并规避 `Error 40（配置文件格式错误）`。
- **单页体积红线**：拆分为 `pages/index/index`（座舱 + 4/5 槽车控 + 确认/锁屏待续发弹层）与 `pages/settings/settings`（腕上车库多车切换 + 操控/主题/签名切换），单页源码严格控制在 `<= 24 KB`（远低于 Lite Wearable `48 KB` 页面内存上限）。
- **本地校验、未签名试编译与多分组重签**
  ```powershell
  # 1. 仅运行协议同步校验、红线静态守卫与表端 Node 单元测试（无需安装 Command Line Tools）
  .\scripts\build-huawei-watch.ps1 -ValidateOnly

  # 2. 有完整 SDK 时可检查编译结果。未签名文件不能交付。
  .\scripts\build-huawei-watch.ps1 -Mode debug -SkipSign -OutputDir artifacts\huawei

  # 3. 复用上一步同版本的未签名 HAP，分组签名并将成品写入独立目录
  .\scripts\build-huawei-watch.ps1 -Mode debug -SigningDir D:\zzz\huawei-watch-signing -ProfileFiles 'watch-g1.p7b,watch-g2.p7b' -UnsignedHap artifacts\huawei\wrist-car-control-huawei-lite-0.1.6-debug-unsigned.hap -OutputDir artifacts\huawei-signed
  ```
- **GitHub Actions 定向测试**
  - 使用分组签名前，先确认受限测试分支已包含分组签名脚本及测试。仓库所有者在 `ci/huawei-gt-private-test` 分支手动运行 `build.yml`，选择 `huawei_test=validate` 校验、`unsigned` 试编译或 `signed` 生成定向调试包。各模式先调用 `build-huawei-watch.yml` 完成离线校验。后两种模式随后在 `build.yml` 的 `gt-package` 任务编译，仅允许 GitHub 托管的 Ubuntu Runner 使用 `huawei-gt-test` 环境。将此环境的部署分支限定为上述测试分支。
  - 在此环境设置变量 `HUAWEI_WIF_PROVIDER` 和 `HUAWEI_DRIVE_READER`。在 Google Cloud 限制 GitHub 短期身份的仓库、触发者、事件、分支、环境与工作流。专用服务账号只需对应 ZIP 的查看权限。每次构建申请 15 分钟的 Drive 只读令牌，下载后核对厂商摘要。不在仓库、共享缓存或 VPS 保存工具链。
  - 此工程使用 `legacyAppTasks` 和 `legacyHapTasks`。轻量表的 HAP 仅包含一个 BIN，配置取自 `lite_source/default/config.json`。编译阶段会检查包名、版本、API 和设备类型，核对 BIN 与编译结果一致。
  - 只在签名步骤传入调试材料。使用同一份调试证书与 1 份或多份分组调试 Profile（每份 `<= 10` 台唯一 UDID，无跨组重复），按 Hvigor 的顺序签署 BIN、调用 `app_packing_tool` 重新打包、签署 HAP。用 `verify-app` 核验整个 HAP、证书和授权，再逐字节比对封装的 BIN 与签名输出。该版工具的 `verify-app -inForm bin` 要求 ELF 格式，不能单独验证轻量表 BIN。
  - 流水线将产物（单 Profile 为单个 `watch.hap`，多分组 Profile 为含 `watch-g1.hap`、`watch-g2.hap`… 与 `SHA256SUMS.txt` 的 `watch-grouped-haps.zip`）加密为 CMS 文件 `gt-output.cms`，制品保留一天。接收方在私有目录用对应私钥解密，核实打包任务日志中的 HAP 和 BIN 两项 SHA-256 摘要，并将 HAP 内嵌的设备清单与获准名单逐项比对后再按分组定向交付。
  - 在上述受限环境中配置以下 Secrets。

    | Secret 变量名 | 是否必填 | 用途说明 |
    | --- | --- | --- |
    | `HUAWEI_WATCH_P12_BASE64` | 签名必填 | 表端签名密钥库（`.p12`）标准 Base64 编码文本 |
    | `HUAWEI_WATCH_KEYSTORE_PASSWORD` | 签名必填 | `.p12` 密钥库口令（`hap-sign-tool -keystorePwd`） |
    | `HUAWEI_WATCH_KEY_ALIAS` | 签名必填 | 签名密钥别名（`hap-sign-tool -keyAlias`） |
    | `HUAWEI_WATCH_KEY_PASSWORD` | 签名必填 | 签名私钥口令（`hap-sign-tool -keyPwd`） |
    | `HUAWEI_WATCH_CERT_BASE64` | 签名必填 | AGC 下载的表端数字证书链文件（`.cer`）Base64 编码文本（`-appCertFile`） |
    | `HUAWEI_WATCH_PROFILE_P7B_BASE64` | 签名必填 | AGC 下载的表端 `.p7b` Base64 文本（支持单份，或多份分组 `<= 10` 台 `.p7b` 的逗号分隔 Base64） |
    | `HUAWEI_DRIVE_FILE_ID` | 编译必填 | 仅共享给读取账号的官方 Linux 命令行工具 ZIP 的 Drive 文件 ID |
    | `HUAWEI_CMDLINE_TOOLS_SHA256` | 编译必填 | 华为发布的工具 ZIP 的 SHA-256 摘要 |
    | `HUAWEI_OUTPUT_RECIPIENT_CERT_BASE64` | 编译必填 | 接收方加密证书的 PEM 文件经 Base64 编码后的内容。对应的私钥仅由接收方保存 |

## 4. 非华为手机（小米澎湃 HyperOS 等）真机侧载与联调步骤
1. 安装官方最新版 **华为运动健康** 与 **HMS Core**，登录华为账号并保持手表蓝牙已连接；
2. 在手机系统权限中为「华为运动健康」开启 **后台弹出界面 + 自启动 + 省电无限制**（可直接通过口袋车控「华为运动手表连接向导」一键跳转）；
3. 将包含对应测试表分组调试授权的已签名 `.hap`（例如 `g1` 组或 `g2` 组）放入手机 `/sdcard/haps/` 目录；
4. 在华为运动健康「我的 → 设置 → 设备能力开放 → 应用调测助手」开启设备管理权限，使用华为 **应用调测助手** 将 `.hap` 安装至手表；
5. 打开口袋车控，切换穿戴设备类型为「华为运动手表（GT / FIT）」，填入表端证书 SHA-256 指纹并点击「授权华为穿戴通信」，抬腕打开「腕上车控」即可同步车况、实车抠图、在线场景壁纸、多车切换与锁屏控车。
