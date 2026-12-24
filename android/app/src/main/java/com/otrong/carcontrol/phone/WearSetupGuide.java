package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Resolves and delivers wearable-to-phone setup requests ({@code type="open_phone"}), jumping
 * straight to brand/widget configuration when the companion app is in foreground or posting a
 * high-priority actionable notification when in background.
 */
final class WearSetupGuide {
    static final String CHANNEL_ID = "wear_setup_guide";
    static final String EXTRA_IN_APP_TOAST = "com.otrong.carcontrol.phone.EXTRA_WEAR_SETUP_TOAST";
    static final int NOTIFICATION_ID = 4208;
    private static final long NOTIFICATION_TIMEOUT_MS = 180_000L;

    record Prompt(
            String status,
            String wearReplyMessage,
            String notificationTitle,
            String notificationBody,
            String inAppToast) {}

    private WearSetupGuide() {}

    static Prompt resolvePrompt(
            boolean needsBrandSelection,
            String brandName,
            boolean hasBoundCard,
            boolean cardNeedsConfig,
            boolean readOnlyNoData,
            boolean phoneVisible,
            boolean notificationsEnabled) {
        String label = (brandName == null || brandName.trim().isEmpty()) ? "车辆" : brandName.trim();
        if (needsBrandSelection) {
            String title = "在手机选择车辆品牌";
            String body = "穿戴端已连接，点击选择品牌并添加车控小组件";
            String toast = "穿戴端请求绑定车辆：请先选择您的车辆品牌";
            if (phoneVisible) {
                return new Prompt("opened", "已在手机打开选车页，请选择品牌并添加组件", title, body, toast);
            }
            if (notificationsEnabled) {
                return new Prompt("notified", "已向手机发送通知，点开即可选择品牌", title, body, toast);
            }
            return new Prompt("manual", "请在手机打开「口袋车控」选择品牌并添加组件", title, body, toast);
        }

        if (!hasBoundCard || cardNeedsConfig) {
            String title = "点击完成" + label + "组件绑定";
            String body = "穿戴端已连接，添加" + label + "官方车控小组件后即可抬腕控车";
            String toast = "穿戴端已连接，请在首页添加" + label + "小组件";
            if (phoneVisible) {
                return new Prompt("opened", "已在手机打开口袋车控，请添加" + label + "组件", title, body, toast);
            }
            if (notificationsEnabled) {
                return new Prompt("notified", "已向手机发送通知，点开即可绑定" + label + "组件", title, body, toast);
            }
            return new Prompt("manual", "请在手机打开「口袋车控」添加" + label + "组件", title, body, toast);
        }

        if (readOnlyNoData) {
            String title = "请刷新" + label + "车况";
            String body = "穿戴端请求同步：请在手机打开" + label + "官方 App 登录并刷新车况";
            String toast = "请在手机打开" + label + "官方 App 刷新车况";
            if (phoneVisible) {
                return new Prompt("opened", "已在手机打开口袋车控，请刷新" + label + "官方 App", title, body, toast);
            }
            if (notificationsEnabled) {
                return new Prompt("notified", "已向手机发送通知，点开即可检查并刷新车况", title, body, toast);
            }
            return new Prompt("manual", "请在手机打开" + label + "官方 App 刷新车况", title, body, toast);
        }

        String title = "穿戴端请求检查车况";
        String body = "点此打开口袋车控查看" + label + "卡片或刷新车况";
        String toast = "已定位至首页座舱卡片";
        if (phoneVisible) {
            return new Prompt("opened", "已在手机打开口袋车控首页", title, body, toast);
        }
        if (notificationsEnabled) {
            return new Prompt("notified", "已向手机发送通知，点开即可打开口袋车控", title, body, toast);
        }
        return new Prompt("manual", "请在手机打开「口袋车控」查看车辆组件状态", title, body, toast);
    }

    static boolean areNotificationsEnabled(Context context) {
        if (context == null) return false;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            return manager != null && manager.areNotificationsEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static void deliverToPhone(Context context, boolean phoneVisible, Prompt prompt) {
        if (context == null || prompt == null) return;
        Intent openIntent = new Intent(context, MainActivity.class)
                .setAction(MainActivity.SHOW_WEAR_SETUP)
                .putExtra(EXTRA_IN_APP_TOAST, prompt.inAppToast())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (phoneVisible) {
            try {
                context.startActivity(openIntent);
                cancelNotification(context);
                return;
            } catch (RuntimeException ignored) {
                // Fall back to notification if foreground start fails during lifecycle transition.
            }
        }
        postNotification(context, openIntent, prompt);
    }

    static void postNotification(Context context, Intent openIntent, Prompt prompt) {
        if (context == null || prompt == null) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null || !manager.areNotificationsEnabled()) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "穿戴端绑定与设置引导", NotificationManager.IMPORTANCE_HIGH);
            manager.createNotificationChannel(channel);
            int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pendingOpen = PendingIntent.getActivity(context, NOTIFICATION_ID, openIntent, flags);
            Notification notification = new Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(prompt.notificationTitle())
                    .setContentText(prompt.notificationBody())
                    .setContentIntent(pendingOpen)
                    .setAutoCancel(true)
                    .setTimeoutAfter(NOTIFICATION_TIMEOUT_MS)
                    .build();
            manager.notify(NOTIFICATION_ID, notification);
        } catch (RuntimeException ignored) {
            // Unit-test or restricted notification environment.
        }
    }

    static void cancelNotification(Context context) {
        if (context == null) return;
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) manager.cancel(NOTIFICATION_ID);
        } catch (RuntimeException ignored) {
        }
    }
}
