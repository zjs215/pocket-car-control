package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Manages the Galaxy & Lynk & Co Bluetooth proximity key home card, key-peer review/binding,
 * runtime monitoring start/stop, permission requests, and location/schedule unlock profile dialogs.
 */
final class BluetoothKeyPanelController {
    private static final long GALAXY_KEY_RETURN_TIMEOUT_MS = 120_000;
    private static final long GALAXY_KEY_RECHECK_DELAY_MS = 800;
    private static final String GALAXY_KEY_INFO_COLLAPSED = "galaxyKeyInfoCollapsed";
    private static final String LYNK_KEY_INFO_COLLAPSED = "lynkKeyInfoCollapsed";
    private static final String GENERIC_KEY_INFO_COLLAPSED = "genericKeyInfoCollapsed";
    static final String CARD_TITLE = "无感钥匙";
    static final String WALKUP_GUIDE_BUTTON_LABEL = "实测与引导";
    static final String REHEARSAL_BUTTON_LABEL = "无感钥匙演练";
    static final String REHEARSAL_DIALOG_TITLE = "无感钥匙演练";
    static final String RUNTIME_STATS_BUTTON_LABEL = "运行与耗电";
    static final String RUNTIME_STATS_DIALOG_TITLE = "运行与耗电";
    static final String JOURNEY_BUTTON_LABEL = "行程复盘";
    static final String POWER_STATS_BUTTON_LABEL = "耗电统计";
    static final String POWER_STATS_DIALOG_TITLE = "耗电统计 · 无感钥匙运行明细";

    private enum Backend { GALAXY, LYNK, GENERIC }

    interface Host {
        boolean isResumed();
        boolean isWidgetBindPending();
        boolean showsKeyFeature();
        boolean canConnectBluetooth();
        void bindWidget();
        void requestControlAuthorization();
        void openNotificationAccess();
        void toast(String message);
    }

    private record LynkBindingReview(String previous, LynkKeyAutomation.ReviewedWidget card,
                                     LynkKeyAutomation.Run run, long expiresAt) {}

    private record GalaxyKeyBindingReview(GalaxyProximity proximity, GalaxyProximity.Binding previousBinding,
                                          int cardId, String signature) {}

    private record GalaxyKeyBindingReturn(GalaxyKeyBindingReview review, long expiresAt) {}

    private final Activity activity;
    private final GarageApp app;
    private final SharedPreferences homeDisplay;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final int proximityRequestCode;
    private final Host host;

    private LinearLayout keyPanel;
    private boolean visitingKeyFromNotification;
    private Runnable renderKeyPanel;
    private boolean renderingKeySwitches;
    private LynkBindingReview pendingLynkReturn;
    private GalaxyKeyBindingReturn pendingGalaxyKeyReturn;
    private GalaxyUnlockProfileDialogs unlockProfileDialogs;
    private Runnable afterGalaxyPermissions;
    private boolean galaxyPermissionsGranted;
    private BleRehearsalDialog rehearsal;

    BluetoothKeyPanelController(Activity activity, GarageApp app, SharedPreferences homeDisplay,
                                ThemeDialogs dialogs, PhoneUiKit ui, int proximityRequestCode, Host host) {
        this.activity = activity;
        this.app = app;
        this.homeDisplay = homeDisplay;
        this.dialogs = dialogs;
        this.ui = ui;
        this.proximityRequestCode = proximityRequestCode;
        this.host = host;
    }

    LinearLayout panelView() {
        return keyPanel;
    }

    private boolean bindBackgroundStandbyBanner(PhoneUiKit.HealthStatusBanner banner) {
        if (banner == null || app == null) return false;
        List<MultiVehicleKeyStandbyRouter.StandbyCandidate> standby = app.resolveStandbyKeyCandidates();
        if (standby.isEmpty()) {
            banner.root.setVisibility(View.GONE);
            return false;
        }
        boolean lockedPrimary = app.vehicleProfiles() != null && app.vehicleProfiles().isPrimaryVehicleLocked();
        String summary = MultiVehicleKeyStandbyRouter.formatPanelStandbyBanner(standby, lockedPrimary);
        if (summary.isEmpty()) {
            banner.root.setVisibility(View.GONE);
            return false;
        }
        String firstTargetId = standby.get(0).vehicleId();
        PhoneUiKit.StatusTone tone = lockedPrimary
                ? PhoneUiKit.StatusTone.INFO
                : PhoneUiKit.StatusTone.READY;
        banner.update(tone, summary, "切回 ›", () -> app.switchToVehicle(firstTargetId));
        banner.root.setVisibility(View.VISIBLE);
        return true;
    }

    void setVisitingFromNotification(boolean visiting) {
        this.visitingKeyFromNotification = visiting;
    }

    void renderIfReady() {
        if (renderKeyPanel != null) renderKeyPanel.run();
    }

    void onLocationPermissionResult() {
        if (unlockProfileDialogs != null) unlockProfileDialogs.locationPermissionResult();
    }

    void onProximityPermissionResult(String[] permissions, int[] grants) {
        galaxyPermissionsGranted = grants.length > 0
                && Arrays.stream(grants).allMatch(grant -> grant == PackageManager.PERMISSION_GRANTED)
                && keyPermissionsMissing().length == 0;
        if (galaxyPermissionsGranted) {
            continuePendingPermissionAction();
        } else {
            afterGalaxyPermissions = null;
            String notice = Build.VERSION.SDK_INT >= 31 ? "请在系统设置中授予附近设备权限"
                    : "请在系统设置中授予蓝牙检测所需的位置权限";
            if (Arrays.asList(permissions).contains(Manifest.permission.POST_NOTIFICATIONS)
                    && GalaxyKeyScan.missingPermissions(activity).length == 0) {
                notice = "请允许显示监测通知后再启用监测";
            }
            Toast.makeText(activity, notice, Toast.LENGTH_SHORT).show();
        }
    }

    void continuePendingPermissionAction() {
        if (!host.isResumed() || !galaxyPermissionsGranted || afterGalaxyPermissions == null) return;
        Runnable action = afterGalaxyPermissions;
        afterGalaxyPermissions = null;
        galaxyPermissionsGranted = false;
        action.run();
    }

    void resumePendingKeyBindings() {
        resumeGalaxyKeyBinding();
        resumeLynkKeyBinding();
    }

    LinearLayout buildBluetoothKeyPanel() {
        Backend backend;
        GalaxyProximity proximity = null;
        if (app.brand == BrandConfig.LYNKCO) {
            backend = Backend.LYNK;
        } else {
            proximity = app.openCarKey();
            if (proximity != null) {
                backend = Backend.GALAXY;
            } else if (app.genericKey.supportedForCurrentBrand()) {
                backend = Backend.GENERIC;
            } else {
                keyPanel = buildUnavailableKeyPanelViews();
                return keyPanel;
            }
        }
        GalaxyProximity selectedProximity = proximity;
        keyPanel = buildKeyPanelViews(backend, selectedProximity, () -> keyCardContent(backend, selectedProximity));
        return keyPanel;
    }

    private String currentPreferencesSubtitle() {
        boolean prepareActive = app.trip != null && app.trip.isPrepareEffective();
        boolean vibrateOn = app.trip != null && app.trip.enabled(TripPolicy.Feature.VIBRATE);
        boolean blindVolumeActive = ShizukuVolumeKeyController.isEnabled(app)
                && ShizukuVolumeKeyController.isShizukuReady();
        return TripPolicy.keyPreferencesSummary(
                app.lockedApproachPriority(),
                app.networkSuppressionEnabled(),
                app.smartNetworkSuppression(),
                prepareActive,
                vibrateOn,
                blindVolumeActive);
    }

    MainActivity.KeyStep keyStep(GalaxyProximity galaxy) {
        return keyStep(galaxy == null ? Backend.LYNK : Backend.GALAXY, galaxy);
    }

    private MainActivity.KeyStep keyStep(Backend backend, GalaxyProximity galaxy) {
        return switch (backend) {
            case GALAXY -> {
                if (app.loadedCarKey() != galaxy) yield MainActivity.KeyStep.INACTIVE;
                if (!GalaxyProximity.supported()) yield MainActivity.KeyStep.UNSUPPORTED;
                if (galaxy.running()) yield MainActivity.KeyStep.MONITORING;
                if (app.widgets == null || app.widgets.primary() == null) yield MainActivity.KeyStep.CARD;
                if (!app.isArmed()) yield MainActivity.KeyStep.AUTHORIZATION;
                if (!galaxy.matchesAuthorizedCard(galaxy.binding())) yield MainActivity.KeyStep.KEY;
                galaxy.cardSignatureState(galaxy.binding());
                yield MainActivity.KeyStep.READY;
            }
            case LYNK -> {
                if (app.brand != BrandConfig.LYNKCO) yield MainActivity.KeyStep.INACTIVE;
                if (!app.lynkKey.supported()) yield MainActivity.KeyStep.UNSUPPORTED;
                if (app.lynkKey.run() != null) yield MainActivity.KeyStep.MONITORING;
                if (app.widgets == null || app.widgets.primary() == null) yield MainActivity.KeyStep.CARD;
                if (!app.isArmed()) yield MainActivity.KeyStep.AUTHORIZATION;
                var card = app.lynkKey.cardState();
                if (card == LynkKeyAutomation.CardState.LOADING) yield MainActivity.KeyStep.LOADING;
                yield app.lynkKey.addressReviewed() && card == LynkKeyAutomation.CardState.READY
                        ? MainActivity.KeyStep.READY : MainActivity.KeyStep.KEY;
            }
            case GENERIC -> {
                if (!app.genericKey.supportedForCurrentBrand()) yield MainActivity.KeyStep.INACTIVE;
                if (!app.genericKey.supported()) yield MainActivity.KeyStep.UNSUPPORTED;
                if (app.genericKey.run() != null) yield MainActivity.KeyStep.MONITORING;
                if (app.widgets == null || app.widgets.primary() == null) yield MainActivity.KeyStep.CARD;
                if (!app.isArmed()) yield MainActivity.KeyStep.AUTHORIZATION;
                var card = app.genericKey.cardState();
                if (card == GenericKeyAutomation.CardState.LOADING) yield MainActivity.KeyStep.LOADING;
                if (card == GenericKeyAutomation.CardState.FOREGROUND_BLOCKED) yield MainActivity.KeyStep.KEY;
                yield app.genericKey.profileConfigured() && card == GenericKeyAutomation.CardState.READY
                        ? MainActivity.KeyStep.READY : MainActivity.KeyStep.KEY;
            }
        };
    }

    MainActivity.KeyCardContent keyCardContent(GalaxyProximity proximity) {
        return keyCardContent(proximity == null ? Backend.LYNK : Backend.GALAXY, proximity);
    }

    private MainActivity.KeyCardContent keyCardContent(Backend backend, GalaxyProximity proximity) {
        MainActivity.KeyStep step = keyStep(backend, proximity);
        boolean bound = step == MainActivity.KeyStep.READY || step == MainActivity.KeyStep.MONITORING;
        boolean missingOfficialApp = step == MainActivity.KeyStep.CARD && (app.widgets == null || !app.widgets.probe());
        boolean unlockOn = switch (backend) {
            case GALAXY -> proximity.enabled(ControlDirection.UNLOCK);
            case LYNK -> app.lynkKey.unlock();
            case GENERIC -> app.genericKey.unlock();
        };
        boolean lockOn = switch (backend) {
            case GALAXY -> proximity.enabled(ControlDirection.LOCK);
            case LYNK -> app.lynkKey.lock();
            case GENERIC -> app.genericKey.lock();
        };
        boolean quickNoticeOn = switch (backend) {
            case GALAXY -> proximity.nearQuickNoticeEnabled();
            case LYNK -> app.lynkKey.nearQuickNoticeEnabled();
            case GENERIC -> app.genericKey.nearQuickNoticeEnabled();
        };
        String currentStatus = switch (backend) {
            case GALAXY -> proximity.status();
            case LYNK -> app.lynkKey.status();
            case GENERIC -> app.genericKey.status();
        };
        String brandLabel = app.brand == null ? "官方" : app.brand.name;
        String detail = switch (step) {
            case CARD -> KeySetupAdvisor.onboardingStepBanner(step, missingOfficialApp, brandLabel);
            case READY -> {
                if (!unlockOn && !lockOn && !quickNoticeOn) {
                    yield "点击下方「启用监测」或右上角开关，将自动开启靠近解锁与离开上锁。";
                }
                String standby = backend == Backend.GENERIC ? app.genericKey.shizukuRuntimeStandbyHint() : "";
                String cleanStatus = sanitizeReadyStatusWhenArmed(currentStatus);
                if (!standby.isEmpty() && !cleanStatus.contains(standby)) {
                    yield cleanStatus.isEmpty() ? standby : (standby + "\n" + cleanStatus);
                }
                yield cleanStatus;
            }
            case MONITORING -> backend == Backend.GALAXY ? proximity.monitoringSummary() : currentStatus;
            case UNSUPPORTED -> "自动监测需要支持低功耗蓝牙的 Android 12 或更新版本手机。";
            case LOADING -> KeySetupAdvisor.onboardingStepBanner(step, false, brandLabel);
            case AUTHORIZATION -> {
                boolean hasSavedKey = switch (backend) {
                    case GALAXY -> proximity.binding() != null;
                    case LYNK -> app.lynkKey.addressReviewed();
                    case GENERIC -> app.genericKey.profileConfigured();
                };
                if (!hasSavedKey) yield KeySetupAdvisor.onboardingStepBanner(step, false, brandLabel);
                String savedLabel = switch (backend) {
                    case GALAXY -> proximity.savedKeyLabel();
                    case LYNK -> app.lynkKey.savedKeyLabel();
                    case GENERIC -> app.genericKey.savedKeyLabel();
                };
                yield "已保留无感钥匙配置" + (savedLabel.isEmpty() ? "" : "（" + savedLabel + "）")
                        + "，请先点击下方「允许车控」，即可开启无感解闭锁。";
            }
            case KEY -> switch (backend) {
                case LYNK -> !app.lynkKey.address().isEmpty()
                        ? "车卡或车辆已变化，请站在车旁重新核对绑定"
                        : KeySetupAdvisor.onboardingStepBanner(step, false, brandLabel);
                case GENERIC -> app.genericKey.blockedByForegroundLaunch()
                        ? (canSwitchToBackgroundSilentControl()
                                ? foregroundSwitchSilentBlockDetail(
                                        app.genericKey.profileConfigured(),
                                        app.genericKey.savedKeyLabel())
                                : app.genericKey.foregroundBlockGuidance())
                        : (app.genericKey.profileConfigured()
                                ? "小组件或车辆已变化，请重新完成钥匙核对"
                                : KeySetupAdvisor.onboardingStepBanner(step, false, brandLabel));
                case GALAXY -> KeySetupAdvisor.onboardingStepBanner(step, false, brandLabel);
            };
            default -> "";
        };
        var scan = switch (backend) {
            case GALAXY -> proximity.scanState();
            case LYNK -> app.lynkKey.scanState();
            case GENERIC -> app.genericKey.scanState();
        };
        var signalReading = switch (backend) {
            case GALAXY -> proximity.signal();
            case LYNK -> app.lynkKey.signal();
            case GENERIC -> app.genericKey.signal();
        };
        String identityLabel = !bound ? "" : switch (backend) {
            case GALAXY -> proximity.savedKeyLabel();
            case LYNK -> app.lynkKey.savedKeyLabel();
            case GENERIC -> app.genericKey.savedKeyLabel();
        };
        return new MainActivity.KeyCardContent(step, identityLabel, detail, scan, signalReading,
                missingOfficialApp, unlockOn, lockOn, quickNoticeOn);
    }

    private LinearLayout buildUnavailableKeyPanelViews() {
        LinearLayout card = ui.panel();
        LinearLayout header = ui.row();
        LinearLayout heading = ui.column();
        TextView title = ui.text(CARD_TITLE, 18, PhoneUiKit.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(heading, title, 0);
        TextView state = ui.text("", 12, PhoneUiKit.MUTED, false);
        state.setSingleLine(true);
        state.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(heading, state, 1);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        ui.add(card, header, 0);

        PhoneUiKit.HealthStatusBanner standbyBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.READY, "", "", null);
        standbyBanner.root.setVisibility(View.GONE);
        ui.add(card, standbyBanner.root, 6);

        TextView detailView = ui.text("", 14, PhoneUiKit.MUTED, false);
        detailView.setLineSpacing(ui.dp(4), 1f);
        ui.add(card, detailView, 6);

        Button openAppBtn = ui.button("", this::openCurrentBrandApp);
        ui.add(card, openAppBtn, 10);

        renderKeyPanel = () -> {
            if (!visitingKeyFromNotification && !host.showsKeyFeature()) {
                card.setVisibility(View.GONE);
                return;
            }
            GenericKeyEligibility.UnavailableGuidance guidance = GenericKeyEligibility.unavailableGuidance(
                    app.brand,
                    app.needsBrandSelection(),
                    app.genericKey.profileConfigured(),
                    app.genericKey.savedKeyLabel());
            boolean hasStandby = bindBackgroundStandbyBanner(standbyBanner);
            if (!guidance.shouldShowCard() && !hasStandby) {
                card.setVisibility(View.GONE);
                return;
            }
            card.setVisibility(View.VISIBLE);
            if (!guidance.shouldShowCard()) {
                updateKeyText(state, "后台多车无感待命中");
                detailView.setVisibility(View.GONE);
                openAppBtn.setVisibility(View.GONE);
                return;
            }
            detailView.setVisibility(View.VISIBLE);
            openAppBtn.setVisibility(View.VISIBLE);
            updateKeyText(state, guidance.stateLabel());
            updateKeyText(detailView, guidance.detail());
            updateKeyText(openAppBtn, guidance.actionLabel());
        };
        renderKeyPanel.run();
        return card;
    }

    LinearLayout buildKeyPanelViews(GalaxyProximity proximity, Supplier<MainActivity.KeyCardContent> source) {
        return buildKeyPanelViews(proximity == null ? Backend.LYNK : Backend.GALAXY, proximity, source);
    }

    private LinearLayout buildKeyPanelViews(Backend backend, GalaxyProximity proximity,
                                            Supplier<MainActivity.KeyCardContent> source) {
        LinearLayout card = ui.panel();
        String collapseKey = switch (backend) {
            case GALAXY -> GALAXY_KEY_INFO_COLLAPSED;
            case LYNK -> LYNK_KEY_INFO_COLLAPSED;
            case GENERIC -> GENERIC_KEY_INFO_COLLAPSED;
        };
        LinearLayout header = ui.row();
        LinearLayout heading = ui.column();
        TextView title = ui.text(CARD_TITLE, 18, PhoneUiKit.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(heading, title, 0);
        TextView state = ui.text("", 12, PhoneUiKit.MUTED, false);
        state.setSingleLine(true);
        state.setEllipsize(TextUtils.TruncateAt.END);
        ui.themeStyles().bind(state, (view, palette) ->
                ((TextView) view).setTextColor(new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                        PhoneUiKit.foreground(PhoneUiKit.MUTED, palette),
                        PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                        PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)})));
        ui.add(heading, state, 1);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        TextView status = ui.text("", 14, PhoneUiKit.MUTED, false);
        status.setLineSpacing(ui.dp(4), 1f);
        ScrollView information = new ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, heightSpec);
                var lines = status.getLayout();
                int visibleLines = 4;
                if (status.getVisibility() == View.VISIBLE && lines != null && lines.getLineCount() > visibleLines) {
                    int hiddenHeight = lines.getHeight() - lines.getLineTop(visibleLines);
                    int viewport = getChildAt(0).getMeasuredHeight() - hiddenHeight + getPaddingTop() + getPaddingBottom();
                    setMeasuredDimension(getMeasuredWidth(), Math.min(getMeasuredHeight(), viewport));
                }
            }
        };
        information.setNestedScrollingEnabled(true);
        information.setScrollbarFadingEnabled(false);
        information.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        ImageButton disclosure = ui.addHeaderIcon(header, R.drawable.ic_chevron_down, "收起无感钥匙信息", () -> {
            boolean collapsed = homeDisplay.getBoolean(collapseKey, false);
            homeDisplay.edit().putBoolean(collapseKey, !collapsed).apply();
            information.scrollTo(0, 0);
            renderKeyPanel.run();
        });
        Switch masterSwitch = ui.styledSwitch("启用无感钥匙监测");
        masterSwitch.setMinimumHeight(ui.dp(48));
        LinearLayout.LayoutParams masterLp = new LinearLayout.LayoutParams(-2, ui.dp(48));
        masterLp.setMarginStart(ui.dp(4));
        header.addView(masterSwitch, masterLp);
        ui.add(card, header, 0);

        PhoneUiKit.HealthStatusBanner standbyBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.READY, "", "", null);
        standbyBanner.root.setVisibility(View.GONE);
        ui.add(card, standbyBanner.root, 6);

        Button keepAliveHint = ui.button(VendorKeepAlive.BATTERY_RESTRICTED_HINT_LABEL,
                () -> VendorKeepAlive.requestIgnoreBatteryOptimizations(activity, host::toast), true);
        keepAliveHint.setVisibility(View.GONE);
        ui.add(card, keepAliveHint, 6);

        TextView signal = ui.text("", 13, PhoneUiKit.MUTED, true);
        signal.setSingleLine(true);
        signal.setEllipsize(TextUtils.TruncateAt.END);
        signal.setFontFeatureSettings("tnum");
        ui.themeStyles().bind(signal, (view, palette) ->
                ((TextView) view).setTextColor(new ColorStateList(PhoneUiKit.BUTTON_STATES, new int[]{
                        PhoneUiKit.foreground(PhoneUiKit.MUTED, palette),
                        PhoneUiKit.foreground(PhoneUiKit.INK, palette),
                        PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)})));
        ui.add(card, signal, 3);

        LinearLayout informationContent = ui.column();
        TextView keyIdentity = ui.text("", 13, PhoneUiKit.MUTED, false);
        keyIdentity.setSingleLine(true);
        keyIdentity.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(informationContent, keyIdentity, 0);
        ui.add(informationContent, status, 6);
        information.addView(informationContent, new ScrollView.LayoutParams(-1, -2));
        ui.add(card, information, 4);
        Button officialAppKeepAliveHint = ui.button("", this::showOfficialAppKeepAliveGuide);
        officialAppKeepAliveHint.setVisibility(View.GONE);
        ui.add(card, officialAppKeepAliveHint, 8);
        LinearLayout quickToggleRow = ui.row();
        Button unlockPill = buildQuickTogglePill("靠近解锁", "靠近自动解锁", () -> {
            if (renderingKeySwitches) return;
            boolean nextVal = !source.get().unlock();
            setProximityDirectionEnabled(backend, proximity, ControlDirection.UNLOCK, nextVal);
            renderKeyPanel.run();
        });
        Button lockPill = buildQuickTogglePill("离开上锁", "离开自动上锁", () -> {
            if (renderingKeySwitches) return;
            boolean nextVal = !source.get().lock();
            setProximityDirectionEnabled(backend, proximity, ControlDirection.LOCK, nextVal);
            renderKeyPanel.run();
        });
        Button noticePill = buildQuickTogglePill("近距通知", "近距离车锁通知", () -> {
            if (renderingKeySwitches) return;
            boolean nextVal = !source.get().quickNotice();
            setNearQuickNoticeSwitchEnabled(backend, proximity, nextVal);
            if (nextVal) {
                host.toast("已开启近距车锁通知（靠近可展开通知控锁，操作前需解锁手机）");
            }
            renderKeyPanel.run();
        });
        LinearLayout.LayoutParams pillLp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams pillLp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        pillLp2.setMarginStart(ui.dp(6));
        LinearLayout.LayoutParams pillLp3 = new LinearLayout.LayoutParams(0, -2, 1f);
        pillLp3.setMarginStart(ui.dp(6));
        quickToggleRow.addView(unlockPill, pillLp1);
        quickToggleRow.addView(lockPill, pillLp2);
        quickToggleRow.addView(noticePill, pillLp3);
        ui.add(card, quickToggleRow, 8);

        LinearLayout switches = ui.column();
        if (backend == Backend.GENERIC) {
            ui.addSettingsRow(switches, "钥匙规则与关联车机", "车旁 3 步向导、更换钥匙或车载音响防误锁", this::configureGenericKey);
        } else if (backend == Backend.GALAXY) {
            ui.addSettingsRow(switches, "钥匙规则与关联车机", "车旁 3 步向导、更换钥匙或车载音响防误锁",
                    () -> configureGalaxyKey(proximity));
        } else if (backend == Backend.LYNK) {
            ui.addSettingsRow(switches, "钥匙规则与关联车机", "车旁 3 步向导、更换钥匙或车载音响防误锁",
                    this::configureLynkKey);
        }
        ui.addSettingsRow(switches, "自动车锁方案", "默认距离、地点围栏与生效时段", () -> showUnlockProfiles(backend, proximity));
        TextView preferencesSummary = ui.addSettingsRow(switches, GalaxyUnlockProfileDialogs.PREFERENCES_DIALOG_TITLE,
                currentPreferencesSubtitle(), () -> showKeyPreferences(backend, proximity));
        ui.add(card, switches, 2);
        LinearLayout.LayoutParams switchesBounds = (LinearLayout.LayoutParams) switches.getLayoutParams();

        Button next = ui.button("", () -> runKeyAction(backend, proximity));
        ui.add(card, next, 10);
        Button washQuickBtn = ui.button("", () -> toggleQuickWashPause(backend, proximity), true);
        washQuickBtn.setMinimumHeight(ui.dp(38));
        washQuickBtn.setMinHeight(ui.dp(38));
        washQuickBtn.setVisibility(View.GONE);
        ui.add(card, washQuickBtn, 4);

        LinearLayout utilityRow = ui.row();
        Button guideBtn = buildUtilityFooterPill(WALKUP_GUIDE_BUTTON_LABEL, () -> showWalkupGuide(backend, proximity));
        Button runtimeStatsBtn = buildUtilityFooterPill(RUNTIME_STATS_BUTTON_LABEL,
                () -> showRuntimeAndPowerStats(backend, proximity, source, 0));
        LinearLayout.LayoutParams utilLp1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams utilLp2 = new LinearLayout.LayoutParams(0, -2, 1f);
        utilLp2.setMarginStart(ui.dp(6));
        utilityRow.addView(guideBtn, utilLp1);
        utilityRow.addView(runtimeStatsBtn, utilLp2);
        ui.add(card, utilityRow, 4);

        masterSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (renderingKeySwitches) return;
            MainActivity.KeyStep currentStep = source.get().step();
            if (checked && currentStep == MainActivity.KeyStep.READY) {
                renderingKeySwitches = true;
                button.setChecked(false);
                renderingKeySwitches = false;
                ensureDefaultActionsAndStartMonitoring(backend, proximity);
            } else if (!checked && currentStep == MainActivity.KeyStep.MONITORING) {
                renderingKeySwitches = true;
                button.setChecked(true);
                renderingKeySwitches = false;
                confirmStopKeyMonitoring(backend, proximity);
            }
        });

        renderKeyPanel = () -> {
            if (!visitingKeyFromNotification && !host.showsKeyFeature()) {
                card.setVisibility(View.GONE);
                return;
            }
            MainActivity.KeyCardContent content = source.get();
            MainActivity.KeyStep step = content.step();
            if (step == MainActivity.KeyStep.INACTIVE) {
                card.setVisibility(View.GONE);
                return;
            }
            card.setVisibility(View.VISIBLE);
            bindBackgroundStandbyBanner(standbyBanner);
            boolean bound = step == MainActivity.KeyStep.READY || step == MainActivity.KeyStep.MONITORING;
            boolean monitoring = step == MainActivity.KeyStep.MONITORING;
            var scan = content.scan();
            var reading = content.signal();
            boolean unlockOn = content.unlock();
            boolean lockOn = content.lock();
            boolean quickNoticeOn = content.quickNotice();
            String detail = content.detail();
            boolean missingOfficialApp = content.missingOfficialApp();
            boolean genericFgBlocked = backend == Backend.GENERIC
                    && step == MainActivity.KeyStep.KEY
                    && app.genericKey.blockedByForegroundLaunch();
            boolean canSwitchSilent = genericFgBlocked && canSwitchToBackgroundSilentControl();
            boolean fgBlockedWithSavedProfile = genericFgBlocked && app.genericKey.profileConfigured();
            state.setActivated(scan.scanning() || monitoring);
            updateKeyText(state, keyPanelStateLabel(
                    step, monitoring, scan, detail, fgBlockedWithSavedProfile, canSwitchSilent));
            signal.setVisibility(monitoring && (scan.scanning() || reading != null) ? View.VISIBLE : View.GONE);
            signal.setActivated(reading != null);
            updateKeyText(signal, reading == null ? "车机信号 · 等待测距" : reading.label());
            boolean collapsed = bound && homeDisplay.getBoolean(collapseKey, false);
            disclosure.setVisibility(bound ? View.VISIBLE : View.GONE);
            disclosure.setRotation(collapsed ? 0f : 180f);
            String disclosureLabel = collapsed ? "展开无感钥匙信息" : "收起无感钥匙信息";
            if (!TextUtils.equals(disclosure.getContentDescription(), disclosureLabel)) {
                disclosure.setContentDescription(disclosureLabel);
                disclosure.setTooltipText(disclosureLabel);
            }
            information.setVisibility(!collapsed && (bound || !detail.isEmpty()) ? View.VISIBLE : View.GONE);
            String officialAppName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
            boolean showOfficialHint = !TopHeaderAndCarAudioPolicy.shouldSuppressCardLevelDuplicateBatteryBanners()
                    && VendorKeepAlive.shouldShowOfficialAppBatteryHint(
                    bound && (monitoring || unlockOn || lockOn),
                    app.isArmed(),
                    app.brand.readOnly(),
                    VendorKeepAlive.isInstalledPackageBatteryRestricted(activity, app.brand.packageName));
            if (showOfficialHint) {
                officialAppKeepAliveHint.setText(VendorKeepAlive.officialAppBatteryRestrictedHintLabel(officialAppName));
                officialAppKeepAliveHint.setVisibility(View.VISIBLE);
            } else {
                officialAppKeepAliveHint.setVisibility(View.GONE);
            }
            keyIdentity.setVisibility(bound ? View.VISIBLE : View.GONE);
            if (bound) updateKeyText(keyIdentity, content.identity());
            updateKeyText(status, detail);
            status.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
            masterSwitch.setVisibility(bound ? View.VISIBLE : View.GONE);
            String switchDesc = masterSwitchContentDescription(bound, monitoring);
            if (!TextUtils.equals(masterSwitch.getContentDescription(), switchDesc)) {
                masterSwitch.setContentDescription(switchDesc);
            }
            boolean showBatteryHint = monitoring && !VendorKeepAlive.isIgnoringBatteryOptimizations(activity);
            keepAliveHint.setVisibility(showBatteryHint ? View.VISIBLE : View.GONE);

            String officialBtnLabel = switch (backend) {
                case LYNK -> "打开领克 App";
                case GALAXY -> "打开银河 App";
                case GENERIC -> "打开" + app.brand.name + " App";
            };
            boolean canConfigureShizukuRelay = genericFgBlocked
                    && !canSwitchSilent
                    && canConfigureShizukuForegroundRelay();
            String actionLabel = missingOfficialApp
                    ? officialBtnLabel
                    : (canSwitchSilent
                            ? "切换为后台静默控车"
                            : (canConfigureShizukuRelay ? "配置 Shizuku 无感接力" : step.action));
            updateKeyText(next, actionLabel);
            next.setActivated(step != MainActivity.KeyStep.MONITORING);
            boolean showAction = shouldShowPrimaryActionButton(step, missingOfficialApp, genericFgBlocked);
            next.setVisibility(showAction ? View.VISIBLE : View.GONE);
            next.setEnabled((!genericFgBlocked || canSwitchSilent || canConfigureShizukuRelay)
                    && (step != MainActivity.KeyStep.CARD || !host.isWidgetBindPending()));

            long washState = app.washMode == null ? 0L : app.washMode.state();
            boolean showWashQuick = shouldShowQuickWashBanner(bound, washState);
            washQuickBtn.setVisibility(showWashQuick ? View.VISIBLE : View.GONE);
            if (showWashQuick) {
                int washMins = app.washMode == null ? GalaxyWashMode.DEFAULT_MINUTES : app.washMode.minutes();
                updateKeyText(washQuickBtn,
                        KeySetupAdvisor.washQuickButtonLabel(washState, washMins, System.currentTimeMillis()));
            }
            quickToggleRow.setVisibility(bound ? View.VISIBLE : View.GONE);
            switches.setVisibility(bound ? View.VISIBLE : View.GONE);
            if (bound) {
                updateKeyText(preferencesSummary, currentPreferencesSubtitle());
            }
            utilityRow.setVisibility(shouldShowUtilityFooter(bound) ? View.VISIBLE : View.GONE);
            int switchesTopMargin = ui.dp(2);
            if (switchesBounds.topMargin != switchesTopMargin) {
                switchesBounds.topMargin = switchesTopMargin;
                switches.setLayoutParams(switchesBounds);
            }
            renderingKeySwitches = true;
            try {
                masterSwitch.setChecked(monitoring);
                syncQuickTogglePill(unlockPill, "靠近解锁", bound && unlockOn);
                syncQuickTogglePill(lockPill, "离开上锁", bound && lockOn);
                syncQuickTogglePill(noticePill, "近距通知", bound && quickNoticeOn);
            } finally {
                renderingKeySwitches = false;
            }
        };
        renderKeyPanel.run();
        return card;
    }

    static String keyPanelStateLabel(MainActivity.KeyStep step, boolean monitoring,
                                     GalaxyProximity.ScanState scan, String detail) {
        if (!monitoring) return step.title;
        if (scan == GalaxyProximity.ScanState.PAUSED && detail != null && !detail.isEmpty()) {
            String firstLine = detail.split("\\R", 2)[0].trim();
            int sep = firstLine.indexOf(" · ");
            String reason = sep > 0 ? firstLine.substring(0, sep).trim() : firstLine;
            if (!reason.isEmpty()) return "已暂停 · " + reason;
        }
        return "监测中 · " + scan.label;
    }

    static String keyPanelStateLabel(MainActivity.KeyStep step, boolean monitoring,
                                     GalaxyProximity.ScanState scan, String detail,
                                     boolean foregroundBlockedWithSavedProfile,
                                     boolean canSwitchToSilentControl) {
        if (!monitoring && step == MainActivity.KeyStep.KEY && foregroundBlockedWithSavedProfile) {
            return canSwitchToSilentControl
                    ? "已暂停 · 前台跳转已开启"
                    : "已暂停 · 待配置无感接力";
        }
        return keyPanelStateLabel(step, monitoring, scan, detail);
    }

    static String sanitizeReadyStatusWhenArmed(String currentStatus) {
        if (currentStatus == null) return "";
        if ("监测已暂停".equals(currentStatus)
                || GenericKeyAutomation.UNAUTHORIZED_PAUSED_STATUS.equals(currentStatus)
                || GenericKeyAutomation.FOREGROUND_PAUSED_STATUS.equals(currentStatus)) {
            return "";
        }
        return currentStatus;
    }

    static String foregroundSwitchSilentBlockDetail(boolean hasSavedProfile, String savedKeyLabel) {
        String cleanSaved = savedKeyLabel == null ? "" : savedKeyLabel.trim();
        if (hasSavedProfile) {
            return "已保留无感钥匙配置"
                    + (cleanSaved.isEmpty() ? "" : "（" + cleanSaved + "）")
                    + "。当前已开启「允许跳转官方 App 执行」，点击下方按钮切回后台静默控车即可恢复无感钥匙。";
        }
        return "当前已开启「允许跳转官方 App 执行」，点击下方按钮切回后台静默控车即可绑定无感钥匙。";
    }

    static String silentControlSwitchToast(boolean resumedMonitoring, boolean profileConfigured) {
        if (resumedMonitoring) {
            return "已切换为后台静默控车，无感钥匙监测已自动恢复";
        }
        if (profileConfigured) {
            return "已切换为后台静默控车，点击右上角开关即可启动监测";
        }
        return "已切换为后台静默控车，请点击「绑定无感钥匙」继续";
    }

    void stopRehearsal() {
        if (rehearsal != null) rehearsal.dismiss();
        rehearsal = null;
    }

    private boolean monitorRunning() {
        GalaxyProximity key = app.loadedCarKey();
        return (key != null && key.running()) || (app.lynkKey != null && app.lynkKey.run() != null)
                || (app.genericKey != null && app.genericKey.run() != null);
    }

    static final String[] REHEARSAL_SCOPE_TAGS = new String[]{
            "✓ 90 秒只读广播扫描",
            "✓ 零连接 · 零车控动作",
            "✓ 免定位 · 仅本页记录",
            "ⓘ 切后台即自动结束"
    };

    private void showWalkupGuide(Backend backend, GalaxyProximity galaxy) {
        String owner = app.activeVehicleId();
        GalaxyUnlockProfiles targetProfiles = switch (backend) {
            case GALAXY -> galaxy.unlockProfiles();
            case LYNK -> app.lynkKey.unlockProfiles();
            case GENERIC -> app.genericKey.unlockProfiles();
        };
        new PocketWalkupGuideDialog(activity, dialogs, ui, app.vehicleName(), new PocketWalkupGuideDialog.Bridge() {
            @Override
            public boolean isControlArmed() {
                return app.isArmed();
            }

            @Override
            public boolean isMonitoringActive() {
                return monitorRunning();
            }

            @Override
            public boolean isUnlockEnabled() {
                return directionEnabled(backend, galaxy, true);
            }

            @Override
            public boolean isWashPaused() {
                return app.washMode != null && app.washMode.active();
            }

            @Override
            public boolean isChargingPaused() {
                if (!app.pauseKeyWhileCharging()) return false;
                android.os.BatteryManager bm = activity.getSystemService(android.os.BatteryManager.class);
                return (bm != null && bm.isCharging()) || currentStatusText().contains("充电");
            }

            @Override
            public boolean isWifiSuppressed() {
                String st = currentStatusText();
                return st.contains("家庭网络抑制") || st.contains("网络规则暂停") || st.contains("智能互斥 · Wi-Fi");
            }

            @Override
            public boolean isForegroundRelayMissing() {
                return backend == Backend.GENERIC && app.genericKey.blockedByForegroundLaunch();
            }

            @Override
            public boolean isKeepAliveRestricted() {
                LockscreenExpectationAndSelfTest.DualSubjectHealth h =
                        LockscreenExpectationAndSelfTest.diagnoseDualSubjects(activity, app.brand, app.hideFromRecents());
                return !h.pocketBatteryExempt() || h.officialBatteryRestricted()
                        || h.xiaomiBgStartState() == LockscreenExpectationAndSelfTest.ProbeTriState.DENIED;
            }

            @Override
            public GalaxyUnlockProfiles unlockProfiles() {
                return targetProfiles;
            }

            @Override
            public GalaxyProximity.ScanState currentScanState() {
                return switch (backend) {
                    case GALAXY -> galaxy.scanState();
                    case LYNK -> app.lynkKey.scanState();
                    case GENERIC -> app.genericKey.scanState();
                };
            }

            @Override
            public GalaxyProximity.Signal currentSignal() {
                return switch (backend) {
                    case GALAXY -> galaxy.signal();
                    case LYNK -> app.lynkKey.signal();
                    case GENERIC -> app.genericKey.signal();
                };
            }

            @Override
            public String currentStatusText() {
                String s = switch (backend) {
                    case GALAXY -> galaxy.monitoringSummary();
                    case LYNK -> app.lynkKey.status();
                    case GENERIC -> app.genericKey.status();
                };
                return s == null ? "" : s;
            }

            @Override
            public String currentJourneyText() {
                return app.keyJourneys.describe(app.activeVehicleId());
            }

            @Override
            public void requestControlArm() {
                host.requestControlAuthorization();
            }

            @Override
            public void enableMonitorAndUnlock() {
                setProximityDirectionEnabled(backend, galaxy, ControlDirection.UNLOCK, true);
                renderIfReady();
                if (!monitorRunning()) {
                    ensureDefaultActionsAndStartMonitoring(backend, galaxy);
                }
            }

            @Override
            public void pauseMonitorForRehearsal() {
                switch (backend) {
                    case LYNK -> app.lynkKey.stop();
                    case GALAXY -> { if (galaxy != null && app.loadedCarKey() == galaxy) galaxy.stop(); }
                    case GENERIC -> app.genericKey.stop();
                }
                renderIfReady();
            }

            @Override
            public void openKeyPreferences() {
                showKeyPreferences(backend, galaxy);
            }

            @Override
            public void openKeepAliveSelfTest() {
                LockscreenExpectationAndSelfTest.showSelfTestAndGuideDialog(activity, app, dialogs, ui, null);
            }

            @Override
            public void openShizukuSettings() {
                new TripSettings(activity, app, dialogs, ui).show(null, null, BluetoothKeyPanelController.this::renderIfReady);
            }

            @Override
            public void startBrightScreenRehearsal() {
                startRehearsal(backend, galaxy, owner);
            }

            @Override
            public void notifySettingsChanged() {
                switch (backend) {
                    case GALAXY -> {
                        if (galaxy != null) galaxy.recheckMonitoring();
                        app.galaxyProximityChanged();
                    }
                    case LYNK -> app.lynkKey.recheckMonitoring();
                    case GENERIC -> app.genericKey.recheckMonitoring();
                }
                renderIfReady();
            }
        }).show();
    }

    private void startRehearsal(Backend backend, GalaxyProximity galaxy, String owner) {
        if (owner.isEmpty() || !owner.equals(app.activeVehicleId()) || monitorRunning() || !host.isResumed()) {
            Toast.makeText(activity, "请核对当前座驾并停止自动监测", Toast.LENGTH_SHORT).show();
            return;
        }
        String address = switch (backend) {
            case GALAXY -> galaxy.binding() == null ? "" : galaxy.binding().address();
            case LYNK -> app.lynkKey.addressReviewed() ? app.lynkKey.address() : "";
            case GENERIC -> app.genericKey.profileConfigured() ? app.genericKey.profile().activeScanAddress() : "";
        };
        if (!GalaxyKeyAddresses.isValidAddress(address)) {
            Toast.makeText(activity, "请先绑定有明确蓝牙地址的本车钥匙，或使用示例回放", Toast.LENGTH_LONG).show();
            return;
        }
        if (!requestKeyPermissions(GalaxyKeyScan.missingPermissions(activity), () -> {
            if (owner.equals(app.activeVehicleId())) showWalkupGuide(backend, galaxy);
        })) return;
        GalaxyUnlockProfiles profiles = switch (backend) {
            case GALAXY -> galaxy.unlockProfiles();
            case LYNK -> app.lynkKey.unlockProfiles();
            case GENERIC -> app.genericKey.unlockProfiles();
        };
        var tuning = backend == Backend.GALAXY ? GalaxyProximityPolicy.Tuning.VEHICLE_TUNED
                : GalaxyProximityPolicy.Tuning.VEHICLE_RESILIENT;
        var session = new BleKeyRehearsal(SystemClock.elapsedRealtime(), profiles.defaults(), tuning);
        stopRehearsal();
        rehearsal = new BleRehearsalDialog(dialogs, session,
                () -> host.isResumed() && !monitorRunning() && owner.equals(app.activeVehicleId()),
                () -> new BleKeyRehearsal.Conditions(app.isArmed(),
                        ProximityMonitorRuntime.isVehicleDriving(app.widgets, System.currentTimeMillis(), true),
                        app.vehiclePluggedIn(), directionEnabled(backend, galaxy, true), directionEnabled(backend, galaxy, false)));
        rehearsal.show(activity, address);
    }

    private boolean directionEnabled(Backend backend, GalaxyProximity galaxy, boolean unlock) {
        return switch (backend) {
            case GALAXY -> galaxy.enabled(unlock ? ControlDirection.UNLOCK : ControlDirection.LOCK);
            case LYNK -> unlock ? app.lynkKey.unlock() : app.lynkKey.lock();
            case GENERIC -> unlock ? app.genericKey.unlock() : app.genericKey.lock();
        };
    }

    private void showOfficialAppKeepAliveGuide() {
        String officialAppName = app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName;
        String pkg = app.brand.packageName;
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("「" + officialAppName + "」锁屏后台权限")
                .setMessage(VendorKeepAlive.officialAppKeepAliveGuideMessage(officialAppName, rom))
                .setNegativeButton("返回", null)
                .setPositiveButton("打开「" + officialAppName + "」应用信息",
                        (dialog, which) -> VendorKeepAlive.openPackageApplicationDetails(
                                activity, pkg, officialAppName, host::toast));
        if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS && pkg != null && !pkg.trim().isEmpty()) {
            builder.setNeutralButton("澎湃权限设置",
                    (dialog, which) -> VendorKeepAlive.openXiaomiPermissionsEditorForPackage(
                            activity, pkg, officialAppName, host::toast));
        } else {
            builder.setNeutralButton("电池优化列表",
                    (dialog, which) -> VendorKeepAlive.openBatteryOptimizationSettings(activity, host::toast));
        }
        builder.show();
    }

    private static void updateKeyText(TextView view, String next) {
        if (!TextUtils.equals(view.getText(), next)) view.setText(next);
    }

    static boolean shouldShowPrimaryActionButton(
            MainActivity.KeyStep step,
            boolean missingOfficialApp,
            boolean genericFgBlocked) {
        if (missingOfficialApp || genericFgBlocked) return true;
        return step == MainActivity.KeyStep.CARD
                || step == MainActivity.KeyStep.AUTHORIZATION
                || step == MainActivity.KeyStep.KEY;
    }

    static String masterSwitchContentDescription(boolean bound, boolean monitoring) {
        if (!bound) return "启用无感钥匙监测";
        return monitoring ? "停止监测" : "启用监测";
    }

    static String quickActionPillLabel(String shortTitle, boolean enabled) {
        return shortTitle + (enabled ? " · 开" : " · 关");
    }

    static boolean shouldShowUtilityFooter(boolean bound) {
        return bound;
    }

    private Button buildQuickTogglePill(String shortTitle, String accessibilityLabel, Runnable onToggle) {
        Button pill = ui.button(quickActionPillLabel(shortTitle, false), onToggle);
        pill.setContentDescription(accessibilityLabel);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setTextSize(12.5f);
        pill.setMinimumHeight(ui.dp(40));
        pill.setMinHeight(ui.dp(40));
        pill.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(5));
        return pill;
    }

    private static void syncQuickTogglePill(Button pill, String shortTitle, boolean enabled) {
        if (pill == null) return;
        updateKeyText(pill, quickActionPillLabel(shortTitle, enabled));
        pill.setActivated(enabled);
    }

    private void setProximityDirectionEnabled(
            Backend backend, GalaxyProximity proximity, ControlDirection direction, boolean checked) {
        switch (backend) {
            case LYNK -> {
                if (app.brand == BrandConfig.LYNKCO) app.lynkKey.setEnabled(direction, checked);
            }
            case GALAXY -> {
                if (proximity != null && app.loadedCarKey() == proximity) {
                    proximity.setEnabled(direction, checked);
                }
            }
            case GENERIC -> {
                if (app.genericKey.supportedForCurrentBrand()) {
                    app.genericKey.setEnabled(direction, checked);
                }
            }
        }
    }

    private void setNearQuickNoticeSwitchEnabled(
            Backend backend, GalaxyProximity proximity, boolean checked) {
        switch (backend) {
            case GALAXY -> {
                if (proximity != null && app.loadedCarKey() == proximity) {
                    proximity.setNearQuickNoticeEnabled(checked);
                }
            }
            case LYNK -> {
                if (app.brand == BrandConfig.LYNKCO) {
                    app.lynkKey.setNearQuickNoticeEnabled(checked);
                }
            }
            case GENERIC -> {
                if (app.genericKey.supportedForCurrentBrand()) {
                    app.genericKey.setNearQuickNoticeEnabled(checked);
                }
            }
        }
    }

    private Button buildUtilityFooterPill(String label, Runnable action) {
        Button btn = ui.button(label, action, true);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setTextSize(12.5f);
        btn.setMinimumHeight(ui.dp(38));
        btn.setMinHeight(ui.dp(38));
        btn.setPadding(ui.dp(4), ui.dp(5), ui.dp(4), ui.dp(5));
        return btn;
    }

    private void showRuntimeAndPowerStats(Backend backend,
                                          GalaxyProximity proximity,
                                          Supplier<MainActivity.KeyCardContent> source,
                                          int initialTab) {
        String vid = app.activeVehicleId();
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12));

        int[] activeTab = new int[]{initialTab == 1 ? 1 : 0};
        PhoneUiKit.HealthStatusBanner topBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "测距偏好 ›", () -> showKeyPreferences(backend, proximity));
        TextView detailText = ui.text("", 12, PhoneUiKit.INK, false);
        detailText.setLineSpacing(ui.dp(3), 1f);

        Runnable renderTab = () -> {
            boolean showJourney = activeTab[0] == 0;
            if (showJourney) {
                boolean prepareActive = app.trip != null && app.trip.isPrepareEffective();
                boolean vibrateOn = app.trip != null && app.trip.enabled(TripPolicy.Feature.VIBRATE);
                int prewarms = app.trip == null ? 0 : app.trip.prewarmCount(vid);
                int vibrates = app.trip == null ? 0 : app.trip.unlockVibrateCount(vid);
                String header = TripPolicy.formatJourneyAssistHeader(
                        app.lockedApproachPriority(), prepareActive, vibrateOn, prewarms, vibrates);
                topBanner.update(
                        monitorRunning() ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.INFO,
                        (app.lockedApproachPriority() ? "锁屏靠近优先" : "均衡省电测距")
                                + " · 本轮预热 " + prewarms + " 次 / 轻震 " + vibrates + " 次",
                        "测距偏好 ›",
                        () -> showKeyPreferences(backend, proximity));
                detailText.setText(header + "\n\n" + app.keyJourneys.describe(vid));
            } else {
                String scanLabel = source.get().scan().label;
                topBanner.update(
                        monitorRunning() ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.INFO,
                        "当前档位 · " + scanLabel + "（近 24 小时全车运行统计）",
                        "测距偏好 ›",
                        () -> showKeyPreferences(backend, proximity));
                detailText.setText(KeyRuntimeHistory.INSTANCE.describe(scanLabel, SystemClock.elapsedRealtime()));
            }
        };

        PhoneUiKit.SegmentedTabBar tabBar = ui.segmentedTabBar(
                new String[]{JOURNEY_BUTTON_LABEL, POWER_STATS_BUTTON_LABEL},
                activeTab[0],
                idx -> {
                    activeTab[0] = idx;
                    renderTab.run();
                });
        ui.add(root, tabBar.root, 0);
        ui.add(root, topBanner.root, 10);
        ui.add(root, detailText, 10);
        renderTab.run();

        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setClipToPadding(false);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        String vehicle = app.vehicleName();
        String dialogTitle = (vehicle == null || vehicle.trim().isEmpty())
                ? RUNTIME_STATS_DIALOG_TITLE
                : (RUNTIME_STATS_DIALOG_TITLE + " · " + vehicle.trim());
        dialogs.builder()
                .setTitle(dialogTitle)
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void runKeyAction(Backend backend, GalaxyProximity galaxy) {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown()) return;
        switch (keyStep(backend, galaxy)) {
            case CARD -> {
                if (host.isWidgetBindPending()) return;
                if (app.widgets != null && app.widgets.probe()) host.bindWidget();
                else if (backend == Backend.LYNK) openLynkApp();
                else if (backend == Backend.GALAXY) openGalaxyApp();
                else openCurrentBrandApp();
            }
            case AUTHORIZATION -> host.requestControlAuthorization();
            case KEY -> {
                if (backend == Backend.GENERIC && app.genericKey.blockedByForegroundLaunch()) {
                    if (canSwitchToBackgroundSilentControl()) {
                        boolean resumed = switchToBackgroundSilentControl();
                        host.toast(silentControlSwitchToast(resumed, app.genericKey.profileConfigured()));
                        return;
                    }
                    if (canConfigureShizukuForegroundRelay()) {
                        openShizukuRelaySettings();
                        return;
                    }
                }
                if (backend == Backend.LYNK) configureLynkKey();
                else if (backend == Backend.GALAXY) configureGalaxyKey(galaxy);
                else configureGenericKey();
            }
            case READY -> ensureDefaultActionsAndStartMonitoring(backend, galaxy);
            case MONITORING -> confirmStopKeyMonitoring(backend, galaxy);
            case INACTIVE, UNSUPPORTED, LOADING -> { }
        }
    }

    private boolean switchToBackgroundSilentControl() {
        app.actions.confirmations.setForegroundLaunchEnabled(false);
        if (app.trip != null && app.trip.enabled(TripPolicy.Feature.QUIET)) {
            app.trip.prefs.edit().putBoolean(app.trip.key(TripPolicy.Feature.QUIET.name()), false).apply();
            app.trip.reload();
        }
        app.genericKey.onForegroundLaunchPolicyChanged();
        app.changed();
        renderIfReady();
        return app.genericKey.run() != null;
    }

    private boolean canSwitchToBackgroundSilentControl() {
        return app.brand != null
                && app.brand.controls != null
                && !ForegroundLaunchPolicy.brandRequiresForegroundForLockOrUnlock(app.brand, app.learnedForegroundSnapshot())
                && app.actions != null
                && app.actions.confirmations != null
                && app.actions.confirmations.foregroundLaunchEnabled();
    }

    private boolean canConfigureShizukuForegroundRelay() {
        if (!app.genericKey.requiresShizukuRelay() || app.actions == null) return false;
        ShizukuJump.State st = app.actions.jump.prereqSnapshot().state();
        return st != ShizukuJump.State.UNSUPPORTED_ANDROID
                && st != ShizukuJump.State.CLEANUP_BLOCKED;
    }

    private void openShizukuRelaySettings() {
        new TripSettings(activity, app, dialogs, ui).show(null, null, () -> {
            app.changed();
            renderIfReady();
        });
    }

    private void ensureDefaultActionsAndStartMonitoring(Backend backend, GalaxyProximity galaxy) {
        switch (backend) {
            case GALAXY -> {
                if (galaxy != null && !galaxy.hasEnabledAction()) {
                    galaxy.setEnabled(ControlDirection.UNLOCK, true);
                    galaxy.setEnabled(ControlDirection.LOCK, true);
                }
            }
            case LYNK -> {
                if (!app.lynkKey.hasEnabledAction()) {
                    app.lynkKey.setEnabled(ControlDirection.UNLOCK, true);
                    app.lynkKey.setEnabled(ControlDirection.LOCK, true);
                }
            }
            case GENERIC -> {
                if (!app.genericKey.hasEnabledAction()) {
                    app.genericKey.setEnabled(ControlDirection.UNLOCK, true);
                    app.genericKey.setEnabled(ControlDirection.LOCK, true);
                }
            }
        }
        renderIfReady();
        startKeyMonitoring(backend, galaxy);
    }

    static boolean shouldShowQuickWashBanner(boolean bound, long washState) {
        return bound && washState != 0L;
    }

    private void toggleQuickWashPause(Backend backend, GalaxyProximity galaxy) {
        if (app.washMode == null) return;
        long current = app.washMode.state();
        if (current > 0L) {
            app.washMode.resume();
            host.toast("已结束洗车暂停（远离车辆一次后恢复自动解锁）");
        } else if (current == GalaxyWashMode.WAIT_FOR_EXIT) {
            app.washMode.clear();
            host.toast("已立即恢复自动解闭锁判断");
        } else {
            app.washMode.start();
            int mins = app.washMode.minutes();
            host.toast(mins == 0 ? "已开启洗车暂停（手动恢复前不自动解闭锁）"
                    : "已开启洗车暂停 " + mins + " 分钟，期间不自动解闭锁");
        }
        switch (backend) {
            case GALAXY -> {
                if (galaxy != null) galaxy.recheckMonitoring();
                app.galaxyProximityChanged();
            }
            case LYNK -> app.lynkKey.recheckMonitoring();
            case GENERIC -> app.genericKey.recheckMonitoring();
        }
        renderIfReady();
    }

    private void openKeySetupWizard(Backend backend, GalaxyProximity proximity,
                                    GenericKeyBindDialog.BindingAdapter adapter) {
        boolean curUnlock = switch (backend) {
            case GALAXY -> proximity != null && proximity.enabled(ControlDirection.UNLOCK);
            case LYNK -> app.lynkKey.unlock();
            case GENERIC -> app.genericKey.unlock();
        };
        boolean curLock = switch (backend) {
            case GALAXY -> proximity != null && proximity.enabled(ControlDirection.LOCK);
            case LYNK -> app.lynkKey.lock();
            case GENERIC -> app.genericKey.lock();
        };
        boolean curNotice = switch (backend) {
            case GALAXY -> proximity != null && proximity.nearQuickNoticeEnabled();
            case LYNK -> app.lynkKey.nearQuickNoticeEnabled();
            case GENERIC -> app.genericKey.nearQuickNoticeEnabled();
        };
        GalaxyUnlockProfiles targetProfiles = switch (backend) {
            case GALAXY -> proximity == null ? null : proximity.unlockProfiles();
            case LYNK -> app.lynkKey.unlockProfiles();
            case GENERIC -> app.genericKey.unlockProfiles();
        };
        GenericKeyProfile existingBefore = adapter.existingProfile();
        boolean hasExistingBefore = existingBefore != null && existingBefore.isValid();
        KeySetupAdvisor.DistancePreset initialDistPreset = KeySetupAdvisor.DistancePreset.STANDARD;
        if (hasExistingBefore && targetProfiles != null) {
            var defs = targetProfiles.defaults();
            initialDistPreset = KeySetupAdvisor.DistancePreset.matching(
                    curUnlock, defs.unlockDbm(), curLock, defs.lockDbm());
        }
        new KeySetupWizardDialog(activity, app, dialogs, adapter, curUnlock, curLock, curNotice,
                new KeySetupWizardDialog.CompletionHandler() {
                    @Override
                    public String completeWizard(GenericKeyProfile profile, KeySetupAdvisor.ActionPreset preset) {
                        return completeWizard(profile, preset, null);
                    }

                    @Override
                    public String completeWizard(GenericKeyProfile profile,
                                                 KeySetupAdvisor.ActionPreset preset,
                                                 KeySetupAdvisor.DistancePreset distancePreset) {
                        GenericKeyProfile existing = adapter.existingProfile();
                        boolean keepExisting = existing != null && existing.isValid();
                        String err = adapter.saveAndBind(profile, keepExisting);
                        if (err != null) return err;
                        if (distancePreset != null && targetProfiles != null) {
                            var prevDefs = targetProfiles.defaults();
                            targetProfiles.setDefaults(new GalaxyUnlockProfiles.Actions(
                                    preset != null ? preset.unlock : prevDefs.unlock(),
                                    distancePreset.unlockDbm,
                                    preset != null ? preset.lock : prevDefs.lock(),
                                    distancePreset.lockDbm,
                                    prevDefs.pocketUnlock(),
                                    prevDefs.preferNotification(),
                                    prevDefs.pauseWhenPlugged()));
                        }
                        applyActionPreset(backend, proximity, preset);
                        renderIfReady();
                        startKeyMonitoring(backend, proximity);
                        return null;
                    }

                    @Override
                    public void openAdvancedManualDialog() {
                        new GenericKeyBindDialog(activity, app, dialogs,
                                BluetoothKeyPanelController.this::renderIfReady, adapter).show();
                    }
                }).withInitialDistancePreset(initialDistPreset).show();
    }

    private void applyActionPreset(Backend backend, GalaxyProximity proximity, KeySetupAdvisor.ActionPreset preset) {
        if (preset == null) return;
        switch (backend) {
            case GALAXY -> {
                if (proximity != null && app.loadedCarKey() == proximity) {
                    proximity.setEnabled(ControlDirection.UNLOCK, preset.unlock);
                    proximity.setEnabled(ControlDirection.LOCK, preset.lock);
                    proximity.setNearQuickNoticeEnabled(preset.quickNotice);
                }
            }
            case LYNK -> {
                if (app.brand == BrandConfig.LYNKCO) {
                    app.lynkKey.setEnabled(ControlDirection.UNLOCK, preset.unlock);
                    app.lynkKey.setEnabled(ControlDirection.LOCK, preset.lock);
                    app.lynkKey.setNearQuickNoticeEnabled(preset.quickNotice);
                }
            }
            case GENERIC -> {
                if (app.genericKey.supportedForCurrentBrand()) {
                    app.genericKey.setEnabled(ControlDirection.UNLOCK, preset.unlock);
                    app.genericKey.setEnabled(ControlDirection.LOCK, preset.lock);
                    app.genericKey.setNearQuickNoticeEnabled(preset.quickNotice);
                }
            }
        }
    }

    private void configureGenericKey() {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown() || !app.genericKey.supportedForCurrentBrand()) {
            return;
        }
        if (app.genericKey.blockedByForegroundLaunch()) {
            if (canSwitchToBackgroundSilentControl()) {
                switchToBackgroundSilentControl();
            } else if (canConfigureShizukuForegroundRelay()) {
                openShizukuRelaySettings();
                return;
            } else {
                host.toast(app.genericKey.foregroundBlockGuidance());
                return;
            }
        }
        if (!app.isArmed()) {
            host.toast("请先核对官方小组件并开启「允许车控」");
            return;
        }
        if (!hasGalaxyProximityPermissions(this::configureGenericKey)) return;
        openKeySetupWizard(Backend.GENERIC, null, GenericKeyBindDialog.genericAdapter(app));
    }

    private void configureGalaxyKey(GalaxyProximity proximity) {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown()
                || proximity == null || app.loadedCarKey() != proximity) {
            return;
        }
        if (!app.isArmed()) {
            host.toast("请先核对银河官方卡片并开启「允许车控」");
            return;
        }
        if (app.widgets == null || app.widgets.primary() == null) {
            host.toast("请先在首页绑定银河官方小组件");
            return;
        }
        String signature = app.widgets.galaxyKeyCardSignature();
        if (signature.isEmpty()) {
            host.toast("请刷新能显示车辆图的银河官方卡片");
            return;
        }
        int cardId = app.widgets.primary().id;
        if (!hasGalaxyProximityPermissions(() -> configureGalaxyKey(proximity))) return;
        GenericKeyBindDialog.BindingAdapter adapter = new GenericKeyBindDialog.BindingAdapter() {
            @Override public BrandConfig expectedBrand() { return BrandConfig.GALAXY; }
            @Override public GenericKeyProfile existingProfile() { return proximity.toPickerProfile(); }
            @Override public GenericKeyProfile.MatchMode defaultMatchMode() {
                return GalaxyProximity.defaultPickerMatchMode(
                        proximity.savedDeviceName(),
                        proximity.binding() == null ? "" : proximity.binding().address());
            }
            @Override public String nameHint() { return "如 GeelyVehicleXXX 或 Geely_Auto"; }
            @Override public boolean requiresMacAddress() { return true; }
            @Override public String ruleNote() {
                return "提示：点选上方扫描到的爱车即可自动填入 MAC 地址与车机名称。";
            }
            @Override public String audioSectionSummary() {
                return GenericKeyCarAudioMonitor.bindingSectionNotice();
            }
            @Override public boolean hasScreenOffHardwareNote() { return false; }
            @Override public String saveAndBind(GenericKeyProfile draft, boolean keepExisting) {
                if (app.loadedCarKey() != proximity) return "当前品牌或车辆状态已变化，请重试";
                String message = proximity.bindFromPicker(draft, cardId, signature, keepExisting);
                return message.contains("已保存") ? null : message;
            }
        };
        openKeySetupWizard(Backend.GALAXY, proximity, adapter);
    }

    private void configureLynkKey() {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown() || app.brand != BrandConfig.LYNKCO) {
            return;
        }
        if (!app.isArmed()) {
            host.toast("请先核对顶部领克小组件并开启「允许车控」");
            return;
        }
        var key = app.lynkKey;
        var card = key.topCard();
        if (card == null) {
            host.toast("请先在首页授权顶部领克小组件，等待车辆信息加载");
            return;
        }
        if (requestKeyPermissions(GalaxyKeyScan.missingPermissions(activity), this::configureLynkKey) == false) {
            return;
        }
        var reviewedRun = key.run();
        GenericKeyBindDialog.BindingAdapter adapter = new GenericKeyBindDialog.BindingAdapter() {
            @Override public BrandConfig expectedBrand() { return BrandConfig.LYNKCO; }
            @Override public GenericKeyProfile existingProfile() { return key.toPickerProfile(); }
            @Override public GenericKeyProfile.MatchMode defaultMatchMode() {
                return key.pickerOrDefaultMatchMode();
            }
            @Override public String nameHint() { return "如 Lynk&CoVehicle12345 或 GeelyVehicle951"; }
            @Override public boolean requiresMacAddress() { return true; }
            @Override public String ruleNote() {
                return "提示：点选上方扫描到的爱车即可自动填入 MAC 地址与车机名称。";
            }
            @Override public String audioSectionSummary() {
                return GenericKeyCarAudioMonitor.bindingSectionNotice();
            }
            @Override public boolean hasScreenOffHardwareNote() { return false; }
            @Override public String saveAndBind(GenericKeyProfile draft, boolean keepExisting) {
                if (app.brand != BrandConfig.LYNKCO) return "当前品牌已变化，请重试";
                String message = key.bindFromPicker(draft, card, keepExisting, reviewedRun);
                return (message.startsWith("已更新") || message.startsWith("已核对")) ? null : message;
            }
        };
        openKeySetupWizard(Backend.LYNK, null, adapter);
    }

    private boolean openCurrentBrandApp() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(app.brand.packageName);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        host.toast("请安装并打开" + app.brand.appName + " App");
        return false;
    }

    private void startKeyMonitoring(Backend backend, GalaxyProximity galaxy) {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown()
                || keyStep(backend, galaxy) != MainActivity.KeyStep.READY) {
            return;
        }
        if (backend == Backend.GALAXY && galaxy != null) {
            if (!galaxy.hasEnabledAction()) return;
            List<String> missing = new ArrayList<>(Arrays.asList(GalaxyKeyScan.missingPermissions(activity)));
            if (Build.VERSION.SDK_INT >= 33
                    && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (requestKeyPermissions(missing.toArray(new String[0]), () -> startKeyMonitoring(backend, galaxy))) {
                Toast.makeText(activity, galaxy.start(activity), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (backend == Backend.GENERIC) {
            var generic = app.genericKey;
            if (!generic.hasEnabledAction()) return;
            var profileSnapshot = generic.profile();
            var card = generic.topCard();
            List<String> missing = new ArrayList<>(Arrays.asList(GalaxyKeyScan.missingPermissions(activity)));
            if (Build.VERSION.SDK_INT >= 33
                    && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (!requestKeyPermissions(missing.toArray(new String[0]), () -> {
                if (profileSnapshot.equals(generic.profile()) && card != null && card.equals(generic.topCard())) {
                    startKeyMonitoring(Backend.GENERIC, null);
                }
            })) return;
            String message = generic.start();
            Toast.makeText(activity, message.isEmpty() ? "正在启动监测" : message, Toast.LENGTH_SHORT).show();
            return;
        }
        var key = app.lynkKey;
        if (!key.hasEnabledAction()) return;
        String address = key.address();
        var card = key.topCard();
        List<String> missing = new ArrayList<>(Arrays.asList(GalaxyKeyScan.missingPermissions(activity)));
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!requestKeyPermissions(missing.toArray(new String[0]), () -> {
            if (address.equals(key.address()) && card != null && card.equals(key.topCard())) {
                startKeyMonitoring(Backend.LYNK, null);
            }
        })) return;
        String message = key.start();
        Toast.makeText(activity, message.isEmpty() ? "正在启动监测" : message, Toast.LENGTH_SHORT).show();
    }

    private void confirmStopKeyMonitoring(Backend backend, GalaxyProximity galaxy) {
        long session = galaxy == null ? 0 : galaxy.sessionId();
        var lynkRun = backend == Backend.LYNK ? app.lynkKey.run() : null;
        var genericRun = backend == Backend.GENERIC ? app.genericKey.run() : null;
        dialogs.builder().setTitle("停止监测？")
                .setMessage("靠近自动解锁、离开自动上锁和近距离车锁通知会暂停。钥匙档案和设置会保留，可随时点「启用监测」。")
                .setNegativeButton("取消", null)
                .setPositiveButton("停止监测", (dialog, which) -> {
                    if (!host.isResumed() || keyPanel == null || !keyPanel.isShown()) return;
                    switch (backend) {
                        case LYNK -> { if (app.lynkKey.current(lynkRun)) app.lynkKey.stop(); }
                        case GALAXY -> { if (galaxy != null && app.loadedCarKey() == galaxy && galaxy.current(session)) galaxy.stop(); }
                        case GENERIC -> { if (app.genericKey.current(genericRun)) app.genericKey.stop(); }
                    }
                }).show();
    }

    private GalaxyUnlockProfileDialogs buildUnlockProfileDialogs(Backend backend, GalaxyProximity proximity) {
        MainActivity.KeyStep step = keyStep(backend, proximity);
        if (step == MainActivity.KeyStep.INACTIVE || step == MainActivity.KeyStep.UNSUPPORTED) return null;
        boolean bound = step == MainActivity.KeyStep.READY || step == MainActivity.KeyStep.MONITORING;
        Runnable notifyPanel = () -> {
            switch (backend) {
                case GALAXY -> {
                    if (proximity != null) proximity.recheckMonitoring();
                    app.galaxyProximityChanged();
                }
                case LYNK -> app.lynkKey.recheckMonitoring();
                case GENERIC -> app.genericKey.recheckMonitoring();
            }
            renderIfReady();
        };
        return switch (backend) {
            case GALAXY -> new GalaxyUnlockProfileDialogs(
                    activity, dialogs, proximity.unlockProfiles(), notifyPanel,
                    true, bound ? () -> chooseGalaxyProximityKey(proximity) : null,
                    host::openNotificationAccess, proximity::officialWakeEnabled, proximity::setOfficialWakeEnabled);
            case LYNK -> new GalaxyUnlockProfileDialogs(
                    activity, dialogs, app.lynkKey.unlockProfiles(), notifyPanel,
                    false, bound ? this::learnLynkVehicle : null, this::openLynkApp,
                    app.lynkKey::officialWakeEnabled, app.lynkKey::setOfficialWakeEnabled);
            case GENERIC -> GalaxyUnlockProfileDialogs.forGeneric(
                    activity, dialogs, app.genericKey.unlockProfiles(), notifyPanel, app.brand.name,
                    app.isArmed() && !app.genericKey.blockedByForegroundLaunch() ? this::configureGenericKey : null,
                    this::openCurrentBrandApp);
        };
    }

    private void showUnlockProfiles(Backend backend, GalaxyProximity proximity) {
        GalaxyUnlockProfileDialogs built = buildUnlockProfileDialogs(backend, proximity);
        if (built == null) return;
        unlockProfileDialogs = built;
        unlockProfileDialogs.show();
    }

    private void showKeyPreferences(Backend backend, GalaxyProximity proximity) {
        GalaxyUnlockProfileDialogs built = buildUnlockProfileDialogs(backend, proximity);
        if (built == null) return;
        unlockProfileDialogs = built;
        unlockProfileDialogs.showPreferences(
                () -> new TripSettings(activity, app, dialogs, ui).show(null, null, this::renderIfReady));
    }

    private boolean hasGalaxyProximityPermissions(Runnable continueAction) {
        return requestKeyPermissions(keyPermissionsMissing(), continueAction);
    }

    private boolean requestKeyPermissions(String[] missing, Runnable continueAction) {
        if (missing.length == 0) return true;
        afterGalaxyPermissions = continueAction;
        galaxyPermissionsGranted = false;
        activity.requestPermissions(missing, proximityRequestCode);
        return false;
    }

    private String[] keyPermissionsMissing() {
        if (app.brand == BrandConfig.LYNKCO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return host.canConnectBluetooth() ? new String[0] : new String[]{Manifest.permission.BLUETOOTH_CONNECT};
        }
        return GalaxyKeyScan.missingPermissions(activity);
    }

    private boolean openLynkApp() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(BrandConfig.LYNKCO.packageName);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        host.toast("请安装并打开中国版领克 App");
        return false;
    }

    private void learnLynkVehicle() {
        var key = app.lynkKey;
        pendingLynkReturn = null;
        if (app.brand != BrandConfig.LYNKCO || !host.isResumed() || keyPanel == null || !keyPanel.isShown()) return;
        if (!hasGalaxyProximityPermissions(this::learnLynkVehicle)) return;
        var card = key.topCard();
        if (card == null) {
            host.toast("请先在首页授权顶部领克小组件，等待车辆信息加载");
            return;
        }
        if (key.run() == null) key.clearObservation();
        checkLynkVehicle(new LynkBindingReview(key.address(), card, key.run(),
                SystemClock.elapsedRealtime() + GALAXY_KEY_RETURN_TIMEOUT_MS));
    }

    private boolean currentLynkReview(LynkBindingReview review) {
        var key = app.lynkKey;
        return host.isResumed() && keyPanel != null && keyPanel.isShown()
                && app.brand == BrandConfig.LYNKCO && key.run() == review.run()
                && SystemClock.elapsedRealtime() <= review.expiresAt()
                && review.previous().equals(key.address())
                && review.card().equals(key.topCard());
    }

    private void resumeLynkKeyBinding() {
        var review = pendingLynkReturn;
        if (review == null || keyPanel == null) return;
        keyPanel.postDelayed(() -> {
            if (pendingLynkReturn == review && host.isResumed()) {
                pendingLynkReturn = null;
                if (currentLynkReview(review)) checkLynkVehicle(review);
            }
        }, GALAXY_KEY_RECHECK_DELAY_MS);
    }

    private void checkLynkVehicle(LynkBindingReview review) {
        if (!currentLynkReview(review)) return;
        var key = app.lynkKey;
        var snapshot = CarKeyConnections.readFresh(activity);
        var candidate = key.candidate(snapshot);
        var peer = candidate.peer();
        if (peer == null) {
            var help = dialogs.builder()
                    .setTitle(review.previous().isEmpty() ? "绑定无感钥匙" : "核对车机")
                    .setMessage(candidate.state().lynkHint())
                    .setNegativeButton("返回", null)
                    .setPositiveButton("重新检测", (dialog, which) -> checkLynkVehicle(review));
            if (candidate.state().canOpenOfficialApp()) {
                help.setMessage(candidate.state().lynkHint() + "\n请在领克 App 连接本车钥匙，返回后会自动检测。")
                        .setNeutralButton("打开领克 App", (dialog, which) -> {
                            if (currentLynkReview(review) && openLynkApp()) pendingLynkReturn = review;
                        });
            }
            help.show();
            return;
        }
        if (review.run() == null && !review.previous().isEmpty() && !review.previous().equals(peer.address())) {
            var match = key.checkAddress(snapshot, SystemClock.elapsedRealtime());
            if (match == LynkKeyLink.Match.RESTORED) {
                app.changed();
                if (key.verifiedAddress(peer.address())) host.toast(key.status());
                else checkLynkVehicle(new LynkBindingReview(key.address(), review.card(), null, review.expiresAt()));
                return;
            }
            if (match == LynkKeyLink.Match.CHECKING_NAME) {
                pendingLynkReturn = review;
                keyPanel.postDelayed(() -> {
                    if (pendingLynkReturn == review) {
                        pendingLynkReturn = null;
                        checkLynkVehicle(review);
                    }
                }, KeyAddressObservation.RECHECK_MS);
                return;
            }
        }
        if (review.previous().equals(peer.address()) && key.verifiedAddress(peer.address())
                && key.matchesReviewedName(peer) && key.matchesWidget()) {
            dialogs.builder().setTitle("车机地址一致")
                    .setMessage("当前连接「" + peer.label() + "」与已绑定的车机一致。")
                    .setNegativeButton("关闭", null).show();
            return;
        }
        boolean sameCard = key.matchesWidget();
        boolean keep = sameCard && key.matchesReviewedName(peer) && (review.previous().equals(peer.address())
                || !snapshot.includes(review.previous()));
        var confirm = dialogs.builder().setTitle("确认是同一辆车")
                .setMessage(peer.label() + "\n请核对首页顶部的领克小组件属于这辆车。"
                        + (review.run() == null ? "" : "\n确认绑定后监测会暂停。"))
                .setNegativeButton("取消", null)
                .setPositiveButton(keep ? "确认同车" : "确认绑定", (dialog, which) -> saveLynkVehicle(review, peer, keep));
        if (keep && !review.previous().equals(peer.address())) {
            confirm.setNeutralButton("更换车辆", (dialog, which) -> saveLynkVehicle(review, peer, false));
        }
        confirm.show();
    }

    private void saveLynkVehicle(LynkBindingReview review, GalaxyKeyPeer peer, boolean keepSettings) {
        if (!currentLynkReview(review)
                || !app.lynkKey.bind(review.previous(), peer, review.card(), keepSettings, review.run())) {
            host.toast("设备、车卡或授权已变化，请重新识别本车");
        }
        renderIfReady();
    }

    private void chooseGalaxyProximityKey(GalaxyProximity proximity) {
        if (!host.isResumed() || keyPanel == null || !keyPanel.isShown() || app.loadedCarKey() != proximity) return;
        pendingGalaxyKeyReturn = null;
        if (!app.isArmed()) {
            Toast.makeText(activity, "请先核对银河官方卡片并开启允许车控", Toast.LENGTH_LONG).show();
            return;
        }
        int cardId = app.widgets.primary().id;
        String signature = app.widgets.galaxyKeyCardSignature();
        if (signature.isEmpty()) {
            Toast.makeText(activity, "请刷新能显示车辆图的银河官方卡片", Toast.LENGTH_LONG).show();
            return;
        }
        checkGalaxyKeyBinding(new GalaxyKeyBindingReview(proximity, proximity.binding(), cardId, signature));
    }

    private boolean isCurrentGalaxyKeyReview(GalaxyKeyBindingReview review) {
        return host.isResumed() && keyPanel != null && keyPanel.isShown()
                && app.loadedCarKey() == review.proximity()
                && review.proximity().binding() == review.previousBinding()
                && app.isArmed()
                && app.widgets.primary() != null
                && app.widgets.primary().id == review.cardId()
                && app.widgets.galaxyKeyCardSignature().equals(review.signature());
    }

    private void checkGalaxyKeyBinding(GalaxyKeyBindingReview review) {
        checkGalaxyKeyBinding(review, false);
    }

    private void checkGalaxyKeyBinding(GalaxyKeyBindingReview review, boolean retriedNameCheck) {
        if (!isCurrentGalaxyKeyReview(review)) {
            if (!retriedNameCheck && host.isResumed() && keyPanel != null && keyPanel.isShown()) {
                host.toast("车辆卡片或授权已变化，请重新核对绑定");
            }
            return;
        }
        if (!hasGalaxyProximityPermissions(() -> checkGalaxyKeyBinding(review, retriedNameCheck))) return;
        GalaxyProximity proximity = review.proximity();
        CarKeyConnections.Candidate candidate = proximity.findKeyCandidate();
        if (candidate.peer() != null) {
            if (proximity.canAutoConfirmConnectedPeer(review.previousBinding(), candidate.peer())) {
                GalaxyProximity.AddressCheck check = proximity.checkConnectedAddress(review.previousBinding(),
                        SystemClock.elapsedRealtime(), proximity.canUseOfficialNotifications());
                if (proximity.binding() != review.previousBinding()) {
                    proximity.recheckMonitoring();
                    Toast.makeText(activity, check.detail(), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (check.checkingName() && !retriedNameCheck) {
                    keyPanel.postDelayed(() -> checkGalaxyKeyBinding(review, true), KeyAddressObservation.RECHECK_MS);
                    return;
                }
            }
            confirmGalaxyKeyBinding(review, candidate.peer());
            return;
        }
        String guide = candidate.state().detail
                + (candidate.state().canOpenOfficialApp()
                ? "\n\n首次连接建议：\n1. 点「打开银河 App」靠近车辆等待钥匙显示已连接；\n2. 返回本页面后会自动复检并完成身份绑定。"
                : "");
        AlertDialog.Builder help = dialogs.builder().setTitle("首次连接引导 · 暂无法绑定钥匙")
                .setMessage(guide)
                .setNegativeButton("返回", null)
                .setPositiveButton("重新检测", (dialog, which) -> checkGalaxyKeyBinding(review));
        if (candidate.state().canOpenOfficialApp()) {
            help.setNeutralButton("打开银河 App", (dialog, which) -> {
                if (isCurrentGalaxyKeyReview(review) && openGalaxyApp()) {
                    pendingGalaxyKeyReturn = new GalaxyKeyBindingReturn(review,
                            SystemClock.elapsedRealtime() + GALAXY_KEY_RETURN_TIMEOUT_MS);
                }
            });
        }
        help.show();
    }

    private void confirmGalaxyKeyBinding(GalaxyKeyBindingReview review, GalaxyKeyPeer key) {
        GalaxyProximity proximity = review.proximity();
        if (proximity.canUpdateAddress(review.previousBinding(), key)) {
            boolean changed = !review.previousBinding().address().equals(key.address());
            String message = changed
                    ? "已保存：" + proximity.savedKeyLabel() + "\n当前连接：" + key.label()
                            + "\n\n请核对当前连接是否属于小组件中的这辆车。确认同车后会保留已有开关和自动车锁方案。"
                    : "当前连接「" + key.label() + "」与已保存的车机地址一致。";
            AlertDialog.Builder check = dialogs.builder().setTitle(changed ? "核对新的车机地址" : "车机地址一致")
                    .setMessage(message).setNegativeButton("返回", null)
                    .setNeutralButton("更换车辆", (dialog, which) -> confirmNewGalaxyKeyBinding(review, key));
            if (changed) {
                check.setPositiveButton("确认同车", (dialog, which) -> {
                    String result = isCurrentGalaxyKeyReview(review)
                            ? proximity.confirmAddress(review.previousBinding(), key)
                            : "车辆卡片或授权已变化，请重新核对";
                    Toast.makeText(activity, result, Toast.LENGTH_LONG).show();
                });
            }
            check.show();
            return;
        }
        confirmNewGalaxyKeyBinding(review, key);
    }

    private void confirmNewGalaxyKeyBinding(GalaxyKeyBindingReview review, GalaxyKeyPeer key) {
        dialogs.builder().setTitle("确认是同一辆车")
                .setMessage("请确认「" + key.label() + "」对应当前银河小组件里的车辆。"
                        + "无法确认设备归属时请取消。试测期间请保持当前账号下的单车配置。"
                        + (review.previousBinding() != null ? "更换车辆后清除原车地址，并关闭两个自动动作。" : ""))
                .setNegativeButton("取消", null).setPositiveButton("确认绑定", (dialog, which) -> {
                    if (isCurrentGalaxyKeyReview(review)) {
                        Toast.makeText(activity, review.proximity().bind(key, review.cardId(), review.signature()),
                                Toast.LENGTH_LONG).show();
                    } else {
                        host.toast("车辆卡片或授权已变化，请重新核对绑定");
                    }
                }).show();
    }

    private void resumeGalaxyKeyBinding() {
        GalaxyKeyBindingReturn request = pendingGalaxyKeyReturn;
        if (request == null || keyPanel == null) return;
        keyPanel.postDelayed(() -> {
            if (!host.isResumed() || pendingGalaxyKeyReturn != request) return;
            pendingGalaxyKeyReturn = null;
            if (SystemClock.elapsedRealtime() <= request.expiresAt() && isCurrentGalaxyKeyReview(request.review())) {
                checkGalaxyKeyBinding(request.review());
            }
        }, GALAXY_KEY_RECHECK_DELAY_MS);
    }

    private boolean openGalaxyApp() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(BrandConfig.GALAXY.packageName);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        Toast.makeText(activity, "请在手机打开银河官方 App", Toast.LENGTH_SHORT).show();
        return false;
    }
}
