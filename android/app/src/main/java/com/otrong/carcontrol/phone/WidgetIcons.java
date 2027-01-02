package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

final class WidgetIcons {
    record Match(CarAction action, String lockState, ControlDirection direction, String variantLabel) {
        Match(CarAction action, String lockState) {
            this(action, lockState, null, "");
        }

        Match(CarAction action, String lockState, ControlDirection direction) {
            this(action, lockState, direction, "");
        }

        Match {
            variantLabel = variantLabel == null ? "" : variantLabel;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Match other)) return false;
            return action == other.action
                    && Objects.equals(lockState, other.lockState)
                    && direction == other.direction;
        }

        @Override
        public int hashCode() {
            return Objects.hash(action, lockState, direction);
        }
    }

    private record Icon(Bitmap bitmap, Match match, boolean vector) {}
    private record Catalog(String version, int density, int nightMode, int width, int height, List<Icon> icons) {
        Catalog(String version, int density, int nightMode, List<Icon> icons) {
            this(version, density, nightMode, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE, icons);
        }
    }

    static final int DEFAULT_RENDER_SIZE = 48;
    static final int MIN_NATIVE_RENDER_SIZE = 16;
    static final int MAX_NATIVE_RENDER_SIZE = 192;
    private static final int MAX_CACHED_SIZES_PER_RESOURCES = 4;
    private static final Match DISABLED = new Match(null, "");
    private static final int DIGEST_ALPHA_MAX_DISTANCE = 24;
    private static final int DIGEST_DHASH_MAX_DISTANCE = 10;
    private static final int DIGEST_ALPHA_MIN_MARGIN = 24;
    private static final Map<String, Match> CHANGAN_TRAD_4X2_DIGEST16 = Map.of(
            "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103",
            new Match(CarAction.LOCK, "", ControlDirection.LOCK),
            "000000003c004200c300c30087fe0c030c630c630c030c030c0307fe00000000:2050889036341000",
            new Match(CarAction.UNLOCK, ""),
            "0000000007e004300c300c6004c007fc7e66426243c26146226c1e3800000000:0816321714cc5100",
            new Match(CarAction.CLIMATE_TOGGLE, ""),
            "0000000000001e6072c0c200823882fc828f828dc2cf627c3e18040000000000:0016d49195d51100",
            new Match(CarAction.FIND, ""));
    private static final Map<String, Match> FORTHING_4X2_DIGEST16 = Map.of(
            "018007e00e700c300c300c303ffc7ffe7ffe7ffe7ffe7ffe7ffe7ffe7ffe3ffc:0e32333313131303",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "000000003f807fe00078001c0006018603c607e63ffe7ffc03c0018000000000:000e030c0c0f0c00",
            new Match(CarAction.TRUNK, ""),
            "008001e001f001f03ff07ff07ff0fffe7fff0ffe0ffe0ffc0f800f8007800100:06063737131b1808",
            new Match(CarAction.CLIMATE, ""),
            "0000038007980f8c7fa6ffb6ff9aff9bff9bff9affb67fa60f8c079803900000:0a191a1a1a1a190a",
            new Match(CarAction.FIND, ""));
    private static final Map<String, Match> HONDACONNECT_MIDDLE_DIGEST16 = Map.of(
            "000001c001e001b03f90239067f07ffc3ffe0ffe0ffc0ff80f80078003000000:040a4a97131b1808",
            new Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
            "000001c011e039b03f903f906ff07ffc3ffe0ffe0ffc0ff80fb8079003000000:042a3a871b131b08",
            new Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
            "0000000000001cfc3c840084009c38bc78fc00fc00fc3cfc3cfc000000000000:0021296963272700",
            new Match(CarAction.FIND, "", null, "闪灯"),
            "00000000002003103f183148276c2f2c3f2c3f6c3f483f180310002000000000:000b6d1d1d1d0b00",
            new Match(CarAction.FIND, "", null, "鸣笛"));
    private static final Map<String, Match> FENGYUNXING_4X2_DIGEST16 = Map.of(
            "0000000007e00c200c200c201ff8300c200c218c218c200c200c3ff800000000:0016322349494100",
            new Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
            "00000000003e003e002300201ff8300c200c218c218c200c200c3ff800000000:000206454d4d4100",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "000000000f80098009bc0de405843ffc3ffc21a027b03d90019001f000000000:1828290c4f4a0a04",
            new Match(CarAction.CLIMATE, "", ControlDirection.OPEN),
            "00000000018005a00db01198300c200c2004200c300c10180c3007e000000000:002a2b4141611308",
            new Match(CarAction.CLIMATE, "", ControlDirection.CLOSE));
    private static final Map<String, Match> MERCEDES_LARGE_DIGEST16 = Map.of(
            "0000000003e00ff00ff80c180ff00ff80ff80ff80ff80ff80ff807f000000000:0016320f13160600",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "000000000000000003fc07fe1ffe3ffe7ffe3ffe3ffe3ffe1ffe000000000000:0003192301010300",
            new Match(CarAction.WINDOW_OPEN, ""),
            "0000000000800df87ffc7dfe7fff7fff7fff7fff7fff7dfe7ffc78f000000000:0027636121276700",
            new Match(CarAction.FIND, "", null, "闪灯"),
            "000000000000000000008000e000ffffffffffffec06c7fe03fc000000000000:000080e0b1910000",
            new Match(CarAction.FIND, "", null, "鸣笛"));
    private static final Map<String, Match> QIANKUN_4X4_DIGEST16 = Map.of(
            "000003c00660042004200ff83ffc300c300c318c318c300c300c300c1ff80000:0000000000000000",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "000000000ef01fd8330c230c23fc33f81ff83fcc30c430cc1be80e7000000000:0000000000000000",
            new Match(CarAction.CLIMATE, ""),
            "0000000007fc0c06185a30b260027ffe40024002400240027ffe3ffc00000000:0000000000000000",
            new Match(CarAction.WINDOW_OPEN, ""),
            "000000000008003c01e41f043c04240424043c041f8406e4023c020800000000:0000000000000000",
            new Match(CarAction.FIND, ""));
    private static final Map<String, Match> NINEBOT_MIDDLE_DIGEST16 = Map.of(
            "0000000003c00240066006600ff01818100813c813c8100810080ff000000000:000416176d4d2300",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "00000000030007000d700a60161014081c08180c07e00ff80ff807e000000000:000b335331030300",
            new Match(CarAction.TRUNK, ""),
            "00000000000007801fce305c6440465e465e6440305c1fce0780000000000000:000c75d5d5650c00",
            new Match(CarAction.FIND, ""));
    static final String NIU_4X2_SOLID_CIRCLE_ALPHA =
            "0ff01ff83ffc7ffeffffffffffffffffffffffffffffffff7ffe3ffc1ff80ff0";
    /**
     * Empirically verified NIU 5.22.2 {@code app_widget_info_comm_4x2} icon digest table (FB-261229-LDUV).
     * Only slots with hard text/icon evidence ({@code ivCall} backed by {@code tvCall="寻车"}) are included;
     * unconfirmed {@code rlPower} ({@code <CN:3>}) and {@code rlCushion} ({@code <CN:2>}) are intentionally excluded.
     */
    private static final Map<String, Match> NIU_4X2_DIGEST16 = Collections.singletonMap(
            NIU_4X2_SOLID_CIRCLE_ALPHA + ":0f03714c68653b0f",
            new Match(CarAction.FIND, ""));
    private static final Match NIO_CLOSED_PADLOCK_MATCH =
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK);
    private static final List<String> NIO_LAYOUT_A_CLOSED_LOCK_DIGEST16 = java.util.Arrays.asList(
            "0000018007e004200c303fbc3f9c2004218423c42184218420043ffc3ffc0000:0c163b494c4c4901",
            "0000018007e004200c303ffc3f9c200421c423c42184218420043ffc3ffc0000:0c162b494c4c4901");
    private static final Map<String, Match> YADEA_VEHICLE_DIGEST16 = Map.of(
            "000003c007e006600c300c301ff83ffc300c300c300c300c300c3ffc1ff80000:0c16123361616103",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "0000007800fc008c018601843ff07ff8601860186018601860187ff83ff00000:03050d4b43434306",
            new Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK),
            "000000000006001e003e3fe6ff86c006fe06ffc6c6f67e3e780e000400000000:0001029c9c926100",
            new Match(CarAction.FIND, ""));
    private static final Map<String, Match> FREELANDER_4X2_DIGEST16 = Map.of(
            "00000000000003c00660042004200ff010081188118810080fd0000000000000:000c161329290b00",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff:01182b1716120401",
            new Match(CarAction.CLIMATE, "", ControlDirection.CLOSE),
            "0000000000000180024004481c68106810681c68064802400180000000000000:000c157777150c00",
            new Match(CarAction.FIND, ""),
            "00000000000007f809c003c00dc0080019c012400e20025801c0000000000000:00072c2424170c00",
            new Match(CarAction.TRUNK, "", ControlDirection.OPEN));
    static final Match XPENG_BLE_START_MATCH = new Match(CarAction.ENGINE, "");
    static final String XPENG_BLE_START_JVL7_DIGEST16 =
            "000000600030017807e804600c200c6006c00380018001000180008000000000:0000000000000000";
    static final String XPENG_BLE_START_APK_DAY_DIGEST16 =
            "000000600030017807f804600c200c6006c00380018001000180008000000000:0000000000000000";
    static final String XPENG_BLE_START_APK_NIGHT_DIGEST16 =
            "00000030003003f8066004200420066003c0018001c0018001c0000000000000:020b17160c0c0c00";
    private static final Map<String, Match> WULING_V2_ACTIVE_WHITE_DIGEST16 = Collections.singletonMap(
            "018007e004000c000fe00e701818300c318c318c318c318c18081c380ff003c0:0e3637614d693306",
            new Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK));
    private static final Map<String, Match> WULING_V2_COOL_BADGE_DIGEST16 = createWulingV2CoolBadgeDigest16();
    private static final Map<String, Match> WULING_V3_HEAT_BADGE_DIGEST16 = createWulingV3HeatBadgeDigest16();
    private static final Map<String, Match> WULING_V2_DIGEST16 = createWulingV2Digest16();

    private static Map<String, Match> createWulingV2CoolBadgeDigest16() {
        Map<String, Match> map = new LinkedHashMap<>();
        Match coolOpen = new Match(CarAction.COOL, "", ControlDirection.OPEN);
        map.put("07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0:0f0331707031030f", coolOpen);
        map.put("07e01ff83ffc7ffe7fffffffffffffffffffffffffff7fff7ffe3ffc1ff80ff0:0f0331707031030f", coolOpen);
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, Match> createWulingV3HeatBadgeDigest16() {
        Map<String, Match> map = new LinkedHashMap<>();
        Match heatOpen = new Match(CarAction.HEAT, "", ControlDirection.OPEN);
        map.put("07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7fff7ffe3ffc1ff807f0:0f0331786831030f", heatOpen);
        map.put("07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7fff7ffe3ffc1ff807f0:0f0331706831030f", heatOpen);
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, Match> createWulingV2Digest16() {
        Map<String, Match> map = new LinkedHashMap<>();
        Match lockUnlock = new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK);
        map.put("018007e004200c300ff00e701818300c318c318c318c318c10081c380ff003c0:0e3233614d493106", lockUnlock);
        map.put("018007e004200c300ff00e701818300c318c318c318c318c10081c380ff003c0:0e3233614d49310e", lockUnlock);
        map.put("0008001c3f1c03d600fc003000181c180008030c0f8c08cc08d838f00f800300:010a0121192d271c",
                new Match(CarAction.TRUNK, "", ControlDirection.OPEN));
        map.put("01f807fc0c0c184c1b4c310c300c3ffc3ffc280c280c600c600c600c3ffc3ff8:01356d4161614143",
                new Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN));
        map.put("03c007e01ff8318c318c20046006781ffbdff9dfd00bc003cff3dffb781e2004:062d4d6069e0a261",
                new Match(CarAction.ENGINE, ""));
        map.put("018003c003e007e00f700e701c381c3c381c780e700effff7ffe00000ff007f0:0c0e173321610106",
                new Match(CarAction.FIND, ""));
        return Collections.unmodifiableMap(map);
    }

    private static final Map<String, Match> XPENG_WIDE_V2_DIGEST16 = createXpengWideV2Digest16();

    private static Map<String, Match> createXpengWideV2Digest16() {
        Map<String, Match> map = new LinkedHashMap<>();
        map.put("000000000000007000d8008800800ff00810099009900ff00ff0000000000000:0002050e2a2a0600",
                new Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK));
        map.put("000000000000018003c0024002400ff00810099009900ff00ff0000000000000:000814162a2a0600",
                new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK));
        map.put(XPENG_BLE_START_JVL7_DIGEST16, XPENG_BLE_START_MATCH);
        map.put(XPENG_BLE_START_APK_DAY_DIGEST16, XPENG_BLE_START_MATCH);
        map.put(XPENG_BLE_START_APK_NIGHT_DIGEST16, XPENG_BLE_START_MATCH);
        return Collections.unmodifiableMap(map);
    }
    private static final String JINJIAN_DARK_CIRCLE_ALPHA =
            "07e01ff83ffc7ffe7ffeffffffffffffffffffffffff7ffe7ffe3ffc1ff807e0";
    private static final String JINJIAN_LIGHT_CIRCLE_ALPHA =
            "03c00ff01ff83ffc7ffe7ffeffffffffffffffff7ffe7ffe3ffc3ffc0ff003c0";
    private static final Map<String, Match> JINJIAN_4X2_DIGEST16 = Map.of(
            JINJIAN_DARK_CIRCLE_ALPHA + ":0f030d0a120d030f",
            new Match(CarAction.ENGINE, ""),
            JINJIAN_LIGHT_CIRCLE_ALPHA + ":0f0131685461030f",
            new Match(CarAction.LOCK, WidgetTree.LOCKED, ControlDirection.UNLOCK),
            JINJIAN_LIGHT_CIRCLE_ALPHA + ":0f0111545075030f",
            new Match(CarAction.FIND, ""),
            JINJIAN_LIGHT_CIRCLE_ALPHA + ":0f0111686421030f",
            new Match(CarAction.TRUNK, ""));

    private final BrandConfig config;
    WidgetIcons(BrandConfig config) { this.config = config; }

    private final Map<Resources, Catalog> catalogs = new WeakHashMap<>();
    private final Map<Resources, Map<Long, Catalog>> renderedCatalogs = new WeakHashMap<>();

    Match identify(ImageView image, String version) {
        return identify(image, version, false);
    }

    Match identify(ImageView image, String version, boolean activeSlotView) {
        Drawable drawable = image.getDrawable();
        if (drawable == null) return null;
        Resources resources = image.getResources();
        int density = resources.getDisplayMetrics().densityDpi;
        int nightMode = resources.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (config.ownerButtons != null) {
            Catalog catalog = catalogs.get(resources);
            if (catalog == null || !Objects.equals(catalog.version(), version)
                    || catalog.density() != density || catalog.nightMode() != nightMode) {
                catalog = new Catalog(version, density, nightMode, load(resources));
                catalogs.put(resources, catalog);
            }
            return matchRendered(drawable, catalog, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE, false, false, false);
        }
        BrandPackDsl.Spec dsl = config.pack != null ? config.pack.dsl() : BrandPackDsl.Spec.DEFAULT_SCHEMA1;
        boolean ignoreTint = dsl.iconMatching().ignoreTintColor();
        boolean hasRealIconPrefix = config.iconPrefix != null
                && !BrandPackDsl.SYNTHETIC_NO_ICON_PREFIX.equals(config.iconPrefix);
        if (!hasRealIconPrefix && dsl.digest16Table().isEmpty() && dsl.supplementalRules().isEmpty()) {
            return null;
        }
        if (hasRealIconPrefix && !ignoreTint && drawable instanceof BitmapDrawable bitmapDrawable) {
            Catalog catalog = catalogs.get(resources);
            if (catalog == null || !Objects.equals(catalog.version(), version)
                    || catalog.density() != density || catalog.nightMode() != nightMode) {
                catalog = new Catalog(version, density, nightMode, load(resources));
                catalogs.put(resources, catalog);
            }
            Match exact = uniqueMatch(bitmapDrawable.getBitmap(), catalog);
            if (exact != null) return exact.action() != null ? exact : null;
        }
        if (allowsRenderedFallback(config)) {
            boolean allowRasterAlpha = dsl.iconMatching().allowRasterAlpha()
                    || config.hasCollectionSlots()
                    || image.getColorFilter() != null
                    || image.getImageTintList() != null
                    || "NIO".equals(config.id)
                    || "ONVO".equals(config.id)
                    || "FIREFLY".equals(config.id);
            if (hasRealIconPrefix) {
                if (drawable instanceof BitmapDrawable bitmapDrawable) {
                    Bitmap raw = bitmapDrawable.getBitmap();
                    if (raw != null && !raw.isRecycled()) {
                        int width = raw.getWidth();
                        int height = raw.getHeight();
                        if (shouldMatchNativeBitmapSize(width, height)) {
                            Catalog nativeCatalog = getRenderedCatalog(
                                    resources, version, density, nightMode, width, height);
                            Match nativeMatch = matchRendered(
                                    drawable, nativeCatalog, width, height, true, activeSlotView, allowRasterAlpha, ignoreTint);
                            if (nativeMatch != null) {
                                return nativeMatch.action() != null ? nativeMatch : null;
                            }
                        }
                    }
                }
                Catalog renderedCatalog = getRenderedCatalog(
                        resources, version, density, nightMode, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
                Match fallback = matchRendered(
                        drawable, renderedCatalog, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE, true, activeSlotView,
                        allowRasterAlpha, ignoreTint);
                if (fallback != null) {
                    return fallback.action() != null ? fallback : null;
                }
            }
            if (!dsl.supplementalRules().isEmpty()) {
                for (int i = 0; i < dsl.supplementalRules().size(); i++) {
                    Match supp = matchDeclarativeSupplementalRule(resources, drawable, dsl.supplementalRules().get(i));
                    if (supp != null) return supp.action() != null ? supp : null;
                }
            }
            if (!dsl.digest16Table().isEmpty()) {
                Match byDslDigest = matchDeclarativeRenderedDigest16(drawable, dsl.digest16Table(), dsl.iconMatching());
                if (byDslDigest != null) return byDslDigest.action() != null ? byDslDigest : null;
            }
            if ("CHANGAN".equals(config.id)) {
                return matchChanganDigest16(drawable);
            }
            if ("FORTHING".equals(config.id)) {
                return matchRenderedDigest16(drawable, FORTHING_4X2_DIGEST16);
            }
            if ("HONDACONNECT".equals(config.id)) {
                return matchRenderedDigest16(drawable, HONDACONNECT_MIDDLE_DIGEST16, true);
            }
            if ("FENGYUNXING".equals(config.id)) {
                return matchRenderedDigest16(drawable, FENGYUNXING_4X2_DIGEST16, true);
            }
            if ("MERCEDES".equals(config.id)) {
                return matchRenderedDigest16(drawable, MERCEDES_LARGE_DIGEST16);
            }
            if ("QIANKUN".equals(config.id)) {
                return matchRenderedDigest16(drawable, QIANKUN_4X4_DIGEST16);
            }
            if ("NINEBOT".equals(config.id)) {
                return matchRenderedDigest16(drawable, NINEBOT_MIDDLE_DIGEST16);
            }
            if ("NIU".equals(config.id)) {
                return matchRenderedNiu4x2(drawable);
            }
            if ("NIO".equals(config.id)) {
                return matchRenderedNioLayoutA(drawable);
            }
            if ("YADEA".equals(config.id)) {
                return matchRenderedDigest16(drawable, YADEA_VEHICLE_DIGEST16);
            }
            if ("FREELANDER".equals(config.id)) {
                return matchRenderedDigest16(drawable, FREELANDER_4X2_DIGEST16, true);
            }
            if ("JINJIAN".equals(config.id)) {
                return matchJinjianRendered(image, drawable);
            }
            if ("WULING".equals(config.id)) {
                return matchRenderedWulingV2(drawable);
            }
            if ("BYD".equals(config.id)) {
                Match supplemental = matchBydSupplementalBackDoor(resources, drawable);
                if (supplemental != null) return supplemental;
                return matchRenderedBydSupplementalBackDoorDigest16(drawable);
            }
            if ("XPENG".equals(config.id)) {
                Match supplemental = matchXpengSupplementalUnlock(resources, drawable);
                if (supplemental != null) return supplemental;
                Match supplementalBleStart = matchXpengSupplementalBleStart(resources, drawable);
                if (supplementalBleStart != null) return supplementalBleStart;
                return matchRenderedXpengWideV2(drawable);
            }
            return null;
        }
        return null;
    }

    static final Match XPENG_SUPPLEMENTAL_UNLOCK_MATCH =
            new Match(CarAction.UNLOCK, "", ControlDirection.UNLOCK);
    private static final double XPENG_SUPPLEMENTAL_UNLOCK_MAX_L1 = 2.5;
    private static final double XPENG_SUPPLEMENTAL_UNLOCK_MIN_GAP = 2.0;

    @SuppressLint("DiscouragedApi")
    private Match matchXpengSupplementalUnlock(Resources resources, Drawable drawable) {
        if (resources == null || drawable == null) return null;
        String[] unlockNames = {"unlock", "unlock_light", "unlock_night"};
        String[] excludeNames = {
                "car_unlock_open", "car_unlock_open_light", "car_unlock_open_night", "car_unlock",
                "car_lock_close", "car_lock_close_light", "car_lock_close_night",
                "unlock_dis", "unlock_disable"
        };
        List<Bitmap> unlockBitmaps = new ArrayList<>(unlockNames.length);
        List<Bitmap> excludeBitmaps = new ArrayList<>(excludeNames.length);
        try {
            loadSupplementalBitmaps(resources, unlockNames, unlockBitmaps);
            if (unlockBitmaps.isEmpty()) return null;
            loadSupplementalBitmaps(resources, excludeNames, excludeBitmaps);
            if (drawable instanceof BitmapDrawable bitmapDrawable) {
                Bitmap live = bitmapDrawable.getBitmap();
                if (live != null && !live.isRecycled()) {
                    boolean matchesUnlockExact = false;
                    for (Bitmap ref : unlockBitmaps) {
                        if (live.sameAs(ref)) {
                            matchesUnlockExact = true;
                            break;
                        }
                    }
                    if (matchesUnlockExact) {
                        for (Bitmap ex : excludeBitmaps) {
                            if (live.sameAs(ex)) return null;
                        }
                        return XPENG_SUPPLEMENTAL_UNLOCK_MATCH;
                    }
                }
            }
            Bitmap rendered = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            try {
                int[] sample = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
                rendered.getPixels(sample, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
                List<int[]> unlockRefs = extract48x48PixelList(resources, unlockNames);
                List<int[]> excludeRefs = extract48x48PixelList(resources, excludeNames);
                return matchXpengSupplementalUnlockPixels(sample, unlockRefs, excludeRefs);
            } finally {
                rendered.recycle();
            }
        } finally {
            // Do not recycle shared resource BitmapDrawables; only scaled/rendered temporaries are recycled in helpers.
        }
    }

    @SuppressLint("DiscouragedApi")
    private void loadSupplementalBitmaps(Resources resources, String[] names, List<Bitmap> out) {
        for (String name : names) {
            int id = resolveDrawableId(resources, name);
            if (id == 0) continue;
            try {
                Drawable d = resources.getDrawable(id, null);
                if (d instanceof BitmapDrawable bd && bd.getBitmap() != null && !bd.getBitmap().isRecycled()) {
                    out.add(bd.getBitmap());
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    @SuppressLint("DiscouragedApi")
    private List<int[]> extract48x48PixelList(Resources resources, String[] names) {
        List<int[]> refs = new ArrayList<>(names.length);
        for (String name : names) {
            int id = resolveDrawableId(resources, name);
            if (id == 0) continue;
            try {
                Drawable d = resources.getDrawable(id, null);
                if (d == null) continue;
                Bitmap bmp = renderIcon(d, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
                try {
                    int[] px = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
                    bmp.getPixels(px, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
                    refs.add(px);
                } finally {
                    bmp.recycle();
                }
            } catch (RuntimeException ignored) {
            }
        }
        return refs;
    }

    @SuppressLint("DiscouragedApi")
    private int resolveDrawableId(Resources resources, String name) {
        int id = resources.getIdentifier(config.iconPrefix + name, "mipmap", config.packageName);
        if (id == 0) id = resources.getIdentifier(config.iconPrefix + name, "drawable", config.packageName);
        if (id == 0) id = resources.getIdentifier(name, "mipmap", config.packageName);
        if (id == 0) id = resources.getIdentifier(name, "drawable", config.packageName);
        return id;
    }

    static double premultipliedL1Average(int[] sample, int[] reference) {
        if (sample == null || reference == null || sample.length == 0 || sample.length != reference.length) {
            return Double.POSITIVE_INFINITY;
        }
        long cost = 0L;
        for (int i = 0; i < sample.length; i++) {
            int a = sample[i], b = reference[i];
            int aa = (a >>> 24) & 0xff, ba = (b >>> 24) & 0xff;
            int ar = (((a >>> 16) & 0xff) * aa + 127) / 255;
            int ag = (((a >>> 8) & 0xff) * aa + 127) / 255;
            int ab = ((a & 0xff) * aa + 127) / 255;
            int br = (((b >>> 16) & 0xff) * ba + 127) / 255;
            int bg = (((b >>> 8) & 0xff) * ba + 127) / 255;
            int bb = ((b & 0xff) * ba + 127) / 255;
            cost += Math.abs(aa - ba) + Math.abs(ar - br) + Math.abs(ag - bg) + Math.abs(ab - bb);
        }
        return cost / (sample.length * 4.0);
    }

    static Match matchXpengSupplementalUnlockPixels(int[] sample,
                                                    List<int[]> unlockRefs,
                                                    List<int[]> excludeRefs) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || unlockRefs == null || unlockRefs.isEmpty()) {
            return null;
        }
        double bestUnlock = Double.POSITIVE_INFINITY;
        for (int[] ref : unlockRefs) {
            double avg = premultipliedL1Average(sample, ref);
            if (avg < bestUnlock) bestUnlock = avg;
        }
        if (bestUnlock > XPENG_SUPPLEMENTAL_UNLOCK_MAX_L1) {
            return null;
        }
        if (excludeRefs != null && !excludeRefs.isEmpty()) {
            double bestExclude = Double.POSITIVE_INFINITY;
            for (int[] ex : excludeRefs) {
                double avg = premultipliedL1Average(sample, ex);
                if (avg < bestExclude) bestExclude = avg;
            }
            if (bestExclude - bestUnlock < XPENG_SUPPLEMENTAL_UNLOCK_MIN_GAP) {
                return null;
            }
        }
        return XPENG_SUPPLEMENTAL_UNLOCK_MATCH;
    }

    @SuppressLint("DiscouragedApi")
    private Match matchXpengSupplementalBleStart(Resources resources, Drawable drawable) {
        if (resources == null || drawable == null) return null;
        String[] bleStartNames = {"ble_start", "ble_start_light", "ble_start_night"};
        String[] excludeNames = {
                "remote_start_close", "remote_start_close_light", "remote_start_close_night", "remote_start_on",
                "ble_start_dis", "ble_start_disable"
        };
        List<Bitmap> bleStartBitmaps = new ArrayList<>(bleStartNames.length);
        List<Bitmap> excludeBitmaps = new ArrayList<>(excludeNames.length);
        loadSupplementalBitmaps(resources, bleStartNames, bleStartBitmaps);
        if (bleStartBitmaps.isEmpty()) return null;
        loadSupplementalBitmaps(resources, excludeNames, excludeBitmaps);
        if (drawable instanceof BitmapDrawable bitmapDrawable) {
            Bitmap live = bitmapDrawable.getBitmap();
            if (live != null && !live.isRecycled()) {
                boolean matchesBleExact = false;
                for (Bitmap ref : bleStartBitmaps) {
                    if (live.sameAs(ref)) {
                        matchesBleExact = true;
                        break;
                    }
                }
                if (matchesBleExact) {
                    for (Bitmap ex : excludeBitmaps) {
                        if (live.sameAs(ex)) return null;
                    }
                    return XPENG_BLE_START_MATCH;
                }
            }
        }
        Bitmap rendered = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] sample = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            rendered.getPixels(sample, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            List<int[]> bleRefs = extract48x48PixelList(resources, bleStartNames);
            List<int[]> excludeRefs = extract48x48PixelList(resources, excludeNames);
            return matchXpengSupplementalBleStartPixels(sample, bleRefs, excludeRefs);
        } finally {
            rendered.recycle();
        }
    }

    static Match matchXpengSupplementalBleStartPixels(int[] sample,
                                                      List<int[]> bleStartRefs,
                                                      List<int[]> excludeRefs) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || bleStartRefs == null || bleStartRefs.isEmpty()) {
            return null;
        }
        double bestBle = Double.POSITIVE_INFINITY;
        for (int[] ref : bleStartRefs) {
            double avg = premultipliedL1Average(sample, ref);
            if (avg < bestBle) bestBle = avg;
        }
        if (bestBle > XPENG_SUPPLEMENTAL_UNLOCK_MAX_L1) {
            return null;
        }
        if (excludeRefs != null && !excludeRefs.isEmpty()) {
            double bestExclude = Double.POSITIVE_INFINITY;
            for (int[] ex : excludeRefs) {
                double avg = premultipliedL1Average(sample, ex);
                if (avg < bestExclude) bestExclude = avg;
            }
            if (bestExclude - bestBle < XPENG_SUPPLEMENTAL_UNLOCK_MIN_GAP) {
                return null;
            }
        }
        return XPENG_BLE_START_MATCH;
    }

    static final Match BYD_SUPPLEMENTAL_BACK_DOOR_CLOSE_MATCH =
            new Match(CarAction.TRUNK, "", ControlDirection.CLOSE);
    private static final double BYD_SUPPLEMENTAL_BACK_DOOR_MAX_L1 = 3.2;
    private static final double BYD_SUPPLEMENTAL_BACK_DOOR_MIN_GAP = 2.0;
    static final String BYD_BACK_DOOR_DAY_DIGEST16 =
            "0000000000001c001f8001e0003800080008018c03cc1e781e7003c000000000:00300e0109150600";
    static final String BYD_OPEN_BACKDOOR_DAY_DIGEST16 =
            "0000000000381ce01f8001e0003800080008018c03cc1e781e7003c000000000:00230e0109150600";
    static final String BYD_BACK_DOOR_WHITE_DIGEST16 =
            "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00300e010d150700";
    static final String BYD_OPEN_BACKDOOR_WHITE_DIGEST16 =
            "0000000000001c001f0001e0003800080008018c03cc1e781e7003c000000000:00230e010d150700";

    private static Match matchRenderedBydSupplementalBackDoorDigest16(Drawable drawable) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            return matchBydSupplementalBackDoorDigest16(SnapshotRedactor.computeIconDigest16(pixels));
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchBydSupplementalBackDoorDigest16(String digest16) {
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return null;
        if (BYD_BACK_DOOR_WHITE_DIGEST16.equals(digest16) || BYD_BACK_DOOR_DAY_DIGEST16.equals(digest16)) {
            return BYD_SUPPLEMENTAL_BACK_DOOR_CLOSE_MATCH;
        }
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        if (matchesBydBackDoorDigestPair(alphaHex, dhashHex, BYD_BACK_DOOR_WHITE_DIGEST16, BYD_OPEN_BACKDOOR_WHITE_DIGEST16)
                || matchesBydBackDoorDigestPair(alphaHex, dhashHex, BYD_BACK_DOOR_DAY_DIGEST16, BYD_OPEN_BACKDOOR_DAY_DIGEST16)) {
            return BYD_SUPPLEMENTAL_BACK_DOOR_CLOSE_MATCH;
        }
        return null;
    }

    private static boolean matchesBydBackDoorDigestPair(
            String alphaHex, String dhashHex, String closeRef, String openRef) {
        int closeAlpha = hexHammingDistance(alphaHex, closeRef.substring(0, 64));
        int openAlpha = hexHammingDistance(alphaHex, openRef.substring(0, 64));
        int closeDhash = hexHammingDistance(dhashHex, closeRef.substring(65));
        int openDhash = hexHammingDistance(dhashHex, openRef.substring(65));
        return closeAlpha >= 0 && closeAlpha <= 4
                && (openAlpha < 0 || closeAlpha <= openAlpha)
                && closeDhash >= 0 && closeDhash <= 1
                && openDhash - closeDhash >= 2;
    }

    @SuppressLint("DiscouragedApi")
    private Match matchBydSupplementalBackDoor(Resources resources, Drawable drawable) {
        if (resources == null || drawable == null) return null;
        String[] backDoorNames = {"back_door", "back_door_white"};
        String[] excludeNames = {
                "open_backdoor", "open_backdoor_white",
                "close_backdoor", "close_backdoor_white"
        };
        List<Bitmap> backDoorBitmaps = new ArrayList<>(backDoorNames.length);
        List<Bitmap> excludeBitmaps = new ArrayList<>(excludeNames.length);
        loadSupplementalBitmaps(resources, backDoorNames, backDoorBitmaps);
        if (backDoorBitmaps.isEmpty()) return null;
        loadSupplementalBitmaps(resources, excludeNames, excludeBitmaps);
        if (drawable instanceof BitmapDrawable bitmapDrawable) {
            Bitmap live = bitmapDrawable.getBitmap();
            if (live != null && !live.isRecycled()) {
                boolean matchesExact = false;
                for (Bitmap ref : backDoorBitmaps) {
                    if (live.sameAs(ref)) {
                        matchesExact = true;
                        break;
                    }
                }
                if (matchesExact) {
                    for (Bitmap ex : excludeBitmaps) {
                        if (live.sameAs(ex)) return null;
                    }
                    return BYD_SUPPLEMENTAL_BACK_DOOR_CLOSE_MATCH;
                }
            }
        }
        Bitmap rendered = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] sample = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            rendered.getPixels(sample, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            List<int[]> backDoorRefs = extract48x48PixelList(resources, backDoorNames);
            List<int[]> excludeRefs = extract48x48PixelList(resources, excludeNames);
            return matchBydSupplementalBackDoorPixels(sample, backDoorRefs, excludeRefs);
        } finally {
            rendered.recycle();
        }
    }

    static Match matchBydSupplementalBackDoorPixels(int[] sample,
                                                    List<int[]> backDoorRefs,
                                                    List<int[]> excludeRefs) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || backDoorRefs == null || backDoorRefs.isEmpty()) {
            return null;
        }
        double bestBackDoor = Double.POSITIVE_INFINITY;
        int[] bestBackRef = null;
        for (int[] ref : backDoorRefs) {
            double avg = premultipliedL1Average(sample, ref);
            if (avg < bestBackDoor) {
                bestBackDoor = avg;
                bestBackRef = ref;
            }
        }
        if (bestBackRef == null || bestBackDoor > BYD_SUPPLEMENTAL_BACK_DOOR_MAX_L1) {
            return null;
        }
        if (excludeRefs != null && !excludeRefs.isEmpty()) {
            double bestExclude = Double.POSITIVE_INFINITY;
            for (int[] ex : excludeRefs) {
                double avg = premultipliedL1Average(sample, ex);
                if (avg < bestExclude) bestExclude = avg;
            }
            if (bestExclude - bestBackDoor < BYD_SUPPLEMENTAL_BACK_DOOR_MIN_GAP) {
                for (int[] ex : excludeRefs) {
                    double avg = premultipliedL1Average(sample, ex);
                    if (avg - bestBackDoor >= BYD_SUPPLEMENTAL_BACK_DOOR_MIN_GAP) continue;
                    if (!localizedPremultipliedStrokeSeparated(sample, bestBackRef, ex)
                            && !localizedStrokeSeparated(sample, bestBackRef, ex)) {
                        return null;
                    }
                }
            }
        }
        return BYD_SUPPLEMENTAL_BACK_DOOR_CLOSE_MATCH;
    }

    private static Match matchChanganDigest16(Drawable drawable) {
        return matchRenderedDigest16(drawable, CHANGAN_TRAD_4X2_DIGEST16);
    }

    private static Match matchRenderedDigest16(Drawable drawable, Map<String, Match> table) {
        return matchRenderedDigest16(drawable, table, false);
    }

    private static Match matchRenderedDigest16(Drawable drawable, Map<String, Match> table, boolean allowDirectionalPair) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            String d = SnapshotRedactor.computeIconDigest16(pixels);
            return allowDirectionalPair ? matchDigest16AllowingDirectionalPair(d, table) : matchDigest16(d, table);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchChanganTrad4x2Digest16(String digest16) {
        return matchDigest16(digest16, CHANGAN_TRAD_4X2_DIGEST16);
    }

    static Match matchForthing4x2Digest16(String digest16) {
        return matchDigest16(digest16, FORTHING_4X2_DIGEST16);
    }

    static Match matchHondaConnectMiddleDigest16(String digest16) {
        return matchDigest16AllowingDirectionalPair(digest16, HONDACONNECT_MIDDLE_DIGEST16);
    }

    static Match matchFengyunxing4x2Digest16(String digest16) {
        return matchDigest16AllowingDirectionalPair(digest16, FENGYUNXING_4X2_DIGEST16);
    }

    static Match matchMercedesLargeDigest16(String digest16) {
        return matchDigest16(digest16, MERCEDES_LARGE_DIGEST16);
    }

    static Match matchQiankun4x4Digest16(String digest16) {
        return matchDigest16(digest16, QIANKUN_4X4_DIGEST16);
    }

    static Match matchNinebotMiddleDigest16(String digest16) {
        return matchDigest16(digest16, NINEBOT_MIDDLE_DIGEST16);
    }

    static Match matchYadeaVehicleDigest16(String digest16) {
        return matchDigest16(digest16, YADEA_VEHICLE_DIGEST16);
    }

    private static final int NIO_CLOSED_LOCK_MAX_ALPHA_DIST = 8;
    private static final int NIO_CLOSED_LOCK_MAX_DHASH_DIST = 4;
    private static final int NIO_SHACKLE_MIN_ROW_ALPHA = 160;
    private static final int NIO_EXTERIOR_SHACKLE_MAX_ALPHA = 64;

    private static Match matchRenderedNioLayoutA(Drawable drawable) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            return matchNioLayoutAPixels(pixels);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchNioLayoutAPixels(int[] pixels48) {
        if (pixels48 == null || pixels48.length != DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE) {
            return null;
        }
        String digest16 = SnapshotRedactor.computeIconDigest16(pixels48);
        if (!matchesNioClosedLockDigest16(digest16)) {
            return null;
        }
        // Geometric double-guard on full 48x48 alpha grid: both left (x=13..16) and right (x=31..34) 2px
        // shackle legs must remain continuously opaque all the way into the padlock body (y=11..17), with
        // zero swung-open exterior shackle on either side, ensuring an unlocked padlock can never invert.
        if (!isClosedNioThinPadlockShackle(pixels48)) {
            return null;
        }
        return NIO_CLOSED_PADLOCK_MATCH;
    }

    static boolean matchesNioClosedLockDigest16(String digest16) {
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return false;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        for (int i = 0; i < NIO_LAYOUT_A_CLOSED_LOCK_DIGEST16.size(); i++) {
            String ref = NIO_LAYOUT_A_CLOSED_LOCK_DIGEST16.get(i);
            int aDist = hexHammingDistance(alphaHex, ref.substring(0, 64));
            int dDist = hexHammingDistance(dhashHex, ref.substring(65));
            if (aDist >= 0 && aDist <= NIO_CLOSED_LOCK_MAX_ALPHA_DIST
                    && dDist >= 0 && dDist <= NIO_CLOSED_LOCK_MAX_DHASH_DIST) {
                return true;
            }
        }
        return false;
    }

    static boolean isClosedNioThinPadlockShackle(int[] pixels48) {
        if (pixels48 == null || pixels48.length != DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE) return false;
        for (int y = 11; y <= 17; y++) {
            int leftMax = 0;
            for (int x = 13; x <= 16; x++) {
                int a = (pixels48[y * DEFAULT_RENDER_SIZE + x] >>> 24) & 0xff;
                if (a > leftMax) leftMax = a;
            }
            if (leftMax < NIO_SHACKLE_MIN_ROW_ALPHA) return false;

            int rightMax = 0;
            for (int x = 31; x <= 34; x++) {
                int a = (pixels48[y * DEFAULT_RENDER_SIZE + x] >>> 24) & 0xff;
                if (a > rightMax) rightMax = a;
            }
            if (rightMax < NIO_SHACKLE_MIN_ROW_ALPHA) return false;
        }
        for (int y = 5; y <= 15; y++) {
            for (int x = 1; x <= 10; x++) {
                if (((pixels48[y * DEFAULT_RENDER_SIZE + x] >>> 24) & 0xff) >= NIO_EXTERIOR_SHACKLE_MAX_ALPHA) {
                    return false;
                }
            }
            for (int x = 37; x <= 46; x++) {
                if (((pixels48[y * DEFAULT_RENDER_SIZE + x] >>> 24) & 0xff) >= NIO_EXTERIOR_SHACKLE_MAX_ALPHA) {
                    return false;
                }
            }
        }
        return true;
    }

    static Match matchFreelander4x2Digest16(String digest16) {
        return matchDigest16AllowingDirectionalPair(digest16, FREELANDER_4X2_DIGEST16);
    }

    private static final int XPENG_MIN_OPAQUE_ALPHA = 64;
    private static final int XPENG_GREEN_UNLOCK_MIN_AVG_EXCESS = 12;

    private static Match matchRenderedXpengWideV2(Drawable drawable) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            return matchXpengWideV2Pixels(pixels);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchXpengWideV2Pixels(int[] pixels48) {
        if (pixels48 == null || pixels48.length != DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE) {
            return null;
        }
        String digest16 = SnapshotRedactor.computeIconDigest16(pixels48);
        Match base = matchXpengWideV2Digest16(digest16);
        if (base == null) return null;
        // XPeng WideV2 stateful single-button UNLOCKED (ic_widget_car_unlock_open -> tap to LOCK) renders in vivid
        // green (avg G - max(R, B) ~ +42), whereas dual-button stateless UNLOCK (ic_widget_unlock -> tap to UNLOCK)
        // shares the exact 16x16 open-padlock silhouette/dHash in monochrome black (day, excess ~ +1.2) or gray
        // (night, excess ~ 0.0). Guard by green chroma so monochrome ic_widget_unlock never inverts to LOCK, even
        // when customized without a companion closed-padlock tile or rendered across widget/system day-night themes.
        if (base.action() == CarAction.LOCK
                && base.direction() == ControlDirection.LOCK
                && !isVividGreenXpengOpenPadlock(pixels48)) {
            return XPENG_SUPPLEMENTAL_UNLOCK_MATCH;
        }
        return base;
    }

    static boolean isVividGreenXpengOpenPadlock(int[] pixels) {
        if (pixels == null || pixels.length == 0) return false;
        long greenExcessSum = 0L;
        int opaqueCount = 0;
        for (int p : pixels) {
            int a = (p >>> 24) & 0xff;
            if (a < XPENG_MIN_OPAQUE_ALPHA) continue;
            int r = (p >>> 16) & 0xff;
            int g = (p >>> 8) & 0xff;
            int b = p & 0xff;
            greenExcessSum += g - Math.max(r, b);
            opaqueCount++;
        }
        return opaqueCount > 0 && greenExcessSum >= (long) opaqueCount * XPENG_GREEN_UNLOCK_MIN_AVG_EXCESS;
    }

    static Match matchXpengWideV2Digest16(String digest16) {
        return matchDigest16AllowingDirectionalPair(digest16, XPENG_WIDE_V2_DIGEST16);
    }

    private static final int WULING_MIN_OPAQUE_ALPHA = 48;
    private static final int WULING_ACTIVE_WHITE_MIN_LUMA = 200;
    private static final int WULING_COOL_BLUE_MIN_DIFF = 12;
    private static final int WULING_HEAT_MIN_CHROMA = 16;
    private static final int WULING_HEAT_MIN_CHROMA_PIXELS = 32;
    private static final int WULING_HEAT_CHROMA_RED_MIN_DIFF = 36;
    private static final int WULING_HEAT_BADGE_MAX_DHASH_DIST = 4;

    private static Match matchRenderedWulingV2(Drawable drawable) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            return matchWulingV2Pixels(pixels);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchWulingV2Pixels(int[] pixels48) {
        if (pixels48 == null || pixels48.length != DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE) {
            return null;
        }
        String digest16 = SnapshotRedactor.computeIconDigest16(pixels48);
        boolean iceBlue = isIceBlueWulingCoolBadge(pixels48);
        boolean warmAmber = !iceBlue && isWarmAmberWulingHeatBadge(pixels48);
        return matchWulingV2Digest16(
                digest16,
                isBrightWhiteWulingActiveGlyph(pixels48),
                iceBlue,
                warmAmber);
    }

    static Match matchWulingV2Digest16(String digest16, boolean brightWhiteActiveGlyph, boolean iceBlueCoolBadge) {
        return matchWulingV2Digest16(digest16, brightWhiteActiveGlyph, iceBlueCoolBadge, false);
    }

    static Match matchWulingV2Digest16(
            String digest16,
            boolean brightWhiteActiveGlyph,
            boolean iceBlueCoolBadge,
            boolean warmAmberHeatBadge) {
        if (brightWhiteActiveGlyph) {
            Match active = matchDigest16(digest16, WULING_V2_ACTIVE_WHITE_DIGEST16);
            if (active != null) return active;
        }
        if (iceBlueCoolBadge) {
            Match cool = matchDigest16(digest16, WULING_V2_COOL_BADGE_DIGEST16);
            if (cool != null) return cool;
        }
        if (warmAmberHeatBadge) {
            Match heat = matchWulingHeatBadgeDigest16(digest16);
            if (heat != null) return heat;
        }
        return matchDigest16(digest16, WULING_V2_DIGEST16);
    }

    private static Match matchWulingHeatBadgeDigest16(String digest16) {
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return null;
        Match direct = WULING_V3_HEAT_BADGE_DIGEST16.get(digest16);
        if (direct != null) return direct;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        for (Map.Entry<String, Match> entry : WULING_V3_HEAT_BADGE_DIGEST16.entrySet()) {
            String key = entry.getKey();
            int aDist = hexHammingDistance(alphaHex, key.substring(0, 64));
            int dDist = hexHammingDistance(dhashHex, key.substring(65));
            if (aDist >= 0 && aDist <= 16 && dDist >= 0 && dDist <= WULING_HEAT_BADGE_MAX_DHASH_DIST) {
                return entry.getValue();
            }
        }
        return null;
    }

    static boolean isBrightWhiteWulingActiveGlyph(int[] pixels) {
        if (pixels == null || pixels.length == 0) return false;
        long lumaSum = 0L;
        int count = 0;
        for (int p : pixels) {
            int a = (p >>> 24) & 0xff;
            if (a < WULING_MIN_OPAQUE_ALPHA) continue;
            int r = (p >>> 16) & 0xff;
            int g = (p >>> 8) & 0xff;
            int b = p & 0xff;
            lumaSum += (r * 77 + g * 150 + b * 29) >> 8;
            count++;
        }
        return count > 0 && lumaSum >= (long) count * WULING_ACTIVE_WHITE_MIN_LUMA;
    }

    static boolean isIceBlueWulingCoolBadge(int[] pixels) {
        if (pixels == null || pixels.length == 0) return false;
        long blueExcessSum = 0L;
        int count = 0;
        for (int p : pixels) {
            int a = (p >>> 24) & 0xff;
            if (a < WULING_MIN_OPAQUE_ALPHA) continue;
            int r = (p >>> 16) & 0xff;
            int b = p & 0xff;
            blueExcessSum += (b - r);
            count++;
        }
        return count > 0 && blueExcessSum >= (long) count * WULING_COOL_BLUE_MIN_DIFF;
    }

    static boolean isWarmAmberWulingHeatBadge(int[] pixels) {
        if (pixels == null || pixels.length == 0) return false;
        long overallRedExcessSum = 0L;
        long chromaRedExcessSum = 0L;
        int opaqueCount = 0;
        int chromaCount = 0;
        for (int p : pixels) {
            int a = (p >>> 24) & 0xff;
            if (a < WULING_MIN_OPAQUE_ALPHA) continue;
            int r = (p >>> 16) & 0xff;
            int g = (p >>> 8) & 0xff;
            int b = p & 0xff;
            int max = Math.max(r, Math.max(g, b));
            int min = Math.min(r, Math.min(g, b));
            overallRedExcessSum += (r - b);
            opaqueCount++;
            if (max - min >= WULING_HEAT_MIN_CHROMA) {
                chromaRedExcessSum += (r - b);
                chromaCount++;
            }
        }
        return opaqueCount > 0
                && overallRedExcessSum >= (long) opaqueCount * 2L
                && chromaCount >= WULING_HEAT_MIN_CHROMA_PIXELS
                && chromaRedExcessSum >= (long) chromaCount * WULING_HEAT_CHROMA_RED_MIN_DIFF;
    }

    private static Match matchJinjianRendered(ImageView image, Drawable drawable) {
        String entryName = "";
        if (image != null && image.getId() != android.view.View.NO_ID) {
            try {
                entryName = image.getResources().getResourceEntryName(image.getId());
            } catch (Resources.NotFoundException ignored) {
            }
        }
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            String d = SnapshotRedactor.computeIconDigest16(pixels);
            return matchJinjian4x2(entryName, d);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchJinjian4x2Digest16(String digest16) {
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return null;
        Match direct = JINJIAN_4X2_DIGEST16.get(digest16);
        if (direct != null) return direct;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        if ("0000000000000000".equals(dhashHex)) return null;
        Match bestMatch = null;
        int bestDhash = Integer.MAX_VALUE;
        int secondDhash = Integer.MAX_VALUE;
        for (Map.Entry<String, Match> entry : JINJIAN_4X2_DIGEST16.entrySet()) {
            String key = entry.getKey();
            int aDist = hexHammingDistance(alphaHex, key.substring(0, 64));
            int dDist = hexHammingDistance(dhashHex, key.substring(65));
            if (aDist < 0 || aDist > 24 || dDist < 0) continue;
            if (dDist < bestDhash) {
                secondDhash = bestDhash;
                bestDhash = dDist;
                bestMatch = entry.getValue();
            } else if (dDist < secondDhash) {
                secondDhash = dDist;
            }
        }
        if (bestMatch == null || bestDhash > 6) return null;
        if (secondDhash != Integer.MAX_VALUE && secondDhash - bestDhash < 2) return null;
        return bestMatch;
    }

    static Match matchJinjian4x2(String iconEntryName, String digest16) {
        Match byDigest = matchJinjian4x2Digest16(digest16);
        if (byDigest != null) return byDigest;
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return null;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        if ("0000000000000000".equals(dhashHex)) return null;
        int darkAlphaDist = hexHammingDistance(alphaHex, JINJIAN_DARK_CIRCLE_ALPHA);
        int lightAlphaDist = hexHammingDistance(alphaHex, JINJIAN_LIGHT_CIRCLE_ALPHA);
        boolean circularButtonMask = (darkAlphaDist >= 0 && darkAlphaDist <= 24)
                || (lightAlphaDist >= 0 && lightAlphaDist <= 24);
        if (!circularButtonMask || iconEntryName == null) return null;
        return switch (iconEntryName) {
            case "glance_view_id_017" -> new Match(CarAction.ENGINE, "");
            case "glance_view_id_021" -> new Match(CarAction.LOCK, WidgetTree.UNLOCKED, ControlDirection.LOCK);
            case "glance_view_id_025" -> new Match(CarAction.FIND, "");
            case "glance_view_id_029" -> new Match(CarAction.TRUNK, "");
            default -> null;
        };
    }

    private static final int NIU_SOLID_CIRCLE_MAX_ALPHA_DIST = 16;
    private static final int NIU_SOLID_CIRCLE_MAX_DHASH_DIST = 4;

    private static Match matchRenderedNiu4x2(Drawable drawable) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            return matchNiu4x2Digest16(SnapshotRedactor.computeIconDigest16(pixels));
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchNiu4x2Digest16(String digest16) {
        if (digest16 == null || digest16.indexOf(':') != 64 || digest16.length() != 81) return null;
        Match direct = NIU_4X2_DIGEST16.get(digest16);
        if (direct != null) return direct;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        if ("0000000000000000".equals(dhashHex)) return null;
        Match bestMatch = null;
        int bestDhash = Integer.MAX_VALUE;
        int secondDhash = Integer.MAX_VALUE;
        for (Map.Entry<String, Match> entry : NIU_4X2_DIGEST16.entrySet()) {
            String key = entry.getKey();
            int aDist = hexHammingDistance(alphaHex, key.substring(0, 64));
            int dDist = hexHammingDistance(dhashHex, key.substring(65));
            if (aDist < 0 || aDist > NIU_SOLID_CIRCLE_MAX_ALPHA_DIST || dDist < 0) continue;
            if (dDist < bestDhash) {
                secondDhash = bestDhash;
                bestDhash = dDist;
                bestMatch = entry.getValue();
            } else if (dDist < secondDhash) {
                secondDhash = dDist;
            }
        }
        // NIU 4x2 circular buttons share the exact solid-circle alpha mask (alphaDist=0) with dHash>=10 between
        // ivCall (:0f03714c68653b0f) and unconfirmed ivPower (:0f1375544469330f) / ivAlarm (:0f13694c4471130f).
        // Enforcing dHash <= 4 prevents cross-matching unconfirmed power/cushion/alarm buttons.
        if (bestMatch == null || bestDhash > NIU_SOLID_CIRCLE_MAX_DHASH_DIST) return null;
        if (secondDhash != Integer.MAX_VALUE && secondDhash - bestDhash < 2) return null;
        return bestMatch;
    }

    private record DigestCandidate(Match match, int alphaDist, int dhashDist) {}

    private static boolean sameDigestTarget(Match a, Match b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.equals(b) && Objects.equals(a.variantLabel(), b.variantLabel());
    }

    private static List<DigestCandidate> distinctDigestCandidates(
            String alphaHex, String dhashHex, Map<String, Match> table) {
        List<DigestCandidate> candidates = new ArrayList<>(table.size());
        for (Map.Entry<String, Match> entry : table.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.indexOf(':') != 64 || key.length() != 81) continue;
            Match value = entry.getValue();
            if (value == null) continue;
            int alphaDist = hexHammingDistance(alphaHex, key.substring(0, 64));
            int dhashDist = hexHammingDistance(dhashHex, key.substring(65));
            if (alphaDist < 0 || dhashDist < 0) continue;
            int existingIdx = -1;
            for (int i = 0; i < candidates.size(); i++) {
                if (sameDigestTarget(candidates.get(i).match(), value)) {
                    existingIdx = i;
                    break;
                }
            }
            if (existingIdx < 0) {
                candidates.add(new DigestCandidate(value, alphaDist, dhashDist));
            } else {
                DigestCandidate prev = candidates.get(existingIdx);
                if (alphaDist < prev.alphaDist()
                        || (alphaDist == prev.alphaDist() && dhashDist < prev.dhashDist())) {
                    candidates.set(existingIdx, new DigestCandidate(value, alphaDist, dhashDist));
                }
            }
        }
        return candidates;
    }

    private Match matchDeclarativeSupplementalRule(Resources resources,
                                                  Drawable drawable,
                                                  BrandPackDsl.SupplementalIconRule rule) {
        if (resources == null || drawable == null || rule == null || rule.icons().isEmpty()) return null;
        String[] posNames = rule.icons().toArray(new String[0]);
        String[] exNames = rule.excludeIcons().toArray(new String[0]);
        List<Bitmap> posBitmaps = new ArrayList<Bitmap>(posNames.length);
        List<Bitmap> exBitmaps = new ArrayList<Bitmap>(exNames.length);
        loadSupplementalBitmaps(resources, posNames, posBitmaps);
        if (posBitmaps.isEmpty()) return null;
        loadSupplementalBitmaps(resources, exNames, exBitmaps);
        if (drawable instanceof BitmapDrawable bitmapDrawable) {
            Bitmap live = bitmapDrawable.getBitmap();
            if (live != null && !live.isRecycled()) {
                boolean exactHit = false;
                for (int i = 0; i < posBitmaps.size(); i++) {
                    if (live.sameAs(posBitmaps.get(i))) {
                        exactHit = true;
                        break;
                    }
                }
                if (exactHit) {
                    for (int i = 0; i < exBitmaps.size(); i++) {
                        if (live.sameAs(exBitmaps.get(i))) return null;
                    }
                    return rule.match();
                }
            }
        }
        Bitmap rendered = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] sample = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            rendered.getPixels(sample, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            List<int[]> posRefs = extract48x48PixelList(resources, posNames);
            List<int[]> exRefs = extract48x48PixelList(resources, exNames);
            return matchDeclarativeSupplementalPixels(sample, posRefs, exRefs, rule.match(), rule.maxL1(), rule.minGap());
        } finally {
            rendered.recycle();
        }
    }

    static Match matchDeclarativeSupplementalPixels(int[] sample,
                                                    List<int[]> positiveRefs,
                                                    List<int[]> excludeRefs,
                                                    Match targetMatch,
                                                    double maxL1,
                                                    double minGap) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || positiveRefs == null || positiveRefs.isEmpty() || targetMatch == null) {
            return null;
        }
        double bestPos = Double.POSITIVE_INFINITY;
        int[] bestPosRef = null;
        for (int i = 0; i < positiveRefs.size(); i++) {
            int[] ref = positiveRefs.get(i);
            double avg = premultipliedL1Average(sample, ref);
            if (avg < bestPos) {
                bestPos = avg;
                bestPosRef = ref;
            }
        }
        if (bestPosRef == null || bestPos > maxL1) return null;
        if (excludeRefs != null && !excludeRefs.isEmpty()) {
            double bestExclude = Double.POSITIVE_INFINITY;
            for (int i = 0; i < excludeRefs.size(); i++) {
                double avg = premultipliedL1Average(sample, excludeRefs.get(i));
                if (avg < bestExclude) bestExclude = avg;
            }
            if (bestExclude - bestPos < minGap) {
                for (int i = 0; i < excludeRefs.size(); i++) {
                    int[] ex = excludeRefs.get(i);
                    double avg = premultipliedL1Average(sample, ex);
                    if (avg - bestPos >= minGap) continue;
                    if (!localizedPremultipliedStrokeSeparated(sample, bestPosRef, ex)
                            && !localizedStrokeSeparated(sample, bestPosRef, ex)) {
                        return null;
                    }
                }
            }
        }
        return targetMatch;
    }

    private static Match matchDeclarativeRenderedDigest16(Drawable drawable,
                                                          Map<String, Match> table,
                                                          BrandPackDsl.IconMatchingConfig cfg) {
        Bitmap bitmap = renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
        try {
            int[] pixels = new int[DEFAULT_RENDER_SIZE * DEFAULT_RENDER_SIZE];
            bitmap.getPixels(pixels, 0, DEFAULT_RENDER_SIZE, 0, 0, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
            String d = SnapshotRedactor.computeIconDigest16(pixels);
            return matchDeclarativeDigest16(d, table, cfg);
        } finally {
            bitmap.recycle();
        }
    }

    static Match matchDeclarativeDigest16(String digest16,
                                          Map<String, Match> table,
                                          BrandPackDsl.IconMatchingConfig cfg) {
        if (digest16 == null || table == null || table.isEmpty()) return null;
        BrandPackDsl.IconMatchingConfig effective = cfg == null ? BrandPackDsl.IconMatchingConfig.DEFAULT : cfg;
        int sep = digest16.indexOf(':');
        if (sep != 64 || digest16.length() != 81) return null;
        Match direct = table.get(digest16);
        if (direct != null) return direct;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        List<DigestCandidate> candidates = distinctDigestCandidates(alphaHex, dhashHex, table);
        DigestCandidate best = null;
        int secondAlpha = Integer.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            DigestCandidate candidate = candidates.get(i);
            if (best == null
                    || candidate.alphaDist() < best.alphaDist()
                    || (candidate.alphaDist() == best.alphaDist() && candidate.dhashDist() < best.dhashDist())) {
                if (best != null) {
                    secondAlpha = Math.min(secondAlpha, best.alphaDist());
                }
                best = candidate;
            } else {
                secondAlpha = Math.min(secondAlpha, candidate.alphaDist());
            }
        }
        if (best == null) return null;
        if (best.alphaDist() > effective.maxAlphaDistance() || best.dhashDist() > effective.maxDhashDistance()) {
            return null;
        }
        if (!effective.allowDirectionalPair()) {
            if (secondAlpha != Integer.MAX_VALUE && secondAlpha - best.alphaDist() < DIGEST_ALPHA_MIN_MARGIN) {
                return null;
            }
            return best.match();
        }
        int secondOtherActionAlpha = Integer.MAX_VALUE;
        int secondSameActionAlpha = Integer.MAX_VALUE;
        int secondSameActionDhash = Integer.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            DigestCandidate candidate = candidates.get(i);
            if (candidate == best) continue;
            if (candidate.match().action() == best.match().action()) {
                secondSameActionAlpha = Math.min(secondSameActionAlpha, candidate.alphaDist());
                secondSameActionDhash = Math.min(secondSameActionDhash, candidate.dhashDist());
            } else {
                secondOtherActionAlpha = Math.min(secondOtherActionAlpha, candidate.alphaDist());
            }
        }
        if (secondOtherActionAlpha != Integer.MAX_VALUE
                && secondOtherActionAlpha - best.alphaDist() < DIGEST_ALPHA_MIN_MARGIN) {
            return null;
        }
        if (secondSameActionAlpha != Integer.MAX_VALUE
                && (secondSameActionAlpha - best.alphaDist() < 6
                        || secondSameActionDhash - best.dhashDist() < 4)) {
            return null;
        }
        return best.match();
    }

    static Match matchDigest16(String digest16, Map<String, Match> table) {
        if (digest16 == null || table == null || table.isEmpty()) return null;
        int sep = digest16.indexOf(':');
        if (sep != 64 || digest16.length() != 81) return null;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);
        Match direct = table.get(digest16);
        if (direct != null) return direct;

        List<DigestCandidate> candidates = distinctDigestCandidates(alphaHex, dhashHex, table);
        DigestCandidate best = null;
        int secondAlpha = Integer.MAX_VALUE;
        for (DigestCandidate candidate : candidates) {
            if (best == null
                    || candidate.alphaDist() < best.alphaDist()
                    || (candidate.alphaDist() == best.alphaDist() && candidate.dhashDist() < best.dhashDist())) {
                if (best != null) {
                    secondAlpha = Math.min(secondAlpha, best.alphaDist());
                }
                best = candidate;
            } else {
                secondAlpha = Math.min(secondAlpha, candidate.alphaDist());
            }
        }
        if (best == null) return null;
        if (best.alphaDist() > DIGEST_ALPHA_MAX_DISTANCE || best.dhashDist() > DIGEST_DHASH_MAX_DISTANCE) return null;
        if (secondAlpha != Integer.MAX_VALUE && secondAlpha - best.alphaDist() < DIGEST_ALPHA_MIN_MARGIN) return null;
        return best.match();
    }

    private static Match matchDigest16AllowingDirectionalPair(String digest16, Map<String, Match> table) {
        Match strict = matchDigest16(digest16, table);
        if (strict != null) return strict;
        if (digest16 == null || table == null || table.isEmpty()) return null;
        int sep = digest16.indexOf(':');
        if (sep != 64 || digest16.length() != 81) return null;
        String alphaHex = digest16.substring(0, 64);
        String dhashHex = digest16.substring(65);

        List<DigestCandidate> candidates = distinctDigestCandidates(alphaHex, dhashHex, table);
        DigestCandidate best = null;
        for (DigestCandidate candidate : candidates) {
            if (best == null
                    || candidate.alphaDist() < best.alphaDist()
                    || (candidate.alphaDist() == best.alphaDist() && candidate.dhashDist() < best.dhashDist())) {
                best = candidate;
            }
        }
        if (best == null || best.alphaDist() > DIGEST_ALPHA_MAX_DISTANCE || best.dhashDist() > DIGEST_DHASH_MAX_DISTANCE) {
            return null;
        }
        int secondOtherActionAlpha = Integer.MAX_VALUE;
        int secondSameActionAlpha = Integer.MAX_VALUE;
        int secondSameActionDhash = Integer.MAX_VALUE;
        for (DigestCandidate candidate : candidates) {
            if (candidate == best) continue;
            if (candidate.match().action() == best.match().action()) {
                secondSameActionAlpha = Math.min(secondSameActionAlpha, candidate.alphaDist());
                secondSameActionDhash = Math.min(secondSameActionDhash, candidate.dhashDist());
            } else {
                secondOtherActionAlpha = Math.min(secondOtherActionAlpha, candidate.alphaDist());
            }
        }
        if (secondOtherActionAlpha != Integer.MAX_VALUE
                && secondOtherActionAlpha - best.alphaDist() < DIGEST_ALPHA_MIN_MARGIN) {
            return null;
        }
        if (secondSameActionAlpha != Integer.MAX_VALUE
                && (secondSameActionAlpha - best.alphaDist() < 6
                        || secondSameActionDhash - best.dhashDist() < 4)) {
            return null;
        }
        return best.match();
    }

    private static int hexHammingDistance(String a, String b) {
        if (a.length() != b.length()) return -1;
        int dist = 0;
        for (int i = 0; i < a.length(); i++) {
            int da = Character.digit(a.charAt(i), 16);
            int db = Character.digit(b.charAt(i), 16);
            if (da < 0 || db < 0) return -1;
            dist += Integer.bitCount(da ^ db);
        }
        return dist;
    }

    static boolean shouldMatchNativeBitmapSize(int width, int height) {
        return width >= MIN_NATIVE_RENDER_SIZE && width <= MAX_NATIVE_RENDER_SIZE
                && height >= MIN_NATIVE_RENDER_SIZE && height <= MAX_NATIVE_RENDER_SIZE
                && (width != DEFAULT_RENDER_SIZE || height != DEFAULT_RENDER_SIZE);
    }

    private static long sizeKey(int width, int height) {
        return (((long) width) << 32) | (height & 0xffffffffL);
    }

    private Catalog getRenderedCatalog(Resources resources, String version, int density,
                                       int nightMode, int width, int height) {
        Map<Long, Catalog> bySize = renderedCatalogs.get(resources);
        if (bySize != null && !bySize.isEmpty()) {
            Catalog sample = bySize.values().iterator().next();
            if (!Objects.equals(sample.version(), version)
                    || sample.density() != density || sample.nightMode() != nightMode) {
                bySize.clear();
            }
        }
        if (bySize == null) {
            bySize = new LinkedHashMap<>();
            renderedCatalogs.put(resources, bySize);
        }
        long key = sizeKey(width, height);
        Catalog existing = bySize.get(key);
        if (existing != null) return existing;
        if (bySize.size() >= MAX_CACHED_SIZES_PER_RESOURCES) {
            Long eldest = bySize.keySet().iterator().next();
            bySize.remove(eldest);
        }
        Catalog loaded = new Catalog(version, density, nightMode, width, height,
                loadRenderedControls(resources, width, height));
        bySize.put(key, loaded);
        return loaded;
    }

    static boolean allowsRenderedFallback(BrandConfig config) {
        // Jiyue disabled PNGs share the active outlines. Require an exact bitmap match.
        return config.controls != null && config.controls.isIconButtons() && !"JIYUE".equals(config.id);
    }

    static Match matchRenderedSample(Bitmap sample48, List<Map.Entry<Bitmap, Match>> entries) {
        List<Icon> icons = new ArrayList<>(entries.size());
        for (var entry : entries) icons.add(new Icon(entry.getKey(), entry.getValue(), false));
        Catalog catalog = new Catalog("test", 480, 0, icons);
        Match match = uniqueMatch(sample48, catalog);
        if (match == null) match = nearMatch(sample48, catalog);
        return match != null && match.action() != null ? match : null;
    }

    private static Match matchRendered(Drawable drawable, Catalog catalog, int width, int height,
                                       boolean allowAlphaFallback, boolean activeSlotView,
                                       boolean allowRasterAlpha) {
        return matchRendered(drawable, catalog, width, height, allowAlphaFallback, activeSlotView, allowRasterAlpha, false);
    }

    private static Match matchRendered(Drawable drawable, Catalog catalog, int width, int height,
                                       boolean allowAlphaFallback, boolean activeSlotView,
                                       boolean allowRasterAlpha, boolean ignoreTint) {
        Bitmap bitmap = renderIcon(drawable, width, height);
        try {
            Match match = null;
            if (!ignoreTint) {
                match = uniqueMatch(bitmap, catalog);
                if (match == null) match = nearMatch(bitmap, catalog);
            }
            if (match == null && (allowAlphaFallback || ignoreTint)) {
                match = alphaMatch(bitmap, catalog, activeSlotView, allowRasterAlpha || ignoreTint);
            }
            return match;
        } finally {
            bitmap.recycle();
        }
    }

    @SuppressLint("DiscouragedApi")
    private List<Icon> loadRenderedControls(Resources resources, int width, int height) {
        List<Icon> icons = new ArrayList<>();
        if (config.controls == null) return icons;
        var seenDisabled = new java.util.HashSet<String>();
        for (var entry : config.controls.icons().entrySet()) {
            String key = entry.getKey();
            if (BrandPackDsl.isSyntheticDigestToken(key)) continue;
            addRenderedControlIcon(icons, resources, key, entry.getValue(), width, height);
            for (String dis : disabledCandidates(key)) {
                if (!config.controls.icons().containsKey(dis) && seenDisabled.add(dis)) {
                    addRenderedControlIcon(icons, resources, dis, DISABLED, width, height);
                }
            }
        }
        for (String dis : brandDisabledCandidates(config.id)) {
            if (!config.controls.icons().containsKey(dis) && seenDisabled.add(dis)) {
                addRenderedControlIcon(icons, resources, dis, DISABLED, width, height);
            }
        }
        if (config.pack != null) {
            for (String dis : config.pack.dsl().globalExcludeIcons()) {
                if (!config.controls.icons().containsKey(dis) && seenDisabled.add(dis)) {
                    addRenderedControlIcon(icons, resources, dis, DISABLED, width, height);
                }
            }
        }
        return icons;
    }

    static List<String> disabledCandidates(String key) {
        List<String> bases = new ArrayList<>(2);
        bases.add(key);
        for (String suffix : List.of("_sel", "_selected", "_normal", "_off", "_on", "_close", "_open",
                "_unselected", "_opened", "_widget", "_default_dark", "_default")) {
            if (key.endsWith(suffix) && key.length() > suffix.length()) {
                bases.add(key.substring(0, key.length() - suffix.length()));
                break;
            }
        }
        List<String> candidates = new ArrayList<>(10);
        for (String base : bases) {
            candidates.add(base + "_dis");
            candidates.add(base + "_disable");
            candidates.add(base + "_disabled");
            candidates.add(base + "_disabled_dark");
            candidates.add(base + "_g");
            candidates.add(base + "_error");
        }
        if ("close".equals(key) || "open".equals(key)) {
            candidates.add("off_elect");
        } else if ("def_close".equals(key) || "def_open".equals(key)) {
            candidates.add("off_def");
        } else if ("find".equals(key)) {
            candidates.add("off_find");
        } else if ("ic_remote_boot".equals(key)) {
            candidates.add("ic_ready_car");
        } else if ("ic_remote_boot_on".equals(key)) {
            candidates.add("ic_ready_car_on");
        } else if ("ble_start".equals(key) || "ble_start_light".equals(key) || "ble_start_night".equals(key)) {
            candidates.add("remote_start_close");
            candidates.add("remote_start_close_light");
            candidates.add("remote_start_close_night");
            candidates.add("remote_start_on");
        }
        return candidates;
    }

    static List<String> brandDisabledCandidates(String brandId) {
        if ("GWM".equals(brandId)) {
            return List.of(
                    "engine",
                    "engine_hight_light",
                    "engine_high_light",
                    "front_hood_unlock",
                    "front_hood_unlock_open",
                    "front_door",
                    "front_door_hight_light",
                    "front_door_high_light",
                    "skylight",
                    "skylight_high_light",
                    "skylight_hight_light",
                    "skylight_open",
                    "skylight_open_high_light",
                    "skylight_open_hight_light",
                    "window_status_not_learn",
                    "function_config");
        }
        return List.of();
    }

    @SuppressLint("DiscouragedApi")
    private void addRenderedControlIcon(List<Icon> icons, Resources resources, String name, Match match,
                                        int width, int height) {
        int id = resources.getIdentifier(config.iconPrefix + name, "mipmap", config.packageName);
        if (id == 0) id = resources.getIdentifier(config.iconPrefix + name, "drawable", config.packageName);
        if (id == 0) id = resources.getIdentifier(name, "mipmap", config.packageName);
        if (id == 0) id = resources.getIdentifier(name, "drawable", config.packageName);
        if (id == 0) return;
        try {
            Drawable drawable = resources.getDrawable(id, null);
            if (drawable != null) {
                boolean vector = !(drawable instanceof BitmapDrawable);
                icons.add(new Icon(renderIcon(drawable, width, height), match, vector));
            }
        } catch (RuntimeException unavailable) {
            // Skip unreadable candidate drawables.
        }
    }

    // Deepal exposes a single toggle. An icon is display evidence only, never
    // a directional target. Unknown or ambiguous artwork stays neutral.
    static Match ownerDisplayMatch(String brand, String resource, Match match) {
        if (!"DEEPAL".equals(brand) || match.action() != CarAction.WINDOW_TOGGLE) return match;
        String state = switch (resource) {
            case "icon_widget_car_window_open", "night_icon_widget_car_window_open",
                    "follow_system_icon_widget_car_window_open" -> "on";
            case "icon_widget_car_window", "night_icon_widget_car_window",
                    "follow_system_icon_widget_car_window" -> "off";
            default -> "";
        };
        return new Match(match.action(), match.lockState(), match.direction(), state);
    }

    static Match mergeExactMatch(Match previous, Match next) {
        if (previous == null) return next;
        if (!previous.equals(next)) return null;
        if (next.action() == CarAction.WINDOW_TOGGLE && !previous.variantLabel().equals(next.variantLabel())) {
            return new Match(next.action(), next.lockState(), next.direction());
        }
        return next;
    }

    private static Match uniqueMatch(Bitmap bitmap, Catalog catalog) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        Match match = null;
        for (Icon icon : catalog.icons()) {
            if (!bitmap.sameAs(icon.bitmap())) continue;
            match = mergeExactMatch(match, icon.match());
            if (match == null) return null;
        }
        return match;
    }

    // VectorDrawable raster caches can be reused at a widget's view size instead of 48px.
    // Keep exact matching first, then accept only a close, clearly separated owner icon match.
    private static Match nearMatch(Bitmap bitmap, Catalog catalog) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width < MIN_NATIVE_RENDER_SIZE || height < MIN_NATIVE_RENDER_SIZE) return null;
        int[] sample = new int[width * height];
        bitmap.getPixels(sample, 0, width, 0, 0, width, height);
        List<Map.Entry<Match, int[]>> references = new ArrayList<>();
        for (Icon icon : catalog.icons()) {
            Bitmap candidate = icon.bitmap();
            if (candidate.getWidth() != width || candidate.getHeight() != height) continue;
            int[] pixels = new int[sample.length];
            candidate.getPixels(pixels, 0, width, 0, 0, width, height);
            references.add(Map.entry(icon.match(), pixels));
        }
        return nearMatchForPixels(sample, references);
    }

    static Match nearMatchForPixels(int[] sample, List<Map.Entry<Match, int[]>> references) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || references == null || references.isEmpty()) return null;
        Map<Match, Long> costs = new LinkedHashMap<>();
        Map<Match, int[]> bestRefs = new LinkedHashMap<>();
        // Match equality deliberately groups artwork for a single action. Track the
        // two display states separately without ever creating an open/close command.
        long onCost = Long.MAX_VALUE, offCost = Long.MAX_VALUE, neutralCost = Long.MAX_VALUE;
        for (Map.Entry<Match, int[]> ref : references) {
            int[] reference = ref.getValue();
            if (reference == null || reference.length != sample.length) continue;
            long cost = 0;
            for (int i = 0; i < sample.length; i++) {
                int a = sample[i], b = reference[i];
                int aa = (a >>> 24) & 0xff, ba = (b >>> 24) & 0xff;
                int ar = (((a >>> 16) & 0xff) * aa + 127) / 255;
                int ag = (((a >>> 8) & 0xff) * aa + 127) / 255;
                int ab = ((a & 0xff) * aa + 127) / 255;
                int br = (((b >>> 16) & 0xff) * ba + 127) / 255;
                int bg = (((b >>> 8) & 0xff) * ba + 127) / 255;
                int bb = ((b & 0xff) * ba + 127) / 255;
                cost += Math.abs(aa - ba) + Math.abs(ar - br) + Math.abs(ag - bg) + Math.abs(ab - bb);
            }
            if (ref.getKey().action() == CarAction.WINDOW_TOGGLE) {
                switch (ref.getKey().variantLabel()) {
                    case "on" -> onCost = Math.min(onCost, cost);
                    case "off" -> offCost = Math.min(offCost, cost);
                    default -> neutralCost = Math.min(neutralCost, cost);
                }
            }
            Long prior = costs.get(ref.getKey());
            if (prior == null || cost < prior) {
                if (prior != null) {
                    costs.remove(ref.getKey());
                    bestRefs.remove(ref.getKey());
                }
                costs.put(ref.getKey(), cost);
                bestRefs.put(ref.getKey(), reference);
            }
        }
        Match bestMatch = null;
        Match secondMatch = null;
        long bestCost = Long.MAX_VALUE;
        long secondCost = Long.MAX_VALUE;
        long thirdCost = Long.MAX_VALUE;
        for (Map.Entry<Match, Long> entry : costs.entrySet()) {
            long value = entry.getValue();
            if (value < bestCost) {
                thirdCost = secondCost;
                secondCost = bestCost;
                secondMatch = bestMatch;
                bestCost = value;
                bestMatch = entry.getKey();
            } else if (value < secondCost) {
                thirdCost = secondCost;
                secondCost = value;
                secondMatch = entry.getKey();
            } else if (value < thirdCost) {
                thirdCost = value;
            }
        }
        double unit = sample.length * 4.0;
        double bestAverage = bestCost / unit;
        if (bestMatch == null || bestAverage > 6.0) return null;
        if (bestMatch.action() == CarAction.WINDOW_TOGGLE) {
            // Require both known states and a clear margin over the opposite state
            // and any unlabelled artwork, independent of day/night or catalog order.
            long runner = Math.min(Math.max(onCost, offCost), neutralCost);
            boolean separated = onCost != Long.MAX_VALUE && offCost != Long.MAX_VALUE
                    && bestCost == Math.min(onCost, offCost) && bestAverage <= 3.5
                    && (runner - bestCost) / unit >= 2.5 && runner >= bestCost * 2;
            if (!separated) bestMatch = new Match(bestMatch.action(), bestMatch.lockState(), bestMatch.direction());
        }
        if (secondMatch != null) {
            double secondGap = secondCost / unit - bestAverage;
            boolean thinStrokeSeparated = bestAverage <= 2.5 && secondGap >= 2.5 && secondCost * 2L >= bestCost * 5L;
            if (secondGap >= 5.0 || thinStrokeSeparated) return bestMatch;
            boolean wellSeparatedFromThird = thirdCost == Long.MAX_VALUE || thirdCost / unit - bestAverage >= 5.0;
            if (bestAverage <= 3.5) {
                int[] bestRef = bestRefs.get(bestMatch);
                boolean allCloseRunnersSeparated = true;
                for (Map.Entry<Match, Long> entry : costs.entrySet()) {
                    if (entry.getKey().equals(bestMatch)) continue;
                    if (entry.getValue() / unit - bestAverage >= 5.0) continue;
                    int[] runnerRef = bestRefs.get(entry.getKey());
                    boolean separated = localizedPremultipliedStrokeSeparated(sample, bestRef, runnerRef)
                            || (wellSeparatedFromThird
                            && entry.getKey().equals(secondMatch)
                            && localizedStrokeSeparated(sample, bestRef, runnerRef));
                    if (!separated) {
                        allCloseRunnersSeparated = false;
                        break;
                    }
                }
                if (allCloseRunnersSeparated) return bestMatch;
            }
            return null;
        }
        return bestMatch;
    }

    // Some vector-backed widgets (e.g. NIO, Hajirui) apply tint in day/night or active/inactive states,
    // shifting RGB while preserving the alpha silhouette. When two icons of the same switch action share an
    // identical silhouette (e.g. off vs on fan), disambiguate only via the active/inactive slot view.
    private static Match alphaMatch(Bitmap bitmap, Catalog catalog, boolean activeSlotView,
                                    boolean allowRasterAlpha) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width < MIN_NATIVE_RENDER_SIZE || height < MIN_NATIVE_RENDER_SIZE) return null;
        int[] sample = new int[width * height];
        bitmap.getPixels(sample, 0, width, 0, 0, width, height);
        List<Map.Entry<Match, int[]>> references = new ArrayList<>();
        for (Icon icon : catalog.icons()) {
            if (!icon.vector() && !allowRasterAlpha) continue;
            Bitmap candidate = icon.bitmap();
            if (candidate.getWidth() != width || candidate.getHeight() != height) continue;
            int[] pixels = new int[sample.length];
            candidate.getPixels(pixels, 0, width, 0, 0, width, height);
            references.add(Map.entry(icon.match(), pixels));
        }
        return alphaMatchForPixels(sample, references, activeSlotView);
    }

    static Match alphaMatchForPixels(int[] sample, List<Map.Entry<Match, int[]>> references, boolean activeSlotView) {
        if (sample == null || sample.length < MIN_NATIVE_RENDER_SIZE * MIN_NATIVE_RENDER_SIZE
                || references == null || references.isEmpty()) return null;
        long alphaSum = 0;
        for (int pixel : sample) alphaSum += (pixel >>> 24) & 0xff;
        long pixelCount = sample.length;
        if (alphaSum < pixelCount * 3L || alphaSum > pixelCount * 248L) return null;

        Map<Match, Long> costs = new LinkedHashMap<>();
        Map<Match, int[]> bestRefs = new LinkedHashMap<>();
        for (Map.Entry<Match, int[]> ref : references) {
            int[] target = ref.getValue();
            if (target == null || target.length != sample.length) continue;
            long cost = 0;
            for (int i = 0; i < sample.length; i++) {
                cost += Math.abs(((sample[i] >>> 24) & 0xff) - ((target[i] >>> 24) & 0xff));
            }
            Long prior = costs.get(ref.getKey());
            if (prior == null || cost < prior) {
                if (prior != null) {
                    costs.remove(ref.getKey());
                    bestRefs.remove(ref.getKey());
                }
                costs.put(ref.getKey(), cost);
                bestRefs.put(ref.getKey(), target);
            }
        }
        Match bestMatch = null;
        Match secondMatch = null;
        long bestCost = Long.MAX_VALUE;
        long secondCost = Long.MAX_VALUE;
        long thirdCost = Long.MAX_VALUE;
        for (Map.Entry<Match, Long> entry : costs.entrySet()) {
            long value = entry.getValue();
            if (value < bestCost) {
                thirdCost = secondCost;
                secondCost = bestCost;
                secondMatch = bestMatch;
                bestCost = value;
                bestMatch = entry.getKey();
            } else if (value < secondCost) {
                thirdCost = secondCost;
                secondCost = value;
                secondMatch = entry.getKey();
            } else if (value < thirdCost) {
                thirdCost = value;
            }
        }
        double unit = sample.length;
        double bestAverage = bestCost / unit;
        if (bestMatch == null || bestAverage > 6.0) return null;
        if (secondMatch == null || secondCost / unit - bestAverage >= 5.0) return bestMatch;

        double secondGap = secondCost / unit - bestAverage;
        boolean thinStrokeSeparated = bestAverage <= 2.5 && secondGap >= 2.5 && secondCost * 2L >= bestCost * 5L;
        if (thinStrokeSeparated) return bestMatch;
        boolean wellSeparatedFromThird = thirdCost == Long.MAX_VALUE || thirdCost / unit - bestAverage >= 5.0;
        if (wellSeparatedFromThird
                && localizedStrokeSeparated(sample, bestRefs.get(bestMatch), bestRefs.get(secondMatch))) {
            return bestMatch;
        }
        boolean sameActionOpenClose = bestMatch.action() == secondMatch.action()
                && ((bestMatch.direction() == ControlDirection.OPEN && secondMatch.direction() == ControlDirection.CLOSE)
                || (bestMatch.direction() == ControlDirection.CLOSE && secondMatch.direction() == ControlDirection.OPEN));
        if (secondGap <= 1.0 && wellSeparatedFromThird && sameActionOpenClose) {
            ControlDirection expected = activeSlotView ? ControlDirection.CLOSE : ControlDirection.OPEN;
            return bestMatch.direction() == expected ? bestMatch : secondMatch;
        }
        return null;
    }

    private static int premultipliedMaxChannelDelta(int a, int b) {
        int aa = (a >>> 24) & 0xff, ba = (b >>> 24) & 0xff;
        int ar = (((a >>> 16) & 0xff) * aa + 127) / 255;
        int ag = (((a >>> 8) & 0xff) * aa + 127) / 255;
        int ab = ((a & 0xff) * aa + 127) / 255;
        int br = (((b >>> 16) & 0xff) * ba + 127) / 255;
        int bg = (((b >>> 8) & 0xff) * ba + 127) / 255;
        int bb = ((b & 0xff) * ba + 127) / 255;
        return Math.max(Math.max(Math.abs(aa - ba), Math.abs(ar - br)),
                Math.max(Math.abs(ag - bg), Math.abs(ab - bb)));
    }

    // Disambiguates opaque-card or tinted icon pairs whose common card background dilutes overall L1 average
    // while their center glyph strokes differ sharply in premultiplied ARGB channels.
    private static boolean localizedPremultipliedStrokeSeparated(int[] sample, int[] bestRef, int[] otherRef) {
        if (sample == null || bestRef == null || otherRef == null
                || bestRef.length != sample.length || otherRef.length != sample.length) {
            return false;
        }
        int diffPixels = 0;
        long diffBestCost = 0;
        long diffOtherCost = 0;
        for (int i = 0; i < sample.length; i++) {
            if (premultipliedMaxChannelDelta(bestRef[i], otherRef[i]) < 64) continue;
            diffPixels++;
            diffBestCost += premultipliedMaxChannelDelta(sample[i], bestRef[i]);
            diffOtherCost += premultipliedMaxChannelDelta(sample[i], otherRef[i]);
        }
        int minDiffPixels = Math.max(6, sample.length / 384);
        return diffPixels >= minDiffPixels
                && diffBestCost <= diffPixels * 32L
                && diffOtherCost - diffBestCost >= diffPixels * 60L
                && diffOtherCost >= diffBestCost * 3L;
    }

    // Disambiguates icon pairs that share a common body and differ only in a localized stroke feature
    // (such as closed vs open padlock shackle leg) even when resampled across screen densities.
    private static boolean localizedStrokeSeparated(int[] sample, int[] bestRef, int[] secondRef) {
        if (sample == null || bestRef == null || secondRef == null
                || bestRef.length != sample.length || secondRef.length != sample.length) {
            return false;
        }
        int diffPixels = 0;
        long diffBestCost = 0;
        long diffSecondCost = 0;
        for (int i = 0; i < sample.length; i++) {
            int ba = (bestRef[i] >>> 24) & 0xff;
            int sa = (secondRef[i] >>> 24) & 0xff;
            if (Math.abs(ba - sa) < 64) continue;
            int a = (sample[i] >>> 24) & 0xff;
            diffPixels++;
            diffBestCost += Math.abs(a - ba);
            diffSecondCost += Math.abs(a - sa);
        }
        int minDiffPixels = Math.max(6, sample.length / 384);
        return diffPixels >= minDiffPixels
                && diffBestCost <= diffPixels * 56L
                && diffSecondCost - diffBestCost >= diffPixels * 88L
                && diffSecondCost * 2L >= diffBestCost * 5L;
    }

    // Geely's Wg_Middle omits contentDescription and encodes state via *_opened assets
    // (ventilate = window vent, wind = full window). Still honor explicit action labels if set.
    static Match geelyWindow(String label) {
        if (label == null) return null;
        return switch (label.trim()) {
            case "微开车窗", "开启车窗通风", "打开车窗通风", "开启透气", "打开透气" ->
                    new Match(CarAction.WINDOW_VENT, "", ControlDirection.OPEN);
            case "打开车窗", "开启车窗", "全开车窗" ->
                    new Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN);
            case "关闭车窗通风", "关闭车窗", "关窗", "关闭透气" ->
                    new Match(CarAction.WINDOW_VENT, "", ControlDirection.CLOSE);
            case "车窗微开", "车窗通风" -> new Match(CarAction.WINDOW_VENT, "");
            case "车窗全开" -> new Match(CarAction.WINDOW_OPEN, "");
            default -> null;
        };
    }

    static Match refineGeelyWindow(Match iconMatch, String label) {
        if (iconMatch != null && iconMatch.action() != CarAction.WINDOW_VENT
                && iconMatch.action() != CarAction.WINDOW_OPEN) {
            return iconMatch;
        }
        Match textMatch = geelyWindow(label);
        if (textMatch == null) return iconMatch;
        if (iconMatch == null) return textMatch;
        ControlDirection direction = textMatch.direction() != null
                ? textMatch.direction() : iconMatch.direction();
        CarAction action = textMatch.direction() == ControlDirection.CLOSE
                ? iconMatch.action() : textMatch.action();
        return new Match(action, iconMatch.lockState(), direction);
    }

    static Map<String, Match> geelyIcons() {
        Map<String, Match> map = new LinkedHashMap<>();
        for (String locked : List.of("black_lock", "white_lock")) {
            map.put(locked, new Match(CarAction.LOCK, WidgetTree.LOCKED));
        }
        for (String unlocked : List.of("black_unlock", "white_unlock")) {
            map.put(unlocked, new Match(CarAction.LOCK, WidgetTree.UNLOCKED));
        }
        for (String airOff : List.of("black_air", "white_air")) {
            map.put(airOff, new Match(CarAction.CLIMATE, "", ControlDirection.OPEN));
        }
        for (String airOn : List.of("black_air_opened", "white_air_opened")) {
            map.put(airOn, new Match(CarAction.CLIMATE, "", ControlDirection.CLOSE));
        }
        for (String find : List.of("black_findcar", "white_findcar",
                "black_findcar_opened", "white_findcar_opened")) {
            map.put(find, new Match(CarAction.FIND, ""));
        }
        for (String ventOff : List.of("black_ventilate", "white_ventilate")) {
            map.put(ventOff, new Match(CarAction.WINDOW_VENT, "", ControlDirection.OPEN));
        }
        for (String ventOn : List.of("black_ventilate_opened", "white_ventilate_opened")) {
            map.put(ventOn, new Match(CarAction.WINDOW_VENT, "", ControlDirection.CLOSE));
        }
        for (String windOff : List.of("black_wind", "white_wind")) {
            map.put(windOff, new Match(CarAction.WINDOW_OPEN, "", ControlDirection.OPEN));
        }
        for (String windOn : List.of("black_wind_opened", "white_wind_opened")) {
            map.put(windOn, new Match(CarAction.WINDOW_OPEN, "", ControlDirection.CLOSE));
        }
        return Collections.unmodifiableMap(map);
    }

    static Map<String, Match> zeekrIcons() {
        Map<String, Match> map = new LinkedHashMap<>();
        map.put("lock", new Match(CarAction.LOCK, WidgetTree.LOCKED));
        map.put("unlock", new Match(CarAction.LOCK, WidgetTree.UNLOCKED));
        map.put("air", new Match(CarAction.CLIMATE, "", ControlDirection.OPEN));
        map.put("air_open", new Match(CarAction.CLIMATE, "", ControlDirection.CLOSE));
        map.put("search", new Match(CarAction.FIND, ""));
        for (String closedTrunk : List.of("back", "back_suv", "back_mpv",
                "back_unlock", "back_unlock_suv", "back_unlock_mpv")) {
            map.put(closedTrunk, new Match(CarAction.TRUNK, "", ControlDirection.OPEN));
        }
        for (String openTrunk : List.of("back_open", "back_open_suv", "back_open_mpv")) {
            map.put(openTrunk, new Match(CarAction.TRUNK, "", ControlDirection.CLOSE));
        }
        map.put("vehicle_widget_car_sentry", new Match(CarAction.SENTRY, "", ControlDirection.OPEN));
        map.put("vehicle_ic_sentry_open", new Match(CarAction.SENTRY, "", ControlDirection.CLOSE));
        map.put("vehicle_widget_quicker_charge_fast_close",
                new Match(CarAction.CHARGE_PORT, "", ControlDirection.OPEN));
        map.put("vehicle_widget_quicker_charge_fast_open",
                new Match(CarAction.CHARGE_PORT, "", ControlDirection.CLOSE));
        map.put("vehicle_widget_env_hot", new Match(CarAction.DEFROST, "", ControlDirection.OPEN));
        map.put("vehicle_env_hot_open", new Match(CarAction.DEFROST, "", ControlDirection.CLOSE));
        map.put("vehicle_widget_env_wind_normal", new Match(CarAction.PURIFY, "", ControlDirection.OPEN));
        map.put("vehicle_env_wind_open", new Match(CarAction.PURIFY, "", ControlDirection.CLOSE));
        return Collections.unmodifiableMap(map);
    }

    private List<Icon> load(Resources resources) {
        List<Icon> icons = new ArrayList<>();
        if (config.ownerButtons != null) {
            for (var entry : config.ownerButtons.icons().entrySet()) {
                addOwnerIcon(icons, resources, entry.getKey(),
                        ownerDisplayMatch(config.id, entry.getKey(), entry.getValue()));
            }
            return icons;
        }
        if (config.controls != null) {
            for (var entry : config.controls.icons().entrySet()) {
                if (BrandPackDsl.isSyntheticDigestToken(entry.getKey())) continue;
                add(icons, resources, entry.getValue(), entry.getKey());
            }
            for (String dis : brandDisabledCandidates(config.id)) {
                if (!config.controls.icons().containsKey(dis)) {
                    add(icons, resources, DISABLED, dis);
                }
            }
            if (config.pack != null) {
                for (String dis : config.pack.dsl().globalExcludeIcons()) {
                    if (!config.controls.icons().containsKey(dis)) {
                        add(icons, resources, DISABLED, dis);
                    }
                }
            }
            return icons;
        }
        if (config == BrandConfig.ZEEKR) {
            for (var entry : zeekrIcons().entrySet()) {
                add(icons, resources, entry.getValue(), entry.getKey());
            }
            return icons;
        }
        if (config == BrandConfig.GEELY) {
            for (var entry : geelyIcons().entrySet()) {
                add(icons, resources, entry.getValue(), entry.getKey());
            }
            return icons;
        }
        add(icons, resources, new Match(CarAction.LOCK, WidgetTree.LOCKED),
                "door_lock_off_black", "door_lock_off_white");
        add(icons, resources, new Match(CarAction.LOCK, WidgetTree.UNLOCKED), "door_lock_on");
        addDirectionalVariants(icons, resources, CarAction.CLIMATE, "climate");
        addDirectionalVariants(icons, resources, CarAction.WINDOW_VENT, "ventilate");
        addVariants(icons, resources, CarAction.TRUNK, "trunk");
        add(icons, resources, new Match(CarAction.TRUNK, ""), "trunk_open");
        addVariants(icons, resources, CarAction.FIND, "find_car");
        addDirectionalVariants(icons, resources, CarAction.WINDOW_OPEN, "window");
        addDirectionalVariants(icons, resources, CarAction.HEAT, "fast_heat");
        addDirectionalVariants(icons, resources, CarAction.COOL, "fast_cool");
        addDirectionalVariants(icons, resources, CarAction.PURIFY, "air_clean");
        addDirectionalVariants(icons, resources, CarAction.DEFROST, "defrost");
        addDirectionalVariants(icons, resources, CarAction.SENTRY, "vstd");
        return icons;
    }

    @SuppressLint("DiscouragedApi")
    private void addOwnerIcon(List<Icon> icons, Resources resources, String name, Match match) {
        int id = resources.getIdentifier(name, "drawable", config.packageName);
        if (id == 0) return;
        try {
            icons.add(new Icon(renderIcon(resources.getDrawable(id, null)), match, true));
        } catch (Resources.NotFoundException unavailable) {
            // A missing resource cannot identify a control.
        }
    }

    private static Bitmap renderIcon(Drawable drawable) {
        return renderIcon(drawable, DEFAULT_RENDER_SIZE, DEFAULT_RENDER_SIZE);
    }

    private static Bitmap renderIcon(Drawable drawable, int width, int height) {
        Rect bounds = drawable.copyBounds();
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            drawable.setBounds(0, 0, width, height);
            drawable.draw(new Canvas(bitmap));
            return bitmap;
        } catch (RuntimeException failure) {
            bitmap.recycle();
            throw failure;
        } finally {
            drawable.setBounds(bounds);
        }
    }

    private void addVariants(List<Icon> icons, Resources resources, CarAction action, String name) {
        add(icons, resources, new Match(action, ""), name + "_off_black", name + "_off_white", name + "_on");
    }

    private void addDirectionalVariants(List<Icon> icons, Resources resources, CarAction action, String name) {
        add(icons, resources, new Match(action, "", ControlDirection.OPEN),
                name + "_off_black", name + "_off_white", name + "_off");
        add(icons, resources, new Match(action, "", ControlDirection.CLOSE),
                name + "_on", name + "_on_black", name + "_on_white",
                name + "_open", name + "_opened", name + "_open_black", name + "_open_white");
    }

    @SuppressLint("DiscouragedApi")
    private void add(List<Icon> icons, Resources resources, Match match, String... names) {
        BitmapFactory.Options unscaled = new BitmapFactory.Options();
        unscaled.inScaled = false;
        TypedValue value = new TypedValue();
        for (String name : names) {
            // Resolve the installed provider's resource names instead of using build-specific IDs.
            int id = resources.getIdentifier(config.iconPrefix + name, "mipmap", config.packageName);
            if (id == 0) id = resources.getIdentifier(config.iconPrefix + name, "drawable", config.packageName);
            if (id == 0) id = resources.getIdentifier(name, "mipmap", config.packageName);
            if (id == 0) id = resources.getIdentifier(name, "drawable", config.packageName);
            if (id == 0) continue;
            try {
                Drawable loaded = resources.getDrawable(id, null);
                if (loaded instanceof BitmapDrawable drawable && drawable.getBitmap() != null) {
                    icons.add(new Icon(drawable.getBitmap(), match, false));
                    resources.getValue(id, value, true);
                    if (value.density != TypedValue.DENSITY_NONE
                            && value.density != resources.getDisplayMetrics().densityDpi) {
                        Bitmap raw = BitmapFactory.decodeResource(resources, id, unscaled);
                        if (raw != null) icons.add(new Icon(raw, match, false));
                    }
                } else if (loaded != null && config.controls != null) {
                    icons.add(new Icon(renderIcon(loaded), match, true));
                }
            } catch (Resources.NotFoundException unavailable) {
                // A missing variant can still be marked manually for the current card.
            }
        }
    }
}
