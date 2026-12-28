package com.otrong.carcontrol.installer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads binding records and device display metadata from an explicitly selected Mi Fitness ZIP. */
final class WearableLog {
    private static final long MAX_EXPANDED_BYTES = 256L * 1024 * 1024;
    private static final int MAX_ENTRIES = 512;
    private static final int MAX_LINE_BYTES = 256 * 1024;
    private static final int MAX_DEPTH = 32;
    private static final int MAX_DEVICES = 64;
    private static final int MAX_META_LENGTH = 64;
    private static final String[] ADDRESS_FIELDS = {"mac", "macAddress", "deviceMac", "bluetoothAddress",
            "deviceAddress", "bluetoothMac", "bleMac", "bleMacAddress", "bleAddress",
            "btMac", "btMacAddress", "btAddress", "address"};
    private static final String[] NAME_FIELDS = {"productName", "deviceName", "bleName", "btName",
            "bluetoothName", "name", "displayName", "nickName", "nickname"};
    private static final String[] MODEL_FIELDS = {"model", "deviceModel", "productModel", "subModel", "sku"};
    private static final Pattern KEY_FIELD = Pattern.compile(
            "(?i)(?<![\\w])(?:\"(?:encryptKey|authKey)\"\\s*:\\s*\""
                    + "|'(?:encryptKey|authKey)'\\s*:\\s*'"
                    + "|(?:encryptKey|authKey)\\s*[=:]\\s*['\"]?)(?:0x)?([0-9a-f]{32})(?=$|['\"\\s,})\\]])");
    private static final Pattern ADDRESS = Pattern.compile("(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}");
    private static final Pattern COMPACT_ADDRESS = Pattern.compile("[0-9a-fA-F]{12}");
    private static final Pattern TEXT_DEVICE = Pattern.compile("(?<!\\w)(?:DeviceInfo|DeviceDetail)\\(");
    private static final Pattern TEXT_ADDRESS = Pattern.compile("(?i)(?<!\\w)(?:"
            + String.join("|", ADDRESS_FIELDS) + ")\\s*[=:]\\s*['\"]?((?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12})"
            + "(?=$|['\"\\s,})\\]])");
    private static final Pattern TEXT_NAME = Pattern.compile("(?i)(?<!\\w)(?:"
            + String.join("|", NAME_FIELDS) + ")\\s*[=:]\\s*(?:\"([^\"\\r\\n]{1,64})\"|'([^'\\r\\n]{1,64})'|([^,\\r\\n(){}]{1,64}))");
    private static final Pattern TEXT_MODEL = Pattern.compile("(?i)(?<!\\w)(?:"
            + String.join("|", MODEL_FIELDS) + ")\\s*[=:]\\s*(?:\"([^\"\\r\\n]{1,64})\"|'([^'\\r\\n]{1,64})'|([^,\\s\\r\\n(){}]{1,64}))");
    private static final Pattern KEY = Pattern.compile("(?:0[xX])?[0-9a-fA-F]{32}");

    record DeviceRecord(String address, String displayName, String model, WearableProfile profile) {
        String titleOrFallback(String fallback) {
            if (!displayName.isEmpty()) return displayName;
            if (!model.isEmpty()) return model;
            return fallback;
        }
    }

    private record DeviceMeta(String address, String name, String model) {
        static final DeviceMeta EMPTY = new DeviceMeta("", "", "");
    }

    private WearableLog() {}

    static Keys read(InputStream source) throws IOException, InterruptedException {
        Keys keys = new Keys();
        try (ZipInputStream zip = new ZipInputStream(source)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int entries = 0;
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES || entry.getSize() > MAX_EXPANDED_BYTES - total) {
                    throw tooLarge();
                }
                String name = entry.getName();
                int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
                String file = name.substring(slash + 1).toLowerCase(Locale.ROOT);
                boolean log = !entry.isDirectory() && (file.endsWith(".log") || file.matches(".+\\.log\\.\\d+"));
                LogLines lines = log ? new LogLines(keys, priority(file)) : null;
                int count;
                while ((count = zip.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    total += count;
                    if (total > MAX_EXPANDED_BYTES) throw tooLarge();
                    if (lines != null) lines.append(buffer, count);
                }
                if (lines != null) lines.finish();
            }
            if (entries == 0) throw new InstallFailure("请选择小米运动健康导出的日志 ZIP。");
            if (!keys.found()) {
                throw new InstallFailure("这份日志里未找到可用的 AuthKey。请先连接手环并同步，再重新导出日志；若多次导出仍无密钥，建议卸载并重新安装「小米运动健康」App 后重试。");
            }
            return keys;
        } catch (IOException | InterruptedException | RuntimeException failure) {
            keys.close();
            throw failure;
        }
    }

    private static InstallFailure tooLarge() {
        return new InstallFailure("日志内容过多。请重新导出当前手环的日志后重试。");
    }

    private static int priority(String filename) {
        return switch (filename) {
            case "xiaomifit.main.log" -> 3;
            case "xiaomifit.device.log" -> 2;
            case "transfer.device.log" -> 1;
            default -> 0;
        };
    }

    static String address(String value) {
        if (value == null) return "";
        String address = value.trim().replace('-', ':');
        if (COMPACT_ADDRESS.matcher(address).matches()) {
            address = address.replaceAll("([0-9a-fA-F]{2})(?=.)", "$1:");
        }
        if (!ADDRESS.matcher(address).matches() || address.equals("00:00:00:00:00:00")
                || address.equals("02:00:00:00:00:00")) return "";
        return address.toUpperCase(Locale.ROOT);
    }

    static String sanitizeMeta(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\u0000-\\u001f\\u007f]+", " ")
                .replaceAll("[\\s\\p{Zs}]+", " ")
                .trim();
        if (cleaned.isEmpty() || cleaned.length() > MAX_META_LENGTH) return "";
        if ("null".equalsIgnoreCase(cleaned) || "undefined".equalsIgnoreCase(cleaned)) return "";
        if (KEY.matcher(cleaned).matches() || !address(cleaned).isEmpty()) return "";
        return cleaned;
    }

    private static String chooseBetterName(String current, String candidate) {
        if (candidate.isEmpty()) return current;
        if (current.isEmpty()) return candidate;
        boolean currentRecognized = WearableProfile.fromLogMetadata(current, "") != null;
        boolean candidateRecognized = WearableProfile.fromLogMetadata(candidate, "") != null;
        if (candidateRecognized && !currentRecognized) return candidate;
        if (currentRecognized && !candidateRecognized) return current;
        boolean currentLikely = WearableProfile.isLikelyXiaomiWearable(current);
        boolean candidateLikely = WearableProfile.isLikelyXiaomiWearable(candidate);
        if (candidateLikely && !currentLikely) return candidate;
        if (currentLikely && !candidateLikely) return current;
        return candidate;
    }

    private static String chooseBetterModel(String current, String candidate) {
        if (candidate.isEmpty()) return current;
        if (current.isEmpty()) return candidate;
        boolean currentRecognized = WearableProfile.fromLogMetadata("", current) != null;
        boolean candidateRecognized = WearableProfile.fromLogMetadata("", candidate) != null;
        if (candidateRecognized && !currentRecognized) return candidate;
        if (currentRecognized && !candidateRecognized) return current;
        boolean currentUnsupported = WearableProfile.isUnsupportedXiaomiRtos("", current);
        boolean candidateUnsupported = WearableProfile.isUnsupportedXiaomiRtos("", candidate);
        if (candidateUnsupported && !currentUnsupported) return candidate;
        if (currentUnsupported && !candidateUnsupported) return current;
        return candidate;
    }

    private static String bestJsonName(JSONObject object) {
        String best = "";
        for (String field : NAME_FIELDS) {
            if (!object.isNull(field)) {
                String candidate = sanitizeMeta(object.optString(field, ""));
                best = chooseBetterName(best, candidate);
                if (WearableProfile.fromLogMetadata(best, "") != null) return best;
            }
        }
        return best;
    }

    private static String bestJsonModel(JSONObject object) {
        String best = "";
        for (String field : MODEL_FIELDS) {
            if (!object.isNull(field)) {
                String candidate = sanitizeMeta(object.optString(field, ""));
                best = chooseBetterModel(best, candidate);
                if (WearableProfile.fromLogMetadata("", best) != null) return best;
            }
        }
        return best;
    }

    private static String firstGroup(Matcher matcher) {
        for (int i = 1; i <= matcher.groupCount(); i++) {
            String value = matcher.group(i);
            if (value != null) return value;
        }
        return null;
    }

    private static String bestTextName(String record) {
        String best = "";
        Matcher matcher = TEXT_NAME.matcher(record);
        while (matcher.find()) {
            String candidate = sanitizeMeta(firstGroup(matcher));
            best = chooseBetterName(best, candidate);
            if (WearableProfile.fromLogMetadata(best, "") != null) return best;
        }
        return best;
    }

    private static String bestTextModel(String record) {
        String best = "";
        Matcher matcher = TEXT_MODEL.matcher(record);
        while (matcher.find()) {
            String candidate = sanitizeMeta(firstGroup(matcher));
            best = chooseBetterModel(best, candidate);
            if (WearableProfile.fromLogMetadata("", best) != null) return best;
        }
        return best;
    }

    private static final class LogLines {
        private final Keys keys;
        private final int priority;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private boolean tooLong;

        LogLines(Keys keys, int priority) {
            this.keys = keys;
            this.priority = priority;
        }

        void append(byte[] buffer, int count) throws InstallFailure {
            int from = 0;
            for (int i = 0; i < count; i++) {
                if (buffer[i] == '\n') {
                    appendChunk(buffer, from, i);
                    finish();
                    from = i + 1;
                }
            }
            appendChunk(buffer, from, count);
        }

        private void appendChunk(byte[] buffer, int from, int to) {
            if (tooLong) return;
            if (line.size() + to - from > MAX_LINE_BYTES) {
                tooLong = true;
                line.reset();
            } else {
                line.write(buffer, from, to - from);
            }
        }

        void finish() throws InstallFailure {
            if (!tooLong && line.size() != 0) {
                scanLine(new String(line.toByteArray(), StandardCharsets.UTF_8), keys, priority);
            }
            line.reset();
            tooLong = false;
        }
    }

    private static void scanLine(String line, Keys keys, int priority) throws InstallFailure {
        if (!line.contains("encryptKey") && !line.contains("authKey")) return;

        // Mi Fitness prefixes serialized device objects with a log tag. Scope
        // the key to its device object, including the nested detail field.
        boolean parsed = false;
        int start = line.indexOf('{');
        while (start >= 0) {
            int end = objectEnd(line, start);
            if (end < 0) break;
            try {
                JSONObject object = new JSONObject(line.substring(start, end));
                parsed |= readObject(object, DeviceMeta.EMPTY, 0, keys, priority);
            } catch (JSONException invalidObject) {
                // The log prefix can itself contain brace-delimited text.
            }
            start = line.indexOf('{', end);
        }
        if (readTextBindings(line, keys, priority) || parsed) return;
        if (readFlatLineBinding(line, keys, priority)) return;

        // Some log versions emit bare encryptKey/authKey fields without an address.
        // Retain all distinct candidates so the handshake can cryptographically match
        // the connected wearable's challenge HMAC automatically.
        Matcher fields = KEY_FIELD.matcher(line);
        while (fields.find()) {
            keys.add("", fields.group(1), "", "", priority);
        }
    }

    private static boolean readFlatLineBinding(String line, Keys keys, int priority) throws InstallFailure {
        Matcher addresses = TEXT_ADDRESS.matcher(line);
        String uniqueMac = "";
        while (addresses.find()) {
            String candidate = address(addresses.group(1));
            if (candidate.isEmpty()) continue;
            if (!uniqueMac.isEmpty() && !uniqueMac.equals(candidate)) return false;
            uniqueMac = candidate;
        }
        if (uniqueMac.isEmpty()) return false;

        Matcher fields = KEY_FIELD.matcher(line);
        String uniqueKey = "";
        while (fields.find()) {
            String candidate = fields.group(1);
            if (candidate == null || candidate.matches("(?i)0{32}")) continue;
            if (!uniqueKey.isEmpty() && !uniqueKey.equalsIgnoreCase(candidate)) return false;
            uniqueKey = candidate;
        }
        if (uniqueKey.isEmpty()) return false;
        return keys.add(uniqueMac, uniqueKey, bestTextName(line), bestTextModel(line), priority);
    }

    private static boolean readTextBindings(String line, Keys keys, int priority) throws InstallFailure {
        boolean parsed = false;
        Matcher devices = TEXT_DEVICE.matcher(line);
        int start = 0;
        while (devices.find(start)) {
            int end = objectEnd(line, devices.end() - 1);
            if (end < 0) break;
            String record = line.substring(devices.end(), end);
            start = end;
            Matcher addresses = TEXT_ADDRESS.matcher(record);
            if (!addresses.find()) continue;
            String mac = address(addresses.group(1));
            if (mac.isEmpty() || addresses.find()) continue;
            Matcher fields = KEY_FIELD.matcher(record);
            if (!fields.find()) continue;
            String key = fields.group(1);
            if (!fields.find()) {
                String name = bestTextName(record);
                String model = bestTextModel(record);
                parsed |= keys.add(mac, key, name, model, priority);
            }
        }
        return parsed;
    }

    private static int objectEnd(String line, int start) {
        int depth = 0;
        boolean quoted = false;
        for (int i = start; i < line.length(); i++) {
            char value = line.charAt(i);
            if (quoted) {
                if (value == '\\') i++;
                else if (value == '"') quoted = false;
            } else if (value == '"') quoted = true;
            else if (value == '{' || value == '[' || value == '(') {
                if (++depth > MAX_DEPTH) return -1;
            } else if (value == '}' || value == ']' || value == ')') {
                if (--depth == 0) return i + 1;
            }
        }
        return -1;
    }

    private static boolean isSameDeviceField(String field) {
        return "detail".equals(field) || "device".equals(field)
                || "deviceInfo".equals(field) || "deviceDetail".equals(field);
    }

    private static boolean readObject(JSONObject object, DeviceMeta parent, int depth, Keys keys, int priority)
            throws InstallFailure {
        if (depth >= MAX_DEPTH) return false;
        String device = "";
        boolean conflictingAddress = false;
        for (String field : ADDRESS_FIELDS) {
            String candidate = address(object.optString(field, ""));
            if (!candidate.isEmpty()) {
                if (!device.isEmpty() && !device.equals(candidate)) {
                    conflictingAddress = true;
                    break;
                }
                device = candidate;
            }
        }
        boolean inheritParent = !conflictingAddress
                && (device.isEmpty() || parent.address().isEmpty() || parent.address().equals(device));
        if (conflictingAddress) device = "";
        else if (device.isEmpty()) device = parent.address();

        String mergedName = chooseBetterName(inheritParent ? parent.name() : "", bestJsonName(object));
        String mergedModel = chooseBetterModel(inheritParent ? parent.model() : "", bestJsonModel(object));
        if (!device.isEmpty() && (!mergedName.isEmpty() || !mergedModel.isEmpty())) {
            keys.updateMetadata(device, mergedName, mergedModel, priority);
        }

        String key = object.optString("encryptKey", "");
        if (!KEY.matcher(key).matches()) key = object.optString("authKey", "");
        boolean found = keys.add(device, key, mergedName, mergedModel, priority);

        DeviceMeta currentMeta = new DeviceMeta(device, mergedName, mergedModel);
        Iterator<String> names = object.keys();
        while (names.hasNext()) {
            String name = names.next();
            Object child = object.opt(name);
            boolean sameDevice = isSameDeviceField(name);
            if (child instanceof JSONObject nested) {
                found |= readObject(nested, sameDevice ? currentMeta : DeviceMeta.EMPTY, depth + 1, keys, priority);
            } else if (child instanceof JSONArray array) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item != null) found |= readObject(item, DeviceMeta.EMPTY, depth + 1, keys, priority);
                }
            } else if (sameDevice && child instanceof String text && text.startsWith("{")
                    && objectEnd(text, 0) == text.length()) {
                try {
                    found |= readObject(new JSONObject(text), currentMeta, depth + 1, keys, priority);
                } catch (JSONException invalidDetail) {
                    // Other fields in this record may still be usable.
                }
            }
        }
        return found;
    }

    static final class Keys implements AutoCloseable {
        private record PendingMeta(String name, String model, int priority) {}

        private static final class DeviceEntry {
            byte[] value;
            int keyPriority;
            String displayName;
            String model;
            int metaPriority;

            DeviceEntry(byte[] value, int keyPriority, String displayName, String model, int metaPriority) {
                this.value = value;
                this.keyPriority = keyPriority;
                this.displayName = displayName;
                this.model = model;
                this.metaPriority = metaPriority;
            }

            void mergeMetadata(String candidateName, String candidateModel, int priority) {
                if (!candidateName.isEmpty()) {
                    if (displayName.isEmpty() || priority >= metaPriority
                            || (WearableProfile.fromLogMetadata(displayName, "") == null
                            && WearableProfile.fromLogMetadata(candidateName, "") != null)) {
                        displayName = chooseBetterName(displayName, candidateName);
                    }
                }
                if (!candidateModel.isEmpty()) {
                    if (model.isEmpty() || priority >= metaPriority
                            || (WearableProfile.fromLogMetadata("", model) == null
                            && WearableProfile.fromLogMetadata("", candidateModel) != null)) {
                        model = chooseBetterModel(model, candidateModel);
                    }
                }
                if (!candidateName.isEmpty() || !candidateModel.isEmpty()) {
                    metaPriority = Math.max(metaPriority, priority);
                }
            }

            DeviceRecord toRecord(String address) {
                return new DeviceRecord(address, displayName, model,
                        WearableProfile.fromLogMetadata(displayName, model));
            }
        }

        private static final class UnboundKey {
            final byte[] value;
            int priority;
            long order;

            UnboundKey(byte[] value, int priority, long order) {
                this.value = value;
                this.priority = priority;
                this.order = order;
            }
        }

        private final Map<String, DeviceEntry> devices = new HashMap<>();
        private final Map<String, PendingMeta> pendingMeta = new HashMap<>();
        private final List<UnboundKey> unboundKeys = new ArrayList<>();
        private long unboundSequence;

        private void updateMetadata(String address, String name, String model, int priority) {
            if (address.isEmpty() || (name.isEmpty() && model.isEmpty())) return;
            DeviceEntry existing = devices.get(address);
            if (existing != null) {
                existing.mergeMetadata(name, model, priority);
                return;
            }
            PendingMeta prev = pendingMeta.get(address);
            if (prev == null && pendingMeta.size() >= MAX_DEVICES * 2) return;
            String nextName = prev == null ? name : chooseBetterName(prev.name(), name);
            String nextModel = prev == null ? model : chooseBetterModel(prev.model(), model);
            int nextPriority = prev == null ? priority : Math.max(prev.priority(), priority);
            pendingMeta.put(address, new PendingMeta(nextName, nextModel, nextPriority));
        }

        private boolean add(String address, String text, String name, String model, int priority)
                throws InstallFailure {
            if (!KEY.matcher(text).matches() || text.matches("(?:0[xX])?0{32}")) return false;
            byte[] value = BandProtocol.parseKey(text);
            if (address.isEmpty()) {
                for (UnboundKey existing : unboundKeys) {
                    if (Arrays.equals(existing.value, value)) {
                        Arrays.fill(value, (byte) 0);
                        existing.priority = Math.max(existing.priority, priority);
                        existing.order = ++unboundSequence;
                        return true;
                    }
                }
                if (unboundKeys.size() >= MAX_DEVICES) {
                    int evictIndex = 0;
                    for (int i = 1; i < unboundKeys.size(); i++) {
                        UnboundKey cur = unboundKeys.get(i);
                        UnboundKey min = unboundKeys.get(evictIndex);
                        if (cur.priority < min.priority
                                || (cur.priority == min.priority && cur.order < min.order)) {
                            evictIndex = i;
                        }
                    }
                    UnboundKey min = unboundKeys.get(evictIndex);
                    if (priority < min.priority) {
                        Arrays.fill(value, (byte) 0);
                        return true;
                    }
                    Arrays.fill(min.value, (byte) 0);
                    unboundKeys.remove(evictIndex);
                }
                unboundKeys.add(new UnboundKey(value, priority, ++unboundSequence));
                return true;
            }
            DeviceEntry previous = devices.get(address);
            if (previous == null && devices.size() >= MAX_DEVICES) {
                Arrays.fill(value, (byte) 0);
                throw tooLarge();
            }
            PendingMeta pending = pendingMeta.remove(address);
            if (previous == null) {
                DeviceEntry created = new DeviceEntry(value, priority, name, model,
                        (!name.isEmpty() || !model.isEmpty()) ? priority : -1);
                if (pending != null) {
                    created.mergeMetadata(pending.name(), pending.model(), pending.priority());
                }
                devices.put(address, created);
            } else {
                if (previous.keyPriority <= priority) {
                    Arrays.fill(previous.value, (byte) 0);
                    previous.value = value;
                    previous.keyPriority = priority;
                } else {
                    Arrays.fill(value, (byte) 0);
                }
                previous.mergeMetadata(name, model, priority);
                if (pending != null) {
                    previous.mergeMetadata(pending.name(), pending.model(), pending.priority());
                }
            }
            return true;
        }

        private boolean found() {
            return !devices.isEmpty() || !unboundKeys.isEmpty();
        }

        int deviceCount() {
            return devices.size();
        }

        int unboundCount() {
            return unboundKeys.size();
        }

        boolean hasMultipleUnboundKeys() {
            return unboundKeys.size() > 1;
        }

        boolean hasAddress(String selectedAddress) {
            return devices.containsKey(address(selectedAddress));
        }

        boolean matches(String selectedAddress) {
            String normalized = address(selectedAddress);
            if (normalized.isEmpty()) return false;
            return devices.containsKey(normalized) || !unboundKeys.isEmpty();
        }

        byte[] copyFor(String selectedAddress) {
            List<byte[]> candidates = copyCandidatesFor(selectedAddress);
            if (candidates.isEmpty()) return null;
            for (int i = 1; i < candidates.size(); i++) {
                Arrays.fill(candidates.get(i), (byte) 0);
            }
            return candidates.get(0);
        }

        List<byte[]> copyCandidatesFor(String selectedAddress) {
            String normalized = address(selectedAddress);
            if (normalized.isEmpty()) return List.of();
            List<byte[]> result = new ArrayList<>();
            DeviceEntry exact = devices.get(normalized);
            if (exact != null) {
                result.add(exact.value.clone());
            }
            if (!unboundKeys.isEmpty()) {
                List<UnboundKey> ordered = new ArrayList<>(unboundKeys);
                ordered.sort((a, b) -> {
                    int prio = Integer.compare(b.priority, a.priority);
                    return prio != 0 ? prio : Long.compare(b.order, a.order);
                });
                for (UnboundKey item : ordered) {
                    boolean duplicate = false;
                    for (byte[] existing : result) {
                        if (Arrays.equals(existing, item.value)) {
                            duplicate = true;
                            break;
                        }
                    }
                    if (!duplicate) {
                        result.add(item.value.clone());
                    }
                }
            }
            return result;
        }

        DeviceRecord device(String selectedAddress) {
            String normalized = address(selectedAddress);
            if (normalized.isEmpty()) return null;
            DeviceEntry entry = devices.get(normalized);
            return entry == null ? null : entry.toRecord(normalized);
        }

        List<DeviceRecord> devices() {
            if (devices.isEmpty()) return List.of();
            List<Map.Entry<String, DeviceEntry>> entries = new ArrayList<>(devices.entrySet());
            entries.removeIf(item -> WearableProfile.isVehicleBluetooth(item.getValue().displayName, 0));
            entries.sort(Comparator
                    .<Map.Entry<String, DeviceEntry>>comparingInt(item ->
                            WearableProfile.fromLogMetadata(item.getValue().displayName, item.getValue().model) != null ? 0 : 1)
                    .thenComparing((a, b) -> Integer.compare(b.getValue().keyPriority, a.getValue().keyPriority))
                    .thenComparingInt(item -> item.getValue().displayName.isEmpty() ? 1 : 0)
                    .thenComparing(Map.Entry::getKey));
            List<DeviceRecord> records = new ArrayList<>(entries.size());
            for (Map.Entry<String, DeviceEntry> item : entries) {
                records.add(item.getValue().toRecord(item.getKey()));
            }
            return Collections.unmodifiableList(records);
        }

        @Override
        public void close() {
            devices.values().forEach(entry -> Arrays.fill(entry.value, (byte) 0));
            devices.clear();
            pendingMeta.clear();
            unboundKeys.forEach(item -> Arrays.fill(item.value, (byte) 0));
            unboundKeys.clear();
        }
    }
}
