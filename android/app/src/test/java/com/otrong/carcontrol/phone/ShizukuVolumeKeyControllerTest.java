package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests for Shizuku 2.0 (F6) passive {@code evdev} volume-down parsing,
 * power-key non-interception redline, multi-press gesture accumulator, and 8-gate BLE near-zone safety fence.
 */
public final class ShizukuVolumeKeyControllerTest {

    @Test
    public void parseInputEventFrameDecodes64And32BitFramesAndNeverTouchesPowerKey() {
        byte[] down64 = buildInputEventFrame(true, VolumeKeyMonitorService.EV_KEY,
                VolumeKeyMonitorService.KEY_VOLUMEDOWN, 1);
        VolumeKeyMonitorService.DecodedInputEvent parsedDown64 =
                VolumeKeyMonitorService.parseInputEventFrame(down64, down64.length, true);
        assertNotNull(parsedDown64);
        assertTrue(parsedDown64.isVolumeDownKeyPress());

        // Hold repeat (value=2) and key release (value=0) must NOT count as new key presses
        byte[] repeat64 = buildInputEventFrame(true, VolumeKeyMonitorService.EV_KEY,
                VolumeKeyMonitorService.KEY_VOLUMEDOWN, 2);
        VolumeKeyMonitorService.DecodedInputEvent parsedRepeat =
                VolumeKeyMonitorService.parseInputEventFrame(repeat64, repeat64.length, true);
        assertNotNull(parsedRepeat);
        assertFalse(parsedRepeat.isVolumeDownKeyPress());

        byte[] up32 = buildInputEventFrame(false, VolumeKeyMonitorService.EV_KEY,
                VolumeKeyMonitorService.KEY_VOLUMEDOWN, 0);
        VolumeKeyMonitorService.DecodedInputEvent parsedUp32 =
                VolumeKeyMonitorService.parseInputEventFrame(up32, up32.length, false);
        assertNotNull(parsedUp32);
        assertFalse(parsedUp32.isVolumeDownKeyPress());

        byte[] down32 = buildInputEventFrame(false, VolumeKeyMonitorService.EV_KEY,
                VolumeKeyMonitorService.KEY_VOLUMEDOWN, 1);
        VolumeKeyMonitorService.DecodedInputEvent parsedDown32 =
                VolumeKeyMonitorService.parseInputEventFrame(down32, down32.length, false);
        assertNotNull(parsedDown32);
        assertTrue(parsedDown32.isVolumeDownKeyPress());

        // REDLINE: KEY_POWER (116) must ALWAYS be dropped immediately (returns null)
        byte[] power64 = buildInputEventFrame(true, VolumeKeyMonitorService.EV_KEY,
                VolumeKeyMonitorService.KEY_POWER, 1);
        assertNull(VolumeKeyMonitorService.parseInputEventFrame(power64, power64.length, true));
    }

    @Test
    public void selectKeyEventNodeNamesFiltersTouchscreensAndSensorsFromProcInputDevices() {
        String sampleProc = "I: Bus=0018 Vendor=0000 Product=0000 Version=0000\n"
                + "N: Name=\"goodix_ts\"\n"
                + "H: Handlers=event3\n"
                + "B: EV=b\n\n"
                + "I: Bus=0019 Vendor=0001 Product=0001 Version=0100\n"
                + "N: Name=\"gpio-keys\"\n"
                + "H: Handlers=kbd event0\n"
                + "B: EV=3\n\n"
                + "I: Bus=0000 Vendor=0000 Product=0000 Version=0000\n"
                + "N: Name=\"lsm6dso_accelerometer\"\n"
                + "H: Handlers=event5\n"
                + "B: EV=9\n";

        List<String> nodes = VolumeKeyMonitorService.selectKeyEventNodeNamesFromProc(sampleProc);
        assertEquals(Arrays.asList("event0"), nodes);
    }

    @Test
    public void gestureAccumulatorRecognizesDoubleAndTriplePressDebouncesBounceAndRejectsPocketMash() {
        ShizukuVolumeKeyController.GestureAccumulator acc =
                new ShizukuVolumeKeyController.GestureAccumulator();

        // 1. Single press + duplicate sibling-node bounce (+12ms) -> settles as NONE
        assertTrue(acc.onKeyDown(1_000L));
        assertFalse(acc.onKeyDown(1_012L));
        assertEquals(1, acc.currentCount());
        assertEquals(ShizukuVolumeKeyController.Gesture.NONE, acc.settleIfReady(1_500L));

        // 2. Double press -> waits until settle window, then resolves DOUBLE_PRESS
        assertTrue(acc.onKeyDown(2_000L));
        assertTrue(acc.onKeyDown(2_210L));
        assertEquals(ShizukuVolumeKeyController.Gesture.NONE, acc.settleIfReady(2_450L));
        assertEquals(ShizukuVolumeKeyController.Gesture.DOUBLE_PRESS, acc.settleIfReady(2_620L));

        // 3. Triple press -> resolves TRIPLE_PRESS
        assertTrue(acc.onKeyDown(4_000L));
        assertTrue(acc.onKeyDown(4_190L));
        assertTrue(acc.onKeyDown(4_370L));
        assertEquals(ShizukuVolumeKeyController.Gesture.TRIPLE_PRESS, acc.settleIfReady(4_800L));

        // 4. >= 4 rapid presses (pocket mash) -> safely aborted as NONE
        assertTrue(acc.onKeyDown(6_000L));
        assertTrue(acc.onKeyDown(6_160L));
        assertTrue(acc.onKeyDown(6_320L));
        assertTrue(acc.onKeyDown(6_480L));
        assertEquals(ShizukuVolumeKeyController.Gesture.NONE, acc.settleIfReady(6_950L));
    }

    @Test
    public void eightGateSafetyFenceRequiresScreenOffFreshBleNearSilenceAndCooldown() {
        long now = 100_000L;
        long freshNear = now - 6_000L;

        assertTrue(ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, -1L, now, false, false, true).allowed);

        // Gate 1: Disabled
        assertEquals("disabled", ShizukuVolumeKeyController.evaluateExecutionGate(
                false, false, false, freshNear, -1L, now, false, false, true).reason);
        // Gate 2: Screen ON
        assertEquals("screen_on", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, true, false, freshNear, -1L, now, false, false, true).reason);
        // Gate 3: Music or phone call active
        assertEquals("audio_or_call_active", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, true, freshNear, -1L, now, false, false, true).reason);
        // Gate 4: Stale or missing BLE near-zone signal (> 25s away from car)
        assertEquals("not_in_ble_near_zone", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, now - 26_000L, -1L, now, false, false, true).reason);
        assertEquals("not_in_ble_near_zone", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, -1L, -1L, now, false, false, true).reason);
        // Gate 5: In-cabin car audio or driving
        assertEquals("in_cabin_or_driving", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, -1L, now, true, false, true).reason);
        // Gate 6: Charging / home Wi-Fi / wash mode suppression
        assertEquals("env_or_wash_suppressed", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, -1L, now, false, true, true).reason);
        // Gate 7: Not armed or control already in flight
        assertEquals("not_armed_or_busy", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, -1L, now, false, false, false).reason);
        // Gate 8: 5-second anti-repeat cooldown
        assertEquals("cooldown", ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, now - 4_999L, now, false, false, true).reason);
        assertTrue(ShizukuVolumeKeyController.evaluateExecutionGate(
                true, false, false, freshNear, now - 5_000L, now, false, false, true).allowed);
    }

    @Test
    public void tripleActionReadinessAndSettingsSubtitleHelpersWorkCleanly() {
        assertEquals(ShizukuVolumeKeyController.TripleAction.TRUNK,
                ShizukuVolumeKeyController.TripleAction.LOCK.next());
        assertEquals(ShizukuVolumeKeyController.TripleAction.NONE,
                ShizukuVolumeKeyController.TripleAction.TRUNK.next());
        assertEquals(ShizukuVolumeKeyController.TripleAction.LOCK,
                ShizukuVolumeKeyController.TripleAction.NONE.next());

        assertEquals("闭锁车辆", ShizukuVolumeKeyController.TripleAction.LOCK.shortPillLabel);
        assertEquals("开启后备箱", ShizukuVolumeKeyController.TripleAction.TRUNK.shortPillLabel);
        assertEquals("停用三击", ShizukuVolumeKeyController.TripleAction.NONE.shortPillLabel);

        // Readiness progression
        assertEquals(ShizukuVolumeKeyController.ReadinessState.SHIZUKU_NOT_RUNNING,
                ShizukuVolumeKeyController.resolveReadinessState(false, false, true, true));
        assertEquals(ShizukuVolumeKeyController.ReadinessState.SHIZUKU_PERMISSION_NEEDED,
                ShizukuVolumeKeyController.resolveReadinessState(true, false, true, true));
        assertEquals(ShizukuVolumeKeyController.ReadinessState.CONTROL_NOT_ARMED,
                ShizukuVolumeKeyController.resolveReadinessState(true, true, false, true));
        assertEquals(ShizukuVolumeKeyController.ReadinessState.KEY_MONITORING_OFF,
                ShizukuVolumeKeyController.resolveReadinessState(true, true, true, false));
        assertEquals(ShizukuVolumeKeyController.ReadinessState.READY,
                ShizukuVolumeKeyController.resolveReadinessState(true, true, true, true));

        // Row subtitle variations
        assertEquals("未开启 · 需授权 Shizuku，近场熄屏按音量下键控车",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        false, false, true, ShizukuVolumeKeyController.TripleAction.LOCK));
        assertEquals("已就绪 · 熄屏近场 双击解锁 / 三击锁车",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true, ShizukuVolumeKeyController.TripleAction.LOCK));
        assertEquals("已就绪 · 熄屏近场 双击解锁 / 三击开后备箱",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true, ShizukuVolumeKeyController.TripleAction.TRUNK));
        assertEquals("已就绪 · 熄屏近场 仅双击解锁（三击已停用）",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true, ShizukuVolumeKeyController.TripleAction.NONE));
        assertEquals("已开启（待开无感钥匙监测） · 双击解锁 / 三击锁车",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, false, ShizukuVolumeKeyController.TripleAction.LOCK));

        // Unified BlindAction symmetry for both 2-press and 3-press volume-down gestures
        assertEquals(ShizukuVolumeKeyController.BlindAction.UNLOCK,
                ShizukuVolumeKeyController.BlindAction.fromId(null, ShizukuVolumeKeyController.BlindAction.UNLOCK));
        assertEquals(ShizukuVolumeKeyController.BlindAction.LOCK,
                ShizukuVolumeKeyController.BlindAction.fromId("", ShizukuVolumeKeyController.BlindAction.LOCK));
        assertEquals(ShizukuVolumeKeyController.BlindAction.TRUNK,
                ShizukuVolumeKeyController.BlindAction.fromId("trunk", ShizukuVolumeKeyController.BlindAction.LOCK));
        assertEquals("解锁车辆 ▾", ShizukuVolumeKeyController.BlindAction.UNLOCK.chipLabel());
        assertEquals("已停用 ▾", ShizukuVolumeKeyController.BlindAction.NONE.chipLabel());
        assertEquals("解锁车辆（默认）",
                ShizukuVolumeKeyController.BlindAction.UNLOCK.pickerOptionLabel(
                        ShizukuVolumeKeyController.BlindAction.UNLOCK, "停用双击"));
        assertEquals("停用双击",
                ShizukuVolumeKeyController.BlindAction.NONE.pickerOptionLabel(
                        ShizukuVolumeKeyController.BlindAction.UNLOCK, "停用双击"));
        assertEquals("闭锁车辆（默认）",
                ShizukuVolumeKeyController.BlindAction.LOCK.pickerOptionLabel(
                        ShizukuVolumeKeyController.BlindAction.LOCK, "停用三击"));
        assertEquals("停用三击",
                ShizukuVolumeKeyController.BlindAction.NONE.pickerOptionLabel(
                        ShizukuVolumeKeyController.BlindAction.LOCK, "停用三击"));

        assertEquals("已就绪 · 熄屏近场 仅三击开后备箱（双击已停用）",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true,
                        ShizukuVolumeKeyController.BlindAction.NONE,
                        ShizukuVolumeKeyController.BlindAction.TRUNK));
        assertEquals("已就绪 · 熄屏近场 双击开后备箱 / 三击锁车",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true,
                        ShizukuVolumeKeyController.BlindAction.TRUNK,
                        ShizukuVolumeKeyController.BlindAction.LOCK));
        assertEquals("已开启 · 双击与三击均已停用",
                ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        true, true, true,
                        ShizukuVolumeKeyController.BlindAction.NONE,
                        ShizukuVolumeKeyController.BlindAction.NONE));

        assertEquals("已启用：熄屏音量键盲操",
                TripPolicy.shizukuSummary(false, false, TripPolicy.NetworkMode.OFF, false, false, true));

        assertEquals("均衡测距 · 解锁轻震",
                TripPolicy.keyPreferencesSummary(false, false, false, false, true, false));
        assertEquals("均衡测距 · 解锁轻震 · 熄屏音量盲操",
                TripPolicy.keyPreferencesSummary(false, false, false, false, true, true));
    }

    @Test
    public void sourceGuardsVerifyVisualGestureSettingsDualEntriesAndRemovedButtons() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String svcSrc = new String(
                Files.readAllBytes(phoneDir.resolve("VolumeKeyMonitorService.java")),
                StandardCharsets.UTF_8);
        String runtimeSrc = new String(
                Files.readAllBytes(phoneDir.resolve("ProximityMonitorRuntime.java")),
                StandardCharsets.UTF_8);
        String dialogSrc = new String(
                Files.readAllBytes(phoneDir.resolve("GalaxyUnlockProfileDialogs.java")),
                StandardCharsets.UTF_8);
        String volDialogSrc = new String(
                Files.readAllBytes(phoneDir.resolve("ShizukuVolumeKeySettingsDialog.java")),
                StandardCharsets.UTF_8);
        String keyPanelSrc = new String(
                Files.readAllBytes(phoneDir.resolve("BluetoothKeyPanelController.java")),
                StandardCharsets.UTF_8);
        String tripSettingsSrc = new String(
                Files.readAllBytes(phoneDir.resolve("TripSettings.java")),
                StandardCharsets.UTF_8);
        String mainSrc = new String(
                Files.readAllBytes(phoneDir.resolve("MainActivity.java")),
                StandardCharsets.UTF_8);

        // Must never grab input device or inject virtual keys
        assertFalse(svcSrc.contains("EVIOCGRAB"));
        assertFalse(svcSrc.contains("FileOutputStream"));
        assertTrue(svcSrc.contains("code == KEY_POWER"));

        assertTrue(runtimeSrc.contains("ShizukuVolumeKeyController.onRuntimeStarted("));
        assertTrue(runtimeSrc.contains("ShizukuVolumeKeyController.onNearBleSample("));

        // Visual gesture mapping lives inside 测距、防误触与反馈 & Shizuku 增强, NOT duplicated on outer 无感钥匙 card,
        // and 2-press / 3-press rows share identical symmetric inline chip + single-choice picker interaction.
        assertTrue(volDialogSrc.contains("揣兜熄屏音量下键盲操"));
        assertTrue(volDialogSrc.contains("连按 2 下「音量－」"));
        assertTrue(volDialogSrc.contains("连按 3 下「音量－」"));
        assertTrue(volDialogSrc.contains("buildGestureMappingRow("));
        assertTrue(volDialogSrc.contains("openGestureActionPicker("));
        assertFalse(volDialogSrc.contains("makeStaticValueBadge"));
        assertFalse(volDialogSrc.contains("styleSegmentedPill"));
        assertFalse(keyPanelSrc.contains("ShizukuVolumeKeyController.SETTINGS_ROW_TITLE"));
        assertFalse(keyPanelSrc.contains("showBlindVolumeKeySettings"));
        assertTrue(tripSettingsSrc.contains("ShizukuVolumeKeyController.SETTINGS_ROW_TITLE"));
        assertTrue(dialogSrc.contains("ShizukuVolumeKeySettingsDialog.populateInteractiveBody("));

        // Verify removed UI controls ("一键设为无感直控" & "短离车快速回解") are absent
        assertFalse(mainSrc.contains("一键设为无感直控"));
        assertFalse(mainSrc.contains("一键无感直控"));
        assertFalse(dialogSrc.contains("短离车快速回解"));
    }

    private static byte[] buildInputEventFrame(boolean is64Bit, int type, int code, int value) {
        ByteBuffer buf = ByteBuffer.allocate(is64Bit ? 24 : 16).order(ByteOrder.LITTLE_ENDIAN);
        if (is64Bit) {
            buf.putLong(1700000000L);
            buf.putLong(123456L);
        } else {
            buf.putInt(1700000000);
            buf.putInt(123456);
        }
        buf.putShort((short) type);
        buf.putShort((short) code);
        buf.putInt(value);
        return buf.array();
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            File dir = candidate.toFile();
            if (dir.isDirectory()) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
