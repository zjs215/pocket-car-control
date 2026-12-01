package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.ControlDirection.LOCK;
import static com.otrong.carcontrol.phone.ControlDirection.UNLOCK;
import static org.junit.Assert.*;

public class LockResultTest {
    @Test public void acceptsOnlyTheRequestedDirectionFromALaterOfficialReading() {
        var unlocked = new LockResult.Reading(5, 120_000, false, LOCK);
        var locked = new LockResult.Reading(6, 180_000, false, UNLOCK);
        assertTrue(LockResult.verifies(LOCK, unlocked, locked, false));
        assertTrue(LockResult.verifies(UNLOCK, locked, new LockResult.Reading(7, 240_000, false, LOCK), false));
        assertFalse(LockResult.verifies(LOCK, unlocked, new LockResult.Reading(6, 180_000, false, LOCK), false));
        assertFalse(LockResult.verifies(LOCK, unlocked, new LockResult.Reading(5, 180_000, false, UNLOCK), true));
        assertFalse(LockResult.verifies(LOCK, unlocked, new LockResult.Reading(6, 60_000, false, UNLOCK), true));
        assertFalse(LockResult.verifies(LOCK, unlocked, new LockResult.Reading(6, 180_000, true, UNLOCK), true));
    }

    @Test public void sameMinuteNeedsLoadingAndUnknownEvidenceNeverConfirms() {
        var before = new LockResult.Reading(9, 120_000, false, LOCK);
        var after = new LockResult.Reading(11, 120_000, false, UNLOCK);
        assertFalse(LockResult.verifies(LOCK, before, after, false));
        assertTrue(LockResult.verifies(LOCK, before, after, true));
        assertFalse(LockResult.verifies(LOCK, new LockResult.Reading(9, 120_000, false, null), after, true));
        assertFalse(LockResult.verifies(LOCK, new LockResult.Reading(9, 0, false, LOCK), after, true));
        assertFalse(LockResult.verifies(null, before, after, true));
    }

    @Test public void stagesKeepOperationIdentityAndDistinguishDeliveryFromObservedState() throws Exception {
        String id = "execute-1";
        assertEquals("上锁 · 已转交官方", new LockResult(id, LOCK, LockResult.Stage.SENT).text());
        var confirmation = new LockResult(id, LOCK, LockResult.Stage.PHONE_CONFIRM).json();
        assertEquals(id, confirmation.getString(0));
        assertEquals("上锁 · 待手机确认", confirmation.getString(1));
        assertTrue(confirmation.getBoolean(2));
        assertEquals("已上锁（官方卡片）", new LockResult(id, LOCK, LockResult.Stage.VERIFIED).text());
        assertEquals("已解锁（官方卡片）", new LockResult(id, UNLOCK, LockResult.Stage.VERIFIED).text());
        assertEquals("上锁 · 已取消", new LockResult(id, LOCK, LockResult.Stage.CANCELLED).text());
        var toggle = new LockResult(id, null, LockResult.Stage.UNKNOWN).json();
        assertEquals("切换车锁 · 结果待核实", toggle.getString(1));
        assertFalse(toggle.getBoolean(2));
    }
}
