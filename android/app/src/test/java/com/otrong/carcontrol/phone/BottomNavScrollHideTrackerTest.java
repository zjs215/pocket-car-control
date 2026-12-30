package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.handheld.BottomNavScrollHideTracker;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit and static source-guard tests for bottom navigation bar hide-on-downward-scroll
 * and reveal-on-upward-scroll behavior ({@link BottomNavScrollHideTracker},
 * {@link MiuixNavigationBar}, and {@link MainActivity}).
 */
public final class BottomNavScrollHideTrackerTest {

    @Test
    public void downwardScrollHidesAfterTopZoneAndHysteresisWhileUpwardScrollRestores() {
        // 3.0x density: topPin=72px (24dp), hideDelta=84px (28dp), showDelta=48px (16dp), minRange=168px (56dp)
        BottomNavScrollHideTracker tracker = BottomNavScrollHideTracker.forDensity(3.0f);
        int maxRange = 1200;

        // Staying inside top 24dp pin zone keeps bar visible
        assertFalse(tracker.onScroll(30, maxRange, false));
        assertFalse(tracker.onScroll(72, maxRange, false));

        // Leaving top pin zone with sub-threshold downward travel (< 84px) still stays visible
        assertFalse(tracker.onScroll(120, maxRange, false)); // +48px
        assertFalse(tracker.onScroll(150, maxRange, false)); // +78px

        // Crossing 84px cumulative downward travel hides the bar
        assertTrue(tracker.onScroll(160, maxRange, false));  // +88px -> hidden
        assertTrue(tracker.isHidden());

        // Tiny upward finger micro-jitter (< 48px) must not cause bar chatter
        assertTrue(tracker.onScroll(142, maxRange, false));  // -18px
        assertTrue(tracker.onScroll(125, maxRange, false));  // -35px

        // Reversing downward resets upward accumulator without showing
        assertTrue(tracker.onScroll(145, maxRange, false));  // +20px

        // Deliberate upward scroll (>= 48px) restores the bar immediately
        assertTrue(tracker.onScroll(115, maxRange, false));  // -30px
        assertFalse(tracker.onScroll(95, maxRange, false));  // -50px -> restored
        assertFalse(tracker.isHidden());
    }

    @Test
    public void returningIntoTopPinZoneAlwaysForcesBarVisibleEvenWithSmallStep() {
        int maxRange = 1000;
        BottomNavScrollHideTracker nearTopTracker = BottomNavScrollHideTracker.forDensity(3.0f);

        assertFalse(nearTopTracker.onScroll(72, maxRange, false));
        assertTrue(nearTopTracker.onScroll(156, maxRange, false)); // +84px -> hidden

        // Step up by 40px (< 48px showThreshold) to 116 -> still hidden, nudge +2px to reset upward accumulator,
        // then step -44px (< 48px) to 74 -> still hidden, then -2px into topPin (<= 72) -> forced visible
        assertTrue(nearTopTracker.onScroll(116, maxRange, false));
        assertTrue(nearTopTracker.onScroll(118, maxRange, false));
        assertTrue(nearTopTracker.onScroll(74, maxRange, false));
        assertFalse(nearTopTracker.onScroll(72, maxRange, false));
        assertFalse(nearTopTracker.isHidden());
    }

    @Test
    public void elasticOverscrollAtBottomAndTopNeverFalselyRestoresOrHidesBar() {
        BottomNavScrollHideTracker tracker = BottomNavScrollHideTracker.forDensity(3.0f);
        int maxRange = 800;

        // Scroll to bottom -> hidden
        assertTrue(tracker.onScroll(400, maxRange, false));
        assertTrue(tracker.onScroll(800, maxRange, false));

        // Elastic overscroll past maxRange (800 -> 890) and spring-back (890 -> 800) must clamp to 800 (dy=0)
        assertTrue(tracker.onScroll(890, maxRange, false));
        assertTrue("Bottom overscroll spring-back must not falsely pop bottom bar back up",
                tracker.onScroll(800, maxRange, false));

        // Real upward scroll from 800 -> 748 (-52px >= 48px) restores cleanly
        assertFalse(tracker.onScroll(748, maxRange, false));

        // Negative top overscroll clamps to 0 and keeps bar visible
        assertFalse(tracker.onScroll(-65, maxRange, false));
    }

    @Test
    public void shortUnscrollableOrCollapsedPagesStayVisibleAndPreventDeadlock() {
        BottomNavScrollHideTracker tracker = BottomNavScrollHideTracker.forDensity(3.0f);

        // Short page (maxRange = 90px < 168px) never hides even if scrollY fluctuates
        assertFalse(tracker.onScroll(90, 90, false));
        assertFalse(tracker.onScroll(0, 0, false));

        // Long page hides, then content collapses so maxRange shrinks below 56dp -> auto-restores
        assertTrue(tracker.onScroll(320, 900, false));
        assertFalse("Collapsing page height below minScrollableRange must auto-reveal bar",
                tracker.onScroll(80, 100, false));
    }

    @Test
    public void tabSwitchRevealReanchorAndSuppressionPreventCrossTabFalseHide() {
        BottomNavScrollHideTracker tracker = BottomNavScrollHideTracker.forDensity(3.0f);
        int maxRange = 1400;

        // Tab A scrolled down -> bar hidden
        assertTrue(tracker.onScroll(360, maxRange, false));

        // Switching to Tab B (already resting at scrollY = 520): reveal + reanchor(520)
        assertTrue(tracker.reveal());
        assertFalse(tracker.isHidden());
        tracker.reanchor(520, maxRange);

        // Minor layout / touch jitter on Tab B (+12px to 532) must NOT treat 0->532 as a huge downward swipe
        assertFalse(tracker.onScroll(532, maxRange, false));
        // Genuine downward browse on Tab B (+80px more -> cumulative +92px >= 84px) hides smoothly
        assertTrue(tracker.onScroll(612, maxRange, false));

        // Active suppression (bar scrubbing / deck swiping / TalkBack / subpage) immediately reveals
        assertFalse(tracker.onScroll(700, maxRange, true));
        assertFalse(tracker.isHidden());

        // Full hide translation clears bar height + gesture inset margin + shadow bleed
        assertEquals(174 + 78 + 48,
                BottomNavScrollHideTracker.computeFullHideTranslationPx(174, 174, 78, 48));
        assertEquals(174 + 30 + 48,
                BottomNavScrollHideTracker.computeFullHideTranslationPx(0, 174, 30, 48));
    }

    @Test
    public void mainActivityAndNavigationBarWireActiveTabIsolationTouchPassthroughAndLedgerFabDrop()
            throws IOException {
        Path mainPath = resolvePhoneFile("MainActivity.java");
        Path navPath = resolvePhoneFile("MiuixNavigationBar.java");
        String mainSrc = readUtf8(mainPath);
        String navSrc = readUtf8(navPath) + readUtf8(resolveInteractionFile());

        assertTrue("MainActivity must isolate scroll hide tracking to activeHomeTab only",
                mainSrc.contains("if (sourceTab != activeHomeTab)"));
        assertTrue("MainActivity must coordinate ledger floating '+' button drop with nav bar hideFraction",
                mainSrc.contains("ledgerButton.setTranslationY(hideFraction * fabDropPx);"));
        assertTrue("MainActivity must reveal bottom nav bar during horizontal tab deck swipes",
                mainSrc.contains("revealBottomNavBar(true);"));

        assertTrue("MiuixNavigationBar must pass touches through to underlying content when scroll-hidden",
                navSrc.contains("if (scrollHidden && hideFraction > 0.35f)")
                        && navSrc.contains("return false;"));
        assertTrue("MiuixNavigationBar must never hide while user is actively touching/scrubbing the bar",
                navSrc.contains("if (hidden && isUserInteracting())"));
        assertTrue("MiuixNavigationBar must skip backdrop blur invalidation when fully hidden off-screen",
                navSrc.contains("if (getVisibility() != View.VISIBLE || isFullyScrollHidden()) return;"));
    }

    private static Path resolveInteractionFile() {
        for (String prefix : new String[]{"../", "", "android/"}) {
            Path file = Paths.get(prefix + "shared/src/handheld/java/com/otrong/carcontrol/handheld/SlidingTabBar.java");
            if (Files.isRegularFile(file)) return file;
        }
        throw new AssertionError("Unable to locate SlidingTabBar.java");
    }

    private static Path resolvePhoneFile(String fileName) {
        String[] prefixes = new String[]{
                "src/main/java/com/otrong/carcontrol/phone/",
                "app/src/main/java/com/otrong/carcontrol/phone/",
                "android/app/src/main/java/com/otrong/carcontrol/phone/"
        };
        for (int i = 0; i < prefixes.length; i++) {
            Path candidate = Paths.get(prefixes[i] + fileName);
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate " + fileName + " from cwd="
                + Paths.get(".").toAbsolutePath());
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
