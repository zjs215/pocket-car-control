package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

/** Test attribution and receipts saved on the phone, including while the app is in the background. */
final class MiHomeVoiceStatus {
    static final long TEST_WINDOW_MS = 3 * 60_000L;

    enum TestEntry {
        MANUAL("米家手动"), PHONE("手机按键"), WEARABLE("穿戴小爱");

        final String label;

        TestEntry(String label) { this.label = label; }
    }

    enum ControlStage {
        BLOCKED("已拦截", true),
        WAITING_UNLOCK("待手机解锁", false),
        AWAITING_CONFIRM("待车主确认", false),
        CONFIRM("已请求确认", false),
        DISPATCHED("已转交官方", false),
        READ_BACK("已回读车况", false),
        UNKNOWN("转交结果未知", true),
        CANCELLED("已取消", false);

        final String label;
        final boolean warning;

        ControlStage(String label, boolean warning) {
            this.label = label;
            this.warning = warning;
        }
    }

    record TestAttempt(TestEntry entry, long startedAt) {
        long timeRemaining(long now) {
            return now < startedAt ? 0 : Math.max(0, startedAt + TEST_WINDOW_MS - now);
        }
    }

    record Receipt(long time, String detail) {}

    private final SharedPreferences prefs;

    MiHomeVoiceStatus(SharedPreferences prefs) { this.prefs = prefs; }

    void startTest(BrandConfig brand, TestEntry entry, long now) {
        prefs.edit().putString(key(brand, "test.entry"), entry.name())
                .putLong(key(brand, "test.startedAt"), now).apply();
    }

    TestAttempt testAttempt(BrandConfig brand) {
        long startedAt = prefs.getLong(key(brand, "test.startedAt"), 0);
        String entry = prefs.getString(key(brand, "test.entry"), "");
        if (startedAt > 0) {
            for (TestEntry candidate : TestEntry.values()) {
                if (candidate.name().equals(entry)) return new TestAttempt(candidate, startedAt);
            }
        }
        return null;
    }

    void cancelTest(BrandConfig brand) {
        removeTest(prefs.edit(), brand).apply();
    }

    TestEntry recordTest(BrandConfig brand, long postedAt, long receivedAt) {
        TestAttempt attempt = testAttempt(brand);
        // Both voice paths generate the same Mi Home notification. Only a new TEST within
        // the window can be associated with the entry the user selected.
        TestEntry entry = attempt != null && postedAt >= attempt.startedAt() && attempt.timeRemaining(receivedAt) > 0
                ? attempt.entry() : null;
        SharedPreferences.Editor editor = prefs.edit()
                .putLong(key(brand, "lastTest.time"), receivedAt)
                .putString(key(brand, "lastTest.detail"), entry == null ? "" : entry.label);
        if (entry != null) removeTest(editor, brand);
        editor.apply();
        return entry;
    }

    Receipt lastTest(BrandConfig brand) { return receipt(brand, "lastTest"); }

    void recordControl(BrandConfig brand, long now, String detail) {
        prefs.edit().putLong(key(brand, "lastControl.time"), now)
                .putString(key(brand, "lastControl.detail"), detail).apply();
    }

    Receipt lastControl(BrandConfig brand) { return receipt(brand, "lastControl"); }

    private Receipt receipt(BrandConfig brand, String name) {
        long time = prefs.getLong(key(brand, name + ".time"), 0);
        return time == 0 ? null : new Receipt(time, prefs.getString(key(brand, name + ".detail"), ""));
    }

    private static SharedPreferences.Editor removeTest(SharedPreferences.Editor editor, BrandConfig brand) {
        return editor.remove(key(brand, "test.entry")).remove(key(brand, "test.startedAt"));
    }

    private static String key(BrandConfig brand, String name) {
        return "miHomeVoice." + brand.namespace + "." + name;
    }
}
