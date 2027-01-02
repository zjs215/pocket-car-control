package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class AionBrandPackTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject loadAionJson() throws Exception {
        byte[] raw = Files.readAllBytes(brandPacksDir().resolve("aion.json"));
        return new JSONObject(new String(raw, StandardCharsets.UTF_8));
    }

    @Test
    public void signedAionBrandPackVerifiesForegroundLaunchLegacyV1AndConfiguresCollectionSlots() throws Exception {
        Path dir = brandPacksDir();
        byte[] iconBytes = Files.readAllBytes(dir.resolve("assets/aion/v2/icon.webp"));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals(256, BrandIcons.header(iconBytes).width());
        assertEquals(256, BrandIcons.header(iconBytes).height());

        byte[] previewBytes = Files.readAllBytes(dir.resolve("assets/aion/v2/preview.webp"));
        assertTrue(previewBytes.length > 12 && previewBytes.length <= 128 * 1024);
        assertEquals("RIFF", new String(previewBytes, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(previewBytes, 8, 4, StandardCharsets.US_ASCII));

        byte[] rawJson = Files.readAllBytes(dir.resolve("aion.json"));
        byte[] signed = Files.readAllBytes(dir.resolve("aion-v2.brandpack"));
        JSONObject envelopeV2 = new JSONObject(new String(signed, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelopeV2.getString("kid"));

        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()), pack);

        assertEquals("AION", pack.id());
        assertEquals("广汽埃安", pack.name());
        assertEquals(2, pack.version());
        assertEquals("aion/v2/icon.webp", pack.icon().path());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.9.26", pack.officialVersionName());
        assertEquals("com.gacne.www", pack.packageName());
        assertEquals("com.gacne.www.main.widget.MiddleAppWidget", pack.provider());
        assertEquals(236L, pack.officialVersion());
        assertEquals("0a9f1e55cade8a0a8e36570b67391e1f5b23e4655d450446f213a3b884a6e66d", pack.certificate());
        assertEquals("middle_app_widget", pack.layout());
        assertTrue(pack.matchesLayout("middle_app_widget"));
        assertTrue(pack.matchesLayout("normal_app_widget"));
        assertTrue(pack.matchesLayout("middle_app_empty_widget"));
        assertTrue(pack.matchesLayout("normal_app_empty_widget"));
        assertFalse(pack.matchesLayout("small_app_widget"));
        assertTrue(pack.controls().foregroundLaunch());
        assertFalse(ForegroundLaunchPolicy.shouldResetOnSeamlessDirectControl(pack.controls().foregroundLaunch()));

        // Legacy v1 remains readable for downgrade/history verification
        BrandPack v1 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("aion-v1.brandpack")));
        assertTrue(v1.hasVerifiedPayload());
        assertEquals(1, v1.version());
        assertFalse(v1.controls().foregroundLaunch());
        assertFalse(ConfirmationCoordinator.shouldResetForegroundLaunchOnPackUpgrade(v1, pack));

        BrandConfig config = new BrandConfig(pack);
        assertEquals(BrandConfig.AION_NAMESPACE, config.namespace);
        assertTrue(config.hasCollectionSlots());
        assertEquals(java.util.Arrays.asList(
                "gv_feature_0", "gv_feature_1", "gv_feature_2", "gv_feature_3",
                "gv_feature_4", "gv_feature_5", "gv_feature_6", "gv_feature_7"), config.slots);

        BrandConfig.Slot slot0 = config.slot("gv_feature_0");
        assertNotNull(slot0);
        assertTrue(slot0.isCollectionItem());
        assertEquals("gv_feature", slot0.collection());
        assertEquals(0, slot0.itemIndex());
        assertEquals("fl_btn_bg", slot0.container());
        assertEquals("iv_img", slot0.icon());
        assertNull(config.slot("fl_btn_bg"));

        // Foreground-launch pack blocks pure background Generic Proximity Key while enabling Shizuku virtual-display relay
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(config));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(config));
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(config));
        assertFalse(GenericKeyEligibility.supportsBrand(config));
        assertTrue(GenericKeyEligibility.blockedByForegroundLaunch(config, false));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.widgetLockMode(config));
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(config, true));
        assertTrue(GenericKeyEligibility.supportsBrand(config, true));
        assertTrue(GenericKeyEligibility.requiresShizukuRelay(config));
    }

    @Test
    public void collectionSlotSchemaRejectsIncompleteOutOfBoundsAndDuplicateEntries() throws Exception {
        // 1. collection without index
        JSONObject missingIndex = loadAionJson();
        missingIndex.getJSONObject("controls").getJSONArray("slots").getJSONObject(0).remove("index");
        assertThrows(JSONException.class, () -> BrandPack.parse(missingIndex));

        // 2. index without collection
        JSONObject missingCollection = loadAionJson();
        missingCollection.getJSONObject("controls").getJSONArray("slots").getJSONObject(0).remove("collection");
        assertThrows(JSONException.class, () -> BrandPack.parse(missingCollection));

        // 3. index out of [0, 11] bounds
        JSONObject negativeIndex = loadAionJson();
        negativeIndex.getJSONObject("controls").getJSONArray("slots").getJSONObject(0).put("index", -1);
        assertThrows(JSONException.class, () -> BrandPack.parse(negativeIndex));

        JSONObject excessiveIndex = loadAionJson();
        excessiveIndex.getJSONObject("controls").getJSONArray("slots").getJSONObject(0).put("index", 12);
        assertThrows(JSONException.class, () -> BrandPack.parse(excessiveIndex));

        // 4. duplicate (collection, index)
        JSONObject duplicatePair = loadAionJson();
        duplicatePair.getJSONObject("controls").getJSONArray("slots").getJSONObject(1).put("index", 0);
        assertThrows(JSONException.class, () -> BrandPack.parse(duplicatePair));

        // 5. collection ID colliding with a static container ID
        JSONObject collidingStatic = loadAionJson();
        JSONObject secondSlot = collidingStatic.getJSONObject("controls").getJSONArray("slots").getJSONObject(1);
        secondSlot.remove("collection");
        secondSlot.remove("index");
        secondSlot.put("container", "gv_feature");
        assertThrows(JSONException.class, () -> BrandPack.parse(collidingStatic));
    }

    @Test
    public void telemetryReadsLiveFrameAndRejectsPlaceholderOrEmptyLayouts() throws Exception {
        BrandPack pack = BrandPack.parse(loadAionJson());
        long now = LocalDateTime.of(2026, 12, 21, 18, 18, 0).atZone(SHANGHAI).toInstant().toEpochMilli();

        // 1. Live Frame A from probe sandbox (续航 389 km, 电量 78%, p_bar_charge=78, 12/21 18:17)
        Map<String, String> liveText = Map.of(
                "tv_mileage", "389",
                "tv_show_progress", "78%",
                "tv_refresh", "12/21 18:17"
        );
        Set<String> liveVisible = Set.of("rl_root", "ll_mileage", "tv_mileage", "p_bar_charge", "tv_show_progress", "tv_refresh", "gv_feature");
        VehicleStatus status = pack.read(
                k -> liveText.getOrDefault(k, ""),
                liveVisible::contains,
                bars -> bars.contains("p_bar_charge") ? 78 : null,
                now, SHANGHAI, true);
        assertEquals(Integer.valueOf(389), status.electricKm());
        assertEquals(Integer.valueOf(78), status.electricPercent());
        assertEquals("12/21 18:17", status.updatedLabel());
        assertTrue(status.updatedAt() > 0L);
        assertEquals("", pack.diagnoseEmpty(
                k -> liveText.getOrDefault(k, ""),
                liveVisible::contains,
                bars -> 78,
                now, SHANGHAI, true));

        // 2. ProgressBar fallback when tv_show_progress text is absent
        Map<String, String> barOnlyText = Map.of(
                "tv_mileage", "310",
                "tv_refresh", "12/21 18:15"
        );
        VehicleStatus barFallback = pack.read(
                k -> barOnlyText.getOrDefault(k, ""),
                liveVisible::contains,
                bars -> bars.contains("p_bar_charge") ? 64 : null,
                now, SHANGHAI, true);
        assertEquals(Integer.valueOf(310), barFallback.electricKm());
        assertEquals(Integer.valueOf(64), barFallback.electricPercent());

        // 3. Uninitialized middle_app_widget XML template (-- / --% / progress=0 / "05/01 10:15")
        Map<String, String> xmlTemplate = Map.of(
                "tv_mileage", "--",
                "tv_show_progress", "--%",
                "tv_refresh", "05/01 10:15"
        );
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> xmlTemplate.getOrDefault(k, ""),
                liveVisible::contains,
                bars -> 0,
                now, SHANGHAI, true));
        assertEquals("energy_empty", pack.diagnoseEmpty(
                k -> xmlTemplate.getOrDefault(k, ""),
                liveVisible::contains,
                bars -> 0,
                now, SHANGHAI, true));

        // 4. Unbound / logged-out middle_app_empty_widget ("开启埃安便捷生活")
        Map<String, String> emptyText = Map.of("tv_start_hyper", "开启埃安便捷生活");
        Set<String> emptyVisible = Set.of("vgContainer", "tv_start_hyper");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> emptyText.getOrDefault(k, ""),
                emptyVisible::contains,
                bars -> null,
                now, SHANGHAI, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(
                k -> emptyText.getOrDefault(k, ""),
                emptyVisible::contains,
                bars -> null,
                now, SHANGHAI, true));
    }

    @Test
    public void nearMatchAndWhiteTintedAlphaMatchDisambiguateLocalizedStrokeActionPairs() {
        var sunroofOpen = new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN);
        var sunroofClose = new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE);
        var climateOpen = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN);
        var climateClose = new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE);

        int darkSlate = 0xff465064;
        int[] refSunroofOpen = renderCarRoofIcon(48, false, darkSlate);
        int[] refSunroofClose = renderCarRoofIcon(48, true, darkSlate);
        int[] refClimateOpen = renderVentIcon(48, false, darkSlate);
        int[] refClimateClose = renderVentIcon(48, true, darkSlate);

        List<Map.Entry<WidgetIcons.Match, int[]>> catalog = List.of(
                Map.entry(sunroofOpen, refSunroofOpen),
                Map.entry(sunroofClose, refSunroofClose),
                Map.entry(climateOpen, refClimateOpen),
                Map.entry(climateClose, refClimateClose)
        );

        // 1. Premultiplied RGBA nearMatch disambiguates shared-body sunroof & badge-stop AC icons
        // even when resampled from 62px -> 48px across phone densities.
        int[] resampledSunroofOpen = boxResampleTo48(renderCarRoofIcon(62, false, darkSlate), 62);
        int[] resampledSunroofClose = boxResampleTo48(renderCarRoofIcon(62, true, darkSlate), 62);
        int[] resampledClimateOpen = boxResampleTo48(renderVentIcon(62, false, darkSlate), 62);
        int[] resampledClimateClose = boxResampleTo48(renderVentIcon(62, true, darkSlate), 62);

        assertEquals(sunroofOpen, WidgetIcons.nearMatchForPixels(resampledSunroofOpen, catalog));
        assertEquals(sunroofClose, WidgetIcons.nearMatchForPixels(resampledSunroofClose, catalog));
        assertEquals(climateOpen, WidgetIcons.nearMatchForPixels(resampledClimateOpen, catalog));
        assertEquals(climateClose, WidgetIcons.nearMatchForPixels(resampledClimateClose, catalog));

        // 2. White-tinted active icons (#FFFFFF on teal #12C2A9 tile) miss RGB nearMatch and resolve cleanly via alphaMatchForPixels.
        int[] whiteSunroofClose = boxResampleTo48(renderCarRoofIcon(62, true, 0xffffffff), 62);
        int[] whiteClimateClose = boxResampleTo48(renderVentIcon(62, true, 0xffffffff), 62);
        assertNull(WidgetIcons.nearMatchForPixels(whiteSunroofClose, catalog));
        assertEquals(sunroofClose, WidgetIcons.alphaMatchForPixels(whiteSunroofClose, catalog, false));
        assertEquals(climateClose, WidgetIcons.alphaMatchForPixels(whiteClimateClose, catalog, false));
    }

    @Test
    public void aionActionPolarityAndMiHomeVoiceCommandsMapAccurately() throws Exception {
        BrandPack pack = BrandPack.parse(loadAionJson());
        BrandConfig brand = new BrandConfig(pack);
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();

        // Verify action-semantic icon polarity:
        // ic_lock_open ("开锁") -> vehicle currently LOCKED, next action UNLOCK
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("lock_open"));
        // ic_lock_close ("关锁") -> vehicle currently UNLOCKED, next action LOCK
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("lock_close"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                icons.get("air_condition_open"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                icons.get("air_condition_close"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                icons.get("window_open"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                icons.get("window_close"));

        MiHomeVoice voice = new MiHomeVoice();
        var ventProposal = voice.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "1", 1000L, "AION_EXTERNAL:WINDOW_VENT", null, null));
        assertNotNull(ventProposal);
        assertEquals(CarAction.WINDOW_VENT, ventProposal.action());
        assertEquals(ControlDirection.OPEN, ventProposal.direction());
        assertEquals("透气模式", ventProposal.label());

        var engineCloseProposal = voice.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "2", 1000L, "AION_EXTERNAL:ENGINE_CLOSE", null, null));
        assertNotNull(engineCloseProposal);
        assertEquals(CarAction.ENGINE, engineCloseProposal.action());
        assertEquals(ControlDirection.CLOSE, engineCloseProposal.direction());
        assertEquals("远程下电", engineCloseProposal.label());

        var prepareProposal = voice.parse(brand, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "3", 1000L, "AION_EXTERNAL:HEAT", null, null));
        assertNotNull(prepareProposal);
        assertEquals(CarAction.HEAT, prepareProposal.action());
        assertEquals("一键备车", prepareProposal.label());

        // Simulate user's Frame A 4-slot layout:
        // slot 0 = lock_open (UNLOCK), slot 1 = window_open (OPEN), slot 2 = hotcar_mgr (excluded), slot 3 = air_condition_open (OPEN)
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 11, 3L, "gv_feature_0", "fp0", "车锁", WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 3L),
                "", "", "", ControlDirection.UNLOCK, false));
        controls.put(CarAction.WINDOW_OPEN, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 11, 3L, "gv_feature_1", "fp1", "开启车窗", "", ControlDirection.OPEN, null, 3L),
                "", "", "", ControlDirection.OPEN, false));
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, 11, 3L, "gv_feature_3", "fp3", "开启空调", "", ControlDirection.OPEN, null, 3L),
                "", "", "", ControlDirection.OPEN, false));

        MiHomeCommandList.Snapshot partialSnap = MiHomeCommandList.read(
                brand, 11, true,
                Set.of("gv_feature_0", "gv_feature_1", "gv_feature_2", "gv_feature_3"),
                controls);
        assertEquals(MiHomeCommandList.CardState.PARTIAL, partialSnap.state());

        Map<String, String> statusByCode = new LinkedHashMap<>();
        for (MiHomeCommandList.Row row : partialSnap.rows()) {
            statusByCode.put(row.code(), row.status());
        }
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:UNLOCK"));
        assertEquals("已配置 · 当前方向不可用", statusByCode.get("AION_EXTERNAL:LOCK"));
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:CLIMATE_OPEN"));
        assertEquals("已配置 · 当前方向不可用", statusByCode.get("AION_EXTERNAL:CLIMATE_CLOSE"));
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:WINDOW_OPEN"));
    }

    @Test
    public void dualUnlockAndLockSlotsAndFourItemMiddleWidgetCollectionCountResolveCleanly() throws Exception {
        BrandPack pack = BrandPack.parse(loadAionJson());
        BrandConfig brand = new BrandConfig(pack);
        Map<String, WidgetIcons.Match> icons = pack.controls().icons();

        // 1. WidgetTree duplicate-lock filter preserves opposite-direction (unlock + lock) pairs on icon_buttons,
        //    while still dropping repeated identical closed-lock templates and non-icon_buttons duplicates.
        assertFalse(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 1, 1));
        assertTrue(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 2, 0));
        assertTrue(WidgetTree.shouldDropDuplicateLockIcons(true, 3, 2, 1));
        assertTrue(WidgetTree.shouldDropDuplicateLockIcons(false, 2, 1, 1));

        WidgetTree.Button unlockBtn = new WidgetTree.Button(
                null, "gv_feature_0", "fp_unlock", null, "车锁", "", icons.get("lock_open"), null);
        WidgetTree.Button lockBtn = new WidgetTree.Button(
                null, "gv_feature_1", "fp_lock", null, "车锁", "", icons.get("lock_close"), null);
        WidgetTree.Button flashBtn = new WidgetTree.Button(
                null, "gv_feature_2", "fp_flash", null, "寻车", "", icons.get("light_open"), null);
        WidgetTree.Button ventBtn = new WidgetTree.Button(
                null, "gv_feature_3", "fp_vent", null, "透气模式", "", icons.get("ventilation_mode_open"), null);

        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(brand, List.of(unlockBtn, lockBtn, flashBtn, ventBtn)));
        assertTrue(GalaxyWidgets.hasDualDirectionalLockButtons(brand, List.of(lockBtn, unlockBtn, flashBtn, ventBtn)));
        assertFalse(GalaxyWidgets.hasDualDirectionalLockButtons(brand, List.of(unlockBtn, flashBtn, ventBtn)));
        assertEquals(CarAction.LOCK, brand.canonicalControlAction(CarAction.UNLOCK));

        // 2. Owner's 4-slot 4x2 MiddleAppWidget: [0=解锁, 1=上锁, 2=闪灯, 3=透气模式]
        int cardId = 23;
        Map<CarAction, BrandAdapter.Control> controls = new LinkedHashMap<>();
        controls.put(CarAction.UNLOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, cardId, 5L, "gv_feature_0", "fp_unlock", "解锁", "", ControlDirection.UNLOCK, null, 5L),
                "", "", "解锁", ControlDirection.UNLOCK, true));
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, cardId, 5L, "gv_feature_1", "fp_lock", "上锁", "", ControlDirection.LOCK, null, 5L),
                "", "", "上锁", ControlDirection.LOCK, false));
        controls.put(CarAction.FIND, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, cardId, 5L, "gv_feature_2", "fp_flash", "闪灯", "", null, null, 5L),
                "", "", "闪灯", null, true));
        controls.put(CarAction.WINDOW_VENT, new BrandAdapter.Control(
                new BrandAdapter.Target(brand.brand, cardId, 5L, "gv_feature_3", "fp_vent", "开启透气模式", "", ControlDirection.OPEN, null, 5L),
                "", "", "", ControlDirection.OPEN, false));

        // 3. Active collection slot count shows 4/4 on 4-item MiddleAppWidget and 8/8 on 8-item NormalAppWidget
        Set<String> middleVisible = Set.of("gv_feature_0", "gv_feature_1", "gv_feature_2", "gv_feature_3");
        assertEquals(List.of("gv_feature_0", "gv_feature_1", "gv_feature_2", "gv_feature_3"),
                GalaxyWidgets.resolveDisplayControlSlots(brand, middleVisible, controls));
        assertEquals(8, GalaxyWidgets.resolveDisplayControlSlots(brand, Set.copyOf(brand.slots), controls).size());
        assertEquals(8, GalaxyWidgets.resolveDisplayControlSlots(brand, Set.of(), Map.of()).size());

        // 4. Native cockpit card renders [解锁, 上锁, 闪灯, 透气模式] without misleading stateful "当前未锁/已上锁" badges
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                brand, GarageApp.DEFAULT_VEHICLE_NAME,
                new VehicleStatus(null, 380, null, 76, null, "", 1_735_000_000_000L, "12/23 15:59"),
                WearDialConfig.Snapshot.DEFAULT, controls, true, false, true);
        assertEquals(4, cockpit.tiles().size());
        assertEquals("解锁", cockpit.tiles().get(0).label());
        assertTrue(cockpit.tiles().get(0).unlockedIcon());
        assertFalse(cockpit.tiles().get(0).active());
        assertEquals("", cockpit.tiles().get(0).subtitle());
        assertEquals("上锁", cockpit.tiles().get(1).label());
        assertFalse(cockpit.tiles().get(1).unlockedIcon());
        assertFalse(cockpit.tiles().get(1).active());
        assertEquals("", cockpit.tiles().get(1).subtitle());
        assertEquals("闪灯", cockpit.tiles().get(2).label());
        assertEquals("透气模式", cockpit.tiles().get(3).label());

        // 5. Voice routing & Mi Home copy page resolve both AION_EXTERNAL:UNLOCK and AION_EXTERNAL:LOCK
        assertEquals(CarAction.UNLOCK,
                ActionRouter.resolveVoiceControl(controls, CarAction.LOCK, ControlDirection.UNLOCK).action());
        assertEquals("gv_feature_0",
                ActionRouter.resolveVoiceControl(controls, CarAction.LOCK, ControlDirection.UNLOCK).control().target().slot());
        assertEquals(CarAction.LOCK,
                ActionRouter.resolveVoiceControl(controls, CarAction.LOCK, ControlDirection.LOCK).action());
        assertEquals("gv_feature_1",
                ActionRouter.resolveVoiceControl(controls, CarAction.LOCK, ControlDirection.LOCK).control().target().slot());

        MiHomeCommandList.Snapshot snap = MiHomeCommandList.read(brand, cardId, true, middleVisible, controls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snap.state());
        Map<String, String> statusByCode = new LinkedHashMap<>();
        for (MiHomeCommandList.Row row : snap.rows()) {
            statusByCode.put(row.code(), row.status());
        }
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:UNLOCK"));
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:LOCK"));
        assertEquals("已配置 · 仅触发「上锁」", statusByCode.get("AION_EXTERNAL:LOCK_TOGGLE"));
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:FIND"));
        assertEquals("已配置", statusByCode.get("AION_EXTERNAL:WINDOW_VENT"));

        // 6. Generic Bluetooth Key detects dual separate lock+unlock controls and clarifies phone-charging pause
        assertTrue(GalaxyWidgets.hasResolvedSeparateLockControls(controls));
        assertEquals("手机充电中 · 自动解闭锁已暂停", ProximityMonitorRuntime.CHARGING_PAUSED_STATUS);
        assertEquals("已暂停 · 手机充电中", BluetoothKeyPanelController.keyPanelStateLabel(
                MainActivity.KeyStep.READY, true, GalaxyProximity.ScanState.PAUSED,
                ProximityMonitorRuntime.CHARGING_PAUSED_STATUS));
    }

    /** Renders a car front silhouette where only the top roof bar [18..30, 12..15] is solid (closed) vs open. */
    private static int[] renderCarRoofIcon(int size, boolean roofClosed, int argb) {
        int[] out = new int[size * size];
        for (int y = 0; y < size; y++) {
            double ny = y * 48.0 / size;
            for (int x = 0; x < size; x++) {
                double nx = x * 48.0 / size;
                boolean body = (nx >= 10 && nx < 38 && ny >= 20 && ny < 32);
                boolean pillars = (ny >= 13 && ny < 20) && ((nx >= 13 && nx < 17) || (nx >= 31 && nx < 35));
                boolean roofBar = roofClosed && (nx >= 17 && nx < 31 && ny >= 12 && ny < 15.5);
                if (body || pillars || roofBar) {
                    out[y * size + x] = argb;
                }
            }
        }
        return out;
    }

    /** Renders an AC vent silhouette with or without a localized bottom-right stop badge. */
    private static int[] renderVentIcon(int size, boolean withStopBadge, int argb) {
        int[] out = new int[size * size];
        for (int y = 0; y < size; y++) {
            double ny = y * 48.0 / size;
            for (int x = 0; x < size; x++) {
                double nx = x * 48.0 / size;
                boolean housing = (nx >= 11 && nx < 37 && ny >= 14 && ny < 24);
                boolean vanes = !withStopBadge && (ny >= 25 && ny < 32)
                        && ((nx >= 16 && nx < 19) || (nx >= 23 && nx < 26) || (nx >= 30 && nx < 33));
                double dx = nx - 32.0, dy = ny - 29.0;
                double r2 = dx * dx + dy * dy;
                boolean stopRing = withStopBadge && ((r2 >= 12.0 && r2 <= 30.0)
                        || (r2 < 12.0 && Math.abs(dx + dy) < 1.6));
                if (housing || vanes || stopRing) {
                    out[y * size + x] = argb;
                }
            }
        }
        return out;
    }

    private static int[] boxResampleTo48(int[] src, int srcSize) {
        int[] dst = new int[48 * 48];
        int rgb = 0;
        for (int p : src) {
            if ((p >>> 24) != 0) {
                rgb = p & 0x00ffffff;
                break;
            }
        }
        for (int y = 0; y < 48; y++) {
            double sy = (y + 0.5) * srcSize / 48.0 - 0.5;
            int y0 = Math.max(0, (int) Math.floor(sy));
            int y1 = Math.min(srcSize - 1, y0 + 1);
            double fy = Math.max(0.0, Math.min(1.0, sy - y0));
            for (int x = 0; x < 48; x++) {
                double sx = (x + 0.5) * srcSize / 48.0 - 0.5;
                int x0 = Math.max(0, (int) Math.floor(sx));
                int x1 = Math.min(srcSize - 1, x0 + 1);
                double fx = Math.max(0.0, Math.min(1.0, sx - x0));
                double a00 = (src[y0 * srcSize + x0] >>> 24) & 0xff;
                double a10 = (src[y0 * srcSize + x1] >>> 24) & 0xff;
                double a01 = (src[y1 * srcSize + x0] >>> 24) & 0xff;
                double a11 = (src[y1 * srcSize + x1] >>> 24) & 0xff;
                int a = (int) Math.round(
                        a00 * (1 - fx) * (1 - fy) + a10 * fx * (1 - fy)
                                + a01 * (1 - fx) * fy + a11 * fx * fy);
                dst[y * 48 + x] = a == 0 ? 0 : ((a << 24) | rgb);
            }
        }
        return dst;
    }
}
