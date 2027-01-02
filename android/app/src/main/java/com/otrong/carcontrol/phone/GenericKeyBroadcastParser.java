package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.os.ParcelUuid;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parses raw BLE Advertising Data (AD Type 0x08/0x09 UTF-8 with GB18030 fallback,
 * Service UUIDs, and Manufacturer Specific Data), maintains a sticky per-MAC name cache
 * across primary/scan-response frames, and builds screen-off hardware {@link ScanFilter}s.
 */
final class GenericKeyBroadcastParser {
    private static final int AD_SHORTENED_LOCAL_NAME = 0x08;
    private static final int AD_COMPLETE_LOCAL_NAME = 0x09;
    private static final int AD_UUID16_INCOMPLETE = 0x02;
    private static final int AD_UUID16_COMPLETE = 0x03;
    private static final int AD_UUID32_INCOMPLETE = 0x04;
    private static final int AD_UUID32_COMPLETE = 0x05;
    private static final int AD_UUID128_INCOMPLETE = 0x06;
    private static final int AD_UUID128_COMPLETE = 0x07;
    private static final int AD_SERVICE_DATA_UUID16 = 0x16;
    private static final int AD_SERVICE_DATA_UUID32 = 0x20;
    private static final int AD_SERVICE_DATA_UUID128 = 0x21;
    private static final int AD_MANUFACTURER_SPECIFIC = 0xFF;

    private static final Charset GB18030 = resolveGb18030();

    record ParsedAd(String name, String firstServiceUuid, int firstManufacturerId) {
        static final ParsedAd EMPTY = new ParsedAd("", "", GenericKeyProfile.NO_MANUFACTURER_ID);
    }

    private GenericKeyBroadcastParser() {}

    private static Charset resolveGb18030() {
        try {
            return Charset.forName("GB18030");
        } catch (RuntimeException unsupported) {
            try {
                return Charset.forName("GBK");
            } catch (RuntimeException fallback) {
                return StandardCharsets.UTF_8;
            }
        }
    }

    static ParsedAd parseRecordBytes(byte[] raw) {
        if (raw == null || raw.length < 2) return ParsedAd.EMPTY;
        String completeName = "";
        String shortenedName = "";
        String firstUuid = "";
        int firstManufacturerId = GenericKeyProfile.NO_MANUFACTURER_ID;

        int index = 0;
        while (index < raw.length) {
            int length = raw[index] & 0xFF;
            if (length == 0) break;
            int next = index + 1 + length;
            if (next > raw.length) break;
            int type = raw[index + 1] & 0xFF;
            int payloadStart = index + 2;
            int payloadLen = length - 1;
            if (payloadLen > 0) {
                switch (type) {
                    case AD_COMPLETE_LOCAL_NAME -> {
                        String decoded = decodeAdName(raw, payloadStart, payloadLen);
                        if (!decoded.isEmpty()) completeName = decoded;
                    }
                    case AD_SHORTENED_LOCAL_NAME -> {
                        if (shortenedName.isEmpty()) {
                            shortenedName = decodeAdName(raw, payloadStart, payloadLen);
                        }
                    }
                    case AD_UUID16_INCOMPLETE, AD_UUID16_COMPLETE -> {
                        if (firstUuid.isEmpty() && payloadLen >= 2) {
                            firstUuid = formatUuid16(readUint16Le(raw, payloadStart));
                        }
                    }
                    case AD_SERVICE_DATA_UUID16 -> {
                        if (firstUuid.isEmpty() && payloadLen >= 2) {
                            firstUuid = formatUuid16(readUint16Le(raw, payloadStart));
                        }
                    }
                    case AD_UUID32_INCOMPLETE, AD_UUID32_COMPLETE, AD_SERVICE_DATA_UUID32 -> {
                        if (firstUuid.isEmpty() && payloadLen >= 4) {
                            firstUuid = formatUuid32(readUint32Le(raw, payloadStart));
                        }
                    }
                    case AD_UUID128_INCOMPLETE, AD_UUID128_COMPLETE, AD_SERVICE_DATA_UUID128 -> {
                        if (firstUuid.isEmpty() && payloadLen >= 16) {
                            firstUuid = formatUuid128Le(raw, payloadStart);
                        }
                    }
                    case AD_MANUFACTURER_SPECIFIC -> {
                        if (firstManufacturerId < 0 && payloadLen >= 2) {
                            firstManufacturerId = readUint16Le(raw, payloadStart);
                        }
                    }
                    default -> { }
                }
            }
            index = next;
        }
        String resolvedName = !completeName.isEmpty() ? completeName : shortenedName;
        return new ParsedAd(resolvedName, firstUuid, firstManufacturerId);
    }

    static String decodeAdName(byte[] raw, int offset, int length) {
        if (raw == null || offset < 0 || length <= 0 || offset + length > raw.length) return "";
        int trimmedLen = length;
        while (trimmedLen > 0 && raw[offset + trimmedLen - 1] == 0) {
            trimmedLen--;
        }
        if (trimmedLen <= 0) return "";
        ByteBuffer slice = ByteBuffer.wrap(raw, offset, trimmedLen);
        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(slice)
                    .toString();
        } catch (CharacterCodingException malformedUtf8) {
            decoded = new String(raw, offset, trimmedLen, GB18030);
        }
        return cleanDecodedName(decoded);
    }

    static String cleanDecodedName(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        boolean hasMeaningfulChar = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isISOControl(ch) || ch == '\uFFFD') continue;
            out.append(ch);
            if (ch != '?' && !Character.isWhitespace(ch)) {
                hasMeaningfulChar = true;
            }
        }
        if (!hasMeaningfulChar) return "";
        return out.toString().trim();
    }

    private static int readUint16Le(byte[] raw, int offset) {
        return (raw[offset] & 0xFF) | ((raw[offset + 1] & 0xFF) << 8);
    }

    private static long readUint32Le(byte[] raw, int offset) {
        return (raw[offset] & 0xFFL)
                | ((raw[offset + 1] & 0xFFL) << 8)
                | ((raw[offset + 2] & 0xFFL) << 16)
                | ((raw[offset + 3] & 0xFFL) << 24);
    }

    private static String formatUuid16(int uuid16) {
        return String.format(Locale.ROOT, "0000%04x-0000-1000-8000-00805f9b34fb", uuid16 & 0xFFFF);
    }

    private static String formatUuid32(long uuid32) {
        return String.format(Locale.ROOT, "%08x-0000-1000-8000-00805f9b34fb", uuid32 & 0xFFFFFFFFL);
    }

    private static String formatUuid128Le(byte[] raw, int offset) {
        StringBuilder hex = new StringBuilder(36);
        for (int i = 15; i >= 0; i--) {
            hex.append(String.format(Locale.ROOT, "%02x", raw[offset + i] & 0xFF));
            if (i == 12 || i == 10 || i == 8 || i == 6) hex.append('-');
        }
        return hex.toString();
    }

    private static long safeElapsedRealtime() {
        try {
            return android.os.SystemClock.elapsedRealtime();
        } catch (Throwable unitTestEnv) {
            return 0L;
        }
    }

    static boolean shouldAllowWizardSystemNameLookup(
            boolean connectedGatt, boolean bonded, int rssiDbm, int minRssiDbm) {
        return connectedGatt || bonded || rssiDbm >= minRssiDbm;
    }

    static ParsedAd parseScanResult(ScanResult result, StickyNameCache cache) {
        return parseScanResult(result, cache, true);
    }

    @SuppressLint("MissingPermission")
    static ParsedAd parseScanResult(
            ScanResult result, StickyNameCache cache, boolean allowSystemDeviceNameFallback) {
        if (result == null) return ParsedAd.EMPTY;
        ScanRecord record = result.getScanRecord();
        byte[] raw = record == null ? null : record.getBytes();
        ParsedAd parsed = parseRecordBytes(raw);
        String recordName = record == null ? null : record.getDeviceName();
        String systemName = null;
        String address = "";
        BluetoothDevice device = result.getDevice();
        long nowElapsed = safeElapsedRealtime();
        if (device != null) {
            try {
                address = GenericKeyProfile.normalizeMac(device.getAddress());
                if (allowSystemDeviceNameFallback) {
                    boolean needSystemName = cache != null
                            ? cache.shouldQuerySystemName(address, parsed.name(), recordName, nowElapsed)
                            : firstNonEmptyName(parsed.name(), recordName).isEmpty();
                    if (needSystemName) {
                        systemName = device.getName();
                        if (cache != null) {
                            cache.recordSystemNameLookup(address, systemName, nowElapsed);
                        }
                    }
                }
            } catch (SecurityException ignored) {
                // Permission revocation handled by scan health policy.
            }
        }
        String firstUuid = parsed.firstServiceUuid();
        if (firstUuid.isEmpty() && record != null && record.getServiceUuids() != null && !record.getServiceUuids().isEmpty()) {
            ParcelUuid parcelUuid = record.getServiceUuids().get(0);
            if (parcelUuid != null && parcelUuid.getUuid() != null) {
                firstUuid = parcelUuid.getUuid().toString().toLowerCase(Locale.ROOT);
            }
        }
        int mfgId = parsed.firstManufacturerId();
        if (mfgId < 0 && record != null && record.getManufacturerSpecificData() != null
                && record.getManufacturerSpecificData().size() > 0) {
            int candidate = record.getManufacturerSpecificData().keyAt(0);
            if (candidate >= 0 && candidate <= 0xFFFF) mfgId = candidate;
        }
        String finalName = cache != null
                ? cache.resolve(address, parsed.name(), recordName, systemName)
                : firstNonEmptyName(parsed.name(), recordName, systemName);
        return new ParsedAd(finalName, firstUuid, mfgId);
    }

    static String firstNonEmptyName(String... candidates) {
        if (candidates == null) return "";
        for (String candidate : candidates) {
            String cleaned = cleanDecodedName(candidate);
            if (!cleaned.isEmpty()) return cleaned;
        }
        return "";
    }

    enum FilterKind {
        DEVICE_ADDRESS,
        DEVICE_NAME,
        SERVICE_UUID,
        MANUFACTURER_ID,
        FOREGROUND_WIDE
    }

    record FilterSpec(FilterKind kind, String value, int manufacturerId) {}

    static List<FilterSpec> buildFilterSpecs(GenericKeyProfile profile, boolean allowForegroundWideScan) {
        return buildFilterSpecs(profile, allowForegroundWideScan, List.of());
    }

    static List<FilterSpec> buildFilterSpecs(GenericKeyProfile profile,
                                             boolean allowForegroundWideScan,
                                             List<String> fallbackBondedAddresses) {
        if (profile == null || !profile.isValid()) return List.of();
        List<FilterSpec> specs = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();

        for (String addr : profile.knownKeyAddresses()) {
            if (!profile.isCarAudioAddress(addr) && seenKeys.add("addr:" + addr)) {
                specs.add(new FilterSpec(FilterKind.DEVICE_ADDRESS, addr, GenericKeyProfile.NO_MANUFACTURER_ID));
            }
        }
        if (profile.matchMode() == GenericKeyProfile.MatchMode.EXACT_NAME && !profile.keyName().isEmpty()) {
            if (GalaxyKeyPeer.isGenericGeelyAutoName(profile.keyName())) {
                if (seenKeys.add("name:GeelyAuto")) {
                    specs.add(new FilterSpec(FilterKind.DEVICE_NAME, "GeelyAuto", GenericKeyProfile.NO_MANUFACTURER_ID));
                }
                if (seenKeys.add("name:Geely_Auto")) {
                    specs.add(new FilterSpec(FilterKind.DEVICE_NAME, "Geely_Auto", GenericKeyProfile.NO_MANUFACTURER_ID));
                }
            } else if (seenKeys.add("name:" + profile.keyName())) {
                specs.add(new FilterSpec(FilterKind.DEVICE_NAME, profile.keyName(), GenericKeyProfile.NO_MANUFACTURER_ID));
            }
        }
        if (!profile.serviceUuid().isEmpty()) {
            if (seenKeys.add("uuid:" + profile.serviceUuid())) {
                specs.add(new FilterSpec(FilterKind.SERVICE_UUID, profile.serviceUuid(), GenericKeyProfile.NO_MANUFACTURER_ID));
            }
        }
        if (profile.manufacturerId() >= 0) {
            if (seenKeys.add("mfg:" + profile.manufacturerId())) {
                specs.add(new FilterSpec(FilterKind.MANUFACTURER_ID, "", profile.manufacturerId()));
            }
        }
        if (specs.isEmpty() && fallbackBondedAddresses != null && !fallbackBondedAddresses.isEmpty()) {
            String uniqueFallback = GenericKeyProbePolicy.selectUniqueBondedFallbackAddress(
                    profile, fallbackBondedAddresses);
            if (!uniqueFallback.isEmpty() && seenKeys.add("addr:" + uniqueFallback)) {
                specs.add(new FilterSpec(FilterKind.DEVICE_ADDRESS, uniqueFallback, GenericKeyProfile.NO_MANUFACTURER_ID));
            }
        }
        if (specs.isEmpty() && allowForegroundWideScan) {
            specs.add(new FilterSpec(FilterKind.FOREGROUND_WIDE, "", GenericKeyProfile.NO_MANUFACTURER_ID));
        }
        return List.copyOf(specs);
    }

    /**
     * Builds hardware {@link ScanFilter}s for Android screen-off BLE delivery.
     * Never returns {@code null}. Returns an empty list when no hardware filter exists
     * and {@code allowForegroundWideScan} is false so screen-off unfiltered scans are never started.
     */
    static List<ScanFilter> buildScanFilters(GenericKeyProfile profile, boolean allowForegroundWideScan) {
        return buildScanFilters(profile, allowForegroundWideScan, List.of());
    }

    static List<ScanFilter> buildScanFilters(GenericKeyProfile profile,
                                             boolean allowForegroundWideScan,
                                             List<String> fallbackBondedAddresses) {
        List<FilterSpec> specs = buildFilterSpecs(profile, allowForegroundWideScan, fallbackBondedAddresses);
        if (specs.isEmpty()) return List.of();
        List<ScanFilter> filters = new ArrayList<>(specs.size());
        for (FilterSpec spec : specs) {
            switch (spec.kind()) {
                case DEVICE_ADDRESS -> filters.add(new ScanFilter.Builder().setDeviceAddress(spec.value()).build());
                case DEVICE_NAME -> filters.add(new ScanFilter.Builder().setDeviceName(spec.value()).build());
                case SERVICE_UUID -> {
                    try {
                        filters.add(new ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(spec.value())).build());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                case MANUFACTURER_ID -> filters.add(new ScanFilter.Builder()
                        .setManufacturerData(spec.manufacturerId(), new byte[0], new byte[0])
                        .build());
                case FOREGROUND_WIDE -> filters.add(new ScanFilter.Builder().build());
            }
        }
        return List.copyOf(filters);
    }

    /**
     * Bounded LRU cache retaining non-empty BLE names per MAC across unnamed primary advertising
     * frames and throttling negative {@link BluetoothDevice#getName()} Binder IPC lookups for
     * anonymous nearby beacons during foreground wide scans.
     */
    static final class StickyNameCache {
        static final long NEGATIVE_SYSTEM_NAME_TTL_MS = 15_000L;
        private static final int MAX_ENTRIES = 128;
        private static final int MAX_NEGATIVE_ENTRIES = 256;
        private final Map<String, String> byAddress = new LinkedHashMap<>(32, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
        private final Map<String, Long> emptySystemNameLookupAtMs = new LinkedHashMap<>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > MAX_NEGATIVE_ENTRIES;
            }
        };

        synchronized boolean shouldQuerySystemName(
                String address,
                String adName,
                String recordName,
                long nowElapsedMs) {
            if (!firstNonEmptyName(adName, recordName).isEmpty()) {
                return false;
            }
            String normAddr = GenericKeyProfile.normalizeMac(address);
            if (normAddr.isEmpty()) {
                return true;
            }
            String cached = byAddress.get(normAddr);
            if (cached != null && !cached.isEmpty()) {
                return false;
            }
            Long lastEmptyAt = emptySystemNameLookupAtMs.get(normAddr);
            if (lastEmptyAt == null) {
                return true;
            }
            return nowElapsedMs < lastEmptyAt
                    || (nowElapsedMs - lastEmptyAt) >= NEGATIVE_SYSTEM_NAME_TTL_MS;
        }

        synchronized void recordSystemNameLookup(String address, String systemName, long nowElapsedMs) {
            String normAddr = GenericKeyProfile.normalizeMac(address);
            if (normAddr.isEmpty()) return;
            String cleaned = cleanDecodedName(systemName);
            if (!cleaned.isEmpty()) {
                byAddress.put(normAddr, cleaned);
                emptySystemNameLookupAtMs.remove(normAddr);
            } else {
                emptySystemNameLookupAtMs.put(normAddr, nowElapsedMs);
            }
        }

        synchronized String resolve(String address, String adName, String recordName, String deviceName) {
            String fresh = firstNonEmptyName(adName, recordName, deviceName);
            String normAddr = GenericKeyProfile.normalizeMac(address);
            if (!fresh.isEmpty()) {
                if (!normAddr.isEmpty()) {
                    byAddress.put(normAddr, fresh);
                    emptySystemNameLookupAtMs.remove(normAddr);
                }
                return fresh;
            }
            if (!normAddr.isEmpty()) {
                String cached = byAddress.get(normAddr);
                if (cached != null) return cached;
            }
            return "";
        }

        synchronized String cached(String address) {
            String normAddr = GenericKeyProfile.normalizeMac(address);
            return normAddr.isEmpty() ? "" : byAddress.getOrDefault(normAddr, "");
        }

        synchronized void clear() {
            byAddress.clear();
            emptySystemNameLookupAtMs.clear();
        }
    }
}
