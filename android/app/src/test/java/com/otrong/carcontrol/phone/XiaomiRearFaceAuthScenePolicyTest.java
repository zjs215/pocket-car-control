package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 unit and static source-guard tests for Xiaomi rear-screen face-recognition trigger
 * scenes ({@code OFF} / {@code LOCKED_ONLY} / {@code ALWAYS}), legacy preference migration,
 * progressive-disclosure folding, and copy refinement.
 */
public final class XiaomiRearFaceAuthScenePolicyTest {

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
    public void rearFaceAuthSceneSupportsThreeModesPersistenceAndLegacyMigration() {
        XiaomiRearEnhancementPolicy.RearFaceAuthScene[] scenes =
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.values();
        assertEquals(3, scenes.length);
        assertEquals("关闭", XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF.label);
        assertEquals("仅锁屏", XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY.label);
        assertEquals("始终验证", XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS.label);

        assertFalse(XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF.isEnabled());
        assertTrue(XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY.isEnabled());
        assertTrue(XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS.isEnabled());

        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.fromId("off"));
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.fromId("disabled"));
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.fromId("locked_only"));
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.fromId("always"));
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.fromId("all"));

        // Fresh default: LOCKED_ONLY + HIGH_RISK_FACE
        SharedPreferences freshPrefs = createInMemoryPrefs();
        XiaomiRearEnhancementPolicy.EnhancementOptions def =
                XiaomiRearEnhancementPolicy.loadOptions(freshPrefs);
        assertTrue(def.isAtDefault());
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY, def.faceAuthScene());
        assertEquals(XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE, def.lockAuthMode());

        // Legacy migration: old DIRECT_NO_FACE without KEY_FACE_AUTH_SCENE maps cleanly to OFF
        SharedPreferences legacyNoFace = createInMemoryPrefs();
        legacyNoFace.edit()
                .putString(XiaomiRearEnhancementPolicy.KEY_LOCK_AUTH_MODE, "direct_no_face")
                .apply();
        XiaomiRearEnhancementPolicy.EnhancementOptions migratedOff =
                XiaomiRearEnhancementPolicy.loadOptions(legacyNoFace);
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF, migratedOff.faceAuthScene());

        // Switching from OFF to ALWAYS normalizes action scope back to HIGH_RISK_FACE
        XiaomiRearEnhancementPolicy.saveFaceAuthScene(
                legacyNoFace, XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS);
        XiaomiRearEnhancementPolicy.EnhancementOptions switchedAlways =
                XiaomiRearEnhancementPolicy.loadOptions(legacyNoFace);
        assertEquals(XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS, switchedAlways.faceAuthScene());
        assertEquals(XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE, switchedAlways.lockAuthMode());

        // Active action scopes expose clean 2-option toggle (high-risk vs. all actions)
        XiaomiRearEnhancementPolicy.RearLockAuthMode[] activeScopes =
                XiaomiRearEnhancementPolicy.RearLockAuthMode.activeActionScopes();
        assertEquals(2, activeScopes.length);
        assertEquals("仅高风险动作", activeScopes[0].label);
        assertEquals("全部控车动作", activeScopes[1].label);
        assertEquals(XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE.nextActiveScope());
        assertEquals(XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE.nextActiveScope());
    }

    @Test
    public void evaluatesFaceAuthMatrixAcrossOffLockedOnlyAndAlwaysWhenMainScreenIsUnlockedOrLocked() {
        // 1. OFF: never triggers face recognition regardless of lock state or action risk
        assertFalse(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                false, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertFalse(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                true, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));

        // 2. LOCKED_ONLY: unlocked main screen skips face scan; locked + allowWhileLocked triggers per scope
        assertFalse(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                false, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertFalse(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                true, false,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                true, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertFalse(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                true, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));

        // 3. ALWAYS: triggers face recognition even when main screen is unlocked (deviceLocked=false)
        //    and even if allowWhileLocked=false!
        assertTrue(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                false, false,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
        assertTrue(XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                false, true,
                XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                BrandConfig.GALAXY, CarAction.TRUNK, null));
        assertFalse("ALWAYS + HIGH_RISK_FACE still lets low-risk LOCK pass without face scan",
                XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                        false, true,
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                        BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));
        assertTrue("ALWAYS + ALL_ACTIONS_FACE gates every rear control action even while unlocked",
                XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                        false, false,
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                        BrandConfig.GALAXY, CarAction.LOCK, ControlDirection.LOCK));
        assertTrue("ALWAYS + ALL_ACTIONS_FACE gates climate/find while unlocked",
                XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                        false, true,
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                        BrandConfig.GALAXY, CarAction.CLIMATE, null));
        assertTrue("ALWAYS also enforces face auth while locked when allowWhileLocked=true",
                XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                        true, true,
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                        BrandConfig.GALAXY, CarAction.FIND, null));
        assertFalse("While locked with allowWhileLocked=false, outer lock guard blocks before camera",
                XiaomiRearEnhancementPolicy.requiresRearFaceAuth(
                        true, false,
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                        BrandConfig.GALAXY, CarAction.UNLOCK, ControlDirection.UNLOCK));
    }

    @Test
    public void formatsConciseStatusHintsSummaryChipsAndEnforcesProgressiveDisclosureInUi() throws Exception {
        assertEquals("已关闭 · 按点击防误触规则直接控车",
                XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                        true));
        assertEquals("需开启「锁屏直接控车」后生效 · 主屏解锁免验证",
                XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                        false));
        assertEquals("仅主屏锁定时验证 · 解锁/尾门/车窗/启动需验证",
                XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE,
                        true));
        assertEquals("主屏解锁与锁屏均生效 · 所有控车按键均需验证",
                XiaomiRearEnhancementPolicy.formatFaceAuthStatusHint(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE,
                        true));

        assertEquals("面部识别 关闭",
                XiaomiRearEnhancementPolicy.formatFaceAuthSummaryChip(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.OFF,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE));
        assertEquals("面部识别 仅锁屏(高风险)",
                XiaomiRearEnhancementPolicy.formatFaceAuthSummaryChip(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.LOCKED_ONLY,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.HIGH_RISK_FACE));
        assertEquals("面部识别 始终(全部)",
                XiaomiRearEnhancementPolicy.formatFaceAuthSummaryChip(
                        XiaomiRearEnhancementPolicy.RearFaceAuthScene.ALWAYS,
                        XiaomiRearEnhancementPolicy.RearLockAuthMode.ALL_ACTIONS_FACE));

        // Static MIUIX progressive-disclosure & copy hygiene guards
        String stageSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearStagePageView.java");
        String studioSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/WearDialStudioDialog.java");
        String ctrlSrc = readUtf8("src/main/java/com/otrong/carcontrol/phone/XiaomiRearCardController.java");

        assertTrue("Controller must evaluate requiresRearFaceAuth with faceAuthScene",
                ctrlSrc.contains("XiaomiRearEnhancementPolicy.requiresRearFaceAuth(")
                        && ctrlSrc.contains("enhOpts.faceAuthScene()"));
        assertTrue("StagePageView must render segmentedTabBar for 背屏面部识别 and fold sub-row via View.GONE when OFF",
                stageSrc.contains("\"背屏面部识别\"")
                        && stageSrc.contains("ui.segmentedTabBar(")
                        && stageSrc.contains("enhOpts.faceAuthScene().isEnabled() ? View.VISIBLE : View.GONE"));
        assertFalse("StagePageView must no longer hide face auth options behind allowWhileLocked",
                stageSrc.contains("lockFaceAuthRow.setVisibility(cfg.allowWhileLocked()"));

        assertTrue("WearDialStudioDialog must render 背屏面部识别 3-scene pills and fold scope box when OFF",
                studioSrc.contains("\"背屏面部识别\"")
                        && studioSrc.contains("draftRearFaceAuthScene.isEnabled() ? View.VISIBLE : View.GONE"));
        assertFalse("WearDialStudioDialog must no longer hide face auth options behind draftRearAllowLocked",
                studioSrc.contains("rearLockAuthBox.setVisibility(draftRearAllowLocked"));

        // Ensure clunky legacy phrases are retired across UI files
        for (String uiSrc : Arrays.asList(stageSrc, studioSrc)) {
            assertFalse(uiSrc.contains("锁屏后置镜头人脸鉴权档位"));
            assertFalse(uiSrc.contains("免刷脸直控"));
            assertFalse(uiSrc.contains("支持后置镜头刷脸鉴权"));
        }
    }
}
