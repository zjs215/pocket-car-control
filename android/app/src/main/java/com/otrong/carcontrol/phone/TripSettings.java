package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static com.otrong.carcontrol.phone.TripPolicy.Feature.*;

/** Vehicle-scoped settings, independent of the foreground-launch authorization. */
final class TripSettings {
    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final TripAssist trip;
    private final GarageApp app;
    private final String owner;
    private final EnumMap<TripPolicy.Feature, Switch> switches = new EnumMap<>(TripPolicy.Feature.class);
    private final LinearLayout content;
    private String peer, recorder, wifi;
    private int percent;

    TripSettings(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        trip = app.trip;
        owner = app.activeVehicleId();
        content = ui.column();
        content.setPadding(ui.dp(21), 0, ui.dp(21), ui.dp(18));
        peer = trip.text("peer");
        recorder = trip.text("recorder");
        wifi = trip.text("wifi");
        percent = trip.prefs.getInt(trip.key("percent"), 35);
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
    private void heading(String label) { ui.add(content, ui.text(label, 16, PhoneUiKit.INK, true), 19); }
    private void hint(String label) { ui.add(content, ui.text(label, 13, PhoneUiKit.MUTED, false), 4); }
    private Button button(String label, Runnable runnable) {
        Button b = ui.button(label, runnable, true);
        ui.add(content, b, 7);
        return b;
    }

    private Switch option(TripPolicy.Feature id, String label, String note) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(49));
        LinearLayout column = ui.column();
        ui.add(column, ui.text(label, 15, PhoneUiKit.INK, false), 0);
        if (!note.isEmpty()) ui.add(column, ui.text(note, 12, PhoneUiKit.MUTED, false), 3);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = ui.styledSwitch(label);
        toggle.setChecked(trip.enabled(id));
        row.addView(toggle);
        switches.put(id, toggle);
        row.setOnClickListener(v -> toggle.toggle());
        ui.add(content, row, 9);
        return toggle;
    }

    void show() {
        if (owner.isEmpty() || app.needsBrandSelection()) { toast("请先选择座驾"); return; }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        hint("仅对当前座驾生效。所有选项默认关闭，原有车控授权和确认规则继续有效。");
        option(SYSTEM, "允许 Shizuku 出行增强", "用于下方网络、省电和热点操作。独立于锁屏跳转，需 Android 14 及以上和 ADB 模式授权。");
        button("检查环境与授权", () -> {
            trip.check(detail -> message("出行环境", detail));
        });
        if (!TripBridge.available())
            button("申请 Shizuku 出行授权", () -> app.actions.jump.request(activity, this::toast, false));
        button("出发前检查 · 只刷新车况", () -> {
            if (!owner.equals(app.activeVehicleId())) return;
            toast("正在核对官方卡片");
            trip.readOnce(fresh -> trip.check(detail -> message("出发前检查",
                    (fresh ? "收到更新的车辆时间" : "未获得可确认的新车况") + "\n" + detail)));
        });
        if (trip.bridge.pending() || trip.bridge.hotspotOwned()) {
            button("检查并恢复上次系统设置", () -> dialogs.builder().setTitle("恢复网络设置")
                    .setMessage("请先确认没有自行接管。将撤销本应用登记的移动数据偏好、尝试恢复 Wi-Fi 或关闭本应用开启的热点。")
                    .setNegativeButton("取消", null).setPositiveButton("恢复", (d, w) -> {
                        trip.finish();
                        if (trip.bridge.hotspotOwned()) trip.bridge.hotspot(false, true);
                        if (trip.bridge.pending()) trip.bridge.recover(ok -> toast(ok ? "已请求恢复" : "请核对系统设置"));
                    }).show());
        }
        heading("弱网与后台");
        Switch prefer = option(PREFER, "弱网时优先移动数据", "仅为官方应用尝试调整网络偏好，最多 15 秒。可能产生流量费用。");
        Switch off = option(DISCONNECT, "临时关闭整机 Wi-Fi", "实验功能，可能中断其他应用。仅在车控时处理指定网络，排除家庭抑制列表。");
        prefer.setOnCheckedChangeListener((v, checked) -> { if (checked) off.setChecked(false); });
        off.setOnCheckedChangeListener((v, checked) -> { if (checked) prefer.setChecked(false); });
        wifiPicker(false);
        option(RECORDER, "行车记录仪共存", "只为官方应用优先选蜂窝，保留记录仪 Wi-Fi。请确认官方应用不依赖同一局域网。");
        wifiPicker(true);
        option(IDLE, "短时后台联网", "仅在车控或刷新期间申请最长 10 秒的系统省电豁免。");
        option(DEPARTURE, "离车网络保障", "为离车上锁和复核准备网络。未启用离车守护时，车机断开约 90 秒后单次核对。");
        heading("靠近与车控");
        option(PREPARE, "靠近提前准备", "复用已启用的钥匙监测和手表准备请求。只准备网络与服务，不点按组件。");
        option(APPROACH_NOTIFICATION, "近车提醒 · 手动确认", "可选已配对的钥匙。连接后发送手机通知，手表下次刷新时显示短时提示。请在腕上车控确认操作。");
        Button select = button(peer.isEmpty() ? "选择提醒用的蓝牙钥匙" : "已选提醒设备 · 更换或移除", () -> {});
        select.setOnClickListener(v -> choosePeer(select));
        option(QUIET, "亮屏无打扰执行", "适用于已启用跳转增强的手表和语音请求。临时屏不可用时不点按，系统仍可能切换前台。");
        option(VIBRATE, "解锁回读后轻震", "仅在官方卡片回读符合解锁目标时振动。");
        option(REPORT, "车控回执与故障诊断", "在手机通知中显示核实结果，保留本机最近成功环境用于对比。");
        option(HEALTH, "官方应用更新体检", "版本变化时检查卡片绑定和后台限制，提醒重新核对。");
        heading("车机联动");
        hint("沿用本车指定的车载多媒体蓝牙，音频连接稳定后才启动行程。");
        button(app.carAudioForVehicle(owner).address().isEmpty() ? "关联车机音频蓝牙" : "管理车机蓝牙和离车守护",
                () -> app.smartAlerts().showSettingsDialog(activity, dialogs, ui, () -> toast("车机设置已更新")));
        option(DRIVE, "行车模式", "在通知栏显示行车状态。测距省电继续按原有钥匙策略判断。");
        option(MAPS, "连接后打开地图", "手机应用处于前台时打开地图，后台或锁屏时提供通知入口。");
        option(VOLUME, "设置行车媒体音量", "断开时仅恢复本次修改且未被手动接管的同一音频输出。");
        TextView level = ui.text("媒体音量 " + percent + "%", 13, PhoneUiKit.MUTED, false);
        ui.add(content, level, 7);
        SeekBar slider = new SeekBar(activity);
        slider.setContentDescription("行车媒体音量");
        slider.setMax(100);
        slider.setProgress(percent);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                percent = value;
                String description = "媒体音量 " + value + "%";
                level.setText(description);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        ui.add(content, slider, 5);
        option(HOTSPOT, "自动共享手机热点", "实验功能，需要事先配置加密热点，可能产生流量费用。仅关闭本次开启的热点。");
        option(PARKING, "下车记录停车位置", "断开车机后提醒手动拍照或填写车位。");
        option(CHARGE, "离车后核对充电", "车机断开或卡片从未插枪变为插枪后，约 90 秒核对一次。不会启动充电。");
        heading("本机记录");
        button("查看最近增强记录和诊断", () -> message("最近增强记录", history()));
        button("全部关闭并释放临时设置", () -> {
            switches.values().forEach(s -> s.setChecked(false));
            save();
        });
        var dialog = dialogs.builder().setTitle(app.vehicleName() + " · 出行增强").setView(scroll)
                .setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!valid()) return;
            if (checked(DISCONNECT) || checked(HOTSPOT)) {
                dialogs.builder().setTitle("允许更改整机网络？")
                        .setMessage("自动关闭 Wi-Fi 或开启热点会影响整部手机。请避开投屏、车机互联和通话场景。若服务中断，请在本页检查恢复状态。")
                        .setNegativeButton("取消", null).setPositiveButton("允许并保存", (d, w) -> {
                            if (save()) dialog.dismiss();
                        }).show();
            } else if (save()) dialog.dismiss();
        });
    }

    private String history() {
        String log = trip.text("log"), detail = trip.text("diagnosis");
        return log.isEmpty() && detail.isEmpty() ? "暂无记录" : (log + "\n\n" + detail).trim();
    }

    private void message(String title, String detail) {
        if (!activity.isFinishing() && !activity.isDestroyed() && owner.equals(app.activeVehicleId()))
            dialogs.builder().setTitle(title).setMessage(detail).setPositiveButton("知道了", null).show();
    }

    private void wifiPicker(boolean local) {
        String label = local ? "记录仪网络" : "允许断开的网络";
        String missing = label + " · 未指定", assigned = label + " · 已指定";
        Button select = button((local ? recorder : wifi).isEmpty() ? missing : assigned, () -> {});
        select.setOnClickListener(v -> {
            if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, 7623);
                toast("识别网络名需要精确位置权限。授权后请再次选择网络");
                return;
            }
            String name = NetworkSuppressionGate.readCurrentSsid(app);
            var builder = dialogs.builder().setTitle(label).setMessage(name.isEmpty()
                    ? "请连接目标 Wi-Fi，并确认定位权限与位置服务已开启。" : "使用当前连接的「" + name + "」？网络名只保存在本机。")
                    .setNegativeButton("取消", null).setNeutralButton("移除", (d, w) -> {
                        if (local) recorder = ""; else wifi = "";
                        select.setText(missing);
                    });
            if (!name.isEmpty()) builder.setPositiveButton("指定当前网络", (d, w) -> {
                if (local) recorder = name; else wifi = name;
                select.setText(assigned);
            });
            builder.show();
        });
    }

    @SuppressLint("MissingPermission")
    private void choosePeer(Button select) {
        if (Build.VERSION.SDK_INT >= 31 && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 7621);
            return;
        }
        try {
            List<BluetoothDevice> devices = new ArrayList<>(app.getSystemService(BluetoothManager.class)
                    .getAdapter().getBondedDevices());
            List<String> names = new ArrayList<>();
            for (BluetoothDevice d : devices) names.add((d.getName() == null ? "已配对设备" : d.getName())
                    + " · " + (names.size() + 1));
            names.add("移除提醒设备");
            dialogs.builder().setTitle("仅用于提醒，不能授权解锁").setItems(names.toArray(new String[0]), (dlg, i) -> {
                peer = i < devices.size() ? devices.get(i).getAddress() : "";
                select.setText(peer.isEmpty() ? "选择提醒用的蓝牙钥匙" : "已选提醒设备 · 更换或移除");
            }).show();
        } catch (RuntimeException unavailable) { toast("请先开启蓝牙"); }
    }

    private boolean checked(TripPolicy.Feature id) { return switches.get(id).isChecked(); }

    private boolean valid() {
        if (!owner.equals(app.activeVehicleId())) { toast("座驾已切换，请重新打开设置"); return false; }
        if (!checked(SYSTEM) && (checked(PREFER) || checked(DISCONNECT) || checked(RECORDER)
                || checked(IDLE) || checked(HOTSPOT))) { toast("请先允许 Shizuku 出行增强"); return false; }
        if (checked(DISCONNECT) && (wifi.isEmpty() || NetworkSuppressionGate.matchesNetwork(wifi, app.networkSuppressionSsids()))) {
            toast("请选择允许断开的 Wi-Fi，避开家庭网络保护列表"); return false;
        }
        if (checked(RECORDER) && (recorder.isEmpty() || checked(DISCONNECT) && recorder.equals(wifi))) {
            toast("请单独指定记录仪网络"); return false;
        }
        if (checked(QUIET) && (!app.actions.jump.enabled() || !app.actions.confirmations.foregroundLaunchEnabled())) {
            toast("请先在授权确认中开启并保存 Shizuku 跳转增强"); return false;
        }
        if (checked(APPROACH_NOTIFICATION) && peer.isEmpty() && !app.wantsAnyKeyMonitoring()) {
            toast("请先选择配对设备或开启无感钥匙监测"); return false;
        }
        if ((checked(VOLUME) || checked(DRIVE) || checked(MAPS) || checked(HOTSPOT) || checked(PARKING))
                && app.carAudioForVehicle(owner).address().isEmpty()) {
            toast("请先关联本车多媒体蓝牙"); return false;
        }
        return true;
    }

    private boolean save() {
        if (!valid()) return false;
        trip.reset();
        var edit = trip.prefs.edit();
        switches.forEach((id, toggle) -> edit.putBoolean(trip.key(id.name()), toggle.isChecked()));
        edit.putString(trip.key("peer"), peer).putString(trip.key("wifi"), wifi)
                .putString(trip.key("recorder"), recorder).putInt(trip.key("percent"), percent).apply();
        if (checked(SYSTEM) && !TripBridge.available()) app.actions.jump.request(activity, this::toast, false);
        if (Build.VERSION.SDK_INT >= 33 && (checked(APPROACH_NOTIFICATION) || checked(CHARGE) || checked(DRIVE)
                || checked(REPORT) || checked(HEALTH) || checked(MAPS) || checked(DEPARTURE) || checked(PARKING))
                && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7622);
        toast("已保存本车出行增强设置");
        return true;
    }
}
