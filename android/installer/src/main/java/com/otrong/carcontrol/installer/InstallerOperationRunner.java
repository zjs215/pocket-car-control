package com.otrong.carcontrol.installer;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Coordinates single-flight cancellable installer operations with timeout deadlines,
 * stream/socket cancellation, and main-thread progress callbacks.
 */
final class InstallerOperationRunner {
    interface UiHost {
        void hideSoftKeyboard();
        void onBusyChanged(boolean busy);
        void onStatus(String message);
        void onProgress(String stage, int percent);
        void onStopping(String message);
        boolean isActivityDestroyed();
        void runOnUi(Runnable task);
    }

    interface Work<T> {
        T run(Operation operation) throws Exception;
    }

    interface TimeoutHandler {
        void onTimeout(String lastStage);
    }

    private final UiHost ui;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService versionWorker = Executors.newFixedThreadPool(2);
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor();
    private Operation current;

    InstallerOperationRunner(UiHost ui) {
        this.ui = ui;
    }

    ExecutorService worker() {
        return worker;
    }

    ExecutorService versionWorker() {
        return versionWorker;
    }

    ScheduledExecutorService deadlines() {
        return deadlines;
    }

    boolean isBusy() {
        return current != null;
    }

    void stopCurrent(boolean timeout) {
        if (current != null) current.stop(timeout);
    }

    void shutdown() {
        stopCurrent(false);
        worker.shutdownNow();
        versionWorker.shutdownNow();
        deadlines.shutdown();
    }

    static String failureMessage(Exception failure, String fallback) {
        return failure instanceof InstallFailure ? failure.getMessage() : fallback;
    }

    void start(String initial, String fallback, int seconds, Work<String> work) {
        runOperation(initial, fallback, seconds, false, work, ui::onStatus, ignored -> {});
    }

    <T> void runOperation(String initial, String fallback, int seconds, boolean readingLog,
                          Work<T> work, Consumer<T> onSuccess, Consumer<T> onDiscard) {
        runOperation(initial, seconds, readingLog, work, onSuccess, onDiscard,
                failure -> ui.onStatus(failureMessage(failure, fallback)), null);
    }

    <T> void runOperation(String initial, int seconds, boolean readingLog,
                          Work<T> work, Consumer<T> onSuccess, Consumer<T> onDiscard,
                          Consumer<Exception> onFailure) {
        runOperationOn(worker, initial, seconds, readingLog, work, onSuccess, onDiscard, onFailure, null);
    }

    <T> void runOperation(String initial, int seconds, boolean readingLog,
                          Work<T> work, Consumer<T> onSuccess, Consumer<T> onDiscard,
                          Consumer<Exception> onFailure, TimeoutHandler onTimeout) {
        runOperationOn(worker, initial, seconds, readingLog, work, onSuccess, onDiscard, onFailure, onTimeout);
    }

    <T> void runOperationOn(ExecutorService executor, String initial, int seconds, boolean readingLog,
                            Work<T> work, Consumer<T> onSuccess, Consumer<T> onDiscard,
                            Consumer<Exception> onFailure) {
        runOperationOn(executor, initial, seconds, readingLog, work, onSuccess, onDiscard, onFailure, null);
    }

    <T> void runOperationOn(ExecutorService executor, String initial, int seconds, boolean readingLog,
                            Work<T> work, Consumer<T> onSuccess, Consumer<T> onDiscard,
                            Consumer<Exception> onFailure, TimeoutHandler onTimeout) {
        if (current != null) return;
        ui.hideSoftKeyboard();
        Operation operation = new Operation(readingLog, initial);
        current = operation;
        ui.onBusyChanged(true);
        ui.onStatus(initial);
        operation.timer = deadlines.schedule(() -> operation.stop(true), seconds, TimeUnit.SECONDS);
        executor.execute(() -> {
            operation.thread = Thread.currentThread();
            T value = null;
            Exception error = null;
            try {
                value = work.run(operation);
            } catch (Exception failure) {
                error = failure;
            } finally {
                operation.timer.cancel(false);
                operation.connection = null;
                operation.thread = null;
            }
            T result = value;
            Exception failure = error;
            ui.runOnUi(() -> {
                if (current != operation || ui.isActivityDestroyed()) {
                    if (result != null) onDiscard.accept(result);
                    return;
                }
                current = null;
                ui.onBusyChanged(false);
                if (operation.stopped) {
                    if (result != null) onDiscard.accept(result);
                    if (readingLog) {
                        ui.onStatus(operation.timedOut ? "读取日志超时，请重新选择 ZIP。" : "已停止读取日志。");
                    } else if (operation.timedOut) {
                        if (onTimeout != null) {
                            onTimeout.onTimeout(operation.lastStage());
                        } else {
                            ui.onStatus("操作超时。请先在穿戴设备上查看安装状态。");
                        }
                    } else {
                        ui.onStatus("已停止等待。若安装包已发送，请在穿戴设备上查看安装状态。");
                    }
                } else if (failure != null) {
                    onFailure.accept(failure);
                } else {
                    onSuccess.accept(result);
                }
            });
        });
    }

    final class Operation {
        private final boolean readingLog;
        private volatile String lastStage;
        private volatile Thread thread;
        private volatile Closeable connection;
        private volatile boolean stopped;
        private volatile boolean timedOut;
        private volatile BandDiagnostics.Trace bandTrace = BandDiagnostics.Trace.OFF;
        private ScheduledFuture<?> timer;

        Operation(boolean readingLog, String initialStage) {
            this.readingLog = readingLog;
            this.lastStage = initialStage == null ? "" : initialStage;
        }

        String lastStage() {
            return lastStage;
        }

        void setBandTrace(BandDiagnostics.Trace trace) {
            this.bandTrace = trace == null ? BandDiagnostics.Trace.OFF : trace;
        }

        void attach(Closeable channel) throws InterruptedException {
            connection = channel;
            if (stopped) throw new InterruptedException();
        }

        void report(String stage, int percent) {
            if (stage != null && !stage.isEmpty()) {
                lastStage = stage;
            }
            ui.runOnUi(() -> {
                if (current != this || stopped) return;
                ui.onProgress(stage, percent);
            });
        }

        synchronized void stop(boolean timeout) {
            if (stopped) return;
            stopped = true;
            timedOut = timeout;
            bandTrace.event("operation.stop", "timeout", timeout);
            ui.runOnUi(() -> {
                if (current == this && !ui.isActivityDestroyed()) {
                    ui.onStopping(readingLog ? "正在停止读取日志。"
                            : timeout ? "操作超时，正在结束任务…" : "正在断开连接。");
                }
            });
            Thread running = thread;
            if (running != null) running.interrupt();
            Closeable channel = connection;
            if (channel != null) {
                deadlines.execute(() -> {
                    try {
                        channel.close();
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }
}
