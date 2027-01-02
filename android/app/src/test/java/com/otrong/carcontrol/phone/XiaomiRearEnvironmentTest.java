package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 JUnit unit &amp; static contract tests for Xiaomi 17 Pro / 18 Pro rear-screen
 * top segmented status/calendar/weather carousel, clock-capsule linkage, full-size vehicle showcase
 * restoration, multi-tier Xiaomi/Shizuku/MET-Norway/Open-Meteo weather acquisition, and single-line
 * MIUIX progressive weather health diagnostics.
 */
public final class XiaomiRearEnvironmentTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) return f;
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    private static String readUtf8(String relativeFromModule) throws Exception {
        File f = resolveProjectFile(relativeFromModule);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static SharedPreferences createInMemoryPrefs() {
        final Map<String, Object> store = new HashMap<String, Object>();
        final SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(
                SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("putBoolean".equals(name) || "putString".equals(name)
                                || "putInt".equals(name) || "putLong".equals(name) || "putFloat".equals(name)) {
                            store.put((String) args[0], args[1]);
                            return proxy;
                        }
                        if ("remove".equals(name)) {
                            store.remove((String) args[0]);
                            return proxy;
                        }
                        if ("clear".equals(name)) {
                            store.clear();
                            return proxy;
                        }
                        if ("commit".equals(name)) {
                            return Boolean.TRUE;
                        }
                        return null;
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("edit".equals(name)) return editor;
                        if ("contains".equals(name)) return store.containsKey((String) args[0]);
                        if ("getBoolean".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Boolean ? val : args[1];
                        }
                        if ("getInt".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Integer ? val : args[1];
                        }
                        if ("getLong".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof Long ? val : args[1];
                        }
                        if ("getString".equals(name)) {
                            Object val = store.get((String) args[0]);
                            return val instanceof String ? val : args[1];
                        }
                        if ("getAll".equals(name)) {
                            return Collections.unmodifiableMap(new HashMap<String, Object>(store));
                        }
                        return null;
                    }
                });
    }

    @Test
    public void persistsThreeTierEnvironmentModesLunarOptionAndWeatherCacheTtl() {
        SharedPreferences prefs = createInMemoryPrefs();
        XiaomiRearEnvironmentModel.EnvironmentOptions defaults =
                XiaomiRearEnvironmentModel.loadOptions(prefs);
        assertEquals(XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, defaults.mode());
        assertFalse(defaults.showLunar());
        assertTrue(defaults.mode().isEnabled());
        assertTrue(defaults.mode().includesWeather());

        XiaomiRearEnvironmentModel.saveEnvInfoMode(
                prefs, XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEEKDAY);
        XiaomiRearEnvironmentModel.saveShowLunar(prefs, true);
        XiaomiRearEnvironmentModel.EnvironmentOptions dateOnly =
                XiaomiRearEnvironmentModel.loadOptions(prefs);
        assertEquals(XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEEKDAY, dateOnly.mode());
        assertTrue(dateOnly.showLunar());
        assertTrue(dateOnly.mode().isEnabled());
        assertFalse(dateOnly.mode().includesWeather());

        XiaomiRearEnvironmentModel.saveEnvInfoMode(
                prefs, XiaomiRearEnvironmentModel.RearEnvInfoMode.OFF);
        XiaomiRearEnvironmentModel.EnvironmentOptions offOpts =
                XiaomiRearEnvironmentModel.loadOptions(prefs);
        assertEquals(XiaomiRearEnvironmentModel.RearEnvInfoMode.OFF, offOpts.mode());
        assertFalse(offOpts.mode().isEnabled());
        assertEquals(
                XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEEKDAY,
                offOpts.mode().next());

        long baseTs = 1_800_000_000_000L;
        XiaomiRearEnvironmentModel.WeatherSnapshot snap =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("多云", "18℃", 1, "北京", baseTs);
        assertNotNull(snap);
        XiaomiRearEnvironmentModel.saveCachedWeather(prefs, snap);

        XiaomiRearEnvironmentModel.WeatherSnapshot restored =
                XiaomiRearEnvironmentModel.loadCachedWeather(prefs);
        assertNotNull(restored);
        assertEquals("多云", restored.conditionLabel());
        assertEquals(18, restored.temperatureC());
        assertEquals("北京", restored.cityName());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.CLOUDY, restored.category());
        assertTrue(restored.isFreshAt(baseTs + 44L * 60_000L));
        assertFalse("45-minute TTL must expire at 45m", restored.isFreshAt(baseTs + 45L * 60_000L));
        assertTrue("Offline fallback must remain displayable within 6h", restored.isDisplayableAt(baseTs + 5L * 3_600_000L));
        assertFalse("Stale snapshot beyond 6h must stop displaying", restored.isDisplayableAt(baseTs + 7L * 3_600_000L));
    }

    @Test
    public void compactsSameDayTelemetryTimestampsAndBuildsTopSegmentedCarouselFrames() {
        LocalDate today = LocalDate.of(2027, 1, 2);
        assertEquals(
                "已上锁 · 13:43",
                XiaomiRearEnvironmentModel.compactSameDayTimestampForRear("已上锁 · 01/02 13:43", today));
        assertEquals(
                "已上锁 · 09:05",
                XiaomiRearEnvironmentModel.compactSameDayTimestampForRear("已上锁 · 2027-01-02 09:05", today));
        assertEquals(
                "已上锁 · 01/01 22:15",
                XiaomiRearEnvironmentModel.compactSameDayTimestampForRear("已上锁 · 01/01 22:15", today));

        assertEquals("已上锁", XiaomiRearEnvironmentModel.extractStateAnchorPrefix("已上锁 · 13:43"));
        assertEquals("已上锁", XiaomiRearEnvironmentModel.extractStateAnchorPrefix("电180km · 油620km · 已上锁"));
        assertEquals("", XiaomiRearEnvironmentModel.extractStateAnchorPrefix("车况就绪"));

        long now = 1_800_000_000_000L;
        XiaomiRearEnvironmentModel.WeatherSnapshot sunny =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "12℃", 0, "上海", now);
        PhoneCockpitCard.Model armedCockpit = new PhoneCockpitCard.Model(
                true, "G7Ultra", "已上锁", PhoneCockpitCard.StatusTone.NORMAL,
                "635", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(), "01/02 13:43",
                true, false, true, Collections.<PhoneCockpitCard.TileModel>emptyList());

        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec envSpec =
                XiaomiRearEnvironmentModel.resolveDisplaySpec(
                        new XiaomiRearEnvironmentModel.EnvironmentOptions(
                                XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, true),
                        today,
                        "冬月廿五",
                        sunny,
                        now,
                        armedCockpit);

        // Full-size car ratio is strictly preserved at 72% even when calendar + weather are active
        assertEquals(0.72f, XiaomiRearEnvironmentRenderer.recommendedMaxCarWidthRatio(envSpec), 0.0001f);
        assertEquals(0.72f, XiaomiRearEnvironmentRenderer.recommendedMaxCarWidthRatio(
                XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN), 0.0001f);
        assertEquals("12°", envSpec.compactTempText());
        assertEquals("01/02 周六 · 冬月廿五  ·  上海 晴 12°", envSpec.floatingDetailBannerLine());
        assertTrue(XiaomiRearEnvironmentRenderer.shouldShowInlineWeatherInClockPill(
                envSpec, 250f, "G7Ultra ⇄", "635 km · 91%", 1f));

        assertFalse(XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                armedCockpit, false, "", false, false));
        assertTrue("Second-tap confirm must lock carousel to confirmation prompt",
                XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                        armedCockpit, true, "", false, false));
        assertTrue("Active execution feedback must lock carousel",
                XiaomiRearEnvironmentModel.isCarouselLockedToStatus(
                        armedCockpit, false, "正在发送解锁指令…", false, false));

        List<XiaomiRearEnvironmentModel.CarouselFrame> frames =
                XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                        "已上锁 · 01/02 13:43", envSpec, today, false, 0xB8FFFFFF);
        assertEquals(3, frames.size());
        assertEquals("已上锁 · 13:43", frames.get(0).plainFullText());
        assertEquals("已上锁 · 01/02 周六 · 冬月廿五", frames.get(1).plainFullText());
        assertEquals("已上锁 · ☀ 晴 12°", frames.get(2).plainFullText());
        assertEquals("已上锁 · ", frames.get(2).prefixText());
        assertEquals("晴 12°", frames.get(2).bodyText());

        // 4-second periodic rotation + manual tap step offset
        assertEquals(
                XiaomiRearEnvironmentModel.CarouselFrameKind.VEHICLE_STATUS,
                XiaomiRearEnvironmentModel.selectCarouselFrame(frames, 0L, 0).kind());
        assertEquals(
                XiaomiRearEnvironmentModel.CarouselFrameKind.CALENDAR_DATE,
                XiaomiRearEnvironmentModel.selectCarouselFrame(frames, 4_000L, 0).kind());
        assertEquals(
                XiaomiRearEnvironmentModel.CarouselFrameKind.LIVE_WEATHER,
                XiaomiRearEnvironmentModel.selectCarouselFrame(frames, 8_000L, 0).kind());
        assertEquals(
                XiaomiRearEnvironmentModel.CarouselFrameKind.CALENDAR_DATE,
                XiaomiRearEnvironmentModel.selectCarouselFrame(frames, 500L, 1).kind());

        // Locked state collapses to single verbatim frame
        List<XiaomiRearEnvironmentModel.CarouselFrame> lockedFrames =
                XiaomiRearEnvironmentModel.buildTopCarouselFrames(
                        "再点一次确认「解锁」", envSpec, today, true, 0xFFFFD166);
        assertEquals(1, lockedFrames.size());
        assertEquals("再点一次确认「解锁」", lockedFrames.get(0).plainFullText());
    }

    @Test
    public void formatsGregorianDateChineseWeekdayAndLunarCalendarEdgeCases() {
        LocalDate sat = LocalDate.of(2027, 1, 2);
        assertEquals("01/02 周六", XiaomiRearEnvironmentModel.formatDateWeekdayLine(sat, false, "腊月廿五"));
        assertEquals("01/02 周六 · 腊月廿五", XiaomiRearEnvironmentModel.formatDateWeekdayLine(sat, true, "腊月廿五"));
        assertEquals("01/02 周六", XiaomiRearEnvironmentModel.formatDateWeekdayLine(sat, true, ""));

        LocalDate sun = LocalDate.of(2027, 1, 3);
        assertEquals("01/03 周日", XiaomiRearEnvironmentModel.formatDateWeekdayLine(sun, false, ""));

        assertEquals("正月初一", XiaomiRearEnvironmentModel.formatLunarMonthDay(0, false, 1));
        assertEquals("冬月十五", XiaomiRearEnvironmentModel.formatLunarMonthDay(10, false, 15));
        assertEquals("腊月廿四", XiaomiRearEnvironmentModel.formatLunarMonthDay(11, false, 24));
        assertEquals("腊月三十", XiaomiRearEnvironmentModel.formatLunarMonthDay(11, false, 30));
        assertEquals("闰六月初十", XiaomiRearEnvironmentModel.formatLunarMonthDay(5, true, 10));
        assertEquals("", XiaomiRearEnvironmentModel.formatLunarMonthDay(-1, false, 1));
        assertEquals("", XiaomiRearEnvironmentModel.formatLunarMonthDay(12, false, 1));
        assertEquals("", XiaomiRearEnvironmentModel.formatLunarMonthDay(0, false, 0));
        assertEquals("", XiaomiRearEnvironmentModel.formatLunarMonthDay(0, false, 31));
    }

    @Test
    public void parsesMiuiCursorShizukuContentQueryMetNoAndOpenMeteoPayloadsAndHealthDiagnoses() {
        long now = 1_800_000_000_000L;

        XiaomiRearEnvironmentModel.WeatherSnapshot clearSnap =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "22℃", 0, "杭州", now);
        assertNotNull(clearSnap);
        assertEquals("晴", clearSnap.conditionLabel());
        assertEquals(22, clearSnap.temperatureC());
        assertEquals("22°", clearSnap.formatTemperatureShort());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.CLEAR, clearSnap.category());

        XiaomiRearEnvironmentModel.WeatherSnapshot freezingSnap =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("", "−5.4°C", 17, "哈尔滨", now);
        assertNotNull(freezingSnap);
        assertEquals("小雪", freezingSnap.conditionLabel());
        assertEquals(-5, freezingSnap.temperatureC());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.SNOW, freezingSnap.category());

        // Shizuku `content query --uri content://weather/weather` stdout parsing
        String shizukuOut = "Row: 0 _id=1, city_name=NULL, description=--, temperature=NULL, weather_type=-1\n"
                + "Row: 1 _id=2, city_name=深圳, description=多云/晴, temperature=21℃, weather_type=1\n";
        XiaomiRearEnvironmentModel.WeatherSnapshot shizukuSnap =
                XiaomiRearEnvironmentModel.parseShizukuContentQueryOutput(shizukuOut, now);
        assertNotNull(shizukuSnap);
        assertEquals("多云", shizukuSnap.conditionLabel());
        assertEquals(21, shizukuSnap.temperatureC());
        assertEquals("深圳", shizukuSnap.cityName());
        assertEquals("小米天气", shizukuSnap.humanSourceLabel());

        // MET Norway Locationforecast 2.0 compact JSON parsing
        String metNoJson = "{\"properties\":{\"timeseries\":[{\"data\":{"
                + "\"instant\":{\"details\":{\"air_temperature\":14.6}},"
                + "\"next_1_hours\":{\"summary\":{\"symbol_code\":\"lightrain_day\"}}"
                + "}}]}}";
        XiaomiRearEnvironmentModel.WeatherSnapshot metNoRain =
                XiaomiRearEnvironmentModel.parseMetNoCompactJson(metNoJson, now);
        assertNotNull(metNoRain);
        assertEquals("小雨", metNoRain.conditionLabel());
        assertEquals(15, metNoRain.temperatureC());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.RAIN, metNoRain.category());

        String openMeteoFreezingRainJson = "{\"current\":{\"temperature_2m\":-1.2,\"weather_code\":66}}";
        XiaomiRearEnvironmentModel.WeatherSnapshot meteoFreezeRain =
                XiaomiRearEnvironmentModel.parseOpenMeteoCurrentJson(openMeteoFreezingRainJson, now);
        assertNotNull(meteoFreezeRain);
        assertEquals("冻雨", meteoFreezeRain.conditionLabel());
        assertEquals(25, meteoFreezeRain.miuiWeatherType());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.SNOW, meteoFreezeRain.category());

        // MIUIX progressive single-line weather health diagnoses
        assertFalse(XiaomiRearEnvironmentModel.diagnoseWeatherSync(
                XiaomiRearEnvironmentModel.RearEnvInfoMode.OFF, null, now, false, false).isVisible());
        assertFalse(XiaomiRearEnvironmentModel.diagnoseWeatherSync(
                XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEEKDAY, null, now, false, false).isVisible());

        XiaomiRearEnvironmentModel.WeatherHealthDiagnosis readyDiag =
                XiaomiRearEnvironmentModel.diagnoseWeatherSync(
                        XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, shizukuSnap, now, false, true);
        assertEquals(XiaomiRearEnvironmentModel.WeatherHealthState.READY, readyDiag.state());
        assertTrue(readyDiag.summaryText().contains("小米天气") && readyDiag.summaryText().contains("深圳"));
        assertEquals("刷新", readyDiag.actionLabel());

        XiaomiRearEnvironmentModel.WeatherHealthDiagnosis needPermDiag =
                XiaomiRearEnvironmentModel.diagnoseWeatherSync(
                        XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, null, now, false, false);
        assertEquals(XiaomiRearEnvironmentModel.WeatherHealthState.NEEDS_LOCATION_PERMISSION, needPermDiag.state());
        assertEquals("去授权", needPermDiag.actionLabel());

        XiaomiRearEnvironmentModel.WeatherHealthDiagnosis waitSyncDiag =
                XiaomiRearEnvironmentModel.diagnoseWeatherSync(
                        XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, null, now, true, false);
        assertEquals(XiaomiRearEnvironmentModel.WeatherHealthState.WAITING_SYNC, waitSyncDiag.state());
        assertEquals("重试", waitSyncDiag.actionLabel());
    }

    @Test
    public void resolvesVehicleWeatherAdvisoriesAndAodLowPowerSummary() {
        long now = 1_800_000_000_000L;
        LocalDate date = LocalDate.of(2027, 1, 2);
        XiaomiRearEnvironmentModel.EnvironmentOptions fullOpts =
                new XiaomiRearEnvironmentModel.EnvironmentOptions(
                        XiaomiRearEnvironmentModel.RearEnvInfoMode.DATE_WEATHER, true);

        PhoneCockpitCard.TileModel ventedWindowTile = new PhoneCockpitCard.TileModel(
                CarAction.WINDOW_VENT, CarAction.WINDOW_VENT, "车窗微开", "微开", true, true, false, "");
        PhoneCockpitCard.TileModel closedWindowTile = new PhoneCockpitCard.TileModel(
                CarAction.WINDOW_VENT, CarAction.WINDOW_VENT, "车窗微开", "已关", true, false, false, "");

        PhoneCockpitCard.Model openWindowCockpit = new PhoneCockpitCard.Model(
                true, "G7Ultra", "已上锁", PhoneCockpitCard.StatusTone.NORMAL,
                "514", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(), "16:20",
                true, false, true, Collections.singletonList(ventedWindowTile));

        PhoneCockpitCard.Model closedWindowCockpit = new PhoneCockpitCard.Model(
                true, "G7Ultra", "已上锁", PhoneCockpitCard.StatusTone.NORMAL,
                "514", "km", "续航", true, WearDialConfig.CarMode.AUTO, 1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(), "16:20",
                true, false, true, Collections.singletonList(closedWindowTile));

        XiaomiRearEnvironmentModel.WeatherSnapshot rainSnap =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("小雨", "11℃", 11, "上海", now);

        // 1. Rain + open window triggers amber "关窗" micro-advisory
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec rainOpenSpec =
                XiaomiRearEnvironmentModel.resolveDisplaySpec(
                        fullOpts, date, "腊月廿五", rainSnap, now, openWindowCockpit);
        assertTrue(rainOpenSpec.visible());
        assertEquals("01/02 周六 · 腊月廿五", rainOpenSpec.dateLine());
        assertEquals("小雨 11° · 关窗", rainOpenSpec.weatherLine());
        assertEquals("☂ 小雨 11° · 关窗", rainOpenSpec.remoteViewsWeatherLine());
        assertEquals("关窗", rainOpenSpec.advisoryTag());
        assertEquals(0xFFFFD166, rainOpenSpec.weatherTextColorArgb());

        // 2. Rain + closed window keeps clean weather line with zero false alarm
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec rainClosedSpec =
                XiaomiRearEnvironmentModel.resolveDisplaySpec(
                        fullOpts, date, "腊月廿五", rainSnap, now, closedWindowCockpit);
        assertEquals("小雨 11°", rainClosedSpec.weatherLine());
        assertEquals("", rainClosedSpec.advisoryTag());

        // 3. Severe freeze (<= -3℃) & heat (>= 35℃) advisories
        XiaomiRearEnvironmentModel.WeatherSnapshot severeCold =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "-6℃", 0, "长春", now);
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec coldSpec =
                XiaomiRearEnvironmentModel.resolveDisplaySpec(
                        fullOpts, date, "", severeCold, now, closedWindowCockpit);
        assertEquals("晴 -6° · 防冻", coldSpec.weatherLine());
        assertEquals("防冻", coldSpec.advisoryTag());

        XiaomiRearEnvironmentModel.WeatherSnapshot highHeat =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "36℃", 0, "吐鲁番", now);
        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec heatSpec =
                XiaomiRearEnvironmentModel.resolveDisplaySpec(
                        fullOpts, date, "", highHeat, now, closedWindowCockpit);
        assertEquals("晴 36° · 高温", heatSpec.weatherLine());
        assertEquals("高温", heatSpec.advisoryTag());

        // 4. AOD compact low-power composition
        assertEquals(
                "01/02 周六 · 小雨 11° · 已上锁",
                XiaomiRearEnvironmentModel.composeAodSubtitleWithEnvironment(
                        rainClosedSpec, "已上锁 · 01/02 16:20"));
        assertEquals(
                "已上锁 · 01/02 16:20",
                XiaomiRearEnvironmentModel.composeAodSubtitleWithEnvironment(
                        XiaomiRearEnvironmentModel.EnvironmentDisplaySpec.HIDDEN, "已上锁 · 01/02 16:20"));
    }

    @Test
    public void verifiesFullCarStageZeroPopupPrivacyGuardsMamlBundleAndMiuixBannerContracts() throws Exception {
        // 1. AndroidManifest must declare Xiaomi weather provider permissions & visibility, zero background location
        String manifestXml = readUtf8("src/main/AndroidManifest.xml");
        assertTrue(manifestXml.contains("<package android:name=\"com.miui.weather2\" />"));
        assertTrue(manifestXml.contains("android.name=\"miui.permission.USE_WEATHER_PROVIDER\"")
                || manifestXml.contains("android:name=\"miui.permission.USE_WEATHER_PROVIDER\""));
        assertTrue(manifestXml.contains("android:name=\"com.miui.weather2.permission.READ_WEATHER\""));
        assertFalse("Must NEVER add ACCESS_BACKGROUND_LOCATION",
                manifestXml.contains("ACCESS_BACKGROUND_LOCATION"));

        // 2. Weather repository must remain strictly passive-only, support dual MIUI URIs + Shizuku + Fused + MET Norway
        String repoSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearWeatherRepository.java");
        assertFalse("Weather repository must NEVER trigger runtime permission dialogs",
                repoSrc.contains("requestPermissions("));
        assertFalse("Weather repository must NEVER spin up active GPS hardware listeners",
                repoSrc.contains("requestLocationUpdates(") || repoSrc.contains("getCurrentLocation("));
        assertTrue("Weather repository must include Android 12+ fused passive cache and 2-decimal rounding",
                repoSrc.contains("\"fused\"")
                        && repoSrc.contains("getLastKnownLocation(")
                        && repoSrc.contains("* 100.0) / 100.0"));
        assertTrue("Weather repository must support Shizuku content query bridge and MET Norway fallback",
                repoSrc.contains("parseShizukuContentQueryOutput(")
                        && repoSrc.contains("fetchMetNoSnapshot("));

        // 3. Bundled MAML .so assets stay <= 64 KB, restore full 0.74 car stage without lower-left box, and obey MAML grammar
        List<String> soNames = Arrays.asList(
                XiaomiRearAppCardInstaller.LIB_MAML_PACKAGE,
                XiaomiRearAppCardInstaller.LIB_CARD_ICON,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_LIGHT,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_DARK);
        long totalBytes = 0L;
        for (String name : soNames) {
            File f = resolveProjectFile("src/main/jniLibs/arm64-v8a/" + name);
            assertTrue(f.isFile());
            totalBytes += f.length();
        }
        assertTrue("Total bundled rear-screen .so size (" + totalBytes + " B) must remain <= 64 KB",
                totalBytes <= 64 * 1024L);

        ZipFile zf = new ZipFile(resolveProjectFile("src/main/jniLibs/arm64-v8a/libpocketrear.so"));
        try {
            for (String iconAsset : Arrays.asList(
                    "assets/ic_weather_clear.png",
                    "assets/ic_weather_cloudy.png",
                    "assets/ic_weather_rain.png",
                    "assets/ic_weather_snow.png",
                    "assets/ic_weather_haze.png")) {
                assertNotNull("libpocketrear.so must bundle " + iconAsset, zf.getEntry(iconAsset));
            }
            ZipEntry manifestEntry = zf.getEntry("manifest.xml");
            assertNotNull(manifestEntry);
            byte[] bytes = readAll(zf.getInputStream(manifestEntry));
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(new ByteArrayInputStream(bytes));
            assertNoForbiddenMamlTokens(doc.getDocumentElement());
            String mamlXml = new String(bytes, StandardCharsets.UTF_8);
            assertTrue(mamlXml.contains("content://weather/weather"));
            assertTrue(mamlXml.contains("content://weather/actualWeatherData/1"));
            assertTrue(mamlXml.contains("env_mode,env_date,env_weather,env_weather_cat,env_weather_color"));
            assertTrue(mamlXml.contains("aod_subtitle"));
            assertTrue("MAML must restore full 74% car stage and top carousel",
                    mamlXml.contains("#panelW * 0.74") && mamlXml.contains("carouselSlot"));
            assertFalse("MAML must NOT retain lower-left crushing envPill box",
                    mamlXml.contains("envPillW") || mamlXml.contains("0.58"));
        } finally {
            zf.close();
        }

        // 4. Native RemoteViews XML & MIUIX Progressive Disclosure static guards
        String cardXml = readUtf8("src/main/res/layout/xiaomi_rear_card.xml");
        assertFalse("Native RemoteViews XML must NOT contain lower-left crushing xiaomi_rear_env_box",
                cardXml.contains("xiaomi_rear_env_box"));
        assertTrue(cardXml.contains("@+id/xiaomi_rear_car_image"));

        String stageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        assertTrue("Settings page must use single-line PhoneUiKit.healthStatusBanner with View.GONE collapse",
                stageSrc.contains("envWeatherHealthBanner = ui.healthStatusBanner(")
                        && stageSrc.contains("envWeatherHealthBanner.root.setVisibility(View.GONE)"));
        assertFalse("Obsolete '左下角' label must be removed", stageSrc.contains("左下角"));

        // 5. Pure Java 8 test self-guard & zero forbidden strings
        String testSelfSrc = readUtf8("src/test/java/com/otrong/carcontrol/phone/XiaomiRearEnvironmentTest.java");
        String forbiddenJava9Regex = "Files\\.read" + "String\\(|Path\\." + "of\\(|List\\." + "of\\(|Map\\."
                + "of\\(|Set\\." + "of\\(|\\.is" + "Blank\\(|\\bv" + "ar\\s+";
        assertFalse("Test must stay 100% pure Java 8 compatible",
                Pattern.compile(forbiddenJava9Regex).matcher(testSelfSrc).find());

        List<String> newSources = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearEnvironmentModel.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearWeatherRepository.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearEnvironmentRenderer.java");
        List<String> forbidden = Arrays.asList(
                "免 Root", "免root", "零 Root", "零root", "免 Shizuku", "零 Shizuku", "com.like.linx");
        for (String rel : newSources) {
            String src = readUtf8(rel);
            for (String bad : forbidden) {
                assertFalse(rel + " must not contain forbidden string: " + bad, src.contains(bad));
            }
        }
    }

    private static void assertNoForbiddenMamlTokens(Node node) {
        if (node == null) return;
        NamedNodeMap attrs = node.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String val = attr.getNodeValue();
                if (val == null) continue;
                assertFalse(val.contains(">") || val.contains("<"));
                assertFalse(val.contains("&&"));
                assertFalse(val.contains("isnull(@"));
            }
        }
        NodeList children = node.getChildNodes();
        if (children != null) {
            for (int i = 0; i < children.getLength(); i++) {
                assertNoForbiddenMamlTokens(children.item(i));
            }
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
