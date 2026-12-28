# 蓝牙钥匙场景与取证

## 怎么读回放

`BleKeyReplay.java` 用虚拟时间向同一工作树的 `CarProximityEngine`、`GalaxyKeyPowerSavePolicy`、`CabinPowerPolicy` 和 `ProximityMonitorRuntime` 输入模拟事件。两套参数是银河的 `VEHICLE_TUNED` 和通用、领克共用的 `VEHICLE_RESILIENT`。这些测试不启动 Android 服务。小鹏等品牌要另外核对各自的绑定、授权与车控路径。

- **88 组靠近**。手机已熄屏约 399 秒，刚建立可信钥匙连接，车机未连接。分别测试此前是否有持续 26 秒的真实监测无信号、连接后立即靠近或先等 16 秒。以 −75 dBm 为测试阈值，从 −78 开始，弱信号 −84 持续 1.5 秒，靠近段第 4 秒起为 −63。弱信号起点从 0 到 2.5 秒每次移动 250 毫秒。每次采样后用被测策略决定下一次采样时间。首次提案只允许在近场出现，模拟成功回执后继续采样，不得再次提案。
- **12 组反例**。每套参数和等待时间均测冷启动一直在车旁、手动干预后临时暂停、手动上锁后临时暂停。后两种不注入持续远场，恢复时应保留本轮抑制。真正持续远离能重置本轮状态，别把这种输入混入反例。
- **4 组进出车**。每套参数各测一次仅解锁和一次同时启用离开上锁。从远到近，模拟解锁回读后连接车机，稳定后分别验证暂停或低频测距。40 秒后断开，恢复监测，在车边停 12 秒再远离。两种设置均只提案解锁一次，只有启用上锁的设置允许远离后提案上锁一次。
- **比较单位**。`TUNED 16000 false 1250` 表示等待 16 秒、此前没有确认离车、弱信号在接通后 17.25 秒开始。JSON 中 `times_ms` 从建立钥匙连接起算，`-1` 表示观察期内无提案。输出的 `missed weak starts` 是弱信号开始时间。记录每组变化，任何提案变早也要核对近场证据。以下时间和阈值用于复现实验，产品变更需对照目标版本的策略与用例。

**历史对照**。手机 `phone-v1.1.0`（`b7098a50`）在无先前离车证据、延迟 16 秒时，两组参数各产生 9/11 次提案。连接后第 17 秒和第 19 秒采样，恰好错过从第 17.25 秒或 17.5 秒起的 1.5 秒弱信号。起点前移到第 17 秒就能采到，从而加快测距。这个例子用于判断某次改动有没有补上漏点，不能将 9/11 固定为合格线，也不能据此断言车主手机的故障原因。

## 修改哪一段就核对哪一段

| 风险 | 必须区分的输入与预期 | 优先读的测试或实现 |
| --- | --- | --- |
| 熄屏没反应 | 分开无广播、过滤后无有效样本、已有 GATT 但读不到 RSSI、已有近场却无提案。长熄屏后新连钥匙先按 500 毫秒采样，覆盖 15 秒边界、弱信号保护、静置降频、趋势恢复。弱信号本身不能授权开锁。 | `BleKeyScreenOffUnlockAndDiagnosticsTest`、`ScreenOffRangingReplayTest`、`GalaxyConnectedRssi` |
| 认错车或弹配对框 | 未配对、同名前缀多车、车机音频重名、伴随地址、随机地址轮换。核对候选列表、硬件过滤器、运行时身份和探测目标，不能用歧义候选覆盖主钥匙或触发车控。 | `GenericKeyCarAudioPopupGuardTest`、`GenericKeyProbePolicyTest`、`VehicleBeaconVerifierTest` |
| 误开锁或漏锁 | 车边冷启动、一次瞬时跳变、已开锁仍靠近、手动操作后切 Wi-Fi 或关蓝牙、暂停后立即恢复。分清持续远场、主动监测中 20 秒失联和 25 秒确认离车。主动暂停的时长不能充当离车证据。 | `CarProximityEngineTest`、`LateConnectionApproachTest`、`PocketProximityTest` |
| 时段和环境 | 对照仅解锁、同时上锁、仅提醒、默认档关闭、跨午夜、洗车、充电和家庭 Wi-Fi。中途改成省电档、退出 Doze 或取消授权时，旧定时器或旧会话回调不得重新发起主动探测或派发。 | `GalaxyUnlockProfilesTest`、`ChargingGateTest`、`NetworkProximityArbiterTest`、`ProximityMonitorRuntimeTest` |
| 开车仍在快扫 | 手机解锁、配对记录、普通 ACL、一次派发都不足以暂停。核对关联车机 A2DP/HFP 稳定 5 秒及本次靠近的新鲜证据。仅解锁且确认已开锁才可有界暂停，最长 90 秒。需要离开上锁、近车提醒或口袋离车判断时保留低频监测。无可靠锁态的独立按钮路径还需本轮解锁、近期近场、稳定音频 15 秒，最多降频。 | `CabinPowerPolicyTest`、`GenericKeyCarAudioMonitor`、`KeyRuntimeHistoryTest` |
| 下车没恢复 | 分开音频断开、音频协议断开但 ACL 仍在、瞬断重连、停车后车机延迟断开。允许监测时恢复窗口只启动一次，20 秒到期。断开后 10 秒保护期内不抢锁，人在车边时由 BLE 继续判断。通用 AUTO 与省电档分测，不能无限续快速扫描或绕过环境限制。 | `CarAudioFlapAndSeparateLockDebounceTest`、`DepartureGuardTest`、`CabinPowerPolicyTest` |
| 派发或回执异常 | 用模拟卡片区分显式开锁、显式上锁和切换按钮。方向不明、锁态冲突、取消、超时、重复请求和迟到回调不得反向操作或重复派发。检查失败后是否正确回滚。 | `BleKeyRehearsalTest`、`GalaxyKeyLockDeliveryPolicyTest`、`LynkWidgetAutomaticLockTest`、`SeparateButtonsAndOfficialFailureRollbackTest` |

同一策略在 `GalaxyProximityService`、`GenericKeyService`、`LynkKeyService` 分别接线。改共享代码时逐个核对入参及回调取消，特别看新广播是否重新请求快扫、旧 GATT 回调能否污染换车后的会话、暂停时是否释放测距唤醒锁及无用途的定位。检查需要的定位是否仍在。脚本不会执行这些服务的真实系统调用。

## 真机证据按会话排列

1. 取得授权后使用测试卡或应用内演练。实际车辆动作由车主在安全停车环境观察。不要用脚本远程开锁、上锁或改动车主设置。先记版本、系统、方案和环境，移除 VIN、车牌、地址、位置、SSID、账号和密钥。
2. 车机未接时分三轮，分别保持熄屏、只亮屏不解锁、再解锁手机。对齐同一引擎和会话的 `screen_off`、`doze_enter`、`doze_exit`、`screen_on`、`user_present`。逐项记扫描重启请求和结果、首个有效样本、可信连接、首个近场提案、`ActionRouter` 派发、官方回读、实车观察。事件按实测排序，缺失项写未知。唤醒前已有提案时优先查授权和派发，唤醒后才有首个样本时优先查过滤、系统回调和采样间隔。
3. 车机连接后单独记录音频协议、车辆锁态来源和年龄、扫描模式与实际时长、连接态 RSSI 间隔、探测、定位和唤醒锁。断开后记录恢复、近场交接及离开上锁。比较耗电要同机、同时间和相似路线，只切换一个条件。不要把界面标签或合成回放折算成实车成功率、续航提升。
