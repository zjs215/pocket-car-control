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
import java.io.FileOutputStream;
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
 * Pure Java 8 unit and static contract tests verifying:
 * 1) Transitional 3-mode coexistence (SYSTEM_APP_CARD + NATIVE_CARD + WINDOW_OVERLAY);
 * 2) Clean-room MAML rear-screen app card package (.so assets, MAML expression grammar compliance,
 *    zero-FPS repaint triggers, deterministic resource ID, 0.33 lens-ring strip);
 * 3) XiaomiRearContentProvider UID/package caller security whitelist;
 * 4) XiaomiRearTrustFaceService isolated child-process safety &amp; rear-camera face authentication policy;
 * 5) Mandatory community acknowledgment for netizen "捂耳听风".
 */
public final class XiaomiRearAppCardAndFaceAuthTest {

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
    public void preservesTransitionalNativeNotificationCardAlongsideZeroNotificationSystemAppCardAndOverlay() throws Exception {
        // 3-mode transitional coexistence: SYSTEM_APP_CARD (default, zero notification),
        // NATIVE_CARD (preserved transitional ongoing notification 70588), and WINDOW_OVERLAY (Shizuku zero notification)
        assertEquals(3, XiaomiRearEnhancementPolicy.CarrierMode.values().length);
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD,
                XiaomiRearEnhancementPolicy.CarrierMode.fromId("system_app_card"));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD,
                XiaomiRearEnhancementPolicy.CarrierMode.fromId("native_card"));
        assertEquals(
                XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY,
                XiaomiRearEnhancementPolicy.CarrierMode.fromId("window_overlay"));

        SharedPreferences savedNativePrefs = createInMemoryPrefs();
        savedNativePrefs.edit().putString(XiaomiRearEnhancementPolicy.KEY_CARRIER_MODE, "native_card").apply();
        XiaomiRearEnhancementPolicy.EnhancementOptions preserved =
                XiaomiRearEnhancementPolicy.loadOptions(savedNativePrefs);
        assertEquals(XiaomiRearEnhancementPolicy.CarrierMode.NATIVE_CARD, preserved.carrierMode());
        assertTrue(preserved.carrierMode().requiresOngoingNotification());
        assertFalse(preserved.carrierMode().usesSystemAppCard());

        assertFalse(XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD.requiresOngoingNotification());
        assertTrue(XiaomiRearEnhancementPolicy.CarrierMode.SYSTEM_APP_CARD.usesSystemAppCard());
        assertFalse(XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY.requiresOngoingNotification());
        assertTrue(XiaomiRearEnhancementPolicy.CarrierMode.WINDOW_OVERLAY.usesDirectRearOverlay());

        // Controller keeps both 70588 RemoteViews (for NATIVE_CARD) and auto-cancellation when in zero-notification modes
        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");
        assertTrue("Must withdraw 70588 notification when switching to zero-notification modes",
                ctrlSrc.contains("nm.cancel(NOTIFICATION_ID)") && ctrlSrc.contains("withdrawNotificationOnly()"));
        assertTrue("Must preserve NATIVE_CARD RemoteViews builder during transitional verification",
                ctrlSrc.contains("buildScreenOnRemoteViews(") && ctrlSrc.contains("nm.notify(NOTIFICATION_ID, notification)"));
        assertTrue(resolveProjectFile("src/main/res/layout/xiaomi_rear_card.xml").isFile());
        assertTrue(resolveProjectFile("src/main/res/layout/xiaomi_rear_card_aod.xml").isFile());
    }

    @Test
    public void validatesBundledCleanRoomMamlAssetsSizeWellFormedManifestAndInstallerInspection() throws Exception {
        List<String> soNames = Arrays.asList(
                XiaomiRearAppCardInstaller.LIB_MAML_PACKAGE,
                XiaomiRearAppCardInstaller.LIB_CARD_ICON,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_LIGHT,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_DARK);
        long totalBytes = 0L;
        for (String name : soNames) {
            File f = resolveProjectFile("src/main/jniLibs/arm64-v8a/" + name);
            assertTrue(name + " must exist and be non-empty", f.isFile() && f.length() > 256L);
            totalBytes += f.length();
        }
        assertTrue("Bundled rear-screen assets (" + totalBytes + " B) must stay <= 64 KB",
                totalBytes <= 64 * 1024L);

        // Verify PNG magic header (89 50 4E 47 0D 0A 1A 0A) on icon and light/dark previews
        for (String pngSo : Arrays.asList(
                XiaomiRearAppCardInstaller.LIB_CARD_ICON,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_LIGHT,
                XiaomiRearAppCardInstaller.LIB_PREVIEW_DARK)) {
            byte[] bytes = Files.readAllBytes(resolveProjectFile("src/main/jniLibs/arm64-v8a/" + pngSo).toPath());
            assertEquals((byte) 0x89, bytes[0]);
            assertEquals((byte) 0x50, bytes[1]);
            assertEquals((byte) 0x4E, bytes[2]);
            assertEquals((byte) 0x47, bytes[3]);
        }

        // Verify libpocketrear.so is a valid Deflate ZIP with well-formed MAML manifest.xml & 0.33 lens-ring strip
        File mamlZipFile = resolveProjectFile("src/main/jniLibs/arm64-v8a/libpocketrear.so");
        ZipFile zf = new ZipFile(mamlZipFile);
        try {
            Set<String> entries = new HashSet<String>();
            ZipEntry manifestEntry = zf.getEntry("manifest.xml");
            assertNotNull("libpocketrear.so must contain manifest.xml", manifestEntry);
            assertNotNull("libpocketrear.so must contain strings/strings.xml", zf.getEntry("strings/strings.xml"));
            assertNotNull(zf.getEntry("assets/ic_refresh.png"));
            assertNotNull(zf.getEntry("assets/ic_face_scan.png"));
            assertNotNull(zf.getEntry("assets/ic_face_ok.png"));
            assertNotNull(zf.getEntry("assets/ic_face_err.png"));
            entries.add(manifestEntry.getName());
            assertEquals(1, entries.size());

            byte[] manifestBytes = readAll(zf.getInputStream(manifestEntry));
            Document doc = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(new ByteArrayInputStream(manifestBytes));
            assertEquals("Widget", doc.getDocumentElement().getTagName());

            // Regression guard: Xiaomi MAML ExpressionTokenizer rejects `>` / `<` (`&gt;` / `&lt;`) and `&&`
            // (`&amp;&amp;`), returning null (0) and collapsing `#sw`/`#sh`/`#panelX` into the top-left camera cutout!
            assertNoForbiddenMamlExpressionTokens(doc.getDocumentElement());

            String manifestXml = new String(manifestBytes, StandardCharsets.UTF_8);
            assertFalse("Raw manifest.xml must never contain XML-escaped `&gt;`/`&lt;`/`&amp;&amp;` in expressions",
                    manifestXml.contains("&gt;") || manifestXml.contains("&lt;") || manifestXml.contains("&amp;&amp;"));
            assertFalse("String variables must use `strIsEmpty(@...)`, never numeric `isnull(@...)`",
                    manifestXml.contains("isnull(@"));
            assertTrue("MAML expressions must use `}` for greater-than and `**` for logical AND",
                    manifestXml.contains("#view_width } 0") && manifestXml.contains("#hasBg == 1 ** #inAod == 0"));
            assertTrue("Zero-FPS MAML widget must include FramerateController pulse and __requestUpdate triggers",
                    manifestXml.contains("<FramerateController name=\"framerateAni\"")
                            && manifestXml.contains("command=\"__requestUpdate\"")
                            && manifestXml.contains("action=\"init,resume,exitAod\""));
            assertTrue("Car showcase must preserve bitmap aspect ratio via #carImg.bmp_width/#carImg.bmp_height",
                    manifestXml.contains("#carImg.bmp_width") && manifestXml.contains("#carImg.bmp_height"));
            assertTrue("MAML dual-camera ring strip must match 0.33 width ratio for 1:1 circularity",
                    manifestXml.contains("#sw * 0.33") && manifestXml.contains("w=\"#ringsStripW\""));
            assertTrue(manifestXml.contains("content://com.otrong.carcontrol.phone.rearscreen/state"));
            assertTrue(manifestXml.contains("content://com.otrong.carcontrol.phone.rearscreen/visuals"));
            assertTrue(manifestXml.contains("content://com.otrong.carcontrol.phone.rearscreen/icons"));
            assertTrue(manifestXml.contains("content://com.otrong.carcontrol.phone.rearscreen/face"));
            assertTrue(manifestXml.contains("content://com.otrong.carcontrol.phone.rearscreen/action"));
            assertTrue(manifestXml.contains("com.otrong.carcontrol.phone.ACTION_REAR_MAML_REFRESH"));
            assertTrue("Entering AOD must immediately cancel any active rear camera face scan",
                    manifestXml.contains("enterAod") && manifestXml.contains("'aod_enter'"));
        } finally {
            zf.close();
        }

        // Deterministic resource ID & extracted directory inspection
        assertEquals("bs_otrong_pocket_car", XiaomiRearAppCardInstaller.RESOURCE_ID);
        File tempDir = Files.createTempDirectory("pcc_rear_native_test").toFile();
        try {
            assertFalse(XiaomiRearAppCardInstaller.inspectExtractedAssets(tempDir).ready());
            for (String name : soNames) {
                File dst = new File(tempDir, name);
                FileOutputStream fos = new FileOutputStream(dst);
                try {
                    fos.write(new byte[64]);
                } finally {
                    fos.close();
                }
            }
            XiaomiRearAppCardInstaller.AssetInspection ready =
                    XiaomiRearAppCardInstaller.inspectExtractedAssets(tempDir);
            assertTrue(ready.ready());
            assertEquals("", ready.missingReason());
        } finally {
            File[] children = tempDir.listFiles();
            if (children != null) {
                for (File c : children) c.delete();
            }
            tempDir.delete();
        }

        SharedPreferences prefs = createInMemoryPrefs();
        assertFalse(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(prefs));
        assertEquals("添加至背屏「我的应用」", XiaomiRearAppCardInstaller.formatInstallButtonLabel(prefs));
        XiaomiRearAppCardInstaller.recordRegistrationLaunched(prefs, 274);
        assertTrue(XiaomiRearAppCardInstaller.hasRegisteredSystemCard(prefs));
        assertEquals("更新/重添背屏应用卡", XiaomiRearAppCardInstaller.formatInstallButtonLabel(prefs));
    }

    @Test
    public void enforcesContentProviderCallerWhitelistAgainstArbitraryThirdPartyApps() {
        int ownUid = 10385;
        int thirdPartyUid = 10499;
        int subscreenUid = 10142;

        // Own app UID and Android SYSTEM_UID (1000) / root (0) are permitted
        assertTrue(XiaomiRearContentProvider.isAllowedCaller(ownUid, ownUid, null));
        assertTrue(XiaomiRearContentProvider.isAllowedCaller(1000, ownUid, null));
        assertTrue(XiaomiRearContentProvider.isAllowedCaller(0, ownUid, null));

        // Xiaomi subscreencenter and MIUI personalassistant are permitted
        assertTrue(XiaomiRearContentProvider.isAllowedCaller(
                subscreenUid, ownUid, new String[]{"com.xiaomi.subscreencenter"}));
        assertTrue(XiaomiRearContentProvider.isAllowedCaller(
                subscreenUid, ownUid, new String[]{"com.miui.personalassistant"}));

        // Arbitrary third-party apps or unknown callers are strictly rejected
        assertFalse(XiaomiRearContentProvider.isAllowedCaller(
                thirdPartyUid, ownUid, new String[]{"com.example.malicious"}));
        assertFalse(XiaomiRearContentProvider.isAllowedCaller(
                thirdPartyUid, ownUid, new String[0]));
        assertFalse(XiaomiRearContentProvider.isAllowedCaller(
                thirdPartyUid, ownUid, null));
    }

    @Test
    public void enforcesLockscreenFaceAuthPolicyVehicleScopedPassWindowAndChildProcessIsolation() throws Exception {
        // 1. Unlocked device or allowWhileLocked=false never triggers rear-camera face auth
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                false, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, false, XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));

        // 2. HIGH_RISK_FACE (default): L1 low-risk (LOCK, FIND, CLIMATE) execute directly; UNLOCK/TRUNK/ENGINE/ambiguous LOCK require face auth
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.FIND, null));
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.CLIMATE, null));

        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.LOCK, null));
        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.TRUNK, null));
        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.ENGINE, null));

        // 3. ALL_ACTIONS_FACE gates every action; DIRECT_NO_FACE skips face scan
        assertTrue(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.FIND, null));
        assertFalse(XiaomiRearEnhancementPolicy.requiresFaceAuthWhileLocked(
                true, true, XiaomiRearEnhancementPolicy.RearLockAuthMode.DIRECT_NO_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));

        // 4. BiometricPassGate: 8s TTL and strict cross-vehicle scope isolation
        XiaomiRearFaceAuthCoordinator.BiometricPassGate gate =
                new XiaomiRearFaceAuthCoordinator.BiometricPassGate();
        assertFalse(gate.isPassValid("GALAXY#v1", 1_000L));
        gate.grant("GALAXY#v1", 1_000L);
        assertTrue(gate.isPassValid("GALAXY#v1", 8_999L));
        assertFalse("Pass token must NOT cross over to another vehicle", gate.isPassValid("BYD#v2", 2_000L));
        assertFalse("Pass token must expire cleanly at 8,000ms", gate.isPassValid("GALAXY#v1", 9_000L));
        gate.grant("GALAXY#v1", 10_000L);
        gate.clear();
        assertFalse(gate.isPassValid("GALAXY#v1", 10_100L));

        // 5. TrustService vendor error & enrollment evaluation helpers
        assertTrue(XiaomiRearTrustFaceService.isLockoutVendorErrorCode(7));
        assertTrue(XiaomiRearTrustFaceService.isLockoutVendorErrorCode(9));
        assertFalse(XiaomiRearTrustFaceService.isLockoutVendorErrorCode(5));
        assertEquals(
                XiaomiRearTrustFaceService.OUTCOME_LOCKOUT,
                XiaomiRearTrustFaceService.classifyErrorOutcome(7));
        assertEquals(
                XiaomiRearTrustFaceService.OUTCOME_LOCKOUT,
                XiaomiRearTrustFaceService.classifyErrorOutcome(9));
        assertEquals(
                XiaomiRearTrustFaceService.OUTCOME_ERROR,
                XiaomiRearTrustFaceService.classifyErrorOutcome(2));
        assertTrue(XiaomiRearTrustFaceService.formatVendorErrorMessage(7).contains("上限"));
        assertEquals("人脸识别已取消", XiaomiRearTrustFaceService.formatVendorErrorMessage(5));
        assertEquals("后置相机暂忙，请稍后重试", XiaomiRearTrustFaceService.formatVendorErrorMessage(1));
        assertEquals(
                XiaomiRearTrustFaceService.ENROLL_STATUS_HAS_FACES,
                XiaomiRearTrustFaceService.evaluateEnrolledArray(new int[]{101}));
        assertEquals(
                XiaomiRearTrustFaceService.ENROLL_STATUS_NO_FACES,
                XiaomiRearTrustFaceService.evaluateEnrolledArray(new int[0]));
        assertEquals(
                XiaomiRearTrustFaceService.ENROLL_STATUS_NO_FACES,
                XiaomiRearTrustFaceService.evaluateEnrolledArray(null));

        String trustSvcSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearTrustFaceService.java");
        assertTrue("TrustService wrapper must enforce same-UID Binder guard and CancellationSignal release",
                trustSvcSrc.contains("enforceSameUidCaller()") && trustSvcSrc.contains("cancelActiveSignalLocked()"));

        // 6. GarageApp isolated child-process short-circuit guard
        assertTrue(GarageApp.isPrimaryApplicationProcess("com.otrong.carcontrol.phone", "com.otrong.carcontrol.phone"));
        assertFalse("Spoofed trustservice child process com.xiaomi.subscreencenter must skip heavy GarageApp init",
                GarageApp.isPrimaryApplicationProcess("com.otrong.carcontrol.phone", "com.xiaomi.subscreencenter"));
        assertFalse(GarageApp.isPrimaryApplicationProcess("com.otrong.carcontrol.phone", "com.otrong.carcontrol.phone:ocr"));

        String garageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/GarageApp.java");
        int onCreateIdx = garageSrc.indexOf("public void onCreate()");
        int superIdx = garageSrc.indexOf("super.onCreate();", onCreateIdx);
        int guardIdx = garageSrc.indexOf("if (!isPrimaryApplicationProcess(getPackageName(), Application.getProcessName()))", superIdx);
        int heavyInitIdx = garageSrc.indexOf("prefs = getSharedPreferences(", superIdx);
        assertTrue("GarageApp.onCreate must short-circuit non-primary processes before any heavy component init",
                onCreateIdx > 0 && superIdx > onCreateIdx && guardIdx > superIdx && heavyInitIdx > guardIdx);
    }

    @Test
    public void verifiesMandatoryCommunityCreditForWuerTingfengAndManifestWiring() throws Exception {
        // 1. Prominent acknowledgment for netizen "捂耳听风" across About hub, Rear guide, and THIRD_PARTY_NOTICES.md
        assertEquals("捂耳听风", AppNotices.SPECIAL_THANKS_CONTRIBUTOR);
        assertTrue(AppNotices.SPECIAL_THANKS_TITLE.contains("捂耳听风"));
        assertTrue(AppNotices.SPECIAL_THANKS_BODY.contains("捂耳听风"));
        assertTrue(SocialFollowHub.COMBINED_SETTINGS_ROW_SUBTITLE.contains("特别鸣谢"));

        String socialSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/SocialFollowHub.java");
        assertTrue("SocialFollowHub must render buildSpecialThanksCard",
                socialSrc.contains("buildSpecialThanksCard(") && socialSrc.contains("AppNotices.SPECIAL_THANKS_TITLE"));

        String helperSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearDisplayHelper.java");
        assertTrue("Rear-screen setup & guide sheet must display community acknowledgment",
                helperSrc.contains("AppNotices.SPECIAL_THANKS_TITLE") && helperSrc.contains("AppNotices.SPECIAL_THANKS_BODY"));

        File noticesMd = new File("../../THIRD_PARTY_NOTICES.md");
        if (!noticesMd.isFile()) {
            noticesMd = new File("THIRD_PARTY_NOTICES.md");
        }
        if (noticesMd.isFile()) {
            String md = new String(Files.readAllBytes(noticesMd.toPath()), StandardCharsets.UTF_8);
            assertTrue("THIRD_PARTY_NOTICES.md must credit netizen 捂耳听风", md.contains("捂耳听风"));
        }

        // 2. AndroidManifest & build.gradle contract guards
        String manifestXml = readUtf8("src/main/AndroidManifest.xml");
        assertTrue(manifestXml.contains("<package android:name=\"com.miui.personalassistant\" />"));
        assertTrue(manifestXml.contains("<package android:name=\"com.xiaomi.trustservice\" />"));
        assertTrue(manifestXml.contains("android:name=\".XiaomiRearTrustFaceService\""));
        assertTrue(manifestXml.contains("android:process=\"com.xiaomi.subscreencenter\""));
        assertTrue(manifestXml.contains("android:name=\".XiaomiRearContentProvider\""));

        String buildGradle = readUtf8("build.gradle");
        assertTrue("AGP 8+ must enable useLegacyPackaging so PackageManager extracts libpocketrear*.so",
                buildGradle.contains("useLegacyPackaging = true"));
        assertTrue("Strip step must skip non-ELF libpocketrear*.so assets",
                buildGradle.contains("libpocketrear*.so"));

        // 3. Zero forbidden marketing terms across all new rear-screen classes
        List<String> newFiles = Arrays.asList(
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearTrustFaceService.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearFaceAuthCoordinator.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearAppCardInstaller.java",
                "src/main/java/com/otrong/carcontrol/phone/XiaomiRearContentProvider.java");
        List<String> forbidden = Arrays.asList(
                "免 Root", "免root", "零 Root", "零root", "免 Shizuku", "零 Shizuku", "com.like.linx");
        for (String rel : newFiles) {
            String src = readUtf8(rel);
            for (String bad : forbidden) {
                assertFalse(rel + " must not contain forbidden string: " + bad, src.contains(bad));
            }
        }
    }

    private static void assertNoForbiddenMamlExpressionTokens(Node node) {
        if (node == null) return;
        NamedNodeMap attrs = node.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String name = attr.getNodeName();
                String val = attr.getNodeValue();
                if (val == null) continue;
                assertFalse("Illegal `>`/`<` in MAML <" + node.getNodeName() + " " + name + "=\"" + val + "\">",
                        val.contains(">") || val.contains("<"));
                assertFalse("Illegal `&&` in MAML <" + node.getNodeName() + " " + name + "=\"" + val + "\">",
                        val.contains("&&"));
                assertFalse("Illegal `isnull(@...)` on string var in MAML <" + node.getNodeName() + " " + name + ">",
                        val.contains("isnull(@"));
            }
        }
        NodeList children = node.getChildNodes();
        if (children != null) {
            for (int i = 0; i < children.getLength(); i++) {
                assertNoForbiddenMamlExpressionTokens(children.item(i));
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
