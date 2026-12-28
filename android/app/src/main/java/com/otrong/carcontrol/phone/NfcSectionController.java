package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

/**
 * Renders the dedicated "NFC 碰一碰" Seamless card with a top-right master toggle, live security &
 * confirmation summary, one-tap NFC tag writer button, and external automation settings sheet entry.
 */
final class NfcSectionController {
    static final String CARD_TITLE = "NFC 碰一碰";

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Runnable openConfirmationSettings;

    private Switch enableSwitch;
    private TextView summaryView;
    private Button writeNfcButton;
    private boolean syncingSwitch;

    NfcSectionController(Activity activity,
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

    static String cardStatusSummary(boolean enabled, boolean forceConfirmAll, boolean brandReadOnly) {
        if (!enabled) {
            return brandReadOnly
                    ? "默认关闭 · 开启后可写入 NFC 贴纸碰一碰刷新车况"
                    : "默认关闭 · 开启后可写车载 NFC 贴纸或通过自动化控车";
        }
        if (brandReadOnly) {
            return "已开启 · 支持 NFC 贴纸与外部自动化触发刷新车况";
        }
        return forceConfirmAll
                ? "已开启 · 每次触发均需弹窗二次确认（144 位口令保护）"
                : "已开启 · 常规动作碰一碰直发，高风险动作默认需确认";
    }

    LinearLayout buildPanel() {
        SharedPreferences garagePrefs = app.getSharedPreferences("garage", Context.MODE_PRIVATE);
        LinearLayout card = ui.panel();

        LinearLayout header = ui.row();
        header.addView(ui.text(CARD_TITLE, 18, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        enableSwitch = ui.styledSwitch("启用外部自动化与 NFC 碰一碰");
        enableSwitch.setChecked(ExternalAutomationManager.isEnabled(garagePrefs));
        header.addView(enableSwitch, new LinearLayout.LayoutParams(-2, ui.dp(48)));
        ui.add(card, header, 0);

        summaryView = ui.text("", 13, PhoneUiKit.MUTED, false);
        ui.add(card, summaryView, 3);

        LinearLayout actionsRow = ui.row();
        writeNfcButton = ui.button("写入 NFC 标签", () ->
                ExternalAutomationManager.openWriteNfcActionPicker(
                        activity, app, garagePrefs, dialogs, ui, this::refreshSummary));
        Button automationBtn = ui.button("自动化与安全", () ->
                ExternalAutomationManager.showSettingsDialog(
                        activity, app, dialogs, ui, this::refreshSummary, openConfirmationSettings));

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
        rightLp.setMarginStart(ui.dp(8));
        actionsRow.addView(writeNfcButton, leftLp);
        actionsRow.addView(automationBtn, rightLp);
        ui.add(card, actionsRow, 10);

        enableSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (syncingSwitch) return;
            if (checked) {
                ExternalAutomationManager.ensureToken(garagePrefs);
            }
            ExternalAutomationManager.setEnabled(app, garagePrefs, checked);
            app.note("外部自动化与 NFC 接口已" + (checked ? "开启" : "关闭"),
                    ExternalAutomationManager.settingsRowSubtitle(garagePrefs), false);
            refreshSummary();
        });

        refreshSummary();
        return card;
    }

    void refreshSummary() {
        SharedPreferences garagePrefs = app.getSharedPreferences("garage", Context.MODE_PRIVATE);
        boolean enabled = ExternalAutomationManager.isEnabled(garagePrefs);
        boolean forceConfirmAll = ExternalAutomationManager.isForceConfirmAll(garagePrefs);
        boolean readOnly = app.brand != null && app.brand.readOnly();

        if (enableSwitch != null && enableSwitch.isChecked() != enabled) {
            syncingSwitch = true;
            try {
                enableSwitch.setChecked(enabled);
            } finally {
                syncingSwitch = false;
            }
        }
        if (summaryView != null) {
            summaryView.setText(cardStatusSummary(enabled, forceConfirmAll, readOnly));
        }
        if (writeNfcButton != null) {
            writeNfcButton.setActivated(enabled);
        }
    }
}
