package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

import static com.otrong.carcontrol.phone.WearConnectionReview.Trigger.*;

/** Read-only checks in the device dialog. A check never starts discovery or sends a watch command. */
final class WearConnectionPanel {
    private final Activity activity;
    private final GarageApp app;
    private final Consumer<String> toast;
    private final TextView stage, progress, devices, guidance;
    private final Button check, quickAction, authorize, toggle;
    private final WearConnectionReview review = new WearConnectionReview();
    private final Runnable expiry = this::sync;
    private WearDeviceMode mode;
    private WearConnectionDiagnostics.RuntimeSnapshot facts;
    private WearConnectionDiagnostics.Diagnosis diagnosis;
    private WearConnectionReview.Signal signal;
    private WearConnectionReview.Finding finding;
    private int generation;
    private boolean checking;
    private boolean closed;

    WearConnectionPanel(Activity activity, GarageApp app, PhoneUiKit ui, LinearLayout card,
                        Consumer<String> toast, Runnable toggleService) {
        this.activity = activity;
        this.app = app;
        this.toast = toast;
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(ui.text("穿戴通信状态", 14, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        check = ui.button("重新检查", this::manualCheck, true);
        header.addView(check);
        ui.add(card, header, 0);
        stage = ui.text("", 14, PhoneUiKit.MINT, true);
        ui.add(card, stage, 4);
        progress = ui.text("", 13, PhoneUiKit.INK, false);
        ui.add(card, progress, 4);
        devices = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(card, devices, 3);
        guidance = ui.text("", 12, PhoneUiKit.MUTED, false);
        guidance.setLineSpacing(ui.dp(2), 1f);
        ui.add(card, guidance, 6);
        quickAction = ui.button("", this::openRepairTarget);
        quickAction.setActivated(true);
        ui.add(card, quickAction, 8);
        authorize = ui.button("授权小米设备通信", this::requestAuthorization);
        ui.add(card, authorize, 8);
        toggle = ui.button("", toggleService);
        ui.add(card, toggle, 8);
    }

    void close() {
        closed = true;
        reset();
    }

    private void reset() {
        generation++;
        checking = false;
        stage.removeCallbacks(expiry);
        review.reset();
        facts = null;
        finding = null;
        diagnosis = null;
        signal = null;
        mode = null;
    }

    void onHostResumed() {
        if (review.take(SETTINGS)) sync(true);
    }

    private void manualCheck() {
        if (checking || closed) return;
        if (finding != null) review.begin(MANUAL, signal, finding.stage());
        sync(true);
    }

    private void requestAuthorization() {
        if (!app.link.canAuthorize()) return;
        review.begin(AUTHORIZATION, signal, "等待设备授权");
        app.link.authorize();
        sync();
    }

    private void openRepairTarget() {
        if (diagnosis == null || finding == null) return;
        boolean opened;
        switch (diagnosis.verdict()) {
            case BLUETOOTH_DISABLED -> {
                try {
                    activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                    opened = true;
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    toast.accept("请在系统设置中打开蓝牙");
                    opened = false;
                }
            }
            case BLUETOOTH_PERMISSION_MISSING -> opened = VendorKeepAlive.openPackageApplicationDetails(
                    activity, activity.getPackageName(), "口袋车控", toast);
            default -> opened = openCompanion();
        }
        if (opened) review.begin(SETTINGS, signal, finding.stage());
    }

    private boolean openCompanion() {
        String pkg = diagnosis.quickActionPackage();
        if (finding.launchCompanion()) {
            try {
                Intent launcher = activity.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launcher != null) {
                    activity.startActivity(launcher);
                    return true;
                }
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // Some system companions only expose an app settings page.
            }
        }
        return VendorKeepAlive.openPackageApplicationDetails(activity, pkg, diagnosis.quickActionAppName(), toast);
    }

    private void collect() {
        checking = true;
        int request = ++generation;
        WearVersionTracker.Snapshot wear = app.wearVersionSnapshot();
        app.ioExecutor().execute(() -> {
            WearConnectionDiagnostics.RuntimeSnapshot snapshot;
            try {
                snapshot = WearConnectionDiagnostics.collectRuntimeSnapshot(app, wear);
            } catch (RuntimeException unavailable) {
                snapshot = null;
            }
            var result = snapshot;
            activity.runOnUiThread(() -> {
                if (closed || request != generation || activity.isDestroyed()) return;
                checking = false;
                facts = result;
                sync();
            });
        });
    }

    void sync() {
        sync(false);
    }

    private void sync(boolean recheck) {
        if (closed) return;
        boolean running = app.hasService();
        toggle.setText(running ? "停止穿戴通信" : "启动穿戴通信");
        toggle.setActivated(!running);
        check.setVisibility(running ? View.VISIBLE : View.GONE);
        if (!running) {
            reset();
            stage.setText("通信未启动");
            progress.setVisibility(View.GONE);
            devices.setVisibility(View.GONE);
            guidance.setVisibility(View.GONE);
            quickAction.setVisibility(View.GONE);
            authorize.setVisibility(View.GONE);
            return;
        }
        WearDeviceMode selected = app.wearDeviceMode();
        if (mode != selected) {
            reset();
            mode = selected;
            recheck = true;
        }
        long now = SystemClock.elapsedRealtime();
        signal = app.link.connectionSignal(mode, now);
        review.observe(signal);
        stage.removeCallbacks(expiry);
        if (signal.expiresAtMs() > now) stage.postDelayed(expiry, signal.expiresAtMs() - now);
        boolean authorizing = app.link.isAuthorizing();
        if (!authorizing && review.take(AUTHORIZATION)) recheck = true;
        if (recheck) collect();
        boolean canAuthorize = app.link.canAuthorize();
        authorize.setVisibility((mode.runsVela() || mode.runsHuawei()) && (canAuthorize || authorizing) ? View.VISIBLE : View.GONE);
        authorize.setEnabled(canAuthorize);
        authorize.setText(mode.runsHuawei()
                ? (authorizing ? "正在拉起华为运动健康授权…" : "授权华为穿戴通信")
                : (authorizing ? "正在等待小米运动健康授权…" : "授权小米设备通信"));
        check.setEnabled(!checking && !authorizing);
        check.setText(checking ? "检查中…" : "重新检查");
        quickAction.setEnabled(!checking && !authorizing);
        List<String> names = app.link.connectedDevices();
        show(devices, String.join("\n", names));
        if (checking && facts != null) return;
        if (facts == null) {
            stage.setText(checking ? "正在检查连接环境…" : "暂时无法读取连接环境，请重新检查");
            progress.setVisibility(View.GONE);
            guidance.setVisibility(View.GONE);
            quickAction.setVisibility(View.GONE);
            finding = null;
            return;
        }
        String raw = app.link.status();
        // A paired device or an old connection label is not a live application session.
        String status = !signal.confirmed() && WearableCardModel.isConnectedLinkStatus(raw, true) ? "" : raw;
        diagnosis = WearConnectionDiagnostics.evaluate(mode, true, app.link.velaNodeResult(),
                status, canAuthorize, authorizing, facts);
        finding = WearConnectionReview.finding(signal, facts, diagnosis);
        String comparison = review.comparison(signal, finding.stage());
        stage.setText(comparison.isEmpty() ? finding.stage() : comparison);
        show(progress, finding.detail());
        String hint = finding.guidance();
        String action = "";
        if (!signal.confirmed() && !signal.ambiguous()) {
            if (hint.isEmpty()) {
                hint = switch (status) {
                    case "", "等待手表连接（蓝牙直连）", "等待手表重连（蓝牙直连）", "等待穿戴连接（小米运动健康 / 蓝牙手表）" ->
                            "确认蓝牙已连接，再在穿戴设备上打开「腕上车控」。";
                    default -> WearDiagnostics.compactLinkStatus(status, true);
                };
            }
            action = switch (diagnosis.verdict()) {
                case BLUETOOTH_DISABLED -> "打开蓝牙设置";
                case BLUETOOTH_PERMISSION_MISSING -> "打开口袋车控权限设置";
                default -> diagnosis.quickActionPackage().isEmpty() ? ""
                        : finding.launchCompanion() ? "打开「" + diagnosis.quickActionAppName() + "」"
                        : diagnosis.quickActionButtonLabel();
            };
        }
        show(guidance, hint);
        show(quickAction, action);
    }

    private static void show(TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }
}
