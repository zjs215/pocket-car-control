# pocket-car-control（口袋车控 / 腕上车控）

Android（及未升纯血鸿蒙 NEXT 的 HarmonyOS 2–4）手机应用「**口袋车控**」支持托管读取 **4 个内置品牌**（**吉利银河、吉利汽车、中国版领克、极氪**）及**品牌资源中心 60 个在线品牌适配包**（含 **54 个汽车品牌**与 **6 个两轮车品牌：九号出行、雅迪智行、台铃智能、小牛电动、金箭智行、奔达摩托**）官方桌面小组件的车况与车控能力。**即使没有任何智能手表或手环，仅安装手机端亦可 100% 独立运行**，提供**跨品牌原生座舱**、**多车档案与车库抽屉**、**系统下拉控制中心快捷磁贴**、**米家语音直控**、**OPPO 小布语音试点**、**NFC 碰一碰车控贴纸**、**蓝牙钥匙近场自动控锁**与**纯本地澎湃能量账本 2.0**。搭配穿戴端「**腕上车控**」，支持在 **REDMI Watch 6、REDMI Watch 5 / 5 eSIM**、**小米 Watch S3 / S4 全系 / S5**、**小米手环 8 Pro–11 全系**、**小米 Watch 5 / 6**、**华为 WATCH 3 / 4 系列（鸿蒙 2–4）**、**OPPO / 一加全智能手表**上查看车况并执行控车，同时提供 **vivo / iQOO 蓝河手表**与 **华米 Zepp OS** 试用包；配合「**车控安装助手**」可在手机端一键安装或更新各端应用。

> [!TIP]
> **没有穿戴设备同样完整可用（纯手机独立模式）**
> 无需佩戴或绑定任何手表/手环，仅在手机安装 `pocket-car-control.apk` 即可独立享受：
> - **纯净多车原生座舱**：免点开慢启臃肿的车企官方 App，在一个无广告界面同管四轮汽车与两轮电动车，支持实车抠图与 16 套日夜在线主题；
> - **系统下拉快捷磁贴 & 语音备车**：把车锁、空调、后备箱、车窗通风、寻车加入 Android 下拉控制中心，或用小爱同学 / 米家音箱、小布指令一句话备车；
> - **NFC 碰一碰贴纸、近场蓝牙钥匙 & 本地能量账本**：玄关或车载支架一碰即控、靠近解锁离开落锁，纯本地记录充电/加油账单并支持 CSV 备份。

口袋车控 / 腕上车控由独立开发者维护，为非官方开源辅助工具，与所涉及的各汽车/两轮品牌、小米 / 米家、vivo、Zepp 及 OPPO / 小布无官方或授权关联。车主在手机端授权托管对应品牌官方小组件，通过本地界面识别与点击转交完成控车；实际车况、车控能力与校验策略均由官方 App、车型配置和车辆实时状态决定。

> [!WARNING]
> **使用安全与免责提示**
> - 本项目按 [Apache-2.0](LICENSE)「现状」提供，不包含任何明示或默示担保；因网络/蓝牙延迟、官方卡片改版、误触或状态同步滞后造成的车辆状态差异，请以对应品牌官方 App 显示为准。
> - 开启「允许车控」后，穿戴端、快捷磁贴或语音操作会按各动作的二次确认设置触发已绑定小组件的官方按钮。请务必为手环或手表开启**锁屏密码**，并在非本人佩戴、设备外借或长期不用时及时关闭车控授权。

[项目官网](https://otrong.com/) · [品牌资源中心](https://otrong.com/brands) · [下载中心](https://otrong.com/download) · [更新日志](CHANGELOG.md) · [在线品牌适配说明](brand-packs/README.md) · [兼容性与验证范围](docs/compatibility.md) · [车控安装助手](docs/wear-installer.md) · [开发与构建](docs/development.md) · [参与开发](CONTRIBUTING.md) · [安全反馈](SECURITY.md) · [第三方说明](THIRD_PARTY_NOTICES.md)

项目原创代码和自绘素材采用 [Apache-2.0](LICENSE)。通信 SDK 和主题素材的来源见 [第三方说明](THIRD_PARTY_NOTICES.md)。

## 下载

手机、穿戴和安装助手按下表分别选包。vivo 蓝河已转正发布（`v1.1.2`），Zepp OS 供预发布试用。国内网络推荐优先通过 [夸克网盘全套合集](https://otrong.com/quark?src=github_readme)（手机打开、先保存整包、再下载安装，自动同步更新，保存整包可支持作者持续维护），也可访问 [官网下载页](https://otrong.com/download) 或 [加速分发镜像](https://car.otrong.com/)。

| 设备 | 当前版本 | 安装包（GitHub Release） |
| --- | --- | --- |
| Android / 鸿蒙 2–4 手机（API 28+，**无穿戴亦可独立完整使用**） | `v1.1.2`（254） | [口袋车控 APK](https://github.com/zjs215/pocket-car-control/releases/download/phone-v1.1.2/pocket-car-control.apk) |
| **B 类（普通 RPK 默认）**：**REDMI Watch 6**、**REDMI Watch 5 / 5 eSIM**、小米 Watch S3 / S4 全系（含 Sport / 41mm / eSIM / 15周年）/ S5（41mm & 46mm，待验证，无上限）、小米手环 10 Pro（无上限） | `v1.1.2`（177） | [腕上车控完整版 RPK](https://github.com/zjs215/pocket-car-control/releases/download/wear-v1.1.2/wrist-car-control.rpk) |
| **C 类（Lite RPK 默认）**：小米手环 8 Pro（内置 SPP V1 免解绑直装）、手环 9 Pro、小米手环 9 / 10 / 11 全系（标准 / NFC / 陶瓷 / 全金属 / 陶瓷三彩釉版；B 类卡顿亦可切 Lite） | `v1.1.2`（177） | [腕上车控 Lite RPK](https://github.com/zjs215/pocket-car-control/releases/download/wear-v1.1.2/wrist-car-control-lite.rpk) |
| **A 类（Watch APK）**：小米 Watch 5 / 6、华为 WATCH 3 / 4 系列（鸿蒙 2–4 双框架）、OPPO / 一加全智能手表；2019 老款小米手表不支持 | `v1.1.2`（177） | [Watch APK](https://github.com/zjs215/pocket-car-control/releases/download/wear-v1.1.2/wrist-car-control-watch.apk) |
| Android 车控安装助手（支持在线检查更新与刷入版本静默同步） | `v1.0.2`（103） | [安装助手 APK](https://github.com/zjs215/pocket-car-control/releases/download/installer-v1.0.2/wrist-car-control-installer.apk) |
| vivo 蓝河手表（标准版 / Lite） | `v1.1.2` | [标准版 RPK](https://github.com/zjs215/pocket-car-control/releases/download/vivo-v1.1.2/wrist-car-control-vivo-1.1.2.rpk) · [Lite RPK](https://github.com/zjs215/pocket-car-control/releases/download/vivo-v1.1.2/wrist-car-control-vivo-lite-1.1.2.rpk) |
| Zepp OS 手表（预发布试用） | `v0.2.3` | [Zepp ZAB 包](https://github.com/zjs215/pocket-car-control/releases/download/zepp-v0.2.3/wrist-car-control-zepp-0.2.3.zab) |

[手机端发布说明](https://github.com/zjs215/pocket-car-control/releases/tag/phone-v1.1.2) · [穿戴端发布说明](https://github.com/zjs215/pocket-car-control/releases/tag/wear-v1.1.2) · [安装助手发布说明](https://github.com/zjs215/pocket-car-control/releases/tag/installer-v1.0.2) · [vivo 蓝河发布说明](https://github.com/zjs215/pocket-car-control/releases/tag/vivo-v1.1.2) · [Zepp OS 预发布](https://github.com/zjs215/pocket-car-control/releases/tag/zepp-v0.2.3) · [手机端 SHA-256](https://github.com/zjs215/pocket-car-control/releases/download/phone-v1.1.2/SHA256SUMS.txt)

[车控安装助手](docs/wear-installer.md)会按设备型号区分推荐穿戴包类型与安装方式，支持在线检查最新稳定版并校验 SHA-256，也支持使用内置包离线安装或手动选择本地穿戴包直接安装，并可将最近刷入的穿戴版本静默同步给口袋车控。Vela 新建蓝牙安装连接时会重新配对，Watch 5 可通过无线 ADB 安装。手机端支持从「设置 → 桌面图标」切换六套图标（含紫色两轮与薄荷两轮款式）；Watch 5 支持四套桌面图标；Vela 可选桌面图标变体可按[构建说明](docs/development.md)本地生成。

### 近期已合入功能

- **1.1.2 全端正式发布与手表应用内自更新（#585 / #586 / #591 / #599）**：`phone-v1.1.2`（254）、`wear-v1.1.2`（177）与 `vivo-v1.1.2` 正式发布；新增 Wear OS 手表端双轨自适应 APK 自更新内核、手机端 Wi-Fi 静默预缓存与 SPP 续传一键升表，安装助手支持自动预授自更新权限；修复锁屏靠近漏解锁并新增行程复盘与传输偏好。
- **小米背屏 4 按钮扩容与全形态穿戴表盘渲染（#582 / #583 / #590 / #596 / #601）**：小米背屏扩容至 4 按钮无框美化并新增双摄像头油电百分比霓虹光环；升级小米 Vela、vivo 蓝河、Wear OS 与 Zepp OS 方表/窄矩手环/胶囊跑道屏贴边进度条与高对比读数。
- **新品牌接入与体验优化（#587 / #588 / #589 / #595 / #597 / #598 / #602）**：新增福特派互联（只读）、林肯之道（四键后台直控）、奔达两轮燃油摩托（v1），升级东风风神 v2 与阿维塔 v2（补齐充电口盖识别）；控制中心磁贴按已映射功能动态暴露并修复澎湃无字模式吞点击；手机端展示完整动作名称，统一跨品牌回读刷新四态判定，离线 OCR 启用后停车记忆卡顶栏收敛为紧凑单行。

- **无感钥匙断电防误锁、名称升级与设备兼容性收口（#555 / #556 / #557 / #558 / #563）**：手机端发布 `v1.1.1`（250），将「蓝牙钥匙」统一升级为「无感钥匙」、将「为什么在耗电」改为「耗电统计」；新增熄火断电后车边防误锁、短时步态/门盖复核与按车配置离车补锁；单车车图一致时官方改车名自动校准锚点并优化穿戴端熔断提示；排除 REDMI Watch 4 跨端通信支持并清理专属兼容逻辑。
- **无感栏拆分与多车语音同时在线（#553 / #554）**：将「NFC 碰一碰」与「快捷开关」拆分为独立卡片并支持官方小组件磁贴图标；支持单车语音开关持久化与多车语音同时在线自动切车路由。
- **座舱下拉刷新、离线停车倒计时与功耗优化（#550 / #551）**：座舱 Tab 新增澎湃阻尼下拉交互刷新车况；Watch 与 Vela 支持离线显示停车倒计时，息屏静置按返车证据分档测距并补齐钥匙耗电诊断。
- **Vela XMS 与蓝河会话稳定性修复（#546 / #547 / #548）**：修复 Vela 丢失的 XMS 回调与权限弹窗隔离，增强 vivo 蓝河手表 GATT 订阅恢复、邮箱响应自愈与会话确认。

- **手机端布局瘦身重构与保活提醒入口（#508 / #510 / #511 / #513 / #514 / #517 / #526）**：完成无感三卡、座舱授权面板、停车与最近车控双列、账本首页与三端定制工作台两级分段重构，顶栏保活胶囊改造为统一浅色毛玻璃通知提醒式入口。
- **按需离线停车位 OCR 与穿戴五端离线停车卡（#498 / #499 / #505 / #509 / #516 / #519）**：停车位识别引擎改为可插拔 `.ocrpack` 按需离线加载（手机端 APK 瘦身回约 4 MiB），支持 Watch、Vela 完整版/Lite、vivo 蓝河与 Zepp 五端离线查看停车卡。
- **小米 17 Pro 背屏回归修复与跨端稳定性（#502 / #522 / #524 / #527）**：仅适配背屏机型展示背屏入口并修复小米 17 Pro 背屏车控卡失效回归；修复蓝河手表 20B 降级断链竞态与 GATT 自愈、Vela Lite 车图内存收敛与单车库活跃品牌一致性对齐。
- **反馈快照引导（#503）**：功能识别不全时在车控授权状态旁增加「反馈快照」一键提交引导。

- **底部三栏液态玻璃横滑（#422）**：升级底部三栏 `MiuixNavigationBar` 液态玻璃凸透镜实时 1:1 横滑切页，统一静止/拖动同心全胶囊圆角。
- **座舱 0/4 黄条引导修复（#423）**：未识别就绪槽位（0/4）时，座舱底部黄条改为按状态引导刷新车况或左滑查看官方小组件卡片。
- **熄火断连 10 秒提示（#421）**：为关联车机蓝牙全入口补齐熄火断连 10 秒辅助锁车与慢下车关门提示。
- **锁屏接力与失败归因（#419 / #460）**：优化锁屏下官方小组件主动返回执行失败时的归因提示文案，并落地锁屏接力防重发、去通知跳板、方向级前台策略与严格回读。
- **小米 17/18 Pro 原生背屏车控卡片（#452）**：支持在背屏原生展示车况与车控卡片，并在首页座舱同栏提供第 3 页背屏预览。
- **穿戴 1.0.0 与跨端稳定性（#428 / #451 / #455 / #456 / #458 / #462 / #464）**：修复 Vela 跨 0.x/1.x 握手误拦截、穿戴表盘配置实时同步与单通道续航展示；升级 vivo 蓝河与 vivo 健康双连共存、Zepp 回环绑定自检（#443）；车控安装助手对齐澎湃 MIUIX 双栏液态毛玻璃重构并扩展 OPPO/一加 OTG 底座直装与三星/TicWatch/Pixel Watch 等 Wear OS 安装能力 MVP。
- **蓝牙钥匙、NFC 与账本（#426 / #440 / #442 / #448 / #453 / #457）**：修复 VPN 与熄屏后台下网络抑制失效、近车插枪暂停耗电与 ACL 闪断防抖；分体锁键 NFC 车锁支持按锁态自动切换；用车账本统一澎湃毛玻璃视觉并重绘 23 枚矢量图标。
- **自动清除米家通知（#416）**：语音助手配置与测试新增「自动清除米家通知」开关。
- **诊断探针强化（#414）**：强化意见反馈五大结构化诊断探针、蓝牙/穿戴双黑匣子与分类现象快捷胶囊。

## 安装与首次验证

1. 在 Android（或鸿蒙 2–4）手机上安装手机 APK（或通过安装助手安装）。打开「口袋车控」，点击首页顶栏品牌入口选择内置品牌，或进入「品牌资源中心」一键下载所需在线品牌适配包，随后[绑定对应品牌的官方小组件](#绑定真实车况)。**仅使用手机控车的车友完成此步并开启「允许车控」即可直接使用座舱、下拉快捷磁贴、语音、NFC 贴纸与能量账本，无需执行下方穿戴步骤。**
2. 需要搭配穿戴端时，先将手表/手环与手机配对，再按型号使用[车控安装助手](docs/wear-installer.md)刷入：
   - **小米手环与小米 / REDMI（红米）Vela 手表**：手机与 Vela 通信要求同包名（`com.otrong.carcontrol.phone`）、同签名。REDMI Watch 5（含 eSIM）/ 6、小米 Watch S3–S5 与手环 10 Pro 使用完整版 RPK，手环 8 Pro–11 其余型号使用 Lite RPK（其中手环 8 Pro 由车控安装助手原生内置 SPP V1 免解绑直装，无需 AstroBox；REDMI Watch 4 因官方小米运动健康未开放第三方应用跨端通信节点暂不支持，REDMI 手环 1–3 及带 Active / Lite / 青春版后缀的入门款无快应用引擎不支持表端）。[小米设备通信文档](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html) · [小米真机安装说明](https://iot.mi.com/vela/quickapp/zh/guide/other/faq.html) · [AstroBox RPK 安装说明](https://astrobox.usea.quest/docs/quick-app-installation.html)
   - **小米 Watch 5 / 6 · 华为 WATCH 3 / 4（鸿蒙 2–4）· OPPO / 一加圆表**：开启手表开发者选项与无线调试，通过安装助手无线 ADB 安装（小米 Watch 5 / 6 走 6 位配对码，华为 WATCH 3 / 4 走 `5555` 端口免配对码直连）或手动侧载 Watch APK，日常经系统经典蓝牙 SPP 直连伴侣 App。
   - **vivo 蓝河 / Zepp OS**：目前提供预发布试用包，可从上方对应 Release 下载侧载验证。
3. 在手机首页「穿戴设备」卡片点击「启动通信」，授予「附近设备」权限，再在穿戴端打开腕上车控。手机会自动探测识别小米运动健康（Vela）或 Watch 蓝牙直连；首次使用 Vela 时按提示完成「授权小米设备通信」。
4. 在手环或手表打开「腕上车控」，核对续航、电量/油量与更新时间。点击更新时间可触发刷新（穿戴刷新超时会自动回退展示手机端最近有效缓存），双屏车控页也支持上拉松手刷新。全平台穿戴端支持首次配置引导、圆表车控页字号缩放与标题防截断。

连接遇到问题时，打开手机「穿戴设备 → 设备与连接」查看提示。从提示按钮进入设置，返回后可查看[复查结果和车况回复进度](docs/compatibility.md#穿戴连接复查)。

## 多品牌适配与品牌资源中心

同一个手机伴侣与穿戴包共支持 **4 个内置品牌** 与 **60 个在线品牌适配包**（合计 **64 个品牌**，含 54 个汽车与 6 个两轮车品牌）。点击手机首页顶栏即可进入全屏主题化的品牌选择与品牌资源中心页面，支持**按车企归类、多维实时搜索**、分类筛选胶囊与能力标签展开。

支持**多车档案管理与「我的车库」澎湃毛玻璃底部抽屉**：点选即可快速切换车辆，按车辆/品牌维度独立快照保留并隔离配置（包括小组件绑定、蓝牙钥匙配对与地点时段方案、二次确认策略、车辆名称、快捷开关及充电暂停/Wi-Fi 抑制偏好），提供**三档防串车保护**与两轮电动车 Schema/UI 适配。切换后默认进入未启用（disarmed）状态，暂停原品牌后台钥匙监测与语音直控；切回后自动恢复已存配置，由车主核对小组件后手动重新开启「允许车控」或蓝牙监测，避免切换即误触控车。

### 内置品牌（开箱即用）

- **吉利银河**（`com.geelygalaxy.customer`，适配 1.59.0 4×2 中号卡）：支持 4 个动态功能槽，自动识别**车锁、空调、车窗微开、后备箱、寻车、车窗全开、极速升温、极速降温、净化、除霜、哨兵模式**，并支持蓝牙钥匙近场自动解闭锁；详见 [腕上车况与车控实现方案](docs/galaxy-app-1.59.0-widget-integration.md)。
- **吉利汽车**（`com.geely.consumer`，适配 3.58.0 4×2 中号卡）：同步总续航、油电百分比、状态提示与更新时间；四槽识别**车锁、空调、寻车、车窗通风**（通风方向待确认时不可执行），语音命名空间 `GEELY_V1`；详见 [吉利汽车 3.58.0 调研](docs/geely-auto-3.58.0-integration-review.md)。
- **中国版领克**（`com.lynkco.customer`，适配 4.2.9 / 4.3.0 中型卡）：3 个可配置槽位，按控件描述或图标轮廓自动识别**车锁、车窗、后备箱、寻车、发动机、天窗、快速升温、快速降温、充电口**，支持蓝牙钥匙自动控锁及派发后 10 秒内同卡匹配确认弹窗自动提交，语音命名空间 `LYNKCO_V1`；详见 [领克语音](docs/lynkco/voice.md)、[领克调研评审](docs/lynk-integration-review.md) 与 [领克适配说明](docs/lynkco/compatibility.md)。
- **极氪**（`com.zeekrlife.mobile`，适配 5.1.0 大号卡）：同步总续航、油电分项续航、电量百分比、充电提示与更新时间；自动识别**车锁、空调、寻车**及部分**后备箱**图标，语音命名空间 `ZEEKR_V1`。

### 在线品牌适配包（品牌资源中心，试用）

手机端可从应用内「品牌资源中心」或 [官网品牌中心](https://otrong.com/brands) 一键下载导入签名适配包（亦支持导入本地 `.brandpack` 文件）。所有在线适配包均经过 **ECDSA P-256 签名校验**、**规则与图标 SHA-256 摘要校验**以及**官方 App 包名与厂商签名证书 SHA-256 校验**，不硬性锁死官方 App 版本号；绑定后与内置品牌一致，直接在手机首页卡片区实时挂载展示官方小组件视图，同步车型渲染图至穿戴端（增程与插混车型在缺少官方总续航字段时自动跨端合成纯电+燃油综合续航），所有外置品牌车控均需确认并在执行前触发官方刷新核对。各品牌详细布局约束与验证边界见 [在线品牌适配说明](brand-packs/README.md)。

| 品牌 | 适配包版本 | 官方 App 包名与目标小组件 | 车况与车控能力摘要 | 语音命名空间 |
| --- | --- | --- | --- | --- |
| **理想汽车** | `v3` | `com.chehejia.oc.m01`（`SimpleWidgetProvider` 4×2 中号组件） | 纯电/燃油续航、电量、充电状态；车锁、空调、车窗、寻车、后备箱等，兼容官方 3 秒内「再次点击」确认 | `LIXIANG_EXTERNAL` |
| **深蓝汽车** | `v4` | `deepal.com.cn.app`（`CarAppWidgetMedium` 4×2 中号车主组件） | 纯电/增程续航、电量；四槽识别车锁、空调、后备箱、寻车（含纯闪灯）、切换车窗、哨兵模式 | `DEEPAL_EXTERNAL` |
| **长安引力域** | `v4` | `com.changan.uni`（`CarWidget4x2`） | 后台静默直控（v4 恢复，无需跳前台；请在系统设置允许自启动与无限制省电）；纯油/插混/纯电续航与油电进度条、点号时间；闭锁、解锁、空调、寻车/鸣笛 | `CHANGAN_EXTERNAL` |
| **长城汽车** | `v2` | `com.gwm.fusion`（`MiddleAppWidgetProvider` 4×2，含哈弗/魏牌/坦克/欧拉/长城炮） | 插混/纯电/纯油/双油箱车况；闭锁、解锁、空调、切换车窗（跳过未学习防夹）、寻车、尾门 | `GWM_EXTERNAL` |
| **蔚来** | `v2` | `cn.com.weilaihui3`（`AppWidgetProviderA` 4×2） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；纯电续航、电量、中英文与相对时间；双槽矢量轮廓识别车锁、空调、尾门、车窗、寻车、一键除雪 | `NIO_EXTERNAL` |
| **乐道** | `v1` | `com.nio.alps`（`RbAppWidgetProvider2x4` 4×2） | 纯电续航、电量、双行状态与相对时间；双槽矢量轮廓识别车锁、空调、后备箱、车窗、寻车、车辆守卫（哨兵） | `ONVO_EXTERNAL` |
| **零跑** | `v2` | `com.dahua.leapmotor`（`AlphaWidgetProvider` 4×2 车主大组件） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；纯电/增程双续航、三态油电条、相对时间；独立解锁、独立闭锁、空调、后备箱 | `LEAPMOTOR_EXTERNAL` |
| **岚图** | `v1` | `com.voyah.fassistant`（`BigCarWidgetProviderNewStyle` 新版 4×2） | 综合与纯电/插混续航、电量、多通道时间；车锁、车窗、寻车及可选空调（跳过扫一扫入口） | `VOYAH_EXTERNAL` |
| **比亚迪** | `v2` | `com.byd.aeri.caranywhere`（标准 4×2 `WidgetProvider`） | 纯电与 DM 混动综合续航、电量/油量、充电剩余提示；深浅色兼容解锁、闭锁、空调、一键熄火、后备箱、关窗、寻车（远程启动由开启空调联动） | `BYD_EXTERNAL` |
| **奇瑞汽车** | `v2` | `com.digitalmall.chery`（4×2 `MyWidgetProviderM`，兼容标准与 MIUI 布局） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；C-DM 混动/纯电/燃油续航、油电百分比与状态提示；车锁、空调、发动机、后备箱、车窗、天窗、寻车 | `CHERY_EXTERNAL` |
| **阿维塔** | `v2` | `com.avatar.buyer.client`（4×2 `CarWidgetProvider`） | 纯电/增程综合及分项续航、电量、哨兵与状态提示；车锁、空调、车窗、后备箱、前备厢、寻车 | `AVATR_EXTERNAL` |
| **小鹏汽车** | `v1` | `com.xiaopeng.mycarinfo`（新版 4×2 `WidgetProviderWideV2`，兼容标准/浅色/深色） | 纯电与超级增程续航、电量；车锁、空调、极速降温、极速升温、智能除味、车窗、后备箱、哨兵模式、寻车 | `XPENG_EXTERNAL` |
| **MG** | `v1` | `com.saicmotor.mg`（4×2 `MiddleAppWidget`） | 综合续航、电量与油量双百分比；车锁、空调、后备箱、车窗、方向盘加热、寻车（自动隔离灰态不可用图标） | `MG_EXTERNAL` |
| **小米汽车** | `v1` | `com.mi.car.mobile`（4×2 `HomeWidgetMiddleProvider`，兼容标准与小米系统布局） | 续航公里/电量百分比双模式及增程分项续航；车锁、空调、后备箱、前备厢、除霜、哨兵模式、车窗通风、车窗、寻车 | `XIAOMI_EXTERNAL` |
| **长安启源** | `v1` | `com.changan.oushangCos1`（4×2 `CarMediumWidgetProvider`） | 纯电与插混/增程综合及油电分项续航、电量条、告警状态；车锁、空调、寻车、车窗、后备箱、天窗、除霜除雾、空气净化、极速降温、极速升温、哨塔模式 | `QIYUAN_EXTERNAL` |
| **沃尔沃** | `v1` | `cn.volvo.vcc`（4×2 `CarAppWidgetMediumSizeProvider`） | 油电双续航与双百分比、车辆位置、更新时间；闭锁、解锁、发动机、空调、空气净化、车辆位置 | `VOLVO_EXTERNAL` |
| **荣威** | `v2` | `com.saicmotor.tocapp`（4×2 `MiddleAppWidget`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；综合续航、电量与油量双百分比、车辆名称与更新时间；车锁、空调、后备箱、车窗、方向盘加热、寻车 | `ROEWE_EXTERNAL` |
| **萤火虫** | `v1` | `com.nio.fy`（4×2 `RbAppWidgetProvider2x4`） | 纯电续航、电量百分比、车名与分钟精度时间；车锁、空调、后备箱、车窗、寻车、车辆守卫 | `FIREFLY_EXTERNAL` |
| **智己汽车** | `v1` | `com.immotors.lapp`（5×2 `AppWidgetNormal`） | 纯电续航、电量百分比、车辆昵称、维护状态与更新时间；车锁、空调、寻车鸣笛 | `ZHIJI_EXTERNAL` |
| **红旗** | `v1` | `com.sunao.qm.qm_android`（4×2 `VehStateAppWidget4x2Provider`） | 保持红旗智联后台运行可后台直控；奇淼体位图总续航与油电续航、双进度条、更新时间；兼容 2.0/1.0/E-QM5 共 10 项车控（车锁、空调、发动机、车窗、后备箱、天窗、充电口盖、哨兵模式、授权驾驶、寻车） | `HONGQI_EXTERNAL` |
| **iCAR** | `v1` | `com.chery.icar`（4×2 `MyWidgetProviderM`，兼容 4×4 `my_widget_layout_l`） | 纯电与增程总续航、油电百分比与进度条、告警提示、更新时间及车型图；兼容深浅五色背景轮廓识别车锁、空调、后备箱、车窗、天窗、发动机、快速降温、快速升温、除霜、寻车 10 项车控 | `ICAR_EXTERNAL` |
| **东风奕派** | `v1` | `com.dfmc.dfpv.sapp`（4×2 `MiddleWidget`） | 常态续航、充电中状态与电量百分比、更新时间及车型图（保留瞬态指令提示不丢车况）；车锁、后备箱、空调、车窗、遮阳帘、远程启动、寻车 7 项车控（DF 平台后台直控，华为乾崑 DH 车型可按需开启跳转执行） | `YIPAI_EXTERNAL` |
| **极狐** | `v2` | `com.bjev.arcfox`（4×2 `RemoteControlWidgetProvider`） | 车名、电量与续航合并文案、宿主观测时间同步、反馈状态与车型图；槽位文字标签识别车锁、空调、车窗、寻车 4 项车控，支持卡内二次确认遮罩标题校验与自动确认 | `ARCFOX_EXTERNAL` |
| **广汽埃安** | `v1` | `com.gacne.www`（4×2 `MiddleAppWidget`，兼容 4×4 `normal_app_widget`） | 纯电续航、电量百分比与进度条、更新时间刷新胶囊及 4×4 车型图；`GridView` 集合槽位支持车锁、空调、车窗、透气模式、后备箱、天窗、远程启动、一键备车、杀毒净化、寻车 10 项后台车控 | `AION_EXTERNAL` |
| **广汽传祺** | `v2` | `com.cloudy.component`（4×2 `SecondWidget`，兼容 4×4 `widget_first`） | 续航里程、更新时间、实车图片（`iv_car_img`）及 4×4 停车位置回读；四槽支持独立解锁、独立上锁、空调（制冷/制热/关空调）、发动机、后备箱、车窗、寻车（鸣笛/闪灯） 7 项后台车控与通用蓝牙钥匙 | `TRUMPCHI_EXTERNAL` |
| **上汽大众** | `v1` | `com.svw.sc.mos`（4×2 `AppWidgetProvider2x4`，兼容 `mos_layout_widget2x4_new`） | 覆盖 F 系/纯电/插混/燃油/非 MOS 五类车况面板、实车图片与更新时间同步；三套按钮布局自动识别车锁、空调、发动机、寻车 4 项后台车控与通用蓝牙钥匙（安全排除遥控泊车与跳页入口） | `SVW_EXTERNAL` |
| **极越汽车** | `v4` | `com.jiduauto.app`（4×2 `VehicleWidgetTwoAndFour`） | 纯电续航、可见电量进度、车型图（`iv_car`）与更新时间；车锁、尾门、鸣笛寻车、充电口盖、车窗透气（穿戴端 0.6.8 支持五项） | `JIYUE_EXTERNAL` |
| **五菱汽车** | `v1` | `com.cloudy.linglingbang`（4×2 `CarWidgetControl4x2`，兼容 4×5 纯电/插混/燃油组件） | 需跳官方 App 执行（手机解锁态配合语音/快捷磁贴可用）；纯电/混动/燃油电量或油量百分比、分项续航、4×5 车型图与更新时间；槽位文案与图标双模识别车锁、空调、后备箱、车窗、天窗、远程启动、热车、清凉模式、双闪鸣笛 9 项车控 | `WULING_EXTERNAL` |
| **捷途汽车** | `v2` | `com.jetour.traveller`（4×2 `MyWidgetProviderM`，兼容 4×4） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；燃油与山海混动/纯电总续航、油电双续航与双百分比、实车图片与更新时间；车锁、空调、发动机、车窗、天窗、寻车 | `JETOUR_EXTERNAL` |
| **梅赛德斯-奔驰** | `v2` | `com.daimler.ris.mercedesme.cn.android`（`MBLargeAppWidget`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持续航、电量/油量百分比、充电剩余时间与实车图同步，支持车锁、空调预调温、辅助加热、发动机、车窗、天窗、寻车七项车控、语音与快捷磁贴。 | `MERCEDES_EXTERNAL` |
| **别克** | `v2` | `com.buick`（`MyWidgetProvider`） | 支持总续航、电量/燃油车况、位置状态、实车图与更新时间同步，支持独立上锁、独立解锁、远程启动、空调、寻车五项后台车控、语音、快捷磁贴与通用蓝牙钥匙。 | `BUICK_EXTERNAL` |
| **星途汽车** | `v1` | `com.chery.exeed`（`MyWidgetProviderM`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持总续航、油电百分比与进度条、告警、车型图与更新时间同步，支持车锁、空调、发动机、后备箱、车窗、天窗、除霜、空气净化、哨兵与寻车十项车控、语音与快捷磁贴。 | `EXEED_EXTERNAL` |
| **东风日产** | `v1` | `com.szlanyou.nissaniov`（`QuickControlWidget1`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持纯电、插混与燃油续航、电量百分比、告警、实车图与更新时间同步，支持车锁、空调、发动机、车窗、哨兵模式、寻车六项车控、语音与快捷磁贴。 | `NISSAN_EXTERNAL` |
| **哪吒汽车** | `v1` | `com.hezhong.nezha`（`CarConditionAppWidgetProvider`） | 支持总续航、纯电/增程油电进度条、实车图与更新时间同步，支持车门、空调、尾门与寻车四项车控、语音与快捷磁贴。 | `NETA_EXTERNAL` |
| **奇瑞QQ** | `v1` | `com.chery.app.qq`（`WidgetProviderM`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持总续航、油电百分比与进度条、充电状态、告警、车型图与更新时间同步，支持车锁、空调、后备箱、尾门、前备箱、车窗与寻车六项车控、语音与快捷磁贴。 | `CHERYQQ_EXTERNAL` |
| **赛力斯蓝电** | `v1` | `intl.seres.app.blue_e`（`VehicleMediumWidgetProvider`） | 支持总续航、纯电/燃油文本、行驶状态、实车图与更新时间同步，支持空调、车锁、车窗、闪灯与闪灯鸣笛五项车控、语音与快捷磁贴。 | `LANDIAN_EXTERNAL` |
| **丰云行** | `v2` | `com.yongyou`（`LaunchWidget4x2`） | 支持车型名、续航里程、实车图与更新时间同步，支持四槽位自定义按钮识别（车锁、远程空调、后备箱与寻车；单图标锁态方向待真机快照核对）、语音与快捷磁贴。 | `FENGYUNXING_EXTERNAL` |
| **一汽大众** | `v2` | `com.timanetworks.android.faw.vw.aftermarket.release`（`CarWidget2x4Provider`） | 覆盖 MDK 与 MOS CEA 多套布局，支持续航、油电进度条、充电状态同步，支持开锁/上锁、空调、尾箱、通风与闪灯鸣笛。 | `FAWVW_EXTERNAL` |
| **北京越野** | `v1` | `cn.com.beijingauto.offroad`（`BJCarWidgetProvider`） | 支持续航里程、车辆名称与秒级更新时间同步，支持独立开锁、独立落锁、空调开关与寻车四项车控、语音、快捷磁贴与通用蓝牙钥匙。 | `BAIC_EXTERNAL` |
| **东风风行** | `v1` | `com.dflq.aifx`（`CarWidget4x2`） | 支持车系名、续航里程、纯电/增程油电百分比与进度条、实车图及更新时间同步，支持车锁、后备箱、空调与寻车四项后台车控、语音与快捷磁贴。 | `FORTHING_EXTERNAL` |
| **奔腾** | `v2` | `com.qm.dms.mobile.jtclub`（`VehState4x2WidgetProvider`） | 支持车名、续航、电量/油量、实车图与时间同步，支持车锁、空调、制冷/升温、发动机、尾门、通风、天窗与寻车及蓝牙钥匙。 | `BESTUNE_EXTERNAL` |
| **华为乾崑** | `v1` | `com.yinwang.qiankunapp`（`VehicleWidgetProvider4x4`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持车名、综合续航、油电百分比与进度条、行车状态、实车图及更新时间同步，支持车锁、空调、车窗/尾门与闪灯鸣笛寻车。 | `QIANKUN_EXTERNAL` |
| **九号出行** | `v2` | `cn.ninebot.ninebot`（`MiddleDeviceAppWidget`） | **两轮电动车**；支持车辆名、电量百分比与进度条、预估续航、锁态、车辆图与刷新同步，支持车锁、开座桶与寻车后台车控。 | `NINEBOT_EXTERNAL` |
| **雅迪智行** | `v1` | `com.yadea.smartmoto`（`VehicleAppWidgetProvider`） | **两轮电动车**；支持电量百分比与进度条、锁态、车辆图及分钟级刷新同步，支持电源启停、车锁解闭与寻车后台车控。 | `YADEA_EXTERNAL` |
| **宝骏汽车+** | `v1` | `com.sgmw.baojunplus`（`CarWidgetControl4x2`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持纯电与插混电量、续航、车型图及更新时间同步，支持车锁、空调、后备箱、车窗、天窗、远程启动、热车、清凉与双闪鸣笛九项车控。 | `BAOJUN_EXTERNAL` |
| **智导互联** | `v2` | `com.honda.vspAppAndroid`（`MiddleAppWidget`） | 支持车名、续航里程、油电百分比与进度条、锁态、实车图及更新时间回读，支持 GridView 四槽空调开/关与闪灯/鸣笛寻车后台车控。 | `HONDACONNECT_EXTERNAL` |
| **台铃智能** | `v1` | `com.tailg.run.intelligence`（`MulAppWidgetProvider2`） | **两轮电动车 · 需跳官方App确认弹窗执行**；支持车辆名、电量百分比、预估续航、设防状态与刷新同步，支持电源启停、车锁设防解防与寻车。 | `TAILG_EXTERNAL` |
| **小牛电动** | `v1` | `com.niu.cloud`（`AppWidgetInfoLargeComm`） | **两轮电动车 · 需跳官方App执行**；支持车辆昵称、电量百分比、预估续航、实车图与更新时间同步，支持双向车锁、电源启停、开座桶与寻车。 | `NIU_EXTERNAL` |
| **现代 Bluelink** | `v1` | `com.ubivelox.bluelink_c`（`WidgetProvider`） | 支持车名、综合/插混续航、油电百分比、充电剩余时间与更新时间同步，支持独立解锁、独立上锁、空调、电池调节/升温、引擎、前后备厢、车窗/通风、天窗、充电口与闪灯鸣笛后台车控及蓝牙钥匙。 | `BLUELINK_EXTERNAL` |
| **起亚 Kia Connect** | `v1` | `com.ubivelox.uvo_c`（`WidgetProvider`） | 支持车名、综合/插混续航、油电百分比、充电剩余时间与更新时间同步，支持独立解锁、独立上锁、空调、电池调节/升温、引擎、前后备厢、车窗/通风、天窗、充电口与闪灯鸣笛后台车控及蓝牙钥匙。 | `KIA_EXTERNAL` |
| **长安马自达** | `v1` | `com.cma.yuemaxk`（`NewAppWidgetMedium`） | 支持悦马星空新能源车系（EZ-6 / EZ-60 纯电与增程）车名、综合/纯电/燃油续航、实车图与更新时间同步，支持车锁、空调、后备箱、车窗留缝、一键备车与寻车后台车控及蓝牙钥匙。 | `MAZDA_EXTERNAL` |
| **金箭智行** | `v1` | `com.jinjiankjjt.jjzx`（`AppWidget4x2Receiver`） | **两轮电动车（待真车验证）**；支持车名、电量百分比、连接/锁态与车辆图同步，支持电源、车锁、寻车与开座桶后台车控。 | `JINJIAN_EXTERNAL` |
| **安吉星** | `v1` | `com.shanghaionstar`（4×2 `R2L4AppWidget`，兼容 4×4） | **待真车验证**；支持综合续航、电量/油量与更新时间同步，支持上锁、解锁、寻车、远程启动、后备箱、车窗与天窗控车。 | `ONSTAR_EXTERNAL` |
| **大众安徽** | `v1` | `com.dssomobile.oneApp`（5×5 `OneAppWidgetBigProvider`，兼容 5×3） | **待真车验证**；纯车控卡片（宿主观测时间），支持车名、实车图与车锁、寻车、空调三项后台车控。 | `VWANHUI_EXTERNAL` |
| **启辰** | `v1` | `com.szlanyou.iov`（4×2 `ShortcutWidget1`） | **需跳官方App（手机解锁态配合语音/快捷磁贴可用）**；支持纯电、插混与燃油续航、电量/油量百分比、异常提醒、实车图与更新时间同步，支持车锁、空调、车窗、寻车、启动授权五项车控。 | `VENUCIA_EXTERNAL` |
| **飞凡汽车** | `v1` | `com.saicmotor.r`（`VehicleMediumLauncherWidget`） | 只读车况（从荣威拆分独立注册）；支持续航里程、电量百分比与进度条、实车图及更新时间同步。 | `FEIFAN_EXTERNAL` |
| **东风风神** | `v2` | `com.dfcyc.app.dffs`（4×2 `MiddleWidget`） | 支持续航、充电状态与电量、实车图及更新时间同步，支持车锁、后备箱、空调、降温、升温、除霜、车窗、天窗/遮阳帘、远程启动、哨兵与寻车十一项后台车控（v2 补齐四槽标签声明与无续航控制态兜底）。 | `FENGSHEN_EXTERNAL` |
| **福特派互联** | `v1` | `com.ford.fordpasscn`（4×2 `MiddleHomeWidgetProvider`） | 只读车况；支持续航里程、电量/油量进度条、车型图与更新时间同步，未登录与未激活态自动拦截。 | `FORD_EXTERNAL` |
| **林肯之道** | `v1` | `com.lincoln.lincolnwaycn`（4×2 `MiddleHomeWidgetProvider`） | 后台直控不跳前台；支持续航、电量/油量、锁车状态、车型图与刷新时间回读，支持启动/熄火、解锁、上锁、寻车四项车控及米家语音与无感钥匙。 | `LINCOLN_EXTERNAL` |
| **奔达** | `v1` | `com.benda.motor`（4×2 `BendaCarWidget4x2Provider`） | **两轮燃油摩托 · 需跳官方App执行**；支持油量百分比与进度条、实车图及刷新时间回读（剔除街道定位地址防隐私外露），支持车辆开关机单键远控。 | `BENDA_EXTERNAL` |

> [!NOTE]
> 静态分析、单元测试与构建校验通过不代表全部车型、年款及官方固件在真机环境均已实测验证；在线适配包统一标注为「试用」，实际车况回读与控车表现以登录官方账号后的真机卡片及实车安全环境测试为准。

[Android 小组件托管文档](https://developer.android.com/develop/ui/views/appwidgets/host) · [银河中号卡片的社区接入记录](https://github.com/yangyongyongyong/GeelyPassiveKey/blob/main/docs/79_official_widget_fallback.md)

## 绑定真实车况

1. 登录对应品牌的官方 App 并确认已绑定车辆。在「口袋车控」首页点击添加对应品牌的官方小组件（绝大多数品牌为 **4×2 中号/车控小组件**，极氪为大号小组件），完成 Android 小组件绑定授权。覆盖升级时会直接沿用已有卡片。
2. 在官方小组件配置页选中目标车辆与所需车控按钮，保存后返回「口袋车控」，点击卡片更新时间区域或刷新图标刷新车况。在**华为鸿蒙 4.x 与卓易通**环境下，应用已补齐相应权限入口与小组件兼容引导。
3. 首页卡片实时展示官方小组件并提取总续航、纯电续航（或电量百分比）、燃油续航（或油量百分比）、驻车/充电状态、车型渲染图和更新时间同步至穿戴端。银河与领克卡片上的未知按钮可在手机预览区点按手动标记。
4. 核对车况和按钮无误后，在「车控授权」中开启「允许车控」。当米家语音、小布语音或官方车控存在待处理的确认请求时，手机首页顶部会显示**待确认横幅**，点击即可直接进入确认页。
5. 在「车控授权 → 二次确认设置」中可按品牌和动作分别配置「穿戴确认」与「米家确认」（内置品牌默认穿戴端需二次确认；外置品牌默认穿戴与米家语音均需确认以防误触，可按动作独立关闭）。在「设置 → 车辆名称」中可自定义最多 10 个字符的座驾名称并同步到穿戴端。

## 快捷开关、控制中心磁贴与语音车控

### 首页快捷开关与系统控制中心磁贴

- 手机首页可展示当前品牌已识别的车控快捷开关，直接复用官方小组件实时按钮图标，并已修复锁屏接力 `PendingIntent` 创建异常与广播型小组件前台拉起误抑制问题。
- 支持将常用车控动作（如车锁、空调、后备箱、寻车、车窗、除霜、哨兵等）添加到 **Android 系统下拉控制中心快捷磁贴（Quick Settings Tiles）**：磁贴图标按官方组件图标可见区域自适应放大，点击时自动校验车控授权、实时操作方向与二次确认策略。

### 米家语音直控

1. 在手机首页「语音助手」点击「通知使用权」，为「口袋车控」开启通知监听权限，再打开米家语音开关，确认显示「监听已连接」。
2. 进入「语音助手 → 配置与测试 → 复制米家指令码」（页面会按当前品牌实时标注小组件已配置与未配置的动作），先复制 `TEST` 指令码，在米家 App「智能 → ＋ → 手动控制」添加「发送手机通知」，粘贴指令码并命名为「车控测试」。
3. 依次通过「米家手动测试」「手机按键锁屏测试」和「穿戴小爱锁屏测试」验证通知链路正常后，开启「允许车控」，按需为当前品牌支持的动作创建米家手动场景。

各品牌米家指令均采用 `<命名空间>:<动作>` 格式，可在应用内一键复制：
- **内置品牌**：吉利银河 `GALAXY_V1`（兼容旧 `GARAGE_V1`，支持 `TEST`、`LOCK_TOGGLE`、`LOCK`、`UNLOCK`、`CLIMATE`、`WINDOW_TOGGLE`、`WINDOW_VENT`、`WINDOW_OPEN`、`WINDOW_CLOSE`、`TRUNK`、`FIND`、`HEAT`、`COOL`、`PURIFY`、`DEFROST`、`SENTRY`）、吉利汽车 `GEELY_V1`、领克 `LYNKCO_V1`（详见[领克语音](docs/lynkco/voice.md)）、极氪 `ZEEKR_V1`。
- **在线品牌**：使用上表对应的 `*_EXTERNAL` 命名空间（如 `GWM_EXTERNAL:LOCK`、`NIO_EXTERNAL:CLIMATE`、`BYD_EXTERNAL:UNLOCK` 等），外置品牌指令触发后通过手机确认执行。

### OPPO 小布语音试点

在 ColorOS 设备安装「小布指令」后，可在「语音助手 → 小布语音试点」复制 `<当前品牌命名空间>:TEST` 或 `<当前品牌命名空间>:OPEN_CONFIRMATION` 指令码配置小布手机通知动作，通过语音快速测试通知连通性或直接唤起手机车控操作确认面板。

[米家通知来源包名](https://app.mi.com/details?id=com.xiaomi.smarthome) · [Android 通知监听](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

## 主题、图标与手环布局

- **澎湃毛玻璃与三栏横滑**：手机端采用高透折射悬浮毛玻璃质感并支持三栏跟手左右滑动切换，设置页「关于」栏目将协议与隐私声明整合为胶囊切换抽屉并适配日间模式。
- **内置与在线主题**：提供「经典」「蓝天与星空」「山脊营地」「城市天际线」「海岸灯塔」「雪山映湖」6 套内置场景，并支持浏览下载[在线主题](https://otrong.com/themes)（预览日/夜景后应用，穿戴主题支持断点续传与失败重试）。手机主题与穿戴主题可独立设置自定义时段、固定日/夜或跟随系统深浅色。
- **多套桌面图标**：手机端可在应用内切换「紫色软胶（默认）」「黑白几何」「红色复古」「钴蓝折角」以及新增的「**紫色两轮**」「**薄荷两轮**」共六套图标；Watch 5 支持四套桌面图标；Vela 可按[构建说明](docs/development.md)生成同包名、同签名的图标变体 RPK。
- **单双屏与圆表适配**：支持方屏、跑道屏与圆形表盘（含 Watch 5、Vela 圆表及 Watch S4 Lite 圆屏单页/双页布局），圆表车控页放大基础字号并提供腕上字号缩放选择。双屏首页展示总续航、油电进度与车辆状态，第二屏展示车控；单屏同页展示车况与车控，点击车况区可切换总续航与油电分项。Lite 版的单双屏布局、震动与息屏自动退出时长统一由手机端同步管理。

## 蓝牙钥匙

支持绑定官方已连接的本车低功耗蓝牙（BLE）车机（含银河/领克专属方案及适配品牌的通用蓝牙钥匙），实现**靠近自动解锁**与**离开自动上锁**。停止监测或切换品牌均会保留钥匙档案与方案设置。

- **双模融合探测与无感换址恢复**：支持 BLE 广播与连接态联合测距、加密停播 BLE 数字钥匙绑定准入、**三档探测灵敏度分层**与断连残余广播分流、车机随机地址（RPA MAC）轮换后台无感识别、断线后按名称/厂商特征唤醒官方钥匙（可选开关），以及银河官方常驻钥匙通知独立「解锁」按钮 `0 ms` 本地直解优先与小组件并行预刷新兜底。
- **按地点和时段设置自动车锁方案**：可编辑默认方案或添加家里、公司等约 1.5 公里粗略地理围栏方案，独立配置靠近解锁（`−90 至 −55 dBm`）与离开上锁（`−100 至 −80 dBm`，同开时上锁至少比解锁弱 `5 dB`）、多跨天时段及息屏接近传感器「**口袋补偿**」。仅开启时段解锁且关闭默认方案时，非生效时段自动暂停扫描以节省电量。
- **常驻车锁通知、实况通知与洗车模式**：使用常驻蓝牙车锁通知替代悬浮窗，在支持的系统（如 Android 16+ 实况通知 / 近距离灵动岛）实时展示测距状态并提供快捷控锁与**洗车模式**入口；开启洗车模式（可设定时长或手动恢复）期间自动暂停解闭锁，洗车结束后待确认远离再恢复靠近解锁。
- **插枪暂停与 Wi-Fi / 弱网抑制**：支持车辆插枪充电期间自动暂停自动车锁方案；支持勾选多个指定 Wi-Fi（或手动补充 SSID）、开启蓝牙钥匙智能互斥，以及调整 `−85 至 −65 dBm` 弱网抑制门槛（首页与运行日志均提供弱网快捷切换入口跳转系统 Wi-Fi 面板）。

协议与状态机设计详见 [蓝牙近场模块设计](docs/architecture/ble-proximity-module-design-20261129.md)。

## 用车账本

手机端内置本地「**澎湃能量账本 2.0**」，支持记录**加油、充电、洗车**等日常用车支出（含加油升数、充电度数、里程与备注），提供充电置顶与双色调图标，按周期统计费用构成，并支持通过「设置 → 账本管理」一键**导出或导入标准 CSV 文件**进行本地备份与迁移，账本数据仅保存在用户本机。

## 首页功能展示、后台运行与运行日志

- **首页功能展示**：可在「设置 → 首页功能展示」独立勾选或隐藏蓝牙钥匙、语音助手、穿戴设备、用车账本和运行日志卡片，显示开关与后台功能运行状态互不影响。
- **后台运行与功耗优化**：「设置 → 后台运行」支持「从最近任务中隐藏」开关、一键跳转 Android 电池优化「无限制 / 不优化」设置并实时回读状态，以及各厂商后台锁定任务引导；后台待机耗电已完成专项收敛（Vela 活跃窗口、XiaomiLink 稳态零轮询、蓝牙钥匙远车低功耗退避与蓝河息屏硬件过滤）。[Android 电池优化](https://developer.android.com/training/monitoring-device-state/doze-standby)
- **手机端运行日志**：页面底部「运行日志」（按 5 秒窗口合并写入并保持滚动位置，持久化保存最近 40 条，Watch 端同样持久化关键连接诊断）集中记录连接变化、通知接收、车控授权、刷新回执与异常提示，支持一键复制脱敏诊断信息或清空。

## 本地构建

需要 Windows、JDK 17 或 21、Android SDK Platform 36（含 Build Tools 36.0.0）、Node.js 22 与 npm，以及 OpenSSL（可用 Git for Windows 自带版本）。配置好 `ANDROID_HOME` 或 Android Studio SDK 路径后，在仓库根目录运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1
```

需要同时生成三套可选桌面图标的 Vela RPK 变体时追加 `-IncludeVelaIconVariants`；同时构建独立安装助手时追加 `-IncludeInstaller`（或单独运行 `.\scripts\build-installer.ps1`）。脚本会校验小米官方 Wearable SDK SHA-256，生成或复用 `.local` 本地签名，执行 Android 单元测试、Lint 与 Vela 双构建 Node 回归测试，并在 `artifacts/v<版本>` 下输出安装包、60 个 `.brandpack` 签名适配包与 `SHA256SUMS.txt`。

后续本地升级请保留 `.local` 中的签名文件以支持同证书覆盖安装；私钥、口令与构建缓存在 Git 忽略目录中保存，切勿提交入库。详细工程结构与联调说明见 [开发与构建](docs/development.md)。
