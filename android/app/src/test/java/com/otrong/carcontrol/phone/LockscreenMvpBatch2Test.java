package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.*;

public final class LockscreenMvpBatch2Test {
    private static JSONObject minimalIconControlsJson() throws JSONException {
        return new JSONObject()
                .put("profile", "icon_buttons")
                .put("vehicleContainer", "layout_vehicle")
                .put("refresh", "btn_refresh")
                .put("iconPrefix", "ic_ctrl_")
                .put("timePrecision", "minute")
                .put("slots", new JSONArray()
                        .put(new JSONObject().put("container", "slot_1").put("icon", "img_1").put("progress", "prog_1"))
                        .put(new JSONObject().put("container", "slot_2").put("icon", "img_2").put("progress", "prog_2")))
                .put("actions", new JSONArray()
                        .put(new JSONObject()
                                .put("id", "lock")
                                .put("label", "车锁")
                                .put("unlock", new JSONArray().put("locked"))
                                .put("lock", new JSONArray().put("unlocked")))
                        .put(new JSONObject()
                                .put("id", "climate")
                                .put("label", "空调")
                                .put("open", new JSONArray().put("ac_off"))
                                .put("close", new JSONArray().put("ac_on"))));
    }

    @Test public void parsesBackwardCompatibleOptionalForegroundLaunchActionsInBrandPack() throws JSONException {
        // Omitted -> empty set, falls back cleanly to boolean foregroundLaunch
        LiAuto.Profile defaultProfile = LiAuto.Profile.parse(minimalIconControlsJson(), 1, VehicleType.CAR);
        assertFalse(defaultProfile.foregroundLaunch());
        assertFalse(defaultProfile.hasActionLevelForegroundRules());
        assertFalse(defaultProfile.requiresForegroundForAction(CarAction.LOCK));

        // Explicit per-action foregroundLaunchActions
        JSONObject mixedJson = minimalIconControlsJson()
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("lock"));
        LiAuto.Profile mixedProfile = LiAuto.Profile.parse(mixedJson, 1, VehicleType.CAR);
        assertTrue(mixedProfile.hasActionLevelForegroundRules());
        assertTrue(mixedProfile.requiresForegroundForAction(CarAction.LOCK));
        assertFalse(mixedProfile.requiresForegroundForAction(CarAction.CLIMATE));

        // Rejects undeclared action in foregroundLaunchActions
        JSONObject invalidJson = minimalIconControlsJson()
                .put("foregroundLaunchActions", new JSONArray().put("trunk"));
        try {
            LiAuto.Profile.parse(invalidJson, 1, VehicleType.CAR);
            fail("Expected JSONException for undeclared foregroundLaunchActions item");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("trunk"));
        }
    }

    @Test public void resolvesBrandByActionThreeTierExpectationsAndHarmonyNextContainer() {
        // 1. Silent background brand (e.g. BYD / Changan v4 / Galaxy)
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.SILENT_BACKGROUND,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "BYD", false, Set.of(), CarAction.LOCK, ControlDirection.UNLOCK, false));

        // 2. Xiaomi mixed action: door unlock requires official App confirmation; lock/climate stay silent
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.OFFICIAL_APP_CONFIRM,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "XIAOMI", false, Set.of(), CarAction.LOCK, ControlDirection.UNLOCK, false));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.SILENT_BACKGROUND,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "XIAOMI", false, Set.of(), CarAction.LOCK, ControlDirection.LOCK, false));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.SILENT_BACKGROUND,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "XIAOMI", false, Set.of(), CarAction.CLIMATE, ControlDirection.OPEN, false));

        // 3. Global foregroundLaunch=true brand (e.g. Chery / Mercedes / Niu)
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.RELAY_UNLOCK,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "CHERY", true, Set.of(), CarAction.CLIMATE, ControlDirection.OPEN, false));

        // 4. Per-action foregroundLaunchActions pack
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.RELAY_UNLOCK,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "CUSTOM", false, Set.of(CarAction.TRUNK), CarAction.TRUNK, ControlDirection.OPEN, false));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.SILENT_BACKGROUND,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "CUSTOM", false, Set.of(CarAction.TRUNK), CarAction.FIND, null, false));

        // 5. HarmonyOS NEXT container (DroITong / ZhuoYiTong / ChuJingYi) overrides to container warning
        assertTrue(LockscreenExpectationAndSelfTest.isHarmonyNextContainer("HUAWEI", "HUAWEI", "DroITong-5.0"));
        assertTrue(LockscreenExpectationAndSelfTest.isHarmonyNextContainer("HUAWEI", "zhuoyitong", ""));
        assertFalse(LockscreenExpectationAndSelfTest.isHarmonyNextContainer("Xiaomi", "Xiaomi", "OS2.0.101.0"));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.HARMONY_NEXT_CONTAINER,
                LockscreenExpectationAndSelfTest.resolveActionTier(
                        "BYD", false, Set.of(), CarAction.LOCK, ControlDirection.LOCK, true));
    }

    @Test public void summarizesDualSubjectRomDiagnosticsClearlyAcrossVendors() {
        LockscreenExpectationAndSelfTest.DualSubjectHealth miBlocked =
                new LockscreenExpectationAndSelfTest.DualSubjectHealth(
                        VendorKeepAlive.RomFamily.XIAOMI_HYPEROS,
                        false,
                        true,
                        true,
                        LockscreenExpectationAndSelfTest.ProbeTriState.DENIED,
                        LockscreenExpectationAndSelfTest.ProbeTriState.DENIED,
                        false,
                        "奇瑞汽车",
                        "com.digitalmall.chery",
                        true);
        assertTrue(miBlocked.pocketSummaryLine().contains("后台弹出界面未开启"));
        assertTrue(miBlocked.pocketSummaryLine().contains("锁屏显示未开启"));
        assertTrue(miBlocked.officialAppSummaryLine().contains("省电策略受限"));
        assertTrue(miBlocked.officialAppSummaryLine().contains("奇瑞汽车"));

        LockscreenExpectationAndSelfTest.DualSubjectHealth colorOsConflict =
                new LockscreenExpectationAndSelfTest.DualSubjectHealth(
                        VendorKeepAlive.RomFamily.COLOROS,
                        false,
                        false,
                        false,
                        LockscreenExpectationAndSelfTest.ProbeTriState.UNKNOWN_NEED_DRY_RUN,
                        LockscreenExpectationAndSelfTest.ProbeTriState.UNKNOWN_NEED_DRY_RUN,
                        true,
                        "零跑",
                        "com.dahua.leapmotor",
                        false);
        assertTrue(colorOsConflict.pocketSummaryLine().contains("悬浮窗未开启"));
        assertTrue(colorOsConflict.pocketSummaryLine().contains("ColorOS 已开隐藏最近任务"));
        assertTrue(colorOsConflict.officialAppSummaryLine().contains("完全允许后台行为"));
    }

    @Test public void dryRunSessionDistinguishesFullPassWakeOnlyRomBlockAndNoLockTimeout() {
        // Case 1: User fails to lock phone within 8s -> NOT_LOCKED_TIMEOUT
        LockscreenExpectationAndSelfTest.DryRunSession noLock =
                new LockscreenExpectationAndSelfTest.DryRunSession(101L);
        noLock.startWaitingForLock();
        assertTrue(noLock.onWaitLockTimeout());
        assertEquals(LockscreenExpectationAndSelfTest.DryRunOutcome.NOT_LOCKED_TIMEOUT, noLock.outcome());

        // Case 2: Phone locked, relay blocked silently by ROM (never reaches onCreate within 4.5s)
        LockscreenExpectationAndSelfTest.DryRunSession romBlocked =
                new LockscreenExpectationAndSelfTest.DryRunSession(102L);
        romBlocked.startWaitingForLock();
        assertTrue(romBlocked.onLockDetectedBeginProbe());
        assertTrue(romBlocked.onProbeLaunchWatchdogTimeout());
        assertEquals(LockscreenExpectationAndSelfTest.DryRunOutcome.BLOCKED_BY_ROM_BG_START, romBlocked.outcome());
        assertFalse(romBlocked.outcome().isPassed());

        // Case 3: Relay reaches lockscreen (background popup + show-on-lockscreen work!), user cancels PIN
        LockscreenExpectationAndSelfTest.DryRunSession wakeOnly =
                new LockscreenExpectationAndSelfTest.DryRunSession(103L);
        wakeOnly.startWaitingForLock();
        assertTrue(wakeOnly.onLockDetectedBeginProbe());
        assertTrue(wakeOnly.onRelayCreated(103L));
        // Watchdog does not mark blocked once relay already appeared on lockscreen
        assertFalse(wakeOnly.onProbeLaunchWatchdogTimeout());
        assertTrue(wakeOnly.onRelayCancelledOrTimedOut(103L));
        assertEquals(LockscreenExpectationAndSelfTest.DryRunOutcome.PASSED_WAKE_ONLY, wakeOnly.outcome());
        assertTrue(wakeOnly.outcome().isPassed());

        // Case 4: Full chain pass (woke lockscreen + Smart Lock / biometric unlock succeeded, zero control fired)
        LockscreenExpectationAndSelfTest.DryRunSession fullPass =
                new LockscreenExpectationAndSelfTest.DryRunSession(104L);
        fullPass.startWaitingForLock();
        assertTrue(fullPass.onLockDetectedBeginProbe());
        assertTrue(fullPass.onRelayCreated(104L));
        assertTrue(fullPass.onRelayUnlocked(104L));
        assertEquals(LockscreenExpectationAndSelfTest.DryRunOutcome.PASSED_FULL_CHAIN, fullPass.outcome());
        assertTrue(fullPass.outcome().isPassed());
        assertTrue(fullPass.outcome().detail.contains("未发送任何车控指令"));
    }
}
