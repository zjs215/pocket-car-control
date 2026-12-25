package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class WatchUsbHelperTest {
    @Test
    public void inspectDevicesHandlesNullAndEmptyCollectionsSafely() {
        WatchUsbHelper.Snapshot nullSnap = WatchUsbHelper.inspectDevices(null);
        assertEquals(WatchUsbHelper.State.NONE, nullSnap.state());
        assertNull(nullSnap.adbDevice());
        assertEquals("", nullSnap.deviceLabel());

        WatchUsbHelper.Snapshot emptySnap = WatchUsbHelper.inspectDevices(List.of());
        assertEquals(WatchUsbHelper.State.NONE, emptySnap.state());
        assertNull(emptySnap.adbDevice());

        WatchUsbHelper.Snapshot singleNull = WatchUsbHelper.inspectDevices(Collections.singletonList(null));
        assertEquals(WatchUsbHelper.State.NONE, singleNull.state());
        assertEquals("", WatchUsbHelper.formatDeviceLabel(null));
    }
}
