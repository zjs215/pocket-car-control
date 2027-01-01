package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for FB-261231-J8CZ (ARCFOX com.bjev.arcfox v3.4.38):
 * transient loading/redraw frames must trigger bounded retry or accurate sync hints
 * without falsely reporting "按钮或方向已变化" or "小组件未配置「车锁」按钮",
 * while real vehicle/slot/title/direction changes stay strictly intercepted.
 */
public final class ArcfoxTransientLoadingGraceTest {

    private static BrandAdapter.Control readyLockControl(String slot, String title, ControlDirection direction) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL,
                1,
                10L,
                slot,
                "fp_lock",
                title,
                direction == ControlDirection.LOCK ? "unlocked" : "locked",
                direction,
                null,
                0L);
        return new BrandAdapter.Control(target, "", "ready", title, direction, false, slot);
    }

    private static BrandAdapter.Control loadingLockControl(String slot) {
        return new BrandAdapter.Control(null, "加载中", "loading", "车锁", null, false, slot);
    }

    private static BrandAdapter.Control waitingOverlayLockControl(String slot) {
        return new BrandAdapter.Control(
                null, GalaxyWidgets.WAITING_FOR_WIDGET_REASON, "", "车锁", null, false, slot);
    }

    private static Path resolveAppJavaDir() {
        String[] candidates = new String[] {
                "src/main/java/com/otrong/carcontrol/phone",
                "android/app/src/main/java/com/otrong/carcontrol/phone",
                "app/src/main/java/com/otrong/carcontrol/phone"
        };
        for (int i = 0; i < candidates.length; i++) {
            Path p = Paths.get(candidates[i]);
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new IllegalStateException("Cannot locate phone source directory");
    }

    @Test
    public void postRefreshWaitsForTransientLoadingAndPreservesRealChangeBlocking() {
        BrandAdapter.Control before = readyLockControl("action_lock", "上锁车门", ControlDirection.LOCK);

        // Matching settled control proceeds immediately.
        assertEquals(ActionRouter.PostRefreshCheckOutcome.READY,
                ActionRouter.evaluatePostRefreshControl(false, before, before, true, false));

        // Transient loading / confirm overlay frames wait instead of falsely blocking as changed.
        assertEquals(ActionRouter.PostRefreshCheckOutcome.WAIT_TRANSIENT,
                ActionRouter.evaluatePostRefreshControl(false, before, loadingLockControl("action_lock"), true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.WAIT_TRANSIENT,
                ActionRouter.evaluatePostRefreshControl(false, before, waitingOverlayLockControl("action_lock"), true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.WAIT_TRANSIENT,
                ActionRouter.evaluatePostRefreshControl(false, before, null, true, true));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.WAIT_TRANSIENT,
                ActionRouter.evaluatePostRefreshControl(true, before, null, true, true));

        // Real changes when card is settled remain strictly blocked.
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(true, before, before, true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(false, before, null, true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(false, before,
                        readyLockControl("action_other", "上锁车门", ControlDirection.LOCK), true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(false, before,
                        readyLockControl("action_lock", "解锁车门", ControlDirection.LOCK), true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(false, before,
                        readyLockControl("action_lock", "上锁车门", ControlDirection.UNLOCK), true, false));

        // Direction-unknown control with a click target obeys switchStateCheck via isControlUsableWithStatePolicy.
        BrandAdapter.Control unknownDirWithTarget = new BrandAdapter.Control(
                before.target(), "请先核对操作方向", "unknown", "上锁车门", null, false, "action_lock");
        assertEquals(ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED,
                ActionRouter.evaluatePostRefreshControl(false, before, unknownDirWithTarget, true, false));
        assertEquals(ActionRouter.PostRefreshCheckOutcome.READY,
                ActionRouter.evaluatePostRefreshControl(false, before, unknownDirWithTarget, false, false));

        // When switchStateCheck is disabled, direction change alone is allowed.
        assertEquals(ActionRouter.PostRefreshCheckOutcome.READY,
                ActionRouter.evaluatePostRefreshControl(false, before,
                        readyLockControl("action_lock", "上锁车门", ControlDirection.UNLOCK), false, false));

        assertEquals("极狐小组件仍在刷新，请稍后重试",
                ActionRouter.postRefreshBlockMessage("极狐", ActionRouter.PostRefreshCheckOutcome.BLOCK_TRANSIENT_TIMEOUT));
        assertEquals("极狐按钮或方向已变化，请重新选择",
                ActionRouter.postRefreshBlockMessage("极狐", ActionRouter.PostRefreshCheckOutcome.BLOCK_CHANGED));
    }

    @Test
    public void miHomeRetriesOnlyOnExternalTransientLoadingFrames() {
        assertTrue(ActionRouter.shouldRetryMiHomeTransientLoading(
                true, loadingLockControl("action_lock"), 3));
        assertTrue(ActionRouter.shouldRetryMiHomeTransientLoading(
                true, waitingOverlayLockControl("action_lock"), 1));
        assertFalse(ActionRouter.shouldRetryMiHomeTransientLoading(
                true, loadingLockControl("action_lock"), 0));
        assertFalse(ActionRouter.shouldRetryMiHomeTransientLoading(
                false, loadingLockControl("action_lock"), 3));
        assertFalse(ActionRouter.shouldRetryMiHomeTransientLoading(
                true, readyLockControl("action_lock", "上锁车门", ControlDirection.LOCK), 3));
        assertFalse(ActionRouter.shouldRetryMiHomeTransientLoading(
                true, new BrandAdapter.Control(null, "请先核对操作方向", "unknown", "车锁", null, false, "action_lock"), 3));
    }

    private static BrandConfig loadArcfoxConfig() throws Exception {
        String[] candidates = new String[] {
                "../../brand-packs/arcfox.json",
                "../brand-packs/arcfox.json",
                "brand-packs/arcfox.json"
        };
        for (int i = 0; i < candidates.length; i++) {
            Path p = Paths.get(candidates[i]);
            if (Files.isRegularFile(p)) {
                String json = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                return new BrandConfig(BrandPack.parse(new JSONObject(json)));
            }
        }
        throw new IllegalStateException("Cannot locate brand-packs/arcfox.json");
    }

    @Test
    public void quickTileDoesNotReportUnconfiguredDuringTransientLoadingFrame() throws Exception {
        BrandConfig arcfox = loadArcfoxConfig();
        BrandAdapter.Control loading = loadingLockControl("action_lock");
        QuickSettingsTilePolicy.Presentation loadingPres =
                QuickSettingsTilePolicy.evaluate(arcfox, CarAction.LOCK, true, loading, true);

        assertEquals("正在同步极狐小组件，请稍候再点",
                QuickTiles.unavailableClickHint(
                        arcfox, CarAction.LOCK, "考拉S车车",
                        true, true, false, true, loading, loadingPres, true));

        QuickSettingsTilePolicy.Presentation unmappedPres =
                QuickSettingsTilePolicy.evaluate(arcfox, CarAction.LOCK, true, null, true);
        assertEquals("当前「考拉S车车」小组件未配置「车锁」按钮",
                QuickTiles.unavailableClickHint(
                        arcfox, CarAction.LOCK, "考拉S车车",
                        true, true, false, true, null, unmappedPres, true));
    }

    @Test
    public void sourceGuardsConfirmWiring() throws Exception {
        Path javaDir = resolveAppJavaDir();
        String router = new String(Files.readAllBytes(javaDir.resolve("ActionRouter.java")), StandardCharsets.UTF_8);
        assertTrue(router.contains("verifyRefreshedLiControl("));
        assertTrue(router.contains("isControlUsableWithStatePolicy(after, switchStateCheck)"));
        assertTrue(router.contains("shouldRetryMiHomeTransientLoading("));
        assertTrue(router.contains("POST_REFRESH_TRANSIENT_MAX_RETRIES"));
        assertTrue(router.contains("MI_HOME_TRANSIENT_MAX_RETRIES"));

        String tiles = new String(Files.readAllBytes(javaDir.resolve("QuickTiles.java")), StandardCharsets.UTF_8);
        assertTrue(tiles.contains("ControlPolicy.isTransientWidgetBlock(control.slotState(), control.blockedReason())"));
    }
}
