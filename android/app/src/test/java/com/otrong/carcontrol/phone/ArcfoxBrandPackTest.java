package com.otrong.carcontrol.phone;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class ArcfoxBrandPackTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    private static JSONObject arcfoxJson() throws Exception {
        return new JSONObject(new String(Files.readAllBytes(brandPacksDir().resolve("arcfox.json")), StandardCharsets.UTF_8));
    }

    @Test public void verifiesSignedArcfoxV2AndV1UpgradePathHybridStatelessSlotsAndConfirmOverlay() throws Exception {
        BrandPack v1 = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("arcfox-v1.brandpack")));
        assertTrue(v1.hasVerifiedPayload());
        assertEquals("ARCFOX", v1.id());
        assertEquals(1, v1.version());

        byte[] signed = Files.readAllBytes(brandPacksDir().resolve("arcfox-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signed);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals("ARCFOX", pack.id());
        assertEquals("极狐", pack.name());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("3.4.37", pack.officialVersionName());
        assertEquals("com.bjev.arcfox", pack.packageName());
        assertEquals("com.arcfox.widget.RemoteControlWidgetProvider", pack.provider());
        assertEquals(334L, pack.officialVersion());
        assertEquals("380af38c43652169f3be47391324537c76c69437ee74184cb3b3c7881b0bbd95", pack.certificate());
        assertEquals("control_vehicle_widget", pack.layout());
        assertTrue(pack.matchesLayout("control_vehicle_widget"));
        assertFalse(pack.matchesLayout("control_vehicle_widget_small"));

        assertEquals("tv_vehicle_model", pack.vehicleName());
        assertEquals(List.of("iv_car_cover"), pack.vehicleImages());
        assertEquals("rl_initial", pack.login());
        assertEquals("", pack.total());
        assertEquals("tv_millage_info", pack.electric());
        assertEquals("tv_millage_info", pack.battery());
        assertEquals("tv_widget_feedback", pack.motion());
        assertTrue(pack.hostObservedTime());
        assertTrue(pack.times().isEmpty());
        assertEquals("", pack.time());

        // Official App trust checks vendor signing certificate without hard version lock.
        assertTrue(pack.evaluateOfficialState(true, true, 334L, "3.4.37").trusted());
        assertTrue(pack.evaluateOfficialState(true, true, 350L, "3.5.0").trusted());
        assertFalse(pack.evaluateOfficialState(true, false, 334L, "3.4.37").trusted());
        assertFalse(pack.evaluateOfficialState(false, false, 0L, "").trusted());

        var controls = pack.controls();
        assertNotNull(controls);
        assertTrue(controls.isIconButtons());
        assertFalse(controls.foregroundLaunch());
        assertTrue(controls.minutePrecision());
        assertEquals("widget_root_layout", controls.vehicleContainer());
        assertEquals(List.of("iv_widget_refresh"), controls.refreshViews());
        assertEquals(List.of("progress_widget_refresh", "tv_widget_feedback"), controls.loading());
        assertEquals("ic_widgets_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());

        assertFalse(controls.isStatelessTap(CarAction.LOCK));
        assertTrue(controls.isStatelessTap(CarAction.CLIMATE));
        assertTrue(controls.isStatelessTap(CarAction.WINDOW_OPEN));
        assertTrue(controls.isStatelessTap(CarAction.FIND));

        assertEquals(new BrandConfig.Slot("action_lock", "iv_action_lock", "", "", "tv_action_lock"),
                controls.slots().get(0));
        assertEquals(new BrandConfig.Slot("action_air", "iv_action_air", "", "", "tv_action_air"),
                controls.slots().get(1));
        assertEquals(new BrandConfig.Slot("action_window", "iv_action_window", "", "", "tv_action_window"),
                controls.slots().get(2));
        assertEquals(new BrandConfig.Slot("action_find", "iv_action_find", "", "", "tv_action_find"),
                controls.slots().get(3));

        var icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                icons.get("locked"));
        assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                icons.get("unlock"));
        assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", null),
                icons.get("ac"));
        assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                icons.get("window"));
        assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                icons.get("find"));

        var overlay = controls.confirmOverlay();
        assertNotNull(overlay);
        assertEquals("layout_confirm_overlay", overlay.container());
        assertEquals("tv_confirm_title", overlay.title());
        assertEquals("action_confirm_submit", overlay.accept());
        assertEquals("action_confirm_cancel", overlay.cancel());
        assertEquals(4_500L, overlay.timeoutMs());
        assertEquals(4_500L, controls.secondTapTimeoutMs());

        BrandConfig config = new BrandConfig(pack);
        assertEquals("layout_confirm_overlay", config.confirm);
        assertEquals("action_confirm_submit", config.accept);
        assertEquals("action_confirm_cancel", config.cancel);
        assertEquals("tv_confirm_title", config.confirmTitle);
        assertTrue(config.requiresSecondTap(CarAction.LOCK));
        assertTrue(config.requiresSecondTap(CarAction.CLIMATE));
        assertTrue(config.requiresSecondTap(CarAction.WINDOW_OPEN));
        assertTrue(config.requiresSecondTap(CarAction.FIND));
        assertFalse(config.requiresSecondTap(CarAction.TRUNK));
    }

    @Test public void readsRealAlphaT5CombinedTelemetryWithHostObservedTimestampAndBlocksPlaceholders() throws Exception {
        BrandPack pack = BrandPack.parse(arcfoxJson());
        long now = LocalDateTime.of(2026, 12, 21, 18, 47, 12).atZone(ZONE).toInstant().toEpochMilli();

        // Real-car αT5 telemetry format observed on owner's device ("我的αT5", "电量 97% 续航 347km")
        Map<String, String> texts = new HashMap<>();
        Set<String> visible = new HashSet<>(List.of("widget_root_layout"));
        texts.put("tv_vehicle_model", "我的αT5");
        texts.put("tv_millage_info", "电量 97% 续航 347km");
        texts.put("tv_widget_feedback", "--");

        VehicleStatus alphaT5 = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                now, ZONE, true);
        assertNull(alphaT5.totalKm());
        assertEquals(Integer.valueOf(347), alphaT5.electricKm());
        assertNull(alphaT5.fuelKm());
        assertEquals(Integer.valueOf(97), alphaT5.electricPercent());
        assertNull(alphaT5.fuelPercent());
        assertEquals("", alphaT5.motion());
        assertEquals(now, alphaT5.updatedAt());
        assertEquals("同步于 18:47", alphaT5.updatedLabel());
        assertEquals("", pack.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));

        // Non-breaking spaces and active feedback toast pill
        texts.put("tv_millage_info", "电量\u00a062%\u00a0\u00a0388公里");
        texts.put("tv_widget_feedback", "车锁已闭锁");
        VehicleStatus feedback = pack.read(k -> texts.getOrDefault(k, ""), visible::contains, names -> null,
                now, ZONE, true);
        assertEquals(Integer.valueOf(388), feedback.electricKm());
        assertEquals(Integer.valueOf(62), feedback.electricPercent());
        assertEquals("车锁已闭锁", feedback.motion());

        // In-progress feedback phrases trigger loading protection while completion toasts do not
        assertTrue(WidgetTree.isTimeLoadingText("正在解锁..."));
        assertTrue(WidgetTree.isTimeLoadingText("指令下发中"));
        assertTrue(WidgetTree.isTimeLoadingText("请求中，请稍候"));
        assertFalse(WidgetTree.isTimeLoadingText("车锁已闭锁"));
        assertFalse(WidgetTree.isTimeLoadingText("解锁成功"));

        // Post-confirm overlay settling or temporarily unclickable visible slots preserve mapped tiles as "loading"
        // instead of dropping mapped=[] ("请在手机配置极狐卡片"), while normal clickable unsupported slots are excluded.
        assertTrue(GalaxyWidgets.shouldPreserveExternalSlotAsLoading(true, false, false));
        assertTrue(GalaxyWidgets.shouldPreserveExternalSlotAsLoading(false, true, false));
        assertTrue(GalaxyWidgets.shouldPreserveExternalSlotAsLoading(false, false, true));
        assertFalse(GalaxyWidgets.shouldPreserveExternalSlotAsLoading(false, false, false));

        // Placeholder "--%  --km" must reject reading cleanly
        texts.put("tv_millage_info", "电量 --%  --km");
        texts.put("tv_widget_feedback", "");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
        assertEquals("energy_empty", pack.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));

        // Guest / initial overlay rl_initial visible -> blocked
        texts.put("tv_millage_info", "电量 97% 续航 347km");
        visible.add("rl_initial");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
        assertEquals("login_or_nocar_overlay", pack.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
        visible.remove("rl_initial");

        // Offline feedback blocks telemetry
        texts.put("tv_widget_feedback", "车辆离线");
        assertEquals(VehicleStatus.EMPTY, pack.read(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));
        assertEquals("status_unavailable", pack.diagnoseEmpty(k -> texts.getOrDefault(k, ""), visible::contains,
                names -> null, now, ZONE, true));

        // Embedded extractor rejects ambiguous multi-value strings
        assertNull(WidgetReadings.extractEmbeddedKilometers("续航 520km / 120km").kilometers());
        assertNull(WidgetReadings.extractEmbeddedPercent("电量 85% / 20%"));
        assertNull(WidgetReadings.extractEmbeddedKilometers("电量 --% --km").kilometers());
        assertNull(WidgetReadings.extractEmbeddedPercent("电量 --% --km"));
        assertEquals(Integer.valueOf(1024), WidgetReadings.extractEmbeddedKilometers("电量 98% 1,024km").kilometers());
    }

    @Test public void resolvesRealCarStatelessAndDirectionalTextLabelsAndValidatesConfirmOverlayTitles() throws Exception {
        BrandPack pack = BrandPack.parse(arcfoxJson());
        var controls = pack.controls();

        for (String unlockLabel : List.of("解锁", "开锁", "车辆解锁", " 解锁 ")) {
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
                    controls.matchTextLabel(unlockLabel));
        }
        for (String lockLabel : List.of("闭锁", "上锁", "锁车", "落锁", "关锁", "车辆上锁", "车辆闭锁")) {
            assertEquals(new WidgetIcons.Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
                    controls.matchTextLabel(lockLabel));
        }

        // Real-car αT5 displays direction-neutral "空调" and "车窗" labels on logged-in cards
        for (String acTap : List.of("空调", "开关空调", "切换空调")) {
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", null),
                    controls.matchTextLabel(acTap));
        }
        for (String winTap : List.of("车窗", "开关车窗", "切换车窗")) {
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", null),
                    controls.matchTextLabel(winTap));
        }

        // Directional labels remain supported if shown when active
        for (String acOpen : List.of("空调开", "开启空调", "开空调", "打开空调")) {
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
                    controls.matchTextLabel(acOpen));
        }
        for (String acClose : List.of("空调关", "关闭空调", "关空调")) {
            assertEquals(new WidgetIcons.Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
                    controls.matchTextLabel(acClose));
        }
        for (String winOpen : List.of("车窗开", "开启车窗", "打开车窗", "开窗", "车窗通风", "通风")) {
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN),
                    controls.matchTextLabel(winOpen));
        }
        for (String winClose : List.of("车窗关", "关闭车窗", "关窗")) {
            assertEquals(new WidgetIcons.Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE),
                    controls.matchTextLabel(winClose));
        }
        for (String findLabel : List.of("寻车", "闪灯鸣笛", "鸣笛寻车", "闪灯")) {
            assertEquals(new WidgetIcons.Match(CarAction.FIND, "", null),
                    controls.matchTextLabel(findLabel));
        }
        assertNull(controls.matchTextLabel("未知功能"));
        assertNull(controls.matchTextLabel(""));

        var overlay = controls.confirmOverlay();
        assertTrue(overlay.matchesTitle(CarAction.LOCK, "确定解锁车辆？"));
        assertTrue(overlay.matchesTitle(CarAction.LOCK, "确认闭锁车辆？"));
        assertTrue(overlay.matchesTitle(CarAction.CLIMATE, "确定开启空调？"));
        assertTrue(overlay.matchesTitle(CarAction.WINDOW_OPEN, "确认打开车窗？"));
        assertTrue(overlay.matchesTitle(CarAction.FIND, "确定执行闪灯鸣笛寻车？"));

        // Action-neutral confirmation prompt is allowed when it contains no competing action keywords
        assertTrue(overlay.matchesTitle(CarAction.CLIMATE, "确定执行该远程操作吗？"));

        // Cross-action race condition protection: reject if title matches another action's keywords
        assertFalse(overlay.matchesTitle(CarAction.CLIMATE, "确定解锁车辆？"));
        assertFalse(overlay.matchesTitle(CarAction.WINDOW_OPEN, "确定开启空调？"));
        assertFalse(overlay.matchesTitle(CarAction.LOCK, "确认关闭车窗？"));
        assertFalse(overlay.matchesTitle(CarAction.FIND, "确定闭锁车辆？"));
        assertFalse(overlay.matchesTitle(CarAction.LOCK, "   "));
        assertFalse(overlay.matchesTitle(null, "确定解锁车辆？"));

        // Custom overlay confirmation window (4500ms)
        LiAuto.Confirmation lateWindow = new LiAuto.Confirmation(1_000L, controls.secondTapTimeoutMs());
        assertTrue(lateWindow.consume(4_800L, true));
        assertFalse(lateWindow.consume(4_900L, true));

        LiAuto.Confirmation expiredWindow = new LiAuto.Confirmation(1_000L, controls.secondTapTimeoutMs());
        assertFalse(expiredWindow.consume(5_500L, true));

        // Schema validation guards
        JSONObject missingSlotLabel = arcfoxJson();
        var slotsArr = missingSlotLabel.getJSONObject("controls").getJSONArray("slots");
        for (int i = 0; i < slotsArr.length(); i++) {
            slotsArr.getJSONObject(i).remove("label");
        }
        assertThrows(JSONException.class, () -> BrandPack.parse(missingSlotLabel));

        JSONObject badOverlayTimeout = arcfoxJson();
        badOverlayTimeout.getJSONObject("controls").getJSONObject("confirmOverlay").put("timeoutMs", 9_500L);
        assertThrows(JSONException.class, () -> BrandPack.parse(badOverlayTimeout));

        JSONObject undeclaredOverlayAction = arcfoxJson();
        undeclaredOverlayAction.getJSONObject("controls").getJSONObject("confirmOverlay")
                .getJSONObject("titleKeywords").put("trunk", new org.json.JSONArray().put("后备箱"));
        assertThrows(JSONException.class, () -> BrandPack.parse(undeclaredOverlayAction));
    }

    @Test public void supportsArcfoxFourSlotStatelessControlsMiHomeVoiceAndQuickSettingsTiles() throws Exception {
        BrandConfig arcfox = new BrandConfig(BrandPack.parse(arcfoxJson()));
        assertEquals(BrandConfig.ARCFOX_NAMESPACE, arcfox.namespace);
        assertTrue(BrandConfig.knownVoiceNamespace(arcfox.namespace));
        assertTrue(MiHomeVoice.supported(arcfox.namespace));
        assertEquals(11, MiHomeVoice.commands(arcfox.namespace).length);

        MiHomeVoice miHome = new MiHomeVoice();
        for (String code : List.of("TEST", "LOCK_TOGGLE", "LOCK", "UNLOCK",
                "CLIMATE", "CLIMATE_OPEN", "CLIMATE_CLOSE",
                "WINDOW_TOGGLE", "WINDOW_OPEN", "WINDOW_CLOSE", "FIND")) {
            var proposal = miHome.parse(arcfox, new VoiceAdapter.Notice(
                    MiHomeVoice.PACKAGE, code, 1_000L, "ARCFOX_EXTERNAL:" + code, null, null));
            assertNotNull(code, proposal);
        }
        assertNull(miHome.parse(arcfox, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "x", 1_000L, "ARCFOX_EXTERNAL:TRUNK", null, null)));

        var oppoConfirm = new OppoVoiceAdapter().parse(arcfox, new VoiceAdapter.Notice(
                OppoVoiceAdapter.PACKAGE, "o1", 1_000L, "ARCFOX_EXTERNAL:OPEN_CONFIRMATION", null, null));
        assertNotNull(oppoConfirm);
        assertEquals(VoiceAdapter.Kind.OPEN_CONFIRMATION, oppoConfirm.kind());

        // Simulate real-car αT5 4/4 mapped controls: lock (UNLOCK), climate (stateless "空调"), window_open (stateless "车窗"), find
        int cardId = 77;
        Map<CarAction, BrandAdapter.Control> realCarControls = Map.of(
                CarAction.LOCK, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "action_lock", "fp_lock", "解锁", "",
                        ControlDirection.UNLOCK, null, 1_000L), ""),
                CarAction.CLIMATE, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "action_air", "fp_air", "空调", "",
                        null, null, 1_000L), "", "", "", null, true),
                CarAction.WINDOW_OPEN, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "action_window", "fp_win", "车窗", "",
                        null, null, 1_000L), "", "", "", null, true),
                CarAction.FIND, new BrandAdapter.Control(new BrandAdapter.Target(
                        BrandConfig.Brand.EXTERNAL, cardId, 1L, "action_find", "fp_find", "寻车", "",
                        null, null, 1_000L), "", "", "", null, true)
        );

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                arcfox, cardId, true, Set.of("action_lock", "action_air", "action_window", "action_find"), realCarControls);
        assertEquals(MiHomeCommandList.CardState.READABLE, snapshot.state());
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "ARCFOX_EXTERNAL:UNLOCK".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "ARCFOX_EXTERNAL:CLIMATE".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "ARCFOX_EXTERNAL:WINDOW_TOGGLE".equals(r.code()) && "已配置".equals(r.status())));
        assertTrue(snapshot.rows().stream().anyMatch(
                r -> "ARCFOX_EXTERNAL:FIND".equals(r.code()) && "已配置".equals(r.status())));

        // Stateless "空调" and "车窗" tiles are ready (INACTIVE, clickable) instead of UNAVAILABLE even with switchStateCheck=true
        var acTile = QuickSettingsTilePolicy.evaluate(CarAction.CLIMATE, true, realCarControls.get(CarAction.CLIMATE), true);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, acTile.state());
        assertTrue(acTile.requiresUnlock());
        var winTile = QuickSettingsTilePolicy.evaluate(CarAction.WINDOW_OPEN, true, realCarControls.get(CarAction.WINDOW_OPEN), true);
        assertEquals(QuickSettingsTilePolicy.TileState.INACTIVE, winTile.state());
        assertTrue(winTile.requiresUnlock());
        var lockTile = QuickSettingsTilePolicy.evaluate(CarAction.LOCK, true, realCarControls.get(CarAction.LOCK), true);
        assertEquals(QuickSettingsTilePolicy.TileState.ACTIVE, lockTile.state());
    }

    @Test public void allowsSecondTapConfirmOverlayWithoutForegroundLaunchAndSuppressesTransientWaitWarnings() throws Exception {
        BrandPack arcfoxPack = BrandPack.parse(arcfoxJson());
        BrandConfig arcfox = new BrandConfig(arcfoxPack);
        assertFalse(arcfox.controls.foregroundLaunch());

        // Real-car Alpha S5 ("我的新阿尔法S5", "电量 91% 续航 606km") telemetry reading
        long now = LocalDateTime.of(2026, 12, 22, 9, 6, 28).atZone(ZONE).toInstant().toEpochMilli();
        Map<String, String> texts = Map.of(
                "tv_vehicle_model", "我的新阿尔法S5",
                "tv_millage_info", "电量 91% 续航 606km",
                "tv_widget_feedback", ""
        );
        VehicleStatus alphaS5 = arcfoxPack.read(k -> texts.getOrDefault(k, ""),
                "widget_root_layout"::equals, names -> null, now, ZONE, true);
        assertEquals(Integer.valueOf(606), alphaS5.electricKm());
        assertEquals(Integer.valueOf(91), alphaS5.electricPercent());

        // Regression for 09:06:28 immediate failure on OPPO Watch X3:
        // Arcfox (and Li Auto) have foregroundLaunch=false in pack controls, so second-tap confirmOverlay
        // completion MUST succeed when user leaves foregroundLaunchEnabled=false, even with screen off / locked.
        assertTrue(ActionRouter.canCompleteSecondTap(
                true, true, true, arcfox.controls.foregroundLaunch(), false, false, true));
        assertTrue(ActionRouter.canCompleteSecondTap(
                true, true, true, arcfox.controls.foregroundLaunch(), false, true, false));
        // Opt-in foregroundLaunch=true also succeeds
        assertTrue(ActionRouter.canCompleteSecondTap(
                true, true, true, arcfox.controls.foregroundLaunch(), true, false, true));
        // Disarmed or disconnected wear session still blocks second tap safely
        assertFalse(ActionRouter.canCompleteSecondTap(
                true, false, true, arcfox.controls.foregroundLaunch(), false, true, false));
        assertFalse(ActionRouter.canCompleteSecondTap(
                true, true, false, arcfox.controls.foregroundLaunch(), false, true, false));
        // A brand that explicitly requires foregroundLaunch=true blocks when toggle is disabled
        assertFalse(ActionRouter.canCompleteSecondTap(
                true, true, true, true, false, true, false));

        // Newly visible confirmOverlay buttons transitioning from GONE (0x0) force a layoutForScan pass
        assertTrue(WidgetTree.viewNeedsLayoutBounds(0, 0, false));
        assertTrue(WidgetTree.viewNeedsLayoutBounds(120, 0, false));
        assertTrue(WidgetTree.viewNeedsLayoutBounds(120, 32, true));
        assertFalse(WidgetTree.viewNeedsLayoutBounds(120, 32, false));

        // While layout_confirm_overlay is visible before :widget_system dismisses it asynchronously,
        // WAITING_FOR_WIDGET ("等待官方卡片更新") must not spam "车锁暂不可用" / "车窗暂不可用" warnings.
        assertTrue(ControlPolicy.isTransientWidgetBlock("", GalaxyWidgets.WAITING_FOR_WIDGET_REASON));
    }
}
