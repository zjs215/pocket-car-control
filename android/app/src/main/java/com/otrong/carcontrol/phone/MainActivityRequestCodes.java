package com.otrong.carcontrol.phone;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Centralized request-code contract for {@link MainActivity} across all hosted controllers and
 * dialogs ({@code startActivityForResult}, {@code startAppWidgetConfigureActivityForResult}, and
 * {@code requestPermissions}).
 *
 * <h3>71..79 range (AppWidget host &amp; core runtime permissions)</h3>
 * <ul>
 *   <li>{@code 71} — {@link #WIDGET_BIND_REQUEST} ({@link GalaxyWidgets#BIND_REQUEST})</li>
 *   <li>{@code 72} — {@link #WIDGET_CONFIGURE_REQUEST} ({@link GalaxyWidgets#CONFIGURE_REQUEST})</li>
 *   <li>{@code 73} — {@link #WEAR_BLUETOOTH_PERMISSION_REQUEST} ({@link MainActivity#BLUETOOTH_REQUEST})</li>
 *   <li>{@code 74} — {@link #VOICE_NOTIFICATIONS_PERMISSION_REQUEST} ({@link MainActivity#VOICE_NOTIFICATIONS_REQUEST})</li>
 *   <li>{@code 75} — unassigned / available</li>
 *   <li>{@code 76} — {@link #PROXIMITY_KEY_PERMISSION_REQUEST} ({@link MainActivity#GALAXY_PROXIMITY_REQUEST})</li>
 *   <li>{@code 77} — {@link #PROXIMITY_LOCATION_PERMISSION_REQUEST} ({@link GalaxyUnlockProfileDialogs#LOCATION_REQUEST})</li>
 *   <li>{@code 78} — {@link #BLUEOS_BLUETOOTH_PERMISSION_REQUEST} ({@link MainActivity#BLUEOS_BLUETOOTH_REQUEST})</li>
 *   <li>{@code 79} — unassigned / available</li>
 * </ul>
 *
 * <h3>4021..4031 range (SAF document I/O, probe sandbox, custom car image &amp; config backup)</h3>
 * <ul>
 *   <li>{@code 4021} — {@link #EXPORT_DIAGNOSTICS_REQUEST} ({@link MainActivity#EXPORT_DIAGNOSTICS_REQUEST})</li>
 *   <li>{@code 4022} — {@link #LEDGER_IMPORT_CSV_REQUEST} ({@link LedgerScreen#IMPORT_REQUEST})</li>
 *   <li>{@code 4023} — {@link #LEDGER_EXPORT_CSV_REQUEST} ({@link LedgerScreen#EXPORT_REQUEST})</li>
 *   <li>{@code 4024} — {@link #IMPORT_BRAND_PACK_REQUEST} ({@link MainActivity#IMPORT_BRAND_PACK_REQUEST})</li>
 *   <li>{@code 4025} — {@link #PROBE_BIND_REQUEST} ({@link WidgetProbeSandbox#PROBE_BIND_REQUEST})</li>
 *   <li>{@code 4026} — {@link #PROBE_CONFIGURE_REQUEST} ({@link WidgetProbeSandbox#PROBE_CONFIGURE_REQUEST})</li>
 *   <li>{@code 4027} — {@link #PROBE_EXPORT_SNAPSHOT_REQUEST} ({@link WidgetProbeSandbox#EXPORT_SNAPSHOT_REQUEST})</li>
 *   <li>{@code 4028} — {@link #PICK_CUSTOM_CAR_IMAGE_REQUEST} ({@link WearableSectionController#PICK_CUSTOM_CAR_IMAGE_REQUEST})</li>
 *   <li>{@code 4029} — retired / reserved (formerly legacy config-backup import code; left unused to avoid ambiguity)</li>
 *   <li>{@code 4030} — {@link #EXPORT_CONFIG_BACKUP_REQUEST} ({@link ConfigBackupController#EXPORT_CONFIG_BACKUP_REQUEST})</li>
 *   <li>{@code 4031} — {@link #IMPORT_CONFIG_BACKUP_REQUEST} ({@link ConfigBackupController#IMPORT_CONFIG_BACKUP_REQUEST})</li>
 * </ul>
 *
 * <h3>4100+ &amp; 7600+ auxiliary runtime permission requests hosted on {@link MainActivity}</h3>
 * <ul>
 *   <li>{@code 4104} — {@link #SMART_ALERTS_PERMISSION_REQUEST} ({@link SmartVehicleAlerts#PERMISSION_REQUEST_CODE})</li>
 *   <li>{@code 4105} — {@link #CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST} ({@link VehicleGarageController#CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST})</li>
 *   <li>{@code 7623} — {@link #TRIP_WIFI_LOCATION_PERMISSION_REQUEST} ({@link TripSettings#WIFI_LOCATION_PERMISSION_REQUEST})</li>
 * </ul>
 */
final class MainActivityRequestCodes {
    // --- 71..79: Widget host & core runtime permissions ---
    static final int WIDGET_BIND_REQUEST = 71;
    static final int WIDGET_CONFIGURE_REQUEST = 72;
    static final int WEAR_BLUETOOTH_PERMISSION_REQUEST = 73;
    static final int VOICE_NOTIFICATIONS_PERMISSION_REQUEST = 74;
    static final int PROXIMITY_KEY_PERMISSION_REQUEST = 76;
    static final int PROXIMITY_LOCATION_PERMISSION_REQUEST = 77;
    static final int BLUEOS_BLUETOOTH_PERMISSION_REQUEST = 78;

    // --- 4021..4031: SAF document I/O, probe sandbox, image picker & config backup ---
    static final int EXPORT_DIAGNOSTICS_REQUEST = 4021;
    static final int LEDGER_IMPORT_CSV_REQUEST = 4022;
    static final int LEDGER_EXPORT_CSV_REQUEST = 4023;
    static final int IMPORT_BRAND_PACK_REQUEST = 4024;
    static final int PROBE_BIND_REQUEST = 4025;
    static final int PROBE_CONFIGURE_REQUEST = 4026;
    static final int PROBE_EXPORT_SNAPSHOT_REQUEST = 4027;
    static final int PICK_CUSTOM_CAR_IMAGE_REQUEST = 4028;
    // 4029 is intentionally retired/reserved to keep config-backup export/import paired at 4030/4031.
    static final int EXPORT_CONFIG_BACKUP_REQUEST = 4030;
    static final int IMPORT_CONFIG_BACKUP_REQUEST = 4031;

    // --- Auxiliary permission request codes hosted on MainActivity ---
    static final int SMART_ALERTS_PERMISSION_REQUEST = 4104;
    static final int CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST = 4105;
    static final int REAR_WEATHER_LOCATION_PERMISSION_REQUEST = 4106;
    static final int TRIP_WIFI_LOCATION_PERMISSION_REQUEST = 7623;

    private MainActivityRequestCodes() {}

    /**
     * Returns all {@code startActivityForResult} / {@code startAppWidgetConfigureActivityForResult}
     * request codes dispatched through {@link MainActivity#onActivityResult}.
     */
    static Map<String, Integer> activityResultRegistrations() {
        Map<String, Integer> codes = new LinkedHashMap<>();
        codes.put("GalaxyWidgets.BIND_REQUEST", GalaxyWidgets.BIND_REQUEST);
        codes.put("GalaxyWidgets.CONFIGURE_REQUEST", GalaxyWidgets.CONFIGURE_REQUEST);
        codes.put("MainActivity.EXPORT_DIAGNOSTICS_REQUEST", MainActivity.EXPORT_DIAGNOSTICS_REQUEST);
        codes.put("LedgerScreen.IMPORT_REQUEST", LedgerScreen.IMPORT_REQUEST);
        codes.put("LedgerScreen.EXPORT_REQUEST", LedgerScreen.EXPORT_REQUEST);
        codes.put("MainActivity.IMPORT_BRAND_PACK_REQUEST", MainActivity.IMPORT_BRAND_PACK_REQUEST);
        codes.put("WidgetProbeSandbox.PROBE_BIND_REQUEST", WidgetProbeSandbox.PROBE_BIND_REQUEST);
        codes.put("WidgetProbeSandbox.PROBE_CONFIGURE_REQUEST", WidgetProbeSandbox.PROBE_CONFIGURE_REQUEST);
        codes.put("WidgetProbeSandbox.EXPORT_SNAPSHOT_REQUEST", WidgetProbeSandbox.EXPORT_SNAPSHOT_REQUEST);
        codes.put("WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST",
                WearableSectionController.PICK_CUSTOM_CAR_IMAGE_REQUEST);
        codes.put("ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST",
                ConfigBackupController.EXPORT_CONFIG_BACKUP_REQUEST);
        codes.put("ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST",
                ConfigBackupController.IMPORT_CONFIG_BACKUP_REQUEST);
        return Collections.unmodifiableMap(codes);
    }

    /**
     * Returns all {@code requestPermissions} request codes initiated on {@link MainActivity} and
     * routed through {@link MainActivity#onRequestPermissionsResult}.
     */
    static Map<String, Integer> permissionRequestRegistrations() {
        Map<String, Integer> codes = new LinkedHashMap<>();
        codes.put("MainActivity.BLUETOOTH_REQUEST", MainActivity.BLUETOOTH_REQUEST);
        codes.put("MainActivity.VOICE_NOTIFICATIONS_REQUEST", MainActivity.VOICE_NOTIFICATIONS_REQUEST);
        codes.put("MainActivity.GALAXY_PROXIMITY_REQUEST", MainActivity.GALAXY_PROXIMITY_REQUEST);
        codes.put("GalaxyUnlockProfileDialogs.LOCATION_REQUEST", GalaxyUnlockProfileDialogs.LOCATION_REQUEST);
        codes.put("MainActivity.BLUEOS_BLUETOOTH_REQUEST", MainActivity.BLUEOS_BLUETOOTH_REQUEST);
        codes.put("SmartVehicleAlerts.PERMISSION_REQUEST_CODE", SmartVehicleAlerts.PERMISSION_REQUEST_CODE);
        codes.put("VehicleGarageController.CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST",
                VehicleGarageController.CAR_AUDIO_BLUETOOTH_PERMISSION_REQUEST);
        codes.put("XiaomiRearStagePageView.REAR_WEATHER_LOCATION_PERMISSION_REQUEST",
                XiaomiRearStagePageView.REAR_WEATHER_LOCATION_PERMISSION_REQUEST);
        codes.put("TripSettings.WIFI_LOCATION_PERMISSION_REQUEST",
                TripSettings.WIFI_LOCATION_PERMISSION_REQUEST);
        return Collections.unmodifiableMap(codes);
    }
}
