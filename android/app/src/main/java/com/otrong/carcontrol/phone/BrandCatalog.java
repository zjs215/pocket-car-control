package com.otrong.carcontrol.phone;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Remote catalog is discovery data only; signed rule payload remains the source of truth. */
final class BrandCatalog {
    static final int MAX_BYTES = 256 * 1024;
    static final int MAX_BRANDS = 128;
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

    record Snapshot(List<Entry> entries, boolean online, String notice) {}

    private BrandCatalog() {}

    static Snapshot load(Context context, URL catalogUrl) {
        try {
            byte[] bytes = fetch(catalogUrl, MAX_BYTES, catalogUrl);
            List<Entry> entries = parse(bytes);
            writeCache(context, bytes);
            return new Snapshot(entries, true, "");
        } catch (IOException | JSONException failure) {
            String reason = failure.getMessage() == null ? "网络不可用" : failure.getMessage();
            try {
                File cache = cacheFile(context);
                if (cache.isFile() && cache.length() > 0 && cache.length() <= MAX_BYTES) {
                    byte[] bytes = Files.readAllBytes(cache.toPath());
                    return new Snapshot(parse(bytes), false, "离线，显示上次目录（" + reason + "）");
                }
            } catch (IOException | JSONException ignored) {
                // An invalid cache is ignored; fall through to the network error.
            }
            return new Snapshot(List.of(), false, "无法获取品牌目录：" + reason);
        }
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
        return fetch(url, maxBytes, allowedBase, () -> false);
    }

    static byte[] fetch(URL url, int maxBytes, URL allowedBase, BooleanSupplier cancelled) throws IOException {
        if (!allowed(url) || !sameOrigin(allowedBase, url)) throw new IOException("不安全的资源地址");
        if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("请求已取消");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "PocketCarControl");
            int status = connection.getResponseCode();
            if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedIOException("请求已取消");
            if (status >= 300 && status < 400) throw new IOException("下载地址发生跳转");
            if (status != 200) throw new IOException("下载失败（HTTP " + status + "）");
            long contentLength = connection.getContentLengthLong();
            if (contentLength > maxBytes) throw new IOException("文件超过大小限制");
            try (InputStream input = connection.getInputStream()) {
                return readBounded(input, maxBytes, cancelled);
            }
        } finally {
            connection.disconnect();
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

    private static File cacheFile(Context context) {
        return new File(context.getFilesDir(), "brand-catalog.json");
    }

    private static void writeCache(Context context, byte[] bytes) {
        AtomicFile file = new AtomicFile(cacheFile(context));
        java.io.FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(bytes);
            file.finishWrite(output);
        } catch (IOException ignored) {
            if (output != null) file.failWrite(output);
        }
    }
}