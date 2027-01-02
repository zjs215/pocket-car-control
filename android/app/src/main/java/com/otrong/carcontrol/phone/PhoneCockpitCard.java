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
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;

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
    static final String PREF_ENABLED_KEY = "home.nativeCockpitEnabled.v2";
    static final long REFRESH_WATCHDOG_TIMEOUT_MS = GalaxyWidgets.MAX_REFRESH_WAIT_MS + 1_000L;
    static final long REFRESH_UPDATED_HOLD_MS = 1_400L;
    static final long REFRESH_UNCHANGED_HOLD_MS = 2_400L;
    static final String AUTO_PUSH_NO_REFRESH_HINT = "该品牌官方卡片自动推送更新（可左滑查看官方原卡）";
    static final String SAME_TIME_HINT = "官方卡片已回传，车况时间未变，状态待确认";
    static final String NO_REPLY_HINT = "暂未收到官方卡片回传（官方App后台可能已休眠）";
    static final String REFRESH_PENDING_CONFIRM_HINT = WidgetReadBackJudge.PENDING_CONFIRM_PROMPT;
    static final String REFRESH_UNCHANGED_TIMEOUT_HINT = "官方卡片暂未返回新数据（可左滑查看官方卡片状态）";
    private static final Pattern LYNK_PLACEHOLDER_PATTERN = Pattern.compile("^功能[1-4]$");

    enum StatusTone {
        NORMAL,
        CHARGING,
        DRIVING,
        ALERT,
        MUTED
    }

    enum RefreshState {
        IDLE,
        REFRESHING,
        UPDATED,
        PENDING_CONFIRM,
        SAME_TIME_PENDING,
        NO_REPLY,
        UNCHANGED
    }

    enum RefreshGlyphMode {
        NONE,
        REFRESH_STATIC,
        SPINNING,
        CHECKMARK
    }

    record RefreshCapsuleSpec(
            String text,
            RefreshGlyphMode glyphMode,
            boolean accentHighlight,
            boolean warningHighlight) {}

    record RefreshBaseline(
            String vehicleScope,
            long updatedAt,
            String normalizedLabel,
            String telemetrySignature,
            long widgetRevision) {}

    record TopCalibrationBarState(
            boolean visible,
            boolean showTag,
            String tagText,
            boolean showConfigButton,
            String configButtonLabel) {
        static final TopCalibrationBarState HIDDEN =
                new TopCalibrationBarState(false, false, "", false, "");
    }

    /**
     * Multi-vehicle capsule & fleet aggregation summary item for mixed 4-wheel + 2-wheel garages.
     *
     * <p>Single-vehicle zero-disturbance rule: capsule strip & fleet summary are rendered ONLY when
     * {@code fleetCapsules.size() >= 2}.
     */
    record FleetCapsuleModel(
            String vehicleId,
            String brandId,
            String displayName,
            VehicleType vehicleType,
            boolean active,
            boolean primaryDefault,
            boolean primaryLocked,
            String antiCrossoverBadge,
            String metricSummary,
            String lockSummary,
            String updatedSummary) {

        FleetCapsuleModel {
            if (primaryLocked) {
                primaryDefault = true;
            }
            antiCrossoverBadge = antiCrossoverBadge == null ? "" : antiCrossoverBadge.trim();
        }

        FleetCapsuleModel(
                String vehicleId,
                String brandId,
                String displayName,
                VehicleType vehicleType,
                boolean active,
                boolean primaryDefault,
                String metricSummary,
                String lockSummary,
                String updatedSummary) {
            this(
                    vehicleId,
                    brandId,
                    displayName,
                    vehicleType,
                    active,
                    primaryDefault,
                    false,
                    "",
                    metricSummary,
                    lockSummary,
                    updatedSummary);
        }

        String categoryBadgeText() {
            return vehicleType == VehicleType.TWO_WHEEL ? "两轮" : "汽车";
        }

        String primarySuffixText() {
            if (primaryLocked) return " · 锁主车";
            if (primaryDefault) return " ★";
            return "";
        }
    }

    record EnergyBarModel(
            String kindLabel,
            String valueLabel,
            int percent,
            boolean fuel,
            boolean hasPercent,
            int trackPercent,
            boolean hasTrack) {
        EnergyBarModel(String kindLabel, String valueLabel, int percent, boolean fuel, boolean hasPercent) {
            this(kindLabel, valueLabel, percent, fuel, hasPercent, percent, hasPercent);
        }

        EnergyBarModel(String kindLabel, String valueLabel, int percent, boolean fuel) {
            this(kindLabel, valueLabel, percent, fuel, true, percent, true);
        }
    }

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
            List<TileModel> tiles,
            VehicleType vehicleType,
            List<FleetCapsuleModel> fleetCapsules,
            String antiCrossoverBanner) {

        Model(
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
                List<TileModel> tiles) {
            this(showTitle, title, motionText, statusTone, heroNumber, heroUnit, heroCaption,
                    showCarStage, carMode, textScaleFactor, energyBars, updatedText,
                    refreshEnabled, readOnly, armed, tiles, VehicleType.CAR, List.of(), "");
        }

        boolean showsFleetCapsuleBar() {
            return fleetCapsules != null && fleetCapsules.size() >= 2;
        }
    }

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
     * Pure JVM-testable horizontal pager snap decision between Page 0 (native cockpit, {@code false})
     * and Page 1 (official widget card, {@code true}).
     */
    enum StagePage {
        NATIVE_COCKPIT(0),
        OFFICIAL_CARD(1),
        XIAOMI_REAR_CARD(2);

        final int index;

        StagePage(int index) {
            this.index = index;
        }

        static StagePage fromIndex(int index, int pageCount) {
            int maxIdx = Math.max(1, pageCount) - 1;
            int clamped = Math.max(0, Math.min(maxIdx, index));
            return switch (clamped) {
                case 0 -> NATIVE_COCKPIT;
                case 2 -> XIAOMI_REAR_CARD;
                default -> OFFICIAL_CARD;
            };
        }
    }

    static boolean shouldSnapToOfficialPage(
            float startPageOffset,
            float currentOffset,
            float velocityPxPerSec,
            float minFlingVelocityPxPerSec) {
        float clamped = Math.max(0f, Math.min(1f, currentOffset));
        if (Math.abs(velocityPxPerSec) >= Math.max(1f, minFlingVelocityPxPerSec)) {
            return velocityPxPerSec < 0f;
        }
        return startPageOffset < 0.5f ? clamped >= 0.28f : clamped > 0.72f;
    }

    static int resolveSnapStagePageIndex(
            float startPageOffset,
            float currentOffset,
            float velocityPxPerSec,
            float minFlingVelocityPxPerSec,
            int pageCount) {
        int safeCount = Math.max(2, Math.min(3, pageCount));
        if (safeCount == 2) {
            return shouldSnapToOfficialPage(
                    startPageOffset, currentOffset, velocityPxPerSec, minFlingVelocityPxPerSec) ? 1 : 0;
        }
        int maxIdx = safeCount - 1;
        float clamped = Math.max(0f, Math.min((float) maxIdx, currentOffset));
        int baseIdx = Math.max(0, Math.min(maxIdx, Math.round(startPageOffset)));
        if (Math.abs(velocityPxPerSec) >= Math.max(1f, minFlingVelocityPxPerSec)) {
            int delta = velocityPxPerSec < 0f ? 1 : -1;
            return Math.max(0, Math.min(maxIdx, baseIdx + delta));
        }
        float deltaOffset = clamped - baseIdx;
        if (deltaOffset >= 0.28f) {
            return Math.min(maxIdx, baseIdx + 1);
        }
        if (deltaOffset <= -0.28f) {
            return Math.max(0, baseIdx - 1);
        }
        return baseIdx;
    }

    static int interpolateCardViewportHeight(int cockpitHeightPx, int widgetHeightPx, float pageOffset) {
        float t = Math.max(0f, Math.min(1f, pageOffset));
        int cH = Math.max(1, cockpitHeightPx);
        int wH = Math.max(1, widgetHeightPx);
        return Math.max(1, Math.round(cH + (wH - cH) * t));
    }

    static int interpolateStageViewportHeight(
            int cockpitHeightPx,
            int widgetHeightPx,
            int rearHeightPx,
            float pageOffset,
            int pageCount) {
        if (pageCount <= 2 || pageOffset <= 1f) {
            return interpolateCardViewportHeight(cockpitHeightPx, widgetHeightPx, pageOffset);
        }
        float t = Math.max(0f, Math.min(1f, pageOffset - 1f));
        int wH = Math.max(1, widgetHeightPx);
        int rH = Math.max(1, rearHeightPx);
        return Math.max(1, Math.round(wH + (rH - wH) * t));
    }

    /**
     * Pure JVM-testable smart visibility & copy policy for the top official-widget calibration bar.
     * Collapses the bar on Page 0 (Native Cockpit) once slot recognition is complete so users never
     * mistake official widget calibration for cockpit appearance settings, while surfacing clear
     * official-slot calibration on Page 1 (Official Card) or when slots still require initial marking.
     */
    static TopCalibrationBarState resolveTopCalibrationBarState(
            boolean hasCard,
            boolean prefersCockpit,
            boolean autoRevealOfficial,
            boolean showingCockpit,
            boolean hasOfficialConfirm,
            boolean canConfigureCard,
            boolean hasMarkableLynkSlot,
            boolean needsCockpitSlotSetup) {
        return resolveTopCalibrationBarState(
                hasCard,
                prefersCockpit,
                autoRevealOfficial,
                showingCockpit,
                false,
                hasOfficialConfirm,
                canConfigureCard,
                hasMarkableLynkSlot,
                needsCockpitSlotSetup);
    }

    static TopCalibrationBarState resolveTopCalibrationBarState(
            boolean hasCard,
            boolean prefersCockpit,
            boolean autoRevealOfficial,
            boolean showingCockpit,
            boolean showingRearCard,
            boolean hasOfficialConfirm,
            boolean canConfigureCard,
            boolean hasMarkableLynkSlot,
            boolean needsCockpitSlotSetup) {
        if (!hasCard || showingRearCard) {
            return TopCalibrationBarState.HIDDEN;
        }
        if (showingCockpit) {
            if (hasMarkableLynkSlot) {
                return new TopCalibrationBarState(true, true, "待标记原卡槽位", true, "标记按钮");
            }
            if (needsCockpitSlotSetup && canConfigureCard) {
                return new TopCalibrationBarState(true, true, "待配置原卡槽位", true, "配置原卡槽位");
            }
            return TopCalibrationBarState.HIDDEN;
        }
        boolean showTag = prefersCockpit && autoRevealOfficial;
        String tagText = showTag ? (hasOfficialConfirm ? "待确认原卡" : "待配置原卡") : "官方原厂卡片";
        boolean showBtn = canConfigureCard || hasMarkableLynkSlot;
        if (!showTag && !showBtn) {
            return TopCalibrationBarState.HIDDEN;
        }
        String btnLabel = (hasMarkableLynkSlot && !canConfigureCard) ? "标记按钮" : "配置原卡槽位";
        return new TopCalibrationBarState(true, showTag || showBtn, tagText, showBtn, btnLabel);
    }

    enum ArmStripAction {
        NONE,
        REQUEST_ARM,
        REFRESH_READING,
        REVEAL_OFFICIAL_CARD
    }

    record ArmStripState(boolean visible, String text, ArmStripAction action) {
        static final ArmStripState HIDDEN = new ArmStripState(false, "", ArmStripAction.NONE);
    }

    static final String ARM_READY_PROMPT_TEXT =
            "车控未开启 · 点此开启「允许车控」后可直接点击上方按键控车";
    static final String UNREADY_REFRESH_PROMPT_TEXT =
            "车况与按键待同步 · 点此刷新车况，或左滑卡片核对官方小组件";
    static final String UNREADY_REFRESHING_PROMPT_TEXT =
            "正在同步官方小组件 · 点此或左滑查看官方卡片状态";
    static final String UNREADY_SWIPE_CHECK_PROMPT_TEXT =
            "车况与按键待同步 · 点此或左滑核对官方小组件状态";
    static final String UNREADY_LYNK_MARK_PROMPT_TEXT =
            "车控按键待识别 · 请点击上方「待验证」槽位标记，或点此查看官方小组件";

    /**
     * Resolves visibility, honest guidance copy, and tap action for the bottom cockpit prompt strip.
     * Ensures we never tell users to tap「允许车控」when {@code liveControls} has zero ready controls
     * (where the「允许车控」button is disabled and {@code GarageApp.arm()} would reject arming).
     */
    static ArmStripState resolveArmStripState(
            Model model,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean manualRefreshSupported,
            RefreshState refreshState) {
        return resolveArmStripState(model, liveControls, manualRefreshSupported, refreshState, false);
    }

    static ArmStripState resolveArmStripState(
            Model model,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean manualRefreshSupported,
            RefreshState refreshState,
            boolean duplicateLockIconsDropped) {
        if (model == null
                || model.readOnly()
                || model.armed()
                || ((model.tiles() == null || model.tiles().isEmpty()) && !duplicateLockIconsDropped)) {
            return ArmStripState.HIDDEN;
        }
        if (model.antiCrossoverBanner() != null && !model.antiCrossoverBanner().isEmpty()) {
            return ArmStripState.HIDDEN;
        }
        boolean hasArmableControl = liveControls != null
                && liveControls.values().stream().anyMatch(c -> c != null && c.ready());
        if (hasArmableControl) {
            return new ArmStripState(true, ARM_READY_PROMPT_TEXT, ArmStripAction.REQUEST_ARM);
        }
        if (duplicateLockIconsDropped) {
            return new ArmStripState(
                    true,
                    WidgetConfigurationPolicy.DUPLICATE_LOCK_ICONS_HINT,
                    ArmStripAction.REVEAL_OFFICIAL_CARD);
        }
        boolean hasMarkableLynkTile = model.tiles().stream().anyMatch(
                t -> t != null
                        && t.slotAction() != null
                        && t.slotAction().id.startsWith("lynk_")
                        && "点此标记".equals(t.subtitle()));
        if (hasMarkableLynkTile) {
            return new ArmStripState(
                    true, UNREADY_LYNK_MARK_PROMPT_TEXT, ArmStripAction.REVEAL_OFFICIAL_CARD);
        }
        if (refreshState == RefreshState.REFRESHING) {
            return new ArmStripState(
                    true, UNREADY_REFRESHING_PROMPT_TEXT, ArmStripAction.REVEAL_OFFICIAL_CARD);
        }
        if (manualRefreshSupported) {
            return new ArmStripState(
                    true, UNREADY_REFRESH_PROMPT_TEXT, ArmStripAction.REFRESH_READING);
        }
        return new ArmStripState(
                true, UNREADY_SWIPE_CHECK_PROMPT_TEXT, ArmStripAction.REVEAL_OFFICIAL_CARD);
    }

    static boolean canManualRefreshOfficialCard(
            BrandConfig brand,
            boolean hasRefreshButton,
            boolean canBypassMissingRefreshButton,
            boolean isLynkNormalLayout,
            boolean canSetupBroadcastFallback) {
        return canManualRefreshOfficialCard(
                brand,
                hasRefreshButton,
                canBypassMissingRefreshButton,
                isLynkNormalLayout,
                canSetupBroadcastFallback,
                false);
    }

    static boolean canManualRefreshOfficialCard(
            BrandConfig brand,
            boolean hasRefreshButton,
            boolean canBypassMissingRefreshButton,
            boolean isLynkNormalLayout,
            boolean canSetupBroadcastFallback,
            boolean hasDeclaredRefreshWhileHeaderLoading) {
        if (brand == null || brand.readOnly()) return false;
        if (hasRefreshButton
                || isLynkNormalLayout
                || canSetupBroadcastFallback
                || hasDeclaredRefreshWhileHeaderLoading) {
            return true;
        }
        if (canBypassMissingRefreshButton) return false;
        return false;
    }

    static String compactCapsuleTimeText(String updatedTextOrLabel) {
        if (updatedTextOrLabel == null) return "刷新车况";
        String trimmed = updatedTextOrLabel.trim();
        if (trimmed.isEmpty() || "点右侧刷新读取".equals(trimmed)) return "刷新车况";
        if ("已缓存车况".equals(trimmed)) return "已缓存";
        String stripped = trimmed.replaceFirst("^(?:(?:车况|数据)?(?:更新于|更新时间|刷新于|同步于)[：:\s]*)+", "").trim();
        return stripped.isEmpty() ? trimmed : stripped;
    }

    static RefreshCapsuleSpec formatRefreshCapsuleSpec(
            RefreshState state,
            String updatedText,
            boolean manualRefreshSupported) {
        RefreshState active = state == null ? RefreshState.IDLE : state;
        return switch (active) {
            case REFRESHING -> new RefreshCapsuleSpec("刷新中…", RefreshGlyphMode.SPINNING, true, false);
            case UPDATED -> new RefreshCapsuleSpec("已更新", RefreshGlyphMode.CHECKMARK, true, false);
            case PENDING_CONFIRM -> new RefreshCapsuleSpec(
                    WidgetReadBackJudge.PENDING_CONFIRM_PROMPT, RefreshGlyphMode.REFRESH_STATIC, true, false);
            case SAME_TIME_PENDING -> new RefreshCapsuleSpec(
                    "时间未变，状态待确认", RefreshGlyphMode.REFRESH_STATIC, true, false);
            case NO_REPLY -> new RefreshCapsuleSpec("暂未收到回传", RefreshGlyphMode.REFRESH_STATIC, false, true);
            case UNCHANGED -> new RefreshCapsuleSpec("暂未更新", RefreshGlyphMode.REFRESH_STATIC, false, true);
            case IDLE -> {
                String compact = compactCapsuleTimeText(updatedText);
                if (!manualRefreshSupported) {
                    yield new RefreshCapsuleSpec(compact, RefreshGlyphMode.NONE, false, false);
                }
                yield new RefreshCapsuleSpec(compact, RefreshGlyphMode.REFRESH_STATIC, false, false);
            }
        };
    }

    static boolean hasAnyLoadingControl(Map<CarAction, BrandAdapter.Control> controls) {
        if (controls == null || controls.isEmpty()) return false;
        for (BrandAdapter.Control ctrl : controls.values()) {
            if (ctrl != null && "loading".equals(ctrl.slotState())) {
                return true;
            }
        }
        return false;
    }

    static String buildVehicleCoreSignature(VehicleStatus status) {
        VehicleStatus st = status == null ? VehicleStatus.EMPTY : status;
        StringBuilder sb = new StringBuilder(64);
        sb.append(st.totalKm()).append('|')
                .append(st.electricKm()).append('|')
                .append(st.fuelKm()).append('|')
                .append(st.electricPercent()).append('|')
                .append(st.fuelPercent()).append('|')
                .append(st.motion() == null ? "" : st.motion().trim());
        return sb.toString();
    }

    static String buildTelemetrySignature(
            VehicleStatus status,
            Map<CarAction, BrandAdapter.Control> controls) {
        StringBuilder sb = new StringBuilder(96);
        sb.append(buildVehicleCoreSignature(status));
        if (controls != null && !controls.isEmpty()) {
            for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                BrandAdapter.Control c = entry.getValue();
                ControlDirection dir = resolveEffectiveDirection(c);
                String lock = c.target() == null ? "" : c.target().lockState();
                sb.append(';').append(entry.getKey().id)
                        .append('=').append(c.slotState())
                        .append('/').append(dir == null ? "" : dir.id)
                        .append('/').append(lock);
            }
        }
        return sb.toString();
    }

    static RefreshBaseline captureRefreshBaseline(
            String vehicleScope,
            VehicleStatus status,
            Map<CarAction, BrandAdapter.Control> controls,
            long widgetRevision) {
        VehicleStatus st = status == null ? VehicleStatus.EMPTY : status;
        String normLabel = st.updatedLabel() == null ? "" : compactCapsuleTimeText(st.updatedLabel());
        return new RefreshBaseline(
                vehicleScope == null ? "" : vehicleScope,
                st.updatedAt(),
                normLabel,
                buildTelemetrySignature(st, controls),
                widgetRevision);
    }

    static RefreshState evaluateRefreshCompletion(
            RefreshBaseline baseline,
            String currentScope,
            VehicleStatus currentReading,
            Map<CarAction, BrandAdapter.Control> currentControls,
            long currentRevision,
            String callbackState,
            boolean officialFailureRollback) {
        return evaluateRefreshCompletion(
                baseline, currentScope, currentReading, currentControls,
                currentRevision, callbackState, officialFailureRollback, false);
    }

    static RefreshState evaluateRefreshCompletion(
            RefreshBaseline baseline,
            String currentScope,
            VehicleStatus currentReading,
            Map<CarAction, BrandAdapter.Control> currentControls,
            long currentRevision,
            String callbackState,
            boolean officialFailureRollback,
            boolean periodicRedrawNoise) {
        return evaluateRefreshCompletion(baseline, currentScope, currentReading, currentControls,
                currentRevision, callbackState, officialFailureRollback, periodicRedrawNoise,
                GalaxyWidgets.RefreshEvidence.OTHER);
    }

    static RefreshState evaluateRefreshCompletion(
            RefreshBaseline baseline, String currentScope, VehicleStatus currentReading,
            Map<CarAction, BrandAdapter.Control> currentControls, long currentRevision,
            String callbackState, boolean officialFailureRollback, boolean periodicRedrawNoise,
            GalaxyWidgets.RefreshEvidence evidence) {
        if (baseline == null) {
            return RefreshState.UNCHANGED;
        }
        String safeBaseScope = baseline.vehicleScope() == null ? "" : baseline.vehicleScope();
        String safeCurrentScope = currentScope == null ? "" : currentScope;
        if (!Objects.equals(safeBaseScope, safeCurrentScope)) {
            return RefreshState.IDLE;
        }
        if (officialFailureRollback) return RefreshState.UNCHANGED;
        if (evidence == GalaxyWidgets.RefreshEvidence.NO_REPLY) return RefreshState.NO_REPLY;
        VehicleStatus st = currentReading == null ? VehicleStatus.EMPTY : currentReading;
        if (st.updatedAt() <= 0L || evidence == GalaxyWidgets.RefreshEvidence.INCONCLUSIVE) {
            return RefreshState.UNCHANGED;
        }
        // Cached controls can be re-resolved without a new frame (e.g. when authorization changes).
        if (currentRevision <= baseline.widgetRevision() && st.updatedAt() <= baseline.updatedAt()) {
            return RefreshState.UNCHANGED;
        }
        String currentLabel = st.updatedLabel() == null ? "" : compactCapsuleTimeText(st.updatedLabel());
        String baseFull = baseline.telemetrySignature() == null ? "" : baseline.telemetrySignature();
        int sep = baseFull.indexOf(';');
        String baseCore = sep >= 0 ? baseFull.substring(0, sep) : baseFull;
        String baseControls = sep >= 0 ? baseFull.substring(sep + 1) : "";
        String currentCore = buildVehicleCoreSignature(st);
        String currentControlsSig = WidgetReadBackJudge.buildSettledControlsSignature(currentControls);
        boolean loadingSlots = hasAnyLoadingControl(currentControls);
        boolean passiveMidFlight = callbackState == null || callbackState.isEmpty();

        WidgetReadBackJudge.Verdict verdict = WidgetReadBackJudge.evaluateRefresh(
                safeBaseScope,
                safeCurrentScope,
                baseline.widgetRevision(),
                currentRevision,
                baseline.updatedAt(),
                st.updatedAt(),
                st.updatedAt() > 0L,
                baseline.normalizedLabel(),
                currentLabel,
                baseCore,
                currentCore,
                baseControls,
                currentControlsSig,
                loadingSlots,
                passiveMidFlight,
                false,
                periodicRedrawNoise,
                evidence == GalaxyWidgets.RefreshEvidence.SAME_TIME);
        return switch (verdict) {
            case VEHICLE_MISMATCH -> RefreshState.IDLE;
            case TARGET_MATCHED, REFRESHED_CONTENT_CHANGED -> RefreshState.UPDATED;
            case REDRAWN_PENDING_CONFIRM -> evidence == GalaxyWidgets.RefreshEvidence.SAME_TIME
                    && st.updatedAt() > 0L && st.updatedAt() == baseline.updatedAt() && !loadingSlots
                    ? RefreshState.SAME_TIME_PENDING : RefreshState.PENDING_CONFIRM;
            case OFFICIAL_FAILURE, NO_UPDATE -> RefreshState.UNCHANGED;
        };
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
        return compileModel(
                brand, vehicleName, "", reading, dialSnapshot, liveControls, armed, controlBusy, switchStateCheck);
    }

    private static boolean isBlankMotion(String rawMotion) {
        if (rawMotion == null) return true;
        String trimmed = rawMotion.trim();
        return trimmed.isEmpty() || "--".equals(trimmed) || "—".equals(trimmed);
    }

    static Model compileModel(
            BrandConfig brand,
            String vehicleName,
            String officialVehicleName,
            VehicleStatus reading,
            WearDialConfig.Snapshot dialSnapshot,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean armed,
            boolean controlBusy,
            boolean switchStateCheck) {
        return compileModel(
                brand, vehicleName, officialVehicleName, reading, dialSnapshot,
                liveControls, armed, controlBusy, switchStateCheck, List.of(), null);
    }

    static Model compileModel(
            BrandConfig brand,
            String vehicleName,
            String officialVehicleName,
            VehicleStatus reading,
            WearDialConfig.Snapshot dialSnapshot,
            Map<CarAction, BrandAdapter.Control> liveControls,
            boolean armed,
            boolean controlBusy,
            boolean switchStateCheck,
            List<FleetCapsuleModel> fleetCapsules,
            VehicleIdentityAnchor.Evaluation antiCrossover) {
        BrandConfig activeBrand = brand == null ? BrandConfig.GALAXY : brand;
        VehicleStatus status = reading == null ? VehicleStatus.EMPTY : reading;
        WearDialConfig.Snapshot dial = dialSnapshot == null ? WearDialConfig.Snapshot.DEFAULT : dialSnapshot;
        WearDialConfig.BrandProfile profile = dial.brandProfile();
        Map<CarAction, BrandAdapter.Control> controls = liveControls == null ? Map.of() : liveControls;

        String resolvedTitle = resolveCockpitTitle(activeBrand, vehicleName, officialVehicleName);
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
            if (isBlankMotion(rawMotion) || (profile.minimalMeta() && tone == StatusTone.NORMAL)) {
                motionText = "";
            } else {
                motionText = rawMotion;
            }
        }

        VehicleType vType = activeBrand.vehicleType();
        boolean pureFuelTwoWheel = activeBrand.usesFuelTwoWheelPresentation(status);
        boolean hasValidMetricsForType = vType.isTwoWheel()
                ? (pureFuelTwoWheel
                        ? (status.totalKm() != null || status.fuelKm() != null || status.fuelPercent() != null)
                        : (status.totalKm() != null || status.electricKm() != null || status.electricPercent() != null))
                : hasAnyMetric;

        VehicleStatus displayStatus = WearDialConfig.normalizeStatusForHero(status, profile.heroMetric(), vType);
        HeroResolved hero = resolveHero(displayStatus, profile, hasValidMetricsForType, vType, pureFuelTwoWheel);
        List<EnergyBarModel> bars = profile.showEnergyBars()
                ? compileEnergyBars(displayStatus, profile.heroMetric(), vType, pureFuelTwoWheel)
                : List.of();

        String updatedLabel = status.updatedLabel() == null ? "" : status.updatedLabel().trim();
        String updatedText;
        if (status.updatedAt() <= 0L || updatedLabel.isEmpty()) {
            updatedText = hasValidMetricsForType ? "已缓存车况" : "点右侧刷新读取";
        } else {
            updatedText = formatUpdatedText(updatedLabel, profile.minimalMeta());
        }

        boolean antiCrossoverBlocked = antiCrossover != null && !antiCrossover.allowRemoteControl();
        String antiCrossoverPrompt = antiCrossoverBlocked ? antiCrossover.userPrompt() : "";

        List<TileModel> tiles = activeBrand.readOnly()
                ? List.of()
                : compileTiles(activeBrand, profile, controls, switchStateCheck, antiCrossoverPrompt);

        List<FleetCapsuleModel> safeCapsules = (fleetCapsules == null || fleetCapsules.size() < 2)
                ? List.of()
                : List.copyOf(fleetCapsules);

        return new Model(
                profile.showTitle(),
                resolvedTitle,
                motionText,
                antiCrossoverBlocked ? StatusTone.ALERT : tone,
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
                tiles,
                vType,
                safeCapsules,
                antiCrossoverPrompt);
    }

    private record HeroResolved(String number, String unit, String caption) {}

    private static HeroResolved resolveHero(
            VehicleStatus status,
            WearDialConfig.BrandProfile profile,
            boolean hasAnyMetric,
            VehicleType vehicleType,
            boolean pureFuelTwoWheel) {
        boolean twoWheel = vehicleType == VehicleType.TWO_WHEEL;
        if (!hasAnyMetric) {
            if (pureFuelTwoWheel) {
                return new HeroResolved("—", "", status.updatedAt() > 0L ? "油量 / 续航" : "暂无车况数据");
            }
            return twoWheel
                    ? new HeroResolved("—", "", status.updatedAt() > 0L ? "电量 / 续航" : "暂无车况数据")
                    : new HeroResolved("--", "km", "暂无车况数据");
        }
        if (pureFuelTwoWheel) {
            if (status.fuelPercent() != null
                    && (profile.heroMetric() == WearDialConfig.HeroMetric.AUTO
                    || profile.heroMetric() == WearDialConfig.HeroMetric.ELEC_PCT)) {
                String caption = status.fuelKm() != null
                        ? ("当前油量 · 预估续航 " + status.fuelKm() + " km")
                        : "当前油量";
                return new HeroResolved(String.valueOf(status.fuelPercent()), "%", caption);
            }
            if (status.fuelKm() != null) {
                return new HeroResolved(String.valueOf(status.fuelKm()), "km", "剩余续航");
            }
            if (status.totalKm() != null && status.totalKm() >= 0) {
                return new HeroResolved(String.valueOf(status.totalKm()), "km", "续航里程");
            }
            if (status.fuelPercent() != null) {
                return new HeroResolved(String.valueOf(status.fuelPercent()), "%", "当前油量");
            }
            return new HeroResolved("—", "", "暂无车况数据");
        }
        WearDialConfig.HeroMetric preferred = profile.heroMetric();
        if (twoWheel && preferred == WearDialConfig.HeroMetric.FUEL_KM) {
            preferred = WearDialConfig.HeroMetric.AUTO;
        }
        if (twoWheel && preferred == WearDialConfig.HeroMetric.AUTO && status.electricPercent() != null) {
            String caption = status.electricKm() != null
                    ? ("当前电量 · 预估续航 " + status.electricKm() + " km")
                    : "当前电量";
            return new HeroResolved(String.valueOf(status.electricPercent()), "%", caption);
        }
        if (preferred == WearDialConfig.HeroMetric.ELEC_PCT && status.electricPercent() != null) {
            return new HeroResolved(String.valueOf(status.electricPercent()), "%", "当前电量");
        }
        if (preferred == WearDialConfig.HeroMetric.ELEC_KM && status.electricKm() != null) {
            return new HeroResolved(String.valueOf(status.electricKm()), "km", twoWheel ? "剩余续航" : "纯电续航");
        }
        if (!twoWheel && preferred == WearDialConfig.HeroMetric.FUEL_KM && status.fuelKm() != null) {
            return new HeroResolved(String.valueOf(status.fuelKm()), "km", "燃油续航");
        }

        Integer compiledTotal = status.totalKm();
        try {
            JSONObject sanitizedStatus = status.json();
            if (twoWheel && sanitizedStatus != null) {
                sanitizedStatus.remove("fuelKm");
                sanitizedStatus.remove("fuelPercent");
            }
            JSONObject compiled = WearDialConfig.compileVehicleJson(sanitizedStatus,
                    twoWheel && profile.heroMetric() == WearDialConfig.HeroMetric.FUEL_KM
                            ? WearDialConfig.BrandProfile.DEFAULT
                            : profile);
            if (compiled != null && compiled.has("totalKm") && !compiled.isNull("totalKm")) {
                compiledTotal = compiled.optInt("totalKm");
            }
        } catch (JSONException ignored) {
            // Fall back to direct VehicleStatus fields.
        }

        boolean hasElectric = status.electricKm() != null || status.electricPercent() != null;
        boolean hasFuel = !twoWheel && (status.fuelKm() != null || status.fuelPercent() != null);

        if (compiledTotal != null && compiledTotal >= 0) {
            String caption;
            if (hasElectric && hasFuel) {
                caption = "综合续航";
            } else if ((hasFuel && !hasElectric)
                    || (!twoWheel && preferred == WearDialConfig.HeroMetric.FUEL_KM && !hasElectric)) {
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
            WearDialConfig.HeroMetric heroMetric,
            VehicleType vehicleType,
            boolean pureFuelTwoWheel) {
        boolean twoWheel = vehicleType == VehicleType.TWO_WHEEL;
        List<EnergyBarModel> bars = new ArrayList<>(2);
        if (pureFuelTwoWheel) {
            if (status.fuelPercent() != null) {
                String value = status.fuelKm() != null
                        ? ("续航 " + status.fuelKm() + " km · 油量 " + status.fuelPercent() + "%")
                        : (status.fuelPercent() + "% · 续航 —");
                bars.add(new EnergyBarModel("油量与续航", value, clampPercent(status.fuelPercent()), true, true));
            }
            return List.copyOf(bars);
        }
        boolean shouldShowElectricBar = twoWheel
                ? status.electricPercent() != null
                : (status.electricKm() != null || status.electricPercent() != null);
        if (shouldShowElectricBar) {
            String value;
            if (status.electricKm() != null && status.electricPercent() != null) {
                value = (heroMetric == WearDialConfig.HeroMetric.ELEC_PCT || (twoWheel && heroMetric == WearDialConfig.HeroMetric.AUTO))
                        ? ("续航 " + status.electricKm() + " km · 电量 " + status.electricPercent() + "%")
                        : (status.electricKm() + " km · " + status.electricPercent() + "%");
                if (!twoWheel && heroMetric == WearDialConfig.HeroMetric.ELEC_PCT) {
                    value = status.electricKm() + " km";
                }
            } else if (status.electricKm() != null) {
                value = twoWheel ? (status.electricKm() + " km · 电量 —") : (status.electricKm() + " km");
            } else {
                value = twoWheel ? (status.electricPercent() + "% · 续航 —") : (status.electricPercent() + "%");
            }
            boolean hasElectricPercent = status.electricPercent() != null;
            int exactElectricPct = hasElectricPercent ? clampPercent(status.electricPercent()) : 0;
            int estimatedElectricPct = (!twoWheel && !hasElectricPercent && status.electricKm() != null)
                    ? WearDialConfig.estimateElectricGaugePercent(status.electricKm(), false)
                    : -1;
            boolean hasElectricTrack = hasElectricPercent || estimatedElectricPct >= 0;
            int electricTrackPct = hasElectricPercent ? exactElectricPct : Math.max(0, estimatedElectricPct);
            bars.add(new EnergyBarModel(
                    twoWheel ? "电量与续航" : "纯电",
                    value,
                    exactElectricPct,
                    false,
                    hasElectricPercent,
                    electricTrackPct,
                    hasElectricTrack));
        }
        if (!twoWheel && (status.fuelKm() != null || status.fuelPercent() != null)) {
            String value;
            if (status.fuelKm() != null && status.fuelPercent() != null) {
                value = status.fuelKm() + " km · " + status.fuelPercent() + "%";
            } else if (status.fuelKm() != null) {
                value = status.fuelKm() + " km";
            } else {
                value = status.fuelPercent() + "%";
            }
            boolean hasFuelPercent = status.fuelPercent() != null;
            int exactFuelPct = hasFuelPercent ? clampPercent(status.fuelPercent()) : 0;
            int estimatedFuelPct = (!hasFuelPercent && status.fuelKm() != null)
                    ? WearDialConfig.estimateFuelGaugePercent(status.fuelKm())
                    : -1;
            boolean hasFuelTrack = hasFuelPercent || estimatedFuelPct >= 0;
            int fuelTrackPct = hasFuelPercent ? exactFuelPct : Math.max(0, estimatedFuelPct);
            bars.add(new EnergyBarModel(
                    "燃油",
                    value,
                    exactFuelPct,
                    true,
                    hasFuelPercent,
                    fuelTrackPct,
                    hasFuelTrack));
        }
        return List.copyOf(bars);
    }

    static List<TileModel> compileTiles(
            BrandConfig brand,
            WearDialConfig.BrandProfile profile,
            Map<CarAction, BrandAdapter.Control> controls,
            boolean switchStateCheck,
            String antiCrossoverBlockedPrompt) {
        VehicleType vType = brand == null ? VehicleType.CAR : brand.vehicleType();
        LinkedHashSet<String> sourceIds = new LinkedHashSet<>();
        for (CarAction action : controls.keySet()) {
            if (action != null && vType.allowsAction(action)) sourceIds.add(action.id);
        }
        if (sourceIds.isEmpty()) {
            for (CarAction fallback : WearDialConfig.candidateActions(brand, controls, null, profile)) {
                if (vType.allowsAction(fallback)) sourceIds.add(fallback.id);
            }
        }
        if (sourceIds.isEmpty()) return List.of();

        boolean hasDedicatedUnlockControl = controls.containsKey(CarAction.UNLOCK);
        List<String> visibleIds = orderAndFilterCockpitActions(sourceIds, profile, vType);
        List<TileModel> result = new ArrayList<>(visibleIds.size());
        for (String id : visibleIds) {
            CarAction slotAction = CarAction.fromId(id);
            if (slotAction == null || !vType.allowsAction(slotAction)) continue;
            BrandAdapter.Control ctrl = controls.get(slotAction);
            TileModel compiled = compileSingleTile(
                    brand, profile, slotAction, ctrl, switchStateCheck, hasDedicatedUnlockControl);
            if (antiCrossoverBlockedPrompt != null && !antiCrossoverBlockedPrompt.isEmpty()) {
                compiled = new TileModel(
                        compiled.slotAction(),
                        compiled.iconAction(),
                        compiled.label(),
                        "防串车保护",
                        false,
                        false,
                        compiled.unlockedIcon(),
                        antiCrossoverBlockedPrompt);
            }
            result.add(compiled);
        }
        return List.copyOf(result);
    }

    static boolean isUsableOfficialVehicleName(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        return !trimmed.isEmpty()
                && !trimmed.matches("--|—|---|无车辆|选择我的车辆|我的爱车|未登录|未绑定|点击登录|请登录");
    }

    static String resolveCockpitTitle(BrandConfig brand, String configuredVehicleName, String officialVehicleName) {
        String cfg = configuredVehicleName == null ? "" : configuredVehicleName.trim();
        if (!cfg.isEmpty() && !GarageApp.DEFAULT_VEHICLE_NAME.equals(cfg)) {
            return cfg;
        }
        if (isUsableOfficialVehicleName(officialVehicleName)) {
            return officialVehicleName.trim();
        }
        if (!cfg.isEmpty()) {
            return cfg;
        }
        return brand == null ? BrandConfig.GALAXY.name : brand.name;
    }

    static String formatUpdatedText(String rawUpdatedLabel, boolean minimalMeta) {
        String trimmed = rawUpdatedLabel == null ? "" : rawUpdatedLabel.trim();
        if (trimmed.isEmpty()) return "";
        String stripped = trimmed.replaceFirst("^(?:(?:车况|数据)?(?:更新于|更新时间|刷新于|同步于)[：:\\s]*)+", "").trim();
        String body = stripped.isEmpty() ? trimmed : stripped;
        return minimalMeta ? body : ("更新于 " + body);
    }

    static List<String> orderAndFilterCockpitActions(
            java.util.Collection<String> sourceIds,
            WearDialConfig.BrandProfile profile) {
        return orderAndFilterCockpitActions(sourceIds, profile, VehicleType.CAR);
    }

    static List<String> orderAndFilterCockpitActions(
            java.util.Collection<String> sourceIds,
            WearDialConfig.BrandProfile profile,
            VehicleType vehicleType) {
        if (sourceIds == null || sourceIds.isEmpty()) return List.of();
        VehicleType vType = vehicleType == null ? VehicleType.CAR : vehicleType;
        LinkedHashSet<String> present = new LinkedHashSet<>();
        for (String id : sourceIds) {
            CarAction act = id == null ? null : CarAction.fromId(id);
            if (act != null && vType.allowsAction(act)) present.add(id);
        }
        if (present.isEmpty()) return List.of();

        WearDialConfig.BrandProfile active = profile == null ? WearDialConfig.BrandProfile.DEFAULT : profile;
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (String id : active.slotOrder()) {
            if (present.contains(id)) ordered.add(id);
        }
        ordered.addAll(present);

        List<String> visible = new ArrayList<>(ordered.size());
        for (String id : ordered) {
            if (!active.hiddenActions().contains(id)) {
                visible.add(id);
            }
        }
        if (visible.isEmpty()) {
            visible.add(ordered.iterator().next());
        }
        return List.copyOf(visible);
    }

    private static TileModel compileSingleTile(
            BrandConfig brand,
            WearDialConfig.BrandProfile profile,
            CarAction slotAction,
            BrandAdapter.Control ctrl,
            boolean switchStateCheck,
            boolean hasDedicatedUnlockControl) {
        boolean directionUnknownBlock = GarageApp.isDirectionUnknownBlock(ctrl);
        boolean directionUnknownBypass = !switchStateCheck && directionUnknownBlock;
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

        String rawLabel = !customLabel.isEmpty()
                ? customLabel
                : resolveDefaultTileLabel(brand, slotAction, ctrl, dir, verifiedLynk);
        String label = brand != null
                ? brand.vehicleType().sanitizeActionLabel(slotAction, rawLabel)
                : rawLabel;

        boolean isLockTile = iconAction == CarAction.LOCK
                || (ctrl != null && ctrl.target() != null && ctrl.target().isLynkLock());
        boolean active = false;
        boolean unlockedIcon = false;
        String subtitle = "";

        if ("loading".equals(slotState)) {
            subtitle = "同步中";
        } else if (isLockTile) {
            String lockState = ctrl != null && ctrl.target() != null ? ctrl.target().lockState() : "";
            boolean dedicatedStaticLock = (MiHomeVoice.usesDedicatedUnlockButton(brand) || hasDedicatedUnlockControl)
                    && lockState.isEmpty();
            if (dedicatedStaticLock) {
                unlockedIcon = slotAction == CarAction.UNLOCK;
            } else {
                if (dir == ControlDirection.LOCK || "on".equals(slotState)
                        || WidgetTree.UNLOCKED.equalsIgnoreCase(lockState)) {
                    active = true;
                    unlockedIcon = true;
                    subtitle = "当前未锁";
                } else if (dir == ControlDirection.UNLOCK || WidgetTree.LOCKED.equalsIgnoreCase(lockState)) {
                    subtitle = "已上锁";
                }
            }
        } else if (slotAction == CarAction.WINDOW_TOGGLE
                && ("on".equals(slotState) || "off".equals(slotState))) {
            active = "on".equals(slotState);
            subtitle = active ? "车窗已开" : "车窗已关";
        } else if (!MiHomeVoice.usesStaticDirectionalButtons(brand)
                && ("on".equals(slotState) || dir == ControlDirection.CLOSE)) {
            active = true;
            subtitle = slotAction.isWindow()
                    || (ctrl != null && ctrl.target() != null && ctrl.target().isLynkWindow())
                    ? "车窗已开" : "已开启";
        } else if (!verifiedLynk) {
            subtitle = "点此标记";
        }

        String rawBlockedReason = ready
                ? ""
                : (ctrl != null && !ctrl.blockedReason().isEmpty()
                        ? ctrl.blockedReason()
                        : (directionUnknownBlock
                                ? "当前按钮方向待确认，请先刷新车况"
                                : (!verifiedLynk ? "请先识别或手动标记领克按钮" : "当前按钮暂不可用，请刷新车况")));
        String blockedReason = ready
                ? ""
                : ControlPolicy.decoratePhoneDirectionBlockReason(
                        rawBlockedReason, directionUnknownBlock, switchStateCheck);

        return new TileModel(slotAction, iconAction, label, subtitle, ready, active, unlockedIcon, blockedReason);
    }

    static String resolveBlockedTileClickHint(TileModel tile,
                                              BrandAdapter.Control liveControl,
                                              boolean switchStateCheck) {
        boolean dirUnknown = GarageApp.isDirectionUnknownBlock(liveControl)
                || (tile != null && tile.blockedReason() != null && tile.blockedReason().contains("开关状态确认"));
        String raw = (liveControl != null && liveControl.blockedReason() != null && !liveControl.blockedReason().isEmpty())
                ? liveControl.blockedReason()
                : (tile != null && tile.blockedReason() != null && !tile.blockedReason().isEmpty()
                        ? tile.blockedReason()
                        : (dirUnknown ? "当前按钮方向待确认，请先刷新车况" : "该车控按钮当前不可用，请刷新车况"));
        return ControlPolicy.decoratePhoneDirectionBlockReason(raw, dirUnknown, switchStateCheck);
    }

    private static CarAction resolveSemanticIconAction(
            BrandConfig brand,
            CarAction slotAction,
            BrandAdapter.Control ctrl) {
        if (brand == BrandConfig.LYNKCO || slotAction.id.startsWith("lynk_")) {
            CarAction semantic = QuickTiles.lynkTileAction(ctrl);
            if (semantic != null) return semantic;
        }
        CarAction canonical = brand == null ? slotAction : brand.canonicalControlAction(slotAction);
        return switch (canonical) {
            case UNLOCK -> CarAction.LOCK;
            case CLIMATE_TOGGLE -> CarAction.CLIMATE;
            case WINDOW_TOGGLE -> CarAction.WINDOW_OPEN;
            default -> canonical;
        };
    }

    static ControlDirection resolveEffectiveDirection(BrandAdapter.Control ctrl) {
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
            return expandPhoneControlSlotLabel(ctrl.slotLabel(), ctrl.target());
        }
        if (slotAction == CarAction.LOCK) {
            if (dir == ControlDirection.LOCK) return "上锁";
            if (dir == ControlDirection.UNLOCK) return "解锁";
            return "车锁";
        }
        if (slotAction.isWindow() && dir == ControlDirection.CLOSE) {
            return "关窗";
        }
        CarAction canonical = brand == null ? slotAction : brand.canonicalControlAction(slotAction);
        if (brand != null && brand.controls != null && brand.controls.isIconButtons()) {
            String mapped = brand.controls.actionLabels().get(slotAction);
            if (mapped == null || mapped.trim().isEmpty()) {
                mapped = brand.controls.actionLabels().get(canonical);
            }
            if (mapped != null && !mapped.trim().isEmpty()) {
                return mapped.trim();
            }
        }
        return canonical.label;
    }

    static String expandPhoneControlSlotLabel(String slotLabel, BrandAdapter.Target target) {
        String trimmed = slotLabel == null ? "" : slotLabel.trim();
        if (target != null) {
            if (target.isCategory(BrandAdapter.ControlCategory.WINDOW)
                    && target.direction() == ControlDirection.CLOSE) {
                return "关窗";
            }
            if (!target.isCategory(BrandAdapter.ControlCategory.LOCK)) {
                String category = target.categoryLabel();
                if (category != null && !category.trim().isEmpty()) {
                    return expandStandardShortActionLabel(category.trim());
                }
            }
        }
        return expandStandardShortActionLabel(trimmed);
    }

    static String expandStandardShortActionLabel(String label) {
        if (label == null) return "";
        String trimmed = label.trim();
        return switch (trimmed) {
            case "快升温" -> "快速升温";
            case "快降温" -> "快速降温";
            case "窗微开" -> "车窗微开";
            case "窗全开" -> "车窗全开";
            case "哨兵" -> "哨兵模式";
            case "方向盘热", "盘加热" -> "方向盘加热";
            default -> trimmed;
        };
    }

    private static final Pattern COCKPIT_FAULT_PATTERN = Pattern.compile("异常|故障|告警|警告");
    private static final Pattern COCKPIT_CHARGING_INACTIVE = Pattern.compile("未充电|未插枪|已充满|充电完成|充电结束|补能完成");
    private static final Pattern COCKPIT_CHARGING_FORCE_ACTIVE = Pattern.compile("正在充电|充电中|快充中|慢充中|超充中|充电剩余");
    private static final Pattern COCKPIT_CHARGING_ACTIVE = Pattern.compile(
            "正在充电|充电中|^充电$|充电剩余|(?:预计|剩余|还需|约|[0-9]).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪");

    static StatusTone classifyStatusTone(String motion) {
        if (motion == null || motion.trim().isEmpty()) return StatusTone.NORMAL;
        String m = motion.trim();
        if (!COCKPIT_FAULT_PATTERN.matcher(m).find()
                && (!COCKPIT_CHARGING_INACTIVE.matcher(m).find() || COCKPIT_CHARGING_FORCE_ACTIVE.matcher(m).find())
                && COCKPIT_CHARGING_ACTIVE.matcher(m).find()) {
            return StatusTone.CHARGING;
        }
        if (m.contains("行驶") || m.contains("驾驶") || m.contains("移动")) return StatusTone.DRIVING;
        if (WearDialConfig.isAlertMotion(m)) return StatusTone.ALERT;
        return StatusTone.NORMAL;
    }

    static List<FleetCapsuleModel> compileFleetCapsules(
            List<VehicleProfile> vehicles,
            String activeVehicleId,
            VehicleStatus liveActiveReading,
            java.util.function.Function<String, VehicleStatus> cachedReadingLookup) {
        return compileFleetCapsules(
                vehicles, activeVehicleId, liveActiveReading, cachedReadingLookup, null, null);
    }

    static List<FleetCapsuleModel> compileFleetCapsules(
            List<VehicleProfile> vehicles,
            String activeVehicleId,
            VehicleStatus liveActiveReading,
            java.util.function.Function<String, VehicleStatus> cachedReadingLookup,
            VehicleIdentityAnchor.Evaluation activeAntiCrossover,
            java.util.function.Function<VehicleProfile, String> protectionBadgeLookup) {
        if (vehicles == null || vehicles.size() < 2) return List.of();
        boolean allowLiveReading = activeAntiCrossover == null || activeAntiCrossover.allowCacheWrite();
        List<FleetCapsuleModel> out = new ArrayList<>(vehicles.size());
        for (VehicleProfile v : vehicles) {
            if (v == null) continue;
            boolean isActive = v.vehicleId().equals(activeVehicleId);
            VehicleStatus st = (isActive && allowLiveReading
                    && liveActiveReading != null && liveActiveReading.updatedAt() > 0L)
                    ? liveActiveReading
                    : (cachedReadingLookup != null ? cachedReadingLookup.apply(v.vehicleId()) : VehicleStatus.EMPTY);
            if (st == null) st = VehicleStatus.EMPTY;
            String metric = summarizeFleetMetric(st, v.vehicleType());
            String lock = FleetStatusSummary.fromMotion(st.motion());
            String updated = st.updatedLabel() == null || st.updatedLabel().trim().isEmpty()
                    ? "待同步"
                    : formatUpdatedText(st.updatedLabel(), true);
            String badge = protectionBadgeLookup == null ? "" : protectionBadgeLookup.apply(v);
            out.add(new FleetCapsuleModel(
                    v.vehicleId(),
                    v.brandId(),
                    v.displayName(),
                    v.vehicleType(),
                    isActive,
                    v.primaryDefault(),
                    v.primaryLocked(),
                    badge,
                    metric,
                    lock,
                    updated));
        }
        return out.size() >= 2 ? List.copyOf(out) : List.of();
    }

    private static String summarizeFleetMetric(VehicleStatus st, VehicleType type) {
        if (st == null) return "—";
        boolean twoWheel = type == VehicleType.TWO_WHEEL;
        if (st.electricPercent() != null && st.electricKm() != null) {
            return st.electricPercent() + "% · " + st.electricKm() + " km";
        }
        if (st.electricPercent() != null) {
            return st.electricPercent() + "%";
        }
        if (st.electricKm() != null) {
            return st.electricKm() + " km";
        }
        if (st.totalKm() != null) {
            return st.totalKm() + " km";
        }
        if (!twoWheel && st.fuelKm() != null) {
            return st.fuelKm() + " km";
        }
        if (!twoWheel && st.fuelPercent() != null) {
            return "油 " + st.fuelPercent() + "%";
        }
        return "—";
    }

    private static int clampPercent(int pct) {
        return Math.max(0, Math.min(100, pct));
    }


    /**
     * Computes symmetric 2/3-column row sizes for arbitrary control tile counts without dropping
     * multi-slot official widgets (e.g. {@code 5 -> [3, 2]}, {@code 6 -> [3, 3]},
     * {@code 7 -> [3, 2, 2]}, {@code 8 -> [3, 3, 2]}, {@code 10 -> [3, 3, 2, 2]}, {@code 11 -> [3, 3, 3, 2]}).
     */
    static List<Integer> tileRowCounts(int totalTiles) {
        if (totalTiles <= 0) return List.of();
        if (totalTiles <= 3) return List.of(totalTiles);
        if (totalTiles == 4) return List.of(2, 2);
        List<Integer> rows = new ArrayList<>();
        int remaining = totalTiles;
        while (remaining > 4) {
            rows.add(3);
            remaining -= 3;
        }
        if (remaining == 4) {
            rows.add(2);
            rows.add(2);
        } else if (remaining > 0) {
            rows.add(remaining);
        }
        return List.copyOf(rows);
    }

    /**
     * Keep-alive wrapper around the bound official {@code AppWidgetHostView}.
     * Blocks all touch and accessibility focus traversal when {@code ghostKeepAlive} is active
     * while keeping {@code View.VISIBLE} and exact layout dimensions intact.
     */
    static final class KeepAliveWidgetContainer extends FrameLayout {
        private boolean ghostKeepAlive;
        private boolean swipeTransit;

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
            syncVisualAndFocusState();
        }

        void setSwipeTransit(boolean transit) {
            if (this.swipeTransit == transit) return;
            this.swipeTransit = transit;
            syncVisualAndFocusState();
        }

        private void syncVisualAndFocusState() {
            boolean blockInteraction = ghostKeepAlive || swipeTransit;
            setAlpha((ghostKeepAlive && !swipeTransit) ? 0f : 1f);
            setImportantForAccessibility(blockInteraction
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            setDescendantFocusability(blockInteraction
                    ? ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    : ViewGroup.FOCUS_AFTER_DESCENDANTS);
            if (blockInteraction) {
                clearFocus();
            }
        }

        boolean isGhostKeepAlive() {
            return ghostKeepAlive;
        }

        private boolean isInteractionBlocked() {
            return ghostKeepAlive || swipeTransit;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            return !isInteractionBlocked() && super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return isInteractionBlocked() || super.onInterceptTouchEvent(ev);
        }
    }

    /**
     * Dual-layer horizontal-swipe stage hosting {@link PhoneCockpitCard} (Page 0, left) and
     * {@link KeepAliveWidgetContainer} (Page 1, right) with bottom page indicator dots.
     *
     * <p>Always keeps {@link KeepAliveWidgetContainer} {@link View#VISIBLE} and laid out at
     * {@code (0, 0, width, widgetTargetHeightPx)} whenever a card is bound, using {@code translationX}
     * and {@code swipeTransit} only during active horizontal paging transitions.
     */
    static int resolveStageIndicatorHeightDp(int pageCount) {
        return pageCount >= 3 ? 34 : 22;
    }

    static int resolvePagerTapPageIndex(
            float tapX,
            float viewWidth,
            int pageCount,
            float trackLeft,
            float trackRight) {
        int safeCount = Math.max(2, Math.min(3, pageCount));
        if (safeCount >= 3 && trackRight > trackLeft + 1f) {
            if (tapX <= trackLeft) {
                return 0;
            }
            if (tapX >= trackRight) {
                return safeCount - 1;
            }
            int idx = (int) (((tapX - trackLeft) / (trackRight - trackLeft)) * safeCount);
            return Math.max(0, Math.min(safeCount - 1, idx));
        }
        float safeWidth = Math.max(1f, viewWidth);
        return Math.max(0, Math.min(safeCount - 1, (int) ((tapX / safeWidth) * safeCount)));
    }

    static final class StageView extends FrameLayout {
        private static final long SETTLE_DURATION_MS = 190L;

        private final KeepAliveWidgetContainer widgetContainer;
        private final PhoneCockpitCard cockpitCard;
        private View rearStagePage;
        private boolean rearStagePageEnabled;
        private final PagerDotsView pagerDotsView;
        private final Consumer<StagePage> onUserSelectedStagePage;
        private final int touchSlop;
        private final float minFlingVelocityPxPerSec;
        private final int pageGapPx;
        private final int twoPageIndicatorHeightPx;
        private final int threePageIndicatorHeightPx;

        private int widgetTargetHeightPx;
        private boolean hasBoundCard;
        private StagePage activeStagePage = StagePage.NATIVE_COCKPIT;
        private float pageOffset = 0f; // 0f = native cockpit, 1f = official card, 2f = Xiaomi rear card
        private int lastAppliedViewportHeightPx = -1;

        private VelocityTracker velocityTracker;
        private ValueAnimator settleAnimator;
        private float downX;
        private float downY;
        private float dragStartOffset;
        private boolean draggingHorizontal;
        private boolean verticalRejected;

        StageView(
                Context context,
                PhoneUiKit ui,
                KeepAliveWidgetContainer widgetContainer,
                PhoneCockpitCard cockpitCard,
                int initialWidgetHeightPx,
                Consumer<Boolean> onUserSelectedCockpit) {
            this(
                    context,
                    ui,
                    widgetContainer,
                    cockpitCard,
                    null,
                    initialWidgetHeightPx,
                    page -> {
                        if (onUserSelectedCockpit != null && page != StagePage.XIAOMI_REAR_CARD) {
                            onUserSelectedCockpit.accept(page == StagePage.NATIVE_COCKPIT);
                        }
                    });
        }

        StageView(
                Context context,
                PhoneUiKit ui,
                KeepAliveWidgetContainer widgetContainer,
                PhoneCockpitCard cockpitCard,
                View rearStagePage,
                int initialWidgetHeightPx,
                Consumer<StagePage> onUserSelectedStagePage) {
            super(context);
            this.widgetContainer = Objects.requireNonNull(widgetContainer, "widgetContainer");
            this.cockpitCard = Objects.requireNonNull(cockpitCard, "cockpitCard");
            this.rearStagePage = rearStagePage;
            this.onUserSelectedStagePage = onUserSelectedStagePage == null ? page -> {} : onUserSelectedStagePage;
            this.cockpitCard.setOnRevealOfficialCardClicked(() -> selectStagePageFromUser(StagePage.OFFICIAL_CARD));
            this.widgetTargetHeightPx = Math.max(1, initialWidgetHeightPx);
            float density = context.getResources().getDisplayMetrics().density;
            this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            this.minFlingVelocityPxPerSec = Math.max(
                    300f * density,
                    ViewConfiguration.get(context).getScaledMinimumFlingVelocity() * 2.2f);
            this.pageGapPx = Math.round(12f * density);
            this.twoPageIndicatorHeightPx = Math.round(resolveStageIndicatorHeightDp(2) * density);
            this.threePageIndicatorHeightPx = Math.round(resolveStageIndicatorHeightDp(3) * density);

            setClipChildren(true);
            setClipToPadding(true);
            addView(widgetContainer, new LayoutParams(LayoutParams.MATCH_PARENT, this.widgetTargetHeightPx));
            addView(cockpitCard, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            if (this.rearStagePage != null) {
                addView(this.rearStagePage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
                this.rearStagePage.setVisibility(View.GONE);
            }
            this.pagerDotsView = new PagerDotsView(
                    context,
                    ui,
                    pageIdx -> selectStagePageFromUser(StagePage.fromIndex(pageIdx, pageCount())));
            addView(pagerDotsView, new LayoutParams(LayoutParams.MATCH_PARENT, this.twoPageIndicatorHeightPx));
            cockpitCard.setVisibility(View.GONE);
            pagerDotsView.setVisibility(View.GONE);
        }

        int pageCount() {
            return (rearStagePage != null && rearStagePageEnabled) ? 3 : 2;
        }

        private int currentIndicatorHeightPx() {
            return pageCount() >= 3 ? threePageIndicatorHeightPx : twoPageIndicatorHeightPx;
        }

        float maxPageOffset() {
            return pageCount() - 1f;
        }

        KeepAliveWidgetContainer widgetContainer() {
            return widgetContainer;
        }

        PhoneCockpitCard cockpitCard() {
            return cockpitCard;
        }

        boolean isShowingCockpit() {
            return hasBoundCard && activeStagePage == StagePage.NATIVE_COCKPIT;
        }

        boolean isShowingRearCard() {
            return hasBoundCard && pageCount() == 3 && activeStagePage == StagePage.XIAOMI_REAR_CARD;
        }

        StagePage currentStagePage() {
            return activeStagePage;
        }

        float currentPageOffset() {
            return pageOffset;
        }

        void updateStageState(boolean hasCard, int targetWidgetHeightPx, boolean showCockpit) {
            updateStageState(
                    hasCard,
                    targetWidgetHeightPx,
                    showCockpit ? StagePage.NATIVE_COCKPIT : StagePage.OFFICIAL_CARD,
                    false);
        }

        void updateStageState(
                boolean hasCard,
                int targetWidgetHeightPx,
                StagePage targetPage,
                boolean enableRearPage) {
            updateStageState(hasCard, targetWidgetHeightPx, targetPage, enableRearPage, false);
        }

        void updateStageState(
                boolean hasCard,
                int targetWidgetHeightPx,
                StagePage targetPage,
                boolean enableRearPage,
                boolean rearFeatureActive) {
            int safeHeight = Math.max(1, targetWidgetHeightPx);
            boolean wasBound = this.hasBoundCard;
            boolean heightChanged = this.widgetTargetHeightPx != safeHeight;
            boolean effectiveRearEnabled = enableRearPage && this.rearStagePage != null;
            boolean pageCountChanged = this.rearStagePageEnabled != effectiveRearEnabled;
            this.hasBoundCard = hasCard;
            this.widgetTargetHeightPx = safeHeight;
            this.rearStagePageEnabled = effectiveRearEnabled;
            this.pagerDotsView.setPageCount(pageCount());
            this.pagerDotsView.setRearFeatureActive(rearFeatureActive);

            StagePage safePage = targetPage == null ? StagePage.NATIVE_COCKPIT : targetPage;
            if (!effectiveRearEnabled && safePage == StagePage.XIAOMI_REAR_CARD) {
                safePage = StagePage.NATIVE_COCKPIT;
            }
            this.activeStagePage = safePage;

            if (!hasCard) {
                cancelSettleAnimator();
                draggingHorizontal = false;
                widgetContainer.setSwipeTransit(false);
                widgetContainer.setGhostKeepAlive(false);
                widgetContainer.setTranslationX(0f);
                cockpitCard.setTranslationX(0f);
                if (rearStagePage != null) {
                    rearStagePage.setTranslationX(0f);
                    rearStagePage.setVisibility(View.GONE);
                }
                widgetContainer.setVisibility(View.GONE);
                cockpitCard.setVisibility(View.GONE);
                pagerDotsView.setVisibility(View.GONE);
                setVisibility(View.GONE);
                if (wasBound || heightChanged || pageCountChanged) requestLayout();
                return;
            }

            setVisibility(View.VISIBLE);
            pagerDotsView.setVisibility(View.VISIBLE);
            // Architecture Redline 2: NEVER set widgetContainer to GONE/INVISIBLE while hasCard is true.
            widgetContainer.setVisibility(View.VISIBLE);

            float targetOffset = (float) safePage.index;
            if (!wasBound || getWidth() <= 0) {
                cancelSettleAnimator();
                applyPageOffset(targetOffset, true);
                requestLayout();
            } else if (!draggingHorizontal && Math.abs(pageOffset - targetOffset) > 0.004f) {
                animateToOffset(targetOffset);
            } else if (!draggingHorizontal) {
                applyPageOffset(targetOffset, heightChanged || pageCountChanged);
                if (heightChanged || pageCountChanged) requestLayout();
            }
        }

        void selectStagePageFromUser(StagePage page) {
            if (!hasBoundCard || page == null) return;
            StagePage target = (!rearStagePageEnabled && page == StagePage.XIAOMI_REAR_CARD)
                    ? StagePage.OFFICIAL_CARD
                    : page;
            this.activeStagePage = target;
            animateToOffset((float) target.index);
            onUserSelectedStagePage.accept(target);
        }

        private void cancelSettleAnimator() {
            if (settleAnimator != null) {
                settleAnimator.cancel();
                settleAnimator = null;
            }
        }

        private void animateToOffset(float targetOffset) {
            cancelSettleAnimator();
            float start = this.pageOffset;
            if (Math.abs(start - targetOffset) <= 0.004f) {
                applyPageOffset(targetOffset, true);
                return;
            }
            ValueAnimator animator = ValueAnimator.ofFloat(start, targetOffset);
            animator.setDuration(SETTLE_DURATION_MS);
            animator.setInterpolator(new DecelerateInterpolator(1.6f));
            animator.addUpdateListener(anim -> {
                float value = (Float) anim.getAnimatedValue();
                applyPageOffset(value, false);
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (settleAnimator == animator) {
                        settleAnimator = null;
                        applyPageOffset(targetOffset, true);
                    }
                }
            });
            settleAnimator = animator;
            animator.start();
        }

        private void applyPageOffset(float nextOffset, boolean forceLayoutSync) {
            float maxOff = maxPageOffset();
            float clamped = Math.max(0f, Math.min(maxOff, nextOffset));
            this.pageOffset = clamped;
            pagerDotsView.setPageOffset(clamped);
            if (!hasBoundCard) return;

            int width = getWidth();
            int span = width > 0 ? (width + pageGapPx) : 0;
            boolean atCockpitRest = clamped <= 0.001f;
            boolean atOfficialRest = Math.abs(clamped - 1f) <= 0.001f;
            boolean atRearRest = maxOff > 1.5f && clamped >= 1.999f;

            if (atCockpitRest) {
                cockpitCard.setVisibility(View.VISIBLE);
                cockpitCard.setTranslationX(0f);
                cockpitCard.setAlpha(1f);
                if (rearStagePage != null) {
                    rearStagePage.setVisibility(View.GONE);
                    rearStagePage.setTranslationX(0f);
                }
                widgetContainer.setSwipeTransit(false);
                widgetContainer.setGhostKeepAlive(true);
                widgetContainer.setTranslationX(0f);
            } else if (atOfficialRest) {
                cockpitCard.setVisibility(View.GONE);
                cockpitCard.setTranslationX(0f);
                if (rearStagePage != null) {
                    rearStagePage.setVisibility(View.GONE);
                    rearStagePage.setTranslationX(0f);
                }
                widgetContainer.setSwipeTransit(false);
                widgetContainer.setGhostKeepAlive(false);
                widgetContainer.setTranslationX(0f);
            } else if (atRearRest) {
                cockpitCard.setVisibility(View.GONE);
                cockpitCard.setTranslationX(0f);
                if (rearStagePage != null) {
                    rearStagePage.setVisibility(View.VISIBLE);
                    rearStagePage.setAlpha(1f);
                    rearStagePage.setTranslationX(0f);
                }
                // KeepAliveWidgetContainer remains VISIBLE with ghostKeepAlive=true (Redline 2).
                widgetContainer.setSwipeTransit(false);
                widgetContainer.setGhostKeepAlive(true);
                widgetContainer.setTranslationX(0f);
            } else if (clamped < 1f) {
                cockpitCard.setVisibility(View.VISIBLE);
                cockpitCard.setAlpha(1f);
                cockpitCard.setTranslationX(-clamped * span);
                if (rearStagePage != null) {
                    rearStagePage.setVisibility(View.GONE);
                    rearStagePage.setTranslationX(0f);
                }
                widgetContainer.setSwipeTransit(true);
                widgetContainer.setTranslationX((1f - clamped) * span);
            } else {
                cockpitCard.setVisibility(View.GONE);
                cockpitCard.setTranslationX(0f);
                widgetContainer.setSwipeTransit(true);
                widgetContainer.setTranslationX((1f - clamped) * span);
                if (rearStagePage != null) {
                    rearStagePage.setVisibility(View.VISIBLE);
                    rearStagePage.setAlpha(1f);
                    rearStagePage.setTranslationX((2f - clamped) * span);
                }
            }

            int cockpitH = cockpitCard.getMeasuredHeight() > 0 ? cockpitCard.getMeasuredHeight() : widgetTargetHeightPx;
            int rearH = (rearStagePage != null && rearStagePage.getMeasuredHeight() > 0)
                    ? rearStagePage.getMeasuredHeight()
                    : cockpitH;
            int targetViewportH = interpolateStageViewportHeight(
                    cockpitH, widgetTargetHeightPx, rearH, clamped, pageCount());
            if (forceLayoutSync || Math.abs(targetViewportH - lastAppliedViewportHeightPx) >= 2) {
                requestLayout();
            }
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            if (!hasBoundCard) return false;
            float maxOff = maxPageOffset();
            if (direction > 0) return pageOffset < maxOff - 0.02f;
            if (direction < 0) return pageOffset > 0.02f;
            return false;
        }

        private boolean isAtOuterSwipeBoundary(float dx) {
            float maxOff = maxPageOffset();
            return (dx < 0f && pageOffset >= maxOff - 0.02f) || (dx > 0f && pageOffset <= 0.02f);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (!hasBoundCard) return super.onInterceptTouchEvent(ev);
            // Let taps inside bottom pager dots go directly to pagerDotsView
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN
                    && ev.getY() >= getHeight() - currentIndicatorHeightPx()) {
                return false;
            }
            int action = ev.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    downX = ev.getX();
                    downY = ev.getY();
                    verticalRejected = false;
                    recycleVelocityTracker();
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(ev);
                    if (settleAnimator != null && settleAnimator.isRunning()
                            && Math.abs(pageOffset - Math.round(pageOffset)) > 0.01f) {
                        cancelSettleAnimator();
                        dragStartOffset = pageOffset;
                        draggingHorizontal = true;
                        requestParentDisallowIntercept();
                        return true;
                    }
                    dragStartOffset = pageOffset;
                    draggingHorizontal = false;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (verticalRejected) return false;
                    if (velocityTracker != null) velocityTracker.addMovement(ev);
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                        verticalRejected = true;
                        return false;
                    }
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        if (isAtOuterSwipeBoundary(dx)) {
                            verticalRejected = true;
                            return false;
                        }
                        cancelSettleAnimator();
                        draggingHorizontal = true;
                        downX = ev.getX();
                        dragStartOffset = pageOffset;
                        requestParentDisallowIntercept();
                        return true;
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingHorizontal = false;
                    verticalRejected = false;
                    recycleVelocityTracker();
                }
                default -> {}
            }
            return draggingHorizontal;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!hasBoundCard) return super.onTouchEvent(ev);
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            velocityTracker.addMovement(ev);
            int action = ev.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    cancelSettleAnimator();
                    downX = ev.getX();
                    downY = ev.getY();
                    dragStartOffset = pageOffset;
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (!draggingHorizontal) {
                        if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.1f) {
                            if (isAtOuterSwipeBoundary(dx)) {
                                return false;
                            }
                            draggingHorizontal = true;
                            downX = ev.getX();
                            dragStartOffset = pageOffset;
                            requestParentDisallowIntercept();
                        } else {
                            return true;
                        }
                    }
                    int width = Math.max(1, getWidth());
                    float rawOffset = dragStartOffset - ((ev.getX() - downX) / (float) width);
                    applyPageOffset(rawOffset, false);
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    float vx = 0f;
                    if (action == MotionEvent.ACTION_UP && velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        vx = velocityTracker.getXVelocity();
                    }
                    boolean wasDragging = draggingHorizontal;
                    draggingHorizontal = false;
                    verticalRejected = false;
                    recycleVelocityTracker();
                    int count = pageCount();
                    if (wasDragging || Math.abs(pageOffset - Math.round(pageOffset)) > 0.001f) {
                        int snapIdx = action != MotionEvent.ACTION_CANCEL
                                ? resolveSnapStagePageIndex(dragStartOffset, pageOffset, vx, minFlingVelocityPxPerSec, count)
                                : Math.max(0, Math.min(count - 1, Math.round(pageOffset)));
                        selectStagePageFromUser(StagePage.fromIndex(snapIdx, count));
                        return true;
                    }
                }
                default -> {}
            }
            return super.onTouchEvent(ev);
        }

        private void requestParentDisallowIntercept() {
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(true);
            }
        }

        private void recycleVelocityTracker() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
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

            int unspecifiedHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            cockpitCard.measure(exactWidth, unspecifiedHeight);
            int cockpitH = cockpitCard.getMeasuredHeight() > 0 ? cockpitCard.getMeasuredHeight() : widgetTargetHeightPx;

            int rearH = cockpitH;
            if (rearStagePage != null && rearStagePageEnabled) {
                rearStagePage.measure(exactWidth, unspecifiedHeight);
                if (rearStagePage.getMeasuredHeight() > 0) {
                    rearH = rearStagePage.getMeasuredHeight();
                }
            }

            int indicatorH = currentIndicatorHeightPx();
            int exactDotsHeight = MeasureSpec.makeMeasureSpec(indicatorH, MeasureSpec.EXACTLY);
            pagerDotsView.measure(exactWidth, exactDotsHeight);

            int cardViewportH = interpolateStageViewportHeight(
                    cockpitH, widgetTargetHeightPx, rearH, pageOffset, pageCount());
            lastAppliedViewportHeightPx = cardViewportH;
            setMeasuredDimension(width, cardViewportH + indicatorH);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            if (!hasBoundCard) return;
            int width = Math.max(0, right - left);
            // Always lay out widgetContainer at its full brand height so RemoteViews & WidgetTree bounds stay 100% valid.
            widgetContainer.layout(0, 0, width, widgetTargetHeightPx);
            int cockpitH = cockpitCard.getMeasuredHeight() > 0 ? cockpitCard.getMeasuredHeight() : widgetTargetHeightPx;
            cockpitCard.layout(0, 0, width, cockpitH);
            int rearH = cockpitH;
            if (rearStagePage != null && rearStagePageEnabled) {
                rearH = rearStagePage.getMeasuredHeight() > 0 ? rearStagePage.getMeasuredHeight() : cockpitH;
                rearStagePage.layout(0, 0, width, rearH);
            }
            int cardViewportH = interpolateStageViewportHeight(
                    cockpitH, widgetTargetHeightPx, rearH, pageOffset, pageCount());
            pagerDotsView.layout(0, cardViewportH, width, cardViewportH + currentIndicatorHeightPx());
        }
    }

    /**
     * Compact 2-dot or 3-dot horizontal page indicator rendered at the bottom of {@link StageView}.
     * Supports live pill-width interpolation during swipes and direct tap-to-switch.
     */
    private static final class PagerDotsView extends View {
        private static final int MAX_PAGES = 3;
        private static final String[] THREE_PAGE_LABELS = {
                XiaomiRearScreenModel.STAGE_LABEL_NATIVE_COCKPIT,
                XiaomiRearScreenModel.STAGE_LABEL_OFFICIAL_CARD,
                XiaomiRearScreenModel.STAGE_LABEL_XIAOMI_REAR
        };

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Typeface normalLabelTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final Typeface boldLabelTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);
        private final RectF dotRect = new RectF();
        private final float[] widths = new float[MAX_PAGES];
        private final float[] weights = new float[MAX_PAGES];
        private final Consumer<Integer> onPageIndexTapped;
        private ThemeStyles.Palette palette;
        private int pageCount = 2;
        private float pageOffset = 0f;
        private boolean rearFeatureActive;
        private float lastTrackLeft;
        private float lastTrackRight;

        PagerDotsView(Context context, PhoneUiKit ui, Consumer<Integer> onPageIndexTapped) {
            super(context);
            this.onPageIndexTapped = onPageIndexTapped == null ? idx -> {} : onPageIndexTapped;
            setClickable(true);
            setFocusable(true);
            updateAccessibilityDescription();
            if (ui != null) {
                ui.themeStyles().bind(this, (view, nextPalette) -> {
                    this.palette = nextPalette;
                    invalidate();
                });
            }
        }

        void setPageCount(int count) {
            int safe = Math.max(2, Math.min(MAX_PAGES, count));
            if (this.pageCount != safe) {
                this.pageCount = safe;
                this.pageOffset = Math.min(this.pageOffset, safe - 1f);
                updateAccessibilityDescription();
                invalidate();
            }
        }

        void setRearFeatureActive(boolean active) {
            if (this.rearFeatureActive != active) {
                this.rearFeatureActive = active;
                invalidate();
            }
        }

        void setPageOffset(float offset) {
            float maxOff = pageCount - 1f;
            float clamped = Math.max(0f, Math.min(maxOff, offset));
            boolean pageFlipped = Math.round(this.pageOffset) != Math.round(clamped);
            this.pageOffset = clamped;
            if (pageFlipped) {
                updateAccessibilityDescription();
            }
            invalidate();
        }

        private void updateAccessibilityDescription() {
            int idx = Math.max(0, Math.min(pageCount - 1, Math.round(pageOffset)));
            if (pageCount == 3) {
                String label = switch (idx) {
                    case 0 -> "原生座舱";
                    case 1 -> "官方原卡";
                    default -> "小米背屏卡片";
                };
                setContentDescription("当前为" + label + "，第 " + (idx + 1) + " 页共 3 页，左右滑动或点击下方标签切换");
            } else {
                setContentDescription(idx == 0
                        ? "当前为原生座舱，第 1 页共 2 页，左右滑动或点击切换官方原卡"
                        : "当前为官方原卡，第 2 页共 2 页，左右滑动或点击切换原生座舱");
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                int tappedIdx = resolvePagerTapPageIndex(
                        event.getX(), getWidth(), pageCount, lastTrackLeft, lastTrackRight);
                performClick();
                onPageIndexTapped.accept(tappedIdx);
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float d = getResources().getDisplayMetrics().density;
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            float t = Math.max(0f, Math.min(pageCount - 1f, pageOffset));

            if (pageCount >= 3) {
                drawLabeledThreePageTrack(canvas, w, h, d, day, t);
                return;
            }

            lastTrackLeft = 0f;
            lastTrackRight = 0f;
            int activeColor = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            int inactiveColor = day ? 0x42152c3c : 0x4ef3f8fc;
            float dotH = 5.5f * d;
            float activeW = 16f * d;
            float inactiveW = 5.5f * d;
            float gap = 7f * d;

            float totalW = gap * (pageCount - 1);
            for (int i = 0; i < pageCount; i++) {
                float activeFrac = Math.max(0f, 1f - Math.abs(t - i));
                weights[i] = activeFrac;
                widths[i] = inactiveW + (activeW - inactiveW) * activeFrac;
                totalW += widths[i];
            }

            float curX = (w - totalW) / 2f;
            float topY = (h - dotH) / 2f + 1.5f * d;
            float radius = dotH / 2f;

            for (int i = 0; i < pageCount; i++) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(HandheldMotion.blendArgb(inactiveColor, activeColor, weights[i]));
                dotRect.set(curX, topY, curX + widths[i], topY + dotH);
                canvas.drawRoundRect(dotRect, radius, radius, paint);
                curX += widths[i] + gap;
            }
        }

        private void drawLabeledThreePageTrack(
                Canvas canvas, float w, float h, float d, boolean day, float t) {
            float trackW = Math.min(Math.max(180f * d, w - 20f * d), 258f * d);
            float trackH = 26f * d;
            float trackL = (w - trackW) / 2f;
            float trackT = (h - trackH) / 2f + 2f * d;
            lastTrackLeft = trackL;
            lastTrackRight = trackL + trackW;

            // 1. Concentric outer trough
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(day ? 0x120F172A : 0x1AFFFFFF);
            dotRect.set(trackL, trackT, trackL + trackW, trackT + trackH);
            canvas.drawRoundRect(dotRect, trackH / 2f, trackH / 2f, paint);

            // 2. Live-interpolated floating active capsule
            float pad = 2.5f * d;
            float segW = (trackW - pad * 2f) / 3f;
            float pillH = trackH - pad * 2f;
            float pillL = trackL + pad + t * segW;
            float pillT = trackT + pad;
            float pillR = pillH / 2f;
            dotRect.set(pillL, pillT, pillL + segW, pillT + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(day ? 0xFFFFFFFF : PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette));
            canvas.drawRoundRect(dotRect, pillR, pillR, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 0.75f * d));
            paint.setColor(day ? 0x160F172A : 0x36599CFF);
            canvas.drawRoundRect(dotRect, pillR, pillR, paint);

            // 3. Three micro-tab captions + mint discovery dot on "妙享背屏" when not yet enabled
            float textPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11.2f, getResources().getDisplayMetrics());
            labelPaint.setTextSize(textPx);
            int dayAccent = (palette != null && palette != ThemeStyles.DAY)
                    ? palette.accent()
                    : MiuixUiPrimitives.HYPER_BLUE_DAY;
            int activeTextColor = day ? dayAccent : Color.WHITE;
            int inactiveTextColor = day ? 0xFF556173 : PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            int mintDotColor = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float textBaseline = trackT + (trackH - (fm.ascent + fm.descent)) / 2f;

            for (int i = 0; i < 3; i++) {
                float activeFrac = Math.max(0f, 1f - Math.abs(t - i));
                labelPaint.setTypeface(activeFrac >= 0.5f ? boldLabelTypeface : normalLabelTypeface);
                labelPaint.setColor(HandheldMotion.blendArgb(inactiveTextColor, activeTextColor, activeFrac));
                String text = THREE_PAGE_LABELS[i];
                float textW = labelPaint.measureText(text);
                boolean showDot = (i == 2) && !rearFeatureActive;
                float dotRadius = 2.4f * d;
                float dotGap = 3.2f * d;
                float totalItemW = showDot ? (textW + dotGap + dotRadius * 2f) : textW;
                float cellCenterX = trackL + pad + segW * (i + 0.5f);
                float startX = cellCenterX - totalItemW / 2f;
                canvas.drawText(text, startX, textBaseline, labelPaint);
                if (showDot) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(mintDotColor);
                    canvas.drawCircle(
                            startX + textW + dotGap + dotRadius,
                            trackT + trackH / 2f,
                            dotRadius,
                            paint);
                }
            }
        }
    }

    // --- UI Fields ---
    private final PhoneUiKit ui;
    private final Runnable onRefreshClicked;
    private final Runnable onOpenStudioClicked;
    private final Runnable onRequestArmClicked;
    private final Consumer<TileModel> onTileClicked;
    private Consumer<FleetCapsuleModel> onFleetCapsuleClicked = capsule -> {};
    private Consumer<FleetCapsuleModel> onFleetCapsuleLongPressed = capsule -> {};
    private Runnable onAntiCrossoverBannerClicked = () -> {};
    private Runnable onOpenGarageManagerClicked = () -> {};
    private Runnable onRevealOfficialCardClicked = () -> {};
    private Consumer<RefreshState> onRefreshStateChanged = state -> {};
    private ArmStripAction activeArmStripAction = ArmStripAction.NONE;

    private final LinearLayout fleetHeaderSection;
    private final HorizontalScrollView fleetCapsuleScroll;
    private final LinearLayout fleetCapsuleRow;
    private final TextView fleetOverviewToggleView;
    private final TextView fleetManageButtonView;
    private final LinearLayout fleetOverviewListContainer;
    private final TextView antiCrossoverBannerView;
    private boolean fleetOverviewExpanded;

    private final View statusDotView;
    private final GradientDrawable statusDotDrawable;
    private final TextView titleView;
    private final TextView motionPillView;
    private final LinearLayout refreshCapsuleView;
    private final RefreshGlyphView refreshGlyphView;
    private final TextView refreshCapsuleTextView;
    private final StudioHexButtonView studioButtonView;

    private final Typeface normalCapsuleTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface boldCapsuleTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private RefreshState refreshState = RefreshState.IDLE;
    private boolean suppressInlineRefreshFeedback;
    private boolean lastModelRefreshEnabled = true;
    private RefreshBaseline activeRefreshBaseline;
    private boolean manualRefreshSupported = true;
    private final Runnable refreshWatchdogTask = this::onRefreshWatchdogExpired;
    private final Runnable refreshResetToIdleTask = this::resetRefreshToIdle;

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
    private boolean lastDuplicateLockIconsDropped;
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
        this.onOpenStudioClicked = onOpenStudioClicked;
        this.onRequestArmClicked = onRequestArmClicked == null ? () -> {} : onRequestArmClicked;
        this.onTileClicked = onTileClicked == null ? tile -> {} : onTileClicked;

        setOrientation(VERTICAL);
        setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(16));

        // 0. Multi-Vehicle Garage Capsule Bar & Collapsible Fleet Overview (>= 2 vehicles only)
        fleetHeaderSection = ui.column();
        fleetHeaderSection.setVisibility(View.GONE);
        LinearLayout capsuleBarWrap = ui.row();
        fleetCapsuleScroll = new HorizontalScrollView(context);
        fleetCapsuleScroll.setHorizontalScrollBarEnabled(false);
        fleetCapsuleScroll.setClipToPadding(false);
        fleetCapsuleRow = ui.row();
        fleetCapsuleScroll.addView(fleetCapsuleRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        capsuleBarWrap.addView(fleetCapsuleScroll, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        fleetOverviewToggleView = new TextView(context);
        fleetOverviewToggleView.setText("车库总览");
        fleetOverviewToggleView.setTextSize(11.5f);
        fleetOverviewToggleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        fleetOverviewToggleView.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        fleetOverviewToggleView.setOnClickListener(v -> {
            fleetOverviewExpanded = !fleetOverviewExpanded;
            if (lastRenderedModel != null) {
                renderFleetSection(lastRenderedModel.fleetCapsules(), lastRenderedModel.textScaleFactor());
            }
        });
        LayoutParams toggleLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        toggleLp.setMarginStart(ui.dp(6));
        capsuleBarWrap.addView(fleetOverviewToggleView, toggleLp);

        fleetManageButtonView = new TextView(context);
        fleetManageButtonView.setText("车库");
        HandheldMotion.attachSpringPress(fleetManageButtonView);
        fleetManageButtonView.setTextSize(11.5f);
        fleetManageButtonView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        fleetManageButtonView.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        fleetManageButtonView.setFocusable(true);
        fleetManageButtonView.setContentDescription("打开我的车库");
        fleetManageButtonView.setOnClickListener(v -> this.onOpenGarageManagerClicked.run());
        fleetManageButtonView.setVisibility(
                TopHeaderAndCarAudioPolicy.shouldShowInnerCockpitGarageButton() ? View.VISIBLE : View.GONE);
        LayoutParams manageLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        manageLp.setMarginStart(ui.dp(5));
        capsuleBarWrap.addView(fleetManageButtonView, manageLp);
        fleetHeaderSection.addView(capsuleBarWrap, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        fleetOverviewListContainer = ui.column();
        fleetOverviewListContainer.setVisibility(View.GONE);
        LayoutParams overviewLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        overviewLp.topMargin = ui.dp(7);
        fleetHeaderSection.addView(fleetOverviewListContainer, overviewLp);

        LayoutParams fleetSecLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        fleetSecLp.bottomMargin = ui.dp(10);
        addView(fleetHeaderSection, fleetSecLp);

        antiCrossoverBannerView = new TextView(context);
        antiCrossoverBannerView.setTextSize(12f);
        antiCrossoverBannerView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        antiCrossoverBannerView.setGravity(Gravity.CENTER_VERTICAL);
        antiCrossoverBannerView.setPadding(ui.dp(11), ui.dp(8), ui.dp(11), ui.dp(8));
        antiCrossoverBannerView.setVisibility(View.GONE);
        antiCrossoverBannerView.setOnClickListener(v -> onAntiCrossoverBannerClicked.run());
        ui.themeStyles().bind(antiCrossoverBannerView, (view, palette) -> styleArmStrip((TextView) view, palette));
        LayoutParams antiLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        antiLp.bottomMargin = ui.dp(9);
        addView(antiCrossoverBannerView, antiLp);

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

        refreshCapsuleView = new LinearLayout(context);
        refreshCapsuleView.setOrientation(HORIZONTAL);
        refreshCapsuleView.setGravity(Gravity.CENTER_VERTICAL);
        refreshCapsuleView.setMinimumHeight(ui.dp(28));
        refreshCapsuleView.setPadding(ui.dp(9), ui.dp(4), ui.dp(10), ui.dp(4));
        refreshCapsuleView.setFocusable(true);
        refreshCapsuleView.setClickable(true);
        HandheldMotion.attachSpringPress(refreshCapsuleView);
        refreshCapsuleView.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            this.onRefreshClicked.run();
        });

        refreshGlyphView = new RefreshGlyphView(context);
        LinearLayout.LayoutParams glyphLp = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12));
        glyphLp.setMarginEnd(ui.dp(4));
        refreshCapsuleView.addView(refreshGlyphView, glyphLp);

        refreshCapsuleTextView = new TextView(context);
        refreshCapsuleTextView.setText("刷新车况");
        refreshCapsuleTextView.setTextSize(11.5f);
        refreshCapsuleTextView.setSingleLine(true);
        refreshCapsuleTextView.setTypeface(normalCapsuleTypeface);
        refreshCapsuleView.addView(refreshCapsuleTextView, new LinearLayout.LayoutParams(-2, -2));

        ui.themeStyles().bind(refreshCapsuleView, (view, palette) -> syncRefreshCapsuleVisuals(palette));
        topBar.addView(refreshCapsuleView, new LinearLayout.LayoutParams(-2, -2));

        studioButtonView = new StudioHexButtonView(context);
        if (this.onOpenStudioClicked != null) {
            studioButtonView.setContentDescription("自定义座舱与穿戴表盘");
            studioButtonView.setFocusable(true);
            studioButtonView.setClickable(true);
            HandheldMotion.attachSpringPress(studioButtonView);
            studioButtonView.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                this.onOpenStudioClicked.run();
            });
            ui.themeStyles().bind(studioButtonView, (view, palette) -> styleStudioHexButton((StudioHexButtonView) view, palette));
            LinearLayout.LayoutParams studioLp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
            // Safe 10dp anti-mistouch gap between refresh capsule and [⬡] studio button
            studioLp.setMarginStart(ui.dp(10));
            topBar.addView(studioButtonView, studioLp);
        } else {
            studioButtonView.setVisibility(View.GONE);
        }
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
        if (this.onOpenStudioClicked != null) {
            carStageView.setContentDescription("车辆外观预览，点击可定制车图");
            carStageView.setOnClickListener(v -> this.onOpenStudioClicked.run());
        } else {
            carStageView.setContentDescription("车辆外观预览");
        }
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
        armHintStrip.setText(ARM_READY_PROMPT_TEXT);
        armHintStrip.setTextSize(12f);
        armHintStrip.setGravity(Gravity.CENTER);
        armHintStrip.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
        armHintStrip.setFocusable(true);
        armHintStrip.setOnClickListener(v -> handleArmStripClicked());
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
                renderFleetSection(lastRenderedModel.fleetCapsules(), lastRenderedModel.textScaleFactor());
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
        this.lastDuplicateLockIconsDropped = app != null
                && app.widgets != null
                && app.widgets.hasDroppedDuplicateLockIcons(app.widgets.primary());
        float scale = model.textScaleFactor();
        currentTone = model.statusTone();

        renderFleetSection(model.fleetCapsules(), scale);
        boolean hasAntiCrossover = model.antiCrossoverBanner() != null && !model.antiCrossoverBanner().isEmpty();
        antiCrossoverBannerView.setVisibility(hasAntiCrossover ? View.VISIBLE : View.GONE);
        if (hasAntiCrossover) {
            antiCrossoverBannerView.setText("防串车护栏 · " + model.antiCrossoverBanner());
        }

        titleView.setVisibility(model.showTitle() ? View.VISIBLE : View.GONE);
        titleView.setText(model.title());
        titleView.setTextSize(15.5f * scale);

        boolean showMotion = !model.motionText().isEmpty();
        motionPillView.setVisibility(showMotion ? View.VISIBLE : View.GONE);
        motionPillView.setText(model.motionText());
        styleStatusTone(activePalette);

        this.manualRefreshSupported = resolveManualRefreshSupport(app, model);
        this.lastModelRefreshEnabled = model.refreshEnabled();
        maybeObservePassiveRefreshUpdate(app);
        boolean allowTap = model.refreshEnabled() && refreshState != RefreshState.REFRESHING;
        refreshCapsuleView.setEnabled(allowTap || !manualRefreshSupported);
        syncRefreshCapsuleVisuals(activePalette);

        heroCaptionView.setText(model.heroCaption());
        heroCaptionView.setTextSize(12f * scale);
        heroNumberView.setText(model.heroNumber());
        heroUnitView.setText(model.heroUnit());

        boolean keepAssetsStable = !model.refreshEnabled() || refreshState == RefreshState.REFRESHING;
        Bitmap carBmp = model.showCarStage()
                ? resolveCarBitmap(app, model.carMode(), keepAssetsStable)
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
                app, this.lastRenderedControls, keepAssetsStable, activePalette == ThemeStyles.DAY);
        renderControlTiles(model.tiles(), scale, model.refreshEnabled(), officialIcons);

        syncArmStripVisuals();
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
        String vehicleId = app.activeVehicleId();
        String vehicleScope = (vehicleId == null || vehicleId.isBlank()) ? brandId : (brandId + "#" + vehicleId);
        CustomCarImageStore store = app.customCarImages();

        if (carMode == WearDialConfig.CarMode.CUSTOM && store != null
                && store.hasCustomImageForVehicle(vehicleId, brandId)) {
            File f = store.fileForVehicle(vehicleId, brandId);
            String customKey = "custom:" + vehicleId + ":" + brandId + ":" + f.lastModified() + ":" + f.length();
            if (customKey.equals(cachedCarBitmapKey)
                    && cachedCarBitmap != null && !cachedCarBitmap.isRecycled()) {
                return cachedCarBitmap;
            }
            byte[] customBytes = store.readCustomPngBytesForVehicle(vehicleId, brandId);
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
            String autoKey = "auto:" + vehicleScope + ":" + official.hash();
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
                cachedAutoBrandId = vehicleScope;
                cachedCarBitmap = decodedOfficial;
                return cachedCarBitmap;
            }
        }

        boolean hasCached = cachedCarBitmap != null && !cachedCarBitmap.isRecycled();
        boolean cardDisables = app.widgets != null && app.widgets.currentCardDisablesCarImage();
        boolean refreshingOrBusy = controlBusy
                || (app.widgets != null && app.widgets.isPrimaryCarImageRefreshing());
        if (shouldRetainPreviousAutoCarBitmap(
                vehicleScope, cachedAutoBrandId, hasCached, cardDisables, refreshingOrBusy)) {
            return cachedCarBitmap;
        }

        cachedCarBitmapKey = "auto:" + vehicleScope + ":none";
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
        String vehId = app.activeVehicleId();
        String brandId = (vehId == null || vehId.isBlank()) ? app.brand.id : (app.brand.id + "#" + vehId);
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

    void bindFleetCallbacks(
            Consumer<FleetCapsuleModel> onCapsuleTap,
            Consumer<FleetCapsuleModel> onCapsuleLongPress,
            Runnable onAntiCrossoverTap) {
        bindFleetCallbacks(onCapsuleTap, onCapsuleLongPress, onAntiCrossoverTap, null);
    }

    void bindFleetCallbacks(
            Consumer<FleetCapsuleModel> onCapsuleTap,
            Consumer<FleetCapsuleModel> onCapsuleLongPress,
            Runnable onAntiCrossoverTap,
            Runnable onGarageManageTap) {
        this.onFleetCapsuleClicked = onCapsuleTap == null ? c -> {} : onCapsuleTap;
        this.onFleetCapsuleLongPressed = onCapsuleLongPress == null ? c -> {} : onCapsuleLongPress;
        this.onAntiCrossoverBannerClicked = onAntiCrossoverTap == null ? () -> {} : onAntiCrossoverTap;
        this.onOpenGarageManagerClicked = onGarageManageTap == null ? () -> {} : onGarageManageTap;
    }

    private void renderFleetSection(List<FleetCapsuleModel> capsules, float scale) {
        fleetCapsuleRow.removeAllViews();
        fleetOverviewListContainer.removeAllViews();
        if (capsules == null || capsules.size() < 2) {
            fleetHeaderSection.setVisibility(View.GONE);
            fleetOverviewListContainer.setVisibility(View.GONE);
            return;
        }
        fleetHeaderSection.setVisibility(View.VISIBLE);
        ThemeStyles.Palette palette = activePalette;
        boolean day = palette == ThemeStyles.DAY;
        int mintFg = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
        int inkFg = PhoneUiKit.foreground(PhoneUiKit.INK, palette);
        int mutedFg = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);

        fleetOverviewToggleView.setText(fleetOverviewExpanded ? "收起总览" : ("总览 (" + capsules.size() + ")"));
        fleetOverviewToggleView.setTextColor(mintFg);
        fleetOverviewToggleView.setBackground(ui.rounded(
                PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette), 12));
        fleetManageButtonView.setTextColor(inkFg);
        fleetManageButtonView.setBackground(ui.rounded(
                PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette), 12));

        for (int i = 0; i < capsules.size(); i++) {
            FleetCapsuleModel cap = capsules.get(i);
            LinearLayout pill = new LinearLayout(getContext());
            pill.setOrientation(HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
            int fill = cap.active()
                    ? PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette)
                    : PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
            int stroke = cap.active()
                    ? ((mintFg & 0x00ffffff) | 0x42000000)
                    : 0;
            pill.setBackground(ui.squircle(fill, stroke, 14));
            pill.setFocusable(true);

            int iconColor = cap.active() ? mintFg : inkFg;
            CategoryGlyphView glyph = new CategoryGlyphView(getContext(), cap.vehicleType(), iconColor);
            LayoutParams glyphLp = new LayoutParams(ui.dp(16), ui.dp(16));
            glyphLp.setMarginEnd(ui.dp(5));
            pill.addView(glyph, glyphLp);

            TextView label = new TextView(getContext());
            String suffix = cap.primarySuffixText();
            String badgeSuffix = cap.antiCrossoverBadge().isEmpty() ? "" : (" · " + cap.antiCrossoverBadge());
            label.setText(cap.displayName() + suffix + badgeSuffix);
            label.setSingleLine(true);
            label.setTextSize(12f * Math.min(1.08f, scale));
            label.setTypeface(Typeface.DEFAULT, cap.active() ? Typeface.BOLD : Typeface.NORMAL);
            label.setTextColor(iconColor);
            pill.addView(label, new LayoutParams(-2, -2));

            pill.setContentDescription(cap.categoryBadgeText() + "：" + cap.displayName()
                    + "，" + cap.metricSummary() + "，" + cap.lockSummary());
            pill.setOnClickListener(v -> onFleetCapsuleClicked.accept(cap));
            pill.setOnLongClickListener(v -> {
                onFleetCapsuleLongPressed.accept(cap);
                return true;
            });

            LayoutParams pillLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) pillLp.setMarginStart(ui.dp(6));
            fleetCapsuleRow.addView(pill, pillLp);
        }

        if (!fleetOverviewExpanded) {
            fleetOverviewListContainer.setVisibility(View.GONE);
            return;
        }
        fleetOverviewListContainer.setVisibility(View.VISIBLE);
        for (int i = 0; i < capsules.size(); i++) {
            FleetCapsuleModel cap = capsules.get(i);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
            int rowBg = cap.active()
                    ? PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette)
                    : (day ? 0x100e2538 : 0x22000000);
            row.setBackground(ui.rounded(rowBg, 11));

            int iconColor = cap.active() ? mintFg : inkFg;
            CategoryGlyphView glyph = new CategoryGlyphView(getContext(), cap.vehicleType(), iconColor);
            LayoutParams gLp = new LayoutParams(ui.dp(16), ui.dp(16));
            gLp.setMarginEnd(ui.dp(7));
            row.addView(glyph, gLp);

            TextView nameView = new TextView(getContext());
            String overviewBadge = cap.antiCrossoverBadge().isEmpty() ? "" : (" · " + cap.antiCrossoverBadge());
            nameView.setText(cap.displayName() + cap.primarySuffixText() + " · " + cap.categoryBadgeText() + overviewBadge);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            nameView.setTextSize(12f);
            nameView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            nameView.setTextColor(iconColor);
            row.addView(nameView, new LayoutParams(0, -2, 1f));

            TextView summaryView = new TextView(getContext());
            summaryView.setText(cap.metricSummary() + " · " + cap.lockSummary() + " · " + cap.updatedSummary());
            summaryView.setSingleLine(true);
            summaryView.setTextSize(11f);
            summaryView.setTextColor(mutedFg);
            row.addView(summaryView, new LayoutParams(-2, -2));

            row.setOnClickListener(v -> onFleetCapsuleClicked.accept(cap));
            row.setOnLongClickListener(v -> {
                onFleetCapsuleLongPressed.accept(cap);
                return true;
            });
            LayoutParams rLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) rLp.topMargin = ui.dp(5);
            fleetOverviewListContainer.addView(row, rLp);
        }
    }

    /**
     * Crisp vector glyph distinguishing four-wheel cars ({@link VehicleType#CAR}) from
     * two-wheel electric scooters/motorcycles ({@link VehicleType#TWO_WHEEL}).
     */
    static final class CategoryGlyphView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final VehicleType type;
        private final int color;

        CategoryGlyphView(Context context, VehicleType type, int color) {
            super(context);
            this.type = type == null ? VehicleType.CAR : type;
            this.color = color;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float stroke = Math.max(1.4f, Math.min(w, h) * 0.095f);
            paint.setStrokeWidth(stroke);
            paint.setColor(color);
            path.reset();
            if (type == VehicleType.TWO_WHEEL) {
                // Sleek electric scooter profile: front apron curve, flat floorboard, stepped seat & wheels
                paint.setStyle(Paint.Style.STROKE);
                float r = Math.min(w, h) * 0.17f;
                float cy = h * 0.75f;
                float lx = w * 0.23f;
                float rx = w * 0.77f;
                canvas.drawCircle(lx, cy, r, paint);
                canvas.drawCircle(rx, cy, r, paint);
                path.moveTo(w * 0.16f, h * 0.45f);
                path.lineTo(w * 0.44f, h * 0.45f);
                path.quadTo(w * 0.47f, h * 0.69f, w * 0.56f, h * 0.69f);
                path.lineTo(w * 0.66f, h * 0.69f);
                path.quadTo(w * 0.73f, h * 0.46f, w * 0.68f, h * 0.24f);
                canvas.drawPath(path, paint);
                canvas.drawLine(w * 0.58f, h * 0.24f, w * 0.75f, h * 0.24f, paint);
            } else {
                // Sleek fastback sedan/coupe side profile with open wheel-arch gaps (no eyeglass look)
                paint.setStyle(Paint.Style.STROKE);
                float r = Math.min(w, h) * 0.145f;
                float cy = h * 0.72f;
                float lx = w * 0.26f;
                float rx = w * 0.74f;
                canvas.drawCircle(lx, cy, r, paint);
                canvas.drawCircle(rx, cy, r, paint);
                path.moveTo(lx - r * 1.15f, h * 0.68f);
                path.lineTo(w * 0.08f, h * 0.68f);
                path.quadTo(w * 0.08f, h * 0.51f, w * 0.22f, h * 0.49f);
                path.cubicTo(w * 0.31f, h * 0.30f, w * 0.58f, h * 0.29f, w * 0.72f, h * 0.48f);
                path.quadTo(w * 0.91f, h * 0.50f, w * 0.92f, h * 0.68f);
                path.lineTo(rx + r * 1.15f, h * 0.68f);
                canvas.drawPath(path, paint);
                canvas.drawLine(lx + r * 1.15f, h * 0.68f, rx - r * 1.15f, h * 0.68f, paint);
            }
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

            if (bar.hasTrack()) {
                EnergyTrackView track = new EnergyTrackView(getContext(), bar.trackPercent(), bar.fuel(), day);
                LayoutParams trackLp = new LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(6));
                trackLp.topMargin = ui.dp(6);
                col.addView(track, trackLp);
            }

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
                View tileView = buildControlTileView(tile, scale, cols, interactionEnabled, palette, officialBmp);
                LayoutParams cellLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (colIndex > 0) cellLp.setMarginStart(ui.dp(8));
                row.addView(tileView, cellLp);
            }
            LayoutParams rowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            if (rowIndex > 0) rowLp.topMargin = ui.dp(8);
            tilesGridContainer.addView(row, rowLp);
        }
    }

    static float resolveTileTitleTextSizeSp(String label, int columns, float scale) {
        int codePoints = label == null ? 0 : label.codePointCount(0, label.length());
        if (columns >= 3) {
            if (codePoints >= 5) return 11.5f * Math.min(1.04f, scale);
            if (codePoints == 4) return 12.5f * Math.min(1.06f, scale);
        } else if (codePoints >= 7) {
            return 12.2f * Math.min(1.06f, scale);
        }
        return 13.5f * scale;
    }

    private View buildControlTileView(
            TileModel tile,
            float scale,
            int cols,
            boolean interactionEnabled,
            ThemeStyles.Palette palette,
            Bitmap officialIconBitmap) {
        boolean day = palette == ThemeStyles.DAY;
        boolean compactThreeCol = cols >= 3;
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setMinimumHeight(ui.dp(54));
        cell.setPadding(
                ui.dp(compactThreeCol ? 9 : 11),
                ui.dp(9),
                ui.dp(compactThreeCol ? 7 : 10),
                ui.dp(9));
        cell.setFocusable(true);

        int fillColor;
        int strokeColor;
        if (tile.active()) {
            fillColor = PhoneUiKit.surfaceColor(PhoneUiKit.PRIMARY_CONTROL, palette);
            strokeColor = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00ffffff) | 0x38000000;
        } else {
            fillColor = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
            strokeColor = 0;
        }
        android.graphics.drawable.Drawable bg = ui.squircle(fillColor, strokeColor, 16);
        android.graphics.drawable.Drawable mask = ui.squircle(Color.WHITE, 0, 16);
        int rippleColor = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00ffffff) | 0x2c000000;
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, mask));
        if (tile.ready() && interactionEnabled) {
            HandheldMotion.attachSpringPress(cell);
        }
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
            int side = ui.dp(compactThreeCol ? 21 : 24);
            iconLp = new LayoutParams(side, side);
        } else {
            int iconRes = tile.unlockedIcon()
                    ? R.drawable.ic_tile_unlocked
                    : QuickTiles.iconFor(tile.iconAction());
            icon.setImageResource(iconRes);
            int iconTint = tile.active()
                    ? PhoneUiKit.foreground(PhoneUiKit.MINT, palette)
                    : PhoneUiKit.foreground(tile.ready() ? PhoneUiKit.INK : PhoneUiKit.MUTED, palette);
            icon.setImageTintList(ColorStateList.valueOf(iconTint));
            int side = ui.dp(compactThreeCol ? 18 : 20);
            iconLp = new LayoutParams(side, side);
        }
        iconLp.setMarginEnd(ui.dp(compactThreeCol ? 6 : 9));
        cell.addView(icon, iconLp);

        LinearLayout textCol = ui.column();
        TextView title = new TextView(getContext());
        title.setText(tile.label());
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextSize(resolveTileTitleTextSizeSp(tile.label(), cols, scale));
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
        int surface = PhoneUiKit.surfaceColor(PhoneUiKit.PANEL, palette);
        int stroke = PhoneUiKit.panelStrokeColor(palette);
        view.setBackground(ui.squircle(surface, stroke, 23));
    }

    boolean isRefreshSpinning() {
        return refreshState == RefreshState.REFRESHING;
    }

    boolean isManualRefreshSupported() {
        return manualRefreshSupported;
    }

    void setOnRefreshStateChangedListener(Consumer<RefreshState> listener) {
        this.onRefreshStateChanged = listener == null ? state -> {} : listener;
    }

    boolean isInlineRefreshFeedbackSuppressed() {
        return suppressInlineRefreshFeedback;
    }

    void handoffRefreshFeedbackToPullIndicator() {
        if (!suppressInlineRefreshFeedback && refreshState != RefreshState.IDLE) {
            this.suppressInlineRefreshFeedback = true;
            syncRefreshCapsuleVisuals(activePalette);
        }
    }

    void beginRefreshCycle(RefreshBaseline baseline) {
        beginRefreshCycle(baseline, CockpitPullRefreshPolicy.TriggerSource.INLINE_CAPSULE);
    }

    void beginRefreshCycle(
            RefreshBaseline baseline, CockpitPullRefreshPolicy.TriggerSource triggerSource) {
        removeCallbacks(refreshWatchdogTask);
        removeCallbacks(refreshResetToIdleTask);
        this.activeRefreshBaseline = baseline;
        this.suppressInlineRefreshFeedback =
                triggerSource == CockpitPullRefreshPolicy.TriggerSource.PULL_GESTURE;
        this.refreshState = RefreshState.REFRESHING;
        syncRefreshCapsuleVisuals(activePalette);
        onRefreshStateChanged.accept(this.refreshState);
        postDelayed(refreshWatchdogTask, REFRESH_WATCHDOG_TIMEOUT_MS);
    }

    static boolean isCurrentRefresh(RefreshBaseline active, RefreshBaseline callback) {
        // Consecutive requests can have identical readings and revisions.
        return active != null && active == callback;
    }

    RefreshState completeRefreshCycle(
            GarageApp app, RefreshBaseline baseline, String callbackState,
            boolean officialFailureRollback, GalaxyWidgets.RefreshEvidence evidence) {
        if (!isCurrentRefresh(activeRefreshBaseline, baseline)) return RefreshState.IDLE;
        removeCallbacks(refreshWatchdogTask);
        removeCallbacks(refreshResetToIdleTask);
        this.activeRefreshBaseline = null;
        String scope = resolveVehicleScope(app);
        VehicleStatus currentReading = app == null ? VehicleStatus.EMPTY : app.currentVehicleReading();
        Map<CarAction, BrandAdapter.Control> controls = app == null ? lastRenderedControls : app.resolveLiveControlsSnapshot();
        long revision = resolvePrimaryWidgetRevision(app);
        boolean periodicRedrawNoise = app != null && app.brand != null && app.brand.hasPeriodicRedrawNoise();
        RefreshState next = evaluateRefreshCompletion(
                baseline, scope, currentReading, controls, revision,
                callbackState, officialFailureRollback, periodicRedrawNoise, evidence);
        applyTerminalRefreshState(next);
        return next;
    }

    private void maybeObservePassiveRefreshUpdate(GarageApp app) {
        if (refreshState != RefreshState.REFRESHING || activeRefreshBaseline == null || app == null) {
            return;
        }
        String scope = resolveVehicleScope(app);
        if (!Objects.equals(activeRefreshBaseline.vehicleScope(), scope)) {
            removeCallbacks(refreshWatchdogTask);
            removeCallbacks(refreshResetToIdleTask);
            activeRefreshBaseline = null;
            refreshState = RefreshState.IDLE;
            refreshGlyphView.setMode(RefreshGlyphMode.REFRESH_STATIC);
            onRefreshStateChanged.accept(this.refreshState);
            return;
        }
        GalaxyWidgets.Card primaryCard = app.widgets == null ? null : app.widgets.primary();
        if ((primaryCard != null && app.widgets.isRawHeaderLoading(primaryCard))
                || hasAnyLoadingControl(lastRenderedControls)) {
            return;
        }
        VehicleStatus currentReading = app.currentVehicleReading();
        long revision = resolvePrimaryWidgetRevision(app);
        RefreshState checked = evaluateRefreshCompletion(
                activeRefreshBaseline, scope, currentReading, lastRenderedControls, revision, "", false,
                app.brand.hasPeriodicRedrawNoise());
        if (checked == RefreshState.UPDATED) {
            removeCallbacks(refreshWatchdogTask);
            activeRefreshBaseline = null;
            applyTerminalRefreshState(RefreshState.UPDATED);
        }
    }

    private void onRefreshWatchdogExpired() {
        if (refreshState != RefreshState.REFRESHING) return;
        boolean suppressedByPull = suppressInlineRefreshFeedback;
        activeRefreshBaseline = null;
        applyTerminalRefreshState(RefreshState.UNCHANGED);
        if (!CockpitPullRefreshPolicy.shouldSuppressUnchangedToast(
                RefreshState.UNCHANGED, suppressedByPull, false)
                && getContext() != null) {
            android.widget.Toast.makeText(
                    getContext(), REFRESH_UNCHANGED_TIMEOUT_HINT, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void applyTerminalRefreshState(RefreshState terminal) {
        removeCallbacks(refreshResetToIdleTask);
        if (terminal == RefreshState.UPDATED) {
            this.refreshState = RefreshState.UPDATED;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            syncRefreshCapsuleVisuals(activePalette);
            onRefreshStateChanged.accept(this.refreshState);
            long holdMs = suppressInlineRefreshFeedback
                    ? CockpitPullRefreshPolicy.RESULT_HOLD_MS
                    : REFRESH_UPDATED_HOLD_MS;
            postDelayed(refreshResetToIdleTask, holdMs);
        } else if (terminal == RefreshState.PENDING_CONFIRM || terminal == RefreshState.SAME_TIME_PENDING
                || terminal == RefreshState.UNCHANGED || terminal == RefreshState.NO_REPLY) {
            this.refreshState = terminal;
            syncRefreshCapsuleVisuals(activePalette);
            onRefreshStateChanged.accept(this.refreshState);
            long holdMs = suppressInlineRefreshFeedback
                    ? CockpitPullRefreshPolicy.RESULT_HOLD_MS
                    : REFRESH_UNCHANGED_HOLD_MS;
            postDelayed(refreshResetToIdleTask, holdMs);
        } else {
            resetRefreshToIdle();
        }
    }

    private void resetRefreshToIdle() {
        removeCallbacks(refreshWatchdogTask);
        removeCallbacks(refreshResetToIdleTask);
        activeRefreshBaseline = null;
        suppressInlineRefreshFeedback = false;
        refreshState = RefreshState.IDLE;
        syncRefreshCapsuleVisuals(activePalette);
        onRefreshStateChanged.accept(this.refreshState);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(refreshWatchdogTask);
        removeCallbacks(refreshResetToIdleTask);
        refreshGlyphView.stopSpin();
        super.onDetachedFromWindow();
    }

    static String resolveVehicleScope(GarageApp app) {
        if (app == null || app.brand == null) return "";
        String vid = app.activeVehicleId();
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        return app.brand.id + "#" + (vid == null ? "" : vid) + "#" + (card == null ? -1 : card.id);
    }

    static long resolvePrimaryWidgetRevision(GarageApp app) {
        if (app == null || app.widgets == null) return -1L;
        GalaxyWidgets.Card card = app.widgets.primary();
        return card == null ? -1L : app.widgets.revision(card);
    }

    private static boolean resolveManualRefreshSupport(GarageApp app, Model model) {
        if (app == null) {
            return model == null || !model.readOnly();
        }
        if (app.brand == null || app.brand.readOnly()) return false;
        if (app.widgets == null) return true;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return true;
        boolean hasBtn = app.widgets.hasRefreshButton();
        boolean bypassNoRefresh = app.widgets.canBypassMissingRefreshButton();
        boolean isLynk = app.brand == BrandConfig.LYNKCO;
        boolean setupFallback = app.widgets.showsSetup(card) || app.widgets.showsUnavailable(card);
        boolean declaredRefreshWhileHeaderLoading = !app.brand.refreshViews.isEmpty()
                && app.widgets.isRawHeaderLoading(card);
        return canManualRefreshOfficialCard(
                app.brand, hasBtn, bypassNoRefresh, isLynk, setupFallback, declaredRefreshWhileHeaderLoading);
    }

    private void syncRefreshCapsuleVisuals(ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        String rawUpdated = lastRenderedModel == null ? "" : lastRenderedModel.updatedText();
        RefreshState displayedState = CockpitPullRefreshPolicy.resolveInlineCapsuleDisplayState(
                refreshState, suppressInlineRefreshFeedback);
        RefreshCapsuleSpec spec = formatRefreshCapsuleSpec(displayedState, rawUpdated, manualRefreshSupported);
        refreshCapsuleTextView.setText(spec.text());

        boolean hidePlaceholderDuringPull = CockpitPullRefreshPolicy.shouldHidePlaceholderInlineCapsuleDuringPull(
                refreshState, suppressInlineRefreshFeedback, spec.text());
        refreshCapsuleView.setVisibility(hidePlaceholderDuringPull ? View.INVISIBLE : View.VISIBLE);

        boolean hideGlyphDuringPull = CockpitPullRefreshPolicy.shouldHideInlineGlyphDuringPull(
                refreshState, suppressInlineRefreshFeedback);
        if (spec.glyphMode() == RefreshGlyphMode.NONE || hideGlyphDuringPull) {
            refreshGlyphView.setMode(RefreshGlyphMode.NONE);
            refreshGlyphView.setVisibility(View.GONE);
        } else {
            refreshGlyphView.setVisibility(View.VISIBLE);
            refreshGlyphView.setMode(spec.glyphMode());
        }

        boolean pullFlightQuiet = suppressInlineRefreshFeedback && refreshState == RefreshState.REFRESHING;
        float targetAlpha = pullFlightQuiet
                ? 0.56f
                : ((lastModelRefreshEnabled || refreshState == RefreshState.REFRESHING) ? 1f : 0.56f);
        refreshCapsuleView.setAlpha(targetAlpha);

        boolean transientActive = displayedState != RefreshState.IDLE;
        refreshCapsuleTextView.setTypeface(transientActive ? boldCapsuleTypeface : normalCapsuleTypeface);

        int bg;
        int stroke;
        int fg;
        if (displayedState == RefreshState.UPDATED) {
            fg = day ? 0xFF0F7B58 : 0xFF6FE7B8;
            bg = day ? 0x2215996E : 0x3322B07D;
            stroke = day ? 0x4D15996E : 0x595CE0B2;
        } else if (spec.accentHighlight()) {
            fg = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            bg = day ? 0x22256FF0 : 0x383B82F6;
            stroke = (fg & 0x00FFFFFF) | (day ? 0x55000000 : 0x66000000);
        } else if (spec.warningHighlight()) {
            fg = day ? 0xFF9C4A00 : 0xFFFFCC80;
            bg = day ? 0x20E67700 : 0x30F08C00;
            stroke = day ? 0x44E67700 : 0x4DF08C00;
        } else if (!manualRefreshSupported) {
            // Borderless low-key timestamp tag aligned with MIUIX zero-nested-border elevation
            fg = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            bg = day ? 0x080F2538 : 0x0EFFFFFF;
            stroke = 0;
        } else {
            // Borderless subtle timestamp tag (still tappable for one-hand / TalkBack refresh)
            fg = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            bg = day ? 0x0D0F2538 : 0x15FFFFFF;
            stroke = 0;
        }

        refreshCapsuleTextView.setTextColor(fg);
        refreshGlyphView.setTint(fg);
        GradientDrawable shape = ui.rounded(bg, 14);
        if (stroke != 0) {
            shape.setStroke(Math.max(1, ui.dp(1)), stroke);
        }
        GradientDrawable mask = ui.rounded(Color.WHITE, 14);
        int ripple = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00FFFFFF) | 0x22000000;
        refreshCapsuleView.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, mask));
        refreshCapsuleView.setContentDescription(manualRefreshSupported
                ? ("刷新车况，当前状态：" + spec.text())
                : ("自动同步车况：" + spec.text()));
        syncArmStripVisuals();
    }

    void setOnRevealOfficialCardClicked(Runnable callback) {
        this.onRevealOfficialCardClicked = callback == null ? () -> {} : callback;
    }

    private void handleArmStripClicked() {
        switch (activeArmStripAction) {
            case REQUEST_ARM -> this.onRequestArmClicked.run();
            case REFRESH_READING -> this.onRefreshClicked.run();
            case REVEAL_OFFICIAL_CARD -> this.onRevealOfficialCardClicked.run();
            case NONE -> {
                // No-op when hidden.
            }
        }
    }

    private void syncArmStripVisuals() {
        if (armHintStrip == null) return;
        ArmStripState state = resolveArmStripState(
                lastRenderedModel,
                lastRenderedControls,
                manualRefreshSupported,
                refreshState,
                lastDuplicateLockIconsDropped);
        this.activeArmStripAction = state.action();
        if (!state.visible()) {
            armHintStrip.setVisibility(View.GONE);
            return;
        }
        armHintStrip.setText(state.text());
        armHintStrip.setContentDescription(state.text());
        armHintStrip.setVisibility(View.VISIBLE);
    }

    private void styleStudioHexButton(StudioHexButtonView view, ThemeStyles.Palette palette) {
        boolean day = palette == ThemeStyles.DAY;
        int fg = day ? MiuixUiPrimitives.LIGHT_INK : 0xFFE6EEF8;
        int bg = day ? 0x180F2538 : 0x28FFFFFF;
        int stroke = day ? 0x260F2538 : 0x2EFFFFFF;
        view.setGlyphColor(fg);
        GradientDrawable shape = ui.rounded(bg, 16);
        shape.setStroke(Math.max(1, ui.dp(1)), stroke);
        GradientDrawable mask = ui.rounded(Color.WHITE, 16);
        int ripple = (PhoneUiKit.foreground(PhoneUiKit.MINT, palette) & 0x00FFFFFF) | 0x28000000;
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, mask));
    }

    private static final class RefreshGlyphView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF arcRect = new RectF();
        private RefreshGlyphMode mode = RefreshGlyphMode.REFRESH_STATIC;
        private int color = Color.WHITE;
        private float spinDegrees = 0f;
        private ValueAnimator spinAnimator;

        RefreshGlyphView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setTint(int nextColor) {
            if (this.color != nextColor) {
                this.color = nextColor;
                invalidate();
            }
        }

        void setMode(RefreshGlyphMode nextMode) {
            RefreshGlyphMode target = nextMode == null ? RefreshGlyphMode.REFRESH_STATIC : nextMode;
            if (this.mode == target) {
                if (target == RefreshGlyphMode.SPINNING && (spinAnimator == null || !spinAnimator.isRunning())) {
                    startSpin();
                }
                return;
            }
            this.mode = target;
            if (target == RefreshGlyphMode.SPINNING) {
                startSpin();
            } else {
                stopSpin();
            }
            invalidate();
        }

        private void startSpin() {
            if (spinAnimator != null && spinAnimator.isRunning()) return;
            spinAnimator = ValueAnimator.ofFloat(0f, 360f);
            spinAnimator.setDuration(820L);
            spinAnimator.setRepeatCount(ValueAnimator.INFINITE);
            spinAnimator.setInterpolator(new LinearInterpolator());
            spinAnimator.addUpdateListener(anim -> {
                spinDegrees = (Float) anim.getAnimatedValue();
                invalidate();
            });
            spinAnimator.start();
        }

        void stopSpin() {
            if (spinAnimator != null) {
                spinAnimator.cancel();
                spinAnimator = null;
            }
            spinDegrees = 0f;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f || mode == RefreshGlyphMode.NONE) return;
            float stroke = Math.max(1.6f, Math.min(w, h) * 0.145f);
            paint.setStrokeWidth(stroke);
            paint.setColor(color);
            path.reset();

            if (mode == RefreshGlyphMode.CHECKMARK) {
                path.moveTo(w * 0.18f, h * 0.53f);
                path.lineTo(w * 0.42f, h * 0.76f);
                path.lineTo(w * 0.84f, h * 0.26f);
                canvas.drawPath(path, paint);
                return;
            }

            int save = canvas.save();
            if (mode == RefreshGlyphMode.SPINNING) {
                canvas.rotate(spinDegrees, w * 0.5f, h * 0.5f);
            }
            float pad = stroke * 1.15f;
            arcRect.set(pad, pad, w - pad, h - pad);
            canvas.drawArc(arcRect, 35f, 285f, false, paint);
            // Crisp arrowhead at ~320 deg (top-right)
            float ax = w * 0.79f;
            float ay = h * 0.25f;
            path.moveTo(ax - w * 0.21f, ay - h * 0.02f);
            path.lineTo(ax + w * 0.03f, ay + h * 0.04f);
            path.lineTo(ax - w * 0.02f, ay - h * 0.20f);
            canvas.drawPath(path, paint);
            canvas.restoreToCount(save);
        }
    }

    private static final class StudioHexButtonView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path hexPath = new Path();
        private int glyphColor = Color.WHITE;

        StudioHexButtonView(Context context) {
            super(context);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setGlyphColor(int color) {
            if (this.glyphColor != color) {
                this.glyphColor = color;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.265f;
            float stroke = Math.max(1.5f, Math.min(w, h) * 0.056f);
            paint.setColor(glyphColor);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            hexPath.reset();
            for (int i = 0; i < 6; i++) {
                double rad = Math.toRadians(60.0 * i - 30.0);
                float px = cx + (float) (r * Math.cos(rad));
                float py = cy + (float) (r * Math.sin(rad));
                if (i == 0) hexPath.moveTo(px, py);
                else hexPath.lineTo(px, py);
            }
            hexPath.close();
            canvas.drawPath(hexPath, paint);
            canvas.drawCircle(cx, cy, r * 0.34f, paint);
        }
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
