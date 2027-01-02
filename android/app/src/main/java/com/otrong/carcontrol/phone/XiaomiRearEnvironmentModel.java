package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure JVM policy, preference model, Xiaomi weather cursor sanitizer, Open-Meteo WMO code mapper,
 * lunar month/day formatter, 45-minute cache TTL evaluator, and vehicle-weather micro-advisory
 * engine for Xiaomi 17 Pro / 18 Pro rear-screen date, weekday, and weather display.
 *
 * <p>Kept free of Android runtime {@code Context}/{@code Cursor}/{@code LocationManager} bindings
 * so all formatting, caching, and weather-advisory rules can be deterministically verified in pure
 * Java 8 JUnit tests without Robolectric.
 */
final class XiaomiRearEnvironmentModel {

    static final String KEY_ENV_INFO_MODE = "rear.env.infoMode";
    static final String KEY_SHOW_LUNAR = "rear.env.showLunar";
    static final String KEY_CACHED_WEATHER_JSON = "rear.env.cachedWeatherJson";

    static final String MIUI_WEATHER_PACKAGE = "com.miui.weather2";
    static final String MIUI_WEATHER_CONTENT_URI = "content://weather/actualWeatherData/1";
    static final String OPEN_METEO_FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast";

    /** 45-minute freshness TTL for weather snapshots before passive refresh. */
    static final long WEATHER_CACHE_TTL_MS = 45L * 60L * 1000L;
    /** 6-hour maximum display retention for cached weather when offline or passive refresh is deferred. */
    static final long WEATHER_MAX_DISPLAY_AGE_MS = 6L * 60L * 60L * 1000L;
    /** 5-minute minimum backoff between fallback HTTP attempts on transient network failures. */
    static final long WEATHER_HTTP_RETRY_COOLDOWN_MS = 5L * 60L * 1000L;

    static final int FREEZE_ADVISORY_MAX_TEMP_C = 2;
    static final int SEVERE_FREEZE_MAX_TEMP_C = -3;
    static final int HEAT_ADVISORY_MIN_TEMP_C = 35;

    private static final Pattern FIRST_SIGNED_FLOAT_PATTERN =
            Pattern.compile("([+-]?\\d+(?:\\.\\d+)?)");

    private static final String[] LUNAR_MONTH_NAMES = {
            "正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月"
    };

    private static final String[] LUNAR_DAY_NAMES = {
            "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
            "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
    };

    private XiaomiRearEnvironmentModel() {}

    /**
     * Progressive 3-tier rear-screen calendar &amp; weather display mode:
     * <ul>
     *   <li>{@link #OFF}: Hides the lower-left environment capsule completely;</li>
     *   <li>{@link #DATE_WEEKDAY}: Shows date, day-of-week, and optional lunar date;</li>
     *   <li>{@link #DATE_WEATHER}: Shows date/weekday (+ optional lunar) and real-time weather
     *       with zero runtime location permission prompts.</li>
     * </ul>
     */
    enum RearEnvInfoMode {
        OFF("off", 0, "关闭", "隐藏日期星期与天气，保持精简车况布局"),
        DATE_WEEKDAY("date_weekday", 1, "日期星期", "左下角显示日期、星期与可选农历"),
        DATE_WEATHER("date_weather", 2, "日期+天气", "左下角显示日期星期与实时天气（优先同步小米天气，零定位弹窗）");

        final String id;
        final int wireCode;
        final String label;
        final String subtitle;

        RearEnvInfoMode(String id, int wireCode, String label, String subtitle) {
            this.id = id;
            this.wireCode = wireCode;
            this.label = label;
            this.subtitle = subtitle;
        }

        boolean isEnabled() {
            return this != OFF;
        }

        boolean includesWeather() {
            return this == DATE_WEATHER;
        }

        static RearEnvInfoMode fromId(String raw) {
            if (raw != null) {
                String clean = raw.trim();
                for (RearEnvInfoMode mode : values()) {
                    if (mode.id.equalsIgnoreCase(clean)) {
                        return mode;
                    }
                }
            }
            return DATE_WEATHER;
        }

        RearEnvInfoMode next() {
            RearEnvInfoMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    /**
     * Normalized 5-state visual weather category driving MAML icon selection, Canvas vector glyph
     * rendering, and RemoteViews text symbol decoration.
     */
    enum WeatherVisualCategory {
        NONE(0, "", 0xCCFFFFFF),
        CLEAR(1, "☀", 0xFFFBBF24),
        CLOUDY(2, "☁", 0xFFCBD5E1),
        RAIN(3, "☂", 0xFF60A5FA),
        SNOW(4, "❄", 0xFF67E8F9),
        HAZE(5, "≋", 0xFFFCD34D);

        final int wireCode;
        final String textSymbol;
        final int accentArgb;

        WeatherVisualCategory(int wireCode, String textSymbol, int accentArgb) {
            this.wireCode = wireCode;
            this.textSymbol = textSymbol;
            this.accentArgb = accentArgb;
        }

        boolean isPrecipitation() {
            return this == RAIN || this == SNOW;
        }

        String accentColorHex() {
            return String.format(Locale.US, "#%08X", accentArgb);
        }

        static WeatherVisualCategory fromWireCode(int code) {
            for (WeatherVisualCategory c : values()) {
                if (c.wireCode == code) return c;
            }
            return NONE;
        }
    }

    record EnvironmentOptions(
            RearEnvInfoMode mode,
            boolean showLunar) {

        EnvironmentOptions {
            mode = mode == null ? RearEnvInfoMode.DATE_WEATHER : mode;
        }
    }

    record WeatherSnapshot(
            String conditionLabel,
            int temperatureC,
            WeatherVisualCategory category,
            int miuiWeatherType,
            String cityName,
            String sourceTag,
            long fetchedAtEpochMs) {

        WeatherSnapshot {
            conditionLabel = conditionLabel == null ? "" : conditionLabel.trim();
            category = category == null ? WeatherVisualCategory.NONE : category;
            cityName = cityName == null ? "" : cityName.trim();
            sourceTag = sourceTag == null ? "" : sourceTag.trim();
        }

        boolean isValid() {
            return !conditionLabel.isEmpty()
                    && temperatureC >= -70
                    && temperatureC <= 65
                    && category != WeatherVisualCategory.NONE;
        }

        boolean isFreshAt(long nowEpochMs) {
            if (!isValid() || fetchedAtEpochMs <= 0L) return false;
            long age = nowEpochMs - fetchedAtEpochMs;
            return age >= -60_000L && age < WEATHER_CACHE_TTL_MS;
        }

        boolean isDisplayableAt(long nowEpochMs) {
            if (!isValid() || fetchedAtEpochMs <= 0L) return false;
            long age = nowEpochMs - fetchedAtEpochMs;
            return age >= -300_000L && age <= WEATHER_MAX_DISPLAY_AGE_MS;
        }

        String formatTemperatureShort() {
            return temperatureC + "°";
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("cond", conditionLabel)
                    .put("tempC", temperatureC)
                    .put("cat", category.wireCode)
                    .put("miuiType", miuiWeatherType)
                    .put("city", cityName)
                    .put("src", sourceTag)
                    .put("ts", fetchedAtEpochMs);
        }

        static WeatherSnapshot fromJsonString(String rawJson) {
            if (rawJson == null || rawJson.trim().isEmpty()) return null;
            try {
                JSONObject obj = new JSONObject(rawJson);
                String cond = obj.optString("cond", "").trim();
                if (cond.isEmpty() || !obj.has("tempC")) return null;
                int tempC = obj.getInt("tempC");
                WeatherVisualCategory cat = WeatherVisualCategory.fromWireCode(obj.optInt("cat", 0));
                int miuiType = obj.optInt("miuiType", -1);
                if (cat == WeatherVisualCategory.NONE) {
                    cat = classifyCategory(miuiType, cond);
                }
                WeatherSnapshot snap = new WeatherSnapshot(
                        cond,
                        tempC,
                        cat,
                        miuiType,
                        obj.optString("city", ""),
                        obj.optString("src", "cache"),
                        obj.optLong("ts", 0L));
                return snap.isValid() ? snap : null;
            } catch (JSONException ignored) {
                return null;
            }
        }
    }

    /**
     * Final resolved presentation payload consumed identically by MAML {@code stateProvider},
     * Shizuku {@code RearDirectOverlayView}, Native {@code RemoteViews}, and both phone previews.
     */
    record EnvironmentDisplaySpec(
            RearEnvInfoMode mode,
            boolean visible,
            String dateLine,
            String weatherLine,
            String remoteViewsWeatherLine,
            WeatherVisualCategory weatherCategory,
            int weatherTextColorArgb,
            String weatherAccentHex,
            String aodCompactPrefix,
            String advisoryTag) {

        static final EnvironmentDisplaySpec HIDDEN = new EnvironmentDisplaySpec(
                RearEnvInfoMode.OFF,
                false,
                "",
                "",
                "",
                WeatherVisualCategory.NONE,
                0xE6FFFFFF,
                "#CCFFFFFF",
                "",
                "");

        boolean hasWeatherLine() {
            return visible && weatherLine != null && !weatherLine.isEmpty();
        }

        String signature() {
            if (!visible) return "off";
            return mode.id + "|" + dateLine + "|" + weatherLine + "|" + weatherCategory.wireCode + "|" + advisoryTag;
        }
    }

    static EnvironmentOptions loadOptions(SharedPreferences prefs) {
        if (prefs == null) {
            return new EnvironmentOptions(RearEnvInfoMode.DATE_WEATHER, false);
        }
        RearEnvInfoMode mode = RearEnvInfoMode.fromId(
                prefs.getString(KEY_ENV_INFO_MODE, RearEnvInfoMode.DATE_WEATHER.id));
        boolean showLunar = prefs.getBoolean(KEY_SHOW_LUNAR, false);
        return new EnvironmentOptions(mode, showLunar);
    }

    static void saveEnvInfoMode(SharedPreferences prefs, RearEnvInfoMode mode) {
        if (prefs == null) return;
        RearEnvInfoMode safe = mode == null ? RearEnvInfoMode.DATE_WEATHER : mode;
        prefs.edit().putString(KEY_ENV_INFO_MODE, safe.id).apply();
    }

    static void saveShowLunar(SharedPreferences prefs, boolean showLunar) {
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_SHOW_LUNAR, showLunar).apply();
    }

    static WeatherSnapshot loadCachedWeather(SharedPreferences prefs) {
        if (prefs == null) return null;
        return WeatherSnapshot.fromJsonString(prefs.getString(KEY_CACHED_WEATHER_JSON, null));
    }

    static void saveCachedWeather(SharedPreferences prefs, WeatherSnapshot snapshot) {
        if (prefs == null || snapshot == null || !snapshot.isValid()) return;
        try {
            prefs.edit().putString(KEY_CACHED_WEATHER_JSON, snapshot.toJson().toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    static String formatChineseWeekdayShort(DayOfWeek dow) {
        if (dow == null) return "";
        return switch (dow) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    /**
     * Formats zero-based ICU Chinese lunar month ({@code 0..11}), leap-month flag, and lunar day
     * ({@code 1..30}) into canonical concise Chinese text (e.g., {@code 腊月廿四}, {@code 闰六月初一}).
     */
    static String formatLunarMonthDay(int zeroBasedMonth, boolean isLeapMonth, int dayOfMonth) {
        if (zeroBasedMonth < 0 || zeroBasedMonth >= LUNAR_MONTH_NAMES.length
                || dayOfMonth < 1 || dayOfMonth > LUNAR_DAY_NAMES.length) {
            return "";
        }
        String monthPart = (isLeapMonth ? "闰" : "") + LUNAR_MONTH_NAMES[zeroBasedMonth];
        return monthPart + LUNAR_DAY_NAMES[dayOfMonth - 1];
    }

    /**
     * Formats the primary date + weekday (+ optional lunar) line so it stays crisp and untruncated
     * inside the lower-left cockpit zone across 904x572 (17 Pro) and 976x596 (17/18 Pro Max).
     */
    static String formatDateWeekdayLine(LocalDate date, boolean showLunar, String lunarMonthDay) {
        if (date == null) return "";
        String mmDd = String.format(Locale.US, "%02d/%02d", date.getMonthValue(), date.getDayOfMonth());
        String weekday = formatChineseWeekdayShort(date.getDayOfWeek());
        String base = weekday.isEmpty() ? mmDd : (mmDd + " " + weekday);
        String cleanLunar = (showLunar && lunarMonthDay != null) ? lunarMonthDay.trim() : "";
        if (cleanLunar.isEmpty()) {
            return base;
        }
        return base + " · " + cleanLunar;
    }

    /**
     * Parses a raw row from Xiaomi's {@code content://weather/actualWeatherData/1} provider.
     */
    static WeatherSnapshot parseMiuiWeatherRow(
            String rawDescription,
            String rawTemperature,
            int rawWeatherType,
            String rawCityName,
            long nowEpochMs) {
        Integer tempC = parseTemperatureCelsius(rawTemperature);
        if (tempC == null || tempC < -70 || tempC > 65) {
            return null;
        }
        String normalizedDesc = sanitizeMiuiConditionLabel(rawDescription, rawWeatherType);
        if (normalizedDesc.isEmpty()) {
            return null;
        }
        WeatherVisualCategory category = classifyCategory(rawWeatherType, normalizedDesc);
        if (category == WeatherVisualCategory.NONE) {
            return null;
        }
        return new WeatherSnapshot(
                normalizedDesc,
                tempC,
                category,
                rawWeatherType,
                rawCityName == null ? "" : rawCityName.trim(),
                "miui",
                nowEpochMs);
    }

    /**
     * Parses Open-Meteo {@code /v1/forecast?current=temperature_2m,weather_code} JSON response.
     */
    static WeatherSnapshot parseOpenMeteoCurrentJson(String rawJson, long nowEpochMs) {
        if (rawJson == null || rawJson.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(rawJson);
            JSONObject current = root.optJSONObject("current");
            if (current == null) {
                current = root.optJSONObject("current_weather");
            }
            if (current == null) return null;

            double tempVal;
            if (current.has("temperature_2m")) {
                tempVal = current.getDouble("temperature_2m");
            } else if (current.has("temperature")) {
                tempVal = current.getDouble("temperature");
            } else {
                return null;
            }
            if (Double.isNaN(tempVal) || Double.isInfinite(tempVal)) return null;
            int tempC = (int) Math.round(tempVal);
            if (tempC < -70 || tempC > 65) return null;

            int wmoCode = current.has("weather_code")
                    ? current.optInt("weather_code", -1)
                    : current.optInt("weathercode", -1);
            int miuiType = mapWmoCodeToMiuiWeatherType(wmoCode);
            String label = labelForMiuiWeatherType(miuiType);
            if (label.isEmpty()) {
                label = "晴";
                miuiType = 0;
            }
            WeatherVisualCategory category = classifyCategory(miuiType, label);
            return new WeatherSnapshot(
                    label,
                    tempC,
                    category,
                    miuiType,
                    "",
                    "open_meteo",
                    nowEpochMs);
        } catch (JSONException ignored) {
            return null;
        }
    }

    /**
     * Maps standard WMO 4677 weather interpretation codes ({@code 0..99}) to Xiaomi MIUI/HyperOS
     * {@code weather_type} integers ({@code 0..25}).
     */
    static int mapWmoCodeToMiuiWeatherType(int wmoCode) {
        return switch (wmoCode) {
            case 0 -> 0;                    // 晴
            case 1, 2 -> 1;                 // 多云
            case 3 -> 2;                    // 阴
            case 45, 48 -> 3;               // 雾
            case 51, 53, 55, 61 -> 11;      // 小雨
            case 56, 57, 66, 67 -> 25;      // 冻雨
            case 63 -> 10;                  // 中雨
            case 65 -> 9;                   // 大雨
            case 71 -> 17;                  // 小雪
            case 73 -> 16;                  // 中雪
            case 75, 77 -> 15;              // 大雪
            case 80, 81 -> 8;               // 阵雨
            case 82 -> 6;                   // 暴雨
            case 85, 86 -> 14;              // 阵雪
            case 95 -> 7;                   // 雷阵雨
            case 96, 99 -> 22;              // 冰雹/雷暴冰雹
            default -> -1;
        };
    }

    static String labelForMiuiWeatherType(int miuiWeatherType) {
        return switch (miuiWeatherType) {
            case 0 -> "晴";
            case 1 -> "多云";
            case 2 -> "阴";
            case 3 -> "雾";
            case 4, 5, 6 -> "暴雨";
            case 7 -> "雷阵雨";
            case 8 -> "阵雨";
            case 9 -> "大雨";
            case 10 -> "中雨";
            case 11 -> "小雨";
            case 12 -> "雨夹雪";
            case 13 -> "暴雪";
            case 14 -> "阵雪";
            case 15 -> "大雪";
            case 16 -> "中雪";
            case 17 -> "小雪";
            case 18, 19 -> "沙尘暴";
            case 20, 21, 23 -> "浮尘";
            case 22 -> "冰雹";
            case 24 -> "霾";
            case 25 -> "冻雨";
            default -> "";
        };
    }

    static String sanitizeMiuiConditionLabel(String rawDescription, int miuiWeatherType) {
        String clean = rawDescription == null ? "" : rawDescription.trim();
        if (!clean.isEmpty() && !"null".equalsIgnoreCase(clean) && !"--".equals(clean)) {
            int slash = clean.indexOf('/');
            if (slash > 0) {
                clean = clean.substring(0, slash).trim();
            }
            if (clean.length() > 4) {
                if (clean.contains("雷阵雨")) return "雷阵雨";
                if (clean.contains("雨夹雪")) return "雨夹雪";
                if (clean.contains("暴雨")) return "暴雨";
                if (clean.contains("暴雪")) return "暴雪";
                if (clean.contains("沙尘")) return "沙尘";
                clean = clean.substring(0, 4);
            }
            return clean;
        }
        return labelForMiuiWeatherType(miuiWeatherType);
    }

    static WeatherVisualCategory classifyCategory(int miuiWeatherType, String conditionLabel) {
        switch (miuiWeatherType) {
            case 0 -> {
                return WeatherVisualCategory.CLEAR;
            }
            case 1, 2 -> {
                return WeatherVisualCategory.CLOUDY;
            }
            case 3, 18, 19, 20, 21, 23, 24 -> {
                return WeatherVisualCategory.HAZE;
            }
            case 4, 5, 6, 7, 8, 9, 10, 11, 22 -> {
                return WeatherVisualCategory.RAIN;
            }
            case 12, 13, 14, 15, 16, 17, 25 -> {
                return WeatherVisualCategory.SNOW;
            }
            default -> {
            }
        }
        String text = conditionLabel == null ? "" : conditionLabel.trim();
        if (text.isEmpty()) return WeatherVisualCategory.NONE;
        if (text.contains("雪") || text.contains("冻雨") || text.contains("霜") || text.contains("冰")) {
            return WeatherVisualCategory.SNOW;
        }
        if (text.contains("雨") || text.contains("雷") || text.contains("雹")) {
            return WeatherVisualCategory.RAIN;
        }
        if (text.contains("雾") || text.contains("霾") || text.contains("沙") || text.contains("尘")) {
            return WeatherVisualCategory.HAZE;
        }
        if (text.contains("云") || text.contains("阴")) {
            return WeatherVisualCategory.CLOUDY;
        }
        if (text.contains("晴")) {
            return WeatherVisualCategory.CLEAR;
        }
        return WeatherVisualCategory.CLOUDY;
    }

    static Integer parseTemperatureCelsius(String rawTemperature) {
        if (rawTemperature == null) return null;
        String clean = rawTemperature.trim()
                .replace('−', '-')
                .replace('－', '-');
        if (clean.isEmpty()) return null;
        Matcher m = FIRST_SIGNED_FLOAT_PATTERN.matcher(clean);
        if (!m.find()) return null;
        try {
            double val = Double.parseDouble(m.group(1));
            if (Double.isNaN(val) || Double.isInfinite(val)) return null;
            return (int) Math.round(val);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Inspects {@link PhoneCockpitCard.Model} tiles to detect whether any vehicle window or sunroof
     * is currently reported open/vented.
     */
    static boolean hasOpenWindowOrSunroof(PhoneCockpitCard.Model cockpitModel) {
        if (cockpitModel == null || cockpitModel.tiles() == null) return false;
        List<PhoneCockpitCard.TileModel> tiles = cockpitModel.tiles();
        for (PhoneCockpitCard.TileModel tile : tiles) {
            if (tile == null) continue;
            CarAction action = tile.slotAction() != null ? tile.slotAction() : tile.iconAction();
            boolean windowRelated = action == CarAction.WINDOW_VENT
                    || action == CarAction.WINDOW_OPEN
                    || action == CarAction.WINDOW_TOGGLE
                    || action == CarAction.SUNROOF;
            if (!windowRelated) continue;
            if (tile.active()) return true;
            String sub = tile.subtitle() == null ? "" : tile.subtitle().trim();
            if (sub.contains("已开") || sub.contains("微开") || sub.contains("未关") || sub.contains("开启")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves a concise 2-character vehicle-weather micro-advisory when weather conditions directly
     * impact parked vehicle state (precipitation + open windows, freezing conditions, or high heat).
     */
    static String resolveVehicleWeatherAdvisory(
            WeatherSnapshot weather,
            boolean windowOrSunroofOpen) {
        if (weather == null || !weather.isValid()) return "";
        if (windowOrSunroofOpen && weather.category().isPrecipitation()) {
            return "关窗";
        }
        if (weather.miuiWeatherType() == 25 || weather.temperatureC() <= SEVERE_FREEZE_MAX_TEMP_C) {
            return "防冻";
        }
        if (weather.temperatureC() <= FREEZE_ADVISORY_MAX_TEMP_C) {
            return "低温";
        }
        if (weather.temperatureC() >= HEAT_ADVISORY_MIN_TEMP_C) {
            return "高温";
        }
        return "";
    }

    /**
     * Compiles the unified {@link EnvironmentDisplaySpec} for all rear-screen carriers, AOD, and
     * phone preview surfaces.
     */
    static EnvironmentDisplaySpec resolveDisplaySpec(
            EnvironmentOptions options,
            LocalDate today,
            String lunarMonthDay,
            WeatherSnapshot weather,
            long nowEpochMs,
            PhoneCockpitCard.Model cockpitModel) {
        EnvironmentOptions safeOpts = options == null
                ? new EnvironmentOptions(RearEnvInfoMode.DATE_WEATHER, false)
                : options;
        if (!safeOpts.mode().isEnabled() || today == null) {
            return EnvironmentDisplaySpec.HIDDEN;
        }
        String dateLine = formatDateWeekdayLine(today, safeOpts.showLunar(), lunarMonthDay);
        if (dateLine.isEmpty()) {
            return EnvironmentDisplaySpec.HIDDEN;
        }

        String shortAodDate = formatDateWeekdayLine(today, false, "");
        if (!safeOpts.mode().includesWeather()
                || weather == null
                || !weather.isDisplayableAt(nowEpochMs)) {
            return new EnvironmentDisplaySpec(
                    safeOpts.mode(),
                    true,
                    dateLine,
                    "",
                    "",
                    WeatherVisualCategory.NONE,
                    0xE6FFFFFF,
                    "#CCFFFFFF",
                    shortAodDate,
                    "");
        }

        boolean windowsOpen = hasOpenWindowOrSunroof(cockpitModel);
        String advisory = resolveVehicleWeatherAdvisory(weather, windowsOpen);
        String baseWeather = weather.conditionLabel() + " " + weather.formatTemperatureShort();
        String fullWeatherLine = advisory.isEmpty() ? baseWeather : (baseWeather + " · " + advisory);
        String symbol = weather.category().textSymbol;
        String rvWeatherLine = symbol.isEmpty() ? fullWeatherLine : (symbol + " " + fullWeatherLine);

        int textColor = 0xF2FFFFFF;
        String accentHex = weather.category().accentColorHex();
        if ("关窗".equals(advisory) || "高温".equals(advisory)) {
            textColor = 0xFFFFD166;
            accentHex = "#FFFFD166";
        } else if ("防冻".equals(advisory) || "低温".equals(advisory)) {
            textColor = 0xFFA5F3FC;
            accentHex = "#FF67E8F9";
        }

        String aodPrefix = shortAodDate + " · " + baseWeather;
        return new EnvironmentDisplaySpec(
                safeOpts.mode(),
                true,
                dateLine,
                fullWeatherLine,
                rvWeatherLine,
                weather.category(),
                textColor,
                accentHex,
                aodPrefix,
                advisory);
    }

    /**
     * Composes the low-power AOD bottom subtitle line by combining the compact date/weather prefix
     * with the vehicle lock/telemetry status without exceeding 1 crisp line.
     */
    static String composeAodSubtitleWithEnvironment(
            EnvironmentDisplaySpec envSpec,
            String baseVehicleSubtitle) {
        String cleanVehicle = baseVehicleSubtitle == null ? "" : baseVehicleSubtitle.trim();
        if (envSpec == null || !envSpec.visible() || envSpec.aodCompactPrefix().isEmpty()) {
            return cleanVehicle;
        }
        if (cleanVehicle.isEmpty() || "车况就绪".equals(cleanVehicle)) {
            return envSpec.aodCompactPrefix();
        }
        int dotIdx = cleanVehicle.indexOf('·');
        String primaryState = dotIdx > 0 ? cleanVehicle.substring(0, dotIdx).trim() : cleanVehicle;
        if (primaryState.isEmpty()) {
            return envSpec.aodCompactPrefix();
        }
        return envSpec.aodCompactPrefix() + " · " + primaryState;
    }

    static boolean isSameSubstantiveWeather(WeatherSnapshot a, WeatherSnapshot b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.temperatureC() == b.temperatureC()
                && a.category() == b.category()
                && Objects.equals(a.conditionLabel(), b.conditionLabel());
    }
}
