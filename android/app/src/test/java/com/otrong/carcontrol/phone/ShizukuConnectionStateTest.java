package com.otrong.carcontrol.phone;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static com.otrong.carcontrol.phone.ShizukuConnectionState.Action.*;

public class ShizukuConnectionStateTest {
    private final ShizukuConnectionState state = new ShizukuConnectionState();

    @Test public void coldStartAndDisabledServiceAreSilent() {
        assertEquals(NONE, state.update(true, false));
        assertEquals(NONE, state.update(false, true));
        assertEquals(NONE, state.update(false, false));
        assertEquals(NONE, state.confirm(true, false));
    }

    @Test public void oneNoticePerDisconnectAndReconnectRearms() {
        state.update(true, true);
        assertEquals(WAIT, state.update(true, false));
        assertEquals(NONE, state.update(true, false));
        assertEquals(NOTIFY, state.confirm(true, false));
        assertEquals(NONE, state.confirm(true, false));
        assertEquals(NONE, state.update(true, false));
        assertEquals(CLEAR, state.update(true, true));
        assertEquals(WAIT, state.update(true, false));
        assertEquals(NOTIFY, state.confirm(true, false));
        assertEquals(CLEAR, state.update(false, false));
    }

    @Test public void quickRecoveryOrDisablingCancelsDelayedNotice() {
        state.update(true, true);
        state.update(true, false);
        assertEquals(CLEAR, state.update(true, true));
        assertEquals(NONE, state.confirm(true, false));
        state.update(true, false);
        assertEquals(CLEAR, state.confirm(true, true));
        state.update(true, false);
        assertEquals(CLEAR, state.update(false, false));
        assertEquals(NONE, state.confirm(false, false));
        assertEquals(NONE, state.update(true, false));
    }
}
