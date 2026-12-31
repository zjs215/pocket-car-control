package com.otrong.carcontrol.phone;

/** Only a live connection can arm a disconnect alert. */
final class ShizukuConnectionState {
    enum Action { NONE, WAIT, CLEAR, NOTIFY }
    private enum Phase { OFFLINE, ONLINE, WAITING, REPORTED }
    private Phase phase = Phase.OFFLINE;

    Action update(boolean enabled, boolean connected) {
        if (!enabled || connected) {
            boolean clear = phase == Phase.WAITING || phase == Phase.REPORTED;
            phase = enabled ? Phase.ONLINE : Phase.OFFLINE;
            return clear ? Action.CLEAR : Action.NONE;
        }
        if (phase != Phase.ONLINE) return Action.NONE;
        phase = Phase.WAITING;
        return Action.WAIT;
    }

    Action confirm(boolean enabled, boolean connected) {
        if (phase != Phase.WAITING) return Action.NONE;
        if (!enabled || connected) return update(enabled, connected);
        phase = Phase.REPORTED;
        return Action.NOTIFY;
    }
}
