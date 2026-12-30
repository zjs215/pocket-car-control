package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit and source-structure regression tests for the Settings "后台运行" (9 -> 4)
 * and "关于" (7 -> 5, plus removing duplicate top version line) consolidation.
 */
public final class SettingsConsolidationTest {

    @Test
    public void keepAliveHubSubtitleReflectsIssuesReclaimAndExemptionStates() {
        assertEquals(
                "保活已就绪 · 省电自启动、通知监听与后台运行提醒",
                SettingsPageController.formatKeepAliveHubSubtitle(
                        "当前后台运行与权限状态正常", true, ""));

        assertEquals(
                "省电策略待设为无限制 · 管理后台运行提醒与系统权限",
                SettingsPageController.formatKeepAliveHubSubtitle(
                        "当前后台运行与权限状态正常", false, ""));

        assertEquals(
                "近期曾被系统回收 · 管理省电自启动、通知监听与后台运行提醒",
                SettingsPageController.formatKeepAliveHubSubtitle(
                        "当前后台运行与权限状态正常", true, "上次进程被系统清理"));

        assertEquals(
                "2 项待处理 · 点击查看或忽略",
                SettingsPageController.formatKeepAliveHubSubtitle(
                        "2 项待处理 · 点击查看或忽略", false, ""));

        assertEquals(
                "已忽略 1 项提醒 · 点击查看或恢复 · 近期曾被回收",
                SettingsPageController.formatKeepAliveHubSubtitle(
                        "已忽略 1 项提醒 · 点击查看或恢复", true, "上次进程被系统回收"));

        String batteryNormal = SettingsPageController.formatBatteryGuideSubtitle(
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, "");
        assertFalse(batteryNormal.contains("近期曾被系统回收"));

        String batteryReclaimed = SettingsPageController.formatBatteryGuideSubtitle(
                true, VendorKeepAlive.RomFamily.XIAOMI_HYPEROS, "检测到后台强停");
        assertTrue(batteryReclaimed.endsWith(" · 近期曾被系统回收"));
    }

    @Test
    public void feedbackHubSubtitleAndInitialTabPrioritizeUnreadDeveloperReplies() {
        List<FeedbackHistoryStore.Entry> empty =
                Collections.<FeedbackHistoryStore.Entry>emptyList();
        assertEquals(
                "提交控车异常、功能建议或查看开发者回复",
                SettingsPageController.formatFeedbackHubSubtitle(empty));
        assertEquals(
                FeedbackDialog.HubTab.SUBMIT,
                FeedbackDialog.resolveInitialHubTab(0, null));

        FeedbackHistoryStore.Entry readEntry = new FeedbackHistoryStore.Entry(
                "FB-261230-ABCD",
                "0123456789abcdef0123456789abcdef",
                1_700_000_000_000L,
                "control",
                "GALAXY",
                "吉利银河",
                "车锁测试",
                FeedbackHistoryStore.STATUS_IN_PROGRESS,
                "",
                0L,
                1_700_000_010L,
                false);
        assertEquals(
                "我的反馈 1 条（最新：跟进中）· 提交异常或适配",
                SettingsPageController.formatFeedbackHubSubtitle(
                        Collections.singletonList(readEntry)));
        assertEquals(
                FeedbackDialog.HubTab.SUBMIT,
                FeedbackDialog.resolveInitialHubTab(0, null));

        FeedbackHistoryStore.Entry unreadEntry = readEntry.withUnread(true);
        assertEquals(
                "有 1 条新回复或进度更新 · 点击查看",
                SettingsPageController.formatFeedbackHubSubtitle(
                        Collections.singletonList(unreadEntry)));
        assertEquals(
                FeedbackDialog.HubTab.MY_FEEDBACK,
                FeedbackDialog.resolveInitialHubTab(1, null));
        assertEquals(
                FeedbackDialog.HubTab.SUBMIT,
                FeedbackDialog.resolveInitialHubTab(2, FeedbackDialog.HubTab.SUBMIT));
        assertEquals(
                FeedbackDialog.HubTab.MY_FEEDBACK,
                FeedbackDialog.resolveInitialHubTab(0, FeedbackDialog.HubTab.MY_FEEDBACK));
    }

    @Test
    public void socialFollowHubExposesCombinedCreatorAndSupportEntryConstants() {
        assertEquals("关注作者与支持开发", SocialFollowHub.COMBINED_SETTINGS_ROW_TITLE);
        assertTrue(SocialFollowHub.COMBINED_SETTINGS_ROW_SUBTITLE.contains("公众号"));
        assertTrue(SocialFollowHub.COMBINED_SETTINGS_ROW_SUBTITLE.contains("B站教程"));
        assertTrue(SocialFollowHub.COMBINED_SETTINGS_ROW_SUBTITLE.contains("支持与捐助"));
        // Legacy constants preserved for non-settings call sites
        assertEquals("关注作者与视频教程", SocialFollowHub.SETTINGS_ROW_TITLE);
        assertEquals("公众号 · B站教程 · 小红书 · 抖音", SocialFollowHub.SETTINGS_ROW_SUBTITLE);
    }

    @Test
    public void settingsSourceGuardVerifiesConsolidatedBackgroundAndAboutSections() throws Exception {
        Path phoneDir = locatePhoneSourceDir();
        String settingsSrc = readUtf8(phoneDir.resolve("SettingsPageController.java"));
        String mainSrc = readUtf8(phoneDir.resolve("MainActivity.java"));
        String socialSrc = readUtf8(phoneDir.resolve("SocialFollowHub.java"));
        String feedbackSrc = readUtf8(phoneDir.resolve("FeedbackDialog.java"));

        // 1. Duplicate top bare version line removed from Settings screen
        assertFalse(settingsSrc.contains("R.string.current_app_version"));

        // 2. Background section mounts exactly 3 addSettingsRow entries + 1 composite recents/lock card = 4 items
        int bgStart = settingsSrc.indexOf("ui.addSettingsGroup(fields, \"后台运行\"");
        int aboutStart = settingsSrc.indexOf("ui.addSettingsGroup(fields, AppNotices.SUPPORT_GROUP_TITLE");
        int buildEnd = settingsSrc.indexOf("return page;", aboutStart);
        assertTrue(bgStart > 0 && aboutStart > bgStart && buildEnd > aboutStart);

        String bgBlock = settingsSrc.substring(bgStart, aboutStart);
        assertEquals(3, countOccurrences(bgBlock, "ui.addSettingsRow(background,"));
        assertEquals(1, countOccurrences(bgBlock, "buildHideFromRecentsSetting()"));
        assertTrue(bgBlock.contains("KEEP_ALIVE_HUB_ROW_TITLE"));
        assertTrue(bgBlock.contains("TripSettings.DIALOG_TITLE"));
        assertTrue(bgBlock.contains("\"运行日志\""));

        // Composite recents card embeds inline lock tutorial capsule
        assertTrue(settingsSrc.contains("RECENT_TASKS_LOCK_PILL_LABEL"));
        assertTrue(settingsSrc.contains("ui.actionCapsule(RECENT_TASKS_LOCK_PILL_LABEL, host::showLockGuide)"));

        // 3. About section mounts exactly 5 consolidated rows
        String aboutBlock = settingsSrc.substring(aboutStart, buildEnd);
        assertEquals(5, countOccurrences(aboutBlock, "ui.addSettingsRow(about,"));
        assertTrue(aboutBlock.contains("\"检查更新\""));
        assertTrue(aboutBlock.contains("\"消息与公告\""));
        assertTrue(aboutBlock.contains("FEEDBACK_HUB_ROW_TITLE"));
        assertTrue(aboutBlock.contains("SocialFollowHub.COMBINED_SETTINGS_ROW_TITLE"));
        assertTrue(aboutBlock.contains("LegalDocuments.HUB_ROW_TITLE"));

        // 4. Unified Keep-Alive drawer in MainActivity hosts all 4 consolidated permission/onboarding tools
        assertTrue(mainSrc.contains("\"省电策略与自启动\""));
        assertTrue(mainSrc.contains("\"通知监听与受限解锁\""));
        assertTrue(mainSrc.contains("\"应用权限与系统信息\""));
        assertTrue(mainSrc.contains("\"新手激活与权限自检向导\""));

        // 5. SocialFollowHub embeds inline support/donation card and FeedbackDialog mounts 2-pill switcher
        assertTrue(socialSrc.contains("buildSupportDonationCard("));
        assertTrue(feedbackSrc.contains("makeHubTabChip(activity, \"提交反馈\""));
        assertTrue(feedbackSrc.contains("MyFeedbackDialog.mountEmbeddedPane("));
    }

    private static int countOccurrences(String text, String needle) {
        Matcher matcher = Pattern.compile(Pattern.quote(needle)).matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static String readUtf8(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static Path locatePhoneSourceDir() {
        List<Path> candidates = Arrays.asList(
                Paths.get("src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("app/src/main/java/com/otrong/carcontrol/phone"),
                Paths.get("android/app/src/main/java/com/otrong/carcontrol/phone"));
        for (int i = 0; i < candidates.size(); i++) {
            Path candidate = candidates.get(i);
            File dir = candidate.toFile();
            if (dir.isDirectory()) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate phone source directory");
    }
}
