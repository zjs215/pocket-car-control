package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;

/**
 * Wearable device catalog grouped by package type and install method (A/B/C/D) with MIUIX
 * zero-inner-border tonal cells, quick-resume banner, system Bluetooth auto-detection / wrong-door
 * ecosystem triage cards, and 4-quadrant ecosystem filter pills.
 */
final class WearableCatalog {
    enum EcosystemFilter {
        ALL,
        XIAOMI_VELA,
        SMART_WATCH_APK,
        OTHER_AND_TRIAGE
    }

    enum CatalogGroup {
        CAT_A,
        CAT_B,
        CAT_C,
        OTHER_TRIAGE
    }

    record ModelChoice(WearableProfile profile, int titleRes, int subtitleRes) {}

    record ResumeCandidate(WearableProfile profile, String endpointDetail, boolean activeInSession) {}

    interface Host {
        WearableProfile currentSelectedWearable();
        InstallTarget effectiveTarget(WearableProfile profile);
        String currentBandAddressText();
        SharedPreferences deviceSettings();
        void onResumeCurrentOrSaved(WearableProfile profile, String endpointDetail, boolean activeInSession);
        void onClaimFromLog();
        void onPickPairedBluetooth();
        void onSearchNearbyBluetooth();
        void onSelectCatalogProfile(WearableProfile profile);
        default void onRequestAutoDetectPermission() {}
        default void onSelectAutoDetectedCandidate(InstallerAutoDetector.MatchedCandidate candidate) {
            if (candidate != null) {
                onSelectCatalogProfile(candidate.profile());
            }
        }
        default void onAutoDetectTriagePrimaryAction(InstallerAutoDetector.TriageNotice notice) {}
        default boolean isPhoneCompanionInstalled() { return false; }
    }

    static final class Views {
        private final Host host;
        private final Activity activity;
        private final InstallerUiKit ui;
        private final LinearLayout resumeCard;
        private final TextView resumeTitle;
        private final TextView resumeDetail;
        private final LinearLayout autoDetectContainer;
        private ResumeCandidate latestResume;

        private Views(Activity activity, InstallerUiKit ui, Host host, LinearLayout resumeCard,
                      TextView resumeTitle, TextView resumeDetail, LinearLayout autoDetectContainer) {
            this.activity = activity;
            this.ui = ui;
            this.host = host;
            this.resumeCard = resumeCard;
            this.resumeTitle = resumeTitle;
            this.resumeDetail = resumeDetail;
            this.autoDetectContainer = autoDetectContainer;
        }

        void refreshResumeCard() {
            latestResume = resolveResumeCandidate(
                    host.currentSelectedWearable(),
                    host.currentBandAddressText(),
                    host.deviceSettings());
            if (latestResume == null) {
                resumeCard.setVisibility(View.GONE);
                return;
            }
            String deviceName = activity.getString(latestResume.profile().label);
            resumeTitle.setText(activity.getString(latestResume.activeInSession()
                    ? R.string.catalog_return_current : R.string.catalog_resume_saved, deviceName));
            String detail = latestResume.endpointDetail();
            InstallTarget effective = host.effectiveTarget(latestResume.profile());
            String pkgBadge = activity.getString(switch (effective) {
                case BAND_LITE -> R.string.lite_rpk;
                case BAND -> R.string.full_rpk;
                default -> R.string.watch_apk;
            });
            resumeDetail.setText(detail.isEmpty() ? pkgBadge : pkgBadge + "  ·  " + detail);
            resumeCard.setVisibility(View.VISIBLE);
        }

        void updateAutoDetectResolution(InstallerAutoDetector.Resolution resolution) {
            if (autoDetectContainer == null) return;
            autoDetectContainer.removeAllViews();
            if (resolution == null || resolution.kind() == InstallerAutoDetector.ResolutionKind.NONE) {
                autoDetectContainer.setVisibility(View.GONE);
                return;
            }
            if (resolution.kind() == InstallerAutoDetector.ResolutionKind.NEEDS_PERMISSION) {
                LinearLayout permCard = ui.tonalBanner(InstallerUiKit.PillTone.ACCENT, false);
                ui.add(permCard, ui.accentText("✦ 一键自动识别已连接的穿戴设备", 14.5f, true), 0);
                ui.add(permCard, ui.mutedText(
                        "授予「附近设备」蓝牙权限后，自动匹配已配对的手环或手表型号与蓝牙地址，免去手动翻找。",
                        12.8f), 4);
                ui.add(permCard, ui.tonalButton(
                        "授权并自动识别 ›",
                        true,
                        host::onRequestAutoDetectPermission), 8);
                ui.add(autoDetectContainer, permCard, 0);
                autoDetectContainer.setVisibility(View.VISIBLE);
                return;
            }
            List<InstallerAutoDetector.MatchedCandidate> candidates = resolution.candidates();
            if (!candidates.isEmpty()) {
                String headerText = candidates.size() >= 2
                        ? ("✦ 检测到 " + candidates.size() + " 台已配对穿戴设备（点选直达）")
                        : "✦ 已检测到系统蓝牙穿戴设备（点选直达）";
                TextView header = ui.accentText(headerText, 12.8f, true);
                ui.add(autoDetectContainer, header, 0);
                for (int i = 0; i < candidates.size(); i++) {
                    InstallerAutoDetector.MatchedCandidate candidate = candidates.get(i);
                    WearableProfile profile = candidate.profile();
                    String profileLabel = activity.getString(profile.label);
                    String title = candidate.displayLabel(profileLabel);
                    String subtitle = candidate.catalogSubtitle(profileLabel);
                    InstallTarget effective = host.effectiveTarget(profile);
                    String badge = switch (effective) {
                        case WATCH -> activity.getString(R.string.watch_apk);
                        case BAND_LITE -> activity.getString(R.string.lite_rpk);
                        default -> activity.getString(R.string.full_rpk);
                    };
                    InstallerUiKit.PillTone tone = profile.unverified
                            ? InstallerUiKit.PillTone.WARNING
                            : (profile.isAndroidWatchApk()
                            ? InstallerUiKit.PillTone.ACCENT
                            : InstallerUiKit.PillTone.SUCCESS);
                    ui.add(autoDetectContainer,
                            ui.navCell(title, subtitle, badge, tone,
                                    () -> host.onSelectAutoDetectedCandidate(candidate)),
                            i == 0 ? 6 : 8);
                }
                autoDetectContainer.setVisibility(View.VISIBLE);
                return;
            }
            InstallerAutoDetector.TriageNotice notice = resolution.triageNotice();
            if (resolution.kind() == InstallerAutoDetector.ResolutionKind.TRIAGE_ONLY && notice != null) {
                boolean unsupported = notice.kind() == InstallerAutoDetector.TriageKind.UNSUPPORTED_CLOSED_RTOS;
                InstallerUiKit.PillTone bannerTone = unsupported
                        ? InstallerUiKit.PillTone.WARNING
                        : InstallerUiKit.PillTone.ACCENT;
                LinearLayout triageCard = ui.tonalBanner(bannerTone, false);
                TextView headline = unsupported
                        ? ui.inkText(notice.headline(), 14.2f, true)
                        : ui.accentText("✦ " + notice.headline(), 14.2f, true);
                ui.add(triageCard, headline, 0);
                ui.add(triageCard, ui.mutedText(notice.body(), 12.8f), 4);
                if (!notice.actionLabel().isEmpty()) {
                    ui.add(triageCard, ui.tonalButton(
                            notice.actionLabel() + " ›",
                            !unsupported,
                            () -> host.onAutoDetectTriagePrimaryAction(notice)), 8);
                }
                ui.add(autoDetectContainer, triageCard, 0);
                autoDetectContainer.setVisibility(View.VISIBLE);
                return;
            }
            autoDetectContainer.setVisibility(View.GONE);
        }
    }

    private WearableCatalog() {}

    static boolean isGroupVisible(EcosystemFilter filter, CatalogGroup group) {
        EcosystemFilter active = filter == null ? EcosystemFilter.ALL : filter;
        return switch (active) {
            case ALL -> true;
            case XIAOMI_VELA -> group == CatalogGroup.CAT_B || group == CatalogGroup.CAT_C;
            case SMART_WATCH_APK -> group == CatalogGroup.CAT_A;
            case OTHER_AND_TRIAGE -> group == CatalogGroup.OTHER_TRIAGE;
        };
    }

    /** Category A: Android / Wear OS / HarmonyOS 2-4 smart watches installed with Watch APK via USB OTG or wireless ADB. */
    static List<ModelChoice> categoryAModels() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.OPPO_ONEPLUS_WATCH, R.string.catalog_oppo_oneplus_watch, R.string.catalog_badge_oppo_watch_adb),
                new ModelChoice(WearableProfile.WATCH_5, R.string.watch_5, R.string.catalog_badge_watch_adb),
                new ModelChoice(WearableProfile.SAMSUNG_GALAXY_WATCH, R.string.samsung_galaxy_watch, R.string.catalog_badge_samsung_watch_adb),
                new ModelChoice(WearableProfile.TICWATCH_WEAR_OS, R.string.ticwatch_wear_os, R.string.catalog_badge_ticwatch_adb),
                new ModelChoice(WearableProfile.HUAWEI_WATCH_3_4, R.string.huawei_watch_3_4, R.string.catalog_badge_huawei_watch_adb),
                new ModelChoice(WearableProfile.WEAR_OS_WATCH, R.string.wear_os_watch, R.string.catalog_badge_wearos_generic_adb)
        );
    }

    /** Category B: Vela full (standard) RPK by default. */
    static List<ModelChoice> categoryBModels() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.REDMI_WATCH_6, R.string.redmi_watch_6, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.REDMI_WATCH_5, R.string.catalog_redmi_watch_5_full, R.string.catalog_badge_full_bt_esim_note),
                new ModelChoice(WearableProfile.WATCH_S4, R.string.catalog_watch_s4_full, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.WATCH_S5, R.string.catalog_watch_s5_full, R.string.catalog_badge_full_bt_unverified),
                new ModelChoice(WearableProfile.WATCH_S3, R.string.catalog_watch_s3, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.BAND_10_PRO, R.string.band_10_pro, R.string.catalog_badge_full_bt_unlimited),
                new ModelChoice(WearableProfile.WATCH_H1, R.string.watch_h1, R.string.catalog_badge_full_v1_note)
        );
    }

    /** Category C: Vela Lite RPK by default. */
    static List<ModelChoice> categoryCModels() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.BAND_8_PRO, R.string.band_8_pro, R.string.catalog_badge_lite_v1),
                new ModelChoice(WearableProfile.BAND_9_PRO, R.string.band_9_pro, R.string.catalog_badge_lite_bt),
                new ModelChoice(WearableProfile.STRAIGHT_BAND, R.string.catalog_straight_band_short, R.string.catalog_badge_lite_bt)
        );
    }

    static List<ModelChoice> bandModels() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.BAND_10_PRO, R.string.band_10_pro, R.string.catalog_badge_full_bt_unlimited),
                new ModelChoice(WearableProfile.BAND_9_PRO, R.string.band_9_pro, R.string.catalog_badge_lite_bt),
                new ModelChoice(WearableProfile.BAND_8_PRO, R.string.band_8_pro, R.string.catalog_badge_lite_v1),
                new ModelChoice(WearableProfile.STRAIGHT_BAND, R.string.catalog_straight_band_short, R.string.catalog_badge_lite_bt)
        );
    }

    static List<ModelChoice> watchModels() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.OPPO_ONEPLUS_WATCH, R.string.catalog_oppo_oneplus_watch, R.string.catalog_badge_oppo_watch_adb),
                new ModelChoice(WearableProfile.WATCH_5, R.string.watch_5, R.string.catalog_badge_watch_adb),
                new ModelChoice(WearableProfile.SAMSUNG_GALAXY_WATCH, R.string.samsung_galaxy_watch, R.string.catalog_badge_samsung_watch_adb),
                new ModelChoice(WearableProfile.TICWATCH_WEAR_OS, R.string.ticwatch_wear_os, R.string.catalog_badge_ticwatch_adb),
                new ModelChoice(WearableProfile.HUAWEI_WATCH_3_4, R.string.huawei_watch_3_4, R.string.catalog_badge_huawei_watch_adb),
                new ModelChoice(WearableProfile.WEAR_OS_WATCH, R.string.wear_os_watch, R.string.catalog_badge_wearos_generic_adb),
                new ModelChoice(WearableProfile.REDMI_WATCH_6, R.string.redmi_watch_6, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.REDMI_WATCH_5, R.string.catalog_redmi_watch_5_full, R.string.catalog_badge_full_bt_esim_note),
                new ModelChoice(WearableProfile.WATCH_S4, R.string.catalog_watch_s4_full, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.WATCH_S5, R.string.catalog_watch_s5_full, R.string.catalog_badge_full_bt_unverified),
                new ModelChoice(WearableProfile.WATCH_S3, R.string.catalog_watch_s3, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.WATCH_H1, R.string.watch_h1, R.string.catalog_badge_full_v1_note),
                new ModelChoice(WearableProfile.VELA_WATCH, R.string.vela_watch, R.string.catalog_badge_full_bt)
        );
    }

    /** Human-readable device models used when a Bluetooth/log MAC has an unrecognized custom nickname. */
    static List<ModelChoice> unrecognizedDeviceModelChoices() {
        return Arrays.asList(
                new ModelChoice(WearableProfile.BAND_8_PRO, R.string.band_8_pro, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.BAND_9_PRO, R.string.band_9_pro, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.STRAIGHT_BAND, R.string.straight_band, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.BAND_10_PRO, R.string.band_10_pro, R.string.choose_full_help),
                new ModelChoice(WearableProfile.REDMI_WATCH_6, R.string.redmi_watch_6, R.string.choose_full_help),
                new ModelChoice(WearableProfile.REDMI_WATCH_5, R.string.redmi_watch_5, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_S3, R.string.watch_s3, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_S4, R.string.watch_s4, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_S5, R.string.watch_s5, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_H1, R.string.watch_h1, R.string.choose_full_help),
                new ModelChoice(WearableProfile.VELA_WATCH, R.string.vela_watch, R.string.choose_full_help),
                new ModelChoice(WearableProfile.OPPO_ONEPLUS_WATCH, R.string.catalog_oppo_oneplus_watch, R.string.choose_oppo_watch_help),
                new ModelChoice(WearableProfile.WATCH_5, R.string.manual_watch, R.string.choose_watch_help),
                new ModelChoice(WearableProfile.SAMSUNG_GALAXY_WATCH, R.string.samsung_galaxy_watch, R.string.choose_samsung_watch_help),
                new ModelChoice(WearableProfile.TICWATCH_WEAR_OS, R.string.ticwatch_wear_os, R.string.choose_ticwatch_help),
                new ModelChoice(WearableProfile.HUAWEI_WATCH_3_4, R.string.huawei_watch_3_4, R.string.choose_huawei_watch_help),
                new ModelChoice(WearableProfile.WEAR_OS_WATCH, R.string.wear_os_watch, R.string.choose_wearos_generic_help)
        );
    }

    static ResumeCandidate resolveResumeCandidate(WearableProfile currentSelected,
                                                  String currentBandAddress,
                                                  SharedPreferences settings) {
        if (currentSelected != null) {
            String detail = endpointForProfile(currentSelected, currentBandAddress, settings);
            return new ResumeCandidate(currentSelected, detail, true);
        }
        if (settings == null) return null;
        WearableProfile saved = WearableProfile.known(settings.getString("wearTarget", ""));
        if (saved != null && saved.isAndroidWatchApk()) {
            String ip = settings.getString("watchIp", "").trim();
            boolean paired = settings.getBoolean("watchPaired", false);
            if (paired || !ip.isEmpty()) {
                return new ResumeCandidate(saved, ip, false);
            }
            return null;
        }
        if (saved != null && saved.target.isRpk()) {
            String mac = WearableLog.address(settings.getString("bandAddress:" + saved.name(), ""));
            if (!mac.isEmpty()) {
                return new ResumeCandidate(saved, mac, false);
            }
        }
        return null;
    }

    private static String endpointForProfile(WearableProfile profile, String currentBandAddress,
                                             SharedPreferences settings) {
        if (profile.isAndroidWatchApk()) {
            if (settings == null) return "";
            String ip = settings.getString("watchIp", "").trim();
            String port = settings.getString("watchPort", "").trim();
            if (port.isEmpty() && profile.usesLegacyDirectAdbPort() && !ip.isEmpty()) {
                port = Integer.toString(WatchAdb.LEGACY_ADB_PORT);
            }
            return !ip.isEmpty() && !port.isEmpty() ? ip + ":" + port : ip;
        }
        String current = WearableLog.address(currentBandAddress);
        if (!current.isEmpty()) return current;
        if (settings == null) return "";
        return WearableLog.address(settings.getString("bandAddress:" + profile.name(), ""));
    }

    static Views build(Activity activity, InstallerUiKit ui, LinearLayout container, Host host) {
        TextView heading = ui.heading(R.string.wearable_product, 22f);
        ui.add(container, heading, container.getChildCount() > 0 ? 4 : 0);
        ui.add(container, ui.mutedText(activity.getString(R.string.wearable_guide), 13.5f), 6);

        // 1. Quick-resume hero banner for remembered/current wearable (zero nested stroke)
        LinearLayout resumeCard = ui.tonalBanner(InstallerUiKit.PillTone.ACCENT, true);
        TextView resumeTitle = ui.accentText("", 15f, true);
        TextView resumeDetail = ui.mutedText("", 12.5f);
        ui.add(resumeCard, resumeTitle, 0);
        ui.add(resumeCard, resumeDetail, 3);
        resumeCard.setVisibility(View.GONE);
        ui.add(container, resumeCard, 12);

        // 1b. System Bluetooth auto-detected candidates / 1-tap permission CTA / BlueOS & Zepp triage card
        LinearLayout autoDetectContainer = ui.column();
        autoDetectContainer.setVisibility(View.GONE);
        ui.add(container, autoDetectContainer, 12);

        // 2. Recommended one-tap log auto-claim + Bluetooth shortcuts
        Button logClaimButton = ui.primaryButton(R.string.band_claim_from_log, host::onClaimFromLog);
        ui.add(container, logClaimButton, 12);

        LinearLayout btRow = ui.row();
        ui.addEqualButton(btRow, ui.secondaryButton(R.string.band_paired_devices, host::onPickPairedBluetooth));
        ui.addEqualButton(btRow, ui.secondaryButton(R.string.band_nearby, host::onSearchNearbyBluetooth));
        ui.add(container, btRow, 8);

        // 3. Name disambiguation / quick lookup box (zero nested border)
        EditText searchInput = ui.styledInput(
                R.string.catalog_search_hint,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ui.add(container, searchInput, 12);

        LinearLayout hintBox = ui.tonalBanner(InstallerUiKit.PillTone.ACCENT, false);
        hintBox.setVisibility(View.GONE);
        ui.add(container, hintBox, 7);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderLookupHint(activity, ui, hintBox, s == null ? "" : s.toString(), host);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // 4. Four-quadrant ecosystem filter capsule bar
        CharSequence[] filterLabels = {
                activity.getText(R.string.catalog_filter_all),
                activity.getText(R.string.catalog_filter_vela),
                activity.getText(R.string.catalog_filter_watch_apk),
                activity.getText(R.string.catalog_filter_other)
        };
        InstallerUiKit.SegmentedCapsuleBar filterBar = ui.new SegmentedCapsuleBar(activity, filterLabels, true);
        ui.add(container, filterBar, 14);

        // 5. Category A: Android Watch APK (USB OTG or wireless ADB)
        LinearLayout catAGroup = ui.column();
        ui.add(catAGroup, sectionHeader(activity, ui, R.string.catalog_section_cat_a), 0);
        for (ModelChoice item : categoryAModels()) {
            ui.add(catAGroup, modelRow(activity, ui, item, () -> host.onSelectCatalogProfile(item.profile())), 8);
        }
        ui.add(container, catAGroup, 12);

        // 6. Category B: Vela Full RPK default
        LinearLayout catBGroup = ui.column();
        ui.add(catBGroup, sectionHeader(activity, ui, R.string.catalog_section_cat_b), 0);
        for (ModelChoice item : categoryBModels()) {
            ui.add(catBGroup, modelRow(activity, ui, item, () -> host.onSelectCatalogProfile(item.profile())), 8);
        }
        TextView redmiNote = ui.mutedText(activity.getString(R.string.catalog_redmi5_esim_note), 12f);
        redmiNote.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), 0);
        ui.add(catBGroup, redmiNote, 5);
        ui.add(container, catBGroup, 14);

        // 7. Category C: Vela Lite RPK default
        LinearLayout catCGroup = ui.column();
        ui.add(catCGroup, sectionHeader(activity, ui, R.string.catalog_section_cat_c), 0);
        for (ModelChoice item : categoryCModels()) {
            ui.add(catCGroup, modelRow(activity, ui, item, () -> host.onSelectCatalogProfile(item.profile())), 8);
        }
        ui.add(container, catCGroup, 14);

        // 8. Category D & Other ecosystems (collapsed in ALL view, auto-expanded in OTHER_AND_TRIAGE view)
        LinearLayout otherAndTriageGroup = ui.column();

        LinearLayout unsupportedSection = ui.column();
        unsupportedSection.setVisibility(View.GONE);
        Button unsupportedToggle = ui.secondaryButton(
                activity.getString(R.string.disclosure, activity.getString(R.string.catalog_unsupported_toggle)),
                () -> unsupportedSection.setVisibility(
                        unsupportedSection.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        unsupportedToggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        ui.add(otherAndTriageGroup, unsupportedToggle, 0);

        LinearLayout unsupportedBox = ui.insetTile();
        ui.add(unsupportedBox, ui.mutedText(activity.getString(R.string.catalog_unsupported_body), 13f), 0);
        ui.add(unsupportedSection, unsupportedBox, 6);
        ui.add(otherAndTriageGroup, unsupportedSection, 0);

        LinearLayout otherSection = ui.column();
        otherSection.setVisibility(View.GONE);
        Button otherToggle = ui.secondaryButton(
                activity.getString(R.string.disclosure, activity.getString(R.string.catalog_other_ecosystems_toggle)),
                () -> otherSection.setVisibility(
                        otherSection.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        otherToggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        ui.add(otherAndTriageGroup, otherToggle, 8);

        LinearLayout triageBox = ui.insetTile();
        ui.add(triageBox, ui.mutedText(activity.getString(R.string.catalog_other_ecosystems_body), 13f), 0);
        ui.add(otherSection, triageBox, 6);

        LinearLayout genericVelaRow = ui.row();
        ui.addEqualButton(genericVelaRow, ui.secondaryButton(R.string.catalog_generic_lite_rpk,
                () -> host.onSelectCatalogProfile(WearableProfile.MANUAL_LITE)));
        ui.addEqualButton(genericVelaRow, ui.secondaryButton(R.string.catalog_generic_full_rpk,
                () -> host.onSelectCatalogProfile(WearableProfile.MANUAL_FULL)));
        ui.add(otherSection, genericVelaRow, 8);
        ui.add(otherAndTriageGroup, otherSection, 0);
        ui.add(container, otherAndTriageGroup, 14);

        filterBar.setOnTabSelectedListener(idx -> {
            EcosystemFilter selected = EcosystemFilter.values()[idx];
            catAGroup.setVisibility(isGroupVisible(selected, CatalogGroup.CAT_A) ? View.VISIBLE : View.GONE);
            catBGroup.setVisibility(isGroupVisible(selected, CatalogGroup.CAT_B) ? View.VISIBLE : View.GONE);
            catCGroup.setVisibility(isGroupVisible(selected, CatalogGroup.CAT_C) ? View.VISIBLE : View.GONE);
            boolean showTriage = isGroupVisible(selected, CatalogGroup.OTHER_TRIAGE);
            otherAndTriageGroup.setVisibility(showTriage ? View.VISIBLE : View.GONE);
            if (selected == EcosystemFilter.OTHER_AND_TRIAGE) {
                otherSection.setVisibility(View.VISIBLE);
                unsupportedSection.setVisibility(View.VISIBLE);
            } else if (selected == EcosystemFilter.ALL) {
                otherSection.setVisibility(View.GONE);
                unsupportedSection.setVisibility(View.GONE);
            }
        });

        Views views = new Views(activity, ui, host, resumeCard, resumeTitle, resumeDetail, autoDetectContainer);
        resumeCard.setOnClickListener(v -> {
            if (views.latestResume != null) {
                host.onResumeCurrentOrSaved(
                        views.latestResume.profile(),
                        views.latestResume.endpointDetail(),
                        views.latestResume.activeInSession());
            }
        });
        return views;
    }

    private static void renderLookupHint(Activity activity, InstallerUiKit ui, LinearLayout hintBox,
                                         String query, Host host) {
        hintBox.removeAllViews();
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            hintBox.setVisibility(View.GONE);
            return;
        }
        WearableProfile.DisambiguationHint disamb = WearableProfile.disambiguateModelQuery(trimmed);
        if (disamb != null) {
            ui.add(hintBox, ui.inkText(disamb.message(), 13f, false), 0);
            List<WearableProfile> options = disamb.options();
            if (!options.isEmpty()) {
                if (options.size() <= 2) {
                    LinearLayout row = ui.row();
                    for (WearableProfile option : options) {
                        ui.addEqualButton(row, ui.tonalButton(option.label, true,
                                () -> host.onSelectCatalogProfile(option)));
                    }
                    ui.add(hintBox, row, 8);
                } else {
                    for (int i = 0; i < options.size(); i++) {
                        WearableProfile option = options.get(i);
                        ui.add(hintBox, ui.tonalButton(option.label, true,
                                () -> host.onSelectCatalogProfile(option)), i == 0 ? 8 : 6);
                    }
                }
            }
            hintBox.setVisibility(View.VISIBLE);
            return;
        }
        WearableProfile.UnsupportedInfo unsupported = WearableProfile.classifyUnsupported(trimmed, "");
        if (unsupported != null) {
            ui.add(hintBox, ui.mutedText(
                    "D 类 · 不支持安装表端：" + unsupported.reason() + " " + unsupported.alternatives(),
                    13f), 0);
            hintBox.setVisibility(View.VISIBLE);
            return;
        }
        WearableProfile matched = WearableProfile.fromLogMetadata(trimmed, "");
        if (matched != null) {
            String cat = switch (matched.category) {
                case ANDROID_WATCH_APK -> "A 类 · Watch APK";
                case VELA_FULL_DEFAULT -> "B 类 · 默认普通 RPK";
                case VELA_LITE_DEFAULT -> "C 类 · 默认 Lite RPK";
                default -> "D 类 · 不支持";
            };
            Button pick = ui.tonalButton(
                    "匹配：" + activity.getString(matched.label) + "（" + cat + "）›",
                    true,
                    () -> host.onSelectCatalogProfile(matched));
            ui.add(hintBox, pick, 0);
            hintBox.setVisibility(View.VISIBLE);
            return;
        }
        InstallerAutoDetector.TriageNotice ecoNotice =
                InstallerAutoDetector.describeEcosystemLookupHint(trimmed, host.isPhoneCompanionInstalled());
        if (ecoNotice != null) {
            ui.add(hintBox, ui.accentText(ecoNotice.headline(), 13.5f, true), 0);
            ui.add(hintBox, ui.mutedText(ecoNotice.body(), 12.8f), 4);
            if (!ecoNotice.actionLabel().isEmpty()) {
                ui.add(hintBox, ui.tonalButton(
                        ecoNotice.actionLabel() + " ›",
                        true,
                        () -> host.onAutoDetectTriagePrimaryAction(ecoNotice)), 8);
            }
            hintBox.setVisibility(View.VISIBLE);
            return;
        }
        hintBox.setVisibility(View.GONE);
    }

    private static View modelRow(Activity activity, InstallerUiKit ui, ModelChoice item, Runnable onClick) {
        WearableProfile profile = item.profile();
        String badge = switch (profile.target) {
            case WATCH -> activity.getString(R.string.watch_apk);
            case BAND_LITE -> activity.getString(R.string.lite_rpk);
            default -> activity.getString(R.string.full_rpk);
        };
        InstallerUiKit.PillTone tone = profile.unverified
                ? InstallerUiKit.PillTone.WARNING
                : (profile.isAndroidWatchApk() ? InstallerUiKit.PillTone.ACCENT : InstallerUiKit.PillTone.SUCCESS);
        return ui.navCell(
                activity.getString(item.titleRes()),
                activity.getString(item.subtitleRes()),
                badge,
                tone,
                onClick);
    }

    private static TextView sectionHeader(Activity activity, InstallerUiKit ui, int titleRes) {
        TextView header = ui.mutedText(activity.getString(titleRes), 12.5f);
        header.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        return header;
    }
}
