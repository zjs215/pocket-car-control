package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.handheld.SuperSwitchDrawables;

import java.util.Map;

import rikka.shizuku.Shizuku;

/**
 * Intuitive MIUIX / HyperOS visual gesture configuration sheet for Shizuku 2.0 (F6)
 * pocket screen-off physical volume-down blind car control.
 *
 * <p>Replaces the dense paragraph and blind cycling button with:
 * <ol>
 *   <li>Live readiness diagnosis banner with one-tap Shizuku authorization / launch.</li>
 *   <li>Responsive master toggle (auto-requests Shizuku permission instead of dead disabled switch).</li>
 *   <li>Side-by-side visual gesture mapping (Double-press -> Unlock; Triple-press -> 3 visible segmented pills).</li>
 *   <li>Concise 3-bullet safety fence summary.</li>
 * </ol>
 */
final class ShizukuVolumeKeySettingsDialog {
    private static final String SHIZUKU_MANAGER_PKG = "moe.shizuku.privileged.api";
    private static final int SHIZUKU_PERM_REQ_CODE = 6961;
    private static final int READY_OK_DARK = 0xFF34D399;
    private static final int READY_OK_DAY = 0xFF0F9D6E;
    private static final int WARN_AMBER_DARK = 0xFFFBBF24;
    private static final int WARN_AMBER_DAY = 0xFFC67A08;

    private ShizukuVolumeKeySettingsDialog() {}

    static AlertDialog show(final Activity activity,
                            final GarageApp app,
                            final ThemeDialogs dialogs,
                            final Runnable onChanged,
                            final Runnable openShizukuSettings) {
        if (activity == null || app == null || dialogs == null) return null;

        final LinearLayout root = new LinearLayout(dialogs.context());
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(activity, 20);
        root.setPadding(padH, dp(activity, 6), padH, dp(activity, 16));

        final Runnable[] refreshUiRef = new Runnable[1];
        populateInteractiveBody(activity, app, dialogs, root, true, onChanged, openShizukuSettings,
                new Runnable() {
                    @Override
                    public void run() {
                        requestOrOpenShizuku(activity, openShizukuSettings);
                    }
                }, refreshUiRef);

        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setClipToPadding(false);
        scroll.addView(root);

        String vehicle = app.vehicleName();
        String title = (vehicle == null || vehicle.trim().isEmpty())
                ? ShizukuVolumeKeyController.SETTINGS_ROW_TITLE
                : (ShizukuVolumeKeyController.SETTINGS_ROW_TITLE + " · " + vehicle.trim());

        return dialogs.builder()
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
    }

    /**
     * Builds the complete visual gesture configuration cards into {@code container}.
     * Used both by the standalone dialog and by the inline section in {@link GalaxyUnlockProfileDialogs}.
     */
    static void populateInteractiveBody(final Activity activity,
                                        final GarageApp app,
                                        final ThemeDialogs dialogs,
                                        final LinearLayout container,
                                        final boolean showSafetyCard,
                                        final Runnable onChanged,
                                        final Runnable openShizukuSettings,
                                        final Runnable onShizukuAction,
                                        final Runnable[] refreshOut) {
        final boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());

        // 1. Live Readiness Status Card
        final LinearLayout readinessCard = buildSurfaceCard(activity, dialogs);
        LinearLayout readinessHeader = horizontalRow(dialogs);
        final TextView readinessBadge = makeText(dialogs, "", 13.5f, true, dialogs.palette().ink());
        readinessHeader.addView(readinessBadge, new LinearLayout.LayoutParams(0, -2, 1f));

        final Button readinessActionBtn = makeCompactActionPill(activity, dialogs, "");
        LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(-2, -2);
        actionLp.setMarginStart(dp(activity, 8));
        readinessHeader.addView(readinessActionBtn, actionLp);
        addWithTopMargin(activity, readinessCard, readinessHeader, 0);

        final TextView readinessDetail = makeText(dialogs, "", 12.5f, false, dialogs.palette().muted());
        addWithTopMargin(activity, readinessCard, readinessDetail, 4);
        addWithTopMargin(activity, container, readinessCard, 0);

        // 2. Master Switch Card
        LinearLayout toggleCard = buildSurfaceCard(activity, dialogs);
        LinearLayout toggleHeader = horizontalRow(dialogs);
        LinearLayout toggleTitles = new LinearLayout(dialogs.context());
        toggleTitles.setOrientation(LinearLayout.VERTICAL);
        TextView masterTitle = makeText(dialogs, "揣兜熄屏音量下键盲操", 15f, true, dialogs.palette().ink());
        TextView masterSub = makeText(dialogs, "手机熄屏揣兜走到车旁时，盲按实体「音量－」键控车", 12.5f, false, dialogs.palette().muted());
        addWithTopMargin(activity, toggleTitles, masterTitle, 0);
        addWithTopMargin(activity, toggleTitles, masterSub, 2);
        toggleHeader.addView(toggleTitles, new LinearLayout.LayoutParams(0, -2, 1f));

        final Switch masterSwitch = new Switch(dialogs.context());
        masterSwitch.setContentDescription("揣兜熄屏音量下键盲操");
        masterSwitch.setShowText(false);
        masterSwitch.setSplitTrack(false);
        masterSwitch.setMinimumHeight(dp(activity, 48));
        masterSwitch.setSwitchMinWidth(dp(activity, 46));
        masterSwitch.setThumbTextPadding(0);
        float density = activity.getResources().getDisplayMetrics().density;
        masterSwitch.setThumbDrawable(SuperSwitchDrawables.thumb(density));
        masterSwitch.setThumbTintList(null);
        int unchecked = dialogs.isDay() ? MiuixUiPrimitives.LIGHT_SWITCH_OFF : MiuixUiPrimitives.DARK_SWITCH_OFF;
        masterSwitch.setTrackDrawable(SuperSwitchDrawables.track(dialogs.palette().accent(), unchecked, density));
        masterSwitch.setTrackTintList(null);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(-2, -2);
        swLp.setMarginStart(dp(activity, 10));
        toggleHeader.addView(masterSwitch, swLp);
        addWithTopMargin(activity, toggleCard, toggleHeader, 0);
        addWithTopMargin(activity, container, toggleCard, 10);

        // 3. Visual Gesture -> Vehicle Action Mapping Card
        TextView gestureHeading = makeText(dialogs, "按键手势与动作映射", 13.5f, true, dialogs.palette().ink());
        gestureHeading.setAccessibilityHeading(true);
        addWithTopMargin(activity, container, gestureHeading, 14);

        final LinearLayout gestureCard = buildSurfaceCard(activity, dialogs);

        // 3a. Double-press row (fixed primary action)
        LinearLayout doubleRow = horizontalRow(dialogs);
        LinearLayout doubleLeft = new LinearLayout(dialogs.context());
        doubleLeft.setOrientation(LinearLayout.VERTICAL);
        doubleLeft.addView(makeText(dialogs, "连按 2 下「音量－」", 14.5f, true, dialogs.palette().ink()));
        addWithTopMargin(activity, doubleLeft,
                makeText(dialogs, "0.4 秒内快速双击 · 短震 2 下回执", 12f, false, dialogs.palette().muted()), 2);
        doubleRow.addView(doubleLeft, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView unlockChip = makeStaticValueBadge(activity, dialogs, "解锁车辆");
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-2, -2);
        chipLp.setMarginStart(dp(activity, 8));
        doubleRow.addView(unlockChip, chipLp);
        addWithTopMargin(activity, gestureCard, doubleRow, 0);

        // Subtle divider between double-press and triple-press
        View divider = new View(dialogs.context());
        divider.setBackgroundColor(day ? 0x140F172A : 0x1FFFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(activity, 1)));
        divLp.topMargin = dp(activity, 11);
        divLp.bottomMargin = dp(activity, 10);
        gestureCard.addView(divider, divLp);

        // 3b. Triple-press row (3-way segmented pills visible at a glance!)
        LinearLayout tripleHeader = horizontalRow(dialogs);
        tripleHeader.addView(makeText(dialogs, "连按 3 下「音量－」", 14.5f, true, dialogs.palette().ink()),
                new LinearLayout.LayoutParams(0, -2, 1f));
        tripleHeader.addView(makeText(dialogs, "短震 3 下回执", 12f, false, dialogs.palette().muted()));
        addWithTopMargin(activity, gestureCard, tripleHeader, 0);

        LinearLayout pillRow = horizontalRow(dialogs);
        final ShizukuVolumeKeyController.TripleAction[] actions = ShizukuVolumeKeyController.TripleAction.values();
        final Button[] actionPills = new Button[actions.length];
        for (int i = 0; i < actions.length; i++) {
            final ShizukuVolumeKeyController.TripleAction candidate = actions[i];
            Button pill = makeSegmentedPill(activity, dialogs, candidate.shortPillLabel);
            actionPills[i] = pill;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.setMarginStart(dp(activity, 6));
            pillRow.addView(pill, lp);
        }
        addWithTopMargin(activity, gestureCard, pillRow, 8);

        final TextView trunkCapabilityHint = makeText(dialogs,
                "提示：当前车辆小组件暂未识别到后备箱按钮，建议选择「闭锁车辆」或「停用三击」。",
                12f, false, day ? WARN_AMBER_DAY : WARN_AMBER_DARK);
        trunkCapabilityHint.setVisibility(View.GONE);
        addWithTopMargin(activity, gestureCard, trunkCapabilityHint, 6);
        addWithTopMargin(activity, container, gestureCard, 6);

        // 4. Concise 3-bullet Safety Fence Summary Card
        if (showSafetyCard) {
            TextView safetyHeading = makeText(dialogs, "生效时机与防误触保护", 13.5f, true, dialogs.palette().ink());
            safetyHeading.setAccessibilityHeading(true);
            addWithTopMargin(activity, container, safetyHeading, 14);

            LinearLayout safetyCard = buildSurfaceCard(activity, dialogs);
            addWithTopMargin(activity, safetyCard, makeText(dialogs,
                    "· 近场围栏：仅在手机熄屏且探测到爱车近场信号时激活，离车自动休眠零耗电",
                    12.5f, false, dialogs.palette().muted()), 0);
            addWithTopMargin(activity, safetyCard, makeText(dialogs,
                    "· 场景避让：播放音乐、通话、充电、车内连音响或洗车暂停时自动跳过",
                    12.5f, false, dialogs.palette().muted()), 5);
            addWithTopMargin(activity, safetyCard, makeText(dialogs,
                    "· 挤压保护：连按 4 下及以上自动取消，且绝不触碰电源键与紧急呼叫",
                    12.5f, false, dialogs.palette().muted()), 5);
            addWithTopMargin(activity, container, safetyCard, 6);
        }

        final boolean[] syncingUi = new boolean[]{false};
        final Runnable renderState = new Runnable() {
            @Override
            public void run() {
                syncingUi[0] = true;
                try {
                    boolean binderAlive = ShizukuVolumeKeyController.isShizukuBinderAlive();
                    boolean granted = ShizukuVolumeKeyController.isShizukuReady();
                    boolean monitoring = isProximityMonitoringActive(app);
                    boolean armed = app.isArmed();
                    boolean enabledPref = ShizukuVolumeKeyController.isEnabled(app);
                    boolean effectiveOn = granted && enabledPref;

                    ShizukuVolumeKeyController.ReadinessState readiness =
                            ShizukuVolumeKeyController.resolveReadinessState(binderAlive, granted, armed, monitoring);
                    boolean allGreen = readiness == ShizukuVolumeKeyController.ReadinessState.READY;
                    int badgeColor = allGreen
                            ? (day ? READY_OK_DAY : READY_OK_DARK)
                            : (day ? WARN_AMBER_DAY : WARN_AMBER_DARK);
                    readinessBadge.setText("● " + readiness.badgeTitle);
                    readinessBadge.setTextColor(badgeColor);
                    readinessDetail.setText(readiness.detailText);

                    if (!readiness.actionLabel.isEmpty()) {
                        readinessActionBtn.setText(readiness.actionLabel);
                        readinessActionBtn.setVisibility(View.VISIBLE);
                    } else if (!granted && openShizukuSettings != null) {
                        readinessActionBtn.setText("Shizuku 增强");
                        readinessActionBtn.setVisibility(View.VISIBLE);
                    } else {
                        readinessActionBtn.setVisibility(View.GONE);
                    }

                    masterSwitch.setChecked(effectiveOn);
                    gestureCard.setAlpha(effectiveOn ? 1.0f : 0.6f);

                    ShizukuVolumeKeyController.TripleAction selectedTriple =
                            ShizukuVolumeKeyController.getTripleAction(app);
                    for (int i = 0; i < actions.length; i++) {
                        boolean sel = actions[i] == selectedTriple;
                        styleSegmentedPill(activity, dialogs, actionPills[i], actions[i].shortPillLabel, sel);
                        actionPills[i].setEnabled(effectiveOn);
                    }

                    boolean missingTrunk = effectiveOn
                            && selectedTriple == ShizukuVolumeKeyController.TripleAction.TRUNK
                            && !hasMappedTrunkControl(app);
                    trunkCapabilityHint.setVisibility(missingTrunk ? View.VISIBLE : View.GONE);
                } finally {
                    syncingUi[0] = false;
                }
            }
        };

        if (refreshOut != null && refreshOut.length > 0) {
            refreshOut[0] = renderState;
        }

        final Shizuku.OnRequestPermissionResultListener permListener =
                new Shizuku.OnRequestPermissionResultListener() {
                    @Override
                    public void onRequestPermissionResult(int requestCode, final int grantResult) {
                        if (requestCode != SHIZUKU_PERM_REQ_CODE) return;
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (activity.isFinishing() || activity.isDestroyed()) return;
                                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                                    ShizukuVolumeKeyController.setEnabled(app, true);
                                    if (onChanged != null) onChanged.run();
                                    Toast.makeText(activity, "已授权 Shizuku 并启用熄屏音量键盲操", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(activity, "未授予 Shizuku 权限，暂无法开启熄屏盲操", Toast.LENGTH_SHORT).show();
                                }
                                renderState.run();
                            }
                        });
                    }
                };
        container.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                registerPermListenerSafe(permListener);
                renderState.run();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                unregisterPermListenerSafe(permListener);
            }
        });

        readinessActionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onShizukuAction != null) {
                    onShizukuAction.run();
                } else {
                    requestOrOpenShizuku(activity, openShizukuSettings);
                }
                renderState.run();
            }
        });

        masterSwitch.setOnCheckedChangeListener((btn, wantEnabled) -> {
            if (syncingUi[0]) return;
            if (wantEnabled && !ShizukuVolumeKeyController.isShizukuReady()) {
                syncingUi[0] = true;
                masterSwitch.setChecked(false);
                syncingUi[0] = false;
                requestOrOpenShizuku(activity, openShizukuSettings);
                return;
            }
            ShizukuVolumeKeyController.setEnabled(app, wantEnabled);
            renderState.run();
            if (onChanged != null) onChanged.run();
        });

        for (int i = 0; i < actions.length; i++) {
            final ShizukuVolumeKeyController.TripleAction choice = actions[i];
            actionPills[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!ShizukuVolumeKeyController.isShizukuReady() || !ShizukuVolumeKeyController.isEnabled(app)) {
                        return;
                    }
                    ShizukuVolumeKeyController.setTripleAction(app, choice);
                    renderState.run();
                    if (onChanged != null) onChanged.run();
                }
            });
        }

        renderState.run();
    }

    static boolean isProximityMonitoringActive(GarageApp app) {
        if (app == null) return false;
        GalaxyProximity key = app.loadedCarKey();
        return (key != null && key.running())
                || (app.lynkKey != null && app.lynkKey.run() != null)
                || (app.genericKey != null && app.genericKey.run() != null);
    }

    static boolean hasMappedTrunkControl(GarageApp app) {
        if (app == null || app.widgets == null) return true;
        try {
            Map<CarAction, BrandAdapter.Control> controls = app.widgets.resolve();
            if (controls == null || controls.isEmpty()) return true;
            BrandAdapter.Control trunk = controls.get(CarAction.TRUNK);
            return trunk != null && trunk.target() != null;
        } catch (Throwable ignored) {
            return true;
        }
    }

    static void requestOrOpenShizuku(Activity activity, Runnable openShizukuSettings) {
        if (activity == null) return;
        try {
            if (ShizukuVolumeKeyController.isShizukuBinderAlive()) {
                if (!Shizuku.isPreV11() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    if (Shizuku.shouldShowRequestPermissionRationale()) {
                        Toast.makeText(activity, "请在 Shizuku 应用中开启对「口袋车控」的授权", Toast.LENGTH_LONG).show();
                        openShizukuManagerOrGuide(activity, openShizukuSettings);
                        return;
                    }
                    Shizuku.requestPermission(SHIZUKU_PERM_REQ_CODE);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        openShizukuManagerOrGuide(activity, openShizukuSettings);
    }

    private static void openShizukuManagerOrGuide(Activity activity, Runnable openShizukuSettings) {
        try {
            PackageManager pm = activity.getPackageManager();
            Intent launch = pm == null ? null : pm.getLaunchIntentForPackage(SHIZUKU_MANAGER_PKG);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(launch);
                Toast.makeText(activity, "请先在 Shizuku 中启动服务并授权口袋车控", Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Throwable ignored) {
        }
        if (openShizukuSettings != null) {
            openShizukuSettings.run();
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuJump.GUIDE)));
        } catch (Throwable ignored) {
            Toast.makeText(activity, "请先安装并启动 Shizuku 后再试", Toast.LENGTH_LONG).show();
        }
    }

    private static void registerPermListenerSafe(Shizuku.OnRequestPermissionResultListener listener) {
        try {
            Shizuku.addRequestPermissionResultListener(listener);
        } catch (Throwable ignored) {
        }
    }

    private static void unregisterPermListenerSafe(Shizuku.OnRequestPermissionResultListener listener) {
        try {
            Shizuku.removeRequestPermissionResultListener(listener);
        } catch (Throwable ignored) {
        }
    }

    private static LinearLayout buildSurfaceCard(Activity activity, ThemeDialogs dialogs) {
        LinearLayout panel = new LinearLayout(dialogs.context());
        panel.setOrientation(LinearLayout.VERTICAL);
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        panel.setBackground(new SquircleDrawable(fill, stroke, dp(activity, 16), strokePx));
        int padH = dp(activity, 13);
        int padV = dp(activity, 11);
        panel.setPadding(padH, padV, padH, padV);
        return panel;
    }

    private static LinearLayout horizontalRow(ThemeDialogs dialogs) {
        LinearLayout row = new LinearLayout(dialogs.context());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static TextView makeText(ThemeDialogs dialogs, String value, float sizeSp, boolean bold, int color) {
        TextView tv = new TextView(dialogs.context());
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        tv.setGravity(Gravity.START | Gravity.TOP);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private static TextView makeStaticValueBadge(Activity activity, ThemeDialogs dialogs, String text) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        boolean glass = dialogs.isMiuixGlassBlurEnabled();
        TextView badge = new TextView(dialogs.context());
        badge.setText(text);
        badge.setTextSize(12.5f);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(dialogs.palette().accent());
        badge.setSingleLine(true);
        int fill = MiuixUiPrimitives.glassTileFill(day, true, glass);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, true);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, dp(activity, 1));
        badge.setBackground(new SquircleDrawable(fill, stroke, dp(activity, 11), strokePx));
        badge.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
        return badge;
    }

    private static Button makeCompactActionPill(Activity activity, ThemeDialogs dialogs, String text) {
        Button btn = new Button(dialogs.context());
        dialogs.styleField(btn);
        btn.setAllCaps(false);
        btn.setSingleLine(true);
        btn.setTextSize(12f);
        btn.setMinHeight(dp(activity, 32));
        btn.setMinimumHeight(dp(activity, 32));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        btn.setText(text);
        HandheldMotion.attachSpringPress(btn);
        return btn;
    }

    private static Button makeSegmentedPill(Activity activity, ThemeDialogs dialogs, String label) {
        Button btn = new Button(dialogs.context());
        btn.setAllCaps(false);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(12.5f);
        btn.setMinHeight(dp(activity, 38));
        btn.setMinimumHeight(dp(activity, 38));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(activity, 6), dp(activity, 5), dp(activity, 6), dp(activity, 5));
        btn.setStateListAnimator(null);
        btn.setElevation(0f);
        btn.setText(label);
        HandheldMotion.attachSpringPress(btn);
        return btn;
    }

    private static void styleSegmentedPill(Activity activity,
                                           ThemeDialogs dialogs,
                                           Button btn,
                                           String shortLabel,
                                           boolean selected) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        boolean glass = dialogs.isMiuixGlassBlurEnabled();
        int fill = selected
                ? MiuixUiPrimitives.glassTileFill(day, true, glass)
                : MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, selected);
        float strokePx = stroke == 0 ? 0f : (selected ? Math.max(1.5f, dp(activity, 2)) : Math.max(1f, dp(activity, 1) * 0.65f));
        btn.setBackground(new SquircleDrawable(fill, stroke, dp(activity, 12), strokePx));
        btn.setTextColor(selected ? dialogs.palette().accent() : dialogs.palette().ink());
        btn.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        btn.setText(selected ? ("✓ " + shortLabel) : shortLabel);
    }

    private static void addWithTopMargin(Activity activity, LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(activity, topDp);
        parent.addView(child, lp);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
