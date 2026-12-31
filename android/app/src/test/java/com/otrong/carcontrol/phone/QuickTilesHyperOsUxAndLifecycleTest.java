package com.otrong.carcontrol.phone;

import android.app.StatusBarManager;
import android.service.quicksettings.Tile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class QuickTilesHyperOsUxAndLifecycleTest {

    @Test
    public void qiyuanA07ExposesOnlyFourMappedTilesAndHidesUnmappedWindowVentDefrostFindTrunk() throws Exception {
        Path qiyuanPath = resolveRepoFile("brand-packs/qiyuan.json");
        String jsonText = new String(Files.readAllBytes(qiyuanPath), StandardCharsets.UTF_8).replace("\r\n", "\n");
        BrandConfig qiyuan = new BrandConfig(BrandPack.parse(new JSONObject(jsonText)));

        Map<CarAction, BrandAdapter.Control> liveRaw = new LinkedHashMap<CarAction, BrandAdapter.Control>();
        liveRaw.put(CarAction.LOCK, readyControl(BrandConfig.Brand.EXTERNAL, "bt1", "车锁", ControlDirection.UNLOCK));
        liveRaw.put(CarAction.WINDOW_OPEN, readyControl(BrandConfig.Brand.EXTERNAL, "bt2", "车窗", ControlDirection.OPEN));
        liveRaw.put(CarAction.HEAT, readyControl(BrandConfig.Brand.EXTERNAL, "bt3", "极速升温", ControlDirection.OPEN));
        liveRaw.put(CarAction.COOL, readyControl(BrandConfig.Brand.EXTERNAL, "bt4", "极速降温", ControlDirection.OPEN));

        Set<CarAction> addable = QuickTiles.collectAddableActionSet(qiyuan, liveRaw);
        Set<CarAction> expectedFour = setOf(
                CarAction.LOCK,
                CarAction.WINDOW_OPEN,
                CarAction.HEAT,
                CarAction.COOL);
        assertEquals(expectedFour, addable);

        QuickTiles.ComponentSyncPlan plan = QuickTiles.computeComponentSyncPlan(
                true,
                qiyuan.readOnly(),
                addable,
                true,
                Collections.<CarAction>emptySet(),
                Collections.<CarAction>emptySet());
        assertFalse(plan.deferUntilLiveFrame());
        assertEquals(expectedFour, plan.enabledActions());

        // Unmapped tiles from user's screenshot (DEFROST, WINDOW_VENT, FIND, TRUNK) must stay disabled
        assertFalse(plan.enabledActions().contains(CarAction.DEFROST));
        assertFalse(plan.enabledActions().contains(CarAction.WINDOW_VENT));
        assertFalse(plan.enabledActions().contains(CarAction.FIND));
        assertFalse(plan.enabledActions().contains(CarAction.TRUNK));

        String encoded = QuickTiles.encodeCachedTileActions(addable);
        assertEquals("lock,window_open,heat,cool", encoded);
        assertEquals(expectedFour, QuickTiles.decodeCachedTileActions(encoded));
    }

    @Test
    public void componentSyncPlanPreservesColdStartCachedTilesAndMultiVehicleSiblingUnion() {
        Set<CarAction> cachedA07 = setOf(CarAction.LOCK, CarAction.WINDOW_OPEN, CarAction.HEAT, CarAction.COOL);
        Set<CarAction> siblingGalaxy = setOf(CarAction.LOCK, CarAction.TRUNK, CarAction.FIND);

        // 1. Transient empty widget frame during cold start falls back to cached active vehicle actions
        QuickTiles.ComponentSyncPlan coldStartWithCache = QuickTiles.computeComponentSyncPlan(
                true,
                false,
                Collections.<CarAction>emptySet(),
                true,
                cachedA07,
                Collections.<CarAction>emptySet());
        assertFalse(coldStartWithCache.deferUntilLiveFrame());
        assertEquals(cachedA07, coldStartWithCache.enabledActions());

        // 2. First-ever bind before first frame with zero cache defers component mutation safely
        QuickTiles.ComponentSyncPlan initialBindPendingFrame = QuickTiles.computeComponentSyncPlan(
                true,
                false,
                Collections.<CarAction>emptySet(),
                true,
                Collections.<CarAction>emptySet(),
                Collections.<CarAction>emptySet());
        assertTrue(initialBindPendingFrame.deferUntilLiveFrame());

        // 3. Unbound single vehicle exposes 0 tiles so wordless editor has no dead tiles
        QuickTiles.ComponentSyncPlan unbound = QuickTiles.computeComponentSyncPlan(
                true,
                false,
                Collections.<CarAction>emptySet(),
                false,
                cachedA07,
                Collections.<CarAction>emptySet());
        assertFalse(unbound.deferUntilLiveFrame());
        assertTrue(unbound.enabledActions().isEmpty());

        // 4. Multi-vehicle garage keeps union of active vehicle + bound sibling vehicle tiles
        QuickTiles.ComponentSyncPlan fleetUnion = QuickTiles.computeComponentSyncPlan(
                true,
                false,
                cachedA07,
                true,
                Collections.<CarAction>emptySet(),
                siblingGalaxy);
        assertFalse(fleetUnion.deferUntilLiveFrame());
        assertEquals(
                Arrays.asList(
                        CarAction.LOCK,
                        CarAction.WINDOW_OPEN,
                        CarAction.HEAT,
                        CarAction.COOL,
                        CarAction.TRUNK,
                        CarAction.FIND),
                Arrays.asList(fleetUnion.enabledActions().toArray(new CarAction[0])));

        // 5. Turning master switch off disables all 13 tiles immediately
        QuickTiles.ComponentSyncPlan disabled = QuickTiles.computeComponentSyncPlan(
                false,
                false,
                cachedA07,
                true,
                cachedA07,
                siblingGalaxy);
        assertFalse(disabled.deferUntilLiveFrame());
        assertTrue(disabled.enabledActions().isEmpty());
    }

    @Test
    public void vehicleProfileStoreExtractsMappedSemanticTilesIncludingAliasesAndLynkSlots() throws Exception {
        JSONObject standardCache = new JSONObject()
                .put("vehicleId", "veh_a07")
                .put("mapped", new JSONArray(Arrays.asList("unlock", "window_toggle", "heat", "cool")));
        Set<CarAction> bridged = VehicleProfileStore.parseCachedQuickTileActionsJson(
                standardCache.toString(), BrandConfig.GALAXY);
        assertEquals(setOf(CarAction.LOCK, CarAction.WINDOW_OPEN, CarAction.HEAT, CarAction.COOL), bridged);

        JSONObject lynkLabels = new JSONObject()
                .put("lynk_unlock", "车锁")
                .put("lynk_window", "待验证")
                .put("lynk_kjck", "空调")
                .put("lynk_ccqk", "空调");
        JSONObject lynkCache = new JSONObject()
                .put("vehicleId", "veh_lynk")
                .put("mapped", new JSONArray(Arrays.asList("lynk_unlock", "lynk_window", "lynk_kjck", "lynk_ccqk")))
                .put("controlLabels", lynkLabels);
        Set<CarAction> lynkActions = VehicleProfileStore.parseCachedQuickTileActionsJson(
                lynkCache.toString(), BrandConfig.LYNKCO);
        // Unverified slot ("待验证") and duplicate ambiguous ("空调" x2) are excluded, leaving LOCK
        assertEquals(setOf(CarAction.LOCK), lynkActions);
    }

    @Test
    public void hyperOsWordlessTileStaysClickableAndBuildsExplicitRecoveryHints() {
        assertEquals(Tile.STATE_UNAVAILABLE,
                QuickTiles.systemTileStateFor(false, QuickSettingsTilePolicy.TileState.ACTIVE));
        assertEquals(Tile.STATE_INACTIVE,
                QuickTiles.systemTileStateFor(true, QuickSettingsTilePolicy.TileState.UNAVAILABLE));
        assertEquals(Tile.STATE_INACTIVE,
                QuickTiles.systemTileStateFor(true, QuickSettingsTilePolicy.TileState.INACTIVE));
        assertEquals(Tile.STATE_ACTIVE,
                QuickTiles.systemTileStateFor(true, QuickSettingsTilePolicy.TileState.ACTIVE));

        BrandAdapter.Control readyLock = readyControl(BrandConfig.Brand.GALAXY, "s1", "车锁", ControlDirection.UNLOCK);
        QuickSettingsTilePolicy.Presentation disarmedPres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.LOCK, false, readyLock, true);

        assertEquals("请先在口袋车控「无感 → 控制中心磁贴」开启开关",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.LOCK, "A07",
                        false, false, false, true, readyLock, disarmedPres));

        assertEquals("请先打开口袋车控绑定银河小组件并开启「允许车控」",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.LOCK, "A07",
                        true, false, false, false, null, disarmedPres));

        assertEquals("正在同步银河小组件，请稍候再点",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.LOCK, "A07",
                        true, false, true, true, readyLock, disarmedPres));

        assertEquals("请先打开口袋车控，在座舱开启「允许车控」",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.LOCK, "A07",
                        true, false, false, true, readyLock, disarmedPres));

        QuickSettingsTilePolicy.Presentation unmappedPres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.DEFROST, true, null, true);
        assertEquals("当前「A07」小组件未配置「除霜」按钮",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.DEFROST, "A07",
                        true, true, false, true, null, unmappedPres));

        BrandAdapter.Control blockedTrunk = new BrandAdapter.Control(
                new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 1, 1L, "s2", "fp2", "后备箱", "",
                        ControlDirection.OPEN, null, 0L),
                "行驶中不可开启");
        QuickSettingsTilePolicy.Presentation blockedPres =
                QuickSettingsTilePolicy.evaluate(BrandConfig.GALAXY, CarAction.TRUNK, true, blockedTrunk, true);
        assertEquals("「后备箱」暂不可用：行驶中不可开启",
                QuickTiles.unavailableClickHint(BrandConfig.GALAXY, CarAction.TRUNK, "A07",
                        true, true, false, true, blockedTrunk, blockedPres));
    }

    @Test
    public void backgroundListeningAndAddTileFallbackPolicies() throws Exception {
        // Control center open in background wakes widget host even when wear, voice, and BLE key are all off
        assertTrue(ControlPolicy.shouldListenWidgets(false, false, false, false, false, false, true));
        assertFalse(ControlPolicy.shouldListenWidgets(false, false, false, false, false, false, false));

        // Disarmed subtitle warns user to arm control in cockpit
        assertEquals("点按添加到控制中心 · 控车前需在座舱开启允许车控",
                QuickTilesSectionController.cardSubtitle(true, 4, false));
        assertEquals("点按功能直接添加到系统控制中心",
                QuickTilesSectionController.cardSubtitle(true, 4, true));

        // Bitmap icon add-tile error triggers one-shot resource icon fallback
        assertTrue(QuickTilesSectionController.shouldRetryTileAddWithResourceIcon(
                StatusBarManager.TILE_ADD_REQUEST_ERROR_BAD_COMPONENT, true));
        assertFalse(QuickTilesSectionController.shouldRetryTileAddWithResourceIcon(
                StatusBarManager.TILE_ADD_REQUEST_ERROR_BAD_COMPONENT, false));
        assertFalse(QuickTilesSectionController.shouldRetryTileAddWithResourceIcon(
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED, true));

        // Source guards verifying lifecycle wiring
        String garageSrc = new String(
                Files.readAllBytes(resolveRepoFile(
                        "android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java")),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(garageSrc.contains("boolean activeSurfaceConsumer = QuickTiles.hasListeningTiles()"));
        assertTrue(garageSrc.contains("QuickTiles.syncComponentsEnabled(this);"));

        String quickTilesSrc = new String(
                Files.readAllBytes(resolveRepoFile(
                        "android/app/src/main/java/com/otrong/carcontrol/phone/QuickTiles.java")),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(quickTilesSrc.contains("if (wasEmpty && ctx instanceof GarageApp app) {\n                app.updateWidgetListening();"));
        assertTrue(quickTilesSrc.contains("Toast.makeText(app, safeMessage, Toast.LENGTH_SHORT).show()"));
    }

    private static BrandAdapter.Control readyControl(
            BrandConfig.Brand brand,
            String slot,
            String title,
            ControlDirection direction) {
        BrandAdapter.Target target = new BrandAdapter.Target(
                brand, 1, 1L, slot, "fp_" + slot, title, "", direction, null, 0L);
        return new BrandAdapter.Control(target, "");
    }

    private static Set<CarAction> setOf(CarAction... items) {
        Set<CarAction> set = new LinkedHashSet<CarAction>();
        Collections.addAll(set, items);
        return set;
    }

    private static Path resolveRepoFile(String relativeFromRepoRoot) {
        List<String> candidates = Arrays.asList(
                relativeFromRepoRoot,
                "../" + relativeFromRepoRoot,
                "../../" + relativeFromRepoRoot);
        for (String candidate : candidates) {
            Path path = Paths.get(candidate);
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Unable to locate " + relativeFromRepoRoot);
    }
}
