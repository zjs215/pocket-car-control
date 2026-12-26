package com.otrong.carcontrol.installer;

import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * Explicit licensing compliance, cryptographic audit boundary, and zero-secret logging guardrails
 * for the Watch APK daemonless ADB transport stack:
 * <ul>
 *   <li>Plain TCP ({@code :5555}) prioritizes {@code dev.mobile:dadb} (Apache-2.0, daemonless in-process socket).</li>
 *   <li>Android 11+ wireless debugging TLS 1.3 + SPAKE2 6-digit pairing &amp; USB Host OTG use
 *       {@code libadb-android-bc} (upstream {@code libadb-android} / {@code spake2-java} lineage).</li>
 *   <li>Compliance risk: upstream {@code spake2-java} / {@code libadb-android} lineage carries
 *       LGPL-3.0 / GPL-3.0-or-later copyleft obligations that must be honored on redistribution.</li>
 *   <li>Security boundary: the TLS 1.3 exporter + SPAKE2 implementation has NOT undergone formal
 *       independent security audit; restricted strictly to user-initiated RFC1918/ULA/link-local LAN or
 *       phone SoftAP sessions, with strict zero-logging of pairing codes or cryptographic key material.</li>
 * </ul>
 */
final class WatchTransportCompliance {
    static final String PRIMARY_TCP_TRANSPORT_ID = "dadb-1.2.10-apache-2.0";
    static final String TLS_SPAKE2_TRANSPORT_ID = "libadb-android-bc-3.5.1-spake2";
    static final String NOTICE_ASSET_PATH = "licenses/wearos-adb-compliance-notice.txt";
    static final String DADB_LICENSE_ASSET_PATH = "licenses/dadb-apache-2.0.txt";

    private static final Pattern PEM_BLOCK_PATTERN = Pattern.compile(
            "-----BEGIN [A-Z0-9 ]+-----[\\s\\S]*?-----END [A-Z0-9 ]+-----",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PEER_INFO_DUMP_PATTERN = Pattern.compile(
            "PeerInfo\\{[^}]*\\}",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LABELED_PAIRING_CODE_PATTERN = Pattern.compile(
            "(?i)(pin|code|pswd|password|passcode|pairing[_\\s-]*code|配对码)\\s*[:=：\\s]\\s*[0-9]{6}(?![0-9])");
    private static final Pattern LONG_HEX_SECRET_PATTERN = Pattern.compile(
            "\\b[0-9a-fA-F]{32,}\\b");
    private static final Pattern LONG_BASE64_KEY_PATTERN = Pattern.compile(
            "\\b[A-Za-z0-9+/]{64,}={0,2}\\b");

    private WatchTransportCompliance() {}

    /** Human-readable disclosure shown in the Watch open-source &amp; security compliance sheet. */
    static String complianceDisclosureSummary() {
        return "1. 免守护直连架构（Apache-2.0）：5555 端口直连通道优先采用开源 dadb（Apache-2.0）进程内 Socket 方案，"
                + "不启动任何后台 adb 守护进程，避免 Android 12–16 / targetSdk 35 后台进程限制杀断连接；全程纯开源实现，"
                + "未逆向、未调用、未捆绑任何闭源第三方工具 APK。\n\n"
                + "2. TLS 1.3 + SPAKE2 开源合规标注（LGPL-3.0 / Copyleft 风险边界）：Android 11+ 无线调试 6 位码配对与加密连接"
                + "基于 libadb-android-bc（上游 libadb-android / spake2-java 谱系，涉及 LGPL-3.0 / GPL-3.0-or-later 许可义务）"
                + "与 BouncyCastle（MIT）。开源分发须保留完整许可文件（已内置于 assets/licenses/），若闭源再分发须替换为洁净室许可实现或履行对应开源义务。\n\n"
                + "3. 未经独立密码学安全审计边界与零密钥日志红线：上述第三方 TLS 1.3 + SPAKE2 配对实现未经正式独立密码学安全审计，"
                + "仅限用户主动触发的本机热点或可信局域网内使用；本机 RSA 私钥由 Android Keystore AES-GCM 硬件密钥加密保护，"
                + "6 位配对码与密钥缓冲用后立即清零，严禁在任何日志、状态提示或诊断文件中记录密钥材料与配对码。";
    }

    /**
     * Scrubs any accidental pairing code, PEM certificate/private key, PeerInfo dump, long hex key,
     * or Base64 key material from untrusted exception/diagnostic strings.
     */
    static String scrubSensitiveText(String text) {
        return scrubSensitiveText(text, null);
    }

    /**
     * Scrubs sensitive cryptographic or pairing strings, additionally masking an exact transient
     * pairing secret if supplied by the caller before that secret buffer is wiped.
     */
    static String scrubSensitiveText(String text, String exactTransientPin) {
        if (text == null || text.isEmpty()) return "";
        String sanitized = text;
        if (exactTransientPin != null) {
            String trimmedPin = exactTransientPin.trim();
            if (!trimmedPin.isEmpty()) {
                sanitized = sanitized.replace(trimmedPin, "[已脱敏配对码]");
            }
        }
        sanitized = PEM_BLOCK_PATTERN.matcher(sanitized).replaceAll("[已脱敏密钥材料]");
        sanitized = PEER_INFO_DUMP_PATTERN.matcher(sanitized).replaceAll("PeerInfo{[已脱敏对端凭证]}");
        sanitized = LABELED_PAIRING_CODE_PATTERN.matcher(sanitized).replaceAll("$1=[已脱敏配对码]");
        sanitized = LONG_BASE64_KEY_PATTERN.matcher(sanitized).replaceAll("[已脱敏密钥材料]");
        sanitized = LONG_HEX_SECRET_PATTERN.matcher(sanitized).replaceAll("[已脱敏密钥]");
        return sanitized;
    }

    static void wipeSecret(char[] secret) {
        if (secret != null) {
            Arrays.fill(secret, '\0');
        }
    }

    static void wipeSecret(byte[] secret) {
        if (secret != null) {
            Arrays.fill(secret, (byte) 0);
        }
    }
}
