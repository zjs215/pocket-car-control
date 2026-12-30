package com.otrong.carcontrol.installer;

import android.content.Context;
import android.hardware.usb.UsbDevice;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbAuthenticationFailedException;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

/**
 * Daemonless Watch APK ADB installer:
 * <ul>
 *   <li>Prioritizes {@link WatchDadbTransport} ({@code dev.mobile:dadb}, Apache-2.0) for plain TCP
 *       {@code :5555} direct connections (HarmonyOS 2-4, Wear OS 2, and OTG {@code tcpip:5555}
 *       watches) without spawning any background {@code adb} daemon process.</li>
 *   <li>Uses {@code libadb-android-bc} in-process sockets/USB strictly for Android 11+ wireless
 *       debugging TLS 1.3 ({@code STLS}) + SPAKE2 6-digit pairing and USB Host OTG cradle transfers
 *       (see {@link WatchTransportCompliance} for LGPL-3.0 &amp; unaudited security boundary notices).</li>
 *   <li>Automatically wraps Huawei HarmonyOS 2-4 watch ({@code WATCH 3 / 4} series) APK installation
 *       in an atomic post-upload on-watch {@code trap}-guarded {@code com.android.packageinstaller}
 *       disable/re-enable transaction with connection-time self-healing.</li>
 *   <li>Strictly forbids logging any cryptographic key material or 6-digit pairing codes.</li>
 * </ul>
 */
final class WatchAdb extends AbsAdbConnectionManager {
    static final int LEGACY_ADB_PORT = 5555;
    private static final String WATCH_FEATURE = "feature:android.hardware.type.watch";
    private static final Pattern HUAWEI_HARMONY_WATCH_MODEL = Pattern.compile(
            "^(?:huawei\\s*watch\\s*[34](?:\\s*pro(?:\\s*new|\\s*space\\s*edition)?)?(?:[-_\\s][0-9a-z]+)?"
                    + "|(?:gll|arc)-(?:al|lx)[0-9a-z]+"
                    + "|mds-al[0-9a-z]+"
                    + "|wds-al00)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HUAWEI_WEAR_OS_2_MODEL = Pattern.compile(
            "^(?:huawei\\s*watch\\s*2(?:\\s*pro)?|(?:leo|saw|lna)-(?:al|bx|dl|lx)[0-9a-z]+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern KNOWN_WATCH_MODEL = Pattern.compile(
            "^(?:m2501w1"
                    + "|xiaomi\\s*watch\\s*[256](?:\\s*(?:pro|esim))?"
                    + "|oppo\\s*watch\\s*(?:[123](?:\\s*pro)?|4\\s*pro|se|x(?:[23](?:\\s*mini)?)?)(?:[-_\\s][0-9a-z]+)?"
                    + "|oneplus\\s*watch\\s*[23]r?(?:[-_\\s][0-9a-z]+)?"
                    + "|ow(?:19|20)w[1-9]"
                    + "|oww(?:e)?2[0-9][0-9a-z]*"
                    + "|opww(?:e)?2[3-9][0-9a-z]*"
                    + "|huawei\\s*watch\\s*[34](?:\\s*pro(?:\\s*new|\\s*space\\s*edition)?)?(?:[-_\\s][0-9a-z]+)?"
                    + "|(?:gll|arc|lna)-(?:al|lx)[0-9a-z]+"
                    + "|mds-al[0-9a-z]+"
                    + "|wds-al00"
                    + "|(?:samsung\\s*)?galaxy\\s*watch\\s*(?:[4-9](?:\\s*(?:classic|pro))?|ultra|fe)(?:[-_\\s()0-9a-z]+)?"
                    + "|sm-r(?:8[6-9][0-9]|9[0-6][0-9])[0-9a-z]*"
                    + "|sm-l(?:3[0-9]{2}|5[0-9]{2}|70[05])[0-9a-z]*"
                    + "|ticwatch\\s*(?:pro(?:\\s*(?:3(?:\\s*(?:ultra|gps|lte))?|5(?:\\s*enduro)?|x|2020|4g))?|atlas|e3|c2\\+?)(?:[-_\\s][0-9a-z]+)?"
                    + "|wh1[12]0[0-9]{2}"
                    + "|(?:google\\s*)?pixel\\s*watch(?:\\s*[1-4])?(?:[-_\\s][0-9a-z]+)?"
                    + "|fossil\\s*(?:gen\\s*[56]|sport)(?:[-_\\s][0-9a-z]+)?"
                    + "|montblanc\\s*summit(?:\\s*[23]\\+?)?"
                    + "|suunto\\s*7"
                    + "|gsw-h1000"
                    + "|moto\\s*360)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EXCLUDED_NON_APK_WATCH = Pattern.compile(
            "^(?:oppo\\s*watch\\s*(?:free.*|s)"
                    + "|oneplus\\s*watch(?:\\s*1)?"
                    + "|huawei\\s*watch\\s*(?:gt.*|fit.*|[5-9].*)"
                    + "|(?:samsung\\s*)?galaxy\\s*(?:watch(?:\\s*(?:[13]|active\\s*[12]?))?|fit.*|gear.*)"
                    + "|sm-r(?:3[0-9]{2}|500|8[0-5][0-9])[0-9a-z]*"
                    + "|ticwatch\\s*gt[a-z0-9\\s_-]*"
                    + "|(?:vivo|iqoo)\\s*watch.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final int CHUNK_SIZE = 32 * 1024;
    private static final int MAX_REPLY_SIZE = 128 * 1024;
    private static final String WATCH_PACKAGE = InstallTarget.WATCH.packageName;
    static final String REMOTE_TMP_APK = "/data/local/tmp/pcc_watch_install.apk";
    static final String HUAWEI_PACKAGE_INSTALLER = "com.android.packageinstaller";
    static final String LIST_DISABLED_PACKAGES_COMMAND = "pm list packages -d";
    static final String ENABLE_HUAWEI_PACKAGE_INSTALLER_COMMAND =
            "pm enable " + HUAWEI_PACKAGE_INSTALLER;
    static final String WATCH_LAUNCH_COMMAND = "am start -n "
            + WATCH_PACKAGE + "/com.garage.watchcontrol.WatchActivity";
    private static final String RESOLVE_LAUNCHER_COMMAND =
            "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + WATCH_PACKAGE;
    private static final String MONKEY_LAUNCH_COMMAND =
            "monkey -p " + WATCH_PACKAGE + " -c android.intent.category.LAUNCHER 1";
    private static final String LIST_APP = "pm list packages --show-versioncode " + WATCH_PACKAGE;
    private static final String DUMPSYS_APP = "dumpsys package " + WATCH_PACKAGE;
    static final String SELF_UPDATE_PERMISSION = "android.permission.REQUEST_INSTALL_PACKAGES";
    static final String GRANT_SELF_UPDATE_APPOPS_COMMAND =
            "appops set " + WATCH_PACKAGE + " REQUEST_INSTALL_PACKAGES allow";
    static final String QUERY_SELF_UPDATE_APPOPS_COMMAND =
            "appops get " + WATCH_PACKAGE + " REQUEST_INSTALL_PACKAGES";
    private static final Pattern APPOPS_ALLOW_LINE = Pattern.compile(
            "(?im)^\\s*(?:REQUEST_INSTALL_PACKAGES|Uid\\s+mode)\\s*:\\s*allow(?:\\b|[;\\s]|$)");
    private static final Pattern APPOPS_NON_ALLOW_LINE = Pattern.compile(
            "(?im)^\\s*(?:REQUEST_INSTALL_PACKAGES|Uid\\s+mode)\\s*:\\s*(?:ignore|deny|default|foreground|errored)(?:\\b|[;\\s]|$)");
    private static final Pattern APP_LINE = Pattern.compile("^package:"
            + Pattern.quote(WATCH_PACKAGE) + "\\s+versionCode:(\\d+)\\s*$", Pattern.MULTILINE);
    private static final Pattern DUMPSYS_VERSION_CODE = Pattern.compile(
            "\\bversionCode=(\\d+)\\b");
    private static final Pattern DUMPSYS_VERSION_NAME = Pattern.compile(
            "^\\s*versionName=([^\\s\\r\\n]+)", Pattern.MULTILINE);
    private static final Pattern RESOLVED_COMPONENT = Pattern.compile(
            "^(" + Pattern.quote(WATCH_PACKAGE) + "/[A-Za-z0-9_.$]+)\\s*$");
    private static final Pattern WLAN_IPV4 = Pattern.compile(
            "\\binet\\s+((?:10|172\\.(?:1[6-9]|2[0-9]|3[01])|192\\.168)(?:\\.[0-9]{1,3}){2})/");

    interface RawStream extends Closeable {
        InputStream inputStream() throws IOException;
        OutputStream outputStream() throws IOException;
    }

    @FunctionalInterface
    interface ShellRunner {
        String run(String command) throws Exception;
    }

    private final WatchIdentity identity;
    private volatile WatchDadbTransport activeDadb;
    private volatile boolean connectedHuaweiHarmonyWatch;

    record Result(String model, boolean versionChecked, boolean selfUpdatePermissionGranted) {
        Result(String model, boolean versionChecked) {
            this(model, versionChecked, false);
        }
    }

    record UsbResult(String model, boolean versionChecked, boolean tcpip5555Enabled,
                     String watchWifiIp, boolean selfUpdatePermissionGranted) {
        UsbResult(String model, boolean versionChecked, boolean tcpip5555Enabled, String watchWifiIp) {
            this(model, versionChecked, tcpip5555Enabled, watchWifiIp, false);
        }
    }

    enum SelfUpdateGrantStatus {
        GRANTED,
        OLD_WATCH_APK_MISSING_PERMISSION,
        APP_NOT_INSTALLED,
        ROM_RESTRICTED
    }

    record SelfUpdateGrantResult(String model, AppUpdate.Installed installed, SelfUpdateGrantStatus status) {
        boolean granted() {
            return status == SelfUpdateGrantStatus.GRANTED;
        }
    }

    private record PushOutcome(boolean versionChecked, boolean selfUpdatePermissionGranted) {}

    WatchAdb(Context context) throws Exception {
        identity = WatchIdentity.load(context);
        setApi(35);
        setTimeout(20, TimeUnit.SECONDS);
        setThrowOnUnauthorised(true);
    }

    @Override protected PrivateKey getPrivateKey() { return identity.key(); }
    @Override protected Certificate getCertificate() { return identity.certificate(); }
    @Override protected String getDeviceName() { return "Pocket Car Control Installer"; }

    /**
     * Executes Android 11+ TLS 1.3 + SPAKE2 6-digit pairing while guaranteeing the transient PIN
     * character buffer is wiped immediately on exit and never appears in any thrown error message.
     */
    boolean pairWithPin(String ip, int pairPort, char[] sixDigitPin) throws InstallFailure {
        if (sixDigitPin == null || sixDigitPin.length != 6) {
            WatchTransportCompliance.wipeSecret(sixDigitPin);
            throw new InstallFailure("请输入手表显示的 6 位数字配对码");
        }
        for (char c : sixDigitPin) {
            if (c < '0' || c > '9') {
                WatchTransportCompliance.wipeSecret(sixDigitPin);
                throw new InstallFailure("请输入手表显示的 6 位数字配对码");
            }
        }
        String transientPin = new String(sixDigitPin);
        try {
            return super.pair(ip, pairPort, transientPin);
        } catch (Exception failure) {
            String scrubbed = WatchTransportCompliance.scrubSensitiveText(failure.getMessage(), transientPin);
            if (failure instanceof InstallFailure) {
                throw new InstallFailure(scrubbed);
            }
            throw new InstallFailure(
                    "配对未完成：请确认配对前已临时关闭手表蓝牙以保持 WLAN 在线、配对码弹窗未息屏刷新，"
                            + "若遇公共 Wi-Fi AP 隔离请切换连接本手机个人热点后重试。");
        } finally {
            WatchTransportCompliance.wipeSecret(sixDigitPin);
        }
    }

    Result install(String ip, int port, byte[] apk, int versionCode, BandProtocol.Progress progress)
            throws Exception {
        return install(ip, port, port == LEGACY_ADB_PORT, false, apk, versionCode, progress);
    }

    Result install(String ip, int port, boolean allowScreenAuthorization, byte[] apk, int versionCode,
                   BandProtocol.Progress progress) throws Exception {
        return install(ip, port, allowScreenAuthorization, false, apk, versionCode, progress);
    }

    Result install(String ip, int port, boolean allowScreenAuthorization, boolean uninstallExistingFirst,
                   byte[] apk, int versionCode, BandProtocol.Progress progress) throws Exception {
        boolean legacyPrompt = allowScreenAuthorization || port == LEGACY_ADB_PORT;
        if (legacyPrompt) {
            setThrowOnUnauthorised(false);
            setTimeout(35, TimeUnit.SECONDS);
            progress.report("正在免守护直连手表无线调试（首次连接请立刻在手表屏幕勾选「始终允许」并点确定）", -1);
        } else {
            setThrowOnUnauthorised(true);
            setTimeout(20, TimeUnit.SECONDS);
            progress.report("正在直连手表的无线调试端口", -1);
        }
        String model = connectWatch(ip, port, legacyPrompt);
        PushOutcome outcome = pushInstallAndLaunch(apk, versionCode, uninstallExistingFirst, progress);
        return new Result(model, outcome.versionChecked(), outcome.selfUpdatePermissionGranted());
    }

    UsbResult installViaUsb(Context context, UsbDevice device, boolean uninstallExistingFirst,
                            byte[] apk, int versionCode, BandProtocol.Progress progress) throws Exception {
        closeDadbOnly();
        setThrowOnUnauthorised(false);
        setTimeout(35, TimeUnit.SECONDS);
        progress.report("正在通过 USB 底座直连手表（首次连接请立刻在手表屏幕勾选「始终允许」并点确定）", -1);
        String model = connectUsbWatch(context, device);
        PushOutcome outcome = pushInstallAndLaunch(apk, versionCode, uninstallExistingFirst, progress);

        String wifiIp = "";
        try {
            wifiIp = extractWlanIpv4(command("ip -4 -o addr show wlan0"));
        } catch (Exception ignored) {
        }
        boolean tcpipEnabled = false;
        try (RawStream tcpip = openRawStream("tcpip:" + LEGACY_ADB_PORT)) {
            String reply = readReply(tcpip);
            tcpipEnabled = reply.toLowerCase(Locale.ROOT).contains("restarting") || reply.trim().isEmpty();
        } catch (Exception ignored) {
        }
        return new UsbResult(model, outcome.versionChecked(), tcpipEnabled, wifiIp,
                outcome.selfUpdatePermissionGranted());
    }

    SelfUpdateGrantResult grantSelfUpdatePermission(String ip, int port, boolean allowScreenAuthorization,
                                                    BandProtocol.Progress progress) throws Exception {
        boolean legacyPrompt = allowScreenAuthorization || port == LEGACY_ADB_PORT;
        if (legacyPrompt) {
            setThrowOnUnauthorised(false);
            setTimeout(35, TimeUnit.SECONDS);
            progress.report("正在直连手表调试端口（首次请在手表勾选「始终允许」并点确定）", -1);
        } else {
            setThrowOnUnauthorised(true);
            setTimeout(15, TimeUnit.SECONDS);
            progress.report("正在连接手表无线调试端口…", -1);
        }
        String model = connectWatch(ip, port, legacyPrompt);
        return grantConnectedSelfUpdatePermission(model, progress);
    }

    SelfUpdateGrantResult grantSelfUpdatePermissionViaUsb(Context context, UsbDevice device,
                                                          BandProtocol.Progress progress) throws Exception {
        closeDadbOnly();
        setThrowOnUnauthorised(false);
        setTimeout(35, TimeUnit.SECONDS);
        progress.report("正在通过 USB 底座直连手表…", -1);
        String model = connectUsbWatch(context, device);
        return grantConnectedSelfUpdatePermission(model, progress);
    }

    private SelfUpdateGrantResult grantConnectedSelfUpdatePermission(String model,
                                                                     BandProtocol.Progress progress) throws Exception {
        progress.report("正在核对手表已装版本与自更新权限…", -1);
        String dumpsys = "";
        try {
            dumpsys = command(DUMPSYS_APP);
        } catch (Exception ignored) {
        }
        AppUpdate.Installed installed = parseDumpsysInstalled(dumpsys);
        if (installed == null) {
            installed = readConnectedInstalled();
        }
        if (installed == null) {
            return new SelfUpdateGrantResult(model, null, SelfUpdateGrantStatus.APP_NOT_INSTALLED);
        }
        if (!dumpsys.isEmpty() && !dumpsysDeclaresSelfUpdatePermission(dumpsys)) {
            return new SelfUpdateGrantResult(model, installed, SelfUpdateGrantStatus.OLD_WATCH_APK_MISSING_PERMISSION);
        }
        progress.report("正在为手表腕上车控写入应用内自更新授权…", -1);
        boolean granted = grantSelfUpdatePermissionBestEffort();
        return new SelfUpdateGrantResult(model, installed,
                granted ? SelfUpdateGrantStatus.GRANTED : SelfUpdateGrantStatus.ROM_RESTRICTED);
    }

    private boolean grantSelfUpdatePermissionBestEffort() {
        try {
            String setReply = command(GRANT_SELF_UPDATE_APPOPS_COMMAND);
            if (setReply != null && (setReply.contains("Error:") || setReply.contains("Unknown operation"))) {
                return false;
            }
            String verify = command(QUERY_SELF_UPDATE_APPOPS_COMMAND);
            return isSelfUpdateAppOpsAllowed(verify);
        } catch (Exception ignored) {
            return false;
        }
    }

    private PushOutcome pushInstallAndLaunch(byte[] apk, int versionCode, boolean uninstallExistingFirst,
                                             BandProtocol.Progress progress) throws Exception {
        if (uninstallExistingFirst) {
            progress.report("正在卸载手表旧签名版本…", -1);
            try {
                command("pm uninstall " + WATCH_PACKAGE);
            } catch (Exception ignored) {
            }
        }
        progress.report("正在发送手表 APK", 0);
        String response = connectedHuaweiHarmonyWatch
                ? installOnHuaweiHarmonyWatch(apk, progress)
                : streamInstallWithSyncFallback(apk, progress);
        if (!containsInstallSuccess(response)) {
            throw toInstallFailure(response);
        }
        boolean selfUpdateGranted = grantSelfUpdatePermissionBestEffort();
        launchWatchAppBestEffort();
        boolean verified = versionCode != 0 && verifyInstalledVersionCode(versionCode);
        return new PushOutcome(verified, selfUpdateGranted);
    }

    private String streamInstallWithSyncFallback(byte[] apk, BandProtocol.Progress progress) throws Exception {
        try (RawStream stream = openRawStream("exec:cmd package install -r -S " + apk.length)) {
            OutputStream output = stream.outputStream();
            for (int offset = 0; offset < apk.length;) {
                int length = Math.min(CHUNK_SIZE, apk.length - offset);
                output.write(apk, offset, length);
                offset += length;
                progress.report("正在发送手表 APK", offset * 100 / apk.length);
            }
            output.flush();
            progress.report("等待手表确认安装", -1);
            String response = readReply(stream);
            if (containsInstallSuccess(response) || response.contains("Failure [")) {
                return response;
            }
        } catch (IOException streamUnsupported) {
            // Older Android 8.1 / Wear OS 2 / customized ColorOS Watch adbd may reject exec:cmd package install -S;
            // fall through to universal ADB SYNC push + pm install -r.
        }
        return installViaSyncPush(apk, progress);
    }

    /**
     * Huawei WATCH 3 / 4 (HarmonyOS 2-4 dual-framework) blocks unverified ADB installs via
     * {@code com.android.packageinstaller} ("未知应用无法安装" / "不允许安装未知来源应用") and removes the
     * user-visible unknown-sources switch. Upload the APK completely first while keeping the
     * system installer untouched, then run a single on-watch {@code trap}-guarded shell transaction
     * that temporarily disables {@code com.android.packageinstaller}, installs the staged APK, and
     * immediately re-enables {@code com.android.packageinstaller} even if Wi-Fi drops mid-command.
     */
    private String installOnHuaweiHarmonyWatch(byte[] apk, BandProtocol.Progress progress) throws Exception {
        syncPushTempApk(apk, "正在向华为手表传输 APK", progress);
        progress.report("正在兼容华为未知应用校验并确认安装", -1);
        return executeHuaweiGuardedPmInstall(REMOTE_TMP_APK, this::command);
    }

    private String installViaSyncPush(byte[] apk, BandProtocol.Progress progress) throws Exception {
        syncPushTempApk(apk, "正在通过兼容模式传输手表 APK", progress);
        try {
            progress.report("等待手表确认安装", -1);
            return command("pm install -r " + REMOTE_TMP_APK);
        } finally {
            try {
                command("rm -f " + REMOTE_TMP_APK);
            } catch (Exception ignored) {
            }
        }
    }

    private void syncPushTempApk(byte[] apk, String progressLabel, BandProtocol.Progress progress) throws Exception {
        progress.report(progressLabel, 0);
        String spec = REMOTE_TMP_APK + ",0644";
        byte[] specBytes = spec.getBytes(StandardCharsets.UTF_8);
        try (RawStream sync = openRawStream("sync:")) {
            OutputStream out = sync.outputStream();
            InputStream in = sync.inputStream();
            writeSyncHeader(out, "SEND", specBytes.length);
            out.write(specBytes);
            for (int offset = 0; offset < apk.length;) {
                int length = Math.min(CHUNK_SIZE, apk.length - offset);
                writeSyncHeader(out, "DATA", length);
                out.write(apk, offset, length);
                offset += length;
                progress.report(progressLabel, offset * 100 / apk.length);
            }
            int mtimeSec = (int) (System.currentTimeMillis() / 1000L);
            writeSyncHeader(out, "DONE", mtimeSec);
            out.flush();

            byte[] status = readExact(in, 8);
            String tag = new String(status, 0, 4, StandardCharsets.US_ASCII);
            int msgLen = ByteBuffer.wrap(status, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if ("FAIL".equals(tag)) {
                String reason = msgLen > 0 && msgLen <= 4096
                        ? WatchTransportCompliance.scrubSensitiveText(
                                new String(readExact(in, msgLen), StandardCharsets.UTF_8))
                        : "传输被拒绝";
                throw new InstallFailure("向手表写入临时安装包失败：" + reason);
            }
            if (!"OKAY".equals(tag)) {
                throw new InstallFailure("手表文件同步响应异常");
            }
        }
    }

    static String buildHuaweiSafeInstallShellCommand(String remoteApkPath) {
        return "trap '" + ENABLE_HUAWEI_PACKAGE_INSTALLER_COMMAND + " >/dev/null 2>&1; "
                + "rm -f " + remoteApkPath + " >/dev/null 2>&1' EXIT HUP INT TERM; "
                + "pm disable-user --user 0 " + HUAWEI_PACKAGE_INSTALLER + " >/dev/null 2>&1 "
                + "|| pm disable-user " + HUAWEI_PACKAGE_INSTALLER + " >/dev/null 2>&1 || true; "
                + "pm install -r " + remoteApkPath + "; "
                + ENABLE_HUAWEI_PACKAGE_INSTALLER_COMMAND + " >/dev/null 2>&1 || true; "
                + "rm -f " + remoteApkPath + " >/dev/null 2>&1 || true";
    }

    static String executeHuaweiGuardedPmInstall(String remoteApkPath, ShellRunner shell) throws Exception {
        try {
            return shell.run(buildHuaweiSafeInstallShellCommand(remoteApkPath));
        } finally {
            try {
                shell.run(ENABLE_HUAWEI_PACKAGE_INSTALLER_COMMAND);
            } catch (Exception ignored) {
            }
            try {
                shell.run("rm -f " + remoteApkPath);
            } catch (Exception ignored) {
            }
        }
    }

    static boolean healHuaweiPackageInstallerIfDisabled(ShellRunner shell) {
        try {
            String disabled = shell.run(LIST_DISABLED_PACKAGES_COMMAND);
            if (!isPackageInstallerDisabled(disabled)) {
                return false;
            }
            shell.run(ENABLE_HUAWEI_PACKAGE_INSTALLER_COMMAND);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isPackageInstallerDisabled(String disabledPackagesOutput) {
        if (disabledPackagesOutput == null || disabledPackagesOutput.isEmpty()) return false;
        String target = "package:" + HUAWEI_PACKAGE_INSTALLER;
        for (String line : disabledPackagesOutput.replace("\r", "").split("\n")) {
            if (target.equals(line.trim())) {
                return true;
            }
        }
        return false;
    }

    private static void writeSyncHeader(OutputStream out, String id, int arg) throws IOException {
        byte[] header = new byte[8];
        byte[] idBytes = id.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(idBytes, 0, header, 0, 4);
        ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(arg);
        out.write(header);
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(buf, read, length - read);
            if (n < 0) throw new IOException("手表同步流提前关闭");
            read += n;
        }
        return buf;
    }

    private void launchWatchAppBestEffort() {
        try {
            String resolved = "";
            try {
                resolved = command(RESOLVE_LAUNCHER_COMMAND);
            } catch (Exception ignored) {
            }
            String cmd = resolveLaunchCommand(resolved);
            String out = command(cmd);
            if (out.contains("Error") || out.contains("does not exist")) {
                command(MONKEY_LAUNCH_COMMAND);
            }
        } catch (Exception ignored) {
        }
    }

    private boolean verifyInstalledVersionCode(int expectedCode) {
        try {
            AppUpdate.Installed viaDumpsys = parseDumpsysInstalled(command(DUMPSYS_APP));
            if (viaDumpsys != null && viaDumpsys.code() == expectedCode) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            return installedCode(command(LIST_APP)) == expectedCode;
        } catch (Exception ignored) {
            return false;
        }
    }

    AppUpdate.Installed readInstalled(String ip, int port) throws Exception {
        setThrowOnUnauthorised(true);
        setTimeout(5, TimeUnit.SECONDS);
        connectWatch(ip, port, false, true);
        return readConnectedInstalled();
    }

    AppUpdate.Installed readInstalledViaUsb(Context context, UsbDevice device) throws Exception {
        closeDadbOnly();
        setThrowOnUnauthorised(false);
        setTimeout(25, TimeUnit.SECONDS);
        connectUsbWatch(context, device);
        return readConnectedInstalled();
    }

    private AppUpdate.Installed readConnectedInstalled() throws Exception {
        AppUpdate.Installed dumpsys = parseDumpsysInstalled(command(DUMPSYS_APP));
        if (dumpsys != null) return dumpsys;
        try {
            long code = installedCode(command(LIST_APP));
            if (code > 0) return new AppUpdate.Installed("", code);
        } catch (IOException ignored) {
            // API < 29 (e.g. OPPO Watch 1 on Android 8.1) does not support --show-versioncode;
            // null dumpsys above already confirmed the package is absent.
        }
        return null;
    }

    private String connectWatch(String ip, int port, boolean legacyPrompt) throws Exception {
        return connectWatch(ip, port, legacyPrompt, false);
    }

    private String connectWatch(String ip, int port, boolean legacyPrompt, boolean fastProbe) throws Exception {
        closeDadbOnly();
        connectedHuaweiHarmonyWatch = false;
        // Prioritize Apache-2.0 dadb daemonless direct TCP socket for port-5555 channels
        // (Huawei WATCH 3/4 HarmonyOS 2-4, Wear OS 2, and OTG tcpip:5555-activated watches).
        if (shouldTryDadbFirst(port, legacyPrompt)) {
            int connectMs = fastProbe ? 2_500 : 6_000;
            int socketMs = fastProbe ? 4_000 : (legacyPrompt ? 35_000 : 18_000);
            try {
                activeDadb = WatchDadbTransport.connectDirect(
                        ip, port, identity.key(), identity.certificate().getPublicKey(),
                        getDeviceName(), connectMs, socketMs);
                return verifyConnectedDeviceIsWatch(fastProbe);
            } catch (SocketTimeoutException authOrNetworkTimeout) {
                closeDadbOnly();
                throw new InstallFailure(legacyPrompt
                        ? "等待手表授权或响应超时：请在手表屏幕勾选「始终允许」并点确定；同时确认已临时关闭手表蓝牙保持 WLAN 在线（若遇公共 Wi-Fi AP 隔离请改开手机个人热点）"
                        : "连接手表超时：请确认配对前已临时关闭手表蓝牙保持 WLAN 在线，若遇公共 Wi-Fi AP 隔离请切换连接本手机个人热点");
            } catch (IOException dadbFallback) {
                // Remote watch adbd on newer firmware may demand Android 11+ STLS (TLS 1.3 upgrade);
                // fall through seamlessly to the TLS-capable connection manager.
                closeDadbOnly();
            }
        }
        try {
            if (!connect(ip, port)) {
                throw new InstallFailure(legacyPrompt
                        ? "等待手表授权超时，请在手表屏幕勾选「始终允许」并点确定后重试"
                        : "连接手表超时：请确认手表亮屏、已临时关闭手表蓝牙以保持 WLAN 在线，若遇公共 Wi-Fi AP 隔离请切换连接本手机个人热点");
            }
        } catch (AdbPairingRequiredException pairing) {
            throw new InstallFailure("请先在「1. 首次配对」使用手表 6 位配对码完成无线调试配对", pairing);
        } catch (AdbAuthenticationFailedException unauthorised) {
            throw new InstallFailure(legacyPrompt
                    ? "手表未通过调试授权，请在手表屏幕勾选「始终允许」并点击允许调试后重试"
                    : "手表尚未授权本手机，请先在「1. 首次配对」完成 6 位码配对", unauthorised);
        }
        return verifyConnectedDeviceIsWatch(fastProbe);
    }

    static boolean shouldTryDadbFirst(int port, boolean legacyPrompt) {
        return port == LEGACY_ADB_PORT || legacyPrompt;
    }

    private RawStream openRawStream(String destination) throws Exception {
        WatchDadbTransport dadb = activeDadb;
        if (dadb != null) {
            return dadb.openStream(destination);
        }
        final AdbStream stream = openStream(destination);
        return new RawStream() {
            @Override public InputStream inputStream() { return stream.openInputStream(); }
            @Override public OutputStream outputStream() { return stream.openOutputStream(); }
            @Override public void close() throws IOException { stream.close(); }
        };
    }

    private void closeDadbOnly() {
        WatchDadbTransport dadb = activeDadb;
        activeDadb = null;
        if (dadb != null) {
            try {
                dadb.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void close() throws IOException {
        closeDadbOnly();
        super.close();
    }

    private String connectUsbWatch(Context context, UsbDevice device) throws Exception {
        connectedHuaweiHarmonyWatch = false;
        try {
            if (!connectUsb(context, device)) {
                throw new InstallFailure("等待手表 USB 调试授权超时：请在手表屏幕勾选「始终允许」并点确定，同时确认手表下拉/上滑 USB 用途已选为「传输文件」");
            }
        } catch (AdbAuthenticationFailedException unauthorised) {
            throw new InstallFailure("手表拒绝了 USB 调试授权，请重新插拔充电底座并在手表屏幕勾选「始终允许」后点确定", unauthorised);
        } catch (IOException usbFailure) {
            throw new InstallFailure("无法打开手表 USB 调试连接：请确认手表已开启「开发者选项 → USB 调试」且 USB 用途设为「传输文件」", usbFailure);
        }
        return verifyConnectedDeviceIsWatch(false);
    }

    private String verifyConnectedDeviceIsWatch(boolean fastProbe) throws Exception {
        String model = command("getprop ro.product.model").trim();
        String characteristics = command("getprop ro.build.characteristics").trim();
        String features = command("pm list features");
        if (!isWatch(model, characteristics, features)) {
            throw new InstallFailure("连接的设备未被识别为支持安装 APK 的智能手表（若本手机自身开启了无线调试，请先关闭手机自身的无线调试后重试）");
        }
        boolean huaweiHarmony = isHuaweiHarmonyWatch("", model, "");
        if (!huaweiHarmony && !fastProbe) {
            String manufacturer = "";
            String harmonyPlatform = "";
            try {
                manufacturer = command("getprop ro.product.manufacturer").trim();
                harmonyPlatform = command("getprop hw_sc.build.platform.version").trim();
                if (harmonyPlatform.isEmpty()) {
                    harmonyPlatform = command("getprop ro.build.harmony.version").trim();
                }
            } catch (Exception ignored) {
            }
            huaweiHarmony = isHuaweiHarmonyWatch(manufacturer, model, harmonyPlatform);
        }
        connectedHuaweiHarmonyWatch = huaweiHarmony;
        if (huaweiHarmony) {
            healHuaweiPackageInstallerIfDisabled(this::command);
        }
        return model;
    }

    static boolean isHuaweiHarmonyWatch(String manufacturer, String model, String harmonyVersion) {
        String cleanModel = model == null ? "" : model.trim();
        if (!cleanModel.isEmpty() && EXCLUDED_NON_APK_WATCH.matcher(cleanModel).matches()) {
            return false;
        }
        if (!cleanModel.isEmpty() && HUAWEI_WEAR_OS_2_MODEL.matcher(cleanModel).matches()) {
            return false;
        }
        if (!cleanModel.isEmpty() && HUAWEI_HARMONY_WATCH_MODEL.matcher(cleanModel).matches()) {
            return true;
        }
        String cleanHarmony = harmonyVersion == null ? "" : harmonyVersion.trim();
        if (!cleanHarmony.isEmpty()) {
            return true;
        }
        String cleanManufacturer = manufacturer == null ? "" : manufacturer.trim().toLowerCase(Locale.ROOT);
        return cleanManufacturer.contains("huawei") && cleanModel.toLowerCase(Locale.ROOT).contains("watch");
    }

    static boolean containsInstallSuccess(String response) {
        if (response == null) return false;
        for (String line : response.replace("\r", "").split("\n")) {
            if ("Success".equals(line.trim())) return true;
        }
        return false;
    }

    static String resolveLaunchCommand(String resolveActivityOutput) {
        if (resolveActivityOutput != null && !resolveActivityOutput.isEmpty()) {
            String[] lines = resolveActivityOutput.replace("\r", "").split("\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].trim();
                if (RESOLVED_COMPONENT.matcher(line).matches()) {
                    return "am start -n " + line;
                }
            }
        }
        return WATCH_LAUNCH_COMMAND;
    }

    static AppUpdate.Installed parseDumpsysInstalled(String dumpsysOutput) {
        if (dumpsysOutput == null || dumpsysOutput.isEmpty()) return null;
        String activeSection = dumpsysOutput;
        int hiddenIdx = activeSection.indexOf("Hidden system packages:");
        if (hiddenIdx >= 0) {
            activeSection = activeSection.substring(0, hiddenIdx);
        }
        if (!activeSection.contains("Package [" + WATCH_PACKAGE + "]")) {
            return null;
        }
        Matcher codeMatcher = DUMPSYS_VERSION_CODE.matcher(activeSection);
        if (!codeMatcher.find()) return null;
        long code;
        try {
            code = Long.parseLong(codeMatcher.group(1));
        } catch (NumberFormatException invalid) {
            return null;
        }
        if (code <= 0) return null;
        String version = "";
        Matcher nameMatcher = DUMPSYS_VERSION_NAME.matcher(activeSection);
        if (nameMatcher.find()) {
            String candidate = nameMatcher.group(1).trim();
            if (candidate.matches("[0-9a-zA-Z.+_-]{1,64}")) {
                version = candidate;
            }
        }
        return new AppUpdate.Installed(version, code);
    }

    static boolean dumpsysDeclaresSelfUpdatePermission(String dumpsysOutput) {
        if (dumpsysOutput == null || dumpsysOutput.isEmpty()) return false;
        String activeSection = dumpsysOutput;
        int hiddenIdx = activeSection.indexOf("Hidden system packages:");
        if (hiddenIdx >= 0) {
            activeSection = activeSection.substring(0, hiddenIdx);
        }
        if (!activeSection.contains("Package [" + WATCH_PACKAGE + "]")) {
            return false;
        }
        return activeSection.contains(SELF_UPDATE_PERMISSION);
    }

    static boolean isSelfUpdateAppOpsAllowed(String appOpsOutput) {
        if (appOpsOutput == null || appOpsOutput.trim().isEmpty()) return false;
        String lower = appOpsOutput.toLowerCase(Locale.ROOT);
        if (lower.contains("error:") || lower.contains("unknown") || lower.contains("no operations")
                || lower.contains("not found")) {
            return false;
        }
        if (APPOPS_NON_ALLOW_LINE.matcher(appOpsOutput).find()) {
            return false;
        }
        return APPOPS_ALLOW_LINE.matcher(appOpsOutput).find();
    }

    static String extractWlanIpv4(String ipAddrOutput) {
        if (ipAddrOutput == null || ipAddrOutput.isEmpty()) return "";
        Matcher matcher = WLAN_IPV4.matcher(ipAddrOutput);
        return matcher.find() ? matcher.group(1) : "";
    }

    static long installedCode(String packages) throws IOException {
        Matcher app = APP_LINE.matcher(packages);
        if (app.find()) {
            try {
                return Long.parseLong(app.group(1));
            } catch (NumberFormatException malformed) {
                throw new IOException("手表上的应用版本号无法识别", malformed);
            }
        }
        if (Arrays.stream(packages.split("\\r?\\n")).anyMatch(line -> !line.trim().isEmpty()
                && (!line.startsWith("package:") || line.startsWith("package:" + WATCH_PACKAGE + " ")))) {
            throw new IOException("手表未返回可识别的应用列表");
        }
        return 0;
    }

    private String command(String command) throws Exception {
        try (RawStream stream = openRawStream("shell:" + command)) {
            return readReply(stream);
        }
    }

    static boolean isWatch(String model, String featureList) {
        return isWatch(model, "", featureList);
    }

    static boolean isWatch(String model, String characteristics, String featureList) {
        String cleanModel = model == null ? "" : model.trim();
        if (!cleanModel.isEmpty() && EXCLUDED_NON_APK_WATCH.matcher(cleanModel).matches()) {
            return false;
        }
        if (!cleanModel.isEmpty() && KNOWN_WATCH_MODEL.matcher(cleanModel).matches()) {
            return true;
        }
        if (characteristics != null && !characteristics.isEmpty()) {
            for (String token : characteristics.split("[,\\s]+")) {
                if ("watch".equalsIgnoreCase(token.trim())) {
                    return true;
                }
            }
        }
        if (featureList == null || featureList.isEmpty()) return false;
        return Arrays.asList(featureList.replace("\r", "").split("\n")).contains(WATCH_FEATURE);
    }

    private static String readReply(RawStream stream) throws IOException {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        InputStream in = stream.inputStream();
        int length;
        while ((length = in.read(buffer, 0, buffer.length)) != -1) {
            if (length > MAX_REPLY_SIZE - reply.size()) throw new InstallFailure("手表回复异常");
            reply.write(buffer, 0, length);
        }
        return new String(reply.toByteArray(), StandardCharsets.UTF_8);
    }

    static InstallFailure toInstallFailure(String response) {
        String lower = response == null ? "" : response.toUpperCase(Locale.ROOT);
        boolean sigConflict = lower.contains("UPDATE_INCOMPATIBLE") || lower.contains("SHARED_USER_INCOMPATIBLE");
        return new InstallFailure(describeInstallFailure(response), sigConflict);
    }

    static String describeInstallFailure(String response) {
        String lower = response == null ? "" : response.toUpperCase(Locale.ROOT);
        if (lower.contains("UPDATE_INCOMPATIBLE")) {
            return "安装失败，手表上已有不同签名的旧版应用（可点击「卸载旧版并立即重装」一键解决）";
        }
        if (lower.contains("VERSION_DOWNGRADE")) {
            return "安装失败，手表上已装应用的构建号更高（如需降级请先在手表卸载旧版）";
        }
        if (lower.contains("INSUFFICIENT_STORAGE")) {
            return "安装失败，手表存储空间不足，请先清理手表多余应用或表盘";
        }
        if (lower.contains("USER_RESTRICTED")
                || lower.contains("VERIFICATION_FAILURE")
                || lower.contains("APP_SOURCE_NOT_TRUSTED")) {
            return "安装被手表系统未知来源安全策略拦截：请在手表屏幕点击「允许/继续安装」，或在手表开发者选项中关闭「监控 ADB 安装应用」并保持亮屏后重试";
        }
        if (lower.contains("NO_CERTIFICATES") || lower.contains("PARSE_FAILED")) {
            return "安装包校验失败，请恢复自动选包或重新下载完整的手表 APK";
        }
        return "手表未确认安装成功，请在手表上检查应用的安装状态";
    }

    static String localIp(String text) throws IOException {
        String ip = text.trim();
        if (ip.startsWith("[") && ip.endsWith("]")) ip = ip.substring(1, ip.length() - 1);
        InetAddress address;
        try {
            if (ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
                byte[] ipv4 = new byte[4];
                String[] octets = ip.split("\\.");
                for (int index = 0; index < octets.length; index++) {
                    int value = Integer.parseInt(octets[index]);
                    if (value > 255) throw new UnknownHostException();
                    ipv4[index] = (byte) value;
                }
                address = InetAddress.getByAddress(ipv4);
            } else if (ip.contains(":") && ip.matches("[0-9a-fA-F:.]+")) {
                address = InetAddress.getByName(ip);
            } else {
                throw new UnknownHostException();
            }
        } catch (UnknownHostException invalid) {
            throw new InstallFailure("请输入手表无线调试页面显示的有效 IP 地址", invalid);
        }
        byte[] bytes = address.getAddress();
        boolean uniqueLocalV6 = bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
        if (!address.isSiteLocalAddress() && !address.isLinkLocalAddress() && !uniqueLocalV6) {
            throw new InstallFailure("请使用同一热点或可信 Wi-Fi 下手表的局域网 IP");
        }
        return address.getHostAddress();
    }

    static int port(String text) {
        String port = text.trim();
        if (port.matches("[0-9]{1,5}")) {
            int number = Integer.parseInt(port);
            if (number > 0 && number <= 65535) return number;
        }
        throw new IllegalArgumentException("请输入 1 到 65535 之间的手表端口");
    }
}
