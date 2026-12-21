package com.otrong.carcontrol.phone;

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
}
