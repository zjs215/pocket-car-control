package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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
import java.util.function.Consumer;
import java.util.function.Supplier;

import rikka.shizuku.Shizuku;

/**
 * MIUIX / HyperOS progressive-disclosure configuration for Shizuku 2.0 (F6)
 * pocket screen-off physical volume-down blind car control:
 * <ul>
 *   <li>Single-line master switch row + tappable {@code ⓘ} badge (rules live inside the info popup,
 *       never sprawled as multi-paragraph grey cards).</li>
 *   <li>Compact single-line semantic dot status capsule (shown only when active or in standalone sheet).</li>
 *   <li>Gesture mapping block folded ({@code View.GONE}) until the master switch is enabled.</li>
 * </ul>
 */
final class ShizukuVolumeKeySettingsDialog {
    private static final String SHIZUKU_MANAGER_PKG = "moe.shizuku.privileged.api";
    private static final int SHIZUKU_PERM_REQ_CODE = 6961;
    private static final int READY_OK_DARK = 0xFF34D399;
    private static final int READY_OK_DAY = 0xFF16A34A;
    private static final int WARN_AMBER_DARK = 0xFFFBBF24;
    private static final int WARN_AMBER_DAY = 0xFFD97706;

    static final String FENCE_INFO_TITLE = "揣兜熄屏音量下键盲操";
    static final String FENCE_INFO_BODY =
            "· 手势回执：0.4 秒内连按 2 下「音量－」短震 2 下执行双击动作；连按 3 下短震 3 下执行三击动作。\n"
                    + "· 近场围栏：仅在手机熄屏且探测到爱车近场信号时激活，离车自动休眠零耗电。\n"
                    + "· 场景避让：播放音乐、通话、插线充电、车内连音响或洗车暂停时自动跳过。\n"
                    + "· 挤压保护：连按 4 下及以上自动取消，且绝不拦截电源键与紧急呼叫。";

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
        root.setPadding(padH, dp(activity, 6), padH, dp(activity, 14));

        final Runnable[] refreshUiRef = new Runnable[1];
        populateInteractiveBody(activity, app, dialogs, root, false, onChanged, openShizukuSettings,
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
     * Builds the progressive-disclosure gesture controls into {@code container}.
     *
     * @param inlineEmbedded {@code true} when mounted directly inside an existing settings card
     *                       (e.g. {@link GalaxyUnlockProfileDialogs#showPreferences}), folding away
     *                       both the status capsule and gesture options when the switch is OFF.
     */
    static void populateInteractiveBody(final Activity activity,
                                        final GarageApp app,
                                        final ThemeDialogs dialogs,
                                        final LinearLayout container,
                                        final boolean inlineEmbedded,
                                        final Runnable onChanged,
                                        final Runnable openShizukuSettings,
                                        final Runnable onShizukuAction,
                                        final Runnable[] refreshOut) {
        final boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());

        // 1. Compact Master Switch Row with progressive-disclosure ⓘ info badge
        LinearLayout masterCard = inlineEmbedded ? new LinearLayout(dialogs.context()) : buildSurfaceCard(activity, dialogs);
        masterCard.setOrientation(LinearLayout.VERTICAL);

        LinearLayout toggleHeader = horizontalRow(dialogs);
        toggleHeader.setMinimumHeight(dp(activity, 48));
        LinearLayout toggleTitles = new LinearLayout(dialogs.context());
        toggleTitles.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleLine = horizontalRow(dialogs);
        TextView masterTitle = makeText(dialogs, "揣兜熄屏音量下键盲操", inlineEmbedded ? 14f : 15f, true, dialogs.palette().ink());
        titleLine.addView(masterTitle, new LinearLayout.LayoutParams(-2, -2));

        TextView infoBadge = makeMiniInfoBadge(activity, dialogs, FENCE_INFO_TITLE, new Runnable() {
            @Override
            public void run() {
                dialogs.builder()
                        .setTitle(FENCE_INFO_TITLE)
                        .setMessage(FENCE_INFO_BODY)
                        .setPositiveButton("知道了", null)
                        .show();
            }
        });
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(-2, -2);
        infoLp.setMarginStart(dp(activity, 5));
        titleLine.addView(infoBadge, infoLp);
        addWithTopMargin(activity, toggleTitles, titleLine, 0);

        TextView masterSub = makeText(dialogs, "近场熄屏按音量下键盲操，离车自动休眠", 12f, false, dialogs.palette().muted());
        masterSub.setSingleLine(true);
        masterSub.setEllipsize(TextUtils.TruncateAt.END);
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
        addWithTopMargin(activity, masterCard, toggleHeader, 0);

        // 2. Single-line Semantic Status Capsule Strip (folded when embedded & OFF)
        final LinearLayout statusStrip = horizontalRow(dialogs);
        statusStrip.setPadding(dp(activity, 11), dp(activity, 8), dp(activity, 9), dp(activity, 8));
        final View statusDot = new View(dialogs.context());
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(activity, 7), dp(activity, 7));
        dotLp.setMarginEnd(dp(activity, 8));
        statusStrip.addView(statusDot, dotLp);

        final TextView statusSummary = makeText(dialogs, "", 12f, false, dialogs.palette().ink());
        statusSummary.setSingleLine(true);
        statusSummary.setEllipsize(TextUtils.TruncateAt.END);
        statusStrip.addView(statusSummary, new LinearLayout.LayoutParams(0, -2, 1f));

        final Button readinessActionBtn = makeCompactActionPill(activity, dialogs, "");
        LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(-2, -2);
        actionLp.setMarginStart(dp(activity, 8));
        statusStrip.addView(readinessActionBtn, actionLp);
        addWithTopMargin(activity, masterCard, statusStrip, 6);

        // 3. Progressive-Disclosure Symmetric Gesture Mapping Box (strictly View.GONE when switch is OFF!)
        final LinearLayout gestureBox = inlineEmbedded
                ? buildInnerControlBox(activity, dialogs)
                : buildSurfaceCard(activity, dialogs);

        final TextView doubleActionChip = makeActionValueChip(activity, dialogs);
        final LinearLayout doubleRow = buildGestureMappingRow(
                activity, dialogs, "连按 2 下「音量－」", doubleActionChip);
        addWithTopMargin(activity, gestureBox, doubleRow, 0);

        View divider = new View(dialogs.context());
        divider.setBackgroundColor(day ? 0x120F172A : 0x1CFFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(activity, 1)));
        divLp.topMargin = dp(activity, 3);
        divLp.bottomMargin = dp(activity, 3);
        gestureBox.addView(divider, divLp);

        final TextView tripleActionChip = makeActionValueChip(activity, dialogs);
        final LinearLayout tripleRow = buildGestureMappingRow(
                activity, dialogs, "连按 3 下「音量－」", tripleActionChip);
        addWithTopMargin(activity, gestureBox, tripleRow, 0);

        final TextView gestureCapabilityHint = makeText(dialogs,
                "",
                11.5f, false, day ? WARN_AMBER_DAY : WARN_AMBER_DARK);
        gestureCapabilityHint.setVisibility(View.GONE);
        addWithTopMargin(activity, gestureBox, gestureCapabilityHint, 6);

        addWithTopMargin(activity, container, masterCard, 0);
        addWithTopMargin(activity, container, gestureBox, 8);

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

                    boolean showStrip = !inlineEmbedded || enabledPref || effectiveOn;
                    statusStrip.setVisibility(showStrip ? View.VISIBLE : View.GONE);
                    if (showStrip) {
                        styleStatusStrip(activity, day, statusStrip, statusDot, allGreen);
                        statusSummary.setText(compactStatusText(readiness, effectiveOn));
                        if (!readiness.actionLabel.isEmpty()) {
                            readinessActionBtn.setText(readiness.actionLabel + " ›");
                            readinessActionBtn.setVisibility(View.VISIBLE);
                        } else if (!granted && openShizukuSettings != null) {
                            readinessActionBtn.setText("Shizuku 增强 ›");
                            readinessActionBtn.setVisibility(View.VISIBLE);
                        } else {
                            readinessActionBtn.setVisibility(View.GONE);
                        }
                    }

                    masterSwitch.setChecked(effectiveOn);
                    gestureBox.setVisibility(effectiveOn ? View.VISIBLE : View.GONE);

                    ShizukuVolumeKeyController.BlindAction selectedDouble =
                            ShizukuVolumeKeyController.getDoubleBlindAction(app);
                    ShizukuVolumeKeyController.BlindAction selectedTriple =
                            ShizukuVolumeKeyController.getTripleBlindAction(app);
                    styleActionValueChip(activity, dialogs, doubleActionChip, selectedDouble);
                    styleActionValueChip(activity, dialogs, tripleActionChip, selectedTriple);
                    doubleRow.setEnabled(effectiveOn);
                    doubleActionChip.setEnabled(effectiveOn);
                    tripleRow.setEnabled(effectiveOn);
                    tripleActionChip.setEnabled(effectiveOn);

                    boolean usesTrunk = selectedDouble == ShizukuVolumeKeyController.BlindAction.TRUNK
                            || selectedTriple == ShizukuVolumeKeyController.BlindAction.TRUNK;
                    boolean missingTrunk = effectiveOn && usesTrunk && !hasMappedTrunkControl(app);
                    boolean bothDisabled = effectiveOn
                            && selectedDouble == ShizukuVolumeKeyController.BlindAction.NONE
                            && selectedTriple == ShizukuVolumeKeyController.BlindAction.NONE;
                    if (missingTrunk) {
                        gestureCapabilityHint.setText("当前小组件未识别到后备箱按钮，建议改选「解锁车辆」或「闭锁车辆」");
                        gestureCapabilityHint.setVisibility(View.VISIBLE);
                    } else if (bothDisabled) {
                        gestureCapabilityHint.setText("双击与三击均已停用，熄屏按音量下键暂不触发控车");
                        gestureCapabilityHint.setVisibility(View.VISIBLE);
                    } else {
                        gestureCapabilityHint.setVisibility(View.GONE);
                    }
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

        Runnable invokeReadinessAction = new Runnable() {
            @Override
            public void run() {
                if (onShizukuAction != null) {
                    onShizukuAction.run();
                } else {
                    requestOrOpenShizuku(activity, openShizukuSettings);
                }
                renderState.run();
            }
        };
        readinessActionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                invokeReadinessAction.run();
            }
        });
        statusStrip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (readinessActionBtn.getVisibility() == View.VISIBLE) {
                    invokeReadinessAction.run();
                }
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

        final Runnable openDoublePicker = new Runnable() {
            @Override
            public void run() {
                openGestureActionPicker(
                        app,
                        dialogs,
                        "连按 2 下「音量－」",
                        ShizukuVolumeKeyController.BlindAction.DOUBLE_PICKER_OPTIONS,
                        ShizukuVolumeKeyController.BlindAction.UNLOCK,
                        "停用双击",
                        new Supplier<ShizukuVolumeKeyController.BlindAction>() {
                            @Override
                            public ShizukuVolumeKeyController.BlindAction get() {
                                return ShizukuVolumeKeyController.getDoubleBlindAction(app);
                            }
                        },
                        new Consumer<ShizukuVolumeKeyController.BlindAction>() {
                            @Override
                            public void accept(ShizukuVolumeKeyController.BlindAction chosen) {
                                ShizukuVolumeKeyController.setDoubleBlindAction(app, chosen);
                                renderState.run();
                                if (onChanged != null) onChanged.run();
                            }
                        });
            }
        };
        final Runnable openTriplePicker = new Runnable() {
            @Override
            public void run() {
                openGestureActionPicker(
                        app,
                        dialogs,
                        "连按 3 下「音量－」",
                        ShizukuVolumeKeyController.BlindAction.TRIPLE_PICKER_OPTIONS,
                        ShizukuVolumeKeyController.BlindAction.LOCK,
                        "停用三击",
                        new Supplier<ShizukuVolumeKeyController.BlindAction>() {
                            @Override
                            public ShizukuVolumeKeyController.BlindAction get() {
                                return ShizukuVolumeKeyController.getTripleBlindAction(app);
                            }
                        },
                        new Consumer<ShizukuVolumeKeyController.BlindAction>() {
                            @Override
                            public void accept(ShizukuVolumeKeyController.BlindAction chosen) {
                                ShizukuVolumeKeyController.setTripleBlindAction(app, chosen);
                                renderState.run();
                                if (onChanged != null) onChanged.run();
                            }
                        });
            }
        };
        bindRowAndChipClick(doubleRow, doubleActionChip, openDoublePicker);
        bindRowAndChipClick(tripleRow, tripleActionChip, openTriplePicker);

        renderState.run();
    }

    static String compactStatusText(ShizukuVolumeKeyController.ReadinessState readiness, boolean effectiveOn) {
        if (readiness == null) return "";
        switch (readiness) {
            case SHIZUKU_NOT_RUNNING:
                return "待启动 Shizuku 服务";
            case SHIZUKU_PERMISSION_NEEDED:
                return "Shizuku 已运行 · 待授权口袋车控";
            case CONTROL_NOT_ARMED:
                return "待在首页开启「允许车控」";
            case KEY_MONITORING_OFF:
                return "Shizuku 已就绪 · 开启无感钥匙监测后生效";
            case READY:
            default:
                return effectiveOn ? "环境已就绪 · 近场熄屏自动激活" : "环境已就绪 · 打开开关即可使用";
        }
    }

    private static void styleStatusStrip(Activity activity,
                                         boolean day,
                                         LinearLayout strip,
                                         View dot,
                                         boolean ready) {
        int fill = ready
                ? (day ? 0xFFEEF9F2 : 0x2210B981)
                : (day ? 0xFFFFF4E5 : 0x33F59E0B);
        strip.setBackground(new SquircleDrawable(fill, 0, dp(activity, 13), 0f));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(ready ? (day ? READY_OK_DAY : READY_OK_DARK) : (day ? WARN_AMBER_DAY : WARN_AMBER_DARK));
        dot.setBackground(circle);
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
        int padV = dp(activity, 10);
        panel.setPadding(padH, padV, padH, padV);
        return panel;
    }

    private static LinearLayout buildInnerControlBox(Activity activity, ThemeDialogs dialogs) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        LinearLayout panel = new LinearLayout(dialogs.context());
        panel.setOrientation(LinearLayout.VERTICAL);
        int fill = day ? 0x090F172A : 0x12FFFFFF;
        panel.setBackground(new SquircleDrawable(fill, 0, dp(activity, 14), 0f));
        int padH = dp(activity, 10);
        int padV = dp(activity, 6);
        panel.setPadding(padH, padV, padH, padV);
        return panel;
    }

    private static TextView makeMiniInfoBadge(Activity activity,
                                              ThemeDialogs dialogs,
                                              String accessibilityTitle,
                                              final Runnable onClick) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        TextView badge = new TextView(dialogs.context());
        badge.setText("ⓘ");
        badge.setTextSize(12f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setGravity(Gravity.CENTER);
        badge.setTextColor(dialogs.palette().accent());
        badge.setPadding(dp(activity, 6), dp(activity, 2), dp(activity, 6), dp(activity, 2));
        badge.setContentDescription((accessibilityTitle == null ? "" : accessibilityTitle) + "详细说明");
        badge.setBackground(new SquircleDrawable(day ? 0x12256FF0 : 0x1F599CFF, 0, dp(activity, 99), 0f));
        badge.setClickable(true);
        badge.setFocusable(true);
        HandheldMotion.attachSpringPress(badge);
        badge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onClick != null) onClick.run();
            }
        });
        return badge;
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

    private static LinearLayout buildGestureMappingRow(Activity activity,
                                                       ThemeDialogs dialogs,
                                                       String gestureTitle,
                                                       TextView valueChip) {
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        LinearLayout row = horizontalRow(dialogs);
        row.setMinimumHeight(dp(activity, 42));
        row.setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 2), dp(activity, 4));
        row.setClickable(true);
        row.setFocusable(true);
        int ripple = day ? 0x180F172A : 0x24FFFFFF;
        SquircleDrawable mask = new SquircleDrawable(Color.WHITE, 0, dp(activity, 10), 0f);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, mask));
        HandheldMotion.attachSpringPress(row);

        TextView titleView = makeText(dialogs, gestureTitle, 13.5f, true, dialogs.palette().ink());
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-2, -2);
        chipLp.setMarginStart(dp(activity, 8));
        row.addView(valueChip, chipLp);
        return row;
    }

    private static TextView makeActionValueChip(Activity activity, ThemeDialogs dialogs) {
        TextView chip = new TextView(dialogs.context());
        chip.setTextSize(12.5f);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(activity, 11), dp(activity, 5), dp(activity, 10), dp(activity, 5));
        chip.setClickable(true);
        chip.setFocusable(true);
        HandheldMotion.attachSpringPress(chip);
        return chip;
    }

    private static void styleActionValueChip(Activity activity,
                                             ThemeDialogs dialogs,
                                             TextView chip,
                                             ShizukuVolumeKeyController.BlindAction action) {
        ShizukuVolumeKeyController.BlindAction safe =
                action == null ? ShizukuVolumeKeyController.BlindAction.NONE : action;
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        boolean disabled = (safe == ShizukuVolumeKeyController.BlindAction.NONE);
        int fill = disabled
                ? (day ? 0x100F172A : 0x1AFFFFFF)
                : (day ? 0x14256FF0 : 0x26599CFF);
        int textColor = disabled ? dialogs.palette().muted() : dialogs.palette().accent();
        int ripple = day ? 0x1F0F172A : 0x2EFFFFFF;
        chip.setText(safe.chipLabel());
        chip.setTextColor(textColor);
        SquircleDrawable surface = new SquircleDrawable(fill, 0, dp(activity, 99), 0f);
        SquircleDrawable mask = new SquircleDrawable(Color.WHITE, 0, dp(activity, 99), 0f);
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), surface, mask));
    }

    private static void bindRowAndChipClick(LinearLayout row, TextView chip, final Runnable action) {
        View.OnClickListener listener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) action.run();
            }
        };
        row.setOnClickListener(listener);
        chip.setOnClickListener(listener);
    }

    private static void openGestureActionPicker(final GarageApp app,
                                                final ThemeDialogs dialogs,
                                                String gestureTitle,
                                                final ShizukuVolumeKeyController.BlindAction[] options,
                                                ShizukuVolumeKeyController.BlindAction defaultAction,
                                                String disableLabel,
                                                Supplier<ShizukuVolumeKeyController.BlindAction> currentSupplier,
                                                final Consumer<ShizukuVolumeKeyController.BlindAction> onChosen) {
        if (!ShizukuVolumeKeyController.isShizukuReady() || !ShizukuVolumeKeyController.isEnabled(app)) {
            return;
        }
        ShizukuVolumeKeyController.BlindAction current = currentSupplier.get();
        String[] labels = new String[options.length];
        int selectedIndex = 0;
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i].pickerOptionLabel(defaultAction, disableLabel);
            if (options[i] == current) {
                selectedIndex = i;
            }
        }
        dialogs.builder()
                .setTitle(gestureTitle)
                .setSingleChoiceItems(labels, selectedIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which >= 0 && which < options.length && onChosen != null) {
                            onChosen.accept(options[which]);
                        }
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static Button makeCompactActionPill(Activity activity, ThemeDialogs dialogs, String text) {
        Button btn = new Button(dialogs.context());
        btn.setAllCaps(false);
        btn.setSingleLine(true);
        btn.setTextSize(11.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setMinHeight(dp(activity, 28));
        btn.setMinimumHeight(dp(activity, 28));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(activity, 9), dp(activity, 3), dp(activity, 8), dp(activity, 3));
        btn.setStateListAnimator(null);
        btn.setElevation(0f);
        boolean day = MiuixUiPrimitives.isDayPalette(dialogs.palette());
        btn.setTextColor(day ? WARN_AMBER_DAY : WARN_AMBER_DARK);
        btn.setBackground(new SquircleDrawable(day ? 0x1FD97706 : 0x2EF59E0B, 0, dp(activity, 99), 0f));
        btn.setText(text);
        HandheldMotion.attachSpringPress(btn);
        return btn;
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
