package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure multi-vehicle voice notification routing engine enabling multiple garage vehicles to stay
 * voice-ready simultaneously without keeping inactive {@code AppWidgetHost} sessions awake.
 *
 * <p>Routing rules:
 * <ul>
 *   <li>Inspects every voice-enabled {@link VehicleCandidate} in the garage using its own
 *       {@link BrandConfig} and per-vehicle {@link MiHomeCustomCommands.Rules}.</li>
 *   <li><b>Unique match on active vehicle</b>: dispatches directly on the active cockpit vehicle.</li>
 *   <li><b>Unique match on background vehicle</b>:
 *       <ul>
 *         <li>{@code TEST}: records test success for that vehicle without hijacking active cockpit focus.</li>
 *         <li>{@code CONTROL} (when bound &amp; armed) or {@code OPEN_CONFIRMATION}: switches active
 *             cockpit focus to the target vehicle and dispatches once its widget controls are ready.</li>
 *         <li>{@code CONTROL} (when unbound or disarmed): blocks safely without switching vehicles
 *             and logs a clear authorization hint.</li>
 *       </ul>
 *   </li>
 *   <li><b>Ambiguous match (&gt;= 2 vehicles match the same notification)</b>: e.g. two same-brand
 *       vehicles in the same phone garage both enabled Mi Home voice without setting distinct
 *       vehicle prefixes — safely circuit-breaks and prompts the owner to set per-vehicle prefixes.</li>
 * </ul>
 */
final class MultiVehicleVoiceRouter {

    record VehicleCandidate(
            String vehicleId,
            String displayName,
            BrandConfig brand,
            boolean active,
            boolean armed,
            boolean hasBoundWidget,
            boolean voiceEnabled,
            MiHomeCustomCommands.Rules miHomeRules) {

        VehicleCandidate {
            vehicleId = vehicleId == null ? "" : vehicleId.trim();
            displayName = (displayName == null || displayName.isBlank())
                    ? (brand == null ? GarageApp.DEFAULT_VEHICLE_NAME : brand.name)
                    : displayName.trim();
            miHomeRules = miHomeRules == null ? MiHomeCustomCommands.Rules.DEFAULT : miHomeRules;
        }
    }

    enum Verdict {
        IGNORED,
        DISPATCH_ACTIVE,
        SWITCH_AND_DISPATCH,
        RECORD_BACKGROUND_TEST,
        BLOCKED_BACKGROUND_UNARMED,
        BLOCKED_AMBIGUOUS_MULTI_VEHICLE
    }

    record RouteDecision(
            Verdict verdict,
            VehicleCandidate target,
            VoiceAdapter.Proposal proposal,
            List<VehicleCandidate> matchedCandidates,
            String blockReason) {

        static final RouteDecision IGNORED =
                new RouteDecision(Verdict.IGNORED, null, null, List.of(), "");
    }

    private record MatchedEntry(VehicleCandidate candidate, VoiceAdapter.Proposal proposal) {}

    private MultiVehicleVoiceRouter() {}

    static RouteDecision route(
            List<VehicleCandidate> candidates,
            VoiceAdapter.Notice notice,
            long nowMs) {
        if (candidates == null || candidates.isEmpty() || !VoiceIngress.isFreshNotice(notice, nowMs)) {
            return RouteDecision.IGNORED;
        }
        ModuleRegistry.Voice source = ModuleRegistry.Voice.fromPackage(notice.sourcePackage());
        if (source == null) {
            return RouteDecision.IGNORED;
        }

        List<MatchedEntry> matches = new ArrayList<>(2);
        for (VehicleCandidate candidate : candidates) {
            if (candidate == null || !candidate.voiceEnabled() || candidate.brand() == null
                    || candidate.brand().readOnly()) {
                continue;
            }
            if (source == ModuleRegistry.Voice.MI_HOME
                    && !MiHomeVoice.supported(candidate.brand().namespace)) {
                continue;
            }
            VoiceAdapter.Proposal proposal = VoiceIngress.previewParse(
                    source, candidate.brand(), candidate.miHomeRules(), notice, nowMs);
            if (proposal != null) {
                matches.add(new MatchedEntry(candidate, proposal));
            }
        }

        if (matches.isEmpty()) {
            return RouteDecision.IGNORED;
        }

        if (matches.size() > 1) {
            List<VehicleCandidate> ambiguous = new ArrayList<>(matches.size());
            List<String> names = new ArrayList<>(matches.size());
            for (MatchedEntry entry : matches) {
                ambiguous.add(entry.candidate());
                names.add("「" + entry.candidate().displayName() + "」");
            }
            VoiceAdapter.Proposal firstProposal = matches.get(0).proposal();
            String reason = "车库内多辆座驾（" + String.join("、", names)
                    + "）同时匹配该指令，已拦截以防误控；请在「语音助手 → 配置与测试 → 自定义指令与多车隔离」为各车设置不同专属前缀";
            return new RouteDecision(
                    Verdict.BLOCKED_AMBIGUOUS_MULTI_VEHICLE,
                    null,
                    firstProposal,
                    Collections.unmodifiableList(ambiguous),
                    reason);
        }

        MatchedEntry sole = matches.get(0);
        VehicleCandidate target = sole.candidate();
        VoiceAdapter.Proposal proposal = sole.proposal();
        List<VehicleCandidate> singleList = List.of(target);

        if (target.active()) {
            return new RouteDecision(Verdict.DISPATCH_ACTIVE, target, proposal, singleList, "");
        }

        if (proposal.kind() == VoiceAdapter.Kind.TEST) {
            return new RouteDecision(Verdict.RECORD_BACKGROUND_TEST, target, proposal, singleList, "");
        }

        if (proposal.source() == ModuleRegistry.Voice.OPPO
                && proposal.kind() == VoiceAdapter.Kind.OPEN_CONFIRMATION) {
            return new RouteDecision(Verdict.SWITCH_AND_DISPATCH, target, proposal, singleList, "");
        }

        if (!target.hasBoundWidget()) {
            return new RouteDecision(
                    Verdict.BLOCKED_BACKGROUND_UNARMED,
                    target,
                    proposal,
                    singleList,
                    "「" + target.displayName() + "」尚未绑定官方小组件，无法执行后台语音控车");
        }
        if (!target.armed()) {
            return new RouteDecision(
                    Verdict.BLOCKED_BACKGROUND_UNARMED,
                    target,
                    proposal,
                    singleList,
                    "「" + target.displayName() + "」尚未开启允许车控，请先切换到该车开启车控授权");
        }

        return new RouteDecision(Verdict.SWITCH_AND_DISPATCH, target, proposal, singleList, "");
    }
}
