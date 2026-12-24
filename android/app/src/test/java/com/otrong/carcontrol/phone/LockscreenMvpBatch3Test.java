package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public final class LockscreenMvpBatch3Test {
    @Test public void preservesGalaxyDefaultKeyNoticeRuleAndSupportsCustomBrandRules() throws JSONException {
        OfficialKeyNotifications galaxy = new OfficialKeyNotifications();
        assertEquals("银河", galaxy.rule().brandLabel());
        assertEquals(BrandConfig.GALAXY.packageName, galaxy.rule().packageName());
        assertEquals("未读到银河通知", galaxy.status());
        assertEquals(ControlDirection.LOCK, galaxy.rule().idDirection("notif_tv_lock"));
        assertEquals(ControlDirection.UNLOCK, galaxy.rule().idDirection("notif_tv_unlock"));
        assertTrue(galaxy.rule().rejectActivityPendingIntents());

        JSONObject customJson = new JSONObject()
                .put("connectedViews", new JSONArray().put("key_status_connected"))
                .put("disconnectedViews", new JSONArray().put("key_status_disconnected"))
                .put("lockViews", new JSONArray().put("btn_key_lock"))
                .put("unlockViews", new JSONArray().put("btn_key_unlock"))
                .put("keyHints", new JSONArray().put("无感车钥匙").put("Smart Key"));
        OfficialKeyNotifications.KeyNoticeRule customRule =
                OfficialKeyNotifications.KeyNoticeRule.parseJson("深蓝", "deepal.com.cn.app", customJson);
        assertEquals("深蓝", customRule.brandLabel());
        assertEquals("deepal.com.cn.app", customRule.packageName());
        assertEquals(ControlDirection.LOCK, OfficialKeyNotifications.viewDirection(customRule, "btn_key_lock", ""));
        assertEquals(ControlDirection.UNLOCK, OfficialKeyNotifications.viewDirection(customRule, "btn_key_unlock", ""));
        assertNull(OfficialKeyNotifications.viewDirection(customRule, "btn_key_lock", "解锁"));
        assertTrue(customRule.matchesKeyHint("smart key connected", "smartkeyconnected"));
        assertTrue(customRule.matchesKeyHint("无感车钥匙已连接", "无感车钥匙已连接"));

        // Switching rule clears stale notices from previous brand
        galaxy.putNoticeForTest("k1", new OfficialKeyNotifications.KeyNotice(null, null, true, "", 1_000L));
        assertTrue(galaxy.ready());
        galaxy.setRule(customRule);
        assertFalse(galaxy.ready());
        assertEquals("未读到深蓝通知", galaxy.status());
    }

    @Test public void rejectsConflictingKeyNoticeViewIdsAndBlocksActivityPendingIntents() {
        JSONObject conflict = new JSONObject();
        try {
            conflict.put("lockViews", new JSONArray().put("btn_same"));
            conflict.put("unlockViews", new JSONArray().put("btn_same"));
            OfficialKeyNotifications.KeyNoticeRule.parseJson("测试", "com.example.car", conflict);
            fail("Expected JSONException on conflicting lock/unlock view IDs");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("btn_same"));
        }

        // Activity PendingIntents must NEVER be accepted as silent lockscreen notification buttons
        assertFalse(OfficialKeyNotifications.isAllowedBackgroundActionIntent(Boolean.TRUE, true));
        assertTrue(OfficialKeyNotifications.isAllowedBackgroundActionIntent(Boolean.FALSE, true));
        assertTrue(OfficialKeyNotifications.isAllowedBackgroundActionIntent(null, true));
    }

    @Test public void negotiatesWaitingUnlockFeatureAndDecodesWearExecuteAndCancelFrames() throws JSONException {
        JSONObject helloReply = GarageApp.applyBlueOsHelloFields(BandMessage.helloReply("req_hello_01", "0.10.1"), null, new JSONObject(), false);
        JSONArray features = helloReply.getJSONArray("features");
        boolean foundWaitingUnlock = false;
        for (int i = 0; i < features.length(); i++) {
            if (BandMessage.WAITING_UNLOCK_FEATURE.equals(features.getString(i))) {
                foundWaitingUnlock = true;
                break;
            }
        }
        assertTrue("hello-reply must advertise waiting_unlock capability", foundWaitingUnlock);

        String token = "12345678-1234-4000-8000-1234567890ab";
        JSONObject legacyExecJson = new JSONObject()
                .put("v", 1)
                .put("id", "exec_legacy_1")
                .put("type", "execute")
                .put("action", "lock")
                .put("token", token)
                .put("compactAck", true);
        BandMessage legacyExec = BandMessage.decode(legacyExecJson.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(legacyExec);
        assertTrue(legacyExec.compactAck());
        assertFalse(legacyExec.supportsWaitingUnlock());

        JSONObject upgradedExecJson = new JSONObject(legacyExecJson.toString())
                .put("id", "exec_upgraded_1")
                .put("supportsWaitingUnlock", true);
        BandMessage upgradedExec = BandMessage.decode(upgradedExecJson.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(upgradedExec);
        assertTrue(upgradedExec.supportsWaitingUnlock());

        assertEquals(36, BandMessage.LOCKED_QUEUE_CANCEL_TOKEN.length());
        JSONObject cancelJson = new JSONObject()
                .put("v", 1)
                .put("id", "cancel_queue_1")
                .put("type", "cancel")
                .put("token", BandMessage.LOCKED_QUEUE_CANCEL_TOKEN);
        BandMessage cancelMsg = BandMessage.decode(cancelJson.toString().getBytes(StandardCharsets.UTF_8));
        assertNotNull(cancelMsg);
        assertEquals("cancel", cancelMsg.type());
        assertEquals(BandMessage.LOCKED_QUEUE_CANCEL_TOKEN, cancelMsg.token());
    }
}
