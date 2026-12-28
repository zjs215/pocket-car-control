---
name: pocket-car-ble-key-test
description: 修改、排查或评审口袋车控手机无感钥匙（旧称蓝牙钥匙）时使用。回归银河、领克和通用钥匙（含小鹏）的熄屏靠近解锁、离开上锁、BLE 扫描、GATT 测距、车机音频省电、下车恢复和断电防误锁，检查误动作和漏触发。穿戴配对另用穿戴连接技能。
---

# 无感钥匙（蓝牙钥匙）回归

先确认要测的手机版本和工作树。新版入口叫「无感钥匙」，旧版叫「蓝牙钥匙」。品牌官方应用的蓝牙钥匙需单独核对。改代码前保存一份基线，改后用同一套轨迹逐项比较。只做排查时也能单独运行，脚本不连手机、不调用车控、不改应用源码。

## 先定位

- 在目标目录检查 `git status -sb`、`git worktree list`、`git rev-parse HEAD`。查发布问题对照 `phone-v*` 和 `android/app/build.gradle`，评审 PR 对照最新 base、head 与未提交改动。跨分支用[工作树核对](../pocket-car-worktrees/SKILL.md)。
- 确认品牌、手机系统、钥匙来源、解锁与上锁开关、时段、Wi-Fi、充电及省电档。分别记录**钥匙 BLE** 和**关联车机电话或音乐蓝牙**。先测车机未连接时的熄屏靠近，再测开门后车机已连接的行程。
- 按[开发说明](../../../docs/development.md)准备手机构建环境。脚本使用 Python 3 标准库、Git、JDK 和 `ANDROID_HOME`。用 `JAVA_HOME` 指向含 `javac` 的 JDK。已缓存 Gradle 依赖时可加 `--offline`。

## 执行

从项目根运行。基线文件只创建一次，另一次任务用新文件名。评审已有改动时先在干净的基准工作树采集，再测候选树。两次用同一份脚本和 Java 回放。

```powershell
$run = (Resolve-Path .agents/skills/pocket-car-ble-key-test/scripts/run.py).Path
$baseline = Join-Path $PWD '.local/ble-key/before.json'
python -X utf8 $run --record $baseline
```

确认基线采集成功后再改代码。迭代时可先省去 `--full`，交付前运行完整检查。

```powershell
python -X utf8 $run --compare $baseline --full
```

- 两条命令都可加 `--root <目标工作树根目录>`。基线路径相对于调用目录。指定目标前核对路径和输出的 SHA、`android_dirty`。已有改动时不要用候选代码给自己生成基线。
- 默认重跑蓝牙相关 JUnit，检查本次 XML，再用临时目录编译[回放程序](scripts/BleKeyReplay.java)，调用目标工作树的真实策略和引擎。`--full` 改跑手机全量单测与 lint，仍核验蓝牙套件并做回放。
- 目标树含断电保护或步态检测实现时，脚本还要求 `BlePowerOffDepartureGuardTest` 完整通过。涉及待锁按钮时，在隔离的 Android 36 模拟器执行 `IslandSmoke`，检查「本轮不锁」免认证、「立即上锁」需认证、旧按钮失效和浅色深色布局。仅检查测试通知，不发送车辆命令。
- 全量测试若跳过 `LynkWidgetIconsTest.matchesExtractedOfficialSelectorShapes`，在已有本地测试资料中找同目录的 `lynk-catalog-shapes.tsv` 和 `lynk-expected-shapes.tsv`，把当前进程的 `LYNK_SHAPE_FIXTURES` 指向该目录再跑。缺少已验证样本时如实列出跳过项，勿提交样本或伪造输入。
- 直接运行 `python -X utf8 $run` 是严格检查，任何正例漏触发都返回非零。`--record` 允许记录已有漏点。`--compare` 按参数、延迟、离车证据、弱信号起点逐项比较，新增漏点、提案变慢或原有蓝牙用例消失均失败。已有漏点仍须报告。修复目标本身若仍漏，不能仅凭「没有新增」验收。
- 误动作、重复提案、反例或进出车回放失败、缺少或跳过必测套件时，停止给出通过结论。脚本按手机 1.1.0 的接口编写。旧标签缺类或新版接口调整时，检查版本和用例差异，运行该版本可用的测试并标明缺口。不要删掉失败的断言、补空实现或换一棵树冒充目标版本。

## 解释结果

按[场景与取证表](references/cases.md)核对改动涉及的服务分支，补能在修改前暴露问题的回归用例。用例涉及耗电时同时看[手机后台耗电](../pocket-car-phone-power/SKILL.md)，涉及组件授权或锁态回读时看[品牌小组件与授权](../pocket-car-widget/SKILL.md)。

交付写明基准与候选 SHA、改动范围、单测通过和跳过数、lint、各组提案数及变化时点、反例与进出车结果。把模拟提案、手机系统回调、官方组件派发和回读、实车结果分开写。没有真机日志时，明确最早缺少哪一步证据。
