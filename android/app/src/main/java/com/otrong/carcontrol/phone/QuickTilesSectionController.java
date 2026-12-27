package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.os.Build;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Renders the Quick Settings Tiles home card and drives system tile picker/addition flows.
 */
final class QuickTilesSectionController {
    static final String CARD_TITLE = "快捷开关与 NFC";

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Runnable openConfirmationSettings;
    private Runnable refreshAutomationSubtitle;

    QuickTilesSectionController(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui) {
        this(activity, app, dialogs, ui, null);
    }

    QuickTilesSectionController(Activity activity,
                                GarageApp app,
                                ThemeDialogs dialogs,
                                PhoneUiKit ui,
                                Runnable openConfirmationSettings) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.openConfirmationSettings = openConfirmationSettings;
    }

    LinearLayout buildPanel() {
        LinearLayout card = ui.panel();
        LinearLayout header = ui.row();
        header.addView(ui.text(CARD_TITLE, 18, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        Switch option = ui.styledSwitch("启用控制中心快捷开关");
        option.setChecked(app.quickTilesEnabled());
        header.addView(option, new LinearLayout.LayoutParams(-2, ui.dp(48)));
        ui.add(card, header, 0);
        ui.add(card, ui.text("下拉控制中心点按控车，或写入车载 NFC 碰一碰标签。", 13, PhoneUiKit.MUTED, false), 2);
        LinearLayout picker = ui.column();
        ui.addSettingsRow(picker, "添加快捷开关", "选择要放入系统控制中心的功能", this::openQuickTilesPicker);
        ui.add(card, picker, 0);
        picker.setVisibility(option.isChecked() ? View.VISIBLE : View.GONE);
        option.setOnCheckedChangeListener((view, checked) -> {
            app.setQuickTilesEnabled(checked);
            picker.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
        android.content.SharedPreferences garagePrefs =
                app.getSharedPreferences("garage", android.content.Context.MODE_PRIVATE);
        TextView[] automationRowRef = new TextView[1];
        refreshAutomationSubtitle = () -> {
            if (automationRowRef[0] != null) {
                automationRowRef[0].setText(ExternalAutomationManager.settingsRowSubtitle(garagePrefs));
            }
        };
        automationRowRef[0] = ui.addSettingsRow(
                card,
                "NFC 碰一碰与外部自动化",
                ExternalAutomationManager.settingsRowSubtitle(garagePrefs),
                () -> ExternalAutomationManager.showSettingsDialog(
                        activity, app, dialogs, ui, refreshAutomationSubtitle, openConfirmationSettings));
        return card;
    }

    void refreshSummary() {
        if (refreshAutomationSubtitle != null) {
            refreshAutomationSubtitle.run();
        }
    }

    void openQuickTilesPicker() {
        if (!app.quickTilesEnabled()) {
            Toast.makeText(activity, "请先启用控制中心快捷开关", Toast.LENGTH_SHORT).show();
            return;
        }
        Map<CarAction, BrandAdapter.Control> resolved = app.widgets == null
                ? Map.of() : QuickTiles.resolveControls(app.brand, app.widgets.resolve());
        List<CarAction> actions = new ArrayList<>();
        for (CarAction action : QuickTiles.supportedActions()) {
            BrandAdapter.Control mapped = resolved.get(action);
            if (mapped != null && mapped.target() != null) actions.add(action);
        }
        if (actions.isEmpty()) {
            Toast.makeText(activity, "当前没有可添加的功能，请先绑定并刷新支持的官方小组件", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout entries = ui.column();
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.addView(entries);
        for (CarAction action : actions) {
            BrandAdapter.Control control = resolved.get(action);
            LinearLayout item = ui.row();
            item.setMinimumHeight(ui.dp(56));
            item.setPaddingRelative(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(6));
            ImageView icon = new ImageView(activity);
            icon.setImageIcon(QuickTiles.displayIcon(app, action, control));
            ui.themeStyles().bind(icon, (view, palette) ->
                    ((ImageView) view).setColorFilter(PhoneUiKit.foreground(PhoneUiKit.MINT, palette)));
            item.addView(icon, new LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)));
            String displayName = QuickTiles.pickerLabel(app.brand, action, control);
            String label = displayName + (control.ready() ? "" : " · " + control.blockedReason());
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
        var current = app.widgets == null ? null
                : QuickTiles.resolveControl(app.brand, app.widgets.resolve(), action);
        if (current == null || current.target() == null) {
            Toast.makeText(activity, "卡片映射已变化，请重新选择功能", Toast.LENGTH_SHORT).show();
            return;
        }
        String tileLabel = QuickTiles.pickerLabel(app.brand, action, current);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            StatusBarManager statusBar = activity.getSystemService(StatusBarManager.class);
            if (statusBar != null) {
                try {
                    statusBar.requestAddTileService(
                            component,
                            tileLabel,
                            QuickTiles.displayIcon(app, action, current),
                            activity.getMainExecutor(),
                            resultCode -> {
                                String message = switch (resultCode) {
                                    case StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                            "已将「" + tileLabel + "」添加到控制中心";
                                    case StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                            "控制中心已存在「" + tileLabel + "」";
                                    default -> "请下拉控制中心点「编辑」添加「" + tileLabel + "」";
                                };
                                Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
                            });
                    return;
                } catch (RuntimeException ignored) {
                }
            }
        }
        dialogs.builder().setTitle("添加「" + action.label + "」")
                .setMessage("请下拉系统控制中心，点击「编辑」后将「" + action.label + "」拖入快捷开关栏。")
                .setPositiveButton("知道了", null)
                .show();
    }
}
