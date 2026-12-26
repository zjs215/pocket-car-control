package com.otrong.carcontrol.phone;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** One phone GATT client, driven on the main thread. Shared-link callbacks can arrive unsolicited. */
final class BlueOsHandshake {
    static final long DISCOVERY_TIMEOUT_MS = 10_000L;

    private enum Phase { CONNECTING, DISCOVERING, SERVICES, WAITING_MTU, READY, CLOSED }

    private final BiConsumer<Runnable, Long> schedule;
    private final Consumer<Runnable> cancel;
    private Phase phase = Phase.CONNECTING;
    private Runnable pending;
    private boolean largeWriteSucceeded;
    private int attBytes = BlueOsBleFrames.MAX_ATT_BYTES;

    BlueOsHandshake(BiConsumer<Runnable, Long> schedule, Consumer<Runnable> cancel) {
        this.schedule = schedule;
        this.cancel = cancel;
    }

    boolean beginDiscovery(boolean rediscovery, Runnable onTimeout) {
        if (phase != (rediscovery ? Phase.SERVICES : Phase.CONNECTING)) return false;
        phase = Phase.DISCOVERING;
        arm(DISCOVERY_TIMEOUT_MS, onTimeout);
        return true;
    }

    boolean servicesDiscovered() {
        if (phase != Phase.DISCOVERING) return false;
        clearTimer();
        phase = Phase.SERVICES;
        return true;
    }

    void awaitMtu(Runnable onTimeout) {
        if (phase != Phase.SERVICES) return;
        phase = Phase.WAITING_MTU;
        arm(BlueOsWatchLink.MTU_NEGOTIATION_TIMEOUT_MS, onTimeout);
    }

    // Only the response to this client's request may raise the cap sent in RESET. In particular,
    // another client negotiating a large MTU must never take a legacy reconnect out of 20B mode.
    boolean activate(boolean fromMtuCallback, int mtu) {
        if (phase != (fromMtuCallback ? Phase.WAITING_MTU : Phase.SERVICES)) return false;
        clearTimer();
        if (fromMtuCallback) attBytes = BlueOsBleFrames.attBytesFromMtu(mtu);
        phase = Phase.READY;
        return true;
    }

    int attBytes() { return attBytes; }

    // A small inbound HELLO or IDLE confirms neither direction's large-write tolerance.
    void recordWriteSuccess(byte[] packet) {
        if (packet != null && packet.length > BlueOsBleFrames.MAX_ATT_BYTES) largeWriteSucceeded = true;
    }

    boolean firstLargeWriteStalled(byte[] packet) {
        return phase == Phase.READY && attBytes > BlueOsBleFrames.MAX_ATT_BYTES && !largeWriteSucceeded
                && packet != null && packet.length > BlueOsBleFrames.MAX_ATT_BYTES;
    }

    void close() {
        clearTimer();
        phase = Phase.CLOSED;
    }

    private void arm(long delayMs, Runnable onTimeout) {
        pending = new Runnable() {
            @Override public void run() {
                if (pending != this) return;
                pending = null;
                phase = Phase.CLOSED;
                onTimeout.run();
            }
        };
        schedule.accept(pending, delayMs);
    }

    private void clearTimer() {
        if (pending != null) cancel.accept(pending);
        pending = null;
    }
}
