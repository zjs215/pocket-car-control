package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for FB-261227-2XXQ: async RemoteViewsService / GridView
 * collection item updates (e.g. Aion MiddleAppWidget gv_feature and Honda CONNECT gridview_widget)
 * where RemoteViewsFrameLayout.onRemoteViewsLoaded swaps equal-sized bitmaps in-place without
 * triggering a second parent requestLayout().
 */
public class CollectionSlotAsyncSyncTest {

    @Test
    public void collectionSignatureDetectsEqualSizedBitmapSwapWithReusedDrawable() {
        // Android ImageView.setImageBitmap often reuses its internal RecycleBitmapDrawable
        // and skips requestLayout() when 124x124 ic_lock_open swaps to 124x124 ic_lock_close.
        String lockedSig = WidgetTree.formatCollectionItemState(
                "gv_feature_0", 86, 86, false, false, 778899, 1001, 11, "");
        String unlockedSig = WidgetTree.formatCollectionItemState(
                "gv_feature_0", 86, 86, false, false, 778899, 1002, 12, "");
        assertNotEquals(lockedSig, unlockedSig);

        // Unchanged scan must stay deterministic so revision is not bumped spuriously.
        String lockedSigRepeat = WidgetTree.formatCollectionItemState(
                "gv_feature_0", 86, 86, false, false, 778899, 1001, 11, "");
        assertEquals(lockedSig, lockedSigRepeat);
    }

    @Test
    public void collectionSignatureDetectsInPlaceBitmapMutationVectorSwapLoadingAndLabels() {
        String base = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, false, 500, 900, 3, "车锁");
        String mutatedBitmap = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, false, 500, 900, 4, "车锁");
        String loadingSpin = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, true, false, 500, 900, 3, "车锁");
        String activeIcon = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, true, 500, 900, 3, "车锁");
        String labelChanged = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, false, 500, 900, 3, "已解锁;车门");
        String vectorSwapped = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, false, 501, 0, 0, "车锁");
        String vectorOrig = WidgetTree.formatCollectionItemState(
                "gridview_widget_0", 90, 90, false, false, 500, 0, 0, "车锁");

        assertNotEquals(base, mutatedBitmap);
        assertNotEquals(base, loadingSpin);
        assertNotEquals(base, activeIcon);
        assertNotEquals(base, labelChanged);
        assertNotEquals(vectorOrig, vectorSwapped);
        assertTrue(labelChanged.contains("#已解锁,车门;"));
        assertEquals("gv_feature_4=null;",
                WidgetTree.formatCollectionItemState("gv_feature_4", -1, -1, false, false, 0, 0, 0, ""));
    }

    @Test
    public void descendantInvalidationFilterCatchesIconAndLabelSwapsWhileIgnoringSpinners() {
        assertTrue(GalaxyWidgets.shouldSyncCollectionOnDescendantInvalidated(false, true, false, true));
        // Indeterminate ProgressBar animations must not trigger 60fps collection rescans.
        assertFalse(GalaxyWidgets.shouldSyncCollectionOnDescendantInvalidated(false, true, true, true));
        // Suppress during internal layoutForScan pass and for non-collection brands.
        assertFalse(GalaxyWidgets.shouldSyncCollectionOnDescendantInvalidated(true, true, false, true));
        assertFalse(GalaxyWidgets.shouldSyncCollectionOnDescendantInvalidated(false, false, false, true));
        assertFalse(GalaxyWidgets.shouldSyncCollectionOnDescendantInvalidated(false, true, false, false));
    }

    @Test
    public void followUpSchedulePreventsLayoutLoopsAndPreservesLongerClickWindow() {
        long[] updateDelays = GalaxyWidgets.COLLECTION_UPDATE_SYNC_DELAYS_MS;
        long[] clickDelays = GalaxyWidgets.COLLECTION_CLICK_SYNC_DELAYS_MS;

        assertTrue(GalaxyWidgets.remainingCollectionFollowUpHorizonMs(clickDelays, 0)
                > GalaxyWidgets.remainingCollectionFollowUpHorizonMs(updateDelays, 0));
        assertEquals(0L, GalaxyWidgets.remainingCollectionFollowUpHorizonMs(updateDelays, updateDelays.length));

        // Standalone notifyAppWidgetViewDataChanged -> requestLayout arms update waves when idle,
        // but does NOT re-arm while already active (preventing infinite reschedule loops).
        assertSame(updateDelays,
                GalaxyWidgets.selectCollectionFollowUpSchedule(null, 0, updateDelays, false));
        assertNull(GalaxyWidgets.selectCollectionFollowUpSchedule(updateDelays, 1, updateDelays, false));
        assertSame(updateDelays,
                GalaxyWidgets.selectCollectionFollowUpSchedule(updateDelays, updateDelays.length, updateDelays, false));

        // User/proximity click upgrades active update schedule to the longer click observation horizon.
        assertSame(clickDelays,
                GalaxyWidgets.selectCollectionFollowUpSchedule(updateDelays, 1, clickDelays, true));

        // An updateAppWidget arriving right after a click restarts from step 0 without truncating
        // the active click horizon down to the shorter update schedule.
        assertSame(clickDelays,
                GalaxyWidgets.selectCollectionFollowUpSchedule(clickDelays, 1, updateDelays, true));
    }

    @Test
    public void hostedViewWiresCollectionSyncCleanupAndSubtreeForceLayout() throws IOException {
        File sourceFile = resolveGalaxyWidgetsSource();
        String src = readUtf8(sourceFile);
        assertTrue(src.contains("onDescendantInvalidated(View child, View target)"));
        assertTrue(src.contains("scheduleCollectionFollowUp(COLLECTION_UPDATE_SYNC_DELAYS_MS, true)"));
        assertTrue(src.contains("scheduleCollectionFollowUp(COLLECTION_CLICK_SYNC_DELAYS_MS, true)"));
        assertTrue(src.contains("removed.view.cancelCollectionSync()"));
        assertTrue(src.contains("previous.view.cancelCollectionSync()"));
        assertTrue(src.contains("prepareSubtreeForceLayoutForScan(card.view, card.view)"));
    }

    private static File resolveGalaxyWidgetsSource() {
        String rel = "src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java";
        File direct = new File(rel);
        if (direct.isFile()) return direct;
        File fromRoot = new File("android/app/" + rel);
        if (fromRoot.isFile()) return fromRoot;
        throw new IllegalStateException("Cannot locate GalaxyWidgets.java from " + new File(".").getAbsolutePath());
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
