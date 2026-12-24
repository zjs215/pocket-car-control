package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local zero-account persistence and remote merge model for "我的反馈" (My Feedback).
 *
 * <p>Stores up to {@link #MAX_ENTRIES} user-submitted feedback tickets together with their 128-bit
 * {@code userToken} query credentials, processing status, developer reply text, and unread markers.
 * All core state transitions are pure JSON/immutable-record helpers for deterministic JVM testing.
 */
final class FeedbackHistoryStore {
    static final String PREFS_NAME = "feedback_history";
    static final String KEY_ENTRIES_JSON = "entries_v1";
    static final String KEY_LAST_SYNC_MS = "last_sync_ms";

    static final int MAX_ENTRIES = 50;
    static final long AUTO_SYNC_INTERVAL_MS = 60_000L;

    static final String STATUS_PENDING = "待排查";
    static final String STATUS_IN_PROGRESS = "跟进中";
    static final String STATUS_PR_OPENED = "已提PR";
    static final String STATUS_RELEASED = "已发布";
    static final String STATUS_NO_ACTION = "无需处理";

    private static final Pattern TICKET_ID_PATTERN =
            Pattern.compile("(FB-\\d{6}-[0-9A-Z]{4,8})", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER_TOKEN_PATTERN =
            Pattern.compile("(?<![0-9a-fA-F])([0-9a-fA-F]{32})(?![0-9a-fA-F])");
    private static final DateTimeFormatter DISPLAY_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US);

    private FeedbackHistoryStore() {}

    record Entry(
            String feedbackId,
            String userToken,
            long createdAtMs,
            String categoryKey,
            String brandId,
            String brandName,
            String summary,
            String status,
            String replyContent,
            long repliedAtSec,
            long updatedAtSec,
            boolean unread
    ) {
        Entry {
            feedbackId = normalizeTicketId(feedbackId);
            userToken = normalizeUserToken(userToken);
            createdAtMs = Math.max(0L, createdAtMs);
            categoryKey = categoryKey == null || categoryKey.isBlank()
                    ? FeedbackUploader.Category.OTHER.wireKey
                    : categoryKey.trim().toLowerCase(Locale.ROOT);
            brandId = brandId == null ? "" : brandId.trim();
            brandName = brandName == null ? "" : brandName.trim();
            summary = summary == null ? "" : summary.trim();
            status = (status == null || status.isBlank()) ? STATUS_PENDING : status.trim();
            replyContent = replyContent == null ? "" : replyContent.trim();
            repliedAtSec = Math.max(0L, repliedAtSec);
            updatedAtSec = Math.max(0L, updatedAtSec);
        }

        boolean canQueryRemote() {
            return !feedbackId.isEmpty() && userToken.length() == 32;
        }

        boolean hasReply() {
            return !replyContent.isEmpty();
        }

        FeedbackUploader.Category category() {
            return FeedbackUploader.Category.fromWireKey(categoryKey);
        }

        String displayBrand() {
            if (!brandName.isEmpty() && !"UNSELECTED".equalsIgnoreCase(brandName)) {
                return brandName;
            }
            if (!brandId.isEmpty() && !"UNSELECTED".equalsIgnoreCase(brandId)) {
                return brandId;
            }
            return "";
        }

        String recoveryCode() {
            if (canQueryRemote()) {
                return feedbackId + "#" + userToken;
            }
            return feedbackId;
        }

        Entry withUnread(boolean nextUnread) {
            if (this.unread == nextUnread) return this;
            return new Entry(feedbackId, userToken, createdAtMs, categoryKey, brandId, brandName,
                    summary, status, replyContent, repliedAtSec, updatedAtSec, nextUnread);
        }
    }

    record RecoveryTicket(String feedbackId, String userToken) {
        boolean isValid() {
            return !feedbackId.isEmpty() && userToken.length() == 32;
        }
    }

    record MergeOutcome(List<Entry> entries, int changedCount) {}

    static String normalizeTicketId(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        return TICKET_ID_PATTERN.matcher(trimmed).matches() ? trimmed : "";
    }

    static String normalizeUserToken(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        return USER_TOKEN_PATTERN.matcher(trimmed).matches() ? trimmed : "";
    }

    static RecoveryTicket parseRecoveryInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return new RecoveryTicket("", "");
        }
        Matcher idMatcher = TICKET_ID_PATTERN.matcher(rawInput);
        String id = idMatcher.find() ? idMatcher.group(1).toUpperCase(Locale.ROOT) : "";
        String remainder = idMatcher.reset().replaceFirst(" ");
        Matcher tokenMatcher = USER_TOKEN_PATTERN.matcher(remainder);
        String token = tokenMatcher.find() ? tokenMatcher.group(1).toLowerCase(Locale.ROOT) : "";
        return new RecoveryTicket(id, token);
    }

    static List<Entry> parseEntriesJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return List.of();
        try {
            JSONArray arr = new JSONArray(rawJson);
            Map<String, Entry> dedup = new LinkedHashMap<>();
            for (int i = 0; i < arr.length() && dedup.size() < MAX_ENTRIES; i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                Entry entry = new Entry(
                        obj.optString("feedbackId", ""),
                        obj.optString("userToken", ""),
                        obj.optLong("createdAtMs", 0L),
                        obj.optString("categoryKey", "other"),
                        obj.optString("brandId", ""),
                        obj.optString("brandName", ""),
                        obj.optString("summary", ""),
                        obj.optString("status", STATUS_PENDING),
                        obj.optString("replyContent", ""),
                        obj.optLong("repliedAtSec", 0L),
                        obj.optLong("updatedAtSec", 0L),
                        obj.optBoolean("unread", false)
                );
                if (!entry.feedbackId().isEmpty() && !dedup.containsKey(entry.feedbackId())) {
                    dedup.put(entry.feedbackId(), entry);
                }
            }
            return List.copyOf(dedup.values());
        } catch (JSONException malformed) {
            return List.of();
        }
    }

    static String serializeEntriesJson(List<Entry> entries) {
        JSONArray arr = new JSONArray();
        if (entries != null) {
            int count = 0;
            for (Entry e : entries) {
                if (e == null || e.feedbackId().isEmpty()) continue;
                if (count >= MAX_ENTRIES) break;
                try {
                    arr.put(new JSONObject()
                            .put("feedbackId", e.feedbackId())
                            .put("userToken", e.userToken())
                            .put("createdAtMs", e.createdAtMs())
                            .put("categoryKey", e.categoryKey())
                            .put("brandId", e.brandId())
                            .put("brandName", e.brandName())
                            .put("summary", e.summary())
                            .put("status", e.status())
                            .put("replyContent", e.replyContent())
                            .put("repliedAtSec", e.repliedAtSec())
                            .put("updatedAtSec", e.updatedAtSec())
                            .put("unread", e.unread()));
                    count++;
                } catch (JSONException ignored) {
                    // Skip malformed item.
                }
            }
        }
        return arr.toString();
    }

    static List<Entry> upsertSubmitted(List<Entry> existing,
                                       String feedbackId,
                                       String userToken,
                                       FeedbackUploader.Payload payload,
                                       long nowMs) {
        String normId = normalizeTicketId(feedbackId);
        if (normId.isEmpty()) return existing == null ? List.of() : List.copyOf(existing);

        Entry fresh = new Entry(
                normId,
                userToken,
                nowMs,
                payload == null ? FeedbackUploader.Category.OTHER.wireKey : payload.category().wireKey,
                payload == null ? "" : payload.brandId(),
                payload == null ? "" : payload.brandName(),
                payload == null ? "" : payload.summary(),
                STATUS_PENDING,
                "",
                0L,
                nowMs / 1000L,
                false
        );

        List<Entry> merged = new ArrayList<>();
        merged.add(fresh);
        if (existing != null) {
            for (Entry old : existing) {
                if (old == null || old.feedbackId().isEmpty()) continue;
                if (normId.equals(old.feedbackId())) continue;
                if (merged.size() >= MAX_ENTRIES) break;
                merged.add(old);
            }
        }
        return List.copyOf(merged);
    }

    static List<Entry> upsertRecovered(List<Entry> existing,
                                       String userToken,
                                       FeedbackUploader.RemoteTicketStatus remote) {
        if (remote == null) return existing == null ? List.of() : List.copyOf(existing);
        String normId = normalizeTicketId(remote.feedbackId());
        if (normId.isEmpty()) return existing == null ? List.of() : List.copyOf(existing);

        Entry recovered = new Entry(
                normId,
                userToken,
                remote.createdAtSec() > 0L ? remote.createdAtSec() * 1000L : System.currentTimeMillis(),
                remote.categoryKey(),
                remote.brandId(),
                remote.brandName(),
                remote.summary(),
                remote.status(),
                remote.replyContent(),
                remote.repliedAtSec(),
                remote.updatedAtSec(),
                !remote.replyContent().isBlank()
        );

        List<Entry> merged = new ArrayList<>();
        merged.add(recovered);
        if (existing != null) {
            for (Entry old : existing) {
                if (old == null || old.feedbackId().isEmpty()) continue;
                if (normId.equals(old.feedbackId())) continue;
                if (merged.size() >= MAX_ENTRIES) break;
                merged.add(old);
            }
        }
        return List.copyOf(merged);
    }

    static MergeOutcome mergeRemoteStatuses(List<Entry> existing,
                                            List<FeedbackUploader.RemoteTicketStatus> remoteItems) {
        if (existing == null || existing.isEmpty()) {
            return new MergeOutcome(List.of(), 0);
        }
        if (remoteItems == null || remoteItems.isEmpty()) {
            return new MergeOutcome(List.copyOf(existing), 0);
        }

        Map<String, FeedbackUploader.RemoteTicketStatus> byId = new LinkedHashMap<>();
        for (FeedbackUploader.RemoteTicketStatus r : remoteItems) {
            if (r == null) continue;
            String id = normalizeTicketId(r.feedbackId());
            if (!id.isEmpty()) {
                byId.put(id, r);
            }
        }

        List<Entry> out = new ArrayList<>(existing.size());
        int changedCount = 0;

        for (Entry local : existing) {
            FeedbackUploader.RemoteTicketStatus remote = byId.get(local.feedbackId());
            if (remote == null) {
                out.add(local);
                continue;
            }

            String nextStatus = remote.status().isEmpty() ? local.status() : remote.status();
            String nextReply = remote.replyContent();
            long nextRepliedAt = remote.repliedAtSec() > 0L ? remote.repliedAtSec() : local.repliedAtSec();
            long nextUpdatedAt = remote.updatedAtSec() > 0L ? remote.updatedAtSec() : local.updatedAtSec();

            String nextSummary = local.summary().isEmpty() ? remote.summary() : local.summary();
            String nextBrandId = local.brandId().isEmpty() ? remote.brandId() : local.brandId();
            String nextBrandName = local.brandName().isEmpty() ? remote.brandName() : local.brandName();
            String nextCat = local.categoryKey().isEmpty() ? remote.categoryKey() : local.categoryKey();
            long nextCreatedMs = local.createdAtMs() > 0L
                    ? local.createdAtMs()
                    : (remote.createdAtSec() > 0L ? remote.createdAtSec() * 1000L : 0L);

            boolean replyAddedOrChanged = !nextReply.isEmpty() && !nextReply.equals(local.replyContent());
            boolean statusProgressed = !nextStatus.equals(local.status())
                    && !STATUS_PENDING.equals(nextStatus);
            boolean metadataChanged = !nextStatus.equals(local.status())
                    || !nextReply.equals(local.replyContent())
                    || nextRepliedAt != local.repliedAtSec();

            if (metadataChanged) {
                changedCount++;
            }

            boolean nextUnread = local.unread() || replyAddedOrChanged || statusProgressed;
            out.add(new Entry(
                    local.feedbackId(),
                    local.userToken(),
                    nextCreatedMs,
                    nextCat,
                    nextBrandId,
                    nextBrandName,
                    nextSummary,
                    nextStatus,
                    nextReply,
                    nextRepliedAt,
                    nextUpdatedAt,
                    nextUnread
            ));
        }

        return new MergeOutcome(List.copyOf(out), changedCount);
    }

    static List<Entry> markAllRead(List<Entry> existing) {
        if (existing == null || existing.isEmpty()) return List.of();
        List<Entry> out = new ArrayList<>(existing.size());
        for (Entry e : existing) {
            out.add(e.withUnread(false));
        }
        return List.copyOf(out);
    }

    static List<Entry> removeById(List<Entry> existing, String feedbackId) {
        if (existing == null || existing.isEmpty()) return List.of();
        String normId = normalizeTicketId(feedbackId);
        List<Entry> out = new ArrayList<>(existing.size());
        for (Entry e : existing) {
            if (!e.feedbackId().equals(normId)) {
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    static int countUnread(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) return 0;
        int n = 0;
        for (Entry e : entries) {
            if (e != null && e.unread()) n++;
        }
        return n;
    }

    static boolean hasRemoteQueryableEntries(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) return false;
        for (Entry e : entries) {
            if (e != null && e.canQueryRemote()) return true;
        }
        return false;
    }

    static String settingsRowSubtitle(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "查看处理进度与开发者回复，支持凭码找回";
        }
        int unread = countUnread(entries);
        if (unread > 0) {
            return "有 " + unread + " 条新回复或进度更新 · 点击查看";
        }
        return "共 " + entries.size() + " 条记录 · 最新：" + entries.get(0).status();
    }

    static String tabLabel(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "我的反馈";
        }
        int unread = countUnread(entries);
        if (unread > 0) {
            return "我的反馈 · " + unread + " 未读";
        }
        return "我的反馈 (" + entries.size() + ")";
    }

    static String statusHintWithoutReply(String status) {
        if (STATUS_IN_PROGRESS.equals(status)) {
            return "开发者正在排查您附带的诊断日志与组件快照";
        }
        if (STATUS_PR_OPENED.equals(status)) {
            return "修复代码或品牌适配包已提交审核，待合并发布";
        }
        if (STATUS_RELEASED.equals(status)) {
            return "已随新版本或在线品牌目录发布生效";
        }
        if (STATUS_NO_ACTION.equals(status)) {
            return "该工单已归档结单";
        }
        return "已同步至开发者看板，处理进度与回复将在此展示";
    }

    static int statusBadgeColor(String status, boolean dayMode) {
        if (STATUS_RELEASED.equals(status)) {
            return 0xFF059669;
        }
        if (STATUS_PR_OPENED.equals(status)) {
            return 0xFF7C3AED;
        }
        if (STATUS_IN_PROGRESS.equals(status)) {
            return 0xFF0284C7;
        }
        if (STATUS_NO_ACTION.equals(status)) {
            return dayMode ? 0xFF64748B : 0xFF475569;
        }
        return dayMode ? 0xFF6B7280 : 0xFF4B5563;
    }

    static String formatTimestampMs(long epochMs) {
        if (epochMs <= 0L) return "";
        return DISPLAY_TIME_FORMATTER.format(
                Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()));
    }

    static List<Entry> load(Context context) {
        if (context == null) return List.of();
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return parseEntriesJson(prefs.getString(KEY_ENTRIES_JSON, ""));
    }

    static void save(Context context, List<Entry> entries) {
        if (context == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_ENTRIES_JSON, serializeEntriesJson(entries)).apply();
    }

    static List<Entry> recordSubmission(Context context,
                                        String feedbackId,
                                        String userToken,
                                        FeedbackUploader.Payload payload,
                                        long nowMs) {
        List<Entry> updated = upsertSubmitted(load(context), feedbackId, userToken, payload, nowMs);
        save(context, updated);
        return updated;
    }

    static MergeOutcome applyRemoteStatuses(Context context,
                                            List<FeedbackUploader.RemoteTicketStatus> remoteItems,
                                            long nowMs) {
        MergeOutcome outcome = mergeRemoteStatuses(load(context), remoteItems);
        save(context, outcome.entries());
        recordSyncTime(context, nowMs);
        return outcome;
    }

    static List<Entry> markAllRead(Context context) {
        List<Entry> updated = markAllRead(load(context));
        save(context, updated);
        return updated;
    }

    static List<Entry> removeById(Context context, String feedbackId) {
        List<Entry> updated = removeById(load(context), feedbackId);
        save(context, updated);
        return updated;
    }

    static boolean shouldAutoRefresh(Context context, long nowMs) {
        if (context == null) return false;
        List<Entry> entries = load(context);
        if (!hasRemoteQueryableEntries(entries)) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long lastSync = prefs.getLong(KEY_LAST_SYNC_MS, 0L);
        return nowMs - lastSync >= AUTO_SYNC_INTERVAL_MS || nowMs < lastSync;
    }

    static void recordSyncTime(Context context, long nowMs) {
        if (context == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putLong(KEY_LAST_SYNC_MS, nowMs).apply();
    }
}
