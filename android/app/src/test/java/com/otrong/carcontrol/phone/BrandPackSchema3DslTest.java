package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class BrandPackSchema3DslTest {
    private static final String SAMPLE_CERT =
            "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String OTHER_CERT =
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff";
    private static final String DIGEST_SHA_A =
            "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String DIGEST_SHA_B =
            "2222222222222222222222222222222222222222222222222222222222222222";

    private static Path brandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path p = Paths.get(candidates.get(i));
            if (Files.isDirectory(p)) return p;
        }
        throw new IllegalStateException("Missing brand-packs directory");
    }

    private static byte[] minimalPngBytes(int width, int height, int argbTag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        ByteBuffer ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN);
        ihdr.putInt(width);
        ihdr.putInt(height);
        ihdr.put((byte) 8);
        ihdr.put((byte) 6);
        ihdr.put((byte) 0);
        ihdr.put((byte) 0);
        ihdr.put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());
        byte[] idatPayload = new byte[]{
                0x78, (byte) 0x9c, 0x63, 0x60, (byte) (argbTag & 0x7f), 0x00, 0x00, 0x02, 0x00, 0x01
        };
        writePngChunk(out, "IDAT", idatPayload);
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.length).array());
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt((int) crc.getValue()).array());
    }

    private static byte[] minimalWebpVp8xBytes(int width, int height, boolean animated) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("RIFF".getBytes(StandardCharsets.US_ASCII));
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(22).array());
        out.write("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.write("VP8X".getBytes(StandardCharsets.US_ASCII));
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(10).array());
        int wMinus1 = width - 1;
        int hMinus1 = height - 1;
        out.write(new byte[]{
                (byte) (animated ? 0x02 : 0x10), 0, 0, 0,
                (byte) (wMinus1 & 0xff), (byte) ((wMinus1 >>> 8) & 0xff), (byte) ((wMinus1 >>> 16) & 0xff),
                (byte) (hMinus1 & 0xff), (byte) ((hMinus1 >>> 8) & 0xff), (byte) ((hMinus1 >>> 16) & 0xff)
        });
        return out.toByteArray();
    }

    private static JSONObject baseSchema3Rules(String id, String name) throws JSONException {
        JSONObject fields = new JSONObject()
                .put("vehicleName", "tv_car_name")
                .put("electric", "tv_range")
                .put("battery", "tv_soc")
                .put("time", "tv_time");
        JSONArray slots = new JSONArray()
                .put(new JSONObject().put("container", "slot_1").put("icon", "iv_1"))
                .put(new JSONObject().put("container", "slot_2").put("icon", "iv_2"));
        JSONArray actions = new JSONArray()
                .put(new JSONObject()
                        .put("id", "lock")
                        .put("label", "车锁")
                        .put("unlock", new JSONArray().put("ic_lock_closed"))
                        .put("lock", new JSONArray().put("ic_lock_opened")))
                .put(new JSONObject()
                        .put("id", "find")
                        .put("label", "寻车")
                        .put("tap", new JSONArray().put("ic_find_car")));
        JSONObject controls = new JSONObject()
                .put("profile", "icon_buttons")
                .put("vehicleContainer", "ll_car_panel")
                .put("iconPrefix", "ic_widget_")
                .put("slots", slots)
                .put("actions", actions);
        return new JSONObject()
                .put("schema", 3)
                .put("id", id)
                .put("name", name)
                .put("version", 1)
                .put("packageName", "com.oem.demo")
                .put("provider", "com.oem.demo.widget.CarControlWidget")
                .put("officialVersion", 30200L)
                .put("certificate", SAMPLE_CERT)
                .put("layout", "widget_car_4x2")
                .put("fields", fields)
                .put("controls", controls);
    }

    @Test
    public void schema3SelfContainedInlineIconsAndStandaloneTwoWheelDualPowertrainParseAndCache() throws Exception {
        byte[] lightWebp = minimalWebpVp8xBytes(128, 128, false);
        byte[] darkPng = minimalPngBytes(128, 128, 7);

        JSONObject rules = baseSchema3Rules("DEMOS3", "零改码测试车");
        rules.put("iconInline", Base64.getEncoder().encodeToString(lightWebp));
        rules.put("darkIconInline", "data:image/png;base64," + Base64.getEncoder().encodeToString(darkPng));

        BrandPack pack = BrandPack.parse(rules, DIGEST_SHA_A);
        assertEquals(3, pack.schema());
        assertEquals(0, pack.minPhoneVersionCode());
        assertEquals("", pack.officialVersionName());
        assertTrue(pack.hasInlineIcon());
        assertNotNull(pack.icon());
        assertNotNull(pack.darkIcon());
        assertEquals("demos3/v1/icon.webp", pack.icon().path());
        assertEquals(BrandIcons.sha256(lightWebp), pack.icon().sha256());
        assertEquals("demos3/v1/icon-dark.png", pack.darkIcon().path());
        assertEquals(BrandIcons.sha256(darkPng), pack.darkIcon().sha256());
        assertArrayEquals(lightWebp, pack.inlineIconBytes());
        assertArrayEquals(darkPng, pack.inlineDarkIconBytes());

        // Inline icons auto-materialize into BrandIcons disk cache without any network fetch.
        Path iconRoot = Files.createTempDirectory("schema3-inline-icons");
        File cachedLight = BrandIcons.verifiedCached(iconRoot.toFile(), pack, BrandIcons::header);
        assertNotNull(cachedLight);
        assertTrue(cachedLight.isFile());
        assertArrayEquals(lightWebp, Files.readAllBytes(cachedLight.toPath()));

        // Store dark icon in same version dir and verify cleanup keeps BOTH light and dark hashes.
        File darkTarget = new File(cachedLight.getParentFile(), pack.darkIcon().sha256() + ".png");
        Files.write(darkTarget.toPath(), darkPng);
        File staleFile = new File(cachedLight.getParentFile(), "0000stale.png");
        Files.write(staleFile.toPath(), darkPng);
        BrandIcons.cleanup(iconRoot.toFile(), Collections.singletonList(pack));
        assertTrue(cachedLight.isFile());
        assertTrue(darkTarget.isFile());
        assertFalse(staleFile.exists());

        // Standalone local two_wheel & dualPowertrain pack in schema 3 works with zero external icon or minPhoneVersionCode.
        JSONObject twoWheelDual = new JSONObject()
                .put("schema", 3)
                .put("id", "LOCMOTO")
                .put("name", "本地两轮混动")
                .put("version", 1)
                .put("vehicle_type", "two_wheel")
                .put("packageName", "com.moto.local")
                .put("provider", "com.moto.local.widget.MotoWidget")
                .put("officialVersion", 105L)
                .put("certificate", SAMPLE_CERT)
                .put("layout", "widget_moto_4x2")
                .put("fields", new JSONObject()
                        .put("dualPowertrain", true)
                        .put("electric", "tv_ev_km")
                        .put("fuel", "tv_oil_km")
                        .put("timePolicy", "host_observed"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "ll_moto_body")
                        .put("iconPrefix", "ic_moto_")
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "btn_seat").put("icon", "iv_seat")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "seat_open")
                                        .put("label", "开座桶")
                                        .put("tap", new JSONArray().put("seat_open")))));
        BrandPack motoPack = BrandPack.parse(twoWheelDual, DIGEST_SHA_B);
        assertTrue(motoPack.isTwoWheel());
        assertTrue(motoPack.dualPowertrain());
        assertNull(motoPack.icon());
        assertEquals(Arrays.asList("车况", "开座桶", "语音", "快捷磁贴"),
                BrandResourceCenter.deriveFeatures(motoPack));

        // Reject oversized (>12KB), animated, MIME-mismatched, and future minPhoneVersionCode in schema 3.
        JSONObject oversizedIcon = baseSchema3Rules("DEMOS3", "零改码测试车");
        byte[] tooBig = new byte[BrandPackDsl.MAX_INLINE_ICON_BYTES + 16];
        System.arraycopy(lightWebp, 0, tooBig, 0, lightWebp.length);
        oversizedIcon.put("iconInline", Base64.getEncoder().encodeToString(tooBig));
        assertTrue(assertThrows(JSONException.class, () -> BrandPack.parse(oversizedIcon))
                .getMessage().contains("12KB"));

        JSONObject animatedIcon = baseSchema3Rules("DEMOS3", "零改码测试车");
        animatedIcon.put("iconInline", Base64.getEncoder().encodeToString(minimalWebpVp8xBytes(64, 64, true)));
        assertTrue(assertThrows(JSONException.class, () -> BrandPack.parse(animatedIcon))
                .getMessage().contains("动画"));

        JSONObject wrongMime = baseSchema3Rules("DEMOS3", "零改码测试车");
        wrongMime.put("iconInline", "data:image/png;base64," + Base64.getEncoder().encodeToString(lightWebp));
        assertThrows(JSONException.class, () -> BrandPack.parse(wrongMime));

        JSONObject futureMinPhone = baseSchema3Rules("DEMOS3", "零改码测试车");
        futureMinPhone.put("minPhoneVersionCode", BuildConfig.VERSION_CODE + 5);
        assertEquals("请先升级口袋车控",
                assertThrows(JSONException.class, () -> BrandPack.parse(futureMinPhone)).getMessage());
    }

    @Test
    public void schema3ForwardCompatibleUnknownFieldsProviderUpgradeAndCatalogRestore() throws Exception {
        // 1. Unknown future DSL fields in schema 3 are recorded & tolerated instead of crashing older clients.
        JSONObject futureDsl = baseSchema3Rules("FUTURED3", "前向兼容车");
        futureDsl.put("futureTopCapability", new JSONObject().put("v", 2));
        futureDsl.getJSONObject("fields").put("futureCabinTemp", "tv_cabin_temp");
        futureDsl.getJSONObject("controls").put("futureHapticHint", "light");
        BrandPack parsedFuture = BrandPack.parse(futureDsl, DIGEST_SHA_A);
        assertEquals(Arrays.asList("futureTopCapability", "fields.futureCabinTemp", "controls.futureHapticHint"),
                parsedFuture.unknownFields());

        // 2. Higher-version upgrade with refactored provider class (same packageName + same certificate) succeeds,
        // while forged certificate or different packageName is strictly blocked as CONFLICT.
        BrandPack v1 = BrandPack.parse(baseSchema3Rules("HOTFIXB", "热修品牌"), DIGEST_SHA_A);
        JSONObject v2Rules = baseSchema3Rules("HOTFIXB", "热修品牌")
                .put("version", 2)
                .put("provider", "com.oem.demo.widget.v2.RefactoredCarWidgetProvider");
        BrandPack v2RefactoredProvider = BrandPack.parse(v2Rules, DIGEST_SHA_B);

        BrandResourceCenter.OperationPlan hotfixPlan = BrandResourceCenter.classifyOperation(
                v2RefactoredProvider, false, v1, true, "HOTFIXB");
        assertEquals(BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND, hotfixPlan.operation());
        assertTrue(hotfixPlan.actionable());

        JSONObject forgedCertRules = new JSONObject(v2Rules.toString()).put("certificate", OTHER_CERT);
        BrandPack forgedCertPack = BrandPack.parse(forgedCertRules, DIGEST_SHA_B);
        assertEquals(BrandResourceCenter.ImportOperation.CONFLICT,
                BrandResourceCenter.classifyOperation(forgedCertPack, false, v1, true, "HOTFIXB").operation());

        // Normal downgrade without allowCatalogRestore is CONFLICT, whereas allowCatalogRestore=true permits restoring v1.
        assertEquals(BrandResourceCenter.ImportOperation.CONFLICT,
                BrandResourceCenter.classifyOperation(v1, false, false, v2RefactoredProvider, true, "HOTFIXB").operation());
        BrandResourceCenter.OperationPlan restoreCurrent = BrandResourceCenter.classifyOperation(
                v1, false, true, v2RefactoredProvider, true, "HOTFIXB");
        assertEquals(BrandResourceCenter.ImportOperation.RESTORE_CATALOG_CURRENT, restoreCurrent.operation());
        assertTrue(restoreCurrent.actionable());
        assertEquals("恢复正式版", BrandResourceCenter.confirmationButtonLabel(restoreCurrent.operation()));

        // 3. End-to-end signed store restore verification: install deepal-v4, reject normal downgrade to deepal-v2,
        // then cleanly restore deepal-v2 via prepareCatalogRestore + commit.
        Path storeDir = Files.createTempDirectory("brand-pack-restore-test");
        BrandPackStore store = new BrandPackStore(storeDir.toFile(), new BrandPackStore.StoreIo() {
            @Override
            public byte[] read(File file) throws IOException {
                return Files.readAllBytes(file.toPath());
            }

            @Override
            public void write(File file, byte[] bytes) throws IOException {
                Files.write(file.toPath(), bytes);
            }

            @Override
            public void warn(String message) {}
        });
        assertEquals(64 * 1024, BrandPackStore.MAX_BYTES);
        byte[] deepalV4 = Files.readAllBytes(brandPacksDir().resolve("deepal-v4.brandpack"));
        byte[] deepalV2 = Files.readAllBytes(brandPacksDir().resolve("deepal-v2.brandpack"));
        BrandPack installedV4 = store.commit(store.prepare(deepalV4));
        assertEquals(4, installedV4.version());
        assertThrows(IOException.class, () -> store.prepare(deepalV2));

        BrandPackStore.Prepared restorePrepared = store.prepareCatalogRestore(deepalV2);
        assertTrue(restorePrepared.allowCatalogRestore());
        BrandPack restoredV2 = store.commit(restorePrepared);
        assertEquals(2, restoredV2.version());
        assertEquals(2, store.installed("DEEPAL").version());
    }

    @Test
    public void declarativeDigest16IconMatchingAndSupplementalPixelsWorkWithoutJavaBrandBranches() throws Exception {
        String closedLockDigest = "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103";
        String openLockDigest = "000000003c004200c300c30087fe0c030c630c630c030c030c0307fe00000000:2050889036341000";
        String airOpenDigest = "000001c001e001b03f90239067f07ffc3ffe0ffe0ffc0ff80f80078003000000:040a4a97131b1808";
        String airCloseDigest = "000001c011e039b03f903f906ff07ffc3ffe0ffe0ffc0ff80fb8079003000000:042a3a871b131b08";

        JSONObject rules = baseSchema3Rules("GLANCECAR", "纯快照位图车");
        JSONObject controls = rules.getJSONObject("controls");
        controls.remove("iconPrefix");
        controls.put("slotFallback", "icon_or_progress_parent");
        controls.put("excludeIcons", new JSONArray().put("ic_disabled_btn").put("ic_skeleton"));
        controls.put("iconMatching", new JSONObject()
                .put("allowRasterAlpha", true)
                .put("ignoreTintColor", true)
                .put("allowDirectionalPair", true)
                .put("maxAlphaDistance", 20)
                .put("maxDhashDistance", 8));
        controls.put("actions", new JSONArray()
                .put(new JSONObject()
                        .put("id", "lock")
                        .put("label", "车锁")
                        .put("unlock", new JSONArray().put("digest16:" + closedLockDigest))
                        .put("lock", new JSONArray().put("digest16:" + openLockDigest))
                        .put("unlockSupplemental", new JSONArray().put("ic_supp_unlock"))
                        .put("excludeIcons", new JSONArray().put("ic_supp_unlock_dis"))
                        .put("supplementalMaxL1", 2.6)
                        .put("supplementalMinGap", 2.0))
                .put(new JSONObject()
                        .put("id", "climate")
                        .put("label", "空调")
                        .put("open", new JSONArray().put("digest16:" + airOpenDigest))
                        .put("close", new JSONArray().put("digest16:" + airCloseDigest))));

        BrandPack pack = BrandPack.parse(rules, DIGEST_SHA_A);
        BrandConfig brand = new BrandConfig(pack);

        // Pure digest16 lock directions still register stateful single-button lock eligibility for BLE proximity key!
        assertEquals(GenericKeyEligibility.LockMode.STATEFUL_SINGLE, GenericKeyEligibility.lockMode(brand));
        assertTrue(pack.dsl().iconMatching().allowRasterAlpha());
        assertTrue(pack.dsl().iconMatching().ignoreTintColor());
        assertTrue(pack.dsl().iconMatching().allowDirectionalPair());
        assertEquals(BrandPackDsl.SlotFallback.ICON_OR_PROGRESS_PARENT, pack.dsl().slotFallback());
        assertEquals(Arrays.asList("ic_disabled_btn", "ic_skeleton"), pack.dsl().globalExcludeIcons());
        assertEquals(1, pack.dsl().supplementalRules().size());

        // Exact & directional-pair digest16 matching
        WidgetIcons.Match lockMatch = WidgetIcons.matchDeclarativeDigest16(
                closedLockDigest, pack.dsl().digest16Table(), pack.dsl().iconMatching());
        assertNotNull(lockMatch);
        assertEquals(CarAction.LOCK, lockMatch.action());
        assertEquals(ControlDirection.UNLOCK, lockMatch.direction());

        // Slightly resampled airOpen digest (1-bit shift in alpha, 0-bit in dHash) still resolves cleanly
        // even when airClose shares a similar outer silhouette, thanks to allowDirectionalPair=true!
        String nearAirOpen = "000001c001e001b03f90239067f07ffc3ffe0ffe0ffc0ff80f80078003000001:040a4a97131b1808";
        WidgetIcons.Match airMatch = WidgetIcons.matchDeclarativeDigest16(
                nearAirOpen, pack.dsl().digest16Table(), pack.dsl().iconMatching());
        assertNotNull(airMatch);
        assertEquals(CarAction.CLIMATE, airMatch.action());
        assertEquals(ControlDirection.OPEN, airMatch.direction());

        // Declarative supplemental 48x48 pixel matcher enforces maxL1 and minGap against excludeRefs
        int totalPx = 48 * 48;
        int[] refUnlock = new int[totalPx];
        int[] sampleNear = new int[totalPx];
        int[] refExcludedFar = new int[totalPx];
        int[] refExcludedTooClose = new int[totalPx];
        for (int i = 0; i < totalPx; i++) {
            refUnlock[i] = (i % 7 == 0) ? 0xFFFFFFFF : 0x00000000;
            sampleNear[i] = (i % 7 == 0) ? 0xFEFEFEFE : 0x00000000;
            refExcludedFar[i] = (i % 3 == 0) ? 0xFF204060 : 0x00000000;
            refExcludedTooClose[i] = (i % 7 == 0) ? 0xFDFDFDFD : 0x00000000;
        }
        BrandPackDsl.SupplementalIconRule suppRule = pack.dsl().supplementalRules().get(0);
        WidgetIcons.Match hit = WidgetIcons.matchDeclarativeSupplementalPixels(
                sampleNear,
                Collections.singletonList(refUnlock),
                Collections.singletonList(refExcludedFar),
                suppRule.match(),
                suppRule.maxL1(),
                suppRule.minGap());
        assertEquals(suppRule.match(), hit);

        WidgetIcons.Match rejectedByCloseExclude = WidgetIcons.matchDeclarativeSupplementalPixels(
                sampleNear,
                Collections.singletonList(refUnlock),
                Collections.singletonList(refExcludedTooClose),
                suppRule.match(),
                suppRule.maxL1(),
                suppRule.minGap());
        assertNull(rejectedByCloseExclude);

        // Invalid or duplicate digest16 tokens are rejected at parse time
        JSONObject badDigest = new JSONObject(rules.toString());
        badDigest.getJSONObject("controls").getJSONArray("actions").getJSONObject(0)
                .put("unlock", new JSONArray().put("digest16:not_hex"));
        assertThrows(JSONException.class, () -> BrandPack.parse(badDigest));
    }

    @Test
    public void declarativeTelemetryPoliciesSupportControlOnlyAndOptionalWhenControlsReady() throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = ZonedDateTime.of(2027, 1, 2, 11, 15, 0, 0, zone).toInstant().toEpochMilli();

        // 1. control_only policy: requires zero energy fields and zero time fields, gated by ready/blocked views.
        JSONObject controlOnlyRules = new JSONObject()
                .put("schema", 3)
                .put("id", "PUREKEY")
                .put("name", "纯车控钥匙卡")
                .put("version", 1)
                .put("packageName", "com.oem.purekey")
                .put("provider", "com.oem.purekey.KeyWidget")
                .put("officialVersion", 100L)
                .put("certificate", SAMPLE_CERT)
                .put("layout", "widget_pure_key_4x2")
                .put("fields", new JSONObject()
                        .put("telemetryPolicy", "control_only")
                        .put("defaultStatusLabel", "蓝牙车控已就绪")
                        .put("controlOnlyReadyWhenVisible", new JSONArray().put("ll_bound_panel").put("btn_lock"))
                        .put("controlOnlyBlockedWhenVisible", new JSONArray().put("ll_guest_guide")))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "ll_bound_panel")
                        .put("iconPrefix", "ic_key_")
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "btn_lock").put("icon", "iv_lock")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "lock")
                                        .put("label", "车锁")
                                        .put("unlock", new JSONArray().put("lock_off"))
                                        .put("lock", new JSONArray().put("lock_on")))));
        BrandPack pureKeyPack = BrandPack.parse(controlOnlyRules, DIGEST_SHA_A);
        Set<String> readyViews = new HashSet<String>(Arrays.asList("ll_bound_panel", "btn_lock"));
        VehicleStatus readyStatus = pureKeyPack.read(
                k -> "",
                readyViews::contains,
                bars -> null,
                now, zone, true, true);
        assertNotEquals(VehicleStatus.EMPTY, readyStatus);
        assertEquals("蓝牙车控已就绪", readyStatus.motion());
        assertEquals(now, readyStatus.updatedAt());

        Set<String> blockedViews = new HashSet<String>(Arrays.asList("ll_bound_panel", "btn_lock", "ll_guest_guide"));
        assertEquals(VehicleStatus.EMPTY, pureKeyPack.read(
                k -> "", blockedViews::contains, bars -> null, now, zone, true, true));
        assertEquals("control_only_panel_not_ready", pureKeyPack.diagnoseEmpty(
                k -> "",
                v -> "ll_bound_panel".equals(v),
                bars -> null,
                now, zone, true, false));

        // 2. optional_when_controls_ready policy: works even on two-wheel EV when energy text is "--" once buttons verify.
        JSONObject optionalTwoWheel = new JSONObject()
                .put("schema", 3)
                .put("id", "OPTMOTO")
                .put("name", "两轮休眠车控")
                .put("version", 1)
                .put("vehicle_type", "two_wheel")
                .put("packageName", "com.oem.optmoto")
                .put("provider", "com.oem.optmoto.WidgetProvider")
                .put("officialVersion", 200L)
                .put("certificate", SAMPLE_CERT)
                .put("layout", "widget_opt_moto")
                .put("fields", new JSONObject()
                        .put("telemetryPolicy", "optional_when_controls_ready")
                        .put("defaultStatusLabel", "已休眠待命")
                        .put("battery", "tv_soc"))
                .put("controls", new JSONObject()
                        .put("profile", "icon_buttons")
                        .put("vehicleContainer", "ll_moto")
                        .put("iconPrefix", "ic_m_")
                        .put("slots", new JSONArray()
                                .put(new JSONObject().put("container", "slot_find").put("icon", "iv_find")))
                        .put("actions", new JSONArray()
                                .put(new JSONObject()
                                        .put("id", "find")
                                        .put("label", "寻车")
                                        .put("tap", new JSONArray().put("find")))));
        BrandPack optMotoPack = BrandPack.parse(optionalTwoWheel, DIGEST_SHA_B);
        // Without verified control buttons -> rejected as EMPTY ("energy_empty")
        assertEquals(VehicleStatus.EMPTY, optMotoPack.read(
                k -> "tv_soc".equals(k) ? "--" : "",
                v -> "ll_moto".equals(v),
                bars -> null,
                now, zone, true, false));
        assertEquals("energy_empty", optMotoPack.diagnoseEmpty(
                k -> "tv_soc".equals(k) ? "--" : "",
                v -> "ll_moto".equals(v),
                bars -> null,
                now, zone, true, false));

        // With verified control buttons -> accepted cleanly with defaultStatusLabel!
        VehicleStatus sleepingReady = optMotoPack.read(
                k -> "tv_soc".equals(k) ? "--" : "",
                v -> "ll_moto".equals(v),
                bars -> null,
                now, zone, true, true);
        assertNotEquals(VehicleStatus.EMPTY, sleepingReady);
        assertEquals("已休眠待命", sleepingReady.motion());
        assertEquals(now, sleepingReady.updatedAt());
    }

    @Test
    public void conditionalFieldsMultiPowertrainRoutingAndEmbeddedTimestamps() throws Exception {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = ZonedDateTime.of(2027, 1, 2, 15, 40, 0, 0, zone).toInstant().toEpochMilli();

        JSONObject rules = baseSchema3Rules("MULTIPWR", "多动力复用车");
        JSONObject fields = new JSONObject()
                .put("vehicleName", "tv_car_name")
                .put("time", "tv_mixed_status_time")
                .put("motion", "tv_mixed_status_time")
                .put("ignoreTransientCheck", true)
                .put("conditionalFields", new JSONArray()
                        .put(new JSONObject()
                                .put("target", "total")
                                .put("source", "tv_primary_val")
                                .put("unitField", "tv_primary_unit")
                                .put("whenVisible", new JSONArray().put("ll_phev_dual"))
                                .put("whenUnitIn", new JSONArray().put("km")))
                        .put(new JSONObject()
                                .put("target", "fuel")
                                .put("source", "tv_primary_val")
                                .put("unitField", "tv_primary_unit")
                                .put("labelField", "tv_primary_label")
                                .put("whenGone", new JSONArray().put("ll_phev_dual"))
                                .put("whenUnitIn", new JSONArray().put("km"))
                                .put("whenLabelContains", new JSONArray().put("燃油").put("油量")))
                        .put(new JSONObject()
                                .put("target", "electric")
                                .put("source", "tv_primary_val")
                                .put("unitField", "tv_primary_unit")
                                .put("labelField", "tv_primary_label")
                                .put("whenGone", new JSONArray().put("ll_phev_dual"))
                                .put("whenUnitIn", new JSONArray().put("km"))
                                .put("whenLabelContains", new JSONArray().put("纯电").put("电量")))
                        .put(new JSONObject()
                                .put("target", "battery")
                                .put("source", "tv_primary_val")
                                .put("unitField", "tv_primary_unit")
                                .put("progressBars", new JSONArray().put("pb_ev_soc"))
                                .put("whenVisible", new JSONArray().put("pb_ev_soc"))));
        rules.put("fields", fields);

        BrandPack pack = BrandPack.parse(rules, DIGEST_SHA_A);
        assertTrue(pack.dsl().ignoreTransientCheck());

        // Case A: Pure Fuel vehicle sharing tv_primary_val ("520" + "km" + "燃油续航") + mixed status/time "已驻车 14:35前"
        Map<String, String> fuelTexts = new HashMap<String, String>();
        fuelTexts.put("tv_car_name", "星际燃油版");
        fuelTexts.put("tv_primary_val", "520");
        fuelTexts.put("tv_primary_unit", "km");
        fuelTexts.put("tv_primary_label", "燃油续航");
        fuelTexts.put("tv_mixed_status_time", "已驻车 14:35前");
        VehicleStatus fuelStatus = pack.read(
                k -> fuelTexts.containsKey(k) ? fuelTexts.get(k) : "",
                v -> "ll_car_panel".equals(v),
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(520), fuelStatus.fuelKm());
        assertNull(fuelStatus.electricKm());
        assertNull(fuelStatus.electricPercent());
        assertEquals("14:35", fuelStatus.updatedLabel());

        // Case B: PHEV dual bar visible -> routes 980 km to totalKm and reads pb_ev_soc=76% into electricPercent,
        // while parsing embedded relative timestamp "已锁车 · 5分钟前".
        Map<String, String> phevTexts = new HashMap<String, String>();
        phevTexts.put("tv_car_name", "星际混动版");
        phevTexts.put("tv_primary_val", "980");
        phevTexts.put("tv_primary_unit", "km");
        phevTexts.put("tv_primary_label", "综合续航");
        phevTexts.put("tv_mixed_status_time", "已锁车 · 5分钟前");
        Set<String> phevVisible = new HashSet<String>(Arrays.asList("ll_car_panel", "ll_phev_dual", "pb_ev_soc"));
        VehicleStatus phevStatus = pack.read(
                k -> phevTexts.containsKey(k) ? phevTexts.get(k) : "",
                phevVisible::contains,
                bars -> bars.contains("pb_ev_soc") ? Integer.valueOf(76) : null,
                now, zone, true);
        assertEquals(Integer.valueOf(980), phevStatus.totalKm());
        assertEquals(Integer.valueOf(76), phevStatus.electricPercent());
        assertEquals("5分钟前", phevStatus.updatedLabel());

        // Case C: Custom timeExtractRegex extracts time token from arbitrary vendor copy
        JSONObject customTimeRules = baseSchema3Rules("REGEXCAR", "自定义正则车");
        customTimeRules.getJSONObject("fields").put("timeExtractRegex", "车云回传\\[([0-9]{1,2}:[0-5][0-9])\\]");
        BrandPack regexPack = BrandPack.parse(customTimeRules, DIGEST_SHA_B);
        Map<String, String> regexTexts = new HashMap<String, String>();
        regexTexts.put("tv_car_name", "正则测试");
        regexTexts.put("tv_range", "410km");
        regexTexts.put("tv_soc", "82%");
        regexTexts.put("tv_time", "状态正常 · 车云回传[13:20] · 蓝牙在线");
        VehicleStatus regexStatus = regexPack.read(
                k -> regexTexts.containsKey(k) ? regexTexts.get(k) : "",
                v -> "ll_car_panel".equals(v),
                bars -> null,
                now, zone, true);
        assertEquals(Integer.valueOf(410), regexStatus.electricKm());
        assertEquals("13:20", regexStatus.updatedLabel());
    }

    @Test
    public void declarativeUnsupportedLayoutsAndCompanionCarAudioKeywords() throws Exception {
        JSONObject rules = baseSchema3Rules("ROXAUTO", "极石汽车");
        rules.put("unsupportedLayouts", new JSONArray()
                .put(new JSONObject()
                        .put("layoutPrefix", "rox_legacy_")
                        .put("layoutSuffix", "_2x2")
                        .put("status", "当前返回极石旧版 2×2 快捷卡（无车控槽位）")
                        .put("hint", "请在桌面或口袋车控重新选择极石 4×2 完整车控小组件"))
                .put(new JSONObject()
                        .put("layout", "rox_promo_banner")
                        .put("status", "当前为活动资讯卡片")
                        .put("hint", "请换绑极石车辆控制桌面组件")));
        rules.put("companionHints", new JSONObject()
                .put("carAudioKeywords", new JSONArray().put("ROX_AUDIO").put("极石车载")));

        BrandPack pack = BrandPack.parse(rules, DIGEST_SHA_A);
        new BrandConfig(pack);

        assertEquals("unsupported_layout:rox_legacy_quick_2x2",
                WidgetConfigurationPolicy.unsupportedLegacyCardReason("ROXAUTO", "rox_legacy_quick_2x2"));
        assertEquals("当前返回极石旧版 2×2 快捷卡（无车控槽位）",
                WidgetConfigurationPolicy.unsupportedLegacyCardStatus("ROXAUTO", "rox_legacy_quick_2x2"));
        assertTrue(WidgetConfigurationPolicy.unsupportedLegacyCardHint("ROXAUTO", "rox_legacy_quick_2x2", "极石汽车")
                .contains("4×2"));
        assertEquals("", WidgetConfigurationPolicy.unsupportedLegacyCardReason("ROXAUTO", "widget_car_4x2"));

        assertTrue(BrandPackDsl.matchesRegisteredCarAudioKeyword("MY_ROX_AUDIO_01"));
        assertTrue(SmartVehicleAlerts.matchesLikelyCarAudioName("Rox_Audio_BT", "其他品牌"));
        assertTrue(SmartVehicleAlerts.matchesLikelyCarAudioName("极石车载蓝牙", ""));

        // Cleanup static registry entry so subsequent tests remain isolated
        BrandPackDsl.registerBrandSpec("ROXAUTO", BrandPackDsl.Spec.DEFAULT_SCHEMA1);
        assertEquals("", WidgetConfigurationPolicy.unsupportedLegacyCardReason("ROXAUTO", "rox_legacy_quick_2x2"));
    }
}
