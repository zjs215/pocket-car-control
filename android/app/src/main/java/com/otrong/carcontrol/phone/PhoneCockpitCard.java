package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Wearable-matching native vehicle cockpit card for the phone home screen.
 *
 * <p><b>Architecture Redline 1</b>: Reads {@link WearDialConfig}, {@link CustomCarImageStore}, and
 * {@link GarageApp#officialWidgetCarPngBytes()} strictly in read-only mode; never mutates
 * {@code GalaxyWidgets.carImage()} so Bluetooth key signature verification remains intact.
 *
 * <p><b>Architecture Redline 2</b>: Mounted via {@link StageView} alongside
 * {@link KeepAliveWidgetContainer}. Whenever an official {@code AppWidgetHostView} card is bound,
 * {@link KeepAliveWidgetContainer} remains {@link View#VISIBLE} and laid out at its full
 * {@code dp(brand.heightDp)} dimensions with {@code alpha = 0f} and touch/focus passthrough
 * blocked, preserving live {@code RemoteViews} updates, {@code WidgetTree} coordinate scraping,
 * car-image extraction, and {@code PendingIntent} control dispatch.
 */
final class PhoneCockpitCard extends LinearLayout {
    static final String PREF_ENABLED_KEY = "home.nativeCockpitCard.v1";
    private static final Pattern LYNK_PLACEHOLDER_PATTERN = Pattern.compile("^功能[1-4]$");

    enum StatusTone {
        NORMAL,
        CHARGING,
        DRIVING,
        ALERT,
        MUTED
    }

    record EnergyBarModel(String kindLabel, String valueLabel, int percent, boolean fuel) {}

    record TileModel(
            CarAction slotAction,
            CarAction iconAction,
            String label,
            String subtitle,
            boolean ready,
            boolean active,
            boolean unlockedIcon,
            String blockedReason) {}

    record Model(
            boolean showTitle,
            String title,
            String motionText,
            StatusTone statusTone,
            String heroNumber,
            String heroUnit,
            String heroCaption,
            boolean showCarStage,
            WearDialConfig.CarMode carMode,
            float textScaleFactor,
            List<EnergyBarModel> energyBars,
            String updatedText,
            boolean refreshEnabled,
            boolean readOnly,
            boolean armed,
            List<TileModel> tiles) {}

    static boolean isNativeCockpitPreferred(SharedPreferences homeDisplay) {
        return homeDisplay == null || homeDisplay.getBoolean(PREF_ENABLED_KEY, true);
    }

    static void setNativeCockpitPreferred(SharedPreferences homeDisplay, boolean enabled) {
        if (homeDisplay != null) {
            homeDisplay.edit().putBoolean(PREF_ENABLED_KEY, enabled).apply();
        }
    }

    /**
     * Automatically reveals the underlying official {@code AppWidgetHostView} whenever the user
     * opted into official-card mode OR the official widget currently requires interactive login,
     * vehicle selection/configuration, or an in-widget official confirmation prompt.
     */
    static boolean shouldAutoRevealOfficialWidget(
            boolean userPrefersCockpit,
            boolean needsConfiguration,
            boolean showsSetup,
            boolean showsUnavailable,
            boolean hasOfficialConfirmation) {
        if (!userPrefersCockpit) return true;
        return needsConfiguration || showsSetup || showsUnavailable || hasOfficialConfirmation;
    }

    /**
     * Pure JVM-testable compiler converting live widget telemetry, control slots, and
     * {@link WearDialConfig.Snapshot} into a deterministic {@link Model}.
     */
    static Model compileModel(
            BrandConfig brand,
            String vehicleName,
            VehicleStatus reading,
            WearDialConfig.Snapshot dialSnapshot,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean armed,
            boolean controlBusy,
            boolean switchStateCheck) {
        BrandConfig activeBrand = brand == null ? BrandConfig.GALAXY : brand;
        VehicleStatus status = reading == null ? VehicleStatus.EMPTY : reading;
        WearDialConfig.Snapshot dial = dialSnapshot == null ? WearDialConfig.Snapshot.DEFAULT : dialSnapshot;
        WearDialConfig.BrandProfile profile = dial.brandProfile();
        Map<CarAction, BrandAdapter.Control> controls = liveControls == null ? Map.of() : liveControls;

        String resolvedTitle = (vehicleName == null || vehicleName.trim().isEmpty())
                ? activeBrand.name : vehicleName.trim();
        boolean hasAnyMetric = status.totalKm() != null
                || status.electricKm() != null
                || status.fuelKm() != null
                || status.electricPercent() != null
                || status.fuelPercent() != null;
        boolean hasReading = status.updatedAt() > 0L || hasAnyMetric;

        String rawMotion = status.motion() == null ? "" : status.motion().trim();
        StatusTone tone;
        String motionText;
        if (!hasReading) {
            tone = StatusTone.MUTED;
            motionText = "等待车况同步";
        } else {
            tone = classifyStatusTone(rawMotion);
            if (profile.minimalMeta() && tone == StatusTone.NORMAL) {
                motionText = "";
            } else {
                motionText = rawMotion.isEmpty() ? "已驻车" : rawMotion;
            }
        }

        HeroResolved hero = resolveHero(status, profile, hasAnyMetric);
        List<EnergyBarModel> bars = profile.showEnergyBars()
                ? compileEnergyBars(status, profile.heroMetric())
                : List.of();

        String updatedLabel = status.updatedLabel() == null ? "" : status.updatedLabel().trim();
        String updatedText;
        if (status.updatedAt() <= 0L || updatedLabel.isEmpty()) {
            updatedText = hasAnyMetric ? "已缓存车况" : "点右侧刷新读取";
        } else {
            updatedText = profile.minimalMeta() ? updatedLabel : ("更新于 " + updatedLabel);
        }

        List<TileModel> tiles = activeBrand.readOnly()
                ? List.of()
                : compileTiles(activeBrand, profile, controls, switchStateCheck);

        return new Model(
                profile.showTitle(),
                resolvedTitle,
                motionText,
                tone,
                hero.number(),
                hero.unit(),
                hero.caption(),
                !profile.carMode().disablesCarImage(),
                profile.carMode(),
                dial.textScale().factor,
                bars,
                updatedText,
                !controlBusy,
                activeBrand.readOnly(),
                armed,
                tiles);
    }

    private record HeroResolved(String number, String unit, String caption) {}

    private static HeroResolved resolveHero(
            VehicleStatus status,
            WearDialConfig.BrandProfile profile,
            boolean hasAnyMetric) {
        if (!hasAnyMetric) {
            return new HeroResolved("--", "km", "暂无车况数据");
        }
        WearDialConfig.HeroMetric preferred = profile.heroMetric();
        if (preferred == WearDialConfig.HeroMetric.ELEC_PCT && status.electricPercent() != null) {
            return new HeroResolved(String.valueOf(status.electricPercent()), "%", "当前电量");
        }
        if (preferred == WearDialConfig.HeroMetric.ELEC_KM && status.electricKm() != null) {
            return new HeroResolved(String.valueOf(status.electricKm()), "km", "纯电续航");
        }
        if (preferred == WearDialConfig.HeroMetric.FUEL_KM && status.fuelKm() != null) {
            return new HeroResolved(String.valueOf(status.fuelKm()), "km", "燃油续航");
        }

        Integer compiledTotal = status.totalKm();
        try {
            JSONObject compiled = WearDialConfig.compileVehicleJson(status.json(), profile);
            if (compiled != null && compiled.has("totalKm") && !compiled.isNull("totalKm")) {
                compiledTotal = compiled.optInt("totalKm");
            }
        } catch (JSONException ignored) {
            // Fall back to direct VehicleStatus fields.
        }

        boolean hasElectric = status.electricKm() != null || status.electricPercent() != null;
        boolean hasFuel = status.fuelKm() != null || status.fuelPercent() != null;

        if (compiledTotal != null && compiledTotal >= 0) {
            String caption;
            if (hasElectric && hasFuel) {
                caption = "综合续航";
            } else if (hasFuel && !hasElectric) {
                caption = "燃油续航";
            } else if (hasElectric && !hasFuel) {
                caption = "纯电续航";
            } else {
                caption = "续航里程";
            }
            return new HeroResolved(String.valueOf(compiledTotal), "km", caption);
        }
        if (status.electricKm() != null) {
            return new HeroResolved(String.valueOf(status.electricKm()), "km", "纯电续航");
        }
        if (status.fuelKm() != null) {
            return new HeroResolved(String.valueOf(status.fuelKm()), "km", "燃油续航");
        }
        if (status.electricPercent() != null) {
            return new HeroResolved(String.valueOf(status.electricPercent()), "%", "当前电量");
        }
        if (status.fuelPercent() != null) {
            return new HeroResolved(String.valueOf(status.fuelPercent()), "%", "当前油量");
        }
        return new HeroResolved("--", "km", "暂无车况数据");
    }

    private static List<EnergyBarModel> compileEnergyBars(
            VehicleStatus status,
            WearDialConfig.HeroMetric heroMetric) {
        List<EnergyBarModel> bars = new ArrayList<>(2);
        if (status.electricKm() != null || status.electricPercent() != null) {
            String value;
            if (status.electricKm() != null && status.electricPercent() != null) {
                value = heroMetric == WearDialConfig.HeroMetric.ELEC_PCT
                        ? (status.electricKm() + " km")
                        : (status.electricKm() + " km · " + status.electricPercent() + "%");
            } else if (status.electricKm() != null) {
                value = status.electricKm() + " km";
            } else {
                value = status.electricPercent() + "%";
            }
            int pct = status.electricPercent() != null
                    ? clampPercent(status.electricPercent())
                    : estimateRangePercent(status.electricKm(), status.totalKm());
            bars.add(new EnergyBarModel("纯电", value, pct, false));
        }
        if (status.fuelKm() != null || status.fuelPercent() != null) {
            String value;
            if (status.fuelKm() != null && status.fuelPercent() != null) {
                value = status.fuelKm() + " km · " + status.fuelPercent() + "%";
            } else if (status.fuelKm() != null) {
                value = status.fuelKm() + " km";
            } else {
                value = status.fuelPercent() + "%";
            }
            int pct = status.fuelPercent() != null
                    ? clampPercent(status.fuelPercent())
                    : estimateRangePercent(status.fuelKm(), status.totalKm());
            bars.add(new EnergyBarModel("燃油", value, pct, true));
        }
        return List.copyOf(bars);
    }

    private static List<TileModel> compileTiles(
            BrandConfig brand,
            WearDialConfig.BrandProfile profile,
            Map<CarAction, BrandAdapter.Control> controls,
            boolean switchStateCheck) {
        LinkedHashSet<String> sourceIds = new LinkedHashSet<>();
        for (CarAction action : controls.keySet()) {
            if (action != null) sourceIds.add(action.id);
        }
        if (sourceIds.isEmpty()) {
            for (CarAction fallback : WearDialConfig.candidateActions(brand, controls, null, profile)) {
                sourceIds.add(fallback.id);
            }
        }
        if (sourceIds.isEmpty()) return List.of();

        List<String> visibleIds = WearDialConfig.reorderAndFilterMapped(
                new JSONArray(sourceIds), brand.id, profile);
        List<TileModel> result = new ArrayList<>(visibleIds.size());
        for (String id : visibleIds) {
            CarAction slotAction = CarAction.fromId(id);
            if (slotAction == null) continue;
            BrandAdapter.Control ctrl = controls.get(slotAction);
            result.add(compileSingleTile(brand, profile, slotAction, ctrl, switchStateCheck));
        }
        return List.copyOf(result);
    }

    private static TileModel compileSingleTile(
            BrandConfig brand,
            WearDialConfig.BrandProfile profile,
            CarAction slotAction,
            BrandAdapter.Control ctrl,
            boolean switchStateCheck) {
        boolean directionUnknownBypass = !switchStateCheck && GarageApp.isDirectionUnknownBlock(ctrl);
        boolean ready = ctrl != null && ctrl.target() != null && (ctrl.ready() || directionUnknownBypass);

        CarAction iconAction = resolveSemanticIconAction(brand, slotAction, ctrl);
        String slotState = ctrl == null || ctrl.slotState() == null ? "" : ctrl.slotState().trim();
        ControlDirection dir = resolveEffectiveDirection(ctrl);
        boolean lynkSlot = slotAction.id.startsWith("lynk_");
        boolean verifiedLynk = !lynkSlot || isVerifiedLynkControl(ctrl);

        String customLabel = WearDialConfig.normalizeCustomLabel(profile.customLabels().get(slotAction.id));
        if (!verifiedLynk) {
            customLabel = "";
        }

        String label = !customLabel.isEmpty()
                ? customLabel
                : resolveDefaultTileLabel(brand, slotAction, ctrl, dir, verifiedLynk);

        boolean isLockTile = iconAction == CarAction.LOCK
                || (ctrl != null && ctrl.target() != null && ctrl.target().isLynkLock());
        boolean active = false;
        boolean unlockedIcon = false;
        String subtitle = "";

        if ("loading".equals(slotState)) {
            subtitle = "同步中";
        } else if (isLockTile) {
            String lockState = ctrl != null && ctrl.target() != null ? ctrl.target().lockState() : "";
            if (dir == ControlDirection.LOCK || "on".equals(slotState)
                    || WidgetTree.UNLOCKED.equalsIgnoreCase(lockState)) {
                active = true;
                unlockedIcon = true;
                subtitle = "当前未锁";
            } else if (dir == ControlDirection.UNLOCK || WidgetTree.LOCKED.equalsIgnoreCase(lockState)) {
                subtitle = "已上锁";
            }
        } else if ("on".equals(slotState) || dir == ControlDirection.CLOSE) {
            active = true;
            subtitle = slotAction.isWindow()
                    || (ctrl != null && ctrl.target() != null && ctrl.target().isLynkWindow())
                    ? "车窗已开" : "已开启";
        } else if (!verifiedLynk) {
            subtitle = "点此标记";
        }

        String blockedReason = ready
                ? ""
                : (ctrl != null && !ctrl.blockedReason().isEmpty()
                        ? ctrl.blockedReason()
                        : (!verifiedLynk ? "请先识别或手动标记领克按钮" : "当前按钮暂不可用，请刷新车况"));

        return new TileModel(slotAction, iconAction, label, subtitle, ready, active, unlockedIcon, blockedReason);
    }

    private static CarAction resolveSemanticIconAction(
            BrandConfig brand,
            CarAction slotAction,
            BrandAdapter.Control ctrl) {
        if (brand == BrandConfig.LYNKCO || slotAction.id.startsWith("lynk_")) {
            CarAction semantic = QuickTiles.lynkTileAction(ctrl);
            if (semantic != null) return semantic;
        }
        return switch (slotAction) {
            case UNLOCK -> CarAction.LOCK;
            case CLIMATE_TOGGLE -> CarAction.CLIMATE;
            case WINDOW_TOGGLE -> CarAction.WINDOW_OPEN;
            default -> slotAction;
        };
    }

    private static ControlDirection resolveEffectiveDirection(BrandAdapter.Control ctrl) {
        if (ctrl == null) return null;
        if (ctrl.wearDirection() != null) return ctrl.wearDirection();
        return ctrl.target() == null ? null : ctrl.target().direction();
    }

    private static boolean isVerifiedLynkControl(BrandAdapter.Control ctrl) {
        if (ctrl == null || "unknown".equals(ctrl.slotState())) return false;
        String slotLabel = ctrl.slotLabel() == null ? "" : ctrl.slotLabel().trim();
        return !slotLabel.isEmpty()
                && !"待验证".equals(slotLabel)
                && !LYNK_PLACEHOLDER_PATTERN.matcher(slotLabel).matches();
    }

    private static String resolveDefaultTileLabel(
            BrandConfig brand,
            CarAction slotAction,
            BrandAdapter.Control ctrl,
            ControlDirection dir,
            boolean verifiedLynk) {
        if (slotAction.id.startsWith("lynk_") && !verifiedLynk) {
            return "待验证";
        }
        if (ctrl != null && ctrl.slotLabel() != null && !ctrl.slotLabel().trim().isEmpty()) {
            return ctrl.slotLabel().trim();
        }
        if (slotAction == CarAction.LOCK) {
            if (dir == ControlDirection.LOCK) return "上锁";
            if (dir == ControlDirection.UNLOCK) return "解锁";
            return "车锁";
        }
        if (slotAction.isWindow() && dir == ControlDirection.CLOSE) {
            return "关窗";
        }
        if (brand.controls != null && brand.controls.isIconButtons()) {
            String mapped = brand.controls.actionLabels().get(slotAction);
            if (mapped != null && !mapped.trim().isEmpty()) {
                return compactActionName(slotAction, mapped.trim());
            }
        }
        return compactActionName(slotAction, slotAction.label);
    }

    private static String compactActionName(CarAction action, String fallback) {
        return switch (action) {
            case WINDOW_VENT -> "窗微开";
            case WINDOW_OPEN -> "窗全开";
            case WINDOW_TOGGLE -> "车窗";
            case HEAT -> "快升温";
            case COOL -> "快降温";
            case SENTRY -> "哨兵";
            case CHARGE_PORT -> "充电口";
            case LI_WHEEL -> "方向盘热";
            default -> fallback;
        };
    }

    static StatusTone classifyStatusTone(String motion) {
        if (motion == null || motion.trim().isEmpty()) return StatusTone.NORMAL;
        String m = motion.trim();
        if (m.contains("充电")) return StatusTone.CHARGING;
        if (m.contains("行驶") || m.contains("驾驶") || m.contains("移动")) return StatusTone.DRIVING;
        if (WearDialConfig.isAlertMotion(m)) return StatusTone.ALERT;
        return StatusTone.NORMAL;
    }

    private static int clampPercent(int pct) {
        return Math.max(0, Math.min(100, pct));
    }

    private static int estimateRangePercent(Integer partKm, Integer totalKm) {
        if (partKm == null || partKm <= 0) return 0;
        if (totalKm != null && totalKm > 0) {
            return clampPercent(Math.round((partKm * 100f) / Math.max(partKm, totalKm)));
        }
        return clampPercent(Math.round((partKm * 100f) / 500f));
    }

    /**
     * Computes row sizes for {@code 1..5} control tiles so every count renders symmetrically:
     * {@code 1 -> [1]}, {@code 2 -> [2]}, {@code 3 -> [3]}, {@code 4 -> [2, 2]}, {@code 5 -> [3, 2]}.
     */
    static List<Integer> tileRowCounts(int totalTiles) {
        if (totalTiles <= 0) return List.of();
        return switch (totalTiles) {
            case 1 -> List.of(1);
            case 2 -> List.of(2);
            case 3 -> List.of(3);
            case 4 -> List.of(2, 2);
            default -> List.of(3, Math.min(3, totalTiles - 3));
        };
    }

    /**
     * Keep-alive wrapper around the bound official {@code AppWidgetHostView}.
     * Blocks all touch and accessibility focus traversal when {@code ghostKeepAlive} is active
     * while keeping {@code View.VISIBLE} and exact layout dimensions intact.
     */
    static final class KeepAliveWidgetContainer extends FrameLayout {
        private boolean ghostKeepAlive;

        KeepAliveWidgetContainer(Context context, int cornerRadiusPx) {
            super(context);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadiusPx);
                }
            });
            setClipToOutline(true);
        }

        void setGhostKeepAlive(boolean ghost) {
            this.ghostKeepAlive = ghost;
            setAlpha(ghost ? 0f : 1f);
            setImportantForAccessibility(ghost
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            setDescendantFocusability(ghost
                    ? ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    : ViewGroup.FOCUS_AFTER_DESCENDANTS);
            if (ghost) {
                clearFocus();
            }
        }

        boolean isGhostKeepAlive() {
            return ghostKeepAlive;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            return !ghostKeepAlive && super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return ghostKeepAlive || super.onInterceptTouchEvent(ev);
        }
    }

    /**
     * Dual-layer stage hosting {@link KeepAliveWidgetContainer} (layer 0) and
     * {@link PhoneCockpitCard} (layer 1).
     *
     * <p>Always measures and lays out {@link KeepAliveWidgetContainer} at
     * {@code (width, widgetTargetHeightPx)} whenever a card is bound, while sizing the stage's
     * visible height to {@link PhoneCockpitCard} when native cockpit mode is active.
     */
    static final class StageView extends FrameLayout {
        private final KeepAliveWidgetContainer widgetContainer;
        private final PhoneCockpitCard cockpitCard;
        private int widgetTargetHeightPx;
        private boolean hasBoundCard;
        private boolean showingCockpit;

        StageView(
                Context context,
                KeepAliveWidgetContainer widgetContainer,
                PhoneCockpitCard cockpitCard,
                int initialWidgetHeightPx) {
            super(context);
            this.widgetContainer = Objects.requireNonNull(widgetContainer, "widgetContainer");
            this.cockpitCard = Objects.requireNonNull(cockpitCard, "cockpitCard");
            this.widgetTargetHeightPx = Math.max(1, initialWidgetHeightPx);
            setClipChildren(true);
            setClipToPadding(true);
            addView(widgetContainer, new LayoutParams(LayoutParams.MATCH_PARENT, this.widgetTargetHeightPx));
            addView(cockpitCard, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            cockpitCard.setVisibility(View.GONE);
        }

        KeepAliveWidgetContainer widgetContainer() {
            return widgetContainer;
        }

        PhoneCockpitCard cockpitCard() {
            return cockpitCard;
        }

        boolean isShowingCockpit() {
            return hasBoundCard && showingCockpit;
        }

        void updateStageState(boolean hasCard, int targetWidgetHeightPx, boolean showCockpit) {
            int safeHeight = Math.max(1, targetWidgetHeightPx);
            boolean layoutChanged = this.hasBoundCard != hasCard
                    || this.widgetTargetHeightPx != safeHeight
                    || this.showingCockpit != showCockpit;
            this.hasBoundCard = hasCard;
            this.widgetTargetHeightPx = safeHeight;
            this.showingCockpit = showCockpit;

            if (!hasCard) {
                widgetContainer.setGhostKeepAlive(false);
                widgetContainer.setVisibility(View.GONE);
                cockpitCard.setVisibility(View.GONE);
                setVisibility(View.GONE);
                if (layoutChanged) requestLayout();
                return;
            }

            setVisibility(View.VISIBLE);
            // Architecture Redline 2: NEVER set widgetContainer to GONE/INVISIBLE while hasCard is true.
            widgetContainer.setVisibility(View.VISIBLE);
            widgetContainer.setGhostKeepAlive(showCockpit);
            cockpitCard.setVisibility(showCockpit ? View.VISIBLE : View.GONE);
            if (layoutChanged) {
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            if (!hasBoundCard) {
                setMeasuredDimension(width, 0);
                return;
            }
            int exactWidth = MeasureSpec.makeMeasureSpec(Math.max(0, width), MeasureSpec.EXACTLY);
            int exactWidgetHeight = MeasureSpec.makeMeasureSpec(widgetTargetHeightPx, MeasureSpec.EXACTLY);
            widgetContainer.measure(exactWidth, exactWidgetHeight);

            if (showingCockpit) {
                int unspecifiedHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                cockpitCard.measure(exactWidth, unspecifiedHeight);
                setMeasuredDimension(width, cockpitCard.getMeasuredHeight());
            } else {
                setMeasuredDimension(width, widgetTargetHeightPx);
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            if (!hasBoundCard) return;
            int width = Math.max(0, right - left);
            // Always lay out widgetContainer at its full brand height so RemoteViews & WidgetTree bounds stay 100% valid.
            widgetContainer.layout(0, 0, width, widgetTargetHeightPx);
            if (showingCockpit) {
                cockpitCard.layout(0, 0, width, cockpitCard.getMeasuredHeight());
            }
        }
    }

    // --- UI Fields ---
    private final PhoneUiKit ui;
    private final Runnable onRefreshClicked;
    private final Runnable onOpenStudioClicked;
    private final Runnable onRequestArmClicked;
    private final Consumer<TileModel> onTileClicked;

    private final View statusDotView;
    private final GradientDrawable statusDotDrawable;
    private final TextView titleView;
    private final TextView motionPillView;
    private final TextView updatedView;
    private final TextView refreshPillView;

    private final LinearLayout heroRow;
    private final LinearLayout heroTextColumn;
    private final TextView heroCaptionView;
    private final LinearLayout heroValueLine;
    private final TextView heroNumberView;
    private final TextView heroUnitView;
    private final CarStageCanvasView carStageView;

    private final LinearLayout energyBarsContainer;
    private final LinearLayout tilesGridContainer;
    private final TextView armHintStrip;

    private ThemeStyles.Palette activePalette;
    private GarageApp lastRenderedApp;
    private Model lastRenderedModel;
    private Map<CarAction, BrandAdapter.Control> lastRenderedControls = Map.of();
    private StatusTone currentTone = StatusTone.NORMAL;
    private String cachedCarBitmapKey = "";
    private String cachedAutoBrandId = "";
    private Bitmap cachedCarBitmap;
    private String cachedControlIconsBrandId = "";
    private Boolean cachedControlIconsDay;
    private final Map<String, String> cachedControlIconHashes = new LinkedHashMap<>();
    private final Map<String, Bitmap> cachedControlIconBitmaps = new LinkedHashMap<>();

    PhoneCockpitCard(
            Context context,
            PhoneUiKit ui,
            Runnable onRefreshClicked,
            Runnable onOpenStudioClicked,
            Runnable onRequestArmClicked,
            Consumer<TileModel> onTileClicked) {
        super(context);
        this.ui = Objects.requireNonNull(ui, "ui");
        this.onRefreshClicked = onRefreshClicked == null ? () -> {} : onRefreshClicked;
        this.onOpenStudioClicked = onOpenStudioClicked == null ? () -> {} : onOpenStudioClicked;
        this.onRequestArmClicked = onRequestArmClicked == null ? () -> {} : onRequestArmClicked;
        this.onTileClicked = onTileClicked == null ? tile -> {} : onTileClicked;

        setOrientation(VERTICAL);
        setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(16));

        // 1. Top Header Bar: Status Dot + Vehicle Title + Motion Pill + Updated Time + Refresh Pill
        LinearLayout topBar = ui.row();
        LinearLayout leftIdentity = ui.row();

        statusDotDrawable = new GradientDrawable();
        statusDotDrawable.setShape(GradientDrawable.OVAL);
        statusDotView = new View(context);
        statusDotView.setBackground(statusDotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dotLp.setMarginEnd(ui.dp(7));
        leftIdentity.addView(statusDotView, dotLp);

        titleView = ui.text("", 16, PhoneUiKit.INK, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(-2, -2);
        titleLp.setMarginEnd(ui.dp(7));
        leftIdentity.addView(titleView, titleLp);

        motionPillView = new TextView(context);
        motionPillView.setSingleLine(true);
        motionPillView.setEllipsize(TextUtils.TruncateAt.END);
        motionPillView.setTextSize(11.5f);
        motionPillView.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2));
        leftIdentity.addView(motionPillView, new LinearLayout.LayoutParams(-2, -2));

        topBar.addView(leftIdentity, new LinearLayout.LayoutParams(0, -2, 1f));

        updatedView = ui.text("", 11, PhoneUiKit.MUTED, false);
        updatedView.setSingleLine(true);
        LinearLayout.LayoutParams updatedLp = new LinearLayout.LayoutParams(-2, -2);
        updatedLp.setMarginEnd(ui.dp(8));
        topBar.addView(updatedView, updatedLp);

        refreshPillView = new TextView(context);
        refreshPillView.setText("刷新");
        refreshPillView.setTextSize(12f);
        refreshPillView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        refreshPillView.setGravity(Gravity.CENTER);
        refreshPillView.setMinHeight(ui.dp(30));
        refreshPillView.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        refreshPillView.setContentDescription("刷新车况");
        refreshPillView.setFocusable(true);
        refreshPillView.setOnClickListener(v -> this.onRefreshClicked.run());
        ui.themeStyles().bind(refreshPillView, (view, palette) -> styleRefreshPill((TextView) view, palette));
        topBar.addView(refreshPillView, new LinearLayout.LayoutParams(-2, -2));
        addView(topBar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        ui.themeStyles().bind(motionPillView, (view, palette) -> {
            styleStatusTone(palette);
        });

        // 2. Hero Range & Car Artwork Showcase Row
        heroRow = new LinearLayout(context);
        heroRow.setOrientation(HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams heroRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        heroRowLp.topMargin = ui.dp(10);

        heroTextColumn = ui.column();
        heroCaptionView = ui.text("续航里程", 12, PhoneUiKit.MUTED, false);
        heroCaptionView.setSingleLine(true);
        heroTextColumn.addView(heroCaptionView, new LayoutParams(-2, -2));

        heroValueLine = new LinearLayout(context);
        heroValueLine.setOrientation(HORIZONTAL);
        heroValueLine.setBaselineAligned(true);
        LayoutParams valueLineLp = new LayoutParams(-2, -2);
        valueLineLp.topMargin = ui.dp(1);

        heroNumberView = ui.text("--", 40, PhoneUiKit.INK, true);
        heroNumberView.setSingleLine(true);
        heroNumberView.setIncludeFontPadding(false);
        heroNumberView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        heroValueLine.addView(heroNumberView, new LayoutParams(-2, -2));

        heroUnitView = ui.text("km", 15, PhoneUiKit.MINT, true);
        heroUnitView.setSingleLine(true);
        LayoutParams unitLp = new LayoutParams(-2, -2);
        unitLp.setMarginStart(ui.dp(4));
        heroValueLine.addView(heroUnitView, unitLp);

        heroTextColumn.addView(heroValueLine, valueLineLp);
        heroRow.addView(heroTextColumn, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.92f));

        carStageView = new CarStageCanvasView(context);
        carStageView.setContentDescription("车辆外观预览，点击可定制车图");
        carStageView.setOnClickListener(v -> this.onOpenStudioClicked.run());
        LayoutParams carStageLp = new LayoutParams(0, ui.dp(92), 1.08f);
        carStageLp.setMarginStart(ui.dp(8));
        heroRow.addView(carStageView, carStageLp);
        addView(heroRow, heroRowLp);

        // 3. Energy Breakdown Bars Container
        energyBarsContainer = new LinearLayout(context);
        energyBarsContainer.setOrientation(HORIZONTAL);
        LayoutParams barsLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        barsLp.topMargin = ui.dp(10);
        addView(energyBarsContainer, barsLp);

        // 4. Responsive 1..5 Control Tiles Container
        tilesGridContainer = ui.column();
        LayoutParams tilesLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tilesLp.topMargin = ui.dp(12);
        addView(tilesGridContainer, tilesLp);

        // 5. Optional Unarmed Prompt Strip
        armHintStrip = new TextView(context);
        armHintStrip.setText("车控未开启 · 点此开启「允许车控」后可直接点击上方按键控车");
        armHintStrip.setTextSize(12f);
        armHintStrip.setGravity(Gravity.CENTER);
        armHintStrip.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
        armHintStrip.setFocusable(true);
        armHintStrip.setOnClickListener(v -> this.onRequestArmClicked.run());
        ui.themeStyles().bind(armHintStrip, (view, palette) -> styleArmStrip((TextView) view, palette));
        LayoutParams armLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        armLp.topMargin = ui.dp(9);
        armHintStrip.setVisibility(View.GONE);
        addView(armHintStrip, armLp);

        ui.themeStyles().bind(this, (view, palette) -> {
            activePalette = palette;
            applyCardSurface(view, palette);
            carStageView.invalidate();
            if (lastRenderedModel != null) {
                renderEnergyBars(lastRenderedModel.energyBars(), lastRenderedModel.textScaleFactor());
                Map<String, Bitmap> officialIcons = resolveControlIconBitmaps(
                        lastRenderedApp,
                        lastRenderedControls,
                        !lastRenderedModel.refreshEnabled(),
                        palette == ThemeStyles.DAY);
                renderControlTiles(
                        lastRenderedModel.tiles(),
                        lastRenderedModel.textScaleFactor(),
                        lastRenderedModel.refreshEnabled(),
                        officialIcons);
            }
        });
    }

    void render(GarageApp app, Model model) {
        render(app, model, app == null ? Map.of() : app.resolveLiveControlsSnapshot());
    }

    void render(GarageApp app, Model model, Map<CarAction, BrandAdapter.Control> liveControls) {
        if (model == null) return;
        this.lastRenderedApp = app;
        this.lastRenderedModel = model;
        this.lastRenderedControls = liveControls == null ? Map.of() : liveControls;
        float scale = model.textScaleFactor();
        currentTone = model.statusTone();

        titleView.setVisibility(model.showTitle() ? View.VISIBLE : View.GONE);
        titleView.setText(model.title());
        titleView.setTextSize(15.5f * scale);

        boolean showMotion = !model.motionText().isEmpty();
        motionPillView.setVisibility(showMotion ? View.VISIBLE : View.GONE);
        motionPillView.setText(model.motionText());
        styleStatusTone(activePalette);

        updatedView.setText(model.updatedText());
        refreshPillView.setEnabled(model.refreshEnabled());
        refreshPillView.setAlpha(model.refreshEnabled() ? 1f : 0.5f);

        heroCaptionView.setText(model.heroCaption());
        heroCaptionView.setTextSize(12f * scale);
        heroNumberView.setText(model.heroNumber());
        heroUnitView.setText(model.heroUnit());

        Bitmap carBmp = model.showCarStage()
                ? resolveCarBitmap(app, model.carMode(), !model.refreshEnabled())
                : null;
        boolean showRealCarStage = carBmp != null
                && !carBmp.isRecycled()
                && carBmp.getWidth() > 0
                && carBmp.getHeight() > 0;
        if (showRealCarStage) {
            carStageView.setCarBitmap(carBmp);
            carStageView.setVisibility(View.VISIBLE);
            heroTextColumn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            heroValueLine.setGravity(Gravity.START | Gravity.BOTTOM);
            LayoutParams textLp = (LayoutParams) heroTextColumn.getLayoutParams();
            textLp.width = 0;
            textLp.weight = 0.92f;
            heroTextColumn.setLayoutParams(textLp);
            heroNumberView.setTextSize(38f * scale);
            heroUnitView.setTextSize(15f * scale);
        } else {
            carStageView.setCarBitmap(null);
            carStageView.setVisibility(View.GONE);
            heroTextColumn.setGravity(Gravity.CENTER_HORIZONTAL);
            heroValueLine.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            LayoutParams textLp = (LayoutParams) heroTextColumn.getLayoutParams();
            textLp.width = LayoutParams.MATCH_PARENT;
            textLp.weight = 1f;
            heroTextColumn.setLayoutParams(textLp);
            heroNumberView.setTextSize(46f * scale);
            heroUnitView.setTextSize(17f * scale);
        }

        renderEnergyBars(model.energyBars(), scale);
        Map<String, Bitmap> officialIcons = resolveControlIconBitmaps(
                app, this.lastRenderedControls, !model.refreshEnabled(), activePalette == ThemeStyles.DAY);
        renderControlTiles(model.tiles(), scale, model.refreshEnabled(), officialIcons);

        boolean showArmPrompt = !model.readOnly() && !model.armed() && !model.tiles().isEmpty();
        armHintStrip.setVisibility(showArmPrompt ? View.VISIBLE : View.GONE);
    }

    static boolean shouldRetainPreviousAutoCarBitmap(
            String currentBrandId,
            String cachedAutoBrandId,
            boolean hasCachedBitmap,
            boolean cardDisablesCarImage,
            boolean widgetRefreshingOrControlBusy) {
        return hasCachedBitmap
                && currentBrandId != null
                && !currentBrandId.isEmpty()
                && currentBrandId.equals(cachedAutoBrandId)
                && !cardDisablesCarImage
                && widgetRefreshingOrControlBusy;
    }

    private Bitmap resolveCarBitmap(GarageApp app, WearDialConfig.CarMode carMode, boolean controlBusy) {
        if (app == null || carMode == null || carMode.disablesCarImage()) return null;
        String brandId = app.brand == null ? "GALAXY" : app.brand.id;
        CustomCarImageStore store = app.customCarImages();

        if (carMode == WearDialConfig.CarMode.CUSTOM && store != null && store.hasCustomImage(brandId)) {
            File f = store.fileForBrand(brandId);
            String customKey = "custom:" + brandId + ":" + f.lastModified() + ":" + f.length();
            if (customKey.equals(cachedCarBitmapKey)
                    && cachedCarBitmap != null && !cachedCarBitmap.isRecycled()) {
                return cachedCarBitmap;
            }
            byte[] customBytes = store.readCustomPngBytes(brandId);
            Bitmap decodedCustom = (customBytes != null && customBytes.length > 0)
                    ? BitmapFactory.decodeByteArray(customBytes, 0, customBytes.length)
                    : null;
            if (decodedCustom != null) {
                cachedCarBitmapKey = customKey;
                cachedAutoBrandId = "";
                cachedCarBitmap = decodedCustom;
                return cachedCarBitmap;
            }
        }

        CarImage.Packaged official = app.cockpitOfficialCarImage();
        if (official != null) {
            String autoKey = "auto:" + brandId + ":" + official.hash();
            if (autoKey.equals(cachedCarBitmapKey)
                    && cachedCarBitmap != null && !cachedCarBitmap.isRecycled()) {
                return cachedCarBitmap;
            }
            byte[] pngBytes = app.officialWidgetCarPngBytes();
            Bitmap decodedOfficial = (pngBytes != null && pngBytes.length > 0)
                    ? BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.length)
                    : null;
            if (decodedOfficial != null) {
                cachedCarBitmapKey = autoKey;
                cachedAutoBrandId = brandId;
                cachedCarBitmap = decodedOfficial;
                return cachedCarBitmap;
            }
        }

        boolean hasCached = cachedCarBitmap != null && !cachedCarBitmap.isRecycled();
        boolean cardDisables = app.widgets != null && app.widgets.currentCardDisablesCarImage();
        boolean refreshingOrBusy = controlBusy
                || (app.widgets != null && app.widgets.isPrimaryCarImageRefreshing());
        if (shouldRetainPreviousAutoCarBitmap(
                brandId, cachedAutoBrandId, hasCached, cardDisables, refreshingOrBusy)) {
            return cachedCarBitmap;
        }

        cachedCarBitmapKey = "auto:" + brandId + ":none";
        cachedAutoBrandId = "";
        cachedCarBitmap = null;
        return null;
    }

    static boolean shouldUseOfficialControlIcon(TileModel tile, boolean hasOfficialBitmap) {
        if (tile == null || !hasOfficialBitmap) return false;
        if (tile.slotAction().id.startsWith("lynk_") && "待验证".equals(tile.label())) {
            return false;
        }
        return true;
    }

    static Map<String, String> mergeControlIconHashesForFrame(
            String currentBrandId,
            boolean themeDay,
            String cachedBrandId,
            Boolean cachedDay,
            Map<String, String> previousHashes,
            Map<String, String> incomingHashes,
            boolean widgetRefreshingOrControlBusy) {
        boolean sameContext = currentBrandId != null
                && !currentBrandId.isEmpty()
                && currentBrandId.equals(cachedBrandId)
                && cachedDay != null
                && cachedDay == themeDay;
        Map<String, String> base = (sameContext && previousHashes != null)
                ? new LinkedHashMap<>(previousHashes)
                : new LinkedHashMap<>();
        if (incomingHashes != null && !incomingHashes.isEmpty()) {
            if (widgetRefreshingOrControlBusy) {
                base.putAll(incomingHashes);
                return base;
            }
            return new LinkedHashMap<>(incomingHashes);
        }
        if (sameContext && widgetRefreshingOrControlBusy) {
            return base;
        }
        return new LinkedHashMap<>();
    }

    private Map<String, Bitmap> resolveControlIconBitmaps(
            GarageApp app,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean controlBusy,
            boolean themeDay) {
        if (app == null || app.brand == null || app.brand.readOnly()) {
            cachedControlIconsBrandId = "";
            cachedControlIconsDay = null;
            cachedControlIconHashes.clear();
            cachedControlIconBitmaps.clear();
            return Map.of();
        }
        String brandId = app.brand.id;
        boolean sameContext = brandId.equals(cachedControlIconsBrandId)
                && cachedControlIconsDay != null
                && cachedControlIconsDay == themeDay;
        if (!sameContext) {
            cachedControlIconHashes.clear();
            cachedControlIconBitmaps.clear();
            cachedControlIconsBrandId = brandId;
            cachedControlIconsDay = themeDay;
        }

        Map<String, CarImage.Packaged> extracted = app.cockpitOfficialControlIcons(liveControls, themeDay);
        Map<String, String> incomingHashes = new LinkedHashMap<>();
        for (Map.Entry<String, CarImage.Packaged> entry : extracted.entrySet()) {
            CarImage.Packaged pkg = entry.getValue();
            if (pkg != null && !pkg.hash().isEmpty() && !pkg.chunks().isEmpty()) {
                incomingHashes.put(entry.getKey(), pkg.hash());
            }
        }

        boolean refreshingOrBusy = controlBusy
                || (app.widgets != null && app.widgets.isPrimaryCarImageRefreshing());
        Map<String, String> targetHashes = mergeControlIconHashesForFrame(
                brandId,
                themeDay,
                cachedControlIconsBrandId,
                cachedControlIconsDay,
                cachedControlIconHashes,
                incomingHashes,
                refreshingOrBusy);

        cachedControlIconHashes.keySet().retainAll(targetHashes.keySet());
        cachedControlIconBitmaps.keySet().retainAll(targetHashes.keySet());

        for (Map.Entry<String, String> entry : targetHashes.entrySet()) {
            String actionId = entry.getKey();
            String wantedHash = entry.getValue();
            Bitmap existing = cachedControlIconBitmaps.get(actionId);
            if (wantedHash.equals(cachedControlIconHashes.get(actionId))
                    && existing != null && !existing.isRecycled()) {
                continue;
            }
            CarImage.Packaged pkg = extracted.get(actionId);
            if (pkg == null) continue;
            Bitmap decoded = decodePackagedPng(pkg);
            if (decoded != null) {
                cachedControlIconHashes.put(actionId, wantedHash);
                cachedControlIconBitmaps.put(actionId, decoded);
            }
        }
        return cachedControlIconBitmaps.isEmpty() ? Map.of() : Map.copyOf(cachedControlIconBitmaps);
    }

    private static Bitmap decodePackagedPng(CarImage.Packaged packaged) {
        if (packaged == null || packaged.chunks().isEmpty()) return null;
        try {
            byte[] png = Base64.getDecoder().decode(String.join("", packaged.chunks()));
            return png.length > 0 ? BitmapFactory.decodeByteArray(png, 0, png.length) : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private void renderEnergyBars(List<EnergyBarModel> bars, float scale) {
        energyBarsContainer.removeAllViews();
        if (bars == null || bars.isEmpty()) {
            energyBarsContainer.setVisibility(View.GONE);
            return;
        }
        energyBarsContainer.setVisibility(View.VISIBLE);
        ThemeStyles.Palette palette = activePalette;
        boolean day = palette == ThemeStyles.DAY;

        for (int i = 0; i < bars.size(); i++) {
            EnergyBarModel bar = bars.get(i);
            LinearLayout col = ui.column();
            col.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(9));
            int cardBg = day ? 0x120e2538 : 0x26000000;
            col.setBackground(ui.rounded(cardBg, 12));

            LinearLayout header = ui.row();
            TextView kindView = new TextView(getContext());
            kindView.setText(bar.kindLabel());
            kindView.setTextSize(11.5f * scale);
            kindView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            kindView.setTextColor(bar.fuel()
                    ? (day ? 0xff1d68bd : 0xff78bcff)
                    : (day ? 0xff157a5c : 0xff6fe7b8));
            header.addView(kindView, new LayoutParams(0, -2, 1f));

            TextView valView = new TextView(getContext());
            valView.setText(bar.valueLabel());
            valView.setTextSize(11.5f * scale);
            valView.setSingleLine(true);
            valView.setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette));
            header.addView(valView, new LayoutParams(-2, -2));
            col.addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            EnergyTrackView track = new EnergyTrackView(getContext(), bar.percent(), bar.fuel(), day);
            LayoutParams trackLp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(6));
            trackLp.topMargin = ui.dp(6);
            col.addView(track, trackLp);

            LayoutParams colLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) colLp.setMarginStart(ui.dp(8));
            energyBarsContainer.addView(col, colLp);
        }
    }

    private void renderControlTiles(
            List<TileModel> tiles,
            float scale,
            boolean interactionEnabled,
            Map<String, Bitmap> officialIcons) {
        tilesGridContainer.removeAllViews();
        if (tiles == null || tiles.isEmpty()) {
            tilesGridContainer.setVisibility(View.GONE);
            return;
        }
        tilesGridContainer.setVisibility(View.VISIBLE);
        ThemeStyles.Palette palette = activePalette;
        Map<String, Bitmap> icons = officialIcons == null ? Map.of() : officialIcons;

        List<Integer> rowSizes = tileRowCounts(tiles.size());
        int cursor = 0;
        for (int rowIndex = 0; rowIndex < rowSizes.size(); rowIndex++) {
            int cols = rowSizes.get(rowIndex);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            for (int colIndex = 0; colIndex < cols && cursor < tiles.size(); colIndex++, cursor++) {
                TileModel tile = tiles.get(cursor);
                Bitmap officialBmp = icons.get(tile.slotAction().id);
                View tileView = buildControlTileView(tile, scale, interactionEnabled, palette, officialBmp);
                LayoutParams cellLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (colIndex > 0) cellLp.setMarginStart(ui.dp(8));
                row.addView(tileView, cellLp);
            }
            LayoutParams rowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            if (rowIndex > 0) rowLp.topMargin = ui.dp(8);
            tilesGridContainer.addView(row, rowLp);
        }
    }

    private View buildControlTileView(
            TileModel tile,
            float scale,
            boolean interactionEnabled,
            ThemeStyles.Palette palette,
            Bitmap officialIconBitmap) {
        boolean day = palette == ThemeStyles.DAY;
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setMinimumHeight(ui.dp(54));
        cell.setPadding(ui.dp(11), ui.dp(9), ui.dp(10), ui.dp(9));
        cell.setFocusable(true);

        int fillColor;
        int strokeColor;
        if (tile.active()) {
            fillColor = PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette);
            strokeColor = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00ffffff) | 0x88000000;
        } else {
            fillColor = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
            strokeColor = day ? 0x1c10283c : 0x26ffffff;
        }
        GradientDrawable bg = ui.rounded(fillColor, 14);
        bg.setStroke(Math.max(1, ui.dp(1)), strokeColor);
        int rippleColor = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00ffffff) | 0x2c000000;
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null));
        cell.setAlpha(tile.ready() && interactionEnabled ? 1f : 0.62f);

        ImageView icon = new ImageView(getContext());
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        boolean hasOfficialBmp = officialIconBitmap != null
                && !officialIconBitmap.isRecycled()
                && officialIconBitmap.getWidth() > 0
                && officialIconBitmap.getHeight() > 0;
        LayoutParams iconLp;
        if (shouldUseOfficialControlIcon(tile, hasOfficialBmp)) {
            icon.setImageTintList(null);
            icon.clearColorFilter();
            icon.setImageBitmap(officialIconBitmap);
            iconLp = new LayoutParams(ui.dp(24), ui.dp(24));
        } else {
            int iconRes = tile.unlockedIcon()
                    ? R.drawable.ic_tile_unlocked
                    : QuickTiles.iconFor(tile.iconAction());
            icon.setImageResource(iconRes);
            int iconTint = tile.active()
                    ? PhoneUiKit.foreground(PhoneUiKit.MINT, palette)
                    : PhoneUiKit.foreground(tile.ready() ? PhoneUiKit.INK : PhoneUiKit.MUTED, palette);
            icon.setImageTintList(ColorStateList.valueOf(iconTint));
            iconLp = new LayoutParams(ui.dp(20), ui.dp(20));
        }
        iconLp.setMarginEnd(ui.dp(9));
        cell.addView(icon, iconLp);

        LinearLayout textCol = ui.column();
        TextView title = new TextView(getContext());
        title.setText(tile.label());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextSize(13.5f * scale);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(tile.active()
                ? PhoneUiKit.foreground(PhoneUiKit.MINT, palette)
                : PhoneUiKit.foreground(PhoneUiKit.INK, palette));
        textCol.addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        if (!tile.subtitle().isEmpty()) {
            TextView sub = new TextView(getContext());
            sub.setText(tile.subtitle());
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setTextSize(10.5f * Math.min(1.08f, scale));
            sub.setTextColor(tile.active()
                    ? PhoneUiKit.foreground(PhoneUiKit.MINT, palette)
                    : PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
            textCol.addView(sub, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }

        cell.addView(textCol, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        cell.setContentDescription(tile.subtitle().isEmpty()
                ? tile.label()
                : (tile.label() + "，" + tile.subtitle()));
        cell.setOnClickListener(v -> {
            if (interactionEnabled) {
                onTileClicked.accept(tile);
            }
        });
        return cell;
    }

    private void applyCardSurface(View view, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int surface = PhoneUiKit.surfaceColor(PhoneUiKit.PANEL, palette);
        GradientDrawable drawable = ui.rounded(surface, 20);
        drawable.setStroke(Math.max(1, ui.dp(1)), day ? 0x220f2940 : 0x2c9ac6e8);
        view.setBackground(drawable);
    }

    private void styleRefreshPill(TextView view, ThemeStyles.Palette palette) {
        int bg = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
        int fg = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
        GradientDrawable shape = ui.rounded(bg, 15);
        int ripple = (fg & 0x00ffffff) | 0x28000000;
        view.setTextColor(fg);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
    }

    private void styleArmStrip(TextView view, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int bg = day ? 0xffffefd6 : 0xff3b2714;
        int fg = day ? 0xff8d4b13 : 0xffffc478;
        GradientDrawable shape = ui.rounded(bg, 11);
        shape.setStroke(Math.max(1, ui.dp(1)), day ? 0x338d4b13 : 0x44ffc478);
        view.setTextColor(fg);
        view.setBackground(shape);
    }

    private void styleStatusTone(ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int dotColor;
        int pillBg;
        int pillFg;
        switch (currentTone) {
            case CHARGING -> {
                dotColor = day ? 0xff4c6ef5 : 0xff8ea8ff;
                pillBg = day ? 0x1f4c6ef5 : 0x335c7cfa;
                pillFg = day ? 0xff364fc7 : 0xffbac8ff;
            }
            case DRIVING -> {
                dotColor = day ? 0xff1c7ed6 : 0xff66b8ff;
                pillBg = day ? 0x1f1c7ed6 : 0x33228be6;
                pillFg = day ? 0xff1864ab : 0xffa5d8ff;
            }
            case ALERT -> {
                dotColor = day ? 0xffe67700 : 0xffffb554;
                pillBg = day ? 0x24e67700 : 0x38f08c00;
                pillFg = day ? 0xff9c4a00 : 0xffffcc80;
            }
            case MUTED -> {
                dotColor = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
                pillBg = day ? 0x160f2538 : 0x28ffffff;
                pillFg = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            }
            default -> {
                dotColor = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
                pillBg = day ? 0x1e188a68 : 0x2e4ee0b5;
                pillFg = day ? 0xff11694e : PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            }
        }
        statusDotDrawable.setColor(dotColor);
        motionPillView.setTextColor(pillFg);
        motionPillView.setBackground(ui.rounded(pillBg, 9));
    }

    private static final class EnergyTrackView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int percent;
        private final boolean fuel;
        private final boolean day;

        EnergyTrackView(Context context, int percent, boolean fuel, boolean day) {
            super(context);
            this.percent = Math.max(0, Math.min(100, percent));
            this.fuel = fuel;
            this.day = day;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h / 2f;

            paint.setColor(day ? 0x22102a42 : 0x30d8e8f8);
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, paint);

            if (percent > 0) {
                float fillW = Math.max(h, w * (percent / 100f));
                paint.setColor(fuel
                        ? (day ? 0xff2b7de9 : 0xff66b2ff)
                        : (day ? 0xff1ea67a : 0xff5ce0b2));
                rect.set(0, 0, Math.min(w, fillW), h);
                canvas.drawRoundRect(rect, r, r, paint);
            }
        }
    }

    private final class CarStageCanvasView extends View {
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dstRect = new RectF();
        private Bitmap carBitmap;
        private int lastGlowW;
        private int lastGlowH;
        private Boolean lastGlowDay;

        CarStageCanvasView(Context context) {
            super(context);
        }

        void setCarBitmap(Bitmap bitmap) {
            if (this.carBitmap != bitmap) {
                this.carBitmap = bitmap;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (carBitmap == null || carBitmap.isRecycled()
                    || carBitmap.getWidth() <= 0 || carBitmap.getHeight() <= 0) {
                return;
            }
            float d = getResources().getDisplayMetrics().density;
            boolean day = activePalette == ThemeStyles.DAY;

            if (w != lastGlowW || h != lastGlowH || !Objects.equals(lastGlowDay, day)) {
                lastGlowW = w;
                lastGlowH = h;
                lastGlowDay = day;
                float cx = w * 0.52f;
                float cy = h * 0.80f;
                float radius = Math.max(w * 0.48f, 1f);
                int centerGlow = day ? 0x242176ae : 0x3858c9b0;
                glowPaint.setShader(new RadialGradient(
                        cx, cy, radius,
                        new int[]{centerGlow, Color.TRANSPARENT},
                        new float[]{0f, 1f},
                        Shader.TileMode.CLAMP));
            }
            canvas.save();
            canvas.scale(1f, 0.34f, w * 0.52f, h * 0.82f);
            canvas.drawCircle(w * 0.52f, h * 0.82f, w * 0.46f, glowPaint);
            canvas.restore();

            float padX = 4f * d;
            float padY = 4f * d;
            float availW = Math.max(1f, w - padX * 2f);
            float availH = Math.max(1f, h - padY * 2f);
            float fit = Math.min(availW / carBitmap.getWidth(), availH / carBitmap.getHeight());
            float drawW = carBitmap.getWidth() * fit;
            float drawH = carBitmap.getHeight() * fit;
            float left = (w - drawW) * 0.5f;
            float top = (h - drawH) * 0.52f;
            dstRect.set(left, top, left + drawW, top + drawH);
            canvas.drawBitmap(carBitmap, null, dstRect, bitmapPaint);
        }
    }
}
