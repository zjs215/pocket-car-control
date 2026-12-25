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

    private final Map<WearTransport.Session, Boolean> nodeThemeDay = new LinkedHashMap<>();
    private final Set<WearTransport.Session> velaVersionedHelloSessions = new HashSet<>();
    private final Set<WearTransport.Session> velaExplicitFullHelloSessions = new HashSet<>();
    private final Set<WearTransport.Session> liteSessions = new HashSet<>();
    private final Map<WearTransport.Session, String> blueOsDeliveredThemes = new LinkedHashMap<>();
    private final Map<WearTransport.Session, Long> lastInboundElapsedMs = new LinkedHashMap<>();

    void recordInboundActivity(WearTransport.Session session, long nowElapsedMs) {
        if (session == null || nowElapsedMs < 0L) return;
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
        if (session == null) return;
        ModuleRegistry.Wear transport = session.transport();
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
            } else {
                liteSessions.remove(session);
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

    void recordBlueOsTheme(WearTransport.Session session, JSONObject sanitizedTheme) {
        if (session == null || session.transport() != ModuleRegistry.Wear.BLUEOS_BLE) return;
        if (sanitizedTheme == null) {
            blueOsDeliveredThemes.remove(session);
        } else {
            blueOsDeliveredThemes.put(session, sanitizedTheme.toString());
        }
    }

    JSONObject filterUnchangedBlueOsStateTheme(WearTransport.Session session, JSONObject sanitizedTheme) {
        if (session == null || sanitizedTheme == null) return null;
        String encoded = sanitizedTheme.toString();
        if (encoded.equals(blueOsDeliveredThemes.get(session))) {
            return null;
        }
        blueOsDeliveredThemes.put(session, encoded);
        return sanitizedTheme;
    }

    boolean isLiteSession(WearTransport.Session session) {
        return session != null && liteSessions.contains(session);
    }

    boolean hasVersionedHello(WearTransport.Session session) {
        return session != null && velaVersionedHelloSessions.contains(session);
    }

    boolean hasExplicitFullHello(WearTransport.Session session) {
        return session != null && velaExplicitFullHelloSessions.contains(session);
    }

    void onDisconnected(WearTransport.Session session) {
        if (session == null) return;
        nodeThemeDay.remove(session);
        velaVersionedHelloSessions.remove(session);
        velaExplicitFullHelloSessions.remove(session);
        liteSessions.remove(session);
        blueOsDeliveredThemes.remove(session);
        lastInboundElapsedMs.remove(session);
    }

    void clear() {
        nodeThemeDay.clear();
        velaVersionedHelloSessions.clear();
        velaExplicitFullHelloSessions.clear();
        liteSessions.clear();
        blueOsDeliveredThemes.clear();
        lastInboundElapsedMs.clear();
    }

    int trackedSessionCount() {
        Set<WearTransport.Session> all = new HashSet<>(nodeThemeDay.keySet());
        all.addAll(velaVersionedHelloSessions);
        all.addAll(velaExplicitFullHelloSessions);
        all.addAll(liteSessions);
        all.addAll(blueOsDeliveredThemes.keySet());
        all.addAll(lastInboundElapsedMs.keySet());
        return all.size();
    }
}
