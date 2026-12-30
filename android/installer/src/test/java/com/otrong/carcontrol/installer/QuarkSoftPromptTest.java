package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class QuarkSoftPromptTest {
    @Test
    public void urlForSourceSanitizesAndAppendsParam() {
        assertEquals("https://otrong.com/quark?src=installer_share",
                QuarkSoftPrompt.urlForSource(QuarkSoftPrompt.SRC_SHARE));
        assertEquals("https://otrong.com/quark?src=installer_first_install",
                QuarkSoftPrompt.urlForSource("Installer First Install!"));
        assertEquals("https://otrong.com/quark?src=direct",
                QuarkSoftPrompt.urlForSource("   "));
        assertEquals("https://pan.quark.cn/s/d3dd8ef1cf7a",
                QuarkSoftPrompt.directRescueUrl());
    }

    @Test
    public void detectsMajorAndMinorUpgradesOnly() {
        assertTrue(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.6.3", "0.7.0"));
        assertTrue(QuarkSoftPrompt.isMajorOrMinorUpgrade("v0.7.5", "v1.0.0"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.7.4", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.7.5", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.8.0", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("", "0.7.5"));
    }

    @Test
    public void evaluatesFirstInstallCooldownAndDismiss() {
        long t0 = 1_700_000_000_000L;
        assertEquals(QuarkSoftPrompt.Trigger.FIRST_INSTALL,
                QuarkSoftPrompt.evaluate(false, 0L, "", "", "0.7.5", t0));

        // Permanent dismiss always suppresses.
        assertNull(QuarkSoftPrompt.evaluate(true, 0L, "", "", "0.7.5", t0));

        // Same version never re-prompts.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.7.5", "0.7.5", "0.7.5",
                t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));

        // Patch bump never prompts.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.7.4", "0.7.4", "0.7.5",
                t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));

        // Major/minor bump inside cooldown window is suppressed.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.6.3", "0.6.3", "0.7.0",
                t0 + 1000L));

        // Major/minor bump after cooldown window is allowed.
        assertEquals(QuarkSoftPrompt.Trigger.MAJOR_UPDATE,
                QuarkSoftPrompt.evaluate(false, t0, "0.6.3", "0.6.3", "0.7.0",
                        t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));
    }

    @Test
    public void shareTextContainsAttributedQuarkUrl() {
        String text = QuarkSoftPrompt.shareText();
        assertTrue(text.contains("https://otrong.com/quark?src=installer_share"));
        assertTrue(text.contains("先保存整包再下载安装"));
    }

    @Test
    public void timeoutClassificationCoversPhoneSelfBandAndWatchWithoutFalsePositives() {
        // 1. Phone app online download timeout / missing online manifest fallback
        QuarkSoftPrompt.TimeoutGuide phoneDl = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.PHONE_APP,
                false,
                "",
                new InstallFailure("新版 phone-v1.1.5 下载或校验失败。读取已停止或超时",
                        new SocketTimeoutException("Read timed out")));
        assertNotNull(phoneDl);
        assertEquals(QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT, phoneDl.kind());
        assertFalse(phoneDl.offerChooseLocalPackage());
        assertTrue(phoneDl.sheetTitle().contains("夸克"));

        QuarkSoftPrompt.TimeoutGuide phoneUnbundledOffline = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.PHONE_APP,
                false,
                "",
                new InstallFailure("安装包未内置手机端，请检查网络或点击「检查更新」后重试，也可前往 otrong.com 下载。"));
        assertNotNull(phoneUnbundledOffline);
        assertEquals(QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT, phoneUnbundledOffline.kind());

        // Phone system installer commit timeout
        QuarkSoftPrompt.TimeoutGuide phoneSysTimeout = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.PHONE_APP,
                true,
                "正在提交给安卓安装程序",
                null);
        assertNotNull(phoneSysTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, phoneSysTimeout.kind());

        // 2. Self-update download timeout
        QuarkSoftPrompt.TimeoutGuide selfTimeout = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.INSTALLER_SELF,
                true,
                "正在下载安装助手 v1.0.3",
                null);
        assertNotNull(selfTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT, selfTimeout.kind());

        // 3. Smart band online package download timeout vs Bluetooth install/pairing timeout
        QuarkSoftPrompt.TimeoutGuide bandDlTimeout = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK,
                true,
                "正在下载并校验 wear-v1.1.5",
                null);
        assertNotNull(bandDlTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.DOWNLOAD_TIMEOUT, bandDlTimeout.kind());
        assertTrue(bandDlTimeout.offerChooseLocalPackage());

        QuarkSoftPrompt.TimeoutGuide bandInstallTimeout = BandInstallController.evaluateBandTimeoutGuide(
                new InstallFailure("等待手环安装结果超时", new SocketTimeoutException()),
                "",
                true);
        assertNotNull(bandInstallTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, bandInstallTimeout.kind());
        assertTrue(bandInstallTimeout.offerChooseLocalPackage());

        QuarkSoftPrompt.TimeoutGuide bandPairTimeout = BandInstallController.evaluateBandTimeoutGuide(
                new InstallFailure("系统蓝牙配对未完成。请打开穿戴设备的蓝牙配对页面，并按手机和穿戴设备的提示确认。"),
                "",
                true);
        assertNotNull(bandPairTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, bandPairTimeout.kind());

        // 4. Android / HarmonyOS 2-4 watch wireless or USB OTG timeout
        QuarkSoftPrompt.TimeoutGuide watchConnTimeout = QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK,
                false,
                "",
                new InstallFailure("连接手表超时：请确认手表亮屏、已临时关闭手表蓝牙以保持 WLAN 在线"));
        assertNotNull(watchConnTimeout);
        assertEquals(QuarkSoftPrompt.TimeoutKind.INSTALL_TIMEOUT, watchConnTimeout.kind());
        assertTrue(watchConnTimeout.offerChooseLocalPackage());

        // 5. Non-timeout deterministic errors and user cancellation never false-trigger Quark sheet
        assertNull(QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.PHONE_APP,
                false,
                "",
                new InterruptedException("user cancelled")));
        assertNull(QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.PHONE_APP,
                false,
                "",
                new InstallFailure("手机已装口袋车控 v1.1.5（构建号 #260），Android 会阻止低构建号覆盖。")));
        assertNull(QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.WEAR_WATCH_APK,
                false,
                "",
                new InstallFailure("INSTALL_FAILED_UPDATE_INCOMPATIBLE", true)));
        assertNull(QuarkSoftPrompt.evaluateTimeoutGuide(
                QuarkSoftPrompt.TimeoutScope.WEAR_BAND_RPK,
                false,
                "",
                new IOException("RPK 缺少清单或签名")));
    }

    @Test(timeout = 10000)
    public void operationRunnerInvokesTimeoutHandlerWithLastStageAndSkipsOnManualStop() throws Exception {
        AtomicReference<String> latestStatus = new AtomicReference<>("");
        InstallerOperationRunner runner = new InstallerOperationRunner(new InstallerOperationRunner.UiHost() {
            @Override public void hideSoftKeyboard() {}
            @Override public void onBusyChanged(boolean busy) {}
            @Override public void onStatus(String message) { latestStatus.set(message); }
            @Override public void onProgress(String stage, int percent) { latestStatus.set(stage); }
            @Override public void onStopping(String message) {}
            @Override public boolean isActivityDestroyed() { return false; }
            @Override public void runOnUi(Runnable task) { task.run(); }
        });
        try {
            CountDownLatch timeoutLatch = new CountDownLatch(1);
            AtomicReference<String> capturedTimeoutStage = new AtomicReference<>("");
            runner.runOperation("正在准备口袋车控", 1, false,
                    op -> {
                        op.report("正在下载并校验 phone-v1.1.5", -1);
                        Thread.sleep(5_000L);
                        return "unused";
                    },
                    ignored -> {},
                    ignored -> {},
                    ignored -> {},
                    stage -> {
                        capturedTimeoutStage.set(stage);
                        timeoutLatch.countDown();
                    });
            assertTrue(timeoutLatch.await(4, TimeUnit.SECONDS));
            assertEquals("正在下载并校验 phone-v1.1.5", capturedTimeoutStage.get());

            // Manual user cancellation (stopCurrent(false)) must NOT trigger timeout Quark callback
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch finished = new CountDownLatch(1);
            AtomicBoolean timeoutTriggeredOnCancel = new AtomicBoolean(false);
            runner = new InstallerOperationRunner(new InstallerOperationRunner.UiHost() {
                @Override public void hideSoftKeyboard() {}
                @Override public void onBusyChanged(boolean busy) {
                    if (!busy && started.getCount() == 0) {
                        finished.countDown();
                    }
                }
                @Override public void onStatus(String message) { latestStatus.set(message); }
                @Override public void onProgress(String stage, int percent) {}
                @Override public void onStopping(String message) {}
                @Override public boolean isActivityDestroyed() { return false; }
                @Override public void runOnUi(Runnable task) { task.run(); }
            });
            runner.runOperation("正在下载安装助手新版", 30, false,
                    op -> {
                        started.countDown();
                        Thread.sleep(10_000L);
                        return "unused";
                    },
                    ignored -> {},
                    ignored -> {},
                    ignored -> {},
                    stage -> timeoutTriggeredOnCancel.set(true));
            assertTrue(started.await(3, TimeUnit.SECONDS));
            runner.stopCurrent(false);
            assertTrue(finished.await(3, TimeUnit.SECONDS));
            assertFalse(timeoutTriggeredOnCancel.get());
        } finally {
            runner.shutdown();
        }
    }
}
