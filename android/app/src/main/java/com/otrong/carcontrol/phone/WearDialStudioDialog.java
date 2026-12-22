package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Interactive phone-side studio dialog for customizing wearable dial layout, car-image mode
 * (official widget, off, built-in sedan/SUV/MPV/sport silhouettes, or custom album photo with
 * automatic studio-backdrop cutout), S/M/L typography scale, primary range metric, energy bars,
 * title/footer density, and per-brand control button ordering, visibility, and 1..4-character
 * custom short labels.
 */
final class WearDialStudioDialog {
    private enum PreviewFrame {
        ROUND("圆表"),
        SQUARE("方表"),
        RECT("手环直屏"),
        CAPSULE("胶囊屏");

        final String label;

        PreviewFrame(String label) {
            this.label = label;
        }

        static PreviewFrame defaultFor(WearDeviceMode mode) {
            if (mode == WearDeviceMode.XIAOMI_VELA) return RECT;
            return ROUND;
        }
    }

    private final Activity activity;
    private final GarageApp app;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Consumer<String> toast;
    private final Runnable onChanged;
    private final Consumer<Consumer<Uri>> imagePickerLauncher;

    private PreviewFrame previewFrame;
    private WearDialConfig.CarMode draftCarMode;
    private WearDialConfig.TextScale draftScale;
    private WearDialConfig.HeroMetric draftHeroMetric;
    private boolean draftShowBars;
    private boolean draftShowTitle;
    private boolean draftMinimalMeta;
    private String draftVehicleName;

    private byte[] draftCustomPng;
    private boolean draftClearCustomImage;
    private Bitmap draftCustomBitmap;
    private Bitmap officialPreviewBitmap;
    private boolean officialPreviewLoaded;
    private final Map<WearDialConfig.CarMode, Bitmap> silhouetteBitmaps =
            new EnumMap<>(WearDialConfig.CarMode.class);
    private boolean dialogOpen;

    private final List<CarAction> draftOrder = new ArrayList<>();
    private final Set<String> draftHidden = new LinkedHashSet<>();
    private final Map<String, String> draftLabels = new LinkedHashMap<>();
    private final Map<CarAction, BrandAdapter.Control> liveControls;

    private MiniDialPreviewView previewView;
    private final List<Button> frameButtons = new ArrayList<>(4);
    private final List<Button> scaleButtons = new ArrayList<>(3);
    private Button carModeButton;
    private TextView carModeHintView;
    private Button pickCarImageButton;
    private Button clearCarImageButton;
    private Button heroMetricButton;
    private Switch energyBarsSwitch;
    private Switch showTitleSwitch;
    private Button vehicleNameButton;
    private Switch minimalMetaSwitch;
    private ReorderableRows slotRowsView;
    private boolean syncingControls;

    private WearDialStudioDialog(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Consumer<String> toast,
            Runnable onChanged,
            Consumer<Consumer<Uri>> imagePickerLauncher) {
        this.activity = activity;
        this.app = app;
        this.dialogs = dialogs;
        this.ui = ui;
        this.toast = toast == null ? msg -> {} : toast;
        this.onChanged = onChanged == null ? () -> {} : onChanged;
        this.imagePickerLauncher = imagePickerLauncher;

        WearDialConfig.Snapshot snapshot = app.wearDialSnapshot();
        WearDialConfig.BrandProfile profile = snapshot.brandProfile();
        this.previewFrame = PreviewFrame.defaultFor(app.wearDeviceMode());
        this.draftCarMode = profile.carMode();
        if (this.draftCarMode == WearDialConfig.CarMode.CUSTOM && !hasSavedCustomImage()) {
            this.draftCarMode = WearDialConfig.CarMode.AUTO;
        }
        this.draftScale = snapshot.textScale();
        this.draftHeroMetric = profile.heroMetric();
        this.draftShowBars = profile.showEnergyBars();
        this.draftShowTitle = profile.showTitle();
        this.draftMinimalMeta = profile.minimalMeta();
        this.draftVehicleName = app.vehicleName();
        this.liveControls = app.resolveLiveControlsSnapshot();

        List<CarAction> candidates = app.wearDialCandidateActions();
        this.draftOrder.addAll(candidates);
        for (CarAction candidate : candidates) {
            if (profile.hiddenActions().contains(candidate.id)) {
                draftHidden.add(candidate.id);
            }
        }
        if (!draftOrder.isEmpty() && draftHidden.size() >= draftOrder.size()) {
            draftHidden.remove(draftOrder.get(0).id);
        }
        this.draftLabels.putAll(profile.customLabels());
    }

    static void show(
            Activity activity,
            GarageApp app,
            ThemeDialogs dialogs,
            PhoneUiKit ui,
            Consumer<String> toast,
            Runnable onChanged,
            Consumer<Consumer<Uri>> imagePickerLauncher) {
        new WearDialStudioDialog(activity, app, dialogs, ui, toast, onChanged, imagePickerLauncher).open();
    }

    private void open() {
        dialogOpen = true;
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = ui.column();
        root.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        // 1. Form-factor preview switcher + live mini-dial preview canvas
        LinearLayout frameTabs = ui.row();
        for (int i = 0; i < PreviewFrame.values().length; i++) {
            PreviewFrame frame = PreviewFrame.values()[i];
            Button tab = compactPillButton(frame.label, () -> {
                previewFrame = frame;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(36), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            frameTabs.addView(tab, lp);
            frameButtons.add(tab);
        }
        ui.add(root, frameTabs, 0);

        previewView = new MiniDialPreviewView(dialogs.context());
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(-1, ui.dp(184));
        previewParams.topMargin = ui.dp(8);
        root.addView(previewView, previewParams);

        // 2. Quick Presets
        ui.add(root, sectionHeading("一键预设"), 12);
        LinearLayout presetRow = ui.row();
        WearDialConfig.Preset[] presets = WearDialConfig.Preset.values();
        for (int i = 0; i < presets.length; i++) {
            WearDialConfig.Preset preset = presets[i];
            Button btn = compactPillButton(preset.title, () -> applyPreset(preset));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(38), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            presetRow.addView(btn, lp);
        }
        ui.add(root, presetRow, 6);

        // 3. Visual, Car Silhouette / Album Cutout, Typography & Metric Options
        ui.add(root, sectionHeading("画面与读数"), 14);

        LinearLayout carCard = settingCard();
        ui.add(carCard, ui.text("车辆图片模式", 14, PhoneUiKit.INK, true), 0);
        carModeButton = compactPillButton("", this::chooseCarMode);
        carModeButton.setTextSize(13);
        ui.add(carCard, carModeButton, 6);

        if (imagePickerLauncher != null) {
            LinearLayout carActionsRow = ui.row();
            pickCarImageButton = compactPillButton("相册选图（自动抠底）", this::requestAlbumCarImage);
            carActionsRow.addView(pickCarImageButton, new LinearLayout.LayoutParams(0, ui.dp(36), 1f));
            clearCarImageButton = compactPillButton("清除自定义图", this::clearDraftCustomImage);
            LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(-2, ui.dp(36));
            clearLp.setMarginStart(ui.dp(6));
            carActionsRow.addView(clearCarImageButton, clearLp);
            ui.add(carCard, carActionsRow, 6);
        }
        carModeHintView = ui.text("", 12, PhoneUiKit.MUTED, false);
        ui.add(carCard, carModeHintView, 6);
        ui.add(root, carCard, 6);

        LinearLayout scaleCard = settingCard();
        ui.add(scaleCard, ui.text("表盘字号档位", 14, PhoneUiKit.INK, true), 0);
        LinearLayout scaleRow = ui.row();
        WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
        for (int i = 0; i < scales.length; i++) {
            WearDialConfig.TextScale scale = scales[i];
            Button pill = compactPillButton(scale.label, () -> {
                draftScale = scale;
                refreshUiState();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(38), 1f);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            scaleRow.addView(pill, lp);
            scaleButtons.add(pill);
        }
        ui.add(scaleCard, scaleRow, 8);
        ui.add(root, scaleCard, 8);

        heroMetricButton = ui.button("", this::chooseHeroMetric);
        ui.add(root, heroMetricButton, 8);

        energyBarsSwitch = ui.styledSwitch("显示分项能源进度条");
        ui.add(root, buildSwitchCard(
                "显示分项能源进度条",
                "在主续航下方展示纯电 / 燃油分项里程与电量百分比条",
                energyBarsSwitch,
                checked -> {
                    draftShowBars = checked;
                    refreshUiState();
                }), 8);

        showTitleSwitch = ui.styledSwitch("显示顶部车辆名称");
        LinearLayout titleCard = settingCard();
        LinearLayout titleTop = ui.row();
        LinearLayout titleCopy = ui.column();
        titleCopy.addView(ui.text("显示顶部车辆名称", 14, PhoneUiKit.INK, true));
        vehicleNameButton = compactPillButton("", this::promptEditVehicleName);
        LinearLayout.LayoutParams editNameLp = new LinearLayout.LayoutParams(-2, ui.dp(32));
        editNameLp.topMargin = ui.dp(6);
        titleCopy.addView(vehicleNameButton, editNameLp);
        titleTop.addView(titleCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        showTitleSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingControls) return;
            draftShowTitle = checked;
            refreshUiState();
        });
        titleTop.addView(showTitleSwitch);
        titleCard.addView(titleTop);
        ui.add(root, titleCard, 8);

        minimalMetaSwitch = ui.styledSwitch("极简状态底栏");
        ui.add(root, buildSwitchCard(
                "极简状态底栏",
                "隐藏「已驻车」等常规提示，仅保留连接圆点与未锁/充电告警",
                minimalMetaSwitch,
                checked -> {
                    draftMinimalMeta = checked;
                    refreshUiState();
                }), 8);

        // 4. Per-Brand Control Slots (Order, Show/Hide, Short Name)
        ui.add(root, sectionHeading("车控按钮排序与短名 · " + app.brand.name), 14);
        if (app.brand.readOnly()) {
            TextView note = ui.text("当前品牌处于只读车况模式，暂不包含可点击车控槽位。", 13, PhoneUiKit.MUTED, false);
            ui.add(root, note, 6);
        } else if (draftOrder.isEmpty()) {
            TextView note = ui.text("尚未读取到小组件按钮映射，绑定并刷新" + app.brand.name + "小组件后可在此排序与改名。",
                    13, PhoneUiKit.MUTED, false);
            ui.add(root, note, 6);
        } else {
            TextView hint = ui.text("按住右侧把手拖动排序（表端最多展示前 5 项），点「改名」可设 1–4 字短名。",
                    12, PhoneUiKit.MUTED, false);
            ui.add(root, hint, 4);
            slotRowsView = new ReorderableRows(dialogs.context(), scroll, this::moveSlotRow);
            ui.add(root, slotRowsView, 6);
            rebuildSlotRows();
        }

        refreshUiState();

        var alertDialog = dialogs.builder()
                .setTitle("自定义座舱与穿戴表盘")
                .setView(scroll)
                .setNeutralButton("恢复默认", (d, w) -> {
                    app.resetWearDialConfig();
                    onChanged.run();
                    toast.accept("已恢复默认座舱与表盘设置");
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> commitChanges())
                .show();
        alertDialog.setOnDismissListener(d -> {
            dialogOpen = false;
            recyclePreviewBitmaps();
        });
    }

    private void commitChanges() {
        if (!draftVehicleName.equals(app.vehicleName())) {
            app.setVehicleName(draftVehicleName);
        }
        boolean customImageMutated = false;
        CustomCarImageStore store = app.customCarImages();
        if (store != null) {
            if (draftCustomPng != null) {
                try {
                    store.saveCustomPngBytes(app.brand.id, draftCustomPng);
                    customImageMutated = true;
                } catch (IOException error) {
                    toast.accept("保存自定义车图失败，已回退官方卡片模式");
                    if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
                        draftCarMode = WearDialConfig.CarMode.AUTO;
                    }
                }
            } else if (draftClearCustomImage) {
                if (store.clearCustomImage(app.brand.id)) {
                    customImageMutated = true;
                }
                if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
                    draftCarMode = WearDialConfig.CarMode.AUTO;
                }
            }
        }
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM && !hasSavedCustomImage()) {
            draftCarMode = WearDialConfig.CarMode.AUTO;
        }

        List<String> orderIds = new ArrayList<>(draftOrder.size());
        for (CarAction action : draftOrder) {
            orderIds.add(action.id);
        }
        WearDialConfig.BrandProfile nextProfile = new WearDialConfig.BrandProfile(
                draftCarMode,
                draftHeroMetric,
                draftShowBars,
                draftShowTitle,
                draftMinimalMeta,
                orderIds,
                draftHidden,
                draftLabels);
        app.saveWearDialConfig(draftScale, nextProfile, customImageMutated);
        onChanged.run();
        toast.accept("穿戴表盘设置已保存");
    }

    private boolean hasSavedCustomImage() {
        CustomCarImageStore store = app.customCarImages();
        return store != null && store.hasCustomImage(app.brand.id);
    }

    private boolean hasActiveCustomImage() {
        if (draftCustomPng != null) return true;
        if (draftClearCustomImage) return false;
        return hasSavedCustomImage();
    }

    private void chooseCarMode() {
        WearDialConfig.CarMode[] modes = WearDialConfig.CarMode.values();
        String[] labels = new String[modes.length];
        int selected = 0;
        boolean hasCustom = hasActiveCustomImage();
        for (int i = 0; i < modes.length; i++) {
            WearDialConfig.CarMode mode = modes[i];
            labels[i] = switch (mode) {
                case AUTO -> "自动（跟随官方卡片车图）";
                case OFF -> "关闭车图（居中大字 · 免蓝牙传图）";
                case SEDAN -> "轿车剪影（内置高清 · 秒同步）";
                case SUV -> "SUV 剪影（内置高清 · 秒同步）";
                case MPV -> "MPV 剪影（内置高清 · 秒同步）";
                case SPORT -> "轿跑剪影（内置高清 · 秒同步）";
                case CUSTOM -> hasCustom ? "自定义车图（已导入爱车照片）" : "自定义车图（从相册选择照片…）";
            };
            if (mode == draftCarMode) selected = i;
        }
        dialogs.builder()
                .setTitle("选择座舱与表盘车辆图片")
                .setSingleChoiceItems(labels, selected, (d, which) -> {
                    WearDialConfig.CarMode chosen = modes[which];
                    d.dismiss();
                    if (chosen == WearDialConfig.CarMode.CUSTOM && !hasActiveCustomImage()) {
                        requestAlbumCarImage();
                        return;
                    }
                    draftCarMode = chosen;
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void requestAlbumCarImage() {
        if (imagePickerLauncher == null) {
            toast.accept("当前入口暂不支持相册选图");
            return;
        }
        imagePickerLauncher.accept(this::handlePickedCarImageUri);
    }

    private void handlePickedCarImageUri(Uri uri) {
        if (uri == null || !dialogOpen) return;
        toast.accept("正在自动抠图与适配表盘尺寸…");
        app.ioExecutor().execute(() -> {
            CarImage.CustomImportResult imported;
            try {
                imported = CustomCarImageStore.decodeAndNormalizeUri(activity, uri);
            } catch (Exception failed) {
                imported = null;
            }
            CarImage.CustomImportResult finalResult = imported;
            activity.runOnUiThread(() -> {
                if (!dialogOpen || activity.isFinishing() || activity.isDestroyed()) return;
                if (finalResult == null || finalResult.pngBytes() == null) {
                    toast.accept("无法识别该图片，请换一张清晰的车辆照片或透明 PNG");
                    return;
                }
                Bitmap preview = BitmapFactory.decodeByteArray(
                        finalResult.pngBytes(), 0, finalResult.pngBytes().length);
                if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
                    draftCustomBitmap.recycle();
                }
                draftCustomBitmap = preview;
                draftCustomPng = finalResult.pngBytes();
                draftClearCustomImage = false;
                draftCarMode = WearDialConfig.CarMode.CUSTOM;
                refreshUiState();
                int chunks = finalResult.packaged().chunks().size();
                toast.accept(finalResult.mattedBackdrop()
                        ? ("已自动抠除背景（" + chunks + " 片），点「保存」同步到表端")
                        : ("已裁切适配表盘车图（" + chunks + " 片），点「保存」同步到表端"));
            });
        });
    }

    private void clearDraftCustomImage() {
        draftCustomPng = null;
        draftClearCustomImage = true;
        if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
            draftCustomBitmap.recycle();
        }
        draftCustomBitmap = null;
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
            draftCarMode = WearDialConfig.CarMode.AUTO;
        }
        refreshUiState();
        toast.accept("已清除自定义车图（点「保存」生效）");
    }

    private Bitmap resolvePreviewCarBitmap() {
        if (draftCarMode.disablesCarImage()) return null;
        CustomCarImageStore store = app.customCarImages();
        if (draftCarMode == WearDialConfig.CarMode.CUSTOM) {
            if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
                return draftCustomBitmap;
            }
            if (!draftClearCustomImage && store != null) {
                byte[] savedBytes = store.readCustomPngBytes(app.brand.id);
                if (savedBytes != null && savedBytes.length > 0) {
                    draftCustomBitmap = BitmapFactory.decodeByteArray(savedBytes, 0, savedBytes.length);
                    return draftCustomBitmap;
                }
            }
            return null;
        }
        if (draftCarMode.isBuiltinSilhouette() && store != null) {
            Bitmap cached = silhouetteBitmaps.get(draftCarMode);
            if (cached != null && !cached.isRecycled()) return cached;
            byte[] png = store.silhouettePngBytes(draftCarMode);
            if (png != null && png.length > 0) {
                Bitmap decoded = BitmapFactory.decodeByteArray(png, 0, png.length);
                if (decoded != null) {
                    silhouetteBitmaps.put(draftCarMode, decoded);
                    return decoded;
                }
            }
            return null;
        }
        if (!officialPreviewLoaded) {
            officialPreviewLoaded = true;
            byte[] raw = app.officialWidgetCarPngBytes();
            if (raw != null && raw.length > 0) {
                officialPreviewBitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            }
        }
        return officialPreviewBitmap != null && !officialPreviewBitmap.isRecycled()
                ? officialPreviewBitmap : null;
    }

    private void recyclePreviewBitmaps() {
        if (draftCustomBitmap != null && !draftCustomBitmap.isRecycled()) {
            draftCustomBitmap.recycle();
        }
        draftCustomBitmap = null;
        if (officialPreviewBitmap != null && !officialPreviewBitmap.isRecycled()) {
            officialPreviewBitmap.recycle();
        }
        officialPreviewBitmap = null;
        for (Bitmap bmp : silhouetteBitmaps.values()) {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
        silhouetteBitmaps.clear();
    }

    private void applyPreset(WearDialConfig.Preset preset) {
        WearDialConfig.Snapshot current = new WearDialConfig.Snapshot(
                draftScale,
                1L,
                new WearDialConfig.BrandProfile(
                        draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                        List.of(), draftHidden, draftLabels));
        WearDialConfig.Snapshot updated = current.applyPreset(preset);
        draftScale = updated.textScale();
        draftCarMode = updated.brandProfile().carMode();
        draftHeroMetric = updated.brandProfile().heroMetric();
        draftShowBars = updated.brandProfile().showEnergyBars();
        draftShowTitle = updated.brandProfile().showTitle();
        draftMinimalMeta = updated.brandProfile().minimalMeta();
        refreshUiState();
        toast.accept("已应用预设「" + preset.title + "」");
    }

    private void chooseHeroMetric() {
        WearDialConfig.HeroMetric[] metrics = WearDialConfig.HeroMetric.values();
        String[] labels = new String[metrics.length];
        int selected = 0;
        for (int i = 0; i < metrics.length; i++) {
            labels[i] = metrics[i].label;
            if (metrics[i] == draftHeroMetric) selected = i;
        }
        dialogs.builder()
                .setTitle("选择主续航优先指标")
                .setSingleChoiceItems(labels, selected, (d, which) -> {
                    draftHeroMetric = metrics[which];
                    d.dismiss();
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptEditVehicleName() {
        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        input.setHint("最多 " + GarageApp.MAX_VEHICLE_NAME_LENGTH + " 个字符");
        input.setFilters(new InputFilter[]{codePointLengthFilter(GarageApp.MAX_VEHICLE_NAME_LENGTH)});
        input.setText(draftVehicleName);
        input.setSelection(input.getText().length());
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(4));
        box.addView(input);
        dialogs.builder()
                .setTitle("自定义车辆名称")
                .setView(box)
                .setNeutralButton("恢复默认", (d, w) -> {
                    draftVehicleName = GarageApp.DEFAULT_VEHICLE_NAME;
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    draftVehicleName = GarageApp.normalizeVehicleName(input.getText().toString());
                    refreshUiState();
                })
                .show();
    }

    private void promptEditSlotLabel(CarAction action) {
        if (isUnverifiedLynkAction(action)) {
            toast.accept("请先在手机刷新领克卡片完成槽位识别后再自定义名称");
            return;
        }
        EditText input = new EditText(dialogs.context());
        dialogs.styleInput(input);
        input.setSingleLine(true);
        String defaultLabel = defaultActionLabel(action);
        input.setHint("默认：" + defaultLabel + "（最多 " + WearDialConfig.MAX_CUSTOM_LABEL_CODE_POINTS + " 字）");
        input.setFilters(new InputFilter[]{codePointLengthFilter(WearDialConfig.MAX_CUSTOM_LABEL_CODE_POINTS)});
        String existing = draftLabels.getOrDefault(action.id, "");
        input.setText(existing);
        input.setSelection(input.getText().length());

        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(4));
        box.addView(input);
        TextView tip = ui.text("留空或点「恢复默认」即跟随车辆状态自动显示（如上锁/解锁、开/关空调）。",
                12, PhoneUiKit.MUTED, false);
        ui.add(box, tip, 8);

        dialogs.builder()
                .setTitle("按钮短名 · " + defaultLabel)
                .setView(box)
                .setNeutralButton("恢复默认", (d, w) -> {
                    draftLabels.remove(action.id);
                    rebuildSlotRows();
                    refreshUiState();
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String raw = input.getText().toString();
                    String cleaned = WearDialConfig.normalizeCustomLabel(raw);
                    if (!raw.trim().isEmpty() && cleaned.isEmpty()) {
                        toast.accept("该名称为保留状态词，请换用其他 1–4 字短名");
                        return;
                    }
                    if (cleaned.isEmpty()) draftLabels.remove(action.id);
                    else draftLabels.put(action.id, cleaned);
                    rebuildSlotRows();
                    refreshUiState();
                })
                .show();
    }

    private void rebuildSlotRows() {
        if (slotRowsView == null) return;
        slotRowsView.removeAllViews();
        int visibleRank = 0;
        for (int index = 0; index < draftOrder.size(); index++) {
            CarAction action = draftOrder.get(index);
            boolean enabled = !draftHidden.contains(action.id);
            if (enabled) visibleRank++;
            boolean overLimit = enabled && visibleRank > WearDialConfig.MAX_HOME_SLOTS;

            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(50));
            row.setPaddingRelative(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(4));
            ui.bindSurface(row, PhoneUiKit.CONTROL, 12);

            CheckBox check = new CheckBox(dialogs.context());
            check.setChecked(enabled);
            String baseLabel = defaultActionLabel(action);
            String custom = draftLabels.getOrDefault(action.id, "");
            String title = custom.isEmpty() ? baseLabel : (baseLabel + " → 「" + custom + "」");
            if (overLimit) title += "（超出 5 项上限）";
            check.setText(title);
            check.setTextSize(14);
            check.setSingleLine(true);
            check.setEllipsize(TextUtils.TruncateAt.END);
            ui.themeStyles().bind(check, (view, palette) -> {
                CheckBox cb = (CheckBox) view;
                cb.setTextColor(PhoneUiKit.foreground(enabled ? PhoneUiKit.INK : PhoneUiKit.MUTED, palette));
                cb.setButtonTintList(new ColorStateList(
                        new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{PhoneUiKit.foreground(PhoneUiKit.MINT, palette),
                                PhoneUiKit.foreground(PhoneUiKit.MUTED, palette)}));
            });
            check.setOnClickListener(v -> {
                boolean wantChecked = check.isChecked();
                if (!wantChecked && enabledSlotCount() <= 1) {
                    check.setChecked(true);
                    toast.accept("请至少保留 1 个穿戴车控按钮");
                    return;
                }
                if (wantChecked) draftHidden.remove(action.id);
                else draftHidden.add(action.id);
                rebuildSlotRows();
                refreshUiState();
            });
            row.addView(check, new LinearLayout.LayoutParams(0, -2, 1f));

            Button renameBtn = compactPillButton(custom.isEmpty() ? "改名" : "改名*", () -> promptEditSlotLabel(action));
            LinearLayout.LayoutParams renameLp = new LinearLayout.LayoutParams(-2, ui.dp(34));
            renameLp.setMarginStart(ui.dp(4));
            row.addView(renameBtn, renameLp);

            ImageButton handle = ui.addHeaderIcon(row, R.drawable.ic_drag_handle,
                    "调整" + baseLabel + "顺序", () -> chooseSlotPosition(action));
            ui.themeStyles().bind(handle, (view, palette) -> view.setBackground(null));
            handle.setFocusable(true);
            slotRowsView.bindHandle(row, handle);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            if (index > 0) rowLp.topMargin = ui.dp(6);
            slotRowsView.addView(row, rowLp);
        }
    }

    private void chooseSlotPosition(CarAction action) {
        int from = draftOrder.indexOf(action);
        if (from < 0) return;
        String[] positions = new String[draftOrder.size()];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = "第 " + (i + 1) + " 位";
        }
        dialogs.builder()
                .setTitle("调整「" + defaultActionLabel(action) + "」顺序")
                .setSingleChoiceItems(positions, from, (d, to) -> {
                    moveSlotRow(from, to);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void moveSlotRow(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= draftOrder.size() || to >= draftOrder.size()) return;
        CarAction moved = draftOrder.remove(from);
        draftOrder.add(to, moved);
        rebuildSlotRows();
        refreshUiState();
    }

    private int enabledSlotCount() {
        int count = 0;
        for (CarAction action : draftOrder) {
            if (!draftHidden.contains(action.id)) count++;
        }
        return count;
    }

    private boolean isUnverifiedLynkAction(CarAction action) {
        if (action == null || !action.id.startsWith("lynk_")) return false;
        BrandAdapter.Control ctrl = liveControls.get(action);
        if (ctrl == null || "unknown".equals(ctrl.slotState())) return true;
        String slotLabel = ctrl.slotLabel().trim();
        return slotLabel.isEmpty() || "待验证".equals(slotLabel) || slotLabel.matches("功能[1-4]");
    }

    private String defaultActionLabel(CarAction action) {
        BrandAdapter.Control ctrl = liveControls.get(action);
        if (ctrl != null && !ctrl.slotLabel().trim().isEmpty()) {
            return ctrl.slotLabel().trim();
        }
        return switch (action) {
            case WINDOW_VENT -> "窗微开";
            case WINDOW_OPEN -> "窗全开";
            case HEAT -> "快升温";
            case COOL -> "快降温";
            case SENTRY -> "哨兵";
            default -> action.label;
        };
    }

    private String describeCarModeHint() {
        return switch (draftCarMode) {
            case OFF -> "已关闭车图，表端切换居中大数字仪表布局并免除蓝牙车图分片传输。";
            case SEDAN, SUV, MPV, SPORT ->
                    "内置高清" + draftCarMode.label + "（仅 5–6 片秒同步），无车图品牌与蓝河表端均可直接展示。";
            case CUSTOM -> "已启用「" + app.brand.name + "」专属相册车图，支持透明 PNG 与纯色底官图自动抠底（蓝河 BLE 表端仅支持内置剪影）。";
            case AUTO -> "自动提取官方小组件车辆图；若当前品牌卡片无车图，可切换内置剪影或从相册导入爱车图。";
        };
    }

    private void refreshUiState() {
        syncingControls = true;
        try {
            PreviewFrame[] frames = PreviewFrame.values();
            for (int i = 0; i < frameButtons.size() && i < frames.length; i++) {
                frameButtons.get(i).setActivated(frames[i] == previewFrame);
            }
            WearDialConfig.TextScale[] scales = WearDialConfig.TextScale.values();
            for (int i = 0; i < scaleButtons.size() && i < scales.length; i++) {
                scaleButtons.get(i).setActivated(scales[i] == draftScale);
            }
            if (carModeButton != null) {
                carModeButton.setText("当前模式 · " + draftCarMode.label + "（点此切换）");
                carModeButton.setActivated(draftCarMode != WearDialConfig.CarMode.AUTO);
            }
            if (pickCarImageButton != null) {
                pickCarImageButton.setText(draftCarMode == WearDialConfig.CarMode.CUSTOM
                        ? "更换相册车图" : "相册选图（自动抠底）");
                pickCarImageButton.setActivated(draftCarMode == WearDialConfig.CarMode.CUSTOM);
            }
            if (clearCarImageButton != null) {
                clearCarImageButton.setVisibility(hasActiveCustomImage() ? View.VISIBLE : View.GONE);
            }
            if (carModeHintView != null) {
                carModeHintView.setText(describeCarModeHint());
            }
            if (heroMetricButton != null) {
                heroMetricButton.setText("主续航优先指标 · " + draftHeroMetric.label);
            }
            if (energyBarsSwitch != null) {
                energyBarsSwitch.setChecked(draftShowBars);
            }
            if (showTitleSwitch != null) {
                showTitleSwitch.setChecked(draftShowTitle);
            }
            if (vehicleNameButton != null) {
                vehicleNameButton.setText("当前车名：「" + draftVehicleName + "」· 点此修改");
            }
            if (minimalMetaSwitch != null) {
                minimalMetaSwitch.setChecked(draftMinimalMeta);
            }
            if (previewView != null) {
                previewView.invalidate();
            }
        } finally {
            syncingControls = false;
        }
    }

    private TextView sectionHeading(String title) {
        return ui.text(title, 13, PhoneUiKit.MINT, true);
    }

    private LinearLayout settingCard() {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(13), ui.dp(10), ui.dp(13), ui.dp(10));
        ui.bindSurface(card, PhoneUiKit.CONTROL, 12);
        return card;
    }

    private LinearLayout buildSwitchCard(
            String title,
            String subtitle,
            Switch toggle,
            Consumer<Boolean> onToggle) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(13), ui.dp(10), ui.dp(12), ui.dp(10));
        ui.bindSurface(row, PhoneUiKit.CONTROL, 12);
        LinearLayout copy = ui.column();
        copy.addView(ui.text(title, 14, PhoneUiKit.INK, true));
        TextView sub = ui.text(subtitle, 12, PhoneUiKit.MUTED, false);
        ui.add(copy, sub, 2);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
        toggle.setOnCheckedChangeListener((btn, checked) -> {
            if (syncingControls) return;
            onToggle.accept(checked);
        });
        row.addView(toggle);
        row.setOnClickListener(v -> toggle.toggle());
        return row;
    }

    private Button compactPillButton(String text, Runnable onClick) {
        Button button = ui.button(text, onClick);
        button.setTextSize(12);
        button.setMinHeight(ui.dp(34));
        button.setMinimumHeight(ui.dp(34));
        button.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        return button;
    }

    private static InputFilter codePointLengthFilter(int maxCodePoints) {
        return (source, start, end, dest, dstart, dend) -> {
            if (start == end) return null;
            int retained = Character.codePointCount(dest, 0, dstart)
                    + Character.codePointCount(dest, dend, dest.length());
            int available = maxCodePoints - retained;
            if (available <= 0) return "";
            if (Character.codePointCount(source, start, end) <= available) return null;
            return source.subSequence(start, Character.offsetByCodePoints(source, start, available));
        };
    }

    private List<String> previewButtonLabels() {
        List<String> list = new ArrayList<>(WearDialConfig.MAX_HOME_SLOTS);
        for (CarAction action : draftOrder) {
            if (draftHidden.contains(action.id)) continue;
            String custom = draftLabels.get(action.id);
            list.add(custom != null && !custom.isEmpty() ? custom : defaultActionLabel(action));
            if (list.size() >= WearDialConfig.MAX_HOME_SLOTS) break;
        }
        if (list.isEmpty()) {
            list.addAll(List.of("车锁", "空调", "窗微开", "后备箱"));
        }
        return list;
    }

    private PreviewReading computePreviewReading() {
        VehicleStatus live = app.currentVehicleReading();
        boolean hasLive = live != null && (live.updatedAt() > 0
                || live.totalKm() != null || live.electricKm() != null
                || live.fuelKm() != null || live.electricPercent() != null);
        JSONObject rawJson;
        try {
            if (hasLive) {
                rawJson = live.json();
            } else {
                rawJson = new JSONObject()
                        .put("totalKm", 520)
                        .put("electricKm", 145)
                        .put("electricPercent", 82)
                        .put("fuelKm", 375)
                        .put("fuelPercent", 64)
                        .put("motion", "已驻车")
                        .put("updatedAt", 1L);
            }
            WearDialConfig.BrandProfile draftProfile = new WearDialConfig.BrandProfile(
                    draftCarMode, draftHeroMetric, draftShowBars, draftShowTitle, draftMinimalMeta,
                    List.of(), Set.of(), Map.of());
            JSONObject compiled = WearDialConfig.compileVehicleJson(rawJson, draftProfile);
            String heroNum;
            String heroUnit;
            if (draftHeroMetric == WearDialConfig.HeroMetric.ELEC_PCT
                    && rawJson.has("electricPercent") && !rawJson.isNull("electricPercent")) {
                heroNum = String.valueOf(rawJson.optInt("electricPercent"));
                heroUnit = "%";
            } else if (compiled.has("totalKm") && !compiled.isNull("totalKm")) {
                heroNum = String.valueOf(compiled.optInt("totalKm"));
                heroUnit = " km";
            } else if (compiled.has("electricKm") && !compiled.isNull("electricKm")) {
                heroNum = String.valueOf(compiled.optInt("electricKm"));
                heroUnit = " km";
            } else if (compiled.has("electricPercent") && !compiled.isNull("electricPercent")) {
                heroNum = String.valueOf(compiled.optInt("electricPercent"));
                heroUnit = "%";
            } else {
                heroNum = "520";
                heroUnit = " km";
            }
            String evText = "";
            int evPct = 0;
            String fuelText = "";
            int fuelPct = 0;
            if (draftShowBars) {
                if (rawJson.has("electricKm") && !rawJson.isNull("electricKm")) {
                    evText = rawJson.optInt("electricKm") + " km";
                } else if (rawJson.has("electricPercent") && !rawJson.isNull("electricPercent")) {
                    evText = rawJson.optInt("electricPercent") + "%";
                }
                evPct = rawJson.optInt("electricPercent", evText.isEmpty() ? 0 : 80);
                if (rawJson.has("fuelKm") && !rawJson.isNull("fuelKm")) {
                    fuelText = rawJson.optInt("fuelKm") + " km";
                } else if (rawJson.has("fuelPercent") && !rawJson.isNull("fuelPercent")) {
                    fuelText = rawJson.optInt("fuelPercent") + "%";
                }
                fuelPct = rawJson.optInt("fuelPercent", fuelText.isEmpty() ? 0 : 60);
            }
            String motion = compiled.optString("motion", "").trim();
            return new PreviewReading(heroNum, heroUnit, evText, evPct, fuelText, fuelPct, motion);
        } catch (JSONException fallback) {
            return new PreviewReading("520", " km", draftShowBars ? "145 km" : "", 82,
                    draftShowBars ? "375 km" : "", 64, draftMinimalMeta ? "" : "已驻车");
        }
    }

    private record PreviewReading(
            String heroNum,
            String heroUnit,
            String evText,
            int evPct,
            String fuelText,
            int fuelPct,
            String motion) {}

    private final class MiniDialPreviewView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path carPath = new Path();

        MiniDialPreviewView(Context context) {
            super(context);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = getResources().getDisplayMetrics().density;

            ThemeStyles.Palette palette = dialogs.palette();
            boolean dayBackdrop = palette == ThemeStyles.DAY;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dayBackdrop ? 0xffe6eef5 : 0xff111a24);
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, 16 * d, 16 * d, paint);

            // Watch hardware bezel dimensions by form factor
            float bezelW;
            float bezelH;
            float bezelRadius;
            switch (previewFrame) {
                case ROUND -> {
                    bezelH = h - 16 * d;
                    bezelW = bezelH;
                    bezelRadius = bezelH / 2f;
                }
                case SQUARE -> {
                    bezelH = h - 16 * d;
                    bezelW = bezelH * 0.92f;
                    bezelRadius = 28 * d;
                }
                case RECT -> {
                    bezelH = h - 14 * d;
                    bezelW = bezelH * 0.68f;
                    bezelRadius = 22 * d;
                }
                case CAPSULE -> {
                    bezelH = h - 12 * d;
                    bezelW = bezelH * 0.46f;
                    bezelRadius = bezelW / 2f;
                }
                default -> {
                    bezelH = h - 16 * d;
                    bezelW = bezelH;
                    bezelRadius = bezelH / 2f;
                }
            }

            float left = (w - bezelW) / 2f;
            float top = (h - bezelH) / 2f;
            float right = left + bezelW;
            float bottom = top + bezelH;
            float cx = (left + right) / 2f;

            // Bezel outer stroke + watch screen fill
            rect.set(left, top, right, bottom);
            paint.setColor(0xff0b1320);
            canvas.drawRoundRect(rect, bezelRadius, bezelRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f * d);
            paint.setColor(0xff38506b);
            canvas.drawRoundRect(rect, bezelRadius, bezelRadius, paint);
            paint.setStyle(Paint.Style.FILL);

            PreviewReading reading = computePreviewReading();
            boolean showCar = !draftCarMode.disablesCarImage();
            boolean capsule = previewFrame == PreviewFrame.CAPSULE;
            float scale = draftScale.factor;

            float cursorY = top + (previewFrame == PreviewFrame.ROUND ? 18 * d : 13 * d);

            // 1. Optional Vehicle Title
            if (draftShowTitle) {
                textPaint.setColor(0xffe6f0fa);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                textPaint.setTextSize((capsule ? 8.5f : 10f) * d * scale);
                textPaint.setTextAlign(Paint.Align.CENTER);
                String title = draftVehicleName.length() > 7 && capsule
                        ? draftVehicleName.substring(0, 6) + "…" : draftVehicleName;
                canvas.drawText(title, cx, cursorY + 8 * d, textPaint);
                cursorY += (capsule ? 13f : 15f) * d;
            } else {
                cursorY += 4 * d;
            }

            // 2. Hero Numeral
            float baseHeroDp = showCar ? (capsule ? 17f : 22f) : (capsule ? 21f : 28f);
            textPaint.setColor(Color.WHITE);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            textPaint.setTextSize(baseHeroDp * d * scale);
            textPaint.setTextAlign(Paint.Align.CENTER);
            String heroFull = reading.heroNum() + reading.heroUnit();
            float heroBaseline = cursorY + baseHeroDp * 0.88f * d * scale;
            canvas.drawText(heroFull, cx, heroBaseline, textPaint);
            cursorY = heroBaseline + 5 * d;

            // 3. Optional Energy Bars
            if (draftShowBars && (!reading.evText().isEmpty() || !reading.fuelText().isEmpty())) {
                boolean dual = !reading.evText().isEmpty() && !reading.fuelText().isEmpty() && !capsule;
                float barTotalW = bezelW - (previewFrame == PreviewFrame.ROUND ? 36 * d : 20 * d);
                if (dual) {
                    float eachW = (barTotalW - 6 * d) / 2f;
                    drawMiniBar(canvas, cx - 3 * d - eachW, cursorY, eachW, reading.evPct(), 0xff6fe7a5, d);
                    drawMiniBar(canvas, cx + 3 * d, cursorY, eachW, reading.fuelPct(), 0xff74b7ff, d);
                } else {
                    int pct = !reading.evText().isEmpty() ? reading.evPct() : reading.fuelPct();
                    int color = !reading.evText().isEmpty() ? 0xff6fe7a5 : 0xff74b7ff;
                    drawMiniBar(canvas, cx - barTotalW / 2f, cursorY, barTotalW, pct, color, d);
                }
                cursorY += 9 * d;
            }

            // 4. Optional Car Bitmap (Built-in Silhouette / Custom Cutout / Official Widget) or Fallback Vector
            float footerTop = bottom - (capsule ? 38 * d : 44 * d);
            if (showCar && footerTop - cursorY >= 20 * d) {
                float carW = Math.min(bezelW * 0.72f, 92 * d);
                float carH = Math.min(footerTop - cursorY - 3 * d, 30 * d);
                float carX = cx - carW / 2f;
                float carY = cursorY + (footerTop - cursorY - carH) / 2f;
                Bitmap bmp = resolvePreviewCarBitmap();
                if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
                    float fit = Math.min(carW / bmp.getWidth(), carH / bmp.getHeight());
                    float dw = bmp.getWidth() * fit;
                    float dh = bmp.getHeight() * fit;
                    rect.set(cx - dw / 2f, carY + (carH - dh) / 2f, cx + dw / 2f, carY + (carH + dh) / 2f);
                    canvas.drawBitmap(bmp, null, rect, bitmapPaint);
                } else {
                    drawCarSilhouette(canvas, carX, carY, carW, Math.min(carH, 24 * d), d);
                }
            }

            // 5. Mini Control Buttons Grid
            List<String> btns = previewButtonLabels();
            int shownBtns = capsule ? Math.min(2, btns.size()) : Math.min(4, btns.size());
            float gridPad = previewFrame == PreviewFrame.ROUND ? 22 * d : 10 * d;
            float gridW = bezelW - gridPad * 2;
            float btnH = capsule ? 13 * d : 15 * d;
            float gridTop = bottom - (previewFrame == PreviewFrame.ROUND ? 27 * d : 23 * d)
                    - (shownBtns > 2 && !capsule ? (btnH + 3 * d) * 0.55f : 0);
            if (capsule) {
                for (int i = 0; i < shownBtns; i++) {
                    rect.set(left + gridPad, gridTop + i * (btnH + 2.5f * d), right - gridPad,
                            gridTop + i * (btnH + 2.5f * d) + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0, scale, d);
                }
            } else {
                int cols = shownBtns == 3 ? 3 : 2;
                float gap = 3.5f * d;
                int rows = (shownBtns + cols - 1) / cols;
                float startY = bottom - (previewFrame == PreviewFrame.ROUND ? 15 * d : 10 * d)
                        - rows * btnH - (rows - 1) * gap;
                for (int i = 0; i < shownBtns; i++) {
                    int rIdx = i / cols;
                    int cIdx = i % cols;
                    float cellW = (gridW - gap * (cols - 1)) / cols;
                    float bx = left + gridPad + cIdx * (cellW + gap);
                    float by = startY + rIdx * (btnH + gap);
                    rect.set(bx, by, bx + cellW, by + btnH);
                    drawMiniButton(canvas, rect, btns.get(i), i == 0, scale, d);
                }
            }

            // 6. Status dot / minimal meta indicator
            float statusY = top + (previewFrame == PreviewFrame.ROUND ? 11 * d : 8 * d);
            paint.setColor(0xff9ae8ce);
            canvas.drawCircle(cx - (draftMinimalMeta || reading.motion().isEmpty() ? 0 : 14 * d),
                    statusY, 2.2f * d, paint);
            if (!draftMinimalMeta && !reading.motion().isEmpty() && !capsule) {
                textPaint.setColor(0xff9fb4c9);
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setTextSize(7.5f * d);
                textPaint.setTextAlign(Paint.Align.LEFT);
                String shortMotion = reading.motion().length() > 4
                        ? reading.motion().substring(0, 4) : reading.motion();
                canvas.drawText(shortMotion, cx - 9 * d, statusY + 2.6f * d, textPaint);
            }
        }

        private void drawMiniBar(Canvas canvas, float x, float y, float width, int pct, int fillColor, float d) {
            rect.set(x, y, x + width, y + 3.5f * d);
            paint.setColor(0x45d3deeb);
            canvas.drawRoundRect(rect, 2 * d, 2 * d, paint);
            float filled = width * Math.max(0.08f, Math.min(1f, pct / 100f));
            rect.set(x, y, x + filled, y + 3.5f * d);
            paint.setColor(fillColor);
            canvas.drawRoundRect(rect, 2 * d, 2 * d, paint);
        }

        private void drawCarSilhouette(Canvas canvas, float x, float y, float w, float h, float d) {
            carPath.reset();
            float base = y + h * 0.78f;
            carPath.moveTo(x + w * 0.06f, base);
            carPath.lineTo(x + w * 0.12f, y + h * 0.48f);
            carPath.lineTo(x + w * 0.30f, y + h * 0.44f);
            carPath.lineTo(x + w * 0.44f, y + h * 0.16f);
            carPath.lineTo(x + w * 0.72f, y + h * 0.16f);
            carPath.lineTo(x + w * 0.88f, y + h * 0.44f);
            carPath.lineTo(x + w * 0.95f, y + h * 0.56f);
            carPath.lineTo(x + w * 0.94f, base);
            carPath.close();
            paint.setColor(0x448ab8e6);
            canvas.drawPath(carPath, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.4f * d);
            paint.setColor(0xccbcd8f5);
            canvas.drawPath(carPath, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffe6f0fa);
            canvas.drawCircle(x + w * 0.24f, base, h * 0.17f, paint);
            canvas.drawCircle(x + w * 0.78f, base, h * 0.17f, paint);
        }

        private void drawMiniButton(Canvas canvas, RectF bounds, String label, boolean active, float scale, float d) {
            paint.setColor(active ? 0xaa1d5fd6 : 0xb81d2c43);
            canvas.drawRoundRect(bounds, 5 * d, 5 * d, paint);
            textPaint.setColor(0xfff2f7fc);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            textPaint.setTextSize(Math.min(9.5f * d, 7.6f * d * scale));
            textPaint.setTextAlign(Paint.Align.CENTER);
            String shortText = label.codePointCount(0, label.length()) > 4
                    ? label.substring(0, label.offsetByCodePoints(0, 4)) : label;
            canvas.drawText(shortText, bounds.centerX(), bounds.centerY() + 2.8f * d, textPaint);
        }
    }
}
