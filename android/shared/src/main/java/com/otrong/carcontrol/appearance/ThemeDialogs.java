package com.otrong.carcontrol.appearance;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

public final class ThemeDialogs {
    private static final ThemeStyles.Palette CLASSIC = new ThemeStyles.Palette(
            0xff10161b, 0xff1c2930, 0xff2c3d46, 0xff203d38,
            0xffeff6f7, 0xffb8c9ce, 0xff9ae8ce, 0xff40515b);

    private static final ThemeStyles.Palette MIUIX_CLASSIC_DARK = new ThemeStyles.Palette(
            0xff0a0c11, 0xff181b24, 0xff242937, 0xff1b3057,
            0xfff3f5f9, 0xff8f98a8, 0xff4d94ff, 0xff2d3344);

    private static final ThemeStyles.Palette MIUIX_DAY = new ThemeStyles.Palette(
            0xfff5f6fa, 0xfffcfdff, 0xffeff2f7, 0xffdce9ff,
            0xff11141c, 0xff646e80, 0xff256ff0, 0xffdce2ec);

    private static final ThemeStyles.Palette MIUIX_NIGHT = new ThemeStyles.Palette(
            0xff09101e, 0xff161f33, 0xff222e47, 0xff1d3b6e,
            0xfff4f7fc, 0xff9ba8be, 0xff599cff, 0xff303c54);

    private final Context owner;
    private final ThemeStyles styles;
    private boolean miuixBottomSheetEnabled;
    private boolean miuixGlassBlurEnabled = true;

    public ThemeDialogs(Context owner, ThemeStyles styles) {
        this.owner = owner;
        this.styles = styles;
    }

    /**
     * Enables Xiaomi HyperOS / MIUIX 28dp floating bottom-sheet dialog presentation on phone
     * while leaving wearable callers 100% unchanged when unset.
     */
    public void setMiuixBottomSheetEnabled(boolean enabled) {
        this.miuixBottomSheetEnabled = enabled;
    }

    public boolean isMiuixBottomSheetEnabled() {
        return miuixBottomSheetEnabled;
    }

    /**
     * Controls hardware window frosted-glass blur (API 31+) and translucent glass sheet surface
     * on phone bottom-sheet drawers.
     */
    public void setMiuixGlassBlurEnabled(boolean enabled) {
        this.miuixGlassBlurEnabled = enabled;
    }

    public boolean isMiuixGlassBlurEnabled() {
        return miuixGlassBlurEnabled;
    }

    public static int resolveSheetSurfaceColor(
            int baseSurfaceRgb,
            boolean dayPalette,
            boolean glassEnabled,
            boolean crossWindowBlurSupported) {
        int rgb = baseSurfaceRgb & 0x00FFFFFF;
        if (!glassEnabled) {
            return rgb | 0xFF000000;
        }
        int alpha;
        if (crossWindowBlurSupported) {
            alpha = dayPalette ? 0xD6 : 0xBD;
        } else {
            alpha = dayPalette ? 0xF0 : 0xE8;
        }
        return rgb | (alpha << 24);
    }

    public boolean isDay() {
        return styles.isDay();
    }

    public static boolean isDayPalette(ThemeStyles.Palette palette) {
        return palette == ThemeStyles.DAY || palette == MIUIX_DAY;
    }

    public Context context() {
        return styles.dialogContext(owner);
    }

    public AlertDialog.Builder builder() {
        return new AlertDialog.Builder(context()) {
            @Override public AlertDialog.Builder setTitle(CharSequence title) {
                super.setTitle(title);
                return setCustomTitle(buildTitleView(getContext(), title));
            }

            @Override public AlertDialog show() {
                AlertDialog dialog = super.show();
                decorate(dialog);
                return dialog;
            }
        };
    }

    private View buildTitleView(Context context, CharSequence title) {
        if (!miuixBottomSheetEnabled) {
            return heading(context, title);
        }
        ThemeStyles.Palette colors = palette();
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(22), dp(10), dp(22), dp(10));

        View handle = new View(context);
        handle.setBackground(rounded(isDayPalette(colors) ? 0x2811141C : 0x42FFFFFF, 99));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(12);
        container.addView(handle, handleLp);

        TextView heading = new TextView(context);
        heading.setText(title);
        heading.setTextColor(colors.ink());
        heading.setTextSize(19.5f);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setAccessibilityHeading(true);
        container.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return container;
    }

    TextView heading(Context context, CharSequence title) {
        TextView heading = new TextView(context);
        heading.setText(title);
        heading.setTextColor(palette().ink());
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(24), dp(22), dp(24), dp(12));
        return heading;
    }

    public void decorate(AlertDialog dialog) {
        ThemeStyles.Palette colors = palette();
        boolean dayPalette = isDayPalette(colors);
        int baseSurface = miuixBottomSheetEnabled
                ? colors.surface()
                : (colors == ThemeStyles.DAY ? 0xfff6fafd
                        : colors == ThemeStyles.NIGHT ? 0xff1e2c40 : colors.surface());
        Window window = dialog.getWindow();
        if (window != null) {
            int screenWidth = owner.getResources().getConfiguration().screenWidthDp;
            if (miuixBottomSheetEnabled) {
                boolean crossBlur = applyWindowGlassBlur(window, miuixGlassBlurEnabled);
                int sheetFill = resolveSheetSurfaceColor(
                        baseSurface, dayPalette, miuixGlassBlurEnabled, crossBlur);
                GradientDrawable sheetBg = rounded(sheetFill, 28);
                int strokeColor = miuixGlassBlurEnabled
                        ? (dayPalette ? 0x2211141C : 0x33FFFFFF)
                        : (dayPalette ? 0x1411141C : 0x20FFFFFF);
                sheetBg.setStroke(Math.max(1, dp(1)), strokeColor);
                window.setBackgroundDrawable(sheetBg);
                window.setDimAmount(crossBlur ? 0.36f : 0.48f);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                if (screenWidth > 0 && screenWidth < 600) {
                    window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    WindowManager.LayoutParams attrs = window.getAttributes();
                    attrs.y = dp(10);
                    window.setAttributes(attrs);
                    window.setWindowAnimations(android.R.style.Animation_InputMethod);
                    window.setLayout(dp(Math.max(1, screenWidth - 20)), ViewGroup.LayoutParams.WRAP_CONTENT);
                } else {
                    window.setLayout(dp(Math.min(440, Math.max(1, screenWidth - 36))),
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                }
            } else {
                window.setBackgroundDrawable(rounded(baseSurface, 24));
                window.setDimAmount(0.55f);
                window.setLayout(dp(Math.min(420, Math.max(1, screenWidth - 36))),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) {
            message.setTextSize(miuixBottomSheetEnabled ? 14.5f : 15f);
            message.setTextColor(colors.muted());
            message.setLineSpacing(dp(4), 1f);
        }
        ListView list = dialog.getListView();
        if (list != null) {
            list.setDivider(new ColorDrawable((colors.border() & 0x00ffffff) | 0x33000000));
            list.setDividerHeight(dp(1));
        }
        styleAction(dialog.getButton(AlertDialog.BUTTON_POSITIVE), true, false);
        styleAction(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), false, false);
        styleAction(dialog.getButton(AlertDialog.BUTTON_NEUTRAL), false, true);
        bindRotaryScroll(dialog, list);
    }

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
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                attrs.setBlurBehindRadius(0);
                window.setAttributes(attrs);
                window.setBackgroundBlurRadius(0);
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void bindRotaryScroll(AlertDialog dialog, View scrollTarget) {
        if (dialog == null || dialog.getWindow() == null) return;
        View target = scrollTarget != null ? scrollTarget : dialog.getListView();
        if (target == null) {
            target = findScrollableView(dialog.findViewById(android.R.id.content));
        }
        if (target == null) return;
        View scrollable = target;
        scrollable.setFocusable(true);
        scrollable.setFocusableInTouchMode(true);
        scrollable.requestFocus();
        scrollable.post(scrollable::requestFocus);
        dialog.getWindow().getDecorView().setOnGenericMotionListener((view, event) -> {
            if (event == null || event.getAction() != MotionEvent.ACTION_SCROLL) return false;
            if (!event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                    && !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
                return false;
            }
            float scroll = event.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (scroll == 0f) scroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (scroll == 0f) return false;
            float factor = ViewConfiguration.get(view.getContext()).getScaledVerticalScrollFactor();
            if (factor <= 0f) factor = 48f * view.getResources().getDisplayMetrics().density;
            int deltaY = Math.round(-scroll * factor);
            if (deltaY == 0) return true;
            if (scrollable instanceof AbsListView listView) {
                listView.scrollListBy(deltaY);
                return true;
            }
            if (scrollable instanceof ScrollView scrollView) {
                scrollView.scrollBy(0, deltaY);
                return true;
            }
            return false;
        });
    }

    private static View findScrollableView(View root) {
        if (root == null) return null;
        if (root instanceof AbsListView || root instanceof ScrollView) return root;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findScrollableView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    public void styleInput(EditText input) {
        ThemeStyles.Palette colors = palette();
        input.setTextColor(colors.ink());
        input.setHintTextColor(colors.muted());
        input.setBackground(rounded(colors.control(), miuixBottomSheetEnabled ? 15 : 14));
        input.setTextSize(16);
        input.setMinHeight(dp(50));
        input.setPadding(dp(14), dp(11), dp(14), dp(11));
    }

    public void styleField(Button button) {
        ThemeStyles.Palette colors = palette();
        button.setTextColor(colors.ink());
        button.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        button.setTextSize(15);
        button.setMinHeight(dp(49));
        button.setMinimumHeight(dp(49));
        button.setStateListAnimator(null);
        button.setBackground(ripple(colors.control(), colors.accent(), miuixBottomSheetEnabled ? 15 : 12));
        button.setPadding(dp(14), dp(10), dp(14), dp(10));
    }

    private void styleAction(Button button, boolean primary, boolean quiet) {
        if (button == null || button.getVisibility() != Button.VISIBLE) return;
        ThemeStyles.Palette colors = palette();
        int fill = primary ? colors.accent() : quiet ? Color.TRANSPARENT : colors.control();
        int ink = primary
                ? (miuixBottomSheetEnabled || isDayPalette(colors) ? Color.WHITE : colors.background())
                : colors.ink();
        button.setTextColor(ink);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setLetterSpacing(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setStateListAnimator(null);
        int radius = miuixBottomSheetEnabled ? 14 : 12;
        button.setBackground(ripple(fill, primary ? ink : colors.accent(), radius));
        button.setPadding(dp(13), dp(6), dp(13), dp(6));
        if (button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins) {
            margins.setMarginStart(dp(6));
            button.setLayoutParams(margins);
        }
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable ripple(int fill, int tint, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((tint & 0x00ffffff) | 0x26000000),
                rounded(fill, radius), rounded(Color.WHITE, radius));
    }

    public ThemeStyles.Palette palette() {
        ThemeStyles.Palette current = styles.currentPalette();
        if (!miuixBottomSheetEnabled) {
            return current == null ? CLASSIC : current;
        }
        if (current == ThemeStyles.DAY) return MIUIX_DAY;
        if (current == ThemeStyles.NIGHT) return MIUIX_NIGHT;
        return MIUIX_CLASSIC_DARK;
    }

    private int dp(int value) {
        return Math.round(value * owner.getResources().getDisplayMetrics().density);
    }
}
