package com.otrong.carcontrol.phone;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Isolated ultra-lightweight child-process service ({@code android:process="com.xiaomi.subscreencenter"})
 * bridging Xiaomi HyperOS {@code com.xiaomi.trustservice} rear-camera face authentication.
 *
 * <p>HyperOS {@code com.xiaomi.trustservice.face.FaceManagerProxy} validates callers by checking
 * whether the binding process name equals {@code "com.xiaomi.subscreencenter"}. Running only this
 * non-exported on-demand service inside {@code android:process="com.xiaomi.subscreencenter"} (while
 * {@link GarageApp#onCreate()} short-circuits non-primary processes immediately) keeps the main app
 * process, {@code ShizukuProvider}, widget host, and BLE daemons 100% isolated and ensures zero
 * background standby memory when face recognition is idle.
 */
public final class XiaomiRearTrustFaceService extends Service {

    static final String TRUST_SERVICE_PACKAGE = "com.xiaomi.trustservice";
    static final String FACE_PROXY_ACTION = "com.xiaomi.trustservice.face.FaceManagerProxy";
    static final String FACE_PROXY_IMPL_CLASS = "com.xiaomi.trustservice.face.FaceManagerProxyImpl";

    static final String DESCRIPTOR_FACE_MANAGER = "com.xiaomi.trustservice.face.FaceManagerProxy";
    static final String DESCRIPTOR_AUTH_CALLBACK = "com.xiaomi.trustservice.face.AuthenticationCallbackProxy";
    static final String DESCRIPTOR_CANCEL_SIGNAL = "com.xiaomi.trustservice.face.CancellationSignalProxy";

    static final int TX_GET_ENROLLED = 1;
    static final int TX_AUTHENTICATE = 2;
    static final int TX_CANCEL_SIGNAL = 1;

    static final int CB_ON_ERROR = 1;
    static final int CB_ON_HELP = 2;
    static final int CB_ON_SUCCEEDED = 3;
    static final int CB_ON_FAILED = 4;

    static final int ENROLL_STATUS_HAS_FACES = 1;
    static final int ENROLL_STATUS_NO_FACES = 0;
    static final int ENROLL_STATUS_SERVICE_UNAVAILABLE = -1;

    static final int OUTCOME_SUCCEEDED = 1;
    static final int OUTCOME_MISMATCH_FAILED = 2;
    static final int OUTCOME_NO_ENROLLED_FACES = 3;
    static final int OUTCOME_LOCKOUT = 4;
    static final int OUTCOME_SERVICE_UNAVAILABLE = 5;
    static final int OUTCOME_ERROR = 6;
    static final int OUTCOME_TIMEOUT = 7;
    static final int OUTCOME_CANCELLED = 8;

    static final long BIND_TRUST_TIMEOUT_MS = 2_200L;
    static final long AUTH_WATCHDOG_TIMEOUT_MS = 12_000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pcc-rear-trust-face");
        t.setDaemon(true);
        return t;
    });

    private final Object lock = new Object();
    private IBinder trustFaceBinder;
    private boolean trustServiceBound;
    private CountDownLatch pendingConnectLatch;

    private int activeSessionId = 0;
    private IBinder activeCancelSignal;
    private IRearTrustFaceCallback activeClientCallback;

    private final Runnable authWatchdogRunnable = () -> {
        int timedOutSession;
        IRearTrustFaceCallback cb;
        synchronized (lock) {
            if (activeSessionId == 0) {
                return;
            }
            timedOutSession = activeSessionId;
            cb = activeClientCallback;
            cancelActiveSignalLocked();
            activeSessionId = 0;
            activeClientCallback = null;
        }
        deliverOutcome(cb, timedOutSession, OUTCOME_TIMEOUT, 0, "人脸识别超时，请对准背屏镜头重试");
    };

    private final ServiceConnection trustConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            CountDownLatch latch;
            synchronized (lock) {
                trustFaceBinder = service;
                latch = pendingConnectLatch;
            }
            if (latch != null) {
                latch.countDown();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            int lostSession;
            IRearTrustFaceCallback cb;
            synchronized (lock) {
                trustFaceBinder = null;
                lostSession = activeSessionId;
                cb = activeClientCallback;
                activeCancelSignal = null;
                activeSessionId = 0;
                activeClientCallback = null;
            }
            mainHandler.removeCallbacks(authWatchdogRunnable);
            if (lostSession != 0) {
                deliverOutcome(cb, lostSession, OUTCOME_SERVICE_UNAVAILABLE, -1, "系统人脸服务连接中断");
            }
        }
    };

    static boolean isLockoutVendorErrorCode(int errCode) {
        return errCode == 7 || errCode == 9;
    }

    static int classifyErrorOutcome(int errCode) {
        return isLockoutVendorErrorCode(errCode) ? OUTCOME_LOCKOUT : OUTCOME_ERROR;
    }

    static String formatVendorErrorMessage(int errCode) {
        if (isLockoutVendorErrorCode(errCode)) {
            return "识别失败次数已达上限，请翻转主屏解锁";
        }
        if (errCode == 5) {
            return "人脸识别已取消";
        }
        if (errCode == 1 || errCode == 2) {
            return "后置相机暂忙，请稍后重试";
        }
        return "人脸识别不可用（" + errCode + "）";
    }

    static int evaluateEnrolledArray(int[] enrolledIds) {
        return (enrolledIds != null && enrolledIds.length > 0)
                ? ENROLL_STATUS_HAS_FACES
                : ENROLL_STATUS_NO_FACES;
    }

    static Intent buildImplicitTrustServiceIntent() {
        return new Intent(FACE_PROXY_ACTION).setPackage(TRUST_SERVICE_PACKAGE);
    }

    static Intent buildExplicitTrustServiceIntent() {
        Intent intent = new Intent(FACE_PROXY_ACTION);
        intent.setComponent(new ComponentName(TRUST_SERVICE_PACKAGE, FACE_PROXY_IMPL_CLASS));
        return intent;
    }

    private void enforceSameUidCaller() {
        int callingUid = Binder.getCallingUid();
        int myUid = Process.myUid();
        if (callingUid != myUid) {
            throw new SecurityException("Unauthorized caller UID: " + callingUid);
        }
    }

    private final IRearTrustFaceService.Stub binderStub = new IRearTrustFaceService.Stub() {
        @Override
        public int checkEnrolledFaceStatus() {
            enforceSameUidCaller();
            IBinder remote = ensureTrustFaceBinderConnected();
            if (remote == null) {
                return ENROLL_STATUS_SERVICE_UNAVAILABLE;
            }
            return queryEnrolledStatusOnBinder(remote);
        }

        @Override
        public void startAuthenticate(int sessionId, IRearTrustFaceCallback callback) {
            enforceSameUidCaller();
            if (sessionId == 0 || callback == null) {
                return;
            }
            worker.execute(() -> executeAuthenticateOnWorker(sessionId, callback));
        }

        @Override
        public void cancelAuthenticate(int sessionId) {
            enforceSameUidCaller();
            mainHandler.removeCallbacks(authWatchdogRunnable);
            synchronized (lock) {
                if (sessionId != 0 && activeSessionId != 0 && activeSessionId != sessionId) {
                    return;
                }
                cancelActiveSignalLocked();
                activeSessionId = 0;
                activeClientCallback = null;
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        // Exported=false enforces same-app binding at ActivityManager level;
        // each Stub method also calls enforceSameUidCaller() on the Binder transaction thread.
        return binderStub;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        teardownAll();
        return false;
    }

    @Override
    public void onDestroy() {
        teardownAll();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void teardownAll() {
        mainHandler.removeCallbacks(authWatchdogRunnable);
        synchronized (lock) {
            cancelActiveSignalLocked();
            activeSessionId = 0;
            activeClientCallback = null;
            if (trustServiceBound) {
                try {
                    unbindService(trustConnection);
                } catch (RuntimeException ignored) {
                }
                trustServiceBound = false;
            }
            trustFaceBinder = null;
            if (pendingConnectLatch != null) {
                pendingConnectLatch.countDown();
                pendingConnectLatch = null;
            }
        }
    }

    private IBinder ensureTrustFaceBinderConnected() {
        CountDownLatch latchToWait = null;
        synchronized (lock) {
            if (trustFaceBinder != null && trustFaceBinder.isBinderAlive()) {
                return trustFaceBinder;
            }
            trustFaceBinder = null;
            if (pendingConnectLatch != null) {
                latchToWait = pendingConnectLatch;
            } else {
                CountDownLatch created = new CountDownLatch(1);
                pendingConnectLatch = created;
                latchToWait = created;
                boolean bound = tryBindTrustServiceLocked();
                if (!bound) {
                    pendingConnectLatch = null;
                    created.countDown();
                    return null;
                }
            }
        }
        try {
            latchToWait.await(BIND_TRUST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (lock) {
            if (pendingConnectLatch == latchToWait) {
                pendingConnectLatch = null;
            }
            return (trustFaceBinder != null && trustFaceBinder.isBinderAlive()) ? trustFaceBinder : null;
        }
    }

    private boolean tryBindTrustServiceLocked() {
        if (trustServiceBound) {
            try {
                unbindService(trustConnection);
            } catch (RuntimeException ignored) {
            }
            trustServiceBound = false;
        }
        try {
            if (bindService(buildImplicitTrustServiceIntent(), trustConnection, Context.BIND_AUTO_CREATE)) {
                trustServiceBound = true;
                return true;
            }
        } catch (RuntimeException ignored) {
        }
        try {
            if (bindService(buildExplicitTrustServiceIntent(), trustConnection, Context.BIND_AUTO_CREATE)) {
                trustServiceBound = true;
                return true;
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private static int queryEnrolledStatusOnBinder(IBinder remote) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR_FACE_MANAGER);
            boolean ok = remote.transact(TX_GET_ENROLLED, data, reply, 0);
            if (!ok) {
                return ENROLL_STATUS_SERVICE_UNAVAILABLE;
            }
            reply.readException();
            int[] faceIds = reply.createIntArray();
            return evaluateEnrolledArray(faceIds);
        } catch (Exception e) {
            return ENROLL_STATUS_SERVICE_UNAVAILABLE;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private void executeAuthenticateOnWorker(int sessionId, IRearTrustFaceCallback callback) {
        mainHandler.removeCallbacks(authWatchdogRunnable);
        synchronized (lock) {
            cancelActiveSignalLocked();
            activeSessionId = sessionId;
            activeClientCallback = callback;
        }

        IBinder remote = ensureTrustFaceBinderConnected();
        if (remote == null) {
            finishSessionIfCurrent(sessionId, OUTCOME_SERVICE_UNAVAILABLE, -1, "未检测到系统背屏人脸服务");
            return;
        }

        int enrollStatus = queryEnrolledStatusOnBinder(remote);
        if (enrollStatus == ENROLL_STATUS_NO_FACES) {
            finishSessionIfCurrent(sessionId, OUTCOME_NO_ENROLLED_FACES, 0, "系统尚未录入人脸数据");
            return;
        }
        if (enrollStatus != ENROLL_STATUS_HAS_FACES) {
            finishSessionIfCurrent(sessionId, OUTCOME_SERVICE_UNAVAILABLE, -1, "无法读取系统人脸状态");
            return;
        }

        Binder authCallbackStub = new FaceAuthCallbackStub(sessionId);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        IBinder cancelSignal = null;
        try {
            data.writeInterfaceToken(DESCRIPTOR_FACE_MANAGER);
            data.writeStrongBinder(authCallbackStub);
            boolean ok = remote.transact(TX_AUTHENTICATE, data, reply, 0);
            if (!ok) {
                finishSessionIfCurrent(sessionId, OUTCOME_SERVICE_UNAVAILABLE, -1, "发起背屏人脸认证失败");
                return;
            }
            reply.readException();
            cancelSignal = reply.readStrongBinder();
        } catch (Exception e) {
            finishSessionIfCurrent(sessionId, OUTCOME_ERROR, -2, "背屏人脸服务调用异常");
            return;
        } finally {
            reply.recycle();
            data.recycle();
        }

        boolean cancelledWhileStarting = false;
        synchronized (lock) {
            if (activeSessionId == sessionId) {
                activeCancelSignal = cancelSignal;
            } else {
                cancelledWhileStarting = true;
            }
        }
        if (cancelledWhileStarting) {
            invokeRemoteCancel(cancelSignal);
            return;
        }
        mainHandler.postDelayed(authWatchdogRunnable, AUTH_WATCHDOG_TIMEOUT_MS);
    }

    private void finishSessionIfCurrent(int sessionId, int outcomeCode, int vendorCode, String message) {
        IRearTrustFaceCallback cb;
        synchronized (lock) {
            if (activeSessionId != sessionId) {
                return;
            }
            cb = activeClientCallback;
            activeCancelSignal = null;
            activeSessionId = 0;
            activeClientCallback = null;
        }
        mainHandler.removeCallbacks(authWatchdogRunnable);
        deliverOutcome(cb, sessionId, outcomeCode, vendorCode, message);
    }

    private void notifyHelpIfCurrent(int sessionId, int helpCode) {
        IRearTrustFaceCallback cb;
        synchronized (lock) {
            if (activeSessionId != sessionId) {
                return;
            }
            cb = activeClientCallback;
        }
        if (cb != null) {
            try {
                cb.onFaceAuthHelp(sessionId, helpCode);
            } catch (RemoteException ignored) {
            }
        }
    }

    private void cancelActiveSignalLocked() {
        IBinder cancel = activeCancelSignal;
        activeCancelSignal = null;
        if (cancel != null) {
            invokeRemoteCancel(cancel);
        }
    }

    private static void invokeRemoteCancel(IBinder cancelBinder) {
        if (cancelBinder == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR_CANCEL_SIGNAL);
            cancelBinder.transact(TX_CANCEL_SIGNAL, data, reply, 0);
        } catch (Exception ignored) {
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void deliverOutcome(
            IRearTrustFaceCallback cb,
            int sessionId,
            int outcomeCode,
            int vendorCode,
            String message) {
        if (cb == null) return;
        try {
            cb.onFaceAuthResult(sessionId, outcomeCode, vendorCode, message == null ? "" : message);
        } catch (RemoteException ignored) {
        }
    }

    private final class FaceAuthCallbackStub extends Binder {
        private final int sessionId;

        FaceAuthCallbackStub(int sessionId) {
            this.sessionId = sessionId;
            attachInterface(null, DESCRIPTOR_AUTH_CALLBACK);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) {
                    reply.writeString(DESCRIPTOR_AUTH_CALLBACK);
                }
                return true;
            }
            switch (code) {
                case CB_ON_ERROR: {
                    data.enforceInterface(DESCRIPTOR_AUTH_CALLBACK);
                    int errCode = data.readInt();
                    if (reply != null) reply.writeNoException();
                    if (errCode == 5) {
                        finishSessionIfCurrent(sessionId, OUTCOME_CANCELLED, errCode, "人脸识别已取消");
                    } else {
                        finishSessionIfCurrent(
                                sessionId,
                                classifyErrorOutcome(errCode),
                                errCode,
                                formatVendorErrorMessage(errCode));
                    }
                    return true;
                }
                case CB_ON_HELP: {
                    data.enforceInterface(DESCRIPTOR_AUTH_CALLBACK);
                    int helpCode = data.readInt();
                    if (reply != null) reply.writeNoException();
                    notifyHelpIfCurrent(sessionId, helpCode);
                    return true;
                }
                case CB_ON_SUCCEEDED: {
                    data.enforceInterface(DESCRIPTOR_AUTH_CALLBACK);
                    if (reply != null) reply.writeNoException();
                    finishSessionIfCurrent(sessionId, OUTCOME_SUCCEEDED, 0, "人脸识别通过");
                    return true;
                }
                case CB_ON_FAILED: {
                    data.enforceInterface(DESCRIPTOR_AUTH_CALLBACK);
                    if (reply != null) reply.writeNoException();
                    // Note: Xiaomi trustservice stops the single-shot auth attempt on CB_ON_FAILED,
                    // allowing the user to tap retry cleanly without holding the camera open indefinitely.
                    synchronized (lock) {
                        cancelActiveSignalLocked();
                    }
                    finishSessionIfCurrent(sessionId, OUTCOME_MISMATCH_FAILED, 0, "人脸不匹配，请对准后摄重试");
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    }
}
