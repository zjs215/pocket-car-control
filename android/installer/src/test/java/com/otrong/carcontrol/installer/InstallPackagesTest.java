package com.otrong.carcontrol.installer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class InstallPackagesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void usesManuallySelectedBytesForWearableTargetsWithoutReadingPackageMetadata() throws Exception {
        byte[] file = {1, 2, 3};
        InstallPackages packages = new InstallPackages(null, null);

        InstallPackages.LocalPackage local = packages.readLocal("custom-package", new ByteArrayInputStream(file));

        assertEquals("custom-package", local.name());
        for (InstallTarget target : new InstallTarget[]{InstallTarget.BAND, InstallTarget.BAND_LITE, InstallTarget.WATCH}) {
            InstallPackages.Selected selected = packages.resolve(target, null, local, null);
            assertSame(local.selected(), selected);
            assertArrayEquals(file, selected.bytes());
            assertTrue(selected.isLocal());
            assertEquals("本地文件", selected.label());
        }
    }

    @Test
    public void readsCustomRpkPackageNameWithoutRequiringSignatureDeviceOrVersionMetadata() throws Exception {
        File file = temp.newFile("custom.rpk");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write("{\"package\":\"com.example.custom\"}".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals("com.example.custom", InstallPackages.readRpkPackageName(file));
    }
}
