# 汽车品牌外置适配包试装

当前推荐目录使用 schema 2 签名包（理想、长安最低手机版本为 0.6.7 / 175，长城汽车、蔚来、乐道、岚图与比亚迪 v1 最低手机版本为 0.6.12 / 180，深蓝汽车 v4 最低手机版本为 0.6.14 / 182，阿维塔、小鹏汽车、MG、小米汽车、长安启源 v1 最低手机版本为 0.6.17 / 185，沃尔沃 v1 与荣威 v1 最低手机版本为 0.6.18 / 186，零跑 v2 与奇瑞汽车 v2 声明 `foregroundLaunch` 前台跳转标记，最低手机版本为 0.6.28 / 196）。构建脚本会将下列签名文件与安装包一起写入产物目录和 SHA256SUMS.txt；官网品牌资源中心从同一批规则和图标生成：

- [理想汽车 v3](lixiang-v3.brandpack)
- [深蓝汽车 v4](deepal-v4.brandpack)
- [长安引力域 v4](changan-v4.brandpack)
- [长城汽车 v3](gwm-v3.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [蔚来 v2](nio-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [乐道 v1](onvo-v1.brandpack)
- [零跑 v2](leapmotor-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [岚图 v1](voyah-v1.brandpack)
- [比亚迪 v3](byd-v3.brandpack)
- [奇瑞汽车 v2](chery-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [阿维塔 v2](avatr-v2.brandpack)
- [小鹏汽车 v2](xpeng-v2.brandpack)
- [MG v1](mg-v1.brandpack)
- [小米汽车 v1](xiaomi-v1.brandpack)
- [长安启源 v1](qiyuan-v1.brandpack)
- [沃尔沃 v1](volvo-v1.brandpack)
- [荣威 v2](roewe-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [飞凡汽车 v1](feifan-v1.brandpack)（仅车况 · 官方小组件按钮均为应用页面跳转入口）
- [萤火虫 v1](firefly-v1.brandpack)
- [智己汽车 v1](zhiji-v1.brandpack)
- [红旗 v1](hongqi-v1.brandpack)
- [iCAR v1](icar-v1.brandpack)
- [东风奕派 v1](yipai-v1.brandpack)
- [极狐 v2](arcfox-v2.brandpack)
- [广汽埃安 v2](aion-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [广汽传祺 v2](trumpchi-v2.brandpack)
- [上汽大众 v1](svw-v1.brandpack)
- [极越汽车 v4](jiyue-v4.brandpack)
- [五菱汽车 v3](wuling-v3.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [捷途汽车 v2](jetour-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [梅赛德斯-奔驰 v2](mercedes-v2.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [别克 v2](buick-v2.brandpack)
- [星途汽车 v1](exeed-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [东风日产 v1](nissan-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [启辰 v1](venucia-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [哪吒汽车 v1](neta-v1.brandpack)
- [奇瑞QQ v1](cheryqq-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [赛力斯蓝电 v2](landian-v2.brandpack)
- [丰云行 v2](fengyunxing-v2.brandpack)
- [一汽大众 v3](fawvw-v3.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [北京越野 v1](baic-v1.brandpack)
- [东风风行 v1](forthing-v1.brandpack)
- [奔腾 v2](bestune-v2.brandpack)
- [华为乾崑 v1](qiankun-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [九号出行 v2](ninebot-v2.brandpack)（两轮电动车）
- [雅迪智行 v1](yadea-v1.brandpack)（两轮电动车）
- [宝骏汽车+ v1](baojun-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [智导互联 v2](hondaconnect-v2.brandpack)
- [台铃智能 v1](tailg-v1.brandpack)（两轮电动车 · 需跳官方App确认弹窗执行）
- [小牛电动 v1](niu-v1.brandpack)（两轮电动车 · 需跳官方App执行）
- [现代 Bluelink v1](bluelink-v1.brandpack)
- [起亚 Kia Connect v1](kia-v1.brandpack)
- [长安马自达 v1](mazda-v1.brandpack)
- [金箭智行 v1](jinjian-v1.brandpack)（两轮电动车 · 待真车验证）
- [安吉星 v1](onstar-v1.brandpack)（待真车验证）
- [大众安徽 v1](vwanhui-v1.brandpack)（待真车验证）
- [东风风神 v2](fengshen-v2.brandpack)
- [福特派互联 v1](ford-v1.brandpack)（只读车况）
- [林肯之道 v1](lincoln-v1.brandpack)
- [奔达 v1](benda-v1.brandpack)（两轮燃油摩托 · 需跳官方App执行）
- [FREELANDER神行者 v1](freelander-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）
- [新大洲本田 v1](sundirohonda-v1.brandpack)（两轮燃油摩托/电动车 · 后台静默直控）
- [广汽昊铂 v1](hyptec-v1.brandpack)（后台静默直控）
- [赛科龙 v1](cyclone-v1.brandpack)（两轮燃油摩托 · 后台静默直控）
- [AITO 问界 v1](aito-v1.brandpack)（需跳官方App · 手机解锁态配合语音/快捷磁贴可用）

旧的 `lixiang.brandpack`、`deepal-v2.brandpack`、`deepal-v3.brandpack`、`changan.brandpack` 仅用于旧版兼容和升级测试，不再进入官网推荐目录。页面和手机品牌资源中心均将上述外置适配包标注为「试用」：模拟卡片验证不能替代登录后的官方回读、实体穿戴通信和车主在安全环境下的实车确认。

## 导入方式

手机升级到 0.6.7（175）后，在「品牌资源中心」查看在线品牌目录，或设置 `-PbrandPreviewPort=<端口>` 指向本地预览站点联调。也可以从官网 `https://otrong.com/import/brand/<品牌 ID>` 打开确认页，或在应用内点击「导入本地适配包」选择签名文件。取消不会写入资源、切换品牌或改变授权；切换品牌前会撤销原车控授权。

目录地址为 `https://otrong.com/brands/catalog.json`。官网 `/.well-known/assetlinks.json` 当前使用试验签名证书指纹 `7F:E3:06:83:87:96:30:A0:93:90:49:E4:2E:8B:0A:88:64:C2:90:60:C0:4F:ED:96:9F:30:0E:97:73:EA:14:3D`，正式上线前必须按正式发布证书核对，并在实际域名上验证 App Links。

## 理想汽车 v3

官方 App 8.28.3（7020），中号小组件。v3 在 v2 规则上补充 schema 2 图标摘要和官网资源字段，继续支持车况、车控、语音和快捷磁贴；手机内置处理理想小组件确认流程。部分动作需要官方二次确认，在三秒内收到官方小组件显示的「再次点击」提示后仍需点击确认。

## 深蓝汽车 v4

官方 App 1.10.7（1919，`deepal.com.cn.app`），4×2 中号小组件（`CarAppWidgetMedium`）。v4 在 v3 基础上补齐中号卡片「后备箱」（开/关状态图标）、纯闪灯「寻车」（`icon_widget_car_light*`）与「哨兵模式」（开/关状态图标）识别，修复槽位配置后备箱时显示「待识别」的问题（天窗因 48×48 矢量轮廓与后备箱高度重合且穿戴端未映射，以及无钥匙驾驶/快捷跳转入口，均保持排除以防误判）；同时采用预乘 Alpha 像素距离优化深色模式半透明圆底图标的近似匹配分离度。深蓝卡片无车辆名称，车控目标按卡片 revision 与图标方向签名防串卡，每次确认后只点击一次官方按钮。支持米家语音（`DEEPAL_EXTERNAL`：连接测试、切换车锁、上锁、解锁、空调、后备箱、寻车、切换车窗、哨兵模式）、OPPO 小布确认页以及带手机弹窗确认的系统控制中心快捷磁贴（车锁、空调、后备箱、寻车、哨兵模式）。从 v2/v3 升级到 v4 会保留原小组件绑定，但控制规则变化后需重新开启车控授权。

## 长安（引力域）v4

> **后台静默直控（`foregroundLaunch: false`）**：官方 4x2 小组件通过应用内广播 `WidgetCarControlReceiver` 拉起 `WidgetCarControlService` 在后台静默控车，无需跳转官方 App 前台，支持息屏/锁屏穿戴、语音与通用蓝牙钥匙直控。请在系统应用设置中允许「长安引力域」自启动与无限制省电，避免后台进程被系统清理后广播无法响应。

官方 App 3.3.0（321），仅支持官方 4x2 小组件 `com.changan.uni.widget.CarWidget4x2`（布局 `widget_trad_car_4x2`）。请先在官方 App 打开并登录，再在口袋车控绑定该小组件；不要绑定 2x2（无车控）或 4x4（无更新时间字段）。v2 继续使用 `icon_buttons` 配置，按官方图标资源名识别按钮：闭锁、解锁、空调、寻车/鸣笛；变灰 `_dis` 图标不映射为可点动作，不支持车窗或文字标签按钮，也没有理想式「再次点击」。支持同步纯电续航、燃油续航、电量、车辆名称和分钟精度更新时间。v2 补充语音指令：连接测试、闭锁、解锁、空调、寻车/鸣笛；空调为切换命令，外部品牌指令需在手机确认。

长安官方 App 签名证书 SHA-256 为 `d8e4296eade7685be5a0cd0a4f0cae172b4bc160094fc71eb1bf42f06eb4d178`。手机 Manifest 保持通用 `APPWIDGET_UPDATE` 查询，不写死品牌包名。APK 经加固，登录后的官方按钮是否可点击、点击目标是容器还是图标、闭锁/解锁/空调/鸣笛资源语义、真实刷新与车况回读、实体穿戴通信和实车动作均待车主在安全条件下验证。

## 长城汽车 v3（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：长城汽车官方小组件车控动作需拉起长城汽车 App 前台完成确认（`AUQM` / `HSMU` 真机快照均实证 `redirectedToOfficialApp: true`）。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合穿戴、语音或系统快捷磁贴**即可顺畅控车（通用蓝牙靠近解闭锁按策略自动禁用）。

官方 App 2.2.5（2250，`com.gwm.fusion`，兼容哈弗、魏牌、坦克、欧拉、长城炮共用客户端），支持官方 4x2 中号小组件 `com.gwm.widgets.MiddleAppWidgetProvider`（布局 `widget_layout_layout_middle`）与 4x4 大号车控小组件（布局 `widget_layout_layout_large`）。请先在长城汽车 App 登录并选择车辆，再在口袋车控绑定 4x2 或 4x4 车控小组件；不要绑定 2x2 小号（无车控按钮）。

支持插混/增程（总可续航、纯电续航与电量条、燃油续航与油量条）、纯电（电量百分比与进度条）、纯燃油（排除「总里程」表显里程误当续航）及双油箱车型（主副油箱续航累加），自动过滤未刷新的 XML 模板占位数据（`05-12 12:45`），支持分钟精度刷新与车辆图片同步。四槽 `icon_buttons` 按官方 `widget_ic_control_*` 图标识别六项动作：闭锁、解锁、空调（按高亮态区分开关方向）、切换车窗（自动跳过带「未学习」防夹角标的槽位）、寻车（含闪灯鸣笛/鸣笛/闪灯变体）、尾门（按高亮态区分开关方向）；中号卡片无车名文本，车控令牌绑定卡片 revision 与车型图哈希防串卡，且每次执行前先触发官方刷新核对。发动机启停、天窗、车门、前机舱盖等需 PIN 码或高风险机械动作未纳入映射。支持米家语音（`GWM_EXTERNAL`：测试、闭锁、解锁、空调、切换车窗、尾门、寻车）、OPPO 小布确认页与系统快捷磁贴（车锁、空调、尾门、寻车），外置品牌指令均需确认。

长城汽车官方 App 签名证书 SHA-256 为 `3f22fc746f95bb0eab0dec0fb49fe71b7f8a7dc9d7e19feab1e36e20adf99267`。APK 经加固，登录后的官方小组件真实回读、按钮可点击性与高亮态语义、穿戴通信及实车动作仍待车主在安全环境下验证。

## 蔚来 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：蔚来官方小组件车控按钮（`RbAwActionChannelImpl`）均通过前台 Activity `PendingIntent` 拉起蔚来 App 执行（仅刷新为后台广播）。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合穿戴、语音或系统快捷磁贴**即可顺畅完成控车。

官方 App 6.11.1（61101，`cn.com.weilaihui3`），支持官方 4x2 中号小组件 `com.kcube.app.widget.AppWidgetProviderA`（布局 `appwidget_layout_a`）。请先在蔚来 App 登录并绑定车辆，再在口袋车控添加 4x2 中号小组件；不要绑定 2x2 小号（无车控按钮）或 4x4 大号小组件。

支持纯电续航、电量百分比与多主题电量进度条、车辆状态提示与中英文/相对更新时间（含「更新于 HH:mm」「Updated on HH:mm」「刚刚」「N 分钟前」「昨天 HH:mm」）回读，自动过滤初始占位符（`--`）与车辆占位剪影图，并兼容官方刷新进度条在空闲态保留静态圆形刷新箭头的机制。四槽 `icon_buttons` 支持双层开关视图（`id_cmd_btn_0..3` 与 `id_cmd_btn_on_0..3`）及昼夜主题着色 `VectorDrawable` 48×48 透明轮廓匹配，识别六项车控：车锁（按闭锁/开锁锁钩形态区分解锁与上锁方向）、空调（按开关槽位与高亮色区分开关方向）、尾门、车窗、寻车、一键除雪；直线召唤、车辆守卫、遥控泊出等跳转入口与一键备车未纳入映射。支持米家语音（`NIO_EXTERNAL`：测试、切换车锁、上锁、解锁、空调、尾门、切换车窗、开窗、关窗、寻车、除霜除雾）、OPPO 小布确认页与系统快捷磁贴（车锁、空调、尾门、车窗、寻车、除霜除雾），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。

蔚来官方 App 签名证书 SHA-256 为 `c0a6c95c1f3ae60e8e20bec7574d110a62e602a194f48da57c0a60a6ceedb86d`。APK 经加固，登录后的官方小组件真实回读、双层按钮点击与着色渲染、穿戴通信及实车动作仍待车主在安全环境下验证。

## 乐道 v1

官方 App 2.11.1（21101，`com.nio.alps`），支持官方 4x2 中号小组件 `com.nio.rb.app.widget.RbAppWidgetProvider2x4`（布局 `rb_aw_widget_layout_2x4`）。请先在乐道汽车 App 登录并绑定车辆，再在口袋车控添加 4x2 中号小组件；不要绑定 2x2 纯车况或 2x2 纯车控小组件。

支持纯电续航、电量百分比、车辆状态双行提示与中英文/相对更新时间（含「HH:mm 更新」「Updated on HH:mm」「刚刚」「N 分钟前」「昨天 HH:mm」）回读，自动过滤初始占位符（`--`）、未登录引导页（「开启乐道之旅」）及「当前车辆不支持」提示。四槽 `icon_buttons` 复用双层开关槽位（`id_cmd_btn_0..3` 与 `id_cmd_btn_on_0..3`）及 `VectorDrawable` 48×48 透明轮廓匹配，识别六项车控：车锁（区分解锁与上锁方向）、空调、后备箱、车窗、寻车、车辆守卫（映射 `sentry` 哨兵模式开关）；车辆召唤深链入口与一键备车未纳入映射。支持米家语音（`ONVO_EXTERNAL`：测试、切换车锁、上锁、解锁、空调、后备箱、切换车窗、开窗、关窗、寻车、哨兵模式）、OPPO 小布确认页与系统快捷磁贴（车锁、空调、尾门、车窗、寻车、哨兵模式），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。

乐道汽车官方 App 签名证书 SHA-256 为 `6bc59b73394f7271b92ce3116723179283abdc393b2daa4878775abefd117cd9`。APK 经加固，登录后的官方小组件真实回读、双层按钮点击与着色渲染、穿戴通信及实车动作仍待车主在安全环境下验证。

## 零跑 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：零跑官方小组件点击会跳转零跑 App 前台执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；实测在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅完成控车。

官方 App 1.23.07（445，`com.dahua.leapmotor`），支持官方 4x2 大号小组件 `com.dahua.leapmotor.widget.AlphaWidgetProvider` 的已登录车主布局 `lpcar_widget_big`（未登录时官方默认展示 `alpha_widget_layout`「今日热门」资讯卡片，车端关闭数据分享时展示 `lpcar_widget_big_cannot_control`，两者均会被自动识别并拦截）。请先在零跑 App 登录绑定车辆并开启车端数据分享，再在口袋车控添加 4x2 大号小组件；不要绑定 2x2/1x1 `BetaWidgetProvider` 小组件（车主态仅展示车况无车控按钮）。

支持车辆名称、纯电与增程燃油双续航、三态（正常/偏低/告警）电量与油量进度条、充电/车辆状态及相对更新时间（含「刚刚更新」「更新于N分钟前」「更新于N小时前」「更新于N天前」）回读，并识别时间栏「正在刷新」加载态及车型模型加载失败占位提示。四槽 `icon_buttons` 识别固定四项车控：独立解锁按钮（`ivWidgetBigUnlock`）、独立闭锁按钮（`ivWidgetBigLock`）、空调（按灰/绿图标区分开关方向）、后备箱（按灰/绿图标区分开关方向）。支持米家语音（`LEAPMOTOR_EXTERNAL`：测试、上锁、解锁、空调、后备箱）、OPPO 小布确认页与系统快捷磁贴（车锁、空调、尾门），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。

零跑官方 App 签名证书 SHA-256 为 `c228b407680fa3071521debb79d1e2ce7027f480c0ef9ace7d4cca3898989829`。APK 经 360 加固，登录后的官方车主组件真实回读、刷新点击目标、穿戴通信及实车动作仍待车主在安全环境下验证。

## 岚图 v1

官方 App 6.3.0（20261125，`com.voyah.fassistant`），支持官方新版 4x2 小组件 `com.voyah.fassistant.widget.BigCarWidgetProviderNewStyle`（布局 `layout_widget_car_newstyle`）。请先在岚图汽车 App 登录并绑定车辆，再在口袋车控添加新版 4x2 小组件；不要绑定旧版动态容器 4x2（`BigCarWidgetProvider`）、2x2 小组件或 4x4 大组件。

支持综合续航、纯电/插混双续航、电量百分比与进度条、充电时长及双通道更新时间（自动兼容纯电态 `tv_widget_refresh_time` 与增程/插混态 `tv_widget_range_refresh_time`）回读，并在未登录覆盖层（`ll_default_view`）可见时拦截车况。四槽 `icon_buttons` 识别车锁（`car_clock_n` 闭锁 / `car_clock_s` 解锁状态）、车窗（`car_windos_n` / `car_windos_s`）、寻车（`car_search_n` / `car_search_s`）及可选空调图标，每槽均绑定官方槽位加载进度条，默认第四槽「扫一扫」跳转入口自动跳过。支持米家语音（`VOYAH_EXTERNAL`：测试、切换车锁、上锁、解锁、切换车窗、开窗、关窗、寻车、空调）、OPPO 小布确认页与系统快捷磁贴（车锁、车窗、寻车、空调），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。

岚图汽车官方 App 签名证书 SHA-256 为 `b8f9aa9d4185045fd56381376844de6639c4de79a850d84f48ff348b781587ea`。APK 经加固，登录后的官方小组件真实回读、刷新点击与按钮响应、穿戴通信及实车动作仍待车主在安全环境下验证。

## 比亚迪 v3

官方 App 9.18.1（581，`com.byd.aeri.caranywhere`），支持官方标准 4x2 车控小组件 `com.byd.aeri.module_widget.WidgetProvider`（布局 `layout_widget`，对应官方配置页 `WidgetSetActivity`）。请使用手机端 `0.6.31`（`199`）及以上版本：先在比亚迪 App 登录并绑定车辆，再在口袋车控添加标准 4x2 小组件，在自动弹出的比亚迪配置页（或点击首页「配置小组件」）中选择目标车辆、卡片样式与四个快捷车控槽位；不要绑定 2x2 仅看状态小组件（`WidgetProviderSmall`）或仅部分车型支持的组合开关组件（`ThirdWidgetProvider`）。

支持纯电与 DM 混动综合续航（`tv_km`）、电量百分比与进度条（`tv_elc_unit` / `pb_ev_per`）、油量百分比与进度条（`tv_oil_unit` / `pb_oil_per`，纯电车型隐藏油量区自动按纯电处理）、充电剩余提示（`tv_charge_tip`）与更新时间（`tv_refresh_time`）回读，自动过滤默认 `--%` 占位进度条，并在未登录（`tv_no_login`）、无车（`tv_no_card`）及维修中（`widget_ll_modify_mode`）覆盖层可见时拦截车况。四槽 `icon_buttons` 同时兼容浅色与深色背景图标（普通与 `_white` 变体），识别解锁（`widget_open_door`）、闭锁（`widget_close_door`）、空调（`widget_open_air` 开启 / `widget_sutdown_air` 关闭）、一键熄火（`widget_shutdown_car`；注：官方桌面小组件无独立“仅启动发动机”按钮，按官方机制通过「开启空调」联动启动车辆）、后备箱（`widget_open_backdoor` 开启 / `widget_close_backdoor` 及闭门态 `widget_back_door` 关闭，支持开/关后备箱双槽并存同步至座舱、穿戴与背屏）、关窗（`widget_close_window`）与寻车/闪灯鸣笛（`widget_bb` / `widget_open_light`），每槽绑定独立进度条（`item_pb1..4`），遥控驾驶与切换车辆保持自动跳过。支持米家语音（`BYD_EXTERNAL`：测试、上锁、解锁、空调、开启空调、关闭空调、熄火、一键熄火、后备箱、打开后备箱、关闭后备箱、切换车窗、关窗、寻车）、OPPO 小布确认页与系统快捷磁贴（闭锁、空调、发动机/熄火、后备箱、车窗、寻车），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。

比亚迪官方 App 签名证书 SHA-256 为 `635f87782e9eee0cae4e7c8806237ce7a0829c5a5a13e47f01f0af8263293b48`。注意该版本 `AndroidManifest.xml` 中 `WidgetProvider` 声明了 `android:exported="false"`（由系统 `AppWidgetService` 托管派发并通过配置页 `WidgetSetActivity` 完成初始化），且 APK 经梆梆加固；真机系统枚举绑定、配置页回执、登录后的官方小组件真实回读、穿戴通信及实车动作仍待车主在安全环境下验证。

## 奇瑞汽车 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：实测奇瑞部分车型（如瑞虎 8 / 风云 A9L 等）官方小组件车控按钮通过 `PendingIntent.getActivity` 跳转奇瑞汽车 App 前台直控。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅完成控车。

官方 App 3.8.8（26113001，`com.digitalmall.chery`），支持官方 4×2「快捷车控」中号小组件 `com.digitalmall.chery.MyWidgetProviderM`，同时兼容标准 Android 布局（`my_widget_layout_m`）与小米 / HyperOS 昼夜 MIUI 布局（`my_widget_layout_miui_m`）。请使用手机端 `0.6.28`（`196`）及以上版本：先在奇瑞汽车 App 登录并绑定车辆，再在口袋车控添加 4×2 快捷车控小组件，可通过卡片右上角设置齿轮（`car_setting`，唤起官方 `WidgetSettingActivity`「编辑小组件」）或首页「配置小组件」自定义四个快捷车控槽位；不要绑定 2×2 小号（`MyWidgetProviderS`，无车控按钮）或 4×4 大号小组件（`MyWidgetProviderL`）。

支持车辆名称（`car_name`）、综合续航（`car_number` + `car_unit`）、C-DM 混动 / 纯电 / 燃油车型的电量与油量百分比或分项续航（`car_electric`、`car_oil`）、充电提示（`charging`）、车辆告警状态（`car_warning`，如「车窗未关」）及更新时间（`car_time`，兼容 `MM/dd HH:mm更新` 与 `HH:mm更新`）回读，并在未绑车覆盖层（`ll_nocar`）或空占位（`--`）可见时拦截车况。四槽 `icon_buttons`（`car_action1..4`）按官方灰底关闭态（`*_off`）与蓝底开启态（`*_on`）圆角图标识别七项车控：车锁（`lock_off` 已锁待解锁 / `lock_on` 已解锁待上锁）、空调（`air_off` / `air_on`）、发动机（`engine_off` / `engine_on`）、后备箱（`tailgate_off` / `tailgate_on`）、车窗（`window_off` / `window_on`）、天窗（`sunroof_off` / `sunroof_on`）与寻车（`find_car_off` / `find_car_on`），每槽绑定匿名 `FrameLayout` 内的同级进度条（`car_pb1..4`），且未初始化 XML 模板静态占位图（`engineer`、`lock`、`air`、`state`）保持排除以防误授权；同步穿戴控件图标时自动保留浅底深色前景双色角标的日间内部对比度。支持米家语音（`CHERY_EXTERNAL`：测试、切换车锁、上锁、解锁、空调、开启空调、关闭空调、发动机、启动发动机、关闭发动机、后备箱、打开后备箱、关闭后备箱、切换车窗、开窗、关窗、天窗、寻车）、OPPO 小布确认页与系统控制中心快捷磁贴（车锁、空调、发动机、后备箱、车窗、天窗、寻车），所有外置品牌车控均需确认并在执行前先触发官方刷新核对。穿戴端 Watch APK `0.6.7` 已内置全部七项动作标签与图标；已发布 Vela RPK `0.6.7` 现可直接展示车锁、空调、后备箱、车窗、寻车五项动作，Vela 源码已同步补齐发动机与天窗开关支持供后续穿戴版本更新。

奇瑞汽车官方 App 签名证书 SHA-256 为 `70b10e925619c61534ca4ca8e71e6008b7e8208885b72a1cb920c8c9635fdac6`（仅校验包名与厂商签名证书，不硬性限制官方 App 版本号）。APK 含 native 壳保护，登录后的官方小组件真实回读、卡内设置页配置回执、穿戴通信及实车动作仍待车主在安全环境下验证。

## 阿维塔 v1

官方 App 4.9.3（129，`com.avatar.buyer.client`），支持官方 4×2 车控小组件 `com.avatar.car.ui.widget.CarWidgetProvider`（布局 `widget_car`）；不要绑定 2×2 纯展示小组件（`CarWidgetSmallProvider`）。支持综合续航（`tv_drive_km` + `tv_drive_p_km`）、纯电/增程分项续航（`tv_electric_drivekm` / `tv_oil_drivekm`）、电量百分比（`tv_power_percent`）、驻车/哨兵/车控提示与更新时间回读，并在未登录层（`rl_no_login`）可见时拦截车况。四槽 `icon_buttons`（`iv_control_1..4` + 同级进度条 `loadingPb1..4`）识别车锁、空调、车窗、后备箱、前备厢、寻车六项车控（电动平开门因 48×48 轮廓与车窗过近且语义非侧滑门保持排除，蓝牙钥匙、电动尾翼、充电口盖保持排除），兼容无显式刷新按钮卡片在 120 秒新鲜车况窗口内的控车校验。官方签名证书 SHA-256 为 `2378587d71f6feb44575567889367c16d34112844d6cb52b62ffefb10197b596`。

## 小鹏汽车 v2

官方 App 5.25.0（10885，`com.xiaopeng.mycarinfo`），支持新版 4×2 车控小组件 `com.xiaopeng.common.car.widget.provider.WidgetProviderWideV2`（同时兼容 `widget_wide_v2`、`widget_wide_v2_light`、`widget_wide_v2_night` 三套昼夜布局，最低手机版本 `203`）；不要绑定旧版 V1 4×2（`WidgetProviderWide`）或 2×2 小组件。支持车牌/车名（`plate_number`）、纯电及鲲鹏超级增程综合与油电分项续航（`odometer_info`、`tv_super_charge`、`tv_super_fuel`）、电量百分比与进度条（`charge_soc` / `charge_seekbar`）及更新时间（`calender`）回读，自动过滤车型图加载失败占位控件（`img_reload`）及未登录/无车层。四槽 `icon_buttons`（`ic_widget_1..4`）识别车锁（含双锁按钮车型独立解/闭锁）、空调、极速降温、极速升温、智能除味、车窗、后备箱、哨兵模式、钥匙启动（`ic_widget_ble_start*` 无状态单点车控）、寻车十项车控（家充桩/能耗报告跳转入口、侧滑门及需卡内二次点击的远程启动 `ic_widget_remote_start_close` / 临停锁车保持严格排除）。官方签名证书 SHA-256 为 `162fb40e0725bcfcc0932a4d6bcd9606973b6443ebe1d2fa84ae735867286ee7`。

## MG v1

官方 App 2.3.1（153，`com.saicmotor.mg`，MG Live），支持官方 4×2 中号小组件 `com.saic.modulewidget.MiddleAppWidget`（布局 `middle_app_widget`，绑定后自动拉起官方 `WidgetConfigureActivity` 配置页）；不要绑定 2×2 小号组件（`SmallAppWidget`）。支持车型标题（`tv_middle_widget_title`）、综合续航（`tv_middle_widget_mileage`）、电量百分比（`tv_middle_widget_battery_level`）与新增 `fields.fuelPercent` 油量百分比（`tv_middle_widget_fuel_level`，避免纯数字油量被误解析为公里）及更新时间回读，自动拦截未登录层与「车型适配中 待开放」（`ll_middle_widget_vehicle_g25`）状态。四槽 `icon_buttons`（`rl_middle_widget_control1..4` / `iv_middle_widget_control1..4`）兼容 `middlewidget_*` 与 `appwidget_icon_*` 两套矢量/位图资源并自动隔离 `*_disable` 灰态不可用图标，识别车锁、空调、后备箱、车窗、方向盘加热、寻车六项车控。官方签名证书 SHA-256 为 `fbba64c01fc3727f4861ded7ab0796f2dcf05b87bdda8799c897ec9e168e32db`。

## 小米汽车 v1

官方 App 2.11.2（26120810，`com.mi.car.mobile`），支持官方 4×2 中号小组件 `com.mi.car.mobile.homewidget.HomeWidgetMiddleProvider`（同时兼容标准 `home_widget_middle_layout` 与小米系统 `home_widget_middle_layout_mi` 布局）；不要绑定 2×2 小号组件（`HomeWidgetSmallProvider`）。支持主读数在「续航里程（`km`）」与「电量百分比（`%`）」两种官方显示模式间自动切换解析，同时支持增程纯电/燃油分项续航（`tv_car_ev_mile` / `tv_car_fuel_mile`）、挡位/车位状态（`tv_car_status`）、充电提示与中英文相对时间（含 `Updated just now`）回读，并在未登录层（`fl_no_login`）、维修保养信息层（`ll_car_info_maintenance`）或未初始化四把静态锁模板态下自动拦截。四槽 `icon_buttons`（`fl_car_control_first..fourth`）识别车锁、空调、后备箱、前备厢、除霜、哨兵模式、车窗通风、车窗、寻车九项细线条矢量图标（自动隔离 `*_disable` 灰态图标；充电口与远程启动保持排除；实车验证前备厢与后备箱支持同槽位自动二次点按后台直达、并在 `tv_widget_warning_desc` 瞬态提示替换时间栏期间保持穿戴端车况不断流，解锁则按官方安全机制拉起小米汽车 App 完成二次确认）。官方签名证书 SHA-256 为 `b66337476ba58a70c33841fbc652c67e6a385c3d166b8ae4c9142109245b6504`。

## 长安启源 v1

官方 App 4.1.0（41000，`com.changan.oushangCos1`），支持官方 4×2 中号车控小组件 `com.changan.qiyuan.widget.CarMediumWidgetProvider`（布局 `carin_call_medium_widget`）；不要绑定 2×2 小号或 4×4 大号小组件。支持车名（`tv_car_name`）、纯电与数智插混/增程综合续航（`tv_remaining_distance`）、油电分项续航（`tv_remaining_power` / `tv_remaining_fuel`）、电量百分比与进度条（`tv_power_percent` / `pb_power_percent`）、车况告警（`widget_tv_state`，如「车锁未关」）及点号/斜杠更新时间（`tv_update`）回读，并在未登录（`layout_login`）或无车引导层（`layout_without_car`）可见时拦截车况。四槽 `icon_buttons`（`widget_bt1..4_container`）基于 `ProviderUtils` 实测图标表识别车锁、空调、寻车、车窗、后备箱、天窗、除霜除雾、空气净化、极速降温、极速升温、哨塔模式十一项车控（编辑页专用 `*_selected` 灰态图标与主副驾座椅加热/通风保持排除）。官方签名证书 SHA-256 为 `09bd0c258f8d24b0e07930a6018f35d939f63edb97970bb30ba03e81c52b6520`。

## 沃尔沃 v1

官方 App 5.71.0（2609224，`cn.volvo.vcc`），支持官方 4×2「我的爱车状态」小组件 `cn.volvo.vcc.volvo_widgets.provider.CarAppWidgetMediumSizeProvider`（布局 `car_app_widget_card_size42`）；2×2 小号（`CarAppWidgetSmallSizeProvider`）、4×4 大号（`CarAppWidgetLargeSizeProvider`）与家充桩卡片（`MyWidgetProvider`）暂不作为默认绑定目标。支持车名（`carNameTv`）、油电双续航（`fuelDistanceTv` / `batteryDistanceTv`）、油电百分比（`fuelPercentTv` / `batteryPercentTv`）、车辆位置（`addressTv`）及更新时间（`updateTsTv`）回读，并在异常/未绑定层（`abnormalStateLayout`）可见时拦截车况。六槽 `icon_buttons`（`rcLockLayout`、`rcUnlockLayout`、`rcStartLayout`、`rcClimateLayout`、`rcAirPurifierLayout`、`rcMapLayout`）识别闭锁、解锁、发动机、空调、空气净化、车辆位置六项车控（充电口槽位 `rcChargeBtn` 暂未映射）。注意该版本 `AndroidManifest.xml` 中三个爱车小组件 Provider 声明了 `android:exported="false"`（由系统 `AppWidgetService` 托管派发），且 APK 经梆梆安全（`com.secneo.apkwrapper`）加固；真机系统枚举绑定、按钮点击 `PendingIntent` 行为、登录后的官方小组件真实回读、穿戴通信及实车动作仍待车主在安全环境下验证。官方签名证书 SHA-256 为 `79dac1c5424a1d74212b687f427997f49729000cdab636c1ea41b4b9ac2df73b`。

## 极越汽车 v4

[极越 07/01 规则](jiyue.json) 适配极越 App 3.4.0（30400）的 4×2 组件 `VehicleWidgetTwoAndFour`，最低手机版本 0.7.3（203）。v4 基于真机快照与官方昼夜布局补齐远程空调图标（`ic_air_close` / `ic_air_open` 及 `*_night`）与米家语音空调指令，使用统一长期公钥（`kid=50d365f3cdc03364`）签发 `brand-packs/jiyue-v4.brandpack`（提供[脱敏预览图](assets/jiyue/v4/preview.webp)，保留 `jiyue-v2.brandpack` 与 `jiyue-v3.brandpack` 供旧版兼容与平滑升级校验）。

- 从已登录且有更新时间的卡片读取纯电续航和可见电量进度。进度条换算值尚未与车辆 SOC 独立核对。
- 按实际图标识别车锁、空调、尾门、鸣笛寻车、充电口盖和车窗透气。槽位容器名称可能与实际按钮不一致，灰态（`ic_widget_*_disable`）与未知图标不做近似匹配。
- 米家手动场景使用 `JIYUE_EXTERNAL:` 前缀，后接 `TEST`、`LOCK`、`UNLOCK`、`CLIMATE`、`CLIMATE_OPEN`、`CLIMATE_CLOSE`、`FIND`、`TRUNK`、`TRUNK_OPEN`、`TRUNK_CLOSE`、`CHARGE_PORT_OPEN`、`CHARGE_PORT_CLOSE`、`WINDOW_VENT` 或 `WINDOW_CLOSE`。先用 `TEST` 验证通知接收。实际车控仍需手机确认。
- 穿戴端 0.6.8（132）支持五项。旧版会忽略充电口盖。充电口盖的准备请求必须带开关方向，执行需要确认令牌。

## 暂缓接入品牌说明（埃安）

- **埃安**（`com.gacne.www` 3.9.26 / 236）：全部三个 `AppWidgetProvider`（`MiddleAppWidget`、`NormalAppWidget`、`SmallAppWidget`）均声明 `android:exported="false"` 且无 `android:configure` 配置入口；其 4×2 车控区采用 `GridView`（`@id/gv_feature`）+ `RemoteViewsService`（`ActionButtonListService`）集合视图渲染，所有按钮复用同一子项 ID（`fl_btn_bg` / `iv_img`）并通过 `PendingIntentTemplate` 派发，不兼容第三方 `AppWidgetHost` 静态槽位指纹与点击绑定。

## 签发与资源校验

1. 规则位于 `brand-packs/<品牌>.json`，图标与预览图位于 `brand-packs/assets/<品牌>/v<版本>/`（单图不超过 128 KiB，图标为 256×256 WebP/PNG，手机端校验真实格式、尺寸和 SHA-256）。
2. 使用仓库外部私钥运行 `scripts/sign-brand-pack.ps1 -Rules <规则> -Key <私钥> -Output brand-packs/<文件> -AssetsRoot brand-packs/assets` 签发；私钥不得入库或进入网站、安装包和日志。
3. 运行 `scripts/build-brand-center.ps1 -Key <私钥>` 生成 `artifacts/brand-center/` 的 `brands/catalog.json`、版本目录和 `.well-known/assetlinks.json`；加上 `-WebsiteRoot <官网仓库>` 会直接同步到官网 `public/`。不带 `-Key` 时复用现有签名包，仅重新复制资源和生成目录/App Links。
4. 官网构建前后运行 `scripts/verify-brands.mjs`，校验目录结构、签名包 payload 与目录字段、图标摘要、预览图和 App Links。手机单元测试 `BrandCenterTest` 覆盖 schema 2 解析、图标校验、目录严格解析、深链解析以及深蓝/长安语音命令。

## 验证边界

- 手机、Watch、Vela 与 Lite 的既有模拟器/协议测试覆盖签名校验、车况读取、按钮识别、确认目标失效、防重放和穿戴回执。新增品牌资源中心与语音路由由单元测试覆盖；官网通过本地构建和预览路由验证。
- 以上均不等于真实账号登录后的官方小组件回读、云端刷新、实体穿戴通信或实车动作结果；这些项目仍需车主在安全条件下逐项确认。
## 荣威 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：上汽荣威官方小组件车控需跳转荣威 App 前台执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅完成控车。

官方 App 3.4.1（202601210，`com.saicmotor.tocapp`），仅支持官方 4x2 中号小组件 `com.rm.module.widget.rw.MiddleAppWidget`（布局 `middle_app_widget`）。与上汽名爵 MG Live 共用同源的 4x2 布局结构与 view ID 体系，支持综合续航、油电双百分比、车辆名称与分钟精度更新时间，以及车锁、空调、后备箱、车窗、方向盘加热、闪灯鸣笛/寻车六项车控（自动隔离 `*_disable` / `*_unauth` 灰态及未授权图标），并接入米家语音（`ROEWE_EXTERNAL`）与快捷磁贴。v2 使用统一长期公钥（`kid=50d365f3cdc03364`，最低手机版本 0.7.3 / `203`）签发 `roewe-v2.brandpack`（保留 `roewe-v1.brandpack` 供旧版兼容与平滑升级校验）。官方 APK 额外提供的座椅加热、座椅通风、一键备车留待后续版本扩展。

荣威官方 App 签名证书 SHA-256 为 `b9b77c274332f1b0ce15fdfbaa4d1c36ee773ed94458ec013d06b6ee94aae99c`。`MiddleAppWidget` 与 `SmallAppWidget` 均为 `exported=true`（配置页 `WidgetConfigureActivity` 为 `exported=false`，需通过系统配置页绑定）。

## 萤火虫 v1

官方 App 2.11.0（21100，`com.nio.fy`），支持官方 4x2 中号小组件 `com.nio.rb.app.widget.RbAppWidgetProvider2x4`（布局 `rb_aw_widget_layout_2x4`，与乐道同源）。请先在萤火虫 App 登录并绑定车辆，再在口袋车控添加 4x2 中号小组件；不要绑定 2x2 小号状态或车控组件。支持纯电续航、电量百分比、车名及分钟精度更新时间回读，四槽 `icon_buttons` 识别车锁、空调、后备箱、车窗、寻车、车辆守卫六项车控（排除直线召唤与一键备车），接入米家语音（`FIREFLY_EXTERNAL`）与快捷磁贴。

萤火虫官方 App 签名证书 SHA-256 为 `6bc59b73394f7271b92ce3116723179283abdc393b2daa4878775abefd117cd9`（与乐道一致）。APK 经梆梆加固，登录后的真实回读、点击行为与实车响应待车主在安全环境下验证。

## 智己汽车 v1

官方 App 3.3.0（261216142，`com.immotors.lapp`），支持官方 5x2 中号小组件 `com.immotors.vehicle.widget.AppWidgetNormal`（布局 `vehicle_widget_normal`，初始占位布局 `vehicle_widget_init`）。支持纯电续航、电量百分比、车辆昵称、维护状态与分钟精度更新时间回读；双 `ImageButton` 切换槽位（`vehicle_widget_ic_*`）识别车锁、空调、寻车鸣笛三项远程车控（排除蓝牙钥匙），接入米家语音（`ZHIJI_EXTERNAL`）与快捷磁贴。

智己汽车官方 App 签名证书 SHA-256 为 `15109ff456060db7f035bdd6c8d22f785e7f062da4e823b2c6e4901559baae8a`。APK 经梆梆加固，`lock_n`/`lock_c` 语义、真实回读、点击行为及实车响应待车主在安全环境下验证。

## 红旗 v1

> **后台保活提示（支持后台直控）**：车主实测确认，只要将「**红旗智联**」App 保持在手机后台运行（建议在系统多任务锁定并设为电池无限制），点击官方小组件按钮即可直接在后台下发车控指令；若后台进程被系统清理，官方组件才会回退跳转红旗智联前端。

官方 App 6.1.01（2026120213，`com.sunao.qm.qm_android`，红旗智联），支持官方 4×2 车况车控小组件 `com.qiming.hqzl.control.appwidget.VehStateAppWidget4x2Provider`（布局 `control_app_widget_veh_state_4x2`，同时兼容 `control_app_widget_veh_state_4x4`）；不要绑定 2×2 小号组件（`VehStateAppWidgetProvider`，无车控按钮）。红旗智联将总续航（`tv_value` + `tv_km`）、油电分项续航（`tv_percent_e*` / `tv_percent*`）与更新时间（`tv_time`）以定制「奇淼体（`Qimiao Type`）」渲染为透明 `Bitmap` 写入 `ImageView`，由手机端内置 `BitmapTextReader` 纯本地识别并结合原生油电 `ProgressBar`（`progress_percent_e*` / `progress_percent*`）同步总续航、纯电/燃油续航与百分比、充电/告警提示、分钟精度时间（含非数字相对时间位图摘要锚定）及车型渲染图（`iv_car_4_2` / `iv_car`），自动拦截访客引导层（`iv_visitor`）与 `--` 空占位条。统一 11 槽 `icon_buttons` 同时兼容红旗 2.0 四槽自定义区（`item_1..4`）、红旗 1.0 五槽区（`btn_lock` / `btn_air` / `btn_engine` / `btn_window` / `btn_find_car`）与 E-QM5 双槽区（`btn_eqm5_lock` / `btn_eqm5_air`），识别车锁、空调、发动机、车窗（含透气态关闭）、后备箱、天窗、充电口盖、哨兵模式、授权驾驶、寻车共十项车控，接入米家语音（`HONGQI_EXTERNAL`）、OPPO 小布确认页与快捷磁贴。

红旗智联官方 App 签名证书 SHA-256 为 `92d90f16d159a838317f42347efbab5cc361b6f2701c42a9227ffd2b0f1d8eae`。该版本 `AppWidgetProvider` 声明 `android:exported="false"`（由系统 `AppWidgetService` 托管派发），且 APK 经梆梆加固；更多车型与固件版本下的实车表现仍请车主在安全环境下确认。

## iCAR v1

官方 App 6.5.5（60655，`com.chery.icar`，奇瑞 iCAR），支持官方 4×2「快捷车控」中号小组件 `com.ldk.vehicle_control.appwidget.widget.MyWidgetProviderM`（布局 `my_widget_layout_m`，同时兼容 4×4 `my_widget_layout_l` 双能源进度条）；不要绑定 2×2 小号小组件（`MyWidgetProviderS`，无车控按钮）。建议在系统多任务锁定 iCAR App 后台运行以保持后台广播响应，若个别机型或系统限制后台广播可按需在「授权确认」中开启「允许跳转官方 App 执行」。

支持车辆名称（`car_name`）、车型图（`iv_car`）、总续航（`car_number` + `car_unit`）、纯电与增程车型的电量/油量百分比或分项续航（`car_electric` + `pb_electric`、`car_oil` + `pb_oil`）、告警提示（`car_warning`，如「车窗未关」）及分钟精度更新时间（`car_time`）回读，并在未绑车覆盖层（`ll_nocar`）或空占位（`--`）可见时自动拦截。四槽 `icon_buttons`（`car_action1..4` + `car_pb1..4`，前缀 `ldk_rke_`）利用开闭态「空心线框 vs 实心填充」异构轮廓兼容官方深黑/深灰/深蓝/浅白/红框五种背景配色，识别十项车控：车锁（`icon_lock_close_x` / `icon_lock_open_x`，未初始化四槽重复锁图标自动抑制）、空调、后备箱、车窗、天窗、发动机、快速降温、快速升温、除霜与寻车，排除官方 `WidgetManager` 过滤项及主驾单门解锁；支持米家语音（`ICAR_EXTERNAL`）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `fae0a253de61cbf7923fe46fdaa72c0bbc7ba5edcf6146d684dcb1c82a7c3c0b`。

## 东风奕派 v1

> **平台差异提示（DF 后台直控 / 华为乾崑 DH 前台跳转）**：东风奕派常规 `DF` 平台车型官方小组件通过 `PendingIntent.getBroadcast` 后台静默直控（建议将东风奕派 App 锁定后台运行；DF 后备箱在 5 秒内收到「请确保车辆周边安全后再次点击」提示时支持二次点击确认）；华为乾崑 `DH` 平台车型（如奕派 008 乾崑版等）官方按钮通过 `episapp://` 协议跳转前台执行，车主可在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**。

官方 App 2.2.1（58，`com.dfmc.dfpv.sapp`），支持官方 4×2 中号车控小组件 `com.szlanyou.quickcontrol.widget.MiddleWidget`（布局 `quickcontrol_app_middle_widget`）；不要绑定无车控按钮的 2×2 `SmallWidget` 或布局容器不同的 4×4 `BigWidget`。刷新动作精确绑定 `llTime` 时间行后台刷新广播（避开外层跳主页的 `llRefresh`），支持车辆名称（`tvName`）、车型图（`pic`）、常态续航（`tvEndurance`）、充电态容器（`llIsRechargeMiddle`「充电中」标签 + `tvMiddleElectricQuantity` 电量百分比）及分钟精度时间（`tvTime`）回读；当 `tvTime` 临时切换为「正在执行…指令」时自动进入加载保护态，切换为「请确保车辆周边安全后再次点击」或「…指令执行完成/失败/超时」等瞬态回执时自动保留上次有效车况且不阻塞二次点击。四槽 `icon_buttons`（`llButton1..4` + `iv1..4`，前缀 `quickcontrol_`）按灰态关闭与青色开启原图识别七项车控：车锁、后备箱、空调、车窗、遮阳帘、远程启动与寻车（排除临停模式、位置灯常亮开关与蓝牙跳转入口），接入米家语音（`YIPAI_EXTERNAL`）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `717b787a70077c6b5707a6ad933401e0e9b0cf85beac387e1358b3c57cbb4226`。

## 极狐 v2

> **后台保活提示（`:widget_system` 独立进程）**：极狐官方小组件在独立进程 `:widget_system` 下运行 `WidgetForegroundService` 并通过 `ACTION_MANUAL_REFRESH` / `ACTION_SERVICE_DATA_UPDATE` 广播同步车况，建议在系统多任务锁定「**极狐**」App 并设为电池无限制以保持后台直控响应；若个别机型点击确认后需要拉起极狐前台，可在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**（引擎会在完成卡内二次确认点击后再衔接前台拉起）。

官方 App 3.4.37（334，`com.bjev.arcfox`），最低手机版本 0.7.1（201，推荐搭配最新手机端），支持官方 4×2 远程车控小组件 `com.arcfox.widget.RemoteControlWidgetProvider`（布局 `control_vehicle_widget`）。极狐卡片布局不含独立更新时间 `TextView`，通过 `timePolicy: "host_observed"` 以宿主真实收到有效车况 `RemoteViews` 的时刻作为同步时间锚点（显示 `同步于 HH:mm`，并在卡内二次确认遮罩弹出/收起且遥测未变化时保持原时间戳不伪造刷新）；同时从合并文案 `tv_millage_info`（如 `电量 85%  520km`）提取唯一电量百分比与纯电续航，同步车辆名称（`tv_vehicle_model`）、车型封面（`iv_car_cover`）与操作反馈条（`tv_widget_feedback`），自动拦截初始未登录层（`rl_initial`）与 `电量 --%  --km` 空占位。

四槽 `icon_buttons`（`action_lock` / `action_air` / `action_window` / `action_find`）结合槽位文本标签（`tv_action_lock` / `tv_action_air` / `tv_action_window` / `tv_action_find`）与 `ic_widgets_*` 图标精确识别车锁、空调、车窗与寻车开关方向；点击任一车控后由 `confirmOverlay` 状态机等待卡内确认遮罩（`layout_confirm_overlay`）可见、核对确认标题（`tv_confirm_title`）与待执行动作关键字一致后自动补点 `action_confirm_submit`（超时或取消时自动点击 `action_confirm_cancel` 复位遮罩）。接入米家语音（`ARCFOX_EXTERNAL`：测试、切换车锁、上锁、解锁、空调、开启空调、关闭空调、切换车窗、开窗、关窗、寻车）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `380af38c43652169f3be47391324537c76c69437ee74184cb3b3c7881b0bbd95`；因 APK 经百度加固，登录态下各车型的按钮开关文案变体及确认后后台广播表现仍请车主在安全环境下实车确认。

## 广汽埃安 v2（`aion-v2.brandpack`）

> **使用条件标记（`foregroundLaunch: true`）**：广汽埃安官方 `MiddleAppWidget` / `NormalAppWidget` 的 `GridView` 虽通过 `PendingIntent.getBroadcast`（`action_item_click_*`）派发点击（因此快照探针记录 `redirectedToOfficialApp: false`，且 APK 经腾讯乐固加固遮蔽），但多台真机实测与诊断黑匣子（`2XXQ` / `4E62` / `VYYN` / `W6FM` / `5WWE`+`9UPS`）证实：在未连接原厂银基蓝牙钥匙走远程网络控车或官方进程后台休眠时，埃安收到广播后会拉起官方 App 前台并弹出二次确认（「确定 / 立即执行」）。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予双端后台弹出界面/悬浮窗权限；在**手机解锁状态下配合座舱、穿戴、语音或系统快捷磁贴**即可顺畅衔接前台执行（Android 14+ 开启 Shizuku 增强后支持虚拟屏接力，纯后台无感靠近钥匙默认禁用，建议使用广汽埃安 App 内置原厂蓝牙钥匙）。

官方 App 3.9.26（236，`com.gacne.www`），支持官方 4×2 车控小组件 `com.gacne.www.main.widget.MiddleAppWidget`（布局 `middle_app_widget`，同时兼容带车型大图 `iv_car` 的 4×4 布局 `normal_app_widget`）；不要绑定无车控按钮的 2×2 `SmallAppWidget`。

支持纯电续航（`tv_mileage` + `tv_mileage_unit`）、电量百分比（`tv_show_progress`）与电量进度条（`p_bar_charge`）、分钟精度更新时间兼刷新胶囊（`tv_refresh`）以及功能配置入口（`iv_edit_capability`）回读，并在切换至未登录/未绑车空态布局（`middle_app_empty_widget` / `vgContainer` / `tv_start_hyper`「开启埃安便捷生活」）或 `--` 占位时自动拦截。右侧车控区采用 `GridView`（`gv_feature` + `ActionButtonListService` 集合子项 `fl_btn_bg` / `iv_img`），由手机端引擎按集合索引展开槽位并通过 `AdapterView.performItemClick` 触发 `PendingIntentTemplate` 广播及 `+180ms` 前台接力拉起，识别十项车控：车锁（`ic_lock_open` / `ic_lock_close`）、空调、车窗、透气模式、后备箱、天窗、远程启动（启动/下电）、一键备车、杀毒净化与寻车（含闪灯/鸣笛），排除电池管理、查看车况、遥控泊车与一键救援等纯页面入口；接入米家语音（`AION_EXTERNAL`）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `0a9f1e55cade8a0a8e36570b67391e1f5b23e4655d450446f213a3b884a6e66d`。

## 广汽传祺 v2

官方 App 6.3.2（600302，`com.cloudy.component`，同时兼容 6.3.0 / 6.3.1 / 6.2.4 等同签名版本），支持官方 4×2 车控微件 `com.ds.widget.ui.widget.SecondWidget`（布局 `widget_second`，同时兼容 4×4 `widget_first`）；不要绑定无车控按钮的 2×2 `ThirdWidget`。建议在系统多任务锁定「**广汽传祺**」App 后台运行以保持 `second_update_status` 与 `click_event_4_4` 后台广播静默响应，也可点击卡片右上侧六边形设置按钮（`iv_setting`）拉起官方「组件设置」（`WidgetSettingActivity`）自定义卡片背景与四个快捷车控槽位。

支持续航里程（`tv_remain_voyage_course`，纯燃油或未上报续航车型显示 `无 km` 时自动切换为无续航直控车况）、分钟精度更新时间（`tv_refresh_time`）兼刷新触发区（`ll_refresh` / `refresh_progress`）、实车图片（`iv_car_img`）以及 4×4 停车位置（`tv_address`）回读，并在未登录/未绑车空态层（`layout_empty`「开启您的传祺之旅」可见或 `rr_back_ground` 隐藏）及 `--` 占位时自动拦截。右侧四槽 `icon_buttons`（`iv_01..04` / `icon_01..04` / `progress_01..04` / `tv_01..04`，前缀 `ic_widget_`）结合 13 张透明动作图标与明确方向文字标签识别七项车控：独立解锁（`ic_widget_unlock`）、独立上锁（`ic_widget_lock`）、空调（`ic_widget_air_ice` 制冷 / `ic_widget_air_hot` 制热 / `ic_widget_air_close` 关空调）、发动机（`ic_widget_engine_open` 启动 / `ic_widget_engine_close` 熄火）、后备箱（`ic_widget_hatch_open` / `ic_widget_hatch_close`）、车窗（`ic_widget_window_open` / `ic_widget_window_close`）与寻车（`ic_widget_horn` 鸣笛 / `ic_widget_light` 闪灯），排除 XML 模板白底静态占位图（`ic_widget_control_icon_*`）；接入米家语音（`TRUMPCHI_EXTERNAL` 共 16 条分方向与通用口令）、OPPO 小布确认页、系统快捷磁贴及通用蓝牙靠近钥匙联动。官方 App 签名证书 SHA-256 为 `5b6d24594def20700c289f470e99b38645e70df72b23e3096bb7a2b787a41894`。

## 上汽大众 v1

官方 App 5.3.0（325，`com.svw.sc.mos`，注意与一汽-大众独立 App 区分），支持官方 4×2 桌面车控小组件 `com.svw.sc.mos.main.appwidget.AppWidgetProvider2x4`（初始布局 `mos_layout_widget2x4`，同时兼容新版动态布局 `mos_layout_widget2x4_new`）；不要绑定无车控按钮的 2×2 `AppWidgetProvider2x2`。建议在系统多任务锁定「**上汽大众**」App 后台运行以保持 `GOD_DAVID_REFRESH` 与 `GOD_DAVID_GTIDVIEW` 后台广播静默响应。

支持五类动力车况子面板回读（新版 F 系/Pro `layout_mos_f` 总续航与油电分项续航及「充电中」提示、MOS 纯电 `layout_mos_ev` 续航与电量、MOS 燃油 `layout_mos_fv` 续航与油量进度条、MOS 插混 `layout_phev_mos` 油电双续航与进度条、早期非 MOS `layout_non_mos` 剩余电量百分比）、实车图片（`img_widget_f_car_img` / `img_widget_car_img` / `img_non_mos`）及分钟精度斜杠更新时间（`tv_widget_time`，如 `更新于10/16 14:00`）兼左上角徽标刷新触发区（`widget_refresh`），并在未登录/未实名/未绑车提示（`tv_widget_not_login`）或加载校验态（`tv_widget_data_loading_progress` / `tv_widget_information_verification_in`）及 `- -/- - - -:- -` 占位时自动拦截。车控区同时兼容三套互斥面板共 10 个槽位（银基四槽 `fl_lock`/`fl_air`/`fl_star`/`fl_horn`、F 系右侧卡片按钮 `img_widget_f_car_lock`/`img_widget_f_car_air`/`img_widget_f_car_flash`、双胶囊栏 `layout_widget_bottom_Left`/`layout_widget_bottom_right`/`layout_widget_bottom_right_close_air`），支持日间与深色模式图标及胶囊方向文案识别四项后台车控：车锁（`mos_widget_car_lock_close` / `img_widget_f_lock` 闭锁态点击解锁，`mos_widget_car_lock_open` / `img_widget_f_unlock` 开锁态点击上锁）、空调（开启/关闭）、发动机（`mos_widget_car_star_close` 启动 / `mos_widget_car_star` 熄火）与寻车（闪灯鸣笛），自动排除遥控泊车（`img_widget_f_car_rpa`）及充电地图、智慧加油、车辆位置、社区等前台跳页入口；接入米家语音（`SVW_EXTERNAL` 共 11 条指令）、OPPO 小布确认页、系统快捷磁贴及通用蓝牙靠近钥匙联动。官方 App 签名证书 SHA-256 为 `21dcf0c4c803242c512d8dea201c96a1d74e46751fbc888efa651838cb8825c0`。

## 五菱汽车 v3（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：五菱官方车控小组件点击车控槽位需拉起五菱汽车 App 执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅控车。

官方 App V8.2.27（1966，`com.cloudy.linglingbang`），支持官方 4×2 车控小组件 `com.cloudy.linglingbang.app.widget.provider.CarWidgetControl4x2`（布局 `layout_car_widget_control_4x2`、`layout_car_widget_control_phev_4x2`、`layout_car_widget_control_fuel_4x2`，同时兼容 4×5 `CarWidgetControl4x5` 的纯电/插混/燃油三套布局）；不要绑定无车控槽位的纯展示组件 `CarWidget4x2` 或 `CarWidget2x2`。支持车辆名称（`tv_car_name`）、纯电/插混电量百分比与进度条（`tv_battery` + `bar_battery`）、纯燃油车型自动按标签切换为油量百分比（`剩余油量` + `bar_battery_fuel`）、4×5 纯电/混动续航（`tv_mileage` / `tv_hybrid_mileage`）与车型图（`iv_image`）及更新时间（`tv_time`，兼容 `下午 2:45` 与 `车况更新于：` 前缀）回读，并在无数据遮罩（`ly_control_no_data`）或 `--` 占位时自动拦截。四槽 `icon_buttons`（`ly_control_item_0..3` / `iv_control_icon_0..3` / `tv_control_name_0..3`）结合实时状态/动作文字标签（如 `已上锁`/`已解锁`、`车窗已关`/`车窗已开`、`开后备箱`、`双闪鸣笛`）与 `ic_travel_car_control_*` 透明图标双模识别车锁、空调、后备箱、车窗、天窗、远程启动、热车、清凉模式、双闪鸣笛九项车控，接入米家语音（`WULING_EXTERNAL` 共 20 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `1fcbb1295ae1575f1463dfd3d35d14e52b8556265a95eab90f9b297aa0ef5b3f`。

## 捷途汽车 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：捷途官方桌面车控小组件点击车控槽位需拉起捷途汽车 App 前台执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅控车。

官方 App 3.2.97（26121701，`com.jetour.traveller`），支持官方 4×2 桌面车控小组件 `com.jetour.traveller.androidwidget.MyWidgetProviderM`（布局 `my_widget_layout_m`，同时兼容 4×4 `my_widget_layout_l`）；不要绑定无车控按钮的 2×2 `MyWidgetProviderS`。支持车辆名称（`car_name`）、实车图片（`iv_car`）、综合续航（`car_number` + `car_unit`）、燃油与山海混动/纯电车型的油电分项续航与双百分比/进度条（`car_number1` + `car_oil` + `progress_oil`、`car_electric_km` + `car_electric` + `progress_electric`，并兼容紧凑单能源行 `car_oil_compact` / `car_electric_compact`）、车况告警（`car_warning`）及分钟精度更新时间（`car_time`）回读，并在未登录层（`ll_unlogin`）或无车层（`ll_nocar`）可见时自动拦截。底部胶囊四槽 `icon_buttons`（`car_action1..4` + `car_pb1..4`）识别车锁、空调、发动机、车窗、天窗与寻车六项车控，接入米家语音（`JETOUR_EXTERNAL` 共 15 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `70b10e925619c61534ca4ca8e71e6008b7e8208885b72a1cb920c8c9635fdac6`（与奇瑞同源厂商证书）。

## 梅赛德斯-奔驰 v2（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：梅赛德斯-奔驰官方大号小组件通过深链（`RemoteControlDeeplinkHandler`）拉起官方 App 执行远程车控。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅控车。

官方 App 1.72.3（3357，`com.daimler.ris.mercedesme.cn.android`），支持官方 5×3 大号车况车控小组件 `com.daimler.mycar.screen.appwidget.MBLargeAppWidget`（布局 `layout_app_widget_large_size`）；不要绑定 `app_widget_medium_*` 独立 ID 前缀的 5×2 `MBMediumAppWidget` 或无车控按钮的 2×2 `MBSmallAppWidget`。官方组件将车型名渲染为位图写入 `ImageView`（`app_widget_large_iv_vehicle_model`），由引擎通过车主状态组容器（`app_widget_large_rl_vehicle_status_group`）判定在线车况并自动拦截未登录/未绑车引导层（`app_widget_large_tv_default_title` / `app_widget_large_btn_bottom`）；同步续航里程（`app_widget_large_widget_tv_range`）、电量或油量百分比（`app_widget_large_widget_tv_tank`）、充电剩余时间（`app_widget_large_tv_end_of_charge`）与实车渲染图（`app_widget_large_iv_valid_vehicle`），采用 `timePolicy: "host_observed"` 记录宿主观测同步时间以兼容存量手机端（同时手机端 `BrandPack` 原生扩展 `15 分钟以前从车辆上同步` / `最近已从车辆上同步` 等相对同步时间格式）。底部五槽 `icon_buttons`（`app_widget_large_iv_deeplink_p1..p5`）按矢量轮廓与 16×16 摘要双重识别带投影快捷图标集（`ic_shortcut_vehicle_lock_shadow` / `ic_shortcut_windows_shadow` / `ic_remote_control_flash_shadow` / `ic_remote_control_horn_shadow` 等，自动排除无投影页面入口 `ic_shortcut_vehicle_lock`）及 `ic_remote_control_cn_*` 状态图标，覆盖车锁、空调预调温、辅助加热、发动机、车窗、天窗与闪灯/鸣笛双寻车槽位并存共七项车控，接入米家语音（`MERCEDES_EXTERNAL` 共 14 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `668272b9d2ce2626f69551d6c386ef3c3ee7990d18b81314a0202cdeec580509`。

## 别克 v1

官方 App 12.12.1（340，`com.buick`，iBuick），支持官方 4×2 桌面车控小组件 `com.example.drive_link_widget.widget.MyWidgetProvider`（布局 `layout_widget`）；不要绑定无车控按钮的 2×2 `MyLittleWidget`。官方 `MyWidgetProvider` 直接声明 `CLICK_ACTION_LOCK`、`CLICK_ACTION_UNLOCK`、`CLICK_ACTION_TEMPERATURE`、`CLICK_ACTION_VEHICLE_RESERVATION`、`CLICK_ACTION_FIND_CAR` 后台广播，建议在系统多任务锁定「**iBuick**」App 并设为电池无限制以保持后台直控响应。

支持车辆昵称（`text_nickname`）、实车图片（`car_blank_model`）、总续航（`text_endurance` + `text_endurance_km`）、纯电/插混与燃油车型的电量或油量（`tv_charging`、`tv_fuel`）及分钟精度更新时间（`text_update_time`）回读（v2 起不再读取 `tv_car_condition` 街道定位地址以避免位置隐私外露；官方 `layout_widget` 无独立刷新按钮，依赖官方后台自动推送回帧），并在未登录层（`no_login_s`「登录我的iBuick」）、未绑车层（`no_bind_s` / `text_no_bind`）或无数据层（`ly_no_data`）可见时自动拦截。底部五固定槽位 `icon_buttons`（`btn_lock` / `btn_unlock` / `btn_temperature` / `btn_vehicle_reservation` / `btn_find_car`）识别独立上锁、独立解锁、远程启动、空调与寻车五项后台车控，接入米家语音（`BUICK_EXTERNAL` 共 6 条指令）、OPPO 小布确认页、系统快捷磁贴及 `SEPARATE_BUTTONS` 通用蓝牙靠近钥匙联动。官方 App 签名证书 SHA-256 为 `b02ab85559279170451c1aceee62c53aa215af99086f22219b048fc57dad690d`。

## 星途汽车 v1（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：星途汽车官方桌面车控小组件点击车控槽位需拉起星途汽车 App 执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅控车。

官方 App 2.1.3（1103，`com.chery.exeed`），支持官方 4×2 桌面车控小组件 `com.lion.module_remote_car.view.page.appwidget.widget.MyWidgetProviderM`（布局 `my_widget_layout_m`，同时兼容 4×4 `my_widget_layout_l` 双能源进度条）；不要绑定无车控按钮的 2×2 `MyWidgetProviderS`。支持车辆名称（`car_name`）、实车图片（`iv_car`）、总续航（`car_number` + `car_unit`）、纯电/增程/混动与燃油车型的电量与油量百分比及进度条（`car_electric` + `pb_electric`、`car_oil` + `pb_oil`）、车况告警（`car_warning`）及分钟精度更新时间（`car_time`）兼刷新区（`ll_update` / `iv_refresh`）与配置页入口（`car_setting`）回读，并在未登录/未绑车层（`ll_nocar`）或 `--` 占位时自动拦截。四槽 `icon_buttons`（`car_action1..4` + `car_pb1..4`）兼容 `icon_vehical_popup_*` 与 `icon_control_*` 两套官方车控图标集，精确识别车锁（`vehical_popup_doorlock` / `control_lockcar_un` 闭锁态点击解锁，`vehical_popup_doorlock_un*` / `control_lockcar_on` 开锁态点击上锁）、空调、发动机、后备箱、车窗、天窗/遮阳帘、除霜、空气净化、哨兵模式与寻车十项车控，接入米家语音（`EXEED_EXTERNAL` 共 21 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `98ac41a66d28f1dc6649cd102399b2273e6a9c18cd6589acf227484113971c54`。

## 东风日产 v1（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：东风日产官方快捷车控小组件点击车控槽位需拉起东风日产 App 执行。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合米家/小布语音或系统快捷磁贴**即可顺畅控车。

官方 App 3.6.1（124，`com.szlanyou.nissaniov`），支持官方 5×2 车况车控一体小组件 `com.szlanyou.quickcontrol.widget.QuickControlWidget1`（车主态布局 `quickcontrol_app_widget_1`，未登录态独立布局 `quickcontrol_app_widget_blank`「开启NI的车生活」由布局校验自动隔离）；不要绑定无车况数据的 2×2 `QuickControlWidget2` 或无车控按钮的 2×2 `QuickControlWidget3`。支持纯电/燃油主续航与电量百分比（`textviewRange` + `textviewSoc`）、插混双续航（`textviewRangeEv` + `textviewRangeOil`）、可见态异常告警（`textviewIssue`，自动忽略默认 `INVISIBLE` 模板文本）、实车渲染图（`imageviewCar`）、右上角自定义设置入口（`buttonSetting`）及分钟精度更新时间（`refreshTime`）回读。底部四槽 `icon_buttons`（`layout1..4` / `imageview1..4` / `loading1..4` / `textview1..4`，前缀 `quickcontrol_`）结合图标与文字标签双模识别车锁（`ic_lock_off` 闭锁 / `ic_lock_on` 开锁）、空调、发动机、车窗、哨兵模式与闪灯鸣笛/车辆位置寻车六项车控（自动排除车辆状态、充电、添加行程与一键救援等非车控跳页项），接入米家语音（`NISSAN_EXTERNAL` 共 11 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `c11638482c33bcdad68d4a93af2f2ec4f3cda05080c72669485288aed6ca995f`。

## 启辰 v1（需跳转官方 App 执行）

> **使用条件标记（`foregroundLaunch: true`）**：启辰官方桌面快捷控车小组件（`ShortcutWidget1`）点击车控槽位通过 `PendingIntent.getActivity` 拉起 `com.szlanyou.iov.ui.SchemeJumpActivity`（`shortcut://shortcut_*`）前台执行控车与安全码校验，无后台控车广播 Receiver。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合座舱、穿戴、语音或快捷磁贴**即可顺畅控车（已自动停用后台无感蓝牙靠近钥匙）。

官方 App 3.6.5（365，`com.szlanyou.iov`，开发者与运营主体：东风汽车有限公司东风日产乘用车公司，备案号 `粤ICP备10218963号-28A`，技术研发：深圳联友科技有限公司），签名证书 SHA-256 为 `6d25e59fc0d24b0f128aa85cad351a81bb55a5c504d88ed1877e0a7b6f696742`。推荐绑定 4×2 车况车控一体小组件 `com.szlanyou.iov.shortcut.widget.ShortcutWidget1`（布局 `shortcut_layout_app_widget_1`）；请勿绑定无车况数据的 2×2 `ShortcutWidget2` 或无车控按键的 2×2 `ShortcutWidget3`。支持总续航（`tvMileage` + `km`）、纯电（`llEv/tvEvSoc`）、插混（`llHybrid/tvHybridSoc` + `tvHybridFuelGauge`）与燃油（`llOil/tvOilFuelGauge`）电量/油量百分比、异常提示（`tvAbnormal`）、实车渲染图（`ivCarPic`）及分钟精度更新时间（`tvCollectDate`，刷新区 `llRefresh/ivRefresh` + `progressBar`）回读，并在未绑车遮罩（`llNotBind`「开启精彩车生活」）可见时自动拦截。底部四槽 `icon_buttons`（`llFunction1..4` / `ivFunction1..4` / `tvFunction1..4`，前缀 `shortcut_ic_`）双模识别车锁、空调、车窗、寻车（闪灯鸣笛）与启动授权五项车控（自动过滤车辆位置、能源中心、优惠加油、一键救援与遥控泊车等纯页面跳转项）。

## 哪吒汽车 v1

官方 App 6.4.3（163，`com.hezhong.nezha`），支持官方 4×2 桌面「无忧车控组件」`com.hezhong.vehicle.appwidget.CarConditionAppWidgetProvider`（布局 `ve_appwidget_layout_car_condition`）；不要绑定无车控按钮的 2×2「能源管家组件」`EnergyHousekeeperAppWidgetProvider` 或「智能寻车组件」`Car360FindAppWidgetProvider`。支持总续航里程（`car_endurance` + `car_endurance_unit`）、纯电/增程电量与油量进度条（`progress_high` / `progress_low`、`oilmass_progress_high` / `oilmass_progress_low`）、实车图片（`iv_vehicle_logo`）及分钟精度更新时间（`tv_update_time`，`M月d日 HH:mm`）回读，并在未绑车覆盖层（`new_car`）可见或 `- -` 占位时自动拦截。底部四固定槽位 `icon_buttons`（`ll_full_lock` / `ll_ac` / `ll_trunk` / `ll_find_car` 对应 `iv_full_lock` / `iv_ac` / `iv_trunk` / `iv_find_car`，前缀 `ve_ic_appwidget_`）精确识别车门（`full_lock_closed` 闭锁 / `full_lock_opened` 开锁）、空调（`ac_closed` / `ac_opened`）、尾门（`trunk_closed` / `trunk_opened`）与寻车（`find_car_closed` / `find_car_opened`）四项车控，接入米家语音（`NETA_EXTERNAL` 共 11 条指令）、OPPO 小布确认页与系统快捷磁贴。官方 App 签名证书 SHA-256 为 `543470b49c4a5c1764ddb1b7082c0a9442718fea3439ad145239c849de060d1b`。（注：官方 6.4.3 使用 360 加固壳，未在静态字节码层验证点击是否前台跳转；如实车点击拉起 App，后续可在 v2 补标 `foregroundLaunch: true`。）

## 奇瑞QQ v1

官方 App 1.0.13（1111261113，`com.chery.app.qq`，签名证书 SHA-256 `22e5ab74e3da9a92688585140936bae3509f820e4eb5c44259f3d2fef901a664`），采用奇瑞 LDK 桌面小组件方案（4×2 `WidgetProviderM` / 布局 `widget_layout_m`，兼容 4×4 `widget_layout_l`；2×2 `widget_layout_s` 无控车按钮请勿绑定）。v1 标记 `foregroundLaunch: true`（需跳官方 App · 手机解锁态配合语音/快捷磁贴可用），支持总续航、油电百分比与进度条、充电状态、告警、车型图及更新时间同步，以及车锁、空调、后备箱/尾门、前备箱、车窗与寻车六项车控；`ctl_lock_off` 为闭锁图标（点击解锁）、`ctl_lock_on` 为开锁图标（点击上锁）。APK 经梆梆加固（`libDexHelper.so`），真车控车点击是否直接触发前台跳转及图标实测哈希待车主在安全条件下验证。

## 赛力斯蓝电 v2（`landian-v2.brandpack`）

- 对应官方 APK：`赛力斯蓝电` `1.5.1`（`versionCode=66`，`intl.seres.app.blue_e`），证书 SHA-256：`3bf42f1c21fd3be2689f8cf130347062353792e94abb5225513dd2c6a4c6c118`。
- 目标组件：`cn.seres.blue_e.vehicle.module.vehicle_widget.VehicleMediumWidgetProvider`（`vehicle_widget_medium` / `vehicle_widget_large`）。
- 试装适配：APK 使用梆梆加固，静态无法解包确认 `PendingIntent` 行为，默认未标记 `foregroundLaunch`，待真机实测确认；支持空调、车锁、车窗、闪灯与闪灯鸣笛五项车控。
- v2 车锁方向修正（FB-270101-UN88/UD2B）：官方图标按车辆当前状态命名，闭合挂锁 `lock_close` 表示已上锁（点击解锁，映射 `unlock`），开口挂锁 `lock_open` 表示已解锁（点击上锁，映射 `lock`）；v1 两者写反致锁态显示与官方相反、无感靠近/离开被反向锁态拦截，v2 已反转修正。

## 丰云行 v2（`fengyunxing-v2.brandpack`）

- 对应官方 APK：`丰云行`（广汽丰田）`6.36.1`（`versionCode=69361`，`com.yongyou`），证书 SHA-256：`b8169170d1d4bce693ca88a6a49b71bc236570d981df40f4d4659187c9c54737`。
- 目标组件：`com.yongyou.widget.LaunchWidget4x2`（`layout_widget4x2_internet_car_on`，兼容 `launch_widget_4x2` / `launch_widget_4x4` / `layout_widget4x4_internet_car_on`）。
- 真机快照实证：确认激活图标层为 `clickImage1..4T`（`clickImage1..4G` 隐藏），后台直控不拉起官方 App（`foregroundLaunch=false`）；v2 补齐云端动态位图（上锁、解锁、开空调、关空调）`digest16` 指纹识别，并移除 `lockLabels` 中泛化「车锁」以保留单键开闭锁图标方向判断。

## 一汽大众 v3（`fawvw-v3.brandpack`）

> **使用条件标记（`foregroundLaunch: true`）**：一汽大众官方 `CarWidget2x4Provider` 仅注册 `APPWIDGET_UPDATE` 刷新广播，无后台控车 BroadcastReceiver，点击车控按钮需拉起一汽大众 App 前台执行控车与安全校验（真机点击快照 `N3FJ` / `ZXJS` 及车主实测反馈确认 `redirectedToOfficialApp: true`；此前 `5ZBZ` 会话无控车点击记录才默认留 `false`）。请在口袋车控「授权确认」中开启**「允许跳转官方 App 执行」**并授予后台弹出界面/悬浮窗权限；在**手机解锁状态下配合座舱、穿戴、语音或系统快捷磁贴**即可顺畅控车（Android 14+ 开启 Shizuku 增强后支持虚拟屏接力，纯后台无感靠近钥匙默认禁用）。

- 对应官方 APK：`一汽大众` `4.29.1`（`versionCode=20261210`，`com.timanetworks.android.faw.vw.aftermarket.release`），证书 SHA-256：`34a1384ef1a4aa6837069d6147ba5dfd97affc65d0775b7735009a6148ccdbcf`。
- 目标组件：`com.faw.feature.mosc.business.lovecar.widget.CarWidget2x4Provider`，覆盖 `mdk_meb/mqb/phev/pko_widget_2x4` 与 `mos_cea_meb/mqb/phev_widget_2x4` 多套布局（旧代际 MOS 3.x `mos_love_car_*_widget_2x4` 官方原卡本身无远控按钮）。
- 槽位与状态映射（沿用 v2 实证）：确认 MOS CEA 单键「车锁」状态图标 `cea_ic_widget_locked`（闭锁图标）表示车辆当前已闭锁、点击执行解锁（`unlock`），`cea_ic_widget_unlock`（开锁图标）表示车辆当前未闭锁、点击执行上锁（`lock`），同时保留 MDK 分体双锁键 `ic_mdk_widget_unlock`（开锁）+ `ic_mdk_widget_locked`（上锁）；清理 `openLabels` 中性名词对空调/尾箱/通风在途开关图标的遮蔽，并补齐寻车鸣笛/喇叭与闪灯双槽共存标签识别。

## 北京越野 v1（`baic-v1.brandpack`）

- 对应官方 APK：`北京越野` `1.3.0`（`versionCode=10300`，`cn.com.beijingauto.offroad`，开发者：北京汽车销售有限公司），签名证书 SHA-256：`086849659ac67fc8e75fe34d2f948bae4fb298dc110a90566c51927d3ea9b696`。
- 目标组件：`com.baic.bjcarcontrol.widget.BJCarWidgetProvider`（4×2 布局 `bj_car_widget`）。
- 试装适配（未真机验证）：支持车辆名称（`tv_title`）、续航里程（`tv_autonomie`，自动规避右侧 `tv_km_total` 总里程表读数）、秒级精度更新时间兼刷新触发（`tv_update_time`）回读，并在占位/不支持车型层（`layout_placeholder`）可见时自动拦截；底部四固定槽位（`btn_unlock` / `btn_lock` / `btn_ac` / `btn_find_car` 对应 `ic_unlock` / `ic_lock` / `ic_ac` / `ic_find_car`，前缀 `icon_widget_`）支持独立开锁、独立落锁、空调开关（`ac` 默认开启 / `ac_h` 高亮关闭）与寻车四项车控，接入米家语音（`BAIC_EXTERNAL`）、OPPO 小布确认页、系统快捷磁贴与 `SEPARATE_BUTTONS` 通用蓝牙靠近钥匙。APK 使用 360 加固，Receiver 声明 `widgeturl-*` 广播 Action，默认未标记 `foregroundLaunch`，待真车验证。

## 东风风行 v1（`forthing-v1.brandpack`）

- 对应官方 App：`东风风行` `3.3.6`（`versionCode=40112`，`com.dflq.aifx`，开发者：东风柳州汽车有限公司），签名证书 SHA-256：`b5ecc5581d046581bf1a70a6e069db55408fb1a8ace3cd2e50309da1bf0c0d02`。
- 目标组件：`com.dflzm.dflzm.car.widget.CarWidget4x2`（4×2 布局 `widget_car_4x2`）。
- 试装适配（未真机验证）：基于星海 S7 真机脱敏快照（`NUYZ`，`redirectedToOfficialApp: false`，不跳官方 App 前台）构建；支持车系名称（`tv_car_main_series_name`）、续航里程（`tv_car_main_mileage_info` + `tv_car_main_mileage_unit`）、纯电/增程油电百分比与进度条（`tv_electric_rang` + `progress_electric`，以及可见时的 `tv_fuel_rang` + `progress_fuel`；纯电车型 `layout_fuel` 隐藏时自动隔离零值油量）、实车图（`img_car`）及分钟精度更新时间兼刷新触发（`layout_refresh` / `img_refresh` / `tv_update_time`，加载态 `progress_refresh`），未登录提示（`tv_no_data`）可见时自动拦截。底部四固定槽位（`lay_lock`/`img_lock`、`lay_trunk`/`img_trunk`、`lay_air`/`img_air`、`img_find`）结合候选资源名与实测 `digest16` 像素指纹识别车锁、后备箱、空调与寻车四项后台车控，接入米家语音（`FORTHING_EXTERNAL`）、OPPO 小布确认页与系统快捷磁贴（当前仅采集到停泊闭锁态 `ic_2` 图标指纹，解锁态第二帧指纹待实车补采后开启双向锁态与通用蓝牙钥匙）。

## 一汽奔腾 v1（`bestune-v1.brandpack`）

- 对应官方 App：`奔腾 YOMI` `5.4.2`（`versionCode=542`，`com.qm.dms.mobile.jtclub`，开发者：一汽奔腾轿车有限公司 / 一汽奔腾轿车有限公司销售分公司），签名证书 SHA-256：`e5ddfa261990dda4ec094fe88d9470f7c48d9c307a1f0699d754ce444a6a6474`。
- 目标组件：`com.qm.dms.mobile.jtclub.dlife2.cardwidget.VehState4x2WidgetProvider`（4×2 布局 `d_life_2_widget_vehstate_4_2`，兼容 4×4 `d_life_2_widget_vehstate_4_4`）。
- 试装适配（未真机验证）：结合真机脱敏快照（`JLYD`，`redirectedToOfficialApp: false`，后台 `VehStateWidgetProviderService` 执行不跳前台）与官方 APK 资源构建；支持车系名称（`tv_series_name`，自动拦截 XML 默认 `- - -` 窄空格占位）、综合续航里程（`tv_over_mileage` + `tv_over_mileage_unit`）、电量/油量百分比（`tv_over_energy` / `tv_over_oil`，规避隐藏层零值进度条污染）、发动机状态（`tv_engine_status`）、实车图（`iv_car_e131` / `iv_car`）及分钟级更新时间（`tv_report_time`，加载态 `flipper`），未登录层（`iv_login`）可见时自动拦截。底部三自定义槽位（`ll_control_0` / `ll_control_1` / `ll_control_2`，前缀 `d_life_2_`）支持车锁（`ic_car_lock` 闭锁 / `ic_car_unlock` 开锁）、空调、急速制冷、急速升温、发动机启停、后备箱、车窗通风、天窗与寻车（闪灯鸣笛/闪灯/车辆位置），接入米家语音（`BESTUNE_EXTERNAL`）、OPPO 小布确认页、快捷磁贴与 `STATEFUL_SINGLE` 通用蓝牙靠近钥匙。

## 华为乾崑 v1（`qiankun-v1.brandpack`）

- 对应官方 App：`华为乾崑` `2.0.5.300`（`versionCode=2005302`，`com.yinwang.qiankunapp`，开发者：深圳引望智能技术有限公司），签名证书 SHA-256：`6e53555a113996b072220e9efec40ee67e5b55784e5a7b1e1bf9da1e9c26b3b7`。
- 目标组件：`com.yinwang.qiankun.appwidget.provider.VehicleWidgetProvider4x4`（4×4 布局 `appwidget_vehicle_4x4`）。
- 试装适配（未真机验证，需跳官方 App 前台执行）：基于真机脱敏快照（`QW8N`，`redirectedToOfficialApp: true`）构建，按规则自动标记 `"foregroundLaunch": true`（蓝牙靠近钥匙保持禁用）；支持车辆名称（`appwidget_vehicle_4x4_vehicle_name`）、综合续航（`appwidget_vehicle_4x4_total_mileage_value` + `appwidget_vehicle_4x4_total_mileage_unit`）、油电百分比与多色进度条（`appwidget_vehicle_4x4_electric_range` / `appwidget_vehicle_4x4_fuel_range` + 对应进度条）、行车状态（`appwidget_vehicle_4x4_vehicle_move_status`）、实车图（`appwidget_vehicle_4x4_vehicle_image_url`）及分钟级更新时间兼刷新触发（`appwidget_btn_refresh_view` / `appwidget_last_update_time`），无车层（`appwidget_vehicle_4x4_no_vehicle`）可见时自动拦截。底部四槽（`btn_lock` / `btn_ac` / `btn_secondary` / `btn_flash_honk`）支持文本标签与 `digest16` 像素指纹双重识别车锁、空调、车窗/透气/尾门与闪灯鸣笛寻车，接入米家语音（`QIANKUN_EXTERNAL`）、OPPO 小布确认页与快捷磁贴。

## 九号出行 v2（`ninebot-v2.brandpack`，两轮电动车，保留 `ninebot-v1.brandpack` 兼容）

- 对应官方 App：`九号出行` `6.10.14`（`versionCode=610144568`，`cn.ninebot.ninebot`，开发者：纳恩博（北京）科技有限公司），签名证书 SHA-256：`1e37782b5deb53a0f1ba6ff2f30a51f76a052ab20598a55e8776c9bfd74847dc`。
- 目标组件：`cn.ninebot.device.appWidget.widget.MiddleDeviceAppWidget`（布局 `middle_device_app_widget`）。
- 试装适配（未真机验证，`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 223`，不跳官方 App 前台）：基于真机脱敏快照（`U8WV`，`redirectedToOfficialApp: false`）与主干两轮电动车底座（PR #331）构建；支持车辆名称（`tvBleName`）、电量百分比与进度条（`tvBattery` / `tvBatteryCharging` + `pbBattery` / `pbBatteryCharging`，严禁空文本假 50% 电量兜底）、预估续航里程（`tvMileage` / `tvMileageCharging`）、锁态与充电状态（`tvLockState` / `tvChargeState`）、车辆图（`deviceImg`）及分钟级刷新同步（`rlRefresh` / `imgRefresh` / `tvRefresh`，加载态 `pbRefresh`），空态（`rlEmpty`）可见时自动拦截。底部操作槽（`imgLock`、`imgUnlock`、`rlSeat`/`imgSeat`、`imgBell`）结合 `digest16` 像素指纹识别双向车锁（官方原包核实 `ic_widget_btn_lock` 闭锁态与 `ic_widget_btn_lock_open` 开锁态，并隔离 `*_g` 灰态图标及 `tvBatteryUnplugged` 电池拔出态，兼容透明/迷你同构布局 `middle_device_trans_app_widget` / `mini_device_app_widget`；两轮电动车通用蓝牙钥匙保持禁用）、开座桶（`seat_open` -> `TRUNK` 显式文案「开座桶」，严格隔离空调/车窗/燃油等四轮字段）与寻车，接入米家语音（`NINEBOT_EXTERNAL`）与系统快捷磁贴。

## 雅迪智行 v1（`yadea-v1.brandpack`，两轮电动车）

- 对应官方 App：`雅迪智行` `8.8.10`（`versionCode=88100`，`com.yadea.smartmoto`，开发者：雅迪科技集团有限公司，`苏ICP备12080415号-8A`；与 `8.8.15` `versionCode=88150` 实机快照交叉核验同证书兼容），签名证书 SHA-256：`206e7adc86319fd50e540ee6bb312aa575d49737fcd3983badeded76a78958ed`。
- 目标组件：`com.yadea.smartmoto.main.appwidget.VehicleAppWidgetProvider`（4×2 布局 `widget_vehicle_new`，兼容 2×2 车控布局 `widget_vehicle_action`）。
- 试装适配（未真机验证，`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 223`，不跳官方 App 前台）：结合官方 APK 资源表与 `8.8.15` 真机脱敏快照（`6RPQ`，`redirectedToOfficialApp: false`）构建；支持无百分号纯数字电量与三色进度条（`widget_vehicle_battery` + `widget_vehicle_progress` / `widget_vehicle_progress_orange` / `widget_vehicle_progress_red`，严禁空文本假电量兜底）、锁车与开机状态（`widget_vehicle_power` / `widget_vehicle_mode_text`）、车辆图（`widget_vehicle_image`）及分钟级刷新同步（`widget_vehicle_refresh` / `widget_vehicle_refresh_layout` / `widget_vehicle_updated`，加载态 `widget_vehicle_refresh_loading`），空态与离线/到期提示层（`widget_vehicle_empty` / `widget_vehicle_offline` / `widget_vehicle_expired` / `widget_vehicle_expired_header`）可见时自动拦截。底部三宽幅操作槽（`widget_vehicle_power_action`、`widget_vehicle_lock_action`、`widget_vehicle_find_action`，前缀 `widget_ic_`）支持电源启停（`power_on` -> `ENGINE` 显式文案「电源」，官方 `mipmap/widget_ic_lock` 为深藏青关机态、`mipmap/widget_ic_unlock` 为亮蓝开机态）、双向车锁（官方 `mipmap/widget_ic_close` 为闭合锁、`mipmap/widget_ic_open` 为打开锁；两轮电动车通用蓝牙钥匙保持 `LockMode.NONE` 禁用）与寻车鸣笛（`mipmap/widget_ic_find`），严格隔离空调/车窗/燃油等四轮专属字段，接入米家语音（`YADEA_EXTERNAL`）与系统快捷磁贴。

## 宝骏汽车+ v1（`baojun-v1.brandpack`）

- 对应官方 App：`宝骏汽车+` `1.2.15`（`versionCode=720`，`com.sgmw.baojunplus`，开发者/运营者：上汽通用五菱汽车股份有限公司，备案号 `桂ICP备05006817号-77A`），签名证书 SHA-256：`1fcbb1295ae1575f1463dfd3d35d14e52b8556265a95eab90f9b297aa0ef5b3f`（与五菱汽车 `com.cloudy.linglingbang` 同源）。
- 目标组件：`com.sgmw.baojunplus.common.widget.provider.CarWidgetControl4x2`（4×2 车控布局 `layout_car_widget_control_4x2`，兼容 4×5 `layout_car_widget_control_4x5`、`layout_car_widget_control_phev_4x5` 与 2×2 `layout_car_widget_control_2x2`）；请勿绑定无远控按钮槽位的纯车况组件 `CarWidget4x2`、`CarWidget4x5` 或 `CarWidget2x2`（如快照 `24MZ` 中仅含电量/续航/行驶里程/昨日里程与 `im_refresh` 手动刷新的纯车况卡）。
- 试装适配（官方 APK 字节码核实车控槽位经 `createMainActivityPendingIntent` 拉起 `MainActivity` 并通过 `CardWidgetPlugin.sendCarControlClickToFlutter` 转发 `com.sgmw.flutter/card` 执行，按规则显式标记 `"foregroundLaunch": true`，蓝牙靠近钥匙保持禁用）：支持车辆名称（`tv_car_name`）、电量百分比与进度条（`tv_battery` + `bar_battery`）、4×5 纯电与混动续航（`tv_mileage` / `tv_hybrid_mileage`）、车型图（`iv_image`）及分钟级更新时间兼刷新触发（`layout_refresh` / `im_refresh` / `tv_time`），无数据层（`ly_control_no_data`）或 `--` 占位可见时自动拦截。底部四动态槽位（`ly_control_item_0..3` / `iv_control_icon_0..3` / `tv_control_name_0..3`）支持车锁、空调、后备箱、车窗、天窗、远程启动、热车、清凉模式（快速降温）与双闪鸣笛九项车控文本识别，接入米家语音（`BAOJUN_EXTERNAL` 共 20 条指令）、OPPO 小布确认页与系统快捷磁贴。

## 本田智导互联 v2（`hondaconnect-v2.brandpack`）

- 对应官方 App：`智导互联` `1.53.0.11001`（`versionCode=91`，`com.honda.vspAppAndroid`，开发者：海纳新思智行服务有限公司，系本田技研工业（中国）投资有限公司 51% + 东软睿驰 49% 官方 Honda CONNECT 合资主体，覆盖广汽本田/东风本田支持 Honda CONNECT 车型），签名证书 SHA-256：`464e86b91b5bdd7203e8a064e152c3ccbe359191fb46396b0a04c3e54f76819a`。
- 目标组件：`com.nsr.module_widget.MiddleAppWidget`（布局 `middle_app_widget`，兼容预览布局 `middle_app_widget_priview`）。
- 试装适配（`minPhoneVersionCode: 228`，需手机端 `0.9.8+`）：基于真机脱敏快照（`ZZEM`，`redirectedToOfficialApp: false`，不跳官方 App 前台）构建；支持车型名称（`tv_widget_car_name`）、续航里程（`tv_widget_mileage` + `tv_widget_mileage_desc`）、混动/纯电油电百分比与进度条（`tv_evn_hybrid` / `tv_oil_hybrid` + 明暗双进度条，自动识别 `- -` 空格横杠占位防零值进度泄漏）、车锁与充电状态（`tv_widget_car_lock` / `tv_widget_charge_status`）、实车图（`iv_widget_bound_car`）及分钟级更新时间（`tv_widget_car_update_time`），未授权横幅（`dynamic_banner`）或服务到期层（`tv_service_expired_time`）可见时自动拦截。底部 `GridView` 四集合槽位（`gridview_widget` `index 0..3`，项容器 `ll_widget_item`，图标 `img_icon`，加载进度 `progress`）结合 `digest16` 像素指纹识别空调开启（`ic_2`）、空调关闭（`ic_3`）、闪灯寻车（`ic_4`）与鸣笛寻车（`ic_5`），接入米家语音（`HONDACONNECT_EXTERNAL`）、OPPO 小布确认页与快捷磁贴（单帧未采到车锁图标指纹，通用蓝牙钥匙保持禁用）。

## 台铃智能 v1（`tailg-v1.brandpack`，两轮电动车）

- 对应官方 App：`台铃智能` `3.6.3`（`versionCode=1081`，`com.tailg.run.intelligence`，开发者：台铃科技股份有限公司，备案号 `苏ICP备2022019491号-12A`），签名证书 SHA-256：`ef7e4b6a4e0f56ad0f6bc37297e8076d2f18e3d16088088c9709cd57740198c0`。
- 目标组件：`com.tailg.run.intelligence.widget.MulAppWidgetProvider2`（4×2 布局 `new_app_widget`，兼容紧凑布局 `new_app_widget_small`；请勿绑定思骑导航快捷组件 `shortcut_appwidget_info`）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 223`，需跳官方 App 确认弹窗执行）：官方 APK 字节码核实 `MulAppWidgetProvider2.updateIntent` 为三个车控槽位统一绑定 `PendingIntent.getActivity` 拉起 `TransparentDialogActivity` 确认弹窗后广播控车，按规则显式标记 `"foregroundLaunch": true`（两轮电动车通用蓝牙钥匙保持 `LockMode.NONE` 禁用）；支持车辆名称（`widget_name`）、电量百分比（`widget_battery`）、预估续航里程（`widget_trip`）、开机与设防状态（`widget_des`）及分钟级更新时间兼刷新触发（`weight_refresh` / `widget_time` / `weight_refresh_null`），未绑车层（`ll_nocar`）、服务到期层（`ll_fllow`）或离线标识（`offline`）可见时自动拦截。底部三操作槽（`widget_search`、`widget_defence`、`widget_find`，前缀 `widget_`）支持电源启停（`power_on` -> `ENGINE` 显式文案「电源」：`widget_close` 关机态、`widget_open` 开机态）、双向车锁设防解防（`widget_def_close` 闭锁设防态、`widget_def_open` 开锁解防态）与寻车鸣笛（`widget_find`），并自动隔离离线灰态图标（`widget_off_elect` / `widget_off_def` / `widget_off_find`）与空调/车窗/燃油等四轮专属字段，接入米家语音（`TAILG_EXTERNAL`）与系统快捷磁贴。

## 小牛电动 v1（`niu-v1.brandpack`，两轮电动车）

- 对应官方 App：`小牛电动` `5.22.0`（`versionCode=51052200`，`com.niu.cloud`，开发者：北京牛电科技有限责任公司，备案号 `京ICP备15010724号-3A`），签名证书 SHA-256：`8148bfc27a7e15a36ab137da007f870e7e0e60489f9eb3e756b16f7061a4e9ac`。
- 目标组件：`com.niu.appwidget.widget.AppWidgetInfoLargeComm`（4×2 可拉伸车控布局 `app_widget_info_comm_4x2`，兼容 `4x3` / `4x4` / `4x6`、车控+地图布局 `app_widget_info_map_comm_4x4` / `4x6` 及荣耀桌面同构布局 `app_widget_info_large` / `app_widget_info_and_map`；请勿绑定无车控栏的 2×2 纯车况小卡 `AppWidgetInfoSmallComm` 或纯地图卡）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 223`，需跳官方 App 执行）：官方 `AndroidManifest.xml` 核实小组件 Receiver 仅处理刷新广播，车控点击统一通过透明导出页 `AppWidgetEmptyActivity`（`com.niu.cloud.WIDGET_CLICK`）跳前台执行，按规则显式标记 `"foregroundLaunch": true`（两轮电动车通用蓝牙钥匙保持 `LockMode.NONE` 禁用）；支持车辆昵称（`tvNickName`）、纯数字电量与预估续航（`tvBatteryCount` / `tvMileage`）、状态提示（`tvHint`）、实车图（`ivCar`）及相对/时钟更新时间同步（`tvBottomHint` / `tvUpdateTime` + `host_observed` 兜底），未登录层（`llNoLogin`）可见时自动拦截。底部操作栏（`rlLock`、`rlPower`、`rlCall`、`rlCushion`，前缀 `icon_app_widget_opt_`）支持双向车锁（`lock_close` / `lock_open`）、电源启停（`power_on` -> `ENGINE` 显式文案「电源」：`power_close` / `power_open`，自动隔离异常态 `power_error`）、寻车鸣笛（`call_close`）与开座桶（`seat_open` -> `TRUNK` 显式文案「开座桶」：`cons_close` / `cons_open`），严格隔离空调/车窗/燃油等四轮专属字段，接入米家语音（`NIU_EXTERNAL`）与系统快捷磁贴。

## 现代 Bluelink v1（`bluelink-v1.brandpack`）

- 对应官方 App：`Bluelink` `5.11`（`versionCode=510`，`com.ubivelox.bluelink_c`，开发者/运营主体：现代汽车集团在华合资车联网主体「北京奥图思为信息技术有限公司」，备案号 `京ICP备14009013号-4A`，覆盖北京现代及现代进口支持 Bluelink 车型），签名证书 SHA-256：`2ec98f9676d6c609aa11897065fcbdb7d6c4d7ec3568683ff6d6995fbb358f08`。
- 目标组件：`com.ubivelox.bluelink_c.widget.WidgetProvider`（4×2 布局 `bluelink_widget`）。
- 试装适配（`minPhoneVersionCode: 203`，后台广播直控 `foregroundLaunch: false`，真机快照 `FB-261224-TXLG` 交叉核验 `redirectedToOfficialApp: false` + `ACTION_REQUEST_REMOTE_1..3` 广播派发）：支持车名（`widget_title`）、综合续航（`widget_distance_value`）、插混/增程纯电续航（`widget_erev_plug_distance_value`）、电量百分比（`widget_ev_fuel_value`）、燃油量百分比/续航（`widget_fuel_value`）、剩余充电时间（`widget_charging_value`）及分钟级更新时间（`widget_update_time`，`MM.dd HH:mm`）兼刷新区（`widget_refresh_btn`）与配置入口（`widget_config_btn`）回读，未登录/未注册层（`widget_empty`）或指令遮罩（`loading`）可见时自动拦截。右侧三静态快捷槽位 `icon_buttons`（`btn_Instruction_1..3` / `img_Instruction_1..3` / `txt_Instruction_1..3`，前缀 `_icon_`）结合矢量图标与中文标签双模识别十二项后台车控：独立解锁（`door_unlock`）、独立上锁（`door_lock`）、空调（`climate_on` / `climate_fast_cooling` 开启，`climate_off` 关闭）、电池调节/极速升温（`climate_fast_heating` / `battery_precondition_on` 开启，`battery_precondition_off` 关闭）、引擎启停（`engine_start` / `engine_stop`）、后备箱（`trunk_open` 解锁 / `power_tail_trunke` 电动尾门）、前备厢（`front_open`）、车窗（`window_open` / `window_close`）、车窗通风（`window_ventilation`）、天窗（`sunroof_open` / `sunroof_close`）、充电口盖（`charging_door_open` / `charging_door_close`）与闪灯鸣笛寻车（`horn_light` / `light` / `find_my_car`）；官方小组件快捷按钮不会随车况自动翻转，已接入 `usesStaticDirectionalButtons` 缺按钮引导、米家语音（`BLUELINK_EXTERNAL` 共 21 条指令）、OPPO 小布确认页、系统快捷磁贴及 `SEPARATE_BUTTONS` 通用蓝牙靠近钥匙联动。

## 起亚 Kia Connect v1（`kia-v1.brandpack`）

- 对应官方 App：`Kia Connect` `5.06`（`versionCode=425`，`com.ubivelox.uvo_c`，开发者/运营主体：现代起亚在华合资车联网主体「北京奥图思为信息技术有限公司」，备案号 `京ICP备14009013号-5A`，覆盖悦达起亚及起亚进口支持 Kia Connect / UVO 车型），签名证书 SHA-256：`2ec98f9676d6c609aa11897065fcbdb7d6c4d7ec3568683ff6d6995fbb358f08`（与现代 Bluelink 同证书同套 Ubivelox 小组件架构）。
- 目标组件：`com.ubivelox.bluelink_c.widget.WidgetProvider`（4×2 布局 `bluelink_widget`）。
- 试装适配（`minPhoneVersionCode: 203`，后台广播直控 `foregroundLaunch: false`）：与现代 Bluelink 共用同构视图树与 `_icon_*` 矢量车控资源体系，支持车名、综合/插混续航、电量/油量百分比、剩余充电时间及分钟级更新时间回读，三静态快捷槽位识别独立解锁、独立上锁、空调、电池调节/升温、引擎、后备箱/电动尾门、前备厢、车窗、车窗通风、天窗、充电口盖与闪灯鸣笛寻车十二项后台车控，接入米家语音（`KIA_EXTERNAL` 共 21 条指令）、OPPO 小布确认页、系统快捷磁贴及 `SEPARATE_BUTTONS` 通用蓝牙靠近钥匙联动。

## 长安马自达 v1（`mazda-v1.brandpack`）

- 对应官方 App：`悦马星空` `v1.0.75`（`versionCode=105`，`com.cma.yuemaxk`，开发者：长安马自达汽车有限公司，备案号 `苏ICP备11081080号-3A`），签名证书 SHA-256：`4ac7934612c13176f9a0c5379d0079239b3206b7399cb74dcc2e03039612d526`。
- 目标组件：`com.cma.yuemaxk.desktopwidget.NewAppWidgetMedium`（4×2 车控布局 `new_app_widget2`，同时兼容 4×4 大号车控组件 `NewAppWidgetBig` / `new_app_widget3`；请勿绑定无车控按钮槽位的 2×2 小号组件 `NewAppWidgetSmall` / `new_app_widget`）。
- 试装适配（`minPhoneVersionCode: 203`，后台广播直控 `foregroundLaunch: false`）：官方组件仅在绑定新能源车型（如 MAZDA EZ-6 / EZ-60 纯电及增程版）时展示 `energyCarTypeLayout` 车况车控面板；纯燃油车型官方卡片仅展示 `oilCarTypeLayout`（预约维保/上门取车/维保信息/商城四项服务入口，无车况及远控按钮），将与未登录层（`noLoginLayout`）、未绑车层（`noBindLayout`）和无数据层（`carNoDataLayout`）一并自动拦截以避免误授权。支持车辆昵称（`txtMyCarName`）、实车图片（`imgCar`）、综合续航（`txtEndurance`）、增程纯电与燃油分项续航（`textRemainedPowerMile` / `textFuelLevel`，按父容器可见性自动适配纯电与增程）及分钟级更新时间（`txtUpdateTime`）兼刷新/设置区（`imgReFresh` / `imgSetting`）回读。底部四槽 `icon_buttons`（`imgCarFunction1..4`，前缀 `widget_car_`，兼容中号与 `_big` 大号两套图标）按长安/深蓝同源有状态图标语义识别六项后台车控：车锁（`lock` 已闭锁点击解锁 / `unlock` 已解锁点击上锁）、空调（`air_conditioner` 开启 / `air_conditioner_open` 关闭）、后备箱（`trunk_close` 开启 / `trunk_open` 关闭）、车窗（`window_close` 开窗留缝 / `window_open_seams` 关窗）、一键备车（`prepare`）与寻车（`search`），接入米家语音（`MAZDA_EXTERNAL` 共 16 条指令）、OPPO 小布确认页、系统快捷磁贴及 `STATEFUL_SINGLE` 通用蓝牙靠近钥匙联动。

## 金箭智行 v1（`jinjian-v1.brandpack`，两轮电动车，待真车验证）

- 对应官方 App：`金箭智行` `4.2.1`（`versionCode=2331`，`com.jinjiankjjt.jjzx`，开发者/备案主体：无锡金箭科技集团有限公司，备案号 `苏ICP备2022036473号-2A`），签名证书 SHA-256：`b3a2d88f8ba32db3bde12de929d2b6db748b35940f2f5f4c80c57f5a14f4759a`。
- 目标组件：`com.jjcy.garow.ui.desktopwidget.AppWidget4x2Receiver`（Jetpack Glance 4×2 车控布局 `root_alias_*`，初始占位布局 `glance_app_widget_stub`）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 231`，`foregroundLaunch: false`，待真车验证）：基于真机脱敏快照（`FB-261224-NE82`，`redirectedToOfficialApp: false`）构建；支持车辆名称（`glance_view_id_006`）、纯数字电量百分比（`glance_view_id_010`）、连接与设防状态（`glance_view_id_012`）、车辆图（`glance_view_id_013`）及 `host_observed` 宿主观测同步时间回读，异常占位（`error_text_view`）可见时自动拦截。底部四圆形操作槽（`glance_view_id_016/017`、`020/021`、`024/025`、`028/029`）结合 `digest16` 圆形掩码 `dHash` 与 Glance 固定槽位兜底识别电源（`power_on` -> `ENGINE` 显式文案「电源」）、车锁、寻车与开座桶（`seat_open` -> `TRUNK` 显式文案「开座桶」），严格隔离空调/车窗/燃油等四轮专属字段，接入米家语音（`JINJIAN_EXTERNAL`）与系统快捷磁贴。

## 安吉星 v1

官方 App 11.2.2（110202，`com.shanghaionstar`，上海安吉星信息服务有限公司，`沪ICP备11047918号-6A`），证书 SHA-256 为 `2fa96b1d42fc6fa729c2e5abd13d357c5f068612af4dc50e7370749537183284`。推荐绑定 4×2 车况车控小组件（`com.shanghaionstar.appwidgets.r2l4.R2L4AppWidget`，布局 `app_widget_r2l4_vehicle`），同时兼容 4×4 胎压车控布局（`app_widget_r4l4_vehicle`）；请勿绑定 2×2 仅车况或仅双键远控小组件（无完整遥测与按钮组合）。APK 经梆梆加固（`com.secneo.apkwrapper`），当前快照 `D2GG` 中 `redirectedToOfficialApp: false`，保持 `foregroundLaunch: false`。支持综合续航、电量、油量与更新时间同步，以及上锁、解锁、寻车（闪灯鸣笛）、远程启动、后备箱、车窗与天窗控车（具体可用按钮取决于车型与官方小组件槽位配置，待登录后真车验证）。

## 大众安徽 v1（`vwanhui-v1.brandpack`，待真车验证）

- 主体核验：大众汽车（安徽）数字化销售服务有限公司（大众汽车（中国）投资有限公司全资子公司），备案号 `皖ICP备2023007520号-4A`。
- 官方 App：`com.dssomobile.oneApp`（`1.27.0` / `342014160` 及 `1.28.0` / `353020240`，签名证书 SHA-256 `1be5a57a9fddcc0edef663feaa27f8043e4ffcaee84cb888f3fe603d12736a89`）。
- 小组件与执行路径：`OneAppWidgetBigProvider`（5×5 `ids_widget_layout_big`，兼容 5×3 `ids_widget_layout_mid`）。字节码确认点击走 `ACTION_FUN_CLICK` 广播 + `CommandWorkManager` / `FlutterBackgroundService` 后台执行，快照 `redirectedToOfficialApp: false`，因此保持 `foregroundLaunch: false`。
- 纯车控卡片（无电量/续航/时间戳文本），`minPhoneVersionCode: 232`，通过 `timePolicy: "host_observed"` 与 `BrandPack.isVwAnhuiControlOnlyPanel` 放行；支持车锁、寻车、空调 3 项远程控车（槽位 4「充电中心」不映射为充电口盖开关）；未登录（`ll_status_no_login`）或无网络（`ll_status_no_net`）可见时自动拦截。

## 飞凡汽车 v1（仅车况回读）

官方 App 4.3.2（20261130，`com.saicmotor.r`，开发者与运营主体：飞凡汽车科技有限公司，备案号 `沪ICP备2021035610号-6A`），签名证书 SHA-256 为 `61d7d1518588158a3fad3058595feabcc4d61c05a73190700eb900deeabf9a68`（证书 DN `CN=ai, OU=donuu, O=donuu, L=hz, ST=zj, C=cn` 与 4.3.0 `20260915` 真机快照 1:1 一致）。优先适配官方 4×2 中号桌面小组件 `com.rcar.module.launcherwidget.widget.VehicleMediumLauncherWidget`（`260×120 dp`，布局 `launcherwidget_appwidget_vehicle_medium`）：支持纯电续航里程（`tv_mileage`）、电量百分比与进度条（`tv_battery` + `progress_bar_battery`）、实车车型图（`iv_vehicle_logo`，含 F7 / R7 / ER6 / MARVEL R）及更新时间（`tv_update_time`）同步，并在未登录访客层（`layout_visitor_view` / `tv_tip`）可见或车主层（`layout_content`）隐藏时自动拦截。官方小组件底部四枚图标（`iv_scan_qr_code` 扫码、`iv_vehicle_control` 进车控页、`iv_charge_battery` 充电地图、`iv_change_battery` 换电地图）与右上角 `layout_sign_in`（签到）均为官方 App 页面快捷入口而非直接控车开关，已严格跳过扫码槽位并按只读车况适配包（`readOnly`）处理，不伪造车控动作。

## 东风风神 v1（`fengshen-v1.brandpack`，待真车验证）

- 对应官方 App：`东风风神` `4.8.3`（`versionCode=1233`，`com.dfcyc.app.dffs`，东风汽车集团股份有限公司乘用车公司 / 东风奕派汽车科技官方 App），签名证书 SHA-256：`67efecceffba214e1bfa41da26d407f8bf7e1ff19856c66c764873f83f14552e`（`CN=dffs, O=dffs`）。
- 目标组件：`com.szlanyou.quickcontrol.widget.MiddleWidget`（4×2 车控布局 `quickcontrol_app_middle_widget`，与东风奕派同源深圳联友 `quickcontrol` 组件架构；请勿绑定无远控按钮的 2×2 `SmallWidget` / `TwoThreeAppWidgetNew`、容器字段不同的 4×4 `BigWidget` 或早期旧版 `TwoFiveAppWidgetThird`）。
- 试装适配（`minPhoneVersionCode: 203`，`MiddleWidget` 注册 `com.szlanyou.quickcontrol.fs.ui.function1..4` 与 `.refresh` 广播直控，`foregroundLaunch: false`）：支持车辆名称（`tvName`）、常态续航（`tvEndurance`）、充电中状态与电量百分比（`llIsRechargeMiddle` + `tvMiddleElectricQuantity`）、实车图（`pic`）及分钟级更新时间兼刷新触发（`llTime` / `llRefreshAnimContainer` / `tvTime`，自动避开外层 `llRefresh` 跳首页容器），未绑车访客层（`llMiddleDefault`）可见时自动拦截。右侧四动态槽位（`llButton1..4` + `iv1..4`，前缀 `quickcontrol_`）支持车锁、后备箱、空调、极速降温、极速升温、除霜、车窗、天窗/遮阳帘、远程启动、哨兵模式与寻车（含闪灯寻车与鸣笛）十一项车控，已在 `WidgetIcons.disabledCandidates` 隔离同轮廓 `ic_ready_car*`（一键备车）防跨密度误匹配 `ic_remote_boot*`，并接入米家语音（`FENGSHEN_EXTERNAL` 共 22 条指令）、OPPO 小布确认页、系统快捷磁贴及 `STATEFUL_SINGLE` 通用蓝牙靠近钥匙联动。

## 福特派互联 v1（`ford-v1.brandpack`，仅车况回读）

- 对应官方 App：`福特派互联` `6.19.0`（`versionCode=20850`，`com.ford.fordpasscn`，开发者与运营主体：福特汽车（中国）有限公司，备案号 `沪ICP备16027192号-5A`），签名证书 SHA-256：`222c72cd8f6e3fc05635be1aded79f0d7450f707df786ec91e07871160d5554b`。
- 目标组件：`com.ford.fordpasscn.MiddleHomeWidgetProvider`（4×2 中号桌面小组件 `ford_home_widget_middle`；请勿绑定仅作为 App 启动快捷入口的 2×2 `SmallHomeWidgetProvider`）。
- 试装适配（`minPhoneVersionCode: 203`，只读车况包 `ownerLayout`）：官方 4×2 布局仅包含综合续航里程（`tv_mileage`）、电量/油量数值与双色进度条（`vehicle_dte_electricity_value` / `vehicle_dte_oil_value` 及对应 `progress_bar`）、实车图（`iv_vehicle`）与刷新时间（`tv_update_time`），未提供任何远程控车按钮槽位（点击面板仅通过 `SplashActivity` 打开官方首页），已严格按只读车况适配包处理，并在未登录（`tv_start_ford_trip`）与未激活/不支持车联（`tv_go_to_activate_vehicle` / `tv_unSupport_connection_function`）可见时自动拦截。

## 林肯之道 v1（`lincoln-v1.brandpack`，待真车验证）

- 对应官方 App：`林肯之道` `6.9.0`（`versionCode=2020734`，`com.lincoln.lincolnwaycn`，开发者与运营主体：林肯中国 / 福特汽车（中国）有限公司，备案号 `沪ICP备16027192号-8A`），签名证书 SHA-256：`222c72cd8f6e3fc05635be1aded79f0d7450f707df786ec91e07871160d5554b`（与福特派互联同源福特中国官方签名）。
- 目标组件：`com.lincoln.lincolnwaycn.MiddleHomeWidgetProvider`（4×2 车控布局 `home_widget_middle`，兼容深色布局 `home_widget_middle_dark`；请勿绑定无车控按钮的 2×2 `SmallHomeWidgetProvider`）。
- 试装适配（`minPhoneVersionCode: 203`，官方组件通过 `com.fordmps.mobileapp.home_widget.action.BACKGROUND` 后台服务执行控车且真机快照 `FB-261228-CLES` 验证 `redirectedToOfficialApp: false`，保持 `foregroundLaunch: false`）：支持综合续航（`tv_active_title_km` + `tv_active_title_km_unit`）、电量/油量百分比与进度条（`tv_active_charging` / `tv_active_fuel`）、锁车状态（`tv_active_lock_status`）、车型图（`iv_active_default_vehicle`）及分钟级刷新时间（`tv_active_title_time` / `item_update_status_middle_widget`）回读，未登录（`item_not_active_middle_widget`）与无车联模块（`item_un_tcu_middle_widget` / `unbind_tv_start_trip`）可见时自动拦截。底部四固定槽位（`start_layout`、`unlock_layout`、`lock_layout`、`horn_layout`，前缀 `middle_widget_`，自动隔离 `*_disabled*` 置灰态）支持启动/熄火、独立解锁、独立上锁与寻车四项后台车控，接入米家语音（`LINCOLN_EXTERNAL` 共 7 条指令）、OPPO 小布确认页、系统快捷磁贴及 `SEPARATE_BUTTONS` 通用蓝牙靠近钥匙联动。

## 奔达 v1（`benda-v1.brandpack`，两轮燃油摩托，待真车验证）

- 对应官方 App：`奔达` `1.9.1`（`versionCode=10031`，`com.benda.motor`，奔达摩托杭州土星动力科技有限公司官方关联智能车联主体：浙江拾伍机车有限公司，备案号 `浙ICP备2022026679号-3A`），签名证书 SHA-256：`36ee46239bc979ca53afe0214145fa5f62158784d4dc6159e7c582c68c88f523`。
- 目标组件：`com.benda.motor.widget.BendaCarWidget4x2Provider`（4×2 车控布局 `widget_current_car_4x2`；同时避免绑定小尺寸布局）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 250`，字节码确认按钮采用 `PendingIntent.getActivity` 拉起 `bendamotor://widget?action=toggleLock` 前台深链控车，标 `foregroundLaunch: true`）：支持燃油油量百分比与进度条（`widget_fuel_value` + `widget_fuel_progress`，纯燃油两轮模式不在缺省 `--` 时伪造 50% 占位油量）、实车图（`widget_car_image`）及分钟级刷新时间（`widget_data_time`）回读，未登录/未绑车空状态层（`widget_empty_container`）可见时自动拦截，并显式剔除 `widget_car_address` 街道定位文本映射以防止位置隐私外露。右下角单圆形槽位（`widget_btn_lock`，前缀 `widget_`）按官方资源语义 `@string/widget_lock_status` 映射「车辆开关机」（`power_on` -> `ENGINE`），接入米家语音（`BENDA_EXTERNAL`）与系统快捷磁贴。

## FREELANDER神行者 v1（`freelander-v1.brandpack`，待真车验证）

- 对应官方 App：`FREELANDER神行者` `1.3.1`（`versionCode=1111241028`，`com.chery.app.fr`，开发者与运营主体：奇瑞捷豹路虎汽车销售有限公司，备案号 `苏ICP备2026001256号-3A`），签名证书 SHA-256：`056bef899675929db084771e5938d3ec878fd77afbb937016b6bb5b7ffa02d2f`。
- 目标组件：`com.chery.ldk.plugin.widget.view.WidgetProviderM`（4×2 快捷车控布局 `widget_layout_m`，兼容 4×4 `widget_layout_l`；请勿绑定无控车按钮的 2×2 `WidgetProviderS` / `widget_layout_s`）。
- 试装适配（`minPhoneVersionCode: 203`，基于奇瑞 LDK 组件架构与真机快照 `FB-261229-24FR` 实证 `redirectedToOfficialApp: true` 标记 `foregroundLaunch: true`）：支持车型名称（`car_name`）、综合续航（`car_number` + `car_unit`）、插混/纯电/燃油车型的油电分项续航与双进度条百分比（`car_oil` + `progress_oil`、`car_electric` + `progress_electric`）、充电状态（`charging`）、锁态告警（`car_warning`）、实车图（`iv_car`）及更新时间（`car_time` / `ll_update`）同步，未登录/未绑车层（`ll_nocar`）可见时自动拦截。底部四自定义槽位 `icon_buttons`（`car_action1..4` + `car_pb1..4`，前缀 `ctl_`，并内置真机快照 `digest16` 渲染指纹兜底）支持车锁（`ctl_lock_off` 闭锁态点击解锁 / `ctl_lock_on` 开锁态点击上锁）、空调、后备箱/尾门、前备箱、车窗与寻车六项车控，接入米家语音（`FREELANDER_EXTERNAL` 共 14 条指令）、OPPO 小布确认页与系统快捷磁贴。

## 新大洲本田 v1（`sundirohonda-v1.brandpack`，两轮燃油摩托与电动车）

- 对应官方 App：`新大洲本田` `2.0.1`（`versionCode=26122901`，兼容 `2.0.0` `26122701`+，`com.sundirohonda.app`，开发者与运营主体：新大洲本田摩托有限公司，备案号 `沪ICP备08017521号-5A`），签名证书 SHA-256：`9f5518da973cf1bf3d333afcc051884f985ee1a6ed490e0fa3b4372d3c33de75`。
- 目标组件：`com.sundirohonda.app.widget.VehicleWidgetProviderMedium`（推荐 4×2 车控布局 `widget_vehicle_medium`，同时兼容 2×2 `widget_vehicle_small` 及未登录/未绑车空状态层 `widget_vehicle_medium_empty` / `widget_vehicle_small_empty`）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 263`，官方 APK `classes3.dex` 核实控车按钮通过 `PendingIntent.getBroadcast` 触发 `VehicleWidgetActionReceiver` + OkHttp 后台接口执行且 `K5BH` / `LBAG` / `GT3G` 真机快照确认 `redirectedToOfficialApp: false`，保持 `foregroundLaunch: false` 后台静默直控）：支持同包油电双动力车况识别（`dualPowertrain: true`：燃油踏板/跨骑按 `tv_fuel_val` + `tv_fuel_total` 分数油格如 `2` + `/6` 精确折算油量百分比并在 `-/-` 无效态拒绝伪造读数；电动车型同步 `tv_mileage_val` 续航里程及充电态 `tv_charging_percent` + `tv_charging_text`）、车型昵称（`tv_vehicle_name`）、实车图（`iv_vehicle_image`）及多格式更新时间（`tv_update_time`，完整兼容当日 `更新于 HH:mm`、跨天 `更新于 M月d日` 与长期停放 `<N>天未点火`，并自动识别控车后 5 秒橙色瞬态回执与 Vivo `执行中…` 加载态）；显式剔除 `tv_location_text` 街道定位地址与 `btn_action_nav`「投屏」纯跳页入口以严守隐私与动作边界。底部车控槽位支持电源/电门锁（`power_on` -> `ENGINE`「电源」：`解锁` -> `确认解锁` 3 秒窗口内按 `450ms..2400ms` 方向级自动二次点按确认，`上锁` 单次直发）、设防撤防（`lock` -> `LOCK`「车锁」：`撤防` 已设防待解防 / `设防` 未设防待设防，油摩隐藏该槽时自动收敛）与寻车鸣笛（`find` -> `FIND`「寻车」），接入米家语音（`SUNDIROHONDA_EXTERNAL`）与系统快捷磁贴。

## 广汽昊铂 v1（`hyptec-v1.brandpack`）

- 对应官方 App：`广汽昊铂` `1.9.4`（`versionCode=120`，`com.aion.hyperapp`，开发者与运营主体：广汽埃安新能源汽车股份有限公司，备案号 `粤ICP备17161275号-11A`），签名证书 SHA-256：`977f4e0165317f06e0dec25404a40c9b71ef7c55e1855b8c94d5bdae23928743`。
- 目标组件：`com.ds.widget.widget.VehicleLargeWidget`（4×4 大卡 `widget_4x4`，同时兼容 4×2 `widget_4x2`；请勿绑定无控车按钮的 2×2 `VehicleSmallWidget`）。
- 试装适配（`minPhoneVersionCode: 203`，官方 `AndroidManifest.xml` 注册 `com.ds.widget.widget.action.CAR_CONTROL_APP` -> `CarControlService` 后台广播服务且 `A6KP` / `PL6H` / `LGHL` 真机快照确认 `redirectedToOfficialApp: false`，保持 `foregroundLaunch: false` 后台静默直控）：支持车型名称（`tv_logo`）、综合续航（`tv_range` + `tv_km`）、纯电单能量与增程双能量油电百分比及三色进度条（`tv_single_percent` / `tv_charge_percent` + `progressSingleBarCharge*` / `progressCharge*`、`tv_oil_percent` + `progressSingleBarOil*` / `progressBarOil*`）、操作提示（`tv_toast_text`）、实车图（`ic_car`）及刷新时间（`tv_refresh_time` / `ll_refresh`）同步，未登录层（`fr_login`）可见时自动拦截，并显式剔除 `tv_address` 街道定位字段以防止位置隐私外露。底部四自定义槽位（`btn_wrapper_1..4` + `icon_1..4` + `loading1..4`，前缀 `ic_`）覆盖已与四份真机快照完成指纹闭环的车锁、空调、后备箱、车窗（单键触发避免细箭头跨密度翻转）与寻车五项核心车控，接入米家语音（`HYPTEC_EXTERNAL`）、系统快捷磁贴与通用蓝牙钥匙。

## 赛科龙 v1（`cyclone-v1.brandpack`，两轮燃油摩托）

- 对应官方 App：`赛科龙` `1.6.20`（`versionCode=185`，`com.jczy.cyclone`，开发者与运营主体：宗申集团旗下重庆宗申机车工业制造有限公司，备案号 `渝ICP备09055461号-5A`），签名证书 SHA-256：`eb8c176596a09821cc92512c2210f118c9807b017860042be9ee09877f4ee75a`。
- 目标组件：`com.jczy.cyclone.MyWidgetProvider`（4×2 车控小组件 `item_component`）。
- 试装适配（`vehicle_type: "two_wheel"`，`minPhoneVersionCode: 271`，全量字节码确认按钮采用 `PendingIntent.getBroadcast` 发送 `com.jczy.cyclone.action.WIDGET_UNLOCK` 由 `WidgetControlExecutor.unlockDevice` 后台直控，保持 `foregroundLaunch: false`）：支持车型名称（`tv_model_name`）、剩余油量百分比（`tv_oil`，兼容 `"油量：80%"` 前缀提取及无续航估算车型 `odo` 隐藏态，如真机快照 `FB-261230-UFYN`）、剩余续航里程（`tv_mileage`）、电瓶电压（`tv_voltage`）、实车图（`my_mo_car_img`）及更新时间（`tv_update_time` / `iv_refresh`）同步，加载遮罩（`ll_loading`）与未绑车层（`ll_bind`）可见时自动拦截，显式剔除 `tv_address` / `tzdh` 定位导航地址以严守隐私红线。底部控车区映射带 T-BOX 远控权限车型的单向「远程解锁」槽位（`unlock`，`mipmap/icon_unlock` -> `CarAction.UNLOCK`，无远控模块车型自动收敛为纯车况展示），接入米家语音（`CYCLONE_EXTERNAL` 仅解锁）与系统快捷磁贴。

## AITO 问界 v1（`aito-v1.brandpack`）

- 对应官方 App：`AITO` `3.0.3.310`（`versionCode=300033100`，`app.huawei.auto`，开发者与运营主体：华为软件技术有限公司，赛力斯集团 AITO 问界 M5 / M7 / M8 / M9 官方车主控车应用，备案号 `粤ICP备19015064号-23A`），签名证书 SHA-256：`6094097179e76d31d8d0bf475d9c3b9d25996a0985ab8efd0f7ed3324f62c396`。
- 目标组件：`app.huawei.auto.vehicle.appwidget.VehAppWidget42`（4×2 车控小组件 `veh_app_widget`；请勿绑定无控车按钮的 2×2 `VehAppWidget22`）。
- 试装适配（`minPhoneVersionCode: 203`，字节码 `VehAppWidgetContainer` 确认控车按钮统一通过 `PendingIntent.getActivity` 携带 `operate_cmd` 拉起前台执行且真机快照 `FB-261231-T58U` 实证 `redirectedToOfficialApp: true`，标记 `foregroundLaunch: true`）：支持车名（`tv_veh_name_4_2`）、常规态与告警气泡态双续航节点自动切换（`tv_veh_mileage_title_4_2_copy` / `tv_veh_mileage_title_2_4`）、电量百分比（`tv_veh_battery_2_4`）、增程车型油量百分比（`tv_veh_fuel_2_4`，纯电车型自动隐藏）、驻车/行车状态（`tv_veh_move_status_title_4_2`）、实车图（`iv_veh_model`）及后台广播刷新时间（`tv_veh_update_time` / `layout_veh_widget_refresh_4_2` / `veh_widget_refresh_loading_4_2`）同步，未绑车层（`incl_veh_app_widget_bind_2_4`）可见时自动拦截。底部四自定义槽位（`layout_veh_widget_one_2_4..four_2_4` -> `iv_veh_widget_one..four`，前缀 `ic_veh_widget_`）按字节码 `1001..1020` 与 `72×72` PNG 资源精确映射车锁、空调、后备箱、车窗、闪灯鸣笛/闪灯寻车、前备箱、充电口、天窗、远程启动、立即备车及左右侧滑门共 12 项车控，接入米家语音（`AITO_EXTERNAL`）、OPPO 小布确认页与系统快捷磁贴。
