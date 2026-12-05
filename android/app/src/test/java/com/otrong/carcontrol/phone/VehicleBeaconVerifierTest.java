package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.VehicleBeaconVerifier.Reason;
import com.otrong.carcontrol.phone.VehicleBeaconVerifier.Verdict;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class VehicleBeaconVerifierTest {
    private static final String OWN_NAME = "GeelyVehicle1A2";
    private static final String BOUND = "bound";
    private static final String NEW = "new";

    @Test public void admitsSingleStrongFeatureAndRejectsAnyNeighborConflict() {
        var verifier = new VehicleBeaconVerifier();
        byte[] mine = payload('A', '2');
        byte[] neighbor = payload('B', '6');

        // Scenario 7 & 4 & 5 & 6 & 9: single strong identity evidence or bound bare frame passes.
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_AND_NAME),
                verifier.evaluateGalaxy(BOUND, 1L, OWN_NAME, OWN_NAME, true, mine, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_TAIL),
                verifier.evaluateGalaxy(BOUND, 2L, OWN_NAME, null, true, null, mine, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_AND_NAME),
                verifier.evaluateGalaxy(NEW, 3L, OWN_NAME, "geelyvehicle1a2", false, null, null, mine));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_TAIL),
                verifier.evaluateGalaxy(NEW, 4L, OWN_NAME, null, false, mine));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_VENDOR_TAIL),
                verifier.evaluateGalaxy(NEW, 5L, OWN_NAME, "GeelyAuto", false, payload('a', '2')));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_EXACT_NAME),
                verifier.evaluateGalaxy(NEW, 6L, OWN_NAME, OWN_NAME, false, null, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_BOUND_FALLBACK),
                verifier.evaluateGalaxy(BOUND, 7L, OWN_NAME, null, true, null, null, null));

        // Scenario 2 & 3: any neighbor name or payload conflict rejects immediately.
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE),
                verifier.evaluateGalaxy(NEW, 8L, OWN_NAME, OWN_NAME, false, neighbor, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE),
                verifier.evaluateGalaxy(NEW, 9L, OWN_NAME, "GeelyVehicle2A2", false, mine, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE),
                verifier.evaluateGalaxy(BOUND, 10L, OWN_NAME, OWN_NAME, true, mine, neighbor, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE),
                verifier.evaluateGalaxy(BOUND, 11L, OWN_NAME, null, true, neighbor));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.OTHER_VEHICLE, Reason.REJECT_OTHER_VEHICLE),
                verifier.evaluateGalaxy(NEW, 12L, OWN_NAME, "GeelyAuto", false, neighbor));
    }

    @Test public void hintsOnGenericNameOnlyAndIgnoresMalformedOrUnrelatedDevices() {
        var verifier = new VehicleBeaconVerifier();
        // Exact vehicle name still succeeds if vendor payload is short/inactive, while new/unnamed malformed stays rejected.
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_EXACT_NAME),
                verifier.evaluateGalaxy(BOUND, 1L, OWN_NAME, OWN_NAME, true, new byte[]{6, 1, 0, 0, 'A'}));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_EXACT_NAME),
                verifier.evaluateGalaxy(BOUND, 2L, OWN_NAME, OWN_NAME, true, new byte[]{6, 0, 0, 0, 'A', '2'}));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED),
                verifier.evaluateGalaxy(NEW, 3L, OWN_NAME, null, false, new byte[]{6, 0, 0, 0, 'A', '2'}));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED),
                verifier.evaluateGalaxy(NEW, 4L, OWN_NAME, null, false, null, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED),
                verifier.evaluateGalaxy(NEW, 5L, OWN_NAME, "Mi Band", false, payload('A', '2')));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.REJECTED, Reason.REJECT_UNRECOGNIZED),
                verifier.evaluateGalaxy(BOUND, 6L, OWN_NAME, "Mi Band", true, (byte[]) null));

        // Scenario 8: generic GeelyAuto without valid VIN payload triggers discovery hint, not ranging.
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.DISCOVERY_HINT, Reason.HINT_GENERIC_NAME),
                verifier.evaluateGalaxy(BOUND, 7L, OWN_NAME, "Geely_Auto", true, null, null, null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.DISCOVERY_HINT, Reason.HINT_GENERIC_NAME),
                verifier.evaluateGalaxy(NEW, 8L, OWN_NAME, "GeelyAuto", false, null, null, null));

        // Legacy saved name without suffix still falls back safely without letting neighbor GeelyAuto spoof new MAC.
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.DISCOVERY_HINT, Reason.HINT_GENERIC_NAME),
                verifier.evaluateGalaxy(NEW, 9L, "GeelyAuto", "GeelyAuto", false, (byte[]) null));
        assertEquals(new VehicleBeaconVerifier.Evaluation(Verdict.MATCHED, Reason.MATCH_BOUND_FALLBACK),
                verifier.evaluateGalaxy(BOUND, 10L, "GeelyAuto", null, true, (byte[]) null));
    }

    @Test public void timestampsAreMonotonicPerAddressAndBuildTailFilterMasks() {
        var verifier = new VehicleBeaconVerifier();
        var mine = payload('A', '2');
        assertEquals(Verdict.MATCHED, verifier.verifyGalaxy(BOUND, 1_500_001L, OWN_NAME, OWN_NAME, true, mine));
        assertEquals(Verdict.CACHED, verifier.verifyGalaxy(BOUND, 1_500_001L, OWN_NAME, OWN_NAME, true, mine));
        assertEquals(Verdict.CACHED, verifier.verifyGalaxy(BOUND, 1_500_000L, OWN_NAME, OWN_NAME, true, mine));
        assertEquals(Verdict.MATCHED, verifier.verifyGalaxy(BOUND, 1_500_002L, OWN_NAME, OWN_NAME, true, mine));
        assertEquals(Verdict.MATCHED, verifier.verifyGalaxy(NEW, 1_500_001L, OWN_NAME, OWN_NAME, false, mine));

        assertArrayEquals(new byte[]{0, 0, 0, 0, 'A', '2'}, BleCarTransport.galaxyManufacturerTailData(" geelyvehicle1a2 "));
        assertArrayEquals(new byte[]{0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF}, BleCarTransport.galaxyManufacturerTailMask());
        assertNull(BleCarTransport.galaxyManufacturerTailData("GeelyAuto"));
    }

    private static byte[] payload(char first, char second) {
        return new byte[]{6, 1, 0, 0, (byte) first, (byte) second};
    }
}
