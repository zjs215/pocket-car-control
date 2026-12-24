package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Unified Multi-Vehicle Archive Manager & Quick-Switch UI Controller serving both the Phone
 * Cockpit (header title, capsule bar, unbound/official-card standalone fleet strip) and Settings.
 *
 * <p>Covers the complete lifecycle across four-wheel cars ({@link VehicleType#CAR}) and two-wheel
 * electric vehicles ({@link VehicleType#TWO_WHEEL}):
 * <ul>
 *   <li>Add new vehicle (cross-brand / mixed 4W+2W via Brand Center or same-brand additional slot);</li>
 *   <li>Edit vehicle archive (nickname, default primary car, primary lock, custom car image, widget rebind,
 *       ordering, and {@link VehicleIdentityAnchor} recalibration);</li>
 *   <li>Delete vehicle archive (isolated widget &amp; per-vehicle custom image cleanup without disturbing
 *       other vehicles, plus safe single-vehicle reset);</li>
 *   <li>Set active vehicle ("设为当前车") and lock primary vehicle ("锁定主车");</li>
 *   <li>3-tier {@link VehicleIdentityAnchor} anti-crossover badges, post-switch confirmation dialog, and
 *       mismatched-vehicle circuit-breaker guidance.</li>
 * </ul>
 */
final class VehicleGarageController {

    interface Host {
        void switchToVehicle(String vehicleId);
        void openBrandCenterForNewVehicle();
        void openCustomImageAndDialStudioForVehicle(String vehicleId);
        void bindOrRebindWidgetForVehicle(String vehicleId);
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
            boolean canMoveUp,
            boolean canMoveDown,
            boolean canDelete) {

        String bindingSummaryText() {
            String widgetText = widgetBound
                    ? ("小组件 #" + appWidgetId + (armed ? " · 已授权车控" : " · 未授权"))
                    : "待绑定官方小组件";
            String imgText = hasCustomImage ? " · 专属车图" : "";
            return categoryLabel + " · " + brandDisplayName + "（" + packBadgeText + "） · " + widgetText + imgText;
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
        String primaryName = "";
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
            if (v.primaryDefault() && primaryName.isEmpty()) primaryName = v.displayName();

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
            String telemetry = formatTelemetryLine(st, v.vehicleType());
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
                    i > 0,
                    i < total - 1,
                    total >= 2));
        }

        String breakdown = buildCategoryBreakdown(carCount, twoWheelCount);
        String headerSub;
        String settingsSub;
        if (cards.isEmpty()) {
            headerSub = "尚未绑定车辆 · 支持四轮汽车与两轮电动车混绑";
            settingsSub = "未添加车辆 · 点击添加四轮汽车或两轮电动车";
        } else if (cards.size() == 1) {
            GarageVehicleCardModel only = cards.get(0);
            String lockNote = only.primaryLocked() ? " · 已锁定主车" : "";
            headerSub = "已绑定 1 辆（" + only.categoryLabel() + "）" + lockNote + " · 可继续混绑第二辆车";
            settingsSub = "当前：" + only.displayName() + "（" + only.categoryLabel() + "）"
                    + lockNote + " · 点击管理或添加新车";
        } else {
            String lockPart = !lockedName.isEmpty()
                    ? (" · 锁主车：" + lockedName)
                    : (!primaryName.isEmpty() ? (" · 主车：" + primaryName) : "");
            headerSub = "共 " + cards.size() + " 辆（" + breakdown + "）" + lockPart + " · 切车不撤防";
            settingsSub = "已绑 " + cards.size() + " 辆（" + breakdown + "）· 当前：" + activeName + lockPart;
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
            return twoWheelCount + " 两轮电动车";
        }
        return carCount + " 汽车";
    }

    private static String formatTelemetryLine(VehicleStatus st, VehicleType type) {
        if (st == null) return "车况待同步";
        List<String> parts = new ArrayList<>(3);
        if (st.electricPercent() != null) {
            parts.add("电量 " + st.electricPercent() + "%");
        }
        if (st.electricKm() != null) {
            parts.add("续航 " + st.electricKm() + " km");
        } else if (st.totalKm() != null) {
            parts.add("续航 " + st.totalKm() + " km");
        } else if (!type.isTwoWheel() && st.fuelKm() != null) {
            parts.add("油续航 " + st.fuelKm() + " km");
        }
        if (st.motion() != null && !st.motion().trim().isEmpty()) {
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
        standaloneManageBtn.setText("＋ 车库");
        standaloneManageBtn.setTextSize(12f);
        standaloneManageBtn.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        standaloneManageBtn.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
        standaloneManageBtn.setFocusable(true);
        standaloneManageBtn.setContentDescription("打开多车车库与档案管理");
        standaloneManageBtn.setOnClickListener(v -> showGarageManagerDialog());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
        btnLp.setMarginStart(ui.dp(8));
        row.addView(standaloneManageBtn, btnLp);

        standaloneStripRoot.addView(row, new LinearLayout.LayoutParams(-1, -2));
        ui.themeStyles().bind(standaloneManageBtn, (view, palette) -> {
            this.activePalette = palette;
            ((TextView) view).setTextColor(PhoneUiKit.foreground(PhoneUiKit.MINT, palette));
            view.setBackground(ui.rounded(PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette), 12));
            populateStandaloneCapsules(palette);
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
            label.setTypeface(android.graphics.Typeface.DEFAULT,
                    cap.active() ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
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

    // --- Main Multi-Vehicle Garage Manager Dialog ---

    void showGarageManagerDialog() {
        dismissActiveGarageDialog();
        GarageOverviewModel overview = currentOverview();

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(8));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        TextView summaryView = ui.text(overview.headerSubtitle(), 12, PhoneUiKit.MUTED, false);
        ui.add(root, summaryView, 0);

        // Add-Vehicle quick actions row (cross-brand 4W/2W + same-brand additional vehicle)
        LinearLayout addRow = ui.row();
        Button addCrossBrandBtn = ui.button("＋ 添加新车（汽车/两轮）", () -> {
            dismissActiveGarageDialog();
            host.openBrandCenterForNewVehicle();
        });
        addCrossBrandBtn.setActivated(true);
        addCrossBrandBtn.setTextSize(12.5f);
        LinearLayout.LayoutParams addLp1 = new LinearLayout.LayoutParams(0, -2, 1.15f);
        addRow.addView(addCrossBrandBtn, addLp1);

        if (!app.needsBrandSelection()) {
            Button addSameBrandBtn = ui.button("＋ 同品牌再添一辆", () -> {
                dismissActiveGarageDialog();
                showAddVehicleDialog(app.brand);
            });
            addSameBrandBtn.setTextSize(12.5f);
            LinearLayout.LayoutParams addLp2 = new LinearLayout.LayoutParams(0, -2, 0.95f);
            addLp2.setMarginStart(ui.dp(8));
            addRow.addView(addSameBrandBtn, addLp2);
        }
        ui.add(root, addRow, 10);

        for (GarageVehicleCardModel item : overview.vehicles()) {
            ui.add(root, buildVehicleArchiveCard(item), 10);
        }

        activeGarageDialog = dialogs.builder()
                .setTitle("多车车库与档案管理")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .create();
        activeGarageDialog.setOnDismissListener(d -> {
            if (activeGarageDialog == d) activeGarageDialog = null;
        });
        activeGarageDialog.show();
    }

    private View buildVehicleArchiveCard(GarageVehicleCardModel item) {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(13), ui.dp(11), ui.dp(13), ui.dp(11));
        ui.bindSurface(card, item.active() ? PhoneUiKit.PRIMARY_CONTROL : PhoneUiKit.CONTROL, 16);

        // Top row: Category Glyph + Vehicle Name + Status Badges
        LinearLayout header = ui.row();
        int accentFg = PhoneUiKit.foreground(item.active() ? PhoneUiKit.MINT : PhoneUiKit.INK, resolvedPalette());
        PhoneCockpitCard.CategoryGlyphView glyph =
                new PhoneCockpitCard.CategoryGlyphView(activity, item.vehicleType(), accentFg);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        gLp.setMarginEnd(ui.dp(8));
        header.addView(glyph, gLp);

        TextView title = ui.text(item.displayName(), 15, item.active() ? PhoneUiKit.MINT : PhoneUiKit.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        List<String> tags = new ArrayList<>(3);
        if (item.active()) tags.add("当前车");
        if (item.primaryLocked()) tags.add("主车·已锁");
        else if (item.primaryDefault()) tags.add("★ 主车");
        if (!item.protection().shortBadge().isEmpty()) tags.add(item.protection().shortBadge());

        if (!tags.isEmpty()) {
            TextView tagView = ui.text(String.join(" · ", tags), 11,
                    item.protection().warning() ? PhoneUiKit.INK : PhoneUiKit.MINT, true);
            tagView.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
            ui.themeStyles().bind(tagView, (v, palette) -> {
                if (item.protection().warning()) {
                    int bg = palette == ThemeStyles.DAY ? 0xffffe0b3 : 0xff492810;
                    int fg = palette == ThemeStyles.DAY ? 0xff8d4b13 : 0xffffbd69;
                    v.setBackground(ui.rounded(bg, 10));
                    ((TextView) v).setTextColor(fg);
                } else {
                    v.setBackground(ui.rounded(PhoneUiKit.surfaceColor(PhoneUiKit.PANEL, palette), 10));
                }
            });
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
            tagLp.setMarginStart(ui.dp(6));
            header.addView(tagView, tagLp);
        }
        ui.add(card, header, 0);

        // Isolation metadata & telemetry
        ui.add(card, ui.text(item.bindingSummaryText(), 12, PhoneUiKit.MUTED, false), 5);
        ui.add(card, ui.text(item.telemetrySummary(), 12, PhoneUiKit.INK, false), 3);
        if (item.protection().warning()
                || item.protection().mode() != VehicleIdentityAnchor.ProtectionMode.CROSS_BRAND_ISOLATED) {
            TextView protLine = ui.text(
                    item.protection().statusTitle() + "：" + item.protection().guidanceText(),
                    11, PhoneUiKit.MUTED, false);
            ui.add(card, protLine, 3);
        }

        // Action buttons: 设为当前车 | 锁定主车/解除锁主车 | 编辑 | 删除/重置
        LinearLayout actionsRow = ui.row();
        if (!item.active()) {
            Button setCurrentBtn = makeCompactActionButton("设为当前车", true, () -> {
                dismissActiveGarageDialog();
                host.switchToVehicle(item.vehicleId());
            });
            actionsRow.addView(setCurrentBtn, makeActionParam(0));
        }

        String lockLabel = item.primaryLocked() ? "解除锁主车" : "锁定主车";
        Button lockBtn = makeCompactActionButton(lockLabel, false, () -> {
            boolean nextLocked = !item.primaryLocked();
            app.setPrimaryLocked(item.vehicleId(), nextLocked);
            host.toast(nextLocked
                    ? ("已锁定「" + item.displayName() + "」为默认主车（抑制自动切车覆盖）")
                    : ("已解除「" + item.displayName() + "」的主车锁定"));
            host.onGarageStateMutated(false);
            showGarageManagerDialog();
        });
        actionsRow.addView(lockBtn, makeActionParam(actionsRow.getChildCount() > 0 ? 6 : 0));

        Button editBtn = makeCompactActionButton("编辑", false, () -> {
            dismissActiveGarageDialog();
            showEditVehicleDialog(item.vehicleId());
        });
        actionsRow.addView(editBtn, makeActionParam(6));

        String deleteLabel = item.canDelete() ? "删除" : "重置";
        Button deleteBtn = makeCompactActionButton(deleteLabel, false, () -> {
            dismissActiveGarageDialog();
            confirmDeleteOrResetVehicle(item);
        });
        actionsRow.addView(deleteBtn, makeActionParam(6));

        ui.add(card, actionsRow, 9);
        return card;
    }

    private Button makeCompactActionButton(String label, boolean primary, Runnable onClick) {
        Button btn = ui.button(label, onClick, !primary);
        btn.setActivated(primary);
        btn.setTextSize(12f);
        btn.setMinHeight(ui.dp(34));
        btn.setMinimumHeight(ui.dp(34));
        btn.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        return btn;
    }

    private LinearLayout.LayoutParams makeActionParam(int startMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (startMarginDp > 0) lp.setMarginStart(ui.dp(startMarginDp));
        return lp;
    }

    // --- Add New Vehicle Flow (Same-Brand or Cross-Brand / Online BrandPack) ---

    void showAddVehicleDialog(BrandConfig targetBrand) {
        if (targetBrand == null) return;
        List<VehicleProfile> existingAll = app.boundVehicles();
        List<VehicleProfile> existingSameBrand = app.boundVehiclesForBrand(targetBrand.id);
        boolean isAdditionalSameBrand = !existingSameBrand.isEmpty();

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(6));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        LinearLayout badgeRow = ui.row();
        int mintFg = PhoneUiKit.foreground(PhoneUiKit.MINT, resolvedPalette());
        PhoneCockpitCard.CategoryGlyphView glyph =
                new PhoneCockpitCard.CategoryGlyphView(activity, targetBrand.vehicleType(), mintFg);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        gLp.setMarginEnd(ui.dp(8));
        badgeRow.addView(glyph, gLp);
        String catText = targetBrand.isTwoWheel() ? "两轮电动车" : "四轮汽车";
        String packText = (targetBrand.external() && targetBrand.pack != null)
                ? ("在线适配包 v" + targetBrand.pack.version())
                : "内置适配";
        badgeRow.addView(ui.text(catText + " · " + targetBrand.name + "（" + packText + "）",
                14, PhoneUiKit.INK, true), new LinearLayout.LayoutParams(-2, -2));
        ui.add(box, badgeRow, 0);

        String isolationHint = isAdditionalSameBrand
                ? ("当前车库已有 " + existingSameBrand.size() + " 辆" + targetBrand.name + "。"
                        + "新增后将分配独立车辆档案、专属车图槽位与独立小组件绑定：\n"
                        + "• 若官方小组件支持选车配置（Tier 1），可多卡独立并存秒切直控；\n"
                        + "• 若为全局跟随小组件（Tier 2/3），将自动开启车型/车图特征锚点与切车防串车护栏。")
                : ("将为「" + targetBrand.name + "」创建独立车辆档案（切车不撤防，原车小组件、品牌包授权与专属车图完整保留）。");
        ui.add(box, ui.text(isolationHint, 12, PhoneUiKit.MUTED, false), 8);

        ui.add(box, ui.text("座驾昵称", 13, PhoneUiKit.INK, true), 12);
        EditText nameInput = createVehicleNameInput(suggestNewVehicleDisplayName(targetBrand, existingAll));
        ui.add(box, nameInput, 4);

        CheckBox lockPrimaryCheck = new CheckBox(dialogs.context());
        lockPrimaryCheck.setText("设为默认主车并锁定（防止自动切车覆盖）");
        lockPrimaryCheck.setTextSize(13f);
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
            builder.setNeutralButton("切换到已有「" + firstExisting.displayName() + "」",
                    (d, w) -> host.switchToVehicle(firstExisting.vehicleId()));
        }
        builder.show();
    }

    // --- Edit Vehicle Archive Flow ---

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

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(6));
        scroll.addView(box, new ScrollView.LayoutParams(-1, -2));

        // Category & isolation status readout
        LinearLayout infoCard = ui.column();
        infoCard.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(infoCard, PhoneUiKit.CONTROL, 14);
        LinearLayout catRow = ui.row();
        int mintFg = PhoneUiKit.foreground(PhoneUiKit.MINT, resolvedPalette());
        PhoneCockpitCard.CategoryGlyphView glyph =
                new PhoneCockpitCard.CategoryGlyphView(activity, target.vehicleType(), mintFg);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
        gLp.setMarginEnd(ui.dp(7));
        catRow.addView(glyph, gLp);
        catRow.addView(ui.text(target.categoryLabel() + " · " + target.brandDisplayName()
                + "（" + target.packBadgeText() + "）", 13, PhoneUiKit.INK, true),
                new LinearLayout.LayoutParams(-2, -2));
        ui.add(infoCard, catRow, 0);
        ui.add(infoCard, ui.text(
                (target.widgetBound()
                        ? ("独立小组件 #" + target.appWidgetId() + (target.armed() ? " · 已授权（切车不撤防）" : " · 未开启车控授权"))
                        : "尚未绑定官方小组件")
                        + (target.hasCustomImage() ? " · 已配置专属车图" : " · 默认官方车图"),
                12, PhoneUiKit.MUTED, false), 4);
        ui.add(infoCard, ui.text("防串车锚点：" + target.anchorSummary(), 12, PhoneUiKit.MUTED, false), 3);
        ui.add(box, infoCard, 0);

        ui.add(box, ui.text("座驾名称", 13, PhoneUiKit.INK, true), 12);
        EditText nameInput = createVehicleNameInput(target.displayName());
        ui.add(box, nameInput, 4);

        // Primary default & Primary lock switches
        LinearLayout primaryRow = ui.row();
        primaryRow.addView(ui.text("设为默认主车 ★", 14, PhoneUiKit.INK, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        Switch primarySwitch = ui.styledSwitch("设为默认主车");
        primarySwitch.setChecked(target.primaryDefault());
        primaryRow.addView(primarySwitch, new LinearLayout.LayoutParams(-2, -2));
        ui.add(box, primaryRow, 10);

        LinearLayout lockRow = ui.row();
        LinearLayout lockCopy = ui.column();
        ui.add(lockCopy, ui.text("锁定主车", 14, PhoneUiKit.INK, false), 0);
        ui.add(lockCopy, ui.text("开启后抑制蓝牙靠近等自动切车覆盖主车", 11, PhoneUiKit.MUTED, false), 2);
        lockRow.addView(lockCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch lockSwitch = ui.styledSwitch("锁定主车");
        lockSwitch.setChecked(target.primaryLocked());
        lockSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (checked) primarySwitch.setChecked(true);
        });
        primarySwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lockSwitch.isChecked()) lockSwitch.setChecked(false);
        });
        lockRow.addView(lockSwitch, new LinearLayout.LayoutParams(-2, -2));
        ui.add(box, lockRow, 8);

        // Per-vehicle isolated asset & widget quick tools
        LinearLayout toolsRow = ui.row();
        Button dialStudioBtn = makeCompactActionButton("本车车图与表盘", false, () ->
                host.openCustomImageAndDialStudioForVehicle(target.vehicleId()));
        toolsRow.addView(dialStudioBtn, makeActionParam(0));

        Button widgetBtn = makeCompactActionButton(
                target.widgetBound() ? "配置/重绑组件" : "绑定官方组件", false, () ->
                host.bindOrRebindWidgetForVehicle(target.vehicleId()));
        toolsRow.addView(widgetBtn, makeActionParam(6));
        ui.add(box, toolsRow, 10);

        if (target.canMoveUp() || target.canMoveDown()) {
            LinearLayout orderRow = ui.row();
            if (target.canMoveUp()) {
                orderRow.addView(makeCompactActionButton("前移胶囊顺序", false, () -> {
                    if (app.moveVehicleOrder(target.vehicleId(), -1)) {
                        host.onGarageStateMutated(false);
                        host.toast("已前移「" + target.displayName() + "」");
                    }
                }), makeActionParam(0));
            }
            if (target.canMoveDown()) {
                orderRow.addView(makeCompactActionButton("后移胶囊顺序", false, () -> {
                    if (app.moveVehicleOrder(target.vehicleId(), 1)) {
                        host.onGarageStateMutated(false);
                        host.toast("已后移「" + target.displayName() + "」");
                    }
                }), makeActionParam(orderRow.getChildCount() > 0 ? 6 : 0));
            }
            ui.add(box, orderRow, 6);
        }

        if (target.active() && target.widgetBound()) {
            Button recalibrateBtn = makeCompactActionButton("重新校准本车防串车特征锚点", false,
                    this::confirmRecalibrateActiveAnchor);
            ui.add(box, recalibrateBtn, 6);
        }

        AlertDialog dialog = dialogs.builder()
                .setTitle("编辑车辆档案 · " + target.displayName())
                .setView(scroll)
                .setNeutralButton("恢复默认名", null)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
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
                    host.onGarageStateMutated(false);
                    host.toast("已保存「" + GarageApp.normalizeVehicleName(nextName) + "」档案");
                })
                .create();
        dialog.setOnShowListener(shown -> {
            Button resetNameBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (resetNameBtn != null) {
                resetNameBtn.setOnClickListener(v -> {
                    nameInput.setText(target.brandDisplayName());
                    nameInput.setSelection(nameInput.getText().length());
                });
            }
        });
        dialog.show();
    }

    private void confirmDeleteOrResetVehicle(GarageVehicleCardModel item) {
        if (item == null) return;
        if (item.canDelete()) {
            dialogs.builder()
                    .setTitle("删除「" + item.displayName() + "」档案？")
                    .setMessage("将从多车车库移除「" + item.displayName() + "」（" + item.categoryLabel() + " · "
                            + item.brandDisplayName() + "），同时清理其独立小组件槽位与本车专属车图。\n\n"
                            + "车库内其余车辆的品牌包、小组件绑定与车控授权不受任何影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认删除", (d, w) -> {
                        String beforeBrand = app.brand.id;
                        if (app.removeVehicleFromGarage(item.vehicleId())) {
                            host.toast("已删除「" + item.displayName() + "」");
                            host.onGarageStateMutated(!beforeBrand.equals(app.brand.id));
                        }
                    })
                    .show();
            return;
        }
        dialogs.builder()
                .setTitle("重置「" + item.displayName() + "」绑定？")
                .setMessage("当前车库仅剩 1 辆车。重置后将关闭车控授权并移除本车小组件绑定与专属车图，您可重新绑定或更换其他车辆品牌。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认重置", (d, w) -> {
                    if (app.resetSingleVehicleInGarage(item.vehicleId())) {
                        host.toast("已重置当前车辆档案与小组件绑定");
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
            String lead = triggeredAfterSwitch
                    ? ("已切换至「" + vehName + "」。\n\n")
                    : "";
            dialogs.builder()
                    .setTitle("同品牌双车防串车确认")
                    .setMessage(lead + "当前同品牌多辆车共用全局跟随小组件且外观/车型特征一致（Tier 3）。\n\n"
                            + "为防止误控另一辆车或混写车况缓存，请确认您已在「" + appName + "」切换至「" + vehName + "」。")
                    .setPositiveButton("已在" + appName + "切至该车", (d, w) -> {
                        app.confirmTwinSwitchForActiveVehicle();
                        host.toast("已确认「" + vehName + "」，车控与车况同步已恢复");
                        host.onGarageStateMutated(false);
                    })
                    .setNeutralButton("一键打开" + appName, (d, w) -> {
                        if (!OfficialAppUpgradeDetector.launchOfficialApp(activity, app.brand.packageName)) {
                            host.toast("未找到可打开的" + appName);
                        }
                    })
                    .setNegativeButton(triggeredAfterSwitch ? "稍后（只读保护）" : "取消", null)
                    .show();
            return;
        }

        VehicleProfile active = app.activeVehicleProfile();
        String expectedAnchor = active == null ? "已绑定特征锚点" : active.identityAnchor().anchorSummary();
        String liveVehicleText = app.widgets == null ? "" : app.widgets.officialCardVehicleName();
        String liveDetail = (liveVehicleText == null || liveVehicleText.isBlank())
                ? "另一辆同品牌车辆特征"
                : ("「" + liveVehicleText.trim() + "」");
        dialogs.builder()
                .setTitle("防串车异车熔断保护")
                .setMessage("检测到" + appName + "小组件当前停留在" + liveDetail
                        + "，与当前座驾「" + vehName + "」（" + expectedAnchor + "）不一致（Tier 2）。\n\n"
                        + "• 已自动冻结本车续航与车图缓存写入，保留上次真实车况；\n"
                        + "• 已自动熔断全部远控按键，防止误操作另一辆车；\n"
                        + "• 前往「" + appName + "」切回「" + vehName + "」后将自动恢复。")
                .setPositiveButton("一键打开" + appName + "切车", (d, w) -> {
                    if (!OfficialAppUpgradeDetector.launchOfficialApp(activity, app.brand.packageName)) {
                        host.toast("未找到可打开的" + appName);
                    }
                })
                .setNeutralButton("本车已换涂装/改名？校准锚点", (d, w) -> confirmRecalibrateActiveAnchor())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void confirmRecalibrateActiveAnchor() {
        String appName = app.brand.appName;
        String vehName = app.vehicleName();
        dialogs.builder()
                .setTitle("重新校准「" + vehName + "」特征锚点？")
                .setMessage("仅当您在「" + appName + "」中确认当前显示的就是「" + vehName
                        + "」本人（例如刚更换了官方车牌展示或车身涂装）时才可执行校准。\n\n"
                        + "若官方 App 当前仍停留在另一辆车，切勿校准，否则将覆盖防串车特征。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认当前即为本车，立即校准", (d, w) -> {
                    if (app.recalibrateActiveIdentityAnchor()) {
                        host.toast("已更新「" + vehName + "」防串车锚点，远控已恢复");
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
