# 华为轻鸿蒙运动手表端（`huawei/watch-lite`）构建与联调指南

## 1. 适用机型与架构边界
- **适用穿戴设备（轻鸿蒙 Lite Wearable · `.hap`）**：华为 `WATCH GT 3 / 4 / 5 / 6 / Pro`、`WATCH FIT 2 / 3 / 4`、`WATCH Ultimate`。
- **华为数字系列区分**：`WATCH 3 / 4` 标准模式（HarmonyOS 2–4 完整 Android 兼容运行时）请继续使用手机端「安卓手表 APK」模式，通过车控安装助手无线直装 `android/watch`。
- **同包名双向握手约束**：华为 Wear Engine 要求手机端与轻鸿蒙表端共享同一包名 `com.otrong.carcontrol.phone`（27 字符 `<= 30` 字符上限），并通过双方公钥证书 SHA-256 指纹完成 P2P 双向鉴权。

## 2. 公开标识符与双端证书指纹注入
仓库内**不存放任何私钥、口令、UDID 或 `.p12` / `.p7b` / `.cer` 文件**，仅注入公开标识符与公钥证书 SHA-256 摘要：

| 配置项 | 默认值 / 注入方式 | 说明 |
| --- | --- | --- |
| AGC `AppID` | `120082997`（`-PhuaweiAppId=...` 或 `.local/huawei-wear.properties` `appId=`） | 已开通 Wear Engine 基础设备信息（含双向 P2P）权限 |
| 表端 `bundleName` | `com.otrong.carcontrol.phone` | 与手机端 `applicationId` 一致 |
| 手机端 v3 轮换签名 SHA-256 | `CC0C3A4BB1EF0745253D9CAFC6A0A141D692D8FB8DF8141BE89ADEE3CE05E8C8` | Android 13+（API 33+）活跃签名，需在 AGC 登记指纹 2 |
| 手机端旧版兼容签名 SHA-256 | `51219F2D15849D119BC53B1046CF7E5861FA806919504850D678EB5438DBD3D7` | Android 9–12（API 28–32）兼容签名；表端 `p2p-transport.mjs` 默认 `auto` 自动双签回退 |
| 表端 `.hap` 证书 SHA-256 | 编译期 `-PhuaweiWatchCertSha256=<64位HEX>` 或 `.local/huawei-wear.properties` `watchCertSha256=`；亦可在手机端「穿戴设备 → 华为运动手表 → 配置表端 .hap 证书 SHA-256 指纹」运行时填入并立即重连 | AGC 生成表端调试/发布 `.cer` 后提取公钥证书 SHA-256 填入 |

## 3. 表端编译、签名与 GitHub Actions 流水线
- **API 版本锁定**：`huawei/watch-lite/entry/src/main/config.json`、`hvigor/hvigor-config.json5` 与 `build-profile.json5` 严格锁定 `apiType: "faMode"`、`compatibleSdkVersion: "4.0.0(10)"`、`targetSdkVersion: "5.1.0(18)"`（`apiVersion.target = 18`），规避 `WATCH GT 6`（`HarmonyOS 6.0.0.173`）安装 `API 20` 包报 `Error 40（配置文件格式错误）` 的固件兼容问题。
- **单页体积红线**：拆分为 `pages/index/index`（座舱 + 4/5 槽车控 + 确认/锁屏待续发弹层）与 `pages/settings/settings`（腕上车库多车切换 + 操控/主题/签名切换），单页源码严格控制在 `<= 24 KB`（远低于 Lite Wearable `48 KB` 页面内存上限）。
- **本地校验、编译与签名命令**：
  ```powershell
  # 1. 仅运行协议同步校验、红线静态守卫与 6 套表端 Node 单元测试（无需安装 Command Line Tools）
  .\scripts\build-huawei-watch.ps1 -ValidateOnly

  # 2. 放置签名材料（.p12 / .cer / .p7b）至签名目录并通过环境变量传入密钥口令后，执行 hvigor 构建 + hap-sign-tool localSign 签名 + verify-app 验签
  .\scripts\build-huawei-watch.ps1 -Mode release -SigningDir D:\zzz\huawei-watch-signing -OutputDir artifacts\huawei
  ```
- **GitHub Actions 手动工作流（`.github/workflows/build-huawei-watch.yml`）**：
  - 仅在 `workflow_dispatch` 手动触发（支持 `mode=release|debug`、`validate_only`、`skip_sign`），产出已验签 `.hap` 与 `SHA256SUMS.txt` Artifact，并在 `always()` 步骤销毁临时签名目录。
  - **需在仓库 GitHub Secrets 配置的变量清单（无任何内置默认值）**：

    | Secret 变量名 | 是否必填 | 用途说明 |
    | --- | --- | --- |
    | `HUAWEI_WATCH_P12_BASE64` | 签名必填 | 表端签名密钥库（`.p12`）标准 Base64 编码文本 |
    | `HUAWEI_WATCH_KEYSTORE_PASSWORD` | 签名必填 | `.p12` 密钥库口令（`hap-sign-tool -keystorePwd`） |
    | `HUAWEI_WATCH_KEY_ALIAS` | 签名必填 | 签名密钥别名（`hap-sign-tool -keyAlias`） |
    | `HUAWEI_WATCH_KEY_PASSWORD` | 签名必填 | 签名私钥口令（`hap-sign-tool -keyPwd`） |
    | `HUAWEI_WATCH_CERT_BASE64` | 签名必填 | AGC 下载的表端数字证书链文件（`.cer`）Base64 编码文本（`-appCertFile`） |
    | `HUAWEI_WATCH_PROFILE_P7B_BASE64` | 签名必填 | AGC 下载的表端 Provisioning Profile（`.p7b`）Base64 编码文本（`-profileFile`） |
    | `HUAWEI_CMDLINE_TOOLS_URL` | 云端 Runner 必填 | 开发者从华为开发者联盟合法下载 `commandline-tools-linux-x64-*.zip` 后存放于自有私有存储（如私有 Cloudflare R2 桶）的 HTTPS 地址 |
    | `HUAWEI_CMDLINE_TOOLS_SHA256` | 云端 Runner 必填 | 上述工具链压缩包的 64 位十六进制 SHA-256 摘要（用于完整性校验与 `actions/cache` 缓存键） |
    | `HUAWEI_CMDLINE_TOOLS_AUTH_HEADER` | 可选 | 私有存储需额外 HTTP Header 鉴权时配置（使用预签名 URL 时留空） |

## 4. 非华为手机（小米澎湃 HyperOS 等）真机侧载与联调步骤
1. 安装官方最新版 **华为运动健康** 与 **HMS Core**，登录华为账号并保持手表蓝牙已连接；
2. 在手机系统权限中为「华为运动健康」开启 **后台弹出界面 + 自启动 + 省电无限制**（可直接通过口袋车控「华为运动手表连接向导」一键跳转）；
3. 将包含测试表调试授权的已签名 `.hap` 放入手机 `/sdcard/haps/` 目录；
4. 在华为运动健康「我的 → 设置 → 设备能力开放 → 应用调测助手」开启设备管理权限，使用华为 **应用调测助手** 将 `.hap` 安装至手表；
5. 打开口袋车控，切换穿戴设备类型为「华为运动手表（GT / FIT）」，填入表端证书 SHA-256 指纹并点击「授权华为穿戴通信」，抬腕打开「腕上车控」即可同步车况、实车抠图、在线场景壁纸、多车切换与锁屏控车。
