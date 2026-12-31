package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java presentation and progressive-disclosure rules for the streamlined Cockpit quick strip
 * (co-located Parking Memory + Recent Controls) and structured Vehicle Control Authorization card.
 */
final class CockpitControlBarPolicy {
    static final String MORE_MENU_BUTTON_LABEL = "组件与记录";
    static final String ARMED_CONCISE_SUBTITLE = "穿戴、语音与无感车控已就绪";

    enum AuthVisualTone {
        ARMED,
        WARNING,
        DISARMED_READY,
        DISARMED_BLOCKED
    }

    enum MaintenanceItem {
        CONFIGURE_WIDGET("配置小组件槽位"),
        LYNK_MANUAL_MARK("手动标记领克待验证按钮"),
        RECENT_CONTROLS("查看最近车控记录"),
        EXPORT_SNAPSHOT("导出适配诊断快照"),
        REBIND_WIDGET("重新绑定官方小组件");

        final String title;

        MaintenanceItem(String title) {
            this.title = title;
        }
    }

    private CockpitControlBarPolicy() {}

    /**
     * Suppresses the redundant "自动识别 · 1 车锁、2 空调..." line when the user is already viewing
     * the native graphical cockpit with 100% recognized slots and no 10-minute refresh expiry.
     */
    static boolean shouldShowRecognizedSlotSummary(
            boolean strictRefreshStale,
            boolean incompleteRecognitionVisible,
            boolean showingNativeCockpit,
            boolean hasRecognizedItems) {
        return shouldShowRecognizedSlotSummary(
                strictRefreshStale, incompleteRecognitionVisible, false, showingNativeCockpit, hasRecognizedItems);
    }

    static boolean shouldShowRecognizedSlotSummary(
            boolean strictRefreshStale,
            boolean incompleteRecognitionVisible,
            boolean duplicateLockIconsDropped,
            boolean showingNativeCockpit,
            boolean hasRecognizedItems) {
        if (strictRefreshStale) return true;
        if (!hasRecognizedItems) return false;
        return incompleteRecognitionVisible || duplicateLockIconsDropped || !showingNativeCockpit;
    }

    /**
     * Keeps the armed state compact unless an actionable warning such as accidental
     * foreground-launch on a background-capable brand or dropped duplicate lock icons
     * requires detailed explanation, while preserving full guidance whenever disarmed.
     */
    static boolean shouldShowInlineControlHint(
            boolean armed,
            boolean unnecessaryFgLaunch) {
        return shouldShowInlineControlHint(armed, unnecessaryFgLaunch, false);
    }

    static boolean shouldShowInlineControlHint(
            boolean armed,
            boolean unnecessaryFgLaunch,
            boolean duplicateLockIconsDropped) {
        return !armed || unnecessaryFgLaunch || duplicateLockIconsDropped;
    }

    static AuthVisualTone resolveAuthVisualTone(
            boolean armed,
            boolean unnecessaryFgLaunch,
            boolean strictRefreshStale,
            boolean hasReady) {
        return resolveAuthVisualTone(armed, unnecessaryFgLaunch, strictRefreshStale, hasReady, false);
    }

    static AuthVisualTone resolveAuthVisualTone(
            boolean armed,
            boolean unnecessaryFgLaunch,
            boolean strictRefreshStale,
            boolean hasReady,
            boolean duplicateLockIconsDropped) {
        if (armed) {
            return (unnecessaryFgLaunch || duplicateLockIconsDropped)
                    ? AuthVisualTone.WARNING : AuthVisualTone.ARMED;
        }
        if (strictRefreshStale || !hasReady) {
            return AuthVisualTone.DISARMED_BLOCKED;
        }
        if (duplicateLockIconsDropped) {
            return AuthVisualTone.WARNING;
        }
        return AuthVisualTone.DISARMED_READY;
    }

    static String resolveAuthMasterTitle(
            boolean armed,
            boolean strictRefreshStale,
            boolean showsUnavailable,
            boolean hasReady) {
        if (armed) return "车控已开启";
        if (strictRefreshStale) return "车况待刷新";
        if (showsUnavailable) return "小组件暂不可用";
        if (hasReady) return "车控未开启";
        return "待完成组件准备";
    }

    static String resolveAuthMasterSubtitle(
            boolean armed,
            boolean unnecessaryFgLaunch,
            String detailedHint) {
        return resolveAuthMasterSubtitle(armed, unnecessaryFgLaunch, false, detailedHint);
    }

    static String resolveAuthMasterSubtitle(
            boolean armed,
            boolean unnecessaryFgLaunch,
            boolean duplicateLockIconsDropped,
            String detailedHint) {
        String safeDetail = detailedHint == null ? "" : detailedHint.trim();
        if (armed && !unnecessaryFgLaunch && !duplicateLockIconsDropped) {
            return ARMED_CONCISE_SUBTITLE;
        }
        return safeDetail.isEmpty() ? ARMED_CONCISE_SUBTITLE : safeDetail;
    }

    /**
     * Surfaces a dedicated primary "配置小组件" button inline only while disarmed and blocked on
     * initial widget configuration (e.g., BYD unconfigured card or 0/4 unready configurable card).
     * Once controls are ready or armed, widget maintenance moves cleanly into the "组件与记录" menu.
     */
    static boolean shouldShowInlinePrimaryConfigureButton(
            boolean armed,
            boolean needsConfig,
            boolean hasReady,
            boolean canConfigure) {
        if (armed || !canConfigure) return false;
        return needsConfig || !hasReady;
    }

    static List<MaintenanceItem> buildMaintenanceMenuItems(
            boolean canConfigure,
            boolean showLynkManualMark,
            boolean hasRecentControls,
            boolean hasBoundCard) {
        List<MaintenanceItem> items = new ArrayList<MaintenanceItem>(5);
        if (canConfigure) {
            items.add(MaintenanceItem.CONFIGURE_WIDGET);
        }
        if (showLynkManualMark) {
            items.add(MaintenanceItem.LYNK_MANUAL_MARK);
        }
        if (hasRecentControls) {
            items.add(MaintenanceItem.RECENT_CONTROLS);
        }
        if (hasBoundCard) {
            items.add(MaintenanceItem.EXPORT_SNAPSHOT);
            items.add(MaintenanceItem.REBIND_WIDGET);
        }
        return items;
    }

    static String formatParkingPrimaryTitle(ParkingCard saved, boolean sideBySideWithRecent) {
        if (saved == null) {
            return sideBySideWithRecent ? "停车记忆" : "停车记忆卡";
        }
        return "停车 " + saved.description();
    }

    static String formatParkingSecondaryHint(ParkingCard saved, boolean sideBySideWithRecent, long now) {
        if (saved == null) {
            return "拍照或手填车位";
        }
        if (saved.hasReminder()) {
            return ParkingTimer.countdown(saved.remindAt(), now);
        }
        return sideBySideWithRecent ? saved.time() : (saved.time() + " 记录");
    }

    static String formatCompactParkingLabel(ParkingCard saved, boolean sideBySideWithRecent) {
        if (saved == null) {
            return sideBySideWithRecent
                    ? "停车记忆　›\n拍照或手填车位"
                    : "停车记忆卡　·　拍照或手填车位　›";
        }
        return sideBySideWithRecent
                ? ("停车 " + saved.description() + "　›\n" + saved.time())
                : ("停车　" + saved.description() + "　›\n" + saved.time() + " 记录");
    }

    static String formatCompactRecentControlLabel(String latestSummary) {
        if (latestSummary == null) return "";
        String trimmed = latestSummary.trim();
        if (trimmed.isEmpty()) return "";
        return "最近车控　›\n" + trimmed;
    }
}
