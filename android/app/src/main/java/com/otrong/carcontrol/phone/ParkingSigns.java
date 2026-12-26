package com.otrong.carcontrol.phone;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only suggest short, whole sign lines. Do not extract fragments of phone numbers or license plates. */
final class ParkingSigns {
    record Candidate(String floor, String zone, String number) {
        String label() {
            return (floor + " " + (zone.isEmpty() ? "" : zone + " 区 ") + number).trim();
        }
    }

    private static final Pattern FLOOR = Pattern.compile(
            "^(B[1-9][0-9]?|[1-9][0-9]?F|F[1-9][0-9]?|(?:地下|负|-)[一二三四五六七八九1-9])(?:层|楼)?(?=$|[ .·/\\-]|[A-Z])");
    private static final Pattern ZONE = Pattern.compile("^([A-Z]{1,2})\\s*区?");
    private static final Pattern BAY = Pattern.compile("^[0-9]{1,5}[A-Z]?$");

    private ParkingSigns() {}

    static List<Candidate> parse(String raw) {
        List<Candidate> result = new ArrayList<>();
        String floor = "", zone = "";
        if (raw == null) return result;
        for (String line : Normalizer.normalize(raw, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT).split("[\\r\\n]+")) {
            String s = line.trim().replaceAll("[—–－_]", "-").replaceAll("^(停车位|车位号?|车库)\\s*[:#]?\\s*", "")
                    .replaceAll("\\s*(号车位|车位|号)$", "").trim();
            if (s.isEmpty() || s.length() > 32) continue;
            Matcher fm = FLOOR.matcher(s);
            if (fm.find()) {
                floor = fm.group(1);
                if (floor.startsWith("地下") || floor.startsWith("负") || floor.startsWith("-")) {
                    char level = floor.charAt(floor.length() - 1);
                    int cn = "一二三四五六七八九".indexOf(level);
                    floor = "B" + (cn >= 0 ? String.valueOf(cn + 1) : String.valueOf(level));
                }
                zone = "";
                s = rest(s.substring(fm.end()));
            }
            Matcher zm = ZONE.matcher(s);
            if (zm.find()) {
                String tail = rest(s.substring(zm.end()));
                if (tail.isEmpty() || BAY.matcher(tail).matches()) {
                    zone = zm.group(1);
                    s = tail;
                }
            }
            if (s.isEmpty()) continue;
            if (BAY.matcher(s).matches() && (!zone.isEmpty() || !floor.isEmpty() || s.length() >= 3)) {
                Candidate candidate = new Candidate(floor, zone, s);
                if (!result.contains(candidate)) result.add(candidate);
                if (result.size() == 5) break;
            } else {
                zone = "";
            }
        }
        return result;
    }

    private static String rest(String text) {
        return text.replaceFirst("^[ .·/\\-:]+", "").trim();
    }
}
