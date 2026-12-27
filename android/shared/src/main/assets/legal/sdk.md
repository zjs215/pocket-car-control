# 第三方 SDK 引用清单

版本：v1.0
生效日期：2026-12-23
开发者：其乐无穷啊（个人开发者，无公司运营主体）
联系邮箱：zjs215@qq.com
线上全文：https://otrong.com/sdk

当前发行包未集成任何第三方广告、统计分析、消息推送或崩溃监控 SDK。以下为各端实际引用的第三方 SDK、开源组件与服务端基础设施：

1. 小米 Wearable SDK（xms-wearable-lib_1.4_release.aar）
- 引入端：Android 手机端（构建脚本从官方样例获取校验，不随源码入库）
- 用途：通过小米穿戴 App 建立手机与小米手环/手表的本地通信通道
- 可能接触数据：配对设备标识与通道消息
- 备注：截至 2026-11-25 核查，尚未确认随开源 APK 在 GitHub Releases 公开再分发的书面许可（详见 docs/xiaomi-sdk-license-review.md）

2. 按需离线车位识别组件与 AndroidX Core（手机端）
- 引入端：Android 手机端（AndroidX Core 1.13.1 FileProvider 随包用于系统相机临时文件授权；离线 OCR 识别引擎包支持从官方镜像按需下载或从网盘下载官方签名 .ocrpack 手动导入，经内置官方 ECDSA 公钥验签与 SHA-256 校验落盘至私有目录，主安装包不捆绑重型 OCR 库）
- 用途：停车记忆卡车位号本机离线文字识别，支持随时一键清理本地引擎缓存
- 联网行为：识别过程纯离线本地执行，不上传照片或识别文本，不向外部第三方发送遥测指标

3. libadb-android-bc 3.5.1 与 Bouncy Castle 1.84
- 引入端：车控安装助手
- 用途：无线 ADB 调试配对与 TLS 证书加密（Apache-2.0 等）
- 联网行为：仅连接用户本机或局域网穿戴设备 IP，不向外部服务器上报数据

4. Cloudflare Workers / D1 与飞书开放平台（bitable/v1）
- 引入端：反馈网关 feedback.otrong.com 与官网 API
- 用途：防刷限流、反馈存储（诊断/快照原文 90 天自动清理）、摘要看板同步
- 可能接触数据：仅在用户主动提交反馈或表单时处理对应字段与 IP 带盐日哈希

5. 宿主系统能力与构建工具
- 小米 Vela / vivo 蓝河 / 华米 Zepp 运行时仅调用厂商提供的互联、BLE、本地存储、震动与设备信息系统 API。
- Gradle Wrapper、AGP 8.13.2、JUnit 4.13.2、JSON-java 20240303、aiot-toolkit 2.0.5、@zeppos/zeus-cli 仅用于构建或单元测试，不进入正式安装包运行时。
