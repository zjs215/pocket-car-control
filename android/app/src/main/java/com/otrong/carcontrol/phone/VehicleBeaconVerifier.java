package com.otrong.carcontrol.phone;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Filters discovery and ranging inputs. A public beacon can never authenticate a BLE link. */
final class VehicleBeaconVerifier {
    static final int GEELY = 0x01FE;
    static final int COMPAT = 0x06FE;
    static final int LEGACY = 0xFF15;
    private static final int MAX_TRACKED_ADDRESSES = 64;
    private static final Pattern NAME = Pattern.compile("GeelyVehicle([A-Z0-9]{2,3})", Pattern.CASE_INSENSITIVE);
    private final Map<String, Long> seenNanos = new LinkedHashMap<>();

    enum Verdict { MATCHED, DISCOVERY_HINT, OTHER_VEHICLE, REJECTED, CACHED }

    enum Reason {
        CACHED,
        REJECT_OTHER_VEHICLE,
        MATCH_VENDOR_AND_NAME,
        MATCH_VENDOR_TAIL,
        MATCH_EXACT_NAME,
        MATCH_BOUND_FALLBACK,
        HINT_GENERIC_NAME,
        REJECT_UNRECOGNIZED
    }

    record Evaluation(Verdict verdict, Reason reason) {}

    boolean newTimestamp(String address, long timestampNanos) {
        if (timestampNanos <= 0L) return false;
        Long previous = seenNanos.get(address);
        if (previous != null && timestampNanos <= previous) return false;
        if (previous != null) seenNanos.remove(address);
        seenNanos.put(address, timestampNanos);
        if (seenNanos.size() > MAX_TRACKED_ADDRESSES) seenNanos.remove(seenNanos.keySet().iterator().next());
        return true;
    }

    Verdict verifyGalaxy(String address, long timestampNanos, String savedName, String advertisedName,
                         boolean boundAddress, byte[]... manufacturerPayloads) {
        return evaluateGalaxy(address, timestampNanos, savedName, advertisedName, boundAddress, manufacturerPayloads)
                .verdict();
    }

    /**
     * Rejects any explicit other-vehicle conflict first, then admits packets matching at least one
     * strong own-vehicle signal (manufacturer VIN tail2 or exact vehicle name) or bare frames on a
     * currently bound address.
     */
    Evaluation evaluateGalaxy(String address, long timestampNanos, String savedName, String advertisedName,
                              boolean boundAddress, byte[]... manufacturerPayloads) {
        if (!newTimestamp(address, timestampNanos)) return new Evaluation(Verdict.CACHED, Reason.CACHED);

        String trimmedSaved = savedName == null ? "" : savedName.trim();
        String trimmedAdvertised = advertisedName == null ? "" : advertisedName.trim();
        String expectedTail = extractTail(trimmedSaved);
        String expectedTail2 = expectedTail.length() >= 2
                ? expectedTail.substring(expectedTail.length() - 2)
                : "";
        String adTail = extractTail(trimmedAdvertised);
        boolean genericName = isGenericGeelyName(trimmedAdvertised);
        boolean savedGenericName = isGenericGeelyName(trimmedSaved);
        boolean exactNameMatch = !expectedTail.isEmpty()
                ? (!adTail.isEmpty() && adTail.equalsIgnoreCase(expectedTail))
                : (!trimmedSaved.isEmpty() && !savedGenericName && !genericName
                        && trimmedSaved.equalsIgnoreCase(trimmedAdvertised));
        boolean otherNameConflict = !expectedTail.isEmpty() && !adTail.isEmpty() && !exactNameMatch;
        if (otherNameConflict) {
            return new Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE);
        }

        boolean vendorTailMatched = false;
        if (manufacturerPayloads != null && !expectedTail2.isEmpty()) {
            for (byte[] payload : manufacturerPayloads) {
                if (!isValidGalaxyVendorPayload(payload)) continue;
                if (Character.toUpperCase(expectedTail2.charAt(0)) != Character.toUpperCase((char) payload[4])
                        || Character.toUpperCase(expectedTail2.charAt(1)) != Character.toUpperCase((char) payload[5])) {
                    return new Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE);
                }
                vendorTailMatched = true;
            }
        }

        boolean unrelatedExplicitName = !trimmedAdvertised.isEmpty() && !genericName
                && adTail.isEmpty() && !exactNameMatch;
        if (unrelatedExplicitName) {
            return new Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED);
        }

        if (vendorTailMatched && exactNameMatch) {
            return new Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_AND_NAME);
        }
        if (vendorTailMatched) {
            return new Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_TAIL);
        }
        if (exactNameMatch) {
            return new Evaluation(Verdict.MATCHED, Reason.MATCH_EXACT_NAME);
        }
        if (genericName) {
            return new Evaluation(Verdict.DISCOVERY_HINT, Reason.HINT_GENERIC_NAME);
        }
        if (boundAddress && !trimmedSaved.isEmpty()) {
            return new Evaluation(Verdict.MATCHED, Reason.MATCH_BOUND_FALLBACK);
        }
        return new Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED);
    }

    static String vinTail2(String name) {
        String tail = extractTail(name);
        return tail.length() >= 2 ? tail.substring(tail.length() - 2) : "";
    }

    private static String extractTail(String name) {
        if (name == null) return "";
        var match = NAME.matcher(name.trim());
        return match.matches() ? match.group(1).toUpperCase(Locale.ROOT) : "";
    }

    private static boolean isGenericGeelyName(String name) {
        if (name == null) return false;
        String trimmed = name.trim();
        return "Geely_Auto".equalsIgnoreCase(trimmed) || "GeelyAuto".equalsIgnoreCase(trimmed);
    }

    private static boolean isValidGalaxyVendorPayload(byte[] payload) {
        return payload != null && payload.length >= 6
                && (payload[0] & 0xFF) == 6 && (payload[1] & 0xFF) > 0
                && isAsciiAlnum(payload[4]) && isAsciiAlnum(payload[5]);
    }

    private static boolean isAsciiAlnum(byte value) {
        int c = value & 0xFF;
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    void clear() { seenNanos.clear(); }
}
