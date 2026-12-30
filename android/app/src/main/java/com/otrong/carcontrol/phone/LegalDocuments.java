package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline-bundled legal notices, developer metadata, and MIUIX day/night-adaptive dialog viewers
 * for the User Agreement, Privacy Policy, and Third-Party SDK Declarations.
 */
final class LegalDocuments {
    static final String VERSION = "v1.0";
    static final String EFFECTIVE_DATE = "2026-12-23";
    static final String DEVELOPER = "其乐无穷啊";
    static final String CONTACT_EMAIL = "zjs215@qq.com";

    static final String TERMS_URL = "https://otrong.com/terms";
    static final String PRIVACY_URL = "https://otrong.com/privacy";
    static final String SDK_URL = "https://otrong.com/sdk";

    static final String HUB_ROW_TITLE = "协议与隐私声明";
    static final String HUB_ROW_SUBTITLE = "用户协议、隐私协议与第三方 SDK 清单";

    private static final int DAY_READABLE_MUTED = 0xFF525C6E;
    private static final int DAY_READABLE_ACCENT = 0xFF1B5ED6;

    enum Document {
        TERMS("用户协议", "用户协议", "非官方开源工具声明与控车安全提示", "legal/terms.md", TERMS_URL),
        PRIVACY("隐私协议", "隐私协议", "默认本地存储、权限用途与脱敏规则", "legal/privacy.md", PRIVACY_URL),
        SDK("第三方 SDK 清单", "第三方 SDK", "小米 Wearable SDK、安装组件与反馈服务说明", "legal/sdk.md", SDK_URL);

        final String title;
        final String tabLabel;
        final String subtitle;
        final String assetPath;
        final String webUrl;

        Document(String title, String tabLabel, String subtitle, String assetPath, String webUrl) {
            this.title = title;
            this.tabLabel = tabLabel;
            this.subtitle = subtitle;
            this.assetPath = assetPath;
            this.webUrl = webUrl;
        }
    }

    enum LineKind {
        H1,
        H2,
        META,
        NUMBERED_ITEM,
        BULLET,
        BODY,
        BLANK
    }

    record FormattedLine(LineKind kind, String text) {}

    private LegalDocuments() {}

    static String metadataLine() {
        return "开发者：" + DEVELOPER + " · " + VERSION + " · 生效日期 " + EFFECTIVE_DATE;
    }

    static Document initialDocumentOrDefault(Document doc) {
        return doc == null ? Document.TERMS : doc;
    }

    static ThemeStyles.Palette resolvePalette(ThemeDialogs dialogs) {
        return resolvePalette(dialogs == null ? null : dialogs.palette());
    }

    static ThemeStyles.Palette resolvePalette(ThemeStyles.Palette dialogPalette) {
        if (dialogPalette == null) {
            return MiuixUiPrimitives.PALETTE_DARK;
        }
        if (isLightColor(dialogPalette.surface())) {
            int ink = isLightColor(dialogPalette.ink()) ? MiuixUiPrimitives.LIGHT_INK : dialogPalette.ink();
            int muted = dialogPalette == ThemeStyles.DAY ? dialogPalette.muted() : DAY_READABLE_MUTED;
            int accent = dialogPalette == ThemeStyles.DAY ? dialogPalette.accent() : DAY_READABLE_ACCENT;
            return new ThemeStyles.Palette(
                    dialogPalette.background(),
                    dialogPalette.surface(),
                    dialogPalette.control(),
                    dialogPalette.primary(),
                    ink,
                    muted,
                    accent,
                    dialogPalette.border());
        }
        return dialogPalette;
    }

    private static boolean isLightColor(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) >= 150_000;
    }

    static String readAssetText(Activity activity, Document doc) {
        if (activity == null || doc == null) return "";
        try (InputStream in = activity.getAssets().open(doc.assetPath);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "# " + doc.title + "\n\n" + metadataLine()
                    + "\n联系邮箱：" + CONTACT_EMAIL
                    + "\n\n无法读取本地摘要，请点击下方按钮在浏览器查看最新全文：\n" + doc.webUrl;
        }
    }

    static List<FormattedLine> parseMarkdownLines(String markdown) {
        List<FormattedLine> out = new ArrayList<>();
        if (markdown == null || markdown.isEmpty()) return out;
        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = normalized.split("\n", -1);
        boolean lastWasBlank = true;
        for (String raw : rawLines) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                if (!lastWasBlank) {
                    out.add(new FormattedLine(LineKind.BLANK, ""));
                    lastWasBlank = true;
                }
                continue;
            }
            lastWasBlank = false;
            if (trimmed.startsWith("# ")) {
                out.add(new FormattedLine(LineKind.H1, trimmed.substring(2).trim()));
            } else if (trimmed.startsWith("## ")) {
                out.add(new FormattedLine(LineKind.H2, trimmed.substring(3).trim()));
            } else if (trimmed.startsWith("- ")) {
                out.add(new FormattedLine(LineKind.BULLET, "• " + trimmed.substring(2).trim()));
            } else if (isMetadataHeaderLine(trimmed)) {
                out.add(new FormattedLine(LineKind.META, trimmed));
            } else if (isNumberedHeadingLine(trimmed)) {
                out.add(new FormattedLine(LineKind.NUMBERED_ITEM, trimmed));
            } else {
                out.add(new FormattedLine(LineKind.BODY, trimmed));
            }
        }
        while (!out.isEmpty() && out.get(out.size() - 1).kind() == LineKind.BLANK) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    static String plainFormattedPreview(String markdown) {
        List<FormattedLine> lines = parseMarkdownLines(markdown);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i).text());
        }
        return sb.toString();
    }

    private static boolean isMetadataHeaderLine(String trimmed) {
        return trimmed.startsWith("版本：")
                || trimmed.startsWith("生效日期：")
                || trimmed.startsWith("开发者：")
                || trimmed.startsWith("联系邮箱：")
                || trimmed.startsWith("线上全文：");
    }

    private static boolean isNumberedHeadingLine(String trimmed) {
        int dot = trimmed.indexOf(". ");
        if (dot <= 0 || dot > 3) return false;
        for (int i = 0; i < dot; i++) {
            if (!Character.isDigit(trimmed.charAt(i))) return false;
        }
        return dot + 2 < trimmed.length();
    }

    private static CharSequence buildStyledDocumentText(String markdown, ThemeStyles.Palette palette) {
        List<FormattedLine> lines = parseMarkdownLines(markdown);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            FormattedLine line = lines.get(i);
            if (i > 0) sb.append('\n');
            if (line.kind() == LineKind.BLANK) {
                continue;
            }
            int start = sb.length();
            sb.append(line.text());
            int end = sb.length();
            if (end <= start) continue;
            switch (line.kind()) {
                case H1 -> {
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new RelativeSizeSpan(1.14f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(palette.ink()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                case H2 -> {
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new RelativeSizeSpan(1.06f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(palette.ink()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                case NUMBERED_ITEM -> {
                    sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(palette.ink()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                case META -> {
                    sb.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(palette.muted()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                case BULLET, BODY -> sb.setSpan(
                        new ForegroundColorSpan(palette.ink()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                default -> {
                }
            }
        }
        return sb;
    }

    static void showHub(Activity activity, ThemeDialogs dialogs) {
        showHub(activity, dialogs, Document.TERMS);
    }

    static void show(Activity activity, ThemeDialogs dialogs, Document doc) {
        showHub(activity, dialogs, doc);
    }

    static void showHub(Activity activity, ThemeDialogs dialogs, Document initialDoc) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || dialogs == null) return;
        ThemeStyles.Palette palette = resolvePalette(dialogs);
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        float density = dm.density;
        int padH = Math.round(20 * density);
        int padTop = Math.round(4 * density);
        int padBottom = Math.round(6 * density);

        LinearLayout root = new LinearLayout(dialogs.context());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padH, padTop, padH, padBottom);

        Document[] docs = Document.values();
        final Document[] activeDoc = new Document[]{initialDocumentOrDefault(initialDoc)};
        List<TextView> tabChips = new ArrayList<>(docs.length);

        LinearLayout tabRow = new LinearLayout(dialogs.context());
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < docs.length; i++) {
            Document candidate = docs[i];
            TextView chip = new TextView(dialogs.context());
            chip.setText(candidate.tabLabel);
            chip.setContentDescription(candidate.title);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(Math.round(38 * density));
            int chipPadH = Math.round(8 * density);
            int chipPadV = Math.round(7 * density);
            chip.setPadding(chipPadH, chipPadV, chipPadH, chipPadV);
            HandheldMotion.attachSpringPress(chip);
            tabChips.add(chip);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                lp.setMarginStart(Math.round(6 * density));
            }
            tabRow.addView(chip, lp);
        }
        root.addView(tabRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView subtitleView = new TextView(dialogs.context());
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subtitleView.setTextColor(palette.muted());
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(8 * density);
        root.addView(subtitleView, subLp);

        int minScrollHeightPx = Math.round(180 * density);
        int maxScrollHeightPx = Math.max(minScrollHeightPx, Math.round(dm.heightPixels * 0.50f));
        ScrollView scroll = new ScrollView(dialogs.context()) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int cappedSpec;
                if (mode == MeasureSpec.AT_MOST) {
                    cappedSpec = MeasureSpec.makeMeasureSpec(Math.min(size, maxScrollHeightPx), MeasureSpec.AT_MOST);
                } else if (mode == MeasureSpec.UNSPECIFIED) {
                    cappedSpec = MeasureSpec.makeMeasureSpec(maxScrollHeightPx, MeasureSpec.AT_MOST);
                } else {
                    cappedSpec = heightMeasureSpec;
                }
                super.onMeasure(widthMeasureSpec, cappedSpec);
            }
        };
        int innerFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int innerStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float innerStrokePx = innerStroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        scroll.setBackground(new SquircleDrawable(
                innerFill, innerStroke, Math.round(16 * density), innerStrokePx));
        scroll.setClipToOutline(true);

        TextView body = new TextView(dialogs.context());
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        body.setLineSpacing(Math.round(4 * density), 1f);
        body.setTextColor(palette.ink());
        body.setLinkTextColor(palette.accent());
        body.setTextIsSelectable(true);
        int bodyPadH = Math.round(14 * density);
        int bodyPadV = Math.round(12 * density);
        body.setPadding(bodyPadH, bodyPadV, bodyPadH, bodyPadV);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = Math.round(8 * density);
        root.addView(scroll, scrollLp);

        int radiusPx = Math.round(13 * density);
        float strokePx = Math.max(1f, density);
        Runnable refreshActiveDocument = () -> {
            Document selectedDoc = activeDoc[0];
            for (int i = 0; i < docs.length; i++) {
                TextView chip = tabChips.get(i);
                boolean selected = docs[i] == selectedDoc;
                chip.setSelected(selected);
                if (selected) {
                    chip.setTextColor(Color.WHITE);
                    chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    chip.setBackground(new SquircleDrawable(
                            palette.accent(), 0, radiusPx, 0f));
                } else {
                    chip.setTextColor(palette.ink());
                    chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                    chip.setBackground(new SquircleDrawable(
                            innerFill, innerStroke, radiusPx, innerStrokePx));
                }
            }
            subtitleView.setText(selectedDoc.subtitle);
            CharSequence prev = body.getText();
            if (prev instanceof Spannable spannable) {
                Selection.removeSelection(spannable);
            }
            body.setText(buildStyledDocumentText(readAssetText(activity, selectedDoc), palette));
            scroll.scrollTo(0, 0);
        };

        for (int i = 0; i < docs.length; i++) {
            final Document target = docs[i];
            tabChips.get(i).setOnClickListener(v -> {
                if (activeDoc[0] == target) return;
                activeDoc[0] = target;
                refreshActiveDocument.run();
            });
        }
        refreshActiveDocument.run();

        AlertDialog dialog = dialogs.builder()
                .setTitle(HUB_ROW_TITLE)
                .setView(root)
                .setNegativeButton("关闭", null)
                .setPositiveButton("在浏览器查看全文", (d, w) -> openUrl(activity, activeDoc[0].webUrl))
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);
    }

    static View buildMergedFreeNoticeView(Activity activity, ThemeDialogs dialogs) {
        ThemeStyles.Palette palette = resolvePalette(dialogs);
        float density = activity.getResources().getDisplayMetrics().density;
        int padH = Math.round(20 * density);
        int padTop = Math.round(6 * density);
        int padBottom = Math.round(4 * density);

        LinearLayout container = new LinearLayout(dialogs.context());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padTop, padH, padBottom);

        TextView message = new TextView(dialogs.context());
        message.setText(AppNotices.FREE_NOTICE_MESSAGE);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        message.setLineSpacing(Math.round(3 * density), 1f);
        message.setTextColor(palette.ink());
        container.addView(message);

        TextView legalLinks = new TextView(dialogs.context());
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("继续使用即表示您已阅读并了解 ");
        appendDocLink(sb, "《用户协议》", activity, dialogs, Document.TERMS, palette.accent());
        sb.append("、");
        appendDocLink(sb, "《隐私协议》", activity, dialogs, Document.PRIVACY, palette.accent());
        sb.append(" 与 ");
        appendDocLink(sb, "《第三方 SDK 清单》", activity, dialogs, Document.SDK, palette.accent());
        sb.append("。\n").append(metadataLine()).append(" · 联系 ").append(CONTACT_EMAIL);

        legalLinks.setText(sb);
        legalLinks.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        legalLinks.setLineSpacing(Math.round(3 * density), 1f);
        legalLinks.setTextColor(palette.muted());
        legalLinks.setLinkTextColor(palette.accent());
        legalLinks.setMovementMethod(LinkMovementMethod.getInstance());
        legalLinks.setHighlightColor(0x00000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * density);
        container.addView(legalLinks, lp);

        return container;
    }

    static TextView buildCompactPrivacyLink(Activity activity, ThemeDialogs dialogs) {
        ThemeStyles.Palette palette = resolvePalette(dialogs);
        TextView view = new TextView(dialogs.context());
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("提交前请确认已了解 ");
        appendDocLink(sb, "《隐私协议》", activity, dialogs, Document.PRIVACY, palette.accent());
        sb.append("（本地自动脱敏，仅用于排查问题）");
        view.setText(sb);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        view.setTextColor(palette.muted());
        view.setLinkTextColor(palette.accent());
        view.setMovementMethod(LinkMovementMethod.getInstance());
        view.setHighlightColor(0x00000000);
        return view;
    }

    private static void appendDocLink(SpannableStringBuilder sb, String label,
                                      Activity activity, ThemeDialogs dialogs,
                                      Document doc, int accentColor) {
        int start = sb.length();
        sb.append(label);
        sb.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                showHub(activity, dialogs, doc);
            }

            @Override
            public void updateDrawState(TextPaint ds) {
                super.updateDrawState(ds);
                ds.setColor(accentColor);
                ds.setUnderlineText(true);
            }
        }, start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static void openUrl(Activity activity, String url) {
        if (activity == null || url == null || url.isEmpty()) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "未找到可用的浏览器，请手动访问 " + url, Toast.LENGTH_LONG).show();
        }
    }
}
