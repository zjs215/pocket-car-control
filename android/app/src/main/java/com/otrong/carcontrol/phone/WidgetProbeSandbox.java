package com.otrong.carcontrol.phone;

import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Read-only diagnostic snapshot workstation for the currently bound official widget as well as an
 * isolated {@link AppWidgetHost} sandbox ({@code PROBE_HOST_ID}) that lets owners of unlisted car
 * brands sample desensitized {@code .pccsnap.json} structure bundles without installing an APK unpacker.
 */
final class WidgetProbeSandbox {
    static final int PROBE_HOST_ID = 0x2f505242;
    static final int PROBE_BIND_REQUEST = 4025;
    static final int PROBE_CONFIGURE_REQUEST = 4026;
    static final int EXPORT_SNAPSHOT_REQUEST = 4027;

    private static final int PROBE_HEIGHT_DP = 160;
    private static final String PREF_PROBE_WIDGET_ID = "probeSandboxWidgetId";
    private static final DateTimeFormatter FILE_STAMP =
            DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.ROOT);

    private final MainActivity activity;
    private final GarageApp app;
    private final SharedPreferences prefs;
    private final ThemeDialogs dialogs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AppWidgetManager manager;
    private final AppWidgetHost probeHost;
    private final WidgetConfigurationPolicy.ConfigureSession configureSession =
            new WidgetConfigurationPolicy.ConfigureSession();

    private int pendingProbeBindId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private int probeWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private ProbeHostedView probeView;
    private boolean probeListening;

    private static final long AUTO_CAPTURE_DEBOUNCE_MS = WidgetSnapshotDumper.DEFAULT_AUTO_CAPTURE_DEBOUNCE_MS;

    private WidgetSnapshotDumper.Session activeSession;
    private WidgetSnapshotDumper.FrameSnapshot latestLiveFrame;
    private boolean activeWorkstationSandboxMode = true;
    private Runnable pendingAutoCapture;
    private String pendingExportPayload = "";
    private AlertDialog pickerDialog;
    private AlertDialog workstationDialog;
    private Runnable refreshWorkstationUi;

    record ProviderEntry(AppWidgetProviderInfo info, String appLabel, String widgetLabel,
                         String packageName, String providerClass, int minWidthDp, int minHeightDp,
                         boolean hasConfigure, boolean knownBrand, boolean systemApp) {
        boolean matchesQuery(String queryLower) {
            if (queryLower == null || queryLower.isEmpty()) return true;
            return appLabel.toLowerCase(Locale.ROOT).contains(queryLower)
                    || widgetLabel.toLowerCase(Locale.ROOT).contains(queryLower)
                    || packageName.toLowerCase(Locale.ROOT).contains(queryLower)
                    || providerClass.toLowerCase(Locale.ROOT).contains(queryLower);
        }
    }

    final class ProbeHostedView extends AppWidgetHostView {
        private String layout = "";
        private long revision;

        ProbeHostedView(Context context) {
            super(context);
            setPadding(0, 0, 0, 0);
        }

        @Override public void updateAppWidget(RemoteViews views) {
            super.updateAppWidget(views);
            if (views != null && views.getPackage() != null) {
                layout = WidgetSnapshotDumper.resolveExternalEntryName(
                        activity.getPackageManager(), views.getPackage(), views.getLayoutId());
            }
            revision++;
            scheduleAutoCapture(true);
            if (refreshWorkstationUi != null) {
                main.post(refreshWorkstationUi);
            }
        }

        @Override public void requestLayout() {
            super.requestLayout();
            if (revision >= 1L && workstationDialog != null && workstationDialog.isShowing()) {
                scheduleAutoCapture(false);
            }
        }
    }

    WidgetProbeSandbox(MainActivity activity, GarageApp app, ThemeDialogs dialogs) {
        this.activity = activity;
        this.app = app;
        this.prefs = activity.getSharedPreferences("widget_probe_sandbox", Context.MODE_PRIVATE);
        this.dialogs = dialogs;
        this.manager = AppWidgetManager.getInstance(activity);
        this.probeHost = new AppWidgetHost(activity, PROBE_HOST_ID) {
            @Override protected AppWidgetHostView onCreateView(Context context, int appWidgetId,
                                                               AppWidgetProviderInfo appWidget) {
                return new ProbeHostedView(context);
            }

            @Override public void onAppWidgetRemoved(int appWidgetId) {
                super.onAppWidgetRemoved(appWidgetId);
                if (appWidgetId == probeWidgetId) {
                    clearProbeBindingState();
                }
            }
        };
        restoreSavedProbeIfValid();
    }

    boolean hasActiveProbeWidget() {
        return probeWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && probeView != null;
    }

    void onHostPaused() {
        configureSession.onHostPaused();
    }

    void onHostResumed() {
        int configuredId = configureSession.onHostResumed(SystemClock.elapsedRealtime());
        if (configuredId != AppWidgetManager.INVALID_APPWIDGET_ID && configuredId == probeWidgetId) {
            reloadProbeViewAfterConfigure();
        }
        if (refreshWorkstationUi != null) {
            refreshWorkstationUi.run();
        }
    }

    void onDestroy() {
        cancelPendingAutoCapture();
        dismissDialogs();
        if (probeListening && probeWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            stopProbeListening();
        }
    }

    boolean onActivityResult(int request, int resultCode, Intent data) {
        if (request == PROBE_BIND_REQUEST) {
            int candidateId = pendingProbeBindId;
            pendingProbeBindId = AppWidgetManager.INVALID_APPWIDGET_ID;
            if (candidateId == AppWidgetManager.INVALID_APPWIDGET_ID) return true;
            if (resultCode == android.app.Activity.RESULT_OK) {
                finishProbeBind(candidateId, true);
            } else {
                probeHost.deleteAppWidgetId(candidateId);
                activity.toast("已取消沙盒小组件绑定");
            }
            return true;
        }
        if (request == PROBE_CONFIGURE_REQUEST) {
            int completed = configureSession.onActivityResult(resultCode, SystemClock.elapsedRealtime());
            if (completed != AppWidgetManager.INVALID_APPWIDGET_ID && completed == probeWidgetId) {
                reloadProbeViewAfterConfigure();
            }
            return true;
        }
        if (request == EXPORT_SNAPSHOT_REQUEST) {
            if (resultCode == android.app.Activity.RESULT_OK && data != null && data.getData() != null
                    && !pendingExportPayload.isEmpty()) {
                try (OutputStream out = activity.getContentResolver().openOutputStream(data.getData())) {
                    if (out == null) throw new IOException("无法写入目标文件");
                    out.write(pendingExportPayload.getBytes(StandardCharsets.UTF_8));
                    activity.toast("已导出零隐私适配快照 (.pccsnap.json)");
                } catch (IOException failed) {
                    activity.toast("导出快照失败：" + failed.getMessage());
                }
            }
            return true;
        }
        return false;
    }

    /**
     * Opens the snapshot workstation directly for the active brand's bound official widget.
     */
    void openActiveBrandSnapshot() {
        if (app.needsBrandSelection() || app.widgets == null) {
            openProbeSandbox();
            return;
        }
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) {
            dialogs.builder()
                    .setTitle("尚未绑定" + app.brand.name + "小组件")
                    .setMessage("可先返回首页绑定" + app.brand.name + "官方小组件，或直接打开「未收录品牌探测沙盒」采样本机任意车企小组件。")
                    .setNegativeButton("取消", null)
                    .setNeutralButton("打开探测沙盒", (d, w) -> openProbeSandbox())
                    .setPositiveButton("绑定当前品牌", (d, w) -> activity.bindActiveBrandWidgetFromSettings())
                    .show();
            return;
        }

        AppWidgetProviderInfo info = app.widgets.cardProviderInfo(card);
        WidgetSnapshotDumper.EnvMeta env = app.widgets.captureSnapshotEnv();
        WidgetSnapshotDumper.TargetMeta target = WidgetSnapshotDumper.inspectTargetMeta(
                activity, "ACTIVE_BRAND", app.brand.id, app.brand.packageName, app.brand.provider, info);

        if (activeSession == null
                || !"ACTIVE_BRAND".equals(activeSession.target().source())
                || !app.brand.packageName.equals(activeSession.target().packageName())) {
            activeSession = new WidgetSnapshotDumper.Session(env, target);
            WidgetSnapshotDumper.FrameSnapshot first =
                    app.widgets.captureSnapshotFrame(card, "frame_a", activeSession.sessionSalt());
            if (first != null) activeSession.setFrameA(first);
        } else if (activeSession.frameA() == null) {
            WidgetSnapshotDumper.FrameSnapshot first =
                    app.widgets.captureSnapshotFrame(card, "frame_a", activeSession.sessionSalt());
            if (first != null) activeSession.setFrameA(first);
        }

        showWorkstationDialog(false);
    }

    /**
     * Opens the isolated read-only widget probe sandbox for unlisted / unadapted vehicle apps.
     */
    void openProbeSandbox() {
        restoreSavedProbeIfValid();
        if (hasActiveProbeWidget()) {
            ensureProbeSessionInitialized();
            showWorkstationDialog(true);
        } else {
            showProviderPicker();
        }
    }

    private void restoreSavedProbeIfValid() {
        if (probeWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && probeView != null) return;
        int saved = prefs.getInt(PREF_PROBE_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if (saved == AppWidgetManager.INVALID_APPWIDGET_ID) return;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(saved);
        if (info == null || info.provider == null) {
            prefs.edit().remove(PREF_PROBE_WIDGET_ID).apply();
            return;
        }
        attachProbeView(saved, info);
    }

    private void attachProbeView(int id, AppWidgetProviderInfo info) {
        attachProbeView(id, info, false);
    }

    private void attachProbeView(int id, AppWidgetProviderInfo info, boolean forceRecreate) {
        startProbeListening();
        try {
            manager.updateAppWidgetOptions(id, probeWidgetOptions());
        } catch (RuntimeException ignored) {
            // Provider process may temporarily reject options update.
        }
        if (!forceRecreate && probeWidgetId == id && probeView != null) {
            layoutProbeView();
            return;
        }
        ProbeHostedView created = (ProbeHostedView) probeHost.createView(activity, id, info);
        created.setPadding(0, 0, 0, 0);
        probeWidgetId = id;
        probeView = created;
        prefs.edit().putInt(PREF_PROBE_WIDGET_ID, id).apply();
        layoutProbeView();
    }

    private void startProbeListening() {
        if (!probeListening) {
            probeHost.startListening();
            probeListening = true;
        }
    }

    private void stopProbeListening() {
        if (probeListening) {
            try {
                probeHost.stopListening();
            } catch (RuntimeException ignored) {
                // System service teardown race.
            }
            probeListening = false;
        }
    }

    void releaseProbeWidget() {
        int id = probeWidgetId;
        clearProbeBindingState();
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            try {
                probeHost.deleteAppWidgetId(id);
            } catch (RuntimeException ignored) {
                // Ignore stale host cleanup error.
            }
        }
        stopProbeListening();
    }

    private void clearProbeBindingState() {
        cancelPendingAutoCapture();
        configureSession.clear();
        if (probeView != null && probeView.getParent() instanceof ViewGroup parent) {
            parent.removeView(probeView);
        }
        probeWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
        probeView = null;
        latestLiveFrame = null;
        if (activeSession != null && "PROBE_SANDBOX".equals(activeSession.target().source())) {
            activeSession = null;
        }
        prefs.edit().remove(PREF_PROBE_WIDGET_ID).apply();
    }

    private void showProviderPicker() {
        dismissDialogs();
        List<ProviderEntry> allProviders = loadInstalledProviders();
        if (allProviders.isEmpty()) {
            activity.toast("未在系统中枚举到可绑定的桌面小组件");
            return;
        }

        ThemeStyles.Palette palette = dialogs.palette();
        Context ctx = dialogs.context();

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(4), dp(20), dp(8));

        TextView intro = new TextView(ctx);
        intro.setText("选择车企官方 4×2 车控小组件进入只读探测沙盒（先在官方 App 登录并绑车）。沙盒不开启任何自动车控或穿戴联动。");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        intro.setTextColor(palette.muted());
        intro.setLineSpacing(dp(2), 1f);
        container.addView(intro);

        EditText searchInput = new EditText(ctx);
        searchInput.setHint("搜索应用名、小组件名或包名…");
        searchInput.setSingleLine(true);
        dialogs.styleInput(searchInput);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(10);
        searchLp.bottomMargin = dp(8);
        container.addView(searchInput, searchLp);

        List<ProviderEntry> filtered = new ArrayList<>(allProviders);
        ListView listView = new ListView(ctx);
        listView.setDividerHeight(dp(1));
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return filtered.size(); }
            @Override public ProviderEntry getItem(int position) { return filtered.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                ProviderEntry item = filtered.get(position);
                LinearLayout row = convertView instanceof LinearLayout existing
                        ? existing : new LinearLayout(ctx);
                row.removeAllViews();
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(6), dp(10), dp(6), dp(10));

                TextView title = new TextView(ctx);
                String tag = item.knownBrand() ? " [已收录]" : (item.systemApp() ? " [系统]" : " [未收录]");
                title.setText(item.appLabel() + " · " + item.widgetLabel() + tag);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                title.setTextColor(item.knownBrand() ? palette.accent() : palette.ink());
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title);

                TextView sub = new TextView(ctx);
                String cfg = item.hasConfigure() ? " · 含配置页" : "";
                sub.setText(item.packageName() + " (" + item.minWidthDp() + "×" + item.minHeightDp() + "dp" + cfg + ")");
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                sub.setTextColor(palette.muted());
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.topMargin = dp(2);
                row.addView(sub, subLp);
                return row;
            }
        };
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= filtered.size()) return;
            ProviderEntry chosen = filtered.get(position);
            if (pickerDialog != null) pickerDialog.dismiss();
            startProbeBind(chosen.info());
        });

        int listHeight = dp(Math.min(360, Math.max(220,
                activity.getResources().getConfiguration().screenHeightDp - 290)));
        container.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for (ProviderEntry entry : allProviders) {
                    if (entry.matchesQuery(q)) filtered.add(entry);
                }
                adapter.notifyDataSetChanged();
            }
        });

        pickerDialog = dialogs.builder()
                .setTitle("未收录品牌探测沙盒")
                .setView(container)
                .setNegativeButton("取消", null)
                .show();
        ThemeDialogs.bindRotaryScroll(pickerDialog, listView);
    }

    private List<ProviderEntry> loadInstalledProviders() {
        PackageManager pm = activity.getPackageManager();
        Set<String> knownPackages = new HashSet<>();
        for (BrandConfig option : app.brandOptions()) {
            if (option.packageName != null) knownPackages.add(option.packageName);
        }
        String selfPkg = activity.getPackageName();
        List<AppWidgetProviderInfo> rawList = manager.getInstalledProvidersForProfile(Process.myUserHandle());
        List<ProviderEntry> entries = new ArrayList<>();
        if (rawList == null) return entries;

        for (AppWidgetProviderInfo info : rawList) {
            if (info == null || info.provider == null) continue;
            String pkg = info.provider.getPackageName();
            if (selfPkg.equals(pkg)) continue;

            String appLabel = pkg;
            boolean systemApp = false;
            try {
                ApplicationInfo appInfo = pm.getApplicationInfo(pkg, 0);
                CharSequence loadedApp = pm.getApplicationLabel(appInfo);
                if (loadedApp != null && !loadedApp.toString().isBlank()) {
                    appLabel = loadedApp.toString().trim();
                }
                boolean pureSystem = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (appInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                systemApp = pureSystem;
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep package name fallback.
            }
            String widgetLabel = info.loadLabel(pm);
            if (widgetLabel == null || widgetLabel.isBlank()) {
                widgetLabel = info.provider.getShortClassName();
            }
            entries.add(new ProviderEntry(
                    info,
                    appLabel,
                    widgetLabel.trim(),
                    pkg,
                    info.provider.getClassName(),
                    info.minWidth,
                    info.minHeight,
                    info.configure != null,
                    knownPackages.contains(pkg),
                    systemApp));
        }

        entries.sort(Comparator
                .comparingInt((ProviderEntry e) -> e.systemApp() ? 2 : (e.knownBrand() ? 1 : 0))
                .thenComparing(ProviderEntry::appLabel)
                .thenComparing(Comparator.comparingInt(ProviderEntry::minWidthDp).reversed()));
        return entries;
    }

    private void startProbeBind(AppWidgetProviderInfo info) {
        if (info == null || info.provider == null) return;
        releaseProbeWidget();
        startProbeListening();
        int id = probeHost.allocateAppWidgetId();
        Bundle options = probeWidgetOptions();
        if (manager.bindAppWidgetIdIfAllowed(id, info.provider, options)) {
            finishProbeBind(id, true);
            return;
        }
        Intent intent = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options);
        try {
            pendingProbeBindId = id;
            activity.startActivityForResult(intent, PROBE_BIND_REQUEST);
        } catch (RuntimeException unavailable) {
            pendingProbeBindId = AppWidgetManager.INVALID_APPWIDGET_ID;
            probeHost.deleteAppWidgetId(id);
            stopProbeListening();
            activity.toast("系统未能打开小组件绑定授权页");
        }
    }

    private void finishProbeBind(int id, boolean autoLaunchConfigure) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info == null || info.provider == null) {
            probeHost.deleteAppWidgetId(id);
            stopProbeListening();
            activity.toast("沙盒小组件绑定未完成");
            return;
        }
        attachProbeView(id, info, true);
        ensureProbeSessionInitialized();
        autoCaptureNow(true);
        if (autoLaunchConfigure && info.configure != null) {
            launchProbeConfigure(info);
        }
        showWorkstationDialog(true);
    }

    @SuppressWarnings("deprecation")
    private static Bundle configureActivityOptions() {
        if (Build.VERSION.SDK_INT >= 36) {
            return ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
                    .toBundle();
        }
        if (Build.VERSION.SDK_INT >= 34) {
            return ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle();
        }
        return null;
    }

    private void launchProbeConfigure(AppWidgetProviderInfo info) {
        if (probeWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || info == null || info.configure == null) {
            return;
        }
        configureSession.start(probeWidgetId, SystemClock.elapsedRealtime());
        Bundle options = configureActivityOptions();
        try {
            probeHost.startAppWidgetConfigureActivityForResult(
                    activity, probeWidgetId, 0, PROBE_CONFIGURE_REQUEST, options);
        } catch (RuntimeException primaryFailure) {
            try {
                Intent fallback = new Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                        .setComponent(info.configure)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, probeWidgetId);
                activity.startActivityForResult(fallback, PROBE_CONFIGURE_REQUEST, options);
            } catch (RuntimeException fallbackFailure) {
                configureSession.clear();
                activity.toast("未能打开该小组件官方配置页");
            }
        }
    }

    private void reloadProbeViewAfterConfigure() {
        if (probeWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(probeWidgetId);
        if (info == null) return;
        attachProbeView(probeWidgetId, info, true);
        main.postDelayed(() -> {
            if (probeView != null) {
                layoutProbeView();
                autoCaptureNow(true);
                if (refreshWorkstationUi != null) refreshWorkstationUi.run();
            }
        }, 900L);
    }

    private void ensureProbeSessionInitialized() {
        if (!hasActiveProbeWidget()) return;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(probeWidgetId);
        String pkg = info != null && info.provider != null ? info.provider.getPackageName() : "";
        String provider = info != null && info.provider != null ? info.provider.getClassName() : "";
        if (activeSession == null
                || !"PROBE_SANDBOX".equals(activeSession.target().source())
                || !pkg.equals(activeSession.target().packageName())
                || !provider.equals(activeSession.target().provider())) {
            WidgetSnapshotDumper.EnvMeta env =
                    WidgetSnapshotDumper.captureEnv(activity, probeWidthDp(), PROBE_HEIGHT_DP);
            WidgetSnapshotDumper.TargetMeta target = WidgetSnapshotDumper.inspectTargetMeta(
                    activity, "PROBE_SANDBOX", "UNLISTED", pkg, provider, info);
            activeSession = new WidgetSnapshotDumper.Session(env, target);
            latestLiveFrame = null;
            autoCaptureNow(true);
        }
    }

    private WidgetSnapshotDumper.FrameSnapshot sampleCurrentFrame(boolean sandboxMode, String label) {
        if (activeSession == null) return null;
        if (sandboxMode) {
            if (probeView == null) return null;
            layoutProbeView();
            boolean night = (activity.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            return WidgetSnapshotDumper.captureViewFrame(
                    probeView, label, probeView.layout, probeView.revision, night, activeSession.sessionSalt());
        }
        if (app.widgets == null) return null;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return null;
        return app.widgets.captureSnapshotFrame(card, label, activeSession.sessionSalt());
    }

    private void scheduleAutoCapture(boolean sandboxMode) {
        if (activeSession == null || sandboxMode != activeWorkstationSandboxMode) return;
        cancelPendingAutoCapture();
        pendingAutoCapture = () -> {
            pendingAutoCapture = null;
            WidgetSnapshotDumper.AutoCaptureResult result = autoCaptureNow(sandboxMode);
            if (result == WidgetSnapshotDumper.AutoCaptureResult.CAPTURED_FRAME_A) {
                activity.toast("已自动锁定基准帧 frame_a");
            } else if (result == WidgetSnapshotDumper.AutoCaptureResult.CAPTURED_FRAME_B) {
                activity.toast("已自动记录对比帧 frame_b");
            } else if (result == WidgetSnapshotDumper.AutoCaptureResult.CAPTURED_FRAME_C) {
                activity.toast("已自动记录对比帧 frame_c");
            }
            if (refreshWorkstationUi != null) {
                refreshWorkstationUi.run();
            }
        };
        main.postDelayed(pendingAutoCapture, AUTO_CAPTURE_DEBOUNCE_MS);
    }

    private void cancelPendingAutoCapture() {
        if (pendingAutoCapture != null) {
            main.removeCallbacks(pendingAutoCapture);
            pendingAutoCapture = null;
        }
    }

    private WidgetSnapshotDumper.AutoCaptureResult autoCaptureNow(boolean sandboxMode) {
        if (activeSession == null) return null;
        WidgetSnapshotDumper.FrameSnapshot captured = sampleCurrentFrame(sandboxMode, "frame_a");
        if (captured == null) return null;
        latestLiveFrame = captured;
        return activeSession.autoIngestFrame(captured, SystemClock.elapsedRealtime());
    }

    private void showWorkstationDialog(boolean sandboxMode) {
        dismissDialogs();
        if (activeSession == null) return;
        activeWorkstationSandboxMode = sandboxMode;
        if (sandboxMode) {
            startProbeListening();
        }

        ThemeStyles.Palette palette = dialogs.palette();
        Context ctx = dialogs.context();

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(4), dp(20), dp(12));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView liveStatusBar = new TextView(ctx);
        liveStatusBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        liveStatusBar.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        liveStatusBar.setTextColor(palette.ink());
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setColor(palette.control());
        statusBg.setCornerRadius(dp(10));
        statusBg.setStroke(dp(1), palette.border());
        liveStatusBar.setBackground(statusBg);
        liveStatusBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        body.addView(liveStatusBar);

        TextView guidanceBanner = new TextView(ctx);
        guidanceBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        guidanceBanner.setTextColor(palette.accent());
        guidanceBanner.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams guidanceLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        guidanceLp.topMargin = dp(8);
        body.addView(guidanceBanner, guidanceLp);

        TextView safetyNotice = new TextView(ctx);
        safetyNotice.setText("零隐私脱敏承诺：车牌、车架号(VIN)、手机号、昵称、定位地址与车型大图均已在本地抹除。下方为即将导出的完整 JSON 明文，请审阅确认后再复制或导出。");
        safetyNotice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        safetyNotice.setTextColor(palette.muted());
        safetyNotice.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams safetyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        safetyLp.topMargin = dp(6);
        body.addView(safetyNotice, safetyLp);

        if (sandboxMode && probeView != null) {
            TextView liveLabel = new TextView(ctx);
            liveLabel.setText("只读沙盒实时组件预览（可点刷新，不触发自动车控/穿戴联动）");
            liveLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            liveLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            liveLabel.setTextColor(palette.accent());
            LinearLayout.LayoutParams liveLabelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            liveLabelLp.topMargin = dp(10);
            body.addView(liveLabel, liveLabelLp);

            FrameLayout hostBox = new FrameLayout(ctx);
            GradientDrawable boxBg = new GradientDrawable();
            boxBg.setColor(palette.control());
            boxBg.setCornerRadius(dp(16));
            hostBox.setBackground(boxBg);
            hostBox.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
                }
            });
            hostBox.setClipToOutline(true);
            if (probeView.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(probeView);
            }
            hostBox.addView(probeView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(PROBE_HEIGHT_DP));
            boxLp.topMargin = dp(6);
            body.addView(hostBox, boxLp);
        }

        TextView metaSummary = new TextView(ctx);
        metaSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        metaSummary.setTextColor(palette.ink());
        metaSummary.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(10);
        body.addView(metaSummary, metaLp);

        TextView frameSummary = new TextView(ctx);
        frameSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        frameSummary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        frameSummary.setTextColor(palette.accent());
        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frameLp.topMargin = dp(4);
        body.addView(frameSummary, frameLp);

        CheckBox redirectCheck = new CheckBox(ctx);
        redirectCheck.setText("点击后跳转了官方 App 前台");
        redirectCheck.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        redirectCheck.setTextColor(palette.ink());
        redirectCheck.setChecked(activeSession.redirectedToOfficialApp());
        LinearLayout.LayoutParams redirectLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        redirectLp.topMargin = dp(6);
        body.addView(redirectCheck, redirectLp);

        HorizontalScrollView actionScroll = new HorizontalScrollView(ctx);
        actionScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actionRow = new LinearLayout(ctx);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionScroll.addView(actionRow);
        LinearLayout.LayoutParams actionScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionScrollLp.topMargin = dp(8);
        body.addView(actionScroll, actionScrollLp);

        TextView jsonPreview = new TextView(ctx);
        jsonPreview.setTypeface(Typeface.MONOSPACE);
        jsonPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        jsonPreview.setTextColor(palette.ink());
        jsonPreview.setTextIsSelectable(true);
        GradientDrawable codeBg = new GradientDrawable();
        codeBg.setColor(palette.control());
        codeBg.setCornerRadius(dp(12));
        jsonPreview.setBackground(codeBg);
        jsonPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewLp.topMargin = dp(10);
        body.addView(jsonPreview, previewLp);

        Runnable syncUi = () -> {
            if (activeSession == null) return;
            WidgetSnapshotDumper.FrameSnapshot live = latestLiveFrame != null
                    ? latestLiveFrame
                    : (activeSession.frameC() != null ? activeSession.frameC()
                    : (activeSession.frameB() != null ? activeSession.frameB() : activeSession.frameA()));
            liveStatusBar.setText(WidgetSnapshotDumper.statusBarText(live));
            guidanceBanner.setText(WidgetSnapshotDumper.guidanceMessage(
                    live, activeSession.capturedFrameCount(), activeSession.isFrameALocked()));

            WidgetSnapshotDumper.TargetMeta target = activeSession.target();
            String certShort = target.certificateSha256().length() >= 12
                    ? target.certificateSha256().substring(0, 12) + "…" : "未读取";
            String layoutNow = live != null && !live.rootLayout().isEmpty()
                    ? live.rootLayout() : target.initialLayout();
            metaSummary.setText("目标包：" + target.packageName()
                    + " (" + (target.officialVersionName().isEmpty() ? "?" : target.officialVersionName())
                    + " / " + target.officialVersionCode() + ")\n"
                    + "证书 SHA-256：" + certShort
                    + " · 布局：" + (layoutNow.isEmpty() ? "待渲染" : layoutNow));
            frameSummary.setText(activeSession.summaryLine());
            jsonPreview.setText(activeSession.toJsonString(2));
        };
        refreshWorkstationUi = syncUi;

        redirectCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (activeSession != null) {
                activeSession.setRedirectedToOfficialApp(isChecked);
                syncUi.run();
            }
        });

        addChipButton(actionRow, palette, "重新自动抓帧", 0, () -> {
            if (activeSession == null) return;
            activeSession.resetCapturedFrames();
            autoCaptureNow(sandboxMode);
            syncUi.run();
            activity.toast("已重置抓帧记录，继续自动监听组件变化");
        });
        addChipButton(actionRow, palette, "复制 JSON", 8, () -> {
            if (activeSession == null) return;
            ensureFallbackFrameBeforeExport(sandboxMode);
            copySnapshotToClipboard(activeSession.toJsonString(2));
        });

        if (sandboxMode && probeWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(probeWidgetId);
            if (info != null && info.configure != null) {
                addChipButton(actionRow, palette, "官方配置页", 8, () -> launchProbeConfigure(info));
            }
            addChipButton(actionRow, palette, "换其他组件", 8, this::showProviderPicker);
        }

        syncUi.run();

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(sandboxMode ? "未收录品牌探测沙盒" : app.brand.name + "适配诊断快照")
                .setView(scroll)
                .setPositiveButton("导出文件", (d, w) -> exportSnapshotFile())
                .setNegativeButton("关闭", null);
        if (sandboxMode) {
            builder.setNeutralButton("释放沙盒", (d, w) -> {
                releaseProbeWidget();
                activity.toast("已释放沙盒小组件绑定");
            });
        }
        workstationDialog = builder.show();
        workstationDialog.setOnDismissListener(d -> {
            if (probeView != null && probeView.getParent() instanceof ViewGroup parent) {
                parent.removeView(probeView);
            }
            refreshWorkstationUi = null;
        });
        ThemeDialogs.bindRotaryScroll(workstationDialog, scroll);
    }

    private void addChipButton(LinearLayout row, ThemeStyles.Palette palette, String title,
                               int marginStartDp, Runnable onClick) {
        Button btn = new Button(row.getContext());
        btn.setText(title);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTextColor(palette.ink());
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setMinHeight(dp(36));
        btn.setMinimumHeight(dp(36));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(palette.control());
        fill.setCornerRadius(dp(10));
        fill.setStroke(dp(1), palette.border());
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(10));
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf((palette.accent() & 0x00ffffff) | 0x26000000), fill, mask));
        btn.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (marginStartDp > 0) lp.setMarginStart(dp(marginStartDp));
        row.addView(btn, lp);
    }

    private void copySnapshotToClipboard(String json) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            activity.toast("无法访问系统剪贴板");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控零隐私适配快照", json));
        activity.toast("已复制脱敏快照 JSON");
    }

    private void ensureFallbackFrameBeforeExport(boolean sandboxMode) {
        if (activeSession == null) return;
        if (activeSession.frameA() == null || activeSession.isSkeletonFallback()) {
            WidgetSnapshotDumper.FrameSnapshot latest = sampleCurrentFrame(sandboxMode, "frame_a");
            if (latest != null) {
                latestLiveFrame = latest;
                activeSession.autoIngestFrame(latest, SystemClock.elapsedRealtime());
            }
        }
        if (activeSession.isSkeletonFallback()) {
            activity.toast("当前仍停在初始帧，已作为骨架帧导出（不拦截）");
        }
    }

    private void exportSnapshotFile() {
        if (activeSession == null) return;
        ensureFallbackFrameBeforeExport(activeWorkstationSandboxMode);
        String payload = activeSession.toJsonString(2);
        pendingExportPayload = payload;
        String pkg = activeSession.target().packageName();
        String slug = pkg.isEmpty() ? "widget" : pkg.replaceAll("[^A-Za-z0-9._\\-]", "_");
        String fileName = "pcc-snapshot-" + slug + "-" + FILE_STAMP.format(LocalDateTime.now()) + ".pccsnap.json";
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, fileName);
        try {
            activity.startActivityForResult(create, EXPORT_SNAPSHOT_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            copySnapshotToClipboard(payload);
            activity.toast("当前系统不支持文件选择器，已将快照复制到剪贴板");
        }
    }

    private void dismissDialogs() {
        refreshWorkstationUi = null;
        if (pickerDialog != null && pickerDialog.isShowing()) {
            pickerDialog.dismiss();
        }
        pickerDialog = null;
        if (workstationDialog != null && workstationDialog.isShowing()) {
            workstationDialog.dismiss();
        }
        workstationDialog = null;
    }

    private void layoutProbeView() {
        if (probeView == null) return;
        if (probeView.getWidth() > 0 && probeView.getHeight() > 0 && !probeView.isLayoutRequested()) return;
        int width = probeView.getWidth() > 0 ? probeView.getWidth() : dp(probeWidthDp());
        int height = probeView.getHeight() > 0 ? probeView.getHeight() : dp(PROBE_HEIGHT_DP);
        int left = probeView.getLeft();
        int top = probeView.getTop();
        probeView.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        probeView.layout(left, top, left + width, top + height);
    }

    private int probeWidthDp() {
        return Math.max(1, activity.getResources().getConfiguration().screenWidthDp
                - 2 * GalaxyWidgets.screenPaddingDp(activity));
    }

    private Bundle probeWidgetOptions() {
        int width = probeWidthDp();
        Bundle options = new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, PROBE_HEIGHT_DP);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, PROBE_HEIGHT_DP);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,
                AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN);
        return options;
    }

    private int dp(int value) {
        return Math.round(activity.getResources().getDisplayMetrics().density * value);
    }
}
