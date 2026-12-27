# 按端更新日志（CHANGELOG / Release Notes）模板

发版时，每个通道的更新说明只写**该端用户能直接理解的变化**。禁止把多个端的功能混写成一句话、堆叠 PR 编号后全端共用。

## 标准模板

在 `CHANGELOG.md` 顶部新增版本段落时，按实际本次发版的通道填写对应 `###` 小节（未发版的通道可省略，流水线不会把其他端的说明混进来）：

```markdown
## 1.0.10

### 手机端
- 用车账本支持按峰谷时段自动计算电费，明细更清晰。
- 优化蓝牙钥匙息屏解锁与进入车内后的省电策略。

### 小米穿戴端
- 优化 Lite 版实车图片显示与加载速度。
- 修正小鹏等车型图标识别效果。

### vivo 蓝河端
- 修复双通道并发发包时的偶发卡死问题，连接更稳定。

### 华米 Amazfit 端
- 简化为纯文本单屏布局，抬腕查看车况更清晰。

### 车控安装助手
- 优化安装包版本识别与离线重试提示。
```

> 若某端版本号与主版本不同（例如华米单独发布 `0.2.2`），可在小节标题括号内标注该端版本（例如 `### 华米 Amazfit 端（0.2.2）`），或单独写一个 `## 0.2.2` 章节。

## 书写要求

- **按端隔离**：`phone` 只写手机端，`wear` 只写小米穿戴端（Watch APK / Vela 完整版与 Lite），`vivo` 只写 vivo 蓝河端，`zepp` 只写华米 Amazfit 端，`installer` 只写车控安装助手。
- **用户可读**：用简短中文说明“用户能感受到什么变化”，避免直接堆砌 PR 号（如 `（#539-#544）`）或内部实现名词。
- **严禁敏感信息**：不得写入密钥、Token、签名信息或设备 UDID。

## 本地预览与校验

```bash
# 提取单端说明
node scripts/lib/release-notes.mjs extract --channel phone --version 1.0.10 --fallback-title "口袋车控 1.0.10"
node scripts/lib/release-notes.mjs extract --channel wear --version 1.0.10 --fallback-title "腕上车控 1.0.10"
node scripts/lib/release-notes.mjs extract --channel vivo --version 1.0.10 --fallback-title "腕上车控 vivo BlueOS 内测版 1.0.10"
node scripts/lib/release-notes.mjs extract --channel zepp --version 0.2.2 --fallback-title "腕上车控 华米 Amazfit 0.2.2"
node scripts/lib/release-notes.mjs extract --channel installer --version 1.0.2 --fallback-title "车控安装助手 1.0.2"

# 发版前校验目标通道是否都已分段且无堆叠 PR 号
node scripts/lib/release-notes.mjs validate --version 1.0.10 --channels phone,wear,vivo
```

## 兜底与校验行为

- **已分端模板**：仅输出对应端 `###` 小节；若某通道小节缺失或为空，绝不混入其他端内容——非严格模式会输出警告并回退到 `--fallback-title`，`--strict` 模式会直接报错阻断。
- **旧版未分段历史章节**：为兼容历史版本，默认允许回退读取并打印警告；传入 `--no-legacy` 或执行 `validate` 时会明确报错要求补齐分端小节。
