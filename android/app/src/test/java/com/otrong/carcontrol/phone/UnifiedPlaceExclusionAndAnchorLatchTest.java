package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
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

/**
 * Pure Java 8 unit tests and MIUIX progressive-disclosure source guards for unified place
 * exclusion zones and {@link PlaceAnchorLatch} zero-polling location latching.
 */
public final class UnifiedPlaceExclusionAndAnchorLatchTest {
    private static final GalaxyUnlockProfiles.Point HOME_CENTER =
            new GalaxyUnlockProfiles.Point(31.2304, 121.4737, 25.0);
    // ~90 metres north of HOME_CENTER
    private static final GalaxyUnlockProfiles.Point HOME_YARD =
            new GalaxyUnlockProfiles.Point(31.2312, 121.4737, 30.0);
    // ~460 metres north of HOME_CENTER (nearby supermarket outside 200m exclusion zone)
    private static final GalaxyUnlockProfiles.Point NEARBY_MARKET =
            new GalaxyUnlockProfiles.Point(31.2345, 121.4737, 30.0);
    // ~5.5 km away (office underground garage)
    private static final GalaxyUnlockProfiles.Point OFFICE_GARAGE =
            new GalaxyUnlockProfiles.Point(31.2800, 121.4737, 35.0);
    private static final LocalDateTime MONDAY_EVENING = LocalDateTime.of(2027, 1, 4, 20, 0);

    @Test
    public void fullExcludeBlocksDefaultFallbackInsideRadiusAndRestoresAtNearbyMarket() {
        InMemoryPrefs mem = new InMemoryPrefs();
        GalaxyUnlockProfiles profiles = new GalaxyUnlockProfiles(mem.asSharedPreferences());
        profiles.setDefaults(new GalaxyUnlockProfiles.Actions(true, -75, true, -85));

        GalaxyUnlockProfiles.Profile homeExclude = new GalaxyUnlockProfiles.Profile(
                "home-ex",
                "家里",
                HOME_CENTER,
                new GalaxyUnlockProfiles.Actions(true, -75, true, -85),
                Collections.<GalaxyUnlockProfiles.Period>emptyList(),
                "幸福里小区",
                true,
                GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL,
                200,
                Collections.singletonList("\"Home_5G\""));
        profiles.save(homeExclude);

        // Inside 200m home exclusion: neither unlock nor lock silently falls back to default.
        assertNull(profiles.choose(HOME_YARD, "", MONDAY_EVENING));
        assertNull(profiles.chooseLock(HOME_YARD, "", MONDAY_EVENING, null, null));
        assertNotNull(profiles.matchedExclusion(ControlDirection.UNLOCK, HOME_YARD, "", MONDAY_EVENING));
        assertNotNull(profiles.matchedExclusion(ControlDirection.LOCK, HOME_YARD, "", MONDAY_EVENING));
        assertTrue(profiles.allEnabledPlansSuppressedAtPlace(
                true, true, false, HOME_YARD, "", true, MONDAY_EVENING));
        assertEquals("已按「家里」排除暂停解闭锁",
                profiles.placeSuppressionStatus(true, true, HOME_YARD, "", MONDAY_EVENING));

        // 460m away at street supermarket (previously mis-covered by legacy 1500m radius):
        // default unlock (-75 dBm) and lock (-85 dBm) both work normally!
        GalaxyUnlockProfiles.Choice marketUnlock = profiles.choose(NEARBY_MARKET, "", MONDAY_EVENING);
        GalaxyUnlockProfiles.Choice marketLock =
                profiles.chooseLock(NEARBY_MARKET, "", MONDAY_EVENING, marketUnlock, null);
        assertNotNull(marketUnlock);
        assertTrue(marketUnlock.fallback());
        assertEquals(-75, marketUnlock.dbm());
        assertNotNull(marketLock);
        assertEquals(-85, marketLock.dbm());
        assertFalse(profiles.allEnabledPlansSuppressedAtPlace(
                true, true, false, NEARBY_MARKET, "", true, MONDAY_EVENING));
    }

    @Test
    public void excludeUnlockOnlyPreservesArrivalAutoLockThenEntersPowerSaveOnceSettled() {
        InMemoryPrefs mem = new InMemoryPrefs();
        GalaxyUnlockProfiles profiles = new GalaxyUnlockProfiles(mem.asSharedPreferences());
        profiles.setDefaults(new GalaxyUnlockProfiles.Actions(true, -74, true, -86));

        GalaxyUnlockProfiles.Profile downstairsLot = new GalaxyUnlockProfiles.Profile(
                "lot-ex",
                "一楼车位",
                HOME_CENTER,
                new GalaxyUnlockProfiles.Actions(true, -74, true, -86),
                Collections.<GalaxyUnlockProfiles.Period>emptyList(),
                "",
                true,
                GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY,
                200,
                Collections.<String>emptyList());
        profiles.save(downstairsLot);

        // Approach unlock is suppressed at home, while arrival walk-away lock remains active.
        assertNull(profiles.choose(HOME_YARD, "", MONDAY_EVENING));
        GalaxyUnlockProfiles.Choice arrivalLock =
                profiles.chooseLock(HOME_YARD, "", MONDAY_EVENING, null, null);
        assertNotNull(arrivalLock);
        assertEquals(-86, arrivalLock.dbm());

        // While walking away from the just-parked car (lock not yet settled), do NOT suspend ranging.
        assertFalse(profiles.allEnabledPlansSuppressedAtPlace(
                true, true, false, HOME_YARD, "", true, MONDAY_EVENING));

        // Once the departure lock visit has settled, stationary dwell enters low-power suppression.
        assertTrue(profiles.allEnabledPlansSuppressedAtPlace(
                true, true, true, HOME_YARD, "", true, MONDAY_EVENING));
        assertTrue(GalaxyKeyPowerSavePolicy.isPassiveStandby(true, false, true, false, true));
        assertFalse(GalaxyKeyPowerSavePolicy.isPassiveStandby(true, true, true, false, true));
    }

    @Test
    public void coarseCellFixCannotFalselyTriggerExclusionWhileLinkedWifiMatchesAtZeroGpsCost() throws Exception {
        InMemoryPrefs mem = new InMemoryPrefs();
        GalaxyUnlockProfiles profiles = new GalaxyUnlockProfiles(mem.asSharedPreferences());
        profiles.setDefaults(new GalaxyUnlockProfiles.Actions(true, -75, true, -85));

        GalaxyUnlockProfiles.Profile home = new GalaxyUnlockProfiles.Profile(
                "home",
                "家里",
                HOME_CENTER,
                new GalaxyUnlockProfiles.Actions(true, -75, true, -85),
                Collections.<GalaxyUnlockProfiles.Period>emptyList(),
                "地库",
                true,
                GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL,
                200,
                Arrays.asList("Home_WiFi", "\"Home_5G\""));
        GalaxyUnlockProfiles.Profile officeCustom = new GalaxyUnlockProfiles.Profile(
                "office",
                "公司地库",
                OFFICE_GARAGE,
                new GalaxyUnlockProfiles.Actions(true, -68, true, -82, true, false, false),
                Collections.<GalaxyUnlockProfiles.Period>emptyList(),
                "园区B2",
                true,
                GalaxyUnlockProfiles.PlaceMode.CUSTOM,
                350,
                Collections.singletonList("Corp_WiFi"));
        profiles.save(home);
        profiles.save(officeCustom);

        // 1. Coarse 1200m cell-tower fix must NOT falsely suppress lock/unlock.
        GalaxyUnlockProfiles.Point coarseFix = new GalaxyUnlockProfiles.Point(31.2305, 121.4737, 1_200.0);
        assertNotNull(profiles.choose(coarseFix, "", MONDAY_EVENING));

        // 2. Linked Wi-Fi resolves both exclusion and custom place profiles even when location == null!
        assertNull(profiles.choose(null, "Home_5G", MONDAY_EVENING));
        assertTrue(profiles.satisfiedByConnectedWifi(true, true, "Home_5G", MONDAY_EVENING));

        GalaxyUnlockProfiles.Choice officeByWifi = profiles.choose(null, "Corp_WiFi", MONDAY_EVENING);
        assertNotNull(officeByWifi);
        assertEquals("公司地库", officeByWifi.name());
        assertEquals(-68, officeByWifi.dbm());
        assertTrue(profiles.satisfiedByConnectedWifi(true, true, "Corp_WiFi", MONDAY_EVENING));

        // 3. Round-trip JSON persistence & legacy backward compatibility.
        JSONObject encodedHome = GalaxyUnlockProfiles.encode(home);
        GalaxyUnlockProfiles.Profile decodedHome = GalaxyUnlockProfiles.decode(encodedHome);
        assertEquals(GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL, decodedHome.mode());
        assertEquals(200, decodedHome.radiusMetres());
        assertEquals(Arrays.asList("Home_WiFi", "Home_5G"), decodedHome.wifiSsids());
        assertEquals("排除此地点 · 完全暂停 · 200 米 · 含 Wi-Fi",
                GalaxyUnlockProfileDialogs.profileSummaryLabel(decodedHome));

        JSONObject legacyJson = new JSONObject()
                .put("id", "legacy-1")
                .put("name", "老方案")
                .put("lat", 31.23)
                .put("lon", 121.47)
                .put("accuracy", 40.0)
                .put("dbm", -72)
                .put("unlock", true)
                .put("lock", false);
        GalaxyUnlockProfiles.Profile decodedLegacy = GalaxyUnlockProfiles.decode(legacyJson);
        assertNotNull(decodedLegacy);
        assertEquals(GalaxyUnlockProfiles.PlaceMode.CUSTOM, decodedLegacy.mode());
        assertEquals(GalaxyUnlockProfiles.LEGACY_PLACE_RADIUS_METRES, decodedLegacy.radiusMetres());
        assertTrue(decodedLegacy.wifiSsids().isEmpty());
    }

    @Test
    public void placeAnchorLatchEliminatesPollingSurvivesUndergroundEntryAndUnlatchesAtZeroPower() {
        InMemoryPrefs mem = new InMemoryPrefs();
        PlaceAnchorLatch latch = new PlaceAnchorLatch();
        long t0 = 100_000L;
        long wall0 = 1_767_300_000_000L;
        latch.bindPersistence(mem.asSharedPreferences(), "veh_main", t0, wall0);

        // Phase 1: Outdoors away from vehicle -> 0 active location requests.
        assertFalse(latch.shouldRequestSingleFix(true, false, false, false));

        // Phase 2: Driving home with car-audio connected -> captures surface anchor at ramp entrance,
        // then parks in B2 underground garage 3.5 minutes later with zero GPS sky view.
        latch.onEnvironmentTick(true, true, 0L, "", 1L, 200, t0 + 10_000L, wall0 + 10_000L);
        latch.observePassiveReading(
                HOME_YARD, t0 + 15_000L, t0 + 16_000L, wall0 + 16_000L,
                true, 0L, "", 200);
        // 3.5 minutes later in B2 underground garage: engine off, car-audio disconnects.
        long parkAt = t0 + 225_000L;
        long parkWall = wall0 + 225_000L;
        latch.onEnvironmentTick(false, true, 101L, "Home_5G", 1L, 200, parkAt, parkWall);

        // Pre-tunnel driving anchor is promoted immediately without needing an underground GPS fix!
        assertTrue(latch.isLatched());
        assertEquals(HOME_YARD, latch.latchedPoint());
        assertFalse(latch.shouldRequestSingleFix(true, false, true, false));

        // Phase 3: Overnight car sleeps (BLE stops broadcasting for 20 minutes), but phone stays on
        // the same physical Wi-Fi networkKey=101L -> latch MUST stay intact (no dawn re-polling).
        latch.onEnvironmentTick(false, false, 101L, "Home_5G", 1L, 200,
                parkAt + 20 * 60_000L, parkWall + 20 * 60_000L);
        assertTrue(latch.isLatched());

        // Phase 3b: Phone reboots overnight (within 18h window) -> persisted latch restores without FGS location!
        PlaceAnchorLatch afterReboot = new PlaceAnchorLatch();
        afterReboot.bindPersistence(mem.asSharedPreferences(), "veh_main",
                5_000L, parkWall + 6 * 3600_000L);
        assertTrue(afterReboot.isLatched());
        assertEquals(HOME_YARD.latitude(), afterReboot.latchedPoint().latitude(), 1e-6);

        // Expired persisted anchor (> 18h) is discarded cleanly.
        assertNull(PlaceAnchorLatch.decodePersisted(
                PlaceAnchorLatch.encodePersisted(new PlaceAnchorLatch.PersistedAnchor(
                        HOME_YARD, 200, "Home_5G", wall0)),
                wall0 + PlaceAnchorLatch.PERSISTED_ANCHOR_MAX_WALL_AGE_MS + 1_000L));

        // Phase 4a: User walks out of home (Wi-Fi lost AND vehicle BLE absent for >= 60s) -> auto unlatch!
        long leaveStart = parkAt + 25 * 60_000L;
        latch.onEnvironmentTick(false, false, 0L, "", 1L, 200, leaveStart, parkWall + 25 * 60_000L);
        assertTrue(latch.isLatched());
        latch.onEnvironmentTick(false, false, 0L, "", 1L, 200,
                leaveStart + PlaceAnchorLatch.SIGNAL_ABSENCE_UNLATCH_MS,
                parkWall + 26 * 60_000L);
        assertFalse(latch.isLatched());

        // Phase 4b: Next vehicle encounter requests exactly 1 fix, latches, and also unlatches on passive travel shift.
        assertTrue(latch.shouldRequestSingleFix(true, false, true, false));
        long awayFixAt = leaveStart + 120_000L;
        latch.latch(HOME_YARD, 200, 0L, "", awayFixAt, parkWall + 27 * 60_000L);
        assertTrue(latch.isLatched());
        assertFalse(latch.shouldRequestSingleFix(true, false, true, false));

        // Piggyback passive reading 5.5 km away at office unlatches immediately at zero power cost.
        latch.observePassiveReading(
                OFFICE_GARAGE, awayFixAt + 30_000L, awayFixAt + 31_000L, parkWall + 28 * 60_000L,
                false, 0L, "", 350);
        assertFalse(latch.isLatched());
    }

    @Test
    public void sourceGuardsEnforceMiuixProgressiveDisclosureInPlaceEditor() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String dialogSrc = normalizeLf(readUtf8Java8(new File(mainDir, "GalaxyUnlockProfileDialogs.java")));

        // 1. Unified single-entry editor uses concentric capsule tabs (15dp trough + 12dp active capsule).
        assertTrue(dialogSrc.contains("MODE_TAB_EXCLUDE = \"排除此地点\""));
        assertTrue(dialogSrc.contains("MODE_TAB_CUSTOM = \"专属灵敏度\""));
        assertTrue(dialogSrc.contains("new SquircleDrawable(trackFill, 0, dp(15), 0f)"));
        assertTrue(dialogSrc.contains("new SquircleDrawable(fill, stroke, dp(12), strokePx)"));

        // 2. Rules & underground anchor details live inside ⓘ info popup (no sprawled gray rule cards).
        assertTrue(dialogSrc.contains("buildMiniInfoBadge(\"地点与省电机制\""));
        assertFalse(dialogSrc.contains("safetyCard"));

        // 3. Inactive mode section strictly collapses to View.GONE rather than semi-transparent alpha clutter.
        assertTrue(dialogSrc.contains("excludePolicyBox.setVisibility(excluding ? View.VISIBLE : View.GONE)"));
        assertTrue(dialogSrc.contains("customActionsBox.setVisibility(excluding ? View.GONE : View.VISIBLE)"));
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String normalizeLf(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static final class InMemoryPrefs {
        private final Map<String, Object> store = new HashMap<String, Object>();

        SharedPreferences asSharedPreferences() {
            final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                    SharedPreferences.Editor.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.Editor.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String m = method.getName();
                            if ("putString".equals(m) || "putInt".equals(m) || "putLong".equals(m)
                                    || "putFloat".equals(m) || "putBoolean".equals(m)) {
                                if (args[1] == null) store.remove((String) args[0]);
                                else store.put((String) args[0], args[1]);
                                return proxy;
                            }
                            if ("putStringSet".equals(m)) {
                                if (args[1] == null) store.remove((String) args[0]);
                                else store.put((String) args[0], new HashSet<String>((Set<String>) args[1]));
                                return proxy;
                            }
                            if ("remove".equals(m)) {
                                store.remove((String) args[0]);
                                return proxy;
                            }
                            if ("clear".equals(m)) {
                                store.clear();
                                return proxy;
                            }
                            if ("commit".equals(m)) return Boolean.TRUE;
                            return null;
                        }
                    });
            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String m = method.getName();
                            if ("edit".equals(m)) return editor;
                            if ("contains".equals(m)) return Boolean.valueOf(store.containsKey(args[0]));
                            if ("getAll".equals(m)) return new HashMap<String, Object>(store);
                            if ("getString".equals(m)) {
                                Object v = store.get(args[0]);
                                return v instanceof String ? v : args[1];
                            }
                            if ("getInt".equals(m)) {
                                Object v = store.get(args[0]);
                                return v instanceof Integer ? v : args[1];
                            }
                            if ("getLong".equals(m)) {
                                Object v = store.get(args[0]);
                                return v instanceof Long ? v : args[1];
                            }
                            if ("getFloat".equals(m)) {
                                Object v = store.get(args[0]);
                                return v instanceof Float ? v : args[1];
                            }
                            if ("getBoolean".equals(m)) {
                                Object v = store.get(args[0]);
                                return v instanceof Boolean ? v : args[1];
                            }
                            return null;
                        }
                    });
        }
    }
}
