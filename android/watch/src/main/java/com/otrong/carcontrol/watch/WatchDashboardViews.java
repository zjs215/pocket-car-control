package com.otrong.carcontrol.watch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ControlIconContrast;
import com.otrong.carcontrol.appearance.LauncherIcons;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds and renders all Watch UI surfaces (startup, dual-page mileage/controls, compact single-page,
 * secondary confirmation, settings, diagnostics, and transient toast overlay).
 */
final class WatchDashboardViews {
    static final int BG = Color.rgb(11, 18, 30);
    private static final int PANEL = Color.rgb(20, 31, 48);
    private static final int META = Color.rgb(21, 34, 54);
    private static final int ORB_UNASSIGNED = Color.rgb(18, 26, 38);
    private static final int INK = Color.rgb(246, 249, 255);
    private static final int SUB_INK = Color.rgb(200, 215, 235);
    private static final int MUTED = Color.rgb(142, 166, 197);
    private static final int MINT = Color.rgb(158, 233, 206);
    private static final int ELECTRIC = Color.rgb(111, 231, 165);
    private static final int FUEL = Color.rgb(116, 183, 255);

    interface Host {
        void onRetryVehicle();
        void onTriggerRefresh();
        void onRequestOpenPhone();
        void onSelectAction(String action, boolean fromLongPress);
        default void onSelectAction(String action) { onSelectAction(action, false); }
        boolean isInteractionBlocked();
        boolean canChargeAction(String action);
        void onLongPressShortTapHint();
        void onExecuteConfirmation();
        void onCancelConfirmation();
        void onOpenThemeEditor();
        void onHapticsChanged(boolean enabled);
        void onTwoPageChanged(boolean twoPage);
        void onSettingsOpenRequested();
        void onSettingsClosed();
        void onPhoneAddressSelected(String address);
        void onCrownHaptic(boolean pageSwitched);
        void onPullTextChanged();
        boolean canPullRefresh();
        void onNavigationStateChanged();
        List<BluetoothPhoneClient.PairedDevice> bondedDevices();
        String preferredPhoneAddress();
        void onNoBondedDevices();
        default String localTextScaleOverride() { return WatchProtocol.SCALE_AUTO; }
        default void onLocalTextScaleChanged(String scaleToken) {}
        default List<WatchProtocol.VehicleOption> availableVehicles() { return List.of(); }
        default String activeVehicleId() { return ""; }
        default boolean canSwitchVehicles() { return false; }
        default void onSwitchVehicleRequested(String targetVehicleId, String targetName) {}
        default void onCycleNextVehicleRequested() {}
        default void onOpenVehiclePickerRequested(int focusOffset) {}
        default void onVehiclePickerClosed() {}
        default void onStepVehiclePickerFocus(int stepDelta) {}
        default void onOpenSettingsFromPicker() { onSettingsOpenRequested(); }
        default void onWatchUpdateActionClicked() {}
        default WatchUpdateSession.Mode watchTransferMode() { return WatchUpdateSession.Mode.AUTO; }
        default void onTransferModeChosen(WatchUpdateSession.Mode mode) {}
        default WatchSelfUpdater.UiSnapshot watchUpdateSnapshot() { return null; }
    }

    record ScreenState(boolean visible, boolean vehiclePickerOpen, String pickerFocusId,
                       boolean settingsOpen, boolean vehicleReady, boolean vehicleReceived,
                       boolean vehicleWaitExpired, boolean linked, boolean canOpenPhoneSetup,
                       String brandName, String compatibilityNotice,
                       String connectionError, String confirmTitle, String confirmHint, String confirmAction,
                       String confirmIconAsset, ThemeConfig.Variant themeVariant) {
        ScreenState(boolean visible, boolean settingsOpen, boolean vehicleReady, boolean vehicleReceived,
                    boolean vehicleWaitExpired, boolean linked, boolean canOpenPhoneSetup,
                    String brandName, String compatibilityNotice,
                    String connectionError, String confirmTitle, String confirmHint, String confirmAction,
                    String confirmIconAsset, ThemeConfig.Variant themeVariant) {
            this(visible, false, "", settingsOpen, vehicleReady, vehicleReceived, vehicleWaitExpired, linked,
                    canOpenPhoneSetup, brandName, compatibilityNotice, connectionError, confirmTitle, confirmHint,
                    confirmAction, confirmIconAsset, themeVariant);
        }

        ScreenState(boolean visible, boolean settingsOpen, boolean vehicleReady, boolean vehicleReceived,
                    boolean vehicleWaitExpired, boolean linked, boolean canOpenPhoneSetup,
                    String brandName, String compatibilityNotice,
                    String connectionError, String confirmTitle, String confirmAction,
                    String confirmIconAsset, ThemeConfig.Variant themeVariant) {
            this(visible, false, "", settingsOpen, vehicleReady, vehicleReceived, vehicleWaitExpired, linked,
                    canOpenPhoneSetup, brandName, compatibilityNotice, connectionError, confirmTitle, "",
                    confirmAction, confirmIconAsset, themeVariant);
        }
    }

    record MetaState(String vehicleName, String updatedLabel, boolean linked, boolean syncing,
                     boolean phoneConfirmation, boolean controlPending, boolean nonStatusRequestPending,
                     String modeLabel, String motionLabel, String singleRangeSummary, boolean daylight) {}

    record GridState(String brand, String brandName, boolean externalBrand, boolean brandControls,
                     boolean linked, boolean canOpenPhoneSetup, boolean phoneConfirmation, boolean controlPending,
                     boolean lockUnlocked, String compatibilityNotice, List<String> mapped,
                     List<String> available, Map<String, String> controlDirections,
                     JSONObject lynkControlLabels, JSONObject controlStates, boolean longPressMode,
                     String controlNotice, JSONObject blockedControls) {
        String blockedReasonFor(String action) {
            return (blockedControls == null || action == null) ? "" : blockedControls.optString(action, "");
        }
    }

    record VehicleDisplayResult(boolean vehicleReady, String motionLabel, String updatedLabel,
                                String singleRangeSummary) {}

    private final Activity activity;
    private final ThemeStyles themeStyles;
    private final boolean roundScreen;
    private final boolean narrowScreen;
    private final int controlColumns;
    private final WatchProtocol.WatchScale uiScale;
    private final WatchAssetCache assetCache;
    private final Host host;

    private static final class HoldSession {
        final String action;
        final View tileRoot;
        final ClipDrawable cardFill;
        final ClipDrawable barFill;
        final View barTrack;
        final View hintView;
        final long startedAtUptimeMs;
        final float downRawX;
        final float downRawY;
        final boolean passthrough;
        boolean moved;
        boolean completed;
        boolean lockedSwipe;

        HoldSession(String action, View tileRoot, ClipDrawable cardFill, ClipDrawable barFill,
                    View barTrack, View hintView, long startedAtUptimeMs,
                    float downRawX, float downRawY, boolean passthrough) {
            this.action = action;
            this.tileRoot = tileRoot;
            this.cardFill = cardFill;
            this.barFill = barFill;
            this.barTrack = barTrack;
            this.hintView = hintView;
            this.startedAtUptimeMs = startedAtUptimeMs;
            this.downRawX = downRawX;
            this.downRawY = downRawY;
            this.passthrough = passthrough;
        }
    }

    private final Handler holdHandler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private HoldSession activeHold;
    private final Runnable holdTickTask = this::tickActiveHold;

    private boolean twoPageMode;
    private final boolean initialHaptics;
    private String currentMotionLabel = "状态未知";
    private float textScale = 1.0f;
    private boolean showTitle = true;
    private boolean showSettings = true;
    private boolean lastHasCarBitmap;
    private JSONObject lastDialConfig;
    private JSONObject lastVehicleJson;
    private boolean lastTwoWheel;
    private WatchCircularRingSpec.CachedPercentages lastRingPercentages;
    private WatchCircularRingSpec.Spec outerRingSpec = WatchCircularRingSpec.Spec.DISABLED;
    private GridState lastGridState;

    private FrameLayout watchRoot;
    private Drawable classicRootBackground;
    private FrameLayout homeShell;
    private ImageView themeBackdrop;
    private View mileagePage;
    private Drawable classicMileageBackground;
    private VerticalPagerView homePager;
    private LinearLayout pagerDots;
    private View pagerDot0;
    private View pagerDot1;
    private LinearLayout singlePage;
    private TextView singleRefreshView;
    private TextView singleVehicleNameView;
    private TextView singleRangeView;
    private ImageView singleCarView;
    private FrameLayout singleControlsArea;
    private TextView singleEmptyView;
    private LinearLayout singleGridContainer;

    private LinearLayout startupScreen;
    private TextView startupMessage;
    private TextView startupSubtitle;
    private TextView parkingDetails;
    private ParkingDisplay parking;
    private String parkingSummary = "";
    private boolean startupShowsParking;
    private ImageView startupLogo;
    private TextView startupOpenPhone;
    private LinearLayout startupActionRow;
    private TextView startupRetry;
    private TextView startupGuide;
    private TextView startupSettings;

    private ScrollView vehiclePickerScroll;
    private LinearLayout vehiclePickerList;
    private float pickerCrownAccum;
    private long lastPickerCrownEventAtMs;

    private ScrollView settingsScroll;
    private LinearLayout updateBox;
    private TextView updateTitleView;
    private TextView updateSubtitleView;
    private ProgressBar updateProgressBar;
    private TextView updateActionBtn;
    private TextView transferModeBtn;
    private TextView themeSetting;
    private Switch hapticsSwitch;
    private Switch twoPageSwitch;
    private TextView phoneTargetView;
    private LinearLayout vehicleSwitchBox;
    private TextView vehicleSwitchSummaryView;
    private LinearLayout diagnosticsBox;

    private LinearLayout confirmScreen;
    private ImageView confirmIconView;
    private TextView confirmTitleView;
    private TextView confirmHintView;

    private FrameLayout toastBox;
    private TextView toastView;

    private LinearLayout mileageHeroGroup;
    private TextView vehicleNameView;
    private TextView totalHeroGhostView;
    private TextView totalHeroView;
    private TextView totalHeroUnitView;
    private View electricSummary;
    private View fuelSummary;
    private TextView electricText;
    private TextView fuelText;
    private View electricFill;
    private View fuelFill;
    private View energySummaryRow;
    private View connectionDot;
    private TextView connectionLabel;
    private View vehicleMotionGroup;
    private View vehicleMotionDot;
    private TextView vehicleMotionView;
    private ImageView carImageView;
    private LinearLayout orbitalDockRow;
    private ImageView nextPageChevronView;
    private WatchCircularRingView circularRingView;
    private WatchSquareDialSpec.Spec squareDialSpec = WatchSquareDialSpec.Spec.DISABLED;
    private WatchSquareFrameView squareFrameView;
    private LinearLayout squareHudDockRow;
    private LinearLayout controlsPageView;
    private TextView controlsRefreshView;
    private TextView controlsSettingsLabel;
    private TextView singleSettingsLabel;
    private TextView scaleSettingView;
    private TextView emptyView;
    private LinearLayout gridContainer;
    private View controlsSettingsPill;
    private View singleSettingsPill;

    WatchDashboardViews(Activity activity, ThemeStyles themeStyles, boolean roundScreen, boolean narrowScreen,
                        int controlColumns, WatchProtocol.WatchScale uiScale, boolean initialHaptics,
                        boolean initialTwoPageMode, WatchAssetCache assetCache, Host host) {
        this.activity = activity;
        this.themeStyles = themeStyles;
        this.roundScreen = roundScreen;
        this.narrowScreen = narrowScreen;
        this.controlColumns = controlColumns;
        this.uiScale = uiScale;
        this.initialHaptics = initialHaptics;
        this.twoPageMode = initialTwoPageMode;
        this.assetCache = assetCache;
        this.host = host;
        this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
    }

    void cancelActiveHold() {
        holdHandler.removeCallbacks(holdTickTask);
        HoldSession current = activeHold;
        activeHold = null;
        if (current != null) {
            current.tileRoot.setPressed(false);
            resetHoldVisual(current);
        }
    }

    private void resetHoldVisual(HoldSession session) {
        if (session == null) return;
        session.cardFill.setLevel(0);
        session.barFill.setLevel(0);
        session.barTrack.setVisibility(View.GONE);
        if (session.hintView != null) {
            session.hintView.setVisibility(View.VISIBLE);
        }
    }

    private void tickActiveHold() {
        HoldSession current = activeHold;
        if (current == null || current.passthrough || current.moved || current.completed) return;
        long elapsed = SystemClock.uptimeMillis() - current.startedAtUptimeMs;
        if (elapsed < WatchProtocol.HOLD_DURATION_MS) {
            int level = WatchProtocol.holdProgressLevel(elapsed);
            if (WatchProtocol.holdProgressPercent(level) >= WatchProtocol.GESTURE_HOLD_LOCK_PROGRESS) {
                current.lockedSwipe = true;
            }
            current.cardFill.setLevel(level);
            current.barFill.setLevel(level);
            holdHandler.postDelayed(holdTickTask, WatchProtocol.HOLD_TICK_MS);
            return;
        }
        current.completed = true;
        current.tileRoot.setPressed(false);
        resetHoldVisual(current);
        activeHold = null;
        host.onSelectAction(current.action, true);
    }

    int activeHoldProgressPercent() {
        HoldSession current = activeHold;
        if (current == null || current.passthrough || current.completed) return 0;
        if (current.lockedSwipe) return WatchProtocol.GESTURE_HOLD_LOCK_PROGRESS;
        if (current.moved) return 0;
        return WatchProtocol.holdProgressPercent(current.cardFill.getLevel());
    }

    int rootWidth() {
        return watchRoot != null && watchRoot.getWidth() > 0
                ? watchRoot.getWidth()
                : activity.getResources().getDisplayMetrics().widthPixels;
    }

    int rootHeight() {
        return watchRoot != null && watchRoot.getHeight() > 0
                ? watchRoot.getHeight()
                : activity.getResources().getDisplayMetrics().heightPixels;
    }

    ImageView themeBackdrop() {
        return themeBackdrop;
    }

    int scalePx(int value) {
        return r(value);
    }

    boolean useTwoPageShell() {
        return (!roundScreen && controlColumns == 1) || twoPageMode;
    }

    int currentPage() {
        return homePager != null ? homePager.currentPage() : 0;
    }

    void setCurrentPage(int page, boolean smooth) {
        if (homePager != null) homePager.setCurrentPage(page, smooth);
    }

    boolean isHomeShellVisible() {
        return homeShell != null && homeShell.getVisibility() == View.VISIBLE;
    }

    boolean handleCrownMotion(MotionEvent event) {
        if (vehiclePickerScroll != null && vehiclePickerScroll.getVisibility() == View.VISIBLE) {
            return handleOverlayRotaryScroll(vehiclePickerScroll, event, true);
        }
        if (settingsScroll != null && settingsScroll.getVisibility() == View.VISIBLE) {
            return handleOverlayRotaryScroll(settingsScroll, event, false);
        }
        return useTwoPageShell() && isHomeShellVisible() && homePager != null && homePager.handleCrownMotion(event);
    }

    private boolean handleOverlayRotaryScroll(ScrollView scrollTarget, MotionEvent event, boolean stepPickerFocus) {
        if (event == null || event.getAction() != MotionEvent.ACTION_SCROLL) return false;
        if (!event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                && !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            return false;
        }
        float axis = event.getAxisValue(MotionEvent.AXIS_SCROLL);
        if (axis == 0f) axis = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (axis == 0f) return false;
        if (stepPickerFocus && host.availableVehicles().size() >= 2) {
            long now = SystemClock.uptimeMillis();
            if (now - lastPickerCrownEventAtMs > 320L) {
                pickerCrownAccum = 0f;
            }
            lastPickerCrownEventAtMs = now;
            pickerCrownAccum += -axis;
            if (Math.abs(pickerCrownAccum) >= 0.75f) {
                int step = pickerCrownAccum > 0f ? 1 : -1;
                pickerCrownAccum = 0f;
                host.onCrownHaptic(false);
                host.onStepVehiclePickerFocus(step);
                return true;
            }
        }
        float factor = ViewConfiguration.get(activity).getScaledVerticalScrollFactor();
        if (factor <= 0f) factor = 48f * activity.getResources().getDisplayMetrics().density;
        int deltaY = Math.round(-axis * factor);
        if (deltaY != 0) {
            scrollTarget.smoothScrollBy(0, deltaY);
        }
        return true;
    }

    void clearStartupAnimation() {
        if (startupLogo != null) startupLogo.clearAnimation();
    }

    boolean isTouchOnSettingsSwitch(MotionEvent event) {
        return isTouchOnView(hapticsSwitch, event) || isTouchOnView(twoPageSwitch, event);
    }

    private static boolean isTouchOnView(View view, MotionEvent event) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        float x = event.getRawX();
        float y = event.getRawY();
        return x >= loc[0] && x <= loc[0] + view.getWidth()
                && y >= loc[1] && y <= loc[1] + view.getHeight();
    }

    void applyDial(JSONObject dial) {
        lastDialConfig = dial;
        float nextScale = WatchProtocol.resolveEffectiveTextScale(dial, host.localTextScaleOverride());
        boolean nextTitle = WatchProtocol.dialShowsTitle(dial);
        boolean nextSettings = WatchProtocol.dialShowsSettings(dial);
        boolean scaleChanged = Math.abs(nextScale - textScale) > 0.001f;
        textScale = nextScale;
        showTitle = nextTitle;
        showSettings = nextSettings;
        updateScaleSettingLabel();
        if (controlsSettingsPill != null) {
            controlsSettingsPill.setVisibility(showSettings ? View.VISIBLE : View.GONE);
        }
        if (singleSettingsPill != null) {
            singleSettingsPill.setVisibility(showSettings ? View.VISIBLE : View.GONE);
        }
        if (vehicleNameView != null) {
            vehicleNameView.setVisibility(showTitle ? View.VISIBLE : View.GONE);
            if (scaleChanged) applyTextSize(vehicleNameView, lastHasCarBitmap ? 20 : 22, lastHasCarBitmap ? 14 : 16);
        }
        if (singleVehicleNameView != null) {
            boolean showSingleTitle = showTitle && (!lastHasCarBitmap || host.canSwitchVehicles());
            singleVehicleNameView.setVisibility(showSingleTitle ? View.VISIBLE : View.GONE);
            if (scaleChanged) applyTextSize(singleVehicleNameView, lastHasCarBitmap ? 15 : 17, lastHasCarBitmap ? 13 : 15);
        }
        if (scaleChanged) {
            if (totalHeroView != null) applyTextSize(totalHeroView, lastHasCarBitmap ? 46 : 58, lastHasCarBitmap ? 40 : 50);
            if (totalHeroUnitView != null) applyTextSize(totalHeroUnitView, 17, 17);
            if (totalHeroGhostView != null) applyTextSize(totalHeroGhostView, 17, 17);
            if (electricText != null) applyTextSize(electricText, 17, narrowScreen ? 12 : 15);
            if (fuelText != null) applyTextSize(fuelText, 17, narrowScreen ? 12 : 15);
            if (connectionLabel != null) applyTextSize(connectionLabel, 16, 15);
            if (vehicleMotionView != null) applyTextSize(vehicleMotionView, 16, 15);
            if (controlsRefreshView != null) applyTextSize(controlsRefreshView, 15, 12);
            if (controlsSettingsLabel != null) applyTextSize(controlsSettingsLabel, 16, 12);
            if (emptyView != null) applyTextSize(emptyView, 15, 13);
            if (singleRefreshView != null) applyTextSize(singleRefreshView, 15, 13);
            if (singleRangeView != null) applyTextSize(singleRangeView, lastHasCarBitmap ? 13 : 16, lastHasCarBitmap ? 12 : 14);
            if (singleSettingsLabel != null) applyTextSize(singleSettingsLabel, 15, 12);
            if (singleEmptyView != null) applyTextSize(singleEmptyView, 14, 12);
            if (lastGridState != null) {
                renderGrid(lastGridState);
            }
        }
        refreshCircularOuterRingAndLayout();
        refreshSquareDialAndLayout();
    }

    void showCarBitmap(Bitmap bitmap) {
        boolean hasCar = bitmap != null;
        lastHasCarBitmap = hasCar;
        if (carImageView != null) {
            carImageView.setImageBitmap(bitmap);
            carImageView.setVisibility(hasCar ? View.VISIBLE : View.GONE);
        }
        if (mileageHeroGroup != null) {
            LinearLayout.LayoutParams heroParams = (LinearLayout.LayoutParams) mileageHeroGroup.getLayoutParams();
            heroParams.height = hasCar ? LinearLayout.LayoutParams.WRAP_CONTENT : 0;
            heroParams.weight = hasCar ? 0f : 1f;
            mileageHeroGroup.setGravity(hasCar ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER);
            mileageHeroGroup.setLayoutParams(heroParams);
        }
        if (vehicleNameView != null) {
            applyTextSize(vehicleNameView, hasCar ? 20 : 22, hasCar ? 14 : 16);
        }
        if (totalHeroView != null) {
            applyTextSize(totalHeroView, hasCar ? 46 : 58, hasCar ? 40 : 50);
        }
        if (energySummaryRow != null) {
            LinearLayout.LayoutParams energyParams = (LinearLayout.LayoutParams) energySummaryRow.getLayoutParams();
            energyParams.topMargin = r(hasCar ? 4 : 10);
            energySummaryRow.setLayoutParams(energyParams);
        }
        if (singleCarView != null) {
            singleCarView.setImageBitmap(bitmap);
            singleCarView.setVisibility(hasCar ? View.VISIBLE : View.GONE);
        }
        if (vehicleNameView != null) {
            vehicleNameView.setVisibility(showTitle ? View.VISIBLE : View.GONE);
        }
        if (singleVehicleNameView != null) {
            boolean showSingleTitle = showTitle && (!hasCar || host.canSwitchVehicles());
            singleVehicleNameView.setVisibility(showSingleTitle ? View.VISIBLE : View.GONE);
            applyTextSize(singleVehicleNameView, hasCar ? 15 : 17, hasCar ? 13 : 15);
        }
        if (singleRangeView != null) {
            applyTextSize(singleRangeView, hasCar ? 13 : 16, hasCar ? 12 : 14);
            singleRangeView.setTypeface(Typeface.DEFAULT, hasCar ? Typeface.NORMAL : Typeface.BOLD);
        }
        if (singleControlsArea != null) {
            LinearLayout.LayoutParams areaParams = (LinearLayout.LayoutParams) singleControlsArea.getLayoutParams();
            areaParams.height = hasCar ? LinearLayout.LayoutParams.WRAP_CONTENT : 0;
            areaParams.weight = hasCar ? 0f : 1f;
            singleControlsArea.setLayoutParams(areaParams);
        }
    }

    void showSyncedConfirmIcon(Bitmap bitmap) {
        if (confirmIconView == null || bitmap == null) return;
        confirmIconView.setTag(WatchIconContrast.inspect(bitmap));
        confirmIconView.setImageBitmap(bitmap);
        applyIconColorFilter(confirmIconView, themeStyles.isDay() ? ThemeStyles.DAY : ThemeStyles.NIGHT);
    }

    void showToastView(String message) {
        toastView.setText(message);
        toastBox.setVisibility(View.VISIBLE);
    }

    void hideToastView() {
        toastBox.setVisibility(View.GONE);
    }

    void applyThemeBackdrop(ThemeStyles.Palette palette, boolean hasArtwork, String summary) {
        if (palette == null) watchRoot.setBackground(classicRootBackground);
        else watchRoot.setBackgroundColor(palette.background());
        mileagePage.setBackground(hasArtwork ? null : classicMileageBackground);
        if (singlePage != null && roundScreen) {
            singlePage.setBackground(hasArtwork ? null : classicMileageBackground);
        }
        themeSetting.setText(summary);
    }

    void setTwoPageMode(boolean enabled) {
        this.twoPageMode = enabled;
        applyShellMode();
    }

    void applyShellMode() {
        boolean twoPage = useTwoPageShell();
        if (homePager != null) homePager.setVisibility(twoPage ? View.VISIBLE : View.GONE);
        if (pagerDots != null) pagerDots.setVisibility(twoPage ? View.VISIBLE : View.GONE);
        if (singlePage != null) singlePage.setVisibility(twoPage ? View.GONE : View.VISIBLE);
        updateCircularRingVisibility();
        updateSquareFrameVisibility();
        host.onNavigationStateChanged();
    }

    VehicleDisplayResult applyVehicle(JSONObject vehicle, boolean cached, boolean optionalStatusBrand) {
        return applyVehicle(vehicle, cached, optionalStatusBrand, null);
    }

    VehicleDisplayResult applyVehicle(JSONObject vehicle, boolean cached, boolean optionalStatusBrand, JSONObject dial) {
        return applyVehicle(vehicle, cached, optionalStatusBrand, dial, false);
    }

    VehicleDisplayResult applyVehicle(JSONObject vehicle, boolean cached, boolean optionalStatusBrand, JSONObject dial, boolean twoWheel) {
        this.lastVehicleJson = vehicle;
        this.lastTwoWheel = twoWheel;
        WatchCircularRingSpec.RingStyle deriveStyle = dial == null
                ? WatchCircularRingSpec.RingStyle.NONE
                : (roundScreen
                        ? WatchCircularRingSpec.RingStyle.fromId(dial.optString("ring", "none"))
                        : ("dual_rail".equalsIgnoreCase(dial.optString("sqStyle", "none"))
                                ? WatchCircularRingSpec.RingStyle.DUAL_SPLIT
                                : WatchCircularRingSpec.RingStyle.ARC_270));
        WatchCircularRingSpec.CachedPercentages freshPct = WatchCircularRingSpec.deriveFromVehicleJson(
                dial,
                deriveStyle,
                vehicle,
                twoWheel);
        if (freshPct != null) {
            this.lastRingPercentages = freshPct;
        }
        applyDial(dial);
        boolean ready = WatchProtocol.hasVehicleData(vehicle);
        String hero = WatchProtocol.heroDisplay(vehicle, dial);
        if (roundScreen) {
            String unit = WatchProtocol.heroUnit(hero);
            totalHeroView.setText(WatchProtocol.heroNumber(hero));
            if (unit.isEmpty()) {
                totalHeroGhostView.setVisibility(View.GONE);
                totalHeroUnitView.setVisibility(View.GONE);
            } else {
                totalHeroGhostView.setText(unit);
                totalHeroUnitView.setText(unit);
                totalHeroGhostView.setVisibility(View.INVISIBLE);
                totalHeroUnitView.setVisibility(View.VISIBLE);
            }
        } else {
            totalHeroView.setText(hero);
            totalHeroGhostView.setVisibility(View.GONE);
            totalHeroUnitView.setVisibility(View.GONE);
        }
        WatchProtocol.EnergyBreakdown energy = WatchProtocol.energyBreakdown(vehicle, dial, twoWheel);
        boolean breakdownVisible = energy.showsBreakdown();
        electricSummary.setVisibility(breakdownVisible && energy.showElectric() ? View.VISIBLE : View.GONE);
        fuelSummary.setVisibility(breakdownVisible && energy.showFuel() ? View.VISIBLE : View.GONE);
        energySummaryRow.setVisibility(breakdownVisible ? View.VISIBLE : View.GONE);
        electricText.setText(energy.electric());
        electricText.setContentDescription("纯电续航 " + energy.electric());
        fuelText.setText(energy.fuel());
        fuelText.setContentDescription("燃油续航 " + energy.fuel());
        updateBar(electricFill, WatchProtocol.resolveElectricBarPercent(vehicle, dial, twoWheel));
        updateBar(fuelFill, WatchProtocol.resolveFuelBarPercent(vehicle, twoWheel));
        String motion = vehicle == null ? "" : vehicle.optString("motion").trim();
        boolean hideBenignMotion = WatchProtocol.dialMinimalMeta(dial) && !WatchProtocol.isAlertMotion(motion);
        String nextMotion = hideBenignMotion || (optionalStatusBrand && blankMotion(motion))
                ? ""
                : (motion.isEmpty() ? "状态未知" : motion);
        currentMotionLabel = nextMotion;
        String updated = vehicle == null ? "" : vehicle.optString("updatedLabel");
        String nextUpdated = updated.isEmpty() ? "等待车况" : (cached ? "上次 " : "") + updated;
        String singleRange = WatchProtocol.singleScreenRangeSummary(vehicle, dial, twoWheel);
        return new VehicleDisplayResult(ready, nextMotion, nextUpdated, singleRange);
    }

    private static boolean blankMotion(String motion) {
        return motion.isEmpty() || "状态未知".equals(motion) || "未知".equals(motion)
                || "等待车况".equals(motion) || "--".equals(motion) || "—".equals(motion);
    }

    private static void updateBar(View fill, int percent) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) fill.getLayoutParams();
        params.weight = Math.max(0, percent);
        fill.setLayoutParams(params);
        fill.setVisibility(percent > 0 ? View.VISIBLE : View.INVISIBLE);
    }

    void renderScreens(String brand, ScreenState state, List<ConnectionEventLog.Entry> recentEvents,
                       Runnable clearToast) {
        boolean showConfirm = !state.confirmTitle().isEmpty();
        boolean showPicker = !showConfirm && state.vehiclePickerOpen() && host.canSwitchVehicles();
        confirmScreen.setVisibility(showConfirm ? View.VISIBLE : View.GONE);
        if (vehiclePickerScroll != null) {
            vehiclePickerScroll.setVisibility(showPicker ? View.VISIBLE : View.GONE);
        }
        settingsScroll.setVisibility(!showConfirm && !showPicker && state.settingsOpen() ? View.VISIBLE : View.GONE);
        boolean showHome = !showConfirm && !showPicker && !state.settingsOpen();
        boolean showStartup = showHome && !state.vehicleReady();
        homeShell.setVisibility(showHome && state.vehicleReady() ? View.VISIBLE : View.GONE);
        startupScreen.setVisibility(showStartup ? View.VISIBLE : View.GONE);
        boolean branding = showStartup && !state.vehicleReceived() && !state.vehicleWaitExpired()
                && state.compatibilityNotice().isEmpty();
        startupLogo.setVisibility(branding ? View.VISIBLE : View.GONE);
        if (branding && state.visible() && startupLogo.getAnimation() == null) {
            AlphaAnimation pulse = new AlphaAnimation(1f, 0.55f);
            pulse.setDuration(900);
            pulse.setRepeatMode(Animation.REVERSE);
            pulse.setRepeatCount(Animation.INFINITE);
            startupLogo.startAnimation(pulse);
        } else if (!branding || !state.visible()) {
            startupLogo.clearAnimation();
        }
        if (showStartup) {
            boolean unavailable = state.vehicleReceived() || state.vehicleWaitExpired();
            boolean hasCompatNotice = !state.compatibilityNotice().isEmpty();
            String brandLabel = state.brandName() == null || state.brandName().isEmpty() ? "车辆" : state.brandName();
            startupMessage.setText(hasCompatNotice ? state.compatibilityNotice()
                    : !unavailable ? "腕上车控"
                    : state.linked() ? "手机已连接 · 待绑车"
                    : !state.connectionError().isEmpty() ? state.connectionError() : "未连上手机端");
            startupShowsParking = parking != null && !hasCompatNotice;
            if (startupShowsParking) {
                startupSubtitle.setText("停车 " + parkingSummary);
                startupSubtitle.setVisibility(View.VISIBLE);
            } else if (unavailable && !hasCompatNotice) {
                startupSubtitle.setText(state.linked()
                        ? ("请在手机「口袋车控」添加" + brandLabel + "组件")
                        : "在手机打开「口袋车控」绑定车辆后即可抬腕控车");
                startupSubtitle.setVisibility(View.VISIBLE);
            } else {
                startupSubtitle.setVisibility(View.GONE);
            }
            startupOpenPhone.setVisibility(unavailable && !hasCompatNotice && state.canOpenPhoneSetup()
                    ? View.VISIBLE : View.GONE);
            startupActionRow.setVisibility(unavailable || hasCompatNotice ? View.VISIBLE : View.GONE);
            startupRetry.setVisibility(unavailable && !hasCompatNotice ? View.VISIBLE : View.GONE);
            startupGuide.setVisibility(unavailable && !hasCompatNotice && !state.linked() ? View.VISIBLE : View.GONE);
            startupSettings.setVisibility(unavailable || hasCompatNotice ? View.VISIBLE : View.GONE);
        }
        if (showConfirm) {
            confirmTitleView.setText(state.confirmTitle());
            String confirmHint = state.confirmHint() == null ? "" : state.confirmHint();
            confirmHintView.setText(confirmHint);
            confirmHintView.setVisibility(confirmHint.isEmpty() ? View.GONE : View.VISIBLE);
            Bitmap syncedConfirm = assetCache.controlIconBitmap(brand, state.confirmAction());
            if (syncedConfirm != null) {
                showSyncedConfirmIcon(syncedConfirm);
            } else {
                confirmIconView.setTag(Boolean.FALSE);
                if (state.themeVariant() == ThemeConfig.Variant.DAY) {
                    confirmIconView.setColorFilter(ThemeStyles.DAY.ink());
                } else {
                    confirmIconView.clearColorFilter();
                }
                confirmIconView.setImageBitmap(assetCache.assetBitmap(state.confirmIconAsset()));
            }
            clearToast.run();
        } else if (showPicker) {
            renderVehiclePicker(host.activeVehicleId(), state.pickerFocusId());
            if (vehiclePickerScroll != null) vehiclePickerScroll.requestFocus();
        } else if (state.settingsOpen()) {
            renderWatchUpdateCard();
            renderDiagnostics(recentEvents);
            updateScaleSettingLabel();
            updatePhoneTargetLabel();
            settingsScroll.requestFocus();
        } else if (!showStartup) {
            if (useTwoPageShell()) homePager.requestFocus();
            else if (singlePage != null) singlePage.requestFocus();
        }
        host.onNavigationStateChanged();
    }

    void setParking(ParkingDisplay value, long now) {
        parking = value;
        parkingSummary = value == null ? "" : value.summary(now);
        if (startupShowsParking) startupSubtitle.setText(value == null ? "" : "停车 " + parkingSummary);
        parkingDetails.setText(value == null ? "" : value.detail(now));
        parkingDetails.setVisibility(value == null ? View.GONE : View.VISIBLE);
    }

    void renderMeta(MetaState state) {
        currentMotionLabel = state.motionLabel();
        boolean switchable = host.canSwitchVehicles();
        String titleDisplay = WatchProtocol.formatDisplayTitle(state.vehicleName(), switchable);
        vehicleNameView.setText(titleDisplay);
        vehicleNameView.setClickable(switchable);
        vehicleNameView.setLongClickable(switchable);
        if (singleVehicleNameView != null) {
            singleVehicleNameView.setText(titleDisplay);
            singleVehicleNameView.setClickable(switchable);
            singleVehicleNameView.setLongClickable(switchable);
            boolean showSingleTitle = showTitle && (!lastHasCarBitmap || switchable);
            singleVehicleNameView.setVisibility(showSingleTitle ? View.VISIBLE : View.GONE);
        }
        if (vehicleSwitchBox != null && vehicleSwitchSummaryView != null) {
            List<WatchProtocol.VehicleOption> opts = host.availableVehicles();
            vehicleSwitchBox.setVisibility(switchable ? View.VISIBLE : View.GONE);
            if (switchable) {
                vehicleSwitchSummaryView.setText("当前：" + state.vehicleName() + "（共 " + opts.size() + " 辆）");
            }
        }
        boolean offlineSpot = parking != null && !state.linked();
        String readingTime = offlineSpot ? "P " + parkingSummary : state.updatedLabel();
        if (!offlineSpot && !state.linked() && !readingTime.equals("等待车况") && !readingTime.startsWith("上次 ")) {
            readingTime = "上次 " + readingTime;
        }
        String refreshText = state.syncing() ? "同步中…" : state.phoneConfirmation() ? "请在手机确认"
                : state.controlPending() ? "同步中…"
                : state.nonStatusRequestPending() ? "请稍候…"
                : readingTime;
        String displayMotion = WatchProtocol.compactChargingMotion(state.motionLabel());
        boolean longMotion = displayMotion.codePointCount(0, displayMotion.length()) > 6;
        connectionLabel.setText(state.modeLabel());
        applyTextSize(connectionLabel, longMotion ? 14 : 16, longMotion ? 13 : 15);
        vehicleMotionView.setText(displayMotion);
        vehicleMotionView.setSingleLine(!longMotion);
        vehicleMotionView.setMaxLines(longMotion ? 2 : 1);
        applyTextSize(vehicleMotionView, longMotion ? 13 : 16, longMotion ? 12 : 15);
        vehicleMotionGroup.setVisibility(displayMotion.isEmpty() ? View.GONE : View.VISIBLE);
        updateMotionDot(vehicleMotionDot, state.daylight());
        String pullText = homePager.pullRefreshText();
        controlsRefreshView.setText(pullText.isEmpty() ? refreshText : pullText);
        if (singleRefreshView != null) {
            singleRefreshView.setText(state.linked() || offlineSpot ? refreshText : state.modeLabel() + " · " + refreshText);
        }
        if (singleRangeView != null) {
            singleRangeView.setText(state.singleRangeSummary());
            singleRangeView.setVisibility(state.singleRangeSummary().isEmpty() ? View.GONE : View.VISIBLE);
        }
        boolean online = "已连接".equals(state.modeLabel()) || "演示".equals(state.modeLabel());
        GradientDrawable dotBg = (GradientDrawable) connectionDot.getBackground();
        dotBg.setColor(online ? MINT : Color.rgb(120, 134, 140));
    }

    void renderGrid(GridState state) {
        lastGridState = state;
        cancelActiveHold();
        if (gridContainer != null) renderControlRows(gridContainer, emptyView, false, state);
        if (singleGridContainer != null) renderControlRows(singleGridContainer, singleEmptyView, true, state);
        renderOrbitalDockRow(state);
        renderSquareHudDockRow(state);
    }

    private void renderControlRows(LinearLayout targetGrid, TextView targetEmpty,
                                   boolean compactSingleScreen, GridState state) {
        targetGrid.removeAllViews();
        if (!state.compatibilityNotice().isEmpty()) {
            targetEmpty.setText(state.compatibilityNotice());
            targetEmpty.setVisibility(View.VISIBLE);
            return;
        }
        List<String> mapped = state.mapped();
        if (mapped.isEmpty()) {
            boolean readOnly = state.externalBrand() && !state.brandControls();
            String notice = state.controlNotice() == null ? "" : state.controlNotice().trim();
            targetEmpty.setText(readOnly ? "当前品牌仅支持读取车况"
                    : state.linked()
                    ? ((!notice.isEmpty() ? notice : ("请在手机添加" + state.brandName() + "组件"))
                            + (state.canOpenPhoneSetup() ? "\n点此在手机打开" : ""))
                    : "在手机打开「口袋车控」绑定车辆后即可抬腕控车\n点此查看指引");
            targetEmpty.setOnClickListener(v -> {
                if (readOnly) host.onTriggerRefresh();
                else if (state.canOpenPhoneSetup()) host.onRequestOpenPhone();
                else if (state.linked()) host.onTriggerRefresh();
                else showSetupGuideDialog();
            });
            targetEmpty.setVisibility(View.VISIBLE);
            return;
        }
        targetEmpty.setVisibility(View.GONE);
        int count = mapped.size();
        if (!compactSingleScreen && controlsPageView != null && roundScreen) {
            int sidePad = u(WatchProtocol.WatchScale.roundControlsSidePadding336(count), 12);
            if (controlsPageView.getPaddingLeft() != sidePad || controlsPageView.getPaddingRight() != sidePad) {
                controlsPageView.setPadding(sidePad, controlsPageView.getPaddingTop(),
                        sidePad, controlsPageView.getPaddingBottom());
            }
        }
        int rowColumns = WatchProtocol.controlRowColumns(controlColumns, count);
        boolean single = rowColumns == 1;
        int orbSize;
        int iconSize;
        int label336;
        int hint336;
        int labelRectSp;
        int tileHeight;
        float tileTextScale = textScale;
        float rectGeomScale = 1.0f + (Math.max(0.85f, Math.min(1.26f, textScale)) - 1.0f) * 0.55f;
        if (compactSingleScreen) {
            float compactScale = 1.0f + (Math.max(0.85f, Math.min(1.20f, textScale)) - 1.0f) * 0.45f;
            tileTextScale = Math.min(textScale, 1.16f);
            if (count >= 4) {
                orbSize = Math.round(u(38, 32) * compactScale);
                iconSize = Math.round(u(30, 24) * compactScale);
                label336 = 14;
                hint336 = 12;
                labelRectSp = 12;
                tileHeight = Math.round(u(68, 60) * compactScale);
            } else {
                orbSize = Math.round(u(count <= 1 ? 54 : count == 2 ? 48 : 42,
                        count <= 1 ? 46 : count == 2 ? 40 : 34) * compactScale);
                iconSize = Math.round(u(count <= 1 ? 40 : count == 2 ? 36 : 32,
                        count <= 1 ? 34 : count == 2 ? 30 : 25) * compactScale);
                label336 = count <= 1 ? 17 : count == 2 ? 16 : 15;
                hint336 = 12;
                labelRectSp = 13;
                tileHeight = Math.round(u(count <= 2 ? 84 : 78, 68) * compactScale);
            }
        } else {
            WatchProtocol.WatchScale.RoundControlMetrics metrics = uiScale.roundControlMetrics336(count, textScale);
            int rectOrbDp = Math.round((count <= 1 ? 56 : count == 2 ? 48 : count == 3 ? 38 : 40) * rectGeomScale);
            int rectIconDp = Math.round((count <= 1 ? 42 : count == 2 ? 36 : count == 3 ? 28 : 30) * rectGeomScale);
            int rectTileDp = Math.round((count <= 1 ? 98 : count == 2 ? 88 : count == 3 ? 78 : 82) * rectGeomScale);
            orbSize = single ? Math.round(r(34) * rectGeomScale) : u(metrics.orb336(), rectOrbDp);
            iconSize = single ? Math.round(r(24) * rectGeomScale) : u(metrics.icon336(), rectIconDp);
            label336 = metrics.label336();
            hint336 = metrics.hint336();
            labelRectSp = count <= 1 ? 16 : count == 2 ? 15 : count == 3 ? 13 : 13;
            tileHeight = single ? Math.round(r(54) * rectGeomScale) : u(metrics.tileHeight336(), rectTileDp);
            if (roundScreen) {
                tileTextScale = metrics.tileTextScale();
            }
        }
        int rowGap = compactSingleScreen ? r(6) : r(8);
        int colGap = rowColumns == 3 ? r(6) : r(8);
        for (int i = 0; i < count; i += rowColumns) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rowParams.topMargin = rowGap;
            for (int col = 0; col < rowColumns && i + col < count; col++) {
                LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, tileHeight, 1);
                if (col > 0) tileParams.setMarginStart(colGap);
                row.addView(buildOrbTile(mapped.get(i + col), orbSize, iconSize, label336, hint336,
                        labelRectSp, tileTextScale, single, compactSingleScreen, state), tileParams);
            }
            targetGrid.addView(row, rowParams);
        }
    }

    private View buildOrbTile(String action, int orbSize, int iconSize, int label336, int hint336,
                              int labelRectSp, float tileTextScale,
                              boolean single, boolean compactSingleScreen, GridState state) {
        boolean isAvailable = state.available().contains(action);
        String direction = state.controlDirections().get(action);
        boolean dedicatedUnlock = state.mapped().contains("unlock");
        boolean isActive = WatchProtocol.isActionActive(action, direction, isAvailable, dedicatedUnlock, state.lockUnlocked());
        boolean lynk = action.startsWith("lynk_");
        String label = WatchProtocol.displayControlLabel(
                state.lynkControlLabels(), state.controlStates(), action, direction);
        boolean unverified = lynk && WatchProtocol.LYNK_UNVERIFIED.equals(label);
        String slotHint = lynk && state.phoneConfirmation() ? "" : WatchProtocol.controlHint(state.controlStates(), action);
        String hint = !state.linked() ? "待连接" : !slotHint.isEmpty() ? slotHint
                : unverified ? WatchProtocol.controlLabel(action, null)
                : (!isAvailable && !state.controlPending()
                        ? WatchProtocol.unavailableTileHint(state.blockedReasonFor(action), state.controlNotice()) : "");

        boolean day = themeStyles.isDay();
        int panel = isAvailable
                ? (isActive
                    ? (day ? 0xdb8ec5ff : 0x9e1862e8)
                    : (day ? 0xc2f3f8fc : 0xb81d2c43))
                : (day ? 0x7ae0eaf2 : 0x8f121c2a);

        int tileCornerDp = (!roundScreen && !narrowScreen && squareDialSpec.isBentoLayout()) ? 19 : 14;
        FrameLayout tileRoot = new FrameLayout(activity);
        tileRoot.setBackground(rounded(panel, tileCornerDp));

        ClipDrawable cardFill = new ClipDrawable(
                rounded(day ? 0x45127a68 : 0x4a9ee9ce, tileCornerDp), Gravity.START, ClipDrawable.HORIZONTAL);
        cardFill.setLevel(0);
        View chargeSweep = new View(activity);
        chargeSweep.setBackground(cardFill);
        chargeSweep.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tileRoot.addView(chargeSweep, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout cell = new LinearLayout(activity);
        cell.setOrientation(single ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(r(6), compactSingleScreen ? r(2) : r(4), r(6), compactSingleScreen ? r(2) : r(4));

        FrameLayout orb = new FrameLayout(activity);
        ImageView icon = new ImageView(activity);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap syncedIcon = unverified ? null : assetCache.controlIconBitmap(state.brand(), action);
        if (syncedIcon != null) {
            icon.setTag(WatchIconContrast.inspect(syncedIcon));
            icon.setImageBitmap(syncedIcon);
        } else {
            icon.setTag(Boolean.FALSE);
            icon.setImageBitmap(assetCache.assetBitmap(WatchProtocol.iconAsset(action, direction, label, dedicatedUnlock)));
        }
        tintIcon(icon);
        icon.setAlpha(isAvailable ? 1f : 0.62f);
        orb.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
        int compactOrb = Math.max(iconSize, orbSize);
        cell.addView(orb, new LinearLayout.LayoutParams(compactOrb, compactOrb));

        boolean isLoading = "加载中".equals(slotHint);
        TextView labelView = textWithScale(
                isLoading ? "加载中" : label, label336, labelRectSp, isLoading ? MUTED : INK, !isLoading, tileTextScale);
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        labelView.setGravity(Gravity.CENTER);
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        if (single) {
            int width = activity.getResources().getDisplayMetrics().widthPixels - 2 * u(34, 12) - r(24) - compactOrb;
            labelParams.width = Math.max(0, Math.min(r(94), width));
            labelParams.setMarginStart(r(8));
        } else {
            labelParams.topMargin = r(2);
        }
        labels.addView(labelView);

        TextView createdHintView = null;
        if (!hint.isEmpty() && !isLoading) {
            createdHintView = textWithScale(hint, hint336, 10, MUTED, false, tileTextScale);
            createdHintView.setSingleLine(true);
            createdHintView.setEllipsize(TextUtils.TruncateAt.END);
            createdHintView.setGravity(Gravity.CENTER);
            labels.addView(createdHintView);
        }
        cell.addView(labels, labelParams);
        tileRoot.addView(cell, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout barTrack = new FrameLayout(activity);
        barTrack.setBackground(rounded(day ? 0x36152c3c : 0x45d3e2ee, 2));
        barTrack.setVisibility(View.GONE);
        barTrack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ClipDrawable barFill = new ClipDrawable(
                rounded(day ? 0xff127a68 : MINT, 2), Gravity.START, ClipDrawable.HORIZONTAL);
        barFill.setLevel(0);
        View barFillView = new View(activity);
        barFillView.setBackground(barFill);
        barTrack.addView(barFillView, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(-1, r(3), Gravity.BOTTOM);
        barParams.setMarginStart(r(10));
        barParams.setMarginEnd(r(10));
        barParams.bottomMargin = r(3);
        tileRoot.addView(barTrack, barParams);

        final View hintRef = createdHintView;
        tileRoot.setContentDescription(label);
        if (WatchProtocol.blocksControl(state.lynkControlLabels(), state.controlStates(), action)) {
            tileRoot.setEnabled(false);
        } else if (!state.longPressMode()) {
            tileRoot.setOnClickListener(view -> host.onSelectAction(action, false));
        } else {
            bindLongPressGesture(tileRoot, action, cardFill, barFill, barTrack, hintRef);
        }
        return tileRoot;
    }

    private void bindLongPressGesture(View tileRoot, String action, ClipDrawable cardFill,
                                      ClipDrawable barFill, View barTrack, View hintView) {
        tileRoot.setClickable(true);
        tileRoot.setOnClickListener(view -> {
            if (!host.canChargeAction(action)) {
                host.onSelectAction(action, false);
            } else {
                host.onLongPressShortTapHint();
            }
        });
        tileRoot.setOnTouchListener((view, event) -> {
            int masked = event.getActionMasked();
            if (masked == MotionEvent.ACTION_DOWN) {
                cancelActiveHold();
                if (host.isInteractionBlocked() || event.getPointerCount() > 1) return false;
                boolean chargeable = host.canChargeAction(action);
                HoldSession session = new HoldSession(
                        action, tileRoot, cardFill, barFill, barTrack, hintView,
                        SystemClock.uptimeMillis(), event.getRawX(), event.getRawY(), !chargeable);
                activeHold = session;
                tileRoot.setPressed(true);
                if (chargeable) {
                    int initialLevel = WatchProtocol.holdProgressLevel(0L);
                    cardFill.setLevel(initialLevel);
                    barFill.setLevel(initialLevel);
                    barTrack.setVisibility(View.VISIBLE);
                    if (hintView != null) hintView.setVisibility(View.INVISIBLE);
                    holdHandler.postDelayed(holdTickTask, WatchProtocol.HOLD_TICK_MS);
                }
                return true;
            }
            HoldSession session = activeHold;
            if (session == null || session.tileRoot != tileRoot) return false;
            if (masked == MotionEvent.ACTION_MOVE || masked == MotionEvent.ACTION_POINTER_DOWN) {
                if (!session.completed && !session.moved) {
                    float dx = event.getRawX() - session.downRawX;
                    float dy = event.getRawY() - session.downRawY;
                    if (event.getPointerCount() > 1 || WatchProtocol.exceedsHoldSlop(dx, dy, touchSlop)) {
                        session.moved = true;
                        tileRoot.setPressed(false);
                        holdHandler.removeCallbacks(holdTickTask);
                        resetHoldVisual(session);
                    }
                }
                return true;
            }
            if (masked == MotionEvent.ACTION_CANCEL) {
                cancelActiveHold();
                return true;
            }
            if (masked == MotionEvent.ACTION_UP) {
                float dx = event.getRawX() - session.downRawX;
                float dy = event.getRawY() - session.downRawY;
                if (WatchProtocol.exceedsHoldSlop(dx, dy, touchSlop)) {
                    session.moved = true;
                }
                boolean wasCompleted = session.completed;
                boolean wasMoved = session.moved;
                boolean wasPassthrough = session.passthrough;
                cancelActiveHold();
                if (!wasCompleted && !wasMoved) {
                    if (wasPassthrough) host.onSelectAction(action, false);
                    else host.onLongPressShortTapHint();
                }
                return true;
            }
            return false;
        });
    }

    void renderDiagnostics(List<ConnectionEventLog.Entry> recent) {
        diagnosticsBox.removeAllViews();
        diagnosticsBox.addView(text("连接记录", 14, 13, INK, true));
        if (recent.isEmpty()) {
            TextView none = text("暂无记录", 12, 11, MUTED, false);
            none.setPadding(0, r(4), 0, 0);
            diagnosticsBox.addView(none);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        int start = Math.max(0, recent.size() - 3);
        for (int i = recent.size() - 1; i >= start; i--) {
            ConnectionEventLog.Entry entry = recent.get(i);
            StringBuilder line = new StringBuilder(fmt.format(new Date(entry.ts())))
                    .append(' ').append(entry.event());
            if (!entry.type().isEmpty()) line.append(' ').append(entry.type());
            if (!entry.detail().isEmpty()) line.append(' ').append(entry.detail());
            if (!entry.id().isEmpty()) line.append('\n').append(entry.id());
            TextView row = text(line.toString(), 12, 10, MUTED, false);
            row.setPadding(0, r(4), 0, 0);
            diagnosticsBox.addView(row);
        }
    }

    private void updateScaleSettingLabel() {
        if (scaleSettingView != null) {
            scaleSettingView.setText(
                    WatchProtocol.localTextScaleSummary(host.localTextScaleOverride(), lastDialConfig));
        }
    }

    void chooseVehicleDialog() {
        if (!host.canSwitchVehicles()) return;
        host.onOpenVehiclePickerRequested(1);
    }

    private View buildVehiclePickerScreen(int safeInset) {
        vehiclePickerScroll = new ScrollView(activity);
        vehiclePickerScroll.setFocusable(true);
        vehiclePickerScroll.setFocusableInTouchMode(true);
        vehiclePickerScroll.setVerticalScrollBarEnabled(false);
        vehiclePickerScroll.setVisibility(View.GONE);
        themeStyles.bind(vehiclePickerScroll, (v, palette) ->
                v.setBackgroundColor(palette == null ? BG : palette.background()));

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(safeInset, u(44, 30), safeInset, u(48, 32));
        vehiclePickerScroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        TextView header = text("切换车辆", 20, 17, INK, true);
        header.setGravity(Gravity.CENTER);
        content.addView(header, new LinearLayout.LayoutParams(-1, -2));

        vehiclePickerList = new LinearLayout(activity);
        vehiclePickerList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, -2);
        listParams.topMargin = r(6);
        content.addView(vehiclePickerList, listParams);

        LinearLayout settingsEntryBtn = new LinearLayout(activity);
        settingsEntryBtn.setOrientation(LinearLayout.HORIZONTAL);
        settingsEntryBtn.setGravity(Gravity.CENTER);
        bindSurface(settingsEntryBtn, META, 14);
        ImageView gearIcon = new ImageView(activity);
        gearIcon.setImageBitmap(assetCache.assetBitmap("settings.png"));
        gearIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tintIcon(gearIcon);
        int gearSize = u(16, 15);
        settingsEntryBtn.addView(gearIcon, new LinearLayout.LayoutParams(gearSize, gearSize));
        TextView settingsLabel = text("进入设置", 15, 14, INK, true);
        LinearLayout.LayoutParams slParams = new LinearLayout.LayoutParams(-2, -2);
        slParams.setMarginStart(r(6));
        settingsEntryBtn.addView(settingsLabel, slParams);
        settingsEntryBtn.setOnClickListener(view -> host.onOpenSettingsFromPicker());
        LinearLayout.LayoutParams seParams = new LinearLayout.LayoutParams(-1, u(44, 42));
        seParams.topMargin = r(10);
        content.addView(settingsEntryBtn, seParams);

        LinearLayout pickerBackBtn = new LinearLayout(activity);
        pickerBackBtn.setOrientation(LinearLayout.HORIZONTAL);
        pickerBackBtn.setGravity(Gravity.CENTER);
        bindSurface(pickerBackBtn, PANEL, 14);
        ImageView backIcon = new ImageView(activity);
        backIcon.setImageBitmap(assetCache.assetBitmap("back.png"));
        backIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tintIcon(backIcon);
        int backIconSize = u(18, 16);
        pickerBackBtn.addView(backIcon, new LinearLayout.LayoutParams(backIconSize, backIconSize));
        TextView backLabel = text("返回", 16, 14, INK, false);
        LinearLayout.LayoutParams blParams = new LinearLayout.LayoutParams(-2, -2);
        blParams.setMarginStart(r(6));
        pickerBackBtn.addView(backLabel, blParams);
        pickerBackBtn.setOnClickListener(view -> host.onVehiclePickerClosed());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(-1, u(44, 42));
        backParams.topMargin = r(8);
        content.addView(pickerBackBtn, backParams);
        return vehiclePickerScroll;
    }

    private void renderVehiclePicker(String activeId, String focusId) {
        if (vehiclePickerList == null) return;
        vehiclePickerList.removeAllViews();
        List<WatchProtocol.VehicleOption> options = host.availableVehicles();
        String safeActive = activeId == null ? "" : activeId;
        String safeFocus = focusId == null ? "" : focusId;
        View focusedCard = null;
        for (int i = 0; i < options.size(); i++) {
            WatchProtocol.VehicleOption opt = options.get(i);
            boolean isActive = !safeActive.isEmpty() && safeActive.equals(opt.id());
            boolean isFocused = !safeFocus.isEmpty() && safeFocus.equals(opt.id()) && !isActive;

            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setMinimumHeight(u(54, 50));
            card.setPadding(r(12), r(9), r(12), r(9));
            themeStyles.bind(card, (target, palette) -> {
                boolean day = palette == ThemeStyles.DAY;
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(r(14));
                if (isActive) {
                    bg.setColor(day ? Color.rgb(197, 232, 222) : Color.rgb(24, 58, 52));
                    bg.setStroke(Math.max(1, r(1)), foreground(MINT, palette));
                } else if (isFocused) {
                    bg.setColor(day ? Color.rgb(220, 234, 252) : Color.rgb(24, 44, 72));
                    bg.setStroke(Math.max(2, r(2)), day ? Color.rgb(37, 111, 240) : Color.rgb(92, 176, 255));
                } else {
                    bg.setColor(surfaceColor(META, palette));
                }
                target.setBackground(bg);
            });

            LinearLayout copyCol = new LinearLayout(activity);
            copyCol.setOrientation(LinearLayout.VERTICAL);
            String displayName = (opt.isTwoWheel() ? "[两轮] " : "")
                    + (opt.name() == null || opt.name().isEmpty() ? "我的座驾" : opt.name());
            TextView nameView = text(displayName, 15, 14, INK, true);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            copyCol.addView(nameView, new LinearLayout.LayoutParams(-1, -2));

            StringBuilder sub = new StringBuilder();
            if (opt.metric() != null && !opt.metric().isEmpty()) {
                sub.append(opt.metric());
            }
            if (WatchProtocol.GUARD_TIER2_FUSED.equals(opt.guard())) {
                if (sub.length() > 0) sub.append(" · ");
                sub.append("异车熔断");
            } else if (WatchProtocol.GUARD_TIER3_CONFIRM.equals(opt.guard())) {
                if (sub.length() > 0) sub.append(" · ");
                sub.append("待确认");
            }
            if (sub.length() > 0) {
                TextView subView = text(sub.toString(), 12, 11, MUTED, false);
                subView.setSingleLine(true);
                subView.setEllipsize(TextUtils.TruncateAt.END);
                copyCol.addView(subView, new LinearLayout.LayoutParams(-1, -2));
            }
            card.addView(copyCol, new LinearLayout.LayoutParams(0, -2, 1f));

            String badgeLabel = isActive ? "当前" : (isFocused ? "下一辆" : "切换");
            TextView badge = text(badgeLabel, 11, 10, INK, true);
            badge.setPadding(r(7), r(3), r(7), r(3));
            themeStyles.bind(badge, (target, palette) -> {
                boolean day = palette == ThemeStyles.DAY;
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(r(9));
                if (isActive) {
                    pill.setColor(day ? Color.rgb(34, 128, 102) : Color.rgb(42, 124, 102));
                    ((TextView) target).setTextColor(Color.rgb(244, 250, 248));
                } else if (isFocused) {
                    pill.setColor(day ? Color.rgb(37, 111, 240) : Color.rgb(41, 98, 168));
                    ((TextView) target).setTextColor(Color.rgb(238, 246, 255));
                } else {
                    pill.setColor(surfaceColor(PANEL, palette));
                    ((TextView) target).setTextColor(foreground(SUB_INK, palette));
                }
                target.setBackground(pill);
            });
            LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
            badgeParams.setMarginStart(r(8));
            card.addView(badge, badgeParams);

            card.setOnClickListener(v -> host.onSwitchVehicleRequested(opt.id(), opt.name()));
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
            cardParams.topMargin = r(8);
            vehiclePickerList.addView(card, cardParams);
            if (isFocused) {
                focusedCard = card;
            }
        }
        if (focusedCard != null && vehiclePickerScroll != null) {
            View targetCard = focusedCard;
            vehiclePickerScroll.post(() -> {
                if (vehiclePickerScroll != null && vehiclePickerScroll.getVisibility() == View.VISIBLE) {
                    int scrollY = Math.max(0, targetCard.getTop() - r(24));
                    vehiclePickerScroll.smoothScrollTo(0, scrollY);
                }
            });
        }
    }

    private void bindVehicleTitleSwitchInteractions(TextView titleView) {
        titleView.setOnClickListener(v -> {
            if (host.canSwitchVehicles()) {
                chooseVehicleDialog();
            }
        });
        titleView.setOnLongClickListener(v -> {
            if (!host.canSwitchVehicles()) return false;
            host.onCycleNextVehicleRequested();
            return true;
        });
        titleView.setClickable(false);
        titleView.setLongClickable(false);
    }

    private void chooseTextScale() {
        String[] tokens = {
                WatchProtocol.SCALE_AUTO,
                WatchProtocol.SCALE_SMALL,
                WatchProtocol.SCALE_MEDIUM,
                WatchProtocol.SCALE_LARGE,
                WatchProtocol.SCALE_XL
        };
        String[] labels = {
                "跟随手机表盘设置（" + WatchProtocol.dialScaleShortLabel(lastDialConfig) + "）",
                "紧凑 (S)",
                "标准 (M)",
                "大字 (L)",
                "特大 (XL)"
        };
        AlertDialog dialog = new AlertDialog.Builder(themeStyles.dialogContext(activity))
                .setTitle("界面字号与控件大小")
                .setItems(labels, (d, index) -> {
                    String selected = tokens[Math.max(0, Math.min(tokens.length - 1, index))];
                    host.onLocalTextScaleChanged(selected);
                    applyDial(lastDialConfig);
                })
                .setNegativeButton("取消", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, null);
    }

    private void updatePhoneTargetLabel() {
        String addr = host.preferredPhoneAddress();
        phoneTargetView.setText(addr.isEmpty() ? "自动连接已配对手机" : "指定设备：" + addr);
    }

    private void choosePhoneDevice() {
        List<BluetoothPhoneClient.PairedDevice> devices = host.bondedDevices();
        if (devices.isEmpty()) {
            host.onNoBondedDevices();
            return;
        }
        String[] labels = new String[devices.size() + 1];
        labels[0] = "自动选择已配对手机";
        for (int i = 0; i < devices.size(); i++) {
            BluetoothPhoneClient.PairedDevice device = devices.get(i);
            labels[i + 1] = device.name() + "\n" + device.address();
        }
        AlertDialog dialog = new AlertDialog.Builder(themeStyles.dialogContext(activity))
                .setTitle("选择配对手机")
                .setItems(labels, (d, index) -> {
                    String selected = index == 0 ? "" : devices.get(index - 1).address();
                    host.onPhoneAddressSelected(selected);
                    updatePhoneTargetLabel();
                })
                .setNegativeButton("取消", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, null);
    }

    void showSetupGuideDialog() {
        AlertDialog dialog = new AlertDialog.Builder(themeStyles.dialogContext(activity))
                .setTitle("手机端设置指引")
                .setMessage("① 手机浏览器访问 otrong.com 下载「口袋车控」\n"
                        + "② 选择车辆品牌并在首页添加官方车控小组件\n"
                        + "③ 开启穿戴通信，允许手机端自启动与后台无限制省电")
                .setPositiveButton("重新检测", (d, which) -> host.onRetryVehicle())
                .setNegativeButton("关闭", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, null);
    }

    private void updatePagerDots(int page) {
        updateDot(pagerDot0, page == 0);
        updateDot(pagerDot1, page == 1);
    }

    private void updateDot(View dot, boolean active) {
        int size = roundScreen ? r(active ? 6 : 4) : r(active ? 7 : 5);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) dot.getLayoutParams();
        params.width = size;
        params.height = size;
        dot.setLayoutParams(params);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        int activeColor = roundScreen ? Color.argb(210, 158, 233, 206) : MINT;
        int idleColor = roundScreen ? Color.argb(110, 142, 166, 197) : Color.rgb(79, 99, 110);
        bg.setColor(active ? activeColor : idleColor);
        dot.setBackground(bg);
    }

    View buildUi() {
        FrameLayout root = new FrameLayout(activity);
        watchRoot = root;
        if (roundScreen) {
            root.setBackgroundColor(Color.rgb(10, 16, 27));
        } else {
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.rgb(15, 27, 46), Color.rgb(24, 44, 77), Color.rgb(8, 13, 22)}));
        }
        classicRootBackground = root.getBackground();

        homeShell = new FrameLayout(activity);
        homeShell.setVisibility(View.GONE);
        themeBackdrop = new ImageView(activity);
        themeBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        themeBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        homeShell.addView(themeBackdrop, new FrameLayout.LayoutParams(-1, -1));
        homePager = new VerticalPagerView(activity);
        mileagePage = buildMileagePage();
        classicMileageBackground = mileagePage.getBackground();
        homePager.addView(mileagePage);
        homePager.addView(buildControlsPage());
        homePager.setOnPageChangeListener(page -> {
            updatePagerDots(page);
            updateCircularRingVisibility();
            updateSquareFrameVisibility();
            host.onNavigationStateChanged();
        });
        homePager.setOnCrownHapticListener(host::onCrownHaptic);
        homePager.setOnPullRefresh(host::onPullTextChanged, host::onTriggerRefresh, host::canPullRefresh);
        homeShell.addView(homePager, new FrameLayout.LayoutParams(-1, -1));

        pagerDots = new LinearLayout(activity);
        pagerDots.setOrientation(LinearLayout.VERTICAL);
        pagerDots.setGravity(Gravity.CENTER_HORIZONTAL);
        pagerDot0 = new View(activity);
        pagerDot1 = new View(activity);
        pagerDots.addView(pagerDot0, new LinearLayout.LayoutParams(r(7), r(7)));
        LinearLayout.LayoutParams dot1Params = new LinearLayout.LayoutParams(r(5), r(5));
        dot1Params.topMargin = r(6);
        pagerDots.addView(pagerDot1, dot1Params);
        pagerDot0.setOnClickListener(v -> homePager.setCurrentPage(0, true));
        pagerDot1.setOnClickListener(v -> homePager.setCurrentPage(1, true));
        updatePagerDots(0);

        FrameLayout.LayoutParams dotsParams = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        dotsParams.setMarginEnd(u(11, 10));
        homeShell.addView(pagerDots, dotsParams);

        singlePage = buildSinglePage();
        homeShell.addView(singlePage, new FrameLayout.LayoutParams(-1, -1));
        if (roundScreen) {
            circularRingView = new WatchCircularRingView(activity);
            circularRingView.setVisibility(View.GONE);
            circularRingView.setOnAmbientChangedListener(() -> {
                if (themeBackdrop != null) {
                    themeBackdrop.setAlpha(circularRingView.isAmbientMode() ? 0.18f : 1.0f);
                }
                updateCircularRingVisibility();
            });
            homeShell.addView(circularRingView, new FrameLayout.LayoutParams(-1, -1));
        } else if (!narrowScreen) {
            squareFrameView = new WatchSquareFrameView(activity);
            squareFrameView.setVisibility(View.GONE);
            squareFrameView.setOnAmbientChangedListener(() -> {
                if (themeBackdrop != null) {
                    themeBackdrop.setAlpha(squareFrameView.isAmbientMode() ? 0.18f : 1.0f);
                }
                updateSquareFrameVisibility();
            });
            homeShell.addView(squareFrameView, new FrameLayout.LayoutParams(-1, -1));
        }
        showCarBitmap(null);
        applyShellMode();

        int safeInset = u(50, 14);
        confirmScreen = new LinearLayout(activity);
        confirmScreen.setOrientation(LinearLayout.VERTICAL);
        confirmScreen.setGravity(Gravity.CENTER);
        confirmScreen.setPadding(safeInset, r(28), safeInset, r(28));
        confirmScreen.setVisibility(View.GONE);
        LinearLayout confirmHeader = new LinearLayout(activity);
        confirmHeader.setGravity(Gravity.CENTER);
        confirmIconView = new ImageView(activity);
        tintIcon(confirmIconView);
        int confirmIconSize = u(26, 24);
        confirmHeader.addView(confirmIconView, new LinearLayout.LayoutParams(confirmIconSize, confirmIconSize));
        confirmTitleView = text("", 24, 20, INK, true);
        confirmTitleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ctParams = new LinearLayout.LayoutParams(-2, -2);
        ctParams.setMarginStart(r(8));
        confirmHeader.addView(confirmTitleView, ctParams);
        confirmScreen.addView(confirmHeader, new LinearLayout.LayoutParams(-1, -2));

        confirmHintView = text("", 12, 11, MUTED, false);
        confirmHintView.setGravity(Gravity.CENTER);
        confirmHintView.setMaxLines(2);
        confirmHintView.setEllipsize(TextUtils.TruncateAt.END);
        confirmHintView.setVisibility(View.GONE);
        LinearLayout.LayoutParams chParams = new LinearLayout.LayoutParams(-1, -2);
        chParams.topMargin = u(5, 4);
        confirmScreen.addView(confirmHintView, chParams);

        TextView confirmBtn = actionButton("确认操作", MINT, Color.rgb(16, 37, 30), true, v -> host.onExecuteConfirmation());
        LinearLayout.LayoutParams cbParams = new LinearLayout.LayoutParams(-1, u(50, 44));
        cbParams.topMargin = u(14, 12);
        confirmScreen.addView(confirmBtn, cbParams);

        TextView cancelBtn = actionButton("取消", Color.rgb(38, 54, 61), INK, false, v -> host.onCancelConfirmation());
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(-1, u(50, 44));
        cancelParams.topMargin = u(9, 8);
        confirmScreen.addView(cancelBtn, cancelParams);

        settingsScroll = new ScrollView(activity);
        settingsScroll.setFocusable(true);
        settingsScroll.setFocusableInTouchMode(true);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.setVisibility(View.GONE);
        LinearLayout settingsContent = new LinearLayout(activity);
        settingsContent.setOrientation(LinearLayout.VERTICAL);
        settingsContent.setPadding(safeInset, u(52, 34), safeInset, u(52, 34));
        settingsScroll.addView(settingsContent, new ScrollView.LayoutParams(-1, -2));

        settingsContent.addView(text("设置", 21, 18, INK, true));
        parkingDetails = text("", 17, 15, MINT, true);
        parkingDetails.setSingleLine(false);
        parkingDetails.setMaxLines(6);
        parkingDetails.setVisibility(View.GONE);
        parkingDetails.setPadding(0, u(12, 8), 0, u(12, 8));
        settingsContent.addView(parkingDetails);
        settingsContent.addView(text(activity.getString(R.string.current_app_version, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE), 12, 11, MUTED, false));

        updateBox = new LinearLayout(activity);
        updateBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(updateBox, META, 12);
        updateBox.setPadding(r(10), r(8), r(10), r(8));
        updateTitleView = text("检查版本更新", 14, 13, INK, true);
        updateBox.addView(updateTitleView);
        updateSubtitleView = text("支持手机蓝牙直传或手表 WLAN 升级", 12, 11, MUTED, false);
        updateSubtitleView.setSingleLine(false);
        updateSubtitleView.setMaxLines(4);
        updateBox.addView(updateSubtitleView);
        updateProgressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        updateProgressBar.setMax(100);
        updateProgressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams upBarParams = new LinearLayout.LayoutParams(-1, u(6, 5));
        upBarParams.topMargin = r(5);
        updateBox.addView(updateProgressBar, upBarParams);
        transferModeBtn = actionButton("更新方式", META, INK, true, view -> chooseTransferMode());
        updateBox.addView(transferModeBtn, new LinearLayout.LayoutParams(-1, u(38, 36)));
        updateActionBtn = actionButton("检查更新", Color.rgb(37, 111, 240), INK, true,
                view -> host.onWatchUpdateActionClicked());
        LinearLayout.LayoutParams upBtnParams = new LinearLayout.LayoutParams(-1, u(36, 34));
        upBtnParams.topMargin = r(6);
        updateBox.addView(updateActionBtn, upBtnParams);
        updateBox.setOnClickListener(view -> host.onWatchUpdateActionClicked());
        LinearLayout.LayoutParams upBoxParams = new LinearLayout.LayoutParams(-1, -2);
        upBoxParams.topMargin = r(10);
        settingsContent.addView(updateBox, upBoxParams);

        vehicleSwitchBox = new LinearLayout(activity);
        vehicleSwitchBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(vehicleSwitchBox, META, 12);
        vehicleSwitchBox.setPadding(r(10), r(8), r(10), r(8));
        vehicleSwitchBox.addView(text("切换车辆", 14, 13, INK, true));
        vehicleSwitchSummaryView = text("", 12, 11, MUTED, false);
        vehicleSwitchBox.addView(vehicleSwitchSummaryView);
        vehicleSwitchBox.setOnClickListener(view -> chooseVehicleDialog());
        vehicleSwitchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams vsParams = new LinearLayout.LayoutParams(-1, -2);
        vsParams.topMargin = r(10);
        settingsContent.addView(vehicleSwitchBox, vsParams);
        LinearLayout themeBox = new LinearLayout(activity);
        themeBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(themeBox, META, 12);
        themeBox.setPadding(r(10), r(8), r(10), r(8));
        themeBox.addView(text("外观主题", 14, 13, INK, true));
        themeSetting = text("", 12, 11, MUTED, false);
        themeBox.addView(themeSetting);
        themeBox.setOnClickListener(view -> host.onOpenThemeEditor());
        LinearLayout.LayoutParams themeParams = new LinearLayout.LayoutParams(-1, -2);
        themeParams.topMargin = r(10);
        settingsContent.addView(themeBox, themeParams);

        TextView iconSetting = text("桌面图标", 14, 13, INK, true);
        bindSurface(iconSetting, META, 12);
        iconSetting.setPadding(r(10), r(8), r(10), r(8));
        iconSetting.setOnClickListener(view -> LauncherIcons.show(activity, new ThemeDialogs(activity, themeStyles),
                "com.garage.watchcontrol.WatchActivity", R.mipmap.ic_launcher, R.mipmap.ic_launcher_mono,
                R.mipmap.ic_launcher_coral, R.mipmap.ic_launcher_cobalt));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(-1, -2);
        iconParams.topMargin = r(10);
        settingsContent.addView(iconSetting, iconParams);

        LinearLayout hapticsBox = new LinearLayout(activity);
        hapticsBox.setGravity(Gravity.CENTER_VERTICAL);
        bindSurface(hapticsBox, META, 12);
        hapticsBox.setPadding(r(10), r(8), r(10), r(8));
        hapticsBox.addView(text("车控震动", 15, 14, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        hapticsSwitch = new Switch(activity);
        hapticsSwitch.setChecked(initialHaptics);
        themeStyles.bind(hapticsSwitch, (view, palette) -> ((Switch) view).setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{foreground(MINT, palette), foreground(MUTED, palette)})));
        hapticsSwitch.setOnCheckedChangeListener((buttonView, checked) -> host.onHapticsChanged(checked));
        hapticsBox.addView(hapticsSwitch);
        LinearLayout.LayoutParams hbParams = new LinearLayout.LayoutParams(-1, -2);
        hbParams.topMargin = r(10);
        settingsContent.addView(hapticsBox, hbParams);

        if (roundScreen || controlColumns == 2) {
            LinearLayout twoPageBox = new LinearLayout(activity);
            twoPageBox.setGravity(Gravity.CENTER_VERTICAL);
            bindSurface(twoPageBox, META, 12);
            twoPageBox.setPadding(r(10), r(8), r(10), r(8));
            twoPageBox.addView(text("双屏显示", 15, 14, INK, false), new LinearLayout.LayoutParams(0, -2, 1));
            twoPageSwitch = new Switch(activity);
            twoPageSwitch.setChecked(twoPageMode);
            themeStyles.bind(twoPageSwitch, (view, palette) -> ((Switch) view).setThumbTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{foreground(MINT, palette), foreground(MUTED, palette)})));
            twoPageSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
                twoPageMode = checked;
                host.onTwoPageChanged(checked);
            });
            twoPageBox.addView(twoPageSwitch);
            LinearLayout.LayoutParams tpParams = new LinearLayout.LayoutParams(-1, -2);
            tpParams.topMargin = r(8);
            settingsContent.addView(twoPageBox, tpParams);
        }

        LinearLayout scaleBox = new LinearLayout(activity);
        scaleBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(scaleBox, META, 12);
        scaleBox.setPadding(r(10), r(8), r(10), r(8));
        scaleBox.addView(text("界面字号", 14, 13, INK, true));
        scaleSettingView = text(
                WatchProtocol.localTextScaleSummary(host.localTextScaleOverride(), lastDialConfig),
                12, 11, MUTED, false);
        scaleBox.addView(scaleSettingView);
        scaleBox.setOnClickListener(view -> chooseTextScale());
        LinearLayout.LayoutParams scParams = new LinearLayout.LayoutParams(-1, -2);
        scParams.topMargin = r(8);
        settingsContent.addView(scaleBox, scParams);

        LinearLayout phoneBox = new LinearLayout(activity);
        phoneBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(phoneBox, META, 12);
        phoneBox.setPadding(r(10), r(8), r(10), r(8));
        phoneBox.addView(text("配对手机", 14, 13, INK, true));
        phoneTargetView = text("自动连接已配对手机", 12, 11, MUTED, false);
        phoneBox.addView(phoneTargetView);
        phoneBox.setOnClickListener(view -> choosePhoneDevice());
        LinearLayout.LayoutParams pbParams = new LinearLayout.LayoutParams(-1, -2);
        pbParams.topMargin = r(8);
        settingsContent.addView(phoneBox, pbParams);

        diagnosticsBox = new LinearLayout(activity);
        diagnosticsBox.setOrientation(LinearLayout.VERTICAL);
        bindSurface(diagnosticsBox, PANEL, 12);
        diagnosticsBox.setPadding(r(10), r(8), r(10), r(8));
        LinearLayout.LayoutParams diagParams = new LinearLayout.LayoutParams(-1, -2);
        diagParams.topMargin = r(8);
        settingsContent.addView(diagnosticsBox, diagParams);

        LinearLayout backBtn = new LinearLayout(activity);
        backBtn.setOrientation(LinearLayout.HORIZONTAL);
        backBtn.setGravity(Gravity.CENTER);
        bindSurface(backBtn, META, 14);
        ImageView backIcon = new ImageView(activity);
        backIcon.setImageBitmap(assetCache.assetBitmap("back.png"));
        backIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tintIcon(backIcon);
        int backIconSize = u(18, 16);
        backBtn.addView(backIcon, new LinearLayout.LayoutParams(backIconSize, backIconSize));
        TextView backLabel = text("返回", 17, 15, INK, false);
        LinearLayout.LayoutParams blParams = new LinearLayout.LayoutParams(-2, -2);
        blParams.setMarginStart(r(6));
        backBtn.addView(backLabel, blParams);
        backBtn.setOnClickListener(view -> host.onSettingsClosed());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(-1, u(44, 42));
        backParams.topMargin = r(10);
        settingsContent.addView(backBtn, backParams);

        toastBox = new FrameLayout(activity);
        bindSurface(toastBox, Color.rgb(48, 67, 74), 14);
        toastBox.setPadding(r(12), r(8), r(12), r(8));
        toastBox.setVisibility(View.GONE);
        toastView = text("", 14, 13, INK, false);
        toastView.setGravity(Gravity.CENTER);
        toastBox.addView(toastView, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        root.addView(homeShell, new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildStartupScreen(), new FrameLayout.LayoutParams(-1, -1));
        root.addView(settingsScroll, new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildVehiclePickerScreen(safeInset), new FrameLayout.LayoutParams(-1, -1));
        root.addView(confirmScreen, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams toastParams = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        toastParams.setMargins(safeInset, 0, safeInset, 0);
        root.addView(toastBox, toastParams);
        return root;
    }

    private View buildStartupScreen() {
        startupScreen = new LinearLayout(activity);
        startupScreen.setOrientation(LinearLayout.VERTICAL);
        startupScreen.setGravity(Gravity.CENTER);
        startupScreen.setPadding(r(24), 0, r(24), 0);

        startupLogo = new ImageView(activity);
        startupLogo.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(r(60), r(60));
        logoParams.bottomMargin = r(10);
        startupScreen.addView(startupLogo, logoParams);

        startupMessage = text("腕上车控", 20, 17, INK, true);
        startupMessage.setGravity(Gravity.CENTER);
        startupMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        startupScreen.addView(startupMessage, new LinearLayout.LayoutParams(-1, -2));

        startupSubtitle = text("", 13, 12, MUTED, false);
        startupSubtitle.setGravity(Gravity.CENTER);
        startupSubtitle.setMaxLines(2);
        startupSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        startupSubtitle.setVisibility(View.GONE);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = r(4);
        startupScreen.addView(startupSubtitle, subParams);

        startupOpenPhone = actionButton("在手机上打开", Color.rgb(35, 110, 92), Color.rgb(244, 250, 248), true,
                view -> host.onRequestOpenPhone());
        startupOpenPhone.setVisibility(View.GONE);
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(u(142, 134), u(36, 38));
        openParams.topMargin = r(8);
        startupScreen.addView(startupOpenPhone, openParams);

        startupActionRow = new LinearLayout(activity);
        startupActionRow.setOrientation(LinearLayout.HORIZONTAL);
        startupActionRow.setGravity(Gravity.CENTER);
        startupActionRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-2, -2);
        rowParams.topMargin = r(6);

        startupRetry = actionButton("重试", META, INK, false, view -> host.onRetryVehicle());
        startupGuide = actionButton("指引", META, INK, false, view -> showSetupGuideDialog());
        startupSettings = actionButton("设置", META, INK, false, view -> host.onSettingsOpenRequested());
        List<TextView> rowButtons = List.of(startupRetry, startupGuide, startupSettings);
        for (int i = 0; i < rowButtons.size(); i++) {
            TextView button = rowButtons.get(i);
            button.setVisibility(View.GONE);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(u(56, 54), u(34, 36));
            if (i > 0) params.setMarginStart(r(5));
            startupActionRow.addView(button, params);
        }
        startupScreen.addView(startupActionRow, rowParams);
        return startupScreen;
    }

    private View buildMileagePage() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        int sidePadding = u(14, narrowScreen ? 9 : 14);
        page.setPadding(sidePadding, u(26, 27), sidePadding, u(8, 11));
        if (roundScreen) {
            GradientDrawable circleGradient = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.rgb(19, 56, 122), Color.rgb(11, 33, 77), Color.rgb(3, 8, 18), Color.BLACK, Color.BLACK});
            page.setBackground(circleGradient);
        }

        mileageHeroGroup = new LinearLayout(activity);
        mileageHeroGroup.setOrientation(LinearLayout.VERTICAL);
        mileageHeroGroup.setGravity(Gravity.CENTER_HORIZONTAL);

        vehicleNameView = photoText("我的座驾", 20, 14, Color.rgb(238, 244, 255), true);
        vehicleNameView.setSingleLine(true);
        vehicleNameView.setEllipsize(TextUtils.TruncateAt.END);
        vehicleNameView.setGravity(Gravity.CENTER);
        vehicleNameView.setMinimumHeight(u(34, 36));
        vehicleNameView.setPadding(r(12), r(4), r(12), r(4));
        if (roundScreen) vehicleNameView.setMaxWidth(r(212));
        bindVehicleTitleSwitchInteractions(vehicleNameView);
        mileageHeroGroup.addView(vehicleNameView, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout heroNumRow = new LinearLayout(activity);
        heroNumRow.setOrientation(LinearLayout.HORIZONTAL);
        heroNumRow.setGravity(Gravity.CENTER_HORIZONTAL);
        heroNumRow.setBaselineAligned(true);
        totalHeroGhostView = text(" km", 17, 17, Color.TRANSPARENT, false);
        totalHeroGhostView.setSingleLine(true);
        totalHeroGhostView.setVisibility(roundScreen ? View.INVISIBLE : View.GONE);
        totalHeroView = photoText(roundScreen ? "—" : "— km", 46, 40, INK, true);
        totalHeroView.setSingleLine(true);
        totalHeroUnitView = photoText(" km", 17, 17, SUB_INK, false);
        totalHeroUnitView.setSingleLine(true);
        totalHeroUnitView.setVisibility(roundScreen ? View.VISIBLE : View.GONE);
        heroNumRow.addView(totalHeroGhostView);
        heroNumRow.addView(totalHeroView);
        heroNumRow.addView(totalHeroUnitView);
        mileageHeroGroup.addView(heroNumRow, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout splitRow = new LinearLayout(activity);
        splitRow.setGravity(Gravity.CENTER);
        energySummaryRow = splitRow;
        electricText = photoText("— km", 17, narrowScreen ? 12 : 15, Color.WHITE, true);
        fuelText = photoText("— km", 17, narrowScreen ? 12 : 15, Color.WHITE, true);
        electricFill = new View(activity);
        fuelFill = new View(activity);
        electricSummary = buildEnergyBox("energy-electric.png", electricText, electricFill, ELECTRIC);
        fuelSummary = buildEnergyBox("energy-fuel.png", fuelText, fuelFill, FUEL);
        int energyMargin = u(5, narrowScreen ? 4 : 5);
        int availableWidth = activity.getResources().getDisplayMetrics().widthPixels - 2 * sidePadding;
        int energyWidth = Math.min(u(122, 118), Math.max(1, availableWidth / 2 - 2 * energyMargin));
        for (View energy : List.of(electricSummary, fuelSummary)) {
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(energyWidth, -2);
            bounds.setMarginStart(energyMargin);
            bounds.setMarginEnd(energyMargin);
            splitRow.addView(energy, bounds);
        }
        LinearLayout.LayoutParams energyParams = new LinearLayout.LayoutParams(-1, r(36));
        energyParams.topMargin = r(4);
        mileageHeroGroup.addView(splitRow, energyParams);
        page.addView(mileageHeroGroup, new LinearLayout.LayoutParams(-1, -2));

        carImageView = new ImageView(activity);
        carImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (roundScreen) carImageView.setPadding(r(8), 0, r(8), 0);
        LinearLayout.LayoutParams carParams = new LinearLayout.LayoutParams(-1, 0, 1);
        carParams.topMargin = r(roundScreen ? 8 : 4);
        if (roundScreen) carParams.bottomMargin = r(4);
        page.addView(carImageView, carParams);
        View homeStatusView = buildHomeStatus();
        homeStatusView.setMinimumHeight(u(25, 24));
        LinearLayout.LayoutParams motionParams = new LinearLayout.LayoutParams(-2, -2);
        motionParams.bottomMargin = r(6);
        page.addView(homeStatusView, motionParams);

        if (roundScreen) {
            orbitalDockRow = new LinearLayout(activity);
            orbitalDockRow.setOrientation(LinearLayout.HORIZONTAL);
            orbitalDockRow.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            orbitalDockRow.setClipToPadding(false);
            orbitalDockRow.setVisibility(View.GONE);
            LinearLayout.LayoutParams dockParams = new LinearLayout.LayoutParams(-1, -2);
            dockParams.bottomMargin = u(10, 8);
            page.addView(orbitalDockRow, dockParams);
        }

        ImageView nextPage = new ImageView(activity);
        nextPageChevronView = nextPage;
        nextPage.setImageBitmap(assetCache.assetBitmap("chevron-down.png"));
        nextPage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        nextPage.setPadding(r(15), r(9), r(15), r(9));
        nextPage.setContentDescription("下滑查看车控");
        nextPage.setOnClickListener(view -> homePager.setCurrentPage(1, true));
        page.addView(nextPage, new LinearLayout.LayoutParams(r(48), r(30)));

        return page;
    }

    private View buildHomeStatus() {
        LinearLayout status = new LinearLayout(activity);
        status.setGravity(Gravity.CENTER);
        status.addView(buildHomeConnection(), new LinearLayout.LayoutParams(-2, -1));
        vehicleMotionGroup = buildHomeMotion();
        LinearLayout.LayoutParams motionBounds = new LinearLayout.LayoutParams(-2, -1);
        motionBounds.setMarginStart(u(8, narrowScreen ? 4 : 8));
        status.addView(vehicleMotionGroup, motionBounds);
        return status;
    }

    private View buildHomeConnection() {
        LinearLayout connection = new LinearLayout(activity);
        connection.setGravity(Gravity.CENTER_VERTICAL);
        connection.setPadding(r(4), 0, r(4), 0);
        connectionDot = new View(activity);
        connectionDot.setBackground(rounded(Color.rgb(120, 134, 140), 3));
        connection.addView(connectionDot, new LinearLayout.LayoutParams(r(5), r(5)));
        connectionLabel = homeStatusText("待连接");
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
        labelParams.setMarginStart(r(4));
        connection.addView(connectionLabel, labelParams);
        connection.setOnClickListener(view -> host.onTriggerRefresh());
        return connection;
    }

    private View buildHomeMotion() {
        LinearLayout motion = new LinearLayout(activity);
        motion.setGravity(Gravity.CENTER);
        vehicleMotionDot = new View(activity);
        vehicleMotionDot.setBackground(rounded(VehicleMotionColor.of(currentMotionLabel, false), 3));
        vehicleMotionDot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(vehicleMotionDot, (view, palette) -> updateMotionDot(view, false));
        LinearLayout.LayoutParams dotBounds = new LinearLayout.LayoutParams(r(5), r(5));
        dotBounds.setMarginEnd(r(4));
        motion.addView(vehicleMotionDot, dotBounds);
        vehicleMotionView = homeStatusText("");
        vehicleMotionView.setMaxWidth(u(184, narrowScreen ? 116 : 192));
        motion.addView(vehicleMotionView);
        return motion;
    }

    private void updateMotionDot(View dot, boolean daylight) {
        ((GradientDrawable) dot.getBackground()).setColor(VehicleMotionColor.of(currentMotionLabel, daylight));
    }

    private TextView homeStatusText(String label) {
        TextView view = photoText(label, 16, 15, INK, false);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setLetterSpacing(0.035f);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private View buildControlsPage() {
        LinearLayout page = new LinearLayout(activity);
        controlsPageView = page;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        int initialSidePad = u(WatchProtocol.WatchScale.roundControlsSidePadding336(3), 12);
        page.setPadding(initialSidePad, u(14, narrowScreen ? 28 : 14), initialSidePad, u(14, narrowScreen ? 28 : 14));

        LinearLayout topPill = new LinearLayout(activity);
        topPill.setOrientation(LinearLayout.HORIZONTAL);
        topPill.setGravity(Gravity.CENTER_VERTICAL);
        topPill.setPadding(u(14, 10), r(5), u(14, 10), r(5));
        bindSurface(topPill, META, 15);
        ImageView refreshIcon = new ImageView(activity);
        refreshIcon.setImageBitmap(assetCache.assetBitmap("refresh.png"));
        tintIcon(refreshIcon);
        int refreshIconSize = u(15, 13);
        topPill.addView(refreshIcon, new LinearLayout.LayoutParams(refreshIconSize, refreshIconSize));
        controlsRefreshView = text("等待车况", 15, 12, INK, false);
        controlsRefreshView.setSingleLine(true);
        LinearLayout.LayoutParams crParams = new LinearLayout.LayoutParams(-2, -2);
        crParams.setMarginStart(u(5, 4));
        topPill.addView(controlsRefreshView, crParams);
        topPill.setOnClickListener(v -> host.onTriggerRefresh());
        page.addView(topPill, new LinearLayout.LayoutParams(-2, -2));

        FrameLayout centerArea = new FrameLayout(activity);
        emptyView = text("在手机打开「口袋车控」绑定车辆后即可抬腕控车", 15, 13, MUTED, false);
        emptyView.setGravity(Gravity.CENTER);
        bindSurface(emptyView, ORB_UNASSIGNED, 14);
        emptyView.setPadding(u(10, 12), u(14, 16), u(10, 12), u(14, 16));
        centerArea.addView(emptyView, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        gridContainer = new LinearLayout(activity);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        gridContainer.setGravity(Gravity.CENTER);
        if (controlColumns == 1) {
            ScrollView controlsScroll = new ScrollView(activity);
            controlsScroll.setFillViewport(true);
            controlsScroll.setVerticalScrollBarEnabled(false);
            controlsScroll.addView(gridContainer, new ScrollView.LayoutParams(-1, -2));
            centerArea.addView(controlsScroll, new FrameLayout.LayoutParams(-1, -1));
            homePager.setScrollableControls(controlsScroll);
        } else {
            centerArea.addView(gridContainer, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }
        page.addView(centerArea, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout settingsPill = new LinearLayout(activity);
        controlsSettingsPill = settingsPill;
        settingsPill.setOrientation(LinearLayout.HORIZONTAL);
        settingsPill.setGravity(Gravity.CENTER);
        bindSurface(settingsPill, META, 20);
        ImageView gear = new ImageView(activity);
        gear.setImageBitmap(assetCache.assetBitmap("settings.png"));
        tintIcon(gear);
        int gearSize = u(17, 14);
        settingsPill.addView(gear, new LinearLayout.LayoutParams(gearSize, gearSize));
        controlsSettingsLabel = text("设置", 16, 12, SUB_INK, false);
        LinearLayout.LayoutParams slParams = new LinearLayout.LayoutParams(-2, -2);
        slParams.setMarginStart(u(5, 4));
        settingsPill.addView(controlsSettingsLabel, slParams);
        settingsPill.setOnClickListener(v -> host.onSettingsOpenRequested());
        page.addView(settingsPill, new LinearLayout.LayoutParams(u(122, 110), u(40, 38)));

        return page;
    }

    private LinearLayout buildSinglePage() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.setPadding(u(28, 12), u(15, 12), u(28, 12), u(12, 12));
        if (roundScreen) {
            page.setBackground(classicMileageBackground);
        }

        LinearLayout topPill = new LinearLayout(activity);
        topPill.setOrientation(LinearLayout.HORIZONTAL);
        topPill.setGravity(Gravity.CENTER_VERTICAL);
        topPill.setPadding(r(10), r(2), r(10), r(2));
        ImageView refreshIcon = new ImageView(activity);
        refreshIcon.setImageBitmap(assetCache.assetBitmap("refresh.png"));
        topPill.addView(refreshIcon, new LinearLayout.LayoutParams(r(13), r(13)));
        singleRefreshView = photoText("等待车况", 15, 13, INK, false);
        singleRefreshView.setSingleLine(true);
        singleRefreshView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams srParams = new LinearLayout.LayoutParams(-2, -2);
        srParams.setMarginStart(r(5));
        topPill.addView(singleRefreshView, srParams);
        topPill.setOnClickListener(v -> host.onTriggerRefresh());
        page.addView(topPill, new LinearLayout.LayoutParams(-2, -2));

        singleVehicleNameView = photoText("我的座驾", 17, 15, INK, true);
        singleVehicleNameView.setSingleLine(true);
        singleVehicleNameView.setEllipsize(TextUtils.TruncateAt.END);
        singleVehicleNameView.setGravity(Gravity.CENTER);
        singleVehicleNameView.setMinimumHeight(u(32, 34));
        singleVehicleNameView.setPadding(r(12), r(3), r(12), r(3));
        if (roundScreen) singleVehicleNameView.setMaxWidth(r(208));
        singleVehicleNameView.setVisibility(View.GONE);
        bindVehicleTitleSwitchInteractions(singleVehicleNameView);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-2, -2);
        nameParams.topMargin = r(4);
        page.addView(singleVehicleNameView, nameParams);

        singleRangeView = photoText("", 13, 12, SUB_INK, false);
        singleRangeView.setSingleLine(true);
        singleRangeView.setEllipsize(TextUtils.TruncateAt.END);
        singleRangeView.setGravity(Gravity.CENTER);
        singleRangeView.setVisibility(View.GONE);
        LinearLayout.LayoutParams rangeParams = new LinearLayout.LayoutParams(-1, -2);
        rangeParams.topMargin = r(2);
        page.addView(singleRangeView, rangeParams);

        singleCarView = new ImageView(activity);
        singleCarView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams carParams = new LinearLayout.LayoutParams(-1, 0, 1);
        carParams.topMargin = r(4);
        carParams.bottomMargin = r(4);
        page.addView(singleCarView, carParams);

        FrameLayout controlsArea = new FrameLayout(activity);
        singleControlsArea = controlsArea;
        singleEmptyView = text("在手机打开「口袋车控」绑定车辆后即可抬腕控车", 14, 12, MUTED, false);
        singleEmptyView.setGravity(Gravity.CENTER);
        bindSurface(singleEmptyView, ORB_UNASSIGNED, 14);
        singleEmptyView.setPadding(r(10), r(10), r(10), r(10));
        controlsArea.addView(singleEmptyView, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        singleGridContainer = new LinearLayout(activity);
        singleGridContainer.setOrientation(LinearLayout.VERTICAL);
        singleGridContainer.setGravity(Gravity.CENTER);
        controlsArea.addView(singleGridContainer, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        LinearLayout.LayoutParams areaParams = new LinearLayout.LayoutParams(-1, -2);
        areaParams.bottomMargin = r(6);
        page.addView(controlsArea, areaParams);

        if (!roundScreen && !narrowScreen) {
            squareHudDockRow = new LinearLayout(activity);
            squareHudDockRow.setOrientation(LinearLayout.HORIZONTAL);
            squareHudDockRow.setGravity(Gravity.CENTER);
            squareHudDockRow.setVisibility(View.GONE);
            LinearLayout.LayoutParams hudParams = new LinearLayout.LayoutParams(-1, -2);
            hudParams.bottomMargin = r(6);
            page.addView(squareHudDockRow, hudParams);
        }

        LinearLayout singleSettings = new LinearLayout(activity);
        singleSettingsPill = singleSettings;
        singleSettings.setOrientation(LinearLayout.HORIZONTAL);
        singleSettings.setGravity(Gravity.CENTER);
        bindSurface(singleSettings, META, 17);
        ImageView gear = new ImageView(activity);
        gear.setImageBitmap(assetCache.assetBitmap("settings.png"));
        tintIcon(gear);
        int gearSize = u(15, 13);
        singleSettings.addView(gear, new LinearLayout.LayoutParams(gearSize, gearSize));
        singleSettingsLabel = text("设置", 15, 12, SUB_INK, false);
        LinearLayout.LayoutParams slParams = new LinearLayout.LayoutParams(-2, -2);
        slParams.setMarginStart(r(4));
        singleSettings.addView(singleSettingsLabel, slParams);
        singleSettings.setOnClickListener(v -> host.onSettingsOpenRequested());
        page.addView(singleSettings, new LinearLayout.LayoutParams(u(112, 102), u(36, 34)));

        return page;
    }

    private void chooseTransferMode() {
        WatchUpdateSession.Mode current = host.watchTransferMode();
        String[] labels = {"自动选择", "仅蓝牙直传", "等待手机非计费 Wi-Fi，再蓝牙直传"};
        AlertDialog dialog = new AlertDialog.Builder(themeStyles.dialogContext(activity))
                .setTitle("更新方式")
                .setSingleChoiceItems(labels, current.ordinal(), (d, index) -> {
                    d.dismiss();
                    host.onTransferModeChosen(WatchUpdateSession.Mode.values()[index]);
                    renderWatchUpdateCard();
                })
                .setNegativeButton("取消", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, null);
    }

    void renderWatchUpdateCard() {
        WatchSelfUpdater.UiSnapshot snap = host.watchUpdateSnapshot();
        String settingsText = (snap != null && snap.hasBadgeDot) ? "设置 •" : "设置";
        if (controlsSettingsLabel != null && !settingsText.contentEquals(controlsSettingsLabel.getText())) {
            controlsSettingsLabel.setText(settingsText);
        }
        if (singleSettingsLabel != null && !settingsText.contentEquals(singleSettingsLabel.getText())) {
            singleSettingsLabel.setText(settingsText);
        }
        if (updateBox == null || snap == null) return;
        transferModeBtn.setText("方式 · " + host.watchTransferMode().label);
        transferModeBtn.setVisibility(switch (snap.phase) {
            case IDLE, AVAILABLE, AHEAD_PREVIEW, FAILED -> View.VISIBLE;
            default -> View.GONE;
        });
        updateTitleView.setText(snap.title);
        updateSubtitleView.setText(snap.subtitle);
        updateSubtitleView.setVisibility(snap.subtitle == null || snap.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        boolean showBar = snap.phase == WatchSelfUpdater.Phase.TRANSFERRING
                || snap.phase == WatchSelfUpdater.Phase.VERIFYING
                || snap.phase == WatchSelfUpdater.Phase.COMMITTING;
        updateProgressBar.setVisibility(showBar ? View.VISIBLE : View.GONE);
        if (showBar) {
            updateProgressBar.setProgress(Math.max(0, Math.min(100, snap.progressPercent)));
        }
        if (snap.actionLabel == null || snap.actionLabel.isEmpty()) {
            updateActionBtn.setVisibility(View.GONE);
        } else {
            updateActionBtn.setVisibility(View.VISIBLE);
            updateActionBtn.setText(snap.actionLabel);
        }
    }

    private TextView photoText(String label, int roundSize, int rectSize, int classicColor, boolean bold) {
        TextView view = text(label, roundSize, rectSize, classicColor, bold);
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(
                palette == null ? classicColor : 0xffeff6fc));
        return view;
    }

    private LinearLayout buildEnergyBox(String iconName, TextView valueView, View fillView, int fillColor) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(buildEnergyReading(iconName, valueView));

        LinearLayout track = new LinearLayout(activity);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setWeightSum(100);
        track.setBackground(rounded(0x70d3deeb, 3));
        fillView.setBackground(rounded(fillColor, 3));
        int trackHeight = r(5);
        track.addView(fillView, new LinearLayout.LayoutParams(0, trackHeight, 0));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(-1, trackHeight);
        trackParams.topMargin = r(4);
        box.addView(track, trackParams);
        return box;
    }

    private View buildEnergyReading(String iconName, TextView value) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(activity);
        icon.setImageBitmap(assetCache.assetBitmap(iconName));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int iconSize = u(19, narrowScreen ? 15 : 19);
        row.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
        value.setSingleLine(true);
        value.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(0, -2, 1);
        valueParams.setMarginStart(r(4));
        row.addView(value, valueParams);
        return row;
    }

    private TextView actionButton(String label, int bg, int fg, boolean bold, View.OnClickListener listener) {
        TextView btn = text(label, 19, 16, fg, bold);
        btn.setGravity(Gravity.CENTER);
        bindSurface(btn, bg, 14);
        btn.setOnClickListener(listener);
        return btn;
    }

    private void applyTextSize(TextView view, int round336, int rectSp) {
        applyTextSize(view, round336, rectSp, textScale);
    }

    private void applyTextSize(TextView view, int round336, int rectSp, float scaleFactor) {
        if (roundScreen && uiScale != null) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, uiScale.textPx(round336) * scaleFactor);
        } else {
            view.setTextSize(rectSp * scaleFactor);
        }
    }

    private TextView text(String value, int round336, int rectSp, int color, boolean bold) {
        return textWithScale(value, round336, rectSp, color, bold, textScale);
    }

    private TextView textWithScale(String value, int round336, int rectSp, int color, boolean bold, float scaleFactor) {
        TextView view = new TextView(activity);
        view.setText(value);
        applyTextSize(view, round336, rectSp, scaleFactor);
        if (roundScreen && uiScale != null) {
            view.setIncludeFontPadding(false);
        }
        themeStyles.bind(view, (target, palette) -> ((TextView) target).setTextColor(foreground(color, palette)));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void bindSurface(View view, int color, int radius) {
        themeStyles.bind(view, (target, palette) -> target.setBackground(rounded(surfaceColor(color, palette), radius)));
    }

    private void tintIcon(ImageView view) {
        themeStyles.bind(view, (target, palette) -> applyIconColorFilter((ImageView) target, palette));
    }

    private static void applyIconColorFilter(ImageView image, ThemeStyles.Palette palette) {
        Object tag = image.getTag();
        boolean day = palette == ThemeStyles.DAY;
        if (tag instanceof ControlIconContrast contrast) {
            Integer tint = WatchIconContrast.targetInkArgb(contrast, day, ThemeStyles.DAY.ink());
            if (tint != null) {
                image.setColorFilter(tint.intValue(), PorterDuff.Mode.SRC_IN);
            } else {
                image.clearColorFilter();
            }
            return;
        }
        if (!Boolean.TRUE.equals(tag) && day) {
            image.setColorFilter(palette.ink());
        } else {
            image.clearColorFilter();
        }
    }

    private static int foreground(int color, ThemeStyles.Palette palette) {
        if (palette == null || color == Color.TRANSPARENT) return color;
        if (color == MINT) return palette.accent();
        if (color == MUTED || color == SUB_INK) return palette.muted();
        return palette.ink();
    }

    private static int surfaceColor(int color, ThemeStyles.Palette palette) {
        if (palette == null) return color;
        if (color == MINT) return palette.primary();
        if (color == PANEL || color == ORB_UNASSIGNED) return palette.surface();
        return palette.control();
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(r(radius));
        return drawable;
    }

    private int u(int round336, int rectDp) {
        return uiScale.px(round336, rectDp);
    }

    private void refreshCircularOuterRingAndLayout() {
        if (!roundScreen) return;
        WatchCircularRingSpec.Spec resolved = WatchCircularRingSpec.resolve(
                true, lastDialConfig, lastVehicleJson, lastTwoWheel, lastRingPercentages);
        if (resolved.enabled()) {
            lastRingPercentages = resolved.toCachedPercentages();
        }
        boolean prevOrbital = outerRingSpec.isOrbitalDock();
        outerRingSpec = resolved;

        if (circularRingView != null) {
            circularRingView.updateSpec(outerRingSpec, themeStyles.isDay());
        }
        if (mileagePage != null) {
            boolean ringOn = outerRingSpec.enabled();
            int sidePad = u(ringOn ? 24 : 14, narrowScreen ? 9 : 14);
            int topPad = u(ringOn ? 32 : 26, 27);
            int botPad = u(ringOn ? 14 : 8, 11);
            if (mileagePage.getPaddingLeft() != sidePad
                    || mileagePage.getPaddingTop() != topPad
                    || mileagePage.getPaddingBottom() != botPad) {
                mileagePage.setPadding(sidePad, topPad, sidePad, botPad);
            }
        }
        if (singlePage != null) {
            boolean ringOn = outerRingSpec.enabled();
            int sidePad = u(ringOn ? 34 : 28, 12);
            int topPad = u(ringOn ? 22 : 15, 12);
            int botPad = u(ringOn ? 20 : 12, 12);
            if (singlePage.getPaddingLeft() != sidePad
                    || singlePage.getPaddingTop() != topPad
                    || singlePage.getPaddingBottom() != botPad) {
                singlePage.setPadding(sidePad, topPad, sidePad, botPad);
            }
        }
        if (carImageView != null) {
            boolean hideCarForOrbital = outerRingSpec.isOrbitalDock();
            carImageView.setVisibility((lastHasCarBitmap && !hideCarForOrbital) ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams carLp = (LinearLayout.LayoutParams) carImageView.getLayoutParams();
            if (carLp != null) {
                int wantedTop = r(outerRingSpec.enabled() ? 3 : 8);
                int wantedBottom = r(outerRingSpec.enabled() ? 10 : 4);
                if (carLp.topMargin != wantedTop || carLp.bottomMargin != wantedBottom) {
                    carLp.topMargin = wantedTop;
                    carLp.bottomMargin = wantedBottom;
                    carImageView.setLayoutParams(carLp);
                }
            }
        }
        if (nextPageChevronView != null) {
            boolean hideChevron = outerRingSpec.isOrbitalDock()
                    || (outerRingSpec.enabled() && !outerRingSpec.bottomBadgeText().isEmpty());
            nextPageChevronView.setVisibility(hideChevron ? View.GONE : View.VISIBLE);
        }
        if (pagerDots != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pagerDots.getLayoutParams();
            int wantedEnd = u(outerRingSpec.enabled() ? 18 : 11, 10);
            if (lp != null && lp.getMarginEnd() != wantedEnd) {
                lp.setMarginEnd(wantedEnd);
                pagerDots.setLayoutParams(lp);
            }
        }
        if (prevOrbital != outerRingSpec.isOrbitalDock() || outerRingSpec.isOrbitalDock()) {
            renderOrbitalDockRow(lastGridState);
        }
        updateCircularRingVisibility();
    }

    private void updateCircularRingVisibility() {
        if (circularRingView == null) return;
        if (!outerRingSpec.enabled()) {
            circularRingView.setVisibility(View.GONE);
            return;
        }
        boolean showOnActivePage = !useTwoPageShell()
                || currentPage() == 0
                || circularRingView.isAmbientMode();
        circularRingView.setVisibility(showOnActivePage ? View.VISIBLE : View.GONE);
    }

    private void renderOrbitalDockRow(GridState state) {
        if (!roundScreen || orbitalDockRow == null) return;
        orbitalDockRow.removeAllViews();
        if (!outerRingSpec.isOrbitalDock()
                || state == null
                || !state.compatibilityNotice().isEmpty()
                || state.mapped().isEmpty()) {
            orbitalDockRow.setVisibility(View.GONE);
            return;
        }
        List<String> mapped = state.mapped();
        int count = Math.min(WatchCircularRingSpec.MAX_ORBITAL_DOCK_BUTTONS, mapped.size());
        int[] lifts336 = WatchCircularRingSpec.orbitalButtonBottomLift336(count);
        int orbDiameter = u(count >= 4 ? 46 : 52, 42);
        int iconSize = u(count >= 4 ? 24 : 28, 22);
        int gap = u(count >= 4 ? 8 : 12, 8);
        boolean day = themeStyles.isDay();

        for (int i = 0; i < count; i++) {
            String action = mapped.get(i);
            boolean isAvailable = state.available().contains(action);
            String direction = state.controlDirections().get(action);
            boolean dedicatedUnlock = mapped.contains("unlock");
            boolean isActive = WatchProtocol.isActionActive(
                    action, direction, isAvailable, dedicatedUnlock, state.lockUnlocked());
            boolean lynk = action.startsWith("lynk_");
            String label = WatchProtocol.displayControlLabel(
                    state.lynkControlLabels(), state.controlStates(), action, direction);
            boolean unverified = lynk && WatchProtocol.LYNK_UNVERIFIED.equals(label);

            int fill = isAvailable
                    ? (isActive
                        ? (day ? 0xE0256FF0 : 0xCC1E64E8)
                        : (day ? 0xCCF0F6FC : 0xCC1B2B42))
                    : (day ? 0x80DCE6F0 : 0x88111B29);

            FrameLayout orbBtn = new FrameLayout(activity);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.OVAL);
            oval.setColor(fill);
            oval.setStroke(Math.max(1, r(1)), isActive ? 0x998AB8FF : 0x448EA6C5);
            orbBtn.setBackground(oval);
            orbBtn.setContentDescription(label);

            GradientDrawable sweepBase = new GradientDrawable();
            sweepBase.setShape(GradientDrawable.OVAL);
            sweepBase.setColor(day ? 0x48127A68 : 0x529EE9CE);
            ClipDrawable cardFill = new ClipDrawable(sweepBase, Gravity.BOTTOM, ClipDrawable.VERTICAL);
            cardFill.setLevel(0);
            View sweepView = new View(activity);
            sweepView.setBackground(cardFill);
            sweepView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            orbBtn.addView(sweepView, new FrameLayout.LayoutParams(-1, -1));

            ImageView icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Bitmap syncedIcon = unverified ? null : assetCache.controlIconBitmap(state.brand(), action);
            if (syncedIcon != null) {
                icon.setTag(WatchIconContrast.inspect(syncedIcon));
                icon.setImageBitmap(syncedIcon);
            } else {
                icon.setTag(Boolean.FALSE);
                icon.setImageBitmap(assetCache.assetBitmap(
                        WatchProtocol.iconAsset(action, direction, label, dedicatedUnlock)));
            }
            tintIcon(icon);
            icon.setAlpha(isAvailable ? 1f : 0.58f);
            orbBtn.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));

            View dummyBarTrack = new View(activity);
            dummyBarTrack.setVisibility(View.GONE);
            ClipDrawable dummyBarFill = new ClipDrawable(
                    rounded(MINT, 2), Gravity.START, ClipDrawable.HORIZONTAL);

            if (WatchProtocol.blocksControl(state.lynkControlLabels(), state.controlStates(), action)) {
                orbBtn.setEnabled(false);
            } else if (!state.longPressMode()) {
                orbBtn.setOnClickListener(v -> host.onSelectAction(action, false));
            } else {
                bindLongPressGesture(orbBtn, action, cardFill, dummyBarFill, dummyBarTrack, null);
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(orbDiameter, orbDiameter);
            if (i > 0) lp.setMarginStart(gap);
            lp.bottomMargin = i < lifts336.length ? u(lifts336[i], 0) : 0;
            orbitalDockRow.addView(orbBtn, lp);
        }
        orbitalDockRow.setVisibility(View.VISIBLE);
    }

    private int r(int value) {
        return uiScale.px(value, value);
    }

    private void refreshSquareDialAndLayout() {
        if (roundScreen || narrowScreen) return;
        WatchSquareDialSpec.Spec resolved = WatchSquareDialSpec.resolve(
                false, false, lastDialConfig, lastVehicleJson, lastTwoWheel, lastRingPercentages);
        if (resolved.perimeterEnabled()) {
            lastRingPercentages = resolved.toCachedPercentages();
        }
        boolean prevHud = squareDialSpec.isHudDock();
        boolean prevBento = squareDialSpec.isBentoLayout();
        squareDialSpec = resolved;

        if (squareFrameView != null) {
            squareFrameView.updateSpec(squareDialSpec, themeStyles.isDay());
        }
        if (mileagePage != null) {
            boolean frameOn = squareDialSpec.perimeterEnabled();
            int sidePad = u(14, frameOn ? 18 : 14);
            int topPad = u(26, frameOn ? 29 : 27);
            int botPad = u(8, frameOn ? 15 : 11);
            if (mileagePage.getPaddingLeft() != sidePad
                    || mileagePage.getPaddingTop() != topPad
                    || mileagePage.getPaddingBottom() != botPad) {
                mileagePage.setPadding(sidePad, topPad, sidePad, botPad);
            }
        }
        if (singlePage != null) {
            int sidePad = u(28, 12);
            int topPad = u(15, 12);
            int botPad = u(12, 12);
            if (singlePage.getPaddingLeft() != sidePad
                    || singlePage.getPaddingTop() != topPad
                    || singlePage.getPaddingBottom() != botPad) {
                singlePage.setPadding(sidePad, topPad, sidePad, botPad);
            }
        }
        if (singleControlsArea != null) {
            singleControlsArea.setVisibility(squareDialSpec.isHudDock() ? View.GONE : View.VISIBLE);
        }
        if (prevHud != squareDialSpec.isHudDock() || squareDialSpec.isHudDock()) {
            renderSquareHudDockRow(lastGridState);
        }
        if (prevBento != squareDialSpec.isBentoLayout() && lastGridState != null) {
            if (gridContainer != null) renderControlRows(gridContainer, emptyView, false, lastGridState);
            if (singleGridContainer != null) renderControlRows(singleGridContainer, singleEmptyView, true, lastGridState);
        }
        updateSquareFrameVisibility();
    }

    private void updateSquareFrameVisibility() {
        if (squareFrameView == null) return;
        if (!squareDialSpec.perimeterEnabled()) {
            squareFrameView.setVisibility(View.GONE);
            return;
        }
        boolean showOnActivePage = (useTwoPageShell() && currentPage() == 0)
                || squareFrameView.isAmbientMode();
        squareFrameView.setVisibility(showOnActivePage ? View.VISIBLE : View.GONE);
    }

    private void renderSquareHudDockRow(GridState state) {
        if (roundScreen || narrowScreen || squareHudDockRow == null) return;
        squareHudDockRow.removeAllViews();
        if (!squareDialSpec.isHudDock()
                || state == null
                || !state.compatibilityNotice().isEmpty()
                || state.mapped().isEmpty()) {
            squareHudDockRow.setVisibility(View.GONE);
            if (singleControlsArea != null && (state == null || state.mapped().isEmpty() || !state.compatibilityNotice().isEmpty())) {
                singleControlsArea.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (singleControlsArea != null) {
            singleControlsArea.setVisibility(View.GONE);
        }
        List<String> mapped = state.mapped();
        int count = Math.min(WatchSquareDialSpec.MAX_HUD_DOCK_BUTTONS, mapped.size());
        int pillHeight = u(54, 48);
        int iconSize = u(24, 21);
        int gap = r(6);
        boolean day = themeStyles.isDay();

        squareHudDockRow.setBackground(rounded(day ? 0xE6EDF5F8 : 0xE6131F2C, 18));
        squareHudDockRow.setPadding(r(6), r(5), r(6), r(5));

        for (int i = 0; i < count; i++) {
            String action = mapped.get(i);
            boolean isAvailable = state.available().contains(action);
            String direction = state.controlDirections().get(action);
            boolean dedicatedUnlock = mapped.contains("unlock");
            boolean isActive = WatchProtocol.isActionActive(
                    action, direction, isAvailable, dedicatedUnlock, state.lockUnlocked());
            boolean lynk = action.startsWith("lynk_");
            String label = WatchProtocol.displayControlLabel(
                    state.lynkControlLabels(), state.controlStates(), action, direction);
            boolean unverified = lynk && WatchProtocol.LYNK_UNVERIFIED.equals(label);

            int fill = isAvailable
                    ? (isActive
                        ? (day ? 0xE0256FF0 : 0xCC1E64E8)
                        : (day ? 0xD8F3F8FC : 0xCC1A2A3D))
                    : (day ? 0x80DCE6F0 : 0x88111B29);

            LinearLayout pill = new LinearLayout(activity);
            pill.setOrientation(LinearLayout.VERTICAL);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(rounded(fill, 14));

            ImageView icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Bitmap syncedIcon = unverified ? null : assetCache.controlIconBitmap(state.brand(), action);
            if (syncedIcon != null) {
                icon.setTag(WatchIconContrast.inspect(syncedIcon));
                icon.setImageBitmap(syncedIcon);
            } else {
                icon.setTag(Boolean.FALSE);
                icon.setImageBitmap(assetCache.assetBitmap(
                        WatchProtocol.iconAsset(action, direction, label, dedicatedUnlock)));
            }
            tintIcon(icon);
            icon.setAlpha(isAvailable ? 1f : 0.58f);
            pill.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

            TextView lbl = textWithScale(label, 11, 10, isAvailable ? INK : MUTED, true, Math.min(textScale, 1.12f));
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setGravity(Gravity.CENTER);
            pill.addView(lbl, new LinearLayout.LayoutParams(-1, -2));

            ClipDrawable holdSweep = new ClipDrawable(
                    rounded(day ? 0x45127a68 : 0x4a9ee9ce, 14), Gravity.START, ClipDrawable.HORIZONTAL);
            holdSweep.setLevel(0);
            FrameLayout pillWrap = new FrameLayout(activity);
            pillWrap.addView(pill, new FrameLayout.LayoutParams(-1, -1));
            View sweepView = new View(activity);
            sweepView.setBackground(holdSweep);
            pillWrap.addView(sweepView, new FrameLayout.LayoutParams(-1, -1));
            pillWrap.setContentDescription(label);
            View dummyBarTrack = new View(activity);
            dummyBarTrack.setVisibility(View.GONE);
            ClipDrawable dummyBarFill = new ClipDrawable(
                    rounded(MINT, 2), Gravity.START, ClipDrawable.HORIZONTAL);
            if (WatchProtocol.blocksControl(state.lynkControlLabels(), state.controlStates(), action)) {
                pillWrap.setEnabled(false);
            } else if (!state.longPressMode()) {
                pillWrap.setOnClickListener(v -> host.onSelectAction(action, false));
            } else {
                bindLongPressGesture(pillWrap, action, holdSweep, dummyBarFill, dummyBarTrack, null);
            }

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, pillHeight, 1f);
            if (i > 0) lp.setMarginStart(gap);
            squareHudDockRow.addView(pillWrap, lp);
        }
        squareHudDockRow.setVisibility(View.VISIBLE);
    }
}
