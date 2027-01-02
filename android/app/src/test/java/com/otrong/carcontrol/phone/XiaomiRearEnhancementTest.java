package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class XiaomiRearEnhancementTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) return f;
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    private static String readUtf8(String relativeFromModule) throws Exception {
        File f = resolveProjectFile(relativeFromModule);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static SharedPreferences createInMemoryPrefs() {
        final Map<String, Object> store = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("putBoolean".equals(name) || "putString".equals(name)
                                || "putInt".equals(name) || "putLong".equals(name) || "putFloat".equals(name)) {
                            store.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name)) {
                            store.remove((String) args[0]);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            store.clear();
                            return proxy;
                        }
                        if ("commit".equals(name)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) return editor;
                        if ("contains".equals(name)) return store.containsKey((String) args[0]);
                        if ("getBoolean".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Boolean ? val : args[1];
                        }
                        if ("getString".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof String ? val : args[1];
                        }
                        if ("getAll".equals(name)) {
                            return Collections.unmodifiableMap(new HashMap<String, Object>(store));
                        }
                        return null;
                    }
                });
    }

    @Test
    public void carrierAndConfirmModesPreserveOriginalDefaultsAndAllowFreeSwitching() {
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearEnhancementPolicy.EnhancementOptions def = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertTrue(def.isAtDefault());
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, def.carrierMode());
        assertFalse(def.carrierMode().requiresOngoingNotification());
        assertTrue(def.carrierMode().usesSystemAppCard());
        assertFalse(def.carrierMode().usesDirectRearOverlay());
        assertEquals(XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP, def.confirmMode());
        assertFalse(def.showButtonLabels());
        assertTrue(def.autoHealDismissed());
        assertFalse(def.quietShadeNotice());
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, def.carrierMode().next());

        // Switch across NATIVE_CARD and WINDOW_OVERLAY in 3-mode coexistence
        XiaomiRearEnhancementPolicy.saveCarrierMode(prefs, XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD);
        XiaomiRearEnhancementPolicy.EnhancementOptions nativeOpts = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, nativeOpts.carrierMode());
        assertTrue(nativeOpts.carrierMode().requiresOngoingNotification());
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, nativeOpts.carrierMode().next());

        XiaomiRearEnhancementPolicy.saveCarrierMode(prefs, XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY);
        XiaomiRearEnhancementPolicy.EnhancementOptions overlayOpts = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, overlayOpts.carrierMode());
        assertFalse(overlayOpts.carrierMode().requiresOngoingNotification());
        assertTrue(overlayOpts.carrierMode().usesDirectRearOverlay());
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, overlayOpts.carrierMode().next());

        // Legacy KEY_DOUBLE_TAP=false migration before explicit confirmMode is written
        SharedPreferences legacySinglePrefs = createInMemoryPrefs();
        legacySinglePrefs.edit().putBoolean(XiaomiRearScreenModel.KEY_DOUBLE_TAP, false).apply();
        assertEquals(
                XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP,
                XiaomiRearEnhancementPolicy.loadOptions(legacySinglePrefs).confirmMode());

        // Tiered anti-mistouch cycling syncs legacy boolean cleanly
        XiaomiRearEnhancementPolicy.saveConfirmMode(prefs, XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY);
        assertEquals(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                XiaomiRearEnhancementPolicy.loadOptions(prefs).confirmMode());
        assertTrue(prefs.getBoolean(XiaomiRearScreenModel.KEY_DOUBLE_TAP, false));

        XiaomiRearEnhancementPolicy.saveConfirmMode(prefs, XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP);
        assertEquals(
                XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP,
                XiaomiRearEnhancementPolicy.loadOptions(prefs).confirmMode());
        assertFalse(prefs.getBoolean(XiaomiRearScreenModel.KEY_DOUBLE_TAP, true));

        // Button 2-char labels, auto-heal, quiet shade, and rear-camera face auth mode persistence
        XiaomiRearEnhancementPolicy.saveShowButtonLabels(prefs, true);
        XiaomiRearEnhancementPolicy.saveAutoHealDismissed(prefs, false);
        XiaomiRearEnhancementPolicy.saveQuietShadeNotice(prefs, true);
        XiaomiRearEnhancementPolicy.saveLockAuthMode(
                prefs, XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE);
        XiaomiRearEnhancementPolicy.EnhancementOptions updated = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertTrue(updated.showButtonLabels());
        assertFalse(updated.autoHealDismissed());
        assertTrue(updated.quietShadeNotice());
        assertEquals(XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE, updated.lockAuthMode());
    }

    @Test
    public void multiDisplayLockscreenJumpGateAllowsInteractiveRearScreenWhenPrimaryIsOffAndLocked() {
        // Classic wearable/BLE trigger: device locked, primary display OFF, global power non-interactive
        assertTrue(XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(true, true, true, false, false));

        // Rear-screen tap on Xiaomi 17/18 Pro: primary display OFF + Keyguard locked, global isInteractive=true because rear display is ON
        assertTrue(XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(true, true, true, true, true));

        // Front screen awake & interactive on Non-Xiaomi or rear screen OFF -> must NOT hijack front screen into virtual display
        assertFalse(XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(true, true, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(true, true, false, true, true));
        assertFalse(XiaomiRearEnhancementPolicy.isLockedPrimaryOffForJump(false, false, true, true, true));
    }

    @Test
    public void tieredConfirmAndHighRiskJumpResolutionRespectSafetyBoundaries() {
        // ALL_DOUBLE_TAP requires second tap for every action including low-risk LOCK/FIND/CLIMATE
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP,
                BrandConfig.GALAXY, CarAction.FIND, null));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.ALL_DOUBLE_TAP,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));

        // HIGH_RISK_ONLY allows 1-tap for L1 low-risk actions (LOCK, FIND, CLIMATE) and forces 2-tap for UNLOCK/TRUNK/WINDOW/ENGINE
        assertFalse(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.FIND, null));
        assertFalse(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.CLIMATE, null));
        assertFalse(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.LOCK, null));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.TRUNK, null));
        assertTrue(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.HIGH_RISK_ONLY,
                BrandConfig.GALAXY, CarAction.ENGINE, null));

        // SINGLE_TAP dispatches immediately when explicitly chosen by owner
        assertFalse(XiaomiRearEnhancementPolicy.requiresDoubleTapForAction(
                XiaomiRearEnhancementPolicy.ConfirmMode.SINGLE_TAP,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));

        // Jump high-risk resolution: upgrades CONFIRM_AFTER_UNLOCK to AUTO_ON_UNLOCK when rear origin + allowWhileLocked + explicit rear verification (with or without Shizuku)
        assertEquals(
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        true, true, true, true));
        assertEquals(
                LockedActionQueue.HighRiskMode.AUTO_ON_UNLOCK,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        true, true, true, false));
        // Never overrides explicit UNLOCKED_ONLY safety lock
        assertEquals(
                LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.UNLOCKED_ONLY,
                        true, true, true, true));
        // Single-tap mode without 2-tap confirmation keeps CONFIRM_AFTER_UNLOCK for L3 high-risk jump actions
        assertEquals(
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                XiaomiRearEnhancementPolicy.resolveEffectiveJumpHighRiskMode(
                        LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                        true, true, false, true));

        // Face-down phone front-screen wake suppression & native card auto-heal
        assertTrue(XiaomiRearEnhancementPolicy.shouldSuppressFrontScreenWakeOnLockedFallback(true, true, true));
        assertFalse(XiaomiRearEnhancementPolicy.shouldSuppressFrontScreenWakeOnLockedFallback(false, true, true));
        assertFalse(XiaomiRearEnhancementPolicy.shouldSuppressFrontScreenWakeOnLockedFallback(true, false, true));


    }

    @Test
    public void microLabelsAndCompactReceiptsStayCrispAndHonest() {
        PhoneCockpitCard.TileModel lockUnlocked = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "车锁", "当前未锁", true, false, true, null);
        PhoneCockpitCard.TileModel lockLocked = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "车锁", "已上锁", true, true, false, null);
        PhoneCockpitCard.TileModel trunkFourWheel = new PhoneCockpitCard.TileModel(
                CarAction.TRUNK, CarAction.TRUNK, "后备箱", "点击开启", true, false, false, null);
        PhoneCockpitCard.TileModel trunkTwoWheel = new PhoneCockpitCard.TileModel(
                CarAction.TRUNK, CarAction.TRUNK, "开启座桶", "点击开启", true, false, false, null);

        assertEquals("锁车", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(lockUnlocked, false, false));
        assertEquals("解锁", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(lockLocked, false, false));
        assertEquals("确认", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(lockLocked, false, true));
        assertEquals("尾门", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(trunkFourWheel, false, false));
        assertEquals("座桶", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(trunkTwoWheel, true, false));

        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                35, false, false, true, "13.5.0", 1086L, false, false, -1, false, -1, true);
        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                35, false, false, true, "13.5.0", 1086L, true, false, 13, false, 2000, true);

        assertEquals(
                "Shizuku未运行·请翻转",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "waiting_unlock", "已入队", "解锁车门", true, false, true, notRunning));
        assertEquals(
                "Shizuku未授权·请翻转",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "waiting_unlock", "已入队", "解锁车门", true, false, true, unauthorized));
        assertEquals(
                "请翻转在官方App确认",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "dispatched", "已拉起", "启动引擎", true, true, true, null));
        assertEquals(
                "请在主屏开启允许跳转",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "blocked", "需开启允许跳转官方 App", "解锁", true, false, false, null));

        assertEquals(
                "✓ 已完成「锁车」",
                XiaomiRearEnhancementPolicy.formatCompactObservationOutcome(
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED, "锁车", null));
        assertEquals(
                "已发送·请核对车况",
                XiaomiRearEnhancementPolicy.formatCompactObservationOutcome(
                        XiaomiRearEnhancementPolicy.ExecutionStage.TIMEOUT_UNVERIFIED, "寻车", null));
        assertTrue(XiaomiRearEnhancementPolicy.formatCompactObservationOutcome(
                XiaomiRearEnhancementPolicy.ExecutionStage.FAILED, "开窗", "车辆网络超时（错误码 504）").startsWith("✗ "));
    }

    @Test
    public void sourceGuardsEnforceZeroPasswordStorageZeroForbiddenMarketingTermsAndDualModeWiring() throws Exception {
        List<String> inspectedFiles = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearEnhancementPolicy.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostActivity.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostShellService.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java",
                "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        List<String> forbiddenMarketing = Arrays.asList(
                "免 Root", "免root", "零 Root", "零root", "免 Shizuku", "零 Shizuku");
        for (String rel : inspectedFiles) {
            String src = readUtf8(rel);
            for (String bad : forbiddenMarketing) {
                assertFalse(rel + " must not contain forbidden claim: " + bad, src.contains(bad));
            }
            assertFalse(rel + " must never reference competitor package com.like.linx", src.contains("com.like.linx"));
        }

        String manifestXml = readUtf8("src/main/AndroidManifest.xml");
        assertTrue("Manifest must register XiaomiRearHostActivity",
                manifestXml.contains("android:name=\".XiaomiRearHostActivity\""));
        assertTrue("XiaomiRearHostActivity must declare miui.rear.policy=1 for HyperOS 4 rear display eligibility",
                manifestXml.contains("android:name=\"miui.rear.policy\"")
                        && manifestXml.contains("android:value=\"1\""));
        assertTrue("XiaomiRearHostActivity must stay non-exported and isolated in dedicated rear_host taskAffinity",
                manifestXml.contains("android:taskAffinity=\"com.otrong.carcontrol.phone.rear_host\"")
                        && manifestXml.contains("android:launchMode=\"singleInstance\""));

        String proguardSrc = readUtf8("proguard-rules.pro");
        assertTrue("R8 must keep XiaomiRearHostShellService instantiated by Shizuku class name",
                proguardSrc.contains("com.otrong.carcontrol.phone.XiaomiRearHostShellService")
                        && proguardSrc.contains("com.otrong.carcontrol.phone.IRearHostShell*"));

        String overlaySrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java");
        assertTrue(overlaySrc.contains("XiaomiRearHostActivity.class"));
        assertTrue(overlaySrc.contains("XiaomiRearHostShellService.class"));
        assertTrue(overlaySrc.contains("moveRootTaskToDisplay"));
        assertTrue(overlaySrc.contains("FLAG_OWN_CONTENT_ONLY"));
        assertTrue(overlaySrc.contains("createDisplayContext(rearDisplay)"));
        assertTrue(overlaySrc.contains("TYPE_APPLICATION_OVERLAY"));
        assertTrue(overlaySrc.contains("FLAG_SHOW_WHEN_LOCKED"));
        assertTrue(overlaySrc.contains("removeViewImmediate"));
        assertFalse("Must never disable or kill Xiaomi subscreencenter", overlaySrc.contains("pm disable"));
        assertFalse("Must never store or inject vehicle PINs/passwords", overlaySrc.contains("ACTION_SET_TEXT"));

        String hostActSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostActivity.java");
        assertTrue("Host activity must abort immediately if front screen is interactive on DEFAULT_DISPLAY",
                hostActSrc.contains("isPrimaryDisplayInteractive()")
                        && hostActSrc.contains("finishAndRemoveTask()"));

        String cardCtrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue(cardCtrlSrc.contains("effectiveCarrierMode()"));
        assertTrue(cardCtrlSrc.contains("usesDirectRearOverlay()"));
        assertTrue(cardCtrlSrc.contains("nm.cancel(NOTIFICATION_ID)"));
        assertTrue(cardCtrlSrc.contains("prewarmJumpForRearTap("));
        assertTrue(cardCtrlSrc.contains("onExecutionObservationOutcome"));
        assertFalse("Must NOT downgrade rear card notification to PRIORITY_MIN (filtered out by HyperOS 4 subscreencenter)",
                cardCtrlSrc.contains("setPriority(Notification.PRIORITY_MIN)"));
        assertFalse(cardCtrlSrc.contains("miui.focus.param"));
        assertFalse(cardCtrlSrc.contains("deleteNotificationChannel("));

        String stageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        assertTrue(stageSrc.contains("setCarrierMode("));
        assertTrue(stageSrc.contains("setConfirmMode("));
        assertTrue(stageSrc.contains("setShowButtonLabels("));
        assertTrue(stageSrc.contains("formatDirectHostFallbackBanner("));

        String studioSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        assertTrue(studioSrc.contains("draftRearCarrierMode"));
        assertTrue(studioSrc.contains("draftRearConfirmMode"));
        assertTrue(studioSrc.contains("draftRearShowButtonLabels"));
    }

    @Test
    public void shizukuDirectHostModeAutomaticallyFallsBackToNativeCardWhenShizukuUnavailableOrPlacementFails() {
        assertTrue(XiaomiRearEnhancementPolicy.shouldAutoHealShadeDismissed(
                XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, true, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoHealShadeDismissed(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, true, true, true, true));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoHealShadeDismissed(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, true, true, true));

        // 1. NATIVE_CARD and SYSTEM_APP_CARD stay in their chosen modes regardless of Shizuku state
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, false, false));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, false, false));
        assertFalse(XiaomiRearEnhancementPolicy.isFallbackToNativeCardActive(
                XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, false, false));
        assertFalse(XiaomiRearEnhancementPolicy.isDirectOverlayFallbackActive(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, false, false));

        // 2. WINDOW_OVERLAY activates Shizuku direct host ONLY when Shizuku is ready AND host placement succeeded
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.isDirectOverlayFallbackActive(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, false));

        // 3. WINDOW_OVERLAY falls back to NATIVE_CARD when system card isn't registered, or SYSTEM_APP_CARD when registered
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, false, false));
        assertTrue(XiaomiRearEnhancementPolicy.isFallbackToNativeCardActive(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, false));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, false, true));
        assertTrue(XiaomiRearEnhancementPolicy.isDirectOverlayFallbackActive(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, true));

        // 4. Snapshot readiness & actionable fallback banner copy
        ShizukuJump.PrereqSnapshot notInstalled = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, false, "-", 0L, false, false, -1, false, -1, false);
        ShizukuJump.PrereqSnapshot notRunning = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.5.0", 1086L, false, false, -1, false, -1, false);
        ShizukuJump.PrereqSnapshot unauthorized = ShizukuJump.PrereqSnapshot.evaluate(
                36, false, false, true, "13.5.0", 1086L, true, false, 13, false, 2000, false);
        ShizukuJump.PrereqSnapshot readyEvenWithVirtualDisplayCleanupBlock = ShizukuJump.PrereqSnapshot.evaluate(
                36, true, false, true, "13.5.0", 1086L, true, false, 13, true, 2000, false);

        assertFalse(XiaomiRearEnhancementPolicy.isShizukuSnapshotReadyForRearHost(notInstalled));
        assertFalse(XiaomiRearEnhancementPolicy.isShizukuSnapshotReadyForRearHost(notRunning));
        assertFalse(XiaomiRearEnhancementPolicy.isShizukuSnapshotReadyForRearHost(unauthorized));
        assertTrue("Physical Display 1 rear host does not create VirtualDisplays so cleanupBlocked must not block it",
                XiaomiRearEnhancementPolicy.isShizukuSnapshotReadyForRearHost(readyEvenWithVirtualDisplayCleanupBlock));

        assertTrue(XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(notInstalled, false)
                .contains("安装并启动 Shizuku"));
        assertTrue(XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(notRunning, false)
                .contains("启动 Shizuku 服务"));
        assertTrue(XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(unauthorized, false)
                .contains("授权口袋车控"));
        assertTrue(XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(
                readyEvenWithVirtualDisplayCleanupBlock, true, false).contains("自动回退「原生卡片」"));
        assertTrue(XiaomiRearEnhancementPolicy.formatDirectHostFallbackBanner(
                readyEvenWithVirtualDisplayCleanupBlock, true, true).contains("自动回退「系统应用卡」"));
    }

    @Test
    public void wakePresentationSwipeUpGestureAndUnlockedPreParkPolicyDeliverLockscreenAppCardExperience() throws Exception {
        SharedPreferences prefs = createInMemoryPrefs();
        assertEquals(
                XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED,
                XiaomiRearEnhancementPolicy.loadOptions(prefs).wakePresentation());
        assertFalse(XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED.startsCollapsed());
        assertTrue(XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE.startsCollapsed());

        XiaomiRearEnhancementPolicy.saveWakePresentation(
                prefs, XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE);
        XiaomiRearEnhancementPolicy.EnhancementOptions loaded =
                XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertEquals(
                XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE,
                loaded.wakePresentation());
        assertFalse(loaded.isAtDefault());
        assertEquals(
                XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED,
                loaded.wakePresentation().next());

        // Unlocked pre-park policy: pre-parks onto physical Display 1 ONLY when WINDOW_OVERLAY + hardware rear + Shizuku ready + unlocked
        assertTrue(XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, true, true));
        assertFalse(XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.shouldPreParkDirectRearHost(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, false, false));

        // Swipe-up / tap expand from bottom capsule & swipe-down collapse from expanded cockpit
        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.EXPAND,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(true, 2f, -38f, 16f));
        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.EXPAND,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(true, 3f, -2f, 16f));
        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.NONE,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(true, 54f, -4f, 16f));

        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.COLLAPSE,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(false, 4f, 48f, 16f));
        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.TAP,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(false, 3f, 3f, 16f));
        assertEquals(
                XiaomiRearEnhancementPolicy.OverlayGesture.NONE,
                XiaomiRearEnhancementPolicy.classifyOverlayVerticalGesture(false, 2f, -48f, 16f));

        assertEquals(
                "▴ 车控 · 514 km",
                XiaomiRearEnhancementPolicy.formatSwipeHandleSummary("G7Ultra", "514 km · 82%"));
        assertEquals(
                "▴ 车控 · 185 km",
                XiaomiRearEnhancementPolicy.formatSwipeHandleSummary("领克大宝贝", "185 km · 电53% 油54%"));
        assertEquals(
                "▴ 小鹏 · 上滑控车",
                XiaomiRearEnhancementPolicy.formatSwipeHandleSummary("小鹏", "--"));

        // Source guards verifying parked sleep lifecycle, lockscreen task restoration, and wake presentation wiring
        String hostSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostActivity.java");
        assertTrue(hostSrc.contains("enterRearSleepState()"));
        assertTrue(hostSrc.contains("wakeFromRearSleepState()"));
        assertTrue(hostSrc.contains("configureCollapsedSwipeHandleBounds("));
        assertFalse("Pre-parking must never turn on rear screen prematurely",
                hostSrc.contains("FLAG_TURN_SCREEN_ON"));

        String overlaySrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java");
        assertTrue(overlaySrc.contains("restoreTaskToFrontOnDisplayViaShizukuBinder("));
        assertTrue(overlaySrc.contains("addPowerSaveWhitelistApp"));
        assertTrue(overlaySrc.contains("restoreTaskOnDisplay("));

        String cardSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue(cardSrc.contains("Intent.ACTION_USER_PRESENT"));
        assertTrue(cardSrc.contains("setWakePresentation("));

        String stageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        assertTrue(stageSrc.contains("setWakePresentation("));

        String studioSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        assertTrue(studioSrc.contains("draftRearWakePresentation"));
    }

    @Test
    public void swipeUpHandlePreventsSystemGesturePilferLossAndAutoResurfacesWhenCoveredBySubscreenCenter() throws Exception {
        // 1. Immediate ACTION_MOVE expansion beats HyperOS bottom system-gesture pilfering
        assertTrue(XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(2f, -14f, 16f));
        assertTrue(XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(-6f, -18f, 24f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(0f, -5f, 16f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(32f, -12f, 16f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldExpandCollapsedOnMove(0f, 18f, 16f));

        // 2. ACTION_CANCEL salvage rescues upward swipes interrupted by system edge gesture monitor
        assertTrue(XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(1f, -11f, 120L, 16f));
        assertTrue(XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(-4f, -15f, 240L, 24f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(2f, -3f, 120L, 16f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(30f, -10f, 120L, 16f));
        assertFalse(XiaomiRearEnhancementPolicy.shouldSalvageCollapsedExpandOnCancel(0f, -20f, 2_500L, 16f));

        // 3. Bounded auto-resurface policy when outside touch promotes com.xiaomi.subscreencenter above collapsed handle
        assertTrue(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, 0, -1L));
        assertTrue(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, 3, 260L));
        // Cooldown throttling (< 220ms) prevents tight focus ping-pong
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, 1, 90L));
        // Cap per rear-wake session (8) prevents unbounded resurface loops
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, XiaomiRearEnhancementPolicy.MAX_COVERED_RESURFACE_PER_WAKE, 500L));
        // Never resurface when already top-resumed, sleeping, or rear display is off
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, true, 0, -1L));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, false, false, false, 0, -1L));
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, true, false, 0, -1L));

        // 4. Root UID 0 & Shell UID 2000 callingPackage resolution must never pass invalid "root" package
        List<String> rootPkgs = Arrays.asList(
                XiaomiRearHostShellService.candidateCallingPackagesForPrivilegedUid(0));
        assertFalse("UID 0 must never pass non-existent 'root' package name to AppOps-checked moveTaskToFront",
                rootPkgs.contains("root"));
        assertTrue(rootPkgs.contains("android"));
        assertTrue(rootPkgs.contains("com.android.shell"));

        List<String> shellPkgs = Arrays.asList(
                XiaomiRearHostShellService.candidateCallingPackagesForPrivilegedUid(2000));
        assertEquals(Collections.singletonList("com.android.shell"), shellPkgs);

        // 5. Static source guards for lifted capsule bounds, gesture exclusions, transient focusable top-Z, and atomic studio commit
        String overlaySrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java");
        assertTrue(overlaySrc.contains("setSystemGestureExclusionRects("));
        assertTrue(overlaySrc.contains("MotionEvent.ACTION_MOVE"));
        assertTrue(overlaySrc.contains("MotionEvent.ACTION_CANCEL"));
        assertTrue(overlaySrc.contains("shouldExpandCollapsedOnMove("));
        assertTrue(overlaySrc.contains("shouldSalvageCollapsedExpandOnCancel("));
        assertTrue(overlaySrc.contains("bringExistingHostToFront("));
        assertFalse("Overlay controller must never pass invalid 'root' callingPackage to moveTaskToFront",
                overlaySrc.contains("\"root\""));

        String shellSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostShellService.java");
        assertFalse("Shell service must never pass invalid 'root' callingPackage to moveTaskToFront",
                shellSrc.contains("\"root\""));
        assertTrue(shellSrc.contains("bringExistingHostToFront("));

        String hostSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostActivity.java");
        assertTrue(hostSrc.contains("prepareForTopZAssertion()"));
        assertTrue(hostSrc.contains("onParkedHostCoveredWhileRearAwake("));
        assertTrue(hostSrc.contains("setSystemGestureExclusionRects("));

        String manifestXml = readUtf8("src/main/AndroidManifest.xml");
        assertTrue("XiaomiRearHostActivity must handle colorMode & fontScale changes without recreating on lockscreen",
                manifestXml.contains("colorMode|fontScale|layoutDirection"));

        String studioSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        assertTrue(studioSrc.contains("applyStudioBatchSettings("));
        assertTrue(studioSrc.contains("ThemeDialogs.updateDialogTitle("));
    }
}
