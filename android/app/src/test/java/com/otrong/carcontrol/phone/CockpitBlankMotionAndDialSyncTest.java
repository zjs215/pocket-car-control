package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public final class CockpitBlankMotionAndDialSyncTest {

    private static Path brandPacksDir() {
        return List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test
    public void omitsFabricatedParkedBadgeWhenOfficialWidgetExposesNoMotionStatus() throws Exception {
        BrandPack bydPack = BrandPackStore.verified(Files.readAllBytes(brandPacksDir().resolve("byd-v2.brandpack")));
        BrandConfig bydExternal = new BrandConfig(bydPack);

        VehicleStatus bydIdle = new VehicleStatus(
                612, null, null, 94, 54, "", 1_735_000_000_000L, "更新于：12-24 20:50");
        PhoneCockpitCard.Model idleModel = PhoneCockpitCard.compileModel(
                bydExternal,
                GarageApp.DEFAULT_VEHICLE_NAME,
                "秦L DM-i",
                bydIdle,
                WearDialConfig.Snapshot.DEFAULT,
                Map.of(),
                true,
                false,
                true);
        assertEquals("秦L DM-i", idleModel.title());
        assertEquals("", idleModel.motionText());
        assertEquals("更新于 12-24 20:50", idleModel.updatedText());

        VehicleStatus dashPlaceholder = new VehicleStatus(
                420, 420, null, 89, null, "--", 1_735_000_000_000L, "21:20");
        PhoneCockpitCard.Model dashModel = PhoneCockpitCard.compileModel(
                bydExternal, "深蓝 S07", dashPlaceholder, WearDialConfig.Snapshot.DEFAULT,
                Map.of(), true, false, true);
        assertEquals("", dashModel.motionText());

        VehicleStatus bydCharging = new VehicleStatus(
                612, null, null, 94, 54, "预计剩余 1小时15分 充满", 1_735_000_000_000L, "更新于：12-24 20:52");
        PhoneCockpitCard.Model chargingModel = PhoneCockpitCard.compileModel(
                bydExternal, "秦L DM-i", bydCharging, WearDialConfig.Snapshot.DEFAULT,
                Map.of(), true, false, true);
        assertEquals("预计剩余 1小时15分 充满", chargingModel.motionText());
    }

    @Test
    public void dialStudioDoesNotClaimSyncedWhenWearRpkMissingOrHandshakePending() {
        List<String> redmiWatch6 = List.of("REDMI Watch 6 · 小米运动健康");
        String missingRpkStatus = "未检测到腕上车控 RPK（若用手表 APK 请忽略，AppNotInstalled）";

        String missingBadge = WearDialStudioModel.formatOnlineSyncBadge(redmiWatch6, false, missingRpkStatus);
        String missingReceipt = WearDialStudioModel.buildSaveReceipt(redmiWatch6, false, missingRpkStatus);
        assertEquals("座舱实时生效 · 表端未装腕上车控（安装后同步）", missingBadge);
        assertEquals("已保存至手机座舱（穿戴端未检测到腕上车控，安装打开后自动同步）", missingReceipt);
        assertFalse(missingBadge.contains("表端在线"));
        assertFalse(missingReceipt.contains("已同步至"));

        assertEquals(
                "座舱实时生效 · 待授权穿戴通信后同步",
                WearDialStudioModel.formatOnlineSyncBadge(redmiWatch6, false, "手环已连接，请授权设备通信"));
        assertEquals(
                "已保存至手机座舱（穿戴端授权并打开腕上车控后自动同步）",
                WearDialStudioModel.buildSaveReceipt(redmiWatch6, false, "手环已连接，请授权设备通信"));

        assertEquals(
                "座舱实时生效 · 待打开腕上车控握手后同步",
                WearDialStudioModel.formatOnlineSyncBadge(redmiWatch6, false, "手环已连接，等待打开腕上车控"));
        assertEquals(
                "已保存至手机座舱（打开穿戴端腕上车控后自动同步）",
                WearDialStudioModel.buildSaveReceipt(redmiWatch6, false, "手环已连接，等待打开腕上车控"));

        // Confirmed wear session preserves full synced receipt
        assertEquals(
                "座舱实时生效 · 表端在线（REDMI Watch 6 · 小…）",
                WearDialStudioModel.formatOnlineSyncBadge(redmiWatch6, true, "已收到手环消息"));
        assertEquals(
                "已保存，已同步至手机座舱与 REDMI Watch 6 · 小…",
                WearDialStudioModel.buildSaveReceipt(redmiWatch6, true, "已收到手环消息"));
    }

    @Test
    public void snapshotDumperConvertsProviderMinDimensionsFromPxToDp() {
        assertEquals(1080, WidgetSnapshotDumper.pxToDp(3240, 3.0f));
        assertEquals(110, WidgetSnapshotDumper.pxToDp(330, 3.0f));
        assertEquals(1080, WidgetSnapshotDumper.pxToDp(4050, 3.75f));
        assertEquals(110, WidgetSnapshotDumper.pxToDp(413, 3.75f));
        assertEquals(0, WidgetSnapshotDumper.pxToDp(0, 3.0f));
    }
}
