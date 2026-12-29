package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/**
 * Orchestrates phone-assisted Android/Wear OS watch APK self-updates:
 * <ul>
 *   <li>Aligns watch update offers with the phone/installer channel ({@code stable} vs {@code preview}).</li>
 *   <li>Silently pre-caches {@code wrist-car-control-watch.apk} (~1.14 MiB) over unmetered Wi-Fi
 *       when paired with a watch that supports self-update, verifying SHA-256 and companion signing lineage.</li>
 *   <li>Pushes bounded {@code watch_update_offer} frames over primary SPP and streams binary chunks
 *       over {@link WatchBulkSppRelay} while tracking live wrist progress.</li>
 * </ul>
 */
final class PhoneWatchSelfUpdateCoordinator {
    static final String STABLE_MANIFEST_URL = AppUpdater.UPDATES_MANIFEST_URL;
    static final String PREVIEW_MANIFEST_URL = AppUpdater.MIRROR_BASE + "/updates/preview.json";
    static final String WATCH_ASSET_NAME = AppUpdater.WEAR_WATCH_ASSET_NAME;
    static final String WATCH_CACHE_DIR_NAME = "watch_updates";

    private static final int MAX_OFFER_NOTES_CODE_POINTS = 150;
    private static final int METADATA_TIMEOUT_SECONDS = 15;
    private static final int DOWNLOAD_TIMEOUT_SECONDS = 90;
    private static final long MANIFEST_REFRESH_COOLDOWN_MS = 10L * 60L * 1000L;

    private static final Pattern WEAR_TAG_PATTERN = Pattern.compile(
            "^(?:wear-)?v(\\d{1,6}\\.\\d{1,6}\\.\\d{1,6})(?:-rc\\.(\\d{1,4}))?$");
    private static final Pattern DIGEST_PATTERN = Pattern.compile("^(?:sha256:)?([0-9a-fA-F]{64})$");

    enum Comparison {
        UPDATE,
        CURRENT,
        AHEAD_PREVIEW
    }

    enum RelayPhase {
        IDLE,
        PREPARING_CACHE,
        OFFERED,
        TRANSFERRING,
        VERIFYING,
        COMMITTING,
        AWAITING_WATCH_CONFIRM,
        NEED_WATCH_UNKNOWN_SOURCES,
        NEED_INSTALLER_APPOPS_ONCE,
        LOW_BATTERY_WAIT,
        CANCELLED,
        FAILED
    }

    static final class WatchApkOffer {
        final String tag;
        final String version;
        final long versionCode;
        final String channel;
        final String previewBadge;
        final long size;
        final String sha256;
        final String downloadUrl;
        final String notes;

        WatchApkOffer(String tag,
                      String version,
                      long versionCode,
                      String channel,
                      String previewBadge,
                      long size,
                      String sha256,
                      String downloadUrl,
                      String notes) {
            this.tag = tag == null ? "" : tag.trim();
            this.version = version == null ? "" : version.trim();
            this.versionCode = Math.max(0L, versionCode);
            this.channel = WearInstallerLink.CHANNEL_PREVIEW.equalsIgnoreCase(channel)
                    ? WearInstallerLink.CHANNEL_PREVIEW : WearInstallerLink.CHANNEL_STABLE;
            this.previewBadge = previewBadge == null ? "" : previewBadge.trim();
            this.size = size;
            this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
            this.notes = notes == null ? "" : notes.trim();
        }

        boolean isPreview() {
            return WearInstallerLink.CHANNEL_PREVIEW.equals(channel) || !previewBadge.isEmpty();
        }

        String displayLabel() {
            if (!previewBadge.isEmpty()) {
                return "v" + version + " (" + previewBadge + (versionCode > 0L ? " · #" + versionCode : "") + ")";
            }
            return "v" + version + (versionCode > 0L ? " (#" + versionCode + ")" : "");
        }

        String compactVersionLabel() {
            return previewBadge.isEmpty() ? ("v" + version) : ("v" + version + " " + previewBadge);
        }
    }

    static final class PhoneUiState {
        final boolean watchSelfUpdateSupported;
        final boolean sppConnected;
        final boolean updateAvailable;
        final boolean phoneCached;
        final boolean needsInstallerAppopsOnce;
        final RelayPhase phase;
        final int progressPercent;
        final WatchApkOffer offer;
        final String primaryButtonLabel;
        final String detailLine;

        PhoneUiState(boolean watchSelfUpdateSupported,
                     boolean sppConnected,
                     boolean updateAvailable,
                     boolean phoneCached,
                     boolean needsInstallerAppopsOnce,
                     RelayPhase phase,
                     int progressPercent,
                     WatchApkOffer offer,
                     String primaryButtonLabel,
                     String detailLine) {
            this.watchSelfUpdateSupported = watchSelfUpdateSupported;
            this.sppConnected = sppConnected;
            this.updateAvailable = updateAvailable;
            this.phoneCached = phoneCached;
            this.needsInstallerAppopsOnce = needsInstallerAppopsOnce;
            this.phase = phase;
            this.progressPercent = progressPercent;
            this.offer = offer;
            this.primaryButtonLabel = primaryButtonLabel == null ? "" : primaryButtonLabel;
            this.detailLine = detailLine == null ? "" : detailLine;
        }

        boolean shouldShowDirectWatchUpdateCta() {
            return watchSelfUpdateSupported && (updateAvailable || isActiveSessionPhase(phase));
        }

        boolean isBusy() {
            return phase == RelayPhase.PREPARING_CACHE
                    || phase == RelayPhase.TRANSFERRING
                    || phase == RelayPhase.VERIFYING
                    || phase == RelayPhase.COMMITTING;
        }

        private static boolean isActiveSessionPhase(RelayPhase phase) {
            return phase == RelayPhase.PREPARING_CACHE
                    || phase == RelayPhase.TRANSFERRING
                    || phase == RelayPhase.VERIFYING
                    || phase == RelayPhase.COMMITTING
                    || phase == RelayPhase.AWAITING_WATCH_CONFIRM
                    || phase == RelayPhase.NEED_WATCH_UNKNOWN_SOURCES
                    || phase == RelayPhase.NEED_INSTALLER_APPOPS_ONCE
                    || phase == RelayPhase.LOW_BATTERY_WAIT;
        }
    }

    interface Host {
        WearDeviceMode wearDeviceMode();
        WearVersionTracker.Snapshot wearVersionSnapshot();
        boolean isCarControlBusy();
        void sendToWatchSpp(WearTransport.Session session, String jsonFrame);
        void broadcastToAllWatchSpp(String jsonFrame);
        void recordUiEvent(String title, String detail, boolean warning);
        void onStateChanged();
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main;
    private final Host host;
    private final WatchBulkSppRelay bulkRelay;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PhoneWatchSelfUpdate");
        t.setDaemon(true);
        return t;
    });

    private WatchApkOffer latestOffer;
    private File cachedApkFile;
    private String cachedApkSha256 = "";
    private long cachedApkVersionCode;
    private long lastManifestFetchMs;
    private boolean fetchingOrDownloading;
    // Main-thread ownership. A completed cache fill may be reused, but only the matching
    // session and package can consume a user's one-shot permission to start the transfer.
    record Start(WearTransport.Session session, String requestId, String phoneStart,
                 long code, String sha, boolean wifiOnly) {
        boolean matches(WearTransport.Session connected, WatchApkOffer offer) {
            return connected != null && (session == null || session.equals(connected))
                    && offer != null && (code <= 0 || code == offer.versionCode)
                    && (sha.isEmpty() || sha.equals(offer.sha256));
        }

        boolean accepts(WearTransport.Session sender, BandMessage.WatchUpdateProgress progress) {
            return (session == null || session.equals(sender))
                    && (requestId.isEmpty() || requestId.equals(progress.requestId()))
                    && (code <= 0 || code == progress.targetCode());
        }
    }

    private Start pendingStart;
    private String cancelledRequest = "";
    private boolean wifiOnly;
    private ConnectivityManager.NetworkCallback wifiCallback;
    private final Runnable waitExpired = () -> {
        if (pendingStart != null) failPreparation("等待手机 Wi-Fi 超时，点击重试");
    };
    private RelayPhase phase = RelayPhase.IDLE;
    private int progressPercent;
    private String statusMessage = "";
    private WearTransport.Session activeWatchSession;

    PhoneWatchSelfUpdateCoordinator(Context context,
                                    SharedPreferences prefs,
                                    Handler main,
                                    Host host) {
        this.context = context;
        this.prefs = prefs;
        this.main = main;
        this.host = host;
        BooleanSupplier busyGate = () -> this.host == null || this.host.isCarControlBusy();
        this.bulkRelay = new WatchBulkSppRelay(
                context,
                this::resolveCachedApkForBulkRelay,
                busyGate,
                new WatchBulkSppRelay.RelayCallbacks() {
                    @Override
                    public void onRelayStarted(WatchBulkSppRelay.CachedApk apk, long resumeOffset, int totalBytes) {
                        int pct = totalBytes > 0 ? (int) Math.min(99L, resumeOffset * 100L / totalBytes) : 0;
                        main.post(() -> {
                            if (phase == RelayPhase.CANCELLED || activeWatchSession == null) return;
                            phase = RelayPhase.TRANSFERRING;
                            progressPercent = pct;
                            statusMessage = "正在通过蓝牙向手表传输更新包…";
                            notifyChanged();
                        });
                    }

                    @Override
                    public void onRelayProgress(WatchBulkSppRelay.CachedApk apk, long ackedBytes, int totalBytes) {
                        int pct = totalBytes > 0 ? (int) Math.min(99L, ackedBytes * 100L / totalBytes) : 0;
                        main.post(() -> {
                            if (phase == RelayPhase.TRANSFERRING && pct != progressPercent) {
                                progressPercent = pct;
                                notifyChanged();
                            }
                        });
                    }

                    @Override
                    public void onRelayCompleted(WatchBulkSppRelay.CachedApk apk, int totalBytes) {
                        main.post(() -> {
                            if (phase == RelayPhase.TRANSFERRING) {
                                phase = RelayPhase.VERIFYING;
                                progressPercent = 100;
                                statusMessage = "传输完成，等待手表端校验并安装…";
                                notifyChanged();
                            }
                        });
                    }

                    @Override
                    public void onRelayFailed(String reason) {
                        main.post(() -> {
                            if (phase == RelayPhase.TRANSFERRING) {
                                phase = RelayPhase.FAILED;
                                statusMessage = "蓝牙传输中断，点击可断点续传";
                                notifyChanged();
                            }
                        });
                    }
                });
    }

    WatchBulkSppRelay bulkRelay() {
        return bulkRelay;
    }

    void stop() {
        clearStart();
        if (phase == RelayPhase.PREPARING_CACHE) phase = RelayPhase.IDLE;
        bulkRelay.stopListening();
        activeWatchSession = null;
    }

    void onWatchSppDisconnected(WearTransport.Session session) {
        if (activeWatchSession != null && activeWatchSession.equals(session)) {
            clearStart();
            if (phase == RelayPhase.PREPARING_CACHE) phase = RelayPhase.IDLE;
            activeWatchSession = null;
        }
    }

    void onWatchSppHello(WearTransport.Session session, BandMessage helloMessage) {
        if (session == null || session.transport() != ModuleRegistry.Wear.SPP || helloMessage == null) {
            return;
        }
        if (activeWatchSession != null && !session.equals(activeWatchSession)) {
            onWatchSppDisconnected(activeWatchSession);
        }
        activeWatchSession = session;
        BandMessage.WatchSelfUpdateHello su = helloMessage.watchSelfUpdate();
        WearVersionTracker.Store store = WearVersionTracker.prefsStore(prefs);
        if (su != null) {
            wifiOnly = su.wifiOnly();
            WearVersionTracker.recordWatchSelfUpdateHello(
                    store, su.bandCode(), true, su.canInstall());
        } else {
            // Older watch APK (< self-update v1) does not send selfUpdate object.
            WearVersionTracker.recordWatchSelfUpdateHello(store, 0, false, false);
            return;
        }

        // Check if a previously running update just completed on the watch!
        if (latestOffer != null && compareWatchVersion(
                helloMessage.bandApp(), su.bandCode(),
                latestOffer.version, latestOffer.versionCode) != Comparison.UPDATE) {
            if (phase != RelayPhase.IDLE) {
                phase = RelayPhase.IDLE;
                progressPercent = 0;
                statusMessage = "";
                clearStart();
                host.recordUiEvent("手表升级完成",
                        "手表端已更新至 v" + helloMessage.bandApp()
                                + (su.bandCode() > 0 ? " (#" + su.bandCode() + ")" : ""),
                        false);
                notifyChanged();
            }
            return;
        }

        if (latestOffer != null && isWatchOfferApplicableToInstalled(latestOffer)) {
            offerOrStart(session);
        }
        maybeStartBackgroundRefreshAndPreCache(false, false);
    }

    void onWatchUpdateRequest(WearTransport.Session session, BandMessage.WatchUpdateRequest req) {
        if (session == null || session.transport() != ModuleRegistry.Wear.SPP || req == null) return;
        if (activeWatchSession != null && !activeWatchSession.equals(session)) return;
        activeWatchSession = session;
        wifiOnly = req.wifiOnly();
        if ("set_preference".equals(req.mode())) return;
        if (req.bandCode() > 0) {
            WearVersionTracker.recordWatchSelfUpdateHello(
                    WearVersionTracker.prefsStore(prefs),
                    req.bandCode(),
                    true,
                    WearVersionTracker.sppCanInstallPackages(WearVersionTracker.prefsStore(prefs)));
        }
        if ("prepare_and_relay".equals(req.mode()) || "prepare_wifi".equals(req.mode())) {
            prepare(new Start(session, req.requestId(), "", req.targetVersionCode(), req.targetSha(), wifiOnly));
            return;
        }
        if (latestOffer != null && isWatchOfferApplicableToInstalled(latestOffer)) {
            pushOfferToWatch(session, null);
        } else {
            maybeStartBackgroundRefreshAndPreCache(true, false);
        }
    }

    void onWatchUpdateProgress(WearTransport.Session session, BandMessage.WatchUpdateProgress progress) {
        if (session == null || session.transport() != ModuleRegistry.Wear.SPP || progress == null) return;
        if (!session.equals(activeWatchSession)) return;
        if (!cancelledRequest.isEmpty() && cancelledRequest.equals(progress.requestId())) return;
        if (pendingStart != null && !pendingStart.accepts(session, progress)) return;
        if ("downloading".equals(progress.state()) || "error".equals(progress.state())) clearStart();
        WearVersionTracker.recordWatchSelfUpdateHello(
                WearVersionTracker.prefsStore(prefs),
                progress.bandCode(),
                true,
                progress.canInstall());

        switch (progress.state()) {
            case "downloading" -> {
                phase = RelayPhase.TRANSFERRING;
                progressPercent = progress.percent();
                statusMessage = progress.message().isEmpty()
                        ? ("手表正在接收更新 · " + progress.percent() + "%")
                        : progress.message();
            }
            case "verifying" -> {
                phase = RelayPhase.VERIFYING;
                progressPercent = 100;
                statusMessage = "手表正在校验 SHA-256 与签名…";
            }
            case "committing" -> {
                phase = RelayPhase.COMMITTING;
                progressPercent = 100;
                statusMessage = "手表正在执行覆盖安装…";
            }
            case "awaiting_confirm" -> {
                phase = RelayPhase.AWAITING_WATCH_CONFIRM;
                progressPercent = 100;
                statusMessage = "请在手表屏幕点按「安装 / 更新」完成确认";
            }
            case "perm_missing" -> {
                phase = RelayPhase.NEED_WATCH_UNKNOWN_SOURCES;
                progressPercent = 100;
                statusMessage = "请在手表弹出的设置页开启「允许来自此来源的应用」";
            }
            case "perm_missing_need_adb" -> {
                phase = RelayPhase.NEED_INSTALLER_APPOPS_ONCE;
                progressPercent = 100;
                statusMessage = "当前手表系统隐藏了安装开关，请打开「车控安装助手」点一次「一键激活手表自更新权限」";
            }
            case "low_battery_wait" -> {
                phase = RelayPhase.LOW_BATTERY_WAIT;
                progressPercent = 100;
                statusMessage = progress.message().isEmpty()
                        ? "手表电量低于 20%，请放上充电器后在手表点击安装"
                        : progress.message();
            }
            case "cancelled" -> {
                cancelledRequest = progress.requestId();
                clearStart();
                bulkRelay.stopListening();
                phase = RelayPhase.CANCELLED;
                progressPercent = progress.percent();
                statusMessage = "已暂停传输，再次点击可从断点继续";
            }
            case "error" -> {
                phase = RelayPhase.FAILED;
                progressPercent = progress.percent();
                statusMessage = progress.message().isEmpty()
                        ? "手表更新未完成，点击可断点重试"
                        : progress.message();
            }
            default -> {
                return;
            }
        }
        notifyChanged();
    }

    /**
     * Triggered when the user taps the primary "一键升级手表" action on the phone.
     */
    void triggerOneTapWatchUpgrade() {
        if (phase == RelayPhase.TRANSFERRING
                || phase == RelayPhase.VERIFYING
                || phase == RelayPhase.COMMITTING
                || phase == RelayPhase.PREPARING_CACHE) {
            return;
        }
        prepare(new Start(activeWatchSession, "", UUID.randomUUID().toString(),
                latestOffer == null ? 0L : latestOffer.versionCode,
                latestOffer == null ? "" : latestOffer.sha256, wifiOnly));
    }

    private void prepare(Start start) {
        if (phase == RelayPhase.TRANSFERRING || phase == RelayPhase.VERIFYING || phase == RelayPhase.COMMITTING) return;
        if (!cancelledRequest.isEmpty() && cancelledRequest.equals(start.requestId())) return;
        clearStart();
        pendingStart = start;
        if (latestOffer != null && isWatchOfferApplicableToInstalled(latestOffer) && isOfferCachedOnDisk(latestOffer)) {
            phase = RelayPhase.OFFERED;
            statusMessage = activeWatchSession == null ? "安装包已就绪，请打开手表端" : "正在向手表发送更新";
            if (activeWatchSession != null) offerOrStart(activeWatchSession);
            notifyChanged();
            return;
        }
        phase = RelayPhase.PREPARING_CACHE;
        progressPercent = 0;
        if (start.wifiOnly() && !isUnmeteredWifiConnected()) {
            waitForWifi();
            return;
        }
        statusMessage = "手机正在拉取并校验手表安装包…";
        notifyChanged();
        maybeStartBackgroundRefreshAndPreCache(latestOffer == null, !start.wifiOnly());
    }

    private void waitForWifi() {
        if (wifiCallback != null) return;
        statusMessage = "等待手机接入非计费 Wi-Fi，下载后蓝牙直传";
        notifyChanged();
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) {
            failPreparation("无法检查网络，请接入 Wi-Fi 后重试");
            return;
        }
        wifiCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                main.post(() -> {
                    if (wifiCallback != this || pendingStart == null || !isUnmeteredWifiConnected()) return;
                    prepare(pendingStart);
                });
            }
        };
        try {
            manager.registerDefaultNetworkCallback(wifiCallback);
            main.postDelayed(waitExpired, 600_000L);
        } catch (RuntimeException unavailable) {
            failPreparation("无法监听网络，请接入 Wi-Fi 后重试");
        }
    }

    private void clearStart() {
        pendingStart = null;
        if (wifiCallback == null) return;
        main.removeCallbacks(waitExpired);
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            if (manager != null) manager.unregisterNetworkCallback(wifiCallback);
        } catch (RuntimeException ignored) {
            // A callback that failed to register is already inactive.
        }
        wifiCallback = null;
    }

    private void failPreparation(String reason) {
        clearStart();
        phase = RelayPhase.FAILED;
        statusMessage = reason;
        notifyChanged();
    }

    private void offerOrStart(WearTransport.Session session) {
        Start start = pendingStart;
        if (start != null && !start.matches(session, latestOffer)) {
            failPreparation("目标版本已变化，请重新检查升级");
            return;
        }
        boolean ready = start != null && isOfferCachedOnDisk(latestOffer);
        if (ready) clearStart();
        pushOfferToWatch(session, ready ? start : null);
    }

    void maybeRefreshInBackground() {
        WearVersionTracker.Store store = WearVersionTracker.prefsStore(prefs);
        if (!WearVersionTracker.sppSupportsSelfUpdate(store)) {
            return;
        }
        maybeStartBackgroundRefreshAndPreCache(false, false);
    }

    PhoneUiState uiState() {
        WearDeviceMode mode = host == null ? WearDeviceMode.AUTO : host.wearDeviceMode();
        WearVersionTracker.Snapshot snap = host == null ? null : host.wearVersionSnapshot();
        WearVersionTracker.Store store = WearVersionTracker.prefsStore(prefs);
        boolean isWatchTarget = WearVersionTracker.isAndroidWatchContext(mode, snap);
        boolean selfUpdateSupported = isWatchTarget && WearVersionTracker.sppSupportsSelfUpdate(store);
        boolean sppLive = snap != null && snap.liveConnected()
                && WearVersionTracker.LABEL_ANDROID_WATCH.equals(snap.channelLabel());
        boolean hasUpdate = selfUpdateSupported
                && latestOffer != null
                && isWatchOfferApplicableToInstalled(latestOffer);
        boolean cached = hasUpdate && isOfferCachedOnDisk(latestOffer);
        boolean needAppops = phase == RelayPhase.NEED_INSTALLER_APPOPS_ONCE;

        return buildPhoneUiState(
                selfUpdateSupported,
                sppLive,
                hasUpdate,
                cached,
                needAppops,
                phase,
                progressPercent,
                latestOffer,
                statusMessage);
    }

    static PhoneUiState buildPhoneUiState(boolean selfUpdateSupported,
                                          boolean sppLive,
                                          boolean hasUpdate,
                                          boolean phoneCached,
                                          boolean needAppops,
                                          RelayPhase phase,
                                          int progressPercent,
                                          WatchApkOffer offer,
                                          String statusDetail) {
        if (!selfUpdateSupported) {
            return new PhoneUiState(false, sppLive, false, false, false,
                    RelayPhase.IDLE, 0, null, "", "");
        }
        String verTag = offer == null ? "" : offer.compactVersionLabel();
        String primaryLabel;
        String detail = statusDetail == null ? "" : statusDetail;
        switch (phase) {
            case PREPARING_CACHE -> {
                primaryLabel = detail.startsWith("等待手机接入") ? "等待手机 Wi-Fi" : progressPercent > 0
                        ? ("正在拉取手表更新包 · " + progressPercent + "%")
                        : "正在拉取手表更新包…";
            }
            case TRANSFERRING -> {
                primaryLabel = "正在蓝牙升级手表 · " + Math.max(0, Math.min(99, progressPercent)) + "%";
            }
            case VERIFYING -> primaryLabel = "手表正在校验安装包…";
            case COMMITTING -> primaryLabel = "手表正在覆盖安装…";
            case AWAITING_WATCH_CONFIRM -> primaryLabel = "请在手表屏幕点按确认安装";
            case NEED_WATCH_UNKNOWN_SOURCES -> primaryLabel = "请在手表允许安装未知应用后重试";
            case NEED_INSTALLER_APPOPS_ONCE -> primaryLabel = "打开安装助手 · 一键激活手表自更新权限";
            case LOW_BATTERY_WAIT -> primaryLabel = "手表电量低于 20% · 充电后点此继续";
            case FAILED, CANCELLED -> {
                primaryLabel = hasUpdate
                        ? ("断点续传手表更新 " + verTag)
                        : "重试手表更新";
            }
            default -> {
                if (!hasUpdate || offer == null) {
                    return new PhoneUiState(true, sppLive, false, phoneCached, false,
                            phase, 0, offer, "", "");
                }
                if (sppLive) {
                    primaryLabel = "一键升级手表至 " + verTag
                            + (phoneCached ? " · 蓝牙秒传就绪" : "");
                    if (detail.isEmpty()) {
                        detail = phoneCached
                                ? "手机已通过 Wi-Fi 预缓存并校验签名，点击即可蓝牙直传覆盖升级"
                                : "点击后由手机高速拉取安装包并通过蓝牙直传至手表";
                    }
                } else {
                    primaryLabel = phoneCached
                            ? ("手表更新 " + verTag + " 已就绪 · 打开表端即升")
                            : ("预下载手表更新 " + verTag + " · 免电脑升级");
                    if (detail.isEmpty()) {
                        detail = "在手表上打开「腕上车控」连接手机蓝牙后即可自动传输升级";
                    }
                }
            }
        }
        return new PhoneUiState(
                true,
                sppLive,
                hasUpdate,
                phoneCached,
                needAppops,
                phase,
                progressPercent,
                offer,
                primaryLabel,
                detail);
    }

    String diagnosticLine() {
        WearVersionTracker.Store store = WearVersionTracker.prefsStore(prefs);
        int code = WearVersionTracker.sppBandCode(store);
        boolean supported = WearVersionTracker.sppSupportsSelfUpdate(store);
        boolean canInstall = WearVersionTracker.sppCanInstallPackages(store);
        String offerSummary = latestOffer == null
                ? "none"
                : (latestOffer.tag + "(#" + latestOffer.versionCode + ",cached=" + isOfferCachedOnDisk(latestOffer) + ")");
        return "手表自更新: bandCode=" + code
                + " | v1支持=" + supported
                + " | 表端安装权限=" + canInstall
                + " | 候选包=" + offerSummary
                + " | 状态=" + phase.name()
                + (progressPercent > 0 ? ("(" + progressPercent + "%)") : "");
    }

    private void maybeStartBackgroundRefreshAndPreCache(boolean forceManifestFetch,
                                                        boolean allowMeteredDownload) {
        if (fetchingOrDownloading) return;
        long now = System.currentTimeMillis();
        boolean manifestFresh = !forceManifestFetch
                && latestOffer != null
                && (now - lastManifestFetchMs) < MANIFEST_REFRESH_COOLDOWN_MS;
        if (manifestFresh) {
            if (isWatchOfferApplicableToInstalled(latestOffer)
                    && !isOfferCachedOnDisk(latestOffer)
                    && (allowMeteredDownload || isUnmeteredWifiConnected())) {
                startAsyncFetchAndDownload(false, allowMeteredDownload);
            }
            return;
        }
        startAsyncFetchAndDownload(true, allowMeteredDownload);
    }

    private void startAsyncFetchAndDownload(boolean refreshManifest, boolean allowMeteredDownload) {
        fetchingOrDownloading = true;
        Start owner = pendingStart;
        worker.execute(() -> {
            boolean previewAllowed = isPreviewChannelActive();
            WatchApkOffer resolvedOffer = latestOffer;
            String downloadError = null;
            try {
                if (refreshManifest || resolvedOffer == null) {
                    resolvedOffer = fetchEffectiveWatchOfferFromNetwork(previewAllowed);
                }
                final WatchApkOffer offerSnap = resolvedOffer;
                boolean needsUpdate = offerSnap != null && isWatchOfferApplicableOnWorker(offerSnap);
                boolean alreadyCached = offerSnap != null && isOfferCachedOnDisk(offerSnap);
                Network wifi = allowMeteredDownload ? null : unmeteredWifi();
                boolean shouldDownload = shouldSilentPreCache(
                        true,
                        needsUpdate,
                        alreadyCached,
                        allowMeteredDownload || wifi != null,
                        false);
                if (offerSnap != null && shouldDownload) {
                    File downloaded = downloadAndVerifyWatchApk(offerSnap, wifi, pct -> main.post(() -> {
                        if (pendingStart == owner && phase == RelayPhase.PREPARING_CACHE && pct != progressPercent) {
                            progressPercent = pct;
                            notifyChanged();
                        }
                    }));
                    synchronized (PhoneWatchSelfUpdateCoordinator.this) {
                        cachedApkFile = downloaded;
                        cachedApkSha256 = offerSnap.sha256;
                        cachedApkVersionCode = offerSnap.versionCode;
                    }
                }
            } catch (IOException err) {
                downloadError = err.getMessage() == null ? "拉取手表更新包失败" : err.getMessage();
            }

            final WatchApkOffer finalOffer = resolvedOffer;
            final String finalErr = downloadError;
            main.post(() -> {
                fetchingOrDownloading = false;
                if (finalOffer != null) {
                    latestOffer = finalOffer;
                    lastManifestFetchMs = System.currentTimeMillis();
                }
                if (phase == RelayPhase.CANCELLED && pendingStart == null) return;
                boolean applicable = latestOffer != null && isWatchOfferApplicableToInstalled(latestOffer);
                boolean cached = applicable && isOfferCachedOnDisk(latestOffer);
                // A tap can arrive during a silent manifest fetch. Re-evaluate the current
                // request, never inherit an old job's metered permission or auto-start flag.
                if (pendingStart != null && (pendingStart != owner || !cached)) {
                    if (cached || pendingStart != owner) {
                        prepare(pendingStart);
                    } else if (pendingStart.wifiOnly() && !isUnmeteredWifiConnected()) {
                        waitForWifi();
                    } else {
                        failPreparation(finalErr != null ? finalErr : "安装包暂不可用，请重新检查");
                    }
                    return;
                }
                if (applicable) {
                    if (phase == RelayPhase.PREPARING_CACHE || phase == RelayPhase.IDLE) {
                        phase = RelayPhase.OFFERED;
                        statusMessage = cached ? "手表更新包已缓存就绪" : "发现手表新版本 " + latestOffer.displayLabel();
                    }
                    if (activeWatchSession != null) offerOrStart(activeWatchSession);
                }
                notifyChanged();
            });
        });
    }

    private void pushOfferToWatch(WearTransport.Session session, Start start) {
        WatchApkOffer offer = latestOffer;
        if (session == null || offer == null || host == null) return;
        boolean cached = isOfferCachedOnDisk(offer);
        if (cached) {
            bulkRelay.ensureListening();
        }
        try {
            String frame = buildOfferJson(offer, isPreviewChannelActive(), cached, cached ? start : null);
            host.sendToWatchSpp(session, frame);
        } catch (JSONException ignored) {
        }
    }

    private synchronized WatchBulkSppRelay.CachedApk resolveCachedApkForBulkRelay(int requestedVersionCode) {
        WatchApkOffer offer = latestOffer;
        if (offer != null) {
            File candidate = targetCacheFile(context, offer.versionCode, offer.sha256);
            if (candidate != null && candidate.isFile() && candidate.length() == offer.size) {
                cachedApkFile = candidate;
                cachedApkSha256 = offer.sha256;
                cachedApkVersionCode = offer.versionCode;
                return new WatchBulkSppRelay.CachedApk(
                        offer.version, offer.versionCode, candidate, offer.size, offer.sha256);
            }
        }
        if (cachedApkFile != null && cachedApkFile.isFile()) {
            return new WatchBulkSppRelay.CachedApk(
                    offer == null ? "" : offer.version,
                    cachedApkVersionCode,
                    cachedApkFile,
                    cachedApkFile.length(),
                    cachedApkSha256);
        }
        return null;
    }

    private boolean isOfferCachedOnDisk(WatchApkOffer offer) {
        if (offer == null || context == null) return false;
        File target = targetCacheFile(context, offer.versionCode, offer.sha256);
        return target != null && target.isFile() && target.length() == offer.size;
    }

    private boolean isWatchOfferApplicableToInstalled(WatchApkOffer offer) {
        if (offer == null) return false;
        WearVersionTracker.Store store = WearVersionTracker.prefsStore(prefs);
        String installedVer = store.get(WearVersionTracker.KEY_VERSION_SPP);
        String pendingVer = store.get(WearVersionTracker.KEY_PENDING_VERSION_SPP);
        if (AppUpdater.isVersion(pendingVer)
                && (!AppUpdater.isVersion(installedVer) || AppUpdater.compareVersions(pendingVer, installedVer) > 0)) {
            installedVer = pendingVer;
        }
        if (!AppUpdater.isVersion(installedVer)) return false;
        int installedCode = WearVersionTracker.sppBandCode(store);
        return compareWatchVersion(installedVer, installedCode, offer.version, offer.versionCode) == Comparison.UPDATE;
    }

    private boolean isWatchOfferApplicableOnWorker(WatchApkOffer offer) {
        return isWatchOfferApplicableToInstalled(offer);
    }

    private boolean isPreviewChannelActive() {
        if (context == null) return false;
        return WearInstallerLink.queryInstallerChannelSnapshot(context).hasPreviewTrack();
    }

    private boolean isUnmeteredWifiConnected() { return unmeteredWifi() != null; }

    private Network unmeteredWifi() {
        if (context == null) return null;
        try {
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm == null) return null;
            Network active = cm.getActiveNetwork();
            if (active == null) return null;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? active : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void notifyChanged() {
        if (host != null) {
            host.onStateChanged();
        }
    }

    static boolean shouldSilentPreCache(boolean watchSupportsSelfUpdate,
                                        boolean watchNeedsUpdate,
                                        boolean alreadyCached,
                                        boolean unmeteredNetworkAvailable,
                                        boolean transferAlreadyInFlight) {
        return watchSupportsSelfUpdate
                && watchNeedsUpdate
                && !alreadyCached
                && unmeteredNetworkAvailable
                && !transferAlreadyInFlight;
    }

    static Comparison compareWatchVersion(String installedVersion,
                                          long installedCode,
                                          String offerVersion,
                                          long offerCode) {
        if (!AppUpdater.isVersion(offerVersion)) return Comparison.CURRENT;
        if (!AppUpdater.isVersion(installedVersion)) return Comparison.UPDATE;
        int semCmp = AppUpdater.compareVersions(offerVersion, installedVersion);
        if (semCmp > 0) {
            if (offerCode > 0L && installedCode > 0L && offerCode <= installedCode) {
                return Comparison.CURRENT;
            }
            return Comparison.UPDATE;
        }
        if (semCmp == 0) {
            if (offerCode > 0L && installedCode > 0L) {
                if (offerCode > installedCode) return Comparison.UPDATE;
                if (offerCode < installedCode) return Comparison.AHEAD_PREVIEW;
            }
            return Comparison.CURRENT;
        }
        return Comparison.AHEAD_PREVIEW;
    }

    static WatchApkOffer selectEffectiveWatchOffer(WatchApkOffer stableOffer,
                                                   WatchApkOffer previewOffer,
                                                   boolean previewAllowed) {
        if (!previewAllowed || previewOffer == null) {
            return stableOffer;
        }
        if (stableOffer == null) {
            return previewOffer;
        }
        int cmp = AppUpdater.compareVersions(previewOffer.version, stableOffer.version);
        if (cmp > 0) return previewOffer;
        if (cmp == 0 && previewOffer.versionCode > stableOffer.versionCode) {
            return previewOffer;
        }
        return stableOffer;
    }

    static WatchApkOffer parseWatchOfferFromManifest(String jsonText, boolean allowPreview) throws IOException {
        if (jsonText == null || jsonText.trim().isEmpty()) return null;
        try {
            String trimmed = jsonText.trim();
            JSONArray releases;
            if (trimmed.startsWith("{")) {
                JSONObject root = new JSONObject(trimmed);
                if (allowPreview && root.has("active") && !root.optBoolean("active", true)) {
                    return null;
                }
                releases = root.optJSONArray("releases");
            } else if (trimmed.startsWith("[")) {
                releases = new JSONArray(trimmed);
            } else {
                throw new IOException("手表更新清单格式无效");
            }
            if (releases == null) return null;

            WatchApkOffer best = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject rel = releases.optJSONObject(i);
                if (rel == null || rel.optBoolean("draft", false)) continue;
                boolean prerelease = rel.optBoolean("prerelease", false);
                if (prerelease && !allowPreview) continue;
                String tag = rel.optString("tag_name", "").trim();
                if (tag.startsWith(AppUpdater.PHONE_TAG_PREFIX)
                        || tag.startsWith(AppUpdater.VIVO_TAG_PREFIX)
                        || tag.startsWith(AppUpdater.INSTALLER_TAG_PREFIX)
                        || tag.startsWith("zepp-")) {
                    continue;
                }
                Matcher m = WEAR_TAG_PATTERN.matcher(tag);
                if (!m.matches()) continue;
                String rcSeq = m.group(2);
                if (rcSeq != null && !allowPreview) continue;

                String version = rel.optString("target_version", m.group(1)).trim();
                if (!AppUpdater.isVersion(version)) continue;
                long versionCode = Math.max(0L, rel.optLong("version_code", 0L));
                String badge = rel.optString("preview_badge",
                        rcSeq != null ? ("RC" + rcSeq) : "").trim();
                String channel = (prerelease || rcSeq != null)
                        ? WearInstallerLink.CHANNEL_PREVIEW
                        : WearInstallerLink.CHANNEL_STABLE;

                JSONArray assets = rel.optJSONArray("assets");
                if (assets == null) continue;
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject asset = assets.optJSONObject(j);
                    if (asset == null || !WATCH_ASSET_NAME.equals(asset.optString("name"))) continue;
                    String state = asset.optString("state", "uploaded");
                    if (!state.isEmpty() && !"uploaded".equals(state)) continue;
                    long size = asset.optLong("size", 0L);
                    String sha = normalizeSha256(asset.optString("digest", ""));
                    String url = asset.optString("browser_download_url", "").trim();
                    if (size < WatchBulkSppRelay.MIN_APK_BYTES
                            || size > WatchBulkSppRelay.MAX_APK_BYTES
                            || sha.isEmpty()
                            || !AppUpdater.isAllowedAssetUrl(tag, WATCH_ASSET_NAME, url)) {
                        continue;
                    }
                    String formattedNotes = AppUpdater.formatNotes(rel.optString("body", ""));
                    WatchApkOffer candidate = new WatchApkOffer(
                            tag, version, versionCode, channel, badge, size, sha, url, formattedNotes);
                    best = pickHigherWatchOffer(best, candidate);
                }
            }
            return best;
        } catch (JSONException badJson) {
            throw new IOException("手表更新清单解析失败", badJson);
        }
    }

    private static WatchApkOffer pickHigherWatchOffer(WatchApkOffer current, WatchApkOffer candidate) {
        if (current == null) return candidate;
        int cmp = AppUpdater.compareVersions(candidate.version, current.version);
        if (cmp > 0) return candidate;
        if (cmp == 0 && candidate.versionCode > current.versionCode) return candidate;
        if (cmp == 0 && candidate.versionCode == current.versionCode
                && candidate.tag.startsWith(AppUpdater.WEAR_TAG_PREFIX)
                && !current.tag.startsWith(AppUpdater.WEAR_TAG_PREFIX)) {
            return candidate;
        }
        return current;
    }

    /**
     * Builds a {@code watch_update_offer} JSON string strictly guaranteed to stay within
     * {@link BandMessage#MAX_BYTES} ({@code 2048} UTF-8 bytes).
     */
    static String buildOfferJson(WatchApkOffer offer,
                                 boolean previewChannel,
                                 boolean phoneCached,
                                 boolean autoStart) throws JSONException {
        return buildOfferJson(offer, previewChannel, phoneCached,
                autoStart ? new Start(null, "", "", 0, "", false) : null);
    }

    static String buildOfferJson(WatchApkOffer offer, boolean previewChannel, boolean phoneCached,
                                 Start start) throws JSONException {
        if (!phoneCached) start = null;
        int maxCodePoints = MAX_OFFER_NOTES_CODE_POINTS;
        while (maxCodePoints >= 0) {
            String notesExcerpt = truncateCodePoints(offer.notes, maxCodePoints);
            JSONObject payload = new JSONObject()
                    .put("v", 1)
                    .put("type", BandMessage.WATCH_UPDATE_OFFER_TYPE)
                    .put("version", offer.version)
                    .put("versionCode", offer.versionCode)
                    .put("channel", offer.channel)
                    .put("previewBadge", offer.previewBadge)
                    .put("previewChannel", previewChannel)
                    .put("size", offer.size)
                    .put("sha256", offer.sha256)
                    .put("url", offer.downloadUrl)
                    .put("notes", notesExcerpt)
                    .put("phoneCached", phoneCached)
                    .put("autoStart", start != null);
            if (start != null && !start.requestId().isEmpty()) payload.put("requestId", start.requestId());
            if (start != null && !start.phoneStart().isEmpty()) payload.put("phoneStart", start.phoneStart());
            String encoded = payload.toString();
            if (encoded.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES) {
                return encoded;
            }
            maxCodePoints = maxCodePoints == 0 ? -1 : Math.max(0, maxCodePoints - 30);
        }
        throw new JSONException("watch_update_offer exceeds 2048-byte WatchFraming limit");
    }

    private static String truncateCodePoints(String raw, int maxCodePoints) {
        if (raw == null || raw.isEmpty() || maxCodePoints <= 0) return "";
        int total = raw.codePointCount(0, raw.length());
        if (total <= maxCodePoints) return raw;
        int endIdx = raw.offsetByCodePoints(0, Math.max(1, maxCodePoints - 1));
        return raw.substring(0, endIdx).trim() + "…";
    }

    static String normalizeSha256(String rawDigest) {
        if (rawDigest == null) return "";
        Matcher m = DIGEST_PATTERN.matcher(rawDigest.trim());
        return m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : "";
    }

    private static File targetCacheFile(Context context, long versionCode, String sha256) {
        if (context == null || sha256 == null || sha256.length() < 12) return null;
        File dir = new File(context.getCacheDir(), WATCH_CACHE_DIR_NAME);
        String prefix = versionCode > 0L ? Long.toString(versionCode) : "0";
        return new File(dir, "watch-" + prefix + "-" + sha256.substring(0, 12) + ".apk");
    }

    private WatchApkOffer fetchEffectiveWatchOfferFromNetwork(boolean includePreview) throws IOException {
        String stableJson = httpGetString(STABLE_MANIFEST_URL, false);
        WatchApkOffer stable = parseWatchOfferFromManifest(stableJson, false);
        WatchApkOffer preview = null;
        if (includePreview) {
            try {
                String previewJson = httpGetString(PREVIEW_MANIFEST_URL, true);
                preview = parseWatchOfferFromManifest(previewJson, true);
            } catch (IOException ignored) {
                // Missing or inactive preview channel falls back cleanly to stable.
            }
        }
        return selectEffectiveWatchOffer(stable, preview, includePreview);
    }

    private interface IntProgress {
        void onPercent(int percent);
    }

    private File downloadAndVerifyWatchApk(WatchApkOffer offer, Network wifi, IntProgress progress) throws IOException {
        if (context == null) throw new IOException("Context unavailable");
        File destFile = targetCacheFile(context, offer.versionCode, offer.sha256);
        if (destFile == null) throw new IOException("无效的手表缓存路径");
        if (destFile.isFile() && destFile.length() == offer.size) {
            String existingSha = AppUpdater.sha256Hex(destFile);
            if (AppUpdater.verifySha256(existingSha, offer.sha256)) {
                String sigErr = AppUpdater.verifyWatchApkPackageAndCompanionSignature(context, destFile);
                if (sigErr == null) {
                    sweepOldWatchApks(destFile.getParentFile(), destFile.getName());
                    return destFile;
                }
            }
            //noinspection ResultOfMethodCallIgnored
            destFile.delete();
        }

        File dir = destFile.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建手表更新缓存目录");
        }
        File partFile = new File(dir, destFile.getName() + ".part");
        try {
            downloadUrlToFile(offer.downloadUrl, partFile, offer.size, wifi, progress);
            if (partFile.length() != offer.size) {
                throw new IOException("手表更新包大小不匹配");
            }
            String actualSha = AppUpdater.sha256Hex(partFile);
            if (!AppUpdater.verifySha256(actualSha, offer.sha256)) {
                throw new IOException("手表更新包 SHA-256 校验失败");
            }
            String sigError = AppUpdater.verifyWatchApkPackageAndCompanionSignature(context, partFile);
            if (sigError != null) {
                throw new IOException(sigError);
            }
            if (destFile.exists() && !destFile.delete()) {
                throw new IOException("无法更新旧的手表缓存包");
            }
            if (!partFile.renameTo(destFile)) {
                throw new IOException("保存手表更新包失败");
            }
            sweepOldWatchApks(dir, destFile.getName());
            return destFile;
        } finally {
            if (partFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
            }
        }
    }

    private static void sweepOldWatchApks(File dir, String keepName) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f != null && f.isFile() && !f.getName().equals(keepName)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static String httpGetString(String sourceUrl, boolean allow404Empty) throws IOException {
        URL url = new URL(sourceUrl);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(METADATA_TIMEOUT_SECONDS);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateHttpsUrl(url);
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            conn.setRequestProperty("Accept", "application/json");
            try {
                if (System.nanoTime() - deadline >= 0) throw new IOException("请求更新清单超时");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IOException("更新清单重定向缺失");
                    url = new URL(url, loc);
                    continue;
                }
                if (allow404Empty && code == 404) {
                    return "";
                }
                if (code != 200) {
                    throw new IOException("获取手表更新清单返回 HTTP " + code);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                try (InputStream in = conn.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (out.size() + n > AppUpdater.MAX_MANIFEST_BYTES) {
                            throw new IOException("手表更新清单体积超限");
                        }
                        out.write(buf, 0, n);
                    }
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("手表更新清单重定向过多");
    }

    private void downloadUrlToFile(String sourceUrl, File targetFile, long expectedSize,
                                   Network wifi, IntProgress progress) throws IOException {
        URL url = new URL(sourceUrl);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS);
        for (int redirect = 0; redirect < 4; redirect++) {
            validateHttpsUrl(url);
            if (wifi != null && !wifi.equals(unmeteredWifi())) throw new IOException("非计费 Wi-Fi 已断开");
            HttpsURLConnection conn = (HttpsURLConnection) (wifi == null ? url.openConnection() : wifi.openConnection(url));
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(12_000);
            conn.setReadTimeout(25_000);
            conn.setRequestProperty("User-Agent", "Pocket-Car-Control-Android");
            try {
                if (System.nanoTime() - deadline >= 0) throw new IOException("下载手表更新包超时");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IOException("下载地址重定向缺失");
                    url = new URL(url, loc);
                    continue;
                }
                if (code != 200) {
                    throw new IOException("下载手表更新包返回 HTTP " + code);
                }
                long written = 0L;
                int lastPct = -1;
                byte[] buf = new byte[16 * 1024];
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(targetFile)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (System.nanoTime() - deadline >= 0 || Thread.currentThread().isInterrupted()) {
                            throw new IOException("下载手表更新包超时或中断");
                        }
                        written += n;
                        if (written > WatchBulkSppRelay.MAX_APK_BYTES
                                || (expectedSize > 0L && written > expectedSize)) {
                            throw new IOException("手表更新包体积超出清单上限");
                        }
                        fos.write(buf, 0, n);
                        if (progress != null && expectedSize > 0L) {
                            int pct = (int) Math.min(100L, written * 100L / expectedSize);
                            if (pct != lastPct) {
                                lastPct = pct;
                                progress.onPercent(pct);
                            }
                        }
                    }
                    fos.getFD().sync();
                }
                return;
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("下载手表更新包重定向过多");
    }

    private static void validateHttpsUrl(URL url) throws IOException {
        if (!"https".equals(url.getProtocol())
                || url.getUserInfo() != null
                || (url.getPort() != -1 && url.getPort() != 443)
                || !AppUpdater.isAllowedHost(url.getHost())) {
            throw new IOException("手表更新包下载地址不受信任");
        }
    }
}
