package com.otrong.carcontrol.phone;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayDeque;

/** One short observation per disconnect. All times use elapsed realtime. */
final class DepartureWalkDetector {
    static final long MIN_DEPARTURE_GRACE_MS = 8_000L;
    static final long MAX_OBSERVE_WINDOW_MS = 120_000L;
    static final long FIRST_FRAME_TIMEOUT_MS = 2_500L;
    static final long NO_SENSOR_DELAY_MS = 30_000L;

    enum WalkGateState {
        WAITING_MIN_GRACE, HOLDING_STATIONARY_OR_NEARBY, CONFIRMED_WALK_AWAY,
        ABANDONED_DWELL_TIMEOUT, DEGRADED_NO_SENSOR
    }

    /** Android-free. A lone impact never enters the rolling total. */
    static final class WalkCadenceTracker {
        private final long start;
        private final ArrayDeque<Long> steps = new ArrayDeque<>();
        private long lastSample = -1, lastPeak = -1, lastRawPeak = -1, segmentStart = -1, peakTime = -1;
        private int continuous;
        private float peak, valley;

        WalkCadenceTracker(long start) { this.start = start; }

        void onLinearAcceleration(long at, float magnitude) {
            if (at < start || at <= lastSample || !Float.isFinite(magnitude) || magnitude < 0) return;
            lastSample = at;
            if (peakTime < 0) {
                valley = Math.min(valley, magnitude);
                if (magnitude >= 1.15f && magnitude - valley >= .75f) {
                    peakTime = at;
                    peak = magnitude;
                }
            } else if (magnitude > peak) {
                peakTime = at;
                peak = magnitude;
            } else if (peak - magnitude >= .75f) {
                onHardwareStep(peakTime);
                peakTime = -1;
                valley = magnitude;
            }
        }

        void onHardwareStep(long at) {
            if (at < start || at <= lastRawPeak || at - start >= MAX_OBSERVE_WINDOW_MS) return;
            // Compare raw peaks too. Otherwise sustained 200 ms shaking aliases to 400 ms walking.
            long rawGap = at - lastRawPeak;
            boolean spike = lastRawPeak >= 0 && rawGap < 320L;
            lastRawPeak = at;
            if (spike) return;
            long previous = lastPeak;
            lastPeak = at;
            long dt = at - previous;
            if (previous < 0 || dt > 1_100L) {
                continuous = 1;
                segmentStart = at;
                return;
            }
            if (continuous == 1) steps.addLast(previous);
            steps.addLast(at);
            continuous++;
            expire(at);
        }

        private void expire(long now) {
            while (!steps.isEmpty() && now - steps.peekFirst() > 30_000L) steps.removeFirst();
        }

        int totalValidSteps() { return steps.size(); }
        long spanMs() { return steps.isEmpty() ? 0L : steps.peekLast() - steps.peekFirst(); }

        WalkGateState evaluate(long now) {
            if (now - start >= MAX_OBSERVE_WINDOW_MS) return WalkGateState.ABANDONED_DWELL_TIMEOUT;
            if (now - start < MIN_DEPARTURE_GRACE_MS) return WalkGateState.WAITING_MIN_GRACE;
            expire(now);
            int recent = 0;
            for (long step : steps) if (now >= step && now - step <= 5_000L) recent++;
            boolean continuousWalk = continuous >= 9 && lastPeak - segmentStart >= 3_800L
                    && now >= lastPeak && now - lastPeak <= 5_000L;
            if (continuousWalk || (steps.size() >= 13 && recent >= 5)) return WalkGateState.CONFIRMED_WALK_AWAY;
            return WalkGateState.HOLDING_STATIONARY_OR_NEARBY;
        }
    }

    private SensorManager sensors;
    private SensorEventListener listener;
    private Handler main;
    private Runnable firstFrameTimeout, endWindow;
    private boolean noSensor, confirmed;
    private WalkCadenceTracker tracker;
    private long startedAt = -1L;

    WalkGateState evaluate(long now) {
        if (tracker == null || now - startedAt >= MAX_OBSERVE_WINDOW_MS) return WalkGateState.ABANDONED_DWELL_TIMEOUT;
        if (confirmed) return WalkGateState.CONFIRMED_WALK_AWAY;
        return noSensor ? WalkGateState.DEGRADED_NO_SENSOR : tracker.evaluate(now);
    }

    boolean started() { return tracker != null; }
    boolean listening() { return listener != null; }
    int steps() { return tracker == null ? 0 : tracker.totalValidSteps(); }
    long spanMs() { return tracker == null ? 0L : tracker.spanMs(); }

    void ensureStarted(Context context, Handler handler, Runnable changed, long disconnectedAt, long now) {
        if (tracker != null && startedAt == disconnectedAt) return;
        stop();
        startedAt = disconnectedAt;
        tracker = new WalkCadenceTracker(disconnectedAt);
        main = handler;
        long remaining = MAX_OBSERVE_WINDOW_MS - (now - disconnectedAt);
        if (remaining <= 0L) return;
        try {
            sensors = context.getSystemService(SensorManager.class);
            if (sensors != null) {
                for (int type : new int[]{Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER}) {
                    Sensor sensor = sensors.getDefaultSensor(type);
                    if (sensor == null) continue;
                    listener = new MotionListener(now, type == Sensor.TYPE_ACCELEROMETER, changed);
                    if (sensors.registerListener(listener, sensor, 40_000, handler)) {
                        firstFrameTimeout = () -> {
                            noSensor = true;
                            unregister();
                            changed.run();
                        };
                        endWindow = () -> {
                            unregister();
                            changed.run();
                        };
                        handler.postDelayed(firstFrameTimeout, FIRST_FRAME_TIMEOUT_MS);
                        handler.postDelayed(endWindow, remaining);
                        return;
                    }
                    unregister();
                }
            }
        } catch (RuntimeException unavailable) {
            unregister();
        }
        noSensor = true;
    }

    private final class MotionListener implements SensorEventListener {
        private final boolean raw;
        private final Runnable changed;
        private final long since;
        private final float[] gravity = new float[3];
        private long last = -1L;

        MotionListener(long since, boolean raw, Runnable changed) {
            this.since = since;
            this.raw = raw;
            this.changed = changed;
        }

        @Override public void onSensorChanged(SensorEvent event) {
            if (listener != this || confirmed || event.values.length < 3) return;
            long at = event.timestamp / 1_000_000L;
            long now = SystemClock.elapsedRealtime();
            if (now - startedAt >= MAX_OBSERVE_WINDOW_MS) {
                unregister();
                changed.run();
                return;
            }
            if (at < since || at <= last || at > now) return;
            for (int i = 0; i < 3; i++) if (!Float.isFinite(event.values[i])) return;
            if (last < 0L) {
                if (now - since >= FIRST_FRAME_TIMEOUT_MS) return;
                main.removeCallbacks(firstFrameTimeout);
                if (raw) System.arraycopy(event.values, 0, gravity, 0, 3);
            }
            last = at;
            float squared = 0;
            for (int i = 0; i < 3; i++) {
                if (raw) gravity[i] += .2f * (event.values[i] - gravity[i]);
                float v = event.values[i] - gravity[i];
                squared += v * v;
            }
            tracker.onLinearAcceleration(at, (float) Math.sqrt(squared));
            if (tracker.evaluate(now) == WalkGateState.CONFIRMED_WALK_AWAY) {
                confirmed = true;
                unregister();
                changed.run();
            }
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    }

    private void unregister() {
        if (main != null && firstFrameTimeout != null) main.removeCallbacks(firstFrameTimeout);
        if (main != null && endWindow != null) main.removeCallbacks(endWindow);
        if (listener != null && sensors != null) {
            try { sensors.unregisterListener(listener); } catch (RuntimeException ignored) {}
        }
        listener = null;
        firstFrameTimeout = endWindow = null;
    }

    void stop() {
        unregister();
        main = null;
        sensors = null;
        tracker = null;
        startedAt = -1L;
        noSensor = false;
        confirmed = false;
    }
}
