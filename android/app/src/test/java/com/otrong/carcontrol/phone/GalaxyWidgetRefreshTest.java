package com.otrong.carcontrol.phone;

import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyWidgetRefreshTest {
    @Test public void sameMinuteRequiresObservedLoadingBeforeAValidResponse() {
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 60_000, false));
        assertTrue(GalaxyWidgets.refreshResponseConfirmed(60_000, 60_000, true));
        assertTrue(GalaxyWidgets.refreshResponseConfirmed(60_000, 120_000, false));
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 0, true));
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 1, true));
    }

    @Test public void confirmedResponseKeepsAnOldReportedTimeUsableForFortyFiveSeconds() {
        assertEquals(75_000, GalaxyWidgets.lockObservedAt(60_000, 75_000, 10_000, 120_000, 55_000));
        assertEquals(0, GalaxyWidgets.lockObservedAt(60_000, 75_000, 10_000, 120_000, 55_001));
        assertEquals(0, GalaxyWidgets.lockObservedAt(60_000, 0, -1, 120_000, 10_000));
        assertEquals(0, GalaxyWidgets.lockObservedAt(0, 75_000, 10_000, 120_000, 10_000));
    }

    @Test public void independentlyFreshOfficialTimeIsStillUsable() {
        assertEquals(60_000, GalaxyWidgets.lockObservedAt(60_000, 0, -1, 90_000, 10_000));
        assertEquals(0, GalaxyWidgets.lockObservedAt(60_000, 0, -1, 59_999, 10_000));
        assertEquals(0, GalaxyWidgets.lockObservedAt(60_000, 65_000, 10_000, 59_999, 10_001));
    }

    @Test public void currentMinutePushRequiresANewerOfficialTimestamp() {
        assertTrue(GalaxyWidgets.confirmedCurrentPush(60_000, 120_000, 179_999));
        assertFalse(GalaxyWidgets.confirmedCurrentPush(120_000, 120_000, 155_000));
        assertFalse(GalaxyWidgets.confirmedCurrentPush(60_000, 120_000, 180_000));
        assertFalse(GalaxyWidgets.confirmedCurrentPush(0, 120_000, 140_000));
        assertFalse(GalaxyWidgets.confirmedCurrentPush(60_000, 120_000, 119_999));
    }

    @Test public void livePushAcceptsMinuteBoundaryAndSameMinuteLockFlips() {
        assertTrue(GalaxyWidgets.confirmedLivePush(60_000, 120_000, 185_000, false));
        assertFalse(GalaxyWidgets.confirmedLivePush(60_000, 120_000, 196_000, false));
        assertTrue(GalaxyWidgets.confirmedLivePush(120_000, 120_000, 155_000, true));
        assertFalse(GalaxyWidgets.confirmedLivePush(120_000, 120_000, 155_000, false));
    }

    @Test public void cardSignatureToleratesRefreshedInstallTimestampForSameAppVersionAndCarImage() {
        assertTrue(GalaxyWidgets.sameAppVersionAndCarImage("1590:100:imgA", "1590:100:imgA"));
        assertTrue(GalaxyWidgets.sameAppVersionAndCarImage("1590:100:imgA", "1590:999:imgA"));
        assertTrue(GalaxyWidgets.sameAppVersionAndCarImage("1590:100:0:imgA", "1590:999:imgA"));
        assertFalse(GalaxyWidgets.sameAppVersionAndCarImage("1590:100:imgA", "1591:999:imgA"));
        assertFalse(GalaxyWidgets.sameAppVersionAndCarImage("1590:100:imgA", "1590:999:imgB"));
        assertFalse(GalaxyWidgets.sameAppVersionAndCarImage("", "1590:999:imgA"));
    }

    @Test public void confirmedLiveRefreshKeepsParkedTboxTimestampControllableWithinTwoMinutes() {
        long tboxAt = 1_000_000L;
        long nineMinutesLater = tboxAt + 540_000L;
        assertEquals(540_000L, GalaxyWidgets.externalControlReadingAgeMs(tboxAt, -1L, nineMinutesLater, 50_000L));
        assertEquals(4_000L, GalaxyWidgets.externalControlReadingAgeMs(tboxAt, 50_000L, nineMinutesLater, 54_000L));
        assertEquals(130_000L, GalaxyWidgets.externalControlReadingAgeMs(tboxAt, 50_000L, nineMinutesLater, 180_000L));
        assertEquals(Long.MAX_VALUE, GalaxyWidgets.externalControlReadingAgeMs(0L, 50_000L, nineMinutesLater, 54_000L));
    }

    @Test public void externalBrandsPreserveLastValidReadingDuringLoadingOrRefreshFrames() {
        assertTrue(GalaxyWidgets.shouldPreserveExternalReading(true, true, true, true, false));
        assertTrue(GalaxyWidgets.shouldPreserveExternalReading(true, true, false, true, true));
        assertFalse(GalaxyWidgets.shouldPreserveExternalReading(true, true, false, true, false));
        assertFalse(GalaxyWidgets.shouldPreserveExternalReading(true, false, true, true, true));
        assertFalse(GalaxyWidgets.shouldPreserveExternalReading(true, true, true, false, true));
        assertFalse(GalaxyWidgets.shouldPreserveExternalReading(false, true, true, true, true));
    }

    @Test public void liveLockEventRejectsUnchangedStaleTimestampAndAcceptsFlipOrNewPush() {
        long t1921 = 1_766_316_060_000L; // 19:21:00
        long t1922_18 = t1921 + 78_000L; // 19:22:18
        long t1922 = t1921 + 60_000L;    // 19:22:00

        // Unchanged 19:21 timestamp re-observed at 19:22:18 without lock flip -> NOT a live lock event
        assertFalse(GalaxyWidgets.confirmedLiveLockEvent(t1921, t1921, t1922_18, false, false));
        // Lock icon genuinely flipped at 19:22:18 while reported is 19:21 (within 90s) -> live lock event
        assertTrue(GalaxyWidgets.confirmedLiveLockEvent(t1921, t1921, t1922_18, true, false));
        // Official timestamp advanced to 19:22 -> live lock event
        assertTrue(GalaxyWidgets.confirmedLiveLockEvent(t1921, t1922, t1922_18, false, false));
        // Host-observed-time brands advance reading timestamp or flip lock state
        assertFalse(GalaxyWidgets.confirmedLiveLockEvent(t1921, t1921, t1921, false, true));
        assertTrue(GalaxyWidgets.confirmedLiveLockEvent(t1921, t1922_18, t1922_18, false, true));
    }

    @Test public void ownerStrictRefreshStaleFlagAndBrandConfigPushPayload() throws Exception {
        long tboxThirtyMinAgo = 1_000_000L;
        long nowWall = tboxThirtyMinAgo + 30 * 60_000L;

        // Without live refresh confirmation, 30-min-old T-Box timestamp is stale when strictRefresh=true
        long unconfirmedAge = GalaxyWidgets.externalControlReadingAgeMs(tboxThirtyMinAgo, -1L, nowWall, 80_000L);
        assertTrue(GalaxyWidgets.isOwnerStrictRefreshStale(
                true, true, true, true, false, false, false, tboxThirtyMinAgo, unconfirmedAge));

        // After live refresh confirms reading 5s ago on a parked car, age is 5s -> NOT stale!
        long confirmedAge = GalaxyWidgets.externalControlReadingAgeMs(tboxThirtyMinAgo, 75_000L, nowWall, 80_000L);
        assertEquals(5_000L, confirmedAge);
        assertFalse(GalaxyWidgets.isOwnerStrictRefreshStale(
                true, true, true, true, false, false, false, tboxThirtyMinAgo, confirmedAge));

        // Not stale when strictRefresh=false, guest=true, loading=true, confirming=true, or non-owner brand
        assertFalse(GalaxyWidgets.isOwnerStrictRefreshStale(
                true, false, true, true, false, false, false, tboxThirtyMinAgo, unconfirmedAge));
        assertFalse(GalaxyWidgets.isOwnerStrictRefreshStale(
                true, true, true, true, true, false, false, tboxThirtyMinAgo, unconfirmedAge));
        assertFalse(GalaxyWidgets.isOwnerStrictRefreshStale(
                true, true, true, true, false, true, false, tboxThirtyMinAgo, unconfirmedAge));
        assertFalse(GalaxyWidgets.isOwnerStrictRefreshStale(
                false, true, true, true, false, false, false, tboxThirtyMinAgo, unconfirmedAge));

        // A brand switch adds brand identity, while an unbranded config omits it.
        org.json.JSONObject legacy = new org.json.JSONObject(new WearConfig("long_press", true, null, "", "", null, null, "", "")
                .encode(WearConfig.Target.WATCH).text());
        assertEquals("config", legacy.getString("type"));
        assertEquals("", legacy.optString("brand"));

        org.json.JSONObject switched = new org.json.JSONObject(new WearConfig(
                "long_press", true, new org.json.JSONObject().put("rev", 0), "DEEPAL", "深蓝汽车", null, null, "", "")
                .encode(WearConfig.Target.WATCH).text());
        assertEquals("config", switched.getString("type"));
        assertEquals("DEEPAL", switched.getString("brand"));
        assertEquals("深蓝汽车", switched.getString("brandName"));
        assertEquals(0, switched.getJSONObject("dial").getInt("rev"));
    }

    @Test public void evaluateKeySignatureMigratesLegacyImageTiersAndOfficialAppUpdatesSafely() {
        Set<String> compatibleCarA = Set.of("px_CarA12345678", "tier320_CarA", "tier420_CarA");

        // 1. Exact canonical signature match (including installUpdateTime refresh on same version)
        assertEquals(GalaxyWidgets.KeySignatureMatch.EXACT,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:px_CarA12345678", "1590:100:px_CarA12345678", compatibleCarA, true));
        assertEquals(GalaxyWidgets.KeySignatureMatch.EXACT,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:px_CarA12345678", "1590:999:px_CarA12345678", compatibleCarA, false));

        // 2. Same official App version + legacy pre-PR-#208 (420x180) or 320x136 PNG hash -> MIGRATABLE
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:tier420_CarA", "1590:100:px_CarA12345678", compatibleCarA, false));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:0:tier420_CarA", "1590:999:px_CarA12345678", compatibleCarA, false));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:tier320_CarA", "1590:100:px_CarA12345678", compatibleCarA, false));

        // 3. Official App upgraded (1590 -> 1591) + SAME car + lock controls recognized -> MIGRATABLE
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:px_CarA12345678", "1591:500:px_CarA12345678", compatibleCarA, true));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:tier420_CarA", "1591:500:px_CarA12345678", compatibleCarA, true));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MIGRATABLE,
                GalaxyWidgets.evaluateKeySignature(
                        "30437:100:veh_我的αT5", "30438:500:veh_我的αT5", Set.of(), true));

        // 4. Official App upgraded (1590 -> 1591) + lock controls NOT recognized -> MISMATCH (require review)
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:px_CarA12345678", "1591:500:px_CarA12345678", compatibleCarA, false));

        // 5. Different vehicle image or different vehicle name -> strictly MISMATCH even if lock controls work
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "1590:100:otherCarHash", "1590:100:px_CarA12345678", compatibleCarA, true));
        assertEquals(GalaxyWidgets.KeySignatureMatch.MISMATCH,
                GalaxyWidgets.evaluateKeySignature(
                        "30437:100:veh_车辆A", "30437:100:veh_车辆B", Set.of(), true));
    }
}
