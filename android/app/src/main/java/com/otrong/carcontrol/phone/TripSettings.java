package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import java.util.EnumMap;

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
    private String wifi;
    private TextView networkSummary;
    private Button allowedNetwork;

    TripSettings(Activity activity, GarageApp app, ThemeDialogs dialogs, PhoneUiKit ui) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        trip = app.trip;
        owner = app.activeVehicleId();
        content = ui.column();
        content.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(18));
        wifi = trip.text("wifi");
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
    private void hint(String label) { ui.add(content, ui.text(label, 13, PhoneUiKit.MUTED, false), 4); }
    private Button button(String label, Runnable runnable) {
        return button(content, label, runnable);
    }

    private Button button(LinearLayout parent, String label, Runnable runnable) {
        Button b = ui.button(label, runnable, false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.add(parent, b, 7);
        return b;
    }

    private Switch option(TripPolicy.Feature id, String label, String note) {
        return option(content, id, label, note);
    }

    private Switch option(LinearLayout parent, TripPolicy.Feature id, String label, String note) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ui.dp(49));
        TextView title = ui.text(label, 15, PhoneUiKit.INK, false);
        title.setPaddingRelative(0, 0, ui.dp(12), 0);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = ui.styledSwitch(label);
        toggle.setChecked(trip.enabled(id));
        row.addView(toggle);
        switches.put(id, toggle);
        row.setOnClickListener(v -> toggle.toggle());
        ui.add(parent, row, 4);
        if (!note.isEmpty()) ui.add(parent, ui.text(note, 13, PhoneUiKit.MUTED, false), 2);
        return toggle;
    }

    enum Page {
        SYSTEM_TOOLS("Shizuku 增强"), KEY("靠近与解锁反馈");
        final String title;
        Page(String title) { this.title = title; }
    }

    private TripPolicy.NetworkMode mode;

    void show(Page page) {
        if (owner.isEmpty() || app.needsBrandSelection()) { toast("请先选择座驾"); return; }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        switch (page) {
            case SYSTEM_TOOLS -> systemTools();
            case KEY -> keyOptions();
        }
        var dialog = dialogs.builder().setTitle(app.vehicleName() + " · " + page.title).setView(scroll)
                .setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!valid()) return;
            if (checked(DISCONNECT)) {
                dialogs.builder().setTitle("允许更改整机网络？")
                        .setMessage("临时关闭 Wi-Fi会影响整部手机。请避开投屏、车机互联和通话场景。若服务中断，请在 Shizuku 增强中检查恢复状态。")
                        .setNegativeButton("取消", null).setPositiveButton("允许并保存", (d, w) -> {
                            if (save()) dialog.dismiss();
                        }).show();
            } else if (save()) dialog.dismiss();
        });
    }

    private void systemTools() {
        Switch system = option(SYSTEM, "Shizuku 系统联动", "网络优化和后台联网需 Android 14 及以上，并通过 Shizuku 的 ADB 模式授权。");
        if (!TripBridge.available())
            button("申请 Shizuku 授权", () -> app.actions.jump.request(activity, this::toast, false));
        if (trip.bridge.pending()) {
            button("检查并恢复上次系统设置", () -> dialogs.builder().setTitle("恢复网络设置")
                    .setMessage("请先确认没有自行接管。将撤销本应用登记的移动数据偏好或尝试恢复 Wi-Fi。")
                    .setNegativeButton("取消", null).setPositiveButton("恢复", (d, w) -> {
                        trip.finish();
                        if (trip.bridge.pending()) trip.bridge.recover(ok -> toast(ok ? "已请求恢复" : "请核对系统设置"));
                    }).show());
        }
        LinearLayout tools = ui.column();
        ui.add(content, tools, 0);
        mode = TripPolicy.NetworkMode.from(trip.enabled(PREFER), trip.enabled(DISCONNECT));
        networkSummary = ui.addSettingsRow(tools, "网络优化模式", "", () -> {
            var modes = TripPolicy.NetworkMode.values();
            String[] labels = new String[modes.length];
            for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
            dialogs.builder().setTitle("网络优化模式").setSingleChoiceItems(labels, mode.ordinal(), (d, i) -> {
                mode = modes[i];
                refreshNetworkMode();
                d.dismiss();
            }).setNegativeButton("取消", null).show();
        });
        allowedNetwork = wifiPicker(tools);
        refreshNetworkMode();
        Switch idle = option(tools, IDLE, "短时后台联网", "车控或刷新时申请最长 10 秒的省电豁免。");
        Runnable sync = () -> {
            boolean on = system.isChecked();
            tools.setVisibility(on ? View.VISIBLE : View.GONE);
            if (!on) {
                mode = TripPolicy.NetworkMode.OFF;
                refreshNetworkMode();
                idle.setChecked(false);
            }
        };
        sync.run();
        system.setOnCheckedChangeListener((v, on) -> sync.run());
        ui.addSettingsRow(content, "检查运行环境", "核对 Shizuku、网络与官方卡片，不发送车控指令",
                () -> trip.check(detail -> message("运行环境", detail)));
        hint("锁屏跳转和亮屏无打扰可在「授权确认」中设置。");
    }

    private void refreshNetworkMode() {
        networkSummary.setText(mode.label + " · " + mode.detail);
        allowedNetwork.setVisibility(mode == TripPolicy.NetworkMode.STRONG ? View.VISIBLE : View.GONE);
    }

    private void keyOptions() {
        option(PREPARE, "靠近提前准备", "检测到靠近或收到手表请求时提前准备网络，不执行解锁。需开启系统联动。");
        option(VIBRATE, "解锁回读后轻震", "仅在官方卡片回读符合解锁目标时振动。");
    }

    private void message(String title, String detail) {
        if (!activity.isFinishing() && !activity.isDestroyed() && owner.equals(app.activeVehicleId()))
            dialogs.builder().setTitle(title).setMessage(detail).setPositiveButton("知道了", null).show();
    }

    private Button wifiPicker(LinearLayout parent) {
        String label = "允许断开的网络";
        String missing = label + " · 未指定", assigned = label + " · 已指定";
        Button select = button(parent, wifi.isEmpty() ? missing : assigned, () -> {});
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
                        wifi = "";
                        select.setText(missing);
                    });
            if (!name.isEmpty()) builder.setPositiveButton("指定当前网络", (d, w) -> {
                wifi = name;
                select.setText(assigned);
            });
            builder.show();
        });
        return select;
    }

    private boolean checked(TripPolicy.Feature id) {
        if (id == PREFER) return mode == TripPolicy.NetworkMode.SMART;
        if (id == DISCONNECT) return mode == TripPolicy.NetworkMode.STRONG;
        return switches.containsKey(id) && switches.get(id).isChecked();
    }

    private boolean valid() {
        if (!owner.equals(app.activeVehicleId())) { toast("座驾已切换，请重新打开设置"); return false; }
        if (!checked(SYSTEM) && (checked(PREFER) || checked(DISCONNECT)
                || checked(IDLE))) { toast("请先允许 Shizuku 系统联动"); return false; }
        if (checked(DISCONNECT) && (wifi.isEmpty() || NetworkSuppressionGate.matchesNetwork(wifi, app.networkSuppressionSsids()))) {
            toast("请选择允许断开的 Wi-Fi，避开家庭网络保护列表"); return false;
        }
        return true;
    }

    private boolean save() {
        if (!valid()) return false;
        var edit = trip.prefs.edit();
        switches.forEach((id, toggle) -> edit.putBoolean(trip.key(id.name()), toggle.isChecked()));
        if (mode != null) edit.putBoolean(trip.key(PREFER.name()), checked(PREFER))
                .putBoolean(trip.key(DISCONNECT.name()), checked(DISCONNECT))
                .putString(trip.key("wifi"), wifi);
        edit.apply();
        if (mode != null || switches.containsKey(PREPARE) && !checked(PREPARE)) trip.stopResources();
        trip.reload();
        if (checked(SYSTEM) && !TripBridge.available()) app.actions.jump.request(activity, this::toast, false);
        toast("已保存本车设置");
        return true;
    }
}
