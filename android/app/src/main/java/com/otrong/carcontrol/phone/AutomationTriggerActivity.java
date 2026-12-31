package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

/**
 * Translucent one-shot entry Activity handling authenticated NFC {@code NDEF_DISCOVERED} taps and
 * external automation {@code Intent}/{@code URI} triggers.
 *
 * <p>Disabled at the OS {@code PackageManager} level whenever the user has not explicitly enabled
 * external automation, requires screen unlock before execution, validates the 144-bit random local
 * token in constant time, and strictly enforces per-action secondary confirmation policies.
 */
public final class AutomationTriggerActivity extends Activity {
    static final String FORCE_CONFIRM_ALL_DISABLE_HINT =
            "可在「无感 → NFC 碰一碰」关闭「所有控车动作强制弹窗确认」";
    static final String PER_ACTION_NFC_CONFIRM_DISABLE_HINT =
            "可在「车控授权 → 授权确认」关闭该动作的 NFC 确认";

    private final ThemeStyles themeStyles = new ThemeStyles();
    private final ThemeDialogs dialogs = new ThemeDialogs(this, themeStyles);
    private AlertDialog confirmDialog;
    private boolean handledCurrentIntent;

    static String resolveUnusableControlReason(BrandConfig brand,
                                               CarAction requestedAction,
                                               BrandAdapter.Control selected,
                                               boolean switchStateCheck) {
        String fallbackActionLabel = brand == null
                ? (requestedAction == null ? "车控" : requestedAction.label)
                : brand.defaultActionLabel(requestedAction);
        boolean directionUnknown = GarageApp.isDirectionUnknownBlock(selected);
        String rawReason = (selected != null && selected.blockedReason() != null && !selected.blockedReason().isEmpty())
                ? selected.blockedReason()
                : (directionUnknown
                        ? ("请先核对「" + fallbackActionLabel + "」操作方向")
                        : ("官方小组件未映射「" + fallbackActionLabel + "」或车况待刷新"));
        return ControlPolicy.decoratePhoneDirectionBlockReason(rawReason, directionUnknown, switchStateCheck);
    }

    static String formatConfirmationDialogMessage(String vehicleDisplay,
                                                  String actionDisplay,
                                                  boolean forceConfirmAll) {
        String hint = forceConfirmAll
                ? FORCE_CONFIRM_ALL_DISABLE_HINT
                : PER_ACTION_NFC_CONFIRM_DISABLE_HINT;
        return "车辆：" + vehicleDisplay
                + "\n即将执行：「" + actionDisplay + "」"
                + "\n" + hint;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        processIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handledCurrentIntent = false;
        processIncomingIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (confirmDialog != null && confirmDialog.isShowing()) {
            confirmDialog.dismiss();
        }
        confirmDialog = null;
        super.onDestroy();
    }

    private void processIncomingIntent(Intent intent) {
        if (handledCurrentIntent) return;
        handledCurrentIntent = true;

        GarageApp app = (GarageApp) getApplication();
        SharedPreferences prefs = app.getSharedPreferences("garage", MODE_PRIVATE);
        SharedPreferences homePrefs = app.getSharedPreferences("home_display", MODE_PRIVATE);
        boolean glass = MiuixUiPrimitives.isPhoneGlassEnabled(homePrefs);
        dialogs.setMiuixBottomSheetEnabled(true);
        dialogs.setMiuixGlassBlurEnabled(glass);
        com.otrong.carcontrol.appearance.ThemeConfig cfg = app.phoneTheme();
        com.otrong.carcontrol.appearance.ThemeConfig.Variant activeVar = cfg.activeVariant(
                java.time.ZonedDateTime.now(), ThemeStyles.systemVariant(this));
        themeStyles.apply((cfg.isClassic() && cfg.online() == null && !glass)
                ? (activeVar == com.otrong.carcontrol.appearance.ThemeConfig.Variant.DAY ? ThemeStyles.DAY : null)
                : ThemeStyles.forVariant(activeVar));

        ExternalAutomationManager.TriggerRequest req = ExternalAutomationManager.parseIntent(intent);
        String sourceTag = (req != null && req.fromNfc()) ? "NFC 碰一碰" : "外部自动化";
        long nowElapsed = SystemClock.elapsedRealtime();

        ExternalAutomationManager.ValidationResult check = ExternalAutomationManager.validateRequest(
                ExternalAutomationManager.isEnabled(prefs),
                ExternalAutomationManager.readToken(prefs),
                app.needsBrandSelection() ? "" : app.brand.id,
                req,
                -1L,
                nowElapsed);

        if (!check.allowed()) {
            app.note(sourceTag + "已拦截", check.message(), true);
            Toast.makeText(app, sourceTag + "：" + check.message(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (!ExternalAutomationManager.tryConsumeRateLimitWindow(nowElapsed)) {
            finish();
            return;
        }

        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && (km.isKeyguardLocked() || km.isDeviceLocked())) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() {
                    if (!isFinishing() && !isDestroyed()) {
                        executeAfterUnlocked(app, prefs, req, check, sourceTag);
                    }
                }

                @Override
                public void onDismissCancelled() {
                    app.note(sourceTag + "已取消", "未完成锁屏解锁", false);
                    finish();
                }

                @Override
                public void onDismissError() {
                    Toast.makeText(app, "请先解锁手机后再使用" + sourceTag, Toast.LENGTH_SHORT).show();
                    finish();
                }
            });
            return;
        }
        executeAfterUnlocked(app, prefs, req, check, sourceTag);
    }

    private void executeAfterUnlocked(GarageApp app,
                                      SharedPreferences prefs,
                                      ExternalAutomationManager.TriggerRequest req,
                                      ExternalAutomationManager.ValidationResult check,
                                      String sourceTag) {
        GalaxyWidgets.Card primaryCard = (app.needsBrandSelection() || app.widgets == null)
                ? null : app.widgets.primary();
        if (primaryCard == null) {
            String msg = "请先在口袋车控绑定官方小组件";
            app.note(sourceTag + "暂不可用", msg, true);
            Toast.makeText(app, msg, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        if (check.refreshOnly()) {
            Toast.makeText(app, sourceTag + "：正在刷新" + app.brand.name + "车况…", Toast.LENGTH_SHORT).show();
            app.actions.refresh((state, note) -> {
                app.note(sourceTag + " · 刷新车况", note, "blocked".equals(state));
                Toast.makeText(app, note, Toast.LENGTH_SHORT).show();
            });
            finish();
            return;
        }

        if (app.brand.readOnly() || !app.isArmed()) {
            String msg = app.brand.readOnly()
                    ? ("当前品牌（" + app.brand.name + "）仅支持读取车况")
                    : "请先在口袋车控首页开启「允许车控」";
            app.note(sourceTag + "未执行", msg, true);
            Toast.makeText(app, msg, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        String vehicleMotion = app.widgets.read() == null ? "" : app.widgets.read().motion();
        long currentRevision = app.widgets.primaryRevision();
        ActionDispatchLedger.EffectiveLockStamp lockStamp = app.actions == null
                ? null : app.actions.effectiveLockStampForCard(primaryCard.id);
        QuickTiles.ResolvedTile resolved = ExternalAutomationManager.resolveTriggerControl(
                app.brand,
                app.widgets.resolve(),
                check.carAction(),
                vehicleMotion,
                lockStamp,
                currentRevision,
                System.currentTimeMillis());
        BrandAdapter.Control selected = resolved == null ? null : resolved.control();
        CarAction dispatchAction = (resolved != null && resolved.dispatchAction() != null)
                ? resolved.dispatchAction() : check.carAction();

        boolean stateCheck = app.actions.confirmations.switchStateCheckEnabled();
        boolean usable = selected != null && selected.target() != null
                && (selected.ready() || (!stateCheck && GarageApp.isDirectionUnknownBlock(selected)));
        if (!usable) {
            String fallbackActionLabel = app.brand.defaultActionLabel(check.carAction());
            String reason = resolveUnusableControlReason(app.brand, check.carAction(), selected, stateCheck);
            app.note(sourceTag + "未执行 · " + fallbackActionLabel, reason, true);
            Toast.makeText(app, sourceTag + "：" + reason, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        ConfirmationCoordinator.Settings confirmPolicy =
                app.actions.confirmations.confirmationSettings(dispatchAction, selected.target());
        boolean forceConfirmAll = ExternalAutomationManager.isForceConfirmAll(prefs);
        boolean needDialog = ExternalAutomationManager.requiresInteractiveConfirmation(
                forceConfirmAll,
                confirmPolicy,
                false);

        String actionDisplay = ExternalAutomationManager.triggerActionLabel(app.brand, check.carAction(), resolved);
        if (!needDialog) {
            dispatchNow(app, dispatchAction, selected, sourceTag, actionDisplay);
            return;
        }

        String vehicleDisplay = app.vehicleName() + "（" + app.brand.name + "）";
        confirmDialog = dialogs.builder()
                .setTitle(sourceTag + "车控确认")
                .setMessage(formatConfirmationDialogMessage(vehicleDisplay, actionDisplay, forceConfirmAll))
                .setNegativeButton("取消", (d, w) -> {
                    app.note(sourceTag + "已取消", actionDisplay, false);
                    finish();
                })
                .setOnCancelListener(d -> finish())
                .setPositiveButton("确认执行", (d, w) ->
                        dispatchNow(app, dispatchAction, selected, sourceTag, actionDisplay))
                .create();
        confirmDialog.show();
    }

    private void dispatchNow(GarageApp app,
                             CarAction dispatchAction,
                             BrandAdapter.Control selected,
                             String sourceTag,
                             String actionDisplay) {
        BrandConfig brand = app.brand;
        String rawLiVehicle = (brand.externalControl() && brand.ownerButtons == null)
                ? app.widgets.liVehicle() : "";
        app.actions.confirmPhoneCockpitOnPhone(
                brand,
                dispatchAction,
                selected,
                () -> {
                    KeyguardManager km = app.getSystemService(KeyguardManager.class);
                    boolean unlocked = km == null || (!km.isDeviceLocked() && !km.isKeyguardLocked());
                    return unlocked && (!brand.externalControl()
                            || brand.ownerButtons != null
                            || rawLiVehicle.equals(app.widgets.liVehicle()));
                },
                (state, note) -> {
                    boolean warn = "blocked".equals(state) || "unknown".equals(state);
                    app.note(sourceTag + " · " + actionDisplay, note, warn);
                    Toast.makeText(app, actionDisplay + "：" + note, Toast.LENGTH_SHORT).show();
                });
        finish();
    }
}
