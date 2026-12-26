package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.ControlReceipts.Stage.*;
import static com.otrong.carcontrol.phone.ControlReceipts.outcome;
import static org.junit.Assert.*;

public class ControlReceiptsTest {
    @Test public void onlyVerifiedReadbackIsPositive() {
        assertEquals(VERIFIED, outcome(false, false, false, true, true, false));
        assertEquals(UPDATED, outcome(false, false, false, false, true, false));
        assertEquals(TIMEOUT, outcome(false, false, false, true, false, true));
        assertEquals(UNKNOWN, outcome(false, false, false, false, false, false));
        assertEquals(FAILURE, outcome(false, false, true, true, true, false));
        assertEquals(CONFIRM, outcome(true, false, false, true, true, false));
        assertEquals(SUBMITTED, outcome(true, true, false, true, false, true));
    }

    @Test public void outOfOrderAndDuplicateCallbacksDoNotRewriteLatest() {
        var book = new ControlReceipts();
        var first = book.begin("A", 1, "穿戴 · 上锁", WAITING);
        var second = book.begin("A", 2, "手机 · 解锁", WAITING);
        second.finish(TIMEOUT);
        second.finish(VERIFIED);
        first.finish(VERIFIED);
        assertTrue(book.render("A", true).contains(TIMEOUT.text));
        assertFalse(book.render("A", true).contains(VERIFIED.text));
        assertTrue(book.render("A", false).contains(VERIFIED.text));
    }

    @Test public void isolatedBoundedHistoryAndInterruptedConfirmation() {
        var book = new ControlReceipts();
        book.begin("", 1, "unbound", BLOCKED);
        var other = book.begin("B", 2, "穿戴 · 上锁", WAITING);
        other.finish(SUBMITTED);
        other.finish(INTERRUPTED);
        for (int i = 0; i < 8; i++) book.begin("A", i, "手机" + i, BLOCKED);
        assertEquals(5, book.render("A", false).split("\n\n").length);
        assertFalse(book.render("A", false).contains("手机2"));
        assertFalse(book.render("A", false).contains("穿戴"));
        assertTrue(book.render("B", true).contains(INTERRUPTED.text));
        assertTrue(book.render("", false).isEmpty());
    }
}
