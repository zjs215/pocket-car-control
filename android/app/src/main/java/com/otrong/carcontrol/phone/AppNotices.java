package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/**
 * Shared copy constants and one-time display policy for the free-software notice,
 * optional support/donation entry, and community contributor acknowledgments.
 */
final class AppNotices {
    static final String PREFS_NAME = "app_notices";
    static final String KEY_FREE_NOTICE_SHOWN = "free_notice_shown_v1";

    static final String FREE_NOTICE_TITLE = "重要提醒：本软件完全免费";
    static final String FREE_NOTICE_MESSAGE =
            "口袋车控是完全免费且开源的工具，从未在任何渠道收费。如果你是通过付费购买或代安装获得的，请立即联系卖家退款。";
    static final String FREE_NOTICE_CONFIRM = "我知道了";

    static final String SUPPORT_GROUP_TITLE = "关于";
    static final String SUPPORT_ROW_TITLE = "支持与捐助";
    static final String SUPPORT_ROW_SUBTITLE = "开发不易，请作者喝杯咖啡";
    static final String SUPPORT_DIALOG_TITLE = "支持与捐助";
    static final String SUPPORT_DIALOG_MESSAGE =
            "适配不同车型和手表非常耗费时间与精力，日常开发、排查和调试也会持续产生 AI Token 等费用。如果这个工具帮到了你，欢迎在能力范围内随缘支持，所有基础功能永久免费。";
    static final String SUPPORT_DIALOG_CONFIRM = "前往支持页面";
    static final String SUPPORT_DIALOG_CANCEL = "关闭";
    static final String SUPPORT_URL = "https://otrong.com/support";
    static final String SUPPORT_OPEN_FAILED_TOAST = "未找到可用的浏览器，请手动访问 https://otrong.com/support";

    static final String SPECIAL_THANKS_CONTRIBUTOR = "捂耳听风";
    static final String SPECIAL_THANKS_TITLE = "特别鸣谢 · 捂耳听风";
    static final String SPECIAL_THANKS_BODY =
            "感谢网友「捂耳听风」提供小米背屏系统应用卡注册机制与后置镜头人脸验证技术思路分享。";

    private AppNotices() {}

    static boolean shouldShowFreeNotice(boolean alreadyShown,
                                        boolean screenReady,
                                        boolean otherDialogShowing,
                                        boolean coveredByOverlay) {
        return !alreadyShown && screenReady && !otherDialogShowing && !coveredByOverlay;
    }

    static boolean hasSeenFreeNotice(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_FREE_NOTICE_SHOWN, false);
    }

    static void markFreeNoticeShown(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_FREE_NOTICE_SHOWN, true).apply();
    }
}
