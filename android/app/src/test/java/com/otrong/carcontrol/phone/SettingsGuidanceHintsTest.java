package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 JUnit4 unit tests covering cross-surface settings-path guidance hints and
 * Runtime Logs click-to-jump settings routing (zero Java 9+ APIs, zero Robolectric).
 */
public final class SettingsGuidanceHintsTest {

    @Test
    public void miHomeVoiceSwitchStateCheckDistinguishesUnknownVsOppositeAndPreservesStaticBrands() {
        // 1. Static directional button brands keep original widget-configuration guidance unchanged
        String[] staticNamespaces = new String[]{
                BrandConfig.BYD_NAMESPACE,
                BrandConfig.TRUMPCHI_NAMESPACE,
                BrandConfig.BLUELINK_NAMESPACE,
                BrandConfig.KIA_NAMESPACE
        };
        for (int i = 0; i < staticNamespaces.length; i++) {
            String ns = staticNamespaces[i];
            String blockWhenOpposite = MiHomeVoice.directionBlock(
                    ns, MiHomeVoice.Command.CLIMATE_CLOSE, ControlDirection.OPEN);
            String blockWhenUnknown = MiHomeVoice.directionBlock(
                    ns, MiHomeVoice.Command.CLIMATE_CLOSE, null);
            assertTrue(ns, blockWhenOpposite.contains("请在官方 App 小组件配置中添加"));
            assertTrue(ns, blockWhenUnknown.contains("请在官方 App 小组件配置中添加"));
            assertFalse(ns, blockWhenOpposite.contains("开关状态确认"));
            assertFalse(ns, blockWhenUnknown.contains("开关状态确认"));
            if (BrandConfig.BYD_NAMESPACE.equals(ns)) {
                assertTrue(blockWhenOpposite.contains("（或「一键熄火」）"));
            }
            assertEquals("", MiHomeVoice.directionBlock(
                    ns, MiHomeVoice.Command.CLIMATE_CLOSE, ControlDirection.CLOSE));
        }

        // 2. Non-static directional brands distinguish unknown (null) vs opposite (!= null) direction
        VoiceAdapter.Proposal galaxyUnlock = parseMiHome(BrandConfig.GALAXY, "GALAXY_V1:UNLOCK");
        assertNotNull(galaxyUnlock);
        assertEquals("", galaxyUnlock.directionBlock(ControlDirection.UNLOCK));
        assertEquals(
                "当前卡片「解锁」方向待确认，可在「车控授权 → 授权确认」关闭「开关状态确认」直控",
                galaxyUnlock.directionBlock(null));
        assertEquals(
                "当前卡片没有「解锁」方向的按钮（若车况滞后，可在「车控授权 → 授权确认」关闭「开关状态确认」直发）",
                galaxyUnlock.directionBlock(ControlDirection.LOCK));

        VoiceAdapter.Proposal lynkWindowClose = parseMiHome(BrandConfig.LYNKCO, "LYNKCO_V1:WINDOW_CLOSE");
        assertNotNull(lynkWindowClose);
        assertEquals("", lynkWindowClose.directionBlock(ControlDirection.CLOSE));
        assertEquals(
                "当前卡片「关闭车窗」方向待确认，可在「车控授权 → 授权确认」关闭「开关状态确认」直控",
                lynkWindowClose.directionBlock(null));
        assertEquals(
                "当前卡片没有「关闭车窗」方向的按钮（若车况滞后，可在「车控授权 → 授权确认」关闭「开关状态确认」直发）",
                lynkWindowClose.directionBlock(ControlDirection.OPEN));

        // 3. ActionRouter.resolveVoiceBlockedReason handles unknown-state Controls & closed-loop bypass
        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 3, 1L, "slot_lock", "fp_lock", "车锁", "", null, null, 0L);
        BrandAdapter.Control unknownDirLock = new BrandAdapter.Control(
                lockTarget, "请在手机核对车锁按钮", "unknown", "车锁");
        assertTrue(GarageApp.isDirectionUnknownBlock(unknownDirLock));

        // Directional MiHome command when switchStateCheck=true emits unified Item 1 unknown-direction copy
        assertEquals(
                "当前卡片「解锁」方向待确认，可在「车控授权 → 授权确认」关闭「开关状态确认」直控",
                ActionRouter.resolveVoiceBlockedReason(
                        unknownDirLock,
                        ControlDirection.UNLOCK,
                        "未映射",
                        "",
                        true,
                        BrandConfig.GALAXY_NAMESPACE,
                        CarAction.LOCK,
                        "解锁"));

        // Non-directional toggle MiHome command when switchStateCheck=true appends phone disable guidance
        String toggleBlocked = ActionRouter.resolveVoiceBlockedReason(
                unknownDirLock,
                null,
                "未映射",
                "",
                true,
                BrandConfig.GALAXY_NAMESPACE,
                CarAction.LOCK,
                "切换车锁");
        assertTrue(toggleBlocked.contains("请在手机核对车锁按钮"));
        assertTrue(toggleBlocked.contains(ControlPolicy.PHONE_STATE_CHECK_DISABLE_HINT));

        // Turning off switchStateCheck (false) unblocks direction-unknown control for direct voice dispatch
        assertEquals("", ActionRouter.resolveVoiceBlockedReason(
                unknownDirLock,
                ControlDirection.UNLOCK,
                "未映射",
                "",
                false,
                BrandConfig.GALAXY_NAMESPACE,
                CarAction.LOCK,
                "解锁"));

        // 4. MiHomeCommandList boolean .isEmpty() semantics remain unchanged
        Set<String> visibleSlots = new LinkedHashSet<String>(Collections.singletonList("slot_lock"));
        Map<CarAction, BrandAdapter.Control> unknownControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        unknownControls.put(CarAction.LOCK, new BrandAdapter.Control(lockTarget, "", "", "车锁"));
        MiHomeCommandList.Snapshot unknownSnap = MiHomeCommandList.read(
                BrandConfig.GALAXY, 3, true, visibleSlots, unknownControls);
        assertEquals("已配置 · 当前方向待确认", findCommandStatus(unknownSnap, MiHomeVoice.Command.UNLOCK));
        assertEquals("已配置 · 当前方向待确认", findCommandStatus(unknownSnap, MiHomeVoice.Command.LOCK_TOGGLE));

        BrandAdapter.Target lockedTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 3, 1L, "slot_lock", "fp_lock", "车锁", WidgetTree.LOCKED,
                ControlDirection.UNLOCK, null, 0L);
        Map<CarAction, BrandAdapter.Control> lockedControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        lockedControls.put(CarAction.LOCK, new BrandAdapter.Control(lockedTarget, "", "", "车锁"));
        MiHomeCommandList.Snapshot lockedSnap = MiHomeCommandList.read(
                BrandConfig.GALAXY, 3, true, visibleSlots, lockedControls);
        assertEquals("已配置", findCommandStatus(lockedSnap, MiHomeVoice.Command.UNLOCK));
        assertEquals("已配置 · 当前方向不可用", findCommandStatus(lockedSnap, MiHomeVoice.Command.LOCK));
    }

    @Test
    public void phoneFourSurfacesAndRearScreenEmitSameSourceDirectionUnknownGuidance() {
        BrandAdapter.Target target = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 8, 2L, "slot_ac", "fp_ac", "空调", "", null, null, 0L);
        BrandAdapter.Control unknownCtrl = new BrandAdapter.Control(
                target, "请在手机核对空调开关状态", "unknown", "空调");
        BrandAdapter.Control nonUnknownBlocked = new BrandAdapter.Control(
                target, "行驶中不可开启", "", "空调");

        // 1. ControlPolicy & AutomationTriggerActivity
        String decorated = ControlPolicy.decoratePhoneDirectionBlockReason(
                unknownCtrl.blockedReason(), true, true);
        assertEquals("请在手机核对空调开关状态（可在「车控授权 → 授权确认」关闭「开关状态确认」直控）", decorated);
        // Idempotent when already decorated
        assertEquals(decorated, ControlPolicy.decoratePhoneDirectionBlockReason(decorated, true, true));
        assertEquals("行驶中不可开启",
                ControlPolicy.decoratePhoneDirectionBlockReason("行驶中不可开启", false, true));
        assertEquals("请在手机核对空调开关状态",
                ControlPolicy.decoratePhoneDirectionBlockReason(unknownCtrl.blockedReason(), true, false));

        String nfcBlocked = AutomationTriggerActivity.resolveUnusableControlReason(
                BrandConfig.GALAXY, CarAction.CLIMATE, unknownCtrl, true);
        assertEquals(decorated, nfcBlocked);
        String nfcUnmapped = AutomationTriggerActivity.resolveUnusableControlReason(
                BrandConfig.GALAXY, CarAction.DEFROST, null, true);
        assertFalse(nfcUnmapped.contains("开关状态确认"));

        // 2. PhoneCockpitCard & MainActivity.onCockpitTileClicked helper
        Map<CarAction, BrandAdapter.Control> liveMap = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        liveMap.put(CarAction.CLIMATE, unknownCtrl);
        PhoneCockpitCard.Model cockpitChecked = PhoneCockpitCard.compileModel(
                BrandConfig.GALAXY,
                "银河 E5",
                new VehicleStatus(500, 100, 400, 80, 70, "已驻车", 1_735_080_660_000L, "06:51"),
                WearDialConfig.Snapshot.DEFAULT,
                liveMap,
                true,
                false,
                true);
        assertEquals(1, cockpitChecked.tiles().size());
        PhoneCockpitCard.TileModel acTile = cockpitChecked.tiles().get(0);
        assertFalse(acTile.ready());
        assertEquals(decorated, acTile.blockedReason());
        // Click resolution is idempotent and also works for raw launcher-shortcut TileModels
        assertEquals(decorated, PhoneCockpitCard.resolveBlockedTileClickHint(acTile, unknownCtrl, true));
        PhoneCockpitCard.TileModel rawShortcutTile = new PhoneCockpitCard.TileModel(
                CarAction.CLIMATE, CarAction.CLIMATE, "空调", "不可用", false, false, false,
                unknownCtrl.blockedReason());
        assertEquals(decorated, PhoneCockpitCard.resolveBlockedTileClickHint(rawShortcutTile, unknownCtrl, true));

        // 3. QuickSettingsTilePolicy (compact Tile.subtitle) + QuickTiles.unavailableClickHint (full toast/log hint)
        QuickSettingsTilePolicy.Presentation unknownStatePres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.CLIMATE, true, unknownCtrl, true);
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, unknownStatePres.state());
        assertEquals("方向待确认 · 点此查看", unknownStatePres.subtitle());
        assertEquals(
                "「空调」暂不可用：请在手机核对空调开关状态（可在「车控授权 → 授权确认」关闭「开关状态确认」直控）",
                QuickTiles.unavailableClickHint(
                        BrandConfig.GALAXY, CarAction.CLIMATE, "银河 E5",
                        true, true, false, true, unknownCtrl, unknownStatePres, true));

        // Directionless ready switch/lock tile (direction == null) also keeps brief Tile.subtitle + full click hint
        BrandAdapter.Control directionlessReadyLock = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 8, 2L, "slot_l", "fp_l", "车锁", "", null, null, 0L),
                "");
        QuickSettingsTilePolicy.Presentation dirNullPres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.LOCK, true, directionlessReadyLock, true);
        assertEquals(QuickSettingsTilePolicy.TileState.UNAVAILABLE, dirNullPres.state());
        assertEquals("方向待确认 · 点此查看", dirNullPres.subtitle());
        assertEquals(
                "「车锁」暂不可用：请先核对操作方向（可在「车控授权 → 授权确认」关闭「开关状态确认」直控）",
                QuickTiles.unavailableClickHint(
                        BrandConfig.GALAXY, CarAction.LOCK, "银河 E5",
                        true, true, false, true, directionlessReadyLock, dirNullPres, true));

        // Non-direction-unknown tile block keeps exact original reason
        QuickSettingsTilePolicy.Presentation nonUnknownPres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.CLIMATE, true, nonUnknownBlocked, true);
        assertEquals("行驶中不可开启", nonUnknownPres.subtitle());
        assertEquals("「空调」暂不可用：行驶中不可开启",
                QuickTiles.unavailableClickHint(
                        BrandConfig.GALAXY, CarAction.CLIMATE, "银河 E5",
                        true, true, false, true, nonUnknownBlocked, nonUnknownPres, true));

        // 4. XiaomiRearCardController compact sub-screen feedback
        assertEquals(
                "方向待确认·可在手机「授权确认」关状态确认",
                ControlPolicy.resolveRearBlockedFeedback(acTile.blockedReason(), true, true));
        assertEquals(
                "行驶中不可开启",
                ControlPolicy.resolveRearBlockedFeedback("行驶中不可开启", false, true));
        assertEquals(
                "按键暂不可用·请点刷新",
                ControlPolicy.resolveRearBlockedFeedback("", false, true));
    }

    @Test
    public void strictRefreshVoiceConfirmNfcConfirmAndQuickTilesDisabledHintsAlignWithThreeTabPaths() throws IOException {
        // 1. Strict refresh timeout & >10min expiration guidance
        String expectedRefreshSuffix = "（可在「车控授权 → 授权确认」关闭「控车前强制刷新」即点即发）";
        assertEquals(
                "深蓝刷新超时（9 秒未回帧），请稍后重试" + expectedRefreshSuffix,
                ActionRouter.refreshFailureMessage("深蓝", "cached", 9_020L, 60_000L, true));
        assertEquals(
                "深蓝刷新超时（9 秒未回帧）且车况已超过 10 分钟，请稍后重试" + expectedRefreshSuffix,
                ActionRouter.refreshFailureMessage("深蓝", "cached", 9_020L, 600_001L, true));
        assertEquals(
                "深蓝车况数据已过期（超过 10 分钟），请稍后重试" + expectedRefreshSuffix,
                ActionRouter.refreshFailureMessage("深蓝", "refreshed", 1_200L, 600_001L, true));
        // Non-timeout, non-expired generic failure or strictRefresh=false does NOT append strictRefresh suffix
        assertEquals(
                "深蓝车况未更新，请稍后重试",
                ActionRouter.refreshFailureMessage("深蓝", "blocked", 1_200L, 5_000L, true));
        assertEquals(
                "深蓝刷新超时（9 秒未回帧），请稍后重试",
                ActionRouter.refreshFailureMessage("深蓝", "cached", 9_020L, 60_000L, false));

        // dispatchLi stale reading block appends suffix only when entryReady=true and blocked by staleStrictReading
        assertEquals(
                "理想车况或确认已失效，请重新选择" + expectedRefreshSuffix,
                ActionRouter.dispatchLiEntryOrStaleMessage("理想", true, true));
        assertEquals(
                "理想车况或确认已失效，请重新选择",
                ActionRouter.dispatchLiEntryOrStaleMessage("理想", false, false));
        assertEquals(
                "理想车况或确认已失效，请重新选择",
                ActionRouter.dispatchLiEntryOrStaleMessage("理想", false, true));

        // 2. Phone MiHome voice confirmation dialog secondary hint
        assertEquals(
                "吉利银河 · 打开后备箱\n可在「车控授权 → 授权确认」关闭该动作的米家确认",
                VoiceSectionController.formatVoiceConfirmationMessage("吉利银河", "", "打开后备箱"));
        assertEquals(
                "理想汽车 · 理想 L6 · 授权驾驶\n可在「车控授权 → 授权确认」关闭该动作的米家确认",
                VoiceSectionController.formatVoiceConfirmationMessage("理想汽车", "理想 L6", "授权驾驶"));

        // 3. NFC / External Automation confirmation dialog conditional hints
        String forceAllMsg = AutomationTriggerActivity.formatConfirmationDialogMessage(
                "星舰 7（吉利银河）", "打开后备箱", true);
        assertTrue(forceAllMsg.contains("可在「无感 → NFC 碰一碰」关闭「所有控车动作强制弹窗确认」"));
        assertFalse(forceAllMsg.contains("关闭该动作的 NFC 确认"));

        String perActionMsg = AutomationTriggerActivity.formatConfirmationDialogMessage(
                "星舰 7（吉利银河）", "打开后备箱", false);
        assertTrue(perActionMsg.contains("可在「车控授权 → 授权确认」关闭该动作的 NFC 确认"));
        assertFalse(perActionMsg.contains("所有控车动作强制弹窗确认"));

        // 4. Quick Settings Tiles disabled three-tab path across QuickTiles & ActionRouter
        assertEquals("请先在口袋车控「无感 → 控制中心磁贴」开启开关", QuickTiles.QUICK_TILES_DISABLED_HINT);
        assertEquals(
                "请先在口袋车控「无感 → 控制中心磁贴」开启开关",
                QuickTiles.unavailableClickHint(
                        BrandConfig.GALAXY, CarAction.LOCK, "星舰 7",
                        false, false, false, true, null, null, true));

        String quickTilesSrc = readPhoneJava("QuickTiles.java");
        String actionRouterSrc = readPhoneJava("ActionRouter.java");
        assertFalse(quickTilesSrc.contains("请先在口袋车控开启「快捷开关」"));
        assertFalse(actionRouterSrc.contains("控制中心快捷开关未启用"));
        assertTrue(actionRouterSrc.contains("QuickTiles.QUICK_TILES_DISABLED_HINT"));
    }

    @Test
    public void runtimeLogWarningAnchorsResolveToSettingsRoutesAndPreserveNestedScrollAndSwipeGestures()
            throws IOException {
        // 1. All 8 required setting anchors resolve to the 5 target routes
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.CONFIRMATION_SETTINGS,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(1L, "未执行", "该操作需在「授权确认」开启跳转", true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.CONFIRMATION_SETTINGS,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(2L, "已拦截",
                                "米家语音解锁 · 当前卡片「解锁」方向待确认，可在「车控授权 → 授权确认」关闭「开关状态确认」直控",
                                true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.CONFIRMATION_SETTINGS,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(3L, "控制中心 · 空调",
                                "深蓝刷新超时（9 秒未回帧），请稍后重试（可在「车控授权 → 授权确认」关闭「控车前强制刷新」即点即发）",
                                true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.CONFIRMATION_SETTINGS,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(4L, "车锁准备被拦截",
                                "未发送：需跳奇瑞汽车执行，请在手机开启「允许跳转官方 App 执行」",
                                true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.COCKPIT_ARM,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(5L, "NFC 碰一碰未执行", "请先在口袋车控首页开启「允许车控」", true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.SEAMLESS_QUICK_TILES,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(6L, "控制中心 · 车锁",
                                "请先在口袋车控「无感 → 控制中心磁贴」开启开关", true)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.OVERLAY_PERMISSION,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(7L, "建议开启悬浮窗以自动唤醒锁屏解锁",
                                "开启悬浮窗与「后台弹出界面」可锁屏自动接力", false)));
        assertEquals(
                RuntimeLogSectionController.LogSettingTarget.NOTIFICATION_ACCESS,
                RuntimeLogSectionController.resolveLogSettingTarget(
                        new GarageApp.UiEvent(8L, "米家语音已暂停", "请授予口袋车控通知使用权", true)));

        // 2. Normal completion / saved receipts do NOT show redundant '前往设置 ›'
        assertNull(RuntimeLogSectionController.resolveLogSettingTarget(
                new GarageApp.UiEvent(9L, "授权确认设置已保存", "开关状态确认已关闭，控车前强制刷新已关闭", false)));
        assertNull(RuntimeLogSectionController.resolveLogSettingTarget(
                new GarageApp.UiEvent(10L, "免状态确认已直发解锁", "已关闭开关状态确认，按近场阈值直发", false)));
        assertNull(RuntimeLogSectionController.resolveLogSettingTarget(
                new GarageApp.UiEvent(11L, "车况已同步", "续航 510 km", false)));

        // 3. SettingsRouter default dispatch routes every enum value to its dedicated callback
        final int[] counts = new int[5];
        RuntimeLogSectionController.SettingsRouter router = new RuntimeLogSectionController.SettingsRouter() {
            @Override public void openControlConfirmationSettings() { counts[0]++; }
            @Override public void switchToCockpit() { counts[1]++; }
            @Override public void switchToSeamlessQuickTiles() { counts[2]++; }
            @Override public void openOverlayPermissionSettings() { counts[3]++; }
            @Override public void openNotificationAccessSettings() { counts[4]++; }
        };
        router.route(RuntimeLogSectionController.LogSettingTarget.CONFIRMATION_SETTINGS);
        router.route(RuntimeLogSectionController.LogSettingTarget.COCKPIT_ARM);
        router.route(RuntimeLogSectionController.LogSettingTarget.SEAMLESS_QUICK_TILES);
        router.route(RuntimeLogSectionController.LogSettingTarget.OVERLAY_PERMISSION);
        router.route(RuntimeLogSectionController.LogSettingTarget.NOTIFICATION_ACCESS);
        router.route(null);
        assertTrue(Arrays.equals(new int[]{1, 1, 1, 1, 1}, counts));

        // 4. Touch-slop tap guard & NestedLogScrollView horizontal/vertical gesture compatibility
        int slop = 8;
        assertTrue(RuntimeLogSectionController.isTapWithinTouchSlop(
                3f, -4f, slop, RuntimeLogSectionController.LOG_TOUCH_UNDECIDED));
        assertFalse(RuntimeLogSectionController.isTapWithinTouchSlop(
                14f, 2f, slop, RuntimeLogSectionController.LOG_TOUCH_UNDECIDED));
        assertFalse(RuntimeLogSectionController.isTapWithinTouchSlop(
                2f, 15f, slop, RuntimeLogSectionController.LOG_TOUCH_UNDECIDED));
        assertFalse(RuntimeLogSectionController.isTapWithinTouchSlop(
                2f, 2f, slop, RuntimeLogSectionController.LOG_TOUCH_HORIZONTAL_SWIPE));
        assertFalse(RuntimeLogSectionController.isTapWithinTouchSlop(
                2f, 2f, slop, RuntimeLogSectionController.LOG_TOUCH_VERTICAL_INNER));
        assertFalse(RuntimeLogSectionController.isTapWithinTouchSlop(
                2f, 2f, slop, RuntimeLogSectionController.LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF));

        // 5. Static source guards verifying lightweight MIUIX cyan link & MainActivity wiring
        String logControllerSrc = readPhoneJava("RuntimeLogSectionController.java");
        assertTrue(logControllerSrc.contains("static final String LOG_JUMP_CTA = \"前往设置 ›\";"));
        assertTrue(logControllerSrc.contains("ui.text(LOG_JUMP_CTA, 12, PhoneUiKit.MINT, true)"));
        assertFalse("Clickable log row must never block parent horizontal swipe interception",
                logControllerSrc.contains("item.getParent().requestDisallowInterceptTouchEvent(true)"));

        String mainSrc = readPhoneJava("MainActivity.java");
        assertTrue(mainSrc.contains("new RuntimeLogSectionController.SettingsRouter()"));
        assertTrue(mainSrc.contains("openConfirmationSettingsFromAutomation();"));
        assertTrue(mainSrc.contains("selectHomeTab(HomeLayoutMode.Tab.COCKPIT, false, true);"));
        assertTrue(mainSrc.contains("selectHomeTab(HomeLayoutMode.Tab.SEAMLESS, false, true);"));
        assertTrue(mainSrc.contains("ForegroundLaunchPolicy.openOverlayPermissionSettings("));
    }

    private static VoiceAdapter.Proposal parseMiHome(BrandConfig brand, String code) {
        return new MiHomeVoice().parse(
                brand,
                new VoiceAdapter.Notice(MiHomeVoice.PACKAGE, code, 60_000L, code, null, null));
    }

    private static String findCommandStatus(MiHomeCommandList.Snapshot snapshot, MiHomeVoice.Command target) {
        for (int i = 0; i < snapshot.rows().size(); i++) {
            MiHomeCommandList.Row row = snapshot.rows().get(i);
            if (row.command() == target) {
                return row.status();
            }
        }
        throw new AssertionError("Command not found in snapshot: " + target);
    }

    private static String readPhoneJava(String fileName) throws IOException {
        File cwd = new File(".").getCanonicalFile();
        File cursor = cwd;
        String rel = "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName;
        while (cursor != null) {
            File candidate = new File(cursor, rel);
            if (candidate.isFile()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                FileInputStream in = new FileInputStream(candidate);
                try {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Unable to locate " + rel + " from " + cwd);
    }
}
