package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Renders the dedicated Quick Settings Tiles Seamless card: single-row compact when disabled,
 * and expanding an inline 2-column grid of official-icon chips when enabled so tapping any action
 * directly invokes the single system tile confirmation prompt without an extra intermediate dialog.
 */
final class QuickTilesSectionController {
    static final String CARD_TITLE = "快捷开关";

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;

    private Switch enableSwitch;
    private TextView subtitleView;
    private LinearLayout chipsContainer;
    private boolean syncingSwitch;
    private String lastRenderedSignature = "";

    QuickTilesSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
    }

    static String cardSubtitle(boolean enabled, int mappedActionCount) {
        return cardSubtitle(enabled, mappedActionCount, true);
    }

    static String cardSubtitle(boolean enabled, int mappedActionCount, boolean armed) {
        if (!enabled) {
            return "下拉系统控制中心点按控车";
        }
        if (mappedActionCount <= 0) {
            return "请先在座舱绑定并刷新支持的官方小组件";
        }
        if (!armed) {
            return "点按添加到控制中心 · 控车前需在座舱开启允许车控";
        }
        return "点按功能直接添加到系统控制中心";
    }

    static boolean shouldRetryTileAddWithResourceIcon(int resultCode, boolean usedBitmapIcon) {
        return usedBitmapIcon
                && resultCode != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                && resultCode != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                && resultCode != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED;
    }

    LinearLayout buildPanel() {
        LinearLayout card = ui.panel();

        LinearLayout header = ui.row();
        LinearLayout titleCol = ui.column();
        ui.add(titleCol, ui.text(CARD_TITLE, 18, PhoneUiKit.INK, true), 0);
        subtitleView = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.add(titleCol, subtitleView, 2);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));

        enableSwitch = ui.styledSwitch("启用控制中心快捷开关");
        enableSwitch.setChecked(app.quickTilesEnabled());
        header.addView(enableSwitch, new LinearLayout.LayoutParams(-2, ui.dp(48)));
        ui.add(card, header, 0);

        chipsContainer = ui.column();
        chipsContainer.setVisibility(View.GONE);
        ui.add(card, chipsContainer, 10);

        enableSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (syncingSwitch) return;
            app.setQuickTilesEnabled(checked);
            if (checked) {
                QuickTileIcons.syncActiveVehicleTileIcons(app);
                QuickTiles.syncComponentsEnabled(app);
            }
            lastRenderedSignature = "";
            refreshTilesPanel();
        });

        refreshTilesPanel();
        return card;
    }

    void refreshTilesPanel() {
        boolean enabled = app.quickTilesEnabled();
        if (enableSwitch != null && enableSwitch.isChecked() != enabled) {
            syncingSwitch = true;
            try {
                enableSwitch.setChecked(enabled);
            } finally {
                syncingSwitch = false;
            }
        }
        if (subtitleView == null || chipsContainer == null) {
            return;
        }
        if (!enabled) {
            subtitleView.setText(cardSubtitle(false, 0, false));
            chipsContainer.setVisibility(View.GONE);
            chipsContainer.removeAllViews();
            lastRenderedSignature = "disabled";
            return;
        }

        QuickTileIcons.syncActiveVehicleTileIcons(app);
        QuickTiles.syncComponentsEnabled(app);
        Map<CarAction, BrandAdapter.Control> raw = app.widgets == null
                ? Collections.<CarAction, BrandAdapter.Control>emptyMap()
                : app.widgets.resolve();
        Map<CarAction, QuickTiles.ResolvedTile> resolvedMap = QuickTiles.resolveTiles(app.brand, raw);
        List<CarAction> actions = QuickTiles.collectAddableActions(resolvedMap);
        subtitleView.setText(cardSubtitle(true, actions.size(), app.isArmed()));

        if (actions.isEmpty()) {
            chipsContainer.setVisibility(View.GONE);
            chipsContainer.removeAllViews();
            lastRenderedSignature = "enabled:empty";
            return;
        }

        boolean isDay = ui.themeStyles().isDay();
        Map<String, CarImage.Packaged> officialIcons = app.cockpitOfficialControlIcons(raw, isDay);
        String signature = buildRenderSignature(actions, resolvedMap, officialIcons, isDay);
        if (signature.equals(lastRenderedSignature)) {
            chipsContainer.setVisibility(View.VISIBLE);
            return;
        }
        lastRenderedSignature = signature;

        chipsContainer.removeAllViews();
        chipsContainer.setVisibility(View.VISIBLE);

        for (int i = 0; i < actions.size(); i += 2) {
            LinearLayout row = ui.row();
            CarAction leftAction = actions.get(i);
            View leftChip = buildActionChip(leftAction, resolvedMap.get(leftAction), raw);
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
            row.addView(leftChip, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
            rightLp.setMarginStart(ui.dp(8));
            if (i + 1 < actions.size()) {
                CarAction rightAction = actions.get(i + 1);
                View rightChip = buildActionChip(rightAction, resolvedMap.get(rightAction), raw);
                row.addView(rightChip, rightLp);
            } else {
                View spacer = new View(activity);
                spacer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(spacer, rightLp);
            }
            ui.add(chipsContainer, row, i == 0 ? 0 : 8);
        }
    }

    private View buildActionChip(
            CarAction action,
            QuickTiles.ResolvedTile resolved,
            Map<CarAction, BrandAdapter.Control> snapshotRaw) {
        BrandAdapter.Control control = resolved == null ? null : resolved.control();
        boolean ready = control != null && control.ready();
        String labelText = QuickTiles.pickerLabel(app.brand, action, control);

        LinearLayout chip = ui.row();
        chip.setMinimumHeight(ui.dp(46));
        chip.setPaddingRelative(ui.dp(12), ui.dp(8), ui.dp(11), ui.dp(8));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setContentDescription("添加" + labelText + "到控制中心");

        ImageView iconView = new ImageView(activity);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22));
        iconLp.setMarginEnd(ui.dp(9));
        chip.addView(iconView, iconLp);

        TextView titleView = ui.text(labelText, 14, ready ? PhoneUiKit.INK : PhoneUiKit.MUTED, false);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        chip.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView addBadge = ui.text("+", 16, ready ? PhoneUiKit.MINT : PhoneUiKit.MUTED, false);
        addBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        addBadge.setGravity(Gravity.CENTER);
        addBadge.setPaddingRelative(ui.dp(6), 0, 0, 0);
        addBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.addView(addBadge, new LinearLayout.LayoutParams(-2, -2));

        ui.themeStyles().bind(chip, (view, palette) -> {
            ui.applyButtonBackground(view, palette, false);
            bindOfficialOrFallbackIcon(iconView, action, resolved, snapshotRaw, palette, ready);
        });
        HandheldMotion.attachSpringPress(chip);
        chip.setOnClickListener(v -> requestAddQuickTile(action));
        return chip;
    }

    private void bindOfficialOrFallbackIcon(
            ImageView iconView,
            CarAction action,
            QuickTiles.ResolvedTile resolved,
            Map<CarAction, BrandAdapter.Control> snapshotRaw,
            ThemeStyles.Palette palette,
            boolean ready) {
        BrandAdapter.Control control = resolved == null ? null : resolved.control();
        boolean day = palette == ThemeStyles.DAY;
        Map<CarAction, BrandAdapter.Control> liveRaw = app.widgets != null ? app.widgets.resolve() : snapshotRaw;
        Map<String, CarImage.Packaged> themedIcons = app.cockpitOfficialControlIcons(liveRaw, day);
        CarImage.Packaged pkg = QuickTileIcons.selectPackagedForTile(action, resolved, themedIcons);
        Bitmap officialBmp = QuickTileIcons.decodePackagedSoftwareBitmap(pkg);
        if (officialBmp != null && officialBmp.getWidth() > 0 && officialBmp.getHeight() > 0) {
            iconView.setImageTintList(null);
            iconView.clearColorFilter();
            iconView.setAlpha(ready ? 1f : 0.65f);
            iconView.setImageBitmap(officialBmp);
            return;
        }

        int tint = PhoneUiKit.foreground(ready ? PhoneUiKit.MINT : PhoneUiKit.MUTED, palette);
        iconView.setAlpha(1f);
        Bitmap cachedSilhouette = QuickTileIcons.readCachedSilhouetteBitmap(app, action, control);
        if (cachedSilhouette != null && !cachedSilhouette.isRecycled()) {
            iconView.clearColorFilter();
            iconView.setImageBitmap(cachedSilhouette);
            iconView.setImageTintList(ColorStateList.valueOf(tint));
            return;
        }

        iconView.clearColorFilter();
        iconView.setImageResource(QuickTiles.fallbackResourceFor(app.brand, action, control));
        iconView.setImageTintList(ColorStateList.valueOf(tint));
    }

    private String buildRenderSignature(
            List<CarAction> actions,
            Map<CarAction, QuickTiles.ResolvedTile> resolvedMap,
            Map<String, CarImage.Packaged> officialIcons,
            boolean isDay) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(app.activeVehicleId()).append('|')
                .append(app.brand == null ? "" : app.brand.id).append('|')
                .append(isDay ? 'D' : 'N');
        for (CarAction action : actions) {
            QuickTiles.ResolvedTile resolved = resolvedMap.get(action);
            BrandAdapter.Control ctrl = resolved == null ? null : resolved.control();
            CarImage.Packaged pkg = QuickTileIcons.selectPackagedForTile(action, resolved, officialIcons);
            sb.append('|').append(action.id)
                    .append(':').append(QuickTiles.pickerLabel(app.brand, action, ctrl))
                    .append(':').append(ctrl != null && ctrl.ready() ? '1' : '0')
                    .append(':').append(QuickTiles.isUnlockedLockPresentation(app.brand, action, ctrl) ? 'U' : 'L')
                    .append(':').append(pkg == null ? "" : pkg.hash());
        }
        return sb.toString();
    }

    void openQuickTilesPicker() {
        if (!app.quickTilesEnabled()) {
            Toast.makeText(activity, "请先启用控制中心快捷开关", Toast.LENGTH_SHORT).show();
            return;
        }
        QuickTileIcons.syncActiveVehicleTileIcons(app);
        QuickTiles.syncComponentsEnabled(app);
        Map<CarAction, BrandAdapter.Control> raw = app.widgets == null
                ? Collections.<CarAction, BrandAdapter.Control>emptyMap()
                : app.widgets.resolve();
        Map<CarAction, QuickTiles.ResolvedTile> resolvedMap = QuickTiles.resolveTiles(app.brand, raw);
        List<CarAction> actions = QuickTiles.collectAddableActions(resolvedMap);
        if (actions.isEmpty()) {
            Toast.makeText(activity, "当前没有可添加的功能，请先绑定并刷新支持的官方小组件", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout entries = ui.column();
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.addView(entries);
        for (CarAction action : actions) {
            QuickTiles.ResolvedTile resolved = resolvedMap.get(action);
            BrandAdapter.Control control = resolved.control();
            boolean ready = control.ready();
            LinearLayout item = ui.row();
            item.setMinimumHeight(ui.dp(56));
            item.setPaddingRelative(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(6));
            ImageView icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ui.themeStyles().bind(icon, (view, palette) ->
                    bindOfficialOrFallbackIcon((ImageView) view, action, resolved, raw, palette, ready));
            item.addView(icon, new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));
            String displayName = QuickTiles.pickerLabel(app.brand, action, control);
            String label = displayName + (ready ? "" : " · " + control.blockedReason());
            TextView title = ui.text(label, 15, PhoneUiKit.INK, false);
            title.setPaddingRelative(ui.dp(14), 0, 0, 0);
            item.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            item.setFocusable(true);
            ui.add(entries, item, 0);
        }
        AlertDialog picker = dialogs.builder().setTitle("添加快捷开关").setView(scroll)
                .setNegativeButton("关闭", null).show();
        for (int i = 0; i < actions.size(); i++) {
            CarAction action = actions.get(i);
            entries.getChildAt(i).setOnClickListener(v -> {
                picker.dismiss();
                requestAddQuickTile(action);
            });
        }
    }

    private void requestAddQuickTile(CarAction action) {
        ComponentName component = QuickTiles.componentFor(activity, action);
        if (component == null || !app.quickTilesEnabled()) return;
        BrandAdapter.Control current = app.widgets == null ? null
                : QuickTiles.resolveControl(app.brand, app.widgets.resolve(), action);
        if (current == null || current.target() == null) {
            Toast.makeText(activity, "卡片映射已变化，请重新选择功能", Toast.LENGTH_SHORT).show();
            return;
        }
        QuickTiles.syncComponentsEnabled(app);
        String tileLabel = QuickTiles.pickerLabel(app.brand, action, current);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            StatusBarManager statusBar = activity.getSystemService(StatusBarManager.class);
            if (statusBar != null) {
                Icon preferredIcon = QuickTiles.displayIcon(app, action, current);
                boolean bitmapIcon = preferredIcon.getType() != Icon.TYPE_RESOURCE;
                try {
                    statusBar.requestAddTileService(
                            component,
                            tileLabel,
                            preferredIcon,
                            activity.getMainExecutor(),
                            resultCode -> {
                                if (shouldRetryTileAddWithResourceIcon(resultCode, bitmapIcon)) {
                                    Icon resIcon = Icon.createWithResource(
                                            app, QuickTiles.fallbackResourceFor(app.brand, action, current));
                                    try {
                                        statusBar.requestAddTileService(
                                                component,
                                                tileLabel,
                                                resIcon,
                                                activity.getMainExecutor(),
                                                retryCode -> handleTileAddResult(tileLabel, retryCode));
                                        return;
                                    } catch (RuntimeException ignored) {
                                        showManualTileEditGuide(tileLabel);
                                        return;
                                    }
                                }
                                handleTileAddResult(tileLabel, resultCode);
                            });
                    return;
                } catch (RuntimeException ignored) {
                }
            }
        }
        showManualTileEditGuide(tileLabel);
    }

    private void handleTileAddResult(String tileLabel, int resultCode) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
            String armedSuffix = app.isArmed() ? "" : "（控车前请在座舱开启允许车控）";
            Toast.makeText(activity, "已将「" + tileLabel + "」添加到控制中心" + armedSuffix, Toast.LENGTH_SHORT).show();
            return;
        }
        if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
            Toast.makeText(activity, "控制中心已存在「" + tileLabel + "」", Toast.LENGTH_SHORT).show();
            return;
        }
        if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
            return;
        }
        showManualTileEditGuide(tileLabel);
    }

    private void showManualTileEditGuide(String tileLabel) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String disarmHint = app.isArmed()
                ? ""
                : "\n\n提示：添加后请记得在口袋车控「座舱」页开启「允许车控」，否则点按开关会被安全拦截。";
        dialogs.builder()
                .setTitle("添加「" + tileLabel + "」")
                .setMessage("当前系统需从控制中心编辑页手动拖入：\n\n"
                        + "1. 从屏幕右上角下拉打开「系统控制中心」\n"
                        + "2. 点击「编辑」，在底部找到口袋车控的「" + tileLabel + "」添加到上方即可（已自动隐藏当前车辆未配置的其他开关，不会拖错）。"
                        + disarmHint)
                .setPositiveButton("知道了", null)
                .show();
    }
}
