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
    private record ActionKey(String namespace, VoiceAdapter.Kind kind, CarAction action,
                             ControlDirection direction, LynkConfirmation toggle) {}

    private static final class Recent {
        final Set<NoticeKey> notices = new LinkedHashSet<>();
        final Map<ActionKey, Long> nextActionAt = new LinkedHashMap<>();

        boolean admit(VoiceAdapter.Notice notice, VoiceAdapter.Proposal proposal, long now, long elapsed) {
            notices.removeIf(previous -> now - previous.postedAt() > MAX_AGE_MS);
            if (!notices.add(new NoticeKey(notice.key(), notice.postedAt()))) return false;
            if (notices.size() > RECENT_LIMIT) notices.remove(notices.iterator().next());

            boolean legacy = proposal.source() == ModuleRegistry.Voice.MI_HOME;
            if (legacy && proposal.kind() == VoiceAdapter.Kind.TEST) return true;
            nextActionAt.values().removeIf(expiry -> elapsed >= expiry);
            ActionKey action = new ActionKey(legacy ? "" : proposal.namespace(), proposal.kind(),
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

    Accepted receive(BrandConfig brand, VoiceAdapter.Notice notice,
                     BiPredicate<ModuleRegistry.Voice, BrandConfig> allowed, long now, long elapsed) {
        ModuleRegistry.Voice source = ModuleRegistry.Voice.fromPackage(notice.sourcePackage());
        if (source == null || !allowed.test(source, brand) || notice.key() == null) return null;
        long age = now - notice.postedAt();
        if (notice.postedAt() <= 0 || age < 0 || age > MAX_AGE_MS) return null;

        VoiceAdapter adapter = active.computeIfAbsent(source, entry ->
                entry == ModuleRegistry.Voice.MI_HOME ? new MiHomeVoice(miHomeRules) : entry.factory.get());
        VoiceAdapter.Proposal proposal = adapter.parse(brand, notice);
        if (proposal == null || proposal.source() != source || !brand.namespace.equals(proposal.namespace())
                || proposal.postedAt() != notice.postedAt()) return null;
        if (!recent.computeIfAbsent(source, ignored -> new Recent()).admit(notice, proposal, now, elapsed)) return null;

        String id = Long.toString(notice.postedAt(), 36) + "-" + Integer.toUnsignedString(notice.key().hashCode(), 36);
        return new Accepted(id, proposal);
    }

    void stop(ModuleRegistry.Voice source) { active.remove(source); }
    void stop() { active.clear(); }
}
