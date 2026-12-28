package com.otrong.carcontrol.installer;

import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.modes.CCMBlockCipher;
import org.bouncycastle.crypto.modes.CCMModeCipher;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.KeyParameter;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Authenticated quick-app RPK transfer supporting both Vela SPP V2 (AES-CTR + windowed ACKs,
 * adapted from minstall under MIT) and Xiaomi SPP V1 (AES-CCM-32 over SppPacket framing for
 * Xiaomi Smart Band 8 Pro and Watch H1).
 */
final class BandProtocol implements AutoCloseable {
    private static final byte[] HELLO = {
            (byte) 0xba, (byte) 0xdc, (byte) 0xfe, 0, (byte) 0xc0, 3, 0, 0, 1, 0, (byte) 0xef
    };
    private static final byte[] START_SESSION = {
            1, 1, 3, 0, 1, 0, 0, 2, 2, 0, 0, (byte) 0xfc, 3, 2, 0, 32, 0, 4, 2, 0, 16, 39
    };
    private static final String APP_PREPARE_TIMEOUT =
            "等待手环准备安装超时。请保持设备亮屏解锁；若该设备为海外版固件、仅官方商店老表（如 Watch S1 / S2 / Color 2）"
                    + "或无快应用引擎的轻智能设备，则固件不支持安装第三方 RPK。";
    private static final int PROTOBUF = 1;
    private static final int PLAIN = 1;
    private static final int ENCRYPTED = 2;
    private static final int TRANSFER_HEADER = 6;
    private static final int V1_TRANSFER_HEADER = 4;
    private static final int DEFAULT_SLICE = 4096;
    static final int DEFAULT_V1_SLICE = 2048;
    private static final int PACKETS_PER_WINDOW = 18;
    private static final int TRANSFER_ATTEMPTS = 3;
    private static final int IDLE_REPLY_MS = 650;
    private static final int V2_PROBE_FOR_FALLBACK_SECONDS = 4;
    static final int QUICK_APP_SLOT_SUSPECT_THRESHOLD = 13;
    static final int LITE_RPK_BYTE_THRESHOLD = 260 * 1024;

    enum Result { CONFIRMED, SENT }

    enum RejectStage { APP_PREPARE, MASS_PREPARE, INSTALL_RESULT }

    static final class InstallRejected extends InstallFailure {
        private final RejectStage rejectStage;
        private final int deviceCode;
        private final int installedVersionCode;
        private final int installedQuickAppCount;
        private final int packageBytes;

        InstallRejected(String message) {
            this(RejectStage.INSTALL_RESULT, -1, -1, -1, 0, message);
        }

        InstallRejected(RejectStage rejectStage, int deviceCode, int installedVersionCode, String message) {
            this(rejectStage, deviceCode, installedVersionCode, -1, 0, message);
        }

        InstallRejected(RejectStage rejectStage,
                        int deviceCode,
                        int installedVersionCode,
                        int installedQuickAppCount,
                        int packageBytes,
                        String message) {
            super(message);
            this.rejectStage = rejectStage;
            this.deviceCode = deviceCode;
            this.installedVersionCode = installedVersionCode;
            this.installedQuickAppCount = installedQuickAppCount;
            this.packageBytes = packageBytes;
        }

        RejectStage rejectStage() {
            return rejectStage;
        }

        int deviceCode() {
            return deviceCode;
        }

        int installedVersionCode() {
            return installedVersionCode;
        }

        int installedQuickAppCount() {
            return installedQuickAppCount;
        }

        int packageBytes() {
            return packageBytes;
        }

        boolean isPrepareRejection() {
            return rejectStage == RejectStage.APP_PREPARE || rejectStage == RejectStage.MASS_PREPARE;
        }

        boolean isLowStorage() {
            return isPrepareRejection() && deviceCode == BandMessages.PREPARE_LOW_STORAGE;
        }
    }

    private enum Stage {
        APP_PREPARE("请求安装"), MASS_PREPARE("协商传输"), TRANSFER("发送 RPK"), RECEIPT("等待安装回执");

        final String label;

        Stage(String label) { this.label = label; }
    }

    interface Progress {
        void report(String stage, int percent);
    }

    private final BandWire wire;
    private final BandWire.Mode preferredMode;
    private final boolean allowV1Fallback;
    private final BandDiagnostics.Trace trace;
    private BandWire.Mode activeMode;
    private BandMessages.Response receivedDuringTransfer;
    private int sequence;
    private int v1EncCounter;
    private int window = PACKETS_PER_WINDOW;
    private boolean authenticated;
    private boolean transferCompleted;
    private long authenticatedAt;
    private byte[] toBandKey;
    private byte[] fromBandKey;
    private byte[] toBandNonce;
    private byte[] fromBandNonce;

    BandProtocol(BandWire wire) {
        this(wire, BandWire.Mode.V2, false, BandDiagnostics.Trace.OFF);
    }

    BandProtocol(BandWire wire, BandDiagnostics.Trace trace) {
        this(wire, BandWire.Mode.V2, false, trace);
    }

    BandProtocol(BandWire wire, BandWire.Mode preferredMode, boolean allowV1Fallback,
                 BandDiagnostics.Trace trace) {
        this.wire = wire;
        this.preferredMode = preferredMode == null ? BandWire.Mode.V2 : preferredMode;
        this.activeMode = this.preferredMode;
        this.allowV1Fallback = allowV1Fallback;
        this.trace = trace;
        wire.setMode(this.activeMode);
    }

    BandWire.Mode activeMode() {
        return activeMode;
    }

    Result install(byte[] rpk, String packageName, Progress progress) throws Exception {
        return install(rpk, packageName, 0, progress);
    }

    Result install(byte[] rpk, String packageName, int packageVersionCode, Progress progress) throws Exception {
        transferCompleted = false;
        boolean v1 = activeMode == BandWire.Mode.V1;
        int requestedMarker = BandMessages.effectiveInstallVersionMarker(packageVersionCode);
        trace.event("install.begin", "bytes", rpk.length, "mode", activeMode, "version_marker", requestedMarker,
                "authenticated", authenticated, "wire_open", wire.isOpen(), "ms_since_auth", timeSinceAuth());
        if (!authenticated || !wire.isOpen()) {
            throw new InstallFailure("发送安装请求前连接已断开，请重试连接。");
        }
        wire.collectReplies(true);
        receivedDuringTransfer = null;
        Stage stage = Stage.APP_PREPARE;
        try {
            progress.report("正在请求设备安装 RPK", -1);
            sendEncrypted(BandMessages.prepareAppWithVersion(packageName, rpk.length, requestedMarker));
            BandMessages.Response app = awaitResponse(BandMessages.APP, BandMessages.PREPARE_APP, 30,
                    APP_PREPARE_TIMEOUT);
            trace.event("install.app_prepare", "status", app.status(), "slice_hint", app.sliceLength());
            BandMessages.InstalledAppsSummary knownInstalled = null;
            if (app.status() == BandMessages.PREPARE_DOWNGRADE) {
                knownInstalled = readInstalledAppsSummaryQuietly(packageName);
                if (knownInstalled != null && knownInstalled.targetPresent()
                        && knownInstalled.targetVersionCode() >= requestedMarker
                        && knownInstalled.targetVersionCode() < Integer.MAX_VALUE) {
                    int bumpedMarker = knownInstalled.targetVersionCode() + 1;
                    trace.event("install.app_prepare_downgrade_retry",
                            "installed_code", knownInstalled.targetVersionCode(), "retry_marker", bumpedMarker);
                    sendEncrypted(BandMessages.prepareAppWithVersion(packageName, rpk.length, bumpedMarker));
                    app = awaitResponse(BandMessages.APP, BandMessages.PREPARE_APP, 30, APP_PREPARE_TIMEOUT);
                    trace.event("install.app_prepare_retry_result",
                            "status", app.status(), "slice_hint", app.sliceLength());
                }
            }
            if (app.status() != BandMessages.PREPARE_READY) {
                if (knownInstalled == null && app.status() == BandMessages.PREPARE_LOW_STORAGE) {
                    knownInstalled = readInstalledAppsSummaryQuietly(packageName);
                }
                throw rejectedPrepare(RejectStage.APP_PREPARE, "手环拒绝安装", app.status(), rpk.length, knownInstalled);
            }

            // MD5 is the transfer identifier expected by the wearable.
            byte[] contentId = MessageDigest.getInstance("MD5").digest(rpk);
            stage = Stage.MASS_PREPARE;
            sendEncrypted(BandMessages.prepareTransfer(contentId, rpk.length));
            BandMessages.Response transfer = awaitResponse(BandMessages.MASS, BandMessages.PREPARE_MASS,
                    30, "等待手环准备传输超时");
            int sliceLength = transferSlice(transfer.sliceLength(), app.sliceLength(), v1);
            trace.event("install.mass_prepare", "status", transfer.status(), "slice_hint", transfer.sliceLength(),
                    "selected_slice", sliceLength, "window", window, "mode", activeMode);
            if (transfer.status() != BandMessages.PREPARE_READY) {
                BandMessages.InstalledAppsSummary massInstalled = transfer.status() == BandMessages.PREPARE_LOW_STORAGE
                        ? readInstalledAppsSummaryQuietly(packageName) : null;
                throw rejectedPrepare(RejectStage.MASS_PREPARE, "手环拒绝接收安装包", transfer.status(), rpk.length, massInstalled);
            }
            stage = Stage.TRANSFER;
            if (v1) {
                sendPackageV1(rpk, contentId, sliceLength, progress);
            } else {
                sendPackage(rpk, contentId, sliceLength, progress);
            }
            transferCompleted = true;

            stage = Stage.RECEIPT;
            progress.report("等待手环确认安装", -1);
            BandMessages.Response result;
            try {
                result = awaitResponse(BandMessages.APP, BandMessages.INSTALL_RESULT, v1 ? 20 : 15,
                        "等待手环安装结果超时");
            } catch (IOException noReceipt) {
                if (noReceipt instanceof SessionRestarted) throw noReceipt;
                trace.failure("install.receipt_missing", noReceipt);
                return Result.SENT;
            }
            trace.event("install.receipt", "status", result.status(), "mode", activeMode);
            if (result.status() != 0) throw rejectedInstall(result.status(), packageName);
            return Result.CONFIRMED;
        } catch (SessionRestarted restarted) {
            trace.failure("install.failed", restarted, "stage", stage);
            throw new InstallFailure(stage.label + "阶段，设备重新开启了蓝牙会话。请断开其他正在连接此设备的应用，再重试。", restarted);
        } catch (InstallFailure failure) {
            trace.failure("install.failed", failure, "stage", stage);
            throw failure;
        } catch (IOException failure) {
            trace.failure("install.failed", failure, "stage", stage);
            throw new InstallFailure(stage.label + "阶段蓝牙中断，请重连后再试。", failure);
        } finally {
            wire.collectReplies(false);
        }
    }

    boolean transferCompleted() {
        return transferCompleted;
    }

    static String formatPrepareRejectionMessage(String prefix, int status, int packageBytes, int installedVersionCode) {
        boolean likelyLite = packageBytes > 0 && packageBytes <= LITE_RPK_BYTE_THRESHOLD;
        return formatPrepareRejectionMessage(prefix, status, packageBytes, installedVersionCode, -1, likelyLite);
    }

    static String formatPrepareRejectionMessage(String prefix,
                                                int status,
                                                int packageBytes,
                                                int installedVersionCode,
                                                int installedQuickAppCount,
                                                boolean alreadyLiteVariant) {
        String header = prefix + "（设备代码 " + status + "：" + BandMessages.describePrepareStatus(status) + "）。";
        int approxKb = Math.max(1, (packageBytes + 1023) / 1024);
        String guidance = switch (status) {
            case BandMessages.PREPARE_LOW_STORAGE ->
                    formatLowStorageGuidance(approxKb, installedQuickAppCount, alreadyLiteVariant);
            case BandMessages.PREPARE_BUSY ->
                    "穿戴设备当前正忙（可能正在与小米运动健康同步数据或处理其他传输）。"
                            + "请彻底划掉小米运动健康与表盘工具后台，将设备息屏再亮屏后重试。";
            case BandMessages.PREPARE_DUPLICATED ->
                    "穿戴设备存在未释放的传输会话。请将设备息屏再重新亮屏（必要时重启穿戴设备），再点下方重试安装。";
            case BandMessages.PREPARE_LOW_BATTERY ->
                    "穿戴设备当前电量过低，固件保护机制已拦截安装。请先为手环/手表充电（建议电量高于 25%）后再试。";
            case BandMessages.PREPARE_DOWNGRADE ->
                    (installedVersionCode > 0 ? "设备端已安装更高构建号（#" + installedVersionCode + "）。" : "")
                            + "请先在手环/手表应用列表中长按卸载旧版「腕上车控」，再重新点安装。";
            case BandMessages.PREPARE_OP_NOT_SUPPORT ->
                    "该设备可能属于仅支持官方商店的老表（如 Watch S1 / S2 / Color 2）、"
                            + "无快应用引擎的轻智能设备（如手环 8 标准版 / 7 Pro / 红米手表 2·3），或刷入了海外版固件。请核对所选型号是否与真机一致。";
            case BandMessages.PREPARE_EXCEED_QUANTITY_LIMIT ->
                    "多数穿戴固件限制最多安装 20 个快应用（或表盘槽位已满）。请先在手环/手表上卸载 1～2 个不常用的快应用后再重试。";
            default ->
                    "请保持穿戴设备亮屏解锁、退出充电锁屏或运动状态，清理 1～2 个不常用表盘/快应用后重试；"
                            + "若固件限制蓝牙直装，可使用下方 AstroBox 兜底安装。";
        };
        return header + "\n" + guidance;
    }

    private static String formatLowStorageGuidance(int approxKb,
                                                   int installedQuickAppCount,
                                                   boolean alreadyLiteVariant) {
        String countNote = installedQuickAppCount > 0
                ? ("，检测到设备当前已占用 " + installedQuickAppCount + " 个快应用名额")
                : "";
        if (alreadyLiteVariant) {
            return "当前已是约 " + approxKb + " KB 的 Lite 轻量包" + countNote
                    + "仍被拒绝，说明并非包体积过大，而是触发了固件的快应用数量槽位上限"
                    + "（REDMI Watch 5 / 5 eSIM 等机型会将约 18～20 个快应用名额已满统一报为代码 3，仅删表盘无效）。"
                    + "请在手表应用列表长按，或打开「小米运动健康 → 设备 → 应用管理」卸载 2～3 个不常用的快应用或预装小游戏"
                    + "（如 2048、打地鼠、找色块、电子木鱼、答案之书、百词斩等，保留微信即可），腾出快应用名额后再重试。";
        }
        if (installedQuickAppCount >= QUICK_APP_SLOT_SUSPECT_THRESHOLD) {
            return "本次安装包约 " + approxKb + " KB" + countNote
                    + "。REDMI Watch 5（含 eSIM）等固件在快应用达到约 18～20 个上限时也会伪报代码 3（仅删表盘无效）："
                    + "请先在手表或「小米运动健康 → 设备 → 应用管理」卸载 2～3 个预装小游戏/不常用快应用"
                    + "（如 2048、打地鼠、找色块、电子木鱼等）后重试完整版；若确属闪存空间紧张，也可改用 Lite 轻量包重试。";
        }
        return "本次安装包约 " + approxKb + " KB（接收与解包需预留约双倍可用空间" + countNote + "）。"
                + "注意：REDMI Watch 5（含 eSIM）等固件在快应用达到约 18～20 个上限时也会报代码 3（仅删表盘无效），"
                + "请在手表或「小米运动健康 → 设备 → 应用管理」卸载 2～3 个不常用快应用/预装小游戏（如 2048、打地鼠、电子木鱼等）；"
                + "若为老款设备闪存空间紧张，也可直接改用 Lite 轻量包重试。";
    }

    static String refineLowStorageRejectionMessage(InstallRejected rejected, boolean attemptedLiteVariant) {
        if (rejected == null || !rejected.isLowStorage() || rejected.packageBytes() <= 0) {
            return rejected == null ? "" : rejected.getMessage();
        }
        String prefix = rejected.rejectStage() == RejectStage.MASS_PREPARE
                ? "手环拒绝接收安装包"
                : "手环拒绝安装";
        return formatPrepareRejectionMessage(
                prefix,
                rejected.deviceCode(),
                rejected.packageBytes(),
                rejected.installedVersionCode(),
                rejected.installedQuickAppCount(),
                attemptedLiteVariant);
    }

    private static InstallRejected rejectedPrepare(RejectStage stage, String prefix, int status, int packageBytes,
                                                   BandMessages.InstalledAppsSummary knownInstalled) {
        int installedCode = knownInstalled != null && knownInstalled.targetPresent()
                ? knownInstalled.targetVersionCode() : -1;
        int totalQuickApps = knownInstalled != null ? knownInstalled.totalCount() : -1;
        boolean likelyLite = packageBytes > 0 && packageBytes <= LITE_RPK_BYTE_THRESHOLD;
        return new InstallRejected(
                stage,
                status,
                installedCode,
                totalQuickApps,
                packageBytes,
                formatPrepareRejectionMessage(prefix, status, packageBytes, installedCode, totalQuickApps, likelyLite));
    }

    private BandMessages.InstalledAppsSummary readInstalledAppsSummaryQuietly(String packageName)
            throws InterruptedException {
        try {
            trace.event("install.readback_requested");
            sendEncrypted(BandMessages.requestInstalledApps());
            BandMessages.InstalledAppsSummary summary = await(2, "设备未返回应用列表", frame -> {
                byte[] body = protobufBody(frame, true);
                return body == null ? null : BandMessages.installedAppsSummary(body, packageName);
            });
            trace.event("install.readback",
                    "present", summary.targetPresent(),
                    "version_code", summary.targetVersionCode(),
                    "total_quickapps", summary.totalCount());
            return summary;
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception unavailable) {
            trace.failure("install.readback_unavailable", unavailable);
            return null;
        }
    }

    private InstallRejected rejectedInstall(int code, String packageName) throws InterruptedException {
        String result = code == 2 ? "RPK 已传完，手环报告校验失败（代码 2）。"
                : "RPK 已传完，手环报告安装失败（代码 " + code + "）。";
        int installedVersion = -1;
        int totalQuickApps = -1;
        BandMessages.InstalledAppsSummary installed = readInstalledAppsSummaryQuietly(packageName);
        if (installed != null) {
            totalQuickApps = installed.totalCount();
            if (installed.targetPresent() && installed.targetVersionCode() >= 0) {
                installedVersion = installed.targetVersionCode();
                result += "\n手环应用列表中的对应应用版本号为 " + installed.targetVersionCode() + "。";
            } else if (installed.targetPresent()) {
                result += "\n手环应用列表里有腕上车控。";
            } else {
                result += "\n手环应用列表里未找到腕上车控。";
            }
        }
        return new InstallRejected(RejectStage.INSTALL_RESULT, code, installedVersion, totalQuickApps, 0, result);
    }

    void authenticate(byte[] key, int phoneApi, String phoneModel) throws Exception {
        authenticate(Collections.singletonList(key), phoneApi, phoneModel);
    }

    int authenticate(List<byte[]> candidateKeys, int phoneApi, String phoneModel) throws Exception {
        if (candidateKeys == null || candidateKeys.isEmpty()) {
            throw new InstallFailure("缺少可用的 AuthKey，请先导入运动健康日志或手动填写。");
        }
        sequence = 0;
        v1EncCounter = 0;
        activeMode = preferredMode;
        wire.setMode(activeMode);
        trace.event("auth.start", "preferred_mode", preferredMode, "allow_v1_fallback", allowV1Fallback,
                "candidates", candidateKeys.size());

        if (activeMode == BandWire.Mode.V2) {
            wire.write(HELLO);
            wire.write(BandWire.encode(BandWire.SESSION, 0, START_SESSION));
            int sessionWaitSeconds = allowV1Fallback ? V2_PROBE_FOR_FALLBACK_SECONDS : 15;
            try {
                byte[] start = await(sessionWaitSeconds,
                        "设备未响应 Vela V2 会话，请检查蓝牙连接或保存 RPK 后使用 AstroBox", frame ->
                                frame.type() == BandWire.SESSION && frame.payload().length > 0
                                        && frame.payload()[0] == 2 ? frame.payload() : null);
                window = transferWindow(start);
                trace.event("auth.session_reply", "window", window);
            } catch (InstallFailure v2Timeout) {
                if (!allowV1Fallback || !wire.isOpen()
                        || !(v2Timeout.getCause() instanceof SocketTimeoutException)) {
                    throw v2Timeout;
                }
                activeMode = BandWire.Mode.V1;
                wire.setMode(BandWire.Mode.V1);
                sequence = 0;
                trace.event("auth.v1_fallback");
            }
        } else {
            trace.event("auth.v1_direct");
        }

        byte[] phoneNonce = new byte[16];
        new SecureRandom().nextBytes(phoneNonce);
        sendPlainProtobuf(BandMessages.phoneNonce(phoneNonce));
        BandMessages.Challenge challenge = await(10, "手环未返回认证消息", frame -> {
            byte[] body = protobufBody(frame, false);
            if (body == null) return null;
            int error = BandMessages.authError(body, BandMessages.AUTH_VERIFY);
            if (error > 0) throwAuthError(error);
            return BandMessages.challenge(body);
        });
        trace.event("auth.challenge_received", "mode", activeMode);

        int matchedIndex = -1;
        byte[] deviceInfoNonce = null;
        byte[] proofInput = BandMessages.join(challenge.nonce(), phoneNonce);
        for (int i = 0; i < candidateKeys.size(); i++) {
            byte[] candidateKey = candidateKeys.get(i);
            if (candidateKey == null || candidateKey.length != 16) continue;
            byte[] material = sessionMaterial(candidateKey, phoneNonce, challenge.nonce());
            byte[] candidateFromBandKey = Arrays.copyOfRange(material, 0, 16);
            byte[] expectedProof = hmac(candidateFromBandKey, proofInput);
            if (MessageDigest.isEqual(expectedProof, challenge.hmac())) {
                fromBandKey = candidateFromBandKey;
                toBandKey = Arrays.copyOfRange(material, 16, 32);
                fromBandNonce = Arrays.copyOfRange(material, 32, 36);
                toBandNonce = Arrays.copyOfRange(material, 36, 40);
                deviceInfoNonce = ccmNonce(toBandNonce, (short) 0);
                Arrays.fill(material, (byte) 0);
                matchedIndex = i;
                break;
            }
            Arrays.fill(candidateFromBandKey, (byte) 0);
            Arrays.fill(material, (byte) 0);
        }
        if (matchedIndex < 0) {
            trace.event("auth.proof_rejected", "candidates", candidateKeys.size());
            if (candidateKeys.size() > 1) {
                throw new InstallFailure("日志中的 " + candidateKeys.size()
                        + " 把 AuthKey 均与当前设备不匹配。若曾绑定多台设备或残留旧密钥，建议卸载并重新安装「小米运动健康」App，重新连接同步目标穿戴后再导出新日志重试。");
            }
            throw new InstallFailure("手环认证失败，AuthKey 与当前设备不匹配。若日志存在旧密钥残留，建议卸载并重新安装「小米运动健康」App，重新连接同步后再导出新日志。");
        }
        if (candidateKeys.size() > 1) {
            trace.event("auth.multi_key_matched", "matched_index", matchedIndex, "candidates", candidateKeys.size());
        }
        byte[] phoneProof = hmac(toBandKey, BandMessages.join(phoneNonce, challenge.nonce()));
        String region = Locale.getDefault().getCountry();
        byte[] deviceInfo = BandMessages.deviceInfo(phoneApi, phoneModel, region.isEmpty() ? "CN" : region);
        byte[] encryptedInfo = encryptDeviceInfo(toBandKey, deviceInfoNonce, deviceInfo);
        sendPlainProtobuf(BandMessages.authProof(phoneProof, encryptedInfo));
        BandMessages.AuthReply reply = await(10, "手环未确认认证，请核对绑定状态", frame -> {
            byte[] body = protobufBody(frame, true);
            return body == null ? null : BandMessages.authConfirmation(body);
        });
        trace.event("auth.confirmation", "result", reply.status(), "code", reply.errorCode(), "mode", activeMode);
        if (reply.status() == BandMessages.AuthStatus.ERROR) throwAuthError(reply.errorCode());
        if (reply.status() == BandMessages.AuthStatus.REJECTED) {
            throw new InstallFailure("设备拒绝了认证确认。请检查当前手机的蓝牙配对，再重试。");
        }
        checkSessionReady(reply.status() == BandMessages.AuthStatus.APPROVED);
        authenticatedAt = System.nanoTime();
        authenticated = true;
        trace.event("auth.verified", "mode", activeMode);
        // ACKs still reach the device while the user decides whether to install.
        wire.collectReplies(false);
        return matchedIndex;
    }

    private void throwAuthError(int code) throws InstallFailure {
        trace.event("auth.account_error", "code", code);
        if (code == 10) throw new InstallFailure("设备报告连接数已达上限（代码 10）。请断开其他连接后重试。");
        throw new InstallFailure("设备拒绝认证（代码 " + code + "）。请核对蓝牙配对和日志。");
    }

    private void checkSessionReady(boolean explicitlyApproved) throws Exception {
        trace.event("auth.readiness_probe", "explicit_confirmation", explicitlyApproved, "mode", activeMode);
        try {
            readDeviceInfo(1200);
            trace.event("auth.readiness_reply");
        } catch (SocketTimeoutException noInfo) {
            trace.event("auth.readiness_timeout", "explicit_confirmation", explicitlyApproved);
            if (!wire.isOpen()) {
                throw new InstallFailure("设备在认证后检查连接时断开。请先检查系统蓝牙配对。", noInfo);
            }
            if (!explicitlyApproved) {
                throw new InstallFailure("设备未确认认证，且加密通道未应答。请检查蓝牙配对后重试。", noInfo);
            }
        } catch (SessionRestarted restarted) {
            throw new InstallFailure("设备在认证后重新开启了蓝牙会话，请重试连接。", restarted);
        } catch (IOException failure) {
            throw new InstallFailure("设备在认证后检查连接时断开。请先检查系统蓝牙配对。", failure);
        }
    }

    synchronized boolean keepSessionAlive() throws Exception {
        if (!authenticated || !wire.isOpen()) throw new IOException("Bluetooth session closed");
        wire.collectReplies(true);
        trace.event("idle.keepalive_probe");
        try {
            readDeviceInfo(IDLE_REPLY_MS);
            trace.event("idle.keepalive_reply");
            return true;
        } catch (SocketTimeoutException noReply) {
            boolean open = wire.isOpen();
            trace.event("idle.keepalive_timeout", "wire_open", open);
            if (!open) {
                authenticated = false;
                throw noReply;
            }
            return false;
        } catch (Exception failure) {
            authenticated = false;
            trace.failure("idle.keepalive_failed", failure);
            throw failure;
        } finally {
            wire.collectReplies(false);
        }
    }

    private void readDeviceInfo(int timeoutMs) throws Exception {
        sendEncrypted(BandMessages.requestDeviceInfo());
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            BandWire.Frame frame = wire.receive(deadline);
            checkPeerRestart(frame);
            if (activeMode == BandWire.Mode.V2) {
                byte[] payload = frame.payload();
                if (frame.type() != BandWire.DATA || payload.length < 2 || payload[1] != ENCRYPTED) continue;
            } else if (frame.type() != BandWire.V1_PACKET
                    || frame.dataType() != BandWire.V1_ENCRYPTED) {
                continue;
            }
            byte[] body = protobufBody(frame, true);
            if (body == null) continue;
            try {
                if (BandMessages.isDeviceInfoReply(body)) return;
            } catch (IOException unrelated) {
                trace.failure("device_info.unrecognized", unrelated);
            }
        }
    }

    long timeSinceAuth() {
        return authenticatedAt != 0 ? TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - authenticatedAt) : -1L;
    }

    @Override
    public synchronized void close() {
        authenticated = false;
        if (toBandKey != null) Arrays.fill(toBandKey, (byte) 0);
        if (fromBandKey != null) Arrays.fill(fromBandKey, (byte) 0);
        if (toBandNonce != null) Arrays.fill(toBandNonce, (byte) 0);
        if (fromBandNonce != null) Arrays.fill(fromBandNonce, (byte) 0);
        toBandKey = null;
        fromBandKey = null;
        toBandNonce = null;
        fromBandNonce = null;
    }

    private void sendPackageV1(byte[] rpk, byte[] contentId, int sliceLength, Progress progress)
            throws Exception {
        if (sliceLength <= V1_TRANSFER_HEADER || sliceLength > 0xffff) {
            throw new InstallFailure("手环返回了无效的传输分片长度");
        }
        byte[] content = envelope(rpk, contentId);
        int chunkSize = sliceLength - V1_TRANSFER_HEADER;
        int chunks = (content.length + chunkSize - 1) / chunkSize;
        if (chunks > 0xffff) throw new InstallFailure("安装包超出手环传输限制");
        progress.report("正在发送 RPK", 0);
        trace.event("transfer.v1_begin", "frames", chunks, "frame_data_bytes", chunkSize);
        byte[] zeroCounterNonce = ccmNonce(toBandNonce, (short) 0);
        for (int chunk = 0; chunk < chunks; chunk++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            int offset = chunk * chunkSize;
            int size = Math.min(chunkSize, content.length - offset);
            byte[] plainChunk = ByteBuffer.allocate(V1_TRANSFER_HEADER + size).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort((short) chunks)
                    .putShort((short) (chunk + 1))
                    .put(content, offset, size)
                    .array();
            byte[] encryptedChunk = encryptDeviceInfo(toBandKey, zeroCounterNonce, plainChunk);
            sendV1(BandWire.V1_CHANNEL_MASS, BandWire.V1_ENCRYPTED, encryptedChunk);
            drainEarlyReceiptNonBlocking();
            progress.report("正在发送 RPK", (chunk + 1) * 100 / chunks);
        }
        trace.event("transfer.v1_sent", "frames", chunks);
    }

    private void drainEarlyReceiptNonBlocking() throws Exception {
        BandWire.Frame pending;
        while ((pending = wire.pollImmediate()) != null) {
            BandMessages.Response response = response(pending);
            if (receivedDuringTransfer == null && response != null
                    && response.type() == BandMessages.APP
                    && response.action() == BandMessages.INSTALL_RESULT
                    && response.status() >= 0) {
                receivedDuringTransfer = response;
                trace.event("transfer.early_receipt", "status", response.status());
            }
        }
    }

    private void sendPackage(byte[] rpk, byte[] contentId, int sliceLength, Progress progress)
            throws Exception {
        if (sliceLength <= TRANSFER_HEADER || sliceLength > 0xffff) {
            throw new InstallFailure("手环返回了无效的传输分片长度");
        }
        byte[] content = envelope(rpk, contentId);
        int chunkSize = sliceLength - TRANSFER_HEADER;
        int chunks = (content.length + chunkSize - 1) / chunkSize;
        if (chunks > 0xffff) throw new InstallFailure("安装包超出手环传输限制");
        progress.report("正在发送 RPK", 0);
        trace.event("transfer.begin", "frames", chunks, "frame_data_bytes", chunkSize);
        for (int chunk = 0; chunk < chunks;) {
            int windowEnd = Math.min(chunk + window, chunks);
            int firstSequence = sequence;
            byte[][] frames = new byte[windowEnd - chunk][];
            int frameIndex = 0;
            for (; chunk < windowEnd; chunk++) {
                int offset = chunk * chunkSize;
                int size = Math.min(chunkSize, content.length - offset);
                byte[] payload = ByteBuffer.allocate(TRANSFER_HEADER + size).order(ByteOrder.LITTLE_ENDIAN)
                        .put((byte) 2).put((byte) PLAIN)
                        .putShort((short) chunks).putShort((short) (chunk + 1))
                        .put(content, offset, size).array();
                frames[frameIndex++] = BandWire.encode(BandWire.DATA, sequence, payload);
                sequence = (sequence + 1) & 0xff;
            }
            sendWindow(frames, firstSequence, windowEnd - frames.length + 1);
            progress.report("正在发送 RPK", chunk * 100 / chunks);
        }
    }

    private void sendWindow(byte[][] frames, int firstSequence, int firstPart) throws Exception {
        int next = 0;
        for (int attempt = 0; attempt < TRANSFER_ATTEMPTS && next < frames.length; attempt++) {
            trace.event("transfer.window_send", "part", firstPart + next, "seq", (firstSequence + next) & 0xff,
                    "frames", frames.length - next, "attempt", attempt + 1);
            for (int index = next; index < frames.length; index++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                try {
                    wire.write(frames[index]);
                } catch (IOException failure) {
                    trace.event("transfer.write_failed_at", "part", firstPart + index, "seq", (firstSequence + index) & 0xff);
                    throw failure;
                }
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            try {
                while (next < frames.length) {
                    BandWire.Frame frame = receive(deadline);
                    int index = (frame.sequence() - firstSequence) & 0xff;
                    if (frame.type() == BandWire.ACK && index < frames.length) {
                        next = Math.max(next, index + 1);
                    } else if (frame.type() == BandWire.NAK && index >= next && index < frames.length) {
                        trace.event("transfer.nak", "part", firstPart + index, "seq", frame.sequence());
                        next = index;
                        break;
                    } else {
                        BandMessages.Response response = response(frame);
                        if (receivedDuringTransfer == null && response != null && response.type() == BandMessages.APP
                                && response.action() == BandMessages.INSTALL_RESULT && response.status() >= 0) {
                            receivedDuringTransfer = response;
                            trace.event("transfer.early_receipt", "status", response.status());
                        }
                    }
                }
            } catch (SocketTimeoutException noAckYet) {
                trace.event("transfer.ack_timeout", "part", firstPart + next, "attempt", attempt + 1);
                // Retransmit only the outstanding suffix, with the original sequence numbers.
            }
        }
        if (next != frames.length) throw new InstallFailure("发送 RPK 阶段，设备未确认收到分片。");
        trace.event("transfer.window_acked", "through_part", firstPart + frames.length - 1,
                "seq", (firstSequence + frames.length - 1) & 0xff);
    }

    static int transferSlice(int mass, int app) {
        return transferSlice(mass, app, false);
    }

    static int transferSlice(int mass, int app, boolean v1) {
        return mass > 0 ? mass : app > 0 ? app : (v1 ? DEFAULT_V1_SLICE : DEFAULT_SLICE);
    }

    static int transferWindow(byte[] start) {
        for (int offset = 1; offset + 3 <= start.length;) {
            int key = start[offset] & 0xff;
            int length = (start[offset + 1] & 0xff) | ((start[offset + 2] & 0xff) << 8);
            offset += 3;
            if (length > start.length - offset) break;
            if (key == 3 && length == 2) {
                int count = (start[offset] & 0xff) | ((start[offset + 1] & 0xff) << 8);
                if (count > 0) return Math.min(count, PACKETS_PER_WINDOW);
            }
            offset += length;
        }
        return PACKETS_PER_WINDOW;
    }

    private BandWire.Frame receive(long deadline) throws IOException, InterruptedException {
        BandWire.Frame frame = wire.receive(deadline);
        if (authenticated) checkPeerRestart(frame);
        return frame;
    }

    private void checkPeerRestart(BandWire.Frame frame) throws SessionRestarted {
        if (frame.type() == BandWire.SESSION && frame.payload().length > 0
                && frame.payload()[0] == 1) {
            trace.event("wire.peer_restarted");
            throw new SessionRestarted();
        }
    }

    private static final class SessionRestarted extends IOException {
        SessionRestarted() { super("设备重新开启了蓝牙会话"); }
    }

    static byte[] envelope(byte[] rpk, byte[] contentId) {
        ByteBuffer content = ByteBuffer.allocate(rpk.length + 26).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) 0).put((byte) BandMessages.APP_DATA).put(contentId)
                .putInt(rpk.length).put(rpk);
        CRC32 crc = new CRC32();
        crc.update(content.array(), 0, content.position());
        return content.putInt((int) crc.getValue()).array();
    }

    private BandMessages.Response awaitResponse(int type, int action, int seconds, String timeout)
            throws Exception {
        if (type == BandMessages.APP && action == BandMessages.INSTALL_RESULT
                && receivedDuringTransfer != null) return receivedDuringTransfer;
        return await(seconds, timeout, frame -> {
            BandMessages.Response result = response(frame);
            return result != null && result.type() == type && result.action() == action && result.status() >= 0
                    ? result : null;
        });
    }

    private BandMessages.Response response(BandWire.Frame frame) throws Exception {
        byte[] body = protobufBody(frame, true);
        if (body == null) return null;
        try {
            return BandMessages.response(body);
        } catch (IOException invalid) {
            throw new InstallFailure("设备返回了无法解析的安装消息。", invalid);
        }
    }

    private byte[] protobufBody(BandWire.Frame frame, boolean allowEncrypted) throws Exception {
        byte[] payload = frame.payload();
        if (frame.type() == BandWire.V1_PACKET) {
            if (frame.channel() != BandWire.V1_CHANNEL_DEVICE
                    && frame.channel() != BandWire.V1_CHANNEL_COMMAND) {
                return null;
            }
            if (frame.dataType() == BandWire.V1_PLAIN) return payload;
            if (allowEncrypted && frame.dataType() == BandWire.V1_ENCRYPTED) {
                return decryptV1Reply(payload);
            }
            return null;
        }
        if (frame.type() != BandWire.DATA || payload.length < 2 || (payload[0] & 0x0f) != PROTOBUF) {
            return null;
        }
        if (payload[1] == PLAIN) return Arrays.copyOfRange(payload, 2, payload.length);
        if (allowEncrypted && payload[1] == ENCRYPTED) {
            return crypt(fromBandKey, Arrays.copyOfRange(payload, 2, payload.length));
        }
        return null;
    }

    private byte[] decryptV1Reply(byte[] payload) throws Exception {
        if (payload.length <= 4) throw new InstallFailure("设备返回了过短的加密响应。");
        try {
            return decryptCcm(fromBandKey, ccmNonce(fromBandNonce, (short) 0), payload);
        } catch (InvalidCipherTextException counterZeroRejected) {
            if (payload.length > 6) {
                short embeddedCounter = ByteBuffer.wrap(payload, 0, 2)
                        .order(ByteOrder.LITTLE_ENDIAN).getShort();
                byte[] body = Arrays.copyOfRange(payload, 2, payload.length);
                return decryptCcm(fromBandKey, ccmNonce(fromBandNonce, embeddedCounter), body);
            }
            throw new InstallFailure("设备加密响应校验失败，请核对 AuthKey。", counterZeroRejected);
        }
    }

    private void sendPlainProtobuf(byte[] body) throws IOException, InterruptedException {
        if (activeMode == BandWire.Mode.V1) {
            sendV1(BandWire.V1_CHANNEL_COMMAND, BandWire.V1_PLAIN, body);
        } else {
            send(BandWire.DATA, BandMessages.join(new byte[]{PROTOBUF, PLAIN}, body));
        }
    }

    private void sendEncrypted(byte[] body) throws Exception {
        if (activeMode == BandWire.Mode.V1) {
            short counter = (short) (++v1EncCounter);
            byte[] ccm = encryptDeviceInfo(toBandKey, ccmNonce(toBandNonce, counter), body);
            byte[] payload = ByteBuffer.allocate(2 + ccm.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(counter).put(ccm).array();
            sendV1(BandWire.V1_CHANNEL_COMMAND, BandWire.V1_ENCRYPTED, payload);
        } else {
            send(BandWire.DATA, BandMessages.join(new byte[]{PROTOBUF, ENCRYPTED}, crypt(toBandKey, body)));
        }
    }

    private void send(int type, byte[] payload) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        wire.write(BandWire.encode(type, sequence, payload));
        sequence = (sequence + 1) & 0xff;
    }

    private void sendV1(int channel, int dataType, byte[] payload) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        wire.write(BandWire.encodeV1(channel, sequence, dataType, payload));
        sequence = (sequence + 1) & 0xff;
    }

    private interface Decoder<T> {
        T decode(BandWire.Frame frame) throws Exception;
    }

    private <T> T await(int seconds, String timeout, Decoder<T> decoder) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (true) {
            BandWire.Frame frame;
            try {
                frame = receive(deadline);
            } catch (SocketTimeoutException error) {
                throw new InstallFailure(timeout, error);
            }
            T match = decoder.decode(frame);
            if (match != null) return match;
        }
    }

    static byte[] parseKey(String value) {
        String key = value.trim();
        if (key.regionMatches(true, 0, "0x", 0, 2)) key = key.substring(2);
        if (!key.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException("请输入 32 位十六进制 AuthKey");
        byte[] raw = new byte[16];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) Integer.parseInt(key.substring(i * 2, i * 2 + 2), 16);
        }
        return raw;
    }

    static byte[] sessionMaterial(byte[] key, byte[] phoneNonce, byte[] watchNonce)
            throws GeneralSecurityException {
        byte[] intermediate = hmac(BandMessages.join(phoneNonce, watchNonce), key);
        byte[] label = "miwear-auth".getBytes(StandardCharsets.US_ASCII);
        byte[] first = hmac(intermediate, BandMessages.join(label, new byte[]{1}));
        byte[] second = hmac(intermediate, BandMessages.join(first, label, new byte[]{2}));
        Arrays.fill(intermediate, (byte) 0);
        return BandMessages.join(first, second);
    }

    static byte[] ccmNonce(byte[] prefix4, short counter) {
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put(prefix4, 0, 4)
                .putInt(0)
                .putShort(counter)
                .putShort((short) 0)
                .array();
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    static byte[] crypt(byte[] key, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        return cipher.doFinal(data);
    }

    static byte[] encryptDeviceInfo(byte[] key, byte[] nonce, byte[] data) throws Exception {
        return ccmTransform(true, key, nonce, data);
    }

    static byte[] decryptCcm(byte[] key, byte[] nonce, byte[] data) throws InvalidCipherTextException {
        return ccmTransform(false, key, nonce, data);
    }

    private static byte[] ccmTransform(boolean encrypt, byte[] key, byte[] nonce, byte[] data)
            throws InvalidCipherTextException {
        CCMModeCipher cipher = CCMBlockCipher.newInstance(AESEngine.newInstance());
        cipher.init(encrypt, new AEADParameters(new KeyParameter(key), 32, nonce));
        byte[] output = new byte[cipher.getOutputSize(data.length)];
        int written = cipher.processBytes(data, 0, data.length, output, 0);
        written += cipher.doFinal(output, written);
        return written == output.length ? output : Arrays.copyOf(output, written);
    }
}
