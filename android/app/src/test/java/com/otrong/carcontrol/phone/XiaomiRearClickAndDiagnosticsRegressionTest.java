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
 * Pure Java 8 regression tests for Xiaomi rear-screen click delivery, LCCR runtime foreground-jump
 * interception feedback, diagnostic history isolation from BLE proximity sequences, face-auth
 * stale-session protection, and MAML template cache upgrade detection (FB-270102-HWPS / 7UAG /
 * 2EA4 / LCCR).
 */
public final class XiaomiRearClickAndDiagnosticsRegressionTest {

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
    public void preventsMamlFormulaVarPerFrameResetDelayedActionRefreshAndNumericUriConcatNull() throws Exception {
        File mamlZipFile = resolveProjectFile("src/main/jniLibs/arm64-v8a/libpocketrear.so");
        ZipFile zf = new ZipFile(mamlZipFile);
        try {
            ZipEntry entry = zf.getEntry("manifest.xml");
            assertNotNull("libpocketrear.so must contain manifest.xml", entry);
            byte[] manifestBytes = readAllBytes(zf.getInputStream(entry));
            String rawXml = new String(manifestBytes, StandardCharsets.UTF_8);
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(new ByteArrayInputStream(manifestBytes));

            // 1. Mutable <VariableCommand> targets must NEVER also be declared as non-const formula <Var expression=.../>
            Set<String> nonConstFormulaVars = new HashSet<String>();
            NodeList vars = doc.getElementsByTagName("Var");
            for (int i = 0; i < vars.getLength(); i++) {
                Element v = (Element) vars.item(i);
                if (v.hasAttribute("expression") && !"true".equals(v.getAttribute("const"))) {
                    String name = v.getAttribute("name").trim();
                    if (!name.isEmpty()) {
                        nonConstFormulaVars.add(name);
                    }
                }
            }
            Set<String> mutatedVars = new HashSet<String>();
            NodeList varCmds = doc.getElementsByTagName("VariableCommand");
            for (int i = 0; i < varCmds.getLength(); i++) {
                Element vc = (Element) varCmds.item(i);
                String name = vc.getAttribute("name").trim();
                assertFalse("VariableCommand must have explicit type attribute (" + name + ")",
                        vc.getAttribute("type").trim().isEmpty());
                if (!name.isEmpty()) {
                    mutatedVars.add(name);
                }
            }
            assertTrue("inAod and actionQuery must be mutated via VariableCommand",
                    mutatedVars.contains("inAod") && mutatedVars.contains("actionQuery"));
            for (String mutated : mutatedVars) {
                assertFalse(
                        "Mutable VariableCommand target '" + mutated
                                + "' must NOT have a non-const formula <Var expression=.../> that resets it on every doTick()",
                        nonConstFormulaVars.contains(mutated));
            }

            // 2. actionProvider BinderCommand must NEVER use delay="..." (must fire synchronously)
            NodeList binderCmds = doc.getElementsByTagName("BinderCommand");
            int actionRefreshCount = 0;
            for (int i = 0; i < binderCmds.getLength(); i++) {
                Element bc = (Element) binderCmds.item(i);
                if ("actionProvider".equals(bc.getAttribute("name"))) {
                    actionRefreshCount++;
                    assertFalse("actionProvider BinderCommand must not use delay",
                            bc.hasAttribute("delay"));
                }
            }
            // 4 quick slots + switch_vehicle + refresh + 2 face_cancel + 1 face_retry + 1 enterAod = 10
            assertTrue("Expected all interactive button and AOD triggers wired to actionProvider",
                    actionRefreshCount >= 10);

            // 3. ContentProviderBinder uriExp must NEVER concatenate numeric #variables directly
            NodeList cpBinders = doc.getElementsByTagName("ContentProviderBinder");
            boolean foundActionBinder = false;
            for (int i = 0; i < cpBinders.getLength(); i++) {
                Element cpb = (Element) cpBinders.item(i);
                if (cpb.hasAttribute("uriExp")) {
                    String uriExp = cpb.getAttribute("uriExp");
                    assertFalse("uriExp must not contain numeric #var (" + uriExp + ")",
                            uriExp.contains("#"));
                }
                if ("actionProvider".equals(cpb.getAttribute("name"))) {
                    foundActionBinder = true;
                    assertEquals(
                            "'content://com.otrong.carcontrol.phone.rearscreen/action' + @actionQuery",
                            cpb.getAttribute("uriExp"));
                    assertEquals("false", cpb.getAttribute("queryAtStart"));
                }
            }
            assertTrue("Must declare actionProvider ContentProviderBinder", foundActionBinder);

            // 4. All query strings must be pure string literals assigned to @actionQuery
            for (String expectedQuery : Arrays.asList(
                    "'?op=slot&slot=0'",
                    "'?op=slot&slot=1'",
                    "'?op=slot&slot=2'",
                    "'?op=slot&slot=3'",
                    "'?op=refresh'",
                    "'?op=switch_vehicle'",
                    "'?op=face_cancel'",
                    "'?op=face_retry'",
                    "'?op=' + 'aod_enter'")) {
                String xmlEncoded = expectedQuery.replace("&", "&amp;");
                assertTrue("manifest.xml must wire synchronous query " + expectedQuery,
                        rawXml.contains(xmlEncoded) || rawXml.contains(expectedQuery));
            }
        } finally {
            zf.close();
        }
    }

    @Test
    public void detectsLegacyCachedSystemCardMamlTemplateForOneTapInPlaceRefresh() {
        SharedPreferences prefs = createInMemoryPrefs();
        assertFalse(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(prefs));
        assertFalse(XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(prefs));
        assertEquals("添加至背屏「我的应用」", XiaomiRearAppCardInstaller.formatInstallButtonLabel(prefs));

        // Simulate user who registered card on v1.1.12-v1.1.14 before MAML revision 2 fix
        prefs.edit().putInt(XiaomiRearAppCardInstaller.KEY_REGISTERED_CARD_VERSION, 274).apply();
        assertTrue(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(prefs));
        assertTrue(XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(prefs));
        assertEquals("升级背屏应用卡模板（必点）", XiaomiRearAppCardInstaller.formatInstallButtonLabel(prefs));

        // Once user taps registration with revision 2+, warning clears cleanly
        XiaomiRearAppCardInstaller.recordRegistrationLaunched(prefs, 275);
        assertTrue(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(prefs));
        assertFalse(XiaomiRearAppCardInstaller.needsSystemCardTemplateRefresh(prefs));
        assertEquals(
                XiaomiRearAppCardInstaller.CURRENT_MAML_TEMPLATE_REVISION,
                prefs.getInt(XiaomiRearAppCardInstaller.KEY_REGISTERED_MAML_REVISION, 0));
        assertEquals("更新/重添背屏应用卡", XiaomiRearAppCardInstaller.formatInstallButtonLabel(prefs));
    }

    @Test
    public void surfacesVisibleRearPromptAndCancelsFalseVerifiedOverwriteWhenAutoLearnedActivityIsBlocked() throws Exception {
        // 1. First tap (LCCR 17:26:16): AUTO probe discovers DIRECT_ACTIVITY while foreground switch is OFF.
        // ActionRouter returns state="dispatched" with autoLearnedForegroundBlockedNote.
        String firstTapAutoLearnNote = ForegroundLaunchPolicy.autoLearnedForegroundBlockedNote("丰云行");
        assertTrue(XiaomiRearEnhancementPolicy.isAutoLearnedForegroundPromptNote(firstTapAutoLearnNote));

        String firstTapRearText = XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                "dispatched",
                firstTapAutoLearnNote,
                "上锁",
                false,
                false,
                false,
                null);
        assertEquals("请在主屏开启允许跳转", firstTapRearText);

        XiaomiRearEnhancementPolicy.ExecutionStage firstTapStage =
                XiaomiRearEnhancementPolicy.classifyRearDispatchStage(
                        "dispatched",
                        firstTapAutoLearnNote,
                        false,
                        false);
        assertEquals(XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK, firstTapStage);
        assertEquals(0xFFFFB4A2, XiaomiRearEnhancementPolicy.subtitleColorForStage(firstTapStage, false));

        // 2. Second & subsequent taps (RUNTIME_CLICK_ACTIVITY learned, foreground switch still OFF):
        String secondTapBlockedNote = ForegroundLaunchPolicy.blockedHint(
                ForegroundLaunchPolicy.Readiness.DISABLED, "丰云行", null);
        assertTrue(XiaomiRearEnhancementPolicy.isAutoLearnedForegroundPromptNote(secondTapBlockedNote));
        assertEquals(
                "请在主屏开启允许跳转",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "blocked",
                        secondTapBlockedNote,
                        "上锁",
                        true,
                        false,
                        false,
                        null));
        assertEquals(
                XiaomiRearEnhancementPolicy.ExecutionStage.NEED_FLIP_UNLOCK,
                XiaomiRearEnhancementPolicy.classifyRearDispatchStage(
                        "blocked",
                        secondTapBlockedNote,
                        false,
                        false));

        // 3. Normal non-foreground dispatch remains HANDED_OFF ("已发「上锁」待回传")
        assertEquals(
                "已发「上锁」待回传",
                XiaomiRearEnhancementPolicy.formatCompactRearDispatchResult(
                        "dispatched",
                        "已向小组件发送指令",
                        "上锁",
                        false,
                        false,
                        false,
                        null));
        assertEquals(
                XiaomiRearEnhancementPolicy.ExecutionStage.HANDED_OFF,
                XiaomiRearEnhancementPolicy.classifyRearDispatchStage(
                        "dispatched",
                        "已向小组件发送指令",
                        false,
                        false));

        // 4. Source contract: controller passes learnedForegroundSnapshot() and clears observation tracking
        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue("dispatchVerifiedRearControl must include app.learnedForegroundSnapshot()",
                ctrlSrc.contains("ForegroundLaunchPolicy.resolveExecution(brand, tile.slotAction(), targetDir, fgSwitch, learnedFg)"));
        assertTrue("Auto-learned foreground block must cancel stale rear observation tracking",
                ctrlSrc.contains("app.actions.clearRearObservationTracking(tile.slotAction())"));

        String routerSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/ActionRouter.java");
        assertTrue("Background firstClickAutoLearnedActivity must clear rear observation tracking",
                routerSrc.contains("if (firstClickAutoLearnedActivity && !app.phoneVisible())")
                        && routerSrc.contains("clearRearObservationTracking(action);"));
    }

    @Test
    public void recordsRearInterceptionsWithoutAdvancingBleProximityManualSequenceAndGuardsFaceSessions() throws Exception {
        // 1. ActionDispatchLedger.recordHistoryOnly preserves BLE proximity manual sequence
        ActionDispatchLedger ledger = new ActionDispatchLedger();
        assertEquals(0L, ledger.nonProximityDispatchSeq());

        ledger.recordHistoryOnly(1000L, "REAR_CARD", "slot#0", "blocked", "[system_app_card] 锁屏保护: 未开启锁屏直接控车");
        ledger.recordHistoryOnly(1500L, "REAR_CARD", "unlock", "confirm_wait", "[system_app_card] 防误触首击已就绪，等待二次确认点击");
        assertEquals("Pre-gate / mistouch rear audit entries must NOT disturb BLE proximity manual sequence",
                0L, ledger.nonProximityDispatchSeq());
        assertEquals(2, ledger.recentDispatches().size());
        assertEquals("REAR_CARD", ledger.recentDispatches().get(0).entry());
        assertEquals("blocked", ledger.recentDispatches().get(0).state());
        assertEquals("confirm_wait", ledger.recentDispatches().get(1).state());

        ledger.recordDispatch(2000L, "PHONE_WIDGET", "lock", "dispatched", "已发送");
        assertEquals(1L, ledger.nonProximityDispatchSeq());
        assertEquals(3, ledger.recentDispatches().size());

        // 2. Stale face-auth session callback guard (post-cancel / post-AOD late callback rejection)
        assertFalse("Late callback after cancel/AOD (activeSessionId=0) must be ignored",
                XiaomiRearFaceAuthCoordinator.shouldAcceptSessionCallback(0, 1));
        assertFalse("Late callback from superseded session #1 when session #2 is active must be ignored",
                XiaomiRearFaceAuthCoordinator.shouldAcceptSessionCallback(2, 1));
        assertTrue("Matching active session callback must be accepted",
                XiaomiRearFaceAuthCoordinator.shouldAcceptSessionCallback(2, 2));

        // 3. Cold-start widget listening, foreground broadcast queue flag, and lockscreen gate preservation
        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue("Native rear-card PendingIntent must request foreground broadcast delivery queue",
                ctrlSrc.contains(".addFlags(Intent.FLAG_RECEIVER_FOREGROUND)"));
        assertTrue("Lockscreen gate must remain strictly enforced without weakening allowWhileLocked",
                ctrlSrc.contains("if (deviceLocked && !cfg.allowWhileLocked())")
                        && ctrlSrc.contains("锁屏保护: 未开启锁屏直接控车"));

        String garageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/GarageApp.java");
        int unauthBranch = garageSrc.indexOf("if (armedCardId == AppWidgetManager.INVALID_APPWIDGET_ID)");
        int listenCall = garageSrc.indexOf("updateWidgetListening();", unauthBranch);
        int branchReturn = garageSrc.indexOf("return;", listenCall);
        assertTrue("Cold-start restoreControlAuthorization must activate updateWidgetListening even before arming",
                unauthBranch > 0 && listenCall > unauthBranch && branchReturn > listenCall
                        && (branchReturn - unauthBranch) < 420);
    }
}
