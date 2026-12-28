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
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite for single-vehicle official-App car rename auto-healing
 * and actionable wearable anti-crossover prompts.
 */
public final class SingleVehicleRenameAnchorAndWearNoticeTest {

    @Test
    public void singleVehicleRenameWithMatchingCarArtworkAutoHealsModelTextWithoutFalseFreeze() {
        SharedPreferences prefs = createJava8InMemoryPrefs();
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long t0 = 1_735_500_000_000L;

        VehicleProfile car = store.createVehicle(BrandConfig.GALAXY, "我的座驾", 101, true, t0);
        store.recalibrateIdentityAnchor(
                car.vehicleId(),
                VehicleIdentityAnchor.capture("我的αT5", "px_arcfox_t5_white", false),
                t0 + 10L);

        // 1. Owner renames car in official App ("我的αT5" -> "大白狐"), while car artwork px_ remains identical
        VehicleIdentityAnchor.Evaluation afterRename = store.evaluateActiveAntiCrossover(
                store.getVehicle(car.vehicleId()),
                BrandConfig.GALAXY,
                "大白狐",
                "px_arcfox_t5_white",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, afterRename.verdict());
        assertTrue(afterRename.allowCacheWrite());
        assertTrue(afterRename.allowRemoteControl());
        assertEquals("", afterRename.userPrompt());
        assertEquals("", afterRename.wearPrompt("极狐"));

        // Stored anchor auto-heals modelText to the new official-App car name immediately
        VehicleProfile healedAfterRename = store.getVehicle(car.vehicleId());
        assertNotNull(healedAfterRename);
        assertEquals("大白狐", healedAfterRename.identityAnchor().modelText());
        assertEquals("px_arcfox_t5_white", healedAfterRename.identityAnchor().pixelFingerprint());

        // 2. Rename with compatible car-state artwork hash (e.g. door open / charging render in compatibleSet) also heals
        Set<String> compatSet = new HashSet<String>(Arrays.asList("px_arcfox_t5_white", "px_arcfox_t5_charging"));
        VehicleIdentityAnchor.Evaluation renameDuringCharge = store.evaluateActiveAntiCrossover(
                store.getVehicle(car.vehicleId()),
                BrandConfig.GALAXY,
                "极狐阿尔法T5",
                "px_arcfox_t5_charging",
                compatSet,
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, renameDuringCharge.verdict());
        assertEquals("极狐阿尔法T5", store.getVehicle(car.vehicleId()).identityAnchor().modelText());
        assertEquals("px_arcfox_t5_charging", store.getVehicle(car.vehicleId()).identityAnchor().pixelFingerprint());

        // 3. Subsequent official App 3D artwork upgrade with the healed car name also auto-heals smoothly
        VehicleIdentityAnchor.Evaluation artworkUpgrade = store.evaluateActiveAntiCrossover(
                store.getVehicle(car.vehicleId()),
                BrandConfig.GALAXY,
                "极狐阿尔法T5",
                "px_arcfox_t5_v2_render",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.ALLOW, artworkUpgrade.verdict());
        assertEquals("px_arcfox_t5_v2_render", store.getVehicle(car.vehicleId()).identityAnchor().pixelFingerprint());
    }

    @Test
    public void realOfficialAppVehicleSwitchOrMultiCarMismatchStillCircuitBreaks() {
        SharedPreferences prefs = createJava8InMemoryPrefs();
        VehicleProfileStore store = new VehicleProfileStore(prefs);
        long t0 = 1_735_510_000_000L;

        VehicleProfile car1 = store.createVehicle(BrandConfig.GALAXY, "我的座驾", 101, true, t0);
        store.recalibrateIdentityAnchor(
                car1.vehicleId(),
                VehicleIdentityAnchor.capture("我的αT5", "px_arcfox_t5", false),
                t0 + 10L);

        // 1. Single-car garage where BOTH modelText AND px_ differ (switched to 2nd car in official App) -> FREEZE!
        VehicleIdentityAnchor.Evaluation differentCarInOfficialApp = store.evaluateActiveAntiCrossover(
                store.getVehicle(car1.vehicleId()),
                BrandConfig.GALAXY,
                "考拉S",
                "px_arcfox_kaola",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, differentCarInOfficialApp.verdict());
        assertFalse(differentCarInOfficialApp.allowCacheWrite());
        assertFalse(differentCarInOfficialApp.allowRemoteControl());
        assertEquals("我的αT5", store.getVehicle(car1.vehicleId()).identityAnchor().modelText());

        // 2. Single-car garage on a text-only widget without px_ car image -> modelText change still freezes safely
        store.recalibrateIdentityAnchor(
                car1.vehicleId(),
                VehicleIdentityAnchor.capture("文本车A", "", false),
                t0 + 20L);
        VehicleIdentityAnchor.Evaluation textOnlyMismatch = store.evaluateActiveAntiCrossover(
                store.getVehicle(car1.vehicleId()),
                BrandConfig.GALAXY,
                "文本车B",
                "",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, textOnlyMismatch.verdict());

        // 3. Multi-vehicle garage (>= 2 vehicles): distinct modelText with identical px_ still freezes
        store.recalibrateIdentityAnchor(
                car1.vehicleId(),
                VehicleIdentityAnchor.capture("极狐1号", "px_same_color", false),
                t0 + 30L);
        store.createVehicle(BrandConfig.LYNKCO, "领克08", 202, false, t0 + 40L);
        VehicleIdentityAnchor.Evaluation multiGarageSamePxDifferentName = store.evaluateActiveAntiCrossover(
                store.getVehicle(car1.vehicleId()),
                BrandConfig.GALAXY,
                "极狐2号",
                "px_same_color",
                Collections.<String>emptySet(),
                false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, multiGarageSamePxDifferentName.verdict());
    }

    @Test
    public void wearablePromptSeparatesPhoneActionableGuidanceFromPhoneClickableBanner() throws Exception {
        VehicleIdentityAnchor anchor = VehicleIdentityAnchor.capture("我的αT5", "px_t5", false);
        VehicleIdentityAnchor.Evaluation tier2 = anchor.evaluate(
                2, false, "我的αS5", "px_s5", Collections.<String>emptySet(), false, false, "极狐", false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE, tier2.verdict());
        assertEquals("极狐当前停留在另一辆车，点击前往切换", tier2.userPrompt());
        assertEquals("极狐已切车或改车名，请在手机口袋车控确认", tier2.wearPrompt("极狐"));
        assertEquals("官方 App已切车或改车名，请在手机口袋车控确认", tier2.wearPrompt("  "));

        VehicleIdentityAnchor.Evaluation tier3 = anchor.evaluate(
                2, true, "我的αT5", "px_t5", Collections.<String>emptySet(), false, false, "极狐", false);
        assertEquals(VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION, tier3.verdict());
        assertEquals("确认已在极狐切换至该车 / 一键打开极狐", tier3.userPrompt());
        assertEquals("请在手机确认极狐已切至当前车", tier3.wearPrompt("极狐"));

        // Static source guard for ActionRouter wear notice routing & VehicleGarageController recalibration copy
        String routerSrc = readSource("ActionRouter.java");
        assertTrue(routerSrc.contains("requireWearService\n                ? antiCrossover.wearPrompt(app.brand.appName)\n                : antiCrossover.userPrompt()"));
        assertTrue(routerSrc.contains("authorized.entry() == LegacyEntry.WEAR\n                    ? antiCrossover.wearPrompt(app.brand.appName)\n                    : antiCrossover.userPrompt()"));

        String garageSrc = readSource("VehicleGarageController.java");
        assertTrue(garageSrc.contains("修改了本车名称或涂装，请点「本车已换涂装/改名」重新校准"));
    }

    private static String readSource(String fileName) throws Exception {
        String[] candidates = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("Source file not found: " + fileName);
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences createJava8InMemoryPrefs() {
        final Map<String, Object> data = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    private final Map<String, Object> staged = new HashMap<String, Object>();
                    private boolean clearAll;

                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("putString".equals(name) || "putInt".equals(name)
                                || "putLong".equals(name) || "putFloat".equals(name)
                                || "putBoolean".equals(name) || "putStringSet".equals(name)) {
                            staged.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name)) {
                            staged.put((String) args[0], null);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            clearAll = true;
                            return proxy;
                        }
                        if ("apply".equals(name) || "commit".equals(name)) {
                            if (clearAll) {
                                data.clear();
                                clearAll = false;
                            }
                            for (Map.Entry<String, Object> e : staged.entrySet()) {
                                if (e.getValue() == null) {
                                    data.remove(e.getKey());
                                } else {
                                    data.put(e.getKey(), e.getValue());
                                }
                            }
                            staged.clear();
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
                        if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                        if ("contains".equals(name)) return Boolean.valueOf(data.containsKey(args[0]));
                        if ("getString".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof String ? (String) v : (String) args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Integer ? (Integer) v : (Integer) args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Long ? (Long) v : (Long) args[1];
                        }
                        if ("getBoolean".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Boolean ? (Boolean) v : (Boolean) args[1];
                        }
                        if ("getStringSet".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Set ? (Set<?>) v : (Set<?>) args[1];
                        }
                        return null;
                    }
                });
    }
}
