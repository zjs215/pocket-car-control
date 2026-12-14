package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/** A pause never changes the configured actions or sends a lock command. */
final class GalaxyWashMode {
    static final long MANUAL = Long.MAX_VALUE;
    static final long WAIT_FOR_EXIT = -1L;
    static final int DEFAULT_MINUTES = 30;
    private static final String UNTIL = "galaxyWash.until";
    private static final String MINUTES = "galaxyWash.minutes";
    private final SharedPreferences prefs;

    GalaxyWashMode(SharedPreferences prefs) { this.prefs = prefs; }

    int minutes() { return prefs.getInt(MINUTES, DEFAULT_MINUTES); }

    void select(int minutes) {
        if (minutes != 0 && minutes != 15 && minutes != 30 && minutes != 60) return;
        prefs.edit().putInt(MINUTES, minutes).apply();
    }

    static long deadline(int minutes, long now) {
        return minutes == 0 ? MANUAL : now + minutes * 60_000L;
    }

    static long phase(long saved, long now) {
        return saved > 0 && saved != MANUAL && now >= saved ? WAIT_FOR_EXIT : saved;
    }

    long state() {
        long saved = prefs.getLong(UNTIL, 0);
        long state = phase(saved, System.currentTimeMillis());
        if (saved != state) save(state);
        return state;
    }

    boolean active() { return prefs.getLong(UNTIL, 0) > 0; }

    boolean blocked() { return prefs.getLong(UNTIL, 0) != 0; }

    void start() { save(deadline(minutes(), System.currentTimeMillis())); }

    void resume() { if (state() > 0) save(WAIT_FOR_EXIT); }

    void departed() { if (state() == WAIT_FOR_EXIT) clear(); }

    void clear() { prefs.edit().remove(UNTIL).apply(); }

    private void save(long value) { prefs.edit().putLong(UNTIL, value).apply(); }
}
