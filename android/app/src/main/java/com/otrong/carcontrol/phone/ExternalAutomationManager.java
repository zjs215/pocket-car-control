package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.nfc.FormatException;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Manages opt-in external automation (Tasker / MacroDroid / Shortcuts Intent & URI) and NFC
 * tap-to-control tag writing, guarded by a locally generated 144-bit random secret token and
 * per-action secondary confirmation policies.
 */
final class ExternalAutomationManager {
    static final String ACTION_TRIGGER = "com.otrong.carcontrol.phone.ACTION_AUTOMATION_TRIGGER";
    static final String SCHEME = "otrong";
    static final String HOST = "carcontrol";
    static final String PATH = "/trigger";
    static final String ACTION_REFRESH_ID = "refresh";

    static final String KEY_ENABLED = "automation.enabled";
    static final String KEY_FORCE_CONFIRM = "automation.forceConfirmAll";
    static final String KEY_SECRET_TOKEN = "automation.secretToken";

    static final long MIN_TRIGGER_INTERVAL_MS = 1_500L;
    static final long STALE_MOTION_OVERRIDE_WINDOW_MS = 45_000L;
    private static final int TOKEN_BYTES = 18; // 24 Base64URL chars = 144 bits entropy
    private static final SecureRandom RNG = new SecureRandom();
    private static Boolean lastComponentEnabled;
    private static long lastAcceptedElapsedMs = -1L;

    record TriggerRequest(String actionId, String brandId, String token, boolean fromNfc) {}

    enum ValidationVerdict {
        ALLOWED,
        DISABLED,
        INVALID_TOKEN,
        UNKNOWN_ACTION,
        BRAND_MISMATCH,
        RATE_LIMITED
    }

    record ValidationResult(ValidationVerdict verdict, String message, CarAction carAction, boolean refreshOnly) {
        boolean allowed() {
            return verdict == ValidationVerdict.ALLOWED;
        }
    }

    record ActionOption(String id, String label) {}

    private ExternalAutomationManager() {}

    static boolean isEnabled(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_ENABLED, false);
    }

    static boolean isForceConfirmAll(SharedPreferences prefs) {
        return prefs != null && prefs.getBoolean(KEY_FORCE_CONFIRM, false);
    }

    static void setEnabled(Context context, SharedPreferences prefs, boolean enabled) {
        if (prefs == null) return;
        SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_ENABLED, enabled);
        if (enabled && readToken(prefs).isEmpty()) {
            editor.putString(KEY_SECRET_TOKEN, generateRandomToken());
        }
        editor.apply();
        syncComponentEnabled(context, prefs);
    }

    static void setForceConfirmAll(SharedPreferences prefs, boolean force) {
        if (prefs == null) return;
        prefs.edit().putBoolean(KEY_FORCE_CONFIRM, force).apply();
    }

    static String readToken(SharedPreferences prefs) {
        if (prefs == null) return "";
        String raw = prefs.getString(KEY_SECRET_TOKEN, "");
        return raw == null ? "" : raw.trim();
    }

    static String ensureToken(SharedPreferences prefs) {
        String existing = readToken(prefs);
        if (existing.length() >= 16) return existing;
        return rotateToken(prefs);
    }

    static String rotateToken(SharedPreferences prefs) {
        String fresh = generateRandomToken();
        if (prefs != null) {
            prefs.edit().putString(KEY_SECRET_TOKEN, fresh).apply();
        }
        return fresh;
    }

    static String generateRandomToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RNG.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void refreshTokenCopyFallback(PhoneUiKit.HealthStatusBanner banner, SharedPreferences prefs) {
        if (banner != null) {
            banner.summaryView.setText("144 位本机口令校验（" + maskToken(readToken(prefs)) + "） · 锁屏需解锁");
        }
    }

    static String maskToken(String token) {
        if (token == null || token.length() < 6) return "未生成";
        return "••••••••" + token.substring(token.length() - 4);
    }

    static boolean constantTimeTokenMatches(String expectedToken, String candidateToken) {
        if (expectedToken == null || candidateToken == null) return false;
        String exp = expectedToken.trim();
        String cand = candidateToken.trim();
        if (exp.length() < 16 || cand.isEmpty()) return false;
        return MessageDigest.isEqual(
                exp.getBytes(StandardCharsets.UTF_8),
                cand.getBytes(StandardCharsets.UTF_8));
    }

    static String buildTriggerUriString(String actionId, String brandId, String token) {
        String cleanAction = (actionId == null || actionId.trim().isEmpty()) ? ACTION_REFRESH_ID : actionId.trim();
        String cleanBrand = brandId == null ? "" : brandId.trim();
        String cleanToken = token == null ? "" : token.trim();
        StringBuilder sb = new StringBuilder()
                .append(SCHEME).append("://").append(HOST).append(PATH)
                .append("?action=").append(cleanAction);
        if (!cleanBrand.isEmpty()) {
            sb.append("&brand=").append(cleanBrand);
        }
        sb.append("&token=").append(cleanToken);
        return sb.toString();
    }

    static TriggerRequest parseIntent(Intent intent) {
        if (intent == null) return null;
        boolean fromNfc = NfcAdapter.ACTION_NDEF_DISCOVERED.equals(intent.getAction())
                || NfcAdapter.ACTION_TECH_DISCOVERED.equals(intent.getAction())
                || NfcAdapter.ACTION_TAG_DISCOVERED.equals(intent.getAction());
        String actionId = "";
        String brandId = "";
        String token = "";

        Uri data = intent.getData();
        if (data != null && SCHEME.equalsIgnoreCase(data.getScheme()) && HOST.equalsIgnoreCase(data.getHost())) {
            actionId = nullToEmpty(data.getQueryParameter("action"));
            brandId = nullToEmpty(data.getQueryParameter("brand"));
            token = nullToEmpty(data.getQueryParameter("token"));
        }
        if (actionId.isEmpty()) actionId = nullToEmpty(intent.getStringExtra("action"));
        if (brandId.isEmpty()) brandId = nullToEmpty(intent.getStringExtra("brand"));
        if (token.isEmpty()) token = nullToEmpty(intent.getStringExtra("token"));

        if (actionId.isEmpty() && token.isEmpty()) return null;
        return new TriggerRequest(actionId.trim(), brandId.trim(), token.trim(), fromNfc);
    }

    static ValidationResult validateRequest(boolean featureEnabled,
                                            String expectedToken,
                                            String activeBrandId,
                                            TriggerRequest request,
                                            long lastTriggerElapsedMs,
                                            long nowElapsedMs) {
        if (!featureEnabled) {
            return new ValidationResult(ValidationVerdict.DISABLED,
                    "外部自动化与 NFC 接口当前已关闭", null, false);
        }
        if (request == null || !constantTimeTokenMatches(expectedToken, request.token())) {
            return new ValidationResult(ValidationVerdict.INVALID_TOKEN,
                    "安全口令校验未通过（可能已重置口令或参数缺失）", null, false);
        }
        if (lastTriggerElapsedMs > 0L
                && nowElapsedMs >= lastTriggerElapsedMs
                && (nowElapsedMs - lastTriggerElapsedMs) < MIN_TRIGGER_INTERVAL_MS) {
            return new ValidationResult(ValidationVerdict.RATE_LIMITED,
                    "触发过于频繁，已忽略重复感应", null, false);
        }
        if (!request.brandId().isEmpty()
                && activeBrandId != null
                && !activeBrandId.isEmpty()
                && !activeBrandId.equalsIgnoreCase(request.brandId())) {
            return new ValidationResult(ValidationVerdict.BRAND_MISMATCH,
                    "当前激活品牌（" + activeBrandId + "）与指令绑定品牌（" + request.brandId() + "）不一致",
                    null, false);
        }
        if (ACTION_REFRESH_ID.equalsIgnoreCase(request.actionId())) {
            return new ValidationResult(ValidationVerdict.ALLOWED, "", null, true);
        }
        CarAction carAction = CarAction.fromId(request.actionId());
        if (carAction == null) {
            return new ValidationResult(ValidationVerdict.UNKNOWN_ACTION,
                    "未识别的车控动作标识：" + request.actionId(), null, false);
        }
        return new ValidationResult(ValidationVerdict.ALLOWED, "", carAction, false);
    }

    static QuickTiles.ResolvedTile resolveTriggerControl(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> rawControls,
            CarAction requestedAction,
            String vehicleMotion) {
        return resolveTriggerControl(brand, rawControls, requestedAction, vehicleMotion, null, -1L, 0L);
    }

    /**
     * Resolves an authenticated trigger action against the currently bound widget controls.
     * For {@link CarAction#LOCK} on brands with separate lock/unlock slots (e.g. {@code SEPARATE_BUTTONS}),
     * toggles between {@link CarAction#UNLOCK} and {@link CarAction#LOCK} using:
     * <ol>
     *   <li>Post-dispatch effective lock state when an actual lock/unlock command was just sent on this
     *       card and the official widget has not yet refreshed its status text;</li>
     *   <li>Explicit vehicle lock state read from {@code vehicleMotion} when available;</li>
     *   <li>Tracked per-card effective lock/unlock direction (manual, NFC, wear, voice, proximity auto-lock,
     *       or confirmed BLE departure inference) for separate-button brands without door-lock telemetry text.</li>
     * </ol>
     */
    static QuickTiles.ResolvedTile resolveTriggerControl(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> rawControls,
            CarAction requestedAction,
            String vehicleMotion,
            ActionDispatchLedger.EffectiveLockStamp lockStamp,
            long currentWidgetRevision,
            long nowWallMs) {
        QuickTiles.ResolvedTile base = QuickTiles.resolveTile(brand, rawControls, requestedAction);
        if (requestedAction != CarAction.LOCK || brand == BrandConfig.LYNKCO || rawControls == null) {
            return base;
        }
        BrandAdapter.Control lockCtrl = rawControls.get(CarAction.LOCK);
        BrandAdapter.Control unlockCtrl = rawControls.get(CarAction.UNLOCK);
        if (lockCtrl == null || unlockCtrl == null) {
            return base;
        }
        String cleanMotion = vehicleMotion == null ? "" : vehicleMotion.trim();
        ControlDirection stampedDir = lockStamp == null ? null : lockStamp.direction();
        if (lockStamp != null && lockStamp.fromCommandDispatch()
                && (stampedDir == ControlDirection.LOCK || stampedDir == ControlDirection.UNLOCK)) {
            boolean sameWidgetRevision = lockStamp.widgetRevision() >= 0L
                    && currentWidgetRevision >= 0L
                    && currentWidgetRevision <= lockStamp.widgetRevision();
            boolean unchangedMotionWithinWindow = lockStamp.dispatchedWallMs() > 0L
                    && nowWallMs >= lockStamp.dispatchedWallMs()
                    && (nowWallMs - lockStamp.dispatchedWallMs()) < STALE_MOTION_OVERRIDE_WINDOW_MS
                    && cleanMotion.equals(lockStamp.preDispatchMotion());
            if (sameWidgetRevision || unchangedMotionWithinWindow) {
                return stampedDir == ControlDirection.LOCK
                        ? new QuickTiles.ResolvedTile(CarAction.UNLOCK, unlockCtrl)
                        : new QuickTiles.ResolvedTile(CarAction.LOCK, lockCtrl);
            }
        }
        if (SmartVehicleAlerts.motionExplicitlyLocked(cleanMotion)) {
            return new QuickTiles.ResolvedTile(CarAction.UNLOCK, unlockCtrl);
        }
        if (SmartVehicleAlerts.motionExplicitlyUnlocked(cleanMotion)) {
            return new QuickTiles.ResolvedTile(CarAction.LOCK, lockCtrl);
        }
        if (stampedDir == ControlDirection.LOCK) {
            return new QuickTiles.ResolvedTile(CarAction.UNLOCK, unlockCtrl);
        }
        if (stampedDir == ControlDirection.UNLOCK) {
            return new QuickTiles.ResolvedTile(CarAction.LOCK, lockCtrl);
        }
        return base;
    }

    static String triggerActionLabel(BrandConfig brand,
                                     CarAction requestedAction,
                                     QuickTiles.ResolvedTile resolved) {
        if (requestedAction == CarAction.LOCK && resolved != null) {
            if (resolved.dispatchAction() == CarAction.UNLOCK) {
                return "解锁";
            }
            if (resolved.control() != null && resolved.control().target() != null
                    && resolved.control().target().direction() == ControlDirection.LOCK) {
                return "上锁";
            }
        }
        BrandAdapter.Control selected = resolved == null ? null : resolved.control();
        return QuickTiles.pickerLabel(brand, requestedAction, selected);
    }

    /**
     * Determines whether an authenticated trigger must pop up a secondary confirmation dialog
     * on the phone before clicking the official widget control.
     */
    static boolean requiresInteractiveConfirmation(boolean forceConfirmAll,
                                                   ConfirmationCoordinator.Settings actionConfirmSettings,
                                                   boolean refreshOnly) {
        if (refreshOnly) return false;
        if (forceConfirmAll) return true;
        if (actionConfirmSettings == null) return true;
        return actionConfirmSettings.automation();
    }

    static boolean tryConsumeRateLimitWindow(long nowElapsedMs) {
        if (lastAcceptedElapsedMs > 0L
                && nowElapsedMs >= lastAcceptedElapsedMs
                && (nowElapsedMs - lastAcceptedElapsedMs) < MIN_TRIGGER_INTERVAL_MS) {
            return false;
        }
        lastAcceptedElapsedMs = nowElapsedMs;
        return true;
    }

    static void syncComponentEnabled(Context context, SharedPreferences prefs) {
        if (context == null) return;
        boolean enable = isEnabled(prefs);
        if (lastComponentEnabled != null && lastComponentEnabled == enable) return;
        ComponentName component = new ComponentName(context, AutomationTriggerActivity.class);
        int desired = enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            PackageManager pm = context.getPackageManager();
            int current = pm.getComponentEnabledSetting(component);
            boolean effectivelyEnabled = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            if (effectivelyEnabled != enable) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP);
            }
            lastComponentEnabled = enable;
        } catch (RuntimeException ignored) {
        }
    }

    static String settingsRowSubtitle(SharedPreferences prefs) {
        if (!isEnabled(prefs)) return "默认关闭 · 支持本机随机口令校验与写入 NFC 车控贴纸";
        return isForceConfirmAll(prefs)
                ? "已开启 · 每次均需弹窗二次确认"
                : "已开启 · 按「授权确认」NFC 独立开关执行（高风险默认确认）";
    }

    static void openWriteNfcActionPicker(Activity activity,
                                         GarageApp app,
                                         SharedPreferences prefs,
                                         ThemeDialogs dialogs,
                                         PhoneUiKit ui,
                                         Runnable onChanged) {
        if (activity == null || app == null || prefs == null) return;
        ensureToken(prefs);
        if (!isEnabled(prefs)) {
            setEnabled(app, prefs, true);
            app.note("外部自动化与 NFC 接口已开启", settingsRowSubtitle(prefs), false);
            if (onChanged != null) onChanged.run();
        }
        showActionPickerForExport(activity, app, prefs, dialogs, ui, true);
    }

    static void showSettingsDialog(Activity activity,
                                   GarageApp app,
                                   ThemeDialogs dialogs,
                                   PhoneUiKit ui,
                                   Runnable onChanged) {
        showSettingsDialog(activity, app, dialogs, ui, onChanged, null);
    }

    static void showSettingsDialog(Activity activity,
                                   GarageApp app,
                                   ThemeDialogs dialogs,
                                   PhoneUiKit ui,
                                   Runnable onChanged,
                                   Runnable openConfirmationSettings) {
        if (activity == null || app == null) return;
        SharedPreferences prefs = app.getSharedPreferences("garage", Context.MODE_PRIVATE);
        ensureToken(prefs);

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout container = ui.column();
        container.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(8));
        scroll.addView(container, new ScrollView.LayoutParams(-1, -2));

        PhoneUiKit.HealthStatusBanner tokenBanner = ui.healthStatusBanner(
                PhoneUiKit.StatusTone.INFO, "", "重置口令", null);
        Runnable refreshTokenCopy = () -> tokenBanner.update(
                PhoneUiKit.StatusTone.INFO,
                "144 位本机口令校验（" + maskToken(readToken(prefs)) + "） · 锁屏需解锁",
                "重置口令",
                () -> dialogs.builder()
                        .setTitle("重置本机随机口令")
                        .setMessage("重置后，此前已写入的 NFC 贴纸和已复制的自动化脚本将立即失效，需重新写入或复制。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认重置", (d, w) -> {
                            rotateToken(prefs);
                            refreshTokenCopyFallback(tokenBanner, prefs);
                            app.note("外部自动化口令已重置", "旧 NFC 标签与自动化链接已作废", false);
                            Toast.makeText(activity, "已生成新安全口令，旧标签已失效", Toast.LENGTH_SHORT).show();
                        })
                        .show());
        refreshTokenCopy.run();
        ui.add(container, tokenBanner.root, 0);

        PhoneUiKit.CompactSwitchRow enableRow = ui.compactSwitchRow(
                "启用外部自动化与 NFC 碰一碰",
                "支持 NFC 贴纸与 Tasker / 快捷指令调用",
                isEnabled(prefs),
                () -> dialogs.builder()
                        .setTitle("安全与触发机制")
                        .setMessage("开启后可通过 NFC 碰一碰贴纸或 Tasker / MacroDroid / 系统快捷指令调用车控；关闭时在系统级禁用外部触发入口，杜绝第三方越权唤醒。")
                        .setPositiveButton("知道了", null)
                        .show());
        Switch enableSwitch = enableRow.toggle;
        ui.add(container, enableRow.root, 8);

        boolean initialForceAll = isForceConfirmAll(prefs);
        PhoneUiKit.CompactSwitchRow confirmRow = ui.compactSwitchRow(
                "所有控车动作强制弹窗确认",
                initialForceAll
                        ? "已开启全局保护，每次外部触发均需弹窗确认"
                        : "当前按动作独立控制（高风险动作默认需确认）",
                initialForceAll,
                null);
        Switch forceConfirmSwitch = confirmRow.toggle;
        ui.add(container, confirmRow.root, 4);

        AlertDialog[] dialogRef = new AlertDialog[1];
        View[] perActionConfirmRowRef = new View[1];
        if (openConfirmationSettings != null && !app.brand.readOnly()) {
            TextView perActionDetail = ui.addSettingsRow(
                    container,
                    "按动作微调 NFC 二次确认",
                    "前往「授权确认」独立开关各动作 NFC 列",
                    () -> {
                        if (dialogRef[0] != null) dialogRef[0].dismiss();
                        openConfirmationSettings.run();
                    });
            perActionConfirmRowRef[0] = (View) perActionDetail.getParent().getParent();
            perActionConfirmRowRef[0].setVisibility(initialForceAll ? View.GONE : View.VISIBLE);
        }

        Button writeNfcBtn = ui.button("写入 NFC 碰一碰车控标签", () -> {
            if (!enableSwitch.isChecked()) {
                enableSwitch.setChecked(true);
                setEnabled(app, prefs, true);
                if (onChanged != null) onChanged.run();
            }
            showActionPickerForExport(activity, app, prefs, dialogs, ui, true);
        });
        writeNfcBtn.setActivated(true);
        ui.add(container, writeNfcBtn, 14);

        Button copyUriBtn = ui.button("复制自动化 URI（Tasker / MacroDroid）", () -> {
            if (!enableSwitch.isChecked()) {
                enableSwitch.setChecked(true);
                setEnabled(app, prefs, true);
                if (onChanged != null) onChanged.run();
            }
            showActionPickerForExport(activity, app, prefs, dialogs, ui, false);
        });
        ui.add(container, copyUriBtn, 8);

        enableSwitch.setOnCheckedChangeListener((btn, checked) -> {
            setEnabled(app, prefs, checked);
            app.note("外部自动化与 NFC 接口已" + (checked ? "开启" : "关闭"),
                    settingsRowSubtitle(prefs), false);
            if (onChanged != null) onChanged.run();
        });
        forceConfirmSwitch.setOnCheckedChangeListener((btn, checked) -> {
            setForceConfirmAll(prefs, checked);
            confirmRow.setSubtitle(checked
                    ? "已开启全局保护，每次外部触发均需弹窗确认"
                    : "当前按动作独立控制（高风险动作默认需确认）");
            if (perActionConfirmRowRef[0] != null) {
                perActionConfirmRowRef[0].setVisibility(checked ? View.GONE : View.VISIBLE);
            }
            if (onChanged != null) onChanged.run();
        });

        dialogRef[0] = dialogs.builder()
                .setTitle("NFC 碰一碰与外部自动化")
                .setView(scroll)
                .setPositiveButton("完成", null)
                .show();
    }

    static List<ActionOption> buildActionOptions(
            BrandConfig brand,
            Map<CarAction, BrandAdapter.Control> rawControls,
            boolean readOnly) {
        List<ActionOption> options = new ArrayList<ActionOption>();
        options.add(new ActionOption(ACTION_REFRESH_ID, "刷新车况（免二次确认）"));
        Map<CarAction, BrandAdapter.Control> safeRaw = rawControls == null
                ? Collections.<CarAction, BrandAdapter.Control>emptyMap() : rawControls;
        Map<CarAction, BrandAdapter.Control> resolved = QuickTiles.resolveControls(brand, safeRaw);
        boolean dualLockSlots = brand != BrandConfig.LYNKCO
                && safeRaw.get(CarAction.LOCK) != null
                && safeRaw.get(CarAction.LOCK).target() != null
                && safeRaw.get(CarAction.UNLOCK) != null
                && safeRaw.get(CarAction.UNLOCK).target() != null;
        for (CarAction action : QuickTiles.supportedActions()) {
            BrandAdapter.Control ctrl = resolved.get(action);
            if (ctrl != null && ctrl.target() != null) {
                String label = QuickTiles.pickerLabel(brand, action, ctrl);
                if (action == CarAction.LOCK && dualLockSlots) {
                    options.add(new ActionOption(action.id, label + "（按锁态切换上锁/解锁 · 已映射）"));
                    options.add(new ActionOption(CarAction.UNLOCK.id, "解锁（仅解锁 · 已映射）"));
                } else {
                    options.add(new ActionOption(action.id, label + "（已映射）"));
                }
            }
        }
        if (options.size() == 1 && !readOnly) {
            CarAction[] fallbacks = new CarAction[]{
                    CarAction.LOCK, CarAction.CLIMATE, CarAction.WINDOW_VENT, CarAction.TRUNK, CarAction.FIND
            };
            for (CarAction fallback : fallbacks) {
                options.add(new ActionOption(fallback.id, fallback.label));
            }
        }
        return options;
    }

    private static List<ActionOption> availableActionOptions(GarageApp app) {
        Map<CarAction, BrandAdapter.Control> raw = app.widgets == null
                ? Collections.<CarAction, BrandAdapter.Control>emptyMap()
                : app.widgets.resolve();
        return buildActionOptions(app.brand, raw, app.brand.readOnly());
    }

    private static void showActionPickerForExport(Activity activity,
                                                  GarageApp app,
                                                  SharedPreferences prefs,
                                                  ThemeDialogs dialogs,
                                                  PhoneUiKit ui,
                                                  boolean writeNfc) {
        if (app.needsBrandSelection()) {
            Toast.makeText(activity, "请先选择车辆品牌", Toast.LENGTH_SHORT).show();
            return;
        }
        List<ActionOption> options = availableActionOptions(app);
        String[] labels = options.stream().map(ActionOption::label).toArray(String[]::new);
        dialogs.builder()
                .setTitle(writeNfc ? "选择要写入 NFC 标签的动作" : "选择要生成自动化 URI 的动作")
                .setItems(labels, (d, which) -> {
                    ActionOption picked = options.get(which);
                    String token = ensureToken(prefs);
                    String uri = buildTriggerUriString(picked.id(), app.brand.id, token);
                    if (writeNfc) {
                        startNfcTagWriteFlow(activity, app, dialogs, ui, picked.label(), uri);
                    } else {
                        ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("口袋车控自动化 URI", uri));
                        }
                        Toast.makeText(activity,
                                "已复制「" + picked.label() + "」受控 URI，可在 Tasker 以 ACTION_VIEW 打开（请勿外泄口令）",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void startNfcTagWriteFlow(Activity activity,
                                             GarageApp app,
                                             ThemeDialogs dialogs,
                                             PhoneUiKit ui,
                                             String actionLabel,
                                             String uriString) {
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(activity);
        if (adapter == null) {
            Toast.makeText(activity, "当前手机不支持 NFC 硬件，可使用复制自动化 URI 方式", Toast.LENGTH_LONG).show();
            return;
        }
        if (!adapter.isEnabled()) {
            dialogs.builder()
                    .setTitle("请先开启系统 NFC")
                    .setMessage("写入碰一碰车控贴纸需要先在系统设置中打开 NFC 开关。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去开启", (d, w) -> {
                        try {
                            activity.startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
                        } catch (RuntimeException ignored) {
                            Toast.makeText(activity, "请在系统设置中手动开启 NFC", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .show();
            return;
        }

        NdefMessage message = new NdefMessage(new NdefRecord[]{
                NdefRecord.createUri(uriString),
                NdefRecord.createApplicationRecord(activity.getPackageName())
        });

        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(14), ui.dp(24), ui.dp(8));
        TextView statusView = ui.text(
                "准备写入动作：「" + actionLabel + "」\n\n请将空白或可擦写 NFC 标签（如 NTAG213/215/216）贴近手机背面 NFC 感应区并保持 1 秒不动…",
                14, PhoneUiKit.INK, false);
        ui.add(box, statusView, 0);

        AlertDialog waitingDialog = dialogs.builder()
                .setTitle("等待感应 NFC 标签")
                .setView(box)
                .setNegativeButton("取消写入", null)
                .create();

        int flags = NfcAdapter.FLAG_READER_NFC_A
                | NfcAdapter.FLAG_READER_NFC_B
                | NfcAdapter.FLAG_READER_NFC_F
                | NfcAdapter.FLAG_READER_NFC_V;
        Bundle extras = new Bundle();
        extras.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);

        waitingDialog.setOnDismissListener(d -> {
            try {
                adapter.disableReaderMode(activity);
            } catch (RuntimeException ignored) {
            }
        });
        waitingDialog.show();

        try {
            adapter.enableReaderMode(activity, tag -> {
                String error = writeNdefToTag(tag, message);
                activity.runOnUiThread(() -> {
                    if (!waitingDialog.isShowing()) return;
                    if (error.isEmpty()) {
                        waitingDialog.dismiss();
                        app.note("NFC 车控标签写入成功", app.brand.name + " · " + actionLabel, false);
                        Toast.makeText(activity, "写入成功！解锁手机后碰一碰即可触发「" + actionLabel + "」",
                                Toast.LENGTH_LONG).show();
                    } else {
                        statusView.setText("写入未成功：" + error + "\n\n请重新贴紧可擦写 NFC 标签再试一次…");
                    }
                });
            }, flags, extras);
        } catch (RuntimeException unavailable) {
            waitingDialog.dismiss();
            Toast.makeText(activity, "无法启动 NFC 读卡模式：" + unavailable.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String writeNdefToTag(Tag tag, NdefMessage message) {
        if (tag == null) return "未读取到标签对象";
        int size = message.toByteArray().length;
        try {
            Ndef ndef = Ndef.get(tag);
            if (ndef != null) {
                ndef.connect();
                try {
                    if (!ndef.isWritable()) return "该 NFC 标签为只读锁定状态";
                    if (ndef.getMaxSize() < size) {
                        return "标签容量不足（需要 " + size + " 字节，当前仅 " + ndef.getMaxSize() + " 字节）";
                    }
                    ndef.writeNdefMessage(message);
                    return "";
                } finally {
                    try {
                        ndef.close();
                    } catch (IOException ignored) {
                    }
                }
            }
            NdefFormatable formatable = NdefFormatable.get(tag);
            if (formatable != null) {
                formatable.connect();
                try {
                    formatable.format(message);
                    return "";
                } finally {
                    try {
                        formatable.close();
                    } catch (IOException ignored) {
                    }
                }
            }
            return "该标签不支持 NDEF 格式";
        } catch (IOException | FormatException | RuntimeException e) {
            return "通信中断，请勿过快移开标签";
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
