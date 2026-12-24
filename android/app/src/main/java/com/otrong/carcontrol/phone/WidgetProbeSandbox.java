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
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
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

import org.json.JSONException;
import org.json.JSONObject;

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
 * brands sample desensitized {@code .pccsnap.json} structure bundles and return directly into the
 * {@link FeedbackDialog} workflow without installing an APK unpacker.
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
    private static final long AUTO_CAPTURE_DEBOUNCE_MS = WidgetSnapshotDumper.DEFAULT_AUTO_CAPTURE_DEBOUNCE_MS;

    private record FeedbackReturnContext(
            FeedbackUploader.Category category,
            String draftSummary,
            String draftContact
    ) {}

    private final MainActivity activity;
    private final GarageApp app;
    private final SharedPreferences prefs;
    private final ThemeDialogs dialogs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AppWidgetManager manager;
    private final AppWidgetHost probeHost;
    private final WidgetConfigurationPolicy.ConfigureSession configureSession =
            new WidgetConfigurationPolicy.ConfigureSession();
    private final FeedbackDialog.Host feedbackHostBridge;

    private int pendingProbeBindId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private int probeWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private ProbeHostedView probeView;
    private boolean probeListening;

    private WidgetSnapshotDumper.Session activeBrandSession;
    private WidgetSnapshotDumper.Session probeSandboxSession;
    private WidgetSnapshotDumper.FrameSnapshot latestActiveLiveFrame;
    private WidgetSnapshotDumper.FrameSnapshot latestProbeLiveFrame;
    private boolean activeWorkstationSandboxMode = true;
    private FeedbackReturnContext pendingFeedbackReturn;
    private Runnable pendingAutoCapture;
    private String pendingExportPayload = "";
    private AlertDialog pickerDialog;
    private AlertDialog workstationDialog;
    private Runnable refreshWorkstationUi;

    record ProviderEntry(AppWidgetProviderInfo info, String appLabel, String widgetLabel,
                         String packageName, String providerClass, int minWidthDp, int minHeightDp,
                         boolean hasConfigure, BrandDirectory.ExistingBrandMatch existingMatch, boolean systemApp) {
        boolean knownBrand() {
            return existingMatch != null;
        }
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
        this.feedbackHostBridge = new FeedbackDialog.Host() {
            @Override public String activeBrandSnapshotJson() {
                return captureActiveBrandSnapshotJson();
            }

            @Override public String probeSandboxSnapshotJson() {
                return captureProbeSandboxSnapshotJson();
            }

            @Override public void launchUnlistedProbeFlow(String draftSummary,
                                                          String draftContact,
                                                          boolean forcePicker) {
                openUnlistedProbeForFeedback(draftSummary, draftContact, forcePicker);
            }

            @Override public void launchActiveBrandMultiFrameFlow(String draftSummary, String draftContact) {
                openActiveBrandMultiFrameForFeedback(draftSummary, draftContact);
            }

            @Override public void exportSnapshotFile(String snapshotJson, String slugHint) {
                exportRawSnapshotJson(snapshotJson, slugHint);
            }

            @Override public BrandDirectory.ExistingBrandMatch findExistingBrandForUnlisted(
                    String packageName, String summaryText) {
                return activity.findExistingBrandForUnlisted(packageName, summaryText);
            }

            @Override public void onExistingBrandRedirect(
                    BrandDirectory.ExistingBrandMatch match, boolean openQuark) {
                pendingFeedbackReturn = null;
                activity.openBrandCenterForExistingMatch(match);
                if (openQuark) {
                    activity.openQuarkBrandPacks();
                }
            }
        };
        restoreSavedProbeIfValid();
    }

    FeedbackDialog.Host feedbackHost() {
        return feedbackHostBridge;
    }

    /**
     * Opens the unified feedback dialog with live current-widget snapshot support and unlisted
     * brand probe sandbox workflow integration.
     */
    void openFeedback(FeedbackUploader.Category initialCategory, String initialSummary) {
        pendingFeedbackReturn = null;
        FeedbackUploader.Category cat = initialCategory == null
                ? FeedbackUploader.Category.CONTROL
                : initialCategory;
        FeedbackDialog.show(activity, app, dialogs, feedbackHostBridge,
                "", cat, initialSummary == null ? "" : initialSummary, "", true);
    }

    /**
     * Launches the guided unlisted-brand probe sandbox workflow that returns directly to
     * {@link FeedbackDialog} under {@link FeedbackUploader.Category#BRAND_ADAPT}.
     */
    void openUnlistedProbeForFeedback(String draftSummary, String draftContact, boolean forcePicker) {
        pendingFeedbackReturn = new FeedbackReturnContext(
                FeedbackUploader.Category.BRAND_ADAPT,
                draftSummary == null ? "" : draftSummary,
                draftContact == null ? "" : draftContact);
        restoreSavedProbeIfValid();
        if (!forcePicker && hasActiveProbeWidget()) {
            ensureProbeSessionInitialized();
            showWorkstationDialog(true);
        } else {
            showProviderPicker();
        }
    }

    /**
     * Launches the multi-frame snapshot workstation for the currently bound active brand widget and
     * returns directly to {@link FeedbackDialog} under {@link FeedbackUploader.Category#CONTROL}.
     */
    void openActiveBrandMultiFrameForFeedback(String draftSummary, String draftContact) {
        if (app.needsBrandSelection() || app.widgets == null || app.widgets.primary() == null) {
            openFeedback(FeedbackUploader.Category.CONTROL, draftSummary);
            return;
        }
        pendingFeedbackReturn = new FeedbackReturnContext(
                FeedbackUploader.Category.CONTROL,
                draftSummary == null ? "" : draftSummary,
                draftContact == null ? "" : draftContact);
        openActiveBrandSnapshotInternal();
    }

    /**
     * Captures a sanitized {@code .pccsnap.json} snapshot of the currently bound active-brand
     * official widget (reusing an existing multi-frame {@code ACTIVE_BRAND} session when available).
     */
    String captureActiveBrandSnapshotJson() {
        if (app == null || app.needsBrandSelection() || app.widgets == null) return "";
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return "";

        if (activeBrandSession != null
                && app.brand.packageName.equals(activeBrandSession.target().packageName())) {
            if (activeBrandSession.frameA() == null || activeBrandSession.isSkeletonFallback()) {
                WidgetSnapshotDumper.FrameSnapshot fresh =
                        app.widgets.captureSnapshotFrame(card, "frame_a", activeBrandSession.sessionSalt());
                if (fresh != null) {
                    latestActiveLiveFrame = fresh;
                    activeBrandSession.autoIngestFrame(fresh, SystemClock.elapsedRealtime());
                }
            }
            if (activeBrandSession.capturedFrameCount() > 0) {
                return activeBrandSession.toJsonString(0);
            }
        }

        AppWidgetProviderInfo info = app.widgets.cardProviderInfo(card);
        WidgetSnapshotDumper.EnvMeta env = app.widgets.captureSnapshotEnv();
        WidgetSnapshotDumper.TargetMeta target = WidgetSnapshotDumper.inspectTargetMeta(
                activity, "ACTIVE_BRAND", app.brand.id, app.brand.packageName, app.brand.provider, info);
        WidgetSnapshotDumper.Session ephemeral = new WidgetSnapshotDumper.Session(env, target);
        WidgetSnapshotDumper.FrameSnapshot frame =
                app.widgets.captureSnapshotFrame(card, "frame_a", ephemeral.sessionSalt());
        if (frame == null) return "";
        ephemeral.setFrameA(frame);
        return ephemeral.toJsonString(0);
    }

    /**
     * Returns the latest sanitized {@code .pccsnap.json} snapshot from the unlisted-brand probe
     * sandbox if an unlisted widget is currently mounted or has been sampled in this session.
     */
    String captureProbeSandboxSnapshotJson() {
        restoreSavedProbeIfValid();
        if (hasActiveProbeWidget()) {
            ensureProbeSessionInitialized();
            if (probeSandboxSession != null
                    && (probeSandboxSession.frameA() == null || probeSandboxSession.isSkeletonFallback())) {
                WidgetSnapshotDumper.FrameSnapshot fresh = sampleCurrentFrame(true, "frame_a");
                if (fresh != null) {
                    latestProbeLiveFrame = fresh;
                    probeSandboxSession.autoIngestFrame(fresh, SystemClock.elapsedRealtime());
                }
            }
        }
        if (probeSandboxSession != null && probeSandboxSession.capturedFrameCount() > 0) {
            return probeSandboxSession.toJsonString(0);
        }
        return "";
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
                restorePendingFeedbackOnCancel();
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
        pendingFeedbackReturn = null;
        openActiveBrandSnapshotInternal();
    }

    private void openActiveBrandSnapshotInternal() {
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

        if (activeBrandSession == null
                || !app.brand.packageName.equals(activeBrandSession.target().packageName())) {
            activeBrandSession = new WidgetSnapshotDumper.Session(env, target);
            WidgetSnapshotDumper.FrameSnapshot first =
                    app.widgets.captureSnapshotFrame(card, "frame_a", activeBrandSession.sessionSalt());
            if (first != null) {
                latestActiveLiveFrame = first;
                activeBrandSession.setFrameA(first);
            }
        } else if (activeBrandSession.frameA() == null) {
            WidgetSnapshotDumper.FrameSnapshot first =
                    app.widgets.captureSnapshotFrame(card, "frame_a", activeBrandSession.sessionSalt());
            if (first != null) {
                latestActiveLiveFrame = first;
                activeBrandSession.setFrameA(first);
            }
        }

        showWorkstationDialog(false);
    }

    /**
     * Opens the isolated read-only widget probe sandbox for unlisted / unadapted vehicle apps.
     */
    void openProbeSandbox() {
        pendingFeedbackReturn = null;
        restoreSavedProbeIfValid();
        if (hasActiveProbeWidget()) {
            ensureProbeSessionInitialized();
            showWorkstationDialog(true);
        } else {
            showProviderPicker();
        }
    }

    private WidgetSnapshotDumper.Session sessionFor(boolean sandboxMode) {
        return sandboxMode ? probeSandboxSession : activeBrandSession;
    }

    private WidgetSnapshotDumper.FrameSnapshot latestLiveFor(boolean sandboxMode) {
        return sandboxMode ? latestProbeLiveFrame : latestActiveLiveFrame;
    }

    private void setLatestLiveFor(boolean sandboxMode, WidgetSnapshotDumper.FrameSnapshot frame) {
        if (sandboxMode) {
            latestProbeLiveFrame = frame;
        } else {
            latestActiveLiveFrame = frame;
        }
    }

    private void restorePendingFeedbackOnCancel() {
        FeedbackReturnContext ctx = pendingFeedbackReturn;
        if (ctx == null) return;
        pendingFeedbackReturn = null;
        FeedbackDialog.show(activity, app, dialogs, feedbackHostBridge,
                "", ctx.category(), ctx.draftSummary(), ctx.draftContact(), true);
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
        latestProbeLiveFrame = null;
        probeSandboxSession = null;
        prefs.edit().remove(PREF_PROBE_WIDGET_ID).apply();
    }

    private void showProviderPicker() {
        dismissDialogs();
        List<ProviderEntry> allProviders = loadInstalledProviders();
        if (allProviders.isEmpty()) {
            activity.toast("未在系统中枚举到可绑定的桌面小组件");
            restorePendingFeedbackOnCancel();
            return;
        }

        boolean inFeedbackFlow = pendingFeedbackReturn != null;
        ThemeStyles.Palette palette = dialogs.palette();
        Context ctx = dialogs.context();

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(4), dp(20), dp(8));

        TextView intro = new TextView(ctx);
        intro.setText(inFeedbackFlow
                ? "第 1/2 步：选择车企官方 4×2 车控小组件（请先在官方 App 登录并绑车）。绑定后会自动采集零隐私结构快照并返回反馈窗口。"
                : "选择车企官方 4×2 车控小组件进入只读探测沙盒（先在官方 App 登录并绑车）。沙盒不开启任何自动车控或穿戴联动。");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        intro.setTextColor(inFeedbackFlow ? palette.accent() : palette.muted());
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
        listView.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        listView.setDividerHeight(dp(6));
        listView.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        listView.setVerticalScrollBarEnabled(false);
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
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                int rowFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
                int rowStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
                float rowStrokePx = rowStroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
                row.setBackground(new MiuixUiPrimitives.SquircleDrawable(rowFill, rowStroke, dp(14), rowStrokePx));

                TextView title = new TextView(ctx);
                String tag = item.existingMatch() != null
                        ? item.existingMatch().pickerBadgeTag()
                        : (item.systemApp() ? " [系统]" : " [未收录]");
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

        final boolean[] choosingItem = new boolean[]{false};
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= filtered.size()) return;
            ProviderEntry chosen = filtered.get(position);
            choosingItem[0] = true;
            if (pickerDialog != null) pickerDialog.dismiss();
            if (inFeedbackFlow && chosen.existingMatch() != null) {
                activity.showExistingBrandGuideDialog(chosen.existingMatch(), this::restorePendingFeedbackOnCancel);
                return;
            }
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
                .setTitle(inFeedbackFlow ? "选择未收录品牌小组件" : "未收录品牌探测沙盒")
                .setView(container)
                .setNegativeButton(inFeedbackFlow ? "返回反馈" : "取消", (d, w) -> {
                    if (!choosingItem[0]) restorePendingFeedbackOnCancel();
                })
                .show();
        pickerDialog.setOnCancelListener(d -> {
            if (!choosingItem[0]) restorePendingFeedbackOnCancel();
        });
        ThemeDialogs.bindRotaryScroll(pickerDialog, listView);
    }

    private List<ProviderEntry> loadInstalledProviders() {
        PackageManager pm = activity.getPackageManager();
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
                    activity.findExistingBrandByPackage(pkg),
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
            restorePendingFeedbackOnCancel();
        }
    }

    private void finishProbeBind(int id, boolean autoLaunchConfigure) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info == null || info.provider == null) {
            probeHost.deleteAppWidgetId(id);
            stopProbeListening();
            activity.toast("沙盒小组件绑定未完成");
            restorePendingFeedbackOnCancel();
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
        if (probeSandboxSession == null
                || !pkg.equals(probeSandboxSession.target().packageName())
                || !provider.equals(probeSandboxSession.target().provider())) {
            WidgetSnapshotDumper.EnvMeta env =
                    WidgetSnapshotDumper.captureEnv(activity, probeWidthDp(), PROBE_HEIGHT_DP);
            WidgetSnapshotDumper.TargetMeta target = WidgetSnapshotDumper.inspectTargetMeta(
                    activity, "PROBE_SANDBOX", "UNLISTED", pkg, provider, info);
            probeSandboxSession = new WidgetSnapshotDumper.Session(env, target);
            latestProbeLiveFrame = null;
            autoCaptureNow(true);
        }
    }

    private WidgetSnapshotDumper.FrameSnapshot sampleCurrentFrame(boolean sandboxMode, String label) {
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return null;
        if (sandboxMode) {
            if (probeView == null) return null;
            layoutProbeView();
            boolean night = (activity.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            return WidgetSnapshotDumper.captureViewFrame(
                    probeView, label, probeView.layout, probeView.revision, night, session.sessionSalt());
        }
        if (app.widgets == null) return null;
        GalaxyWidgets.Card card = app.widgets.primary();
        if (card == null) return null;
        return app.widgets.captureSnapshotFrame(card, label, session.sessionSalt());
    }

    private void scheduleAutoCapture(boolean sandboxMode) {
        if (sessionFor(sandboxMode) == null || sandboxMode != activeWorkstationSandboxMode) return;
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
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return null;
        WidgetSnapshotDumper.FrameSnapshot captured = sampleCurrentFrame(sandboxMode, "frame_a");
        if (captured == null) return null;
        setLatestLiveFor(sandboxMode, captured);
        return session.autoIngestFrame(captured, SystemClock.elapsedRealtime());
    }

    private void completeWorkstationToFeedback(boolean sandboxMode) {
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return;
        ensureFallbackFrameBeforeExport(sandboxMode);
        String snapJson = session.toJsonString(0);
        FeedbackUploader.SnapshotBrief brief = FeedbackUploader.inspectSnapshot(snapJson);

        FeedbackReturnContext returnCtx = pendingFeedbackReturn;
        pendingFeedbackReturn = null;

        FeedbackUploader.Category targetCat = returnCtx != null
                ? returnCtx.category()
                : (sandboxMode
                        ? FeedbackUploader.Category.BRAND_ADAPT
                        : FeedbackUploader.Category.CONTROL);
        String existingDraft = returnCtx != null ? returnCtx.draftSummary() : "";
        String existingContact = returnCtx != null ? returnCtx.draftContact() : "";

        String mergedSummary;
        if (targetCat == FeedbackUploader.Category.BRAND_ADAPT) {
            mergedSummary = FeedbackUploader.buildUnlistedAdaptPrefill(brief, existingDraft);
        } else {
            String activeName = (!app.needsBrandSelection() && app.brand != null) ? app.brand.name : "";
            mergedSummary = FeedbackUploader.buildControlSnapshotPrefill(brief, activeName, existingDraft);
        }

        dismissDialogs();
        FeedbackDialog.show(activity, app, dialogs, feedbackHostBridge,
                snapJson, targetCat, mergedSummary, existingContact, true);
    }

    private void showWorkstationDialog(boolean sandboxMode) {
        dismissDialogs();
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return;
        activeWorkstationSandboxMode = sandboxMode;
        if (sandboxMode) {
            startProbeListening();
        }

        boolean inFeedbackFlow = pendingFeedbackReturn != null;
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
        int glassFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int glassStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float glassStrokePx = glassStroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        liveStatusBar.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                glassFill, glassStroke, dp(14), glassStrokePx));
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
        safetyNotice.setText("零隐私脱敏承诺：车牌、车架号(VIN)、手机号、昵称、定位地址与车型大图均已在本地抹除。下方为即将上报/导出的完整 JSON 明文。");
        safetyNotice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        safetyNotice.setTextColor(palette.muted());
        safetyNotice.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams safetyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        safetyLp.topMargin = dp(6);
        body.addView(safetyNotice, safetyLp);

        if (sandboxMode && probeView != null) {
            TextView liveLabel = new TextView(ctx);
            liveLabel.setText("只读沙盒实时组件预览（可点刷新/按钮触发多帧对比，不开启自动车控）");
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
        redirectCheck.setChecked(session.redirectedToOfficialApp());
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
        jsonPreview.setBackground(new MiuixUiPrimitives.SquircleDrawable(
                glassFill, glassStroke, dp(15), glassStrokePx));
        jsonPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewLp.topMargin = dp(10);
        body.addView(jsonPreview, previewLp);

        Runnable syncUi = () -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur == null) return;
            WidgetSnapshotDumper.FrameSnapshot latestLive = latestLiveFor(sandboxMode);
            WidgetSnapshotDumper.FrameSnapshot live = latestLive != null
                    ? latestLive
                    : (cur.frameC() != null ? cur.frameC()
                    : (cur.frameB() != null ? cur.frameB() : cur.frameA()));
            liveStatusBar.setText(WidgetSnapshotDumper.statusBarText(live));
            guidanceBanner.setText(WidgetSnapshotDumper.guidanceMessage(
                    live, cur.capturedFrameCount(), cur.isFrameALocked()));

            WidgetSnapshotDumper.TargetMeta target = cur.target();
            String certShort = target.certificateSha256().length() >= 12
                    ? target.certificateSha256().substring(0, 12) + "…" : "未读取";
            String layoutNow = live != null && !live.rootLayout().isEmpty()
                    ? live.rootLayout() : target.initialLayout();
            String labelPrefix = target.appLabel().isEmpty() ? "" : (target.appLabel() + " · ");
            metaSummary.setText("目标应用：" + labelPrefix + target.packageName()
                    + " (" + (target.officialVersionName().isEmpty() ? "?" : target.officialVersionName())
                    + " / " + target.officialVersionCode() + ")\n"
                    + "证书 SHA-256：" + certShort
                    + " · 布局：" + (layoutNow.isEmpty() ? "待渲染" : layoutNow));
            frameSummary.setText(cur.summaryLine());
            jsonPreview.setText(cur.toJsonString(2));
        };
        refreshWorkstationUi = syncUi;

        redirectCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur != null) {
                cur.setRedirectedToOfficialApp(isChecked);
                syncUi.run();
            }
        });

        addChipButton(actionRow, palette, "重新自动抓帧", 0, () -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur == null) return;
            cur.resetCapturedFrames();
            autoCaptureNow(sandboxMode);
            syncUi.run();
            activity.toast("已重置抓帧记录，继续自动监听组件变化");
        });
        addChipButton(actionRow, palette, "复制 JSON", 8, () -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur == null) return;
            ensureFallbackFrameBeforeExport(sandboxMode);
            copySnapshotToClipboard(cur.toJsonString(2));
        });
        if (inFeedbackFlow) {
            addChipButton(actionRow, palette, "导出文件", 8, () -> exportSnapshotFile(sandboxMode));
        } else {
            addChipButton(actionRow, palette, sandboxMode ? "一键上报适配" : "一键反馈异常", 8,
                    () -> completeWorkstationToFeedback(sandboxMode));
        }

        final boolean[] navigatingWithinFlow = new boolean[]{false};
        if (sandboxMode && probeWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(probeWidgetId);
            if (info != null && info.configure != null) {
                addChipButton(actionRow, palette, "官方配置页", 8, () -> launchProbeConfigure(info));
            }
            addChipButton(actionRow, palette, "换其他组件", 8, () -> {
                navigatingWithinFlow[0] = true;
                showProviderPicker();
            });
        }

        syncUi.run();

        String dialogTitle = sandboxMode
                ? (inFeedbackFlow ? "第 2/2 步 · 采集未收录品牌快照" : "未收录品牌探测沙盒")
                : app.brand.name + "适配诊断快照";

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(dialogTitle)
                .setView(scroll);
        if (inFeedbackFlow) {
            builder.setPositiveButton("带快照去提交", (d, w) -> {
                navigatingWithinFlow[0] = true;
                completeWorkstationToFeedback(sandboxMode);
            });
            builder.setNegativeButton("返回反馈", (d, w) -> {
                navigatingWithinFlow[0] = true;
                restorePendingFeedbackOnCancel();
            });
        } else {
            builder.setPositiveButton("导出文件", (d, w) -> exportSnapshotFile(sandboxMode));
            builder.setNegativeButton("关闭", null);
        }
        if (sandboxMode) {
            builder.setNeutralButton("释放沙盒", (d, w) -> {
                navigatingWithinFlow[0] = true;
                releaseProbeWidget();
                activity.toast("已释放沙盒小组件绑定");
                restorePendingFeedbackOnCancel();
            });
        }
        workstationDialog = builder.show();
        workstationDialog.setOnCancelListener(d -> {
            if (!navigatingWithinFlow[0]) {
                restorePendingFeedbackOnCancel();
            }
        });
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
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf((palette.accent() & 0x00ffffff) | 0x26000000),
                new MiuixUiPrimitives.SquircleDrawable(
                        palette.control(), palette.border(), dp(14), Math.max(1f, dp(1))),
                new MiuixUiPrimitives.SquircleDrawable(Color.WHITE, 0, dp(14), 0f)));
        MiuixUiPrimitives.attachSpringPress(btn);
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
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return;
        if (session.frameA() == null || session.isSkeletonFallback()) {
            WidgetSnapshotDumper.FrameSnapshot latest = sampleCurrentFrame(sandboxMode, "frame_a");
            if (latest != null) {
                setLatestLiveFor(sandboxMode, latest);
                session.autoIngestFrame(latest, SystemClock.elapsedRealtime());
            }
        }
        if (session.isSkeletonFallback()) {
            activity.toast("当前仍停在初始帧，已作为骨架帧附带（不拦截）");
        }
    }

    private void exportSnapshotFile(boolean sandboxMode) {
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return;
        ensureFallbackFrameBeforeExport(sandboxMode);
        exportRawSnapshotJson(session.toJsonString(2), session.target().packageName());
    }

    void exportRawSnapshotJson(String jsonText, String slugHint) {
        if (jsonText == null || jsonText.isBlank()) return;
        String formatted = jsonText;
        try {
            formatted = new JSONObject(jsonText).toString(2);
        } catch (JSONException ignored) {
            // Keep provided text.
        }
        pendingExportPayload = formatted;
        String rawSlug = slugHint == null ? "" : slugHint.trim();
        String slug = rawSlug.isEmpty() ? "widget" : rawSlug.replaceAll("[^A-Za-z0-9._\\-]", "_");
        String fileName = "pcc-snapshot-" + slug + "-" + FILE_STAMP.format(LocalDateTime.now()) + ".pccsnap.json";
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, fileName);
        try {
            activity.startActivityForResult(create, EXPORT_SNAPSHOT_REQUEST);
        } catch (ActivityNotFoundException unavailable) {
            copySnapshotToClipboard(formatted);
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

    String latestCapturedSnapshotJson() {
        if (probeSandboxSession != null && probeSandboxSession.capturedFrameCount() > 0) {
            return probeSandboxSession.toJsonString(0);
        }
        if (activeBrandSession != null && activeBrandSession.capturedFrameCount() > 0) {
            return activeBrandSession.toJsonString(0);
        }
        return "";
    }
}
