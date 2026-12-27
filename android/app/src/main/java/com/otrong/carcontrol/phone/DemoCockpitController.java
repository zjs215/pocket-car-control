package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.EnumMap;
import java.util.Map;

/**
 * Interactive Virtual Demo Cockpit UI controller for both:
 * <ul>
 *     <li>Home screen unconfigured state ({@code card == null}), allowing new users without the
 *     official OEM app/widget bound yet to preview cockpit telemetry, control interactions, and
 *     custom car/dial studio styling with zero real-car actuation.</li>
 *     <li>Standalone sandboxed preview dialog accessible anytime from Settings.</li>
 * </ul>
 */
final class DemoCockpitController {
    private final Activity activity;
    private final GarageApp app;
    private final PhoneUiKit ui;
    private final Runnable onBindRealWidget;
    private final Runnable onOpenDialStudio;
    private final Runnable onStateChanged;

    private final DemoVehicleSimulator simulator = new DemoVehicleSimulator();
    private final LinearLayout rootContainer;
    private final TextView feedbackBanner;
    private final PhoneCockpitCard demoCard;
    private final Map<DemoVehicleSimulator.Preset, Button> presetButtons =
            new EnumMap<>(DemoVehicleSimulator.Preset.class);
    private boolean inlineActive;

    DemoCockpitController(Activity activity,
                          GarageApp app,
                          PhoneUiKit ui,
                          Runnable onBindRealWidget,
                          Runnable onOpenDialStudio,
                          Runnable onStateChanged) {
        this.activity = activity;
        this.app = app;
        this.ui = ui;
        this.onBindRealWidget = onBindRealWidget;
        this.onOpenDialStudio = onOpenDialStudio;
        this.onStateChanged = onStateChanged;

        this.rootContainer = ui.column();
        this.rootContainer.setVisibility(View.GONE);
        this.feedbackBanner = ui.text("点按上方场景或座舱车控按键体验回读动画；点车图区域可体验外观与表盘定制。",
                12, PhoneUiKit.MUTED, false);
        this.feedbackBanner.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2));

        TextView safetyBadge = ui.text("虚拟演示座驾 · 纯本地沙盒（不会发送任何实车指令）", 13, PhoneUiKit.INK, true);
        safetyBadge.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        ui.themeStyles().bind(safetyBadge, (view, palette) -> {
            int bg = palette == ThemeStyles.DAY ? 0xffdff4ec : 0xff14352c;
            int fg = palette == ThemeStyles.DAY ? 0xff0d5c46 : 0xff6ee7b7;
            view.setBackground(ui.rounded(bg, 12));
            ((TextView) view).setTextColor(fg);
        });
        ui.add(rootContainer, safetyBadge, 0);

        HorizontalScrollView presetScroll = new HorizontalScrollView(activity);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = ui.row();
        for (DemoVehicleSimulator.Preset preset : DemoVehicleSimulator.Preset.values()) {
            Button chip = ui.button(preset.label, () -> {
                simulator.applyPreset(preset, System.currentTimeMillis());
                this.feedbackBanner.setText("已切换至「" + preset.label + "」模拟场景，可直接点击下方座舱按键体验");
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (!presetButtons.isEmpty()) lp.setMarginStart(ui.dp(6));
            presetRow.addView(chip, lp);
            presetButtons.put(preset, chip);
        }
        presetScroll.addView(presetRow, new HorizontalScrollView.LayoutParams(-2, -2));
        ui.add(rootContainer, presetScroll, 8);

        this.demoCard = new PhoneCockpitCard(
                activity,
                ui,
                this::triggerManualRefresh,
                () -> {
                    if (this.onOpenDialStudio != null) this.onOpenDialStudio.run();
                },
                this::render,
                tile -> {
                    String note = simulator.simulateTileTap(app.brand, tile.slotAction(), System.currentTimeMillis());
                    this.feedbackBanner.setText(note);
                    render();
                });
        ui.add(rootContainer, demoCard, 8);
        ui.add(rootContainer, this.feedbackBanner, 8);

        LinearLayout actionRow = ui.row();
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bindBtn = ui.button("去绑定真车小组件", () -> {
            boolean hasProvider = app.widgets != null && app.widgets.probe();
            if (!hasProvider) {
                Toast.makeText(activity,
                        "当前尚未检测到" + app.brand.appName + "小组件，请先安装并登录官方 App",
                        Toast.LENGTH_LONG).show();
                return;
            }
            setInlineActive(false);
            if (this.onBindRealWidget != null) this.onBindRealWidget.run();
        });
        bindBtn.setActivated(true);
        actionRow.addView(bindBtn, new LinearLayout.LayoutParams(0, -2, 1));

        Button exitBtn = ui.button("退出演示", () -> setInlineActive(false));
        LinearLayout.LayoutParams exitLp = new LinearLayout.LayoutParams(-2, -2);
        exitLp.setMarginStart(ui.dp(8));
        actionRow.addView(exitBtn, exitLp);
        ui.add(rootContainer, actionRow, 8);
    }

    View homeContainer() {
        return rootContainer;
    }

    boolean isInlineActive() {
        return inlineActive;
    }

    void setInlineActive(boolean active) {
        if (this.inlineActive == active) return;
        this.inlineActive = active;
        if (active) {
            simulator.applyPreset(DemoVehicleSimulator.Preset.PARKED_FULL, System.currentTimeMillis());
            feedbackBanner.setText("已开启虚拟演示座驾 · 点击座舱按键可即时预览状态切换");
        }
        if (onStateChanged != null) onStateChanged.run();
    }

    /**
     * Synchronizes inline home visibility and automatically yields whenever a real widget card is bound.
     *
     * @return {@code true} if the inline Demo Cockpit is currently visible on the home screen.
     */
    boolean syncHomeState(boolean hasBoundRealWidget) {
        if (hasBoundRealWidget && inlineActive) {
            inlineActive = false;
        }
        boolean show = DemoVehicleSimulator.shouldShowInlineOnHome(inlineActive, hasBoundRealWidget);
        rootContainer.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            render();
        }
        return show;
    }

    void triggerManualRefresh() {
        String note = simulator.simulateRefresh(System.currentTimeMillis());
        this.feedbackBanner.setText(note);
        render();
    }

    void render() {
        for (Map.Entry<DemoVehicleSimulator.Preset, Button> entry : presetButtons.entrySet()) {
            entry.getValue().setActivated(entry.getKey() == simulator.currentPreset());
        }
        PhoneCockpitCard.Model model = simulator.compileCockpitModel(
                app.brand,
                app.vehicleName(),
                app.wearDialSnapshot());
        demoCard.render(app, model, Map.of());
    }

    static void showPreviewDialog(Activity activity,
                                  GarageApp app,
                                  ThemeDialogs dialogs,
                                  PhoneUiKit ui,
                                  Runnable onOpenDialStudio) {
        if (activity == null || app == null || dialogs == null || ui == null) return;
        DemoVehicleSimulator dialogSim = new DemoVehicleSimulator();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(8));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView noteView = ui.text(
                "纯本地沙盒：可随时切换四类车况场景或点击车控按键测试反馈，不会影响已绑定的真车小组件或车控授权。",
                12, PhoneUiKit.MUTED, false);
        ui.add(content, noteView, 0);

        Map<DemoVehicleSimulator.Preset, Button> chips = new EnumMap<>(DemoVehicleSimulator.Preset.class);
        HorizontalScrollView chipScroll = new HorizontalScrollView(dialogs.context());
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = ui.row();

        final PhoneCockpitCard[] cardRef = new PhoneCockpitCard[1];
        Runnable renderDialogCard = () -> {
            for (Map.Entry<DemoVehicleSimulator.Preset, Button> entry : chips.entrySet()) {
                entry.getValue().setActivated(entry.getKey() == dialogSim.currentPreset());
            }
            if (cardRef[0] != null) {
                PhoneCockpitCard.Model model = dialogSim.compileCockpitModel(
                        app.brand, app.vehicleName(), app.wearDialSnapshot());
                cardRef[0].render(app, model, Map.of());
            }
        };

        for (DemoVehicleSimulator.Preset preset : DemoVehicleSimulator.Preset.values()) {
            Button chip = ui.button(preset.label, () -> {
                dialogSim.applyPreset(preset, System.currentTimeMillis());
                noteView.setText("已切换至「" + preset.label + "」模拟场景");
                renderDialogCard.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (!chips.isEmpty()) lp.setMarginStart(ui.dp(6));
            chipRow.addView(chip, lp);
            chips.put(preset, chip);
        }
        chipScroll.addView(chipRow, new HorizontalScrollView.LayoutParams(-2, -2));
        ui.add(content, chipScroll, 8);

        cardRef[0] = new PhoneCockpitCard(
                dialogs.context(),
                ui,
                () -> {
                    noteView.setText(dialogSim.simulateRefresh(System.currentTimeMillis()));
                    renderDialogCard.run();
                },
                () -> {
                    if (onOpenDialStudio != null) onOpenDialStudio.run();
                },
                renderDialogCard,
                tile -> {
                    noteView.setText(dialogSim.simulateTileTap(app.brand, tile.slotAction(), System.currentTimeMillis()));
                    renderDialogCard.run();
                });
        ui.add(content, cardRef[0], 10);
        renderDialogCard.run();

        dialogs.builder()
                .setTitle(app.brand.name + " · 虚拟演示座驾")
                .setView(scroll)
                .setPositiveButton("关闭演示", null)
                .show();
    }
}
