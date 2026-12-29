package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class HuaweiWearConfigTest {

    @Test
    public void exposesVerifiedPublicIdentifiersAndDualPhoneReleaseCertificates() {
        assertEquals("120082997", HuaweiWearConfig.DEFAULT_APP_ID);
        assertEquals("120082997", HuaweiWearConfig.appId());
        assertEquals("com.otrong.carcontrol.huawei", HuaweiWearConfig.watchPackageName());

        assertTrue(HuaweiWearConfig.isValidSha256(HuaweiWearConfig.PHONE_CERT_SHA256_V3));
        assertTrue(HuaweiWearConfig.isValidSha256(HuaweiWearConfig.PHONE_CERT_SHA256_LEGACY));
        assertEquals(64, HuaweiWearConfig.PHONE_CERT_SHA256_V3.length());
        assertEquals(64, HuaweiWearConfig.PHONE_CERT_SHA256_LEGACY.length());
    }

    @Test
    public void normalizesColonSeparatedFingerprintsAndRejectsInvalidInputs() {
        String rawColon = "cc:0c:3a:4b:b1:ef:07:45:25:3d:9c:af:c6:a0:a1:41:"
                + "d6:92:d8:fb:8d:f8:14:1b:e8:9a:de:e3:ce:05:e8:c8";
        assertEquals(HuaweiWearConfig.PHONE_CERT_SHA256_V3, HuaweiWearConfig.normalizeSha256(rawColon));
        assertEquals("CC0C3A4B…CE05E8C8", HuaweiWearConfig.shortenFingerprint(rawColon));

        assertEquals("", HuaweiWearConfig.normalizeSha256(""));
        assertEquals("", HuaweiWearConfig.normalizeSha256(null));
        assertEquals("", HuaweiWearConfig.normalizeSha256("ABCD1234"));
        assertEquals("", HuaweiWearConfig.normalizeSha256("GG" + "0".repeat(62)));
        assertFalse(HuaweiWearConfig.isValidSha256("not_a_sha256"));
        assertEquals("未配置", HuaweiWearConfig.shortenFingerprint(""));
    }

    @Test
    public void formatsSafeP2pAssetFileNamesAndDecodesPackagedCarImagesLosslessly() {
        assertEquals("pcc_car_AbCdEf_12-34.png", HuaweiWearConfig.carImageFileName("AbCdEf_12-34"));
        assertEquals("", HuaweiWearConfig.carImageFileName("../traversal"));
        assertEquals("pcc_theme_aurora-mist_v2_day.png",
                HuaweiWearConfig.onlineThemeFileName("aurora-mist", 2, true));
        assertEquals("pcc_theme_aurora-mist_v2_night.png",
                HuaweiWearConfig.onlineThemeFileName("aurora-mist", 2, false));
        assertEquals("", HuaweiWearConfig.onlineThemeFileName("BAD_UPPER", 1, true));

        byte[] rawPng = new byte[2048];
        for (int i = 0; i < rawPng.length; i++) rawPng[i] = (byte) ((i * 31) & 0xFF);
        CarImage.Packaged packaged = CarImage.packagePng(rawPng);
        assertNotNull(packaged);
        assertArrayEquals(rawPng, CarImage.decodePackagedBytes(packaged));
    }
}
