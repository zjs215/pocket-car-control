package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 (zero Robolectric) regression suite for FB-261230-F4PX &amp; FB-261231-LT4W:
 * <ol>
 *   <li>Anti-misleading Shizuku linkage in {@link TripSettings}: pure background-broadcast brands
 *       (BYD, Arcfox, Changan UNI, Deepal, Geely Galaxy) must never prompt users to link-enable
 *       "允许跳转官方 App 执行", instead explaining native background silent direct control while
 *       keeping weak-network acceleration, post-control auto-freeze, and screen-off volume-key
 *       blind control independently available.</li>
 *   <li>Explicit duplicate same-direction lock-icon diagnostic copy when
 *       {@link WidgetTree#shouldDropDuplicateLockIcons} drops duplicate lock slots on widgets such
 *       as BYD {@code byd-v2}.</li>
 * </ol>
 */
public final class SilentBrandJumpAndDuplicateLockHintTest {

    private static final String EXPECTED_DUP_LOCK_HINT =
            "检测到官方小组件配置了重复的同向车锁图标，请在官方 App 小组件设置中改为一锁一解或单锁键";

    @Test
    public void silentBrandsNeverInduceForegroundJumpLinkageAndExplainIndependentShizukuCapabilities() throws Exception {
        BrandConfig byd = loadBrand("byd.json");
        BrandConfig arcfox = loadBrand("arcfox.json");
        BrandConfig changan = loadBrand("changan.json");
        BrandConfig deepal = loadBrand("deepal.json");

        List<BrandConfig> silentBrands = Arrays.asList(
                byd, arcfox, changan, deepal, BrandConfig.GALAXY);
        for (int i = 0; i < silentBrands.size(); i++) {
            BrandConfig silent = silentBrands.get(i);
            assertFalse("Expected background direct-control brand: " + silent.id,
                    ForegroundLaunchPolicy.brandRequiresForegroundJump(silent));
            assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                    silent, true, false));
            assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                    silent, true, true));
            assertTrue(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                    silent, true));
            assertFalse(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                    silent, false));

            String notice = ForegroundLaunchPolicy.silentBrandDirectControlNoticeMessage(silent.appName);
            assertTrue(notice.contains("原生支持后台静默直控"));
            assertTrue(notice.contains("无需开启跳转或临时屏接力"));
            assertTrue(notice.contains("弱网加速"));
            assertTrue(notice.contains("控后自动冻结"));
            assertTrue(notice.contains("熄屏音量键盲操"));
            assertFalse(notice.contains("允许跳转官方 App 执行"));
            assertFalse(notice.contains("同步勾选"));
        }
        assertTrue(ForegroundLaunchPolicy.silentBrandDirectControlNoticeTitle()
                .contains("原生支持后台静默直控"));
    }

    @Test
    public void foregroundJumpBrandsStillPromptTransparentLinkageWhenForegroundSwitchIsUnchecked() throws Exception {
        BrandConfig chery = loadBrand("chery.json");
        BrandConfig gwm = loadBrand("gwm.json");
        BrandConfig wuling = loadBrand("wuling.json");

        List<BrandConfig> fgBrands = Arrays.asList(chery, gwm, wuling);
        for (int i = 0; i < fgBrands.size(); i++) {
            BrandConfig fg = fgBrands.get(i);
            assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(fg));
            assertTrue(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                    fg, true, false));
            assertFalse(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                    fg, true, true));
            assertFalse(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                    fg, true));
        }

        // Action-level fine-grained foreground rules also count as requiring foreground jump
        JSONObject hybridJson = new JSONObject(readRepoFile("brand-packs/changan.json"));
        hybridJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("lock:unlock"));
        BrandConfig hybrid = new BrandConfig(BrandPack.parse(hybridJson));
        assertTrue(ForegroundLaunchPolicy.brandRequiresForegroundJump(hybrid));
        assertTrue(ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                hybrid, true, false));
        assertFalse(ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                hybrid, true));

        // Static source guard on TripSettings: silent notice resets jumpToggle and returns before linkage dialog
        String tripSrc = readPhoneJava("TripSettings.java");
        int silentGuardIdx = tripSrc.indexOf(
                "ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(");
        int linkageIdx = tripSrc.indexOf(
                "ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(");
        assertTrue("Expected silent-brand notice gate in TripSettings", silentGuardIdx > 0);
        assertTrue("Expected silent-brand gate before foreground linkage prompt",
                linkageIdx > silentGuardIdx);
        String silentGuardBlock = tripSrc.substring(silentGuardIdx, linkageIdx);
        assertTrue(silentGuardBlock.contains("jumpToggle.setChecked(false)"));
        assertTrue(silentGuardBlock.contains("showInfoDialog("));
        assertTrue(silentGuardBlock.contains("return;"));
    }

    @Test
    public void duplicateSameDirectionLockIconsSurfaceExplicitReadableGuidanceAcrossCardAndCockpit() throws Exception {
        assertEquals(EXPECTED_DUP_LOCK_HINT, WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT);

        // 1. WidgetTree duplicate lock rule: 2 same-direction locks drop, 1 lock + 1 unlock or single lock keep
        assertTrue(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 0, 2));
        assertTrue(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 2, 0));
        assertFalse(WidgetTree.shouldDropDuplicateLockIcons(true, 2, 1, 1));
        assertFalse(WidgetTree.shouldDropDuplicateLockIcons(true, 1, 0, 1));

        BrandConfig byd = loadBrand("byd.json");
        WidgetIcons.Match closeLockMatch = new WidgetIcons.Match(
                CarAction.LOCK, "", ControlDirection.LOCK, "");
        WidgetIcons.Match openLockMatch = new WidgetIcons.Match(
                CarAction.LOCK, "", ControlDirection.UNLOCK, "");
        Map<String, WidgetIcons.Match> dupCold = new LinkedHashMap<String, WidgetIcons.Match>();
        dupCold.put("item_widget1", closeLockMatch);
        dupCold.put("item_widget2", closeLockMatch);
        Set<String> coldDropped = GalaxyWidgets.collectColdLoadingDroppedDuplicateLockSlots(
                byd, dupCold, Collections.<WidgetTree.Button>emptyList());
        assertEquals(new LinkedHashSet<String>(Arrays.asList("item_widget1", "item_widget2")), coldDropped);

        Map<String, WidgetIcons.Match> pairCold = new LinkedHashMap<String, WidgetIcons.Match>();
        pairCold.put("item_widget1", openLockMatch);
        pairCold.put("item_widget2", closeLockMatch);
        assertTrue(GalaxyWidgets.collectColdLoadingDroppedDuplicateLockSlots(
                byd, pairCold, Collections.<WidgetTree.Button>emptyList()).isEmpty());

        // 2. Slot verification summary labels dropped duplicate lock slots clearly instead of "待识别"
        Map<CarAction, BrandAdapter.Control> bydControls = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        BrandAdapter.Target t3 = new BrandAdapter.Target(
                byd.brand, 1, 1L, "item_widget3", "fp3", "开启空调", "", ControlDirection.OPEN, null, 0L);
        BrandAdapter.Target t4 = new BrandAdapter.Target(
                byd.brand, 1, 1L, "item_widget4", "fp4", "开启后备箱", "", ControlDirection.OPEN, null, 0L);
        bydControls.put(CarAction.CLIMATE,
                new BrandAdapter.Control(t3, "", "", "空调", ControlDirection.OPEN, false));
        bydControls.put(CarAction.TRUNK,
                new BrandAdapter.Control(t4, "", "", "后备箱", ControlDirection.OPEN, false));

        Set<String> droppedSlots = new LinkedHashSet<String>(
                Arrays.asList("item_widget1", "item_widget2"));
        assertEquals(WidgetConfigurationPolicy.DUPLICATE_LOCK_SLOT_SUMMARY_LABEL,
                MainActivity.formatRecognizedSlotSummaryLabel(byd, "item_widget1", bydControls, droppedSlots));
        assertEquals(WidgetConfigurationPolicy.DUPLICATE_LOCK_SLOT_SUMMARY_LABEL,
                MainActivity.formatRecognizedSlotSummaryLabel(byd, "item_widget2", bydControls, droppedSlots));
        assertEquals("空调",
                MainActivity.formatRecognizedSlotSummaryLabel(byd, "item_widget3", bydControls, droppedSlots));
        assertEquals("待识别",
                MainActivity.formatRecognizedSlotSummaryLabel(byd, "item_widget1", bydControls));

        // 3. Exact FB-261230-F4PX 2/4 case: hides false "反馈快照" chip while keeping slot summary & warning hint visible
        List<String> slotLabels = Arrays.asList("1 重复车锁", "2 重复车锁", "3 开启空调", "4 开启后备箱");
        WidgetConfigurationPolicy.IncompleteRecognitionGuide f4pxGuide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false, false,
                        2, 2, 4, byd.name, byd.appName, "功能已同步 · 2/4", slotLabels, droppedSlots);
        assertFalse("Pure duplicate-lock drop (2 + 2 == 4) must not prompt false unadapted snapshot feedback",
                f4pxGuide.visible());
        assertEquals(EXPECTED_DUP_LOCK_HINT,
                WidgetConfigurationPolicy.setupHint(false, false, true, byd.appName));

        // Mixed case (1 ready + 2 duplicate locks + 1 genuinely unknown = 1/4): keeps feedback chip & explains dup locks
        WidgetConfigurationPolicy.IncompleteRecognitionGuide mixedGuide =
                WidgetConfigurationPolicy.resolveIncompleteRecognitionGuide(
                        true, false, false, false, false, false, false, false, false, false, false,
                        1, 1, 4, byd.name, byd.appName, "功能已同步 · 1/4",
                        Arrays.asList("1 重复车锁", "2 重复车锁", "3 开启空调", "4 待识别"),
                        droppedSlots);
        assertTrue(mixedGuide.visible());
        assertTrue(mixedGuide.disarmedZeroReadyHint().contains(EXPECTED_DUP_LOCK_HINT));
        assertTrue(mixedGuide.prefillSummary().contains("含重复同向车锁剔除"));

        // 4. Cockpit authorization card & bottom prompt strip & diagnostics export
        assertTrue(CockpitControlBarPolicy.shouldShowRecognizedSlotSummary(
                false, false, true, true, true));
        assertTrue(CockpitControlBarPolicy.shouldShowInlineControlHint(true, false, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.WARNING,
                CockpitControlBarPolicy.resolveAuthVisualTone(true, false, false, true, true));
        assertEquals(CockpitControlBarPolicy.AuthVisualTone.WARNING,
                CockpitControlBarPolicy.resolveAuthVisualTone(false, false, false, true, true));
        assertEquals(EXPECTED_DUP_LOCK_HINT,
                CockpitControlBarPolicy.resolveAuthMasterSubtitle(
                        true, false, true, EXPECTED_DUP_LOCK_HINT));

        PhoneCockpitCard.Model zeroReadyModel = PhoneCockpitCard.compileModel(
                byd,
                "",
                VehicleStatus.EMPTY,
                WearDialConfig.Snapshot.DEFAULT,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                false,
                false,
                true);
        PhoneCockpitCard.ArmStripState dupStrip = PhoneCockpitCard.resolveArmStripState(
                zeroReadyModel,
                Collections.<CarAction, BrandAdapter.Control>emptyMap(),
                true,
                PhoneCockpitCard.RefreshState.IDLE,
                true);
        assertTrue(dupStrip.visible());
        assertEquals(EXPECTED_DUP_LOCK_HINT, dupStrip.text());
        assertEquals(PhoneCockpitCard.ArmStripAction.REVEAL_OFFICIAL_CARD, dupStrip.action());

        String dialogIntro = ControlPolicy.enableControlDialogIntro(byd, true);
        assertTrue(dialogIntro.contains(EXPECTED_DUP_LOCK_HINT));

        String diagSnapshot = WearDiagnostics.formatWidgetSnapshot(
                byd, true, true, "", true, bydControls, droppedSlots);
        assertTrue(diagSnapshot.contains("槽位诊断: " + EXPECTED_DUP_LOCK_HINT));
        assertTrue(diagSnapshot.contains("slots=item_widget1,item_widget2"));
    }

    private static BrandConfig loadBrand(String packFileName) throws Exception {
        String raw = readRepoFile("brand-packs/" + packFileName);
        return new BrandConfig(BrandPack.parse(new JSONObject(raw)));
    }

    private static String readPhoneJava(String fileName) throws IOException {
        return readRepoFile("android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName);
    }

    private static String readRepoFile(String relativeFromRepoRoot) throws IOException {
        File cwd = new File(".").getCanonicalFile();
        File cursor = cwd;
        while (cursor != null) {
            File candidate = new File(cursor, relativeFromRepoRoot);
            if (candidate.isFile()) {
                return readUtf8(candidate);
            }
            cursor = cursor.getParentFile();
        }
        throw new IOException("Cannot locate repo file: " + relativeFromRepoRoot + " from " + cwd);
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
