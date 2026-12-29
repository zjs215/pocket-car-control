package com.otrong.carcontrol.watch;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Streaming {@link PackageInstaller.Session} self-upgrader, self-signature certificate verifier,
 * three-tier unknown-sources permission helper, and orphan session/cache cleaner for {@code android/watch}.
 */
final class WatchSelfInstaller {
    static final String UPDATES_CACHE_DIR = "updates";
    private static final String WATCH_HARDWARE_FEATURE = "android.hardware.type.watch";
    private static final int STREAM_BUFFER_BYTES = 16 * 1024;
    private static final long STALE_SESSION_AGE_MS = 24L * 60L * 60L * 1000L;
    private static final long STALE_FILE_AGE_MS = 48L * 60L * 60L * 1000L;
    private static final Pattern STAGED_CODE_PATTERN = Pattern.compile("^watch-(\\d+)-");

    private WatchSelfInstaller() {}

    static boolean canInstallPackages(Context context) {
        if (context == null) return false;
        try {
            return context.getPackageManager().canRequestPackageInstalls();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Attempts to launch the watch OS's "Install unknown apps" or app details settings screen.
     * Returns {@code false} on stripped Wear OS / ColorOS Watch ROMs where the settings activity
     * was removed, allowing the caller to display the one-time {@code 车控安装助手} {@code appops} guide.
     */
    static boolean tryOpenUnknownSourcesSettings(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        Uri pkgUri = Uri.parse("package:" + activity.getPackageName());
        Intent[] candidates = new Intent[]{
                new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri),
                new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        };
        for (Intent intent : candidates) {
            try {
                activity.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        return false;
    }

    static File updatesDir(Context context) {
        File dir = new File(context.getCacheDir(), UPDATES_CACHE_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File partFile(Context context, long versionCode, String sha256Hex) {
        String prefix = sha256Hex != null && sha256Hex.length() >= 12
                ? sha256Hex.substring(0, 12).toLowerCase(Locale.ROOT)
                : "pkg";
        return new File(updatesDir(context), "watch-" + versionCode + "-" + prefix + ".apk.part");
    }

    static File finalFile(Context context, long versionCode, String sha256Hex) {
        String prefix = sha256Hex != null && sha256Hex.length() >= 12
                ? sha256Hex.substring(0, 12).toLowerCase(Locale.ROOT)
                : "pkg";
        return new File(updatesDir(context), "watch-" + versionCode + "-" + prefix + ".apk");
    }

    static void sweepOrphanSessionsAndCache(Context context, long installedVersionCode) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        try {
            PackageInstaller installer = context.getPackageManager().getPackageInstaller();
            List<PackageInstaller.SessionInfo> sessions = installer.getMySessions();
            if (sessions != null) {
                for (PackageInstaller.SessionInfo info : sessions) {
                    if (info == null) continue;
                    boolean expired = Build.VERSION.SDK_INT >= 29
                            && (info.getUpdatedMillis() <= 0L || now - info.getUpdatedMillis() > STALE_SESSION_AGE_MS);
                    if (expired || !info.isActive()) {
                        abandonQuietly(installer, info.getSessionId());
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }

        File dir = new File(context.getCacheDir(), UPDATES_CACHE_DIR);
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (shouldPurgeCachedUpdateFile(file.getName(), file.lastModified(), now, installedVersionCode)) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    static boolean shouldPurgeCachedUpdateFile(String fileName, long lastModifiedMs,
                                               long nowMs, long installedVersionCode) {
        if (fileName == null || fileName.isEmpty()) return false;
        if (lastModifiedMs > 0L && nowMs - lastModifiedMs > STALE_FILE_AGE_MS) {
            return true;
        }
        Matcher m = STAGED_CODE_PATTERN.matcher(fileName);
        if (m.find()) {
            try {
                long stagedCode = Long.parseLong(m.group(1));
                if (installedVersionCode > 0L && stagedCode <= installedVersionCode) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                return true;
            }
        }
        return false;
    }

    static void verifyStagedApk(Context context, File apkFile, String expectedVersionName, long expectedVersionCode)
            throws IOException {
        if (apkFile == null || !apkFile.isFile()) {
            throw new IOException("更新包文件不存在");
        }
        long length = apkFile.length();
        if (length < WatchBulkSppProtocol.MIN_APK_BYTES || length > WatchBulkSppProtocol.MAX_APK_BYTES) {
            throw new IOException("更新包文件大小异常");
        }
        PackageManager pm = context.getPackageManager();
        PackageInfo selfInfo;
        try {
            //noinspection WrongConstant
            selfInfo = pm.getPackageInfo(context.getPackageName(), selfSigningQueryFlags(Build.VERSION.SDK_INT));
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("无法读取当前手表应用签名信息", e);
        }
        int archiveFlags = archiveQueryFlags(Build.VERSION.SDK_INT);
        //noinspection WrongConstant
        PackageInfo archive = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), archiveFlags);
        if (archive == null) {
            throw new IOException("手表更新包解析失败");
        }
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new IOException("更新包包名不匹配");
        }
        long selfCode = getPackageVersionCode(selfInfo);
        long archiveCode = getPackageVersionCode(archive);
        if (archiveCode <= selfCode) {
            throw new IOException("更新包构建号不高于当前已装版本（#" + archiveCode + " <= #" + selfCode + "）");
        }
        if (expectedVersionCode > 0L && archiveCode != expectedVersionCode) {
            throw new IOException("更新包构建号与清单不一致（#" + archiveCode + " != #" + expectedVersionCode + "）");
        }
        String cleanExpectedName = expectedVersionName == null ? "" : expectedVersionName.trim();
        String archiveName = archive.versionName == null ? "" : archive.versionName.trim();
        if (!cleanExpectedName.isEmpty() && !cleanExpectedName.equals(archiveName)) {
            throw new IOException("更新包版本号与清单不一致（" + archiveName + " != " + cleanExpectedName + "）");
        }
        if (archive.reqFeatures != null && archive.reqFeatures.length > 0) {
            boolean hasWatchFeature = false;
            for (FeatureInfo feature : archive.reqFeatures) {
                if (feature != null && WATCH_HARDWARE_FEATURE.equals(feature.name)) {
                    hasWatchFeature = true;
                    break;
                }
            }
            if (!hasWatchFeature) {
                throw new IOException("该安装包不是穿戴手表专属 APK");
            }
        }
        Set<String> selfDigests = collectPackageSigningDigests(selfInfo);
        Set<String> archiveDigests = collectPackageSigningDigests(archive);
        if (!areSigningDigestsCompatible(selfDigests, archiveDigests)) {
            throw new IOException("更新包官方签名校验未通过");
        }
    }

    @SuppressWarnings("deprecation")
    static int selfSigningQueryFlags(int sdkInt) {
        if (sdkInt >= Build.VERSION_CODES.P) {
            return Api28Impl.signingCertificatesFlag();
        }
        return PackageManager.GET_SIGNATURES;
    }

    static int archiveQueryFlags(int sdkInt) {
        return selfSigningQueryFlags(sdkInt) | PackageManager.GET_CONFIGURATIONS;
    }

    @SuppressWarnings("deprecation")
    static long getPackageVersionCode(PackageInfo info) {
        if (info == null) return 0L;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Api28Impl.getLongVersionCode(info);
        }
        return legacyVersionCodeToLong(info.versionCode);
    }

    static long legacyVersionCodeToLong(int versionCode) {
        return versionCode & 0xFFFFFFFFL;
    }

    @SuppressWarnings("deprecation")
    static Set<String> collectPackageSigningDigests(PackageInfo info) {
        if (info == null) return Collections.emptySet();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Set<String> api28 = Api28Impl.collectSigningDigests(info);
            if (!api28.isEmpty()) {
                return api28;
            }
        }
        return collectLegacySignatureDigests(info.signatures);
    }

    static Set<String> collectLegacySignatureDigests(Signature[] signatures) {
        if (signatures == null || signatures.length == 0) return Collections.emptySet();
        List<byte[]> rawCerts = new ArrayList<>(signatures.length);
        for (Signature sig : signatures) {
            if (sig != null) {
                byte[] bytes = sig.toByteArray();
                if (bytes != null && bytes.length > 0) {
                    rawCerts.add(bytes);
                }
            }
        }
        return collectRawCertificateDigests(rawCerts);
    }

    static Set<String> collectRawCertificateDigests(List<byte[]> rawCerts) {
        if (rawCerts == null || rawCerts.isEmpty()) return Collections.emptySet();
        List<String> uniqueSorted = new ArrayList<>(rawCerts.size());
        Set<String> seen = new HashSet<>();
        for (byte[] cert : rawCerts) {
            if (cert != null && cert.length > 0) {
                String hex = sha256Hex(cert);
                if (seen.add(hex)) {
                    uniqueSorted.add(hex);
                }
            }
        }
        if (uniqueSorted.isEmpty()) return Collections.emptySet();
        if (uniqueSorted.size() == 1) {
            return Collections.singleton(uniqueSorted.get(0));
        }
        Collections.sort(uniqueSorted);
        StringBuilder composite = new StringBuilder("multi:");
        for (int i = 0; i < uniqueSorted.size(); i++) {
            if (i > 0) composite.append('+');
            composite.append(uniqueSorted.get(i));
        }
        return Collections.singleton(composite.toString());
    }

    static boolean areSigningDigestsCompatible(Set<String> selfDigests, Set<String> archiveDigests) {
        if (selfDigests == null || selfDigests.isEmpty() || archiveDigests == null || archiveDigests.isEmpty()) {
            return false;
        }
        for (String digest : selfDigests) {
            if (archiveDigests.contains(digest)) {
                return true;
            }
        }
        return false;
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static final class Api28Impl {
        static int signingCertificatesFlag() {
            return PackageManager.GET_SIGNING_CERTIFICATES;
        }

        static long getLongVersionCode(PackageInfo info) {
            return info.getLongVersionCode();
        }

        static Set<String> collectSigningDigests(PackageInfo info) {
            SigningInfo signingInfo = info.signingInfo;
            if (signingInfo == null) return Collections.emptySet();
            Signature[] current = signingInfo.getApkContentsSigners();
            if (signingInfo.hasMultipleSigners()) {
                return collectLegacySignatureDigests(current);
            }
            Set<String> digests = new HashSet<>();
            if (current != null) {
                for (Signature sig : current) {
                    if (sig != null) digests.add(sha256Hex(sig.toByteArray()));
                }
            }
            Signature[] history = signingInfo.getSigningCertificateHistory();
            if (history != null) {
                for (Signature sig : history) {
                    if (sig != null) digests.add(sha256Hex(sig.toByteArray()));
                }
            }
            return digests;
        }
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            return toLowerHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String sha256FileHex(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[STREAM_BUFFER_BYTES];
            try (InputStream in = new FileInputStream(file)) {
                int read;
                while ((read = in.read(buf)) != -1) {
                    md.update(buf, 0, read);
                }
            }
            return toLowerHex(md.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String toLowerHex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            chars[i * 2] = alphabet[v >>> 4];
            chars[i * 2 + 1] = alphabet[v & 0x0F];
        }
        return new String(chars);
    }

    static int stageAndCommit(Context context, File verifiedApk, String targetVersion, long targetCode)
            throws IOException {
        long size = verifiedApk.length();
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(size);
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            params.setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE);
        }

        int sessionId = installer.createSession(params);
        boolean staged = false;
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            byte[] buf = new byte[STREAM_BUFFER_BYTES];
            try (InputStream in = new FileInputStream(verifiedApk);
                 OutputStream out = session.openWrite("base.apk", 0L, size)) {
                long written = 0L;
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IOException("安装写入已取消");
                    }
                    out.write(buf, 0, n);
                    written += n;
                }
                if (written != size) {
                    throw new IOException("安装会话写入字节不完整");
                }
                session.fsync(out);
            }

            Intent callback = new Intent(context, WatchUpdateReceiver.class)
                    .setAction(WatchUpdateReceiver.ACTION_INSTALL_RESULT)
                    .setPackage(context.getPackageName())
                    .putExtra(WatchUpdateReceiver.EXTRA_TARGET_VERSION, targetVersion == null ? "" : targetVersion)
                    .putExtra(WatchUpdateReceiver.EXTRA_TARGET_CODE, targetCode);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                piFlags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pendingIntent = PendingIntent.getBroadcast(context, sessionId, callback, piFlags);
            staged = true;
            session.commit(pendingIntent.getIntentSender());
            return sessionId;
        } finally {
            if (!staged) {
                abandonQuietly(installer, sessionId);
            }
        }
    }

    private static void abandonQuietly(PackageInstaller installer, int sessionId) {
        try {
            installer.abandonSession(sessionId);
        } catch (RuntimeException ignored) {
        }
    }
}
