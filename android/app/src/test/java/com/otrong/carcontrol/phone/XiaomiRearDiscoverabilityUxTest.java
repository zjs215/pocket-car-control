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

/**
 * Pure Java 8 unit tests and MIUIX progressive-disclosure static guards for Xiaomi 17/18 Pro
 * rear-screen discoverability upgrades:
 * <ol>
 *   <li>3-page labeled micro-pill stage switcher ({@code 原生座舱 · 官方卡片 · 妙享背屏}) with live tap routing;</li>
 *   <li>One-time single-line {@code HealthStatusBanner} discovery prompt for unconfigured 17/18 Pro phones;</li>
 *   <li>Dynamic {@code 小米妙享 / 百变背屏} direct entry in {@code 设置 → 首页功能展示};</li>
 *   <li>Cross-scope shortcut under {@code 手机座舱 / 穿戴表盘 → 按键与车名} in {@link WearDialStudioDialog}.</li>
 * </ol>
 */
public final class XiaomiRearDiscoverabilityUxTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) {
                return f;
            }
        }
        throw new AssertionError("File not found: " + relativeFromModule);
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
                        if ("edit".equals(name)) {
                            return editor;
                        }
                        if ("contains".equals(name)) {
                            return store.containsKey((String) args[0]);
                        }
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
    public void threePageCockpitSwitcherUsesLabeledMicroTrackAndAccurateTapHitZones() {
        assertEquals("原生座舱", XiaomiRearScreenModel.STAGE_LABEL_NATIVE_COCKPIT);
        assertEquals("官方卡片", XiaomiRearScreenModel.STAGE_LABEL_OFFICIAL_CARD);
        assertEquals("妙享背屏", XiaomiRearScreenModel.STAGE_LABEL_XIAOMI_REAR);

        assertEquals(22, PhoneCockpitCard.resolveStageIndicatorHeightDp(2));
        assertEquals(34, PhoneCockpitCard.resolveStageIndicatorHeightDp(3));

        // 2-page standard phones: full-width split [0..500) -> 0, [500..1000] -> 1
        assertEquals(0, PhoneCockpitCard.resolvePagerTapPageIndex(180f, 1000f, 2, 0f, 0f));
        assertEquals(1, PhoneCockpitCard.resolvePagerTapPageIndex(720f, 1000f, 2, 0f, 0f));

        // 3-page Xiaomi 17/18 Pro track centered at [200..800] (each pill cell = 200px)
        assertEquals(0, PhoneCockpitCard.resolvePagerTapPageIndex(120f, 1000f, 3, 200f, 800f));
        assertEquals(0, PhoneCockpitCard.resolvePagerTapPageIndex(260f, 1000f, 3, 200f, 800f));
        assertEquals(1, PhoneCockpitCard.resolvePagerTapPageIndex(490f, 1000f, 3, 200f, 800f));
        assertEquals(2, PhoneCockpitCard.resolvePagerTapPageIndex(640f, 1000f, 3, 200f, 800f));
        assertEquals(2, PhoneCockpitCard.resolvePagerTapPageIndex(910f, 1000f, 3, 200f, 800f));
    }

    @Test
    public void oneTimeRearDiscoveryBannerGatesUnsupportedDevicesAndRetiresAfterEnableOrDismiss() {
        // Non-rear phones never show discovery banner
        assertFalse(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(false, false, false, false));

        // Supported 17/18 Pro, not yet enabled, not dismissed, on Page 0/1 -> show
        assertTrue(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(true, false, false, false));

        // Hides automatically while user is already inspecting Page 2 (妙享背屏)
        assertFalse(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(true, false, false, true));

        // Hides once rear card is enabled or explicitly dismissed
        assertFalse(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(true, true, false, false));
        assertFalse(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(true, false, true, false));

        // Once enabled at least once, turning it off later does NOT re-nag the user
        SharedPreferences prefs = createInMemoryPrefs();
        assertFalse(XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(prefs));
        XiaomiRearScreenModel.saveEnabled(prefs, true);
        assertTrue(XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(prefs));
        XiaomiRearScreenModel.saveEnabled(prefs, false);
        assertTrue(XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(prefs));
        assertFalse(XiaomiRearScreenModel.shouldShowRearDiscoveryBanner(
                true, false, XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(prefs), false));

        // Explicit close button ("×") persists dismissal
        SharedPreferences prefs2 = createInMemoryPrefs();
        XiaomiRearScreenModel.dismissRearDiscoveryBanner(prefs2);
        assertTrue(XiaomiRearScreenModel.isRearDiscoveryBannerDismissed(prefs2));

        // Copy adapts cleanly between bound cockpit stage vs unbound pre-setup state
        assertTrue(XiaomiRearScreenModel.formatRearDiscoveryBannerSummary(true).contains("左滑卡片或点此一键开启"));
        assertEquals("去开启 ›", XiaomiRearScreenModel.formatRearDiscoveryBannerAction(true));
        assertTrue(XiaomiRearScreenModel.formatRearDiscoveryBannerSummary(false).contains("点此定制背屏车控"));
        assertEquals("去设置 ›", XiaomiRearScreenModel.formatRearDiscoveryBannerAction(false));
    }

    @Test
    public void settingsRowSubtitleAndControlsSubTabCrossScopeShortcutCoverAllStates() {
        assertEquals(
                "未开启 · 支持系统应用卡、双摄能量环与后摄刷脸",
                XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                        false, XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, false));
        assertEquals(
                "已开启 · 系统应用卡（待添加至背屏）",
                XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                        true, XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, false));
        assertEquals(
                "已开启 · 系统应用卡（已注册✓）",
                XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                        true, XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, true));
        assertEquals(
                "已开启 · 无通知直显模式",
                XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                        true, XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false));
        assertEquals(
                "已开启 · 系统应用卡（待添加至背屏）",
                XiaomiRearScreenModel.formatSettingsRearScreenSubtitle(
                        true, XiaomiRearEnhancementPolicy.CarrierMode.fromId("native_card"), false));

        // Cross-scope shortcut in WearDialStudioDialog: visible ONLY in [手机座舱 / 穿戴表盘 -> 按键与车名] on 17/18 Pro
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT,
                true));
        assertTrue(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.WEARABLE_DIAL,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.REAR_SCREEN,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT,
                true));
        assertFalse(WearDialStudioModel.isCardVisible(
                WearDialStudioModel.StudioScope.PHONE_COCKPIT,
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.StudioCardKind.REAR_SCOPE_SHORTCUT,
                false));

        // Target sub-tab routing when tapping "去设置 ›" from [按键与车名]:
        // unenabled -> jump to VISUAL so the master switch is row #1; enabled -> keep CONTROLS for 4 quick slots
        assertEquals(
                WearDialStudioModel.StudioTab.VISUAL,
                WearDialStudioModel.resolveTabOnRearShortcutJump(false));
        assertEquals(
                WearDialStudioModel.StudioTab.CONTROLS,
                WearDialStudioModel.resolveTabOnRearShortcutJump(true));
        assertTrue(WearDialStudioModel.formatRearScopeShortcutSubtitle(false).contains("未开启"));
        assertTrue(WearDialStudioModel.formatRearScopeShortcutSubtitle(true).contains("已开启"));
    }

    @Test
    public void sourceStaticGuardsEnforceMiuixLightweightPrimitivesAndDeviceGating() throws Exception {
        String cockpitSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue(cockpitSrc.contains("drawLabeledThreePageTrack("));
        assertTrue(cockpitSrc.contains("resolvePagerTapPageIndex("));

        String mainSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/MainActivity.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue("Discovery banner must reuse PhoneUiKit.healthStatusBanner",
                mainSrc.contains("ui.healthStatusBanner("));
        assertTrue("Entry routing must smoothly slide to XIAOMI_REAR_CARD and pulse master switch",
                mainSrc.contains("cockpitStage.selectStagePageFromUser(PhoneCockpitCard.StagePage.XIAOMI_REAR_CARD)")
                        && mainSrc.contains("pulseMasterSwitchHighlight"));

        String settingsSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/SettingsPageController.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue("Settings rear-screen row must be strictly gated by host.isRearScreenSupported()",
                settingsSrc.contains("if (host.isRearScreenSupported())")
                        && settingsSrc.contains("REAR_SCREEN_SETTINGS_ROW_TITLE"));

        String dialogSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue("Controls sub-tab shortcut must use compact single-row actionCapsule",
                dialogSrc.contains("rearScopeShortcutCard")
                        && dialogSrc.contains("ui.actionCapsule(\"去设置 ›\", this::jumpToRearScreenScopeFromShortcut)"));
    }
}
