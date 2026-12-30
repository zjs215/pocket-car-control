package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.handheld.SuperSwitchDrawables;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Discovers nearby Classic &amp; BLE wearable devices inside a 28dp HyperOS / MIUIX floating bottom
 * sheet with a {@code SuperSwitch} filter and live RSSI signal badges.
 */
@SuppressLint("MissingPermission")
final class NearbyBandPicker {
    private static final long DISCOVERY_LIMIT_MS = 16000;
    private static final long LE_LIMIT_MS = 7000;
    private static final long RENDER_INTERVAL_MS = 250;

    record Entry(String address, String name, boolean paired, int signal) {
        String displayTitle() {
            return name.isEmpty() ? "未广播名称的设备" : name;
        }

        String label() {
            return displayTitle() + "\n" + address + (paired ? "  ·  已配对" : "");
        }
    }

    static String formatSignalBadge(int rssi, boolean paired) {
        if (paired) {
            return (rssi > -120 && rssi < 0) ? "已配对 · " + rssi + " dBm" : "已配对";
        }
        if (rssi > -120 && rssi < 0) {
            return rssi + " dBm";
        }
        return "";
    }

    private final Activity activity;
    private final InstallerMiuixPrimitives.Palette palette;
    private final BluetoothAdapter bluetooth;
    private final String expectedAddress;
    private final Predicate<String> hasLogAddress;
    private final boolean reconnect;
    private final Consumer<Entry> select;
    private final Runnable choosePaired;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Entry> devices = new HashMap<>();
    private final List<Entry> displayed = new ArrayList<>();
    private final LinearLayout customPanel;
    private final TextView help;
    private final Switch filterXiaomi;
    private final LinearLayout rowsContainer;
    private InstallerBottomSheet.Handle sheetHandle;
    private Button rescanButton;
    private final Runnable endDiscovery = this::startLeFallback;
    private final Runnable endLe = this::finish;
    private final Runnable updateRows = this::render;
    private boolean discovering;
    private boolean ownsDiscovery;
    private boolean receiverRegistered;
    private boolean closed;
    private boolean renderScheduled;
    private BluetoothLeScanner leScanner;
    private ScanCallback leCallback;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!discovering) return;
            if (BluetoothDevice.ACTION_FOUND.equals(intent.getAction())) {
                BluetoothDevice device = discoveredDevice(intent);
                if (device != null) {
                    add(device, intent.getStringExtra(BluetoothDevice.EXTRA_NAME),
                            intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE));
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(intent.getAction())) {
                startLeFallback();
            }
        }
    };

    NearbyBandPicker(Activity activity,
                     InstallerMiuixPrimitives.Palette palette,
                     BluetoothAdapter bluetooth,
                     String expectedAddress,
                     Predicate<String> hasLogAddress,
                     Consumer<Entry> select,
                     Runnable choosePaired) {
        this.activity = activity;
        this.palette = palette != null ? palette : InstallerMiuixPrimitives.paletteFor(false, true);
        this.bluetooth = bluetooth;
        this.expectedAddress = expectedAddress;
        this.reconnect = !expectedAddress.isEmpty();
        this.hasLogAddress = hasLogAddress;
        this.select = select;
        this.choosePaired = choosePaired;

        customPanel = new LinearLayout(activity);
        customPanel.setOrientation(LinearLayout.VERTICAL);

        help = new TextView(activity);
        help.setTextColor(this.palette.muted());
        help.setTextSize(13.5f);
        help.setLineSpacing(dp(3), 1f);
        customPanel.addView(help, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Zero-border tonal filter row with HyperOS SuperSwitch
        LinearLayout filterRow = new LinearLayout(activity);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(dp(13), dp(9), dp(11), dp(9));
        filterRow.setBackground(new SquircleDrawable(
                this.palette.tile(), 0, dp(15), 0f));

        TextView filterLabel = new TextView(activity);
        filterLabel.setText(R.string.band_scan_filter);
        filterLabel.setTextColor(this.palette.ink());
        filterLabel.setTextSize(13.5f);
        filterRow.addView(filterLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        float density = activity.getResources().getDisplayMetrics().density;
        filterXiaomi = new Switch(activity);
        filterXiaomi.setContentDescription(activity.getString(R.string.band_scan_filter));
        filterXiaomi.setShowText(false);
        filterXiaomi.setSplitTrack(false);
        filterXiaomi.setSwitchMinWidth(dp(46));
        filterXiaomi.setThumbTextPadding(0);
        filterXiaomi.setThumbDrawable(SuperSwitchDrawables.thumb(density));
        filterXiaomi.setThumbTintList(null);
        filterXiaomi.setTrackDrawable(SuperSwitchDrawables.track(
                this.palette.accent(), this.palette.switchOff(), density));
        filterXiaomi.setTrackTintList(null);
        filterXiaomi.setChecked(true);
        filterXiaomi.setOnCheckedChangeListener((button, checked) -> {
            render();
            if (!discovering && leCallback == null) showResultHelp();
        });
        filterRow.setOnClickListener(v -> filterXiaomi.setChecked(!filterXiaomi.isChecked()));
        filterRow.addView(filterXiaomi, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams filterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        filterLp.topMargin = dp(10);
        customPanel.addView(filterRow, filterLp);

        rowsContainer = new LinearLayout(activity);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);

        int maxListHeight = dp(216);
        ScrollView listScroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int capped = MeasureSpec.makeMeasureSpec(maxListHeight, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, capped);
            }
        };
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.addView(rowsContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(10);
        customPanel.addView(listScroll, listLp);
    }

    void show() {
        sheetHandle = InstallerBottomSheet.create(activity, palette)
                .title(R.string.band_nearby)
                .customView(customPanel, false)
                .primaryAction(R.string.band_paired_devices, () -> {
                    close();
                    choosePaired.run();
                })
                .persistentTonalAction(R.string.band_scan_again, this::start)
                .secondaryAction(android.R.string.cancel, null)
                .onDismiss(ignored -> {
                    closed = true;
                    stopScanning();
                })
                .show();
        if (sheetHandle.actionButtons().size() >= 2) {
            rescanButton = sheetHandle.actionButtons().get(1);
        }
        start();
    }

    void close() {
        closed = true;
        stopScanning();
        if (sheetHandle != null) {
            sheetHandle.dismiss();
        }
    }

    private void start() {
        if (closed) return;
        stopScanning();
        devices.clear();
        render();
        help.setText(R.string.band_scan_running);
        if (rescanButton != null) rescanButton.setEnabled(false);
        discovering = true;
        IntentFilter actions = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        actions.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, actions, Context.RECEIVER_EXPORTED);
            else activity.registerReceiver(receiver, actions);
            receiverRegistered = true;
            if (!bluetooth.isDiscovering()) ownsDiscovery = bluetooth.startDiscovery();
            if (ownsDiscovery || bluetooth.isDiscovering()) handler.postDelayed(endDiscovery, DISCOVERY_LIMIT_MS);
            else startLeFallback();
        } catch (SecurityException denied) {
            finish();
            help.setText("请允许附近设备权限后再搜索。");
        }
    }

    private void startLeFallback() {
        stopDiscovery();
        if (closed || devices.values().stream().anyMatch(entry -> rank(entry) < 2)) {
            finish();
            return;
        }
        try {
            leScanner = bluetooth.getBluetoothLeScanner();
            if (leScanner == null) {
                finish();
                return;
            }
            leCallback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (leCallback != this || closed) return;
                    String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
                    add(result.getDevice(), name, result.getRssi());
                }

                @Override public void onScanFailed(int error) {
                    if (leCallback == this) finish();
                }
            };
            leScanner.startScan(leCallback);
            handler.postDelayed(endLe, LE_LIMIT_MS);
        } catch (SecurityException | IllegalStateException unavailable) {
            finish();
        }
    }

    private void finish() {
        stopScanning();
        if (closed) return;
        render();
        showResultHelp();
        if (rescanButton != null) rescanButton.setEnabled(true);
    }

    private void showResultHelp() {
        if (!displayed.isEmpty()) {
            help.setText(R.string.band_scan_found);
        } else if (filterXiaomi.isChecked() && !devices.isEmpty()) {
            help.setText(R.string.band_scan_filtered);
        } else {
            help.setText(reconnect ? R.string.band_scan_reconnect_empty : R.string.band_scan_empty);
        }
    }

    private void stopScanning() {
        cancelPendingRender();
        stopDiscovery();
        handler.removeCallbacks(endLe);
        ScanCallback active = leCallback;
        leCallback = null;
        if (active != null && leScanner != null) {
            try { leScanner.stopScan(active); }
            catch (SecurityException | IllegalStateException ignored) { /* Bluetooth was turned off. */ }
        }
        leScanner = null;
    }

    private void stopDiscovery() {
        handler.removeCallbacks(endDiscovery);
        discovering = false;
        if (receiverRegistered) {
            activity.unregisterReceiver(receiver);
            receiverRegistered = false;
        }
        if (ownsDiscovery) {
            ownsDiscovery = false;
            try { bluetooth.cancelDiscovery(); }
            catch (SecurityException ignored) { /* Permission may have been revoked. */ }
        }
    }

    private void add(BluetoothDevice device, String advertisedName, int signal) {
        try {
            String address = WearableLog.address(device.getAddress());
            if (address.isEmpty()) return;
            if (WearableProfile.isVehicleBluetooth(device, advertisedName)) {
                if (devices.remove(address) != null) render();
                return;
            }
            Entry previous = devices.get(address);
            String name = advertisedName;
            if (name == null || name.trim().isEmpty()) name = device.getName();
            if (name == null || name.trim().isEmpty()) name = previous == null ? "" : previous.name();
            Entry entry = new Entry(address, name.trim(), device.getBondState() == BluetoothDevice.BOND_BONDED,
                    signal == Short.MIN_VALUE && previous != null ? previous.signal() : signal);
            if (!entry.equals(previous)) {
                devices.put(address, entry);
                scheduleRender();
            }
        } catch (SecurityException denied) {
            finish();
        }
    }

    private void scheduleRender() {
        if (renderScheduled) return;
        renderScheduled = true;
        handler.postDelayed(updateRows, RENDER_INTERVAL_MS);
    }

    private void cancelPendingRender() {
        if (!renderScheduled) return;
        handler.removeCallbacks(updateRows);
        renderScheduled = false;
    }

    private void render() {
        cancelPendingRender();
        List<Entry> next = new ArrayList<>();
        boolean onlyWearables = filterXiaomi.isChecked();
        for (Entry entry : devices.values()) {
            if (!onlyWearables || matchesFilter(entry)) next.add(entry);
        }
        next.sort(Comparator.comparingInt(this::rank)
                .thenComparing(Comparator.comparingInt(Entry::signal).reversed())
                .thenComparing(Entry::address));

        if (next.equals(displayed)) {
            return;
        }
        displayed.clear();
        displayed.addAll(next);

        rowsContainer.removeAllViews();
        for (int i = 0; i < displayed.size(); i++) {
            Entry entry = displayed.get(i);
            View row = buildEntryCell(entry);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp(7);
            rowsContainer.addView(row, lp);
        }
    }

    private View buildEntryCell(Entry entry) {
        boolean highlighted = entry.address().equals(expectedAddress) || hasLogAddress.test(entry.address());
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(13), dp(10), dp(13), dp(10));

        int fill = highlighted ? palette.primaryTile() : palette.tile();
        Drawable surface = new SquircleDrawable(fill, 0, dp(15), 0f);
        Drawable mask = new SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(palette)), surface, mask));
        row.setClickable(true);
        row.setFocusable(true);
        HandheldMotion.attachSpringPress(row);
        row.setOnClickListener(v -> {
            close();
            select.accept(entry);
        });

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(activity);
        titleView.setText(entry.displayTitle());
        titleView.setTextSize(14.5f);
        titleView.setTextColor(highlighted ? palette.accent() : palette.ink());
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        copy.addView(titleView);

        TextView addrView = new TextView(activity);
        addrView.setText(entry.address());
        addrView.setTextSize(12f);
        addrView.setTextColor(palette.muted());
        LinearLayout.LayoutParams addrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addrLp.topMargin = dp(2);
        copy.addView(addrView, addrLp);
        row.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String signalBadge = formatSignalBadge(entry.signal(), entry.paired());
        if (!signalBadge.isEmpty()) {
            TextView pill = new TextView(activity);
            pill.setText(signalBadge);
            pill.setTextSize(11f);
            pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            pill.setTextColor(entry.paired() ? palette.success() : palette.accent());
            pill.setPadding(dp(8), dp(3), dp(8), dp(3));
            pill.setBackground(new SquircleDrawable(
                    entry.paired() ? palette.successTile() : palette.primaryTile(), 0, dp(99), 0f));
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pillLp.setMarginStart(dp(8));
            row.addView(pill, pillLp);
        }

        TextView chevron = new TextView(activity);
        chevron.setText("›");
        chevron.setTextSize(18f);
        chevron.setTextColor(palette.muted());
        chevron.setPadding(dp(7), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        return row;
    }

    private boolean matchesFilter(Entry entry) {
        return rank(entry) < 3;
    }

    private int rank(Entry entry) {
        if (entry.address().equals(expectedAddress)) return 0;
        if (hasLogAddress.test(entry.address()) || WearableProfile.fromBluetoothName(entry.name()) != null) return 1;
        return WearableProfile.isLikelyXiaomiWearable(entry.name()) ? 2 : 3;
    }

    @SuppressWarnings("deprecation")
    private static BluetoothDevice discoveredDevice(Intent intent) {
        return Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
