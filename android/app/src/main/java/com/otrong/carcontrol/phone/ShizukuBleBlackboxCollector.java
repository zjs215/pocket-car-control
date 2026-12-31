package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

/**
 * Shizuku 2.0 (F3) opt-in privileged Bluetooth / NFC / control-scene blackbox collector.
 *
 * <p>Inspired by {@code LogSleuth} and {@code aa-logcat}: when Shizuku (UID 2000) is active and the
 * user leaves {@link #CHECKBOX_LABEL} checked in {@link FeedbackDialog}, captures a bounded,
 * strictly redacted snapshot of:
 * <ol>
 *   <li>{@code dumpsys bluetooth_manager} (adapter state, BLE scan quota / throttling, GATT &amp; ACL summary)</li>
 *   <li>{@code dumpsys nfc} ({@code mState=} / screen state summary)</li>
 *   <li>{@code logcat -d -v time -t 240} filtered to high-signal Bluetooth stack, GATT status (e.g. 133/8/19),
 *       ROM BLE scan manager, and car-control lifecycle events</li>
 * </ol>
 *
 * <p>Every line passes through multi-layer PII redaction (MAC, 17-char VIN, GPS coordinates,
 * device/SSID names, custom UUIDs, phone numbers, emails, license plates, and hex secrets) and is
 * hard-capped to {@link #MAX_BLACKBOX_UTF8_BYTES} (8 KB &lt;= 12 KB budget) so diagnostic uploads stay
 * fast and privacy-safe.
 */
final class ShizukuBleBlackboxCollector {
    static final String CHECKBOX_LABEL = "附带 Shizuku 蓝牙协议栈现场黑匣子（已脱敏）";
    static final int MAX_BLACKBOX_UTF8_BYTES = 8 * 1024;
    static final int MAX_BT_DUMPSYS_LINES = 30;
    static final int MAX_NFC_DUMPSYS_LINES = 5;
    static final int MAX_LOGCAT_LINES = 40;
    static final int MAX_LINE_CHARS = 220;

    private static final long CMD_TIMEOUT_MS = 1_800L;
    private static final long CACHE_TTL_MS = 90_000L;
    private static final String TRUNCATION_FOOTER = "...[Shizuku 蓝牙黑匣子已按 8KB 安全上限截断]";

    private static final Pattern MAC_PATTERN = Pattern.compile(
            "(?i)(?:[0-9a-f]{2}|\\*\\*|xx)(?:[:\\-](?:[0-9a-f]{2}|\\*\\*|xx)){5}");
    private static final Pattern VIN_CANDIDATE_PATTERN = Pattern.compile(
            "\\b[A-HJ-NPR-Z0-9]{17}\\b");
    private static final Pattern HIGH_PRECISION_COORD_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z_.])[-+]?(?:[1-8]?\\d(?:\\.\\d{4,})|90(?:\\.0{4,})|1[0-7]\\d(?:\\.\\d{4,})|180(?:\\.0{4,}))(?![0-9])");
    private static final Pattern NAMED_DEVICE_OR_SSID_PATTERN = Pattern.compile(
            "(?i)\\b(device_?name|local_?name|mName|ssid|bssid|alias|peer_?name)\\s*([:=])\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;\\]\\)]+)");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b([0-9a-f]{8})-([0-9a-f]{4})-([0-9a-f]{4})-([0-9a-f]{4})-([0-9a-f]{12})\\b");
    private static final String BT_SIG_BASE_TAIL = "0000-1000-8000-00805f9b34fb";
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\+?86[\\-\\s]?)?1[3-9]\\d[\\-\\s]?\\d{4}[\\-\\s]?\\d{4}(?!\\d)");
    private static final Pattern HEX_SECRET_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{24,}\\b");
    private static final Pattern CN_PLATE_PATTERN = Pattern.compile(
            "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼][A-HJ-NP-Z][·\\-\\s]?[A-HJ-NP-Z0-9]{5,6}");

    private static final String[] BT_DUMPSYS_KEYWORDS = new String[]{
            "state:", "adapterproperties", "misblescanavailable", "scanmanager", "appscanstats",
            "scans started", "scan timeout", "istoomanyscans", "downgraded", "opportunistic",
            "gattservice", "contextmap", "acl", "bondstate", "connectionstate", "mstate=",
            "ble app count", "scanner", "num of", "leaudio", "hidhost"
    };

    private static final String[] NFC_DUMPSYS_KEYWORDS = new String[]{
            "mstate=", "mscreenstate=", "misnfcenabled", "mpollingpaused"
    };

    private static final String[] LOGCAT_SIGNAL_KEYWORDS = new String[]{
            "bt_stack", "bluetoothgatt", "btgatt", "scanmanager", "blescanner",
            "adapterservice", "aclmanager", "btm_ble", "gattservice", "oplusbt",
            "miuibt", "vivobt", "bluetoothadapter", "gatt", "status=133", "status=8",
            "status=19", "status=62", "scan_failed", "acl_connected", "acl_disconnected",
            "shizuku", "proximity", "galaxykey", "lynkkey", "generickey", "bandservice",
            "otrong.carcontrol"
    };

    private static volatile boolean includeInExport;
    private static volatile String cachedSanitizedSection = "";
    private static volatile long cachedAtElapsedMs = -1L;
    private static volatile boolean warmInFlight;

    private ShizukuBleBlackboxCollector() {}

    static boolean isShizukuReady() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean defaultCheckedForCategory(FeedbackUploader.Category category) {
        if (category == null) return true;
        return category == FeedbackUploader.Category.BLE_KEY
                || category == FeedbackUploader.Category.CONTROL
                || category == FeedbackUploader.Category.WEARABLE;
    }

    static void setIncludeInExport(boolean enabled) {
        includeInExport = enabled;
        if (!enabled) {
            cachedSanitizedSection = "";
            cachedAtElapsedMs = -1L;
        }
    }

    static boolean isIncludeInExport() {
        return includeInExport;
    }

    /** Pre-warms the sanitized Shizuku BLE blackbox snapshot off the UI thread. */
    static void warmCacheAsync() {
        if (!includeInExport || !isShizukuReady() || warmInFlight) return;
        long now = safeElapsedRealtime();
        if (!cachedSanitizedSection.isEmpty() && cachedAtElapsedMs >= 0L && now - cachedAtElapsedMs < CACHE_TTL_MS) {
            return;
        }
        warmInFlight = true;
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!includeInExport || !isShizukuReady()) return;
                    String built = captureLiveSection();
                    if (includeInExport && !built.isEmpty()) {
                        cachedSanitizedSection = built;
                        cachedAtElapsedMs = safeElapsedRealtime();
                    }
                } catch (Throwable ignored) {
                } finally {
                    warmInFlight = false;
                }
            }
        }, "pcc-shizuku-ble-blackbox");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Returns the formatted, strictly redacted Shizuku BLE blackbox block if opted in for the
     * active feedback session; returns {@code ""} immediately when disabled or unauthorized.
     */
    static String collectIfRequested() {
        if (!includeInExport || !isShizukuReady()) {
            return "";
        }
        long now = safeElapsedRealtime();
        String cached = cachedSanitizedSection;
        if (!cached.isEmpty() && cachedAtElapsedMs >= 0L && now - cachedAtElapsedMs < CACHE_TTL_MS) {
            return cached;
        }
        String fresh = captureLiveSection();
        if (!fresh.isEmpty() && includeInExport) {
            cachedSanitizedSection = fresh;
            cachedAtElapsedMs = safeElapsedRealtime();
        }
        return fresh;
    }

    private static String captureLiveSection() {
        String rawBt = runShizukuCommandOutput(new String[]{"dumpsys", "bluetooth_manager"}, 48 * 1024);
        String rawNfc = runShizukuCommandOutput(new String[]{"dumpsys", "nfc"}, 8 * 1024);
        String rawLogcat = runShizukuCommandOutput(
                new String[]{"logcat", "-d", "-v", "time", "-t", "240"}, 64 * 1024);
        return formatSanitizedBlackboxSection(rawBt, rawNfc, rawLogcat, MAX_BLACKBOX_UTF8_BYTES);
    }

    /**
     * Pure Java 8 deterministic formatter + PII redactor + UTF-8 byte-budget enforcer.
     */
    static String formatSanitizedBlackboxSection(String rawBtDumpsys,
                                                 String rawNfcDumpsys,
                                                 String rawLogcat,
                                                 int maxUtf8Bytes) {
        int budget = maxUtf8Bytes <= 0 ? MAX_BLACKBOX_UTF8_BYTES : Math.min(maxUtf8Bytes, 12 * 1024);
        List<String> btLines = filterAndSanitizeLines(
                rawBtDumpsys, BT_DUMPSYS_KEYWORDS, MAX_BT_DUMPSYS_LINES, false);
        List<String> nfcLines = filterAndSanitizeLines(
                rawNfcDumpsys, NFC_DUMPSYS_KEYWORDS, MAX_NFC_DUMPSYS_LINES, false);
        List<String> logLines = filterAndSanitizeLines(
                rawLogcat, LOGCAT_SIGNAL_KEYWORDS, MAX_LOGCAT_LINES, true);

        if (btLines.isEmpty() && nfcLines.isEmpty() && logLines.isEmpty()) {
            return "";
        }

        List<String> merged = new ArrayList<String>();
        merged.add("--- Shizuku 蓝牙/NFC 协议栈现场黑匣子 (UID 2000 脱敏摘要) ---");
        if (!btLines.isEmpty()) {
            merged.add("[BluetoothManager 摘要 (" + btLines.size() + " 行)]");
            merged.addAll(btLines);
        }
        if (!nfcLines.isEmpty()) {
            merged.add("[NFC 状态 (" + nfcLines.size() + " 行)]");
            merged.addAll(nfcLines);
        }
        if (!logLines.isEmpty()) {
            merged.add("[近期蓝牙/控车系统日志 (" + logLines.size() + " 行)]");
            merged.addAll(logLines);
        }
        return enforceUtf8ByteCeiling(merged, budget);
    }

    static List<String> filterAndSanitizeLines(String rawBlock,
                                               String[] keywords,
                                               int maxLines,
                                               boolean keepTail) {
        List<String> matched = new ArrayList<String>();
        if (rawBlock == null || rawBlock.trim().isEmpty() || maxLines <= 0) {
            return matched;
        }
        String[] lines = rawBlock.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!matchesAnyKeywordIgnoreCase(trimmed, keywords)) continue;
            String clean = sanitizeBlackboxLine(trimmed);
            if (!clean.isEmpty()) {
                matched.add(clean);
            }
        }
        if (matched.size() <= maxLines) {
            return matched;
        }
        if (keepTail) {
            return new ArrayList<String>(matched.subList(matched.size() - maxLines, matched.size()));
        }
        return new ArrayList<String>(matched.subList(0, maxLines));
    }

    private static boolean matchesAnyKeywordIgnoreCase(String text, String[] keywords) {
        if (keywords == null || keywords.length == 0) return true;
        String lower = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < keywords.length; i++) {
            if (lower.contains(keywords[i])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Multi-layer zero-PII line sanitizer preserving GATT status codes, RSSI integers, and state
     * enums while masking MACs, 17-char VINs, GPS coordinates, device/SSID names, custom UUIDs,
     * phone numbers, emails, Chinese license plates, and hex tokens.
     */
    static String sanitizeBlackboxLine(String rawLine) {
        if (rawLine == null) return "";
        String line = rawLine.trim();
        if (line.isEmpty()) return "";

        // 1. Mask Bluetooth/Wi-Fi MAC addresses (including partially OEM-masked forms)
        line = MAC_PATTERN.matcher(line).replaceAll("[MAC_REDACTED]");

        // 2. Mask custom UUIDs while keeping standard Bluetooth SIG 16/32-bit base UUIDs (e.g. 0x1812 HID)
        line = redactNonStandardUuids(line);

        // 3. Mask named device aliases & Wi-Fi SSIDs (e.g. name=张三的iPhone, ssid="HomeWiFi")
        line = NAMED_DEVICE_OR_SSID_PATTERN.matcher(line).replaceAll("$1$2[NAME_REDACTED]");

        // 4. Mask 17-char automotive VINs (must contain both letters and digits so class names stay intact)
        line = redactAutomotiveVins(line);

        // 5. Mask high-precision decimal GPS coordinates (4+ fractional digits)
        line = HIGH_PRECISION_COORD_PATTERN.matcher(line).replaceAll("[COORD_REDACTED]");

        // 6. Full-line email, phone, hex secret, license plate & WearDiagnostics scrub BEFORE truncation
        line = WearDiagnostics.sanitizeText(line.replace('\n', ' ').replace('\r', ' '));
        line = EMAIL_PATTERN.matcher(line).replaceAll("[EMAIL_REDACTED]");
        line = PHONE_PATTERN.matcher(line).replaceAll("[PHONE_REDACTED]");
        line = HEX_SECRET_PATTERN.matcher(line).replaceAll("[HEX_REDACTED]");
        line = CN_PLATE_PATTERN.matcher(line).replaceAll("[PLATE_REDACTED]");

        if (line.length() > MAX_LINE_CHARS) {
            line = line.substring(0, MAX_LINE_CHARS) + "…";
        }
        return line;
    }

    private static String redactNonStandardUuids(String input) {
        Matcher m = UUID_PATTERN.matcher(input);
        StringBuffer sb = null;
        while (m.find()) {
            String tail = (m.group(2) + "-" + m.group(3) + "-" + m.group(4) + "-" + m.group(5))
                    .toLowerCase(Locale.ROOT);
            if (BT_SIG_BASE_TAIL.equals(tail)) {
                continue;
            }
            if (sb == null) sb = new StringBuffer();
            m.appendReplacement(sb, "[UUID_REDACTED]");
        }
        if (sb == null) return input;
        m.appendTail(sb);
        return sb.toString();
    }

    private static String redactAutomotiveVins(String input) {
        Matcher m = VIN_CANDIDATE_PATTERN.matcher(input);
        StringBuffer sb = null;
        while (m.find()) {
            String token = m.group();
            if (!looksLikeRealVin(token)) continue;
            if (sb == null) sb = new StringBuffer();
            m.appendReplacement(sb, "[VIN_REDACTED]");
        }
        if (sb == null) return input;
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean looksLikeRealVin(String token) {
        if (token == null || token.length() != 17) return false;
        int letters = 0;
        int digits = 0;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
            } else if (c >= 'A' && c <= 'Z') {
                letters++;
            } else {
                return false;
            }
        }
        return letters >= 3 && digits >= 4;
    }

    static String enforceUtf8ByteCeiling(List<String> lines, int maxUtf8Bytes) {
        if (lines == null || lines.isEmpty() || maxUtf8Bytes <= 0) return "";
        int footerBytes = (TRUNCATION_FOOTER + "\n").getBytes(StandardCharsets.UTF_8).length;
        StringBuilder out = new StringBuilder();
        int usedBytes = 0;
        boolean truncated = false;

        for (int i = 0; i < lines.size(); i++) {
            String entry = lines.get(i);
            if (entry == null || entry.isEmpty()) continue;
            String withNewline = entry + "\n";
            int entryBytes = withNewline.getBytes(StandardCharsets.UTF_8).length;
            boolean hasMore = i < lines.size() - 1;
            int reserve = hasMore ? footerBytes : 0;
            if (usedBytes + entryBytes + reserve > maxUtf8Bytes) {
                truncated = true;
                break;
            }
            out.append(withNewline);
            usedBytes += entryBytes;
        }
        if (truncated && usedBytes + footerBytes <= maxUtf8Bytes) {
            out.append(TRUNCATION_FOOTER).append('\n');
        }
        return out.toString();
    }

    private static String runShizukuCommandOutput(String[] cmd, int maxChars) {
        java.lang.Process proc = null;
        try {
            Method newProc = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProc.setAccessible(true);
            Object raw = newProc.invoke(null, cmd, null, null);
            if (!(raw instanceof java.lang.Process)) return "";
            proc = (java.lang.Process) raw;
            try {
                proc.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            String out = readBounded(proc.getInputStream(), maxChars);
            boolean finished = proc.waitFor(CMD_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                proc.destroyForcibly();
            }
            return out;
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readBounded(InputStream stream, int maxChars) {
        if (stream == null || maxChars <= 0) return "";
        StringBuilder sb = new StringBuilder();
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8));
            char[] buf = new char[512];
            int n;
            while ((n = reader.read(buf)) != -1) {
                int remain = maxChars - sb.length();
                if (remain <= 0) break;
                sb.append(buf, 0, Math.min(n, remain));
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private static long safeElapsedRealtime() {
        try {
            return android.os.SystemClock.elapsedRealtime();
        } catch (Throwable unitTestEnv) {
            return System.currentTimeMillis();
        }
    }
}
