package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ParkingActivity extends Activity {
    private static final int CAPTURE = 321, NOTIFY = 322, IMPORT_OCR_PACK = 323;
    private static final int MUTED = 0xffadbed3, SURFACE = 0xff17283e, ACCENT = 0xff96ccff;
    private static final int[] MINUTES = {0, 30, 60, 120};
    private GarageApp app;
    private String owner;
    private ParkingCard original;
    private LinearLayout content, results, engineSetupRow;
    private EditText floor, zone, number, note;
    private TextView info;
    private CheckBox prompt;
    private Button timer, camera, quarkDownload, localImport, engineManage, save;
    private File pendingPhoto;
    private int minutes;
    private boolean editing;
    private boolean downloading;
    private boolean importing;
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
        original = state == null ? ParkingCard.read(this, owner) : ParkingCard.decode(state.getString("original"));
        editing = state == null ? original != null : state.getBoolean("editing");
        minutes = state == null ? (original == null ? 0 : -1) : state.getInt("minutes");
        captureAfterImport = state != null && state.getBoolean("captureAfterImport", false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xff09101e);
        content = column();
        content.setPadding(dp(21), dp(20), dp(21), dp(30));
        scroll.addView(content);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((v, insets) -> {
                var bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(bounds.left, bounds.top, bounds.right, bounds.bottom);
                return insets;
            });
        }
        setContentView(scroll);
        add(text("停车记忆卡", 25, Color.WHITE, true), 0);
        add(text(app.vehicleName(), 15, ACCENT, true), 3);
        if (original != null) {
            TextView previous = text(original.description() + "\n" + original.time() + " 停车 · 已停 "
                    + original.elapsed(System.currentTimeMillis()), 17, Color.WHITE, true);
            previous.setPadding(dp(14), dp(13), dp(14), dp(13));
            previous.setBackground(round(SURFACE));
            add(previous, 15);
        }
        camera = button("", this::onCameraClicked);
        add(camera, 18);

        engineSetupRow = row();
        quarkDownload = compactButton("夸克网盘获取", this::openQuarkOcrShare);
        localImport = compactButton("本地导入引擎", () -> openLocalOcrPackPicker(false));
        weighted(engineSetupRow, quarkDownload);
        weighted(engineSetupRow, localImport);
        add(engineSetupRow, 6);

        engineManage = compactButton("", this::showInstalledEngineMenu);
        add(engineManage, 6);
        info = text("", 13, MUTED, false);
        add(info, 7);
        refreshOcrState(true);
        results = column();
        add(results, 4);
        LinearLayout inputs = row();
        floor = field(inputs, "楼层", "B2", 5);
        zone = field(inputs, "分区", "C", 4);
        number = field(inputs, "车位号", "058", 8);
        add(inputs, 13);
        LinearLayout floors = row();
        for (String f : new String[]{"B1", "B2", "B3", "B4"}) {
            weighted(floors, button(f, () -> floor.setText(f)));
        }
        add(floors, 7);
        LinearLayout landmarks = row();
        note = field(landmarks, "地标或备注", "例如 3 号电梯旁", 18);
        add(landmarks, 13);
        timer = button("", this::chooseTime);
        updateTimer();
        add(timer, 16);
        prompt = new CheckBox(this);
        prompt.setText("跟随离车提醒，提示我记车位");
        prompt.setTextColor(Color.WHITE);
        prompt.setChecked(ParkingCard.prefs(this).getBoolean("offer." + owner, false));
        add(prompt, 8);
        add(text("需要已开启本车离车提醒。只发通知，不自动记录。定时提醒从保存时开始，可能受系统省电影响。", 12, MUTED, false), 0);
        save = button("", () -> {
            if (Build.VERSION.SDK_INT >= 33 && (minutes > 0 || prompt.isChecked())
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
            } else persist();
        });
        save.setBackground(round(0xff235fa4));
        add(save, 17);
        if (original != null) {
            add(button("记录一次新停车", () -> {
                editing = false;
                minutes = 0;
                setFields("", "", "", "");
                updateTimer();
                updateSave();
                info.setText("保存后会替换上一次停车记录，返回可取消。");
            }), 8);
            add(button("清除本车车位", () -> new AlertDialog.Builder(this).setTitle("清除停车记录？")
                    .setMessage("停车计时将取消。手表在下一次收到本车车况后清除记录。")
                    .setNegativeButton("取消", null).setPositiveButton("清除", (d, w) -> {
                        if (validOwner()) finishWith(null);
                    }).show()), 8);
        }
        add(button("取消", this::finish), 8);
        add(text("保存后，下次同步会把车位、时间和备注发给已连接的腕端。照片仅用于本机识别。", 12, MUTED, false), 9);
        if (state != null) {
            setFields(state.getString("floor"), state.getString("zone"), state.getString("number"), state.getString("note"));
            prompt.setChecked(state.getBoolean("offer"));
            String name = state.getString("capture");
            if (name != null) pendingPhoto = new File(ParkingPhoto.directory(this), new File(name).getName());
        } else if (original != null) {
            setFields(original.floor(), original.zone(), original.number(), original.note());
        }
        updateSave();
    }

    @Override protected void onDestroy() {
        if (activeCancel != null) {
            activeCancel.set(true);
        }
        super.onDestroy();
    }

    private void refreshOcrState(boolean resetInfo) {
        if (downloading) {
            camera.setEnabled(true);
            camera.setText("取消下载离线识别引擎");
            engineSetupRow.setVisibility(View.GONE);
            engineManage.setVisibility(View.GONE);
            return;
        }
        if (importing) {
            camera.setEnabled(false);
            camera.setText("正在验签并导入引擎…");
            engineSetupRow.setVisibility(View.GONE);
            engineManage.setVisibility(View.GONE);
            return;
        }
        camera.setEnabled(true);
        List<ParkingOcrEngine.InstalledPack> allPacks = ParkingOcrEngine.listInstalled(this);
        if (ParkingOcrEngine.isReady(this)) {
            camera.setText("拍照识别车位");
            engineSetupRow.setVisibility(View.GONE);
            ParkingOcrEngine.InstalledPack active = ParkingOcrEngine.readInstalled(this);
            if (active != null) {
                long totalBytes = ParkingOcrEngine.totalInstalledBytes(allPacks);
                if (allPacks.size() > 1) {
                    engineManage.setText("离线识别引擎 v" + active.version
                            + "（共 " + allPacks.size() + " 个版本 · 约 "
                            + ParkingOcrEngine.formatSizeMb(totalBytes) + "） · 切换 / 管理");
                } else {
                    engineManage.setText("离线识别引擎 v" + active.version
                            + "（约 " + ParkingOcrEngine.formatSizeMb(active.installedBytes) + "） · 版本管理 / 清理");
                }
                engineManage.setVisibility(View.VISIBLE);
            } else {
                engineManage.setVisibility(View.GONE);
            }
            if (resetInfo) {
                info.setText("对准车位柱上的楼层、分区和编号。识别后请核对再保存。");
            }
        } else {
            camera.setText("拍照识别车位（首次需准备离线引擎）");
            boolean arm64 = ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS);
            engineSetupRow.setVisibility(arm64 ? View.VISIBLE : View.GONE);
            if (!allPacks.isEmpty()) {
                engineManage.setText("管理已安装的离线识别引擎（共 " + allPacks.size() + " 个版本）");
                engineManage.setVisibility(View.VISIBLE);
            } else {
                engineManage.setVisibility(View.GONE);
            }
            if (resetInfo) {
                info.setText("首次拍照识别可在线下载或从夸克网盘下载 .ocrpack 手动导入（无需谷歌服务，纯本机识别）；也可直接手动输入。");
            }
        }
    }

    private void onCameraClicked() {
        if (!validOwner() || importing) return;
        if (downloading) {
            if (activeCancel != null) {
                activeCancel.set(true);
            }
            info.setText("正在取消下载…");
            return;
        }
        if (ParkingOcrEngine.isReady(this)) {
            launchCamera();
            return;
        }
        if (!ParkingOcrEngine.supportsArm64(Build.SUPPORTED_ABIS)) {
            info.setText("当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
            focusManualInput();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("准备离线车位识别引擎")
                .setMessage("为保持主安装包轻巧（约 4 MB），车位拍照识别采用按需加载的离线引擎包（无需谷歌服务，照片仅在本机识别后即删）：\n\n"
                        + "• 在线直连下载：联网一键获取并自动打开相机；\n"
                        + "• 网盘手动导入：也可从夸克网盘下载官方签名 .ocrpack 后选择本地文件导入；\n"
                        + "• 若地库信号不佳，可直接手动填写车位号。")
                .setNegativeButton("手动填写", (d, w) -> focusManualInput())
                .setNeutralButton("本地导入 .ocrpack", (d, w) -> openLocalOcrPackPicker(true))
                .setPositiveButton("在线下载并拍照", (d, w) -> startEngineDownloadAndCapture())
                .show();
    }

    private void openQuarkOcrShare() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BrandCatalog.QUARK_SHARE_URL)));
            info.setText("从夸克网盘保存官方 .ocrpack 引擎包到手机后，返回点击「本地导入引擎」即可。");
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
            info.setText("当前设备架构不支持离线识别引擎（需 64 位 arm64-v8a），请手动输入车位号。");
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
        results.removeAllViews();
        importing = true;
        refreshOcrState(false);
        info.setText("正在校验官方数字签名并导入离线识别引擎包…");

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
                        info.setText("离线识别引擎已导入就绪，正在启动相机…");
                        launchCamera();
                    } else {
                        info.setText("离线识别引擎 v" + verified.version + " 已激活，旧版本可随时在引擎管理中切换或清理。");
                    }
                });
            } catch (Throwable failure) {
                runOnUiThread(() -> {
                    importing = false;
                    if (isDestroyed() || isFinishing()) return;
                    refreshOcrState(false);
                    String message = ParkingOcrEngine.describeFailure(failure);
                    info.setText(message);
                    toast(message);
                });
            }
        });
    }

    private void startEngineDownloadAndCapture() {
        if (downloading || importing || !validOwner()) return;
        results.removeAllViews();
        final AtomicBoolean cancelToken = new AtomicBoolean(false);
        activeCancel = cancelToken;
        downloading = true;
        refreshOcrState(false);
        info.setText("正在连接官方镜像获取离线识别引擎…");

        final Context appContext = getApplicationContext();
        ParkingPhoto.executor().execute(() -> {
            try {
                ParkingOcrEngine.downloadAndInstall(appContext, (stageText, percent, downloaded, total) ->
                        runOnUiThread(() -> {
                            if (!isDestroyed() && !isFinishing() && activeCancel == cancelToken) {
                                info.setText(stageText);
                            }
                        }), cancelToken);
                runOnUiThread(() -> {
                    if (activeCancel != cancelToken) return;
                    activeCancel = null;
                    downloading = false;
                    if (isDestroyed() || isFinishing() || !validOwner()) return;
                    refreshOcrState(false);
                    info.setText("离线识别引擎已就绪，正在启动相机…");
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
                    info.setText(message);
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
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("手动填写车位", (d, w) -> focusManualInput())
                .setNeutralButton("夸克网盘获取", (d, w) -> openQuarkOcrShare())
                .setPositiveButton("本地导入 .ocrpack", (d, w) -> openLocalOcrPackPicker(true))
                .show();
    }

    private void showInstalledEngineMenu() {
        final List<ParkingOcrEngine.InstalledPack> packs = ParkingOcrEngine.listInstalled(this);
        if (packs.isEmpty()) {
            refreshOcrState(true);
            return;
        }
        final ParkingOcrEngine.InstalledPack active = ParkingOcrEngine.readInstalled(this);
        long totalBytes = ParkingOcrEngine.totalInstalledBytes(packs);

        String[] items = new String[packs.size()];
        for (int i = 0; i < packs.size(); i++) {
            ParkingOcrEngine.InstalledPack pack = packs.get(i);
            boolean isActive = pack.sameSlot(active);
            String sizeLabel = ParkingOcrEngine.formatSizeMb(pack.installedBytes);
            items[i] = isActive
                    ? ("✓ v" + pack.version + " · 当前使用（" + pack.engineId + " · " + sizeLabel + "）")
                    : ("   v" + pack.version + " · 点击切换或删除（" + pack.engineId + " · " + sizeLabel + "）");
        }

        new AlertDialog.Builder(this)
                .setTitle("离线识别引擎（共 " + packs.size() + " 个版本 · "
                        + ParkingOcrEngine.formatSizeMb(totalBytes) + "）")
                .setItems(items, (d, which) -> {
                    if (which >= 0 && which < packs.size()) {
                        ParkingOcrEngine.InstalledPack chosen = packs.get(which);
                        showVersionActionDialog(chosen, chosen.sameSlot(active), packs.size());
                    }
                })
                .setNegativeButton("一键清理缓存", (d, w) -> {
                    long freed = ParkingOcrEngine.clearCache(this);
                    results.removeAllViews();
                    refreshOcrState(true);
                    toast("已清理全部离线识别引擎缓存（释放 " + ParkingOcrEngine.formatSizeMb(freed) + "）");
                })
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

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("引擎版本 v" + target.version + (isActive ? "（当前激活）" : ""))
                .setMessage("引擎标识：" + target.engineId + "（" + target.abi + "）\n"
                        + "本机占用：约 " + ParkingOcrEngine.formatSizeMb(target.installedBytes) + "\n"
                        + "包摘要前 12 位：" + shortSha + "\n\n"
                        + statusHint)
                .setNegativeButton("删除此版本", (d, w) -> {
                    long freed = ParkingOcrEngine.deleteVersion(this, target.engineId, target.version);
                    results.removeAllViews();
                    ParkingOcrEngine.InstalledPack fallback = ParkingOcrEngine.readInstalled(this);
                    refreshOcrState(fallback == null);
                    String freedLabel = ParkingOcrEngine.formatSizeMb(freed);
                    if (fallback != null && isActive) {
                        String msg = "已删除 v" + target.version + "（释放 " + freedLabel
                                + "），已自动切换至 v" + fallback.version;
                        info.setText(msg + "。");
                        toast(msg);
                    } else {
                        toast("已删除离线识别引擎 v" + target.version + "（释放 " + freedLabel + "）");
                    }
                })
                .setNeutralButton("返回列表", (d, w) -> showInstalledEngineMenu());

        if (!isActive) {
            builder.setPositiveButton("切换为此版本", (d, w) -> {
                try {
                    ParkingOcrEngine.InstalledPack switched =
                            ParkingOcrEngine.setActiveVersion(this, target.engineId, target.version);
                    results.removeAllViews();
                    refreshOcrState(false);
                    info.setText("已切换至离线识别引擎 v" + switched.version + "，点击上方「拍照识别车位」即可使用。");
                    toast("已切换至离线识别引擎 v" + switched.version);
                } catch (ParkingOcrEngine.OcrEngineException err) {
                    refreshOcrState(false);
                    String message = ParkingOcrEngine.describeFailure(err);
                    info.setText(message);
                    toast(message);
                }
            });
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
        save.setText(editing ? "保存修改 · 保留原停车时间" : "保存车位并开始计时");
    }

    private void chooseTime() {
        new AlertDialog.Builder(this).setTitle("从现在起提醒我")
                .setItems(new String[]{"不提醒", "30 分钟后", "1 小时后", "2 小时后"}, (dialog, which) -> {
                    minutes = MINUTES[which];
                    updateTimer();
                }).show();
    }

    private void updateTimer() {
        long now = System.currentTimeMillis();
        String delay = minutes > 0 ? minutes + " 分钟后"
                : minutes < 0 && original != null && original.remindAt() > now
                ? "约 " + ((original.remindAt() - now + 59999) / 60000) + " 分钟后" : "关闭";
        timer.setText("停车提醒　" + delay + "  ›");
    }

    private boolean validOwner() {
        if (ParkingCard.canEdit(owner, app.activeVehicleId(), original, ParkingCard.read(this, owner))) return true;
        toast("座驾或停车记录已变化，请重新打开");
        finish();
        return false;
    }

    private void persist() {
        if (!validOwner()) return;
        long now = System.currentTimeMillis();
        long at = editing ? original.parkedAt() : now;
        long reminder = minutes < 0 && original != null ? Math.max(0L, original.remindAt())
                : minutes > 0 ? now + minutes * 60000L : 0L;
        try {
            ParkingCard card = new ParkingCard(value(floor), value(zone), value(number), value(note),
                    at, reminder > now ? reminder : 0L);
            ParkingCard.prefs(this).edit().putBoolean("offer." + owner, prompt.isChecked()).apply();
            finishWith(card);
        } catch (IllegalArgumentException invalid) {
            toast(invalid.getMessage());
        }
    }

    private void finishWith(ParkingCard card) {
        long at = card == null ? 0 : card.remindAt();
        boolean scheduled = ParkingReminder.schedule(this, owner, at);
        if (!scheduled && card != null) {
            card = new ParkingCard(card.floor(), card.zone(), card.number(), card.note(), card.parkedAt(), 0);
        }
        ParkingCard.save(this, owner, card);
        app.changed();
        toast(card == null ? "已清除车位" : scheduled ? "已保存，打开腕上车控同步车位" : "已保存，停车提醒未启用，请检查通知权限");
        finish();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == NOTIFY) {
            if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
                toast("未获通知权限，仍可保存车位");
                prompt.setChecked(false);
                minutes = 0;
                updateTimer();
            }
            persist();
        }
    }

    private void launchCamera() {
        if (!validOwner()) return;
        results.removeAllViews();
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
            info.setText("无法启动相机，请手动填写车位。");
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
            return;
        }
        camera.setEnabled(false);
        info.setText("正在本机识别…");
        ParkingPhoto.read(this, photo, outcome -> {
            if (isDestroyed() || isFinishing() || !validOwner()) return;
            camera.setEnabled(true);
            refreshOcrState(false);
            info.setText(outcome.message);
            for (ParkingSigns.Candidate sign : outcome.candidates) {
                results.addView(button(sign.label(), () -> {
                    setFields(sign.floor(), sign.zone(), sign.number(), value(note));
                    results.removeAllViews();
                    info.setText("已填入识别结果，请核对楼层和车位号。");
                }));
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (floor == null) return;
        if (original != null) out.putString("original", original.encode());
        out.putBoolean("editing", editing);
        out.putBoolean("offer", prompt.isChecked());
        out.putInt("minutes", minutes);
        out.putBoolean("captureAfterImport", captureAfterImport);
        out.putString("floor", value(floor));
        out.putString("zone", value(zone));
        out.putString("number", value(number));
        out.putString("note", value(note));
        if (pendingPhoto != null) out.putString("capture", pendingPhoto.getName());
    }

    private void setFields(String level, String block, String bay, String landmark) {
        floor.setText(level);
        zone.setText(block);
        number.setText(bay);
        note.setText(landmark);
    }

    private String value(EditText field) { return field.getText().toString().trim(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    private LinearLayout row() { return new LinearLayout(this); }
    private LinearLayout column() {
        LinearLayout box = row();
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private void add(View view, int space) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(space);
        content.addView(view, params);
    }

    private void weighted(LinearLayout box, View view) {
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        if (box.getChildCount() > 0) params.setMarginStart(dp(8));
        box.addView(view, params);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }

    private GradientDrawable round(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(13));
        return bg;
    }

    private Button button(String title, Runnable task) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextColor(Color.WHITE);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinHeight(dp(46));
        button.setBackground(round(SURFACE));
        button.setOnClickListener(v -> task.run());
        return button;
    }

    private Button compactButton(String title, Runnable task) {
        Button button = button(title, task);
        button.setTextSize(13);
        button.setTextColor(MUTED);
        button.setMinHeight(dp(38));
        return button;
    }

    private EditText field(LinearLayout box, String title, String hint, int limit) {
        LinearLayout slot = column();
        slot.addView(text(title, 13, MUTED, true));
        EditText field = new EditText(this);
        field.setContentDescription(title);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setSingleLine();
        field.setTextColor(Color.WHITE);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        slot.addView(field);
        weighted(box, slot);
        return field;
    }
}
