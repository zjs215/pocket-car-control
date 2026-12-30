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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class LedgerStore extends SQLiteOpenHelper {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    static void execute(Runnable work) {
        WORK.execute(work);
    }

    private static final String TABLE = "expenses";
    private static final String[] COLUMNS = {"id", "recorded_at", "category", "cents", "quantity", "odometer",
            "discount_cents", "note", "full_tank", "low_fuel", "vehicle_id"};
    private static final String NEWEST = "recorded_at DESC, rowid DESC";
    private static final DateTimeFormatter DB_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss", Locale.ROOT);

    record Summary(
            long cents,
            int count,
            long allCents,
            int allCount,
            BigDecimal monthChargeKwh,
            List<LedgerAnalytics.CategoryShare> monthShares) {}

    record Totals(long cents, int count) {}

    record MonthSummary(
            List<LedgerEntry> entries,
            Totals all,
            long previousMonthCents,
            Map<LedgerEntry.Category, Totals> previousCategories,
            List<LedgerAnalytics.MonthPoint> trend) {}

    LedgerStore(Context context) {
        super(context.getApplicationContext(), "vehicle-ledger.db", null, 2);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE expenses (id TEXT NOT NULL PRIMARY KEY, recorded_at TEXT NOT NULL, "
                + "category TEXT NOT NULL, cents INTEGER NOT NULL, quantity TEXT, odometer TEXT, "
                + "discount_cents INTEGER, note TEXT NOT NULL, full_tank INTEGER NOT NULL, low_fuel INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX expenses_recorded_at ON expenses(recorded_at)");
        addVehicleColumn(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) addVehicleColumn(db);
        else throw new IllegalStateException("Unsupported ledger database upgrade: " + oldVersion + " to " + newVersion);
    }

    private static void addVehicleColumn(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE expenses ADD COLUMN vehicle_id TEXT");
        db.execSQL("CREATE INDEX expenses_vehicle_time ON expenses(vehicle_id, recorded_at)");
    }

    // null selects the family, empty selects unassigned expenses. IDs are bound, never interpolated.
    record Scope(String vehicle) {
        String where(String base) {
            if (vehicle == null) return base;
            String clause = vehicle.isEmpty() ? "vehicle_id IS NULL" : "vehicle_id = ?";
            return base == null ? clause : base + " AND " + clause;
        }

        String[] args(String... base) {
            if (vehicle == null || vehicle.isEmpty()) return base;
            String[] all = java.util.Arrays.copyOf(base, base.length + 1);
            all[base.length] = vehicle;
            return all;
        }
    }

    Summary summary(YearMonth month) {
        SQLiteDatabase db = getReadableDatabase();
        String range = "recorded_at >= ? AND recorded_at <= ?";
        String[] bounds = monthBounds(month);
        var cents = new EnumMap<LedgerEntry.Category, Long>(LedgerEntry.Category.class);
        var counts = new EnumMap<LedgerEntry.Category, Integer>(LedgerEntry.Category.class);
        long total = 0L;
        int count = 0;
        // The home tile needs category totals, not the timeline's notes, dates and individual records.
        try (Cursor rows = db.query(TABLE, new String[]{"category", "SUM(cents)", "COUNT(*)"},
                range, bounds, "category", null, null)) {
            while (rows.moveToNext()) {
                var category = LedgerEntry.Category.valueOf(rows.getString(0));
                long amount = rows.getLong(1);
                int n = rows.getInt(2);
                cents.put(category, amount);
                counts.put(category, n);
                total += amount;
                count += n;
            }
        }
        // quantity is decimal text. SQLite SUM would convert it to floating point.
        BigDecimal charge = BigDecimal.ZERO;
        if (counts.containsKey(LedgerEntry.Category.CHARGE)) {
            try (Cursor rows = db.query(TABLE, new String[]{"quantity"},
                    range + " AND category = ? AND quantity IS NOT NULL",
                    new String[]{bounds[0], bounds[1], LedgerEntry.Category.CHARGE.name()}, null, null, null)) {
                while (rows.moveToNext()) charge = charge.add(new BigDecimal(rows.getString(0)));
            }
        }
        Totals all = totals(db, new Scope(null));
        return new Summary(total, count, all.cents(), all.count(), charge.stripTrailingZeros(),
                LedgerAnalytics.computeCategoryShares(cents, counts));
    }

    MonthSummary monthSummary(YearMonth month, String vehicle) {
        Scope scope = new Scope(vehicle);
        SQLiteDatabase db = getReadableDatabase();
        List<LedgerEntry> entries = query(db, scope.where("recorded_at >= ? AND recorded_at <= ?"),
                scope.args(monthBounds(month)));
        Totals all = totals(db, scope);

        YearMonth startMonth = month.minusMonths(5);
        String startBound = DB_TIME.format(startMonth.atDay(1).atStartOfDay());
        String endBound = DB_TIME.format(month.atEndOfMonth().atTime(23, 59, 59));
        Map<YearMonth, Totals> buckets = new HashMap<>();
        YearMonth previous = month.minusMonths(1);
        var previousCategories = new EnumMap<LedgerEntry.Category, Totals>(LedgerEntry.Category.class);
        // Reuse the trend query. Changing category on the screen needs no further SQLite reads.
        try (Cursor cursor = db.rawQuery(
                "SELECT substr(recorded_at, 1, 7), COALESCE(SUM(cents), 0), COUNT(*), category "
                        + "FROM expenses WHERE " + scope.where("recorded_at >= ? AND recorded_at <= ?") + " GROUP BY 1, category",
                scope.args(startBound, endBound))) {
            while (cursor.moveToNext()) {
                YearMonth ym = YearMonth.parse(cursor.getString(0));
                Totals subtotal = new Totals(cursor.getLong(1), cursor.getInt(2));
                buckets.merge(ym, subtotal, (a, b) -> new Totals(a.cents() + b.cents(), a.count() + b.count()));
                if (ym.equals(previous)) {
                    previousCategories.put(LedgerEntry.Category.valueOf(cursor.getString(3)), subtotal);
                }
            }
        }
        List<LedgerAnalytics.MonthPoint> trend = new ArrayList<>(6);
        for (int i = 5; i >= 0; i--) {
            YearMonth ym = month.minusMonths(i);
            Totals t = buckets.get(ym);
            trend.add(new LedgerAnalytics.MonthPoint(ym, t == null ? 0L : t.cents(), t == null ? 0 : t.count()));
        }
        Totals prev = buckets.get(previous);
        long prevCents = prev == null ? 0L : prev.cents();
        return new MonthSummary(entries, all, prevCents, previousCategories, trend);
    }

    private static Totals totals(SQLiteDatabase db, Scope scope) {
        try (Cursor cursor = db.query(TABLE, new String[]{"COALESCE(SUM(cents), 0)", "COUNT(*)"},
                scope.where(null), scope.args(), null, null, null)) {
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
        return query(getReadableDatabase(), "recorded_at >= ? AND recorded_at <= ?", monthBounds(month));
    }

    List<LedgerEntry> all() { return query(getReadableDatabase(), null, null); }

    private static String[] monthBounds(YearMonth month) {
        return new String[]{DB_TIME.format(month.atDay(1).atStartOfDay()), DB_TIME.format(month.atEndOfMonth().atTime(23, 59, 59))};
    }

    private static List<LedgerEntry> query(SQLiteDatabase db, String where, String[] args) {
        List<LedgerEntry> entries = new ArrayList<>();
        try (Cursor cursor = db.query(TABLE, COLUMNS, where, args, null, null, NEWEST)) {
            while (cursor.moveToNext()) {
                entries.add(new LedgerEntry(UUID.fromString(cursor.getString(0)),
                        LocalDateTime.parse(cursor.getString(1), DB_TIME), LedgerEntry.Category.valueOf(cursor.getString(2)),
                        cursor.getLong(3), cursor.isNull(4) ? null : new BigDecimal(cursor.getString(4)),
                        cursor.isNull(5) ? null : new BigDecimal(cursor.getString(5)), cursor.isNull(6) ? null : cursor.getLong(6),
                        cursor.getString(7), cursor.getInt(8) != 0, cursor.getInt(9) != 0, cursor.getString(10)));
            }
        }
        return entries;
    }

    void assignUnassigned(List<LedgerEntry> snapshot, String vehicle) {
        if (vehicle == null || vehicle.isBlank()) throw new IllegalArgumentException("请选择座驾");
        SQLiteDatabase db = getWritableDatabase();
        ContentValues patch = new ContentValues();
        patch.put("vehicle_id", vehicle);
        db.beginTransaction();
        try {
            for (var row : snapshot) {
                if (!row.vehicleId().isEmpty() || db.update(TABLE, patch, "id = ? AND vehicle_id IS NULL",
                        new String[]{row.id().toString()}) != 1) {
                    throw new IllegalStateException("账目已变更，请刷新后重试");
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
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
        values.put("vehicle_id", entry.vehicleId().isEmpty() ? null : entry.vehicleId());
        return values;
    }
}
