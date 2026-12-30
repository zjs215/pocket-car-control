package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests verifying that in-app downloads and system PackageInstaller
 * handoffs for {@code 车控安装助手} (and companion APK updates) accurately classify timeouts
 * and guide users directly to Quark Netdisk without relying on Robolectric or Java 11+ APIs.
 */
public final class InstallerTimeoutQuarkRedirectTest {

    @Test
    public void timeoutErrorAndExceptionDetectionCoversSocketDeadlineAndSuppressedChains() {
        assertTrue(AppUpdater.isTimeoutError("网络连接超时"));
        assertTrue(AppUpdater.isTimeoutError("Read timed out"));
        assertTrue(AppUpdater.isTimeoutError("connect TIMEOUT after 10000ms"));
        assertFalse(AppUpdater.isTimeoutError("安装包 SHA-256 校验未通过"));
        assertFalse(AppUpdater.isTimeoutError("已取消下载"));
        assertFalse(AppUpdater.isTimeoutError(""));
        assertFalse(AppUpdater.isTimeoutError(null));

        assertTrue(AppUpdater.isTimeoutException(new SocketTimeoutException("connect timed out")));
        assertTrue(AppUpdater.isTimeoutException(new TimeoutException("deadline exceeded")));
        assertTrue(AppUpdater.isTimeoutException(new IOException("下载失败", new SocketTimeoutException())));
        assertTrue(AppUpdater.isTimeoutException(new InterruptedIOException("operation timed out")));
        assertFalse(AppUpdater.isTimeoutException(new InterruptedIOException("thread interrupted")));
        assertFalse(AppUpdater.isTimeoutException(new InterruptedException("cancelled")));

        IOException primary = new IOException("GitHub 下载不可用");
        primary.addSuppressed(new IOException("镜像读取超时"));
        assertTrue(AppUpdater.isTimeoutException(primary));

        assertFalse(AppUpdater.isTimeoutException(new IOException("HTTP 404")));
        assertFalse(AppUpdater.isTimeoutException(null));
    }

    @Test
    public void systemInstallWatchdogDetectsStalledInstallerSessionDeterministically() {
        long t0 = 10_000L;
        long window = AppUpdateController.INSTALLER_SYSTEM_INSTALL_TIMEOUT_MS;
        assertEquals(45_000L, window);

        // Before deadline: do not prompt timeout
        assertFalse(AppUpdater.hasSystemInstallTimedOut(true, false, t0, t0 + 44_999L, window));
        // At/after deadline while still not installed: prompt Quark fallback
        assertTrue(AppUpdater.hasSystemInstallTimedOut(true, false, t0, t0 + 45_000L, window));
        assertTrue(AppUpdater.hasSystemInstallTimedOut(true, false, t0, t0 + 90_000L, window));
        // Already installed: never prompt timeout
        assertFalse(AppUpdater.hasSystemInstallTimedOut(true, true, t0, t0 + 60_000L, window));
        // Not awaiting installer: never prompt timeout
        assertFalse(AppUpdater.hasSystemInstallTimedOut(false, false, t0, t0 + 60_000L, window));
        // Uninitialized start timestamp or clock anomaly
        assertFalse(AppUpdater.hasSystemInstallTimedOut(true, false, 0L, 60_000L, window));
        assertFalse(AppUpdater.hasSystemInstallTimedOut(true, false, t0, t0 - 1L, window));
    }

    @Test
    public void failureTitlesAndMessagesGuideUsersToQuarkNetdisk() {
        assertEquals("安装助手下载超时", AppUpdater.formatDownloadFailureTitle(true, true));
        assertEquals("安装助手下载未完成", AppUpdater.formatDownloadFailureTitle(true, false));
        assertEquals("安装包下载超时", AppUpdater.formatDownloadFailureTitle(false, true));
        assertEquals("下载或校验未完成", AppUpdater.formatDownloadFailureTitle(false, false));

        String installerTimeoutMsg = AppUpdater.formatDownloadFailureMessage("网络连接超时", true, true);
        assertTrue(installerTimeoutMsg.contains("网络连接超时"));
        assertTrue(installerTimeoutMsg.contains("夸克网盘"));
        assertTrue(installerTimeoutMsg.contains("车控安装助手"));

        String phoneTimeoutMsg = AppUpdater.formatDownloadFailureMessage("Read timed out", false, true);
        assertTrue(phoneTimeoutMsg.contains("夸克网盘"));
        assertTrue(phoneTimeoutMsg.contains("口袋车控"));

        String sysInstallTimeoutMsg = AppUpdater.formatInstallerSystemInstallTimeoutMessage();
        assertTrue(sysInstallTimeoutMsg.contains("夸克网盘"));
        assertTrue(sysInstallTimeoutMsg.contains("车控安装助手"));
    }

    @Test
    public void appUpdateControllerWiresDirectQuarkFallbackForDownloadAndInstallTimeouts() throws IOException {
        assertEquals("https://pan.quark.cn/s/d3dd8ef1cf7a", BrandCatalog.QUARK_SHARE_URL);

        File controllerFile = resolvePhoneSourceFile("AppUpdateController.java");
        String src = readUtf8(controllerFile);

        assertTrue(src.contains("openQuarkShare()"));
        assertTrue(src.contains("BrandCatalog.QUARK_SHARE_URL"));
        assertTrue(src.contains("跳转夸克网盘"));
        assertTrue(src.contains("安装助手安装超时"));
        assertTrue(src.contains("main.removeCallbacks(installerSystemInstallWatchdog)"));
    }

    private static File resolvePhoneSourceFile(String fileName) {
        String[] candidates = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "app/src/main/java/com/otrong/carcontrol/phone/" + fileName,
                "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName
        };
        for (int i = 0; i < candidates.length; i++) {
            File f = new File(candidates[i]);
            if (f.isFile()) {
                return f;
            }
        }
        throw new AssertionError("Cannot locate " + fileName + " from " + new File(".").getAbsolutePath());
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
