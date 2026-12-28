package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Renders a compact, dismissible 4-step first-run activation & keep-alive health checklist card
 * at the top of the Home screen so new car owners can complete brand selection, widget binding,
 * OEM background survival, and optional wearable/voice link setup (or one-tap pure-phone mode)
 * without getting lost. Automatically hides once all 4 steps are complete (unless manually re-opened).
 */
final class OnboardingChecklistController {
    static final String KEY_ONBOARDING_DISMISSED = "onboardingChecklist.dismissed.v1";
    static final String KEY_ONBOARDING_PHONE_STANDALONE = "onboardingChecklist.phoneStandalone.v1";
    static final String STANDALONE_PHONE_ACTION_TEXT = "没有手表 / 手环？点此标记仅用手机独立控车 ›";
    static final String STANDALONE_PHONE_READY_SUBTITLE =
            "已启用纯手机独立模式（座舱 / 下拉磁贴 / NFC / 账本已就绪，后续可随时添配穿戴）";

    record ChecklistState(
            boolean step1BrandDone,
            String step1Subtitle,
            boolean step2WidgetControlDone,
            String step2Subtitle,
            boolean step3KeepAliveDone,
            String step3Subtitle,
            boolean step4ChannelDone,
            String step4Subtitle,
            int completedCount,
            boolean visible) {

        ChecklistState withStandalonePhoneConfirmed(boolean standalonePhoneConfirmed,
                                                    boolean dismissed,
                                                    boolean forceShown) {
            if (!standalonePhoneConfirmed || step4ChannelDone) {
                return this;
            }
            int updatedCount = (step1BrandDone ? 1 : 0)
                    + (step2WidgetControlDone ? 1 : 0)
                    + (step3KeepAliveDone ? 1 : 0)
                    + 1;
            boolean show = shouldDisplayCard(forceShown, dismissed, updatedCount);
            return new ChecklistState(
                    step1BrandDone,
                    step1Subtitle,
                    step2WidgetControlDone,
                    step2Subtitle,
                    step3KeepAliveDone,
                    step3Subtitle,
                    true,
                    STANDALONE_PHONE_READY_SUBTITLE,
                    updatedCount,
                    show);
        }
    }

    interface Actions {
        void chooseBrand();
        void completeWidgetOrControlStep();
        void openKeepAliveGuide();
        void scrollToWearableOrVoice();
        default void openVideoTutorials() {}
    }

    private final PhoneUiKit ui;
    private final SharedPreferences prefs;
    private final Actions actions;

    private boolean forceShownThisSession;
    private Boolean userExpandedOverride;
    private ChecklistState lastRawState;
    private LinearLayout cardView;
    private LinearLayout stepsContainer;
    private TextView headerTitle;
    private TextView toggleExpandAction;
    private TextView dismissAction;
    private TextView standalonePhoneLink;
    private final TextView[] stepBadges = new TextView[4];
    private final TextView[] stepTitles = new TextView[4];
    private final TextView[] stepSubtitles = new TextView[4];

    OnboardingChecklistController(PhoneUiKit ui, SharedPreferences prefs, Actions actions) {
        this.ui = ui;
        this.prefs = prefs;
        this.actions = actions;
    }

    static ChecklistState evaluate(boolean needsBrandSelection,
                                   String brandName,
                                   boolean readOnlyBrand,
                                   boolean hasWidgetBound,
                                   boolean widgetNeedsConfig,
                                   boolean isArmed,
                                   boolean batteryExempt,
                                   VendorKeepAlive.RomFamily rom,
                                   boolean vendorKeepAliveConfirmed,
                                   boolean wearActiveOrInstalled,
                                   boolean voiceReady,
                                   boolean keyActive,
                                   boolean dismissed,
                                   boolean forceShown) {
        return evaluate(
                needsBrandSelection,
                brandName,
                readOnlyBrand,
                hasWidgetBound,
                widgetNeedsConfig,
                isArmed,
                batteryExempt,
                rom,
                vendorKeepAliveConfirmed,
                wearActiveOrInstalled,
                voiceReady,
                keyActive,
                false,
                dismissed,
                forceShown);
    }

    static ChecklistState evaluate(boolean needsBrandSelection,
                                   String brandName,
                                   boolean readOnlyBrand,
                                   boolean hasWidgetBound,
                                   boolean widgetNeedsConfig,
                                   boolean isArmed,
                                   boolean batteryExempt,
                                   VendorKeepAlive.RomFamily rom,
                                   boolean vendorKeepAliveConfirmed,
                                   boolean wearActiveOrInstalled,
                                   boolean voiceReady,
                                   boolean keyActive,
                                   boolean standalonePhoneConfirmed,
                                   boolean dismissed,
                                   boolean forceShown) {
        boolean s1 = !needsBrandSelection;
        String s1Sub = s1 ? "已选择：" + (brandName == null ? "" : brandName) : "点击选择你的车型品牌或下载在线适配包";

        boolean s2 = s1 && hasWidgetBound && !widgetNeedsConfig && (readOnlyBrand || isArmed);
        String s2Sub;
        if (!s1) {
            s2Sub = "请先完成第 1 步选择品牌";
        } else if (!hasWidgetBound) {
            s2Sub = "点击添加" + brandName + "官方桌面小组件";
        } else if (widgetNeedsConfig) {
            s2Sub = "点击完成官方小组件车辆配置";
        } else if (!readOnlyBrand && !isArmed) {
            s2Sub = "核对车况无误后，点击开启「允许车控」";
        } else {
            s2Sub = readOnlyBrand ? "官方车况卡片已绑定就绪" : "官方小组件已绑定且已授权车控";
        }

        VendorKeepAlive.RomFamily family = rom == null ? VendorKeepAlive.RomFamily.GENERIC : rom;
        boolean s3 = batteryExempt && (!family.requiresVendorChecklist() || vendorKeepAliveConfirmed);
        String s3Sub;
        if (!batteryExempt) {
            s3Sub = "点击将省电策略设为「无限制」，防锁屏断连";
        } else if (family.requiresVendorChecklist() && !vendorKeepAliveConfirmed) {
            s3Sub = "电池已豁免 · 点击核对" + VendorKeepAlive.vendorDisplayName(family) + "自启动保活";
        } else {
            s3Sub = "省电无限制与后台保活已核对";
        }

        boolean hasExternalChannel = wearActiveOrInstalled || voiceReady || keyActive;
        boolean s4 = hasExternalChannel || standalonePhoneConfirmed;
        String s4Sub;
        if (hasExternalChannel) {
            s4Sub = "已启用穿戴通信、语音直控或无感钥匙";
        } else if (standalonePhoneConfirmed) {
            s4Sub = STANDALONE_PHONE_READY_SUBTITLE;
        } else {
            s4Sub = "前往「" + WearableCardModel.FIRST_CONNECT_GUIDE_PATH + "」配对 · 支持小米手环 8 Pro–11、REDMI Watch 5–6、小米 / 华为 / vivo / 华米表及米家语音";
        }

        int completed = (s1 ? 1 : 0) + (s2 ? 1 : 0) + (s3 ? 1 : 0) + (s4 ? 1 : 0);
        boolean show = shouldDisplayCard(forceShown, dismissed, completed);
        return new ChecklistState(s1, s1Sub, s2, s2Sub, s3, s3Sub, s4, s4Sub, completed, show);
    }

    static boolean shouldDisplayCard(boolean forceShown, boolean dismissed, int completedCount) {
        if (forceShown) return true;
        if (dismissed) return false;
        return completedCount < 4;
    }

    static boolean shouldAutoCollapseSteps(
            boolean step1BrandDone,
            boolean step2WidgetControlDone,
            boolean forceShown,
            Boolean userExpandedOverride) {
        if (forceShown) return false;
        if (userExpandedOverride != null) return !userExpandedOverride.booleanValue();
        return step1BrandDone && step2WidgetControlDone;
    }

    LinearLayout buildCard() {
        cardView = ui.panel();
        LinearLayout header = ui.row();
        headerTitle = ui.text("新手快速激活 · 0/4", 15, PhoneUiKit.INK, true);
        headerTitle.setOnClickListener(view -> toggleStepsExpanded());
        header.addView(headerTitle, new LinearLayout.LayoutParams(0, -2, 1));
        toggleExpandAction = ui.text("展开", 13, PhoneUiKit.MINT, true);
        toggleExpandAction.setPadding(ui.dp(8), ui.dp(6), ui.dp(6), ui.dp(6));
        toggleExpandAction.setOnClickListener(view -> toggleStepsExpanded());
        header.addView(toggleExpandAction);
        dismissAction = ui.text("收起", 13, PhoneUiKit.MUTED, false);
        dismissAction.setPadding(ui.dp(8), ui.dp(6), ui.dp(4), ui.dp(6));
        dismissAction.setOnClickListener(view -> dismiss());
        header.addView(dismissAction);
        ui.add(cardView, header, 0);

        stepsContainer = ui.column();
        TextView hint = ui.text(
                "完成前 3 步即可独立使用纯手机座舱、下拉快捷磁贴、NFC 贴纸与能量账本；有手表 / 手环可继续第 4 步（设置页可重开）",
                12, PhoneUiKit.MUTED, false);
        ui.add(stepsContainer, hint, 3);

        String[] titles = {
                "1. 选择车辆品牌",
                "2. 绑定官方小组件并允许车控",
                "3. 加固后台无限制保活",
                "4. 连接穿戴或语音（可选 · 无表也能用）"
        };
        Runnable[] handlers = {
                actions::chooseBrand,
                actions::completeWidgetOrControlStep,
                actions::openKeepAliveGuide,
                actions::scrollToWearableOrVoice
        };

        for (int i = 0; i < 4; i++) {
            LinearLayout row = ui.row();
            ui.bindSurface(row, PhoneUiKit.CONTROL, 10);
            row.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setOnClickListener(v -> handlers[finalIndex(v)].run());
            row.setTag(i);

            TextView badge = ui.text(String.valueOf(i + 1), 13, PhoneUiKit.MINT, true);
            badge.setPadding(0, 0, ui.dp(10), 0);
            stepBadges[i] = badge;
            row.addView(badge);

            LinearLayout col = ui.column();
            TextView title = ui.text(titles[i], 14, PhoneUiKit.INK, true);
            TextView sub = ui.text("", 12, PhoneUiKit.MUTED, false);
            stepTitles[i] = title;
            stepSubtitles[i] = sub;
            ui.add(col, title, 0);
            ui.add(col, sub, 2);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));

            ui.add(stepsContainer, row, i == 0 ? 10 : 6);
        }

        standalonePhoneLink = ui.text(STANDALONE_PHONE_ACTION_TEXT, 12, PhoneUiKit.MINT, false);
        standalonePhoneLink.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(2));
        standalonePhoneLink.setOnClickListener(v -> markStandalonePhoneConfirmed());
        ui.add(stepsContainer, standalonePhoneLink, 6);

        TextView videoLink = ui.text(SocialFollowHub.ONBOARDING_VIDEO_LINK_TEXT, 12, PhoneUiKit.MINT, false);
        videoLink.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(2));
        videoLink.setOnClickListener(v -> actions.openVideoTutorials());
        ui.add(stepsContainer, videoLink, 2);
        ui.add(cardView, stepsContainer, 0);
        cardView.setVisibility(View.GONE);
        return cardView;
    }

    private int finalIndex(View row) {
        Object tag = row.getTag();
        return tag instanceof Integer idx ? idx : 0;
    }

    boolean isForceShown() { return forceShownThisSession; }

    private void toggleStepsExpanded() {
        if (stepsContainer == null) return;
        boolean currentlyCollapsed = stepsContainer.getVisibility() == View.GONE;
        userExpandedOverride = Boolean.valueOf(currentlyCollapsed);
        if (lastRawState != null) {
            refresh(lastRawState);
        }
    }

    void reopenFromSettings() {
        forceShownThisSession = true;
        userExpandedOverride = Boolean.TRUE;
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_ONBOARDING_DISMISSED, false).apply();
        }
    }

    void markStandalonePhoneConfirmed() {
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_ONBOARDING_PHONE_STANDALONE, true).apply();
        }
        if (lastRawState != null) {
            refresh(lastRawState);
        }
    }

    void dismiss() {
        forceShownThisSession = false;
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_ONBOARDING_DISMISSED, true).apply();
        }
        if (cardView != null) {
            cardView.setVisibility(View.GONE);
        }
    }

    void refresh(ChecklistState state) {
        if (cardView == null || state == null) return;
        lastRawState = state;
        boolean standaloneConfirmed = prefs != null
                && prefs.getBoolean(KEY_ONBOARDING_PHONE_STANDALONE, false);
        boolean dismissed = prefs != null
                && prefs.getBoolean(KEY_ONBOARDING_DISMISSED, false);
        ChecklistState effective = state.withStandalonePhoneConfirmed(
                standaloneConfirmed, dismissed, forceShownThisSession);
        if (!effective.visible()) {
            cardView.setVisibility(View.GONE);
            return;
        }
        cardView.setVisibility(View.VISIBLE);
        boolean collapsed = shouldAutoCollapseSteps(
                effective.step1BrandDone(),
                effective.step2WidgetControlDone(),
                forceShownThisSession,
                userExpandedOverride);
        headerTitle.setText(effective.completedCount() >= 4
                ? "新手激活与保活体检 · 已全部就绪 (4/4)"
                : "新手快速激活 · 已完成 " + effective.completedCount() + "/4");
        if (stepsContainer != null) {
            stepsContainer.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        }
        if (toggleExpandAction != null) {
            boolean showToggle = collapsed || (effective.step1BrandDone() && effective.step2WidgetControlDone());
            toggleExpandAction.setVisibility(showToggle ? View.VISIBLE : View.GONE);
            toggleExpandAction.setText(collapsed ? "展开" : "折叠");
        }
        dismissAction.setText(effective.completedCount() >= 4 ? "完成收起" : "收起");
        if (standalonePhoneLink != null) {
            standalonePhoneLink.setVisibility(effective.step4ChannelDone() ? View.GONE : View.VISIBLE);
        }

        boolean[] dones = {
                effective.step1BrandDone(),
                effective.step2WidgetControlDone(),
                effective.step3KeepAliveDone(),
                effective.step4ChannelDone()
        };
        String[] subs = {
                effective.step1Subtitle(),
                effective.step2Subtitle(),
                effective.step3Subtitle(),
                effective.step4Subtitle()
        };
        for (int i = 0; i < 4; i++) {
            stepBadges[i].setText(dones[i] ? "✓" : "○");
            stepSubtitles[i].setText(subs[i]);
        }
    }
}
