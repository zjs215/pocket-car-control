package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

class GalaxyWidgets implements BrandAdapter {
    static final int BIND_REQUEST = MainActivityRequestCodes.WIDGET_BIND_REQUEST;
    static final int CONFIGURE_REQUEST = MainActivityRequestCodes.WIDGET_CONFIGURE_REQUEST;
    private static final long REFRESH_TIMEOUT_MS = 9_000;
    private static final long LYNK_REFRESH_BUTTON_WAIT_MS = 1_200;
    // A setup broadcast or a delayed Lynk button may start a fresh timeout after the initial wait.
    static final long MAX_REFRESH_WAIT_MS = REFRESH_TIMEOUT_MS + Math.max(
            LYNK_REFRESH_BUTTON_WAIT_MS, WidgetConfigurationPolicy.SETUP_BROADCAST_REFRESH_TIMEOUT_MS)
            + OfficialWidgetWakePolicy.MAX_REFRESH_RECOVERY_EXTENSION_MS;
    private static final long PHONE_KEY_LOCK_MAX_AGE_MS = 45_000;
    static final long EXTERNAL_CONTROL_MAX_AGE_MS = 10 * 60_000L;
    static final String WAITING_FOR_WIDGET_REASON = "等待官方卡片更新";
    private static final Control WAITING_FOR_WIDGET = new Control(null, WAITING_FOR_WIDGET_REASON);
    private static final String STATE_CONFIGURE_ID = "pendingConfigureWidgetId";
    private static final String STATE_CONFIGURE_PAUSED = "pendingConfigurePaused";
    private static final String STATE_CONFIGURE_DEADLINE = "pendingConfigureDeadline";

    record Binding(String slot, String fingerprint, String action, String lockState, LynkMark mark) {
        Binding(String slot, String fingerprint, String action, String lockState) { this(slot, fingerprint, action, lockState, null); }
        boolean matches(WidgetTree.Button button) {
            return slot.equals(button.slot()) && fingerprint.equals(button.fingerprint())
                    && (mark == null || mark.matches(button.slot(), button.fingerprint(), button.label()));
        }
    }

    interface RefreshResult {
        void accept(String state, String note);
    }

    // Phone presentation only. Keep the original state/note contract for control and wearable callers.
    enum RefreshEvidence {
        OTHER, SAME_TIME, NO_REPLY, INCONCLUSIVE;

        static boolean isSettledSameTimeReply(boolean providerReading, boolean loading, long before, long after,
                                              WidgetReadBackJudge.Verdict verdict) {
            return providerReading && !loading && before > 0L && before == after
                    && verdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM;
        }

        static RefreshEvidence timeout(boolean waitingForButton, boolean redrawn,
                                       boolean settledSameTimeReply, boolean pendingConfirm) {
            if (waitingForButton) return OTHER;
            if (!redrawn) return NO_REPLY;
            if (settledSameTimeReply) return SAME_TIME;
            return pendingConfirm ? OTHER : INCONCLUSIVE;
        }
    }

    interface DetailedRefreshResult {
        void accept(String state, String note, RefreshEvidence evidence);

        default void accept(String state, String note) {
            accept(state, note, RefreshEvidence.OTHER);
        }
    }

    record StatusPush(long receivedAt, long officialAt) {}

    static final class Card {
        final int id;
        final HostedView view;
        final List<Binding> bindings;
        private Map<String, CarAction> lastMapped = Map.of();
        private Map<String, String> lastSlotLabels = Map.of();
        private Set<String> lastDroppedDuplicateLockSlots = Collections.emptySet();
        private final Map<String, LynkWidgets.SlotHistory> lynkSlots = new LinkedHashMap<>();
        private VehicleStatus latest = VehicleStatus.EMPTY;
        private final VehiclePlugState plug = new VehiclePlugState();
        private boolean validReading;
        private boolean readingDirty;
        private long dirtyReceivedAt;
        private long dirtyReceivedElapsed = -1L;
        private boolean refreshTimedOut;
        private long noFrameDormantAtRevision = -1L;

        void markNoFrameDormant(long revision) {
            if (revision >= 0L) {
                this.noFrameDormantAtRevision = Math.max(this.noFrameDormantAtRevision, revision);
            }
        }

        void clearNoFrameDormancyIfAdvanced(long currentRevision) {
            if (OfficialWidgetWakePolicy.shouldClearNoFrameDormancy(this.noFrameDormantAtRevision, currentRevision)) {
                this.noFrameDormantAtRevision = -1L;
            }
        }

        long noFrameDormantAtRevision() {
            return noFrameDormantAtRevision;
        }
        private long confirmedReadingWall;
        private long confirmedReadingElapsed = -1;
        private long liveLockEventWall;
        private Target lastLockTarget;
        record ObservedSlotBadge(
                WidgetTree.SlotStatusBadge badge,
                long transitionRevision,
                long lastSeenRevision,
                long observedWallMs) {}

        record SlotBadgeScanSummary(boolean lockSuccessTransition, boolean anySuccessTransition) {
            static final SlotBadgeScanSummary NONE = new SlotBadgeScanSummary(false, false);
        }

        private final Map<String, WidgetTree.SlotStatusBadge> lastLiveSlotBadges = new LinkedHashMap<>();
        private final Map<String, ObservedSlotBadge> lastTerminalSlotBadges = new LinkedHashMap<>();

        void clearObservedSlotBadges() {
            lastLiveSlotBadges.clear();
            lastTerminalSlotBadges.clear();
        }

        boolean observeSingleSlotBadge(
                WidgetTree.SlotStatusBadge live,
                String slot,
                long currentRevision,
                long observedWallMs) {
            if (slot == null || slot.isEmpty()) return false;
            WidgetTree.SlotStatusBadge safeLive = live == null ? WidgetTree.SlotStatusBadge.NONE : live;
            WidgetTree.SlotStatusBadge prev = lastLiveSlotBadges.getOrDefault(slot, WidgetTree.SlotStatusBadge.NONE);
            lastLiveSlotBadges.put(slot, safeLive);
            if (!safeLive.isTerminal()) {
                return false;
            }
            clearSlotLoadingTracking(slot);
            observeLiveSlot(slot, currentRevision);
            if (prev != safeLive) {
                lastTerminalSlotBadges.put(slot, new ObservedSlotBadge(
                        safeLive, currentRevision, currentRevision, observedWallMs));
                return safeLive == WidgetTree.SlotStatusBadge.SUCCESS;
            }
            ObservedSlotBadge existing = lastTerminalSlotBadges.get(slot);
            if (existing != null && currentRevision > existing.lastSeenRevision()) {
                lastTerminalSlotBadges.put(slot, new ObservedSlotBadge(
                        safeLive, existing.transitionRevision(), currentRevision, existing.observedWallMs()));
            }
            return false;
        }

        ObservedSlotBadge terminalSlotBadge(String slot) {
            return slot == null ? null : lastTerminalSlotBadges.get(slot);
        }

        private String lockReadingSignature = "";
        private record SlotSettle(long baseRevision, long untilElapsed) {}
        private boolean wasConfirming;
        private long overlaySettleUntilElapsed;
        private final Map<String, SlotSettle> slotDispatchSettle = new LinkedHashMap<>();
        private final Map<String, Long> slotLoadingStartedElapsed = new LinkedHashMap<>();
        private final Set<String> forceExpiredLoadingSlots = new HashSet<>();

        void resetSlotLoadingWindow(String slot, long nowElapsed) {
            if (slot == null || slot.isEmpty()) return;
            forceExpiredLoadingSlots.remove(slot);
            if (nowElapsed > 0L) {
                slotLoadingStartedElapsed.put(slot, nowElapsed);
            } else {
                slotLoadingStartedElapsed.remove(slot);
            }
        }

        void clearSlotLoadingTracking(String slot) {
            if (slot == null || slot.isEmpty()) return;
            slotLoadingStartedElapsed.remove(slot);
            forceExpiredLoadingSlots.remove(slot);
        }

        void clearAllSlotLoadingTracking() {
            slotLoadingStartedElapsed.clear();
            forceExpiredLoadingSlots.clear();
        }

        void forceExpireSlotLoading(String slot) {
            if (slot == null || slot.isEmpty()) return;
            forceExpiredLoadingSlots.add(slot);
        }

        boolean observeAndCheckSlotLoadingStalled(String slot, long nowElapsed, long timeoutMs) {
            if (slot == null || slot.isEmpty()) return false;
            boolean forced = forceExpiredLoadingSlots.contains(slot);
            Long started = slotLoadingStartedElapsed.get(slot);
            if (started == null) {
                started = nowElapsed;
                slotLoadingStartedElapsed.put(slot, started);
            }
            return isContinuousLoadingTimedOut(started, nowElapsed, timeoutMs, forced);
        }

        void markSlotDispatchSettling(String slot, long baseRevision, long untilElapsed) {
            if (slot == null || slot.isEmpty()) return;
            slotDispatchSettle.put(slot, new SlotSettle(baseRevision, untilElapsed));
        }

        void observeLiveSlot(String slot, long currentRevision) {
            SlotSettle settle = slotDispatchSettle.get(slot);
            if (settle != null && currentRevision > settle.baseRevision()) {
                slotDispatchSettle.remove(slot);
            }
        }

        boolean isSlotDispatchSettling(String slot, long nowElapsed) {
            SlotSettle settle = slotDispatchSettle.get(slot);
            if (settle == null) return false;
            if (nowElapsed >= settle.untilElapsed()) {
                slotDispatchSettle.remove(slot);
                return false;
            }
            return true;
        }

        boolean hasAnySlotDispatchSettling(long nowElapsed) {
            if (slotDispatchSettle.isEmpty()) return false;
            var it = slotDispatchSettle.values().iterator();
            boolean active = false;
            while (it.hasNext()) {
                if (nowElapsed >= it.next().untilElapsed()) {
                    it.remove();
                } else {
                    active = true;
                }
            }
            return active;
        }
        private long carImageRevision = -1;
        private boolean carImageRejected;
        private CarImage.Packaged carImage;
        private CarImage.Packaged liteCarImage;
        CarImage.Packaged headlightCropCarImage;
        String headlightCropSourceHash = "";
        private String canonicalCarKeyHash = "";
        private Set<String> compatibleCarKeyHashes = Set.of();
        private long controlStateRenderUntilElapsed = -1L;
        private String controlStateRenderVehicleName = "";
        private final CarImage.Cache carImageCache = new CarImage.Cache(8);

        void markControlStateRenderWindow(long untilElapsed, String vehicleName) {
            this.controlStateRenderUntilElapsed = untilElapsed;
            this.controlStateRenderVehicleName = vehicleName == null ? "" : vehicleName.trim();
        }

        void clearControlStateRenderWindow() {
            this.controlStateRenderUntilElapsed = -1L;
            this.controlStateRenderVehicleName = "";
        }

        boolean isWithinControlStateRenderWindow(long nowElapsed, String liveVehicleName) {
            if (controlStateRenderUntilElapsed <= 0L || nowElapsed > controlStateRenderUntilElapsed) {
                clearControlStateRenderWindow();
                return false;
            }
            String live = liveVehicleName == null ? "" : liveVehicleName.trim();
            if (!controlStateRenderVehicleName.isEmpty() && !live.isEmpty()
                    && !controlStateRenderVehicleName.equals(live)) {
                clearControlStateRenderWindow();
                return false;
            }
            return true;
        }
        private long controlIconsRevision = -1;
        private long probedIntentRevision = -1L;
        private Boolean controlIconsDay;
        private Map<String, CarImage.Packaged> controlIcons = Map.of();
        private final CarImage.Cache controlIconCache = new CarImage.Cache(32);

        Card(int id, HostedView view, List<Binding> bindings) {
            this.id = id;
            this.view = view;
            this.bindings = bindings;
        }

        private void confirmReadingAt(long receivedAt) {
            confirmReadingAt(receivedAt, receivedAt > 0L ? SystemClock.elapsedRealtime() : -1L);
        }

        private void confirmReadingAt(long receivedAt, long receivedElapsed) {
            confirmedReadingWall = receivedAt;
            confirmedReadingElapsed = (receivedAt > 0L && receivedElapsed >= 0L) ? receivedElapsed : -1L;
            if (receivedAt <= 0L || confirmedReadingElapsed < 0L) liveLockEventWall = 0L;
        }

        void clearImages() {
            carImage = null;
            canonicalCarKeyHash = "";
            compatibleCarKeyHashes = Set.of();
            clearControlStateRenderWindow();
            carImageRejected = false;
            carImageRevision = -1;
            carImageCache.clear();
            controlIcons = Map.of();
            controlIconsRevision = -1;
            controlIconsDay = null;
            controlIconCache.clear();
        }

        Binding binding(WidgetTree.Button button) {
            WidgetIcons.Match match = button.match();
            if (match != null) return new Binding(button.slot(), button.fingerprint(),
                    match.action().id, match.lockState());
            for (Binding binding : bindings) {
                if (binding.matches(button)) return binding;
            }
            return null;
        }
    }

    private static final class Refresh {
        final Card card;
        final long revision;
        final long previousTime;
        final String previousLabel;
        final String previousMotion;
        final String previousCoreSignature;
        final String previousControlsSignature;
        final List<DetailedRefreshResult> waiters = new ArrayList<>();
        boolean receivedSameTime;
        boolean settledSameTimeReply;
        boolean receivedRedrawnOldState;
        boolean sawLoading;
        boolean waitingForButton;
        boolean setupBroadcastFallback;
        boolean observedPassively;
        boolean wearRetryScheduled;
        boolean userInitiatedForeground;
        boolean proximityRefresh;
        boolean autoWakeAttempted;
        Runnable pendingProviderNudge;
        Runnable pendingWakeFollowUp;
        PowerManager.WakeLock wearWake;

        Refresh(Card card, String previousControlsSignature) {
            this.card = card;
            this.revision = card.view.revision;
            this.previousTime = card.latest.updatedAt();
            this.previousLabel = PhoneCockpitCard.compactCapsuleTimeText(card.latest.updatedLabel());
            this.previousMotion = card.latest.motion() == null ? "" : card.latest.motion();
            this.previousCoreSignature = WidgetReadBackJudge.buildSettledCoreSignature(card.latest, "");
            this.previousControlsSignature = previousControlsSignature == null ? "" : previousControlsSignature;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final WearVehicleCache wearCache;
    private final Handler main;
    private final IntConsumer onChange;
    private Consumer<StatusPush> statusPushListener;
    private final AppWidgetManager manager;
    private final AppWidgetHost host;
    final BrandConfig config;
    private final WidgetTree tree;
    private final WidgetIcons icons;
    private final String packageName, cardsKey;
    private final ComponentName providerName;
    private final int heightDp;
    private final Map<Integer, Card> cards = new LinkedHashMap<>();
    private final Runnable refreshTimeout = this::finishTimedOutRefresh;
    private final WidgetConfigurationPolicy.ConfigureSession configureSession =
            new WidgetConfigurationPolicy.ConfigureSession();
    private int preferredPrimaryCardId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private boolean allowAdditionalCardBind;
    private boolean requireExplicitPrimaryCard;
    private Set<Integer> reservedSiblingCardIds = Set.of();
    private java.util.function.BiPredicate<Card, VehicleStatus> antiCrossoverCacheWriteGate;
    private boolean listening;
    private boolean hostPausedSinceResume;
    private long lastSetupProviderNudgeElapsed = -1L;
    private Refresh refresh;

    void setPreferredPrimaryCardId(int cardId) {
        this.preferredPrimaryCardId = cardId;
    }

    int preferredPrimaryCardId() {
        return preferredPrimaryCardId;
    }

    void setAllowAdditionalCardBind(boolean allow) {
        this.allowAdditionalCardBind = allow;
    }

    void setRequireExplicitPrimaryCard(boolean require) {
        this.requireExplicitPrimaryCard = require;
    }

    void setReservedSiblingCardIds(Set<Integer> siblingIds) {
        this.reservedSiblingCardIds = (siblingIds == null || siblingIds.isEmpty())
                ? Set.of()
                : Set.copyOf(siblingIds);
    }

    /**
     * Pure JVM-testable primary widget card selector enforcing same-brand multi-vehicle slot isolation:
     * never falls back to a card ID owned by a sibling {@link VehicleProfile}, and returns
     * {@link AppWidgetManager#INVALID_APPWIDGET_ID} when the active vehicle requires its own slot
     * ({@code requireExplicitPrimaryCard}) and has not bound a card yet.
     */
    static int selectPrimaryCardId(
            java.util.Collection<Integer> availableCardIds,
            int preferredPrimaryCardId,
            boolean requireExplicitPrimaryCard,
            Set<Integer> reservedSiblingCardIds) {
        if (availableCardIds == null || availableCardIds.isEmpty()) {
            return AppWidgetManager.INVALID_APPWIDGET_ID;
        }
        Set<Integer> reserved = reservedSiblingCardIds == null ? Set.of() : reservedSiblingCardIds;
        if (preferredPrimaryCardId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            if (availableCardIds.contains(preferredPrimaryCardId)) {
                return preferredPrimaryCardId;
            }
            if (requireExplicitPrimaryCard) {
                return AppWidgetManager.INVALID_APPWIDGET_ID;
            }
        } else if (requireExplicitPrimaryCard) {
            return AppWidgetManager.INVALID_APPWIDGET_ID;
        }
        for (Integer id : availableCardIds) {
            if (id != null && id != AppWidgetManager.INVALID_APPWIDGET_ID && !reserved.contains(id)) {
                return id;
            }
        }
        return AppWidgetManager.INVALID_APPWIDGET_ID;
    }

    void setAntiCrossoverCacheWriteGate(java.util.function.BiPredicate<Card, VehicleStatus> gate) {
        this.antiCrossoverCacheWriteGate = gate;
    }

    String currentCanonicalCarKeyHash() {
        CarImage.Packaged pkg = carImage();
        Card card = primary();
        if (card == null || pkg == null) return "";
        return card.canonicalCarKeyHash.isEmpty() ? pkg.hash() : card.canonicalCarKeyHash;
    }

    Set<String> currentCompatibleCarKeyHashes() {
        carImage();
        Card card = primary();
        return card == null ? Set.of() : card.compatibleCarKeyHashes;
    }

    GalaxyWidgets(Context context, SharedPreferences prefs, Handler main, IntConsumer onChange, BrandConfig config) {
        this.config = config;
        tree = new WidgetTree(config);
        icons = new WidgetIcons(config);
        packageName = config.packageName;
        providerName = new ComponentName(packageName, config.provider);
        cardsKey = config.cardsKey;
        heightDp = config.heightDp;
        this.context = context;
        this.prefs = prefs;
        wearCache = new WearVehicleCache(prefs, config.id);
        this.main = main;
        this.onChange = onChange;
        manager = AppWidgetManager.getInstance(context);
        host = new AppWidgetHost(context, config.hostId) {
            @Override protected AppWidgetHostView onCreateView(Context viewContext, int id,
                                                              AppWidgetProviderInfo info) {
                return createHostedView(viewContext);
            }

            @Override public void onAppWidgetRemoved(int id) {
                super.onAppWidgetRemoved(id);
                forget(id);
            }
        };
    }

    static final long[] COLLECTION_UPDATE_SYNC_DELAYS_MS = {160L, 480L, 1_200L, 2_600L};
    static final long[] COLLECTION_CLICK_SYNC_DELAYS_MS = {220L, 650L, 1_400L, 2_800L, 4_800L, 7_500L};

    static boolean shouldSyncCollectionOnDescendantInvalidated(
            boolean inLayoutForScan,
            boolean hasCollectionSlots,
            boolean isProgressBar,
            boolean isContentOrCollectionView) {
        return !inLayoutForScan && hasCollectionSlots && !isProgressBar && isContentOrCollectionView;
    }

    static long remainingCollectionFollowUpHorizonMs(long[] delays, int nextIndex) {
        if (delays == null || nextIndex >= delays.length) return 0L;
        long total = 0L;
        for (int i = Math.max(0, nextIndex); i < delays.length; i++) {
            total += Math.max(0L, delays[i]);
        }
        return total;
    }

    static long[] selectCollectionFollowUpSchedule(
            long[] activeDelays,
            int activeNextIndex,
            long[] candidateDelays,
            boolean restartFromEvent) {
        if (candidateDelays == null || candidateDelays.length == 0) return null;
        long activeRemaining = remainingCollectionFollowUpHorizonMs(activeDelays, activeNextIndex);
        if (activeRemaining <= 0L) return candidateDelays;
        if (!restartFromEvent) return null;
        long candidateHorizon = remainingCollectionFollowUpHorizonMs(candidateDelays, 0);
        return candidateHorizon >= activeRemaining ? candidateDelays : activeDelays;
    }

    private boolean inLayoutForScan;

    HostedView createHostedView(Context hostContext) {
        return new HostedView(new WidgetClickContext(hostContext));
    }

    final class HostedView extends AppWidgetHostView {
        private String layout = "";
        private long revision;
        private String lastCollectionSignature = "";
        private boolean collectionSyncPending;
        private long[] activeFollowUpDelays;
        private int followUpNextIndex;
        private final Runnable collectionSyncRunnable = this::runCollectionSync;
        private final Runnable collectionFollowUpRunnable = this::runCollectionFollowUpStep;

        HostedView(Context context) {
            super(context);
            setPadding(0, 0, 0, 0);
        }

        @Override public void updateAppWidget(RemoteViews views) {
            long receivedAt = System.currentTimeMillis();
            super.updateAppWidget(views);
            layout = layoutName(views);
            revision++;
            if (config.hasCollectionSlots()) {
                scheduleCollectionSync();
                scheduleCollectionFollowUp(COLLECTION_UPDATE_SYNC_DELAYS_MS, true);
            }
            Card card = cards.get(getAppWidgetId());
            if (card != null && card.view == this) {
                long receivedElapsed = SystemClock.elapsedRealtime();
                if (refresh == null && !isConfiguring() && !immediateParsePolicy.getAsBoolean()) {
                    card.readingDirty = true;
                    card.dirtyReceivedAt = receivedAt;
                    card.dirtyReceivedElapsed = receivedElapsed;
                    return;
                }
                var push = recordReading(card, receivedAt, receivedElapsed, views != null);
                if (push != null && statusPushListener != null) statusPushListener.accept(push);
                // The visible host may need a layout pass before its new buttons have bounds.
                main.post(() -> onChange.accept(card.id));
            }
        }

        @Override public void requestLayout() {
            super.requestLayout();
            if (!inLayoutForScan && config.hasCollectionSlots()) {
                scheduleCollectionSync();
                scheduleCollectionFollowUp(COLLECTION_UPDATE_SYNC_DELAYS_MS, false);
            }
        }

        @Override public void onDescendantInvalidated(View child, View target) {
            super.onDescendantInvalidated(child, target);
            boolean isProgressBar = target instanceof ProgressBar;
            boolean isContentOrCollection = target instanceof ImageView
                    || target instanceof TextView
                    || target instanceof AdapterView<?>;
            if (shouldSyncCollectionOnDescendantInvalidated(
                    inLayoutForScan, config.hasCollectionSlots(), isProgressBar, isContentOrCollection)) {
                scheduleCollectionSync();
            }
        }

        void scheduleCollectionFollowUp(long[] candidateDelays, boolean restartFromEvent) {
            if (!config.hasCollectionSlots()) return;
            long[] chosen = selectCollectionFollowUpSchedule(
                    activeFollowUpDelays, followUpNextIndex, candidateDelays, restartFromEvent);
            if (chosen == null) return;
            main.removeCallbacks(collectionFollowUpRunnable);
            activeFollowUpDelays = chosen;
            followUpNextIndex = 0;
            armNextCollectionFollowUp();
        }

        private void armNextCollectionFollowUp() {
            if (activeFollowUpDelays == null || followUpNextIndex >= activeFollowUpDelays.length) {
                activeFollowUpDelays = null;
                followUpNextIndex = 0;
                return;
            }
            long delayMs = activeFollowUpDelays[followUpNextIndex++];
            main.postDelayed(collectionFollowUpRunnable, delayMs);
        }

        private void runCollectionFollowUpStep() {
            Card card = cards.get(getAppWidgetId());
            if (card == null || card.view != this) {
                activeFollowUpDelays = null;
                followUpNextIndex = 0;
                return;
            }
            syncCollectionState(card);
            armNextCollectionFollowUp();
        }

        void cancelCollectionSync() {
            collectionSyncPending = false;
            activeFollowUpDelays = null;
            followUpNextIndex = 0;
            main.removeCallbacks(collectionSyncRunnable);
            main.removeCallbacks(collectionFollowUpRunnable);
        }

        private void scheduleCollectionSync() {
            if (collectionSyncPending) return;
            collectionSyncPending = true;
            main.post(collectionSyncRunnable);
        }

        private void runCollectionSync() {
            collectionSyncPending = false;
            Card card = cards.get(getAppWidgetId());
            if (card == null || card.view != this) return;
            syncCollectionState(card);
        }

        private void syncCollectionState(Card card) {
            if (!hasNormalLayout(card)) return;
            layoutForScan(card);
            String signature = tree.collectionStateSignature(this);
            if (signature.equals(lastCollectionSignature)) return;
            lastCollectionSignature = signature;
            revision++;
            long now = System.currentTimeMillis();
            long nowElapsed = SystemClock.elapsedRealtime();
            if (refresh == null && !isConfiguring() && !immediateParsePolicy.getAsBoolean()) {
                card.readingDirty = true;
                card.dirtyReceivedAt = now;
                card.dirtyReceivedElapsed = nowElapsed;
                return;
            }
            var push = recordReading(card, now, nowElapsed, false);
            if (push != null && statusPushListener != null) statusPushListener.accept(push);
            onChange.accept(card.id);
        }
    }

    interface ExecutionProbeListener {
        void onStaticControlSlotsProbed(
                Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> probedSlots,
                boolean packageHasOnlyWidgetReceivers);

        void onRuntimeControlClickTargetObserved(
                CarAction action,
                ForegroundLaunchPolicy.ClickTargetKind clickKind);
    }

    private ExecutionProbeListener executionProbeListener;
    private CarAction activeClickingAction;
    private Boolean cachedOnlyWidgetReceivers;

    void setExecutionProbeListener(ExecutionProbeListener listener) {
        this.executionProbeListener = listener;
    }

    private boolean allowForegroundLaunchClick;
    private boolean suppressDirectActivityClick;
    private volatile boolean sawActivityIntentSender;
    private volatile boolean observedActivityRedirectInSession;
    private volatile ForegroundLaunchPolicy.ClickTargetKind lastClickTargetKind =
            ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT;

    static boolean shouldRecordActivityRedirect(ForegroundLaunchPolicy.ClickTargetKind kind) {
        return kind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY;
    }

    private void recordObservedClickTarget(ForegroundLaunchPolicy.ClickTargetKind kind) {
        lastClickTargetKind = kind;
        if (shouldRecordActivityRedirect(kind)) {
            sawActivityIntentSender = true;
            observedActivityRedirectInSession = true;
        }
        ExecutionProbeListener listener = executionProbeListener;
        CarAction observedAction = activeClickingAction;
        if (listener != null
                && observedAction != null
                && kind != null
                && kind != ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN) {
            listener.onRuntimeControlClickTargetObserved(observedAction, kind);
        }
    }

    boolean sawActivityIntentSender() {
        return sawActivityIntentSender;
    }

    boolean observedActivityRedirectInSession() {
        return observedActivityRedirectInSession;
    }

    ForegroundLaunchPolicy.ClickTargetKind lastClickTargetKind() {
        return lastClickTargetKind;
    }

    boolean boundForJump(int cardId) {
        try {
            Card selected = primary();
            if (selected == null || selected.id != cardId) return false;
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(cardId);
            return info != null && providerName.equals(info.provider)
                    && android.os.Process.myUserHandle().equals(info.getProfile());
        } catch (RuntimeException unavailable) { return false; }
    }

    // Scoped to one synchronous widget call. Never replace the live host or its listener.
    private JumpRelayActivity jumpCaller;

    <T> T withJumpCaller(JumpRelayActivity caller, java.util.function.Supplier<T> click) {
        if (caller == null) return click.get();
        if (!caller.canLaunch()) throw new IllegalStateException("Inactive display");
        JumpRelayActivity previous = jumpCaller;
        jumpCaller = caller;
        try { return click.get(); }
        finally { jumpCaller = previous; }
    }

    private Bundle jumpOptions(Bundle existing) {
        if (!jumpCaller.canLaunch()) throw new IllegalStateException("Inactive display");
        Bundle options = new Bundle(existing == null ? Bundle.EMPTY : existing);
        options.putAll(android.app.ActivityOptions.makeBasic()
                .setLaunchDisplayId(jumpCaller.displayId()).toBundle());
        return ForegroundLaunchPolicy.mergeBackgroundActivityLaunchOptions(options);
    }

    private final class WidgetClickContext extends ContextWrapper {
        WidgetClickContext(Context base) {
            super(base);
        }

        @Override public void startActivity(Intent intent) {
            recordObservedClickTarget(ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY);
            if (jumpCaller != null) {
                jumpCaller.startActivity(intent, jumpOptions(null));
                return;
            }
            if (suppressDirectActivityClick) {
                return;
            }
            if (allowForegroundLaunchClick) {
                Bundle bal = ForegroundLaunchPolicy.backgroundActivityLaunchOptions();
                if (bal != null) {
                    super.startActivity(intent, bal);
                    return;
                }
            }
            super.startActivity(intent);
        }

        @Override public void startActivity(Intent intent, Bundle options) {
            recordObservedClickTarget(ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY);
            if (jumpCaller != null) {
                jumpCaller.startActivity(intent, jumpOptions(options));
                return;
            }
            if (suppressDirectActivityClick) {
                return;
            }
            super.startActivity(intent, allowForegroundLaunchClick
                    ? ForegroundLaunchPolicy.mergeBackgroundActivityLaunchOptions(options)
                    : options);
        }

        @Override public void startIntentSender(IntentSender intent, Intent fillInIntent,
                                                int flagsMask, int flagsValues, int extraFlags)
                throws IntentSender.SendIntentException {
            ForegroundLaunchPolicy.ClickTargetKind targetKind = ForegroundLaunchPolicy.classifyIntentSender(intent);
            recordObservedClickTarget(targetKind);
            if (jumpCaller != null) {
                jumpCaller.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, jumpOptions(null));
                return;
            }
            if (suppressDirectActivityClick && targetKind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY) {
                return;
            }
            if (allowForegroundLaunchClick) {
                Bundle bal = ForegroundLaunchPolicy.backgroundActivityLaunchOptions();
                if (bal != null) {
                    super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, bal);
                    return;
                }
            }
            super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags);
        }

        @Override public void startIntentSender(IntentSender intent, Intent fillInIntent,
                                                int flagsMask, int flagsValues, int extraFlags,
                                                Bundle options)
                throws IntentSender.SendIntentException {
            ForegroundLaunchPolicy.ClickTargetKind targetKind = ForegroundLaunchPolicy.classifyIntentSender(intent);
            recordObservedClickTarget(targetKind);
            if (jumpCaller != null) {
                jumpCaller.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, jumpOptions(options));
                return;
            }
            if (suppressDirectActivityClick && targetKind == ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY) {
                return;
            }
            super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags,
                    allowForegroundLaunchClick
                            ? ForegroundLaunchPolicy.mergeBackgroundActivityLaunchOptions(options)
                            : options);
        }
    }

    private BooleanSupplier immediateParsePolicy = () -> true;

    void setImmediateParsePolicy(BooleanSupplier policy) {
        immediateParsePolicy = policy == null ? () -> true : policy;
    }

    boolean hasDirtyPrimaryReading() {
        int primaryId = selectPrimaryCardId(
                cards.keySet(), preferredPrimaryCardId, requireExplicitPrimaryCard, reservedSiblingCardIds);
        Card card = primaryId == AppWidgetManager.INVALID_APPWIDGET_ID ? null : cards.get(primaryId);
        return card != null && card.readingDirty;
    }

    boolean flushDirtyReadings() {
        boolean flushedAny = false;
        for (Card card : cards.values()) {
            if (card.readingDirty) {
                flushDirtyReading(card);
                flushedAny = true;
            }
        }
        return flushedAny;
    }

    private void flushDirtyReading(Card card) {
        if (card == null || !card.readingDirty) return;
        long receivedAt = card.dirtyReceivedAt;
        long receivedElapsed = card.dirtyReceivedElapsed;
        card.readingDirty = false;
        card.dirtyReceivedAt = 0L;
        card.dirtyReceivedElapsed = -1L;
        var push = recordReading(card, receivedAt, receivedElapsed, false);
        if (push != null && statusPushListener != null) statusPushListener.accept(push);
    }

    void setStatusPushListener(Consumer<StatusPush> listener) {
        statusPushListener = listener;
    }

    AppWidgetProviderInfo cardProviderInfo(Card card) {
        return card == null ? null : manager.getAppWidgetInfo(card.id);
    }

    WidgetSnapshotDumper.EnvMeta captureSnapshotEnv() {
        return WidgetSnapshotDumper.captureEnv(context, widthDp(), heightDp);
    }

    WidgetSnapshotDumper.FrameSnapshot captureSnapshotFrame(Card card, String label, byte[] salt) {
        if (card == null) return null;
        layoutForScan(card);
        boolean night = (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return WidgetSnapshotDumper.captureViewFrame(
                card.view, label, card.view.layout, card.view.revision, night, salt);
    }

    void setListening(boolean active) {
        if (active == listening) return;
        listening = active;
        if (active) {
            restore();
            host.startListening();
            Card current = primary();
            if (current != null && current.view.layout.isEmpty()) {
                AppWidgetProviderInfo info = manager.getAppWidgetInfo(current.id);
                if (info != null && providerName.equals(info.provider)) {
                    reloadCardView(current, info);
                    onChange.accept(current.id);
                }
            }
        } else {
            for (Card card : cards.values()) {
                card.view.cancelCollectionSync();
                card.clearObservedSlotBadges();
                card.lockReadingSignature = "";
            }
            host.stopListening();
        }
    }

    @Override public BrandConfig config() { return config; }

    @Override public boolean probe() {
        return provider() != null;
    }

    Collection<Card> cards() {
        flushDirtyReadings();
        return Collections.unmodifiableCollection(cards.values());
    }

    int allocate(Activity activity) {
        AppWidgetProviderInfo info = provider();
        if (info == null || (!allowAdditionalCardBind && primary() != null)) return AppWidgetManager.INVALID_APPWIDGET_ID;
        int id = host.allocateAppWidgetId();
        Bundle options = widgetOptions();
        if (manager.bindAppWidgetIdIfAllowed(id, info.provider, options)) {
            finishBind(id);
            return AppWidgetManager.INVALID_APPWIDGET_ID;
        }
        Intent intent = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options);
        try {
            activity.startActivityForResult(intent, BIND_REQUEST);
            return id;
        } catch (RuntimeException unavailable) {
            host.deleteAppWidgetId(id);
            throw unavailable;
        }
    }

    boolean finishBind(int id) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info == null || !providerName.equals(info.provider)) {
            host.deleteAppWidgetId(id);
            return false;
        }
        if (cards.containsKey(id)) return false;
        if (!allowAdditionalCardBind && primary() != null) {
            host.deleteAppWidgetId(id);
            return false;
        }
        allowAdditionalCardBind = false;
        preferredPrimaryCardId = id;
        requireExplicitPrimaryCard = true;
        wearCache.clear(id);
        addCard(id, info, new ArrayList<>());
        // On first bind the system may have dropped the previously empty host.
        // Register again now that createView has populated its widget ID list.
        if (listening) host.startListening();
        Card bound = cards.get(id);
        if (bound != null && !needsConfiguration(bound) && !showsUnavailable(bound)
                && (isLayoutPending(bound) || showsSetup(bound))) {
            requestProviderWidgetUpdate(bound);
        }
        persist();
        onChange.accept(id);
        return true;
    }

    void cancelBind(int id) {
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID && !cards.containsKey(id)) {
            host.deleteAppWidgetId(id);
        }
    }

    void remove(int id) {
        if (!forget(id)) return;
        host.deleteAppWidgetId(id);
    }

    private boolean forget(int id) {
        if (configureSession.widgetId() == id) configureSession.clear();
        Card removed = cards.remove(id);
        if (removed == null) return false;
        removed.view.cancelCollectionSync();
        observedActivityRedirectInSession = false;
        wearCache.clear(id);
        if (refresh != null && refresh.card == removed) finishRefresh("blocked", "车况卡片已移除");
        persist();
        onChange.accept(id);
        return true;
    }

    boolean isConfiguring() {
        return configureSession.isActive(SystemClock.elapsedRealtime());
    }

    void saveConfigureState(Bundle state) {
        if (state == null || !isConfiguring()) return;
        state.putInt(STATE_CONFIGURE_ID, configureSession.widgetId());
        state.putBoolean(STATE_CONFIGURE_PAUSED, configureSession.pausedSinceLaunch());
        state.putLong(STATE_CONFIGURE_DEADLINE, configureSession.deadlineElapsedMs());
    }

    void restoreConfigureState(Bundle state) {
        if (state == null || !state.containsKey(STATE_CONFIGURE_ID)) return;
        configureSession.restore(
                state.getInt(STATE_CONFIGURE_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
                state.getBoolean(STATE_CONFIGURE_PAUSED, false),
                state.getLong(STATE_CONFIGURE_DEADLINE, 0L),
                SystemClock.elapsedRealtime());
    }

    void onHostPaused() {
        hostPausedSinceResume = true;
        configureSession.onHostPaused();
    }

    boolean onConfigureActivityResult(int resultCode) {
        int completedId = configureSession.onActivityResult(resultCode, SystemClock.elapsedRealtime());
        if (completedId == AppWidgetManager.INVALID_APPWIDGET_ID) return false;
        completeConfiguration(completedId);
        return true;
    }

    boolean onHostResumed() {
        boolean wasPaused = hostPausedSinceResume;
        hostPausedSinceResume = false;
        long nowElapsed = SystemClock.elapsedRealtime();
        int completedId = configureSession.onHostResumed(nowElapsed);
        if (completedId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            completeConfiguration(completedId);
            return true;
        }
        Card current = primary();
        if (current != null && WidgetConfigurationPolicy.shouldRefreshSetupCardOnResume(
                wasPaused, true, needsConfiguration(current), showsUnavailable(current),
                showsSetup(current), isLayoutPending(current),
                lastSetupProviderNudgeElapsed, nowElapsed)) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(current.id);
            if (info != null && providerName.equals(info.provider)) {
                reloadCardView(current, info);
                Card reloaded = primary();
                if (reloaded != null && !needsConfiguration(reloaded) && !showsUnavailable(reloaded)
                        && (isLayoutPending(reloaded) || showsSetup(reloaded))) {
                    requestProviderWidgetUpdate(reloaded);
                }
                return true;
            }
        }
        return false;
    }

    boolean hasSystemConfigure(int id) {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return false;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        return info != null && providerName.equals(info.provider) && info.configure != null;
    }

    boolean hasSystemConfigure(Card card) {
        return card != null && cards.get(card.id) == card && hasSystemConfigure(card.id);
    }

    boolean canConfigure(Card card) {
        if (card == null || card != primary()) return false;
        if (hasSystemConfigure(card)) return true;
        if (!hasNormalLayout(card)) return false;
        layoutForScan(card);
        return tree.settingsButton(card.view) != null;
    }

    private boolean hasConfiguredTelemetry(Card card) {
        if (card == null) return false;
        if (hasNormalLayout(card) && !showsSetup(card)) {
            return card.latest.updatedAt() > 0L || !card.lastMapped.isEmpty() || wearCache.read(card.id) != null;
        }
        return isLayoutPending(card) && wearCache.read(card.id) != null;
    }

    boolean needsConfiguration(Card card) {
        return card != null && card == primary()
                && WidgetConfigurationPolicy.needsConfiguration(
                        true,
                        hasSystemConfigure(card),
                        card.validReading,
                        hasConfiguredTelemetry(card),
                        showsUnavailable(card),
                        hasNormalLayout(card) && effectiveCardLoading(card));
    }

    private static Bundle configureActivityOptions() {
        return ForegroundLaunchPolicy.backgroundActivityLaunchOptions();
    }

    boolean configure(Activity activity, Card card) {
        if (activity == null || card == null || card != primary()) return false;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(card.id);
        if (info == null || !providerName.equals(info.provider)) return false;
        if (info.configure != null) {
            recheckAfterConfiguration();
            configureSession.start(card.id, SystemClock.elapsedRealtime());
            if (context.getApplicationContext() instanceof GarageApp garage) {
                garage.updateWidgetListening();
            }
            Bundle launchOptions = configureActivityOptions();
            try {
                host.startAppWidgetConfigureActivityForResult(
                        activity, card.id, 0, CONFIGURE_REQUEST, launchOptions);
                return true;
            } catch (RuntimeException primaryFailure) {
                try {
                    Intent fallback = new Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                            .setComponent(info.configure)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, card.id);
                    activity.startActivityForResult(fallback, CONFIGURE_REQUEST, launchOptions);
                    return true;
                } catch (RuntimeException fallbackFailure) {
                    configureSession.clear();
                    if (context.getApplicationContext() instanceof GarageApp garage) {
                        garage.updateWidgetListening();
                        garage.note("小组件配置页打开失败",
                                config.appName + "未能打开小组件配置页", true);
                    }
                    return false;
                }
            }
        }
        if (!hasNormalLayout(card)) return false;
        layoutForScan(card);
        View settings = tree.settingsButton(card.view);
        if (settings == null || !performWidgetClick(settings, true)) return false;
        recheckAfterConfiguration();
        return true;
    }

    private void completeConfiguration(int id) {
        if (context.getApplicationContext() instanceof GarageApp garage) {
            garage.updateWidgetListening();
        }
        Card card = cards.get(id);
        if (card == null) return;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info == null || !providerName.equals(info.provider)) return;
        if (listening) host.startListening();
        try {
            manager.updateAppWidgetOptions(id, widgetOptions());
        } catch (RuntimeException ignored) {
            // System service may reject options updates during transient provider restarts.
        }
        reloadCardView(card, info);
        onChange.accept(id);
        main.postDelayed(() -> {
            Card current = cards.get(id);
            if (current == null) return;
            if (current.view.layout.isEmpty()) {
                AppWidgetProviderInfo latestInfo = manager.getAppWidgetInfo(id);
                if (latestInfo != null && providerName.equals(latestInfo.provider)) {
                    reloadCardView(current, latestInfo);
                }
            } else {
                layoutForScan(current);
                recordReading(current, System.currentTimeMillis());
            }
            onChange.accept(id);
        }, 1_200L);
    }

    void recheckAfterConfiguration() {
        observedActivityRedirectInSession = false;
        Card card = primary();
        if (card != null) {
            card.plug.observe(null, SystemClock.elapsedRealtime());
            wearCache.clear(card.id);
            card.latest = VehicleStatus.EMPTY;
            card.validReading = false;
            card.readingDirty = false;
            card.dirtyReceivedAt = 0L;
            card.dirtyReceivedElapsed = -1L;
            card.confirmReadingAt(0L);
            card.lastLockTarget = null;
            card.clearObservedSlotBadges();
            card.lockReadingSignature = "";
            card.lastMapped = Map.of();
            card.lastDroppedDuplicateLockSlots = Collections.emptySet();
            card.overlaySettleUntilElapsed = 0L;
            card.slotDispatchSettle.clear();
            card.clearAllSlotLoadingTracking();
            for (LynkWidgets.SlotHistory slot : card.lynkSlots.values()) slot.label = "";
            card.clearImages();
        }
        cancelRefresh("卡片配置正在重新核对");
        onChange.accept(AppWidgetManager.INVALID_APPWIDGET_ID);
    }

    private boolean showsModelUnavailable(Card card) {
        return hasNormalLayout(card) && tree.showsModelUnavailable(card.view);
    }

    boolean showsSetup(Card card) {
        return cards.get(card.id) == card && !showsModelUnavailable(card)
                && (card.view.layout.equals(config.setupLayout)
                        || hasNormalLayout(card) && tree.showsGuest(card.view));
    }

    boolean showsUnavailable(Card card) {
        return cards.get(card.id) == card
                && (card.view.layout.equals(config.unavailableLayout) || showsModelUnavailable(card));
    }

    String layoutName(Card card) {
        return card == null || card.view == null || card.view.layout == null ? "" : card.view.layout;
    }

    WidgetTree.ButtonScan scanButtons(Card card) {
        if (!hasNormalLayout(card)) return WidgetTree.ButtonScan.EMPTY;
        String version = providerVersion();
        if (version == null) return WidgetTree.ButtonScan.EMPTY;
        layoutForScan(card);
        WidgetTree.ButtonScan scan = tree.scanButtons(card.view, version, card.validReading, icons);
        card.lastDroppedDuplicateLockSlots = scan.droppedDuplicateLockSlots();
        return scan;
    }

    List<WidgetTree.Button> buttons(Card card) {
        return scanButtons(card).buttons();
    }

    Set<String> droppedDuplicateLockSlots(Card card) {
        if (card == null
                || !hasNormalLayout(card)
                || !card.validReading
                || showsSetup(card)
                || showsUnavailable(card)
                || effectiveCardLoading(card)
                || tree.confirmationVisible(card.view)) {
            return Collections.emptySet();
        }
        return card.lastDroppedDuplicateLockSlots == null
                ? Collections.emptySet()
                : card.lastDroppedDuplicateLockSlots;
    }

    boolean hasDroppedDuplicateLockIcons(Card card) {
        return !droppedDuplicateLockSlots(card).isEmpty();
    }

    boolean bindButton(Card card, WidgetTree.Button original, String action, String lockState) {
        if (card != primary()) return false;
        WidgetTree.Button current = null;
        for (WidgetTree.Button button : buttons(card)) {
            if (button.slot().equals(original.slot()) && button.fingerprint().equals(original.fingerprint())) {
                current = button;
                break;
            }
        }
        if (current == null || !current.role().isEmpty() || current.match() != null || config.recognizedIconsOnly()) return false;
        String fingerprint = current.fingerprint();
        if (config.slotMode == BrandConfig.SlotMode.CONFIGURABLE) {
            Binding replacement = null;
            if (!action.isEmpty()) {
                String[] evidence = lockState.split(":", -1);
                Binding neutral = LynkWidgets.binding(current);
                if (neutral == null || evidence.length != 2 || !LynkMark.CATEGORIES.contains(evidence[0])) return false;
                replacement = new Binding(current.slot(), fingerprint, neutral.action(), "",
                        new LynkMark(current.slot(), fingerprint, current.label(), evidence[0], evidence[1]));
            }
            card.bindings.removeIf(binding -> binding.slot().equals(original.slot()));
            if (replacement != null) card.bindings.add(replacement);
            LynkWidgets.SlotHistory history = card.lynkSlots.get(original.slot());
            if (history != null) {
                history.label = "";
                history.markInvalidatedAt = -1;
            }
            persist();
            onChange.accept(card.id);
            return true;
        }
        card.bindings.removeIf(binding -> binding.slot.equals(original.slot())
                && (action.isEmpty() || binding.fingerprint.equals(fingerprint) || !binding.action.equals(action)));
        if (!action.isEmpty()) {
            card.bindings.add(new Binding(original.slot(), fingerprint, action, lockState));
        }
        persist();
        onChange.accept(card.id);
        return true;
    }

    boolean vehiclePluggedIn() {
        Card card = primary();
        if (card == null) return false;
        // A ViewFlipper can change pages without a RemoteViews update.
        boolean readable = card.validReading && hasNormalLayout(card) && !effectiveCardLoading(card);
        return card.plug.observe(readable ? tree.plugObservation(card.view) : null, SystemClock.elapsedRealtime());
    }

    PowerOffDepartureGuard.DoorReading departureDoors(long wall) {
        Card card = primary();
        if (card == null) return PowerOffDepartureGuard.DoorReading.UNKNOWN;
        String warning = tree.visibleDoorWarning(card.view);
        boolean usable = card.validReading && hasNormalLayout(card) && !effectiveCardLoading(card)
                && !tree.confirmationVisible(card.view) && !showsUnavailable(card)
                && card.latest.updatedAt() > 0L && card.latest.updatedAt() <= wall;
        // Loading panels, stale cached text and a carousel rotation cannot prove a previous warning cleared.
        long observedAt = usable ? freshLockObservedAt(card, wall) : 0L;
        String text = warning.isEmpty() ? card.latest.motion() : warning;
        return new PowerOffDepartureGuard.DoorReading(text, observedAt > wall ? 0L : observedAt);
    }

    @Override public VehicleStatus read() {
        Card card = primary();
        return card == null || config.external() && (!hasNormalLayout(card) || !card.validReading) ? VehicleStatus.EMPTY : card.latest;
    }

    CarImage.Packaged carImage() {
        if (tree.disablesVehicleImage()) return null;
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || effectiveCardLoading(card)
                || config == BrandConfig.ZEEKR && !card.validReading) return null;
        if (card.carImageRevision != card.view.revision) {
            layoutForScan(card);
            var view = tree.vehicleImage(card.view);
            CarImage.ExtractionResult result = CarImage.extractResult(view);
            if (result.packaged() != null) {
                String previousCanonical = card.canonicalCarKeyHash;
                Set<String> previousCompatible = card.compatibleCarKeyHashes;
                String nextCanonical = result.canonicalKeyHash() == null || result.canonicalKeyHash().isEmpty()
                        ? result.packaged().hash() : result.canonicalKeyHash();
                Set<String> freshCompatible = result.compatibleKeyHashes() == null || result.compatibleKeyHashes().isEmpty()
                        ? Set.of(nextCanonical) : result.compatibleKeyHashes();
                boolean preserveStateRenderHistory = !showsSetup(card)
                        && !showsUnavailable(card)
                        && card.isWithinControlStateRenderWindow(
                                SystemClock.elapsedRealtime(), officialCardVehicleName());
                card.carImage = result.packaged();
                card.liteCarImage = result.litePackaged();
                card.headlightCropCarImage = null;
                card.headlightCropSourceHash = "";
                card.canonicalCarKeyHash = nextCanonical;
                card.compatibleCarKeyHashes = preserveStateRenderHistory
                        ? mergeCompatibleStateRenderHashes(
                                previousCompatible, previousCanonical, freshCompatible, MAX_STATE_RENDER_COMPATIBLE_HASHES)
                        : freshCompatible;
                card.carImageRejected = false;
                card.carImageRevision = card.view.revision;
                card.carImageCache.remember(result.packaged());
                if (result.litePackaged() != null) {
                    card.carImageCache.remember(result.litePackaged());
                }
            } else if (result.rejectedBackdrop()) {
                card.carImage = null;
                card.liteCarImage = null;
                card.headlightCropCarImage = null;
                card.headlightCropSourceHash = "";
                card.canonicalCarKeyHash = "";
                card.compatibleCarKeyHashes = Set.of();
                card.clearControlStateRenderWindow();
                card.carImageRejected = true;
                card.carImageRevision = card.view.revision;
            }
        }
        return card.carImage;
    }

    CarImage.Packaged carImageForWear(boolean velaLiteSession) {
        CarImage.Packaged standard = carImage();
        if (!velaLiteSession) return standard;
        Card card = primary();
        return CarImage.resolveWearCarImage(standard, card == null ? null : card.liteCarImage, true);
    }

    CarImage.Packaged headlightCropForWear() {
        CarImage.Packaged standard = carImage();
        Card card = primary();
        if (standard == null || card == null) return null;
        if (!standard.hash().equals(card.headlightCropSourceHash)) {
            card.headlightCropCarImage = CarImage.packageCapsuleHeadlightFromPackaged(standard);
            card.headlightCropSourceHash = standard.hash();
            if (card.headlightCropCarImage != null) {
                card.carImageCache.remember(card.headlightCropCarImage);
            }
        }
        return card.headlightCropCarImage;
    }

    CarImage.Packaged retainedDisplayCarImage() {
        CarImage.Packaged live = carImage();
        if (live != null) return live;
        if (tree.disablesVehicleImage()) return null;
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || card.carImageRejected
                || showsSetup(card) || showsUnavailable(card)) {
            return null;
        }
        return card.carImage;
    }

    boolean isPrimaryCarImageRefreshing() {
        if (tree.disablesVehicleImage()) return false;
        Card card = primary();
        if (card == null || card.carImageRejected || showsSetup(card) || showsUnavailable(card)) {
            return false;
        }
        return (refresh != null && refresh.card == card)
                || !hasNormalLayout(card)
                || effectiveCardLoading(card)
                || (config == BrandConfig.ZEEKR && !card.validReading);
    }

    boolean currentCardDisablesCarImage() {
        if (tree.disablesVehicleImage()) return true;
        Card card = primary();
        return card != null && hasNormalLayout(card) && card.carImageRevision == card.view.revision && card.carImageRejected;
    }

    CarImage.Packaged carImage(String hash) {
        Card card = primary();
        return card == null ? null : card.carImageCache.get(hash);
    }

    Map<String, CarImage.Packaged> controlIcons(Map<CarAction, Control> controls, Boolean themeDay) {
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || effectiveCardLoading(card) || controls == null || controls.isEmpty()) {
            return Map.of();
        }
        if (card.controlIconsRevision == card.view.revision
                && java.util.Objects.equals(card.controlIconsDay, themeDay)) {
            return card.controlIcons;
        }
        layoutForScan(card);
        Map<String, CarImage.Packaged> extracted = new LinkedHashMap<>();
        List<WidgetTree.Button> buttons = buttons(card);
        for (Map.Entry<CarAction, Control> entry : controls.entrySet()) {
            Target target = entry.getValue().target();
            WidgetTree.Button button = target == null ? null : findButton(buttons, target);
            View iconView = button == null ? null : button.iconView();
            if (iconView == null) continue;
            CarImage.Packaged icon = ControlIcons.extract(iconView, themeDay);
            if (icon == null) continue;
            extracted.put(entry.getKey().id, icon);
            card.controlIconCache.remember(icon);
        }
        card.controlIcons = extracted.isEmpty() ? Map.of() : Collections.unmodifiableMap(extracted);
        card.controlIconsRevision = card.view.revision;
        card.controlIconsDay = themeDay;
        return card.controlIcons;
    }

    Map<String, CarImage.Packaged> retainedDisplayControlIcons(
            Map<CarAction, Control> controls, Boolean themeDay) {
        Map<String, CarImage.Packaged> live = controlIcons(controls, themeDay);
        if (!live.isEmpty()) return live;
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) {
            return Map.of();
        }
        if (!effectiveCardLoading(card) && config.ownerButtons != null && !tree.showsGuest(card.view)) {
            if (card.controlIconsRevision == card.view.revision
                    && java.util.Objects.equals(card.controlIconsDay, themeDay)
                    && !card.controlIcons.isEmpty()) {
                return card.controlIcons;
            }
            layoutForScan(card);
            Map<String, CarImage.Packaged> ownerExtracted = new LinkedHashMap<>();
            for (WidgetTree.Button button : buttons(card)) {
                if (!button.role().isEmpty() || button.match() == null || button.iconView() == null) {
                    continue;
                }
                String actionId = button.match().action().id;
                if (ownerExtracted.containsKey(actionId)) continue;
                CarImage.Packaged icon = ControlIcons.extract(button.iconView(), themeDay);
                if (icon != null) ownerExtracted.put(actionId, icon);
            }
            if (!ownerExtracted.isEmpty()) {
                return Collections.unmodifiableMap(ownerExtracted);
            }
        }
        if (!card.controlIcons.isEmpty() && java.util.Objects.equals(card.controlIconsDay, themeDay)) {
            return card.controlIcons;
        }
        return Map.of();
    }

    Map<String, CarImage.Packaged> retainedDisplayControlIconsReuseTheme(Map<CarAction, Control> controls) {
        Card card = primary();
        Boolean cachedThemeDay = (card != null && card.controlIconsDay != null) ? card.controlIconsDay : Boolean.FALSE;
        return retainedDisplayControlIcons(controls, cachedThemeDay);
    }

    CarImage.Packaged controlIcon(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        Card card = primary();
        return card == null ? null : card.controlIconCache.get(hash);
    }

    boolean wearRefreshTimedOut() {
        Card card = primary();
        return card != null && card.refreshTimedOut;
    }

    JSONObject cachedWearReading(boolean refreshFailed) {
        Card card = primary();
        if (card == null || showsSetup(card) || showsUnavailable(card) || hasOfficialConfirmation()) return null;
        if (!refreshFailed && !card.refreshTimedOut && card.validReading && !effectiveCardLoading(card)) return null;
        return wearCache.read(card.id);
    }

    boolean showsLastReading() {
        Card card = primary();
        return card != null && !card.validReading && card.latest.updatedAt() != 0;
    }

    boolean hasValidReading(int cardId) {
        Card card = primary();
        return card != null && card.id == cardId && card.validReading;
    }

    String invalidReadingReason() {
        Card card = primary();
        if (card == null || hasValidReading(card.id)) return "";
        if (showsUnavailable(card)) return "unavailable_layout";
        if (card.view.layout != null && card.view.layout.equals(config.setupLayout)) return "setup_layout";
        if (config.external() && !config.pack.matchesInstalled(context.getPackageManager())) {
            return "official_app_" + config.pack.officialState(context.getPackageManager())
                    .status().name().toLowerCase(Locale.ROOT);
        }
        if (!hasNormalLayout(card)) {
            String legacyReason = WidgetConfigurationPolicy.unsupportedLegacyCardReason(
                    config.id, card.view.layout);
            if (!legacyReason.isEmpty()) return legacyReason;
            return card.view.layout == null || card.view.layout.isEmpty()
                    ? "layout_pending" : "layout_mismatch:" + card.view.layout;
        }
        layoutForScan(card);
        return tree.diagnoseInvalidReading(card.view, System.currentTimeMillis(),
                ZoneId.systemDefault(), card.latest.updatedAt(), providerVersion(), icons);
    }

    Card primary() {
        if (cards.isEmpty()) return null;
        int selectedId = selectPrimaryCardId(
                cards.keySet(), preferredPrimaryCardId, requireExplicitPrimaryCard, reservedSiblingCardIds);
        if (selectedId == AppWidgetManager.INVALID_APPWIDGET_ID) return null;
        Card card = cards.get(selectedId);
        if (card == null) return null;
        flushDirtyReading(card);
        return card;
    }

    private boolean hasNormalLayout(Card card) {
        return cards.get(card.id) == card && (config.external()
                ? config.pack.matchesLayout(card.view.layout) && config.pack.matchesInstalled(context.getPackageManager())
                : config.normalLayout.equals(card.view.layout));
    }

    boolean canReadControlConfiguration(Card card) {
        return hasNormalLayout(card) && !showsSetup(card) && !showsUnavailable(card)
                && (config.slotMode == BrandConfig.SlotMode.CONFIGURABLE || card.validReading)
                && providerVersion() != null && !effectiveCardLoading(card) && !tree.confirmationVisible(card.view);
    }

    Set<String> visibleControlSlots(Card card) {
        Set<String> slots = new HashSet<>();
        for (String slot : config.slots) {
            if (tree.slotVisible(card.view, slot)) slots.add(slot);
        }
        return slots;
    }

    static List<String> resolveDisplayControlSlots(BrandConfig config,
                                                   Set<String> visibleSlots,
                                                   Map<CarAction, Control> controls) {
        if (config == null) return List.of();
        if (!config.hasCollectionSlots() && !config.externalControl()) return config.slots;
        Set<String> active = new HashSet<>();
        if (visibleSlots != null) active.addAll(visibleSlots);
        if (controls != null) {
            for (Control control : controls.values()) {
                if (control != null) {
                    String slotKey = control.effectiveSlot();
                    if (!slotKey.isEmpty()) {
                        active.add(slotKey);
                    }
                }
            }
        }
        if (active.isEmpty()) return config.slots;
        List<String> resolved = new ArrayList<>(config.slotModels.size());
        for (BrandConfig.Slot model : config.slotModels) {
            if ((!model.isCollectionItem() && !config.externalControl()) || active.contains(model.slotKey())) {
                resolved.add(model.slotKey());
            }
        }
        return resolved.isEmpty() ? config.slots : List.copyOf(resolved);
    }

    List<String> displayControlSlots(Map<CarAction, Control> controls) {
        if (!config.hasCollectionSlots() && !config.externalControl()) return config.slots;
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) {
            return config.slots;
        }
        layoutForScan(card);
        return resolveDisplayControlSlots(config, visibleControlSlots(card), controls);
    }

    static boolean hasAnyNumericTelemetry(VehicleStatus status) {
        return status != null && (status.totalKm() != null
                || status.electricKm() != null
                || status.fuelKm() != null
                || status.electricPercent() != null
                || status.fuelPercent() != null);
    }

    static VehicleStatus preserveSameTimestampNumericTelemetryIfPresent(
            VehicleStatus previous, boolean previousValid, VehicleStatus current) {
        if (!previousValid || previous == null || current == null) return current;
        if (previous.updatedAt() <= 0L || current.updatedAt() != previous.updatedAt()) return current;
        if (!hasAnyNumericTelemetry(previous) || hasAnyNumericTelemetry(current)) return current;
        return new VehicleStatus(
                previous.totalKm(),
                previous.electricKm(),
                previous.fuelKm(),
                previous.electricPercent(),
                previous.fuelPercent(),
                current.motion(),
                current.updatedAt(),
                current.updatedLabel());
    }

    private StatusPush recordReading(Card card, long receivedAt) {
        return recordReading(card, receivedAt, -1L, false);
    }

    private StatusPush recordReading(Card card, long receivedAt, boolean providerFrame) {
        return recordReading(card, receivedAt, -1L, providerFrame);
    }

    private StatusPush recordReading(Card card, long receivedAt, long receivedElapsed, boolean providerFrame) {
        card.readingDirty = false;
        card.dirtyReceivedAt = 0L;
        card.dirtyReceivedElapsed = -1L;
        long effectiveElapsed = receivedElapsed >= 0L ? receivedElapsed : SystemClock.elapsedRealtime();
        if (card.view != null) {
            card.clearNoFrameDormancyIfAdvanced(card.view.revision);
        }
        if (showsUnavailable(card) || showsSetup(card)) {
            card.refreshTimedOut = false;
            card.plug.observe(null, SystemClock.elapsedRealtime());
            wearCache.clear(card.id);
            card.latest = VehicleStatus.EMPTY;
            card.validReading = false;
            card.confirmReadingAt(0L);
            card.lastLockTarget = null;
            card.clearObservedSlotBadges();
            card.lockReadingSignature = "";
            card.lastMapped = Map.of();
            card.lastDroppedDuplicateLockSlots = Collections.emptySet();
            card.overlaySettleUntilElapsed = 0L;
            card.clearAllSlotLoadingTracking();
            for (LynkWidgets.SlotHistory slot : card.lynkSlots.values()) slot.label = "";
            card.clearImages();
            if (refresh != null && refresh.card == card
                    && (showsUnavailable(card) || !refresh.setupBroadcastFallback)) {
                finishRefresh("blocked", "当前卡片没有可读取的车辆");
            }
            return null;
        }
        boolean normal = hasNormalLayout(card);
        boolean primaryKeyCard = card == primary() && (config == BrandConfig.GALAXY || config == BrandConfig.LYNKCO);
        if (normal && primaryKeyCard) watchPrimaryRefresh(card);
        long readingAt = receivedAt > 0L ? receivedAt : System.currentTimeMillis();
        boolean responding = refresh != null && refresh.card == card && card.view.revision > refresh.revision;
        boolean rawHeaderLoading = normal && tree.loading(card.view);
        VehicleStatus stalledLoadingUpdate = VehicleStatus.EMPTY;
        if (rawHeaderLoading) {
            card.plug.observe(null, SystemClock.elapsedRealtime());
            if (responding) {
                refresh.sawLoading = tree.refreshLoading(card.view);
                if ((refresh.waitingForButton && refresh.sawLoading) || refresh.setupBroadcastFallback) {
                    waitForRefreshResult();
                }
            }
            if (primaryKeyCard) {
                card.validReading = false;
                return null;
            }
            boolean activeRefreshOnCard = refresh != null && refresh.card == card;
            if (config.external() && !activeRefreshOnCard) {
                VehicleStatus candidate = (!tree.confirmationVisible(card.view)
                        && !tree.anyControlSlotLoading(card.view)
                        && !tree.externalTransientTimeTipVisible(card.view))
                        ? tree.readExternalIgnoringHeaderLoading(
                                card.view, readingAt, ZoneId.systemDefault(),
                                providerVersion(), icons, () -> layoutForScan(card))
                        : VehicleStatus.EMPTY;
                if (shouldAdoptExternalReadingWhileHeaderLoading(
                        true,
                        true,
                        true,
                        tree.confirmationVisible(card.view),
                        tree.anyControlSlotLoading(card.view),
                        tree.externalTransientTimeTipVisible(card.view),
                        false,
                        card.validReading && card.latest.updatedAt() > 0L,
                        card.latest.updatedAt(),
                        candidate.updatedAt())) {
                    stalledLoadingUpdate = candidate;
                }
            }
            if (stalledLoadingUpdate.updatedAt() == 0L) {
                if (shouldPreserveExternalReading(config.external(), true, true,
                        card.validReading && card.latest.updatedAt() > 0L, activeRefreshOnCard)) {
                    return null;
                }
                if (shouldPreserveZeekrReading(config == BrandConfig.ZEEKR, true,
                        card.validReading && card.latest.updatedAt() > 0L, true, false)) {
                    return null;
                }
            }
        }
        if (config.external() && normal && tree.confirmationVisible(card.view)) {
            card.wasConfirming = true;
            if (card.validReading && card.latest.updatedAt() > 0L) return null;
        }
        boolean dismissedConfirmOverlay = card.wasConfirming;
        card.wasConfirming = false;
        if (dismissedConfirmOverlay && config.controls != null && config.controls.confirmOverlay() != null) {
            card.overlaySettleUntilElapsed = Math.max(card.overlaySettleUntilElapsed,
                    SystemClock.elapsedRealtime() + OVERLAY_SETTLE_WINDOW_MS);
        }
        VehicleStatus update = stalledLoadingUpdate.updatedAt() > 0L
                ? stalledLoadingUpdate
                : (normal
                        ? tree.read(card.view, readingAt, ZoneId.systemDefault(),
                                providerVersion(), icons, () -> layoutForScan(card))
                        : VehicleStatus.EMPTY);
        // Capture this before a transient banner can substitute card.latest for a missing reading.
        boolean providerReading = providerFrame && update.updatedAt() > 0L && !rawHeaderLoading;
        boolean usesHostObservedStamp = (config.pack != null && config.pack.hostObservedTime())
                || (update.updatedLabel() != null && update.updatedLabel().startsWith("同步于 "));
        if (dismissedConfirmOverlay && usesHostObservedStamp
                && refresh == null && card.validReading && card.latest.updatedAt() > 0L
                && update.updatedAt() > 0L && sameTelemetryPayload(card.latest, update)) {
            update = new VehicleStatus(update.totalKm(), update.electricKm(), update.fuelKm(),
                    update.electricPercent(), update.fuelPercent(), update.motion(),
                    card.latest.updatedAt(), card.latest.updatedLabel());
        }
        if (update.updatedAt() == 0 && shouldPreserveZeekrReading(config == BrandConfig.ZEEKR, normal,
                card.validReading && card.latest.updatedAt() > 0L, false,
                normal && tree.transientStatusBannerVisible(card.view))) {
            update = card.latest;
        }
        if (config.external() && update.updatedAt() == 0) {
            boolean transientTipOrSettling = normal && (tree.externalTransientTimeTipVisible(card.view)
                    || (tree.externalOwnerContainerActive(card.view)
                            && card.hasAnySlotDispatchSettling(SystemClock.elapsedRealtime())));
            if (shouldPreserveExternalReading(true, normal, false,
                    card.validReading && card.latest.updatedAt() > 0L, refresh != null && refresh.card == card,
                    transientTipOrSettling)) {
                return null;
            }
            card.latest = VehicleStatus.EMPTY;
            card.liveLockEventWall = 0L;
            card.lastMapped = Map.of();
            card.validReading = false;
            wearCache.clear(card.id);
            return null;
        }
        long previousTime = card.latest.updatedAt();
        if (config.external() && previousTime > 0L && update.updatedAt() > 0L && update.updatedAt() < previousTime) {
            update = BrandPack.reconcileRelativeTimestampJitter(update, previousTime);
        }
        update = preserveSameTimestampNumericTelemetryIfPresent(card.latest, card.validReading, update);
        String previousLockSignature = card.lockReadingSignature;
        card.validReading = update.updatedAt() != 0 && update.updatedAt() >= previousTime;
        if (!card.validReading) {
            if (config.controls != null) {
                wearCache.clear(card.id);
                card.lastMapped = Map.of();
            }
            card.plug.observe(null, SystemClock.elapsedRealtime());
            if (responding) retryLynkRefreshButton(card);
            return null;
        }
        boolean genericKeyCard = !primaryKeyCard && card == primary() && GenericKeyEligibility.supportsBrand(config, true);
        String lockSignature = normal && (primaryKeyCard || genericKeyCard) ? lockReadingSignature(card) : "";
        boolean lockStateFlipped = !previousLockSignature.isEmpty() && !lockSignature.isEmpty()
                && !lockSignature.equals(previousLockSignature);
        card.lockReadingSignature = lockSignature;
        card.latest = update;
        card.refreshTimedOut = false;
        Map<CarAction, Control> resolvedCurrent = null;
        if (card == primary() && !tree.confirmationVisible(card.view)) {
            // Icon decoding and mapping failures must never discard a valid vehicle reading.
            Map<CarAction, Control> current;
            try {
                current = resolve();
            } catch (RuntimeException unavailable) {
                current = Map.of();
            }
            resolvedCurrent = current;
            boolean allowCache = antiCrossoverCacheWriteGate == null
                    || antiCrossoverCacheWriteGate.test(card, update);
            if (allowCache) {
                wearCache.save(card.id, update, current);
            }
        }
        Card.SlotBadgeScanSummary slotBadges = normal
                ? observeCardSlotStatusBadges(card, readingAt, resolvedCurrent)
                : Card.SlotBadgeScanSummary.NONE;
        boolean liveLockConfirmed = lockStateFlipped
                || (previousTime > 0L && slotBadges.lockSuccessTransition());
        boolean liveSlotSuccessConfirmed = previousTime > 0L && slotBadges.anySuccessTransition();
        if (config == BrandConfig.GALAXY || config == BrandConfig.LYNKCO || genericKeyCard) {
            card.plug.observe(tree.plugObservation(card.view), SystemClock.elapsedRealtime());
        }
        boolean hostObservedRefresh = (config.pack != null && config.pack.hostObservedTime())
                || (update.updatedLabel() != null && update.updatedLabel().startsWith("同步于 "));
        boolean canLogPush = primaryKeyCard && receivedAt > 0L && update.updatedAt() <= receivedAt;
        if (!responding) {
            if (confirmedLiveLockEvent(previousTime, update.updatedAt(), readingAt, liveLockConfirmed, hostObservedRefresh)) {
                card.liveLockEventWall = Math.max(update.updatedAt(), readingAt);
            } else if (card.liveLockEventWall < update.updatedAt()) {
                card.liveLockEventWall = update.updatedAt();
            }
            boolean newReading = liveLockConfirmed
                    || update.updatedAt() > previousTime
                            && (previousTime > 0L || receivedAt - update.updatedAt() <= PHONE_KEY_LOCK_MAX_AGE_MS);
            if (genericKeyCard && refresh == null && newReading && receivedAt > 0L && update.updatedAt() <= receivedAt) {
                card.confirmReadingAt(confirmedLivePush(previousTime, update.updatedAt(), receivedAt, liveLockConfirmed)
                        ? receivedAt : 0L, effectiveElapsed);
            }
            if (!canLogPush || refresh != null || !newReading) return null;
            // Date same-minute lock flips, local-BLE unchanged-timestamp flips, and minute-boundary recent pushes by receipt time.
            card.confirmReadingAt(confirmedLivePush(previousTime, update.updatedAt(), receivedAt, liveLockConfirmed)
                    ? receivedAt : 0L, effectiveElapsed);
            return new StatusPush(receivedAt, update.updatedAt());
        }
        if (update.updatedAt() < refresh.previousTime) return null;
        boolean anySlotLoading = normal && tree.anyControlSlotLoading(card.view);
        String currentLabel = PhoneCockpitCard.compactCapsuleTimeText(update.updatedLabel());
        String currentCoreSig = WidgetReadBackJudge.buildSettledCoreSignature(update, refresh.previousMotion);
        String rawControlsSig = resolvedCurrent != null
                ? WidgetReadBackJudge.buildSettledControlsSignature(resolvedCurrent)
                : refresh.previousControlsSignature;
        String currentControlsSig = liveLockConfirmed
                ? (rawControlsSig + "#lock_flip")
                : (liveSlotSuccessConfirmed
                        ? (rawControlsSig + "#slot_success")
                        : (anySlotLoading ? refresh.previousControlsSignature : rawControlsSig));
        WidgetReadBackJudge.Verdict refreshVerdict = WidgetReadBackJudge.evaluateRefresh(
                "",
                "",
                refresh.revision,
                card.view.revision,
                refresh.previousTime,
                update.updatedAt(),
                card.validReading,
                refresh.previousLabel,
                currentLabel,
                refresh.previousCoreSignature,
                currentCoreSig,
                refresh.previousControlsSignature,
                currentControlsSig,
                anySlotLoading,
                false,
                false,
                config.hasPeriodicRedrawNoise(),
                refresh.sawLoading);
        boolean coarseOrBuiltinSameTime = config.controls == null
                || config.controls.minutePrecision()
                || BrandPack.hasRelativeTimestampPrecision(update.updatedLabel());
        boolean sawSpinnerSettledOldState = refreshVerdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM
                && !anySlotLoading
                && ((refresh.sawLoading && coarseOrBuiltinSameTime) || hostObservedRefresh);
        refresh.settledSameTimeReply |= RefreshEvidence.isSettledSameTimeReply(
                providerReading, anySlotLoading || refresh.waitingForButton,
                refresh.previousTime, update.updatedAt(), refreshVerdict);
        if (refreshVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED || sawSpinnerSettledOldState) {
            boolean passive = refresh.observedPassively;
            boolean liveEvent = confirmedLiveLockEvent(
                    refresh.previousTime, update.updatedAt(), readingAt, liveLockConfirmed, hostObservedRefresh);
            boolean newPassiveReading = liveLockConfirmed || update.updatedAt() > refresh.previousTime;
            if (liveEvent) {
                card.liveLockEventWall = Math.max(update.updatedAt(), readingAt);
            } else if (card.liveLockEventWall < update.updatedAt()) {
                card.liveLockEventWall = update.updatedAt();
            }
            if (!passive) {
                if (config == BrandConfig.GALAXY || config == BrandConfig.LYNKCO) {
                    card.confirmReadingAt(receivedAt, effectiveElapsed);
                } else if (config.controls != null || GenericKeyEligibility.supportsBrand(config, true)) {
                    card.confirmReadingAt(readingAt, effectiveElapsed);
                }
            } else if (liveEvent) {
                card.confirmReadingAt(receivedAt, effectiveElapsed);
            }
            String finishNote;
            if (update.updatedAt() > refresh.previousTime) {
                finishNote = "已收到更新的车况";
            } else if (refreshVerdict == WidgetReadBackJudge.Verdict.REFRESHED_CONTENT_CHANGED) {
                finishNote = WidgetReadBackJudge.CONTENT_REFRESHED_NOTE;
            } else {
                finishNote = WidgetReadBackJudge.PENDING_CONFIRM_PROMPT;
            }
            finishRefresh("refreshed", finishNote, sawSpinnerSettledOldState && refresh.settledSameTimeReply
                    ? RefreshEvidence.SAME_TIME : RefreshEvidence.OTHER);
            return canLogPush && passive && newPassiveReading ? new StatusPush(receivedAt, update.updatedAt()) : null;
        } else {
            refresh.receivedSameTime = update.updatedAt() == refresh.previousTime;
            if (refreshVerdict == WidgetReadBackJudge.Verdict.REDRAWN_PENDING_CONFIRM) {
                refresh.receivedRedrawnOldState = true;
            }
            retryLynkRefreshButton(card);
        }
        return null;
    }

    private Card.SlotBadgeScanSummary observeCardSlotStatusBadges(
            Card card,
            long readingAt,
            Map<CarAction, Control> resolvedCurrent) {
        if (card == null || card.view == null || !tree.supportsSlotStatusBadges()) {
            return Card.SlotBadgeScanSummary.NONE;
        }
        boolean lockSuccess = false;
        boolean anySuccess = false;
        long rev = card.view.revision;
        for (String slot : config.slots) {
            WidgetTree.SlotStatusBadge live = tree.slotStatusBadge(card.view, slot);
            if (card.observeSingleSlotBadge(live, slot, rev, readingAt)) {
                anySuccess = true;
                if (isLockOrUnlockSlotForBadge(card, slot, resolvedCurrent)) {
                    lockSuccess = true;
                }
            }
        }
        return (lockSuccess || anySuccess)
                ? new Card.SlotBadgeScanSummary(lockSuccess, anySuccess)
                : Card.SlotBadgeScanSummary.NONE;
    }

    private boolean isLockOrUnlockSlotForBadge(
            Card card,
            String slot,
            Map<CarAction, Control> resolvedCurrent) {
        if (slot == null || slot.isEmpty()) return false;
        if (resolvedCurrent != null) {
            for (Map.Entry<CarAction, Control> entry : resolvedCurrent.entrySet()) {
                CarAction act = entry.getKey();
                Control ctrl = entry.getValue();
                if ((act == CarAction.LOCK || act == CarAction.UNLOCK)
                        && ctrl != null && slot.equals(ctrl.effectiveSlot())) {
                    return true;
                }
            }
        }
        CarAction prevMapped = card.lastMapped.get(slot);
        if (prevMapped == CarAction.LOCK || prevMapped == CarAction.UNLOCK) {
            return true;
        }
        if (config.controls != null && config.controls.isIconButtons()) {
            String visibleLabel = tree.slotVisibleLabelText(card.view, slot);
            WidgetIcons.Match labelMatch = config.controls.matchTextLabel(visibleLabel);
            if (labelMatch != null
                    && (labelMatch.action() == CarAction.LOCK || labelMatch.action() == CarAction.UNLOCK)) {
                return true;
            }
        }
        return false;
    }

    static WidgetTree.SlotStatusBadge evaluatePostDispatchSlotBadge(
            Card.ObservedSlotBadge observed,
            long dispatchedRevision) {
        if (observed == null || dispatchedRevision < 0L) {
            return WidgetTree.SlotStatusBadge.NONE;
        }
        if (observed.transitionRevision() <= dispatchedRevision) {
            return WidgetTree.SlotStatusBadge.NONE;
        }
        WidgetTree.SlotStatusBadge badge = observed.badge();
        return (badge != null && badge.isTerminal()) ? badge : WidgetTree.SlotStatusBadge.NONE;
    }

    WidgetTree.SlotStatusBadge postDispatchSlotBadgeOutcome(
            int cardId,
            String slot,
            long dispatchedRevision) {
        if (!tree.supportsSlotStatusBadges() || slot == null || slot.isEmpty()) {
            return WidgetTree.SlotStatusBadge.NONE;
        }
        Card card = cards.get(cardId);
        if (card == null) return WidgetTree.SlotStatusBadge.NONE;
        if (hasNormalLayout(card) && !showsSetup(card) && !showsUnavailable(card)) {
            WidgetTree.SlotStatusBadge live = tree.slotStatusBadge(card.view, slot);
            card.observeSingleSlotBadge(live, slot, card.view.revision, System.currentTimeMillis());
        }
        return evaluatePostDispatchSlotBadge(card.terminalSlotBadge(slot), dispatchedRevision);
    }

    static boolean refreshResponseConfirmed(long previousTime, long reportedTime, boolean sawLoading) {
        return reportedTime > 0 && (reportedTime > previousTime || sawLoading && reportedTime == previousTime);
    }

    static boolean confirmedCurrentPush(long previous, long reported, long received) {
        return previous > 0L && reported > previous && reported <= received && reported / 60_000L == received / 60_000L;
    }

    static boolean confirmedLivePush(long previous, long reported, long received, boolean lockStateFlipped) {
        if (confirmedCurrentPush(previous, reported, received)) return true;
        if (previous <= 0L || reported > received) return false;
        long age = received - reported;
        if (reported > previous && age <= 75_000L) return true;
        if (lockStateFlipped && reported == previous) return true;
        return lockStateFlipped && reported > previous && age <= 90_000L;
    }

    static boolean confirmedLiveLockEvent(long previous, long reported, long received,
                                          boolean lockStateFlipped, boolean hostObservedTime) {
        if (reported <= 0L || (received > 0L && reported > received)) return false;
        if (hostObservedTime) return lockStateFlipped || reported > previous;
        return confirmedLivePush(previous, reported, received, lockStateFlipped);
    }

    private String lockReadingSignature(Card card) {
        StringBuilder out = new StringBuilder();
        if (config == BrandConfig.GALAXY || GenericKeyEligibility.supportsBrand(config, true)) {
            for (WidgetTree.Button button : buttons(card)) {
                if (!button.role().isEmpty() || button.match() == null) continue;
                CarAction matchedAction = button.match().action();
                if (matchedAction != CarAction.LOCK && matchedAction != CarAction.UNLOCK) continue;
                if (out.length() > 0) out.append('|');
                out.append(button.slot()).append(':').append(button.fingerprint()).append(':')
                        .append(button.match().lockState()).append(':').append(button.match().direction());
            }
            return out.toString();
        }
        if (config == BrandConfig.LYNKCO) {
            String version = providerVersion();
            if (version == null) return "";
            layoutForScan(card);
            for (WidgetTree.LynkSlotScan scan : tree.lynkSlots(card.view, version)) {
                if (!scan.visible()) continue;
                boolean isLockSlot = (scan.evidence().kind() != null && "车锁".equals(scan.evidence().kind().category))
                        || LynkWidgets.actionForSlot(scan.slot()) == CarAction.LYNK_UNLOCK;
                if (!isLockSlot) continue;
                WidgetTree.Button button = scan.button();
                if (out.length() > 0) out.append('|');
                out.append(scan.slot()).append(':')
                        .append(button == null ? "" : button.fingerprint() + ":" + button.label()).append(':')
                        .append(scan.evidence().kind()).append(':').append(scan.evidence().lockAppearance());
            }
            return out.toString();
        }
        return "";
    }

    @Override public Map<CarAction, Control> resolve() {
        Card card = primary();
        if (card == null) return Collections.emptyMap();
        if (config.ownerButtons != null) {
            boolean guest = tree.showsGuest(card.view);
            if (card.latest.updatedAt() <= 0L || guest) return Collections.emptyMap();
            if (ConfirmationCoordinator.readStrictRefresh(prefs, config)) {
                long age = externalControlReadingAgeMs(System.currentTimeMillis());
                if (age < 0L || age > EXTERNAL_CONTROL_MAX_AGE_MS) return Collections.emptyMap();
            }
        }
        if (config.readOnly() || card == null || !hasNormalLayout(card)
                || config.external() && !card.validReading) {
            return Collections.emptyMap();
        }
        if (config.slotMode == BrandConfig.SlotMode.CONFIGURABLE) {
            layoutForScan(card);
            return lynkControls(card, tree.lynkSlots(card.view, providerVersion()), true);
        }
        Map<CarAction, Control> result = new LinkedHashMap<>();
        boolean loading = effectiveCardLoading(card);
        if (loading || tree.confirmationVisible(card.view)) {
            for (Map.Entry<String, CarAction> entry : card.lastMapped.entrySet()) {
                String preservedLabel = card.lastSlotLabels.getOrDefault(entry.getKey(), "");
                Control paused = loading
                        ? new Control(null, "加载中", "loading", preservedLabel, null, false, entry.getKey())
                        : new Control(null, WAITING_FOR_WIDGET_REASON, "", preservedLabel, null, false, entry.getKey());
                result.put(entry.getValue(), paused);
            }
            return result;
        }

        Map<CarAction, Control> live = new LinkedHashMap<>();
        Map<String, CarAction> liveSlots = new LinkedHashMap<>();
        WidgetTree.ButtonScan buttonScan = scanButtons(card);
        List<WidgetTree.Button> buttons = buttonScan.buttons();
        boolean dualLockButtons = hasDualDirectionalLockButtons(config, buttons);
        boolean companionSeparateLockButtons = !dualLockButtons
                && hasCompanionSeparateUnlockAndLockButtons(config, buttons);
        Set<CarAction> seenOwnerActions = new HashSet<>();
        Set<CarAction> duplicateOwnerActions = new HashSet<>();
        for (WidgetTree.Button button : buttons) {
            if (!button.role().isEmpty()) continue;
            if (config.externalControl() && button.match() == null) continue;
            if (config.ownerButtons != null && !seenOwnerActions.add(button.match().action())) {
                duplicateOwnerActions.add(button.match().action());
            }
            Binding binding = card.binding(button);
            CarAction baseAction = binding == null ? null : CarAction.fromId(binding.action());
            ControlDirection rawDirection = button.match() == null ? null : button.match().direction();
            String variantLabel = button.match() == null ? "" : button.match().variantLabel();
            ControlDirection effectiveLockDir = baseAction == CarAction.LOCK
                    ? (rawDirection != null ? rawDirection : ControlDirection.forLockState(binding.lockState()))
                    : null;
            if (dualLockButtons && baseAction == CarAction.LOCK) {
                effectiveLockDir = resolveDualLockSlotDirection(config, effectiveLockDir);
            }
            CarAction action;
            if (dualLockButtons && baseAction == CarAction.LOCK && effectiveLockDir != null) {
                CarAction desiredLockAction = effectiveLockDir == ControlDirection.UNLOCK
                        ? CarAction.UNLOCK : CarAction.LOCK;
                action = live.containsKey(desiredLockAction) ? null : desiredLockAction;
            } else {
                action = resolveSlotAction(config, baseAction, rawDirection, variantLabel, live);
            }
            if (action == null || !config.vehicleType().allowsAction(action)) continue;
            boolean promotedCompanion = action != baseAction;

            String title = config.controls == null ? baseAction.label
                    : (baseAction == CarAction.FIND && !variantLabel.isEmpty() ? variantLabel : button.label());
            String lockState = "";
            String blockedReason = "";
            ControlDirection direction = rawDirection;
            boolean supplementalXpengBleStart = "XPENG".equals(config.id)
                    && baseAction == CarAction.ENGINE
                    && direction == null
                    && !config.explicitlyDeclaresControlAction(CarAction.ENGINE);
            boolean statelessTap = direction == null
                    && (supplementalXpengBleStart
                            || (config.controls != null && config.controls.isStatelessTap(baseAction)));
            if (supplementalXpengBleStart && (title.isEmpty() || CarAction.ENGINE.label.equals(title))) {
                title = "钥匙启动";
            }
            boolean supplementalSeparateUnlock = baseAction == CarAction.UNLOCK
                    && (companionSeparateLockButtons || !config.explicitlyDeclaresControlAction(CarAction.UNLOCK));
            if (supplementalSeparateUnlock) {
                lockState = "";
                blockedReason = "";
                direction = ControlDirection.UNLOCK;
                title = "解锁";
                statelessTap = true;
            } else if (baseAction == CarAction.LOCK) {
                if (companionSeparateLockButtons) {
                    lockState = "";
                    blockedReason = "";
                    direction = ControlDirection.LOCK;
                    title = "上锁";
                    statelessTap = false;
                } else if (dualLockButtons && effectiveLockDir != null) {
                    lockState = "";
                    blockedReason = "";
                    direction = effectiveLockDir;
                    title = effectiveLockDir == ControlDirection.UNLOCK ? "解锁" : "上锁";
                    statelessTap = effectiveLockDir == ControlDirection.UNLOCK;
                } else if (config.controls != null && config.controls.isIconButtons() && binding.lockState().isEmpty()) {
                    direction = rawDirection;
                    if (direction == null) blockedReason = "请在手机核对车锁按钮";
                    else if (!button.label().isEmpty()) title = button.label();
                } else {
                    lockState = binding.lockState();
                    blockedReason = LockControl.blockedReason(lockState);
                    direction = ControlDirection.forLockState(lockState);
                    if (direction == ControlDirection.UNLOCK) title = "解锁车门";
                    if (direction == ControlDirection.LOCK) title = "上锁车门";
                }
            } else if ((config.externalControl() || config == BrandConfig.ZEEKR)
                    && baseAction == CarAction.TRUNK) {
                String trunkName = config.isTwoWheel()
                        ? "座桶"
                        : (config.ownerButtons != null || config == BrandConfig.ZEEKR ? "后备箱" : "尾门");
                if (direction == null) {
                    if (!statelessTap) blockedReason = "请核对" + trunkName + "状态";
                    else if (title.isEmpty()) title = config.isTwoWheel() ? "开座桶" : trunkName;
                } else {
                    title = (direction == ControlDirection.OPEN ? "开启" : "关闭") + trunkName;
                }
                if (config.isTwoWheel()) {
                    title = VehicleType.TWO_WHEEL.sanitizeActionLabel(baseAction, title);
                }
                if (action == CarAction.TRUNK) {
                    direction = null; // Existing wear protocol carries primary trunk intent through confirmation title.
                }
            } else if (baseAction.isWindow() || baseAction == CarAction.WINDOW_TOGGLE) {
                WindowControl.Decision decision = (baseAction == CarAction.WINDOW_TOGGLE || (statelessTap && direction == null))
                        ? new WindowControl.Decision(null, "") : WindowControl.resolve(direction);
                direction = decision.direction();
                blockedReason = decision.blockedReason();
                if (baseAction == CarAction.WINDOW_TOGGLE) {
                    title = "切换车窗";
                } else if (statelessTap && direction == null) {
                    if (title.isEmpty()) title = "切换车窗";
                } else {
                    if (direction == ControlDirection.CLOSE) title = "关闭车窗";
                    else if (config.controls != null) title = "开启车窗";
                }
                if (promotedCompanion && action == CarAction.WINDOW_TOGGLE) {
                    direction = null;
                }
            } else if (baseAction.isSwitch()) {
                if (direction == null) {
                    if (!statelessTap) blockedReason = "请在手机核对" + title + "开关状态";
                    else if (title.isEmpty()) title = baseAction.label;
                } else {
                    title = formatSwitchActionTitle(title, direction);
                }
                if (promotedCompanion && action == CarAction.CLIMATE_TOGGLE) {
                    direction = null;
                }
            }
            // Without a vehicle name, any new card revision requires a new confirmation.
            long generation = (config.ownerButtons != null || (config.external() && config.mileageValue.isEmpty()))
                    ? card.view.revision : 0;
            Target target = target(card, button, title, lockState, direction, generation);
            boolean unknown = !blockedReason.isEmpty()
                    && (baseAction == CarAction.LOCK || baseAction.isWindow() || baseAction.isSwitch()
                    || config.externalControl() && baseAction == CarAction.TRUNK)
                    && rawDirection == null;
            // Preserve the icon direction for display and directional voice/tiles without changing the v1 trunk confirmation target.
            ControlDirection display = (dualLockButtons && baseAction == CarAction.LOCK && effectiveLockDir != null)
                    ? effectiveLockDir
                    : (promotedCompanion && rawDirection != null
                            ? rawDirection : resolveDisplayDirection(config, baseAction, button.match(), direction));
            String slotLabel = (((companionSeparateLockButtons
                    && (baseAction == CarAction.UNLOCK || baseAction == CarAction.LOCK))
                    || supplementalSeparateUnlock) && direction != null)
                    ? (direction == ControlDirection.UNLOCK ? "解锁" : "上锁")
                    : (dualLockButtons && baseAction == CarAction.LOCK && effectiveLockDir != null)
                    ? (effectiveLockDir == ControlDirection.UNLOCK ? "解锁" : "上锁")
                    : (baseAction == CarAction.FIND && !variantLabel.isEmpty()
                            ? variantLabel
                            : resolveDirectionalSlotLabel(config, baseAction, display, promotedCompanion));
            if (promotedCompanion && baseAction == CarAction.FIND && slotLabel.isEmpty()) {
                slotLabel = !title.isEmpty() ? title : CarAction.FIND.label;
            }
            if (promotedCompanion) {
                Control primarySlot = live.get(baseAction);
                if (primarySlot != null && primarySlot.slotLabel().isEmpty()) {
                    String primaryLabel = baseAction == CarAction.FIND
                            ? (primarySlot.target() != null && !primarySlot.target().title().isEmpty()
                                    ? primarySlot.target().title()
                                    : config.defaultActionLabel(baseAction))
                            : resolveDirectionalSlotLabel(config, baseAction, primarySlot.displayDirection(), true);
                    if (!primaryLabel.isEmpty()) {
                        live.put(baseAction, new Control(primarySlot.target(), primarySlot.blockedReason(),
                                primarySlot.slotState(), primaryLabel, primarySlot.displayDirection(),
                                primarySlot.statelessTap()));
                    }
                }
            }
            String slotState = unknown ? "unknown" : "";
            if (!unknown && blockedReason.isEmpty() && "DEEPAL".equals(config.id)
                    && baseAction == CarAction.WINDOW_TOGGLE && action == baseAction
                    && ("on".equals(variantLabel) || "off".equals(variantLabel))) {
                slotState = variantLabel;
            }
            live.put(action, new Control(target, blockedReason, slotState, slotLabel, display, statelessTap));
            liveSlots.put(button.slot(), action);
        }
        if (!duplicateOwnerActions.isEmpty()) {
            card.lastMapped = Map.of();
            card.lastSlotLabels = Map.of();
            return Collections.emptyMap();
        }
        maybeRunStaticExecutionProbe(card, buttons, liveSlots);

        long nowElapsed = SystemClock.elapsedRealtime();
        boolean overlaySettling = config.controls != null && config.controls.confirmOverlay() != null
                && (nowElapsed < card.overlaySettleUntilElapsed || tree.overlayFeedbackVisible(card.view));
        if (!liveSlots.isEmpty() && liveSlots.size() >= card.lastMapped.size()) {
            card.overlaySettleUntilElapsed = 0L;
        }
        Map<String, WidgetIcons.Match> coldLoadingMatches = new LinkedHashMap<>();
        if (config.externalControl()) {
            String currentProviderVersion = providerVersion();
            for (String slot : config.slots) {
                if (liveSlots.containsKey(slot) || card.lastMapped.containsKey(slot)) continue;
                if (!tree.slotLoading(card.view, slot)) continue;
                WidgetIcons.Match loadingMatch = tree.identifyLoadingSlotMatch(
                        card.view, slot, currentProviderVersion, icons);
                if (loadingMatch != null && loadingMatch.action() != null) {
                    coldLoadingMatches.put(slot, loadingMatch);
                }
            }
        }
        Map<String, Control> coldLoadingControls = resolveColdLoadingSlotControls(
                config, coldLoadingMatches, live, buttons);
        Set<String> coldDroppedLockSlots = collectColdLoadingDroppedDuplicateLockSlots(
                config, coldLoadingMatches, buttons);
        if (!coldDroppedLockSlots.isEmpty()) {
            Set<String> mergedDropped = new LinkedHashSet<>(buttonScan.droppedDuplicateLockSlots());
            mergedDropped.addAll(coldDroppedLockSlots);
            card.lastDroppedDuplicateLockSlots = Collections.unmodifiableSet(mergedDropped);
        }
        Map<String, CarAction> mapped = new LinkedHashMap<>();
        Map<String, String> slotLabels = new LinkedHashMap<>();
        for (String slot : config.slots) {
            CarAction action = liveSlots.get(slot);
            Control control;
            if (action != null) {
                card.observeLiveSlot(slot, card.view.revision);
                card.clearSlotLoadingTracking(slot);
                control = live.get(action);
            } else if (config.externalControl()) {
                action = card.lastMapped.get(slot);
                if (action != null) {
                    boolean rawSlotLoading = tree.slotLoading(card.view, slot);
                    boolean settling = overlaySettling || card.isSlotDispatchSettling(slot, nowElapsed);
                    boolean slotNoClick = tree.slotVisibleWithoutClickTarget(card.view, slot);
                    if (live.containsKey(action)
                            || !shouldPreserveExternalSlotAsLoading(rawSlotLoading, settling, slotNoClick)) {
                        if (!rawSlotLoading && !slotNoClick) {
                            card.clearSlotLoadingTracking(slot);
                        }
                        continue;
                    }
                    boolean stalled = !settling && card.observeAndCheckSlotLoadingStalled(
                            slot, nowElapsed, STALLED_SLOT_LOADING_TIMEOUT_MS);
                    String preservedLabel = card.lastSlotLabels.getOrDefault(slot, "");
                    control = stalled
                            ? new Control(null, STALLED_SLOT_LOADING_REASON, "unknown", preservedLabel, null, false, slot)
                            : new Control(null, "加载中", "loading", preservedLabel, null, false, slot);
                } else {
                    control = coldLoadingControls.get(slot);
                    if (control == null) continue;
                    action = extractColdLoadingAction(config, coldLoadingMatches.get(slot), live, mapped);
                    if (action == null) continue;
                    if (card.observeAndCheckSlotLoadingStalled(slot, nowElapsed, STALLED_SLOT_LOADING_TIMEOUT_MS)) {
                        control = new Control(null, STALLED_SLOT_LOADING_REASON, "unknown",
                                control.slotLabel(), control.displayDirection(), false, slot);
                    }
                }
            } else {
                action = card.lastMapped.get(slot);
                if (action == null || live.containsKey(action) || !tree.slotVisible(card.view, slot)) continue;
                String preservedLabel = card.lastSlotLabels.getOrDefault(slot, "");
                boolean rawSlotLoading = tree.slotLoading(card.view, slot);
                if (!rawSlotLoading) {
                    card.clearSlotLoadingTracking(slot);
                    control = new Control(null, "状态未知，请在官方 App 核对", "unknown", preservedLabel, null, false, slot);
                } else if (card.observeAndCheckSlotLoadingStalled(slot, nowElapsed, STALLED_SLOT_LOADING_TIMEOUT_MS)) {
                    control = new Control(null, STALLED_SLOT_LOADING_REASON, "unknown", preservedLabel, null, false, slot);
                } else {
                    control = new Control(null, "加载中", "loading", preservedLabel, null, false, slot);
                }
            }
            if (duplicateOwnerActions.contains(action)) continue;
            mapped.put(slot, action);
            if (control != null && !control.slotLabel().isEmpty()) {
                slotLabels.put(slot, control.slotLabel());
            }
            result.put(action, control);
        }
        card.lastMapped = mapped;
        card.lastSlotLabels = slotLabels;
        blockLoadingFunctions(result);
        return result;
    }

    static CarAction extractColdLoadingAction(BrandConfig config,
                                              WidgetIcons.Match match,
                                              Map<CarAction, Control> live,
                                              Map<String, CarAction> alreadyMapped) {
        if (config == null || match == null || match.action() == null) return null;
        CarAction baseAction = match.action();
        if (!config.vehicleType().allowsAction(baseAction)) return null;
        Map<CarAction, Control> combined = new LinkedHashMap<>(live);
        if (alreadyMapped != null) {
            for (CarAction existing : alreadyMapped.values()) {
                if (!combined.containsKey(existing)) {
                    combined.put(existing, new Control(null, "加载中"));
                }
            }
        }
        ControlDirection dir = baseAction == CarAction.LOCK
                ? WidgetTree.effectiveLockDirection(match)
                : match.direction();
        CarAction resolved = resolveSlotAction(config, baseAction, dir, match.variantLabel(), combined);
        return (resolved != null && config.vehicleType().allowsAction(resolved) && !combined.containsKey(resolved))
                ? resolved : null;
    }

    static Set<String> collectColdLoadingDroppedDuplicateLockSlots(
            BrandConfig config,
            Map<String, WidgetIcons.Match> coldLoadingMatches,
            List<WidgetTree.Button> liveButtons) {
        if (config == null || coldLoadingMatches == null || coldLoadingMatches.isEmpty()) {
            return Collections.emptySet();
        }
        int totalLockIcons = 0;
        int unlockDirIcons = 0;
        int closeDirIcons = 0;
        if (liveButtons != null) {
            for (WidgetTree.Button btn : liveButtons) {
                if (btn != null && btn.role().isEmpty() && btn.match() != null && btn.match().action() == CarAction.LOCK) {
                    totalLockIcons++;
                    ControlDirection d = WidgetTree.effectiveLockDirection(btn.match());
                    if (d == ControlDirection.UNLOCK) unlockDirIcons++;
                    else if (d == ControlDirection.LOCK) closeDirIcons++;
                }
            }
        }
        for (WidgetIcons.Match m : coldLoadingMatches.values()) {
            if (m != null && m.action() == CarAction.LOCK) {
                totalLockIcons++;
                ControlDirection d = WidgetTree.effectiveLockDirection(m);
                if (d == ControlDirection.UNLOCK) unlockDirIcons++;
                else if (d == ControlDirection.LOCK) closeDirIcons++;
            }
        }
        boolean iconButtonsProfile = config.controls != null && config.controls.isIconButtons();
        if (!WidgetTree.shouldDropDuplicateLockIcons(
                iconButtonsProfile, totalLockIcons, unlockDirIcons, closeDirIcons)) {
            return Collections.emptySet();
        }
        Set<String> dropped = new LinkedHashSet<>();
        if (liveButtons != null) {
            for (WidgetTree.Button btn : liveButtons) {
                if (btn != null && btn.role().isEmpty() && btn.match() != null
                        && btn.match().action() == CarAction.LOCK
                        && btn.slot() != null && !btn.slot().isEmpty()) {
                    dropped.add(btn.slot());
                }
            }
        }
        for (Map.Entry<String, WidgetIcons.Match> entry : coldLoadingMatches.entrySet()) {
            WidgetIcons.Match m = entry.getValue();
            if (m != null && m.action() == CarAction.LOCK && entry.getKey() != null && !entry.getKey().isEmpty()) {
                dropped.add(entry.getKey());
            }
        }
        return dropped.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(dropped);
    }

    static Map<String, Control> resolveColdLoadingSlotControls(
            BrandConfig config,
            Map<String, WidgetIcons.Match> coldLoadingMatches,
            Map<CarAction, Control> live,
            List<WidgetTree.Button> liveButtons) {
        if (config == null || coldLoadingMatches == null || coldLoadingMatches.isEmpty()) {
            return Collections.emptyMap();
        }
        int totalLockIcons = 0;
        int unlockDirIcons = 0;
        int closeDirIcons = 0;
        if (liveButtons != null) {
            for (WidgetTree.Button btn : liveButtons) {
                if (btn != null && btn.role().isEmpty() && btn.match() != null && btn.match().action() == CarAction.LOCK) {
                    totalLockIcons++;
                    ControlDirection d = WidgetTree.effectiveLockDirection(btn.match());
                    if (d == ControlDirection.UNLOCK) unlockDirIcons++;
                    else if (d == ControlDirection.LOCK) closeDirIcons++;
                }
            }
        }
        for (WidgetIcons.Match m : coldLoadingMatches.values()) {
            if (m != null && m.action() == CarAction.LOCK) {
                totalLockIcons++;
                ControlDirection d = WidgetTree.effectiveLockDirection(m);
                if (d == ControlDirection.UNLOCK) unlockDirIcons++;
                else if (d == ControlDirection.LOCK) closeDirIcons++;
            }
        }
        boolean iconButtonsProfile = config.controls != null && config.controls.isIconButtons();
        boolean dropLoadingLocks = WidgetTree.shouldDropDuplicateLockIcons(
                iconButtonsProfile, totalLockIcons, unlockDirIcons, closeDirIcons);

        Map<String, Control> out = new LinkedHashMap<>();
        Map<String, CarAction> tempMapped = new LinkedHashMap<>();
        for (Map.Entry<String, WidgetIcons.Match> entry : coldLoadingMatches.entrySet()) {
            String slot = entry.getKey();
            WidgetIcons.Match match = entry.getValue();
            if (match == null || match.action() == null) continue;
            if (dropLoadingLocks && match.action() == CarAction.LOCK) continue;
            CarAction resolvedAction = extractColdLoadingAction(config, match, live, tempMapped);
            if (resolvedAction == null) continue;
            ControlDirection dir = match.action() == CarAction.LOCK
                    ? WidgetTree.effectiveLockDirection(match)
                    : match.direction();
            boolean promoted = resolvedAction != match.action();
            String slotLabel = match.action() == CarAction.FIND && !match.variantLabel().isEmpty()
                    ? match.variantLabel()
                    : resolveDirectionalSlotLabel(config, match.action(), dir, promoted);
            if (slotLabel.isEmpty()) {
                slotLabel = config.defaultActionLabel(resolvedAction);
            }
            tempMapped.put(slot, resolvedAction);
            out.put(slot, new Control(null, "加载中", "loading", slotLabel, dir, false, slot));
        }
        return out;
    }

    static String formatSwitchActionTitle(String rawTitle, ControlDirection direction) {
        if (direction == ControlDirection.CLOSE && ("熄火".equals(rawTitle) || "一键熄火".equals(rawTitle))) {
            return "一键熄火";
        }
        return (direction == ControlDirection.OPEN ? "开启" : "关闭") + rawTitle;
    }

    static boolean hasCompanionSeparateUnlockAndLockButtons(BrandConfig config, List<WidgetTree.Button> buttons) {
        if (config == null || config.controls == null || !config.controls.isIconButtons()
                || config.controls.actionLabels().containsKey(CarAction.UNLOCK)
                || buttons == null || buttons.isEmpty()) {
            return false;
        }
        int unlockButtons = 0;
        int lockButtons = 0;
        for (WidgetTree.Button button : buttons) {
            if (button == null || !button.role().isEmpty() || button.match() == null) continue;
            CarAction matched = button.match().action();
            if (matched == CarAction.UNLOCK) unlockButtons++;
            else if (matched == CarAction.LOCK) lockButtons++;
        }
        return unlockButtons == 1 && lockButtons == 1;
    }

    static boolean hasSupplementalSeparateUnlockButton(BrandConfig config, List<WidgetTree.Button> buttons) {
        if (config == null || config.controls == null || !config.controls.isIconButtons()
                || config.controls.actionLabels().containsKey(CarAction.UNLOCK)
                || buttons == null || buttons.isEmpty()) {
            return false;
        }
        for (WidgetTree.Button button : buttons) {
            if (button != null && button.role().isEmpty() && button.match() != null
                    && button.match().action() == CarAction.UNLOCK) {
                return true;
            }
        }
        return false;
    }

    static ControlDirection resolveDualLockSlotDirection(BrandConfig config, ControlDirection rawOrStateLockDir) {
        if (rawOrStateLockDir == null) return null;
        // XPeng's pack maps closed padlock (car_lock_close*) to UNLOCK and open padlock to LOCK for stateful
        // single-button widgets; when a vehicle's WideV2 widget exposes dedicated open + closed padlock tiles
        // side by side (e.g. PHY3/EWUG/7WA2), open padlock is stateless UNLOCK and closed padlock is LOCK.
        if (config != null && "XPENG".equals(config.id)) {
            return rawOrStateLockDir == ControlDirection.UNLOCK
                    ? ControlDirection.LOCK : ControlDirection.UNLOCK;
        }
        return rawOrStateLockDir;
    }

    static boolean hasDualDirectionalLockButtons(BrandConfig config, List<WidgetTree.Button> buttons) {
        if (config == null || config.controls == null || !config.controls.isIconButtons()
                || config.controls.actionLabels().containsKey(CarAction.UNLOCK)
                || buttons == null || buttons.isEmpty()) {
            return false;
        }
        int totalLock = 0;
        int unlockDir = 0;
        int lockDir = 0;
        for (WidgetTree.Button button : buttons) {
            if (button == null || !button.role().isEmpty() || button.match() == null) continue;
            if (button.match().action() == CarAction.UNLOCK) return false;
            if (button.match().action() != CarAction.LOCK) continue;
            totalLock++;
            ControlDirection dir = WidgetTree.effectiveLockDirection(button.match());
            if (dir == ControlDirection.UNLOCK) unlockDir++;
            else if (dir == ControlDirection.LOCK) lockDir++;
        }
        return totalLock == 2 && unlockDir == 1 && lockDir == 1;
    }

    static CarAction companionDirectionalAction(CarAction baseAction) {
        if (baseAction == null) return null;
        return switch (baseAction) {
            case LOCK -> CarAction.UNLOCK;
            case CLIMATE -> CarAction.CLIMATE_TOGGLE;
            case TRUNK -> CarAction.LI_FRUNK;
            case WINDOW_OPEN -> CarAction.WINDOW_TOGGLE;
            case ENGINE -> CarAction.LI_REMOTE;
            default -> null;
        };
    }

    static CarAction companionStatelessAction(CarAction baseAction) {
        return baseAction == CarAction.FIND ? CarAction.LI_LEFT : null;
    }

    static CarAction resolveSlotAction(BrandConfig config, CarAction baseAction,
                                       ControlDirection candidateDirection, Map<CarAction, Control> live) {
        return resolveSlotAction(config, baseAction, candidateDirection, "", live);
    }

    static CarAction resolveSlotAction(BrandConfig config, CarAction baseAction,
                                       ControlDirection candidateDirection, String candidateVariant,
                                       Map<CarAction, Control> live) {
        if (baseAction == null) return null;
        if (!live.containsKey(baseAction)) return baseAction;
        if (config != null && config.controls != null && config.controls.isIconButtons()) {
            Control existing = live.get(baseAction);
            if (candidateDirection != null) {
                ControlDirection existingDir = existing == null ? null : existing.displayDirection();
                if (existingDir != null && existingDir != candidateDirection) {
                    CarAction companion = companionDirectionalAction(baseAction);
                    if (companion != null && !live.containsKey(companion)
                            && !config.controls.actionLabels().containsKey(companion)) {
                        return companion;
                    }
                }
            } else if (baseAction == CarAction.FIND) {
                String existingVariant = existing == null || existing.slotLabel() == null ? "" : existing.slotLabel();
                String nextVariant = candidateVariant == null ? "" : candidateVariant;
                boolean distinctFind = !nextVariant.isEmpty() || !existingVariant.isEmpty()
                        ? !nextVariant.equals(existingVariant)
                        : true;
                CarAction companion = companionStatelessAction(baseAction);
                if (distinctFind && companion != null && !live.containsKey(companion)
                        && !config.controls.actionLabels().containsKey(companion)) {
                    return companion;
                }
            }
        }
        return null;
    }

    static String resolveDirectionalSlotLabel(BrandConfig config, CarAction baseAction,
                                              ControlDirection direction, boolean dualDirectionalPair) {
        if (baseAction == null || direction == null) return "";
        boolean staticDirectional = MiHomeVoice.usesStaticDirectionalButtons(config);
        if (!staticDirectional && !dualDirectionalPair) return "";
        return switch (baseAction) {
            case LOCK -> direction == ControlDirection.UNLOCK ? "解锁" : "上锁";
            case CLIMATE -> direction == ControlDirection.OPEN ? "开空调" : "关空调";
            case TRUNK -> config != null && config.isTwoWheel()
                    ? (direction == ControlDirection.OPEN ? "开座桶" : "关座桶")
                    : (direction == ControlDirection.OPEN ? "开后备箱" : "关后备箱");
            case WINDOW_OPEN -> direction == ControlDirection.OPEN ? "开窗" : "关窗";
            case ENGINE -> config != null && config.isTwoWheel()
                    ? (direction == ControlDirection.OPEN ? "启动电驱" : "关闭电驱")
                    : direction == ControlDirection.OPEN
                    ? "启动"
                    : (config != null && BrandConfig.BYD_NAMESPACE.equals(config.namespace) ? "一键熄火" : "熄火");
            default -> "";
        };
    }

    static ControlDirection resolveDisplayDirection(BrandConfig config, CarAction action,
                                                    WidgetIcons.Match match, ControlDirection targetDirection) {
        if ((config.externalControl() || config == BrandConfig.ZEEKR)
                && action == CarAction.TRUNK && match != null && match.direction() != null) {
            return match.direction();
        }
        return targetDirection;
    }

    private static void blockLoadingFunctions(Map<CarAction, Control> controls) {
        Set<String> loading = new HashSet<>();
        controls.forEach((action, control) -> {
            if ("loading".equals(control.slotState())) loading.add(ControlDispatches.function(action, control));
        });
        if (loading.isEmpty()) return;
        controls.replaceAll((action, control) -> control.ready() && loading.contains(ControlDispatches.function(action, control))
                ? new Control(control.target(), "同一功能正在处理中", "loading", control.slotLabel()) : control);
    }

    private Map<CarAction, Control> lynkControls(Card card, List<WidgetTree.LynkSlotScan> scans, boolean update) {
        Map<CarAction, Control> result = new LinkedHashMap<>();
        Map<String, CarAction> mapped = new LinkedHashMap<>();
        boolean paused = tree.loading(card.view) || tree.confirmationVisible(card.view);
        boolean marksChanged = false;
        long nowElapsed = SystemClock.elapsedRealtime();
        for (WidgetTree.LynkSlotScan scan : scans) {
            String slot = scan.slot();
            LynkWidgets.SlotHistory history = update
                    ? card.lynkSlots.computeIfAbsent(slot, name -> new LynkWidgets.SlotHistory()) : card.lynkSlots.get(slot);
            if (!scan.visible() && !(paused && card.lastMapped.containsKey(slot))) {
                if (update) history.label = "";
                continue;
            }
            CarAction action = LynkWidgets.actionForSlot(slot);
            mapped.put(slot, action);
            WidgetTree.Button button = scan.button();
            if (update && button != null) {
                if (history.observe(button.fingerprint())) {
                    history.signatureChangedAt = card.view.revision;
                    card.controlIconsRevision = -1;
                }
                boolean removed = card.bindings.removeIf(binding -> binding.mark() != null && binding.slot().equals(slot)
                        && binding.mark().observe(slot, button.fingerprint(), button.label()) == LynkMark.Observation.SIGNATURE_CHANGED);
                if (removed) {
                    history.label = "";
                    history.markInvalidatedAt = card.view.revision;
                    marksChanged = true;
                }
            }
            Binding binding = button == null ? null : card.binding(button);
            LynkMark mark = binding == null ? null : binding.mark();
            LynkWidgets.SlotState state = LynkWidgets.slotState(tree, card.view, slot, button, mark != null);
            if (state == LynkWidgets.SlotState.READY && scan.evidence().conflict()) state = LynkWidgets.SlotState.UNKNOWN;
            if (state != LynkWidgets.SlotState.READY) {
                boolean unknown = state == LynkWidgets.SlotState.UNKNOWN;
                String label = history == null ? "" : history.label;
                boolean stalledSlotLoading = !paused
                        && state == LynkWidgets.SlotState.LOADING
                        && update
                        && card.observeAndCheckSlotLoadingStalled(
                                slot, nowElapsed, STALLED_SLOT_LOADING_TIMEOUT_MS);
                if (stalledSlotLoading) {
                    String wireState = !label.isEmpty() ? LynkWidgets.STATE_UNKNOWN : "unknown";
                    result.put(action, new Control(null, STALLED_SLOT_LOADING_REASON, wireState, label));
                    continue;
                }
                String reason = unknown ? "状态未知，请在领克 App 核对"
                        : state == LynkWidgets.SlotState.LOADING ? "加载中" : WAITING_FOR_WIDGET.blockedReason();
                if (unknown) {
                    if (update) card.clearSlotLoadingTracking(slot);
                    // A partial scan can establish a category, but only current, visible evidence is shown.
                    label = switch (scan.result()) {
                        case NO_DRAWABLE, NO_CURRENT_DRAWABLE, NO_CLICK_TARGET, MULTIPLE_CLICK_TARGETS, RENDER_FAILED ->
                                Target.lynkShortLabel(Target.lynkCategory(scan.evidence().kind()), null);
                        default -> "";
                    };
                    if (update) history.label = "";
                }
                String wireState = unknown && !label.isEmpty() ? LynkWidgets.STATE_UNKNOWN : state.wireValue;
                result.put(action, new Control(null, reason, wireState, label));
                continue;
            }
            if (update) {
                card.clearSlotLoadingTracking(slot);
            }
            String category = mark == null ? "" : mark.category();
            ControlDirection markedDirection = mark == null ? null : ControlDirection.fromId(mark.direction());
            String effectiveCategory = category.isEmpty() ? Target.lynkCategory(button.lynkIcon()) : category;
            boolean isLock = "锁".equals(effectiveCategory) || "车锁".equals(effectiveCategory);
            boolean isFind = "寻车".equals(effectiveCategory);
            ControlDirection direction = isLock
                    ? LynkWidgets.automaticLockReading(markedDirection, button.label(), button.lynkLockAppearance()).direction()
                    : isFind ? null
                    : LynkWidgets.automaticToggleDirection(markedDirection, button.label(), button.lynkToggleAppearance());
            String title = mark != null
                    ? action.label + " · 车主标记：" + category + (direction == null ? " · 请核对方向" : " · " + direction.id)
                    : button.lynkIcon() == null ? action.label : button.lynkIcon().label();
            Target target = target(card, button, title, category, direction, history == null ? 0 : history.generation);
            String label = target.lynkShortLabel();
            if (update) history.label = label;
            String wireState = isFind || direction != null ? "" : LynkWidgets.STATE_UNKNOWN;
            result.put(action, new Control(target, "", wireState, label));
        }
        if (update) {
            card.lastMapped = mapped;
            if (marksChanged) persist();
        }
        blockLoadingFunctions(result);
        return result;
    }

    private Target target(Card card, WidgetTree.Button button, String title, String state,
                          ControlDirection direction, long slotGeneration) {
        return new Target(config.brand, card.id, card.view.revision, button.slot(), button.fingerprint(),
                title, state, direction, button.lynkIcon(), slotGeneration);
    }

    private static WidgetTree.Button findButton(List<WidgetTree.Button> buttons, Target target) {
        for (WidgetTree.Button button : buttons) {
            if (button.role().isEmpty() && target.slot().equals(button.slot())
                    && target.fingerprint().equals(button.fingerprint())) return button;
        }
        return null;
    }

    record PhoneLockCheck(Target target, String reason, boolean needsRefresh, long observedAtWallMs, long revision) {
        PhoneLockCheck(Target target, String reason) { this(target, reason, false, 0L, -1L); }
        PhoneLockCheck(Target target, String reason, boolean needsRefresh) { this(target, reason, needsRefresh, 0L, -1L); }
    }

    long primaryRevision() {
        Card card = primary();
        return card == null ? -1L : card.view.revision;
    }

    String galaxyKeyCardSignature() {
        return galaxyKeyCardSignature(providerIdentity());
    }

    String galaxyKeyCardSignature(String identity) {
        return config == BrandConfig.GALAXY ? keyCardSignature(identity) : "";
    }

    String keyCardSignature(String identity) {
        if (identity == null) return "";
        Card card = primary();
        if (card == null) return "";
        CarImage.Packaged image = carImage();
        if (image == null || card.carImageRevision != card.view.revision) return "";
        String hash = card.canonicalCarKeyHash.isEmpty() ? image.hash() : card.canonicalCarKeyHash;
        return identity + ":" + hash;
    }

    String genericKeyCardSignature() {
        return genericKeyCardSignature(providerIdentity());
    }

    static String resolveGenericKeyCardSignature(
            String identity,
            int cardId,
            String vehicleText,
            CarImage.Packaged retainedOrLiveImage,
            String canonicalCarKeyHash,
            boolean carImageRejected,
            boolean disablesCarImage,
            boolean validReading,
            boolean loading) {
        if (identity == null || identity.isEmpty()
                || cardId <= 0 || cardId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return "";
        }
        if (vehicleText != null && !vehicleText.trim().isEmpty()) {
            return identity + ":veh_" + vehicleText.trim().replace(':', '_');
        }
        if (!loading && !disablesCarImage && !carImageRejected && retainedOrLiveImage != null) {
            String hash = (canonicalCarKeyHash == null || canonicalCarKeyHash.isEmpty())
                    ? retainedOrLiveImage.hash()
                    : canonicalCarKeyHash;
            if (hash != null && !hash.isEmpty()) {
                return identity + ":" + hash;
            }
        }
        if ((disablesCarImage || validReading) && !loading) {
            return identity + ":card_" + cardId;
        }
        return "";
    }

    String genericKeyCardSignature(String identity) {
        if (identity == null || !GenericKeyEligibility.supportsBrand(config, true)) return "";
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) return "";
        String vehicle = (config.external() && !config.mileageValue.isEmpty()) ? liVehicle().trim() : "";
        boolean loading = effectiveCardLoading(card);
        CarImage.Packaged image = carImage();
        return resolveGenericKeyCardSignature(
                identity,
                card.id,
                vehicle,
                image,
                card.canonicalCarKeyHash,
                card.carImageRejected,
                currentCardDisablesCarImage(),
                card.validReading,
                loading);
    }

    static final long CONTROL_STATE_RENDER_WINDOW_MS = 25_000L;
    static final int MAX_STATE_RENDER_COMPATIBLE_HASHES = 12;

    static Set<String> mergeCompatibleStateRenderHashes(
            Set<String> previousCompatible,
            String previousCanonical,
            Set<String> freshCompatible,
            int maxEntries) {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        if (freshCompatible != null) {
            for (String h : freshCompatible) {
                if (h != null && !h.isEmpty()) merged.add(h);
            }
        }
        if (previousCanonical != null && !previousCanonical.isEmpty()
                && (maxEntries <= 0 || merged.size() < maxEntries)) {
            merged.add(previousCanonical);
        }
        if (previousCompatible != null) {
            for (String h : previousCompatible) {
                if (maxEntries > 0 && merged.size() >= maxEntries) break;
                if (h != null && !h.isEmpty()) merged.add(h);
            }
        }
        return Collections.unmodifiableSet(merged);
    }

    Boolean separateLockSlotsExplicitState(Map<CarAction, Control> controls) {
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || effectiveCardLoading(card)) return null;
        Map<CarAction, Control> resolved = controls != null ? controls : resolve();
        if (resolved == null || resolved.isEmpty()) return null;
        Control unlock = resolved.get(CarAction.UNLOCK);
        Control lock = resolved.get(CarAction.LOCK);
        String unlockSlot = unlock == null ? "" : unlock.effectiveSlot();
        String lockSlot = lock == null ? "" : lock.effectiveSlot();
        String unlockLabel = !unlockSlot.isEmpty() ? tree.slotVisibleLabelText(card.view, unlockSlot) : "";
        String lockLabel = !lockSlot.isEmpty() ? tree.slotVisibleLabelText(card.view, lockSlot) : "";
        return WidgetReadBackJudge.parseSeparateLockSlotsExplicitState(unlockLabel, lockLabel);
    }

    record GenericLockCheck(CarAction action, Target target, Boolean locked, ControlDirection direction,
                            String reason, boolean needsRefresh, long observedAt, long revision,
                            boolean separateButtons) {
        static GenericLockCheck blocked(String reason, boolean needsRefresh, boolean separateButtons) {
            return new GenericLockCheck(null, null, null, null, reason, needsRefresh, 0L, -1L, separateButtons);
        }

        boolean newerThan(long dispatchedRevision, long dispatchedWallMs) {
            return revision > dispatchedRevision || (observedAt > 0L && observedAt > dispatchedWallMs);
        }

        boolean confirms(int cardId, String slot, long dispatchedRevision, long dispatchedWallMs,
                         ControlDirection requestedDirection) {
            if (separateButtons || locked == null || target == null || requestedDirection == null) return false;
            if (target.cardId() != cardId || !target.slot().equals(slot)) return false;
            if (!newerThan(dispatchedRevision, dispatchedWallMs)) return false;
            boolean expectedLocked = requestedDirection == ControlDirection.LOCK;
            return locked == expectedLocked;
        }
    }

    static boolean hasResolvedSeparateLockControls(Map<CarAction, Control> controls) {
        if (controls == null) return false;
        Control unlock = controls.get(CarAction.UNLOCK);
        Control lock = controls.get(CarAction.LOCK);
        return unlock != null && unlock.target() != null
                && lock != null && lock.target() != null
                && lock.target().direction() == ControlDirection.LOCK
                && lock.target().lockState().isEmpty();
    }

    boolean usesSeparateLockControls() {
        if (GenericKeyEligibility.widgetLockMode(config) == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS) {
            return true;
        }
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) {
            return false;
        }
        List<WidgetTree.Button> liveButtons = buttons(card);
        return hasDualDirectionalLockButtons(config, liveButtons)
                || hasCompanionSeparateUnlockAndLockButtons(config, liveButtons)
                || hasSupplementalSeparateUnlockButton(config, liveButtons)
                || (card.lastMapped.containsValue(CarAction.UNLOCK)
                        && (card.lastMapped.containsValue(CarAction.LOCK)
                                || !config.explicitlyDeclaresControlAction(CarAction.UNLOCK)));
    }

    GenericLockCheck checkGenericAutomaticLock(long now,
                                               ControlDirection desiredDirection,
                                               ControlDirection allowStaleDirection,
                                               boolean allowInferredStaleUnlock) {
        GenericKeyEligibility.LockMode mode = GenericKeyEligibility.widgetLockMode(config);
        boolean separate = mode == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS
                || (mode == GenericKeyEligibility.LockMode.STATEFUL_SINGLE && usesSeparateLockControls());
        Card card = primary();
        if (mode == GenericKeyEligibility.LockMode.NONE || card == null) {
            return GenericLockCheck.blocked("请先绑定" + config.name + "官方小组件", false, separate);
        }
        if (!hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) {
            return GenericLockCheck.blocked("请在" + config.name + "小组件登录并显示车辆", false, separate);
        }
        if (tree.confirmationVisible(card.view)) {
            return GenericLockCheck.blocked("官方小组件正在等待确认", false, separate);
        }
        if (separate) {
            if (effectiveCardLoading(card)) {
                return GenericLockCheck.blocked("官方卡片正在获取车况", true, true);
            }
            if (!card.validReading) {
                return GenericLockCheck.blocked("正在刷新" + config.name + "车况后执行", true, true);
            }
            if (desiredDirection == null) {
                return new GenericLockCheck(null, null, null, null, "", false,
                        freshLockObservedAt(card, now), card.view.revision, true);
            }
            CarAction desiredAction = desiredDirection == ControlDirection.UNLOCK ? CarAction.UNLOCK : CarAction.LOCK;
            Control control = resolve().get(desiredAction);
            if (control != null && "loading".equals(control.slotState())) {
                return GenericLockCheck.blocked("官方卡片正在获取车况", true, true);
            }
            if (control == null || !control.ready() || control.target() == null) {
                String btn = desiredDirection == ControlDirection.UNLOCK ? "解锁" : "上锁";
                return GenericLockCheck.blocked("官方卡片的" + btn + "按钮当前不可用", false, true);
            }
            Target target = control.target();
            if (desiredDirection == ControlDirection.LOCK && target.direction() != ControlDirection.LOCK) {
                return GenericLockCheck.blocked("官方卡片上锁按钮方向未证实", false, true);
            }
            long observedAt = Math.max(freshLockObservedAt(card, now), cachedLockObservedAt(now));
            return new GenericLockCheck(desiredAction, target, null, desiredDirection, "", false,
                    observedAt, card.view.revision, true);
        }

        long observedAtWallMs = freshLockObservedAt(card, now);
        long cachedAt = cachedLockObservedAt(now);
        boolean allowUnboundedStale = allowStaleDirection == ControlDirection.UNLOCK;
        boolean fallbackValidReading = observedAtWallMs <= 0L
                && (KeyLockRefreshCoordinator.canFallbackToStaleState(
                        allowStaleDirection, allowUnboundedStale, now, cachedAt)
                        || (allowUnboundedStale && allowInferredStaleUnlock));
        if (observedAtWallMs <= 0L && !fallbackValidReading) {
            return GenericLockCheck.blocked("正在刷新" + config.name + "车况核对锁态", true, false);
        }
        Control control = resolve().get(CarAction.LOCK);
        if (control != null && "loading".equals(control.slotState())) {
            if (allowUnboundedStale && card.lastLockTarget != null
                    && (allowInferredStaleUnlock || card.lastLockTarget.direction() == ControlDirection.UNLOCK)) {
                Boolean lastLocked = card.lastLockTarget.direction() == ControlDirection.UNLOCK
                        ? Boolean.TRUE
                        : (card.lastLockTarget.direction() == ControlDirection.LOCK ? Boolean.FALSE : null);
                return new GenericLockCheck(CarAction.LOCK, card.lastLockTarget, lastLocked,
                        card.lastLockTarget.direction(), "", false, cachedAt, card.lastLockTarget.revision(), false);
            }
            return GenericLockCheck.blocked("官方卡片正在获取车况", true, false);
        }
        if (control == null || !control.ready() || control.target() == null) {
            boolean staleOwnerCard = config.ownerButtons != null
                    && card.latest.updatedAt() > 0L
                    && (now - card.latest.updatedAt() > EXTERNAL_CONTROL_MAX_AGE_MS);
            return GenericLockCheck.blocked(
                    staleOwnerCard ? "车况已超期，正在刷新" + config.name + "小组件" : "官方卡片的车锁按钮当前不可用",
                    staleOwnerCard, false);
        }
        Target target = control.target();
        WidgetTree.Button button = null;
        for (WidgetTree.Button candidate : buttons(card)) {
            if (!candidate.role().isEmpty() || candidate.match() == null
                    || candidate.match().action() != CarAction.LOCK) continue;
            if (button != null) {
                return GenericLockCheck.blocked("官方卡片有多个车锁按钮，请核对", false, false);
            }
            button = candidate;
        }
        if (button == null) {
            return GenericLockCheck.blocked("官方卡片车锁图标未证实，需核对", false, false);
        }
        ControlDirection liveDirection = !button.match().lockState().isEmpty()
                ? ControlDirection.forLockState(button.match().lockState())
                : button.match().direction();
        if (liveDirection == null || liveDirection != target.direction()
                || !button.slot().equals(target.slot()) || !button.fingerprint().equals(target.fingerprint())) {
            return GenericLockCheck.blocked("官方卡片车锁方向未证实，需核对", false, false);
        }
        card.lastLockTarget = target;
        Boolean isLocked = liveDirection == ControlDirection.UNLOCK ? Boolean.TRUE : Boolean.FALSE;
        if (observedAtWallMs <= 0L) {
            if (liveDirection != allowStaleDirection && !(allowUnboundedStale && allowInferredStaleUnlock)) {
                return GenericLockCheck.blocked("正在刷新" + config.name + "车况核对车锁状态", true, false);
            }
            observedAtWallMs = cachedAt;
        }
        return new GenericLockCheck(CarAction.LOCK, target, isLocked, liveDirection, "", false,
                observedAtWallMs, card.view.revision, false);
    }

    enum KeySignatureMatch {
        EXACT,
        MIGRATABLE,
        MISMATCH
    }

    static boolean sameAppVersionAndCarImage(String saved, String live) {
        if (saved == null || live == null || saved.isEmpty() || live.isEmpty()) return false;
        if (saved.equals(live)) return true;
        String[] savedParts = saved.split(":");
        String[] liveParts = live.split(":");
        if (savedParts.length == 3 && liveParts.length == 3) {
            return savedParts[0].equals(liveParts[0]) && savedParts[2].equals(liveParts[2]);
        }
        // Tolerate legacy 4-segment signatures (version:updateTime:nightMask:hash) and updateTime refreshes.
        return savedParts.length == 4 && liveParts.length == 3
                && savedParts[0].equals(liveParts[0])
                && savedParts[3].equals(liveParts[2]);
    }

    static boolean sameSignatureVersion(String saved, String live) {
        if (saved == null || live == null || saved.isEmpty() || live.isEmpty()) return false;
        String[] savedParts = saved.split(":");
        String[] liveParts = live.split(":");
        return savedParts.length >= 3 && liveParts.length >= 3 && savedParts[0].equals(liveParts[0]);
    }

    static boolean isCardFallbackSignatureToken(String token, int cardId) {
        return cardId > 0
                && cardId != AppWidgetManager.INVALID_APPWIDGET_ID
                && token != null
                && token.equals("card_" + cardId);
    }

    static boolean isVehicleImageSignatureToken(String token) {
        return token != null
                && !token.isEmpty()
                && !token.startsWith("card_")
                && !token.startsWith("veh_");
    }

    static boolean hasDistinctVehicleImageSignatureTokens(String saved, String live) {
        if (saved == null || live == null || saved.isEmpty() || live.isEmpty()) {
            return false;
        }
        String[] savedParts = saved.split(":");
        String[] liveParts = live.split(":");
        if ((savedParts.length != 3 && savedParts.length != 4) || liveParts.length != 3) {
            return false;
        }
        String savedToken = savedParts[savedParts.length - 1];
        String liveToken = liveParts[2];
        return isVehicleImageSignatureToken(savedToken)
                && isVehicleImageSignatureToken(liveToken)
                && !savedToken.equals(liveToken);
    }

    static boolean canAutoMigrateSingleGarageCarArtwork(
            String saved,
            String live,
            boolean singleGarageAntiCrossoverAllowed,
            boolean lockControlsRecognized) {
        return singleGarageAntiCrossoverAllowed
                && lockControlsRecognized
                && hasDistinctVehicleImageSignatureTokens(saved, live);
    }

    static boolean canAutoHealSingleVehicleCarImageSignature(GarageApp app) {
        if (app == null) return false;
        VehicleProfileStore store = app.vehicleProfiles();
        VehicleProfileStore.Fleet fleet = store == null ? VehicleProfileStore.Fleet.EMPTY : store.fleet();
        if (fleet.vehicles.size() > 1) return false;
        if (fleet.active != null && fleet.brandCount(fleet.active) >= 2) return false;
        return app.evaluateActiveAntiCrossover().verdict() == VehicleIdentityAnchor.VerdictKind.ALLOW;
    }

    static boolean isRecognizedSeparateUnlockControl(Control unlock) {
        if (unlock == null) return false;
        if (unlock.ready() && unlock.target() != null) return true;
        return "loading".equals(unlock.slotState()) && !unlock.effectiveSlot().isEmpty();
    }

    static boolean isRecognizedSeparateLockControl(Control lock) {
        if (lock == null) return false;
        if (lock.ready() && lock.target() != null && lock.target().direction() == ControlDirection.LOCK) {
            return true;
        }
        return "loading".equals(lock.slotState()) && !lock.effectiveSlot().isEmpty();
    }

    static KeySignatureMatch evaluateKeySignature(String saved, String live,
                                                  Set<String> liveCompatibleImageHashes,
                                                  boolean lockControlsRecognized) {
        return evaluateKeySignature(
                saved,
                live,
                liveCompatibleImageHashes,
                lockControlsRecognized,
                AppWidgetManager.INVALID_APPWIDGET_ID);
    }

    static KeySignatureMatch evaluateKeySignature(String saved, String live,
                                                  Set<String> liveCompatibleImageHashes,
                                                  boolean lockControlsRecognized,
                                                  int boundCardId) {
        if (saved == null || live == null || saved.isEmpty() || live.isEmpty()) {
            return KeySignatureMatch.MISMATCH;
        }
        if (saved.equals(live)) return KeySignatureMatch.EXACT;
        String[] savedParts = saved.split(":");
        String[] liveParts = live.split(":");
        if ((savedParts.length != 3 && savedParts.length != 4) || liveParts.length != 3) {
            return KeySignatureMatch.MISMATCH;
        }
        String savedVersion = savedParts[0];
        String liveVersion = liveParts[0];
        String savedToken = savedParts[savedParts.length - 1];
        String liveToken = liveParts[2];
        if (savedToken.isEmpty() || liveToken.isEmpty()) return KeySignatureMatch.MISMATCH;

        boolean sameVersion = savedVersion.equals(liveVersion);
        boolean exactToken = savedToken.equals(liveToken);
        boolean compatibleImageToken = !exactToken
                && liveCompatibleImageHashes != null
                && liveCompatibleImageHashes.contains(savedToken)
                && liveCompatibleImageHashes.contains(liveToken);
        if (exactToken || compatibleImageToken) {
            if (sameVersion) {
                return exactToken && savedParts.length == 3
                        ? KeySignatureMatch.EXACT
                        : KeySignatureMatch.MIGRATABLE;
            }
            return lockControlsRecognized ? KeySignatureMatch.MIGRATABLE : KeySignatureMatch.MISMATCH;
        }

        if (isCardFallbackSignatureToken(savedToken, boundCardId)
                && isVehicleImageSignatureToken(liveToken)) {
            return (sameVersion || lockControlsRecognized)
                    ? KeySignatureMatch.MIGRATABLE
                    : KeySignatureMatch.MISMATCH;
        }
        if (isVehicleImageSignatureToken(savedToken)
                && isCardFallbackSignatureToken(liveToken, boundCardId)) {
            return (sameVersion || lockControlsRecognized)
                    ? KeySignatureMatch.EXACT
                    : KeySignatureMatch.MISMATCH;
        }

        return KeySignatureMatch.MISMATCH;
    }

    boolean isLoadingPrimaryCard() {
        Card card = primary();
        return card == null || !hasNormalLayout(card) || effectiveCardLoading(card)
                || (config.external() && !card.validReading);
    }

    boolean isAnyControlOrPrimaryCardLoading() {
        if (isLoadingPrimaryCard()) return true;
        Card card = primary();
        return card != null && tree.anyControlSlotLoading(card.view);
    }

    boolean hasRecognizedKeyLockControl() {
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)
                || effectiveCardLoading(card)) {
            return false;
        }
        Map<CarAction, Control> controls = resolve();
        if (config == BrandConfig.LYNKCO) {
            return controls.values().stream()
                    .anyMatch(c -> c != null && c.ready() && c.target() != null && c.target().isLynkLock());
        }
        if (GenericKeyEligibility.widgetLockMode(config) == GenericKeyEligibility.LockMode.SEPARATE_BUTTONS
                || hasResolvedSeparateLockControls(controls)) {
            Control unlock = controls.get(CarAction.UNLOCK);
            Control lock = controls.get(CarAction.LOCK);
            return isRecognizedSeparateUnlockControl(unlock)
                    && isRecognizedSeparateLockControl(lock);
        }
        Control lock = controls.get(CarAction.LOCK);
        if (lock != null && lock.ready() && lock.target() != null && lock.target().direction() != null) {
            return true;
        }
        return card.lastLockTarget != null && card.lastLockTarget.cardId() == card.id
                && card.lastLockTarget.direction() != null;
    }

    KeySignatureMatch evaluatePrimaryKeySignature(String saved, String live) {
        Card card = primary();
        Set<String> compatibleHashes = card == null ? Set.of() : card.compatibleCarKeyHashes;
        int cardId = card == null ? AppWidgetManager.INVALID_APPWIDGET_ID : card.id;
        return evaluateKeySignature(saved, live, compatibleHashes, hasRecognizedKeyLockControl(), cardId);
    }

    boolean hasPersistedCard(int cardId) {
        if (cardId == AppWidgetManager.INVALID_APPWIDGET_ID) return false;
        if (cards.containsKey(cardId)) return true;
        try {
            JSONArray saved = new JSONArray(prefs.getString(cardsKey, "[]"));
            for (int i = 0; i < saved.length(); i++) {
                if (saved.getJSONObject(i).optInt("id", AppWidgetManager.INVALID_APPWIDGET_ID) == cardId) {
                    return true;
                }
            }
        } catch (JSONException ignored) {
        }
        return false;
    }

    PhoneLockCheck checkGalaxyPhoneLock(long now) {
        return checkGalaxyPhoneLock(now, null, false);
    }

    PhoneLockCheck checkGalaxyPhoneLock(long now, ControlDirection allowStaleDirection) {
        return checkGalaxyPhoneLock(now, allowStaleDirection, false);
    }

    PhoneLockCheck checkGalaxyPhoneLock(long now, ControlDirection allowStaleDirection,
                                        boolean allowInferredStaleUnlock) {
        Card card = primary();
        if (config != BrandConfig.GALAXY || card == null) {
            return new PhoneLockCheck(null, "请先绑定银河官方小组件");
        }
        long observedAtWallMs = freshLockObservedAt(card, now);
        long cachedAt = cachedLockObservedAt(now);
        boolean allowUnboundedStale = allowStaleDirection == ControlDirection.UNLOCK;
        boolean fallbackValidReading = observedAtWallMs <= 0L
                && (KeyLockRefreshCoordinator.canFallbackToStaleState(
                        allowStaleDirection, allowUnboundedStale, now, cachedAt)
                        || allowUnboundedStale && allowInferredStaleUnlock);
        if (observedAtWallMs <= 0L && !fallbackValidReading) {
            return new PhoneLockCheck(null, "请刷新银河车况后重新核对车锁", true);
        }
        Control control = resolve().get(CarAction.LOCK);
        if (control != null && "loading".equals(control.slotState())) {
            if (allowUnboundedStale && card.lastLockTarget != null
                    && (allowInferredStaleUnlock || card.lastLockTarget.direction() == ControlDirection.UNLOCK)) {
                return new PhoneLockCheck(card.lastLockTarget, "", false, cachedAt, card.lastLockTarget.revision());
            }
            return new PhoneLockCheck(null, "官方卡片正在获取车况", true);
        }
        if (control == null || !control.ready() || control.target() == null) {
            return new PhoneLockCheck(null, "官方卡片的车锁按钮当前不可用");
        }
        Target target = control.target();
        WidgetTree.Button button = null;
        for (WidgetTree.Button candidate : buttons(card)) {
            if (!candidate.role().isEmpty() || candidate.match() == null
                    || candidate.match().action() != CarAction.LOCK) continue;
            if (button != null) return new PhoneLockCheck(null, "官方卡片有多个车锁按钮，请核对");
            button = candidate;
        }
        if (button == null) return new PhoneLockCheck(null, "官方卡片车锁图标未证实，需核对");
        ControlDirection liveDirection = ControlDirection.forLockState(button.match().lockState());
        if (liveDirection == null || liveDirection != target.direction()
                || !button.slot().equals(target.slot()) || !button.fingerprint().equals(target.fingerprint())) {
            return new PhoneLockCheck(null, "官方卡片车锁方向未证实，需核对");
        }
        card.lastLockTarget = target;
        if (observedAtWallMs <= 0L) {
            if (liveDirection != allowStaleDirection && !(allowUnboundedStale && allowInferredStaleUnlock)) {
                return new PhoneLockCheck(null,
                        allowStaleDirection == ControlDirection.UNLOCK
                                ? "请刷新银河车况后重新核对解锁状态" : "请刷新银河车况后重新核对上锁状态",
                        true);
            }
            observedAtWallMs = cachedAt;
        }
        return new PhoneLockCheck(target, "", false, observedAtWallMs, card.view.revision);
    }

    Target lastKnownLockTarget() {
        Card card = primary();
        return card == null ? null : card.lastLockTarget;
    }

    long liveLockEventAt() {
        Card card = primary();
        if (card == null || showsUnavailable(card) || card.latest.updatedAt() <= 0L) return 0L;
        return Math.max(card.liveLockEventWall, card.latest.updatedAt());
    }

    long freshLockObservedAt(Card card, long now) {
        return card.validReading ? lockObservedAt(card.latest.updatedAt(), card.confirmedReadingWall,
                card.confirmedReadingElapsed, now, SystemClock.elapsedRealtime()) : 0L;
    }

    long cachedLockObservedAt(long now) {
        Card card = primary();
        if (card == null || showsUnavailable(card) || card.latest.updatedAt() <= 0L) return 0L;
        long report = card.latest.updatedAt();
        long age = SystemClock.elapsedRealtime() - card.confirmedReadingElapsed;
        return card.confirmedReadingElapsed >= 0L && age >= 0L
                && age <= KeyLockRefreshCoordinator.MAX_STALE_LOCK_AGE_MS && card.confirmedReadingWall <= now
                ? Math.max(card.confirmedReadingWall, report) : report;
    }

    static boolean isOwnerStrictRefreshStale(boolean hasOwnerButtons, boolean strictRefresh,
                                             boolean normalLayout, boolean validReading,
                                             boolean guest, boolean loading, boolean confirming,
                                             long updatedAt, long readingAgeMs) {
        return hasOwnerButtons && strictRefresh && normalLayout && validReading
                && !guest && !loading && !confirming && updatedAt > 0L
                && (readingAgeMs < 0L || readingAgeMs > EXTERNAL_CONTROL_MAX_AGE_MS);
    }

    @Override public boolean isStrictRefreshStale() {
        if (config.ownerButtons == null || config.readOnly()
                || !ConfirmationCoordinator.readStrictRefresh(prefs, config)) {
            return false;
        }
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || (config.external() && !card.validReading)) {
            return false;
        }
        long age = externalControlReadingAgeMs(card.latest.updatedAt(), card.confirmedReadingElapsed,
                System.currentTimeMillis(), SystemClock.elapsedRealtime());
        return isOwnerStrictRefreshStale(true, true, true, card.validReading,
                tree.showsGuest(card.view), tree.loading(card.view), tree.confirmationVisible(card.view),
                card.latest.updatedAt(), age);
    }

    long externalControlReadingAgeMs(long nowWallMs) {
        Card card = primary();
        if (card == null || (config.external() && (!hasNormalLayout(card) || !card.validReading))) {
            return Long.MAX_VALUE;
        }
        return externalControlReadingAgeMs(card.latest.updatedAt(), card.confirmedReadingElapsed,
                nowWallMs, SystemClock.elapsedRealtime());
    }

    static boolean shouldPreserveExternalReading(boolean external, boolean normalLayout,
                                                 boolean loading, boolean hasPreviousReading,
                                                 boolean refreshing) {
        return shouldPreserveExternalReading(external, normalLayout, loading, hasPreviousReading, refreshing, false);
    }

    static boolean shouldPreserveExternalReading(boolean external, boolean normalLayout,
                                                 boolean loading, boolean hasPreviousReading,
                                                 boolean refreshing, boolean transientTimeTip) {
        return external && normalLayout && hasPreviousReading && (loading || refreshing || transientTimeTip);
    }

    static boolean shouldAdoptExternalReadingWhileHeaderLoading(
            boolean external,
            boolean normalLayout,
            boolean headerLoading,
            boolean confirmationVisible,
            boolean anySlotLoading,
            boolean transientTimeTip,
            boolean activeRefreshOnCard,
            boolean hasPriorValidReading,
            long priorUpdatedAt,
            long candidateUpdatedAt) {
        if (!external || !normalLayout || !headerLoading
                || confirmationVisible || anySlotLoading || transientTimeTip || activeRefreshOnCard
                || candidateUpdatedAt <= 0L) {
            return false;
        }
        return !hasPriorValidReading || candidateUpdatedAt > priorUpdatedAt;
    }

    static boolean shouldBypassStalledExternalHeaderLoading(
            boolean external,
            boolean normalLayout,
            boolean headerLoading,
            boolean activeRefreshOnCard,
            boolean hasValidReading,
            boolean guestVisible,
            boolean confirmationVisible,
            boolean anySlotLoading,
            boolean transientTimeTip) {
        if (!headerLoading) return true;
        return external
                && normalLayout
                && !activeRefreshOnCard
                && hasValidReading
                && !guestVisible
                && !confirmationVisible
                && !anySlotLoading
                && !transientTimeTip;
    }

    static boolean shouldPreserveZeekrReading(boolean zeekr, boolean normalLayout,
                                              boolean hasPreviousReading, boolean loading,
                                              boolean transientStatusBanner) {
        return zeekr && normalLayout && hasPreviousReading && (loading || transientStatusBanner);
    }

    static long externalControlReadingAgeMs(long reportedWallMs, long confirmedElapsedMs,
                                            long nowWallMs, long nowElapsedMs) {
        if (reportedWallMs <= 0L) return Long.MAX_VALUE;
        long officialAge = nowWallMs - reportedWallMs;
        if (officialAge < 0L) return -1L;
        if (confirmedElapsedMs >= 0L) {
            long confirmedAge = nowElapsedMs - confirmedElapsedMs;
            if (confirmedAge >= 0L) return Math.min(officialAge, confirmedAge);
        }
        return officialAge;
    }

    static long lockObservedAt(long reported, long received, long receivedElapsed, long now, long elapsedNow) {
        if (reported <= 0 || reported > now) return 0L;
        long official = now - reported <= PHONE_KEY_LOCK_MAX_AGE_MS ? reported : 0L;
        long age = elapsedNow - receivedElapsed;
        if (received > 0 && received <= now && receivedElapsed >= 0 && age >= 0 && age <= PHONE_KEY_LOCK_MAX_AGE_MS) {
            return Math.max(official, received);
        }
        return official;
    }

    String liVehicle() {
        Card card = primary();
        return card == null ? "" : tree.liVehicle(card.view);
    }

    String officialCardVehicleName() {
        if (!config.external() || config.mileageValue == null || config.mileageValue.isEmpty()) {
            return "";
        }
        Card card = primary();
        if (card == null || !hasNormalLayout(card) || showsSetup(card)
                || showsUnavailable(card) || needsConfiguration(card)) {
            return "";
        }
        String raw = tree.liVehicle(card.view);
        return PhoneCockpitCard.isUsableOfficialVehicleName(raw) ? raw.trim() : "";
    }

    private static boolean sameTelemetryPayload(VehicleStatus a, VehicleStatus b) {
        return java.util.Objects.equals(a.totalKm(), b.totalKm())
                && java.util.Objects.equals(a.electricKm(), b.electricKm())
                && java.util.Objects.equals(a.fuelKm(), b.fuelKm())
                && java.util.Objects.equals(a.electricPercent(), b.electricPercent())
                && java.util.Objects.equals(a.fuelPercent(), b.fuelPercent())
                && java.util.Objects.equals(a.motion(), b.motion());
    }

    boolean confirmLi(Target target) {
        return confirmLi(null, target, false);
    }

    boolean confirmLi(CarAction action, Target target, boolean allowForegroundLaunch) {
        Card card = primary();
        if (config.controls == null || card == null || card.id != target.cardId()
                || !hasNormalLayout(card) || card.view.revision <= target.revision()) return false;
        layoutForScan(card);
        if (config.controls.isLiAuto()) {
            return tree.confirmLi(card.view, target, providerVersion());
        }
        if (config.controls.confirmOverlay() != null) {
            View accept = tree.confirmOverlayAcceptTarget(card.view, action);
            boolean clicked = accept != null && performWidgetClick(accept, allowForegroundLaunch);
            if (clicked) {
                long nowElapsed = SystemClock.elapsedRealtime();
                card.overlaySettleUntilElapsed = nowElapsed + OVERLAY_SETTLE_WINDOW_MS;
                card.markControlStateRenderWindow(
                        nowElapsed + CONTROL_STATE_RENDER_WINDOW_MS, officialCardVehicleName());
            }
            return clicked;
        }
        return false;
    }

    void cancelOfficialOverlayIfVisible(int cardId) {
        Card card = cards.get(cardId);
        if (config.controls == null || config.controls.confirmOverlay() == null
                || card == null || !hasNormalLayout(card)) return;
        layoutForScan(card);
        View cancel = tree.confirmOverlayCancelTarget(card.view);
        if (cancel != null) {
            try {
                cancel.performClick();
            } catch (RuntimeException ignored) {
            }
        }
    }

    boolean isScreenInteractive() {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isInteractive();
    }

    boolean isKeyguardLocked() {
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return keyguard == null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked();
    }

    boolean clickAuthorizedControl(CarAction action, Target authorized) {
        return clickAuthorizedControl(action, authorized, false, false);
    }

    boolean clickAuthorizedControl(CarAction action, Target authorized, boolean allowLoadingFallback) {
        return clickAuthorizedControl(action, authorized, allowLoadingFallback, false);
    }

    boolean clickAuthorizedControl(CarAction action, Target authorized,
                                   boolean allowLoadingFallback, boolean allowForegroundLaunch) {
        Card card = primary();
        if (card == null || card.id != authorized.cardId()) return false;
        // wireState() embeds control state in replies, so listeners can call resolve() while execute()
        // is on the stack. Keep the authorized revision for dispatch and inspect the fresh tree only.
        if (config.ownerButtons != null && card.view.revision > authorized.revision()
                && !hasNormalLayout(card)) return false;
        Control current = resolve().get(action);
        if (current != null && current.ready() && authorized.equals(current.target())
                && card.view.revision == authorized.revision()) {
            WidgetTree.Button button = findButton(buttons(card), authorized);
            boolean clicked = button != null && performWidgetClick(button.view(), allowForegroundLaunch, action);
            if (clicked) {
                long nowElapsed = SystemClock.elapsedRealtime();
                card.resetSlotLoadingWindow(authorized.slot(), nowElapsed);
                card.markControlStateRenderWindow(
                        nowElapsed + CONTROL_STATE_RENDER_WINDOW_MS, officialCardVehicleName());
                if (config.externalControl()) {
                    card.markSlotDispatchSettling(authorized.slot(), card.view.revision,
                            nowElapsed + OVERLAY_SETTLE_WINDOW_MS);
                }
            }
            return clicked;
        }
        if (allowLoadingFallback && action == CarAction.LOCK && current != null && "loading".equals(current.slotState())
                && card.lastLockTarget != null && card.lastLockTarget.slot().equals(authorized.slot())) {
            View slotView = tree.slotClickTarget(card.view, authorized.slot());
            boolean clicked = slotView != null && performWidgetClick(slotView, allowForegroundLaunch, action);
            if (clicked) {
                long nowElapsed = SystemClock.elapsedRealtime();
                card.resetSlotLoadingWindow(authorized.slot(), nowElapsed);
                card.markControlStateRenderWindow(
                        nowElapsed + CONTROL_STATE_RENDER_WINDOW_MS, officialCardVehicleName());
                if (config.externalControl()) {
                    card.markSlotDispatchSettling(authorized.slot(), card.view.revision,
                            nowElapsed + OVERLAY_SETTLE_WINDOW_MS);
                }
            }
            return clicked;
        }
        return false;
    }

    enum SecondTapOutcome {
        CLICKED_SECOND_TAP,
        WAIT_SLOT_LOADING,
        ALREADY_COMPLETED_FIRST_TAP,
        ABORTED
    }

    static SecondTapOutcome evaluateDoubleTapReadiness(Target firstTarget,
                                                       boolean treeLoading,
                                                       Control current,
                                                       String expectedVehicle,
                                                       String currentVehicle) {
        if (firstTarget == null) return SecondTapOutcome.ABORTED;
        if (expectedVehicle != null && !expectedVehicle.isEmpty()
                && !expectedVehicle.equals(currentVehicle == null ? "" : currentVehicle)) {
            return SecondTapOutcome.ABORTED;
        }
        if (treeLoading || (current != null && "loading".equals(current.slotState()))) {
            return SecondTapOutcome.WAIT_SLOT_LOADING;
        }
        if (current == null || !current.ready() || current.target() == null) {
            return SecondTapOutcome.ABORTED;
        }
        Target currentTarget = current.target();
        if (currentTarget.cardId() != firstTarget.cardId()
                || !firstTarget.slot().equals(currentTarget.slot())) {
            return SecondTapOutcome.ABORTED;
        }
        if (!firstTarget.title().equals(currentTarget.title())
                || !java.util.Objects.equals(firstTarget.direction(), currentTarget.direction())
                || !firstTarget.lockState().equals(currentTarget.lockState())) {
            return SecondTapOutcome.ALREADY_COMPLETED_FIRST_TAP;
        }
        return SecondTapOutcome.CLICKED_SECOND_TAP;
    }

    SecondTapOutcome attemptDoubleTap(CarAction action,
                                      Target firstTarget,
                                      String expectedVehicle,
                                      boolean allowForegroundLaunch) {
        if (action == null || firstTarget == null) return SecondTapOutcome.ABORTED;
        Card card = primary();
        if (config.controls == null || card == null || card.id != firstTarget.cardId()
                || !hasNormalLayout(card) || showsSetup(card) || showsUnavailable(card)) {
            return SecondTapOutcome.ABORTED;
        }
        layoutForScan(card);
        String currentVehicle = config.mileageValue.isEmpty() ? "" : liVehicle();
        boolean treeLoading = effectiveCardLoading(card);
        Control current = treeLoading ? null : resolve().get(action);
        SecondTapOutcome readiness = evaluateDoubleTapReadiness(
                firstTarget, treeLoading, current, expectedVehicle, currentVehicle);
        if (readiness != SecondTapOutcome.CLICKED_SECOND_TAP) {
            return readiness;
        }
        Target currentTarget = current.target();
        WidgetTree.Button button = findButton(buttons(card), currentTarget);
        boolean clicked = button != null && performWidgetClick(button.view(), allowForegroundLaunch, action);
        if (!clicked) return SecondTapOutcome.ABORTED;
        long nowElapsed = SystemClock.elapsedRealtime();
        card.resetSlotLoadingWindow(currentTarget.slot(), nowElapsed);
        card.markControlStateRenderWindow(
                nowElapsed + CONTROL_STATE_RENDER_WINDOW_MS, officialCardVehicleName());
        card.markSlotDispatchSettling(currentTarget.slot(), card.view.revision,
                nowElapsed + OVERLAY_SETTLE_WINDOW_MS);
        return SecondTapOutcome.CLICKED_SECOND_TAP;
    }

    private void maybeRunStaticExecutionProbe(
            Card card,
            List<WidgetTree.Button> scannedButtons,
            Map<String, CarAction> resolvedSlots) {
        ExecutionProbeListener listener = executionProbeListener;
        if (listener == null
                || card == null
                || config.controls == null
                || config.controls.executionMode() != ForegroundLaunchPolicy.ExecutionMode.AUTO
                || resolvedSlots == null
                || resolvedSlots.isEmpty()
                || card.probedIntentRevision == card.view.revision) {
            return;
        }
        card.probedIntentRevision = card.view.revision;
        if (scannedButtons == null || scannedButtons.isEmpty()) {
            return;
        }
        Map<CarAction, ForegroundLaunchPolicy.ClickTargetKind> probed = new LinkedHashMap<>();
        for (WidgetTree.Button btn : scannedButtons) {
            if (btn == null || btn.view() == null) continue;
            CarAction mappedAction = resolvedSlots.get(btn.slot());
            if (mappedAction == null) continue;
            ForegroundLaunchPolicy.ClickTargetKind kind =
                    WidgetPendingIntentProbe.inspectViewClickTarget(btn.view());
            if (kind != ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN || !probed.containsKey(mappedAction)) {
                probed.put(mappedAction, kind);
            }
        }
        if (probed.isEmpty()) {
            return;
        }
        if (cachedOnlyWidgetReceivers == null) {
            cachedOnlyWidgetReceivers = WidgetPendingIntentProbe.inspectPackageHasOnlyWidgetReceivers(
                    context, config.packageName, providerName);
        }
        listener.onStaticControlSlotsProbed(probed, Boolean.TRUE.equals(cachedOnlyWidgetReceivers));
    }

    private boolean performWidgetClick(View targetView, boolean allowForegroundLaunch) {
        return performWidgetClick(targetView, allowForegroundLaunch, null);
    }

    private boolean performWidgetClick(View targetView, boolean allowForegroundLaunch, CarAction action) {
        if (targetView == null) return false;
        boolean previous = allowForegroundLaunchClick;
        CarAction previousAction = activeClickingAction;
        allowForegroundLaunchClick = allowForegroundLaunch;
        activeClickingAction = action;
        sawActivityIntentSender = false;
        lastClickTargetKind = jumpCaller == null ? ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT
                : ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
        try {
            boolean clicked = WidgetTree.performViewOrAdapterItemClick(targetView);
            if (clicked && config.hasCollectionSlots()) {
                Card primaryCard = primary();
                if (primaryCard != null) {
                    primaryCard.view.scheduleCollectionFollowUp(COLLECTION_CLICK_SYNC_DELAYS_MS, true);
                }
            }
            return clicked;
        } finally {
            allowForegroundLaunchClick = previous;
            activeClickingAction = previousAction;
        }
    }

    private static String lynkVehicleState(Target target, LynkWidgetIcons.Evidence evidence) {
        if (target != null && target.isLynkFind()) return "stateless";
        if (target != null && target.direction() != null) {
            return switch (target.direction()) {
                case UNLOCK -> "locked";
                case LOCK -> "unlocked";
                case OPEN -> "off";
                case CLOSE -> "on";
            };
        }
        if (evidence != null && evidence.lockAppearance() != LynkWidgetIcons.LockAppearance.UNKNOWN) {
            return evidence.lockAppearance() == LynkWidgetIcons.LockAppearance.LOCKED ? "locked" : "unlocked";
        }
        if (evidence != null && evidence.toggleAppearance() != LynkWidgetIcons.ToggleAppearance.UNKNOWN) {
            return evidence.toggleAppearance() == LynkWidgetIcons.ToggleAppearance.ON ? "on" : "off";
        }
        return "unknown";
    }

    record LynkSample(JSONObject details, Map<CarAction, Control> controls) {}

    LynkSample lynkSample(Card card) throws JSONException {
        if (config != BrandConfig.LYNKCO || card == null || card != primary()) return null;
        String version = providerVersion();
        boolean normal = hasNormalLayout(card);
        layoutForScan(card);
        List<WidgetTree.LynkSlotScan> scans = tree.lynkSlots(card.view, normal ? version : null);
        Map<CarAction, Control> controls = normal ? lynkControls(card, scans, false) : Map.of();
        JSONArray slots = new JSONArray();
        for (WidgetTree.LynkSlotScan scan : scans) {
            String slot = scan.slot();
            CarAction action = LynkWidgets.actionForSlot(slot);
            Control control = controls.get(action);
            Target target = control == null ? null : control.target();
            WidgetTree.Button button = scan.button();
            LynkWidgetIcons.Evidence evidence = scan.evidence();
            WidgetTree.LynkNodes nodes = scan.nodes();
            LynkWidgets.SlotHistory history = card.lynkSlots.get(slot);
            String signature = button == null ? "" : button.fingerprint();
            JSONArray marks = new JSONArray();
            for (Binding binding : card.bindings) {
                if (binding.mark() == null || !binding.slot().equals(slot)) continue;
                marks.put(binding.mark().observe(slot, signature,
                        button == null ? "" : button.label()).name());
            }
            slots.put(new JSONObject().put("container", slot).put("action", action.id)
                    .put("scan", scan.result().name()).put("visible", scan.visible())
                    .put("containerCount", nodes.containers()).put("visibleContainerCount", nodes.visibleContainers())
                    .put("iconCount", nodes.icons()).put("visibleIconCount", nodes.visibleIcons())
                    .put("listenerCount", nodes.listeners()).put("clickCount", nodes.clicks())
                    .put("clickNode", scan.clickNode()).put("iconWidth", nodes.width()).put("iconHeight", nodes.height())
                    .put("descriptionSource", scan.descriptionSource()).put("clickDescription", scan.clickDescription())
                    .put("iconDescription", scan.iconDescription()).put("drawableType", evidence.drawableType())
                    .put("currentType", evidence.currentType()).put("iconStatus", evidence.icon().status().name())
                    .put("silhouetteFingerprint", evidence.silhouetteFingerprint()).put("renderFingerprint", scan.renderFingerprint())
                    .put("signature", signature).put("signatureChanged", history != null && history.changedFrom(signature))
                    .put("signatureChangedRevision", history == null ? -1 : history.signatureChangedAt)
                    .put("matchedResources", new JSONArray(evidence.icon().resources()))
                    .put("classificationSource", evidence.source().name()).put("describedCategory", Target.lynkCategory(evidence.descriptionKind()))
                    .put("iconCategory", Target.lynkCategory(evidence.icon().kind()))
                    .put("category", target != null && !target.lockState().isEmpty() ? target.lockState() : Target.lynkCategory(evidence.kind()))
                    .put("lockAppearance", evidence.lockAppearance().name())
                    .put("toggleAppearance", evidence.toggleAppearance().name())
                    .put("vehicleState", lynkVehicleState(target, evidence))
                    .put("nextAction", target == null || target.direction() == null ? "" : target.direction().id)
                    .put("marks", marks).put("markInvalidatedRevision", history == null ? -1 : history.markInvalidatedAt));
        }
        return new LynkSample(new JSONObject().put("brand", config.brand.name()).put("cardId", card.id)
                .put("provider", config.provider).put("providerVersion", version == null ? JSONObject.NULL : version)
                .put("layout", card.view.layout).put("revision", card.view.revision)
                .put("capturedAt", java.time.ZonedDateTime.now().toString())
                .put("loading", tree.loading(card.view)).put("confirming", tree.confirmationVisible(card.view))
                .put("readings", new JSONObject(tree.lynkReadingTexts(card.view))).put("slots", slots), controls);
    }

    // Only an explicit wearable refresh may retry. Never repeat a vehicle action or
    // restart the timeout, and coalesce concurrent Watch/Vela requests.
    void supportWearRefresh(java.util.function.BooleanSupplier stillCurrent) {
        Refresh pending = refresh;
        if (pending == null || pending.wearRetryScheduled) return;
        pending.wearRetryScheduled = true;
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power != null && !power.isInteractive()) {
            try {
                pending.wearWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:WearRefresh");
                pending.wearWake.setReferenceCounted(false);
                pending.wearWake.acquire(REFRESH_TIMEOUT_MS + LYNK_REFRESH_BUTTON_WAIT_MS + 500L);
            } catch (RuntimeException denied) {
                pending.wearWake = null;
            }
        }
        if (config != BrandConfig.GALAXY) return;
        main.postDelayed(() -> {
            if (refresh != pending || primary() != pending.card || !stillCurrent.getAsBoolean()
                    || hasOfficialConfirmation() || !hasNormalLayout(pending.card)
                    || pending.card.view.revision != pending.revision) return;
            View button = tree.refreshLoading(pending.card.view)
                    ? tree.stalledRefreshTarget(pending.card.view) : refreshButton(pending.card);
            if (button != null) clickRefresh(button);
        }, 4_000L);
    }

    ComponentName providerComponent() {
        return providerName;
    }

    OfficialWidgetWakePolicy.PackageRuntimeState inspectOfficialPackageState() {
        return OfficialWidgetWakePolicy.inspect(context, packageName, providerName);
    }

    OfficialWidgetWakePolicy.DormancyReason cardDormancyReason(
            Card card, OfficialWidgetWakePolicy.PackageRuntimeState pkgState) {
        if (card == null) return OfficialWidgetWakePolicy.DormancyReason.NONE;
        long currentRev = card.view == null ? -1L : card.view.revision;
        card.clearNoFrameDormancyIfAdvanced(currentRev);
        return OfficialWidgetWakePolicy.resolveDormancyReason(
                pkgState, card.noFrameDormantAtRevision(), currentRev);
    }

    OfficialWidgetWakePolicy.DormancyReason primaryDormancyReason(
            OfficialWidgetWakePolicy.PackageRuntimeState pkgState) {
        return cardDormancyReason(primary(), pkgState);
    }

    void markPrimaryNoFrameDormant(long atRevision) {
        Card card = primary();
        if (card != null) {
            card.markNoFrameDormant(atRevision);
        }
    }

    boolean nudgePrimaryProviderUpdate() {
        Card card = primary();
        return card != null && requestProviderWidgetUpdate(card);
    }

    boolean isCardEligibleForRefreshWake(Card card) {
        if (card == null) return false;
        boolean lynkNormal = config == BrandConfig.LYNKCO && hasNormalLayout(card) && !tree.loading(card.view);
        boolean confirmVisible = hasOfficialConfirmation()
                || (config == BrandConfig.LYNKCO && tree.confirmationVisible(card.view));
        return OfficialWidgetWakePolicy.isCardEligibleForRefreshWake(
                config.readOnly(),
                true,
                needsConfiguration(card),
                confirmVisible,
                refreshButton(card) != null,
                lynkNormal,
                showsSetup(card) || showsUnavailable(card));
    }

    void refresh(RefreshResult result) {
        refreshWithEvidence((state, note, evidence) -> result.accept(state, note));
    }

    void refreshWithEvidence(DetailedRefreshResult result) {
        refreshWithEvidence(result, false, false);
    }

    void refreshWithEvidence(DetailedRefreshResult result,
                             boolean userInitiatedForeground,
                             boolean proximityRefresh) {
        if (config.readOnly()) {
            result.accept("cached", "请在官方 App 刷新车况");
            return;
        }
        Card card = primary();
        if (card == null) {
            result.accept("blocked", "请先添加" + config.name + "小组件");
            return;
        }
        watchPrimaryRefresh(card);
        if (refresh != null && refresh.card == card) {
            if (userInitiatedForeground) {
                refresh.userInitiatedForeground = true;
            }
            refresh.waiters.add(result);
            return;
        }
        boolean lynk = config == BrandConfig.LYNKCO;
        if (hasOfficialConfirmation() || lynk && tree.confirmationVisible(card.view)) {
            result.accept("phone_confirm", "请先在手机处理" + config.name + "官方确认");
            return;
        }
        View button = refreshButton(card);
        if (button == null) {
            if (lynk && hasNormalLayout(card) && !tree.loading(card.view)) {
                var waiting = startRefresh(card, LYNK_REFRESH_BUTTON_WAIT_MS);
                waiting.waitingForButton = true;
                waiting.userInitiatedForeground = userInitiatedForeground;
                waiting.proximityRefresh = proximityRefresh;
                waiting.waiters.add(result);
                return;
            }
            if (needsConfiguration(card)) {
                result.accept("blocked", "请先点击「配置小组件」选择车辆与车控按钮");
                return;
            }
            boolean loading = hasNormalLayout(card) && tree.loading(card.view);
            if (WidgetConfigurationPolicy.canFallbackToProviderBroadcastRefresh(
                    config.readOnly(), false, false, loading,
                    showsUnavailable(card), showsSetup(card), isLayoutPending(card))) {
                OfficialWidgetWakePolicy.PackageRuntimeState setupPkgState = inspectOfficialPackageState();
                ActionRouter setupRouter = (context.getApplicationContext() instanceof GarageApp app)
                        ? app.actions : null;
                Refresh fallback = startRefresh(card, WidgetConfigurationPolicy.SETUP_BROADCAST_REFRESH_TIMEOUT_MS);
                fallback.setupBroadcastFallback = true;
                fallback.userInitiatedForeground = userInitiatedForeground;
                fallback.proximityRefresh = proximityRefresh;
                fallback.waiters.add(result);
                if (setupPkgState.forceStopped()
                        && setupRouter != null
                        && scheduleRefreshWakeAttempt(
                                fallback,
                                setupRouter,
                                setupPkgState,
                                OfficialWidgetWakePolicy.DormancyReason.FORCE_STOPPED,
                                true)) {
                    return;
                }
                if (!requestProviderWidgetUpdate(card)) {
                    finishRefresh("blocked", WidgetConfigurationPolicy.setupRefreshBlockedNote(config.appName));
                }
                return;
            }
            if (hasNormalLayout(card) && (!loading || config.external())) {
                requestProviderWidgetUpdate(card);
            }
            result.accept("cached", loading
                    ? config.name + "卡片正在获取车况" : "当前卡片没有可用的刷新按钮");
            return;
        }
        OfficialWidgetWakePolicy.PackageRuntimeState pkgState = inspectOfficialPackageState();
        OfficialWidgetWakePolicy.DormancyReason dormancy = cardDormancyReason(card, pkgState);
        ActionRouter router = (context.getApplicationContext() instanceof GarageApp app) ? app.actions : null;
        Refresh started = startRefresh(card, REFRESH_TIMEOUT_MS);
        started.userInitiatedForeground = userInitiatedForeground;
        started.proximityRefresh = proximityRefresh;
        started.waiters.add(result);
        if (dormancy != OfficialWidgetWakePolicy.DormancyReason.NONE
                && isCardEligibleForRefreshWake(card)
                && router != null
                && scheduleRefreshWakeAttempt(started, router, pkgState, dormancy, true)) {
            return;
        }
        clickRefresh(button);
    }

    private boolean scheduleRefreshWakeAttempt(
            Refresh pending,
            ActionRouter router,
            OfficialWidgetWakePolicy.PackageRuntimeState pkgState,
            OfficialWidgetWakePolicy.DormancyReason reason,
            boolean preWake) {
        boolean launched = router.tryWakeOfficialAppForRefresh(
                pending.userInitiatedForeground,
                pending.proximityRefresh,
                reason,
                preWake,
                () -> {
                    if (refresh != pending) return;
                    pending.pendingProviderNudge = () -> {
                        if (refresh == pending && primary() == pending.card) {
                            requestProviderWidgetUpdate(pending.card);
                        }
                    };
                    main.postDelayed(pending.pendingProviderNudge,
                            OfficialWidgetWakePolicy.PROVIDER_NUDGE_AFTER_WAKE_MS);
                    pending.pendingWakeFollowUp = () -> {
                        if (refresh != pending) return;
                        if (primary() != pending.card) {
                            finishRefresh("blocked", "车辆卡片已切换");
                            return;
                        }
                        main.removeCallbacks(refreshTimeout);
                        main.postDelayed(refreshTimeout, OfficialWidgetWakePolicy.POST_WAKE_REFRESH_TIMEOUT_MS);
                        requestProviderWidgetUpdate(pending.card);
                        View freshButton = refreshButton(pending.card);
                        if (freshButton != null) {
                            clickRefresh(freshButton);
                        }
                    };
                    main.postDelayed(pending.pendingWakeFollowUp,
                            OfficialWidgetWakePolicy.WAKE_SETTLE_DELAY_MS);
                },
                () -> {
                    if (refresh != pending) return;
                    if (preWake) {
                        main.removeCallbacks(refreshTimeout);
                        main.postDelayed(refreshTimeout, OfficialWidgetWakePolicy.POST_WAKE_REFRESH_TIMEOUT_MS);
                        View fallbackBtn = refreshButton(pending.card);
                        if (fallbackBtn != null) {
                            clickRefresh(fallbackBtn);
                            return;
                        }
                    }
                    finishTimedOutRefreshTerminal(inspectOfficialPackageState());
                });
        if (launched) {
            pending.autoWakeAttempted = true;
            main.removeCallbacks(refreshTimeout);
            main.postDelayed(refreshTimeout, OfficialWidgetWakePolicy.MAX_REFRESH_RECOVERY_EXTENSION_MS);
        }
        return launched;
    }

    boolean hasRefreshButton() {
        Card card = primary();
        return card != null && refreshButton(card) != null;
    }

    boolean isRawHeaderLoading(Card card) {
        return card != null && hasNormalLayout(card) && tree.loading(card.view);
    }

    boolean effectiveCardLoading(Card card) {
        if (card == null || !tree.loading(card.view)) return false;
        boolean bypass = shouldBypassStalledExternalHeaderLoading(
                config.external(),
                hasNormalLayout(card),
                true,
                refresh != null && refresh.card == card,
                card.validReading && card.latest.updatedAt() > 0L,
                tree.showsGuest(card.view),
                tree.confirmationVisible(card.view),
                tree.anyControlSlotLoading(card.view),
                tree.externalTransientTimeTipVisible(card.view));
        return !bypass;
    }

    boolean canUseCachedControlReading() {
        Card card = primary();
        return card != null && hasNormalLayout(card) && card.validReading && !needsConfiguration(card)
                && !effectiveCardLoading(card) && !tree.confirmationVisible(card.view);
    }

    boolean canBypassMissingRefreshButton() {
        Card card = primary();
        return canUseCachedControlReading() && refreshButton(card) == null;
    }

    private View refreshButton(Card card) {
        if (config == BrandConfig.LYNKCO) return hasNormalLayout(card) ? tree.lynkRefreshTarget(card.view) : null;
        if (config == BrandConfig.GALAXY && hasNormalLayout(card) && tree.refreshLoading(card.view)
                && (card.refreshTimedOut || card.latest.updatedAt() == 0)) {
            return tree.stalledRefreshTarget(card.view);
        }
        var button = uniqueRole(card, config.refresh);
        return button == null ? null : button.view();
    }

    private void retryLynkRefreshButton(Card card) {
        if (refresh == null || refresh.card != card || !refresh.waitingForButton || card != primary()) return;
        View button = refreshButton(card);
        if (button == null) return;
        waitForRefreshResult();
        clickRefresh(button);
    }

    private void waitForRefreshResult() {
        refresh.waitingForButton = false;
        refresh.setupBroadcastFallback = false;
        main.removeCallbacks(refreshTimeout);
        main.postDelayed(refreshTimeout, REFRESH_TIMEOUT_MS);
    }

    boolean isPrimaryLayoutPending() {
        Card card = primary();
        return card == null || isLayoutPending(card);
    }

    private static boolean isLayoutPending(Card card) {
        return card != null && (card.view.layout == null
                || card.view.layout.isEmpty()
                || "glance_app_widget_stub".equals(card.view.layout));
    }

    private boolean requestProviderWidgetUpdate(Card card) {
        if (card == null) return false;
        lastSetupProviderNudgeElapsed = SystemClock.elapsedRealtime();
        boolean dispatched = false;
        try {
            manager.updateAppWidgetOptions(card.id, widgetOptions());
            dispatched = true;
        } catch (RuntimeException ignored) {
        }
        int[] ids = new int[]{card.id};
        Intent appWidgetUpdate = new Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .setComponent(providerName)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, card.id)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        try {
            context.sendBroadcast(appWidgetUpdate);
            dispatched = true;
        } catch (RuntimeException ignored) {
        }
        for (String customAction : WidgetConfigurationPolicy.providerCustomRefreshActions(packageName)) {
            Intent custom = new Intent(customAction)
                    .setComponent(providerName)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, card.id)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            try {
                context.sendBroadcast(custom);
                dispatched = true;
            } catch (RuntimeException ignored) {
            }
        }
        if (dispatched && config.hasCollectionSlots()) {
            card.view.scheduleCollectionFollowUp(COLLECTION_CLICK_SYNC_DELAYS_MS, true);
        }
        return dispatched;
    }

    private void clickRefresh(View button) {
        boolean backgroundProximityRefresh = refresh != null
                && refresh.proximityRefresh
                && !refresh.userInitiatedForeground;
        boolean prevSuppress = suppressDirectActivityClick;
        suppressDirectActivityClick = backgroundProximityRefresh;
        sawActivityIntentSender = false;
        try {
            if (!button.performClick()) {
                finishRefresh("cached", config.name + "卡片刷新按钮暂不可用");
            } else if (backgroundProximityRefresh && sawActivityIntentSender) {
                Card primaryCard = primary();
                if (primaryCard == null || !requestProviderWidgetUpdate(primaryCard)) {
                    finishRefresh("cached", config.name + "刷新需拉起页面，已跳过后台弹屏");
                }
            } else if (config.hasCollectionSlots()) {
                Card primaryCard = primary();
                if (primaryCard != null) {
                    primaryCard.view.scheduleCollectionFollowUp(COLLECTION_CLICK_SYNC_DELAYS_MS, true);
                }
            }
        } catch (RuntimeException unavailable) {
            finishRefresh("cached", config.name + "卡片刷新暂不可用");
        } finally {
            suppressDirectActivityClick = prevSuppress;
        }
    }

    private String currentSettledControlsSignature(Card card) {
        if (card == null || card != primary() || !hasNormalLayout(card) || tree.confirmationVisible(card.view)) {
            return "";
        }
        try {
            return WidgetReadBackJudge.buildSettledControlsSignature(resolve());
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    private Refresh startRefresh(Card card, long timeoutMs) {
        refresh = new Refresh(card, currentSettledControlsSignature(card));
        main.postDelayed(refreshTimeout, timeoutMs);
        return refresh;
    }

    private void watchPrimaryRefresh(Card card) {
        if (refresh == null && !card.refreshTimedOut && card.latest.updatedAt() > 0 && hasNormalLayout(card)
                && tree.refreshLoading(card.view) && !tree.confirmationVisible(card.view)) {
            var observed = startRefresh(card, REFRESH_TIMEOUT_MS);
            observed.sawLoading = true;
            observed.observedPassively = true;
        }
    }

    void cancelRefresh(String note) {
        finishRefresh("blocked", note);
    }

    boolean showingPrimaryRefresh() {
        Card card = primary();
        return refresh != null && refresh.card == card && hasNormalLayout(card) && tree.refreshLoading(card.view);
    }

    private void finishTimedOutRefresh() {
        if (refresh == null) return;
        OfficialWidgetWakePolicy.PackageRuntimeState pkgState = inspectOfficialPackageState();
        if (refresh.setupBroadcastFallback) {
            boolean stillSetup = showsSetup(refresh.card);
            String note = pkgState.forceStopped()
                    ? OfficialWidgetWakePolicy.formatRefreshTimeoutNote(
                            config.appName, pkgState, false, false, false, false, false, "",
                            refresh.autoWakeAttempted)
                    : (stillSetup
                            ? WidgetConfigurationPolicy.setupRefreshBlockedNote(config.appName)
                            : "已请求" + config.appName + "刷新小组件，请稍候或打开" + config.appName + "核对");
            finishRefresh(stillSetup ? "blocked" : "cached", note);
            return;
        }
        long currentRev = refresh.card.view == null ? refresh.revision : refresh.card.view.revision;
        boolean noFrameDormant = OfficialWidgetWakePolicy.shouldRecordNoFrameDormancy(
                true,
                refresh.revision,
                currentRev,
                refresh.waitingForButton,
                refresh.setupBroadcastFallback,
                hasOfficialConfirmation(refresh.card.id),
                false);
        if (noFrameDormant) {
            refresh.card.markNoFrameDormant(refresh.revision);
            ActionRouter router = (context.getApplicationContext() instanceof GarageApp app) ? app.actions : null;
            if (!refresh.autoWakeAttempted
                    && isCardEligibleForRefreshWake(refresh.card)
                    && router != null
                    && scheduleRefreshWakeAttempt(
                            refresh,
                            router,
                            pkgState,
                            OfficialWidgetWakePolicy.DormancyReason.NO_FRAME_TIMEOUT,
                            false)) {
                return;
            }
        }
        finishTimedOutRefreshTerminal(pkgState);
    }

    private void finishTimedOutRefreshTerminal(OfficialWidgetWakePolicy.PackageRuntimeState pkgState) {
        if (refresh == null) return;
        boolean redrawn = refresh.card.view != null && refresh.card.view.revision > refresh.revision;
        boolean redrawnPendingConfirm = !refresh.waitingForButton
                && refresh.receivedRedrawnOldState
                && !config.hasPeriodicRedrawNoise();
        refresh.card.refreshTimedOut = !redrawnPendingConfirm;
        String note = OfficialWidgetWakePolicy.formatRefreshTimeoutNote(
                config.appName,
                pkgState,
                refresh.waitingForButton,
                redrawnPendingConfirm,
                redrawn,
                refresh.receivedSameTime,
                refresh.card.latest.updatedAt() != 0,
                refresh.card.latest.updatedLabel(),
                refresh.autoWakeAttempted);
        String weakWifi = NetworkSuppressionGate.weakWifiHint(context,
                context.getApplicationContext() instanceof GarageApp app ? app.networkSuppressionMinDbm()
                        : NetworkSuppressionGate.MIN_SUPPRESSION_RSSI_DBM);
        if (!weakWifi.isEmpty()) note = note + " · " + weakWifi;
        RefreshEvidence evidence = RefreshEvidence.timeout(
                refresh.waitingForButton, redrawn, refresh.settledSameTimeReply, redrawnPendingConfirm);
        finishRefresh("cached", note, evidence);
    }

    private void finishRefresh(String status, String note) {
        finishRefresh(status, note, RefreshEvidence.OTHER);
    }

    private void finishRefresh(String status, String note, RefreshEvidence evidence) {
        if (refresh == null) return;
        Refresh finished = refresh;
        refresh = null;
        main.removeCallbacks(refreshTimeout);
        if (finished.pendingProviderNudge != null) {
            main.removeCallbacks(finished.pendingProviderNudge);
        }
        if (finished.pendingWakeFollowUp != null) {
            main.removeCallbacks(finished.pendingWakeFollowUp);
        }
        try {
            for (DetailedRefreshResult result : finished.waiters) result.accept(status, note, evidence);
        } finally {
            if (finished.wearWake != null && finished.wearWake.isHeld()) finished.wearWake.release();
        }
    }

    private WidgetTree.Button uniqueRole(Card card, String role) {
        if (!hasNormalLayout(card)) return null;
        layoutForScan(card);
        for (WidgetTree.Button button : tree.buttons(card.view, "", false, icons)) {
            if (role.equals(button.role())) return button;
        }
        return null;
    }

    boolean hasOfficialConfirmation() {
        Card card = primary();
        return card != null && hasOfficialConfirmation(card.id);
    }

    boolean hasOfficialConfirmation(int id) {
        Card card = cards.get(id);
        return card != null && hasNormalLayout(card) && tree.confirmationVisible(card.view);
    }

    Card confirmationCard(int handledId) {
        Card card = primary();
        return card != null && card.id != handledId && officialConfirmation(card) != null ? card : null;
    }

    WidgetTree.OfficialConfirmation officialConfirmation(Card card) {
        if (card == null || card != primary() || !hasNormalLayout(card)) return null;
        layoutForScan(card);
        return tree.confirmation(card.view);
    }

    long revision(Card card) {
        return hasNormalLayout(card) ? card.view.revision : -1;
    }

    static AppWidgetProviderInfo selectMatchingProvider(
            ComponentName target,
            Iterable<AppWidgetProviderInfo> packageProviders,
            java.util.function.Supplier<Iterable<AppWidgetProviderInfo>> profileProvidersFallback) {
        if (target == null) return null;
        return WidgetConfigurationPolicy.selectMatchingProvider(
                packageProviders,
                profileProvidersFallback,
                info -> target.equals(info.provider));
    }

    static boolean isOfficialPackageVisible(PackageManager pm, String targetPackage) {
        if (pm == null || targetPackage == null || targetPackage.isEmpty()) return false;
        try {
            return pm.getPackageInfo(targetPackage, 0) != null;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean hasInstalledWidgetProvider(Context context, BrandConfig targetBrand) {
        if (context == null || targetBrand == null) return false;
        if (targetBrand.external()
                && (targetBrand.pack == null || !targetBrand.pack.matchesInstalled(context.getPackageManager()))) {
            return false;
        }
        AppWidgetManager appWidgetManager = AppWidgetManager.getInstance(context);
        if (appWidgetManager == null) return false;
        ComponentName target = new ComponentName(targetBrand.packageName, targetBrand.provider);
        List<AppWidgetProviderInfo> byPackage;
        try {
            byPackage = appWidgetManager.getInstalledProvidersForPackage(
                    targetBrand.packageName, Process.myUserHandle());
        } catch (RuntimeException ignored) {
            byPackage = List.of();
        }
        return selectMatchingProvider(
                target,
                byPackage,
                () -> appWidgetManager.getInstalledProvidersForProfile(Process.myUserHandle())) != null;
    }

    private AppWidgetProviderInfo provider() {
        if (config.external() && !config.pack.matchesInstalled(context.getPackageManager())) return null;
        List<AppWidgetProviderInfo> byPackage;
        try {
            byPackage = manager.getInstalledProvidersForPackage(packageName, Process.myUserHandle());
        } catch (RuntimeException ignored) {
            byPackage = List.of();
        }
        return selectMatchingProvider(
                providerName,
                byPackage,
                () -> manager.getInstalledProvidersForProfile(Process.myUserHandle()));
    }

    private String providerVersion() {
        String identity = providerIdentity();
        return identity == null ? null
                : identity + ":" + (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
    }

    String providerIdentity() {
        try {
            var info = context.getPackageManager().getPackageInfo(packageName, 0);
            return info.getLongVersionCode() + ":" + info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException uninstalled) {
            return null;
        }
    }

    private String layoutName(RemoteViews views) {
        if (views == null || !packageName.equals(views.getPackage())) return "";
        try {
            return context.getPackageManager().getResourcesForApplication(packageName)
                    .getResourceEntryName(views.getLayoutId());
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException unavailable) {
            return "";
        }
    }

    static int screenPaddingDp(Context context) {
        return Math.min(20, Math.max(4, (context.getResources().getConfiguration().screenWidthDp - 330) / 2));
    }

    private int widthDp() {
        return Math.max(1, context.getResources().getConfiguration().screenWidthDp - 2 * screenPaddingDp(context));
    }

    private Bundle widgetOptions() {
        int width = widthDp();
        Bundle options = new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN);
        return options;
    }

    private void addCard(int id, AppWidgetProviderInfo info, List<Binding> bindings) {
        HostedView view = (HostedView) host.createView(context, id, info);
        view.setPadding(0, 0, 0, 0);
        Card card = new Card(id, view, bindings);
        cards.put(id, card);
        layoutForScan(card);
        recordReading(card, 0L);
    }

    private void reloadCardView(Card previous, AppWidgetProviderInfo info) {
        previous.view.cancelCollectionSync();
        int id = previous.id;
        HostedView view = (HostedView) host.createView(context, id, info);
        view.setPadding(0, 0, 0, 0);
        Card replacement = new Card(id, view, new ArrayList<>(previous.bindings));
        cards.put(id, replacement);
        layoutForScan(replacement);
        recordReading(replacement, System.currentTimeMillis());
    }

    static final long OVERLAY_SETTLE_WINDOW_MS = 10_000L;
    static final long STALLED_SLOT_LOADING_TIMEOUT_MS = 15_000L;
    static final String STALLED_SLOT_LOADING_REASON = "状态待确认，请刷新车况";

    static boolean isContinuousLoadingTimedOut(long loadingStartedElapsedMs,
                                               long nowElapsedMs,
                                               long timeoutMs,
                                               boolean forceExpired) {
        if (forceExpired) return true;
        if (loadingStartedElapsedMs <= 0L || timeoutMs <= 0L) return false;
        return nowElapsedMs >= loadingStartedElapsedMs
                && (nowElapsedMs - loadingStartedElapsedMs) >= timeoutMs;
    }

    boolean expireStalledSlotLoadingIfStillLoading(int cardId, String slot) {
        Card card = primary();
        if (card == null || card.id != cardId || slot == null || slot.isEmpty()) return false;
        if (!hasNormalLayout(card) || tree.confirmationVisible(card.view)) return false;
        boolean stillLoading = tree.slotLoading(card.view, slot)
                || (config.externalControl() && tree.slotVisibleWithoutClickTarget(card.view, slot));
        if (!stillLoading) {
            card.clearSlotLoadingTracking(slot);
            return false;
        }
        card.forceExpireSlotLoading(slot);
        return true;
    }

    static boolean shouldPreserveExternalSlotAsLoading(boolean slotLoading,
                                                       boolean overlaySettling,
                                                       boolean slotVisibleWithoutClickTarget) {
        return slotLoading || overlaySettling || slotVisibleWithoutClickTarget;
    }

    private static void forceLayoutAncestorsForScan(View view, View root) {
        View cur = view;
        while (cur != null) {
            cur.forceLayout();
            if (cur == root) break;
            cur = cur.getParent() instanceof View parent ? parent : null;
        }
    }

    private static void prepareSubtreeForceLayoutForScan(View node, View root) {
        if (node == null || node.getVisibility() == View.GONE) return;
        if (node.getWidth() <= 0 || node.getHeight() <= 0 || node.isLayoutRequested()
                || node instanceof AdapterView<?>) {
            forceLayoutAncestorsForScan(node, root);
        }
        if (node instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                prepareSubtreeForceLayoutForScan(group.getChildAt(i), root);
            }
        }
    }

    private void layoutForScan(Card card) {
        if (card.view.getWidth() > 0 && card.view.getHeight() > 0
                && !card.view.isLayoutRequested() && !tree.anyVisibleSlotNeedsLayout(card.view)) {
            return;
        }
        // A widget update can replace the controls before the next layout pass.
        int width = card.view.getWidth() > 0 ? card.view.getWidth() : dp(widthDp());
        int height = card.view.getHeight() > 0 ? card.view.getHeight() : dp(heightDp);
        int left = card.view.getLeft();
        int top = card.view.getTop();
        inLayoutForScan = true;
        try {
            prepareSubtreeForceLayoutForScan(card.view, card.view);
            card.view.forceLayout();
            card.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            card.view.layout(left, top, left + width, top + height);
        } finally {
            inLayoutForScan = false;
        }
    }

    private int dp(int size) {
        return Math.round(context.getResources().getDisplayMetrics().density * size);
    }

    void restore() {
        if (!cards.isEmpty()) return;
        try {
            JSONArray saved = new JSONArray(prefs.getString(cardsKey, "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject entry = saved.getJSONObject(i);
                int id = entry.getInt("id");
                AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
                if (info == null || !providerName.equals(info.provider)) continue;
                JSONArray entries = entry.getJSONArray("bindings");
                List<Binding> bindings = new ArrayList<>();
                for (int j = 0; j < entries.length(); j++) {
                    JSONObject item = entries.getJSONObject(j);
                    String slot = item.optString("slot");
                    if (!slot.isEmpty()) bindings.add(new Binding(slot, item.getString("fingerprint"),
                            item.getString("action"), item.optString("lockState"),
                            item.has("category") ? new LynkMark(slot, item.getString("fingerprint"), item.optString("description"),
                            item.getString("category"), item.optString("direction")) : null));
                }
                addCard(id, info, bindings);
            }
        } catch (JSONException corrupt) {
            android.util.Log.w("GalaxyWidgets", "Could not read local widget bindings", corrupt);
        }
    }

    private void persist() {
        try {
            JSONArray data = new JSONArray();
            for (Card card : cards.values()) {
                JSONArray entries = new JSONArray();
                for (Binding binding : card.bindings) {
                    JSONObject item = new JSONObject().put("slot", binding.slot).put("fingerprint", binding.fingerprint)
                            .put("action", binding.action).put("lockState", binding.lockState);
                    if (binding.mark() != null) item.put("category", binding.mark().category())
                            .put("description", binding.mark().description()).put("direction", binding.mark().direction());
                    entries.put(item);
                }
                data.put(new JSONObject().put("id", card.id).put("bindings", entries));
            }
            prefs.edit().putString(cardsKey, data.toString()).apply();
        } catch (JSONException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
