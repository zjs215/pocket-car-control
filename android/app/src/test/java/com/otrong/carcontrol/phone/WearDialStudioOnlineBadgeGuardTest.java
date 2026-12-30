package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WearDialStudioOnlineBadgeGuardTest {

    @Test
    public void expiredVelaSessionShowsPendingHandshakeInsteadOfFalseOnlineWhileKeepingSppAndBlueOsActive() {
        final AtomicReference<WearLink> linkRef = new AtomicReference<WearLink>();
        WearLink link = new WearLink(
                null,
                null,
                null,
                (session, payload) -> linkRef.get().confirm(session),
                ignored -> {},
                () -> {},
                (title, detail, warning) -> {});
        linkRef.set(link);

        List<String> band9NfcPeer = Collections.singletonList("小米手环9 NFC版 · 小米运动健康");

        // 1. Xiaomi Band 9 NFC opens Vela app at t = 10s -> active session -> online badge & immediate sync receipt
        link.deliverInbound(
                ModuleRegistry.Wear.VELA,
                "band9nfc-node",
                "{\"id\":\"1\",\"type\":\"hello\",\"lite\":true,\"screen\":\"capsule\"}".getBytes(StandardCharsets.UTF_8),
                10_000L);
        assertTrue(link.hasConfirmedSessions());
        assertTrue(link.hasActiveWearSessions(10_000L));
        String activeBadge = WearDialStudioModel.formatOnlineSyncBadge(
                band9NfcPeer, link.hasActiveWearSessions(10_000L));
        assertTrue("Expected online badge while Vela app is active: " + activeBadge, activeBadge.contains("表端在线"));
        assertEquals(
                "已保存，已同步至手机座舱与 小米手环9 NFC版 · 小米运动…",
                WearDialStudioModel.buildSaveReceipt(band9NfcPeer, link.hasActiveWearSessions(10_000L)));

        // 2. Band exits via $app.exit() without onDisconnect: after 45s window (t = 55_001ms),
        //    hasConfirmedSessions() stays true, but hasActiveWearSessions() is false -> must NOT show false "表端在线"
        assertTrue(link.hasConfirmedSessions());
        assertFalse(link.hasActiveWearSessions(55_001L));
        String expiredBadge = WearDialStudioModel.formatOnlineSyncBadge(
                band9NfcPeer, link.hasActiveWearSessions(55_001L));
        assertFalse("Expired Vela session must never display false online badge: " + expiredBadge,
                expiredBadge.contains("表端在线"));
        assertTrue("Expected pending handshake badge after 45s inactivity: " + expiredBadge,
                expiredBadge.contains("待打开腕上车控握手后同步"));
        assertEquals(
                "已保存至手机座舱（打开穿戴端腕上车控后自动同步）",
                WearDialStudioModel.buildSaveReceipt(band9NfcPeer, link.hasActiveWearSessions(55_001L)));

        // 3. Persistent connection transports (SPP / BLUEOS_BLE / ZEPP_LOOPBACK) remain active while confirmed
        WearTransport.Session sppWatch = new WearTransport.Session(ModuleRegistry.Wear.SPP, "watch-s4", 77L);
        link.attachSession(sppWatch, null);
        link.confirm(sppWatch);
        assertTrue(link.hasActiveWearSessions(3_600_000L));
    }

    @Test
    public void wearDialStudioDialogDelegatesReadySyncSessionToHasActiveWearSessionOnly() throws IOException {
        File sourceFile = resolveDialogSourceFile();
        assertTrue("Missing WearDialStudioDialog.java at " + sourceFile.getAbsolutePath(), sourceFile.isFile());
        String src = readUtf8File(sourceFile);

        int methodIdx = src.indexOf("private boolean hasReadyWearSyncSession()");
        assertTrue("hasReadyWearSyncSession() must exist in WearDialStudioDialog.java", methodIdx >= 0);
        int closeBraceIdx = src.indexOf('}', methodIdx);
        assertTrue("Malformed hasReadyWearSyncSession() block", closeBraceIdx > methodIdx);

        String methodBody = src.substring(methodIdx, closeBraceIdx + 1);
        assertTrue(
                "hasReadyWearSyncSession() must delegate to app.hasActiveWearSession(): " + methodBody,
                methodBody.contains("return app.hasActiveWearSession();"));
        assertFalse(
                "hasReadyWearSyncSession() must not short-circuit on stale hasConfirmedSessions(): " + methodBody,
                methodBody.contains("hasConfirmedSessions"));
    }

    private static File resolveDialogSourceFile() {
        String[] candidates = new String[] {
                "src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java"
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return f;
            }
        }
        return new File(candidates[0]);
    }

    private static String readUtf8File(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        FileInputStream fis = new FileInputStream(file);
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8));
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        } finally {
            fis.close();
        }
        return sb.toString();
    }
}
