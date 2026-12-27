package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite for the top-right Notification Reminder entry:
 * verifies icon-only bell + unread count badge presentation (strictly without "保活" text),
 * per-item ignore, brand-scoped official app battery ignore, ignore-all hiding at 0dp,
 * and individual/full restoration via Settings.
 */
public final class HeaderKeepAliveNotificationEntryTest {

    @Test
    public void notificationReminderOmitsKeepAliveTextAndPreservesIssueCountSemantics() {
        TopHeaderAndCarAudioPolicy.HealthSummary healthy =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, false, "吉利银河", false, false, false);
        assertFalse(healthy.visible());
        assertEquals(0, healthy.issueCount());
        assertEquals("", healthy.notificationTitle());
        assertEquals("", healthy.notificationBadgeText());
        assertEquals("", healthy.notificationAccessibilityLabel());
        assertEquals("当前后台运行与权限状态正常", healthy.formatSettingsReminderSubtitle(0));

        TopHeaderAndCarAudioPolicy.HealthSummary oneIssue =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, true, "吉利银河", false, false, false);
        assertTrue(oneIssue.visible());
        assertEquals(1, oneIssue.issueCount());
        assertEquals("", oneIssue.notificationTitle());
        assertEquals("1", oneIssue.notificationBadgeText());
        assertFalse(oneIssue.notificationAccessibilityLabel().contains("保活"));
        assertTrue(oneIssue.notificationAccessibilityLabel().contains("1 项待处理"));

        TopHeaderAndCarAudioPolicy.HealthSummary twoIssues =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", false, false, false);
        assertTrue(twoIssues.visible());
        assertEquals(2, twoIssues.issueCount());
        assertEquals("", twoIssues.notificationTitle());
        assertEquals("2", twoIssues.notificationBadgeText());
        assertFalse(twoIssues.notificationAccessibilityLabel().contains("保活"));
        assertTrue(twoIssues.notificationAccessibilityLabel().contains("2 项待处理"));

        TopHeaderAndCarAudioPolicy.HealthSummary fourIssues =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "领克", true, true, true);
        assertTrue(fourIssues.visible());
        assertEquals(4, fourIssues.issueCount());
        assertEquals("", fourIssues.notificationTitle());
        assertEquals("4", fourIssues.notificationBadgeText());
    }

    @Test
    public void perItemIgnoreBrandScopedIgnoreAndIgnoreAllHideTopBarAndSupportFullRestore() {
        SharedPreferences prefs = createMemoryPrefs();

        // Start with 2 active issues for Geely Galaxy (host battery + official app battery)
        TopHeaderAndCarAudioPolicy.HealthSummary initial =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", "galaxy", false, false, false,
                        TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs));
        assertTrue(initial.visible());
        assertEquals(2, initial.issueCount());
        assertEquals(0, initial.ignoredCount());
        assertEquals("2", initial.notificationBadgeText());

        // 1. Ignore only Geely Galaxy official app battery alert -> badge decrements from 2 to 1
        String officialGalaxyKey = initial.issues().get(1).ignoreKey();
        assertEquals("OFFICIAL_APP_BATTERY_RESTRICTED:galaxy", officialGalaxyKey);
        TopHeaderAndCarAudioPolicy.setReminderIgnored(prefs, officialGalaxyKey, true);

        TopHeaderAndCarAudioPolicy.HealthSummary afterOneIgnored =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", "galaxy", false, false, false,
                        TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs));
        assertTrue(afterOneIgnored.visible());
        assertEquals(1, afterOneIgnored.issueCount());
        assertEquals(1, afterOneIgnored.ignoredCount());
        assertEquals("1", afterOneIgnored.notificationBadgeText());
        assertEquals(TopHeaderAndCarAudioPolicy.HealthIssueKind.HOST_BATTERY_RESTRICTED,
                afterOneIgnored.issues().get(0).kind());
        assertEquals(TopHeaderAndCarAudioPolicy.HealthIssueKind.OFFICIAL_APP_BATTERY_RESTRICTED,
                afterOneIgnored.ignoredIssues().get(0).kind());
        assertTrue(afterOneIgnored.formatSettingsReminderSubtitle(1).contains("1 项待处理 · 已忽略 1 项"));

        // 2. Switching to a different brand (e.g. Zeekr) still alerts for Zeekr's unconfigured official app
        TopHeaderAndCarAudioPolicy.HealthSummary zeekrSummary =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, true, "极氪", "zeekr", false, false, false,
                        TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs));
        assertTrue(zeekrSummary.visible());
        assertEquals(1, zeekrSummary.issueCount());

        // 3. Ignore All remaining active reminders on Galaxy -> top bar hides completely (visible == false)
        TopHeaderAndCarAudioPolicy.ignoreAllReminders(prefs, afterOneIgnored.issues());
        Set<String> savedAfterIgnoreAll = TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs);
        assertEquals(2, savedAfterIgnoreAll.size());

        TopHeaderAndCarAudioPolicy.HealthSummary allIgnored =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", "galaxy", false, false, false,
                        savedAfterIgnoreAll);
        assertFalse(allIgnored.visible());
        assertEquals(0, allIgnored.issueCount());
        assertEquals(2, allIgnored.ignoredCount());
        assertEquals("", allIgnored.notificationBadgeText());
        assertEquals("已忽略 2 项提醒 · 点击查看或恢复",
                allIgnored.formatSettingsReminderSubtitle(savedAfterIgnoreAll.size()));

        // 4. Restore single item -> badge returns to 1
        TopHeaderAndCarAudioPolicy.setReminderIgnored(prefs, "HOST_BATTERY_RESTRICTED", false);
        TopHeaderAndCarAudioPolicy.HealthSummary afterSingleRestore =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", "galaxy", false, false, false,
                        TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs));
        assertTrue(afterSingleRestore.visible());
        assertEquals(1, afterSingleRestore.issueCount());
        assertEquals(1, afterSingleRestore.ignoredCount());

        // 5. Clear all ignored rules -> full 2 reminders restored and preference key cleaned up
        TopHeaderAndCarAudioPolicy.clearAllIgnoredReminders(prefs);
        assertTrue(TopHeaderAndCarAudioPolicy.loadIgnoredReminderKeys(prefs).isEmpty());
        assertFalse(prefs.contains(TopHeaderAndCarAudioPolicy.IGNORED_HEALTH_REMINDERS_KEY));
    }

    @Test
    public void headerNotificationEntryRemovesKeepAliveTextAndWiresIgnoreControlsInSheetAndSettings()
            throws Exception {
        assertEquals(40, TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_HEIGHT_DP);
        assertEquals(20, TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_RADIUS_DP);
        assertEquals(0xFFE5484D, TopHeaderAndCarAudioPolicy.notificationBadgeFillColor(true));
        assertEquals(0xFFF05D5E, TopHeaderAndCarAudioPolicy.notificationBadgeFillColor(false));
        assertEquals(0xFFFFFFFF, TopHeaderAndCarAudioPolicy.notificationBadgeTextColor());

        Path mainPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java",
                "src/main/java/com/otrong/carcontrol/phone/MainActivity.java");
        String mainSrc = new String(Files.readAllBytes(mainPath), StandardCharsets.UTF_8);

        assertTrue(mainSrc.contains("R.drawable.ic_header_bell"));
        assertTrue(mainSrc.contains("headerKeepAliveCapsule.setOnClickListener(v -> showKeepAliveHealthSheet());"));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_HEIGHT_DP"));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.HEADER_NOTIFICATION_RADIUS_DP"));
        assertFalse("Top-bar notification entry must not render headerKeepAliveTitleText or '保活' label",
                mainSrc.contains("headerKeepAliveTitleText"));
        assertFalse("Top-bar notification entry must not construct text(\"保活\"...)",
                mainSrc.contains("text(\"保活\""));
        assertFalse("Muddy amber translucent capsule fill 0x24D97706 must remain removed",
                mainSrc.contains("0x24D97706"));
        assertTrue(mainSrc.contains("setTitle(\"后台运行与权限提醒\")"));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.setReminderIgnored("));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.ignoreAllReminders("));
        assertTrue(mainSrc.contains("TopHeaderAndCarAudioPolicy.clearAllIgnoredReminders("));
        assertTrue(mainSrc.contains("setNeutralButton(\"全部忽略\""));

        Path settingsPath = resolveProjectFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/SettingsPageController.java",
                "src/main/java/com/otrong/carcontrol/phone/SettingsPageController.java");
        String settingsSrc = new String(Files.readAllBytes(settingsPath), StandardCharsets.UTF_8);
        assertTrue(settingsSrc.contains("后台运行提醒"));
        assertTrue(settingsSrc.contains("host::openKeepAliveReminderManager"));

        Path bellDrawable = resolveProjectFile(
                "android/app/src/main/res/drawable/ic_header_bell.xml",
                "src/main/res/drawable/ic_header_bell.xml");
        assertTrue(Files.isRegularFile(bellDrawable));
    }

    private static Path resolveProjectFile(String fromRepoRoot, String fromModuleDir) {
        Path p1 = Paths.get(fromModuleDir);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", fromModuleDir);
        if (Files.isRegularFile(p2)) return p2;
        return Paths.get("..", fromRepoRoot);
    }

    private static SharedPreferences createMemoryPrefs() {
        final Map<String, Object> data = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    private final Map<String, Object> staged = new HashMap<String, Object>();
                    private boolean clearAll = false;
                    private final Object sentinelRemove = new Object();

                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if (name.startsWith("put") && args != null && args.length == 2) {
                            staged.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name) && args != null && args.length == 1) {
                            staged.put((String) args[0], sentinelRemove);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            clearAll = true;
                            return proxy;
                        }
                        if ("apply".equals(name) || "commit".equals(name)) {
                            if (clearAll) {
                                data.clear();
                                clearAll = false;
                            }
                            for (Map.Entry<String, Object> e : staged.entrySet()) {
                                if (e.getValue() == sentinelRemove || e.getValue() == null) {
                                    data.remove(e.getKey());
                                } else {
                                    data.put(e.getKey(), e.getValue());
                                }
                            }
                            staged.clear();
                            return Boolean.TRUE;
                        }
                        return proxy;
                    }
                });

        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) return editor;
                        if ("getAll".equals(name)) return new HashMap<String, Object>(data);
                        if ("contains".equals(name)) return Boolean.valueOf(data.containsKey(args[0]));
                        if ("getString".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof String ? v : args[1];
                        }
                        if ("getBoolean".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Boolean ? v : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Integer ? v : args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object v = data.get(args[0]);
                            return v instanceof Long ? v : args[1];
                        }
                        return null;
                    }
                });
    }
}
