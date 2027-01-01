package com.otrong.carcontrol.phone;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java diagnostic formatting helpers for wearable connectivity and crash troubleshooting.
 */
final class WearDiagnostics {
    private static final Pattern MAC_PATTERN = Pattern.compile("(?i)\\b([0-9a-f]{2}(?::[0-9a-f]{2}){3}):([0-9a-f]{2}:[0-9a-f]{2})\\b");
    private static final Pattern VIN_PATTERN = Pattern.compile("\\b[A-HJ-NPR-Z0-9]{17}\\b");
    private static final int MAX_UNWRAP_DEPTH = 16;

    record ExtendedProbeSections(
            String keepAliveSection,
            String activeConfigSection,
            String targetProviderCatalogSection,
            String controlMicroTraceSection,
            String bleBlackboxSection,
            String wearWireMiniLogSection
    ) {
        static final ExtendedProbeSections EMPTY = new ExtendedProbeSections("", "", "", "", "", "");
    }

    private WearDiagnostics() {}

    static Throwable unwrap(Throwable error) {
        Throwable root = error;
        for (int depth = 0; root != null && depth < MAX_UNWRAP_DEPTH; depth++) {
            Throwable next = null;
            if (root instanceof UndeclaredThrowableException undeclared) {
                next = undeclared.getUndeclaredThrowable();
                if (next == null) next = undeclared.getCause();
            } else if (root instanceof InvocationTargetException invocation) {
                next = invocation.getTargetException();
                if (next == null) next = invocation.getCause();
            } else if (root.getClass() == RuntimeException.class) {
                next = root.getCause();
            }
            if (next == null || next == root) break;
            root = next;
        }
        return root;
    }

    static boolean isReflectionProxyWrapper(Throwable error) {
        Throwable cursor = error;
        for (int depth = 0; cursor != null && depth < MAX_UNWRAP_DEPTH; depth++) {
            if (cursor instanceof UndeclaredThrowableException || cursor instanceof InvocationTargetException) {
                return true;
            }
            if (cursor.getClass() != RuntimeException.class) {
                return false;
            }
            Throwable next = cursor.getCause();
            if (next == cursor) return false;
            cursor = next;
        }
        return false;
    }

    static boolean isDeadBinderError(Throwable error) {
        Throwable root = unwrap(error);
        for (Class<?> type = root == null ? null : root.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            String simple = type.getSimpleName();
            if ("android.os.DeadObjectException".equals(name)
                    || "android.os.DeadSystemException".equals(name)
                    || "DeadObjectException".equals(simple)
                    || "DeadSystemException".equals(simple)) {
                return true;
            }
        }
        return false;
    }

    static boolean isRemoteBinderError(Throwable error) {
        if (isDeadBinderError(error)) return true;
        Throwable root = unwrap(error);
        for (Class<?> type = root == null ? null : root.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            String simple = type.getSimpleName();
            if ("android.os.RemoteException".equals(name)
                    || "RemoteException".equals(simple)
                    || "TransactionTooLargeException".equals(simple)) {
                return true;
            }
        }
        return false;
    }

    static boolean isNotRegisteredListenerError(Throwable error) {
        Throwable root = unwrap(error);
        return root instanceof IllegalStateException && "you have not registered".equals(root.getMessage());
    }

    static boolean isAlreadyRegisteredListenerError(Throwable error) {
        Throwable root = unwrap(error);
        return root instanceof IllegalStateException && "you have registered".equals(root.getMessage());
    }

    static boolean isKnownListenerTargetInvalidError(Throwable error) {
        Throwable root = unwrap(error);
        if (root == null) return false;
        String type = root.getClass().getSimpleName();
        return "DeviceDisconnectedException".equals(type)
                || "AppNotInstalledException".equals(type)
                || "SignatureVerifyFailedException".equals(type)
                || "PermissionDeniedException".equals(type);
    }

    static boolean isMissingWearAppError(Throwable error) {
        Throwable root = unwrap(error);
        if (root == null) return false;
        String type = root.getClass().getSimpleName();
        return "AppNotInstalledException".equals(type) || "SignatureVerifyFailedException".equals(type);
    }

    static String describeSdkError(Throwable error) {
        Throwable root = unwrap(error);
        if (root == null) return "未知错误";
        String type = root.getClass().getSimpleName();
        String message = root.getMessage();
        return switch (type) {
            case "AppNotInstalledException" -> "未检测到腕上车控 RPK（若用手表 APK 请忽略，AppNotInstalled）";
            case "SignatureVerifyFailedException" -> "手机 APK 与手表 RPK 签名证书不一致 (SignatureVerifyFailed)";
            case "PermissionDeniedException" -> "小米运动健康拒绝了设备通信授权 (PermissionDenied)";
            case "DeviceDisconnectedException" -> "穿戴设备未连接或已断开 (DeviceDisconnected)";
            case "DeadObjectException", "DeadSystemException" -> {
                String base = "小米运动健康跨进程通道已断开 (" + type + ")";
                yield (message == null || message.trim().isEmpty()) ? base : base + ": " + message.trim();
            }
            default -> {
                if (message == null || message.trim().isEmpty()) {
                    yield type.isEmpty() ? "未知异常" : type;
                }
                yield type + ": " + message.trim();
            }
        };
    }

    static String formatNodeLabel(String id, String name) {
        String shortId = shortenId(id);
        if (name == null || name.trim().isEmpty()) return shortId;
        if (shortId.isEmpty()) return name.trim();
        return name.trim() + " (" + shortId + ")";
    }

    private static String shortenId(String id) {
        if (id == null) return "";
        String trimmed = id.trim();
        if (trimmed.length() <= 10) return trimmed;
        return trimmed.substring(0, 4) + "…" + trimmed.substring(trimmed.length() - 4);
    }

    static String compactLinkStatus(String linkStatus, boolean serviceRunning) {
        if (!serviceRunning) return "通信未启动";
        if (linkStatus == null || linkStatus.trim().isEmpty()) return "正在等待连接";
        if (linkStatus.equals("已收到手环消息") || linkStatus.equals("已收到手表消息")
                || linkStatus.equals("已收到穿戴设备消息")) {
            return "应用已连接";
        }
        if (linkStatus.startsWith("等待手表重连")) return "等待手表重连";
        if (linkStatus.startsWith("手表已连接")) return "手表已连接";
        if (linkStatus.equals("手环已连接，等待打开腕上车控")) return "设备已连接，等待打开腕上车控";
        if (linkStatus.equals("通信服务未启动") || linkStatus.equals("正在连接小米运动健康")) {
            return "正在等待连接";
        }
        return linkStatus;
    }

    static boolean isWarningStatus(String status) {
        if (status == null) return false;
        return status.contains("失败") || status.contains("无法") || status.contains("超时")
                || status.contains("未授予") || status.contains("未检测") || status.contains("未安装")
                || status.contains("不一致");
    }

    static String formatDiagnosticExport(
            String appVersion,
            int sdkInt,
            String deviceModel,
            String environmentSummary,
            boolean serviceRunning,
            String linkStatus,
            boolean canAuthorize,
            boolean authorizing,
            List<GarageApp.UiEvent> events) {
        StringBuilder out = new StringBuilder();
        out.append("口袋车控诊断信息\n");
        out.append("伴侣版本: ").append(appVersion).append('\n');
        out.append("系统: Android API ").append(sdkInt).append(" / ").append(deviceModel).append('\n');
        if (environmentSummary != null && !environmentSummary.isEmpty()) {
            out.append("通道环境: ").append(environmentSummary).append('\n');
        }
        out.append("通信服务: ").append(serviceRunning ? "运行中" : "已停止")
                .append(" | 状态: ").append(linkStatus)
                .append(" | 可授权: ").append(canAuthorize)
                .append(" | 授权等待中: ").append(authorizing).append('\n');
        out.append("--- 最近运行日志 ---\n");
        if (events == null || events.isEmpty()) {
            out.append("暂无记录\n");
            return out.toString();
        }
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        for (int i = events.size() - 1; i >= 0; i--) {
            GarageApp.UiEvent event = events.get(i);
            out.append('[').append(time.format(new Date(event.time()))).append("] ");
            if (event.warning()) out.append("[!] ");
            out.append(event.title());
            if (event.detail() != null && !event.detail().isEmpty()) {
                out.append(" — ").append(event.detail());
            }
            out.append('\n');
        }
        return out.toString();
    }

    static String sanitizeText(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher mac = MAC_PATTERN.matcher(text);
        String maskedMac = mac.replaceAll("**:**:**:**:$2");
        return VIN_PATTERN.matcher(maskedMac).replaceAll("[VIN_REDACTED]");
    }

    static String formatWearablePeerSection(
            WearDeviceMode mode,
            WearVersionTracker.Snapshot wearVersion,
            List<String> connectedNodes,
            String themeSyncText,
            boolean hasBlueOsTarget,
            String blueOsStatus,
            boolean hasZeppTarget,
            String zeppStatus) {
        return formatWearablePeerSection(
                mode,
                wearVersion,
                connectedNodes,
                themeSyncText,
                hasBlueOsTarget,
                blueOsStatus,
                hasZeppTarget,
                zeppStatus,
                "",
                "",
                "",
                "");
    }

    static String formatWearablePeerSection(
            WearDeviceMode mode,
            WearVersionTracker.Snapshot wearVersion,
            List<String> connectedNodes,
            String themeSyncText,
            boolean hasBlueOsTarget,
            String blueOsStatus,
            boolean hasZeppTarget,
            String zeppStatus,
            String zeppListenerDiagnostic) {
        return formatWearablePeerSection(
                mode,
                wearVersion,
                connectedNodes,
                themeSyncText,
                hasBlueOsTarget,
                blueOsStatus,
                hasZeppTarget,
                zeppStatus,
                zeppListenerDiagnostic,
                "",
                "",
                "");
    }

    static String formatWearablePeerSection(
            WearDeviceMode mode,
            WearVersionTracker.Snapshot wearVersion,
            List<String> connectedNodes,
            String themeSyncText,
            boolean hasBlueOsTarget,
            String blueOsStatus,
            boolean hasZeppTarget,
            String zeppStatus,
            String zeppListenerDiagnostic,
            String connectionRadarSection) {
        return formatWearablePeerSection(
                mode,
                wearVersion,
                connectedNodes,
                themeSyncText,
                hasBlueOsTarget,
                blueOsStatus,
                hasZeppTarget,
                zeppStatus,
                zeppListenerDiagnostic,
                "",
                "",
                connectionRadarSection);
    }

    static String formatWearablePeerSection(
            WearDeviceMode mode,
            WearVersionTracker.Snapshot wearVersion,
            List<String> connectedNodes,
            String themeSyncText,
            boolean hasBlueOsTarget,
            String blueOsStatus,
            boolean hasZeppTarget,
            String zeppStatus,
            String zeppListenerDiagnostic,
            String huaweiEnvSummary,
            String huaweiStatus) {
        return formatWearablePeerSection(
                mode,
                wearVersion,
                connectedNodes,
                themeSyncText,
                hasBlueOsTarget,
                blueOsStatus,
                hasZeppTarget,
                zeppStatus,
                zeppListenerDiagnostic,
                huaweiEnvSummary,
                huaweiStatus,
                "");
    }

    static String formatWearablePeerSection(
            WearDeviceMode mode,
            WearVersionTracker.Snapshot wearVersion,
            List<String> connectedNodes,
            String themeSyncText,
            boolean hasBlueOsTarget,
            String blueOsStatus,
            boolean hasZeppTarget,
            String zeppStatus,
            String zeppListenerDiagnostic,
            String huaweiEnvSummary,
            String huaweiStatus,
            String connectionRadarSection) {
        StringBuilder out = new StringBuilder();
        out.append("穿戴模式: ").append(mode == null ? "-" : mode.shortLabel);
        if (wearVersion != null && !wearVersion.version().isEmpty()) {
            out.append(" | 已上报穿戴版本: v").append(sanitizeText(wearVersion.version()))
                    .append(" (").append(sanitizeText(wearVersion.channelLabel())).append(')');
        } else {
            out.append(" | 已上报穿戴版本: 暂无");
        }
        out.append('\n');
        out.append("在线节点: ");
        if (connectedNodes == null || connectedNodes.isEmpty()) {
            out.append("无活跃节点\n");
        } else {
            out.append(sanitizeText(String.join(", ", connectedNodes))).append('\n');
        }
        if (themeSyncText != null && !themeSyncText.trim().isEmpty()) {
            out.append("主题同步: ").append(sanitizeText(themeSyncText.trim())).append('\n');
        }
        if (mode != null && mode.showsBlueOsControls()) {
            out.append("蓝河绑定: ").append(hasBlueOsTarget ? "已绑定" : "未绑定");
            if (blueOsStatus != null && !blueOsStatus.trim().isEmpty()) {
                out.append(" | ").append(sanitizeText(blueOsStatus.trim()));
            }
            out.append('\n');
        }
        if (mode != null && mode.showsZeppControls()) {
            out.append("华米配对: ").append(hasZeppTarget ? "已配对" : "未配对");
            if (zeppStatus != null && !zeppStatus.trim().isEmpty()) {
                out.append(" | ").append(sanitizeText(zeppStatus.trim()));
            }
            out.append('\n');
            if (zeppListenerDiagnostic != null && !zeppListenerDiagnostic.trim().isEmpty()) {
                out.append("华米回环监听: ").append(sanitizeText(zeppListenerDiagnostic.trim())).append('\n');
            }
        }
        if (mode != null && mode.showsHuaweiControls()) {
            out.append("华为穿戴: ").append(huaweiEnvSummary == null || huaweiEnvSummary.trim().isEmpty()
                    ? "-" : sanitizeText(huaweiEnvSummary.trim()));
            if (huaweiStatus != null && !huaweiStatus.trim().isEmpty()) {
                out.append(" | ").append(sanitizeText(huaweiStatus.trim()));
            }
            out.append('\n');
        }
        if (connectionRadarSection != null && !connectionRadarSection.trim().isEmpty()) {
            String sanitizedRadar = sanitizeText(connectionRadarSection.trim());
            out.append(sanitizedRadar).append('\n');
        }
        return out.toString();
    }

    static String formatWidgetSnapshot(
            BrandConfig brand,
            boolean hasPrimaryCard,
            boolean hasValidReading,
            boolean armed,
            Map<CarAction, BrandAdapter.Control> controls) {
        return formatWidgetSnapshot(brand, hasPrimaryCard, hasValidReading, "", armed, controls);
    }

    static String formatWidgetSnapshot(
            BrandConfig brand,
            boolean hasPrimaryCard,
            boolean hasValidReading,
            String invalidReadingReason,
            boolean armed,
            Map<CarAction, BrandAdapter.Control> controls) {
        return formatWidgetSnapshot(
                brand,
                hasPrimaryCard,
                hasValidReading,
                invalidReadingReason,
                armed,
                controls,
                Collections.emptySet());
    }

    static String formatWidgetSnapshot(
            BrandConfig brand,
            boolean hasPrimaryCard,
            boolean hasValidReading,
            String invalidReadingReason,
            boolean armed,
            Map<CarAction, BrandAdapter.Control> controls,
            Set<String> droppedDuplicateLockSlots) {
        StringBuilder out = new StringBuilder();
        out.append("品牌: ").append(brand == null ? "未选择" : brand.brand.name())
                .append(" (").append(brand == null ? "-" : brand.name).append(')')
                .append(" | 绑定卡片: ").append(hasPrimaryCard)
                .append(" | 有效车况: ").append(hasValidReading);
        if (hasPrimaryCard && !hasValidReading && invalidReadingReason != null && !invalidReadingReason.isEmpty()) {
            out.append(" (").append(sanitizeText(invalidReadingReason)).append(')');
        }
        out.append(" | 允许车控: ").append(armed).append('\n');
        if (droppedDuplicateLockSlots != null && !droppedDuplicateLockSlots.isEmpty()) {
            out.append("槽位诊断: ").append(WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT)
                    .append(" (slots=").append(sanitizeText(String.join(",", droppedDuplicateLockSlots)))
                    .append(")\n");
        }
        if (controls == null || controls.isEmpty()) {
            out.append("槽位快照: 无可用控件\n");
            return out.toString();
        }
        for (var entry : controls.entrySet()) {
            CarAction action = entry.getKey();
            BrandAdapter.Control control = entry.getValue();
            BrandAdapter.Target target = control == null ? null : control.target();
            CarAction canonical = brand != null ? brand.canonicalControlAction(action) : action;
            out.append("  - action=").append(action.id);
            if (canonical != null && canonical != action) {
                out.append('(').append(canonical.id).append(')');
            }
            String diagLabel = control != null ? control.slotLabel() : "";
            if (diagLabel.isEmpty() && brand != null && brand.isTwoWheel()) {
                diagLabel = brand.defaultActionLabel(action);
            }
            if (!diagLabel.isEmpty()) {
                out.append(" | label=").append(sanitizeText(diagLabel));
            }
            if (target == null) {
                out.append(" | target=null");
            } else {
                out.append(" | slot=").append(target.slot())
                        .append(" | dir=").append(target.direction() == null ? "-" : target.direction().name())
                        .append(" | state=").append(control.slotState().isEmpty() ? "ready" : control.slotState());
                String category = target.lynkCategory();
                if (!category.isEmpty()) out.append(" | category=").append(category);
            }
            if (control != null && !control.blockedReason().isEmpty()) {
                out.append(" | blocked=").append(sanitizeText(control.blockedReason()));
            }
            out.append('\n');
        }
        return out.toString();
    }

    static String formatSanitizedDiagnosticBundle(
            String appVersion,
            int sdkInt,
            String deviceModel,
            String environmentSummary,
            boolean serviceRunning,
            String linkStatus,
            boolean canAuthorize,
            boolean authorizing,
            String widgetSnapshot,
            List<ActionRouter.DispatchHistoryEntry> dispatches,
            List<CarProximityEngine.TransitionEntry> transitions,
            List<GarageApp.UiEvent> events) {
        return formatSanitizedDiagnosticBundle(
                appVersion,
                sdkInt,
                deviceModel,
                environmentSummary,
                serviceRunning,
                linkStatus,
                canAuthorize,
                authorizing,
                "",
                widgetSnapshot,
                dispatches,
                transitions,
                events,
                "");
    }

    static String formatSanitizedDiagnosticBundle(
            String appVersion,
            int sdkInt,
            String deviceModel,
            String environmentSummary,
            boolean serviceRunning,
            String linkStatus,
            boolean canAuthorize,
            boolean authorizing,
            String wearPeerSection,
            String widgetSnapshot,
            List<ActionRouter.DispatchHistoryEntry> dispatches,
            List<CarProximityEngine.TransitionEntry> transitions,
            List<GarageApp.UiEvent> events,
            String crashSection) {
        return formatSanitizedDiagnosticBundle(
                appVersion,
                sdkInt,
                deviceModel,
                environmentSummary,
                serviceRunning,
                linkStatus,
                canAuthorize,
                authorizing,
                wearPeerSection,
                widgetSnapshot,
                ExtendedProbeSections.EMPTY,
                dispatches,
                transitions,
                events,
                crashSection);
    }

    static String formatSanitizedDiagnosticBundle(
            String appVersion,
            int sdkInt,
            String deviceModel,
            String environmentSummary,
            boolean serviceRunning,
            String linkStatus,
            boolean canAuthorize,
            boolean authorizing,
            String wearPeerSection,
            String widgetSnapshot,
            ExtendedProbeSections probes,
            List<ActionRouter.DispatchHistoryEntry> dispatches,
            List<CarProximityEngine.TransitionEntry> transitions,
            List<GarageApp.UiEvent> events,
            String crashSection) {
        ExtendedProbeSections ext = probes == null ? ExtendedProbeSections.EMPTY : probes;
        StringBuilder out = new StringBuilder();
        out.append("口袋车控脱敏诊断包\n");
        out.append("伴侣版本: ").append(appVersion).append('\n');
        out.append("系统: Android API ").append(sdkInt).append(" / ").append(deviceModel).append('\n');
        if (environmentSummary != null && !environmentSummary.isEmpty()) {
            out.append("通道环境: ").append(sanitizeText(environmentSummary)).append('\n');
        }
        out.append("通信服务: ").append(serviceRunning ? "运行中" : "已停止")
                .append(" | 握手状态: ").append(sanitizeText(linkStatus))
                .append(" | 可授权: ").append(canAuthorize)
                .append(" | 授权等待中: ").append(authorizing).append('\n');

        appendSectionIfPresent(out, "--- 双端保活、权限与退出死因断面 ---", ext.keepAliveSection());
        appendSectionIfPresent(out, "--- 生效规则与多车/策略配置指纹 ---", ext.activeConfigSection());

        if (wearPeerSection != null && !wearPeerSection.isEmpty()) {
            out.append("--- 穿戴跨端连接与版本明细 ---\n");
            out.append(wearPeerSection);
        }
        appendSectionIfPresent(out, "--- 穿戴跨端最近报文黑匣子（最多 30 条） ---", ext.wearWireMiniLogSection());

        out.append("--- 品牌与小组件脱敏快照 ---\n");
        out.append(widgetSnapshot == null || widgetSnapshot.isEmpty() ? "暂无\n" : widgetSnapshot);
        appendSectionIfPresent(out, "--- 目标车企包桌面组件与广播权限全量清单 ---", ext.targetProviderCatalogSection());
        appendSectionIfPresent(out, "--- 控车微窗口前后帧变化黑匣子（最多 10 条） ---", ext.controlMicroTraceSection());
        appendSectionIfPresent(out, "--- 蓝牙钥匙近 3 分钟 RSSI 与标定黑匣子 ---", ext.bleBlackboxSection());

        if (crashSection != null && !crashSection.isEmpty()) {
            out.append("--- 最近 7 天脱敏闪退留存 ---\n");
            out.append(crashSection);
        }

        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        out.append("--- 最近 ActionRouter 派发（最多 20 条） ---\n");
        if (dispatches == null || dispatches.isEmpty()) {
            out.append("暂无派发记录\n");
        } else {
            for (int i = dispatches.size() - 1; i >= 0; i--) {
                ActionRouter.DispatchHistoryEntry item = dispatches.get(i);
                out.append('[').append(time.format(new Date(item.timeMs()))).append("] ")
                        .append(item.entry()).append(" | ").append(item.action())
                        .append(" -> ").append(item.state());
                if (item.note() != null && !item.note().isEmpty()) {
                    out.append(" (").append(sanitizeText(item.note())).append(')');
                }
                out.append('\n');
            }
        }

        out.append("--- 最近蓝牙钥匙状态机转移（最多 ").append(CarProximityEngine.TRANSITION_LIMIT).append(" 条） ---\n");
        if (transitions == null || transitions.isEmpty()) {
            out.append("暂无状态机转移记录\n");
        } else {
            int first = Math.max(0, transitions.size() - CarProximityEngine.TRANSITION_LIMIT);
            for (int i = transitions.size() - 1; i >= first; i--) {
                CarProximityEngine.TransitionEntry item = transitions.get(i);
                out.append('[').append(time.format(new Date(item.timeMs()))).append("] ")
                        .append(item.fromState()).append(" -> ").append(item.toState());
                if (item.detail() != null && !item.detail().isEmpty()) {
                    out.append(" (").append(sanitizeText(item.detail())).append(')');
                }
                out.append('\n');
            }
        }

        out.append("--- 最近运行日志 ---\n");
        if (events == null || events.isEmpty()) {
            out.append("暂无记录\n");
        } else {
            for (int i = events.size() - 1; i >= 0; i--) {
                GarageApp.UiEvent event = events.get(i);
                out.append('[').append(time.format(new Date(event.time()))).append("] ");
                if (event.warning()) out.append("[!] ");
                out.append(sanitizeText(event.title()));
                if (event.detail() != null && !event.detail().isEmpty()) {
                    out.append(" — ").append(sanitizeText(event.detail()));
                }
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static void appendSectionIfPresent(StringBuilder out, String heading, String content) {
        if (content == null || content.isBlank()) return;
        out.append(heading).append('\n');
        out.append(content);
        if (!content.endsWith("\n")) out.append('\n');
    }
}
