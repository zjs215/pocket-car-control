package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression suite for the top-right Keep-Alive Notification Reminder entry (Hub #625/#626):
 * verifies unified 40dp white/frosted top-bar geometry, bell icon + unread count badge presentation,
 * unchanged issue-count semantics (0 hidden, 1..5 exact pending count), and preserved click target
 * {@code showKeepAliveHealthSheet()}.
 */
public final class HeaderKeepAliveNotificationEntryTest {

    @Test
    public void notificationReminderPreservesExactIssueCountSemanticsAndHidesWhenHealthy() {
        TopHeaderAndCarAudioPolicy.HealthSummary healthy =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, false, "吉利银河", false, false, false);
        assertFalse(healthy.visible());
        assertEquals(0, healthy.issueCount());
        assertEquals("", healthy.notificationTitle());
        assertEquals("", healthy.notificationBadgeText());
        assertEquals("", healthy.notificationAccessibilityLabel());

        TopHeaderAndCarAudioPolicy.HealthSummary oneIssue =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, true, true, "吉利银河", false, false, false);
        assertTrue(oneIssue.visible());
        assertEquals(1, oneIssue.issueCount());
        assertEquals("保活", oneIssue.notificationTitle());
        assertEquals("1", oneIssue.notificationBadgeText());
        assertTrue(oneIssue.notificationAccessibilityLabel().contains("1 项待优化"));

        TopHeaderAndCarAudioPolicy.HealthSummary twoIssues =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "吉利银河", false, false, false);
        assertTrue(twoIssues.visible());
        assertEquals(2, twoIssues.issueCount());
        assertEquals("保活", twoIssues.notificationTitle());
        assertEquals("2", twoIssues.notificationBadgeText());
        assertTrue(twoIssues.notificationAccessibilityLabel().contains("2 项待优化"));

        TopHeaderAndCarAudioPolicy.HealthSummary fourIssues =
                TopHeaderAndCarAudioPolicy.evaluateKeepAliveHealth(
                        true, false, true, "领克", true, true, true);
        assertTrue(fourIssues.visible());
        assertEquals(4, fourIssues.issueCount());
        assertEquals("4", fourIssues.notificationBadgeText());
    }

    @Test
    public void headerNotificationEntryMatchesTopBar40DpWhiteSurfaceAndRemovesMuddyAmberBackground() throws Exception {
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
        assertFalse("Muddy amber translucent capsule fill 0x24D97706 must be removed",
                mainSrc.contains("0x24D97706"));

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
}
