package com.otrong.carcontrol.phone;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class LedgerStore extends SQLiteOpenHelper {
    private static final String TABLE = "expenses";
    private static final String[] COLUMNS = {"id", "recorded_at", "category", "cents", "quantity", "odometer",
            "discount_cents", "note", "full_tank", "low_fuel"};
    private static final String NEWEST = "recorded_at DESC, rowid DESC";
    private static final DateTimeFormatter DB_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss", Locale.ROOT);

    record Summary(
            long cents,
            int count,
            long allCents,
            int allCount,
            BigDecimal monthChargeKwh,
            List<LedgerAnalytics.CategoryShare> monthShares,
            List<LedgerEntry> recent) {}

    record Totals(long cents, int count) {}

    record MonthSummary(
            List<LedgerEntry> entries,
            Totals all,
            long previousMonthCents,
            List<LedgerAnalytics.MonthPoint> trend) {}

    LedgerStore(Context context) {
        super(context.getApplicationContext(), "vehicle-ledger.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE expenses (id TEXT NOT NULL PRIMARY KEY, recorded_at TEXT NOT NULL, "
                + "category TEXT NOT NULL, cents INTEGER NOT NULL, quantity TEXT, odometer TEXT, "
                + "discount_cents INTEGER, note TEXT NOT NULL, full_tank INTEGER NOT NULL, low_fuel INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX expenses_recorded_at ON expenses(recorded_at)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Unsupported ledger database upgrade: " + oldVersion + " to " + newVersion);
    }

    Summary summary(YearMonth month) {
        SQLiteDatabase db = getReadableDatabase();
        List<LedgerEntry> monthEntries = query(db, "recorded_at >= ? AND recorded_at <= ?", monthBounds(month), null);
        LedgerAnalytics.MonthlyTelemetry telemetry = LedgerAnalytics.analyzeMonth(monthEntries, 0L);
        Totals all = totals(db);
        return new Summary(
                telemetry.totalCents(),
                telemetry.totalCount(),
                all.cents(),
                all.count(),
                telemetry.chargeKwh(),
                telemetry.shares(),
                query(db, null, null, "3"));
    }

    MonthSummary monthSummary(YearMonth month) {
        SQLiteDatabase db = getReadableDatabase();
        List<LedgerEntry> entries = query(db, "recorded_at >= ? AND recorded_at <= ?", monthBounds(month), null);
        Totals all = totals(db);

        YearMonth startMonth = month.minusMonths(5);
        String startBound = DB_TIME.format(startMonth.atDay(1).atStartOfDay());
        String endBound = DB_TIME.format(month.atEndOfMonth().atTime(23, 59, 59));
        Map<YearMonth, Totals> buckets = new HashMap<>();
        try (Cursor cursor = db.rawQuery(
                "SELECT substr(recorded_at, 1, 7), COALESCE(SUM(cents), 0), COUNT(*) "
                        + "FROM expenses WHERE recorded_at >= ? AND recorded_at <= ? GROUP BY 1",
                new String[]{startBound, endBound})) {
            while (cursor.moveToNext()) {
                YearMonth ym = YearMonth.parse(cursor.getString(0));
                buckets.put(ym, new Totals(cursor.getLong(1), cursor.getInt(2)));
            }
        }
        List<LedgerAnalytics.MonthPoint> trend = new ArrayList<>(6);
        for (int i = 5; i >= 0; i--) {
            YearMonth ym = month.minusMonths(i);
            Totals t = buckets.get(ym);
            trend.add(new LedgerAnalytics.MonthPoint(ym, t == null ? 0L : t.cents(), t == null ? 0 : t.count()));
        }
        Totals prev = buckets.get(month.minusMonths(1));
        long prevCents = prev == null ? 0L : prev.cents();
        return new MonthSummary(entries, all, prevCents, trend);
    }

    private static Totals totals(SQLiteDatabase db) {
        try (Cursor cursor = db.query(TABLE, new String[]{"COALESCE(SUM(cents), 0)", "COUNT(*)"},
                null, null, null, null, null)) {
            cursor.moveToFirst();
            return new Totals(cursor.getLong(0), cursor.getInt(1));
        }
    }

    List<YearMonth> months() {
        List<YearMonth> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT substr(recorded_at, 1, 7) AS month FROM expenses ORDER BY month DESC", null)) {
            while (cursor.moveToNext()) result.add(YearMonth.parse(cursor.getString(0)));
        }
        return result;
    }

    List<LedgerEntry> month(YearMonth month) {
        return query(getReadableDatabase(), "recorded_at >= ? AND recorded_at <= ?", monthBounds(month), null);
    }

    List<LedgerEntry> all() { return query(getReadableDatabase(), null, null, null); }

    private static String[] monthBounds(YearMonth month) {
        return new String[]{DB_TIME.format(month.atDay(1).atStartOfDay()), DB_TIME.format(month.atEndOfMonth().atTime(23, 59, 59))};
    }

    private static List<LedgerEntry> query(SQLiteDatabase db, String where, String[] args, String limit) {
        List<LedgerEntry> entries = new ArrayList<>();
        try (Cursor cursor = db.query(TABLE, COLUMNS, where, args, null, null, NEWEST, limit)) {
            while (cursor.moveToNext()) {
                entries.add(new LedgerEntry(UUID.fromString(cursor.getString(0)),
                        LocalDateTime.parse(cursor.getString(1), DB_TIME), LedgerEntry.Category.valueOf(cursor.getString(2)),
                        cursor.getLong(3), cursor.isNull(4) ? null : new BigDecimal(cursor.getString(4)),
                        cursor.isNull(5) ? null : new BigDecimal(cursor.getString(5)), cursor.isNull(6) ? null : cursor.getLong(6),
                        cursor.getString(7), cursor.getInt(8) != 0, cursor.getInt(9) != 0));
            }
        }
        return entries;
    }

    Set<UUID> ids() {
        Set<UUID> result = new HashSet<>();
        try (Cursor cursor = getReadableDatabase().query(TABLE, new String[]{"id"}, null, null, null, null, null)) {
            while (cursor.moveToNext()) result.add(UUID.fromString(cursor.getString(0)));
        }
        return result;
    }

    void save(LedgerEntry entry, boolean edit) {
        SQLiteDatabase db = getWritableDatabase();
        if (!edit) db.insertOrThrow(TABLE, null, values(entry));
        else if (db.update(TABLE, values(entry), "id = ?", new String[]{entry.id().toString()}) != 1) {
            throw new IllegalStateException("此笔账目已被删除");
        }
    }

    boolean delete(UUID id) {
        return getWritableDatabase().delete(TABLE, "id = ?", new String[]{id.toString()}) != 0;
    }

    int merge(List<LedgerEntry> entries) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int inserted = 0;
            for (LedgerEntry entry : entries) {
                try (Cursor cursor = db.query(TABLE, new String[]{"id"}, "id = ?", new String[]{entry.id().toString()}, null, null, null)) {
                    if (cursor.moveToFirst()) continue;
                }
                db.insertOrThrow(TABLE, null, values(entry));
                inserted++;
            }
            db.setTransactionSuccessful();
            return inserted;
        } finally {
            db.endTransaction();
        }
    }

    private static ContentValues values(LedgerEntry entry) {
        ContentValues values = new ContentValues(COLUMNS.length);
        values.put("id", entry.id().toString());
        values.put("recorded_at", DB_TIME.format(entry.when()));
        values.put("category", entry.category().name());
        values.put("cents", entry.cents());
        values.put("quantity", entry.quantity() == null ? null : LedgerEntry.decimal(entry.quantity()));
        values.put("odometer", entry.odometer() == null ? null : LedgerEntry.decimal(entry.odometer()));
        values.put("discount_cents", entry.discountCents());
        values.put("note", entry.note());
        values.put("full_tank", entry.fullTank());
        values.put("low_fuel", entry.lowFuel());
        return values;
    }
}
