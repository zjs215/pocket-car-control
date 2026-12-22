package com.otrong.carcontrol.installer;

import android.bluetooth.BluetoothSocket;

import java.io.IOException;

/** The authenticated socket used for a single installation attempt. */
final class BandSession implements AutoCloseable {
    final String address;
    final BluetoothSocket socket;
    final BandRfcomm.Route route;
    final boolean directRejected;
    final BandProtocol protocol;
    final BandDiagnostics.Trace trace;
    boolean keepAlivePending;
    volatile boolean keepAliveEnabled;
    private final BandWire wire;

    BandSession(String address, BluetoothSocket socket, BandRfcomm.Route route, boolean directRejected,
                WearableProfile profile, BandDiagnostics.Trace trace)
            throws IOException {
        this.address = address;
        this.socket = socket;
        this.route = route;
        this.directRejected = directRejected;
        this.trace = trace;
        BandWire.Mode preferredMode = profile != null && profile.prefersV1Spp()
                ? BandWire.Mode.V1 : BandWire.Mode.V2;
        boolean allowV1Fallback = profile == null || profile.allowsV1SppFallback();
        wire = new BandWire(socket.getInputStream(), socket.getOutputStream(), preferredMode, trace);
        protocol = new BandProtocol(wire, preferredMode, allowV1Fallback, trace);
    }

    boolean isOpen() {
        return socket.isConnected() && wire.isOpen();
    }

    @Override
    public void close() {
        keepAliveEnabled = false;
        trace.event("session.close", "socket_connected", socket.isConnected(), "wire_open", wire.isOpen());
        wire.close();
        try {
            socket.close();
        } catch (IOException alreadyClosed) {
            // The underlying link can also be closed by the system.
        } finally {
            protocol.close();
        }
    }
}
