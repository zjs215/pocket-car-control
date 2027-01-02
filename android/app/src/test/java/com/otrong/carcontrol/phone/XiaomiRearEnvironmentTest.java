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
 * calendar (date, weekday, lunar) and zero-permission-popup live weather integration.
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
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.CLOUDY, restored.category());
        assertTrue(restored.isFreshAt(baseTs + 44L * 60_000L));
        assertFalse("45-minute TTL must expire at 45m", restored.isFreshAt(baseTs + 45L * 60_000L));
        assertTrue("Offline fallback must remain displayable within 6h", restored.isDisplayableAt(baseTs + 5L * 3_600_000L));
        assertFalse("Stale snapshot beyond 6h must stop displaying", restored.isDisplayableAt(baseTs + 7L * 3_600_000L));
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
    public void sanitizesMiuiWeatherCursorRowsAndMapsOpenMeteoWmoCodes() {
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

        XiaomiRearEnvironmentModel.WeatherSnapshot hazeSnap =
                XiaomiRearEnvironmentModel.parseMiuiWeatherRow("轻度霾/多云", "11°", 24, "西安", now);
        assertNotNull(hazeSnap);
        assertEquals("轻度霾", hazeSnap.conditionLabel());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.HAZE, hazeSnap.category());

        assertNull(XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "--", 0, "", now));
        assertNull(XiaomiRearEnvironmentModel.parseMiuiWeatherRow("晴", "99℃", 0, "", now));

        String openMeteoRainJson = "{\"current\":{\"time\":\"2027-01-02T16:00\",\"temperature_2m\":12.6,\"weather_code\":61}}";
        XiaomiRearEnvironmentModel.WeatherSnapshot meteoRain =
                XiaomiRearEnvironmentModel.parseOpenMeteoCurrentJson(openMeteoRainJson, now);
        assertNotNull(meteoRain);
        assertEquals("小雨", meteoRain.conditionLabel());
        assertEquals(13, meteoRain.temperatureC());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.RAIN, meteoRain.category());

        String openMeteoStormJson = "{\"current\":{\"temperature_2m\":26.2,\"weather_code\":95}}";
        XiaomiRearEnvironmentModel.WeatherSnapshot meteoStorm =
                XiaomiRearEnvironmentModel.parseOpenMeteoCurrentJson(openMeteoStormJson, now);
        assertNotNull(meteoStorm);
        assertEquals("雷阵雨", meteoStorm.conditionLabel());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.RAIN, meteoStorm.category());

        String openMeteoFreezingRainJson = "{\"current\":{\"temperature_2m\":-1.2,\"weather_code\":66}}";
        XiaomiRearEnvironmentModel.WeatherSnapshot meteoFreezeRain =
                XiaomiRearEnvironmentModel.parseOpenMeteoCurrentJson(openMeteoFreezingRainJson, now);
        assertNotNull(meteoFreezeRain);
        assertEquals("冻雨", meteoFreezeRain.conditionLabel());
        assertEquals(25, meteoFreezeRain.miuiWeatherType());
        assertEquals(XiaomiRearEnvironmentModel.WeatherVisualCategory.SNOW, meteoFreezeRain.category());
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
    public void verifiesZeroPopupPrivacyGuardsManifestQueriesMamlBundleAndXmlContracts() throws Exception {
        // 1. AndroidManifest must declare com.miui.weather2 inside <queries> and zero background location permission
        String manifestXml = readUtf8("src/main/AndroidManifest.xml");
        assertTrue("AndroidManifest <queries> must declare com.miui.weather2 for targetSdk 35 visibility",
                manifestXml.contains("<package android:name=\"com.miui.weather2\" />"));
        assertFalse("Must NEVER add ACCESS_BACKGROUND_LOCATION",
                manifestXml.contains("ACCESS_BACKGROUND_LOCATION"));

        // 2. Weather repository must be strictly zero-permission-popup and passive-only
        String repoSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearWeatherRepository.java");
        assertFalse("Weather repository must NEVER trigger runtime permission dialogs",
                repoSrc.contains("requestPermissions("));
        assertFalse("Weather repository must NEVER spin up active GPS hardware listeners",
                repoSrc.contains("requestLocationUpdates(") || repoSrc.contains("getCurrentLocation("));
        assertTrue("Weather repository must round passive coordinates to 2 decimal places",
                repoSrc.contains("getLastKnownLocation(") && repoSrc.contains("* 100.0) / 100.0"));

        // 3. Bundled MAML .so assets stay <= 64 KB, include weather icons & miuiWeatherProvider, and obey MAML grammar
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
            assertTrue(mamlXml.contains("content://weather/actualWeatherData/1"));
            assertTrue(mamlXml.contains("env_mode,env_date,env_weather,env_weather_cat,env_weather_color"));
            assertTrue(mamlXml.contains("aod_subtitle"));
        } finally {
            zf.close();
        }

        // 4. Native RemoteViews XML contract & zero forbidden marketing strings
        String cardXml = readUtf8("src/main/res/layout/xiaomi_rear_card.xml");
        assertTrue(cardXml.contains("@+id/xiaomi_rear_env_box"));
        assertTrue(cardXml.contains("@+id/xiaomi_rear_env_date"));
        assertTrue(cardXml.contains("@+id/xiaomi_rear_env_weather"));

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
