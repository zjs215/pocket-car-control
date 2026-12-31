package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class TraditionalChineseTimestampTest {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private static Path resolveNinebotPackJson() {
        for (String candidate : Arrays.asList("../../brand-packs/ninebot.json", "../brand-packs/ninebot.json", "brand-packs/ninebot.json")) {
            Path p = Paths.get(candidate);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        throw new AssertionError("Cannot locate brand-packs/ninebot.json");
    }

    @Test
    public void parsesNinebotTraditionalChineseUpdatedPrefixAndPreservesDisplayLabel() throws Exception {
        String raw = new String(Files.readAllBytes(resolveNinebotPackJson()), StandardCharsets.UTF_8);
        BrandPack ninebot = BrandPack.parse(new JSONObject(raw));
        long now = LocalDateTime.of(2026, 12, 31, 15, 10, 0).atZone(BEIJING).toInstant().toEpochMilli();

        List<String> samples = Arrays.asList(
                "更新於 14:25",
                "車況更新於 08:05",
                "最後更新時間：14:40",
                "-更新於 09:30",
                "剛剛",
                "5 分鐘前",
                "2 小時前",
                "昨日 21:15"
        );
        for (final String timeSample : samples) {
            final Map<String, String> fields = new HashMap<String, String>();
            fields.put("tvBleName", "九號電動 E300P");
            fields.put("tvMileage", "86");
            fields.put("tvBattery", "82%");
            fields.put("tvRefresh", timeSample);

            Function<String, String> textFn = new Function<String, String>() {
                @Override
                public String apply(String key) {
                    String val = fields.get(key);
                    return val == null ? "" : val;
                }
            };
            Predicate<String> visFn = new Predicate<String>() {
                @Override
                public boolean test(String key) {
                    return "rlDevice".equals(key);
                }
            };
            Function<List<String>, Integer> progFn = new Function<List<String>, Integer>() {
                @Override
                public Integer apply(List<String> keys) {
                    return null;
                }
            };

            VehicleStatus status = ninebot.read(textFn, visFn, progFn, now, BEIJING, true);
            assertFalse("Expected valid reading for: " + timeSample, VehicleStatus.EMPTY.equals(status));
            assertTrue("Expected positive timestamp for: " + timeSample, status.updatedAt() > 0L);
            String expectedLabel = timeSample.startsWith("-") ? timeSample.substring(1) : timeSample;
            assertEquals(expectedLabel, status.updatedLabel());
        }
    }

    @Test
    public void recognizesTraditionalLoadingPhrasesAndRedactorWhitelist() {
        assertTrue(WidgetTree.isTimeLoadingText("指令發送中"));
        assertTrue(WidgetTree.isTimeLoadingText("載入中"));
        assertTrue(WidgetTree.isTimeLoadingText("請稍候"));
        assertEquals("更新於 <HH:MM>", SnapshotRedactor.redactText("更新於 14:25"));
    }
}
