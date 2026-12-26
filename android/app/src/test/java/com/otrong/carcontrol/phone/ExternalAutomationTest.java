package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ExternalAutomationTest {

    @Test
    public void generatedTokensHaveHighEntropyAndConstantTimeVerificationRejectsTampering() {
        String tokenA = ExternalAutomationManager.generateRandomToken();
        String tokenB = ExternalAutomationManager.generateRandomToken();
        assertEquals(24, tokenA.length());
        assertNotEquals(tokenA, tokenB);

        assertTrue(ExternalAutomationManager.constantTimeTokenMatches(tokenA, tokenA));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches(tokenA, tokenB));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches(tokenA, ""));
        assertFalse(ExternalAutomationManager.constantTimeTokenMatches("short", "short"));
    }

    @Test
    public void validateRequestEnforcesFeatureSwitchTokenBrandCooldownAndActionId() {
        String secret = ExternalAutomationManager.generateRandomToken();
        ExternalAutomationManager.TriggerRequest validClimate =
                new ExternalAutomationManager.TriggerRequest("climate", "ZEEKR", secret, true);

        // 1. Feature disabled -> blocked even with valid token
        ExternalAutomationManager.ValidationResult disabled = ExternalAutomationManager.validateRequest(
                false, secret, "ZEEKR", validClimate, -1L, 10_000L);
        assertFalse(disabled.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.DISABLED, disabled.verdict());

        // 2. Wrong token -> blocked
        ExternalAutomationManager.ValidationResult badToken = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR",
                new ExternalAutomationManager.TriggerRequest("climate", "ZEEKR", "wrong_token_1234567890", true),
                -1L, 10_000L);
        assertFalse(badToken.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.INVALID_TOKEN, badToken.verdict());

        // 3. Brand mismatch -> prevents Car A's NFC sticker from triggering Car B
        ExternalAutomationManager.ValidationResult wrongBrand = ExternalAutomationManager.validateRequest(
                true, secret, "GALAXY", validClimate, -1L, 10_000L);
        assertFalse(wrongBrand.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.BRAND_MISMATCH, wrongBrand.verdict());

        // 4. Duplicate NFC tap within 1500ms -> rate-limited
        ExternalAutomationManager.ValidationResult duplicateTap = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR", validClimate, 10_000L, 10_800L);
        assertFalse(duplicateTap.allowed());
        assertEquals(ExternalAutomationManager.ValidationVerdict.RATE_LIMITED, duplicateTap.verdict());

        // 5. Valid car action -> allowed
        ExternalAutomationManager.ValidationResult allowed = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR", validClimate, 10_000L, 12_000L);
        assertTrue(allowed.allowed());
        assertEquals(CarAction.CLIMATE, allowed.carAction());
        assertFalse(allowed.refreshOnly());

        // 6. Refresh action -> allowed & marked refreshOnly
        ExternalAutomationManager.ValidationResult refresh = ExternalAutomationManager.validateRequest(
                true, secret, "ZEEKR",
                new ExternalAutomationManager.TriggerRequest("refresh", "", secret, false),
                -1L, 20_000L);
        assertTrue(refresh.allowed());
        assertNull(refresh.carAction());
        assertTrue(refresh.refreshOnly());
    }

    @Test
    public void confirmationPolicyUsesIndependentAutomationChannelAndHonorsForceConfirmOverride() {
        ConfirmationCoordinator.Settings allOff = new ConfirmationCoordinator.Settings(false, false, false);
        ConfirmationCoordinator.Settings wearableOnly = new ConfirmationCoordinator.Settings(true, false, false);
        ConfirmationCoordinator.Settings voiceOnly = new ConfirmationCoordinator.Settings(false, true, false);
        ConfirmationCoordinator.Settings automationOnly = new ConfirmationCoordinator.Settings(false, false, true);

        // Refresh never requires control confirmation dialog
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(true, automationOnly, true));

        // Wearable or Mi Home voice confirmations NO LONGER force NFC/automation confirmation
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(false, allOff, false));
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(false, wearableOnly, false));
        assertFalse(ExternalAutomationManager.requiresInteractiveConfirmation(false, voiceOnly, false));

        // Independent NFC/automation confirmation switch governs trigger dialog when forceConfirmAll is off
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(false, automationOnly, false));
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(false, null, false));

        // Global forceConfirmAll switch overrides per-action automation=false
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(true, allOff, false));
        assertTrue(ExternalAutomationManager.requiresInteractiveConfirmation(true, wearableOnly, false));
    }

    @Test
    public void highRiskActionsDefaultToAutomationConfirmationOnWhileRoutineActionsDefaultOff() {
        // Routine tap actions default to direct dispatch (false)
        CarAction[] routineActions = new CarAction[]{
                CarAction.LOCK, CarAction.UNLOCK, CarAction.CLIMATE, CarAction.CLIMATE_TOGGLE,
                CarAction.HEAT, CarAction.COOL, CarAction.PURIFY, CarAction.DEFROST,
                CarAction.LI_WHEEL, CarAction.FIND, CarAction.CHARGE_PORT, CarAction.SENTRY
        };
        for (int i = 0; i < routineActions.length; i++) {
            CarAction act = routineActions[i];
            assertFalse("Expected routine action to default off: " + act,
                    ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, act, null));
        }

        // High-risk physical opening & propulsion actions default to confirmation ON (true)
        CarAction[] highRiskActions = new CarAction[]{
                CarAction.TRUNK, CarAction.LI_FRUNK, CarAction.LI_LEFT, CarAction.LI_RIGHT,
                CarAction.ENGINE, CarAction.LI_REMOTE,
                CarAction.WINDOW_VENT, CarAction.WINDOW_OPEN, CarAction.WINDOW_TOGGLE, CarAction.SUNROOF
        };
        for (int i = 0; i < highRiskActions.length; i++) {
            CarAction act = highRiskActions[i];
            assertTrue("Expected high-risk action to default on: " + act,
                    ConfirmationCoordinator.defaultAutomation(BrandConfig.GALAXY, act, null));
        }

        // Lynk & Co dynamic slots follow resolved target category (high-risk vs routine)
        BrandAdapter.Target lynkLock = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_unlock", "fp1", "车锁", "车锁", null, LynkWidgetIcons.Kind.LOCK, 0L);
        BrandAdapter.Target lynkClimate = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_window", "fp2", "空调", "空调", null, LynkWidgetIcons.Kind.CLIMATE, 0L);
        BrandAdapter.Target lynkTrunk = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_kjck", "fp3", "后备箱", "后备箱", null, LynkWidgetIcons.Kind.TRUNK, 0L);
        BrandAdapter.Target lynkWindow = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_ccqk", "fp4", "车窗微开", "车窗微开", null, LynkWidgetIcons.Kind.WINDOW_VENT, 0L);
        BrandAdapter.Target lynkEngine = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_kjck", "fp5", "发动机", "发动机", null, LynkWidgetIcons.Kind.ENGINE, 0L);
        BrandAdapter.Target lynkUnknown = new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 1L, "fr_kjck", "fp6", "", "", null, null, 0L);

        assertFalse(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_UNLOCK, lynkLock));
        assertFalse(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_WINDOW, lynkClimate));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_KJCK, lynkTrunk));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_CCQK, lynkWindow));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_KJCK, lynkEngine));
        assertTrue(ConfirmationCoordinator.defaultAutomation(BrandConfig.LYNKCO, CarAction.LYNK_KJCK, lynkUnknown));
    }

    @Test
    public void readConfirmationSettingsIsolatesWearableVoiceAndAutomationPreferences() {
        final Map<String, Boolean> store = new java.util.HashMap<String, Boolean>();
        android.content.SharedPreferences prefs = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                android.content.SharedPreferences.class.getClassLoader(),
                new Class<?>[]{android.content.SharedPreferences.class},
                new java.lang.reflect.InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                        String name = method.getName();
                        if ("contains".equals(name)) {
                            return store.containsKey(args[0]);
                        }
                        if ("getBoolean".equals(name)) {
                            Boolean val = store.get(args[0]);
                            return val != null ? val : (Boolean) args[1];
                        }
                        throw new UnsupportedOperationException(name);
                    }
                });

        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 5, 1L, "lock_slot", "fp_lock", "车锁", "", ControlDirection.LOCK, null, 0L);
        BrandAdapter.Target trunkTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 5, 1L, "trunk_slot", "fp_trunk", "后备箱", "", null, null, 0L);

        // Defaults: LOCK -> wearable=true, voice=false, automation=false; TRUNK -> wearable=true, voice=false, automation=true
        ConfirmationCoordinator.Settings defaultLock = ConfirmationCoordinator.readConfirmationSettings(
                prefs, BrandConfig.GALAXY, CarAction.LOCK, lockTarget);
        assertTrue(defaultLock.wearable());
        assertFalse(defaultLock.voice());
        assertFalse(defaultLock.automation());

        ConfirmationCoordinator.Settings defaultTrunk = ConfirmationCoordinator.readConfirmationSettings(
                prefs, BrandConfig.GALAXY, CarAction.TRUNK, trunkTarget);
        assertTrue(defaultTrunk.wearable());
        assertFalse(defaultTrunk.voice());
        assertTrue(defaultTrunk.automation());

        // User can disable TRUNK automation confirmation while keeping TRUNK wearable confirmation ON
        String trunkKey = ConfirmationCoordinator.confirmationKey(BrandConfig.GALAXY, CarAction.TRUNK, trunkTarget);
        store.put(trunkKey + ".automation", Boolean.FALSE);
        ConfirmationCoordinator.Settings customTrunk = ConfirmationCoordinator.readConfirmationSettings(
                prefs, BrandConfig.GALAXY, CarAction.TRUNK, trunkTarget);
        assertTrue(customTrunk.wearable());
        assertFalse(customTrunk.voice());
        assertFalse(customTrunk.automation());

        // User can enable LOCK automation confirmation while turning LOCK wearable confirmation OFF
        String lockKey = ConfirmationCoordinator.confirmationKey(BrandConfig.GALAXY, CarAction.LOCK, lockTarget);
        store.put(lockKey + ".wearable", Boolean.FALSE);
        store.put(lockKey + ".automation", Boolean.TRUE);
        ConfirmationCoordinator.Settings customLock = ConfirmationCoordinator.readConfirmationSettings(
                prefs, BrandConfig.GALAXY, CarAction.LOCK, lockTarget);
        assertFalse(customLock.wearable());
        assertFalse(customLock.voice());
        assertTrue(customLock.automation());
    }

    @Test
    public void buildTriggerUriStringIncludesSchemeActionBrandAndToken() {
        String uri = ExternalAutomationManager.buildTriggerUriString("window_vent", "GALAXY", "tok_1234567890abcdef");
        assertEquals("otrong://carcontrol/trigger?action=window_vent&brand=GALAXY&token=tok_1234567890abcdef", uri);
    }

    @Test
    public void resolveTriggerControlTogglesSeparateLockAndUnlockSlotsByVehicleMotion() {
        Map<CarAction, BrandAdapter.Control> raw = buildDualLockRawControls();

        // Vehicle explicitly locked -> toggle to UNLOCK slot
        QuickTiles.ResolvedTile whenLocked = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "已锁车 · 车窗已关");
        assertEquals(CarAction.UNLOCK, whenLocked.dispatchAction());
        assertEquals("widget_action_3", whenLocked.control().target().slot());
        assertEquals("解锁", ExternalAutomationManager.triggerActionLabel(null, CarAction.LOCK, whenLocked));

        // Vehicle explicitly unlocked -> stay on LOCK slot
        QuickTiles.ResolvedTile whenUnlocked = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "未锁车 · 车窗已关");
        assertEquals(CarAction.LOCK, whenUnlocked.dispatchAction());
        assertEquals("widget_action_4", whenUnlocked.control().target().slot());
        assertEquals("上锁", ExternalAutomationManager.triggerActionLabel(null, CarAction.LOCK, whenUnlocked));

        // Unknown motion without prior stamp -> preserve default LOCK slot
        QuickTiles.ResolvedTile whenUnknown = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "");
        assertEquals(CarAction.LOCK, whenUnknown.dispatchAction());
        assertEquals("widget_action_4", whenUnknown.control().target().slot());

        // Non-lock action unaffected
        QuickTiles.ResolvedTile trunk = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.TRUNK, "已锁车 · 车窗已关");
        assertEquals(CarAction.TRUNK, trunk.dispatchAction());
        assertEquals("widget_action_2", trunk.control().target().slot());

        // Single stateful lock button unaffected
        Map<CarAction, BrandAdapter.Control> single = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        single.put(CarAction.LOCK, raw.get(CarAction.LOCK));
        QuickTiles.ResolvedTile singleRes = ExternalAutomationManager.resolveTriggerControl(
                null, single, CarAction.LOCK, "已锁车 · 车窗已关");
        assertEquals(CarAction.LOCK, singleRes.dispatchAction());
        assertEquals("widget_action_4", singleRes.control().target().slot());

        // Empty map returns null cleanly
        assertNull(ExternalAutomationManager.resolveTriggerControl(
                null, Collections.<CarAction, BrandAdapter.Control>emptyMap(), CarAction.LOCK, "已锁车"));
    }

    @Test
    public void resolveTriggerControlTogglesConsecutivelyWhenSeparateButtonWidgetLacksTelemetryOrIsUnrefreshed() {
        Map<CarAction, BrandAdapter.Control> raw = buildDualLockRawControls();
        ActionDispatchLedger ledger = new ActionDispatchLedger();

        // 1. Separate-button brand without door-lock telemetry text (e.g. BYD / Changan idle / GWM / Leapmotor):
        // Cold start tap 1 -> LOCK
        QuickTiles.ResolvedTile tap1 = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "", ledger.effectiveLockStampForCard(7), 10L, 1_000L);
        assertEquals(CarAction.LOCK, tap1.dispatchAction());
        ledger.recordEffectiveLockDispatch(7, 10L, "", 1_000L, ControlDirection.LOCK);

        // Tap 2 -> toggles to UNLOCK even when widget has no lock-state text and revision moved
        QuickTiles.ResolvedTile tap2 = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "", ledger.effectiveLockStampForCard(7), 12L, 120_000L);
        assertEquals(CarAction.UNLOCK, tap2.dispatchAction());
        assertEquals("解锁", ExternalAutomationManager.triggerActionLabel(null, CarAction.LOCK, tap2));
        ledger.recordEffectiveLockDispatch(7, 12L, "", 120_000L, ControlDirection.UNLOCK);

        // Tap 3 -> toggles back to LOCK
        QuickTiles.ResolvedTile tap3 = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "", ledger.effectiveLockStampForCard(7), 14L, 180_000L);
        assertEquals(CarAction.LOCK, tap3.dispatchAction());
        assertEquals("上锁", ExternalAutomationManager.triggerActionLabel(null, CarAction.LOCK, tap3));

        // 2. Unrefreshed widget status text after NFC unlock (6BNJ / HAJIRUI spinner rev+1 while text still says 已锁车):
        ledger.recordEffectiveLockDispatch(7, 20L, "已锁车 · 车窗已关", 200_000L, ControlDirection.UNLOCK);
        QuickTiles.ResolvedTile beforeRefresh = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "已锁车 · 车窗已关",
                ledger.effectiveLockStampForCard(7), 21L, 208_000L);
        assertEquals(CarAction.LOCK, beforeRefresh.dispatchAction());

        // Once stale window expires and a newer widget frame genuinely reports 已锁车 (e.g. locked via official App),
        // explicit widget telemetry regains precedence -> UNLOCK
        QuickTiles.ResolvedTile afterExternalLock = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "已锁车 · 车窗已关",
                ledger.effectiveLockStampForCard(7), 25L, 260_000L);
        assertEquals(CarAction.UNLOCK, afterExternalLock.dispatchAction());

        // 3. Official failure rollback (e.g. Changan 指令执行失败 on LOCK when door ajar) restores retry-LOCK
        ledger.recordEffectiveLockDispatch(7, 30L, "", 300_000L, ControlDirection.LOCK);
        ledger.onOfficialLockControlFailure(7, 30L, ControlDirection.LOCK);
        QuickTiles.ResolvedTile retryLockAfterFailure = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "", ledger.effectiveLockStampForCard(7), 31L, 305_000L);
        assertEquals(CarAction.LOCK, retryLockAfterFailure.dispatchAction());

        // 4. Passive BLE departure inferred lock unlocks blind separate-button widgets without overriding explicit 未锁车
        ledger.observeInferredLocked(7, 40L, "未锁车 · 车窗已关", 400_000L);
        QuickTiles.ResolvedTile blindInferred = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "", ledger.effectiveLockStampForCard(7), 40L, 402_000L);
        assertEquals(CarAction.UNLOCK, blindInferred.dispatchAction());
        QuickTiles.ResolvedTile explicitUnlockedWins = ExternalAutomationManager.resolveTriggerControl(
                null, raw, CarAction.LOCK, "未锁车 · 车窗已关",
                ledger.effectiveLockStampForCard(7), 40L, 402_000L);
        assertEquals(CarAction.LOCK, explicitUnlockedWins.dispatchAction());

        // 5. Multi-vehicle card isolation: card 99 ignores card 7's stamp
        assertNull(ledger.effectiveLockStampForCard(99));
        ledger.clearEffectiveLockState();
        assertNull(ledger.effectiveLockStampForCard(7));
    }

    @Test
    public void buildActionOptionsLabelsDualLockToggleAndDedicatedUnlockOption() {
        Map<CarAction, BrandAdapter.Control> dualRaw = buildDualLockRawControls();
        List<ExternalAutomationManager.ActionOption> dualOptions =
                ExternalAutomationManager.buildActionOptions(null, dualRaw, false);
        assertEquals(4, dualOptions.size());
        assertEquals("refresh", dualOptions.get(0).id());
        assertEquals("lock", dualOptions.get(1).id());
        assertEquals("车锁（按锁态切换上锁/解锁 · 已映射）", dualOptions.get(1).label());
        assertEquals("unlock", dualOptions.get(2).id());
        assertEquals("解锁（仅解锁 · 已映射）", dualOptions.get(2).label());
        assertEquals("trunk", dualOptions.get(3).id());

        Map<CarAction, BrandAdapter.Control> singleRaw = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        singleRaw.put(CarAction.LOCK, dualRaw.get(CarAction.LOCK));
        List<ExternalAutomationManager.ActionOption> singleOptions =
                ExternalAutomationManager.buildActionOptions(null, singleRaw, false);
        assertEquals(2, singleOptions.size());
        assertNotNull(singleOptions.get(1));
        assertEquals("lock", singleOptions.get(1).id());
        assertEquals("车锁（已映射）", singleOptions.get(1).label());
    }

    private static Map<CarAction, BrandAdapter.Control> buildDualLockRawControls() {
        BrandAdapter.Target unlockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 7, 1L, "widget_action_3", "fp_u",
                "解锁", "", null, null, 0L);
        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 7, 1L, "widget_action_4", "fp_l",
                "锁车", "", ControlDirection.LOCK, null, 0L);
        BrandAdapter.Target trunkTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 7, 1L, "widget_action_2", "fp_t",
                "尾门", "", null, null, 0L);
        BrandAdapter.Control unlockCtrl = new BrandAdapter.Control(unlockTarget, "", "ready", "解锁");
        BrandAdapter.Control lockCtrl = new BrandAdapter.Control(lockTarget, "", "ready", "锁车");
        BrandAdapter.Control trunkCtrl = new BrandAdapter.Control(trunkTarget, "", "ready", "尾门");

        Map<CarAction, BrandAdapter.Control> raw = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        raw.put(CarAction.TRUNK, trunkCtrl);
        raw.put(CarAction.UNLOCK, unlockCtrl);
        raw.put(CarAction.LOCK, lockCtrl);
        return raw;
    }
}
