package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.WearConnectionDiagnostics.CompanionAppSnapshot;
import com.otrong.carcontrol.phone.WearConnectionDiagnostics.Diagnosis;
import com.otrong.carcontrol.phone.WearConnectionDiagnostics.RuntimeSnapshot;

import java.util.Set;

/** One in-memory comparison scoped to an open device dialog. */
final class WearConnectionReview {
    enum Trigger { SETTINGS, AUTHORIZATION, MANUAL }

    record Signal(WearDeviceMode mode, ModuleRegistry.Wear channel, String node, boolean ambiguous,
                  boolean confirmed, WearStatusReplies.Phase reply, long expiresAtMs) {
        static Signal waiting(WearDeviceMode mode, XiaomiNodeDiscovery.Result discovery,
                              Set<String> visibleNodes, String boundNode) {
            // An empty list is still a Xiaomi channel result, even without an identifiable device.
            boolean xiaomiResult = discovery != XiaomiNodeDiscovery.Result.INACTIVE
                    && discovery != XiaomiNodeDiscovery.Result.NO_SERVICE;
            ModuleRegistry.Wear channel = switch (mode) {
                case AUTO -> xiaomiResult || !visibleNodes.isEmpty() ? ModuleRegistry.Wear.VELA : null;
                case XIAOMI_VELA -> ModuleRegistry.Wear.VELA;
                case ANDROID_WATCH -> ModuleRegistry.Wear.SPP;
                case BLUEOS -> ModuleRegistry.Wear.BLUEOS_BLE;
                case ZEPP_OS -> ModuleRegistry.Wear.ZEPP_LOOPBACK;
                case HUAWEI -> ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE;
            };
            String node = visibleNodes.size() == 1 ? visibleNodes.iterator().next() : boundNode;
            return new Signal(mode, channel, node, visibleNodes.size() > 1, false,
                    WearStatusReplies.Phase.WAITING, 0L);
        }

        @Override public String toString() {
            return mode + "/" + channel + " confirmed=" + confirmed + " reply=" + reply;
        }
    }

    record Finding(String stage, String detail, String guidance, boolean launchCompanion) {
        Finding(String stage, String detail) { this(stage, detail, "", false); }
    }

    private Signal target;
    private String before;
    private Trigger pending;

    void begin(Trigger trigger, Signal signal, String stage) {
        target = signal;
        before = stage;
        pending = trigger == Trigger.MANUAL ? null : trigger;
    }

    boolean take(Trigger trigger) {
        if (pending != trigger) return false;
        pending = null;
        return true;
    }

    void reset() {
        target = null;
        before = null;
        pending = null;
    }

    void observe(Signal now) {
        if (target == null) return;
        if (target.mode() != now.mode() || target.ambiguous() || now.ambiguous()
                || (target.channel() != null && target.channel() != now.channel())
                || (!target.node().isEmpty() && !target.node().equals(now.node()))) {
            // A successful trip to Settings still needs one fresh check, even if the device changed.
            target = null;
            before = null;
        } else {
            // A gate such as Bluetooth off can precede the first identifiable device.
            target = now;
        }
    }

    String comparison(Signal now, String stage) {
        observe(now);
        if (before == null || pending != null) return "";
        return before.equals(stage) ? "复查结果未变 · " + stage : "复查 · " + before + " → " + stage;
    }

    static Finding finding(Signal signal, RuntimeSnapshot facts, Diagnosis diagnosis) {
        if (signal.ambiguous()) {
            return new Finding("检测到多台设备", "请只打开一台设备上的腕上车控，再检查车况回复。");
        }
        String companion = companionState(signal, facts);
        if (signal.confirmed()) {
            String channel = companion + "已收到表端消息";
            return switch (signal.reply()) {
                case WAITING -> new Finding("等待车况请求", channel + " · 请在表端打开车况");
                case REQUESTED -> new Finding("已收到车况请求", channel + " · 正在回复车况");
                case SUBMITTED -> new Finding("手机已提交回复", channel + " · 请在表端核对车况显示");
                case FAILED -> new Finding("车况回复失败", channel + " · 请在表端重新请求车况");
            };
        }
        CompanionAppSnapshot restricted = switch (diagnosis.verdict()) {
            case VELA_XMS_EMPTY_MI_HEALTH_RESTRICTED_OR_STOPPED -> facts.miHealth();
            case BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED -> facts.vivoHealth();
            default -> null;
        };
        String stage = switch (diagnosis.verdict()) {
            case SERVICE_STOPPED -> "穿戴通信已停止";
            case BLUETOOTH_PERMISSION_MISSING -> "缺少附近设备权限";
            case BLUETOOTH_DISABLED -> "蓝牙已关闭";
            case COMPANION_DISABLED -> diagnosis.headline();
            case VELA_SERVICE_MISSING -> "小米穿戴服务不可用";
            case VELA_NODE_VISIBLE_NEEDS_AUTH -> "等待设备授权";
            case VELA_AUTH_INCOMPLETE, VELA_AUTH_TIMEOUT -> diagnosis.headline();
            case VELA_NODE_VISIBLE_MISSING_OR_MISMATCHED_RPK -> "请检查穿戴安装包";
            case VELA_NODE_VISIBLE_WAITING_WATCH_OPEN -> "等待打开腕上车控";
            case VELA_NODE_VISIBLE_CHECKING, VELA_QUERY_PENDING -> "正在检查穿戴设备";
            case VELA_QUERY_FAILED -> "设备查询失败";
            case VELA_XMS_EMPTY_MI_HEALTH_RESTRICTED_OR_STOPPED, BLUEOS_VIVO_HEALTH_RESTRICTED_OR_STOPPED ->
                    restricted != null && restricted.forceStopped() ? "请打开伴侣应用" : "请检查后台运行设置";
            case VELA_XMS_EMPTY_SPP_V1, VELA_XMS_EMPTY_POST_INSTALL_RECONNECT, VELA_XMS_EMPTY_BT_DISCONNECTED,
                    VELA_XMS_EMPTY_CHANNEL_OCCUPIED_OR_AUTH, VELA_XMS_EMPTY_NO_PEER_VISIBLE -> "设备列表为空";
            case CHANNEL_MISMATCH_BLUEOS_WATCH, CHANNEL_MISMATCH_OTHER_ANDROID_WATCH,
                    CHANNEL_MISMATCH_XIAOMI_ANDROID_WATCH, CHANNEL_MISMATCH_ZEPP_WATCH,
                    CHANNEL_MISMATCH_HUAWEI_LITE_WATCH,
                    CHANNEL_MISMATCH_HUAWEI_STAGE_WATCH -> "请核对穿戴类型";
            case DEVICE_UNSUPPORTED_REDMI_WATCH_4, DEVICE_UNSUPPORTED_XIAOMI_RTOS,
                    DEVICE_UNSUPPORTED_OTHER_RTOS -> "设备暂不支持";
            case CONNECTED_ACTIVE, WAITING_NON_VELA_CHANNEL -> "等待表端连接";
        };
        String detail = diagnosis.verdict() == WearConnectionDiagnostics.Verdict.COMPANION_DISABLED
                ? "" : companion + "尚未收到表端消息";
        if (restricted != null) {
            String name = "「" + restricted.label() + "」";
            String hint = restricted.forceStopped()
                    ? "打开" + name + "确认设备已连接，再在穿戴设备上打开「腕上车控」。"
                    : "先确认" + name + "能同步。若锁屏后断开，请在应用设置中允许它在后台运行。";
            return new Finding(stage, detail, hint, restricted.forceStopped());
        }
        String hint = "";
        if (diagnosis.hasModalGuidance()) {
            boolean shortHint = diagnosis.headline().equals(stage)
                    || diagnosis.verdict() == WearConnectionDiagnostics.Verdict.BLUETOOTH_DISABLED
                    || diagnosis.verdict() == WearConnectionDiagnostics.Verdict.BLUETOOTH_PERMISSION_MISSING;
            hint = shortHint ? diagnosis.detail() : (diagnosis.headline() + "\n" + diagnosis.detail()).trim();
        }
        return new Finding(stage, detail, hint, false);
    }

    private static String companionState(Signal signal, RuntimeSnapshot facts) {
        if (signal.channel() == null) return "";
        CompanionAppSnapshot app = switch (signal.channel()) {
            case VELA -> facts.miHealth();
            case BLUEOS_BLE -> facts.vivoHealth();
            case ZEPP_LOOPBACK -> facts.zeppApp();
            case SPP, HUAWEI_WEAR_ENGINE -> null;
        };
        if (app == null) return "";
        if (!app.installed()) return "未检测到「" + app.label() + "」 · ";
        if (!app.appEnabled()) return app.label() + "已停用 · ";
        return app.label() + (app.forceStopped() ? "已停止" : "已启用") + " · ";
    }
}
