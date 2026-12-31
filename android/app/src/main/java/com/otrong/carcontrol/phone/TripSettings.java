package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.EnumMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/**
 * Unified Shizuku booster settings dialog consolidating screen relay (locked offscreen & quiet bright-screen)
 * and network/background acceleration (weak Wi-Fi cellular routing, 10s idle exemption, post-control auto-freeze,
 * approach prewarm).
 */
final class TripSettings {
    static final String DIALOG_TITLE = "Shizuku 增强";

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final TripAssist trip;
    private final GarageApp app;
    private final String owner;
    private final EnumMap<TripPolicy.Feature, Switch> switches = new EnumMap<>(TripPolicy.Feature.class);
    private final LinearLayout content;
    private String wifi;
    private TripPolicy.NetworkMode mode;
    private TextView networkSummary;
    private Button allowedNetwork;
    private TextView protectedWifiHint;
    private Switch jumpToggle;
    private boolean pendingForegroundLaunchEnable;

    TripSettings(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.trip = app.trip;
        this.owner = app.activeVehicleId();
        this.content = ui.column();
        this.content.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(18));
        this.wifi = trip.text("wifi");
    }

    static String currentSummary(GarageApp app) {
        if (app == null || app.trip == null || app.actions == null) {
            return TripPolicy.shizukuSummary(false, false, TripPolicy.NetworkMode.OFF, false);
        }
        boolean jumpOn = app.actions.jump.enabled();
        boolean quietOn = app.trip.enabled(QUIET);
        TripPolicy.NetworkMode mode = app.trip.networkMode();
        boolean idleOn = app.trip.enabled(SYSTEM) && app.trip.enabled(IDLE);
        boolean freezeOn = app.trip.enabled(SYSTEM) && app.trip.enabled(FREEZE);
        return TripPolicy.shizukuSummary(jumpOn, quietOn, mode, idleOn, freezeOn);
    }

    void show() {
        show(null, null, null);
    }

    void show(BooleanSupplier foregroundLaunchDraft,
              Consumer<Boolean> syncForegroundLaunchDraft,
              Runnable onSaved) {
        if (owner.isEmpty() || app.needsBrandSelection()) {
            toast("请先选择座驾");
            return;
        }
        boolean initialForegroundAllowed = foregroundLaunchDraft != null
                ? foregroundLaunchDraft.getAsBoolean()
                : app.actions.confirmations.foregroundLaunchEnabled();
        pendingForegroundLaunchEnable = initialForegroundAllowed;
        buildUnifiedContent(syncForegroundLaunchDraft);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        var dialog = dialogs.builder()
                .setTitle(app.vehicleName() + " · " + DIALOG_TITLE)
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .show();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!valid()) return;
            if (checked(DISCONNECT)) {
                dialogs.builder()
                        .setTitle("允许更改整机网络？")
                        .setMessage("临时关闭 Wi-Fi 会影响整部手机。请避开投屏、车机互联和通话场景。若服务中断，可在本面板中检查恢复状态。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("允许并保存", (d, w) -> {
                            if (save(syncForegroundLaunchDraft, onSaved)) dialog.dismiss();
                        })
                        .show();
            } else if (save(syncForegroundLaunchDraft, onSaved)) {
                dialog.dismiss();
            }
        });
    }

    private void buildUnifiedContent(Consumer<Boolean> syncForegroundLaunchDraft) {
        ShizukuJump jump = app.actions.jump;
        hint("依赖 Android 14 及以上与 ADB 模式 Shizuku 授权。各功能按需独立开启，随时可在 Shizuku 撤销权限。");

        if (trip.bridge.pending() || trip.bridge.hasFrozenJournal()) {
            button("检查并恢复上次系统设置", () -> dialogs.builder()
                    .setTitle("恢复系统设置与解冻应用")
                    .setMessage("将撤销本应用登记的移动数据偏好、恢复 Wi-Fi，并将已自动冻结的官方车控应用恢复为正常启用状态。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("恢复", (d, w) -> {
                        trip.finish();
                        trip.bridge.recover(ok -> toast(ok ? "已请求恢复并解冻官方应用" : "请核对系统设置与应用状态"));
                    })
                    .show());
        }
        if (!TripBridge.available()) {
            button("申请 / 检查 Shizuku 授权", () -> jump.request(activity, this::toast, false));
        }

        ui.addSettingsRow(content, "检查运行环境", "核对 Shizuku、网络、待机分组与临时屏状态，不发送车控",
                this::runUnifiedEnvironmentCheck);

        // Section 1: Screen Relay
        sectionHeading("屏幕无感接力");
        if (app.brand.controls != null) {
            boolean brandRequiresJump = app.brand.controls.foregroundLaunch()
                    || app.brand.controls.hasActionLevelForegroundRules();
            LinearLayout jumpRow = ui.row();
            jumpRow.setGravity(Gravity.CENTER_VERTICAL);
            jumpRow.setMinimumHeight(ui.dp(49));
            TextView jumpTitle = ui.text("Shizuku 增强模式", 15, PhoneUiKit.INK, false);
            jumpTitle.setPaddingRelative(0, 0, ui.dp(12), 0);
            jumpRow.addView(jumpTitle, new LinearLayout.LayoutParams(0, -2, 1));
            jumpToggle = ui.styledSwitch("Shizuku 增强模式");
            jumpToggle.setChecked(jump.enabled());
            jumpRow.addView(jumpToggle);
            jumpRow.setOnClickListener(v -> jumpToggle.toggle());
            ui.add(content, jumpRow, 4);
            hint("锁屏息屏时用临时屏幕尝试跳转已授权动作，直控无需开启。保留原有确认，官方验证需本人完成。");

            LinearLayout quietRow = ui.row();
            quietRow.setGravity(Gravity.CENTER_VERTICAL);
            quietRow.setMinimumHeight(ui.dp(49));
            TextView quietTitle = ui.text("亮屏无打扰执行", 15, PhoneUiKit.INK, false);
            quietTitle.setPaddingRelative(0, 0, ui.dp(12), 0);
            quietRow.addView(quietTitle, new LinearLayout.LayoutParams(0, -2, 1));
            Switch quietSwitch = ui.styledSwitch("亮屏无打扰执行");
            quietSwitch.setChecked(trip.enabled(QUIET));
            quietRow.addView(quietSwitch);
            switches.put(QUIET, quietSwitch);
            quietRow.setOnClickListener(v -> {
                if (quietSwitch.isEnabled()) quietSwitch.toggle();
            });
            ui.add(content, quietRow, 4);
            TextView quietHint = ui.text("", 13, PhoneUiKit.MUTED, false);
            ui.add(content, quietHint, 2);

            TextView jumpStatus = ui.text("", 13, PhoneUiKit.MUTED, false);
            ui.add(content, jumpStatus, 4);

            String officialName = (app.brand.appName == null || app.brand.appName.isBlank())
                    ? "官方车控 App" : app.brand.appName;
            LinearLayout jumpPermBox = ui.column();
            button(jumpPermBox, "设置「口袋车控」锁屏显示 / 后台弹出权限",
                    () -> JumpPermissionInspector.openHostJumpPermissionSettings(activity, this::toast));
            if (!app.brand.packageName.isBlank()) {
                button(jumpPermBox, "设置「" + officialName + "」锁屏显示 / 后台弹出权限",
                        () -> JumpPermissionInspector.openTargetJumpPermissionSettings(
                                activity, app.brand.packageName, officialName, this::toast));
            }
            ui.add(content, jumpPermBox, 2);

            Runnable syncJumpSection = () -> {
                boolean jumpOn = jumpToggle.isChecked();
                boolean quietReady = pendingForegroundLaunchEnable && jumpOn;
                quietSwitch.setEnabled(quietReady);
                quietRow.setAlpha(quietReady ? 1f : 0.55f);
                quietHint.setText(quietReady
                        ? "手表和语音请求优先使用临时屏幕。不可用时不点按，系统仍可能切换前台。"
                        : "需同时开启「允许跳转官方 App 执行」和「Shizuku 增强模式」。");
                jumpStatus.setText(jump.status(
                        pendingForegroundLaunchEnable, jumpOn, brandRequiresJump, app.brand.appName));
                jumpPermBox.setVisibility((brandRequiresJump || jumpOn) ? View.VISIBLE : View.GONE);
            };
            syncJumpSection.run();

            jumpToggle.setOnCheckedChangeListener((btn, isChecked) -> {
                syncJumpSection.run();
                if (ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                        isChecked, pendingForegroundLaunchEnable)) {
                    dialogs.builder()
                            .setTitle(ForegroundLaunchPolicy.jumpForegroundLinkagePromptTitle())
                            .setMessage(ForegroundLaunchPolicy.jumpForegroundLinkagePromptMessage(
                                    brandRequiresJump, app.brand.appName, jump.prereqSnapshot()))
                            .setPositiveButton("同步勾选", (d, w) -> {
                                pendingForegroundLaunchEnable = true;
                                if (syncForegroundLaunchDraft != null) {
                                    syncForegroundLaunchDraft.accept(true);
                                }
                                syncJumpSection.run();
                            })
                            .setNegativeButton("暂不开启", (d, w) -> {
                                jumpToggle.setChecked(false);
                                syncJumpSection.run();
                            })
                            .setOnCancelListener(d -> {
                                jumpToggle.setChecked(false);
                                syncJumpSection.run();
                            })
                            .show();
                }
            });
        } else {
            hint("当前车型支持后台静默直控，无需开启临时屏幕接力；下方弱网与后台加速可直接独立启用。");
        }

        // Section 2: Weak Network & Background Acceleration
        sectionHeading("弱网与后台加速");
        boolean initialSystemOn = trip.enabled(SYSTEM);
        mode = initialSystemOn
                ? TripPolicy.NetworkMode.from(trip.enabled(PREFER), trip.enabled(DISCONNECT))
                : TripPolicy.NetworkMode.OFF;
        networkSummary = ui.addSettingsRow(content, "弱网路由模式", "", () -> {
            var modes = TripPolicy.NetworkMode.values();
            String[] labels = new String[modes.length];
            for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
            dialogs.builder()
                    .setTitle("弱网路由模式")
                    .setSingleChoiceItems(labels, mode.ordinal(), (d, i) -> {
                        mode = modes[i];
                        refreshNetworkSection();
                        d.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        allowedNetwork = wifiPicker(content);
        protectedWifiHint = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.add(content, protectedWifiHint, 2);

        Switch idleSwitch = option(content, IDLE, "控车短时省电豁免",
                "车控或刷新时为官方应用申请最长 10 秒后台联网豁免。",
                initialSystemOn && trip.enabled(IDLE));

        Switch freezeSwitch = null;
        if (app.brand.controls != null && !app.brand.packageName.isBlank()) {
            freezeSwitch = option(content, FREEZE, "控后自动冻结官方应用",
                    "控车或刷新完成 15 秒后自动冻结本车官方应用切断待机耗电，下次控车或靠近预热前自动解冻（启用官方钥匙通知直控或前台使用中自动跳过）。",
                    initialSystemOn && trip.enabled(FREEZE));
        }

        LinearLayout prepareRow = ui.row();
        prepareRow.setGravity(Gravity.CENTER_VERTICAL);
        prepareRow.setMinimumHeight(ui.dp(49));
        TextView prepareTitle = ui.text("靠近提前准备", 15, PhoneUiKit.INK, false);
        prepareTitle.setPaddingRelative(0, 0, ui.dp(12), 0);
        prepareRow.addView(prepareTitle, new LinearLayout.LayoutParams(0, -2, 1));
        Switch prepareSwitch = ui.styledSwitch("靠近提前准备");
        prepareSwitch.setChecked(trip.enabled(PREPARE));
        prepareRow.addView(prepareSwitch);
        switches.put(PREPARE, prepareSwitch);
        prepareRow.setOnClickListener(v -> {
            if (prepareSwitch.isEnabled()) prepareSwitch.toggle();
        });
        ui.add(content, prepareRow, 4);
        TextView prepareHint = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.add(content, prepareHint, 2);

        final Switch freezeToggleRef = freezeSwitch;
        Runnable syncPrepareRow = () -> {
            boolean freezeChecked = freezeToggleRef != null && freezeToggleRef.isChecked();
            boolean accelReady = mode != TripPolicy.NetworkMode.OFF || idleSwitch.isChecked() || freezeChecked;
            prepareSwitch.setEnabled(accelReady);
            prepareRow.setAlpha(accelReady ? 1f : 0.55f);
            prepareHint.setText(accelReady
                    ? "无感钥匙识别持续靠近或收到手表准备请求时提前预热网络并解冻官方应用，不执行解锁（与无感钥匙设置同步）。"
                    : "请先开启上方「弱网路由模式」、「控车短时省电豁免」或「控后自动冻结官方应用」。");
        };
        idleSwitch.setOnCheckedChangeListener((btn, checked) -> syncPrepareRow.run());
        if (freezeToggleRef != null) {
            freezeToggleRef.setOnCheckedChangeListener((btn, checked) -> syncPrepareRow.run());
        }

        Runnable originalRefresh = () -> {
            networkSummary.setText(mode.label + " · " + mode.detail);
            boolean strong = mode == TripPolicy.NetworkMode.STRONG;
            allowedNetwork.setVisibility(strong ? View.VISIBLE : View.GONE);
            int protectedCount = app.networkSuppressionSsids().size();
            if (strong) {
                protectedWifiHint.setText(protectedCount > 0
                        ? "家庭网络抑制列表中的 " + protectedCount + " 个 Wi-Fi 默认受保护，不会在强力模式下断开。"
                        : "强力模式仅在点击车控时对指定的弱 Wi-Fi 临时关闭。");
                protectedWifiHint.setVisibility(View.VISIBLE);
            } else {
                protectedWifiHint.setVisibility(View.GONE);
            }
            syncPrepareRow.run();
        };
        this.networkSectionRefresher = originalRefresh;
        refreshNetworkSection();

        button("查看 Shizuku 安装与使用指南", () -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuJump.GUIDE)));
            } catch (RuntimeException unavailable) {
                toast("请在口袋车控官网查看使用指南");
            }
        });
    }

    private Runnable networkSectionRefresher;

    private void refreshNetworkSection() {
        if (networkSectionRefresher != null) networkSectionRefresher.run();
    }

    private void runUnifiedEnvironmentCheck() {
        ShizukuJump jump = app.actions.jump;
        trip.check(detail -> {
            if (activity.isFinishing() || activity.isDestroyed() || !owner.equals(app.activeVehicleId())) {
                return;
            }
            boolean canTestDisplay = jump.readiness() == null
                    && jump.enabled()
                    && app.actions.confirmations.foregroundLaunchEnabled();
            var builder = dialogs.builder()
                    .setTitle("运行环境诊断")
                    .setMessage(detail)
                    .setPositiveButton("知道了", null);
            if (canTestDisplay) {
                builder.setNeutralButton("实测临时屏幕", (d, w) -> jump.check(this::toast));
            }
            builder.show();
        });
    }

    private void sectionHeading(String label) {
        TextView view = ui.text(label, 14, PhoneUiKit.INK, true);
        ui.add(content, view, 14);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void hint(String label) {
        ui.add(content, ui.text(label, 13, PhoneUiKit.MUTED, false), 4);
    }

    private Button button(String label, Runnable runnable) {
        return button(content, label, runnable);
    }

    private Button button(LinearLayout parent, String label, Runnable runnable) {
        Button b = ui.button(label, runnable, false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.add(parent, b, 7);
        return b;
    }

    private Switch option(LinearLayout parent, TripPolicy.Feature id, String label, String note, boolean initial) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(49));
        TextView title = ui.text(label, 15, PhoneUiKit.INK, false);
        title.setPaddingRelative(0, 0, ui.dp(12), 0);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = ui.styledSwitch(label);
        toggle.setChecked(initial);
        row.addView(toggle);
        switches.put(id, toggle);
        row.setOnClickListener(v -> toggle.toggle());
        ui.add(parent, row, 4);
        if (!note.isEmpty()) ui.add(parent, ui.text(note, 13, PhoneUiKit.MUTED, false), 2);
        return toggle;
    }

    private Button wifiPicker(LinearLayout parent) {
        String label = "允许断开的网络";
        String missing = label + " · 未指定", assigned = label + " · 已指定";
        Button select = button(parent, wifi.isEmpty() ? missing : assigned, () -> {});
        select.setOnClickListener(v -> {
            if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, 7623);
                toast("识别网络名需要精确位置权限。授权后请再次选择网络");
                return;
            }
            String name = NetworkSuppressionGate.readCurrentSsid(app);
            var builder = dialogs.builder().setTitle(label).setMessage(name.isEmpty()
                    ? "请连接目标 Wi-Fi，并确认定位权限与位置服务已开启。" : "使用当前连接的「" + name + "」？网络名只保存在本机。")
                    .setNegativeButton("取消", null).setNeutralButton("移除", (d, w) -> {
                        wifi = "";
                        select.setText(missing);
                    });
            if (!name.isEmpty()) builder.setPositiveButton("指定当前网络", (d, w) -> {
                wifi = name;
                select.setText(assigned);
            });
            builder.show();
        });
        return select;
    }

    private boolean checked(TripPolicy.Feature id) {
        if (id == PREFER) return mode == TripPolicy.NetworkMode.SMART;
        if (id == DISCONNECT) return mode == TripPolicy.NetworkMode.STRONG;
        if (id == SYSTEM) {
            return TripPolicy.hasSystemAcceleration(
                    checked(PREFER), checked(DISCONNECT), checked(IDLE), checked(FREEZE));
        }
        Switch s = switches.get(id);
        return s != null && s.isEnabled() && s.isChecked();
    }

    private boolean valid() {
        if (!owner.equals(app.activeVehicleId())) {
            toast("座驾已切换，请重新打开设置");
            return false;
        }
        if (checked(DISCONNECT) && (wifi.isEmpty()
                || NetworkSuppressionGate.matchesNetwork(wifi, app.networkSuppressionSsids()))) {
            toast("请选择允许断开的 Wi-Fi，避开家庭网络保护列表");
            return false;
        }
        return true;
    }

    private boolean save(Consumer<Boolean> syncForegroundLaunchDraft, Runnable onSaved) {
        if (!valid()) return false;
        boolean systemOn = checked(SYSTEM);
        boolean freezeOn = systemOn && checked(FREEZE);
        var edit = trip.prefs.edit();
        edit.putBoolean(trip.key(SYSTEM.name()), systemOn)
                .putBoolean(trip.key(PREFER.name()), checked(PREFER))
                .putBoolean(trip.key(DISCONNECT.name()), checked(DISCONNECT))
                .putBoolean(trip.key(IDLE.name()), checked(IDLE))
                .putBoolean(trip.key(FREEZE.name()), freezeOn)
                .putBoolean(trip.key(PREPARE.name()), systemOn && checked(PREPARE))
                .putString(trip.key("wifi"), wifi);
        if (switches.containsKey(QUIET)) {
            edit.putBoolean(trip.key(QUIET.name()), checked(QUIET));
        }
        edit.apply();

        if (!freezeOn && trip.bridge.hasFrozenJournal()) {
            trip.bridge.unfreezeJournaledIfAny(null);
        }
        if (!systemOn || !checked(PREPARE) || mode != null) {
            trip.stopResources();
        }

        boolean jumpChecked = false;
        if (jumpToggle != null) {
            jumpChecked = jumpToggle.isChecked();
            app.actions.jump.enable(jumpChecked);
            if (jumpChecked && pendingForegroundLaunchEnable
                    && !app.actions.confirmations.foregroundLaunchEnabled()) {
                app.actions.confirmations.setForegroundLaunchEnabled(true);
                if (syncForegroundLaunchDraft != null) {
                    syncForegroundLaunchDraft.accept(true);
                }
            }
        }

        trip.reload();
        if (jumpChecked) {
            app.actions.jump.request(activity, this::toast, true);
        } else if (systemOn && !TripBridge.available()) {
            app.actions.jump.request(activity, this::toast, false);
        }

        if (jumpChecked && !pendingForegroundLaunchEnable) {
            toast("提示：「允许跳转官方 App 执行」仍处于关闭状态，跳转类指令将被拦截");
        } else {
            toast("已保存 Shizuku 增强设置");
        }
        if (onSaved != null) onSaved.run();
        return true;
    }
}
