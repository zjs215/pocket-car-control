package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Captures strictly desensitized runtime {@link View} hierarchy snapshots (single-frame or
 * dual-frame A/B diff) from hosted official AppWidgets for zero-APK crowdsourced brand adaptation.
 */
final class WidgetSnapshotDumper {
    static final String SCHEMA = "pcc-widget-snapshot/v1";
    static final int MAX_NODES = 256;
    static final int MAX_DEPTH = 16;
    static final int MAX_UNIQUE_ICONS = 32;

    private static final DateTimeFormatter UTC_SECOND =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private WidgetSnapshotDumper() {}

    record EnvMeta(String appVersionName, int appVersionCode, int sdkInt,
                   boolean nightMode, int densityDpi, int hostWidthDp, int hostHeightDp) {
        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("appVersionName", appVersionName)
                    .put("appVersionCode", appVersionCode)
                    .put("sdkInt", sdkInt)
                    .put("nightMode", nightMode)
                    .put("densityDpi", densityDpi)
                    .put("hostWidthDp", hostWidthDp)
                    .put("hostHeightDp", hostHeightDp);
        }
    }

    record TargetMeta(String source, String brandId, String appLabel, String packageName,
                      long officialVersionCode, String officialVersionName, String certificateSha256,
                      String provider, String configure, int minWidthDp, int minHeightDp,
                      String initialLayout) {
        TargetMeta(String source, String brandId, String packageName,
                   long officialVersionCode, String officialVersionName, String certificateSha256,
                   String provider, String configure, int minWidthDp, int minHeightDp,
                   String initialLayout) {
            this(source, brandId, "", packageName, officialVersionCode, officialVersionName,
                    certificateSha256, provider, configure, minWidthDp, minHeightDp, initialLayout);
        }

        TargetMeta {
            appLabel = appLabel == null ? "" : appLabel.trim();
        }

        JSONObject toJson() throws JSONException {
            JSONObject out = new JSONObject()
                    .put("source", source)
                    .put("brandId", brandId)
                    .put("packageName", packageName)
                    .put("officialVersionCode", officialVersionCode)
                    .put("officialVersionName", officialVersionName)
                    .put("certificateSha256", certificateSha256)
                    .put("provider", provider)
                    .put("configure", configure)
                    .put("minWidthDp", minWidthDp)
                    .put("minHeightDp", minHeightDp)
                    .put("initialLayout", initialLayout);
            if (!appLabel.isEmpty()) {
                out.put("appLabel", appLabel);
            }
            return out;
        }
    }

    record ProgressReading(int min, int max, int progress, boolean indeterminate) {
        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("min", min)
                    .put("max", max)
                    .put("val", progress)
                    .put("indeterminate", indeterminate);
        }
    }

    record IconSample(String digest16, String png48Base64) {}

    /**
     * Single sanitized node in a widget hierarchy. {@code ephemeralValueHash} is kept only in RAM
     * for A/B frame diffing and is never written to JSON.
     */
    record NodeSnapshot(String path, String simpleClass, String idEntry, String visibility,
                        boolean clickable, boolean enabled, int[] boundsPermille,
                        String maskedText, String maskedDesc, String ephemeralValueHash,
                        ProgressReading progress, IconSample icon, String imageSkipped,
                        List<String> hints) {}

    record FrameSnapshot(String label, String capturedAtUtc, String rootLayout, long revision,
                         boolean nightMode, int rootWidthPx, int rootHeightPx,
                         List<NodeSnapshot> nodes, boolean truncated) {
        int clickableVisibleCount() {
            int count = 0;
            for (NodeSnapshot node : nodes) {
                if ("V".equals(node.visibility()) && node.clickable()) count++;
            }
            return count;
        }

        int sampledIconCount() {
            int count = 0;
            for (NodeSnapshot node : nodes) {
                if (node.icon() != null) count++;
            }
            return count;
        }

        int childClickableVisibleCount() {
            int count = 0;
            for (NodeSnapshot node : nodes) {
                if (!"0".equals(node.path()) && "V".equals(node.visibility()) && node.clickable()) {
                    count++;
                }
            }
            return count;
        }

        boolean hasVisibleUnavailableGate() {
            for (NodeSnapshot node : nodes) {
                if ("V".equals(node.visibility()) && node.hints().contains("unavailable_gate")) {
                    return true;
                }
            }
            return false;
        }

        int uniqueIconCount() {
            java.util.Set<String> keys = new java.util.HashSet<>();
            for (NodeSnapshot node : nodes) {
                if (node.icon() != null && !node.icon().digest16().isEmpty()) {
                    String key = node.icon().png48Base64().isEmpty()
                            ? node.icon().digest16()
                            : node.icon().png48Base64();
                    keys.add(key);
                }
            }
            return keys.size();
        }

        boolean isReadyRealState() {
            return revision >= 2L && childClickableVisibleCount() > 0 && !hasVisibleUnavailableGate();
        }

        FrameSnapshot withLabel(String newLabel) {
            if (Objects.equals(this.label, newLabel)) return this;
            return new FrameSnapshot(newLabel, capturedAtUtc, rootLayout, revision, nightMode,
                    rootWidthPx, rootHeightPx, nodes, truncated);
        }
    }

    enum GuidanceStage {
        WAITING_REAL_STATE,
        READY_FOR_INTERACTION,
        CAPTURED_ALL_FRAMES
    }

    enum AutoCaptureResult {
        IGNORED_DEBOUNCE,
        IGNORED_DUPLICATE,
        UPDATED_SKELETON,
        CAPTURED_FRAME_A,
        CAPTURED_FRAME_B,
        CAPTURED_FRAME_C,
        FULL
    }

    static final long DEFAULT_AUTO_CAPTURE_DEBOUNCE_MS = 600L;

    static GuidanceStage evaluateGuidance(FrameSnapshot liveOrLatest, int capturedFrameCount, boolean frameALocked) {
        if (frameALocked && capturedFrameCount >= 3) {
            return GuidanceStage.CAPTURED_ALL_FRAMES;
        }
        if (frameALocked || (liveOrLatest != null && liveOrLatest.isReadyRealState())) {
            return GuidanceStage.READY_FOR_INTERACTION;
        }
        return GuidanceStage.WAITING_REAL_STATE;
    }

    static String statusBarText(FrameSnapshot liveOrLatest) {
        if (liveOrLatest == null) {
            return "rev - · 子级可点 0 · 图标 0";
        }
        return "rev " + liveOrLatest.revision()
                + " · 子级可点 " + liveOrLatest.childClickableVisibleCount()
                + " · 图标 " + liveOrLatest.uniqueIconCount();
    }

    static String guidanceMessage(FrameSnapshot liveOrLatest, int capturedFrameCount, boolean frameALocked) {
        GuidanceStage stage = evaluateGuidance(liveOrLatest, capturedFrameCount, frameALocked);
        return switch (stage) {
            case WAITING_REAL_STATE -> {
                if (liveOrLatest == null) {
                    yield "等待组件渲染：请先确认官方 App 已登录并绑定车辆，或点击组件刷新出真实车况。";
                }
                yield "当前仍停在初始或未就绪帧：请先确认官方 App 已登录并绑定车辆，或等待/点击组件刷新出真实车况（此时直接导出将作为骨架帧兜底）。";
            }
            case READY_FOR_INTERACTION -> "已进入真实态并自动锁定对比帧：可手动点一下组件上的车控或刷新按钮（如有组件内确认弹窗，弹出后再点确认），系统会自动记录对比帧。";
            case CAPTURED_ALL_FRAMES -> "已自动采集全部 3 帧对比快照（frame_a / frame_b / frame_c），核对跳转开关后即可导出。";
        };
    }

    record DiffSummary(boolean layoutChanged, List<String> valueChanged,
                       List<String> visibilityChanged, List<String> iconChanged,
                       List<String> clickableChanged) {
        int totalChanges() {
            return (layoutChanged ? 1 : 0)
                    + valueChanged.size()
                    + visibilityChanged.size()
                    + iconChanged.size()
                    + clickableChanged.size();
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("layoutChanged", layoutChanged)
                    .put("valueChanged", new JSONArray(valueChanged))
                    .put("visibilityChanged", new JSONArray(visibilityChanged))
                    .put("iconChanged", new JSONArray(iconChanged))
                    .put("clickableChanged", new JSONArray(clickableChanged));
        }
    }

    /**
     * Stateful in-memory multi-frame capture session holding Frame A (or latest initial skeleton
     * fallback), optional Frame B, optional Frame C, and foreground-redirect annotation.
     */
    static final class Session {
        private final byte[] sessionSalt = new byte[16];
        private final EnvMeta env;
        private final TargetMeta target;
        private FrameSnapshot frameA;
        private FrameSnapshot frameB;
        private FrameSnapshot frameC;
        private boolean frameALocked;
        private boolean redirectedToOfficialApp;
        private long lastAutoCaptureMs = -1L;
        private long autoCaptureDebounceMs = DEFAULT_AUTO_CAPTURE_DEBOUNCE_MS;

        Session(EnvMeta env, TargetMeta target) {
            new SecureRandom().nextBytes(sessionSalt);
            this.env = Objects.requireNonNull(env);
            this.target = Objects.requireNonNull(target);
        }

        byte[] sessionSalt() { return sessionSalt.clone(); }
        TargetMeta target() { return target; }
        FrameSnapshot frameA() { return frameA; }
        FrameSnapshot frameB() { return frameB; }
        FrameSnapshot frameC() { return frameC; }
        boolean isFrameALocked() { return frameALocked; }
        boolean isSkeletonFallback() { return frameA != null && !frameALocked; }
        boolean redirectedToOfficialApp() { return redirectedToOfficialApp; }

        void setRedirectedToOfficialApp(boolean redirected) {
            this.redirectedToOfficialApp = redirected;
        }

        void setAutoCaptureDebounceMs(long debounceMs) {
            this.autoCaptureDebounceMs = Math.max(0L, debounceMs);
        }

        int capturedFrameCount() {
            int count = 0;
            if (frameA != null) count++;
            if (frameB != null) count++;
            if (frameC != null) count++;
            return count;
        }

        void setFrameA(FrameSnapshot frame) {
            FrameSnapshot nonNull = Objects.requireNonNull(frame);
            this.frameA = nonNull;
            this.frameALocked = nonNull.isReadyRealState();
            this.frameB = null;
            this.frameC = null;
            this.lastAutoCaptureMs = -1L;
        }

        void setFrameB(FrameSnapshot frame) {
            if (this.frameA == null) {
                setFrameA(frame);
            } else {
                this.frameB = Objects.requireNonNull(frame);
            }
        }

        void setFrameC(FrameSnapshot frame) {
            if (this.frameA == null) {
                setFrameA(frame);
            } else if (this.frameB == null) {
                this.frameB = Objects.requireNonNull(frame);
            } else {
                this.frameC = Objects.requireNonNull(frame);
            }
        }

        void resetCapturedFrames() {
            this.frameA = null;
            this.frameB = null;
            this.frameC = null;
            this.frameALocked = false;
            this.lastAutoCaptureMs = -1L;
        }

        /**
         * Automatically captures {@code frame_a} on the first ready real state (keeping the latest
         * initial frame as a skeleton fallback), then debounces and deduplicates subsequent
         * substantive changes into {@code frame_b} and {@code frame_c}.
         */
        AutoCaptureResult autoIngestFrame(FrameSnapshot candidate, long nowMs) {
            FrameSnapshot incoming = Objects.requireNonNull(candidate);
            if (!frameALocked) {
                if (incoming.isReadyRealState()) {
                    this.frameA = incoming.withLabel("frame_a");
                    this.frameALocked = true;
                    this.frameB = null;
                    this.frameC = null;
                    this.lastAutoCaptureMs = nowMs;
                    return AutoCaptureResult.CAPTURED_FRAME_A;
                }
                this.frameA = incoming.withLabel("frame_a");
                return AutoCaptureResult.UPDATED_SKELETON;
            }
            if (frameB != null && frameC != null) {
                return AutoCaptureResult.FULL;
            }
            if (lastAutoCaptureMs >= 0L && nowMs - lastAutoCaptureMs < autoCaptureDebounceMs) {
                return AutoCaptureResult.IGNORED_DEBOUNCE;
            }
            FrameSnapshot anchor = frameB != null ? frameB : frameA;
            DiffSummary delta = computeDiff(anchor, incoming);
            if (delta.totalChanges() == 0) {
                return AutoCaptureResult.IGNORED_DUPLICATE;
            }
            if (frameB == null) {
                this.frameB = incoming.withLabel("frame_b");
                this.lastAutoCaptureMs = nowMs;
                return AutoCaptureResult.CAPTURED_FRAME_B;
            }
            this.frameC = incoming.withLabel("frame_c");
            this.lastAutoCaptureMs = nowMs;
            return AutoCaptureResult.CAPTURED_FRAME_C;
        }

        DiffSummary diff() {
            if (frameA == null || frameB == null) return null;
            return computeDiff(frameA, frameB);
        }

        String summaryLine() {
            if (frameA == null) return "尚未采集快照帧";
            String base = (frameALocked ? "帧 A：" : "帧 A（骨架兜底）：") + frameA.nodes().size() + " 节点 · "
                    + frameA.childClickableVisibleCount() + " 子级可点 · "
                    + frameA.uniqueIconCount() + " 图标";
            if (frameB == null) return frameALocked ? base + "（等待触发帧 B）" : base;
            DiffSummary d = diff();
            String withB = base + " ｜ 帧 B：" + frameB.nodes().size() + " 节点 · 检出 "
                    + (d == null ? 0 : d.totalChanges()) + " 处差分变化";
            if (frameC == null) return withB;
            DiffSummary dBC = computeDiff(frameB, frameC);
            return withB + " ｜ 帧 C：" + frameC.nodes().size() + " 节点（+" + dBC.totalChanges() + "）";
        }

        String toJsonString(int indentSpaces) {
            try {
                JSONObject root = toJson();
                return indentSpaces > 0 ? root.toString(indentSpaces) : root.toString();
            } catch (JSONException unexpected) {
                throw new IllegalStateException("Failed to serialize widget snapshot", unexpected);
            }
        }

        JSONObject toJson() throws JSONException {
            Map<String, String> iconKeyToId = new LinkedHashMap<>();
            JSONObject iconsDict = new JSONObject();

            JSONArray framesJson = new JSONArray();
            if (frameA != null) {
                framesJson.put(serializeFrame(frameA, iconKeyToId, iconsDict));
            }
            if (frameB != null) {
                framesJson.put(serializeFrame(frameB, iconKeyToId, iconsDict));
            }
            if (frameC != null) {
                framesJson.put(serializeFrame(frameC, iconKeyToId, iconsDict));
            }

            JSONObject out = new JSONObject()
                    .put("schema", SCHEMA)
                    .put("exportedAtUtc", UTC_SECOND.format(Instant.now()))
                    .put("privacyNotice", "所有非白名单文本、车牌、VIN、手机号、地址及车型大图均已在端侧本地脱敏剔除")
                    .put("redirectedToOfficialApp", redirectedToOfficialApp)
                    .put("environment", env.toJson())
                    .put("target", target.toJson())
                    .put("icons", iconsDict)
                    .put("frames", framesJson);

            DiffSummary diff = diff();
            if (diff != null) {
                out.put("diff", diff.toJson());
            }
            if (frameB != null && frameC != null) {
                out.put("diffBC", computeDiff(frameB, frameC).toJson());
            }
            return out;
        }

        private static JSONObject serializeFrame(FrameSnapshot frame,
                                                 Map<String, String> iconKeyToId,
                                                 JSONObject iconsDict) throws JSONException {
            JSONArray nodesArray = new JSONArray();
            for (NodeSnapshot node : frame.nodes()) {
                JSONObject item = new JSONObject()
                        .put("path", node.path())
                        .put("cls", node.simpleClass())
                        .put("vis", node.visibility());
                if (!node.idEntry().isEmpty()) item.put("id", node.idEntry());
                if (node.clickable()) item.put("click", true);
                if (!node.enabled()) item.put("enabled", false);
                if (node.boundsPermille() != null && node.boundsPermille().length == 4) {
                    JSONArray bounds = new JSONArray();
                    for (int v : node.boundsPermille()) bounds.put(v);
                    item.put("bounds", bounds);
                }
                if (!node.maskedText().isEmpty()) item.put("text", node.maskedText());
                if (!node.maskedDesc().isEmpty()) item.put("desc", node.maskedDesc());
                if (node.progress() != null) item.put("progress", node.progress().toJson());
                if (node.icon() != null && !node.icon().digest16().isEmpty()) {
                    String iconId = registerIcon(node.icon(), iconKeyToId, iconsDict);
                    item.put("digest16", node.icon().digest16());
                    if (!iconId.isEmpty()) item.put("iconRef", iconId);
                } else if (!node.imageSkipped().isEmpty()) {
                    item.put("imageSkipped", node.imageSkipped());
                }
                if (!node.hints().isEmpty()) {
                    item.put("hints", new JSONArray(node.hints()));
                }
                nodesArray.put(item);
            }
            return new JSONObject()
                    .put("label", frame.label())
                    .put("capturedAtUtc", frame.capturedAtUtc())
                    .put("rootLayout", frame.rootLayout())
                    .put("revision", frame.revision())
                    .put("nightMode", frame.nightMode())
                    .put("rootSizePx", new JSONArray().put(frame.rootWidthPx()).put(frame.rootHeightPx()))
                    .put("nodeCount", frame.nodes().size())
                    .put("truncated", frame.truncated())
                    .put("nodes", nodesArray);
        }

        private static String registerIcon(IconSample sample,
                                           Map<String, String> iconKeyToId,
                                           JSONObject iconsDict) throws JSONException {
            String key = sample.png48Base64().isEmpty() ? sample.digest16() : sample.png48Base64();
            String existing = iconKeyToId.get(key);
            if (existing != null) return existing;
            if (iconKeyToId.size() >= MAX_UNIQUE_ICONS) return "";
            String nextId = "ic_" + (iconKeyToId.size() + 1);
            iconKeyToId.put(key, nextId);
            JSONObject entry = new JSONObject().put("digest16", sample.digest16());
            if (!sample.png48Base64().isEmpty()) {
                entry.put("png48", sample.png48Base64());
            }
            iconsDict.put(nextId, entry);
            return nextId;
        }
    }

    static DiffSummary computeDiff(FrameSnapshot first, FrameSnapshot second) {
        boolean layoutChanged = !Objects.equals(first.rootLayout(), second.rootLayout());
        Map<String, NodeSnapshot> firstByPath = new LinkedHashMap<>();
        for (NodeSnapshot node : first.nodes()) {
            firstByPath.put(nodeKey(node), node);
        }
        List<String> valueChanged = new ArrayList<>();
        List<String> visibilityChanged = new ArrayList<>();
        List<String> iconChanged = new ArrayList<>();
        List<String> clickableChanged = new ArrayList<>();

        for (NodeSnapshot next : second.nodes()) {
            String key = nodeKey(next);
            NodeSnapshot prev = firstByPath.get(key);
            if (prev == null) {
                visibilityChanged.add(formatNodeLabel(next) + ": NEW(" + next.visibility() + ")");
                continue;
            }
            if (!Objects.equals(prev.visibility(), next.visibility())) {
                visibilityChanged.add(formatNodeLabel(next) + ": " + prev.visibility() + " -> " + next.visibility());
            }
            if (prev.clickable() != next.clickable()) {
                clickableChanged.add(formatNodeLabel(next) + ": " + prev.clickable() + " -> " + next.clickable());
            }
            boolean textDiff = !Objects.equals(prev.ephemeralValueHash(), next.ephemeralValueHash())
                    || !Objects.equals(prev.maskedText(), next.maskedText())
                    || !Objects.equals(prev.maskedDesc(), next.maskedDesc());
            boolean progressDiff = !Objects.equals(prev.progress(), next.progress());
            if (textDiff || progressDiff) {
                valueChanged.add(formatNodeLabel(next));
            }
            String prevDigest = prev.icon() == null ? "" : prev.icon().digest16();
            String nextDigest = next.icon() == null ? "" : next.icon().digest16();
            if (!Objects.equals(prevDigest, nextDigest)) {
                iconChanged.add(formatNodeLabel(next));
            }
        }
        return new DiffSummary(layoutChanged, valueChanged, visibilityChanged, iconChanged, clickableChanged);
    }

    private static String nodeKey(NodeSnapshot node) {
        return node.idEntry().isEmpty() ? "path:" + node.path() : node.path() + "#" + node.idEntry();
    }

    private static String formatNodeLabel(NodeSnapshot node) {
        return node.idEntry().isEmpty() ? node.path() : node.path() + "(" + node.idEntry() + ")";
    }

    static int pxToDp(int px, float density) {
        if (px <= 0) return 0;
        if (density <= 0f) return px;
        return Math.max(1, Math.round(px / density));
    }

    static EnvMeta captureEnv(Context context, int hostWidthDp, int hostHeightDp) {
        Configuration cfg = context.getResources().getConfiguration();
        boolean night = (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int dpi = context.getResources().getDisplayMetrics().densityDpi;
        return new EnvMeta(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT,
                night, dpi, hostWidthDp, hostHeightDp);
    }

    static TargetMeta inspectTargetMeta(Context context, String source, String brandId,
                                        String fallbackPkg, String fallbackProvider,
                                        AppWidgetProviderInfo info) {
        PackageManager pm = context.getPackageManager();
        ComponentName providerComp = info != null && info.provider != null ? info.provider
                : (fallbackPkg != null && fallbackProvider != null
                        ? new ComponentName(fallbackPkg, fallbackProvider) : null);
        String pkg = providerComp != null ? providerComp.getPackageName()
                : (fallbackPkg == null ? "" : fallbackPkg);
        String providerName = providerComp != null ? providerComp.getClassName()
                : (fallbackProvider == null ? "" : fallbackProvider);
        String configureName = info != null && info.configure != null ? info.configure.getClassName() : "";
        float density = context.getResources().getDisplayMetrics().density;
        int minW = info != null ? pxToDp(info.minWidth, density) : 0;
        int minH = info != null ? pxToDp(info.minHeight, density) : 0;
        String initialLayout = "";
        if (info != null && info.initialLayout != 0 && !pkg.isEmpty()) {
            initialLayout = resolveExternalEntryName(pm, pkg, info.initialLayout);
        }

        String appLabel = "";
        long versionCode = 0L;
        String versionName = "";
        String certSha256 = "";
        if (!pkg.isEmpty()) {
            try {
                PackageInfo pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                versionCode = pkgInfo.getLongVersionCode();
                versionName = pkgInfo.versionName == null ? "" : pkgInfo.versionName;
                certSha256 = extractSigningCertSha256(pkgInfo.signingInfo);
                if (pkgInfo.applicationInfo != null) {
                    CharSequence loadedLabel = pm.getApplicationLabel(pkgInfo.applicationInfo);
                    if (loadedLabel != null && !loadedLabel.toString().isBlank()) {
                        appLabel = loadedLabel.toString().trim();
                    }
                }
            } catch (PackageManager.NameNotFoundException ignored) {
                // Target app might have been uninstalled while inspecting stale binding.
            }
        }
        return new TargetMeta(source, brandId == null ? "" : brandId, appLabel, pkg, versionCode, versionName,
                certSha256, providerName, configureName, minW, minH, initialLayout);
    }

    static String extractSigningCertSha256(SigningInfo signingInfo) {
        if (signingInfo == null) return "";
        Signature[] signers = signingInfo.getApkContentsSigners();
        if (signers == null || signers.length == 0) {
            signers = signingInfo.getSigningCertificateHistory();
        }
        if (signers == null || signers.length == 0 || signers[0] == null) return "";
        return sha256Hex(signers[0].toByteArray());
    }

    static String sha256Hex(byte[] data) {
        if (data == null || data.length == 0) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            return SnapshotRedactor.toHex(digest, 0, digest.length);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static String resolveExternalEntryName(PackageManager pm, String packageName, int resId) {
        if (resId == 0 || resId == View.NO_ID || packageName == null || packageName.isEmpty()) return "";
        try {
            return pm.getResourcesForApplication(packageName).getResourceEntryName(resId);
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
            return "";
        }
    }

    /**
     * Walks a live {@link View} root (typically {@code AppWidgetHostView} or its inflated root child),
     * capturing VISIBLE, INVISIBLE, and GONE nodes while masking all PII text and excluding hero images.
     */
    static FrameSnapshot captureViewFrame(View hostView, String label, String explicitRootLayout,
                                          long revision, boolean nightMode, byte[] sessionSalt) {
        String nowUtc = UTC_SECOND.format(Instant.now());
        if (hostView == null) {
            return new FrameSnapshot(label, nowUtc, explicitRootLayout == null ? "" : explicitRootLayout,
                    revision, nightMode, 0, 0, List.of(), false);
        }
        View targetRoot = hostView;
        if (hostView instanceof android.appwidget.AppWidgetHostView group && group.getChildCount() == 1) {
            targetRoot = group.getChildAt(0);
        }
        int rootW = Math.max(0, targetRoot.getWidth());
        int rootH = Math.max(0, targetRoot.getHeight());
        String resolvedLayout = explicitRootLayout == null ? "" : explicitRootLayout;
        if (resolvedLayout.isEmpty()) {
            resolvedLayout = resourceEntryName(targetRoot);
        }

        List<NodeSnapshot> nodes = new ArrayList<>();
        boolean[] truncated = new boolean[]{false};
        ViewGroup coordRoot = targetRoot instanceof ViewGroup vg ? vg : null;
        walkView(targetRoot, coordRoot, rootW, rootH, "0", 0, sessionSalt, nodes, truncated);
        return new FrameSnapshot(label, nowUtc, resolvedLayout, revision, nightMode,
                rootW, rootH, List.copyOf(nodes), truncated[0]);
    }

    private static void walkView(View view, ViewGroup coordRoot, int rootW, int rootH,
                                 String path, int depth, byte[] sessionSalt,
                                 List<NodeSnapshot> out, boolean[] truncated) {
        if (view == null) return;
        if (out.size() >= MAX_NODES || depth > MAX_DEPTH) {
            truncated[0] = true;
            return;
        }
        String simpleClass = simpleClassName(view);
        String idEntry = resourceEntryName(view);
        String vis = switch (view.getVisibility()) {
            case View.VISIBLE -> "V";
            case View.INVISIBLE -> "I";
            default -> "G";
        };
        boolean clickable = view.isClickable() && view.hasOnClickListeners();
        boolean enabled = view.isEnabled();
        int[] boundsPermille = computeBoundsPermille(view, coordRoot, rootW, rootH);

        String rawText = "";
        if (view instanceof TextView tv && tv.getText() != null) {
            rawText = tv.getText().toString();
        }
        CharSequence csDesc = view.getContentDescription();
        String rawDesc = csDesc == null ? "" : csDesc.toString();

        String maskedText = SnapshotRedactor.redactText(rawText);
        String maskedDesc = SnapshotRedactor.redactText(rawDesc);
        String ephemeralHash = SnapshotRedactor.ephemeralValueDigest(
                rawText.isEmpty() ? rawDesc : (rawText + "\n" + rawDesc), sessionSalt);

        ProgressReading progress = null;
        if (view instanceof ProgressBar bar) {
            int min = bar.getMin();
            int max = bar.getMax();
            progress = new ProgressReading(min, max, bar.getProgress(), bar.isIndeterminate());
        }

        IconSample iconSample = null;
        String imageSkipped = "";
        if (view instanceof ImageView imageView && imageView.getDrawable() != null) {
            String skip = SnapshotRedactor.shouldSkipIconCapture(
                    idEntry, view.getWidth(), view.getHeight(), rootW, rootH);
            if (!skip.isEmpty()) {
                imageSkipped = skip;
            } else {
                iconSample = sampleDrawable48(imageView.getDrawable());
            }
        }

        List<String> hints = SnapshotRedactor.inferHints(
                simpleClass, idEntry, maskedText, maskedDesc, clickable, progress != null);

        out.add(new NodeSnapshot(path, simpleClass, idEntry, vis, clickable, enabled,
                boundsPermille, maskedText, maskedDesc, ephemeralHash,
                progress, iconSample, imageSkipped, hints));

        if (view instanceof ViewGroup group) {
            int count = group.getChildCount();
            for (int i = 0; i < count; i++) {
                if (out.size() >= MAX_NODES) {
                    truncated[0] = true;
                    break;
                }
                walkView(group.getChildAt(i), coordRoot, rootW, rootH,
                        path + "/" + i, depth + 1, sessionSalt, out, truncated);
            }
        }
    }

    private static IconSample sampleDrawable48(Drawable drawable) {
        int size = 48;
        Rect savedBounds = drawable.copyBounds();
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(0, 0, size, size);
            drawable.draw(new Canvas(bitmap));
            int[] pixels = new int[size * size];
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size);
            String digest16 = SnapshotRedactor.computeIconDigest16(pixels);
            if (digest16.isEmpty()) return null;
            ByteArrayOutputStream png = new ByteArrayOutputStream(512);
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
            String b64 = Base64.getEncoder().encodeToString(png.toByteArray());
            return new IconSample(digest16, b64);
        } catch (RuntimeException renderFailed) {
            return null;
        } finally {
            drawable.setBounds(savedBounds);
            bitmap.recycle();
        }
    }

    private static int[] computeBoundsPermille(View view, ViewGroup coordRoot, int rootW, int rootH) {
        if (rootW <= 0 || rootH <= 0 || view.getWidth() <= 0 || view.getHeight() <= 0) {
            return null;
        }
        Rect rect = new Rect(0, 0, view.getWidth(), view.getHeight());
        if (coordRoot != null && view != coordRoot) {
            try {
                coordRoot.offsetDescendantRectToMyCoords(view, rect);
            } catch (IllegalArgumentException detached) {
                return null;
            }
        }
        int x = clampPermille(Math.round(1000f * rect.left / rootW));
        int y = clampPermille(Math.round(1000f * rect.top / rootH));
        int w = clampPermille(Math.round(1000f * rect.width() / rootW));
        int h = clampPermille(Math.round(1000f * rect.height() / rootH));
        return new int[]{x, y, w, h};
    }

    private static int clampPermille(int value) {
        return Math.max(-500, Math.min(1500, value));
    }

    private static String simpleClassName(View view) {
        if (view instanceof ProgressBar) return "ProgressBar";
        if (view instanceof ImageView) return "ImageView";
        if (view instanceof TextView) return "TextView";
        if (view instanceof android.widget.ViewFlipper) return "ViewFlipper";
        String name = view.getClass().getSimpleName();
        return name.isEmpty() ? view.getClass().getName() : name;
    }

    private static String resourceEntryName(View view) {
        int id = view.getId();
        if (id == View.NO_ID || (id >>> 24) == 0x01) {
            // Skip framework android.R.id.* or missing IDs unless useful; keep android:id prefix if needed.
            if (id == View.NO_ID) return "";
            try {
                return "android:" + view.getResources().getResourceEntryName(id);
            } catch (Resources.NotFoundException ignored) {
                return "";
            }
        }
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }
}
