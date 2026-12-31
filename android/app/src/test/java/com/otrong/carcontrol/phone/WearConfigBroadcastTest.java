package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.WearThemeSync;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class WearConfigBroadcastTest {
    private final WearLink link = new WearLink(null, null, null, (session, data) -> {},
            session -> {}, () -> {}, (title, detail, warning) -> {});
    private final Transport transport = new Transport();
    private final List<WearTransport.Session> delivered = new ArrayList<>();

    @Test public void sendsOnlyConfirmedVariantsAndKeepsLiteSeparate() throws Exception {
        WearTransport.Session watch = connect(ModuleRegistry.Wear.SPP, "watch");
        WearTransport.Session vela = connect(ModuleRegistry.Wear.VELA, "vela");
        WearTransport.Session blue = connect(ModuleRegistry.Wear.BLUEOS_BLE, "blue");
        WearTransport.Session lite = connect(ModuleRegistry.Wear.BLUEOS_BLE, "lite");
        WearTransport.Session zepp = connect(ModuleRegistry.Wear.ZEPP_LOOPBACK, "zepp");
        WearTransport.Session huawei = connect(ModuleRegistry.Wear.HUAWEI_WEAR_ENGINE, "huawei");
        link.sessions().recordHello(lite, "1.1.4", true);
        link.attachSession(new WearTransport.Session(ModuleRegistry.Wear.SPP, "pending", 2L), transport);

        JSONObject theme = new JSONObject().put("themeId", "classic")
                .put("online", new JSONObject().put("id", "sky"))
                .put(ThemeConfig.FOLLOW_TOKEN, "follow").put(WearThemeSync.RETRY_TOKEN, "retry");
        link.broadcastConfig(config(theme), delivered::add);
        assertEquals(Set.of("watch", "vela", "blue", "lite", "zepp", "huawei"), transport.pending.keySet());
        assertTrue(delivered.isEmpty());
        for (var session : List.of(watch, vela, blue, lite, zepp, huawei)) {
            Pending pending = transport.pending.get(session.node());
            JSONObject payload = new JSONObject(pending.text());
            assertEquals("veh_1", payload.getString("vehicleId"));
            assertEquals(session == vela || session == huawei || session == blue || session == lite, payload.has("bandDisplay"));
            if (session == lite) {
                assertFalse(payload.has("theme"));
            } else if (session == watch || session == vela || session == huawei) {
                JSONObject full = payload.getJSONObject("theme");
                assertEquals("classic", full.getString("themeId"));
                assertEquals("sky", full.getJSONObject("online").getString("id"));
                assertEquals("follow", full.getString(ThemeConfig.FOLLOW_TOKEN));
                assertEquals("retry", full.getString(WearThemeSync.RETRY_TOKEN));
            } else {
                JSONObject compact = payload.getJSONObject("theme");
                assertEquals("sky", compact.getString("themeId"));
                assertEquals(1, compact.length());
            }
            pending.complete().run();
        }
        assertEquals(List.of(watch, vela, blue, lite, zepp, huawei), delivered);
        assertNull(link.sessions().filterUnchangedBlueOsStateTheme(blue, new JSONObject().put("themeId", "sky")));
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(lite, new JSONObject().put("themeId", "sky")));
        assertTrue(theme.has("online"));
        assertTrue(theme.has(ThemeConfig.FOLLOW_TOKEN));
    }

    @Test public void failedTruncatedAndSupersededSendsDoNotSuppressTheNextTheme() throws Exception {
        WearTransport.Session session = connect(ModuleRegistry.Wear.BLUEOS_BLE, "blue");
        JSONObject theme = new JSONObject().put("themeId", "sky");
        link.broadcastConfig(config(theme), delivered::add);
        transport.pending.remove("blue").fail().accept("disconnected");
        assertTrue(delivered.isEmpty());
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, theme));

        JSONObject large = new JSONObject().put("themeId", "sky").put("extra", "图".repeat(800));
        link.broadcastConfig(config(large), delivered::add);
        Pending trimmed = transport.pending.remove("blue");
        assertFalse(new JSONObject(trimmed.text()).has("theme"));
        trimmed.complete().run();
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, large));

        link.broadcastConfig(config(theme), delivered::add);
        Pending old = transport.pending.get("blue");
        assertTrue(new JSONObject(old.text()).has("theme"));
        WearTransport.Session reconnected = new WearTransport.Session(ModuleRegistry.Wear.BLUEOS_BLE, "blue", 2L);
        link.attachSession(reconnected, transport);
        old.complete().run();
        assertEquals(List.of(session), delivered);
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(reconnected, theme));
    }

    @Test public void stateAndHelloThemesAreAcknowledgedOnlyAfterTheCurrentSendSucceeds() throws Exception {
        WearTransport.Session session = connect(ModuleRegistry.Wear.BLUEOS_BLE, "ble");
        JSONObject day = new JSONObject().put("themeId", "sky").put("variant", "day");
        JSONObject night = new JSONObject().put("themeId", "sky").put("variant", "night");
        BandMessage.EncodedFrame hello = BandMessage.encodeReply("h1",
                () -> BandMessage.helloReply("h1", "test").put("theme", day), error -> fail(error.toString()));
        List<String> failures = new ArrayList<>();
        link.sendFrame(session, hello, () -> delivered.add(session), failures::add);
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, day));
        transport.pending.remove("ble").fail().accept("not_connected");
        assertEquals(List.of("not_connected"), failures);
        assertTrue(delivered.isEmpty());
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, day));

        link.sendFrame(session, hello, () -> delivered.add(session), failures::add);
        transport.pending.remove("ble").complete().run();
        assertEquals(List.of(session), delivered);
        assertNull(link.sessions().filterUnchangedBlueOsStateTheme(session, day));

        BandMessage.EncodedFrame changed = BandMessage.encodeReply("s1",
                () -> BandMessage.reply("s1", "ready", "").put("theme", night), error -> fail(error.toString()));
        link.sendFrame(session, changed, null, failures::add);
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, night));
        transport.pending.remove("ble").complete().run();
        assertNull(link.sessions().filterUnchangedBlueOsStateTheme(session, night));
        assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, day));
    }

    @Test public void droppedOrRejectedFramesLeaveTheLastDeliveredThemeIntact() throws Exception {
        WearTransport.Session session = connect(ModuleRegistry.Wear.BLUEOS_BLE, "ble");
        JSONObject deliveredTheme = new JSONObject().put("themeId", "sky");
        link.sessions().recordBlueOsTheme(session, deliveredTheme);
        JSONObject large = new JSONObject().put("themeId", "ridge").put("extra", "山".repeat(800));
        WearStatusReplies replies = new WearStatusReplies();
        for (String message : List.of("ok", "大".repeat(800))) {
            WearStatusReplies.Attempt status = replies.begin(session, () -> {});
            BandMessage.EncodedFrame frame = BandMessage.encodeReply("s1",
                    () -> BandMessage.reply("s1", "ready", message).put("theme", large),
                    error -> fail(error.toString()), status::failed);
            link.sendFrame(session, frame, status::submitted, reason -> fail(reason));
            Pending attempt = transport.pending.remove("ble");
            JSONObject received = new JSONObject(attempt.text());
            assertFalse(received.has("theme"));
            assertEquals(message.equals("ok") ? "" : "too_large", received.optString("error"));
            attempt.complete().run();
            assertEquals(message.equals("ok") ? WearStatusReplies.Phase.SUBMITTED : WearStatusReplies.Phase.FAILED,
                    replies.phase(session));
            assertNull(link.sessions().filterUnchangedBlueOsStateTheme(session, deliveredTheme));
            assertNotNull(link.sessions().filterUnchangedBlueOsStateTheme(session, large));
        }
    }

    @Test public void watchUpdateFramesOnlyReachConfirmedSppSessions() {
        connect(ModuleRegistry.Wear.SPP, "watch");
        connect(ModuleRegistry.Wear.VELA, "vela");
        link.broadcastToWatchSpp("offer");
        assertEquals(Set.of("watch"), transport.pending.keySet());
        assertEquals("offer", transport.pending.get("watch").text());
    }

    private WearTransport.Session connect(ModuleRegistry.Wear type, String node) {
        WearTransport.Session session = new WearTransport.Session(type, node, 1L);
        link.attachSession(session, transport);
        link.confirm(session);
        return session;
    }

    private static WearConfig config(JSONObject theme) throws Exception {
        return new WearConfig("dialog", true, new JSONObject().put("rev", 3), "BYD", "比亚迪",
                theme, new JSONObject().put("twoPage", true), "veh_1", "测试车");
    }

    private record Pending(String text, Runnable complete, Consumer<String> fail) {}

    private static final class Transport implements WearTransport {
        final Map<String, Pending> pending = new HashMap<>();
        @Override public Availability probe() { return Availability.READY; }
        @Override public void connect() {}
        @Override public void close() {}
        @Override public String status() { return ""; }
        @Override public List<String> connectedDevices() { return List.of(); }
        @Override public void send(String node, String text, Consumer<String> failure) {
            fail("Expected completion callback");
        }
        @Override public void send(String node, String text, Runnable complete, Consumer<String> failure) {
            assertNull(pending.put(node, new Pending(text, complete, failure)));
        }
    }
}
