package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.ArrayAdapter;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.phone.MiHomeVoiceStatus.TestEntry;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Renders and drives the Mi Home & OPPO Breeno voice assistant home card, notification listener
 * health checks, command copy pages, test tutorials, and voice confirmation dialogs.
 */
final class VoiceSectionController {
    private static final long VOICE_LISTENER_CONNECT_TIMEOUT_MS = 3_500;
    private static final int NO_WIDGET = AppWidgetManager.INVALID_APPWIDGET_ID;

    interface Host {
        boolean isResumed();
        boolean isControlScreenReady();
        void openNotificationAccess();
        void chooseExternalControl(BooleanSupplier sourceReady, String title);
        void toast(String message);
    }

    private record MiHomeCopyPage(BrandConfig brand, AlertDialog dialog, TextView summary,
                                  TextView customHint, Button resetCustomBtn,
                                  List<MiHomeCommandList.Row> rows, ArrayAdapter<MiHomeCommandList.Row> adapter) {}

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final int voiceNotificationsRequestCode;
    private final Host host;

    private Switch voiceToggle;
    private TextView voiceStatus;
    private TextView voiceNotificationWarning;
    private Button voiceNotificationAccess;
    private Button voiceSetup;
    private Button oppoTrial;
    private Button oppoConfirmation;
    private MiHomeCopyPage miHomeCopyPage;
    private AlertDialog voiceConfirmationDialog;
    private long voiceListenerConnectDeadline;
    private boolean repairingVoiceListener;
    private int repairGeneration;
    private final Runnable refreshVoiceTest = this::updateMiHomeVoiceStatus;
    private final Runnable checkVoiceListener = this::updateMiHomeVoiceStatus;

    VoiceSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui,
                           int voiceNotificationsRequestCode, Host host) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.voiceNotificationsRequestCode = voiceNotificationsRequestCode;
        this.host = host;
    }

    LinearLayout buildVoicePanel() {
        LinearLayout voicePanel = ui.panel();
        LinearLayout voiceHeader = ui.row();
        voiceHeader.addView(ui.text("语音助手", 18, PhoneUiKit.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        voiceToggle = ui.styledSwitch("米家语音");
        voiceToggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked != app.voiceEnabled()) app.setVoiceEnabled(checked);
        });
        voiceHeader.addView(voiceToggle);
        ui.add(voicePanel, voiceHeader, 0);
        voiceStatus = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.add(voicePanel, voiceStatus, 4);
        voiceNotificationWarning = ui.text("", 14, 0xffffbd69, true);
        ui.themeStyles().bind(voiceNotificationWarning, (view, palette) ->
                view.setBackground(ui.rounded(palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810, 10)));
        voiceNotificationWarning.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        voiceNotificationWarning.setVisibility(View.GONE);
        voiceNotificationWarning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(voicePanel, voiceNotificationWarning, 8);
        LinearLayout voiceActions = ui.row();
        voiceNotificationAccess = ui.button("通知使用权", this::onNotificationAccessClicked);
        voiceActions.addView(voiceNotificationAccess, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams accessBounds = new LinearLayout.LayoutParams(0, -2, 1);
        accessBounds.setMarginStart(ui.dp(8));
        voiceSetup = ui.button("配置与测试", this::showVoiceSetup);
        voiceActions.addView(voiceSetup, accessBounds);
        ui.add(voicePanel, voiceActions, 8);
        oppoTrial = ui.button("小布语音试点", this::showOppoTrial);
        ui.add(voicePanel, oppoTrial, 10);
        oppoConfirmation = ui.button("查看小布确认请求", () -> showOppoConfirmation(null));
        ui.add(voicePanel, oppoConfirmation, 8);
        return voicePanel;
    }

    void onPause() {
        if (repairingVoiceListener) {
            repairingVoiceListener = false;
            repairGeneration++;
        }
        resetVoiceListenerCheck();
    }

    private void onNotificationAccessClicked() {
        if (repairingVoiceListener) return;
        if (!app.needsNotificationListener() || !MiHomeNotificationListener.hasAccess(activity)
                || app.voiceListenerConnected()) {
            host.openNotificationAccess();
            return;
        }
        repairingVoiceListener = true;
        int generation = ++repairGeneration;
        updateMiHomeVoiceStatus();
        MiHomeNotificationListener.forceRecover(app, () -> {
            if (generation != repairGeneration) return;
            repairingVoiceListener = false;
            updateMiHomeVoiceStatus();
            if (app.voiceListenerConnected()) {
                if (host.isResumed()) host.toast("通知读取已恢复");
            } else if (host.isResumed()) {
                host.openNotificationAccess();
            }
        });
    }

    void onStop() {
        if (voiceStatus != null) voiceStatus.removeCallbacks(refreshVoiceTest);
    }

    void refreshCopyPageIfOpen() {
        if (miHomeCopyPage != null && app.widgets != null) {
            updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
        }
    }

    void updateVoiceControls() {
        if (voiceToggle == null) return;
        voiceToggle.setChecked(app.voiceEnabled());
        voiceToggle.setEnabled(!app.brand.readOnly());
        voiceSetup.setEnabled(!app.needsBrandSelection() && !app.brand.readOnly());
        updateMiHomeVoiceStatus();
        boolean oppoAvailable = ModuleRegistry.Voice.OPPO.isInstalled(activity);
        oppoTrial.setVisibility(oppoAvailable && !app.brand.readOnly() ? View.VISIBLE : View.GONE);
        oppoTrial.setEnabled(!app.needsBrandSelection());
        oppoConfirmation.setVisibility(oppoAvailable && app.oppoEnabled()
                && app.actions.confirmations.pendingOppoPage() != null ? View.VISIBLE : View.GONE);
    }

    static String formatBackgroundOnlineBadge(List<VehicleProfile> backgroundVehicles) {
        if (backgroundVehicles == null || backgroundVehicles.isEmpty()) return "";
        if (backgroundVehicles.size() == 1) {
            return "另「" + backgroundVehicles.get(0).displayName() + "」后台同时在线";
        }
        return "另 " + backgroundVehicles.size() + " 辆座驾后台同时在线";
    }

    static String formatMultiVehicleStatusTail(
            boolean activeEnabled,
            boolean activeSupported,
            List<VehicleProfile> bgOnline,
            List<VehicleProfile> bgVoiceOnUnarmed,
            List<VehicleProfile> bgVoiceOffEligible) {
        List<VehicleProfile> safeOnline = bgOnline == null ? List.of() : bgOnline;
        List<VehicleProfile> safeUnarmed = bgVoiceOnUnarmed == null ? List.of() : bgVoiceOnUnarmed;
        List<VehicleProfile> safeOff = bgVoiceOffEligible == null ? List.of() : bgVoiceOffEligible;
        List<String> parts = new ArrayList<>(3);

        String onlineBadge = formatBackgroundOnlineBadge(safeOnline);
        if (!onlineBadge.isEmpty()) {
            parts.add(onlineBadge);
            if (!activeEnabled && activeSupported) {
                boolean dualPair = safeOnline.size() == 1 && safeUnarmed.isEmpty() && safeOff.isEmpty();
                parts.add(dualPair ? "开启本车可双车同时直控" : "开启本车可多车同时直控");
            }
        }

        if (!safeUnarmed.isEmpty()) {
            if (safeUnarmed.size() == 1) {
                VehicleProfile pending = safeUnarmed.get(0);
                parts.add("「" + pending.displayName() + "」"
                        + (pending.hasBoundWidget() ? "语音待开允许车控" : "语音待绑卡授权"));
            } else {
                parts.add("另 " + safeUnarmed.size() + " 辆后台车语音待开允许车控");
            }
        } else if (safeOnline.isEmpty() && !safeOff.isEmpty()) {
            if (activeEnabled) {
                if (safeOff.size() == 1) {
                    parts.add("切至「" + safeOff.get(0).displayName() + "」开启可双车免切直控");
                } else {
                    parts.add("其他座驾开启后可多车免切直控");
                }
            } else if (activeSupported) {
                parts.add("多车分别开启可免切车同时直控");
            }
        }
        return String.join(" · ", parts);
    }

    static String copyCommandsSetupSubtitle() {
        return "复制默认指令，或按动作单独自定义通知名称";
    }

    static String customIsolationSetupSubtitle(MiHomeCustomCommands.Rules rules) {
        String customBadge = rules == null ? "" : rules.summaryBadge();
        return customBadge.isEmpty()
                ? "异品牌双车免改直控 · 同品牌或自定义车名前缀点此设置"
                : ("当前已启用 · " + customBadge);
    }

    static String formatCopyPageCustomHint(
            String defaultNamespace,
            MiHomeCustomCommands.Rules customRules) {
        String safeNs = defaultNamespace == null ? "" : defaultNamespace;
        MiHomeCustomCommands.Rules safeRules =
                customRules == null ? MiHomeCustomCommands.Rules.DEFAULT : customRules;
        return safeRules.isDefault()
                ? ("多车同时在线：当前默认前缀 " + safeNs
                        + "。异品牌座驾分别开启米家语音即可后台同时待命、免切车直控；点击下方任意动作可单独自定义通知名称，同品牌双车可设「车辆专属前缀」隔离。")
                : ("已启用自定义 · " + safeRules.summaryBadge()
                        + "\n本车仅响应下方自定义通知内容（不再响应默认 " + safeNs + " 指令），支持多车同时后台在线直控。");
    }

    static String formatCustomPrefixDialogIntro() {
        return "异品牌多车默认指令天然不冲突，分别开启米家语音即可免切车同时直控。"
                + "若车库或同一米家账号有两辆同品牌车，或希望统一改用自定义车名前缀（如「比亚迪」「小鹏」「星舰7」），"
                + "保存后本车全部指令将变为「前缀:指令」并屏蔽默认指令。";
    }

    void updateMiHomeVoiceStatus() {
        if (voiceStatus == null) return;
        voiceStatus.removeCallbacks(refreshVoiceTest);
        boolean enabled = app.voiceEnabled();
        GarageApp.BackgroundMiHomeSnapshot bgSnapshot = app.backgroundMiHomeFleetSnapshot();
        List<VehicleProfile> bgOnline = bgSnapshot.online();
        boolean anyMiHomeOnline = enabled || !bgOnline.isEmpty();
        boolean hasAccess = MiHomeNotificationListener.hasAccess(activity);
        boolean connected = app.voiceListenerConnected();
        if (connected && repairingVoiceListener) {
            repairingVoiceListener = false;
            repairGeneration++;
            if (host.isResumed()) host.toast("通知读取已恢复");
        }
        if (!host.isResumed() || !anyMiHomeOnline || !hasAccess || connected) {
            resetVoiceListenerCheck();
        } else if (voiceListenerConnectDeadline == 0L) {
            voiceListenerConnectDeadline = SystemClock.uptimeMillis() + VOICE_LISTENER_CONNECT_TIMEOUT_MS;
            voiceStatus.postDelayed(checkVoiceListener, VOICE_LISTENER_CONNECT_TIMEOUT_MS);
        }
        boolean needsRecovery = voiceListenerCheckTimedOut();
        boolean showAccessBtn = shouldShowTopLevelNotificationAccessButton(
                hasAccess, needsRecovery, repairingVoiceListener);
        voiceNotificationAccess.setVisibility(showAccessBtn ? View.VISIBLE : View.GONE);
        voiceNotificationAccess.setEnabled(!repairingVoiceListener);
        voiceNotificationAccess.setText(repairingVoiceListener ? "正在修复…"
                : !hasAccess ? "授予通知使用权" : needsRecovery ? "修复通知读取" : "通知使用权");
        if (voiceSetup != null && voiceSetup.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams setupLp = (LinearLayout.LayoutParams) voiceSetup.getLayoutParams();
            int wantStart = showAccessBtn ? ui.dp(8) : 0;
            if (setupLp.getMarginStart() != wantStart) {
                setupLp.setMarginStart(wantStart);
                voiceSetup.setLayoutParams(setupLp);
            }
        }
        String warning = !anyMiHomeOnline ? "" : !hasAccess ? "米家语音已暂停\n请授予口袋车控通知使用权。"
                : needsRecovery ? "通知读取已失效 · 米家语音已暂停\n点「修复通知读取」尝试自动重连；若仍未恢复，请在系统设置关闭后重新开启口袋车控的通知使用权。" : "";
        if (!warning.contentEquals(voiceNotificationWarning.getText())) voiceNotificationWarning.setText(warning);
        voiceNotificationWarning.setVisibility(warning.isEmpty() ? View.GONE : View.VISIBLE);
        StringBuilder status = new StringBuilder(enabled ? "米家语音开关已开启" : (bgOnline.isEmpty() ? "米家语音已关闭" : "当前座驾米家语音已关闭"));
        if (anyMiHomeOnline && warning.isEmpty()) {
            status.append(connected ? " · 监听已连接" : " · 正在连接通知监听");
        }
        boolean activeMiHomeSupported = !app.needsBrandSelection()
                && app.brand != null
                && !app.brand.readOnly()
                && MiHomeVoice.supported(app.brand.namespace);
        String multiVehicleTail = formatMultiVehicleStatusTail(
                enabled,
                activeMiHomeSupported,
                bgOnline,
                bgSnapshot.voiceOnUnarmed(),
                bgSnapshot.voiceOffEligible());
        if (!multiVehicleTail.isEmpty()) {
            status.append(" · ").append(multiVehicleTail);
        }
        if (app.needsBrandSelection()) {
            voiceStatus.setText(status);
            return;
        }
        String customBadge = app.miHomeCustomRules().summaryBadge();
        if (!customBadge.isEmpty()) {
            status.append(" · ").append(customBadge);
        }
        if (!app.miHomeAutoDismissNotification()) {
            status.append(" · 保留米家通知");
        }
        var attempt = app.miHomeVoiceStatus.testAttempt(app.brand);
        if (attempt != null) {
            long remaining = attempt.timeRemaining(System.currentTimeMillis());
            String expectedTest = app.miHomeCommandCode(MiHomeVoice.Command.TEST);
            status.append("\n").append(attempt.entry().label)
                    .append(remaining > 0 ? (" · 等待 " + expectedTest) : " · 本次测试超时");
            if (remaining > 0) voiceStatus.postDelayed(refreshVoiceTest, remaining);
        }
        var control = app.miHomeVoiceStatus.lastControl(app.brand);
        if (control != null) {
            SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());
            status.append("\n最近车控 · ").append(format.format(new Date(control.time())))
                    .append(" · ").append(control.detail());
        }
        voiceStatus.setText(status);
    }

    private void resetVoiceListenerCheck() {
        if (voiceListenerConnectDeadline == 0L) return;
        if (voiceStatus != null) voiceStatus.removeCallbacks(checkVoiceListener);
        voiceListenerConnectDeadline = 0L;
    }

    static boolean shouldShowTopLevelNotificationAccessButton(
            boolean hasAccess, boolean needsRecovery, boolean repairing) {
        return !hasAccess || needsRecovery || repairing;
    }

    private boolean voiceListenerCheckTimedOut() {
        return voiceListenerConnectDeadline != 0L && SystemClock.uptimeMillis() >= voiceListenerConnectDeadline;
    }

    private void showOppoTrial() {
        if (app.needsBrandSelection()) return;
        BrandConfig selected = app.brand;
        boolean enabled = app.oppoEnabled();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(24), ui.dp(4), ui.dp(24), ui.dp(12));
        scroll.addView(content);
        String state = enabled ? "已为" + selected.name + "启用" : "当前品牌未启用";
        ui.add(content, ui.text(state + " · 连接测试与手机确认页", 15, PhoneUiKit.INK, true), 0);
        if (enabled) {
            String dependency = !ModuleRegistry.Voice.OPPO.isInstalled(activity) ? "未检测到小布指令应用"
                    : !MiHomeNotificationListener.hasAccess(activity) ? "待授权通知使用权"
                    : app.voiceListenerConnected() ? "通知监听已连接" : "正在连接通知服务";
            ui.add(content, ui.text(dependency, 14, PhoneUiKit.MUTED, false), 6);
            ui.add(content, ui.text("如系统支持发送固定文本通知，请把对应指令码完整填入通知字段。"
                    + "支持应用捷径的桌面也可打开确认页。", 14, PhoneUiKit.MUTED, false), 6);
            if (!app.oppoTestResult().isEmpty()) {
                ui.add(content, ui.text(app.oppoTestResult(), 14, PhoneUiKit.INK, false), 6);
            }
            ui.add(content, ui.button("通知使用权", host::openNotificationAccess), 10);
            if (Build.VERSION.SDK_INT >= 33
                    && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ui.add(content, ui.button("允许确认提醒", () -> {
                    if (app.oppoEnabled()) {
                        activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                voiceNotificationsRequestCode);
                    }
                }), 6);
            }
            ui.add(content, ui.button("复制 TEST 指令码", () -> copyOppoCommand(selected, OppoVoiceAdapter.TEST)), 6);
            ui.add(content, ui.button("复制确认页指令码",
                    () -> copyOppoCommand(selected, OppoVoiceAdapter.OPEN_CONFIRMATION)), 6);
        }
        AlertDialog.Builder dialog = dialogs.builder().setTitle("小布语音试点").setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton(enabled ? "停用" : "为当前品牌启用", (ignored, which) -> {
                    if (app.brand != selected) return;
                    app.setOppoEnabled(!enabled);
                    OppoVoiceShortcut.sync(activity, app.oppoEnabled());
                    showOppoTrial();
                });
        if (enabled) dialog.setNeutralButton("打开确认页", (ignored, which) -> showOppoConfirmation(null));
        dialog.show();
    }

    private void copyOppoCommand(BrandConfig selected, String action) {
        if (selected != app.brand || !app.oppoEnabled()) return;
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("小布指令码", selected.namespace + ":" + action));
        host.toast("已复制指令码");
    }

    void showOppoConfirmation(String id) {
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        if (!app.oppoEnabled() || keyguard == null || keyguard.isDeviceLocked()) return;
        ConfirmationCoordinator.OppoPage pending = app.actions.confirmations.pendingOppoPage();
        boolean requested = pending != null && (id == null || id.equals(pending.id()));
        if (app.brand.controls != null) {
            if (id != null && !requested) {
                host.toast("小布确认请求已失效");
                return;
            }
            if (requested) app.actions.confirmations.acknowledgeOppoPage(pending);
            host.chooseExternalControl(app::oppoEnabled, "小布 · 选择车控操作");
            return;
        }
        dialogs.builder().setTitle("车控确认页")
                .setMessage(app.brand.name + " · " + (requested ? "已收到小布的确认页请求。" : "请核对当前车辆品牌。")
                        + "\n如需操作车辆，请在品牌官方 App 完成。")
                .setPositiveButton("完成核对", (dialog, which) -> {
                    if (requested) app.actions.confirmations.acknowledgeOppoPage(pending);
                }).show();
    }

    static String autoDismissSubtitle(boolean autoDismissEnabled) {
        return autoDismissEnabled
                ? "识别车控或测试指令后自动清除米家通知；测试时可关闭以在通知栏核对"
                : "当前保留米家原始通知不自动清除，方便在系统通知栏核对发送结果";
    }

    static String testGuideDismissHint(boolean autoDismissEnabled) {
        return autoDismissEnabled
                ? "收到 TEST 后会自动清除该条米家通知；如需在通知栏查看核对，可返回关闭「自动清除米家通知」。"
                : "当前已关闭「自动清除米家通知」，触发后可在系统通知栏直接查看核对米家通知。";
    }

    private void showVoiceSetup() {
        if (app.needsBrandSelection()) return;
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout container = ui.column();
        container.setPadding(ui.dp(18), ui.dp(4), ui.dp(18), ui.dp(10));
        scroll.addView(container, new ScrollView.LayoutParams(-1, -2));

        AlertDialog[] holder = new AlertDialog[1];
        String prefixSubtitle = customIsolationSetupSubtitle(app.miHomeCustomRules());

        ui.add(container, buildVoiceSetupActionRow(
                "复制与自定义米家指令码",
                copyCommandsSetupSubtitle(),
                () -> {
                    if (holder[0] != null) holder[0].dismiss();
                    showVoiceCommands();
                }), 0);
        ui.add(container, buildVoiceSetupActionRow("自定义指令与多车隔离", prefixSubtitle, () -> {
            if (holder[0] != null) holder[0].dismiss();
            showEditCustomPrefixDialog(app.brand, this::showVoiceSetup);
        }), 7);
        ui.add(container, buildAutoDismissSwitchRow(), 7);

        for (TestEntry entry : TestEntry.values()) {
            ui.add(container, buildVoiceSetupActionRow(entry.label + "测试", null, () -> {
                if (holder[0] != null) holder[0].dismiss();
                showMiHomeTestGuide(entry);
            }), 7);
        }

        holder[0] = dialogs.builder()
                .setTitle("米家语音配置与测试")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show();
    }

    private LinearLayout buildVoiceSetupActionRow(String titleText, String subtitleText, Runnable onClick) {
        ThemeStyles.Palette palette = dialogs.palette();
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(50));
        row.setPaddingRelative(ui.dp(15), ui.dp(11), ui.dp(14), ui.dp(11));
        applySetupRowBackground(row, palette);

        LinearLayout copy = ui.column();
        TextView title = new TextView(dialogs.context());
        title.setText(titleText);
        title.setTextSize(15f);
        title.setTextColor(palette.ink());
        title.setLineSpacing(ui.dp(2), 1f);
        copy.addView(title);
        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView subtitle = new TextView(dialogs.context());
            subtitle.setText(subtitleText);
            subtitle.setTextSize(12f);
            subtitle.setTextColor(palette.muted());
            subtitle.setLineSpacing(ui.dp(2), 1f);
            ui.add(copy, subtitle, 2);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chevron = new TextView(dialogs.context());
        chevron.setText("›");
        chevron.setTextSize(20f);
        chevron.setTextColor(palette.muted());
        chevron.setPaddingRelative(ui.dp(10), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);

        row.setFocusable(true);
        HandheldMotion.attachSpringPress(row);
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private LinearLayout buildAutoDismissSwitchRow() {
        ThemeStyles.Palette palette = dialogs.palette();
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(54));
        row.setPaddingRelative(ui.dp(15), ui.dp(11), ui.dp(14), ui.dp(11));
        applySetupRowBackground(row, palette);

        LinearLayout copy = ui.column();
        TextView title = new TextView(dialogs.context());
        title.setText("自动清除米家通知");
        title.setTextSize(15f);
        title.setTextColor(palette.ink());
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        copy.addView(title);

        boolean initialChecked = app.miHomeAutoDismissNotification();
        TextView subtitle = new TextView(dialogs.context());
        subtitle.setText(autoDismissSubtitle(initialChecked));
        subtitle.setTextSize(12f);
        subtitle.setTextColor(palette.muted());
        subtitle.setLineSpacing(ui.dp(2), 1f);
        ui.add(copy, subtitle, 2);

        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.setMarginEnd(ui.dp(10));
        row.addView(copy, copyLp);

        Switch toggle = ui.styledSwitch("自动清除米家通知");
        toggle.setChecked(initialChecked);
        toggle.setOnCheckedChangeListener((btn, checked) -> {
            app.setMiHomeAutoDismissNotification(checked);
            subtitle.setText(autoDismissSubtitle(checked));
            updateMiHomeVoiceStatus();
        });
        row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));

        row.setFocusable(true);
        HandheldMotion.attachSpringPress(row);
        row.setOnClickListener(v -> toggle.toggle());
        return row;
    }

    private void applySetupRowBackground(View row, ThemeStyles.Palette palette) {
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f
                : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        SquircleDrawable surface =
                new SquircleDrawable(fill, stroke, ui.dp(16), strokePx);
        SquircleDrawable mask =
                new SquircleDrawable(Color.WHITE, 0, ui.dp(16), 0f);
        int ripple = (palette.accent() & 0x00FFFFFF) | 0x26000000;
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
    }

    private void showMiHomeTestGuide(TestEntry entry) {
        String steps = switch (entry) {
            case MANUAL -> "开始后切到米家，手动点一次「车控测试」场景。";
            case PHONE -> "先在手机系统设置开启按键唤醒小爱。开始后锁屏，用系统设置的按键唤起小爱，再说「执行车控测试」。";
            case WEARABLE -> "确认手环或手表已连接手机。开始后锁住手机，在穿戴设备上唤起小爱，再说「执行车控测试」。";
        };
        String testCode = app.miHomeCommandCode(MiHomeVoice.Command.TEST);
        String dismissHint = testGuideDismissHint(app.miHomeAutoDismissNotification());
        dialogs.builder().setTitle(entry.label + "测试")
                .setMessage("先在米家准备名为「车控测试」的手动场景，手机通知内容填入 "
                        + testCode + "。\n\n" + steps
                        + "\n\n请在 3 分钟内仅用此次选定的入口触发，再回到这里查看时间或超时状态。TEST 只测试通知接收。\n"
                        + dismissHint)
                .setNegativeButton("返回", (dialog, which) -> showVoiceSetup())
                .setPositiveButton("开始测试", (dialog, which) -> {
                    if (!MiHomeNotificationListener.hasAccess(activity)) {
                        host.toast("请先为口袋车控授予通知使用权");
                        host.openNotificationAccess();
                    } else if (!app.voiceEnabled()) {
                        host.toast("请先打开米家语音开关");
                    } else if (!app.miHomeReady()) {
                        app.syncNotificationListener();
                        updateMiHomeVoiceStatus();
                        host.toast(voiceListenerCheckTimedOut() ? "请在语音助手点「修复通知读取」后再试" : "正在连接通知监听，请稍后再试");
                    } else {
                        app.startMiHomeTest(entry);
                    }
                }).show();
    }

    private void showVoiceCommands() {
        BrandConfig brand = app.brand;
        AlertDialog.Builder builder = dialogs.builder();
        ListView list = new ListView(builder.getContext());
        LinearLayout header = ui.column();
        header.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(12));
        String copyIntro = "米家语音仅支持当前官方小组件已配置的功能。"
                + "请在" + brand.appName + " App 的小组件配置中添加功能，返回后点「刷新配置」。"
                + (MiHomeVoice.usesStaticDirectionalButtons(brand)
                        ? ("\n提示：" + brand.name + "小组件按钮为独立单向按钮（开启空调不会自动变为关闭空调），如需语音关空调或熄火，请将"
                                + (BrandConfig.BYD_NAMESPACE.equals(brand.namespace) ? "「关闭空调」或「一键熄火」" : "对应关闭或熄火按钮")
                                + "放入小组件槽位。")
                        : "");
        ui.add(header, ui.text(copyIntro, 15, PhoneUiKit.INK, false), 0);
        TextView summary = ui.text("", 14, PhoneUiKit.MUTED, false);
        ui.add(header, summary, 8);

        LinearLayout customBox = ui.column();
        customBox.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(customBox, PhoneUiKit.CONTROL, 12);
        TextView customHint = ui.text("", 13, PhoneUiKit.INK, false);
        customHint.setLineSpacing(ui.dp(2), 1f);
        customBox.addView(customHint);

        LinearLayout customActions = ui.row();
        AlertDialog[] holder = new AlertDialog[1];
        Button prefixBtn = ui.button("设置车辆专属前缀", () -> {
            if (holder[0] != null) holder[0].dismiss();
            showEditCustomPrefixDialog(brand, this::showVoiceCommands);
        });
        prefixBtn.setTextSize(13f);
        prefixBtn.setMinHeight(ui.dp(38));
        prefixBtn.setMinimumHeight(ui.dp(38));
        customActions.addView(prefixBtn, new LinearLayout.LayoutParams(0, -2, 1f));

        Button resetCustomBtn = ui.button("恢复默认", () -> {
            dialogs.builder()
                    .setTitle("恢复默认米家指令？")
                    .setMessage("将清除当前" + brand.name + "设置的车辆专属前缀与所有单条自定义通知内容，恢复为 " + brand.namespace + ":指令。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认恢复", (d, w) -> {
                        app.resetAllMiHomeCustomCommands();
                        updateMiHomeVoiceStatus();
                        if (app.widgets != null) {
                            updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
                        }
                        host.toast("已恢复默认米家指令");
                    })
                    .show();
        });
        resetCustomBtn.setTextSize(13f);
        resetCustomBtn.setMinHeight(ui.dp(38));
        resetCustomBtn.setMinimumHeight(ui.dp(38));
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(-2, -2);
        resetLp.setMarginStart(ui.dp(8));
        customActions.addView(resetCustomBtn, resetLp);
        ui.add(customBox, customActions, 8);
        ui.add(header, customBox, 10);

        list.setDivider(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        list.setDividerHeight(ui.dp(6));
        list.setSelector(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        list.setPadding(ui.dp(16), ui.dp(2), ui.dp(16), ui.dp(10));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        header.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(10));
        list.addHeaderView(header, null, false);
        List<MiHomeCommandList.Row> rows = new ArrayList<>();
        ArrayAdapter<MiHomeCommandList.Row> adapter =
                new ArrayAdapter<>(builder.getContext(), android.R.layout.simple_list_item_1, rows) {
                    @Override
                    public View getView(int position, View convertView, android.view.ViewGroup parent) {
                        TextView tv = (TextView) super.getView(position, convertView, parent);
                        tv.setTextColor(dialogs.palette().ink());
                        tv.setTextSize(14f);
                        tv.setLineSpacing(ui.dp(2), 1f);
                        tv.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11));
                        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
                        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
                        float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
                        tv.setBackground(new SquircleDrawable(fill, stroke, ui.dp(15), strokePx));
                        return tv;
                    }
                };
        list.setAdapter(adapter);
        AlertDialog dialog = builder
                .setTitle(brand.name + " · 复制米家指令码")
                .setView(list)
                .setNegativeButton("返回", (ignored, which) -> showVoiceSetup())
                .setPositiveButton("刷新配置", null)
                .show();
        holder[0] = dialog;
        MiHomeCopyPage page = new MiHomeCopyPage(brand, dialog, summary, customHint, resetCustomBtn, rows, adapter);
        miHomeCopyPage = page;
        dialog.setOnDismissListener(ignored -> {
            if (miHomeCopyPage == page) miHomeCopyPage = null;
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (brand != app.brand
                    || !(parent.getItemAtPosition(position) instanceof MiHomeCommandList.Row commandRow)) return;
            dialog.dismiss();
            showMiHomeSetupGuide(commandRow);
        });
        updateMiHomeCopyPage(app.widgets == null ? null : app.widgets.primary(),
                app.widgets == null ? Map.of() : app.widgets.resolve());
        Button refresh = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        refresh.setOnClickListener(view -> {
            if (miHomeCopyPage != page || brand != app.brand || app.widgets == null) return;
            refresh.setEnabled(false);
            app.actions.refresh((state, note) -> {
                if (miHomeCopyPage != page || brand != app.brand) return;
                updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
                refresh.setEnabled(true);
                if (!"refreshed".equals(state)) host.toast(note);
            });
        });
    }

    void updateMiHomeCopyPage(GalaxyWidgets.Card card, Map<CarAction, BrandAdapter.Control> controls) {
        MiHomeCopyPage page = miHomeCopyPage;
        if (page == null) return;
        if (page.brand() != app.brand) {
            page.dialog().dismiss();
            return;
        }
        boolean readable = card != null && app.widgets != null && app.widgets.canReadControlConfiguration(card);
        Set<String> slots = readable ? app.widgets.visibleControlSlots(card) : Set.of();
        MiHomeCustomCommands.Rules customRules = app.miHomeCustomRules();
        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                app.brand, card == null ? NO_WIDGET : card.id, readable, slots, controls, customRules);
        String functions = String.join("、", snapshot.functions());
        String summary = switch (snapshot.state()) {
            case UNBOUND -> "尚未绑定" + app.brand.name + "官方小组件。";
            case UNREADABLE -> "暂时无法读取当前小组件配置，请刷新后重试。";
            case PARTIAL -> functions.isEmpty() ? "当前小组件的功能暂时无法识别，请在官方 App 核对。"
                    : "已识别的功能：" + functions + "\n部分按钮暂时无法识别，请在官方 App 核对。";
            case READABLE -> functions.isEmpty() ? "当前小组件未配置车控功能。" : "已配置的功能：" + functions;
        };
        if (!summary.contentEquals(page.summary().getText())) page.summary().setText(summary);

        String customDesc = formatCopyPageCustomHint(app.brand.namespace, customRules);
        if (!customDesc.contentEquals(page.customHint().getText())) {
            page.customHint().setText(customDesc);
        }
        page.resetCustomBtn().setVisibility(customRules.isDefault() ? View.GONE : View.VISIBLE);

        if (snapshot.rows().equals(page.rows())) return;
        page.rows().clear();
        page.rows().addAll(snapshot.rows());
        page.adapter().notifyDataSetChanged();
    }

    private void showEditCustomPrefixDialog(BrandConfig brand, Runnable onBackOrDone) {
        if (brand == null || brand != app.brand) return;
        MiHomeCustomCommands.Rules currentRules = app.miHomeCustomRules();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(8));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        TextView intro = ui.text(formatCustomPrefixDialogIntro(),
                14, PhoneUiKit.MUTED, false);
        intro.setLineSpacing(ui.dp(3), 1f);
        ui.add(box, intro, 0);

        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        input.setHint("默认：" + brand.namespace + "（留空恢复默认）");
        input.setText(currentRules.customPrefix());
        input.setSelection(input.getText().length());
        ui.add(box, input, 10);

        String vehicleName = app.vehicleName().trim();
        if (!vehicleName.isEmpty()) {
            Button fillVehicleBtn = ui.button("一键填入当前车名「" + vehicleName + "」", () -> {
                String sanitized = vehicleName.replace(":", "").replace("：", "").trim();
                input.setText(sanitized);
                input.setSelection(input.getText().length());
            });
            fillVehicleBtn.setTextSize(13f);
            fillVehicleBtn.setMinHeight(ui.dp(38));
            fillVehicleBtn.setMinimumHeight(ui.dp(38));
            ui.add(box, fillVehicleBtn, 8);
        }

        TextView preview = ui.text("", 13, PhoneUiKit.MINT, true);
        preview.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ui.add(box, preview, 10);

        Runnable updatePreview = () -> {
            String typed = input.getText().toString().trim();
            while (typed.endsWith(":") || typed.endsWith("：")) {
                typed = typed.substring(0, typed.length() - 1).trim();
            }
            String effective = typed.isEmpty() ? brand.namespace : typed;
            MiHomeVoice.Command sampleCmd = MiHomeVoice.enabled(brand.namespace, MiHomeVoice.Command.UNLOCK)
                    ? MiHomeVoice.Command.UNLOCK : MiHomeVoice.Command.LOCK_TOGGLE;
            preview.setText("示例通知内容：" + effective + ":" + sampleCmd.name()
                    + "  /  " + effective + ":TEST");
        };
        updatePreview.run();
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updatePreview.run(); }
        });

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(brand.name + " · 车辆专属指令前缀")
                .setView(scroll)
                .setNegativeButton("取消", (d, w) -> {
                    if (onBackOrDone != null) onBackOrDone.run();
                })
                .setPositiveButton("保存", null);
        if (!currentRules.customPrefix().isEmpty()) {
            builder.setNeutralButton("恢复默认前缀", (d, w) -> {
                app.saveMiHomeCustomPrefix("");
                updateMiHomeVoiceStatus();
                host.toast("已恢复默认前缀 " + brand.namespace);
                if (onBackOrDone != null) onBackOrDone.run();
            });
        }
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            MiHomeCustomCommands.ValidationResult res =
                    app.saveMiHomeCustomPrefix(input.getText().toString());
            if (!res.valid()) {
                host.toast(res.error());
                return;
            }
            updateMiHomeVoiceStatus();
            host.toast(res.normalized().isEmpty()
                    ? ("已恢复默认前缀 " + brand.namespace)
                    : ("已启用专属前缀「" + res.normalized() + "」，请复制新指令填入米家"));
            dialog.dismiss();
            if (onBackOrDone != null) onBackOrDone.run();
        });
    }

    private void showMiHomeSetupGuide(MiHomeCommandList.Row row) {
        BrandConfig brand = app.brand;
        MiHomeVoice.Command cmd = row.command();
        String code = cmd == null ? row.code() : app.miHomeCommandCode(cmd);
        boolean hasOverride = cmd != null && app.miHomeCustomRules().hasCustomOverride(cmd);
        boolean isTest = cmd == MiHomeVoice.Command.TEST || code.endsWith(":TEST");

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(24), ui.dp(2), ui.dp(24), ui.dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView command = ui.text(code, 16, PhoneUiKit.INK, true);
        command.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ui.add(content, command, 0);

        if (cmd != null) {
            AlertDialog[] holder = new AlertDialog[1];
            LinearLayout editRow = ui.row();
            Button customBtn = ui.button(hasOverride ? "修改自定义通知内容" : "自定义此条通知内容", () -> {
                if (holder[0] != null) holder[0].dismiss();
                showEditCommandOverrideDialog(brand, row);
            });
            customBtn.setTextSize(13f);
            customBtn.setMinHeight(ui.dp(38));
            customBtn.setMinimumHeight(ui.dp(38));
            editRow.addView(customBtn, new LinearLayout.LayoutParams(0, -2, 1f));

            if (hasOverride) {
                Button resetOneBtn = ui.button("恢复此条默认", () -> {
                    app.saveMiHomeCommandOverride(cmd, "");
                    updateMiHomeVoiceStatus();
                    host.toast("已恢复此条默认指令");
                    if (holder[0] != null) holder[0].dismiss();
                    showMiHomeSetupGuide(new MiHomeCommandList.Row(
                            cmd, row.label(), row.status(), app.miHomeCommandCode(cmd),
                            app.miHomeCustomRules().isCustomized(cmd)));
                });
                resetOneBtn.setTextSize(13f);
                resetOneBtn.setMinHeight(ui.dp(38));
                resetOneBtn.setMinimumHeight(ui.dp(38));
                LinearLayout.LayoutParams resetOneLp = new LinearLayout.LayoutParams(-2, -2);
                resetOneLp.setMarginStart(ui.dp(8));
                editRow.addView(resetOneBtn, resetOneLp);
            }
            ui.add(content, editRow, 10);

            String sceneName = isTest ? "将测试场景命名为「车控测试」。"
                    : "把手动控制名称设为要对小爱说的口令。";
            TextView steps = ui.text("1. 在米家进入「智能」，点「＋」新建手动控制。\n"
                    + "2. 点「添加执行动作」，选择「通知」（手机通知）。\n"
                    + "3. 将上方通知内容完整粘贴到米家「通知内容」。\n"
                    + "4. " + sceneName + "然后保存。", 15, PhoneUiKit.MUTED, false);
            steps.setLineSpacing(ui.dp(4), 1f);
            ui.add(content, steps, 10);
            ui.add(content, ui.text("米家示例 · 银河解锁", 13, PhoneUiKit.MUTED, true), 14);
            ui.add(content, miHomeSceneExample(), 6);

            holder[0] = dialogs.builder().setTitle("在米家添加手动控制 · " + row.label()).setView(scroll)
                    .setNegativeButton("返回列表", (dialog, which) -> showVoiceCommands())
                    .setPositiveButton("复制并打开米家", (dialog, which) -> copyVoiceCommandAndOpenMiHome(code))
                    .show();
            return;
        }

        String sceneName = isTest ? "将测试场景命名为「车控测试」。"
                : "把手动控制名称设为要对小爱说的口令。";
        TextView steps = ui.text("1. 在米家进入「智能」，点「＋」新建手动控制。\n"
                + "2. 点「添加执行动作」，选择「通知」（手机通知）。\n"
                + "3. 将指令码粘贴到通知内容。\n"
                + "4. " + sceneName + "然后保存。", 15, PhoneUiKit.MUTED, false);
        steps.setLineSpacing(ui.dp(4), 1f);
        ui.add(content, steps, 10);
        ui.add(content, ui.text("米家示例 · 银河解锁", 13, PhoneUiKit.MUTED, true), 14);
        ui.add(content, miHomeSceneExample(), 6);

        dialogs.builder().setTitle("在米家添加手动控制").setView(scroll)
                .setNegativeButton("取消", (dialog, which) -> showVoiceCommands())
                .setPositiveButton("复制并打开米家", (dialog, which) -> copyVoiceCommandAndOpenMiHome(code))
                .show();
    }

    private void showEditCommandOverrideDialog(BrandConfig brand, MiHomeCommandList.Row row) {
        if (brand == null || brand != app.brand || row.command() == null) return;
        MiHomeVoice.Command cmd = row.command();
        MiHomeCustomCommands.Rules rules = app.miHomeCustomRules();
        String defaultForPrefix = rules.effectivePrefix(brand.namespace) + ":" + cmd.name();
        String currentOverride = rules.customOverride(cmd);

        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(6));
        String shortAction = MiHomeVoice.commandLabel(brand.namespace, cmd);
        String exampleText = app.vehicleName().trim() + shortAction;
        TextView tip = ui.text("可输入任意专属通知内容（2–48 个字符，如「" + exampleText + "」）。"
                + "保存后米家发送该通知即可触发「" + shortAction + "」，原默认指令将不再触发本车。",
                14, PhoneUiKit.MUTED, false);
        tip.setLineSpacing(ui.dp(3), 1f);
        ui.add(box, tip, 0);

        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        input.setHint("默认：" + defaultForPrefix);
        input.setText(currentOverride);
        input.setSelection(input.getText().length());
        ui.add(box, input, 10);

        AlertDialog dialog = dialogs.builder()
                .setTitle("自定义通知内容 · " + shortAction)
                .setView(box)
                .setNeutralButton("填入「" + exampleText + "」", null)
                .setNegativeButton("取消", (d, w) -> showMiHomeSetupGuide(row))
                .setPositiveButton("保存", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            input.setText(exampleText);
            input.setSelection(input.getText().length());
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            MiHomeCustomCommands.ValidationResult res =
                    app.saveMiHomeCommandOverride(cmd, input.getText().toString());
            if (!res.valid()) {
                host.toast(res.error());
                return;
            }
            updateMiHomeVoiceStatus();
            host.toast(res.normalized().isEmpty()
                    ? "已恢复跟随当前前缀"
                    : ("已设为「" + res.normalized() + "」"));
            dialog.dismiss();
            MiHomeCustomCommands.Rules updatedRules = app.miHomeCustomRules();
            showMiHomeSetupGuide(new MiHomeCommandList.Row(
                    cmd,
                    row.label(),
                    row.status(),
                    updatedRules.effectiveCode(brand.namespace, cmd),
                    updatedRules.isCustomized(cmd)));
        });
    }

    private View miHomeSceneExample() {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        Bitmap screenshot = BitmapFactory.decodeResource(activity.getResources(),
                R.drawable.mihome_manual_control_example, options);
        Rect source = new Rect(0, 150, screenshot.getWidth(), 725);
        View example = new View(activity) {
            private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            private final Rect destination = new Rect();

            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int width = MeasureSpec.getSize(widthMeasureSpec);
                setMeasuredDimension(width, Math.round((float) width * source.height() / source.width()));
            }

            @Override protected void onDraw(Canvas canvas) {
                destination.set(0, 0, getWidth(), getHeight());
                canvas.drawBitmap(screenshot, source, destination, paint);
            }
        };
        example.setContentDescription("米家手动控制示例，场景名为打开车门，动作是发送手机通知");
        example.setBackground(ui.rounded(Color.WHITE, 12));
        example.setClipToOutline(true);
        return example;
    }

    private void copyVoiceCommandAndOpenMiHome(String code) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            Toast.makeText(activity, "无法访问剪贴板", Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("米家指令码", code));
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(MiHomeVoice.PACKAGE);
        if (launch == null) {
            Toast.makeText(activity, "指令码已复制，请安装或启用米家", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            activity.startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "指令码已复制，请手动打开米家", Toast.LENGTH_SHORT).show();
        }
    }

    static final String VOICE_CONFIRM_DISABLE_HINT =
            "可在「车控授权 → 授权确认」关闭该动作的米家确认";

    static String formatVoiceConfirmationMessage(String brandName, String vehicleName, String pendingTitle) {
        String safeBrand = brandName == null ? "" : brandName;
        String safeVehicle = vehicleName == null ? "" : vehicleName.trim();
        String safeTitle = pendingTitle == null ? "" : pendingTitle;
        return safeBrand
                + (safeVehicle.isEmpty() ? "" : " · " + safeVehicle)
                + " · " + safeTitle
                + "\n" + VOICE_CONFIRM_DISABLE_HINT;
    }

    void showVoiceConfirmation(String id) {
        ConfirmationCoordinator.VoiceConfirmation pending = app.actions.confirmations.pendingMiHome();
        if (pending == null || (id != null && !id.equals(pending.id()))) {
            Toast.makeText(activity, "米家语音确认已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        if (voiceConfirmationDialog != null) voiceConfirmationDialog.dismiss();
        String vehicle = app.brand.controls == null ? "" : app.widgets.liVehicle();
        voiceConfirmationDialog = dialogs.builder().setTitle("确认米家语音操作")
                .setMessage(formatVoiceConfirmationMessage(app.brand.name, vehicle, pending.title()))
                .setNegativeButton("取消指令", (dialog, which) ->
                        app.actions.respondToVoiceConfirmation(pending, false, host::isControlScreenReady))
                .setPositiveButton("确认执行", (dialog, which) ->
                        app.actions.respondToVoiceConfirmation(pending, true, host::isControlScreenReady))
                .show();
    }
}
