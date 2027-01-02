package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MVP Batch 2 + Shizuku Virtual-Display Unification: Brand x Action lockscreen expectation labels
 * dynamically reflecting Shizuku temporary-display readiness, dual-subject (Pocket Car Control +
 * Official OEM App) ROM permission diagnostics with in-place {@link ShizukuPermissionHealer}
 * one-tap repair, one-tap lockscreen Quick Tile onboarding, Shizuku temporary-display live check,
 * and a 15-second zero-control lockscreen relay fallback self-test sandbox (Dry-Run).
 *
 * <p>Safety Redline: Dry-Run and temporary-display check modes are physically isolated from
 * {@link GalaxyWidgets} and {@link ActionRouter} control dispatch—they can NEVER click any widget
 * button or transmit any vehicle command.
 */
final class LockscreenExpectationAndSelfTest {
    static final String EXTRA_DRY_RUN = "com.otrong.carcontrol.phone.EXTRA_DRY_RUN";
    static final String EXTRA_DRY_RUN_SESSION_ID = "com.otrong.carcontrol.phone.EXTRA_DRY_RUN_SESSION_ID";

    static final int XIAOMI_OP_SHOW_WHEN_LOCKED = 10020;
    static final int XIAOMI_OP_BACKGROUND_START_ACTIVITY = 10021;

    static final long DRY_RUN_WAIT_LOCK_TIMEOUT_MS = 8_000L;
    static final long DRY_RUN_POST_LOCK_SETTLE_MS = 1_500L;
    static final long DRY_RUN_RELAY_PROBE_TIMEOUT_MS = 4_500L;

    enum BehaviorTier {
        SILENT_BACKGROUND("锁屏直控", "后台广播直达，息屏锁屏无需解锁（需保持官方 App 后台运行）"),
        RELAY_UNLOCK("需解锁接力", "受 Android 锁屏限制，锁屏触发后挂入短效队列，解锁后单次自动拉起官方 App 发包"),
        OFFICIAL_APP_CONFIRM("需官方二次确认", "官方安全机制要求拉起官方 App 二次确认，锁屏触发后需解锁手机确认"),
        HARMONY_NEXT_CONTAINER("容器受限", "纯血鸿蒙卓易通/出境易容器未提供 Android 桌面小组件宿主，小组件链路不可用");

        final String badge;
        final String description;

        BehaviorTier(String badge, String description) {
            this.badge = badge;
            this.description = description;
        }
    }

    enum ProbeTriState {
        GRANTED,
        DENIED,
        UNKNOWN_NEED_DRY_RUN
    }

    /** Controls whether tapping a subject health card stays in-place after Shizuku heal or falls back to system Settings. */
    enum HealFlowDecision {
        STAY_HEALED_IN_PLACE,
        STAY_COLOROS_FIREWALL_BLOCKED,
        FALLBACK_OPEN_SYSTEM_SETTINGS
    }

    enum DryRunPhase {
        IDLE,
        WAITING_FOR_USER_LOCK,
        PROBING_LOCKSCREEN_RELAY,
        FINISHED
    }

    enum DryRunOutcome {
        NONE("", ""),
        PASSED_FULL_CHAIN(
                "自测通过 · 锁屏亮屏与解锁接力已打通",
                "息屏状态下已成功唤醒解锁界面并取得接力前台令牌。日常配合手环/手表蓝牙解锁或人脸识别即可顺畅续跑（本次为零控车演练，未发送任何车控指令）。"),
        PASSED_WAKE_ONLY(
                "锁屏唤醒已打通 · 未完成解锁",
                "后台弹出界面与锁屏显示权限已正常工作（刚才未完成密码/生物识别解锁）。日常解锁手机后即可自动单次续跑（本次未发送任何车控指令）。"),
        BLOCKED_BY_ROM_BG_START(
                "自测检出拦截 · 后台弹出界面或锁屏显示受阻",
                "手机锁屏后发起了唤醒测试，但系统拦截了锁屏界面弹出（未在 4.5 秒内进入中继页）。请点击下方按钮开启「后台弹出界面」与「锁屏显示」权限后重测。"),
        NOT_LOCKED_TIMEOUT(
                "未检测到手机锁屏",
                "8 秒内未检测到系统锁屏状态（Keyguard 未上锁）。请点击重新自测并在提示后立即按电源键锁屏（请勿停留在免锁屏常亮模式）。");

        final String title;
        final String detail;

        DryRunOutcome(String title, String detail) {
            this.title = title;
            this.detail = detail;
        }

        boolean isPassed() {
            return this == PASSED_FULL_CHAIN || this == PASSED_WAKE_ONLY;
        }
    }

    record DualSubjectHealth(
            VendorKeepAlive.RomFamily rom,
            boolean harmonyNextContainer,
            boolean overlayGranted,
            boolean pocketBatteryExempt,
            ProbeTriState xiaomiBgStartState,
            ProbeTriState xiaomiLockscreenShowState,
            boolean colorOsHideRecentsConflict,
            String officialAppName,
            String officialPackageName,
            boolean officialBatteryRestricted) {

        String pocketSummaryLine() {
            List<String> parts = new ArrayList<>();
            parts.add(overlayGranted ? "悬浮窗已开启" : "悬浮窗未开启（必开）");
            parts.add(pocketBatteryExempt ? "省电无限制已开启" : "省电受限（建议无限制）");
            if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
                if (xiaomiBgStartState == ProbeTriState.DENIED) {
                    parts.add("后台弹出界面未开启（必开）");
                } else if (xiaomiBgStartState == ProbeTriState.GRANTED) {
                    parts.add("后台弹出界面已允许");
                } else {
                    parts.add("后台弹出/锁屏显示建议用下方 15 秒自测核验");
                }
                if (xiaomiLockscreenShowState == ProbeTriState.DENIED) {
                    parts.add("锁屏显示未开启");
                }
            } else if (rom.requiresVendorChecklist()) {
                parts.add("厂商「后台弹出界面/自启动」请用下方 15 秒自测实锤核验");
            }
            if (colorOsHideRecentsConflict) {
                parts.add("ColorOS 已开隐藏最近任务（无法锁定后台，建议关闭）");
            }
            return String.join(" · ", parts);
        }

        String officialAppSummaryLine() {
            String name = (officialAppName == null || officialAppName.isBlank()) ? "官方车控 App" : officialAppName.trim();
            String battery = officialBatteryRestricted
                    ? "省电策略受限（锁屏极易发包失败，请设为无限制）"
                    : "Android 电池优化已豁免或未受限";
            String vendorExtra = switch (rom) {
                case XIAOMI_HYPEROS -> "请同时确认「" + name + "」已开启自启动与锁屏联网";
                case VIVO_ORIGINOS -> "请同时确认「" + name + "」已开启自启动与允许后台高耗电";
                case COLOROS -> "请同时确认「" + name + "」已开启自启动与完全允许后台行为";
                case HONOR_MAGICOS, HUAWEI_EMUI -> "请同时在应用启动管理为「" + name + "」开启自启动与关联启动";
                case GENERIC -> "请保持「" + name + "」已登录并允许后台联网";
            };
            return battery + " · " + vendorExtra;
        }
    }

    /** Pure deterministic state machine for Dry-Run self-test lifecycle verification. */
    static final class DryRunSession {
        final long sessionId;
        private DryRunPhase phase = DryRunPhase.IDLE;
        private DryRunOutcome outcome = DryRunOutcome.NONE;
        private boolean relayCreatedOnLockscreen;

        DryRunSession(long sessionId) {
            this.sessionId = sessionId;
        }

        synchronized void startWaitingForLock() {
            phase = DryRunPhase.WAITING_FOR_USER_LOCK;
            outcome = DryRunOutcome.NONE;
            relayCreatedOnLockscreen = false;
        }

        synchronized boolean onLockDetectedBeginProbe() {
            if (phase != DryRunPhase.WAITING_FOR_USER_LOCK) return false;
            phase = DryRunPhase.PROBING_LOCKSCREEN_RELAY;
            return true;
        }

        synchronized boolean onWaitLockTimeout() {
            if (phase != DryRunPhase.WAITING_FOR_USER_LOCK) return false;
            phase = DryRunPhase.FINISHED;
            outcome = DryRunOutcome.NOT_LOCKED_TIMEOUT;
            return true;
        }

        synchronized boolean onRelayCreated(long incomingSessionId) {
            if (incomingSessionId != sessionId || phase != DryRunPhase.PROBING_LOCKSCREEN_RELAY) {
                return false;
            }
            relayCreatedOnLockscreen = true;
            return true;
        }

        synchronized boolean onRelayUnlocked(long incomingSessionId) {
            if (incomingSessionId != sessionId || phase == DryRunPhase.FINISHED || phase == DryRunPhase.IDLE) {
                return false;
            }
            phase = DryRunPhase.FINISHED;
            outcome = DryRunOutcome.PASSED_FULL_CHAIN;
            return true;
        }

        synchronized boolean onRelayCancelledOrTimedOut(long incomingSessionId) {
            if (incomingSessionId != sessionId || phase != DryRunPhase.PROBING_LOCKSCREEN_RELAY) {
                return false;
            }
            phase = DryRunPhase.FINISHED;
            outcome = relayCreatedOnLockscreen
                    ? DryRunOutcome.PASSED_WAKE_ONLY
                    : DryRunOutcome.BLOCKED_BY_ROM_BG_START;
            return true;
        }

        synchronized boolean onProbeLaunchWatchdogTimeout() {
            if (phase != DryRunPhase.PROBING_LOCKSCREEN_RELAY) return false;
            if (relayCreatedOnLockscreen) {
                // Relay already reached lockscreen; wait for unlock/cancel callback or 12s relay timeout.
                return false;
            }
            phase = DryRunPhase.FINISHED;
            outcome = DryRunOutcome.BLOCKED_BY_ROM_BG_START;
            return true;
        }

        synchronized DryRunPhase phase() { return phase; }
        synchronized DryRunOutcome outcome() { return outcome; }
        synchronized boolean relayCreatedOnLockscreen() { return relayCreatedOnLockscreen; }
    }

    private static volatile Handler mainHandler;

    private static Handler mainHandler() {
        Handler h = mainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            mainHandler = h;
        }
        return h;
    }
    private static long nextSessionSeq = 1L;
    private static volatile DryRunSession activeDryRun;
    private static volatile Runnable activeUiObserver;

    private LockscreenExpectationAndSelfTest() {}

    static String actionDisplayLabel(CarAction action, boolean twoWheel) {
        if (action == null) return "车控";
        if (twoWheel) {
            if (action == CarAction.ENGINE) return "电驱启停";
            if (action == CarAction.TRUNK) return "开座桶";
        }
        return action.label;
    }

    static boolean isHarmonyNextContainer() {
        return isHarmonyNextContainer(Build.MANUFACTURER, Build.BRAND, Build.DISPLAY);
    }

    static boolean isHarmonyNextContainer(String manufacturer, String brand, String display) {
        return containsContainerToken(manufacturer)
                || containsContainerToken(brand)
                || containsContainerToken(display);
    }

    private static boolean containsContainerToken(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return lower.contains("droitong")
                || lower.contains("zhuoyitong")
                || lower.contains("chujingyi");
    }

    static boolean isPocketSubjectHealthy(DualSubjectHealth health) {
        return health != null
                && health.overlayGranted()
                && health.pocketBatteryExempt()
                && health.xiaomiBgStartState() != ProbeTriState.DENIED
                && health.xiaomiLockscreenShowState() != ProbeTriState.DENIED
                && !health.colorOsHideRecentsConflict();
    }

    static boolean isOfficialSubjectHealthy(DualSubjectHealth health) {
        return health != null && !health.officialBatteryRestricted();
    }

    static String resolveSubjectActionLabel(boolean healthy, boolean shizukuReady, boolean isHost) {
        if (healthy) return "核对 ›";
        if (shizukuReady) return "一键修复 ›";
        return isHost ? "去开启 ›" : "去配置 ›";
    }

    static HealFlowDecision evaluatePostHealFlow(boolean healthyBefore,
                                                 boolean healthyAfter,
                                                 ShizukuPermissionHealer.HealOutcome outcome) {
        if (healthyBefore || outcome == null || !outcome.attempted()) {
            return HealFlowDecision.FALLBACK_OPEN_SYSTEM_SETTINGS;
        }
        if (healthyAfter) {
            return HealFlowDecision.STAY_HEALED_IN_PLACE;
        }
        if (outcome.colorOsFirewallBlocked()) {
            return HealFlowDecision.STAY_COLOROS_FIREWALL_BLOCKED;
        }
        return HealFlowDecision.FALLBACK_OPEN_SYSTEM_SETTINGS;
    }

    static BehaviorTier resolveActionTier(BrandConfig brand, CarAction action, ControlDirection direction) {
        return resolveActionTier(brand, action, direction, isHarmonyNextContainer());
    }

    static BehaviorTier resolveActionTier(BrandConfig brand,
                                          CarAction action,
                                          ControlDirection direction,
                                          boolean harmonyNextContainer) {
        if (harmonyNextContainer) {
            return BehaviorTier.HARMONY_NEXT_CONTAINER;
        }
        if (brand == null) {
            return BehaviorTier.SILENT_BACKGROUND;
        }
        ForegroundLaunchPolicy.ExecutionDecision decision =
                ForegroundLaunchPolicy.resolveExecution(brand, action, direction, true);
        if (decision.officialAppConfirm()) {
            return BehaviorTier.OFFICIAL_APP_CONFIRM;
        }
        if (decision.declaredForeground()) {
            return BehaviorTier.RELAY_UNLOCK;
        }
        return BehaviorTier.SILENT_BACKGROUND;
    }

    static BehaviorTier resolveActionTier(String brandId,
                                          boolean brandGlobalForeground,
                                          Set<CarAction> foregroundLaunchActions,
                                          CarAction action,
                                          ControlDirection direction,
                                          boolean harmonyNextContainer) {
        if (harmonyNextContainer) {
            return BehaviorTier.HARMONY_NEXT_CONTAINER;
        }
        if (ForegroundLaunchPolicy.requiresOfficialAppManualConfirm(brandId, action, direction)) {
            return BehaviorTier.OFFICIAL_APP_CONFIRM;
        }
        if (brandGlobalForeground
                || (action != null && foregroundLaunchActions != null && foregroundLaunchActions.contains(action))) {
            return BehaviorTier.RELAY_UNLOCK;
        }
        return BehaviorTier.SILENT_BACKGROUND;
    }

    static boolean shouldShowActionTierBadges(BrandConfig brand, boolean harmonyNextContainer) {
        if (harmonyNextContainer || brand == null) return harmonyNextContainer;
        if ("XIAOMI".equals(brand.id)) return true;
        return brand.controls != null
                && (brand.controls.foregroundLaunch() || brand.controls.hasActionLevelForegroundRules());
    }

    /**
     * Suppresses repetitive per-row {@code · 需解锁接力} suffixes in the confirmation matrix when
     * every action on the brand uniformly shares the same global foreground-launch relay rule
     * (represented once by the matrix top status banner instead), while preserving per-row badges
     * on mixed-tier brands (such as Xiaomi or fine-grained {@code foregroundLaunchActions}).
     */
    static String decorateMatrixRowLabel(BrandConfig brand,
                                         CarAction action,
                                         BrandAdapter.Target target,
                                         String baseLabel,
                                         boolean harmonyNextContainer) {
        if (harmonyNextContainer || brand == null) {
            return baseLabel;
        }
        if ("XIAOMI".equals(brand.id)
                || (brand.controls != null && !brand.controls.foregroundLaunch()
                        && brand.controls.hasActionLevelForegroundRules())) {
            return decorateConfirmationActionLabel(brand, action, target, baseLabel, false);
        }
        return baseLabel;
    }

    static String compactEntrySummary(BrandConfig brand) {
        if (isHarmonyNextContainer()) {
            return "当前容器环境暂不支持桌面小组件宿主";
        }
        if (brand != null && brand.controls != null && brand.controls.foregroundLaunch()) {
            return "核对双端后台权限，或进行 15 秒零控车息屏唤醒演练";
        }
        return "查看各动作锁屏直控预期与 15 秒息屏唤醒自测";
    }

    static String compactEntrySummary(BrandConfig brand,
                                      boolean shizukuJumpEnabled,
                                      ShizukuJump.PrereqSnapshot shizuku) {
        if (isHarmonyNextContainer()) {
            return "当前容器环境暂不支持桌面小组件宿主";
        }
        if (brand != null
                && !"TAILG".equals(brand.id)
                && ForegroundLaunchPolicy.brandRequiresForegroundJump(brand)
                && shizukuJumpEnabled
                && shizuku != null
                && shizuku.isReady()) {
            return "Shizuku 临时屏息屏直控已生效 · 一键核验或修复双端后台权限";
        }
        return compactEntrySummary(brand);
    }

    static String decorateConfirmationActionLabel(BrandConfig brand,
                                                  CarAction action,
                                                  BrandAdapter.Target target,
                                                  String baseLabel,
                                                  boolean harmonyNextContainer) {
        if (!shouldShowActionTierBadges(brand, harmonyNextContainer)) {
            return baseLabel;
        }
        ControlDirection dir = target == null ? null : target.direction();
        // On Xiaomi single lock slot, clarify mixed behavior explicitly when showing LOCK row
        if (!harmonyNextContainer && "XIAOMI".equals(brand.id) && action == CarAction.LOCK && dir != ControlDirection.UNLOCK) {
            return baseLabel + "（闭锁直控 / 解锁需官方确认）";
        }
        BehaviorTier tier = resolveActionTier(brand, action, dir, harmonyNextContainer);
        return baseLabel + " · " + tier.badge;
    }

    static String brandCenterConditionCopy(BrandPack pack) {
        return brandCenterConditionCopy(pack, isHarmonyNextContainer());
    }

    static String brandCenterConditionCopy(BrandPack pack, boolean harmonyNextContainer) {
        if (harmonyNextContainer) {
            return BehaviorTier.HARMONY_NEXT_CONTAINER.description;
        }
        if (pack == null) return "";
        if ("XIAOMI".equals(pack.id())) {
            return "车门解锁：需官方二次确认（拉起小米汽车 App）；闭锁、空调、除霜、寻车等其余动作：锁屏直控";
        }
        if ("TAILG".equals(pack.id())) {
            return "电源、车锁、寻车均会拉起台铃智能透明确认弹窗（约 5 秒超时），需在主屏手动点击确认；不支持 Shizuku 虚拟屏静默代点";
        }
        LiAuto.Profile controls = pack.controls();
        if (controls == null) return "";
        if (controls.foregroundLaunch()) {
            return ForegroundLaunchPolicy.CONFIRM_CONDITION_COPY;
        }
        if (controls.hasActionLevelForegroundRules()) {
            List<String> relayLabels = new ArrayList<>();
            boolean twoWheel = pack.vehicleType() == VehicleType.TWO_WHEEL;
            for (CarAction act : controls.foregroundLaunchActions()) {
                relayLabels.add(actionDisplayLabel(act, twoWheel));
            }
            return "部分动作需解锁接力（" + String.join("、", relayLabels) + "需拉起" + pack.name()
                    + "执行）；其余动作支持锁屏直控";
        }
        return "";
    }

    static String buildBrandActionMatrixSummary(BrandConfig brand,
                                                Map<CarAction, BrandAdapter.Control> resolved,
                                                boolean harmonyNextContainer) {
        return buildBrandActionMatrixSummary(brand, resolved, harmonyNextContainer, false, null, true);
    }

    static String buildBrandActionMatrixSummary(BrandConfig brand,
                                                Map<CarAction, BrandAdapter.Control> resolved,
                                                boolean harmonyNextContainer,
                                                boolean shizukuJumpEnabled,
                                                ShizukuJump.PrereqSnapshot shizuku,
                                                boolean foregroundFallbackEnabled) {
        if (harmonyNextContainer) {
            return "当前环境：" + BehaviorTier.HARMONY_NEXT_CONTAINER.description;
        }
        if (brand == null) return "";
        if ("XIAOMI".equals(brand.id)) {
            return "锁屏预期（按动作）：车门解锁 → 需官方二次确认（锁屏自动入队唤醒）；闭锁、空调、寻车及备厢双击 → 锁屏直控。";
        }
        if ("TAILG".equals(brand.id)) {
            return "锁屏预期（" + brand.name + "）：全部车控动作均会拉起台铃智能透明确认弹窗（约 5 秒自动销毁），需解锁后在主屏手动点击确认，不支持 Shizuku 虚拟屏后台静默执行。";
        }
        boolean shizukuReady = shizuku != null && shizuku.isReady();
        boolean shizukuVirtualActive = shizukuJumpEnabled && shizukuReady;
        if (brand.controls != null && brand.controls.foregroundLaunch()) {
            if (shizukuVirtualActive) {
                return "锁屏预期（" + brand.name + "）：已启用「Shizuku 临时屏息屏直控」，穿戴、语音与无感钥匙在锁屏下均走后台虚拟屏静默执行，无需亮屏解锁（后备箱/发动机等高风险动作默认保留解锁确认保护；"
                        + (foregroundFallbackEnabled
                                ? "Shizuku 掉线时自动按 60s/30s/20s 退回解锁接力兜底"
                                : "已关闭主屏跳转兜底，仅走后台虚拟屏执行")
                        + "）。";
            }
            if (shizukuJumpEnabled) {
                String stLabel = shizuku == null ? "未就绪" : shizuku.state().shortLabel();
                if (foregroundFallbackEnabled) {
                    return "锁屏预期（" + brand.name + "）：已开启 Shizuku 增强，但当前 Shizuku " + stLabel
                            + "（恢复服务与授权后即刻启用息屏虚拟屏直控）；当前暂退回「需解锁接力」（60s/30s/20s 队列兜底）。";
                }
                return "锁屏预期（" + brand.name + "）：当前设为「仅 Shizuku 临时屏直控」，但 Shizuku " + stLabel
                        + "（恢复服务与授权后即刻生效，或开启「允许跳转官方 App 执行」启用解锁接力兜底）。";
            }
            if (shizukuReady) {
                return "锁屏预期（" + brand.name + "）：当前为「需解锁接力」（检测到本机 Shizuku 已就绪，开启「Shizuku 增强模式」即可升级为息屏虚拟屏免解锁直控）。";
            }
            return "锁屏预期（" + brand.name + "）：全部车控动作均为「需解锁接力」。手机端推荐添加系统锁屏快捷磁贴；穿戴/语音锁屏触发时将按风险分级（60s/30s/20s）挂入队列，解锁后单次续跑。";
        }
        if (brand.controls != null && brand.controls.hasActionLevelForegroundRules()) {
            List<String> relay = new ArrayList<>();
            List<String> silent = new ArrayList<>();
            List<String> officialConfirm = new ArrayList<>();
            Set<CarAction> actions = (resolved != null && !resolved.isEmpty())
                    ? resolved.keySet() : brand.controls.actionLabels().keySet();
            for (CarAction action : actions) {
                String label = actionDisplayLabel(action, brand.isTwoWheel());
                BehaviorTier tier = resolveActionTier(brand, action, null, false);
                if (tier == BehaviorTier.SILENT_BACKGROUND) silent.add(label);
                else if (tier == BehaviorTier.OFFICIAL_APP_CONFIRM) officialConfirm.add(label);
                else relay.add(label);
            }
            if (shizukuVirtualActive && !relay.isEmpty()) {
                return "锁屏预期（按动作）：已启用 Shizuku 临时屏息屏直控 [" + String.join("、", relay) + "]；原生锁屏直控 ["
                        + (silent.isEmpty() ? "无" : String.join("、", silent)) + "]"
                        + (officialConfirm.isEmpty() ? "" : ("；需官方二次确认 [" + String.join("、", officialConfirm) + "]"))
                        + "。";
            }
            List<String> nonSilent = new ArrayList<>(relay);
            nonSilent.addAll(officialConfirm);
            return "锁屏预期（按动作）：需解锁接力 [" + String.join("、", nonSilent) + "]；锁屏直控 ["
                    + (silent.isEmpty() ? "无" : String.join("、", silent)) + "]。";
        }
        return "锁屏预期（" + brand.name + "）：全部已适配动作均支持「锁屏直控」（无需亮屏解锁，仅需保持"
                + brand.appName + "后台不被省电冻结）。";
    }

    static ProbeTriState probeXiaomiAppOp(Context context, int opCode) {
        if (context == null || VendorKeepAlive.currentRomFamily() != VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
            return ProbeTriState.UNKNOWN_NEED_DRY_RUN;
        }
        try {
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops == null) return ProbeTriState.UNKNOWN_NEED_DRY_RUN;
            Method checkOpNoThrow = AppOpsManager.class.getMethod(
                    "checkOpNoThrow", int.class, int.class, String.class);
            Object raw = checkOpNoThrow.invoke(ops, opCode, Process.myUid(), context.getPackageName());
            if (raw instanceof Integer mode) {
                if (mode == AppOpsManager.MODE_ALLOWED) return ProbeTriState.GRANTED;
                if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) {
                    return ProbeTriState.DENIED;
                }
            }
        } catch (Throwable ignored) {
            // Restricted or non-MIUI implementation: fall back cleanly to 15-second Dry-Run test.
        }
        return ProbeTriState.UNKNOWN_NEED_DRY_RUN;
    }

    static DualSubjectHealth diagnoseDualSubjects(Context context, BrandConfig brand, boolean hideFromRecents) {
        VendorKeepAlive.RomFamily rom = VendorKeepAlive.currentRomFamily();
        boolean harmonyNext = isHarmonyNextContainer();
        boolean overlay = ForegroundLaunchPolicy.canDrawOverlays(context);
        boolean pocketBatteryExempt = context != null && VendorKeepAlive.isIgnoringBatteryOptimizations(context);
        ProbeTriState miBg = probeXiaomiAppOp(context, XIAOMI_OP_BACKGROUND_START_ACTIVITY);
        ProbeTriState miLock = probeXiaomiAppOp(context, XIAOMI_OP_SHOW_WHEN_LOCKED);
        boolean colorOsHideConflict = rom == VendorKeepAlive.RomFamily.COLOROS && hideFromRecents;
        String appName = brand == null ? "官方车控 App" : brand.appName;
        String pkg = brand == null ? "" : brand.packageName;
        boolean officialRestricted = context != null
                && !pkg.isEmpty()
                && VendorKeepAlive.isInstalledPackageBatteryRestricted(context, pkg);
        return new DualSubjectHealth(
                rom,
                harmonyNext,
                overlay,
                pocketBatteryExempt,
                miBg,
                miLock,
                colorOsHideConflict,
                appName,
                pkg,
                officialRestricted);
    }

    static void onDryRunRelayCreated(long sessionId) {
        DryRunSession session = activeDryRun;
        if (session != null && session.onRelayCreated(sessionId)) {
            notifyDryRunObserver();
        }
    }

    static void onDryRunRelayUnlocked(long sessionId) {
        DryRunSession session = activeDryRun;
        if (session != null && session.onRelayUnlocked(sessionId)) {
            notifyDryRunObserver();
        }
    }

    static void onDryRunRelayCancelledOrTimeout(long sessionId) {
        DryRunSession session = activeDryRun;
        if (session != null && session.onRelayCancelledOrTimedOut(sessionId)) {
            notifyDryRunObserver();
        }
    }

    private static void notifyDryRunObserver() {
        Runnable observer = activeUiObserver;
        if (observer != null) {
            mainHandler().post(observer);
        }
    }

    private static String pocketShortSummary(DualSubjectHealth health) {
        if (isPocketSubjectHealthy(health)) {
            return "口袋车控：悬浮窗与省电无限制已就绪";
        }
        return "口袋车控：" + (!health.overlayGranted() ? "未开悬浮窗"
                : !health.pocketBatteryExempt() ? "省电受限"
                : health.colorOsHideRecentsConflict() ? "已开隐藏最近任务（建议关闭）"
                : "后台弹出或锁屏显示未允许");
    }

    private static String officialShortSummary(String safeOfficialName, DualSubjectHealth health) {
        return isOfficialSubjectHealthy(health)
                ? (safeOfficialName + "：电池未受限，请保持允许自启动")
                : (safeOfficialName + "：省电策略受限，锁屏易发包失败");
    }

    private static void openPocketPermissionFallback(Activity activity, VendorKeepAlive.RomFamily rom) {
        if (!ForegroundLaunchPolicy.canDrawOverlays(activity)) {
            ForegroundLaunchPolicy.openOverlayPermissionSettings(activity,
                    msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
        } else if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
            VendorKeepAlive.openXiaomiPermissionsEditor(activity,
                    msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
        } else {
            VendorKeepAlive.openVendorAutoStart(activity, rom,
                    msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
        }
    }

    private static void openOfficialPermissionFallback(Activity activity,
                                                       VendorKeepAlive.RomFamily rom,
                                                       String packageName,
                                                       String safeOfficialName) {
        if (rom == VendorKeepAlive.RomFamily.XIAOMI_HYPEROS) {
            VendorKeepAlive.openXiaomiPermissionsEditorForPackage(activity, packageName, safeOfficialName,
                    msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
        } else {
            VendorKeepAlive.openPackageApplicationDetails(activity, packageName, safeOfficialName,
                    msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
            Toast.makeText(activity, "请在应用信息中将省电策略设为「无限制」并允许自启动/关联启动",
                    Toast.LENGTH_LONG).show();
        }
    }

    static void showSelfTestAndGuideDialog(Activity activity,
                                           GarageApp app,
                                           ThemeDialogs dialogs,
                                           PhoneUiKit ui,
                                           Runnable openQuickTilesPicker) {
        if (activity == null || app == null || dialogs == null || ui == null) return;
        BrandConfig brand = app.brand;
        Map<CarAction, BrandAdapter.Control> resolved =
                app.widgets == null ? Collections.<CarAction, BrandAdapter.Control>emptyMap() : app.widgets.resolve();
        DualSubjectHealth initialHealth = diagnoseDualSubjects(activity, brand, app.hideFromRecents());

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        TextView summaryView = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(root, summaryView, 0);

        PhoneUiKit.HealthStatusBanner shizukuPromoteBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(root, shizukuPromoteBanner.root, 6);

        ui.add(root, ui.text("双端权限体检 · " + VendorKeepAlive.vendorDisplayName(initialHealth.rom()),
                14, PhoneUiKit.INK, true), 10);

        PhoneUiKit.HealthStatusBanner pocketBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(root, pocketBanner.root, 6);

        String safeOfficialName = (brand == null || brand.appName.isBlank()) ? "官方车控 App" : brand.appName;
        boolean hasOfficialPkg = brand != null && !brand.packageName.isBlank();
        PhoneUiKit.HealthStatusBanner officialBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "", null);
        ui.add(root, officialBanner.root, 6);

        LinearLayout detailRow = ui.collapsibleDetailRow(
                "查看完整体检明细与手动路径 ▾",
                "收起完整体检明细 ▴",
                "• 口袋车控：" + initialHealth.pocketSummaryLine()
                        + "\n• " + safeOfficialName + "：" + initialHealth.officialAppSummaryLine());
        ui.add(root, detailRow, 4);

        if (openQuickTilesPicker != null && !initialHealth.harmonyNextContainer()) {
            PhoneUiKit.HealthStatusBanner tileBanner = ui.healthStatusBanner(
                    PhoneUiKit.StatusTone.INFO,
                    "锁屏下拉「控制中心磁贴」自带系统豁免，免悬浮窗直控",
                    "添加磁贴 ›",
                    () -> {
                        if (!app.quickTilesEnabled()) {
                            app.setQuickTilesEnabled(true);
                        }
                        openQuickTilesPicker.run();
                    });
            ui.add(root, tileBanner.root, 10);
        }

        final TextView[] drillHeadingRef = new TextView[1];
        final TextView[] dryRunStatusRef = new TextView[1];
        final Button[] shizukuVirtualTestBtnRef = new Button[1];
        final Button[] startDryRunBtnRef = new Button[1];
        if (!initialHealth.harmonyNextContainer()) {
            drillHeadingRef[0] = ui.text("15 秒锁屏唤醒演练（零车控指令）", 14, PhoneUiKit.INK, true);
            ui.add(root, drillHeadingRef[0], 12);

            dryRunStatusRef[0] = ui.text(
                    "点击开始后 8 秒内按电源键锁屏，实测息屏能否自动亮屏唤醒（物理隔离小组件，不发任何车控）。",
                    12, PhoneUiKit.MUTED, false);
            ui.add(root, dryRunStatusRef[0], 3);

            shizukuVirtualTestBtnRef[0] = ui.button("实测 Shizuku 临时虚拟屏（免锁屏零控车）", () -> {
                if (app.actions == null) return;
                if (dryRunStatusRef[0] != null) {
                    dryRunStatusRef[0].setText("正在后台创建临时虚拟屏自检（不亮主屏、不发任何车控）...");
                }
                app.actions.jump.check(msg -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (dryRunStatusRef[0] != null) {
                        dryRunStatusRef[0].setText(msg);
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                });
            });
            ui.add(root, shizukuVirtualTestBtnRef[0], 6);

            startDryRunBtnRef[0] = ui.button("开始 15 秒锁屏接力自测", () ->
                    startLiveDryRun(activity, dialogs, initialHealth.rom(), dryRunStatusRef[0]));
            ui.add(root, startDryRunBtnRef[0], 6);
        }

        final Runnable[] refreshUiRef = new Runnable[1];
        refreshUiRef[0] = () -> {
            DualSubjectHealth health = diagnoseDualSubjects(activity, brand, app.hideFromRecents());
            boolean jumpEnabled = app.actions != null && app.actions.jump.enabled();
            ShizukuJump.PrereqSnapshot shizukuSnap = app.actions == null ? null : app.actions.jump.prereqSnapshot();
            boolean fgFallbackEnabled = app.actions == null || app.actions.confirmations.foregroundLaunchEnabled();
            boolean shizukuReady = shizukuSnap != null && shizukuSnap.isReady();
            boolean brandRequiresJump = brand != null
                    && !"TAILG".equals(brand.id)
                    && ForegroundLaunchPolicy.brandRequiresForegroundJump(brand);
            boolean shizukuVirtualActive = brandRequiresJump && jumpEnabled && shizukuReady;

            summaryView.setText(buildBrandActionMatrixSummary(
                    brand, resolved, health.harmonyNextContainer(), jumpEnabled, shizukuSnap, fgFallbackEnabled));

            if (!health.harmonyNextContainer() && brandRequiresJump && shizukuReady && !jumpEnabled) {
                shizukuPromoteBanner.update(
                        PhoneUiKit.StatusTone.INFO,
                        "检测到 Shizuku 已就绪，开启增强模式即可息屏虚拟屏直控",
                        "一键开启 ›",
                        () -> {
                            if (app.actions != null) {
                                app.actions.jump.enable(true);
                                app.changed();
                                Toast.makeText(activity,
                                        "已开启 Shizuku 增强模式，锁屏息屏将优先走后台虚拟屏无感直控",
                                        Toast.LENGTH_LONG).show();
                                if (refreshUiRef[0] != null) refreshUiRef[0].run();
                            }
                        });
                shizukuPromoteBanner.root.setVisibility(View.VISIBLE);
            } else {
                shizukuPromoteBanner.root.setVisibility(View.GONE);
            }

            boolean pocketHealthy = isPocketSubjectHealthy(health);
            boolean healerLive = ShizukuPermissionHealer.isShizukuReady();
            pocketBanner.update(
                    pocketHealthy ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.WARNING,
                    pocketShortSummary(health),
                    resolveSubjectActionLabel(pocketHealthy, healerLive, true),
                    () -> {
                        boolean healthyBefore = isPocketSubjectHealthy(
                                diagnoseDualSubjects(activity, brand, app.hideFromRecents()));
                        if (!healthyBefore && ShizukuPermissionHealer.isShizukuReady()) {
                            ShizukuPermissionHealer.HealOutcome outcome =
                                    ShizukuPermissionHealer.healSubjectPermissions(
                                            activity,
                                            activity.getPackageName(),
                                            "口袋车控",
                                            true,
                                            JumpPermissionInspector.currentRomProfile());
                            DualSubjectHealth postHealth =
                                    diagnoseDualSubjects(activity, brand, app.hideFromRecents());
                            if (refreshUiRef[0] != null) refreshUiRef[0].run();
                            HealFlowDecision flow = evaluatePostHealFlow(
                                    false, isPocketSubjectHealthy(postHealth), outcome);
                            if (flow == HealFlowDecision.STAY_HEALED_IN_PLACE) {
                                Toast.makeText(activity,
                                        "已通过 Shizuku 原地修复「口袋车控」后台与弹窗权限",
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            if (flow == HealFlowDecision.STAY_COLOROS_FIREWALL_BLOCKED) {
                                Toast.makeText(activity,
                                        ShizukuPermissionHealer.COLOROS_ADB_FIREWALL_GUIDANCE,
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            if (outcome.repairedAnything()) {
                                Toast.makeText(activity,
                                        "已通过 Shizuku 修复系统后台权限；剩余项请在设置页确认",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                        openPocketPermissionFallback(activity, health.rom());
                    });

            boolean officialHealthy = isOfficialSubjectHealthy(health);
            Runnable officialAction = !hasOfficialPkg ? null : () -> {
                boolean healthyBefore = isOfficialSubjectHealthy(
                        diagnoseDualSubjects(activity, brand, app.hideFromRecents()));
                if (!healthyBefore && ShizukuPermissionHealer.isShizukuReady()) {
                    ShizukuPermissionHealer.HealOutcome outcome =
                            ShizukuPermissionHealer.healSubjectPermissions(
                                    activity,
                                    brand.packageName,
                                    safeOfficialName,
                                    false,
                                    JumpPermissionInspector.currentRomProfile());
                    DualSubjectHealth postHealth =
                            diagnoseDualSubjects(activity, brand, app.hideFromRecents());
                    if (refreshUiRef[0] != null) refreshUiRef[0].run();
                    HealFlowDecision flow = evaluatePostHealFlow(
                            false, isOfficialSubjectHealthy(postHealth), outcome);
                    if (flow == HealFlowDecision.STAY_HEALED_IN_PLACE) {
                        Toast.makeText(activity,
                                "已通过 Shizuku 原地修复「" + safeOfficialName + "」省电与后台权限",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (flow == HealFlowDecision.STAY_COLOROS_FIREWALL_BLOCKED) {
                        Toast.makeText(activity,
                                ShizukuPermissionHealer.COLOROS_ADB_FIREWALL_GUIDANCE,
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (outcome.repairedAnything()) {
                        Toast.makeText(activity,
                                "已通过 Shizuku 修复 AppOps 后台权限；厂商私有省电档位仍受限，请在设置页设为「无限制」",
                                Toast.LENGTH_LONG).show();
                    }
                }
                openOfficialPermissionFallback(activity, health.rom(), brand.packageName, safeOfficialName);
            };
            officialBanner.update(
                    officialHealthy ? PhoneUiKit.StatusTone.READY : PhoneUiKit.StatusTone.WARNING,
                    officialShortSummary(safeOfficialName, health),
                    hasOfficialPkg ? resolveSubjectActionLabel(officialHealthy, healerLive, false) : "",
                    officialAction);

            if (detailRow.getChildCount() > 1 && detailRow.getChildAt(1) instanceof TextView detailView) {
                detailView.setText("• 口袋车控：" + health.pocketSummaryLine()
                        + "\n• " + safeOfficialName + "：" + health.officialAppSummaryLine());
            }

            if (drillHeadingRef[0] != null && startDryRunBtnRef[0] != null && shizukuVirtualTestBtnRef[0] != null) {
                if (shizukuVirtualActive) {
                    drillHeadingRef[0].setText("虚拟屏无感直控与锁屏兜底自测（零车控指令）");
                    if (activeDryRun == null || activeDryRun.phase() == DryRunPhase.IDLE) {
                        dryRunStatusRef[0].setText(
                                "日常控车已由 Shizuku 后台虚拟屏静默执行（无需亮屏解锁）；可点下方一键实测临时虚拟屏，或测试 Shizuku 掉线时的 15 秒主屏唤醒兜底。");
                    }
                    shizukuVirtualTestBtnRef[0].setVisibility(View.VISIBLE);
                    startDryRunBtnRef[0].setText("15 秒主屏唤醒兜底演练（测无 Shizuku 兜底）");
                } else {
                    drillHeadingRef[0].setText("15 秒锁屏唤醒演练（零车控指令）");
                    if (activeDryRun == null || activeDryRun.phase() == DryRunPhase.IDLE) {
                        dryRunStatusRef[0].setText(
                                "点击开始后 8 秒内按电源键锁屏，实测息屏能否自动亮屏唤醒（物理隔离小组件，不发任何车控）。");
                    }
                    shizukuVirtualTestBtnRef[0].setVisibility(View.GONE);
                    startDryRunBtnRef[0].setText("开始 15 秒锁屏接力自测");
                }
            }
        };
        refreshUiRef[0].run();

        AlertDialog sheet = dialogs.builder()
                .setTitle("锁屏预期、双检与接力自测")
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
        sheet.setOnDismissListener(d -> {
            if (activeUiObserver != null) {
                activeUiObserver = null;
            }
        });
    }

    private static void startLiveDryRun(Activity activity,
                                        ThemeDialogs dialogs,
                                        VendorKeepAlive.RomFamily rom,
                                        TextView statusView) {
        mainHandler().removeCallbacksAndMessages(DryRunSession.class);
        DryRunSession session = new DryRunSession(nextSessionSeq++);
        session.startWaitingForLock();
        activeDryRun = session;

        statusView.setText("自测已启动：请在 8 秒内按电源键锁屏，锁屏后请保持静置等待亮屏（不触发任何车控）...");
        Toast.makeText(activity, "请立即按电源键锁屏，等待自动亮屏测试", Toast.LENGTH_LONG).show();

        activeUiObserver = () -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            DryRunOutcome outcome = session.outcome();
            if (outcome == DryRunOutcome.NONE) return;
            statusView.setText(outcome.title + " · " + outcome.detail);
            AlertDialog.Builder resultDialog = dialogs.builder()
                    .setTitle(outcome.title)
                    .setMessage(outcome.detail)
                    .setNegativeButton("关闭", null);
            if (outcome == DryRunOutcome.BLOCKED_BY_ROM_BG_START) {
                resultDialog.setPositiveButton("去开启后台弹出/锁屏显示", (d, w) ->
                        openPocketPermissionFallback(activity, rom));
            }
            try {
                resultDialog.show();
            } catch (RuntimeException ignored) {
            }
        };

        KeyguardManager km = activity.getSystemService(KeyguardManager.class);
        long deadlineElapsed = android.os.SystemClock.elapsedRealtime() + DRY_RUN_WAIT_LOCK_TIMEOUT_MS;
        Runnable pollLock = new Runnable() {
            @Override public void run() {
                if (activeDryRun != session || session.phase() != DryRunPhase.WAITING_FOR_USER_LOCK) return;
                boolean locked = km != null && (km.isKeyguardLocked() || km.isDeviceLocked());
                if (locked) {
                    if (!session.onLockDetectedBeginProbe()) return;
                    mainHandler().postAtTime(() -> launchDryRunRelayProbe(activity.getApplicationContext(), session),
                            DryRunSession.class,
                            android.os.SystemClock.uptimeMillis() + DRY_RUN_POST_LOCK_SETTLE_MS);
                    return;
                }
                if (android.os.SystemClock.elapsedRealtime() >= deadlineElapsed) {
                    if (session.onWaitLockTimeout()) {
                        notifyDryRunObserver();
                    }
                    return;
                }
                mainHandler().postAtTime(this, DryRunSession.class, android.os.SystemClock.uptimeMillis() + 350L);
            }
        };
        mainHandler().postAtTime(pollLock, DryRunSession.class, android.os.SystemClock.uptimeMillis() + 350L);
    }

    private static void launchDryRunRelayProbe(Context appContext, DryRunSession session) {
        if (activeDryRun != session || session.phase() != DryRunPhase.PROBING_LOCKSCREEN_RELAY) return;
        PowerManager power = appContext.getSystemService(PowerManager.class);
        PowerManager.WakeLock wakeLock = null;
        if (power != null) {
            try {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:DryRunLockscreenProbe");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS);
            } catch (RuntimeException ignored) {
            }
        }
        try {
            Intent relay = new Intent(appContext, LockscreenRelayActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(EXTRA_DRY_RUN, true)
                    .putExtra(EXTRA_DRY_RUN_SESSION_ID, session.sessionId);
            appContext.startActivity(relay, ForegroundLaunchPolicy.backgroundActivityLaunchOptions());
        } catch (RuntimeException blocked) {
            if (session.onProbeLaunchWatchdogTimeout()) {
                notifyDryRunObserver();
            }
            return;
        } finally {
            PowerManager.WakeLock held = wakeLock;
            if (held != null) {
                mainHandler().postDelayed(() -> {
                    try {
                        if (held.isHeld()) held.release();
                    } catch (RuntimeException ignored) {
                    }
                }, ForegroundLaunchPolicy.WAKE_LOCK_TIMEOUT_MS);
            }
        }
        mainHandler().postAtTime(() -> {
            if (activeDryRun == session && session.onProbeLaunchWatchdogTimeout()) {
                notifyDryRunObserver();
            }
        }, DryRunSession.class, android.os.SystemClock.uptimeMillis() + DRY_RUN_RELAY_PROBE_TIMEOUT_MS);
    }
}
