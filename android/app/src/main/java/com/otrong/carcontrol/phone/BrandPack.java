package com.otrong.carcontrol.phone;

import android.content.pm.PackageManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

record BrandPack(String id, String name, int version, String packageName, String provider,
                 long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
                 String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
                 String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
                 String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
                 String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
                 String motion, String time, List<String> times, boolean hostObservedTime,
                 OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
                 int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
                 String changeNotes, String payloadSha256, VehicleType vehicleType,
                 boolean contentDescriptionFallback, boolean periodicRedrawNoise,
                 String fuelTotal, boolean dualPowertrain, BrandPackDsl.Spec dsl) {
    static final String VEHICLE_IMAGE_NONE = "none";
    static final String TIME_POLICY_WIDGET = "widget";
    static final String TIME_POLICY_HOST_OBSERVED = "host_observed";
    private static final String RESOURCE_NAME = "[a-zA-Z_][a-zA-Z_0-9]{0,79}";
    private static final Pattern CLOCK = Pattern.compile(
            "(?:(凌晨|上午|早上|中午|下午|傍晚|晚上)\\s*)?([0-9]{1,2}):([0-5][0-9])(?::([0-5][0-9]))?(?:\\s*(AM|PM))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YESTERDAY_CLOCK = Pattern.compile(
            "(?:昨天|yesterday)\\s*(?:(凌晨|上午|早上|中午|下午|傍晚|晚上)\\s*)?([0-9]{1,2}):([0-5][0-9])(?::([0-5][0-9]))?(?:\\s*(AM|PM))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JUST_NOW = Pattern.compile(
            "刚刚|最近|近期|(?:updated\\s+)?just\\s+now|recently(?:\\s+updated(?:\\s+from\\s+vehicle)?)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MINUTES_AGO = Pattern.compile(
            "([0-9]{1,4})\\s*(?:分钟前|分钟之前|分钟以前|mins?(?:\\s+ago)?|minutes?(?:\\s+ago)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOURS_AGO = Pattern.compile(
            "([0-9]{1,4})\\s*(?:小时前|小时之前|小时以前|hrs?(?:\\s+ago)?|hours?(?:\\s+ago)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DAYS_AGO = Pattern.compile(
            "([0-9]{1,3})\\s*(?:天前|天之前|天以前|天未点火|天未启动|days?(?:\\s+ago)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_ONLY = Pattern.compile(
            "(?:([0-9]{4})\\s*年\\s*)?([0-9]{1,2})\\s*月\\s*([0-9]{1,2})\\s*日"
                    + "|([0-9]{4})[-/.]([0-9]{1,2})[-/.]([0-9]{1,2})"
                    + "|([0-9]{2})[-/.]([0-9]{2})");
    private static final Pattern TIME_PREFIX = Pattern.compile(
            "^(?:(?:车况|最后|上次)?更新(?:于|时间)?[:：]?|今天|updated\\s+(?:on|at|from\\s+vehicle)\\s*|vehicle\\s+updated\\s*) *",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_TIME_DASH = Pattern.compile(
            "^[-–—]\\s*(?=[0-9]|刚刚|最近|近期|昨天|今天|凌晨|上午|早上|中午|下午|傍晚|晚上"
                    + "|(?:车况|最后|上次)?更新|同步|updated|vehicle\\s+updated|just\\s+now|recently|yesterday)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME_SUFFIX = Pattern.compile(" *(?:已?从车辆上?同步|更新)$");
    private static final Pattern DATED_SECONDS = Pattern.compile("(.* [0-9]{1,2}:[0-5][0-9]):([0-5][0-9])");
    private static final Pattern EMBEDDED_TIME_CLAUSE = Pattern.compile(
            "((?:(?:车况|最后|上次)?更新(?:于|时间)?[:：]?|同步(?:于|时间)?[:：]?)\\s*"
                    + "(?:(?:(?:昨天|yesterday)\\s*)?(?:(?:凌晨|上午|早上|中午|下午|傍晚|晚上)\\s*)?"
                    + "[0-9]{1,2}:[0-5][0-9](?::[0-5][0-9])?(?:\\s*(?:AM|PM))?"
                    + "|刚刚|[0-9]{1,4}\\s*(?:分钟前|分钟之前|分钟以前|小时前|小时之前|小时以前|天前|天之前|天以前)))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPOSITE_VEHICLE_TAIL = Pattern.compile(
            "[，,]\\s*(?:续航|电量|油量|剩余电量|表显续航|(?:(?:车况|最后|上次)?更新(?:于|时间)?)|(?:同步(?:于|时间)?)|哨兵模式|打开).*");
    private static final Pattern COMPOSITE_PURE_TELEMETRY_CLAUSE = Pattern.compile(
            "^(?:续航\\s*[0-9]+(?:\\.[0-9]+)?\\s*(?:公里|km)|(?:剩余)?(?:电量|油量)\\s*[0-9]+(?:\\.[0-9]+)?\\s*%"
                    + "|(?:(?:车况|最后|上次)?更新(?:于|时间)?[:：]?|同步(?:于|时间)?[:：]?).*"
                    + "|打开.*|.*同步车况)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNAVAILABLE = Pattern.compile(
            "未登录|登录已?失效|未选择车辆|无可用车辆|暂无车辆|无车辆|未绑定|离线|升级中|OTA|不可用|当前车辆不支持|车端已关闭数据分享|开启你的蔚来之旅|开启乐道之旅|开启您的爱车之旅|开启您的随车管家|绑定爱车并激活车控|暂时不支持此功能|维修中|开启您的爱车生活|车型适配中|开始探索红旗之旅");

    private record NormalizedStamp(String stamp, int seconds) {}

    @Override
    public VehicleType vehicleType() {
        return vehicleType == null ? VehicleType.CAR : vehicleType;
    }

    @Override
    public String fuelTotal() {
        return fuelTotal == null ? "" : fuelTotal;
    }

    @Override
    public BrandPackDsl.Spec dsl() {
        return dsl == null ? BrandPackDsl.Spec.DEFAULT_SCHEMA1 : dsl;
    }

    int schema() {
        return dsl().schema();
    }

    boolean hasInlineIcon() {
        return dsl().inlineIcon() != null;
    }

    byte[] inlineIconBytes() {
        return dsl().inlineIcon() == null ? null : dsl().inlineIcon().bytes();
    }

    byte[] inlineDarkIconBytes() {
        return dsl().inlineDarkIcon() == null ? null : dsl().inlineDarkIcon().bytes();
    }

    List<String> unknownFields() {
        return dsl().unknownFields();
    }

    BrandPack(String id, String name, int version, String packageName, String provider,
              long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
              String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
              String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
              String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
              String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
              String motion, String time, List<String> times, boolean hostObservedTime,
              OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
              int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
              String changeNotes, String payloadSha256, VehicleType vehicleType,
              boolean contentDescriptionFallback, boolean periodicRedrawNoise,
              String fuelTotal, boolean dualPowertrain) {
        this(id, name, version, packageName, provider, officialVersion, certificate, layout, vehicleName, vehicleImages,
                login, noCar, noCars, total, totalUnit, totalLabel, electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields, deputyFuel, fuelBars, charge, charges,
                motion, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, payloadSha256,
                vehicleType, contentDescriptionFallback, periodicRedrawNoise, fuelTotal, dualPowertrain,
                BrandPackDsl.Spec.DEFAULT_SCHEMA1);
    }

    BrandPack(String id, String name, int version, String packageName, String provider,
              long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
              String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
              String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
              String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
              String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
              String motion, String time, List<String> times, boolean hostObservedTime,
              OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
              int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
              String changeNotes, String payloadSha256, VehicleType vehicleType,
              boolean contentDescriptionFallback, boolean periodicRedrawNoise) {
        this(id, name, version, packageName, provider, officialVersion, certificate, layout, vehicleName, vehicleImages,
                login, noCar, noCars, total, totalUnit, totalLabel, electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields, deputyFuel, fuelBars, charge, charges,
                motion, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, payloadSha256,
                vehicleType, contentDescriptionFallback, periodicRedrawNoise, "", false);
    }

    BrandPack(String id, String name, int version, String packageName, String provider,
              long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
              String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
              String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
              String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
              String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
              String motion, String time, List<String> times, boolean hostObservedTime,
              OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
              int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
              String changeNotes, String payloadSha256) {
        this(id, name, version, packageName, provider, officialVersion, certificate, layout, vehicleName, vehicleImages,
                login, noCar, noCars, total, totalUnit, totalLabel, electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields, deputyFuel, fuelBars, charge, charges,
                motion, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, payloadSha256, VehicleType.CAR, false, false);
    }

    BrandPack(String id, String name, int version, String packageName, String provider,
              long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
              String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
              String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
              String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
              String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
              String motion, String time, List<String> times, boolean hostObservedTime,
              OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
              int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
              String changeNotes, String payloadSha256, VehicleType vehicleType) {
        this(id, name, version, packageName, provider, officialVersion, certificate, layout, vehicleName, vehicleImages,
                login, noCar, noCars, total, totalUnit, totalLabel, electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields, deputyFuel, fuelBars, charge, charges,
                motion, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, payloadSha256, vehicleType, false, false);
    }

    BrandPack(String id, String name, int version, String packageName, String provider,
              long officialVersion, String certificate, String layout, String vehicleName, List<String> vehicleImages,
              String login, String noCar, List<String> noCars, String total, String totalUnit, String totalLabel,
              String electric, List<String> electrics, String battery, List<String> batteries, List<String> electricBars,
              String fuel, List<String> fuels, String fuelPercentField, List<String> fuelPercentFields,
              String deputyFuel, List<String> fuelBars, String charge, List<String> charges,
              String motion, String time, List<String> times, boolean hostObservedTime,
              OwnerLayout owner, LiAuto.Profile controls, OwnerButtons ownerButtons,
              int minPhoneVersionCode, String officialVersionName, BrandIcon icon, BrandIcon darkIcon,
              String changeNotes, String payloadSha256, VehicleType vehicleType,
              boolean contentDescriptionFallback) {
        this(id, name, version, packageName, provider, officialVersion, certificate, layout, vehicleName, vehicleImages,
                login, noCar, noCars, total, totalUnit, totalLabel, electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields, deputyFuel, fuelBars, charge, charges,
                motion, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, payloadSha256,
                vehicleType, contentDescriptionFallback, false);
    }

    boolean isTwoWheel() {
        return vehicleType() == VehicleType.TWO_WHEEL;
    }

    record OwnerLayout(String panel, String loading,
                       String electricUnit, List<String> electricUnits,
                       String fuelUnit, List<String> fuelUnits,
                       String batteryUnit, List<String> batteryUnits,
                       List<String> batteryBars) {
        OwnerLayout(String panel, String loading, String electricUnit, String fuelUnit,
                    String batteryUnit, List<String> batteryBars) {
            this(panel, loading,
                    electricUnit, electricUnit.isEmpty() ? List.of() : List.of(electricUnit),
                    fuelUnit, fuelUnit.isEmpty() ? List.of() : List.of(fuelUnit),
                    batteryUnit, batteryUnit.isEmpty() ? List.of() : List.of(batteryUnit),
                    batteryBars);
        }
    }

    record BrandIcon(String path, String sha256) {
        private static final String PATH = "[a-z0-9][a-z0-9-]{0,23}/v[1-9][0-9]{0,5}/[a-z0-9][a-z0-9._-]{0,47}\\.(webp|png)";

        static BrandIcon parse(JSONObject value, String prefix) throws JSONException {
            String path = field(value, "path", PATH);
            if (!path.startsWith(prefix)) throw new JSONException("图标路径与品牌版本不一致");
            return new BrandIcon(path, field(value, "sha256", "[0-9a-f]{64}"));
        }
    }

    enum OfficialStatus { MATCHED, NOT_INSTALLED, UNRECOGNIZED, VERSION_MISMATCH }
    record OfficialState(OfficialStatus status, long installedVersion, String installedVersionName) {
        boolean trusted() {
            return status == OfficialStatus.MATCHED || status == OfficialStatus.VERSION_MISMATCH;
        }
    }

    boolean hasVerifiedPayload() {
        return payloadSha256 != null && payloadSha256.matches("[0-9a-f]{64}");
    }

    boolean disablesVehicleImage() {
        return vehicleImages != null && vehicleImages.size() == 1 && VEHICLE_IMAGE_NONE.equals(vehicleImages.get(0));
    }

    boolean isPureFuelTwoWheel() {
        return isTwoWheel()
                && !dualPowertrain
                && electrics.isEmpty()
                && batteries.isEmpty()
                && electricBars.isEmpty()
                && deputyFuel.isEmpty()
                && (!fuels.isEmpty() || !fuelPercentFields.isEmpty() || !fuelTotal.isEmpty() || !fuelBars.isEmpty());
    }

    boolean usesFuelTwoWheelPresentation(VehicleStatus reading) {
        if (!isTwoWheel()) return false;
        if (isPureFuelTwoWheel()) return true;
        if (!dualPowertrain || reading == null) return false;
        boolean hasFuel = reading.fuelPercent() != null || reading.fuelKm() != null;
        boolean hasElectric = reading.electricPercent() != null || reading.electricKm() != null;
        return hasFuel && !hasElectric;
    }

    static Integer parseFuelGridPercent(String rawValue, String rawTotal) {
        if (rawValue == null || rawTotal == null) return null;
        String valStr = rawValue.replace('\u00a0', ' ').trim();
        String totStr = rawTotal.replace('\u00a0', ' ').trim();
        if (totStr.startsWith("/")) {
            totStr = totStr.substring(1).trim();
        }
        if (!valStr.matches("[0-9]{1,3}") || !totStr.matches("[0-9]{1,3}")) {
            return null;
        }
        int val = Integer.parseInt(valStr);
        int tot = Integer.parseInt(totStr);
        if (tot <= 0 || tot > 100 || val < 0 || val > tot) {
            return null;
        }
        return Integer.valueOf((int) Math.round(val * 100.0 / tot));
    }

    static JSONObject adaptTwoWheelWireVehicleJson(BrandConfig wireBrand, VehicleStatus reading) throws JSONException {
        if (reading == null) return new JSONObject();
        JSONObject adapted = reading.json();
        if (wireBrand == null || !wireBrand.usesFuelTwoWheelPresentation(reading)) return adapted;
        if (!adapted.has("electricPercent") && reading.fuelPercent() != null) {
            adapted.put("electricPercent", reading.fuelPercent());
        }
        if (!adapted.has("electricKm") && reading.fuelKm() != null) {
            adapted.put("electricKm", reading.fuelKm());
        }
        return adapted;
    }

    static boolean reservedId(String id) {
        return "EXTERNAL".equals(id) || BrandConfig.options().stream().anyMatch(config -> config.id.equals(id));
    }

    static BrandPack parse(JSONObject value) throws JSONException {
        return parse(value, "");
    }

    static BrandPack parse(JSONObject value, String payloadSha256) throws JSONException {
        String normalizedDigest = payloadSha256 == null ? "" : payloadSha256;
        if (!normalizedDigest.isEmpty() && !normalizedDigest.matches("[0-9a-f]{64}")) {
            throw new JSONException("无效的适配包摘要");
        }
        int schema = value.optInt("schema", 0);
        int version = value.getInt("version");
        if ((schema < 1 || schema > 3) || version < 1 || value.getLong("officialVersion") < 1)
            throw new JSONException("不支持的适配包版本");
        String id = field(value, "id", "[A-Z][A-Z0-9_]{1,23}");
        if (reservedId(id))
            throw new JSONException("品牌标识已占用");
        String packageName = field(value, "packageName", "[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
        VehicleType vehicleType = VehicleType.CAR;
        boolean hasVehicleType = value.has("vehicle_type") && !value.isNull("vehicle_type");
        if (hasVehicleType) {
            Object rawType = value.get("vehicle_type");
            if (!(rawType instanceof String rawTypeStr) || rawTypeStr.trim().isEmpty()) {
                throw new JSONException("无效的车辆品类字段 vehicle_type");
            }
            VehicleType parsedType = VehicleType.parseStrictOrDefault(rawTypeStr);
            if (parsedType == null) {
                throw new JSONException("无效的车辆品类字段 vehicle_type");
            }
            vehicleType = parsedType;
        }
        JSONObject fields = value.getJSONObject("fields");
        JSONObject panel = value.optJSONObject("ownerLayout");
        OwnerLayout owner = null;
        if (panel != null) {
            List<String> ownerElectricUnits = resourceOrList(panel, "electricUnit", false);
            List<String> ownerFuelUnits = resourceOrList(panel, "fuelUnit", false);
            List<String> ownerBatteryUnits = resourceOrList(panel, "batteryUnit", false);
            owner = new OwnerLayout(resource(panel, "panel"), resource(panel, "loading"),
                    ownerElectricUnits.get(0), ownerElectricUnits,
                    ownerFuelUnits.get(0), ownerFuelUnits,
                    ownerBatteryUnits.get(0), ownerBatteryUnits,
                    resources(panel, "batteryBars"));
        }
        if (owner != null && value.has("controls")) throw new JSONException("车控配置需要车辆名称字段");
        if (value.has("ownerButtons") && (owner == null || version < 2))
            throw new JSONException("车控按钮需要支持的车主卡片配置");
        if ((schema == 2 || schema == 3) && value.has("minPhoneVersionCode") && !value.isNull("minPhoneVersionCode")
                && value.getInt("minPhoneVersionCode") > BuildConfig.VERSION_CODE) {
            throw new JSONException("请先升级口袋车控");
        }
        BrandPackDsl.PreprocessedControls preControls = BrandPackDsl.preprocessControls(
                value.has("controls") && !value.isNull("controls") ? value.getJSONObject("controls") : null,
                vehicleType,
                schema);
        LiAuto.Profile controls = preControls.sanitizedControlsJson != null
                ? LiAuto.Profile.parse(preControls.sanitizedControlsJson, version, vehicleType) : null;
        OwnerButtons ownerButtons = value.has("ownerButtons")
                ? OwnerButtons.parse(value.getJSONObject("ownerButtons")) : null;
        if (vehicleType == VehicleType.TWO_WHEEL) {
            validateTwoWheelActionRestrictions(controls, ownerButtons);
        }
        int minPhoneVersionCode = 0;
        String officialVersionName = "";
        BrandIcon icon = null;
        BrandIcon darkIcon = null;
        BrandPackDsl.InlineIcon inlineIcon = null;
        BrandPackDsl.InlineIcon inlineDarkIcon = null;
        String changeNotes = "";
        boolean extended = value.has("minPhoneVersionCode") || value.has("officialVersionName")
                || value.has("icon") || value.has("darkIcon") || value.has("changeNotes")
                || value.has("iconInline") || value.has("darkIconInline")
                || hasVehicleType;
        if (schema == 1) {
            if (extended) throw new JSONException("扩展字段需要适配包 schema 2");
        } else if (schema == 2) {
            minPhoneVersionCode = value.getInt("minPhoneVersionCode");
            if (minPhoneVersionCode < 1) throw new JSONException("无效的最低手机版本");
            if (minPhoneVersionCode > BuildConfig.VERSION_CODE) throw new JSONException("请先升级口袋车控");
            officialVersionName = field(value, "officialVersionName", "[0-9A-Za-z][0-9A-Za-z._-]{0,23}");
            String prefix = id.toLowerCase(Locale.ROOT) + "/v" + version + "/";
            icon = BrandIcon.parse(value.getJSONObject("icon"), prefix);
            if (value.has("darkIcon") && !value.isNull("darkIcon")) {
                darkIcon = BrandIcon.parse(value.getJSONObject("darkIcon"), prefix);
                if (darkIcon.path().equals(icon.path())) throw new JSONException("深色图标路径重复");
            }
            if (value.has("iconInline") && !value.isNull("iconInline")) {
                inlineIcon = BrandPackDsl.InlineIcon.parse(value.getString("iconInline"), "iconInline");
                if (!icon.sha256().equals(inlineIcon.sha256())
                        || !BrandIcons.extension(icon.path()).equals(inlineIcon.extension())) {
                    throw new JSONException("iconInline 与 icon 摘要或格式不一致");
                }
            }
            if (value.has("darkIconInline") && !value.isNull("darkIconInline")) {
                inlineDarkIcon = BrandPackDsl.InlineIcon.parse(value.getString("darkIconInline"), "darkIconInline");
                if (darkIcon != null && (!darkIcon.sha256().equals(inlineDarkIcon.sha256())
                        || !BrandIcons.extension(darkIcon.path()).equals(inlineDarkIcon.extension()))) {
                    throw new JSONException("darkIconInline 与 darkIcon 摘要或格式不一致");
                }
            }
            if (value.has("changeNotes") && !value.isNull("changeNotes")) {
                changeNotes = field(value, "changeNotes", "[^\\p{C}]{0,160}");
            }
        } else {
            if (value.has("minPhoneVersionCode") && !value.isNull("minPhoneVersionCode")) {
                minPhoneVersionCode = value.getInt("minPhoneVersionCode");
                if (minPhoneVersionCode < 1) throw new JSONException("无效的最低手机版本");
                if (minPhoneVersionCode > BuildConfig.VERSION_CODE) throw new JSONException("请先升级口袋车控");
            }
            if (value.has("officialVersionName") && !value.isNull("officialVersionName")) {
                officialVersionName = field(value, "officialVersionName", "[0-9A-Za-z][0-9A-Za-z._-]{0,23}");
            }
            String prefix = id.toLowerCase(Locale.ROOT) + "/v" + version + "/";
            if (value.has("iconInline") && !value.isNull("iconInline")) {
                inlineIcon = BrandPackDsl.InlineIcon.parse(value.getString("iconInline"), "iconInline");
            }
            if (value.has("darkIconInline") && !value.isNull("darkIconInline")) {
                inlineDarkIcon = BrandPackDsl.InlineIcon.parse(value.getString("darkIconInline"), "darkIconInline");
            }
            if (value.has("icon") && !value.isNull("icon")) {
                icon = BrandIcon.parse(value.getJSONObject("icon"), prefix);
                if (inlineIcon != null && (!icon.sha256().equals(inlineIcon.sha256())
                        || !BrandIcons.extension(icon.path()).equals(inlineIcon.extension()))) {
                    throw new JSONException("iconInline 与 icon 摘要或格式不一致");
                }
            } else if (inlineIcon != null) {
                icon = inlineIcon.toSyntheticBrandIcon(id, version, false);
            }
            if (value.has("darkIcon") && !value.isNull("darkIcon")) {
                darkIcon = BrandIcon.parse(value.getJSONObject("darkIcon"), prefix);
                if (inlineDarkIcon != null && (!darkIcon.sha256().equals(inlineDarkIcon.sha256())
                        || !BrandIcons.extension(darkIcon.path()).equals(inlineDarkIcon.extension()))) {
                    throw new JSONException("darkIconInline 与 darkIcon 摘要或格式不一致");
                }
            } else if (inlineDarkIcon != null) {
                darkIcon = inlineDarkIcon.toSyntheticBrandIcon(id, version, true);
            }
            if (icon != null && darkIcon != null && darkIcon.path().equals(icon.path())) {
                throw new JSONException("深色图标路径重复");
            }
            if (value.has("changeNotes") && !value.isNull("changeNotes")) {
                changeNotes = field(value, "changeNotes", "[^\\p{C}]{0,160}");
            }
        }
        String vehicleName = owner != null ? ""
                : (controls != null && controls.isIconButtons() && !fields.has("vehicleName")
                        ? "" : resource(fields, "vehicleName"));
        List<String> vehicleImages;
        if (fields.has("vehicleImage") && VEHICLE_IMAGE_NONE.equals(fields.opt("vehicleImage"))) {
            vehicleImages = List.of(VEHICLE_IMAGE_NONE);
        } else {
            List<String> parsedVehicleImages = resourceOrList(fields, "vehicleImage", true);
            if (parsedVehicleImages.contains(VEHICLE_IMAGE_NONE)) {
                throw new JSONException("无效字段 vehicleImage");
            }
            vehicleImages = parsedVehicleImages;
        }
        List<String> noCars = resourceOrList(fields, "noCar", true);
        String noCar = noCars.isEmpty() ? "" : noCars.get(0);
        String total = optionalField(fields, "total");
        String totalUnit = optionalField(fields, "totalUnit");
        String totalLabel = optionalField(fields, "totalLabel");
        List<String> electrics = resourceOrList(fields, "electric", true);
        String electric = electrics.isEmpty() ? "" : electrics.get(0);
        List<String> fuels = resourceOrList(fields, "fuel", true);
        String fuel = fuels.isEmpty() ? "" : fuels.get(0);
        List<String> fuelPercentFields = resourceOrList(fields, "fuelPercent", true);
        String fuelPercentField = fuelPercentFields.isEmpty() ? "" : fuelPercentFields.get(0);
        String fuelTotal = optionalField(fields, "fuelTotal");
        boolean dualPowertrain = false;
        if (fields.has("dualPowertrain")) {
            if (schema == 1) throw new JSONException("扩展字段需要适配包 schema 2");
            Object rawDual = fields.get("dualPowertrain");
            if (!(rawDual instanceof Boolean flag)) {
                throw new JSONException("无效字段 dualPowertrain");
            }
            if (flag && vehicleType != VehicleType.TWO_WHEEL) {
                throw new JSONException("四轮适配包无需声明 dualPowertrain");
            }
            dualPowertrain = flag;
        }
        boolean optionalEnergyMeta = owner != null || (controls != null && controls.isIconButtons());
        List<String> batteries = resourceOrList(fields, "battery", optionalEnergyMeta);
        String battery = batteries.isEmpty() ? "" : batteries.get(0);
        String deputyFuel = optionalField(fields, "deputyFuel");
        List<String> electricBars = fields.has("electricBars") ? resources(fields, "electricBars") : List.of();
        List<String> fuelBars = fields.has("fuelBars") ? resources(fields, "fuelBars") : List.of();
        boolean pureFuelTwoWheel = vehicleType == VehicleType.TWO_WHEEL
                && !dualPowertrain
                && electrics.isEmpty() && batteries.isEmpty() && electricBars.isEmpty() && deputyFuel.isEmpty()
                && (!fuels.isEmpty() || !fuelPercentFields.isEmpty() || !fuelTotal.isEmpty() || !fuelBars.isEmpty());
        if (vehicleType == VehicleType.TWO_WHEEL && !pureFuelTwoWheel && !dualPowertrain
                && (!fuels.isEmpty() || !fuelPercentFields.isEmpty() || !fuelTotal.isEmpty()
                || !deputyFuel.isEmpty() || !fuelBars.isEmpty())) {
            throw new JSONException("两轮电动车适配包不支持燃油字段");
        }
        BrandPackDsl.Spec dslSpec = BrandPackDsl.parseSpec(
                value, schema, inlineIcon, inlineDarkIcon, fields, preControls,
                vehicleType == VehicleType.TWO_WHEEL, pureFuelTwoWheel, dualPowertrain);
        if (!dslSpec.telemetryPolicy().allowsMissingEnergyDeclaration()
                && dslSpec.conditionalFields().isEmpty()
                && electric.isEmpty() && battery.isEmpty() && fuel.isEmpty() && fuelPercentField.isEmpty() && total.isEmpty()
                && electricBars.isEmpty() && fuelBars.isEmpty()) {
            throw new JSONException("缺少续航或能耗字段");
        }
        boolean allowMissingMeta = optionalEnergyMeta || dslSpec.telemetryPolicy().allowsMissingEnergyDeclaration() || schema >= 3;
        List<String> charges = resourceOrList(fields, "charge", allowMissingMeta);
        String timePolicy = fields.has("timePolicy")
                ? field(fields, "timePolicy", "[a-z_]+")
                : TIME_POLICY_WIDGET;
        if (!TIME_POLICY_WIDGET.equals(timePolicy) && !TIME_POLICY_HOST_OBSERVED.equals(timePolicy)) {
            throw new JSONException("无效的时间策略");
        }
        boolean hostObservedTime = TIME_POLICY_HOST_OBSERVED.equals(timePolicy);
        boolean allowMissingTime = hostObservedTime || dslSpec.telemetryPolicy().allowsMissingEnergyDeclaration();
        List<String> times = resourceOrList(fields, "time", allowMissingTime);
        String time = times.isEmpty() ? "" : times.get(0);
        boolean contentDescriptionFallback = false;
        if (fields.has("contentDescriptionFallback")) {
            Object rawFallback = fields.get("contentDescriptionFallback");
            if (!(rawFallback instanceof Boolean flag)) {
                throw new JSONException("无效字段 contentDescriptionFallback");
            }
            contentDescriptionFallback = flag;
        }
        boolean periodicRedrawNoise = controls != null && controls.periodicRedrawNoise();
        if (fields.has("periodicRedrawNoise")) {
            Object rawPeriodic = fields.get("periodicRedrawNoise");
            if (!(rawPeriodic instanceof Boolean flag)) {
                throw new JSONException("无效字段 periodicRedrawNoise");
            }
            periodicRedrawNoise = periodicRedrawNoise || flag;
        }
        if (value.has("periodicRedrawNoise")) {
            Object rawTopPeriodic = value.get("periodicRedrawNoise");
            if (!(rawTopPeriodic instanceof Boolean flag)) {
                throw new JSONException("无效字段 periodicRedrawNoise");
            }
            periodicRedrawNoise = periodicRedrawNoise || flag;
        }
        boolean optionalLoginAndMotion = schema >= 3 || dslSpec.telemetryPolicy().allowsMissingEnergyDeclaration();
        String loginField = optionalLoginAndMotion ? optionalField(fields, "login") : resource(fields, "login");
        String motionField = optionalLoginAndMotion ? optionalField(fields, "motion") : resource(fields, "motion");
        BrandPackDsl.registerBrandSpec(id, dslSpec);
        return new BrandPack(id, field(value, "name", "[^\\p{C}]{1,24}"), version, packageName,
                field(value, "provider", "[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+"),
                value.getLong("officialVersion"), field(value, "certificate", "[a-f0-9]{64}"), resource(value, "layout"),
                vehicleName, vehicleImages, loginField, noCar, noCars, total, totalUnit, totalLabel,
                electric, electrics, battery, batteries, electricBars,
                fuel, fuels, fuelPercentField, fuelPercentFields,
                deputyFuel, fuelBars, charges.isEmpty() ? "" : charges.get(0), charges,
                motionField, time, times, hostObservedTime, owner, controls, ownerButtons,
                minPhoneVersionCode, officialVersionName, icon, darkIcon, changeNotes, normalizedDigest,
                vehicleType, contentDescriptionFallback, periodicRedrawNoise, fuelTotal, dualPowertrain, dslSpec);
    }

    private static void validateTwoWheelActionRestrictions(
            LiAuto.Profile controls,
            OwnerButtons ownerButtons) throws JSONException {
        if (ownerButtons != null) {
            throw new JSONException("两轮电动车适配包不支持四轮车主预设槽位");
        }
        if (controls == null) return;
        for (CarAction declared : controls.actionLabels().keySet()) {
            if (!VehicleType.TWO_WHEEL.allowsAction(declared)) {
                throw new JSONException("两轮电动车适配包严禁声明四轮专属车控动作：" + declared.id);
            }
        }
        for (CarAction declared : controls.labels().values()) {
            if (!VehicleType.TWO_WHEEL.allowsAction(declared)) {
                throw new JSONException("两轮电动车适配包严禁声明四轮专属车控动作：" + declared.id);
            }
        }
    }

    static List<String> resources(JSONObject value, String key) throws JSONException {
        var array = value.getJSONArray(key);
        if (array.length() > 16) throw new JSONException("无效字段 " + key);
        var names = new ArrayList<String>();
        for (int i = 0; i < array.length(); i++) {
            String name = array.getString(i);
            if (!name.matches(RESOURCE_NAME)) throw new JSONException("无效字段 " + key);
            names.add(name);
        }
        return List.copyOf(names);
    }

    private static String optionalField(JSONObject fields, String key) throws JSONException {
        return fields.has(key) ? resource(fields, key) : "";
    }

    private static List<String> resourceOrList(JSONObject fields, String key, boolean allowMissing) throws JSONException {
        if (!fields.has(key)) {
            if (allowMissing) return List.of();
            throw new JSONException("缺少字段 " + key);
        }
        Object raw = fields.get(key);
        if (raw instanceof org.json.JSONArray) {
            List<String> list = resources(fields, key);
            if (list.isEmpty()) throw new JSONException("无效字段 " + key);
            return list;
        }
        return List.of(resource(fields, key));
    }

    String firstTimeText(Function<String, String> text) {
        return firstText(text, times);
    }

    private static String firstText(Function<String, String> text, List<String> keys) {
        for (String key : keys) {
            String v = text.apply(key);
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return "";
    }

    boolean matchesLayout(String candidate) {
        if (candidate == null || candidate.isEmpty()) return false;
        if (layout.equals(candidate)) return true;
        if (layout.startsWith("root_alias_") && candidate.startsWith("root_alias_")) return true;
        if (controls != null) return controls.alternateLayouts().contains(candidate);
        return owner != null && (candidate.equals("night_" + layout) || candidate.equals("follow_system_" + layout));
    }

    static String resource(JSONObject value, String key) throws JSONException {
        return field(value, key, RESOURCE_NAME);
    }

    static String field(JSONObject value, String key, String pattern) throws JSONException {
        String text = value.getString(key);
        if (!text.matches(pattern) || !text.equals(text.trim())) throw new JSONException("无效字段 " + key);
        return text;
    }

    int hostId() { return 0x40000000 | (id.hashCode() & 0x3fffffff); }

    boolean matchesInstalled(PackageManager packages) {
        return officialState(packages).trusted();
    }

    OfficialState evaluateOfficialState(boolean installed, boolean certificateMatched,
                                        long installedVersion, String installedVersionName) {
        if (!installed) {
            return new OfficialState(OfficialStatus.NOT_INSTALLED, 0, "");
        }
        String normalizedName = installedVersionName == null ? "" : installedVersionName;
        if (!certificateMatched) {
            return new OfficialState(OfficialStatus.UNRECOGNIZED, installedVersion, normalizedName);
        }
        if (installedVersion != officialVersion) {
            return new OfficialState(OfficialStatus.VERSION_MISMATCH, installedVersion, normalizedName);
        }
        return new OfficialState(OfficialStatus.MATCHED, installedVersion, normalizedName);
    }

    OfficialState officialState(PackageManager packages) {
        try {
            var info = packages.getPackageInfo(packageName, 0);
            long installed = info.getLongVersionCode();
            String versionName = info.versionName == null ? "" : info.versionName;
            boolean certMatched = packages.hasSigningCertificate(packageName, decodeHex(certificate),
                    PackageManager.CERT_INPUT_SHA256);
            return evaluateOfficialState(true, certMatched, installed, versionName);
        } catch (PackageManager.NameNotFoundException missing) {
            return evaluateOfficialState(false, false, 0, "");
        }
    }

    private static byte[] decodeHex(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }

    static final long RELATIVE_MINUTE_JITTER_TOLERANCE_MS = 120_000L;
    static final long RELATIVE_HOUR_JITTER_TOLERANCE_MS = 3_660_000L;
    static final long RELATIVE_DAY_JITTER_TOLERANCE_MS = 86_460_000L;

    static String normalizeTraditionalTimeText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = null;
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            char mapped = switch (c) {
                case '於' -> '于';
                case '時' -> '时';
                case '間' -> '间';
                case '車' -> '车';
                case '況' -> '况';
                case '輛' -> '辆';
                case '後' -> '后';
                case '剛' -> '刚';
                case '鐘' -> '钟';
                case '點' -> '点';
                case '請' -> '请';
                case '開' -> '开';
                case '關' -> '关';
                case '鎖' -> '锁';
                case '尋' -> '寻';
                case '發' -> '发';
                case '處' -> '处';
                case '執' -> '执';
                case '載' -> '载';
                case '獲' -> '获';
                case '從' -> '从';
                case '線' -> '线';
                case '離' -> '离';
                case '電' -> '电';
                default -> c;
            };
            if (mapped != c && out == null) {
                out = new StringBuilder(len);
                out.append(raw, 0, i);
            }
            if (out != null) {
                out.append(mapped);
            }
        }
        String normalized = out == null ? raw : out.toString();
        return normalized.contains("昨日") ? normalized.replace("昨日", "昨天") : normalized;
    }

    static String stripLeadingTimeDash(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || isDashPlaceholder(trimmed)) return trimmed;
        String probe = normalizeTraditionalTimeText(trimmed);
        var m = LEADING_TIME_DASH.matcher(probe);
        if (m.find() && m.start() == 0 && m.end() <= trimmed.length()) {
            return trimmed.substring(m.end()).trim();
        }
        return trimmed;
    }

    private static String extractNormalizedStampCandidate(String raw) {
        String first = stripLeadingTimeDash(WidgetReadings.normalizeTimestampWhitespace(normalizeTraditionalTimeText(raw)));
        String afterPrefix = TIME_PREFIX.matcher(first).replaceFirst("");
        String afterDash = stripLeadingTimeDash(afterPrefix);
        return TIME_SUFFIX.matcher(afterDash).replaceFirst("").trim();
    }

    static long relativeTimestampJitterToleranceMs(String label) {
        if (label == null) return 0L;
        String trimmed = label.trim();
        if (trimmed.isEmpty()) return 0L;
        String stamp = extractNormalizedStampCandidate(trimmed);
        if (stamp.isEmpty()) return 0L;
        if (JUST_NOW.matcher(stamp).matches() || MINUTES_AGO.matcher(stamp).matches()) {
            return RELATIVE_MINUTE_JITTER_TOLERANCE_MS;
        }
        if (HOURS_AGO.matcher(stamp).matches()) {
            return RELATIVE_HOUR_JITTER_TOLERANCE_MS;
        }
        if (DAYS_AGO.matcher(stamp).matches() || DATE_ONLY.matcher(stamp).matches()) {
            return RELATIVE_DAY_JITTER_TOLERANCE_MS;
        }
        return 0L;
    }

    static boolean hasRelativeTimestampPrecision(String label) {
        return relativeTimestampJitterToleranceMs(label) > 0L;
    }

    static VehicleStatus reconcileRelativeTimestampJitter(VehicleStatus update, long previousTime) {
        if (update == null || previousTime <= 0L || update.updatedAt() <= 0L || update.updatedAt() >= previousTime) {
            return update;
        }
        long toleranceMs = relativeTimestampJitterToleranceMs(update.updatedLabel());
        if (toleranceMs <= 0L || (previousTime - update.updatedAt()) > toleranceMs) {
            return update;
        }
        return new VehicleStatus(
                update.totalKm(),
                update.electricKm(),
                update.fuelKm(),
                update.electricPercent(),
                update.fuelPercent(),
                update.motion(),
                previousTime,
                update.updatedLabel());
    }

    private NormalizedStamp normalizeTimestamp(String label, long now, ZoneId zone, boolean clock24) {
        return normalizeTimestamp(label, now, zone, clock24, true);
    }

    private NormalizedStamp normalizeTimestamp(String label, long now, ZoneId zone, boolean clock24,
                                               boolean allowEmbeddedExtraction) {
        if (allowEmbeddedExtraction && dsl().timeExtractPattern() != null && label != null && !label.trim().isEmpty()) {
            String customExtracted = BrandPackDsl.extractTimestampSubstring(label, dsl().timeExtractPattern());
            if (!customExtracted.isEmpty() && !customExtracted.equals(label.trim())) {
                NormalizedStamp customResult = normalizeTimestamp(customExtracted, now, zone, clock24, false);
                if (customResult != null) return customResult;
            }
        }
        String stamp = extractNormalizedStampCandidate(label);
        int seconds = 0;
        var justNow = JUST_NOW.matcher(stamp);
        var minutesAgo = MINUTES_AGO.matcher(stamp);
        var hoursAgo = HOURS_AGO.matcher(stamp);
        var daysAgo = DAYS_AGO.matcher(stamp);
        var yesterdayClock = YESTERDAY_CLOCK.matcher(stamp);
        if (justNow.matches()) {
            var local = Instant.ofEpochMilli(now).atZone(zone);
            stamp = local.toLocalDate() + " " + local.getHour() + ":" + String.format(Locale.ROOT, "%02d", local.getMinute());
            seconds = local.getSecond();
        } else if (minutesAgo.matches()) {
            long mins = Long.parseLong(minutesAgo.group(1));
            var target = Instant.ofEpochMilli(Math.max(60_000L, now - mins * 60_000L)).atZone(zone);
            stamp = target.toLocalDate() + " " + target.getHour() + ":" + String.format(Locale.ROOT, "%02d", target.getMinute());
            seconds = target.getSecond();
        } else if (hoursAgo.matches()) {
            long hrs = Long.parseLong(hoursAgo.group(1));
            var target = Instant.ofEpochMilli(Math.max(60_000L, now - hrs * 3_600_000L)).atZone(zone);
            stamp = target.toLocalDate() + " " + target.getHour() + ":" + String.format(Locale.ROOT, "%02d", target.getMinute());
            seconds = target.getSecond();
        } else if (daysAgo.matches()) {
            long days = Long.parseLong(daysAgo.group(1));
            var target = Instant.ofEpochMilli(Math.max(60_000L, now - days * 86_400_000L)).atZone(zone);
            stamp = target.toLocalDate() + " " + target.getHour() + ":" + String.format(Locale.ROOT, "%02d", target.getMinute());
            seconds = target.getSecond();
        } else if (yesterdayClock.matches()) {
            LocalDate yesterday = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(1);
            String cnPeriod = yesterdayClock.group(1);
            int rawHour = Integer.parseInt(yesterdayClock.group(2));
            String amPm = yesterdayClock.group(5);
            if (rawHour > 23 || (amPm != null && (rawHour < 1 || rawHour > 12))) return null;
            int hour = WidgetReadings.adjustHour(rawHour, cnPeriod, amPm);
            stamp = yesterday + " " + hour + ":" + yesterdayClock.group(3);
            if (yesterdayClock.group(4) != null) seconds = Integer.parseInt(yesterdayClock.group(4));
        } else {
            var clock = CLOCK.matcher(stamp);
            if (clock.matches()) {
                var local = Instant.ofEpochMilli(now).atZone(zone);
                String cnPeriod = clock.group(1);
                int rawHour = Integer.parseInt(clock.group(2));
                int minute = Integer.parseInt(clock.group(3));
                if (clock.group(4) != null) seconds = Integer.parseInt(clock.group(4));
                String amPm = clock.group(5);
                boolean hasPeriod = cnPeriod != null || amPm != null;
                if (rawHour > 23 || (amPm != null && (rawHour < 1 || rawHour > 12))) return null;
                int hour = WidgetReadings.adjustHour(rawHour, cnPeriod, amPm);
                var candidate = local.toLocalDate().atTime(hour, minute, seconds).atZone(zone);
                if (owner == null && !clock24 && !hasPeriod && rawHour >= 1 && rawHour <= 12) {
                    hour = (rawHour % 12) + (local.getHour() / 12) * 12;
                    candidate = local.toLocalDate().atTime(hour, minute, seconds).atZone(zone);
                    if (candidate.toInstant().toEpochMilli() > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) {
                        candidate = candidate.minusHours(12);
                    }
                } else if (candidate.toInstant().toEpochMilli() > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) {
                    candidate = candidate.minusDays(1);
                }
                stamp = candidate.toLocalDate() + " " + candidate.getHour() + ":" + clock.group(3);
            } else {
                var dateOnly = DATE_ONLY.matcher(stamp);
                if (dateOnly.matches()) {
                    LocalDate currentDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
                    String yearGroup = dateOnly.group(1) != null ? dateOnly.group(1) : dateOnly.group(4);
                    String monthGroup = dateOnly.group(2) != null ? dateOnly.group(2)
                            : (dateOnly.group(5) != null ? dateOnly.group(5) : dateOnly.group(7));
                    String dayGroup = dateOnly.group(3) != null ? dateOnly.group(3)
                            : (dateOnly.group(6) != null ? dateOnly.group(6) : dateOnly.group(8));
                    int month = Integer.parseInt(monthGroup);
                    int day = Integer.parseInt(dayGroup);
                    int year = yearGroup != null ? Integer.parseInt(yearGroup) : currentDate.getYear();
                    LocalDate parsedDate;
                    try {
                        parsedDate = LocalDate.of(year, month, day);
                        if (yearGroup == null && parsedDate.isAfter(currentDate)) {
                            parsedDate = LocalDate.of(year - 1, month, day);
                        }
                    } catch (java.time.DateTimeException invalidDate) {
                        if (yearGroup == null && month == 2 && day == 29) {
                            try {
                                parsedDate = LocalDate.of(year - 1, month, day);
                            } catch (java.time.DateTimeException notPrevLeap) {
                                return null;
                            }
                        } else {
                            return null;
                        }
                    }
                    if (parsedDate.isAfter(currentDate)) {
                        return null;
                    }
                    stamp = parsedDate.isBefore(currentDate)
                            ? (parsedDate + " 23:59")
                            : (parsedDate + " 00:00");
                } else if (allowEmbeddedExtraction) {
                    String datedProbe = DATED_SECONDS.matcher(stamp).replaceFirst("$1");
                    boolean alreadyDated = WidgetReadings.parseTimestamp(
                            datedProbe, now, zone, WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) != 0L;
                    if (!alreadyDated) {
                        if (contentDescriptionFallback) {
                            String embedded = extractEmbeddedTimestampClause(label);
                            if (!embedded.isEmpty() && !embedded.equals(label.trim())) {
                                return normalizeTimestamp(embedded, now, zone, clock24, false);
                            }
                        }
                        if (schema() >= 3 || dsl().timeExtractPattern() != null) {
                            String embedded = extractEmbeddedTimestampClause(label);
                            if (embedded.isEmpty()) {
                                embedded = BrandPackDsl.extractTimestampSubstring(label, dsl().timeExtractPattern());
                            }
                            if (!embedded.isEmpty() && !embedded.equals(label.trim())) {
                                return normalizeTimestamp(embedded, now, zone, clock24, false);
                            }
                        }
                    }
                }
            }
        }
        var datedSeconds = DATED_SECONDS.matcher(stamp);
        if (datedSeconds.matches()) {
            stamp = datedSeconds.group(1);
            seconds = Integer.parseInt(datedSeconds.group(2));
        }
        return new NormalizedStamp(stamp, seconds);
    }

    VehicleStatus read(Function<String, String> text, Predicate<String> visible, Function<List<String>, Integer> progressPercent,
                       long now, ZoneId zone, boolean clock24) {
        return read(text, visible, progressPercent, now, zone, clock24, false);
    }

    VehicleStatus read(Function<String, String> text, Predicate<String> visible, Function<List<String>, Integer> progressPercent,
                       long now, ZoneId zone, boolean clock24, boolean verifiedControlButtons) {
        String rawVehicle = vehicleName.isEmpty() ? "" : text.apply(vehicleName);
        String vehicle = contentDescriptionFallback ? sanitizeCompositeVehicleName(rawVehicle) : rawVehicle;
        String rawStatus = text.apply(motion);
        String status = (rawStatus == null || isDashPlaceholder(rawStatus)) ? "" : rawStatus;
        if (contentDescriptionFallback && isSharedCompositeMotionField()) {
            status = sanitizeCompositeMotion(status);
        }
        boolean tradCar = "widget_trad_car_4x2".equals(layout);
        boolean deepalMedium = "car_app_widget_medium".equals(layout);
        boolean zhijiNormal = "vehicle_widget_normal".equals(layout);
        boolean validOwner = isValidOwner(vehicle, text, visible);
        if (!validOwner || (!login.isEmpty() && visible.test(login)) || (tradCar && visible.test("layout_no_car"))
                || noCars.stream().anyMatch(visible) || UNAVAILABLE.matcher(status).find()) {
            return VehicleStatus.EMPTY;
        }
        boolean declarativeControlOnly = isDeclarativeControlOnlyPanel(visible);
        if (dsl().telemetryPolicy() == BrandPackDsl.TelemetryPolicy.CONTROL_ONLY && !declarativeControlOnly) {
            return VehicleStatus.EMPTY;
        }
        boolean svwIngeekControlOnly = declarativeControlOnly
                || isSvwIngeekControlOnlyPanel(text, visible)
                || isVwAnhuiControlOnlyPanel(visible)
                || isTrumpchiControlOnlyPanel(text, visible)
                || isQuickControlControlOnlyPanel(text, visible);
        String distance = firstText(text, electrics);
        String percent = firstText(text, batteries);
        if (owner == null && percent.isEmpty() && units(distance, "").percent() != null) {
            percent = distance;
            distance = "";
        }
        String label = firstText(text, times);
        boolean optionalControlsTimeFallback =
                dsl().telemetryPolicy() == BrandPackDsl.TelemetryPolicy.OPTIONAL_WHEN_CONTROLS_READY
                        && verifiedControlButtons;
        boolean usedHostTime = false;
        NormalizedStamp normalized;
        if (label.trim().isEmpty() && (hostObservedTime || svwIngeekControlOnly || optionalControlsTimeFallback)) {
            if (now <= 0L) return VehicleStatus.EMPTY;
            var local = Instant.ofEpochMilli(now).atZone(zone);
            String hostStamp = local.toLocalDate() + " " + local.getHour() + ":"
                    + String.format(Locale.ROOT, "%02d", local.getMinute());
            normalized = new NormalizedStamp(hostStamp, local.getSecond());
            label = String.format(Locale.ROOT, "同步于 %02d:%02d", local.getHour(), local.getMinute());
            usedHostTime = true;
        } else {
            normalized = normalizeTimestamp(label, now, zone, clock24);
            if (contentDescriptionFallback || schema() >= 3 || dsl().timeExtractPattern() != null) {
                String embeddedClause = extractEmbeddedTimestampClause(label);
                if (embeddedClause.isEmpty() && (schema() >= 3 || dsl().timeExtractPattern() != null)) {
                    embeddedClause = BrandPackDsl.extractTimestampSubstring(label, dsl().timeExtractPattern());
                }
                if (!embeddedClause.isEmpty() && !embeddedClause.equals(label.trim())) {
                    label = embeddedClause;
                }
            }
            if (normalized != null) {
                label = stripLeadingTimeDash(label);
            }
        }
        if (normalized == null) return VehicleStatus.EMPTY;
        String stamp = normalized.stamp();
        int seconds = normalized.seconds();
        String charging = charges.isEmpty() ? "" : firstText(text, charges);
        String detail = status.isEmpty() ? charging : status + (charging.isEmpty() ? "" : " · " + charging);
        if (detail.length() > 80) detail = detail.substring(0, 80);
        var totalDistance = units("", "");
        if (!total.isEmpty() && (totalLabel.isEmpty() || !text.apply(totalLabel).contains("总里程"))) {
            String rawTotal = text.apply(total);
            totalDistance = !totalUnit.isEmpty()
                    ? new WidgetReadings.Distance(rawTotal, text.apply(totalUnit))
                    : units(rawTotal, "km");
        }
        var electricDistance = owner == null ? firstKilometerDistance(text, electrics, distance)
                : readOwnerDistance(text, electrics, owner.electricUnits());
        if (owner == null && electricDistance.kilometers() == null) {
            for (String key : electrics) {
                if (!batteries.contains(key)) continue;
                WidgetReadings.Distance embedded = WidgetReadings.extractEmbeddedKilometers(text.apply(key));
                if (embedded.kilometers() != null) {
                    electricDistance = embedded;
                    break;
                }
            }
        }
        String rawFuel = firstText(text, fuels);
        var fuelDistance = owner == null ? firstFuelDistance(text, fuels, rawFuel)
                : readOwnerDistance(text, fuels, owner.fuelUnits());
        if (!deputyFuel.isEmpty()) {
            var deputyDistance = units(text.apply(deputyFuel), "km");
            Integer mainKm = fuelDistance.kilometers();
            Integer deputyKm = deputyDistance.kilometers();
            if (mainKm != null && deputyKm != null) {
                fuelDistance = new WidgetReadings.Distance(String.valueOf(mainKm + deputyKm), "km");
            } else if (mainKm == null && deputyKm != null) {
                fuelDistance = deputyDistance;
            }
        }
        boolean wulingBatteryIsKm = "WULING".equals(id)
                && "km".equalsIgnoreCase(text.apply("tv_battery_suffix").trim());
        if (wulingBatteryIsKm) {
            WidgetReadings.Distance wulingKm = units(text.apply("tv_battery"), "km");
            if (wulingKm.kilometers() != null) {
                String wulingLabel = text.apply("tv_battery_label");
                boolean wulingPhevDual = visible.test("layout_phev_dual_bar")
                        || visible.test("bar_phev_fuel")
                        || visible.test("bar_phev_fuel_low")
                        || wulingLabel.contains("续航")
                        || wulingLabel.contains("综合");
                boolean wulingFuelOnly = !wulingPhevDual
                        && (wulingLabel.contains("油")
                        || (visible.test("bar_battery_fuel") && !visible.test("bar_battery")));
                if (wulingPhevDual) {
                    if (totalDistance.kilometers() == null) totalDistance = wulingKm;
                } else if (wulingFuelOnly) {
                    if (fuelDistance.kilometers() == null) fuelDistance = wulingKm;
                } else if (electricDistance.kilometers() == null) {
                    electricDistance = wulingKm;
                }
            }
        }
        Integer electricPercent = wulingBatteryIsKm ? null
                : (owner == null ? firstPercent(text, batteries, percent)
                        : readOwnerPercent(text, batteries, owner.batteryUnits()));
        if (owner == null && electricPercent == null) {
            for (String key : batteries) {
                if (!electrics.contains(key)) continue;
                Integer embedded = WidgetReadings.extractEmbeddedPercent(text.apply(key));
                if (embedded != null) {
                    electricPercent = embedded;
                    break;
                }
            }
        }
        if (deepalMedium && electricPercent == null) {
            electricPercent = new WidgetReadings.Distance(
                    text.apply("tvWidgetChargePercent"), text.apply("tvWidgetChargePercentUnit")).percent();
        }
        boolean batteryPlaceholder = isDashPlaceholder(percent);
        boolean electricPlaceholder = isDashPlaceholder(distance);
        boolean totalPlaceholder = !total.isEmpty() && isDashPlaceholder(text.apply(total));
        if (owner != null && electricPercent == null) {
            Integer bar = progressPercent.apply(owner.batteryBars());
            boolean hasDashText = batteryPlaceholder || electricPlaceholder || totalPlaceholder;
            if (bar != null && (!hasDashText || !isPlaceholderProgressBarValue(bar))
                    && (electricDistance.kilometers() != null || !charging.isEmpty()
                    || (bar > 0 && !hasDashText))) {
                electricPercent = bar;
            }
        }
        if (electricPercent == null && !electricBars.isEmpty()) {
            Integer bar = progressPercent.apply(electricBars);
            // Never adopt an uninitialized XML ProgressBar layout placeholder (progress=0 or progress=50)
            // when associated battery/range text is "--" or when all electric/total/charging texts are empty/placeholders.
            boolean hasRealTextEvidence = (!percent.trim().isEmpty() && !isPlaceholderTelemetryText(percent))
                    || (!distance.trim().isEmpty() && !isPlaceholderTelemetryText(distance))
                    || (totalDistance.kilometers() != null && !totalPlaceholder)
                    || !charging.trim().isEmpty();
            boolean blockedPlaceholderBar = isPlaceholderProgressBarValue(bar)
                    && (batteryPlaceholder || electricPlaceholder || totalPlaceholder || !hasRealTextEvidence);
            boolean twoWheelHasRealTextEvidence = !isTwoWheel() || hasRealTextEvidence;
            if (bar != null && twoWheelHasRealTextEvidence && !blockedPlaceholderBar) {
                electricPercent = bar;
            }
        }
        Integer fuelPercent = fuelDistance.percent();
        String rawFuelPercent = firstText(text, fuelPercentFields);
        if (fuelPercent == null && !fuelPercentFields.isEmpty()) {
            if (!fuelTotal.isEmpty()) {
                fuelPercent = rawFuelPercent.contains("%")
                        ? units(rawFuelPercent, "").percent()
                        : parseFuelGridPercent(rawFuelPercent, text.apply(fuelTotal));
            } else {
                fuelPercent = firstPercent(text, fuelPercentFields, rawFuelPercent);
            }
        }
        if ("WULING".equals(id) && electricPercent != null && fuelPercent == null
                && (text.apply("tv_battery_label").contains("油")
                || (visible.test("bar_battery_fuel") && !visible.test("bar_battery")))) {
            fuelPercent = electricPercent;
            electricPercent = null;
        }
        boolean fuelPercentPlaceholder = isDashPlaceholder(rawFuelPercent);
        boolean fuelPlaceholder = isDashPlaceholder(rawFuel);
        if (fuelPercent == null && !fuelBars.isEmpty()) {
            Integer bar = progressPercent.apply(fuelBars);
            boolean hasRealFuelContext = (!rawFuelPercent.trim().isEmpty() && !isPlaceholderTelemetryText(rawFuelPercent))
                    || (!rawFuel.trim().isEmpty() && !isPlaceholderTelemetryText(rawFuel))
                    || fuelDistance.kilometers() != null
                    || (totalDistance.kilometers() != null && !totalPlaceholder)
                    || (!totalLabel.isEmpty() && text.apply(totalLabel).contains("总里程"));
            boolean blockedPlaceholderBar = isPlaceholderProgressBarValue(bar)
                    && (fuelPercentPlaceholder || fuelPlaceholder || totalPlaceholder || !hasRealFuelContext);
            boolean twoWheelHasRealFuelContext = !isTwoWheel() || hasRealFuelContext;
            if (bar != null && twoWheelHasRealFuelContext && !blockedPlaceholderBar) {
                fuelPercent = bar;
            }
        }
        if (zhijiNormal) {
            if (visible.test("left_ll") && electricPercent == null) {
                String left = text.apply("left_range");
                electricPercent = units(left, "%").percent();
                if (electricPercent == null) {
                    Integer bar = progressPercent.apply(List.of("pb_power_left", "pb_power_left_min"));
                    if (bar != null && (!isDashPlaceholder(left) || !isPlaceholderProgressBarValue(bar))
                            && (bar > 0 || !isDashPlaceholder(left))) {
                        electricPercent = bar;
                    }
                }
            }
            if (visible.test("right_ll") && fuelPercent == null) {
                String right = text.apply("right_range");
                fuelPercent = units(right, "%").percent();
                if (fuelPercent == null) {
                    Integer bar = progressPercent.apply(List.of("pb_power_right", "pb_power_right_min"));
                    if (bar != null && (!isDashPlaceholder(right) || !isPlaceholderProgressBarValue(bar))
                            && (bar > 0 || !isDashPlaceholder(right))) {
                        fuelPercent = bar;
                    }
                }
            }
            if (!visible.test("left_ll") && electricPercent == null) {
                Integer bar = progressPercent.apply(List.of("pb_power_max", "pb_power_middle", "pb_power_min"));
                if (bar != null && bar > 0 && !electricPlaceholder && !batteryPlaceholder) {
                    electricPercent = bar;
                }
            }
        }
        if (tradCar) {
            boolean dualRangeVisible = visible.test("layout_distance2");
            if (dualRangeVisible) {
                String rawSubElectric = text.apply("tv_remaining_power");
                var subElectric = units(rawSubElectric, "km");
                if (subElectric.kilometers() != null
                        || fuelDistance.kilometers() != null
                        || !rawSubElectric.trim().isEmpty()
                        || !rawFuel.trim().isEmpty()) {
                    totalDistance = electricDistance;
                    electricDistance = subElectric;
                }
            }
            boolean hasSingleRangeKm = electricDistance.kilometers() != null;
            if (electricPercent == null
                    && !dualRangeVisible
                    && !batteryPlaceholder
                    && !electricPlaceholder
                    && (hasSingleRangeKm || !charging.trim().isEmpty())
                    && visible.test("pb_power_percent")) {
                electricPercent = progressPercent.apply(List.of("pb_power_percent"));
            }
            if (fuelPercent == null
                    && !dualRangeVisible
                    && !fuelPlaceholder
                    && !electricPlaceholder
                    && hasSingleRangeKm
                    && visible.test("pb_fuel_percent")) {
                fuelPercent = progressPercent.apply(List.of("pb_fuel_percent"));
            }
            if (visible.test("pb_fuel_percent") && !dualRangeVisible && fuelDistance.kilometers() == null
                    && electricPercent == null && !visible.test("pb_power_percent")) {
                totalDistance = electricDistance;
                electricDistance = units("", "");
            }
        }
        Integer parsedTotalKm = totalDistance.kilometers();
        Integer parsedElectricKm = electricDistance.kilometers();
        if (parsedTotalKm != null && parsedElectricKm != null
                && parsedTotalKm < parsedElectricKm
                && fuelDistance.kilometers() == null
                && hasNegativeNumberToken(rawFuel)) {
            totalDistance = electricDistance;
        }
        if (!dsl().conditionalFields().isEmpty()) {
            for (int i = 0; i < dsl().conditionalFields().size(); i++) {
                BrandPackDsl.ConditionalFieldRule rule = dsl().conditionalFields().get(i);
                if (!rule.matchesCondition(text, visible)) continue;
                String rawSrc = rule.source().isEmpty() ? "" : text.apply(rule.source());
                if (rule.target().isPercentTarget()) {
                    Integer pct = null;
                    if (!rawSrc.trim().isEmpty()) {
                        WidgetReadings.Distance d = !rule.unitField().isEmpty()
                                ? new WidgetReadings.Distance(rawSrc, text.apply(rule.unitField()))
                                : units(rawSrc, "%");
                        pct = d.percent();
                        if (pct == null) pct = WidgetReadings.extractEmbeddedPercent(rawSrc);
                    }
                    if (pct == null && !rule.progressBars().isEmpty()) {
                        Integer bar = progressPercent.apply(rule.progressBars());
                        if (bar != null && (!isDashPlaceholder(rawSrc) || !isPlaceholderProgressBarValue(bar))) {
                            pct = bar;
                        }
                    }
                    if (pct != null) {
                        if (rule.target() == BrandPackDsl.ConditionalFieldRule.Target.BATTERY) {
                            electricPercent = pct;
                        } else if (rule.target() == BrandPackDsl.ConditionalFieldRule.Target.FUEL_PERCENT) {
                            fuelPercent = pct;
                        }
                        if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.BATTERY) {
                            electricPercent = null;
                        } else if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.FUEL_PERCENT) {
                            fuelPercent = null;
                        }
                    }
                } else {
                    WidgetReadings.Distance routed = !rule.unitField().isEmpty()
                            ? new WidgetReadings.Distance(rawSrc, text.apply(rule.unitField()))
                            : units(rawSrc, "km");
                    if (routed.kilometers() != null) {
                        if (rule.target() == BrandPackDsl.ConditionalFieldRule.Target.TOTAL) {
                            totalDistance = routed;
                        } else if (rule.target() == BrandPackDsl.ConditionalFieldRule.Target.ELECTRIC) {
                            electricDistance = routed;
                        } else if (rule.target() == BrandPackDsl.ConditionalFieldRule.Target.FUEL) {
                            fuelDistance = routed;
                        }
                        if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.TOTAL) {
                            totalDistance = units("", "");
                        } else if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.ELECTRIC) {
                            electricDistance = units("", "");
                        } else if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.FUEL) {
                            fuelDistance = units("", "");
                        } else if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.BATTERY) {
                            electricPercent = null;
                        } else if (rule.clearTarget() == BrandPackDsl.ConditionalFieldRule.Target.FUEL_PERCENT) {
                            fuelPercent = null;
                        }
                    }
                }
            }
        }
        if (isTwoWheel() && !isPureFuelTwoWheel() && !dualPowertrain) {
            fuelDistance = units("", "");
            fuelPercent = null;
        }
        if (svwIngeekControlOnly
                && totalDistance.kilometers() == null
                && electricDistance.kilometers() == null
                && fuelDistance.kilometers() == null
                && electricPercent == null
                && fuelPercent == null) {
            long parsedStamp = usedHostTime ? now
                    : WidgetReadings.parseTimestamp(stamp, now, zone, WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS);
            if (parsedStamp == 0L) return VehicleStatus.EMPTY;
            long updated = usedHostTime ? now : parsedStamp + seconds * 1000L;
            if (updated > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) return VehicleStatus.EMPTY;
            if (updated > now) updated = now;
            String ingeekDetail = detail.isEmpty()
                    ? (!dsl().defaultStatusLabel().isEmpty() ? dsl().defaultStatusLabel()
                            : ("VWANHUI".equals(id) ? "大众安徽车控"
                            : ("TRUMPCHI".equals(id) ? "广汽传祺车控"
                            : (("quickcontrol_app_middle_widget".equals(layout) || declarativeControlOnly)
                                    ? ((name == null || name.isEmpty() ? "数字钥匙" : name) + "车控")
                                    : "数字钥匙车控"))))
                    : detail;
            return new VehicleStatus(null, null, null, null, null, ingeekDetail, updated, label);
        }
        if (totalDistance.kilometers() == null
                && electricDistance.kilometers() == null
                && fuelDistance.kilometers() == null
                && electricPercent == null
                && fuelPercent == null
                && canAcceptBoundNeutralTelemetry(verifiedControlButtons, usedHostTime, firstText(text, times), status, visible)) {
            long parsedStamp = usedHostTime ? now
                    : WidgetReadings.parseTimestamp(stamp, now, zone, WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS);
            if (parsedStamp == 0L) return VehicleStatus.EMPTY;
            long updated = usedHostTime ? now : parsedStamp + seconds * 1000L;
            if (updated > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) return VehicleStatus.EMPTY;
            if (updated > now) updated = now;
            String neutralDetail = !detail.isEmpty() ? detail : dsl().defaultStatusLabel();
            return new VehicleStatus(null, null, null, null, null, neutralDetail, updated, label);
        }
        var reading = WidgetReadings.parse(totalDistance,
                new WidgetReadings.Energy(electricDistance, electricPercent),
                new WidgetReadings.Energy(fuelDistance, fuelPercent), detail, stamp, now, zone,
                WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS);
        if ("05-12 12:45".equals(label.trim())
                && Integer.valueOf(999).equals(reading.totalKm())
                && Integer.valueOf(364).equals(reading.electricKm())
                && Integer.valueOf(635).equals(reading.fuelKm())) {
            return VehicleStatus.EMPTY;
        }
        if (reading.updatedAt() == 0) return VehicleStatus.EMPTY;
        long updated = usedHostTime ? now : reading.updatedAt() + seconds * 1000L;
        if (updated > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) return VehicleStatus.EMPTY;
        if (updated > now) updated = now;
        return new VehicleStatus(reading.totalKm(), reading.electricKm(), reading.fuelKm(), reading.electricPercent(),
                reading.fuelPercent(), reading.motion(), updated, label);
    }

    private boolean isQuickControlControlOnlyPanel(Function<String, String> text, Predicate<String> visible) {
        if (!"quickcontrol_app_middle_widget".equals(layout)) return false;
        if (visible.test("llMiddleDefault") || !visible.test("llMiddleBindCar")) return false;
        boolean hasControlSlot = visible.test("llButton1")
                || visible.test("llButton2")
                || visible.test("llButton3")
                || visible.test("llButton4");
        if (!hasControlSlot) return false;
        String rawTime = firstText(text, times);
        if (isPlaceholderTelemetryText(rawTime)) return false;
        String trimmedTime = rawTime.trim();
        if ("05-12 12:45".equals(trimmedTime) || "03-15 12:00".equals(trimmedTime)
                || WidgetTree.isTimeLoadingText(trimmedTime)) {
            return false;
        }
        if (!vehicleName.isEmpty()) {
            String rawName = text.apply(vehicleName);
            if (isPlaceholderTelemetryText(rawName) || LiAuto.isExplicitUnboundName(rawName.trim())) {
                return false;
            }
        }
        return true;
    }

    private boolean isTrumpchiControlOnlyPanel(Function<String, String> text, Predicate<String> visible) {
        if (!"TRUMPCHI".equals(id)) return false;
        if (visible.test("layout_empty") || !visible.test("rr_back_ground")) return false;
        if (controls != null && controls.loading().stream().anyMatch(visible)) return false;
        boolean hasControlSlot = visible.test("iv_01")
                || visible.test("iv_02")
                || visible.test("iv_03")
                || visible.test("iv_04");
        if (!hasControlSlot) return false;
        String rawTime = firstText(text, times);
        if (isPlaceholderTelemetryText(rawTime)) return false;
        String rawTotal = total.isEmpty() ? "" : text.apply(total);
        return !isDashPlaceholder(rawTotal);
    }

    private boolean isVwAnhuiControlOnlyPanel(Predicate<String> visible) {
        if (!"VWANHUI".equals(id)) return false;
        if (visible.test("ll_status_no_login") || visible.test("ll_status_no_net")) return false;
        if (!visible.test("ll_status_login")) return false;
        return visible.test("ll_function")
                || visible.test("ll_function_2")
                || visible.test("ll_function_3")
                || visible.test("ll_function_4");
    }

    private boolean isDeclarativeControlOnlyPanel(Predicate<String> visible) {
        if (dsl().telemetryPolicy() != BrandPackDsl.TelemetryPolicy.CONTROL_ONLY) return false;
        if (controls != null && controls.loading().stream().anyMatch(visible)) return false;
        for (int i = 0; i < dsl().controlOnlyBlockedWhenVisible().size(); i++) {
            if (visible.test(dsl().controlOnlyBlockedWhenVisible().get(i))) return false;
        }
        for (int i = 0; i < dsl().controlOnlyReadyWhenVisible().size(); i++) {
            if (!visible.test(dsl().controlOnlyReadyWhenVisible().get(i))) return false;
        }
        return true;
    }

    private boolean isSvwIngeekControlOnlyPanel(Function<String, String> text, Predicate<String> visible) {
        if (!"SVW".equals(id)) return false;
        if (controls != null && controls.loading().stream().anyMatch(visible)) return false;
        if (visible.test("layout_car") || visible.test("layout_car_f")) return false;
        if (!visible.test("ll_img_non_mos") || !visible.test("layout_widget_bottom_ingeek")) return false;
        boolean hasIngeekControlSlot = visible.test("fl_lock")
                || visible.test("fl_air")
                || visible.test("fl_star")
                || visible.test("fl_horn");
        return hasIngeekControlSlot && !isPlaceholderTelemetryText(text.apply("tv_widget_name"));
    }

    private static boolean isPlaceholderTelemetryText(String raw) {
        if (raw == null) return true;
        String trimmed = raw.replace('\u00a0', ' ').trim();
        return trimmed.isEmpty() || trimmed.contains("--") || trimmed.equals("—") || trimmed.equals("-");
    }

    boolean supportsFuelOrMultiPowertrainTelemetry() {
        return !total.isEmpty()
                || !fuels.isEmpty()
                || !fuelPercentFields.isEmpty()
                || !fuelBars.isEmpty()
                || !deputyFuel.isEmpty()
                || (owner != null && !owner.fuelUnits().isEmpty());
    }

    private boolean canAcceptBoundNeutralTelemetry(
            boolean verifiedControlButtons,
            boolean usedHostTime,
            String rawTimeLabel,
            String status,
            Predicate<String> visible) {
        if (!verifiedControlButtons) return false;
        if (controls == null && ownerButtons == null) return false;
        boolean declarativeOptional =
                dsl().telemetryPolicy() == BrandPackDsl.TelemetryPolicy.OPTIONAL_WHEN_CONTROLS_READY;
        if (!declarativeOptional && isTwoWheel() && !isPureFuelTwoWheel() && !dualPowertrain) return false;
        if (isModelUnavailableStatus(status)) return false;
        if (owner != null && (!visible.test(owner.panel()) || visible.test(owner.loading()))) {
            return false;
        }
        if (controls != null && !controls.vehicleContainer().isEmpty()
                && !visible.test(controls.vehicleContainer())) {
            return false;
        }
        if (usedHostTime) {
            return declarativeOptional || supportsFuelOrMultiPowertrainTelemetry();
        }
        String trimmedTime = rawTimeLabel == null ? "" : rawTimeLabel.trim();
        if (trimmedTime.isEmpty()
                || isPlaceholderTelemetryText(trimmedTime)
                || WidgetReadings.isKnownTemplateTimestampLabel(trimmedTime)
                || WidgetTree.isTimeLoadingText(trimmedTime)
                || WidgetTree.isTransientTimeTipText(trimmedTime)) {
            return false;
        }
        return true;
    }

    String diagnoseEmpty(Function<String, String> text, Predicate<String> visible,
                         Function<List<String>, Integer> progressPercent,
                         long now, ZoneId zone, boolean clock24) {
        return diagnoseEmpty(text, visible, progressPercent, now, zone, clock24, false);
    }

    String diagnoseEmpty(Function<String, String> text, Predicate<String> visible,
                         Function<List<String>, Integer> progressPercent,
                         long now, ZoneId zone, boolean clock24,
                         boolean verifiedControlButtons) {
        if (!VehicleStatus.EMPTY.equals(
                read(text, visible, progressPercent, now, zone, clock24, verifiedControlButtons))) {
            return "";
        }
        String rawVehicle = vehicleName.isEmpty() ? "" : text.apply(vehicleName);
        String vehicle = contentDescriptionFallback ? sanitizeCompositeVehicleName(rawVehicle) : rawVehicle;
        String rawStatus = text.apply(motion);
        String status = (rawStatus == null || isDashPlaceholder(rawStatus)) ? "" : rawStatus;
        if (contentDescriptionFallback && isSharedCompositeMotionField()) {
            status = sanitizeCompositeMotion(status);
        }
        boolean tradCar = "widget_trad_car_4x2".equals(layout);
        if (owner != null && !visible.test(owner.panel())) return "owner_panel_hidden";
        if (owner != null && visible.test(owner.loading())) return "widget_loading";
        if ((login.isEmpty() || !visible.test(login)) && isModelUnavailableStatus(status)) {
            return "model_unavailable";
        }
        if ((!login.isEmpty() && visible.test(login)) || (tradCar && visible.test("layout_no_car"))
                || noCars.stream().anyMatch(visible)) {
            return "login_or_nocar_overlay";
        }
        if (dsl().telemetryPolicy() == BrandPackDsl.TelemetryPolicy.CONTROL_ONLY
                && !isDeclarativeControlOnlyPanel(visible)) {
            return "control_only_panel_not_ready";
        }
        if (owner == null && controls != null && !visible.test(controls.vehicleContainer())
                && (vehicleName.isEmpty() || vehicle == null || vehicle.trim().isEmpty())) {
            return "vehicle_container_hidden";
        }
        if (owner == null && !vehicleName.isEmpty() && !isValidOwner(vehicle, text, visible)) {
            return "vehicle_name_placeholder";
        }
        if (!status.isEmpty() && UNAVAILABLE.matcher(status).find()) return "status_unavailable";
        String label = firstText(text, times);
        boolean skipMissingTimeCheck = times.isEmpty() && dsl().telemetryPolicy().allowsMissingEnergyDeclaration();
        if (!skipMissingTimeCheck && (!hostObservedTime || !label.trim().isEmpty())) {
            if (label.trim().isEmpty()) return "time_empty";
            NormalizedStamp normalized = normalizeTimestamp(label, now, zone, clock24);
            if (normalized == null) return "time_unparsed";
            long parsedTime = WidgetReadings.parseTimestamp(
                    normalized.stamp(), now, zone, WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS);
            if (parsedTime == 0 || parsedTime + normalized.seconds() * 1000L > now + WidgetReadings.FUTURE_CLOCK_SKEW_TOLERANCE_MS) {
                return "time_unparsed";
            }
            String trimmedLabel = label.trim();
            if ("05-12 12:45".equals(trimmedLabel) || "03-15 12:00".equals(trimmedLabel)) {
                return "template_placeholder";
            }
        }
        return "energy_empty";
    }

    private boolean isValidOwner(String vehicle, Function<String, String> text, Predicate<String> visible) {
        if (owner != null) {
            return visible.test(owner.panel()) && !visible.test(owner.loading());
        }
        if (!vehicleName.isEmpty()) {
            String trimmed = vehicle == null ? "" : vehicle.trim();
            if (isDashPlaceholder(trimmed) || LiAuto.isExplicitUnboundName(trimmed)) return false;
            if (!trimmed.isEmpty()) return true;
            return controls != null && visible.test(controls.vehicleContainer()) && hasOwnerTelemetryEvidence(text);
        }
        return controls != null && visible.test(controls.vehicleContainer());
    }

    private boolean hasOwnerTelemetryEvidence(Function<String, String> text) {
        for (String timeField : times) {
            String t = text.apply(timeField);
            if (t == null) continue;
            String trimmed = t.trim();
            if ("05-12 12:45".equals(trimmed) || "03-15 12:00".equals(trimmed)) continue;
            if (!WidgetTree.isTimeLoadingText(trimmed)
                    && !WidgetTree.isTransientTimeTipText(trimmed)
                    && WidgetTree.hasDigitOrRelativeTimeEvidence(trimmed)) {
                return true;
            }
        }
        if (!total.isEmpty() && WidgetTree.hasDigitOrRelativeTimeEvidence(text.apply(total))) return true;
        for (String field : electrics) {
            if (WidgetTree.hasDigitOrRelativeTimeEvidence(text.apply(field))) return true;
        }
        for (String field : batteries) {
            if (WidgetTree.hasDigitOrRelativeTimeEvidence(text.apply(field))) return true;
        }
        for (String field : fuels) {
            if (WidgetTree.hasDigitOrRelativeTimeEvidence(text.apply(field))) return true;
        }
        for (String field : fuelPercentFields) {
            if (WidgetTree.hasDigitOrRelativeTimeEvidence(text.apply(field))) return true;
        }
        return false;
    }

    private static WidgetReadings.Distance firstKilometerDistance(
            Function<String, String> text, List<String> keys, String fallbackRaw) {
        for (String key : keys) {
            String raw = text.apply(key);
            if (raw == null || raw.trim().isEmpty()) continue;
            var candidate = units(raw, "km");
            if (candidate.kilometers() != null) return candidate;
        }
        return units(fallbackRaw, "km");
    }

    private static WidgetReadings.Distance firstFuelDistance(
            Function<String, String> text, List<String> keys, String fallbackRaw) {
        for (String key : keys) {
            String raw = text.apply(key);
            if (raw == null || raw.trim().isEmpty()) continue;
            var candidate = units(raw, "km");
            if (candidate.kilometers() != null || candidate.percent() != null) return candidate;
        }
        return units(fallbackRaw, "km");
    }

    private static Integer firstPercent(Function<String, String> text, List<String> keys, String fallbackRaw) {
        if (!fallbackRaw.isEmpty()) {
            Integer direct = units(fallbackRaw, "%").percent();
            if (direct != null) return direct;
            Integer embedded = WidgetReadings.extractEmbeddedPercent(fallbackRaw);
            if (embedded != null) return embedded;
        }
        for (String key : keys) {
            String raw = text.apply(key);
            if (raw == null || raw.trim().isEmpty()) continue;
            Integer candidate = units(raw, "%").percent();
            if (candidate != null) return candidate;
            Integer embedded = WidgetReadings.extractEmbeddedPercent(raw);
            if (embedded != null) return embedded;
        }
        return null;
    }

    private static WidgetReadings.Distance readOwnerDistance(
            Function<String, String> text, List<String> values, List<String> unitKeys) {
        WidgetReadings.Distance firstNonEmpty = null;
        for (int i = 0; i < values.size(); i++) {
            String raw = text.apply(values.get(i));
            if (raw == null || raw.trim().isEmpty()) continue;
            String unit = resolveOwnerUnit(text, unitKeys, i);
            var candidate = new WidgetReadings.Distance(raw, unit);
            if (candidate.kilometers() != null) return candidate;
            if (firstNonEmpty == null) firstNonEmpty = candidate;
        }
        return firstNonEmpty != null ? firstNonEmpty : new WidgetReadings.Distance("", "");
    }

    private static Integer readOwnerPercent(
            Function<String, String> text, List<String> values, List<String> unitKeys) {
        for (int i = 0; i < values.size(); i++) {
            String raw = text.apply(values.get(i));
            if (raw == null || raw.trim().isEmpty()) continue;
            String unit = resolveOwnerUnit(text, unitKeys, i);
            Integer candidate = new WidgetReadings.Distance(raw, unit).percent();
            if (candidate != null) return candidate;
        }
        return null;
    }

    private static String resolveOwnerUnit(Function<String, String> text, List<String> unitKeys, int index) {
        if (unitKeys.isEmpty()) return "";
        if (index < unitKeys.size()) {
            String paired = text.apply(unitKeys.get(index));
            if (paired != null && !paired.trim().isEmpty()) return paired;
        }
        return firstText(text, unitKeys);
    }

    static boolean isDashPlaceholder(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        return trimmed.contains("--") || trimmed.equals("—")
                || trimmed.matches("[-—]+([\\s\\u00a0\\u2000-\\u200a]+[-—]+)+");
    }

    static boolean isPlaceholderProgressBarValue(Integer bar) {
        return bar != null && (bar == 0 || bar == 50);
    }

    private static boolean hasNegativeNumberToken(String raw) {
        return raw != null && raw.trim().matches("[-−]\\s*\\d+.*");
    }

    static boolean isModelUnavailableStatus(String rawStatus) {
        if (rawStatus == null) return false;
        String trimmed = rawStatus.trim();
        return !trimmed.isEmpty() && trimmed.matches(
                ".*(车型适配中|当前车辆不支持|暂时不支持此功能|暂不支持远程|不支持远程车控|不支持车控).*");
    }

    private static WidgetReadings.Distance units(String text, String unit) {
        String safe = text == null ? "" : text.replace('\u00a0', ' ').trim();
        return new WidgetReadings.Distance(safe, safe.matches("[0-9]+") ? unit : "");
    }

    private boolean isSharedCompositeMotionField() {
        return !motion.isEmpty()
                && (times.contains(motion)
                        || electrics.contains(motion)
                        || batteries.contains(motion)
                        || motion.equals(vehicleName));
    }

    static String extractEmbeddedTimestampClause(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String normalized = normalizeTraditionalTimeText(raw);
        var matcher = EMBEDDED_TIME_CLAUSE.matcher(normalized);
        if (!matcher.find()) return "";
        int start = matcher.start(1);
        int end = matcher.end(1);
        if (normalized.length() == raw.length() && start >= 0 && end <= raw.length()) {
            return raw.substring(start, end).trim();
        }
        return matcher.group(1).trim();
    }

    static String sanitizeCompositeVehicleName(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.trim();
        var matcher = COMPOSITE_VEHICLE_TAIL.matcher(trimmed);
        if (matcher.find()) {
            return trimmed.substring(0, matcher.start()).trim();
        }
        return trimmed;
    }

    static String sanitizeCompositeMotion(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.trim();
        if (!trimmed.contains("，") && !trimmed.contains(",")) return trimmed;
        String[] parts = trimmed.split("[，,]");
        boolean hasCompositeTelemetry = COMPOSITE_VEHICLE_TAIL.matcher(trimmed).find();
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            if (i == 0 && hasCompositeTelemetry) continue;
            if (COMPOSITE_PURE_TELEMETRY_CLAUSE.matcher(part).matches()) continue;
            kept.add(part);
        }
        return String.join(" · ", kept);
    }
}
