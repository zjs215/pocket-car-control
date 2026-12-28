package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public final class BlueOsHandshakeTest {
    private final List<Runnable> timers = new ArrayList<>();
    private long delay;
    private int timeouts;
    private final BlueOsHandshake session = new BlueOsHandshake("watch-a", (task, ms) -> {
        timers.add(task);
        delay = ms;
    }, task -> assertTrue(timers.remove(task)));
    private final Runnable timeout = () -> timeouts++;

    @Test public void discoveredMailboxAndResetDoNotProveTheAppIsOnline() {
        assertFalse(session.confirmApplication("watch-a"));
        assertTrue(session.beginDiscovery(false, timeout));
        assertTrue(session.servicesDiscovered());
        assertTrue(session.activate(false, 0));
        session.recordWriteSuccess(BlueOsBleFrames.buildPhoneResetFrame(session.attBytes()));
        assertFalse(session.applicationConfirmed());
        assertFalse(WearableCardModel.isConnectedLinkStatus(session.applicationStatus(), true));
        assertFalse(WearableCardModel.headerStatusText(session.applicationStatus(), true, "1.0.8")
                .contains("1.0.8"));
        assertFalse(session.confirmApplication("watch-b"));
        assertFalse(session.applicationConfirmed());
        assertTrue(session.confirmApplication("watch-a"));
        assertTrue(session.applicationConfirmed());
        assertTrue(WearableCardModel.isConnectedLinkStatus(session.applicationStatus(), true));
        session.close();
        assertEquals("watch-a", session.node());
        assertFalse(session.applicationConfirmed());
        assertFalse(session.confirmApplication("watch-a"));
    }

    @Test public void oldAndWrongDirectionCallbacksCannotConsumeTheCurrentAttOperation() {
        var read = BlueOsWatchLink.OpKind.READ;
        var write = BlueOsWatchLink.OpKind.WRITE;
        var mailbox = BlueOsBleFrames.MAILBOX_UUID;
        assertFalse(BlueOsWatchLink.matchesAttCallback(null, read, mailbox));
        assertFalse(BlueOsWatchLink.matchesAttCallback(read, write, mailbox));
        assertFalse(BlueOsWatchLink.matchesAttCallback(write, read, mailbox));
        assertFalse(BlueOsWatchLink.matchesAttCallback(write, write, BlueOsBleFrames.SERVICE_UUID));
        assertFalse(BlueOsWatchLink.matchesAttCallback(read, read, null));
        assertTrue(BlueOsWatchLink.matchesAttCallback(read, read, mailbox));
        assertTrue(BlueOsWatchLink.matchesAttCallback(write, write, mailbox));
    }

    @Test public void noServicesCallbackTimesOutOnceAndRejectsLateSuccess() {
        assertTrue(session.beginDiscovery(false, timeout));
        assertEquals(10_000L, delay);
        assertFalse(session.beginDiscovery(false, timeout));
        assertEquals(1, timers.size());
        Runnable fired = timers.remove(0);
        fired.run();
        fired.run();
        assertEquals(1, timeouts);
        assertFalse(session.servicesDiscovered());
        assertFalse(session.activate(false, 0));
    }

    @Test public void refreshedServiceTableGetsItsOwnDeadline() {
        assertTrue(session.beginDiscovery(false, timeout));
        Runnable original = timers.get(0);
        assertTrue(session.servicesDiscovered());
        assertTrue(timers.isEmpty());
        assertFalse(session.servicesDiscovered());
        assertTrue(session.beginDiscovery(true, timeout));
        original.run();
        assertEquals(0, timeouts);
        assertEquals(1, timers.size());
        timers.remove(0).run();
        assertEquals(1, timeouts);
        assertFalse(session.servicesDiscovered());
    }

    @Test public void duplicateConnectedAndServicesCannotDisarmMtuFallback() {
        assertTrue(session.beginDiscovery(false, timeout));
        assertTrue(session.servicesDiscovered());
        session.awaitMtu(timeout);
        assertFalse(session.beginDiscovery(false, timeout));
        assertFalse(session.beginDiscovery(true, timeout));
        assertFalse(session.servicesDiscovered());
        assertEquals(BlueOsWatchLink.MTU_NEGOTIATION_TIMEOUT_MS, delay);
        timers.remove(0).run();
        assertEquals(1, timeouts);
        assertFalse(session.activate(true, 247));
    }

    @Test public void sharedLinkMtuCannotUndoLegacyResetOrChangeLiveChunkSize() {
        assertTrue(session.beginDiscovery(false, timeout));
        assertFalse(session.activate(true, 517));
        assertTrue(session.servicesDiscovered());
        assertTrue(session.activate(false, 0));
        assertFalse(session.activate(true, 247));
        assertArrayEquals(BlueOsBleFrames.buildPhoneResetFrame(),
                BlueOsBleFrames.buildPhoneResetFrame(session.attBytes()));
        assertTrue(timers.isEmpty());
    }

    @Test public void successfulNegotiationActivatesOnlyOnceAndCancelsBothTimers() {
        assertTrue(session.beginDiscovery(false, timeout));
        assertTrue(session.servicesDiscovered());
        session.awaitMtu(timeout);
        Runnable oldTimer = timers.get(0);
        assertTrue(session.activate(true, 185));
        assertEquals(182, session.attBytes());
        assertFalse(session.activate(true, 517));
        assertEquals(182, session.attBytes());
        assertTrue(timers.isEmpty());
        oldTimer.run();
        assertEquals(0, timeouts);
    }

    @Test public void idleBeforeFirstLargeReplyDoesNotProveLargeWritesWork() {
        assertTrue(session.beginDiscovery(false, timeout));
        assertTrue(session.servicesDiscovered());
        session.awaitMtu(timeout);
        assertTrue(session.activate(true, 247));
        byte[] reset = BlueOsBleFrames.buildPhoneResetFrame(session.attBytes());
        session.recordWriteSuccess(reset);
        BlueOsBleFrames.WatchRxAssembler.Step idle = new BlueOsBleFrames.WatchRxAssembler()
                .onReadPacket(BlueOsBleFrames.buildIdleFrame(BlueOsBleFrames.RX_MTU_NEGOTIATED_FLAG, 0));
        int cap = BlueOsWatchLink.resolveEffectiveTxAttBytes(session.attBytes(), idle.watchMtuNegotiated());
        byte[] reply = BlueOsBleFrames.packetizePhoneMessage(1, "a simulated phone status reply", cap).get(0);
        assertFalse(session.firstLargeWriteStalled(null));
        assertFalse(session.firstLargeWriteStalled(reset));
        assertTrue(session.firstLargeWriteStalled(reply));
        session.recordWriteSuccess(reply);
        assertFalse(session.firstLargeWriteStalled(reply));
    }

    @Test public void closeCancelsDiscoveryAndIgnoresQueuedCallback() {
        assertTrue(session.beginDiscovery(false, timeout));
        Runnable oldTimer = timers.get(0);
        session.close();
        oldTimer.run();
        assertTrue(timers.isEmpty());
        assertFalse(session.servicesDiscovered());
        assertEquals(0, timeouts);
    }
}
