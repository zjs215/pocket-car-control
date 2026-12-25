package com.otrong.carcontrol.phone;

import com.xiaomi.xms.wearable.exception.AppNotInstalledException;
import com.xiaomi.xms.wearable.exception.DeviceDisconnectedException;
import com.xiaomi.xms.wearable.exception.PermissionDeniedException;
import com.xiaomi.xms.wearable.exception.SignatureVerifyFailedException;
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class WearDiagnosticsTest {
    private interface UncheckedAidlBridge {
        void unregisterListener(String nodeId);
    }

    private static class RemoteException extends Exception {
        RemoteException(String message) {
            super(message);
        }
    }

    private static final class DeadObjectException extends RemoteException {
        DeadObjectException() {
            super(null);
        }

        DeadObjectException(String message) {
            super(message);
        }
    }

    /**
     * Reproduces Xiaomi Wearable SDK 1.4 {@code d$c.invoke}: {@code Method.invoke(target, args)} without
     * catching {@link InvocationTargetException}, causing {@link Proxy} to wrap every checked or unchecked
     * exception thrown by the AIDL stub into {@link UndeclaredThrowableException}.
     */
    private static Throwable invokeThroughXiaomiStyleDynamicProxy(Throwable targetFailure) {
        UncheckedAidlBridge target = nodeId -> {
            throw sneakyThrow(targetFailure);
        };
        UncheckedAidlBridge proxy = (UncheckedAidlBridge) Proxy.newProxyInstance(
                UncheckedAidlBridge.class.getClassLoader(),
                new Class<?>[]{UncheckedAidlBridge.class},
                (instance, method, args) -> method.invoke(target, args));
        try {
            proxy.unregisterListener("014818763");
            fail("Expected UndeclaredThrowableException from proxy");
            return null;
        } catch (Throwable caught) {
            assertTrue("Expected UndeclaredThrowableException, got " + caught,
                    caught instanceof UndeclaredThrowableException);
            return caught;
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable error) throws E {
        throw (E) error;
    }

    @Test public void describesKnownXiaomiSdkExceptionsClearly() {
        assertTrue(WearDiagnostics.describeSdkError(new AppNotInstalledException("app not installed"))
                .contains("AppNotInstalled"));
        assertTrue(WearDiagnostics.isMissingWearAppError(new AppNotInstalledException("app not installed")));
        assertTrue(WearDiagnostics.describeSdkError(new SignatureVerifyFailedException("fingerprint verify failed"))
                .contains("SignatureVerifyFailed"));
        assertTrue(WearDiagnostics.isMissingWearAppError(new SignatureVerifyFailedException("fingerprint verify failed")));
        assertFalse(WearDiagnostics.isMissingWearAppError(new PermissionDeniedException("permission denied")));
        assertFalse(WearDiagnostics.isMissingWearAppError(new DeviceDisconnectedException("device disconnected")));
        assertTrue(WearDiagnostics.describeSdkError(new PermissionDeniedException("permission denied"))
                .contains("PermissionDenied"));
        assertTrue(WearDiagnostics.describeSdkError(new DeviceDisconnectedException("device disconnected"))
                .contains("DeviceDisconnected"));
        assertEquals("IllegalStateException: service dead",
                WearDiagnostics.describeSdkError(new RuntimeException(new IllegalStateException("service dead"))));
    }

    @Test public void unwrapsDynamicProxyUndeclaredThrowableAndClassifiesBinderAndSdkErrors() {
        DeadObjectException deadBinder = new DeadObjectException();
        Throwable proxyDeadBinder = invokeThroughXiaomiStyleDynamicProxy(deadBinder);
        assertSame(deadBinder, WearDiagnostics.unwrap(proxyDeadBinder));
        assertTrue(WearDiagnostics.isReflectionProxyWrapper(proxyDeadBinder));
        assertTrue(WearDiagnostics.isDeadBinderError(proxyDeadBinder));
        assertTrue(WearDiagnostics.isRemoteBinderError(proxyDeadBinder));
        assertEquals("小米运动健康跨进程通道已断开 (DeadObjectException)",
                WearDiagnostics.describeSdkError(proxyDeadBinder));
        assertEquals("小米运动健康跨进程通道已断开 (DeadObjectException): frozen by power saver",
                WearDiagnostics.describeSdkError(
                        invokeThroughXiaomiStyleDynamicProxy(new DeadObjectException("frozen by power saver"))));

        RemoteException genericRemote = new RemoteException("binder transaction failed");
        Throwable proxyRemote = invokeThroughXiaomiStyleDynamicProxy(genericRemote);
        assertSame(genericRemote, WearDiagnostics.unwrap(proxyRemote));
        assertFalse(WearDiagnostics.isDeadBinderError(proxyRemote));
        assertTrue(WearDiagnostics.isRemoteBinderError(proxyRemote));
        assertEquals("RemoteException: binder transaction failed",
                WearDiagnostics.describeSdkError(proxyRemote));

        Throwable proxyMissingRpk = invokeThroughXiaomiStyleDynamicProxy(
                new AppNotInstalledException("rpk missing"));
        assertTrue(WearDiagnostics.isMissingWearAppError(proxyMissingRpk));
        assertTrue(WearDiagnostics.describeSdkError(proxyMissingRpk).contains("AppNotInstalled"));

        Throwable proxyNotRegistered = invokeThroughXiaomiStyleDynamicProxy(
                new IllegalStateException("you have not registered"));
        assertTrue(WearDiagnostics.isNotRegisteredListenerError(proxyNotRegistered));

        Throwable proxyAlreadyRegistered = invokeThroughXiaomiStyleDynamicProxy(
                new IllegalStateException("you have registered"));
        assertTrue(WearDiagnostics.isAlreadyRegisteredListenerError(proxyAlreadyRegistered));

        // Bare UndeclaredThrowableException(null) degrades safely without throwing NPE.
        UndeclaredThrowableException emptyUndeclared = new UndeclaredThrowableException(null);
        assertSame(emptyUndeclared, WearDiagnostics.unwrap(emptyUndeclared));
        assertEquals("UndeclaredThrowableException", WearDiagnostics.describeSdkError(emptyUndeclared));
    }

    @Test public void xiaomiListenerRemovalPolicyBreaksRetireDeadlockAndRebindsDeadBinder() {
        // Clean completion or "you have not registered" releases cleanly without warning.
        assertEquals(XiaomiLink.ListenerRemovalDisposition.CLEAN_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(null, 0, true));
        assertEquals(XiaomiLink.ListenerRemovalDisposition.CLEAN_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(
                        new IllegalStateException("you have not registered"), 1, true));
        assertEquals(XiaomiLink.ListenerRemovalDisposition.CLEAN_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(
                        invokeThroughXiaomiStyleDynamicProxy(new IllegalStateException("you have not registered")),
                        1,
                        true));

        // DeadObjectException through SDK 1.4 dynamic proxy immediately force-releases and triggers service rebind.
        Throwable proxyDeadBinder = invokeThroughXiaomiStyleDynamicProxy(new DeadObjectException());
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE_AND_REBIND,
                XiaomiLink.classifyListenerRemovalOutcome(proxyDeadBinder, 1, true));

        // Synchronous AIDL Parcel.readException() failures wrapped in UndeclaredThrowableException (e.g. NPE / IllegalArgumentException)
        // immediately force-release instead of trapping Xiaomi Watch S4 in permanent "正在恢复消息监听" loop.
        Throwable proxyRemoteNpe = invokeThroughXiaomiStyleDynamicProxy(new NullPointerException("stale session"));
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(proxyRemoteNpe, 1, true));

        // Disconnected / missing RPK errors on the old retired node immediately force-release.
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(
                        new DeviceDisconnectedException("watch disconnected"), 1, true));
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(
                        new AppNotInstalledException("uninstalled"), 1, true));

        // Generic async callback failure retries once, then force-releases on second failure so it never deadlocks.
        Exception genericUnregisterFailure = new Exception("unregisterMessageListener failed");
        assertEquals(XiaomiLink.ListenerRemovalDisposition.RETRY_LATER,
                XiaomiLink.classifyListenerRemovalOutcome(genericUnregisterFailure, 1, true));
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(
                        genericUnregisterFailure, XiaomiLink.MAX_RETIRE_FAILURES, true));

        // Closing the transport (active=false) always releases immediately so toggling off/on never strands listenerRetiring.
        assertEquals(XiaomiLink.ListenerRemovalDisposition.FORCE_RELEASE,
                XiaomiLink.classifyListenerRemovalOutcome(genericUnregisterFailure, 1, false));
    }

    @Test public void ownedSdkCallbackSlotGuardOnlyClearsXiaomiLinkOwnedListeners() {
        Set<OnMessageReceivedListener> owned = Collections.newSetFromMap(new WeakHashMap<>());
        OnMessageReceivedListener ours = (nodeId, bytes) -> {};
        OnMessageReceivedListener foreign = (nodeId, bytes) -> {};
        owned.add(ours);

        assertFalse(XiaomiLink.shouldClearOwnedCallbackSlot(null, owned));
        assertFalse(XiaomiLink.shouldClearOwnedCallbackSlot(foreign, owned));
        assertTrue(XiaomiLink.shouldClearOwnedCallbackSlot(ours, owned));
    }

    @Test public void compactsConnectedStatesWithoutHidingAuthOrErrors() {
        assertEquals("通信未启动", WearDiagnostics.compactLinkStatus("请在小米运动健康中确认设备授权", false));
        assertEquals("应用已连接", WearDiagnostics.compactLinkStatus("已收到手环消息", true));
        assertEquals("应用已连接", WearDiagnostics.compactLinkStatus("已收到穿戴设备消息", true));
        assertEquals("手表已连接", WearDiagnostics.compactLinkStatus("手表已连接（蓝牙直连）", true));
        assertEquals("设备已连接，等待打开腕上车控",
                WearDiagnostics.compactLinkStatus("手环已连接，等待打开腕上车控", true));
        assertEquals("请在小米运动健康中确认设备授权",
                WearDiagnostics.compactLinkStatus("请在小米运动健康中确认设备授权", true));
        assertEquals("设备授权超时，请检查小米运动健康后重试",
                WearDiagnostics.compactLinkStatus("设备授权超时，请检查小米运动健康后重试", true));
        assertTrue(WearDiagnostics.isWarningStatus("设备授权超时，请检查小米运动健康后重试"));
        assertFalse(WearDiagnostics.isWarningStatus("请在小米运动健康中确认设备授权"));
    }

    @Test public void formatsNodeLabelsAndDiagnosticExports() {
        assertEquals("Xiaomi Watch 6 (1234…cdef)",
                WearDiagnostics.formatNodeLabel("1234567890abcdef", "Xiaomi Watch 6"));
        assertEquals("node1", WearDiagnostics.formatNodeLabel("node1", ""));

        String report = WearDiagnostics.formatDiagnosticExport(
                "0.1.23",
                35,
                "Xiaomi 15",
                "服务包 com.mi.health · 小米运动健康 3.35.0",
                true,
                "设备授权超时，请检查小米运动健康后重试",
                true,
                false,
                List.of(new GarageApp.UiEvent(1_700_000_000_000L, "设备授权超时", "详情", true)));
        assertTrue(report.contains("口袋车控诊断信息"));
        assertTrue(report.contains("伴侣版本: 0.1.23"));
        assertTrue(report.contains("Android API 35 / Xiaomi 15"));
        assertTrue(report.contains("服务包 com.mi.health"));
        assertTrue(report.contains("[!] 设备授权超时 — 详情"));
    }

    @Test public void activeBluetoothWatchStatusIsNotHiddenByMissingRpkError() {
        assertEquals("手表已连接（蓝牙直连）", WearLink.combineStatus(
                "手表端未安装腕上车控 RPK 或包名不一致 (AppNotInstalled)",
                "手表已连接（蓝牙直连）",
                true));
        assertEquals("已收到手表消息", WearLink.combineStatus(
                "无法读取小米授权状态：DeviceDisconnected",
                "已收到手表消息",
                true));
        assertEquals("已收到穿戴设备消息", WearLink.combineStatus(
                "已收到手环消息",
                "手表已连接（蓝牙直连）",
                true));
        assertEquals("手环已连接，等待打开腕上车控", WearLink.combineStatus(
                "手环已连接，等待打开腕上车控",
                "手表已连接（蓝牙直连）",
                true));
        assertEquals("等待手表重连（蓝牙直连）", WearLink.combineStatus(
                "未检测到腕上车控 RPK（若用手表 APK 请忽略，AppNotInstalled）",
                "",
                false,
                true));
        assertEquals("等待穿戴连接（小米运动健康 / 蓝牙手表）", WearLink.combineStatus(
                "等待手环连接",
                "等待手表连接（蓝牙直连）",
                false,
                false));
        assertEquals("等待手表重连", WearDiagnostics.compactLinkStatus("等待手表重连（蓝牙直连）", true));
        assertFalse(WearDiagnostics.isWarningStatus("等待手表重连（蓝牙直连）"));
    }

    @Test public void normalizesCustomAndDefaultVehicleNames() {
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME, GarageApp.normalizeVehicleName(null));
        assertEquals(GarageApp.DEFAULT_VEHICLE_NAME, GarageApp.normalizeVehicleName("   "));
        assertEquals("星耀 8", GarageApp.normalizeVehicleName("  星耀 8  "));
        assertEquals("1234567890", GarageApp.normalizeVehicleName("123456789012345678901234567890"));
        assertEquals("一二三四五六七八九🚗", GarageApp.normalizeVehicleName("一二三四五六七八九🚗十"));
    }

    @Test public void formatsSanitizedDiagnosticBundleWithRedaction() {
        assertEquals("**:**:**:**:EE:FF [VIN_REDACTED]",
                WearDiagnostics.sanitizeText("AA:BB:CC:DD:EE:FF L6T79Z1E0PN123456"));
        BrandAdapter.Target findTarget = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 10, 2, "fr_kjck",
                "fp", "寻车", "", null, LynkWidgetIcons.Kind.FIND, 0);
        String snapshot = WearDiagnostics.formatWidgetSnapshot(
                BrandConfig.LYNKCO,
                true,
                true,
                true,
                Map.of(CarAction.LYNK_KJCK, new BrandAdapter.Control(findTarget, "")));
        String bundle = WearDiagnostics.formatSanitizedDiagnosticBundle(
                "0.4.4",
                35,
                "Xiaomi 15",
                "Vela",
                true,
                "应用已连接",
                true,
                false,
                snapshot,
                List.of(new ActionRouter.DispatchHistoryEntry(1_700_000_000_000L, "MI_HOME", "lynk_kjck", "dispatched", "已发送")),
                List.of(new CarProximityEngine.TransitionEntry(1_700_000_000_000L, "WAITING", "AWAY", "peer=AA:BB:CC:DD:EE:FF")),
                List.of(new GarageApp.UiEvent(1_700_000_000_000L, "连接", "L6T79Z1E0PN123456", false)));
        assertTrue(bundle.contains("口袋车控脱敏诊断包"));
        assertTrue(bundle.contains("品牌与小组件脱敏快照"));
        assertTrue(bundle.contains("slot=fr_kjck"));
        assertTrue(bundle.contains("category=寻车"));
        assertTrue(bundle.contains("MI_HOME | lynk_kjck -> dispatched"));
        assertTrue(bundle.contains("WAITING -> AWAY (peer=**:**:**:**:EE:FF)"));
        assertFalse(bundle.contains("AA:BB:CC:DD:EE:FF"));
        assertFalse(bundle.contains("L6T79Z1E0PN123456"));

        String invalidSnapshot = WearDiagnostics.formatWidgetSnapshot(
                BrandConfig.GALAXY, true, false, "energy_empty", false, Map.of());
        assertTrue(invalidSnapshot.contains("有效车况: false (energy_empty)"));

        String unboundSnapshot = WearDiagnostics.formatWidgetSnapshot(
                BrandConfig.GALAXY, false, false, "energy_empty", false, Map.of());
        assertTrue(unboundSnapshot.contains("有效车况: false | 允许车控: false"));
    }

    @Test public void autoModeWithoutMiFitnessSkipsWarningAndPollingWhileKeepingSppReady() {
        java.util.List<GarageApp.UiEvent> autoEvents = new java.util.ArrayList<>();
        XiaomiLink.ProbeDecision autoMissing = XiaomiLink.evaluateProbe(
                "",
                "未安装",
                WearDeviceMode.AUTO,
                (title, detail, warning) -> autoEvents.add(new GarageApp.UiEvent(1L, title, detail, warning)));
        assertEquals(WearTransport.Availability.MISSING_DEPENDENCY, autoMissing.availability());
        assertFalse(autoMissing.emitMissingWarning());
        assertFalse(autoMissing.startSdkPolling());
        assertTrue(autoEvents.isEmpty());
        assertTrue(autoMissing.environmentSummary().contains("未解析到穿戴服务"));

        // Classic Bluetooth SPP status stays unaffected and non-warning even while Vela is parked.
        String sppWaiting = WearLink.resolveCombinedStatus(
                "通信服务未启动", true, "等待手表连接（蓝牙直连）", true, false, false, false);
        assertEquals("等待手表连接（蓝牙直连）", sppWaiting);
        assertFalse(WearDiagnostics.isWarningStatus(sppWaiting));

        String sppInitial = WearLink.resolveCombinedStatus(
                "通信服务未启动", true, "", true, false, false, false);
        assertEquals("等待手表重连（蓝牙直连）", sppInitial);
        assertFalse(WearDiagnostics.isWarningStatus(sppInitial));
    }

    @Test public void explicitVelaModeWithoutMiFitnessEmitsOrangeWarningDiagnostic() {
        java.util.List<GarageApp.UiEvent> velaEvents = new java.util.ArrayList<>();
        XiaomiLink.ProbeDecision velaMissing = XiaomiLink.evaluateProbe(
                "",
                "未安装",
                WearDeviceMode.XIAOMI_VELA,
                (title, detail, warning) -> velaEvents.add(new GarageApp.UiEvent(1L, title, detail, warning)));
        assertEquals(WearTransport.Availability.MISSING_DEPENDENCY, velaMissing.availability());
        assertTrue(velaMissing.emitMissingWarning());
        assertFalse(velaMissing.startSdkPolling());
        assertEquals("等待安装小米运动健康", velaMissing.parkedStatus());
        assertFalse(WearDiagnostics.isWarningStatus(velaMissing.parkedStatus()));
        assertEquals(1, velaEvents.size());
        assertEquals("未检测到小米通信服务", velaEvents.get(0).title());
        assertTrue(velaEvents.get(0).warning());
        assertTrue(velaEvents.get(0).detail().contains("com.xiaomi.wearable.XMS_WEARABLE_SERVICE"));

        // When Mi Fitness service IS installed, AUTO mode enables SDK polling with info-only (warning=false) event.
        java.util.List<GarageApp.UiEvent> readyEvents = new java.util.ArrayList<>();
        XiaomiLink.ProbeDecision autoReady = XiaomiLink.evaluateProbe(
                "com.mi.health",
                "3.35.0",
                WearDeviceMode.AUTO,
                (title, detail, warning) -> readyEvents.add(new GarageApp.UiEvent(2L, title, detail, warning)));
        assertEquals(WearTransport.Availability.READY, autoReady.availability());
        assertFalse(autoReady.emitMissingWarning());
        assertTrue(autoReady.startSdkPolling());
        assertEquals(1, readyEvents.size());
        assertFalse(readyEvents.get(0).warning());
    }

    @Test public void pollWarningSuppressionAndLegacyPersistedWarningCleanup() {
        // Explicit XIAOMI_VELA mode always surfaces poll/bind warnings so genuine Vela users get actionable hints.
        assertTrue(XiaomiLink.shouldEmitPollWarning(WearDeviceMode.XIAOMI_VELA, false, false));
        assertTrue(XiaomiLink.shouldEmitPollWarning(WearDeviceMode.XIAOMI_VELA, true, false));

        // AUTO mode suppresses background Mi Fitness bind/poll timeouts unless a Vela wearable connected in this session.
        assertFalse(XiaomiLink.shouldEmitPollWarning(WearDeviceMode.AUTO, false, false));
        assertFalse(XiaomiLink.shouldEmitPollWarning(WearDeviceMode.AUTO, true, true));
        assertTrue(XiaomiLink.shouldEmitPollWarning(WearDeviceMode.AUTO, false, true));

        // Persisted pre-0.6.30 IllegalStateException false-alarm is always pruned on startup across all modes.
        GarageApp.UiEvent legacyFalseAlarm = new GarageApp.UiEvent(
                1_700_000_000_000L, "获取小米穿戴设备失败", XiaomiLink.LEGACY_TIMEOUT_DETAIL, true);
        assertTrue(XiaomiLink.isObsoletePersistedWarning(legacyFalseAlarm, WearDeviceMode.AUTO, false));
        assertTrue(XiaomiLink.isObsoletePersistedWarning(legacyFalseAlarm, WearDeviceMode.AUTO, true));
        assertTrue(XiaomiLink.isObsoletePersistedWarning(legacyFalseAlarm, WearDeviceMode.XIAOMI_VELA, true));

        // Persisted unresponsive Mi Fitness warnings in AUTO mode are pruned, while explicit XIAOMI_VELA keeps them.
        GarageApp.UiEvent unresponsiveWarn = new GarageApp.UiEvent(
                1_700_000_001_000L, "获取小米穿戴设备失败", XiaomiLink.SERVICE_UNRESPONSIVE_HINT, true);
        assertTrue(XiaomiLink.isObsoletePersistedWarning(unresponsiveWarn, WearDeviceMode.AUTO, true));
        assertFalse(XiaomiLink.isObsoletePersistedWarning(unresponsiveWarn, WearDeviceMode.XIAOMI_VELA, true));

        // Normal voice / control log entries are never touched.
        GarageApp.UiEvent voiceEvent = new GarageApp.UiEvent(
                1_700_000_002_000L, "已转交官方", "米家语音切换车锁", false);
        assertFalse(XiaomiLink.isObsoletePersistedWarning(voiceEvent, WearDeviceMode.AUTO, false));
    }

    @Test public void diagnosticSummaryIsolatesNonVelaModesAndNeverDuplicatesModePrefix() {
        String blueOsSummary = WearLink.formatDiagnosticSummary(
                WearDeviceMode.BLUEOS,
                "未解析到穿戴服务 (小米运动健康: 未安装)",
                "",
                true,
                "vivo WATCH 6 E67 (3E:67)",
                "等待蓝河手表打开腕上车控（打开表端后自动连接）",
                false,
                "未配对",
                "");
        assertEquals(
                "模式=blueos | 蓝河手表: vivo WATCH 6 E67 (3E:67) (等待蓝河手表打开腕上车控（打开表端后自动连接）)",
                blueOsSummary);
        assertFalse(blueOsSummary.contains("小米运动健康"));

        String zeppSummary = WearLink.formatDiagnosticSummary(
                WearDeviceMode.ZEPP_OS,
                "未解析到穿戴服务 (小米运动健康: 未安装)",
                "",
                false,
                "未绑定",
                "",
                true,
                "Amazfit Balance",
                "已连接");
        assertEquals("模式=zepp | 华米手表: Amazfit Balance (已连接)", zeppSummary);

        String androidWatchSummary = WearLink.formatDiagnosticSummary(
                WearDeviceMode.ANDROID_WATCH,
                "未检查",
                "等待手表连接（蓝牙直连）",
                false,
                "未绑定",
                "",
                false,
                "未配对",
                "");
        assertEquals("模式=android_watch | 安卓手表: 等待手表连接（蓝牙直连）", androidWatchSummary);

        String autoSummary = WearLink.formatDiagnosticSummary(
                WearDeviceMode.AUTO,
                "服务包 com.mi.health · 小米运动健康 3.35.0",
                "",
                false,
                "未绑定",
                "",
                false,
                "未配对",
                "");
        assertEquals("模式=auto | 服务包 com.mi.health · 小米运动健康 3.35.0", autoSummary);

        String zeppWithListener = WearLink.formatDiagnosticSummary(
                WearDeviceMode.ZEPP_OS,
                "未检查",
                "",
                false,
                "未绑定",
                "",
                false,
                "等待手表发起配对（免确认窗口已开启）",
                "已开启 90 秒配对窗口，请在手表打开「口袋车控」",
                "存活(127.0.0.1:45872)");
        assertTrue(zeppWithListener.contains("回环监听: 存活(127.0.0.1:45872)"));

        String peerSection = WearDiagnostics.formatWearablePeerSection(
                WearDeviceMode.ZEPP_OS,
                null,
                java.util.Collections.<String>emptyList(),
                "",
                false,
                "",
                false,
                "已开启 90 秒配对窗口，请在手表打开「口袋车控」",
                "存活 (127.0.0.1:45872 | bound=true | closed=false | ipv4Loopback=true | acceptAlive=true)");
        assertTrue(peerSection.contains("华米回环监听: 存活 (127.0.0.1:45872 | bound=true | closed=false | ipv4Loopback=true | acceptAlive=true)"));
    }
}
