package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Xiaomi HyperOS / MIUIX 28dp floating bottom-sheet drawer for {@code 车控安装助手},
 * aligned with {@code ThemeDialogs} in {@code 口袋车控}.
 *
 * <p>Replaces system centered {@link AlertDialog} modals with a thumb-friendly 28dp G2 squircle
 * floating sheet featuring a top drag handle pill, API 31+ cross-window frosted blur, zero-border
 * tonal choice rows, {@code SOFT_INPUT_ADJUST_RESIZE} keyboard avoidance, and spring-pressed
 * HyperBlue action buttons.
 */
final class InstallerBottomSheet {
    record ChoiceItem(CharSequence title, CharSequence subtitle, CharSequence badge, boolean highlighted) {
        static ChoiceItem of(CharSequence title, CharSequence subtitle) {
            return new ChoiceItem(title, subtitle, "", false);
        }
    }

    private record ActionSpec(CharSequence label, boolean primary, boolean accentTonal, Runnable onClick,
                              boolean dismissOnClick) {}

    private final Activity activity;
    private final InstallerMiuixPrimitives.Palette palette;
    private CharSequence title = "";
    private CharSequence message = "";
    private boolean selectableMessage;
    private View customView;
    private boolean wrapCustomInScroll;
    private final List<ChoiceItem> choices = new ArrayList<>();
    private IntConsumer choiceListener;
    private final List<ActionSpec> actions = new ArrayList<>();
    private DialogInterface.OnDismissListener dismissListener;

    private InstallerBottomSheet(Activity activity, InstallerMiuixPrimitives.Palette palette) {
        this.activity = activity;
        this.palette = palette != null ? palette : InstallerMiuixPrimitives.paletteFor(false, true);
    }

    static InstallerBottomSheet create(Activity activity, InstallerMiuixPrimitives.Palette palette) {
        return new InstallerBottomSheet(activity, palette);
    }

    static int resolveSheetSurfaceColor(boolean day, boolean glassEnabled, boolean crossWindowBlurSupported) {
        int rgb = day ? 0xFCFDFF : 0x161F33;
        if (!glassEnabled) {
            return rgb | 0xFF000000;
        }
        int alpha = crossWindowBlurSupported ? (day ? 0xDC : 0xC4) : (day ? 0xF4 : 0xEE);
        return rgb | (alpha << 24);
    }

    InstallerBottomSheet title(int titleRes) {
        this.title = activity.getText(titleRes);
        return this;
    }

    InstallerBottomSheet title(CharSequence title) {
        this.title = title == null ? "" : title;
        return this;
    }

    InstallerBottomSheet message(int messageRes) {
        this.message = activity.getText(messageRes);
        return this;
    }

    InstallerBottomSheet message(CharSequence message) {
        this.message = message == null ? "" : message;
        return this;
    }

    InstallerBottomSheet selectableMessage(boolean selectable) {
        this.selectableMessage = selectable;
        return this;
    }

    InstallerBottomSheet customView(View view, boolean scrollable) {
        this.customView = view;
        this.wrapCustomInScroll = scrollable;
        return this;
    }

    InstallerBottomSheet choices(List<ChoiceItem> items, IntConsumer onSelected) {
        this.choices.clear();
        if (items != null) {
            this.choices.addAll(items);
        }
        this.choiceListener = onSelected;
        return this;
    }

    InstallerBottomSheet stringChoices(String[] rawLabels, IntConsumer onSelected) {
        List<ChoiceItem> parsed = new ArrayList<>();
        if (rawLabels != null) {
            for (String raw : rawLabels) {
                if (raw == null) continue;
                int newline = raw.indexOf('\n');
                if (newline >= 0) {
                    parsed.add(ChoiceItem.of(raw.substring(0, newline).trim(), raw.substring(newline + 1).trim()));
                } else {
                    parsed.add(ChoiceItem.of(raw.trim(), ""));
                }
            }
        }
        return choices(parsed, onSelected);
    }

    InstallerBottomSheet primaryAction(int labelRes, Runnable onClick) {
        return primaryAction(activity.getText(labelRes), onClick);
    }

    InstallerBottomSheet primaryAction(CharSequence label, Runnable onClick) {
        this.actions.add(new ActionSpec(label, true, false, onClick, true));
        return this;
    }

    InstallerBottomSheet tonalAction(int labelRes, Runnable onClick) {
        return tonalAction(activity.getText(labelRes), onClick);
    }

    InstallerBottomSheet tonalAction(CharSequence label, Runnable onClick) {
        this.actions.add(new ActionSpec(label, false, true, onClick, true));
        return this;
    }

    InstallerBottomSheet persistentTonalAction(int labelRes, Runnable onClick) {
        this.actions.add(new ActionSpec(activity.getText(labelRes), false, true, onClick, false));
        return this;
    }

    InstallerBottomSheet secondaryAction(int labelRes, Runnable onClick) {
        return secondaryAction(activity.getText(labelRes), onClick);
    }

    InstallerBottomSheet secondaryAction(CharSequence label, Runnable onClick) {
        this.actions.add(new ActionSpec(label, false, false, onClick, true));
        return this;
    }

    InstallerBottomSheet onDismiss(DialogInterface.OnDismissListener listener) {
        this.dismissListener = listener;
        return this;
    }

    record Handle(AlertDialog dialog, List<Button> actionButtons) {
        void dismiss() {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        }

        boolean isShowing() {
            return dialog != null && dialog.isShowing();
        }
    }

    Handle show() {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return new Handle(null, new ArrayList<>());
        }
        AlertDialog[] ref = new AlertDialog[1];
        List<Button> renderedButtons = new ArrayList<>();

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(10), dp(20), dp(18));

        // Top drag handle pill (38x4dp)
        View handle = new View(activity);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setCornerRadius(dp(99));
        handleBg.setColor(palette.day() ? 0x2811141C : 0x42FFFFFF);
        handle.setBackground(handleBg);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(12);
        root.addView(handle, handleLp);

        // Title
        if (!TextUtils.isEmpty(title)) {
            TextView heading = new TextView(activity);
            heading.setText(title);
            heading.setTextColor(palette.ink());
            heading.setTextSize(19.5f);
            heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            heading.setAccessibilityHeading(true);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.bottomMargin = dp(8);
            root.addView(heading, titleLp);
        }

        // Scrollable middle body when message / choices / customView are tall
        boolean needsScroll = !TextUtils.isEmpty(message) || !choices.isEmpty() || wrapCustomInScroll;
        LinearLayout bodyContainer = new LinearLayout(activity);
        bodyContainer.setOrientation(LinearLayout.VERTICAL);

        if (!TextUtils.isEmpty(message)) {
            TextView msgView = new TextView(activity);
            msgView.setText(message);
            msgView.setTextColor(palette.muted());
            msgView.setTextSize(14.5f);
            msgView.setLineSpacing(dp(4), 1f);
            if (selectableMessage) {
                msgView.setTextIsSelectable(true);
            }
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            msgLp.bottomMargin = dp(choices.isEmpty() && customView == null ? 4 : 12);
            bodyContainer.addView(msgView, msgLp);
        }

        if (!choices.isEmpty()) {
            for (int i = 0; i < choices.size(); i++) {
                final int index = i;
                ChoiceItem item = choices.get(i);
                View row = buildChoiceRow(item, () -> {
                    if (ref[0] != null && ref[0].isShowing()) {
                        ref[0].dismiss();
                    }
                    if (choiceListener != null) {
                        choiceListener.accept(index);
                    }
                });
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowLp.topMargin = dp(7);
                bodyContainer.addView(row, rowLp);
            }
        }

        if (customView != null && wrapCustomInScroll) {
            if (customView.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(customView);
            }
            bodyContainer.addView(customView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        if (needsScroll) {
            int maxBodyHeightPx = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.56f);
            ScrollView scroll = new ScrollView(activity) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int cappedHeightSpec = MeasureSpec.makeMeasureSpec(maxBodyHeightPx, MeasureSpec.AT_MOST);
                    super.onMeasure(widthMeasureSpec, cappedHeightSpec);
                }
            };
            scroll.setVerticalScrollBarEnabled(false);
            scroll.addView(bodyContainer, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            root.addView(scroll, scrollLp);
        }

        if (customView != null && !wrapCustomInScroll) {
            if (customView.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(customView);
            }
            LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            customLp.topMargin = dp(4);
            root.addView(customView, customLp);
        }

        // Action Buttons
        if (!actions.isEmpty()) {
            boolean horizontalRow = actions.size() == 2
                    && actions.get(0).label.length() <= 9
                    && actions.get(1).label.length() <= 9;
            LinearLayout actionBox = new LinearLayout(activity);
            actionBox.setOrientation(horizontalRow ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            boxLp.topMargin = dp(14);

            for (int i = 0; i < actions.size(); i++) {
                ActionSpec spec = actions.get(i);
                Button btn = buildActionButton(spec, ref);
                renderedButtons.add(btn);
                if (horizontalRow) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if (i > 0) lp.setMarginStart(dp(8));
                    actionBox.addView(btn, lp);
                } else {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) lp.topMargin = dp(8);
                    actionBox.addView(btn, lp);
                }
            }
            root.addView(actionBox, boxLp);
        }

        int dialogTheme = palette.day()
                ? android.R.style.Theme_Material_Light_Dialog_NoActionBar
                : android.R.style.Theme_Material_Dialog_NoActionBar;
        AlertDialog dialog = new AlertDialog.Builder(activity, dialogTheme)
                .setView(root)
                .create();
        ref[0] = dialog;
        if (dismissListener != null) {
            dialog.setOnDismissListener(dismissListener);
        }
        dialog.show();
        decorateWindow(dialog);
        return new Handle(dialog, renderedButtons);
    }

    private View buildChoiceRow(ChoiceItem item, Runnable onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(14), dp(11), dp(14), dp(11));

        int fill = item.highlighted() ? palette.primaryTile() : palette.tile();
        Drawable surface = new InstallerMiuixPrimitives.SquircleDrawable(fill, 0, dp(15), 0f);
        Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(InstallerMiuixPrimitives.rippleColor(palette)), surface, mask));
        row.setClickable(true);
        row.setFocusable(true);
        InstallerMiuixPrimitives.attachSpringPress(row);
        row.setOnClickListener(v -> onClick.run());

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(activity);
        titleView.setText(item.title());
        titleView.setTextSize(15f);
        titleView.setTextColor(item.highlighted() ? palette.accent() : palette.ink());
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        copy.addView(titleView);

        if (!TextUtils.isEmpty(item.subtitle())) {
            TextView subView = new TextView(activity);
            subView.setText(item.subtitle());
            subView.setTextSize(12.5f);
            subView.setTextColor(palette.muted());
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(2);
            copy.addView(subView, subLp);
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(item.badge())) {
            TextView badgeView = new TextView(activity);
            badgeView.setText(item.badge());
            badgeView.setTextSize(11.5f);
            badgeView.setTextColor(palette.accent());
            badgeView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            badgeView.setPadding(dp(8), dp(3), dp(8), dp(3));
            badgeView.setBackground(new InstallerMiuixPrimitives.SquircleDrawable(
                    palette.primaryTile(), 0, dp(99), 0f));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.setMarginStart(dp(8));
            row.addView(badgeView, badgeLp);
        }

        TextView chevron = new TextView(activity);
        chevron.setText("›");
        chevron.setTextSize(19f);
        chevron.setTextColor(palette.muted());
        chevron.setPadding(dp(8), 0, 0, 0);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        return row;
    }

    private Button buildActionButton(ActionSpec spec, AlertDialog[] ref) {
        Button btn = new Button(activity);
        btn.setText(spec.label());
        btn.setAllCaps(false);
        btn.setTextSize(14.5f);
        btn.setMinHeight(dp(46));
        btn.setMinimumHeight(dp(46));
        btn.setPadding(dp(14), dp(8), dp(14), dp(8));
        btn.setElevation(0f);
        btn.setStateListAnimator(null);

        int[][] states = {{-android.R.attr.state_enabled}, {}};
        int enabledFill = spec.primary() ? palette.accent()
                : (spec.accentTonal() ? palette.primaryTile() : palette.tile());
        int disabledFill = palette.disabledButtonFill();
        ColorStateList fills = new ColorStateList(states, new int[]{disabledFill, enabledFill});
        Drawable bg = new InstallerMiuixPrimitives.SquircleDrawable(fills, 0, dp(15), 0f);
        Drawable mask = new InstallerMiuixPrimitives.SquircleDrawable(Color.WHITE, 0, dp(15), 0f);
        int ripple = spec.primary() ? 0x33FFFFFF : InstallerMiuixPrimitives.rippleColor(palette);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), bg, mask));

        int enabledText = spec.primary() ? Color.WHITE
                : (spec.accentTonal() ? palette.accent() : palette.ink());
        btn.setTextColor(new ColorStateList(states, new int[]{palette.muted(), enabledText}));
        btn.setTypeface(spec.primary() || spec.accentTonal()
                ? Typeface.DEFAULT_BOLD
                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        InstallerMiuixPrimitives.attachSpringPress(btn);
        btn.setOnClickListener(v -> {
            if (spec.dismissOnClick() && ref[0] != null && ref[0].isShowing()) {
                ref[0].dismiss();
            }
            if (spec.onClick() != null) {
                spec.onClick().run();
            }
        });
        return btn;
    }

    private void decorateWindow(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        int screenWidthDp = activity.getResources().getConfiguration().screenWidthDp;
        boolean crossBlur = applyWindowGlassBlur(window, palette.glassEnabled());
        int sheetFill = resolveSheetSurfaceColor(palette.day(), palette.glassEnabled(), crossBlur);
        float strokePx = palette.glassEnabled()
                ? Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f)
                : 0f;
        int strokeColor = palette.glassEnabled() ? (palette.day() ? 0x70FFFFFF : 0x1EFFFFFF) : 0;
        window.setBackgroundDrawable(new InstallerMiuixPrimitives.SquircleDrawable(
                sheetFill, strokeColor, dp(28), strokePx));
        window.setDimAmount(crossBlur ? 0.36f : 0.48f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (screenWidthDp > 0 && screenWidthDp < 600) {
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.y = dp(10);
            window.setAttributes(attrs);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
            window.setLayout(dp(Math.max(1, screenWidthDp - 20)), ViewGroup.LayoutParams.WRAP_CONTENT);
        } else {
            int widthDp = screenWidthDp > 0 ? Math.min(440, Math.max(1, screenWidthDp - 36)) : 400;
            window.setLayout(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean applyWindowGlassBlur(Window window, boolean enabled) {
        if (Build.VERSION.SDK_INT < 31) return false;
        try {
            WindowManager wm = window.getWindowManager();
            boolean supported = enabled && wm != null && wm.isCrossWindowBlurEnabled();
            WindowManager.LayoutParams attrs = window.getAttributes();
            if (supported) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                attrs.setBlurBehindRadius(dp(18));
                window.setAttributes(attrs);
                window.setBackgroundBlurRadius(dp(32));
                return true;
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            attrs.setBlurBehindRadius(0);
            window.setAttributes(attrs);
            window.setBackgroundBlurRadius(0);
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
