package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

import javax.net.ssl.HttpsURLConnection;

/**
 * Pure-Java client for the {@code feedback.otrong.com} Cloudflare anti-abuse feedback gateway.
 *
 * <p>Performs stateless SHA-256 Proof-of-Work solving, Gzip + Base64 log compression, category-aware
 * widget snapshot planning ({@code ACTIVE_BRAND} live snapshot for control anomalies and
 * {@code PROBE_SANDBOX} unlisted brand flow for new car adaptation), batch status & developer-reply
 * synchronization ({@code POST /v1/status}), local cooldown/24h rate limiting, transient retry, and
 * lossless clipboard/file fallback formatting.
 */
final class FeedbackUploader {
    static final String DEFAULT_BASE_URL = "https://feedback.otrong.com";
    static final String CLIENT_HEADER_NAME = "X-PCC-Client";
    static final String CLIENT_HEADER_VALUE = "android-v1";
    static final String PREFS_NAME = "feedback_rate_limit";
    static final String KEY_SUBMIT_TIMESTAMPS = "submit_timestamps_json";

    static final long LOCAL_COOLDOWN_MS = 60_000L;
    static final long ROLLING_WINDOW_MS = 24L * 60L * 60L * 1000L;
    static final int LOCAL_DAILY_MAX = 5;
    static final int MAX_STATUS_QUERY_BATCH = 20;

    static final int MIN_SUMMARY_CODE_POINTS = 4;
    static final int MAX_SUMMARY_CODE_POINTS = 1000;
    static final int MAX_CONTACT_CODE_POINTS = 100;
    static final int MAX_DIAG_UTF8_BYTES = 60 * 1024;
    static final int MAX_SNAP_UTF8_BYTES = 240 * 1024;

    static final int MAX_ALLOWED_DIFFICULTY = 21;
    static final int DEFAULT_MAX_POW_ITERATIONS = 4_000_000;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private static final String AUTO_UNLISTED_PREFIX = "申请适配未收录品牌小组件：";
    private static final String LEGACY_PREFILL_PREFIX = "请求适配/核对组件：";
    private static final String AUTO_CONTROL_PREFIX = "控车异常组件快照上报：";
    private static final Pattern SYMPTOM_TAG_PATTERN = Pattern.compile("【现象：([^】\r\n]+)】[ \t]*");
    private static final Pattern FOLLOW_UP_TAG_PATTERN = Pattern.compile("^(【关联单号\\s+FB-[0-9A-Za-z\\-]+】)\\s*");

    private FeedbackUploader() {}

    enum Category {
        CONTROL("control", "控车异常"),
        WEARABLE("wearable", "穿戴断连"),
        BLE_KEY("ble_key", "蓝牙钥匙"),
        BRAND_ADAPT("brand_adapt", "新品牌适配"),
        OTHER("other", "建议与其他");

        final String wireKey;
        final String label;

        Category(String wireKey, String label) {
            this.wireKey = wireKey;
            this.label = label;
        }

        static Category fromWireKey(String wireKey) {
            if (wireKey == null || wireKey.isBlank()) return OTHER;
            String normalized = wireKey.trim().toLowerCase(Locale.ROOT);
            for (Category cat : values()) {
                if (cat.wireKey.equals(normalized)) return cat;
            }
            return OTHER;
        }
    }

    record SnapshotBrief(
            String source,
            String brandId,
            String appLabel,
            String packageName,
            String officialVersionName,
            int frameCount,
            int approxKb,
            boolean redirectedToOfficialApp
    ) {
        boolean isProbeSandbox() {
            return "PROBE_SANDBOX".equalsIgnoreCase(source) || "UNLISTED".equalsIgnoreCase(brandId);
        }

        String displayTargetName() {
            if (appLabel != null && !appLabel.isBlank()) return appLabel.trim();
            if (packageName != null && !packageName.isBlank()) return packageName.trim();
            if (brandId != null && !brandId.isBlank() && !"UNLISTED".equalsIgnoreCase(brandId)) {
                return brandId.trim();
            }
            return "小组件";
        }
    }

    record BrandIdentity(String brandId, String brandName) {}

    record CategorySnapshotPlan(
            String snapshotJson,
            SnapshotBrief brief,
            boolean defaultChecked,
            boolean showUnlistedProbeFlow,
            String checkboxLabel
    ) {
        boolean hasSnapshot() {
            return snapshotJson != null && !snapshotJson.isEmpty() && brief != null;
        }
    }

    record Payload(
            Category category,
            String brandId,
            String brandName,
            String wearModeId,
            String appVersion,
            String wearVersion,
            String deviceModel,
            String summary,
            String contact,
            String diagnosticsText,
            String snapshotJson
    ) {
        Payload {
            category = category == null ? Category.OTHER : category;
            brandId = safeTrim(brandId, 40);
            brandName = safeTrim(brandName, 48);
            wearModeId = safeTrim(wearModeId, 24);
            appVersion = safeTrim(appVersion, 48);
            wearVersion = safeTrim(wearVersion, 32);
            deviceModel = safeTrim(deviceModel, 80);
            summary = trimCodePoints(summary, MAX_SUMMARY_CODE_POINTS);
            contact = trimCodePoints(contact, MAX_CONTACT_CODE_POINTS);
            diagnosticsText = truncateUtf8Safely(diagnosticsText, MAX_DIAG_UTF8_BYTES);
            snapshotJson = snapshotJson == null ? "" : snapshotJson.trim();
            if (snapshotJson.getBytes(StandardCharsets.UTF_8).length > MAX_SNAP_UTF8_BYTES) {
                snapshotJson = "";
            }
        }
    }

    record SubmitResult(boolean success, String feedbackId, String userToken, String code, String message) {
        static SubmitResult ok(String feedbackId, String message) {
            return ok(feedbackId, "", message);
        }

        static SubmitResult ok(String feedbackId, String userToken, String message) {
            return new SubmitResult(
                    true,
                    feedbackId == null ? "" : feedbackId,
                    userToken == null ? "" : userToken,
                    "OK",
                    message == null ? "" : message);
        }

        static SubmitResult failed(String code, String message) {
            return new SubmitResult(false, "", "", code == null ? "ERROR" : code,
                    message == null ? "网络请求未完成" : message);
        }
    }

    record RemoteTicketStatus(
            String feedbackId,
            long createdAtSec,
            String categoryKey,
            String categoryLabel,
            String brandId,
            String brandName,
            String summary,
            String status,
            String replyContent,
            long repliedAtSec,
            long updatedAtSec
    ) {
        RemoteTicketStatus {
            feedbackId = FeedbackHistoryStore.normalizeTicketId(feedbackId);
            createdAtSec = Math.max(0L, createdAtSec);
            categoryKey = categoryKey == null ? "" : categoryKey.trim();
            categoryLabel = categoryLabel == null ? "" : categoryLabel.trim();
            brandId = brandId == null ? "" : brandId.trim();
            brandName = brandName == null ? "" : brandName.trim();
            summary = summary == null ? "" : summary.trim();
            status = status == null || status.isBlank() ? FeedbackHistoryStore.STATUS_PENDING : status.trim();
            replyContent = replyContent == null ? "" : replyContent.trim();
            repliedAtSec = Math.max(0L, repliedAtSec);
            updatedAtSec = Math.max(0L, updatedAtSec);
        }
    }

    record StatusQueryResult(
            boolean success,
            List<RemoteTicketStatus> items,
            String code,
            String message
    ) {
        static StatusQueryResult ok(List<RemoteTicketStatus> items) {
            return new StatusQueryResult(true, items == null ? List.of() : List.copyOf(items), "OK", "");
        }

        static StatusQueryResult failed(String code, String message) {
            return new StatusQueryResult(false, List.of(),
                    code == null ? "ERROR" : code,
                    message == null ? "进度同步失败" : message);
        }
    }

    record ChallengeTicket(String challenge, int difficulty) {}

    static SnapshotBrief inspectSnapshot(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) return null;
        String trimmed = snapshotJson.trim();
        byte[] utf8 = trimmed.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_SNAP_UTF8_BYTES) return null;
        try {
            JSONObject root = new JSONObject(trimmed);
            if (!WidgetSnapshotDumper.SCHEMA.equals(root.optString("schema", ""))) {
                return null;
            }
            boolean redirected = root.optBoolean("redirectedToOfficialApp", false);
            JSONObject target = root.optJSONObject("target");
            String source = target == null ? "" : target.optString("source", "").trim();
            String brandId = target == null ? "" : target.optString("brandId", "").trim();
            String appLabel = target == null ? "" : target.optString("appLabel", "").trim();
            String pkg = target == null ? "" : target.optString("packageName", "").trim();
            String ver = target == null ? "" : target.optString("officialVersionName", "").trim();
            JSONArray frames = root.optJSONArray("frames");
            int frameCount = frames == null ? 0 : frames.length();
            int approxKb = Math.max(1, (utf8.length + 1023) / 1024);
            return new SnapshotBrief(source, brandId, appLabel, pkg, ver, frameCount, approxKb, redirected);
        } catch (JSONException invalid) {
            return null;
        }
    }

    static CategorySnapshotPlan resolveCategorySnapshot(Category category,
                                                        String explicitSnapshotJson,
                                                        boolean explicitPrecheck,
                                                        String activeBrandSnapshotJson,
                                                        String probeSandboxSnapshotJson,
                                                        String activeBrandDisplayName) {
        Category cat = category == null ? Category.CONTROL : category;
        String expTrim = explicitSnapshotJson == null ? "" : explicitSnapshotJson.trim();
        String actTrim = activeBrandSnapshotJson == null ? "" : activeBrandSnapshotJson.trim();
        String prbTrim = probeSandboxSnapshotJson == null ? "" : probeSandboxSnapshotJson.trim();

        SnapshotBrief expBrief = inspectSnapshot(expTrim);
        SnapshotBrief actBrief = inspectSnapshot(actTrim);
        SnapshotBrief prbBrief = inspectSnapshot(prbTrim);

        if (cat == Category.CONTROL) {
            String chosenJson = "";
            SnapshotBrief chosenBrief = null;
            if (expBrief != null && !expBrief.isProbeSandbox()) {
                chosenJson = expTrim;
                chosenBrief = expBrief;
            } else if (actBrief != null) {
                chosenJson = actTrim;
                chosenBrief = actBrief;
            }
            if (chosenBrief == null) {
                return new CategorySnapshotPlan("", null, false, false, "");
            }
            String brandLabel = (activeBrandDisplayName != null && !activeBrandDisplayName.isBlank())
                    ? activeBrandDisplayName.trim()
                    : chosenBrief.displayTargetName();
            String frameTag = chosenBrief.frameCount() > 1
                    ? (" · " + chosenBrief.frameCount() + " 帧对比")
                    : "";
            String label = "附带当前组件快照 (" + brandLabel + frameTag
                    + " · 约 " + chosenBrief.approxKb() + " KB)";
            return new CategorySnapshotPlan(chosenJson, chosenBrief, true, false, label);
        }

        if (cat == Category.BRAND_ADAPT) {
            String chosenJson = "";
            SnapshotBrief chosenBrief = null;
            if (expBrief != null && expBrief.isProbeSandbox()) {
                chosenJson = expTrim;
                chosenBrief = expBrief;
            } else if (prbBrief != null) {
                chosenJson = prbTrim;
                chosenBrief = prbBrief;
            } else if (expBrief != null) {
                chosenJson = expTrim;
                chosenBrief = expBrief;
            }
            if (chosenBrief == null) {
                return new CategorySnapshotPlan("", null, false, true, "");
            }
            String frameTag = chosenBrief.frameCount() > 0
                    ? (" · " + chosenBrief.frameCount() + " 帧")
                    : "";
            String prefix = chosenBrief.isProbeSandbox()
                    ? "附带未收录品牌组件快照 ("
                    : "附带组件适配快照 (";
            String label = prefix + chosenBrief.displayTargetName() + frameTag
                    + " · 约 " + chosenBrief.approxKb() + " KB)";
            return new CategorySnapshotPlan(chosenJson, chosenBrief, true, true, label);
        }

        if (cat == Category.BLE_KEY) {
            String chosenJson = "";
            SnapshotBrief chosenBrief = null;
            if (expBrief != null && !expBrief.isProbeSandbox()) {
                chosenJson = expTrim;
                chosenBrief = expBrief;
            } else if (actBrief != null) {
                chosenJson = actTrim;
                chosenBrief = actBrief;
            }
            if (chosenBrief == null) {
                return new CategorySnapshotPlan("", null, false, false, "");
            }
            String brandLabel = (activeBrandDisplayName != null && !activeBrandDisplayName.isBlank())
                    ? activeBrandDisplayName.trim()
                    : chosenBrief.displayTargetName();
            String frameTag = chosenBrief.frameCount() > 1
                    ? (" · " + chosenBrief.frameCount() + " 帧")
                    : "";
            String label = "附带当前车锁关联组件快照 (" + brandLabel + frameTag
                    + " · 约 " + chosenBrief.approxKb() + " KB)";
            return new CategorySnapshotPlan(chosenJson, chosenBrief, true, false, label);
        }

        String chosenJson = "";
        SnapshotBrief chosenBrief = null;
        boolean precheck = false;
        if (expBrief != null) {
            chosenJson = expTrim;
            chosenBrief = expBrief;
            precheck = explicitPrecheck;
        } else if (actBrief != null) {
            chosenJson = actTrim;
            chosenBrief = actBrief;
        } else if (prbBrief != null) {
            chosenJson = prbTrim;
            chosenBrief = prbBrief;
        }
        if (chosenBrief == null) {
            return new CategorySnapshotPlan("", null, false, false, "");
        }
        String label = "附带小组件结构快照 (" + chosenBrief.displayTargetName()
                + " · 约 " + chosenBrief.approxKb() + " KB)";
        return new CategorySnapshotPlan(chosenJson, chosenBrief, precheck, false, label);
    }

    static BrandIdentity resolveBrandIdentity(boolean needsBrandSelection,
                                              BrandConfig activeBrand,
                                              Category category,
                                              String attachedSnapshotJson) {
        Category cat = category == null ? Category.OTHER : category;
        SnapshotBrief snap = inspectSnapshot(attachedSnapshotJson);
        if (snap != null) {
            if (snap.isProbeSandbox()) {
                String target = !snap.appLabel().isEmpty() ? snap.appLabel() : snap.packageName();
                String name = target.isEmpty() ? "未收录品牌" : ("未收录 · " + target);
                return new BrandIdentity("UNLISTED", safeTrim(name, 48));
            }
            if (!snap.brandId().isEmpty()) {
                if (!needsBrandSelection && activeBrand != null
                        && snap.brandId().equalsIgnoreCase(activeBrand.id)) {
                    return new BrandIdentity(activeBrand.id, activeBrand.name);
                }
                String name = !snap.appLabel().isEmpty() ? snap.appLabel() : snap.brandId();
                return new BrandIdentity(safeTrim(snap.brandId(), 40), safeTrim(name, 48));
            }
        }
        if (cat == Category.BRAND_ADAPT) {
            return new BrandIdentity("UNLISTED", "未收录品牌");
        }
        if (needsBrandSelection || activeBrand == null) {
            return new BrandIdentity("UNSELECTED", "未选品牌");
        }
        return new BrandIdentity(activeBrand.id, activeBrand.name);
    }

    static String summaryHintForCategory(Category category) {
        if (category == Category.CONTROL) {
            return "可点选上方常见现象，或补充点击哪个按键、有何提示（至少 4 个字）";
        }
        if (category == Category.WEARABLE) {
            return "可点选上方常见现象，或补充手表具体型号与提示文字（至少 4 个字）";
        }
        if (category == Category.BLE_KEY) {
            return "可点选上方常见现象，或补充大概距离几米、锁屏还是亮屏（至少 4 个字）";
        }
        if (category == Category.BRAND_ADAPT) {
            return "请填写申请适配的汽车品牌、车型与车企官方 App 名称（至少 4 个字）";
        }
        return "请描述遇到的现象、车型或改进建议（至少 4 个字）";
    }

    static List<String> symptomPresetsForCategory(Category category) {
        Category cat = category == null ? Category.OTHER : category;
        return switch (cat) {
            case CONTROL -> List.of("无按钮或灰显", "已发送但实车未动", "秒回指令执行失败", "跳官方App未执行");
            case WEARABLE -> List.of("连不上穿戴设备", "息屏或退后台断连", "表端黑屏或卡加载", "表端点击无反应");
            case BLE_KEY -> List.of("走近不自动解锁", "离开不自动闭锁", "原地反复开关锁", "感应距离偏近或偏远");
            case BRAND_ADAPT -> List.of("申请新品牌适配", "官方App升级后失效", "现有品牌缺控车键", "两轮电动车适配");
            case OTHER -> List.of("界面显示或排版异常", "耗电或后台驻留", "多车切换或串车", "功能改进建议");
        };
    }

    static List<String> extractSelectedSymptomTags(String draft, List<String> presets) {
        if (draft == null || draft.isBlank() || presets == null || presets.isEmpty()) {
            return List.of();
        }
        Matcher m = SYMPTOM_TAG_PATTERN.matcher(draft);
        if (!m.find()) return List.of();
        String inside = m.group(1);
        if (inside == null || inside.isBlank()) return List.of();
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : inside.split("[、,/|]")) {
            String t = part.trim();
            if (!t.isEmpty()) tokens.add(t);
        }
        List<String> matched = new ArrayList<>();
        for (String p : presets) {
            if (tokens.contains(p)) matched.add(p);
        }
        return List.copyOf(matched);
    }

    static String applySymptomTags(String currentDraft, List<String> selectedSymptoms) {
        String raw = currentDraft == null ? "" : currentDraft.replace("\r\n", "\n");
        String stripped = SYMPTOM_TAG_PATTERN.matcher(raw).replaceAll("");
        stripped = stripped.replaceAll("\n{3,}", "\n\n").trim();

        List<String> cleanTags = new ArrayList<>();
        if (selectedSymptoms != null) {
            Set<String> dedup = new LinkedHashSet<>();
            for (String s : selectedSymptoms) {
                if (s != null && !s.isBlank() && dedup.add(s.trim())) {
                    cleanTags.add(s.trim());
                }
            }
        }
        if (cleanTags.isEmpty()) {
            return stripped;
        }
        String tagBlock = "【现象：" + String.join("、", cleanTags) + "】";
        if (stripped.isEmpty()) {
            return tagBlock + " ";
        }

        // Preserve auto unlisted widget header on line 1 if present
        int nl = stripped.indexOf('\n');
        String firstLine = (nl >= 0 ? stripped.substring(0, nl) : stripped).trim();
        if (firstLine.startsWith(AUTO_UNLISTED_PREFIX) || firstLine.startsWith(LEGACY_PREFILL_PREFIX)) {
            String rest = nl >= 0 ? stripped.substring(nl + 1).trim() : "";
            return rest.isEmpty()
                    ? (firstLine + "\n" + tagBlock + " ")
                    : (firstLine + "\n" + tagBlock + " " + rest);
        }

        // Preserve follow-up ticket association tag at very start if present
        Matcher followMatcher = FOLLOW_UP_TAG_PATTERN.matcher(stripped);
        if (followMatcher.find()) {
            String followPrefix = followMatcher.group(1);
            String remainder = stripped.substring(followMatcher.end()).trim();
            return remainder.isEmpty()
                    ? (followPrefix + " " + tagBlock + " ")
                    : (followPrefix + " " + tagBlock + " " + remainder);
        }

        return tagBlock + " " + stripped;
    }

    static String buildUnlistedAdaptPrefill(SnapshotBrief brief, String existingDraft) {
        String userNotes = stripAutoGeneratedHeader(existingDraft);
        if (brief == null) return userNotes;
        String title = !brief.appLabel().isEmpty() ? brief.appLabel() : brief.packageName();
        StringBuilder header = new StringBuilder(AUTO_UNLISTED_PREFIX);
        header.append(title.isEmpty() ? "待适配应用" : title);
        if (!brief.officialVersionName().isEmpty()) {
            header.append(" (v").append(brief.officialVersionName()).append(')');
        }
        if (!brief.packageName().isEmpty() && !brief.packageName().equals(title)) {
            header.append(" [").append(brief.packageName()).append(']');
        }
        header.append("，点击动作跳官方 App 前台：")
                .append(brief.redirectedToOfficialApp() ? "是" : "否")
                .append("。");
        if (userNotes.isEmpty()) return header.toString();
        return header.append('\n').append(userNotes).toString();
    }

    static String buildControlSnapshotPrefill(SnapshotBrief brief, String brandDisplayName, String existingDraft) {
        String userNotes = stripAutoGeneratedHeader(existingDraft);
        if (!userNotes.isEmpty()) return userNotes;
        if (brief == null) return "";
        String title = (brandDisplayName != null && !brandDisplayName.isBlank())
                ? brandDisplayName.trim()
                : brief.displayTargetName();
        StringBuilder header = new StringBuilder(AUTO_CONTROL_PREFIX);
        header.append(title);
        if (!brief.officialVersionName().isEmpty()) {
            header.append(" (v").append(brief.officialVersionName()).append(')');
        }
        if (brief.frameCount() > 0) {
            header.append("，已采集 ").append(brief.frameCount()).append(" 帧组件快照");
        }
        header.append("。现象说明：");
        return header.toString();
    }

    private static String stripAutoGeneratedHeader(String draft) {
        if (draft == null || draft.isBlank()) return "";
        String normalized = draft.replace("\r\n", "\n").trim();
        int newline = normalized.indexOf('\n');
        String firstLine = (newline >= 0 ? normalized.substring(0, newline) : normalized).trim();
        if (firstLine.startsWith(AUTO_UNLISTED_PREFIX)
                || firstLine.startsWith(LEGACY_PREFILL_PREFIX)
                || (firstLine.startsWith(AUTO_CONTROL_PREFIX) && firstLine.endsWith("现象说明："))) {
            return newline >= 0 ? normalized.substring(newline + 1).trim() : "";
        }
        return normalized;
    }

    static Payload buildFromApp(GarageApp app,
                                Category category,
                                String summary,
                                String contact,
                                boolean attachDiagnostics,
                                String snapshotJson) {
        boolean needsBrandSelection = app != null && app.needsBrandSelection();
        BrandConfig activeBrand = app == null ? null : app.brand;
        String cleanSnap = snapshotJson == null ? "" : snapshotJson.trim();
        BrandIdentity identity = resolveBrandIdentity(needsBrandSelection, activeBrand, category, cleanSnap);
        WearDeviceMode mode = app == null || app.wearDeviceMode() == null
                ? WearDeviceMode.AUTO : app.wearDeviceMode();
        String wearVer = app == null ? "" : app.installedWearVersion();
        if (!AppUpdater.isVersion(wearVer)) {
            wearVer = "";
        }
        String appVer = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        String model = (Build.MANUFACTURER + " " + Build.MODEL).trim()
                + " (Android " + Build.VERSION.RELEASE + " / SDK " + Build.VERSION.SDK_INT + ")";
        String diag = attachDiagnostics && app != null ? app.exportDiagnostics() : "";
        return new Payload(
                category,
                identity.brandId(),
                identity.brandName(),
                mode.id,
                appVer,
                wearVer,
                model,
                summary,
                contact,
                diag,
                cleanSnap
        );
    }

    static String validateSummary(String summary) {
        String trimmed = summary == null ? "" : summary.trim();
        int count = trimmed.codePointCount(0, trimmed.length());
        if (count < MIN_SUMMARY_CODE_POINTS) {
            return "请至少输入 " + MIN_SUMMARY_CODE_POINTS + " 个字描述遇到的问题";
        }
        if (count > MAX_SUMMARY_CODE_POINTS) {
            return "问题描述请控制在 " + MAX_SUMMARY_CODE_POINTS + " 字以内";
        }
        return "";
    }

    static String checkLocalRateLimit(long nowMs, List<Long> historyMs) {
        if (historyMs == null || historyMs.isEmpty()) return "";
        long latest = Long.MIN_VALUE;
        int within24h = 0;
        for (Long ts : historyMs) {
            if (ts == null) continue;
            if (ts > latest) latest = ts;
            if (nowMs - ts >= 0L && nowMs - ts < ROLLING_WINDOW_MS) {
                within24h++;
            }
        }
        if (latest > 0L && nowMs >= latest && nowMs - latest < LOCAL_COOLDOWN_MS) {
            long remainSec = Math.max(1L, (LOCAL_COOLDOWN_MS - (nowMs - latest) + 999L) / 1000L);
            return "刚刚已提交过反馈，请等待 " + remainSec + " 秒后再试";
        }
        if (within24h >= LOCAL_DAILY_MAX) {
            return "24 小时内最多在线提交 " + LOCAL_DAILY_MAX + " 次反馈，如需补充日志可复制诊断包发至交流群";
        }
        return "";
    }

    static String checkLocalRateLimit(Context context, long nowMs) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return checkLocalRateLimit(nowMs, readTimestamps(prefs));
    }

    static void recordLocalSubmission(Context context, long nowMs) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        List<Long> retained = new ArrayList<>();
        for (Long ts : readTimestamps(prefs)) {
            if (ts != null && nowMs - ts < ROLLING_WINDOW_MS) {
                retained.add(ts);
            }
        }
        retained.add(nowMs);
        JSONArray arr = new JSONArray();
        for (Long ts : retained) arr.put(ts.longValue());
        prefs.edit().putString(KEY_SUBMIT_TIMESTAMPS, arr.toString()).apply();
    }

    private static List<Long> readTimestamps(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_SUBMIT_TIMESTAMPS, "");
        if (raw == null || raw.isEmpty()) return List.of();
        List<Long> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                long v = arr.optLong(i, -1L);
                if (v > 0L) out.add(v);
            }
        } catch (JSONException ignored) {
            return List.of();
        }
        return out;
    }

    static boolean hasLeadingZeroBits(byte[] digest, int zeroBits) {
        if (digest == null || zeroBits < 0 || zeroBits > digest.length * 8) return false;
        int fullBytes = zeroBits / 8;
        int remBits = zeroBits % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (digest[i] != 0) return false;
        }
        if (remBits > 0) {
            int mask = (0xff << (8 - remBits)) & 0xff;
            if (((digest[fullBytes] & 0xff) & mask) != 0) return false;
        }
        return true;
    }

    static String solveProofOfWork(String challenge, int difficulty, int maxIterations) throws IOException {
        Objects.requireNonNull(challenge, "challenge");
        if (challenge.isEmpty()) throw new IOException("挑战凭证为空");
        if (difficulty < 0 || difficulty > MAX_ALLOWED_DIFFICULTY) {
            throw new IOException("算力校验难度超出安全阈值 (" + difficulty + ")");
        }
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] prefix = (challenge + ":").getBytes(StandardCharsets.UTF_8);
        int cap = Math.max(1, maxIterations);
        for (int counter = 0; counter < cap; counter++) {
            String nonce = Integer.toString(counter);
            sha256.reset();
            sha256.update(prefix);
            byte[] digest = sha256.digest(nonce.getBytes(StandardCharsets.US_ASCII));
            if (hasLeadingZeroBits(digest, difficulty)) {
                return nonce;
            }
        }
        throw new IOException("算力校验超时，请重试");
    }

    static String gzipBase64(String utf8Text) throws IOException {
        if (utf8Text == null || utf8Text.isEmpty()) return "";
        byte[] input = utf8Text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.min(input.length, 4096));
        try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
            gzip.write(input);
        }
        return Base64.getEncoder().encodeToString(buffer.toByteArray());
    }

    static JSONObject buildSubmitBody(Payload payload, String challenge, String nonce)
            throws IOException, JSONException {
        JSONObject json = new JSONObject()
                .put("challenge", challenge)
                .put("nonce", nonce)
                .put("category", payload.category().wireKey)
                .put("brandId", payload.brandId())
                .put("brandName", payload.brandName())
                .put("wearMode", payload.wearModeId())
                .put("appVersion", payload.appVersion())
                .put("wearVersion", payload.wearVersion())
                .put("deviceModel", payload.deviceModel())
                .put("summary", payload.summary())
                .put("contact", payload.contact());
        if (!payload.diagnosticsText().isEmpty()) {
            json.put("diagnosticsGzipBase64", gzipBase64(payload.diagnosticsText()));
        }
        if (!payload.snapshotJson().isEmpty()) {
            json.put("snapshotGzipBase64", gzipBase64(payload.snapshotJson()));
        }
        return json;
    }

    static JSONObject buildStatusQueryBody(List<FeedbackHistoryStore.Entry> entries) throws JSONException {
        JSONArray arr = new JSONArray();
        if (entries != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (FeedbackHistoryStore.Entry e : entries) {
                if (e == null || !e.canQueryRemote()) continue;
                if (!seen.add(e.feedbackId())) continue;
                arr.put(new JSONObject()
                        .put("feedbackId", e.feedbackId())
                        .put("userToken", e.userToken()));
                if (seen.size() >= MAX_STATUS_QUERY_BATCH) break;
            }
        }
        return new JSONObject().put("tickets", arr);
    }

    static ChallengeTicket parseChallengeResponse(int httpCode, String responseJson) throws IOException {
        if (httpCode != 200) {
            throw new IOException("获取校验令牌失败 (HTTP " + httpCode + ")");
        }
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            String challenge = obj.optString("challenge", "").trim();
            int difficulty = obj.optInt("difficulty", 18);
            if (challenge.isEmpty()) {
                throw new IOException("服务端未返回有效挑战令牌");
            }
            if (difficulty < 0 || difficulty > MAX_ALLOWED_DIFFICULTY) {
                throw new IOException("服务端挑战难度超出客户端上限 (" + difficulty + ")");
            }
            return new ChallengeTicket(challenge, difficulty);
        } catch (JSONException badJson) {
            throw new IOException("校验令牌响应格式异常", badJson);
        }
    }

    static SubmitResult parseSubmitResponse(int httpCode, String responseJson) {
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            boolean ok = obj.optBoolean("ok", false);
            if (httpCode == 200 && ok) {
                String id = obj.optString("feedbackId", "").trim();
                String userToken = FeedbackHistoryStore.normalizeUserToken(
                        obj.optString("userToken", ""));
                String msg = obj.optString("message", "反馈已提交");
                return SubmitResult.ok(id, userToken, msg);
            }
            String code = obj.optString("code", "HTTP_" + httpCode);
            String msg = obj.optString("message", "在线通道暂不可用 (HTTP " + httpCode + ")");
            return SubmitResult.failed(code, msg);
        } catch (JSONException nonJson) {
            return SubmitResult.failed("HTTP_" + httpCode, "在线反馈通道连接受限 (HTTP " + httpCode + ")");
        }
    }

    static StatusQueryResult parseStatusResponse(int httpCode, String responseJson) {
        try {
            JSONObject obj = new JSONObject(responseJson == null ? "" : responseJson);
            boolean ok = obj.optBoolean("ok", false);
            if (httpCode == 200 && ok) {
                JSONArray arr = obj.optJSONArray("items");
                List<RemoteTicketStatus> items = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        RemoteTicketStatus parsed = new RemoteTicketStatus(
                                item.optString("feedbackId", ""),
                                item.optLong("createdAt", 0L),
                                item.optString("category", ""),
                                item.optString("categoryLabel", ""),
                                item.optString("brandId", ""),
                                item.optString("brandName", ""),
                                item.optString("summary", ""),
                                item.optString("status", FeedbackHistoryStore.STATUS_PENDING),
                                item.optString("replyContent", ""),
                                item.isNull("repliedAt") ? 0L : item.optLong("repliedAt", 0L),
                                item.isNull("updatedAt") ? 0L : item.optLong("updatedAt", 0L)
                        );
                        if (!parsed.feedbackId().isEmpty()) {
                            items.add(parsed);
                        }
                    }
                }
                return StatusQueryResult.ok(items);
            }
            String code = obj.optString("code", "HTTP_" + httpCode);
            String msg = obj.optString("message", "进度同步暂不可用 (HTTP " + httpCode + ")");
            return StatusQueryResult.failed(code, msg);
        } catch (JSONException nonJson) {
            return StatusQueryResult.failed("HTTP_" + httpCode, "进度同步通道受限 (HTTP " + httpCode + ")");
        }
    }

    static SubmitResult submit(Payload payload) {
        return submitToGateway(DEFAULT_BASE_URL, payload);
    }

    static SubmitResult submitToGateway(String baseUrl, Payload payload) {
        String normalizedBase = (baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim())
                .replaceAll("/+$", "");
        SubmitResult lastFailure = SubmitResult.failed("NETWORK_ERROR", "网络连接超时");
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return lastFailure;
                }
            }
            try {
                ChallengeTicket ticket = fetchChallenge(normalizedBase + "/v1/challenge");
                String nonce = solveProofOfWork(
                        ticket.challenge(), ticket.difficulty(), DEFAULT_MAX_POW_ITERATIONS);
                JSONObject body = buildSubmitBody(payload, ticket.challenge(), nonce);
                SubmitResult result = postSubmit(normalizedBase + "/v1/submit", body.toString());
                if (result.success() || !isRetryableCode(result.code())) {
                    return result;
                }
                lastFailure = result;
            } catch (IOException | JSONException transientErr) {
                lastFailure = SubmitResult.failed("NETWORK_ERROR",
                        transientErr.getMessage() == null ? "网络连接异常" : transientErr.getMessage());
            }
        }
        return lastFailure;
    }

    static StatusQueryResult fetchStatuses(List<FeedbackHistoryStore.Entry> entries) {
        return fetchStatusesFromGateway(DEFAULT_BASE_URL, entries);
    }

    static StatusQueryResult fetchStatusesFromGateway(String baseUrl,
                                                      List<FeedbackHistoryStore.Entry> entries) {
        if (!FeedbackHistoryStore.hasRemoteQueryableEntries(entries)) {
            return StatusQueryResult.ok(List.of());
        }
        String normalizedBase = (baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim())
                .replaceAll("/+$", "");
        StatusQueryResult lastFailure = StatusQueryResult.failed("NETWORK_ERROR", "网络连接超时");
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return lastFailure;
                }
            }
            try {
                JSONObject body = buildStatusQueryBody(entries);
                StatusQueryResult result = postStatusQuery(normalizedBase + "/v1/status", body.toString());
                if (result.success() || !isRetryableCode(result.code())) {
                    return result;
                }
                lastFailure = result;
            } catch (IOException | JSONException transientErr) {
                lastFailure = StatusQueryResult.failed("NETWORK_ERROR",
                        transientErr.getMessage() == null ? "网络连接异常" : transientErr.getMessage());
            }
        }
        return lastFailure;
    }

    static StatusQueryResult fetchSingleTicketByRecovery(FeedbackHistoryStore.RecoveryTicket ticket) {
        if (ticket == null || !ticket.isValid()) {
            return StatusQueryResult.failed("INVALID_TOKEN", "请输入包含反馈单号与 32 位查询码的完整找回码");
        }
        FeedbackHistoryStore.Entry probe = new FeedbackHistoryStore.Entry(
                ticket.feedbackId(), ticket.userToken(), 0L, "other", "", "", "",
                FeedbackHistoryStore.STATUS_PENDING, "", 0L, 0L, false);
        return fetchStatuses(List.of(probe));
    }

    private static boolean isRetryableCode(String code) {
        if (code == null) return true;
        return code.startsWith("HTTP_5") || "INTERNAL_ERROR".equals(code) || "NETWORK_ERROR".equals(code);
    }

    private static ChallengeTicket fetchChallenge(String endpoint) throws IOException {
        HttpsURLConnection conn = openConnection(endpoint, "GET");
        try {
            int status = conn.getResponseCode();
            String body = readResponseText(conn, status);
            return parseChallengeResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static SubmitResult postSubmit(String endpoint, String jsonPayload) throws IOException {
        byte[] utf8 = jsonPayload.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection conn = openConnection(endpoint, "POST");
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(utf8.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(utf8);
            }
            int status = conn.getResponseCode();
            String body = readResponseText(conn, status);
            return parseSubmitResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static StatusQueryResult postStatusQuery(String endpoint, String jsonPayload) throws IOException {
        byte[] utf8 = jsonPayload.getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection conn = openConnection(endpoint, "POST");
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(utf8.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(utf8);
            }
            int status = conn.getResponseCode();
            String body = readResponseText(conn, status);
            return parseStatusResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static HttpsURLConnection openConnection(String urlString, String method) throws IOException {
        URL url = new URL(urlString);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("仅允许 HTTPS 加密反馈连接");
        }
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setUseCaches(false);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty(CLIENT_HEADER_NAME, CLIENT_HEADER_VALUE);
        conn.setRequestProperty("Accept", "application/json");
        return conn;
    }

    private static String readResponseText(HttpsURLConnection conn, int status) throws IOException {
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (stream == null) return "";
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > MAX_RESPONSE_BYTES) {
                    throw new IOException("服务端响应超出预期大小");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String formatClipboardFallback(Payload payload, String failureReason) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("【口袋车控 · 意见反馈与脱敏诊断】\n");
        sb.append("分类：").append(payload.category().label).append('\n');
        sb.append("品牌：").append(payload.brandName()).append(" (").append(payload.brandId()).append(")\n");
        sb.append("版本：Phone ").append(payload.appVersion());
        if (!payload.wearVersion().isEmpty()) {
            sb.append(" / Wear ").append(payload.wearVersion());
        }
        sb.append(" · 通道 ").append(payload.wearModeId().toUpperCase(Locale.ROOT)).append('\n');
        sb.append("机型：").append(payload.deviceModel()).append('\n');
        if (!payload.contact().isEmpty()) {
            sb.append("联系：").append(payload.contact()).append('\n');
        }
        SnapshotBrief snapBrief = inspectSnapshot(payload.snapshotJson());
        if (snapBrief != null) {
            sb.append("组件快照：已采集 ").append(snapBrief.displayTargetName())
                    .append(" (").append(snapBrief.frameCount()).append(" 帧 · 约 ")
                    .append(snapBrief.approxKb()).append(" KB，可在弹窗导出 .pccsnap.json 文件)\n");
        }
        if (failureReason != null && !failureReason.isBlank()) {
            sb.append("离线原因：").append(failureReason.trim()).append('\n');
        }
        sb.append("\n【问题描述】\n").append(payload.summary()).append('\n');
        if (!payload.diagnosticsText().isEmpty()) {
            sb.append("\n【脱敏运行诊断包】\n").append(payload.diagnosticsText());
        }
        return sb.toString();
    }

    private static String safeTrim(String raw, int maxChars) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars);
    }

    private static String trimCodePoints(String raw, int maxCodePoints) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        int count = trimmed.codePointCount(0, trimmed.length());
        if (count <= maxCodePoints) return trimmed;
        int endIndex = trimmed.offsetByCodePoints(0, maxCodePoints);
        return trimmed.substring(0, endIndex);
    }

    static String truncateUtf8Safely(String raw, int maxUtf8Bytes) {
        if (raw == null || raw.isEmpty()) return "";
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxUtf8Bytes) return raw;
        int lo = 0;
        int hi = raw.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            int candidateEnd = Character.isHighSurrogate(raw.charAt(mid - 1)) ? mid - 1 : mid;
            if (raw.substring(0, candidateEnd).getBytes(StandardCharsets.UTF_8).length <= maxUtf8Bytes) {
                lo = candidateEnd;
            } else {
                hi = mid - 1;
            }
        }
        return raw.substring(0, lo);
    }
}
