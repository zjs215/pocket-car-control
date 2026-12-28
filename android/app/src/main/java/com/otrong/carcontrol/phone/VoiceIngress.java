package com.otrong.carcontrol.phone;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Main-thread admission. Only identifiers and normalized actions survive parsing. */
final class VoiceIngress {
    static final long MAX_AGE_MS = 30_000;
    static final long REPEAT_MS = 5_000;
    private static final int RECENT_LIMIT = 64;

    record Accepted(String id, VoiceAdapter.Proposal proposal) {}

    private record NoticeKey(String key, long postedAt) {}
    private record ActionKey(String scope, VoiceAdapter.Kind kind, CarAction action,
                             ControlDirection direction, LynkConfirmation toggle) {}

    private static final class Recent {
        final Set<NoticeKey> notices = new LinkedHashSet<>();
        final Map<ActionKey, Long> nextActionAt = new LinkedHashMap<>();

        boolean admit(String explicitVehicleScope, VoiceAdapter.Notice notice,
                      VoiceAdapter.Proposal proposal, long now, long elapsed) {
            notices.removeIf(previous -> now - previous.postedAt() > MAX_AGE_MS);
            if (!notices.add(new NoticeKey(notice.key(), notice.postedAt()))) return false;
            if (notices.size() > RECENT_LIMIT) notices.remove(notices.iterator().next());

            boolean legacy = proposal.source() == ModuleRegistry.Voice.MI_HOME;
            if (legacy && proposal.kind() == VoiceAdapter.Kind.TEST) return true;
            nextActionAt.values().removeIf(expiry -> elapsed >= expiry);
            String resolvedScope = (explicitVehicleScope != null && !explicitVehicleScope.isEmpty())
                    ? explicitVehicleScope
                    : (legacy ? "" : proposal.namespace());
            ActionKey action = new ActionKey(resolvedScope, proposal.kind(),
                    proposal.action(), proposal.direction(), proposal.toggle());
            if (nextActionAt.containsKey(action)) return false;
            nextActionAt.put(action, elapsed + REPEAT_MS);
            return true;
        }
    }

    private final Function<BrandConfig, MiHomeCustomCommands.Rules> miHomeRules;
    private final Map<ModuleRegistry.Voice, VoiceAdapter> active = new EnumMap<>(ModuleRegistry.Voice.class);
    private final Map<ModuleRegistry.Voice, Recent> recent = new EnumMap<>(ModuleRegistry.Voice.class);

    VoiceIngress() {
        this(brand -> MiHomeCustomCommands.Rules.DEFAULT);
    }

    VoiceIngress(Function<BrandConfig, MiHomeCustomCommands.Rules> miHomeRules) {
        this.miHomeRules = miHomeRules == null
                ? (brand -> MiHomeCustomCommands.Rules.DEFAULT)
                : miHomeRules;
    }

    static boolean isFreshNotice(VoiceAdapter.Notice notice, long nowMs) {
        if (notice == null || notice.key() == null || notice.postedAt() <= 0) return false;
        long age = nowMs - notice.postedAt();
        return age >= 0 && age <= MAX_AGE_MS;
    }

    /**
     * Pure, side-effect-free notification parser for multi-vehicle candidate inspection.
     * Does not mutate {@link Recent} deduplication or rate-limiting state.
     */
    static VoiceAdapter.Proposal previewParse(
            ModuleRegistry.Voice source,
            BrandConfig brand,
            MiHomeCustomCommands.Rules rules,
            VoiceAdapter.Notice notice,
            long nowMs) {
        if (source == null || brand == null || brand.readOnly() || !isFreshNotice(notice, nowMs)) {
            return null;
        }
        VoiceAdapter adapter = source == ModuleRegistry.Voice.MI_HOME
                ? new MiHomeVoice(ignored -> rules == null ? MiHomeCustomCommands.Rules.DEFAULT : rules)
                : source.factory.get();
        VoiceAdapter.Proposal proposal = adapter.parse(brand, notice);
        if (proposal == null
                || proposal.source() != source
                || !brand.namespace.equals(proposal.namespace())
                || proposal.postedAt() != notice.postedAt()) {
            return null;
        }
        return proposal;
    }

    /**
     * Admits an already-matched proposal for a specific {@code vehicleScopeId} (per-vehicle 5s
     * repeat window so two distinct vehicles can be voice-controlled back-to-back without dropping
     * the second car's command, while duplicate notifications and same-car bursts remain throttled).
     */
    Accepted admitMatchedProposal(
            String vehicleScopeId,
            VoiceAdapter.Notice notice,
            VoiceAdapter.Proposal proposal,
            long now,
            long elapsed) {
        if (proposal == null || proposal.source() == null || !isFreshNotice(notice, now)) return null;
        if (!recent.computeIfAbsent(proposal.source(), ignored -> new Recent())
                .admit(vehicleScopeId, notice, proposal, now, elapsed)) {
            return null;
        }
        String id = Long.toString(notice.postedAt(), 36) + "-" + Integer.toUnsignedString(notice.key().hashCode(), 36);
        return new Accepted(id, proposal);
    }

    Accepted receive(BrandConfig brand, VoiceAdapter.Notice notice,
                     BiPredicate<ModuleRegistry.Voice, BrandConfig> allowed, long now, long elapsed) {
        ModuleRegistry.Voice source = notice == null ? null : ModuleRegistry.Voice.fromPackage(notice.sourcePackage());
        if (source == null || !allowed.test(source, brand) || !isFreshNotice(notice, now)) return null;

        VoiceAdapter adapter = active.computeIfAbsent(source, entry ->
                entry == ModuleRegistry.Voice.MI_HOME ? new MiHomeVoice(miHomeRules) : entry.factory.get());
        VoiceAdapter.Proposal proposal = adapter.parse(brand, notice);
        if (proposal == null || proposal.source() != source || !brand.namespace.equals(proposal.namespace())
                || proposal.postedAt() != notice.postedAt()) return null;
        return admitMatchedProposal("", notice, proposal, now, elapsed);
    }

    void stop(ModuleRegistry.Voice source) { active.remove(source); }
    void stop() { active.clear(); }
}
