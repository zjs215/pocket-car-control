package com.otrong.carcontrol.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import java.time.LocalDate;

/**
 * Bidirectional IPC bridge between Xiaomi HyperOS {@code com.xiaomi.subscreencenter} MAML card
 * ({@link XiaomiRearEnhancementPolicy.CarrierMode#SYSTEM_APP_CARD}) and Pocket Car Control.
 *
 * <p>Security model: although {@code android:exported="true"} is required because
 * {@code com.xiaomi.subscreencenter} runs under its own UID without sharing a custom signature
 * permission, every {@link #query} and {@link #call} entry strictly enforces {@link #isAllowedCaller}
 * via {@link Binder#getCallingUid()} and {@link PackageManager#getPackagesForUid(int)} so only
 * {@code com.xiaomi.subscreencenter}, {@code com.miui.personalassistant}, {@code SYSTEM_UID}, and
 * Pocket Car Control itself may read telemetry or dispatch actions.
 */
public final class XiaomiRearContentProvider extends ContentProvider {

    static final String AUTHORITY_SUFFIX = ".rearscreen";
    static final String ACTION_REAR_MAML_REFRESH =
            "com.otrong.carcontrol.phone.ACTION_REAR_MAML_REFRESH";
    static final String EXTRA_REFRESH_TARGET = "target";

    static final String SUBSCREEN_CENTER_PKG = "com.xiaomi.subscreencenter";
    static final String PERSONAL_ASSISTANT_PKG = "com.miui.personalassistant";

    static final String PATH_STATE = "state";
    static final String PATH_VISUALS = "visuals";
    static final String PATH_ICONS = "icons";
    static final String PATH_FACE = "face";
    static final String PATH_ACTION = "action";

    static final String TARGET_ALL = "all";
    static final String TARGET_STATE = "state";
    static final String TARGET_VISUALS = "visuals";
    static final String TARGET_ICONS = "icons";
    static final String TARGET_FACE = "face";

    static final String[] STATE_COLUMNS = new String[]{
            "title",
            "aod_title",
            "hero",
            "subtitle",
            "aod_subtitle",
            "subtitle_color",
            "multi_switch",
            "armed",
            "busy",
            "show_btn_bg",
            "slot0_visible",
            "slot1_visible",
            "slot2_visible",
            "slot3_visible",
            "slot0_state",
            "slot1_state",
            "slot2_state",
            "slot3_state",
            "env_mode",
            "env_date",
            "env_weather",
            "env_weather_cat",
            "env_weather_color"
    };

    static final String[] VISUALS_COLUMNS = new String[]{
            "bg_bitmap",
            "rings_bitmap",
            "aod_rings_bitmap",
            "car_bitmap",
            "has_bg",
            "has_rings",
            "has_car"
    };

    static final String[] ICONS_COLUMNS = new String[]{
            "icon_0",
            "icon_1",
            "icon_2",
            "icon_3"
    };

    static final String[] FACE_COLUMNS = new String[]{
            "face_state",
            "face_title",
            "face_hint",
            "can_retry"
    };

    static final String[] ACTION_COLUMNS = new String[]{"ack"};

    record MamlSnapshot(
            String title,
            String aodTitle,
            String hero,
            String subtitle,
            String aodSubtitle,
            String subtitleColorHex,
            boolean multiSwitchable,
            boolean armed,
            boolean busy,
            boolean showButtonBackground,
            int[] slotVisible,
            int[] slotStateCode,
            int envModeCode,
            String envDateLine,
            String envWeatherLine,
            int envWeatherCategoryCode,
            String envWeatherColorHex,
            byte[] bgPng,
            byte[] ringsPng,
            byte[] aodRingsPng,
            byte[] carPng,
            byte[][] slotIconPngs) {

        static MamlSnapshot emptyFallback() {
            String fallbackDate = XiaomiRearEnvironmentModel.formatDateWeekdayLine(
                    LocalDate.now(), false, "");
            return new MamlSnapshot(
                    "口袋车控",
                    "口袋车控",
                    "--",
                    "点击打开口袋车控绑定座驾",
                    fallbackDate,
                    "#B8FFFFFF",
                    false,
                    false,
                    false,
                    true,
                    new int[]{0, 0, 0, 0},
                    new int[]{3, 3, 3, 3},
                    XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER.wireCode,
                    fallbackDate,
                    "",
                    0,
                    "#F2FFFFFF",
                    null,
                    null,
                    null,
                    null,
                    new byte[4][]);
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /**
     * Pure-Java caller whitelist validator preventing arbitrary third-party apps on the phone from
     * reading vehicle status or triggering car-control commands through the exported provider.
     */
    static boolean isAllowedCaller(int callingUid, int myUid, String[] callerPackages) {
        if (callingUid == myUid || callingUid == Process.SYSTEM_UID || callingUid == 0) {
            return true;
        }
        if (callerPackages == null) {
            return false;
        }
        for (String pkg : callerPackages) {
            if (SUBSCREEN_CENTER_PKG.equals(pkg)
                    || PERSONAL_ASSISTANT_PKG.equals(pkg)
                    || "android".equals(pkg)) {
                return true;
            }
        }
        return false;
    }

    static void notifyMamlChanged(Context context, String target) {
        if (context == null) return;
        String safeTarget = (target == null || target.isEmpty()) ? TARGET_ALL : target;
        try {
            Intent intent = new Intent(ACTION_REAR_MAML_REFRESH);
            intent.setPackage(SUBSCREEN_CENTER_PKG);
            intent.putExtra(EXTRA_REFRESH_TARGET, safeTarget);
            context.sendBroadcast(intent);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private void enforceTrustedCaller() {
        Context ctx = getContext();
        int callingUid = Binder.getCallingUid();
        int myUid = Process.myUid();
        String[] pkgs = null;
        if (ctx != null && callingUid != myUid && callingUid != Process.SYSTEM_UID) {
            PackageManager pm = ctx.getPackageManager();
            if (pm != null) {
                try {
                    pkgs = pm.getPackagesForUid(callingUid);
                } catch (RuntimeException ignored) {
                }
            }
        }
        if (!isAllowedCaller(callingUid, myUid, pkgs)) {
            throw new SecurityException("Caller UID " + callingUid + " is not permitted to access rear-screen provider");
        }
    }

    private XiaomiRearCardController resolveController() {
        Context ctx = getContext();
        if (ctx == null) return null;
        Context appCtx = ctx.getApplicationContext();
        if (appCtx instanceof GarageApp garageApp) {
            return garageApp.xiaomiRearCard();
        }
        return null;
    }

    @Override
    public Cursor query(
            Uri uri,
            String[] projection,
            String selection,
            String[] selectionArgs,
            String sortOrder) {
        enforceTrustedCaller();
        String endpoint = uri == null ? "" : (uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment());
        XiaomiRearCardController ctrl = resolveController();

        switch (endpoint) {
            case PATH_STATE:
                return buildStateCursor(ctrl == null ? MamlSnapshot.emptyFallback() : ctrl.snapshotForMamlProvider());
            case PATH_VISUALS:
                return buildVisualsCursor(ctrl == null ? MamlSnapshot.emptyFallback() : ctrl.snapshotForMamlProvider());
            case PATH_ICONS:
                return buildIconsCursor(ctrl == null ? MamlSnapshot.emptyFallback() : ctrl.snapshotForMamlProvider());
            case PATH_FACE:
                return buildFaceCursor(ctrl == null
                        ? XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE
                        : ctrl.currentFaceUiSnapshot());
            case PATH_ACTION:
                return handleActionQuery(uri, ctrl);
            default:
                return new MatrixCursor(ACTION_COLUMNS, 0);
        }
    }

    private static Cursor buildStateCursor(MamlSnapshot snap) {
        MamlSnapshot s = snap == null ? MamlSnapshot.emptyFallback() : snap;
        MatrixCursor cursor = new MatrixCursor(STATE_COLUMNS, 1);
        int[] vis = s.slotVisible() != null && s.slotVisible().length >= 4
                ? s.slotVisible() : new int[]{0, 0, 0, 0};
        int[] st = s.slotStateCode() != null && s.slotStateCode().length >= 4
                ? s.slotStateCode() : new int[]{3, 3, 3, 3};
        cursor.addRow(new Object[]{
                s.title() == null ? "" : s.title(),
                s.aodTitle() == null ? "" : s.aodTitle(),
                s.hero() == null ? "--" : s.hero(),
                s.subtitle() == null ? "" : s.subtitle(),
                s.aodSubtitle() == null ? "" : s.aodSubtitle(),
                s.subtitleColorHex() == null ? "#B8FFFFFF" : s.subtitleColorHex(),
                s.multiSwitchable() ? 1 : 0,
                s.armed() ? 1 : 0,
                s.busy() ? 1 : 0,
                s.showButtonBackground() ? 1 : 0,
                vis[0], vis[1], vis[2], vis[3],
                st[0], st[1], st[2], st[3],
                s.envModeCode(),
                s.envDateLine() == null ? "" : s.envDateLine(),
                s.envWeatherLine() == null ? "" : s.envWeatherLine(),
                s.envWeatherCategoryCode(),
                s.envWeatherColorHex() == null ? "#F2FFFFFF" : s.envWeatherColorHex()
        });
        return cursor;
    }

    private static Cursor buildVisualsCursor(MamlSnapshot snap) {
        MamlSnapshot s = snap == null ? MamlSnapshot.emptyFallback() : snap;
        MatrixCursor cursor = new MatrixCursor(VISUALS_COLUMNS, 1);
        byte[] bg = s.bgPng();
        byte[] rings = s.ringsPng();
        byte[] aodRings = s.aodRingsPng() != null ? s.aodRingsPng() : rings;
        byte[] car = s.carPng();
        cursor.addRow(new Object[]{
                bg,
                rings,
                aodRings,
                car,
                (bg != null && bg.length > 0) ? 1 : 0,
                (rings != null && rings.length > 0) ? 1 : 0,
                (car != null && car.length > 0) ? 1 : 0
        });
        return cursor;
    }

    private static Cursor buildIconsCursor(MamlSnapshot snap) {
        MamlSnapshot s = snap == null ? MamlSnapshot.emptyFallback() : snap;
        MatrixCursor cursor = new MatrixCursor(ICONS_COLUMNS, 1);
        byte[][] icons = s.slotIconPngs() != null && s.slotIconPngs().length >= 4
                ? s.slotIconPngs() : new byte[4][];
        cursor.addRow(new Object[]{icons[0], icons[1], icons[2], icons[3]});
        return cursor;
    }

    private static Cursor buildFaceCursor(XiaomiRearFaceAuthCoordinator.FaceUiSnapshot face) {
        XiaomiRearFaceAuthCoordinator.FaceUiSnapshot f =
                face == null ? XiaomiRearFaceAuthCoordinator.FaceUiSnapshot.IDLE : face;
        MatrixCursor cursor = new MatrixCursor(FACE_COLUMNS, 1);
        int code = f.state() == null ? 0 : f.state().wireCode;
        cursor.addRow(new Object[]{
                code,
                f.title() == null ? "" : f.title(),
                f.hint() == null ? "" : f.hint(),
                f.canRetry() ? 1 : 0
        });
        return cursor;
    }

    private Cursor handleActionQuery(Uri uri, XiaomiRearCardController ctrl) {
        MatrixCursor cursor = new MatrixCursor(ACTION_COLUMNS, 1);
        if (uri == null || ctrl == null) {
            cursor.addRow(new Object[]{0});
            return cursor;
        }
        String op = uri.getQueryParameter("op");
        if (op == null || op.isEmpty() || "noop".equals(op)) {
            cursor.addRow(new Object[]{0});
            return cursor;
        }
        String slotParam = uri.getQueryParameter("slot");
        int parsedSlot = -1;
        if (slotParam != null) {
            try {
                parsedSlot = Integer.parseInt(slotParam.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        final int slotIndex = parsedSlot;
        mainHandler.post(() -> ctrl.handleMamlProviderAction(op, slotIndex));
        cursor.addRow(new Object[]{1});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.otrong.rearscreen";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read/action-only rear-screen provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read/action-only rear-screen provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read/action-only rear-screen provider");
    }
}
