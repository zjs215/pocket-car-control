package com.otrong.carcontrol.phone;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

import static org.junit.Assert.*;

public class BleKeyRehearsalTest {
    private final BleKeyRehearsal.Conditions ready = new BleKeyRehearsal.Conditions(true, false, false, true, true);

    private static BleKeyRehearsal create() {
        return new BleKeyRehearsal(0,
                new GalaxyUnlockProfiles.Actions(true, -75, true, -85, false, false, true),
                GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
    }

    private String approach(BleKeyRehearsal.Conditions conditions) {
        var session = create();
        for (int i = 0; i < 16; i++) {
            session.sample(i < 9 ? -95 : -65, i * 1000L, i * 1000L, conditions);
        }
        return session.summary(16000);
    }

    @Test public void simulatedRoundTripOnlyRecordsOneOfEachProposal() {
        var demo = BleKeyRehearsal.example();
        String text = demo.summary(30000);
        assertTrue(text, text.contains("靠近 1 次 · 离开 1 次"));
        assertTrue(text, text.contains("模拟解锁"));
        assertTrue(text, text.contains("模拟上锁"));
        assertFalse(demo.active());
    }

    @Test public void showsWhyAnApproachWouldBeSkipped() {
        assertTrue(approach(ready).contains("模拟解锁"));
        assertTrue(approach(new BleKeyRehearsal.Conditions(false, false, false, true, true)).contains("未授权"));
        assertTrue(approach(new BleKeyRehearsal.Conditions(true, true, false, true, true)).contains("行驶中"));
        assertTrue(approach(new BleKeyRehearsal.Conditions(true, false, true, true, true)).contains("插枪暂停"));
        assertTrue(approach(new BleKeyRehearsal.Conditions(true, false, false, false, true)).contains("开关已关闭"));
    }

    @Test public void startingNearThenLosingSignalDoesNotCountAsDeparture() {
        var session = create();
        for (int i = 0; i < 6; i++) session.sample(-65, i * 1000L, i * 1000L, ready);
        session.sample(-90, 5000, 5000, ready);
        session.sample(-95, 6000, 15000, ready);
        session.tick(20000);
        String text = session.summary(20000);
        assertTrue(text.contains("6 次采样"));
        assertTrue(text.contains("信号中断"));
        assertTrue(text.contains("靠近 0 次 · 离开 0 次"));
    }

    @Test public void timeoutAndCancellationRejectLateCallbacks() {
        for (boolean cancel : new boolean[]{false, true}) {
            var session = create();
            if (cancel) session.stop("已取消");
            else session.tick(BleKeyRehearsal.DURATION_MS);
            assertFalse(session.active());
            String frozen = session.summary(90000);
            session.sample(-65, 90001, 90001, ready);
            session.stop("重复结束");
            assertEquals(frozen, session.summary(90002));
        }
    }

    @Test public void neitherSessionNorScannerHasAnExecutionOrPersistencePath() throws Exception {
        Path source = Paths.get("src/main/java/com/otrong/carcontrol/phone");
        for (String file : new String[]{"BleKeyRehearsal.java", "BleRehearsalDialog.java"}) {
            String code = new String(Files.readAllBytes(source.resolve(file)), StandardCharsets.UTF_8);
            for (String forbidden : new String[]{"ActionRouter", "GarageApp", "PendingIntent", "connectGatt",
                    "startService(", "startForegroundService(", "SharedPreferences", "sendBroadcast(",
                    "performClick(", "KeyRuntimeHistory", "getLocation(", "getSSID(", "getAddress("}) {
                assertFalse(file + " cannot reference " + forbidden, code.contains(forbidden));
            }
        }
        String scan = new String(Files.readAllBytes(source.resolve("BleRehearsalDialog.java")), StandardCharsets.UTF_8);
        assertTrue(scan.contains(".setDeviceAddress("));
        assertTrue(scan.contains("scanner.stopScan(callback)"));
    }
}
