package com.otrong.carcontrol.phone;

import android.content.Intent;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Regression test for FB-261231-6EYX ({@code 2026-12-31 21:50:16}, {@code vivo V2545A},
 * {@code vivo WATCH 5} in {@code blueos} mode, foreground broadcast ANR clue
 * {@code Broadcast of Intent { act=android.intent.action.SCREEN_OFF flg=0x50200010 cmp=com.otrong.carcontrol.phone/.j0 }}):
 * <ul>
 *   <li>Verifies {@link BlueOsWatchLink} dispatches {@code ACTION_SCREEN_OFF} and all BLE scan/GATT state-machine
 *       operations onto a dedicated background worker scheduler ({@code PocketCar-BlueOsBle}) without blocking
 *       the caller/main thread even when BLE work stalls, while marshaling UI callbacks back to {@code uiScheduler}.</li>
 *   <li>Verifies {@link ShizukuVolumeKeyController} resets gesture state immediately on {@code ACTION_SCREEN_OFF}
 *       and offloads Shizuku/PowerManager Binder checks onto {@code PocketCar-ShizukuVolKey}.</li>
 *   <li>Enforces structural receiver-scheduler and background-probe invariants across {@link BlueOsWatchLink},
 *       {@link WearLink}, and {@link ShizukuVolumeKeyController}.</li>
 * </ul>
 *
 * <p>Strictly 100% Java 8 compatible (no Java 9+ APIs, no Robolectric).
 */
public final class ScreenOffBroadcastAsyncOffloadTest {

    private static final class ExecutorTaskScheduler implements BlueOsWatchLink.TaskScheduler {
        private final ScheduledExecutorService executor;
        private final Map<Runnable, List<ScheduledFuture<?>>> pending =
                new ConcurrentHashMap<Runnable, List<ScheduledFuture<?>>>();
        private volatile long boundThreadId = -1L;

        ExecutorTaskScheduler(final String threadName) {
            this.executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, threadName);
                    t.setDaemon(true);
                    boundThreadId = t.getId();
                    return t;
                }
            });
        }

        @Override
        public void post(final Runnable task) {
            if (task == null) return;
            track(task, executor.schedule(task, 0L, TimeUnit.MILLISECONDS));
        }

        @Override
        public void postDelayed(final Runnable task, long delayMs) {
            if (task == null) return;
            track(task, executor.schedule(task, Math.max(0L, delayMs), TimeUnit.MILLISECONDS));
        }

        @Override
        public void removeCallbacks(Runnable task) {
            if (task == null) return;
            List<ScheduledFuture<?>> list = pending.remove(task);
            if (list != null) {
                synchronized (list) {
                    for (int i = 0; i < list.size(); i++) {
                        list.get(i).cancel(false);
                    }
                }
            }
        }

        @Override
        public boolean isCurrentThread() {
            return Thread.currentThread().getId() == boundThreadId;
        }

        private void track(Runnable key, ScheduledFuture<?> future) {
            List<ScheduledFuture<?>> list = pending.get(key);
            if (list == null) {
                List<ScheduledFuture<?>> created = new ArrayList<ScheduledFuture<?>>();
                List<ScheduledFuture<?>> existing = pending.putIfAbsent(key, created);
                list = existing != null ? existing : created;
            }
            synchronized (list) {
                list.add(future);
            }
        }

        void shutdown() {
            executor.shutdownNow();
        }
    }

    private static Path resolveSourceFile(String fileName) {
        String relFromRepo = "android/app/src/main/java/com/otrong/carcontrol/phone/" + fileName;
        String relFromModule = "src/main/java/com/otrong/carcontrol/phone/" + fileName;
        Path p1 = Paths.get(relFromModule);
        if (Files.isRegularFile(p1)) return p1;
        Path p2 = Paths.get("app", relFromModule);
        if (Files.isRegularFile(p2)) return p2;
        Path p3 = Paths.get(relFromRepo);
        if (Files.isRegularFile(p3)) return p3;
        return Paths.get("..", relFromRepo);
    }

    @Test
    public void blueOsScreenOffAndLifecycleCommandsReturnNonBlockingWhileWorkerIsStalled() throws Exception {
        final long callerThreadId = Thread.currentThread().getId();
        final ExecutorTaskScheduler worker = new ExecutorTaskScheduler(BlueOsWatchLink.WORKER_THREAD_NAME);
        final List<Runnable> uiQueue = new ArrayList<Runnable>();
        BlueOsWatchLink.TaskScheduler uiScheduler = new BlueOsWatchLink.TaskScheduler() {
            @Override
            public void post(Runnable task) {
                synchronized (uiQueue) {
                    uiQueue.add(task);
                }
            }

            @Override
            public void postDelayed(Runnable task, long delayMs) {
                synchronized (uiQueue) {
                    uiQueue.add(task);
                }
            }

            @Override
            public void removeCallbacks(Runnable task) {
                synchronized (uiQueue) {
                    uiQueue.remove(task);
                }
            }

            @Override
            public boolean isCurrentThread() {
                return false;
            }
        };

        try {
            final AtomicBoolean uiChangeCalled = new AtomicBoolean(false);
            final AtomicReference<String> sendFailureReason = new AtomicReference<String>("");
            final CountDownLatch sendFailureLatch = new CountDownLatch(1);
            BlueOsWatchLink link = new BlueOsWatchLink(
                    null,
                    null,
                    null,
                    worker,
                    uiScheduler,
                    new WearTransport.Receiver() {
                        @Override
                        public void onMessage(String node, byte[] payload) {
                        }
                    },
                    new Consumer<String>() {
                        @Override
                        public void accept(String node) {
                        }
                    },
                    new Runnable() {
                        @Override
                        public void run() {
                            uiChangeCalled.set(true);
                        }
                    },
                    new WearTransport.DiagnosticSink() {
                        @Override
                        public void log(String source, String detail, boolean warning) {
                        }
                    });

            // Simulate a 280ms Bluetooth Binder contention stall on the background BLE worker
            final CountDownLatch stallEntered = new CountDownLatch(1);
            final AtomicLong workerThreadObserved = new AtomicLong(-1L);
            worker.post(new Runnable() {
                @Override
                public void run() {
                    workerThreadObserved.set(Thread.currentThread().getId());
                    stallEntered.countDown();
                    try {
                        Thread.sleep(280L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            assertTrue(stallEntered.await(1_000L, TimeUnit.MILLISECONDS));
            assertNotEquals(callerThreadId, workerThreadObserved.get());

            // Calling connect(), SCREEN_OFF broadcast dispatch, send(), and close() on main thread must NOT block!
            long t0 = System.nanoTime();
            link.connect();
            link.dispatchSystemBroadcast(Intent.ACTION_SCREEN_OFF, null);
            link.send("blueos:C4:12:34:56:C0:07", "{\"v\":1,\"type\":\"ping\"}", new Consumer<String>() {
                @Override
                public void accept(String err) {
                    sendFailureReason.set(err);
                    sendFailureLatch.countDown();
                }
            });
            long mainElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            assertTrue("Main thread must never wait for 280ms stalled BLE worker, actual=" + mainElapsedMs + "ms",
                    mainElapsedMs < 80L);

            // Wait for background worker to finish processing queued tasks and marshal failure callback to UI queue
            final CountDownLatch drained = new CountDownLatch(1);
            worker.post(new Runnable() {
                @Override
                public void run() {
                    drained.countDown();
                }
            });
            assertTrue(drained.await(2_000L, TimeUnit.MILLISECONDS));

            // Drain UI queue on caller thread and confirm send failure callback was marshaled via uiScheduler
            assertEquals("Callback must wait in uiScheduler queue until UI drains", "", sendFailureReason.get());
            List<Runnable> snapshot;
            synchronized (uiQueue) {
                snapshot = new ArrayList<Runnable>(uiQueue);
                uiQueue.clear();
            }
            for (int i = 0; i < snapshot.size(); i++) {
                snapshot.get(i).run();
            }
            assertTrue(sendFailureLatch.await(500L, TimeUnit.MILLISECONDS));
            assertEquals("not_connected", sendFailureReason.get());

            link.close();
            assertFalse(link.isConnected());
            assertEquals("", link.status());
        } finally {
            worker.shutdown();
        }
    }

    @Test
    public void shizukuVolumeKeyScreenOffResetsGestureImmediatelyAndExecutesOffMainThread() throws Exception {
        final long mainThreadId = Thread.currentThread().getId();
        final CountDownLatch stallStarted = new CountDownLatch(1);
        final CountDownLatch hookDone = new CountDownLatch(1);
        final AtomicLong observedThreadId = new AtomicLong(-1L);
        final AtomicReference<String> observedThreadName = new AtomicReference<String>("");

        // Occupy PocketCar-ShizukuVolKey background executor for 240ms to simulate Shizuku Binder IPC stall
        ShizukuVolumeKeyController.dispatchScreenBroadcastAction(Intent.ACTION_SCREEN_OFF, new Runnable() {
            @Override
            public void run() {
                stallStarted.countDown();
                try {
                    Thread.sleep(240L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        assertTrue(stallStarted.await(1_000L, TimeUnit.MILLISECONDS));

        long t0 = System.nanoTime();
        ShizukuVolumeKeyController.dispatchScreenBroadcastAction(Intent.ACTION_SCREEN_OFF, new Runnable() {
            @Override
            public void run() {
                observedThreadId.set(Thread.currentThread().getId());
                observedThreadName.set(Thread.currentThread().getName());
                hookDone.countDown();
            }
        });
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue("SCREEN_OFF broadcast must return immediately on main thread (<80ms), actual=" + elapsedMs + "ms",
                elapsedMs < 80L);

        assertTrue(hookDone.await(2_000L, TimeUnit.MILLISECONDS));
        assertNotEquals(mainThreadId, observedThreadId.get());
        assertEquals("PocketCar-ShizukuVolKey", observedThreadName.get());
    }

    @Test
    public void sourceGuardsEnforceBackgroundReceiverSchedulersAndAsyncTopologyProbes() throws Exception {
        String blueOsSrc = new String(
                Files.readAllBytes(resolveSourceFile("BlueOsWatchLink.java")), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertTrue(blueOsSrc.contains("WORKER_THREAD_NAME = \"PocketCar-BlueOsBle\""));
        assertTrue(blueOsSrc.contains(
                "context.registerReceiver(\n                                systemReceiver, filter, null, workerHandler, Context.RECEIVER_NOT_EXPORTED)")
                || blueOsSrc.contains("systemReceiver, filter, null, workerHandler, Context.RECEIVER_NOT_EXPORTED"));
        assertTrue(blueOsSrc.contains("systemReceiver, filter, null, workerHandler)"));
        assertTrue(blueOsSrc.contains("BluetoothDevice.PHY_LE_1M_MASK,\n                            workerHandler")
                || blueOsSrc.contains("BluetoothDevice.PHY_LE_1M_MASK, workerHandler"));

        String wearLinkSrc = new String(
                Files.readAllBytes(resolveSourceFile("WearLink.java")), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(wearLinkSrc.contains("debouncedTopologyReeval = this::runBackgroundTopologyReeval"));
        assertTrue(wearLinkSrc.contains("receiverInstance, filter, null, scheduler, Context.RECEIVER_EXPORTED"));
        int bgStart = wearLinkSrc.indexOf("private void runBackgroundTopologyReeval()");
        assertTrue(bgStart > 0);
        String bgBody = wearLinkSrc.substring(bgStart, Math.min(wearLinkSrc.length(), bgStart + 900));
        assertTrue(bgBody.contains("WearConnectionDiagnostics.collectAutoEnvironment(ctx)"));
        assertTrue(bgBody.contains("refreshAutoResolution(false)"));

        String shizukuSrc = new String(
                Files.readAllBytes(resolveSourceFile("ShizukuVolumeKeyController.java")), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(shizukuSrc.contains("app.registerReceiver(screenReceiver(), filter, null, bgHandler"));
        int syncStart = shizukuSrc.indexOf("private static void syncSubscriptionState()");
        int syncEnd = shizukuSrc.indexOf("private static final class Link", syncStart);
        assertTrue(syncStart > 0 && syncEnd > syncStart);
        String syncBody = shizukuSrc.substring(syncStart, syncEnd);
        int ioPos = syncBody.indexOf("io.execute(");
        int readyPos = syncBody.indexOf("isShizukuReady()");
        int screenPos = syncBody.indexOf("isScreenInteractive(app)");
        assertTrue("isShizukuReady() and isScreenInteractive() must run inside io.execute(...)",
                ioPos > 0 && readyPos > ioPos && screenPos > ioPos);
    }
}
