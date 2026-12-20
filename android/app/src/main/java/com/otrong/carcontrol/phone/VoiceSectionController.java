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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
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
        ui.add(voicePanel, voiceActions, 10);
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

    void updateMiHomeVoiceStatus() {
        if (voiceStatus == null) return;
        voiceStatus.removeCallbacks(refreshVoiceTest);
        boolean enabled = app.voiceEnabled();
        boolean hasAccess = MiHomeNotificationListener.hasAccess(activity);
        boolean connected = app.voiceListenerConnected();
        if (connected && repairingVoiceListener) {
            repairingVoiceListener = false;
            repairGeneration++;
            if (host.isResumed()) host.toast("通知读取已恢复");
        }
        if (!host.isResumed() || !enabled || !hasAccess || connected) {
            resetVoiceListenerCheck();
        } else if (voiceListenerConnectDeadline == 0L) {
            voiceListenerConnectDeadline = SystemClock.uptimeMillis() + VOICE_LISTENER_CONNECT_TIMEOUT_MS;
            voiceStatus.postDelayed(checkVoiceListener, VOICE_LISTENER_CONNECT_TIMEOUT_MS);
        }
        boolean needsRecovery = voiceListenerCheckTimedOut();
        voiceNotificationAccess.setEnabled(!repairingVoiceListener);
        voiceNotificationAccess.setText(repairingVoiceListener ? "正在修复…"
                : !hasAccess ? "授予通知使用权" : needsRecovery ? "修复通知读取" : "通知使用权");
        String warning = !enabled ? "" : !hasAccess ? "米家语音已暂停\n请授予口袋车控通知使用权。"
                : needsRecovery ? "通知读取已失效 · 米家语音已暂停\n点「修复通知读取」尝试自动重连；若仍未恢复，请在系统设置关闭后重新开启口袋车控的通知使用权。" : "";
        if (!warning.contentEquals(voiceNotificationWarning.getText())) voiceNotificationWarning.setText(warning);
        voiceNotificationWarning.setVisibility(warning.isEmpty() ? View.GONE : View.VISIBLE);
        StringBuilder status = new StringBuilder(enabled ? "米家语音开关已开启" : "米家语音已关闭");
        if (enabled && warning.isEmpty()) {
            status.append(connected ? " · 监听已连接" : " · 正在连接通知监听");
        }
        if (app.needsBrandSelection()) {
            voiceStatus.setText(status);
            return;
        }
        var attempt = app.miHomeVoiceStatus.testAttempt(app.brand);
        if (attempt != null) {
            long remaining = attempt.timeRemaining(System.currentTimeMillis());
            status.append("\n").append(attempt.entry().label)
                    .append(remaining > 0 ? " · 等待 TEST" : " · 本次测试超时");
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

    private void showVoiceSetup() {
        if (app.needsBrandSelection()) return;
        TestEntry[] entries = TestEntry.values();
        String[] choices = {"复制米家指令码", "米家手动测试", "手机按键锁屏测试", "穿戴小爱锁屏测试"};
        dialogs.builder().setTitle("米家语音配置与测试").setItems(choices, (dialog, index) -> {
            if (index == 0) showVoiceCommands();
            else showMiHomeTestGuide(entries[index - 1]);
        }).setNegativeButton("关闭", null).show();
    }

    private void showMiHomeTestGuide(TestEntry entry) {
        String steps = switch (entry) {
            case MANUAL -> "开始后切到米家，手动点一次「车控测试」场景。";
            case PHONE -> "先在手机系统设置开启按键唤醒小爱。开始后锁屏，用系统设置的按键唤起小爱，再说「执行车控测试」。";
            case WEARABLE -> "确认手环或手表已连接手机。开始后锁住手机，在穿戴设备上唤起小爱，再说「执行车控测试」。";
        };
        dialogs.builder().setTitle(entry.label + "测试")
                .setMessage("先在米家准备名为「车控测试」的手动场景，手机通知内容填入 "
                        + app.brand.namespace + ":TEST。\n\n" + steps
                        + "\n\n请在 3 分钟内仅用此次选定的入口触发，再回到这里查看时间或超时状态。TEST 只测试通知接收。")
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
        ui.add(header, ui.text("米家语音仅支持当前官方小组件已配置的功能。"
                + "请在" + brand.appName + " App 的小组件配置中添加功能，返回后点「刷新配置」。",
                15, PhoneUiKit.INK, false), 0);
        TextView summary = ui.text("", 15, PhoneUiKit.MUTED, false);
        ui.add(header, summary, 10);
        list.addHeaderView(header, null, false);
        List<MiHomeCommandList.Row> rows = new ArrayList<>();
        ArrayAdapter<MiHomeCommandList.Row> adapter =
                new ArrayAdapter<>(builder.getContext(), android.R.layout.simple_list_item_1, rows);
        list.setAdapter(adapter);
        AlertDialog dialog = builder
                .setTitle(brand.name + " · 复制米家指令码")
                .setView(list)
                .setNegativeButton("返回", (ignored, which) -> showVoiceSetup())
                .setPositiveButton("刷新配置", null)
                .show();
        MiHomeCopyPage page = new MiHomeCopyPage(brand, dialog, summary, rows, adapter);
        miHomeCopyPage = page;
        dialog.setOnDismissListener(ignored -> {
            if (miHomeCopyPage == page) miHomeCopyPage = null;
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (brand != app.brand
                    || !(parent.getItemAtPosition(position) instanceof MiHomeCommandList.Row command)) return;
            dialog.dismiss();
            showMiHomeSetupGuide(command.code());
        });
        updateMiHomeCopyPage(app.widgets.primary(), app.widgets.resolve());
        Button refresh = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        refresh.setOnClickListener(view -> {
            if (miHomeCopyPage != page || brand != app.brand) return;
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
        boolean readable = card != null && app.widgets.canReadControlConfiguration(card);
        Set<String> slots = readable ? app.widgets.visibleControlSlots(card) : Set.of();
        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                app.brand, card == null ? NO_WIDGET : card.id, readable, slots, controls);
        String functions = String.join("、", snapshot.functions());
        String summary = switch (snapshot.state()) {
            case UNBOUND -> "尚未绑定" + app.brand.name + "官方小组件。";
            case UNREADABLE -> "暂时无法读取当前小组件配置，请刷新后重试。";
            case PARTIAL -> functions.isEmpty() ? "当前小组件的功能暂时无法识别，请在官方 App 核对。"
                    : "已识别的功能：" + functions + "\n部分按钮暂时无法识别，请在官方 App 核对。";
            case READABLE -> functions.isEmpty() ? "当前小组件未配置车控功能。" : "已配置的功能：" + functions;
        };
        if (!summary.contentEquals(page.summary().getText())) page.summary().setText(summary);
        if (snapshot.rows().equals(page.rows())) return;
        page.rows().clear();
        page.rows().addAll(snapshot.rows());
        page.adapter().notifyDataSetChanged();
    }

    private void showMiHomeSetupGuide(String code) {
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(24), ui.dp(2), ui.dp(24), ui.dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView command = ui.text(code, 16, PhoneUiKit.INK, true);
        command.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ui.add(content, command, 0);
        String sceneName = code.endsWith(":TEST") ? "将测试场景命名为「车控测试」。"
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

    void showVoiceConfirmation(String id) {
        ConfirmationCoordinator.VoiceConfirmation pending = app.actions.confirmations.pendingMiHome();
        if (pending == null || (id != null && !id.equals(pending.id()))) {
            Toast.makeText(activity, "米家语音确认已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        if (voiceConfirmationDialog != null) voiceConfirmationDialog.dismiss();
        String vehicle = app.brand.controls == null ? "" : app.widgets.liVehicle();
        voiceConfirmationDialog = dialogs.builder().setTitle("确认米家语音操作")
                .setMessage(app.brand.name + (vehicle.isEmpty() ? "" : " · " + vehicle) + " · " + pending.title())
                .setNegativeButton("取消指令", (dialog, which) ->
                        app.actions.respondToVoiceConfirmation(pending, false, host::isControlScreenReady))
                .setPositiveButton("确认执行", (dialog, which) ->
                        app.actions.respondToVoiceConfirmation(pending, true, host::isControlScreenReady))
                .show();
    }
}
