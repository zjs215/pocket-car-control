package com.otrong.carcontrol.appearance;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.ActionMode;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

public final class ThemeDialogs {
    public static final String DRAG_HANDLE_TAG = "miuix_sheet_drag_handle";
    public static final String TITLE_TEXT_TAG = "miuix_sheet_title_text";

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

    public static int resolveListRowFill(boolean dayPalette, boolean selected, boolean glassEnabled) {
        if (selected) {
            if (dayPalette) {
                return glassEnabled ? 0x1F256FF0 : 0xFFDEEAFE;
            }
            return glassEnabled ? 0x33599CFF : 0xFF1D3B6E;
        }
        if (dayPalette) {
            return glassEnabled ? 0x8CEFF3FA : 0xFFEFF2F7;
        }
        return glassEnabled ? 0x6B222E47 : 0xFF222E47;
    }

    public static int resolveListRowStroke(
            boolean dayPalette,
            boolean selected,
            boolean glassEnabled,
            int accentColor) {
        if (selected) {
            int rgb = accentColor & 0x00FFFFFF;
            return rgb | (dayPalette ? 0x66000000 : 0x80000000);
        }
        if (!glassEnabled) {
            return 0;
        }
        return dayPalette ? 0x66FFFFFF : 0x18FFFFFF;
    }

    public static boolean shouldStyleActionButton(int visibility, CharSequence label) {
        return visibility == View.VISIBLE || (label != null && label.length() > 0);
    }

    public static void updateDialogTitle(AlertDialog dialog, CharSequence title) {
        if (dialog == null) return;
        dialog.setTitle(title);
        Window w = dialog.getWindow();
        if (w == null) return;
        View decor = w.peekDecorView();
        if (decor == null) return;
        View tagged = decor.findViewWithTag(TITLE_TEXT_TAG);
        if (tagged instanceof TextView) {
            ((TextView) tagged).setText(title);
        }
    }

    public static boolean hasVisibleTitle(CharSequence title) {
        if (title == null) return false;
        for (int i = 0; i < title.length(); i++) {
            if (!Character.isWhitespace(title.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldInjectHandleOnlyHeader(boolean bottomSheetEnabled, boolean hasCustomTitle) {
        return shouldInjectHandleOnlyHeader(bottomSheetEnabled, hasCustomTitle, false);
    }

    public static boolean shouldInjectHandleOnlyHeader(
            boolean bottomSheetEnabled,
            boolean hasCustomTitle,
            boolean bodyHasEmbeddedHandle) {
        return bottomSheetEnabled && !hasCustomTitle && !bodyHasEmbeddedHandle;
    }

    public static boolean isEmbeddedDragHandleCandidate(
            boolean decorativeAccessibility,
            int widthPx,
            int heightPx,
            float density) {
        if (!decorativeAccessibility || widthPx <= 0 || heightPx <= 0) {
            return false;
        }
        float d = density > 0f ? density : 1f;
        int minWidthPx = Math.max(1, Math.round(24f * d));
        int maxWidthPx = Math.round(64f * d);
        int minHeightPx = Math.max(1, Math.round(2f * d));
        int maxHeightPx = Math.round(8f * d);
        return widthPx >= minWidthPx && widthPx <= maxWidthPx
                && heightPx >= minHeightPx && heightPx <= maxHeightPx;
    }

    public static boolean hasLeadingEmbeddedDragHandle(View customView, float density) {
        if (customView == null) return false;
        if (DRAG_HANDLE_TAG.equals(customView.getTag())) return true;
        View current = customView;
        if (current instanceof ScrollView scroll && scroll.getChildCount() > 0) {
            current = scroll.getChildAt(0);
            if (DRAG_HANDLE_TAG.equals(current.getTag())) return true;
        }
        if (!(current instanceof LinearLayout layout) || layout.getOrientation() != LinearLayout.VERTICAL) {
            return false;
        }
        for (int i = 0; i < layout.getChildCount(); i++) {
            View child = layout.getChildAt(i);
            if (child == null || child.getVisibility() == View.GONE) continue;
            if (isSingleDragHandleView(child, density)) {
                return true;
            }
            if (child instanceof ViewGroup wrapper && wrapper.getChildCount() == 1) {
                View inner = wrapper.getChildAt(0);
                if (inner != null && inner.getVisibility() != View.GONE && isSingleDragHandleView(inner, density)) {
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    private static boolean isSingleDragHandleView(View candidate, float density) {
        if (DRAG_HANDLE_TAG.equals(candidate.getTag())) {
            return true;
        }
        if (candidate.getClass() != View.class) {
            return false;
        }
        ViewGroup.LayoutParams lp = candidate.getLayoutParams();
        boolean decorative = candidate.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO;
        return lp != null && isEmbeddedDragHandleCandidate(decorative, lp.width, lp.height, density);
    }

    public boolean isDay() {
        return styles.isDay();
    }

    public static boolean isDayPalette(ThemeStyles.Palette palette) {
        return palette == ThemeStyles.DAY || palette == MIUIX_DAY;
    }

    public Context context() {
        Context base = styles.dialogContext(owner);
        if (miuixBottomSheetEnabled && !isDay()) {
            return new ContextThemeWrapper(base, android.R.style.Theme_Material_Dialog_Alert);
        }
        return base;
    }

    public AlertDialog.Builder builder() {
        return new AlertDialog.Builder(context()) {
            private boolean hasCustomTitle;
            private View customBodyView;
            private final AlertDialog[] createdDialogRef = new AlertDialog[1];

            @Override public AlertDialog.Builder setTitle(CharSequence title) {
                if (!hasVisibleTitle(title)) {
                    hasCustomTitle = false;
                    super.setTitle(null);
                    return super.setCustomTitle(null);
                }
                hasCustomTitle = true;
                super.setTitle(title);
                return super.setCustomTitle(buildTitleView(getContext(), title));
            }

            @Override public AlertDialog.Builder setTitle(int titleId) {
                CharSequence resolved = getContext().getText(titleId);
                return setTitle(resolved);
            }

            @Override public AlertDialog.Builder setCustomTitle(View customTitleView) {
                hasCustomTitle = customTitleView != null;
                return super.setCustomTitle(customTitleView);
            }

            @Override public AlertDialog.Builder setView(View view) {
                customBodyView = view;
                return super.setView(view);
            }

            @Override public AlertDialog.Builder setView(int layoutResId) {
                customBodyView = null;
                return super.setView(layoutResId);
            }

            @Override public AlertDialog.Builder setItems(
                    CharSequence[] items,
                    DialogInterface.OnClickListener listener) {
                if (!miuixBottomSheetEnabled || items == null) {
                    return super.setItems(items, listener);
                }
                MiuixChoiceAdapter adapter = MiuixChoiceAdapter.forActionItems(
                        ThemeDialogs.this, createdDialogRef, items, listener);
                return super.setAdapter(adapter, null);
            }

            @Override public AlertDialog.Builder setSingleChoiceItems(
                    CharSequence[] items,
                    int checkedItem,
                    DialogInterface.OnClickListener listener) {
                if (!miuixBottomSheetEnabled || items == null) {
                    return super.setSingleChoiceItems(items, checkedItem, listener);
                }
                MiuixChoiceAdapter adapter = MiuixChoiceAdapter.forSingleChoice(
                        ThemeDialogs.this, createdDialogRef, items, null, checkedItem, listener);
                return super.setAdapter(adapter, null);
            }

            @Override public AlertDialog.Builder setSingleChoiceItems(
                    ListAdapter sourceAdapter,
                    int checkedItem,
                    DialogInterface.OnClickListener listener) {
                if (!miuixBottomSheetEnabled || sourceAdapter == null) {
                    return super.setSingleChoiceItems(sourceAdapter, checkedItem, listener);
                }
                CharSequence[] labels = new CharSequence[sourceAdapter.getCount()];
                for (int i = 0; i < labels.length; i++) {
                    Object item = sourceAdapter.getItem(i);
                    labels[i] = item == null ? "" : item.toString();
                }
                MiuixChoiceAdapter adapter = MiuixChoiceAdapter.forSingleChoice(
                        ThemeDialogs.this, createdDialogRef, labels, sourceAdapter, checkedItem, listener);
                return super.setAdapter(adapter, null);
            }

            @Override public AlertDialog.Builder setMultiChoiceItems(
                    CharSequence[] items,
                    boolean[] checkedItems,
                    DialogInterface.OnMultiChoiceClickListener listener) {
                if (!miuixBottomSheetEnabled || items == null) {
                    return super.setMultiChoiceItems(items, checkedItems, listener);
                }
                MiuixChoiceAdapter adapter = MiuixChoiceAdapter.forMultiChoice(
                        ThemeDialogs.this, createdDialogRef, items, checkedItems, listener);
                return super.setAdapter(adapter, null);
            }

            @Override public AlertDialog create() {
                float density = getContext().getResources().getDisplayMetrics().density;
                boolean embeddedHandle = hasLeadingEmbeddedDragHandle(customBodyView, density);
                if (shouldInjectHandleOnlyHeader(miuixBottomSheetEnabled, hasCustomTitle, embeddedHandle)) {
                    super.setCustomTitle(buildHandleOnlyView(getContext()));
                } else if (!hasCustomTitle) {
                    super.setCustomTitle(null);
                }
                AlertDialog dialog = super.create();
                createdDialogRef[0] = dialog;
                installAutoDecorateCallback(dialog);
                return dialog;
            }

            @Override public AlertDialog show() {
                AlertDialog dialog = create();
                dialog.show();
                decorate(dialog);
                return dialog;
            }
        };
    }

    private void installAutoDecorateCallback(AlertDialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        Window.Callback current = window.getCallback();
        if (current == null || current instanceof AutoDecorateWindowCallback) return;
        window.setCallback(new AutoDecorateWindowCallback(current, () -> decorate(dialog)));
    }

    private View buildHandleOnlyView(Context context) {
        ThemeStyles.Palette colors = palette();
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(22), dp(10), dp(22), dp(4));

        View handle = new View(context);
        handle.setTag(DRAG_HANDLE_TAG);
        handle.setBackground(rounded(isDayPalette(colors) ? 0x2811141C : 0x42FFFFFF, 99));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        container.addView(handle, handleLp);
        return container;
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
        handle.setTag(DRAG_HANDLE_TAG);
        handle.setBackground(rounded(isDayPalette(colors) ? 0x2811141C : 0x42FFFFFF, 99));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(12);
        container.addView(handle, handleLp);

        TextView heading = new TextView(context);
        heading.setTag(TITLE_TEXT_TAG);
        heading.setText(title);
        heading.setTextColor(colors.ink());
        heading.setTextSize(19.5f);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        markAccessibilityHeading(heading);
        container.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return container;
    }

    @SuppressLint("ObsoleteSdkInt")
    private static void markAccessibilityHeading(View view) {
        if (view != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Api28ViewImpl.setAccessibilityHeading(view, true);
        }
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static final class Api28ViewImpl {
        static void setAccessibilityHeading(View view, boolean isHeading) {
            view.setAccessibilityHeading(isHeading);
        }
    }

    TextView heading(Context context, CharSequence title) {
        TextView heading = new TextView(context);
        heading.setTag(TITLE_TEXT_TAG);
        heading.setText(title);
        heading.setTextColor(palette().ink());
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        markAccessibilityHeading(heading);
        heading.setPadding(dp(24), dp(22), dp(24), dp(12));
        return heading;
    }

    public void decorate(AlertDialog dialog) {
        if (dialog == null) return;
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
                if (miuixGlassBlurEnabled) {
                    sheetBg.setStroke(1, dayPalette ? 0x68FFFFFF : 0x1AFFFFFF);
                }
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
            if (miuixBottomSheetEnabled && list.getAdapter() instanceof MiuixChoiceAdapter) {
                list.setDivider(new ColorDrawable(Color.TRANSPARENT));
                list.setDividerHeight(dp(7));
                list.setSelector(new ColorDrawable(Color.TRANSPARENT));
                list.setPadding(dp(18), dp(4), dp(18), dp(10));
                list.setClipToPadding(false);
                list.setVerticalScrollBarEnabled(false);
            } else {
                list.setDivider(new ColorDrawable((colors.border() & 0x00ffffff) | 0x33000000));
                list.setDividerHeight(dp(1));
            }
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
        boolean dayPalette = isDayPalette(colors);
        input.setTextColor(colors.ink());
        input.setHintTextColor(colors.muted());
        int radius = miuixBottomSheetEnabled ? 15 : 14;
        int fill = miuixBottomSheetEnabled
                ? resolveListRowFill(dayPalette, false, miuixGlassBlurEnabled)
                : colors.control();
        GradientDrawable bg = rounded(fill, radius);
        if (miuixBottomSheetEnabled && miuixGlassBlurEnabled) {
            bg.setStroke(1, resolveListRowStroke(dayPalette, false, true, colors.accent()));
        }
        input.setBackground(bg);
        input.setTextSize(16);
        input.setMinHeight(dp(50));
        input.setPadding(dp(14), dp(11), dp(14), dp(11));
    }

    public void styleField(Button button) {
        ThemeStyles.Palette colors = palette();
        boolean dayPalette = isDayPalette(colors);
        button.setTextColor(colors.ink());
        button.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        button.setTextSize(15);
        button.setMinHeight(dp(49));
        button.setMinimumHeight(dp(49));
        button.setStateListAnimator(null);
        int radius = miuixBottomSheetEnabled ? 15 : 12;
        int fill = miuixBottomSheetEnabled
                ? resolveListRowFill(dayPalette, false, miuixGlassBlurEnabled)
                : colors.control();
        int stroke = miuixBottomSheetEnabled
                ? resolveListRowStroke(dayPalette, false, miuixGlassBlurEnabled, colors.accent())
                : 0;
        button.setBackground(ripple(fill, stroke, colors.accent(), radius));
        button.setPadding(dp(14), dp(10), dp(14), dp(10));
    }

    private void styleAction(Button button, boolean primary, boolean quiet) {
        if (button == null || !shouldStyleActionButton(button.getVisibility(), button.getText())) return;
        ThemeStyles.Palette colors = palette();
        boolean dayPalette = isDayPalette(colors);
        int fill = primary ? colors.accent()
                : quiet ? Color.TRANSPARENT
                : (miuixBottomSheetEnabled
                        ? resolveListRowFill(dayPalette, false, miuixGlassBlurEnabled)
                        : colors.control());
        int stroke = (!primary && !quiet && miuixBottomSheetEnabled)
                ? resolveListRowStroke(dayPalette, false, miuixGlassBlurEnabled, colors.accent())
                : 0;
        int ink = primary
                ? (miuixBottomSheetEnabled || dayPalette ? Color.WHITE : colors.background())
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
        button.setBackground(ripple(fill, stroke, primary ? ink : colors.accent(), radius));
        button.setPadding(dp(13), dp(6), dp(13), dp(6));
        if (button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins) {
            margins.setMarginStart(dp(6));
            button.setLayoutParams(margins);
        }
    }

    private GradientDrawable rounded(int color, int radius) {
        return roundedWithStroke(color, 0, radius);
    }

    private GradientDrawable roundedWithStroke(int color, int strokeColor, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if ((strokeColor >>> 24) != 0) {
            shape.setStroke(1, strokeColor);
        }
        return shape;
    }

    private RippleDrawable ripple(int fill, int strokeColor, int tint, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((tint & 0x00ffffff) | 0x26000000),
                roundedWithStroke(fill, strokeColor, radius), rounded(Color.WHITE, radius));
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

    private static void attachRowSpringPress(View target) {
        final DecelerateInterpolator downInterp = new DecelerateInterpolator(1.5f);
        final OvershootInterpolator upInterp = new OvershootInterpolator(1.35f);
        target.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN && v.isEnabled()) {
                v.animate().cancel();
                v.animate().scaleX(0.972f).scaleY(0.972f).setDuration(85L)
                        .setInterpolator(downInterp).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(190L)
                        .setInterpolator(upInterp).start();
            }
            return false;
        });
    }

    private static final class MiuixChoiceAdapter extends BaseAdapter {
        private enum Mode { ACTION_ITEMS, SINGLE_CHOICE, MULTI_CHOICE }

        private final ThemeDialogs host;
        private final AlertDialog[] dialogRef;
        private final Mode mode;
        private final CharSequence[] items;
        private final ListAdapter iconSourceAdapter;
        private int selectedIndex;
        private final boolean[] checkedState;
        private final boolean[] callerCheckedRef;
        private final DialogInterface.OnClickListener itemListener;
        private final DialogInterface.OnMultiChoiceClickListener multiListener;

        private MiuixChoiceAdapter(
                ThemeDialogs host,
                AlertDialog[] dialogRef,
                Mode mode,
                CharSequence[] items,
                ListAdapter iconSourceAdapter,
                int selectedIndex,
                boolean[] checkedState,
                boolean[] callerCheckedRef,
                DialogInterface.OnClickListener itemListener,
                DialogInterface.OnMultiChoiceClickListener multiListener) {
            this.host = host;
            this.dialogRef = dialogRef;
            this.mode = mode;
            this.items = items;
            this.iconSourceAdapter = iconSourceAdapter;
            this.selectedIndex = selectedIndex;
            this.checkedState = checkedState;
            this.callerCheckedRef = callerCheckedRef;
            this.itemListener = itemListener;
            this.multiListener = multiListener;
        }

        static MiuixChoiceAdapter forActionItems(
                ThemeDialogs host,
                AlertDialog[] dialogRef,
                CharSequence[] items,
                DialogInterface.OnClickListener listener) {
            return new MiuixChoiceAdapter(host, dialogRef, Mode.ACTION_ITEMS, items, null,
                    -1, null, null, listener, null);
        }

        static MiuixChoiceAdapter forSingleChoice(
                ThemeDialogs host,
                AlertDialog[] dialogRef,
                CharSequence[] items,
                ListAdapter iconSourceAdapter,
                int checkedItem,
                DialogInterface.OnClickListener listener) {
            return new MiuixChoiceAdapter(host, dialogRef, Mode.SINGLE_CHOICE, items, iconSourceAdapter,
                    checkedItem, null, null, listener, null);
        }

        static MiuixChoiceAdapter forMultiChoice(
                ThemeDialogs host,
                AlertDialog[] dialogRef,
                CharSequence[] items,
                boolean[] checkedItems,
                DialogInterface.OnMultiChoiceClickListener listener) {
            boolean[] state = new boolean[items.length];
            if (checkedItems != null) {
                System.arraycopy(checkedItems, 0, state, 0, Math.min(items.length, checkedItems.length));
            }
            return new MiuixChoiceAdapter(host, dialogRef, Mode.MULTI_CHOICE, items, null,
                    -1, state, checkedItems, null, listener);
        }

        @Override public int getCount() {
            return items.length;
        }

        @Override public Object getItem(int position) {
            return items[position];
        }

        @Override public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Context ctx = parent.getContext();
            RowHolder holder;
            if (convertView != null && convertView.getTag() instanceof RowHolder existing) {
                holder = existing;
            } else {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(host.dp(50));
                row.setPadding(host.dp(15), host.dp(11), host.dp(14), host.dp(11));

                ImageView leadingIcon = new ImageView(ctx);
                leadingIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(host.dp(34), host.dp(34));
                iconLp.setMarginEnd(host.dp(12));
                row.addView(leadingIcon, iconLp);

                TextView label = new TextView(ctx);
                label.setTextSize(15f);
                label.setLineSpacing(host.dp(2), 1f);
                LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                row.addView(label, labelLp);

                View indicator = new View(ctx);
                LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(host.dp(22), host.dp(22));
                indLp.setMarginStart(host.dp(10));
                row.addView(indicator, indLp);

                attachRowSpringPress(row);
                holder = new RowHolder(row, leadingIcon, label, indicator);
                row.setTag(holder);
            }

            ThemeStyles.Palette colors = host.palette();
            boolean dayPalette = isDayPalette(colors);
            boolean glass = host.isMiuixGlassBlurEnabled();
            boolean active = mode == Mode.SINGLE_CHOICE
                    ? position == selectedIndex
                    : (mode == Mode.MULTI_CHOICE && checkedState != null && checkedState[position]);

            int fill = resolveListRowFill(dayPalette, active, glass);
            int stroke = resolveListRowStroke(dayPalette, active, glass, colors.accent());
            holder.row.setBackground(host.ripple(fill, stroke, colors.accent(), 16));

            Drawable iconDrawable = extractLeadingDrawable(position, parent);
            if (iconDrawable != null) {
                holder.leadingIcon.setImageDrawable(iconDrawable);
                holder.leadingIcon.setVisibility(View.VISIBLE);
            } else {
                holder.leadingIcon.setImageDrawable(null);
                holder.leadingIcon.setVisibility(View.GONE);
            }

            CharSequence text = items[position];
            holder.label.setText(text == null ? "" : text);
            holder.label.setTextColor(active ? colors.accent() : colors.ink());
            holder.label.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);

            if (mode == Mode.ACTION_ITEMS) {
                holder.indicator.setVisibility(View.GONE);
            } else {
                holder.indicator.setVisibility(View.VISIBLE);
                holder.indicator.setBackground(new ChoiceBadgeDrawable(
                        mode == Mode.MULTI_CHOICE,
                        active,
                        colors.accent(),
                        dayPalette ? 0x3311141C : 0x38FFFFFF,
                        ctx.getResources().getDisplayMetrics().density));
            }

            holder.row.setOnClickListener(v -> onRowClicked(position));
            return holder.row;
        }

        private Drawable extractLeadingDrawable(int position, ViewGroup parent) {
            if (iconSourceAdapter == null || position < 0 || position >= iconSourceAdapter.getCount()) {
                return null;
            }
            try {
                View sourceView = iconSourceAdapter.getView(position, null, parent);
                if (sourceView instanceof TextView tv) {
                    Drawable[] rel = tv.getCompoundDrawablesRelative();
                    if (rel[0] != null) return rel[0];
                    Drawable[] abs = tv.getCompoundDrawables();
                    if (abs[0] != null) return abs[0];
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        private void onRowClicked(int position) {
            AlertDialog dialog = dialogRef[0];
            if (mode == Mode.ACTION_ITEMS) {
                if (itemListener != null) {
                    itemListener.onClick(dialog, position);
                }
                if (dialog != null && dialog.isShowing()) {
                    dialog.dismiss();
                }
            } else if (mode == Mode.SINGLE_CHOICE) {
                selectedIndex = position;
                notifyDataSetChanged();
                if (itemListener != null) {
                    itemListener.onClick(dialog, position);
                }
            } else if (mode == Mode.MULTI_CHOICE && checkedState != null) {
                boolean next = !checkedState[position];
                checkedState[position] = next;
                if (callerCheckedRef != null && position < callerCheckedRef.length) {
                    callerCheckedRef[position] = next;
                }
                notifyDataSetChanged();
                if (multiListener != null) {
                    multiListener.onClick(dialog, position, next);
                }
            }
        }

        private record RowHolder(LinearLayout row, ImageView leadingIcon, TextView label, View indicator) {}
    }

    private static final class ChoiceBadgeDrawable extends Drawable {
        private final boolean squareCheck;
        private final boolean checked;
        private final int accentColor;
        private final int idleRingColor;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        ChoiceBadgeDrawable(boolean squareCheck, boolean checked, int accentColor, int idleRingColor, float density) {
            this.squareCheck = squareCheck;
            this.checked = checked;
            this.accentColor = accentColor;
            this.idleRingColor = idleRingColor;
            this.density = density;
        }

        @Override
        public void draw(Canvas canvas) {
            RectF b = new RectF(getBounds());
            float inset = 1.2f * density;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            if (checked) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accentColor);
                if (squareCheck) {
                    float r = 6.5f * density;
                    canvas.drawRoundRect(rect, r, r, paint);
                } else {
                    canvas.drawOval(rect, paint);
                }
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(2.0f * density);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                float cx = rect.centerX();
                float cy = rect.centerY();
                float u = rect.width() * 0.24f;
                canvas.drawLine(cx - u * 1.05f, cy + u * 0.05f, cx - u * 0.20f, cy + u * 0.85f, paint);
                canvas.drawLine(cx - u * 0.20f, cy + u * 0.85f, cx + u * 1.15f, cy - u * 0.70f, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(idleRingColor);
                paint.setStrokeWidth(1.5f * density);
                if (squareCheck) {
                    float r = 6.5f * density;
                    canvas.drawRoundRect(rect, r, r, paint);
                } else {
                    canvas.drawOval(rect, paint);
                }
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class AutoDecorateWindowCallback implements Window.Callback {
        private final Window.Callback delegate;
        private final Runnable onAttachedAction;

        AutoDecorateWindowCallback(Window.Callback delegate, Runnable onAttachedAction) {
            this.delegate = delegate;
            this.onAttachedAction = onAttachedAction;
        }

        @Override public boolean dispatchKeyEvent( android.view.KeyEvent event) {
            return delegate.dispatchKeyEvent(event);
        }

        @Override public boolean dispatchKeyShortcutEvent(android.view.KeyEvent event) {
            return delegate.dispatchKeyShortcutEvent(event);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            return delegate.dispatchTouchEvent(event);
        }

        @Override public boolean dispatchTrackballEvent(MotionEvent event) {
            return delegate.dispatchTrackballEvent(event);
        }

        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return delegate.dispatchGenericMotionEvent(event);
        }

        @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return delegate.dispatchPopulateAccessibilityEvent(event);
        }

        @Override public View onCreatePanelView(int featureId) {
            return delegate.onCreatePanelView(featureId);
        }

        @Override public boolean onCreatePanelMenu(int featureId, Menu menu) {
            return delegate.onCreatePanelMenu(featureId, menu);
        }

        @Override public boolean onPreparePanel(int featureId, View view, Menu menu) {
            return delegate.onPreparePanel(featureId, view, menu);
        }

        @Override public boolean onMenuOpened(int featureId, Menu menu) {
            return delegate.onMenuOpened(featureId, menu);
        }

        @Override public boolean onMenuItemSelected(int featureId, MenuItem item) {
            return delegate.onMenuItemSelected(featureId, item);
        }

        @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            delegate.onWindowAttributesChanged(attrs);
        }

        @Override public void onContentChanged() {
            delegate.onContentChanged();
        }

        @Override public void onWindowFocusChanged(boolean hasFocus) {
            delegate.onWindowFocusChanged(hasFocus);
        }

        @Override public void onAttachedToWindow() {
            delegate.onAttachedToWindow();
            onAttachedAction.run();
        }

        @Override public void onDetachedFromWindow() {
            delegate.onDetachedFromWindow();
        }

        @Override public void onPanelClosed(int featureId, Menu menu) {
            delegate.onPanelClosed(featureId, menu);
        }

        @Override public boolean onSearchRequested() {
            return delegate.onSearchRequested();
        }

        @Override public boolean onSearchRequested(SearchEvent searchEvent) {
            return delegate.onSearchRequested(searchEvent);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return delegate.onWindowStartingActionMode(callback);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return delegate.onWindowStartingActionMode(callback, type);
        }

        @Override public void onActionModeStarted(ActionMode mode) {
            delegate.onActionModeStarted(mode);
        }

        @Override public void onActionModeFinished(ActionMode mode) {
            delegate.onActionModeFinished(mode);
        }

        @Override public void onProvideKeyboardShortcuts(
                List<KeyboardShortcutGroup> data, Menu menu, int deviceId) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }
}
