package com.otrong.carcontrol.phone;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** One phone GATT client, driven on the main thread. Shared-link callbacks can arrive unsolicited. */
final class BlueOsHandshake {
    static final long DISCOVERY_TIMEOUT_MS = 10_000L;

    private enum Phase {
        CONNECTING, DISCOVERING, SERVICES, WAITING_FOR_CHANGE, PROBING, WAITING_MTU, MAILBOX, CONFIRMED, CLOSED
    }

    private final String node;
    private final BiConsumer<Runnable, Long> schedule;
    private final Consumer<Runnable> cancel;
    private Phase phase = Phase.CONNECTING;
    private Runnable pending;
    private boolean serviceChangePending;
    private boolean rediscoveredAfterChange;
    private boolean largeWriteSucceeded;
    private int attBytes = BlueOsBleFrames.MAX_ATT_BYTES;

    BlueOsHandshake(String node, BiConsumer<Runnable, Long> schedule, Consumer<Runnable> cancel) {
        this.node = node;
        this.schedule = schedule;
        this.cancel = cancel;
    }

    boolean awaitingConnection() { return phase == Phase.CONNECTING; }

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

    boolean beginMailboxProbe(Runnable onTimeout) {
        if (phase != Phase.SERVICES) return false;
        phase = Phase.PROBING;
        arm(BlueOsWatchLink.FOREGROUND_ATT_TIMEOUT_MS, onTimeout);
        return true;
    }

    boolean finishMailboxProbe() {
        if (phase != Phase.PROBING) return false;
        clearTimer();
        phase = Phase.SERVICES;
        return true;
    }

    boolean awaitServiceChange(long delayMs, Runnable onTimeout) {
        if (phase != Phase.SERVICES || rediscoveredAfterChange) return false;
        phase = Phase.WAITING_FOR_CHANGE;
        arm(delayMs, onTimeout);
        return true;
    }

    // True when rediscovery can start now. During discovery or a probe, let the
    // outstanding operation finish and discard its result before rediscovering.
    boolean serviceChanged() {
        if (phase == Phase.WAITING_FOR_CHANGE) {
            clearTimer();
            phase = Phase.SERVICES;
            serviceChangePending = true;
            return true;
        }
        if (phase == Phase.DISCOVERING || phase == Phase.PROBING) serviceChangePending = true;
        return false;
    }

    boolean serviceChangePending() { return serviceChangePending; }

    boolean takeServiceRediscovery() {
        if (phase != Phase.SERVICES || !serviceChangePending || rediscoveredAfterChange) return false;
        serviceChangePending = false;
        rediscoveredAfterChange = true;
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
        if (serviceChangePending || phase != (fromMtuCallback ? Phase.WAITING_MTU : Phase.SERVICES)) return false;
        clearTimer();
        if (fromMtuCallback) attBytes = BlueOsBleFrames.attBytesFromMtu(mtu);
        phase = Phase.MAILBOX;
        return true;
    }

    String node() { return node; }

    // RESET, IDLE and individual chunks are transport progress. Only WearLink can
    // confirm a decoded BandMessage from this live session.
    boolean confirmApplication(String source) {
        if (phase != Phase.MAILBOX || !node.equals(source)) return false;
        phase = Phase.CONFIRMED;
        return true;
    }

    boolean applicationConfirmed() { return phase == Phase.CONFIRMED; }

    String applicationStatus() {
        return applicationConfirmed() ? "已收到手表消息" : "蓝河服务已发现，等待「腕上车控」握手";
    }

    int attBytes() { return attBytes; }

    // A small inbound HELLO or IDLE confirms neither direction's large-write tolerance.
    void recordWriteSuccess(byte[] packet) {
        if (packet != null && packet.length > BlueOsBleFrames.MAX_ATT_BYTES) largeWriteSucceeded = true;
    }

    boolean firstLargeWriteStalled(byte[] packet) {
        return (phase == Phase.MAILBOX || phase == Phase.CONFIRMED)
                && attBytes > BlueOsBleFrames.MAX_ATT_BYTES && !largeWriteSucceeded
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
