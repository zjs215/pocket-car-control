package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class SocialFollowHubTest {

    private static File resolveDrawableWebp(String fileName) {
        File f = new File("src/main/res/drawable-nodpi/" + fileName);
        if (!f.isFile()) {
            f = new File("android/app/src/main/res/drawable-nodpi/" + fileName);
        }
        return f;
    }

    @Test
    public void creatorMatrixCoversFourPlatformsWithVerifiedIdentifiers() {
        assertEquals("其乐无穷啊", SocialFollowHub.CREATOR_NAME);
        assertEquals("https://otrong.com/follow", SocialFollowHub.FOLLOW_HUB_URL);

        SocialFollowHub.Channel[] channels = SocialFollowHub.Channel.values();
        assertEquals(4, channels.length);

        assertEquals(SocialFollowHub.Channel.WECHAT, SocialFollowHub.initialChannelOrDefault(null));
        assertEquals(SocialFollowHub.Channel.BILIBILI,
                SocialFollowHub.initialChannelOrDefault(SocialFollowHub.Channel.BILIBILI));

        // 1. WeChat Official Account
        SocialFollowHub.Channel wechat = SocialFollowHub.Channel.WECHAT;
        assertNull(wechat.nativeDeepLink);
        assertEquals("https://otrong.com/follow?platform=wechat", wechat.followPageUrl());
        assertEquals("pocket_car_control_wechat_qr.png", wechat.galleryFileName());

        // 2. Bilibili (UID 293255)
        SocialFollowHub.Channel bili = SocialFollowHub.Channel.BILIBILI;
        assertTrue(bili.accountLine.contains("293255"));
        assertEquals("其乐无穷啊_", bili.copyValue);
        assertEquals("bilibili://space/293255", bili.nativeDeepLink);
        assertEquals("https://space.bilibili.com/293255", bili.webFallbackUrl);

        // 3. Xiaohongshu (26844155533 / user 68beb9de0000000019023afd)
        SocialFollowHub.Channel xhs = SocialFollowHub.Channel.XIAOHONGSHU;
        assertEquals("26844155533", xhs.copyValue);
        assertEquals("xhsdiscover://user/68beb9de0000000019023afd", xhs.nativeDeepLink);
        assertTrue(xhs.webFallbackUrl.startsWith("https://www.xiaohongshu.com/user/profile/"));

        // 4. Douyin (zjs215)
        SocialFollowHub.Channel douyin = SocialFollowHub.Channel.DOUYIN;
        assertEquals("zjs215", douyin.copyValue);
        assertNotNull(douyin.nativeDeepLink);
        assertTrue(douyin.scanHint.contains("抖音"));
    }

    @Test
    public void qrPaperBackgroundStaysHighContrastLightInDarkMode() {
        int r = (SocialFollowHub.QR_PAPER_BACKGROUND >> 16) & 0xFF;
        int g = (SocialFollowHub.QR_PAPER_BACKGROUND >> 8) & 0xFF;
        int b = SocialFollowHub.QR_PAPER_BACKGROUND & 0xFF;
        assertTrue("QR well background must remain light paper (>240 RGB) for reliable scanning",
                r >= 240 && g >= 240 && b >= 240);
    }

    @Test
    public void bundledWebpQrAssetsExistAndAreNonEmpty() {
        String[] expectedFiles = {
                "creator_avatar.webp",
                "qr_social_wechat.webp",
                "qr_social_bilibili.webp",
                "qr_social_xiaohongshu.webp",
                "qr_social_douyin.webp"
        };
        for (String name : expectedFiles) {
            File asset = resolveDrawableWebp(name);
            assertTrue("Missing drawable-nodpi asset: " + name, asset.isFile());
            assertTrue("Unexpectedly small WebP asset: " + name, asset.length() > 1000L);
        }
        assertFalse(SocialFollowHub.SETTINGS_ROW_TITLE.isEmpty());
        assertFalse(SocialFollowHub.ONBOARDING_VIDEO_LINK_TEXT.isEmpty());
        assertFalse(SocialFollowHub.DIAL_SHOWCASE_LINK_TEXT.isEmpty());
    }
}
