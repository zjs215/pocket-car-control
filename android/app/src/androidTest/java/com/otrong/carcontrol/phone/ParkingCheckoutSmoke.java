package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** Uses a disposable SQLite database and parking preferences. Never write into the driver's ledger. */
final class ParkingCheckoutSmoke {
    static void run(Context target) throws Exception {
        File database = File.createTempFile("parking-checkout-", ".db", target.getCacheDir());
        String storeName = "parking-checkout-" + UUID.randomUUID();
        Context isolated = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) { return database; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences(storeName, mode);
            }
        };
        try {
            String owner = "test_car";
            LocalDateTime when = LocalDateTime.of(2026, 12, 29, 17, 30);
            ParkingCard card = new ParkingCard("B1", "C", "056", "测试", 500, 1500);
            LedgerEntry fee = ParkingCheckout.expense(owner, card, "12.30", when);
            check(ParkingCheckout.record(isolated, card, fee), ParkingCheckout.Result.CHANGED);
            ParkingCard.prefs(isolated).edit().putString("card." + owner, card.encode()).apply();
            check(ParkingCheckout.record(isolated, card, fee), ParkingCheckout.Result.SAVED);
            LedgerEntry retry = ParkingCheckout.expense(owner, card, "8", when.plusDays(3));
            check(ParkingCheckout.record(isolated, card, retry), ParkingCheckout.Result.DUPLICATE);
            try (LedgerStore ledger = new LedgerStore(isolated)) {
                if (!ledger.monthSummary(YearMonth.from(when), owner).entries().equals(List.of(fee))
                        || !ledger.monthSummary(YearMonth.from(when), "").entries().isEmpty()) {
                    throw new AssertionError("expense was duplicated, changed or misattributed");
                }
            }
            // Model a write failure without changing permissions or filling device storage.
            Context unavailable = new ContextWrapper(isolated) {
                @Override public Context getApplicationContext() { return this; }
                @Override public File getDatabasePath(String name) {
                    throw new IllegalStateException("test database unavailable");
                }
            };
            check(ParkingCheckout.record(unavailable, card, fee), ParkingCheckout.Result.FAILED);
            if (!card.equals(ParkingCard.read(isolated, owner))) throw new AssertionError("lost parking card");
        } finally {
            SQLiteDatabase.deleteDatabase(database);
            target.deleteSharedPreferences(storeName);
        }
    }

    private static void check(ParkingCheckout.Result actual, ParkingCheckout.Result expected) {
        if (actual != expected) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
