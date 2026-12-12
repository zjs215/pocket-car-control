package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * System-overlay Dynamic Island (灵动岛) for near-range Bluetooth key quick controls.
 */
final class ProximityDynamicIslandOverlay {
    interface ActionHandler {
        void onControl(ControlDirection direction);
        void onDismiss();
    }

    private static final long AUTO_COLLAPSE_MS = 12_000L;
    private static final long FEEDBACK_COLLAPSE_MS = 8_000L;
    private static final int COLOR_BG_PILL = 0xF20A0D12;
    private static final int COLOR_BG_CARD = 0xF50B0E14;
    private static final int COLOR_BORDER = 0x30FFFFFF;
    private static final int COLOR_INK = 0xFFF5F8FC;
    private static final int COLOR_MUTED = 0xFF9EB0C4;
    private static final int COLOR_MINT = 0xFF4FD0B7;
    private static final int COLOR_MINT_BG = 0x264FD0B7;
    private static final int COLOR_MINT_STROKE = 0x664FD0B7;
    private static final int COLOR_AMBER = 0xFFF5B951;
    private static final int COLOR_AMBER_BG = 0x26F5B951;
    private static final int COLOR_LOCK_BTN_BG = 0x22FFFFFF;
    private static final int COLOR_LOCK_BTN_STROKE = 0x40FFFFFF;

    private final Context context;
    private final WindowManager windowManager;
    private final ActionHandler actionHandler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable autoCollapseTask = this::collapseToPill;

    private FrameLayout root;
    private LinearLayout pillView;
    private LinearLayout expandedView;
    private ImageView pillIcon;
    private TextView pillText;
    private TextView cardTitle;
    private TextView cardSubtitle;
    private TextView cardBadge;
    private boolean attached;
    private boolean expanded;

    ProximityDynamicIslandOverlay(Context context, ActionHandler actionHandler) {
        this.context = context.getApplicationContext();
        this.windowManager = this.context.getSystemService(WindowManager.class);
        this.actionHandler = actionHandler;
    }

    static boolean canDraw(Context context) {
        return context != null && Settings.canDrawOverlays(context);
    }

    static String titleFor(String vehicleLabel) {
        String clean = vehicleLabel == null ? "" : vehicleLabel.trim();
        return clean.isEmpty() ? "蓝牙钥匙 · 已靠近车辆" : clean + " · 已靠近";
    }

    static String lockBadgeFor(KeyLockRefreshCoordinator.LockState lockState) {
        if (lockState == null) return "车旁近场";
        return switch (lockState) {
            case LOCKED -> "已闭锁";
            case UNLOCKED -> "已解锁";
            case UNKNOWN -> "车旁近场";
        };
    }

    static String subtitleFor(KeyLockRefreshCoordinator.LockState lockState, String feedbackText) {
        String feedback = feedbackText == null ? "" : feedbackText.trim();
        if (!feedback.isEmpty()) return feedback;
        if (lockState == null) return "点击解锁或上锁，离开后自动关闭";
        return switch (lockState) {
            case LOCKED -> "当前已闭锁 · 点击解锁或上锁";
            case UNLOCKED -> "当前已解锁 · 点击上锁或解锁";
            case UNKNOWN -> "车旁近场 · 点击解锁或上锁";
        };
    }

    void showOrUpdate(String vehicleLabel, KeyLockRefreshCoordinator.LockState lockState,
                      String feedbackText, boolean firstFloat) {
        if (windowManager == null || !canDraw(context)) {
            hide();
            return;
        }
        ensureViews();
        bindContent(vehicleLabel, lockState, feedbackText);
        if (!attached) {
            expanded = firstFloat;
            applyMode(false);
            try {
                windowManager.addView(root, createLayoutParams());
                attached = true;
                root.setAlpha(0f);
                root.setScaleX(0.88f);
                root.setScaleY(0.88f);
                root.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } catch (RuntimeException unavailable) {
                attached = false;
                return;
            }
        } else if (firstFloat && !expanded) {
            expanded = true;
            applyMode(true);
        }
        if (expanded) {
            boolean hasFeedback = feedbackText != null && !feedbackText.trim().isEmpty();
            scheduleAutoCollapse(hasFeedback ? FEEDBACK_COLLAPSE_MS : AUTO_COLLAPSE_MS);
        }
    }

    void hide() {
        main.removeCallbacks(autoCollapseTask);
        if (!attached || windowManager == null || root == null) {
            attached = false;
            return;
        }
        try {
            root.animate().cancel();
            windowManager.removeViewImmediate(root);
        } catch (RuntimeException ignored) {
            // View may already be detached.
        }
        attached = false;
        expanded = false;
    }

    private void expand() {
        if (!attached || expanded) return;
        expanded = true;
        applyMode(true);
        scheduleAutoCollapse(AUTO_COLLAPSE_MS);
    }

    private void collapseToPill() {
        if (!attached || !expanded) return;
        expanded = false;
        main.removeCallbacks(autoCollapseTask);
        applyMode(true);
    }

    private void scheduleAutoCollapse(long delayMs) {
        main.removeCallbacks(autoCollapseTask);
        main.postDelayed(autoCollapseTask, delayMs);
    }

    private void applyMode(boolean animate) {
        if (pillView == null || expandedView == null) return;
        pillView.setVisibility(expanded ? View.GONE : View.VISIBLE);
        expandedView.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (animate && attached && root != null) {
            View target = expanded ? expandedView : pillView;
            target.setAlpha(0.65f);
            target.setScaleX(0.94f);
            target.setScaleY(0.94f);
            target.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private void bindContent(String vehicleLabel, KeyLockRefreshCoordinator.LockState lockState, String feedbackText) {
        String badge = lockBadgeFor(lockState);
        int accentColor = switch (lockState == null ? KeyLockRefreshCoordinator.LockState.UNKNOWN : lockState) {
            case UNLOCKED -> COLOR_MINT;
            case LOCKED -> COLOR_AMBER;
            case UNKNOWN -> COLOR_MUTED;
        };
        int badgeBg = switch (lockState == null ? KeyLockRefreshCoordinator.LockState.UNKNOWN : lockState) {
            case UNLOCKED -> COLOR_MINT_BG;
            case LOCKED -> COLOR_AMBER_BG;
            case UNKNOWN -> 0x20FFFFFF;
        };

        pillIcon.setColorFilter(accentColor);
        String feedback = feedbackText == null ? "" : feedbackText.trim();
        pillText.setText(feedback.isEmpty() ? "已靠近 · " + badge : feedback);

        cardTitle.setText(titleFor(vehicleLabel));
        cardSubtitle.setText(subtitleFor(lockState, feedbackText));
        cardBadge.setText(badge);
        cardBadge.setTextColor(accentColor);
        GradientDrawable badgeDrawable = new GradientDrawable();
        badgeDrawable.setColor(badgeBg);
        badgeDrawable.setCornerRadius(dp(999));
        cardBadge.setBackground(badgeDrawable);
    }
    private void ensureViews() {
        if (root != null) return;
        root = new FrameLayout(context);
        root.setClipChildren(false);
        root.setClipToPadding(false);

        pillView = buildPillView();
        expandedView = buildExpandedView();

        FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(expandedWidthPx(), -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        root.addView(pillView, pillParams);
        root.addView(expandedView, cardParams);
    }

    private LinearLayout buildPillView() {
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(14), dp(7), dp(14), dp(7));
        pill.setMinimumHeight(dp(36));
        pill.setElevation(dp(10));
        pill.setBackground(roundedRect(COLOR_BG_PILL, COLOR_BORDER, dp(999)));
        pill.setOnClickListener(v -> expand());

        pillIcon = new ImageView(context);
        pillIcon.setImageResource(R.drawable.ic_garage);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(16), dp(16));
        iconParams.rightMargin = dp(8);
        pill.addView(pillIcon, iconParams);

        pillText = new TextView(context);
        pillText.setTextColor(COLOR_INK);
        pillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pillText.setTypeface(Typeface.DEFAULT_BOLD);
        pillText.setSingleLine(true);
        pillText.setEllipsize(TextUtils.TruncateAt.END);
        pillText.setMaxWidth(dp(200));
        pill.addView(pillText);

        TextView cue = new TextView(context);
        cue.setText("控车");
        cue.setTextColor(COLOR_MINT);
        cue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        cue.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams cueParams = new LinearLayout.LayoutParams(-2, -2);
        cueParams.leftMargin = dp(8);
        pill.addView(cue, cueParams);

        return pill;
    }

    private LinearLayout buildExpandedView() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setElevation(dp(16));
        card.setBackground(roundedRect(COLOR_BG_CARD, COLOR_BORDER, dp(28)));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconBadge = new FrameLayout(context);
        iconBadge.setBackground(roundedRect(COLOR_MINT_BG, 0, dp(999)));
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_garage);
        icon.setColorFilter(COLOR_MINT);
        FrameLayout.LayoutParams innerIcon = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER);
        iconBadge.addView(icon, innerIcon);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(dp(36), dp(36));
        badgeParams.rightMargin = dp(10);
        header.addView(iconBadge, badgeParams);

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        cardTitle = new TextView(context);
        cardTitle.setTextColor(COLOR_INK);
        cardTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cardTitle.setTypeface(Typeface.DEFAULT_BOLD);
        cardTitle.setSingleLine(true);
        cardTitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(cardTitle);

        cardSubtitle = new TextView(context);
        cardSubtitle.setTextColor(COLOR_MUTED);
        cardSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cardSubtitle.setMaxLines(2);
        cardSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(2);
        titles.addView(cardSubtitle, subParams);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        cardBadge = new TextView(context);
        cardBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        cardBadge.setPadding(dp(6), dp(4), dp(6), dp(4));
        header.addView(cardBadge);
        TextView collapse = new TextView(context);
        collapse.setText("收起");
        collapse.setTextColor(COLOR_MUTED);
        collapse.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        collapse.setPadding(dp(10), dp(6), dp(6), dp(6));
        collapse.setOnClickListener(v -> collapseToPill());
        header.addView(collapse);

        TextView close = new TextView(context);
        close.setText("✕");
        close.setTextColor(COLOR_MUTED);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        close.setPadding(dp(6), dp(6), dp(2), dp(6));
        close.setOnClickListener(v -> {
            hide();
            if (actionHandler != null) actionHandler.onDismiss();
        });
        header.addView(close);

        card.addView(header);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(12);

        TextView unlockBtn = buildActionButton("解锁", COLOR_MINT, COLOR_MINT_BG, COLOR_MINT_STROKE,
                () -> triggerControl(ControlDirection.UNLOCK));
        LinearLayout.LayoutParams unlockParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        unlockParams.rightMargin = dp(10);
        actions.addView(unlockBtn, unlockParams);

        TextView lockBtn = buildActionButton("上锁", COLOR_INK, COLOR_LOCK_BTN_BG, COLOR_LOCK_BTN_STROKE,
                () -> triggerControl(ControlDirection.LOCK));
        actions.addView(lockBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        card.addView(actions, actionsParams);
        return card;
    }

    private TextView buildActionButton(String label, int textColor, int bgColor, int strokeColor, Runnable onClick) {
        TextView btn = new TextView(context);
        btn.setText(label);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(roundedRect(bgColor, strokeColor, dp(21)));
        btn.setFilterTouchesWhenObscured(true);
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private void triggerControl(ControlDirection direction) {
        scheduleAutoCollapse(FEEDBACK_COLLAPSE_MS);
        if (actionHandler != null) actionHandler.onControl(direction);
    }

    private WindowManager.LayoutParams createLayoutParams() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = dp(8);
        return params;
    }

    private GradientDrawable roundedRect(int fillColor, int strokeColor, int radiusPx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(radiusPx);
        if (strokeColor != 0) drawable.setStroke(dp(1), strokeColor);
        return drawable;
    }

    private int expandedWidthPx() {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return Math.min(dm.widthPixels - dp(24), dp(348));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
