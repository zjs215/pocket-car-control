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
import android.graphics.drawable.Drawable;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Read-only diagnostic snapshot workstation for the currently bound official widget as well as an
 * isolated {@link AppWidgetHost} sandbox ({@code PROBE_HOST_ID}) that guides owners of unlisted car
 * brands to preview, verify, and sample the right {@code 4×2}/{@code 4×4} vehicle-control widget
 * and return directly into {@link FeedbackDialog}.
 */
final class WidgetProbeSandbox {
    static final int PROBE_HOST_ID = 0x2f505242;
    static final int PROBE_BIND_REQUEST = MainActivityRequestCodes.PROBE_BIND_REQUEST;
    static final int PROBE_CONFIGURE_REQUEST = MainActivityRequestCodes.PROBE_CONFIGURE_REQUEST;
    static final int EXPORT_SNAPSHOT_REQUEST = MainActivityRequestCodes.PROBE_EXPORT_SNAPSHOT_REQUEST;

    private static final int DEFAULT_PROBE_HEIGHT_DP = 172;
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

    record ProviderEntry(
            AppWidgetProviderInfo info,
            UnlistedWidgetAdvisor.CandidateInput input,
            UnlistedWidgetAdvisor.CandidateAdvice advice,
            BrandDirectory.ExistingBrandMatch existingMatch
    ) {
        String appLabel() { return input.appLabel(); }
        String widgetLabel() { return input.widgetLabel(); }
        String packageName() { return input.packageName(); }
        String providerClass() { return input.providerClass(); }
        String initialLayout() { return input.initialLayout(); }
        boolean hasConfigure() { return input.hasConfigure(); }
        boolean knownBrand() { return existingMatch != null; }

        boolean matchesQuery(String queryLower) {
            if (queryLower == null || queryLower.isEmpty()) return true;
            return appLabel().toLowerCase(Locale.ROOT).contains(queryLower)
                    || widgetLabel().toLowerCase(Locale.ROOT).contains(queryLower)
                    || packageName().toLowerCase(Locale.ROOT).contains(queryLower)
                    || providerClass().toLowerCase(Locale.ROOT).contains(queryLower)
                    || advice.grid().gridBadge().toLowerCase(Locale.ROOT).contains(queryLower);
        }
    }

    private record InstalledProviderCatalog(
            List<ProviderEntry> orderedEntries,
            List<ProviderEntry> byOriginalIndex,
            List<UnlistedWidgetAdvisor.CandidateInput> rawInputs,
            List<UnlistedWidgetAdvisor.CandidateAdvice> rawAdvices
    ) {}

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

            @Override public UnlistedWidgetAdvisor.SnapshotAudit auditUnlistedSnapshot(String snapshotJson) {
                return auditSnapshotWithInstalledCatalog(snapshotJson);
            }

            @Override public void launchRecommendedSiblingForPackage(String packageName,
                                                                     String draftSummary,
                                                                     String draftContact) {
                bindRecommendedSiblingFromFeedback(packageName, draftSummary, draftContact);
            }

            @Override public boolean openTargetOfficialApp(String packageName) {
                return launchTargetOfficialApp(packageName);
            }
        };
        restoreSavedProbeIfValid();
    }

    FeedbackDialog.Host feedbackHost() {
        return feedbackHostBridge;
    }

    UnlistedWidgetAdvisor.SnapshotAudit auditSnapshotWithInstalledCatalog(String snapshotJson) {
        float density = activity.getResources().getDisplayMetrics().density;
        InstalledProviderCatalog catalog = loadInstalledProviderCatalog();
        return UnlistedWidgetAdvisor.auditSnapshot(
                snapshotJson, density, catalog.rawInputs(), catalog.rawAdvices());
    }

    private void bindRecommendedSiblingFromFeedback(String packageName,
                                                    String draftSummary,
                                                    String draftContact) {
        pendingFeedbackReturn = new FeedbackReturnContext(
                FeedbackUploader.Category.BRAND_ADAPT,
                draftSummary == null ? "" : draftSummary,
                draftContact == null ? "" : draftContact);
        ProviderEntry best = findBestRecommendedEntryForPackage(packageName);
        if (best != null) {
            startProbeBind(best.info());
        } else {
            showProviderPicker();
        }
    }

    private ProviderEntry findBestRecommendedEntryForPackage(String packageName) {
        if (packageName == null || packageName.isBlank()) return null;
        InstalledProviderCatalog catalog = loadInstalledProviderCatalog();
        for (ProviderEntry entry : catalog.orderedEntries()) {
            if (packageName.equals(entry.packageName())
                    && entry.advice().tier() == UnlistedWidgetAdvisor.Tier.RECOMMENDED) {
                return entry;
            }
        }
        return null;
    }

    boolean launchTargetOfficialApp(String packageName) {
        if (packageName == null || packageName.isBlank()) return false;
        PackageManager pm = activity.getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(packageName.trim());
        if (launch == null) {
            activity.toast("未找到该应用的可启动入口，请手动从桌面打开官方 App");
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(launch);
            return true;
        } catch (RuntimeException failed) {
            activity.toast("无法拉起官方 App：" + failed.getMessage());
            return false;
        }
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

        boolean observedRedirect = app.widgets.observedActivityRedirectInSession();
        if (activeBrandSession != null
                && app.brand.packageName.equals(activeBrandSession.target().packageName())) {
            if (observedRedirect && !activeBrandSession.redirectedToOfficialApp()) {
                activeBrandSession.setRedirectedToOfficialApp(true);
            }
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
        ephemeral.setRedirectedToOfficialApp(observedRedirect);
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
        } else if (hasActiveProbeWidget() && workstationDialog != null && workstationDialog.isShowing()) {
            // Re-sample automatically when returning from official OEM app login/refresh.
            main.postDelayed(() -> {
                if (probeView != null) {
                    layoutProbeView();
                    autoCaptureNow(true);
                    if (refreshWorkstationUi != null) refreshWorkstationUi.run();
                }
            }, 500L);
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
        int targetHeightDp = resolveRecommendedHeightDp(info);
        try {
            manager.updateAppWidgetOptions(id, probeWidgetOptions(targetHeightDp));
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
        InstalledProviderCatalog catalog = loadInstalledProviderCatalog();
        List<ProviderEntry> allProviders = catalog.orderedEntries();
        if (allProviders.isEmpty()) {
            activity.toast("未在系统中枚举到可绑定的桌面小组件");
            restorePendingFeedbackOnCancel();
            return;
        }

        boolean inFeedbackFlow = pendingFeedbackReturn != null;
        ThemeStyles.Palette palette = dialogs.palette();
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        Context ctx = dialogs.context();

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(4), dp(20), dp(8));

        TextView intro = new TextView(ctx);
        intro.setText(inFeedbackFlow
                ? "第 1/2 步：请优先选同时显示「续航/电量 + 车锁/空调按钮」的 4×2 或 4×4 卡片（避开 2×2 小图标或电站/资讯卡）。点右侧「预览」可先核对外观。"
                : "选择车企官方 4×2 / 4×4 车控小组件进入只读探测沙盒（先在官方 App 登录并绑车）。可点右侧「预览」先查看卡片样式。");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f);
        intro.setTextColor(inFeedbackFlow ? palette.accent() : palette.muted());
        intro.setLineSpacing(dp(2), 1f);
        container.addView(intro);

        EditText searchInput = new EditText(ctx);
        searchInput.setHint("搜索车企应用名、小组件名或尺寸（如 4×2）…");
        searchInput.setSingleLine(true);
        dialogs.styleInput(searchInput);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(8);
        container.addView(searchInput, searchLp);

        // Filter capsule tabs: 推荐车控卡 / 全部未收录 / 含已支持/系统
        UnlistedWidgetAdvisor.PickerFilter[] filters = UnlistedWidgetAdvisor.PickerFilter.values();
        int[] filterCounts = new int[filters.length];
        for (ProviderEntry entry : allProviders) {
            for (int f = 0; f < filters.length; f++) {
                if (entry.advice().matchesFilter(filters[f])) {
                    filterCounts[f]++;
                }
            }
        }
        final UnlistedWidgetAdvisor.PickerFilter[] activeFilter = new UnlistedWidgetAdvisor.PickerFilter[]{
                UnlistedWidgetAdvisor.defaultFilterFor(catalog.rawAdvices())
        };

        LinearLayout filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] filterTabs = new TextView[filters.length];
        for (int i = 0; i < filters.length; i++) {
            String tabText = filters[i].label + " (" + filterCounts[i] + ")";
            TextView tab = SnapshotPreviewView.makeCapsuleTab(
                    ctx, tabText, filters[i] == activeFilter[0], dialogs);
            filterTabs[i] = tab;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tlp.setMarginStart(dp(6));
            filterRow.addView(tab, tlp);
        }
        LinearLayout.LayoutParams filterRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        filterRowLp.topMargin = dp(8);
        filterRowLp.bottomMargin = dp(6);
        container.addView(filterRow, filterRowLp);

        TextView emptyFilterHint = new TextView(ctx);
        emptyFilterHint.setText("当前筛选下暂无匹配组件：可切到「全部未收录」，或确认车企官方 App 是否本身提供桌面小组件。");
        emptyFilterHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        emptyFilterHint.setTextColor(palette.muted());
        emptyFilterHint.setPadding(dp(8), dp(12), dp(8), dp(12));
        emptyFilterHint.setVisibility(View.GONE);
        container.addView(emptyFilterHint);

        List<ProviderEntry> filtered = new ArrayList<>();
        final boolean[] choosingItem = new boolean[]{false};

        ListView listView = new ListView(ctx);
        listView.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        listView.setDividerHeight(dp(7));
        listView.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        listView.setVerticalScrollBarEnabled(false);

        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return filtered.size(); }
            @Override public ProviderEntry getItem(int position) { return filtered.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                ProviderEntry item = filtered.get(position);
                UnlistedWidgetAdvisor.CandidateAdvice adv = item.advice();
                boolean recommended = adv.tier() == UnlistedWidgetAdvisor.Tier.RECOMMENDED;

                LinearLayout row = convertView instanceof LinearLayout existing
                        ? existing : new LinearLayout(ctx);
                row.removeAllViews();
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(11), dp(10), dp(11), dp(10));
                int rowFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
                int rowStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, recommended);
                float density = activity.getResources().getDisplayMetrics().density;
                float rowStrokePx = rowStroke == 0 ? 0f
                        : (recommended ? Math.max(1.2f, density * 0.95f) : Math.max(1f, density * 0.65f));
                row.setBackground(new SquircleDrawable(
                        rowFill, rowStroke, dp(14), rowStrokePx));

                // Left app icon
                Drawable appIcon = SnapshotPreviewView.loadAppIconSafe(ctx, item.packageName(), item.info());
                if (appIcon != null) {
                    ImageView iconIv = new ImageView(ctx);
                    iconIv.setImageDrawable(appIcon);
                    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(34), dp(34));
                    iconLp.setMarginEnd(dp(10));
                    row.addView(iconIv, iconLp);
                }

                // Center metadata & guidance column
                LinearLayout mainCol = new LinearLayout(ctx);
                mainCol.setOrientation(LinearLayout.VERTICAL);

                TextView title = new TextView(ctx);
                title.setText(item.input().displayTitle());
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                title.setTextColor(item.knownBrand() ? palette.accent() : palette.ink());
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                mainCol.addView(title);

                // Tier badge + dimension spec
                LinearLayout badgeRow = new LinearLayout(ctx);
                badgeRow.setOrientation(LinearLayout.HORIZONTAL);
                badgeRow.setGravity(Gravity.CENTER_VERTICAL);
                int pillColor = SnapshotPreviewView.tierBadgeColor(adv.tier(), palette, day);
                TextView pill = new TextView(ctx);
                pill.setText(adv.badgeText());
                pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
                pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                pill.setTextColor(pillColor);
                pill.setPadding(dp(7), dp(2), dp(7), dp(2));
                pill.setBackground(new SquircleDrawable(
                        (pillColor & 0x00FFFFFF) | (day ? 0x1E000000 : 0x2E000000),
                        0, dp(7), 0f));
                badgeRow.addView(pill);

                TextView specText = new TextView(ctx);
                String cfg = item.hasConfigure() ? " · 含配置" : "";
                String sib = adv.siblingCount() > 1 ? (" · 共" + adv.siblingCount() + "款") : "";
                specText.setText("  " + adv.grid().widthDp() + "×" + adv.grid().heightDp() + "dp" + cfg + sib);
                specText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
                specText.setTextColor(palette.muted());
                specText.setSingleLine(true);
                specText.setEllipsize(TextUtils.TruncateAt.END);
                badgeRow.addView(specText);

                LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                brLp.topMargin = dp(4);
                mainCol.addView(badgeRow, brLp);

                TextView reason = new TextView(ctx);
                reason.setText(adv.guidanceReason());
                reason.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.3f);
                reason.setTextColor(adv.shouldWarnBeforeBind()
                        ? SnapshotPreviewView.warnColor(day) : palette.muted());
                reason.setMaxLines(2);
                reason.setEllipsize(TextUtils.TruncateAt.END);
                reason.setLineSpacing(dp(1), 1f);
                LinearLayout.LayoutParams reasonLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                reasonLp.topMargin = dp(3);
                mainCol.addView(reason, reasonLp);

                row.addView(mainCol, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                // Right column: inline preview thumbnail (if packaged) + tap-to-preview chip
                LinearLayout rightCol = new LinearLayout(ctx);
                rightCol.setOrientation(LinearLayout.VERTICAL);
                rightCol.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rightLp.setMarginStart(dp(8));

                Drawable thumb = null;
                if (item.input().hasPreviewImage()) {
                    try {
                        thumb = item.info().loadPreviewImage(ctx, 0);
                    } catch (Throwable ignored) {
                        thumb = null;
                    }
                }
                if (thumb != null) {
                    ImageView thumbIv = new ImageView(ctx);
                    thumbIv.setImageDrawable(thumb);
                    thumbIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    thumbIv.setPadding(dp(3), dp(3), dp(3), dp(3));
                    thumbIv.setBackground(new SquircleDrawable(
                            day ? 0xFFF4F7FD : 0xFF131B2D, palette.border(), dp(8), Math.max(1f, density * 0.5f)));
                    thumbIv.setFocusable(false);
                    thumbIv.setOnClickListener(v -> showCandidatePreviewDialog(item, catalog, inFeedbackFlow, choosingItem));
                    LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(dp(54), dp(36));
                    thumbLp.bottomMargin = dp(4);
                    rightCol.addView(thumbIv, thumbLp);
                } else {
                    TextView gridBox = new TextView(ctx);
                    gridBox.setText(adv.grid().gridBadge());
                    gridBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
                    gridBox.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    gridBox.setTextColor(palette.ink());
                    gridBox.setGravity(Gravity.CENTER);
                    gridBox.setBackground(new SquircleDrawable(
                            day ? 0xFFF4F7FD : 0xFF131B2D, palette.border(), dp(8), Math.max(1f, density * 0.5f)));
                    gridBox.setFocusable(false);
                    gridBox.setOnClickListener(v -> showCandidatePreviewDialog(item, catalog, inFeedbackFlow, choosingItem));
                    LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(dp(52), dp(32));
                    gridLp.bottomMargin = dp(4);
                    rightCol.addView(gridBox, gridLp);
                }

                TextView previewChip = new TextView(ctx);
                previewChip.setText("预览");
                previewChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
                previewChip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                previewChip.setTextColor(palette.accent());
                previewChip.setGravity(Gravity.CENTER);
                previewChip.setPadding(dp(10), dp(5), dp(10), dp(5));
                previewChip.setBackground(new SquircleDrawable(
                        (palette.accent() & 0x00FFFFFF) | (day ? 0x1A000000 : 0x29000000),
                        0, dp(10), 0f));
                previewChip.setFocusable(false);
                previewChip.setOnClickListener(v ->
                        showCandidatePreviewDialog(item, catalog, inFeedbackFlow, choosingItem));
                rightCol.addView(previewChip);

                row.addView(rightCol, rightLp);
                return row;
            }
        };
        listView.setAdapter(adapter);

        Runnable applyFilter = () -> {
            String q = searchInput.getText() == null ? ""
                    : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
            filtered.clear();
            for (ProviderEntry entry : allProviders) {
                if (!q.isEmpty()) {
                    if (entry.matchesQuery(q)) filtered.add(entry);
                } else if (entry.advice().matchesFilter(activeFilter[0])) {
                    filtered.add(entry);
                }
            }
            emptyFilterHint.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
            adapter.notifyDataSetChanged();
        };

        for (int i = 0; i < filters.length; i++) {
            final UnlistedWidgetAdvisor.PickerFilter targetFilter = filters[i];
            filterTabs[i].setOnClickListener(v -> {
                activeFilter[0] = targetFilter;
                for (int k = 0; k < filterTabs.length; k++) {
                    SnapshotPreviewView.styleCapsuleTab(
                            ctx, filterTabs[k], filters[k] == targetFilter, dialogs);
                }
                applyFilter.run();
            });
        }

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= filtered.size()) return;
            ProviderEntry chosen = filtered.get(position);
            handleCandidateChosen(chosen, catalog, inFeedbackFlow, choosingItem);
        });

        int listHeight = dp(Math.min(370, Math.max(220,
                activity.getResources().getConfiguration().screenHeightDp - 320)));
        container.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                applyFilter.run();
            }
        });

        applyFilter.run();

        pickerDialog = dialogs.builder()
                .setTitle(inFeedbackFlow ? "选择未收录品牌车控小组件" : "未收录品牌探测沙盒")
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

    private void handleCandidateChosen(ProviderEntry chosen,
                                       InstalledProviderCatalog catalog,
                                       boolean inFeedbackFlow,
                                       boolean[] choosingItemFlag) {
        if (inFeedbackFlow && chosen.existingMatch() != null) {
            choosingItemFlag[0] = true;
            if (pickerDialog != null) pickerDialog.dismiss();
            activity.showExistingBrandGuideDialog(chosen.existingMatch(), this::restorePendingFeedbackOnCancel);
            return;
        }
        UnlistedWidgetAdvisor.CandidateAdvice adv = chosen.advice();
        if (adv.shouldWarnBeforeBind()) {
            int sibIdx = adv.recommendedSiblingIndex();
            ProviderEntry recommendedSibling = (sibIdx >= 0 && sibIdx < catalog.byOriginalIndex().size())
                    ? catalog.byOriginalIndex().get(sibIdx)
                    : null;
            if (recommendedSibling != null) {
                showBetterSiblingInterceptDialog(chosen, recommendedSibling, catalog, inFeedbackFlow, choosingItemFlag);
                return;
            }
        }
        choosingItemFlag[0] = true;
        if (pickerDialog != null) pickerDialog.dismiss();
        startProbeBind(chosen.info());
    }

    /**
     * Enlarged pre-bind preview sheet letting owners inspect official previewImage / previewLayout,
     * grid dimensions, and recommendation advice before triggering system bind permission.
     */
    private void showCandidatePreviewDialog(ProviderEntry entry,
                                            InstalledProviderCatalog catalog,
                                            boolean inFeedbackFlow,
                                            boolean[] choosingItemFlag) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        UnlistedWidgetAdvisor.CandidateAdvice adv = entry.advice();

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(6), dp(20), dp(12));
        scroll.addView(body);

        int previewHeightDp = adv.grid().isLargeOverviewSize() ? 228 : 168;
        View previewBox = SnapshotPreviewView.buildPreBindCandidatePreview(
                ctx, dialogs, entry.info(), entry.appLabel(), entry.widgetLabel(),
                entry.initialLayout(), adv.grid(), previewHeightDp);
        body.addView(previewBox);

        int badgeColor = SnapshotPreviewView.tierBadgeColor(adv.tier(), palette, day);
        TextView tierTitle = new TextView(ctx);
        tierTitle.setText(adv.badgeText() + " · " + adv.grid().widthDp() + "×" + adv.grid().heightDp() + "dp");
        tierTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tierTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tierTitle.setTextColor(badgeColor);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        body.addView(tierTitle, tlp);

        TextView adviceBody = new TextView(ctx);
        adviceBody.setText(adv.guidanceReason());
        adviceBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        adviceBody.setTextColor(palette.ink());
        adviceBody.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(4);
        body.addView(adviceBody, alp);

        TextView techMeta = new TextView(ctx);
        String layoutStr = entry.initialLayout().isEmpty() ? "动态布局" : entry.initialLayout();
        techMeta.setText("包名：" + entry.packageName()
                + "\n组件：" + entry.info().provider.getShortClassName()
                + " · 布局：" + layoutStr
                + (entry.hasConfigure() ? " · 绑定后自动打开选车配置页" : ""));
        techMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        techMeta.setTextColor(palette.muted());
        techMeta.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(8);
        body.addView(techMeta, mlp);

        int sibIdx = adv.recommendedSiblingIndex();
        ProviderEntry betterSibling = (sibIdx >= 0 && sibIdx < catalog.byOriginalIndex().size())
                ? catalog.byOriginalIndex().get(sibIdx)
                : null;

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(entry.input().displayTitle())
                .setView(scroll)
                .setNegativeButton("返回列表", null);

        if (betterSibling != null) {
            builder.setNeutralButton("仍选当前小卡", (d, w) -> {
                choosingItemFlag[0] = true;
                if (pickerDialog != null) pickerDialog.dismiss();
                startProbeBind(entry.info());
            });
            builder.setPositiveButton("改看推荐 " + betterSibling.advice().grid().gridBadge() + " 大卡", (d, w) ->
                    showCandidatePreviewDialog(betterSibling, catalog, inFeedbackFlow, choosingItemFlag));
        } else {
            builder.setPositiveButton("选此组件进入沙盒", (d, w) ->
                    handleCandidateChosen(entry, catalog, inFeedbackFlow, choosingItemFlag));
        }
        AlertDialog previewDialog = builder.show();
        ThemeDialogs.bindRotaryScroll(previewDialog, scroll);
    }

    private void showBetterSiblingInterceptDialog(ProviderEntry chosenSmall,
                                                  ProviderEntry recommendedBig,
                                                  InstalledProviderCatalog catalog,
                                                  boolean inFeedbackFlow,
                                                  boolean[] choosingItemFlag) {
        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(6), dp(20), dp(8));
        scroll.addView(body);

        TextView msg = new TextView(ctx);
        msg.setText("您点击的「" + chosenSmall.input().displayTitle() + " ("
                + chosenSmall.advice().grid().gridBadge() + ")」属于小尺寸或辅助卡片，通常缺少完整的车锁/空调按钮。\n\n"
                + "检测到同应用提供更适合车控适配的「" + recommendedBig.input().displayTitle() + " ("
                + recommendedBig.advice().grid().gridBadge() + ")」，下方为推荐组件预览：");
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        msg.setTextColor(palette.ink());
        msg.setLineSpacing(dp(2), 1f);
        body.addView(msg);

        int previewH = recommendedBig.advice().grid().isLargeOverviewSize() ? 200 : 156;
        View recPreview = SnapshotPreviewView.buildPreBindCandidatePreview(
                ctx, dialogs, recommendedBig.info(), recommendedBig.appLabel(),
                recommendedBig.widgetLabel(), recommendedBig.initialLayout(),
                recommendedBig.advice().grid(), previewH);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(10);
        body.addView(recPreview, plp);

        AlertDialog dialog = dialogs.builder()
                .setTitle("建议优先选择 " + recommendedBig.advice().grid().gridBadge() + " 车控大卡")
                .setView(scroll)
                .setNegativeButton("仍选 " + chosenSmall.advice().grid().gridBadge() + " 小卡", (d, w) -> {
                    choosingItemFlag[0] = true;
                    if (pickerDialog != null) pickerDialog.dismiss();
                    startProbeBind(chosenSmall.info());
                })
                .setNeutralButton("预览原组件", (d, w) ->
                        showCandidatePreviewDialog(chosenSmall, catalog, inFeedbackFlow, choosingItemFlag))
                .setPositiveButton("改选推荐 " + recommendedBig.advice().grid().gridBadge() + " 组件", (d, w) -> {
                    choosingItemFlag[0] = true;
                    if (pickerDialog != null) pickerDialog.dismiss();
                    startProbeBind(recommendedBig.info());
                })
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, scroll);
    }

    private InstalledProviderCatalog loadInstalledProviderCatalog() {
        PackageManager pm = activity.getPackageManager();
        String selfPkg = activity.getPackageName();
        float density = activity.getResources().getDisplayMetrics().density;
        List<AppWidgetProviderInfo> rawList = manager.getInstalledProvidersForProfile(Process.myUserHandle());
        if (rawList == null || rawList.isEmpty()) {
            return new InstalledProviderCatalog(List.of(), List.of(), List.of(), List.of());
        }

        List<AppWidgetProviderInfo> validInfos = new ArrayList<>();
        List<BrandDirectory.ExistingBrandMatch> matches = new ArrayList<>();
        List<UnlistedWidgetAdvisor.CandidateInput> inputs = new ArrayList<>();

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
                systemApp = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (appInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep package name fallback.
            }

            String widgetLabel = info.loadLabel(pm);
            if (widgetLabel == null || widgetLabel.isBlank()) {
                widgetLabel = info.provider.getShortClassName();
            }
            String initialLayout = info.initialLayout != 0
                    ? WidgetSnapshotDumper.resolveExternalEntryName(pm, pkg, info.initialLayout)
                    : "";
            int targetCols = Build.VERSION.SDK_INT >= 31 ? info.targetCellWidth : 0;
            int targetRows = Build.VERSION.SDK_INT >= 31 ? info.targetCellHeight : 0;
            boolean hasPreviewImg = info.previewImage != 0;
            boolean hasPreviewLay = Build.VERSION.SDK_INT >= 31 && info.previewLayout != 0;
            BrandDirectory.ExistingBrandMatch existing = activity.findExistingBrandByPackage(pkg);

            int idx = inputs.size();
            validInfos.add(info);
            matches.add(existing);
            inputs.add(new UnlistedWidgetAdvisor.CandidateInput(
                    idx,
                    appLabel,
                    widgetLabel.trim(),
                    pkg,
                    info.provider.getClassName(),
                    initialLayout,
                    info.minWidth,
                    info.minHeight,
                    targetCols,
                    targetRows,
                    density,
                    info.configure != null,
                    hasPreviewImg,
                    hasPreviewLay,
                    existing != null,
                    existing != null ? existing.pickerBadgeTag() : "",
                    systemApp));
        }

        List<UnlistedWidgetAdvisor.CandidateAdvice> advices = UnlistedWidgetAdvisor.evaluateCandidates(inputs);
        List<ProviderEntry> byIndex = new ArrayList<>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            byIndex.add(new ProviderEntry(validInfos.get(i), inputs.get(i), advices.get(i), matches.get(i)));
        }

        Comparator<UnlistedWidgetAdvisor.CandidateAdvice> advCmp =
                UnlistedWidgetAdvisor.rankingComparator(inputs);
        List<ProviderEntry> ordered = new ArrayList<>(byIndex);
        ordered.sort((a, b) -> advCmp.compare(a.advice(), b.advice()));
        return new InstalledProviderCatalog(ordered, byIndex, inputs, advices);
    }

    private void startProbeBind(AppWidgetProviderInfo info) {
        if (info == null || info.provider == null) return;
        releaseProbeWidget();
        startProbeListening();
        int id = probeHost.allocateAppWidgetId();
        Bundle options = probeWidgetOptions(resolveRecommendedHeightDp(info));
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
            int hostHeightDp = resolveRecommendedHeightDp(info);
            WidgetSnapshotDumper.EnvMeta env =
                    WidgetSnapshotDumper.captureEnv(activity, probeWidthDp(), hostHeightDp);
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
                activity.toast("已自动锁定真实车况基准帧 frame_a");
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

    private void tryCompleteWorkstationToFeedback(boolean sandboxMode,
                                                  InstalledProviderCatalog catalog,
                                                  boolean[] navigatingWithinFlow) {
        WidgetSnapshotDumper.Session session = sessionFor(sandboxMode);
        if (session == null) return;
        ensureFallbackFrameBeforeExport(sandboxMode);
        if (!sandboxMode) {
            navigatingWithinFlow[0] = true;
            completeWorkstationToFeedback(false);
            return;
        }

        String snapJson = session.toJsonString(0);
        float density = activity.getResources().getDisplayMetrics().density;
        UnlistedWidgetAdvisor.SnapshotAudit audit = UnlistedWidgetAdvisor.auditSnapshot(
                snapJson, density, catalog.rawInputs(), catalog.rawAdvices());
        if (!audit.shouldPromptBeforeSubmit()) {
            navigatingWithinFlow[0] = true;
            completeWorkstationToFeedback(true);
            return;
        }

        String pkg = session.target().packageName();
        int betterIdx = audit.betterSiblingIndex();
        ProviderEntry betterEntry = (betterIdx >= 0 && betterIdx < catalog.byOriginalIndex().size())
                ? catalog.byOriginalIndex().get(betterIdx)
                : null;

        AlertDialog.Builder guard = dialogs.builder()
                .setTitle(audit.headline())
                .setMessage(audit.actionSuggestion() + "\n\n您也可以选择直接携带当前快照返回提交。")
                .setNegativeButton("仍带当前快照返回", (d, w) -> {
                    navigatingWithinFlow[0] = true;
                    completeWorkstationToFeedback(true);
                });

        if (audit.unloggedOrUnavailableGate() && !pkg.isEmpty()) {
            guard.setPositiveButton("打开官方 App 登录", (d, w) -> launchTargetOfficialApp(pkg));
            guard.setNeutralButton("换其他组件", (d, w) -> {
                navigatingWithinFlow[0] = true;
                showProviderPicker();
            });
        } else if (betterEntry != null) {
            guard.setPositiveButton("换绑推荐 " + betterEntry.advice().grid().gridBadge() + " 大卡", (d, w) -> {
                navigatingWithinFlow[0] = true;
                startProbeBind(betterEntry.info());
            });
            guard.setNeutralButton("留在沙盒刷新", null);
        } else {
            guard.setPositiveButton("留在沙盒继续刷新", null);
            guard.setNeutralButton("换其他组件", (d, w) -> {
                navigatingWithinFlow[0] = true;
                showProviderPicker();
            });
        }
        guard.show();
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
            String basePrefill = FeedbackUploader.buildUnlistedAdaptPrefill(brief, existingDraft);
            UnlistedWidgetAdvisor.SnapshotAudit snapAudit = auditSnapshotWithInstalledCatalog(snapJson);
            mergedSummary = UnlistedWidgetAdvisor.mergeAdaptSummaryWithSpec(
                    basePrefill, session.target().provider(), snapAudit);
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

        InstalledProviderCatalog catalog = loadInstalledProviderCatalog();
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
        liveStatusBar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        liveStatusBar.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        liveStatusBar.setTextColor(palette.ink());
        int glassFill = MiuixDateTimeSheet.resolveDrawerInnerTileFill(dialogs);
        int glassStroke = MiuixDateTimeSheet.resolveDrawerInnerTileStroke(dialogs, false);
        float glassStrokePx = glassStroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
        liveStatusBar.setBackground(new SquircleDrawable(
                glassFill, glassStroke, dp(14), glassStrokePx));
        liveStatusBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        body.addView(liveStatusBar);

        if (sandboxMode && probeView != null) {
            AppWidgetProviderInfo mountedInfo = manager.getAppWidgetInfo(probeWidgetId);
            int adaptiveHeightDp = resolveRecommendedHeightDp(mountedInfo);

            TextView liveLabel = new TextView(ctx);
            liveLabel.setText("实时组件交互预览（可轻点刷新或车锁触发多帧对比，不开启自动车控）");
            liveLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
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
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(adaptiveHeightDp));
            boxLp.topMargin = dp(6);
            body.addView(hostBox, boxLp);
        }

        // Live 4-item component readiness checklist + remediation shortcuts
        LinearLayout readinessHolder = new LinearLayout(ctx);
        readinessHolder.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams readinessLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        readinessLp.topMargin = dp(10);
        body.addView(readinessHolder, readinessLp);

        TextView guidanceBanner = new TextView(ctx);
        guidanceBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        guidanceBanner.setTextColor(palette.accent());
        guidanceBanner.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams guidanceLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        guidanceLp.topMargin = dp(8);
        body.addView(guidanceBanner, guidanceLp);

        TextView metaSummary = new TextView(ctx);
        metaSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        metaSummary.setTextColor(palette.ink());
        metaSummary.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(8);
        body.addView(metaSummary, metaLp);

        TextView frameSummary = new TextView(ctx);
        frameSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        frameSummary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        frameSummary.setTextColor(palette.accent());
        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frameLp.topMargin = dp(4);
        body.addView(frameSummary, frameLp);

        TextView diagnosticsSummaryView = new TextView(ctx);
        diagnosticsSummaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f);
        diagnosticsSummaryView.setTypeface(Typeface.MONOSPACE);
        diagnosticsSummaryView.setTextColor(palette.ink());
        diagnosticsSummaryView.setLineSpacing(dp(2), 1f);
        diagnosticsSummaryView.setBackground(new SquircleDrawable(
                glassFill, glassStroke, dp(14), glassStrokePx));
        diagnosticsSummaryView.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        diagLp.topMargin = dp(8);
        body.addView(diagnosticsSummaryView, diagLp);

        CheckBox redirectCheck = new CheckBox(ctx);
        redirectCheck.setText("点击组件按钮后跳转了官方 App 前台");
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

        TextView safetyNotice = new TextView(ctx);
        safetyNotice.setText("零隐私脱敏承诺：车牌、车架号(VIN)、手机号、昵称、定位地址与车型大图均已在本地抹除。可点「可视化预览」查看脱敏还原布局。");
        safetyNotice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        safetyNotice.setTextColor(palette.muted());
        safetyNotice.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams safetyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        safetyLp.topMargin = dp(8);
        body.addView(safetyNotice, safetyLp);

        TextView jsonPreview = new TextView(ctx);
        jsonPreview.setTypeface(Typeface.MONOSPACE);
        jsonPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f);
        jsonPreview.setTextColor(palette.ink());
        jsonPreview.setTextIsSelectable(true);
        jsonPreview.setBackground(new SquircleDrawable(
                glassFill, glassStroke, dp(15), glassStrokePx));
        jsonPreview.setPadding(dp(10), dp(10), dp(10), dp(10));
        jsonPreview.setVisibility(View.GONE);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewLp.topMargin = dp(8);
        body.addView(jsonPreview, previewLp);

        final boolean[] navigatingWithinFlow = new boolean[]{false};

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
            WidgetProbeDiagnostics.DiagnosticReport liveDiag = buildDiagnosticReport(sandboxMode, cur, live);
            diagnosticsSummaryView.setText(liveDiag.summaryBanner());

            String prettyJson = cur.toJsonString(2);
            jsonPreview.setText(prettyJson);

            if (sandboxMode) {
                readinessHolder.removeAllViews();
                float density = activity.getResources().getDisplayMetrics().density;
                UnlistedWidgetAdvisor.SnapshotAudit audit = UnlistedWidgetAdvisor.auditSnapshot(
                        prettyJson, density, catalog.rawInputs(), catalog.rawAdvices());
                LinearLayout checklistCard = SnapshotPreviewView.buildReadinessChecklistCard(
                        ctx, dialogs, audit);

                // Remediation shortcut buttons inside readiness card
                boolean showOpenApp = (audit.unloggedOrUnavailableGate() || audit.skeletonOnly())
                        && !target.packageName().isEmpty();
                int betterIdx = audit.betterSiblingIndex();
                ProviderEntry betterEntry = (betterIdx >= 0 && betterIdx < catalog.byOriginalIndex().size())
                        ? catalog.byOriginalIndex().get(betterIdx)
                        : null;

                if (showOpenApp || betterEntry != null) {
                    HorizontalScrollView fixScroll = new HorizontalScrollView(ctx);
                    fixScroll.setHorizontalScrollBarEnabled(false);
                    LinearLayout fixRow = new LinearLayout(ctx);
                    fixRow.setOrientation(LinearLayout.HORIZONTAL);
                    int margin = 0;
                    if (showOpenApp) {
                        addChipButton(fixRow, palette, "打开官方 App 登录/刷新", margin,
                                () -> launchTargetOfficialApp(target.packageName()));
                        margin = 8;
                    }
                    if (betterEntry != null) {
                        String btnLabel = "一键换绑推荐 " + betterEntry.advice().grid().gridBadge() + " 大卡";
                        addChipButton(fixRow, palette, btnLabel, margin, () -> {
                            navigatingWithinFlow[0] = true;
                            startProbeBind(betterEntry.info());
                        });
                    }
                    fixScroll.addView(fixRow);
                    LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    flp.topMargin = dp(8);
                    checklistCard.addView(fixScroll, flp);
                }
                readinessHolder.addView(checklistCard);
            }
        };
        refreshWorkstationUi = syncUi;

        redirectCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur != null) {
                cur.setRedirectedToOfficialApp(isChecked);
                syncUi.run();
            }
        });

        addChipButton(actionRow, palette, "可视化预览", 0, () -> {
            WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
            if (cur == null) return;
            ensureFallbackFrameBeforeExport(sandboxMode);
            String snap = cur.toJsonString(0);
            UnlistedWidgetAdvisor.SnapshotAudit audit = UnlistedWidgetAdvisor.auditSnapshot(
                    snap, activity.getResources().getDisplayMetrics().density,
                    catalog.rawInputs(), catalog.rawAdvices());
            SnapshotPreviewView.showVisualAndJsonPreviewDialog(activity, dialogs, snap, audit);
        });
        addChipButton(actionRow, palette, "适配诊断", 8, () -> showDiagnosticsDetailDialog(sandboxMode));
        addChipButton(actionRow, palette, "展开/收起 JSON", 8, () -> {
            boolean show = jsonPreview.getVisibility() != View.VISIBLE;
            jsonPreview.setVisibility(show ? View.VISIBLE : View.GONE);
        });
        addChipButton(actionRow, palette, "重新抓帧", 8, () -> {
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
                    () -> tryCompleteWorkstationToFeedback(sandboxMode, catalog, navigatingWithinFlow));
        }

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
                ? (inFeedbackFlow ? "第 2/2 步 · 预览与核验组件快照" : "未收录品牌探测沙盒")
                : app.brand.name + "适配诊断快照";

        AlertDialog.Builder builder = dialogs.builder()
                .setTitle(dialogTitle)
                .setView(scroll);
        if (inFeedbackFlow) {
            builder.setPositiveButton("带快照去提交", null);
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
        if (inFeedbackFlow) {
            Button posBtn = workstationDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (posBtn != null) {
                posBtn.setOnClickListener(v ->
                        tryCompleteWorkstationToFeedback(sandboxMode, catalog, navigatingWithinFlow));
            }
        }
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
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        btn.setTextColor(palette.ink());
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setMinHeight(dp(35));
        btn.setMinimumHeight(dp(35));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(11), dp(4), dp(11), dp(4));
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf((palette.accent() & 0x00ffffff) | 0x26000000),
                new SquircleDrawable(
                        palette.control(), palette.border(), dp(13), Math.max(1f, dp(1))),
                new SquircleDrawable(Color.WHITE, 0, dp(13), 0f)));
        HandheldMotion.attachSpringPress(btn);
        btn.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (marginStartDp > 0) lp.setMarginStart(dp(marginStartDp));
        row.addView(btn, lp);
    }

    private View liveHostViewFor(boolean sandboxMode) {
        if (sandboxMode) {
            return probeView;
        }
        if (app.widgets == null) return null;
        GalaxyWidgets.Card card = app.widgets.primary();
        return card == null ? null : card.view;
    }

    private WidgetProbeDiagnostics.DiagnosticReport buildDiagnosticReport(
            boolean sandboxMode,
            WidgetSnapshotDumper.Session session,
            WidgetSnapshotDumper.FrameSnapshot liveFrame) {
        BrandConfig activeConfig = (!sandboxMode && !app.needsBrandSelection()) ? app.brand : null;
        return WidgetProbeDiagnostics.diagnoseLive(
                activity,
                sandboxMode,
                activeConfig,
                liveHostViewFor(sandboxMode),
                session,
                liveFrame);
    }

    private void showDiagnosticsDetailDialog(boolean sandboxMode) {
        WidgetSnapshotDumper.Session cur = sessionFor(sandboxMode);
        if (cur == null) return;
        ensureFallbackFrameBeforeExport(sandboxMode);
        WidgetSnapshotDumper.FrameSnapshot live = latestLiveFor(sandboxMode);
        WidgetProbeDiagnostics.DiagnosticReport report = buildDiagnosticReport(sandboxMode, cur, live);
        String text = report.toDiagnosticText();

        Context ctx = dialogs.context();
        ThemeStyles.Palette palette = dialogs.palette();
        ScrollView detailScroll = new ScrollView(ctx);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(12));

        TextView tv = new TextView(ctx);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f);
        tv.setTextColor(palette.ink());
        tv.setLineSpacing(dp(2), 1f);
        tv.setTextIsSelectable(true);
        tv.setText(text);
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        detailScroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = dialogs.builder()
                .setTitle(sandboxMode ? "探测沙盒 · 实时适配诊断" : (app.brand.name + " · 字段与槽位诊断"))
                .setView(detailScroll)
                .setPositiveButton("复制诊断", (d, w) -> copyDiagnosticsToClipboard(text))
                .setNegativeButton("关闭", null)
                .show();
        ThemeDialogs.bindRotaryScroll(dialog, detailScroll);
    }

    private void copyDiagnosticsToClipboard(String reportText) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            activity.toast("无法访问系统剪贴板");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("口袋车控零隐私适配诊断", reportText));
        activity.toast("已复制零隐私适配诊断报告");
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

    private int resolveRecommendedHeightDp(AppWidgetProviderInfo info) {
        if (info == null || info.provider == null) return DEFAULT_PROBE_HEIGHT_DP;
        PackageManager pm = activity.getPackageManager();
        String pkg = info.provider.getPackageName();
        String widLabel = info.loadLabel(pm);
        String initLay = info.initialLayout != 0
                ? WidgetSnapshotDumper.resolveExternalEntryName(pm, pkg, info.initialLayout)
                : "";
        int tCols = Build.VERSION.SDK_INT >= 31 ? info.targetCellWidth : 0;
        int tRows = Build.VERSION.SDK_INT >= 31 ? info.targetCellHeight : 0;
        float density = activity.getResources().getDisplayMetrics().density;
        UnlistedWidgetAdvisor.GridSpec spec = UnlistedWidgetAdvisor.resolveGridSpec(
                info.minWidth, info.minHeight, tCols, tRows, density,
                widLabel == null ? "" : widLabel, info.provider.getClassName(), initLay);
        return spec.recommendedHostHeightDp();
    }

    private void layoutProbeView() {
        if (probeView == null) return;
        if (probeView.getWidth() > 0 && probeView.getHeight() > 0 && !probeView.isLayoutRequested()) return;
        AppWidgetProviderInfo info = probeWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID
                ? manager.getAppWidgetInfo(probeWidgetId) : null;
        int width = probeView.getWidth() > 0 ? probeView.getWidth() : dp(probeWidthDp());
        int height = probeView.getHeight() > 0 ? probeView.getHeight() : dp(resolveRecommendedHeightDp(info));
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

    private Bundle probeWidgetOptions(int heightDp) {
        int width = probeWidthDp();
        int resolvedHeight = Math.max(120, heightDp);
        Bundle options = new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, resolvedHeight);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, resolvedHeight);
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
