package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for FB-261225-JY3Z: prevent brand-named Car Infotainment Audio Bluetooth
 * (Major.AUDIO_VIDEO or configured carAudioAddress) from entering BLE key candidate discovery
 * or proactive connectGatt(TRANSPORT_LE) probing, and circuit-break SMP auth/bond-loss rejections
 * so Android / HyperOS never loops Bluetooth pairing or CarWith connection popups.
 */
public class GenericKeyCarAudioPopupGuardTest {

    private static Path findRepoRoot() {
        Path current = Paths.get("").toAbsolutePath();
        while (current != null && !Files.isDirectory(current.resolve("brand-packs"))) {
            current = current.getParent();
        }
        assertNotNull("Could not locate repo root containing brand-packs/", current);
        return current;
    }

    @Test
    public void brandNamedCarInfotainmentAudioNeverEntersBondedKeyCandidateList() throws Exception {
        Path deepalPath = findRepoRoot().resolve("brand-packs/deepal-v4.brandpack");
        BrandConfig deepal = new BrandConfig(BrandPackStore.verified(Files.readAllBytes(deepalPath)));

        assertTrue(KeySetupAdvisor.matchesBrandKeyName(deepal, "DEEPAL_SL03"));
        assertTrue(KeySetupAdvisor.matchesBrandKeyName(deepal, "深蓝汽车"));

        // Car infotainment audio (Major.AUDIO_VIDEO) must be excluded even when brand name matches
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                deepal,
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.AUDIO_VIDEO,
                "DEEPAL_SL03"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                deepal,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.AUDIO_VIDEO,
                "深蓝汽车"));
        assertFalse(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                BrandConfig.GALAXY,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.AUDIO_VIDEO,
                "Geely Galaxy E5"));

        // Real BLE digital keys (UNCATEGORIZED / PERIPHERAL) remain admitted
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                deepal,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_BLE_KEY"));
        assertTrue(KeySetupAdvisor.shouldIncludeBondedKeyCandidate(
                deepal,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.PERIPHERAL,
                "DEEPAL_HID_KEY"));
    }

    @Test
    public void proactiveProbeTargetExcludesConfiguredCarAudioAndClassicHeadUnits() {
        String keyMac = "AA:BB:CC:11:22:33";
        String carAudioMac = "DD:EE:FF:44:55:66";

        // 1. Associated carAudioAddress is strictly excluded from GATT LE probing even if DUAL/UNCATEGORIZED
        assertFalse(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                carAudioMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_SL03",
                carAudioMac));

        // 2. Major.AUDIO_VIDEO and pure BR/EDR CLASSIC non-serial devices are excluded even without carAudioAddress
        assertFalse(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                carAudioMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_DUAL,
                BluetoothClass.Device.Major.AUDIO_VIDEO,
                "DEEPAL_AUDIO",
                ""));
        assertFalse(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                carAudioMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_CAR",
                ""));

        // 3. Unbonded or mid-bonding targets are excluded
        assertFalse(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                keyMac,
                BluetoothDevice.BOND_NONE,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_BLE_KEY",
                carAudioMac));
        assertFalse(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                keyMac,
                BluetoothDevice.BOND_BONDING,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_BLE_KEY",
                carAudioMac));

        // 4. Genuine bonded LE/DUAL digital keys and CLASSIC HID/VIN-serial keys remain eligible
        assertTrue(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                keyMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_LE,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "DEEPAL_BLE_KEY",
                carAudioMac));
        assertTrue(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                keyMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.PERIPHERAL,
                "HID_CAR_8812",
                carAudioMac));
        assertTrue(GenericKeyProbePolicy.isEligibleBondedProbeCandidate(
                keyMac,
                BluetoothDevice.BOND_BONDED,
                BluetoothDevice.DEVICE_TYPE_CLASSIC,
                BluetoothClass.Device.Major.UNCATEGORIZED,
                "FPHC0XX1S2A00001",
                carAudioMac));
    }

    @Test
    public void authRejectCircuitBreakerStopsPairingPopupStormWithoutBlockingWalkAwayTimeouts() {
        // SMP auth / encryption failure or lost bond in probeMode trips circuit breaker
        assertTrue(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothDevice.BOND_BONDED));
        assertTrue(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION, BluetoothDevice.BOND_BONDED));
        assertTrue(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, GalaxyConnectedRssi.GATT_AUTH_FAIL, BluetoothDevice.BOND_BONDED));
        assertTrue(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, BluetoothGatt.GATT_SUCCESS, BluetoothDevice.BOND_NONE));
        assertTrue(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, BluetoothGatt.GATT_SUCCESS, BluetoothDevice.BOND_BONDING));

        // Normal walk-away HCI supervision timeout (0x08), remote/local disconnect (19, 22),
        // failed-to-establish (62), and generic 133 while still BOND_BONDED must NOT trip auth backoff
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, 8, BluetoothDevice.BOND_BONDED));
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, 19, BluetoothDevice.BOND_BONDED));
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, 22, BluetoothDevice.BOND_BONDED));
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, 62, BluetoothDevice.BOND_BONDED));
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                true, 133, BluetoothDevice.BOND_BONDED));

        // Non-probe (already externally connected vehicle sampling) path keeps original retry handling
        assertFalse(GalaxyConnectedRssi.isAuthOrBondRejectedProbe(
                false, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothDevice.BOND_NONE));
    }
}
