package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;
import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Strict Java 8 compatible unit tests verifying per-vehicle Mi Home / OPPO voice state
 * persistence across vehicle switches, per-vehicle custom command isolation, sibling conflict
 * validation, and multi-vehicle simultaneous online voice routing.
 */
public final class MultiVehicleVoiceOnlineTest {

    private static final String PACK_SHA_V1 =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PACK_SHA_V2 =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Test
    public void switchingVehiclesPreservesAndRestoresPerVehicleMiHomeVoiceWhileKeepingBackgroundOnline()
            throws Exception {
        InMemoryPrefs mem = new InMemoryPrefs();
        SharedPreferences prefs = mem.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(prefs);
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_300_000_000L;

        // 1. Create and arm Car A (GALAXY) with Mi Home voice ON.
        modules.selectBrand(BrandConfig.GALAXY, false);
        VehicleProfile carA = store.ensureVehicleForBrand(BrandConfig.GALAXY, false, now);
        carA = store.renameVehicle(carA.vehicleId(), "星舰7", now);
        prefs.edit()
                .putString(BrandConfig.GALAXY.cardsKey, "[{\"id\":101,\"bindings\":[]}]")
                .putInt("armedCardId", 101)
                .putString("armedBrand", BrandConfig.GALAXY.id)
                .putBoolean("miHomeVoiceEnabled", true)
                .apply();
        store.updateActiveAuthorization(
                BrandConfig.GALAXY, 101, true, "sig_a", VehicleIdentityAnchor.EMPTY, now + 10L);
        store.persistVehicleVoiceEnabled(
                carA.vehicleId(), BrandConfig.GALAXY, ModuleRegistry.Voice.MI_HOME, true);
        assertTrue(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GALAXY));

        // 2. Create and switch to Car B (LYNKCO), arm it, and also enable Mi Home voice ON.
        VehicleProfile carB = store.createVehicle(
                BrandConfig.LYNKCO, "领克08", 202, false, now + 20L);
        store.switchVehicle(
                carA.vehicleId(), carB.vehicleId(), modules,
                BrandConfig.GALAXY, BrandConfig.LYNKCO, true, "", now + 30L);
        // Newly created Car B starts with Mi Home voice OFF, while Car A stays ON in background!
        assertFalse(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.LYNKCO));
        assertTrue(store.isVehicleVoiceEnabled(
                carA.vehicleId(), BrandConfig.GALAXY, ModuleRegistry.Voice.MI_HOME));

        prefs.edit()
                .putString(BrandConfig.LYNKCO.cardsKey, "[{\"id\":202,\"bindings\":[]}]")
                .putInt("armedCardId", 202)
                .putString("armedBrand", BrandConfig.LYNKCO.id)
                .putBoolean("miHomeVoiceEnabled", true)
                .apply();
        store.updateActiveAuthorization(
                BrandConfig.LYNKCO, 202, true, "sig_b", VehicleIdentityAnchor.EMPTY, now + 40L);
        store.persistVehicleVoiceEnabled(
                carB.vehicleId(), BrandConfig.LYNKCO, ModuleRegistry.Voice.MI_HOME, true);
        assertTrue(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.LYNKCO));

        // 3. Create Car C (ZEEKR) with voice OFF and switch to it.
        VehicleProfile carC = store.createVehicle(
                BrandConfig.ZEEKR, "极氪001", 303, false, now + 50L);
        store.switchVehicle(
                carB.vehicleId(), carC.vehicleId(), modules,
                BrandConfig.LYNKCO, BrandConfig.ZEEKR, true, "", now + 60L);
        assertFalse(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.ZEEKR));
        // Both Car A and Car B remain voice-enabled in background!
        assertTrue(store.isVehicleVoiceEnabled(
                carA.vehicleId(), BrandConfig.GALAXY, ModuleRegistry.Voice.MI_HOME));
        assertTrue(store.isVehicleVoiceEnabled(
                carB.vehicleId(), BrandConfig.LYNKCO, ModuleRegistry.Voice.MI_HOME));

        // 4. Switch back to Car A -> Mi Home voice automatically restores to TRUE!
        VehicleProfileStore.SwitchVehicleResult backToA = store.switchVehicle(
                carC.vehicleId(), carA.vehicleId(), modules,
                BrandConfig.ZEEKR, BrandConfig.GALAXY, true, "sig_a", now + 70L);
        assertTrue(backToA.restoredArmed());
        assertTrue(prefs.getBoolean("miHomeVoiceEnabled", false));
        assertTrue(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GALAXY));

        // 5. Switch to Car B -> Mi Home voice automatically restores to TRUE as well!
        VehicleProfileStore.SwitchVehicleResult backToB = store.switchVehicle(
                carA.vehicleId(), carB.vehicleId(), modules,
                BrandConfig.GALAXY, BrandConfig.LYNKCO, true, "sig_b", now + 80L);
        assertTrue(backToB.restoredArmed());
        assertTrue(prefs.getBoolean("miHomeVoiceEnabled", false));
        assertTrue(modules.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.LYNKCO));

        // 6. Backup sanitizer must strip miHomeVoice alongside armed authorization.
        String rawEnvelopeA = prefs.getString(VehicleProfileStore.profileKey(carA.vehicleId()), "");
        assertTrue(new JSONObject(rawEnvelopeA).optBoolean("miHomeVoice", false));
        String sanitized = VehicleProfileStore.sanitizeVehicleSnapshotForBackup(rawEnvelopeA);
        JSONObject sanitizedObj = new JSONObject(sanitized);
        assertFalse(sanitizedObj.has("miHomeVoice"));
        assertFalse(sanitizedObj.getJSONObject("meta").optBoolean("armed", true));
    }

    @Test
    public void downgradedExternalPackAuthorizationSafelyDisablesLiveMiHomeVoiceOnSwitch()
            throws Exception {
        InMemoryPrefs mem = new InMemoryPrefs();
        SharedPreferences prefs = mem.asSharedPreferences();
        ModuleSettings modules = new ModuleSettings(prefs);
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long now = 1_735_310_000_000L;

        BrandPack packV1 = BrandPack.parse(syntheticExternalRules(1), PACK_SHA_V1);
        BrandConfig extV1 = new BrandConfig(packV1);
        modules.setExternalBrands(Collections.singletonList(extV1));
        modules.selectBrand(extV1, false);

        VehicleProfile extCar = store.ensureVehicleForBrand(extV1, false, now);
        prefs.edit()
                .putString(extV1.cardsKey, "[{\"id\":501,\"bindings\":[]}]")
                .putInt("armedCardId", 501)
                .putString("armedBrand", extV1.id)
                .putInt("armedPackVersion", 1)
                .putString("armedPackSha256", PACK_SHA_V1)
                .putBoolean("miHomeVoiceEnabled", true)
                .apply();
        store.updateActiveAuthorization(
                extV1, 501, true, "", VehicleIdentityAnchor.EMPTY, now + 10L);

        // Switch away to GALAXY
        VehicleProfile galaxyCar = store.createVehicle(
                BrandConfig.GALAXY, "银河E5", 101, false, now + 20L);
        store.switchVehicle(
                extCar.vehicleId(), galaxyCar.vehicleId(), modules,
                extV1, BrandConfig.GALAXY, true, "", now + 30L);

        // External brand pack upgrades to v2 with a new SHA-256 -> armed restoration must be rejected,
        // and live miHomeVoiceEnabled must be safely downgraded to false until re-armed.
        BrandPack packV2 = BrandPack.parse(syntheticExternalRules(2), PACK_SHA_V2);
        BrandConfig extV2 = new BrandConfig(packV2);
        modules.setExternalBrands(Collections.singletonList(extV2));

        VehicleProfileStore.SwitchVehicleResult downgraded = store.switchVehicle(
                galaxyCar.vehicleId(), extCar.vehicleId(), modules,
                BrandConfig.GALAXY, extV2, true, "", now + 40L);
        assertFalse(downgraded.restoredArmed());
        assertFalse(prefs.getBoolean("miHomeVoiceEnabled", true));
    }

    @Test
    public void perVehicleCustomCommandsIsolateSameBrandSiblingsAndRejectCrossVehicleCollisions() {
        InMemoryPrefs mem = new InMemoryPrefs();
        SharedPreferences prefs = mem.asSharedPreferences();
        MiHomeCustomCommands store = new MiHomeCustomCommands(prefs);

        // Legacy brand-scoped rule saved before adding a second same-brand vehicle:
        MiHomeCustomCommands.Rules legacyGalaxyRule =
                MiHomeCustomCommands.Rules.DEFAULT.withPrefix("星舰7");
        store.save("GALAXY", legacyGalaxyRule);

        // Migrated vehicle veh_galaxy inherits legacy brand rule; newly added sibling veh_new starts clean!
        assertEquals("星舰7",
                store.loadForVehicle("veh_galaxy", "GALAXY", true).customPrefix());
        assertEquals("",
                store.loadForVehicle("veh_8f3a1c02", "GALAXY", false).customPrefix());

        // Sibling 2 saves its own prefix "银河E5" without overwriting Sibling 1's "星舰7".
        MiHomeCustomCommands.Rules car2Rules =
                MiHomeCustomCommands.Rules.DEFAULT.withPrefix("银河E5")
                        .withCommandOverride(MiHomeVoice.Command.UNLOCK, "E5开门");
        store.saveForVehicle("veh_galaxy", "GALAXY", legacyGalaxyRule, false);
        store.saveForVehicle("veh_8f3a1c02", "GALAXY", car2Rules, false);

        assertEquals("星舰7",
                store.loadForVehicle("veh_galaxy", "GALAXY", true).customPrefix());
        assertEquals(car2Rules,
                store.loadForVehicle("veh_8f3a1c02", "GALAXY", false));

        // Cross-vehicle collision detection rejects duplicate prefix or duplicate override phrase!
        List<MiHomeCustomCommands.SiblingRuleEntry> siblings = Collections.singletonList(
                new MiHomeCustomCommands.SiblingRuleEntry(
                        "veh_galaxy", "星舰7", BrandConfig.GALAXY, legacyGalaxyRule));

        MiHomeCustomCommands.ValidationResult duplicatePrefix =
                MiHomeCustomCommands.validateNoSiblingConflict(
                        "veh_8f3a1c02",
                        BrandConfig.GALAXY,
                        MiHomeCustomCommands.Rules.DEFAULT.withPrefix("星舰7"),
                        siblings);
        assertFalse(duplicatePrefix.valid());
        assertTrue(duplicatePrefix.error().contains("星舰7"));

        MiHomeCustomCommands.ValidationResult duplicateOverride =
                MiHomeCustomCommands.validateNoSiblingConflict(
                        "veh_8f3a1c02",
                        BrandConfig.GALAXY,
                        MiHomeCustomCommands.Rules.DEFAULT.withCommandOverride(
                                MiHomeVoice.Command.UNLOCK, "星舰7:UNLOCK"),
                        siblings);
        assertFalse(duplicateOverride.valid());

        MiHomeCustomCommands.ValidationResult distinctPrefix =
                MiHomeCustomCommands.validateNoSiblingConflict(
                        "veh_8f3a1c02",
                        BrandConfig.GALAXY,
                        car2Rules,
                        siblings);
        assertTrue(distinctPrefix.valid());

        // Resetting Car 1 to default in a multi-car same-brand garage writes explicit sentinel so it
        // does not fall back to stale legacy brand-scoped rules.
        store.resetForVehicle("veh_galaxy", "GALAXY", false);
        assertTrue(store.loadForVehicle("veh_galaxy", "GALAXY", true).isDefault());
        assertEquals("银河E5",
                store.loadForVehicle("veh_8f3a1c02", "GALAXY", false).customPrefix());

        // Removing vehicle deletes its per-vehicle custom command entry.
        store.removeVehicleConfig("veh_8f3a1c02");
        assertFalse(prefs.contains(MiHomeCustomCommands.vehiclePrefKey("veh_8f3a1c02")));
    }

    @Test
    public void multiVehicleRouterRoutesCrossBrandAndPrefixedSameBrandOnlineAndThrottlesPerVehicle() {
        long now = 500_000L;
        MultiVehicleVoiceRouter.VehicleCandidate activeGalaxy =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_galaxy_1",
                        "星舰7",
                        BrandConfig.GALAXY,
                        true,
                        true,
                        true,
                        true,
                        MiHomeCustomCommands.Rules.DEFAULT.withPrefix("星舰7"));

        MultiVehicleVoiceRouter.VehicleCandidate backgroundGalaxy2 =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_galaxy_2",
                        "银河E5",
                        BrandConfig.GALAXY,
                        false,
                        true,
                        true,
                        true,
                        MiHomeCustomCommands.Rules.DEFAULT.withPrefix("银河E5"));

        MultiVehicleVoiceRouter.VehicleCandidate backgroundLynk =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_lynk",
                        "领克08",
                        BrandConfig.LYNKCO,
                        false,
                        true,
                        true,
                        true,
                        MiHomeCustomCommands.Rules.DEFAULT);

        List<MultiVehicleVoiceRouter.VehicleCandidate> fleet = Arrays.asList(
                activeGalaxy, backgroundGalaxy2, backgroundLynk);

        // 1. Command for active car -> DISPATCH_ACTIVE
        VoiceAdapter.Notice noticeCar1 = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k1", now, "星舰7:LOCK", "星舰7:LOCK", "米家");
        MultiVehicleVoiceRouter.RouteDecision d1 =
                MultiVehicleVoiceRouter.route(fleet, noticeCar1, now);
        assertEquals(MultiVehicleVoiceRouter.Verdict.DISPATCH_ACTIVE, d1.verdict());
        assertEquals("veh_galaxy_1", d1.target().vehicleId());
        assertSame(CarAction.LOCK, d1.proposal().action());

        // 2. Command for background same-brand car with distinct prefix -> SWITCH_AND_DISPATCH
        VoiceAdapter.Notice noticeCar2 = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k2", now + 200L, "银河E5:UNLOCK", "银河E5:UNLOCK", "米家");
        MultiVehicleVoiceRouter.RouteDecision d2 =
                MultiVehicleVoiceRouter.route(fleet, noticeCar2, now + 200L);
        assertEquals(MultiVehicleVoiceRouter.Verdict.SWITCH_AND_DISPATCH, d2.verdict());
        assertEquals("veh_galaxy_2", d2.target().vehicleId());
        assertSame(ControlDirection.UNLOCK, d2.proposal().direction());

        // 3. Command for background different-brand car using default namespace -> SWITCH_AND_DISPATCH
        VoiceAdapter.Notice noticeLynk = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k3", now + 400L, "LYNKCO_V1:LOCK", "LYNKCO_V1:LOCK", "米家");
        MultiVehicleVoiceRouter.RouteDecision d3 =
                MultiVehicleVoiceRouter.route(fleet, noticeLynk, now + 400L);
        assertEquals(MultiVehicleVoiceRouter.Verdict.SWITCH_AND_DISPATCH, d3.verdict());
        assertEquals("veh_lynk", d3.target().vehicleId());

        // 4. Background TEST command -> RECORD_BACKGROUND_TEST without switching active cockpit!
        VoiceAdapter.Notice noticeBgTest = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k4", now + 500L, "银河E5:TEST", null, "米家");
        MultiVehicleVoiceRouter.RouteDecision dTest =
                MultiVehicleVoiceRouter.route(fleet, noticeBgTest, now + 500L);
        assertEquals(MultiVehicleVoiceRouter.Verdict.RECORD_BACKGROUND_TEST, dTest.verdict());
        assertEquals("veh_galaxy_2", dTest.target().vehicleId());

        // 5. VoiceIngress per-vehicle 5s repeat window: locking Car 1 at t=100ms MUST NOT drop
        // locking Car 3 (or Car 2) at t=400ms, while a duplicate lock on Car 1 within 5s IS throttled!
        VoiceIngress ingress = new VoiceIngress();
        assertNotNull(ingress.admitMatchedProposal(
                d1.target().vehicleId(), noticeCar1, d1.proposal(), now, 100L));
        VoiceAdapter.Notice noticeCar1LockAgain = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k1_dup", now + 300L, "星舰7:LOCK", "星舰7:LOCK", "米家");
        assertNull("Same vehicle duplicate LOCK within 5s must be throttled",
                ingress.admitMatchedProposal(
                        d1.target().vehicleId(), noticeCar1LockAgain, d1.proposal(), now + 300L, 400L));

        VoiceAdapter.Notice noticeCar2Lock = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "k2_lock", now + 300L, "银河E5:LOCK", "银河E5:LOCK", "米家");
        MultiVehicleVoiceRouter.RouteDecision d2Lock =
                MultiVehicleVoiceRouter.route(fleet, noticeCar2Lock, now + 300L);
        assertNotNull("Second vehicle LOCK within 5s must NOT be throttled by first vehicle",
                ingress.admitMatchedProposal(
                        d2Lock.target().vehicleId(), noticeCar2Lock, d2Lock.proposal(), now + 300L, 400L));
    }

    @Test
    public void multiVehicleRouterSafelyBlocksAmbiguousUnprefixedTwinsAndUnarmedBackgroundCars() {
        long now = 800_000L;

        // Case A: Two same-brand GALAXY cars both voice-enabled and both left on DEFAULT prefix
        MultiVehicleVoiceRouter.VehicleCandidate twin1 =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_g1", "一号银河", BrandConfig.GALAXY, true, true, true, true,
                        MiHomeCustomCommands.Rules.DEFAULT);
        MultiVehicleVoiceRouter.VehicleCandidate twin2 =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_g2", "二号银河", BrandConfig.GALAXY, false, true, true, true,
                        MiHomeCustomCommands.Rules.DEFAULT);

        VoiceAdapter.Notice defaultGalaxyUnlock = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "amb1", now, "GALAXY_V1:UNLOCK", null, "米家");
        MultiVehicleVoiceRouter.RouteDecision ambiguous =
                MultiVehicleVoiceRouter.route(Arrays.asList(twin1, twin2), defaultGalaxyUnlock, now);
        assertEquals(MultiVehicleVoiceRouter.Verdict.BLOCKED_AMBIGUOUS_MULTI_VEHICLE, ambiguous.verdict());
        assertEquals(2, ambiguous.matchedCandidates().size());
        assertTrue(ambiguous.blockReason().contains("一号银河"));
        assertTrue(ambiguous.blockReason().contains("二号银河"));
        assertTrue(ambiguous.blockReason().contains("专属前缀"));

        // Case B: Background car matched uniquely, but armed == false
        MultiVehicleVoiceRouter.VehicleCandidate disarmedBg =
                new MultiVehicleVoiceRouter.VehicleCandidate(
                        "veh_lynk", "领克08", BrandConfig.LYNKCO, false, false, true, true,
                        MiHomeCustomCommands.Rules.DEFAULT);
        VoiceAdapter.Notice lynkClimate = new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "unarm1", now, "LYNKCO_V1:CLIMATE", null, "米家");
        MultiVehicleVoiceRouter.RouteDecision blockedUnarmed =
                MultiVehicleVoiceRouter.route(Arrays.asList(twin1, disarmedBg), lynkClimate, now);
        assertEquals(MultiVehicleVoiceRouter.Verdict.BLOCKED_BACKGROUND_UNARMED, blockedUnarmed.verdict());
        assertEquals("veh_lynk", blockedUnarmed.target().vehicleId());
        assertTrue(blockedUnarmed.blockReason().contains("允许车控"));

        // Case C: Background status badge formatting
        VehicleProfile p1 = new VehicleProfile(
                "veh_b1", "LYNKCO", VehicleType.CAR, "领克08", 202, true, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);
        VehicleProfile p2 = new VehicleProfile(
                "veh_b2", "ZEEKR", VehicleType.CAR, "极氪001", 303, true, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);
        assertEquals("", VoiceSectionController.formatBackgroundOnlineBadge(Collections.<VehicleProfile>emptyList()));
        assertEquals("另「领克08」后台同时在线",
                VoiceSectionController.formatBackgroundOnlineBadge(Collections.singletonList(p1)));
        assertEquals("另 2 辆座驾后台同时在线",
                VoiceSectionController.formatBackgroundOnlineBadge(Arrays.asList(p1, p2)));
    }

    @Test
    public void multiVehicleStatusTailAndSetupGuidanceClarifyCrossBrandDualOnlineAndCustomCommandEntry() {
        long now = 900_000L;
        List<VehicleProfile> empty = Collections.<VehicleProfile>emptyList();
        VehicleProfile bydReady = new VehicleProfile(
                "veh_byd", "BYD", VehicleType.CAR, "比亚迪", 101, true, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);
        VehicleProfile xpengReady = new VehicleProfile(
                "veh_xpeng", "XPENG", VehicleType.CAR, "小鹏汽车", 202, true, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);
        VehicleProfile bydUnbound = new VehicleProfile(
                "veh_byd_u", "BYD", VehicleType.CAR, "比亚迪",
                AppWidgetManager.INVALID_APPWIDGET_ID, false, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);
        VehicleProfile bydBoundUnarmed = new VehicleProfile(
                "veh_byd_d", "BYD", VehicleType.CAR, "比亚迪", 101, false, "", -1, "",
                VehicleIdentityAnchor.EMPTY, false, now, now);

        // 1. Single-car garage -> zero extra multi-car noise
        assertEquals("", VoiceSectionController.formatMultiVehicleStatusTail(
                true, true, empty, empty, empty));
        assertEquals("", VoiceSectionController.formatMultiVehicleStatusTail(
                false, true, empty, empty, empty));

        // 2. Dual-car garage where active car has voice ON and sibling (BYD) has voice OFF
        assertEquals("切至「比亚迪」开启可双车免切直控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, empty, empty, Collections.singletonList(bydReady)));
        assertEquals("其他座驾开启后可多车免切直控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, empty, empty, Arrays.asList(bydReady, xpengReady)));

        // 3. Switched to inactive car while sibling (XPENG) is already online in background
        assertEquals("另「小鹏汽车」后台同时在线 · 开启本车可双车同时直控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        false, true, Collections.singletonList(xpengReady), empty, empty));
        assertEquals("另「小鹏汽车」后台同时在线 · 开启本车可多车同时直控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        false, true, Collections.singletonList(xpengReady), empty,
                        Collections.singletonList(bydReady)));

        // 4. Both cars voice-enabled & armed -> concise simultaneous online badge
        assertEquals("另「小鹏汽车」后台同时在线",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, Collections.singletonList(xpengReady), empty, empty));

        // 5. Dual-car garage with neither enabled yet -> proactive simultaneous online hint
        assertEquals("多车分别开启可免切车同时直控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        false, true, empty, empty, Collections.singletonList(bydReady)));
        assertEquals("",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        false, false, empty, empty, Collections.singletonList(bydReady)));

        // 6. Background car has voice switch ON, but widget unbound or control disarmed
        assertEquals("「比亚迪」语音待绑卡授权",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, empty, Collections.singletonList(bydUnbound), empty));
        assertEquals("「比亚迪」语音待开允许车控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, empty, Collections.singletonList(bydBoundUnarmed), empty));
        assertEquals("另 2 辆后台车语音待开允许车控",
                VoiceSectionController.formatMultiVehicleStatusTail(
                        true, true, empty, Arrays.asList(bydUnbound, bydBoundUnarmed), empty));

        // 7. Setup dialog subtitles & guidance copy explicitly cover cross-brand & per-command overrides
        String copySub = VoiceSectionController.copyCommandsSetupSubtitle();
        assertTrue(copySub.contains("自定义通知名称"));

        String defaultIsoSub = VoiceSectionController.customIsolationSetupSubtitle(
                MiHomeCustomCommands.Rules.DEFAULT);
        assertTrue(defaultIsoSub.contains("异品牌双车免改直控"));
        assertTrue(defaultIsoSub.contains("车名前缀"));

        MiHomeCustomCommands.Rules customPrefixRules =
                MiHomeCustomCommands.Rules.DEFAULT.withPrefix("比亚迪");
        assertEquals("当前已启用 · 专属前缀「比亚迪」",
                VoiceSectionController.customIsolationSetupSubtitle(customPrefixRules));

        String defaultCopyHint = VoiceSectionController.formatCopyPageCustomHint(
                "BYD_V2", MiHomeCustomCommands.Rules.DEFAULT);
        assertTrue(defaultCopyHint.contains("BYD_V2"));
        assertTrue(defaultCopyHint.contains("异品牌座驾分别开启米家语音"));
        assertTrue(defaultCopyHint.contains("单独自定义通知名称"));

        String customCopyHint = VoiceSectionController.formatCopyPageCustomHint(
                "BYD_V2", customPrefixRules);
        assertTrue(customCopyHint.contains("专属前缀「比亚迪」"));
        assertTrue(customCopyHint.contains("不再响应默认 BYD_V2 指令"));

        String prefixIntro = VoiceSectionController.formatCustomPrefixDialogIntro();
        assertTrue(prefixIntro.contains("异品牌多车默认指令天然不冲突"));
        assertTrue(prefixIntro.contains("前缀:指令"));
    }

    private static JSONObject syntheticExternalRules(int version) throws Exception {
        return new JSONObject()
                .put("schema", 2)
                .put("id", "NINEBOT")
                .put("name", "九号出行")
                .put("vehicle_type", "two_wheel")
                .put("version", version)
                .put("minPhoneVersionCode", 218)
                .put("officialVersionName", "6.10.14")
                .put("officialVersion", 610144568L)
                .put("packageName", "cn.ninebot.ninebot")
                .put("provider", "cn.ninebot.device.appWidget.widget.MiddleDeviceAppWidget")
                .put("certificate", PACK_SHA_V1)
                .put("layout", "middle_device_app_widget")
                .put("icon", new JSONObject().put("path", "ninebot/v" + version + "/icon.webp").put("sha256", PACK_SHA_V1))
                .put("changeNotes", "九号两轮测试规则")
                .put("fields", new JSONObject()
                        .put("vehicleName", "tv_device_name")
                        .put("vehicleImage", "iv_device_car")
                        .put("login", "ll_login")
                        .put("noCar", "ll_no_device")
                        .put("electric", "tv_range")
                        .put("battery", "tv_battery")
                        .put("electricBars", new org.json.JSONArray().put("pb_battery"))
                        .put("motion", "tv_lock_state")
                        .put("timePolicy", "host_observed"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "rl_content")
                        .put("refresh", "iv_refresh")
                        .put("iconPrefix", "ic_nb_")
                        .put("foregroundLaunch", false)
                        .put("slots", new org.json.JSONArray()
                                .put(new JSONObject().put("container", "btn_1").put("icon", "iv_1")))
                        .put("actions", new org.json.JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "车锁")
                                        .put("unlock", new org.json.JSONArray().put("ic_nb_locked"))
                                        .put("lock", new org.json.JSONArray().put("ic_nb_unlocked")))));
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> data = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("putString".equals(name) || "putBoolean".equals(name)
                                    || "putInt".equals(name) || "putLong".equals(name)
                                    || "putFloat".equals(name)) {
                                if (args[1] == null) data.remove((String) args[0]);
                                else data.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("remove".equals(name)) {
                                data.remove((String) args[0]);
                                return proxy;
                            }
                            if ("clear".equals(name)) {
                                data.clear();
                                return proxy;
                            }
                            if ("commit".equals(name)) {
                                return Boolean.TRUE;
                            }
                            if ("apply".equals(name)) {
                                return null;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });

            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String name = method.getName();
                            if ("getAll".equals(name)) {
                                return Collections.unmodifiableMap(new HashMap<String, Object>(data));
                            }
                            if ("contains".equals(name)) {
                                return Boolean.valueOf(data.containsKey((String) args[0]));
                            }
                            if ("getString".equals(name)) {
                                Object val = data.get(args[0]);
                                return val instanceof String ? (String) val : (String) args[1];
                            }
                            if ("getBoolean".equals(name)) {
                                Object val = data.get(args[0]);
                                return val instanceof Boolean ? (Boolean) val : (Boolean) args[1];
                            }
                            if ("getInt".equals(name)) {
                                Object val = data.get(args[0]);
                                return val instanceof Integer ? (Integer) val : (Integer) args[1];
                            }
                            if ("getLong".equals(name)) {
                                Object val = data.get(args[0]);
                                return val instanceof Long ? (Long) val : (Long) args[1];
                            }
                            if ("edit".equals(name)) {
                                return editor;
                            }
                            throw new UnsupportedOperationException(name);
                        }
                    });
        }
    }
}
