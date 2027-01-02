package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FawvwBrandPackTest {

    private static Path brandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path dir = Paths.get(candidates.get(i));
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found: " + new File(".").getAbsolutePath());
    }

    private static BrandPack readVerifiedPack(String filename) throws Exception {
        byte[] signedBytes = Files.readAllBytes(brandPacksDir().resolve(filename));
        return BrandPackStore.verified(signedBytes);
    }

    @Test
    public void verifiesSignedFawvwV3ForegroundLaunchLegacyCompatibilityAnd5zbzLockAndFindMapping() throws Exception {
        Path dir = brandPacksDir();
        byte[] iconBytes = Files.readAllBytes(dir.resolve("assets/fawvw/v3/icon.webp"));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals(256, BrandIcons.header(iconBytes).width());
        assertEquals(256, BrandIcons.header(iconBytes).height());

        byte[] previewBytes = Files.readAllBytes(dir.resolve("assets/fawvw/v3/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
        assertEquals(512, BrandIcons.header(previewBytes).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("fawvw.json"));
        byte[] signedV3 = Files.readAllBytes(dir.resolve("fawvw-v3.brandpack"));
        JSONObject envelopeV3 = new JSONObject(new String(signedV3, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelopeV3.getString("kid"));

        BrandPack v3 = BrandPackStore.verified(signedV3);
        assertTrue(v3.hasVerifiedPayload());
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), v3.payloadSha256()), v3);
        assertEquals("FAWVW", v3.id());
        assertEquals("一汽大众", v3.name());
        assertEquals(3, v3.version());
        assertEquals("fawvw/v3/icon.webp", v3.icon().path());
        assertEquals(203, v3.minPhoneVersionCode());
        assertEquals("4.29.1", v3.officialVersionName());
        assertEquals(20261210L, v3.officialVersion());
        assertEquals("com.timanetworks.android.faw.vw.aftermarket.release", v3.packageName());
        assertEquals("com.faw.feature.mosc.business.lovecar.widget.CarWidget2x4Provider", v3.provider());
        assertEquals("34a1384ef1a4aa6837069d6147ba5dfd97affc65d0775b7735009a6148ccdbcf", v3.certificate());
        assertTrue(v3.matchesLayout("mdk_meb_widget_2x4"));
        assertTrue(v3.matchesLayout("mos_cea_meb_widget_2x4"));

        // Legacy v1 and v2 remain readable for downgrade/history verification
        BrandPack v1 = readVerifiedPack("fawvw-v1.brandpack");
        assertTrue(v1.hasVerifiedPayload());
        assertEquals(1, v1.version());
        assertFalse(v1.controls().foregroundLaunch());

        BrandPack v2 = readVerifiedPack("fawvw-v2.brandpack");
        assertTrue(v2.hasVerifiedPayload());
        assertEquals(2, v2.version());
        assertFalse(v2.controls().foregroundLaunch());
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v2, v3));

        LiAuto.Profile controls = v3.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertTrue(controls.foregroundLaunch());
        assertFalse(ForegroundLaunchPolicy.shouldResetOnSeamlessDirectControl(controls.foregroundLaunch()));
        assertEquals(4, controls.slots().size());

        Map<String, WidgetIcons.Match> icons = controls.icons();
        // MOS CEA single-button lock: cea_ic_widget_locked (closed padlock) = vehicle currently LOCKED -> tap to UNLOCK
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("cea_ic_widget_locked"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("cea_ic_widget_unlock"));
        // MDK dual-button lock remains UNLOCK + LOCK
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("ic_mdk_widget_unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("ic_mdk_widget_locked"));

        BrandConfig brand = new BrandConfig(v3);
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(brand));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(brand));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));
        assertFalse(GenericKeyEligibility.supportsBrand(brand));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(brand, false));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.widgetLockMode(brand));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(brand, true));
        assertTrue(GenericKeyEligibility.supportsBrand(brand, true));
        assertTrue(GenericKeyEligibility.requiresShizukuRelay(brand));
        List<WidgetTree.Button> mdkDualButtons = Arrays.asList(
                new WidgetTree.Button(null, "ll_widget_unlock", "fp_u", null, "开锁", "",
                        icons.get("ic_mdk_widget_unlock"), null),
                new WidgetTree.Button(null, "ll_widget_locked", "fp_l", null, "上锁", "",
                        icons.get("ic_mdk_widget_locked"), null));
        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(brand, mdkDualButtons));

        List<WidgetTree.Button> ceaSingleLockButtons = Collections.singletonList(
                new WidgetTree.Button(null, "ll_widget_locked", "fp_lock", null, "车锁", "",
                        icons.get("cea_ic_widget_locked"), null));
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(brand, ceaSingleLockButtons));

        // Neutral nouns ("车锁", "空调", "尾箱", "后备箱", "尾门", "通风") must NOT appear in slotLabels
        // so that on/off icons (cea_ic_widget_air_conditioner_on, cea_ic_widget_trunk_open, etc.) are never masked.
        Map<String, WidgetIcons.Match> slotLabels = controls.textMatches();
        for (String neutral : Arrays.asList("车锁", "空调", "尾箱", "后备箱", "尾门", "通风")) {
            assertNull("Neutral label must not mask stateful icons: " + neutral, slotLabels.get(neutral));
        }
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("cea_ic_widget_air_conditioner"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("cea_ic_widget_air_conditioner_on"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE),
                icons.get("cea_ic_widget_trunk_open"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_VENT, "", ControlDirection.CLOSE),
                icons.get("cea_ic_widget_ventilation_on"));

        // Even if another brand pack provides a neutral stateless labelMatch, WidgetTree refines it with directional iconMatch
        WidgetIcons.Match neutralClimateLabel = new WidgetIcons.Match(CarAction.CLIMATE, "", null);
        WidgetIcons.Match activeClimateIcon = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE);
        assertEquals(activeClimateIcon, WidgetTree.mergeSlotLabelAndIconMatch(neutralClimateLabel, activeClimateIcon));

        // Dual find variants on MOS CEA ("寻车喇叭" -> "鸣笛", "闪灯" -> "闪灯") + redactor preservation
        WidgetIcons.Match hornMatch = slotLabels.get("寻车喇叭");
        assertNotNull(hornMatch);
        assertEquals(CarAction.FIND, hornMatch.action());
        assertEquals("鸣笛", hornMatch.variantLabel());
        assertEquals("寻车喇叭", SnapshotRedactor.redactText("寻车喇叭"));

        WidgetIcons.Match flashMatch = slotLabels.get("闪灯");
        assertNotNull(flashMatch);
        assertEquals(CarAction.FIND, flashMatch.action());
        assertEquals("闪灯", flashMatch.variantLabel());
    }

    @Test
    public void promotedFindCompanionLiLeftNeverLeaksLeftSlidingDoorLabelOrL3RiskWhilePreservingGenuineLixiang() throws Exception {
        BrandConfig fawvw = new BrandConfig(readVerifiedPack("fawvw-v3.brandpack"));
        BrandConfig lixiang = new BrandConfig(readVerifiedPack("lixiang-v3.brandpack"));

        assertEquals(CarAction.FIND, fawvw.canonicalControlAction(CarAction.LI_LEFT));
        assertEquals("寻车", fawvw.defaultActionLabel(CarAction.LI_LEFT));
        assertEquals(CarAction.LI_LEFT, lixiang.canonicalControlAction(CarAction.LI_LEFT));
        assertEquals("左侧滑门", lixiang.defaultActionLabel(CarAction.LI_LEFT));

        int cardId = 18;
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target hornTarget = new BrandAdapter.Target(
                fawvw.brand, cardId, 7L, "ll_widget_unlock", "fp_horn", "寻车喇叭", "", null, null, 0L);
        controls.put(CarAction.FIND, new BrandAdapter.Control(hornTarget, "", "", "鸣笛", null, true));

        // Second distinct FIND variant ("闪灯" on ll_widget_air_conditioner) promotes to companion CarAction.LI_LEFT
        CarAction promoted = GalaxyWidgets.resolveSlotAction(fawvw, CarAction.FIND, null, "闪灯", controls);
        assertEquals(CarAction.LI_LEFT, promoted);

        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                fawvw.brand, cardId, 7L, "ll_widget_locked", "fp_lock", "解锁车门",
                WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 0L);
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                lockTarget, "", "", "", ControlDirection.UNLOCK, false));

        BrandAdapter.Target flashTarget = new BrandAdapter.Target(
                fawvw.brand, cardId, 7L, "ll_widget_air_conditioner", "fp_flash", "闪灯", "", null, null, 0L);
        controls.put(CarAction.LI_LEFT, new BrandAdapter.Control(flashTarget, "", "", "闪灯", null, true));

        BrandAdapter.Target climateTarget = new BrandAdapter.Target(
                fawvw.brand, cardId, 7L, "ll_widget_trunk", "fp_ac", "开启空调", "", ControlDirection.OPEN, null, 0L);
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(
                climateTarget, "", "", "", ControlDirection.OPEN, false));

        // 1. PhoneCockpitCard renders [鸣笛, 解锁(已上锁), 闪灯(FIND icon), 空调] in ready state
        VehicleStatus status = new VehicleStatus(null, 456, null, 78, null, "", 1_766_750_000_000L, "12/26 22:05");
        PhoneCockpitCard.Model readyCockpit = PhoneCockpitCard.compileModel(
                fawvw, "ID.4 CROZZ", status, WearDialConfig.Snapshot.DEFAULT, controls, true, false, true);
        assertEquals(4, readyCockpit.tiles().size());
        assertEquals("鸣笛", readyCockpit.tiles().get(0).label());
        assertEquals(CarAction.FIND, readyCockpit.tiles().get(0).iconAction());
        assertEquals("解锁", readyCockpit.tiles().get(1).label());
        assertEquals("已上锁", readyCockpit.tiles().get(1).subtitle());
        assertFalse(readyCockpit.tiles().get(1).unlockedIcon());
        assertEquals("闪灯", readyCockpit.tiles().get(2).label());
        assertEquals(CarAction.FIND, readyCockpit.tiles().get(2).iconAction());
        assertEquals("空调", readyCockpit.tiles().get(3).label());

        // 2. Even during loading/empty-slotLabel fallback, FAWVW LI_LEFT never leaks "左侧滑门"
        Map<CarAction, BrandAdapter.Control> loadingControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        loadingControls.put(CarAction.FIND, new BrandAdapter.Control(null, "加载中", "loading", ""));
        loadingControls.put(CarAction.LI_LEFT, new BrandAdapter.Control(null, "加载中", "loading", ""));
        PhoneCockpitCard.Model loadingCockpit = PhoneCockpitCard.compileModel(
                fawvw, "ID.4 CROZZ", status, WearDialConfig.Snapshot.DEFAULT, loadingControls, true, false, true);
        assertEquals(2, loadingCockpit.tiles().size());
        assertEquals("寻车", loadingCockpit.tiles().get(1).label());
        assertEquals(CarAction.FIND, loadingCockpit.tiles().get(1).iconAction());
        assertFalse("左侧滑门".equals(loadingCockpit.tiles().get(1).label()));

        // 3. WearDialStudioModel & XiaomiRearStage picker labels
        assertEquals("闪灯", WearDialStudioModel.resolveBaseActionLabel(fawvw, CarAction.LI_LEFT, controls));
        assertEquals("寻车", WearDialStudioModel.resolveBaseActionLabel(
                fawvw, CarAction.LI_LEFT, Collections.<CarAction, BrandAdapter.Control>emptyMap()));
        assertEquals("左侧滑门", WearDialStudioModel.resolveBaseActionLabel(
                lixiang, CarAction.LI_LEFT, Collections.<CarAction, BrandAdapter.Control>emptyMap()));

        // 4. Wearable wire protocol controlLabels always carries "闪灯" (or fallback "寻车") so wearables never show "左侧滑门"
        JSONObject readyWire = new JSONObject();
        GarageApp.putControlDisplay(readyWire, fawvw, controls, false, Collections.<CarAction>emptySet(), true);
        assertEquals("闪灯", readyWire.getJSONObject("controlLabels").getString("li_left"));

        JSONObject loadingWire = new JSONObject();
        GarageApp.putControlDisplay(loadingWire, fawvw, loadingControls, false, Collections.<CarAction>emptySet(), true);
        assertEquals("寻车", loadingWire.getJSONObject("controlLabels").getString("li_left"));
        JSONArray mappedWire = loadingWire.getJSONArray("mapped");
        assertEquals(2, mappedWire.length());

        // 5. ConfirmationCoordinator & LockedActionQueue treat promoted LI_LEFT as stateless L1 FIND, while LIXIANG stays L3
        assertFalse(ConfirmationCoordinator.defaultWearable(fawvw, CarAction.LI_LEFT, flashTarget));
        assertFalse(ConfirmationCoordinator.defaultAutomation(fawvw, CarAction.LI_LEFT, flashTarget));
        BrandAdapter.Target liDoorTarget = new BrandAdapter.Target(
                lixiang.brand, cardId, 7L, "control_panel_btn_3", "fp_door", "打开左侧滑门",
                "", ControlDirection.OPEN, null, 0L);
        assertTrue(ConfirmationCoordinator.defaultWearable(lixiang, CarAction.LI_LEFT, liDoorTarget));
        assertTrue(ConfirmationCoordinator.defaultAutomation(lixiang, CarAction.LI_LEFT, liDoorTarget));

        assertEquals(LockedActionQueue.RiskTier.L1_LOW,
                LockedActionQueue.classifyRisk(fawvw, CarAction.LI_LEFT, null));
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(lixiang, CarAction.LI_LEFT, ControlDirection.OPEN));
        assertEquals("闪灯", LockedActionQueue.actionDisplayLabel(fawvw, CarAction.LI_LEFT, "闪灯"));
        assertEquals("寻车", LockedActionQueue.actionDisplayLabel(fawvw, CarAction.LI_LEFT, ""));
        assertEquals("左侧滑门", LockedActionQueue.actionDisplayLabel(lixiang, CarAction.LI_LEFT, ""));

        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation slot = queue.enqueue(
                fawvw.id, "veh_1", fawvw.packageName, fawvw.appName, CarAction.LI_LEFT,
                null, false, LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, false,
                LockedActionQueue.classifyRisk(fawvw, CarAction.LI_LEFT, null),
                LockedActionQueue.actionDisplayLabel(fawvw, CarAction.LI_LEFT, "闪灯"),
                1_000L);
        assertNotNull(slot);
        assertEquals(LockedActionQueue.RiskTier.L1_LOW, slot.riskTier());
        assertEquals("闪灯", slot.actionLabel());
        assertFalse(slot.requiresPostUnlockConfirm());
        assertTrue(LockedActionQueue.notificationTitle(slot).contains("「闪灯」"));
        assertFalse(LockedActionQueue.notificationTitle(slot).contains("左侧滑门"));

        // 6. ControlDispatches function grouping & WearDiagnostics snapshot annotation
        assertEquals(CarAction.FIND.id, ControlDispatches.function(CarAction.LI_LEFT, flashTarget, "闪灯"));
        assertEquals(CarAction.FIND.id, ControlDispatches.function(CarAction.LI_LEFT, hornTarget, "喇叭"));
        String diag = WearDiagnostics.formatWidgetSnapshot(fawvw, true, true, true, controls);
        assertTrue(diag, diag.contains("action=li_left(find) | label=闪灯"));
    }

    @Test
    public void formatsControlPauseMessagesWithActiveBrandNameFor7epjGwmWithoutHardcodedGalaxyLeak() throws Exception {
        BrandConfig gwm = new BrandConfig(readVerifiedPack("gwm-v3.brandpack"));
        BrandConfig fawvw = new BrandConfig(readVerifiedPack("fawvw-v3.brandpack"));

        assertEquals("正在同步长城汽车车况", ActionRouter.ControlPause.DISPATCH.messageForBrand(gwm));
        assertEquals("正在同步一汽大众车况", ActionRouter.ControlPause.DISPATCH.messageForBrand(fawvw));
        assertEquals("正在同步银河车况", ActionRouter.ControlPause.DISPATCH.messageForBrand(BrandConfig.GALAXY));
        assertEquals("正在同步官方车况", ActionRouter.ControlPause.DISPATCH.messageForBrand((BrandConfig) null));
        assertEquals("正在同步官方车况", ActionRouter.ControlPause.DISPATCH.messageForBrand("   "));
        assertEquals("", ActionRouter.ControlPause.NONE.messageForBrand(gwm));
        assertEquals("请在手机确认长城汽车操作", ActionRouter.ControlPause.PHONE_CONFIRM.messageForBrand(gwm));
        assertEquals("已处理，等待长城汽车更新", ActionRouter.ControlPause.WIDGET_UPDATE.messageForBrand(gwm));
    }
}
