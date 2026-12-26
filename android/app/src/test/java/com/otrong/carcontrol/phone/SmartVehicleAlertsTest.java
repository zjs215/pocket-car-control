package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothDevice;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class SmartVehicleAlertsTest {
    @Test public void closingOnePartDoesNotHideAnotherWarning() {
        assertEquals("天窗未关", SmartVehicleAlerts.detectAjarWarning("车门全部关闭 · 天窗未关"));
        assertEquals("尾门未关", SmartVehicleAlerts.detectAjarWarning("车窗均已关闭 · 尾门未关"));
        assertEquals("天窗待核对", SmartVehicleAlerts.detectAjarWarning("天窗已关闭 · 天窗未关"));
        assertEquals("", SmartVehicleAlerts.detectAjarWarning("车窗全部关闭"));
        assertEquals("天窗未关 · 已上锁", FleetStatusSummary.fromMotion("已上锁 · 天窗未关"));
    }

    @Test public void unknownOrPreDepartureDataCannotIssueOrResolveWarnings() {
        var config = new SmartVehicleAlerts.Config(true, 3, true, 20, "", "");
        for (long stamp : new long[]{0, 1, 999}) {
            var reading = new VehicleStatus(null, null, null, 10, null, "未上锁", stamp, "");
            var result = SmartVehicleAlerts.evaluate(config, "test", reading, ControlDirection.LOCK, false, 1000);
            assertNull(result.unlockedAlert());
            assertNull(result.lowBatteryAlert());
            assertFalse(result.resolvedUnlocked());
            assertFalse(result.resolvedLowBattery());
        }
    }

    @Test public void explicitUnplugOverridesSparseSamplesAndCachedPlugButNotUnrelatedText() {
        for (String unplug : new String[]{"已拔枪", "未插枪", "充电枪已拔出", "充电枪已断开", "充电枪未连接"}) {
            var plug = new VehiclePlugState();
            assertTrue(plug.observe("充电中", 0));
            assertTrue(plug.observe("已驻车", 60_000));
            assertFalse(plug.observe(unplug, 120_000));
            assertFalse(LedgerChargeSessionTracker.indicatesPlugOrCharging(true, unplug));
            var result = SmartVehicleAlerts.evaluate(new SmartVehicleAlerts.Config(false, 3, true, 20, "", ""),
                    "test", new VehicleStatus(null, null, null, 10, null, unplug, 2000, ""), null, true, 1000);
            assertNotNull(result.lowBatteryAlert());
        }
        assertFalse(LedgerChargeSessionTracker.indicatesPlugOrCharging(false, "充电枪已锁止"));
        assertTrue(LedgerChargeSessionTracker.indicatesPlugOrCharging(true, "已插枪 · 未充电"));
    }

    @Test public void departureRequiresSameVehicleCardAndRoundInsideWindow() {
        String a = SmartVehicleAlerts.scope("vehicle-a");
        String b = SmartVehicleAlerts.scope("vehicle-b");
        var first = new SmartVehicleAlerts.Departure(a, 5, 1000);
        assertTrue(first.matches(a, 5, 181000, 3));
        assertFalse(first.matches(b, 5, 181000, 3));
        assertFalse(first.matches(a, 6, 181000, 3));
        assertFalse(first.matches(a, 5, 180999, 3));
        assertFalse(first.matches(a, 5, 901001, 3));
        assertFalse(first.equals(new SmartVehicleAlerts.Departure(a, 5, 2000)));
        assertFalse(new SmartVehicleAlerts.Departure("", 5, 1000).matches("", 5, 181000, 3));
    }

    @Test public void onlyUnambiguousBrandSettingsAreReused() {
        var old = new SmartVehicleAlerts.Config(true, 2, true, 25, "00:11:22:33:44:55", "test");
        assertEquals(old, SmartVehicleAlerts.migrateConfig(old, 1));
        var review = SmartVehicleAlerts.migrateConfig(old, 2);
        assertFalse(review.anyEnabled());
        assertTrue(review.carAudioAddress().isEmpty());
        assertTrue(review.carAudioName().isEmpty());
        assertEquals(25, review.lowBatteryThreshold());
    }

    @Test
    public void configSanitizesDelayThresholdAndMacAddress() {
        SmartVehicleAlerts.Config cfg = new SmartVehicleAlerts.Config(
                true, 99, true, 7, "aa-bb-cc-11-22-33", "  ZEEKR Audio  ");
        assertTrue(cfg.anyEnabled());
        assertEquals(SmartVehicleAlerts.DEFAULT_DELAY_MINUTES, cfg.delayMinutes());
        assertEquals(SmartVehicleAlerts.DEFAULT_LOW_BATTERY_THRESHOLD, cfg.lowBatteryThreshold());
        assertEquals("AA:BB:CC:11:22:33", cfg.carAudioAddress());
        assertEquals("ZEEKR Audio", cfg.carAudioName());
    }

    @Test
    public void evaluateTriggersUnlockedAlertFromStatefulLockDirectionOrMotionText() {
        SmartVehicleAlerts.Config cfg = new SmartVehicleAlerts.Config(
                true, 3, false, 20, "", "");
        long departureAt = 1_700_000_180_000L;
        VehicleStatus unlockedStatus = new VehicleStatus(
                420, 310, null, 72, null, "驻车", departureAt + 60_000L, "刚刚");

        // ControlDirection.LOCK means clicking the widget button performs LOCK -> vehicle is currently UNLOCKED
        SmartVehicleAlerts.Evaluation evalFromDirection = SmartVehicleAlerts.evaluate(
                cfg, "极氪 001", unlockedStatus, ControlDirection.LOCK, false, departureAt);
        assertNotNull(evalFromDirection.unlockedAlert());
        assertEquals("极氪 001离车未落锁提醒", evalFromDirection.unlockedAlert().title());
        assertTrue(evalFromDirection.unlockedAlert().body().contains("3 分钟"));
        assertFalse(evalFromDirection.resolvedUnlocked());

        // ControlDirection.UNLOCK means vehicle is currently LOCKED -> no alert & marks resolved
        SmartVehicleAlerts.Evaluation evalLocked = SmartVehicleAlerts.evaluate(
                cfg, "极氪 001", unlockedStatus, ControlDirection.UNLOCK, false, departureAt);
        assertNull(evalLocked.unlockedAlert());
        assertTrue(evalLocked.resolvedUnlocked());
    }

    @Test
    public void evaluatePrioritizesDoorOrWindowAjarTokenOverGenericUnlockCopy() {
        SmartVehicleAlerts.Config cfg = new SmartVehicleAlerts.Config(
                true, 5, false, 20, "", "");
        long departureAt = 1_700_000_300_000L;
        VehicleStatus windowOpenStatus = new VehicleStatus(
                350, 350, null, 65, null, "已上锁 · 车窗未关", departureAt + 120_000L, "1分钟前");

        SmartVehicleAlerts.Evaluation eval = SmartVehicleAlerts.evaluate(
                cfg, "银河 E5", windowOpenStatus, ControlDirection.UNLOCK, false, departureAt);
        assertNotNull(eval.unlockedAlert());
        assertEquals("银河 E5门窗未关提醒", eval.unlockedAlert().title());
        assertTrue(eval.unlockedAlert().body().contains("车窗未关"));
        assertFalse(eval.resolvedUnlocked());
    }

    @Test
    public void evaluateTriggersLowBatteryOnlyWhenBelowThresholdAndUnplugged() {
        SmartVehicleAlerts.Config cfg = new SmartVehicleAlerts.Config(
                false, 3, true, 20, "", "");
        long departureAt = 1_700_000_500_000L;

        VehicleStatus lowUnplugged = new VehicleStatus(
                82, 82, null, 18, null, "已上锁", departureAt + 60_000L, "刚刚");
        SmartVehicleAlerts.Evaluation evalAlert = SmartVehicleAlerts.evaluate(
                cfg, "深蓝 S07", lowUnplugged, ControlDirection.UNLOCK, false, departureAt);
        assertNotNull(evalAlert.lowBatteryAlert());
        assertEquals("深蓝 S07低电量未插枪提醒", evalAlert.lowBatteryAlert().title());
        assertTrue(evalAlert.lowBatteryAlert().body().contains("18%"));
        assertTrue(evalAlert.lowBatteryAlert().body().contains("82 km"));
        assertFalse(evalAlert.resolvedLowBattery());

        // Same 18% SOC while plugged in / charging -> suppressed and marked resolved
        VehicleStatus lowCharging = new VehicleStatus(
                82, 82, null, 18, null, "充电中 · 预计 50 分钟后充满", departureAt + 90_000L, "刚刚");
        SmartVehicleAlerts.Evaluation evalPlugged = SmartVehicleAlerts.evaluate(
                cfg, "深蓝 S07", lowCharging, ControlDirection.UNLOCK, false, departureAt);
        assertNull(evalPlugged.lowBatteryAlert());
        assertTrue(evalPlugged.resolvedLowBattery());
    }

    @Test
    public void evaluateSuppressesAncientStaleSnapshotBeforeDeparture() {
        SmartVehicleAlerts.Config cfg = new SmartVehicleAlerts.Config(
                true, 3, true, 25, "", "");
        long departureAt = 1_700_010_000_000L;
        // Reading is 2 hours older than departure -> stale, must not trigger false alarm
        VehicleStatus ancientStatus = new VehicleStatus(
                50, 50, null, 15, null, "未上锁", departureAt - 2L * 3_600_000L, "2小时前");

        SmartVehicleAlerts.Evaluation eval = SmartVehicleAlerts.evaluate(
                cfg, "比亚迪汉", ancientStatus, ControlDirection.LOCK, false, departureAt);
        assertNull(eval.unlockedAlert());
        assertNull(eval.lowBatteryAlert());
    }

    @Test
    public void matchesTargetCarAudioRespectsExplicitMacAndFiltersBleOrWearablesInAutoMode() {
        // Explicit MAC configured: only exact match passes
        assertTrue(SmartVehicleAlerts.matchesTargetCarAudio(
                "11:22:33:44:55:66", "11-22-33-44-55-66", "Headphones",
                BluetoothDevice.DEVICE_TYPE_CLASSIC, false, false, "极氪"));
        assertFalse(SmartVehicleAlerts.matchesTargetCarAudio(
                "11:22:33:44:55:66", "AA:BB:CC:DD:EE:FF", "ZEEKR Car Audio",
                BluetoothDevice.DEVICE_TYPE_CLASSIC, false, true, "极氪"));

        // Auto mode: pure BLE key or wearable is excluded even if name contains brand
        assertFalse(SmartVehicleAlerts.matchesTargetCarAudio(
                "", "AA:BB:CC:DD:EE:01", "ZEEKR BLE Key",
                BluetoothDevice.DEVICE_TYPE_LE, false, false, "极氪"));
        assertFalse(SmartVehicleAlerts.matchesTargetCarAudio(
                "", "AA:BB:CC:DD:EE:02", "Xiaomi Watch S4",
                BluetoothDevice.DEVICE_TYPE_DUAL, true, false, "小米汽车"));

        // Auto mode: car audio BluetoothClass or brand/car audio name matches
        assertTrue(SmartVehicleAlerts.matchesTargetCarAudio(
                "", "AA:BB:CC:DD:EE:03", "BT-Speaker",
                BluetoothDevice.DEVICE_TYPE_CLASSIC, false, true, "荣威"));
        assertTrue(SmartVehicleAlerts.matchesTargetCarAudio(
                "", "AA:BB:CC:DD:EE:04", "荣威 RX5 车载蓝牙",
                BluetoothDevice.DEVICE_TYPE_DUAL, false, false, "荣威"));
    }
}
