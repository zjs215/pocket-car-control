package com.otrong.carcontrol.phone;

import android.os.Build;
import android.os.RemoteException;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shizuku 2.0 (F6) privileged {@code UserService} running as UID 2000 ({@code :volkey}) that
 * passively reads {@code /dev/input/event*} in <b>read-only</b> mode for {@code KEY_VOLUMEDOWN (114)}
 * key-down transitions while the phone screen is off near the vehicle.
 *
 * <p><b>Safety Redlines</b>:
 * <ul>
 *   <li>NEVER issues exclusive device-grab ioctls and NEVER opens {@code /dev/uinput}.</li>
 *   <li>NEVER listens to, intercepts, or acts on {@code KEY_POWER (116)} so Android's 5-press SOS
 *       emergency call and normal screen wake remain 100% untouched.</li>
 *   <li>Stops all reader threads immediately when {@link #stopWatching()} or {@link #destroy()} is
 *       called (e.g. as soon as the screen turns on or the user leaves the car).</li>
 * </ul>
 */
public final class VolumeKeyMonitorService extends IVolumeKeyMonitor.Stub {
    static final int EV_KEY = 0x01;
    static final int KEY_VOLUMEDOWN = 114;
    static final int KEY_POWER = 116;
    static final int KEY_VALUE_DOWN = 1;

    static final int INPUT_EVENT_SIZE_64 = 24;
    static final int INPUT_EVENT_SIZE_32 = 16;
    private static final int MAX_WATCHED_NODES = 6;

    /** Decoded Linux {@code struct input_event} type/code/value tuple. */
    static final class DecodedInputEvent {
        final int type;
        final int code;
        final int value;

        DecodedInputEvent(int type, int code, int value) {
            this.type = type;
            this.code = code;
            this.value = value;
        }

        boolean isVolumeDownKeyPress() {
            return type == EV_KEY && code == KEY_VOLUMEDOWN && value == KEY_VALUE_DOWN;
        }
    }

    private final Object lock = new Object();
    private final AtomicBoolean watching = new AtomicBoolean(false);
    private final List<FileInputStream> openStreams = new ArrayList<FileInputStream>();
    private final List<Thread> readerThreads = new ArrayList<Thread>();
    private volatile IVolumeKeyCallback activeCallback;

    public VolumeKeyMonitorService() {}

    @Override
    public boolean startWatching(IVolumeKeyCallback callback) {
        if (callback == null) return false;
        synchronized (lock) {
            stopWatchingLocked();
            List<File> nodes = discoverCandidateEventNodes();
            if (nodes.isEmpty()) {
                return false;
            }
            activeCallback = callback;
            watching.set(true);
            final boolean abi64 = is64BitProcess();
            final int frameSize = abi64 ? INPUT_EVENT_SIZE_64 : INPUT_EVENT_SIZE_32;
            int startedCount = 0;

            for (int i = 0; i < nodes.size() && startedCount < MAX_WATCHED_NODES; i++) {
                final File node = nodes.get(i);
                try {
                    final FileInputStream fis = new FileInputStream(node);
                    openStreams.add(fis);
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            readLoop(fis, frameSize, abi64);
                        }
                    }, "pcc-evdev-" + node.getName());
                    t.setDaemon(true);
                    readerThreads.add(t);
                    t.start();
                    startedCount++;
                } catch (Throwable ignored) {
                }
            }
            if (startedCount == 0) {
                stopWatchingLocked();
                return false;
            }
            return true;
        }
    }

    @Override
    public void stopWatching() {
        synchronized (lock) {
            stopWatchingLocked();
        }
    }

    @Override
    public void destroy() {
        stopWatching();
        System.exit(0);
    }

    private void stopWatchingLocked() {
        watching.set(false);
        activeCallback = null;
        for (int i = 0; i < openStreams.size(); i++) {
            try {
                openStreams.get(i).close();
            } catch (Throwable ignored) {
            }
        }
        openStreams.clear();
        for (int i = 0; i < readerThreads.size(); i++) {
            try {
                readerThreads.get(i).interrupt();
            } catch (Throwable ignored) {
            }
        }
        readerThreads.clear();
    }

    private void readLoop(FileInputStream fis, int frameSize, boolean is64Bit) {
        byte[] buf = new byte[frameSize];
        while (watching.get()) {
            try {
                int offset = 0;
                while (offset < frameSize) {
                    int n = fis.read(buf, offset, frameSize - offset);
                    if (n < 0) return;
                    offset += n;
                }
                DecodedInputEvent ev = parseInputEventFrame(buf, frameSize, is64Bit);
                if (ev != null && ev.isVolumeDownKeyPress()) {
                    IVolumeKeyCallback cb = activeCallback;
                    if (cb != null) {
                        try {
                            cb.onVolumeDownPressed(SystemClock.elapsedRealtime());
                        } catch (RemoteException deadPeer) {
                            stopWatching();
                            return;
                        }
                    }
                }
            } catch (Throwable closedOrInterrupted) {
                return;
            }
        }
    }

    /**
     * Parses a raw little-endian Linux {@code struct input_event} binary frame (24 bytes on 64-bit
     * kernels/userspace, 16 bytes on 32-bit). Explicitly ignores {@code KEY_POWER (116)}.
     */
    static DecodedInputEvent parseInputEventFrame(byte[] frame, int length, boolean is64Bit) {
        int expected = is64Bit ? INPUT_EVENT_SIZE_64 : INPUT_EVENT_SIZE_32;
        if (frame == null || length < expected || frame.length < expected) {
            return null;
        }
        int base = is64Bit ? 16 : 8;
        int type = (frame[base] & 0xFF) | ((frame[base + 1] & 0xFF) << 8);
        int code = (frame[base + 2] & 0xFF) | ((frame[base + 3] & 0xFF) << 8);
        int value = (frame[base + 4] & 0xFF)
                | ((frame[base + 5] & 0xFF) << 8)
                | ((frame[base + 6] & 0xFF) << 16)
                | ((frame[base + 7] & 0xFF) << 24);
        if (code == KEY_POWER) {
            return null;
        }
        return new DecodedInputEvent(type, code, value);
    }

    /**
     * Selects candidate hardware key {@code eventN} device names from {@code /proc/bus/input/devices}
     * text, filtering out touchscreens, motion sensors, and audio jacks to minimize reader threads.
     */
    static List<String> selectKeyEventNodeNamesFromProc(String procBusInputDevices) {
        if (procBusInputDevices == null || procBusInputDevices.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> selected = new ArrayList<String>();
        String[] blocks = procBusInputDevices.split("\r?\n\r?\n");
        for (int i = 0; i < blocks.length; i++) {
            String block = blocks[i];
            if (block == null || block.trim().isEmpty()) continue;
            String lower = block.toLowerCase(Locale.ROOT);
            if (lower.contains("touchscreen")
                    || lower.contains("goodix_ts")
                    || lower.contains("fts_ts")
                    || lower.contains("synaptics")
                    || lower.contains("accelerometer")
                    || lower.contains("gyroscope")
                    || lower.contains("headset")
                    || lower.contains("uinput")) {
                continue;
            }
            boolean hasEvKey = false;
            String eventNode = "";
            String[] lines = block.split("\r?\n");
            for (int j = 0; j < lines.length; j++) {
                String line = lines[j].trim();
                if (line.startsWith("H: Handlers=")) {
                    String[] tokens = line.substring("H: Handlers=".length()).trim().split("\\s+");
                    for (int k = 0; k < tokens.length; k++) {
                        if (tokens[k].startsWith("event")) {
                            eventNode = tokens[k];
                            break;
                        }
                    }
                } else if (line.startsWith("B: EV=")) {
                    String hex = line.substring("B: EV=".length()).trim();
                    try {
                        long mask = Long.parseUnsignedLong(hex, 16);
                        hasEvKey = (mask & (1L << EV_KEY)) != 0L;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            if (hasEvKey && !eventNode.isEmpty() && !selected.contains(eventNode)) {
                selected.add(eventNode);
                if (selected.size() >= MAX_WATCHED_NODES) break;
            }
        }
        return selected;
    }

    private static List<File> discoverCandidateEventNodes() {
        List<File> files = new ArrayList<File>();
        File procFile = new File("/proc/bus/input/devices");
        if (procFile.isFile() && procFile.canRead()) {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(procFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            } catch (Throwable ignored) {
            }
            List<String> names = selectKeyEventNodeNamesFromProc(sb.toString());
            for (int i = 0; i < names.size(); i++) {
                File f = new File("/dev/input", names.get(i));
                if (f.exists() && f.canRead()) {
                    files.add(f);
                }
            }
        }
        if (!files.isEmpty()) {
            return files;
        }
        for (int i = 0; i < 12 && files.size() < MAX_WATCHED_NODES; i++) {
            File f = new File("/dev/input/event" + i);
            if (f.exists() && f.canRead()) {
                files.add(f);
            }
        }
        return files;
    }

    private static boolean is64BitProcess() {
        try {
            if (Build.SUPPORTED_64_BIT_ABIS != null && Build.SUPPORTED_64_BIT_ABIS.length > 0) {
                return android.os.Process.is64Bit();
            }
            return false;
        } catch (Throwable fallback) {
            String arch = System.getProperty("os.arch", "");
            return arch.contains("64");
        }
    }
}
