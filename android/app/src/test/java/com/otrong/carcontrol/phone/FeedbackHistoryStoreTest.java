package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FeedbackHistoryStoreTest {

    @Test
    public void upsertSerializeAndMergeRemoteReplyLifecycleTracksUnreadAccurately() {
        String token = "0123456789abcdef0123456789abcdef";
        FeedbackUploader.Payload payload = new FeedbackUploader.Payload(
                FeedbackUploader.Category.CONTROL,
                "LYNKCO",
                "领克",
                "vela",
                "0.10.1 (231)",
                "0.9.2",
                "Xiaomi 15 (SDK 35)",
                "领克小组件点击空调偶发无反应",
                "",
                "diag",
                ""
        );

        assertEquals("我的反馈", FeedbackHistoryStore.tabLabel(List.of()));
        assertTrue(FeedbackHistoryStore.settingsRowSubtitle(List.of()).contains("凭码找回"));

        List<FeedbackHistoryStore.Entry> afterSubmit = FeedbackHistoryStore.upsertSubmitted(
                List.of(), "fb-261224-a7k2", token, payload, 1_798_100_000_000L);
        assertEquals(1, afterSubmit.size());
        assertEquals("FB-261224-A7K2", afterSubmit.get(0).feedbackId());
        assertTrue(afterSubmit.get(0).canQueryRemote());
        assertFalse(afterSubmit.get(0).unread());
        assertEquals("我的反馈 (1)", FeedbackHistoryStore.tabLabel(afterSubmit));
        assertEquals("共 1 条记录 · 最新：待排查", FeedbackHistoryStore.settingsRowSubtitle(afterSubmit));

        // JSON persistence round-trip
        String json = FeedbackHistoryStore.serializeEntriesJson(afterSubmit);
        List<FeedbackHistoryStore.Entry> reloaded = FeedbackHistoryStore.parseEntriesJson(json);
        assertEquals(1, reloaded.size());
        assertEquals("FB-261224-A7K2#" + token, reloaded.get(0).recoveryCode());

        // Remote unchanged "待排查" with empty reply does NOT trigger false unread badge
        FeedbackUploader.RemoteTicketStatus unchangedPending = new FeedbackUploader.RemoteTicketStatus(
                "FB-261224-A7K2", 1_798_100_000L, "control", "控车异常",
                "LYNKCO", "领克", "领克小组件点击空调偶发无反应",
                "待排查", "", 0L, 1_798_100_000L);
        FeedbackHistoryStore.MergeOutcome noChange =
                FeedbackHistoryStore.mergeRemoteStatuses(reloaded, List.of(unchangedPending));
        assertEquals(0, noChange.changedCount());
        assertEquals(0, FeedbackHistoryStore.countUnread(noChange.entries()));

        // Remote status advances to "已提PR" with developer reply -> marks unread!
        FeedbackUploader.RemoteTicketStatus prReply = new FeedbackUploader.RemoteTicketStatus(
                "FB-261224-A7K2", 1_798_100_000L, "control", "控车异常",
                "LYNKCO", "领克", "领克小组件点击空调偶发无反应",
                "已提PR", "已定位修复，预计随 v0.10.2 更新生效。", 1_798_103_600L, 1_798_103_600L);
        FeedbackHistoryStore.MergeOutcome updated =
                FeedbackHistoryStore.mergeRemoteStatuses(reloaded, List.of(prReply));
        assertEquals(1, updated.changedCount());
        assertEquals(1, FeedbackHistoryStore.countUnread(updated.entries()));
        assertEquals("已提PR", updated.entries().get(0).status());
        assertTrue(updated.entries().get(0).hasReply());
        assertEquals("我的反馈 · 1 未读", FeedbackHistoryStore.tabLabel(updated.entries()));
        assertTrue(FeedbackHistoryStore.settingsRowSubtitle(updated.entries()).contains("1 条新回复"));

        // User opens My Feedback -> markAllRead clears unread while keeping reply & status
        List<FeedbackHistoryStore.Entry> afterRead = FeedbackHistoryStore.markAllRead(updated.entries());
        assertEquals(0, FeedbackHistoryStore.countUnread(afterRead));
        assertEquals("我的反馈 (1)", FeedbackHistoryStore.tabLabel(afterRead));
        assertEquals("共 1 条记录 · 最新：已提PR", FeedbackHistoryStore.settingsRowSubtitle(afterRead));

        // Follow-up release update ("已发布" + updated reply) re-triggers unread!
        FeedbackUploader.RemoteTicketStatus releasedReply = new FeedbackUploader.RemoteTicketStatus(
                "FB-261224-A7K2", 1_798_100_000L, "control", "控车异常",
                "LYNKCO", "领克", "领克小组件点击空调偶发无反应",
                "已发布", "v0.10.2 已正式发布，请在设置检查更新！", 1_798_110_000L, 1_798_110_000L);
        FeedbackHistoryStore.MergeOutcome secondUpdate =
                FeedbackHistoryStore.mergeRemoteStatuses(afterRead, List.of(releasedReply));
        assertEquals(1, secondUpdate.changedCount());
        assertEquals(1, FeedbackHistoryStore.countUnread(secondUpdate.entries()));

        // Local removal works cleanly
        List<FeedbackHistoryStore.Entry> afterRemove =
                FeedbackHistoryStore.removeById(secondUpdate.entries(), "fb-261224-a7k2");
        assertTrue(afterRemove.isEmpty());
    }

    @Test
    public void parseRecoveryInputSupportsCompactCodeAndNaturalReceiptText() {
        String token = "AABBCCDDEEFF00112233445566778899";
        FeedbackHistoryStore.RecoveryTicket compact =
                FeedbackHistoryStore.parseRecoveryInput("fb-261224-pzja#" + token);
        assertTrue(compact.isValid());
        assertEquals("FB-261224-PZJA", compact.feedbackId());
        assertEquals(token.toLowerCase(), compact.userToken());

        FeedbackHistoryStore.RecoveryTicket pastedSentence =
                FeedbackHistoryStore.parseRecoveryInput(
                        "备份找回信息：单号 FB-261224-PZJA，查询凭证 " + token + " 请妥善保存");
        assertTrue(pastedSentence.isValid());
        assertEquals("FB-261224-PZJA", pastedSentence.feedbackId());
        assertEquals(token.toLowerCase(), pastedSentence.userToken());

        FeedbackHistoryStore.RecoveryTicket missingToken =
                FeedbackHistoryStore.parseRecoveryInput("FB-261224-PZJA");
        assertFalse(missingToken.isValid());

        FeedbackUploader.RemoteTicketStatus remote = new FeedbackUploader.RemoteTicketStatus(
                "FB-261224-PZJA", 1_798_105_000L, "brand_adapt", "新品牌适配",
                "UNLISTED", "未收录 · 大众安徽", "申请适配大众安徽 4x2 组件",
                "已发布", "大众安徽适配包已在品牌中心上线。", 1_798_109_000L, 1_798_109_000L);
        List<FeedbackHistoryStore.Entry> recovered = FeedbackHistoryStore.upsertRecovered(
                List.of(), compact.userToken(), remote);
        assertEquals(1, recovered.size());
        assertEquals("未收录 · 大众安徽", recovered.get(0).displayBrand());
        assertEquals(FeedbackUploader.Category.BRAND_ADAPT, recovered.get(0).category());
        assertTrue(recovered.get(0).unread());
    }
}
