package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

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

public final class XpengV2BleStartTest {

    private static final String JVL7_BLE_START_DIGEST16 =
            "000000600030017807e804600c200c6006c00380018001000180008000000000:0000000000000000";
    private static final String APK_DAY_BLE_START_DIGEST16 =
            "000000600030017807f804600c200c6006c00380018001000180008000000000:0000000000000000";
    private static final String APK_DAY_NEAREST_BLE_START_DIGEST16 =
            "000000400030017807e80c600c200c6007c00380018001000180008000000000:0000000000000000";
    private static final String APK_NIGHT_BLE_START_DIGEST16 =
            "00000030003003f8066004200420066003c0018001c0018001c0000000000000:020b17160c0c0c00";
    private static final String APK_NIGHT_NEAREST_BLE_START_DIGEST16 =
            "00000030003003f8066004200420066003c0018001c0018001c0000000000000:020b16160c0c0c00";
    private static final String REMOTE_START_CLOSE_DAY_DIGEST16 =
            "00000030003803d806600c3008100bd00a500bd00c30066003c0000000000000:020b122a32120c00";
    private static final String REMOTE_START_CLOSE_NIGHT_DIGEST16 =
            "00000030003803d806600c3008100bd00a500bd00c30066003c0000000000000:030b132a36120c00";

    private static Path brandPacksDir() {
        String[] candidates = {"../../brand-packs", "../brand-packs", "brand-packs"};
        for (int i = 0; i < candidates.length; i++) {
            Path dir = Paths.get(candidates[i]);
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    private static String readMainSourceUtf8(String fileName) throws Exception {
        String[] candidates = {
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            Path p = Paths.get(candidates[i]);
            if (Files.isRegularFile(p)) {
                return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("Source not found: " + fileName);
    }

    /**
     * Synthesizes a 120x120 ARGB pixel buffer from a 16x16 alpha silhouette mask and downsamples
     * it to 48x48 via area-box averaging, mirroring 120x120 xxhdpi ic_widget_ble_start* rendering.
     */
    private static int[] build120x120AndDownsampleTo48x48(String alphaHex64, int r, int g, int b, int opaqueAlpha) {
        int[] src120 = new int[120 * 120];
        for (int y = 0; y < 120; y++) {
            int cy = (y * 16) / 120;
            int rowMask = Integer.parseInt(alphaHex64.substring(cy * 4, cy * 4 + 4), 16);
            for (int x = 0; x < 120; x++) {
                int cx = (x * 16) / 120;
                boolean on = ((rowMask >>> (15 - cx)) & 1) != 0;
                if (on) {
                    src120[y * 120 + x] = ((opaqueAlpha & 0xFF) << 24)
                            | ((r & 0xFF) << 16)
                            | ((g & 0xFF) << 8)
                            | (b & 0xFF);
                }
            }
        }
        int[] dst48 = new int[48 * 48];
        for (int dy = 0; dy < 48; dy++) {
            int sy0 = (dy * 120) / 48;
            int sy1 = Math.max(sy0 + 1, ((dy + 1) * 120) / 48);
            for (int dx = 0; dx < 48; dx++) {
                int sx0 = (dx * 120) / 48;
                int sx1 = Math.max(sx0 + 1, ((dx + 1) * 120) / 48);
                int count = 0;
                int sumA = 0;
                int sumPr = 0;
                int sumPg = 0;
                int sumPb = 0;
                for (int sy = sy0; sy < sy1; sy++) {
                    for (int sx = sx0; sx < sx1; sx++) {
                        int px = src120[sy * 120 + sx];
                        int pa = (px >>> 24) & 0xFF;
                        sumA += pa;
                        sumPr += ((px >>> 16) & 0xFF) * pa;
                        sumPg += ((px >>> 8) & 0xFF) * pa;
                        sumPb += (px & 0xFF) * pa;
                        count++;
                    }
                }
                int avgA = sumA / count;
                if (avgA > 0) {
                    int outR = Math.min(255, sumPr / Math.max(1, sumA));
                    int outG = Math.min(255, sumPg / Math.max(1, sumA));
                    int outB = Math.min(255, sumPb / Math.max(1, sumA));
                    dst48[dy * 48 + dx] = (avgA << 24) | (outR << 16) | (outG << 8) | outB;
                }
            }
        }
        return dst48;
    }

    @Test
    public void verifiesXpengV2SignedPackAndBackwardCompatibleV1Pack() throws Exception {
        Path dir = brandPacksDir();

        // Legacy v1 remains readable and backward-compatible
        BrandPack v1 = BrandPackStore.verified(Files.readAllBytes(dir.resolve("xpeng-v1.brandpack")));
        assertEquals(1, v1.version());
        assertFalse(v1.controls().actionLabels().containsKey(CarAction.ENGINE));
        BrandConfig v1Config = new BrandConfig(v1);
        assertEquals("钥匙启动", v1Config.defaultActionLabel(CarAction.ENGINE));

        // Signed v2 uses unified key kid=50d365f3cdc03364 and minPhoneVersionCode=203
        byte[] signedV2Bytes = Files.readAllBytes(dir.resolve("xpeng-v2.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedV2Bytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));

        String rawJsonNormalized = new String(Files.readAllBytes(dir.resolve("xpeng.json")), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        byte[] payloadBytes = java.util.Base64.getDecoder().decode(envelope.getString("payload"));
        String payloadNormalized = new String(payloadBytes, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals(rawJsonNormalized, payloadNormalized);

        BrandPack v2 = BrandPackStore.verified(signedV2Bytes);
        assertTrue(v2.hasVerifiedPayload());
        assertEquals("XPENG", v2.id());
        assertEquals("小鹏汽车", v2.name());
        assertEquals(2, v2.version());
        assertEquals(203, v2.minPhoneVersionCode());
        assertEquals("5.25.0", v2.officialVersionName());
        assertEquals(10885L, v2.officialVersion());
        assertEquals("com.xiaopeng.mycarinfo", v2.packageName());
        assertEquals("com.xiaopeng.common.car.widget.provider.WidgetProviderWideV2", v2.provider());
        assertEquals("xpeng/v2/icon.webp", v2.icon().path());
        assertTrue(Files.isRegularFile(dir.resolve("assets/xpeng/v2/icon.webp")));
        assertTrue(Files.isRegularFile(dir.resolve("assets/xpeng/v2/preview.webp")));

        LiAuto.Profile controls = v2.controls();
        assertNotNull(controls);
        assertEquals(10, controls.actionLabels().size());
        assertEquals("钥匙启动", controls.actionLabels().get(CarAction.ENGINE));
        assertTrue(controls.isStatelessTap(CarAction.ENGINE));

        WidgetIcons.Match expectedEngineTap = new WidgetIcons.Match(CarAction.ENGINE, "");
        Map<String, WidgetIcons.Match> icons = controls.icons();
        assertEquals(expectedEngineTap, icons.get("ble_start"));
        assertEquals(expectedEngineTap, icons.get("ble_start_light"));
        assertEquals(expectedEngineTap, icons.get("ble_start_night"));

        // Strictly never map remote_start_close* into active controls, and explicitly register them as disabled candidates
        assertFalse(icons.containsKey("remote_start_close"));
        assertFalse(icons.containsKey("remote_start_close_light"));
        assertFalse(icons.containsKey("remote_start_close_night"));
        assertFalse(icons.containsKey("remote_start_on"));
        for (String bleKey : Arrays.asList("ble_start", "ble_start_light", "ble_start_night")) {
            List<String> dis = WidgetIcons.disabledCandidates(bleKey);
            assertTrue(dis.contains("remote_start_close"));
            assertTrue(dis.contains("remote_start_close_light"));
            assertTrue(dis.contains("remote_start_close_night"));
            assertTrue(dis.contains("remote_start_on"));
        }
    }

    @Test
    public void verifiesBleStartDayNightPixelsAndDigest16WithOneBitToleranceAndRejectsRemoteStart() throws Exception {
        // 1. Source priority guard in WidgetIcons.identify
        String src = readMainSourceUtf8("WidgetIcons.java");
        int xpengBlock = src.indexOf("if (\"XPENG\".equals(config.id))");
        int unlockCall = src.indexOf("matchXpengSupplementalUnlock(resources, drawable)", xpengBlock);
        int bleCall = src.indexOf("matchXpengSupplementalBleStart(resources, drawable)", xpengBlock);
        int digestCall = src.indexOf("matchRenderedXpengWideV2(drawable)", xpengBlock);
        assertTrue(xpengBlock > 0 && unlockCall > xpengBlock && bleCall > unlockCall && digestCall > bleCall);

        // 2. Digest16 exact + 1-bit tolerance across JVL7 snapshot (07e8), APK day/light (07f8), and APK night
        WidgetIcons.Match expected = new WidgetIcons.Match(CarAction.ENGINE, "");
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(JVL7_BLE_START_DIGEST16));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(APK_DAY_BLE_START_DIGEST16));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(APK_DAY_NEAREST_BLE_START_DIGEST16));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(APK_NIGHT_BLE_START_DIGEST16));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(APK_NIGHT_NEAREST_BLE_START_DIGEST16));

        // 1-bit perturbation around 07e8 / 07f8 (e.g. 07c8 / 0778) must still resolve without synonym self-cancellation
        String oneBitFromJvl7 =
                "000000600030017807c804600c200c6006c00380018001000180008000000000:0000000000000000";
        String oneBitFromApkDay =
                "0000006000300178077804600c200c6006c00380018001000180008000000000:0000000000000000";
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(oneBitFromJvl7));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Digest16(oneBitFromApkDay));

        // 3. 120x120 pure black (day/light) and 120x120 pure white (night) pixel rendering + L1 fallback
        int[] dayJvl7Black48 = build120x120AndDownsampleTo48x48(
                JVL7_BLE_START_DIGEST16.substring(0, 64), 0, 0, 0, 228);
        int[] dayApkBlack48 = build120x120AndDownsampleTo48x48(
                APK_DAY_BLE_START_DIGEST16.substring(0, 64), 0, 0, 0, 228);
        int[] nightApkWhite48 = build120x120AndDownsampleTo48x48(
                APK_NIGHT_BLE_START_DIGEST16.substring(0, 64), 255, 255, 255, 212);

        int[] remoteStartDay48 = build120x120AndDownsampleTo48x48(
                REMOTE_START_CLOSE_DAY_DIGEST16.substring(0, 64), 24, 25, 22, 219);
        int[] remoteStartNight48 = build120x120AndDownsampleTo48x48(
                REMOTE_START_CLOSE_NIGHT_DIGEST16.substring(0, 64), 255, 255, 255, 219);

        assertEquals(expected, WidgetIcons.matchXpengWideV2Pixels(dayJvl7Black48));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Pixels(dayApkBlack48));
        assertEquals(expected, WidgetIcons.matchXpengWideV2Pixels(nightApkWhite48));

        List<int[]> bleRefs = Arrays.asList(dayApkBlack48, nightApkWhite48);
        List<int[]> excludeRefs = Arrays.asList(remoteStartDay48, remoteStartNight48);
        assertEquals(expected, WidgetIcons.matchXpengSupplementalBleStartPixels(dayJvl7Black48, bleRefs, excludeRefs));
        assertEquals(expected, WidgetIcons.matchXpengSupplementalBleStartPixels(dayApkBlack48, bleRefs, excludeRefs));
        assertEquals(expected, WidgetIcons.matchXpengSupplementalBleStartPixels(nightApkWhite48, bleRefs, excludeRefs));

        // 4. Strict exclusion of ic_widget_remote_start_close (day, light, night) across digest16, pixel, and supplemental paths
        assertNull(WidgetIcons.matchXpengWideV2Digest16(REMOTE_START_CLOSE_DAY_DIGEST16));
        assertNull(WidgetIcons.matchXpengWideV2Digest16(REMOTE_START_CLOSE_NIGHT_DIGEST16));
        assertNull(WidgetIcons.matchXpengWideV2Pixels(remoteStartDay48));
        assertNull(WidgetIcons.matchXpengWideV2Pixels(remoteStartNight48));
        assertNull(WidgetIcons.matchXpengSupplementalBleStartPixels(remoteStartDay48, bleRefs, excludeRefs));
        assertNull(WidgetIcons.matchXpengSupplementalBleStartPixels(remoteStartNight48, bleRefs, excludeRefs));
    }

    @Test
    public void verifiesJvl7SnapshotFourSlotsAndSafetyConfirmationInvariants() throws Exception {
        BrandPack pack = BrandPackStore.verified(
                Files.readAllBytes(brandPacksDir().resolve("xpeng-v2.brandpack")));
        BrandConfig xpeng = new BrandConfig(pack);

        // 1. Replay FB-261229-JVL7 4 control slots (P7 WideV2 5.25.0):
        // slot 1: ic_widget_ble_start (07e8 pure black) -> ENGINE ("钥匙启动")
        // slot 2: ic_widget_car_lock_close (closed padlock) -> LOCK ("上锁" in dual-lock pair)
        // slot 3: ic_widget_unlock (monochrome open padlock) -> UNLOCK ("解锁")
        // slot 4: ic_widget_trunk_close -> TRUNK ("后备箱")
        int[] slot1BlePixels = build120x120AndDownsampleTo48x48(
                JVL7_BLE_START_DIGEST16.substring(0, 64), 0, 0, 0, 212);
        int[] slot2ClosedLockPixels = build120x120AndDownsampleTo48x48(
                "000000000000018003c0024002400ff00810099009900ff00ff0000000000000", 24, 25, 22, 228);
        int[] slot3StatelessUnlockPixels = build120x120AndDownsampleTo48x48(
                "000000000000007000d8008800800ff00810099009900ff00ff0000000000000", 24, 25, 22, 228);

        WidgetIcons.Match m1 = WidgetIcons.matchXpengWideV2Pixels(slot1BlePixels);
        WidgetIcons.Match m2 = WidgetIcons.matchXpengWideV2Pixels(slot2ClosedLockPixels);
        WidgetIcons.Match m3 = WidgetIcons.matchXpengWideV2Pixels(slot3StatelessUnlockPixels);
        WidgetIcons.Match m4 = xpeng.controls.icons().get("trunk_close");

        assertEquals(new WidgetIcons.Match(CarAction.ENGINE, ""), m1);
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK), m2);
        assertEquals(WidgetIcons.XPENG_SUPPLEMENTAL_UNLOCK_MATCH, m3);
        assertEquals(new WidgetIcons.Match(CarAction.TRUNK, "", ControlDirection.OPEN), m4);

        WidgetTree.Button b1 = new WidgetTree.Button(null, "ic_widget_1", "fp_1", null, "钥匙启动", "", m1, null);
        WidgetTree.Button b2 = new WidgetTree.Button(null, "ic_widget_2", "fp_2", null, "车锁", "", m2, null);
        WidgetTree.Button b3 = new WidgetTree.Button(null, "ic_widget_3", "fp_3", null, "解锁", "", m3, null);
        WidgetTree.Button b4 = new WidgetTree.Button(null, "ic_widget_4", "fp_4", null, "后备箱", "", m4, null);
        assertTrue(GalaxyWidgets.hasCompanionSeparateUnlockAndLockButtons(
                xpeng, Arrays.asList(b1, b2, b3, b4)));

        // 2. Stateless tap control presentation across Cockpit & Quick Settings Tile
        BrandAdapter.Target engineTarget = new BrandAdapter.Target(
                xpeng.brand, 7, 3L, "ic_widget_1", "fp_ble_start", "钥匙启动", "", null, null, 0L);
        BrandAdapter.Control engineControl = new BrandAdapter.Control(
                engineTarget, "", "", "", null, true);

        QuickSettingsTilePolicy.Presentation tilePresentation =
                QuickSettingsTilePolicy.evaluate(xpeng, CarAction.ENGINE, true, engineControl);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, tilePresentation.state());
        assertTrue(tilePresentation.requiresUnlock());

        Map<CarAction, BrandAdapter.Control> live = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        live.put(CarAction.ENGINE, engineControl);
        PhoneCockpitCard.Model cockpit = PhoneCockpitCard.compileModel(
                xpeng, "小鹏P7",
                new VehicleStatus(null, 468, null, 82, null, "已闭锁", 1_735_000_000_000L, "10:15"),
                WearDialConfig.Snapshot.DEFAULT, live, true, false, true);
        assertEquals(1, cockpit.tiles().size());
        assertEquals("钥匙启动", cockpit.tiles().get(0).label());

        // 3. Safety & confirmation reuse invariants (no extra double-tap, no MiHomeVoice / BLE key whitelist drift)
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL,
                LockedActionQueue.classifyRisk(xpeng, CarAction.ENGINE, null));
        assertEquals(LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK,
                LockedActionQueue.HighRiskMode.fromId(null));
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation queued = queue.enqueue(
                xpeng.id, "veh_p7", xpeng.packageName, xpeng.appName,
                CarAction.ENGINE, null, false, null, 1_000L);
        assertNotNull(queued);
        assertEquals(LockedActionQueue.RiskTier.L3_HIGH_PHYSICAL, queued.riskTier());
        assertEquals(LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, queued.highRiskMode());

        assertTrue(ConfirmationCoordinator.isHighRiskAutomationAction(xpeng, CarAction.ENGINE, engineTarget));
        assertTrue(ConfirmationCoordinator.defaultAutomation(xpeng, CarAction.ENGINE, engineTarget));
        assertTrue(ConfirmationCoordinator.defaultWearable(xpeng, CarAction.ENGINE, engineTarget));

        assertEquals(Collections.singleton(CarAction.TRUNK), LiAuto.DoubleTapConfirm.xpengDefault().actions());
        assertEquals(Collections.singleton(CarAction.TRUNK), xpeng.doubleTapConfirm().actions());
        assertFalse(xpeng.requiresDoubleTapConfirm(CarAction.ENGINE));
        assertFalse(xpeng.requiresSecondTap(CarAction.ENGINE));
        assertEquals(0L, xpeng.secondTapMinDelayMs(CarAction.ENGINE));

        assertFalse(MiHomeVoice.enabled(BrandConfig.XPENG_NAMESPACE, MiHomeVoice.Command.ENGINE));
        assertFalse(MiHomeVoice.enabled(BrandConfig.XPENG_NAMESPACE, MiHomeVoice.Command.ENGINE_OPEN));
        assertFalse(MiHomeVoice.enabled(BrandConfig.XPENG_NAMESPACE, MiHomeVoice.Command.ENGINE_CLOSE));
        MiHomeVoice miHome = new MiHomeVoice();
        assertNull(miHome.parse(xpeng, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x_eng", 1000L, "XPENG_EXTERNAL:ENGINE", null, null)));

        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(xpeng));
        assertTrue(GenericKeyEligibility.supportsBrand(xpeng));
    }
}
