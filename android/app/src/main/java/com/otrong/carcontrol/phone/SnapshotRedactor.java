package com.otrong.carcontrol.phone;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java zero-PII text masking, image exclusion policy, 16x16 icon digest calculation,
 * and semantic role hint inference for crowdsourced official widget snapshots.
 */
final class SnapshotRedactor {
    static final int MAX_TEXT_CODE_POINTS = 160;
    static final String SKIP_INVALID_BOUNDS = "INVALID_BOUNDS";
    static final String SKIP_SENSITIVE_ID = "SENSITIVE_ID";
    static final String SKIP_LARGE_HERO_IMAGE = "LARGE_HERO_IMAGE";

    private static final Pattern VIN_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])(?=[A-HJ-NPR-Z0-9]*[A-HJ-NPR-Z])(?=[A-HJ-NPR-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])");
    private static final Pattern MAC_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])(?:[0-9a-f]{2}[:\\-]){5}[0-9a-f]{2}(?![A-Za-z0-9])");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\+?86[\\-\\s]?)?1[3-9]\\d(?:[\\-\\s]?\\d{4}[\\-\\s]?\\d{4}|\\*{4}\\d{4})(?!\\d)");
    private static final Pattern PLATE_PATTERN = Pattern.compile(
            "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-HJ-NP-Z](?:[·•\\-\\s])?[A-HJ-NP-Z0-9]{4,5}[A-HJ-NP-Z0-9挂学警港澳DF]");
    private static final Pattern FULL_DATE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:19|20)\\d{2}[\\-/.](?:0?[1-9]|1[0-2])[\\-/.](?:0?[1-9]|[12]\\d|3[01])(?!\\d)");
    private static final Pattern MONTH_DAY_PATTERN = Pattern.compile(
            "(?<!\\d)(?:0[1-9]|1[0-2])[\\-/](?:0[1-9]|[12]\\d|3[01])(?!\\d)");
    private static final Pattern CLOCK_SECONDS_PATTERN = Pattern.compile(
            "(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d:[0-5]\\d(?!\\d)");
    private static final Pattern CLOCK_MINUTES_PATTERN = Pattern.compile(
            "(?<!\\d)(?:[01]?\\d|2[0-3]):[0-5]\\d(?!\\d)");

    private static final Pattern SENSITIVE_IMAGE_ID = Pattern.compile(
            "(?i).*(?:avatar|portrait|user_?head|head_?img|head_?icon|profile_?pic|user_?icon|qr_?code|qrcode|barcode|map_?view|location_?map).*");
    private static final Pattern VEHICLE_HERO_ID = Pattern.compile(
            "(?i).*(?:vehicle_?image|car_?img|car_?image|car_?model|car_?pic|iv_?car_?body|widget_?big_?car).*");

    private static final Set<String> STEP1_TAGS = Set.of(
            "<VIN>", "<MAC>", "<EMAIL>", "<PHONE>", "<PLATE>",
            "<DATE>", "<MM-DD>", "<HH:MM:SS>", "<HH:MM>");

    private static final String[] SAFE_CJK_PHRASES = sortByLengthDesc(
            "车端已关闭数据分享", "开启您的爱车之旅", "开启你的蔚来之旅", "开启乐道之旅",
            "当前车辆不支持", "选择我的车辆", "无可用车辆", "未选择车辆", "登录已失效",
            "車況更新於", "最後更新時間", "車況更新", "最後更新", "更新時間", "更新於", "分鐘前", "小時前", "剛剛", "昨日",
            "方向盘加热", "后备箱已开", "后备箱未关", "车门未锁", "车门已锁", "车窗未关",
            "车窗已关", "天窗未关", "空调已开", "空调已关", "哨兵模式", "哨塔模式",
            "守卫模式", "车辆守卫", "正在充电", "充电完成", "充电剩余", "预计剩余",
            "综合续航", "纯电续航", "燃油续航", "表显续航", "剩余电量", "剩余油量",
            "更新时间", "刚刚更新", "正在刷新", "极速降温", "极速升温", "快速降温", "快速升温", "远程启动", "双闪鸣笛", "解锁尾门", "空气净化",
            "除霜除雾", "座椅加热", "车窗通风", "车型适配中", "今日热门", "再次点击",
            "确认解锁", "天未点火", "闪灯鸣笛", "分钟之前", "小时之前", "登录失效", "暂无车辆",
            "更新于", "分钟前", "小时前", "天之前", "后充满", "充电中", "未充电",
            "已充满", "已插枪", "未插枪", "已锁车", "未锁车", "已闭锁", "已上锁",
            "已解锁", "尾门已开", "停放中", "行驶中", "休眠中", "刷新中", "加载中",
            "更新中", "获取中", "连接中", "同步中", "未登录", "请登录", "去登录",
            "无车辆", "未绑定", "维修中", "升级中", "不可用", "总续航", "可续航",
            "总里程", "后备箱", "前备厢", "发动机", "未学习", "扫一扫",
            "刚刚", "昨天", "今天", "前天", "天前", "更新", "驻车", "在线", "离线",
            "电量", "油量", "续航", "车锁", "解锁", "闭锁", "上锁", "空调", "寻车",
            "鸣笛", "喇叭", "闪灯", "尾门", "车窗", "引擎", "通风", "天窗", "除霜", "除雾", "确认",
            "设防", "撤防", "解防", "投屏", "取消", "配置", "设置", "刷新", "分钟", "小时");

    private static final String[] SAFE_ASCII_PHRASES = sortByLengthDesc(
            "Updated on", "Updated at", "minutes ago", "minute ago", "hours ago", "hour ago",
            "days ago", "day ago", "mins ago", "min ago", "hrs ago", "hr ago", "just now",
            "Refreshing", "refreshing", "Yesterday", "yesterday", "Updated", "updated",
            "Loading", "loading", "WLTP", "CLTC", "NEDC", "OTA",
            "kWh", "kPa", "psi", "bar", "min", "mins", "hrs", "hr", "km", "mi", "kW",
            "°C", "°F", "L", "V", "A", "W", "h", "s");

    private SnapshotRedactor() {}

    private static String[] sortByLengthDesc(String... items) {
        String[] copy = items.clone();
        Arrays.sort(copy, Comparator.comparingInt(String::length).reversed());
        return copy;
    }

    /**
     * Masks raw widget text using high-risk PII detectors followed by a strict automotive UI
     * vocabulary & unit whitelist. Non-whitelisted names, plates, VINs, addresses, and exact
     * numbers are never emitted.
     */
    static String redactText(String raw) {
        if (raw == null) return "";
        String normalized = normalizeWhitespaceAndLimit(raw);
        if (normalized.isEmpty()) return "";

        // Prevent raw angle brackets from spoofing redaction placeholder tokens.
        String safe = normalized.replace('<', '(').replace('>', ')');

        safe = VIN_PATTERN.matcher(safe).replaceAll("<VIN>");
        safe = MAC_PATTERN.matcher(safe).replaceAll("<MAC>");
        safe = EMAIL_PATTERN.matcher(safe).replaceAll("<EMAIL>");
        safe = PHONE_PATTERN.matcher(safe).replaceAll("<PHONE>");
        safe = PLATE_PATTERN.matcher(safe).replaceAll("<PLATE>");
        safe = FULL_DATE_PATTERN.matcher(safe).replaceAll("<DATE>");
        safe = MONTH_DAY_PATTERN.matcher(safe).replaceAll("<MM-DD>");
        safe = CLOCK_SECONDS_PATTERN.matcher(safe).replaceAll("<HH:MM:SS>");
        safe = CLOCK_MINUTES_PATTERN.matcher(safe).replaceAll("<HH:MM>");

        StringBuilder out = new StringBuilder(safe.length() + 16);
        int index = 0;
        int len = safe.length();
        while (index < len) {
            String step1Tag = matchStep1Tag(safe, index);
            if (step1Tag != null) {
                out.append(step1Tag);
                index += step1Tag.length();
                continue;
            }

            char ch = safe.charAt(index);
            if (isSafePunctuation(ch)) {
                out.append(ch);
                index++;
                continue;
            }

            String asciiPhrase = matchSafeAsciiPhrase(safe, index);
            if (asciiPhrase != null) {
                out.append(asciiPhrase);
                index += asciiPhrase.length();
                continue;
            }

            String cjkPhrase = matchSafeCjkPhrase(safe, index);
            if (cjkPhrase != null) {
                out.append(cjkPhrase);
                index += cjkPhrase.length();
                continue;
            }

            if (isAsciiDigit(ch)) {
                int intEnd = index;
                while (intEnd < len && isAsciiDigit(safe.charAt(intEnd))) intEnd++;
                if (intEnd + 1 < len && safe.charAt(intEnd) == '.' && isAsciiDigit(safe.charAt(intEnd + 1))) {
                    int fracEnd = intEnd + 1;
                    while (fracEnd < len && isAsciiDigit(safe.charAt(fracEnd))) fracEnd++;
                    out.append("<DEC:").append(intEnd - index).append(',').append(fracEnd - intEnd - 1).append('>');
                    index = fracEnd;
                } else {
                    out.append("<NUM:").append(intEnd - index).append('>');
                    index = intEnd;
                }
                continue;
            }

            int cp = safe.codePointAt(index);
            if (isCjk(cp)) {
                int runEnd = index;
                int count = 0;
                while (runEnd < len) {
                    if (runEnd > index && matchSafeCjkPhrase(safe, runEnd) != null) break;
                    int nextCp = safe.codePointAt(runEnd);
                    if (!isCjk(nextCp)) break;
                    count++;
                    runEnd += Character.charCount(nextCp);
                }
                out.append("<CN:").append(count).append('>');
                index = runEnd;
                continue;
            }

            int runEnd = index;
            int count = 0;
            while (runEnd < len) {
                if (matchStep1Tag(safe, runEnd) != null) break;
                char nextChar = safe.charAt(runEnd);
                if (isSafePunctuation(nextChar) || isAsciiDigit(nextChar)) break;
                int nextCp = safe.codePointAt(runEnd);
                if (isCjk(nextCp)) break;
                count++;
                runEnd += Character.charCount(nextCp);
            }
            if (count == 0) {
                runEnd = index + Character.charCount(cp);
                count = 1;
            }
            out.append("<ID:").append(count).append('>');
            index = runEnd;
        }
        return out.toString();
    }

    /**
     * Computes a session-salted SHA-256 digest kept strictly in memory to detect whether two frames
     * changed underlying values (e.g. "14:31" -> "14:32") even when their redacted pattern matches.
     */
    static String ephemeralValueDigest(String raw, byte[] sessionSalt) {
        String normalized = raw == null ? "" : normalizeWhitespaceAndLimit(raw);
        if (normalized.isEmpty()) return "";
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (sessionSalt != null) digest.update(sessionSalt);
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            return toHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /**
     * Returns an empty string when a small control/status icon is safe to sample at 48x48,
     * or a skip reason when the ImageView represents a vehicle hero render, background, or avatar.
     */
    static String shouldSkipIconCapture(String idEntryName, int viewWidth, int viewHeight,
                                        int rootWidth, int rootHeight) {
        if (viewWidth <= 0 || viewHeight <= 0) return SKIP_INVALID_BOUNDS;
        String entry = idEntryName == null ? "" : idEntryName.trim();
        if (!entry.isEmpty() && SENSITIVE_IMAGE_ID.matcher(entry).matches()) {
            return SKIP_SENSITIVE_ID;
        }
        if (!entry.isEmpty() && VEHICLE_HERO_ID.matcher(entry).matches()) {
            return SKIP_LARGE_HERO_IMAGE;
        }
        if (rootWidth > 0 && rootHeight > 0) {
            boolean wideHero = viewWidth > rootWidth * 0.30f;
            boolean tallHero = viewHeight > rootHeight * 0.44f;
            boolean largeArea = (long) viewWidth * viewHeight > (long) rootWidth * rootHeight * 12L / 100L;
            if (wideHero || tallHero || largeArea) {
                return SKIP_LARGE_HERO_IMAGE;
            }
        }
        return "";
    }

    /**
     * Encodes a 48x48 ARGB_8888 pixel buffer into a compact 81-char dual-mode perceptual digest:
     * {@code <64-hex 16x16 alpha silhouette>:<16-hex 9x8 premultiplied luma dHash>}.
     */
    static String computeIconDigest16(int[] pixels48) {
        if (pixels48 == null || pixels48.length != 48 * 48) return "";
        byte[] alphaBits = new byte[32]; // 256 bits = 16x16 cells
        for (int cy = 0; cy < 16; cy++) {
            for (int cx = 0; cx < 16; cx++) {
                int alphaSum = 0;
                for (int dy = 0; dy < 3; dy++) {
                    int rowOffset = (cy * 3 + dy) * 48 + cx * 3;
                    for (int dx = 0; dx < 3; dx++) {
                        alphaSum += (pixels48[rowOffset + dx] >>> 24) & 0xff;
                    }
                }
                int bitIndex = cy * 16 + cx;
                if (alphaSum >= 9 * 48) {
                    alphaBits[bitIndex >>> 3] |= (byte) (1 << (7 - (bitIndex & 7)));
                }
            }
        }

        // 9x8 premultiplied luminance grid -> 64-bit horizontal gradient dHash.
        int[] lumaGrid = new int[9 * 8];
        for (int gy = 0; gy < 8; gy++) {
            int yStart = gy * 6;
            for (int gx = 0; gx < 9; gx++) {
                int xStart = Math.min(43, gx * 5 + 1);
                int sum = 0;
                int samples = 0;
                for (int y = yStart; y < yStart + 6 && y < 48; y++) {
                    for (int x = xStart; x < xStart + 5 && x < 48; x++) {
                        int p = pixels48[y * 48 + x];
                        int a = (p >>> 24) & 0xff;
                        int r = (((p >>> 16) & 0xff) * a + 127) / 255;
                        int g = (((p >>> 8) & 0xff) * a + 127) / 255;
                        int b = ((p & 0xff) * a + 127) / 255;
                        sum += (r * 77 + g * 150 + b * 29) >> 8;
                        samples++;
                    }
                }
                lumaGrid[gy * 9 + gx] = samples == 0 ? 0 : sum / samples;
            }
        }
        long dHash = 0L;
        for (int gy = 0; gy < 8; gy++) {
            for (int gx = 0; gx < 8; gx++) {
                dHash <<= 1;
                if (lumaGrid[gy * 9 + gx] > lumaGrid[gy * 9 + gx + 1]) {
                    dHash |= 1L;
                }
            }
        }
        return toHex(alphaBits, 0, alphaBits.length) + ":" + String.format(Locale.ROOT, "%016x", dHash);
    }

    /**
     * Infers candidate adaptation roles from sanitized node metadata to accelerate offline compilation.
     */
    static List<String> inferHints(String simpleClass, String idEntryName, String maskedText,
                                   String maskedDesc, boolean clickable, boolean progressBar) {
        Set<String> hints = new LinkedHashSet<>();
        String id = idEntryName == null ? "" : idEntryName.toLowerCase(Locale.ROOT);
        String text = maskedText == null ? "" : maskedText;
        String desc = maskedDesc == null ? "" : maskedDesc;
        String combined = text + " " + desc;

        if (progressBar || "ProgressBar".equals(simpleClass)) {
            if (id.contains("load") || id.contains("refresh") || id.contains("pb")) {
                hints.add("loading_or_energy_bar");
            } else {
                hints.add("progress_bar");
            }
        }
        if (combined.contains("km") || combined.contains("mi")
                || id.contains("km") || id.contains("range") || id.contains("mileage") || id.contains("endurance")) {
            hints.add("range_distance");
        }
        if (combined.contains("%") || id.contains("soc") || id.contains("elc") || id.contains("bat") || id.contains("percent")) {
            hints.add("energy_percent");
        }
        if (id.contains("oil") || id.contains("fuel")) {
            hints.add("fuel_reading");
        }
        if (combined.contains("<HH:MM>") || combined.contains("<HH:MM:SS>")
                || combined.contains("分钟前") || combined.contains("小时前") || combined.contains("刚刚")
                || combined.contains("更新于") || combined.contains("Updated")
                || id.contains("time") || id.contains("update")) {
            hints.add("refresh_timestamp");
        }
        if (combined.contains("未登录") || combined.contains("请登录") || combined.contains("无车辆")
                || combined.contains("未绑定") || combined.contains("开启") || combined.contains("维修中")
                || combined.contains("适配中") || combined.contains("关闭数据分享")
                || id.contains("nologin") || id.contains("no_login") || id.contains("nocar") || id.contains("no_car")
                || id.contains("visitor") || id.contains("default_view")) {
            hints.add("unavailable_gate");
        }
        if (combined.contains("充电") || combined.contains("充满") || combined.contains("已锁") || combined.contains("未锁")
                || id.contains("charge") || id.contains("status") || id.contains("state") || id.contains("tip")) {
            hints.add("vehicle_status");
        }
        if (clickable) {
            if (id.contains("refresh") || id.contains("sx") || combined.contains("刷新")) {
                hints.add("refresh_trigger");
            } else if (id.contains("setting") || id.contains("edit") || id.contains("config")) {
                hints.add("settings_trigger");
            } else {
                hints.add("clickable_target");
            }
        }
        if ("ImageView".equals(simpleClass) && (id.contains("icon") || id.contains("btn") || id.contains("cmd")
                || id.contains("control") || id.contains("item_image") || id.contains("lock") || id.contains("air"))) {
            hints.add("control_icon");
        }
        return new ArrayList<>(hints);
    }

    static String normalizeWhitespaceAndLimit(String raw) {
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_TEXT_CODE_POINTS + 16));
        boolean prevSpace = true;
        int count = 0;
        int i = 0;
        while (i < raw.length() && count < MAX_TEXT_CODE_POINTS) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || cp == '\u00A0' || Character.isISOControl(cp)) {
                if (!prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                    count++;
                }
            } else {
                sb.appendCodePoint(cp);
                prevSpace = false;
                count++;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }

    private static String matchStep1Tag(String text, int index) {
        if (text.charAt(index) != '<') return null;
        for (String tag : STEP1_TAGS) {
            if (text.startsWith(tag, index)) return tag;
        }
        return null;
    }

    private static String matchSafeCjkPhrase(String text, int index) {
        for (String phrase : SAFE_CJK_PHRASES) {
            if (text.startsWith(phrase, index)) return phrase;
        }
        return null;
    }

    private static String matchSafeAsciiPhrase(String text, int index) {
        boolean leftBoundary = index == 0 || !isAsciiLetter(text.charAt(index - 1));
        if (!leftBoundary) return null;
        for (String phrase : SAFE_ASCII_PHRASES) {
            int end = index + phrase.length();
            if (end <= text.length() && text.regionMatches(true, index, phrase, 0, phrase.length())) {
                boolean rightBoundary = end == text.length() || !isAsciiLetter(text.charAt(end));
                if (rightBoundary) {
                    return text.substring(index, end);
                }
            }
        }
        return null;
    }

    private static boolean isSafePunctuation(char ch) {
        return ch == ' ' || ch == ':' || ch == '：' || ch == '-' || ch == '—' || ch == '–'
                || ch == '/' || ch == '%' || ch == '.' || ch == ',' || ch == '，'
                || ch == '·' || ch == '•' || ch == '(' || ch == ')' || ch == '（' || ch == '）'
                || ch == '+' || ch == '|' || ch == '~' || ch == '～' || ch == '℃';
    }

    private static boolean isAsciiDigit(char ch) {
        return ch >= '0' && ch <= '9';
    }

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0xF900 && cp <= 0xFAFF);
    }

    static String toHex(byte[] bytes, int offset, int length) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[length * 2];
        for (int i = 0; i < length; i++) {
            int v = bytes[offset + i] & 0xff;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0f];
        }
        return new String(out);
    }
}
