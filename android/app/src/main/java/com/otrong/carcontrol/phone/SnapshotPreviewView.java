package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Visual preview components for unlisted-brand widget selection and desensitized
 * {@code .pccsnap.json} structure verification:
 * <ul>
 *   <li>Pre-bind candidate preview card ({@code previewImage} -> API 31+ {@code previewLayout}
 *       -> static {@code initialLayout} -> grid schematic fallback).</li>
 *   <li>4-item component readiness checklist card (size, login/telemetry, control buttons, frames).</li>
 *   <li>Canvas wireframe renderer reconstructing sanitized widget bounds, 48x48 button icons,
 *       progress bars, and unavailable gates without raw JSON fatigue.</li>
 * </ul>
 */
final class SnapshotPreviewView extends View {
    private static final int COLOR_PASS_DAY = 0xFF138A52;
    private static final int COLOR_PASS_NIGHT = 0xFF42D392;
    private static final int COLOR_WARN_DAY = 0xFFC96A08;
    private static final int COLOR_WARN_NIGHT = 0xFFFFB048;
    private static final int COLOR_DANGER_DAY = 0xFFD13B3B;
    private static final int COLOR_DANGER_NIGHT = 0xFFFF6E6E;

    private final ThemeStyles.Palette palette;
    private final boolean dayMode;
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private final RectF tmpRect = new RectF();
    private final Rect srcIconRect = new Rect();
    private final RectF dstIconRect = new RectF();

    private UnlistedWidgetAdvisor.WireframeFrame frame;

    SnapshotPreviewView(Context context, ThemeStyles.Palette palette) {
        super(context);
        this.palette = palette;
        this.dayMode = MiuixUiPrimitives.isDayPalette(palette);
        float density = context.getResources().getDisplayMetrics().density;
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.2f, density));
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(Math.max(1.1f, density));
        dashPaint.setPathEffect(new DashPathEffect(new float[]{density * 5f, density * 4f}, 0f));
    }

    void setFrame(UnlistedWidgetAdvisor.WireframeFrame nextFrame) {
        this.frame = nextFrame;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width <= 0) {
            width = dp(getContext(), 300);
        }
        float ratio = 0.52f;
        if (frame != null && frame.rootWidthPx() > 0 && frame.rootHeightPx() > 0) {
            ratio = (float) frame.rootHeightPx() / (float) frame.rootWidthPx();
            ratio = Math.max(0.42f, Math.min(1.05f, ratio));
        }
        int height = Math.max(dp(getContext(), 148), Math.round(width * ratio));
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        float pad = density * 4f;
        float radius = density * 16f;

        // Outer widget canvas card
        tmpRect.set(pad, pad, w - pad, h - pad);
        cardPaint.setStyle(Paint.Style.FILL);
        cardPaint.setColor(dayMode ? 0xFFF7F9FE : 0xFF131B2E);
        canvas.drawRoundRect(tmpRect, radius, radius, cardPaint);

        borderPaint.setColor(dayMode ? 0xFFD2DCEB : 0xFF2D3C59);
        borderPaint.setStrokeWidth(Math.max(1.2f, density));
        canvas.drawRoundRect(tmpRect, radius, radius, borderPaint);

        float innerLeft = tmpRect.left + density * 6f;
        float innerTop = tmpRect.top + density * 6f;
        float innerW = Math.max(1f, tmpRect.width() - density * 12f);
        float innerH = Math.max(1f, tmpRect.height() - density * 12f);

        if (frame == null || frame.nodes().isEmpty()) {
            textPaint.setColor(palette.muted());
            textPaint.setTextSize(sp(12.5f));
            textPaint.setTypeface(Typeface.DEFAULT);
            String emptyMsg = frame != null && frame.hasUnavailableGate()
                    ? "当前仅捕获未登录/未绑车遮罩层"
                    : "当前停在初始骨架帧（尚未渲染可见子节点）";
            float tw = textPaint.measureText(emptyMsg);
            canvas.drawText(emptyMsg, Math.max(innerLeft, (w - tw) * 0.5f), h * 0.52f, textPaint);
            return;
        }

        for (UnlistedWidgetAdvisor.WireframeNode node : frame.nodes()) {
            float nx = innerLeft + (node.xPermille() / 1000f) * innerW;
            float ny = innerTop + (node.yPermille() / 1000f) * innerH;
            float nw = Math.max(density * 18f, (node.wPermille() / 1000f) * innerW);
            float nh = Math.max(density * 16f, (node.hPermille() / 1000f) * innerH);
            nx = Math.min(nx, innerLeft + innerW - density * 18f);
            ny = Math.min(ny, innerTop + innerH - density * 16f);
            nw = Math.min(nw, innerLeft + innerW - nx);
            nh = Math.min(nh, innerTop + innerH - ny);
            tmpRect.set(nx, ny, nx + nw, ny + nh);
            float nr = Math.min(density * 10f, Math.min(nw, nh) * 0.28f);

            if (node.unavailableGate()) {
                fillPaint.setColor(dayMode ? 0x22D97706 : 0x2EF59E0B);
                canvas.drawRoundRect(tmpRect, nr, nr, fillPaint);
                borderPaint.setColor(warnColor(dayMode));
                borderPaint.setStrokeWidth(Math.max(1.4f, density * 1.1f));
                canvas.drawRoundRect(tmpRect, nr, nr, borderPaint);
            } else if (node.heroImagePlaceholder()) {
                fillPaint.setColor(dayMode ? 0x12256FF0 : 0x18599CFF);
                canvas.drawRoundRect(tmpRect, nr, nr, fillPaint);
                dashPaint.setColor(dayMode ? 0x665B6577 : 0x668F98A8);
                canvas.drawRoundRect(tmpRect, nr, nr, dashPaint);
                drawCenteredLabel(canvas, tmpRect, "车型图已本地脱敏", palette.muted(), sp(10.5f), false);
                continue;
            } else if (node.clickable()) {
                fillPaint.setColor((palette.accent() & 0x00FFFFFF) | (dayMode ? 0x1E000000 : 0x2E000000));
                canvas.drawRoundRect(tmpRect, nr, nr, fillPaint);
                borderPaint.setColor((palette.accent() & 0x00FFFFFF) | (dayMode ? 0x99000000 : 0xB8000000));
                borderPaint.setStrokeWidth(Math.max(1.2f, density));
                canvas.drawRoundRect(tmpRect, nr, nr, borderPaint);
            } else if (node.progressPercent() != null) {
                float barH = Math.min(nh, density * 8f);
                float barTop = tmpRect.centerY() - barH * 0.5f;
                RectF track = new RectF(tmpRect.left, barTop, tmpRect.right, barTop + barH);
                fillPaint.setColor(dayMode ? 0xFFE1E8F5 : 0xFF25324C);
                canvas.drawRoundRect(track, barH * 0.5f, barH * 0.5f, fillPaint);
                float progW = track.width() * (node.progressPercent() / 100f);
                if (progW > 1f) {
                    RectF active = new RectF(track.left, barTop, track.left + progW, barTop + barH);
                    fillPaint.setColor(passColor(dayMode));
                    canvas.drawRoundRect(active, barH * 0.5f, barH * 0.5f, fillPaint);
                }
                continue;
            }

            Bitmap iconBmp = decodeCachedIcon(node.iconBase64Png());
            boolean hasText = !node.labelText().isEmpty();
            if (iconBmp != null && hasText) {
                float iconSide = Math.min(Math.min(nw * 0.55f, nh * 0.52f), density * 24f);
                float cx = tmpRect.centerX();
                float topY = tmpRect.top + Math.max(density * 2f, (nh - iconSide - density * 14f) * 0.5f);
                srcIconRect.set(0, 0, iconBmp.getWidth(), iconBmp.getHeight());
                dstIconRect.set(cx - iconSide * 0.5f, topY, cx + iconSide * 0.5f, topY + iconSide);
                canvas.drawBitmap(iconBmp, srcIconRect, dstIconRect, null);
                RectF textArea = new RectF(tmpRect.left + density * 2f, dstIconRect.bottom,
                        tmpRect.right - density * 2f, tmpRect.bottom);
                drawCenteredLabel(canvas, textArea, node.labelText(),
                        node.unavailableGate() ? warnColor(dayMode) : palette.ink(),
                        sp(10f), node.clickable());
            } else if (iconBmp != null) {
                float iconSide = Math.min(Math.min(nw, nh) * 0.72f, density * 26f);
                srcIconRect.set(0, 0, iconBmp.getWidth(), iconBmp.getHeight());
                dstIconRect.set(tmpRect.centerX() - iconSide * 0.5f,
                        tmpRect.centerY() - iconSide * 0.5f,
                        tmpRect.centerX() + iconSide * 0.5f,
                        tmpRect.centerY() + iconSide * 0.5f);
                canvas.drawBitmap(iconBmp, srcIconRect, dstIconRect, null);
            } else if (hasText) {
                int color = node.unavailableGate() ? warnColor(dayMode)
                        : (node.clickable() ? palette.accent()
                        : (node.refreshTarget() ? palette.muted() : palette.ink()));
                drawCenteredLabel(canvas, tmpRect, node.labelText(), color, sp(10.5f), node.clickable());
            } else if (node.clickable() && !node.id().isEmpty()) {
                drawCenteredLabel(canvas, tmpRect, shortIdLabel(node.id()),
                        palette.accent(), sp(9.5f), true);
            }
        }
    }

    private void drawCenteredLabel(Canvas canvas, RectF box, String raw, int color,
                                   float textSizePx, boolean bold) {
        if (raw == null || raw.isEmpty() || box.width() <= 6f || box.height() <= 8f) return;
        textPaint.setColor(color);
        textPaint.setTextSize(textSizePx);
        textPaint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        CharSequence clipped = TextUtils.ellipsize(
                raw.replace('\n', ' '), textPaint, Math.max(8f, box.width() - 6f),
                TextUtils.TruncateAt.END);
        String str = clipped.toString();
        float tw = textPaint.measureText(str);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = box.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(str, box.centerX() - tw * 0.5f, baseline, textPaint);
    }

    private static String shortIdLabel(String id) {
        if (id == null || id.isEmpty()) return "按钮";
        String clean = id.replace("glance_view_id_", "按钮#")
                .replace("ll_function", "功能键")
                .replace("btn_", "");
        return clean.length() > 10 ? clean.substring(0, 10) : clean;
    }

    private Bitmap decodeCachedIcon(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        if (iconCache.containsKey(b64)) {
            return iconCache.get(b64);
        }
        Bitmap decoded = null;
        try {
            byte[] raw = Base64.decode(b64, Base64.DEFAULT);
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (IllegalArgumentException ignored) {
            // Invalid base64 icon entry.
        }
        iconCache.put(b64, decoded);
        return decoded;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics());
    }

    static int passColor(boolean day) {
        return day ? COLOR_PASS_DAY : COLOR_PASS_NIGHT;
    }

    static int warnColor(boolean day) {
        return day ? COLOR_WARN_DAY : COLOR_WARN_NIGHT;
    }

    static int dangerColor(boolean day) {
        return day ? COLOR_DANGER_DAY : COLOR_DANGER_NIGHT;
    }

    static int tierBadgeColor(UnlistedWidgetAdvisor.Tier tier, ThemeStyles.Palette palette, boolean day) {
        return switch (tier) {
            case RECOMMENDED -> passColor(day);
            case CANDIDATE -> palette.accent();
            case SUBOPTIMAL_MINI, NON_CONTROL -> warnColor(day);
            case KNOWN_BRAND -> palette.accent();
            case SYSTEM_OR_DAILY -> palette.muted();
        };
    }

    /**
     * Builds a safe, non-interactive pre-bind visual preview container for an installed
     * {@link AppWidgetProviderInfo} (official preview bitmap -> API 31+ previewLayout -> static
     * initialLayout -> schematic grid card).
     */
    static View buildPreBindCandidatePreview(Context ctx,
                                             ThemeDialogs dialogs,
                                             AppWidgetProviderInfo info,
                                             String appLabel,
                                             String widgetLabel,
                                             String initialLayoutName,
                                             UnlistedWidgetAdvisor.GridSpec grid,
                                             int containerHeightDp) {
        ThemeStyles.Palette palette = dialogs.palette();
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        float density = ctx.getResources().getDisplayMetrics().density;

        FrameLayout box = new FrameLayout(ctx) {
            @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
                return true; // Read-only static preview: never let inflated foreign views consume taps.
            }
        };
        int fill = day ? 0xFFF4F7FD : 0xFF131B2D;
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.7f);
        box.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                fill, stroke, dp(ctx, 16), strokePx));
        box.setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10));
        box.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, containerHeightDp)));

        // 1. Official previewImage drawable
        Drawable previewDrawable = null;
        if (info != null) {
            try {
                previewDrawable = info.loadPreviewImage(ctx, 0);
            } catch (Throwable ignored) {
                previewDrawable = null;
            }
        }
        if (previewDrawable != null) {
            ImageView iv = new ImageView(ctx);
            iv.setImageDrawable(previewDrawable);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            addCornerSourceTag(ctx, box, "官方预览图", palette, day);
            return box;
        }

        // 2. Android 12+ previewLayout or safe static initialLayout inflation
        String pkg = info != null && info.provider != null ? info.provider.getPackageName() : "";
        int previewLayoutId = (Build.VERSION.SDK_INT >= 31 && info != null) ? info.previewLayout : 0;
        int fallbackLayoutId = (info != null) ? info.initialLayout : 0;
        boolean stubInitial = initialLayoutName != null
                && initialLayoutName.toLowerCase(Locale.ROOT).contains("glance_app_widget_stub");

        int layoutToTry = previewLayoutId != 0 ? previewLayoutId : (!stubInitial ? fallbackLayoutId : 0);
        if (layoutToTry != 0 && !pkg.isEmpty()) {
            View inflated = tryInflateForeignPreviewLayout(ctx, pkg, layoutToTry);
            if (inflated != null) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                lp.gravity = Gravity.CENTER;
                box.addView(inflated, lp);
                addCornerSourceTag(ctx, box,
                        previewLayoutId != 0 ? "官方静态预览布局" : "初始布局骨架预览",
                        palette, day);
                return box;
            }
        }

        // 3. Clean Grid Schematic Fallback (e.g. Jetpack Glance / dynamic RemoteViews without previewImage)
        LinearLayout schematic = new LinearLayout(ctx);
        schematic.setOrientation(LinearLayout.VERTICAL);
        schematic.setGravity(Gravity.CENTER);

        Drawable appIcon = loadAppIconSafe(ctx, pkg, info);
        if (appIcon != null) {
            ImageView iconView = new ImageView(ctx);
            iconView.setImageDrawable(appIcon);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
            iconLp.bottomMargin = dp(ctx, 6);
            schematic.addView(iconView, iconLp);
        }

        // Visual grid cell matrix (cols x rows)
        LinearLayout matrix = new LinearLayout(ctx);
        matrix.setOrientation(LinearLayout.VERTICAL);
        matrix.setGravity(Gravity.CENTER);
        int cols = Math.max(1, Math.min(5, grid.cols()));
        int rows = Math.max(1, Math.min(4, grid.rows()));
        int cellColor = (palette.accent() & 0x00FFFFFF) | (day ? 0x28000000 : 0x3D000000);
        int cellStroke = (palette.accent() & 0x00FFFFFF) | (day ? 0x80000000 : 0x99000000);
        for (int r = 0; r < rows; r++) {
            LinearLayout rowView = new LinearLayout(ctx);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                View cell = new View(ctx);
                cell.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                        cellColor, cellStroke, dp(ctx, 4), Math.max(1f, density * 0.7f)));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 14));
                if (c > 0) clp.setMarginStart(dp(ctx, 3));
                rowView.addView(cell, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = dp(ctx, 3);
            matrix.addView(rowView, rlp);
        }
        schematic.addView(matrix);

        TextView hint = new TextView(ctx);
        hint.setText((appLabel == null || appLabel.isEmpty() ? "" : appLabel + " · ")
                + grid.dimensionSummary()
                + "\n该组件采用动态渲染（未打包静态预览图），绑定进入只读沙盒即可实时查看真实界面");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setTextColor(palette.muted());
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(ctx, 2), 1f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(ctx, 8);
        schematic.addView(hint, hlp);

        box.addView(schematic, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return box;
    }

    private static void addCornerSourceTag(Context ctx, FrameLayout parent, String text,
                                           ThemeStyles.Palette palette, boolean day) {
        TextView tag = new TextView(ctx);
        tag.setText(text);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tag.setTextColor(day ? 0xFF334155 : 0xFFE2E8F0);
        tag.setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2));
        tag.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                day ? 0xD8E2E8F0 : 0xCC1E293B, 0, dp(ctx, 8), 0f));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        parent.addView(tag, lp);
    }

    private static View tryInflateForeignPreviewLayout(Context hostCtx, String pkg, int layoutResId) {
        try {
            Context pkgCtx = hostCtx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
            View view = LayoutInflater.from(pkgCtx).inflate(layoutResId, null, false);
            if (view != null) {
                disableClicksRecursively(view);
            }
            return view;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void disableClicksRecursively(View v) {
        if (v == null) return;
        v.setClickable(false);
        v.setLongClickable(false);
        v.setFocusable(false);
        if (v instanceof ViewGroup vg) {
            for (int i = 0; i < vg.getChildCount(); i++) {
                disableClicksRecursively(vg.getChildAt(i));
            }
        }
    }

    static Drawable loadAppIconSafe(Context ctx, String packageName, AppWidgetProviderInfo info) {
        PackageManager pm = ctx.getPackageManager();
        if (packageName != null && !packageName.isEmpty()) {
            try {
                return pm.getApplicationIcon(packageName);
            } catch (Throwable ignored) {
                // Fall through to provider icon.
            }
        }
        if (info != null) {
            try {
                return info.loadIcon(ctx, 0);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * Builds the 4-item Component Readiness Checklist card used in both Step 2 Workstation and
     * {@link FeedbackDialog}.
     */
    static LinearLayout buildReadinessChecklistCard(Context ctx,
                                                    ThemeDialogs dialogs,
                                                    UnlistedWidgetAdvisor.SnapshotAudit audit) {
        ThemeStyles.Palette palette = dialogs.palette();
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        float density = ctx.getResources().getDisplayMetrics().density;

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));

        int statusColor = switch (audit.level()) {
            case READY -> passColor(day);
            case CAUTION -> warnColor(day);
            case NEEDS_ATTENTION -> dangerColor(day);
        };
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = audit.level() == UnlistedWidgetAdvisor.AuditLevel.READY
                ? MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false)
                : ((statusColor & 0x00FFFFFF) | (day ? 0x7A000000 : 0x90000000));
        float strokePx = stroke == 0 ? 0f : Math.max(1.1f, density * 0.85f);
        card.setBackground(new MiuixUiPrimitives.SquircleDrawable(fill, stroke, dp(ctx, 14), strokePx));

        String prefix = switch (audit.level()) {
            case READY -> "✓ ";
            case CAUTION -> "提示 · ";
            case NEEDS_ATTENTION -> "需留意 · ";
        };
        TextView headline = new TextView(ctx);
        headline.setText(prefix + audit.headline());
        headline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        headline.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        headline.setTextColor(statusColor);
        card.addView(headline);

        if (!audit.actionSuggestion().isEmpty()) {
            TextView sub = new TextView(ctx);
            sub.setText(audit.actionSuggestion());
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
            sub.setTextColor(palette.ink());
            sub.setLineSpacing(dp(ctx, 2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 3);
            card.addView(sub, slp);
        }

        for (UnlistedWidgetAdvisor.CheckItem item : audit.checks()) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(ctx, 6);

            TextView itemTitle = new TextView(ctx);
            String mark = switch (item.status()) {
                case PASS -> "✓ ";
                case WARN -> "! ";
                case INFO -> "• ";
            };
            int markColor = switch (item.status()) {
                case PASS -> passColor(day);
                case WARN -> warnColor(day);
                case INFO -> palette.accent();
            };
            itemTitle.setText(mark + item.title());
            itemTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            itemTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            itemTitle.setTextColor(markColor);
            row.addView(itemTitle);

            TextView itemDetail = new TextView(ctx);
            itemDetail.setText(item.detail());
            itemDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
            itemDetail.setTextColor(palette.muted());
            itemDetail.setLineSpacing(dp(ctx, 1), 1f);
            row.addView(itemDetail);

            card.addView(row, rlp);
        }
        return card;
    }

    /**
     * Shows a dual-tab visual wireframe + raw JSON snapshot preview dialog so non-technical car
     * owners can immediately verify whether they picked the right widget.
     */
    static void showVisualAndJsonPreviewDialog(Activity activity,
                                               ThemeDialogs dialogs,
                                               String snapshotJson,
                                               UnlistedWidgetAdvisor.SnapshotAudit precomputedAudit) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        float density = activity.getResources().getDisplayMetrics().density;

        List<UnlistedWidgetAdvisor.WireframeFrame> frames =
                UnlistedWidgetAdvisor.compileWireframeFrames(snapshotJson);
        UnlistedWidgetAdvisor.SnapshotAudit audit = precomputedAudit != null
                ? precomputedAudit
                : UnlistedWidgetAdvisor.auditSnapshot(snapshotJson, density, null, null);

        String prettyJson = snapshotJson == null ? "" : snapshotJson;
        if (!prettyJson.isEmpty()) {
            try {
                prettyJson = new JSONObject(prettyJson).toString(2);
            } catch (JSONException ignored) {
                // Keep raw fallback.
            }
        }
        final String finalPrettyJson = prettyJson.isEmpty() ? "暂无组件快照" : prettyJson;

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(ctx, 20), dp(ctx, 6), dp(ctx, 20), dp(ctx, 12));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top tab bar: Visual Layout vs Desensitized JSON
        LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView visualTab = makeCapsuleTab(ctx, "可视化布局预览", true, dialogs);
        TextView jsonTab = makeCapsuleTab(ctx, "脱敏 JSON 原文", false, dialogs);
        LinearLayout.LayoutParams tab1Lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams tab2Lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tab2Lp.setMarginStart(dp(ctx, 8));
        modeRow.addView(visualTab, tab1Lp);
        modeRow.addView(jsonTab, tab2Lp);
        root.addView(modeRow);

        // Visual panel
        LinearLayout visualPanel = new LinearLayout(ctx);
        visualPanel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams vpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vpLp.topMargin = dp(ctx, 10);
        root.addView(visualPanel, vpLp);

        SnapshotPreviewView canvasView = new SnapshotPreviewView(ctx, palette);
        if (!frames.isEmpty()) {
            final int[] activeFrameIdx = new int[]{frames.size() - 1};
            if (frames.size() > 1) {
                LinearLayout frameRow = new LinearLayout(ctx);
                frameRow.setOrientation(LinearLayout.HORIZONTAL);
                TextView[] framePills = new TextView[frames.size()];
                for (int i = 0; i < frames.size(); i++) {
                    final int idx = i;
                    String fl = "帧 " + (char) ('A' + i) + " (" + frames.get(i).childClickableCount() + "键)";
                    TextView pill = makeCapsuleTab(ctx, fl, i == activeFrameIdx[0], dialogs);
                    framePills[i] = pill;
                    pill.setOnClickListener(v -> {
                        activeFrameIdx[0] = idx;
                        for (int k = 0; k < framePills.length; k++) {
                            styleCapsuleTab(ctx, framePills[k], k == idx, dialogs);
                        }
                        canvasView.setFrame(frames.get(idx));
                    });
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if (i > 0) plp.setMarginStart(dp(ctx, 6));
                    frameRow.addView(pill, plp);
                }
                LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                frLp.bottomMargin = dp(ctx, 8);
                visualPanel.addView(frameRow, frLp);
            }
            canvasView.setFrame(frames.get(activeFrameIdx[0]));
        }
        visualPanel.addView(canvasView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView legend = new TextView(ctx);
        legend.setText("图例：蓝框 = 可点击控车/刷新控件 · 绿条 = 电量进度 · 橙框 = 未登录遮罩 · 虚线框 = 已本地剔除的车型图");
        legend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        legend.setTextColor(palette.muted());
        legend.setLineSpacing(dp(ctx, 2), 1f);
        LinearLayout.LayoutParams legLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        legLp.topMargin = dp(ctx, 6);
        visualPanel.addView(legend, legLp);

        LinearLayout checklistCard = buildReadinessChecklistCard(ctx, dialogs, audit);
        LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chkLp.topMargin = dp(ctx, 10);
        visualPanel.addView(checklistCard, chkLp);

        // JSON panel
        TextView jsonView = new TextView(ctx);
        jsonView.setText(finalPrettyJson);
        jsonView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        jsonView.setTextColor(palette.ink());
        jsonView.setTypeface(Typeface.MONOSPACE);
        jsonView.setTextIsSelectable(true);
        int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float strokePx = stroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        jsonView.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                fill, stroke, dp(ctx, 14), strokePx));
        jsonView.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        jsonView.setVisibility(View.GONE);
        LinearLayout.LayoutParams jLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        jLp.topMargin = dp(ctx, 10);
        root.addView(jsonView, jLp);

        visualTab.setOnClickListener(v -> {
            styleCapsuleTab(ctx, visualTab, true, dialogs);
            styleCapsuleTab(ctx, jsonTab, false, dialogs);
            visualPanel.setVisibility(View.VISIBLE);
            jsonView.setVisibility(View.GONE);
        });
        jsonTab.setOnClickListener(v -> {
            styleCapsuleTab(ctx, visualTab, false, dialogs);
            styleCapsuleTab(ctx, jsonTab, true, dialogs);
            visualPanel.setVisibility(View.GONE);
            jsonView.setVisibility(View.VISIBLE);
        });

        AlertDialog dialog = dialogs.builder()
                .setTitle("组件快照预览与选型体检")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);
    }

    static TextView makeCapsuleTab(Context ctx, String label, boolean selected, ThemeDialogs dialogs) {
        TextView tab = new TextView(ctx);
        tab.setText(label);
        tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tab.setGravity(Gravity.CENTER);
        tab.setMinHeight(dp(ctx, 34));
        tab.setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        styleCapsuleTab(ctx, tab, selected, dialogs);
        return tab;
    }

    static void styleCapsuleTab(Context ctx, TextView tab, boolean selected, ThemeDialogs dialogs) {
        ThemeStyles.Palette palette = dialogs.palette();
        if (selected) {
            tab.setTextColor(Color.WHITE);
            tab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            tab.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                    palette.accent(), 0, dp(ctx, 12), 0f));
        } else {
            int fill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
            int stroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
            float strokePx = stroke == 0 ? 0f
                    : Math.max(1f, ctx.getResources().getDisplayMetrics().density * 0.65f);
            tab.setTextColor(palette.ink());
            tab.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            tab.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                    fill, stroke, dp(ctx, 12), strokePx));
        }
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
