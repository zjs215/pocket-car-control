package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Day/Night-adaptive MIUIX creator channels, video tutorial, open-source support &amp; community
 * acknowledgment hub for Pocket Car Control.
 */
final class SocialFollowHub {
    static final String CREATOR_NAME = "其乐无穷啊";
    static final String FOLLOW_HUB_URL = "https://otrong.com/follow";

    static final String SETTINGS_ROW_TITLE = "关注作者与视频教程";
    static final String SETTINGS_ROW_SUBTITLE = "公众号 · B站教程 · 小红书 · 抖音";

    static final String COMBINED_SETTINGS_ROW_TITLE = "关注作者与支持开发";
    static final String COMBINED_SETTINGS_ROW_SUBTITLE = "公众号 · B站教程 · 小红书 · 支持与捐助 · 特别鸣谢";

    static final String ONBOARDING_VIDEO_LINK_TEXT = "卡在安装或保活步骤？看 B 站 / 抖音真机实操视频 →";
    static final String DIAL_SHOWCASE_LINK_TEXT = "表盘搭配灵感 · 去小红书 @其乐无穷啊 看车主真机晒单 →";

    static final int QR_PAPER_BACKGROUND = 0xFFF8F8F9;
    static final int QR_PAPER_BORDER = 0x1A000000;

    enum Channel {
        WECHAT(
                "wechat",
                "微信公众号",
                "公众号",
                "其乐无穷啊 · 口袋车控动态",
                "其乐无穷啊",
                "复制名称",
                "推送新版本发布公告、车企官方 App 升级兼容提醒与常见安装保活自助指南。",
                "保存二维码后，打开微信「扫一扫 → 相册」即可识别关注",
                "保存二维码并打开微信",
                null,
                "https://otrong.com/follow?platform=wechat",
                0xFF07C160),
        BILIBILI(
                "bilibili",
                "哔哩哔哩",
                "B站教程",
                "其乐无穷啊_ · UID 293255",
                "其乐无穷啊_",
                "复制昵称",
                "手表刷入、无线 ADB 配对、免配对码直装与国产系统后台保活完整实操长视频。",
                "点击下方按钮直达 B 站主页，或在电脑端扫码观看",
                "打开 B 站视频主页",
                "bilibili://space/293255",
                "https://space.bilibili.com/293255",
                0xFF00A1D6),
        XIAOHONGSHU(
                "xiaohongshu",
                "小红书",
                "小红书",
                "其乐无穷啊 · 号 26844155533",
                "26844155533",
                "复制小红书号",
                "圆表、方表与手环真机表盘搭配晒单，以及新上线四轮/两轮品牌图文速报。",
                "点击下方按钮直达小红书主页，或搜索号 26844155533",
                "打开小红书主页",
                "xhsdiscover://user/68beb9de0000000019023afd",
                "https://www.xiaohongshu.com/user/profile/68beb9de0000000019023afd",
                0xFFFF2442),
        DOUYIN(
                "douyin",
                "抖音",
                "抖音",
                "其乐无穷啊 · 抖音号 zjs215",
                "zjs215",
                "复制抖音号",
                "15–30 秒抬腕控车、NFC 碰一碰快捷车控与多品牌实车联动上手短片。",
                "抖音圆环码需用抖音 App 扫一扫，或点下方复制抖音号去搜索",
                "复制抖音号并打开抖音",
                "snssdk1128://search?keyword=zjs215",
                "https://otrong.com/follow?platform=douyin",
                0xFF171717);

        final String slug;
        final String title;
        final String tabLabel;
        final String accountLine;
        final String copyValue;
        final String copyLabel;
        final String description;
        final String scanHint;
        final String primaryActionLabel;
        final String nativeDeepLink;
        final String webFallbackUrl;
        final int brandAccentColor;

        Channel(String slug,
                String title,
                String tabLabel,
                String accountLine,
                String copyValue,
                String copyLabel,
                String description,
                String scanHint,
                String primaryActionLabel,
                String nativeDeepLink,
                String webFallbackUrl,
                int brandAccentColor) {
            this.slug = slug;
            this.title = title;
            this.tabLabel = tabLabel;
            this.accountLine = accountLine;
            this.copyValue = copyValue;
            this.copyLabel = copyLabel;
            this.description = description;
            this.scanHint = scanHint;
            this.primaryActionLabel = primaryActionLabel;
            this.nativeDeepLink = nativeDeepLink;
            this.webFallbackUrl = webFallbackUrl;
            this.brandAccentColor = brandAccentColor;
        }

        String followPageUrl() {
            return FOLLOW_HUB_URL + "?platform=" + slug;
        }

        String galleryFileName() {
            return "pocket_car_control_" + slug + "_qr.png";
        }
    }

    private SocialFollowHub() {}

    static Channel initialChannelOrDefault(Channel initial) {
        return initial == null ? Channel.WECHAT : initial;
    }

    static int qrDrawableRes(Channel channel) {
        return switch (initialChannelOrDefault(channel)) {
            case WECHAT -> R.drawable.qr_social_wechat;
            case BILIBILI -> R.drawable.qr_social_bilibili;
            case XIAOHONGSHU -> R.drawable.qr_social_xiaohongshu;
            case DOUYIN -> R.drawable.qr_social_douyin;
        };
    }

    static void show(Activity activity, ThemeDialogs dialogs) {
        show(activity, dialogs, Channel.WECHAT);
    }

    static void show(Activity activity, ThemeDialogs dialogs, Channel initialChannel) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || dialogs == null) return;
        ThemeStyles.Palette palette = LegalDocuments.resolvePalette(dialogs);
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        float density = dm.density;

        int padH = Math.round(20 * density);
        int padTop = Math.round(6 * density);
        int padBottom = Math.round(6 * density);

        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout root = new LinearLayout(dialogs.context());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padH, padTop, padH, padBottom);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1. Creator identity row (Opossum avatar + developer name)
        LinearLayout creatorRow = new LinearLayout(dialogs.context());
        creatorRow.setOrientation(LinearLayout.HORIZONTAL);
        creatorRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView avatarView = new ImageView(dialogs.context());
        avatarView.setImageResource(R.drawable.creator_avatar);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int avatarSize = Math.round(36 * density);
        GradientDrawable avatarMask = new GradientDrawable();
        avatarMask.setShape(GradientDrawable.OVAL);
        avatarMask.setColor(palette.control());
        avatarView.setBackground(avatarMask);
        avatarView.setClipToOutline(true);
        creatorRow.addView(avatarView, new LinearLayout.LayoutParams(avatarSize, avatarSize));

        LinearLayout creatorTextCol = new LinearLayout(dialogs.context());
        creatorTextCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textColLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textColLp.setMarginStart(Math.round(10 * density));

        TextView creatorTitle = new TextView(dialogs.context());
        creatorTitle.setText("个人开发者 · " + CREATOR_NAME);
        creatorTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        creatorTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        creatorTitle.setTextColor(palette.ink());
        creatorTextCol.addView(creatorTitle);

        TextView creatorSub = new TextView(dialogs.context());
        creatorSub.setText("官方更新动态、真机刷入保活教程与表盘晒单社区");
        creatorSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        creatorSub.setTextColor(palette.muted());
        creatorTextCol.addView(creatorSub);

        creatorRow.addView(creatorTextCol, textColLp);
        root.addView(creatorRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Four-channel segmented tab switcher
        Channel[] channels = Channel.values();
        final Channel[] activeChannel = new Channel[]{initialChannelOrDefault(initialChannel)};
        List<TextView> tabChips = new ArrayList<>(channels.length);

        LinearLayout tabRow = new LinearLayout(dialogs.context());
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < channels.length; i++) {
            Channel candidate = channels[i];
            TextView chip = new TextView(dialogs.context());
            chip.setText(candidate.tabLabel);
            chip.setContentDescription(candidate.title);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(Math.round(36 * density));
            int chipPadH = Math.round(6 * density);
            int chipPadV = Math.round(6 * density);
            chip.setPadding(chipPadH, chipPadV, chipPadH, chipPadV);
            HandheldMotion.attachSpringPress(chip);
            tabChips.add(chip);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                lp.setMarginStart(Math.round(5 * density));
            }
            tabRow.addView(chip, lp);
        }
        LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabRowLp.topMargin = Math.round(12 * density);
        root.addView(tabRow, tabRowLp);

        // 3. Channel content card
        LinearLayout card = new LinearLayout(dialogs.context());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int cardPad = Math.round(14 * density);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);
        int innerFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int innerStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float innerStrokePx = innerStroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        card.setBackground(new SquircleDrawable(
                innerFill, innerStroke, Math.round(18 * density), innerStrokePx));

        TextView accountView = new TextView(dialogs.context());
        accountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        accountView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        accountView.setTextColor(palette.ink());
        accountView.setGravity(Gravity.CENTER);
        card.addView(accountView);

        TextView descView = new TextView(dialogs.context());
        descView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        descView.setTextColor(palette.muted());
        descView.setGravity(Gravity.CENTER);
        descView.setLineSpacing(Math.round(2 * density), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = Math.round(4 * density);
        card.addView(descView, descLp);

        LinearLayout qrWell = new LinearLayout(dialogs.context());
        qrWell.setGravity(Gravity.CENTER);
        int wellPad = Math.round(8 * density);
        qrWell.setPadding(wellPad, wellPad, wellPad, wellPad);
        GradientDrawable wellBg = new GradientDrawable();
        wellBg.setCornerRadius(Math.round(14 * density));
        wellBg.setColor(QR_PAPER_BACKGROUND);
        wellBg.setStroke(Math.max(1, Math.round(density)), QR_PAPER_BORDER);
        qrWell.setBackground(wellBg);

        int qrSizePx = Math.min(Math.round(196 * density), Math.round(dm.widthPixels * 0.54f));
        ImageView qrImageView = new ImageView(dialogs.context());
        qrImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrWell.addView(qrImageView, new LinearLayout.LayoutParams(qrSizePx, qrSizePx));

        LinearLayout.LayoutParams wellLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wellLp.topMargin = Math.round(10 * density);
        card.addView(qrWell, wellLp);

        TextView hintView = new TextView(dialogs.context());
        hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hintView.setTextColor(palette.muted());
        hintView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Math.round(8 * density);
        card.addView(hintView, hintLp);

        Button primaryBtn = new Button(dialogs.context());
        primaryBtn.setAllCaps(false);
        primaryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        primaryBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        primaryBtn.setTextColor(Color.WHITE);
        primaryBtn.setMinHeight(Math.round(40 * density));
        primaryBtn.setMinimumHeight(Math.round(40 * density));
        primaryBtn.setStateListAnimator(null);
        primaryBtn.setBackground(new SquircleDrawable(
                palette.accent(), 0, Math.round(13 * density), 0f));
        HandheldMotion.attachSpringPress(primaryBtn);
        LinearLayout.LayoutParams primaryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        primaryLp.topMargin = Math.round(10 * density);
        card.addView(primaryBtn, primaryLp);

        LinearLayout secRow = new LinearLayout(dialogs.context());
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams secRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secRowLp.topMargin = Math.round(7 * density);

        Button copyBtn = makeSecondaryButton(dialogs, palette, density);
        Button saveQrBtn = makeSecondaryButton(dialogs, palette, density);
        saveQrBtn.setText("保存二维码卡片");

        LinearLayout.LayoutParams secLp1 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        secLp1.setMarginEnd(Math.round(6 * density));
        LinearLayout.LayoutParams secLp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        secRow.addView(copyBtn, secLp1);
        secRow.addView(saveQrBtn, secLp2);
        card.addView(secRow, secRowLp);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = Math.round(10 * density);
        root.addView(card, cardLp);

        // 4. Inline open-source support / donation card (consolidated from Settings -> About)
        LinearLayout supportCard = buildSupportDonationCard(
                activity, dialogs, palette, density, innerFill, innerStroke, innerStrokePx);
        LinearLayout.LayoutParams supportLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        supportLp.topMargin = Math.round(10 * density);
        root.addView(supportCard, supportLp);

        // 5. Community contributor acknowledgment card ("特别鸣谢 · 捂耳听风")
        LinearLayout thanksCard = buildSpecialThanksCard(
                dialogs, palette, density, innerFill, innerStroke, innerStrokePx);
        LinearLayout.LayoutParams thanksLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        thanksLp.topMargin = Math.round(8 * density);
        root.addView(thanksCard, thanksLp);

        int chipRadiusPx = Math.round(12 * density);
        Runnable refreshUi = () -> {
            Channel selected = activeChannel[0];
            for (int i = 0; i < channels.length; i++) {
                TextView chip = tabChips.get(i);
                boolean isSelected = channels[i] == selected;
                chip.setSelected(isSelected);
                if (isSelected) {
                    chip.setTextColor(Color.WHITE);
                    chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    chip.setBackground(new SquircleDrawable(
                            palette.accent(), 0, chipRadiusPx, 0f));
                } else {
                    chip.setTextColor(palette.ink());
                    chip.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                    chip.setBackground(new SquircleDrawable(
                            innerFill, innerStroke, chipRadiusPx, innerStrokePx));
                }
            }
            accountView.setText(selected.accountLine);
            descView.setText(selected.description);
            qrImageView.setImageResource(qrDrawableRes(selected));
            qrImageView.setContentDescription(selected.title + "二维码");
            hintView.setText(selected.scanHint);
            primaryBtn.setText(selected.primaryActionLabel);
            copyBtn.setText(selected.copyLabel);
        };

        for (int i = 0; i < channels.length; i++) {
            final Channel target = channels[i];
            tabChips.get(i).setOnClickListener(v -> {
                if (activeChannel[0] == target) return;
                activeChannel[0] = target;
                refreshUi.run();
            });
        }

        primaryBtn.setOnClickListener(v -> performPrimaryAction(activity, activeChannel[0]));
        copyBtn.setOnClickListener(v -> {
            Channel ch = activeChannel[0];
            copyToClipboard(activity, ch.title, ch.copyValue);
            Toast.makeText(activity, "已复制：" + ch.copyValue, Toast.LENGTH_SHORT).show();
        });
        saveQrBtn.setOnClickListener(v -> saveLabeledQrToGallery(activity, activeChannel[0], true));

        refreshUi.run();

        AlertDialog dialog = dialogs.builder()
                .setTitle(COMBINED_SETTINGS_ROW_TITLE)
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("打开聚合网页", (d, w) ->
                        LegalDocuments.openUrl(activity, activeChannel[0].followPageUrl()))
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);
    }

    private static LinearLayout buildSupportDonationCard(Activity activity,
                                                         ThemeDialogs dialogs,
                                                         ThemeStyles.Palette palette,
                                                         float density,
                                                         int innerFill,
                                                         int innerStroke,
                                                         float innerStrokePx) {
        LinearLayout box = new LinearLayout(dialogs.context());
        box.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(14 * density);
        int padV = Math.round(12 * density);
        box.setPadding(padH, padV, padH, padV);
        box.setBackground(new SquircleDrawable(
                innerFill, innerStroke, Math.round(16 * density), innerStrokePx));

        LinearLayout topRow = new LinearLayout(dialogs.context());
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(dialogs.context());
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(dialogs.context());
        titleView.setText(AppNotices.SUPPORT_ROW_TITLE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setTextColor(palette.ink());
        titleCol.addView(titleView);

        TextView subView = new TextView(dialogs.context());
        subView.setText(AppNotices.SUPPORT_ROW_SUBTITLE + " · 基础功能永久免费");
        subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        subView.setTextColor(palette.muted());
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(2 * density);
        titleCol.addView(subView, subLp);

        topRow.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button supportBtn = new Button(dialogs.context());
        supportBtn.setText(AppNotices.SUPPORT_DIALOG_CONFIRM);
        supportBtn.setAllCaps(false);
        supportBtn.setSingleLine(true);
        supportBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        supportBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        supportBtn.setTextColor(palette.accent());
        supportBtn.setMinHeight(Math.round(34 * density));
        supportBtn.setMinimumHeight(Math.round(34 * density));
        supportBtn.setMinWidth(0);
        supportBtn.setMinimumWidth(0);
        int btnPadH = Math.round(11 * density);
        int btnPadV = Math.round(4 * density);
        supportBtn.setPadding(btnPadH, btnPadV, btnPadH, btnPadV);
        supportBtn.setStateListAnimator(null);
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int pillFill = day ? 0x16256FF0 : 0x26599CFF;
        supportBtn.setBackground(new SquircleDrawable(
                pillFill, 0, Math.round(11 * density), 0f));
        HandheldMotion.attachSpringPress(supportBtn);
        supportBtn.setOnClickListener(v -> openSupportPage(activity));

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.setMarginStart(Math.round(8 * density));
        topRow.addView(supportBtn, btnLp);

        box.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setOnClickListener(v -> openSupportPage(activity));
        return box;
    }

    private static LinearLayout buildSpecialThanksCard(ThemeDialogs dialogs,
                                                       ThemeStyles.Palette palette,
                                                       float density,
                                                       int innerFill,
                                                       int innerStroke,
                                                       float innerStrokePx) {
        LinearLayout box = new LinearLayout(dialogs.context());
        box.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(14 * density);
        int padV = Math.round(11 * density);
        box.setPadding(padH, padV, padH, padV);
        box.setBackground(new SquircleDrawable(
                innerFill, innerStroke, Math.round(16 * density), innerStrokePx));

        TextView titleView = new TextView(dialogs.context());
        titleView.setText(AppNotices.SPECIAL_THANKS_TITLE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setTextColor(palette.ink());
        box.addView(titleView);

        TextView bodyView = new TextView(dialogs.context());
        bodyView.setText(AppNotices.SPECIAL_THANKS_BODY);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        bodyView.setTextColor(palette.muted());
        bodyView.setLineSpacing(Math.round(2 * density), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Math.round(3 * density);
        box.addView(bodyView, bodyLp);
        return box;
    }

    static void openSupportPage(Activity activity) {
        if (activity == null) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppNotices.SUPPORT_URL)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, AppNotices.SUPPORT_OPEN_FAILED_TOAST, Toast.LENGTH_LONG).show();
        }
    }

    private static Button makeSecondaryButton(ThemeDialogs dialogs,
                                              ThemeStyles.Palette palette,
                                              float density) {
        Button btn = new Button(dialogs.context());
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTextColor(palette.ink());
        btn.setMinHeight(Math.round(36 * density));
        btn.setMinimumHeight(Math.round(36 * density));
        btn.setStateListAnimator(null);
        int secFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int secStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float secStrokePx = secStroke == 0 ? 0f : Math.max(1f, density * 0.65f);
        btn.setBackground(new SquircleDrawable(
                secFill, secStroke, Math.round(12 * density), secStrokePx));
        HandheldMotion.attachSpringPress(btn);
        return btn;
    }

    private static void performPrimaryAction(Activity activity, Channel channel) {
        if (activity == null || channel == null) return;
        if (channel == Channel.WECHAT) {
            copyToClipboard(activity, channel.title, channel.copyValue);
            boolean saved = saveLabeledQrToGallery(activity, channel, false);
            boolean openedWeChat = tryLaunchScheme(activity, "weixin://");
            if (saved && openedWeChat) {
                Toast.makeText(activity,
                        "已保存二维码到相册并打开微信，请在「扫一扫 → 相册」识别关注",
                        Toast.LENGTH_LONG).show();
            } else if (saved) {
                Toast.makeText(activity,
                        "已保存二维码到系统相册并复制名称「" + channel.copyValue + "」，请打开微信扫一扫识别",
                        Toast.LENGTH_LONG).show();
            } else {
                LegalDocuments.openUrl(activity, channel.followPageUrl());
            }
            return;
        }

        if (channel == Channel.DOUYIN) {
            copyToClipboard(activity, channel.title, channel.copyValue);
            if (tryLaunchScheme(activity, channel.nativeDeepLink)) {
                Toast.makeText(activity, "已复制抖音号 " + channel.copyValue, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(activity,
                        "已复制抖音号 " + channel.copyValue + "，请打开抖音搜索或保存圆环码识别",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }

        if (channel.nativeDeepLink != null && tryLaunchScheme(activity, channel.nativeDeepLink)) {
            return;
        }
        LegalDocuments.openUrl(activity, channel.webFallbackUrl);
    }

    private static boolean tryLaunchScheme(Activity activity, String uriString) {
        if (activity == null || uriString == null || uriString.isEmpty()) return false;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uriString));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private static void copyToClipboard(Activity activity, String label, String text) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private static boolean saveLabeledQrToGallery(Activity activity, Channel channel, boolean showToast) {
        if (activity == null || channel == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (showToast) {
                Toast.makeText(activity, "正在打开网页版二维码，长按图片即可保存", Toast.LENGTH_SHORT).show();
                LegalDocuments.openUrl(activity, channel.followPageUrl());
            }
            return false;
        }

        Bitmap qrBitmap = BitmapFactory.decodeResource(activity.getResources(), qrDrawableRes(channel));
        if (qrBitmap == null) return false;
        Bitmap poster = renderLabeledPoster(qrBitmap, channel);
        qrBitmap.recycle();

        ContentResolver resolver = activity.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,
                "pocket_car_control_" + channel.slug + "_" + System.currentTimeMillis() + ".png");
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/PocketCarControl");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null || !poster.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    resolver.delete(uri, null, null);
                    return false;
                }
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            if (showToast) {
                Toast.makeText(activity,
                        "已保存「" + channel.title + "」二维码卡片至系统相册",
                        Toast.LENGTH_SHORT).show();
            }
            return true;
        } catch (IOException | RuntimeException error) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (RuntimeException ignored) {
                }
            }
            if (showToast) {
                Toast.makeText(activity, "保存图片失败，可点击左下角打开网页长按保存", Toast.LENGTH_LONG).show();
            }
            return false;
        } finally {
            poster.recycle();
        }
    }

    private static Bitmap renderLabeledPoster(Bitmap qrBitmap, Channel channel) {
        int width = 680;
        int height = 800;
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(0xFFF2F2F3);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF cardRect = new RectF(24f, 24f, width - 24f, height - 24f);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(cardRect, 32f, 32f, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(0xFFE4E4E7);
        canvas.drawRoundRect(cardRect, 32f, 32f, paint);
        paint.setStyle(Paint.Style.FILL);

        paint.setColor(channel.brandAccentColor);
        canvas.drawCircle(68f, 76f, 8f, paint);

        paint.setColor(0xFF171717);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(28f);
        canvas.drawText("口袋车控 · " + channel.title, 90f, 86f, paint);

        paint.setColor(0xFF525C6E);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(20f);
        canvas.drawText(channel.accountLine, 60f, 122f, paint);

        paint.setColor(0xFFEEEEF0);
        canvas.drawRect(60f, 144f, width - 60f, 146f, paint);

        int qrTarget = 500;
        int qrLeft = (width - qrTarget) / 2;
        int qrTop = 166;
        Rect src = new Rect(0, 0, qrBitmap.getWidth(), qrBitmap.getHeight());
        Rect dst = new Rect(qrLeft, qrTop, qrLeft + qrTarget, qrTop + qrTarget);
        Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(qrBitmap, src, dst, bmpPaint);

        RectF footRect = new RectF(56f, 688f, width - 56f, 742f);
        paint.setColor(0xFFF7F7F8);
        canvas.drawRoundRect(footRect, 16f, 16f, paint);

        paint.setColor(0xFF525C6E);
        paint.setTextSize(17.5f);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(channel.scanHint, width / 2f, 721f, paint);
        return out;
    }
}
