package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Manages the runtime event log home card, weak-Wi-Fi hint banner, sanitized diagnostics export,
 * restricted notification access 3-step guide, and multi-ROM background keep-alive/battery/lock guides.
 */
final class RuntimeLogSectionController {
    private static final int LOG_VIEW_HEIGHT_DP = 220;
    static final String LOG_JUMP_CTA = "前往设置 ›";

    static final int LOG_TOUCH_UNDECIDED = 0;
    static final int LOG_TOUCH_VERTICAL_INNER = 1;
    static final int LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF = 2;
    static final int LOG_TOUCH_HORIZONTAL_SWIPE = -1;

    enum LogSettingTarget {
        CONFIRMATION_SETTINGS,
        COCKPIT_ARM,
        SEAMLESS_QUICK_TILES,
        OVERLAY_PERMISSION,
        NOTIFICATION_ACCESS
    }

    interface SettingsRouter {
        void openControlConfirmationSettings();
        void switchToCockpit();
        void switchToSeamlessQuickTiles();
        void openOverlayPermissionSettings();
        void openNotificationAccessSettings();

        default void route(LogSettingTarget target) {
            if (target == null) return;
            switch (target) {
                case CONFIRMATION_SETTINGS -> openControlConfirmationSettings();
                case COCKPIT_ARM -> switchToCockpit();
                case SEAMLESS_QUICK_TILES -> switchToSeamlessQuickTiles();
                case OVERLAY_PERMISSION -> openOverlayPermissionSettings();
                case NOTIFICATION_ACCESS -> openNotificationAccessSettings();
            }
        }
    }

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final WidgetProbeSandbox probeSandbox;
    private final int exportRequestCode;
    private final BooleanSupplier isResumed;
    private final Consumer<String> toast;
    private final SettingsRouter settingsRouter;

    private final NetworkSuppressionGate screenWifi = new NetworkSuppressionGate();
    private int shownWifiThreshold;
    private TextView weakWifiBanner;
    private TextView weakWifiAction;
    private ScrollView logScroll;
    private LinearLayout logRows;
    private String renderedLogs = "";

    RuntimeLogSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui,
                                WidgetProbeSandbox probeSandbox, int exportRequestCode,
                                BooleanSupplier isResumed, Consumer<String> toast) {
        this(activity, app, dialogs, ui, probeSandbox, exportRequestCode, isResumed, toast, null);
    }

    RuntimeLogSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui,
                                WidgetProbeSandbox probeSandbox, int exportRequestCode,
                                BooleanSupplier isResumed, Consumer<String> toast,
                                SettingsRouter settingsRouter) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.probeSandbox = probeSandbox;
        this.exportRequestCode = exportRequestCode;
        this.isResumed = isResumed;
        this.toast = toast;
        this.settingsRouter = settingsRouter;
    }

    static LogSettingTarget resolveLogSettingTarget(GarageApp.UiEvent event) {
        if (event == null) return null;
        return resolveLogSettingTarget(event.title(), event.detail(), event.warning());
    }

    static LogSettingTarget resolveLogSettingTarget(String title, String detail, boolean warning) {
        String safeTitle = title == null ? "" : title.trim();
        String safeDetail = detail == null ? "" : detail.trim();
        if (safeTitle.isEmpty() && safeDetail.isEmpty()) {
            return null;
        }
        if (!warning && (safeTitle.endsWith("已保存")
                || safeTitle.startsWith("免状态确认已直发")
                || safeTitle.startsWith("权限自愈"))) {
            return null;
        }
        String combined = safeTitle + "\n" + safeDetail;
        if (combined.contains("悬浮窗")) {
            return LogSettingTarget.OVERLAY_PERMISSION;
        }
        if (combined.contains("通知使用权")) {
            return LogSettingTarget.NOTIFICATION_ACCESS;
        }
        if (combined.contains("授权确认")
                || combined.contains("开关状态确认")
                || combined.contains("控车前强制刷新")
                || combined.contains("允许跳转官方 App")) {
            return LogSettingTarget.CONFIRMATION_SETTINGS;
        }
        if (combined.contains("控制中心磁贴")) {
            return LogSettingTarget.SEAMLESS_QUICK_TILES;
        }
        if (combined.contains("允许车控")) {
            return LogSettingTarget.COCKPIT_ARM;
        }
        return null;
    }

    static boolean isTapWithinTouchSlop(float dx, float dy, int touchSlop, int nestedTouchDecision) {
        if (nestedTouchDecision != LOG_TOUCH_UNDECIDED) {
            return false;
        }
        int safeSlop = Math.max(1, touchSlop);
        return Math.abs(dx) <= safeSlop && Math.abs(dy) <= safeSlop;
    }

    /**
     * Resolves touch direction inside the nested 220dp Runtime Logs scroller so horizontal drags
     * always yield cleanly to {@link MiuixThreeTabDeck} while in-bounds vertical drags scroll logs
     * and top/bottom boundary drags hand off smoothly to the outer tab {@link ScrollView}.
     */
    static int resolveNestedLogTouchDecision(
            float dx,
            float dy,
            int touchSlop,
            boolean canScrollUp,
            boolean canScrollDown) {
        float absDx = Math.abs(dx);
        float absDy = Math.abs(dy);
        if (absDx > touchSlop && absDx > absDy) {
            return LOG_TOUCH_HORIZONTAL_SWIPE;
        }
        if (absDy > touchSlop && absDy >= absDx) {
            boolean canScrollInDirection = dy > 0f ? canScrollUp : canScrollDown;
            return canScrollInDirection
                    ? LOG_TOUCH_VERTICAL_INNER
                    : LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF;
        }
        return LOG_TOUCH_UNDECIDED;
    }

    TextView buildWeakWifiBanner() {
        weakWifiBanner = ui.text("当前 Wi-Fi 弱或不可用 · 点击切换网络", 13, PhoneUiKit.INK, false);
        weakWifiBanner.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        ui.bindSurface(weakWifiBanner, PhoneUiKit.CONTROL, 12);
        weakWifiBanner.setOnClickListener(view -> openWifiPanel());
        weakWifiBanner.setVisibility(View.GONE);
        return weakWifiBanner;
    }

    LinearLayout buildLogsPanel() {
        LinearLayout logs = ui.panel();
        LinearLayout logHeader = ui.row();
        logHeader.addView(ui.text("运行日志", 17, PhoneUiKit.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        weakWifiAction = ui.text("切网", 13, PhoneUiKit.MINT, false);
        weakWifiAction.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        weakWifiAction.setVisibility(View.GONE);
        weakWifiAction.setOnClickListener(view -> openWifiPanel());
        logHeader.addView(weakWifiAction);
        TextView feedbackLogs = ui.text("反馈", 13, PhoneUiKit.MINT, true);
        feedbackLogs.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        feedbackLogs.setOnClickListener(view -> {
            if (probeSandbox != null) {
                probeSandbox.openFeedback(FeedbackUploader.Category.CONTROL, "");
            } else {
                FeedbackDialog.show(activity, app, dialogs, "", FeedbackUploader.Category.CONTROL, "", false);
            }
        });
        logHeader.addView(feedbackLogs);
        TextView exportLogs = ui.text("导出", 13, PhoneUiKit.MINT, false);
        exportLogs.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        exportLogs.setOnClickListener(view -> exportDiagnosticsFile());
        logHeader.addView(exportLogs);
        TextView copyLogs = ui.text("复制", 13, PhoneUiKit.MINT, false);
        copyLogs.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        copyLogs.setOnClickListener(view -> copyDiagnostics());
        logHeader.addView(copyLogs);
        TextView clear = ui.text("清空", 13, PhoneUiKit.MINT, false);
        clear.setPadding(ui.dp(12), ui.dp(10), 0, ui.dp(10));
        clear.setOnClickListener(view -> app.clearUiEvents());
        logHeader.addView(clear);
        ui.add(logs, logHeader, 0);
        logScroll = new NestedLogScrollView(activity);
        logScroll.setFillViewport(true);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        ui.bindSurface(logScroll, PhoneUiKit.BG, 12);
        logScroll.setClipToOutline(true);
        logRows = ui.column();
        logRows.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        logRows.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        logScroll.addView(logRows, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams logBounds = new LinearLayout.LayoutParams(-1, ui.dp(LOG_VIEW_HEIGHT_DP));
        logBounds.topMargin = ui.dp(6);
        logs.addView(logScroll, logBounds);
        return logs;
    }

    private static final class NestedLogScrollView extends ScrollView {
        private final int touchSlop;
        private float downX;
        private float downY;
        private int touchDecision = LOG_TOUCH_UNDECIDED;
        private int activeGestureDecision = LOG_TOUCH_UNDECIDED;

        NestedLogScrollView(Context context) {
            super(context);
            this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            setNestedScrollingEnabled(true);
        }

        int activeGestureDecision() {
            return activeGestureDecision;
        }

        private boolean canScrollEitherVerticalDirection() {
            return canScrollVertically(1) || canScrollVertically(-1);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    downX = ev.getX();
                    downY = ev.getY();
                    touchDecision = LOG_TOUCH_UNDECIDED;
                    activeGestureDecision = LOG_TOUCH_UNDECIDED;
                    MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(
                            this, canScrollEitherVerticalDirection());
                }
                case MotionEvent.ACTION_MOVE -> {
                    updateVerticalAncestorDisallow(ev);
                    if (touchDecision == LOG_TOUCH_HORIZONTAL_SWIPE
                            || touchDecision == LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF) {
                        return false;
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchDecision = LOG_TOUCH_UNDECIDED;
                    MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(this, false);
                }
                default -> {}
            }
            return MiuixThreeTabDeck.callWithVerticalAncestorGuard(
                    this, () -> super.onInterceptTouchEvent(ev));
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    downX = ev.getX();
                    downY = ev.getY();
                    touchDecision = LOG_TOUCH_UNDECIDED;
                    activeGestureDecision = LOG_TOUCH_UNDECIDED;
                    MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(
                            this, canScrollEitherVerticalDirection());
                }
                case MotionEvent.ACTION_MOVE -> {
                    updateVerticalAncestorDisallow(ev);
                    if (touchDecision == LOG_TOUCH_HORIZONTAL_SWIPE) {
                        return true;
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchDecision = LOG_TOUCH_UNDECIDED;
                    MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(this, false);
                }
                default -> {}
            }
            boolean handled = MiuixThreeTabDeck.callWithVerticalAncestorGuard(
                    this, () -> super.onTouchEvent(ev));
            if (action == MotionEvent.ACTION_MOVE
                    && touchDecision == LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF) {
                MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(this, false);
            }
            return handled;
        }

        private void updateVerticalAncestorDisallow(MotionEvent ev) {
            if (touchDecision == LOG_TOUCH_UNDECIDED) {
                touchDecision = resolveNestedLogTouchDecision(
                        ev.getX() - downX,
                        ev.getY() - downY,
                        touchSlop,
                        canScrollVertically(-1),
                        canScrollVertically(1));
                activeGestureDecision = touchDecision;
            }
            if (touchDecision == LOG_TOUCH_VERTICAL_INNER) {
                float dy = ev.getY() - downY;
                boolean stillCanScroll = dy > 0f ? canScrollVertically(-1) : canScrollVertically(1);
                MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(this, stillCanScroll);
            } else if (touchDecision == LOG_TOUCH_HORIZONTAL_SWIPE
                    || touchDecision == LOG_TOUCH_VERTICAL_BOUNDARY_HANDOFF) {
                MiuixThreeTabDeck.requestDisallowVerticalAncestorsOnly(this, false);
            }
        }
    }

    void startWifiMonitoring() {
        screenWifi.start(activity, () -> activity.runOnUiThread(this::refreshWifiHint));
        refreshWifiHint();
    }

    void stopWifiMonitoring() {
        screenWifi.stop(activity);
    }

    void refreshWifiHintIfThresholdChanged() {
        if (shownWifiThreshold != app.networkSuppressionMinDbm()) {
            refreshWifiHint();
        }
    }

    void refreshWifiHint() {
        if (!isResumed.getAsBoolean()) return;
        shownWifiThreshold = app.networkSuppressionMinDbm();
        boolean weak = !NetworkSuppressionGate.weakWifiHint(activity, shownWifiThreshold).isEmpty();
        if (weakWifiAction != null) weakWifiAction.setVisibility(weak ? View.VISIBLE : View.GONE);
        if (weakWifiBanner != null) weakWifiBanner.setVisibility(weak ? View.VISIBLE : View.GONE);
    }

    void updateLogs() {
        if (logScroll == null || logRows == null) return;
        List<GarageApp.UiEvent> events = app.uiEvents();
        String signature = events.toString();
        if (signature.equals(renderedLogs)) return;
        renderedLogs = signature;
        int previousScrollY = logScroll.getScrollY();
        boolean atTop = previousScrollY <= ui.dp(4);
        int rowTouchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        logRows.removeAllViews();
        if (events.isEmpty()) {
            logScroll.scrollTo(0, 0);
            ui.add(logRows, ui.text("暂无记录", 14, PhoneUiKit.MUTED, false), 8);
            return;
        }
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        for (int i = events.size() - 1; i >= 0; i--) {
            GarageApp.UiEvent event = events.get(i);
            boolean latest = i == events.size() - 1;
            int color = event.warning() ? 0xffffbd69 : latest ? PhoneUiKit.MINT : PhoneUiKit.INK;
            LogSettingTarget target = settingsRouter == null ? null : resolveLogSettingTarget(event);
            LinearLayout item = ui.column();
            item.setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9));
            if (latest) {
                ui.bindSurface(item, event.warning() ? 0xff3a3028 : PhoneUiKit.PRIMARY_CONTROL, 10);
            } else if (target != null) {
                ui.bindSurface(item, PhoneUiKit.CONTROL, 10);
            }
            LinearLayout heading = ui.row();
            TextView title = ui.text("•  " + event.title(), 14, color, latest);
            heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            if (target != null) {
                TextView jumpLink = ui.text(LOG_JUMP_CTA, 12, PhoneUiKit.MINT, true);
                jumpLink.setPadding(ui.dp(8), 0, 0, 0);
                heading.addView(jumpLink);
            }
            TextView stamp = ui.text(time.format(new Date(event.time())), 11, PhoneUiKit.MUTED, false);
            stamp.setPadding(ui.dp(8), 0, 0, 0);
            heading.addView(stamp);
            ui.add(item, heading, 0);
            if (!event.detail().isEmpty()) ui.add(item, ui.text(event.detail(), 12, PhoneUiKit.MUTED, false), 3);
            if (target != null) {
                attachScrollSafeRowJump(item, target, rowTouchSlop);
            }
            ui.add(logRows, item, latest ? 0 : 3);
        }
        if (atTop) {
            logScroll.scrollTo(0, 0);
        } else {
            logScroll.post(() -> logScroll.scrollTo(0, previousScrollY));
        }
    }

    private void attachScrollSafeRowJump(LinearLayout item, LogSettingTarget target, int rowTouchSlop) {
        boolean[] dragSuppressed = {false};
        float[] downRaw = {0f, 0f};
        item.setFocusable(true);
        item.setClickable(true);
        item.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downRaw[0] = ev.getRawX();
                downRaw[1] = ev.getRawY();
                dragSuppressed[0] = false;
            } else if (action == MotionEvent.ACTION_MOVE) {
                int decision = (logScroll instanceof NestedLogScrollView nested)
                        ? nested.activeGestureDecision()
                        : LOG_TOUCH_UNDECIDED;
                if (!isTapWithinTouchSlop(
                        ev.getRawX() - downRaw[0],
                        ev.getRawY() - downRaw[1],
                        rowTouchSlop,
                        decision)) {
                    dragSuppressed[0] = true;
                    v.setPressed(false);
                }
            } else if (action == MotionEvent.ACTION_CANCEL) {
                dragSuppressed[0] = true;
                v.setPressed(false);
            }
            return false;
        });
        item.setOnClickListener(v -> {
            boolean suppressed = dragSuppressed[0];
            dragSuppressed[0] = false;
            if (!suppressed && settingsRouter != null) {
                settingsRouter.route(target);
            }
        });
    }

    void copyDiagnostics() {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            toast.accept("无法访问剪贴板");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控脱敏诊断包", app.exportDiagnostics()));
        toast.accept("已复制脱敏诊断包");
    }

    @SuppressWarnings("deprecation")
    void exportDiagnosticsFile() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "pocket-car-control-diagnostics-" + stamp + ".txt");
        try {
            activity.startActivityForResult(create, exportRequestCode);
        } catch (ActivityNotFoundException unavailable) {
            copyDiagnostics();
            toast.accept("当前系统不支持文件导出，已复制到剪贴板");
        }
    }

    void handleExportResult(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        try (OutputStream out = activity.getContentResolver().openOutputStream(data.getData())) {
            if (out == null) throw new IOException("Output stream unavailable");
            out.write(app.exportDiagnostics().getBytes(StandardCharsets.UTF_8));
            toast.accept("已导出脱敏诊断包");
        } catch (IOException failed) {
            toast.accept("导出失败：" + failed.getMessage());
        }
    }

    void openWifiPanel() {
        Intent intent = Build.VERSION.SDK_INT >= 29
                ? new Intent(Settings.Panel.ACTION_WIFI)
                : new Intent(Settings.ACTION_WIFI_SETTINGS);
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "无法打开系统 Wi-Fi 面板", Toast.LENGTH_SHORT).show();
        }
    }

    void openNotificationAccess() {
        RestrictedSettingsGuide.openNotificationAccessOrGuide(
                activity,
                dialogs,
                ui,
                activity.getSharedPreferences(AppNotices.PREFS_NAME, Context.MODE_PRIVATE),
                toast);
    }

    void showBatteryGuide() {
        boolean exempt = VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        if (rom.requiresVendorChecklist()) {
            showVendorBatteryGuide(rom, exempt);
            return;
        }
        String reclaimBanner = app.activeReclaimBanner();
        String prefix = reclaimBanner.isEmpty() ? "" : (reclaimBanner + "\n\n");
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("省电策略设置")
                .setMessage(prefix
                        + "在「口袋车控」的应用信息中，打开「电池用量」或「省电策略」，选择「无限制」。"
                        + "如果系统提供的是「允许后台活动」，请开启它。"
                        + "\n\n使用 Android 电池优化列表时，选中口袋车控并设为「不优化」。")
                .setNegativeButton("返回", null);
        if (!exempt) {
            builder.setNeutralButton("打开应用信息", (dialog, which) -> openApplicationSettings())
                    .setPositiveButton("一键设为无限制",
                            (dialog, which) -> VendorKeepAlive.requestIgnoreBatteryOptimizations(activity, toast));
        } else {
            builder.setNeutralButton("电池优化列表", (dialog, which) -> openBatteryOptimizationSettings())
                    .setPositiveButton("打开应用信息", (dialog, which) -> openApplicationSettings());
        }
        builder.show();
    }

    private void showVendorBatteryGuide(VendorKeepAlive.RomFamily rom, boolean exempt) {
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8));

        String reclaimBanner = app.activeReclaimBanner();
        if (!reclaimBanner.isEmpty()) {
            TextView reclaimView = ui.text(reclaimBanner, 13, 0xffffbd69, true);
            ui.add(body, reclaimView, 0);
        }

        ui.add(body, ui.text("依次点击下方快捷入口完成后台保活设置，防止锁屏断连或被系统清理：",
                13, PhoneUiKit.MUTED, false), reclaimBanner.isEmpty() ? 0 : 6);

        if (!exempt) {
            ui.add(body, ui.button("一键豁免 Android 电池优化（无限制）",
                    () -> VendorKeepAlive.requestIgnoreBatteryOptimizations(activity, toast)), 10);
        }

        String autoStartLabel = switch (rom) {
            case HONOR_MAGICOS, HUAWEI_EMUI -> "第 1 步 · 跳转「应用启动管理」";
            default -> "第 1 步 · 跳转「自启动管理」";
        };
        ui.add(body, ui.button(autoStartLabel,
                () -> VendorKeepAlive.openVendorAutoStart(activity, rom, toast)), exempt ? 10 : 8);

        if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
            ui.add(body, ui.button("第 2 步 · 权限编辑（后台自启动 / 锁屏显示）",
                    () -> VendorKeepAlive.openXiaomiPermissionsEditor(activity, toast)), 8);
            ui.add(body, ui.button("第 3 步 · 应用信息（省电策略设为无限制）",
                    this::openApplicationSettings), 8);
        } else {
            String appInfoLabel = switch (rom) {
                case COLOROS -> "第 2 步 · 应用信息（开启完全允许后台行为）";
                case VIVO_ORIGINOS -> "第 2 步 · 应用信息（开启允许后台高耗电）";
                default -> "第 2 步 · 应用信息（核对电池无限制）";
            };
            ui.add(body, ui.button(appInfoLabel, this::openApplicationSettings), 8);
        }

        if (!MiHomeNotificationListener.hasAccess(activity)) {
            ui.add(body, ui.button("可选增强 · 开启通知使用权（后台冻结自动重绑）",
                    this::openNotificationAccess), 8);
        }

        ui.add(body, ui.collapsibleDetailRow(
                "找不到对应开关？查看本机手动路径 ▾",
                "收起手动设置路径 ▴",
                vendorChecklistIntro(rom)), 8);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));

        String romName = VendorKeepAlive.vendorDisplayName(rom);
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(romName + " 后台保活设置")
                .setView(scroll)
                .setNegativeButton("返回", null);
        if (!app.vendorKeepAliveConfirmed(rom)) {
            builder.setPositiveButton("我已完成保活设置", (dialog, which) -> {
                app.setVendorKeepAliveConfirmed(rom, true);
                toast.accept("已收起首页保活提醒，可随时在设置页重新查看");
            });
        } else {
            builder.setNeutralButton("恢复首页提醒",
                    (dialog, which) -> app.setVendorKeepAliveConfirmed(rom, false));
        }
        builder.show();
    }

    private static String vendorChecklistIntro(VendorKeepAlive.RomFamily rom) {
        return switch (rom) {
            case COLOROS -> "ColorOS（OPPO / 一加 / 真我）即使已豁免 Android 电池优化，仍需开启以下专属保活项，"
                    + "否则锁屏后易被系统冻结蓝牙通信或清理后台进程："
                    + "\n\n1. 自启动：允许口袋车控自启动（手机管家 → 权限隐私 → 自启动）。"
                    + "\n2. 耗电管理：进入应用信息 → 耗电管理，开启「完全允许后台行为」"
                    + "（若系统「电池 → 更多设置 → 睡眠待机优化」导致夜间断连，可按需关闭）。"
                    + "\n3. 最近任务锁定：在多任务界面点击口袋车控卡片右上角「⋮ → 锁定」"
                    + "（请勿开启「从最近任务中隐藏」）。";
            case XIAOMI_HYPEROS -> "小米澎湃 OS / MIUI 将自启动拆分为两处开关，请逐项确认以防锁屏断连或手环超时："
                    + "\n\n1. 安全中心自启动：在手机管家自启动列表中开启口袋车控。"
                    + "\n2. 权限与后台弹窗：在应用权限页同时开启「后台自启动」「锁屏显示」与「后台弹出界面」。"
                    + "\n3. 省电策略与任务锁定：在应用信息将省电策略设为「无限制」，并在最近任务长按卡片点锁头锁定。";
            case VIVO_ORIGINOS -> "OriginOS（vivo / iQOO）请确认以下保活项，确保蓝河手表或手环在锁屏后稳定通信："
                    + "\n\n1. 自启动：在 i管家权限管理中允许口袋车控自启动与关联启动。"
                    + "\n2. 后台高耗电：前往系统「设置 → 电池 → 后台耗电管理」（或应用信息 → 电量），将口袋车控设为「允许后台高耗电」（系统内置 vivo 运动健康若无此开关可跳过）。"
                    + "\n3. 最近任务锁定：在多任务界面点击口袋车控卡片上方菜单选择「锁定」。";
            case HONOR_MAGICOS -> VendorKeepAlive.vendorDisplayName(rom)
                    + " 默认由系统自动托管清理后台，请完成以下三步加固："
                    + "\n\n1. 应用启动管理：找到口袋车控，关闭「自动管理」，并在弹窗中手动勾选「自动启动」「关联启动」「后台活动」全部三项。"
                    + "\n2. 电池优化：确认已豁免电池优化（不允许休眠）。"
                    + "\n3. 最近任务锁定：在多任务界面将口袋车控卡片向下拉一次，顶部出现锁头图标即可。";
            case HUAWEI_EMUI -> "华为鸿蒙 / EMUI 请按系统版本完成以下后台与权限核对："
                    + "\n\n1. HarmonyOS 3.x / 4.x：在「手机管家 → 应用启动管理」关闭口袋车控自动管理，手动勾选「自动启动」「关联启动」「后台活动」三项；若侧载权限受限，请在「设置 → 系统和更新 → 纯净模式」关闭「增强防护」。"
                    + "\n2. HarmonyOS NEXT（5.0 / 6.0 纯血鸿蒙 + 卓易通 / 出境易）：容器内无传统手机管家入口，请在「卓易通 → 我的 → 应用管理 → 口袋车控」开启蓝牙（附近设备）、位置与通知管理。"
                    + "\n3. 电池无限制与任务锁定：豁免电池优化，并在最近任务界面下拉口袋车控卡片出现锁头图标。";
            case GENERIC -> "请在应用信息将电池用量设为「无限制」。";
        };
    }

    void showNotificationKeepAliveGuide() {
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        if (rom.requiresVendorChecklist()) {
            dialogs.builder().setTitle("通知监听与后台重绑保活")
                    .setMessage("在「通知使用权」中授予口袋车控权限后，除了用于语音控车，"
                            + "当穿戴通信后台被系统冻结或回收时，通知服务也会自动重新绑定并救活穿戴通信。"
                            + "\n\n" + VendorKeepAlive.vendorDisplayName(rom) + " 请同时确认已完成自启动与无限制省电设置"
                            + "（若已开启通知使用权仍提示读取失效，可在通知使用权中关闭再重开）。")
                    .setNegativeButton("返回", null)
                    .setNeutralButton("自启动/启动管理",
                            (dialog, which) -> VendorKeepAlive.openVendorAutoStart(activity, rom, toast))
                    .setPositiveButton("通知使用权", (dialog, which) -> openNotificationAccess())
                    .show();
            return;
        }
        dialogs.builder().setTitle("通知监听保活")
                .setMessage("在通知使用权中授予口袋车控读取权限。若已经开启但仍提示读取失效，可关闭后重新开启。"
                        + "\n\n澎湃 OS、OriginOS、ColorOS 和 MagicOS 的入口会随型号变化。"
                        + "在系统设置搜索「自启动」「应用启动管理」或「允许后台活动」，允许口袋车控后台运行。"
                        + "再在应用信息的电池设置选择「无限制」或同类选项。")
                .setNegativeButton("返回", null)
                .setNeutralButton("打开应用信息", (dialog, which) -> openApplicationSettings())
                .setPositiveButton("通知使用权", (dialog, which) -> openNotificationAccess())
                .show();
    }

    void showLockGuide() {
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean colorOs = rom == VendorKeepAlive.RomFamily.COLOROS;
        if (app.hideFromRecents()) {
            String message = colorOs
                    ? "当前已开启「从最近任务中隐藏」。在 ColorOS（OPPO / 一加 / 真我）上隐藏卡片会导致无法在多任务界面锁定口袋车控，且更容易被系统后台冻结或清理。"
                    + "\n\n建议立即关闭隐藏，再打开多任务点击口袋车控卡片右上角「⋮ → 锁定」。"
                    : "请先关闭「从最近任务中隐藏」，再打开最近任务并锁定口袋车控的卡片。";
            dialogs.builder().setTitle("应用锁定引导")
                    .setMessage(message)
                    .setNegativeButton("返回", null)
                    .setPositiveButton("立即关闭隐藏", (dialog, which) -> {
                        app.setHideFromRecents(false);
                        VendorKeepAlive.applyRecentTaskVisibility(activity, false);
                        toast.accept("已关闭最近任务隐藏，请进入多任务锁定口袋车控卡片");
                    })
                    .show();
            return;
        }
        String message = switch (rom) {
            case COLOROS -> "打开 ColorOS 多任务（最近任务）界面，找到「口袋车控」卡片，点击卡片右上角「⋮」菜单并选择「锁定」。"
                    + "\n\n卡片顶部出现锁形图标后，一键清理与后台闲置回收时会保留口袋车控任务；请勿开启「从最近任务中隐藏」。";
            case XIAOMI_HYPEROS -> "打开小米澎湃 OS / MIUI 最近任务界面，长按「口袋车控」卡片，点击弹出的锁头图标锁定。"
                    + "\n\n部分版本也可在「手机管家 → 右上角设置 → 优化加速 → 锁定任务」中直接勾选口袋车控。";
            case VIVO_ORIGINOS -> "打开 OriginOS 最近任务界面，点击「口袋车控」卡片顶部的软件名称右侧下拉箭头，选择「锁定」。";
            case HONOR_MAGICOS, HUAWEI_EMUI -> "打开最近任务界面，找到「口袋车控」卡片并向下轻拉一次，卡片右上角出现实心锁头图标即表示锁定成功。";
            case GENERIC -> "打开最近任务，找到「口袋车控」。长按卡片或打开卡片菜单，选择「锁定」或锁形图标。"
                    + "\n\n锁定后，一键清理时会保留这个任务。";
        };
        dialogs.builder()
                .setTitle("应用锁定引导")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void openBatteryOptimizationSettings() {
        VendorKeepAlive.openBatteryOptimizationSettings(activity, toast);
    }

    private void openApplicationSettings() {
        VendorKeepAlive.openApplicationDetails(activity, toast);
    }
}
