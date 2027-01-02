package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.huawei.wearengine.WearEngineException;
import com.huawei.wearengine.common.WearEngineErrorCode;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class HuaweiWearEngineLinkTest {

    private static final String TEST_WATCH_CERT =
            "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    private static SharedPreferences mapBackedPrefs(Map<String, String> store) {
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("putString".equals(name)) {
                        if (args[1] == null) store.remove((String) args[0]);
                        else store.put((String) args[0], (String) args[1]);
                        return proxy;
                    }
                    if ("remove".equals(name)) {
                        store.remove((String) args[0]);
                        return proxy;
                    }
                    if ("clear".equals(name)) {
                        store.clear();
                        return proxy;
                    }
                    if ("commit".equals(name)) return true;
                    return null;
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    if ("getString".equals(nameOf(method.getName()))) {
                        String val = store.get((String) args[0]);
                        return val != null ? val : args[1];
                    }
                    if ("edit".equals(method.getName())) return editor;
                    return null;
                });
    }

    private static String nameOf(String s) {
        return s;
    }

    private static final class FakeSdkGateway implements HuaweiWearEngineLink.SdkGateway {
        boolean healthInstalled = true;
        boolean permissionGranted = false;
        List<HuaweiWearEngineLink.DeviceInfo> devices = Collections.<HuaweiWearEngineLink.DeviceInfo>emptyList();
        int pingCode = WearEngineErrorCode.ERROR_CODE_P2P_WATCH_APP_RUNNING;
        String registeredIdentity;
        String sentIdentity;
        Consumer<byte[]> inboundSink;
        Consumer<Boolean> monitorSink;
        final List<byte[]> sentDataPackets = new ArrayList<>();
        final List<Consumer<Integer>> pendingFileCallbacks = new ArrayList<>();
        final List<byte[]> sentFileContents = new ArrayList<>();
        boolean released;

        @Override public boolean isHealthInstalled() { return healthInstalled; }

        @Override public void bindService(Runnable onServiceConnect, Runnable onServiceDisconnect) {}

        @Override
        public void checkDeviceManagerPermission(Consumer<Boolean> onResult, Consumer<Exception> onError) {
            onResult.accept(permissionGranted);
        }

        @Override
        public void requestDeviceManagerPermission(Runnable onGranted, Runnable onCancelled, Consumer<Exception> onError) {
            permissionGranted = true;
            onGranted.run();
        }

        @Override
        public void queryBondedDevices(Consumer<List<HuaweiWearEngineLink.DeviceInfo>> onResult, Consumer<Exception> onError) {
            onResult.accept(devices);
        }

        @Override
        public void subscribeConnectionMonitor(String deviceUuid, Consumer<Boolean> onConnectionChanged) {
            this.monitorSink = onConnectionChanged;
        }

        @Override
        public void registerP2pReceiver(String deviceUuid, String watchPkg, String watchCertSha256,
                                        Consumer<byte[]> onDataPacket, Runnable onRegistered, Consumer<Exception> onError) {
            registeredIdentity = watchCertSha256;
            this.inboundSink = onDataPacket;
            onRegistered.run();
        }

        @Override
        public void pingWatchApp(String deviceUuid, String watchPkg, Consumer<Integer> onPingCode, Consumer<Exception> onError) {
            onPingCode.accept(pingCode);
        }

        @Override
        public void sendDataPacket(String deviceUuid, String watchPkg, String watchCertSha256,
                                   byte[] packet, Consumer<Integer> onResultCode, Consumer<Exception> onError) {
            sentIdentity = watchCertSha256;
            sentDataPackets.add(packet);
            onResultCode.accept(WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS);
        }

        @Override
        public void sendFilePacket(String deviceUuid, String watchPkg, String watchCertSha256,
                                   File file, Consumer<Integer> onResultCode, Consumer<Exception> onError) {
            try {
                sentFileContents.add(Files.readAllBytes(file.toPath()));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            pendingFileCallbacks.add(onResultCode);
        }

        @Override public void releaseAll() {
            released = true;
            inboundSink = null;
        }
    }

    @Test
    public void liteIdentityProbeAndRebindRejectOldCallbacks() throws Exception {
        org.junit.Assume.assumeFalse(BuildConfig.HUAWEI_LITE_PEER_ID.isEmpty());
        Map<String, String> store = new HashMap<>();
        SharedPreferences prefs = mapBackedPrefs(store);
        FakeSdkGateway sdk = new FakeSdkGateway();
        sdk.permissionGranted = true;
        sdk.devices = Collections.singletonList(new HuaweiWearEngineLink.DeviceInfo("sample", "GT", "GT", true, true));
        List<String> received = new ArrayList<>();
        List<Runnable> timers = new ArrayList<>();
        HuaweiWearEngineLink link = new HuaweiWearEngineLink(null, prefs, Runnable::run,
                (task, delay) -> timers.add(task), timers::remove,
                (node, bytes) -> received.add(new String(bytes, StandardCharsets.UTF_8)),
                node -> {}, () -> {}, (title, detail, warn) -> {}, sdk, () -> 100L, tempFolder.newFolder());
        List<String> results = new ArrayList<>();
        link.probePhoneToWatch(results::add);
        assertTrue(sdk.sentDataPackets.isEmpty());
        link.connect();
        String identity = sdk.registeredIdentity;
        assertEquals(BuildConfig.HUAWEI_LITE_PEER_ID, identity);
        String prefix = HuaweiWearConfig.watchPackageName() + "_";
        assertTrue(identity.startsWith(prefix));
        byte[] point = java.util.Base64.getDecoder().decode(identity.substring(prefix.length()));
        assertEquals(65, point.length);
        assertEquals(4, point[0]);
        link.probePhoneToWatch(results::add);
        assertEquals(identity, sdk.sentIdentity);
        assertTrue(new String(sdk.sentDataPackets.get(0), StandardCharsets.UTF_8).contains("phone_probe"));
        assertTrue(results.get(1).contains("手机发送成功"));
        timers.get(timers.size() - 1).run();
        assertEquals(2, results.size());
        Consumer<byte[]> stale = sdk.inboundSink;
        store.put(HuaweiWearConfig.PREF_PEER_MODE, "sha");
        link.reconnect();
        assertEquals(BuildConfig.HUAWEI_WATCH_CERT_SHA256, sdk.registeredIdentity);
        byte[] hello = "{\"type\":\"hello\"}".getBytes(StandardCharsets.UTF_8);
        stale.accept(hello);
        assertTrue(received.isEmpty());
        sdk.inboundSink.accept(hello);
        assertEquals(1, received.size());
        store.remove(HuaweiWearConfig.PREF_PEER_MODE);
        store.put(HuaweiWearConfig.PREF_WATCH_CERT_SHA256, TEST_WATCH_CERT);
        link.reconnect();
        assertEquals(TEST_WATCH_CERT, sdk.registeredIdentity);
        link.close();
    }

    @Test
    public void handlesAuthorizationDiscoveryMultiChunkDataAndSerialFileQueue() throws Exception {
        Map<String, String> backing = new HashMap<>();
        backing.put(HuaweiWearConfig.PREF_WATCH_CERT_SHA256, TEST_WATCH_CERT);
        SharedPreferences prefs = mapBackedPrefs(backing);
        FakeSdkGateway sdk = new FakeSdkGateway();
        sdk.devices = Collections.singletonList(new HuaweiWearEngineLink.DeviceInfo(
                "gt6-uuid-01", "HUAWEI WATCH GT 6", "GT6-B19", true, true));

        List<String> inboundMessages = new ArrayList<>();
        List<String> disconnectedNodes = new ArrayList<>();
        File stagingDir = tempFolder.newFolder("huawei_files");

        HuaweiWearEngineLink link = new HuaweiWearEngineLink(
                null,
                prefs,
                Runnable::run,
                (task, delay) -> {},
                task -> {},
                (node, data) -> inboundMessages.add(node + "|" + new String(data, StandardCharsets.UTF_8)),
                disconnectedNodes::add,
                () -> {},
                (title, detail, warn) -> {},
                sdk,
                () -> 10_000L,
                stagingDir);

        link.connect();
        assertTrue(link.canAuthorize());
        assertEquals("请点击授权华为穿戴通信", link.status());

        // Authorize -> auto-discovers GT6, registers P2P receiver, and pings watch
        link.authorize();
        assertFalse(link.canAuthorize());
        assertTrue(link.isConnected());
        assertEquals(Collections.singletonList("HUAWEI WATCH GT 6 · 华为运动健康"), link.connectedDevices());

        // Multi-chunk inbound from watch
        String watchHello = "{\"id\":\"h1\",\"type\":\"hello\",\"bandApp\":\"0.1.0\",\"protocol\":2,\"note\":\""
                + repeatText("腕上车控", 260) + "\"}";
        List<byte[]> watchFrames = HuaweiFrameCodec.encodeOutbound(watchHello, "w_1");
        assertTrue(watchFrames.size() >= 2);
        for (byte[] frame : watchFrames) {
            sdk.inboundSink.accept(frame);
        }
        assertEquals(1, inboundMessages.size());
        assertEquals("huawei:gt6-uuid-01|" + watchHello, inboundMessages.get(0));
        assertEquals("已收到手表消息", link.status());

        // Multi-chunk outbound from phone
        String largeReply = "{\"id\":\"r1\",\"type\":\"reply\",\"status\":\"ready\",\"payload\":\""
                + repeatText("车况数据", 260) + "\"}";
        AtomicReference<String> sendError = new AtomicReference<>("");
        link.send("huawei:gt6-uuid-01", largeReply, sendError::set);
        assertEquals("", sendError.get());
        assertTrue(sdk.sentDataPackets.size() >= 2);
        HuaweiFrameCodec.Assembler verifyOut = new HuaweiFrameCodec.Assembler();
        byte[] joinedOut = null;
        for (byte[] pkt : sdk.sentDataPackets) {
            joinedOut = verifyOut.accept(pkt, 11_000L);
        }
        assertEquals(largeReply, new String(joinedOut, StandardCharsets.UTF_8));

        // Single-threaded serial MESSAGE_TYPE_FILE queue (car image + wallpaper never overlap)
        byte[] carPng = new byte[]{1, 2, 3, 4, 5};
        byte[] themePng = new byte[]{9, 8, 7, 6};
        AtomicBoolean firstDone = new AtomicBoolean(false);
        AtomicBoolean secondDone = new AtomicBoolean(false);
        assertTrue(link.enqueueFileTransfer("huawei:gt6-uuid-01", "pcc_car_abc12345.png", carPng, firstDone::set));
        assertTrue(link.enqueueFileTransfer("huawei:gt6-uuid-01", "pcc_theme_ridge_v1_day.png", themePng, secondDone::set));

        // Only first file should be in flight right now
        assertEquals(1, sdk.pendingFileCallbacks.size());
        assertArrayEquals(carPng, sdk.sentFileContents.get(0));
        assertFalse(firstDone.get());
        assertFalse(secondDone.get());

        // Complete first file -> second file drains automatically
        sdk.pendingFileCallbacks.get(0).accept(WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS);
        assertTrue(firstDone.get());
        assertEquals(2, sdk.pendingFileCallbacks.size());
        assertArrayEquals(themePng, sdk.sentFileContents.get(1));

        sdk.pendingFileCallbacks.get(1).accept(WearEngineErrorCode.ERROR_CODE_COMM_SUCCESS);
        assertTrue(secondDone.get());
        assertEquals(0, stagingDir.listFiles() == null ? 0 : stagingDir.listFiles().length);

        link.close();
        assertTrue(sdk.released);
        assertEquals(Collections.singletonList("huawei:gt6-uuid-01"), disconnectedNodes);
    }

    private static String repeatText(String unit, int count) {
        StringBuilder sb = new StringBuilder(unit.length() * count);
        for (int i = 0; i < count; i++) {
            sb.append(unit);
        }
        return sb.toString();
    }

    @Test
    public void stageWatch5SelectsAppIdentifierAndPersistsDeviceModel() throws Exception {
        String stageAppId = "6918705744784779150";
        Map<String, String> backing = new HashMap<String, String>();
        backing.put(HuaweiWearConfig.PREF_WATCH_APP_IDENTIFIER, stageAppId);
        backing.put(HuaweiWearConfig.PREF_WATCH_CERT_SHA256, TEST_WATCH_CERT);
        SharedPreferences prefs = mapBackedPrefs(backing);

        FakeSdkGateway sdk = new FakeSdkGateway();
        sdk.permissionGranted = true;
        sdk.devices = Collections.singletonList(new HuaweiWearEngineLink.DeviceInfo(
                "w5-uuid-01", "HUAWEI WATCH 5-A3F", "RTS-AL00", true, true));

        List<String> diagLogs = new ArrayList<String>();
        HuaweiWearEngineLink link = new HuaweiWearEngineLink(
                null,
                prefs,
                Runnable::run,
                (task, delay) -> {},
                task -> {},
                (node, data) -> {},
                node -> {},
                () -> {},
                (title, detail, warn) -> diagLogs.add(title + ":" + detail),
                sdk,
                () -> 20_000L,
                tempFolder.newFolder("huawei_stage_files"));

        link.connect();
        assertTrue(link.isConnected());
        assertEquals(stageAppId, sdk.registeredIdentity);
        assertEquals("RTS-AL00", backing.get(HuaweiWearConfig.PREF_LAST_DEVICE_MODEL));
        assertTrue(diagLogs.toString().contains("AppID · 监听注册成功"));

        List<String> probeOut = new ArrayList<String>();
        link.probePhoneToWatch(probeOut::add);
        assertEquals(stageAppId, sdk.sentIdentity);
        assertEquals(1, probeOut.size());
        assertTrue(probeOut.get(0).contains("手机发送成功"));
        link.close();
    }

    @Test
    public void mapsHuaweiErrorCodesToActionableChineseGuidance() {
        int code8 = HuaweiWearEngineLink.extractErrorCode(
                new WearEngineException(WearEngineErrorCode.ERROR_CODE_SCOPE_UNAUTHORIZED));
        assertEquals(WearEngineErrorCode.ERROR_CODE_SCOPE_UNAUTHORIZED, code8);
        assertTrue(HuaweiWearEngineLink.describeHuaweiErrorCode(code8, null).contains("v3 签名指纹"));
        assertTrue(HuaweiWearEngineLink.describeHuaweiErrorCode(
                WearEngineErrorCode.ERROR_CODE_HEALTH_NOT_AUTO_START, null).contains("后台弹出界面"));
    }
}
