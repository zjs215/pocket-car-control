package com.otrong.carcontrol.phone;

import static org.junit.Assert.*;

import java.time.LocalDateTime;

import org.junit.Test;

public class ParkingCheckoutTest {
    private final ParkingCard card = new ParkingCard("B2", "C", "058", "3 号梯", 1000L, 2500L);
    private final LocalDateTime paidAt = LocalDateTime.of(2026, 12, 29, 17, 30);

    @Test public void onlyAnExplicitAmountCreatesAnExpenseForTheOriginalVehicle() {
        assertNull(ParkingCheckout.expense("car_a", card, "  ", paidAt));
        LedgerEntry paid = ParkingCheckout.expense("car_a", card, "12.30", paidAt);
        assertEquals(LedgerEntry.Category.PARKING, paid.category());
        assertEquals("car_a", paid.vehicleId());
        assertEquals(1230L, paid.cents());
        assertEquals(paidAt, paid.when());
        assertEquals("", paid.note());
        assertNull(paid.odometer());
        assertNull(paid.quantity());
        assertEquals(0, ParkingCheckout.expense("car_a", card, "0", paidAt).cents());
    }

    @Test public void retryKeepsTheSameIdAcrossCorrectionsButNewVisitsAndOtherCarsDoNot() {
        LedgerEntry paid = ParkingCheckout.expense("car_a", card, "2", paidAt);
        ParkingCard edited = new ParkingCard("B1", "D", "023", "", 1000L, 8000L);
        ParkingCard next = new ParkingCard("B2", "C", "058", "3 号梯", 2000L, 0L);
        assertEquals(paid.id(), ParkingCheckout.expense("car_a", edited, "3.5", paidAt.plusMinutes(4)).id());
        assertNotEquals(paid.id(), ParkingCheckout.expense("car_b", card, "2", paidAt).id());
        assertNotEquals(paid.id(), ParkingCheckout.expense("car_a", next, "2", paidAt).id());
    }

    @Test public void rejectsInvalidAmountsAndMissingOwnerBeforeClearingTheCard() {
        for (String amount : new String[]{"-3", "12.345", "1e3", ".", "1000000.00"}) {
            assertThrows(IllegalArgumentException.class, () -> ParkingCheckout.expense("car_a", card, amount, paidAt));
        }
        assertThrows(IllegalArgumentException.class, () -> ParkingCheckout.expense("", card, "3", paidAt));
    }
}
