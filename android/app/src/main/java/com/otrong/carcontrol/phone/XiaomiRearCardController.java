package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Zero-privilege Xiaomi 17 Pro / 18 Pro native rear-screen car control card controller.
 *
 * <p>Posts and updates an ongoing notification enriched with {@code miui.rear.param}
 * ({@code live_update_progress}), {@code miui.rear.rv}, and {@code miui.rear.rvAOD} so
 * {@code com.xiaomi.subscreencenter} renders our interactive car card directly inside Xiaomi's
 * native rear-screen card panel and AOD without Root, Shizuku, or Xposed.
 *
 * <p>Strict architecture guarantees:
 * <ul>
 *   <li>Never detaches or moves {@link PhoneCockpitCard.KeepAliveWidgetContainer};</li>
 *   <li>Reads car thumbnails strictly from {@link CustomCarImageStore} and
 *       {@link GarageApp#cockpitOfficialCarImage()} (never mutating {@link GalaxyWidgets#carImage()});</li>
 *   <li>Enforces arming, {@link VehicleIdentityAnchor} anti-crossover fuses, lockscreen policy,
 *       and 3.5-second double-tap anti-mistouch confirmation.</li>
 * </ul>
 */
final class XiaomiRearCardController {

    static final int NOTIFICATION_ID = 70588;
    private static final String CHANNEL_ID = "xiaomi_rear_cockpit_card";
    private static final long FEEDBACK_DISPLAY_MS = 4_000L;

    private final GarageApp app;
    private final Handler main;
    private final SharedPreferences rearPrefs;
    private final XiaomiRearDisplayHelper displayHelper;
    private final XiaomiRearScreenModel.DoubleTapGate doubleTapGate = new XiaomiRearScreenModel.DoubleTapGate();

    private XiaomiRearScreenModel.CardSnapshotKey lastPostedKey;
    private boolean notificationPosted;
    private boolean userSwipedShadeDismissed;
    private String dismissedForVehicleScope = "";
    private String transientFeedback = "";

    private String cachedThumbKey = "";
    private Bitmap cachedThumbBitmap;
    private int cachedDominantColor = 0xFF0D6EFD;
    private XiaomiRearScreenModel.BackgroundStyle cachedBgStyle;
    private int cachedBgSeedColor;
    private Bitmap cachedBgBitmap;

    private List<PhoneCockpitCard.TileModel> lastResolvedSlots = List.of();

    private final Runnable clearDoubleTapRunnable = () -> {
        doubleTapGate.clear();
        syncNow(true);
    };

    private final Runnable clearFeedbackRunnable = () -> {
        transientFeedback = "";
        syncNow(false);
    };

    XiaomiRearCardController(GarageApp app, Handler main) {
        this.app = app;
        this.main = main;
        this.rearPrefs = app.getSharedPreferences(XiaomiRearScreenModel.PREFS_NAME, Context.MODE_PRIVATE);
        this.displayHelper = new XiaomiRearDisplayHelper(app, main, () -> {
            if (isEnabled() && displayHelper().isRearDisplayInteractive()) {
                syncNow(false);
            }
        });
        if (isEnabled() || XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND)) {
            this.displayHelper.startListening();
        }
    }

    XiaomiRearDisplayHelper displayHelper() {
        return displayHelper;
    }

    SharedPreferences prefs() {
        return rearPrefs;
    }

    String currentVehicleScope() {
        String brandId = app.brand == null ? "GALAXY" : app.brand.id;
        String vehId = app.activeVehicleId();
        return (vehId == null || vehId.isBlank()) ? brandId : (brandId + "#" + vehId);
    }

    XiaomiRearScreenModel.Config currentConfig() {
        return XiaomiRearScreenModel.loadConfig(rearPrefs, currentVehicleScope());
    }

    boolean isEnabled() {
        return rearPrefs.getBoolean(XiaomiRearScreenModel.KEY_ENABLED, false);
    }

    boolean isActive() {
        return isEnabled() && app.widgets != null && app.widgets.primary() != null;
    }

    boolean shouldShowStageThirdPage() {
        XiaomiRearScreenModel.Config cfg = currentConfig();
        return XiaomiRearScreenModel.shouldShowStageThirdPage(
                displayHelper.hasHardwareRearDisplay(),
                cfg.enabled(),
                cfg.previewPageEnabled());
    }

    boolean shouldShowStudioRearScope() {
        XiaomiRearScreenModel.Config cfg = currentConfig();
        return XiaomiRearScreenModel.shouldShowStudioRearScope(
                XiaomiRearScreenModel.isXiaomiManufacturer(Build.MANUFACTURER, Build.BRAND),
                displayHelper.hasHardwareRearDisplay(),
                cfg.enabled(),
                cfg.previewPageEnabled());
    }

    void setEnabled(boolean enabled) {
        XiaomiRearScreenModel.saveEnabled(rearPrefs, enabled);
        userSwipedShadeDismissed = false;
        doubleTapGate.clear();
        transientFeedback = "";
        if (enabled) {
            displayHelper.startListening();
            syncNow(true);
        } else {
            withdrawNotification();
        }
        app.changed();
    }

    void setPreviewPageEnabled(boolean previewEnabled) {
        XiaomiRearScreenModel.savePreviewPageEnabled(rearPrefs, previewEnabled);
        if (previewEnabled) {
            displayHelper.startListening();
        }
        app.changed();
    }

    void setDoubleTapConfirm(boolean doubleTap) {
        XiaomiRearScreenModel.saveDoubleTapConfirm(rearPrefs, doubleTap);
        doubleTapGate.clear();
        syncNow(true);
    }

    void setAllowWhileLocked(boolean allowLocked) {
        XiaomiRearScreenModel.saveAllowWhileLocked(rearPrefs, allowLocked);
        syncNow(true);
    }

    void setBackgroundStyle(XiaomiRearScreenModel.BackgroundStyle style) {
        XiaomiRearScreenModel.saveBackgroundStyle(rearPrefs, style);
        syncNow(true);
    }

    void setPreferredSlots(List<CarAction> slots) {
        XiaomiRearScreenModel.savePreferredSlots(rearPrefs, currentVehicleScope(), slots);
        doubleTapGate.clear();
        syncNow(true);
    }

    void onAppStateChanged() {
        if (!isEnabled()) {
            if (notificationPosted) {
                withdrawNotification();
            }
            return;
        }
        syncNow(false);
    }

    Bitmap currentPreviewCarBitmap(WearDialConfig.CarMode carMode) {
        return resolveScaledSoftwareCarThumbnail(carMode);
    }

    int currentPreviewAccentColor(WearDialConfig.CarMode carMode) {
        resolveScaledSoftwareCarThumbnail(carMode);
        return cachedDominantColor;
    }

    void handleBroadcastIntent(Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        if (XiaomiRearActionReceiver.ACTION_DISMISSED.equals(action)) {
            notificationPosted = false;
            lastPostedKey = null;
            userSwipedShadeDismissed = true;
            dismissedForVehicleScope = currentVehicleScope();
            return;
        }
        if (!isEnabled()) return;
        if (XiaomiRearActionReceiver.ACTION_REFRESH.equals(action)) {
            triggerRearRefresh();
            return;
        }
        int slotIdx = switch (action) {
            case XiaomiRearActionReceiver.ACTION_SLOT_0 -> 0;
            case XiaomiRearActionReceiver.ACTION_SLOT_1 -> 1;
            case XiaomiRearActionReceiver.ACTION_SLOT_2 -> 2;
            default -> -1;
        };
        if (slotIdx >= 0) {
            triggerRearSlot(slotIdx);
        }
    }

    private void triggerRearRefresh() {
        doubleTapGate.clear();
        main.removeCallbacks(clearDoubleTapRunnable);
        if (app.widgets == null || app.widgets.primary() == null) {
            showTransientFeedback("请先在主屏绑定官方小组件");
            return;
        }
        if (app.brand != null && app.brand.readOnly()) {
            showTransientFeedback("当前品牌为只读车况卡片");
            return;
        }
        showTransientFeedback("正在请求刷新车况…");
        app.actions.refresh((state, note) -> {
            if ("refreshed".equals(state)) {
                showTransientFeedback("车况已刷新");
            } else if (note != null && !note.trim().isEmpty()) {
                showTransientFeedback(note.trim());
            } else {
                showTransientFeedback("已触发刷新，请核对车况");
            }
        });
    }

    private void triggerRearSlot(int slotIndex) {
        if (app.widgets == null || app.widgets.primary() == null || app.brand == null || app.brand.readOnly()) {
            showTransientFeedback("当前未绑定可控车辆小组件");
            return;
        }
        if (!app.isArmed()) {
            showTransientFeedback("请翻转主屏开启「允许车控」");
            return;
        }
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        if (!antiCrossover.allowRemoteControl()) {
            showTransientFeedback("防串车保护中 · 请在主屏确认当前车辆");
            return;
        }

        XiaomiRearScreenModel.Config cfg = currentConfig();
        KeyguardManager km = app.getSystemService(KeyguardManager.class);
        boolean deviceLocked = km != null && (km.isKeyguardLocked() || km.isDeviceLocked());
        if (deviceLocked && !cfg.allowWhileLocked()) {
            showTransientFeedback("锁屏保护中 · 请解锁或开启背屏锁屏直控");
            return;
        }

        List<PhoneCockpitCard.TileModel> slots = this.lastResolvedSlots;
        if (slotIndex < 0 || slotIndex >= slots.size()) {
            showTransientFeedback("该槽位暂未映射车控功能");
            return;
        }
        PhoneCockpitCard.TileModel tile = slots.get(slotIndex);
        if (tile == null || tile.slotAction() == null) return;

        Map<CarAction, BrandAdapter.Control> live = app.widgets.resolve();
        BrandAdapter.Control selected = live.get(tile.slotAction());
        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean usable = selected != null && selected.target() != null
                && (selected.ready() || (!stateCheck && GarageApp.isDirectionUnknownBlock(selected)));
        if (!usable) {
            String reason = (tile.blockedReason() == null || tile.blockedReason().isEmpty())
                    ? "该按键暂不可用，请点右侧刷新"
                    : tile.blockedReason();
            showTransientFeedback(reason);
            return;
        }

        long nowElapsed = SystemClock.elapsedRealtime();
        XiaomiRearScreenModel.TapOutcome tapOutcome = doubleTapGate.onSlotTapped(
                tile.slotAction(), currentVehicleScope(), cfg.doubleTapConfirm(), nowElapsed);
        if (tapOutcome == XiaomiRearScreenModel.TapOutcome.ARMED_WAIT_SECOND_TAP) {
            main.removeCallbacks(clearDoubleTapRunnable);
            main.postDelayed(clearDoubleTapRunnable, XiaomiRearScreenModel.DOUBLE_TAP_WINDOW_MS + 60L);
            syncNow(true);
            return;
        }

        main.removeCallbacks(clearDoubleTapRunnable);
        BrandConfig brand = app.brand;
        String rawLiVehicle = (brand.externalControl() && brand.ownerButtons == null) ? app.widgets.liVehicle() : "";
        showTransientFeedback("正在执行「" + tile.label() + "」…");
        app.actions.confirmPhoneCockpitOnPhone(
                brand,
                tile.slotAction(),
                selected,
                () -> app.isArmed()
                        && (!deviceLocked || cfg.allowWhileLocked())
                        && (!brand.externalControl()
                                || brand.ownerButtons != null
                                || rawLiVehicle.equals(app.widgets.liVehicle())),
                (state, note) -> {
                    String msg;
                    if ("dispatched".equals(state)) {
                        msg = "已发送「" + tile.label() + "」指令";
                    } else if (note != null && !note.trim().isEmpty()) {
                        msg = note.trim();
                    } else {
                        msg = tile.label() + " · " + state;
                    }
                    showTransientFeedback(msg);
                    app.changed();
                });
    }

    private void showTransientFeedback(String text) {
        this.transientFeedback = text == null ? "" : text;
        main.removeCallbacks(clearFeedbackRunnable);
        if (!this.transientFeedback.isEmpty()) {
            main.postDelayed(clearFeedbackRunnable, FEEDBACK_DISPLAY_MS);
        }
        syncNow(true);
    }

    PhoneCockpitCard.Model compileCurrentCockpitModel() {
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card == null) return null;
        VehicleIdentityAnchor.Evaluation antiCrossover = app.evaluateActiveAntiCrossover();
        String rawOfficialName = app.widgets.officialCardVehicleName();
        String officialName = antiCrossover.allowCacheWrite() ? rawOfficialName : "";
        VehicleStatus reading = app.cockpitEffectiveReading(antiCrossover);
        Map<CarAction, BrandAdapter.Control> controls = app.widgets.resolve();
        boolean busy = app.actions != null && app.actions.controlPause() != ActionRouter.ControlPause.NONE;
        boolean stateCheck = app.actions == null || app.actions.confirmations.switchStateCheckEnabled();
        return PhoneCockpitCard.compileModel(
                app.brand,
                app.vehicleName(),
                officialName,
                reading,
                app.wearDialSnapshot(),
                controls,
                app.isArmed(),
                busy,
                stateCheck,
                List.of(),
                antiCrossover);
    }

    @SuppressLint("MissingPermission")
    void syncNow(boolean forceUrgent) {
        if (!isEnabled()) {
            withdrawNotification();
            return;
        }
        if (!XiaomiRearDisplayHelper.canPostNotifications(app)) {
            notificationPosted = false;
            lastPostedKey = null;
            return;
        }
        PhoneCockpitCard.Model model = compileCurrentCockpitModel();
        if (model == null) {
            withdrawNotification();
            return;
        }

        String scope = currentVehicleScope();
        if (userSwipedShadeDismissed) {
            if (scope.equals(dismissedForVehicleScope) && !forceUrgent) {
                return;
            }
            userSwipedShadeDismissed = false;
        }

        XiaomiRearScreenModel.Config cfg = currentConfig();
        List<PhoneCockpitCard.TileModel> slots = XiaomiRearScreenModel.resolveDisplaySlots(
                app.brand, model, cfg.preferredSlots());
        this.lastResolvedSlots = slots;

        CarAction pendingConfirm = doubleTapGate.activePendingAction(scope, SystemClock.elapsedRealtime());
        String pendingLabel = "";
        if (pendingConfirm != null) {
            for (PhoneCockpitCard.TileModel s : slots) {
                if (s != null && s.slotAction() == pendingConfirm) {
                    pendingLabel = s.label();
                    break;
                }
            }
            if (pendingLabel.isEmpty()) pendingLabel = pendingConfirm.label;
        }

        String title = model.title();
        String heroLine = XiaomiRearScreenModel.formatRearHeroLine(model);
        String subtitleLine = XiaomiRearScreenModel.formatRearSubtitle(model, transientFeedback, pendingLabel);

        StringBuilder slotSig = new StringBuilder();
        for (PhoneCockpitCard.TileModel s : slots) {
            boolean waitTap = pendingConfirm != null && s.slotAction() == pendingConfirm;
            slotSig.append(s.slotAction().id)
                    .append(':')
                    .append(XiaomiRearScreenModel.formatSlotButtonText(s, waitTap))
                    .append(':')
                    .append(s.active() || waitTap)
                    .append('|');
        }

        Bitmap carThumb = model.showCarStage() ? resolveScaledSoftwareCarThumbnail(model.carMode()) : null;
        String thumbKey = carThumb == null ? "none" : cachedThumbKey;
        boolean urgent = forceUrgent || pendingConfirm != null || !transientFeedback.isEmpty();

        XiaomiRearScreenModel.CardSnapshotKey nextKey = new XiaomiRearScreenModel.CardSnapshotKey(
                scope,
                title,
                heroLine,
                subtitleLine,
                slotSig.toString(),
                thumbKey,
                cfg.backgroundStyle(),
                urgent);

        boolean rearInteractive = displayHelper.isRearDisplayInteractive();
        if (notificationPosted && !XiaomiRearScreenModel.CardSnapshotKey.shouldRepost(
                lastPostedKey, nextKey, rearInteractive)) {
            return;
        }

        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "小米背屏常驻车控卡",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);

            Bitmap bgBitmap = resolveBackgroundFrame(cfg.backgroundStyle(), cachedDominantColor);
            PendingIntent openApp = PendingIntent.getActivity(
                    app,
                    NOTIFICATION_ID,
                    new Intent(app, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            PendingIntent piSlot0 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_0, 1);
            PendingIntent piSlot1 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_1, 2);
            PendingIntent piSlot2 = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_SLOT_2, 3);
            PendingIntent piRefresh = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_REFRESH, 4);
            PendingIntent piDismiss = broadcastPendingIntent(XiaomiRearActionReceiver.ACTION_DISMISSED, 5);

            RemoteViews rv = buildScreenOnRemoteViews(
                    title, heroLine, subtitleLine, carThumb, bgBitmap,
                    slots, pendingConfirm, openApp, piSlot0, piSlot1, piSlot2, piRefresh);
            RemoteViews rvAod = buildAodRemoteViews(title, heroLine, subtitleLine, carThumb);

            Bundle pics = new Bundle();
            if (carThumb != null) {
                pics.putParcelable(XiaomiRearScreenModel.PIC_KEY_COVER, Icon.createWithBitmap(carThumb));
            }
            Bundle actions = buildMirrorActionsBundle(slots, piSlot0, piSlot1, piSlot2, piRefresh);

            Bundle rearExtras = new Bundle();
            rearExtras.putString(XiaomiRearScreenModel.EXTRA_REAR_PARAM, XiaomiRearScreenModel.buildRearParamJson());
            rearExtras.putParcelable(XiaomiRearScreenModel.EXTRA_REAR_RV, rv);
            rearExtras.putParcelable(XiaomiRearScreenModel.EXTRA_REAR_RV_AOD, rvAod);
            rearExtras.putBundle(XiaomiRearScreenModel.EXTRA_REAR_PICS, pics);
            rearExtras.putBundle(XiaomiRearScreenModel.EXTRA_REAR_ACTIONS, actions);

            Notification notification = new Notification.Builder(app, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_garage)
                    .setContentTitle(title + " · " + heroLine)
                    .setContentText(subtitleLine)
                    .setContentIntent(openApp)
                    .setDeleteIntent(piDismiss)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .addExtras(rearExtras)
                    .build();

            nm.notify(NOTIFICATION_ID, notification);
            lastPostedKey = nextKey;
            notificationPosted = true;
        } catch (RuntimeException ignored) {
            // Never disrupt core vehicle key or widget hosting if vendor notification manager rejects extras.
        }
    }

    void withdrawNotification() {
        notificationPosted = false;
        lastPostedKey = null;
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
            }
        } catch (RuntimeException ignored) {
        }
    }

    private PendingIntent broadcastPendingIntent(String action, int offset) {
        Intent intent = new Intent(app, XiaomiRearActionReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(
                app,
                NOTIFICATION_ID + offset,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private RemoteViews buildScreenOnRemoteViews(
            String title,
            String heroLine,
            String subtitleLine,
            Bitmap carThumb,
            Bitmap bgBitmap,
            List<PhoneCockpitCard.TileModel> slots,
            CarAction pendingConfirm,
            PendingIntent openApp,
            PendingIntent piSlot0,
            PendingIntent piSlot1,
            PendingIntent piSlot2,
            PendingIntent piRefresh) {
        RemoteViews rv = new RemoteViews(app.getPackageName(), R.layout.xiaomi_rear_card);
        rv.setOnClickPendingIntent(R.id.xiaomi_rear_root, openApp);
        rv.setTextViewText(R.id.xiaomi_rear_title, title);
        rv.setTextViewText(R.id.xiaomi_rear_hero, heroLine);
        rv.setTextViewText(R.id.xiaomi_rear_subtitle, subtitleLine);
        rv.setTextColor(R.id.xiaomi_rear_subtitle, pendingConfirm != null ? 0xFFFFD166 : 0xB8FFFFFF);

        if (bgBitmap != null) {
            rv.setImageViewBitmap(R.id.xiaomi_rear_bg, bgBitmap);
            rv.setViewVisibility(R.id.xiaomi_rear_bg, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.xiaomi_rear_bg, View.GONE);
        }

        if (carThumb != null) {
            rv.setImageViewBitmap(R.id.xiaomi_rear_car_image, carThumb);
            rv.setViewVisibility(R.id.xiaomi_rear_car_image, View.VISIBLE);
        } else {
            rv.setViewVisibility(R.id.xiaomi_rear_car_image, View.GONE);
        }

        bindSlotView(rv, 0, slots, pendingConfirm,
                R.id.xiaomi_rear_slot0_wrap, R.id.xiaomi_rear_slot0_idle, R.id.xiaomi_rear_slot0_active, piSlot0);
        bindSlotView(rv, 1, slots, pendingConfirm,
                R.id.xiaomi_rear_slot1_wrap, R.id.xiaomi_rear_slot1_idle, R.id.xiaomi_rear_slot1_active, piSlot1);
        bindSlotView(rv, 2, slots, pendingConfirm,
                R.id.xiaomi_rear_slot2_wrap, R.id.xiaomi_rear_slot2_idle, R.id.xiaomi_rear_slot2_active, piSlot2);

        rv.setOnClickPendingIntent(R.id.xiaomi_rear_refresh_btn, piRefresh);
        return rv;
    }

    private static void bindSlotView(
            RemoteViews rv,
            int index,
            List<PhoneCockpitCard.TileModel> slots,
            CarAction pendingConfirm,
            int wrapId,
            int idleId,
            int activeId,
            PendingIntent clickIntent) {
        if (slots == null || index >= slots.size() || slots.get(index) == null) {
            rv.setViewVisibility(wrapId, View.GONE);
            return;
        }
        PhoneCockpitCard.TileModel tile = slots.get(index);
        boolean waitingSecond = pendingConfirm != null && tile.slotAction() == pendingConfirm;
        boolean highlighted = waitingSecond || tile.active();
        String label = XiaomiRearScreenModel.formatSlotButtonText(tile, waitingSecond);

        rv.setViewVisibility(wrapId, View.VISIBLE);
        if (highlighted) {
            rv.setViewVisibility(idleId, View.GONE);
            rv.setViewVisibility(activeId, View.VISIBLE);
            rv.setTextViewText(activeId, label);
            rv.setOnClickPendingIntent(activeId, clickIntent);
        } else {
            rv.setViewVisibility(activeId, View.GONE);
            rv.setViewVisibility(idleId, View.VISIBLE);
            rv.setTextViewText(idleId, label);
            rv.setTextColor(idleId, tile.ready() ? 0xF2FFFFFF : 0x7AFFFFFF);
            rv.setOnClickPendingIntent(idleId, clickIntent);
        }
    }

    private RemoteViews buildAodRemoteViews(
            String title,
            String heroLine,
            String subtitleLine,
            Bitmap carThumb) {
        RemoteViews rvAod = new RemoteViews(app.getPackageName(), R.layout.xiaomi_rear_card_aod);
        rvAod.setTextViewText(R.id.xiaomi_rear_title, title);
        rvAod.setTextViewText(R.id.xiaomi_rear_hero, heroLine);
        rvAod.setTextViewText(R.id.xiaomi_rear_subtitle, subtitleLine);
        if (carThumb != null) {
            rvAod.setImageViewBitmap(R.id.xiaomi_rear_car_image, carThumb);
            rvAod.setViewVisibility(R.id.xiaomi_rear_car_image, View.VISIBLE);
        } else {
            rvAod.setViewVisibility(R.id.xiaomi_rear_car_image, View.GONE);
        }
        return rvAod;
    }

    private Bundle buildMirrorActionsBundle(
            List<PhoneCockpitCard.TileModel> slots,
            PendingIntent pi0,
            PendingIntent pi1,
            PendingIntent pi2,
            PendingIntent piRefresh) {
        Bundle b = new Bundle();
        PendingIntent first = slots.size() > 0 ? pi0 : piRefresh;
        PendingIntent second = slots.size() > 1 ? pi1 : piRefresh;
        PendingIntent third = slots.size() > 2 ? pi2 : piRefresh;
        String l0 = slots.size() > 0 ? slots.get(0).label() : "刷新";
        String l1 = slots.size() > 1 ? slots.get(1).label() : "刷新";
        String l2 = slots.size() > 2 ? slots.get(2).label() : "刷新";
        b.putParcelable(XiaomiRearScreenModel.ACTION_KEY_PREV,
                new Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_tile_lock), l0, first).build());
        b.putParcelable(XiaomiRearScreenModel.ACTION_KEY_MAIN,
                new Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_tile_climate), l1, second).build());
        b.putParcelable(XiaomiRearScreenModel.ACTION_KEY_NEXT,
                new Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_tile_trunk), l2, third).build());
        return b;
    }

    private Bitmap resolveScaledSoftwareCarThumbnail(WearDialConfig.CarMode carMode) {
        if (carMode == null || carMode.disablesCarImage()) return null;
        String brandId = app.brand == null ? "GALAXY" : app.brand.id;
        String vehicleId = app.activeVehicleId();
        String scope = currentVehicleScope();
        CustomCarImageStore store = app.customCarImages();

        byte[] pngBytes = null;
        String candidateKey = null;

        if (carMode == WearDialConfig.CarMode.CUSTOM && store != null
                && store.hasCustomImageForVehicle(vehicleId, brandId)) {
            File f = store.fileForVehicle(vehicleId, brandId);
            candidateKey = "custom:" + scope + ":" + f.lastModified() + ":" + f.length();
            if (candidateKey.equals(cachedThumbKey) && cachedThumbBitmap != null && !cachedThumbBitmap.isRecycled()) {
                return cachedThumbBitmap;
            }
            pngBytes = store.readCustomPngBytesForVehicle(vehicleId, brandId);
        }

        if (pngBytes == null || pngBytes.length == 0) {
            CarImage.Packaged official = app.cockpitOfficialCarImage();
            if (official != null) {
                candidateKey = "auto:" + scope + ":" + official.hash();
                if (candidateKey.equals(cachedThumbKey) && cachedThumbBitmap != null && !cachedThumbBitmap.isRecycled()) {
                    return cachedThumbBitmap;
                }
                pngBytes = app.officialWidgetCarPngBytes();
            }
        }

        if (pngBytes == null || pngBytes.length == 0) {
            return null;
        }

        Bitmap raw = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length);
        if (raw == null || raw.getWidth() <= 0 || raw.getHeight() <= 0) return null;

        Bitmap software = raw.getConfig() == Bitmap.Config.HARDWARE
                ? raw.copy(Bitmap.Config.ARGB_8888, false)
                : raw;
        float ratio = Math.min(
                XiaomiRearScreenModel.CAR_THUMB_MAX_W_PX / (float) software.getWidth(),
                XiaomiRearScreenModel.CAR_THUMB_MAX_H_PX / (float) software.getHeight());
        Bitmap scaled;
        if (ratio < 1f) {
            int tw = Math.max(1, Math.round(software.getWidth() * ratio));
            int th = Math.max(1, Math.round(software.getHeight() * ratio));
            scaled = Bitmap.createScaledBitmap(software, tw, th, true);
        } else if (software.getConfig() != Bitmap.Config.ARGB_8888) {
            scaled = software.copy(Bitmap.Config.ARGB_8888, false);
        } else {
            scaled = software;
        }

        cachedThumbKey = candidateKey;
        cachedThumbBitmap = scaled;
        cachedDominantColor = sampleVibrantColor(scaled);
        return scaled;
    }

    private Bitmap resolveBackgroundFrame(XiaomiRearScreenModel.BackgroundStyle style, int seedColor) {
        XiaomiRearScreenModel.BackgroundStyle effective = style == null
                ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW
                : style;
        if (effective == XiaomiRearScreenModel.BackgroundStyle.PURE_OLED) {
            return null;
        }
        int effectiveSeed = effective == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE
                ? seedColor
                : 0xFF0D6EFD;
        if (cachedBgBitmap != null && !cachedBgBitmap.isRecycled()
                && cachedBgStyle == effective && cachedBgSeedColor == effectiveSeed) {
            return cachedBgBitmap;
        }
        int w = XiaomiRearScreenModel.BG_FRAME_W_PX;
        int h = XiaomiRearScreenModel.BG_FRAME_H_PX;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        float[] hsv = new float[3];
        Color.colorToHSV(effectiveSeed, hsv);
        int topColor = Color.HSVToColor(new float[]{hsv[0], Math.min(0.65f, hsv[1]), 0.08f});
        int baseColor = Color.HSVToColor(new float[]{hsv[0], Math.min(0.70f, hsv[1]), 0.14f});

        Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        basePaint.setShader(new LinearGradient(0, 0, 0, h, topColor, baseColor, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, basePaint);

        int glowMain = Color.HSVToColor(190, new float[]{hsv[0], Math.max(0.55f, hsv[1]), 0.72f});
        int glowAccent = Color.HSVToColor(150, new float[]{(hsv[0] + 48f) % 360f, 0.55f, 0.78f});

        Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        glowPaint.setShader(new RadialGradient(
                w * 0.42f, h * 1.05f, h * 0.85f,
                new int[]{glowMain, Color.TRANSPARENT},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, glowPaint);

        glowPaint.setShader(new RadialGradient(
                w * 0.88f, h * 0.96f, h * 0.68f,
                new int[]{glowAccent, Color.TRANSPARENT},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, glowPaint);

        cachedBgStyle = effective;
        cachedBgSeedColor = effectiveSeed;
        cachedBgBitmap = bmp;
        return bmp;
    }

    private static int sampleVibrantColor(Bitmap bmp) {
        if (bmp == null || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) return 0xFF0D6EFD;
        int stepX = Math.max(1, bmp.getWidth() / 16);
        int stepY = Math.max(1, bmp.getHeight() / 12);
        float bestScore = -1f;
        int bestColor = 0xFF0D6EFD;
        float[] hsv = new float[3];
        long sumR = 0, sumG = 0, sumB = 0, opaqueCount = 0;

        for (int y = 0; y < bmp.getHeight(); y += stepY) {
            for (int x = 0; x < bmp.getWidth(); x += stepX) {
                int px = bmp.getPixel(x, y);
                if (Color.alpha(px) < 140) continue;
                opaqueCount++;
                sumR += Color.red(px);
                sumG += Color.green(px);
                sumB += Color.blue(px);
                Color.colorToHSV(px, hsv);
                if (hsv[1] >= 0.22f && hsv[2] >= 0.18f && hsv[2] <= 0.94f) {
                    float score = hsv[1] * (0.5f + 0.5f * hsv[2]);
                    if (score > bestScore) {
                        bestScore = score;
                        bestColor = px;
                    }
                }
            }
        }
        if (bestScore > 0f) return bestColor;
        if (opaqueCount > 0) {
            int avgLum = (int) ((sumR + sumG + sumB) / (3 * opaqueCount));
            return avgLum > 160 ? 0xFF3B82F6 : 0xFF1E40AF;
        }
        return 0xFF0D6EFD;
    }

    List<CarAction> selectableActionsForCurrentVehicle() {
        List<CarAction> actions = new ArrayList<>();
        PhoneCockpitCard.Model model = compileCurrentCockpitModel();
        if (model != null && model.tiles() != null) {
            for (PhoneCockpitCard.TileModel tile : model.tiles()) {
                if (tile != null && tile.slotAction() != null && !actions.contains(tile.slotAction())) {
                    actions.add(tile.slotAction());
                }
            }
        }
        if (actions.isEmpty()) {
            VehicleType vt = app.brand == null ? VehicleType.CAR : app.brand.vehicleType();
            for (CarAction fallback : List.of(
                    CarAction.LOCK, CarAction.CLIMATE, CarAction.TRUNK, CarAction.FIND, CarAction.WINDOW_VENT)) {
                if (vt.allowsAction(fallback)) actions.add(fallback);
            }
        }
        return actions;
    }
}
