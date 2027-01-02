package com.otrong.carcontrol.phone;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.util.function.Consumer;

/**
 * Registers Pocket Car Control's clean-room MAML rear-screen widget package into Xiaomi HyperOS
 * {@code com.miui.personalassistant} ({@code BackScreenDetailActivity}) so owners can add it to the
 * native rear-screen {@code "我的应用"} card deck in a single tap without ongoing notifications.
 *
 * <p>Uses {@code android:extractNativeLibs="true"} so Android {@code PackageManager} extracts the
 * bundled MAML archive ({@code libpocketrear.so}), card icon ({@code libpocketrear_icon.so}), and
 * light/dark previews into {@link ApplicationInfo#nativeLibraryDir} with world-readable {@code 0755}
 * permissions, and uses a deterministic stable {@link #RESOURCE_ID} across app upgrades so updates
 * refresh cleanly in-place without creating duplicate orphaned card entries.
 */
final class XiaomiRearAppCardInstaller {

    static final String PERSONAL_ASSISTANT_PKG = "com.miui.personalassistant";
    static final String BACK_SCREEN_DETAIL_ACTIVITY =
            "com.miui.personalassistant.backscreen.detail.view.BackScreenDetailActivity";

    /**
     * Deterministic resource identifier (intentionally NOT hashing {@code nativeLibraryDir}, which
     * Android randomizes on every APK upgrade under {@code /data/app/~~<random>/}).
     */
    static final String RESOURCE_ID = "bs_otrong_pocket_car";

    static final String LIB_MAML_PACKAGE = "libpocketrear.so";
    static final String LIB_CARD_ICON = "libpocketrear_icon.so";
    static final String LIB_PREVIEW_LIGHT = "libpocketrear_preview_light.so";
    static final String LIB_PREVIEW_DARK = "libpocketrear_preview_dark.so";

    static final String EXTRA_ENTRY_SOURCE = "extra_entry_source";
    static final String EXTRA_RESOURCE_ID = "extra_resource_id";
    static final String EXTRA_REARSCREEN_PATH = "extra_rearscreen_path";
    static final String EXTRA_PACKAGE_NAME = "extra_package_name";
    static final String EXTRA_APP_NAME_MAP = "extra_app_name_map";
    static final String EXTRA_DESCRIPTION_MAP = "extra_description_map";
    static final String EXTRA_APP_ICON = "extra_app_icon";
    static final String EXTRA_PREVIEW_LIGHT = "extra_preview_light";
    static final String EXTRA_PREVIEW_DARK = "extra_preview_dark";
    static final String EXTRA_IS_PRESET = "extra_is_preset";
    static final String EXTRA_BIND_APP_VERSION = "extra_bind_app_version";

    static final String ENTRY_SOURCE_STORE = "source_store";
    static final String APP_NAME_MAP_JSON = "{\"zh_CN\":\"口袋车控\"}";
    static final String DESCRIPTION_MAP_JSON = "{\"zh_CN\":\"多品牌背屏车控、多车切换与后摄刷脸卡片\"}";

    static final String KEY_REGISTERED_CARD_VERSION = "rear.system_card.registered_vc";
    static final String KEY_REGISTERED_MAML_REVISION = "rear.system_card.registered_maml_rev";
    static final int CURRENT_MAML_TEMPLATE_REVISION = 3;

    record AssetInspection(
            boolean ready,
            File mamlFile,
            File iconFile,
            File previewLightFile,
            File previewDarkFile,
            String missingReason) {}

    private XiaomiRearAppCardInstaller() {}

    static AssetInspection inspectExtractedAssets(File nativeLibDir) {
        if (nativeLibDir == null || !nativeLibDir.isDirectory()) {
            return new AssetInspection(false, null, null, null, null, "未找到应用原生资源解压目录");
        }
        File maml = new File(nativeLibDir, LIB_MAML_PACKAGE);
        File icon = new File(nativeLibDir, LIB_CARD_ICON);
        File prevLight = new File(nativeLibDir, LIB_PREVIEW_LIGHT);
        File prevDark = new File(nativeLibDir, LIB_PREVIEW_DARK);
        if (!isReadableNonEmptyFile(maml)) {
            return new AssetInspection(false, maml, icon, prevLight, prevDark, "背屏模板资源未就绪");
        }
        if (!isReadableNonEmptyFile(icon)) {
            return new AssetInspection(false, maml, icon, prevLight, prevDark, "背屏卡片图标资源未就绪");
        }
        if (!isReadableNonEmptyFile(prevLight) || !isReadableNonEmptyFile(prevDark)) {
            return new AssetInspection(false, maml, icon, prevLight, prevDark, "背屏卡片预览图资源未就绪");
        }
        return new AssetInspection(true, maml, icon, prevLight, prevDark, "");
    }

    private static boolean isReadableNonEmptyFile(File f) {
        return f != null && f.isFile() && f.canRead() && f.length() > 32L;
    }

    static Intent buildRegistrationIntent(
            String packageName,
            int versionCode,
            AssetInspection assets) {
        if (assets == null || !assets.ready()) {
            throw new IllegalArgumentException("Extracted rear-screen card assets are not ready");
        }
        String safePkg = (packageName == null || packageName.trim().isEmpty())
                ? "com.otrong.carcontrol.phone"
                : packageName.trim();
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(PERSONAL_ASSISTANT_PKG, BACK_SCREEN_DETAIL_ACTIVITY));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(EXTRA_ENTRY_SOURCE, ENTRY_SOURCE_STORE);
        intent.putExtra(EXTRA_RESOURCE_ID, RESOURCE_ID);
        intent.putExtra(EXTRA_REARSCREEN_PATH, assets.mamlFile().getAbsolutePath());
        intent.putExtra(EXTRA_PACKAGE_NAME, safePkg);
        intent.putExtra(EXTRA_APP_NAME_MAP, APP_NAME_MAP_JSON);
        intent.putExtra(EXTRA_DESCRIPTION_MAP, DESCRIPTION_MAP_JSON);
        intent.putExtra(EXTRA_APP_ICON, assets.iconFile().getAbsolutePath());
        intent.putExtra(EXTRA_PREVIEW_LIGHT, assets.previewLightFile().getAbsolutePath());
        intent.putExtra(EXTRA_PREVIEW_DARK, assets.previewDarkFile().getAbsolutePath());
        intent.putExtra(EXTRA_IS_PRESET, true);
        intent.putExtra(EXTRA_BIND_APP_VERSION, Math.max(1, versionCode));
        return intent;
    }

    static boolean hasRegisteredSystemCard(SharedPreferences rearPrefs) {
        return rearPrefs != null && rearPrefs.getInt(KEY_REGISTERED_CARD_VERSION, 0) > 0;
    }

    static boolean needsSystemCardTemplateRefresh(SharedPreferences rearPrefs) {
        return hasRegisteredSystemCard(rearPrefs)
                && rearPrefs.getInt(KEY_REGISTERED_MAML_REVISION, 0) < CURRENT_MAML_TEMPLATE_REVISION;
    }

    static void recordRegistrationLaunched(SharedPreferences rearPrefs, int versionCode) {
        if (rearPrefs != null) {
            rearPrefs.edit()
                    .putInt(KEY_REGISTERED_CARD_VERSION, Math.max(1, versionCode))
                    .putInt(KEY_REGISTERED_MAML_REVISION, CURRENT_MAML_TEMPLATE_REVISION)
                    .apply();
        }
    }

    static String formatInstallButtonLabel(SharedPreferences rearPrefs) {
        if (needsSystemCardTemplateRefresh(rearPrefs)) {
            return "升级背屏应用卡模板（必点）";
        }
        return hasRegisteredSystemCard(rearPrefs)
                ? "更新/重添背屏应用卡"
                : "添加至背屏「我的应用」";
    }

    static boolean launchSystemCardRegistration(
            Context context,
            SharedPreferences rearPrefs,
            Consumer<String> toast) {
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        if (context == null) {
            return false;
        }
        ApplicationInfo appInfo = context.getApplicationInfo();
        File nativeDir = (appInfo == null || appInfo.nativeLibraryDir == null)
                ? null
                : new File(appInfo.nativeLibraryDir);
        AssetInspection assets = inspectExtractedAssets(nativeDir);
        if (!assets.ready()) {
            safeToast.accept("背屏卡片模板资源未解压就绪（" + assets.missingReason() + "），请重新覆盖安装应用");
            return false;
        }
        Intent regIntent = buildRegistrationIntent(
                context.getPackageName(),
                BuildConfig.VERSION_CODE,
                assets);
        try {
            context.startActivity(regIntent);
            recordRegistrationLaunched(rearPrefs, BuildConfig.VERSION_CODE);
            safeToast.accept("请在弹出的系统背屏详情页点击「添加」，即可加入背屏应用卡列表");
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            safeToast.accept("当前系统智能助理暂不支持背屏应用卡详情页，请升级澎湃智能助理与背屏中心");
            return false;
        }
    }
}
