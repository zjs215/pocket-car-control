package com.otrong.carcontrol.phone;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Recalculates timed scan boundaries only when the schedule, clock or time zone changes. */
final class KeyRangingWindow {
    enum Phase { ACTIVE, PREPARING, PAUSED }

    private long revision = -1;
    private Instant boundary;
    private ZoneId zone;
    private Instant wake;
    private Phase phase = Phase.ACTIVE;

    void invalidate() { revision = -1; }
    Instant wake() { return wake; }
    Phase phase() { return phase; }

    void update(ZonedDateTime now, boolean unlock, boolean lock, GalaxyUnlockProfiles profiles) {
        update(now, unlock, lock, false, profiles);
    }

    void update(ZonedDateTime now, boolean unlock, boolean lock, boolean keepActive, GalaxyUnlockProfiles profiles) {
        Instant time = now.toInstant();
        boolean continuous = lock || keepActive;
        if (unlock && !continuous && !profiles.defaultEnabled()) {
            if (revision != profiles.selectionRevision() || !now.getZone().equals(zone)
                    || boundary != null && !time.isBefore(boundary)) {
                zone = now.getZone();
                revision = profiles.selectionRevision();
                boundary = profiles.nextWindowChange(now);
            }
        } else {
            revision = -1;
            boundary = null;
        }
        phase = phase(continuous, unlock && profiles.canUnlockAt(now.toLocalDateTime()), time, boundary);
        wake = phase == Phase.PAUSED && boundary != null ? GalaxyUnlockPreScan.scanStart(boundary) : boundary;
    }

    static Phase phase(boolean lock, boolean unlockInWindow, Instant now, Instant boundary) {
        if (lock || unlockInWindow) return Phase.ACTIVE;
        return GalaxyUnlockPreScan.active(now, boundary) ? Phase.PREPARING : Phase.PAUSED;
    }

    long nextDelay(Instant now, long normal) {
        long delay = phase == Phase.PAUSED ? 300_000L : normal;
        return wake == null ? delay : Math.max(1L, Math.min(delay, Duration.between(now, wake).toMillis()));
    }
}
