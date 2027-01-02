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
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests verifying Xiaomi 17 Pro / 18 Pro rear-screen multi-vehicle switching
 * (Scheme B: single-car zero-noise guard, 2-car 1-tap instant switch, 3+ car carrier-adaptive
 * in-place picker, optional virtual {@code switch_vehicle} dock slot, 600ms post-switch mistouch
 * lock, Tier-3 twin rear-screen double-tap confirmation, and optional auto-collapse after verified
 * execution in swipe-up mode).
 */
public final class XiaomiRearMultiVehicleSwitchTest {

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

    private static String readUtf8(String relativeFromModule) throws Exception {
        File file = resolveProjectFile(relativeFromModule);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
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

    private static VehicleProfile buildVehicle(
            String vehicleId,
            String brandId,
            VehicleType type,
            String displayName,
            boolean wearVisible) {
        return new VehicleProfile(
                vehicleId,
                brandId,
                type,
                displayName,
                101,
                true,
                "sig",
                0,
                "",
                VehicleIdentityAnchor.EMPTY,
                false,
                false,
                wearVisible,
                1000L,
                2000L);
    }

    private static PhoneCockpitCard.Model buildCockpitModel(
            String title,
            boolean showTitle,
            List<PhoneCockpitCard.TileModel> tiles,
            boolean armed,
            boolean readOnly,
            VehicleType type) {
        return new PhoneCockpitCard.Model(
                showTitle,
                title,
                "已上锁",
                PhoneCockpitCard.StatusTone.NORMAL,
                "480",
                "km",
                "续航",
                true,
                WearDialConfig.CarMode.AUTO,
                1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "01/01 10:20",
                true,
                readOnly,
                armed,
                tiles,
                type,
                Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(),
                "");
    }

    @Test
    public void singleVehiclePreservesZeroNoiseAndWireContract() {
        assertEquals(26, CarAction.values().length);
        assertNull(CarAction.fromId("switch_vehicle"));

        List<PhoneCockpitCard.TileModel> fourTiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "车锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.CLIMATE, CarAction.CLIMATE, "空调", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.TRUNK, CarAction.TRUNK, "尾门", "", true, false, false, ""));
        PhoneCockpitCard.Model singleModel = buildCockpitModel(
                "银河E5", true, fourTiles, true, false, VehicleType.CAR);

        VehicleProfile v1 = buildVehicle("veh_1", "GALAXY", VehicleType.CAR, "银河E5", true);
        VehicleProfile v2Hidden = buildVehicle("veh_2", "BYD", VehicleType.CAR, "汉EV", false);

        // Single car or 2nd car hidden from quick-switch => < 2 switchable vehicles => zero arrows, zero switch option
        assertEquals(1, XiaomiRearScreenModel.countSwitchableVehicles(
                Collections.singletonList(v1), "veh_1"));
        assertEquals(1, XiaomiRearScreenModel.countSwitchableVehicles(
                Arrays.asList(v1, v2Hidden), "veh_1"));
        assertTrue(XiaomiRearScreenModel.resolveSwitchableVehicles(
                Arrays.asList(v1, v2Hidden), "veh_1", "银河E5", VehicleStatus.EMPTY, null, null, null).isEmpty());
        assertEquals("银河E5", XiaomiRearScreenModel.formatRearSwitchableTitle(singleModel, 1, false));

        List<XiaomiRearScreenModel.RearSlotOption> singleCandidates =
                XiaomiRearScreenModel.buildSelectableSlotOptions(VehicleType.CAR, fourTiles, false);
        assertFalse(singleCandidates.contains(XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE));

        // If user previously saved switch_vehicle and later deleted their 2nd car, single-car mode backfills cleanly
        List<XiaomiRearScreenModel.RearSlotOption> stalePrefs = Arrays.asList(
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK),
                XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE,
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.FIND),
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.CLIMATE));
        List<PhoneCockpitCard.TileModel> fallbackResolved = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                BrandConfig.GALAXY, singleModel, stalePrefs, false);
        assertEquals(4, fallbackResolved.size());
        for (PhoneCockpitCard.TileModel tile : fallbackResolved) {
            assertFalse(XiaomiRearScreenModel.isSwitchVehicleTile(tile));
        }
    }

    @Test
    public void twoCarDirectSwitchAndVirtualSwitchDockSlotWorkEvenWhenDisarmed() {
        List<PhoneCockpitCard.TileModel> threeTiles = Arrays.asList(
                new PhoneCockpitCard.TileModel(CarAction.LOCK, CarAction.LOCK, "车锁", "已上锁", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.FIND, CarAction.FIND, "寻车", "", true, false, false, ""),
                new PhoneCockpitCard.TileModel(CarAction.TRUNK, CarAction.TRUNK, "座桶", "", true, false, false, ""));
        PhoneCockpitCard.Model model = buildCockpitModel(
                "银河E5", true, threeTiles, false, false, VehicleType.CAR);

        VehicleProfile carA = buildVehicle("veh_a", "GALAXY", VehicleType.CAR, "银河E5", true);
        VehicleProfile scooterB = buildVehicle("veh_b", "NIU", VehicleType.TWO_WHEEL, "小牛NQi", true);
        final Map<String, VehicleStatus> cache = new HashMap<String, VehicleStatus>();
        cache.put("veh_a", new VehicleStatus(Integer.valueOf(480), null, Integer.valueOf(480),
                Integer.valueOf(86), null, "已驻车", 1000L, "10:00"));
        cache.put("veh_b", new VehicleStatus(Integer.valueOf(72), null, Integer.valueOf(72),
                Integer.valueOf(91), null, "已锁车", 1000L, "09:50"));

        List<XiaomiRearScreenModel.RearSwitchableVehicle> twoCars =
                XiaomiRearScreenModel.resolveSwitchableVehicles(
                        Arrays.asList(carA, scooterB),
                        "veh_a",
                        "银河E5",
                        cache.get("veh_a"),
                        null,
                        new Function<String, VehicleStatus>() {
                            @Override
                            public VehicleStatus apply(String id) {
                                VehicleStatus st = cache.get(id);
                                return st == null ? VehicleStatus.EMPTY : st;
                            }
                        },
                        null);
        assertEquals(2, twoCars.size());
        assertEquals("银河E5 ⇄", XiaomiRearScreenModel.formatRearSwitchableTitle(model, 2, false));
        assertEquals("银河E5", XiaomiRearScreenModel.stripInteractiveTitleIndicator("银河E5 ⇄"));
        assertEquals("▴ 银河E5 · 上滑控车", XiaomiRearEnhancementPolicy.formatSwipeHandleSummary("银河E5 ⇄", "--"));

        XiaomiRearScreenModel.RearSwitchableVehicle target =
                XiaomiRearScreenModel.resolveNextDirectSwitchTarget(twoCars);
        assertNotNull(target);
        assertEquals("veh_b", target.vehicleId());
        assertTrue(target.isTwoWheel());
        assertEquals("72 km", target.compactMetric());

        // Selectable options in multi-car garage expose RearSlotOption.SWITCH_VEHICLE
        List<XiaomiRearScreenModel.RearSlotOption> multiCandidates =
                XiaomiRearScreenModel.buildSelectableSlotOptions(VehicleType.CAR, threeTiles, true);
        assertTrue(multiCandidates.contains(XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE));
        assertEquals(
                "切换车辆",
                XiaomiRearScreenModel.resolveSlotOptionPickerLabel(
                        BrandConfig.GALAXY,
                        XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE,
                        Collections.<CarAction, BrandAdapter.Control>emptyMap()));

        // Persistence round-trip & disarmed readiness for switch_vehicle slot
        SharedPreferences prefs = createInMemoryPrefs();
        List<XiaomiRearScreenModel.RearSlotOption> custom = Arrays.asList(
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.LOCK),
                XiaomiRearScreenModel.RearSlotOption.SWITCH_VEHICLE,
                XiaomiRearScreenModel.RearSlotOption.ofAction(CarAction.FIND),
                XiaomiRearScreenModel.RearSlotOption.REFRESH);
        XiaomiRearScreenModel.savePreferredSlotOptions(prefs, "GALAXY#veh_a", custom);
        XiaomiRearScreenModel.Config loaded = XiaomiRearScreenModel.loadConfig(prefs, "GALAXY#veh_a");
        assertEquals(custom, loaded.preferredSlotOptions());
        assertEquals(Arrays.asList(CarAction.LOCK, CarAction.FIND), loaded.preferredSlots());

        List<PhoneCockpitCard.TileModel> resolved = XiaomiRearScreenModel.resolveDisplaySlotOptions(
                BrandConfig.GALAXY, model, loaded.preferredSlotOptions(), true);
        assertEquals(4, resolved.size());
        PhoneCockpitCard.TileModel switchTile = resolved.get(1);
        assertTrue(XiaomiRearScreenModel.isSwitchVehicleTile(switchTile));
        assertEquals("switch_vehicle", XiaomiRearScreenModel.slotSignatureId(switchTile));
        assertEquals("切车", XiaomiRearScreenModel.formatSlotButtonText(switchTile, false));
        assertEquals("2 · 切车", XiaomiRearScreenModel.formatCompactSlotPillLabel(1, switchTile));
        assertEquals("切车", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(switchTile, false, false));
        assertEquals("切车", XiaomiRearEnhancementPolicy.formatMicroSlotLabel(switchTile, true, true));

        // When disarmed (armed = false), LOCK dims to DISABLED while SWITCH_VEHICLE stays READY_IDLE
        assertEquals(
                XiaomiRearScreenModel.SlotVisualState.DISABLED,
                XiaomiRearScreenModel.resolveSlotVisualState(resolved.get(0), false, false));
        assertEquals(
                XiaomiRearScreenModel.SlotVisualState.READY_IDLE,
                XiaomiRearScreenModel.resolveSlotVisualState(switchTile, false, false));
    }

    @Test
    public void threePlusCarNativeInlinePickerDisambiguatesNamesRotatesTargetsAndStaysUnderBitmapCap() {
        VehicleProfile v1 = buildVehicle("veh_1", "GALAXY", VehicleType.CAR, "吉利银河E5", true);
        VehicleProfile v2 = buildVehicle("veh_2", "GALAXY", VehicleType.CAR, "吉利银河L7", true);
        VehicleProfile v3 = buildVehicle("veh_3", "NIU", VehicleType.TWO_WHEEL, "小牛UQi", true);

        List<XiaomiRearScreenModel.RearSwitchableVehicle> threeFleet =
                XiaomiRearScreenModel.resolveSwitchableVehicles(
                        Arrays.asList(v1, v2, v3), "veh_1", "吉利银河E5", VehicleStatus.EMPTY, null, null, null);
        assertEquals(3, threeFleet.size());
        // Shared brand prefix "吉利银河" must preserve distinguishing suffixes E5 vs L7
        assertFalse(threeFleet.get(0).compactSlotName().equals(threeFleet.get(1).compactSlotName()));
        assertTrue(threeFleet.get(0).compactSlotName().endsWith("E5"));
        assertTrue(threeFleet.get(1).compactSlotName().endsWith("L7"));

        // 3-car garage fills all 4 bottom capsules with [v1(ACTIVE), v2, v3, CANCEL]
        List<XiaomiRearScreenModel.NativePickerSlot> threeSlots =
                XiaomiRearScreenModel.selectNativePickerCandidates(threeFleet);
        assertEquals(4, threeSlots.size());
        assertEquals(XiaomiRearScreenModel.SlotVisualState.ACTIVE, threeSlots.get(0).visualState());
        assertEquals(XiaomiRearScreenModel.SlotVisualState.READY_IDLE, threeSlots.get(1).visualState());
        assertEquals(XiaomiRearScreenModel.SlotVisualState.READY_IDLE, threeSlots.get(2).visualState());
        assertTrue(threeSlots.get(3).cancelSlot());
        assertEquals("取消", threeSlots.get(3).label());

        // 5-car garage prioritizes all 4 non-active target vehicles so every target car is 1-tap reachable
        VehicleProfile v4 = buildVehicle("veh_4", "BYD", VehicleType.CAR, "比亚迪汉EV", true);
        VehicleProfile v5 = buildVehicle("veh_5", "BYD", VehicleType.CAR, "比亚迪唐DM", true);
        List<XiaomiRearScreenModel.RearSwitchableVehicle> fiveFleet =
                XiaomiRearScreenModel.resolveSwitchableVehicles(
                        Arrays.asList(v1, v2, v3, v4, v5), "veh_2", "吉利银河L7", VehicleStatus.EMPTY, null, null, null);
        List<XiaomiRearScreenModel.NativePickerSlot> fiveSlots =
                XiaomiRearScreenModel.selectNativePickerCandidates(fiveFleet);
        assertEquals(4, fiveSlots.size());
        assertEquals("veh_3", fiveSlots.get(0).vehicle().vehicleId());
        assertEquals("veh_4", fiveSlots.get(1).vehicle().vehicleId());
        assertEquals("veh_5", fiveSlots.get(2).vehicle().vehicleId());
        assertEquals("veh_1", fiveSlots.get(3).vehicle().vehicleId());

        // InlineVehiclePickerGate enforces 4,500ms TTL and invalidates on scope switch
        XiaomiRearScreenModel.InlineVehiclePickerGate gate = new XiaomiRearScreenModel.InlineVehiclePickerGate();
        assertFalse(gate.isActive("GALAXY#veh_1", 1_000L));
        gate.open("GALAXY#veh_1", threeSlots, 1_000L);
        assertTrue(gate.isActive("GALAXY#veh_1", 5_499L));
        assertEquals("选择座驾 ✕", XiaomiRearScreenModel.formatRearSwitchableTitle(null, 3, true));
        assertFalse("Picker must expire cleanly at 4,500ms", gate.isActive("GALAXY#veh_1", 5_500L));

        gate.open("GALAXY#veh_1", threeSlots, 6_000L);
        assertFalse("Scope switch must automatically clear stale picker", gate.isActive("NIU#veh_3", 6_100L));

        // RemoteViews total bitmap bytes with 4 picker icons remain strictly < 500 KB
        int totalPickerBytes = XiaomiRearScreenModel.estimateSingleRvBitmapBytes(
                XiaomiRearScreenModel.CAR_THUMB_MAX_W_PX,
                XiaomiRearScreenModel.CAR_THUMB_MAX_H_PX,
                true,
                XiaomiRearScreenModel.MAX_NATIVE_PICKER_SLOTS,
                true);
        assertTrue("Inline picker RemoteViews bitmaps (" + totalPickerBytes + " B) must stay < 500 KB",
                totalPickerBytes < XiaomiRearScreenModel.MAX_SINGLE_RV_BITMAP_BYTES);
    }

    @Test
    public void postSwitchControlGuardTwinConfirmGateAndAutoCollapsePolicyRespectSafetyRules() {
        // 600ms post-switch mistouch guard
        assertFalse(XiaomiRearScreenModel.isWithinPostSwitchControlGuard(-1L, 500L));
        assertTrue(XiaomiRearScreenModel.isWithinPostSwitchControlGuard(1_000L, 1_000L));
        assertTrue(XiaomiRearScreenModel.isWithinPostSwitchControlGuard(1_000L, 1_599L));
        assertFalse(XiaomiRearScreenModel.isWithinPostSwitchControlGuard(1_000L, 1_600L));

        // Tier-3 same-brand twin 3.5s two-tap rear confirmation gate
        XiaomiRearScreenModel.TwinSwitchConfirmGate twinGate = new XiaomiRearScreenModel.TwinSwitchConfirmGate();
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                twinGate.onConfirmTapped("BYD#veh_4", 2_000L));
        assertTrue(twinGate.isPending("BYD#veh_4", 3_000L));
        assertFalse(twinGate.isPending("BYD#veh_5", 3_000L));
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.EXECUTE_NOW,
                twinGate.onConfirmTapped("BYD#veh_4", 5_400L));
        assertFalse(twinGate.isPending("BYD#veh_4", 5_401L));

        // Timeout expiry resets twin confirmation gate
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                twinGate.onConfirmTapped("BYD#veh_4", 10_000L));
        assertEquals(
                XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP,
                twinGate.onConfirmTapped("BYD#veh_4", 13_600L));

        // Auto-collapse after VERIFIED execution in WINDOW_OVERLAY + SWIPE_UP_HANDLE mode
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearEnhancementPolicy.EnhancementOptions def = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertFalse(def.autoCollapseAfterVerified());
        assertTrue(def.isAtDefault());

        XiaomiRearEnhancementPolicy.saveAutoCollapseAfterVerified(prefs, true);
        XiaomiRearEnhancementPolicy.EnhancementOptions enabled = XiaomiRearEnhancementPolicy.loadOptions(prefs);
        assertTrue(enabled.autoCollapseAfterVerified());
        assertFalse(enabled.isAtDefault());

        assertTrue(XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE,
                true,
                XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                false));
        assertFalse("Must not auto-collapse in EXPANDED presentation mode",
                XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                        XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED,
                        true,
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                        false));
        assertFalse("Must not auto-collapse in SYSTEM_APP_CARD mode",
                XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                        XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                        XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE,
                        true,
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                        false));
        assertFalse("Must not auto-collapse on FAILED or SENDING stage",
                XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                        XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE,
                        true,
                        XiaomiRearEnhancementPolicy.ExecutionStage.FAILED,
                        false));
        assertFalse("Must not re-trigger when already collapsed",
                XiaomiRearEnhancementPolicy.shouldScheduleAutoCollapseAfterVerified(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                        XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE,
                        true,
                        XiaomiRearEnhancementPolicy.ExecutionStage.VERIFIED,
                        true));
    }

    @Test
    public void receiverControllerAndOverlayWireMultiVehicleSwitchingInCorrectGateOrder() throws Exception {
        String receiverSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearActionReceiver.java");
        assertTrue(receiverSrc.contains("ACTION_SWITCH_VEHICLE = \"com.otrong.carcontrol.phone.XIAOMI_REAR_SWITCH_VEHICLE\""));

        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        int slotEntryIdx = ctrlSrc.indexOf("private void triggerRearSlot(int slotIndex)");
        assertTrue(slotEntryIdx > 0);
        int pickerIdx = ctrlSrc.indexOf("inlinePickerGate.activeSlots(", slotEntryIdx);
        int refreshIdx = ctrlSrc.indexOf("XiaomiRearScreenModel.isRefreshTile(preResolved.get(slotIndex))", slotEntryIdx);
        int switchSlotIdx = ctrlSrc.indexOf("XiaomiRearScreenModel.isSwitchVehicleTile(preResolved.get(slotIndex))", slotEntryIdx);
        int guardIdx = ctrlSrc.indexOf("XiaomiRearScreenModel.isWithinPostSwitchControlGuard(", slotEntryIdx);
        int armedIdx = ctrlSrc.indexOf("if (!app.isArmed())", slotEntryIdx);
        int twinIdx = ctrlSrc.indexOf("VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION", slotEntryIdx);
        assertTrue("Inline picker must intercept before refresh/switch/armed gates",
                pickerIdx > 0 && refreshIdx > pickerIdx);
        assertTrue("Switch-vehicle slot must bypass !app.isArmed() gate",
                switchSlotIdx > refreshIdx && guardIdx > switchSlotIdx && armedIdx > guardIdx);
        assertTrue("Tier-3 twin switch confirmation must be handled after armed check",
                twinIdx > armedIdx && ctrlSrc.contains("app.confirmTwinSwitchForActiveVehicle()"));
        assertTrue(ctrlSrc.contains("fallbackRes = R.drawable.ic_rear_switch_vehicle;"));

        String overlaySrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java");
        assertTrue(overlaySrc.contains("drawMicroGaragePickerDrawer("));
        assertTrue(overlaySrc.contains("scheduleAutoCollapseAfterVerified("));
        assertTrue(overlaySrc.contains("cancelPendingAutoCollapse"));
    }
}
