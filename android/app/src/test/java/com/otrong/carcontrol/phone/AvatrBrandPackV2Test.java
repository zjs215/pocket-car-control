package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class AvatrBrandPackV2Test {
    private static Path brandPacksDir() {
        List<String> candidates = Arrays.asList("../../brand-packs", "../brand-packs", "brand-packs");
        for (int i = 0; i < candidates.size(); i++) {
            Path dir = Paths.get(candidates.get(i));
            if (Files.isDirectory(dir)) {
                return dir;
            }
        }
        throw new IllegalStateException("brand-packs directory not found: " + new File(".").getAbsolutePath());
    }

    @Test
    public void verifiesSignedAvatrV2ChargePortIconsAssetsAndExclusions() throws Exception {
        Path dir = brandPacksDir();
        byte[] iconBytes = Files.readAllBytes(dir.resolve("assets/avatr/v2/icon.webp"));
        assertTrue(iconBytes.length > 0 && iconBytes.length <= BrandIcons.MAX_BYTES);
        assertEquals(256, BrandIcons.header(iconBytes).width());
        assertEquals(256, BrandIcons.header(iconBytes).height());

        byte[] previewBytes = Files.readAllBytes(dir.resolve("assets/avatr/v2/preview.webp"));
        assertTrue(previewBytes.length > 0 && previewBytes.length <= 128 * 1024);
        assertEquals("RIFF", new String(previewBytes, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(previewBytes, 8, 4, StandardCharsets.US_ASCII));

        byte[] rawJson = Files.readAllBytes(dir.resolve("avatr.json"));
        byte[] signedBytes = Files.readAllBytes(dir.resolve("avatr-v2.brandpack"));
        JSONObject envelope = new JSONObject(new String(signedBytes, StandardCharsets.UTF_8));
        assertEquals("50d365f3cdc03364", envelope.getString("kid"));

        BrandPack pack = BrandPackStore.verified(signedBytes);
        assertTrue(pack.hasVerifiedPayload());
        assertEquals(BrandPack.parse(new JSONObject(new String(rawJson, StandardCharsets.UTF_8)), pack.payloadSha256()), pack);

        assertEquals("AVATR", pack.id());
        assertEquals("阿维塔", pack.name());
        assertEquals(2, pack.version());
        assertEquals(203, pack.minPhoneVersionCode());
        assertEquals("4.9.3", pack.officialVersionName());
        assertEquals("com.avatar.buyer.client", pack.packageName());
        assertEquals("com.avatar.car.ui.widget.CarWidgetProvider", pack.provider());
        assertEquals(129L, pack.officialVersion());
        assertEquals("2378587d71f6feb44575567889367c16d34112844d6cb52b62ffefb10197b596", pack.certificate());
        assertEquals("widget_car", pack.layout());

        LiAuto.Profile controls = pack.controls();
        assertNotNull(controls);
        assertFalse(controls.foregroundLaunch());
        assertEquals("ic_", controls.iconPrefix());
        assertEquals(4, controls.slots().size());
        assertEquals("充电口盖", controls.actionLabels().get(CarAction.CHARGE_PORT));

        // FB-261228-3VY2 slot 4 (iv_control_4): ic_charge_port_off_widget / ic_charge_port_off -> OPEN, ic_charge_port_on -> CLOSE
        Map<String, WidgetIcons.Match> icons = controls.icons();
        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN),
                icons.get("charge_port_off_widget"));
        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN),
                icons.get("charge_port_off"));
        assertEquals(new WidgetIcons.Match(CarAction.CHARGE_PORT, "", ControlDirection.CLOSE),
                icons.get("charge_port_on"));

        // Swing doors, BLE key page, and rear spoiler stay excluded
        List<String> excluded = Arrays.asList(
                "left_door_off_widget", "right_door_off_widget", "icon_control_ble_widget", "tail_off_widget");
        for (int i = 0; i < excluded.size(); i++) {
            assertFalse(excluded.get(i), icons.containsKey(excluded.get(i)));
        }
    }

    @Test
    public void verifiesAvatrV2ChargePortDirectionalMiHomeVoiceCommands() throws Exception {
        byte[] signedBytes = Files.readAllBytes(brandPacksDir().resolve("avatr-v2.brandpack"));
        BrandPack pack = BrandPackStore.verified(signedBytes);
        BrandConfig avatr = new BrandConfig(pack);
        assertEquals(BrandConfig.AVATR_NAMESPACE, avatr.namespace);

        MiHomeVoice miHome = new MiHomeVoice();
        VoiceAdapter.Proposal openCmd = miHome.parse(avatr, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "cp_open", 1000L, "AVATR_EXTERNAL:CHARGE_PORT_OPEN", null, null));
        assertNotNull(openCmd);
        assertEquals(CarAction.CHARGE_PORT, openCmd.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(openCmd, avatr));
        assertEquals(ControlDirection.OPEN, MiHomeVoice.requiredDirection(avatr, MiHomeVoice.Command.CHARGE_PORT_OPEN));

        VoiceAdapter.Proposal closeCmd = miHome.parse(avatr, new VoiceAdapter.Notice(
                MiHomeVoice.PACKAGE, "cp_close", 1001L, "AVATR_EXTERNAL:CHARGE_PORT_CLOSE", null, null));
        assertNotNull(closeCmd);
        assertEquals(CarAction.CHARGE_PORT, closeCmd.action());
        assertEquals(ActionRouter.VoiceRoute.LEGACY_MI_HOME_CONTROL, ActionRouter.classifyVoice(closeCmd, avatr));
        assertEquals(ControlDirection.CLOSE, MiHomeVoice.requiredDirection(avatr, MiHomeVoice.Command.CHARGE_PORT_CLOSE));

        MiHomeCommandList.Snapshot snapshot = MiHomeCommandList.read(
                avatr, -1, false, Collections.<String>emptySet(), Collections.<CarAction, BrandAdapter.Control>emptyMap());
        boolean hasOpenRow = false;
        boolean hasCloseRow = false;
        for (int i = 0; i < snapshot.rows().size(); i++) {
            MiHomeCommandList.Row row = snapshot.rows().get(i);
            if ("AVATR_EXTERNAL:CHARGE_PORT_OPEN".equals(row.code())) {
                hasOpenRow = true;
            } else if ("AVATR_EXTERNAL:CHARGE_PORT_CLOSE".equals(row.code())) {
                hasCloseRow = true;
            }
        }
        assertTrue(hasOpenRow);
        assertTrue(hasCloseRow);
    }
}
