package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure Java 8 regression tests for FB-261228-YUHM (phone-v1.1.1 / vc 250):
 * prevents main-thread NullPointerException in ActionRouter.canDispatchGenericWidget
 * (and sibling Lynk auto-lock path) when inferred-lock approach unlock evaluates a
 * non-refreshable blocked widget check whose resolved action/target is null.
 */
public final class GenericAutoLockNullTargetRegressionTest {

    private static BrandAdapter.Target sampleTarget(BrandConfig.Brand brand,
                                                    int cardId,
                                                    String slot,
                                                    ControlDirection direction) {
        return new BrandAdapter.Target(
                brand,
                cardId,
                7L,
                slot,
                "fp_lock_1",
                "车锁",
                direction == ControlDirection.UNLOCK ? "已锁" : "未锁",
                direction,
                null,
                0L);
    }

    @Test
    public void blocksNullActionOrTargetEvenWhenInferredUnlockOverrideIsActive() {
        // Exact FB-261228-YUHM scenario: STATEFUL_SINGLE brand (e.g. YIPAI) returns
        // GenericLockCheck.blocked(reason, needsRefresh=false, separateButtons=false)
        // with action=null, target=null, direction=null while inferredOverride=true.
        GalaxyWidgets.GenericLockCheck blockedCheck = GalaxyWidgets.GenericLockCheck.blocked(
                "官方卡片的车锁按钮当前不可用", false, false);
        assertFalse(blockedCheck.needsRefresh());
        assertFalse(blockedCheck.separateButtons());

        String blocked = ActionRouter.validateStatefulAutoLockTarget(
                blockedCheck.action(),
                blockedCheck.target(),
                blockedCheck.direction(),
                ControlDirection.UNLOCK,
                true,
                blockedCheck.reason(),
                "车锁按钮不可用",
                "车锁方向或距离证据已变化");
        assertEquals("官方卡片的车锁按钮当前不可用", blocked);

        // Empty checkReason falls back to missingTargetFallback rather than directionMismatchFallback.
        assertEquals("车锁按钮不可用", ActionRouter.validateStatefulAutoLockTarget(
                null,
                null,
                null,
                ControlDirection.UNLOCK,
                true,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));

        // Partially null (action non-null & target null, or action null & target non-null) is also blocked.
        BrandAdapter.Target validTarget = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 42, "llButton1", ControlDirection.UNLOCK);
        assertEquals("官方卡片的车锁按钮当前不可用", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                null,
                ControlDirection.UNLOCK,
                ControlDirection.UNLOCK,
                true,
                "官方卡片的车锁按钮当前不可用",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));
        assertEquals("领克小组件车锁按钮不可用", ActionRouter.validateStatefulAutoLockTarget(
                null,
                validTarget,
                ControlDirection.UNLOCK,
                ControlDirection.UNLOCK,
                true,
                "",
                "领克小组件车锁按钮不可用",
                "车锁方向或本车距离证据已变化"));
    }

    @Test
    public void preservesLegitimateInferredStaleUnlockOnlyForResolvedNonNullToggleDirection() {
        BrandAdapter.Target staleUnlockedCardTarget = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 42, "llButton1", ControlDirection.LOCK);

        // Stale pre-departure card still facing LOCK ("点击上锁") must be allowed when inferredOverride=true.
        assertEquals("", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                staleUnlockedCardTarget,
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                true,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));

        // Without inferredOverride, opposite direction is blocked.
        assertEquals("车锁方向或距离证据已变化", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                staleUnlockedCardTarget,
                ControlDirection.LOCK,
                ControlDirection.UNLOCK,
                false,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));

        // Unknown / contradictory toggle direction (checkDirection == null, e.g. Lynk LockReading.UNKNOWN)
        // must remain blocked even when inferredOverride=true.
        assertEquals("领克小组件车锁方向未核对", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LYNK_UNLOCK,
                staleUnlockedCardTarget,
                null,
                ControlDirection.UNLOCK,
                true,
                "领克小组件车锁方向未核对",
                "领克小组件车锁按钮不可用",
                "车锁方向或本车距离证据已变化"));

        // Normal matching LOCK and UNLOCK pass cleanly.
        BrandAdapter.Target lockedCardTarget = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 42, "llButton1", ControlDirection.UNLOCK);
        assertEquals("", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                lockedCardTarget,
                ControlDirection.UNLOCK,
                ControlDirection.UNLOCK,
                false,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));
        assertEquals("", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                staleUnlockedCardTarget,
                ControlDirection.LOCK,
                ControlDirection.LOCK,
                false,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));

        // Invalid or null requestedDirection is rejected upfront.
        assertEquals("不支持的车控方向", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                lockedCardTarget,
                ControlDirection.UNLOCK,
                null,
                true,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));
        assertEquals("不支持的车控方向", ActionRouter.validateStatefulAutoLockTarget(
                CarAction.LOCK,
                lockedCardTarget,
                ControlDirection.OPEN,
                ControlDirection.OPEN,
                false,
                "",
                "车锁按钮不可用",
                "车锁方向或距离证据已变化"));
    }

    @Test
    public void separateButtonValidationAndDefensiveProximityTargetMatcherNeverThrowOnNull() {
        BrandAdapter.Target unlockTarget = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 77, "btn_unlock", ControlDirection.UNLOCK);
        BrandAdapter.Target otherSlotTarget = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 77, "btn_lock", ControlDirection.LOCK);

        assertEquals("官方卡片的解锁按钮当前不可用", ActionRouter.validateSeparateAutoLockTarget(
                null, null, ControlDirection.UNLOCK, "官方卡片的解锁按钮当前不可用", "车锁按钮不可用"));
        assertEquals("车锁按钮不可用", ActionRouter.validateSeparateAutoLockTarget(
                CarAction.UNLOCK, null, ControlDirection.UNLOCK, "", "车锁按钮不可用"));
        assertEquals("不支持的车控方向", ActionRouter.validateSeparateAutoLockTarget(
                CarAction.UNLOCK, unlockTarget, null, "", "车锁按钮不可用"));
        assertEquals("", ActionRouter.validateSeparateAutoLockTarget(
                CarAction.UNLOCK, unlockTarget, ControlDirection.UNLOCK, "", "车锁按钮不可用"));

        // Exact defensive guard for canDispatchGenericWidget / canDispatchLynkWidget (formerly k5.equals NPE):
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                null, null, ControlDirection.UNLOCK, true, false, null, null, null));
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, null, ControlDirection.UNLOCK, true, false, CarAction.LOCK, unlockTarget, ControlDirection.UNLOCK));
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, unlockTarget, ControlDirection.UNLOCK, true, false, CarAction.LOCK, null, ControlDirection.UNLOCK));
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, unlockTarget, null, true, false, CarAction.LOCK, unlockTarget, ControlDirection.UNLOCK));
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, unlockTarget, ControlDirection.UNLOCK, true, false, CarAction.LOCK, unlockTarget, null));

        // Valid stale UNLOCK override with non-null liveDirection=LOCK matches when target & action match.
        BrandAdapter.Target sameToggleStaleLock = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 77, "btn_unlock", ControlDirection.UNLOCK);
        assertTrue(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, unlockTarget, ControlDirection.UNLOCK, true, false,
                CarAction.LOCK, sameToggleStaleLock, ControlDirection.LOCK));
        // Stale override never applies to LOCK direction.
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.LOCK, unlockTarget, ControlDirection.LOCK, true, false,
                CarAction.LOCK, sameToggleStaleLock, ControlDirection.UNLOCK));
        // Separate buttons match by action & target identity.
        assertTrue(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.UNLOCK, unlockTarget, ControlDirection.UNLOCK, false, true,
                CarAction.UNLOCK, sameToggleStaleLock, null));
        assertFalse(ActionRouter.matchesDispatchedProximityWidgetTarget(
                CarAction.UNLOCK, unlockTarget, ControlDirection.UNLOCK, false, true,
                CarAction.UNLOCK, otherSlotTarget, ControlDirection.LOCK));
    }

    @Test
    public void authorizedTargetPartsAndWearNullTargetFallbacksRemainDefensive() {
        BrandAdapter.Target target = sampleTarget(
                BrandConfig.Brand.EXTERNAL, 12, "llButton1", ControlDirection.UNLOCK);
        assertFalse(ActionRouter.hasValidAuthorizedTargetParts(null, CarAction.LOCK, target));
        assertFalse(ActionRouter.hasValidAuthorizedTargetParts("GENERIC_PROXIMITY", null, target));
        assertFalse(ActionRouter.hasValidAuthorizedTargetParts("GENERIC_PROXIMITY", CarAction.LOCK, null));
        assertTrue(ActionRouter.hasValidAuthorizedTargetParts("GENERIC_PROXIMITY", CarAction.LOCK, target));

        // Control with null target and empty blockedReason must still produce a non-empty wear block message.
        BrandAdapter.Control malformedEmptyControl = new BrandAdapter.Control(null, "");
        assertEquals("请在手机核对东风奕派小组件配置", ActionRouter.resolveWearBlockedReason(
                malformedEmptyControl, "请在手机核对东风奕派小组件配置", "", true));
        assertEquals("请在手机核对东风奕派小组件配置", ActionRouter.resolveWearBlockedReason(
                malformedEmptyControl, "请在手机核对东风奕派小组件配置", "", false));
    }

    @Test
    public void sourceGuardsConfirmNullSafeAutoLockAndProximityDispatchWiring() throws IOException {
        File mainDir = resolvePhoneMainDir();
        String routerSrc = readUtf8Java8(new File(mainDir, "ActionRouter.java")).replace("\r\n", "\n");

        // No raw authorized.target().equals(...) calls remain in canDispatchLynkWidget / canDispatchGenericWidget.
        assertFalse("Expected null-safe Objects.equals via matchesDispatchedProximityWidgetTarget instead of authorized.target().equals",
                routerSrc.contains("authorized.target().equals("));

        assertTrue(routerSrc.contains("hasValidAuthorizedTargetParts(authorized.entry(), authorized.action(), authorized.target())"));
        assertTrue(routerSrc.contains("validateStatefulAutoLockTarget("));
        assertTrue(routerSrc.contains("validateSeparateAutoLockTarget("));
        assertTrue(routerSrc.contains("matchesDispatchedProximityWidgetTarget("));
        assertTrue(routerSrc.contains("recordAuthorizedDispatch(authorized,"));
    }

    private static File resolvePhoneMainDir() {
        File cursor = new File("").getAbsoluteFile();
        while (cursor != null) {
            File candidate = new File(cursor, "android/app/src/main/java/com/otrong/carcontrol/phone");
            if (candidate.isDirectory()) return candidate;
            File direct = new File(cursor, "src/main/java/com/otrong/carcontrol/phone");
            if (direct.isDirectory()) return direct;
            cursor = cursor.getParentFile();
        }
        throw new IllegalStateException("Cannot locate phone main source directory");
    }

    private static String readUtf8Java8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        FileInputStream in = new FileInputStream(file);
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
