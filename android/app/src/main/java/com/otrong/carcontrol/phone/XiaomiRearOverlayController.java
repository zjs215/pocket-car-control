package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.Process;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Zero-notification rear-screen interactive overlay controller ({@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY}).
 *
 * <p>Eliminates the main-screen ongoing status-bar / shade notification completely by attaching a
 * hardware-accelerated {@link WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY} window directly
 * to Xiaomi 17 Pro / 18 Pro's secondary rear {@link Display} via {@link Context#createDisplayContext(Display)}
 * whenever the rear display is interactive ({@code Display.STATE_ON}), and detaching immediately in
 * {@code STATE_OFF / DOZE} for zero standby battery drain.
 *
 * <p>Bypasses HyperOS {@code ActivityStarterImpl.isAllowedToStartOnRearDisplay()}'s
 * {@code SECONDARY_DISPLAY_WHITE_PACKAGE} Activity lockscreen block without disabling or hiding
 * {@code com.xiaomi.subscreencenter}; includes an inline {@code 收起} toggle collapsing into a
 * pass-through edge capsule so Xiaomi's native rear clock and rear-camera viewfinder remain
 * accessible at any time.
 */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi", "ClickableViewAccessibility"})
final class XiaomiRearOverlayController {

    private static final DateTimeFormatter REAR_CLOCK_FMT = DateTimeFormatter.ofPattern("H:mm");
    private static final int MIUI_EXTRA_FLAG_SHOW_ON_LOCK_SCREEN = 0x00001000;

    private final Context appContext;
    private final IntConsumer onSlotTapped;
    private final Runnable onRefreshTapped;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager attachedWindowManager;
    private RearDirectOverlayView attachedView;
    private int attachedDisplayId = -1;
    private boolean collapsedToCapsule;
    private boolean displayListenerRegistered;

    private final DisplayManager.DisplayListener activeDisplayWatcher = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) {}

        @Override public void onDisplayRemoved(int displayId) {
            if (displayId == attachedDisplayId) {
                detachWindow();
            }
        }

        @Override public void onDisplayChanged(int displayId) {
            if (attachedDisplayId <= Display.DEFAULT_DISPLAY || displayId != attachedDisplayId) return;
            DisplayManager dm = appContext.getSystemService(DisplayManager.class);
            Display d = dm == null ? null : dm.getDisplay(displayId);
            if (d == null || !XiaomiRearScreenModel.isRearDisplayStateInteractive(d.getState())) {
                detachWindow();
            }
        }
    };

    XiaomiRearOverlayController(
            Context appContext,
            IntConsumer onSlotTapped,
            Runnable onRefreshTapped) {
        this.appContext = appContext.getApplicationContext();
        this.onSlotTapped = onSlotTapped == null ? idx -> {} : onSlotTapped;
        this.onRefreshTapped = onRefreshTapped == null ? () -> {} : onRefreshTapped;
    }

    static boolean canDrawRearOverlay(Context context) {
        return context != null && Settings.canDrawOverlays(context);
    }

    /**
     * Best-effort self-grant for {@code OP_SYSTEM_ALERT_WINDOW (24)} and Xiaomi
     * {@code OP_SHOW_WHEN_LOCKED (10020)} strictly targeting our own package/UID when the owner
     * explicitly selects {@link XiaomiRearEnhancementPolicy.CarrierMode#WINDOW_OVERLAY} and Shizuku
     * is already running &amp; authorized. Never touches any third-party package.
     */
    static boolean tryAutoGrantOwnOverlayOpsViaShizuku(Context context) {
        if (context == null) return false;
        try {
            if (!Shizuku.pingBinder()
                    || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            IBinder raw = SystemServiceHelper.getSystemService(Context.APP_OPS_SERVICE);
            if (raw == null) return false;
            Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
            Object service = stubCls.getMethod("asInterface", IBinder.class)
                    .invoke(null, new ShizukuBinderWrapper(raw));
            if (service == null) return false;
            Method setMode = service.getClass().getMethod(
                    "setMode", int.class, int.class, String.class, int.class);
            int myUid = Process.myUid();
            String myPkg = context.getPackageName();
            setMode.invoke(service, JumpPermissionInspector.AOSP_OP_SYSTEM_ALERT_WINDOW,
                    myUid, myPkg, AppOpsManager.MODE_ALLOWED);
            try {
                setMode.invoke(service, JumpPermissionInspector.XIAOMI_OP_SHOW_WHEN_LOCKED,
                        myUid, myPkg, AppOpsManager.MODE_ALLOWED);
            } catch (Throwable ignoredMiuiOp) {
                // Non-MIUI or restricted custom op code; standard overlay op still succeeded.
            }
            return Settings.canDrawOverlays(context);
        } catch (Throwable ignored) {
            return false;
        }
    }

    boolean isAttached() {
        return attachedView != null && attachedWindowManager != null;
    }

    void syncOverlay(
            int rearDisplayId,
            boolean rearInteractive,
            String title,
            String heroLine,
            String subtitleLine,
            int subtitleColor,
            Bitmap carThumb,
            XiaomiRearScreenModel.BackgroundStyle bgStyle,
            int accentColor,
            List<PhoneCockpitCard.TileModel> slots,
            List<Bitmap> renderedSlotIcons,
            boolean modelArmed,
            boolean showButtonBackground,
            CarAction pendingConfirm,
            XiaomiRearScreenModel.LensGeometry lensGeo,
            XiaomiRearScreenModel.LensRingsSpec ringsSpec) {
        if (rearDisplayId <= Display.DEFAULT_DISPLAY
                || !rearInteractive
                || !canDrawRearOverlay(appContext)) {
            detachWindow();
            return;
        }
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display rearDisplay = dm == null ? null : dm.getDisplay(rearDisplayId);
        if (rearDisplay == null
                || rearDisplay.getDisplayId() <= Display.DEFAULT_DISPLAY
                || !XiaomiRearScreenModel.isRearDisplayStateInteractive(rearDisplay.getState())) {
            detachWindow();
            return;
        }

        if (attachedView != null && attachedDisplayId != rearDisplay.getDisplayId()) {
            detachWindow();
        }

        Display.Mode mode = rearDisplay.getMode();
        int physW = mode != null && mode.getPhysicalWidth() > 0
                ? Math.max(mode.getPhysicalWidth(), mode.getPhysicalHeight())
                : 904;
        int physH = mode != null && mode.getPhysicalHeight() > 0
                ? Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight())
                : 572;

        if (attachedView == null || attachedWindowManager == null) {
            try {
                Context rearCtx = appContext.createDisplayContext(rearDisplay);
                WindowManager wm = rearCtx.getSystemService(WindowManager.class);
                if (wm == null) return;
                collapsedToCapsule = false;
                RearDirectOverlayView view = new RearDirectOverlayView(
                        rearCtx,
                        onSlotTapped,
                        onRefreshTapped,
                        this::toggleCollapsedState);
                view.bindFrame(
                        title, heroLine, subtitleLine, subtitleColor, carThumb,
                        bgStyle, accentColor, slots, renderedSlotIcons, modelArmed,
                        showButtonBackground, pendingConfirm, lensGeo, ringsSpec, false);
                WindowManager.LayoutParams lp = buildLayoutParams(false, physW, physH);
                wm.addView(view, lp);
                attachedWindowManager = wm;
                attachedView = view;
                attachedDisplayId = rearDisplay.getDisplayId();
                if (!displayListenerRegistered) {
                    dm.registerDisplayListener(activeDisplayWatcher, mainHandler);
                    displayListenerRegistered = true;
                }
                return;
            } catch (RuntimeException attachFailed) {
                detachWindow();
                return;
            }
        }

        attachedView.bindFrame(
                title, heroLine, subtitleLine, subtitleColor, carThumb,
                bgStyle, accentColor, slots, renderedSlotIcons, modelArmed,
                showButtonBackground, pendingConfirm, lensGeo, ringsSpec, collapsedToCapsule);
    }

    private void toggleCollapsedState() {
        if (attachedView == null || attachedWindowManager == null) return;
        collapsedToCapsule = !collapsedToCapsule;
        DisplayManager dm = appContext.getSystemService(DisplayManager.class);
        Display d = (dm != null && attachedDisplayId > Display.DEFAULT_DISPLAY)
                ? dm.getDisplay(attachedDisplayId) : null;
        Display.Mode m = d == null ? null : d.getMode();
        int physW = m != null && m.getPhysicalWidth() > 0
                ? Math.max(m.getPhysicalWidth(), m.getPhysicalHeight()) : 904;
        int physH = m != null && m.getPhysicalHeight() > 0
                ? Math.min(m.getPhysicalWidth(), m.getPhysicalHeight()) : 572;
        try {
            attachedView.setCollapsed(collapsedToCapsule);
            attachedWindowManager.updateViewLayout(
                    attachedView, buildLayoutParams(collapsedToCapsule, physW, physH));
        } catch (RuntimeException ignored) {
        }
    }

    void detachWindow() {
        if (displayListenerRegistered) {
            displayListenerRegistered = false;
            try {
                DisplayManager dm = appContext.getSystemService(DisplayManager.class);
                if (dm != null) dm.unregisterDisplayListener(activeDisplayWatcher);
            } catch (RuntimeException ignored) {
            }
        }
        WindowManager wm = attachedWindowManager;
        RearDirectOverlayView view = attachedView;
        attachedWindowManager = null;
        attachedView = null;
        attachedDisplayId = -1;
        collapsedToCapsule = false;
        if (wm != null && view != null) {
            try {
                wm.removeViewImmediate(view);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static WindowManager.LayoutParams buildLayoutParams(boolean collapsed, int physW, int physH) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        int w;
        int h;
        if (collapsed) {
            w = Math.max(96, Math.round(physH * 0.24f));
            h = Math.max(52, Math.round(physH * 0.118f));
        } else {
            flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            w = WindowManager.LayoutParams.MATCH_PARENT;
            h = WindowManager.LayoutParams.MATCH_PARENT;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                w,
                h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT);
        if (collapsed) {
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = Math.max(12, Math.round(physW * 0.022f));
            lp.y = Math.max(24, Math.round(physH * 0.145f));
        } else {
            lp.gravity = Gravity.TOP | Gravity.START;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        lp.setTitle("PocketCarRearOverlay");
        applyMiuiExtraLockscreenFlag(lp);
        return lp;
    }

    private static void applyMiuiExtraLockscreenFlag(WindowManager.LayoutParams lp) {
        try {
            Field extraFlags = WindowManager.LayoutParams.class.getField("extraFlags");
            int cur = extraFlags.getInt(lp);
            extraFlags.setInt(lp, cur | MIUI_EXTRA_FLAG_SHOW_ON_LOCK_SCREEN);
        } catch (Throwable ignored) {
        }
    }

    /**
     * DPI-invariant physical-pixel interactive cockpit rendered directly on the secondary rear
     * display without {@code RemoteViews} IPC size limits or main-shade notification clutter.
     */
    private static final class RearDirectOverlayView extends View {
        private static final Typeface BOLD_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable refreshDrawable;
        private final Matrix shaderMatrix = new Matrix();

        private final RectF rootRect = new RectF();
        private final RectF ringOvalRect = new RectF();
        private final RectF carDstRect = new RectF();
        private final RectF iconDstRect = new RectF();
        private final RectF clockPillRect = new RectF();
        private final RectF collapseHitRect = new RectF();
        private final RectF refreshHitRect = new RectF();
        private final RectF[] slotHitRects = {new RectF(), new RectF(), new RectF(), new RectF()};

        private final IntConsumer onSlotTapped;
        private final Runnable onRefreshTapped;
        private final Runnable onToggleCollapse;

        private String title = "";
        private String heroLine = "--";
        private String subtitleLine = "";
        private int subtitleColor = 0xB8FFFFFF;
        private Bitmap carThumb;
        private XiaomiRearScreenModel.BackgroundStyle bgStyle = XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW;
        private int accentColor = 0xFF0D6EFD;
        private List<PhoneCockpitCard.TileModel> slots = Collections.emptyList();
        private List<Bitmap> slotIcons = Collections.emptyList();
        private boolean modelArmed;
        private boolean showButtonBackground = true;
        private CarAction pendingConfirm;
        private XiaomiRearScreenModel.LensGeometry lensGeo =
                XiaomiRearScreenModel.LensGeometry.baseline(
                        XiaomiRearScreenModel.LensRingScale.STANDARD,
                        XiaomiRearScreenModel.LensRingOffset.CENTER);
        private XiaomiRearScreenModel.LensRingsSpec ringsSpec = XiaomiRearScreenModel.LensRingsSpec.OFF;
        private boolean collapsed;

        private XiaomiRearScreenModel.BackgroundStyle cachedBackdropStyle;
        private int cachedBackdropSeed;
        private Bitmap cachedBackdropBmp;
        private BitmapShader cachedBackdropShader;

        RearDirectOverlayView(
                Context context,
                IntConsumer onSlotTapped,
                Runnable onRefreshTapped,
                Runnable onToggleCollapse) {
            super(context);
            this.onSlotTapped = onSlotTapped;
            this.onRefreshTapped = onRefreshTapped;
            this.onToggleCollapse = onToggleCollapse;
            Drawable icon = context.getDrawable(R.drawable.ic_rear_refresh);
            this.refreshDrawable = icon == null ? null : icon.mutate();
            if (this.refreshDrawable != null) {
                this.refreshDrawable.setColorFilter(
                        new PorterDuffColorFilter(0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
            }
            setClickable(true);
        }

        void setCollapsed(boolean collapsed) {
            this.collapsed = collapsed;
            invalidate();
        }

        void bindFrame(
                String title,
                String heroLine,
                String subtitleLine,
                int subtitleColor,
                Bitmap carThumb,
                XiaomiRearScreenModel.BackgroundStyle bgStyle,
                int accentColor,
                List<PhoneCockpitCard.TileModel> slots,
                List<Bitmap> slotIcons,
                boolean modelArmed,
                boolean showButtonBackground,
                CarAction pendingConfirm,
                XiaomiRearScreenModel.LensGeometry lensGeo,
                XiaomiRearScreenModel.LensRingsSpec ringsSpec,
                boolean collapsed) {
            this.title = title == null ? "" : title;
            this.heroLine = heroLine == null ? "--" : heroLine;
            this.subtitleLine = subtitleLine == null ? "" : subtitleLine;
            this.subtitleColor = subtitleColor;
            this.carThumb = carThumb;
            this.bgStyle = bgStyle == null ? XiaomiRearScreenModel.BackgroundStyle.HYPER_GLOW : bgStyle;
            this.accentColor = accentColor;
            this.slots = slots == null ? Collections.emptyList() : slots;
            this.slotIcons = slotIcons == null ? Collections.emptyList() : slotIcons;
            this.modelArmed = modelArmed;
            this.showButtonBackground = showButtonBackground;
            this.pendingConfirm = pendingConfirm;
            this.lensGeo = lensGeo == null
                    ? XiaomiRearScreenModel.LensGeometry.baseline(
                            XiaomiRearScreenModel.LensRingScale.STANDARD,
                            XiaomiRearScreenModel.LensRingOffset.CENTER)
                    : lensGeo;
            this.ringsSpec = ringsSpec == null ? XiaomiRearScreenModel.LensRingsSpec.OFF : ringsSpec;
            this.collapsed = collapsed;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                float x = event.getX();
                float y = event.getY();
                if (collapsed) {
                    onToggleCollapse.run();
                    return true;
                }
                if (!collapseHitRect.isEmpty() && collapseHitRect.contains(x, y)) {
                    onToggleCollapse.run();
                    return true;
                }
                if (!refreshHitRect.isEmpty() && refreshHitRect.contains(x, y)) {
                    onRefreshTapped.run();
                    return true;
                }
                for (int i = 0; i < slotHitRects.length; i++) {
                    if (!slotHitRects[i].isEmpty() && slotHitRects[i].contains(x, y)) {
                        onSlotTapped.accept(i);
                        return true;
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }

        private Bitmap ensureBackdropBitmap() {
            int seed = bgStyle == XiaomiRearScreenModel.BackgroundStyle.CAR_PALETTE
                    ? accentColor : 0xFF0D6EFD;
            if (cachedBackdropBmp != null && !cachedBackdropBmp.isRecycled()
                    && cachedBackdropStyle == bgStyle && cachedBackdropSeed == seed) {
                return cachedBackdropBmp;
            }
            cachedBackdropBmp = XiaomiRearCardController.renderRearBackdropBitmap(
                    XiaomiRearScreenModel.BG_FRAME_W_PX,
                    XiaomiRearScreenModel.BG_FRAME_H_PX,
                    bgStyle,
                    seed);
            cachedBackdropShader = (cachedBackdropBmp == null || cachedBackdropBmp.isRecycled())
                    ? null
                    : new BitmapShader(cachedBackdropBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            cachedBackdropStyle = bgStyle;
            cachedBackdropSeed = seed;
            return cachedBackdropBmp;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            if (collapsed) {
                drawCollapsedCapsule(canvas, w, h);
                return;
            }

            // Reference physical scale (212 ref-dp across vertical display height, immune to custom DPI)
            float u = h / XiaomiRearScreenModel.REAR_TOTAL_HEIGHT_DP;
            rootRect.set(0f, 0f, w, h);

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF05070B);
            canvas.drawRect(rootRect, paint);

            Bitmap backdrop = ensureBackdropBitmap();
            if (backdrop != null && !backdrop.isRecycled() && cachedBackdropShader != null) {
                shaderMatrix.reset();
                shaderMatrix.setScale(w / backdrop.getWidth(), h / backdrop.getHeight());
                cachedBackdropShader.setLocalMatrix(shaderMatrix);
                paint.setShader(cachedBackdropShader);
                canvas.drawRect(rootRect, paint);
                paint.setShader(null);
            }

            // 1. Left dual-camera neon EV / Fuel percentage rings wrapped around physical lens cutouts
            if (ringsSpec != null && ringsSpec.isVisible()) {
                float topCx = w * lensGeo.topCxRatio();
                float topCy = h * lensGeo.topCyRatio();
                float botCx = w * lensGeo.botCxRatio();
                float botCy = h * lensGeo.botCyRatio();
                float ringR = h * lensGeo.ringRadiusHeightRatio();
                float stroke = Math.max(3.6f, h * 0.0145f);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, topCx, topCy, ringR, stroke, ringsSpec.topRing(), false);
                XiaomiRearCardController.drawLensRingOnCanvas(
                        canvas, paint, ringOvalRect, botCx, botCy, ringR, stroke, ringsSpec.bottomRing(), false);
            }

            // 2. Right 69.7% safe cockpit panel clearing left 30.3% dual-camera cutout
            float cutoutRight = w * 0.303f;
            float padH = 8.5f * u;
            float safeLeft = cutoutRight + padH;
            float safeRight = w - padH;
            float safeTop = 8.5f * u;
            float safeBottom = h - 9.0f * u;

            // Top-right clock + collapse chip ("收起") so owner can drop back to Xiaomi's native rear clock/selfie
            float collapseW = 34f * u;
            float pillH = 17.5f * u;
            float clockW = 38f * u;
            collapseHitRect.set(safeRight - collapseW, safeTop, safeRight, safeTop + pillH + 6f * u);
            RectF collapseDraw = new RectF(safeRight - collapseW, safeTop + 1f * u, safeRight, safeTop + 1f * u + pillH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x2EFFFFFF);
            canvas.drawRoundRect(collapseDraw, pillH * 0.5f, pillH * 0.5f, paint);
            drawCenteredText(canvas, "收起", collapseDraw.centerX(), collapseDraw.centerY(),
                    collapseW - 4f * u, 8.8f * u, 7.5f * u, 0xE6FFFFFF);

            clockPillRect.set(collapseDraw.left - 4.5f * u - clockW, collapseDraw.top,
                    collapseDraw.left - 4.5f * u, collapseDraw.bottom);
            paint.setColor(0x22FFFFFF);
            canvas.drawRoundRect(clockPillRect, pillH * 0.5f, pillH * 0.5f, paint);
            String nowClock = LocalTime.now().format(REAR_CLOCK_FMT);
            drawCenteredText(canvas, nowClock, clockPillRect.centerX(), clockPillRect.centerY(),
                    clockW - 4f * u, 9.2f * u, 7.8f * u, 0xD9FFFFFF);

            float headerSafeW = Math.max(80f * u, clockPillRect.left - safeLeft - 5f * u);
            float fullSafeW = Math.max(100f * u, safeRight - safeLeft);
            float btnH = 42f * u;
            float btnTop = safeBottom - btnH;

            // 3. Vehicle showcase bitmap
            if (carThumb != null && !carThumb.isRecycled()) {
                float stageTop = safeTop + (title.isEmpty() ? 26f * u : 38f * u);
                float stageBottom = btnTop - 4f * u;
                float maxCarW = fullSafeW * 0.72f;
                float maxCarH = Math.max(36f * u, stageBottom - stageTop);
                float scale = Math.min(maxCarW / carThumb.getWidth(), maxCarH / carThumb.getHeight());
                float cw = carThumb.getWidth() * scale;
                float ch = carThumb.getHeight() * scale;
                carDstRect.set(safeRight - cw, stageBottom - ch, safeRight, stageBottom);
                bmpPaint.setAlpha(255);
                canvas.drawBitmap(carThumb, null, carDstRect, bmpPaint);
            }

            // 4. Header telemetry + inline status & refresh chip
            float heroBaseY;
            float subBaseY;
            if (!title.isEmpty()) {
                drawLeftFittedText(canvas, title, safeLeft, safeTop + 11.5f * u,
                        headerSafeW, 11.2f * u, 9.2f * u, true, 0xCCFFFFFF);
                heroBaseY = safeTop + 31.5f * u;
                subBaseY = safeTop + 47.0f * u;
            } else {
                heroBaseY = safeTop + 18.0f * u;
                subBaseY = safeTop + 34.0f * u;
            }
            drawLeftFittedText(canvas, heroLine, safeLeft, heroBaseY,
                    headerSafeW, 16.5f * u, 11.0f * u, true, 0xFFFFFFFF);

            float refR = 9.5f * u;
            float subAvailW = Math.max(60f * u, fullSafeW - refR * 2f - 8f * u);
            float subW = drawLeftFittedText(canvas, subtitleLine, safeLeft, subBaseY,
                    subAvailW, 10.4f * u, 8.6f * u, pendingConfirm != null, subtitleColor);

            float refCx = Math.min(safeRight - refR, safeLeft + subW + 5.5f * u + refR);
            float refCy = subBaseY - 3.6f * u;
            refreshHitRect.set(refCx - refR - 5f * u, refCy - refR - 5f * u,
                    refCx + refR + 5f * u, refCy + refR + 5f * u);
            if (showButtonBackground) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x26FFFFFF);
                canvas.drawCircle(refCx, refCy, refR, paint);
            }
            if (refreshDrawable != null) {
                int half = Math.max(6, Math.round(5.8f * u));
                int icx = Math.round(refCx);
                int icy = Math.round(refCy);
                refreshDrawable.setBounds(icx - half, icy - half, icx + half, icy + half);
                refreshDrawable.draw(canvas);
            }

            // 5. Bottom 4 quick-action capsules
            for (RectF r : slotHitRects) r.setEmpty();
            int count = XiaomiRearScreenModel.MAX_QUICK_SLOTS;
            float gap = 6f * u;
            float slotW = (fullSafeW - gap * (count - 1)) / count;
            float pillRadius = 14.5f * u;

            for (int i = 0; i < count; i++) {
                PhoneCockpitCard.TileModel tile = i < slots.size() ? slots.get(i) : null;
                if (tile == null) continue;
                float l = safeLeft + i * (slotW + gap);
                slotHitRects[i].set(l, btnTop, l + slotW, safeBottom);
                boolean waitingSecond = pendingConfirm != null && tile.slotAction() == pendingConfirm;
                XiaomiRearScreenModel.SlotVisualState st =
                        XiaomiRearScreenModel.resolveSlotVisualState(tile, modelArmed, waitingSecond);

                if (showButtonBackground) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    if (st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT) {
                        paint.setShader(new LinearGradient(0, btnTop, 0, safeBottom,
                                0xEEB45309, 0xD992400E, Shader.TileMode.CLAMP));
                    } else if (st == XiaomiRearScreenModel.SlotVisualState.ACTIVE) {
                        paint.setShader(new LinearGradient(0, btnTop, 0, safeBottom,
                                0xEC2B86FF, 0xD9105BE0, Shader.TileMode.CLAMP));
                    } else if (st == XiaomiRearScreenModel.SlotVisualState.DISABLED) {
                        paint.setColor(0x14FFFFFF);
                    } else {
                        paint.setColor(0x26FFFFFF);
                    }
                    canvas.drawRoundRect(slotHitRects[i], pillRadius, pillRadius, paint);
                    paint.setShader(null);
                }

                if (st == XiaomiRearScreenModel.SlotVisualState.ACTIVE
                        || st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(st == XiaomiRearScreenModel.SlotVisualState.CONFIRM_WAIT
                            ? 0xFFFFD166 : 0xFF6EE7B7);
                    canvas.drawCircle(
                            slotHitRects[i].right - 6.2f * u,
                            slotHitRects[i].top + 5.8f * u,
                            2.2f * u,
                            paint);
                }

                Bitmap bmp = i < slotIcons.size() ? slotIcons.get(i) : null;
                if (bmp != null && !bmp.isRecycled()) {
                    float side = Math.min(24f * u, btnH * 0.64f);
                    float ix = slotHitRects[i].centerX() - side * 0.5f;
                    float iy = slotHitRects[i].centerY() - side * 0.5f;
                    iconDstRect.set(ix, iy, ix + side, iy + side);
                    bmpPaint.setAlpha(255);
                    canvas.drawBitmap(bmp, null, iconDstRect, bmpPaint);
                }
            }
        }

        private void drawCollapsedCapsule(Canvas canvas, float w, float h) {
            RectF pill = new RectF(1f, 1f, w - 1f, h - 1f);
            paint.setShader(new LinearGradient(0, 0, w, h,
                    0xEB132238, 0xEB0B1524, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(pill, h * 0.5f, h * 0.5f, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.5f, h * 0.03f));
            paint.setColor(0x555EEAD4);
            canvas.drawRoundRect(pill, h * 0.5f, h * 0.5f, paint);

            drawCenteredText(canvas, "车控 ▸", w * 0.5f, h * 0.5f,
                    w * 0.82f, h * 0.36f, h * 0.26f, 0xFFF0FDFA);
        }

        private float drawLeftFittedText(
                Canvas canvas,
                String text,
                float x,
                float baselineY,
                float maxWidth,
                float maxPx,
                float minPx,
                boolean bold,
                int color) {
            if (text == null || text.isEmpty() || maxWidth <= 0f) return 0f;
            textPaint.setTypeface(bold ? BOLD_TYPEFACE : Typeface.DEFAULT);
            textPaint.setColor(color);
            float size = maxPx;
            textPaint.setTextSize(size);
            while (size > minPx && textPaint.measureText(text) > maxWidth) {
                size -= 0.75f;
                textPaint.setTextSize(Math.max(minPx, size));
            }
            CharSequence clipped = TextUtils.ellipsize(text, textPaint, maxWidth, TextUtils.TruncateAt.END);
            String drawn = clipped.toString();
            canvas.drawText(drawn, x, baselineY, textPaint);
            return textPaint.measureText(drawn);
        }

        private void drawCenteredText(
                Canvas canvas,
                String text,
                float cx,
                float cy,
                float maxWidth,
                float maxPx,
                float minPx,
                int color) {
            if (text == null || text.isEmpty()) return;
            textPaint.setTypeface(BOLD_TYPEFACE);
            textPaint.setColor(color);
            float size = maxPx;
            textPaint.setTextSize(size);
            while (size > minPx && textPaint.measureText(text) > maxWidth) {
                size -= 0.5f;
                textPaint.setTextSize(Math.max(minPx, size));
            }
            float tw = textPaint.measureText(text);
            float baseY = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(text, cx - tw * 0.5f, baseY, textPaint);
        }
    }
}
