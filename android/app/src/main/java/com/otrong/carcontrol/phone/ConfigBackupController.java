package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Coordinates the Storage Access Framework (SAF) export and import flows for full application
 * configuration backup and device migration under {@code 设置 → 数据管理 → 配置备份与迁移}.
 */
final class ConfigBackupController {
    static final int EXPORT_CONFIG_BACKUP_REQUEST = 4028;
    static final int IMPORT_CONFIG_BACKUP_REQUEST = 4029;
    static final String[] BACKUP_SCOPE_TAGS = new String[]{
            "✓ 多车品牌与表盘布局",
            "✓ 授权策略与语音指令",
            "✓ 无感钥匙地点与信号",
            "✓ 在线品牌包与抠图车图",
            "ⓘ 账本请在账本页导 CSV",
            "ⓘ 恢复后需重绑一次组件"
    };

    private final Activity activity;
    private final GarageApp app;
    private final SharedPreferences homeDisplay;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Consumer<String> toast;
    private final Runnable onRestored;

    ConfigBackupController(Activity activity,
                           GarageApp app,
                           SharedPreferences homeDisplay,
                           ThemeDialogs dialogs,
                           PhoneUiKit ui,
                           Consumer<String> toast,
                           Runnable onRestored) {
        this.activity = activity;
        this.app = app;
        this.homeDisplay = homeDisplay;
        this.dialogs = dialogs;
        this.ui = ui;
        this.toast = toast;
        this.onRestored = onRestored;
    }

    void showBackupDialog() {
        GarageApp.BackupInventory inv = app.inspectBackupInventory();
        ScrollView scroll = new ScrollView(dialogs.context());
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));

        TextView status = ui.text(
                "已选「" + (app.needsBrandSelection() ? "未选品牌" : app.brand.name) + "」"
                        + " · " + inv.installedPackCount() + " 个在线品牌包"
                        + " · " + inv.customImageCount() + " 张自定义车图",
                14, PhoneUiKit.INK, true);
        ui.add(body, status, 0);
        ui.add(body, ui.text("打包为单个 .json 文件（免存储权限）：", 12, PhoneUiKit.MUTED, false), 4);
        ui.add(body, ui.scopeTagGroup(BACKUP_SCOPE_TAGS), 8);

        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        dialogs.builder()
                .setTitle("配置备份与迁移")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setNeutralButton("从备份恢复", (d, w) -> confirmStartImport())
                .setPositiveButton("导出备份文件", (d, w) -> startExportDocument())
                .show();
    }

    @SuppressWarnings("deprecation")
    private void startExportDocument() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "pocket-car-control-backup-" + stamp + ".json");
        try {
            activity.startActivityForResult(intent, EXPORT_CONFIG_BACKUP_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            toast.accept("当前系统无法打开文件保存选择器");
        }
    }

    private void confirmStartImport() {
        dialogs.builder()
                .setTitle("从备份恢复配置？")
                .setMessage("将覆盖当前品牌偏好、表盘、钥匙方案与自定义车图，并自动暂停允许车控与钥匙监测（用车账本不受影响）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("选择备份文件", (d, w) -> startImportDocument())
                .show();
    }

    @SuppressWarnings("deprecation")
    private void startImportDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            activity.startActivityForResult(intent, IMPORT_CONFIG_BACKUP_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            toast.accept("当前系统无法打开文件选择器");
        }
    }

    boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != EXPORT_CONFIG_BACKUP_REQUEST && requestCode != IMPORT_CONFIG_BACKUP_REQUEST) {
            return false;
        }
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return true;
        }
        Uri uri = data.getData();
        if (requestCode == EXPORT_CONFIG_BACKUP_REQUEST) {
            handleExport(uri);
        } else {
            handleImport(uri);
        }
        return true;
    }

    private void handleExport(Uri uri) {
        try {
            byte[] payload = app.exportConfigBackupBytes(homeDisplay);
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("无法写入目标文件");
                out.write(payload);
            }
            toast.accept("已导出全量配置备份");
        } catch (IOException | RuntimeException failed) {
            toast.accept("导出备份失败：" + (failed.getMessage() == null ? "读写异常" : failed.getMessage()));
        }
    }

    private void handleImport(Uri uri) {
        final byte[] raw;
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            raw = AppConfigBackup.readBoundedStream(in);
        } catch (IOException | RuntimeException failed) {
            dialogs.builder()
                    .setTitle("读取备份失败")
                    .setMessage(failed.getMessage() == null ? "无法打开所选备份文件" : failed.getMessage())
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }

        try {
            GarageApp.BackupRestoreSummary summary = app.importConfigBackupBytes(raw, homeDisplay);
            toast.accept("已恢复配置备份（" + summary.activeBrandName() + "）");
            if (onRestored != null) onRestored.run();
        } catch (IOException | RuntimeException failed) {
            dialogs.builder()
                    .setTitle("恢复配置未完成")
                    .setMessage(failed.getMessage() == null ? "备份文件格式无效" : failed.getMessage())
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }
}
