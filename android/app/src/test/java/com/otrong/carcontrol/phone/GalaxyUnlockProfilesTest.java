package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GalaxyUnlockProfilesTest {
    private static final GalaxyUnlockProfiles.Point AREA = new GalaxyUnlockProfiles.Point(30, 120, 600);
    private static final LocalDateTime MONDAY_NOON = LocalDateTime.of(2026, 11, 30, 12, 0);

    @Test public void weekendOvernightWindowBelongsToTheStartingDay() {
        var sunday = new GalaxyUnlockProfiles.Period(1 << 6, 22 * 60, 2 * 60);
        assertFalse(sunday.includes(MONDAY_NOON.minusDays(1)));
        assertTrue(sunday.includes(MONDAY_NOON.minusDays(1).withHour(22)));
        assertTrue(sunday.includes(MONDAY_NOON.withHour(1).withMinute(59)));
        assertFalse(sunday.includes(MONDAY_NOON.withHour(2)));
        assertFalse(sunday.includes(MONDAY_NOON.withHour(22)));
    }

    @Test public void missingUnusableAndOutOfAreaLocationUseTheConfiguredDefault() {
        var home = profile("家里", -65, List.of());
        assertEquals(-70, choose(List.of(home), null, MONDAY_NOON).dbm());
        assertEquals(-70, choose(List.of(home), new GalaxyUnlockProfiles.Point(30, 120, 3_000), MONDAY_NOON).dbm());
        assertEquals(-70, choose(List.of(home), new GalaxyUnlockProfiles.Point(30.1, 120, 600), MONDAY_NOON).dbm());
        assertEquals(-65, choose(List.of(home), AREA, MONDAY_NOON).dbm());
    }

    @Test public void overlappingPlacesCanBeDistinguishedByTheirActiveTimeWindows() {
        var home = profile("家里", -65, List.of(new GalaxyUnlockProfiles.Period(1, 18 * 60, 8 * 60)));
        var work = profile("公司", -78, List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 18 * 60)));
        assertEquals("公司", choose(List.of(home, work), AREA, MONDAY_NOON).name());
        assertEquals("家里", choose(List.of(home, work), AREA, MONDAY_NOON.withHour(19)).name());
        assertEquals("其他地点", choose(List.of(home, work), AREA, MONDAY_NOON.plusDays(1)).name());
        var another = profile("学校", -76, List.of());
        assertEquals("其他地点", choose(List.of(another, work), AREA, MONDAY_NOON).name());
    }

    @Test public void pocketUnlockComesFromTheSelectedUnlockPlan() throws Exception {
        var work = profile("公司", -78, List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 18 * 60)));
        var home = new GalaxyUnlockProfiles.Profile("home", "家里", AREA,
                new GalaxyUnlockProfiles.Actions(true, -78, true, -88, true),
                List.of(new GalaxyUnlockProfiles.Period(1, 18 * 60, 23 * 60)), "", true);
        var fallback = new GalaxyUnlockProfiles.Choice("其他地点", -78, List.of(), true, "", true, false);
        var storedHome = GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(home));
        var plans = List.of(work, storedHome);

        assertEquals(home, storedHome);
        assertFalse(GalaxyUnlockProfiles.choose(plans, fallback, AREA, MONDAY_NOON).pocketUnlock());
        var evening = MONDAY_NOON.withHour(19);
        var homeUnlock = GalaxyUnlockProfiles.choose(plans, fallback, AREA, evening);
        assertTrue(homeUnlock.pocketUnlock());
        assertEquals("home", homeUnlock.planId());
        var homeLock = GalaxyUnlockProfiles.choose(plans, fallback, AREA, evening, ControlDirection.LOCK);
        assertEquals(-88, homeLock.dbm());
        assertFalse(homeLock.pocketUnlock());
        assertEquals(fallback, GalaxyUnlockProfiles.choose(plans, fallback, null, evening));
    }

    @Test public void selectedActionsRetainTheirOwnDeliverySettings() throws Exception {
        var unlock = new GalaxyUnlockProfiles.Profile("approach", "回家", AREA,
                new GalaxyUnlockProfiles.Actions(true, -90, false, -85, false, true),
                List.of(), "", true);
        var lock = new GalaxyUnlockProfiles.Profile("departure", "离家", AREA,
                new GalaxyUnlockProfiles.Actions(false, -75, true, -82, false, false),
                List.of(), "", true);
        var storedUnlock = GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(unlock));
        assertEquals(unlock, storedUnlock);
        var selectedUnlock = GalaxyUnlockProfiles.choose(List.of(storedUnlock, lock), null, AREA, MONDAY_NOON);
        var selectedLock = GalaxyUnlockProfiles.choose(List.of(storedUnlock, lock), null, AREA, MONDAY_NOON, ControlDirection.LOCK);
        selectedLock = GalaxyUnlockProfiles.limitLockDistance(selectedLock, selectedUnlock, null);
        assertEquals("approach", selectedUnlock.planId());
        assertTrue(selectedUnlock.preferNotification());
        assertEquals("departure", selectedLock.planId());
        assertEquals(-95, selectedLock.dbm());
        assertFalse(selectedLock.preferNotification());
    }

    @Test public void multiplePeriodsAreAlternativesAndEndIsExclusive() {
        var work = profile("公司", -78, List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 12 * 60),
                new GalaxyUnlockProfiles.Period(1, 14 * 60, 17 * 60)));
        var unlock = work.choice(ControlDirection.UNLOCK);
        assertTrue(unlock.activeAt(MONDAY_NOON.withHour(11)));
        assertFalse(unlock.activeAt(MONDAY_NOON));
        assertTrue(unlock.activeAt(MONDAY_NOON.withHour(14)));
    }

    private static GalaxyUnlockProfiles.Profile profile(String name, int dbm, List<GalaxyUnlockProfiles.Period> periods) {
        return new GalaxyUnlockProfiles.Profile(name, name, AREA,
                new GalaxyUnlockProfiles.Actions(true, dbm, false, -85), periods, "", true);
    }

    @Test public void nearbyAddressSurvivesSaveWithoutReplacingCustomName() throws Exception {
        var actions = new GalaxyUnlockProfiles.Actions(true, -85, true, -91);
        var profile = new GalaxyUnlockProfiles.Profile("home", "家里", AREA, actions, List.of(), "附近小区", true);
        assertEquals(profile, GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(profile)));
    }

    @Test public void oldProfileWithoutAddressRetainsLocationAndName() throws Exception {
        JSONObject saved = new JSONObject().put("id", "home").put("name", "家里")
                .put("lat", AREA.latitude()).put("lon", AREA.longitude()).put("accuracy", AREA.accuracy()).put("dbm", -65);
        var loaded = GalaxyUnlockProfiles.decode(saved);
        assertEquals("家里", loaded.name());
        assertEquals(AREA, loaded.point());
        assertEquals("", loaded.nearbyAddress());
        assertTrue(loaded.enabled());
        assertTrue(loaded.enabled(ControlDirection.UNLOCK));
        assertFalse(loaded.enabled(ControlDirection.LOCK));
        assertEquals(-65, loaded.actions().unlockDbm());
        assertFalse(loaded.actions().pocketUnlock());
    }

    @Test public void directionsMatchIndependentlyAndOnlyDuringTheirSchedule() {
        var unlock = profile("解锁方案", -85, List.of());
        var lock = new GalaxyUnlockProfiles.Profile("lock", "离开上锁方案", AREA,
                new GalaxyUnlockProfiles.Actions(false, -75, true, -91),
                List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 13 * 60)), "", true);
        var choices = List.of(unlock, lock);
        assertEquals(-85, GalaxyUnlockProfiles.choose(choices, null, AREA, MONDAY_NOON).dbm());
        assertEquals(-91, GalaxyUnlockProfiles.choose(choices, null, AREA, MONDAY_NOON, ControlDirection.LOCK).dbm());
        assertNull(GalaxyUnlockProfiles.choose(choices, null, AREA, MONDAY_NOON.withHour(13), ControlDirection.LOCK));
        assertNull(GalaxyUnlockProfiles.nextWindowChange(List.of(lock), MONDAY_NOON.atZone(ZoneId.of("Asia/Shanghai"))));
    }

    @Test public void aSharedPlanRequiresFiveDecibelsAndOverlappingPlansMaintainIt() {
        assertFalse(new GalaxyUnlockProfiles.Actions(true, -85, true, -85).distancesValid());
        assertFalse(new GalaxyUnlockProfiles.Actions(true, -85, true, -89).distancesValid());
        assertTrue(new GalaxyUnlockProfiles.Actions(true, -85, true, -90).distancesValid());
        assertTrue(new GalaxyUnlockProfiles.Actions(false, -85, true, -85).distancesValid());
        var lock = new GalaxyUnlockProfiles.Choice("上锁", -83, List.of());
        var planned = GalaxyUnlockProfiles.fallback(-80);
        var active = GalaxyUnlockProfiles.fallback(-85);
        assertEquals(-85, GalaxyUnlockProfiles.limitLockDistance(lock, planned, null).dbm());
        assertEquals(-90, GalaxyUnlockProfiles.limitLockDistance(lock, planned, active).dbm());
        assertEquals(lock, GalaxyUnlockProfiles.limitLockDistance(lock, null, null));
    }

    @Test public void farthestUnlockSurvivesSavingAndKeepsTheLockGap() throws Exception {
        var actions = new GalaxyUnlockProfiles.Actions(true, -95, true, -100);
        var place = new GalaxyUnlockProfiles.Profile("home", "家里", AREA, actions, List.of(), "", true);
        assertTrue(actions.distancesValid());
        assertFalse(new GalaxyUnlockProfiles.Actions(true, -95, true, -99).distancesValid());
        assertEquals(-95, GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(place)).actions().unlockDbm());
        assertEquals(-95, GalaxyUnlockProfiles.fallback(-96).dbm());
        var lock = new GalaxyUnlockProfiles.Choice("上锁", -85, List.of());
        assertEquals(-100, GalaxyUnlockProfiles.limitLockDistance(lock, place.choice(ControlDirection.UNLOCK), null).dbm());
    }

    @Test public void widenedRangesSupportEarlyLockAtMinus70ToMinus75AndGenerousHeadroomAtBothEnds() throws Exception {
        assertEquals(-75, GalaxyUnlockProfiles.DEFAULT_DBM);
        assertEquals(-85, GalaxyUnlockProfiles.DEFAULT_LOCK_DBM);
        assertEquals(-95, GalaxyUnlockProfiles.MIN_DBM);
        assertEquals(-50, GalaxyUnlockProfiles.MAX_DBM);
        assertEquals(-105, GalaxyUnlockProfiles.MIN_LOCK_DBM);
        assertEquals(-60, GalaxyUnlockProfiles.MAX_LOCK_DBM);

        // Early lock at -73 / -70 dBm with generous close-end headroom up to -60 dBm (lock) and -50 dBm (unlock)
        var early73 = new GalaxyUnlockProfiles.Actions(true, -63, true, -73);
        assertTrue(early73.distancesValid());
        var early70 = new GalaxyUnlockProfiles.Actions(true, -60, true, -70);
        assertTrue(early70.distancesValid());
        var closestHeadroom = new GalaxyUnlockProfiles.Actions(true, -50, true, -60);
        assertTrue(closestHeadroom.distancesValid());
        var farthestHeadroom = new GalaxyUnlockProfiles.Actions(true, -95, true, -105);
        assertTrue(farthestHeadroom.distancesValid());

        // Clamping checks at all four extremes
        var clampedHigh = new GalaxyUnlockProfiles.Actions(true, -35, true, -45);
        assertEquals(-50, clampedHigh.unlockDbm());
        assertEquals(-60, clampedHigh.lockDbm());
        assertTrue(clampedHigh.distancesValid());

        var clampedLow = new GalaxyUnlockProfiles.Actions(true, -110, true, -120);
        assertEquals(-95, clampedLow.unlockDbm());
        assertEquals(-105, clampedLow.lockDbm());
        assertTrue(clampedLow.distancesValid());

        // Encode/decode round-trip preserves early -72 dBm lock threshold
        var earlyProfile = new GalaxyUnlockProfiles.Profile(
                "office", "公司地面车位", AREA,
                new GalaxyUnlockProfiles.Actions(true, -64, true, -72),
                List.of(), "", true);
        var decoded = GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(earlyProfile));
        assertEquals(-64, decoded.actions().unlockDbm());
        assertEquals(-72, decoded.actions().lockDbm());
    }

    @Test public void uncheckedPlaceSurvivesSaveWithoutMatchingOrCreatingAnOverlap() throws Exception {
        var home = profile("家里", -65, List.of()).withEnabled(false);
        var loaded = GalaxyUnlockProfiles.decode(GalaxyUnlockProfiles.encode(home));
        assertEquals(home, loaded);
        assertEquals("其他地点", choose(List.of(loaded), AREA, MONDAY_NOON).name());
        var work = profile("公司", -78, List.of());
        assertEquals("公司", choose(List.of(loaded, work), AREA, MONDAY_NOON).name());
        assertEquals("其他地点", choose(List.of(loaded.withEnabled(true), work), AREA, MONDAY_NOON).name());
    }

    @Test public void disablingDefaultRequiresOneMatchingPlaceAndTime() {
        var home = profile("家里", -65, List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 18 * 60)));
        assertEquals("家里", GalaxyUnlockProfiles.choose(List.of(home), null, AREA, MONDAY_NOON).name());
        assertNull(GalaxyUnlockProfiles.choose(List.of(home), null, null, MONDAY_NOON));
        assertNull(GalaxyUnlockProfiles.choose(List.of(home), null, AREA, MONDAY_NOON.withHour(18)));
        assertNull(GalaxyUnlockProfiles.choose(List.of(home), null, new GalaxyUnlockProfiles.Point(31, 120, 600), MONDAY_NOON));
        assertNull(GalaxyUnlockProfiles.choose(List.of(home, profile("附近", -70, List.of())), null, AREA, MONDAY_NOON));
    }

    @Test public void nextWindowSkipsOverlapsAndUsesOvernightEnd() {
        var monday = MONDAY_NOON.atZone(ZoneId.of("Asia/Shanghai"));
        var work = profile("公司", -70, List.of(new GalaxyUnlockProfiles.Period(1, 8 * 60, 18 * 60)));
        var night = profile("家里", -65, List.of(new GalaxyUnlockProfiles.Period(1, 17 * 60, 2 * 60)));
        var disabled = profile("停用", -60, List.of()).withEnabled(false);
        var profiles = List.of(work, night, disabled);
        assertEquals(monday.withHour(8).toInstant(), GalaxyUnlockProfiles.nextWindowChange(profiles, monday.withHour(7)));
        var tuesdayEnd = monday.plusDays(1).withHour(2);
        assertEquals(tuesdayEnd.toInstant(), GalaxyUnlockProfiles.nextWindowChange(profiles, monday));
        assertEquals(monday.plusWeeks(1).withHour(8).toInstant(), GalaxyUnlockProfiles.nextWindowChange(profiles, tuesdayEnd));
        assertNull(GalaxyUnlockProfiles.nextWindowChange(List.of(disabled), monday));
        assertNull(GalaxyUnlockProfiles.nextWindowChange(List.of(work, profile("全天", -70, List.of())), monday));
    }

    @Test public void nextWindowUsesClockJumpWhenItEntersAnActiveWindow() {
        var beforeJump = LocalDateTime.of(2026, 3, 29, 1, 30).atZone(ZoneId.of("Europe/Paris"));
        var place = profile("家里", -65, List.of(new GalaxyUnlockProfiles.Period(1 << 6, 2 * 60 + 30, 4 * 60)));
        assertEquals(beforeJump.plusMinutes(30).toInstant(), GalaxyUnlockProfiles.nextWindowChange(List.of(place), beforeJump));
    }

    @Test public void allEnabledPlansPausedByPlugHandlesGpsIndependentAndMatchedPlaceScenarios() {
        GalaxyUnlockProfiles.Actions pausedDefault =
                new GalaxyUnlockProfiles.Actions(true, -75, true, -85, false, false, true);
        GalaxyUnlockProfiles.Actions unpausedDefault =
                new GalaxyUnlockProfiles.Actions(true, -75, true, -85, false, false, false);
        GalaxyUnlockProfiles.Actions disabledDefault =
                new GalaxyUnlockProfiles.Actions(false, -75, false, -85, false, false, false);

        GalaxyUnlockProfiles.Profile homePaused = new GalaxyUnlockProfiles.Profile(
                "home", "家里", AREA,
                new GalaxyUnlockProfiles.Actions(true, -72, true, -84, false, false, true),
                java.util.Collections.emptyList(), "", true);
        GalaxyUnlockProfiles.Profile officeUnpaused = new GalaxyUnlockProfiles.Profile(
                "office", "公司", new GalaxyUnlockProfiles.Point(31.0, 121.0, 100),
                new GalaxyUnlockProfiles.Actions(true, -72, true, -84, false, false, false),
                java.util.Collections.emptyList(), "", true);

        // 1. Vehicle not plugged in -> never paused by plug.
        assertFalse(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                pausedDefault, java.util.Collections.singletonList(homePaused),
                false, true, true, null, MONDAY_NOON));

        // 2. Default disabled + only active place pauses when plugged -> true even when GPS location is null!
        assertTrue(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                disabledDefault, java.util.Collections.singletonList(homePaused),
                true, true, true, null, MONDAY_NOON));

        // 3. Default pauses when plugged + all places pause when plugged -> true even when GPS location is null!
        assertTrue(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                pausedDefault, java.util.Collections.singletonList(homePaused),
                true, true, true, null, MONDAY_NOON));

        // 4. Mixed places (home pauses when plugged, office does not):
        //    - At home (AREA): paused -> true
        assertTrue(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                disabledDefault, java.util.Arrays.asList(homePaused, officeUnpaused),
                true, true, true, AREA, MONDAY_NOON));
        //    - At office: not paused -> false
        assertFalse(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                disabledDefault, java.util.Arrays.asList(homePaused, officeUnpaused),
                true, true, true, officeUnpaused.point(), MONDAY_NOON));
        //    - Unpaused default when outside home -> false
        assertFalse(GalaxyUnlockProfiles.allEnabledPlansPausedByPlug(
                unpausedDefault, java.util.Collections.singletonList(homePaused),
                true, true, true, null, MONDAY_NOON));
    }

    private static GalaxyUnlockProfiles.Choice choose(List<GalaxyUnlockProfiles.Profile> profiles,
                                                      GalaxyUnlockProfiles.Point location, LocalDateTime time) {
        return GalaxyUnlockProfiles.choose(profiles, GalaxyUnlockProfiles.fallback(-70), location, time);
    }
}
