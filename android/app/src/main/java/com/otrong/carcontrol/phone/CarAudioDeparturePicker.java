package com.otrong.carcontrol.phone;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;
import com.otrong.carcontrol.phone.GenericKeyCarAudioMonitor.DepartureMode;

/** A dialog-local draft. Going back in the wizard keeps it, cancelling never persists it. */
final class CarAudioDeparturePicker {
    private static final int[] DELAYS = {15, 30, 60};
    private final ThemeDialogs dialogs;
    private final String vehicleId;
    private DepartureMode mode;
    private int delay;

    CarAudioDeparturePicker(ThemeDialogs dialogs, String vehicleId,
                            TopHeaderAndCarAudioPolicy.CarAudioBinding current) {
        this.dialogs = dialogs;
        this.vehicleId = vehicleId;
        mode = current.departureMode();
        delay = current.fixedDelaySec();
    }

    boolean current(GarageApp app) { return vehicleId.equals(app.activeVehicleId()); }

    void save(GarageApp app) {
        if (current(app)) app.saveCarAudioDepartureSettings(vehicleId, mode, delay);
    }

    String summary() {
        return mode == DepartureMode.FIXED_DELAY ? "断开 " + delay + " 秒后补锁" : mode.label;
    }

    View build() {
        LinearLayout container = new LinearLayout(dialogs.context());
        container.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(dialogs.context());
        title.setText("车机蓝牙断开后");
        title.setTextColor(dialogs.palette().ink());
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        container.addView(title);
        LinearLayout modes = group(container);
        LinearLayout seconds = group(container);
        TextView hint = new TextView(dialogs.context());
        hint.setTextColor(dialogs.palette().muted());
        hint.setTextSize(12);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(0, dp(8), 0, 0);
        container.addView(hint);
        Runnable update = () -> {
            select(modes, mode);
            seconds.setVisibility(mode == DepartureMode.FIXED_DELAY ? View.VISIBLE : View.GONE);
            select(seconds, delay);
            hint.setText(switch (mode) {
                case SUPPRESS_ONLY -> "不按断开时间补锁。仅当无感钥匙测到从近到远的变化时，才会自动上锁。";
                case SMART_WALK_AWAY -> "至少等待 8 秒，确认步行离开后补锁。2 分钟内未确认就放弃。"
                        + "若手机没有可用的运动传感器，改为断开 30 秒后检查并补锁。";
                case FIXED_DELAY -> "若没有再测到本车近场信号，断开 " + delay
                        + " 秒后尝试上锁。仍在车边时也可能触发，请留足下车时间。";
            });
        };
        for (DepartureMode value : DepartureMode.values()) {
            option(modes, value, value.label, value == DepartureMode.SMART_WALK_AWAY ? 1.35f : 1f,
                    () -> { mode = value; update.run(); });
        }
        for (int value : DELAYS) {
            option(seconds, value, value + " 秒", 1f, () -> { delay = value; update.run(); });
        }
        update.run();
        return container;
    }

    private LinearLayout group(LinearLayout parent) {
        LinearLayout row = new LinearLayout(dialogs.context());
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(new SquircleDrawable(
                dialogs.palette().control(), 0, dp(22), 0f));
        row.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        parent.addView(row, lp);
        return row;
    }

    private void option(LinearLayout row, Object tag, String label, float weight, Runnable onClick) {
        Button button = new Button(dialogs.context());
        button.setTag(tag);
        button.setText(label);
        button.setTextSize(13);
        button.setLetterSpacing(0f);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinHeight(dp(48));
        button.setPadding(dp(2), dp(6), dp(2), dp(6));
        button.setStateListAnimator(null);
        button.setOnClickListener(v -> onClick.run());
        HandheldMotion.attachSpringPress(button);
        row.addView(button, new LinearLayout.LayoutParams(0, -1, weight));
    }

    private void select(LinearLayout row, Object value) {
        for (int i = 0; i < row.getChildCount(); ++i) {
            Button button = (Button) row.getChildAt(i);
            boolean chosen = value.equals(button.getTag());
            button.setSelected(chosen);
            button.setTypeface(Typeface.DEFAULT, chosen ? Typeface.BOLD : Typeface.NORMAL);
            button.setTextColor(chosen ? dialogs.palette().accent() : dialogs.palette().ink());
            button.setBackground(new SquircleDrawable(
                    chosen ? dialogs.palette().surface() : 0, 0, dp(20), 0f));
        }
    }

    private int dp(int value) {
        return Math.round(dialogs.context().getResources().getDisplayMetrics().density * value);
    }
}
