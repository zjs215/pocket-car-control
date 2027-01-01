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
    static final int EXPORT_CONFIG_BACKUP_REQUEST = MainActivityRequestCodes.EXPORT_CONFIG_BACKUP_REQUEST;
    static final int IMPORT_CONFIG_BACKUP_REQUEST = MainActivityRequestCodes.IMPORT_CONFIG_BACKUP_REQUEST;
    static final String[] BACKUP_SCOPE_TAGS = new String[]{
            "✓ 多车品牌与表盘布局",
            "✓ 授权策略与语音指令",
            "✓ 无感钥匙地点与信号",
            "✓ 在线品牌包与抠图车图",
            "ⓘ 账本请在账本页导 CSV",
            "ⓘ 恢复后需重绑一次组件"
    };

    @FunctionalInterface
    interface StreamOpener<T> {
        T open() throws IOException;
    }

    interface BackupPayloadBridge {
        byte[] exportBytes() throws IOException;

        String importBytes(byte[] raw) throws IOException;
    }

    private final Activity activity;
    private final GarageApp app;
    private final SharedPreferences homeDisplay;
    private final ThemeDialogs dialogs;
    private final PhoneUiKit ui;
    private final Consumer<String> toast;
    private final Runnable onRestored;
    private final BackupPayloadBridge payloadBridge;

    ConfigBackupController(Activity activity,
                           GarageApp app,
                           SharedPreferences homeDisplay,
                           ThemeDialogs dialogs,
                           PhoneUiKit ui,
                           Consumer<String> toast,
                           Runnable onRestored) {
        this(activity, app, homeDisplay, dialogs, ui, toast, onRestored, new BackupPayloadBridge() {
            @Override
            public byte[] exportBytes() throws IOException {
                return app.exportConfigBackupBytes(homeDisplay);
            }

            @Override
            public String importBytes(byte[] raw) throws IOException {
                GarageApp.BackupRestoreSummary summary = app.importConfigBackupBytes(raw, homeDisplay);
                return summary.activeBrandName();
            }
        });
    }

    ConfigBackupController(Activity activity,
                           GarageApp app,
                           SharedPreferences homeDisplay,
                           ThemeDialogs dialogs,
                           PhoneUiKit ui,
                           Consumer<String> toast,
                           Runnable onRestored,
                           BackupPayloadBridge payloadBridge) {
        this.activity = activity;
        this.app = app;
        this.homeDisplay = homeDisplay;
        this.dialogs = dialogs;
        this.ui = ui;
        this.toast = toast;
        this.onRestored = onRestored;
        this.payloadBridge = payloadBridge;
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
        Uri uri = resultCode == Activity.RESULT_OK && data != null ? data.getData() : null;
        return handleDocumentResult(
                requestCode,
                resultCode,
                uri != null,
                () -> activity.getContentResolver().openOutputStream(uri),
                () -> activity.getContentResolver().openInputStream(uri));
    }

    boolean handleDocumentResult(int requestCode,
                                 int resultCode,
                                 boolean hasTargetDocument,
                                 StreamOpener<OutputStream> exportOpener,
                                 StreamOpener<InputStream> importOpener) {
        if (requestCode != EXPORT_CONFIG_BACKUP_REQUEST && requestCode != IMPORT_CONFIG_BACKUP_REQUEST) {
            return false;
        }
        if (resultCode != Activity.RESULT_OK || !hasTargetDocument) {
            return true;
        }
        if (requestCode == EXPORT_CONFIG_BACKUP_REQUEST) {
            handleExport(exportOpener);
        } else {
            handleImport(importOpener);
        }
        return true;
    }

    private void handleExport(StreamOpener<OutputStream> exportOpener) {
        try {
            byte[] payload = payloadBridge.exportBytes();
            try (OutputStream out = exportOpener.open()) {
                if (out == null) throw new IOException("无法写入目标文件");
                out.write(payload);
            }
            toast.accept("已导出全量配置备份");
        } catch (IOException | RuntimeException failed) {
            toast.accept("导出备份失败：" + (failed.getMessage() == null ? "读写异常" : failed.getMessage()));
        }
    }

    private void handleImport(StreamOpener<InputStream> importOpener) {
        final byte[] raw;
        try (InputStream in = importOpener.open()) {
            raw = AppConfigBackup.readBoundedStream(in);
        } catch (IOException | RuntimeException failed) {
            showErrorDialog("读取备份失败", failed.getMessage() == null ? "无法打开所选备份文件" : failed.getMessage());
            return;
        }

        try {
            String activeBrandName = payloadBridge.importBytes(raw);
            toast.accept("已恢复配置备份（" + activeBrandName + "）");
            if (onRestored != null) onRestored.run();
        } catch (IOException | RuntimeException failed) {
            showErrorDialog("恢复配置未完成", failed.getMessage() == null ? "备份文件格式无效" : failed.getMessage());
        }
    }

    private void showErrorDialog(String title, String message) {
        if (dialogs == null) {
            toast.accept(title + "：" + message);
            return;
        }
        dialogs.builder()
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }
}
