package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static com.otrong.carcontrol.phone.ModuleRegistry.Wear.*;
import static com.otrong.carcontrol.phone.WearConnectionDiagnostics.*;
import static com.otrong.carcontrol.phone.WearConnectionDiagnostics.Verdict.*;
import static com.otrong.carcontrol.phone.WearConnectionReview.*;
import static com.otrong.carcontrol.phone.WearConnectionReview.Trigger.*;
import static com.otrong.carcontrol.phone.WearDeviceMode.*;
import static com.otrong.carcontrol.phone.WearStatusReplies.Phase.*;
import static org.junit.Assert.*;

public final class WearConnectionReviewTest {
    private final WearConnectionReview review = new WearConnectionReview();
    private final Signal band = new Signal(XIAOMI_VELA, VELA, "synthetic-private-id", false, false, WAITING, 0L);

    @Test public void onlyCurrentConfirmedSessionsCountAndAutoDoesNotMixTwoWatches() {
        var link = new WearLink(null, null, null, (session, data) -> {}, ignored -> {}, () -> {},
                (title, detail, warning) -> {});
        var watch = new WearTransport.Session(SPP, "watch", 1);
        var second = new WearTransport.Session(VELA, "band", 2);
        link.attachSession(watch, null);
        assertFalse(link.connectionSignal(AUTO, 10L).confirmed());
        link.confirm(watch);
        link.sessions().statusReplies.begin(watch, () -> {}).submitted();
        assertEquals(SUBMITTED, link.connectionSignal(AUTO, 10L).reply());
        assertFalse(link.connectionSignal(XIAOMI_VELA, 10L).confirmed());
        link.attachSession(second, null);
        link.sessions().recordInboundActivity(second, 10L);
        link.confirm(second);
        assertTrue(link.connectionSignal(AUTO, 10L).ambiguous());
        assertEquals(WAITING, link.connectionSignal(AUTO, 10L).reply());
        assertEquals(WAITING, link.connectionSignal(XIAOMI_VELA, 10L).reply());
        assertEquals(45_011L, link.connectionSignal(XIAOMI_VELA, 10L).expiresAtMs());
        // A raw packet that never reaches confirm() cannot extend the displayed handshake.
        link.sessions().recordInboundActivity(second, 45_010L);
        assertTrue(link.connectionSignal(XIAOMI_VELA, 45_010L).confirmed());
        assertFalse(link.connectionSignal(XIAOMI_VELA, 45_011L).confirmed());
        assertEquals(SUBMITTED, link.connectionSignal(AUTO, 45_011L).reply());
        link.attachSession(new WearTransport.Session(SPP, "watch", 3), null);
        assertFalse(link.connectionSignal(ANDROID_WATCH, 45_011L).confirmed());
    }

    @Test public void returningFromSettingsRunsOnceAndKeepsTheOriginalBlocker() {
        assertFalse(review.take(SETTINGS));
        review.begin(SETTINGS, band, "蓝牙已关闭");
        assertFalse(review.take(AUTHORIZATION));
        assertTrue(review.comparison(band, "蓝牙已关闭").isEmpty());
        assertTrue(review.take(SETTINGS));
        assertFalse(review.take(SETTINGS));
        assertTrue(review.comparison(band, "等待表端打开").contains("蓝牙已关闭 → 等待表端打开"));
        assertTrue(review.comparison(band, "手机已提交回复").contains("蓝牙已关闭 → 手机已提交回复"));
        assertFalse(band.toString().contains("synthetic-private-id"));
    }

    @Test public void cancelledAuthorizationIsNotSuccessAndResumeCannotConsumeItsResult() {
        review.begin(AUTHORIZATION, band, "等待设备授权");
        assertFalse(review.take(SETTINGS));
        assertTrue(review.take(AUTHORIZATION));
        assertFalse(review.take(AUTHORIZATION));
        assertTrue(review.comparison(band, "等待设备授权").contains("未变"));
        review.reset();
        assertTrue(review.comparison(band, "手机已提交回复").isEmpty());
    }

    @Test public void authorizationRefusalAndTimeoutAreActionableWithoutEchoingSdkErrors() {
        var facts = snapshot(true, true, true, true);
        for (String status : List.of("小米设备通信权限未授予", "设备授权未完成：private-sdk-value",
                "设备授权超时，请检查小米运动健康后重试")) {
            var diagnosis = evaluate(XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.VISIBLE,
                    status, true, false, facts);
            assertTrue(diagnosis.warning());
            assertTrue(diagnosis.detail().contains("授权小米设备通信"));
            assertFalse(diagnosis.headline().contains("private-sdk-value"));
            assertEquals(status.contains("超时") ? "设备授权超时" : "设备授权未完成",
                    finding(band, facts, diagnosis).stage());
            assertFalse(evaluate(XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.VISIBLE,
                    status, false, true, facts).warning());
        }
    }

    @Test public void aDifferentModeNodeChannelOrAmbiguousDeviceDiscardsTheComparisonPermanently() {
        for (var other : List.of(
                new Signal(AUTO, VELA, band.node(), false, true, SUBMITTED, 0L),
                new Signal(XIAOMI_VELA, VELA, "different", false, true, SUBMITTED, 0L),
                new Signal(XIAOMI_VELA, VELA, "", true, false, WAITING, 0L),
                new Signal(XIAOMI_VELA, VELA, "", false, false, WAITING, 0L))) {
            review.begin(SETTINGS, band, "等待设备授权");
            review.observe(other);
            assertTrue(review.take(SETTINGS)); // Re-read system settings, but drop the old device's result.
            assertTrue(review.comparison(band, "已收到车况请求").isEmpty());
        }
        var auto = new Signal(AUTO, VELA, "a", false, true, WAITING, 0L);
        review.begin(MANUAL, auto, "等待设备授权");
        assertTrue(review.comparison(new Signal(AUTO, SPP, "a", false, true, SUBMITTED, 0L),
                "手机已提交回复").isEmpty());
    }

    @Test public void emptyVelaListCanProgressToOneNewlyVisibleNodeWithoutAssumingADelivery() {
        var empty = new Signal(XIAOMI_VELA, VELA, "", false, false, WAITING, 0L);
        var facts = snapshot(true, true, true, true);
        var diagnosis = evaluate(XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.EMPTY, "", false, false, facts);
        var before = finding(empty, facts, diagnosis);
        assertTrue(before.stage().contains("设备列表为空"));
        assertTrue(before.detail().contains("小米运动健康"));
        review.begin(SETTINGS, empty, before.stage());
        assertTrue(review.take(SETTINGS));
        assertTrue(review.comparison(band, "等待设备授权").contains("设备列表为空 → 等待设备授权"));
        assertTrue(review.comparison(new Signal(XIAOMI_VELA, VELA, "other", false, true, SUBMITTED, 0L),
                "手机已提交回复").isEmpty());
    }

    @Test public void autoDoesNotCreditAnAndroidWatchForRepairingAnEmptyXiaomiChannel() {
        var empty = Signal.waiting(AUTO, XiaomiNodeDiscovery.Result.EMPTY, Set.of(), "");
        var watch = new Signal(AUTO, SPP, "watch", false, true, SUBMITTED, 0L);
        review.begin(SETTINGS, empty, "设备列表为空");
        assertTrue(review.take(SETTINGS));
        assertTrue(review.comparison(watch, "手机已提交回复").isEmpty());
        var direct = Signal.waiting(AUTO, XiaomiNodeDiscovery.Result.NO_SERVICE, Set.of(), "");
        assertNull(direct.channel());
        review.begin(SETTINGS, direct, "蓝牙已关闭");
        assertTrue(review.take(SETTINGS));
        assertTrue(review.comparison(watch, "手机已提交回复").contains("蓝牙已关闭 → 手机已提交回复"));
    }

    @Test public void aDisabledCompanionIsActionableEvenOnVivoAndDistinctFromBatteryPolicy() {
        var disabled = snapshot(true, true, false, false);
        for (WearDeviceMode mode : List.of(BLUEOS, XIAOMI_VELA, ZEPP_OS)) {
            var d = evaluate(mode, true, XiaomiNodeDiscovery.Result.NO_SERVICE, "", false, false, disabled);
            assertEquals(COMPANION_DISABLED, d.verdict());
            assertTrue(d.headline().contains("停用"));
            assertFalse(d.quickActionPackage().isEmpty());
        }
        var direct = evaluate(ANDROID_WATCH, true, XiaomiNodeDiscovery.Result.NO_SERVICE, "", false, false, disabled);
        assertEquals(WAITING_NON_VELA_CHANNEL, direct.verdict());
        assertNotEquals(COMPANION_DISABLED,
                evaluate(AUTO, true, XiaomiNodeDiscovery.Result.NO_SERVICE, "", false, false, disabled).verdict());
        assertEquals(WAITING_NON_VELA_CHANNEL, evaluate(BLUEOS, true, XiaomiNodeDiscovery.Result.INACTIVE,
                "", false, false, snapshot(true, true, true, false)).verdict());
    }

    @Test public void permissionDeniedIsNotMistakenForBluetoothOff() {
        assertEquals(BLUETOOTH_PERMISSION_MISSING, evaluate(ANDROID_WATCH, true, XiaomiNodeDiscovery.Result.INACTIVE,
                "", false, false, snapshot(false, false, true, true)).verdict());
        assertEquals(BLUETOOTH_DISABLED, evaluate(ANDROID_WATCH, true, XiaomiNodeDiscovery.Result.INACTIVE,
                "", false, false, snapshot(false, true, true, true)).verdict());
    }

    @Test public void aReEnabledButStoppedCompanionGivesOneNextStepAndDoesNotClaimRecovery() {
        var blue = new Signal(BLUEOS, BLUEOS_BLE, "", false, false, WAITING, 0L);
        var facts = snapshot(true, true, false, false);
        var before = evaluate(BLUEOS, true, XiaomiNodeDiscovery.Result.INACTIVE, "", false, false, facts);
        assertFalse(finding(blue, facts, before).launchCompanion());
        review.begin(SETTINGS, blue, finding(blue, facts, before).stage());
        assertTrue(review.take(SETTINGS));
        var stopped = new RuntimeSnapshot(true, true, List.of(), null,
                new CompanionAppSnapshot(VIVO_HEALTH_PACKAGE, "vivo 运动健康", true, "1", 1,
                        false, true, true), null, List.of(), false, "", "");
        var diag = evaluate(BLUEOS, true, XiaomiNodeDiscovery.Result.INACTIVE, "", false, false, stopped);
        var result = finding(blue, stopped, diag);
        assertTrue(result.launchCompanion());
        assertTrue(review.comparison(blue, result.stage()).contains("停用 → 请打开伴侣应用"));
        assertTrue(result.guidance().contains("vivo 运动健康"));
        assertFalse(result.guidance().contains("gatt"));
        assertFalse(result.guidance().contains("无限制"));
        var batteryOnly = new RuntimeSnapshot(true, true, List.of(), null,
                new CompanionAppSnapshot(VIVO_HEALTH_PACKAGE, "vivo 运动健康", true, "1", 1,
                        false, true, false), null, List.of(), false, "", "");
        var batteryDiag = evaluate(BLUEOS, true, XiaomiNodeDiscovery.Result.INACTIVE, "", false, false, batteryOnly);
        var battery = finding(blue, batteryOnly, batteryDiag);
        assertFalse(battery.launchCompanion());
        assertNotEquals(battery.stage(), result.stage());
        assertTrue(battery.guidance().contains("后台运行"));
    }

    @Test public void rawConnectedLabelCannotEstablishAHandshakeAndSubmissionCannotClaimDisplay() {
        var facts = snapshot(true, true, true, true);
        var diagnosis = evaluate(XIAOMI_VELA, true, XiaomiNodeDiscovery.Result.VISIBLE,
                "应用已连接", false, false, facts);
        assertTrue(finding(band, facts, diagnosis).stage().contains("等待"));
        for (var phase : WearStatusReplies.Phase.values()) {
            var signal = new Signal(XIAOMI_VELA, VELA, band.node(), false, true, phase, 10L);
            var result = finding(signal, facts, diagnosis);
            assertTrue(result.detail().contains("已收到表端"));
            assertFalse(result.detail().contains("已送达"));
            assertFalse(result.detail().contains("synthetic-private-id"));
            if (phase == SUBMITTED) {
                assertTrue(result.stage().contains("提交"));
                assertTrue(result.detail().contains("表端"));
            } else if (phase == FAILED) {
                assertTrue(result.stage().contains("失败"));
            } else {
                assertFalse(result.stage().contains("提交"));
            }
        }
    }

    private static RuntimeSnapshot snapshot(boolean bluetooth, boolean permission, boolean enabled, boolean unrestricted) {
        return new RuntimeSnapshot(bluetooth, permission, List.of(),
                new CompanionAppSnapshot(MI_HEALTH_PACKAGE, "小米运动健康", true, "1", 1, unrestricted, enabled, false),
                new CompanionAppSnapshot(VIVO_HEALTH_PACKAGE, "vivo 运动健康", true, "1", 1, unrestricted, enabled, false),
                new CompanionAppSnapshot(ZEPP_PACKAGE, "Zepp", true, "1", 1, unrestricted, enabled, false),
                List.of(), false, "", "", VendorKeepAlive.RomFamily.VIVO_ORIGINOS);
    }
}
