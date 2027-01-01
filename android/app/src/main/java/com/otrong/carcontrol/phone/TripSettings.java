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
    static final int WIFI_LOCATION_PERMISSION_REQUEST =
            MainActivityRequestCodes.TRIP_WIFI_LOCATION_PERMISSION_REQUEST;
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
        this.content.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(14));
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
        boolean blindVolOn = ShizukuVolumeKeyController.isEnabled(app)
                && ShizukuVolumeKeyController.isShizukuReady();
        return TripPolicy.shizukuSummary(jumpOn, quietOn, mode, idleOn, freezeOn, blindVolOn);
    }

    static String compactPrereqBannerSummary(ShizukuJump.PrereqSnapshot snap,
                                             boolean foregroundSwitchChecked,
                                             boolean jumpSwitchChecked,
                                             boolean brandRequiresJump) {
        ShizukuJump.State state = snap == null ? ShizukuJump.State.ERROR : snap.state();
        if (state == ShizukuJump.State.NOT_INSTALLED) {
            return "Shizuku 未安装 · 需 Android 14+ 无线调试启动";
        }
        if (state == ShizukuJump.State.NOT_RUNNING) {
            return "Shizuku 未运行 · 请打开 Shizuku 启动服务";
        }
        if (state == ShizukuJump.State.UNAUTHORIZED) {
            return "Shizuku 未授权 · 请允许口袋车控访问";
        }
        if (state != ShizukuJump.State.READY) {
            return "Shizuku 状态：" + state.shortLabel();
        }
        if (jumpSwitchChecked && !foregroundSwitchChecked && brandRequiresJump) {
            return "Shizuku 已就绪 · 需同步开启「允许跳转官方 App 执行」";
        }
        return "Shizuku 已就绪 · 点此核对运行环境与临时屏";
    }

    static String compactPrereqBannerAction(ShizukuJump.PrereqSnapshot snap) {
        return compactPrereqBannerAction(snap, true, false, false);
    }

    static String compactPrereqBannerAction(ShizukuJump.PrereqSnapshot snap,
                                            boolean foregroundSwitchChecked,
                                            boolean jumpSwitchChecked,
                                            boolean brandRequiresJump) {
        ShizukuJump.State state = snap == null ? ShizukuJump.State.ERROR : snap.state();
        if (state == ShizukuJump.State.UNAUTHORIZED) return "去授权 ›";
        if (state == ShizukuJump.State.NOT_INSTALLED) return "使用指南 ›";
        if (state == ShizukuJump.State.NOT_RUNNING) return "环境体检 ›";
        if (state == ShizukuJump.State.READY && jumpSwitchChecked && !foregroundSwitchChecked && brandRequiresJump) {
            return "一键开启 ›";
        }
        return "环境体检 ›";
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
        boolean brandRequiresJump = ForegroundLaunchPolicy.brandRequiresForegroundJump(app.brand);

        // Unified top status & quick action banner (replaces multi-row buttons + middle jumpStatus wall)
        PhoneUiKit.HealthStatusBanner statusBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(content, statusBanner.root, 0);

        final Runnable[] refreshSectionRef = new Runnable[1];
        Runnable syncTopBanner = () -> {
            ShizukuJump.PrereqSnapshot snap = jump.prereqSnapshot();
            boolean jumpChecked = jumpToggle != null && jumpToggle.isChecked();
            boolean ready = snap.isReady() && (!jumpChecked || pendingForegroundLaunchEnable || !brandRequiresJump);
            PhoneUiKit.StatusTone tone = ready
                    ? PhoneUiKit.StatusTone.READY
                    : (snap.state() == ShizukuJump.State.READY
                            ? PhoneUiKit.StatusTone.WARNING
                            : PhoneUiKit.StatusTone.INFO);
            String summary = compactPrereqBannerSummary(
                    snap, pendingForegroundLaunchEnable, jumpChecked, brandRequiresJump);
            String actionLabel = compactPrereqBannerAction(
                    snap, pendingForegroundLaunchEnable, jumpChecked, brandRequiresJump);
            Runnable action = () -> {
                if (snap.state() == ShizukuJump.State.UNAUTHORIZED) {
                    jump.request(activity, this::toast, false);
                } else if (snap.state() == ShizukuJump.State.NOT_INSTALLED) {
                    openShizukuGuide();
                } else if (snap.state() == ShizukuJump.State.READY
                        && jumpChecked && !pendingForegroundLaunchEnable && brandRequiresJump) {
                    pendingForegroundLaunchEnable = true;
                    if (syncForegroundLaunchDraft != null) {
                        syncForegroundLaunchDraft.accept(true);
                    }
                    if (refreshSectionRef[0] != null) refreshSectionRef[0].run();
                    toast("已同步开启「允许跳转官方 App 执行」，点击右下角「保存」生效");
                } else {
                    runUnifiedEnvironmentCheck();
                }
            };
            statusBanner.update(tone, summary, actionLabel, action);
        };

        if (trip.bridge.pending() || trip.bridge.hasFrozenJournal()) {
            String recoverSummary = trip.bridge.hasFrozenJournal() && !trip.bridge.pending()
                    ? "检测到官方车控应用仍处于自动冻结状态"
                    : "检测到上次临时网络接管或应用冻结尚未复位";
            PhoneUiKit.HealthStatusBanner recoverBanner = ui.healthStatusBanner(
                    PhoneUiKit.StatusTone.WARNING,
                    recoverSummary,
                    "立即恢复 ›",
                    () -> dialogs.builder()
                            .setTitle("恢复系统设置与解冻应用")
                            .setMessage("将撤销本应用登记的移动数据偏好、恢复 Wi-Fi，并将已自动冻结的官方车控应用恢复为正常启用状态。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("恢复", (d, w) -> {
                                trip.finish();
                                trip.bridge.recover(ok -> toast(ok ? "已请求恢复并解冻官方应用" : "请核对系统设置与应用状态"));
                            })
                            .show());
            ui.add(content, recoverBanner.root, 8);
        }

        // Section 1: Screen Relay
        sectionHeading("屏幕无感接力");
        if (app.brand.controls != null) {
            PhoneUiKit.CompactSwitchRow jumpRow = ui.compactSwitchRow(
                    "Shizuku 增强模式",
                    brandRequiresJump
                            ? "锁屏息屏时通过临时屏幕无感接力控车"
                            : "纯后台直控车型无需开启，保持关闭即可静默控车",
                    jump.enabled(),
                    () -> showInfoDialog("Shizuku 增强与前置核对",
                            jump.status(pendingForegroundLaunchEnable,
                                    jumpToggle != null && jumpToggle.isChecked(),
                                    brandRequiresJump,
                                    app.brand.appName)));
            jumpToggle = jumpRow.toggle;
            ui.add(content, jumpRow.root, 2);

            PhoneUiKit.CompactSwitchRow quietRow = ui.compactSwitchRow(
                    "亮屏无打扰执行",
                    "",
                    trip.enabled(QUIET),
                    () -> showInfoDialog("亮屏无打扰执行",
                            "开启后手表与语音在手机亮屏期间触发跳转控车时，优先在后台临时屏幕完成点击，减少切走当前前台界面的打扰。"));
            switches.put(QUIET, quietRow.toggle);
            ui.add(content, quietRow.root, 2);

            String officialName = (app.brand.appName == null || app.brand.appName.isBlank())
                    ? "官方车控 App" : app.brand.appName;
            LinearLayout jumpPermBox = ui.column();
            LinearLayout permHeader = ui.row();
            permHeader.addView(ui.text("双端锁屏显示与后台弹出权限", 12, PhoneUiKit.MUTED, false),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            permHeader.addView(ui.actionCapsule("完整核对单", () -> showInfoDialog(
                    "全前置核对清单",
                    jump.status(pendingForegroundLaunchEnable,
                            jumpToggle != null && jumpToggle.isChecked(),
                            brandRequiresJump,
                            app.brand.appName))));
            ui.add(jumpPermBox, permHeader, 0);

            LinearLayout permChipsRow = ui.row();
            TextView hostChip = ui.inlineValueChip("口袋车控权限 ›",
                    () -> JumpPermissionInspector.openHostJumpPermissionSettings(activity, this::toast));
            permChipsRow.addView(hostChip, new LinearLayout.LayoutParams(0, -2, 1f));
            if (!app.brand.packageName.isBlank()) {
                TextView targetChip = ui.inlineValueChip(officialName + "权限 ›",
                        () -> JumpPermissionInspector.openTargetJumpPermissionSettings(
                                activity, app.brand.packageName, officialName, this::toast));
                LinearLayout.LayoutParams targetLp = new LinearLayout.LayoutParams(0, -2, 1f);
                targetLp.setMarginStart(ui.dp(8));
                permChipsRow.addView(targetChip, targetLp);
            }
            ui.add(jumpPermBox, permChipsRow, 6);
            ui.add(content, jumpPermBox, 6);

            Runnable syncJumpSection = () -> {
                boolean jumpOn = jumpToggle.isChecked();
                boolean quietReady = pendingForegroundLaunchEnable && jumpOn;
                quietRow.setEnabledState(quietReady);
                quietRow.setSubtitle(quietReady
                        ? "亮屏触发时优先走后台临时屏，减少打断当前界面"
                        : "需同时开启「允许跳转官方 App」与「Shizuku 增强模式」");
                jumpPermBox.setVisibility((brandRequiresJump || jumpOn) ? View.VISIBLE : View.GONE);
                syncTopBanner.run();
            };
            refreshSectionRef[0] = syncJumpSection;
            syncJumpSection.run();

            jumpToggle.setOnCheckedChangeListener((btn, isChecked) -> {
                syncJumpSection.run();
                if (ForegroundLaunchPolicy.shouldShowSilentBrandDirectControlNoticeOnJumpEnable(
                        app.brand, isChecked)) {
                    jumpToggle.setChecked(false);
                    syncJumpSection.run();
                    showInfoDialog(
                            ForegroundLaunchPolicy.silentBrandDirectControlNoticeTitle(),
                            ForegroundLaunchPolicy.silentBrandDirectControlNoticeMessage(app.brand.appName));
                    return;
                }
                if (ForegroundLaunchPolicy.shouldPromptForegroundLinkageOnJumpEnable(
                        app.brand, isChecked, pendingForegroundLaunchEnable)) {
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
            hint("当前车型原生支持后台静默直控，无需开启跳转或临时屏接力；下方弱网加速与熄屏音量键盲操仍可独立开启使用。");
            syncTopBanner.run();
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
        protectedWifiHint = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(content, protectedWifiHint, 3);

        Switch idleSwitch = option(content, IDLE, "控车短时省电豁免",
                "控车或刷新时申请最长 10 秒后台联网豁免",
                initialSystemOn && trip.enabled(IDLE));

        Switch freezeSwitch = null;
        if (app.brand.controls != null && !app.brand.packageName.isBlank()) {
            PhoneUiKit.CompactSwitchRow freezeRow = ui.compactSwitchRow(
                    "控后自动冻结官方应用",
                    "控完 15 秒自动冻结官方应用省电，控前或靠近自动解冻",
                    initialSystemOn && trip.enabled(FREEZE),
                    () -> showInfoDialog("控后自动冻结官方应用",
                            "控车或刷新完成 15 秒后自动冻结本车官方应用切断待机耗电，下次控车或靠近预热前自动解冻（启用官方钥匙通知直控或前台使用中自动跳过）。"));
            switches.put(FREEZE, freezeRow.toggle);
            ui.add(content, freezeRow.root, 4);
            freezeSwitch = freezeRow.toggle;
        }

        PhoneUiKit.CompactSwitchRow prepareRow = ui.compactSwitchRow(
                "靠近提前准备",
                "",
                trip.enabled(PREPARE),
                () -> showInfoDialog("靠近提前准备",
                        "无感钥匙识别持续靠近或收到穿戴准备请求时提前预热移动数据网络并解冻官方应用，不执行解锁（与无感钥匙中的同名开关实时同步）。"));
        switches.put(PREPARE, prepareRow.toggle);
        ui.add(content, prepareRow.root, 2);

        final Switch freezeToggleRef = freezeSwitch;
        Runnable syncPrepareRow = () -> {
            boolean freezeChecked = freezeToggleRef != null && freezeToggleRef.isChecked();
            boolean accelReady = mode != TripPolicy.NetworkMode.OFF || idleSwitch.isChecked() || freezeChecked;
            prepareRow.setEnabledState(accelReady);
            prepareRow.setSubtitle(accelReady
                    ? "持续靠近或穿戴唤起时提前预热网络并解冻应用"
                    : "需先开启弱网路由、省电豁免或控后自动冻结");
        };
        idleSwitch.setOnCheckedChangeListener((btn, checked) -> syncPrepareRow.run());
        if (freezeToggleRef != null) {
            freezeToggleRef.setOnCheckedChangeListener((btn, checked) -> syncPrepareRow.run());
        }

        this.networkSectionRefresher = () -> {
            networkSummary.setText(mode.label + " · " + mode.detail);
            boolean strong = mode == TripPolicy.NetworkMode.STRONG;
            allowedNetwork.setVisibility(strong ? View.VISIBLE : View.GONE);
            int protectedCount = app.networkSuppressionSsids().size();
            if (strong) {
                protectedWifiHint.setText(protectedCount > 0
                        ? "家庭网络抑制中的 " + protectedCount + " 个 Wi-Fi 自动受保护不断开"
                        : "仅在点击车控瞬间对指定的弱 Wi-Fi 临时切换");
                protectedWifiHint.setVisibility(View.VISIBLE);
            } else {
                protectedWifiHint.setVisibility(View.GONE);
            }
            syncPrepareRow.run();
        };
        refreshNetworkSection();

        // Section 3: Pocket Screen-Off Physical Volume Key Blind Control (synced with 无感钥匙)
        sectionHeading("熄屏实体键盲操");
        TextView[] blindVolRowRef = new TextView[1];
        Runnable syncBlindVolRow = () -> {
            if (blindVolRowRef[0] != null) {
                blindVolRowRef[0].setText(ShizukuVolumeKeyController.formatSettingsRowSubtitle(
                        ShizukuVolumeKeyController.isEnabled(app),
                        ShizukuVolumeKeyController.isShizukuReady(),
                        ShizukuVolumeKeySettingsDialog.isProximityMonitoringActive(app),
                        ShizukuVolumeKeyController.getDoubleBlindAction(app),
                        ShizukuVolumeKeyController.getTripleBlindAction(app)));
            }
        };
        blindVolRowRef[0] = ui.addSettingsRow(
                content,
                ShizukuVolumeKeyController.SETTINGS_ROW_TITLE,
                "",
                () -> ShizukuVolumeKeySettingsDialog.show(activity, app, dialogs, syncBlindVolRow, null));
        syncBlindVolRow.run();

        LinearLayout footerRow = ui.row();
        footerRow.addView(ui.text("Android 14+ · 随时可在 Shizuku 撤销授权", 12, PhoneUiKit.MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        footerRow.addView(ui.actionCapsule("安装与使用指南 ↗", this::openShizukuGuide));
        ui.add(content, footerRow, 10);
    }

    private void openShizukuGuide() {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuJump.GUIDE)));
        } catch (RuntimeException unavailable) {
            toast("请在口袋车控官网查看使用指南");
        }
    }

    private void showInfoDialog(String title, String detail) {
        dialogs.builder()
                .setTitle(title)
                .setMessage(detail)
                .setPositiveButton("知道了", null)
                .show();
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
        ui.add(content, view, 12);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void hint(String label) {
        ui.add(content, ui.text(label, 12, PhoneUiKit.MUTED, false), 4);
    }

    private Button button(LinearLayout parent, String label, Runnable runnable) {
        Button b = ui.button(label, runnable, false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.add(parent, b, 6);
        return b;
    }

    private Switch option(LinearLayout parent, TripPolicy.Feature id, String label, String note, boolean initial) {
        PhoneUiKit.CompactSwitchRow row = ui.compactSwitchRow(label, note, initial, null);
        switches.put(id, row.toggle);
        ui.add(parent, row.root, 4);
        return row.toggle;
    }

    private Button wifiPicker(LinearLayout parent) {
        String label = "允许断开的网络";
        String missing = label + " · 未指定", assigned = label + " · 已指定";
        Button select = button(parent, wifi.isEmpty() ? missing : assigned, () -> {});
        select.setOnClickListener(v -> {
            if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, WIFI_LOCATION_PERMISSION_REQUEST);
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

        if (ForegroundLaunchPolicy.shouldWarnMissingForegroundLaunchOnSave(
                app.brand, jumpChecked, pendingForegroundLaunchEnable)) {
            toast("提示：「允许跳转官方 App 执行」仍处于关闭状态，跳转类指令将被拦截");
        } else {
            toast("已保存 Shizuku 增强设置");
        }
        if (onSaved != null) onSaved.run();
        return true;
    }
}
