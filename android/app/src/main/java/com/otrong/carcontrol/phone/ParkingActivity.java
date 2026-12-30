package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeClock;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.HandheldMotion;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Xiaomi HyperOS / MIUIX day-night frosted-glass Parking Memory Card screen.
 *
 * <p>Synchronizes live with the host phone's {@link ThemeClock} / {@link ThemeStyles} and
 * {@link ThemeDialogs} 28dp floating frosted bottom-sheet drawers while preserving full
 * multi-version offline {@code .ocrpack} management, Quark Netdisk + SAF manual import,
 * and online mirror download with automatic failover.
 */
public final class ParkingActivity extends Activity {
    private static final int CAPTURE = 321, NOTIFY = 322, IMPORT_OCR_PACK = 323;
    private static final String[] QUICK_FLOORS = {"B1", "B2", "B3", "B4", "地面"};

    private static final String CAMERA_AUTO_LAUNCH_AFTER_IMPORT = "离线识别引擎已导入就绪，正在启动相机…";
    private static final String CAMERA_AUTO_LAUNCH_AFTER_DOWNLOAD = "离线识别引擎已就绪，正在启动相机…";

    private GarageApp app;
    private String owner;
    private ParkingCard original;
    private SharedPreferences homeDisplayPrefs;
    private final ThemeStyles themeStyles = new ThemeStyles();
    private final ThemeDialogs dialogs = new ThemeDialogs(this, themeStyles);
    private PhoneUiKit ui;
    private ThemeClock themeClock;
    private ThemeStyles.Palette activePalette;

    private FrameLayout rootHost;
    private FrameLayout sceneLayer;
    private ScrollView scrollView;
    private LinearLayout content;
    private AnchoredGlassBarHost headerGlassHost;
    private BackdropBlurView topBlurView;
    private View topChromeOverlay;
    private LinearLayout headerColumn;
    private View headerDivider;

    private LinearLayout savedBannerCard;
    private LinearLayout ocrCard;
    private LinearLayout ocrPrimaryAction;
    private ImageView ocrHeaderIcon;
    private TextView ocrTitle;
    private ParkingOcrCardPolicy.UiSpec activeOcrCardSpec;
    private LinearLayout results;
    private LinearLayout engineSetupRow;
    private final List<Button> floorChipButtons = new ArrayList<Button>(QUICK_FLOORS.length);
    private EditText floor, zone, number, note;
    private TextView ocrStatusBadge;
    private TextView info;
    private TextView timerValueView;
    private TextView timerHint;
    private TextView elapsedTag;
    private TextView savedDetails;
    private final Runnable timerTick = this::updateTimer;
    private Switch promptSwitch;
    private Button camera, quarkDownload, localImport, engineManage, save, cancelBtn;
    private File pendingPhoto;
    private ParkingTimer timer;
    private boolean notificationsBlocked;
    private boolean editing;
    private boolean downloading;
    private boolean importing;
    private boolean recognizingPhoto;
    private int inventoryGeneration;
    private ParkingOcrEngine.Inventory inventory;
    private boolean ocrReady;
    private boolean captureAfterImport;
    private AtomicBoolean activeCancel;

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
        homeDisplayPrefs = getSharedPreferences("home_display", MODE_PRIVATE);
        dialogs.setMiuixBottomSheetEnabled(true);
        dialogs.setMiuixGlassBlurEnabled(MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplayPrefs));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        ui = new PhoneUiKit(this, themeStyles);

        original = state == null ? ParkingCard.read(this, owner) : ParkingCard.decode(state.getString("original"));
        editing = state == null ? original != null : state.getBoolean("editing");
        timer = state == null || !state.containsKey("timerAt")
                ? ParkingTimer.saved(editing ? original : null)
                : new ParkingTimer(state.getLong("timerAt"), state.getInt("minutes"));
        captureAfterImport = state != null && state.getBoolean("captureAfterImport", false);

        setContentView(buildScreen());

        themeClock = new ThemeClock(this, app::phoneTheme, this::renderParkingTheme);
        if (state != null) {
            setFields(state.getString("floor"), state.getString("zone"),
                    state.getString("number"), state.getString("note"));
            promptSwitch.setChecked(state.getBoolean("offer"));
            String name = state.getString("capture");
            if (name != null) pendingPhoto = new File(ParkingPhoto.directory(this), new File(name).getName());
        } else if (original != null) {
            setFields(original.floor(), original.zone(), original.number(), original.note());
        }
        syncFloorChipHighlights();
        updateTimer();
        updateSave();
    }

    @Override protected void onStart() {
        super.onStart();
        if (themeClock != null) {
            themeClock.start();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        notificationsBlocked = !ParkingReminder.notificationsEnabled(this);
        if (homeDisplayPrefs != null) {
            boolean glass = MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplayPrefs);
            dialogs.setMiuixGlassBlurEnabled(glass);
            if (topBlurView != null) topBlurView.setBlurEnabled(glass);
        }
        if (themeClock != null) {
            themeClock.refresh();
        }
    }

    @Override protected void onStop() {
        if (timerValueView != null) timerValueView.removeCallbacks(timerTick);
        if (themeClock != null) {
            themeClock.stop();
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (activeCancel != null) {
            activeCancel.set(true);
        }
        super.onDestroy();
    }

    private View buildScreen() {
        rootHost = new FrameLayout(this);
        sceneLayer = new FrameLayout(this);
        ui.bindSurface(sceneLayer, PhoneUiKit.BG, 0);

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOnScrollChangeListener((v, sx, sy, osx, osy) -> syncHeaderScroll());

        content = ui.column();
        content.setPadding(dp(16), dp(64), dp(16), dp(28));
        scrollView.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sceneLayer.addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootHost.addView(sceneLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildPinnedFrostedHeader();
        buildBodyCards();
        installWindowInsets();
        return rootHost;
    }

    private void buildPinnedFrostedHeader() {
        headerGlassHost = new AnchoredGlassBarHost(this);
        topBlurView = new BackdropBlurView(this, dp(22), 0f);
        topBlurView.setSourceView(sceneLayer);
        topBlurView.setAlpha(0f);
        topBlurView.setVisibility(View.INVISIBLE);
        headerGlassHost.addView(topBlurView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        topChromeOverlay = new View(this);
        topChromeOverlay.setAlpha(0f);
        topChromeOverlay.setVisibility(View.INVISIBLE);
        topChromeOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlassHost.addView(topChromeOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerColumn = ui.column();
        headerColumn.setPadding(0, dp(6), 0, 0);
        FrameLayout toolbarRow = new FrameLayout(this);
        toolbarRow.setPadding(dp(14), 0, dp(14), 0);

        ImageButton backBtn = buildHeaderBackButton();
        toolbarRow.addView(backBtn, new FrameLayout.LayoutParams(
                dp(40), dp(40), Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout centerTitleBox = ui.column();
        centerTitleBox.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView titleView = ui.text("停车记忆卡", 18, PhoneUiKit.INK, true);
        titleView.setSingleLine(true);
        centerTitleBox.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView vehicleSubtitle = ui.text(app.vehicleName(), 11, PhoneUiKit.MINT, true);
        vehicleSubtitle.setSingleLine(true);
        vehicleSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        centerTitleBox.addView(vehicleSubtitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams centerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        centerLp.setMarginStart(dp(52));
        centerLp.setMarginEnd(dp(52));
        toolbarRow.addView(centerTitleBox, centerLp);

        headerColumn.addView(toolbarRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        headerDivider = new View(this);
        headerDivider.setAlpha(0f);
        headerDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerColumn.addView(headerDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(
                        getResources().getDisplayMetrics().density * 0.8f))));

        headerGlassHost.addView(headerColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        headerGlassHost.setAnchorContentView(headerColumn);
        rootHost.addView(headerGlassHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        themeStyles.bind(headerGlassHost, (target, palette) -> {
            activePalette = palette;
            topBlurView.setFallbackBaseColor(PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette));
            headerDivider.setBackgroundColor(MiuixUiPrimitives.headerHairlineDividerColor(palette));
            syncHeaderScroll();
        });
    }

    private ImageButton buildHeaderBackButton() {
        ImageButton btn = new ImageButton(this);
        btn.setImageResource(R.drawable.ic_ledger_back);
        btn.setContentDescription("返回");
        btn.setTooltipText("返回");
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setPadding(dp(9), dp(9), dp(10), dp(9));
        btn.setStateListAnimator(null);
        btn.setElevation(0f);
        themeStyles.bind(btn, (view, palette) -> {
            ((ImageButton) view).setImageTintList(
                    ColorStateList.valueOf(PhoneUiKit.foreground(PhoneUiKit.INK, palette)));
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette));
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(Color.WHITE);
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(PhoneUiKit.rippleColor(palette)), circle, mask));
        });
        HandheldMotion.attachSpringPress(btn);
        btn.setOnClickListener(v -> finish());
        return btn;
    }

    private void buildBodyCards() {
        if (original != null) {
            savedBannerCard = ui.panel();
            LinearLayout bannerHeader = ui.row();
            bannerHeader.addView(buildAccentIcon(R.drawable.ic_ledger_parking),
                    new LinearLayout.LayoutParams(dp(20), dp(20)));
            TextView savedTag = ui.text("当前已记车位", 13, PhoneUiKit.MINT, true);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(0, -2, 1f);
            tagLp.setMarginStart(dp(7));
            bannerHeader.addView(savedTag, tagLp);
            elapsedTag = buildSoftBadge("", true);
            bannerHeader.addView(elapsedTag);
            ui.add(savedBannerCard, bannerHeader, 0);

            TextView spotTitle = ui.text(original.description(), 20, PhoneUiKit.INK, true);
            ui.add(savedBannerCard, spotTitle, 8);
            savedDetails = ui.text("", 13, PhoneUiKit.MUTED, false);
            ui.add(savedBannerCard, savedDetails, 4);

            LinearLayout savedActions = ui.row();
            Button newParkBtn = ui.button("记录新停车", () -> {
                editing = false;
                timer = ParkingTimer.OFF;
                setFields("", "", "", "");
                updateTimer();
                updateSave();
                setInfoMessage("保存后会替换上一次停车记录，点击左上角返回可取消。");
            });
            newParkBtn.setMinHeight(dp(40));
            newParkBtn.setMinimumHeight(dp(40));
            newParkBtn.setTextSize(13.5f);
            Button clearSpotBtn = ui.button(SettingsPageController.showsHomeLedger(homeDisplayPrefs)
                    ? "结束停车" : "清除车位", this::confirmClearSpot);
            clearSpotBtn.setMinHeight(dp(40));
            clearSpotBtn.setMinimumHeight(dp(40));
            clearSpotBtn.setTextSize(13.5f);
            weighted(savedActions, newParkBtn);
            weighted(savedActions, clearSpotBtn);
            ui.add(savedBannerCard, savedActions, 11);
            ui.add(content, savedBannerCard, 6);
        }

        // ======================== CARD 1: CAMERA & OFFLINE OCR ========================
        ocrCard = ui.panel();
        LinearLayout ocrHeader = ui.row();

        ocrPrimaryAction = ui.row();
        ocrHeaderIcon = buildAccentIcon(R.drawable.ic_ledger_parking);
        ocrPrimaryAction.addView(ocrHeaderIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        ocrTitle = ui.text(ParkingOcrCardPolicy.TITLE_CAMERA_ACTION, 16, PhoneUiKit.INK, true);
        ocrTitle.setSingleLine(true);
        ocrTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ocrTitleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        ocrTitleLp.setMarginStart(dp(8));
        ocrPrimaryAction.addView(ocrTitle, ocrTitleLp);
        themeStyles.bind(ocrPrimaryAction, (target, palette) -> styleOcrPrimaryAction(palette));
        ocrHeader.addView(ocrPrimaryAction, new LinearLayout.LayoutParams(0, -2, 1f));

        ocrStatusBadge = buildOcrStatusBadge();
        LinearLayout.LayoutParams ocrBadgeLp = new LinearLayout.LayoutParams(-2, -2);
        ocrBadgeLp.setMarginStart(dp(8));
        ocrHeader.addView(ocrStatusBadge, ocrBadgeLp);
        ui.add(ocrCard, ocrHeader, 0);

        camera = ui.button("", this::onCameraClicked);
        camera.setActivated(true);
        camera.setSingleLine(true);
        camera.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(ocrCard, camera, 12);

        engineSetupRow = ui.row();
        quarkDownload = buildCompactAction("夸克网盘获取", this::openQuarkOcrShare);
        localImport = buildCompactAction("本地导入引擎", () -> openLocalOcrPackPicker(false));
        weighted(engineSetupRow, quarkDownload);
        weighted(engineSetupRow, localImport);
        ui.add(ocrCard, engineSetupRow, 8);

        engineManage = buildCompactAction("", this::showInstalledEngineMenu);
        ui.add(ocrCard, engineManage, 8);

        info = ui.text("", 12, PhoneUiKit.MUTED, false);
        info.setLineSpacing(dp(2), 1f);
        info.setVisibility(View.GONE);
        ui.add(ocrCard, info, 8);

        results = ui.column();
        results.setVisibility(View.GONE);
        ui.add(ocrCard, results, 4);
        ui.add(content, ocrCard, original != null ? 12 : 6);
        refreshOcrState(true);

        // ======================== CARD 2: MANUAL SPOT POSITION ========================
        LinearLayout spotCard = ui.panel();
        LinearLayout spotHeader = ui.row();
        TextView spotCardTitle = ui.text("车位位置", 16, PhoneUiKit.INK, true);
        spotHeader.addView(spotCardTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView spotHint = ui.text("支持手填或识别后微调", 12, PhoneUiKit.MUTED, false);
        spotHeader.addView(spotHint);
        ui.add(spotCard, spotHeader, 0);

        LinearLayout inputsRow = ui.row();
        inputsRow.setBaselineAligned(false);
        floor = addInsetInputSlot(inputsRow, "楼层", "B2", 5, true, 1f);
        zone = addInsetInputSlot(inputsRow, "分区", "C", 4, true, 0.95f);
        number = addInsetInputSlot(inputsRow, "车位号", "058", 8, true, 1.25f);
        ui.add(spotCard, inputsRow, 12);

        afterEdit(floor, this::syncFloorChipHighlights);

        LinearLayout floorChipsRow = ui.row();
        floorChipButtons.clear();
        for (final String f : QUICK_FLOORS) {
            Button chip = buildFloorChip(f, () -> {
                floor.setText(f);
                floor.setSelection(floor.getText().length());
            });
            floorChipButtons.add(chip);
            weightedCompact(floorChipsRow, chip);
        }
        ui.add(spotCard, floorChipsRow, 9);

        LinearLayout noteRow = ui.row();
        note = addInsetInputSlot(noteRow, "地标或备注", "例如 3 号电梯旁、近超市出口", 18, false, 1f);
        ui.add(spotCard, noteRow, 9);
        ui.add(content, spotCard, 12);

        // ======================== CARD 3: REMINDER & WEAR SYNC ========================
        LinearLayout reminderCard = ui.panel();
        ui.add(reminderCard, ui.text("提醒与穿戴同步", 16, PhoneUiKit.INK, true), 0);

        LinearLayout timerRow = buildInsetClickableRow(this::chooseTime);
        TextView timerTitle = ui.text("定时停车提醒", 15, PhoneUiKit.INK, false);
        timerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        timerRow.addView(timerTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        timerValueView = ui.text("关闭 ›", 13, PhoneUiKit.MUTED, true);
        timerRow.addView(timerValueView);
        ui.add(reminderCard, timerRow, 11);
        timerHint = ui.text("", 12, PhoneUiKit.MUTED, false);
        timerHint.setPaddingRelative(dp(12), 0, dp(12), 0);
        ui.add(reminderCard, timerHint, 6);

        promptSwitch = ui.styledSwitch("跟随离车提醒，提示我记车位");
        promptSwitch.setChecked(ParkingCard.prefs(this).getBoolean("offer." + owner, false));
        LinearLayout followRow = buildInsetClickableRow(() -> promptSwitch.toggle());
        LinearLayout followCopy = ui.column();
        TextView followTitle = ui.text("跟随离车提醒记车位", 15, PhoneUiKit.INK, false);
        followTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ui.add(followCopy, followTitle, 0);
        TextView followSub = ui.text("需已开启本车离车提醒；只发通知，不自动覆盖记录", 12, PhoneUiKit.MUTED, false);
        followSub.setLineSpacing(dp(2), 1f);
        ui.add(followCopy, followSub, 2);
        LinearLayout.LayoutParams followCopyLp = new LinearLayout.LayoutParams(0, -2, 1f);
        followCopyLp.setMarginEnd(dp(10));
        followRow.addView(followCopy, followCopyLp);
        followRow.addView(promptSwitch, new LinearLayout.LayoutParams(-2, -2));
        ui.add(reminderCard, followRow, 8);

        ui.add(content, reminderCard, 12);

        // ======================== PRIMARY SAVE & CANCEL ========================
        save = buildPrimarySaveButton(() -> {
            if (Build.VERSION.SDK_INT >= 33 && wantsNotification()
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
            } else {
                persist();
            }
        });
        ui.add(content, save, 16);

        cancelBtn = ui.button("取消", this::finish);
        cancelBtn.setMinHeight(dp(44));
        cancelBtn.setMinimumHeight(dp(44));
        ui.add(content, cancelBtn, 8);

        TextView footerNote = ui.text(
                "保存后，下次同步会将车位、时间与备注发送至已连接腕端；照片仅在本机识别后即刻清除。",
                12, PhoneUiKit.MUTED, false);
        footerNote.setGravity(Gravity.CENTER_HORIZONTAL);
        footerNote.setLineSpacing(dp(2), 1f);
        ui.add(content, footerNote, 10);
    }

    private ImageView buildAccentIcon(int drawableRes) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawableRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        themeStyles.bind(icon, (target, palette) ->
                ((ImageView) target).setImageTintList(
                        ColorStateList.valueOf(PhoneUiKit.foreground(PhoneUiKit.MINT, palette))));
        return icon;
    }

    private TextView buildSoftBadge(String label, boolean highlight) {
        TextView badge = new TextView(this);
        badge.setText(label);
        badge.setTextSize(11.5f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setSingleLine(true);
        badge.setPadding(dp(9), dp(3), dp(9), dp(3));
        badge.setTag(Boolean.valueOf(highlight));
        themeStyles.bind(badge, (target, palette) -> styleSoftBadge((TextView) target, palette));
        return badge;
    }

    private void styleSoftBadge(TextView badge, ThemeStyles.Palette palette) {
        boolean highlight = Boolean.TRUE.equals(badge.getTag());
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        int fg = highlight
                ? PhoneUiKit.foreground(PhoneUiKit.MINT, palette)
                : PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
        int fill = highlight
                ? (day ? 0x18256FF0 : 0x28599CFF)
                : PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
        badge.setTextColor(fg);
        badge.setBackground(ui.squircle(fill, 0, 999));
    }

    private TextView buildOcrStatusBadge() {
        TextView badge = new TextView(this);
        badge.setText(ParkingOcrCardPolicy.BADGE_CHECKING);
        badge.setTextSize(11.5f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setSingleLine(true);
        badge.setGravity(Gravity.CENTER);
        badge.setPaddingRelative(dp(9), dp(3), dp(9), dp(3));
        themeStyles.bind(badge, (target, palette) -> styleOcrStatusBadge(palette));
        return badge;
    }

    private void styleOcrPrimaryAction(ThemeStyles.Palette palette) {
        if (ocrPrimaryAction == null || ocrTitle == null) return;
        boolean compact = activeOcrCardSpec != null && activeOcrCardSpec.compactInstalledMode;
        boolean enabled = activeOcrCardSpec == null || activeOcrCardSpec.primaryActionEnabled;
        int titleTone = (!compact || enabled) ? PhoneUiKit.INK : PhoneUiKit.MUTED;
        ocrTitle.setTextColor(PhoneUiKit.foreground(titleTone, palette));
        if (ocrHeaderIcon != null) {
            int iconTone = (!compact || enabled) ? PhoneUiKit.MINT : PhoneUiKit.MUTED;
            ocrHeaderIcon.setImageTintList(
                    ColorStateList.valueOf(PhoneUiKit.foreground(iconTone, palette)));
        }
        if (!compact) {
            ocrPrimaryAction.setBackground(null);
            return;
        }
        int fill = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
        Drawable surface = ui.squircle(fill, 0, 14);
        if (activeOcrCardSpec.primaryActionClickable) {
            Drawable mask = ui.squircle(Color.WHITE, 0, 14);
            ocrPrimaryAction.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(PhoneUiKit.rippleColor(palette)), surface, mask));
        } else {
            ocrPrimaryAction.setBackground(surface);
        }
    }

    private void styleOcrStatusBadge(ThemeStyles.Palette palette) {
        if (ocrStatusBadge == null) return;
        ParkingOcrCardPolicy.BadgeTone tone = activeOcrCardSpec != null
                ? activeOcrCardSpec.badgeTone
                : ParkingOcrCardPolicy.BadgeTone.MUTED_STATIC;
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        if (tone == ParkingOcrCardPolicy.BadgeTone.ACCENT_PROGRESS) {
            ocrStatusBadge.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MINT, palette));
            ocrStatusBadge.setBackground(ui.squircle(day ? 0x18256FF0 : 0x28599CFF, 0, 999));
            return;
        }
        if (tone == ParkingOcrCardPolicy.BadgeTone.MUTED_ACTION) {
            // Low-key secondary gray text + subtle translucent neutral pill (no bright-blue background).
            ocrStatusBadge.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
            int subtleFill = day ? 0x0C11141C : 0x14FFFFFF;
            Drawable surface = ui.squircle(subtleFill, 0, 999);
            if (activeOcrCardSpec != null && activeOcrCardSpec.badgeClickable) {
                int neutralRipple = day ? 0x1A11141C : 0x24FFFFFF;
                Drawable mask = ui.squircle(Color.WHITE, 0, 999);
                ocrStatusBadge.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(neutralRipple), surface, mask));
            } else {
                ocrStatusBadge.setBackground(surface);
            }
            return;
        }
        ocrStatusBadge.setTextColor(PhoneUiKit.foreground(PhoneUiKit.MUTED, palette));
        ocrStatusBadge.setBackground(
                ui.squircle(PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette), 0, 999));
    }

    private void applyOcrCardSpec(ParkingOcrCardPolicy.UiSpec spec) {
        if (spec == null || ocrCard == null) return;
        activeOcrCardSpec = spec;
        if (spec.compactInstalledMode) {
            ocrCard.setPadding(dp(12), dp(9), dp(12), dp(9));
        } else {
            ocrCard.setPadding(dp(16), dp(15), dp(16), dp(16));
        }

        ocrTitle.setText(spec.primaryTitle);
        ocrTitle.setTextSize(spec.compactInstalledMode ? 15f : 16f);
        ocrTitle.setImportantForAccessibility(spec.compactInstalledMode
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);

        if (spec.compactInstalledMode) {
            ocrPrimaryAction.setMinimumHeight(dp(40));
            ocrPrimaryAction.setPaddingRelative(dp(11), dp(8), dp(12), dp(8));
            ocrPrimaryAction.setEnabled(spec.primaryActionEnabled);
            ocrPrimaryAction.setContentDescription(spec.primaryContentDescription);
            if (spec.primaryActionClickable) {
                ocrPrimaryAction.setOnClickListener(v -> onCameraClicked());
                ocrPrimaryAction.setClickable(true);
                ocrPrimaryAction.setFocusable(true);
                HandheldMotion.attachSpringPress(ocrPrimaryAction);
            } else {
                clearClickAndSpring(ocrPrimaryAction);
            }
        } else {
            ocrPrimaryAction.setMinimumHeight(0);
            ocrPrimaryAction.setPaddingRelative(0, 0, 0, 0);
            ocrPrimaryAction.setEnabled(true);
            ocrPrimaryAction.setContentDescription(null);
            clearClickAndSpring(ocrPrimaryAction);
        }
        styleOcrPrimaryAction(activePalette);

        ocrStatusBadge.setText(spec.badgeLabel);
        ocrStatusBadge.setContentDescription(spec.badgeContentDescription);
        if (spec.badgeTone == ParkingOcrCardPolicy.BadgeTone.MUTED_ACTION) {
            ocrStatusBadge.setTextSize(12f);
            ocrStatusBadge.setMinimumHeight(dp(34));
            ocrStatusBadge.setPaddingRelative(dp(10), dp(6), dp(8), dp(6));
        } else {
            ocrStatusBadge.setTextSize(11.5f);
            ocrStatusBadge.setMinimumHeight(0);
            ocrStatusBadge.setPaddingRelative(dp(9), dp(3), dp(9), dp(3));
        }
        if (spec.badgeClickable) {
            ocrStatusBadge.setOnClickListener(v -> showInstalledEngineMenu());
            ocrStatusBadge.setClickable(true);
            ocrStatusBadge.setFocusable(true);
            HandheldMotion.attachSpringPress(ocrStatusBadge);
        } else {
            clearClickAndSpring(ocrStatusBadge);
        }
        styleOcrStatusBadge(activePalette);

        camera.setVisibility(spec.cameraButtonVisible ? View.VISIBLE : View.GONE);
        camera.setEnabled(spec.cameraButtonEnabled);
        camera.setActivated(spec.cameraButtonActivated);
        camera.setText(spec.cameraButtonText);

        engineSetupRow.setVisibility(spec.setupRowVisible ? View.VISIBLE : View.GONE);
        engineManage.setVisibility(spec.engineManageButtonVisible ? View.VISIBLE : View.GONE);
        engineManage.setText(spec.engineManageButtonText);

        setInfoMessage(spec.infoText);
        syncResultsVisibility();
    }

    private static void clearClickAndSpring(View view) {
        if (view == null) return;
        view.setOnClickListener(null);
        view.setOnTouchListener(null);
        view.setClickable(false);
        view.setFocusable(false);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    private String currentInfoText() {
        return info == null || info.getText() == null ? "" : info.getText().toString().trim();
    }

    private void setInfoMessage(String message) {
        if (info == null) return;
        String normalized = message == null ? "" : message.trim();
        info.setText(normalized);
        info.setVisibility(normalized.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void clearResults() {
        if (results == null) return;
        results.removeAllViews();
        results.setVisibility(View.GONE);
    }

    private void syncResultsVisibility() {
        if (results == null) return;
        results.setVisibility(results.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private Button buildCompactAction(String title, Runnable task) {
        Button btn = ui.button(title, task);
        btn.setTextSize(13f);
        btn.setMinHeight(dp(40));
        btn.setMinimumHeight(dp(40));
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(dp(10), dp(4), dp(10), dp(4));
        return btn;
    }

    private Button buildFloorChip(String title, Runnable task) {
        Button chip = ui.button(title, task);
        chip.setTextSize(13f);
        chip.setMinHeight(dp(36));
        chip.setMinimumHeight(dp(36));
        chip.setSingleLine(true);
        chip.setPadding(dp(6), dp(2), dp(6), dp(2));
        return chip;
    }

    private LinearLayout buildInsetClickableRow(Runnable clicked) {
        LinearLayout row = ui.row();
        row.setMinimumHeight(dp(48));
        row.setPaddingRelative(dp(13), dp(10), dp(13), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        themeStyles.bind(row, (view, palette) -> ui.applyButtonBackground(view, palette, false));
        HandheldMotion.attachSpringPress(row);
        row.setOnClickListener(v -> clicked.run());
        return row;
    }

    private Button buildPrimarySaveButton(Runnable clicked) {
        Button btn = new Button(this);
        btn.setAllCaps(false);
        btn.setTextSize(15.5f);
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btn.setMinHeight(dp(49));
        btn.setMinimumHeight(dp(49));
        btn.setStateListAnimator(null);
        btn.setElevation(0f);
        themeStyles.bind(btn, (view, palette) -> {
            ((Button) view).setTextColor(Color.WHITE);
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int accent = day ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_DARK;
            Drawable surface = ui.squircle(accent, 0, 16);
            Drawable mask = ui.squircle(Color.WHITE, 0, 16);
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), surface, mask));
        });
        HandheldMotion.attachSpringPress(btn);
        btn.setOnClickListener(v -> clicked.run());
        return btn;
    }

    private EditText addInsetInputSlot(
            LinearLayout parent,
            String title,
            String hint,
            int limit,
            boolean capCharacters,
            float weight) {
        final LinearLayout slot = ui.column();
        slot.setPadding(dp(12), dp(8), dp(12), dp(9));

        TextView label = ui.text(title, 11, PhoneUiKit.MUTED, true);
        slot.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText field = new EditText(this);
        field.setContentDescription(title);
        field.setHint(hint);
        int inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        if (capCharacters) {
            inputType |= InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;
        }
        field.setInputType(inputType);
        field.setSingleLine(true);
        field.setBackground(null);
        field.setPadding(0, dp(3), 0, 0);
        field.setTextSize(capCharacters ? 17.5f : 15f);
        field.setTypeface(Typeface.DEFAULT, capCharacters ? Typeface.BOLD : Typeface.NORMAL);
        field.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});

        themeStyles.bind(field, (target, palette) -> {
            EditText edit = (EditText) target;
            edit.setTextColor(PhoneUiKit.foreground(PhoneUiKit.INK, palette));
            int muted = PhoneUiKit.foreground(PhoneUiKit.MUTED, palette);
            edit.setHintTextColor((muted & 0x00FFFFFF) | 0x8A000000);
        });

        final Runnable refreshSlotBg = () -> applyInputSlotBackground(slot, field.hasFocus(), activePalette);
        themeStyles.bind(slot, (target, palette) -> applyInputSlotBackground(target, field.hasFocus(), palette));
        field.setOnFocusChangeListener((v, hasFocus) -> refreshSlotBg.run());
        slot.setOnClickListener(v -> {
            field.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
        });

        slot.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (parent.getChildCount() > 0) {
            lp.setMarginStart(dp(8));
        }
        parent.addView(slot, lp);
        return field;
    }

    private void applyInputSlotBackground(View slot, boolean focused, ThemeStyles.Palette palette) {
        int fill = PhoneUiKit.surfaceColor(PhoneUiKit.CONTROL, palette);
        int stroke = 0;
        if (focused) {
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int accent = PhoneUiKit.foreground(PhoneUiKit.MINT, palette);
            stroke = (accent & 0x00FFFFFF) | (day ? 0x66000000 : 0x80000000);
        }
        slot.setBackground(ui.squircle(fill, stroke, 15));
    }

    private void syncFloorChipHighlights() {
        if (floor == null) return;
        String current = value(floor).toUpperCase(Locale.ROOT);
        for (int i = 0; i < floorChipButtons.size() && i < QUICK_FLOORS.length; i++) {
            String target = QUICK_FLOORS[i].toUpperCase(Locale.ROOT);
            floorChipButtons.get(i).setActivated(target.equals(current));
        }
    }

    private void installWindowInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            rootHost.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                int bottomInset = Math.max(bars.bottom, ime.bottom);
                headerColumn.setPadding(bars.left, bars.top + dp(6), bars.right, 0);
                content.setPadding(
                        bars.left + dp(16),
                        bars.top + dp(64),
                        bars.right + dp(16),
                        bottomInset + dp(28));
                return insets;
            });
        }
    }

    private void renderParkingTheme(ZonedDateTime now) {
        ThemeConfig config = app.phoneTheme();
        ThemeConfig.Variant system = ThemeStyles.systemVariant(this);
        ThemeConfig.Variant active = config.activeVariant(now, system);
        boolean day = active == ThemeConfig.Variant.DAY;
        boolean glassEnabled = MiuixUiPrimitives.isPhoneGlassEnabled(homeDisplayPrefs);
        dialogs.setMiuixGlassBlurEnabled(glassEnabled);
        if (topBlurView != null) topBlurView.setBlurEnabled(glassEnabled);

        ThemeStyles.Palette palette = glassEnabled
                ? ThemeStyles.forVariant(active)
                : (day ? ThemeStyles.DAY : null);
        activePalette = palette;
        boolean backdropChanged = ui.updateBackdropState(glassEnabled, false);
        themeStyles.apply(palette);
        if (backdropChanged) {
            themeStyles.reapply();
        }
        int rootBg = PhoneUiKit.surfaceColor(PhoneUiKit.BG, palette);
        rootHost.setBackgroundColor(rootBg);
        int barColor = Build.VERSION.SDK_INT >= 30 ? Color.TRANSPARENT : rootBg;
        ThemeStyles.applySystemBars(getWindow(), barColor, day);
        updateTimer();
        syncHeaderScroll();
    }

    private void syncHeaderScroll() {
        if (scrollView == null || headerDivider == null) return;
        float range = Math.max(1f, dp(26));
        float fraction = Math.max(0f, Math.min(1f, scrollView.getScrollY() / range));
        headerDivider.setAlpha(fraction);
        boolean glass = ui.isGlassEffectEnabled();
        boolean liveBlur = topBlurView != null && topBlurView.isLiveBlurActive();
        boolean showChrome = fraction > 0.01f;

        if (topBlurView != null) {
            if (showChrome && glass && liveBlur) {
                if (topBlurView.getVisibility() != View.VISIBLE) {
                    topBlurView.setVisibility(View.VISIBLE);
                }
                topBlurView.setAlpha(fraction);
                topBlurView.invalidate();
            } else {
                topBlurView.setAlpha(0f);
                if (topBlurView.getVisibility() == View.VISIBLE) {
                    topBlurView.setVisibility(View.INVISIBLE);
                }
            }
        }
        if (topChromeOverlay != null) {
            if (showChrome) {
                topChromeOverlay.setBackgroundColor(
                        MiuixUiPrimitives.glassChromeFill(activePalette, glass, liveBlur));
                if (topChromeOverlay.getVisibility() != View.VISIBLE) {
                    topChromeOverlay.setVisibility(View.VISIBLE);
                }
                topChromeOverlay.setAlpha(fraction);
            } else {
                topChromeOverlay.setAlpha(0f);
                if (topChromeOverlay.getVisibility() == View.VISIBLE) {
                    topChromeOverlay.setVisibility(View.INVISIBLE);
                }
            }
        }
    }

    private void confirmClearSpot() {
        if (!validOwner()) return;
        if (SettingsPageController.showsHomeLedger(homeDisplayPrefs)) {
            new CheckoutDialog();
            return;
        }
        dialogs.builder()
                .setTitle("清除停车记录？")
                .setMessage("当前座驾的停车计时将取消，手表在下一次收到车况同步后也会一并清除。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除记录", (d, w) -> {
                    if (validOwner()) clearSpot("已清除车位");
                })
                .show();
    }

    private static void afterEdit(EditText field, Runnable action) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { action.run(); }
        });
    }

    private TextView inlineError(LinearLayout body, EditText field) {
        TextView error = ui.text("", 13, 0xffffbd69, true);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(body, error, 8);
        afterEdit(field, () -> error.setVisibility(View.GONE));
        return error;
    }

    private final class CheckoutDialog {
        private final EditText amount;
        private final TextView error;
        private final AlertDialog dialog;
        private final Button confirm;

        CheckoutDialog() {
            LinearLayout body = ui.column();
            body.setPadding(dp(20), dp(4), dp(20), dp(4));
            String parked = app.activeVehicleProfile().displayName() + " · 已停 " + original.elapsed(System.currentTimeMillis());
            ui.add(body, ui.text(parked, 15, PhoneUiKit.INK, true), 0);
            ui.add(body, ui.text("结束后取消提醒，手表同步后也会清除车位。", 13, PhoneUiKit.MUTED, false), 6);
            LinearLayout row = ui.row();
            amount = addInsetInputSlot(row, "实付停车费（元，选填）", "留空不记账", 64, false, 1);
            // Keep pasted text intact so the ledger validator can reject malformed amounts.
            amount.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            ui.add(body, row, 14);
            error = inlineError(body, amount);
            ui.add(body, ui.text("账本不会保存车位和备注。", 13, PhoneUiKit.MUTED, false), 8);
            dialog = dialogs.builder().setTitle("结束本次停车？").setView(body)
                    .setNegativeButton("取消", null).setPositiveButton("仅清除车位", null).show();
            confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            afterEdit(amount, () -> confirm.setText(value(amount).isEmpty() ? "仅清除车位" : "记账并清除"));
            confirm.setOnClickListener(v -> submit());
        }

        private void submit() {
            if (!validOwner()) return;
            LedgerEntry fee;
            try {
                fee = ParkingCheckout.expense(owner, original, value(amount), LocalDateTime.now());
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
                error.setVisibility(View.VISIBLE);
                amount.requestFocus();
                return;
            }
            if (fee == null) {
                dialog.dismiss();
                clearSpot("已清除车位");
                return;
            }
            setBusy(true);
            LedgerStore.execute(() -> {
                ParkingCheckout.Result result = ParkingCheckout.record(app, original, fee);
                runOnUiThread(() -> complete(fee, result));
            });
        }

        private void setBusy(boolean busy) {
            dialog.setCancelable(!busy);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!busy);
            amount.setEnabled(!busy);
            confirm.setEnabled(!busy);
            confirm.setText(busy ? "正在记账…" : "记账并清除");
            error.setVisibility(View.GONE);
        }

        private void complete(LedgerEntry fee, ParkingCheckout.Result result) {
            if (isFinishing() || isDestroyed()) return;
            if (result == ParkingCheckout.Result.SAVED) {
                dialog.dismiss();
                String paid = getString(R.string.ledger_display_amount, LedgerEntry.amount(fee.cents()));
                if (canEditOriginal()) {
                    clearSpot("停车费 " + paid + " 已记入账本，车位已清除");
                } else {
                    toast("停车费 " + paid + " 已记入原座驾。停车记录有变化，未清除车位");
                    finish();
                }
            } else if (result == ParkingCheckout.Result.CHANGED) {
                dialog.dismiss();
                toast("停车记录已变化，请重新打开");
                finish();
            } else {
                setBusy(false);
                error.setText(result == ParkingCheckout.Result.DUPLICATE
                        ? "本次停车已记账。可在账本修改，或留空仅清除车位。"
                        : "记账失败，车位已保留。请重试或留空仅清除车位。");
                error.setVisibility(View.VISIBLE);
            }
        }
    }

    @FunctionalInterface
    private interface EngineChange {
        String run(Context context) throws ParkingOcrEngine.OcrEngineException;
    }

    private void refreshOcrState(boolean resetInfo) {
        refreshOcrState(resetInfo, null);
    }

    private void refreshOcrState(boolean resetInfo, EngineChange change) {
        int generation = ++inventoryGeneration;
        inventory = null;
        ocrReady = false;
        recognizingPhoto = false;
        String preserved = resetInfo ? "" : currentInfoText();
        if (downloading) {
            applyOcrCardSpec(ParkingOcrCardPolicy.resolveTransitionalState(
                    ParkingOcrCardPolicy.Phase.DOWNLOADING, preserved));
            return;
        }
        if (importing) {
            applyOcrCardSpec(ParkingOcrCardPolicy.resolveTransitionalState(
                    ParkingOcrCardPolicy.Phase.IMPORTING, preserved));
            return;
        }
        if (change != null) clearResults();
        applyOcrCardSpec(ParkingOcrCardPolicy.resolveTransitionalState(
                ParkingOcrCardPolicy.Phase.CHECKING, preserved));
        Context context = getApplicationContext();
        // Serialize with import, download and recognition. Manual entry remains interactive.
        ParkingPhoto.executor().execute(() -> {
            String result = null;
            try {
                if (change != null) result = change.run(context);
            } catch (ParkingOcrEngine.OcrEngineException | RuntimeException failure) {
                result = ParkingOcrEngine.describeFailure(failure);
            }
            try {
                ParkingOcrEngine.Inventory verified = ParkingOcrEngine.inventory(ParkingOcrEngine.engineRoot(context));
                boolean ready = ParkingOcrEngine.readyForDisplay(context, verified);
                String message = result;
                runOnUiThread(() -> applyInventory(generation, verified, ready, resetInfo, message));
            } catch (RuntimeException failure) {
                runOnUiThread(() -> applyInventory(
                        generation,
                        new ParkingOcrEngine.Inventory(
                                Collections.<ParkingOcrEngine.InstalledPack>emptyList(), null),
                        false,
                        false,
                        "离线识别引擎检查失败，可直接手动填写车位。"));
            }
        });
    }

    private void applyInventory(int generation, ParkingOcrEngine.Inventory verified, boolean ready,
                                boolean resetInfo, String message) {
        if (generation != inventoryGeneration || isDestroyed() || isFinishing() || !validOwner()) return;
        inventory = verified;
        ocrReady = ready;
        recognizingPhoto = false;
        List<ParkingOcrEngine.InstalledPack> allPacks = verified.packs();
        ParkingOcrEngine.InstalledPack active = verified.active();
        boolean arm64 = ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS);
        ParkingOcrCardPolicy.UiSpec spec = ParkingOcrCardPolicy.resolveInventoryState(
                ready,
                arm64,
                active != null ? active.version : null,
                allPacks.size(),
                false,
                resetInfo,
                currentInfoText(),
                message);
        applyOcrCardSpec(spec);
        if (message != null && !message.trim().isEmpty()) {
            toast(message);
        }
    }

    private void onCameraClicked() {
        if (!validOwner() || importing || recognizingPhoto) return;
        if (downloading) {
            if (activeCancel != null) {
                activeCancel.set(true);
            }
            setInfoMessage("正在取消下载…");
            return;
        }
        if (ocrReady) {
            launchCamera();
            return;
        }
        if (!ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS)) {
            setInfoMessage("当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
            focusManualInput();
            return;
        }
        dialogs.builder()
                .setTitle("准备离线车位识别引擎")
                .setMessage("为保持主安装包轻巧（约 4 MB），车位拍照识别采用按需加载的离线引擎包（约 8.5 MB，无需谷歌服务，照片仅在本机识别后即删）：\n\n"
                        + "• 在线直连下载：联网一键获取并自动打开相机；\n"
                        + "• 网盘手动导入：也可从夸克网盘保存官方签名 .ocrpack 后导入；\n"
                        + "• 若地库信号较弱，可直接手动填写车位号。")
                .setNegativeButton("手动填写", (d, w) -> focusManualInput())
                .setNeutralButton("本地导入", (d, w) -> openLocalOcrPackPicker(true))
                .setPositiveButton("在线下载并拍照", (d, w) -> startEngineDownloadAndCapture())
                .show();
    }

    private void openQuarkOcrShare() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BrandCatalog.QUARK_SHARE_URL)));
            setInfoMessage("从夸克网盘保存官方 .ocrpack 引擎包到手机后，返回点击「本地导入引擎」即可。");
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控夸克网盘", BrandCatalog.QUARK_SHARE_URL));
            }
            toast("未找到可用浏览器，已复制夸克网盘链接：" + BrandCatalog.QUARK_SHARE_URL);
        }
    }

    private void openLocalOcrPackPicker(boolean launchCameraAfterImport) {
        if (downloading || importing || !validOwner()) return;
        if (!ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS)) {
            setInfoMessage("当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
            focusManualInput();
            return;
        }
        captureAfterImport = launchCameraAfterImport;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(intent, IMPORT_OCR_PACK);
        } catch (ActivityNotFoundException unavailable) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*"), IMPORT_OCR_PACK);
            } catch (ActivityNotFoundException missing) {
                captureAfterImport = false;
                toast("当前系统无法打开文件选择器");
            }
        }
    }

    private void importOcrPackFromUri(Uri uri, boolean shouldLaunchCamera) {
        if (uri == null || importing || downloading || !validOwner()) return;
        clearResults();
        importing = true;
        refreshOcrState(false);
        setInfoMessage("正在校验官方数字签名并导入离线识别引擎包…");

        final Context appContext = getApplicationContext();
        ParkingPhoto.executor().execute(() -> {
            try {
                InputStream stream = appContext.getContentResolver().openInputStream(uri);
                if (stream == null) {
                    throw new ParkingOcrEngine.OcrEngineException(
                            ParkingOcrEngine.FailureKind.INTEGRITY_FAILED, "无法打开所选的引擎包文件");
                }
                ParkingOcrEngine.InstalledPack installed;
                try {
                    installed = ParkingOcrEngine.importLocalSignedPack(appContext, stream);
                } finally {
                    try {
                        stream.close();
                    } catch (IOException ignored) {
                        // Ignore close failure after verification.
                    }
                }
                final ParkingOcrEngine.InstalledPack verified = installed;
                runOnUiThread(() -> {
                    importing = false;
                    if (isDestroyed() || isFinishing() || !validOwner()) return;
                    refreshOcrState(false);
                    toast("离线识别引擎 v" + verified.version + " 导入并已激活");
                    if (shouldLaunchCamera) {
                        setInfoMessage(CAMERA_AUTO_LAUNCH_AFTER_IMPORT);
                        launchCamera();
                    } else {
                        setInfoMessage("离线识别引擎 v" + verified.version + " 已激活，点击右上角版本号可随时切换或清理。");
                    }
                });
            } catch (Throwable failure) {
                runOnUiThread(() -> {
                    importing = false;
                    if (isDestroyed() || isFinishing()) return;
                    refreshOcrState(false);
                    String message = ParkingOcrEngine.describeFailure(failure);
                    setInfoMessage(message);
                    toast(message);
                });
            }
        });
    }

    private void startEngineDownloadAndCapture() {
        if (downloading || importing || !validOwner()) return;
        clearResults();
        final AtomicBoolean cancelToken = new AtomicBoolean(false);
        activeCancel = cancelToken;
        downloading = true;
        refreshOcrState(false);
        setInfoMessage("正在连接官方镜像获取离线识别引擎…");

        final Context appContext = getApplicationContext();
        ParkingPhoto.executor().execute(() -> {
            try {
                ParkingOcrEngine.downloadAndInstall(appContext, (stageText, percent, downloaded, total) ->
                        runOnUiThread(() -> {
                            if (!isDestroyed() && !isFinishing() && activeCancel == cancelToken) {
                                setInfoMessage(stageText);
                            }
                        }), cancelToken);
                runOnUiThread(() -> {
                    if (activeCancel != cancelToken) return;
                    activeCancel = null;
                    downloading = false;
                    if (isDestroyed() || isFinishing() || !validOwner()) return;
                    refreshOcrState(false);
                    setInfoMessage(CAMERA_AUTO_LAUNCH_AFTER_DOWNLOAD);
                    launchCamera();
                });
            } catch (Throwable failure) {
                runOnUiThread(() -> {
                    if (activeCancel != cancelToken) return;
                    activeCancel = null;
                    downloading = false;
                    if (isDestroyed() || isFinishing()) return;
                    refreshOcrState(false);
                    ParkingOcrEngine.FailureKind kind = ParkingOcrEngine.classifyFailure(failure);
                    String message = ParkingOcrEngine.describeFailure(failure);
                    setInfoMessage(message);
                    if (kind != ParkingOcrEngine.FailureKind.CANCELLED) {
                        showDownloadFallbackDialog(kind, message);
                    }
                });
            }
        });
    }

    private void showDownloadFallbackDialog(ParkingOcrEngine.FailureKind kind, String message) {
        String title = kind == ParkingOcrEngine.FailureKind.NOT_PUBLISHED_YET
                ? "可通过夸克网盘手动导入"
                : "暂无法在线下载识别引擎";
        dialogs.builder()
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("手动填写", (d, w) -> focusManualInput())
                .setNeutralButton("夸克网盘", (d, w) -> openQuarkOcrShare())
                .setPositiveButton("本地导入 .ocrpack", (d, w) -> openLocalOcrPackPicker(true))
                .show();
    }

    private void showInstalledEngineMenu() {
        if (inventory == null || !validOwner()) return;
        final List<ParkingOcrEngine.InstalledPack> packs = inventory.packs();
        if (packs.isEmpty()) {
            refreshOcrState(true);
            return;
        }
        final ParkingOcrEngine.InstalledPack active = inventory.active();
        long totalBytes = ParkingOcrEngine.totalInstalledBytes(packs);

        String[] items = new String[packs.size()];
        for (int i = 0; i < packs.size(); i++) {
            ParkingOcrEngine.InstalledPack pack = packs.get(i);
            boolean isActive = pack.sameSlot(active);
            String sizeLabel = ParkingOcrEngine.formatSizeMb(pack.installedBytes);
            items[i] = isActive
                    ? ("✓ v" + pack.version + " · 当前使用（" + pack.engineId + " · " + sizeLabel + "）")
                    : ("v" + pack.version + " · 点击切换或删除（" + pack.engineId + " · " + sizeLabel + "）");
        }

        dialogs.builder()
                .setTitle("离线识别引擎（共 " + packs.size() + " 个版本 · "
                        + ParkingOcrEngine.formatSizeMb(totalBytes) + "）")
                .setItems(items, (d, which) -> {
                    if (which >= 0 && which < packs.size()) {
                        ParkingOcrEngine.InstalledPack chosen = packs.get(which);
                        showVersionActionDialog(chosen, chosen.sameSlot(active), packs.size());
                    }
                })
                .setNegativeButton("清理全部", (d, w) -> refreshOcrState(true, context -> {
                    long freed = ParkingOcrEngine.clearCache(context);
                    return "已清理全部离线识别引擎缓存（释放 " + ParkingOcrEngine.formatSizeMb(freed) + "）";
                }))
                .setNeutralButton("夸克网盘", (d, w) -> openQuarkOcrShare())
                .setPositiveButton("导入新版本", (d, w) -> openLocalOcrPackPicker(false))
                .show();
    }

    private void showVersionActionDialog(final ParkingOcrEngine.InstalledPack target,
                                         final boolean isActive,
                                         final int totalInstalledCount) {
        String shortSha = target.packSha256.length() >= 12
                ? target.packSha256.substring(0, 12) : target.packSha256;
        String statusHint;
        if (isActive) {
            statusHint = totalInstalledCount > 1
                    ? "该版本当前正在使用。单独删除后将自动切换至其余已安装的最新版本。"
                    : "该版本当前正在使用。删除后拍照识别需重新导入或在线下载引擎。";
        } else {
            statusHint = "您可以立即切换到该版本用于本机车位识别，或单独删除该版本释放空间。";
        }

        android.app.AlertDialog.Builder builder = dialogs.builder()
                .setTitle("引擎版本 v" + target.version + (isActive ? "（当前激活）" : ""))
                .setMessage("引擎标识：" + target.engineId + "（" + target.abi + "）\n"
                        + "本机占用：约 " + ParkingOcrEngine.formatSizeMb(target.installedBytes) + "\n"
                        + "包摘要前 12 位：" + shortSha + "\n\n"
                        + statusHint)
                .setNegativeButton("删除此版本", (d, w) -> refreshOcrState(true, context -> {
                    long freed = ParkingOcrEngine.deleteVersion(context, target.engineId, target.version);
                    return "已删除离线识别引擎 v" + target.version
                            + "（释放 " + ParkingOcrEngine.formatSizeMb(freed) + "）";
                }))
                .setNeutralButton("返回列表", (d, w) -> showInstalledEngineMenu());

        if (!isActive) {
            builder.setPositiveButton("切换为此版本", (d, w) -> refreshOcrState(false, context -> {
                ParkingOcrEngine.InstalledPack switched =
                        ParkingOcrEngine.setActiveVersion(context, target.engineId, target.version);
                return "已切换至离线识别引擎 v" + switched.version;
            }));
        }
        builder.show();
    }

    private void focusManualInput() {
        EditText target = value(floor).isEmpty() ? floor : number;
        target.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void updateSave() {
        if (save == null) return;
        save.setText(editing ? "保存修改 · 保留原停车时间" : "保存车位并开始计时");
    }

    private void chooseTime() {
        ParkingTimer.Choices choices = timer.choices(editing ? original : null,
                System.currentTimeMillis(), ZoneId.systemDefault());
        dialogs.builder()
                .setTitle("停车提醒")
                .setSingleChoiceItems(choices.labels(), choices.checked(), (dialog, which) -> {
                    dialog.dismiss();
                    ParkingTimer selected = choices.rows().get(which).timer();
                    if (selected == null) {
                        chooseCustomTime();
                    } else {
                        timer = selected;
                        updateTimer();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void chooseCustomTime() {
        LinearLayout body = ui.column();
        body.setPadding(dp(20), dp(6), dp(20), dp(4));
        LinearLayout row = ui.row();
        EditText input = addInsetInputSlot(row, "保存后多少分钟提醒", "1 至 1440 分钟", 16, false, 1);
        input.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        ui.add(body, row, 0);
        TextView error = inlineError(body, input);
        if (timer.minutes() > 0) {
            input.setText(String.valueOf(timer.minutes()));
            input.selectAll();
        }
        AlertDialog dialog = dialogs.builder().setTitle("自定义停车提醒").setView(body)
                .setPositiveButton("确定", null).setNegativeButton("取消", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                timer = ParkingTimer.custom(value(input));
                updateTimer();
                dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                error.setText(invalid.getMessage());
                error.setVisibility(View.VISIBLE);
                input.requestFocus();
            }
        });
        // The sheet posts a focus request for rotary scrolling. Focus its only field afterwards.
        input.post(() -> {
            if (!dialog.isShowing() || !input.requestFocus()) return;
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController controller = input.getWindowInsetsController();
                if (controller != null) controller.show(WindowInsets.Type.ime());
            } else {
                InputMethodManager keyboard = getSystemService(InputMethodManager.class);
                if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private void updateTimer() {
        if (timerValueView == null) return;
        timerValueView.removeCallbacks(timerTick);
        long now = System.currentTimeMillis();
        boolean active = timer.deadline(now) > 0;
        String clock = timer.clock(now, ZoneId.systemDefault());
        String label = timer.minutes() > 0 ? timer.minutes() + " 分钟后"
                : active ? clock : timer.at() > 0 ? "已到时" : "关闭";
        String value = label + "  ›";
        timerValueView.setText(value);
        int tone = active ? PhoneUiKit.MINT : PhoneUiKit.MUTED;
        timerValueView.setTextColor(PhoneUiKit.foreground(tone, activePalette));
        timerHint.setVisibility(active ? View.VISIBLE : View.GONE);
        if (active) {
            String hint = timer.minutes() > 0 ? "从保存时起算，预计 " + clock + " 提醒"
                    : ParkingTimer.countdown(timer.at(), now);
            String details = hint + (notificationsBlocked ? "。保存时需开启停车通知。" : "。系统省电时可能延迟。");
            timerHint.setText(details);
        }
        long delay = timer.minutes() > 0 ? 60_000L - now % 60_000L : ParkingTimer.nextChange(timer.at(), now);
        if (original != null) {
            String elapsed = "已停 " + original.elapsed(now);
            elapsedTag.setText(elapsed);
            String details = original.time() + " 停车";
            if (original.hasReminder()) {
                details += notificationsBlocked && original.remindAt() > now
                        ? " · 停车通知已关闭" : " · " + ParkingTimer.countdown(original.remindAt(), now);
            }
            savedDetails.setText(details);
            long elapsedTick = 60_000L - Math.max(0, now - original.parkedAt()) % 60_000L;
            delay = delay > 0 ? Math.min(delay, elapsedTick) : elapsedTick;
            long savedTick = ParkingTimer.nextChange(ParkingTimer.saved(original).at(), now);
            if (savedTick > 0) delay = Math.min(delay, savedTick);
        }
        if (delay > 0) timerValueView.postDelayed(timerTick, delay);
    }

    private boolean wantsNotification() {
        return timer.deadline(System.currentTimeMillis()) > 0 || promptSwitch.isChecked();
    }

    private boolean canEditOriginal() {
        return ParkingCard.canEdit(owner, app.activeVehicleId(), original, ParkingCard.read(this, owner));
    }

    private boolean validOwner() {
        if (canEditOriginal()) return true;
        toast("座驾或停车记录已变化，请重新打开");
        finish();
        return false;
    }

    private void persist() {
        if (!validOwner()) return;
        long now = System.currentTimeMillis();
        long at = editing ? original.parkedAt() : now;
        long reminder = timer.deadline(now);
        try {
            ParkingCard card = new ParkingCard(
                    value(floor), value(zone), value(number), value(note),
                    at, reminder);
            if ((reminder > 0 || promptSwitch.isChecked()) && !ParkingReminder.notificationsEnabled(this)) {
                showNotificationsOff();
                return;
            }
            ParkingCard.prefs(this).edit().putBoolean("offer." + owner, promptSwitch.isChecked()).apply();
            finishWith(card);
        } catch (IllegalArgumentException invalid) {
            toast(invalid.getMessage());
        }
    }

    private void showNotificationsOff() {
        dialogs.builder().setTitle("停车通知已关闭")
                .setMessage("请开启应用通知和「停车记忆卡」通知，返回后再保存。仅存车位会关闭本车的定时提醒和离车记车位提示。")
                .setPositiveButton("去设置", (dialog, which) -> {
                    try {
                        startActivity(ParkingReminder.notificationSettings(this));
                    } catch (ActivityNotFoundException | SecurityException unavailable) {
                        toast("请在系统设置中开启口袋车控的停车记忆卡通知");
                    }
                })
                .setNeutralButton("仅存车位", (dialog, which) -> {
                    promptSwitch.setChecked(false);
                    timer = ParkingTimer.OFF;
                    updateTimer();
                    persist();
                })
                .setNegativeButton("取消", null).show();
    }

    private void clearSpot(String message) {
        ParkingReminder.schedule(this, owner, 0);
        ParkingCard.save(this, owner, null);
        app.changed();
        toast(message);
        finish();
    }

    private void finishWith(ParkingCard card) {
        long at = card.remindAt();
        boolean scheduled = ParkingReminder.schedule(this, owner, at);
        if (!scheduled) {
            card = new ParkingCard(card.floor(), card.zone(), card.number(), card.note(), card.parkedAt(), 0);
        }
        ParkingCard.save(this, owner, card);
        app.changed();
        toast(!scheduled && at > 0 ? "已保存车位，停车提醒设置失败，请重新设置"
                : at > 0 ? "车位已保存，提醒时间 " + ParkingTimer.saved(card).clock(System.currentTimeMillis(), ZoneId.systemDefault())
                : "车位已保存");
        finish();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(code, permissions, grantResults);
        if (code == NOTIFY) persist();
    }

    private void launchCamera() {
        if (!validOwner()) return;
        clearResults();
        String existingInfo = currentInfoText();
        if (!CAMERA_AUTO_LAUNCH_AFTER_IMPORT.equals(existingInfo)
                && !CAMERA_AUTO_LAUNCH_AFTER_DOWNLOAD.equals(existingInfo)) {
            setInfoMessage("");
        }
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
            setInfoMessage("无法启动相机，请直接在下方手动填写车位。");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == IMPORT_OCR_PACK) {
            boolean shouldCapture = captureAfterImport;
            captureAfterImport = false;
            if (result == RESULT_OK && data != null && data.getData() != null && validOwner()) {
                importOcrPackFromUri(data.getData(), shouldCapture);
            }
            return;
        }
        if (code != CAPTURE || pendingPhoto == null) return;
        File photo = pendingPhoto;
        pendingPhoto = null;
        if (result != RESULT_OK || !photo.isFile() || !validOwner()) {
            photo.delete();
            String existingInfo = currentInfoText();
            if (CAMERA_AUTO_LAUNCH_AFTER_IMPORT.equals(existingInfo)
                    || CAMERA_AUTO_LAUNCH_AFTER_DOWNLOAD.equals(existingInfo)) {
                setInfoMessage("");
            }
            return;
        }
        ++inventoryGeneration;
        recognizingPhoto = true;
        ParkingOcrEngine.InstalledPack active = inventory != null ? inventory.active() : null;
        int packCount = inventory != null ? inventory.packs().size() : 0;
        applyOcrCardSpec(ParkingOcrCardPolicy.resolveInventoryState(
                ocrReady,
                ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS),
                active != null ? active.version : null,
                packCount,
                true,
                false,
                currentInfoText(),
                null));
        ParkingPhoto.read(this, photo, outcome -> {
            recognizingPhoto = false;
            if (isDestroyed() || isFinishing() || !validOwner()) return;
            if (inventory != null && (outcome.status == ParkingPhoto.Status.RECOGNIZED
                    || outcome.status == ParkingPhoto.Status.NO_MATCH)) {
                applyInventory(inventoryGeneration, inventory, ocrReady, false, null);
            } else {
                refreshOcrState(false);
            }
            setInfoMessage(outcome.message);
            for (final ParkingSigns.Candidate sign : outcome.candidates) {
                Button candidateBtn = ui.button("填入识别结果：" + sign.label(), () -> {
                    setFields(sign.floor(), sign.zone(), sign.number(), value(note));
                    clearResults();
                    setInfoMessage("已填入识别结果，请核对楼层和车位号后保存。");
                });
                candidateBtn.setActivated(true);
                candidateBtn.setMinHeight(dp(42));
                candidateBtn.setMinimumHeight(dp(42));
                ui.add(results, candidateBtn, 6);
            }
            syncResultsVisibility();
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (floor == null) return;
        if (original != null) out.putString("original", original.encode());
        out.putBoolean("editing", editing);
        out.putBoolean("offer", promptSwitch != null && promptSwitch.isChecked());
        out.putLong("timerAt", timer.at());
        out.putInt("minutes", timer.minutes());
        out.putBoolean("captureAfterImport", captureAfterImport);
        out.putString("floor", value(floor));
        out.putString("zone", value(zone));
        out.putString("number", value(number));
        out.putString("note", value(note));
        if (pendingPhoto != null) out.putString("capture", pendingPhoto.getName());
    }

    private void setFields(String level, String block, String bay, String landmark) {
        floor.setText(level == null ? "" : level);
        zone.setText(block == null ? "" : block);
        number.setText(bay == null ? "" : bay);
        note.setText(landmark == null ? "" : landmark);
        syncFloorChipHighlights();
    }

    private String value(EditText field) {
        return field == null || field.getText() == null ? "" : field.getText().toString().trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void weighted(LinearLayout box, View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        if (box.getChildCount() > 0) params.setMarginStart(dp(8));
        box.addView(view, params);
    }

    private void weightedCompact(LinearLayout box, View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        if (box.getChildCount() > 0) params.setMarginStart(dp(6));
        box.addView(view, params);
    }
}
