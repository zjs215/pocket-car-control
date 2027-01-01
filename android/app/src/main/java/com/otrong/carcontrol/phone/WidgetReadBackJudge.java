package com.otrong.carcontrol.phone;

import java.util.Map;
import java.util.Objects;

/**
 * Single cross-brand source of truth for official AppWidget readback and refresh verdict evaluation
 * (Hub #726 unified rules).
 *
 * <p>Converges per-brand and generic control/refresh judgment paths onto {@link #evaluate(Input)}:
 * <ol>
 *   <li><b>重绘 + 目标状态匹配 = 成功</b> ({@link Verdict#TARGET_MATCHED});</li>
 *   <li><b>重绘 + 内容已变但时间戳卡住 = 刷新成功（不要误判超时）</b>
 *       ({@link Verdict#REFRESHED_CONTENT_CHANGED});</li>
 *   <li><b>重绘 + 仍为旧状态 = 提示「已刷新，状态待确认」</b>
 *       ({@link Verdict#REDRAWN_PENDING_CONFIRM}, prompt {@link #PENDING_CONFIRM_PROMPT});</li>
 *   <li><b>无意义周期重绘品牌配置例外</b> ({@code periodicRedrawNoise = true} suppresses unchanged
 *       background redraws to {@link Verdict#NO_UPDATE} while still honoring target-state matches
 *       and real content/timestamp changes).</li>
 * </ol>
 */
final class WidgetReadBackJudge {
    static final String PENDING_CONFIRM_PROMPT = "已刷新，状态待确认";
    static final String CONTENT_REFRESHED_NOTE = "官方车况已刷新";

    enum Verdict {
        /** Active vehicle or scope changed mid-observation; abort without false positive/negative. */
        VEHICLE_MISMATCH,
        /** Official widget explicitly reported control failure or blocked/rollback state. */
        OFFICIAL_FAILURE,
        /** Zero effective widget redraw and zero content/timestamp change (or suppressed periodic noise). */
        NO_UPDATE,
        /** Rule 1: Redrawn (or reading advanced) and target vehicle/slot state matched. */
        TARGET_MATCHED,
        /** Rule 2: Redrawn with changed vehicle/control content despite stuck timestamp (or timestamp advanced). */
        REFRESHED_CONTENT_CHANGED,
        /** Rule 3: Redrawn while remaining at the old state on a non-periodic-noise brand. */
        REDRAWN_PENDING_CONFIRM
    }

    record Input(
            String baselineVehicleScope,
            String currentVehicleScope,
            boolean officialFailure,
            long baselineRevision,
            long currentRevision,
            boolean slotKeyChanged,
            long baselineUpdatedAt,
            long currentUpdatedAt,
            boolean hasValidReading,
            String baselineTimeLabel,
            String currentTimeLabel,
            String baselineCoreSignature,
            String currentCoreSignature,
            String baselineControlsSignature,
            String currentControlsSignature,
            boolean anySlotOrHeaderLoading,
            boolean passiveMidFlightCheck,
            boolean targetMatched,
            boolean periodicRedrawNoise,
            boolean sawExplicitRefreshLoading) {

        boolean redrawn() {
            return baselineRevision >= 0L && currentRevision > baselineRevision;
        }

        boolean timestampAdvanced() {
            return hasValidReading
                    && currentUpdatedAt > 0L
                    && currentUpdatedAt > baselineUpdatedAt;
        }

        boolean timestampRegressed() {
            return hasValidReading
                    && baselineUpdatedAt > 0L
                    && currentUpdatedAt > 0L
                    && currentUpdatedAt < baselineUpdatedAt;
        }

        boolean timeLabelChanged() {
            return isMeaningfulTimeLabelChange(baselineTimeLabel, currentTimeLabel);
        }
    }

    private WidgetReadBackJudge() {}

    /**
     * Unified cross-brand readback and refresh evaluator shared by {@link ActionRouter},
     * {@link GalaxyWidgets}, and {@link PhoneCockpitCard}.
     */
    static Verdict evaluate(Input in) {
        if (in == null) {
            return Verdict.NO_UPDATE;
        }
        if (!LockedActionQueue.vehicleMatches(in.baselineVehicleScope(), in.currentVehicleScope())) {
            return Verdict.VEHICLE_MISMATCH;
        }
        if (in.officialFailure()) {
            return Verdict.OFFICIAL_FAILURE;
        }

        boolean effectiveRedraw = in.redrawn() || in.slotKeyChanged();
        boolean coreContentChanged = hasNonEmptySignatureChange(
                in.baselineCoreSignature(), in.currentCoreSignature());
        boolean controlsChanged = !in.anySlotOrHeaderLoading()
                && hasSignatureChange(in.baselineControlsSignature(), in.currentControlsSignature());
        boolean anyContentChanged = in.timestampAdvanced()
                || in.timeLabelChanged()
                || coreContentChanged
                || controlsChanged;

        if (!effectiveRedraw && !anyContentChanged && !in.targetMatched()) {
            return Verdict.NO_UPDATE;
        }

        if (in.timestampRegressed()) {
            if (effectiveRedraw && !in.periodicRedrawNoise() && !in.passiveMidFlightCheck()) {
                return Verdict.REDRAWN_PENDING_CONFIRM;
            }
            return Verdict.NO_UPDATE;
        }

        // Rule 1: 重绘 + 目标状态匹配 = 成功
        if ((effectiveRedraw || in.timestampAdvanced())
                && in.targetMatched()
                && !in.anySlotOrHeaderLoading()) {
            return Verdict.TARGET_MATCHED;
        }

        // Rule 2: 重绘 + 内容已变但时间戳卡住 = 刷新成功（不要误判超时），以及正常时间戳/时间文案推进
        if (anyContentChanged) {
            return Verdict.REFRESHED_CONTENT_CHANGED;
        }

        // Passive mid-flight check while widget is still spinning/settling: keep waiting until callback/deadline
        if (in.passiveMidFlightCheck()) {
            return Verdict.NO_UPDATE;
        }

        // Rule 4: 对已知存在无意义周期重绘的品牌支持在配置中显式标记例外
        if (in.periodicRedrawNoise() && !in.sawExplicitRefreshLoading()) {
            return Verdict.NO_UPDATE;
        }

        // Rule 3: 重绘 + 仍为旧状态 = 提示「已刷新，状态待确认」
        if (effectiveRedraw) {
            return Verdict.REDRAWN_PENDING_CONFIRM;
        }

        return Verdict.NO_UPDATE;
    }

    /**
     * Evaluates a manual, wearable, or pre-control widget refresh completion against baseline state.
     */
    static Verdict evaluateRefresh(
            String baselineScope,
            String currentScope,
            long baselineRevision,
            long currentRevision,
            long baselineUpdatedAt,
            long currentUpdatedAt,
            boolean hasValidReading,
            String baselineTimeLabel,
            String currentTimeLabel,
            String baselineCoreSignature,
            String currentCoreSignature,
            String baselineControlsSignature,
            String currentControlsSignature,
            boolean anySlotOrHeaderLoading,
            boolean passiveMidFlightCheck,
            boolean officialFailureRollback,
            boolean periodicRedrawNoise,
            boolean sawExplicitRefreshLoading) {
        return evaluate(new Input(
                baselineScope,
                currentScope,
                officialFailureRollback,
                baselineRevision,
                currentRevision,
                false,
                baselineUpdatedAt,
                currentUpdatedAt,
                hasValidReading,
                baselineTimeLabel,
                currentTimeLabel,
                baselineCoreSignature,
                currentCoreSignature,
                baselineControlsSignature,
                currentControlsSignature,
                anySlotOrHeaderLoading,
                passiveMidFlightCheck,
                false,
                periodicRedrawNoise,
                sawExplicitRefreshLoading));
    }

    /**
     * Evaluates control readback across stateful single-button toggles, separate dual-button locks,
     * Lynk & Co configurable slots, Galaxy phone locks, and stateless tap actions.
     */
    static Verdict evaluateControl(
            ActionRouter.Dispatch dispatched,
            String currentVehicleId,
            BrandAdapter.Control updatedControl,
            long currentCardRevision,
            long currentReadingUpdatedAt,
            String baselineCoreSignature,
            String currentCoreSignature,
            String currentMotionText,
            boolean hasValidReading,
            boolean cardOrSlotLoading,
            boolean externalTargetConfirmed,
            boolean separateButtonsMode,
            boolean periodicRedrawNoise) {
        return evaluateControl(
                dispatched,
                currentVehicleId,
                updatedControl,
                currentCardRevision,
                currentReadingUpdatedAt,
                baselineCoreSignature,
                currentCoreSignature,
                currentMotionText,
                hasValidReading,
                cardOrSlotLoading,
                externalTargetConfirmed,
                separateButtonsMode,
                periodicRedrawNoise,
                null,
                null);
    }

    static Verdict evaluateControl(
            ActionRouter.Dispatch dispatched,
            String currentVehicleId,
            BrandAdapter.Control updatedControl,
            long currentCardRevision,
            long currentReadingUpdatedAt,
            String baselineCoreSignature,
            String currentCoreSignature,
            String currentMotionText,
            boolean hasValidReading,
            boolean cardOrSlotLoading,
            boolean externalTargetConfirmed,
            boolean separateButtonsMode,
            boolean periodicRedrawNoise,
            Boolean preSeparateSlotLocked,
            Boolean currentSeparateSlotLocked) {
        if (dispatched == null) {
            return Verdict.NO_UPDATE;
        }
        if (!LockedActionQueue.vehicleMatches(dispatched.vehicleId(), currentVehicleId)) {
            return Verdict.VEHICLE_MISMATCH;
        }

        String officialFailure = extractNewOfficialFailure(dispatched.initialDetail(), currentMotionText);
        if (!officialFailure.isEmpty()) {
            return Verdict.OFFICIAL_FAILURE;
        }

        BrandAdapter.Target target = (updatedControl != null && updatedControl.ready())
                ? updatedControl.target()
                : null;
        boolean sameSlotTarget = target != null
                && target.cardId() == dispatched.cardId()
                && target.slot().equals(dispatched.slot());
        long effectiveCurrentRevision = sameSlotTarget
                ? Math.max(currentCardRevision, target.revision())
                : currentCardRevision;
        boolean slotKeyChanged = sameSlotTarget && !target.key().equals(dispatched.targetKey());

        boolean readingAdvanced = hasValidReading
                && currentReadingUpdatedAt > 0L
                && currentReadingUpdatedAt > dispatched.initialReadingUpdatedAt();
        boolean revisionAdvanced = dispatched.widgetRevision() >= 0L
                && effectiveCurrentRevision > dispatched.widgetRevision();

        boolean targetMatched = externalTargetConfirmed;
        if (!targetMatched && sameSlotTarget) {
            // 1. Stateful single-button toggle: direction genuinely flipped (e.g. LOCK->UNLOCK, OPEN->CLOSE)
            if (dispatched.targetDirection() != null
                    && !updatedControl.statelessTap()
                    && target.direction() != null
                    && target.direction() != dispatched.targetDirection()) {
                targetMatched = true;
            }
            // 2. Separate lock/unlock button with fresh timestamp & explicit motion lock state match
            if (!targetMatched && readingAdvanced
                    && (dispatched.action() == CarAction.LOCK || dispatched.action() == CarAction.UNLOCK)) {
                ControlDirection desired = dispatched.action() == CarAction.UNLOCK
                        ? ControlDirection.UNLOCK
                        : dispatched.targetDirection();
                Boolean explicitLocked = parseExplicitMotionLockState(currentMotionText);
                if (desired == ControlDirection.LOCK && Boolean.TRUE.equals(explicitLocked)) {
                    targetMatched = true;
                } else if (desired == ControlDirection.UNLOCK && Boolean.FALSE.equals(explicitLocked)) {
                    targetMatched = true;
                }
            }
        }
        if (!targetMatched && separateButtonsMode && hasValidReading && !cardOrSlotLoading) {
            targetMatched = matchesSeparateButtonLockTransition(
                    dispatched,
                    revisionAdvanced,
                    readingAdvanced,
                    currentMotionText,
                    preSeparateSlotLocked,
                    currentSeparateSlotLocked);
        }

        // Only evaluate targetMatched on a settled slot when no external lock confirmation was supplied
        boolean loadingForTarget = cardOrSlotLoading
                || (!externalTargetConfirmed && !separateButtonsMode && !sameSlotTarget);

        return evaluate(new Input(
                dispatched.vehicleId(),
                currentVehicleId,
                false,
                dispatched.widgetRevision(),
                effectiveCurrentRevision,
                slotKeyChanged,
                dispatched.initialReadingUpdatedAt(),
                currentReadingUpdatedAt,
                hasValidReading,
                "",
                "",
                baselineCoreSignature,
                currentCoreSignature,
                "",
                "",
                loadingForTarget && targetMatched,
                false,
                targetMatched,
                periodicRedrawNoise,
                false));
    }

    static boolean matchesSeparateButtonMotionTransition(
            ActionRouter.Dispatch dispatched,
            boolean revisionAdvanced,
            boolean readingAdvanced,
            String currentMotionText) {
        if (dispatched == null
                || (!revisionAdvanced && !readingAdvanced)
                || !ActionRouter.extractOfficialControlFailure(currentMotionText).isEmpty()) {
            return false;
        }
        ControlDirection desired = ActionRouter.resolveLockOrUnlockDirection(
                dispatched.action(),
                dispatched.phoneLockDirection(),
                dispatched.targetDirection(),
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS);
        if (desired != ControlDirection.LOCK && desired != ControlDirection.UNLOCK) {
            return false;
        }
        Boolean preLocked = parseExplicitMotionLockState(dispatched.initialDetail());
        Boolean postLocked = parseExplicitMotionLockState(currentMotionText);
        if (desired == ControlDirection.UNLOCK) {
            return Boolean.FALSE.equals(postLocked)
                    && (!Boolean.FALSE.equals(preLocked) || readingAdvanced);
        }
        if (Boolean.TRUE.equals(postLocked)) {
            return !Boolean.TRUE.equals(preLocked) || readingAdvanced;
        }
        // Brands such as GWM display an explicit unlocked banner ("车辆已解锁") while unlocked
        // and clear motion text to "" on a newer valid non-loading frame once locking succeeds.
        return revisionAdvanced
                && Boolean.FALSE.equals(preLocked)
                && (currentMotionText == null || currentMotionText.trim().isEmpty());
    }

    static boolean matchesSeparateButtonLockTransition(
            ActionRouter.Dispatch dispatched,
            boolean revisionAdvanced,
            boolean readingAdvanced,
            String currentMotionText,
            Boolean preSlotExplicitLocked,
            Boolean postSlotExplicitLocked) {
        if (matchesSeparateButtonMotionTransition(
                dispatched, revisionAdvanced, readingAdvanced, currentMotionText)) {
            return true;
        }
        if (dispatched == null
                || (!revisionAdvanced && !readingAdvanced)
                || !ActionRouter.extractOfficialControlFailure(currentMotionText).isEmpty()) {
            return false;
        }
        ControlDirection desired = ActionRouter.resolveLockOrUnlockDirection(
                dispatched.action(),
                dispatched.phoneLockDirection(),
                dispatched.targetDirection(),
                GenericKeyEligibility.LockMode.SEPARATE_BUTTONS);
        if (desired != ControlDirection.LOCK && desired != ControlDirection.UNLOCK) {
            return false;
        }
        Boolean postMotionLocked = parseExplicitMotionLockState(currentMotionText);
        if (desired == ControlDirection.UNLOCK) {
            if (Boolean.TRUE.equals(postMotionLocked)) {
                return false;
            }
            if (Boolean.FALSE.equals(postSlotExplicitLocked)) {
                return !Boolean.FALSE.equals(preSlotExplicitLocked) || readingAdvanced;
            }
            return revisionAdvanced
                    && Boolean.TRUE.equals(preSlotExplicitLocked)
                    && postSlotExplicitLocked == null;
        }
        if (Boolean.FALSE.equals(postMotionLocked)) {
            return false;
        }
        if (Boolean.TRUE.equals(postSlotExplicitLocked)) {
            return !Boolean.TRUE.equals(preSlotExplicitLocked) || readingAdvanced;
        }
        return revisionAdvanced
                && Boolean.FALSE.equals(preSlotExplicitLocked)
                && postSlotExplicitLocked == null;
    }

    static Boolean parseSeparateLockSlotsExplicitState(String unlockSlotLabel, String lockSlotLabel) {
        Boolean unlockExplicit = parseExplicitMotionLockState(unlockSlotLabel);
        Boolean lockExplicit = parseExplicitMotionLockState(lockSlotLabel);
        if (unlockExplicit != null && lockExplicit != null && !unlockExplicit.equals(lockExplicit)) {
            return null;
        }
        return lockExplicit != null ? lockExplicit : unlockExplicit;
    }

    static Boolean parseExplicitMotionLockState(String motion) {
        if (motion == null || motion.isEmpty()) return null;
        if (motion.contains("未锁") || motion.contains("未上锁")
                || motion.contains("未闭锁") || motion.contains("已解锁")) {
            return Boolean.FALSE;
        }
        if (motion.contains("已锁") || motion.contains("已上锁") || motion.contains("已闭锁")) {
            return Boolean.TRUE;
        }
        return null;
    }

    /**
     * Builds a settled core vehicle telemetry signature while normalizing transient loading prompts
     * (such as "指令发送中" / "获取中") to the prior settled motion text so intermediate spinner text
     * is never mistaken for a real vehicle state change.
     */
    static String buildSettledCoreSignature(VehicleStatus status, String fallbackSettledMotion) {
        VehicleStatus st = status == null ? VehicleStatus.EMPTY : status;
        String rawMotion = st.motion() == null ? "" : st.motion().trim();
        String settledMotion;
        if (!rawMotion.isEmpty() && WidgetTree.isTimeLoadingText(rawMotion)) {
            settledMotion = fallbackSettledMotion == null ? "" : fallbackSettledMotion.trim();
        } else {
            settledMotion = rawMotion;
        }
        StringBuilder sb = new StringBuilder(64);
        sb.append(st.totalKm()).append('|')
                .append(st.electricKm()).append('|')
                .append(st.fuelKm()).append('|')
                .append(st.electricPercent()).append('|')
                .append(st.fuelPercent()).append('|')
                .append(settledMotion);
        return sb.toString();
    }

    static String buildSettledControlsSignature(Map<CarAction, BrandAdapter.Control> controls) {
        if (controls == null || controls.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(64);
        for (Map.Entry<CarAction, BrandAdapter.Control> entry : controls.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            BrandAdapter.Control c = entry.getValue();
            ControlDirection dir = PhoneCockpitCard.resolveEffectiveDirection(c);
            String lock = c.target() == null ? "" : c.target().lockState();
            if (sb.length() > 0) sb.append(';');
            sb.append(entry.getKey().id)
                    .append('=').append(c.slotState())
                    .append('/').append(dir == null ? "" : dir.id)
                    .append('/').append(lock);
        }
        return sb.toString();
    }

    static boolean isMeaningfulTimeLabelChange(String baselineNormalized, String currentNormalized) {
        if (currentNormalized == null) return false;
        String cur = currentNormalized.trim();
        if (cur.isEmpty() || "刷新车况".equals(cur) || "已缓存".equals(cur)) {
            return false;
        }
        String base = baselineNormalized == null ? "" : baselineNormalized.trim();
        return !cur.equals(base);
    }

    private static String extractNewOfficialFailure(String initialDetail, String currentDetail) {
        String failure = ActionRouter.extractOfficialControlFailure(currentDetail);
        if (failure.isEmpty()) return "";
        String initial = initialDetail == null ? "" : initialDetail;
        if (currentDetail != null && currentDetail.equals(initial)) {
            return "";
        }
        return failure;
    }

    private static boolean hasNonEmptySignatureChange(String baseline, String current) {
        if (baseline == null || current == null || baseline.isEmpty() || current.isEmpty()) {
            return false;
        }
        return !Objects.equals(baseline, current);
    }

    private static boolean hasSignatureChange(String baseline, String current) {
        String b = baseline == null ? "" : baseline;
        String c = current == null ? "" : current;
        if (b.isEmpty() && c.isEmpty()) return false;
        return !Objects.equals(b, c);
    }
}
