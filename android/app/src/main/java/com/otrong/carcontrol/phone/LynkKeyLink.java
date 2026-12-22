package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Classifies one real connection snapshot against the owner's current vehicle binding. */
final class LynkKeyLink {
    enum Match { OFFLINE, BOUND, CHECKING_NAME, RESTORED }

    private KeyAddressObservation observation;

    void clear() { observation = null; }

    /**
     * Recognizes both CMA/EMP {@code Lynk&CoVehicle<digits>} BLE keys and SEA/Flyme Auto
     * {@code GeelyVehicle<3-alnum>} BLE keys (e.g. Lynk & Co Z20 / Z10 broadcasting {@code GeelyVehicle951}),
     * while still rejecting classic Bluetooth audio short names such as {@code Lynk&Co007}.
     */
    static boolean isRecognizedFullKeyName(String name) {
        return GalaxyKeyPeer.Names.LYNK.isFullName(name)
                || GalaxyKeyPeer.Names.GALAXY.isFullName(name);
    }

    static GalaxyKeyPeer.Names namesFamilyFor(String savedName) {
        if (savedName != null) {
            String trimmed = savedName.trim();
            if (GalaxyKeyPeer.Names.GALAXY.isFullName(trimmed)
                    || trimmed.toLowerCase(Locale.ROOT).startsWith("geely")) {
                return GalaxyKeyPeer.Names.GALAXY;
            }
        }
        return GalaxyKeyPeer.Names.LYNK;
    }

    static boolean acceptsSavedBinding(String savedName, GenericKeyProfile.MatchMode pickerMode) {
        if (isRecognizedFullKeyName(savedName)) return true;
        if (pickerMode == null) return false;
        if (pickerMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY) return true;
        return savedName != null && savedName.trim().length() >= 2;
    }

    static boolean canDiscoverByName(String savedName, GenericKeyProfile.MatchMode pickerMode) {
        if (isRecognizedFullKeyName(savedName)) return true;
        return pickerMode == GenericKeyProfile.MatchMode.EXACT_NAME
                && savedName != null && savedName.trim().length() >= 2;
    }

    Match observe(CarKeyConnections snapshot, GalaxyKeyPeer current, GalaxyKeyAddresses reviewed,
                  BooleanSupplier previousStillOnline, long now) {
        return observe(snapshot, current, null, reviewed, previousStillOnline, now);
    }

    Match observe(CarKeyConnections snapshot, GalaxyKeyPeer current, GenericKeyProfile.MatchMode pickerMode,
                  GalaxyKeyAddresses reviewed, BooleanSupplier previousStillOnline, long now) {
        var previous = observation;
        clear();
        var peer = matchingPeer(snapshot, current.address(), current.name(), pickerMode);
        if (peer == null) return Match.OFFLINE;
        if (current.address().equals(peer.address())) return Match.BOUND;
        if (snapshot.includes(current.address()) || previousStillOnline.getAsBoolean()) return Match.OFFLINE;
        if (reviewed.contains(peer.address())) return Match.RESTORED;
        observation = KeyAddressObservation.sample(previous, peer.address(), now);
        return observation.stable(now) ? Match.RESTORED : Match.CHECKING_NAME;
    }

    static GalaxyKeyPeer matchingPeer(CarKeyConnections snapshot, String boundAddress,
                                      String savedName, GenericKeyProfile.MatchMode pickerMode) {
        if (snapshot == null || snapshot.state() != CarKeyConnections.State.READY
                || !acceptsSavedBinding(savedName, pickerMode)) {
            return null;
        }
        if (isRecognizedFullKeyName(savedName)) {
            GalaxyKeyPeer.Names family = namesFamilyFor(savedName);
            var peer = snapshot.candidate(family).peer();
            return peer != null && family.fullMatch(savedName, peer) ? peer : null;
        }
        if (pickerMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY) {
            if (boundAddress == null || boundAddress.isEmpty()) return null;
            for (GalaxyKeyPeer peer : snapshot.peers()) {
                if (peer.lowEnergy() && peer.address().equalsIgnoreCase(boundAddress)) return peer;
            }
            return null;
        }
        String cleanSaved = savedName == null ? "" : savedName.trim();
        if (pickerMode == GenericKeyProfile.MatchMode.NAME_PREFIX) {
            if (boundAddress == null || boundAddress.isEmpty()) return null;
            for (GalaxyKeyPeer peer : snapshot.peers()) {
                if (peer.lowEnergy() && peer.address().equalsIgnoreCase(boundAddress)
                        && !peer.name().isEmpty()
                        && peer.name().regionMatches(true, 0, cleanSaved, 0, cleanSaved.length())) {
                    return peer;
                }
            }
            return null;
        }
        List<GalaxyKeyPeer> matches = new ArrayList<>();
        for (GalaxyKeyPeer peer : snapshot.peers()) {
            if (!peer.lowEnergy() || !peer.name().equalsIgnoreCase(cleanSaved)) continue;
            if (matches.stream().noneMatch(existing -> existing.address().equalsIgnoreCase(peer.address()))) {
                matches.add(peer);
            }
        }
        return matches.size() == 1 ? matches.get(0) : null;
    }

    static boolean matchesConnectedPeer(CarKeyConnections snapshot, String address, String name) {
        return matchesConnectedPeer(snapshot, address, name, null);
    }

    static boolean matchesConnectedPeer(CarKeyConnections snapshot, String address,
                                        String name, GenericKeyProfile.MatchMode pickerMode) {
        var peer = matchingPeer(snapshot, address, name, pickerMode);
        return peer != null && address.equals(peer.address());
    }

    static boolean matchesAdvertisement(String bound, String savedName, String address, String name) {
        return matchesAdvertisement(bound, savedName, null, address, name);
    }

    static boolean matchesAdvertisement(String bound, String savedName, GenericKeyProfile.MatchMode pickerMode,
                                        String address, String name) {
        if (bound == null || !bound.equalsIgnoreCase(address) || !acceptsSavedBinding(savedName, pickerMode)) {
            return false;
        }
        if (pickerMode == GenericKeyProfile.MatchMode.ADDRESS_ONLY) return true;
        if (name == null || name.isEmpty()) return true;
        String cleanSaved = savedName.trim();
        String cleanObserved = name.trim();
        if (pickerMode == GenericKeyProfile.MatchMode.NAME_PREFIX) {
            return cleanObserved.regionMatches(true, 0, cleanSaved, 0, cleanSaved.length());
        }
        return cleanSaved.equalsIgnoreCase(cleanObserved);
    }

    static boolean canControl(CarKeyConnections snapshot, String address, String name, GalaxyKeyAddresses reviewed) {
        return canControl(snapshot, address, name, null, reviewed);
    }

    static boolean canControl(CarKeyConnections snapshot, String address, String name,
                              GenericKeyProfile.MatchMode pickerMode, GalaxyKeyAddresses reviewed) {
        return reviewed.contains(address) && matchesConnectedPeer(snapshot, address, name, pickerMode);
    }

    static GalaxyKeyAddresses reviewedAddresses(String savedName, String history) {
        return reviewedAddresses(savedName, null, history);
    }

    static GalaxyKeyAddresses reviewedAddresses(String savedName, GenericKeyProfile.MatchMode pickerMode, String history) {
        return new GalaxyKeyAddresses("", acceptsSavedBinding(savedName, pickerMode) ? history : "");
    }
}
