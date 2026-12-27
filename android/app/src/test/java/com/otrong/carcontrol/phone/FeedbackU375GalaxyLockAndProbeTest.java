package com.otrong.carcontrol.phone;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for FB-261227-U375 (Geely Galaxy 2.0.0 · Companion 1.0.5):
 * 1. Micro-trace slot state classification preserves "loading" / "unknown" instead of mislabeling
 *    official widget loading spinners as "blocked".
 * 2. Automatic away-lock refuses to skip as "卡片当前已锁" when the cached widget "locked" frame
 *    predates a recent UNLOCK dispatch or lags behind a fresh official notification UNLOCKED state,
 *    while settling cleanly after a post-unlock refresh or genuine LOCK dispatch.
 * 3. Static Java 8 constructor initialization guard verifying the 0.10.5 MainActivity.onCreate ->
 *    PhoneCockpitCard.<init> -> View.setVisibility NPE fix remains intact across all ThemeStyles bindings.
 */
public final class FeedbackU375GalaxyLockAndProbeTest {

    @Test
    public void classifySlotStatePreservesLoadingAndUnknownBeforeBlockedFallback() {
        assertEquals("unmapped", ActionRouter.classifySlotState(null));

        // Ready control: empty blockedReason & empty slotState
        BrandAdapter.Target readyTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 101, 12L, "wgFun1Container", "fp_lock",
                "解锁车门", "locked", ControlDirection.UNLOCK, null, 0L);
        BrandAdapter.Control readyCtrl = new BrandAdapter.Control(readyTarget, "", "", "");
        assertEquals("ready", ActionRouter.classifySlotState(readyCtrl));

        // Spinning official slot (e.g. Geely Galaxy wg_view_fun_loading during 5s T-Box round-trip):
        // carries blockedReason="加载中" AND slotState="loading" -> must report "loading", not "blocked"
        BrandAdapter.Control loadingCtrl = new BrandAdapter.Control(null, "加载中", "loading", "解锁");
        assertEquals("loading", ActionRouter.classifySlotState(loadingCtrl));

        BrandAdapter.Control siblingLoadingCtrl = new BrandAdapter.Control(
                readyTarget, "同一功能正在处理中", "loading", "解锁");
        assertEquals("loading", ActionRouter.classifySlotState(siblingLoadingCtrl));

        // Unrecognized slot state carries slotState="unknown"
        BrandAdapter.Control unknownCtrl = new BrandAdapter.Control(
                null, "状态未知，请在官方 App 核对", "unknown", "");
        assertEquals("unknown", ActionRouter.classifySlotState(unknownCtrl));

        // Genuine blocked state with empty slotState (e.g. direction unverified or confirmation overlay)
        BrandAdapter.Control blockedCtrl = new BrandAdapter.Control(null, "请在手机核对车门锁态");
        assertEquals("blocked", ActionRouter.classifySlotState(blockedCtrl));
    }

    @Test
    public void staleLockedSkipRefreshReasonBlocksPreUnlockCachedLockedFrameAndSettlesAfterRefresh() {
        ActionDispatchLedger ledger = new ActionDispatchLedger();
        int cardId = 101;
        long t0WidgetLockedMs = 1_766_805_400_000L; // 11:16:40 cached widget shows locked (dir=UNLOCK)
        long t1UnlockDispatchedMs = t0WidgetLockedMs + 10_000L; // 11:16:50 UNLOCK dispatched
        long t2AwayWalkMs = t0WidgetLockedMs + 35_000L; // 11:17:15 (< 45s cache window)

        ledger.recordEffectiveLockDispatch(cardId, 100L, "已驻车", t1UnlockDispatchedMs, ControlDirection.UNLOCK);
        ActionDispatchLedger.EffectiveLockStamp unlockStamp = ledger.effectiveLockStampForCard(cardId);
        assertNotNull(unlockStamp);

        // 1. Pre-unlock cached "locked" frame (observedAt <= unlockDispatchedAt) MUST force a refresh
        //    instead of skipping away-lock as "卡片当前已锁"
        String preUnlockReason = GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t0WidgetLockedMs,
                unlockStamp,
                null,
                0L,
                t2AwayWalkMs);
        assertFalse("Pre-unlock cached locked frame must require refresh", preUnlockReason.isEmpty());

        // Same-millisecond boundary (observedAt == unlockDispatchedAt) also requires post-unlock refresh
        String sameMsReason = GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t1UnlockDispatchedMs,
                unlockStamp,
                null,
                0L,
                t2AwayWalkMs);
        assertFalse("Same-ms pre-unlock reading must require refresh", sameMsReason.isEmpty());

        // 2. Once widget refresh completes AFTER unlockAt (e.g. external physical key re-locked at 11:17:18),
        //    observedAt > unlockDispatchedAt -> settles cleanly to "" with zero refresh loop
        long t3RefreshedLockedMs = t2AwayWalkMs + 3_000L;
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t3RefreshedLockedMs,
                unlockStamp,
                null,
                0L,
                t3RefreshedLockedMs));

        // 3. When the widget already faces LOCK (card shows unlocked), away-lock proceeds directly
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.LOCK,
                t0WidgetLockedMs,
                unlockStamp,
                null,
                0L,
                t2AwayWalkMs));

        // 4. If the previous UNLOCK failed on the official widget, rollback clears fromCommandDispatch/UNLOCK
        //    so away-lock does not stall unnecessarily
        ledger.onOfficialLockControlFailure(cardId, 100L, ControlDirection.UNLOCK);
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t0WidgetLockedMs,
                ledger.effectiveLockStampForCard(cardId),
                null,
                0L,
                t2AwayWalkMs));

        // 5. Reproducing U375 11:15:41 manual LOCK -> 11:17:33 away-lock:
        //    Last command was LOCK (not UNLOCK) and refreshed card confirms locked -> legitimate skip ("")
        ledger.recordEffectiveLockDispatch(cardId, 115L, "车门未锁", t1UnlockDispatchedMs, ControlDirection.LOCK);
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t3RefreshedLockedMs,
                ledger.effectiveLockStampForCard(cardId),
                null,
                0L,
                t3RefreshedLockedMs));
    }

    @Test
    public void staleLockedSkipRefreshReasonForcesRefreshWhenFreshOfficialNoticeShowsUnlocked() {
        long t0WidgetLockedMs = 1_766_805_400_000L;
        long t1NoticeUnlockedMs = t0WidgetLockedMs + 15_000L; // BLE key notice reports unlocked 15s later
        long t2NowMs = t0WidgetLockedMs + 25_000L;

        // Fresh official key notification explicitly says UNLOCKED after widgetObservedAt -> must refresh
        String conflictReason = GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t0WidgetLockedMs,
                null,
                Boolean.FALSE,
                t1NoticeUnlockedMs,
                t2NowMs);
        assertFalse("Newer official UNLOCKED notification must prevent stale skip", conflictReason.isEmpty());

        // Once widget refreshes after t1NoticeUnlockedMs, no infinite refresh loop occurs
        long t3WidgetRefreshedMs = t2NowMs + 3_000L;
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                t3WidgetRefreshedMs,
                null,
                Boolean.FALSE,
                t1NoticeUnlockedMs,
                t3WidgetRefreshedMs));

        // Stale notification (>= 60s old) does not override a fresh widget reading
        long staleNoticeNowMs = t1NoticeUnlockedMs + GalaxyKeyLockDeliveryPolicy.STALE_NOTICE_MS + 1_000L;
        long freshWidgetMs = staleNoticeNowMs - 10_000L;
        assertEquals("", GalaxyKeyLockDeliveryPolicy.staleLockedSkipRefreshReason(
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                freshWidgetMs,
                null,
                Boolean.FALSE,
                t1NoticeUnlockedMs,
                staleNoticeNowMs));
    }

    @Test
    public void phoneCockpitCardConstructorGuardsAllThemeBindViewsAgainstNullPointer() throws Exception {
        List<String> candidates = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java",
                "app/src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java",
                "android/app/src/main/java/com/otrong/carcontrol/phone/PhoneCockpitCard.java");
        File cardFile = null;
        for (String rel : candidates) {
            File f = new File(rel);
            if (f.isFile()) {
                cardFile = f;
                break;
            }
        }
        assertNotNull("PhoneCockpitCard.java must exist", cardFile);
        String src = new String(Files.readAllBytes(cardFile.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");

        int ctorStart = src.indexOf("PhoneCockpitCard(\n            Context context,");
        assertTrue("PhoneCockpitCard constructor must exist", ctorStart >= 0);
        int ctorEnd = src.indexOf("void render(GarageApp app, Model model)", ctorStart);
        assertTrue("PhoneCockpitCard render method must follow constructor", ctorEnd > ctorStart);
        String ctor = src.substring(ctorStart, ctorEnd);

        // Verify every view/drawable touched inside synchronous themeStyles().bind(...) callbacks
        // during PhoneCockpitCard.<init> is assigned prior to its bind() call
        assertAssignedBefore(ctor, "antiCrossoverBannerView = new TextView", "bind(antiCrossoverBannerView");
        assertAssignedBefore(ctor, "refreshCapsuleView = new LinearLayout", "bind(refreshCapsuleView");
        assertAssignedBefore(ctor, "refreshGlyphView = new RefreshGlyphView", "bind(refreshCapsuleView");
        assertAssignedBefore(ctor, "refreshCapsuleTextView = new TextView", "bind(refreshCapsuleView");
        assertAssignedBefore(ctor, "studioButtonView = new StudioHexButtonView", "bind(studioButtonView");
        assertAssignedBefore(ctor, "statusDotDrawable = new GradientDrawable", "bind(motionPillView");
        assertAssignedBefore(ctor, "motionPillView = new TextView", "bind(motionPillView");
        assertAssignedBefore(ctor, "armHintStrip = new TextView", "bind(armHintStrip");
        assertAssignedBefore(ctor, "carStageView = new CarStageCanvasView", "ui.themeStyles().bind(this,");

        // And syncArmStripVisuals() (invoked transitively by bind(refreshCapsuleView) before armHintStrip
        // is constructed) MUST keep its defensive null guard (0.10.5 crash fix PR #431)
        int syncIdx = src.indexOf("private void syncArmStripVisuals()");
        int setVisIdx = src.indexOf("armHintStrip.setVisibility", syncIdx);
        assertTrue("syncArmStripVisuals must guard armHintStrip == null before setVisibility",
                syncIdx >= 0 && setVisIdx > syncIdx
                        && src.substring(syncIdx, setVisIdx).contains("if (armHintStrip == null) return;"));
    }

    private static void assertAssignedBefore(String block, String assignmentToken, String bindToken) {
        int assignIdx = block.indexOf(assignmentToken);
        int bindIdx = block.indexOf(bindToken);
        assertTrue("Missing token in constructor: " + assignmentToken + " / " + bindToken,
                assignIdx >= 0 && bindIdx >= 0);
        assertTrue("Expected '" + assignmentToken + "' before '" + bindToken + "'",
                assignIdx < bindIdx);
    }
}
