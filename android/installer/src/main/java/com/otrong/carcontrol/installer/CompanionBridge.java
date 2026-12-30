package com.otrong.carcontrol.installer;

import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * Bidirectional deep-link parser, Step-0 phone companion readiness evaluator, and Step-4
 * wearable handshake verification launcher connecting {@code 车控安装助手} with {@code 口袋车控}.
 */
final class CompanionBridge {
    static final String EXTRA_TARGET_TAB = "com.otrong.carcontrol.installer.EXTRA_TARGET_TAB";
    static final String TAB_WEARABLE = "wearable";
    static final String TAB_PHONE = "phone";
    static final String EXTRA_WEAR_MODE_HINT = "com.otrong.carcontrol.installer.EXTRA_WEAR_MODE_HINT";
    static final String EXTRA_DETECTED_PROFILE_KEY = "com.otrong.carcontrol.installer.EXTRA_DETECTED_PROFILE_KEY";
    static final String EXTRA_DETECTED_BT_ADDRESS = "com.otrong.carcontrol.installer.EXTRA_DETECTED_BT_ADDRESS";
    static final String EXTRA_DETECTED_BT_NAME = "com.otrong.carcontrol.installer.EXTRA_DETECTED_BT_NAME";
    static final String HINT_VELA = "vela";
    static final String HINT_ANDROID_WATCH = "android_watch";
    static final String HINT_AUTO = "auto";
    static final String EXTRA_FROM_COMPANION = "com.otrong.carcontrol.installer.EXTRA_FROM_COMPANION";
    static final String EXTRA_COMPANION_READY = "com.otrong.carcontrol.installer.EXTRA_COMPANION_READY";
    static final String EXTRA_COMPANION_BRAND = "com.otrong.carcontrol.installer.EXTRA_COMPANION_BRAND";

    static final String EXTRA_VERIFY_WEARABLE = "com.otrong.carcontrol.phone.EXTRA_VERIFY_WEARABLE";
    static final String EXTRA_INSTALLED_WEAR_TARGET = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_TARGET";
    static final String EXTRA_INSTALLED_WEAR_VERSION = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_VERSION";
    static final String EXTRA_INSTALLED_WEAR_DEVICE = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_DEVICE";
    static final String EXTRA_INSTALLED_WEAR_LITE = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_LITE";
    static final String EXTRA_INSTALLED_WEAR_AT_MS = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_AT_MS";
    static final String EXTRA_INSTALLED_WEAR_CHANNEL = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_CHANNEL";
    static final String EXTRA_INSTALLED_WEAR_TAG = "com.otrong.carcontrol.phone.EXTRA_INSTALLED_WEAR_TAG";

    enum TargetTab {
        DEFAULT,
        PHONE,
        WEARABLE
    }

    enum ReadinessState {
        MISSING,
        UPDATE_AVAILABLE,
        NEEDS_VEHICLE_SETUP,
        READY
    }

    record LaunchRequest(TargetTab targetTab,
                         String wearModeHint,
                         boolean fromCompanion,
                         Boolean companionReady,
                         String companionBrand,
                         String detectedProfileKey,
                         String detectedBtAddress,
                         String detectedBtName) {
        LaunchRequest(TargetTab targetTab,
                      String wearModeHint,
                      boolean fromCompanion,
                      Boolean companionReady,
                      String companionBrand) {
            this(targetTab, wearModeHint, fromCompanion, companionReady, companionBrand, "", "", "");
        }
    }

    record PhoneReadiness(ReadinessState state,
                          String installedLabel,
                          String availableVersion,
                          String brandLabel) {}

    private CompanionBridge() {}

    static LaunchRequest parseLaunchIntent(Intent intent) {
        if (intent == null) {
            return new LaunchRequest(TargetTab.DEFAULT, "", false, null, "");
        }
        String tab = intent.getStringExtra(EXTRA_TARGET_TAB);
        String hint = intent.getStringExtra(EXTRA_WEAR_MODE_HINT);
        boolean fromCompanion = intent.getBooleanExtra(EXTRA_FROM_COMPANION, false);
        boolean hasReady = intent.hasExtra(EXTRA_COMPANION_READY);
        boolean ready = hasReady && intent.getBooleanExtra(EXTRA_COMPANION_READY, false);
        String brand = intent.getStringExtra(EXTRA_COMPANION_BRAND);
        String detectedProfile = intent.getStringExtra(EXTRA_DETECTED_PROFILE_KEY);
        String detectedAddress = intent.getStringExtra(EXTRA_DETECTED_BT_ADDRESS);
        String detectedName = intent.getStringExtra(EXTRA_DETECTED_BT_NAME);
        return parseLaunchRequest(
                tab, hint, fromCompanion, hasReady, ready, brand,
                detectedProfile, detectedAddress, detectedName);
    }

    static LaunchRequest parseLaunchRequest(String tabExtra,
                                            String wearModeHint,
                                            boolean fromCompanion,
                                            boolean hasCompanionReady,
                                            boolean companionReady,
                                            String companionBrand) {
        return parseLaunchRequest(
                tabExtra, wearModeHint, fromCompanion, hasCompanionReady, companionReady, companionBrand,
                "", "", "");
    }

    static LaunchRequest parseLaunchRequest(String tabExtra,
                                            String wearModeHint,
                                            boolean fromCompanion,
                                            boolean hasCompanionReady,
                                            boolean companionReady,
                                            String companionBrand,
                                            String detectedProfileKey,
                                            String detectedBtAddress,
                                            String detectedBtName) {
        TargetTab tab = TargetTab.DEFAULT;
        if (TAB_WEARABLE.equalsIgnoreCase(tabExtra == null ? "" : tabExtra.trim())) {
            tab = TargetTab.WEARABLE;
        } else if (TAB_PHONE.equalsIgnoreCase(tabExtra == null ? "" : tabExtra.trim())) {
            tab = TargetTab.PHONE;
        } else if (fromCompanion) {
            tab = TargetTab.WEARABLE;
        }
        String hint = wearModeHint == null ? "" : wearModeHint.trim();
        Boolean ready = hasCompanionReady ? Boolean.valueOf(companionReady) : null;
        String brand = companionBrand == null ? "" : companionBrand.trim();
        String profileKey = detectedProfileKey == null ? "" : detectedProfileKey.trim();
        String btAddress = WearableLog.address(detectedBtAddress);
        String btName = detectedBtName == null ? "" : detectedBtName.trim();
        return new LaunchRequest(tab, hint, fromCompanion, ready, brand, profileKey, btAddress, btName);
    }

    static void consumeLaunchExtras(Intent intent) {
        if (intent == null) return;
        intent.removeExtra(EXTRA_TARGET_TAB);
        intent.removeExtra(EXTRA_WEAR_MODE_HINT);
        intent.removeExtra(EXTRA_FROM_COMPANION);
        intent.removeExtra(EXTRA_DETECTED_PROFILE_KEY);
        intent.removeExtra(EXTRA_DETECTED_BT_ADDRESS);
        intent.removeExtra(EXTRA_DETECTED_BT_NAME);
    }

    static WearableProfile resolveProfileForLaunch(LaunchRequest req,
                                                   WearableProfile currentProfile,
                                                   WearableProfile rememberedRpkProfile) {
        if (req != null && !req.detectedProfileKey().isEmpty()) {
            WearableProfile explicit = WearableProfile.known(req.detectedProfileKey());
            if (explicit != null) {
                return explicit;
            }
        }
        return resolveProfileForHint(
                req == null ? "" : req.wearModeHint(),
                currentProfile,
                rememberedRpkProfile);
    }

    static WearableProfile resolveProfileForHint(String wearModeHint,
                                                 WearableProfile currentProfile,
                                                 WearableProfile rememberedRpkProfile) {
        if (HINT_ANDROID_WATCH.equals(wearModeHint)) {
            if (currentProfile != null && currentProfile.isAndroidWatchApk()) {
                return currentProfile;
            }
            return WearableProfile.WATCH_5;
        }
        if (HINT_VELA.equals(wearModeHint) && currentProfile != null && currentProfile.isAndroidWatchApk()) {
            return rememberedRpkProfile;
        }
        return currentProfile;
    }

    static PhoneReadiness evaluatePhoneReadiness(AppUpdate.Installed installedPhone,
                                                 AppUpdate phoneUpdate,
                                                 Boolean companionReady,
                                                 String companionBrand) {
        if (installedPhone == null) {
            return new PhoneReadiness(ReadinessState.MISSING, "", "", "");
        }
        String brand = companionBrand == null ? "" : companionBrand.trim();
        if (phoneUpdate != null && phoneUpdate.comparison() == AppUpdate.Comparison.UPDATE) {
            return new PhoneReadiness(ReadinessState.UPDATE_AVAILABLE,
                    installedPhone.label(), phoneUpdate.available(), brand);
        }
        if (Boolean.FALSE.equals(companionReady)) {
            return new PhoneReadiness(ReadinessState.NEEDS_VEHICLE_SETUP,
                    installedPhone.label(), "", brand);
        }
        return new PhoneReadiness(ReadinessState.READY, installedPhone.label(), "", brand);
    }

    static String wearTargetHint(InstallTarget target) {
        return target == InstallTarget.WATCH ? HINT_ANDROID_WATCH : HINT_VELA;
    }

    static Intent buildVerifyWearableIntent(PackageManager pm,
                                            String phonePackage,
                                            InstallTarget installedTarget,
                                            String installedVersion,
                                            String deviceLabel) {
        return buildVerifyWearableIntent(
                pm, phonePackage, installedTarget, installedVersion, deviceLabel,
                System.currentTimeMillis(), UpdateChannel.Channel.STABLE, "");
    }

    static Intent buildVerifyWearableIntent(PackageManager pm,
                                            String phonePackage,
                                            InstallTarget installedTarget,
                                            String installedVersion,
                                            String deviceLabel,
                                            long installedAtMs) {
        return buildVerifyWearableIntent(
                pm, phonePackage, installedTarget, installedVersion, deviceLabel,
                installedAtMs, UpdateChannel.Channel.STABLE, "");
    }

    static Intent buildVerifyWearableIntent(PackageManager pm,
                                            String phonePackage,
                                            InstallTarget installedTarget,
                                            String installedVersion,
                                            String deviceLabel,
                                            long installedAtMs,
                                            UpdateChannel.Channel channel,
                                            String releaseTag) {
        if (pm == null || phonePackage == null || phonePackage.isEmpty()) return null;
        Intent launch = pm.getLaunchIntentForPackage(phonePackage);
        if (launch == null) return null;
        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        launch.putExtra(EXTRA_VERIFY_WEARABLE, true);
        launch.putExtra(EXTRA_INSTALLED_WEAR_TARGET, wearTargetHint(installedTarget));
        launch.putExtra(EXTRA_INSTALLED_WEAR_VERSION, installedVersion == null ? "" : installedVersion.trim());
        launch.putExtra(EXTRA_INSTALLED_WEAR_DEVICE, deviceLabel == null ? "" : deviceLabel.trim());
        launch.putExtra(EXTRA_INSTALLED_WEAR_LITE, installedTarget == InstallTarget.BAND_LITE);
        if (installedAtMs > 0) {
            launch.putExtra(EXTRA_INSTALLED_WEAR_AT_MS, installedAtMs);
        }
        UpdateChannel.Channel resolvedChannel = channel == null ? UpdateChannel.Channel.STABLE : channel;
        launch.putExtra(EXTRA_INSTALLED_WEAR_CHANNEL, resolvedChannel.key);
        if (releaseTag != null && !releaseTag.trim().isEmpty()) {
            launch.putExtra(EXTRA_INSTALLED_WEAR_TAG, releaseTag.trim());
        }
        return launch;
    }
}
