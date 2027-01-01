package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Unified "我的车库" (My Garage) bottom-sheet & quick-switch UI controller serving both the Phone
 * Cockpit (top title tap, capsule bar, unbound/official-card standalone fleet strip) and Settings.
 *
 * <p>Designed to Xiaomi HyperOS / MIUIX bottom-sheet standards:
 * <ul>
 *   <li>True 28dp frosted-glass bottom-sheet presentation (always decorated via {@link ThemeDialogs});</li>
 *   <li>Card-first direct interaction: tap an inactive vehicle card to switch immediately ("设为当前车"),
 *       tap the active card or trailing settings chip to open its clean per-vehicle settings sheet;</li>
 *   <li>Real brand logo squircle avatars paired with four-wheel / two-wheel category tags;</li>
 *   <li>3-tier {@link VehicleIdentityAnchor} anti-crossover badges, switch confirmation, and mismatch fuse.</li>
 * </ul>
 */
final class VehicleGarageController {
    static final int CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST =
            MainActivityRequestCodes.CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST;

    static final String GARAGE_TITLE = "我的车库";
    static final int GARAGE_SHEET_TOP_PADDING_DP = 4;

    interface Host {
        void switchToVehicle(String vehicleId);
        void openBrandCenterForNewVehicle();
        void openBrandCenterForActiveVehicle();
        void openCustomImageAndDialStudioForVehicle(String vehicleId);
        void bindOrRebindWidgetForVehicle(String vehicleId);
        Drawable brandIcon(BrandConfig brand);
        void onGarageStateMutated(boolean brandChanged);
        void toast(String message);
    }

    record GarageVehicleCardModel(
            String vehicleId,
            String brandId,
            String brandDisplayName,
            String packBadgeText,
            VehicleType vehicleType,
            String categoryLabel,
            String displayName,
            boolean active,
            boolean primaryDefault,
            boolean primaryLocked,
            boolean widgetBound,
            int appWidgetId,
            boolean armed,
            boolean hasCustomImage,
            String telemetrySummary,
            VehicleIdentityAnchor.ProtectionDescriptor protection,
            String anchorSummary,
            boolean wearVisible,
            boolean canMoveUp,
            boolean canMoveDown,
            boolean canDelete) {

        GarageVehicleCardModel(
                String vehicleId,
                String brandId,
                String brandDisplayName,
                String packBadgeText,
                VehicleType vehicleType,
                String categoryLabel,
                String displayName,
                boolean active,
                boolean primaryDefault,
                boolean primaryLocked,
                boolean widgetBound,
                int appWidgetId,
                boolean armed,
                boolean hasCustomImage,
                String telemetrySummary,
                VehicleIdentityAnchor.ProtectionDescriptor protection,
                String anchorSummary,
                boolean canMoveUp,
                boolean canMoveDown,
                boolean canDelete) {
            this(
                    vehicleId,
                    brandId,
                    brandDisplayName,
                    packBadgeText,
                    vehicleType,
                    categoryLabel,
                    displayName,
                    active,
                    primaryDefault,
                    primaryLocked,
                    widgetBound,
                    appWidgetId,
                    armed,
                    hasCustomImage,
                    telemetrySummary,
                    protection,
                    anchorSummary,
                    true,
                    canMoveUp,
                    canMoveDown,
                    canDelete);
        }

        /**
         * Concise single-line subtitle for the main "我的车库" vehicle card (zero widget-ID jargon
         * or orphan character wrapping).
         */
        String cardSubtitleText() {
            String prefix = vehicleType.isTwoWheel()
                    ? ("两轮 · " + brandDisplayName)
                    : brandDisplayName;
            if (!widgetBound) {
                return prefix + " · 待绑定官方小组件";
            }
            if (!telemetrySummary.isEmpty() && !"车况待同步".equals(telemetrySummary)) {
                return prefix + " · " + telemetrySummary;
            }
            return prefix + " · " + (armed ? "已授权车控" : "未开启车控");
        }

        /**
         * Detailed per-vehicle isolation summary shown inside the secondary "车辆设置" sheet.
         */
        String bindingSummaryText() {
            String widgetText = widgetBound
                    ? (armed ? "已授权车控" : "小组件已绑 · 未授权")
                    : "待绑定小组件";
            String imgText = hasCustomImage ? " · 专属车图" : "";
            return categoryLabel + " · " + brandDisplayName + " · " + widgetText + imgText;
        }

        /**
         * Concise status badge for the main card header without redundant "当前车 · ★ 主车" on single-car garages.
         */
        String primaryBadgeForTotal(int totalCount) {
            List<String> tags = new ArrayList<>(2);
            if (totalCount <= 1) {
                if (primaryLocked) tags.add("主车·已锁");
                else if (active) tags.add("使用中");
            } else {
                if (active) tags.add("当前");
                if (primaryLocked) tags.add("锁主车");
                else if (primaryDefault) tags.add("主车");
            }
            if (protection != null && !protection.shortBadge().isEmpty()) {
                tags.add(protection.shortBadge());
            }
            return String.join(" · ", tags);
        }
    }

    record GarageOverviewModel(
            int totalCount,
            int carCount,
            int twoWheelCount,
            String activeVehicleId,
            String lockedPrimaryName,
            String headerSubtitle,
            String settingsRowSubtitle,
            List<GarageVehicleCardModel> vehicles) {}

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Host host;

    private LinearLayout standaloneStripRoot;
    private LinearLayout standaloneCapsuleRow;
    private TextView standaloneManageBtn;
    private List<PhoneCockpitCard.FleetCapsuleModel> lastStandaloneCapsules = List.of();
    private AlertDialog activeGarageDialog;
    private ThemeStyles.Palette activePalette;

    VehicleGarageController(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Host host) {
        this.activity = Objects.requireNonNull(activity, "activity");
        this.app = Objects.requireNonNull(app, "app");
        this.dialogs = Objects.requireNonNull(dialogs, "dialogs");
        this.ui = Objects.requireNonNull(ui, "ui");
        this.host = Objects.requireNonNull(host, "host");
    }

    // --- Pure JVM-Testable Compilers & Policy Helpers ---

    static boolean shouldShowStandaloneFleetStrip(int boundVehicleCount, boolean showingNativeCockpit) {
        return boundVehicleCount >= 2 && !showingNativeCockpit;
    }

    static boolean shouldShowStandaloneAntiCrossoverBanner(
            boolean hasBoundCard,
            boolean showingNativeCockpit,
            VehicleIdentityAnchor.Evaluation eval) {
        return hasBoundCard && !showingNativeCockpit && eval != null && !eval.allowRemoteControl();
    }

    static String formatStandaloneAntiCrossoverBanner(VehicleIdentityAnchor.Evaluation eval) {
        if (eval == null || eval.allowRemoteControl()) return "";
        String prefix = eval.verdict() == VehicleIdentityAnchor.VerdictKind.FREEZE_MISMATCHED_VEHICLE
                ? "防串车熔断保护 · "
                : "同品牌双车护栏 · ";
        return prefix + eval.userPrompt();
    }

    static String suggestNewVehicleDisplayName(BrandConfig targetBrand, List<VehicleProfile> existingVehicles) {
        if (targetBrand == null) return GarageApp.DEFAULT_VEHICLE_NAME;
        int sameBrandCount = 0;
        if (existingVehicles != null) {
            for (VehicleProfile p : existingVehicles) {
                if (p != null && targetBrand.id.equals(p.brandId())) {
                    sameBrandCount++;
                }
            }
        }
        String raw = sameBrandCount == 0 ? targetBrand.name : (targetBrand.name + " " + (sameBrandCount + 1));
        return GarageApp.normalizeVehicleName(raw);
    }

    static GarageOverviewModel compileOverview(
            List<VehicleProfile> vehicles,
            String activeVehicleId,
            boolean liveActiveArmed,
            VehicleStatus liveActiveReading,
            VehicleIdentityAnchor.Evaluation activeAntiCrossover,
            Function<String, BrandConfig> brandLookup,
            Function<String, VehicleStatus> cachedReadingLookup,
            Predicate<VehicleProfile> customImageLookup,
            Function<VehicleProfile, VehicleIdentityAnchor.ProtectionDescriptor> protectionLookup) {
        List<VehicleProfile> safeList = vehicles == null ? List.of() : vehicles;
        int total = safeList.size();
        int carCount = 0;
        int twoWheelCount = 0;
        String activeName = "";
        String lockedName = "";
        boolean allowLiveReading = activeAntiCrossover == null || activeAntiCrossover.allowCacheWrite();

        List<GarageVehicleCardModel> cards = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            VehicleProfile v = safeList.get(i);
            if (v == null) continue;
            if (v.vehicleType().isTwoWheel()) twoWheelCount++;
            else carCount++;

            boolean isActive = v.vehicleId().equals(activeVehicleId) || (activeVehicleId.isEmpty() && i == 0);
            if (isActive) activeName = v.displayName();
            if (v.primaryLocked()) lockedName = v.displayName();

            BrandConfig b = brandLookup == null ? BrandConfig.fromId(v.brandId()) : brandLookup.apply(v.brandId());
            if (b == null) b = BrandConfig.GALAXY;
            String packBadge = (b.external() && b.pack != null)
                    ? ("在线包 v" + b.pack.version())
                    : "内置";
            String categoryLabel = v.vehicleType().isTwoWheel() ? "两轮电动车" : "四轮汽车";
            boolean effectiveArmed = isActive ? liveActiveArmed : v.armed();
            boolean hasCustomImg = customImageLookup != null && customImageLookup.test(v);

            VehicleStatus st = (isActive && allowLiveReading
                    && liveActiveReading != null && liveActiveReading.updatedAt() > 0L)
                    ? liveActiveReading
                    : (cachedReadingLookup != null ? cachedReadingLookup.apply(v.vehicleId()) : VehicleStatus.EMPTY);
            String telemetry = formatTelemetryLine(st, v.vehicleType(), b.usesFuelTwoWheelPresentation(st));
            VehicleIdentityAnchor.ProtectionDescriptor prot = protectionLookup != null
                    ? protectionLookup.apply(v)
                    : VehicleIdentityAnchor.describeProtection(
                            v, total, 1, false, false, isActive ? activeAntiCrossover : null, b.appName);

            cards.add(new GarageVehicleCardModel(
                    v.vehicleId(),
                    v.brandId(),
                    b.name,
                    packBadge,
                    v.vehicleType(),
                    categoryLabel,
                    v.displayName(),
                    isActive,
                    v.primaryDefault(),
                    v.primaryLocked(),
                    v.hasBoundWidget(),
                    v.appWidgetId(),
                    effectiveArmed,
                    hasCustomImg,
                    telemetry,
                    prot,
                    v.identityAnchor().anchorSummary(),
                    v.wearVisible(),
                    i > 0,
                    i < total - 1,
                    total >= 2));
        }

        String breakdown = buildCategoryBreakdown(carCount, twoWheelCount);
        String headerSub;
        String settingsSub;
        if (cards.isEmpty()) {
            headerSub = "支持同时添加四轮汽车与两轮电动车";
            settingsSub = "未添加车辆 · 点击添加爱车";
        } else if (cards.size() == 1) {
            GarageVehicleCardModel only = cards.get(0);
            String statePart = !only.widgetBound()
                    ? "待绑小组件"
                    : (only.armed() ? "已授权" : "未开启车控");
            String lockNote = only.primaryLocked() ? " · 锁主车" : "";
            headerSub = "支持混绑多辆汽车与两轮电动车 · 切车不撤防";
            settingsSub = only.displayName() + " · " + only.brandDisplayName() + " · " + statePart + lockNote;
        } else {
            String lockPart = !lockedName.isEmpty() ? (" · 锁主车：" + lockedName) : "";
            headerSub = "共 " + cards.size() + " 辆（" + breakdown + "）· 点选即切，切车不撤防";
            settingsSub = "当前：" + activeName + " · 共 " + cards.size() + " 辆（" + breakdown + "）" + lockPart;
        }

        return new GarageOverviewModel(
                cards.size(),
                carCount,
                twoWheelCount,
                activeVehicleId,
                lockedName,
                headerSub,
                settingsSub,
                List.copyOf(cards));
    }

    private static String buildCategoryBreakdown(int carCount, int twoWheelCount) {
        if (carCount > 0 && twoWheelCount > 0) {
            return carCount + " 汽车 / " + twoWheelCount + " 两轮";
        }
        if (twoWheelCount > 0) {
            return twoWheelCount + " 两轮";
        }
        return carCount + " 汽车";
    }

    private static String formatTelemetryLine(VehicleStatus st, VehicleType type, boolean pureFuelTwoWheel) {
        if (st == null) return "车况待同步";
        List<String> parts = new ArrayList<>(3);
        if (st.electricPercent() != null) {
            parts.add("电量 " + st.electricPercent() + "%");
        } else if (pureFuelTwoWheel && st.fuelPercent() != null) {
            parts.add("油量 " + st.fuelPercent() + "%");
        }
        if (st.electricKm() != null) {
            parts.add(st.electricKm() + " km");
        } else if (st.totalKm() != null) {
            parts.add(st.totalKm() + " km");
        } else if ((!type.isTwoWheel() || pureFuelTwoWheel) && st.fuelKm() != null) {
            parts.add("油 " + st.fuelKm() + " km");
        }
        if (parts.isEmpty() && st.motion() != null && !st.motion().trim().isEmpty()) {
            parts.add(st.motion().trim());
        }
        if (parts.isEmpty()) return "车况待同步";
        return String.join(" · ", parts);
    }

    GarageOverviewModel currentOverview() {
        List<VehicleProfile> list = app.boundVehicles();
        VehicleStatus live = app.widgets == null ? VehicleStatus.EMPTY : app.widgets.read();
        VehicleIdentityAnchor.Evaluation activeEval = app.evaluateActiveAntiCrossover();
        CustomCarImageStore imgStore = app.customCarImages();
        return compileOverview(
                list,
                app.activeVehicleId(),
                app.isArmed(),
                live,
                activeEval,
                app::findBrandConfigById,
                id -> app.vehicleProfiles() == null
                        ? VehicleStatus.EMPTY
                        : app.vehicleProfiles().readCachedVehicleStatus(id),
                v -> imgStore != null && imgStore.hasCustomImageForVehicle(v.vehicleId(), v.brandId()),
                app::describeVehicleProtection);
    }

    // --- Standalone Fleet Strip (Shown when >= 2 vehicles & Native Cockpit is hidden) ---

    View buildStandaloneFleetStrip() {
        standaloneStripRoot = ui.column();
        standaloneStripRoot.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9));
        standaloneStripRoot.setVisibility(View.GONE);
        ui.bindSurface(standaloneStripRoot, PhoneUiKit.PANEL, 18);

        LinearLayout row = ui.row();
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        standaloneCapsuleRow = ui.row();
        scroll.addView(standaloneCapsuleRow, new HorizontalScrollView.LayoutParams(-2, -2));
        row.addView(scroll, new LinearLayout.LayoutParams(0, -2, 1f));

        standaloneManageBtn = new TextView(activity);
        standaloneManageBtn.setText("车库");
        standaloneManageBtn.setTextSize(12f);
        standaloneManageBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        standaloneManageBtn.setPadding(ui.dp(11), ui.dp(5), ui.dp(11), ui.dp(5));
        standaloneManageBtn.setFocusable(true);
        standaloneManageBtn.setContentDescription("打开" + GARAGE_TITLE);
        HandheldMotion.attachSpringPress(standaloneManageBtn);
        standaloneManageBtn.setOnClickListener(v -> showGarageManagerDialog());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
        btnLp.setMarginStart(ui.dp(8));
        row.addView(standaloneManageBtn, btnLp);

        standaloneStripRoot.addView(row, new LinearLayout.LayoutParams(-1, -2));
        ui.themeStyles().bind(standaloneManageBtn, (view, palette) -> {
            this.activePalette = palette;
            ((TextView) view).setTextColor(PhoneUiKit.foreground(PhoneUiKit.MINT, palette));
            view.setBackground(ui.rounded(PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette), 12));
            populateStandaloneCapsules(resolvedPalette());
        });
        return standaloneStripRoot;
    }

    void renderStandaloneFleetStrip(List<PhoneCockpitCard.FleetCapsuleModel> capsules, boolean visible) {
        if (standaloneStripRoot == null) return;
        this.lastStandaloneCapsules = capsules == null ? List.of() : capsules;
        if (!visible || this.lastStandaloneCapsules.size() < 2) {
            standaloneStripRoot.setVisibility(View.GONE);
            return;
        }
        standaloneStripRoot.setVisibility(View.VISIBLE);
        populateStandaloneCapsules(resolvedPalette());
    }

    private void populateStandaloneCapsules(ThemeStyles.Palette palette) {
        if (standaloneCapsuleRow == null) return;
        standaloneCapsuleRow.removeAllViews();
        int mintFg = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
        int inkFg = PhoneUiKit.foreground(PhoneUiKit.INK, palette);
        for (int i = 0; i < lastStandaloneCapsules.size(); i++) {
            PhoneCockpitCard.FleetCapsuleModel cap = lastStandaloneCapsules.get(i);
            LinearLayout pill = ui.row();
            pill.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
            int fill = cap.active()
                    ? PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette)
                    : PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
            int stroke = cap.active() ? ((mintFg & 0x00ffffff) | 0x42000000) : 0;
            pill.setBackground(ui.squircle(fill, stroke, 14));
            pill.setFocusable(true);
            HandheldMotion.attachSpringPress(pill);

            int fg = cap.active() ? mintFg : inkFg;
            PhoneCockpitCard.CategoryGlyphView glyph =
                    new PhoneCockpitCard.CategoryGlyphView(activity, cap.vehicleType(), fg);
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
            gLp.setMarginEnd(ui.dp(5));
            pill.addView(glyph, gLp);

            TextView label = new TextView(activity);
            String badgeSuffix = cap.antiCrossoverBadge().isEmpty() ? "" : (" · " + cap.antiCrossoverBadge());
            label.setText(cap.displayName() + cap.primarySuffixText() + badgeSuffix);
            label.setSingleLine(true);
            label.setTextSize(12f);
            label.setTypeface(Typeface.DEFAULT, cap.active() ? Typeface.BOLD : Typeface.NORMAL);
            label.setTextColor(fg);
            pill.addView(label, new LinearLayout.LayoutParams(-2, -2));

            pill.setOnClickListener(v -> {
                if (cap.active()) showGarageManagerDialog();
                else host.switchToVehicle(cap.vehicleId());
            });
            pill.setOnLongClickListener(v -> {
                showEditVehicleDialog(cap.vehicleId());
                return true;
            });

            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) pLp.setMarginStart(ui.dp(6));
            standaloneCapsuleRow.addView(pill, pLp);
        }
    }

    // --- Main "我的车库" HyperOS Bottom Sheet ---

    void showGarageManagerDialog() {
        dismissActiveGarageDialog();
        GarageOverviewModel overview = currentOverview();
        ThemeStyles.Palette palette = resolvedPalette();

        // Top drag handle is injected by ThemeDialogs.buildHandleOnlyView() for titleless bottom sheets.
        LinearLayout sheet = ui.column();
        int topPaddingDp = dialogs.isMiuixBottomSheetEnabled() ? GARAGE_SHEET_TOP_PADDING_DP : 16;
        sheet.setPadding(ui.dp(20), ui.dp(topPaddingDp), ui.dp(20), ui.dp(20));

        // 1. Clean Header Row: "我的车库" + single-line subtitle on left, sleek "＋ 添加" pill on right
        LinearLayout headerRow = ui.row();
        LinearLayout titleCol = ui.column();
        TextView heading = ui.text(GARAGE_TITLE, 20, PhoneUiKit.INK, true);
        heading.setAccessibilityHeading(true);
        ui.add(titleCol, heading, 0);
        TextView subHeading = ui.text(overview.headerSubtitle(), 12, PhoneUiKit.MUTED, false);
        subHeading.setSingleLine(true);
        subHeading.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(titleCol, subHeading, 2);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView addPill = buildAccentPill("＋ 添加", true, () -> {
            dismissActiveGarageDialog();
            showAddVehicleEntryChoice();
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, ui.dp(36));
        addLp.setMarginStart(ui.dp(12));
        headerRow.addView(addPill, addLp);
        sheet.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

        // 2. Scrollable Vehicle Cards List (bounded to 54% screen height so 1-3 cars hug tightly and 4+ scroll)
        int maxListHeightPx = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.54f);
        ScrollView scroll = new ScrollView(dialogs.context()) {
            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int cappedHeightSpec = MeasureSpec.makeMeasureSpec(maxListHeightPx, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, cappedHeightSpec);
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout listCol = ui.column();
        listCol.setPadding(0, ui.dp(14), 0, ui.dp(2));
        for (int i = 0; i < overview.vehicles().size(); i++) {
            GarageVehicleCardModel item = overview.vehicles().get(i);
            ui.add(listCol, buildVehicleRowCard(item, overview.totalCount(), palette), i == 0 ? 0 : 10);
        }
        scroll.addView(listCol, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        AlertDialog dialog = dialogs.builder()
                .setView(sheet)
                .show();
        dialog.setOnDismissListener(d -> {
            if (activeGarageDialog == d) activeGarageDialog = null;
        });
        activeGarageDialog = dialog;
    }

    private View buildVehicleRowCard(GarageVehicleCardModel item, int totalCount, ThemeStyles.Palette palette) {
        LinearLayout card = ui.row();
        card.setPadding(ui.dp(13), ui.dp(13), ui.dp(13), ui.dp(13));
        card.setFocusable(true);

        ui.themeStyles().bind(card, (v, pal) -> {
            int fill = PhoneUiKit.surfaceColor(
                    item.active() ? PhoneUiKit.PRIMARY_CONTROL : PhoneUiKit.CONTROL, pal);
            int mint = PhoneUiKit.foreground(PhoneUiKit.MINT, pal);
            int stroke = item.active() ? ((mint & 0x00FFFFFF) | 0x45000000) : 0;
            v.setBackground(ui.squircle(fill, stroke, 18));
        });
        HandheldMotion.attachSpringPress(card);

        // Left: Official Brand Icon inside a crisp 44dp squircle avatar
        BrandConfig itemBrand = app.findBrandConfigById(item.brandId());
        View avatar = buildBrandAvatar(itemBrand, item.vehicleType(), 44);
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        avatarLp.setMarginEnd(ui.dp(12));
        card.addView(avatar, avatarLp);

        // Center: Clean 2-line hierarchy (Title + badge pill on row 1, clean telemetry on row 2)
        LinearLayout center = ui.column();
        LinearLayout titleLine = ui.row();
        TextView nameView = ui.text(item.displayName(), 16, PhoneUiKit.INK, true);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(-2, -2);
        nameLp.weight = 0f;
        titleLine.addView(nameView, nameLp);

        String badgeText = item.primaryBadgeForTotal(totalCount);
        if (!badgeText.isEmpty()) {
            TextView badge = new TextView(dialogs.context());
            badge.setText(badgeText);
            badge.setSingleLine(true);
            badge.setTextSize(10.5f);
            badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            badge.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
            boolean warn = item.protection() != null && item.protection().warning();
            ui.themeStyles().bind(badge, (v, pal) -> {
                boolean isDay = pal == ThemeStyles.DAY;
                if (warn) {
                    v.setBackground(ui.rounded(isDay ? 0xFFFFE0B3 : 0xFF492810, 8));
                    ((TextView) v).setTextColor(isDay ? 0xFF8D4B13 : 0xFFFFBD69);
                } else {
                    int mint = PhoneUiKit.foreground(PhoneUiKit.MINT, pal);
                    int pillBg = isDay ? 0x1A256FF0 : 0x26599CFF;
                    v.setBackground(ui.rounded(pillBg, 8));
                    ((TextView) v).setTextColor(mint);
                }
            });
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.setMarginStart(ui.dp(7));
            titleLine.addView(badge, badgeLp);
        }
        ui.add(center, titleLine, 0);

        TextView subLine = ui.text(item.cardSubtitleText(), 12, PhoneUiKit.MUTED, false);
        subLine.setSingleLine(true);
        subLine.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(center, subLine, 3);

        if (item.protection() != null && item.protection().warning()) {
            TextView warnLine = ui.text(item.protection().statusTitle() + " · 点击处理", 11, PhoneUiKit.INK, true);
            warnLine.setSingleLine(true);
            warnLine.setEllipsize(TextUtils.TruncateAt.END);
            ui.themeStyles().bind(warnLine, (v, pal) ->
                    ((TextView) v).setTextColor(pal == ThemeStyles.DAY ? 0xFFB45309 : 0xFFFFBD69));
            ui.add(center, warnLine, 2);
        }

        card.addView(center, new LinearLayout.LayoutParams(0, -2, 1f));

        // Right: Effortless trailing action chips
        LinearLayout trailing = ui.row();
        if (!item.active()) {
            TextView switchPill = buildAccentPill("切换", false, () -> {
                dismissActiveGarageDialog();
                host.switchToVehicle(item.vehicleId());
            });
            trailing.addView(switchPill, new LinearLayout.LayoutParams(-2, ui.dp(32)));

            TextView moreChip = buildNeutralChip("···", "编辑" + item.displayName(), () -> {
                dismissActiveGarageDialog();
                showEditVehicleDialog(item.vehicleId());
            });
            LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
            moreLp.setMarginStart(ui.dp(6));
            trailing.addView(moreChip, moreLp);

            card.setOnClickListener(v -> {
                dismissActiveGarageDialog();
                host.switchToVehicle(item.vehicleId());
            });
        } else {
            TextView editChip = buildNeutralChip("设置 ›", "设置" + item.displayName(), () -> {
                dismissActiveGarageDialog();
                showEditVehicleDialog(item.vehicleId());
            });
            editChip.setPadding(ui.dp(11), 0, ui.dp(10), 0);
            trailing.addView(editChip, new LinearLayout.LayoutParams(-2, ui.dp(32)));

            card.setOnClickListener(v -> {
                dismissActiveGarageDialog();
                if (item.protection() != null && item.protection().warning()) {
                    showAntiCrossoverDialog(false);
                } else {
                    showEditVehicleDialog(item.vehicleId());
                }
            });
        }

        card.setOnLongClickListener(v -> {
            dismissActiveGarageDialog();
            showEditVehicleDialog(item.vehicleId());
            return true;
        });

        LinearLayout.LayoutParams trailLp = new LinearLayout.LayoutParams(-2, -2);
        trailLp.setMarginStart(ui.dp(8));
        card.addView(trailing, trailLp);
        return card;
    }

    private View buildBrandAvatar(BrandConfig brand, VehicleType type, int boxSizeDp) {
        FrameLayout frame = new FrameLayout(dialogs.context());
        ui.themeStyles().bind(frame, (v, pal) -> {
            boolean isDay = pal == ThemeStyles.DAY;
            int bg = isDay ? 0xFFFFFFFF : 0x24FFFFFF;
            v.setBackground(ui.squircle(bg, isDay ? 0x1211141C : 0x18FFFFFF, 13));
        });
        Drawable icon = brand == null ? null : host.brandIcon(brand);
        if (icon != null) {
            ImageView img = new ImageView(dialogs.context());
            img.setImageDrawable(icon);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int iconPx = ui.dp(Math.round(boxSizeDp * 0.64f));
            frame.addView(img, new FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER));
        } else {
            int fg = PhoneUiKit.foreground(PhoneUiKit.MINT, resolvedPalette());
            PhoneCockpitCard.CategoryGlyphView glyph =
                    new PhoneCockpitCard.CategoryGlyphView(activity, type, fg);
            int gPx = ui.dp(Math.round(boxSizeDp * 0.52f));
            frame.addView(glyph, new FrameLayout.LayoutParams(gPx, gPx, Gravity.CENTER));
        }
        return frame;
    }

    private TextView buildAccentPill(String text, boolean solidAccent, Runnable onClick) {
        TextView pill = new TextView(dialogs.context());
        pill.setText(text);
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setTextSize(12.5f);
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setPadding(ui.dp(13), 0, ui.dp(13), 0);
        pill.setFocusable(true);
        ui.themeStyles().bind(pill, (v, pal) -> {
            int mint = PhoneUiKit.foreground(PhoneUiKit.MINT, pal);
            if (solidAccent) {
                v.setBackground(ui.rounded(mint, 18));
                ((TextView) v).setTextColor(0xFFFFFFFF);
            } else {
                boolean isDay = pal == ThemeStyles.DAY;
                v.setBackground(ui.rounded(isDay ? 0x1F256FF0 : 0x2E599CFF, 16));
                ((TextView) v).setTextColor(mint);
            }
        });
        HandheldMotion.attachSpringPress(pill);
        pill.setOnClickListener(v -> onClick.run());
        return pill;
    }

    private TextView buildNeutralChip(String text, String contentDesc, Runnable onClick) {
        TextView chip = new TextView(dialogs.context());
        chip.setText(text);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setTextSize(12f);
        chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        chip.setContentDescription(contentDesc);
        chip.setFocusable(true);
        ui.themeStyles().bind(chip, (v, pal) -> {
            boolean isDay = pal == ThemeStyles.DAY;
            v.setBackground(ui.rounded(isDay ? 0x1411141C : 0x22FFFFFF, 16));
            ((TextView) v).setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, pal));
        });
        HandheldMotion.attachSpringPress(chip);
        chip.setOnClickListener(v -> onClick.run());
        return chip;
    }

    // --- Add Vehicle Choice Sheet (Eliminates cramped 2-line top buttons!) ---

    private void showAddVehicleEntryChoice() {
        if (app.needsBrandSelection()) {
            host.openBrandCenterForNewVehicle();
            return;
        }
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(18));

        final AlertDialog[] holder = new AlertDialog[1];
        ui.add(box, buildSheetActionRow(
                "添加其他品牌车辆",
                "从品牌中心选择四轮汽车或两轮电动车",
                () -> {
                    if (holder[0] != null) holder[0].dismiss();
                    host.openBrandCenterForNewVehicle();
                }), 0);

        ui.add(box, buildSheetActionRow(
                "再添一辆" + app.brand.name,
                "同品牌第二辆车独立建档，自动开启防串车保护",
                () -> {
                    if (holder[0] != null) holder[0].dismiss();
                    showAddVehicleDialog(app.brand);
                }), 10);

        holder[0] = dialogs.builder()
                .setTitle("添加爱车")
                .setView(box)
                .show();
    }

    private View buildSheetActionRow(String title, String subtitle, Runnable onClick) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13));
        row.setFocusable(true);
        ui.bindSurface(row, PhoneUiKit.CONTROL, 16);
        HandheldMotion.attachSpringPress(row);

        LinearLayout copy = ui.column();
        ui.add(copy, ui.text(title, 15, PhoneUiKit.INK, true), 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            ui.add(copy, ui.text(subtitle, 12, PhoneUiKit.MUTED, false), 2);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chevron = ui.text("›", 20, PhoneUiKit.MUTED, false);
        chevron.setPaddingRelative(ui.dp(10), 0, 0, 0);
        row.addView(chevron, new LinearLayout.LayoutParams(-2, -2));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    // --- Add New Vehicle Details Sheet ---

    void showAddVehicleDialog(BrandConfig targetBrand) {
        if (targetBrand == null) return;
        List<VehicleProfile> existingAll = app.boundVehicles();
        List<VehicleProfile> existingSameBrand = app.boundVehiclesForBrand(targetBrand.id);
        boolean isAdditionalSameBrand = !existingSameBrand.isEmpty();

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        LinearLayout brandCard = ui.row();
        brandCard.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));
        ui.bindSurface(brandCard, PhoneUiKit.CONTROL, 16);
        View avatar = buildBrandAvatar(targetBrand, targetBrand.vehicleType(), 40);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
        aLp.setMarginEnd(ui.dp(11));
        brandCard.addView(avatar, aLp);

        LinearLayout brandCopy = ui.column();
        String catText = targetBrand.isTwoWheel() ? "两轮电动车" : "四轮汽车";
        ui.add(brandCopy, ui.text(targetBrand.name, 15, PhoneUiKit.INK, true), 0);
        ui.add(brandCopy, ui.text(catText + (isAdditionalSameBrand
                ? (" · 同品牌第 " + (existingSameBrand.size() + 1) + " 辆（独立档案与防串车保护）")
                : " · 独立档案（切车不撤防）"), 12, PhoneUiKit.MUTED, false), 2);
        brandCard.addView(brandCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        ui.add(box, brandCard, 0);

        ui.add(box, ui.text("爱车名称", 13, PhoneUiKit.MUTED, true), 14);
        EditText nameInput = createVehicleNameInput(suggestNewVehicleDisplayName(targetBrand, existingAll));
        ui.add(box, nameInput, 6);

        CheckBox lockPrimaryCheck = new CheckBox(dialogs.context());
        lockPrimaryCheck.setText("设为默认主车并锁定");
        lockPrimaryCheck.setTextSize(13.5f);
        lockPrimaryCheck.setChecked(existingAll.isEmpty());
        ui.themeStyles().bind(lockPrimaryCheck,
                (v, palette) -> ((CheckBox) v).setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette)));
        ui.add(box, lockPrimaryCheck, 8);

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle((isAdditionalSameBrand ? "再添一辆" : "添加") + targetBrand.name)
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("添加并切换", (d, w) -> {
                    String rawName = nameInput.getText() == null ? "" : nameInput.getText().toString();
                    boolean lockPrimary = lockPrimaryCheck.isChecked();
                    String prevBrandId = app.brand.id;
                    VehicleProfile created = app.addNewVehicleForBrand(targetBrand, rawName, lockPrimary);
                    if (created != null) {
                        host.toast("已添加「" + created.displayName() + "」，请绑定对应官方小组件");
                        host.onGarageStateMutated(!prevBrandId.equals(app.brand.id));
                    }
                });
        if (isAdditionalSameBrand && !targetBrand.id.equals(app.brand.id)) {
            VehicleProfile firstExisting = existingSameBrand.get(0);
            builder.setNeutralButton("切到已有「" + firstExisting.displayName() + "」",
                    (d, w) -> host.switchToVehicle(firstExisting.vehicleId()));
        }
        builder.show();
    }

    // --- Secondary "车辆设置" HyperOS Bottom Sheet ---

    void showEditVehicleDialog(String vehicleId) {
        GarageOverviewModel overview = currentOverview();
        GarageVehicleCardModel item = null;
        for (GarageVehicleCardModel c : overview.vehicles()) {
            if (c.vehicleId().equals(vehicleId)) {
                item = c;
                break;
            }
        }
        if (item == null) return;
        final GarageVehicleCardModel target = item;
        final BrandConfig targetBrand = app.findBrandConfigById(target.brandId());
        final AlertDialog[] holder = new AlertDialog[1];

        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(18));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        // 1. Clean Identity Header Card
        LinearLayout idCard = ui.row();
        idCard.setPadding(ui.dp(13), ui.dp(11), ui.dp(13), ui.dp(11));
        ui.bindSurface(idCard, PhoneUiKit.CONTROL, 16);
        View avatar = buildBrandAvatar(targetBrand, target.vehicleType(), 42);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42));
        avLp.setMarginEnd(ui.dp(12));
        idCard.addView(avatar, avLp);

        LinearLayout idCopy = ui.column();
        ui.add(idCopy, ui.text(target.bindingSummaryText(), 13, PhoneUiKit.INK, true), 0);
        ui.add(idCopy, ui.text(target.telemetrySummary(), 12, PhoneUiKit.MUTED, false), 2);
        idCard.addView(idCopy, new LinearLayout.LayoutParams(0, -2, 1f));

        if (!target.active()) {
            TextView useNowPill = buildAccentPill("设为当前", false, () -> {
                if (holder[0] != null) holder[0].dismiss();
                host.switchToVehicle(target.vehicleId());
            });
            idCard.addView(useNowPill, new LinearLayout.LayoutParams(-2, ui.dp(32)));
        }
        ui.add(box, idCard, 0);

        // 2. Nickname Input with inline "恢复默认" link
        LinearLayout nameLabelRow = ui.row();
        nameLabelRow.addView(ui.text("车辆名称", 13, PhoneUiKit.MUTED, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView resetNameChip = ui.text("恢复默认名", 12, PhoneUiKit.MINT, true);
        resetNameChip.setPadding(ui.dp(6), ui.dp(2), ui.dp(2), ui.dp(2));
        resetNameChip.setFocusable(true);
        nameLabelRow.addView(resetNameChip, new LinearLayout.LayoutParams(-2, -2));
        ui.add(box, nameLabelRow, 14);

        EditText nameInput = createVehicleNameInput(target.displayName());
        resetNameChip.setOnClickListener(v -> {
            nameInput.setText(target.brandDisplayName());
            nameInput.setSelection(nameInput.getText().length());
        });
        ui.add(box, nameInput, 5);

        // 3. Primary & Lock Switches Card
        LinearLayout lockCard = ui.column();
        lockCard.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        ui.bindSurface(lockCard, PhoneUiKit.CONTROL, 16);

        Switch primarySwitch = ui.styledSwitch("设为默认主车");
        primarySwitch.setChecked(target.primaryDefault());

        if (overview.totalCount() >= 2) {
            LinearLayout primaryRow = ui.row();
            primaryRow.addView(ui.text("设为默认主车", 14, PhoneUiKit.INK, false),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            primaryRow.addView(primarySwitch, new LinearLayout.LayoutParams(-2, -2));
            ui.add(lockCard, primaryRow, 0);
        }

        LinearLayout lockRow = ui.row();
        LinearLayout lockCopy = ui.column();
        ui.add(lockCopy, ui.text("锁定为主车", 14, PhoneUiKit.INK, false), 0);
        ui.add(lockCopy, ui.text("抑制蓝牙靠近等自动切车覆盖本车", 11, PhoneUiKit.MUTED, false), 2);
        lockRow.addView(lockCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch lockSwitch = ui.styledSwitch("锁定为主车");
        lockSwitch.setChecked(target.primaryLocked());
        lockSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (checked) primarySwitch.setChecked(true);
        });
        primarySwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lockSwitch.isChecked()) lockSwitch.setChecked(false);
        });
        lockRow.addView(lockSwitch, new LinearLayout.LayoutParams(-2, -2));
        ui.add(lockCard, lockRow, overview.totalCount() >= 2 ? 8 : 0);

        Switch wearVisibleSwitch = ui.styledSwitch("在穿戴端选车列表显示");
        wearVisibleSwitch.setChecked(target.wearVisible());
        if (overview.totalCount() >= 2) {
            LinearLayout wearRow = ui.row();
            LinearLayout wearCopy = ui.column();
            ui.add(wearCopy, ui.text("在穿戴端选车列表显示", 14, PhoneUiKit.INK, false), 0);
            ui.add(wearCopy, ui.text("开启后可在手表/手环点击顶部车名快速切至本车", 11, PhoneUiKit.MUTED, false), 2);
            wearRow.addView(wearCopy, new LinearLayout.LayoutParams(0, -2, 1f));
            wearRow.addView(wearVisibleSwitch, new LinearLayout.LayoutParams(-2, -2));
            ui.add(lockCard, wearRow, 8);
        }
        ui.add(box, lockCard, 12);

        // 4. Per-Vehicle Appearance, Widget & Anti-Crossover Action Rows
        ui.add(box, buildSheetActionRow(
                "车图与表盘定制",
                target.hasCustomImage() ? "已配置本车专属车图 · 点击修改" : "默认跟随官方卡片车图 · 点击定制",
                () -> {
                    if (holder[0] != null) holder[0].dismiss();
                    host.openCustomImageAndDialStudioForVehicle(target.vehicleId());
                }), 10);

        ui.add(box, buildSheetActionRow(
                "官方小组件绑定",
                target.widgetBound()
                        ? ("小组件 #" + target.appWidgetId() + " · 点击配置或重新绑定")
                        : "尚未绑定 · 点击立即添加官方小组件",
                () -> {
                    if (holder[0] != null) holder[0].dismiss();
                    host.bindOrRebindWidgetForVehicle(target.vehicleId());
                }), 8);

        TopHeaderAndCarAudioPolicy.CarAudioBinding initialCarAudio = app.carAudioForVehicle(target.vehicleId());
        final String[] carAudioSubtitleHolder = {initialCarAudio.garageRowSubtitle()};
        final View[] carAudioRowRef = new View[1];
        carAudioRowRef[0] = buildSheetActionRow(
                "关联车载多媒体蓝牙",
                carAudioSubtitleHolder[0],
                () -> showVehicleCarAudioPickerDialog(target, updated -> {
                    carAudioSubtitleHolder[0] = updated.garageRowSubtitle();
                    if (carAudioRowRef[0] instanceof ViewGroup group && group.getChildCount() > 0
                            && group.getChildAt(0) instanceof ViewGroup copyCol && copyCol.getChildCount() > 1
                            && copyCol.getChildAt(1) instanceof TextView subTv) {
                        subTv.setText(carAudioSubtitleHolder[0]);
                    }
                }));
        ui.add(box, carAudioRowRef[0], 8);

        if (target.active()) {
            ui.add(box, buildSheetActionRow(
                    "车辆品牌与在线适配包",
                    target.brandDisplayName() + "（" + target.packBadgeText() + "）· 点击切换品牌或更新适配包",
                    () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        host.openBrandCenterForActiveVehicle();
                    }), 8);
        }

        if (target.active() && target.widgetBound()
                && (app.boundVehiclesForBrand(target.brandId()).size() >= 2
                        || (target.protection() != null && target.protection().warning()))) {
            ui.add(box, buildSheetActionRow(
                    "校准防串车特征锚点",
                    target.anchorSummary(),
                    () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        confirmRecalibrateActiveAnchor();
                    }), 8);
        }

        if (target.canMoveUp() || target.canMoveDown()) {
            LinearLayout orderRow = ui.row();
            if (target.canMoveUp()) {
                Button upBtn = ui.button("前移显示顺序", () -> {
                    if (app.moveVehicleOrder(target.vehicleId(), -1)) {
                        host.onGarageStateMutated(false);
                        host.toast("已前移「" + target.displayName() + "」");
                        if (holder[0] != null) holder[0].dismiss();
                        showGarageManagerDialog();
                    }
                });
                upBtn.setTextSize(13f);
                orderRow.addView(upBtn, makeActionParam(0, 1f));
            }
            if (target.canMoveDown()) {
                Button downBtn = ui.button("后移显示顺序", () -> {
                    if (app.moveVehicleOrder(target.vehicleId(), 1)) {
                        host.onGarageStateMutated(false);
                        host.toast("已后移「" + target.displayName() + "」");
                        if (holder[0] != null) holder[0].dismiss();
                        showGarageManagerDialog();
                    }
                });
                downBtn.setTextSize(13f);
                orderRow.addView(downBtn, makeActionParam(orderRow.getChildCount() > 0 ? 8 : 0, 1f));
            }
            ui.add(box, orderRow, 10);
        }

        // 5. Clean Bottom Action Bar: Delete/Reset on left + Primary Save on right
        LinearLayout bottomRow = ui.row();
        String dangerLabel = target.canDelete() ? "删除车辆" : "重置绑定";
        Button dangerBtn = ui.button(dangerLabel, () -> {
            if (holder[0] != null) holder[0].dismiss();
            confirmDeleteOrResetVehicle(target);
        });
        dangerBtn.setTextSize(14f);
        ui.themeStyles().bind(dangerBtn, (v, pal) ->
                ((Button) v).setTextColor(pal == ThemeStyles.DAY ? 0xFFD93025 : 0xFFFF7B72));
        bottomRow.addView(dangerBtn, makeActionParam(0, 1f));

        Button saveBtn = ui.button("保存", () -> {
            String nextName = nameInput.getText() == null ? "" : nameInput.getText().toString();
            app.renameVehicleById(target.vehicleId(), nextName);
            if (lockSwitch.isChecked()) {
                app.setPrimaryLocked(target.vehicleId(), true);
            } else {
                if (target.primaryLocked()) {
                    app.setPrimaryLocked(target.vehicleId(), false);
                }
                if (primarySwitch.isChecked() && !target.primaryDefault()) {
                    app.setPrimaryDefaultVehicle(target.vehicleId());
                }
            }
            if (overview.totalCount() >= 2 && wearVisibleSwitch.isChecked() != target.wearVisible()) {
                app.setVehicleWearVisible(target.vehicleId(), wearVisibleSwitch.isChecked());
            }
            if (holder[0] != null) holder[0].dismiss();
            host.onGarageStateMutated(false);
            host.toast("已保存「" + GarageApp.normalizeVehicleName(nextName) + "」");
        });
        saveBtn.setActivated(true);
        saveBtn.setTextSize(14f);
        bottomRow.addView(saveBtn, makeActionParam(10, 1.45f));
        ui.add(box, bottomRow, 16);

        holder[0] = dialogs.builder()
                .setTitle("车辆设置 · " + target.displayName())
                .setView(scroll)
                .show();
    }

    private void showVehicleCarAudioPickerDialog(
            GarageVehicleCardModel target,
            java.util.function.Consumer<TopHeaderAndCarAudioPolicy.CarAudioBinding> onUpdated) {
        if (!GenericKeyCarAudioMonitor.canConnectBluetooth(activity)) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                activity.requestPermissions(
                        new String[]{android.Manifest.permission.BLUETOOTH_CONNECT},
                        CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST);
            }
            host.toast("请先授予附近设备（蓝牙连接）权限后再选择车载蓝牙");
            return;
        }
        TopHeaderAndCarAudioPolicy.CarAudioBinding current = app.carAudioForVehicle(target.vehicleId());
        List<GenericKeyCarAudioMonitor.BondedCandidate> candidates =
                GenericKeyCarAudioMonitor.listBondedCarAudioCandidates(activity);
        List<String> labels = new ArrayList<>(candidates.size() + 1);
        labels.add("不指定 / 清除关联（恢复自动识别）");
        int checked = 0;
        for (int i = 0; i < candidates.size(); i++) {
            GenericKeyCarAudioMonitor.BondedCandidate c = candidates.get(i);
            labels.add(c.displayLabel());
            if (current.isBound() && current.address().equalsIgnoreCase(c.address())) {
                checked = i + 1;
            }
        }
        dialogs.builder()
                .setTitle(target.displayName() + " · 车载多媒体蓝牙")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    TopHeaderAndCarAudioPolicy.CarAudioBinding saved;
                    if (which <= 0) {
                        saved = app.setUnifiedCarAudioForVehicle(target.vehicleId(), "", "");
                        host.toast("已清除「" + target.displayName() + "」车载蓝牙关联");
                    } else {
                        GenericKeyCarAudioMonitor.BondedCandidate picked = candidates.get(which - 1);
                        saved = app.setUnifiedCarAudioForVehicle(target.vehicleId(), picked.address(), picked.name());
                        host.toast("已关联车载蓝牙：" + saved.shortDisplayTitle() + "（无感钥匙与离车守护已同步）");
                    }
                    if (onUpdated != null) onUpdated.accept(saved);
                    host.onGarageStateMutated(false);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private LinearLayout.LayoutParams makeActionParam(int startMarginDp, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, weight);
        if (startMarginDp > 0) lp.setMarginStart(ui.dp(startMarginDp));
        return lp;
    }

    private void confirmDeleteOrResetVehicle(GarageVehicleCardModel item) {
        if (item == null) return;
        if (item.canDelete()) {
            dialogs.builder()
                    .setTitle("删除「" + item.displayName() + "」？")
                    .setMessage("将从我的车库移除「" + item.displayName() + "」及其小组件绑定与专属车图，车库内其余车辆不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认删除", (d, w) -> {
                        String beforeBrand = app.brand.id;
                        if (app.removeVehicleFromGarage(item.vehicleId())) {
                            host.toast("已从车库移除「" + item.displayName() + "」");
                            host.onGarageStateMutated(!beforeBrand.equals(app.brand.id));
                        }
                    })
                    .show();
            return;
        }
        dialogs.builder()
                .setTitle("重置「" + item.displayName() + "」绑定？")
                .setMessage("重置后将关闭车控授权并移除当前小组件卡片与专属车图，您可重新绑定或更换其他车辆品牌。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认重置", (d, w) -> {
                    if (app.resetSingleVehicleInGarage(item.vehicleId())) {
                        host.toast("已重置小组件绑定");
                        host.onGarageStateMutated(false);
                    }
                })
                .show();
    }

    // --- Three-Tier Anti-Crossover Guidance & Post-Switch Confirmation ---

    void maybePromptAntiCrossoverOnSwitch() {
        VehicleIdentityAnchor.Evaluation eval = app.evaluateActiveAntiCrossover();
        if (!eval.allowRemoteControl()) {
            showAntiCrossoverDialog(true);
        }
    }

    void showAntiCrossoverDialog(boolean triggeredAfterSwitch) {
        VehicleIdentityAnchor.Evaluation eval = app.evaluateActiveAntiCrossover();
        if (eval.allowRemoteControl()) {
            host.onGarageStateMutated(false);
            return;
        }
        String appName = app.brand.appName;
        String vehName = app.vehicleName();
        if (eval.verdict() == VehicleIdentityAnchor.VerdictKind.REQUIRE_SWITCH_CONFIRMATION) {
            String lead = triggeredAfterSwitch ? ("已切换至「" + vehName + "」。\n\n") : "";
            dialogs.builder()
                    .setTitle("同品牌双车切换确认")
                    .setMessage(lead + "同品牌多辆车共用全局跟随小组件且外观特征一致。\n\n"
                            + "为防止误控另一辆车，请确认已在「" + appName + "」切换至「" + vehName + "」。")
                    .setPositiveButton("已在" + appName + "切至该车", (d, w) -> {
                        app.confirmTwinSwitchForActiveVehicle();
                        host.toast("已确认「" + vehName + "」，车控已恢复");
                        host.onGarageStateMutated(false);
                    })
                    .setNeutralButton("打开" + appName, (d, w) -> {
                        if (!OfficialAppUpgradeDetector.launchOfficialApp(activity, app.brand.packageName)) {
                            host.toast("未找到可打开的" + appName);
                        }
                    })
                    .setNegativeButton(triggeredAfterSwitch ? "稍后" : "取消", null)
                    .show();
            return;
        }

        VehicleProfile active = app.activeVehicleProfile();
        String expectedAnchor = active == null ? "已绑定特征锚点" : active.identityAnchor().anchorSummary();
        String liveVehicleText = app.widgets == null ? "" : app.widgets.officialCardVehicleName();
        String liveDetail = (liveVehicleText == null || liveVehicleText.isBlank())
                ? "另一辆同品牌车"
                : ("「" + liveVehicleText.trim() + "」");
        dialogs.builder()
                .setTitle("防串车保护已开启")
                .setMessage("检测到" + appName + "小组件当前停留在" + liveDetail
                        + "，与「" + vehName + "」（" + expectedAnchor + "）不一致。\n\n"
                        + "已暂停本车车况覆盖与远控按键；在「" + appName + "」切回「" + vehName
                        + "」后自动恢复。若刚在「" + appName + "」修改了本车名称或涂装，请点「本车已换涂装/改名」重新校准。")
                .setPositiveButton("打开" + appName + "切车", (d, w) -> {
                    if (!OfficialAppUpgradeDetector.launchOfficialApp(activity, app.brand.packageName)) {
                        host.toast("未找到可打开的" + appName);
                    }
                })
                .setNeutralButton("本车已换涂装/改名", (d, w) -> confirmRecalibrateActiveAnchor())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void confirmRecalibrateActiveAnchor() {
        String appName = app.brand.appName;
        String vehName = app.vehicleName();
        dialogs.builder()
                .setTitle("重新校准「" + vehName + "」特征？")
                .setMessage("仅当「" + appName + "」当前显示的就是「" + vehName
                        + "」本人（如刚在官方 App 修改了车名、更换了车身涂装或车牌展示）时才可执行校准。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认校准", (d, w) -> {
                    if (app.recalibrateActiveIdentityAnchor()) {
                        host.toast("已校准「" + vehName + "」特征，远控已恢复");
                        host.onGarageStateMutated(false);
                    }
                })
                .show();
    }

    private EditText createVehicleNameInput(String initialText) {
        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        input.setHint("最多 " + GarageApp.MAX_VEHICLE_NAME_LENGTH + " 个字符");
        input.setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> {
            if (start == end) return null;
            int retained = Character.codePointCount(dest, 0, dstart)
                    + Character.codePointCount(dest, dend, dest.length());
            int available = GarageApp.MAX_VEHICLE_NAME_LENGTH - retained;
            if (available <= 0) return "";
            if (Character.codePointCount(source, start, end) <= available) return null;
            return source.subSequence(start, Character.offsetByCodePoints(source, start, available));
        }});
        String safe = initialText == null ? "" : initialText;
        input.setText(safe);
        input.setSelection(input.getText().length());
        return input;
    }

    private ThemeStyles.Palette resolvedPalette() {
        if (activePalette != null) return activePalette;
        return ui.themeStyles().isDay() ? ThemeStyles.DAY : ThemeStyles.NIGHT;
    }

    private void dismissActiveGarageDialog() {
        if (activeGarageDialog != null && activeGarageDialog.isShowing()) {
            activeGarageDialog.dismiss();
        }
        activeGarageDialog = null;
    }
}
