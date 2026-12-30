package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/** Compares the home tile with full entries in an isolated DB. Timings are opt-in, never pass criteria. */
final class LedgerSummarySmoke {
    private static final YearMonth MONTH = YearMonth.of(2026, 12);

    static String run(Context target, boolean benchmark) throws Exception {
        File database = File.createTempFile("ledger-summary-", ".db", target.getCacheDir());
        Context isolated = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) { return database; }
        };
        StringBuilder measurements = new StringBuilder();
        try (LedgerStore ledger = new LedgerStore(isolated)) {
            if (!database.getAbsolutePath().equals(ledger.getWritableDatabase().getPath())) {
                throw new AssertionError("expected an isolated ledger");
            }
            verify(ledger, MONTH);
            // Both adjacent months must count towards the lifetime total, but not December's shares.
            ledger.save(entry(1, MONTH.minusMonths(1)), false);
            ledger.save(entry(2, MONTH.plusMonths(1)), false);
            int inserted = 0;
            for (int size : benchmark ? new int[]{120, 1000, 10000} : new int[]{120}) {
                var rows = new ArrayList<LedgerEntry>();
                for (int i = inserted; i < size; i++) rows.add(entry(i, MONTH));
                if (ledger.merge(rows) != rows.size()) throw new AssertionError("fixture size");
                inserted = size;
                verify(ledger, MONTH);
                if (size == 120) {
                    // January's selected scope must compare with the same scope in December.
                    for (String scope : new String[]{null, "demo", "", "empty"}) {
                        verifyComparison(ledger, MONTH.plusMonths(1), scope);
                    }
                }
                if (benchmark) {
                    measurements.append(String.format(Locale.ROOT,
                            "rows=%d home=%.2fms month=%.2fms vehicle=%.2fms%n", size,
                            median(() -> ledger.summary(MONTH)),
                            median(() -> ledger.monthSummary(MONTH, null)),
                            median(() -> ledger.monthSummary(MONTH, "demo"))));
                }
            }
            verify(ledger, MONTH.plusMonths(1));
            verify(ledger, MONTH.plusMonths(2));
            ledger.delete(entry(2, MONTH.plusMonths(1)).id());
            verifyComparison(ledger, MONTH.plusMonths(2), "demo");
        } finally {
            SQLiteDatabase.deleteDatabase(database);
        }
        return measurements.toString();
    }

    private static LedgerEntry entry(int index, YearMonth month) {
        var categories = LedgerEntry.Category.values();
        var category = categories[index % categories.length];
        var time = month.atDay(1).atStartOfDay().plusSeconds(index * 213L);
        if (index == 119) time = month.atEndOfMonth().atTime(23, 59, 59);
        BigDecimal quantity = category.hasQuantity() && index % 4 != 0
                ? BigDecimal.valueOf(1001L + index, 3) : null;
        return new LedgerEntry(new UUID(month.getYear() * 100L + month.getMonthValue(), index), time,
                category, category == LedgerEntry.Category.WASH ? 0 : 99_999_999L - index,
                quantity, null, null, "测试", false, false, index % 3 == 0 ? "" : "demo");
    }

    private static void verify(LedgerStore ledger, YearMonth month) {
        var home = ledger.summary(month);
        var monthly = ledger.monthSummary(month, null);
        var full = LedgerAnalytics.analyzeMonth(monthly.entries(), monthly.previousMonthCents());
        if (home.cents() != full.totalCents() || home.count() != full.totalCount()
                || home.allCents() != monthly.all().cents() || home.allCount() != monthly.all().count()
                || !home.monthShares().equals(full.shares()) || !home.monthChargeKwh().equals(full.chargeKwh())) {
            throw new AssertionError("home and full summary disagree for " + month);
        }
    }

    private static void verifyComparison(LedgerStore ledger, YearMonth month, String scope) {
        var current = ledger.monthSummary(month, scope);
        var previous = ledger.monthSummary(month.minusMonths(1), scope);
        var detailed = LedgerAnalytics.analyzeMonth(previous.entries(), 0);
        if (current.previousMonthCents() != detailed.totalCents()
                || current.previousCategories().size() != detailed.shares().size()) {
            throw new AssertionError("incorrect previous month scope");
        }
        for (var category : detailed.shares()) {
            var expected = new LedgerStore.Totals(category.cents(), category.count());
            if (!expected.equals(current.previousCategories().get(category.category()))) {
                throw new AssertionError("previous category total or count does not match");
            }
        }
    }

    private static double median(Supplier<?> work) {
        work.get();
        work.get();
        long[] samples = new long[7];
        for (int i = 0; i < samples.length; i++) {
            long start = System.nanoTime();
            work.get();
            samples[i] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        return samples[samples.length / 2] / 1_000_000d;
    }
}
