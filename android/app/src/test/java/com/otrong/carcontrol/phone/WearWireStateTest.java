package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class WearWireStateTest {
    @Test
    public void populatesControlsBusyBlockedStatelessTapAndStaleRefreshNoticePurely() throws Exception {
        Map<CarAction, BrandAdapter.Control> emptyControls = new EnumMap<>(CarAction.class);
        JSONObject staleResp = new JSONObject();
        JSONArray staleAvail = new JSONArray();
        WearWireState.CarImageLogDecision staleDecision = WearWireState.populateLiveControlsAndAssets(
                staleResp,
                staleAvail,
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        emptyControls,
                        EnumSet.noneOf(CarAction.class),
                        "",
                        true,
                        true,
                        ActionRouter.ControlPause.NONE,
                        true,
                        false,
                        false,
                        true,
                        false,
                        false,
                        Collections.emptyMap(),
                        null,
                        null,
                        false,
                        false,
                        false,
                        false,
                        false));
        assertEquals("请在手机或表端刷新" + BrandConfig.GALAXY.name + "车况", staleResp.getString("controlNotice"));
        assertTrue(staleResp.getBoolean("vehicleCached"));
        assertFalse(staleDecision.emitMissingEvent());

        BrandAdapter.Target lockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "lock", "fp_lock", "解锁",
                "locked", ControlDirection.UNLOCK, null, 0L);
        BrandAdapter.Target climateTarget = new BrandAdapter.Target(
                BrandConfig.Brand.GALAXY, 1, 1L, "climate", "fp_ac", "空调",
                "", null, null, 0L);

        Map<CarAction, BrandAdapter.Control> controls = new EnumMap<>(CarAction.class);
        controls.put(CarAction.LOCK, new BrandAdapter.Control(
                lockTarget, "", "locked", "车锁", ControlDirection.UNLOCK, false));
        controls.put(CarAction.CLIMATE, new BrandAdapter.Control(
                climateTarget, "", "off", "空调", null, true));
        controls.put(CarAction.TRUNK, new BrandAdapter.Control(null, "尾门忙"));

        Set<CarAction> busy = EnumSet.of(CarAction.CLIMATE);
        JSONObject liveResp = new JSONObject();
        JSONArray liveAvail = new JSONArray();
        WearWireState.populateLiveControlsAndAssets(
                liveResp,
                liveAvail,
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        controls,
                        busy,
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.PHONE_CONFIRM,
                        false,
                        false,
                        false,
                        true,
                        false,
                        false,
                        Collections.emptyMap(),
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        false));

        assertEquals(1, liveAvail.length());
        assertEquals("lock", liveAvail.getString(0));
        assertEquals("locked", liveResp.getString("lockState"));
        assertEquals("unlock", liveResp.getJSONObject("controlDirections").getString("lock"));
        assertEquals("climate", liveResp.getJSONArray("tapActions").getString(0));
        assertEquals("loading", liveResp.getJSONObject("controlStates").getString("climate"));
        assertEquals(ActionRouter.ControlPause.FUNCTION.message,
                liveResp.getJSONObject("blocked").getString("climate"));
        assertEquals("尾门忙", liveResp.getJSONObject("blocked").getString("trunk"));
        assertTrue(liveResp.getBoolean("phoneConfirmation"));
        assertTrue(liveResp.getBoolean("controlPending"));
    }

    @Test
    public void missingCarImageLogDecisionEmitsOnceAndResetsWhenCarImageReturns() throws Exception {
        CarImage.Packaged icon = new CarImage.Packaged("iconhash12", Collections.singletonList("AA=="));
        Map<String, CarImage.Packaged> icons = new LinkedHashMap<>();
        icons.put("lock", icon);

        JSONObject r1 = new JSONObject();
        WearWireState.CarImageLogDecision d1 = WearWireState.populateLiveControlsAndAssets(
                r1,
                new JSONArray(),
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        new EnumMap<>(CarAction.class),
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        true,
                        false,
                        true,
                        false,
                        true,
                        icons,
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        false));
        assertTrue(d1.emitMissingEvent());
        assertTrue(d1.nextLoggedMissingCarImage());
        assertTrue(r1.getBoolean("noCarImage"));
        assertEquals("iconhash12", r1.getJSONObject("actionIcons").getJSONArray("lock").getString(0));

        // Second pass while still missing must not re-emit diagnostic event
        WearWireState.CarImageLogDecision d2 = WearWireState.populateLiveControlsAndAssets(
                new JSONObject(),
                new JSONArray(),
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        new EnumMap<>(CarAction.class),
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        true,
                        false,
                        true,
                        false,
                        false,
                        Collections.emptyMap(),
                        null,
                        null,
                        false,
                        true,
                        false,
                        false,
                        d1.nextLoggedMissingCarImage()));
        assertFalse(d2.emitMissingEvent());
        assertTrue(d2.nextLoggedMissingCarImage());

        // Returning car image clears the missing flag and populates hash + chunk count
        CarImage.Packaged car = new CarImage.Packaged("carhash999", Collections.singletonList("BBBB"));
        JSONObject r3 = new JSONObject();
        WearWireState.CarImageLogDecision d3 = WearWireState.populateLiveControlsAndAssets(
                r3,
                new JSONArray(),
                new WearWireState.LiveControlsInput(
                        BrandConfig.GALAXY,
                        new EnumMap<>(CarAction.class),
                        EnumSet.noneOf(CarAction.class),
                        "",
                        false,
                        true,
                        ActionRouter.ControlPause.NONE,
                        false,
                        true,
                        false,
                        true,
                        false,
                        false,
                        Collections.emptyMap(),
                        null,
                        car,
                        true,
                        true,
                        false,
                        false,
                        d2.nextLoggedMissingCarImage()));
        assertFalse(d3.emitMissingEvent());
        assertFalse(d3.nextLoggedMissingCarImage());
        assertEquals("carhash999", r3.getString("carImageHash"));
        assertEquals(1, r3.getInt("carImageChunks"));
    }
}
