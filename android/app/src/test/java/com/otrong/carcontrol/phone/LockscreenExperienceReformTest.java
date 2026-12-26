package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Java 8 compatible unit tests covering P0-1..P0-4 and P1-1..P1-3 of the lockscreen experience
 * evaluation and reform plan.
 */
public final class LockscreenExperienceReformTest {

    private static JSONObject baseIconControlsJson() throws JSONException {
        return new JSONObject()
                .put("profile", "icon_buttons")
                .put("vehicleContainer", "layout_vehicle")
                .put("refresh", "btn_refresh")
                .put("iconPrefix", "ic_ctrl_")
                .put("timePrecision", "minute")
                .put("slots", new JSONArray()
                        .put(new JSONObject().put("container", "slot_1").put("icon", "img_1").put("progress", "prog_1"))
                        .put(new JSONObject().put("container", "slot_2").put("icon", "img_2").put("progress", "prog_2"))
                        .put(new JSONObject().put("container", "slot_3").put("icon", "img_3").put("progress", "prog_3")))
                .put("actions", new JSONArray()
                        .put(new JSONObject()
                                .put("id", "lock")
                                .put("label", "车锁")
                                .put("unlock", new JSONArray().put("locked"))
                                .put("lock", new JSONArray().put("unlocked")))
                        .put(new JSONObject()
                                .put("id", "climate")
                                .put("label", "空调")
                                .put("open", new JSONArray().put("ac_off"))
                                .put("close", new JSONArray().put("ac_on")))
                        .put(new JSONObject()
                                .put("id", "trunk")
                                .put("label", "后备箱")
                                .put("open", new JSONArray().put("trunk_closed"))
                                .put("close", new JSONArray().put("trunk_open"))));
    }

    @Test public void p0_1_negotiatesCancelAckAndDistinguishesCancelledAlreadyDispatchedAndExpired() throws Exception {
        JSONObject standardHello = BandMessage.helloReply("h_1", "0.10.8");
        standardHello.getJSONArray("features")
                .put(BandMessage.COMPACT_EXECUTE_ACK)
                .put(BandMessage.WAITING_UNLOCK_FEATURE)
                .put(BandMessage.CANCEL_ACK_FEATURE);
        JSONObject blueOsHello = GarageApp.applyBlueOsHelloFields(
                BandMessage.helloReply("h_2", "0.10.8"), null, new JSONObject(), false);
        assertTrue(hasFeature(standardHello.getJSONArray("features"), BandMessage.CANCEL_ACK_FEATURE));
        assertTrue(hasFeature(blueOsHello.getJSONArray("features"), BandMessage.CANCEL_ACK_FEATURE));

        JSONObject cancelReqJson = new JSONObject()
                .put("v", 1)
                .put("id", "cancel_req_01")
                .put("type", "cancel")
                .put("token", BandMessage.LOCKED_QUEUE_CANCEL_TOKEN)
                .put("ack", true);
        BandMessage cancelMsg = BandMessage.decode(cancelReqJson.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(cancelMsg);
        assertTrue(cancelMsg.wantsCancelAck());

        // Verify remainingMs & queueId encoding on waiting_unlock executeAck
        JSONObject waitingAck = BandMessage.executeAck(
                "exec_01", BandMessage.WAITING_UNLOCK_FEATURE, "等待手机解锁", 30_000L, 7L);
        assertEquals(30_000L, waitingAck.getLong("remainingMs"));
        assertEquals(7L, waitingAck.getLong("queueId"));

        // Case 1: Active pending slot -> CANCELLED
        LockedActionQueue queue = new LockedActionQueue();
        LockedActionQueue.QueuedContinuation s1 = queue.enqueue(
                "CHERY", "veh-1", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 1_000L);
        assertEquals(30_000L, s1.remainingMillis(1_000L));
        assertEquals(15_000L, s1.remainingMillis(16_000L));

        LockedActionQueue.CancelOutcome c1 = queue.cancelForWear(s1.id(), 5_000L);
        assertEquals(LockedActionQueue.CancelStatus.CANCELLED, c1.status());
        assertEquals("cancelled", c1.wearReplyStatus());
        assertNull(queue.peek(5_001L));

        // Case 2: Already unlocked & dispatched -> ALREADY_DISPATCHED (cannot retract)
        LockedActionQueue.QueuedContinuation s2 = queue.enqueue(
                "CHERY", "veh-1", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.CLIMATE, ControlDirection.OPEN, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 10_000L);
        LockedActionQueue.PollOutcome polled = queue.pollOnUnlock(12_000L, "CHERY", "veh-1", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, polled.status());
        queue.markDispatched(s2.id());

        LockedActionQueue.CancelOutcome c2 = queue.cancelForWear(s2.id(), 13_000L);
        assertEquals(LockedActionQueue.CancelStatus.ALREADY_DISPATCHED, c2.status());
        assertEquals("already_dispatched", c2.wearReplyStatus());
        assertTrue(c2.wearReplyMessage().contains("无法撤回"));

        // Case 3: Expired -> EXPIRED
        LockedActionQueue.QueuedContinuation s3 = queue.enqueue(
                "CHERY", "veh-1", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 20_000L);
        LockedActionQueue.CancelOutcome c3 = queue.cancelForWear(s3.id(), 55_000L);
        assertEquals(LockedActionQueue.CancelStatus.EXPIRED, c3.status());
        assertEquals("expired", c3.wearReplyStatus());
    }

    @Test public void p0_2_postClick180msRelockUsesLaunchOnlyStageAndNeverClicksWidgetTwice() {
        LockedActionQueue queue = new LockedActionQueue();
        int widgetClickCount = 0;

        // Step 1: Phone was unlocked at t=1000ms -> official widget button clicked once
        widgetClickCount++;

        // Step 2: Within 180ms before official homepage launches, phone re-locks -> enqueueLaunchOnly
        LockedActionQueue.QueuedContinuation launchOnly = queue.enqueueLaunchOnly(
                "CHERY", "veh-tiggo", "com.digitalmall.chery", "奇瑞汽车",
                CarAction.LOCK, false, false, 1_120L);
        assertNotNull(launchOnly);
        assertEquals(LockedActionQueue.ContinuationStage.CLICKED_PENDING_LAUNCH, launchOnly.stage());
        assertFalse("Launch-only continuation must NEVER click widget again", launchOnly.shouldClickWidget());

        // Step 3: User unlocks phone again at t=4000ms -> resumes to open official page only (0 extra clicks)
        LockedActionQueue.PollOutcome resumed = queue.pollOnUnlock(4_000L, "CHERY", "veh-tiggo", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, resumed.status());
        assertFalse(resumed.continuation().shouldClickWidget());
        if (resumed.continuation().shouldClickWidget()) {
            widgetClickCount++;
        }
        assertEquals("Single-tap action across 180ms re-lock + unlock must click at most once",
                1, widgetClickCount);
    }

    @Test public void p0_3_separatesWaitingUnlockFromDispatchedInCoreAndMiHomeWhilePreservingLegacyWearWire() {
        assertEquals(MiHomeVoiceStatus.ControlStage.WAITING_UNLOCK,
                ActionRouter.mapMiHomeControlStage(BandMessage.WAITING_UNLOCK_FEATURE));
        assertEquals("待手机解锁", MiHomeVoiceStatus.ControlStage.WAITING_UNLOCK.label);

        assertEquals(MiHomeVoiceStatus.ControlStage.AWAITING_CONFIRM,
                ActionRouter.mapMiHomeControlStage("awaiting_confirm"));
        assertEquals("待车主确认", MiHomeVoiceStatus.ControlStage.AWAITING_CONFIRM.label);

        assertEquals(MiHomeVoiceStatus.ControlStage.DISPATCHED,
                ActionRouter.mapMiHomeControlStage("dispatched"));
        assertEquals(MiHomeVoiceStatus.ControlStage.READ_BACK,
                ActionRouter.mapMiHomeControlStage("verified"));

        // Legacy wear client (supportsWaitingUnlock=false) converts waiting_unlock -> dispatched ONLY at wire reply
        assertEquals("dispatched",
                ActionRouter.toLegacyWearExecuteReplyState(false, BandMessage.WAITING_UNLOCK_FEATURE));
        assertEquals(BandMessage.WAITING_UNLOCK_FEATURE,
                ActionRouter.toLegacyWearExecuteReplyState(true, BandMessage.WAITING_UNLOCK_FEATURE));
    }

    @Test public void p0_4_distinguishesUserCancelSystemBlockAndRelayTimeoutAndLocksCallbacksBySlotId() throws Exception {
        LockedActionQueue queue = new LockedActionQueue();

        // 1. Active user cancel on keyguard prompt immediately clears sensitive L2 door unlock
        LockedActionQueue.QueuedContinuation sCancel = queue.enqueue(
                "VENUCIA", "veh-v1", "com.venucia.app", "启辰",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 1_000L);
        assertNotNull(queue.onRelayInterrupted(
                LockedActionQueue.RelayInterruption.USER_CANCELLED, sCancel.id(), 3_000L));
        assertNull("User-cancelled relay must discard queued command immediately", queue.peek(3_001L));
        assertEquals(LockedActionQueue.PollStatus.NONE,
                queue.pollOnUnlock(5_000L, "VENUCIA", "veh-v1", true).status());

        // 2. Relay timeout (12s) on sensitive L2 door unlock blocks passive casual unlock,
        //    requiring explicit confirmation while allowing explicit "解锁并继续" notification tap
        LockedActionQueue.QueuedContinuation sTimeout = queue.enqueue(
                "VENUCIA", "veh-v1", "com.venucia.app", "启辰",
                CarAction.LOCK, ControlDirection.UNLOCK, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 10_000L);
        LockedActionQueue.QueuedContinuation marked = queue.onRelayInterrupted(
                LockedActionQueue.RelayInterruption.RELAY_TIMEOUT, sTimeout.id(), 22_000L);
        assertNotNull(marked);
        assertTrue(marked.explicitContinueRequired());

        // Casual ordinary phone unlock (explicitContinueFromNotice=false) transitions to AWAITING_POST_UNLOCK_CONFIRM
        LockedActionQueue.PollOutcome casualUnlock = queue.pollOnUnlock(
                25_000L, "VENUCIA", "veh-v1", true, 0L, false);
        assertEquals(LockedActionQueue.PollStatus.AWAITING_POST_UNLOCK_CONFIRM, casualUnlock.status());

        // Stale confirm/cancel with wrong slotId must NEVER consume or cancel the active slot
        assertEquals(LockedActionQueue.PollStatus.NONE,
                queue.confirmPostUnlock(999L, 26_000L, "VENUCIA", "veh-v1", true).status());
        assertNull(queue.cancelIfMatches(999L));
        assertNotNull(queue.peek(26_000L));

        // Matching slotId confirmation consumes once and second tap is a safe no-op
        LockedActionQueue.PollOutcome exactConfirm = queue.confirmPostUnlock(
                sTimeout.id(), 27_000L, "VENUCIA", "veh-v1", true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, exactConfirm.status());
        assertEquals(LockedActionQueue.PollStatus.NONE,
                queue.confirmPostUnlock(sTimeout.id(), 27_100L, "VENUCIA", "veh-v1", true).status());

        // 3. Explicit "解锁并继续" notification tap resumes L2 directly after system block
        LockedActionQueue.QueuedContinuation sBlocked = queue.enqueue(
                "VENUCIA", "veh-v1", "com.venucia.app", "启辰",
                CarAction.WINDOW_OPEN, ControlDirection.OPEN, false,
                LockedActionQueue.HighRiskMode.CONFIRM_AFTER_UNLOCK, 30_000L);
        queue.onRelayInterrupted(LockedActionQueue.RelayInterruption.SYSTEM_BLOCKED, sBlocked.id(), 31_000L);
        LockedActionQueue.PollOutcome explicitTap = queue.pollOnUnlock(
                35_000L, "VENUCIA", "veh-v1", true, sBlocked.id(), true);
        assertEquals(LockedActionQueue.PollStatus.READY_TO_RESUME, explicitTap.status());

        // 4. Static Java 8 source guard: postPostUnlockConfirmNotice must use Activity PendingIntent (no broadcast trampoline)
        String routerSrc = readSourceFile("ActionRouter.java");
        int noticeIdx = routerSrc.indexOf("private boolean postPostUnlockConfirmNotice(");
        assertTrue(noticeIdx > 0);
        String noticeBody = routerSrc.substring(noticeIdx, Math.min(routerSrc.length(), noticeIdx + 1600));
        assertTrue("L3 post-unlock confirm must use direct Activity PendingIntent",
                noticeBody.contains("buildRelayActivityPendingIntent("));
        assertFalse("L3 post-unlock confirm must not use broadcast trampoline ACTION_CONFIRM_QUEUED",
                noticeBody.contains("ACTION_CONFIRM_QUEUED"));
        assertTrue("Locked queue notice action helper must setAuthenticationRequired(true) on API 31+",
                routerSrc.contains("setAuthenticationRequired(true)"));
    }

    @Test public void p1_1_unifiedDirectionalForegroundResolverSeparatesMustLaunchFromAllowedSwitch() throws Exception {
        JSONObject packJson = loadBrandPackJson("byd.json");
        packJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray()
                        .put("lock:lock")
                        .put("trunk"));
        BrandConfig brand = new BrandConfig(BrandPack.parse(packJson));

        LiAuto.Profile statefulMixed = LiAuto.Profile.parse(
                baseIconControlsJson()
                        .put("foregroundLaunch", false)
                        .put("foregroundLaunchActions", new JSONArray().put("lock:unlock").put("trunk")),
                1,
                VehicleType.CAR);
        assertTrue(statefulMixed.hasActionLevelForegroundRules());
        assertTrue(statefulMixed.hasDirectionalForegroundRule(CarAction.LOCK));
        assertTrue(statefulMixed.requiresForegroundForAction(CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(statefulMixed.requiresForegroundForAction(CarAction.LOCK, ControlDirection.LOCK));

        assertTrue(brand.controls.hasActionLevelForegroundRules());
        assertTrue(brand.controls.hasDirectionalForegroundRule(CarAction.LOCK));
        assertTrue(brand.controls.requiresForegroundForAction(CarAction.LOCK, ControlDirection.LOCK));
        assertFalse(brand.controls.requiresForegroundForAction(CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertFalse(brand.controls.requiresForegroundForAction(CarAction.CLIMATE, ControlDirection.OPEN));
        assertTrue(brand.controls.requiresForegroundForAction(CarAction.TRUNK, ControlDirection.OPEN));

        // When user enables "允许跳转官方 App 执行" (userSwitch=true):
        // - lock:LOCK and trunk launch foreground
        // - unlock:UNLOCK and climate:OPEN remain pure silent background!
        ForegroundLaunchPolicy.ExecutionDecision lockDec =
                ForegroundLaunchPolicy.resolveExecution(brand, CarAction.LOCK, ControlDirection.LOCK, true);
        assertTrue(lockDec.declaredForeground());
        assertTrue(lockDec.effectiveForegroundLaunch());
        assertFalse(lockDec.unnecessaryUserForegroundOverride());

        ForegroundLaunchPolicy.ExecutionDecision unlockDec =
                ForegroundLaunchPolicy.resolveExecution(brand, CarAction.UNLOCK, ControlDirection.UNLOCK, true);
        assertFalse(unlockDec.declaredForeground());
        assertFalse(unlockDec.effectiveForegroundLaunch());

        ForegroundLaunchPolicy.ExecutionDecision climateDec =
                ForegroundLaunchPolicy.resolveExecution(brand, CarAction.CLIMATE, ControlDirection.OPEN, true);
        assertFalse(climateDec.declaredForeground());
        assertFalse(climateDec.effectiveForegroundLaunch());

        // LockscreenExpectationAndSelfTest shares the exact same directional resolution
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.RELAY_UNLOCK,
                LockscreenExpectationAndSelfTest.resolveActionTier(brand, CarAction.LOCK, ControlDirection.LOCK, false));
        assertEquals(LockscreenExpectationAndSelfTest.BehaviorTier.SILENT_BACKGROUND,
                LockscreenExpectationAndSelfTest.resolveActionTier(brand, CarAction.UNLOCK, ControlDirection.UNLOCK, false));

        // Generic Bluetooth Key requires BOTH lock & unlock to be background-capable:
        // lock:lock requires foreground -> ineligible; trunk-only foreground -> eligible even when switch=true!
        assertEquals(GenericKeyEligibility.LockMode.NONE, GenericKeyEligibility.lockMode(brand));

        JSONObject trunkOnlyPackJson = loadBrandPackJson("byd.json");
        trunkOnlyPackJson.getJSONObject("controls")
                .put("foregroundLaunch", false)
                .put("foregroundLaunchActions", new JSONArray().put("trunk"));
        BrandConfig trunkOnlyBrand = new BrandConfig(BrandPack.parse(trunkOnlyPackJson));
        assertEquals(GenericKeyEligibility.LockMode.SEPARATE_BUTTONS, GenericKeyEligibility.lockMode(trunkOnlyBrand));
        assertFalse("Enabling foreground permission for trunk must not block background BLE lock/unlock",
                GenericKeyEligibility.blockedByForegroundLaunch(trunkOnlyBrand, true));

        // Invalid directional rule is rejected cleanly
        try {
            LiAuto.Profile.parse(baseIconControlsJson()
                    .put("foregroundLaunchActions", new JSONArray().put("lock:open")), 1, VehicleType.CAR);
            fail("Expected JSONException for invalid direction on lock");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("lock:open"));
        }
    }

    @Test public void p1_2_clickTargetClassificationProtectsDeepLinksAndPreApi31UnknownIntents() {
        // API < 31 cannot inspect PendingIntent.isActivity() -> must return UNKNOWN (not false BACKGROUND_COMPONENT)
        assertEquals(ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN,
                ForegroundLaunchPolicy.classifyPendingIntentTarget(Boolean.FALSE, 30));
        assertEquals(ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN,
                ForegroundLaunchPolicy.classifyPendingIntentTarget(null, 34));
        assertEquals(ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY,
                ForegroundLaunchPolicy.classifyPendingIntentTarget(Boolean.TRUE, 31));
        assertEquals(ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT,
                ForegroundLaunchPolicy.classifyPendingIntentTarget(Boolean.FALSE, 31));

        // Only verified BACKGROUND_COMPONENT supplements home-page launcher intent (never overwrites deep links or UNKNOWN)
        assertTrue(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                true, true, false, ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                true, true, false, ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));
        assertFalse(ForegroundLaunchPolicy.shouldSupplementLauncherIntent(
                true, true, false, ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN));

        assertTrue(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(
                true, "dispatched", ForegroundLaunchPolicy.ClickTargetKind.BACKGROUND_COMPONENT));
        assertFalse(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(
                true, "dispatched", ForegroundLaunchPolicy.ClickTargetKind.DIRECT_ACTIVITY));
        assertFalse(ForegroundLaunchPolicy.shouldCollapseAndLaunchFromQuickTile(
                true, "dispatched", ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN));
    }

    @Test public void p1_3_strictReadBackRequiresSameVehicleNonRegressedTimeAndTargetDirectionMatch() {
        BrandAdapter.Target initialLockTarget = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 5L, "slot_lock", "fp_unlocked", "闭锁",
                WidgetTree.UNLOCKED, ControlDirection.LOCK, null, 1L);
        ActionRouter.Dispatch sent = new ActionRouter.Dispatch(
                11, 5L, 100_000L, CarAction.LOCK, "slot_lock", initialLockTarget.key(),
                null, null, null, ControlDirection.LOCK, null,
                true, false, "未锁车", "veh-01", 95_000L);

        // 1. Loading/spinner icon & title changed, but direction is STILL LOCK -> REFRESHED_PENDING_VERIFY (not verified!)
        BrandAdapter.Control loadingRedraw = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 6L, "slot_lock", "fp_loading_spinner", "处理中",
                WidgetTree.UNLOCKED, ControlDirection.LOCK, null, 1L), "");
        assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                ActionRouter.evaluateReadBack(loadingRedraw, sent, "veh-01", 95_000L, "指令发送中", true));

        // 2. Switched active vehicle -> VEHICLE_MISMATCH
        BrandAdapter.Control flippedWrongCar = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 7L, "slot_lock", "fp_locked", "解锁",
                WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 1L), "");
        assertEquals(ActionRouter.ReadBackVerdict.VEHICLE_MISMATCH,
                ActionRouter.evaluateReadBack(flippedWrongCar, sent, "veh-02", 101_000L, "已锁车", true));

        // 3. Same vehicle, non-regressed reading, and direction genuinely flipped LOCK -> UNLOCK -> VERIFIED_TARGET_STATE
        BrandAdapter.Control flippedSameCar = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 7L, "slot_lock", "fp_locked", "解锁",
                WidgetTree.LOCKED, ControlDirection.UNLOCK, null, 1L), "");
        assertEquals(ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                ActionRouter.evaluateReadBack(flippedSameCar, sent, "veh-01", 101_000L, "已锁车", true));

        // 4. Stateless tap action (FIND, direction=null) redraws icon -> REFRESHED_PENDING_VERIFY (never false completion)
        BrandAdapter.Target initialFind = new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 5L, "slot_find", "fp_find_1", "寻车", "", null, null, 1L);
        ActionRouter.Dispatch findSent = new ActionRouter.Dispatch(
                11, 5L, 100_000L, CarAction.FIND, "slot_find", initialFind.key(),
                null, null, null, null, null,
                true, false, "已锁车", "veh-01", 95_000L);
        BrandAdapter.Control findRedrawn = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 6L, "slot_find", "fp_find_2", "寻车中", "", null, null, 1L),
                "", "", "", null, true);
        assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                ActionRouter.evaluateReadBack(findRedrawn, findSent, "veh-01", 101_000L, "已锁车", true));

        // 5. Separate lock button (direction stays LOCK) verifies ONLY when reading timestamp advances AND motion is locked
        BrandAdapter.Control separateLockBtn = new BrandAdapter.Control(new BrandAdapter.Target(
                BrandConfig.Brand.EXTERNAL, 11, 6L, "slot_lock", "fp_sep_lock", "闭锁",
                "", ControlDirection.LOCK, null, 1L), "");
        assertEquals(ActionRouter.ReadBackVerdict.REFRESHED_PENDING_VERIFY,
                ActionRouter.evaluateReadBack(separateLockBtn, sent, "veh-01", 95_000L, "已锁车", true));
        assertEquals(ActionRouter.ReadBackVerdict.VERIFIED_TARGET_STATE,
                ActionRouter.evaluateReadBack(separateLockBtn, sent, "veh-01", 102_000L, "已锁车 · 车窗已关", true));
    }

    private static boolean hasFeature(JSONArray features, String target) throws JSONException {
        for (int i = 0; i < features.length(); i++) {
            if (target.equals(features.getString(i))) return true;
        }
        return false;
    }

    private static JSONObject loadBrandPackJson(String fileName) throws Exception {
        List<Path> candidates = Arrays.asList(
                Paths.get("..", "..", "brand-packs", fileName),
                Paths.get("..", "brand-packs", fileName),
                Paths.get("brand-packs", fileName));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return new JSONObject(new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8));
            }
        }
        throw new IllegalStateException("Unable to locate brand pack: " + fileName);
    }

    private static String readSourceFile(String fileName) throws Exception {
        List<Path> candidates = Arrays.asList(
                Paths.get("src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName),
                Paths.get("android", "app", "src", "main", "java", "com", "otrong", "carcontrol", "phone", fileName));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("Unable to locate source file: " + fileName);
    }
}
