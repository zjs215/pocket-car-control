package com.otrong.carcontrol.watch;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit tests (no Robolectric, no Java 9+ APIs) verifying Wear OS App Shortcuts
 * action parsing, single-use relay tokens, cross-brand slot convergence, and high-sensitivity
 * secondary confirmation safety routing.
 */
public final class WatchShortcutsTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Before
    public void resetRelayTokens() {
        WatchShortcuts.clearIssuedTokensForTest();
    }

    @Test
    public void parsesStaticLowSensitivityShortcutsAndRejectsMalformedOrUnknownActions() {
        WatchShortcuts.ParsedRequest open = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_OPEN_CONTROLS, null);
        assertNotNull(open);
        assertEquals(WatchShortcuts.Kind.OPEN_CONTROLS, open.kind());
        assertEquals("", open.targetAction());
        assertFalse(open.lockOnly());

        WatchShortcuts.ParsedRequest lock = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_LOCK, null);
        assertNotNull(lock);
        assertEquals(WatchShortcuts.Kind.CONTROL, lock.kind());
        assertEquals("lock", lock.targetAction());
        assertTrue(lock.lockOnly());

        WatchShortcuts.ParsedRequest find = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_FIND, null);
        assertNotNull(find);
        assertEquals(WatchShortcuts.Kind.CONTROL, find.kind());
        assertEquals("find", find.targetAction());
        assertFalse(find.lockOnly());

        WatchShortcuts.ParsedRequest climate = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_CLIMATE, null);
        assertNotNull(climate);
        assertEquals(WatchShortcuts.Kind.CONTROL, climate.kind());
        assertEquals("climate", climate.targetAction());
        assertFalse(climate.lockOnly());

        // Explicit generic CONTROL intent accepts known watch actions (including high-sensitivity ones for safety routing)
        WatchShortcuts.ParsedRequest explicitUnlock = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_CONTROL, " unlock ");
        assertNotNull(explicitUnlock);
        assertEquals(WatchShortcuts.Kind.CONTROL, explicitUnlock.kind());
        assertEquals("unlock", explicitUnlock.targetAction());
        assertFalse(explicitUnlock.lockOnly());

        WatchShortcuts.ParsedRequest explicitOpenPanel = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_CONTROL, "open_controls");
        assertNotNull(explicitOpenPanel);
        assertEquals(WatchShortcuts.Kind.OPEN_CONTROLS, explicitOpenPanel.kind());

        // Rejects null, blank, unknown intent actions, missing extra, or arbitrary command strings
        assertNull(WatchShortcuts.parseExternalIntent(null, null));
        assertNull(WatchShortcuts.parseExternalIntent("", null));
        assertNull(WatchShortcuts.parseExternalIntent("android.intent.action.MAIN", null));
        assertNull(WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, null));
        assertNull(WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "   "));
        assertNull(WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "bypass_confirm"));
        assertNull(WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "../unlock"));
    }

    @Test
    public void enforcesSingleUseAndTtlOnInternalRelayTokens() {
        String token = WatchShortcuts.issueRelayToken(1_000L);
        assertNotNull(token);

        // Forged or missing token is rejected without burning the legitimate token
        assertNull(WatchShortcuts.consumeRelayIntent(
                WatchShortcuts.RELAY_KIND_CONTROL, "find", false, "forged_token", 1_200L));
        assertNull(WatchShortcuts.consumeRelayIntent(
                WatchShortcuts.RELAY_KIND_CONTROL, "find", false, "", 1_200L));

        // First consumption within TTL succeeds
        WatchShortcuts.ParsedRequest consumed = WatchShortcuts.consumeRelayIntent(
                WatchShortcuts.RELAY_KIND_CONTROL, "lock", true, token, 2_500L);
        assertNotNull(consumed);
        assertEquals(WatchShortcuts.Kind.CONTROL, consumed.kind());
        assertEquals("lock", consumed.targetAction());
        assertTrue(consumed.lockOnly());

        // Replay of already-consumed token is strictly rejected
        assertNull(WatchShortcuts.consumeRelayIntent(
                WatchShortcuts.RELAY_KIND_CONTROL, "lock", true, token, 2_501L));

        // Expired token past TTL is strictly rejected
        String expiringToken = WatchShortcuts.issueRelayToken(10_000L);
        assertNull(WatchShortcuts.consumeRelayIntent(
                WatchShortcuts.RELAY_KIND_OPEN_CONTROLS, "", false,
                expiringToken, 10_000L + WatchShortcuts.RELAY_TOKEN_TTL_MS + 1L));
    }

    @Test
    public void resolvesZeekrAndMultiBrandCapabilitiesAndBlocksLockShortcutFromUnlocking() throws Exception {
        List<String> zeekrMapped = Arrays.asList("lock", "climate", "find", "trunk");

        // 1. Zeekr unlocked (lock button direction == "lock"): lock/find/climate all dispatch as LOW_SENSITIVITY
        Map<String, String> unlockedDirs = new LinkedHashMap<String, String>();
        unlockedDirs.put("lock", "lock");
        unlockedDirs.put("climate", "open");
        unlockedDirs.put("trunk", "open");

        WatchShortcuts.ParsedRequest lockShortcut = WatchShortcuts.parseExternalIntent(
                WatchShortcuts.ACTION_LOCK, null);
        WatchShortcuts.Resolution lockWhenUnlocked = WatchShortcuts.resolveControlTarget(
                lockShortcut, "ZEEKR", zeekrMapped, unlockedDirs,
                Collections.<String>emptySet(), null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.DISPATCH, lockWhenUnlocked.outcome());
        assertEquals("lock", lockWhenUnlocked.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, lockWhenUnlocked.safetyTier());

        WatchShortcuts.Resolution findRes = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_FIND, null),
                "ZEEKR", zeekrMapped, unlockedDirs, Collections.<String>emptySet(), null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.DISPATCH, findRes.outcome());
        assertEquals("find", findRes.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, findRes.safetyTier());

        WatchShortcuts.Resolution climateRes = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CLIMATE, null),
                "ZEEKR", zeekrMapped, unlockedDirs, Collections.<String>emptySet(), null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.DISPATCH, climateRes.outcome());
        assertEquals("climate", climateRes.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, climateRes.safetyTier());

        // 2. Zeekr ALREADY LOCKED (lock button direction == "unlock"):
        // "上锁" shortcut MUST NOT flip into "解锁"; returns ALREADY_SATISFIED ("车辆已上锁")
        Map<String, String> lockedDirs = new LinkedHashMap<String, String>();
        lockedDirs.put("lock", "unlock");
        lockedDirs.put("climate", "close");

        WatchShortcuts.Resolution lockWhenAlreadyLocked = WatchShortcuts.resolveControlTarget(
                lockShortcut, "ZEEKR", zeekrMapped, lockedDirs,
                Collections.<String>emptySet(), null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.ALREADY_SATISFIED, lockWhenAlreadyLocked.outcome());
        assertEquals("车辆已上锁", lockWhenAlreadyLocked.notice());

        // Explicit unlock request on locked Zeekr maps to "lock" slot (unlock direction) with HIGH_SENSITIVITY
        WatchShortcuts.Resolution explicitUnlockOnZeekr = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "unlock"),
                "ZEEKR", zeekrMapped, lockedDirs, Collections.<String>emptySet(), null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.DISPATCH, explicitUnlockOnZeekr.outcome());
        assertEquals("lock", explicitUnlockOnZeekr.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.HIGH_SENSITIVITY, explicitUnlockOnZeekr.safetyTier());

        // 3. Brand with dedicated dual lock/unlock buttons + stateless climate_toggle
        List<String> dualLockMapped = Arrays.asList("lock", "unlock", "climate_toggle", "find");
        Set<String> tapActions = new LinkedHashSet<String>(dualLockMapped);
        WatchShortcuts.Resolution dedicatedClimate = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CLIMATE, null),
                "XPENG", dualLockMapped, Collections.<String, String>emptyMap(), tapActions, null, null);
        assertEquals("climate_toggle", dedicatedClimate.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, dedicatedClimate.safetyTier());

        WatchShortcuts.Resolution dedicatedLock = WatchShortcuts.resolveControlTarget(
                lockShortcut, "XPENG", dualLockMapped, Collections.<String, String>emptyMap(), tapActions, null, null);
        assertEquals(WatchShortcuts.ResolutionOutcome.DISPATCH, dedicatedLock.outcome());
        assertEquals("lock", dedicatedLock.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, dedicatedLock.safetyTier());

        WatchShortcuts.Resolution dedicatedUnlock = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "unlock"),
                "XPENG", dualLockMapped, Collections.<String, String>emptyMap(), tapActions, null, null);
        assertEquals("unlock", dedicatedUnlock.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.HIGH_SENSITIVITY, dedicatedUnlock.safetyTier());

        // 4. Find companion slot on li_left vs sliding door on li_left
        JSONObject findCompanionLabels = new JSONObject().put("li_left", "闪灯鸣笛");
        WatchShortcuts.Resolution companionFind = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_FIND, null),
                "LIXIANG", Arrays.asList("lock", "li_left"), unlockedDirs,
                Collections.<String>emptySet(), findCompanionLabels, null);
        assertEquals("li_left", companionFind.resolvedAction());
        assertEquals(WatchShortcuts.SafetyTier.LOW_SENSITIVITY, companionFind.safetyTier());

        JSONObject slidingDoorLabels = new JSONObject().put("li_left", "左侧滑门");
        WatchShortcuts.Resolution slidingDoor = WatchShortcuts.resolveControlTarget(
                WatchShortcuts.parseExternalIntent(WatchShortcuts.ACTION_CONTROL, "li_left"),
                "LIXIANG", Arrays.asList("lock", "li_left"), unlockedDirs,
                Collections.<String>emptySet(), slidingDoorLabels, null);
        assertEquals(WatchShortcuts.SafetyTier.HIGH_SENSITIVITY, slidingDoor.safetyTier());
    }

    @Test
    public void highSensitivityActionsNeverBypassConfirmationEvenWhenPhoneFlagOrLongPressIsSet() {
        String[] highSensitivityActions = new String[]{
                "unlock", "trunk", "engine", "window_open", "window_vent", "window_toggle",
                "sunroof", "charge_port", "sentry", "li_remote", "li_frunk", "li_right"
        };
        for (int i = 0; i < highSensitivityActions.length; i++) {
            String action = highSensitivityActions[i];
            WatchShortcuts.SafetyTier tier = WatchShortcuts.classifySafety(
                    action, "open", false, null, null);
            assertEquals("Expected HIGH_SENSITIVITY for " + action,
                    WatchShortcuts.SafetyTier.HIGH_SENSITIVITY, tier);
            assertFalse("Shortcut must never auto-execute high-sensitivity action: " + action,
                    WatchShortcuts.shouldAutoExecutePrepare(Boolean.FALSE, false, true, false, tier));
            assertFalse("Shortcut must ignore longPress flag for: " + action,
                    WatchShortcuts.shouldAutoExecutePrepare(Boolean.FALSE, true, true, false, tier));
        }

        // Toggle lock in "unlock" or unknown direction is also HIGH_SENSITIVITY
        assertEquals(WatchShortcuts.SafetyTier.HIGH_SENSITIVITY,
                WatchShortcuts.classifySafety("lock", "unlock", false, null, null));
        assertEquals(WatchShortcuts.SafetyTier.HIGH_SENSITIVITY,
                WatchShortcuts.classifySafety("lock", null, false, null, null));

        // Low-sensitivity shortcut still honors phone confirmationRequired and phoneConfirmation
        assertFalse(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.TRUE, false, true, false, WatchShortcuts.SafetyTier.LOW_SENSITIVITY));
        assertFalse(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.TRUE, true, true, false, WatchShortcuts.SafetyTier.LOW_SENSITIVITY));
        assertFalse(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.FALSE, false, true, true, WatchShortcuts.SafetyTier.LOW_SENSITIVITY));
        assertTrue(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.FALSE, false, true, false, WatchShortcuts.SafetyTier.LOW_SENSITIVITY));

        // Non-shortcut watch interaction preserves existing WatchProtocol behavior
        assertTrue(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.TRUE, true, false, false, WatchShortcuts.SafetyTier.HIGH_SENSITIVITY));
        assertFalse(WatchShortcuts.shouldAutoExecutePrepare(
                Boolean.TRUE, true, false, true, WatchShortcuts.SafetyTier.HIGH_SENSITIVITY));
    }

    @Test
    public void manifestShortcutsXmlAndBuildKeepMinimalDependenciesAndUnifiedPipeline() throws Exception {
        File watchDir = resolveWatchModuleDir();
        File manifestFile = new File(watchDir, "src/main/AndroidManifest.xml");
        File shortcutsFile = new File(watchDir, "src/main/res/xml/shortcuts.xml");
        File stringsFile = new File(watchDir, "src/main/res/values/strings.xml");
        File gradleFile = new File(watchDir, "build.gradle");
        File relayActivityFile = new File(watchDir,
                "src/main/java/com/otrong/carcontrol/watch/ShortcutActionActivity.java");
        File watchActivityFile = new File(watchDir,
                "src/main/java/com/otrong/carcontrol/watch/WatchActivity.java");

        assertTrue(shortcutsFile.isFile());

        // 1. Validate strings.xml label lengths (short <= 10, long <= 25)
        Map<String, String> strings = parseStrings(stringsFile);
        Document shortcutsDoc = parseXml(shortcutsFile);
        NodeList shortcutNodes = shortcutsDoc.getElementsByTagName("shortcut");
        assertEquals(4, shortcutNodes.getLength());

        List<String> ids = new ArrayList<String>();
        List<String> actions = new ArrayList<String>();
        for (int i = 0; i < shortcutNodes.getLength(); i++) {
            Element shortcut = (Element) shortcutNodes.item(i);
            assertEquals("true", shortcut.getAttributeNS(ANDROID_NS, "enabled"));
            String id = shortcut.getAttributeNS(ANDROID_NS, "shortcutId");
            ids.add(id);

            String iconRef = shortcut.getAttributeNS(ANDROID_NS, "icon");
            assertTrue(iconRef.startsWith("@drawable/"));
            String iconName = iconRef.substring("@drawable/".length()) + ".xml";
            assertTrue("Missing drawable " + iconName,
                    new File(watchDir, "src/main/res/drawable/" + iconName).isFile());

            String shortKey = stripResourcePrefix(shortcut.getAttributeNS(ANDROID_NS, "shortcutShortLabel"), "@string/");
            String longKey = stripResourcePrefix(shortcut.getAttributeNS(ANDROID_NS, "shortcutLongLabel"), "@string/");
            String shortVal = strings.get(shortKey);
            String longVal = strings.get(longKey);
            assertNotNull(shortVal);
            assertNotNull(longVal);
            assertTrue(shortVal.codePointCount(0, shortVal.length()) <= 10);
            assertTrue(longVal.codePointCount(0, longVal.length()) <= 25);

            NodeList intents = shortcut.getElementsByTagName("intent");
            assertEquals(1, intents.getLength());
            Element intent = (Element) intents.item(0);
            assertEquals("com.otrong.carcontrol.watch", intent.getAttributeNS(ANDROID_NS, "targetPackage"));
            assertEquals("com.otrong.carcontrol.watch.ShortcutActionActivity",
                    intent.getAttributeNS(ANDROID_NS, "targetClass"));
            String intentAction = intent.getAttributeNS(ANDROID_NS, "action");
            actions.add(intentAction);
            assertNotNull("Static shortcut action must be accepted by WatchShortcuts parser",
                    WatchShortcuts.parseExternalIntent(intentAction, null));
        }

        assertEquals(Arrays.asList(
                WatchShortcuts.ID_OPEN_CONTROLS,
                WatchShortcuts.ID_LOCK,
                WatchShortcuts.ID_FIND,
                WatchShortcuts.ID_CLIMATE
        ), ids);
        assertEquals(Arrays.asList(
                WatchShortcuts.ACTION_OPEN_CONTROLS,
                WatchShortcuts.ACTION_LOCK,
                WatchShortcuts.ACTION_FIND,
                WatchShortcuts.ACTION_CLIMATE
        ), actions);

        // 2. Validate AndroidManifest.xml attaches android.app.shortcuts to all 4 launcher aliases
        Document manifestDoc = parseXml(manifestFile);
        NodeList aliasNodes = manifestDoc.getElementsByTagName("activity-alias");
        assertEquals(4, aliasNodes.getLength());
        for (int i = 0; i < aliasNodes.getLength(); i++) {
            Element alias = (Element) aliasNodes.item(i);
            NodeList metas = alias.getElementsByTagName("meta-data");
            boolean foundShortcutsMeta = false;
            for (int j = 0; j < metas.getLength(); j++) {
                Element meta = (Element) metas.item(j);
                if ("android.app.shortcuts".equals(meta.getAttributeNS(ANDROID_NS, "name"))
                        && "@xml/shortcuts".equals(meta.getAttributeNS(ANDROID_NS, "resource"))) {
                    foundShortcutsMeta = true;
                }
            }
            assertTrue("Missing android.app.shortcuts metadata on alias "
                    + alias.getAttributeNS(ANDROID_NS, "name"), foundShortcutsMeta);
        }

        // 3. Validate build.gradle keeps minimal dependencies (no Jetpack Tiles / ProtoLayout / Robolectric)
        String gradleSource = readUtf8(gradleFile);
        assertFalse(gradleSource.contains("androidx.wear.tiles"));
        assertFalse(gradleSource.contains("protolayout"));
        assertFalse(gradleSource.contains("robolectric"));

        // 4. Source guard: ShortcutActionActivity never touches BluetoothPhoneClient directly
        String relaySource = readUtf8(relayActivityFile);
        assertFalse(relaySource.contains("BluetoothPhoneClient"));
        assertTrue(relaySource.contains("WatchActivity.class"));
        String watchSource = readUtf8(watchActivityFile);
        assertTrue(watchSource.contains("WatchShortcuts.shouldAutoExecutePrepare"));
        assertTrue(watchSource.contains("selectAction(targetAction, false)"));
    }

    private static File resolveWatchModuleDir() {
        File cwd = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        if ("watch".equals(cwd.getName()) && new File(cwd, "src/main/AndroidManifest.xml").isFile()) {
            return cwd;
        }
        File fromAndroidRoot = new File(cwd, "watch");
        if (new File(fromAndroidRoot, "src/main/AndroidManifest.xml").isFile()) {
            return fromAndroidRoot;
        }
        File sibling = cwd.getParentFile() == null ? null : new File(cwd.getParentFile(), "watch");
        if (sibling != null && new File(sibling, "src/main/AndroidManifest.xml").isFile()) {
            return sibling;
        }
        return new File(cwd, "android/watch");
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file);
    }

    private static Map<String, String> parseStrings(File stringsFile) throws Exception {
        Document doc = parseXml(stringsFile);
        NodeList nodes = doc.getElementsByTagName("string");
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            map.put(el.getAttribute("name"), el.getTextContent());
        }
        return map;
    }

    private static String stripResourcePrefix(String value, String prefix) {
        assertTrue("Expected prefix " + prefix + " in " + value, value != null && value.startsWith(prefix));
        return value.substring(prefix.length());
    }

    private static String readUtf8(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
