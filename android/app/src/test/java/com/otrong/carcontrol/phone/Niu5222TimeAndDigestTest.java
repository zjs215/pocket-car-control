package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Java 8 compatible regression tests for NIU 5.22.2 (FB-261229-LDUV):
 * <ul>
 *     <li>Leading dash timestamp format ({@code tvBottomHint="-<HH:MM>"}) without weakening placeholder/invalid time checks</li>
 *     <li>Empirically evidenced {@code digest16} table ({@code ivCall} backed by {@code tvCall="寻车"}) while strictly
 *     refusing to guess semantics/direction for unconfirmed {@code rlPower} ({@code <CN:3>}) and {@code rlCushion} ({@code <CN:2>})</li>
 * </ul>
 */
public final class Niu5222TimeAndDigestTest {

    private static Path resolveBrandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path p = Paths.get(candidates.get(i));
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new AssertionError("brand-packs directory not found");
    }

    private static Function<String, String> textFn(final Map<String, String> texts) {
        return new Function<String, String>() {
            @Override
            public String apply(String key) {
                String value = texts.get(key);
                return value == null ? "" : value;
            }
        };
    }

    private static Predicate<String> visibleFn(final Set<String> visibleIds) {
        return new Predicate<String>() {
            @Override
            public boolean test(String key) {
                return visibleIds.contains(key);
            }
        };
    }

    private static Function<List<String>, Integer> emptyBarsFn() {
        return new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> names) {
                return null;
            }
        };
    }

    @Test
    public void parsesLeadingDashClockAndRelativeTimestampsWithoutWeakeningPlaceholderOrInvalidChecks() throws Exception {
        BrandPack pack = BrandPackStore.verified(
                Files.readAllBytes(resolveBrandPacksDir().resolve("niu-v1.brandpack")));
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        long nowMs = LocalDateTime.of(2026, 12, 29, 19, 5).atZone(shanghai).toInstant().toEpochMilli();

        Map<String, String> texts = new HashMap<String, String>();
        texts.put("tvNickName", "NIU FX");
        texts.put("tvBatteryCount", "82");
        texts.put("tvMileage", "65");
        texts.put("tvBottomHint", "-19:02");
        Set<String> visibleIds = new HashSet<String>(Arrays.asList("llInfo", "llOpt"));

        assertEquals("", pack.diagnoseEmpty(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true));

        VehicleStatus clockStatus = pack.read(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true);
        assertEquals(Integer.valueOf(82), clockStatus.electricPercent());
        assertEquals(Integer.valueOf(65), clockStatus.electricKm());
        assertEquals("19:02", clockStatus.updatedLabel());
        long expected1902 = LocalDateTime.of(2026, 12, 29, 19, 2).atZone(shanghai).toInstant().toEpochMilli();
        assertEquals(expected1902, clockStatus.updatedAt());

        // Leading dash with whitespace / en-dash / relative time / prefix
        texts.put("tvBottomHint", "- 5分钟前");
        assertEquals(BrandPack.RELATIVE_MINUTE_JITTER_TOLERANCE_MS,
                BrandPack.relativeTimestampJitterToleranceMs("- 5分钟前"));
        VehicleStatus relStatus = pack.read(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true);
        assertEquals("5分钟前", relStatus.updatedLabel());

        texts.put("tvBottomHint", "–08:30");
        VehicleStatus enDashStatus = pack.read(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true);
        assertEquals("08:30", enDashStatus.updatedLabel());

        texts.put("tvBottomHint", "更新于 -18:40");
        VehicleStatus prefixedStatus = pack.read(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true);
        assertEquals("更新于 -18:40", prefixedStatus.updatedLabel());
        assertEquals(LocalDateTime.of(2026, 12, 29, 18, 40).atZone(shanghai).toInstant().toEpochMilli(),
                prefixedStatus.updatedAt());

        // Normal timestamps without leading dash remain intact
        texts.put("tvBottomHint", "19:01");
        VehicleStatus normalStatus = pack.read(
                textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true);
        assertEquals("19:01", normalStatus.updatedLabel());

        // Placeholders and malformed timestamps must still be rejected as time_unparsed
        List<String> invalidInputs = Arrays.asList("-", "--", "---", "- -", "—", "--:--", "-25:99", "-999", "-abc");
        for (int i = 0; i < invalidInputs.size(); i++) {
            String invalid = invalidInputs.get(i);
            texts.put("tvBottomHint", invalid);
            assertEquals("Invalid timestamp must stay time_unparsed: " + invalid,
                    "time_unparsed",
                    pack.diagnoseEmpty(textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true));
            assertEquals(VehicleStatus.EMPTY,
                    pack.read(textFn(texts), visibleFn(visibleIds), emptyBarsFn(), nowMs, shanghai, true));
        }
    }

    @Test
    public void matchesEvidencedNiuFindDigestWhileStrictlyRefusingUnconfirmedPowerCushionAndAlarmSlots() {
        String solidCircle = WidgetIcons.NIU_4X2_SOLID_CIRCLE_ALPHA;

        // Evidenced in LDUV-snap.json: rlCall / ivCall (ic_7) paired with tvCall="寻车"
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""),
                WidgetIcons.matchNiu4x2Digest16(solidCircle + ":0f03714c68653b0f"));
        // Minor 1-bit cross-DPI dHash tolerance on ivCall still matches FIND
        assertEquals(new WidgetIcons.Match(CarAction.FIND, ""),
                WidgetIcons.matchNiu4x2Digest16(solidCircle + ":0f03714c68653b0e"));

        // STRICT ZERO-GUESS REDLINE on LDUV-snap.json unconfirmed / excluded slots:
        // rlPower / ivPower (ic_2, tvPower="<CN:3>", dHash distance 10 from ivCall) -> MUST return null
        assertNull("Unconfirmed rlPower (<CN:3>) must never have semantics or direction guessed",
                WidgetIcons.matchNiu4x2Digest16(solidCircle + ":0f1375544469330f"));
        // rlCushion / ivCushion (ic_8, tvCushion="<CN:2>", dHash distance 12 from ivCall) -> MUST return null
        assertNull("Unconfirmed rlCushion (<CN:2>) must never have semantics guessed",
                WidgetIcons.matchNiu4x2Digest16(solidCircle + ":0f3369544c61210f"));
        // rlAlarm / ivAlarm (ic_5, tvAlarm="<CN:5>", dHash distance 10 from ivCall, excluded by design) -> MUST return null
        assertNull("Excluded rlAlarm (<CN:5>) must never match FIND",
                WidgetIcons.matchNiu4x2Digest16(solidCircle + ":0f13694c4471130f"));
    }
}
