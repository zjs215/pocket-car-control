package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.Assert.*;

public class ParkingTimerTest {
    private static final long NOW = Instant.parse("2026-12-31T15:50:00Z").toEpochMilli();
    private static final long MIN = 60_000L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final ParkingCard CARD = new ParkingCard("B2", "C", "058", "",
            NOW - 13 * MIN, NOW + 7 * MIN);

    @Test public void existingReminderIsSelectedInsteadOfOffAndDoesNotSlideWhileEditing() {
        ParkingTimer timer = ParkingTimer.saved(CARD);
        var choices = timer.choices(CARD, NOW, ZONE);
        assertEquals("保留原提醒 · 23:57", choices.labels()[choices.checked()]);
        assertEquals(CARD.remindAt(), timer.deadline(NOW + MIN));
        assertEquals(0, timer.deadline(CARD.remindAt()));
        var expired = timer.choices(CARD, CARD.remindAt(), ZONE);
        assertEquals("不提醒", expired.labels()[expired.checked()]);
        assertEquals(0, ParkingTimer.OFF.deadline(NOW));
        assertEquals(ParkingTimer.OFF, ParkingTimer.saved(null));
    }

    @Test public void extendIsRelativeToTheSavedDeadlineAndDoesNotMoveTheStart() throws Exception {
        ParkingTimer timer = ParkingTimer.saved(CARD);
        var choices = timer.choices(CARD, NOW, ZONE);
        int extend = java.util.Arrays.asList(choices.labels()).indexOf("延后 15 分钟 · 明天 00:12");
        assertTrue(extend >= 0);
        ParkingTimer later = choices.rows().get(extend).timer();
        assertEquals(CARD.remindAt() + 15 * MIN, later.deadline(NOW + 5 * MIN));
        assertEquals(extend, later.choices(CARD, NOW, ZONE).checked());
        assertEquals(later, later.choices(CARD, NOW, ZONE).rows().get(extend).timer());
        var updated = new ParkingCard("B2", "C", "058", "", CARD.parkedAt(), later.deadline(NOW));
        assertEquals(CARD.parkedAt(), updated.wire().getLong("at"));
        assertEquals(NOW + 22 * MIN, updated.wire().getLong("remindAt"));
        assertEquals("明天 00:12", later.clock(NOW, ZONE));
        assertEquals("00:12", later.clock(NOW + 11 * MIN, ZONE));
    }

    @Test public void customDelayStartsAtSaveAndDoesNotGetRoundedToAPreset() {
        ParkingTimer timer = ParkingTimer.custom(" 045 ");
        assertEquals(NOW + 53 * MIN, timer.deadline(NOW + 8 * MIN));
        assertEquals("明天 00:35", timer.clock(NOW, ZONE));
        var choices = timer.choices(null, NOW, ZONE);
        assertEquals("自定义 · 45 分钟", choices.labels()[choices.checked()]);
        assertEquals("30 分钟后", choices.labels()[1]);
        assertEquals(NOW + 30 * MIN, choices.rows().get(1).timer().deadline(NOW));
        assertEquals(NOW + MIN, ParkingTimer.custom("1").deadline(NOW));
        assertEquals(NOW + 1440 * MIN, ParkingTimer.custom("1440").deadline(NOW));
        for (String bad : new String[]{null, "", "0", "0000", "-1", "1.5", "1e3", "1441", "2147483648"}) {
            assertThrows(IllegalArgumentException.class, () -> ParkingTimer.custom(bad));
        }
    }

    @Test public void countdownCeilsAndUpdatesOnlyAtTheNextMinuteOrDeadline() {
        long at = CARD.remindAt();
        assertEquals("距提醒 7 分钟", ParkingTimer.countdown(at, NOW));
        assertEquals("距提醒 2 分钟", ParkingTimer.countdown(at, at - MIN - 1));
        assertEquals("距提醒 1 分钟", ParkingTimer.countdown(at, at - MIN));
        assertEquals("距提醒 1 分钟", ParkingTimer.countdown(at, at - 1));
        assertEquals("已到提醒时间", ParkingTimer.countdown(at, at));
        assertEquals(MIN, ParkingTimer.nextChange(at, NOW));
        assertEquals(1, ParkingTimer.nextChange(at, at - MIN - 1));
        assertEquals(1, ParkingTimer.nextChange(at, at - 1));
        assertEquals(0, ParkingTimer.nextChange(at, at));
        assertEquals(0, ParkingTimer.nextChange(at, at + MIN));
        assertEquals(0, ParkingTimer.nextChange(0, NOW));
    }

    @Test public void invalidStoredReminderNeverBecomesAnActiveTimer() {
        for (long at : new long[]{0, NOW - 1, NOW, Long.MAX_VALUE}) {
            var card = new ParkingCard("B1", "", "", "", NOW, at);
            assertEquals(ParkingTimer.OFF, ParkingTimer.saved(card));
            assertEquals(card.time(), CockpitControlBarPolicy.formatParkingSecondaryHint(card, true, NOW));
        }
    }

    @Test public void delayedAlarmsOnlyApplyToTheMatchingUnchangedParkingCard() {
        long at = CARD.remindAt();
        assertFalse(ParkingReminder.isDue(CARD, at, at - 1));
        assertTrue(ParkingReminder.isDue(CARD, at, at));
        assertTrue(ParkingReminder.isDue(CARD, at, at + 60 * MIN));
        assertFalse(ParkingReminder.isDue(CARD, at, at + 60 * MIN + 1));
        assertFalse(ParkingReminder.isDue(CARD, at - MIN, at));
        assertFalse(ParkingReminder.isDue(null, at, at));
        assertFalse(ParkingReminder.isDue(new ParkingCard("B2", "", "", "", NOW, 0), at, at));
        assertFalse(ParkingReminder.isDue(new ParkingCard("B3", "", "", "", NOW, at + 15 * MIN), at, at));
    }

    @Test public void restoreKeepsOnlyFutureVehicleDeadlinesAndIgnoresUnrelatedPreferences() {
        var later = new ParkingCard("B3", "", "", "", NOW, NOW + 10 * MIN);
        var ended = new ParkingCard("B1", "", "", "", NOW - MIN, NOW);
        Map<String, ?> saved = Map.of(
                "card.car_a", CARD.encode(),
                "card.car_b", later.encode(),
                "card.old", ended.encode(),
                "card.", CARD.encode(),
                "card.invalid", "{",
                "card.wrong_type", false,
                "offer.car_a", true,
                "offer.car_b", CARD.encode());
        assertEquals(Map.of("car_a", CARD.remindAt(), "car_b", later.remindAt()),
                ParkingCard.upcoming(saved, NOW));
        assertEquals(Map.of("car_b", later.remindAt()), ParkingCard.upcoming(saved, CARD.remindAt()));
        assertTrue(ParkingCard.upcoming(saved, later.remindAt()).isEmpty());
        assertTrue(ParkingCard.upcoming(Map.of(), NOW).isEmpty());
    }
}
