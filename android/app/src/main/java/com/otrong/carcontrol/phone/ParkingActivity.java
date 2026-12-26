package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.List;

public final class ParkingActivity extends Activity {
    private static final int CAPTURE = 321, NOTIFY = 322;
    private static final int MUTED = 0xffadbed3, SURFACE = 0xff17283e, ACCENT = 0xff96ccff;
    private static final int[] MINUTES = {0, 30, 60, 120};
    private GarageApp app;
    private String owner;
    private ParkingCard original;
    private LinearLayout content, results;
    private EditText floor, zone, number, note;
    private TextView info;
    private CheckBox prompt;
    private Button timer, camera, save;
    private File pendingPhoto;
    private int minutes;
    private boolean editing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (GarageApp) getApplication();
        owner = getIntent().getStringExtra("owner");
        if (owner == null) owner = app.activeVehicleId();
        if (owner.isEmpty() || !owner.equals(app.activeVehicleId())) {
            toast("请先切换到记录车位时的座驾");
            finish();
            return;
        }
        original = state == null ? ParkingCard.read(this, owner) : ParkingCard.decode(state.getString("original"));
        editing = state == null ? original != null : state.getBoolean("editing");
        minutes = state == null ? (original == null ? 0 : -1) : state.getInt("minutes");
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xff09101e);
        content = column();
        content.setPadding(dp(21), dp(20), dp(21), dp(30));
        scroll.addView(content);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((v, insets) -> {
                var bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(bounds.left, bounds.top, bounds.right, bounds.bottom);
                return insets;
            });
        }
        setContentView(scroll);
        add(text("停车记忆卡", 25, Color.WHITE, true), 0);
        add(text(app.vehicleName(), 15, ACCENT, true), 3);
        if (original != null) {
            TextView previous = text(original.description() + "\n" + original.time() + " 停车 · 已停 "
                    + original.elapsed(System.currentTimeMillis()), 17, Color.WHITE, true);
            previous.setPadding(dp(14), dp(13), dp(14), dp(13));
            previous.setBackground(round(SURFACE));
            add(previous, 15);
        }
        camera = button("拍照识别车位", this::takePhoto);
        add(camera, 18);
        info = text("对准车位柱上的楼层、分区和编号。识别后请核对再保存。", 13, MUTED, false);
        add(info, 7);
        results = column();
        add(results, 4);
        LinearLayout inputs = row();
        floor = field(inputs, "楼层", "B2", 5);
        zone = field(inputs, "分区", "C", 4);
        number = field(inputs, "车位号", "058", 8);
        add(inputs, 13);
        LinearLayout floors = row();
        for (String f : new String[]{"B1", "B2", "B3", "B4"}) {
            weighted(floors, button(f, () -> floor.setText(f)));
        }
        add(floors, 7);
        LinearLayout landmarks = row();
        note = field(landmarks, "地标或备注", "例如 3 号电梯旁", 18);
        add(landmarks, 13);
        timer = button("", this::chooseTime);
        updateTimer();
        add(timer, 16);
        prompt = new CheckBox(this);
        prompt.setText("跟随离车提醒，提示我记车位");
        prompt.setTextColor(Color.WHITE);
        prompt.setChecked(ParkingCard.prefs(this).getBoolean("offer." + owner, false));
        add(prompt, 8);
        add(text("需要已开启本车离车提醒。只发通知，不自动记录。定时提醒从保存时开始，可能受系统省电影响。", 12, MUTED, false), 0);
        save = button("", () -> {
            if (Build.VERSION.SDK_INT >= 33 && (minutes > 0 || prompt.isChecked())
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
            } else persist();
        });
        save.setBackground(round(0xff235fa4));
        add(save, 17);
        if (original != null) {
            add(button("记录一次新停车", () -> {
                editing = false;
                minutes = 0;
                setFields("", "", "", "");
                updateTimer();
                updateSave();
                info.setText("保存后会替换上一次停车记录，返回可取消。");
            }), 8);
            add(button("清除本车车位", () -> new AlertDialog.Builder(this).setTitle("清除停车记录？")
                    .setMessage("停车计时将取消。手表在下一次收到本车车况后清除记录。")
                    .setNegativeButton("取消", null).setPositiveButton("清除", (d, w) -> {
                        if (validOwner()) finishWith(null);
                    }).show()), 8);
        }
        add(button("取消", this::finish), 8);
        add(text("保存后，下次同步会把车位、时间和备注发给已连接的腕端。照片仅用于本机识别。", 12, MUTED, false), 9);
        if (state != null) {
            setFields(state.getString("floor"), state.getString("zone"), state.getString("number"), state.getString("note"));
            prompt.setChecked(state.getBoolean("offer"));
            String name = state.getString("capture");
            if (name != null) pendingPhoto = new File(ParkingPhoto.directory(this), new File(name).getName());
        } else if (original != null) {
            setFields(original.floor(), original.zone(), original.number(), original.note());
        }
        updateSave();
    }

    private void updateSave() {
        save.setText(editing ? "保存修改 · 保留原停车时间" : "保存车位并开始计时");
    }

    private void chooseTime() {
        new AlertDialog.Builder(this).setTitle("从现在起提醒我")
                .setItems(new String[]{"不提醒", "30 分钟后", "1 小时后", "2 小时后"}, (dialog, which) -> {
                    minutes = MINUTES[which];
                    updateTimer();
                }).show();
    }

    private void updateTimer() {
        long now = System.currentTimeMillis();
        String delay = minutes > 0 ? minutes + " 分钟后"
                : minutes < 0 && original != null && original.remindAt() > now
                ? "约 " + ((original.remindAt() - now + 59999) / 60000) + " 分钟后" : "关闭";
        timer.setText("停车提醒　" + delay + "  ›");
    }

    private boolean validOwner() {
        if (ParkingCard.canEdit(owner, app.activeVehicleId(), original, ParkingCard.read(this, owner))) return true;
        toast("座驾或停车记录已变化，请重新打开");
        finish();
        return false;
    }

    private void persist() {
        if (!validOwner()) return;
        long now = System.currentTimeMillis();
        long at = editing ? original.parkedAt() : now;
        long reminder = minutes < 0 && original != null ? Math.max(0L, original.remindAt())
                : minutes > 0 ? now + minutes * 60000L : 0L;
        try {
            ParkingCard card = new ParkingCard(value(floor), value(zone), value(number), value(note),
                    at, reminder > now ? reminder : 0L);
            ParkingCard.prefs(this).edit().putBoolean("offer." + owner, prompt.isChecked()).apply();
            finishWith(card);
        } catch (IllegalArgumentException invalid) {
            toast(invalid.getMessage());
        }
    }

    private void finishWith(ParkingCard card) {
        long at = card == null ? 0 : card.remindAt();
        boolean scheduled = ParkingReminder.schedule(this, owner, at);
        if (!scheduled && card != null) {
            card = new ParkingCard(card.floor(), card.zone(), card.number(), card.note(), card.parkedAt(), 0);
        }
        ParkingCard.save(this, owner, card);
        app.changed();
        toast(card == null ? "已清除车位" : scheduled ? "已保存，打开腕上车控同步车位" : "已保存，停车提醒未启用，请检查通知权限");
        finish();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == NOTIFY) {
            if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
                toast("未获通知权限，仍可保存车位");
                prompt.setChecked(false);
                minutes = 0;
                updateTimer();
            }
            persist();
        }
    }

    private void takePhoto() {
        if (!validOwner()) return;
        results.removeAllViews();
        try {
            pendingPhoto = ParkingPhoto.create(this);
            Uri uri = ParkingPhoto.uri(this, pendingPhoto);
            Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            capture.setClipData(ClipData.newRawUri("parking", uri));
            startActivityForResult(capture, CAPTURE);
        } catch (IOException | RuntimeException unavailable) {
            if (pendingPhoto != null) pendingPhoto.delete();
            pendingPhoto = null;
            info.setText("无法启动相机，请手动填写车位。");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != CAPTURE || pendingPhoto == null) return;
        File photo = pendingPhoto;
        pendingPhoto = null;
        if (result != RESULT_OK || !photo.isFile() || !validOwner()) {
            photo.delete();
            return;
        }
        camera.setEnabled(false);
        info.setText("正在本机识别…");
        ParkingPhoto.read(photo, matches -> {
            if (isDestroyed() || isFinishing() || !validOwner()) return;
            camera.setEnabled(true);
            info.setText(matches.isEmpty() ? "未找到清晰车位号，请重拍或手动填写。" : "选择识别结果填入，核对后再保存。");
            for (ParkingSigns.Candidate sign : matches) {
                results.addView(button(sign.label(), () -> {
                    setFields(sign.floor(), sign.zone(), sign.number(), value(note));
                    results.removeAllViews();
                    info.setText("已填入识别结果，请核对楼层和车位号。");
                }));
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (floor == null) return;
        if (original != null) out.putString("original", original.encode());
        out.putBoolean("editing", editing);
        out.putBoolean("offer", prompt.isChecked());
        out.putInt("minutes", minutes);
        out.putString("floor", value(floor));
        out.putString("zone", value(zone));
        out.putString("number", value(number));
        out.putString("note", value(note));
        if (pendingPhoto != null) out.putString("capture", pendingPhoto.getName());
    }

    private void setFields(String level, String block, String bay, String landmark) {
        floor.setText(level);
        zone.setText(block);
        number.setText(bay);
        note.setText(landmark);
    }

    private String value(EditText field) { return field.getText().toString().trim(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private LinearLayout row() { return new LinearLayout(this); }
    private LinearLayout column() {
        LinearLayout box = row();
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private void add(View view, int space) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(space);
        content.addView(view, params);
    }

    private void weighted(LinearLayout box, View view) {
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        if (box.getChildCount() > 0) params.setMarginStart(dp(8));
        box.addView(view, params);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }

    private GradientDrawable round(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(13));
        return bg;
    }

    private Button button(String title, Runnable task) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextColor(Color.WHITE);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinHeight(dp(46));
        button.setBackground(round(SURFACE));
        button.setOnClickListener(v -> task.run());
        return button;
    }

    private EditText field(LinearLayout box, String title, String hint, int limit) {
        LinearLayout slot = column();
        slot.addView(text(title, 13, MUTED, true));
        EditText field = new EditText(this);
        field.setContentDescription(title);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setSingleLine();
        field.setTextColor(Color.WHITE);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        slot.addView(field);
        weighted(box, slot);
        return field;
    }
}
