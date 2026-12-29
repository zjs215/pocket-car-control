package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class FengshenBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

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

    @Test
    public void verifiesSignedFengshenV2PackAssetsSlotLabelsElevenActionsAndReadyCarCollisionGuard() throws Exception {
        Path dir = brandPacksDir();
        // Legacy v1 signed pack remains verifiable
        BrandPack packV1 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("fengshen-v1.brandpack")));
        assertTrue(packV1.hasVerifiedPayload());
        assertEquals(1, packV1.version());

        byte[] iconBytes = Files.readAllBytes(dir.resolve("assets/fengshen/v2/icon.webp"));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals(256, BrandIcons.header(iconBytes).width());
        assertEquals(256, BrandIcons.header(iconBytes).height());

        byte[] previewBytes = Files.readAllBytes(dir.resolve("assets/fengshen/v2/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
        assertEquals(512, BrandIcons.header(previewBytes).width());

        byte[] rawJson = Files.readAllBytes(dir.resolve("fengshen.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("fengshen-v2.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));

        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()), pack);

        assertEquals("FENGSHEN", pack.id());
        assertEquals("东风风神", pack.name());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("4.8.3", pack.officialVersionName());
        assertEquals("com.dfcyc.app.dffs", pack.packageName());
        assertEquals("com.szlanyou.quickcontrol.widget.MiddleWidget", pack.provider());
        assertEquals(1233L, pack.officialVersion());
        assertEquals("67efecceffba214e1bfa41da26d407f8bf7e1ff19856c66c764873f83f14552e", pack.certificate());
        assertEquals("quickcontrol_app_middle_widget", pack.layout());
        assertTrue(pack.matchesLayout("quickcontrol_app_middle_widget"));
        assertFalse(pack.matchesLayout("quickcontrol_app_small_widget"));
        assertFalse(pack.matchesLayout("quickcontrol_app_big_widget"));
        assertFalse(pack.matchesLayout("layout_two_five"));

        LiAuto.Profile controls = pack.controls();
        assertNotNull(controls);
        assertFalse(controls.foregroundLaunch());
        assertTrue(controls.isIconButtons());
        assertTrue(controls.minutePrecision());
        assertEquals("llMiddleBindCar", controls.vehicleContainer());
        assertEquals("ivSet", controls.settings());
        assertEquals(Arrays.asList("llTime", "llRefreshAnimContainer", "tvTime"), controls.refreshViews());
        assertFalse(controls.refreshViews().contains("llRefresh"));
        assertEquals(Collections.singletonList("tvTime"), controls.loading());
        assertEquals("quickcontrol_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());
        for (int i = 0; i < 4; i++) {
            BrandConfig.Slot slot = controls.slots().get(i);
            assertEquals("llButton" + (i + 1), slot.container());
            assertEquals("iv" + (i + 1), slot.icon());
            assertEquals("tv" + (i + 1), slot.labelView());
        }
        // Static nouns 车锁/后备箱/车窗 must NOT register directional textMatches that would override icon polarity
        assertNull(controls.matchTextLabel("车锁"));
        assertNull(controls.matchTextLabel("后备箱"));
        assertNull(controls.matchTextLabel("车窗"));

        Map<String, WidgetIcons.Match> icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), icons.get("ic_lock"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK), icons.get("ic_lock_on"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), icons.get("ic_trunk"));
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.CLOSE), icons.get("ic_trunk_on"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN), icons.get("ic_fun"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE), icons.get("ic_fun_on"));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.OPEN), icons.get("ic_fast_cold_off"));
        assertEquals(new WidgetIcons.Match(CarAction.COOL, "", ControlDirection.CLOSE), icons.get("ic_fast_cold_on"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.OPEN), icons.get("ic_fast_heat_off"));
        assertEquals(new WidgetIcons.Match(CarAction.HEAT, "", ControlDirection.CLOSE), icons.get("ic_fast_heat_on"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.OPEN), icons.get("ic_snow_remove_off"));
        assertEquals(new WidgetIcons.Match(CarAction.DEFROST, "", ControlDirection.CLOSE), icons.get("ic_snow_remove_on"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN), icons.get("ic_window"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE), icons.get("ic_window_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN), icons.get("ic_sunroof"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE), icons.get("ic_sunroof_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.OPEN), icons.get("ic_sunshade"));
        assertEquals(new WidgetIcons.Match(CarAction.SUNROOF, "", ControlDirection.CLOSE), icons.get("ic_sunshade_on"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.OPEN), icons.get("ic_remote_boot"));
        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, "", ControlDirection.CLOSE), icons.get("ic_remote_boot_on"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.OPEN), icons.get("ic_sentry_mode_off"));
        assertEquals(new WidgetIcons.Match(CarAction.SENTRY, "", ControlDirection.CLOSE), icons.get("ic_sentry_mode_on"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_finding_car"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_finding_car_on"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_horns"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null), icons.get("ic_horns_on"));

        List<String> excluded = Arrays.asList(
                "ic_stopping", "ic_stopping_on", "ic_light", "ic_light_on",
                "ic_ready_car", "ic_ready_car_on", "ic_bluetooth", "ic_bluetooth_on");
        for (int i = 0; i < excluded.size(); i++) {
            assertFalse(excluded.get(i), icons.containsKey(excluded.get(i)));
        }

        // Guard against 81x81 ic_ready_car false-matching 252x252 ic_remote_boot (L1=5.10 at 48x48)
        assertTrue(WidgetIcons.disabledCandidates("ic_remote_boot").contains("ic_ready_car"));
        assertTrue(WidgetIcons.disabledCandidates("ic_remote_boot_on").contains("ic_ready_car_on"));
    }

    @Test
    public void verifiesTelemetryControlOnlyDashEnduranceFallbackVoiceTaxonomyAndBleKeySupport() throws Exception {
        byte[] signedBytes = Files.readAllBytes(brandPacksDir().resolve("fengshen-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        long now = LocalDateTime.of(2026, 12, 29, 2, 25, 0).atZone(ZONE).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<String, String>();
        Set<String> visible = new HashSet<String>(Arrays.asList(
                "llMiddleBindCar", "llButton1", "llButton2", "llButton3", "llButton4"));
        texts.put("tvName", "东风风神L7");
        texts.put("tvEndurance", "560");
        texts.put("tvTime", "更新于 12/29 02:23 ");

        VehicleStatus normal = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(560), normal.totalKm());
        assertNull(normal.electricPercent());
        assertEquals(LocalDateTime.of(2026, 12, 29, 2, 23, 0).atZone(ZONE).toInstant().toEpochMilli(), normal.updatedAt());

        // FB-261228-B6HF / 2NQP / WWAK / 4Q5S: fuel or non-reporting vehicle with tvEndurance="--"
        texts.put("tvName", "皓瀚");
        texts.put("tvEndurance", "--");
        texts.put("tvTime", "更新于 12-29 02:19");
        texts.put("tv1", "车锁");
        texts.put("tv2", "后备箱");
        texts.put("tv3", "车窗");
        texts.put("tv4", "闪灯鸣笛");
        VehicleStatus dashControlOnly = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true);
        assertFalse(VehicleStatus.EMPTY.equals(dashControlOnly));
        assertNull(dashControlOnly.totalKm());
        assertNull(dashControlOnly.electricPercent());
        assertEquals("东风风神车控", dashControlOnly.motion());
        assertEquals(LocalDateTime.of(2026, 12, 29, 2, 19, 0).atZone(ZONE).toInstant().toEpochMilli(), dashControlOnly.updatedAt());
        assertEquals("", pack.diagnoseEmpty(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true));

        // Transient loading text or placeholder time must NOT produce a false control-only reading
        texts.put("tvTime", "正在执行车锁指令");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true));
        texts.put("tvTime", "--");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true));

        // Charging frame with battery percentage
        texts.put("tvTime", "更新于 12/29 02:23 ");
        texts.put("tvEndurance", "");
        texts.put("llIsRechargeMiddle", "充电中");
        texts.put("tvMiddleElectricQuantity", "68%");
        VehicleStatus charging = pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true);
        assertNull(charging.totalKm());
        assertEquals(Integer.valueOf(68), charging.electricPercent());
        assertEquals("充电中", charging.motion());
        assertTrue(VehiclePlugState.indicatesPlug(charging.motion()));

        // Logged-out default container must block reading even when buttons exist in hierarchy
        texts.put("tvEndurance", "--");
        texts.remove("llIsRechargeMiddle");
        texts.remove("tvMiddleElectricQuantity");
        visible.add("llMiddleDefault");
        assertEquals(VehicleStatus.EMPTY, pack.read(
                k -> texts.containsKey(k) ? texts.get(k) : "",
                visible::contains,
                names -> null,
                now, ZONE, true));

        BrandConfig brand = new BrandConfig(pack);
        assertEquals(BrandConfig.FENGSHEN_NAMESPACE, brand.namespace);
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(brand));
        assertTrue(GenericKeyEligibility.supportsBrand(brand));
        assertEquals(BrandDirectory.GROUP_DONGFENG,
                BrandDirectory.resolveMeta("fengshen", pack.name(), pack.packageName(), pack.vehicleType()).group());
        assertTrue(KeySetupAdvisor.isRecommendedVehicleCandidate(brand, "DFFS_BLE_KEY", false, true, -72));

        assertTrue(MiHomeVoice.supported(brand.namespace));
        assertEquals(22, MiHomeVoice.commands(brand.namespace).length);
        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                brand, -1, false, Collections.<String>emptySet(), Collections.<CarAction, BrandAdapter.Control>emptyMap());
        boolean hasRemoteBootLabel = false;
        for (int i = 0; i < snapshot.rows().size(); i++) {
            MiHomeCommandList.Row row = snapshot.rows().get(i);
            if ("远程启动".equals(row.label()) && "FENGSHEN_EXTERNAL:ENGINE".equals(row.code())) {
                hasRemoteBootLabel = true;
                break;
            }
        }
        assertTrue(hasRemoteBootLabel);
    }
}
