package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Model-first wearable device catalog replacing abstract RPK/APK package choices with real device
 * cards (including SPP V1 Xiaomi Smart Band 8 Pro & REDMI Watch 4), a quick-resume card for
 * remembered wearables, and friendly guidance for non-Vela / RTOS ecosystems.
 */
final class WearableCatalog {
    record ModelChoice(WearableProfile profile, int titleRes, int subtitleRes) {}

    record ResumeCandidate(WearableProfile profile, String endpointDetail, boolean activeInSession) {}

    interface Host {
        WearableProfile currentSelectedWearable();
        String currentBandAddressText();
        SharedPreferences deviceSettings();
        void onResumeCurrentOrSaved(WearableProfile profile, String endpointDetail, boolean activeInSession);
        void onClaimFromLog();
        void onPickPairedBluetooth();
        void onSearchNearbyBluetooth();
        void onSelectCatalogProfile(WearableProfile profile);
        int dp(int value);
        int insetColor();
        int borderColor();
        int textColor();
        int secondaryColor();
        int accentColor();
        int backgroundColor();
    }

    static final class Views {
        private final Host host;
        private final Activity activity;
        private final LinearLayout resumeCard;
        private final TextView resumeTitle;
        private final TextView resumeDetail;
        private ResumeCandidate latestResume;

        private Views(Activity activity, Host host, LinearLayout resumeCard,
                      TextView resumeTitle, TextView resumeDetail) {
            this.activity = activity;
            this.host = host;
            this.resumeCard = resumeCard;
            this.resumeTitle = resumeTitle;
            this.resumeDetail = resumeDetail;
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
            String pkgBadge = activity.getString(switch (latestResume.profile().target) {
                case BAND_LITE -> R.string.lite_rpk;
                case BAND -> R.string.full_rpk;
                default -> R.string.watch_apk;
            });
            resumeDetail.setText(detail.isEmpty() ? pkgBadge : pkgBadge + "  ·  " + detail);
            resumeCard.setVisibility(View.VISIBLE);
        }
    }

    private WearableCatalog() {}

    static List<ModelChoice> bandModels() {
        return List.of(
                new ModelChoice(WearableProfile.BAND_10_PRO, R.string.band_10_pro, R.string.catalog_badge_full_bt),
                new ModelChoice(WearableProfile.BAND_9_PRO, R.string.band_9_pro, R.string.catalog_badge_lite_bt),
                new ModelChoice(WearableProfile.BAND_8_PRO, R.string.band_8_pro, R.string.catalog_badge_lite_v1),
                new ModelChoice(WearableProfile.STRAIGHT_BAND, R.string.catalog_straight_band_short, R.string.catalog_badge_lite_bt)
        );
    }

    static List<ModelChoice> watchModels() {
        return List.of(
                new ModelChoice(WearableProfile.WATCH_5, R.string.watch_5, R.string.catalog_badge_watch_adb),
                new ModelChoice(WearableProfile.WATCH_S4, R.string.catalog_watch_s4_full, R.string.catalog_badge_lite_bt),
                new ModelChoice(WearableProfile.REDMI_WATCH_4, R.string.redmi_watch_4, R.string.catalog_badge_full_v1),
                new ModelChoice(WearableProfile.VELA_WATCH, R.string.vela_watch, R.string.catalog_badge_full_bt)
        );
    }

    /** Human-readable device models used when a Bluetooth/log MAC has an unrecognized custom nickname. */
    static List<ModelChoice> unrecognizedDeviceModelChoices() {
        return List.of(
                new ModelChoice(WearableProfile.BAND_8_PRO, R.string.band_8_pro, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.BAND_9_PRO, R.string.band_9_pro, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.STRAIGHT_BAND, R.string.straight_band, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.BAND_10_PRO, R.string.band_10_pro, R.string.choose_full_help),
                new ModelChoice(WearableProfile.REDMI_WATCH_4, R.string.redmi_watch_4, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_S4, R.string.watch_s4, R.string.choose_lite_help),
                new ModelChoice(WearableProfile.VELA_WATCH, R.string.vela_watch, R.string.choose_full_help),
                new ModelChoice(WearableProfile.WATCH_5, R.string.manual_watch, R.string.choose_watch_help)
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
        if (saved == WearableProfile.WATCH_5) {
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
        if (profile == WearableProfile.WATCH_5) {
            if (settings == null) return "";
            String ip = settings.getString("watchIp", "").trim();
            String port = settings.getString("watchPort", "").trim();
            return !ip.isEmpty() && !port.isEmpty() ? ip + ":" + port : ip;
        }
        String current = WearableLog.address(currentBandAddress);
        if (!current.isEmpty()) return current;
        if (settings == null) return "";
        return WearableLog.address(settings.getString("bandAddress:" + profile.name(), ""));
    }

    static Views build(Activity activity, LinearLayout container, LinearLayout feedbackSlot, Host host) {
        TextView heading = label(activity, activity.getString(R.string.wearable_product), 23, host.textColor(), true);
        heading.setAccessibilityHeading(true);
        add(container, heading, 0, host);
        add(container, label(activity, activity.getString(R.string.wearable_guide), 14, host.secondaryColor(), false), 6, host);

        // 1. Quick-resume card for remembered/current wearable
        LinearLayout resumeCard = vertical(activity);
        resumeCard.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));
        GradientDrawable resumeBg = rounded(host.insetColor(), 14, host);
        resumeBg.setStroke(host.dp(1), host.accentColor());
        resumeCard.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), resumeBg, null));
        TextView resumeTitle = label(activity, "", 15, host.accentColor(), true);
        TextView resumeDetail = label(activity, "", 13, host.secondaryColor(), false);
        add(resumeCard, resumeTitle, 0, host);
        add(resumeCard, resumeDetail, 3, host);
        resumeCard.setVisibility(View.GONE);
        add(container, resumeCard, 12, host);

        // 2. Recommended one-tap log auto-claim + Bluetooth shortcuts
        Button logClaimButton = primaryButton(activity, R.string.band_claim_from_log, host, host::onClaimFromLog);
        add(container, logClaimButton, 12, host);

        LinearLayout btRow = new LinearLayout(activity);
        addRowButton(activity, btRow, R.string.band_paired_devices, host, host::onPickPairedBluetooth);
        addRowButton(activity, btRow, R.string.band_nearby, host, host::onSearchNearbyBluetooth);
        add(container, btRow, 8, host);

        if (feedbackSlot != null) {
            add(container, feedbackSlot, 0, host);
        }

        // 3. Band model grid (2x2)
        add(container, sectionHeader(activity, R.string.catalog_section_bands, host), 16, host);
        List<ModelChoice> bands = bandModels();
        for (int i = 0; i < bands.size(); i += 2) {
            LinearLayout row = new LinearLayout(activity);
            ModelChoice left = bands.get(i);
            View leftCard = modelCard(activity, left, host, () -> host.onSelectCatalogProfile(left.profile()));
            row.addView(leftCard, new LinearLayout.LayoutParams(0, -2, 1));
            if (i + 1 < bands.size()) {
                ModelChoice right = bands.get(i + 1);
                View rightCard = modelCard(activity, right, host, () -> host.onSelectCatalogProfile(right.profile()));
                LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -2, 1);
                rightParams.setMarginStart(host.dp(8));
                row.addView(rightCard, rightParams);
            }
            add(container, row, 8, host);
        }

        // 4. Watch model cards
        add(container, sectionHeader(activity, R.string.catalog_section_watches, host), 16, host);
        List<ModelChoice> watches = watchModels();
        for (ModelChoice item : watches) {
            View card = modelCard(activity, item, host, () -> host.onSelectCatalogProfile(item.profile()));
            add(container, card, 8, host);
        }

        // 5. Non-Vela / RTOS Band 8 standard friendly triage & generic Vela manual fallback
        LinearLayout otherSection = vertical(activity);
        otherSection.setVisibility(View.GONE);
        Button otherToggle = outlineButton(activity,
                activity.getString(R.string.disclosure, activity.getString(R.string.catalog_other_ecosystems_toggle)),
                host, () -> otherSection.setVisibility(
                        otherSection.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        otherToggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        otherToggle.setPadding(host.dp(12), 0, host.dp(12), 0);
        add(container, otherToggle, 14, host);

        LinearLayout triageBox = vertical(activity);
        triageBox.setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(10));
        GradientDrawable triageBg = rounded(host.insetColor(), 12, host);
        triageBg.setStroke(host.dp(1), host.borderColor());
        triageBox.setBackground(triageBg);
        add(triageBox, label(activity, activity.getString(R.string.catalog_other_ecosystems_body),
                13, host.secondaryColor(), false), 0, host);
        add(otherSection, triageBox, 6, host);

        LinearLayout genericVelaRow = new LinearLayout(activity);
        addRowButton(activity, genericVelaRow, R.string.catalog_generic_lite_rpk, host,
                () -> host.onSelectCatalogProfile(WearableProfile.MANUAL_LITE));
        addRowButton(activity, genericVelaRow, R.string.catalog_generic_full_rpk, host,
                () -> host.onSelectCatalogProfile(WearableProfile.MANUAL_FULL));
        add(otherSection, genericVelaRow, 8, host);
        add(container, otherSection, 0, host);

        Views views = new Views(activity, host, resumeCard, resumeTitle, resumeDetail);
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

    private static View modelCard(Activity activity, ModelChoice item, Host host, Runnable onClick) {
        LinearLayout card = vertical(activity);
        card.setPadding(host.dp(13), host.dp(11), host.dp(13), host.dp(11));
        GradientDrawable bg = rounded(host.insetColor(), 13, host);
        bg.setStroke(host.dp(1), host.borderColor());
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), bg, null));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> onClick.run());
        TextView title = label(activity, activity.getString(item.titleRes()), 15, host.textColor(), true);
        TextView badge = label(activity, activity.getString(item.subtitleRes()), 12, host.accentColor(), false);
        add(card, title, 0, host);
        add(card, badge, 4, host);
        return card;
    }

    private static TextView sectionHeader(Activity activity, int titleRes, Host host) {
        return label(activity, activity.getString(titleRes), 13, host.secondaryColor(), true);
    }

    private static Button primaryButton(Activity activity, int textRes, Host host, Runnable action) {
        Button button = new Button(activity);
        button.setText(textRes);
        button.setAllCaps(false);
        button.setMinHeight(host.dp(48));
        button.setMinimumHeight(host.dp(48));
        button.setElevation(0);
        button.setStateListAnimator(null);
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        android.graphics.drawable.StateListDrawable fill = new android.graphics.drawable.StateListDrawable();
        fill.addState(states[0], rounded(0xff354b46, 14, host));
        fill.addState(states[1], rounded(host.accentColor(), 14, host));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x26000000), fill, null));
        button.setTextColor(new ColorStateList(states, new int[]{host.secondaryColor(), host.backgroundColor()}));
        button.setTypeface(null, Typeface.BOLD);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private static Button outlineButton(Activity activity, String text, Host host, Runnable action) {
        Button button = new Button(activity);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinHeight(host.dp(46));
        button.setMinimumHeight(host.dp(46));
        button.setElevation(0);
        button.setStateListAnimator(null);
        GradientDrawable outline = rounded(host.insetColor(), 12, host);
        outline.setStroke(host.dp(1), host.borderColor());
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2275dcc2), outline, null));
        button.setTextColor(host.textColor());
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private static void addRowButton(Activity activity, LinearLayout row, int textRes, Host host, Runnable action) {
        Button button = outlineButton(activity, activity.getString(textRes), host, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() != 0) params.setMarginStart(host.dp(6));
        row.addView(button, params);
    }

    private static LinearLayout vertical(Activity activity) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static TextView label(Activity activity, String text, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    private static GradientDrawable rounded(int color, int radiusDp, Host host) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(host.dp(radiusDp));
        return drawable;
    }

    private static void add(LinearLayout parent, View child, int topMarginDp, Host host) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = host.dp(topMarginDp);
        parent.addView(child, params);
    }
}
