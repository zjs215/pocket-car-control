package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM Java 8 regression suite verifying:
 * <ol>
 *   <li>Retirement of Mode 1 ongoing notification shade card ({@code native_card}, ID {@code 70588})
 *       and seamless migration to zero-notification {@link XiaomiRearEnhancementPolicy.CarrierMode#SYSTEM_APP_CARD};</li>
 *   <li>MAML system app card (Rev 3 {@code libpocketrear.so}) multi-vehicle switching self-refresh
 *       {@code actionProvider} trigger, dedicated Row-3 {@code ic_switch_car.png} button, synchronous
 *       {@code XiaomiRearContentProvider} action execution, dual-mode MAML snapshot updates, and
 *       surface-isolated {@code triggerRearSlot(slotIndex, cardSurface)} routing;</li>
 *   <li>Direct overlay ({@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}) peaceful
 *       coexistence with Xiaomi native rear-screen app cards ({@code com.xiaomi.subscreencenter})
 *       via {@code yieldToNativeRearForCurrentWake()} and post-presentation focus-stealing guards.</li>
 * </ol>
 */
public final class XiaomiRearDualModeAndVehicleSwitchRegressionTest {

    private static File resolveProjectFile(String relativeFromModule) {
        List<String> candidates = Arrays.asList(
                relativeFromModule,
                "app/" + relativeFromModule,
                "android/app/" + relativeFromModule);
        for (String path : candidates) {
            File f = new File(path);
            if (f.isFile()) {
                return f;
            }
        }
        throw new AssertionError("File not found: " + relativeFromModule);
    }

    private static String readUtf8(String relativeFromModule) throws Exception {
        File f = resolveProjectFile(relativeFromModule);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static byte[] readAllBytes(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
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
                                || "putInt".equals(name) || "putLong".equals(name)) {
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

    private static PhoneCockpitCard.Model buildCockpitModel(String title, boolean showTitle) {
        return new PhoneCockpitCard.Model(
                showTitle,
                title,
                "已上锁",
                PhoneCockpitCard.StatusTone.NORMAL,
                "480",
                "km",
                "续航",
                true,
                WearDialConfig.CarMode.AUTO,
                1.0f,
                Collections.<PhoneCockpitCard.EnergyBarModel>emptyList(),
                "01/02 20:26",
                true,
                false,
                true,
                Collections.<PhoneCockpitCard.TileModel>emptyList(),
                VehicleType.CAR,
                Collections.<PhoneCockpitCard.FleetCapsuleModel>emptyList(),
                "");
    }

    @Test
    public void retiresOngoingNotificationModeAndRoutesAllFallbacksToZeroNotificationSystemAppCard() throws Exception {
        XiaomiRearEnhancementPolicy.CarrierMode[] modes = XiaomiRearEnhancementPolicy.CarrierMode.values();
        assertEquals(2, modes.length);
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD, modes[0]);
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, modes[1]);
        for (XiaomiRearEnhancementPolicy.CarrierMode m : modes) {
            assertFalse("No remaining mode may require an ongoing main-screen notification",
                    m.requiresOngoingNotification());
        }

        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.CarrierMode.fromId("native_card"));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.CarrierMode.fromId("NATIVE_CARD"));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD.next());
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY.next());

        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, false, false));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.resolveEffectiveCarrierMode(
                        XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, true, true, false));
        assertFalse(XiaomiRearEnhancementPolicy.isFallbackToNativeCardActive(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY, false, true));

        String helperSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java");
        assertTrue(helperSrc.contains("1. 两种零通知背屏模式（系统应用卡推荐 / 无通知直显）"));
        assertFalse(helperSrc.contains("三种背屏承载模式"));
    }

    @Test
    public void mamlRev3SelfRefreshesProvidersOnActionCompletionExposesDedicatedSwitchButtonAndPromptsUpgrade() throws Exception {
        assertEquals(3, XiaomiRearAppCardInstaller.CURRENT_MAML_TEMPLATE_REVISION);

        // Users who registered Rev 1 or Rev 2 templates receive the one-tap upgrade banner and button label
        SharedPreferences rev2Prefs = createInMemoryPrefs();
        rev2Prefs.edit()
                .putInt(XiaomiRearAppCardInstaller.KEY_REGISTERED_CARD_VERSION, 279)
                .putInt(XiaomiRearAppCardInstaller.KEY_REGISTERED_MAML_REVISION, 2)
                .apply();
        assertTrue(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(rev2Prefs));
        assertTrue(XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(rev2Prefs));
        assertEquals("升级背屏应用卡模板（必点）", XiaomiRearAppCardInstaller.formatInstallButtonLabel(rev2Prefs));

        XiaomiRearDisplayHelper.EnvironmentHealth readyEnv = new XiaomiRearDisplayHelper.EnvironmentHealth(
                true, false, true, 1, false,
                true, true, true, true,
                Boolean.TRUE, Boolean.FALSE, Boolean.TRUE, true,
                XiaomiRearScreenModel.SubScreenCenterStatus.READY,
                40000100L, "4.0.1");
        assertEquals(
                XiaomiRearDisplayHelper.IssueActionKind.INSTALL_SYSTEM_APP_CARD,
                readyEnv.primarySystemCardIssueAction(true, true, true));
        assertTrue(readyEnv.primarySystemCardIssueBanner(true, true, true).contains("模板已升级"));

        XiaomiRearAppCardInstaller.recordRegistrationLaunched(rev2Prefs, 279);
        assertFalse(XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(rev2Prefs));
        assertEquals("", readyEnv.primarySystemCardIssueBanner(true, true, false));

        // Inspect bundled libpocketrear.so MAML DOM
        File mamlZipFile = resolveProjectFile("src/main/jniLibs/arm64-v8a/libpocketrear.so");
        ZipFile zf = new ZipFile(mamlZipFile);
        try {
            assertNotNull("libpocketrear.so must bundle assets/ic_switch_car.png",
                    zf.getEntry("assets/ic_switch_car.png"));
            ZipEntry manifestEntry = zf.getEntry("manifest.xml");
            assertNotNull(manifestEntry);
            byte[] manifestBytes = readAllBytes(zf.getInputStream(manifestEntry));
            String rawXml = new String(manifestBytes, StandardCharsets.UTF_8);
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(new ByteArrayInputStream(manifestBytes));

            // 1. actionProvider MUST carry its own completion <Trigger> refreshing all 4 data providers
            NodeList cpBinders = doc.getElementsByTagName("ContentProviderBinder");
            Element actionBinder = null;
            for (int i = 0; i < cpBinders.getLength(); i++) {
                Element el = (Element) cpBinders.item(i);
                if ("actionProvider".equals(el.getAttribute("name"))) {
                    actionBinder = el;
                    break;
                }
            }
            assertNotNull("actionProvider ContentProviderBinder must exist", actionBinder);
            NodeList actionTriggers = actionBinder.getElementsByTagName("Trigger");
            assertEquals("actionProvider must declare completion <Trigger>", 1, actionTriggers.getLength());
            Element completionTrigger = (Element) actionTriggers.item(0);
            Set<String> refreshedOnAck = new HashSet<String>();
            NodeList triggerBinders = completionTrigger.getElementsByTagName("BinderCommand");
            for (int i = 0; i < triggerBinders.getLength(); i++) {
                Element bc = (Element) triggerBinders.item(i);
                if ("refresh".equals(bc.getAttribute("command"))) {
                    refreshedOnAck.add(bc.getAttribute("name"));
                }
            }
            assertTrue(refreshedOnAck.containsAll(
                    Arrays.asList("stateProvider", "visualProvider", "iconsProvider", "faceProvider")));

            // 2. Button triggers must NOT wipe @actionQuery synchronously before async QueryHandler reads uriExp
            NodeList buttons = doc.getElementsByTagName("Button");
            int switchVehicleButtonCount = 0;
            for (int i = 0; i < buttons.getLength(); i++) {
                Element btn = (Element) buttons.item(i);
                NodeList cmds = btn.getElementsByTagName("VariableCommand");
                for (int j = 0; j < cmds.getLength(); j++) {
                    Element vc = (Element) cmds.item(j);
                    if ("actionQuery".equals(vc.getAttribute("name"))) {
                        String expr = vc.getAttribute("expression");
                        assertFalse("Button trigger must not prematurely wipe actionQuery to '' before query completion",
                                "''".equals(expr));
                        if ("'?op=switch_vehicle'".equals(expr)) {
                            switchVehicleButtonCount++;
                        }
                    }
                }
            }
            assertEquals("Expected both top title capsule and Row-3 switch pill wired to switch_vehicle",
                    2, switchVehicleButtonCount);
            assertTrue(rawXml.contains("assets/ic_switch_car.png"));
        } finally {
            zf.close();
        }
    }

    @Test
    public void synchronousProviderActionDualSurfaceRoutingAndHiddenTitleMultiCarFallbackWorkTogether() throws Exception {
        // 1. Even if main cockpit card hides vehicle title (showTitle=false), 2+ vehicles still render switchable rear title
        PhoneCockpitCard.Model hiddenTitleModel = buildCockpitModel("银河E5", false);
        assertEquals("", XiaomiRearScreenModel.formatRearSwitchableTitle(hiddenTitleModel, 1, false));
        assertEquals("银河E5 ⇄", XiaomiRearScreenModel.formatRearSwitchableTitle(hiddenTitleModel, 2, false));
        assertEquals("银河E5 ▾", XiaomiRearScreenModel.formatRearSwitchableTitle(hiddenTitleModel, 3, false));

        // 2. Endpoint target resolution for ContentObserver notifyChange
        assertEquals(
                Collections.singletonList("state"),
                XiaomiRearContentProvider.affectedEndpointsForTarget("state"));
        assertEquals(
                Collections.singletonList("face"),
                XiaomiRearContentProvider.affectedEndpointsForTarget("face"));
        assertEquals(
                Arrays.asList("state", "visuals", "icons", "face"),
                XiaomiRearContentProvider.affectedEndpointsForTarget("all"));

        // 3. Static source guards for synchronous provider action & dual-mode MAML snapshot updates
        String providerSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearContentProvider.java");
        assertTrue("handleActionQuery must await main-thread action completion via CountDownLatch before ack=1",
                providerSrc.contains("dispatchActionAndAwaitMain(")
                        && providerSrc.contains("latch.await(ACTION_MAIN_DISPATCH_TIMEOUT_MS"));
        assertTrue("Provider must bind notification URI and emit ContentResolver.notifyChange",
                providerSrc.contains("cursor.setNotificationUri(cr, uri)")
                        && providerSrc.contains("cr.notifyChange("));

        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue("MAML slot taps must pass cardSurface=true independently of effectiveCarrierMode()",
                ctrlSrc.contains("triggerRearSlot(slotIndex, true)")
                        && ctrlSrc.contains("private void triggerRearSlot(int slotIndex, boolean cardSurface)")
                        && ctrlSrc.contains("if (cardSurface) {"));
        int directSyncIdx = ctrlSrc.indexOf("renderAndSyncDirectOverlay(");
        int mamlPublishIdx = ctrlSrc.indexOf("publishedMamlSnapshot = computeMamlSnapshotOnMainThread(", directSyncIdx);
        assertTrue("syncNow must continue updating publishedMamlSnapshot even when useDirectOverlay is true",
                directSyncIdx > 0 && mamlPublishIdx > directSyncIdx);
    }

    @Test
    public void directOverlayYieldsCleanlyToXiaomiNativeRearAppCardsWithoutFocusHijackLoops() throws Exception {
        // 1. Collapsing in EXPANDED mode yields Display 1 for the current wake; SWIPE_UP_HANDLE collapses to capsule
        assertTrue(XiaomiRearEnhancementPolicy.shouldYieldDirectHostOnUserCollapse(
                XiaomiRearEnhancementPolicy.WakePresentation.EXPANDED));
        assertTrue(XiaomiRearEnhancementPolicy.shouldYieldDirectHostOnUserCollapse(null));
        assertFalse(XiaomiRearEnhancementPolicy.shouldYieldDirectHostOnUserCollapse(
                XiaomiRearEnhancementPolicy.WakePresentation.SWIPE_UP_HANDLE));

        // 2. 10-arg covered resurface policy prevents 260ms focus hijacking over Xiaomi native rear app cards
        // Initial wake race before host has presented once (collapsed handle, not yielded, not yet presented) -> allowed
        assertTrue(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false,
                true, false, false,
                0, -1L));
        // Expanded full-screen host covered by another rear screen task -> NEVER resurface on top
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false,
                false, false, false,
                0, -1L));
        // Explicitly yielded to native rear screen for current wake -> NEVER resurface until next sleep->wake
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false,
                true, true, false,
                0, -1L));
        // Host already presented on this wake and user tapped outside to use native rear app cards -> NEVER steal focus
        assertFalse(XiaomiRearEnhancementPolicy.shouldAutoResurfaceCoveredHost(
                true, true, false, false, false,
                true, false, true,
                0, -1L));

        String hostSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearHostActivity.java");
        assertTrue(hostSrc.contains("void yieldToNativeRearForCurrentWake()")
                && hostSrc.contains("moveTaskToBack(true)")
                && hostSrc.contains("shouldYieldDirectHostOnUserCollapse("));

        String overlaySrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearOverlayController.java");
        assertTrue(overlaySrc.contains("void onHostYieldedToNativeRearForCurrentWake()")
                && overlaySrc.contains("activeHostActivity.isYieldedToNativeRearThisWake()")
                && overlaySrc.contains("activeHostActivity.hasPresentedThisWake()"));
    }
}
