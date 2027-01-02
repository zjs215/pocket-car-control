package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-local, event-driven post-departure vehicle alert manager.
 *
 * <p>Operates with zero background polling: triggers strictly on car Bluetooth audio
 * {@code ACTION_ACL_DISCONNECTED} followed by a single delayed widget check, plus passive
 * auto-dismissal whenever the hosted widget reports the issue resolved.
 */
final class SmartVehicleAlerts {
    static final String CHANNEL_ID = "smart_vehicle_alerts";
    static final int UNLOCK_ALERT_NOTIFICATION_ID = 4101;
    static final int LOW_BATTERY_ALERT_NOTIFICATION_ID = 4102;
    private static final int DEPARTURE_ALARM_REQUEST_CODE = 4103;
    static final int PERMISSION_REQUEST_CODE = MainActivityRequestCodes.SMART_ALERTS_PERMISSION_REQUEST;

    static final int DEFAULT_DELAY_MINUTES = 3;
    static final int DEFAULT_LOW_BATTERY_THRESHOLD = 20;
    static final int[] ALLOWED_DELAY_MINUTES = {2, 3, 5};
    static final int[] ALLOWED_BATTERY_THRESHOLDS = {15, 20, 25, 30};

    /** Active departure evaluation window after car audio disconnect (15 minutes). */
    static final long ACTIVE_DEPARTURE_WINDOW_MS = 15L * 60_000L;
    private static final long TEMP_LISTEN_RELEASE_MS = 15_000L;

    private static final String PREFIX = "smartAlerts.";
    private static final String OWNER = PREFIX + "pendingOwner";
    private static final String CARD = PREFIX + "pendingCard";
    private static final String DEPARTURE = PREFIX + "pendingAt";
    private static final String MIGRATED = PREFIX + "vehicleScopesV1";
    private static final String CHECKED = PREFIX + "checkedAt";
    private static final String UNCONFIRMED = PREFIX + "unconfirmedAt";

    record Departure(String owner, int card, long time) {
        boolean matches(String current, int primaryCard, long now, int delayMinutes) {
            return !owner.isBlank() && owner.equals(current) && card > 0 && card == primaryCard
                    && time > 0 && now >= time && now - time >= delayMinutes * 60_000L
                    && now - time <= ACTIVE_DEPARTURE_WINDOW_MS;
        }
    }
    private static final List<String> LOCKED_SAFE_TOKENS = List.of(
            "已上锁", "已锁车", "已闭锁", "已落锁", "车门已锁", "设防中");
    private static final List<String> UNLOCKED_TOKENS = List.of(
            "未上锁", "未锁车", "未闭锁", "未落锁", "已解锁", "车锁未关");
    private static final List<String> AJAR_TOKENS = List.of(
            "车门未关", "车窗未关", "天窗未关", "后备箱未关", "后备厢未关", "尾门未关",
            "前备箱未关", "前备厢未关", "引擎盖未关", "机盖未关",
            "车门开启", "车窗开启", "尾门开启", "后备箱开启", "后备厢开启", "天窗开启");

    record Config(boolean unlockedEnabled,
                  int delayMinutes,
                  boolean lowBatteryEnabled,
                  int lowBatteryThreshold,
                  String carAudioAddress,
                  String carAudioName) {
        Config {
            delayMinutes = sanitizeDelayMinutes(delayMinutes);
            lowBatteryThreshold = sanitizeBatteryThreshold(lowBatteryThreshold);
            carAudioAddress = normalizeMac(carAudioAddress);
            carAudioName = carAudioName == null ? "" : carAudioName.trim();
        }

        boolean anyEnabled() {
            return unlockedEnabled || lowBatteryEnabled;
        }
    }

    record AlertNotice(String title, String body, String dedupStamp) {}

    record Evaluation(AlertNotice unlockedAlert,
                      AlertNotice lowBatteryAlert,
                      boolean resolvedUnlocked,
                      boolean resolvedLowBattery) {}

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final Handler main;
    private final Runnable inProcessDepartureCheck = this::runScheduledDepartureCheck;
    private final Runnable releaseTempWidgetListen = this::onReviewTimeout;
    private final Runnable expire = this::expireReview;
    private boolean tempWidgetListening;
    private boolean unlockedNoticePosted;
    private boolean lowBatteryNoticePosted;

    SmartVehicleAlerts(GarageApp app, SharedPreferences prefs, Handler main) {
        this.app = app;
        this.prefs = prefs;
        this.main = main;
        migrateVehicleSettings();
        syncManifestReceiver();
    }

    static String normalizeMac(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return GenericKeyProfile.normalizeMac(raw.trim().replace('-', ':'));
    }

    static int sanitizeDelayMinutes(int minutes) {
        for (int candidate : ALLOWED_DELAY_MINUTES) {
            if (candidate == minutes) return candidate;
        }
        return DEFAULT_DELAY_MINUTES;
    }

    static int sanitizeBatteryThreshold(int threshold) {
        for (int candidate : ALLOWED_BATTERY_THRESHOLDS) {
            if (candidate == threshold) return candidate;
        }
        return DEFAULT_LOW_BATTERY_THRESHOLD;
    }

    private static String key(String brandId, String suffix) {
        String cleanBrand = (brandId == null || brandId.isBlank()) ? "default" : brandId.trim();
        return PREFIX + cleanBrand + "." + suffix;
    }

    static Config readConfig(SharedPreferences prefs, String brandId) {
        if (prefs == null) {
            return new Config(false, DEFAULT_DELAY_MINUTES, false, DEFAULT_LOW_BATTERY_THRESHOLD, "", "");
        }
        return new Config(
                prefs.getBoolean(key(brandId, "unlockedEnabled"), false),
                prefs.getInt(key(brandId, "delayMinutes"), DEFAULT_DELAY_MINUTES),
                prefs.getBoolean(key(brandId, "lowBatteryEnabled"), false),
                prefs.getInt(key(brandId, "lowBatteryThreshold"), DEFAULT_LOW_BATTERY_THRESHOLD),
                prefs.getString(key(brandId, "carAudioAddress"), ""),
                prefs.getString(key(brandId, "carAudioName"), ""));
    }

    static void writeConfig(SharedPreferences prefs, String brandId, Config config) {
        if (prefs == null || config == null) return;
        prefs.edit()
                .putBoolean(key(brandId, "unlockedEnabled"), config.unlockedEnabled())
                .putInt(key(brandId, "delayMinutes"), config.delayMinutes())
                .putBoolean(key(brandId, "lowBatteryEnabled"), config.lowBatteryEnabled())
                .putInt(key(brandId, "lowBatteryThreshold"), config.lowBatteryThreshold())
                .putString(key(brandId, "carAudioAddress"), config.carAudioAddress())
                .putString(key(brandId, "carAudioName"), config.carAudioName())
                .apply();
    }

    static boolean anyBrandEnabled(SharedPreferences prefs) {
        if (prefs == null) return false;
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String k = entry.getKey();
            if (k != null && k.startsWith(PREFIX + "vehicle.")
                    && (k.endsWith(".unlockedEnabled") || k.endsWith(".lowBatteryEnabled"))
                    && Boolean.TRUE.equals(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves the effective car audio MAC address to match on {@code ACTION_ACL_DISCONNECTED}:
     * explicit Smart Alerts choice takes precedence, then active brand's Bluetooth Key car audio MAC,
     * or empty string for automatic car-audio class/brand matching.
     */
    static String resolveEffectiveCarAudioAddress(SharedPreferences prefs, BrandConfig brand, Config config) {
        if (config != null && !config.carAudioAddress().isEmpty()) {
            return config.carAudioAddress();
        }
        if (prefs == null) return "";
        TopHeaderAndCarAudioPolicy.CarAudioBinding unified =
                TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, brand);
        if (unified.isBound()) return unified.address();
        if (brand == null) return "";
        if (brand == BrandConfig.GALAXY) {
            return normalizeMac(prefs.getString(GalaxyProximity.CAR_AUDIO_ADDRESS, ""));
        }
        if (brand == BrandConfig.LYNKCO) {
            return normalizeMac(prefs.getString(LynkKeyAutomation.CAR_AUDIO_ADDRESS, ""));
        }
        return normalizeMac(prefs.getString(GenericKeyAutomation.KEY_CAR_AUDIO_ADDRESS, ""));
    }

    static String resolveInheritedCarAudioName(SharedPreferences prefs, BrandConfig brand) {
        if (prefs == null) return "";
        TopHeaderAndCarAudioPolicy.CarAudioBinding unified =
                TopHeaderAndCarAudioPolicy.resolveInheritedForActiveVehicle(prefs, brand);
        if (unified.isBound()) return unified.name();
        if (brand == null) return "";
        String raw;
        if (brand == BrandConfig.GALAXY) {
            raw = prefs.getString(GalaxyProximity.CAR_AUDIO_NAME, "");
        } else if (brand == BrandConfig.LYNKCO) {
            raw = prefs.getString(LynkKeyAutomation.CAR_AUDIO_NAME, "");
        } else {
            raw = prefs.getString(GenericKeyAutomation.KEY_CAR_AUDIO_NAME, "");
        }
        return raw == null ? "" : raw.trim();
    }

    static boolean matchesTargetCarAudio(String configuredMac,
                                         String deviceAddress,
                                         String deviceName,
                                         int deviceType,
                                         boolean wearableOrPeripheral,
                                         boolean carAudioBluetoothClass,
                                         String activeBrandName) {
        String addr = normalizeMac(deviceAddress);
        if (addr.isEmpty()) return false;
        String target = normalizeMac(configuredMac);
        if (!target.isEmpty()) {
            return target.equals(addr);
        }
        if (deviceType == BluetoothDevice.DEVICE_TYPE_LE || wearableOrPeripheral) {
            return false;
        }
        if (carAudioBluetoothClass) return true;
        return matchesLikelyCarAudioName(deviceName, activeBrandName);
    }

    static boolean matchesLikelyCarAudioName(String deviceName, String activeBrandName) {
        if (deviceName == null || deviceName.isBlank()) return false;
        String upper = deviceName.trim().toUpperCase(Locale.ROOT);
        if (BrandPackDsl.matchesRegisteredCarAudioKeyword(upper)) return true;
        if (activeBrandName != null && !activeBrandName.isBlank()) {
            String brandTrimmed = activeBrandName.trim().toUpperCase(Locale.ROOT);
            if (brandTrimmed.length() >= 2 && upper.contains(brandTrimmed)) {
                return true;
            }
        }
        return upper.contains("CAR") || upper.contains("AUTO") || upper.contains("VEHICLE")
                || upper.contains("ZEEKR") || upper.contains("GEELY") || upper.contains("BYD")
                || upper.contains("NIO") || upper.contains("XIAOMI") || upper.contains("XPENG")
                || upper.contains("DEEPAL") || upper.contains("LIXIANG") || upper.contains("VOLVO")
                || upper.contains("CHANGAN") || upper.contains("HONGQI") || upper.contains("AVATR")
                || upper.contains("VOYAH") || upper.contains("LYNK") || upper.contains("GALAXY")
                || upper.contains("TESLA") || upper.contains("AITO") || upper.contains("LEAPMOTOR")
                || upper.contains("领克") || upper.contains("银河") || upper.contains("极氪")
                || upper.contains("比亚迪") || upper.contains("深蓝") || upper.contains("理想")
                || upper.contains("蔚来") || upper.contains("小鹏") || upper.contains("问界")
                || upper.contains("零跑") || upper.contains("腾势") || upper.contains("方程豹")
                || upper.contains("阿维塔") || upper.contains("岚图") || upper.contains("车载");
    }

    private static final java.util.regex.Pattern PHYSICAL_AJAR = java.util.regex.Pattern.compile(
            "(?:车门|左前门|右前门|左后门|右后门|前备[箱厢]|后备[箱厢]|尾门|引擎盖|机盖)"
                    + "[\\s：:]*(?:未关|未闭|没关|已?开启|已?打开)");

    /** Window ventilation still counts for the general reminder, never for this interlock. */
    static boolean detectDoorOrTrunkAjar(String widgetText) {
        return widgetText != null && PHYSICAL_AJAR.matcher(widgetText).find();
    }

    static String detectAjarWarning(String motion) {
        if (motion == null || motion.isBlank()) return "";
        String text = motion.trim();
        for (String token : AJAR_TOKENS) {
            if (!text.contains(token)) continue;
            String part = token.substring(0, token.length() - 2);
            if (text.contains(part + "全部关闭") || text.contains(part + "均已关闭")
                    || text.contains(part + "已关闭")) return part + "待核对";
            return token;
        }
        return "";
    }

    static boolean motionExplicitlyUnlocked(String motion) {
        if (motion == null || motion.isBlank()) return false;
        String text = motion.trim();
        for (String token : UNLOCKED_TOKENS) {
            if (text.contains(token)) return true;
        }
        return false;
    }

    static boolean motionExplicitlyLocked(String motion) {
        if (motion == null || motion.isBlank()) return false;
        String text = motion.trim();
        if (motionExplicitlyUnlocked(text)) return false;
        for (String token : LOCKED_SAFE_TOKENS) {
            if (text.contains(token)) return true;
        }
        return false;
    }

    /**
     * Pure JVM evaluator for departure unlocked/ajar and low-battery unplugged conditions.
     *
     * @param lockControlDirection {@link ControlDirection#LOCK} means tapping the widget button will
     *                             perform LOCK (i.e. vehicle is currently UNLOCKED);
     *                             {@link ControlDirection#UNLOCK} means vehicle is currently LOCKED.
     */
    static Evaluation evaluate(Config config,
                               String vehicleTitle,
                               VehicleStatus status,
                               ControlDirection lockControlDirection,
                               boolean pluggedIn,
                               long departureAtMs) {
        if (config == null || !config.anyEnabled() || status == null) {
            return new Evaluation(null, null, false, false);
        }
        boolean hasAnyReading = status.updatedAt() > 0
                || status.electricPercent() != null
                || (status.motion() != null && !status.motion().isBlank())
                || lockControlDirection != null;
        if (!hasAnyReading) {
            return new Evaluation(null, null, false, false);
        }
        // An old reading cannot establish or resolve a post-departure warning.
        if (status.updatedAt() <= 0L || (departureAtMs > 0L && status.updatedAt() < departureAtMs)) {
            return new Evaluation(null, null, false, false);
        }

        String displayTitle = (vehicleTitle == null || vehicleTitle.isBlank()) ? "爱车" : vehicleTitle.trim();
        String motion = status.motion() == null ? "" : status.motion().trim();
        boolean effectivePlugged = !VehiclePlugState.explicitlyUnplugged(motion)
                && (pluggedIn || VehiclePlugState.indicatesPlug(motion));
        String stampBase = departureAtMs > 0L
                ? ("dep:" + departureAtMs)
                : ("upd:" + (status.updatedAt() > 0L ? status.updatedAt() : motion.hashCode()));

        String ajarToken = detectAjarWarning(motion);
        boolean explicitUnlocked = motionExplicitlyUnlocked(motion);
        boolean explicitLocked = motionExplicitlyLocked(motion);
        boolean statefulUnlocked = lockControlDirection == ControlDirection.LOCK && !explicitLocked;
        boolean statefulLocked = lockControlDirection == ControlDirection.UNLOCK && !explicitUnlocked;

        boolean isUnlockedOrAjar = !ajarToken.isEmpty() || explicitUnlocked || statefulUnlocked;
        boolean resolvedUnlocked = ajarToken.isEmpty() && (explicitLocked || statefulLocked);

        AlertNotice unlockedAlert = null;
        if (config.unlockedEnabled() && departureAtMs > 0L && isUnlockedOrAjar) {
            String title;
            String body;
            if (!ajarToken.isEmpty()) {
                title = displayTitle + (ajarToken.endsWith("待核对") ? "门窗状态待核对" : "门窗未关提醒");
                body = "车载蓝牙已断开 " + config.delayMinutes() + " 分钟，小组件显示「"
                        + ajarToken + "」，请及时核对车况。";
            } else {
                title = displayTitle + "离车未落锁提醒";
                body = "车载蓝牙已断开 " + config.delayMinutes()
                        + " 分钟，小组件显示车辆仍处于未上锁状态，请点击核对或锁车。";
            }
            unlockedAlert = new AlertNotice(title, body, stampBase + ":unlock:" + ajarToken);
        }

        Integer soc = status.electricPercent();
        boolean isLowBatteryUnplugged = soc != null
                && soc > 0
                && soc <= config.lowBatteryThreshold()
                && !effectivePlugged;
        boolean resolvedLowBattery = effectivePlugged
                || (soc != null && soc > config.lowBatteryThreshold());

        AlertNotice lowBatteryAlert = null;
        if (config.lowBatteryEnabled() && departureAtMs > 0L && isLowBatteryUnplugged) {
            String rangeSuffix = (status.electricKm() != null && status.electricKm() > 0)
                    ? "（纯电续航约 " + status.electricKm() + " km）"
                    : "";
            String title = displayTitle + "低电量未插枪提醒";
            String body = "离车后剩余电量 " + soc + "%" + rangeSuffix
                    + "，低于设定阈值 " + config.lowBatteryThreshold() + "% 且未插枪充电，请留意补能。";
            lowBatteryAlert = new AlertNotice(title, body, stampBase + ":soc:" + soc);
        }

        return new Evaluation(unlockedAlert, lowBatteryAlert, resolvedUnlocked, resolvedLowBattery);
    }

    static String scope(String vehicleId) {
        return vehicleId == null || vehicleId.isBlank() ? "" : "vehicle." + vehicleId;
    }

    private String currentScope() {
        return scope(app.activeVehicleId());
    }

    static Config migrateConfig(Config previous, int count) {
        if (count == 1) return previous;
        return new Config(false, previous.delayMinutes(), false, previous.lowBatteryThreshold(), "", "");
    }

    private void migrateVehicleSettings() {
        if (prefs.getBoolean(MIGRATED, false)) return;
        var vehicles = app.boundVehicles();
        var editor = prefs.edit();
        for (VehicleProfile vehicle : vehicles) {
            String brand = vehicle.brandId();
            if (!prefs.contains(key(brand, "unlockedEnabled")) && !prefs.contains(key(brand, "lowBatteryEnabled"))) continue;
            String owner = scope(vehicle.vehicleId());
            int count = (int) vehicles.stream().filter(v -> v.brandId().equals(brand)).count();
            Config previous = readConfig(prefs, brand);
            writeConfig(prefs, owner, migrateConfig(previous, count));
            if (count > 1 && previous.anyEnabled()) editor.putBoolean(key(owner, "review"), true);
            editor.remove(key(brand, "pendingDepartureAtMs"));
        }
        // Legacy pending checks have no reliable vehicle or widget identity.
        editor.putBoolean(MIGRATED, true).apply();
    }

    Config currentConfig() {
        String owner = currentScope();
        return readConfig(owner.isEmpty() ? null : prefs, owner);
    }

    String settingsSubtitle() {
        if (app.needsBrandSelection()) return "请先选择车辆品牌";
        Config cfg = currentConfig();
        if (prefs.getBoolean(key(currentScope(), "review"), false)) return "同品牌多车，请为本车重新确认离车提醒";
        if (!cfg.anyEnabled()) return "已关闭";
        List<String> parts = new ArrayList<>();
        if (cfg.unlockedEnabled()) parts.add("离车 " + cfg.delayMinutes() + " 分钟核对锁和门窗");
        if (cfg.lowBatteryEnabled()) parts.add("≤" + cfg.lowBatteryThreshold() + "% 未插枪");
        return "已开启：" + String.join(" · ", parts);
    }

    void syncManifestReceiver() {
        SmartVehicleAlertReceiver.syncEnabled(app, anyBrandEnabled(prefs));
    }

    void onBrandChanged() {
        boolean pending = prefs.contains(DEPARTURE);
        cancelPendingCheck(true);
        dismissNotifications(true, true);
        if (pending) app.appendEvent("离车检查已取消", "座驾已切换，请在原车核对车况", false);
        syncManifestReceiver();
    }

    @SuppressLint("MissingPermission")
    void onBluetoothAclDisconnected(BluetoothDevice device) {
        if (app.needsBrandSelection()) return;
        Config cfg = currentConfig();
        if (!cfg.anyEnabled() || !matchesDevice(device, cfg)) return;
        ParkingReminder.offer(app);

        if (currentScope().isEmpty() || app.widgets == null || app.widgets.primary() == null) return;
        cancelPendingCheck(true);
        dismissNotifications(true, true);
        long nowWall = System.currentTimeMillis();
        prefs.edit().putString(OWNER, currentScope()).putInt(CARD, app.widgets.primary().id)
                .putLong(DEPARTURE, nowWall).apply();
        long delayMs = cfg.delayMinutes() * 60_000L;
        scheduleAlarm(delayMs);
        main.removeCallbacks(inProcessDepartureCheck);
        main.postDelayed(inProcessDepartureCheck, delayMs);
        main.postDelayed(expire, ACTIVE_DEPARTURE_WINDOW_MS + 1);
        app.changed();
    }

    @SuppressLint("MissingPermission")
    void onBluetoothAclConnected(BluetoothDevice device) {
        if (app.needsBrandSelection()) return;
        Config cfg = currentConfig();
        if (!matchesDevice(device, cfg)) return;
        cancelPendingCheck(true);
        dismissNotifications(true, true);
        app.changed();
    }

    void onDepartureAlarmFired() {
        main.post(inProcessDepartureCheck);
    }

    private Departure pending() {
        return new Departure(prefs.getString(OWNER, ""), prefs.getInt(CARD, 0), prefs.getLong(DEPARTURE, 0L));
    }

    private boolean due(Departure departure, Config cfg) {
        return cfg.anyEnabled() && app.widgets != null && app.widgets.primary() != null
                && departure.matches(currentScope(), app.widgets.primary().id, System.currentTimeMillis(), cfg.delayMinutes());
    }

    private boolean matchesActiveCard(Departure round) {
        return !app.needsBrandSelection() && app.widgets != null && app.widgets.primary() != null
                && round.card() == app.widgets.primary().id && round.owner().equals(currentScope());
    }

    DepartureGuard.Report currentReport() {
        if (!prefs.contains(DEPARTURE) || tempWidgetListening) return null;
        Departure round = pending();
        Config cfg = currentConfig();
        if (prefs.getLong(CHECKED, 0) != round.time() || !due(round, cfg)) return null;
        return inspect(cfg, round);
    }

    private DepartureGuard.Report inspect(Config cfg, Departure round) {
        boolean trusted = app.evaluateActiveAntiCrossover().allowCacheWrite();
        VehicleStatus status = trusted ? app.widgets.read() : VehicleStatus.EMPTY;
        BrandAdapter.Control lock = trusted ? app.widgets.resolve().get(CarAction.LOCK) : null;
        ControlDirection direction = lock == null || lock.target() == null ? null : lock.target().direction();
        boolean observed = (app.brand.pack != null && app.brand.pack.hostObservedTime())
                || (status.updatedLabel() != null && status.updatedLabel().startsWith("同步于 "));
        return DepartureGuard.inspect(cfg, app.vehicleName(), status, direction, trusted && app.vehiclePluggedIn(),
                observed, round.time(), System.currentTimeMillis());
    }

    void onAppStateChanged() {
        if (!prefs.contains(DEPARTURE)) return;
        Departure round = pending();
        if (!matchesActiveCard(round) || !currentConfig().anyEnabled()
                || System.currentTimeMillis() - round.time() > ACTIVE_DEPARTURE_WINDOW_MS) {
            cancelPendingCheck(true);
            dismissNotifications(true, true);
            return;
        }
        DepartureGuard.Report report = currentReport();
        if (report == null) return;
        Evaluation eval = report.notices();
        if (report.fresh()) {
            if (prefs.getLong(UNCONFIRMED, 0) == round.time()) {
                dismissNotifications(true, false);
                prefs.edit().remove(UNCONFIRMED).apply();
            }
            if (eval.resolvedUnlocked() && unlockedNoticePosted) dismissNotifications(true, false);
            if (eval.resolvedLowBattery() && lowBatteryNoticePosted) dismissNotifications(false, true);
            dispatchNoticesIfNeeded(round.owner(), eval);
        } else if (prefs.getLong(UNCONFIRMED, 0) != round.time()) {
            prefs.edit().putLong(UNCONFIRMED, round.time()).apply();
            AlertNotice notice = new AlertNotice(app.vehicleName() + "离车待核对",
                    report.brief() + "，请打开小组件核对。", "dep:" + round.time());
            postSystemNotification(UNLOCK_ALERT_NOTIFICATION_ID, notice);
            app.appendEvent(notice.title(), notice.body(), true);
        }
    }

    private void runScheduledDepartureCheck() {
        Departure round = pending();
        Config cfg = currentConfig();
        if (!matchesActiveCard(round) || !cfg.anyEnabled() || isConfiguredCarAudioConnectedNow(cfg)) {
            cancelPendingCheck(true);
            dismissNotifications(true, true);
            return;
        }
        if (!due(round, cfg)) return;
        long checked = prefs.getLong(CHECKED, 0L);
        if (checked == round.time()) {
            // An alarm may arrive after the in-process timer or a process restart.
            if (!tempWidgetListening) onAppStateChanged();
            return;
        }
        boolean allowed = !app.brand.readOnly() && app.actions != null
                && !GenericKeyEligibility.blockedByForegroundLaunch(app.brand, app.actions.confirmations)
                && app.widgets.hasRefreshButton() && app.evaluateActiveAntiCrossover().allowCacheWrite();
        boolean refresh = DepartureGuard.canRefresh(round, checked, allowed, inspect(cfg, round).fresh());
        prefs.edit().putLong(CHECKED, round.time()).apply();
        if (!refresh) {
            app.changed();
            return;
        }
        beginTempWidgetListen();
        app.actions.refresh((state, note) -> {
            if (!tempWidgetListening || !round.equals(pending())) return;
            finishTempWidgetListen();
            if (due(round, cfg) && cfg.equals(currentConfig())) app.changed();
        });
    }

    private void dispatchNoticesIfNeeded(String brandId, Evaluation eval) {
        if (eval == null) return;
        if (eval.unlockedAlert() != null) {
            String lastStamp = prefs.getString(key(brandId, "lastUnlockAlertStamp"), "");
            if (!eval.unlockedAlert().dedupStamp().equals(lastStamp)) {
                prefs.edit().putString(key(brandId, "lastUnlockAlertStamp"), eval.unlockedAlert().dedupStamp()).apply();
                if (postSystemNotification(UNLOCK_ALERT_NOTIFICATION_ID, eval.unlockedAlert())) {
                    unlockedNoticePosted = true;
                }
                app.appendEvent(eval.unlockedAlert().title(), eval.unlockedAlert().body(), true);
            }
        }
        if (eval.lowBatteryAlert() != null) {
            String lastStamp = prefs.getString(key(brandId, "lastLowBatteryAlertStamp"), "");
            if (!eval.lowBatteryAlert().dedupStamp().equals(lastStamp)) {
                prefs.edit().putString(key(brandId, "lastLowBatteryAlertStamp"), eval.lowBatteryAlert().dedupStamp()).apply();
                if (postSystemNotification(LOW_BATTERY_ALERT_NOTIFICATION_ID, eval.lowBatteryAlert())) {
                    lowBatteryNoticePosted = true;
                }
                app.appendEvent(eval.lowBatteryAlert().title(), eval.lowBatteryAlert().body(), true);
            }
        }
    }

    private boolean postSystemNotification(int notificationId, AlertNotice alert) {
        if (Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL_ID, "离车与电量主动提醒", NotificationManager.IMPORTANCE_HIGH));

        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        Intent openAppIntent = new Intent(app, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openApp = PendingIntent.getActivity(app, notificationId, openAppIntent, flags);

        String publicAlertTitle = notificationId == UNLOCK_ALERT_NOTIFICATION_ID
                ? "车辆未上锁提醒"
                : "车辆低电量提醒";
        Notification.Builder builder = new Notification.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(alert.title())
                .setContentText(alert.body())
                .setStyle(new Notification.BigTextStyle().bigText(alert.body()))
                .setContentIntent(openApp)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(GalaxyLiveIsland.buildLockscreenPublicSummary(
                        app, CHANNEL_ID, R.drawable.ic_garage,
                        publicAlertTitle, "解锁手机查看车辆状态详情", openApp))
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "打开口袋车控", openApp).build());

        Intent officialLaunch = app.brand.packageName.isEmpty() ? null
                : app.getPackageManager().getLaunchIntentForPackage(app.brand.packageName);
        if (officialLaunch != null) {
            officialLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent openOfficial = PendingIntent.getActivity(
                    app, notificationId + 100, officialLaunch, flags);
            String officialTitle = "打开" + (app.brand.appName.isEmpty() ? app.brand.name : app.brand.appName);
            builder.addAction(new Notification.Action.Builder(null, officialTitle, openOfficial).build());
        }
        manager.notify(notificationId, builder.build());
        return true;
    }

    private void dismissNotifications(boolean unlock, boolean lowBattery) {
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (manager != null) {
            if (unlock) manager.cancel(UNLOCK_ALERT_NOTIFICATION_ID);
            if (lowBattery) manager.cancel(LOW_BATTERY_ALERT_NOTIFICATION_ID);
        }
        if (unlock) unlockedNoticePosted = false;
        if (lowBattery) lowBatteryNoticePosted = false;
    }

    private void expireReview() {
        if (prefs.contains(DEPARTURE)) app.changed();
    }

    private void onReviewTimeout() {
        if (!tempWidgetListening) return;
        finishTempWidgetListen();
        app.changed();
    }

    private void beginTempWidgetListen() {
        if (app.widgets == null) return;
        tempWidgetListening = true;
        app.widgets.setListening(true);
        main.removeCallbacks(releaseTempWidgetListen);
        main.postDelayed(releaseTempWidgetListen, TEMP_LISTEN_RELEASE_MS);
    }

    private void finishTempWidgetListen() {
        main.removeCallbacks(releaseTempWidgetListen);
        if (!tempWidgetListening) return;
        tempWidgetListening = false;
        app.updateWidgetListening();
    }

    private void scheduleAlarm(long delayMs) {
        AlarmManager alarm = app.getSystemService(AlarmManager.class);
        if (alarm == null) return;
        PendingIntent pi = departureAlarmPendingIntent(PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (pi == null) return;
        long triggerAtElapsed = SystemClock.elapsedRealtime() + Math.max(5_000L, delayMs);
        try {
            alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsed, pi);
        } catch (RuntimeException ignored) {
        }
    }

    private void cancelPendingCheck(boolean clearStoredTimestamp) {
        main.removeCallbacks(expire);
        main.removeCallbacks(inProcessDepartureCheck);
        finishTempWidgetListen();
        AlarmManager alarm = app.getSystemService(AlarmManager.class);
        PendingIntent pi = departureAlarmPendingIntent(PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE);
        if (alarm != null && pi != null) {
            try {
                alarm.cancel(pi);
                pi.cancel();
            } catch (RuntimeException ignored) {
            }
        }
        if (clearStoredTimestamp) clearPendingDepartureTimestamp();
    }

    private void clearPendingDepartureTimestamp() {
        prefs.edit().remove(OWNER).remove(CARD).remove(DEPARTURE).remove(CHECKED).remove(UNCONFIRMED).apply();
    }

    private PendingIntent departureAlarmPendingIntent(int flags) {
        Intent intent = new Intent(app, SmartVehicleAlertReceiver.class)
                .setAction(SmartVehicleAlertReceiver.ACTION_CHECK_DEPARTURE);
        return PendingIntent.getBroadcast(app, DEPARTURE_ALARM_REQUEST_CODE, intent, flags);
    }

    @SuppressLint("MissingPermission")
    private boolean matchesDevice(BluetoothDevice device, Config cfg) {
        if (device == null || !GenericKeyCarAudioMonitor.canConnectBluetooth(app)) return false;
        try {
            String addr = device.getAddress();
            String name = device.getName();
            int type = device.getType();
            BluetoothClass btClass = device.getBluetoothClass();
            boolean wearableOrPeripheral = GenericKeyCarAudioMonitor.isLikelyWearableOrPeripheral(btClass);
            boolean carClass = btClass != null
                    && (btClass.getDeviceClass() == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                    || btClass.getDeviceClass() == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE);
            String targetMac = resolveEffectiveCarAudioAddress(prefs, app.brand, cfg);
            return matchesTargetCarAudio(targetMac, addr, name, type, wearableOrPeripheral, carClass, app.brand.name);
        } catch (RuntimeException denied) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private boolean isConfiguredCarAudioConnectedNow(Config cfg) {
        if (!GenericKeyCarAudioMonitor.canConnectBluetooth(app)) return false;
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) return false;
        String targetMac = resolveEffectiveCarAudioAddress(prefs, app.brand, cfg);
        try {
            if (!targetMac.isEmpty()) {
                BluetoothDevice device = adapter.getRemoteDevice(targetMac);
                return GenericKeyCarAudioMonitor.queryDeviceConnectedFallback(manager, device);
            }
            for (GenericKeyCarAudioMonitor.BondedCandidate candidate
                    : GenericKeyCarAudioMonitor.listBondedCarAudioCandidates(app)) {
                if (candidate.connected()
                        && (candidate.likelyCarAudio()
                        || matchesLikelyCarAudioName(candidate.name(), app.brand.name))) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    void showSettingsDialog(Activity activity, ThemeDialogs dialogs, PhoneUiKit ui, Runnable onSaved) {
        if (app.needsBrandSelection()) {
            Toast.makeText(activity, "请先选择车辆品牌", Toast.LENGTH_SHORT).show();
            return;
        }
        String owner = currentScope();
        if (owner.isEmpty()) {
            Toast.makeText(activity, "请先添加座驾", Toast.LENGTH_SHORT).show();
            return;
        }
        Config initial = currentConfig();
        TopHeaderAndCarAudioPolicy.CarAudioBinding unifiedInitial =
                app.carAudioForVehicle(app.activeVehicleId());
        String initialAudioAddr = !initial.carAudioAddress().isEmpty()
                ? initial.carAudioAddress()
                : unifiedInitial.address();
        String initialAudioName = !initial.carAudioAddress().isEmpty()
                ? initial.carAudioName()
                : unifiedInitial.name();
        final boolean[] unlockedEnabled = {initial.unlockedEnabled()};
        final int[] delayMinutes = {initial.delayMinutes()};
        final boolean[] lowBatteryEnabled = {initial.lowBatteryEnabled()};
        final int[] batteryThreshold = {initial.lowBatteryThreshold()};
        final String[] carAudioAddress = {initialAudioAddr};
        final String[] carAudioName = {initialAudioName};

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout container = ui.column();
        container.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(6));
        scroll.addView(container, new ScrollView.LayoutParams(-1, -2));

        LinearLayout topLine = ui.row();
        topLine.addView(ui.text("断开车载蓝牙后静默查车一次，仅通知提醒不自动控车", 12, PhoneUiKit.MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        topLine.addView(ui.infoBadge("智能离车守护", () -> dialogs.builder()
                .setTitle("智能离车守护机制")
                .setMessage("车载蓝牙断开后按所选时间复核本车状态，最多尝试一次静默刷新；15 分钟内可在首页查看结果，重新上车重连或切换座驾后自动结束。若官方小组件无最新车况则提醒手动核对，全程不会自动操作车辆。")
                .setPositiveButton("知道了", null)
                .show()));
        ui.add(container, topLine, 0);

        PhoneUiKit.CompactSwitchRow unlockRow = ui.compactSwitchRow(
                "离车未锁与门窗未关提醒",
                "仍显示未上锁或门窗/尾门未关时推送提醒",
                unlockedEnabled[0],
                null);
        Switch unlockSwitch = unlockRow.toggle;
        ui.add(container, unlockRow.root, 8);

        LinearLayout delayRow = ui.row();
        delayRow.addView(ui.text("复核延迟", 13, PhoneUiKit.MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView delayChip = ui.inlineValueChip("", null);
        Runnable refreshDelayCopy = () -> delayChip.setText("断开 " + delayMinutes[0] + " 分钟后 ▾");
        refreshDelayCopy.run();
        delayChip.setOnClickListener(v -> {
            String[] labels = new String[ALLOWED_DELAY_MINUTES.length];
            int checked = 1;
            for (int i = 0; i < ALLOWED_DELAY_MINUTES.length; i++) {
                labels[i] = ALLOWED_DELAY_MINUTES[i] + " 分钟" + (ALLOWED_DELAY_MINUTES[i] == DEFAULT_DELAY_MINUTES ? "（推荐）" : "");
                if (ALLOWED_DELAY_MINUTES[i] == delayMinutes[0]) checked = i;
            }
            dialogs.builder()
                    .setTitle("选择离车复核延迟")
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        delayMinutes[0] = ALLOWED_DELAY_MINUTES[which];
                        refreshDelayCopy.run();
                        d.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        delayRow.addView(delayChip, new LinearLayout.LayoutParams(-2, -2));
        delayRow.setVisibility(unlockedEnabled[0] ? View.VISIBLE : View.GONE);
        ui.add(container, delayRow, 2);

        PhoneUiKit.CompactSwitchRow batteryRow = ui.compactSwitchRow(
                "停车低电量未插枪提醒",
                "电量低于设定阈值且未插枪充电时提醒补能",
                lowBatteryEnabled[0],
                null);
        Switch batterySwitch = batteryRow.toggle;
        ui.add(container, batteryRow.root, 8);

        LinearLayout thresholdRow = ui.row();
        thresholdRow.addView(ui.text("低电量阈值", 13, PhoneUiKit.MUTED, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView thresholdChip = ui.inlineValueChip("", null);
        Runnable refreshThresholdCopy = () -> thresholdChip.setText("电量 ≤ " + batteryThreshold[0] + "% ▾");
        refreshThresholdCopy.run();
        thresholdChip.setOnClickListener(v -> {
            String[] labels = new String[ALLOWED_BATTERY_THRESHOLDS.length];
            int checked = 1;
            for (int i = 0; i < ALLOWED_BATTERY_THRESHOLDS.length; i++) {
                labels[i] = "≤ " + ALLOWED_BATTERY_THRESHOLDS[i] + "%"
                        + (ALLOWED_BATTERY_THRESHOLDS[i] == DEFAULT_LOW_BATTERY_THRESHOLD ? "（推荐）" : "");
                if (ALLOWED_BATTERY_THRESHOLDS[i] == batteryThreshold[0]) checked = i;
            }
            dialogs.builder()
                    .setTitle("选择低电量提醒阈值")
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        batteryThreshold[0] = ALLOWED_BATTERY_THRESHOLDS[which];
                        refreshThresholdCopy.run();
                        d.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        thresholdRow.addView(thresholdChip, new LinearLayout.LayoutParams(-2, -2));
        thresholdRow.setVisibility(lowBatteryEnabled[0] ? View.VISIBLE : View.GONE);
        ui.add(container, thresholdRow, 2);

        PhoneUiKit.HealthStatusBanner audioBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        Runnable[] refreshAudioRef = new Runnable[1];
        refreshAudioRef[0] = () -> {
            boolean bound = carAudioAddress[0] != null && !carAudioAddress[0].isEmpty();
            audioBanner.update(
                    bound ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.INFO,
                    "车载蓝牙：" + formatCarAudioLabel(carAudioAddress[0], carAudioName[0]),
                    bound ? "更换 ›" : "去关联 ›",
                    () -> {
                        if (!ensureRuntimePermissions(activity, true, false)) return;
                        showCarAudioPicker(activity, dialogs, carAudioAddress, carAudioName, refreshAudioRef[0]);
                    });
        };
        refreshAudioRef[0].run();
        ui.add(container, audioBanner.root, 12);

        unlockSwitch.setOnCheckedChangeListener((btn, checked) -> {
            unlockedEnabled[0] = checked;
            delayRow.setVisibility(checked ? View.VISIBLE : View.GONE);
            if (checked) ensureRuntimePermissions(activity, true, true);
        });
        batterySwitch.setOnCheckedChangeListener((btn, checked) -> {
            lowBatteryEnabled[0] = checked;
            thresholdRow.setVisibility(checked ? View.VISIBLE : View.GONE);
            if (checked) ensureRuntimePermissions(activity, true, true);
        });

        dialogs.builder()
                .setTitle(app.vehicleName() + " · 智能离车守护")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
                    Config updated = new Config(
                            unlockedEnabled[0],
                            delayMinutes[0],
                            lowBatteryEnabled[0],
                            batteryThreshold[0],
                            carAudioAddress[0],
                            carAudioName[0]);
                    if (!owner.equals(currentScope())) {
                        Toast.makeText(activity, "座驾已切换，请重新设置", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    writeConfig(prefs, owner, updated);
                    app.setUnifiedCarAudioForVehicle(app.activeVehicleId(), carAudioAddress[0], carAudioName[0]);
                    prefs.edit().remove(key(owner, "review")).apply();
                    if (!updated.equals(initial) || !updated.anyEnabled()) {
                        cancelPendingCheck(true);
                        dismissNotifications(true, true);
                    }
                    syncManifestReceiver();
                    app.note("智能离车守护设置已保存", settingsSubtitle(), false);
                    if (onSaved != null) onSaved.run();
                })
                .show();
    }

    private String formatCarAudioLabel(String explicitAddress, String explicitName) {
        if (explicitAddress != null && !explicitAddress.isBlank()) {
            String tail = explicitAddress.length() >= 5
                    ? explicitAddress.substring(explicitAddress.length() - 5) : explicitAddress;
            String title = (explicitName == null || explicitName.isBlank()) ? "已指定蓝牙设备" : explicitName;
            return title + "（尾号 " + tail + "）";
        }
        String inheritedAddr = resolveEffectiveCarAudioAddress(prefs, app.brand, null);
        if (!inheritedAddr.isEmpty()) {
            String inheritedName = resolveInheritedCarAudioName(prefs, app.brand);
            String tail = inheritedAddr.length() >= 5
                    ? inheritedAddr.substring(inheritedAddr.length() - 5) : inheritedAddr;
            String title = inheritedName.isEmpty() ? "跟随无感钥匙车载音频" : inheritedName;
            return title + "（跟随无感钥匙 · 尾号 " + tail + "）";
        }
        return "自动识别车载蓝牙音频（无需手动指定）";
    }

    private void showCarAudioPicker(Activity activity,
                                    ThemeDialogs dialogs,
                                    String[] selectedAddr,
                                    String[] selectedName,
                                    Runnable onPicked) {
        List<GenericKeyCarAudioMonitor.BondedCandidate> candidates =
                GenericKeyCarAudioMonitor.listBondedCarAudioCandidates(activity);
        List<String> labels = new ArrayList<>();
        labels.add("自动跟随无感钥匙 / 自动识别车载蓝牙（推荐）");
        int checked = 0;
        for (int i = 0; i < candidates.size(); i++) {
            GenericKeyCarAudioMonitor.BondedCandidate item = candidates.get(i);
            labels.add(item.displayLabel());
            if (!selectedAddr[0].isEmpty() && selectedAddr[0].equals(item.address())) {
                checked = i + 1;
            }
        }
        dialogs.builder()
                .setTitle("选择车载蓝牙音频设备")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    if (which == 0) {
                        selectedAddr[0] = "";
                        selectedName[0] = "";
                    } else {
                        GenericKeyCarAudioMonitor.BondedCandidate picked = candidates.get(which - 1);
                        selectedAddr[0] = picked.address();
                        selectedName[0] = picked.name();
                    }
                    onPicked.run();
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean ensureRuntimePermissions(Activity activity,
                                                    boolean needBluetoothConnect,
                                                    boolean needNotifications) {
        if (activity == null) return false;
        List<String> missing = new ArrayList<>();
        if (needBluetoothConnect
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (needNotifications
                && Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (missing.isEmpty()) return true;
        activity.requestPermissions(missing.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        return false;
    }
}
