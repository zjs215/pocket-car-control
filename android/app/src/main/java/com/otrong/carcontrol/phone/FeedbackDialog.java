package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Native dark/light adaptive two-tab drawer ("提交反馈 · 我的反馈") for submitting user feedback,
 * sanitized runtime diagnostics, and category-aware official widget hierarchy snapshots
 * ({@code .pccsnap.json}) to the Feishu Kanban gateway at {@code feedback.otrong.com}, as well as
 * tracking ticket progress and developer replies in one place.
 */
final class FeedbackDialog {
    static final String HUB_DIALOG_TITLE = "意见反馈与工单";

    enum HubTab {
        SUBMIT,
        MY_FEEDBACK
    }

    private FeedbackDialog() {}

    static HubTab resolveInitialHubTab(int unreadCount, HubTab explicitTab) {
        if (explicitTab != null) {
            return explicitTab;
        }
        return unreadCount > 0 ? HubTab.MY_FEEDBACK : HubTab.SUBMIT;
    }

    interface Host {
        String activeBrandSnapshotJson();
        String probeSandboxSnapshotJson();
        void launchUnlistedProbeFlow(String draftSummary, String draftContact, boolean forcePicker);
        void launchActiveBrandMultiFrameFlow(String draftSummary, String draftContact);
        void exportSnapshotFile(String snapshotJson, String slugHint);

        default BrandDirectory.ExistingBrandMatch findExistingBrandForUnlisted(
                String packageName, String summaryText) {
            return null;
        }

        default void onExistingBrandRedirect(BrandDirectory.ExistingBrandMatch match, boolean openQuark) {}

        default UnlistedWidgetAdvisor.SnapshotAudit auditUnlistedSnapshot(String snapshotJson) {
            return null;
        }

        default void launchRecommendedSiblingForPackage(String packageName,
                                                        String draftSummary,
                                                        String draftContact) {}

        default boolean openTargetOfficialApp(String packageName) {
            return false;
        }
    }

    static void showHub(Activity activity,
                        GarageApp app,
                        ThemeDialogs dialogs,
                        Host host,
                        HubTab explicitInitialTab,
                        Runnable onHistoryChanged) {
        showInternal(activity, app, dialogs, host, "",
                FeedbackUploader.Category.CONTROL, "", "", false,
                explicitInitialTab, onHistoryChanged);
    }

    static void show(Activity activity,
                     GarageApp app,
                     ThemeDialogs dialogs,
                     String availableSnapshotJson,
                     FeedbackUploader.Category initialCategory,
                     String initialSummary,
                     boolean precheckSnapshot) {
        show(activity, app, dialogs, null, availableSnapshotJson,
                initialCategory, initialSummary, "", precheckSnapshot);
    }

    static void show(Activity activity,
                     GarageApp app,
                     ThemeDialogs dialogs,
                     Host host,
                     String explicitSnapshotJson,
                     FeedbackUploader.Category initialCategory,
                     String initialSummary,
                     String initialContact,
                     boolean precheckSnapshot) {
        showInternal(activity, app, dialogs, host, explicitSnapshotJson,
                initialCategory, initialSummary, initialContact, precheckSnapshot,
                HubTab.SUBMIT, null);
    }

    private static void showInternal(Activity activity,
                                     GarageApp app,
                                     ThemeDialogs dialogs,
                                     Host host,
                                     String explicitSnapshotJson,
                                     FeedbackUploader.Category initialCategory,
                                     String initialSummary,
                                     String initialContact,
                                     boolean precheckSnapshot,
                                     HubTab explicitInitialTab,
                                     Runnable onHistoryChanged) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        ThemeStyles.Palette palette = dialogs.palette();
        boolean dayMode = MiuixUiPrimitives.isDayPalette(palette);
        float density = activity.getResources().getDisplayMetrics().density;
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout root = new LinearLayout(dialogs.context());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 8));

        List<FeedbackHistoryStore.Entry> initialEntries = FeedbackHistoryStore.load(activity);
        final HubTab[] activeTab = new HubTab[]{
                resolveInitialHubTab(FeedbackHistoryStore.countUnread(initialEntries), explicitInitialTab)
        };
        final boolean[] uploading = new boolean[]{false};

        // Top two-pill segmented switcher: [提交反馈] [我的反馈 / 我的反馈 · N 未读]
        LinearLayout tabRow = makeRow(activity);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView submitTabChip = makeHubTabChip(activity, "提交反馈", density);
        TextView historyTabChip = makeHubTabChip(
                activity, FeedbackHistoryStore.tabLabel(initialEntries), density);
        LinearLayout.LayoutParams tabLp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tabLp1.setMarginEnd(dp(activity, 6));
        LinearLayout.LayoutParams tabLp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tabRow.addView(submitTabChip, tabLp1);
        tabRow.addView(historyTabChip, tabLp2);
        root.addView(tabRow);

        LinearLayout body = new LinearLayout(dialogs.context());
        body.setOrientation(LinearLayout.VERTICAL);
        addWithTopMargin(root, body, dp(activity, 12));

        LinearLayout historyPane = new LinearLayout(dialogs.context());
        historyPane.setOrientation(LinearLayout.VERTICAL);
        historyPane.setVisibility(View.GONE);
        addWithTopMargin(root, historyPane, dp(activity, 12));

        TextView intro = makeText(activity,
                "日志与组件快照均已在手机本地自动剔除车架号、车牌、手机号、蓝牙地址与车型大图。无需登录账号即可提交。",
                13f, palette.muted(), false);
        intro.setLineSpacing(dp(activity, 3), 1f);
        body.addView(intro);
        final AlertDialog[] dialogHolder = new AlertDialog[]{null};

        TextView catLabel = makeText(activity, "问题分类", 13.5f, palette.ink(), true);
        addWithTopMargin(body, catLabel, dp(activity, 12));

        final FeedbackUploader.Category[] selectedCategory = new FeedbackUploader.Category[]{
                initialCategory == null ? FeedbackUploader.Category.CONTROL : initialCategory
        };
        List<TextView> chipViews = new ArrayList<>();
        FeedbackUploader.Category[] allCats = FeedbackUploader.Category.values();

        LinearLayout row1 = makeRow(activity);
        LinearLayout row2 = makeRow(activity);
        for (int i = 0; i < allCats.length; i++) {
            FeedbackUploader.Category cat = allCats[i];
            TextView chip = makeCategoryChip(activity, cat.label);
            chipViews.add(chip);
            LinearLayout targetRow = i < 3 ? row1 : row2;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if ((i < 3 && i > 0) || (i >= 3 && i > 3)) {
                lp.setMarginStart(dp(activity, 6));
            }
            targetRow.addView(chip, lp);
        }
        View spacer = new View(dialogs.context());
        LinearLayout.LayoutParams spacerLp = new LinearLayout.LayoutParams(0, 1, 1f);
        spacerLp.setMarginStart(dp(activity, 6));
        row2.addView(spacer, spacerLp);

        refreshCategoryChips(activity, chipViews, allCats, selectedCategory[0], palette);
        addWithTopMargin(body, row1, dp(activity, 8));
        addWithTopMargin(body, row2, dp(activity, 6));

        TextView symptomHeader = makeText(activity, "常见现象（点选免打字快速归类，可多选）", 12.2f, palette.muted(), false);
        addWithTopMargin(body, symptomHeader, dp(activity, 12));
        LinearLayout symptomContainer = new LinearLayout(dialogs.context());
        symptomContainer.setOrientation(LinearLayout.VERTICAL);
        addWithTopMargin(body, symptomContainer, dp(activity, 6));

        TextView descLabel = makeText(activity, "问题描述", 13.5f, palette.ink(), true);
        addWithTopMargin(body, descLabel, dp(activity, 14));

        EditText summaryInput = new EditText(dialogs.context());
        dialogs.styleInput(summaryInput);
        summaryInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        summaryInput.setSingleLine(false);
        summaryInput.setMinLines(3);
        summaryInput.setMaxLines(6);
        summaryInput.setGravity(Gravity.TOP | Gravity.START);
        summaryInput.setHint(FeedbackUploader.summaryHintForCategory(selectedCategory[0]));
        if (initialSummary != null && !initialSummary.isEmpty()) {
            summaryInput.setText(initialSummary);
            summaryInput.setSelection(summaryInput.getText().length());
        }
        addWithTopMargin(body, summaryInput, dp(activity, 6));

        EditText contactInput = new EditText(dialogs.context());
        dialogs.styleInput(contactInput);
        contactInput.setSingleLine(true);
        contactInput.setHint("联系方式（选填：微信 / QQ / 邮箱，仅开发者可见）");
        if (initialContact != null && !initialContact.isEmpty()) {
            contactInput.setText(initialContact);
        }
        addWithTopMargin(body, contactInput, dp(activity, 10));

        LinearLayout diagRow = makeRow(activity);
        diagRow.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox attachDiagCheck = makeCheckBox(activity, "附带脱敏运行诊断包 (.txt)", true, palette);
        diagRow.addView(attachDiagCheck, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean shizukuBlackboxReady = ShizukuBleBlackboxCollector.isShizukuReady();
        final CheckBox shizukuBleCheck = shizukuBlackboxReady
                ? makeCheckBox(activity,
                        ShizukuBleBlackboxCollector.CHECKBOX_LABEL,
                        ShizukuBleBlackboxCollector.defaultCheckedForCategory(selectedCategory[0]),
                        palette)
                : null;
        final boolean[] manualShizukuBleChoice = new boolean[]{false};
        final boolean[] updatingShizukuBleProgrammatically = new boolean[]{false};

        Runnable syncShizukuBlackboxFlag = () -> {
            boolean want = attachDiagCheck.isChecked()
                    && shizukuBleCheck != null
                    && shizukuBleCheck.isChecked();
            ShizukuBleBlackboxCollector.setIncludeInExport(want);
            if (want) {
                ShizukuBleBlackboxCollector.warmCacheAsync();
            }
        };

        TextView previewDiagBtn = makeActionLink(activity, "预览", palette.accent());
        previewDiagBtn.setOnClickListener(v -> {
            syncShizukuBlackboxFlag.run();
            showDiagnosticsPreview(activity, app, dialogs);
        });
        diagRow.addView(previewDiagBtn);
        addWithTopMargin(body, diagRow, dp(activity, 10));
        if (shizukuBleCheck != null) {
            addWithTopMargin(body, shizukuBleCheck, dp(activity, 2));
            attachDiagCheck.setOnCheckedChangeListener((btn, checked) -> {
                shizukuBleCheck.setEnabled(checked);
                syncShizukuBlackboxFlag.run();
            });
            shizukuBleCheck.setOnCheckedChangeListener((btn, checked) -> {
                if (!updatingShizukuBleProgrammatically[0]) {
                    manualShizukuBleChoice[0] = true;
                }
                syncShizukuBlackboxFlag.run();
            });
            syncShizukuBlackboxFlag.run();
        } else {
            ShizukuBleBlackboxCollector.setIncludeInExport(false);
        }

        LinearLayout snapshotContainer = new LinearLayout(dialogs.context());
        snapshotContainer.setOrientation(LinearLayout.VERTICAL);
        addWithTopMargin(body, snapshotContainer, dp(activity, 6));
        addWithTopMargin(body, LegalDocuments.buildCompactPrivacyLink(activity, dialogs), dp(activity, 10));

        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = dialogs.builder()
                .setTitle(HUB_DIALOG_TITLE)
                .setView(scroll)
                .setNegativeButton(activeTab[0] == HubTab.MY_FEEDBACK ? "关闭" : "取消", null)
                .setPositiveButton(activeTab[0] == HubTab.MY_FEEDBACK ? "刷新进度" : "提交反馈", null)
                .show();
        dialogHolder[0] = dialog;
        dialog.setOnDismissListener(d -> ShizukuBleBlackboxCollector.setIncludeInExport(false));
        ThemeDialogs.bindRotaryScroll(dialog, scroll);

        final String explicitTrim = explicitSnapshotJson == null ? "" : explicitSnapshotJson.trim();
        final String activeBrandSnap = host == null ? "" : safeStr(host.activeBrandSnapshotJson());
        final String probeSandboxSnap = host == null ? "" : safeStr(host.probeSandboxSnapshotJson());
        final String activeBrandName = (app != null && !app.needsBrandSelection() && app.brand != null)
                ? app.brand.name
                : "";

        final Map<FeedbackUploader.Category, Boolean> manualSnapChoice =
                new EnumMap<>(FeedbackUploader.Category.class);
        final CheckBox[] activeSnapCheckRef = new CheckBox[]{null};
        final String[] currentResolvedSnapRef = new String[]{""};
        final UnlistedWidgetAdvisor.SnapshotAudit[] currentAuditRef =
                new UnlistedWidgetAdvisor.SnapshotAudit[]{null};
        final List<View> dynamicInteractiveViews = new ArrayList<>();
        final List<TextView> symptomChipViews = new ArrayList<>();
        final Set<String> selectedSymptoms = new LinkedHashSet<>(
                FeedbackUploader.extractSelectedSymptomTags(
                        initialSummary,
                        FeedbackUploader.symptomPresetsForCategory(selectedCategory[0])));

        Runnable renderSymptomSection = new Runnable() {
            @Override
            public void run() {
                symptomContainer.removeAllViews();
                symptomChipViews.clear();
                List<String> presets = FeedbackUploader.symptomPresetsForCategory(selectedCategory[0]);
                for (int r = 0; r < presets.size(); r += 2) {
                    LinearLayout sRow = makeRow(activity);
                    for (int c = 0; c < 2; c++) {
                        int idx = r + c;
                        if (idx >= presets.size()) {
                            View sp = new View(dialogs.context());
                            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, 1, 1f);
                            if (c > 0) spLp.setMarginStart(dp(activity, 6));
                            sRow.addView(sp, spLp);
                            continue;
                        }
                        String label = presets.get(idx);
                        boolean active = selectedSymptoms.contains(label);
                        TextView sChip = makeSymptomChip(activity, label, active, palette);
                        sChip.setOnClickListener(v -> {
                            if (selectedSymptoms.contains(label)) {
                                selectedSymptoms.remove(label);
                            } else {
                                selectedSymptoms.add(label);
                            }
                            String updated = FeedbackUploader.applySymptomTags(
                                    textOf(summaryInput), new ArrayList<>(selectedSymptoms));
                            summaryInput.setText(updated);
                            summaryInput.setSelection(summaryInput.getText().length());
                            this.run();
                        });
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        if (c > 0) lp.setMarginStart(dp(activity, 6));
                        sRow.addView(sChip, lp);
                        symptomChipViews.add(sChip);
                    }
                    addWithTopMargin(symptomContainer, sRow, r == 0 ? 0 : dp(activity, 6));
                }
            }
        };

        Runnable renderSnapshotSection = () -> {
            FeedbackUploader.Category cat = selectedCategory[0];
            if (shizukuBleCheck != null && !manualShizukuBleChoice[0]) {
                updatingShizukuBleProgrammatically[0] = true;
                shizukuBleCheck.setChecked(ShizukuBleBlackboxCollector.defaultCheckedForCategory(cat));
                updatingShizukuBleProgrammatically[0] = false;
                syncShizukuBlackboxFlag.run();
            }
            summaryInput.setHint(FeedbackUploader.summaryHintForCategory(cat));
            snapshotContainer.removeAllViews();
            dynamicInteractiveViews.clear();
            activeSnapCheckRef[0] = null;
            currentResolvedSnapRef[0] = "";
            currentAuditRef[0] = null;

            FeedbackUploader.CategorySnapshotPlan plan = FeedbackUploader.resolveCategorySnapshot(
                    cat,
                    explicitTrim,
                    precheckSnapshot,
                    activeBrandSnap,
                    probeSandboxSnap,
                    activeBrandName);

            if (cat == FeedbackUploader.Category.BRAND_ADAPT) {
                if (plan.hasSnapshot()) {
                    currentResolvedSnapRef[0] = plan.snapshotJson();
                    UnlistedWidgetAdvisor.SnapshotAudit audit = host != null
                            ? host.auditUnlistedSnapshot(plan.snapshotJson())
                            : null;
                    if (audit == null) {
                        audit = UnlistedWidgetAdvisor.auditSnapshot(
                                plan.snapshotJson(), density, null, null);
                    }
                    currentAuditRef[0] = audit;
                    final UnlistedWidgetAdvisor.SnapshotAudit resolvedAudit = audit;

                    String existingText = textOf(summaryInput);
                    if (existingText.isBlank()
                            || (!selectedSymptoms.isEmpty()
                                    && FeedbackUploader.applySymptomTags(existingText, List.of()).isBlank())) {
                        String prefill = FeedbackUploader.buildUnlistedAdaptPrefill(plan.brief(), existingText);
                        if (!prefill.isEmpty()) {
                            summaryInput.setText(prefill);
                            summaryInput.setSelection(summaryInput.getText().length());
                        }
                    }

                    BrandDirectory.ExistingBrandMatch existingMatch = host == null ? null
                            : host.findExistingBrandForUnlisted(plan.brief().packageName(), "");
                    LinearLayout card = makeInfoCard(activity, palette, true);
                    String title = existingMatch != null
                            ? "提示：「" + existingMatch.displayName() + "」已有现成适配支持"
                            : "已选未收录品牌组件：" + plan.brief().displayTargetName()
                                    + " (" + resolvedAudit.grid().gridBadge() + ")";
                    card.addView(makeText(activity, title, 13f, palette.accent(), true));

                    if (existingMatch != null) {
                        TextView guideTip = makeText(activity,
                                existingMatch.isReadyOnDevice()
                                        ? "无需提交未收录申请，直接前往品牌资源中心切换或添加即可使用。"
                                        : "无需重复申请未收录适配，可直接前往品牌中心下载，或从夸克网盘「"
                                                + BrandCatalog.QUARK_BRAND_PACK_FOLDER + "」下载 .brandpack 手动导入。",
                                12f, palette.ink(), false);
                        guideTip.setLineSpacing(dp(activity, 2), 1f);
                        addWithTopMargin(card, guideTip, dp(activity, 3));
                        LinearLayout guideLinks = makeRow(activity);
                        TextView goCenterLink = makeActionLink(activity,
                                existingMatch.isReadyOnDevice() ? "去品牌中心启用" : "去品牌中心查看/导入",
                                palette.accent());
                        goCenterLink.setPadding(0, dp(activity, 5), dp(activity, 12), dp(activity, 3));
                        goCenterLink.setOnClickListener(v -> {
                            dialog.dismiss();
                            host.onExistingBrandRedirect(existingMatch, false);
                        });
                        guideLinks.addView(goCenterLink);
                        dynamicInteractiveViews.add(goCenterLink);
                        if (!existingMatch.isReadyOnDevice()) {
                            TextView goQuarkLink = makeActionLink(activity, "去夸克网盘下载", palette.accent());
                            goQuarkLink.setPadding(0, dp(activity, 5), dp(activity, 8), dp(activity, 3));
                            goQuarkLink.setOnClickListener(v -> {
                                dialog.dismiss();
                                host.onExistingBrandRedirect(existingMatch, true);
                            });
                            guideLinks.addView(goQuarkLink);
                            dynamicInteractiveViews.add(goQuarkLink);
                        }
                        addWithTopMargin(card, guideLinks, dp(activity, 2));
                    }

                    String metaLine = buildSnapshotMetaSubtitle(plan.brief(), resolvedAudit);
                    if (!metaLine.isEmpty()) {
                        addWithTopMargin(card, makeText(activity, metaLine, 11.8f, palette.muted(), false),
                                dp(activity, 3));
                    }

                    List<UnlistedWidgetAdvisor.WireframeFrame> wireframes =
                            UnlistedWidgetAdvisor.compileWireframeFrames(plan.snapshotJson());
                    if (!wireframes.isEmpty()) {
                        SnapshotPreviewView inlinePreview =
                                new SnapshotPreviewView(dialogs.context(), palette);
                        inlinePreview.setFrame(wireframes.get(wireframes.size() - 1));
                        inlinePreview.setOnClickListener(v ->
                                SnapshotPreviewView.showVisualAndJsonPreviewDialog(
                                        activity, dialogs, plan.snapshotJson(), resolvedAudit));
                        dynamicInteractiveViews.add(inlinePreview);
                        addWithTopMargin(card, inlinePreview, dp(activity, 6));
                    }

                    int auditColor = switch (resolvedAudit.level()) {
                        case READY -> SnapshotPreviewView.passColor(dayMode);
                        case CAUTION -> SnapshotPreviewView.warnColor(dayMode);
                        case NEEDS_ATTENTION -> SnapshotPreviewView.dangerColor(dayMode);
                    };
                    String auditPrefix = switch (resolvedAudit.level()) {
                        case READY -> "✓ ";
                        case CAUTION -> "提示 · ";
                        case NEEDS_ATTENTION -> "需留意 · ";
                    };
                    TextView auditLine = makeText(activity,
                            auditPrefix + resolvedAudit.headline(), 12f, auditColor, true);
                    addWithTopMargin(card, auditLine, dp(activity, 5));

                    if (resolvedAudit.level() != UnlistedWidgetAdvisor.AuditLevel.READY
                            && !resolvedAudit.actionSuggestion().isEmpty()) {
                        TextView auditAdvice = makeText(activity,
                                resolvedAudit.actionSuggestion(), 11.5f, palette.ink(), false);
                        auditAdvice.setLineSpacing(dp(activity, 2), 1f);
                        addWithTopMargin(card, auditAdvice, dp(activity, 2));
                    }

                    if (host != null && (resolvedAudit.unloggedOrUnavailableGate() || resolvedAudit.hasBetterSibling())) {
                        LinearLayout quickFixRow = makeRow(activity);
                        quickFixRow.setGravity(Gravity.CENTER_VERTICAL);
                        if (resolvedAudit.unloggedOrUnavailableGate() && !plan.brief().packageName().isEmpty()) {
                            TextView loginBtn = makeActionLink(activity, "打开官方 App 登录", auditColor);
                            loginBtn.setPadding(0, dp(activity, 4), dp(activity, 12), dp(activity, 2));
                            loginBtn.setOnClickListener(v ->
                                     host.openTargetOfficialApp(plan.brief().packageName()));
                            quickFixRow.addView(loginBtn);
                            dynamicInteractiveViews.add(loginBtn);
                        }
                        if (resolvedAudit.hasBetterSibling() && !plan.brief().packageName().isEmpty()) {
                            TextView swapBigBtn = makeActionLink(activity, "一键换绑推荐大卡", palette.accent());
                            swapBigBtn.setPadding(0, dp(activity, 4), dp(activity, 8), dp(activity, 2));
                            swapBigBtn.setOnClickListener(v -> {
                                String draftSummary = textOf(summaryInput);
                                String draftContact = textOf(contactInput);
                                dialog.dismiss();
                                host.launchRecommendedSiblingForPackage(
                                        plan.brief().packageName(), draftSummary, draftContact);
                            });
                            quickFixRow.addView(swapBigBtn);
                            dynamicInteractiveViews.add(swapBigBtn);
                        }
                        addWithTopMargin(card, quickFixRow, dp(activity, 2));
                    }

                    boolean checked = manualSnapChoice.getOrDefault(cat, plan.defaultChecked());
                    CheckBox snapBox = makeCheckBox(activity, plan.checkboxLabel(), checked, palette);
                    snapBox.setOnCheckedChangeListener((btn, isChecked) -> manualSnapChoice.put(cat, isChecked));
                    activeSnapCheckRef[0] = snapBox;
                    dynamicInteractiveViews.add(snapBox);
                    addWithTopMargin(card, snapBox, dp(activity, 4));

                    LinearLayout actions = makeRow(activity);
                    actions.setGravity(Gravity.CENTER_VERTICAL);
                    TextView previewSnapBtn = makeActionLink(activity, "预览布局/JSON", palette.accent());
                    previewSnapBtn.setPadding(0, dp(activity, 6), dp(activity, 12), dp(activity, 4));
                    previewSnapBtn.setOnClickListener(v ->
                            SnapshotPreviewView.showVisualAndJsonPreviewDialog(
                                    activity, dialogs, plan.snapshotJson(), resolvedAudit));
                    actions.addView(previewSnapBtn);
                    dynamicInteractiveViews.add(previewSnapBtn);

                    if (host != null) {
                        TextView continueBtn = makeActionLink(activity, "继续抓帧", palette.accent());
                        continueBtn.setPadding(0, dp(activity, 6), dp(activity, 12), dp(activity, 4));
                        continueBtn.setOnClickListener(v -> {
                            String draftSummary = textOf(summaryInput);
                            String draftContact = textOf(contactInput);
                            dialog.dismiss();
                            host.launchUnlistedProbeFlow(draftSummary, draftContact, false);
                        });
                        actions.addView(continueBtn);
                        dynamicInteractiveViews.add(continueBtn);

                        TextView switchWidgetBtn = makeActionLink(activity, "更换小组件", palette.muted());
                        switchWidgetBtn.setPadding(0, dp(activity, 6), dp(activity, 4), dp(activity, 4));
                        switchWidgetBtn.setOnClickListener(v -> {
                            String draftSummary = textOf(summaryInput);
                            String draftContact = textOf(contactInput);
                            dialog.dismiss();
                            host.launchUnlistedProbeFlow(draftSummary, draftContact, true);
                        });
                        actions.addView(switchWidgetBtn);
                        dynamicInteractiveViews.add(switchWidgetBtn);
                    }
                    addWithTopMargin(card, actions, dp(activity, 2));
                    snapshotContainer.addView(card);
                } else {
                    LinearLayout card = makeInfoCard(activity, palette, true);
                    card.addView(makeText(activity, "新品牌适配 · 3 步选对官方车控组件（支持预览）",
                            13f, palette.accent(), true));
                    TextView steps = makeText(activity,
                            "① 先在车企官方 App 登录账号并确认已绑定爱车\n"
                                    + "② 打开选择器（可点「预览」先看卡片外观），优先选同时显示「续航/电量 + 车锁/空调按钮」的 4×2 或 4×4 大卡，避开 2×2 快捷小图标与电站/资讯卡\n"
                                    + "③ 在只读沙盒查看实时预览与四项体检，带快照返回即可提交",
                            12f, palette.ink(), false);
                    steps.setLineSpacing(dp(activity, 3), 1f);
                    addWithTopMargin(card, steps, dp(activity, 6));

                    if (host != null) {
                        Button probeBtn = makeFilledActionButton(activity, "预览并选择未收录品牌组件", palette);
                        probeBtn.setOnClickListener(v -> {
                            String draftSummary = textOf(summaryInput);
                            String draftContact = textOf(contactInput);
                            dialog.dismiss();
                            host.launchUnlistedProbeFlow(draftSummary, draftContact, true);
                        });
                        dynamicInteractiveViews.add(probeBtn);
                        addWithTopMargin(card, probeBtn, dp(activity, 10));
                    }
                    snapshotContainer.addView(card);
                }
                return;
            }

            if (cat == FeedbackUploader.Category.CONTROL) {
                if (plan.hasSnapshot()) {
                    currentResolvedSnapRef[0] = plan.snapshotJson();
                    if (WidgetConfigurationPolicy.isIncompleteRecognitionSummary(textOf(summaryInput))
                            || WidgetConfigurationPolicy.isIncompleteRecognitionSummary(initialSummary)) {
                        LinearLayout guideCard = makeInfoCard(activity, palette, true);
                        String targetLabel = activeBrandName.isEmpty()
                                ? plan.brief().displayTargetName()
                                : activeBrandName;
                        guideCard.addView(makeText(activity,
                                "已自动附带当前「" + targetLabel + "」脱敏组件快照",
                                12.8f, palette.accent(), true));
                        TextView guideSteps = makeText(activity,
                                "1. 请先确认已在官方 App 登录且小组件显示车控按钮；\n"
                                        + "2. 可在上方补充卡片从左到右的实际按钮名称（如锁车、车窗、闪灯、空调），直接点击「提交反馈」即可协助适配。",
                                12f, palette.ink(), false);
                        guideSteps.setLineSpacing(dp(activity, 2), 1f);
                        addWithTopMargin(guideCard, guideSteps, dp(activity, 4));
                        snapshotContainer.addView(guideCard);
                    }
                    LinearLayout snapRow = makeRow(activity);
                    snapRow.setGravity(Gravity.CENTER_VERTICAL);
                    boolean checked = manualSnapChoice.getOrDefault(cat, plan.defaultChecked());
                    CheckBox snapBox = makeCheckBox(activity, plan.checkboxLabel(), checked, palette);
                    snapBox.setOnCheckedChangeListener((btn, isChecked) -> manualSnapChoice.put(cat, isChecked));
                    activeSnapCheckRef[0] = snapBox;
                    dynamicInteractiveViews.add(snapBox);
                    snapRow.addView(snapBox, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView previewSnapBtn = makeActionLink(activity, "预览", palette.accent());
                    previewSnapBtn.setOnClickListener(v ->
                            showSnapshotPreview(activity, dialogs, plan.snapshotJson()));
                    snapRow.addView(previewSnapBtn);
                    dynamicInteractiveViews.add(previewSnapBtn);
                    if (snapshotContainer.getChildCount() > 0) {
                        addWithTopMargin(snapshotContainer, snapRow, dp(activity, 6));
                    } else {
                        snapshotContainer.addView(snapRow);
                    }

                    if (host != null) {
                        LinearLayout multiFrameRow = makeRow(activity);
                        multiFrameRow.setGravity(Gravity.CENTER_VERTICAL);
                        TextView hint = makeText(activity,
                                plan.brief().frameCount() > 1
                                        ? "已包含 " + plan.brief().frameCount() + " 帧组件状态对比快照"
                                        : "已自动附带当前组件实时快照（需记录点击前后变化可多帧采样）",
                                12f, palette.muted(), false);
                        multiFrameRow.addView(hint, new LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                        TextView multiBtn = makeActionLink(activity, "多帧采样", palette.accent());
                        multiBtn.setOnClickListener(v -> {
                            String draftSummary = textOf(summaryInput);
                            String draftContact = textOf(contactInput);
                            dialog.dismiss();
                            host.launchActiveBrandMultiFrameFlow(draftSummary, draftContact);
                        });
                        multiFrameRow.addView(multiBtn);
                        dynamicInteractiveViews.add(multiBtn);
                        addWithTopMargin(snapshotContainer, multiFrameRow, dp(activity, 2));
                    }
                } else {
                    LinearLayout noteBox = makeInfoCard(activity, palette, false);
                    String msg = (app == null || app.needsBrandSelection())
                            ? "当前尚未选择品牌与绑定小组件，本次将仅上报脱敏运行诊断包。"
                            : "当前尚未绑定" + activeBrandName + "官方小组件，暂无法附带当前组件快照（仍可直接提交运行诊断包）。";
                    noteBox.addView(makeText(activity, msg, 12f, palette.muted(), false));
                    snapshotContainer.addView(noteBox);
                }
                return;
            }

            if (plan.hasSnapshot()) {
                currentResolvedSnapRef[0] = plan.snapshotJson();
                LinearLayout snapRow = makeRow(activity);
                snapRow.setGravity(Gravity.CENTER_VERTICAL);
                boolean checked = manualSnapChoice.getOrDefault(cat, plan.defaultChecked());
                CheckBox snapBox = makeCheckBox(activity, plan.checkboxLabel(), checked, palette);
                snapBox.setOnCheckedChangeListener((btn, isChecked) -> manualSnapChoice.put(cat, isChecked));
                activeSnapCheckRef[0] = snapBox;
                dynamicInteractiveViews.add(snapBox);
                snapRow.addView(snapBox, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView previewSnapBtn = makeActionLink(activity, "预览", palette.accent());
                previewSnapBtn.setOnClickListener(v ->
                        showSnapshotPreview(activity, dialogs, plan.snapshotJson()));
                snapRow.addView(previewSnapBtn);
                dynamicInteractiveViews.add(previewSnapBtn);
                snapshotContainer.addView(snapRow);
            }
        };

        for (int i = 0; i < chipViews.size(); i++) {
            FeedbackUploader.Category cat = allCats[i];
            chipViews.get(i).setOnClickListener(v -> {
                if (selectedCategory[0] == cat) return;
                if (!selectedSymptoms.isEmpty()) {
                    selectedSymptoms.clear();
                    String cleaned = FeedbackUploader.applySymptomTags(textOf(summaryInput), List.of());
                    summaryInput.setText(cleaned);
                    summaryInput.setSelection(summaryInput.getText().length());
                }
                selectedCategory[0] = cat;
                refreshCategoryChips(activity, chipViews, allCats, selectedCategory[0], palette);
                renderSymptomSection.run();
                renderSnapshotSection.run();
            });
        }
        renderSymptomSection.run();
        renderSnapshotSection.run();

        Button positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Button cancelBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);

        Runnable syncHistoryTabLabel = () -> {
            historyTabChip.setText(FeedbackHistoryStore.tabLabel(FeedbackHistoryStore.load(activity)));
            if (onHistoryChanged != null) {
                onHistoryChanged.run();
            }
        };

        final Runnable[] applyActiveTabRef = new Runnable[]{null};
        MyFeedbackDialog.EmbeddedController historyController = MyFeedbackDialog.mountEmbeddedPane(
                activity,
                dialogs,
                historyPane,
                () -> dialogHolder[0],
                syncHistoryTabLabel,
                (enabled, label) -> {
                    if (activeTab[0] == HubTab.MY_FEEDBACK && positiveBtn != null) {
                        positiveBtn.setEnabled(enabled);
                        positiveBtn.setText(label);
                    }
                },
                (followUpCategory, prefillSummary) -> {
                    if (uploading[0]) return;
                    if (followUpCategory != null && selectedCategory[0] != followUpCategory) {
                        selectedSymptoms.clear();
                        selectedCategory[0] = followUpCategory;
                        refreshCategoryChips(activity, chipViews, allCats, selectedCategory[0], palette);
                        renderSymptomSection.run();
                        renderSnapshotSection.run();
                    }
                    if (prefillSummary != null && !prefillSummary.isEmpty()) {
                        summaryInput.setText(prefillSummary);
                        summaryInput.setSelection(summaryInput.getText().length());
                    }
                    activeTab[0] = HubTab.SUBMIT;
                    if (applyActiveTabRef[0] != null) {
                        applyActiveTabRef[0].run();
                    }
                });

        Runnable handleSubmitClick = () -> {
            if (positiveBtn == null) return;
            Runnable executeSubmit = () -> {
                String rawSummary = textOf(summaryInput);
                String rawContact = textOf(contactInput);
                boolean withDiag = attachDiagCheck.isChecked();
                CheckBox snapBox = activeSnapCheckRef[0];
                boolean withSnap = snapBox != null && snapBox.isChecked()
                        && !currentResolvedSnapRef[0].isEmpty();

                ShizukuBleBlackboxCollector.setIncludeInExport(
                        withDiag && shizukuBleCheck != null && shizukuBleCheck.isChecked());
                FeedbackUploader.Payload payload;
                try {
                    payload = FeedbackUploader.buildFromApp(
                            app,
                            selectedCategory[0],
                            rawSummary,
                            rawContact,
                            withDiag,
                            withSnap ? currentResolvedSnapRef[0] : "");
                } finally {
                    ShizukuBleBlackboxCollector.setIncludeInExport(false);
                }

                uploading[0] = true;
                submitTabChip.setEnabled(false);
                historyTabChip.setEnabled(false);
                List<View> allInteractive = new ArrayList<>(dynamicInteractiveViews);
                allInteractive.addAll(symptomChipViews);
                if (shizukuBleCheck != null) {
                    allInteractive.add(shizukuBleCheck);
                }
                setFormEnabled(false, positiveBtn, cancelBtn, summaryInput, contactInput,
                        attachDiagCheck, allInteractive, chipViews);
                positiveBtn.setText("正在加密上传…");

                Thread worker = new Thread(() -> {
                    FeedbackUploader.SubmitResult res = FeedbackUploader.submit(payload);
                    activity.runOnUiThread(() -> {
                        uploading[0] = false;
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        dialog.dismiss();
                        if (res.success()) {
                            long submittedAtMs = System.currentTimeMillis();
                            FeedbackUploader.recordLocalSubmission(activity, submittedAtMs);
                            FeedbackHistoryStore.recordSubmission(
                                    activity, res.feedbackId(), res.userToken(), payload, submittedAtMs);
                            if (onHistoryChanged != null) {
                                onHistoryChanged.run();
                            }
                            if (app != null) {
                                app.note("意见反馈已提交", "反馈单号 " + res.feedbackId(), false);
                            }
                            showSuccessReceipt(activity, app, dialogs, host,
                                    res.feedbackId(), res.userToken(),
                                    !payload.snapshotJson().isEmpty(),
                                    onHistoryChanged);
                        } else {
                            String fallbackText = FeedbackUploader.formatClipboardFallback(
                                    payload, res.message());
                            copyToClipboard(activity, "口袋车控问题反馈", fallbackText);
                            showOfflineFallbackDialog(activity, dialogs, host, payload, res.message());
                        }
                    });
                }, "pcc-feedback-upload");
                worker.setDaemon(true);
                worker.start();
            };

            String rawSummary = textOf(summaryInput);
            if (selectedCategory[0] == FeedbackUploader.Category.BRAND_ADAPT && host != null) {
                String candidateSnap = !currentResolvedSnapRef[0].isEmpty()
                        ? currentResolvedSnapRef[0]
                        : probeSandboxSnap;
                FeedbackUploader.SnapshotBrief snapBrief = FeedbackUploader.inspectSnapshot(candidateSnap);
                String candidatePkg = snapBrief == null ? "" : snapBrief.packageName();
                BrandDirectory.ExistingBrandMatch existing =
                        host.findExistingBrandForUnlisted(candidatePkg, rawSummary);
                if (existing != null) {
                    AlertDialog.Builder guide = dialogs.builder()
                            .setTitle("「" + existing.displayName() + "」已有适配支持")
                            .setMessage(BrandDirectory.buildExistingBrandGuidanceMessage(existing))
                            .setNegativeButton("留在当前页", null);
                    if (existing.isReadyOnDevice()) {
                        guide.setPositiveButton("去品牌中心启用", (d, w) -> {
                            dialog.dismiss();
                            host.onExistingBrandRedirect(existing, false);
                        });
                    } else {
                        guide.setNeutralButton("去品牌中心下载/导入", (d, w) -> {
                            dialog.dismiss();
                            host.onExistingBrandRedirect(existing, false);
                        });
                        guide.setPositiveButton("去夸克网盘下载", (d, w) -> {
                            dialog.dismiss();
                            host.onExistingBrandRedirect(existing, true);
                        });
                    }
                    guide.show();
                    return;
                }
            }
            String validationError = FeedbackUploader.validateSummary(rawSummary);
            if (!validationError.isEmpty()) {
                Toast.makeText(activity, validationError, Toast.LENGTH_SHORT).show();
                return;
            }
            long nowMs = System.currentTimeMillis();
            String rateError = FeedbackUploader.checkLocalRateLimit(activity, nowMs);
            if (!rateError.isEmpty()) {
                Toast.makeText(activity, rateError, Toast.LENGTH_LONG).show();
                return;
            }

            CheckBox snapBox = activeSnapCheckRef[0];
            boolean hasAttachedSnap = snapBox != null && snapBox.isChecked()
                    && !currentResolvedSnapRef[0].isEmpty();
            if (selectedCategory[0] == FeedbackUploader.Category.BRAND_ADAPT
                    && !hasAttachedSnap
                    && host != null) {
                String draftContact = textOf(contactInput);
                dialogs.builder()
                        .setTitle("建议附带未收录组件快照")
                        .setMessage("选择并预览一份零隐私 .pccsnap.json 小组件结构快照后，开发者无需索取庞大官方 APK 即可直接生成适配包，适配速度会快很多。\n\n是否现在花 10 秒预览并采集组件快照？")
                        .setNegativeButton("仅提交文字", (d, w) -> executeSubmit.run())
                        .setPositiveButton("去预览选组件", (d, w) -> {
                            dialog.dismiss();
                            host.launchUnlistedProbeFlow(rawSummary, draftContact, true);
                        })
                        .show();
                return;
            }

            if (selectedCategory[0] == FeedbackUploader.Category.BRAND_ADAPT
                    && hasAttachedSnap
                    && host != null
                    && currentAuditRef[0] != null
                    && currentAuditRef[0].shouldPromptBeforeSubmit()) {
                UnlistedWidgetAdvisor.SnapshotAudit audit = currentAuditRef[0];
                FeedbackUploader.SnapshotBrief brief =
                        FeedbackUploader.inspectSnapshot(currentResolvedSnapRef[0]);
                String targetPkg = brief == null ? "" : brief.packageName();
                String draftContact = textOf(contactInput);

                AlertDialog.Builder auditDialog = dialogs.builder()
                        .setTitle(audit.headline())
                        .setMessage(audit.actionSuggestion() + "\n\n是否先调整组件或登录状态后再提交？")
                        .setNegativeButton("仍直接提交", (d, w) -> executeSubmit.run());

                if (audit.unloggedOrUnavailableGate() && !targetPkg.isEmpty()) {
                    auditDialog.setPositiveButton("去官方 App 登录", (d, w) ->
                            host.openTargetOfficialApp(targetPkg));
                    auditDialog.setNeutralButton("回沙盒刷新", (d, w) -> {
                        dialog.dismiss();
                        host.launchUnlistedProbeFlow(rawSummary, draftContact, false);
                    });
                } else if (audit.hasBetterSibling() && !targetPkg.isEmpty()) {
                    auditDialog.setPositiveButton("换绑推荐大卡", (d, w) -> {
                        dialog.dismiss();
                        host.launchRecommendedSiblingForPackage(targetPkg, rawSummary, draftContact);
                    });
                    auditDialog.setNeutralButton("重新选择组件", (d, w) -> {
                        dialog.dismiss();
                        host.launchUnlistedProbeFlow(rawSummary, draftContact, true);
                    });
                } else {
                    auditDialog.setPositiveButton("去沙盒刷新/换卡", (d, w) -> {
                        dialog.dismiss();
                        host.launchUnlistedProbeFlow(rawSummary, draftContact, false);
                    });
                }
                auditDialog.show();
                return;
            }

            executeSubmit.run();
        };

        applyActiveTabRef[0] = () -> {
            boolean submitSelected = activeTab[0] == HubTab.SUBMIT;
            styleHubTabChip(activity, submitTabChip, submitSelected, palette, density);
            styleHubTabChip(activity, historyTabChip, !submitSelected, palette, density);
            body.setVisibility(submitSelected ? View.VISIBLE : View.GONE);
            historyPane.setVisibility(submitSelected ? View.GONE : View.VISIBLE);
            scroll.scrollTo(0, 0);

            if (cancelBtn != null) {
                cancelBtn.setText(submitSelected ? "取消" : "关闭");
            }
            if (positiveBtn != null) {
                if (submitSelected) {
                    positiveBtn.setEnabled(!uploading[0]);
                    positiveBtn.setText(uploading[0] ? "正在加密上传…" : "提交反馈");
                } else {
                    boolean syncing = historyController.isSyncing();
                    positiveBtn.setEnabled(!syncing);
                    positiveBtn.setText(syncing ? "正在同步…" : "刷新进度");
                }
            }
            if (!submitSelected) {
                historyController.onActivated();
                historyTabChip.setText(FeedbackHistoryStore.tabLabel(FeedbackHistoryStore.load(activity)));
            }
        };

        submitTabChip.setOnClickListener(v -> {
            if (uploading[0] || activeTab[0] == HubTab.SUBMIT) return;
            activeTab[0] = HubTab.SUBMIT;
            applyActiveTabRef[0].run();
        });
        historyTabChip.setOnClickListener(v -> {
            if (uploading[0] || activeTab[0] == HubTab.MY_FEEDBACK) return;
            activeTab[0] = HubTab.MY_FEEDBACK;
            applyActiveTabRef[0].run();
        });

        if (positiveBtn != null) {
            positiveBtn.setOnClickListener(v -> {
                if (activeTab[0] == HubTab.SUBMIT) {
                    handleSubmitClick.run();
                } else {
                    historyController.triggerSync();
                }
            });
        }

        applyActiveTabRef[0].run();
    }

    private static TextView makeHubTabChip(Activity activity, String label, float density) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setTextSize(13f);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(Math.round(36 * density));
        int padH = dp(activity, 8);
        int padV = dp(activity, 7);
        chip.setPadding(padH, padV, padH, padV);
        HandheldMotion.attachSpringPress(chip);
        return chip;
    }

    private static void styleHubTabChip(Activity activity,
                                        TextView chip,
                                        boolean selected,
                                        ThemeStyles.Palette palette,
                                        float density) {
        chip.setSelected(selected);
        int radiusPx = dp(activity, 13);
        if (selected) {
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chip.setBackground(new SquircleDrawable(palette.accent(), 0, radiusPx, 0f));
        } else {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(day, glass, palette.control());
            int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(
                    day, glass, false, palette.accent(), palette.border());
            float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.65f);
            chip.setTextColor(palette.ink());
            chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            chip.setBackground(new SquircleDrawable(fill, stroke, radiusPx, strokePx));
        }
    }

    private static String buildSnapshotMetaSubtitle(FeedbackUploader.SnapshotBrief brief,
                                                    UnlistedWidgetAdvisor.SnapshotAudit audit) {
        if (brief == null) return "";
        StringBuilder sb = new StringBuilder();
        if (!brief.packageName().isEmpty()) {
            sb.append(brief.packageName());
        }
        if (!brief.officialVersionName().isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append('v').append(brief.officialVersionName());
        }
        if (audit != null) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(audit.childClickableCount()).append("键/")
                    .append(audit.iconCount()).append("图标");
        }
        if (brief.frameCount() > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(brief.frameCount()).append("帧");
        }
        return sb.toString();
    }

    private static void showDiagnosticsPreview(Activity activity, GarageApp app, ThemeDialogs dialogs) {
        String text = app == null ? "" : app.exportDiagnostics();
        showMonospacePreview(activity, dialogs, "脱敏运行诊断包预览",
                text.isEmpty() ? "暂无诊断记录" : text);
    }

    private static void showSnapshotPreview(Activity activity, ThemeDialogs dialogs, String snapshotJson) {
        SnapshotPreviewView.showVisualAndJsonPreviewDialog(activity, dialogs, snapshotJson, null);
    }

    private static void showMonospacePreview(Activity activity,
                                             ThemeDialogs dialogs,
                                             String title,
                                             String content) {
        ScrollView scroll = new ScrollView(dialogs.context());
        TextView view = makeText(activity, content, 11.5f, dialogs.palette().muted(), false);
        view.setTypeface(Typeface.MONOSPACE);
        view.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 12));
        view.setTextIsSelectable(true);
        scroll.addView(view);
        AlertDialog preview = dialogs.builder()
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
        ThemeDialogs.bindRotaryScroll(preview, scroll);
    }

    private static void showSuccessReceipt(Activity activity,
                                           GarageApp app,
                                           ThemeDialogs dialogs,
                                           Host host,
                                           String feedbackId,
                                           String userToken,
                                           boolean includedSnapshot,
                                           Runnable onHistoryChanged) {
        String idText = feedbackId == null || feedbackId.isEmpty() ? "已登记" : feedbackId;
        String normToken = FeedbackHistoryStore.normalizeUserToken(userToken);
        String copyCode = !normToken.isEmpty() && !"已登记".equals(idText)
                ? (idText + "#" + normToken)
                : idText;
        String artifactLabel = includedSnapshot ? "反馈、脱敏日志与组件快照" : "反馈与脱敏日志";
        dialogs.builder()
                .setTitle("反馈提交成功")
                .setMessage("您的" + artifactLabel + "已同步至开发者看板，并已自动存入「我的反馈」，"
                        + "可随时在应用内查看处理状态与开发者回复。\n\n反馈单号：" + idText)
                .setNegativeButton("完成", null)
                .setNeutralButton(normToken.isEmpty() ? "复制单号" : "复制找回码", (d, w) -> {
                    copyToClipboard(activity, "口袋车控反馈找回码", copyCode);
                    String tip = normToken.isEmpty()
                            ? ("已复制反馈单号 " + idText)
                            : "已复制单号与找回码（重装应用后可凭此恢复）";
                    Toast.makeText(activity, tip, Toast.LENGTH_SHORT).show();
                })
                .setPositiveButton("查看我的反馈", (d, w) ->
                        MyFeedbackDialog.show(activity, app, dialogs, host, onHistoryChanged))
                .show();
    }

    private static void showOfflineFallbackDialog(Activity activity,
                                                  ThemeDialogs dialogs,
                                                  Host host,
                                                  FeedbackUploader.Payload payload,
                                                  String reason) {
        boolean hasSnap = !payload.snapshotJson().isEmpty();
        String msg = "当前在线反馈通道暂未连通（" + reason + "）。\n\n"
                + "系统已将您刚刚填写的问题描述与脱敏诊断包完整复制到手机剪贴板，"
                + "您可以直接在微信/QQ 交流群长按粘贴发送，无需重新输入。"
                + (hasSnap ? "\n\n您勾选的脱敏小组件快照 (.pccsnap.json) 可点击下方按钮一键保存文件并发送至群内。" : "");
        AlertDialog.Builder builder = dialogs.builder()
                .setTitle("已自动备份至剪贴板")
                .setMessage(msg);
        if (hasSnap) {
            builder.setNegativeButton("知道了", null);
            builder.setPositiveButton("导出快照文件", (d, w) -> {
                FeedbackUploader.SnapshotBrief brief =
                        FeedbackUploader.inspectSnapshot(payload.snapshotJson());
                String slug = brief != null && !brief.packageName().isEmpty()
                        ? brief.packageName()
                        : payload.brandId();
                if (host != null) {
                    host.exportSnapshotFile(payload.snapshotJson(), slug);
                } else {
                    copyToClipboard(activity, "口袋车控组件快照", payload.snapshotJson());
                    Toast.makeText(activity, "已将组件快照 JSON 复制到剪贴板", Toast.LENGTH_SHORT).show();
                }
            });
        } else {
            builder.setPositiveButton("知道了", null);
        }
        builder.show();
    }

    private static void copyToClipboard(Activity activity, String label, String text) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static String textOf(EditText input) {
        return input == null || input.getText() == null ? "" : input.getText().toString();
    }

    private static String safeStr(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static void setFormEnabled(boolean enabled,
                                       Button submitBtn,
                                       Button cancelBtn,
                                       EditText summaryInput,
                                       EditText contactInput,
                                       CheckBox diagCheck,
                                       List<View> dynamicViews,
                                       List<TextView> chips) {
        submitBtn.setEnabled(enabled);
        if (cancelBtn != null) cancelBtn.setEnabled(enabled);
        summaryInput.setEnabled(enabled);
        contactInput.setEnabled(enabled);
        diagCheck.setEnabled(enabled);
        for (View v : dynamicViews) {
            if (v != null) v.setEnabled(enabled);
        }
        for (TextView chip : chips) chip.setEnabled(enabled);
    }

    private static LinearLayout makeInfoCard(Activity activity,
                                             ThemeStyles.Palette palette,
                                             boolean accentBorder) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(day, glass, palette.control());
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(
                day, glass, accentBorder, palette.accent(), palette.border());
        float density = activity.getResources().getDisplayMetrics().density;
        float strokePx = stroke == 0 ? 0f : (accentBorder ? Math.max(1.2f, density) : Math.max(1f, density * 0.65f));
        box.setBackground(new SquircleDrawable(fill, stroke, dp(activity, 14), strokePx));
        return box;
    }

    private static Button makeFilledActionButton(Activity activity,
                                                 String label,
                                                 ThemeStyles.Palette palette) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(13f);
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setMinHeight(dp(activity, 38));
        btn.setMinimumHeight(dp(activity, 38));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(activity, 14), dp(activity, 6), dp(activity, 14), dp(activity, 6));
        btn.setBackground(new SquircleDrawable(palette.accent(), 0, dp(activity, 13), 0f));
        HandheldMotion.attachSpringPress(btn);
        return btn;
    }

    private static TextView makeActionLink(Activity activity, String label, int color) {
        TextView link = makeText(activity, label, 13f, color, true);
        link.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 4), dp(activity, 8));
        return link;
    }

    private static TextView makeSymptomChip(Activity activity,
                                            String label,
                                            boolean selected,
                                            ThemeStyles.Palette palette) {
        TextView chip = new TextView(activity);
        chip.setText(selected ? ("✓ " + label) : label);
        chip.setTextSize(12f);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(activity, 33));
        chip.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 8), dp(activity, 6));
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
        float density = activity.getResources().getDisplayMetrics().density;
        if (selected) {
            int accent = palette.accent();
            int softFill = Color.argb(day ? 34 : 52, Color.red(accent), Color.green(accent), Color.blue(accent));
            chip.setTextColor(accent);
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chip.setBackground(new SquircleDrawable(
                    softFill, accent, dp(activity, 11), Math.max(1.2f, density)));
        } else {
            int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(day, glass, palette.control());
            int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(
                    day, glass, false, palette.accent(), palette.border());
            float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.65f);
            chip.setTextColor(palette.ink());
            chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            chip.setBackground(new SquircleDrawable(
                    fill, stroke, dp(activity, 11), strokePx));
        }
        return chip;
    }

    private static TextView makeCategoryChip(Activity activity, String label) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(12.5f);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(activity, 36));
        chip.setPadding(dp(activity, 8), dp(activity, 7), dp(activity, 8), dp(activity, 7));
        return chip;
    }

    private static void refreshCategoryChips(Activity activity,
                                             List<TextView> chipViews,
                                             FeedbackUploader.Category[] all,
                                             FeedbackUploader.Category active,
                                             ThemeStyles.Palette palette) {
        for (int i = 0; i < chipViews.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean selected = all[i] == active;
            if (selected) {
                chip.setTextColor(Color.WHITE);
                chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                chip.setBackground(new SquircleDrawable(palette.accent(), 0, dp(activity, 13), 0f));
            } else {
                boolean day = MiuixUiPrimitives.isDayPalette(palette);
                boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
                int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(day, glass, palette.control());
                int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(
                        day, glass, false, palette.accent(), palette.border());
                float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
                chip.setTextColor(palette.ink());
                chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                chip.setBackground(new SquircleDrawable(
                        fill, stroke, dp(activity, 13), strokePx));
            }
        }
    }

    private static CheckBox makeCheckBox(Activity activity,
                                         String text,
                                         boolean checked,
                                         ThemeStyles.Palette palette) {
        CheckBox box = new CheckBox(activity);
        box.setText(text);
        box.setTextSize(13f);
        box.setChecked(checked);
        box.setTextColor(palette.ink());
        box.setMinHeight(dp(activity, 40));
        box.setButtonTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{palette.accent(), palette.muted()}));
        return box;
    }

    private static TextView makeText(Activity activity, String value, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private static LinearLayout makeRow(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private static void addWithTopMargin(LinearLayout parent, View child, int topPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topPx;
        parent.addView(child, lp);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
