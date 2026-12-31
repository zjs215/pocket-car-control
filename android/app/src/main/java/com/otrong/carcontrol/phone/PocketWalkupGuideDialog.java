package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * MIUIX progressive-disclosure sheet uniting:
 * <ul>
 *   <li>Tab 0: <b>熄屏揣兜实测</b> (real screen-off in-pocket walk-up coach with pocket double-pulse
 *       haptic departure cue and 1-tap threshold calibration);</li>
 *   <li>Tab 1: <b>亮屏广播演练</b> (90s read-only broadcast rehearsal + synthetic demo replay).</li>
 * </ul>
 */
final class PocketWalkupGuideDialog {

    interface Bridge {
        boolean isControlArmed();
        boolean isMonitoringActive();
        boolean isUnlockEnabled();
        boolean isWashPaused();
        boolean isChargingPaused();
        boolean isWifiSuppressed();
        boolean isForegroundRelayMissing();
        boolean isKeepAliveRestricted();
        GalaxyUnlockProfiles unlockProfiles();
        GalaxyProximity.ScanState currentScanState();
        GalaxyProximity.Signal currentSignal();
        String currentStatusText();
        String currentJourneyText();
        void requestControlArm();
        void enableMonitorAndUnlock();
        void pauseMonitorForRehearsal();
        void openKeyPreferences();
        void openKeepAliveSelfTest();
        void openShizukuSettings();
        void startBrightScreenRehearsal();
        void notifySettingsChanged();
    }

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final String vehicleName;
    private final Bridge bridge;
    private final Handler main = new Handler(Looper.getMainLooper());

    private PocketWalkupCoach.Session activeSession;
    private Runnable refreshPocketView;
    private Runnable refreshRehearsalView;
    private BroadcastReceiver screenReceiver;

    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (activeSession == null || !activeSession.active()) {
                return;
            }
            stepActiveSession();
            if (refreshPocketView != null) {
                refreshPocketView.run();
            }
            if (activeSession != null && activeSession.active()) {
                main.postDelayed(this, 1000L);
            }
        }
    };

    PocketWalkupGuideDialog(Activity activity,
                            ThemeDialogs dialogs,
                            PhoneUiKit ui,
                            String vehicleName,
                            Bridge bridge) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.ui = ui;
        this.vehicleName = vehicleName == null ? "" : vehicleName.trim();
        this.bridge = bridge;
    }

    AlertDialog show() {
        final LinearLayout root = ui.column();
        root.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12));

        // Top 2-way segmented pill switcher: [熄屏揣兜实测] | [亮屏广播演练]
        LinearLayout tabBar = ui.row();
        final Button pocketTabBtn = makeTabPill(PocketWalkupCoach.GUIDE_TAB_POCKET);
        final Button rehearsalTabBtn = makeTabPill(PocketWalkupCoach.GUIDE_TAB_REHEARSAL);
        LinearLayout.LayoutParams tabLp0 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams tabLp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        tabLp1.setMarginStart(ui.dp(6));
        tabBar.addView(pocketTabBtn, tabLp0);
        tabBar.addView(rehearsalTabBtn, tabLp1);
        ui.add(root, tabBar, 0);

        // Tab 0 container: 熄屏揣兜实测
        final LinearLayout pocketBox = ui.column();
        buildPocketTab(pocketBox);
        ui.add(root, pocketBox, 10);

        // Tab 1 container: 亮屏广播演练
        final LinearLayout rehearsalBox = ui.column();
        buildRehearsalTab(rehearsalBox);
        rehearsalBox.setVisibility(View.GONE);
        ui.add(root, rehearsalBox, 10);

        final int[] selectedTab = new int[]{0};
        final Runnable syncTabs = new Runnable() {
            @Override
            public void run() {
                boolean pocketSelected = selectedTab[0] == 0;
                styleTabPill(pocketTabBtn, pocketSelected);
                styleTabPill(rehearsalTabBtn, !pocketSelected);
                pocketBox.setVisibility(pocketSelected ? View.VISIBLE : View.GONE);
                rehearsalBox.setVisibility(pocketSelected ? View.GONE : View.VISIBLE);
                if (pocketSelected && refreshPocketView != null) {
                    refreshPocketView.run();
                } else if (!pocketSelected && refreshRehearsalView != null) {
                    refreshRehearsalView.run();
                }
            }
        };
        pocketTabBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedTab[0] = 0;
                syncTabs.run();
            }
        });
        rehearsalTabBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedTab[0] = 1;
                syncTabs.run();
            }
        });
        syncTabs.run();

        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setClipToPadding(false);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        String title = vehicleName.isEmpty()
                ? BluetoothKeyPanelController.WALKUP_GUIDE_BUTTON_LABEL
                : (BluetoothKeyPanelController.WALKUP_GUIDE_BUTTON_LABEL + " · " + vehicleName);

        final AlertDialog sheet = dialogs.builder()
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();

        registerScreenReceiver();
        sheet.setOnDismissListener(d -> cleanup());
        return sheet;
    }

    private void buildPocketTab(LinearLayout box) {
        LinearLayout headerLine = ui.row();
        TextView subtitle = ui.text("还原锁屏揣兜衰减与后台车况回读", 13, PhoneUiKit.INK, true);
        headerLine.addView(subtitle, new LinearLayout.LayoutParams(-2, -2));
        TextView infoBadge = ui.infoBadge(PocketWalkupCoach.GUIDE_TAB_POCKET, new Runnable() {
            @Override
            public void run() {
                dialogs.builder()
                        .setTitle(PocketWalkupCoach.INFO_DIALOG_TITLE)
                        .setMessage(PocketWalkupCoach.INFO_DIALOG_BODY)
                        .setPositiveButton("知道了", null)
                        .show();
            }
        });
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
        badgeLp.setMarginStart(ui.dp(6));
        headerLine.addView(infoBadge, badgeLp);
        ui.add(box, headerLine, 0);

        final PhoneUiKit.HealthStatusBanner banner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(box, banner.root, 8);

        ui.add(box, ui.scopeTagGroup(PocketWalkupCoach.POCKET_STEP_TAGS), 8);

        final Button primaryBtn = ui.button("开始熄屏揣兜实测", new Runnable() {
            @Override
            public void run() {
                if (activeSession != null && activeSession.active()) {
                    activeSession.stop();
                    main.removeCallbacks(tickTask);
                    if (refreshPocketView != null) refreshPocketView.run();
                } else {
                    startGuidedWalkup();
                }
            }
        });
        ui.add(box, primaryBtn, 10);

        refreshPocketView = new Runnable() {
            @Override
            public void run() {
                GalaxyUnlockProfiles profiles = bridge.unlockProfiles();
                GalaxyUnlockProfiles.Actions defaults = profiles.defaults();
                if (activeSession != null && activeSession.active()) {
                    long now = SystemClock.elapsedRealtime();
                    PhoneUiKit.StatusTone tone = activeSession.departureArmed()
                            ? PhoneUiKit.StatusTone.READY
                            : PhoneUiKit.StatusTone.INFO;
                    banner.update(tone, activeSession.liveBannerSummary(now), "", null);
                    primaryBtn.setText("结束并查看诊断");
                    return;
                }
                if (activeSession != null && !activeSession.active()) {
                    final PocketWalkupCoach.Verdict verdict =
                            activeSession.diagnose(defaults.unlockDbm(), defaults.lockDbm());
                    Runnable fixAction = buildVerdictAction(verdict, profiles);
                    banner.update(verdict.tone, verdict.headline,
                            fixAction == null ? "" : verdict.actionLabel, fixAction);
                    primaryBtn.setText("重新开始熄屏实测");
                    return;
                }
                PocketWalkupCoach.Preflight preflight = PocketWalkupCoach.evaluatePreflight(
                        bridge.isControlArmed(),
                        bridge.isMonitoringActive(),
                        bridge.isUnlockEnabled(),
                        bridge.isWashPaused(),
                        bridge.isChargingPaused(),
                        bridge.isWifiSuppressed(),
                        bridge.isForegroundRelayMissing(),
                        bridge.isKeepAliveRestricted(),
                        PocketDetector.supported(activity),
                        defaults.pocketUnlock(),
                        defaults.unlockDbm());
                Runnable preflightAction = buildPreflightAction(preflight.action, profiles);
                banner.update(preflight.tone, preflight.summary,
                        preflightAction == null ? "" : preflight.actionLabel, preflightAction);
                primaryBtn.setText("开始熄屏揣兜实测");
            }
        };
    }

    private void buildRehearsalTab(final LinearLayout box) {
        final PhoneUiKit.HealthStatusBanner rehearsalBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(box, rehearsalBanner.root, 0);

        ui.add(box, ui.scopeTagGroup(BluetoothKeyPanelController.REHEARSAL_SCOPE_TAGS), 8);

        LinearLayout btnRow = ui.row();
        final Button startRehearsalBtn = ui.button("开始亮屏演练", new Runnable() {
            @Override
            public void run() {
                if (bridge.isMonitoringActive()) {
                    Toast.makeText(activity, "请先点击上方胶囊暂停自动监测", Toast.LENGTH_SHORT).show();
                    return;
                }
                bridge.startBrightScreenRehearsal();
            }
        });
        Button demoBtn = ui.button("示例回放", new Runnable() {
            @Override
            public void run() {
                BleKeyRehearsal demo = BleKeyRehearsal.example();
                dialogs.builder()
                        .setTitle("示例回放 · 合成信号")
                        .setMessage(demo.summary(30000L))
                        .setPositiveButton("关闭", null)
                        .show();
            }
        }, true);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams demoLp = new LinearLayout.LayoutParams(-2, -2);
        demoLp.setMarginStart(ui.dp(8));
        btnRow.addView(startRehearsalBtn, startLp);
        btnRow.addView(demoBtn, demoLp);
        ui.add(box, btnRow, 10);

        refreshRehearsalView = new Runnable() {
            @Override
            public void run() {
                boolean running = bridge.isMonitoringActive();
                if (running) {
                    rehearsalBanner.update(
                            PhoneUiKit.StatusTone.WARNING,
                            "自动监测开启中 · 只读广播演练需先暂停监测防真触发",
                            "暂停监测 ›",
                            new Runnable() {
                                @Override
                                public void run() {
                                    bridge.pauseMonitorForRehearsal();
                                    if (refreshRehearsalView != null) refreshRehearsalView.run();
                                }
                            });
                    startRehearsalBtn.setEnabled(false);
                } else {
                    rehearsalBanner.update(
                            PhoneUiKit.StatusTone.READY,
                            "只读扫描模式就绪 · 仅适用持续发广播的非连接态钥匙",
                            "",
                            null);
                    startRehearsalBtn.setEnabled(true);
                }
            }
        };
    }

    private void startGuidedWalkup() {
        if (!bridge.isControlArmed()) {
            bridge.requestControlArm();
            return;
        }
        if (!bridge.isMonitoringActive() || !bridge.isUnlockEnabled()) {
            bridge.enableMonitorAndUnlock();
        }
        int baselineUnlocks = PocketWalkupCoach.countUnlockDispatchesInJourney(bridge.currentJourneyText());
        activeSession = new PocketWalkupCoach.Session(SystemClock.elapsedRealtime(), baselineUnlocks);
        stepActiveSession();
        if (refreshPocketView != null) refreshPocketView.run();
        main.removeCallbacks(tickTask);
        main.postDelayed(tickTask, 1000L);
        Toast.makeText(activity, "请按电源键锁屏并揣入裤兜，远离爱车等震动两下后再走近", Toast.LENGTH_LONG).show();
    }

    private void stepActiveSession() {
        if (activeSession == null || !activeSession.active()) return;
        boolean screenOff = !isScreenInteractive();
        GalaxyProximity.Signal sig = bridge.currentSignal();
        GalaxyProximity.ScanState scan = bridge.currentScanState();
        String status = bridge.currentStatusText();
        String journey = bridge.currentJourneyText();
        boolean pausedByEnv = bridge.isWashPaused()
                || bridge.isChargingPaused()
                || bridge.isWifiSuppressed()
                || scan == GalaxyProximity.ScanState.PAUSED;
        boolean farConfirmed = PocketWalkupCoach.statusShowsConfirmedFarOrAbsent(status, journey);
        int unlockCount = PocketWalkupCoach.countUnlockDispatchesInJourney(journey);
        boolean readbackBlocked = PocketWalkupCoach.statusShowsReadbackWaitOrTimeout(status, journey);

        activeSession.step(
                SystemClock.elapsedRealtime(),
                screenOff,
                sig != null,
                sig == null ? -127 : sig.dbm(),
                sig == null ? null : sig.band(),
                pausedByEnv,
                farConfirmed,
                unlockCount,
                readbackBlocked);

        if (activeSession.takeDepartureArmedHaptic()) {
            pulsePocketDoubleHaptic();
        }
    }

    private Runnable buildPreflightAction(PocketWalkupCoach.PreflightAction action,
                                          final GalaxyUnlockProfiles profiles) {
        switch (action) {
            case ARM_CONTROL:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.requestControlArm();
                    }
                };
            case ENABLE_MONITOR_AND_UNLOCK:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.enableMonitorAndUnlock();
                        if (refreshPocketView != null) refreshPocketView.run();
                    }
                };
            case OPEN_PREFERENCES:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.openKeyPreferences();
                    }
                };
            case OPEN_KEEPALIVE_CHECK:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.openKeepAliveSelfTest();
                    }
                };
            case OPEN_SHIZUKU_SETTINGS:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.openShizukuSettings();
                    }
                };
            case ENABLE_POCKET_COMPENSATION:
                return new Runnable() {
                    @Override
                    public void run() {
                        GalaxyUnlockProfiles.Actions cur = profiles.defaults();
                        profiles.setDefaults(new GalaxyUnlockProfiles.Actions(
                                cur.unlock(), cur.unlockDbm(), cur.lock(), cur.lockDbm(),
                                true, cur.preferNotification(), cur.pauseWhenPlugged()));
                        bridge.notifySettingsChanged();
                        Toast.makeText(activity, "已开启默认方案「口袋补偿」", Toast.LENGTH_SHORT).show();
                        if (refreshPocketView != null) refreshPocketView.run();
                    }
                };
            default:
                return null;
        }
    }

    private Runnable buildVerdictAction(final PocketWalkupCoach.Verdict verdict,
                                        final GalaxyUnlockProfiles profiles) {
        switch (verdict.kind) {
            case NEVER_SCREEN_OFF:
            case DEPARTURE_NOT_ARMED:
                return new Runnable() {
                    @Override
                    public void run() {
                        startGuidedWalkup();
                    }
                };
            case ENV_SUPPRESSED:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.openKeyPreferences();
                    }
                };
            case NO_SCREEN_OFF_SIGNAL:
                return new Runnable() {
                    @Override
                    public void run() {
                        if (bridge.isKeepAliveRestricted()) {
                            bridge.openKeepAliveSelfTest();
                        } else {
                            bridge.openKeyPreferences();
                        }
                    }
                };
            case POCKET_SIGNAL_BELOW_THRESHOLD:
                return new Runnable() {
                    @Override
                    public void run() {
                        if (verdict.suggestedTuning != null) {
                            GalaxyUnlockProfiles.Actions cur = profiles.defaults();
                            boolean pocketOn = cur.pocketUnlock() || PocketDetector.supported(activity);
                            profiles.setDefaults(new GalaxyUnlockProfiles.Actions(
                                    true,
                                    verdict.suggestedTuning.unlockDbm,
                                    cur.lock(),
                                    verdict.suggestedTuning.lockDbm,
                                    pocketOn,
                                    cur.preferNotification(),
                                    cur.pauseWhenPlugged()));
                            bridge.notifySettingsChanged();
                            activeSession = null;
                            Toast.makeText(activity,
                                    "已匹配揣兜信号：解锁 " + verdict.suggestedTuning.unlockDbm
                                            + " dBm / 上锁 " + verdict.suggestedTuning.lockDbm + " dBm",
                                    Toast.LENGTH_LONG).show();
                            if (refreshPocketView != null) refreshPocketView.run();
                        } else {
                            bridge.openKeyPreferences();
                        }
                    }
                };
            case READBACK_OR_RELAY_TIMEOUT:
                return new Runnable() {
                    @Override
                    public void run() {
                        bridge.openShizukuSettings();
                    }
                };
            default:
                return null;
        }
    }

    private boolean isScreenInteractive() {
        try {
            PowerManager pm = (PowerManager) activity.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    private void pulsePocketDoubleHaptic() {
        try {
            Vibrator vib = null;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) activity.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) vib = vm.getDefaultVibrator();
            } else {
                vib = (Vibrator) activity.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib != null && vib.hasVibrator()) {
                long[] timings = new long[]{0L, 140L, 110L, 180L};
                vib.vibrate(VibrationEffect.createWaveform(timings, -1));
            }
        } catch (Throwable ignored) {
        }
    }

    private void registerScreenReceiver() {
        if (screenReceiver != null) return;
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (activeSession != null && activeSession.active()) {
                            stepActiveSession();
                        }
                        if (refreshPocketView != null) refreshPocketView.run();
                    }
                });
            }
        };
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                activity.registerReceiver(screenReceiver, filter);
            }
        } catch (RuntimeException ignored) {
            screenReceiver = null;
        }
    }

    private void cleanup() {
        main.removeCallbacks(tickTask);
        if (activeSession != null) {
            activeSession.stop();
        }
        if (screenReceiver != null) {
            try {
                activity.unregisterReceiver(screenReceiver);
            } catch (RuntimeException ignored) {
            }
            screenReceiver = null;
        }
    }

    private Button makeTabPill(String label) {
        Button b = new Button(dialogs.context());
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(ui.dp(36));
        b.setMinimumHeight(ui.dp(36));
        b.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        b.setStateListAnimator(null);
        b.setElevation(0f);
        HandheldMotion.attachSpringPress(b);
        return b;
    }

    private void styleTabPill(Button btn, boolean selected) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        float density = activity.getResources().getDisplayMetrics().density;
        float radiusPx = 12f * density;
        int accent = dialogs.palette().accent();
        int fill = selected ? accent : (day ? 0x0D0F172A : 0x16FFFFFF);
        int stroke = selected ? 0 : (day ? 0x140F172A : 0x24FFFFFF);
        int textColor = selected ? Color.WHITE : dialogs.palette().ink();
        int ripple = day ? 0x1F0F172A : 0x2EFFFFFF;
        btn.setTextColor(textColor);
        btn.setTypeface(Typeface.create("sans-serif-medium", selected ? Typeface.BOLD : Typeface.NORMAL));
        SquircleDrawable bg = new SquircleDrawable(fill, stroke, stroke == 0 ? 0f : Math.max(1f, density), radiusPx);
        SquircleDrawable mask = new SquircleDrawable(Color.WHITE, 0, 0f, radiusPx);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), bg, mask));
    }
}
