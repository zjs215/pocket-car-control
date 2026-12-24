package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class OnStarBrandPackTest {
    private static Path brandPacks() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test
    public void onstarPackMatchesOfficialManifestAndStaysBackgroundOnly() throws Exception {
        JSONObject raw = new JSONObject(
                new String(Files.readAllBytes(brandPacks().resolve("onstar.json")), StandardCharsets.UTF_8));
        BrandPack pack = BrandPack.parse(raw);

        assertEquals("ONSTAR", pack.id());
        assertEquals("安吉星", pack.name());
        assertEquals("com.shanghaionstar", pack.packageName());
        assertEquals("com.shanghaionstar.appwidgets.r2l4.R2L4AppWidget", pack.provider());
        assertEquals(110202L, pack.officialVersion());
        assertEquals("2fa96b1d42fc6fa729c2e5abd13d357c5f068612af4dc50e7370749537183284", pack.certificate());
        assertEquals("app_widget_r2l4_vehicle", pack.layout());
        assertEquals(VehicleType.CAR, pack.vehicleType());
        assertFalse(pack.controls().foregroundLaunch());
        assertTrue(pack.controls().alternateLayouts().contains("app_widget_r4l4_vehicle"));
        assertEquals(4, pack.controls().slots().size());
        assertEquals(7, pack.controls().actionLabels().size());
    }
}
