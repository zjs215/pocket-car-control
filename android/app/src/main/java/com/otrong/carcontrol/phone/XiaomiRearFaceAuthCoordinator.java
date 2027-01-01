package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Main-process coordinator for on-demand Xiaomi rear-camera face authentication.
 *
 * <p>Binds {@link XiaomiRearTrustFaceService} lazily only during an active face-recognition check
 * (1–3 seconds), grants a short-lived vehicle-scoped biometric pass window ({@code 8s}) upon
 * verification, immediately cancels active camera sessions on screen-off / AOD entry / vehicle
 * switch, and unbinds the child service when idle so standby memory overhead is zero.
 */
final class XiaomiRearFaceAuthCoordinator {

    static final long FACE_PASS_WINDOW_MS = 8_000L;
    static final long IDLE_UNBIND_DELAY_MS = 3_000L;
    static final long TERMINAL_PANEL_DISMISS_MS = 3_800L;
    static final long SUCCESS_PANEL_DISMISS_MS = 750L;
    static final long LOCAL_BIND_WATCHDOG_MS = 3_000L;

    enum FacePanelState {
        HIDDEN(0),
        SCANNING(1),
        SUCCEEDED(2),
        FAILED(3),
        ERROR(4);

        final int wireCode;

        FacePanelState(int wireCode) {
            this.wireCode = wireCode;
        }
    }

    record FaceUiSnapshot(
            FacePanelState state,
            String title,
            String hint,
            boolean canRetry) {

        static final FaceUiSnapshot IDLE = new FaceUiSnapshot(FacePanelState.HIDDEN, "", "", false);

        boolean isVisible() {
            return state != null && state != FacePanelState.HIDDEN;
        }

        String signature() {
            return (state == null ? "0" : Integer.toString(state.wireCode))
                    + "|" + (title == null ? "" : title)
                    + "|" + (hint == null ? "" : hint)
                    + "|" + canRetry;
        }
    }

    /**
     * Pure-Java vehicle-scoped biometric pass token gate.
     */
    static final class BiometricPassGate {
        private String verifiedVehicleScope = "";
        private long expiresAtElapsedMs = 0L;

        void grant(String vehicleScope, long nowElapsedMs) {
            this.verifiedVehicleScope = vehicleScope == null ? "" : vehicleScope;
            this.expiresAtElapsedMs = nowElapsedMs + FACE_PASS_WINDOW_MS;
        }

        boolean isPassValid(String vehicleScope, long nowElapsedMs) {
            if (expiresAtElapsedMs <= 0L || nowElapsedMs >= expiresAtElapsedMs) {
                return false;
            }
            String safeScope = vehicleScope == null ? "" : vehicleScope;
            return !safeScope.isEmpty() && safeScope.equals(verifiedVehicleScope);
        }

        void clear() {
            this.verifiedVehicleScope = "";
            this.expiresAtElapsedMs = 0L;
        }
    }

    private final Context appContext;
    private final Runnable onStateChanged;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger sessionSeq = new AtomicInteger(1);
    private final BiometricPassGate passGate = new BiometricPassGate();

    private IRearTrustFaceService remoteService;
    private boolean serviceBound;
    private int activeSessionId = 0;
    private boolean waitingServiceConnectForAuth;

    private int pendingSlotIndex = -1;
    private String pendingActionLabel = "";
    private String pendingVehicleScope = "";
    private Runnable pendingAuthorizedAction;
    private Consumer<String> pendingSelfTestToast;

    private volatile FaceUiSnapshot currentUi = FaceUiSnapshot.IDLE;

    private final Runnable dismissPanelRunnable = () -> {
        if (currentUi.state() != FacePanelState.SCANNING) {
            updateUi(FaceUiSnapshot.IDLE);
        }
    };

    private final Runnable idleUnbindRunnable = this::unbindChildServiceIfIdle;

    private final Runnable bindWatchdogRunnable = () -> {
        if (!waitingServiceConnectForAuth) return;
        waitingServiceConnectForAuth = false;
        int failedSession = activeSessionId;
        activeSessionId = 0;
        handleAuthFinishedOnMain(
                failedSession,
                XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                -1,
                "背屏人脸服务启动超时");
    };

    private final ServiceConnection childConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            remoteService = IRearTrustFaceService.Stub.asInterface(service);
            mainHandler.removeCallbacks(bindWatchdogRunnable);
            if (waitingServiceConnectForAuth && activeSessionId != 0) {
                waitingServiceConnectForAuth = false;
                dispatchStartToRemote(activeSessionId);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            remoteService = null;
            serviceBound = false;
            waitingServiceConnectForAuth = false;
            mainHandler.removeCallbacks(bindWatchdogRunnable);
            if (activeSessionId != 0) {
                int lost = activeSessionId;
                activeSessionId = 0;
                handleAuthFinishedOnMain(
                        lost,
                        XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                        -1,
                        "背屏人脸服务连接断开");
            }
        }
    };

    private final IRearTrustFaceCallback.Stub remoteCallback = new IRearTrustFaceCallback.Stub() {
        @Override
        public void onFaceAuthResult(int sessionId, int outcomeCode, int vendorCode, String message) {
            mainHandler.post(() -> handleAuthFinishedOnMain(sessionId, outcomeCode, vendorCode, message));
        }

        @Override
        public void onFaceAuthHelp(int sessionId, int helpCode) {
            mainHandler.post(() -> {
                if (sessionId != activeSessionId || currentUi.state() != FacePanelState.SCANNING) {
                    return;
                }
                updateUi(new FaceUiSnapshot(
                        FacePanelState.SCANNING,
                        currentScanTitle(),
                        "请正对背屏旁后置镜头（保持面部清晰）",
                        false));
            });
        }
    };

    XiaomiRearFaceAuthCoordinator(Context appContext, Runnable onStateChanged) {
        this.appContext = appContext.getApplicationContext();
        this.onStateChanged = onStateChanged == null ? () -> {} : onStateChanged;
    }

    FaceUiSnapshot currentUiSnapshot() {
        return currentUi;
    }

    boolean isPassValid(String vehicleScope, long nowElapsedMs) {
        return passGate.isPassValid(vehicleScope, nowElapsedMs);
    }

    void clearPassAndCancelActive() {
        passGate.clear();
        cancelActiveAuth(true);
    }

    void requestSlotFaceAuth(
            int slotIndex,
            String actionLabel,
            String vehicleScope,
            Runnable onAuthorized) {
        mainHandler.removeCallbacks(dismissPanelRunnable);
        mainHandler.removeCallbacks(idleUnbindRunnable);
        cancelRemoteOnlyIfActive();

        this.pendingSlotIndex = slotIndex;
        this.pendingActionLabel = actionLabel == null ? "车控" : actionLabel.trim();
        this.pendingVehicleScope = vehicleScope == null ? "" : vehicleScope;
        this.pendingAuthorizedAction = onAuthorized;
        this.pendingSelfTestToast = null;

        startNewAuthSession();
    }

    void retryPendingAuth() {
        if (pendingAuthorizedAction == null && pendingSelfTestToast == null) {
            updateUi(FaceUiSnapshot.IDLE);
            return;
        }
        mainHandler.removeCallbacks(dismissPanelRunnable);
        mainHandler.removeCallbacks(idleUnbindRunnable);
        cancelRemoteOnlyIfActive();
        startNewAuthSession();
    }

    void startSelfTest(Consumer<String> toast) {
        Consumer<String> safeToast = toast == null ? msg -> {} : toast;
        mainHandler.removeCallbacks(dismissPanelRunnable);
        mainHandler.removeCallbacks(idleUnbindRunnable);
        cancelRemoteOnlyIfActive();

        this.pendingSlotIndex = -1;
        this.pendingActionLabel = "背屏刷脸自检";
        this.pendingVehicleScope = "";
        this.pendingAuthorizedAction = null;
        this.pendingSelfTestToast = safeToast;
        safeToast.accept("正在调用后置镜头进行背屏人脸自检，请将面部对准手机背面摄像头…");
        startNewAuthSession();
    }

    void cancelActiveAuth(boolean clearPendingAction) {
        mainHandler.removeCallbacks(bindWatchdogRunnable);
        mainHandler.removeCallbacks(dismissPanelRunnable);
        waitingServiceConnectForAuth = false;
        cancelRemoteOnlyIfActive();
        if (clearPendingAction) {
            pendingSlotIndex = -1;
            pendingActionLabel = "";
            pendingVehicleScope = "";
            pendingAuthorizedAction = null;
            pendingSelfTestToast = null;
        }
        updateUi(FaceUiSnapshot.IDLE);
        scheduleIdleUnbind();
    }

    private void startNewAuthSession() {
        int nextId = sessionSeq.getAndIncrement();
        if (nextId == 0) {
            nextId = sessionSeq.getAndIncrement();
        }
        this.activeSessionId = nextId;
        updateUi(new FaceUiSnapshot(
                FacePanelState.SCANNING,
                currentScanTitle(),
                "请看背屏旁后置镜头完成验证",
                false));

        if (remoteService != null && remoteService.asBinder().isBinderAlive()) {
            dispatchStartToRemote(nextId);
            return;
        }
        waitingServiceConnectForAuth = true;
        try {
            Intent intent = new Intent(appContext, XiaomiRearTrustFaceService.class);
            boolean ok = appContext.bindService(intent, childConnection, Context.BIND_AUTO_CREATE);
            if (ok) {
                serviceBound = true;
                mainHandler.removeCallbacks(bindWatchdogRunnable);
                mainHandler.postDelayed(bindWatchdogRunnable, LOCAL_BIND_WATCHDOG_MS);
            } else {
                waitingServiceConnectForAuth = false;
                activeSessionId = 0;
                handleAuthFinishedOnMain(
                        nextId,
                        XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                        -1,
                        "无法连接背屏人脸识别服务");
            }
        } catch (RuntimeException e) {
            waitingServiceConnectForAuth = false;
            activeSessionId = 0;
            handleAuthFinishedOnMain(
                    nextId,
                    XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                    -1,
                    "背屏人脸服务不可用");
        }
    }

    private void dispatchStartToRemote(int sessionId) {
        IRearTrustFaceService svc = remoteService;
        if (svc == null) {
            handleAuthFinishedOnMain(
                    sessionId,
                    XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                    -1,
                    "背屏人脸服务未就绪");
            return;
        }
        try {
            svc.startAuthenticate(sessionId, remoteCallback);
        } catch (RemoteException e) {
            handleAuthFinishedOnMain(
                    sessionId,
                    XiaomiRearTrustFaceService.OUTCOME_SERVICE_UNAVAILABLE,
                    -1,
                    "背屏人脸服务通信异常");
        }
    }

    private void cancelRemoteOnlyIfActive() {
        int current = activeSessionId;
        activeSessionId = 0;
        IRearTrustFaceService svc = remoteService;
        if (current != 0 && svc != null) {
            try {
                svc.cancelAuthenticate(current);
            } catch (RemoteException ignored) {
            }
        }
    }

    private void handleAuthFinishedOnMain(int sessionId, int outcomeCode, int vendorCode, String message) {
        if (sessionId != 0 && activeSessionId != 0 && sessionId != activeSessionId) {
            return;
        }
        activeSessionId = 0;
        waitingServiceConnectForAuth = false;
        mainHandler.removeCallbacks(bindWatchdogRunnable);
        mainHandler.removeCallbacks(dismissPanelRunnable);

        Consumer<String> selfTestToast = this.pendingSelfTestToast;
        if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_SUCCEEDED) {
            String scope = this.pendingVehicleScope;
            Runnable authorizedRun = this.pendingAuthorizedAction;
            String actLabel = this.pendingActionLabel;

            this.pendingAuthorizedAction = null;
            this.pendingSelfTestToast = null;
            this.pendingSlotIndex = -1;

            if (!scope.isEmpty()) {
                passGate.grant(scope, SystemClock.elapsedRealtime());
            }
            updateUi(new FaceUiSnapshot(
                    FacePanelState.SUCCEEDED,
                    "✓ 人脸验证通过",
                    selfTestToast != null ? "后置镜头背屏刷脸工作正常" : ("正在执行「" + actLabel + "」…"),
                    false));
            mainHandler.postDelayed(dismissPanelRunnable, SUCCESS_PANEL_DISMISS_MS);
            scheduleIdleUnbind();

            if (selfTestToast != null) {
                selfTestToast.accept("✓ 背屏后摄人脸识别验证通过！");
            } else if (authorizedRun != null) {
                authorizedRun.run();
            }
            return;
        }

        if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_CANCELLED) {
            this.pendingSelfTestToast = null;
            updateUi(FaceUiSnapshot.IDLE);
            scheduleIdleUnbind();
            return;
        }

        boolean canRetry = (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_MISMATCH_FAILED
                || outcomeCode == XiaomiRearTrustFaceService.OUTCOME_TIMEOUT)
                && pendingAuthorizedAction != null;
        FacePanelState errState = canRetry ? FacePanelState.FAILED : FacePanelState.ERROR;
        String errTitle;
        String errHint;
        if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_NO_ENROLLED_FACES) {
            errTitle = "系统未录入人脸";
            errHint = "请在系统设置录入人脸，或切为免刷脸直控";
        } else if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_LOCKOUT) {
            errTitle = "识别次数达上限";
            errHint = "请翻转点亮主屏输入密码解锁";
        } else if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_MISMATCH_FAILED) {
            errTitle = "人脸不匹配";
            errHint = canRetry ? "请对准背屏旁镜头点「重试」" : "未识别到机主人脸，请对准后置镜头重试";
        } else if (outcomeCode == XiaomiRearTrustFaceService.OUTCOME_TIMEOUT) {
            errTitle = "人脸识别超时";
            errHint = canRetry ? "请看背屏旁镜头点「重试」" : "未在限定时间内检测到人脸";
        } else {
            errTitle = "背屏刷脸暂不可用";
            errHint = (message != null && !message.isEmpty()) ? message : "请翻转解锁或切为免刷脸直控";
        }

        if (selfTestToast != null) {
            this.pendingSelfTestToast = null;
            selfTestToast.accept("背屏刷脸自检：" + errTitle + "（" + errHint + "）");
        }
        if (!canRetry) {
            this.pendingAuthorizedAction = null;
            this.pendingSlotIndex = -1;
        }

        updateUi(new FaceUiSnapshot(errState, errTitle, errHint, canRetry));
        mainHandler.postDelayed(dismissPanelRunnable, TERMINAL_PANEL_DISMISS_MS);
        scheduleIdleUnbind();
    }

    private String currentScanTitle() {
        if (pendingSelfTestToast != null) {
            return "背屏人脸自检中…";
        }
        String clean = XiaomiRearEnhancementPolicy.shortenActionName(pendingActionLabel);
        return "刷脸确认「" + clean + "」";
    }

    private void updateUi(FaceUiSnapshot next) {
        FaceUiSnapshot safe = next == null ? FaceUiSnapshot.IDLE : next;
        if (safe.signature().equals(currentUi.signature())) {
            return;
        }
        currentUi = safe;
        onStateChanged.run();
    }

    private void scheduleIdleUnbind() {
        mainHandler.removeCallbacks(idleUnbindRunnable);
        mainHandler.postDelayed(idleUnbindRunnable, IDLE_UNBIND_DELAY_MS);
    }

    private void unbindChildServiceIfIdle() {
        if (activeSessionId != 0 || waitingServiceConnectForAuth) {
            return;
        }
        if (serviceBound) {
            try {
                appContext.unbindService(childConnection);
            } catch (RuntimeException ignored) {
            }
            serviceBound = false;
        }
        remoteService = null;
    }
}
