package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class TimeUnparsedDiagnosticMaskTest {
    private static File resolveBrandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            File dir = new File(candidates.get(i));
            if (dir.isDirectory()) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found");
    }

    @Test
    public void onstarUnrefreshedPromptAndMalformedTimestampsEmitZeroPiiRedactedMask() throws Exception {
        File onstarJson = new File(resolveBrandPacksDir(), "onstar.json");
        String rawJson = new String(Files.readAllBytes(onstarJson.toPath()), StandardCharsets.UTF_8);
        BrandPack onstar = BrandPack.parse(new JSONObject(rawJson));

        final Map<String, String> texts = new HashMap<String, String>();
        texts.put("app_widget_id_tire_pressure_tv", "胎压正常");
        texts.put("app_widget_id_refresh_time", "点击刷新");
        texts.put("app_widget_condition_second_value_tv", "--");
        texts.put("app_widget_condition_fourth_value_tv", "--");

        final Set<String> visible = new HashSet<String>(
                Arrays.asList("app_widget_id_vehicle_condition_layout", "app_widget_id_refresh_time"));
        Function<String, String> textFn = new Function<String, String>() {
            @Override
            public String apply(String key) {
                String val = texts.get(key);
                return val == null ? "" : val;
            }
        };
        Function<List<String>, Integer> emptyBars = new Function<List<String>, Integer>() {
            @Override
            public Integer apply(List<String> keys) {
                return null;
            }
        };

        long nowMs = 1767052800000L;
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");

        // BrandPack.diagnoseEmpty contract remains strictly "time_unparsed"
        String rawReason = onstar.diagnoseEmpty(textFn, visible::contains, emptyBars, nowMs, shanghai, true);
        assertEquals("time_unparsed", rawReason);
        assertEquals("点击刷新", onstar.firstTimeText(textFn));

        // Diagnostic export enriches time_unparsed with SnapshotRedactor structural mask (e.g. FB-261229-NN42 / 5BRV)
        String enriched = WidgetTree.formatInvalidReadingReason(rawReason, onstar.firstTimeText(textFn));
        assertEquals("time_unparsed:<CN:2>刷新", enriched);

        BrandConfig brandConfig = BrandConfig.external(onstar);
        String diagBlock = WearDiagnostics.formatWidgetSnapshot(
                brandConfig, true, false, enriched, true, Collections.<CarAction, BrandAdapter.Control>emptyMap());
        assertTrue(diagBlock.contains("有效车况: false (time_unparsed:<CN:2>刷新)"));

        // Refreshed OnStar MM-DD HH:MM timestamp parses cleanly without empty error
        texts.put("app_widget_id_refresh_time", "12-29 22:56");
        texts.put("app_widget_condition_second_value_tv", "78%");
        assertEquals("", onstar.diagnoseEmpty(textFn, visible::contains, emptyBars, nowMs, shanghai, true));
    }

    @Test
    public void formatInvalidReadingReasonScrubsSensitiveTokensAndLeavesOtherReasonsUntouched() {
        // Sensitive PII accidentally placed in time node is strictly scrubbed
        String piiSample = "LSGJA52U123456789 13812345678 沪A88888 test@example.com";
        String maskedReason = WidgetTree.formatInvalidReadingReason("time_unparsed", piiSample);
        assertTrue(maskedReason.startsWith("time_unparsed:"));
        assertFalse(maskedReason.contains("LSGJA52U123456789"));
        assertFalse(maskedReason.contains("13812345678"));
        assertFalse(maskedReason.contains("88888"));
        assertFalse(maskedReason.contains("test@example.com"));
        assertTrue(maskedReason.contains("<VIN>"));
        assertTrue(maskedReason.contains("<PHONE>"));
        assertTrue(maskedReason.contains("<PLATE>"));
        assertTrue(maskedReason.contains("<EMAIL>"));

        // Blank raw time and non-time_unparsed reasons remain unchanged
        assertEquals("time_unparsed", WidgetTree.formatInvalidReadingReason("time_unparsed", "   "));
        assertEquals("time_unparsed", WidgetTree.formatInvalidReadingReason("time_unparsed", null));
        assertEquals("energy_empty", WidgetTree.formatInvalidReadingReason("energy_empty", "点击刷新"));
        assertEquals("login_or_nocar_overlay", WidgetTree.formatInvalidReadingReason("login_or_nocar_overlay", "12:30"));
        assertEquals("", WidgetTree.formatInvalidReadingReason(null, "点击刷新"));

        // Overlong strings are bounded cleanly
        String longText = "01/02/03/04/05/06/07/08/09/10/11/12/13/14/15/16/17/18/19/20";
        String bounded = WidgetTree.formatInvalidReadingReason("time_unparsed", longText);
        assertTrue(bounded.startsWith("time_unparsed:"));
        assertTrue(bounded.endsWith("..."));
        assertTrue(bounded.length() <= "time_unparsed:".length() + 51);
    }
}
