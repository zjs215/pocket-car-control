package com.otrong.carcontrol.watch;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coordinates watch-side APK self-updates across two adaptive transport lanes:
 * <ul>
 *   <li><b>Lane 1 (SPP Bulk Relay)</b>: Streams 8 KB binary CRC32-verified chunks from the paired
 *       phone companion over {@link WatchBulkSppProtocol#SECURE_UUID} (works offline in underground
 *       garages with zero watch Wi-Fi setup).</li>
 *   <li><b>Lane 2 (Direct HTTPS Fast-Lane)</b>: Downloads directly from {@code car.otrong.com}
 *       with {@code Range} resume over active Wi-Fi/Cellular (or wakes saved Wi-Fi on demand and
 *       unregisters the callback in {@code finally} to prevent battery drain).</li>
 * </ul>
 */
final class WatchSelfUpdater {
    static final String STABLE_MANIFEST_URL = "https://car.otrong.com/updates/latest.json";
    static final String PREVIEW_MANIFEST_URL = "https://car.otrong.com/updates/preview.json";
    static final String WATCH_ASSET_NAME = "wrist-car-control-watch.apk";
    static final int LOW_BATTERY_THRESHOLD_PERCENT = 20;

    private static final int MAX_MANIFEST_BYTES = 512 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final long WIFI_WAKE_TIMEOUT_MS = 6_500L;
    private static final long WAKELOCK_MAX_MS = 180_000L;
    private static final Pattern WEAR_TAG_PATTERN = Pattern.compile(
            "^(?:wear-)?v(\\d{1,6}\\.\\d{1,6}\\.\\d{1,6})(?:-rc\\.(\\d{1,4}))?$");
    private static final Pattern DIGEST_PATTERN = Pattern.compile("^sha256:([0-9a-fA-F]{64})$");

    enum Phase {
        IDLE,
        CHECKING,
        AVAILABLE,
        AHEAD_PREVIEW,
        WAITING_PHONE,
        TRANSFERRING,
        VERIFYING,
        READY_TO_INSTALL,
        NEED_UNKNOWN_SOURCES_PERMISSION,
        NEED_INSTALLER_APPOPS_ONCE,
        COMMITTING,
        AWAITING_SYSTEM_CONFIRM,
        FAILED
    }

    enum TransportRoute {
        SPP_BULK,
        DIRECT_HTTPS,
        REQUEST_PHONE_CACHE_AND_RELAY,
        WAKE_WIFI_HTTPS
    }

    enum Comparison {
        UPDATE,
        CURRENT,
        AHEAD_PREVIEW
    }

    static final class Offer {
        final String version;
        final long versionCode;
        final String channel;
        final String previewBadge;
        final long size;
        final String sha256;
        final String downloadUrl;
        final String notes;
        final boolean phoneCached;

        Offer(String version, long versionCode, String channel, String previewBadge,
              long size, String sha256, String downloadUrl, String notes, boolean phoneCached) {
            this.version = version == null ? "" : version.trim();
            this.versionCode = versionCode;
            this.channel = "preview".equalsIgnoreCase(channel) ? "preview" : "stable";
            this.previewBadge = previewBadge == null ? "" : previewBadge.trim();
            this.size = size;
            this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.ROOT);
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
            this.notes = notes == null ? "" : notes.trim();
            this.phoneCached = phoneCached;
        }

        boolean isPreview() {
            return "preview".equals(channel) || !previewBadge.isEmpty();
        }

        String displayLabel() {
            if (!previewBadge.isEmpty()) {
                return "v" + version + " (" + previewBadge + (versionCode > 0 ? " · #" + versionCode : "") + ")";
            }
            return "v" + version + (versionCode > 0 ? " (#" + versionCode + ")" : "");
        }
    }

    static final class UiSnapshot {
        final Phase phase;
        final Offer offer;
        final int progressPercent;
        final String title;
        final String subtitle;
        final String actionLabel;
        final boolean hasBadgeDot;

        UiSnapshot(Phase phase, Offer offer, int progressPercent,
                   String title, String subtitle, String actionLabel, boolean hasBadgeDot) {
            this.phase = phase;
            this.offer = offer;
            this.progressPercent = progressPercent;
            this.title = title;
            this.subtitle = subtitle;
            this.actionLabel = actionLabel;
            this.hasBadgeDot = hasBadgeDot;
        }
    }

    interface Host {
        boolean isForegroundVisible();
        boolean isCarControlBusy();
        boolean isPhoneSppConnected();
        boolean phoneSupportsBulkRelay();
        String connectedPhoneAddress();
        void sendJsonToPhone(JSONObject message);
        void recordUpdateEvent(String event, String detail);
        void onUpdateUiChanged();
        void showToast(String message);
    }

    private static volatile WeakReference<WatchSelfUpdater> activeInstance = new WeakReference<>(null);
    private static volatile Intent cachedConfirmIntent;
    private static volatile String cachedConfirmVersion = "";

    private final Activity activity;
    private final Handler main;
    private final Host host;

    private Phase phase = Phase.IDLE;
    private Offer currentOffer;
    private File verifiedApkFile;
    private int progressPercent;
    private String activeRouteLabel = "";
    private String statusDetail = "";
    private boolean previewChannelAllowed;
    private volatile boolean cancelled;
    private volatile BluetoothSocket activeBulkSocket;
    private volatile Thread workerThread;
    private static final Object FILE_TRANSFER = new Object();
    private final WatchUpdateSession session = new WatchUpdateSession();
    private WatchUpdateSession.Mode mode = WatchUpdateSession.Mode.AUTO;
    private Runnable waitTimeout;
    private boolean destroyed;

    WatchUpdateSession.Mode mode() { return mode; }

    void setMode(WatchUpdateSession.Mode next) {
        if (isTransferInProgress() || next == mode) return;
        mode = next;
        if (host.isPhoneSppConnected()) sendPhoneUpdateRequest("set_preference", 0);
        host.onUpdateUiChanged();
    }

    private boolean currentWorker() {
        return !cancelled && Thread.currentThread() == workerThread;
    }

    private void postFromWorker(Runnable action) {
        Thread owner = Thread.currentThread();
        main.post(() -> {
            if (!destroyed && !cancelled && owner == workerThread) action.run();
        });
    }

    private void clearWait() {
        if (waitTimeout != null) main.removeCallbacks(waitTimeout);
        waitTimeout = null;
    }

    void onPhoneConnected() {
        if (phase != Phase.WAITING_PHONE || !session.samePhone(host.connectedPhoneAddress())) return;
        session.begin(host.connectedPhoneAddress());
        requestRelay(currentOffer);
    }

    boolean waitingForPhone() { return phase == Phase.WAITING_PHONE; }

    private int lastReportedPhonePercent = -1;

    WatchSelfUpdater(Activity activity, Handler main, Host host) {
        this.activity = activity;
        this.main = main;
        this.host = host;
        activeInstance = new WeakReference<>(this);
    }

    static boolean tryLaunchForegroundConfirm(Intent confirmIntent) {
        WatchSelfUpdater instance = activeInstance.get();
        if (instance == null || !instance.host.isForegroundVisible()) {
            return false;
        }
        instance.main.post(() -> {
            try {
                instance.phase = Phase.AWAITING_SYSTEM_CONFIRM;
                instance.statusDetail = "请在系统确认页点按「安装/更新」";
                instance.host.onUpdateUiChanged();
                instance.reportProgressToPhone("awaiting_confirm", 100, instance.statusDetail);
                instance.activity.startActivity(confirmIntent);
            } catch (RuntimeException failed) {
                instance.failOnMain("无法打开系统安装确认页");
            }
        });
        return true;
    }

    static void cachePendingConfirmIntent(Intent confirmIntent, String targetVer) {
        cachedConfirmIntent = confirmIntent;
        cachedConfirmVersion = targetVer == null ? "" : targetVer;
        WatchSelfUpdater instance = activeInstance.get();
        if (instance != null) {
            instance.main.post(() -> {
                instance.phase = Phase.AWAITING_SYSTEM_CONFIRM;
                instance.statusDetail = "新版本已就绪，点击继续完成安装确认";
                instance.host.onUpdateUiChanged();
                instance.reportProgressToPhone("awaiting_confirm", 100, instance.statusDetail);
            });
        }
    }

    static void dispatchInstallCallbackSuccess(String targetVer) {
        cachedConfirmIntent = null;
        WatchSelfUpdater instance = activeInstance.get();
        if (instance != null) {
            instance.main.post(() -> {
                instance.phase = Phase.IDLE;
                instance.statusDetail = "已更新至 v" + (targetVer == null ? "" : targetVer);
                instance.host.recordUpdateEvent("update_ok", instance.statusDetail);
                instance.host.onUpdateUiChanged();
            });
        }
    }

    static void dispatchInstallCallbackFailure(Context context, String message) {
        cachedConfirmIntent = null;
        WatchSelfUpdater instance = activeInstance.get();
        if (instance != null) {
            instance.main.post(() -> instance.failOnMain(message));
        }
    }

    boolean isTransferInProgress() {
        return phase == Phase.CHECKING || phase == Phase.WAITING_PHONE
                || phase == Phase.TRANSFERRING || phase == Phase.VERIFYING;
    }

    void onHostResumed() {
        activeInstance = new WeakReference<>(this);
        if (phase == Phase.NEED_UNKNOWN_SOURCES_PERMISSION
                && WatchSelfInstaller.canInstallPackages(activity)
                && verifiedApkFile != null && verifiedApkFile.isFile()) {
            phase = Phase.READY_TO_INSTALL;
            statusDetail = "已获得安装权限，点击立即完成升级";
            host.onUpdateUiChanged();
            tryCommitVerifiedApk();
            return;
        }
        if (cachedConfirmIntent != null && phase == Phase.AWAITING_SYSTEM_CONFIRM) {
            host.onUpdateUiChanged();
        }
    }

    void onHostDestroyed() {
        destroyed = true;
        if (activeInstance.get() == this) activeInstance.clear();
        cancelTransferQuietly();
    }

    void receivePhoneOffer(JSONObject message) {
        if (destroyed || message == null) return;
        if (message.has("previewChannel")) {
            previewChannelAllowed = message.optBoolean("previewChannel", false);
        }
        Offer parsed = parseOfferJson(message);
        if (parsed == null) return;
        Comparison cmp = compareWithInstalled(
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                parsed.version, parsed.versionCode);
        if (cmp != Comparison.UPDATE) {
            if (cmp == Comparison.AHEAD_PREVIEW && phase == Phase.IDLE) {
                phase = Phase.AHEAD_PREVIEW;
                statusDetail = "当前已是预览版 v" + BuildConfig.VERSION_NAME + " (#" + BuildConfig.VERSION_CODE + ")";
                host.onUpdateUiChanged();
            }
            return;
        }
        WatchUpdateSession.Decision decision = session.receive(phase, currentOffer, parsed,
                host.connectedPhoneAddress(), message.optString("requestId", ""),
                message.optBoolean("autoStart", false), message.optString("phoneStart", ""));
        if (decision == WatchUpdateSession.Decision.IGNORE) return;
        currentOffer = parsed;
        if (decision == WatchUpdateSession.Decision.RELAY) {
            clearWait();
            runBackgroundTransfer(parsed, TransportRoute.SPP_BULK);
            return;
        }
        if (phase == Phase.CHECKING) cancelTransferQuietly();
        verifiedApkFile = null;
        File ready = WatchSelfInstaller.finalFile(activity, parsed.versionCode, parsed.sha256);
        if (ready.isFile() && ready.length() == parsed.size) {
            verifiedApkFile = ready;
            phase = Phase.READY_TO_INSTALL;
            progressPercent = 100;
            statusDetail = "新版本已缓存就绪 · 点击立即安装";
        } else if (phase != Phase.READY_TO_INSTALL && phase != Phase.AWAITING_SYSTEM_CONFIRM) {
            phase = Phase.AVAILABLE;
            progressPercent = 0;
            statusDetail = summarizeOfferNotes(parsed);
        }
        host.onUpdateUiChanged();
        if (decision == WatchUpdateSession.Decision.START) {
            startOrContinueUpdate();
        }
    }

    void onPrimaryActionClicked() {
        if (isTransferInProgress()) {
            cancelActiveTransfer();
            return;
        }
        if (phase == Phase.AWAITING_SYSTEM_CONFIRM && cachedConfirmIntent != null) {
            Intent confirm = cachedConfirmIntent;
            cachedConfirmIntent = null;
            WatchUpdateReceiver.cancelConfirmNotification(activity);
            try {
                activity.startActivity(confirm);
            } catch (RuntimeException failed) {
                failOnMain("无法打开系统安装确认页");
            }
            return;
        }
        if (phase == Phase.NEED_UNKNOWN_SOURCES_PERMISSION) {
            openUnknownSourcesOrFallback();
            return;
        }
        if (phase == Phase.READY_TO_INSTALL && verifiedApkFile != null && verifiedApkFile.isFile()) {
            tryCommitVerifiedApk();
            return;
        }
        if (currentOffer != null && (phase == Phase.AVAILABLE || phase == Phase.FAILED
                || phase == Phase.NEED_INSTALLER_APPOPS_ONCE)) {
            startOrContinueUpdate();
            return;
        }
        checkForUpdatesManually();
    }

    void checkForUpdatesManually() {
        if (isTransferInProgress()) return;
        cancelled = false;
        phase = Phase.CHECKING;
        session.begin(host.connectedPhoneAddress());
        long generation = session.generation();
        statusDetail = "正在检查新版本…";
        host.onUpdateUiChanged();

        if (host.isPhoneSppConnected() && host.phoneSupportsBulkRelay()) {
            sendPhoneUpdateRequest("query_offer", 0L);
        }
        if (!mode.allowsWatchNetwork()) {
            if (!host.isPhoneSppConnected() || !host.phoneSupportsBulkRelay()) {
                failOnMain("请先连接支持升级的手机");
                return;
            }
            waitTimeout = () -> {
                if (session.generation() == generation && phase == Phase.CHECKING) {
                    phase = Phase.IDLE;
                    statusDetail = "手机未返回可用更新，可稍后重试";
                    host.onUpdateUiChanged();
                }
            };
            main.postDelayed(waitTimeout, 12_000L);
            return;
        }
        workerThread = new Thread(() -> {
            try {
                Offer online = fetchOnlineOffer(previewChannelAllowed);
                postFromWorker(() -> applyManualCheckResult(online, null));
            } catch (IOException netErr) {
                postFromWorker(() -> {
                    if (phase == Phase.CHECKING) {
                        if (host.isPhoneSppConnected() && host.phoneSupportsBulkRelay()) {
                            // Give phone 2.5s to reply with watch_update_offer before reporting offline
                            main.postDelayed(() -> {
                                if (phase == Phase.CHECKING && session.generation() == generation) {
                                    phase = Phase.IDLE;
                                    statusDetail = "当前已是最新版本";
                                    host.showToast("未发现新版本或手表暂无网络连接");
                                    host.onUpdateUiChanged();
                                }
                            }, 2_500L);
                        } else {
                            phase = Phase.FAILED;
                            statusDetail = "检查失败：请连接手机蓝牙或开启手表 WLAN";
                            host.onUpdateUiChanged();
                        }
                    }
                });
            }
        }, "WatchUpdateCheck");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    private void applyManualCheckResult(Offer online, String error) {
        if (cancelled || destroyed || phase != Phase.CHECKING) return;
        if (error != null || online == null) {
            phase = Phase.IDLE;
            statusDetail = "当前已是最新版本";
            host.showToast("当前已是最新版本 v" + BuildConfig.VERSION_NAME);
            host.onUpdateUiChanged();
            return;
        }
        Comparison cmp = compareWithInstalled(
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                online.version, online.versionCode);
        if (cmp == Comparison.UPDATE) {
            boolean keepPhoneCached = currentOffer != null
                    && currentOffer.sha256.equals(online.sha256)
                    && currentOffer.phoneCached;
            currentOffer = keepPhoneCached
                    ? new Offer(online.version, online.versionCode, online.channel, online.previewBadge,
                    online.size, online.sha256, online.downloadUrl, online.notes, true)
                    : online;
            phase = Phase.AVAILABLE;
            statusDetail = summarizeOfferNotes(currentOffer);
            host.showToast("发现手表新版本 " + currentOffer.displayLabel());
        } else if (cmp == Comparison.AHEAD_PREVIEW) {
            phase = Phase.AHEAD_PREVIEW;
            statusDetail = "当前预览版高于线上正式版，待正式版发布后自动归队";
            host.showToast("当前已是最新预览版");
        } else {
            phase = Phase.IDLE;
            statusDetail = "已是最新版本 v" + BuildConfig.VERSION_NAME;
            host.showToast("当前已是最新版本 v" + BuildConfig.VERSION_NAME);
        }
        host.onUpdateUiChanged();
    }

    void startOrContinueUpdate() {
        Offer offer = currentOffer;
        if (offer == null || isTransferInProgress()) return;
        Comparison cmp = compareWithInstalled(
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                offer.version, offer.versionCode);
        if (cmp != Comparison.UPDATE) {
            host.showToast("当前已是最新版本");
            return;
        }
        if (offer.size < WatchBulkSppProtocol.MIN_APK_BYTES || offer.size > WatchBulkSppProtocol.MAX_APK_BYTES
                || !offer.sha256.matches("[0-9a-f]{64}")) {
            failOnMain("更新清单校验信息无效");
            return;
        }
        File ready = WatchSelfInstaller.finalFile(activity, offer.versionCode, offer.sha256);
        if (ready.isFile() && ready.length() == offer.size) {
            verifiedApkFile = ready;
            phase = Phase.READY_TO_INSTALL;
            progressPercent = 100;
            host.onUpdateUiChanged();
            tryCommitVerifiedApk();
            return;
        }

        boolean resuming = session.wasPaused(offer.sha256);
        session.begin(host.connectedPhoneAddress());
        cancelled = false;
        lastReportedPhonePercent = -1;
        phase = Phase.TRANSFERRING;
        File part = WatchSelfInstaller.partFile(activity, offer.versionCode, offer.sha256);
        long existing = part.isFile() ? part.length() : 0L;
        if (existing > offer.size) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            existing = 0L;
        }
        progressPercent = offer.size > 0 ? (int) (existing * 100L / offer.size) : 0;

        boolean canRelay = host.isPhoneSppConnected() && host.phoneSupportsBulkRelay();
        if (!mode.allowsWatchNetwork() && !canRelay) {
            failOnMain("请连接支持升级的手机，或改用自动选择");
            return;
        }
        TransportRoute route = chooseTransportRoute(canRelay, canRelay, offer.phoneCached,
                mode.allowsWatchNetwork() && hasActiveFastWatchNetwork());
        // A pause closes the phone listener. Re-arm it even for a previously cached offer.
        if (route == TransportRoute.REQUEST_PHONE_CACHE_AND_RELAY
                || (resuming && route == TransportRoute.SPP_BULK)) {
            requestRelay(offer);
            return;
        }
        runBackgroundTransfer(offer, route);
    }

    private void requestRelay(Offer offer) {
        clearWait();
        phase = Phase.WAITING_PHONE;
        boolean wifi = mode == WatchUpdateSession.Mode.PHONE_WIFI;
        activeRouteLabel = wifi ? "等待手机 Wi-Fi" : "等待手机预拉取";
        statusDetail = wifi ? "手机接入非计费 Wi-Fi 后下载，再通过蓝牙直传" : "手机准备好后将通过蓝牙直传";
        host.onUpdateUiChanged();
        long generation = session.generation();
        waitTimeout = () -> {
            if (destroyed || phase != Phase.WAITING_PHONE || generation != session.generation()) return;
            waitTimeout = null;
            if (!mode.allowsWatchNetwork()) {
                cancelActiveTransfer();
                statusDetail = "手机暂未就绪，已保留进度，点按继续";
                host.onUpdateUiChanged();
                return;
            }
            runBackgroundTransfer(currentOffer, TransportRoute.WAKE_WIFI_HTTPS);
        };
        main.postDelayed(waitTimeout, wifi ? 600_000L : mode.allowsWatchNetwork() ? 25_000L : 120_000L);
        File part = WatchSelfInstaller.partFile(activity, offer.versionCode, offer.sha256);
        sendPhoneUpdateRequest(wifi ? "prepare_wifi" : "prepare_and_relay", part.length());
    }

    private void runBackgroundTransfer(Offer offer, TransportRoute primaryRoute) {
        phase = Phase.TRANSFERRING;
        activeRouteLabel = primaryRoute == TransportRoute.SPP_BULK ? "蓝牙直传" : "WLAN/蜂窝";
        statusDetail = "正在接收 " + offer.displayLabel() + "（" + activeRouteLabel + "）";
        host.onUpdateUiChanged();
        reportProgressToPhone("downloading", progressPercent, statusDetail);

        workerThread = new Thread(() -> {
            // A rapid pause/resume must not let two writers share one .part file.
            synchronized (FILE_TRANSFER) {
                if (currentWorker()) transferAndVerify(offer, primaryRoute);
            }
        }, "WatchApkSelfUpdate");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    private void transferAndVerify(Offer offer, TransportRoute primaryRoute) {
        PowerManager.WakeLock wakeLock = acquireBoundedWakeLock();
        try {
            File staged = executeTransferWithFallback(offer, primaryRoute);
            if (!currentWorker()) return;
            postFromWorker(() -> {
                phase = Phase.VERIFYING;
                progressPercent = 100;
                statusDetail = "正在校验 SHA-256 与官方签名…";
                host.onUpdateUiChanged();
                reportProgressToPhone("verifying", 100, statusDetail);
            });
            String actualSha = WatchSelfInstaller.sha256FileHex(staged);
            if (!offer.sha256.equalsIgnoreCase(actualSha)) {
                //noinspection ResultOfMethodCallIgnored
                staged.delete();
                throw new IOException("安装包 SHA-256 摘要不匹配，已拦截异常包");
            }
            File finalApk = WatchSelfInstaller.finalFile(activity, offer.versionCode, offer.sha256);
            if (!currentWorker()) return;
            // PackageManager requires an .apk suffix. Only publish a verified file to the UI.
            File checking = new File(finalApk.getParentFile(), "checking-" + finalApk.getName());
            if (!staged.renameTo(checking)) throw new IOException("无法暂存手表更新包");
            try {
                WatchSelfInstaller.verifyStagedApk(activity, checking, offer.version, offer.versionCode);
            } catch (Exception invalid) {
                checking.delete();
                throw invalid;
            }
            if (!currentWorker()) {
                checking.renameTo(staged);
                return;
            }
            if (!checking.renameTo(finalApk)) {
                checking.renameTo(staged);
                throw new IOException("无法落盘保存手表更新包");
            }
            postFromWorker(() -> {
                verifiedApkFile = finalApk;
                phase = Phase.READY_TO_INSTALL;
                progressPercent = 100;
                statusDetail = "校验通过 · 准备覆盖升级";
                host.onUpdateUiChanged();
                tryCommitVerifiedApk();
            });
        } catch (Exception failed) {
            if (!currentWorker()) return;
            String msg = failed.getMessage() == null || failed.getMessage().isEmpty()
                    ? "更新包传输中断，点击可断点续传"
                    : failed.getMessage();
            postFromWorker(() -> failOnMain(msg));
        } finally {
            releaseWakeLockQuietly(wakeLock);
        }
    }

    private File executeTransferWithFallback(Offer offer, TransportRoute primaryRoute) throws IOException {
        File part = WatchSelfInstaller.partFile(activity, offer.versionCode, offer.sha256);
        if (primaryRoute == TransportRoute.SPP_BULK) {
            try {
                streamViaBulkSpp(offer, part);
                return part;
            } catch (IOException sppFailed) {
                if (!currentWorker() || !mode.allowsWatchNetwork()) throw sppFailed;
                if (isTrustedDownloadUrl(offer.downloadUrl)) {
                    updateRouteLabelOnMain("WLAN 续传");
                    downloadViaHttpsWithWifiWake(offer, part, !hasActiveFastWatchNetwork());
                    return part;
                }
                throw sppFailed;
            }
        } else {
            boolean needWake = primaryRoute == TransportRoute.WAKE_WIFI_HTTPS && !hasActiveFastWatchNetwork();
            try {
                downloadViaHttpsWithWifiWake(offer, part, needWake);
                return part;
            } catch (IOException httpsFailed) {
                if (!currentWorker()) throw httpsFailed;
                if (host.isPhoneSppConnected() && host.phoneSupportsBulkRelay() && offer.phoneCached) {
                    updateRouteLabelOnMain("蓝牙断点续传");
                    streamViaBulkSpp(offer, part);
                    return part;
                }
                throw httpsFailed;
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void streamViaBulkSpp(Offer offer, File partFile) throws IOException {
        String phoneAddr = host.connectedPhoneAddress();
        if (phoneAddr == null || phoneAddr.isEmpty()) {
            throw new IOException("未找到已连接的手机蓝牙地址");
        }
        BluetoothManager bm = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            throw new IOException("手表蓝牙未开启");
        }
        BluetoothDevice device = adapter.getRemoteDevice(phoneAddr);
        if (device == null || device.getBondState() != BluetoothDevice.BOND_BONDED) {
            throw new IOException("请先与手机完成系统蓝牙配对");
        }
        long resumeOffset = partFile.isFile() ? partFile.length() : 0L;
        if (resumeOffset > offer.size) {
            //noinspection ResultOfMethodCallIgnored
            partFile.delete();
            resumeOffset = 0L;
        }
        if (resumeOffset == offer.size && offer.size > 0L) {
            return;
        }

        BluetoothSocket socket = connectBulkSocket(adapter, device);
        try {
            InputStream in = new BufferedInputStream(socket.getInputStream(), 16 * 1024);
            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 1024);
            int targetVc = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, offer.versionCode));
            WatchBulkSppProtocol.writeHelloRequest(out, targetVc, resumeOffset);
            WatchBulkSppProtocol.HelloResponse resp = WatchBulkSppProtocol.readHelloResponse(in);
            if (!resp.ok) {
                throw new IOException("手机端暂未缓存该更新包（错误码 " + resp.totalBytesOrError + "）");
            }
            if (offer.size > 0L && resp.totalBytesOrError != offer.size) {
                throw new IOException("手机中继包大小与清单不一致");
            }
            boolean append = resp.acceptedOffset > 0L && resp.acceptedOffset == resumeOffset;
            long written = append ? resp.acceptedOffset : 0L;
            byte[] chunkBuf = new byte[WatchBulkSppProtocol.CHUNK_BYTES];
            int framesSinceAck = 0;

            try (FileOutputStream fos = new FileOutputStream(partFile, append)) {
                while (written < resp.totalBytesOrError) {
                    if (!currentWorker() || Thread.currentThread().isInterrupted()) {
                        throw new IOException("已取消传输");
                    }
                    WatchBulkSppProtocol.ChunkFrame frame;
                    try {
                        frame = WatchBulkSppProtocol.readChunkFrame(in, chunkBuf);
                    } catch (WatchBulkSppProtocol.CrcMismatchException crcErr) {
                        WatchBulkSppProtocol.writeAck(out, false, written);
                        throw new IOException("蓝牙分片校验重传（偏移 " + crcErr.failedOffset + "）", crcErr);
                    }
                    if (frame.eof) break;
                    if (frame.offset != written) {
                        WatchBulkSppProtocol.writeAck(out, false, written);
                        throw new IOException("蓝牙分片偏移乱序，点击可从断点继续");
                    }
                    fos.write(chunkBuf, 0, frame.length);
                    written += frame.length;
                    framesSinceAck++;
                    if (framesSinceAck >= WatchBulkSppProtocol.WINDOW_FRAMES || written == resp.totalBytesOrError) {
                        fos.getFD().sync();
                        WatchBulkSppProtocol.writeAck(out, true, written);
                        framesSinceAck = 0;
                    }
                    publishTransferProgress(written, resp.totalBytesOrError);
                }
            }
            if (written != resp.totalBytesOrError) {
                throw new IOException("蓝牙传输未完成（" + written + "/" + resp.totalBytesOrError + "）");
            }
        } finally {
            activeBulkSocket = null;
            closeQuietly(socket);
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothSocket connectBulkSocket(BluetoothAdapter adapter, BluetoothDevice device) throws IOException {
        UUID[] uuids = new UUID[]{WatchBulkSppProtocol.SECURE_UUID, WatchBulkSppProtocol.INSECURE_UUID};
        boolean[] secures = new boolean[]{true, false};
        IOException last = null;
        for (int i = 0; i < uuids.length; i++) {
            BluetoothSocket socket = null;
            try {
                if (!currentWorker()) throw new IOException("已暂停");
                socket = secures[i]
                        ? device.createRfcommSocketToServiceRecord(uuids[i])
                        : device.createInsecureRfcommSocketToServiceRecord(uuids[i]);
                activeBulkSocket = socket;
                if (!currentWorker()) throw new IOException("已暂停");
                adapter.cancelDiscovery();
                socket.connect();
                return socket;
            } catch (IOException | SecurityException err) {
                closeQuietly(socket);
                last = err instanceof IOException ? (IOException) err : new IOException("蓝牙权限受限", err);
            }
        }
        throw last != null ? last : new IOException("无法连接手机端更新传输通道");
    }

    private void downloadViaHttpsWithWifiWake(Offer offer, File partFile, boolean requestWifiWake) throws IOException {
        if (!isTrustedDownloadUrl(offer.downloadUrl)) {
            throw new IOException("拒绝非官方域名下载源");
        }
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        ConnectivityManager.NetworkCallback wifiCallback = null;
        Network targetNetwork = null;
        try {
            if (requestWifiWake && cm != null) {
                AtomicReference<Network> acquired = new AtomicReference<>();
                CountDownLatch latch = new CountDownLatch(1);
                NetworkRequest req = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build();
                ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        if (acquired.compareAndSet(null, network)) {
                            latch.countDown();
                        }
                    }
                };
                try {
                    cm.requestNetwork(req, cb);
                    wifiCallback = cb;
                    //noinspection ResultOfMethodCallIgnored
                    latch.await(WIFI_WAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                    targetNetwork = acquired.get();
                } catch (RuntimeException | InterruptedException ignored) {
                }
            }
            if (targetNetwork == null && cm != null) {
                targetNetwork = findActiveFastWatchNetwork(cm);
            }
            downloadViaHttpRange(offer, partFile, targetNetwork);
        } finally {
            if (cm != null && wifiCallback != null) {
                try {
                    cm.unregisterNetworkCallback(wifiCallback);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void downloadViaHttpRange(Offer offer, File partFile, Network explicitNetwork) throws IOException {
        long existing = partFile.isFile() ? partFile.length() : 0L;
        if (existing > offer.size) {
            //noinspection ResultOfMethodCallIgnored
            partFile.delete();
            existing = 0L;
        }
        if (existing == offer.size && offer.size > 0L) {
            return;
        }
        URL url = new URL(offer.downloadUrl);
        HttpURLConnection conn = (HttpURLConnection) (explicitNetwork != null
                ? explicitNetwork.openConnection(url)
                : url.openConnection());
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/octet-stream");
            if (existing > 0L) {
                conn.setRequestProperty("Range", "bytes=" + existing + "-");
            }
            int status = conn.getResponseCode();
            int redirects = 0;
            while ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308)
                    && redirects < 3) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (!isTrustedRedirectUrl(loc)) {
                    throw new IOException("更新包重定向地址不受信任");
                }
                URL nextUrl = new URL(loc);
                conn = (HttpURLConnection) (explicitNetwork != null
                        ? explicitNetwork.openConnection(nextUrl)
                        : nextUrl.openConnection());
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                if (existing > 0L) {
                    conn.setRequestProperty("Range", "bytes=" + existing + "-");
                }
                status = conn.getResponseCode();
                redirects++;
            }

            boolean append = existing > 0L && status == HttpURLConnection.HTTP_PARTIAL;
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("下载手表更新包失败（HTTP " + status + "）");
            }
            long written = append ? existing : 0L;
            byte[] buf = new byte[16 * 1024];
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 16 * 1024);
                 FileOutputStream fos = new FileOutputStream(partFile, append)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (!currentWorker() || Thread.currentThread().isInterrupted()) {
                        throw new IOException("已取消下载");
                    }
                    written += n;
                    if (written > WatchBulkSppProtocol.MAX_APK_BYTES || (offer.size > 0L && written > offer.size)) {
                        throw new IOException("下载数据超出预期大小");
                    }
                    fos.write(buf, 0, n);
                    publishTransferProgress(written, offer.size);
                }
                fos.getFD().sync();
            }
            if (offer.size > 0L && written != offer.size) {
                throw new IOException("下载未完成（" + written + "/" + offer.size + "）");
            }
        } finally {
            conn.disconnect();
        }
    }

    private void tryCommitVerifiedApk() {
        File apk = verifiedApkFile;
        Offer offer = currentOffer;
        if (apk == null || !apk.isFile() || offer == null) return;

        if (!WatchSelfInstaller.canInstallPackages(activity)) {
            phase = Phase.NEED_UNKNOWN_SOURCES_PERMISSION;
            statusDetail = "首次自更新需允许「安装未知应用」权限";
            host.onUpdateUiChanged();
            reportProgressToPhone("perm_missing", 100, statusDetail);
            openUnknownSourcesOrFallback();
            return;
        }
        if (host.isCarControlBusy()) {
            phase = Phase.READY_TO_INSTALL;
            statusDetail = "车控指令执行中，已暂停重启安装（完成后点此立即升级）";
            host.showToast("更新包已就绪，请在控车完成后进入设置点击安装");
            host.onUpdateUiChanged();
            return;
        }
        if (isBatteryTooLowForCommit()) {
            phase = Phase.READY_TO_INSTALL;
            statusDetail = "手表电量低于 " + LOW_BATTERY_THRESHOLD_PERCENT + "%，请放上充电器后点击安装";
            host.showToast("手表电量较低，请充电后再安装更新");
            host.onUpdateUiChanged();
            reportProgressToPhone("low_battery_wait", 100, statusDetail);
            return;
        }

        try {
            phase = Phase.COMMITTING;
            statusDetail = "正在提交系统覆盖升级…";
            host.onUpdateUiChanged();
            reportProgressToPhone("committing", 100, statusDetail);
            host.recordUpdateEvent("update_commit", offer.displayLabel());
            WatchSelfInstaller.stageAndCommit(activity, apk, offer.version, offer.versionCode);
        } catch (IOException | RuntimeException err) {
            failOnMain("提交系统安装器失败：" + (err.getMessage() == null ? "未知错误" : err.getMessage()));
        }
    }

    private void openUnknownSourcesOrFallback() {
        if (WatchSelfInstaller.tryOpenUnknownSourcesSettings(activity)) {
            host.showToast("请开启「允许来自此来源的应用」后返回");
            return;
        }
        phase = Phase.NEED_INSTALLER_APPOPS_ONCE;
        statusDetail = "当前手表系统隐藏了安装权限开关：请用手机「车控安装助手」点一次「一键激活手表自更新权限」，此后永久免无线调试";
        host.showToast("请用手机安装助手激活一次手表自更新权限");
        host.onUpdateUiChanged();
        reportProgressToPhone("perm_missing_need_adb", 100, statusDetail);
    }

    private void cancelActiveTransfer() {
        cancelTransferQuietly();
        phase = currentOffer != null ? Phase.AVAILABLE : Phase.IDLE;
        statusDetail = "已暂停传输，再次点击可从断点继续";
        host.onUpdateUiChanged();
        reportProgressToPhone("cancelled", progressPercent, statusDetail);
        session.pause(currentOffer == null ? "" : currentOffer.sha256);
    }

    private void cancelTransferQuietly() {
        clearWait();
        cancelled = true;
        closeQuietly(activeBulkSocket);
        activeBulkSocket = null;
        if (workerThread != null) {
            workerThread.interrupt();
            workerThread = null;
        }
    }

    private void failOnMain(String reason) {
        phase = Phase.FAILED;
        statusDetail = reason;
        host.recordUpdateEvent("update_fail", reason);
        host.showToast(reason);
        host.onUpdateUiChanged();
        reportProgressToPhone("error", progressPercent, reason);
    }

    private void updateRouteLabelOnMain(String route) {
        postFromWorker(() -> {
            activeRouteLabel = route;
            if (currentOffer != null) {
                statusDetail = "正在接收 " + currentOffer.displayLabel() + "（" + route + "）";
            }
            host.onUpdateUiChanged();
        });
    }

    private void publishTransferProgress(long written, long total) {
        int pct = total > 0L ? (int) Math.min(99L, written * 100L / total) : 0;
        postFromWorker(() -> {
            if (phase != Phase.TRANSFERRING || pct == progressPercent) return;
            progressPercent = pct;
            statusDetail = "正在接收 " + (currentOffer == null ? "" : currentOffer.displayLabel())
                    + " · " + pct + "%（" + activeRouteLabel + "）";
            host.onUpdateUiChanged();
            if (lastReportedPhonePercent < 0 || pct - lastReportedPhonePercent >= 10 || pct >= 99) {
                lastReportedPhonePercent = pct;
                reportProgressToPhone("downloading", pct, statusDetail);
            }
        });
    }

    private void sendPhoneUpdateRequest(String mode, long resumeOffset) {
        try {
            JSONObject req = new JSONObject()
                    .put("v", WatchProtocol.PROTOCOL)
                    .put("type", WatchProtocol.WATCH_UPDATE_REQUEST_TYPE)
                    .put("mode", mode)
                    .put("transferMode", this.mode.name())
                    .put("requestId", session.id())
                    .put("bandApp", BuildConfig.VERSION_NAME)
                    .put("bandCode", BuildConfig.VERSION_CODE)
                    .put("resumeOffset", Math.max(0L, resumeOffset));
            if (currentOffer != null) req.put("targetSha", currentOffer.sha256);
            if (currentOffer != null && currentOffer.versionCode > 0L) {
                req.put("targetVersionCode", currentOffer.versionCode);
            }
            host.sendJsonToPhone(req);
        } catch (JSONException ignored) {
        }
    }

    private void reportProgressToPhone(String state, int percent, String message) {
        if (!host.isPhoneSppConnected()) return;
        try {
            JSONObject msg = new JSONObject()
                    .put("v", WatchProtocol.PROTOCOL)
                    .put("type", WatchProtocol.WATCH_UPDATE_PROGRESS_TYPE)
                    .put("state", state)
                    .put("requestId", session.id())
                    .put("percent", Math.max(0, Math.min(100, percent)))
                    .put("bandCode", BuildConfig.VERSION_CODE)
                    .put("canInstall", WatchSelfInstaller.canInstallPackages(activity))
                    .put("message", message == null ? "" : message);
            if (currentOffer != null) {
                msg.put("targetVersion", currentOffer.version);
                msg.put("targetCode", currentOffer.versionCode);
            }
            host.sendJsonToPhone(msg);
        } catch (JSONException ignored) {
        }
    }

    UiSnapshot snapshot() {
        boolean canInstall = WatchSelfInstaller.canInstallPackages(activity);
        return switch (phase) {
            case CHECKING -> new UiSnapshot(phase, currentOffer, 0,
                    "版本更新 · 检查中…", statusDetail, "取消", false);
            case AVAILABLE -> {
                String sizeMb = formatSizeMb(currentOffer == null ? 0L : currentOffer.size);
                String title = (currentOffer != null && currentOffer.isPreview() ? "发现预览更新 " : "发现新版本 ")
                        + (currentOffer == null ? "" : currentOffer.displayLabel());
                String action = "立即更新" + (sizeMb.isEmpty() ? "" : " · " + sizeMb);
                boolean cached = currentOffer != null && currentOffer.phoneCached;
                boolean relay = host.isPhoneSppConnected() && host.phoneSupportsBulkRelay();
                String path = !relay && !mode.allowsWatchNetwork() ? "请连接手机"
                        : relay && cached ? "蓝牙直传"
                        : mode == WatchUpdateSession.Mode.PHONE_WIFI ? "等手机 Wi-Fi 后直传"
                        : mode == WatchUpdateSession.Mode.BLUETOOTH ? "手机准备后直传"
                        : !relay || hasActiveFastWatchNetwork() ? "手表联网" : "手机准备后直传";
                String route = (cached ? "手机已缓存" : "手机未缓存") + " · " + path;
                yield new UiSnapshot(phase, currentOffer, 0, title,
                        statusDetail.isEmpty() ? route : route + "\n" + statusDetail, action, true);
            }
            case AHEAD_PREVIEW -> new UiSnapshot(phase, currentOffer, 0,
                    "版本更新 · 预览版 v" + BuildConfig.VERSION_NAME,
                    statusDetail.isEmpty() ? "高于当前正式版，待正式版发布后自动归队" : statusDetail,
                    "重新检查", false);
            case WAITING_PHONE -> new UiSnapshot(phase, currentOffer, progressPercent,
                    activeRouteLabel, statusDetail, "暂停", true);
            case TRANSFERRING -> new UiSnapshot(phase, currentOffer, progressPercent,
                    "正在更新 · " + progressPercent + "%", statusDetail, "暂停", true);
            case VERIFYING, COMMITTING -> new UiSnapshot(phase, currentOffer, 100,
                    phase == Phase.VERIFYING ? "正在校验安装包…" : "正在覆盖安装…",
                    statusDetail, "", true);
            case READY_TO_INSTALL -> new UiSnapshot(phase, currentOffer, 100,
                    "更新已就绪 " + (currentOffer == null ? "" : currentOffer.displayLabel()),
                    statusDetail, canInstall ? "立即安装" : "去开启安装权限", true);
            case NEED_UNKNOWN_SOURCES_PERMISSION -> new UiSnapshot(phase, currentOffer, 100,
                    "需开启手表安装权限", statusDetail, "前往手表设置开启", true);
            case NEED_INSTALLER_APPOPS_ONCE -> new UiSnapshot(phase, currentOffer, 100,
                    "需用安装助手激活一次自更新",
                    statusDetail, "已激活后点此重试", true);
            case AWAITING_SYSTEM_CONFIRM -> new UiSnapshot(phase, currentOffer, 100,
                    "待确认覆盖安装", statusDetail, "继续完成安装", true);
            case FAILED -> new UiSnapshot(phase, currentOffer, progressPercent,
                    "手表更新未完成", statusDetail,
                    currentOffer != null ? "断点重试" : "重新检查", currentOffer != null);
            default -> new UiSnapshot(Phase.IDLE, null, 0,
                    "检查版本更新",
                    statusDetail.isEmpty() ? "当前 v" + BuildConfig.VERSION_NAME + "（#" + BuildConfig.VERSION_CODE + "）· " + mode.label
                            : statusDetail,
                    "检查更新", false);
        };
    }

    static TransportRoute chooseTransportRoute(boolean phoneSppConnected,
                                               boolean phoneSupportsBulkRelay,
                                               boolean phoneAlreadyCachedApk,
                                               boolean watchHasActiveWifiOrCellular) {
        if (phoneSppConnected && phoneSupportsBulkRelay && phoneAlreadyCachedApk) {
            return TransportRoute.SPP_BULK;
        }
        if (watchHasActiveWifiOrCellular) {
            return TransportRoute.DIRECT_HTTPS;
        }
        if (phoneSppConnected && phoneSupportsBulkRelay) {
            return TransportRoute.REQUEST_PHONE_CACHE_AND_RELAY;
        }
        return TransportRoute.WAKE_WIFI_HTTPS;
    }

    static Comparison compareWithInstalled(String installedVersion, long installedCode,
                                           String onlineVersion, long onlineCode) {
        int[] inst = parseSemVer(installedVersion);
        int[] onl = parseSemVer(onlineVersion);
        if (onl == null) return Comparison.CURRENT;
        if (inst == null) return Comparison.UPDATE;
        int semCmp = compareSemVer(onl, inst);
        if (semCmp > 0) {
            if (onlineCode > 0L && installedCode > 0L && onlineCode <= installedCode) {
                return Comparison.CURRENT;
            }
            return Comparison.UPDATE;
        }
        if (semCmp == 0) {
            if (onlineCode > 0L && installedCode > 0L) {
                if (onlineCode > installedCode) return Comparison.UPDATE;
                if (onlineCode < installedCode) return Comparison.AHEAD_PREVIEW;
            }
            return Comparison.CURRENT;
        }
        return Comparison.AHEAD_PREVIEW;
    }

    static Offer selectEffectiveOffer(Offer stableOffer, Offer previewOffer, boolean previewAllowed) {
        if (!previewAllowed || previewOffer == null) {
            return stableOffer;
        }
        if (stableOffer == null) {
            return previewOffer;
        }
        int[] st = parseSemVer(stableOffer.version);
        int[] pr = parseSemVer(previewOffer.version);
        if (pr == null) return stableOffer;
        if (st == null) return previewOffer;
        int cmp = compareSemVer(pr, st);
        if (cmp > 0) return previewOffer;
        if (cmp == 0 && previewOffer.versionCode > stableOffer.versionCode && stableOffer.versionCode > 0L) {
            return previewOffer;
        }
        if (cmp == 0 && stableOffer.versionCode <= 0L && previewOffer.versionCode > 0L) {
            return previewOffer;
        }
        return stableOffer;
    }

    static Offer parseOfferJson(JSONObject obj) {
        if (obj == null) return null;
        String version = obj.optString("version", "").trim();
        if (parseSemVer(version) == null) return null;
        long code = obj.optLong("versionCode", 0L);
        String channel = obj.optString("channel", "stable");
        String badge = obj.optString("previewBadge", "");
        long size = obj.optLong("size", 0L);
        String sha = normalizeSha256(obj.optString("sha256", ""));
        String url = obj.optString("url", "").trim();
        if (size < WatchBulkSppProtocol.MIN_APK_BYTES || size > WatchBulkSppProtocol.MAX_APK_BYTES || sha.isEmpty()) {
            return null;
        }
        if (!url.isEmpty() && !isTrustedDownloadUrl(url)) {
            return null;
        }
        String notes = obj.optString("notes", "");
        boolean cached = obj.optBoolean("phoneCached", false);
        return new Offer(version, code, channel, badge, size, sha, url, notes, cached);
    }

    static Offer parseManifestWatchOffer(String jsonText, boolean allowPreview) throws IOException {
        if (jsonText == null || jsonText.trim().isEmpty()) return null;
        try {
            JSONArray releases;
            String trimmed = jsonText.trim();
            if (trimmed.startsWith("{")) {
                JSONObject root = new JSONObject(trimmed);
                if (allowPreview && root.has("active") && !root.optBoolean("active", true)) {
                    return null;
                }
                releases = root.optJSONArray("releases");
            } else if (trimmed.startsWith("[")) {
                releases = new JSONArray(trimmed);
            } else {
                throw new IOException("更新清单格式无效");
            }
            if (releases == null) return null;
            Offer best = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject rel = releases.optJSONObject(i);
                if (rel == null || rel.optBoolean("draft", false)) continue;
                boolean prerelease = rel.optBoolean("prerelease", false);
                if (prerelease && !allowPreview) continue;
                String tag = rel.optString("tag_name", "").trim();
                if (tag.startsWith("vivo-") || tag.startsWith("zepp-")
                        || tag.startsWith("phone-") || tag.startsWith("installer-")) {
                    continue;
                }
                Matcher tagMatcher = WEAR_TAG_PATTERN.matcher(tag);
                if (!tagMatcher.matches()) continue;
                String rcSeq = tagMatcher.group(2);
                if (rcSeq != null && !allowPreview) continue;
                String version = rel.optString("target_version", tagMatcher.group(1)).trim();
                if (parseSemVer(version) == null) continue;
                long versionCode = rel.optLong("version_code", 0L);
                String badge = rel.optString("preview_badge",
                        rcSeq != null ? "RC" + rcSeq : "").trim();
                String channel = (prerelease || rcSeq != null) ? "preview" : "stable";

                JSONArray assets = rel.optJSONArray("assets");
                if (assets == null) continue;
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject asset = assets.optJSONObject(j);
                    if (asset == null) continue;
                    if (!WATCH_ASSET_NAME.equals(asset.optString("name"))) continue;
                    String state = asset.optString("state", "uploaded");
                    if (!state.isEmpty() && !"uploaded".equals(state)) continue;
                    long size = asset.optLong("size", 0L);
                    String sha = normalizeSha256(asset.optString("digest", ""));
                    String url = asset.optString("browser_download_url", "").trim();
                    if (size < WatchBulkSppProtocol.MIN_APK_BYTES || size > WatchBulkSppProtocol.MAX_APK_BYTES
                            || sha.isEmpty() || !isTrustedDownloadUrl(url)) {
                        continue;
                    }
                    Offer candidate = new Offer(version, versionCode, channel, badge, size, sha,
                            url, rel.optString("body", ""), false);
                    best = pickHigherOffer(best, candidate);
                }
            }
            return best;
        } catch (JSONException badJson) {
            throw new IOException("更新清单解析失败", badJson);
        }
    }

    private static Offer pickHigherOffer(Offer current, Offer candidate) {
        if (current == null) return candidate;
        int[] a = parseSemVer(current.version);
        int[] b = parseSemVer(candidate.version);
        if (b == null) return current;
        if (a == null) return candidate;
        int cmp = compareSemVer(b, a);
        if (cmp > 0) return candidate;
        if (cmp == 0 && candidate.versionCode > current.versionCode) return candidate;
        return current;
    }

    private Offer fetchOnlineOffer(boolean includePreview) throws IOException {
        Offer stable = parseManifestWatchOffer(httpGetManifest(STABLE_MANIFEST_URL), false);
        Offer preview = null;
        if (includePreview) {
            try {
                preview = parseManifestWatchOffer(httpGetManifest(PREVIEW_MANIFEST_URL), true);
            } catch (IOException ignored) {
                // 404 or inactive preview gracefully falls back to stable
            }
        }
        return selectEffectiveOffer(stable, preview, includePreview);
    }

    private String httpGetManifest(String urlString) throws IOException {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        Network fastNet = cm == null ? null : findActiveFastWatchNetwork(cm);
        URL url = new URL(urlString);
        HttpURLConnection conn = (HttpURLConnection) (fastNet != null
                ? fastNet.openConnection(url)
                : url.openConnection());
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(CONNECT_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return "";
            }
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (InputStream in = conn.getInputStream()) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bos.size() + n > MAX_MANIFEST_BYTES) {
                        throw new IOException("清单体积超限");
                    }
                    bos.write(buf, 0, n);
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    static boolean isTrustedDownloadUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return false;
        return rawUrl.startsWith("https://car.otrong.com/")
                || rawUrl.startsWith("https://otrong.com/")
                || rawUrl.startsWith("https://github.com/zjs215/pocket-car-control/releases/download/");
    }

    private static boolean isTrustedRedirectUrl(String rawUrl) {
        if (rawUrl == null || !rawUrl.startsWith("https://")) return false;
        if (isTrustedDownloadUrl(rawUrl)) return true;
        return rawUrl.startsWith("https://objects.githubusercontent.com/")
                || rawUrl.startsWith("https://release-assets.githubusercontent.com/");
    }

    static String normalizeSha256(String rawDigest) {
        if (rawDigest == null) return "";
        String clean = rawDigest.trim();
        if (clean.matches("[0-9a-fA-F]{64}")) {
            return clean.toLowerCase(Locale.ROOT);
        }
        Matcher m = DIGEST_PATTERN.matcher(clean);
        return m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : "";
    }

    private static int[] parseSemVer(String version) {
        if (version == null || !version.matches("\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}")) return null;
        String[] parts = version.split("\\.");
        return new int[]{
                Integer.parseInt(parts[0]),
                Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2])
        };
    }

    private static int compareSemVer(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return Integer.compare(a[i], b[i]);
        }
        return 0;
    }

    private boolean hasActiveFastWatchNetwork() {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        return cm != null && findActiveFastWatchNetwork(cm) != null;
    }

    private static Network findActiveFastWatchNetwork(ConnectivityManager cm) {
        try {
            Network active = cm.getActiveNetwork();
            if (isWifiOrCellularInternet(cm, active)) return active;
            for (Network net : cm.getAllNetworks()) {
                if (isWifiOrCellularInternet(cm, net)) return net;
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static boolean isWifiOrCellularInternet(ConnectivityManager cm, Network net) {
        if (net == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return false;
        }
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
    }

    private boolean isBatteryTooLowForCommit() {
        try {
            Intent sticky = activity.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky == null) return false;
            int status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL
                    || sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            if (charging) return false;
            int level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level < 0 || scale <= 0) return false;
            int pct = level * 100 / scale;
            return pct < LOW_BATTERY_THRESHOLD_PERCENT;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private PowerManager.WakeLock acquireBoundedWakeLock() {
        try {
            PowerManager pm = activity.getSystemService(PowerManager.class);
            if (pm == null) return null;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pcc:watch_self_update");
            wl.setReferenceCounted(false);
            wl.acquire(WAKELOCK_MAX_MS);
            return wl;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void releaseWakeLockQuietly(PowerManager.WakeLock wl) {
        if (wl == null) return;
        try {
            if (wl.isHeld()) wl.release();
        } catch (RuntimeException ignored) {
        }
    }

    private static String summarizeOfferNotes(Offer offer) {
        if (offer == null) return "";
        String prefix = offer.phoneCached ? "手机已就绪（蓝牙约 6 秒直达）" : "支持蓝牙中继或手表 WLAN 下载";
        if (offer.notes.isEmpty()) return prefix;
        String[] lines = offer.notes.replace("\r", "").split("\n");
        StringBuilder sb = new StringBuilder(prefix);
        int count = 0;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            sb.append('\n').append(line.length() > 36 ? line.substring(0, 35) + "…" : line);
            if (++count >= 2) break;
        }
        return sb.toString();
    }

    private static String formatSizeMb(long bytes) {
        if (bytes <= 0L) return "";
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }
}
