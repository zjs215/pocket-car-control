package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Immutable user-configured Generic Bluetooth Key binding rule, including optional
 * associated Car Infotainment/Audio Bluetooth device for in-car mislock suppression
 * and ACL disconnect departure assistance.
 */
record GenericKeyProfile(
        String address,
        String keyName,
        MatchMode matchMode,
        String serviceUuid,
        int manufacturerId,
        String confirmedAddresses,
        String carAudioAddress,
        String carAudioName) {

    static final int NO_MANUFACTURER_ID = -1;
    static final int MAX_CONFIRMED_ADDRESSES = 5;
    private static final Pattern MAC_PATTERN = Pattern.compile("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$");
    private static final String DUMMY_MAC_ZERO = "00:00:00:00:00:00";
    private static final String DUMMY_MAC_ANDROID = "02:00:00:00:00:00";

    enum MatchMode {
        EXACT_NAME("exact", "精确名称"),
        NAME_PREFIX("prefix", "名称前缀"),
        ADDRESS_ONLY("address", "仅 MAC 地址");

        final String id;
        final String label;

        MatchMode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        static MatchMode fromId(String id) {
            if (id != null) {
                for (MatchMode value : values()) {
                    if (value.id.equalsIgnoreCase(id.trim())) return value;
                }
            }
            return EXACT_NAME;
        }
    }

    static final GenericKeyProfile EMPTY = new GenericKeyProfile(
            "", "", MatchMode.EXACT_NAME, "", NO_MANUFACTURER_ID, "", "", "");

    GenericKeyProfile {
        carAudioAddress = normalizeMac(carAudioAddress);
        carAudioName = sanitizeLabel(carAudioName);
        address = normalizeMac(address);
        if (!carAudioAddress.isEmpty() && carAudioAddress.equalsIgnoreCase(address)) {
            address = "";
        }
        keyName = sanitizeLabel(keyName);
        if (matchMode == null) {
            matchMode = keyName.isEmpty() && !address.isEmpty() ? MatchMode.ADDRESS_ONLY : MatchMode.EXACT_NAME;
        }
        serviceUuid = normalizeUuid(serviceUuid);
        manufacturerId = (manufacturerId >= 0 && manufacturerId <= 0xFFFF) ? manufacturerId : NO_MANUFACTURER_ID;
        confirmedAddresses = normalizeAddressList(address, confirmedAddresses, carAudioAddress);
    }

    static boolean isValidMac(String raw) {
        if (raw == null) return false;
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return MAC_PATTERN.matcher(upper).matches()
                && !DUMMY_MAC_ZERO.equals(upper)
                && !DUMMY_MAC_ANDROID.equals(upper);
    }

    static String normalizeMac(String raw) {
        if (!isValidMac(raw)) return "";
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    static String normalizeUuid(String raw) {
        if (raw == null || raw.isBlank()) return "";
        try {
            return UUID.fromString(raw.trim()).toString().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    private static String sanitizeLabel(String raw) {
        if (raw == null) return "";
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (!Character.isISOControl(ch)) cleaned.append(ch);
        }
        return cleaned.toString().trim();
    }

    private static String normalizeAddressList(String primary, String rawList, String excludedCarAudio) {
        Set<String> ordered = new LinkedHashSet<>();
        if (!primary.isEmpty() && !primary.equalsIgnoreCase(excludedCarAudio)) {
            ordered.add(primary);
        }
        if (rawList != null && !rawList.isBlank()) {
            for (String token : rawList.split(",")) {
                String norm = normalizeMac(token);
                if (!norm.isEmpty() && !norm.equalsIgnoreCase(excludedCarAudio)) {
                    ordered.add(norm);
                    if (ordered.size() >= MAX_CONFIRMED_ADDRESSES) break;
                }
            }
        }
        return String.join(",", ordered);
    }

    boolean isValid() {
        if (matchMode == MatchMode.ADDRESS_ONLY) {
            return !address.isEmpty();
        }
        return keyName.length() >= 2 || !address.isEmpty();
    }

    boolean hasNameRule() {
        return matchMode != MatchMode.ADDRESS_ONLY && keyName.length() >= 2;
    }

    /**
     * Starwish / Panda models share {@code Geely_Auto} / {@code GeelyAuto} across all cars without
     * a VIN suffix, so unverified new-MAC advertisements are discovery hints only until GATT connects.
     */
    boolean isGenericGeelyAutoRule() {
        return matchMode == MatchMode.EXACT_NAME && GalaxyKeyPeer.isGenericGeelyAutoName(keyName);
    }

    boolean hasCarAudio() {
        return !carAudioAddress.isEmpty();
    }

    boolean isCarAudioAddress(String candidateAddress) {
        String norm = normalizeMac(candidateAddress);
        return !norm.isEmpty() && !carAudioAddress.isEmpty() && carAudioAddress.equalsIgnoreCase(norm);
    }

    List<String> knownKeyAddresses() {
        List<String> result = new ArrayList<>(MAX_CONFIRMED_ADDRESSES);
        if (!confirmedAddresses.isEmpty()) {
            for (String part : confirmedAddresses.split(",")) {
                String norm = normalizeMac(part);
                if (!norm.isEmpty() && !isCarAudioAddress(norm) && !result.contains(norm)) {
                    result.add(norm);
                    if (result.size() >= MAX_CONFIRMED_ADDRESSES) break;
                }
            }
        } else if (!address.isEmpty() && !isCarAudioAddress(address)) {
            result.add(address);
        }
        return List.copyOf(result);
    }

    boolean isKnownKeyAddress(String candidateAddress) {
        String norm = normalizeMac(candidateAddress);
        return !norm.isEmpty() && !isCarAudioAddress(norm) && knownKeyAddresses().contains(norm);
    }

    boolean matchesName(String candidateName) {
        if (!hasNameRule() || candidateName == null) return false;
        String clean = sanitizeLabel(candidateName);
        if (clean.isEmpty()) return false;
        return switch (matchMode) {
            case EXACT_NAME -> clean.equalsIgnoreCase(keyName)
                    || (GalaxyKeyPeer.isGenericGeelyAutoName(keyName)
                            && GalaxyKeyPeer.isGenericGeelyAutoName(clean));
            case NAME_PREFIX -> clean.length() >= keyName.length()
                    && clean.regionMatches(true, 0, keyName, 0, keyName.length());
            case ADDRESS_ONLY -> false;
        };
    }

    boolean matchesAdvertisement(String seenAddress, String resolvedName) {
        if (!isValid()) return false;
        String normAddr = normalizeMac(seenAddress);
        if (isCarAudioAddress(normAddr)) return false;
        String cleanName = sanitizeLabel(resolvedName);
        if (!normAddr.isEmpty() && isKnownKeyAddress(normAddr)) {
            if (!hasNameRule() || cleanName.isEmpty()) {
                return true;
            }
            return matchesName(cleanName);
        }
        return hasNameRule() && matchesName(cleanName);
    }

    boolean hasScreenOffHardwareFilter() {
        return !knownKeyAddresses().isEmpty()
                || (matchMode == MatchMode.EXACT_NAME && !keyName.isEmpty())
                || !serviceUuid.isEmpty()
                || manufacturerId >= 0;
    }

    GenericKeyProfile withLearnedObservation(String seenAddress, String seenServiceUuid, int seenManufacturerId) {
        String normAddr = normalizeMac(seenAddress);
        if (isCarAudioAddress(normAddr)) return this;
        boolean promoteLatestExactRpa = matchMode == MatchMode.EXACT_NAME
                && hasNameRule()
                && !isGenericGeelyAutoRule();
        String nextPrimary = (!normAddr.isEmpty() && (address.isEmpty() || promoteLatestExactRpa))
                ? normAddr : address;
        Set<String> merged = new LinkedHashSet<>();
        if (!nextPrimary.isEmpty()) merged.add(nextPrimary);
        if (!normAddr.isEmpty() && !isGenericGeelyAutoRule()) merged.add(normAddr);
        merged.addAll(knownKeyAddresses());
        List<String> capped = new ArrayList<>(merged);
        if (capped.size() > MAX_CONFIRMED_ADDRESSES) {
            capped = capped.subList(0, MAX_CONFIRMED_ADDRESSES);
        }
        String nextUuid = serviceUuid.isEmpty() ? normalizeUuid(seenServiceUuid) : serviceUuid;
        int nextMfg = manufacturerId >= 0 ? manufacturerId
                : ((seenManufacturerId >= 0 && seenManufacturerId <= 0xFFFF) ? seenManufacturerId : NO_MANUFACTURER_ID);
        return new GenericKeyProfile(
                nextPrimary,
                keyName,
                matchMode,
                nextUuid,
                nextMfg,
                String.join(",", capped),
                carAudioAddress,
                carAudioName);
    }

    /** Promotes a verified live GATT connection address to the primary active address across MAC rotations. */
    GenericKeyProfile withVerifiedConnectedAddress(String connectedAddress) {
        String normAddr = normalizeMac(connectedAddress);
        if (normAddr.isEmpty() || isCarAudioAddress(normAddr)) return this;
        Set<String> merged = new LinkedHashSet<>();
        merged.add(normAddr);
        merged.addAll(knownKeyAddresses());
        List<String> capped = new ArrayList<>(merged);
        if (capped.size() > MAX_CONFIRMED_ADDRESSES) {
            capped = capped.subList(0, MAX_CONFIRMED_ADDRESSES);
        }
        return new GenericKeyProfile(
                normAddr,
                keyName,
                matchMode,
                serviceUuid,
                manufacturerId,
                String.join(",", capped),
                carAudioAddress,
                carAudioName);
    }

    String activeScanAddress() {
        if (!address.isEmpty()) return address;
        List<String> known = knownKeyAddresses();
        return known.isEmpty() ? "" : known.get(0);
    }

    String summaryLabel() {
        if (!isValid()) return "";
        StringBuilder out = new StringBuilder();
        if (matchMode == MatchMode.NAME_PREFIX && !keyName.isEmpty()) {
            out.append("前缀 ").append(keyName);
        } else if (!keyName.isEmpty()) {
            out.append(keyName);
        } else {
            out.append("蓝牙钥匙");
        }
        String activeAddr = activeScanAddress();
        if (!activeAddr.isEmpty()) {
            out.append(" · 尾号 ").append(activeAddr.substring(activeAddr.length() - 5));
        }
        if (hasCarAudio()) {
            String audio = !carAudioName.isEmpty()
                    ? carAudioName
                    : "尾号 " + carAudioAddress.substring(carAudioAddress.length() - 5);
            out.append(" · 关联车机 ").append(audio);
        }
        return out.toString();
    }
}
