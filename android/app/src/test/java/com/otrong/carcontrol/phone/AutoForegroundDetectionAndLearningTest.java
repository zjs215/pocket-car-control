package com.otrong.carcontrol.phone;

import android.content.pm.ActivityInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure Java 8 unit tests (zero Java 9+ APIs, zero Robolectric) covering Phase 1 automatic
 * foreground/background execution probing, first-click runtime learning, queued-broadcast
 * dormancy detection, official-app upgrade auto-recovery, and declarative official-app
 * manual confirmation rules.
 */
public final class AutoForegroundDetectionAndLearningTest {

    private static JSONObject buildSchema1PackJson(
            Boolean foregroundLaunch,
            String executionMode,
            List<String> officialAppConfirmActions) throws JSONException {
        JSONObject fields = new JSONObject()
                .put("vehicleName", "tv_car_name")
                .put("login", "tv_login")
                .put("total", "tv_range")
                .put("motion", "tv_motion")
                .put("timePolicy", "host_observed");

        JSONArray slots = new JSONArray()
                .put(new JSONObject()
                        .put("container", "slot_lock")
                        .put("icon", "iv_lock")
                        .put("progress", "pb_lock"))
                .put(new JSONObject()
                        .put("container", "slot_trunk")
                        .put("icon", "iv_trunk")
                        .put("progress", "pb_trunk"));

        JSONArray actions = new JSONArray()
                .put(new JSONObject()
                        .put("id", "lock")
                        .put("label", "车锁")
                        .put("unlock", new JSONArray().put("ic_ctrl_locked"))
                        .put("lock", new JSONArray().put("ic_ctrl_unlocked")))
                .put(new JSONObject()
                        .put("id", "trunk")
                        .put("label", "后备箱")
                        .put("open", new JSONArray().put("ic_ctrl_trunk_closed"))
                        .put("close", new JSONArray().put("ic_ctrl_trunk_open")));

        JSONObject controls = new JSONObject()
                .put("profile", "icon_buttons")
                .put("vehicleContainer", "layout_controls")
                .put("refresh", "btn_refresh")
                .put("iconPrefix", "ic_ctrl_")
                .put("slots", slots)
                .put("actions", actions);
        if (foregroundLaunch != null) {
            controls.put("foregroundLaunch", foregroundLaunch.booleanValue());
        }
        if (executionMode != null) {
            controls.put("executionMode", executionMode);
        }
        if (officialAppConfirmActions != null) {
            JSONArray confirmArr = new JSONArray();
            for (int i = 0; i < officialAppConfirmActions.size(); i++) {
                confirmArr.put(officialAppConfirmActions.get(i));
            }
            controls.put("officialAppConfirmActions", confirmArr);
        }

        return new JSONObject()
                .put("schema", 1)
                .put("id", "CUSTOM_AUTO_PACK")
                .put("name", "测试车联")
                .put("version", 1)
                .put("packageName", "com.example.autocar")
                .put("provider", "com.example.autocar.widget.CarWidgetProvider")
                .put("officialVersion", 100L)
                .put("certificate", "6730fbbc28acbf53d1659c9c0b403952922b10a2deb03e03b8b3b8c70da12ac3")
                .put("layout", "widget_car_4x2")
                .put("fields", fields)
                .put("controls", controls);
    }

    @Test
    public void parsesExecutionModeAndDeclarativeOfficialConfirmActionsInSchema1Packs() throws Exception {
        // Default omitted -> AUTO, foregroundLaunch=false
        BrandPack defaultPack = BrandPack.parse(buildSchema1PackJson(null, null, null));
        assertFalse(defaultPack.controls().foregroundLaunch());
        assertEquals(ForegroundLaunchPolicy.ExecutionMode.AUTO, defaultPack.controls().executionMode());

        // Legacy foregroundLaunch=false omitted executionMode -> AUTO (eligible for correction if Activity)
        BrandPack legacyFalsePack = BrandPack.parse(buildSchema1PackJson(Boolean.FALSE, null, null));
        assertFalse(legacyFalsePack.controls().foregroundLaunch());
        assertEquals(ForegroundLaunchPolicy.ExecutionMode.AUTO, legacyFalsePack.controls().executionMode());

        // Explicit executionMode="background" locks background semantics
        BrandPack lockedBgPack = BrandPack.parse(buildSchema1PackJson(null, "background", null));
        assertFalse(lockedBgPack.controls().foregroundLaunch());
        assertEquals(ForegroundLaunchPolicy.ExecutionMode.BACKGROUND, lockedBgPack.controls().executionMode());

        // Explicit executionMode="foreground" sets foregroundLaunch=true without requiring redundant boolean
        BrandPack modeFgPack = BrandPack.parse(buildSchema1PackJson(null, "foreground", null));
        assertTrue(modeFgPack.controls().foregroundLaunch());
        assertEquals(ForegroundLaunchPolicy.ExecutionMode.FOREGROUND, modeFgPack.controls().executionMode());

        // Declarative officialAppConfirmActions works without any hardcoded brand ID
        BrandConfig confirmBrand = new BrandConfig(BrandPack.parse(
                buildSchema1PackJson(null, "auto", Arrays.asList("lock:unlock", "trunk"))));
        assertTrue(ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                confirmBrand, CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                confirmBrand, CarAction.LOCK, ControlDirection.LOCK));
        assertTrue(ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(
                confirmBrand, CarAction.TRUNK, ControlDirection.OPEN));

        // Conflicting foregroundLaunch and executionMode must be rejected
        try {
            BrandPack.parse(buildSchema1PackJson(Boolean.TRUE, "background", null));
            fail("Expected JSONException on conflicting foregroundLaunch=true and executionMode=background");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("冲突"));
        }
        try {
            BrandPack.parse(buildSchema1PackJson(Boolean.FALSE, "foreground", null));
            fail("Expected JSONException on conflicting foregroundLaunch=false and executionMode=foreground");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("冲突"));
        }
    }

    @Test
    public void layer1StaticPendingIntentProbePromotesGlobalOrPerActionForegroundZeroClick() throws Exception {
        BrandConfig brand = new BrandConfig(BrandPack.parse(buildSchema1PackJson(null, null, null)));
        LearnedExecutionStore store = LearnedExecutionStore.inMemory();
        Set<CarAction> declared = EnumSet.of(CarAction.LOCK, CarAction.TRUNK);

        // Case A: Mixed widget where only TRUNK launches an Activity while LOCK is background broadcast
        Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> mixedProbe =
                new EnumMap<CarAction, ForegroundLaunchPolicy.ClickTargetKind>(CarAction.class);
        mixedProbe.put(CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT);
        mixedProbe.put(CarAction.TRUNK, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY);

        assertTrue(store.recordStaticSlotProbe(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(),
                declared, mixedProbe, false));
        LearnedExecutionStore.BrandSnapshot mixedSnap = store.snapshot(brand, 100L);
        assertFalse(mixedSnap.learnedAllForeground());
        assertTrue(mixedSnap.hasActionSpecificLearnedRules());
        assertFalse(mixedSnap.requiresForegroundFor(CarAction.LOCK));
        assertTrue(mixedSnap.requiresForegroundFor(CarAction.TRUNK));
        // Lock remains eligible for background Generic Key without Shizuku!
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                GenericKeyEligibility.lockMode(brand, false, mixedSnap));
        assertFalse(GenericKeyEligibility.requiresShizukuRelay(brand, mixedSnap));

        // Case B: Package declares only the AppWidgetProvider in AndroidManifest and probed slot is Activity
        ActivityInfo onlyWidgetReceiver = new ActivityInfo();
        onlyWidgetReceiver.name = "com.example.autocar.widget.CarWidgetProvider";
        assertTrue(WidgetPendingIntentProbe.packageHasOnlyAppWidgetReceivers(
                new ActivityInfo[]{onlyWidgetReceiver},
                "com.example.autocar.widget.CarWidgetProvider"));

        ActivityInfo extraBgReceiver = new ActivityInfo();
        extraBgReceiver.name = "com.example.autocar.widget.WidgetControlReceiver";
        assertFalse(WidgetPendingIntentProbe.packageHasOnlyAppWidgetReceivers(
                new ActivityInfo[]{onlyWidgetReceiver, extraBgReceiver},
                "com.example.autocar.widget.CarWidgetProvider"));

        LearnedExecutionStore storeAll = LearnedExecutionStore.inMemory();
        Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> partialActivityProbe =
                new EnumMap<CarAction, ForegroundLaunchPolicy.ClickTargetKind>(CarAction.class);
        partialActivityProbe.put(CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY);
        partialActivityProbe.put(CarAction.TRUNK, ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN);

        assertTrue(storeAll.recordStaticSlotProbe(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(),
                declared, partialActivityProbe, true));
        LearnedExecutionStore.BrandSnapshot allSnap = storeAll.snapshot(brand, 100L);
        assertTrue(allSnap.learnedAllForeground());
        assertEquals(LearnedExecutionStore.LearnedSource.STATIC_PENDING_INTENT, allSnap.source());
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(brand, allSnap));
        assertTrue(GenericKeyEligibility.requiresShizukuRelay(brand, allSnap));
        assertEquals(GenericKeyEligibility.LockMode.NONE,
                GenericKeyEligibility.lockMode(brand, false, allSnap));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                GenericKeyEligibility.lockMode(brand, true, allSnap));
    }

    @Test
    public void layer2FirstClickRuntimeLearningPersistsEliminatesFalseReverseWarningAndRecoversOnAppUpgrade() throws Exception {
        BrandConfig brand = new BrandConfig(BrandPack.parse(buildSchema1PackJson(Boolean.FALSE, null, null)));
        LearnedExecutionStore store = LearnedExecutionStore.inMemory();
        Set<CarAction> declared = EnumSet.of(CarAction.LOCK, CarAction.TRUNK);

        // Before learning: user turning on foreground switch would be flagged as unnecessary override
        ForegroundLaunchPolicy.ExecutionDecision before = ForegroundLaunchPolicy.resolveExecution(
                brand, CarAction.LOCK, ControlDirection.UNLOCK, true, store.snapshot(brand, 100L));
        assertTrue(before.unnecessaryUserForegroundOverride());

        // First click on LOCK intercepts DIRECT_ACTIVITY
        assertTrue(store.recordObservedRuntimeClick(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(),
                declared, CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));
        // Duplicate click is idempotent
        assertFalse(store.recordObservedRuntimeClick(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(),
                declared, CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));

        LearnedExecutionStore.BrandSnapshot learnedV100 = store.snapshot(brand, 100L);
        assertTrue(learnedV100.requiresForegroundFor(CarAction.LOCK));
        assertEquals(LearnedExecutionStore.LearnedSource.RUNTIME_CLICK_ACTIVITY, learnedV100.source());

        // Unnecessary override warning is immediately suppressed and wearable prepare pre-blocks when switch OFF
        ForegroundLaunchPolicy.ExecutionDecision afterSwitchOn = ForegroundLaunchPolicy.resolveExecution(
                brand, CarAction.LOCK, ControlDirection.UNLOCK, true, learnedV100);
        assertTrue(afterSwitchOn.declaredForeground());
        assertTrue(afterSwitchOn.effectiveForegroundLaunch());
        assertFalse(afterSwitchOn.unnecessaryUserForegroundOverride());

        String wearBlocked = ForegroundLaunchPolicy.prepareBlockedHint(
                brand, CarAction.LOCK, ControlDirection.UNLOCK, false, false,
                brand.appName, true, null, learnedV100);
        assertTrue(wearBlocked.contains("未发送：需跳测试车联执行"));

        String subtitleOff = ForegroundLaunchPolicy.compactSettingsSubtitle(
                false, true, false, false, brand.appName);
        assertTrue(subtitleOff.contains("已自动识别该组件需拉起测试车联前台执行"));

        // Explicit executionMode="background" never auto-promotes
        BrandConfig lockedBg = new BrandConfig(BrandPack.parse(buildSchema1PackJson(null, "background", null)));
        assertFalse(store.recordObservedRuntimeClick(
                lockedBg.id, lockedBg.packageName, 100L, lockedBg.controls.executionMode(),
                declared, CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));

        // Official app upgrades to v200 and switches widget slots to background BroadcastReceiver
        Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> v200BgProbe =
                new EnumMap<CarAction, ForegroundLaunchPolicy.ClickTargetKind>(CarAction.class);
        v200BgProbe.put(CarAction.LOCK, ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT);
        v200BgProbe.put(CarAction.TRUNK, ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT);
        assertTrue(store.recordStaticSlotProbe(
                brand.id, brand.packageName, 200L, brand.controls.executionMode(),
                declared, v200BgProbe, false));
        LearnedExecutionStore.BrandSnapshot downgradedV200 = store.snapshot(brand, 200L);
        assertFalse(downgradedV200.requiresAnyForegroundJump());
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                GenericKeyEligibility.lockMode(brand, false, downgradedV200));
    }

    @Test
    public void layer3HealthyBackgroundZeroFrameStreakDetectsSuspectQueuedBroadcastAndClearsOnFrameProgress() throws Exception {
        BrandConfig brand = new BrandConfig(BrandPack.parse(buildSchema1PackJson(null, "auto", null)));
        LearnedExecutionStore store = LearnedExecutionStore.inMemory();

        // 1st zero-frame timeout on healthy package: not yet suspect
        assertTrue(store.recordHealthyBackgroundControlOutcome(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(), CarAction.LOCK, true));
        assertFalse(store.snapshot(brand, 100L).suspectQueuedBroadcast());

        // 2nd consecutive zero-frame timeout: becomes suspectQueuedBroadcast
        assertTrue(store.recordHealthyBackgroundControlOutcome(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(), CarAction.LOCK, true));
        LearnedExecutionStore.BrandSnapshot suspect = store.snapshot(brand, 100L);
        assertTrue(suspect.suspectQueuedBroadcast());
        assertEquals("AUTO(SUSPECT_QUEUED_BG:2)",
                suspect.diagnosticSummary(ForegroundLaunchPolicy.ExecutionMode.AUTO));

        // Enabling foreground switch while suspect is treated as intentional relay, not unnecessary override
        ForegroundLaunchPolicy.ExecutionDecision suspectSwitchOn = ForegroundLaunchPolicy.resolveExecution(
                brand, CarAction.LOCK, ControlDirection.LOCK, true, suspect);
        assertTrue(suspectSwitchOn.effectiveForegroundLaunch());
        assertFalse(suspectSwitchOn.unnecessaryUserForegroundOverride());

        // Subsequent real background frame progress clears the suspect streak automatically
        assertTrue(store.recordHealthyBackgroundControlOutcome(
                brand.id, brand.packageName, 100L, brand.controls.executionMode(), CarAction.LOCK, false));
        LearnedExecutionStore.BrandSnapshot cleared = store.snapshot(brand, 100L);
        assertFalse(cleared.suspectQueuedBroadcast());
        assertEquals(0, cleared.consecutiveHealthyNoFrameBgTimeouts());
    }

    @Test
    public void staticSourceWiringGuardEnsuresEndToEndRuntimeIntegration() throws Exception {
        List<String> candidates = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone",
                "android/app/src/main/java/com/otrong/carcontrol/phone",
                "../app/src/main/java/com/otrong/carcontrol/phone");
        File phoneDir = null;
        for (int i = 0; i < candidates.size(); i++) {
            File dir = new File(candidates.get(i));
            if (new File(dir, "GarageApp.java").isFile()) {
                phoneDir = dir;
                break;
            }
        }
        assertNotNull("Unable to locate phone source directory", phoneDir);

        String garageSrc = new String(
                Files.readAllBytes(new File(phoneDir, "GarageApp.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(garageSrc.contains("LearnedExecutionStore.fromSharedPreferences(prefs)"));
        assertTrue(garageSrc.contains("host.setExecutionProbeListener("));

        String widgetsSrc = new String(
                Files.readAllBytes(new File(phoneDir, "GalaxyWidgets.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(widgetsSrc.contains("maybeRunStaticExecutionProbe("));
        assertTrue(widgetsSrc.contains("listener.onRuntimeControlClickTargetObserved("));

        String routerSrc = new String(
                Files.readAllBytes(new File(phoneDir, "ActionRouter.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(routerSrc.contains("app.learnedForegroundSnapshot()"));
        assertTrue(routerSrc.contains("app.recordHealthyBackgroundControlOutcome("));
    }
}
