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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests verifying that "刷新车况" (telemetry refresh) can be selected into any of
 * the 4 rear-screen quick-action slots, automatically fills the remaining dock slot on 3-function
 * vehicles so all 4 bottom capsules are evenly populated, routes taps directly to
 * {@code triggerRearRefresh()} without armed/lockscreen/double-tap friction, and preserves the
 * 26-action cross-device {@link CarAction} wire contract.
 */
public final class XiaomiRearRefreshSlotTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) return f;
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
                        if ("edit".equals(name)) return editor;
                        if ("contains".equals(name)) return store.containsKey((String) args[0]);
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

    private static PhoneCockpitCard.Model buildCockpitModel(
            List<PhoneCockpitCard.TileModel> tiles,
            boolean refreshEnabled,
            boolean armed,
            VehicleType vehicleType) {
        return new PhoneCockpitCard.Model(
                true,
                "测试座驾",
                "已驻车",
                PhoneCockpitCard.StatusTone.NORMAL,
                "420",
                "km",
                "续航",
                true,
                WearDialConfig.CarMode.AUTO,
                1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "12/31 15:20",
                refreshEnabled,
                false,
                armed,
                tiles,
                vehicleType,
                Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(),
                "");
    }

    @Test
    public void threeFunctionVehicleFillsFourthDockSlotWithRefreshAndSupportsCustomPlacement() {
        // Guard the 26-action five-end wire contract
        assertEquals(26, CarAction.values().length);
        assertNull(CarAction.fromId("refresh"));

        List<PhoneCockpitCard.TileModel> threeTiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "解锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "", true, false, false, ""));
        PhoneCockpitCard.Model threeFuncModel = buildCockpitModel(threeTiles, true, true, VehicleType.CAR);

        // Default resolution on a 3-function vehicle fills all 4 bottom capsules by appending Refresh at slot 4
        List<PhoneCockpitCard.TileModel> defaultSlots = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                BrandConfig.GALAXY,
                threeFuncModel,
                Collections.<XiaomiRearScreenModel.RearSlotOption>emptyList());
        assertEquals(4, defaultSlots.size());
        assertEquals(CarAction.LOCK, defaultSlots.get(0).slotAction());
        assertEquals(CarAction.FIND, defaultSlots.get(1).slotAction());
        assertEquals(CarAction.CLIMATE, defaultSlots.get(2).slotAction());
        assertTrue(XiaomiRearScreenModel.isRefreshTile(defaultSlots.get(3)));
        assertEquals("4 · 刷新", XiaomiRearScreenModel.formatCompactSlotPillLabel(3, defaultSlots.get(3)));

        // Persistence round-trip when user places Refresh in slot 1 ("refresh,lock,find,climate")
        SharedPreferences prefs = createInMemoryPrefs();
        List<XiaomiRearScreenModel.RearSlotOption> customOrder = Arrays.asList(
                XiaomiRearScreenModel.RearSlotOption.REFRESH,
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK),
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.FIND),
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.CLIMATE));
        XiaomiRearScreenModel.savePreferredSlotOptions(prefs, "VW_ANHUI#v1", customOrder);

        XiaomiRearScreenModel.Config loaded = XiaomiRearScreenModel.loadConfig(prefs, "VW_ANHUI#v1");
        assertEquals(customOrder, loaded.preferredSlotOptions());
        assertEquals(
                Arrays.asList(CarAction.LOCK, CarAction.FIND, CarAction.CLIMATE),
                loaded.preferredSlots());

        List<PhoneCockpitCard.TileModel> customResolved = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                BrandConfig.GALAXY,
                threeFuncModel,
                loaded.preferredSlotOptions());
        assertEquals(4, customResolved.size());
        assertTrue(XiaomiRearScreenModel.isRefreshTile(customResolved.get(0)));
        assertEquals("1 · 刷新", XiaomiRearScreenModel.formatCompactSlotPillLabel(0, customResolved.get(0)));
        assertEquals(CarAction.LOCK, customResolved.get(1).slotAction());
        assertEquals(CarAction.FIND, customResolved.get(2).slotAction());
        assertEquals(CarAction.CLIMATE, customResolved.get(3).slotAction());
    }

    @Test
    public void fourPlusFunctionVehicleKeepsDefaultFourControlsWhileAllowingRefreshSelectionAndInPlaceSwap() {
        List<PhoneCockpitCard.TileModel> fiveTiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "解锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.TRUNK, CarAction.TRUNK, "后备箱", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.WINDOW_VENT, CarAction.WINDOW_VENT, "车窗微开", "", true, false, false, ""));
        PhoneCockpitCard.Model fiveFuncModel = buildCockpitModel(fiveTiles, true, true, VehicleType.CAR);

        // Default resolution on >=4-function vehicle keeps 4 car controls untouched
        List<PhoneCockpitCard.TileModel> defaultFour = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                BrandConfig.GALAXY,
                fiveFuncModel,
                Collections.<XiaomiRearScreenModel.RearSlotOption>emptyList());
        assertEquals(4, defaultFour.size());
        for (int i = 0; i < 4; i++) {
            assertFalse(XiaomiRearScreenModel.isRefreshTile(defaultFour.get(i)));
        }

        // Candidate list exposes all 5 vehicle controls + Refresh at the end
        List<XiaomiRearScreenModel.RearSlotOption> candidates =
                XiaomiRearScreenModel.buildSelectableSlotOptions(VehicleType.CAR, fiveTiles);
        assertEquals(6, candidates.size());
        assertEquals(XiaomiRearScreenModel.RearSlotOption.REFRESH, candidates.get(5));
        assertEquals(
                "刷新车况",
                XiaomiRearScreenModel.resolveSlotOptionPickerLabel(
                        BrandConfig.GALAXY,
                        XiaomiRearScreenModel.RearSlotOption.REFRESH,
                        Collections.<CarAction, BrandAdapter.Control>emptyMap()));

        // Picking Refresh for slot index 2 replaces TRUNK/CLIMATE cleanly at index 2
        List<XiaomiRearScreenModel.RearSlotOption> afterPickRefreshAt2 =
                XiaomiRearScreenModel.assignSlotAtIndex(
                        defaultFour,
                        2,
                        XiaomiRearScreenModel.RearSlotOption.REFRESH,
                        candidates);
        assertEquals(4, afterPickRefreshAt2.size());
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK), afterPickRefreshAt2.get(0));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.FIND), afterPickRefreshAt2.get(1));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.REFRESH, afterPickRefreshAt2.get(2));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.TRUNK), afterPickRefreshAt2.get(3));

        // Swapping an earlier action (LOCK at index 0) into a later slot (index 3) swaps in-place
        List<PhoneCockpitCard.TileModel> resolvedWithRefreshAt2 =
                XiaomiRearScreenModel.resolveDisplaySlotOptions(BrandConfig.GALAXY, fiveFuncModel, afterPickRefreshAt2);
        List<XiaomiRearScreenModel.RearSlotOption> swapped0To3 =
                XiaomiRearScreenModel.assignSlotAtIndex(
                        resolvedWithRefreshAt2,
                        3,
                        XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK),
                        candidates);
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.TRUNK), swapped0To3.get(0));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.FIND), swapped0To3.get(1));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.REFRESH, swapped0To3.get(2));
        assertEquals(XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK), swapped0To3.get(3));
    }

    @Test
    public void refreshTileStaysReadyWhenDisarmedDimsWhenBusyAndFormatsLabelsCleanly() {
        PhoneCockpitCard.TileModel readyRefresh = XiaomiRearScreenModel.createRefreshTile(true);
        PhoneCockpitCard.TileModel busyRefresh = XiaomiRearScreenModel.createRefreshTile(false);
        PhoneCockpitCard.TileModel lockTile = new PhoneCockpitCard.TileModel(
                CarAction.LOCK, CarAction.LOCK, "车锁", "已上锁", true, false, false, "");

        // When disarmed (armed = false), car control tiles dim to DISABLED, whereas read-only Refresh stays READY_IDLE
        assertEquals(
                XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(lockTile, false, false));
        assertEquals(
                XiaomiRearScreenModel.SlotVisualState.READY_IDLE,
                XiaomiRearScreenModel.resolveSlotVisualState(readyRefresh, false, false));
        assertEquals(
                XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(busyRefresh, true, false));

        assertEquals("刷新", XiaomiRearScreenModel.formatSlotButtonText(readyRefresh, false));
        assertEquals("刷新", XiaomiRearScreenModel.formatSlotAssignmentTitle(readyRefresh));
        assertEquals("2 · 刷新", XiaomiRearScreenModel.formatCompactSlotPillLabel(1, readyRefresh));
        assertEquals("refresh", XiaomiRearScreenModel.slotSignatureId(readyRefresh));
        assertEquals("刷新", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(readyRefresh, false, false));
        assertEquals("刷新", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(readyRefresh, true, true));
    }

    @Test
    public void controllerStageAndStudioWireRefreshSlotWithoutNullActionCrash() throws Exception {
        String ctrlSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java").toPath()),
                StandardCharsets.UTF_8);
        int refreshCheckIdx = ctrlSrc.indexOf("XiaomiRearScreenModel.isRefreshTile(preResolved.get(slotIndex))");
        int armedGateIdx = ctrlSrc.indexOf("if (!app.isArmed())");
        assertTrue("triggerRearSlot must route refresh tile before !app.isArmed() gate",
                refreshCheckIdx > 0 && armedGateIdx > refreshCheckIdx);
        assertTrue("renderSlotIconBitmap must render R.drawable.ic_rear_refresh for refresh tiles",
                ctrlSrc.contains("fallbackRes = R.drawable.ic_rear_refresh;"));

        String stageSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue(stageSrc.contains("ctrl.selectableSlotOptionsForCurrentVehicle()"));
        assertTrue(stageSrc.contains("XiaomiRearScreenModel.assignSlotAtIndex("));

        String studioSrc = new String(
                Files.readAllBytes(resolveProjectFile(
                        "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java").toPath()),
                StandardCharsets.UTF_8);
        assertNotNull(studioSrc);
        assertTrue(studioSrc.contains("ctrl.selectableSlotOptionsForCurrentVehicle()"));
        assertTrue(studioSrc.contains("rearCtrl.applyStudioBatchSettings("));
    }
}
