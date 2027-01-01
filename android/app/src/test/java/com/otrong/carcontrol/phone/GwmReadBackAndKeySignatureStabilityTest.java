package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests (zero Robolectric) for Great Wall ({@code gwm-v3}) same-minute
 * non-proximity readback and async vehicle-image generic-key signature stability.
 */
public final class GwmReadBackAndKeySignatureStabilityTest {

    private static Path resolveBrandPacksDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("..", "..", "brand-packs"),
                Paths.get("..", "brand-packs"),
                Paths.get("brand-packs"));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to locate brand-packs directory");
    }

    private static String readPhoneSource(String fileName) throws Exception {
        List<Path> candidates = Arrays.asList(
                Paths.get("src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("android", "app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            if (Files.isRegularFile(candidate)) {
                return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("Unable to locate source file: " + fileName);
    }

    private static BrandConfig loadVerifiedBrand(String packFileName) throws Exception {
        byte[] bytes = Files.readAllBytes(resolveBrandPacksDir().resolve(packFileName));
        BrandPack pack = BrandPackStore.verified(bytes);
        assertNotNull(pack);
        return new BrandConfig(pack);
    }

    @Test
    public void nonProximityEntriesEnableSeparateButtonsSameMinuteReadBackForGwmWithoutFalsePositives() throws Exception {
        BrandConfig gwm = loadVerifiedBrand("gwm-v3.brandpack");
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.widgetLockMode(gwm));
        assertTrue(ActionRouter.isSeparateButtonsReadBackMode(
                gwm,
                GenericKeyEligibility.LockMode.NONE,
                Collections.<CarAction, BrandAdapter.Control>emptyMap()));
        assertFalse(ActionRouter.isSeparateButtonsReadBackMode(
                BrandConfig.GALAXY,
                GenericKeyEligibility.LockMode.NONE,
                Collections.<CarAction, BrandAdapter.Control>emptyMap()));
        assertFalse(ActionRouter.isSeparateButtonsReadBackMode(
                BrandConfig.LYNKCO,
                GenericKeyEligibility.LockMode.NONE,
                Collections.<CarAction, BrandAdapter.Control>emptyMap()));
        assertFalse(ActionRouter.isSeparateButtonsReadBackMode(
                BrandConfig.GEELY,
                GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                Collections.<CarAction, BrandAdapter.Control>emptyMap()));

        // Dual separate controls dynamically resolved on a mixed brand also enable separateMode
        Map<CarAction, BrandAdapter.Control> resolvedDualControls = new HashMap<CarAction, BrandAdapter.Control>();
        resolvedDualControls.put(CarAction.UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 42, 10L, "slot_2", "fp_u", "解锁",
                        "", null, null, 0L),
                "", "ready", "解锁", null, true));
        resolvedDualControls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 42, 10L, "slot_1", "fp_l", "闭锁",
                        "", ControlDirection.LOCK, null, 0L),
                "", "ready", "闭锁", ControlDirection.LOCK, true));
        assertTrue(ActionRouter.isSeparateButtonsReadBackMode(
                BrandConfig.GEELY,
                GenericKeyEligibility.LockMode.STATEFUL_SINGLE,
                resolvedDualControls));

        long sameMinuteTs = 1_767_236_940_000L; // 11:09 minute-precision timestamp
        List<ActionRouter.LegacyEntry> nonProximityEntries = Arrays.asList(
                ActionRouter.LegacyEntry.QUICK_TILE,
                ActionRouter.LegacyEntry.WEAR,
                ActionRouter.LegacyEntry.MI_HOME,
                ActionRouter.LegacyEntry.PHONE_WIDGET,
                ActionRouter.LegacyEntry.QUICK_ISLAND,
                ActionRouter.LegacyEntry.PHONE_KEY);

        for (int i = 0; i < nonProximityEntries.size(); i++) {
            ActionRouter.LegacyEntry entry = nonProximityEntries.get(i);

            // 1. Same-minute GWM UNLOCK ("11:09", motion "" -> "车辆已解锁", stateless tap button targetDirection=null)
            BrandAdapter.Target preUnlockTarget = new BrandAdapter.Target(
                    BrandConfig.Brand.EXTERNAL, 42, 10L, "appwidget_remote_function_two",
                    "fp_gwm_unlock", "解锁", "", null, null, 0L);
            ActionRouter.Dispatch unlockDispatch = new ActionRouter.Dispatch(
                    42, 10L, sameMinuteTs + 8_000L, CarAction.UNLOCK,
                    "appwidget_remote_function_two", preUnlockTarget.key(),
                    null, null, null, null, entry,
                    true, false, "", "veh-gwm-01", sameMinuteTs);
            BrandAdapter.Control postUnlockControl = new BrandAdapter.Control(
                    new BrandAdapter.Target(
                            BrandConfig.Brand.EXTERNAL, 42, 12L, "appwidget_remote_function_two",
                            "fp_gwm_unlock", "解锁", "", null, null, 0L),
                    "", "ready", "解锁", null, true);

            assertEquals("Without separateMode same-minute unlock degrades on " + entry,
                    ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                    ActionRouter.evaluateReadBack(
                            postUnlockControl, unlockDispatch, "veh-gwm-01", sameMinuteTs, "车辆已解锁", true, false, false));
            assertEquals("With separateMode same-minute unlock verifies target state on " + entry,
                    ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                    ActionRouter.evaluateReadBack(
                            postUnlockControl, unlockDispatch, "veh-gwm-01", sameMinuteTs, "车辆已解锁", true, true, false));

            // 2. Same-minute GWM LOCK after unlocked ("车辆已解锁" -> "" on settled rev+2)
            BrandAdapter.Target preLockTarget = new BrandAdapter.Target(
                    BrandConfig.Brand.EXTERNAL, 42, 12L, "appwidget_remote_function_one",
                    "fp_gwm_lock", "闭锁", "", ControlDirection.LOCK, null, 0L);
            ActionRouter.Dispatch lockDispatch = new ActionRouter.Dispatch(
                    42, 12L, sameMinuteTs + 25_000L, CarAction.LOCK,
                    "appwidget_remote_function_one", preLockTarget.key(),
                    null, null, null, ControlDirection.LOCK, entry,
                    true, false, "车辆已解锁", "veh-gwm-01", sameMinuteTs);
            BrandAdapter.Control postLockControl = new BrandAdapter.Control(
                    new BrandAdapter.Target(
                            BrandConfig.Brand.EXTERNAL, 42, 14L, "appwidget_remote_function_one",
                            "fp_gwm_lock", "闭锁", "", ControlDirection.LOCK, null, 0L),
                    "", "ready", "闭锁", ControlDirection.LOCK, true);

            assertEquals("With separateMode same-minute lock clearing unlocked banner verifies on " + entry,
                    ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                    ActionRouter.evaluateReadBack(
                            postLockControl, lockDispatch, "veh-gwm-01", sameMinuteTs, "", true, true, false));

            // 3. Guard against false positives: pre-unlocked same-minute redraw (14 -> 15) staying "车辆已解锁"
            ActionRouter.Dispatch alreadyUnlockedDispatch = new ActionRouter.Dispatch(
                    42, 14L, sameMinuteTs + 30_000L, CarAction.UNLOCK,
                    "appwidget_remote_function_two", preUnlockTarget.key(),
                    null, null, null, null, entry,
                    true, false, "车辆已解锁", "veh-gwm-01", sameMinuteTs);
            BrandAdapter.Control postAlreadyUnlockedRedraw = new BrandAdapter.Control(
                    new BrandAdapter.Target(
                            BrandConfig.Brand.EXTERNAL, 42, 15L, "appwidget_remote_function_two",
                            "fp_gwm_unlock", "解锁", "", null, null, 0L),
                    "", "ready", "解锁", null, true);
            assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                    ActionRouter.evaluateReadBack(
                            postAlreadyUnlockedRedraw, alreadyUnlockedDispatch, "veh-gwm-01", sameMinuteTs, "车辆已解锁", true, true, false));

            // 4. Guard against false positives: stateless FIND tap on GWM never claims TARGET_MATCHED
            BrandAdapter.Target preFindTarget = new BrandAdapter.Target(
                    BrandConfig.Brand.EXTERNAL, 42, 14L, "appwidget_remote_function_four",
                    "fp_gwm_find", "寻车", "", null, null, 0L);
            ActionRouter.Dispatch findDispatch = new ActionRouter.Dispatch(
                    42, 14L, sameMinuteTs + 35_000L, CarAction.FIND,
                    "appwidget_remote_function_four", preFindTarget.key(),
                    null, null, null, null, entry,
                    true, false, "车辆已解锁", "veh-gwm-01", sameMinuteTs);
            BrandAdapter.Control postFindControl = new BrandAdapter.Control(
                    new BrandAdapter.Target(
                            BrandConfig.Brand.EXTERNAL, 42, 15L, "appwidget_remote_function_four",
                            "fp_gwm_find", "寻车", "", null, null, 0L),
                    "", "ready", "寻车", null, true);
            assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                    ActionRouter.evaluateReadBack(
                            postFindControl, findDispatch, "veh-gwm-01", sameMinuteTs, "车辆已解锁", true, true, false));
        }
    }

    @Test
    public void genericKeySignatureRetainsInMemoryCarImageAcrossAsyncFramesAndHandlesCardFallbackTransitionsSafely() {
        CarImage.Packaged retainedCarImg = new CarImage.Packaged(
                "png_gwm_tank_320", Collections.singletonList("chunk0"));

        // 1. Live or retained non-rejected car image keeps identity:px_<hash> even on intermediate async text redraws
        assertEquals("2250:1735000100:px_gwmTank300",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "", retainedCarImg, "px_gwmTank300",
                        false, false, true, false));

        // 2. Loading frame returns "" so GenericKeyAutomation enters LOADING rather than flapping to card_<id>
        assertEquals("",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "", retainedCarImg, "px_gwmTank300",
                        false, false, true, true));

        // 3. Rejected backdrop or disabled car-image brand cleanly uses identity:card_<id>
        assertEquals("2250:1735000100:card_42",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "", retainedCarImg, "px_gwmTank300",
                        true, false, true, false));
        assertEquals("2250:1735000100:card_42",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "", null, "",
                        false, true, false, false));

        // 4. Cold-start settled reading before first async car bitmap arrives yields identity:card_<id>
        assertEquals("2250:1735000100:card_42",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "", null, "",
                        false, false, true, false));

        // 5. Explicit vehicle text (e.g. mileageValue brands) always takes precedence
        assertEquals("2250:1735000100:veh_坦克300",
                GalaxyWidgets.resolveGenericKeyCardSignature(
                        "2250:1735000100", 42, "坦克300", retainedCarImg, "px_gwmTank300",
                        false, false, true, false));

        Set<String> compatTank = new HashSet<String>(Arrays.asList("px_gwmTank300", "png_gwm_tank_320"));

        // 6. Bound while async car image was absent ("card_42") -> later frame renders car image ("px_gwmTank300"):
        //    MIGRATABLE upgrades persisted signature to the real pixel fingerprint
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:100:card_42", "2250:200:px_gwmTank300", compatTank, true, 42));
        assertEquals(GenericKeyAutomation.CardState.READY,
                GenericKeyAutomation.CardState.compare(
                        new GenericKeyAutomation.ReviewedWidget(42, "2250:200:px_gwmTank300"),
                        42,
                        "2250:100:card_42"));

        // 7. Bound with pixel fingerprint ("px_gwmTank300") -> cold-start transient frame before async car image
        //    yields "card_42" on the SAME widget 42: returns EXACT so monitoring stays READY without overwriting
        //    the saved pixel fingerprint in SharedPreferences
        assertEquals(GalaxyWidgets.KeySignatureMatch.EXACT,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2250:300:card_42", Collections.<String>emptySet(), true, 42));
        assertEquals(GenericKeyAutomation.CardState.READY,
                GenericKeyAutomation.CardState.compare(
                        new GenericKeyAutomation.ReviewedWidget(42, "2250:300:card_42"),
                        42,
                        "2250:200:px_gwmTank300"));

        // 8. Anti-crossover safety: once another car's image renders on widget 42, preserved "px_gwmTank300"
        //    strictly mismatches "px_otherGwmCar"
        Set<String> compatOther = Collections.singleton("px_otherGwmCar");
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2250:400:px_otherGwmCar", compatOther, true, 42));

        // 9. Different widget ID, unbound cardId, veh_ token mismatch, or app version change without recognized
        //    lock controls must strictly MISMATCH
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:100:card_99", "2250:200:px_gwmTank300", compatTank, true, 42));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2250:300:card_99", Collections.<String>emptySet(), true, 42));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2250:300:card_42", Collections.<String>emptySet(), true,
                        AppWidgetManager.INVALID_APPWIDGET_ID));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:veh_坦克300", "2250:300:card_42", Collections.<String>emptySet(), true, 42));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2260:300:card_42", Collections.<String>emptySet(), false, 42));
        assertEquals(GalaxyWidgets.KeySignatureMatch.EXACT,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmTank300", "2260:300:card_42", Collections.<String>emptySet(), true, 42));
    }

    @Test
    public void sourceGuardsConfirmUnconditionalLiveSeparateModeAndRetainedGenericKeyImageSignature() throws Exception {
        String routerSrc = readPhoneSource("ActionRouter.java");
        int evalIdx = routerSrc.indexOf("private WidgetReadBackJudge.Verdict evaluateLiveFlightReadBack(");
        assertTrue("ActionRouter.evaluateLiveFlightReadBack must exist", evalIdx >= 0);
        int evalEnd = routerSrc.indexOf("static boolean isSeparateButtonsReadBackMode(", evalIdx);
        assertTrue("isSeparateButtonsReadBackMode must follow evaluateLiveFlightReadBack", evalEnd > evalIdx);
        String evalBody = routerSrc.substring(evalIdx, evalEnd);
        int sepAssignIdx = evalBody.indexOf("boolean separateMode = isSeparateButtonsReadBackMode(");
        int genericProxBranchIdx = evalBody.indexOf("sent.entry() == LegacyEntry.GENERIC_PROXIMITY");
        assertTrue("separateMode must be computed unconditionally before GENERIC_PROXIMITY branch",
                sepAssignIdx > 0 && genericProxBranchIdx > sepAssignIdx);

        String widgetsSrc = readPhoneSource("GalaxyWidgets.java");
        int genSigIdx = widgetsSrc.indexOf("String genericKeyCardSignature(String identity)");
        assertTrue("GalaxyWidgets.genericKeyCardSignature must exist", genSigIdx >= 0);
        int genSigEnd = widgetsSrc.indexOf("record GenericLockCheck(", genSigIdx);
        String genSigBody = widgetsSrc.substring(genSigIdx, genSigEnd);
        assertFalse("genericKeyCardSignature must not drop retained carImage when carImageRevision lags view.revision",
                genSigBody.contains("card.carImageRevision == card.view.revision"));
        assertTrue("genericKeyCardSignature must delegate to resolveGenericKeyCardSignature",
                genSigBody.contains("resolveGenericKeyCardSignature("));
    }

    @Test
    public void gwmSlotLabelTransitionsVerifySameMinuteLockAndUnlockWhenMotionBannerStaysGone() {
        long sameMinuteTs = 1_767_236_940_000L;
        Boolean preNeutralSlot = WidgetReadBackJudge.parseSeparateLockSlotsExplicitState("解锁", "闭锁");
        Boolean postUnlockedSlot = WidgetReadBackJudge.parseSeparateLockSlotsExplicitState("已解锁", "闭锁");
        Boolean postLockedSlot = WidgetReadBackJudge.parseSeparateLockSlotsExplicitState("解锁", "已闭锁");
        assertNull(preNeutralSlot);
        assertEquals(Boolean.FALSE, postUnlockedSlot);
        assertEquals(Boolean.TRUE, postLockedSlot);

        BrandAdapter.Target unlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 42, 10L, "appwidget_remote_function_one",
                "fp_u0", "解锁", "", null, null, 0L);
        ActionRouter.Dispatch unlockSent = new ActionRouter.Dispatch(
                42, 10L, sameMinuteTs + 8_000L, CarAction.UNLOCK, "appwidget_remote_function_one",
                unlockTarget.key(), null, null, null, null, ActionRouter.LegacyEntry.QUICK_TILE,
                true, false, "", "veh-gwm-01", sameMinuteTs);
        BrandAdapter.Control unlockAfter = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 42, 11L, "appwidget_remote_function_one",
                "fp_u1", "解锁", "", null, null, 0L), "", "ready", "已解锁", null, true);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED,
                WidgetReadBackJudge.evaluateControl(
                        unlockSent, "veh-gwm-01", unlockAfter, 11L, sameMinuteTs,
                        "412|0|0|-1|87|", "412|0|0|-1|87|", "",
                        true, false, false, true, false, preNeutralSlot, postUnlockedSlot));

        // Real GWM 2.2.5 7EPJ locked frame: appwidget_status_car_status is GONE (""), Slot 2 flips "闭锁" -> "已闭锁"
        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 42, 20L, "appwidget_remote_function_two",
                "fp_l0", "闭锁", "", ControlDirection.LOCK, null, 0L);
        ActionRouter.Dispatch lockSent = new ActionRouter.Dispatch(
                42, 20L, sameMinuteTs + 22_000L, CarAction.LOCK, "appwidget_remote_function_two",
                lockTarget.key(), null, null, null, ControlDirection.LOCK, ActionRouter.LegacyEntry.QUICK_TILE,
                true, false, "", "veh-gwm-01", sameMinuteTs);
        BrandAdapter.Control lockAfter = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 42, 21L, "appwidget_remote_function_two",
                "fp_l1", "闭锁", "", ControlDirection.LOCK, null, 0L), "", "ready", "已闭锁", ControlDirection.LOCK, true);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED,
                WidgetReadBackJudge.evaluateControl(
                        lockSent, "veh-gwm-01", lockAfter, 21L, sameMinuteTs,
                        "412|0|0|-1|87|", "412|0|0|-1|87|", "",
                        true, false, false, true, false, preNeutralSlot, postLockedSlot));

        // Negative guard: already "已闭锁" before LOCK with no timestamp advance does not false-verify
        assertEquals(WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM,
                WidgetReadBackJudge.evaluateControl(
                        lockSent, "veh-gwm-01", lockAfter, 21L, sameMinuteTs,
                        "412|0|0|-1|87|", "412|0|0|-1|87|", "",
                        true, false, false, true, false, Boolean.TRUE, Boolean.TRUE));
    }

    @Test
    public void postUnlock3dCarStateRenderAndSlotSpinnerPreserveGenericKeyBindingWithoutWeakeningMultiCarIsolation() {
        // 1. GWM registers known vehicle image View ID "appwidget_car_image" for offscreen HostedView measurement
        assertEquals(Collections.singletonList("appwidget_car_image"),
                WidgetTree.knownBrandVehicleImageIds("GWM", null));

        // 2. Post-control 3D state-render window (e.g. 00:08 approach unlock -> 00:09 unlocked car render shift
        //    px_gwmLocked -> px_gwmUnlocked on same card) unions compatible hashes so key migrates smoothly
        Set<String> prevLocked = new LinkedHashSet<String>(Arrays.asList("px_gwmLocked", "png_gwm_locked_320"));
        Set<String> freshUnlocked = new LinkedHashSet<String>(Arrays.asList("px_gwmUnlocked", "png_gwm_unlocked_320"));
        Set<String> mergedCompat = GalaxyWidgets.mergeCompatibleStateRenderHashes(
                prevLocked, "px_gwmLocked", freshUnlocked, GalaxyWidgets.MAX_STATE_RENDER_COMPATIBLE_HASHES);
        assertTrue(mergedCompat.contains("px_gwmLocked"));
        assertTrue(mergedCompat.contains("px_gwmUnlocked"));

        // Separate lock slot entering transient "loading" spinner right after unlock click keeps lock control recognized
        BrandAdapter.Control spinningUnlockSlot = new BrandAdapter.Control(
                null, "加载中", "loading", "解锁", null, false, "appwidget_remote_function_one");
        BrandAdapter.Control readyLockSlot = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.EXTERNAL, 42, 12L, "appwidget_remote_function_two",
                        "fp_lock", "闭锁", "", ControlDirection.LOCK, null, 0L),
                "", "ready", "闭锁", ControlDirection.LOCK, true);
        assertTrue(GalaxyWidgets.isRecognizedSeparateUnlockControl(spinningUnlockSlot));
        assertTrue(GalaxyWidgets.isRecognizedSeparateLockControl(readyLockSlot));
        assertFalse(GalaxyWidgets.isRecognizedSeparateUnlockControl(
                new BrandAdapter.Control(null, "加载中", "loading", "", null, false, "")));

        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_gwmLocked", "2250:205:px_gwmUnlocked", mergedCompat, true, 42));

        // 3. Single-vehicle garage external state render shift (fob unlock / door open / day-night artwork)
        //    auto-heals cleanly when anti-crossover verdict is ALLOW and lock controls are recognized
        assertTrue(GalaxyWidgets.canAutoMigrateSingleGarageCarArtwork(
                "2250:200:px_gwmLocked", "2250:600:px_gwmDoorOpen", true, true));

        // 4. Multi-vehicle garage outside active control window or distinct veh_ vehicle names strictly MISMATCH
        assertFalse(GalaxyWidgets.canAutoMigrateSingleGarageCarArtwork(
                "2250:200:px_carA", "2250:600:px_carB", false, true));
        assertFalse(GalaxyWidgets.canAutoMigrateSingleGarageCarArtwork(
                "2250:200:veh_坦克300", "2250:600:veh_魏牌蓝山", true, true));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "2250:200:px_carA", "2250:600:px_carB", freshUnlocked, true, 42));
    }
}
