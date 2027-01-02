package com.otrong.carcontrol.phone;

import android.app.Activity;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 JUnit4 regression suite (zero Robolectric, zero Java 9+ APIs) guarding against
 * {@link MainActivity} {@code startActivityForResult} and {@code requestPermissions} request-code
 * collisions and unconditional {@code onActivityResult} swallowing.
 */
public final class MainActivityRequestCodeCollisionGuardTest {

    private static File resolveModuleFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String candidate : candidates) {
            File file = new File(candidate);
            if (file.exists()) {
                return file;
            }
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    private static String readUtf8(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static int reflectStaticIntField(Class<?> owner, String fieldName) throws Exception {
        Field field = owner.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.getInt(null);
    }

    @Test
    public void allActivityResultRequestCodesArePairwiseUniqueAndSpan4021To4031Cleanly() throws Exception {
        Map<String, Integer> registrations = MainActivityRequestCodes.activityResultRegistrations();
        assertEquals(12, registrations.size());

        Map<Integer, String> seenByCode = new LinkedHashMap<Integer, String>();
        for (Map.Entry<String, Integer> entry : registrations.entrySet()) {
            String name = entry.getKey();
            int code = entry.getValue().intValue();
            assertTrue("Activity request code must be positive for " + name, code > 0);
            String previous = seenByCode.put(Integer.valueOf(code), name);
            if (previous != null) {
                throw new AssertionError(
                        "Duplicate startActivityForResult request code " + code
                                + " shared by " + previous + " and " + name);
            }
        }

        // Verify runtime reflection matches compile-time constants across all participating classes
        assertEquals(71, reflectStaticIntField(GalaxyWidgets.class, "BIND_REQUEST"));
        assertEquals(72, reflectStaticIntField(GalaxyWidgets.class, "CONFIGURE_REQUEST"));
        assertEquals(4021, reflectStaticIntField(MainActivity.class, "EXPORT_DIAGNOSTICS_REQUEST"));
        assertEquals(4022, reflectStaticIntField(LedgerScreen.class, "IMPORT_REQUEST"));
        assertEquals(4023, reflectStaticIntField(LedgerScreen.class, "EXPORT_REQUEST"));
        assertEquals(4024, reflectStaticIntField(MainActivity.class, "IMPORT_BRAND_PACK_REQUEST"));
        assertEquals(4025, reflectStaticIntField(WidgetProbeSandbox.class, "PROBE_BIND_REQUEST"));
        assertEquals(4026, reflectStaticIntField(WidgetProbeSandbox.class, "PROBE_CONFIGURE_REQUEST"));
        assertEquals(4027, reflectStaticIntField(WidgetProbeSandbox.class, "EXPORT_SNAPSHOT_REQUEST"));
        assertEquals(4028, reflectStaticIntField(WearableSectionController.class, "PICK_CUSTOM_CAR_IMAGE_REQUEST"));
        assertEquals(4030, reflectStaticIntField(ConfigBackupController.class, "EXPORT_CONFIG_BACKUP_REQUEST"));
        assertEquals(4031, reflectStaticIntField(ConfigBackupController.class, "IMPORT_CONFIG_BACKUP_REQUEST"));

        // Explicit regression check for the former 4028 collision (0-byte config backup export bug)
        assertNotEquals(
                WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST,
                ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST);
        assertNotEquals(
                WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST,
                ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST);
        // Legacy 4029 remains retired/unassigned so 4030/4031 stay paired without ambiguity
        assertFalse("Legacy code 4029 must remain retired", seenByCode.containsKey(Integer.valueOf(4029)));
    }

    @Test
    public void allPermissionRequestCodesArePairwiseUniqueAndBlueOsCallbackIsReachable() throws Exception {
        Map<String, Integer> permRegistrations = MainActivityRequestCodes.permissionRequestRegistrations();
        assertEquals(9, permRegistrations.size());

        Map<Integer, String> seenPermCodes = new LinkedHashMap<Integer, String>();
        for (Map.Entry<String, Integer> entry : permRegistrations.entrySet()) {
            String name = entry.getKey();
            int code = entry.getValue().intValue();
            assertTrue("Permission request code must be positive for " + name, code > 0);
            String previous = seenPermCodes.put(Integer.valueOf(code), name);
            if (previous != null) {
                throw new AssertionError(
                        "Duplicate requestPermissions code " + code
                                + " shared by " + previous + " and " + name);
            }
        }

        // Verify reflection across all classes in the 71..79 & auxiliary ranges
        assertEquals(73, reflectStaticIntField(MainActivity.class, "BLUETOOTH_REQUEST"));
        assertEquals(74, reflectStaticIntField(MainActivity.class, "VOICE_NOTIFICATIONS_REQUEST"));
        assertEquals(76, reflectStaticIntField(MainActivity.class, "GALAXY_PROXIMITY_REQUEST"));
        assertEquals(77, reflectStaticIntField(GalaxyUnlockProfileDialogs.class, "LOCATION_REQUEST"));
        assertEquals(78, reflectStaticIntField(MainActivity.class, "BLUEOS_BLUETOOTH_REQUEST"));
        assertEquals(4104, reflectStaticIntField(SmartVehicleAlerts.class, "PERMISSION_REQUEST_CODE"));
        assertEquals(4105, reflectStaticIntField(VehicleGarageController.class, "CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST"));
        assertEquals(4106, reflectStaticIntField(XiaomiRearStagePageView.class, "REAR_WEATHER_LOCATION_PERMISSION_REQUEST"));
        assertEquals(7623, reflectStaticIntField(TripSettings.class, "WIFI_LOCATION_PERMISSION_REQUEST"));

        // Explicit regression check: 71..79 combined range has zero overlap across both tables
        Map<Integer, String> combined71To79 = new LinkedHashMap<Integer, String>();
        for (Map.Entry<String, Integer> entry : MainActivityRequestCodes.activityResultRegistrations().entrySet()) {
            int code = entry.getValue().intValue();
            if (code >= 71 && code <= 79) {
                assertEquals(null, combined71To79.put(Integer.valueOf(code), entry.getKey()));
            }
        }
        for (Map.Entry<String, Integer> entry : permRegistrations.entrySet()) {
            int code = entry.getValue().intValue();
            if (code >= 71 && code <= 79) {
                String duplicate = combined71To79.put(Integer.valueOf(code), entry.getKey());
                if (duplicate != null) {
                    throw new AssertionError("71..79 range collision on " + code + ": " + duplicate + " vs " + entry.getKey());
                }
            }
        }
        assertNotEquals(
                GalaxyUnlockProfileDialogs.LOCATION_REQUEST,
                MainActivity.BLUEOS_BLUETOOTH_REQUEST);

        // Verify MainActivity.routePermissionResult reaches every branch including BLUEOS_BLUETOOTH_REQUEST
        final List<String> routed = new ArrayList<String>();
        assertTrue(MainActivity.routePermissionResult(
                GalaxyUnlockProfileDialogs.LOCATION_REQUEST,
                () -> routed.add("location"),
                () -> routed.add("proximity"),
                () -> routed.add("blueos"),
                () -> routed.add("wear_bt")));
        assertEquals(Collections.singletonList("location"), routed);

        routed.clear();
        assertTrue(MainActivity.routePermissionResult(
                MainActivity.BLUEOS_BLUETOOTH_REQUEST,
                () -> routed.add("location"),
                () -> routed.add("proximity"),
                () -> routed.add("blueos"),
                () -> routed.add("wear_bt")));
        assertEquals(Collections.singletonList("blueos"), routed);

        routed.clear();
        assertTrue(MainActivity.routePermissionResult(
                MainActivity.GALAXY_PROXIMITY_REQUEST,
                () -> routed.add("location"),
                () -> routed.add("proximity"),
                () -> routed.add("blueos"),
                () -> routed.add("wear_bt")));
        assertEquals(Collections.singletonList("proximity"), routed);

        routed.clear();
        assertTrue(MainActivity.routePermissionResult(
                MainActivity.BLUETOOTH_REQUEST,
                () -> routed.add("location"),
                () -> routed.add("proximity"),
                () -> routed.add("blueos"),
                () -> routed.add("wear_bt")));
        assertEquals(Collections.singletonList("wear_bt"), routed);

        routed.clear();
        assertFalse(MainActivity.routePermissionResult(
                MainActivity.VOICE_NOTIFICATIONS_REQUEST,
                () -> routed.add("location"),
                () -> routed.add("proximity"),
                () -> routed.add("blueos"),
                () -> routed.add("wear_bt")));
        assertTrue(routed.isEmpty());
    }

    @Test
    public void nonImagePickerScenarioNeverSwallowsOtherCallbacksAndConfigBackupExportsNonZeroPayload()
            throws Exception {
        final List<String> toasts = new ArrayList<String>();
        final AtomicBoolean restoredFlag = new AtomicBoolean(false);

        WearableSectionController wearableSection = new WearableSectionController(
                null,
                null,
                null,
                null,
                MainActivity.BLUETOOTH_REQUEST,
                MainActivity.BLUEOS_BLUETOOTH_REQUEST,
                () -> {},
                () -> {},
                toasts::add);

        Map<String, Object> garagePrefs = new LinkedHashMap<String, Object>();
        garagePrefs.put("brand", "BYD");
        garagePrefs.put("vehicleName", "我的比亚迪");
        final byte[] expectedBackupBytes = AppConfigBackup.serializeBackup(
                1_767_225_600_000L,
                "1.1.10",
                274,
                garagePrefs,
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<String, Object>emptyMap(),
                Collections.<AppConfigBackup.BrandPackItem>emptyList(),
                Collections.<AppConfigBackup.CustomImageItem>emptyList());
        assertTrue(expectedBackupBytes.length > 0);

        final AtomicInteger importedCalls = new AtomicInteger(0);
        ConfigBackupController configBackup = new ConfigBackupController(
                null,
                null,
                null,
                null,
                null,
                toasts::add,
                () -> restoredFlag.set(true),
                new ConfigBackupController.BackupPayloadBridge() {
                    @Override
                    public byte[] exportBytes() {
                        return expectedBackupBytes;
                    }

                    @Override
                    public String importBytes(byte[] raw) throws IOException {
                        importedCalls.incrementAndGet();
                        AppConfigBackup.ParsedBackup parsed = AppConfigBackup.parseBackup(raw);
                        return String.valueOf(parsed.garagePrefs().get("brand"));
                    }
                });

        // 1. Non-image-picker state: wearableSection has NO pendingCarImageCallback.
        // It must return false for EVERY other module's request code AND even for 4028 itself!
        assertFalse(wearableSection.hasPendingCarImageCallback());
        for (Integer code : MainActivityRequestCodes.activityResultRegistrations().values()) {
            assertFalse(
                    "WearableSectionController must not swallow requestCode=" + code + " when no image pick is pending",
                    wearableSection.onActivityResult(code.intValue(), Activity.RESULT_OK, null));
        }

        // 2. Full MainActivity.routeActivityResult dispatch order with wearableSection ahead of configBackup:
        // Exporting config backup (4030) must bypass wearableSection and write full non-zero JSON bytes!
        final ByteArrayOutputStream safCreatedFileOut = new ByteArrayOutputStream();
        final List<String> fallbackTrail = new ArrayList<String>();
        boolean handledExport = MainActivity.routeActivityResult(
                ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST,
                () -> false, // probeSandbox
                () -> wearableSection.onActivityResult(
                        ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST, Activity.RESULT_OK, null),
                () -> configBackup.handleDocumentResult(
                        ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST,
                        Activity.RESULT_OK,
                        true,
                        new ConfigBackupController.StreamOpener<OutputStream>() {
                            @Override
                            public OutputStream open() {
                                return safCreatedFileOut;
                            }
                        },
                        new ConfigBackupController.StreamOpener<InputStream>() {
                            @Override
                            public InputStream open() {
                                throw new AssertionError("Import stream must not open during export");
                            }
                        }),
                () -> {
                    fallbackTrail.add("ledger");
                    return false;
                },
                () -> fallbackTrail.add("import_brand_pack"),
                () -> true,
                () -> fallbackTrail.add("widget_bind"),
                () -> fallbackTrail.add("widget_configure"),
                () -> fallbackTrail.add("export_diagnostics"));

        assertTrue(handledExport);
        assertTrue(fallbackTrail.isEmpty());
        byte[] writtenBytes = safCreatedFileOut.toByteArray();
        assertTrue("Exported backup file must never be 0 bytes", writtenBytes.length > 0);
        assertArrayEquals(expectedBackupBytes, writtenBytes);
        assertEquals(Collections.singletonList("已导出全量配置备份"), toasts);

        // 3. Even if an image-picker callback WAS armed earlier, non-picker request codes (e.g. 4030, 4021)
        // must NOT be swallowed by wearableSection and must preserve the armed picker callback.
        toasts.clear();
        final AtomicInteger pickerCallbackCount = new AtomicInteger(0);
        wearableSection.setPendingCarImageCallbackForTest(uri -> pickerCallbackCount.incrementAndGet());
        assertTrue(wearableSection.hasPendingCarImageCallback());

        assertFalse(wearableSection.onActivityResult(
                ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST, Activity.RESULT_OK, null));
        assertFalse(wearableSection.onActivityResult(
                MainActivity.EXPORT_DIAGNOSTICS_REQUEST, Activity.RESULT_OK, null));
        assertTrue("Armed image callback must survive unrelated activity results",
                wearableSection.hasPendingCarImageCallback());

        // Import config backup (4031) still reaches configBackup while image picker callback is armed
        boolean handledImport = MainActivity.routeActivityResult(
                ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST,
                () -> false,
                () -> wearableSection.onActivityResult(
                        ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST, Activity.RESULT_OK, null),
                () -> configBackup.handleDocumentResult(
                        ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST,
                        Activity.RESULT_OK,
                        true,
                        new ConfigBackupController.StreamOpener<OutputStream>() {
                            @Override
                            public OutputStream open() {
                                throw new AssertionError("Export stream must not open during import");
                            }
                        },
                        new ConfigBackupController.StreamOpener<InputStream>() {
                            @Override
                            public InputStream open() {
                                return new ByteArrayInputStream(writtenBytes);
                            }
                        }),
                () -> false,
                () -> {},
                () -> false,
                () -> {},
                () -> {},
                () -> {});
        assertTrue(handledImport);
        assertEquals(1, importedCalls.get());
        assertTrue(restoredFlag.get());
        assertEquals(Collections.singletonList("已恢复配置备份（BYD）"), toasts);

        // Now when the actual image picker returns (4028), wearableSection handles it once and clears pending state
        assertTrue(wearableSection.onActivityResult(
                WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST, Activity.RESULT_CANCELED, null));
        assertFalse(wearableSection.hasPendingCarImageCallback());
        // A subsequent stray 4028 with no pending session returns false instead of swallowing unconditionally
        assertFalse(wearableSection.onActivityResult(
                WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST, Activity.RESULT_OK, null));

        // 4. Verify remaining MainActivity direct branches (4024, 71, 72, 4021) route without interference
        final List<String> directRouted = new ArrayList<String>();
        for (int directCode : new int[]{
                MainActivity.IMPORT_BRAND_PACK_REQUEST,
                GalaxyWidgets.BIND_REQUEST,
                GalaxyWidgets.CONFIGURE_REQUEST,
                MainActivity.EXPORT_DIAGNOSTICS_REQUEST}) {
            assertTrue(MainActivity.routeActivityResult(
                    directCode,
                    () -> false,
                    () -> wearableSection.onActivityResult(directCode, Activity.RESULT_OK, null),
                    () -> configBackup.onActivityResult(directCode, Activity.RESULT_OK, null),
                    () -> false,
                    () -> directRouted.add("brand_pack"),
                    () -> true,
                    () -> directRouted.add("bind"),
                    () -> directRouted.add("configure"),
                    () -> directRouted.add("diagnostics")));
        }
        assertEquals(Arrays.asList("brand_pack", "bind", "configure", "diagnostics"), directRouted);
    }

    @Test
    public void staticSourceScanVerifiesAllMainActivityCallSitesAreRegisteredAndTestIsPureJava8()
            throws Exception {
        File phoneDir = resolveModuleFile("src/main/java/com/otrong/carcontrol/phone");
        File[] files = phoneDir.listFiles();
        assertTrue("Expected phone source files", files != null && files.length > 0);

        Set<String> allowedActivityResultTokens = new LinkedHashSet<String>(Arrays.asList(
                "BIND_REQUEST",
                "CONFIGURE_REQUEST",
                "EXPORT_DIAGNOSTICS_REQUEST",
                "exportRequestCode",
                "export ? EXPORT_REQUEST : IMPORT_REQUEST",
                "IMPORT_BRAND_PACK_REQUEST",
                "PROBE_BIND_REQUEST",
                "PROBE_CONFIGURE_REQUEST",
                "EXPORT_SNAPSHOT_REQUEST",
                "PICK_CUSTOM_CAR_IMAGE_REQUEST",
                "EXPORT_CONFIG_BACKUP_REQUEST",
                "IMPORT_CONFIG_BACKUP_REQUEST"));

        Set<String> allowedPermissionTokens = new LinkedHashSet<String>(Arrays.asList(
                "BLUETOOTH_REQUEST",
                "bluetoothRequestCode",
                "blueOsBluetoothRequestCode",
                "VOICE_NOTIFICATIONS_REQUEST",
                "voiceNotificationsRequestCode",
                "GALAXY_PROXIMITY_REQUEST",
                "proximityRequestCode",
                "LOCATION_REQUEST",
                "PERMISSION_REQUEST_CODE",
                "CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST",
                "REAR_WEATHER_LOCATION_PERMISSION_REQUEST",
                "WIFI_LOCATION_PERMISSION_REQUEST"));

        Pattern startForResultPattern = Pattern.compile(
                "\\bstartActivityForResult\\s*\\([^;]+?,\\s*([^,\\);]+)(?:,\\s*launchOptions|,\\s*options)?\\s*\\)");
        Pattern widgetConfigureForResultPattern = Pattern.compile(
                "\\bstartAppWidgetConfigureActivityForResult\\s*\\([^;]+?,\\s*0\\s*,\\s*([^,\\);]+),");
        Pattern requestPermPattern = Pattern.compile(
                "\\brequestPermissions\\s*\\([\\s\\S]*?,\\s*([A-Za-z0-9_\\.]+)\\s*\\)\\s*;");

        int verifiedActivityCalls = 0;
        int verifiedPermissionCalls = 0;

        for (File srcFile : files) {
            if (!srcFile.isFile() || !srcFile.getName().endsWith(".java")) {
                continue;
            }
            // ParkingActivity is a standalone Activity with its own 321..323 local request codes.
            if ("ParkingActivity.java".equals(srcFile.getName())) {
                continue;
            }
            String content = readUtf8(srcFile);

            Matcher m1 = startForResultPattern.matcher(content);
            while (m1.find()) {
                String token = m1.group(1).trim();
                assertTrue(
                        "Unregistered startActivityForResult request token '" + token
                                + "' in " + srcFile.getName(),
                        allowedActivityResultTokens.contains(token));
                verifiedActivityCalls++;
            }

            Matcher m2 = widgetConfigureForResultPattern.matcher(content);
            while (m2.find()) {
                String token = m2.group(1).trim();
                assertTrue(
                        "Unregistered startAppWidgetConfigureActivityForResult request token '" + token
                                + "' in " + srcFile.getName(),
                        allowedActivityResultTokens.contains(token));
                verifiedActivityCalls++;
            }

            Matcher m3 = requestPermPattern.matcher(content);
            while (m3.find()) {
                String token = m3.group(1).trim();
                assertTrue(
                        "Unregistered requestPermissions request token '" + token
                                + "' in " + srcFile.getName(),
                        allowedPermissionTokens.contains(token));
                verifiedPermissionCalls++;
            }
        }

        assertTrue("Expected at least 12 verified ActivityResult launch call sites", verifiedActivityCalls >= 12);
        assertTrue("Expected at least 12 verified requestPermissions call sites", verifiedPermissionCalls >= 12);

        // Self-guard: enforce 100% pure Java 8 & zero Robolectric on new production & test files
        List<File> guardedJava8Files = Arrays.asList(
                resolveModuleFile("src/main/java/com/otrong/carcontrol/phone/MainActivityRequestCodes.java"),
                resolveModuleFile("src/test/java/com/otrong/carcontrol/phone/MainActivityRequestCodeCollisionGuardTest.java"));
        String forbiddenFramework = "org.robo" + "lectric";
        String forbiddenJava9Regex = "Files\\.read" + "String\\(|Path\\." + "of\\(|List\\." + "of\\(|Map\\."
                + "of\\(|Set\\." + "of\\(|\\.is" + "Blank\\(|\\bv" + "ar\\s+";
        Pattern java9Pattern = Pattern.compile(forbiddenJava9Regex);
        for (File guarded : guardedJava8Files) {
            String src = readUtf8(guarded);
            assertFalse(guarded.getName() + " must not reference Robolectric", src.contains(forbiddenFramework));
            assertFalse(guarded.getName() + " must remain 100% Java 8 compatible",
                    java9Pattern.matcher(src).find());
        }
    }
}
