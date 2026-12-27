package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for FB-261226-FX6G / FB-261226-P746:
 * <ul>
 *   <li>{@code buick-v2.brandpack} signature verification and exclusion of {@code tv_car_condition}
 *       GPS street-address PII from {@link VehicleStatus#motion()};</li>
 *   <li>{@link ActionRouter#resolveControlMicroTraceOutcome} and
 *       {@link ActionRouter#resolveControlMicroTraceNote} accurate classification for stateless
 *       dual-button widgets (such as Buick {@code MyWidgetProvider}) where official timestamp
 *       advances or {@code RemoteViews} redraws without a lock-state text flip.</li>
 * </ul>
 */
public final class BuickV2AndControlMicroTraceTest {

    @Test
    public void buickV2VerifiesSignatureAndStripsStreetAddressFromMotionField() throws Exception {
        byte[] signedBytes = loadBrandPackBytes("buick-v2.brandpack");
        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertNotNull(pack);
        assertEquals("BUICK", pack.id());
        assertEquals(2, pack.version());
        assertEquals("tv_placeholder", pack.motion());

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        long now = LocalDateTime.of(2026, 12, 26, 0, 36).atZone(zone).toInstant().toEpochMilli();
        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("text_nickname", "昂科威Plus");
        texts.put("text_endurance", "486");
        texts.put("text_endurance_km", "km");
        texts.put("tv_fuel", "76 %");
        texts.put("tv_car_condition", "示例市示例区示例路88号地面停车场");
        texts.put("text_update_time", "00:36更新");

        final Set<String> visible = Collections.singleton("main_widget");
        VehicleStatus status = pack.read(
                new Function<String, String>() {
                    @Override
                    public String apply(String key) {
                        return texts.containsKey(key) ? texts.get(key) : "";
                    }
                },
                new Predicate<String>() {
                    @Override
                    public boolean test(String viewId) {
                        return visible.contains(viewId);
                    }
                },
                new Function<java.util.List<String>, Integer>() {
                    @Override
                    public Integer apply(java.util.List<String> bars) {
                        return null;
                    }
                },
                now,
                zone,
                true);

        assertEquals(Integer.valueOf(486), status.totalKm());
        assertEquals(Integer.valueOf(76), status.fuelPercent());
        assertEquals("", status.motion());
        assertFalse(status.motion().contains("示例路"));
        assertTrue(status.updatedAt() > 0L);
    }

    @Test
    public void controlMicroTraceDistinguishesTimestampAdvanceAndStatelessRedrawFromDeadNoFrame() {
        long preTs = 1_735_144_020_000L;
        long postTsAdvanced = preTs + 60_000L;

        // 1. Official timestamp advanced before the 5s window closed (P746 00:28:18 case):
        //    must classify as WIDGET_UPDATED rather than self-contradictory TIMEOUT_NO_FRAME.
        FeedbackDiagnosticProbes.ControlTraceOutcome advancedOutcome =
                ActionRouter.resolveControlMicroTraceOutcome(
                        "",
                        false,
                        false,
                        true,
                        ActionRouter.ReadBackVerdict.NO_UPDATE,
                        preTs,
                        postTsAdvanced);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED, advancedOutcome);
        assertEquals(
                "官方卡片无锁态文本翻转，已回刷待核状态",
                ActionRouter.resolveControlMicroTraceNote(
                        advancedOutcome,
                        true,
                        ActionRouter.ReadBackVerdict.NO_UPDATE,
                        180L,
                        210L,
                        preTs,
                        postTsAdvanced));

        // 2. REFRESHED_PENDING_VERIFY at window end also classifies as WIDGET_UPDATED.
        FeedbackDiagnosticProbes.ControlTraceOutcome pendingVerifyOutcome =
                ActionRouter.resolveControlMicroTraceOutcome(
                        "",
                        false,
                        false,
                        true,
                        ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                        preTs,
                        preTs);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.WIDGET_UPDATED, pendingVerifyOutcome);

        // 3. Stateless dual-button card redrew 8 frames (postRev > preRev) while T-Box minute timestamp
        //    has not yet pushed within 5s: keeps TIMEOUT_NO_FRAME with explicit redraw disambiguation note.
        FeedbackDiagnosticProbes.ControlTraceOutcome redrawOutcome =
                ActionRouter.resolveControlMicroTraceOutcome(
                        "",
                        false,
                        false,
                        true,
                        ActionRouter.ReadBackVerdict.NO_UPDATE,
                        preTs,
                        preTs);
        assertEquals(FeedbackDiagnosticProbes.ControlTraceOutcome.TIMEOUT_NO_FRAME, redrawOutcome);
        assertEquals(
                "官方卡片已重绘回帧，异步车况时间戳尚未推进",
                ActionRouter.resolveControlMicroTraceNote(
                        redrawOutcome,
                        true,
                        ActionRouter.ReadBackVerdict.NO_UPDATE,
                        33L,
                        41L,
                        preTs,
                        preTs));

        // 4. True dead/killed official process (0 frames: postRev == preRev, timestamp unchanged):
        //    TIMEOUT_NO_FRAME with empty note.
        assertEquals(
                "",
                ActionRouter.resolveControlMicroTraceNote(
                        redrawOutcome,
                        true,
                        ActionRouter.ReadBackVerdict.NO_UPDATE,
                        33L,
                        33L,
                        preTs,
                        preTs));
    }

    private static byte[] loadBrandPackBytes(String fileName) throws IOException {
        File direct = new File("../brand-packs/" + fileName);
        if (!direct.isFile()) {
            direct = new File("../../brand-packs/" + fileName);
        }
        if (!direct.isFile()) {
            direct = new File("brand-packs/" + fileName);
        }
        return Files.readAllBytes(direct.toPath());
    }
}
