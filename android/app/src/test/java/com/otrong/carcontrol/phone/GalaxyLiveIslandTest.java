package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.Assert.*;
import static com.otrong.carcontrol.phone.GalaxyProximityPolicy.Band.*;

public final class GalaxyLiveIslandTest {
    @Test public void clampsSmoothedSignal() {
        assertEquals(0, GalaxyLiveIsland.percent(-120));
        assertEquals(0, GalaxyLiveIsland.percent(-100));
        assertEquals(50, GalaxyLiveIsland.percent(-83));
        assertEquals(100, GalaxyLiveIsland.percent(-66));
        assertEquals(100, GalaxyLiveIsland.percent(-45));
    }

    @Test public void formatsDynamicBrandLiveIslandTitles() {
        assertEquals("比亚迪蓝牙钥匙 · 已靠近", GalaxyLiveIsland.formatTitle("比亚迪", "通用", "已靠近"));
        assertEquals("极狐蓝牙钥匙 · 缓冲区", GalaxyLiveIsland.formatTitle("极狐", "通用", "缓冲区"));
        assertEquals("领克蓝牙钥匙 · 洗车模式", GalaxyLiveIsland.formatTitle("领克", "领克", "洗车模式"));
        assertEquals("银河蓝牙钥匙 · 已连接", GalaxyLiveIsland.formatTitle("", "银河", "已连接"));
        assertEquals("通用蓝牙钥匙 · 远场", GalaxyLiveIsland.formatTitle(" ", "", "远场"));
    }

    @Test public void refreshesWithoutRepeatedPosts() {
        var near = new GalaxyLiveIsland.Display(NEAR, 75, "", true, 12);
        assertFalse(near.needsUpdate(near, 5500));
        assertTrue(near.needsUpdate(near, 60000));
        assertTrue(new GalaxyLiveIsland.Display(MIDDLE, 75, "", false, 12).needsUpdate(near, 10));
        assertTrue(new GalaxyLiveIsland.Display(NEAR, 75, "已转交", false, 12).needsUpdate(near, 10));
        assertTrue(new GalaxyLiveIsland.Display(NEAR, 75, "", false, 12).needsUpdate(near, 10));
        assertFalse(new GalaxyLiveIsland.Display(NEAR, 85, "", true, 12).needsUpdate(near, 500));
    }

    @Test public void switchingVehiclesInvalidatesBothActions() {
        var controls = new GalaxyLiveIsland.Controls();
        String original = controls.sync(1, true);
        String next = controls.sync(2, true);
        assertNotEquals(original, next);
        assertNull(controls.consume(2, original, "unlock"));
        assertNull(controls.consume(1, original, "lock"));
        controls.sync(0, false);
        assertNull(controls.consume(2, next, "lock"));
    }

    @Test public void rejectsWrongSessionUnknownDirectionDuplicatesAndRevokedButtons() {
        var controls = new GalaxyLiveIsland.Controls();
        String first = controls.sync(1, true);
        assertEquals(first, controls.sync(1, true));
        assertNull(controls.consume(2, first, "unlock"));
        assertNull(controls.consume(1, first, "open"));
        assertNull(controls.consume(1, first, null));
        assertEquals(ControlDirection.LOCK, controls.consume(1, first, "lock"));
        assertNull(controls.consume(1, first, "unlock"));
        String second = controls.sync(1, true);
        assertNull(controls.sync(1, false));
        assertNull(controls.consume(1, second, "unlock"));
        String third = controls.sync(2, true);
        assertNull(controls.consume(2, first, "lock"));
        assertEquals(ControlDirection.UNLOCK, controls.consume(2, third, "unlock"));
    }

    @Test public void quickNoticeKeepsRangingWindowActiveWhenAutoActionsOffOrOutOfSchedule() {
        var prefs = new InMemoryTestPrefs();
        GalaxyUnlockProfiles profiles = new GalaxyUnlockProfiles(prefs.asSharedPreferences());
        profiles.setDefaults(new GalaxyUnlockProfiles.Actions(false, -70, false, -84, false, false, false));
        profiles.save(new GalaxyUnlockProfiles.Profile(
                "morning", "早高峰",
                new GalaxyUnlockProfiles.Point(31.2, 121.4, 30.0),
                new GalaxyUnlockProfiles.Actions(true, -70, false, -84, false, false, false),
                List.of(new GalaxyUnlockProfiles.Period(GalaxyUnlockProfiles.EVERY_DAY, 8 * 60, 9 * 60)),
                "", true));

        ZonedDateTime night = ZonedDateTime.of(2026, 12, 21, 22, 0, 0, 0, ZoneId.of("Asia/Shanghai"));
        KeyRangingWindow window = new KeyRangingWindow();

        // Both unlock & lock disabled, quickNotice disabled -> PAUSED
        window.update(night, false, false, false, profiles);
        assertEquals(KeyRangingWindow.Phase.PAUSED, window.phase());

        // Both unlock & lock disabled, quickNotice enabled -> ACTIVE
        window.update(night, false, false, true, profiles);
        assertEquals(KeyRangingWindow.Phase.ACTIVE, window.phase());
        assertNull(window.wake());

        // Scheduled unlock outside window, lock disabled, quickNotice enabled -> ACTIVE
        window.update(night, true, false, true, profiles);
        assertEquals(KeyRangingWindow.Phase.ACTIVE, window.phase());
    }

    @Test public void displayFormatsQuickNoticeOnlySignalAndDistanceStatus() {
        CarProximityEngine engine = new CarProximityEngine();
        engine.syncSettings(1L, 0L);
        assertTrue(engine.recordSample(
                new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -64, 1_000L, 1_000L, "BEACON"),
                false, false, () -> null));

        var signal = BluetoothKeyDisplay.signal(engine, 1_200L, false, false, false, NEAR);
        assertNotNull(signal);
        assertEquals(NEAR, signal.band());
        assertTrue(signal.label().contains("-64 dBm"));
        assertTrue(signal.label().contains(NEAR.label));
        assertEquals("近距离车锁通知 · 正在监测距离",
                BluetoothKeyDisplay.distanceStatus(engine, 1_200L, false, false));
    }

    private static final class InMemoryTestPrefs {
        private final java.util.Map<String, Object> map = new java.util.HashMap<>();

        android.content.SharedPreferences asSharedPreferences() {
            return (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                    InMemoryTestPrefs.class.getClassLoader(),
                    new Class<?>[]{android.content.SharedPreferences.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "contains" -> map.containsKey(args[0]);
                        case "getAll" -> java.util.Map.copyOf(map);
                        case "getString" -> map.get(args[0]) instanceof String s ? s : args[1];
                        case "getBoolean" -> map.get(args[0]) instanceof Boolean b ? b : args[1];
                        case "getInt" -> map.get(args[0]) instanceof Integer i ? i : args[1];
                        case "getLong" -> map.get(args[0]) instanceof Long l ? l : args[1];
                        case "edit" -> editor();
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        private android.content.SharedPreferences.Editor editor() {
            java.util.Map<String, Object> staged = new java.util.HashMap<>();
            boolean[] clear = {false};
            return (android.content.SharedPreferences.Editor) java.lang.reflect.Proxy.newProxyInstance(
                    InMemoryTestPrefs.class.getClassLoader(),
                    new Class<?>[]{android.content.SharedPreferences.Editor.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "putString", "putBoolean", "putInt", "putLong" -> {
                            staged.put((String) args[0], args[1]);
                            yield proxy;
                        }
                        case "remove" -> {
                            staged.put((String) args[0], null);
                            yield proxy;
                        }
                        case "clear" -> {
                            clear[0] = true;
                            staged.clear();
                            yield proxy;
                        }
                        case "apply", "commit" -> {
                            if (clear[0]) map.clear();
                            staged.forEach((k, v) -> {
                                if (v == null) map.remove(k);
                                else map.put(k, v);
                            });
                            yield Boolean.TRUE;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
