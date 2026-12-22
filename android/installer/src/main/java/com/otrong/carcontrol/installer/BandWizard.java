package com.otrong.carcontrol.installer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure state machine and zero-PII diagnostic formatter for the 4-step Vela installation wizard,
 * 4-node live transfer progress indicator, and AstroBox firmware-rejection fallback card.
 */
final class BandWizard {
    enum Step {
        SELECT_DEVICE,
        IMPORT_KEY,
        PAIR_AND_INSTALL,
        VERIFY_CONNECTION
    }

    enum TransferNode {
        IDLE,
        RESET_BOND,
        AUTHENTICATE,
        PUSH_RPK,
        AWAIT_RECEIPT
    }

    private static final Pattern SCRUB_HEX_KEY = Pattern.compile("(?i)(?:0x)?[0-9a-f]{24,64}");
    private static final Pattern SCRUB_MAC =
            Pattern.compile("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|\\b[0-9a-f]{12}\\b");
    private static final Pattern REJECT_CODE = Pattern.compile("代码\\s*(\\d+)");

    private BandWizard() {}

    static Step currentStep(boolean hasAddress, boolean hasAuthKey,
                            boolean canAutoReadFolder, boolean installCompleted) {
        if (!hasAddress) return Step.SELECT_DEVICE;
        if (installCompleted) return Step.VERIFY_CONNECTION;
        if (!hasAuthKey && !canAutoReadFolder) return Step.IMPORT_KEY;
        return Step.PAIR_AND_INSTALL;
    }

    static TransferNode classifyProgressStage(String stage) {
        if (stage == null || stage.isEmpty()) return TransferNode.IDLE;
        if (stage.contains("确认安装") || stage.contains("安装结果") || stage.contains("回执")) {
            return TransferNode.AWAIT_RECEIPT;
        }
        if (stage.contains("发送 RPK") || stage.contains("请求设备安装") || stage.contains("初始化穿戴安装")) {
            return TransferNode.PUSH_RPK;
        }
        if (stage.contains("认证") || stage.contains("匹配") || stage.contains("AuthKey") || stage.contains("正在连接穿戴设备")) {
            return TransferNode.AUTHENTICATE;
        }
        if (stage.contains("配对") || stage.contains("直连") || stage.contains("准备穿戴安装包")
                || stage.contains("下载并校验") || stage.contains("验证内置")) {
            return TransferNode.RESET_BOND;
        }
        return TransferNode.IDLE;
    }

    static String formatWizardBarText(Step active, String s1, String s2, String s3, String s4) {
        String[] labels = {s1, s2, s3, s4};
        int activeIdx = active.ordinal();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.length; i++) {
            if (i > 0) sb.append("  →  ");
            if (i < activeIdx) {
                sb.append("✓ ").append(labels[i]);
            } else if (i == activeIdx) {
                sb.append("【").append(i + 1).append(". ").append(labels[i]).append("】");
            } else {
                sb.append(i + 1).append(". ").append(labels[i]);
            }
        }
        return sb.toString();
    }

    static String formatTransferNodesText(TransferNode active, String n1, String n2, String n3, String n4) {
        if (active == TransferNode.IDLE) return "";
        String[] labels = {n1, n2, n3, n4};
        int activeIdx = active.ordinal() - 1;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.length; i++) {
            if (i > 0) sb.append(" › ");
            if (i < activeIdx) {
                sb.append("✓").append(labels[i]);
            } else if (i == activeIdx) {
                sb.append("● ").append(labels[i]);
            } else {
                sb.append("○ ").append(labels[i]);
            }
        }
        return sb.toString();
    }

    static String scrubSensitiveTokens(String text) {
        if (text == null || text.isEmpty()) return "未知错误";
        String scrubbed = SCRUB_HEX_KEY.matcher(text).replaceAll("[已脱敏密钥]");
        scrubbed = SCRUB_MAC.matcher(scrubbed).replaceAll("[已脱敏地址]");
        scrubbed = scrubbed.replaceAll("[\\r\\n]+", " · ").replaceAll("\\s+", " ").trim();
        return scrubbed.length() > 96 ? scrubbed.substring(0, 96) + "…" : scrubbed;
    }

    static String summarizeFailureStage(String rawMessage) {
        if (rawMessage == null || rawMessage.isEmpty()) return "连接或传输中断";
        Matcher code = REJECT_CODE.matcher(rawMessage);
        if (code.find()) {
            String num = code.group(1);
            String kind = "2".equals(num) ? "固件校验拒绝" : "设备侧安装拒绝";
            return kind + "（代码 " + num + "）";
        }
        String firstLine = rawMessage.split("\\R", 2)[0];
        return scrubSensitiveTokens(firstLine);
    }

    static String formatTroubleshootingSummary(String installerVersion, String profileLabel,
                                               String packageVariant, String packageVersion,
                                               String phoneManufacturer, String phoneModel,
                                               int androidApi, String rawFailureMessage,
                                               Instant timestamp, ZoneId zone) {
        String ver = (installerVersion == null || installerVersion.isEmpty())
                ? "unknown" : scrubSensitiveTokens(installerVersion);
        String modelLabel = (profileLabel == null || profileLabel.isEmpty())
                ? "未选型号" : scrubSensitiveTokens(profileLabel);
        String variant = (packageVariant == null || packageVariant.isEmpty())
                ? "RPK" : scrubSensitiveTokens(packageVariant);
        String pkgVer = (packageVersion == null || packageVersion.isEmpty())
                ? "内置包" : scrubSensitiveTokens(packageVersion);
        String brand = (phoneManufacturer == null || phoneManufacturer.isEmpty())
                ? "Android" : phoneManufacturer.trim();
        String phone = (phoneModel == null || phoneModel.isEmpty())
                ? "Phone" : phoneModel.trim();
        String stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
                .withZone(zone).format(timestamp);
        String stage = summarizeFailureStage(rawFailureMessage);
        return "【腕上车控安装求助摘要（已脱敏）】\n"
                + "穿戴与包：" + modelLabel + " · " + variant + " (" + pkgVer + ")\n"
                + "手机环境：" + brand + " " + phone + " · Android API " + androidApi + " · 助手 v" + ver + "\n"
                + "失败摘要：" + stage + " · " + stamp;
    }
}
