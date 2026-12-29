# Shizuku 锁屏跳转试用

手机端在「车控授权 → 授权确认」提供一个默认关闭的本机开关。用户另行安装并启动 Shizuku，使用 ADB 模式给口袋车控授权。支持条件为 Android 14 及以上、Shizuku 服务版本 13 及以上。自检只打开口袋车控自己的空白页。试用保留原有品牌、动作、穿戴、语音和高风险确认规则。

官网指南位于 `/?tab=guide&topic=shizuku`，入口还包括新手指南、帮助和标注为需跳转的品牌详情。网站与手机代码分别维护。上线前确认指南已经可访问。[Shizuku 官方启动手册](https://shizuku.rikka.app/zh-hans/guide/setup/)介绍无线调试配对、重启后恢复和常见问题。

## 什么时候会点击

1. 原入口完成授权和确认后，`ForegroundLaunchPolicy` 判断本次动作和方向是否需要跳转。只尝试接管原本要等解锁再点击的队列项。原直控、车况刷新、自动靠近离开、快捷磁贴和已经点过只需补开页面的请求保持原路径。
2. 原有跳转开关和增强开关均已开启，安全锁生效、系统非交互且主屏为 OFF，原规则允许自动继续，才临时绑定 Shizuku UserService。无服务或无授权时直接沿用原流程。锁屏时不请求授权。
3. 临时屏幕使用独立显示组。穿戴端在锁屏息屏发起预备（prepare）时可提前短时无屏预热服务进程（8 秒空闲自动释放，不建虚拟屏、不拉起页面）。校验系统返回的属性和显示状态后，服务仅能发送本应用的一次性不可变 PendingIntent。私有宿主页核对会话、显示 ID 和可见状态，并分段记录 `bindUserService connected / display created / relay attached / visible` 阶段耗时。准备上限 6.4 秒，宿主页可见后最多继续 8 秒；若被 ColorOS / 澎湃 / OriginOS 等系统的「锁屏显示 / 后台弹出界面」权限拦截导致超时，回执与诊断包会记录具体卡住阶段及双应用（口袋车控与车企官方 App）权限状态。
4. 点击前重查来源会话、车辆、授权代次、绑定提供方、卡片版本、按钮、方向和原队列期限。原队列项只能被领取一次。准备中取消、撤权、换车、卡片变化或关闭开关会中止。未点击且原授权仍有效的环境失败回到原解锁续跑，保留原有效期。
5. 正式宿主只在本轮调用期间指定显示器。已尝试转交，即使没有回读也不再自动续发。已有同卡二次点按仍受原状态机和确认窗口约束。只有确认目标属于后台组件、且原策略要求拉前台时才补开一次官方公开入口。无需读取其他窗口、执行脚本或注入输入。不会提取、代填或保存账号、密码、验证码和云端凭据。
6. 车况以原来的官方组件回读为准。转交、回读符合目标、官方失败、未核实分别提示。官方 App 需要确认或验证时由本人解锁处理，无法保证临时屏回收后仍保留原页面。

## Android 16 回收检查

在一台 Android 16.1 模拟器上，逻辑显示释放后窗口管理器仍保留副屏记录。直接释放时曾出现测试页面仍为 RESUMED，先移除输出表面再释放时，测试页面变为 STOPPED，窗口记录仍在。相关系统处理可对照 [RootWindowContainer](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-qpr2-release/services/core/java/com/android/server/wm/RootWindowContainer.java#2848) 和 [DisplayContent](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-qpr2-release/services/core/java/com/android/server/wm/DisplayContent.java#6471)。

在 API 36 上，每个应用进程首次使用前先测空屏的建立和回收，仅查询自建显示的尺寸。若观察到回收异常，本次开机期间回退到解锁续跑。空屏也可能在异常系统中留下一个没有页面的记录。没有按品牌或动作设置试用名单，也不会清除其他应用的任务。

## 验证范围

- 本地 Android 16.1、API 36、Shizuku 13.6.0、手机端 1.1.3（255）开发签名 Debug。隔离模拟器没有车主账号。加入回收保护前，测试 APK 的合成组件在主屏亮屏和安全锁息屏时各打开一次测试页。独立签名的离线模拟组件经正常系统绑定、撤销临时绑定许可后，锁屏息屏时确认收到一次点击并在同一副屏恢复、显示。独立模拟程序只在本地记录本身的生命周期，未打入手机包。
- 加入保护后，同一异常模拟器在首次检查和重新启动手机应用后的复测中均未打开车企页。第二次复用了本次开机的检测结果。该镜像仅用于验证保护路径。
- 单元测试 `JumpContinuationTest` 覆盖全部动作枚举、现有确认限制、过期、取消、方向和版本变化、二次点击窗口、中断、重复领取与解锁竞态。只在无车辆数据、未授权的隔离模拟器执行下方测试。先安装同一次构建的应用和 androidTest 包，启动并授权 Shizuku。
- 在健康系统上，参数 `check` 测合成组件，`locked` 要求安全锁已生效且主屏完全关闭。参数 `guard` 用于已知回收异常镜像，连续执行两次应分别看到 `cached=false` 和 `cached=true`，且 `fixture=0`。

```powershell
# 在 android 目录构建
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
# 用已确认的隔离 AVD 序列号替换占位符
adb -s "<AVD>" shell am instrument -w -e jumpSmoke locked com.otrong.carcontrol.phone.test/com.otrong.carcontrol.phone.LynkCardInstrumentation
```

仍需在回收正常的手机上复测最终分支，覆盖冷启动、长时间息屏、现有官方任务占用主屏、撤权、服务中断、失败后正常解锁续跑和实际组件回读。模拟测试不包含穿戴实物链路、真实车企认证或车辆结果。
