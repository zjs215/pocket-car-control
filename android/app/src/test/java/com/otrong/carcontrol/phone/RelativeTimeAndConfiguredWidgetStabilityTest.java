package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RelativeTimeAndConfiguredWidgetStabilityTest {

    @Test
    public void relativeTimestampJitterToleranceReconcilesSubBucketRollbacksWhileRejectingStaleAndClockRollbacks() {
        // 1. Relative minute labels ("刚刚", "1 分钟前", "更新于 2 分钟前") expose 2-minute quantization tolerance
        assertTrue(BrandPack.hasRelativeTimestampPrecision("刚刚"));
        assertTrue(BrandPack.hasRelativeTimestampPrecision("1 分钟前"));
        assertTrue(BrandPack.hasRelativeTimestampPrecision("上次更新：2 分钟前"));
        assertEquals(BrandPack.RELATIVE_MINUTE_JITTER_TOLERANCE_MS,
                BrandPack.relativeTimestampJitterToleranceMs("1 分钟前"));
        assertEquals(BrandPack.RELATIVE_HOUR_JITTER_TOLERANCE_MS,
                BrandPack.relativeTimestampJitterToleranceMs("2 小时前"));
        assertEquals(BrandPack.RELATIVE_DAY_JITTER_TOLERANCE_MS,
                BrandPack.relativeTimestampJitterToleranceMs("1 天前"));

        // Absolute clock or dated timestamps must NEVER be treated as fuzzy relative labels
        assertFalse(BrandPack.hasRelativeTimestampPrecision("21:10"));
        assertFalse(BrandPack.hasRelativeTimestampPrecision("12-25 21:10"));
        assertFalse(BrandPack.hasRelativeTimestampPrecision("昨天 21:10"));
        assertEquals(0L, BrandPack.relativeTimestampJitterToleranceMs("21:10"));

        // 2. Reproduce FB-261225-7MUT (com.inkedus.hajirui CarWidgetProvider):
        // Frame A read at 21:10:55 with "刚刚" -> updatedAt = 1_000_055_000L.
        // Frame B read 7s later at 21:11:02 after lock completion ("已锁车 · 车窗已关") ticks to "1 分钟前"
        // -> normalized updatedAt = 1_000_002_000L (53s sub-minute quantization rollback).
        long previousTime = 1_000_055_000L;
        VehicleStatus postControlUpdate = new VehicleStatus(
                320, 320, null, 78, null, "已锁车 · 车窗已关", 1_000_002_000L, "1 分钟前");
        VehicleStatus reconciled = BrandPack.reconcileRelativeTimestampJitter(postControlUpdate, previousTime);
        assertEquals(previousTime, reconciled.updatedAt());
        assertEquals("已锁车 · 车窗已关", reconciled.motion());
        assertEquals("1 分钟前", reconciled.updatedLabel());
        assertEquals(Integer.valueOf(320), reconciled.totalKm());
        assertEquals(Integer.valueOf(78), reconciled.electricPercent());

        // 3. Multi-minute genuine stale rollback (e.g. "45 分钟前" = 45 min earlier than previousTime)
        // exceeds 120s tolerance and is NOT clamped, preserving multi-vehicle stale rollback protection
        VehicleStatus genuinelyStale = new VehicleStatus(
                280, 280, null, 65, null, "已锁车", previousTime - 45L * 60_000L, "45 分钟前");
        VehicleStatus untouchedStale = BrandPack.reconcileRelativeTimestampJitter(genuinelyStale, previousTime);
        assertEquals(previousTime - 45L * 60_000L, untouchedStale.updatedAt());

        // 4. Absolute clock rollback (even by 30s) is NEVER clamped
        VehicleStatus clockRollback = new VehicleStatus(
                320, 320, null, 78, null, "已锁车", previousTime - 30_000L, "21:10");
        assertEquals(previousTime - 30_000L,
                BrandPack.reconcileRelativeTimestampJitter(clockRollback, previousTime).updatedAt());
    }

    @Test
    public void parkedRefreshAcceptsCoarseRelativeTimestampWithSawLoadingOrLockFlip() {
        long previousTime = 1_766_664_420_000L;
        // Parked vehicle refreshed at 19:51:53 / 20:07:15 (FB-261225-7MUT):
        // Official widget spins loading bar and returns "1 分钟前" -> reconciled monotonically to previousTime.
        VehicleStatus refreshedSameBucket = BrandPack.reconcileRelativeTimestampJitter(
                new VehicleStatus(315, 315, null, 76, null, "已锁车 · 车窗已关",
                        previousTime - 41_000L, "1 分钟前"),
                previousTime);
        assertEquals(previousTime, refreshedSameBucket.updatedAt());

        boolean coarsePrecision = BrandPack.hasRelativeTimestampPrecision(refreshedSameBucket.updatedLabel());
        assertTrue(coarsePrecision);
        assertTrue(GalaxyWidgets.refreshResponseConfirmed(previousTime, refreshedSameBucket.updatedAt(), true));
        assertTrue(ActionRouter.canAcceptRefreshResult(
                "refreshed", true, false, coarsePrecision,
                previousTime, refreshedSameBucket.updatedAt(), 60_000L, 1_850L));
    }

    @Test
    public void configuredSystemConfigureWidgetNeverFlipsBackToNeedsConfigurationOnTransientInvalidOrPendingLayout() {
        // 1. Freshly bound unconfigured AppWidget with configure activity (5-arg & 6-arg hasConfiguredTelemetry=false)
        // still prompts user to complete initial WidgetConfigActivity setup
        assertTrue(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, false));
        assertTrue(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, false, false));

        // 2. Once configured with prior valid telemetry or cached reading (FB-261225-7MUT CarWidgetProvider),
        // transient invalid reading or cold-start pending layout must NOT falsely flip needsConfiguration=true
        // or kick Native Cockpit to the official card setup prompt
        assertFalse(WidgetConfigurationPolicy.needsConfiguration(true, true, false, true, false, false));
        assertEquals("", WidgetConfigurationPolicy.mappingStatusOverride(
                false, false, true, false, "哈基瑞（奇瑞）", "哈基瑞"));

        // And because needsConfiguration stays false on cold-start layoutPending, provider broadcast wake-up
        // (ACTION_APPWIDGET_UPDATE) is unblocked!
        assertTrue(WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                false, false, false, false, false, false, true));
        assertTrue(WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                true, true, false, false, false, true, -1L, 10_000L));

        // 3. If the user logs out in the official app (showsSetup=true -> caller passes hasConfiguredTelemetry=false),
        // configuration/setup guidance turns back on cleanly
        assertTrue(WidgetConfigurationPolicy.needsConfiguration(true, true, false, false, false, false));
    }
}
