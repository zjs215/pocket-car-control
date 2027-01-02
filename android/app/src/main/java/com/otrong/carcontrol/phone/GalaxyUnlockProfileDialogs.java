package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.handheld.SuperSwitchDrawables;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

final class GalaxyUnlockProfileDialogs {
    static final int LOCATION_REQUEST = MainActivityRequestCodes.PROXIMITY_LOCATION_PERMISSION_REQUEST;
    static final String PREFERENCES_DIALOG_TITLE = "测距、防误触与反馈";
    private static final String[] DAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final GalaxyUnlockProfiles profiles;
    private final Runnable onChanged;
    private final boolean galaxy;
    private final boolean generic;
    private final String genericUtilityLabel;
    private final Runnable reviewVehicle;
    private final Runnable keyUtility;
    private final BooleanSupplier officialWakeEnabled;
    private final Consumer<Boolean> setOfficialWakeEnabled;
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private final List<Integer> liveRssiWindow = new ArrayList<>();
    private BluetoothLeScanner liveCalibScanner;
    private ScanCallback liveCalibCallback;
    private GalaxyConnectedRssi liveCalibConnectedRssi;
    private long lastLiveBroadcastAtMs = -1L;
    private Runnable livePollTick;
    private Runnable afterLocationPermission;
    private int listScrollY;

    GalaxyUnlockProfileDialogs(Activity activity, ThemeDialogs dialogs, GalaxyUnlockProfiles profiles, Runnable onChanged,
                              boolean galaxy, Runnable reviewVehicle, Runnable keyUtility,
                              BooleanSupplier officialWakeEnabled, Consumer<Boolean> setOfficialWakeEnabled) {
        this(activity, dialogs, profiles, onChanged, galaxy, false, "",
                reviewVehicle, keyUtility, officialWakeEnabled, setOfficialWakeEnabled);
    }

    static GalaxyUnlockProfileDialogs forGeneric(Activity activity, ThemeDialogs dialogs,
                                                 GalaxyUnlockProfiles profiles, Runnable onChanged,
                                                 String brandName, Runnable configureKey, Runnable openOfficialApp) {
        return new GalaxyUnlockProfileDialogs(activity, dialogs, profiles, onChanged, false, true,
                "打开" + brandName + " App", configureKey, openOfficialApp, () -> false, enabled -> {});
    }

    private GalaxyUnlockProfileDialogs(Activity activity, ThemeDialogs dialogs, GalaxyUnlockProfiles profiles,
                                       Runnable onChanged, boolean galaxy, boolean generic, String genericUtilityLabel,
                                       Runnable reviewVehicle, Runnable keyUtility,
                                       BooleanSupplier officialWakeEnabled, Consumer<Boolean> setOfficialWakeEnabled) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.profiles = profiles;
        this.onChanged = onChanged;
        this.galaxy = galaxy;
        this.generic = generic;
        this.genericUtilityLabel = genericUtilityLabel;
        this.reviewVehicle = reviewVehicle;
        this.keyUtility = keyUtility;
        this.officialWakeEnabled = officialWakeEnabled;
        this.setOfficialWakeEnabled = setOfficialWakeEnabled;
    }

    AlertDialog show() {
        LinearLayout content = column();
        LinearLayout fallback = surface();
        LinearLayout fallbackRow = row();
        LinearLayout fallbackEdit = group();
        add(fallbackEdit, label("未匹配地点或时段时使用", 16, true, dialogs.palette().ink()), 0);
        add(fallbackEdit, label(actionsLabel(profiles.defaults())), 3);
        add(fallbackEdit, summary("编辑  ›"), 7);
        fallbackRow.addView(fallbackEdit, new LinearLayout.LayoutParams(0, -2, 1));
        add(fallback, fallbackRow, 0);
        add(content, heading("默认方案"), 0);
        add(content, fallback, 8);

        List<GalaxyUnlockProfiles.Profile> places = profiles.profiles();
        TextView enabledCount = summary("");
        LinearLayout placesTitle = row();
        placesTitle.addView(heading("地点方案"), new LinearLayout.LayoutParams(0, -2, 1));
        placesTitle.addView(enabledCount);
        add(content, placesTitle, 20);
        if (places.isEmpty()) {
            LinearLayout empty = surface();
            add(empty, label("支持按地点排除暂停（如在家免打扰）或设置专属距离与时段。"), 0);
            add(content, empty, 8);
        } else {
            updateEnabledCount(enabledCount);
        }

        ScrollView scroll = scroll(content);
        AlertDialog list = planDialog("自动车锁方案").setView(scroll).setNegativeButton("关闭", null)
                .setPositiveButton("新建方案", (dialog, which) -> {
                    listScrollY = scroll.getScrollY();
                    editProfile(null);
                }).show();
        clickable(fallbackEdit, () -> {
            listScrollY = scroll.getScrollY();
            list.dismiss();
            editDefault();
        });
        for (var profile : places) {
            add(content, profileRow(profile, enabledCount, () -> {
                listScrollY = scroll.getScrollY();
                list.dismiss();
            }), 8);
        }
        LinearLayout key = surface();
        add(key, heading("车辆与权限"), 0);
        if (reviewVehicle != null) {
            add(key, button(generic ? "配置无感钥匙" : "核对车机", () -> {
                list.dismiss();
                reviewVehicle.run();
            }), 6);
        }
        String utilityText = generic ? genericUtilityLabel : (galaxy ? "通知授权" : "打开领克 App");
        add(key, button(utilityText, keyUtility), 6);
        if (galaxy) {
            add(key, summary("开启官方 App 常驻钥匙通知与通知使用权后，靠近优先走本地蓝牙秒解。"), 3);
        }
        add(content, key, 18);

        scroll.post(() -> scroll.scrollTo(0, listScrollY));
        return list;
    }

    AlertDialog showPreferences(Runnable openShizukuSettings) {
        GarageApp app = (GarageApp) activity.getApplication();
        LinearLayout content = column();

        // Group 1: Ranging & Response Cadence
        add(content, heading("测距与响应档位"), 0);
        LinearLayout rangingCard = surface();
        Switch priorityToggle = addActionToggleWithInfo(
                rangingCard,
                "锁屏靠近优先",
                "锁屏走近爱车时自动加快测距响应，关闭则均衡省电",
                app.lockedApproachPriority(),
                () -> showQuickInfo("锁屏靠近优先",
                        "锁屏返车过渡区每 0.5–1 秒测距，检出靠近趋势时短时提速至 0.25 秒（全局生效；关闭则采用均衡省电测距）。"));
        priorityToggle.setOnCheckedChangeListener((view, enabled) -> {
            app.setLockedApproachPriority(enabled);
            onChanged.run();
        });

        if (!generic) {
            Switch wake = addActionToggleWithInfo(
                    rangingCard,
                    "允许唤醒官方钥匙",
                    "必要时协同唤醒官方钥匙连接以提升近车响应",
                    officialWakeEnabled.getAsBoolean(),
                    null);
            wake.setEnabled(reviewVehicle != null);
            wake.setOnCheckedChangeListener((view, enabled) -> {
                setOfficialWakeEnabled.accept(enabled);
                onChanged.run();
            });
        } else {
            addGenericProbeSensitivitySettings(rangingCard, app);
        }

        if (app.trip != null && app.trip.current()) {
            boolean accelReady = app.trip.hasSystemAcceleration();
            Switch prepareToggle = addActionToggleWithInfo(
                    rangingCard,
                    "靠近提前准备",
                    accelReady
                            ? "识别持续靠近或穿戴唤起时提前预热移动网络"
                            : "需先在「Shizuku 增强」启用弱网路由或省电豁免",
                    accelReady && app.trip.enabled(TripPolicy.Feature.PREPARE),
                    null);
            prepareToggle.setEnabled(accelReady);
            prepareToggle.setOnCheckedChangeListener((view, enabled) -> {
                app.trip.prefs.edit().putBoolean(app.trip.key(TripPolicy.Feature.PREPARE.name()), enabled).apply();
                if (!enabled) app.trip.stopResources();
                app.trip.reload();
                onChanged.run();
            });
            if (!accelReady && openShizukuSettings != null) {
                TextView jumpLink = buildCompactLinkPill("去开启 Shizuku 弱网加速 ›", openShizukuSettings);
                add(rangingCard, jumpLink, 4);
            }
        }
        add(content, rangingCard, 8);

        // Group 2: Anti-Mistrigger & Dwell Protection
        add(content, heading("防误触与驻留保护"), 16);
        LinearLayout guardCard = surface();
        addNetworkSuppressionSection(guardCard, app);
        Switch charging = addActionToggleWithInfo(
                guardCard,
                "手机充电时暂停自动解闭锁",
                "居家或车内插线充电期间暂停自动触发",
                app.pauseKeyWhileCharging(),
                null);
        charging.setOnCheckedChangeListener((view, enabled) -> {
            app.setPauseKeyWhileCharging(enabled);
            onChanged.run();
        });
        addWashSettings(guardCard, app);
        add(content, guardCard, 8);

        // Group 3: Unlock Feedback & Progressive Blind Volume Control (single compact card)
        add(content, heading("控锁回执与盲操"), 16);
        LinearLayout feedbackCard = surface();
        boolean hasTripFeedback = app.trip != null && app.trip.current();
        if (hasTripFeedback) {
            Switch vibrateToggle = addActionToggleWithInfo(
                    feedbackCard,
                    "解锁回读后轻震",
                    "官方卡片确认达到解锁状态时手机短震提醒",
                    app.trip.enabled(TripPolicy.Feature.VIBRATE),
                    () -> showQuickInfo("解锁回读后轻震",
                            "仅在官方卡片回读确认达到解锁状态时短震一次（75 毫秒），无需开启 Shizuku。"));
            vibrateToggle.setOnCheckedChangeListener((view, enabled) -> {
                app.trip.prefs.edit().putBoolean(app.trip.key(TripPolicy.Feature.VIBRATE.name()), enabled).apply();
                app.trip.reload();
                onChanged.run();
            });
            View blindDivider = new View(dialogs.context());
            blindDivider.setBackgroundColor(MiuixUiPrimitives.isDayPalette(dialogs.palette()) ? 0x140F172A : 0x1FFFFFFF);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
            divLp.topMargin = dp(6);
            divLp.bottomMargin = dp(4);
            feedbackCard.addView(blindDivider, divLp);
        }
        Runnable[] refreshBlindRef = new Runnable[1];
        ShizukuVolumeKeySettingsDialog.populateInteractiveBody(
                activity, app, dialogs, feedbackCard, true, onChanged, openShizukuSettings, null, refreshBlindRef);
        add(content, feedbackCard, 8);

        ScrollView scroll = scroll(content);
        AlertDialog dialog = planDialog(PREFERENCES_DIALOG_TITLE + " · " + app.vehicleName())
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
        return dialog;
    }

    private void addGenericProbeSensitivitySettings(LinearLayout parent, GarageApp app) {
        GenericKeyProbePolicy.Sensitivity[] modes = GenericKeyProbePolicy.Sensitivity.values();
        String[] options = {
                "智能双模（推荐） · 芯片白名单守候 + 靠近快探",
                "高灵敏常驻 · 高频探测（适配静默加密车钥匙熄屏秒解）",
                "省电优先 · 仅依靠广播与亮屏短时探测"
        };
        LinearLayout line = row();
        line.setMinimumHeight(dp(46));
        LinearLayout left = column();
        LinearLayout titleRow = row();
        titleRow.addView(label("连接探测灵敏度", 14, true, dialogs.palette().ink()),
                new LinearLayout.LayoutParams(-2, -2));
        TextView infoBtn = buildMiniInfoBadge("连接探测灵敏度", () -> showQuickInfo("连接探测灵敏度",
                "针对配对后空闲不发广播的加密车钥匙（如红旗等），「智能双模」通过蓝牙芯片白名单兼顾熄屏秒连与待机省电；若实车熄屏走近响应偏慢，可切换至「高灵敏常驻」。"));
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(-2, -2);
        infoLp.setMarginStart(dp(5));
        titleRow.addView(infoBtn, infoLp);
        add(left, titleRow, 0);
        add(left, label("兼顾熄屏走近秒连与日常待机省电", 12, false, dialogs.palette().muted()), 1);
        line.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView modeChip = buildCompactLinkPill("", null);
        Runnable render = () -> modeChip.setText(app.genericKey.probeSensitivity().label + " ▾");
        Runnable openPicker = () -> {
            int selected = 0;
            GenericKeyProbePolicy.Sensitivity current = app.genericKey.probeSensitivity();
            for (int i = 0; i < modes.length; i++) {
                if (modes[i] == current) selected = i;
            }
            planDialog("连接探测灵敏度").setSingleChoiceItems(options, selected, (dialog, index) -> {
                app.genericKey.setProbeSensitivity(modes[index]);
                render.run();
                onChanged.run();
                dialog.dismiss();
            }).setNegativeButton("取消", null).show();
        };
        modeChip.setOnClickListener(v -> openPicker.run());
        line.setOnClickListener(v -> openPicker.run());
        render.run();
        line.addView(modeChip, new LinearLayout.LayoutParams(-2, -2));
        add(parent, line, 6);
    }

    private void addWashSettings(LinearLayout parent, GarageApp app) {
        GalaxyWashMode wash = app.washMode;
        int[] values = {15, 30, 60, 0};
        String[] options = {"15 分钟", "30 分钟", "60 分钟", "手动恢复"};

        LinearLayout headerLine = row();
        headerLine.addView(label("洗车与驻留暂停", 14, true, dialogs.palette().ink()),
                new LinearLayout.LayoutParams(-2, -2));
        TextView infoBtn = buildMiniInfoBadge("洗车模式", () -> showQuickInfo("洗车与驻留暂停",
                "临时暂停自动解闭锁（适用于洗车、保养、露营驻留），也可在常驻监测通知栏一键开启；结束后需确认远离车辆一次再恢复靠近解锁。"));
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(-2, -2);
        infoLp.setMarginStart(dp(5));
        headerLine.addView(infoBtn, infoLp);
        add(parent, headerLine, 8);

        LinearLayout actionPair = row();
        Button duration = button("", null);
        Button toggle = button("", null);
        Runnable render = () -> {
            int minutes = wash.minutes();
            duration.setText("时长 · " + (minutes == 0 ? "手动" : minutes + "分") + " ▾");
            toggle.setText(washSettingsToggleLabel(wash.state()));
        };
        duration.setOnClickListener(v -> {
            int selected = 1;
            for (int i = 0; i < values.length; i++) if (values[i] == wash.minutes()) selected = i;
            planDialog("默认洗车时长").setSingleChoiceItems(options, selected, (dialog, index) -> {
                wash.select(values[index]);
                render.run();
                dialog.dismiss();
            }).setNegativeButton("取消", null).show();
        });
        toggle.setOnClickListener(v -> {
            long currentState = wash.state();
            if (currentState > 0L) wash.resume();
            else if (currentState == GalaxyWashMode.WAIT_FOR_EXIT) wash.clear();
            else wash.start();
            render.run();
            onChanged.run();
        });
        render.run();
        actionPair.addView(duration, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(0, -2, 1.15f);
        toggleLp.setMarginStart(dp(8));
        actionPair.addView(toggle, toggleLp);
        add(parent, actionPair, 4);
    }

    static String washSettingsToggleLabel(long washState) {
        if (washState > 0L) return "结束洗车模式";
        if (washState == GalaxyWashMode.WAIT_FOR_EXIT) return "立即恢复靠近解锁";
        return "开启洗车模式";
    }

    private void addNetworkSuppressionSection(LinearLayout keyWake, GarageApp app) {
        Switch networkToggle = addActionToggleWithInfo(
                keyWake,
                "家庭 Wi-Fi 抑制",
                "连上指定 Wi-Fi 且信号良好时暂停自动解闭锁",
                app.networkSuppressionEnabled(),
                null);
        Switch smart = addActionToggleWithInfo(
                keyWake,
                "智能互斥",
                "保留低频监听，确认走近爱车时自动解除抑制",
                app.smartNetworkSelected(),
                () -> showQuickInfo("智能互斥",
                        "连上抑制 Wi-Fi 期间仍保留低频蓝牙监听：一旦确认持续走近本车，立即恢复原距离方案判断（离车上锁始终优先，全程不会关闭或切换系统 Wi-Fi）。"));
        smart.setEnabled(networkToggle.isChecked());

        LinearLayout statusRow = row();
        TextView networkStatus = summary("");
        statusRow.addView(networkStatus, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView manageNetworks = buildCompactLinkPill("指定网络 ›", null);
        statusRow.addView(manageNetworks, new LinearLayout.LayoutParams(-2, -2));
        add(keyWake, statusRow, 4);

        Runnable refreshStatus = () -> networkStatus.setText(app.smartNetworkSuppression()
                ? "智能互斥 · 已选 " + app.networkSuppressionSsids().size() + " 个 Wi-Fi"
                : NetworkSuppressionGate.statusSummary(
                        app.networkSuppressionEnabled(),
                        app.networkSuppressionSsids(),
                        NetworkSuppressionGate.readCurrentSnapshot(activity),
                        app.networkSuppressionMinDbm()));
        refreshStatus.run();
        manageNetworks.setOnClickListener(view -> showNetworkSuppressionDialog(app, refreshStatus));
        statusRow.setOnClickListener(view -> showNetworkSuppressionDialog(app, refreshStatus));
        smart.setOnCheckedChangeListener((view, enabled) -> {
            app.setSmartNetworkSuppression(enabled);
            refreshStatus.run();
            onChanged.run();
        });
        networkToggle.setOnCheckedChangeListener((view, enabled) -> {
            smart.setEnabled(enabled);
            app.setNetworkSuppressionEnabled(enabled);
            refreshStatus.run();
            onChanged.run();
            if (enabled && app.networkSuppressionSsids().isEmpty()) {
                showNetworkSuppressionDialog(app, refreshStatus);
            }
        });
    }

    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("MissingPermission")
    private List<String> nearbyNetworks() {
        var wifi = activity.getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
        if (wifi == null || !GalaxyUnlockLocation.preciseAllowed(activity)) return List.of();
        try {
            var results = new ArrayList<>(wifi.getScanResults());
            results.sort((a, b) -> Integer.compare(b.level, a.level));
            List<String> names = new ArrayList<>();
            for (var result : results) names.add(result.SSID);
            return names;
        } catch (RuntimeException unavailable) {
            return List.of();
        }
    }

    private void showNetworkSuppressionDialog(GarageApp app, Runnable onUpdated) {
        var saved = app.networkSuppressionSsids();
        var selected = new java.util.LinkedHashSet<>(saved);
        LinearLayout content = column();
        add(content, label("勾选驻留期间需暂停自动解闭锁的 Wi-Fi（支持多选）：", 12, false, dialogs.palette().muted()), 0);

        LinearLayout locAlertBox = column();
        TextView info = label("", 12, false, dialogs.palette().accent());
        add(locAlertBox, info, 0);
        LinearLayout permRow = row();
        Button permission = button("授权精确定位", null);
        Button location = button("开启系统定位", () -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        permRow.addView(permission, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams locBtnLp = new LinearLayout.LayoutParams(0, -2, 1f);
        locBtnLp.setMarginStart(dp(6));
        permRow.addView(location, locBtnLp);
        add(locAlertBox, permRow, 6);
        add(content, locAlertBox, 6);

        TextView currentSignal = summary("");
        add(content, currentSignal, 6);

        SeekBar rssiSlider = addSensitivity(content, "有效 Wi-Fi 信号门槛",
                app.networkSuppressionMinDbm(),
                NetworkSuppressionGate.MIN_THRESHOLD_DBM,
                NetworkSuppressionGate.MAX_THRESHOLD_DBM,
                SliderKind.WIFI, null);
        add(content, label("低于此强度或断网时自动恢复解闭锁（避免地库误拦）", 12, false, dialogs.palette().muted()), 2);

        LinearLayout listHeader = row();
        TextView count = heading("");
        listHeader.addView(count, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView sysWifiChip = buildCompactLinkPill("系统 Wi-Fi", () -> openSettings(new Intent(
                android.os.Build.VERSION.SDK_INT >= 29 ? Settings.Panel.ACTION_WIFI : Settings.ACTION_WIFI_SETTINGS)));
        listHeader.addView(sysWifiChip, new LinearLayout.LayoutParams(-2, -2));
        TextView refresh = buildCompactLinkPill("刷新", null);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(-2, -2);
        refLp.setMarginStart(dp(6));
        listHeader.addView(refresh, refLp);
        add(content, listHeader, 12);

        LinearLayout rows = group();
        add(content, rows, 4);

        LinearLayout manualRow = row();
        EditText manualInput = new EditText(dialogs.context());
        manualInput.setSingleLine(true);
        manualInput.setHint("手动输入 Wi-Fi 名称（SSID）");
        manualInput.setContentDescription("手动输入 Wi-Fi 名称");
        manualInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        dialogs.styleInput(manualInput);
        manualInput.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        manualRow.addView(manualInput, new LinearLayout.LayoutParams(0, -2, 1));
        Button manualAdd = button("添加", null);
        LinearLayout.LayoutParams manualAddParams = new LinearLayout.LayoutParams(-2, -2);
        manualAddParams.setMarginStart(dp(8));
        manualRow.addView(manualAdd, manualAddParams);
        add(content, manualRow, 8);

        Runnable updateCount = () -> count.setText("已选 " + selected.size() + " 个网络");
        Runnable render = () -> {
            var live = NetworkSuppressionGate.readCurrentSnapshot(activity);
            if (live.hasSsid()) {
                String rssiText = live.rssiDbm() != NetworkSuppressionGate.UNKNOWN_RSSI
                        ? " · " + KeySetupAdvisor.formatWifiThresholdLabel(live.rssiDbm()) : "";
                String netText = live.validated() ? "（可用）" : "（无外网）";
                currentSignal.setText("当前连接：" + live.ssid() + rssiText + netText);
            } else {
                currentSignal.setText("当前未连接 Wi-Fi");
            }
            boolean allowed = GalaxyUnlockLocation.preciseAllowed(activity);
            var manager = activity.getSystemService(android.location.LocationManager.class);
            boolean enabled = manager != null && manager.isLocationEnabled();
            permission.setVisibility(allowed ? View.GONE : View.VISIBLE);
            location.setVisibility(enabled ? View.GONE : View.VISIBLE);
            String current = live.ssid();
            var visible = allowed && enabled ? nearbyNetworks() : List.<String>of();
            var retained = new ArrayList<>(saved);
            retained.addAll(selected);
            var choices = NetworkSuppressionGate.choices(current, retained, visible);
            boolean needsLoc = !allowed || !enabled;
            locAlertBox.setVisibility((needsLoc || choices.isEmpty()) ? View.VISIBLE : View.GONE);
            permRow.setVisibility(needsLoc ? View.VISIBLE : View.GONE);
            info.setText(needsLoc ? "扫描附近 Wi-Fi 需开启定位权限与系统定位（已选记录不受影响）"
                    : choices.isEmpty() ? "暂未发现附近 Wi-Fi，可点右侧「系统 Wi-Fi」扫描后刷新，或在底部手动输入"
                    : "");
            rows.removeAllViews();
            for (String name : choices) {
                var item = new android.widget.CheckBox(dialogs.context());
                String suffix = name.equals(current) ? "  ·  当前连接"
                        : NetworkSuppressionGate.matchesNetwork(name, visible) ? "" : "  ·  暂未发现";
                item.setText(name + suffix);
                item.setTextColor(dialogs.palette().ink());
                item.setMinHeight(dp(48));
                item.setChecked(selected.contains(name));
                item.setOnCheckedChangeListener((view, checked) -> {
                    if (checked) selected.add(name);
                    else selected.remove(name);
                    updateCount.run();
                });
                add(rows, item, 0);
            }
            updateCount.run();
        };
        manualAdd.setOnClickListener(v -> {
            String candidate = NetworkSuppressionGate.normalizeSsid(manualInput.getText().toString());
            if (candidate.isEmpty()) {
                message("请输入有效的 Wi-Fi 名称");
                return;
            }
            if (selected.add(candidate)) {
                render.run();
            } else {
                message("该网络已在列表中");
            }
            manualInput.setText("");
        });
        permission.setOnClickListener(v -> {
            afterLocationPermission = render;
            activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
        });
        refresh.setOnClickListener(v -> render.run());
        render.run();
        AlertDialog picker = planDialog("网络抑制 · 指定网络")
                .setView(scroll(content))
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
                    app.setNetworkSuppressionSsids(List.copyOf(selected));
                    app.setNetworkSuppressionMinDbm(NetworkSuppressionGate.MIN_THRESHOLD_DBM + rssiSlider.getProgress());
                    onUpdated.run();
                    onChanged.run();
                }).show();
        picker.setOnDismissListener(dialog -> {
            if (afterLocationPermission == render) afterLocationPermission = null;
        });
    }

    private LinearLayout profileRow(GalaxyUnlockProfiles.Profile profile, TextView enabledCount, Runnable closeList) {
        LinearLayout card = surface();
        LinearLayout top = row();
        LinearLayout edit = group();
        add(edit, label(profile.name(), 16, true, dialogs.palette().ink()), 0);
        String schedule = switch (profile.periods().size()) {
            case 0 -> "全天生效";
            case 1 -> periodLabel(profile.periods().get(0));
            default -> profile.periods().size() + " 个生效时段";
        };
        add(edit, label(profileSummaryLabel(profile)), 3);
        add(edit, label(schedule), 3);
        if (!profile.nearbyAddress().isEmpty()) {
            TextView address = label(profile.nearbyAddress());
            address.setMaxLines(2);
            address.setEllipsize(TextUtils.TruncateAt.END);
            add(edit, address, 3);
        }
        edit.setMinimumHeight(dp(48));
        edit.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(edit, new LinearLayout.LayoutParams(0, -2, 1));
        Switch enabled = addProfileSwitch(top, "启用" + profile.name(), profile.enabled());
        enabled.setOnCheckedChangeListener((view, checked) -> {
            profiles.setEnabled(profile.id(), checked);
            updateEnabledCount(enabledCount);
            onChanged.run();
        });
        add(card, top, 0);

        TextView editLabel = summary("编辑  ›");
        add(edit, editLabel, 7);
        clickable(edit, () -> {
            closeList.run();
            editProfile(profile.withEnabled(enabled.isChecked()));
        });
        return card;
    }

    private Switch addProfileSwitch(LinearLayout row, String description, boolean checked) {
        Switch enabled = new Switch(dialogs.context());
        enabled.setContentDescription(description);
        enabled.setShowText(false);
        enabled.setSplitTrack(false);
        enabled.setMinimumHeight(dp(48));
        float density = activity.getResources().getDisplayMetrics().density;
        enabled.setSwitchMinWidth(dp(46));
        enabled.setThumbTextPadding(0);
        enabled.setThumbDrawable(SuperSwitchDrawables.thumb(density));
        enabled.setThumbTintList(null);
        int unchecked = dialogs.isDay()
                ? MiuixUiPrimitives.LIGHT_SWITCH_OFF
                : MiuixUiPrimitives.DARK_SWITCH_OFF;
        enabled.setTrackDrawable(SuperSwitchDrawables.track(
                dialogs.palette().accent(), unchecked, density));
        enabled.setTrackTintList(null);
        enabled.setChecked(checked);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, -2);
        bounds.setMarginStart(dp(12));
        row.addView(enabled, bounds);
        return enabled;
    }

    private void updateEnabledCount(TextView count) {
        long enabled = profiles.profiles().stream().filter(GalaxyUnlockProfiles.Profile::enabled).count();
        count.setText("已启用 " + enabled + " 项");
    }

    void locationPermissionResult() {
        Runnable pending = afterLocationPermission;
        afterLocationPermission = null;
        if (pending != null) pending.run();
    }

    AlertDialog editDefault() {
        LinearLayout content = column();
        add(content, label("按所选动作启用默认方案，地点或时段未匹配时生效。"), 0);
        ActionEditor actions = addActions(content, profiles.defaults());
        AlertDialog editor = planDialog("默认方案").setView(scroll(content))
                .setNegativeButton("返回", (dialog, which) -> show())
                .setPositiveButton("保存", null).show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            var settings = actions.value();
            if (!checkDistances(settings)) return;
            profiles.setDefaults(settings);
            editor.dismiss();
            onChanged.run();
            show();
        });
        returnToListOnBack(editor);
        editor.setOnDismissListener(d -> stopLiveCalibrationSampler());
        return editor;
    }

    static final String MODE_TAB_EXCLUDE = "排除此地点";
    static final String MODE_TAB_CUSTOM = "专属灵敏度";
    static final String EXCLUDE_TAB_ALL = "完全暂停解闭锁";
    static final String EXCLUDE_TAB_UNLOCK_ONLY = "仅禁靠近解锁";

    private static final class Draft {
        GalaxyUnlockProfiles.Point point;
        String nearbyAddress = "";
        GalaxyUnlockProfiles.PlaceMode mode;
        int radiusMetres;
        boolean radiusManuallyChosen;
        final List<String> wifiSsids = new ArrayList<>();
        final List<GalaxyUnlockProfiles.Period> periods = new ArrayList<>();
        CancellationSignal capture;

        Draft(GalaxyUnlockProfiles.Profile original) {
            if (original != null) {
                point = original.point();
                nearbyAddress = original.nearbyAddress();
                mode = original.mode();
                radiusMetres = original.radiusMetres();
                radiusManuallyChosen = true;
                wifiSsids.addAll(original.wifiSsids());
                periods.addAll(original.periods());
            } else {
                mode = GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL;
                radiusMetres = GalaxyUnlockProfiles.DEFAULT_EXCLUDE_RADIUS_METRES;
                radiusManuallyChosen = false;
            }
        }
    }

    AlertDialog editProfile(GalaxyUnlockProfiles.Profile original) {
        Draft draft = new Draft(original);
        LinearLayout content = column();

        LinearLayout modeHeader = row();
        modeHeader.addView(heading("方案作用"), new LinearLayout.LayoutParams(-2, -2));
        TextView modeInfoBadge = buildMiniInfoBadge("地点与省电机制", () -> showQuickInfo(
                "零轮询地点锚定与省电",
                "1. 平时远离车辆零定位唤醒；仅在熄火断开车载蓝牙或首次扫到本车信号时做 1 次毫秒级定位并锁存结果。\n"
                        + "2. 入地下无信号车库时，自动复用 5 分钟内地面驾驶坐标，免搜星耗电。\n"
                        + "3. 命中排除地点后自动挂起连接态测距省电；开车重连或脱离信号满 60 秒后自动恢复外场无感解闭锁。"));
        LinearLayout.LayoutParams modeBadgeLp = new LinearLayout.LayoutParams(-2, -2);
        modeBadgeLp.setMarginStart(dp(6));
        modeHeader.addView(modeInfoBadge, modeBadgeLp);
        add(content, modeHeader, 0);

        int initialTopTab = draft.mode.isExclude() ? 0 : 1;
        GalaxyUnlockProfiles.PlaceMode[] lastExcludeVariant = {
                draft.mode == GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY
                        ? GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY
                        : GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL
        };

        EditText name = new EditText(dialogs.context());
        name.setSingleLine(true);
        name.setHint("例如 家里");
        name.setContentDescription("方案名称");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        if (original != null) name.setText(original.name());
        dialogs.styleInput(name);
        name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);

        LinearLayout location = surface();
        TextView pointLabel = label(draft.point == null ? "尚未标记" : locationSummary("已标记", draft.point));
        add(location, valueRow("地点", null), 0);
        add(location, pointLabel, 5);
        TextView address = label(draft.nearbyAddress);
        address.setVisibility(draft.nearbyAddress.isEmpty() ? View.GONE : View.VISIBLE);
        add(location, address, 4);
        Button mark = button(draft.point == null ? "使用当前位置" : "更新当前位置", null);
        mark.setTextColor(dialogs.palette().accent());
        add(location, mark, 8);
        Button locationHelp = button("", null);
        locationHelp.setVisibility(View.GONE);
        add(location, locationHelp, 6);

        LinearLayout radiusRow = row();
        radiusRow.setMinimumHeight(dp(42));
        radiusRow.addView(label("有效范围", 14, true, dialogs.palette().ink()),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView radiusPill = buildCompactLinkPill(GalaxyUnlockProfiles.formatRadiusLabel(draft.radiusMetres) + " ▾", null);
        radiusRow.addView(radiusPill, new LinearLayout.LayoutParams(-2, -2));
        Runnable openRadiusPicker = () -> showRadiusPickerDialog(draft, () ->
                radiusPill.setText(GalaxyUnlockProfiles.formatRadiusLabel(draft.radiusMetres) + " ▾"));
        radiusPill.setOnClickListener(v -> openRadiusPicker.run());
        radiusRow.setOnClickListener(v -> openRadiusPicker.run());
        add(location, radiusRow, 8);

        LinearLayout wifiRow = row();
        wifiRow.setMinimumHeight(dp(42));
        LinearLayout wifiCopy = group();
        add(wifiCopy, label("关联 Wi-Fi 秒判", 14, true, dialogs.palette().ink()), 0);
        add(wifiCopy, label("连上指定网络免定位即刻命中", 12, false, dialogs.palette().muted()), 2);
        wifiRow.addView(wifiCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView wifiPill = buildCompactLinkPill(formatPlaceWifiSummary(draft.wifiSsids), null);
        wifiRow.addView(wifiPill, new LinearLayout.LayoutParams(-2, -2));
        Runnable openPlaceWifiPicker = () -> showPlaceWifiPickerDialog(draft, () ->
                wifiPill.setText(formatPlaceWifiSummary(draft.wifiSsids)));
        wifiPill.setOnClickListener(v -> openPlaceWifiPicker.run());
        wifiRow.setOnClickListener(v -> openPlaceWifiPicker.run());
        add(location, wifiRow, 4);

        LinearLayout excludePolicyBox = surface();
        add(excludePolicyBox, label("暂停范围", 14, true, dialogs.palette().ink()), 0);
        TextView excludeSubHint = label("", 12, false, dialogs.palette().muted());
        Runnable refreshExcludeHint = () -> excludeSubHint.setText(
                draft.mode == GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY
                        ? "回家首次离车照常自动上锁，驻留期禁靠近解锁"
                        : "驻留期间停用自动解闭锁并挂起连接测距省电");
        LinearLayout excludeSubTabs = buildConcentricSegmentedTabs(
                new String[]{EXCLUDE_TAB_ALL, EXCLUDE_TAB_UNLOCK_ONLY},
                lastExcludeVariant[0] == GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY ? 1 : 0,
                idx -> {
                    lastExcludeVariant[0] = idx == 1
                            ? GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY
                            : GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL;
                    if (draft.mode.isExclude()) {
                        draft.mode = lastExcludeVariant[0];
                    }
                    refreshExcludeHint.run();
                });
        add(excludePolicyBox, excludeSubTabs, 8);
        add(excludePolicyBox, excludeSubHint, 6);
        refreshExcludeHint.run();

        LinearLayout customActionsBox = group();
        var defaults = profiles.defaults();
        ActionEditor actions = addActions(customActionsBox, original == null
                ? new GalaxyUnlockProfiles.Actions(true, defaults.unlockDbm(), false, defaults.lockDbm())
                : original.actions());

        Runnable syncModeVisibility = () -> {
            boolean excluding = draft.mode.isExclude();
            excludePolicyBox.setVisibility(excluding ? View.VISIBLE : View.GONE);
            customActionsBox.setVisibility(excluding ? View.GONE : View.VISIBLE);
            name.setHint(excluding ? "例如 家里" : "例如 公司地库");
            if (excluding) {
                stopLiveCalibrationSampler();
            }
        };

        LinearLayout modeTabs = buildConcentricSegmentedTabs(
                new String[]{MODE_TAB_EXCLUDE, MODE_TAB_CUSTOM},
                initialTopTab,
                idx -> {
                    if (idx == 0) {
                        draft.mode = lastExcludeVariant[0];
                        if (!draft.radiusManuallyChosen) {
                            draft.radiusMetres = GalaxyUnlockProfiles.DEFAULT_EXCLUDE_RADIUS_METRES;
                            radiusPill.setText(GalaxyUnlockProfiles.formatRadiusLabel(draft.radiusMetres) + " ▾");
                        }
                    } else {
                        draft.mode = GalaxyUnlockProfiles.PlaceMode.CUSTOM;
                        if (!draft.radiusManuallyChosen) {
                            draft.radiusMetres = GalaxyUnlockProfiles.DEFAULT_CUSTOM_RADIUS_METRES;
                            radiusPill.setText(GalaxyUnlockProfiles.formatRadiusLabel(draft.radiusMetres) + " ▾");
                        }
                    }
                    syncModeVisibility.run();
                });
        add(content, modeTabs, 7);
        add(content, heading("方案名称"), 14);
        add(content, name, 7);
        add(content, location, 12);
        add(content, excludePolicyBox, 12);
        add(content, customActionsBox, 4);
        syncModeVisibility.run();

        add(content, heading("生效时段"), 17);
        LinearLayout periods = group();
        add(content, periods, 4);
        Runnable refreshPeriods = () -> showPeriods(periods, draft);
        refreshPeriods.run();
        add(content, button("添加时段", () -> editPeriod(null, period -> {
            draft.periods.add(period);
            refreshPeriods.run();
        }, null)), 6);
        Button remove = original == null ? null : button("删除方案", null);
        if (remove != null) {
            remove.setTextColor(dialogs.isDay() ? 0xff9f3543 : 0xffffb1b8);
            add(content, remove, 12);
        }

        AlertDialog editor = planDialog(original == null ? "新建自动车锁方案" : "编辑自动车锁方案")
                .setView(scroll(content)).setNegativeButton("返回", (dialog, which) -> show())
                .setPositiveButton("保存", null).show();
        returnToListOnBack(editor);
        editor.setOnDismissListener(dialog -> {
            stopLiveCalibrationSampler();
            afterLocationPermission = null;
            if (draft.capture != null) draft.capture.cancel();
        });
        Runnable capture = () -> capturePoint(editor, draft, mark, pointLabel, locationHelp, address);
        mark.setOnClickListener(view -> {
            if (GalaxyUnlockLocation.allowed(activity)) capture.run();
            else {
                afterLocationPermission = capture;
                activity.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
            }
        });
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (draft.capture != null) {
                message("请等当前位置标记完成");
                return;
            }
            String label = name.getText().toString().trim();
            if (label.isEmpty()) {
                name.setError("请填写方案名称");
                name.requestFocus();
                return;
            }
            if (draft.point == null) {
                message("请先用当前位置标记地点");
                return;
            }
            var settings = actions.value();
            if (!draft.mode.isExclude() && !checkDistances(settings)) return;
            GalaxyUnlockProfiles.Point savedPoint = draft.point;
            String id = original == null ? UUID.randomUUID().toString() : original.id();
            boolean savedEnabled = original == null || original.enabled();
            profiles.save(new GalaxyUnlockProfiles.Profile(id, label, savedPoint, settings,
                    draft.periods, draft.nearbyAddress, savedEnabled,
                    draft.mode, draft.radiusMetres, draft.wifiSsids));
            editor.dismiss();
            onChanged.run();
            show();
        });
        if (remove != null) remove.setOnClickListener(view -> dialogs.builder()
                .setTitle("删除方案").setMessage("删除「" + original.name() + "」的地点、距离和启用时段？")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    profiles.remove(original.id());
                    editor.dismiss();
                    onChanged.run();
                    show();
                }).show());
        if (draft.point != null && draft.nearbyAddress.isEmpty()) lookupAddress(editor, draft, address);
        return editor;
    }

    private void capturePoint(AlertDialog editor, Draft draft, Button mark, TextView status, Button help, TextView address) {
        if (!editor.isShowing() || draft.capture != null) return;
        CancellationSignal capture = new CancellationSignal();
        draft.capture = capture;
        mark.setEnabled(false);
        help.setVisibility(View.GONE);
        status.setText("正在获取当前位置…");
        GalaxyUnlockLocation.capture(activity, capture, result -> {
            if (!editor.isShowing() || draft.capture != capture) return;
            draft.capture = null;
            mark.setEnabled(true);
            if (result.reading() != null) {
                draft.point = result.reading().point();
                draft.nearbyAddress = "";
                status.setText(locationSummary("已标记", draft.point));
                mark.setText("更新当前位置");
                lookupAddress(editor, draft, address);
                return;
            }
            String detail = switch (result.failure()) {
                case PERMISSION -> "请允许口袋车控访问位置。";
                case LOCATION_DISABLED -> "系统定位已关闭。";
                case NO_PROVIDER -> "当前没有可用的系统定位来源。";
                case NO_FIX -> "暂未获取到可用位置。可开启 Wi-Fi，或到空旷处重试。";
            };
            status.setText(draft.point == null ? detail : detail + "已保存的地点仍可使用。");
            updateLocationHelp(result.failure(), help, () -> capturePoint(editor, draft, mark, status, help, address));
        });
    }

    private void lookupAddress(AlertDialog editor, Draft draft, TextView address) {
        GalaxyUnlockProfiles.Point point = draft.point;
        address.setText("正在查询附近地址…");
        address.setVisibility(View.VISIBLE);
        GalaxyPlaceAddress.lookup(activity, point, nearby -> {
            if (!editor.isShowing() || activity.isDestroyed() || draft.point != point) return;
            draft.nearbyAddress = nearby;
            address.setText(nearby);
            address.setVisibility(nearby.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    private static String locationSummary(String status, GalaxyUnlockProfiles.Point point) {
        return status + " · 精度约 " + Math.round(point.accuracy()) + " 米";
    }

    private void updateLocationHelp(GalaxyUnlockLocation.Failure failure, Button help, Runnable retry) {
        switch (failure) {
            case PERMISSION -> {
                help.setText("打开应用权限设置");
                help.setOnClickListener(view -> openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.getPackageName(), null))));
            }
            case LOCATION_DISABLED -> {
                help.setText("打开系统定位设置");
                help.setOnClickListener(view -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            }
            case NO_PROVIDER, NO_FIX -> {
                if (GalaxyUnlockLocation.preciseAllowed(activity)) return;
                help.setText("允许精确位置并重试");
                help.setOnClickListener(view -> {
                    afterLocationPermission = retry;
                    activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
                });
            }
        }
        help.setVisibility(View.VISIBLE);
    }

    private void openSettings(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            message("请在系统设置中打开定位或检查口袋车控的位置权限");
        }
    }

    private void showPeriods(LinearLayout container, Draft draft) {
        container.removeAllViews();
        if (draft.periods.isEmpty()) add(container, label("全天生效"), 2);
        for (int i = 0; i < draft.periods.size(); i++) {
            int index = i;
            GalaxyUnlockProfiles.Period period = draft.periods.get(index);
            add(container, button(periodLabel(period) + "  ›", () -> editPeriod(period, updated -> {
                draft.periods.set(index, updated);
                showPeriods(container, draft);
            }, () -> {
                draft.periods.remove(index);
                showPeriods(container, draft);
            })), 6);
        }
    }

    private void editPeriod(GalaxyUnlockProfiles.Period initial, Consumer<GalaxyUnlockProfiles.Period> save, Runnable remove) {
        int[] days = {initial == null ? GalaxyUnlockProfiles.EVERY_DAY : initial.days()};
        int[] start = {initial == null ? 8 * 60 : initial.startMinute()};
        int[] end = {initial == null ? 18 * 60 : initial.endMinute()};
        LinearLayout fields = column();
        Button weekdays = button(dayLabel(days[0]), null);
        weekdays.setOnClickListener(view -> chooseDays(days[0], selected -> {
            days[0] = selected;
            weekdays.setText(dayLabel(selected));
        }));
        add(fields, heading("开始日期"), 0);
        add(fields, weekdays, 6);
        addTime(fields, "开始", start);
        addTime(fields, "结束", end);
        add(fields, label("结束早于开始时，延续到次日。"), 8);
        AlertDialog.Builder builder = planDialog("生效时段").setView(scroll(fields))
                .setNegativeButton("取消", null).setPositiveButton("确定", null);
        if (remove != null) builder.setNeutralButton("移除此时段", (dialog, which) -> remove.run());
        AlertDialog editor = builder.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            var period = new GalaxyUnlockProfiles.Period(days[0], start[0], end[0]);
            if (!period.valid()) {
                message(days[0] == 0 ? "请至少选一天" : "开始和结束时间需不同，全天可移除时段");
                return;
            }
            editor.dismiss();
            save.accept(period);
        });
    }

    private void chooseDays(int days, Consumer<Integer> selected) {
        boolean[] checked = new boolean[DAYS.length];
        for (int i = 0; i < checked.length; i++) checked[i] = (days & (1 << i)) != 0;
        dialogs.builder().setTitle("选择开始日期")
                .setMultiChoiceItems(DAYS, checked, (dialog, which, state) -> checked[which] = state)
                .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) -> {
                    int mask = 0;
                    for (int i = 0; i < checked.length; i++) if (checked[i]) mask |= 1 << i;
                    selected.accept(mask);
                }).show();
    }

    private void addTime(LinearLayout fields, String name, int[] value) {
        Button button = button(name + " " + clock(value[0]), null);
        button.setOnClickListener(view -> MiuixDateTimeSheet.showTimePicker(
                dialogs, name, value[0], picked -> {
                    value[0] = picked;
                    button.setText(name + " " + clock(value[0]));
                }));
        add(fields, button, 7);
    }

    private record ActionEditor(Switch unlock, SeekBar unlockDistance, Switch lock, SeekBar lockDistance,
                                Switch pocket, Switch notification, Switch plugged) {
        GalaxyUnlockProfiles.Actions value() {
            return new GalaxyUnlockProfiles.Actions(unlock.isChecked(), GalaxyUnlockProfiles.MIN_DBM + unlockDistance.getProgress(),
                    lock.isChecked(), GalaxyUnlockProfiles.MIN_LOCK_DBM + lockDistance.getProgress(),
                    pocket.isChecked(), notification != null && notification.isChecked(), plugged.isChecked());
        }
    }

    private enum SliderKind { BLE_UNLOCK, BLE_LOCK, WIFI }

    private interface SliderDragObserver {
        void onChanged(int dbm, boolean fromUser);
    }

    private ActionEditor addActions(LinearLayout content, GalaxyUnlockProfiles.Actions settings) {
        add(content, heading("自动动作与距离标定"), 17);

        LinearLayout quickPresetCard = surface();
        add(quickPresetCard, label("距离档位快捷预设（近 / 中 / 远）", 14, true, dialogs.palette().ink()), 0);
        LinearLayout presetRow = row();
        Button closePresetBtn = button(KeySetupAdvisor.DistancePreset.CLOSE.shortLabel, null);
        Button stdPresetBtn = button(KeySetupAdvisor.DistancePreset.STANDARD.shortLabel, null);
        Button farPresetBtn = button(KeySetupAdvisor.DistancePreset.FAR.shortLabel, null);
        presetRow.addView(closePresetBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, -2, 1f);
        midLp.setMarginStart(dp(6));
        midLp.setMarginEnd(dp(6));
        presetRow.addView(stdPresetBtn, midLp);
        presetRow.addView(farPresetBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        add(quickPresetCard, presetRow, 8);

        TextView presetDescLabel = label("", 12, false, dialogs.palette().muted());
        add(quickPresetCard, presetDescLabel, 6);

        LinearLayout safetyBanner = group();
        safetyBanner.setPadding(dp(11), dp(9), dp(11), dp(9));
        TextView safetyText = label("", 12, false, dialogs.palette().ink());
        safetyBanner.addView(safetyText, new LinearLayout.LayoutParams(-1, -2));
        safetyBanner.setVisibility(View.GONE);
        add(quickPresetCard, safetyBanner, 8);

        TextView liveSignalLabel = summary("正在读取当前车机信号…");
        add(quickPresetCard, liveSignalLabel, 10);
        LinearLayout calibRow = row();
        Button pinUnlockBtn = button("站在此处设为解锁点", null);
        Button pinLockBtn = button("站在此处设为上锁点", null);
        calibRow.addView(pinUnlockBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams lockPinLp = new LinearLayout.LayoutParams(0, -2, 1f);
        lockPinLp.setMarginStart(dp(8));
        calibRow.addView(pinLockBtn, lockPinLp);
        add(quickPresetCard, calibRow, 6);
        add(quickPresetCard, label("站在期望开锁或锁车的位置点一下即可自动采样。不同车型蓝牙发射功率与揣兜遮挡差异较大，米数为常规体感参考。"), 4);
        add(content, quickPresetCard, 8);

        String defaultGapCopy = "同时启用时，上锁触发点会自动比解锁远至少约 1–2 步（信号弱至少 "
                + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM + " dBm），防止站在临界点反复跳锁。";
        TextView gap = summary(defaultGapCopy);
        Runnable[] syncStateRef = new Runnable[1];
        boolean[] linkingSliders = {false};

        Switch unlock = addActionToggle(content, "靠近解锁", settings.unlock());
        LinearLayout unlockDistance = group();
        SeekBar[] lockSliderRef = new SeekBar[1];
        SeekBar unlockSlider = addSensitivity(unlockDistance, "解锁距离微调", settings.unlockDbm(),
                GalaxyUnlockProfiles.MIN_DBM, GalaxyUnlockProfiles.MAX_DBM,
                SliderKind.BLE_UNLOCK, (uDbm, fromUser) -> {
                    if (fromUser && !linkingSliders[0] && unlock.isChecked() && lockSliderRef[0] != null) {
                        int lDbm = GalaxyUnlockProfiles.MIN_LOCK_DBM + lockSliderRef[0].getProgress();
                        int maxLock = GalaxyUnlockProfiles.maxLockDbm(uDbm);
                        if (lDbm > maxLock) {
                            linkingSliders[0] = true;
                            try {
                                lockSliderRef[0].setProgress(maxLock - GalaxyUnlockProfiles.MIN_LOCK_DBM);
                            } finally {
                                linkingSliders[0] = false;
                            }
                            gap.setText("已自动同步将离开上锁推远至 " + thresholdLabel(maxLock)
                                    + "（保持至少 " + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM + " dBm / 约 1–2 步缓冲防跳锁）。");
                        } else {
                            gap.setText(defaultGapCopy);
                        }
                    }
                    if (syncStateRef[0] != null) syncStateRef[0].run();
                });
        Switch pocket = addActionToggle(unlockDistance, "口袋补偿", settings.pocketUnlock());
        add(unlockDistance, label("手机揣在裤兜身体会遮挡蓝牙信号，开启后自动补偿约半步距离。"), 2);
        if (!PocketDetector.supported(activity)) {
            pocket.setEnabled(false);
            add(unlockDistance, label("口袋补偿需要手机支持接近和运动传感器"), 2);
        }
        add(content, unlockDistance, 0);

        Switch lock = addActionToggle(content, "离开上锁", settings.lock());
        LinearLayout lockDistance = group();
        SeekBar lockSlider = addSensitivity(lockDistance, "上锁距离微调", settings.lockDbm(),
                GalaxyUnlockProfiles.MIN_LOCK_DBM, GalaxyUnlockProfiles.MAX_LOCK_DBM,
                SliderKind.BLE_LOCK, (lDbm, fromUser) -> {
                    if (fromUser && !linkingSliders[0] && lock.isChecked() && unlock.isChecked()) {
                        int uDbm = GalaxyUnlockProfiles.MIN_DBM + unlockSlider.getProgress();
                        int minUnlock = GalaxyUnlockProfiles.minUnlockDbm(lDbm);
                        if (uDbm < minUnlock) {
                            linkingSliders[0] = true;
                            try {
                                unlockSlider.setProgress(minUnlock - GalaxyUnlockProfiles.MIN_DBM);
                            } finally {
                                linkingSliders[0] = false;
                            }
                            gap.setText("已自动同步将靠近解锁调近至 " + thresholdLabel(minUnlock)
                                    + "（保持至少 " + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM + " dBm / 约 1–2 步缓冲防跳锁）。");
                        } else {
                            gap.setText(defaultGapCopy);
                        }
                    }
                    if (syncStateRef[0] != null) syncStateRef[0].run();
                });
        lockSliderRef[0] = lockSlider;
        add(content, lockDistance, 0);
        add(content, gap, 4);

        Runnable syncPresetHighlight = () -> {
            int uDbm = GalaxyUnlockProfiles.MIN_DBM + unlockSlider.getProgress();
            int lDbm = GalaxyUnlockProfiles.MIN_LOCK_DBM + lockSlider.getProgress();
            boolean uOn = unlock.isChecked();
            boolean lOn = lock.isChecked();
            KeySetupAdvisor.DistancePreset matched = KeySetupAdvisor.DistancePreset.matching(uOn, uDbm, lOn, lDbm);
            stylePresetButton(closePresetBtn, matched == KeySetupAdvisor.DistancePreset.CLOSE);
            stylePresetButton(stdPresetBtn, matched == KeySetupAdvisor.DistancePreset.STANDARD);
            stylePresetButton(farPresetBtn, matched == KeySetupAdvisor.DistancePreset.FAR);

            if (matched != null) {
                presetDescLabel.setText("当前档位：" + matched.title + " —— " + matched.subtitle);
            } else if (!uOn && !lOn) {
                presetDescLabel.setText("当前未开启自动解锁或离开上锁；点选上方「近 / 中 / 远」可一键启用推荐距离。");
            } else {
                List<String> customParts = new ArrayList<>(2);
                if (uOn) customParts.add("解锁 " + thresholdLabel(uDbm));
                if (lOn) customParts.add("上锁 " + thresholdLabel(lDbm));
                presetDescLabel.setText("当前档位：自定义微调（" + String.join(" · ", customParts) + "）");
            }

            String earlyWarn = lOn ? KeySetupAdvisor.lockSafetyWarning(lDbm) : "";
            String farNotice = (lOn && earlyWarn.isEmpty()) ? KeySetupAdvisor.lockFarRangeNotice(lDbm) : "";
            if (!earlyWarn.isEmpty()) {
                int fill = dialogs.isDay() ? 0xfffff7e8 : 0x2ef5a623;
                int stroke = dialogs.isDay() ? 0xffe6a23c : 0x99f5a623;
                int ink = dialogs.isDay() ? 0xff8a4b08 : 0xffffd591;
                safetyBanner.setBackground(new SquircleDrawable(
                        fill, stroke, dp(12), Math.max(1f, dp(1))));
                safetyText.setTextColor(ink);
                safetyText.setText(earlyWarn);
                safetyBanner.setVisibility(View.VISIBLE);
            } else if (!farNotice.isEmpty()) {
                safetyBanner.setBackground(new SquircleDrawable(
                        dialogs.palette().primary(), dialogs.palette().border(), dp(12), Math.max(1f, dp(1))));
                safetyText.setTextColor(dialogs.palette().muted());
                safetyText.setText(farNotice);
                safetyBanner.setVisibility(View.VISIBLE);
            } else {
                safetyBanner.setVisibility(View.GONE);
            }
        };
        syncStateRef[0] = syncPresetHighlight;

        java.util.function.Consumer<KeySetupAdvisor.DistancePreset> applyPreset = preset -> {
            if (!unlock.isChecked() && !lock.isChecked()) {
                unlock.setChecked(true);
                lock.setChecked(true);
            }
            linkingSliders[0] = true;
            try {
                unlockSlider.setProgress(preset.unlockDbm - GalaxyUnlockProfiles.MIN_DBM);
                lockSlider.setProgress(preset.lockDbm - GalaxyUnlockProfiles.MIN_LOCK_DBM);
            } finally {
                linkingSliders[0] = false;
            }
            gap.setText(defaultGapCopy);
            syncPresetHighlight.run();
            String toast = "已应用「" + preset.title + "」";
            if (preset == KeySetupAdvisor.DistancePreset.CLOSE) {
                toast += "（触发较早，建议关联车载蓝牙防车内误锁）";
            }
            message(toast);
        };
        closePresetBtn.setOnClickListener(v -> applyPreset.accept(KeySetupAdvisor.DistancePreset.CLOSE));
        stdPresetBtn.setOnClickListener(v -> applyPreset.accept(KeySetupAdvisor.DistancePreset.STANDARD));
        farPresetBtn.setOnClickListener(v -> applyPreset.accept(KeySetupAdvisor.DistancePreset.FAR));

        startLiveCalibrationSampler(liveSignalLabel);
        pinUnlockBtn.setOnClickListener(v -> {
            int currentLockDbm = GalaxyUnlockProfiles.MIN_LOCK_DBM + lockSlider.getProgress();
            KeySetupAdvisor.CalibrationResult res = KeySetupAdvisor.calibrateUnlockFromSamples(liveRssiWindow, currentLockDbm);
            if (res == null) {
                message("暂未收到有效车机蓝牙信号，请走近爱车旁再试");
                return;
            }
            if (!unlock.isChecked()) unlock.setChecked(true);
            linkingSliders[0] = true;
            try {
                unlockSlider.setProgress(res.unlockDbm() - GalaxyUnlockProfiles.MIN_DBM);
                lockSlider.setProgress(res.lockDbm() - GalaxyUnlockProfiles.MIN_LOCK_DBM);
            } finally {
                linkingSliders[0] = false;
            }
            gap.setText(defaultGapCopy);
            syncPresetHighlight.run();
            message(res.message());
        });
        pinLockBtn.setOnClickListener(v -> {
            int currentUnlockDbm = GalaxyUnlockProfiles.MIN_DBM + unlockSlider.getProgress();
            KeySetupAdvisor.CalibrationResult res = KeySetupAdvisor.calibrateLockFromSamples(liveRssiWindow, currentUnlockDbm);
            if (res == null) {
                message("暂未收到有效车机蓝牙信号，请站在期望锁车的位置且保持蓝牙在范围内再试");
                return;
            }
            if (!lock.isChecked()) lock.setChecked(true);
            linkingSliders[0] = true;
            try {
                unlockSlider.setProgress(res.unlockDbm() - GalaxyUnlockProfiles.MIN_DBM);
                lockSlider.setProgress(res.lockDbm() - GalaxyUnlockProfiles.MIN_LOCK_DBM);
            } finally {
                linkingSliders[0] = false;
            }
            gap.setText(defaultGapCopy);
            syncPresetHighlight.run();
            message(res.message());
        });
        Switch plugged = addActionToggleWithInfo(
                content,
                "车辆已插枪时暂停本方案",
                "检测到卡片显示已插枪或充电中时暂停自动解闭锁",
                settings.pauseWhenPlugged(),
                () -> showQuickInfo("车辆已插枪暂停",
                        "官方小组件出现已插枪或充电中状态时自动暂停本方案的靠近解锁与离开上锁；拔枪且连续观察 60 秒未再出现充电态后自动恢复。"));
        LinearLayout route = group();
        Switch notification = null;
        if (galaxy) {
            add(route, heading("控锁方式"), 0);
            notification = addActionToggle(route, "优先官方通知", settings.preferNotification());
            add(route, label("通知按钮可用时优先使用，其余情况使用官方小组件。"), 3);
            add(content, route, 12);
        }
        Runnable showDistances = () -> {
            unlockDistance.setVisibility(unlock.isChecked() ? View.VISIBLE : View.GONE);
            lockDistance.setVisibility(lock.isChecked() ? View.VISIBLE : View.GONE);
            gap.setVisibility(unlock.isChecked() && lock.isChecked() ? View.VISIBLE : View.GONE);
            route.setVisibility(unlock.isChecked() || lock.isChecked() ? View.VISIBLE : View.GONE);
            syncPresetHighlight.run();
        };
        unlock.setOnCheckedChangeListener((view, checked) -> showDistances.run());
        lock.setOnCheckedChangeListener((view, checked) -> showDistances.run());
        showDistances.run();
        return new ActionEditor(unlock, unlockSlider, lock, lockSlider, pocket, notification, plugged);
    }

    private void stylePresetButton(Button btn, boolean selected) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        boolean glass = dialogs.isMiuixGlassBlurEnabled();
        int fill = selected
                ? MiuixUiPrimitives.glassTileFill(day, true, glass)
                : MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, selected);
        float strokePx = stroke == 0 ? 0f : (selected ? Math.max(1.5f, dp(2)) : Math.max(1f, dp(1) * 0.65f));
        btn.setBackground(new SquircleDrawable(fill, stroke, dp(13), strokePx));
        btn.setTextColor(selected ? dialogs.palette().accent() : dialogs.palette().ink());
        btn.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private Switch addActionToggle(LinearLayout content, String action, boolean enabled) {
        LinearLayout row = row();
        row.addView(label(action, 14, true, dialogs.palette().ink()), new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = addProfileSwitch(row, action, enabled);
        add(content, row, 4);
        return toggle;
    }

    private Switch addActionToggleWithInfo(LinearLayout content,
                                           String titleText,
                                           String shortSub,
                                           boolean enabled,
                                           Runnable onInfoClick) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(48));
        LinearLayout copy = column();
        LinearLayout titleLine = row();
        titleLine.addView(label(titleText, 14, true, dialogs.palette().ink()),
                new LinearLayout.LayoutParams(-2, -2));
        if (onInfoClick != null) {
            TextView badge = buildMiniInfoBadge(titleText, onInfoClick);
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.setMarginStart(dp(5));
            titleLine.addView(badge, badgeLp);
        }
        add(copy, titleLine, 0);
        if (shortSub != null && !shortSub.isEmpty()) {
            add(copy, label(shortSub, 12, false, dialogs.palette().muted()), 2);
        }
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        copyLp.setMarginEnd(dp(8));
        row.addView(copy, copyLp);
        Switch toggle = addProfileSwitch(row, titleText, enabled);
        row.setOnClickListener(v -> {
            if (toggle.isEnabled()) toggle.toggle();
        });
        add(content, row, 6);
        return toggle;
    }

    private TextView buildMiniInfoBadge(String titleText, Runnable onClick) {
        TextView badge = new TextView(dialogs.context());
        badge.setText("ⓘ");
        badge.setTextSize(12f);
        badge.setTextColor(dialogs.palette().accent());
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        badge.setContentDescription(titleText + "详细说明");
        badge.setClickable(true);
        badge.setFocusable(true);
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        badge.setBackground(new SquircleDrawable(day ? 0x14256FF0 : 0x24599CFF, 0, dp(99), 0f));
        HandheldMotion.attachSpringPress(badge);
        badge.setOnClickListener(v -> onClick.run());
        return badge;
    }

    private TextView buildCompactLinkPill(String text, Runnable onClick) {
        TextView pill = new TextView(dialogs.context());
        pill.setText(text);
        pill.setTextSize(12f);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setTextColor(dialogs.palette().accent());
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(10), dp(5), dp(10), dp(5));
        pill.setClickable(true);
        pill.setFocusable(true);
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        pill.setBackground(new SquircleDrawable(day ? 0x14256FF0 : 0x24599CFF, 0, dp(99), 0f));
        HandheldMotion.attachSpringPress(pill);
        if (onClick != null) {
            pill.setOnClickListener(v -> onClick.run());
        }
        return pill;
    }

    private void showQuickInfo(String titleText, String detail) {
        planDialog(titleText)
                .setMessage(detail)
                .setPositiveButton("知道了", null)
                .show();
    }

    private boolean checkDistances(GalaxyUnlockProfiles.Actions settings) {
        if (settings.distancesValid()) return true;
        message("防反复跳锁：请将上锁设为 "
                + thresholdLabel(GalaxyUnlockProfiles.maxLockDbm(settings.unlockDbm()))
                + " 或更远，或将解锁调近至 "
                + thresholdLabel(GalaxyUnlockProfiles.minUnlockDbm(settings.lockDbm())));
        return false;
    }

    static String profileSummaryLabel(GalaxyUnlockProfiles.Profile profile) {
        String wifiTag = profile.wifiSsids().isEmpty() ? "" : " · 含 Wi-Fi";
        if (profile.mode() == GalaxyUnlockProfiles.PlaceMode.EXCLUDE_ALL) {
            return "排除此地点 · 完全暂停 · "
                    + GalaxyUnlockProfiles.formatRadiusLabel(profile.radiusMetres()) + wifiTag;
        }
        if (profile.mode() == GalaxyUnlockProfiles.PlaceMode.EXCLUDE_UNLOCK_ONLY) {
            return "排除此地点 · 仅禁靠近解锁 · "
                    + GalaxyUnlockProfiles.formatRadiusLabel(profile.radiusMetres()) + wifiTag;
        }
        String base = actionsLabel(profile.actions());
        String radiusTag = profile.radiusMetres() != GalaxyUnlockProfiles.LEGACY_PLACE_RADIUS_METRES
                ? " · " + GalaxyUnlockProfiles.formatRadiusLabel(profile.radiusMetres())
                : "";
        return base + radiusTag + wifiTag;
    }

    private static String formatPlaceWifiSummary(List<String> ssids) {
        if (ssids == null || ssids.isEmpty()) return "未关联 ›";
        if (ssids.size() == 1) return ssids.get(0) + " ▾";
        return ssids.get(0) + " 等 " + ssids.size() + " 个 ▾";
    }

    private LinearLayout buildConcentricSegmentedTabs(String[] labels, int initialSelectedIndex, IntConsumer onSelect) {
        LinearLayout track = row();
        track.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(3);
        track.setPadding(pad, pad, pad, pad);
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        int trackFill = day ? 0x101A2538 : 0x22FFFFFF;
        track.setBackground(new SquircleDrawable(trackFill, 0, dp(15), 0f));

        int[] selected = {Math.max(0, Math.min(labels.length - 1, initialSelectedIndex))};
        TextView[] tabs = new TextView[labels.length];
        Runnable applyStyles = () -> {
            for (int i = 0; i < tabs.length; i++) {
                boolean active = (i == selected[0]);
                TextView tab = tabs[i];
                tab.setTypeface(Typeface.create(active ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
                tab.setTextColor(active ? dialogs.palette().ink() : dialogs.palette().muted());
                if (active) {
                    int fill = day ? 0xFFFFFFFF : 0x2EFFFFFF;
                    int stroke = day ? 0x14000000 : 0x26FFFFFF;
                    float strokePx = Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
                    tab.setBackground(new SquircleDrawable(fill, stroke, dp(12), strokePx));
                } else {
                    tab.setBackground(null);
                }
            }
        };
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView tab = new TextView(dialogs.context());
            tab.setText(labels[i]);
            tab.setTextSize(13f);
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(dp(34));
            tab.setPadding(dp(10), dp(6), dp(10), dp(6));
            tab.setClickable(true);
            tab.setFocusable(true);
            HandheldMotion.attachSpringPress(tab);
            tab.setOnClickListener(v -> {
                if (selected[0] == index) return;
                selected[0] = index;
                applyStyles.run();
                if (onSelect != null) onSelect.accept(index);
            });
            tabs[i] = tab;
            track.addView(tab, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        applyStyles.run();
        return track;
    }

    private void showRadiusPickerDialog(Draft draft, Runnable onUpdated) {
        int[] presets = GalaxyUnlockProfiles.RADIUS_PRESETS_METRES;
        String[] labels = {
                "100 米（院落 / 独立车库）",
                "200 米（推荐 · 住宅小区）",
                "350 米（园区 / 写字楼）",
                "500 米（大型社区）",
                "1.5 公里（宽泛兼容）"
        };
        int checked = 1;
        for (int i = 0; i < presets.length; i++) {
            if (presets[i] == draft.radiusMetres) {
                checked = i;
                break;
            }
        }
        planDialog("选择有效范围")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    if (which >= 0 && which < presets.length) {
                        draft.radiusMetres = presets[which];
                        draft.radiusManuallyChosen = true;
                        if (onUpdated != null) onUpdated.run();
                    }
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showPlaceWifiPickerDialog(Draft draft, Runnable onUpdated) {
        var selected = new java.util.LinkedHashSet<>(draft.wifiSsids);
        LinearLayout content = column();
        add(content, label("连上所选 Wi-Fi 时免定位即刻命中本方案（可选）：", 12, false, dialogs.palette().muted()), 0);
        TextView currentSignal = summary("");
        add(content, currentSignal, 6);
        LinearLayout rows = group();
        add(content, rows, 6);

        LinearLayout manualRow = row();
        EditText manualInput = new EditText(dialogs.context());
        manualInput.setSingleLine(true);
        manualInput.setHint("手动输入 Wi-Fi 名称（SSID）");
        manualInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        dialogs.styleInput(manualInput);
        manualRow.addView(manualInput, new LinearLayout.LayoutParams(0, -2, 1f));
        Button manualAdd = button("添加", null);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, -2);
        addLp.setMarginStart(dp(8));
        manualRow.addView(manualAdd, addLp);
        add(content, manualRow, 8);

        Runnable render = () -> {
            var live = NetworkSuppressionGate.readCurrentSnapshot(activity);
            String current = live.ssid();
            currentSignal.setText(live.hasSsid() ? "当前连接：" + current : "当前未连接 Wi-Fi");
            boolean allowed = GalaxyUnlockLocation.preciseAllowed(activity);
            var manager = activity.getSystemService(android.location.LocationManager.class);
            boolean locOn = manager != null && manager.isLocationEnabled();
            var visible = allowed && locOn ? nearbyNetworks() : List.<String>of();
            var retained = new ArrayList<>(draft.wifiSsids);
            retained.addAll(selected);
            var choices = NetworkSuppressionGate.choices(current, retained, visible);
            rows.removeAllViews();
            for (String ssid : choices) {
                var cb = new android.widget.CheckBox(dialogs.context());
                String suffix = ssid.equals(current) ? "  ·  当前连接" : "";
                cb.setText(ssid + suffix);
                cb.setTextColor(dialogs.palette().ink());
                cb.setMinHeight(dp(44));
                cb.setChecked(selected.contains(ssid));
                cb.setOnCheckedChangeListener((btn, checked) -> {
                    if (checked) selected.add(ssid);
                    else selected.remove(ssid);
                });
                add(rows, cb, 0);
            }
        };
        manualAdd.setOnClickListener(v -> {
            String candidate = NetworkSuppressionGate.normalizeSsid(manualInput.getText().toString());
            if (candidate.isEmpty()) return;
            selected.add(candidate);
            manualInput.setText("");
            render.run();
        });
        render.run();

        planDialog("关联地点 Wi-Fi")
                .setView(scroll(content))
                .setNegativeButton("取消", null)
                .setNeutralButton("清空", (d, w) -> {
                    draft.wifiSsids.clear();
                    if (onUpdated != null) onUpdated.run();
                })
                .setPositiveButton("确定", (d, w) -> {
                    draft.wifiSsids.clear();
                    draft.wifiSsids.addAll(selected);
                    if (onUpdated != null) onUpdated.run();
                })
                .show();
    }

    private static String actionsLabel(GalaxyUnlockProfiles.Actions actions) {
        List<String> labels = new ArrayList<>();
        if (actions.unlock()) {
            labels.add("解锁 " + thresholdLabel(actions.unlockDbm()));
            if (actions.pocketUnlock()) labels.add("口袋补偿");
        }
        if (actions.lock()) labels.add("上锁 " + thresholdLabel(actions.lockDbm()));
        if (!labels.isEmpty() && actions.preferNotification()) labels.add("优先官方通知");
        if (!labels.isEmpty() && actions.pauseWhenPlugged()) labels.add("插枪时暂停");
        return labels.isEmpty() ? "未启用自动动作" : String.join(" · ", labels);
    }

    private SeekBar addSensitivity(LinearLayout content, String title, int initial, int min, int max,
                                   SliderKind kind, SliderDragObserver observer) {
        LinearLayout card = surface();
        int clampedInitial = Math.max(min, Math.min(max, initial));
        TextView current = summary(formatSliderValue(kind, clampedInitial));
        LinearLayout header = row();
        header.addView(label(title, 15, true, dialogs.palette().ink()), new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(current);
        add(card, header, 0);

        SeekBar slider = new SeekBar(dialogs.context());
        slider.setContentDescription(title + "阈值");
        slider.setMax(max - min);
        slider.setProgress(clampedInitial - min);
        slider.setThumbTintList(ColorStateList.valueOf(dialogs.palette().accent()));
        slider.setProgressTintList(ColorStateList.valueOf(dialogs.palette().accent()));

        TextView feelHint = kind == SliderKind.WIFI ? null : label(describeSliderFeel(kind, clampedInitial));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar view, int progress, boolean fromUser) {
                int dbm = min + progress;
                current.setText(formatSliderValue(kind, dbm));
                if (feelHint != null) {
                    feelHint.setText(describeSliderFeel(kind, dbm));
                }
                if (observer != null) {
                    observer.onChanged(dbm, fromUser);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar view) {}
            @Override public void onStopTrackingTouch(SeekBar view) {}
        });
        card.addView(slider, new LinearLayout.LayoutParams(-1, dp(44)));
        LinearLayout endpoints = row();
        String leftEndpoint = switch (kind) {
            case WIFI -> "较弱信号也抑制";
            case BLE_LOCK -> "走更远才锁（宽松防误锁）";
            case BLE_UNLOCK -> "更远触发（提前迎宾）";
        };
        String rightEndpoint = switch (kind) {
            case WIFI -> "仅强信号抑制";
            case BLE_LOCK -> "走几步早锁（强信号车型）";
            case BLE_UNLOCK -> "更近触发（贴身防误开）";
        };
        endpoints.addView(label(leftEndpoint, 12, false, dialogs.palette().muted()), new LinearLayout.LayoutParams(0, -2, 1));
        endpoints.addView(label(rightEndpoint, 12, false, dialogs.palette().muted()));
        add(card, endpoints, 0);
        if (feelHint != null) {
            add(card, feelHint, 6);
        }
        add(content, card, 12);
        return slider;
    }

    private static String formatSliderValue(SliderKind kind, int dbm) {
        return kind == SliderKind.WIFI
                ? KeySetupAdvisor.formatWifiThresholdLabel(dbm)
                : thresholdLabel(dbm);
    }

    private static String describeSliderFeel(SliderKind kind, int dbm) {
        return switch (kind) {
            case BLE_UNLOCK -> KeySetupAdvisor.describeUnlockThresholdFeel(dbm);
            case BLE_LOCK -> KeySetupAdvisor.describeLockThresholdFeel(dbm);
            case WIFI -> "";
        };
    }

    private static String thresholdLabel(int dbm) { return KeySetupAdvisor.formatThresholdLabel(dbm); }

    @SuppressLint("MissingPermission")
    private void startLiveCalibrationSampler(TextView signalLabel) {
        stopLiveCalibrationSampler();
        GarageApp app = (GarageApp) activity.getApplication();
        GenericKeyProfile boundProfile = currentBoundPickerProfile(app);
        Runnable refreshLabel = () -> {
            GalaxyProximity.Signal activeSig = currentMonitoringSignal(app);
            if (activeSig != null) {
                pushLiveRssiSample(activeSig.dbm());
            }
            int median = KeySetupAdvisor.medianValidRssi(liveRssiWindow);
            if (median != Integer.MIN_VALUE) {
                signalLabel.setText("当前实测车机信号：" + KeySetupAdvisor.describeSignalDistance(median)
                        + " · " + String.valueOf(median).replace('-', '−') + " dBm");
            } else {
                signalLabel.setText("当前实测车机信号：暂未收到车机信号（靠近爱车后可点下方按钮一键站位标定）");
            }
        };
        livePollTick = new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    stopLiveCalibrationSampler();
                    return;
                }
                if (liveCalibConnectedRssi != null && currentMonitoringSignal(app) == null) {
                    long nowElapsed = android.os.SystemClock.elapsedRealtime();
                    boolean noRecentAd = lastLiveBroadcastAtMs < 0L || (nowElapsed - lastLiveBroadcastAtMs) > 3_000L;
                    BluetoothManager mgr = activity.getSystemService(BluetoothManager.class);
                    BluetoothAdapter adp = mgr == null ? null : mgr.getAdapter();
                    if (adp != null && adp.isEnabled()) {
                        liveCalibConnectedRssi.update(adp, nowElapsed, noRecentAd, () -> true);
                    }
                }
                refreshLabel.run();
                liveHandler.postDelayed(this, 1_000L);
            }
        };
        refreshLabel.run();
        liveHandler.postDelayed(livePollTick, 1_000L);

        if (boundProfile == null || !boundProfile.isValid() || GalaxyKeyScan.missingPermissions(activity).length != 0) {
            return;
        }
        BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter btAdapter = manager == null ? null : manager.getAdapter();
        if (btAdapter == null || !btAdapter.isEnabled()) return;

        String connectedKeyAddr = resolveConnectedCalibrationAddress(manager, btAdapter, boundProfile);
        boolean calibProbeMode = false;
        if (connectedKeyAddr.isEmpty() && generic) {
            connectedKeyAddr = GenericKeyProbePolicy.resolveBondedTargetAddress(btAdapter, boundProfile);
            calibProbeMode = !connectedKeyAddr.isEmpty();
        }
        if (!connectedKeyAddr.isEmpty()) {
            liveCalibConnectedRssi = new GalaxyConnectedRssi(activity, liveHandler, connectedKeyAddr, (rssi, at) -> {
                pushLiveRssiSample(rssi);
                refreshLabel.run();
            });
            liveCalibConnectedRssi.setProbeMode(calibProbeMode);
            liveCalibConnectedRssi.setPollIntervalMs(GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS);
            liveCalibConnectedRssi.update(btAdapter, android.os.SystemClock.elapsedRealtime(), true, () -> true);
        }

        BluetoothLeScanner scanner = btAdapter.getBluetoothLeScanner();
        if (scanner == null) return;
        GenericKeyBroadcastParser.StickyNameCache cache = new GenericKeyBroadcastParser.StickyNameCache();
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int callbackType, ScanResult result) {
                if (liveCalibCallback != this || result == null || result.getDevice() == null) return;
                String addr;
                try {
                    addr = GenericKeyProfile.normalizeMac(result.getDevice().getAddress());
                } catch (SecurityException denied) {
                    return;
                }
                GenericKeyBroadcastParser.ParsedAd parsed = GenericKeyBroadcastParser.parseScanResult(result, cache);
                if (boundProfile.matchesAdvertisement(addr, parsed.name())) {
                    liveHandler.post(() -> {
                        lastLiveBroadcastAtMs = android.os.SystemClock.elapsedRealtime();
                        pushLiveRssiSample(result.getRssi());
                        refreshLabel.run();
                    });
                }
            }
        };
        try {
            ScanSettings scanSettings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0L)
                    .build();
            liveCalibScanner = scanner;
            liveCalibCallback = cb;
            try {
                scanner.startScan(null, scanSettings, cb);
            } catch (RuntimeException vendorRequiresFilterList) {
                scanner.startScan(List.of(new ScanFilter.Builder().build()), scanSettings, cb);
            }
        } catch (RuntimeException ignored) {
            liveCalibScanner = null;
            liveCalibCallback = null;
        }
    }

    private void pushLiveRssiSample(int rssi) {
        if (rssi < -115 || rssi > -25) return;
        liveRssiWindow.add(rssi);
        while (liveRssiWindow.size() > 5) {
            liveRssiWindow.remove(0);
        }
    }

    private GalaxyProximity.Signal currentMonitoringSignal(GarageApp app) {
        if (galaxy) {
            GalaxyProximity gp = app.loadedCarKey();
            return gp == null ? null : gp.signal();
        }
        if (generic) {
            return app.genericKey.signal();
        }
        return app.lynkKey.signal();
    }

    @SuppressLint("MissingPermission")
    private static String resolveConnectedCalibrationAddress(BluetoothManager manager,
                                                             BluetoothAdapter btAdapter,
                                                             GenericKeyProfile profile) {
        if (manager == null || btAdapter == null || profile == null) return "";
        for (String addr : profile.knownKeyAddresses()) {
            if (!BluetoothAdapter.checkBluetoothAddress(addr)) continue;
            try {
                android.bluetooth.BluetoothDevice dev = btAdapter.getRemoteDevice(addr);
                if (BleCarTransport.isLowEnergyDeviceConnected(manager, dev)) {
                    return addr;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return "";
    }

    private GenericKeyProfile currentBoundPickerProfile(GarageApp app) {
        if (galaxy) {
            GalaxyProximity gp = app.loadedCarKey();
            return gp == null ? GenericKeyProfile.EMPTY : gp.toPickerProfile();
        }
        if (generic) {
            return app.genericKey.profile();
        }
        return app.lynkKey.toPickerProfile();
    }

    @SuppressLint("MissingPermission")
    private void stopLiveCalibrationSampler() {
        if (livePollTick != null) {
            liveHandler.removeCallbacks(livePollTick);
            livePollTick = null;
        }
        liveRssiWindow.clear();
        lastLiveBroadcastAtMs = -1L;
        if (liveCalibConnectedRssi != null) {
            liveCalibConnectedRssi.stop();
            liveCalibConnectedRssi = null;
        }
        BluetoothLeScanner scanner = liveCalibScanner;
        ScanCallback cb = liveCalibCallback;
        liveCalibScanner = null;
        liveCalibCallback = null;
        if (scanner != null && cb != null) {
            try {
                scanner.stopScan(cb);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static String periodLabel(GalaxyUnlockProfiles.Period period) {
        return dayLabel(period.days()) + " · " + clock(period.startMinute()) + "–"
                + (period.endMinute() < period.startMinute() ? "次日 " : "") + clock(period.endMinute());
    }

    private static String dayLabel(int days) {
        if (days == GalaxyUnlockProfiles.EVERY_DAY) return "每天";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < DAYS.length; i++) if ((days & (1 << i)) != 0) names.add(DAYS[i]);
        return names.isEmpty() ? "选择日期" : String.join("、", names);
    }

    private static String clock(int minute) { return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60); }

    private LinearLayout column() {
        LinearLayout content = group();
        content.setPadding(dp(20), dp(2), dp(20), dp(16));
        return content;
    }

    private LinearLayout group() {
        LinearLayout view = new LinearLayout(dialogs.context());
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(dialogs.context());
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private LinearLayout valueRow(String title, String value) {
        LinearLayout row = row();
        row.addView(label(title, 16, true, dialogs.palette().ink()), new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) row.addView(summary(value));
        return row;
    }

    private LinearLayout surface() {
        LinearLayout panel = group();
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        panel.setBackground(new SquircleDrawable(fill, stroke, dp(16), strokePx));
        panel.setPadding(dp(13), dp(11), dp(13), dp(11));
        return panel;
    }

    private void clickable(View view, Runnable action) {
        int ripple = (dialogs.palette().accent() & 0x00ffffff) | 0x26000000;
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(ripple), null,
                new SquircleDrawable(Color.WHITE, 0, dp(15), 0f)));
        view.setFocusable(true);
        HandheldMotion.attachSpringPress(view);
        view.setOnClickListener(ignored -> action.run());
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setClipToPadding(false);
        scroll.addView(content);
        return scroll;
    }

    private void returnToListOnBack(AlertDialog editor) {
        editor.setCanceledOnTouchOutside(false);
        editor.setOnCancelListener(dialog -> show());
    }

    private TextView heading(String value) {
        TextView view = label(value, 14, true, dialogs.palette().ink());
        view.setAccessibilityHeading(true);
        return view;
    }

    private TextView summary(String value) { return label(value, 13, true, dialogs.palette().accent()); }

    private TextView label(String value) { return label(value, 13, false, dialogs.palette().muted()); }

    private TextView label(String value, int size, boolean bold, int color) {
        TextView text = new TextView(dialogs.context());
        text.setText(value);
        text.setGravity(Gravity.START | Gravity.TOP);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setLineSpacing(dp(2), 1f);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private AlertDialog.Builder planDialog(String title) {
        return dialogs.builder().setTitle(title);
    }

    private Button button(String title, Runnable click) {
        Button button = new Button(dialogs.context());
        dialogs.styleField(button);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setText(title);
        if (click != null) button.setOnClickListener(view -> click.run());
        return button;
    }

    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
