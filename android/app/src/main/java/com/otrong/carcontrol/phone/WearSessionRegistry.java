package com.otrong.carcontrol.phone;

import org.json.JSONObject;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Owns per-session wear transport state (theme day/night, Vela versioned hello,
 * Vela / BlueOS Lite classification, BlueOS BLE delivered theme deduplication, and
 * inbound activity timestamps for Vela foreground session liveness) so {@link GarageApp}
 * does not store raw transport maps.
 */
final class WearSessionRegistry {
    static final long VELA_ACTIVE_SESSION_WINDOW_MS = 45_000L;

    enum LiteTransition {
        NONE,
        MARK_LITE,
        CLEAR_LITE
    }

    record StatusLiteDecision(boolean isLiteSession, LiteTransition transition) {}

    record HelloEvidence(String version, boolean lite, long receivedAtMs, boolean requestedStatus) {}
    private final Map<WearTransport.Session, HelloEvidence> hellos = new LinkedHashMap<>();
    final WearStatusReplies statusReplies = new WearStatusReplies();

    boolean recordStatusRequest(WearTransport.Session session) {
        HelloEvidence hello = hellos.get(session);
        if (hello == null || hello.requestedStatus()) return false;
        hellos.put(session, new HelloEvidence(hello.version(), hello.lite(), hello.receivedAtMs(), true));
        return true;
    }

    HelloEvidence matchingHello(WearInstallerLink.HandshakeSession target, long nowElapsedMs) {
        if (target == null || target.installedAtMs() <= 0 || !AppUpdater.isVersion(target.expectedVersion())) return null;
        if (!WearInstallerLink.HINT_ANDROID_WATCH.equals(target.targetHint())
                && !WearInstallerLink.HINT_VELA.equals(target.targetHint())) return null;
        ModuleRegistry.Wear channel = WearInstallerLink.transportForTargetHint(target.targetHint());
        HelloEvidence match = null;
        for (var entry : hellos.entrySet()) {
            var session = entry.getKey();
            var hello = entry.getValue();
            if (session.transport() != channel || !isActiveWearSession(session, nowElapsedMs)
                    || hello.receivedAtMs() < target.installedAtMs()
                    || !target.expectedVersion().trim().equals(hello.version())
                    || (channel == ModuleRegistry.Wear.VELA && hello.lite() != target.lite())) continue;
            if (match != null) return null; // Multiple possible devices, no unique match.
            match = hello;
        }
        return match;
    }

    private final Map<WearTransport.Session, Boolean> nodeThemeDay = new LinkedHashMap<>();
    private final Set<WearTransport.Session> velaVersionedHelloSessions = new HashSet<>();
    private final Set<WearTransport.Session> velaExplicitFullHelloSessions = new HashSet<>();
    private final Set<WearTransport.Session> liteSessions = new HashSet<>();
    private final Set<WearTransport.Session> blueOsCarFetchSessions = new HashSet<>();
    private final Map<WearTransport.Session, String> blueOsDeliveredThemes = new LinkedHashMap<>();
    private final Map<WearTransport.Session, Long> lastInboundElapsedMs = new LinkedHashMap<>();

    void recordInboundActivity(WearTransport.Session session, long nowElapsedMs) {
        if (session == null || nowElapsedMs < 0L) return;
        if (!isActiveWearSession(session, nowElapsedMs)) statusReplies.forget(session);
        lastInboundElapsedMs.put(session, nowElapsedMs);
    }

    Long lastInboundActivityFor(WearTransport.Session session) {
        return session == null ? null : lastInboundElapsedMs.get(session);
    }

    boolean isActiveWearSession(WearTransport.Session session, long nowElapsedMs) {
        if (session == null) return false;
        if (session.transport() != ModuleRegistry.Wear.VELA) {
            return true;
        }
        Long lastInbound = lastInboundElapsedMs.get(session);
        return lastInbound != null
                && nowElapsedMs >= lastInbound
                && (nowElapsedMs - lastInbound) <= VELA_ACTIVE_SESSION_WINDOW_MS;
    }

    private static boolean isExplicitVelaFullVersion(String bandApp) {
        if (bandApp == null) return false;
        String trimmed = bandApp.trim();
        return AppUpdater.isVersion(trimmed)
                && AppUpdater.compareVersions(trimmed, WearVersionTracker.VELA_EXPLICIT_LITE_MIN_VERSION) >= 0;
    }

    void recordHello(WearTransport.Session session, String bandApp, boolean lite) {
        recordHello(session, bandApp, lite, false, System.currentTimeMillis());
    }

    void recordHello(WearTransport.Session session, String bandApp, boolean lite, long nowMs) {
        recordHello(session, bandApp, lite, false, nowMs);
    }

    void recordHello(WearTransport.Session session, String bandApp, boolean lite, boolean carFetch, long nowMs) {
        if (session == null) return;
        statusReplies.forget(session);
        ModuleRegistry.Wear transport = session.transport();
        if (transport == ModuleRegistry.Wear.VELA || transport == ModuleRegistry.Wear.SPP) {
            hellos.put(session, new HelloEvidence(bandApp == null ? "" : bandApp.trim(), lite, nowMs, false));
        }
        if (transport == ModuleRegistry.Wear.VELA) {
            if (lite) {
                liteSessions.add(session);
                velaVersionedHelloSessions.remove(session);
                velaExplicitFullHelloSessions.remove(session);
            } else {
                liteSessions.remove(session);
                if (bandApp != null && !bandApp.isEmpty()) {
                    velaVersionedHelloSessions.add(session);
                    if (isExplicitVelaFullVersion(bandApp)) {
                        velaExplicitFullHelloSessions.add(session);
                    } else {
                        velaExplicitFullHelloSessions.remove(session);
                    }
                }
            }
            return;
        }
        if (transport == ModuleRegistry.Wear.BLUEOS_BLE) {
            blueOsDeliveredThemes.remove(session);
            if (lite) {
                liteSessions.add(session);
                blueOsCarFetchSessions.remove(session);
            } else {
                liteSessions.remove(session);
                if (carFetch) {
                    blueOsCarFetchSessions.add(session);
                } else {
                    blueOsCarFetchSessions.remove(session);
                }
            }
        }
    }

    StatusLiteDecision resolveStatusLiteMode(WearTransport.Session session, boolean hasThemeSync) {
        if (session == null || session.transport() != ModuleRegistry.Wear.VELA) {
            return new StatusLiteDecision(false, LiteTransition.NONE);
        }
        if (velaExplicitFullHelloSessions.contains(session)) {
            liteSessions.remove(session);
            return new StatusLiteDecision(false, LiteTransition.CLEAR_LITE);
        }
        boolean isLite = liteSessions.contains(session)
                || (!hasThemeSync && velaVersionedHelloSessions.contains(session));
        if (isLite) {
            liteSessions.add(session);
            return new StatusLiteDecision(true, LiteTransition.MARK_LITE);
        }
        if (hasThemeSync) {
            liteSessions.remove(session);
            return new StatusLiteDecision(false, LiteTransition.CLEAR_LITE);
        }
        return new StatusLiteDecision(false, LiteTransition.NONE);
    }

    void recordThemeDay(WearTransport.Session session, Boolean themeDay) {
        if (session == null || themeDay == null) return;
        nodeThemeDay.put(session, themeDay);
    }

    Boolean themeDayFor(WearTransport.Session session) {
        return session == null ? null : nodeThemeDay.get(session);
    }

    void recordBlueOsTheme(WearTransport.Session session, JSONObject deliveredTheme) {
        if (session == null || session.transport() != ModuleRegistry.Wear.BLUEOS_BLE || deliveredTheme == null) {
            return;
        }
        blueOsDeliveredThemes.put(session, deliveredTheme.toString());
    }

    JSONObject filterUnchangedBlueOsStateTheme(WearTransport.Session session, JSONObject sanitizedTheme) {
        if (session == null || sanitizedTheme == null) return null;
        return sanitizedTheme.toString().equals(blueOsDeliveredThemes.get(session)) ? null : sanitizedTheme;
    }

    boolean isLiteSession(WearTransport.Session session) {
        return session != null && liteSessions.contains(session);
    }

    boolean isBlueOsCarFetchSession(WearTransport.Session session) {
        return session != null
                && session.transport() == ModuleRegistry.Wear.BLUEOS_BLE
                && !liteSessions.contains(session)
                && blueOsCarFetchSessions.contains(session);
    }

    boolean hasLiveBlueOsCarFetchSession() {
        return !blueOsCarFetchSessions.isEmpty();
    }

    boolean hasVersionedHello(WearTransport.Session session) {
        return session != null && velaVersionedHelloSessions.contains(session);
    }

    boolean hasExplicitFullHello(WearTransport.Session session) {
        return session != null && velaExplicitFullHelloSessions.contains(session);
    }

    void onDisconnected(WearTransport.Session session) {
        if (session == null) return;
        statusReplies.forget(session);
        nodeThemeDay.remove(session);
        hellos.remove(session);
        velaVersionedHelloSessions.remove(session);
        velaExplicitFullHelloSessions.remove(session);
        liteSessions.remove(session);
        blueOsCarFetchSessions.remove(session);
        blueOsDeliveredThemes.remove(session);
        lastInboundElapsedMs.remove(session);
    }

    void clear() {
        statusReplies.clear();
        nodeThemeDay.clear();
        hellos.clear();
        velaVersionedHelloSessions.clear();
        velaExplicitFullHelloSessions.clear();
        liteSessions.clear();
        blueOsCarFetchSessions.clear();
        blueOsDeliveredThemes.clear();
        lastInboundElapsedMs.clear();
    }

    private final Map<WearTransport.Session, String> sessionScreenForm = new LinkedHashMap<>();

    void recordScreenForm(WearTransport.Session session, String rawScreenForm) {
        if (session == null) return;
        String valid = com.otrong.carcontrol.wear.WearDeviceClassifier.ScreenFormFactor
                .fromWireToken(rawScreenForm).wireToken;
        if (!valid.isEmpty()) {
            sessionScreenForm.put(session, valid);
        }
    }

    String latestLiveScreenForm() {
        String latest = "";
        var it = sessionScreenForm.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!lastInboundElapsedMs.containsKey(entry.getKey())) {
                it.remove();
                continue;
            }
            if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                latest = entry.getValue();
            }
        }
        return latest;
    }

    int trackedSessionCount() {
        Set<WearTransport.Session> all = new HashSet<>(nodeThemeDay.keySet());
        all.addAll(hellos.keySet());
        all.addAll(velaVersionedHelloSessions);
        all.addAll(velaExplicitFullHelloSessions);
        all.addAll(liteSessions);
        all.addAll(blueOsCarFetchSessions);
        all.addAll(blueOsDeliveredThemes.keySet());
        all.addAll(lastInboundElapsedMs.keySet());
        return all.size();
    }
}
