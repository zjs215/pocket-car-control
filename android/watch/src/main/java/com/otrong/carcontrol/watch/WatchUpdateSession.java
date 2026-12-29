package com.otrong.carcontrol.watch;

import java.util.UUID;

/** Owned by the UI thread. A phone offer is metadata, not permission to restart a paused job. */
final class WatchUpdateSession {
    enum Mode {
        AUTO("自动选择"), BLUETOOTH("仅蓝牙直传"), PHONE_WIFI("等手机 Wi-Fi");

        final String label;
        Mode(String label) { this.label = label; }

        static Mode restore(String value) {
            for (Mode mode : values()) if (mode.name().equals(value)) return mode;
            return AUTO;
        }

        boolean allowsWatchNetwork() { return this == AUTO; }
    }

    enum Decision { IGNORE, DISPLAY, START, RELAY }

    private String id = "";
    private String phone = "";
    private String pausedDigest = "";
    private String lastPhoneStart = "";
    private long generation;

    String id() { return id; }
    long generation() { return generation; }

    void begin(String peer) {
        generation++;
        id = UUID.randomUUID().toString();
        phone = peer == null ? "" : peer;
        pausedDigest = "";
    }

    void pause(String digest) {
        generation++;
        pausedDigest = digest;
        id = "";
    }

    boolean wasPaused(String digest) { return !pausedDigest.isEmpty() && pausedDigest.equals(digest); }

    boolean samePhone(String peer) {
        return !phone.isEmpty() && phone.equals(peer);
    }

    Decision receive(WatchSelfUpdater.Phase phase, WatchSelfUpdater.Offer current,
                     WatchSelfUpdater.Offer incoming, String peer, String replyId,
                     boolean autoStart, String phoneStart) {
        if (phase == WatchSelfUpdater.Phase.TRANSFERRING || phase == WatchSelfUpdater.Phase.VERIFYING
                || phase == WatchSelfUpdater.Phase.COMMITTING || phase == WatchSelfUpdater.Phase.AWAITING_SYSTEM_CONFIRM
                || phase == WatchSelfUpdater.Phase.NEED_UNKNOWN_SOURCES_PERMISSION) return Decision.IGNORE;
        if (!replyId.isEmpty() && (!id.equals(replyId) || phase != WatchSelfUpdater.Phase.WAITING_PHONE)) {
            return Decision.IGNORE;
        }
        if (phase == WatchSelfUpdater.Phase.WAITING_PHONE) {
            // Old companions do not echo a request id. Still require a matching phone and package.
            if (!samePhone(peer) || current == null || !incoming.phoneCached
                    || current.versionCode != incoming.versionCode || !current.version.equals(incoming.version)
                    || current.size != incoming.size || !current.sha256.equals(incoming.sha256)) return Decision.IGNORE;
            return Decision.RELAY;
        }
        boolean explicit = !phoneStart.isEmpty() && !phoneStart.equals(lastPhoneStart);
        if (explicit) lastPhoneStart = phoneStart;
        if (autoStart && (explicit || (phoneStart.isEmpty() && pausedDigest.isEmpty()))) {
            return Decision.START;
        }
        if (pausedDigest.equals(incoming.sha256) || phase == WatchSelfUpdater.Phase.READY_TO_INSTALL) {
            return Decision.IGNORE;
        }
        return Decision.DISPLAY;
    }
}
