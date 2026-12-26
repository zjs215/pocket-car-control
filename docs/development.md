# 开发与构建

## 环境

- Windows 10 或更新版本，PowerShell 5.1 或 7。
- JDK 17 或 21，设置 `JAVA_HOME`。
- Android SDK Platform 36、Build Tools 36.0.0，设置 `ANDROID_HOME`。
- Node.js 22，npm 使用 `band/package-lock.json` 安装固定依赖。
- OpenSSL，加入 PATH，或使用 Git for Windows 自带版本。

## 从全新目录构建

在 pocket-car-control 工作树根目录运行以下命令。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File ./scripts/build.ps1
```

脚本先下载小米官方通信样例并核对 SDK SHA-256，然后生成开发签名，编译 Android 与 Vela 应用，运行现有单测与 Android lint。输出位于 `artifacts/v<版本>`。

同一次构建的手机 APK 与 Vela RPK 使用相同包名和证书。Watch APK 使用独立包名，与手机 APK 使用同一构建证书。`.local` 和 `band/sign` 在 Git 忽略范围内。覆盖安装要求包名和签名匹配。全新目录会产生另一套证书，安装前需考虑手机已有版本及手环配对情况。

常规 CI 每次生成临时签名，产物用于验证该次构建。对外发布版本需由维护者使用保管的发布签名构建。

手机和 Watch 5 的桌面图标由各模块的 `res/mipmap-anydpi-v26` 定义。应用内选择会在当前安装包的 Manifest 别名之间切换。Android 系统启用主题图标时可为应用图标统一着色。

Vela 默认图标来自 `band/src/common/icon.png`。用 `scripts/build.ps1 -IncludeVelaIconVariants` 生成另外三种图标的完整版和 Lite RPK，输出在版本目录的 `icons` 下。图标包沿用相同版本、包名和签名。安装助手随包内置紫色完整版。

## 结构

| 目录 | 内容 |
| --- | --- |
| `android/app/src/main` | 组件托管、车况解析、车控方向和确认、小米通信与蓝牙手表直连、米家通知接入 |
| `android/app/src/test` | 协议、确认、车况、车窗、蓝牙分帧和语音指令测试 |
| `android/watch/src/main` | 小米 Watch 5 / Android 圆屏手表端应用与蓝牙 SPP 客户端 |
| `android/watch/src/test` | Watch 协议解析与方向校验测试 |
| `band/src` | Vela 穿戴主页面、多屏布局适配（手环 10 Pro / 手环 10 / 圆屏手表）、状态缓存和素材 |
| `band/test` | 编译后手环协议、状态流和多屏布局回归 |
| `scripts` | 依赖准备、双端/手表构建和公开源码导出 |

## 素材

公开源码中的展示素材由 `scripts/generate-assets.ps1` 生成。Windows PowerShell 使用 System.Drawing 生成 PNG，无需从官方 APK 提取图片。修改该脚本后运行以下命令。

```powershell
powershell -NoProfile -File ./scripts/generate-assets.ps1
```

自动识别银河按钮时，在运行时读取用户已安装 App 的资源，与当前卡片位图比较。适配代码中的资源名称用于定位已安装组件。

## 发布检查

运行 `scripts/export-source.ps1` 可将 Git 已登记的源码导出到新的 `.local/open-source/source` 目录。脚本检查登记文件，拒绝签名、SDK、安装包和本机缓存。导出目录适合做全新构建验证。发布时在 Releases 附 APK、RPK 和 SHA256SUMS.txt，并记录双端版本、验证设备和已知限制。

### 从已发布资产更新下载表

在已登录 GitHub CLI 的仓库根目录运行 `node scripts/readme-downloads.mjs` 预览下载区。加 `--check` 校验本地 README 是否需要同步，加 `--write` 才会更新本地 README。提交前用 `git diff -- README.md` 核对设备说明、版本和链接。运行 `node --test scripts/test-readme-downloads.mjs` 可离线验证生成逻辑。

工具按手机、穿戴和助手的独立稳定通道选取已经上传且大小非零的资产。vivo 与 Zepp 只选预发布包。小米各包独立取版本，手机校验文件必须与 APK 同一标签。版本变化后不沿用旧构建号。在线品牌数取自本地活跃清单，品牌名称列表仍需人工核对。工具只读取发布元数据，不下载二进制文件，也不触发发布。

## 在线主题联调

主题清单由独立的 `pocket-car-control-website` 仓库发布，正式入口为
`https://otrong.com/themes/catalog.json`。手机分别在「手机主题」和「穿戴主题」中选择在线素材。
Watch 5 和 Vela 完整版走现有通信连接取图，保存完整的日夜图后切换。Vela Lite 使用日夜配色。

官网在本机用 Wrangler 预览时，可用 `-PthemePreviewPort=8789` 构建手机调试包，
并在指定的安卓模拟器或试装设备上运行 `adb reverse tcp:8789 tcp:8789`。
调试包由同一套开发签名构建，包含回环地址的调试网络配置。

验证仅上新素材时，记录手机 APK、Watch APK 和两个 RPK 的 SHA-256。
先验证两套主题，再在官网预览的清单与素材中新增一个 ID。
Android 仪器测试可用 `-e theme <ID> -e count <目录条目数>` 运行下载和分片检查。
Watch 接收测试与 Vela 的编译产物测试可重放手机生成的分片。
