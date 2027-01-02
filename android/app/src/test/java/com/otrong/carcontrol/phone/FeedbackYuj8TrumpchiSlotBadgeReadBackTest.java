package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.function.Supplier;
import java.util.zip.InflaterInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Strict Java 8 regression suite for FB-270102-YUJ8 (GAC Trumpchi v2 SecondWidget/FirstWidget
 * unchanged-timestamp slot status badge readback & boundary RSSI jitter anti-false-trigger;
 * pure JUnit4, zero Robolectric, zero Java 9+ APIs).
 */
public final class FeedbackYuj8TrumpchiSlotBadgeReadBackTest {
    private static final String BOUND = "AA:BB:CC:DD:EE:18";
    private static final GalaxyUnlockProfiles.Choice UNLOCK_PLAN_64 = new GalaxyUnlockProfiles.Choice(
            "默认解锁", -64, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true, "", false, false);
    private static final GalaxyUnlockProfiles.Choice LOCK_PLAN_72 = new GalaxyUnlockProfiles.Choice(
            "默认闭锁", -72, Collections.<GalaxyUnlockProfiles.Period>emptyList(), true);

    private static final Supplier<GalaxyUnlockProfiles.Choice> CHOOSE_UNLOCK_64 =
            new Supplier<GalaxyUnlockProfiles.Choice>() {
                @Override
                public GalaxyUnlockProfiles.Choice get() {
                    return UNLOCK_PLAN_64;
                }
            };

    /** Zlib-compressed 48x48 ARGB pixels of real status_icon_01/02 ic_widget_control_success from FB-270102-YUJ8-snap.json. */
    private static final String SNAP_IC4_SUCCESS_ARGB48_ZLIB_B64 =
            "eNrNWkFoHFUY/pM01rY5tPYkjRfBSw9W7EGRXgripTeL4CkXb1pEyC29rIfoQVBYjHEzO7tJagmOqIeWYCTNzOzEmEDBhFqDeJEICUECXTU0G9zd"
            + "/t+b93ZeNsnu7GR2Ng8e2SQ77//fe//7/+/73hAdrZ35ZIYu5gp0fWyObuZcmso69ID7hunSY3T5GX+bMh26adh03Zyji1/O0pnJFepE606l6NwX"
            + "Hg2YHq2yTyX2rdpiL2Vd8ezAuMdj3eUxq4n43m9MU9os0Bb7UOF1rferwn2dfVvmnx7752Vt8XndOPz7W/z3NP//wsRC2/w+nblPQ+z3prHX/jb7"
            + "usj2Bw2Xrpg2+3CP+iybTlkLdDI9TSen/xCf+6yHdGH0Hn/H4+/a4pnturlgbNiArbhaF/dLbBNrWdbWb437MNu6bMxRV7UaadzLHDvD7POaNm6Z"
            + "+zyvySUz2rh74pyfv5ado11tjYrcTe5P8XrG1TCWyT4XNTuwCds9lhV53BucV/Q9XmIbL+Tdtpw15ASMvaTHJu/LDT4/rY9V5ecKIvdhnP95DJzZ"
            + "8xOzbc8P5yeW2BZs+rbhA3wJuw+Iy2vjBXEu8fwOn7UUr8MJXp+k2okUbNq0o+0DYinMecBZ3dXWHb53qsE2fFDnAWe6WY5EnlHxh5hJct337YNt"
            + "i1hS/iAvnc7cOfT7yL1lGTfIz0nEe5jzsFTLrS7jD/eQumrTpszDRZlnjkuDL0WtxsHX+tyl7xPye3cH4+ag3GpmgxoHrKHn8HO3PYFnVF2NszbF"
            + "VuNSVq1OAy8B86kGHKmwFTBBkq3HqtJ7HNN/8v5/yPYbtWEZIxWJWxV+X5W+I88CzyTZ3uFYVvkac2jUgJcUHljlGAJ/APdQ+B0556iYqZX2Jp/L"
            + "HQ23vdtk/VFbF+Vagz8o3qTOxWCCtepKxqNHGtYZMsKdO2Bv9Qx4HPKp+h34PYn2cqZAf9dqvEOj7FNvSMwP/qD8he9TGg9qJ/9R7UVjtuY7zuHX"
            + "vO6998PHLDiQyjXg0w/kmQbnA29qZ3uO+f2vWszcFXigNa4FHrcuYwa+b8i5LGd9zhemlvRG4HewuwJbMn4fcj+b/6XlcU59uiD4NMbYyEHj8D97"
            + "3MFXGzX4/S0/syK5UWiNZXKGXBmjsPU7r/uzt6JxXPBpT+MGiqNAJ8D/GrXnc14Nz/7L6/hGiHz1TPYH+k7DJr9x7/9qMXIMYo1r/rP9IH6cpvGD"
            + "/DvC36/UuLBLV835hvs1qnHzTcNtiuGbxo+lxY/UxapSn+kLkX/7Rmy6xXVDxTHw4Kv5/XPoppTwvaLx/lcmfz5yDoD9dYnlhKan50/OTWG1IEuL"
            + "Z8zhpfxPe3SLj7KBLvcf99dzdiy1HfqSsjuV9fXIoH55LayDRd8w1qvW9tKh1/hs97xl0fs5p4ZpHvH4b+cLIvbiqduBv9BbUYNr+MFoLf8/nbc5"
            + "hwfj/cX9A21OJehyMWOSQQ0vAPtABy6ZijO2vk5nP/ueftS4RVnTF7EP2I/YtECOvwC/OQK/ITevmkrLdBg/ey2PCy3a1uoqMM3HbAf7E2cDtle6"
            + "DnyG74K/MK5WZwJ6ZKR7AB5rhn3+h2NwjPexN5OJHX8My9gE/hnQziq42JacFzhaVP6IfA+M0xb+yD6tyTgB18We6/kureKW1w9c+Xjx9yqZY4F/"
            + "0KXq/RP6iRHUmuOsnxyG84fyBcHjAv1qqfP61eezgX5luqJeNaqr87rOIvRDu2O+w3ZaqyfzIfgC8NWunAPyYMrsnP/79dvmub1L3rlsyzqxI+bg"
            + "JroPvn7uCu1e3bEJ/Ty0pmTV3V84Ql9M4jwg3hEzat0f8xxwDxSljmMO29p5wJn2749SbciR/v3RosYXYBs+RNf2LHl/59bd37lCj4yzNiG/FzXf"
            + "xf3deOHI+AnnAWcaZ7+szQN1Gnok8FJXxHGBZ4AJ1jR+CRv+/akXG+b2c+sdgbf331/7uBXYG/wBHAg8DjoB+DT4qri/HrFF3QF+B6YW99f6fby8"
            + "f0B+j/P+ur6hTgNrAC9VTOfg9wcM+f6A7MtSX6oc8B4EsNiWzA/9RjI5DngJmA+4FTpw6YD3Gpq/v+EI3XsAWv5tr2N4C7hZ6MBCS7X3vj8jNA6p"
            + "E5iKr7o+b5Lc46jtCfb55pI=";

    @Test
    public void classifiesRealSnapSuccessBadgeOfficialErrorLoadingAndNeutralIconsAccurately() throws Exception {
        int[] realSnapSuccess = decodeZlibArgb48(SNAP_IC4_SUCCESS_ARGB48_ZLIB_B64);
        assertEquals(WidgetTree.SlotStatusBadge.SUCCESS,
                WidgetTree.classifyTrumpchiStatusBadgePixels(realSnapSuccess));

        // Official ic_widget_control_loading: hollow lime-green arc (#9EC100), empty center
        int lime = (0xFF << 24) | (158 << 16) | (193 << 8);
        int[] loadingRing = renderCircleBadge48(lime, false, false, 0);
        assertEquals(WidgetTree.SlotStatusBadge.LOADING,
                WidgetTree.classifyTrumpchiStatusBadgePixels(loadingRing));

        // Official ic_widget_control_error: white square backing + coral-red (#E75E58) ring + center cross
        int coralRed = (0xFF << 24) | (231 << 16) | (94 << 8) | 88;
        int opaqueWhite = 0xFFFFFFFF;
        int[] errorBadge = renderCircleBadge48(coralRed, false, true, opaqueWhite);
        assertEquals(WidgetTree.SlotStatusBadge.FAILURE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(errorBadge));

        // Small center-only dot_green / dot_red without outer ring must NOT be mistaken for slot badges
        int[] smallGreenDot = new int[48 * 48];
        int[] smallRedDot = new int[48 * 48];
        for (int y = 20; y <= 27; y++) {
            for (int x = 20; x <= 27; x++) {
                smallGreenDot[y * 48 + x] = lime;
                smallRedDot[y * 48 + x] = coralRed;
            }
        }
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(smallGreenDot));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(smallRedDot));

        // Monochrome dark/white action icons and invalid buffers remain NONE
        int darkStroke = (0xFF << 24) | (40 << 16) | (44 << 8) | 52;
        int[] monochromeAction = renderCircleBadge48(darkStroke, true, false, 0);
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(monochromeAction));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(null));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                WidgetTree.classifyTrumpchiStatusBadgePixels(new int[16]));
    }

    @Test
    public void derivesStatusIconIdsStrictlyForTrumpchiSlotsOnly() throws Exception {
        BrandPack trumpchiPack = BrandPackStore.verified(readRepoBytes(new String[]{
                "../../brand-packs/trumpchi-v1.brandpack",
                "../brand-packs/trumpchi-v1.brandpack",
                "brand-packs/trumpchi-v1.brandpack"
        }));
        BrandConfig trumpchi = new BrandConfig(trumpchiPack);
        assertEquals("status_icon_01",
                WidgetTree.deriveTrumpchiSlotStatusIconId(trumpchi, trumpchi.slot("iv_01")));
        assertEquals("status_icon_02",
                WidgetTree.deriveTrumpchiSlotStatusIconId(trumpchi, trumpchi.slot("iv_02")));
        assertEquals("status_icon_03",
                WidgetTree.deriveTrumpchiSlotStatusIconId(trumpchi, trumpchi.slot("iv_03")));
        assertEquals("status_icon_04",
                WidgetTree.deriveTrumpchiSlotStatusIconId(trumpchi, trumpchi.slot("iv_04")));

        assertEquals("",
                WidgetTree.deriveTrumpchiSlotStatusIconId(BrandConfig.ZEEKR, BrandConfig.ZEEKR.slot("ll_car_control_1")));
    }

    @Test
    public void postDispatchSlotBadgeTransitionsSettleTargetMatchedAndIgnoreGoneOrPreDispatchResiduals() {
        GalaxyWidgets.Card card = new GalaxyWidgets.Card(
                18, null, Collections.<GalaxyWidgets.Binding>emptyList());
        long parkedCloudTime = 1_767_338_280_000L; // 15:18:00 unchanged official timestamp

        // 1. Pre-dispatch residual badge at rev=10 (even if still visible on rev=11) must NOT confirm a dispatch at rev=10
        assertTrue(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.SUCCESS, "iv_02", 10L, parkedCloudTime + 10_000L));
        assertFalse(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.SUCCESS, "iv_02", 11L, parkedCloudTime + 10_300L));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 10L));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 11L));

        // 2. FB-270102-YUJ8 15:18:55 sequence: dispatch at rev=12 -> LOADING (rev=13) -> SUCCESS (rev=15) -> GONE/NONE (rev=16)
        assertFalse(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.NONE, "iv_02", 12L, parkedCloudTime + 55_000L));
        ActionRouter.Dispatch dispatchedLock = new ActionRouter.Dispatch(
                18, 12L, parkedCloudTime + 55_400L, CarAction.LOCK, "iv_02",
                "EXTERNAL:18:iv_02:fp_lock:LOCK:上锁", null, null,
                ControlDirection.LOCK, ControlDirection.LOCK, ActionRouter.LegacyEntry.GENERIC_PROXIMITY,
                false, false, "", "veh-trumpchi-1", parkedCloudTime);

        assertFalse(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.LOADING, "iv_02", 13L, parkedCloudTime + 55_700L));
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 12L));

        long badgeReceivedAt = parkedCloudTime + 56_800L;
        boolean newSuccess = card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.SUCCESS, "iv_02", 15L, badgeReceivedAt);
        assertTrue(newSuccess);
        assertEquals(WidgetTree.SlotStatusBadge.SUCCESS,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 12L));

        // Live lock-slot SUCCESS confirms 45s freshness despite unchanged tv_refresh_time, while cold start (prev=0) does not
        assertTrue(GalaxyWidgets.confirmedLivePush(parkedCloudTime, parkedCloudTime, badgeReceivedAt, newSuccess));
        assertTrue(GalaxyWidgets.confirmedLiveLockEvent(
                parkedCloudTime, parkedCloudTime, badgeReceivedAt, newSuccess, false));
        assertFalse(GalaxyWidgets.confirmedLivePush(0L, parkedCloudTime, badgeReceivedAt, newSuccess));
        assertEquals(badgeReceivedAt, GalaxyWidgets.lockObservedAt(
                parkedCloudTime, badgeReceivedAt, 56_800L, badgeReceivedAt + 20_000L, 76_800L));

        // Frame 4 (rev=16): status_icon_02 returns to View.GONE (live=NONE); transitionRevision=15 (>12) remains preserved!
        assertFalse(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.NONE, "iv_02", 16L, badgeReceivedAt + 1_500L));
        assertEquals(WidgetTree.SlotStatusBadge.SUCCESS,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 12L));

        String coreSig = "412|null|null|null|null|";
        WidgetReadBackJudge.Verdict verdict = WidgetReadBackJudge.evaluateControl(
                dispatchedLock,
                "veh-trumpchi-1",
                null,
                16L,
                parkedCloudTime,
                coreSig,
                coreSig,
                "",
                true,
                false,
                true,
                true,
                false);
        assertEquals(WidgetReadBackJudge.Verdict.TARGET_MATCHED, verdict);

        // 3. A subsequent dispatch at rev=16 must NOT reuse the earlier rev=15 SUCCESS badge
        assertEquals(WidgetTree.SlotStatusBadge.NONE,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 16L));

        // 4. Post-dispatch FAILURE badge at rev=18 surfaces FAILURE and rolls back inferred lock state
        assertFalse(card.observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge.FAILURE, "iv_02", 18L, badgeReceivedAt + 5_000L));
        assertEquals(WidgetTree.SlotStatusBadge.FAILURE,
                GalaxyWidgets.evaluatePostDispatchSlotBadge(card.terminalSlotBadge("iv_02"), 16L));
    }

    @Test
    public void replaysYuj8PostLockBoundaryRssiJitterAndFailureRollbackWithoutFalseUnlockOrDuplicateLock() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT);
        SeparateButtonLockGuard guard = new SeparateButtonLockGuard();
        engine.syncSettings(1L, 0L);
        engine.syncUnlockSelection(1L);
        engine.selectLockProfile(LOCK_PLAN_72);

        // 15:18:40 in/near unlocked car -> 15:18:55 departure lock dispatched at -78..-84 dBm
        recordSample(engine, -58, 1_000L);
        recordSample(engine, -59, 1_500L);
        recordSample(engine, -60, 2_000L);
        engine.markUnlocked();
        guard.onAutoUnlockDispatched(2_000L);

        recordSample(engine, -78, 13_000L);
        recordSample(engine, -82, 14_500L);
        recordSample(engine, -84, 16_000L);
        GalaxyProximityPolicy.Proposal departureLock = engine.nextProposal(16_000L);
        assertNotNull(departureLock);
        assertEquals(ControlDirection.LOCK, departureLock.direction());

        long lockDispatchedAt = 16_400L; // 15:18:55.407
        assertEquals(SeparateButtonLockGuard.LockGate.ALLOW,
                guard.evaluateLock(engine.isInferredLocked(), true, lockDispatchedAt));
        engine.onLocalLockTriggered();
        guard.onAutoLockDispatched(lockDispatchedAt, true);
        assertTrue(engine.isInferredLocked());

        // 15:19:00~15:19:27 multipath RSSI bounce: -61 -> -62 -> -89 -> -74 -> -73 dBm
        // Bounce above unlock threshold (-64 dBm) at +5s/+6s MUST NOT emit unlock proposal or pass guard
        recordSample(engine, -61, 21_400L); // 15:19:00 (+5.0s)
        recordSample(engine, -62, 22_500L); // 15:19:01 (+6.1s)
        assertNull("Post-lock multipath bounce to -61/-62 dBm must not re-propose unlock in same visit",
                engine.nextProposal(22_500L));
        assertEquals(SeparateButtonLockGuard.UnlockGate.WAIT_POST_LOCK_STABILIZE,
                guard.evaluateUnlock(engine.isInferredLocked(), false, true, 22_500L));

        // Drop back to -89 / -74 / -73 dBm at +19s..+32s MUST NOT trigger duplicate auto-lock
        recordSample(engine, -89, 35_400L); // 15:19:14 (+19.0s)
        recordSample(engine, -74, 44_400L); // 15:19:23 (+28.0s)
        recordSample(engine, -73, 48_400L); // 15:19:27 (+32.0s)
        assertNull("Stationary post-lock RSSI dip must not propose duplicate lock",
                engine.nextProposal(48_400L));
        assertEquals(SeparateButtonLockGuard.LockGate.SKIP_ALREADY_LOCKED,
                guard.evaluateLock(engine.isInferredLocked(), true, 48_400L));

        // Verify official control failure rollback (when status_icon_02 flashes red error badge)
        engine.onLocalLockFailed();
        guard.onOfficialControlFailure(ControlDirection.LOCK, lockDispatchedAt + 2_000L);
        assertFalse("Official error badge must roll back inferredLocked so car is never assumed locked",
                engine.isInferredLocked());
        assertEquals(SeparateButtonLockGuard.State.UNLOCKED, guard.state());
        assertEquals(SeparateButtonLockGuard.LockGate.WAIT_AFTER_OFFICIAL_LOCK_FAILURE,
                guard.evaluateLock(engine.isInferredLocked(), true, lockDispatchedAt + 10_000L));
    }

    @Test
    public void sourceGuardsPreserveTrumpchiLockPolarityAndStopListeningReset() throws IOException {
        String trumpchiJson = readRepoString(new String[]{
                "../../brand-packs/trumpchi.json",
                "../brand-packs/trumpchi.json",
                "brand-packs/trumpchi.json"
        });
        assertTrue(trumpchiJson.contains("\"id\": \"unlock\""));
        assertTrue(trumpchiJson.contains("\"tap\": [\n          \"unlock\"\n        ]"));
        assertTrue(trumpchiJson.contains("\"id\": \"lock\""));
        assertTrue(trumpchiJson.contains("\"direction\": \"lock\""));
        assertTrue(trumpchiJson.contains("\"tap\": [\n          \"lock\"\n        ]"));

        String widgetsSrc = readRepoString(new String[]{
                "src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java"
        });
        assertTrue(widgetsSrc.contains("card.clearObservedSlotBadges();\n                card.lockReadingSignature = \"\";\n            }\n            host.stopListening();"));
    }

    private static void recordSample(CarProximityEngine engine, int rssi, long at) {
        CarTransport.Sample sample = new CarTransport.Sample(BOUND, rssi, at, at, "ble_scan");
        assertTrue(engine.recordSample(sample, true, true, false, CHOOSE_UNLOCK_64));
    }

    private static int[] decodeZlibArgb48(String base64) throws IOException {
        byte[] compressed = Base64.getDecoder().decode(base64);
        DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)));
        try {
            int[] pixels = new int[48 * 48];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = in.readInt();
            }
            return pixels;
        } finally {
            in.close();
        }
    }

    private static int[] renderCircleBadge48(int strokeArgb, boolean drawCheckmark, boolean drawCross, int bgArgb) {
        int[] out = new int[48 * 48];
        if (bgArgb != 0) {
            for (int i = 0; i < out.length; i++) {
                out[i] = bgArgb;
            }
        }
        double cx = 23.5;
        double cy = 23.5;
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                double dist = Math.hypot(x - cx, y - cy);
                if (dist >= 16.5 && dist <= 20.5) {
                    out[y * 48 + x] = strokeArgb;
                }
            }
        }
        if (drawCheckmark) {
            for (int t = 0; t <= 7; t++) {
                setThickPixel(out, 16 + t, 23 + t / 2, strokeArgb);
            }
            for (int t = 0; t <= 11; t++) {
                setThickPixel(out, 22 + t, 27 - t, strokeArgb);
            }
        }
        if (drawCross) {
            for (int t = -6; t <= 6; t++) {
                setThickPixel(out, 24 + t, 24 + t, strokeArgb);
                setThickPixel(out, 24 + t, 24 - t, strokeArgb);
            }
        }
        return out;
    }

    private static void setThickPixel(int[] pixels, int x, int y, int argb) {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx;
                int ny = y + dy;
                if (nx >= 0 && nx < 48 && ny >= 0 && ny < 48) {
                    pixels[ny * 48 + nx] = argb;
                }
            }
        }
    }

    private static byte[] readRepoBytes(String[] candidatePaths) throws IOException {
        File target = null;
        for (int i = 0; i < candidatePaths.length; i++) {
            File f = new File(candidatePaths[i]);
            if (f.isFile()) {
                target = f;
                break;
            }
        }
        assertNotNull("Missing repository file: " + candidatePaths[0], target);
        FileInputStream in = new FileInputStream(target);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static String readRepoString(String[] candidatePaths) throws IOException {
        return new String(readRepoBytes(candidatePaths), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
