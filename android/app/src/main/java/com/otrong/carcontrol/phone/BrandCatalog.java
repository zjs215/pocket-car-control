package com.otrong.carcontrol.phone;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/** Remote catalog is discovery data only; signed rule payload remains the source of truth. */
final class BrandCatalog {
    static final int MAX_BYTES = 256 * 1024;
    static final int MAX_BRANDS = 128;
    /** Direct Quark Netdisk share folder (not behind Cloudflare), containing 「在线品牌适配包」. */
    static final String QUARK_SHARE_URL = "https://pan.quark.cn/s/d3dd8ef1cf7a";
    static final String QUARK_BRAND_PACK_FOLDER = "在线品牌适配包";

    private static final Set<String> ROOT_KEYS = Set.of("schema", "generatedAt", "brands");
    private static final Set<String> ENTRY_KEYS = Set.of("id", "name", "version", "minPhoneVersionCode",
            "officialVersionName", "officialVersion", "package", "icon", "features", "status", "androidPackage",
            "vehicle_type", "trial", "foregroundLaunch");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,23}");
    private static final Pattern NAME = Pattern.compile("[^\\p{C}]{1,24}");
    private static final Pattern VERSION_NAME = Pattern.compile("[0-9A-Za-z][0-9A-Za-z._-]{0,23}");
    private static final Pattern FEATURE = Pattern.compile("[^\\p{C}]{1,20}");
    private static final Pattern STATUS = Pattern.compile("[^\\p{C}]{1,12}");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    @FunctionalInterface
    interface CatalogFetcher {
        byte[] fetch(boolean forceNoCache) throws IOException;
    }

    record Entry(String id, String name, int version, int minPhoneVersionCode, String officialVersionName,
                 long officialVersion, String packagePath, String iconPath, List<String> features,
                 String status, String androidPackage, VehicleType vehicleType,
                 boolean trial, boolean foregroundLaunch) {

        Entry(String id, String name, int version, int minPhoneVersionCode, String officialVersionName,
              long officialVersion, String packagePath, String iconPath, List<String> features,
              String status, String androidPackage) {
            this(id, name, version, minPhoneVersionCode, officialVersionName, officialVersion,
                    packagePath, iconPath, features, status, androidPackage,
                    VehicleType.CAR, "试用".equals(status),
                    features != null && features.contains(ForegroundLaunchPolicy.FEATURE_TAG));
        }

        Entry {
            vehicleType = vehicleType == null ? VehicleType.CAR : vehicleType;
        }

        boolean isTwoWheel() {
            return vehicleType == VehicleType.TWO_WHEEL;
        }

        URL packageUrl(URL catalogUrl) throws IOException { return resolve(catalogUrl, packagePath); }
    }

    record Snapshot(List<Entry> entries, boolean online, boolean fromCache, String notice, String failureReason) {
        Snapshot(List<Entry> entries, boolean online, String notice) {
            this(entries == null ? List.of() : entries,
                    online,
                    !online && entries != null && !entries.isEmpty(),
                    notice == null ? "" : notice,
                    online ? "" : (notice == null ? "" : notice));
        }

        boolean failed() {
            return !online;
        }
    }

    private BrandCatalog() {}

    static Snapshot load(Context context, URL catalogUrl) {
        return load(context, catalogUrl, false, () -> false, null);
    }

    static Snapshot load(Context context, URL catalogUrl, boolean forceRefresh,
                         BooleanSupplier cancelled, Consumer<Closeable> streamHook) {
        File cache = context == null ? null : cacheFile(context);
        return loadWithFetcher(cache, forceRefresh,
                noCache -> fetch(catalogUrl, MAX_BYTES, catalogUrl, cancelled, noCache, streamHook));
    }

    static Snapshot loadWithFetcher(File cacheFile, boolean forceRefresh, CatalogFetcher fetcher) {
        try {
            byte[] bytes = fetcher.fetch(forceRefresh);
            List<Entry> entries = parse(bytes);
            if (cacheFile != null) {
                writeCacheFile(cacheFile, bytes);
            }
            return new Snapshot(entries, true, false, "", "");
        } catch (IOException | JSONException failure) {
            String reason = describeNetworkFailure(failure);
            List<Entry> cached = readCachedEntries(cacheFile);
            if (!cached.isEmpty()) {
                return new Snapshot(
                        cached,
                        false,
                        true,
                        "在线品牌目录拉取失败（" + reason + "），当前显示本地缓存目录",
                        reason);
            }
            return new Snapshot(
                    List.of(),
                    false,
                    false,
                    "无法拉取在线品牌目录（" + reason + "）",
                    reason);
        }
    }

    static List<Entry> readCachedEntries(Context context) {
        if (context == null) return List.of();
        return readCachedEntries(cacheFile(context));
    }

    static List<Entry> readCachedEntries(File cache) {
        if (cache == null || !cache.isFile()) return List.of();
        long len = cache.length();
        if (len <= 0 || len > MAX_BYTES) return List.of();
        try {
            return parse(Files.readAllBytes(cache.toPath()));
        } catch (IOException | JSONException ignored) {
            return List.of();
        }
    }

    static String describeNetworkFailure(Throwable failure) {
        if (failure == null) return "网络不可用";
        if (failure instanceof SocketTimeoutException) {
            return "连接官网目录超时（可能受节点波动影响）";
        }
        if (failure instanceof UnknownHostException) {
            return "无法解析官网域名（请检查网络或 DNS）";
        }
        if (failure instanceof ConnectException) {
            return "无法连接官网节点";
        }
        if (failure instanceof SSLException) {
            return "安全连接握手超时或异常";
        }
        String raw = failure.getMessage();
        if (raw == null || raw.isBlank()) {
            return "网络不可用";
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("timed out") || lower.contains("timeout")) {
            return "连接官网目录超时（可能受节点波动影响）";
        }
        if (lower.contains("unable to resolve host") || lower.contains("unknownhost")) {
            return "无法解析官网域名（请检查网络或 DNS）";
        }
        if (lower.contains("connection reset") || lower.contains("connection refused")
                || lower.contains("failed to connect") || lower.contains("network is unreachable")) {
            return "无法连接官网节点";
        }
        if (trimmed.startsWith("下载失败（HTTP 52")) {
            return "官网边缘节点响应超时（" + trimmed.substring("下载失败（".length(), trimmed.length() - 1) + "）";
        }
        return trimmed;
    }

    static List<Entry> parse(byte[] bytes) throws IOException, JSONException {
        if (bytes == null || bytes.length > MAX_BYTES) throw new IOException("目录超过大小限制");
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        strictKeys(root, ROOT_KEYS, "目录");
        if (root.getInt("schema") != 1) throw new IOException("不支持的目录版本");
        if (root.has("generatedAt") && !root.isNull("generatedAt")) {
            String generated = root.getString("generatedAt");
            if (!generated.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")) {
                throw new IOException("目录时间格式无效");
            }
        }
        JSONArray brands = root.getJSONArray("brands");
        if (brands.length() > MAX_BRANDS) throw new IOException("目录品牌数量超限");
        List<Entry> entries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < brands.length(); i++) {
            JSONObject item = brands.getJSONObject(i);
            strictKeys(item, ENTRY_KEYS, "品牌条目");
            String id = text(item, "id", ID);
            if (!ids.add(id)) throw new IOException("目录品牌标识重复");
            String name = text(item, "name", NAME);
            int version = item.getInt("version");
            int minPhone = item.getInt("minPhoneVersionCode");
            if (version < 1 || version > 1_000_000 || minPhone < 1) throw new IOException("品牌版本字段无效");
            String officialName = text(item, "officialVersionName", VERSION_NAME);
            long officialVersion = item.getLong("officialVersion");
            if (officialVersion < 1) throw new IOException("官方版本号无效");
            String prefix = id + "/v" + version + "/";
            String packagePath = text(item, "package", Pattern.compile("[a-z0-9][a-z0-9._/-]{0,90}\\.brandpack"));
            if (!packagePath.startsWith(prefix) || packagePath.contains("..") || packagePath.contains("//")) {
                throw new IOException("目录适配包路径无效");
            }
            String iconPath = text(item, "icon", Pattern.compile("[a-z0-9][a-z0-9._/-]{0,90}\\.(webp|png)"));
            if (!iconPath.startsWith(prefix) || iconPath.contains("..") || iconPath.contains("//")) {
                throw new IOException("目录图标路径无效");
            }
            JSONArray featureArray = item.getJSONArray("features");
            if (featureArray.length() > 32) throw new IOException("目录支持动作数量超限");
            List<String> features = new ArrayList<>();
            for (int j = 0; j < featureArray.length(); j++) {
                String feature = featureArray.getString(j);
                if (!FEATURE.matcher(feature).matches()) throw new IOException("目录支持动作无效");
                features.add(feature);
            }
            String status = text(item, "status", STATUS);
            String androidPackage = item.has("androidPackage") && !item.isNull("androidPackage")
                    ? text(item, "androidPackage", PACKAGE) : null;
            VehicleType vehicleType = VehicleType.CAR;
            if (item.has("vehicle_type") && !item.isNull("vehicle_type")) {
                Object rawType = item.get("vehicle_type");
                if (!(rawType instanceof String rawTypeStr) || rawTypeStr.trim().isEmpty()) {
                    throw new IOException("目录字段无效：vehicle_type");
                }
                VehicleType parsedType = VehicleType.parseStrictOrDefault(rawTypeStr);
                if (parsedType == null) {
                    throw new IOException("目录字段无效：vehicle_type");
                }
                vehicleType = parsedType;
            }
            boolean trial;
            if (item.has("trial") && !item.isNull("trial")) {
                Object rawTrial = item.get("trial");
                if (!(rawTrial instanceof Boolean b)) throw new IOException("目录字段无效：trial");
                trial = b;
            } else {
                trial = "试用".equals(status);
            }
            boolean foregroundLaunch;
            if (item.has("foregroundLaunch") && !item.isNull("foregroundLaunch")) {
                Object rawFg = item.get("foregroundLaunch");
                if (!(rawFg instanceof Boolean b)) throw new IOException("目录字段无效：foregroundLaunch");
                foregroundLaunch = b;
            } else {
                foregroundLaunch = features.contains(ForegroundLaunchPolicy.FEATURE_TAG);
            }
            entries.add(new Entry(id, name, version, minPhone, officialName, officialVersion,
                    packagePath, iconPath, List.copyOf(features), status, androidPackage,
                    vehicleType, trial, foregroundLaunch));
        }
        return List.copyOf(entries);
    }

    static URL resolve(URL base, String relative) throws IOException {
        if (!allowed(base)) throw new IOException("不安全的目录地址");
        try {
            URI resolved = base.toURI().resolve(relative);
            URL url = resolved.toURL();
            if (!sameOrigin(base, url)) throw new IOException("资源地址跨域");
            return url;
        } catch (URISyntaxException | IllegalArgumentException invalid) {
            throw new IOException("资源地址无效", invalid);
        }
    }

    static byte[] fetch(URL url, int maxBytes, URL allowedBase) throws IOException {
        return fetch(url, maxBytes, allowedBase, () -> false, false, null);
    }

    static byte[] fetch(URL url, int maxBytes, URL allowedBase, BooleanSupplier cancelled) throws IOException {
        return fetch(url, maxBytes, allowedBase, cancelled, false, null);
    }

    static byte[] fetch(URL url, int maxBytes, URL allowedBase, BooleanSupplier cancelled,
                        boolean forceNoCache, Consumer<Closeable> streamHook) throws IOException {
        if (!allowed(url) || !sameOrigin(allowedBase, url)) throw new IOException("不安全的资源地址");
        if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("请求已取消");
        AtomicBoolean aborted = new AtomicBoolean(false);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (streamHook != null) {
            // Never close HttpURLConnection's InputStream from a foreign cancellation thread:
            // Android's com.android.okhttp FixedLengthSource.close() re-enters Okio AsyncTimeout
            // while read() is in flight and throws IllegalStateException("Unbalanced enter/exit").
            // Disconnecting the underlying socket wakes read() so try-with-resources closes on the owner thread.
            streamHook.accept(() -> {
                aborted.set(true);
                disconnectQuietly(connection);
            });
        }
        try {
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "PocketCarControl");
            if (forceNoCache) {
                connection.setUseCaches(false);
                connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0");
                connection.setRequestProperty("Pragma", "no-cache");
            }
            int status = connection.getResponseCode();
            if (aborted.get() || (cancelled != null && cancelled.getAsBoolean())) {
                throw new InterruptedIOException("请求已取消");
            }
            if (status >= 300 && status < 400) throw new IOException("下载地址发生跳转");
            if (status != 200) throw new IOException("下载失败（HTTP " + status + "）");
            long contentLength = connection.getContentLengthLong();
            if (contentLength > maxBytes) throw new IOException("文件超过大小限制");
            try (InputStream input = connection.getInputStream()) {
                return readBounded(input, maxBytes, () -> aborted.get()
                        || (cancelled != null && cancelled.getAsBoolean()));
            }
        } catch (RuntimeException unexpected) {
            if (aborted.get() || (cancelled != null && cancelled.getAsBoolean())) {
                InterruptedIOException interrupted = new InterruptedIOException("请求已取消");
                interrupted.initCause(unexpected);
                throw interrupted;
            }
            throw unexpected;
        } finally {
            if (streamHook != null) {
                streamHook.accept(null);
            }
            disconnectQuietly(connection);
        }
    }

    static void disconnectQuietly(HttpURLConnection connection) {
        if (connection == null) return;
        try {
            connection.disconnect();
        } catch (RuntimeException ignored) {
        }
    }

    static byte[] readBounded(InputStream input, int maxBytes) throws IOException {
        return readBounded(input, maxBytes, () -> false);
    }

    static byte[] readBounded(InputStream input, int maxBytes, BooleanSupplier cancelled) throws IOException {
        if (input == null) throw new IOException("无法打开文件");
        var output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; ; ) {
            if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("请求已取消");
            count = input.read(buffer);
            if (count == -1) break;
            if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("请求已取消");
            if (output.size() + count > maxBytes) throw new IOException("文件超过大小限制");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    static boolean allowed(URL url) {
        if (url == null) return false;
        String protocol = url.getProtocol();
        String host = url.getHost();
        if ("https".equals(protocol) && "otrong.com".equalsIgnoreCase(host)
                && (url.getPort() == -1 || url.getPort() == 443)) return true;
        if (!BuildConfig.DEBUG || !"http".equals(protocol)) return false;
        return ("127.0.0.1".equals(host) || "localhost".equals(host) || "10.0.2.2".equals(host)) && url.getPort() > 0;
    }

    private static boolean sameOrigin(URL a, URL b) {
        if (a == null || b == null) return false;
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URL url) {
        return url.getPort() == -1 ? url.getDefaultPort() : url.getPort();
    }

    private static void strictKeys(JSONObject object, Set<String> allowed, String label) throws IOException {
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!allowed.contains(key)) throw new IOException(label + "包含未知字段：" + key);
        }
    }

    private static String text(JSONObject object, String key, Pattern pattern) throws IOException, JSONException {
        if (!object.has(key) || object.isNull(key)) throw new IOException("目录缺少字段：" + key);
        Object raw = object.get(key);
        if (!(raw instanceof String value) || !pattern.matcher(value).matches()) {
            throw new IOException("目录字段无效：" + key);
        }
        return value;
    }

    private static String text(JSONObject object, String key, String regex) throws IOException, JSONException {
        return text(object, key, Pattern.compile(regex));
    }

    static File cacheFile(Context context) {
        return new File(context.getFilesDir(), "brand-catalog.json");
    }

    static void writeCacheFile(File target, byte[] bytes) {
        if (target == null || bytes == null) return;
        try {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            AtomicFile file = new AtomicFile(target);
            java.io.FileOutputStream output = null;
            try {
                output = file.startWrite();
                output.write(bytes);
                file.finishWrite(output);
                return;
            } catch (IOException ignored) {
                if (output != null) file.failWrite(output);
            } catch (RuntimeException unitTestStub) {
                // Pure JVM unit tests without Robolectric stub AtomicFile; fall back to atomic move/write.
            }
            Files.write(target.toPath(), bytes);
        } catch (IOException ignored) {
        }
    }
}