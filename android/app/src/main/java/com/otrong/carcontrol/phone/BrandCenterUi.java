package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeStyles;
import com.otrong.carcontrol.handheld.AnchoredGlassBarHost;
import com.otrong.carcontrol.handheld.BackdropBlurView;
import com.otrong.carcontrol.handheld.HandheldMotion;
import com.otrong.carcontrol.handheld.SquircleDrawable;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Full-screen brand selector, online brand pack downloader, local importer and App Link handler. */
final class BrandCenterUi {
    private static final String CATALOG_PATH_PREFIX = "/import/brand/";
    private static final String STATE_PAGE_OPEN = "brandCenterOpen";
    private static final String STATE_FILTER = "brandCenterFilter";
    private static final String STATE_CATEGORY = "brandCenterCategory";
    private static final String STATE_GROUP = "brandCenterGroup";
    private static final String STATE_SEARCH = "brandCenterSearch";
    private static final int COLLAPSED_FEATURE_LIMIT = 6;

    // Uses shared MiuixUiPrimitives HyperOS Day / Dark / Night-Glass palettes.

    private enum FilterTab {
        ALL("all"),
        BUILT_IN("built_in"),
        ONLINE("online"),
        INSTALLED("installed");

        final String key;

        FilterTab(String key) { this.key = key; }

        static FilterTab fromKey(String key) {
            for (FilterTab value : values()) {
                if (value.key.equals(key)) return value;
            }
            return ALL;
        }
    }

    enum CategoryTab {
        ALL("all", "全部"),
        CAR("car", "汽车"),
        TWO_WHEEL("two_wheel", "两轮电动车");

        final String key;
        final String label;

        CategoryTab(String key, String label) {
            this.key = key;
            this.label = label;
        }

        static CategoryTab fromKey(String key) {
            for (CategoryTab item : values()) {
                if (item.key.equals(key)) return item;
            }
            return ALL;
        }

        boolean matches(VehicleType type) {
            VehicleType resolved = type == null ? VehicleType.CAR : type;
            return switch (this) {
                case ALL -> true;
                case CAR -> resolved == VehicleType.CAR;
                case TWO_WHEEL -> resolved == VehicleType.TWO_WHEEL;
            };
        }
    }

    static boolean shouldShowCategoryFilterBar(
            List<BrandCatalog.Entry> catalogEntries,
            List<BrandConfig> installedExternal) {
        if (catalogEntries != null && catalogEntries.stream().anyMatch(BrandCatalog.Entry::isTwoWheel)) {
            return true;
        }
        return installedExternal != null && installedExternal.stream().anyMatch(BrandConfig::isTwoWheel);
    }

    private enum Tone { INK, MUTED, ACCENT }
    private enum ButtonKind { PRIMARY, NORMAL, QUIET, SELECTABLE }

    private final MainActivity activity;
    private final GarageApp app;
    private final ThemeStyles theme;
    private final ThemeDialogs dialogs;
    private final Runnable onOpenPage;
    private final Runnable onClosePage;

    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final ExecutorService previewExecutor = Executors.newFixedThreadPool(2);
    private final ExecutorService closeExecutor = Executors.newSingleThreadExecutor();
    private final Set<String> previewInFlight = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final List<PendingPreviewSlot> pendingPreviewSlots = new ArrayList<>();
    private final Set<String> expandedFeatures = new HashSet<>();
    private final Set<String> collapsedGroups = new HashSet<>();
    private final BrandResourceCenter.TaskTracker tracker = new BrandResourceCenter.TaskTracker();

    private final FrameLayout page;
    private final FrameLayout sceneLayer;
    private final AnchoredGlassBarHost headerGlassHost;
    private final BackdropBlurView topBlurView;
    private final View topChromeOverlay;
    private final LinearLayout headerColumn;
    private final View headerDivider;
    private final Button backButton;
    private final TextView pageTitle;
    private final Button refreshButton;
    private final EditText searchInput;
    private final Button clearSearchButton;
    private final ScrollView pageScroll;
    private final LinearLayout pageBody;
    private ThemeStyles.Palette activeHeaderPalette;
    private int lastInsetLeft;
    private int lastInsetTop;
    private int lastInsetRight;
    private int lastInsetBottom;

    private AlertDialog confirmDialog;
    private AlertDialog auxiliaryDialog;
    private AlertDialog localProgressDialog;
    private final AtomicReference<Closeable> activeCatalogStream = new AtomicReference<>();
    private BrandCatalog.Snapshot snapshot;
    private boolean catalogLoading;
    private boolean forceRefreshingCatalog;
    private boolean pageOpen;
    private FilterTab activeFilter = FilterTab.ALL;
    private CategoryTab activeCategory = CategoryTab.ALL;
    private String activeGroupId = BrandDirectory.ALL_GROUPS;
    private String searchQuery = "";
    private boolean suppressSearchWatcher;
    private String pendingLinkId;
    private boolean closingForTransition;

    BrandCenterUi(MainActivity activity, GarageApp app, ThemeStyles theme, ThemeDialogs dialogs,
                  Runnable onOpenPage, Runnable onClosePage) {
        this.activity = activity;
        this.app = app;
        this.theme = theme;
        this.dialogs = dialogs;
        this.onOpenPage = onOpenPage;
        this.onClosePage = onClosePage;

        int horizontal = dp(GalaxyWidgets.screenPaddingDp(activity));
        page = new FrameLayout(activity);
        page.setVisibility(View.GONE);
        page.setClickable(true);
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.setAccessibilityPaneTitle("车辆品牌");

        sceneLayer = new FrameLayout(activity);
        bindBackground(sceneLayer, 0);

        pageScroll = new ScrollView(activity);
        pageScroll.setFillViewport(true);
        pageScroll.setVerticalScrollBarEnabled(false);
        pageScroll.setClipToPadding(false);
        pageScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            syncHeaderScroll();
            dispatchVisiblePreviewLogos();
        });
        pageBody = column();
        pageBody.setPadding(horizontal, dp(122), horizontal, dp(28));
        pageScroll.addView(pageBody, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sceneLayer.addView(pageScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(sceneLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerGlassHost = new AnchoredGlassBarHost(activity);
        topBlurView = new BackdropBlurView(activity, dp(22), 0f);
        topBlurView.setSourceView(sceneLayer);
        topBlurView.setAlpha(0f);
        topBlurView.setVisibility(View.INVISIBLE);
        headerGlassHost.addView(topBlurView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        topChromeOverlay = new View(activity);
        topChromeOverlay.setAlpha(0f);
        topChromeOverlay.setVisibility(View.INVISIBLE);
        topChromeOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerGlassHost.addView(topChromeOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerColumn = column();
        LinearLayout headerContent = column();
        headerContent.setPadding(horizontal, dp(10), horizontal, dp(10));

        FrameLayout toolbar = new FrameLayout(activity);
        backButton = makeButton("返回", ButtonKind.NORMAL, true, this::close);
        toolbar.addView(backButton, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL));

        pageTitle = makeText("车辆品牌", 20, Tone.INK, true);
        pageTitle.setAccessibilityHeading(true);
        toolbar.addView(pageTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        refreshButton = makeButton("强制刷新", ButtonKind.NORMAL, true, this::forceRefreshCatalog);
        toolbar.addView(refreshButton, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL));
        add(headerContent, toolbar, 0);

        LinearLayout searchBar = row();
        searchBar.setPadding(dp(13), dp(3), dp(8), dp(3));
        theme.bind(searchBar, (target, palette) -> {
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int fill = resolveBrandCardFill(palette, false, glass);
            int stroke = resolveBrandCardStroke(palette, false, glass);
            float strokePx = stroke == 0
                    ? 0f
                    : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f);
            target.setBackground(new SquircleDrawable(fill, stroke, dp(16), strokePx));
        });

        SearchLensView searchLens = new SearchLensView(activity);
        theme.bind(searchLens, (target, palette) -> ((SearchLensView) target).setTint(colors(palette).muted()));
        searchBar.addView(searchLens, new LinearLayout.LayoutParams(dp(18), dp(18)));

        searchInput = new EditText(activity);
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchInput.setBackground(null);
        searchInput.setHint("搜索品牌、车企、两轮或拼音（如 吉利 / 丰田 / 九号）");
        searchInput.setContentDescription("搜索车辆品牌或车企");
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setMinHeight(dp(40));
        searchInput.setMinimumHeight(dp(40));
        searchInput.setPadding(dp(9), dp(6), dp(6), dp(6));
        searchInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        theme.bind(searchInput, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            EditText field = (EditText) target;
            field.setTextColor(colors.ink());
            field.setHintTextColor(colors.muted());
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard();
                return true;
            }
            return false;
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (suppressSearchWatcher) return;
                String next = s == null ? "" : s.toString();
                if (next.equals(searchQuery)) return;
                searchQuery = next;
                clearSearchButton.setVisibility(searchQuery.isBlank() ? View.GONE : View.VISIBLE);
                if (pageOpen) {
                    pageScroll.scrollTo(0, 0);
                    syncHeaderScroll();
                    render();
                }
            }
        });
        searchBar.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearSearchButton = makeButton("清除", ButtonKind.QUIET, true, this::clearSearch);
        clearSearchButton.setMinHeight(dp(32));
        clearSearchButton.setMinimumHeight(dp(32));
        clearSearchButton.setPadding(dp(10), dp(2), dp(10), dp(2));
        clearSearchButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearSearchButton.setVisibility(View.GONE);
        searchBar.addView(clearSearchButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(headerContent, searchBar, 8);
        headerColumn.addView(headerContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        headerDivider = new View(activity);
        headerDivider.setAlpha(0f);
        headerDivider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        headerColumn.addView(headerDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f))));

        headerGlassHost.addView(headerColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        headerGlassHost.setAnchorContentView(headerColumn);
        page.addView(headerGlassHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        headerColumn.addOnLayoutChangeListener((v, left, top, right, bottom, oldL, oldT, oldR, oldB) -> {
            int measured = bottom - top;
            if (measured != (oldB - oldT)) {
                applyBodyPadding(horizontal);
            }
        });

        theme.bind(headerGlassHost, (target, palette) -> {
            activeHeaderPalette = palette;
            topBlurView.setFallbackBaseColor(colors(palette).background());
            headerDivider.setBackgroundColor(MiuixUiPrimitives.headerHairlineDividerColor(palette));
            syncHeaderScroll();
        });

        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bounds = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                lastInsetLeft = bounds.left;
                lastInsetTop = bounds.top;
                lastInsetRight = bounds.right;
                lastInsetBottom = bounds.bottom;
                headerContent.setPadding(
                        horizontal + bounds.left,
                        dp(10) + bounds.top,
                        horizontal + bounds.right,
                        dp(10));
                applyBodyPadding(horizontal);
                return insets;
            });
        }
    }

    View page() { return page; }
    boolean pageOpen() { return pageOpen; }

    List<BrandCatalog.Entry> currentCatalogEntries() {
        return snapshot == null ? List.of() : snapshot.entries();
    }

    void focusExistingBrand(BrandDirectory.ExistingBrandMatch match) {
        activeCategory = CategoryTab.ALL;
        activeFilter = FilterTab.ALL;
        activeGroupId = BrandDirectory.ALL_GROUPS;
        boolean canSearchImmediately = match != null
                && (match.isReadyOnDevice() || (snapshot != null && !snapshot.entries().isEmpty()));
        setSearchQueryInternal(canSearchImmediately ? match.displayName() : "");
        showInternal(null);
    }

    private void openLocalBrandPackPicker() {
        if (tracker.hasActiveTask()) {
            activity.toast("正在处理适配包任务，请稍候或取消后重试");
            return;
        }
        hideKeyboard();
        activity.openBrandPack();
    }

    void saveState(Bundle state) {
        if (state == null) return;
        state.putBoolean(STATE_PAGE_OPEN, pageOpen);
        state.putString(STATE_FILTER, activeFilter.key);
        state.putString(STATE_CATEGORY, activeCategory.key);
        state.putString(STATE_GROUP, activeGroupId);
        state.putString(STATE_SEARCH, searchQuery);
    }

    boolean restoreState(Bundle state) {
        if (state == null) return false;
        activeFilter = FilterTab.fromKey(state.getString(STATE_FILTER));
        activeCategory = CategoryTab.fromKey(state.getString(STATE_CATEGORY));
        String savedGroup = state.getString(STATE_GROUP);
        activeGroupId = savedGroup == null || savedGroup.isBlank() ? BrandDirectory.ALL_GROUPS : savedGroup;
        setSearchQueryInternal(state.getString(STATE_SEARCH));
        return state.getBoolean(STATE_PAGE_OPEN, false);
    }

    private void setSearchQueryInternal(String query) {
        String normalized = query == null ? "" : query;
        searchQuery = normalized;
        suppressSearchWatcher = true;
        try {
            searchInput.setText(normalized);
            searchInput.setSelection(normalized.length());
        } finally {
            suppressSearchWatcher = false;
        }
        clearSearchButton.setVisibility(normalized.isBlank() ? View.GONE : View.VISIBLE);
    }

    private void clearSearch() {
        setSearchQueryInternal("");
        hideKeyboard();
        page.requestFocus();
        if (pageOpen) {
            pageScroll.scrollTo(0, 0);
            syncHeaderScroll();
            render();
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && searchInput.getWindowToken() != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        searchInput.clearFocus();
    }

    static String importBrandId(Intent intent) {
        if (intent == null) return null;
        return importBrandIdFromUrl(intent.getAction(), intent.getDataString());
    }

    static String importBrandIdFromUrl(String action, String href) {
        if (!Intent.ACTION_VIEW.equals(action) || href == null) return null;
        java.net.URI uri;
        try {
            uri = new java.net.URI(href);
        } catch (java.net.URISyntaxException invalid) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"otrong.com".equalsIgnoreCase(uri.getHost())) return null;
        int port = uri.getPort();
        if (port != -1 && port != 443) return null;
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
        String encodedPath = uri.getRawPath();
        if (encodedPath == null || !encodedPath.matches("/import/brand/[a-z0-9][a-z0-9-]{0,23}")) return null;
        if (!encodedPath.equals(uri.getPath())) return null;
        return encodedPath.substring(CATALOG_PATH_PREFIX.length());
    }

    static boolean hasImportLink(Intent intent) {
        return importBrandId(intent) != null;
    }

    void destroy() {
        hideKeyboard();
        cancelActiveTaskAsync();
        tracker.beginNewPageSession(false);
        previewInFlight.clear();
        dismissSecondaryDialogsForTransition();
        pageOpen = false;
        page.setVisibility(View.GONE);
        executor.shutdownNow();
        previewExecutor.shutdownNow();
        closeExecutor.shutdownNow();
    }

    void show() {
        showInternal(null);
    }

    void close() {
        if (!pageOpen) return;
        hideKeyboard();
        pendingLinkId = null;
        cancelActiveTaskAsync();
        dismissSecondaryDialogsForTransition();
        tracker.beginNewPageSession(false);
        pageOpen = false;
        page.setVisibility(View.GONE);
        onClosePage.run();
    }

    void openLink(String brandId) {
        if (brandId == null || activity.isFinishing() || activity.isDestroyed()) return;
        BrandResourceCenter.TaskHandle current = tracker.activeTask();
        if (current != null
                && (current.kind() == BrandResourceCenter.TaskKind.DOWNLOAD_PACK
                        || current.kind() == BrandResourceCenter.TaskKind.REPAIR_ICON)
                && brandId.equals(current.brandId())) {
            if (!pageOpen) {
                pageOpen = true;
                page.setVisibility(View.VISIBLE);
                onOpenPage.run();
                page.requestApplyInsets();
                render();
            }
            return;
        }
        if (pageOpen && brandId.equals(pendingLinkId) && catalogLoading) {
            return;
        }
        activeFilter = FilterTab.ALL;
        activeCategory = CategoryTab.ALL;
        activeGroupId = BrandDirectory.ALL_GROUPS;
        setSearchQueryInternal("");
        showInternal(brandId);
    }

    void handleDeepLink(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri data = intent.getData();
        if (data == null) return;
        boolean looksLikeImport = "https".equalsIgnoreCase(data.getScheme())
                && "otrong.com".equalsIgnoreCase(data.getHost())
                && (data.getEncodedPath() == null || data.getEncodedPath().startsWith(CATALOG_PATH_PREFIX));
        String id = importBrandId(intent);
        intent.setData(null);
        if (id == null) {
            if (looksLikeImport) activity.toast("导入链接无效");
            return;
        }
        openLink(id);
    }

    void handleLocalImportResult(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            if (app.needsBrandSelection() && !pageOpen) show();
            return;
        }
        Uri uri = data.getData();
        cancelActiveTaskAsync();
        dismissSecondaryDialogsForTransition();
        BrandResourceCenter.StartResult started = tracker.startTask(
                BrandResourceCenter.TaskKind.LOCAL_IMPORT, "", 0);
        if (started.status() != BrandResourceCenter.StartStatus.STARTED) {
            activity.toast("正在处理其他适配包任务，请稍候");
            return;
        }
        BrandResourceCenter.TaskHandle task = started.task();
        showLocalReadingDialog(task);
        executor.execute(() -> {
            InputStream opened = null;
            try {
                if (task.isCancelled()) return;
                opened = activity.getContentResolver().openInputStream(uri);
                if (opened == null) throw new IOException("无法打开适配包文件");
                task.attachCloseable(opened);
                byte[] bytes = BrandPackStore.readBounded(opened, task::isCancelled);
                BrandPackStore.Prepared prepared = app.prepareLocalBrandPack(bytes);
                if (task.isCancelled()) return;
                activity.runOnUiThread(() -> {
                    dismissLocalProgressIfMatches();
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (prepared.alreadyInstalled()) {
                        BrandConfig installed = installedFor(prepared.pack().id());
                        if (installed != null) showAlreadyInstalled(installed);
                        else showImportConfirm(new Candidate(null, prepared, null, false, "本地文件"));
                    } else {
                        showImportConfirm(new Candidate(null, prepared, null, false, "本地文件"));
                    }
                });
            } catch (InterruptedIOException cancelled) {
                activity.runOnUiThread(() -> {
                    dismissLocalProgressIfMatches();
                    tracker.finishIfCurrent(task);
                    if (pageOpen) render();
                });
            } catch (IOException | RuntimeException invalid) {
                activity.runOnUiThread(() -> {
                    dismissLocalProgressIfMatches();
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    activity.toast("导入失败 · " + message(invalid));
                    if (app.needsBrandSelection() && !pageOpen) show();
                    else if (pageOpen) render();
                });
            } finally {
                BrandResourceCenter.TaskHandle.closeQuietly(opened);
            }
        });
    }

    private void showLocalReadingDialog(BrandResourceCenter.TaskHandle task) {
        if (!canDeliverToUi()) return;
        AtomicBoolean userCancelled = new AtomicBoolean(false);
        AlertDialog dialog = activity.dialogBuilder()
                .setTitle("正在读取适配包")
                .setMessage("正在读取文件并验证适配包签名…")
                .setNegativeButton("取消", (d, w) -> {
                    userCancelled.set(true);
                    cancelTaskAsync(task);
                })
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> {
            userCancelled.set(true);
            cancelTaskAsync(task);
        });
        localProgressDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (localProgressDialog == dialog) localProgressDialog = null;
            if (userCancelled.get() && !closingForTransition && canDeliverToUi()) {
                if (app.needsBrandSelection() && !pageOpen) show();
                else if (pageOpen) render();
            }
        });
        showDecorated(dialog);
    }

    private void dismissLocalProgressIfMatches() {
        AlertDialog current = localProgressDialog;
        if (current != null) {
            localProgressDialog = null;
            if (current.isShowing()) current.dismiss();
        }
    }

    private void dismissSecondaryDialogsForTransition() {
        boolean previous = closingForTransition;
        closingForTransition = true;
        try {
            if (confirmDialog != null) {
                AlertDialog closing = confirmDialog;
                confirmDialog = null;
                if (closing.isShowing()) closing.dismiss();
            }
            if (auxiliaryDialog != null) {
                AlertDialog closing = auxiliaryDialog;
                auxiliaryDialog = null;
                if (closing.isShowing()) closing.dismiss();
            }
            if (localProgressDialog != null) {
                AlertDialog closing = localProgressDialog;
                localProgressDialog = null;
                if (closing.isShowing()) closing.dismiss();
            }
        } finally {
            closingForTransition = previous;
        }
    }

    private void cancelActiveCatalogStreamAsync() {
        Closeable catalogStream = activeCatalogStream.getAndSet(null);
        if (catalogStream != null) {
            closeExecutor.execute(() -> BrandResourceCenter.TaskHandle.closeQuietly(catalogStream));
        }
    }

    private void cancelActiveTaskAsync() {
        cancelActiveCatalogStreamAsync();
        Closeable stream = tracker.cancelActiveTask();
        if (stream != null) {
            closeExecutor.execute(() -> BrandResourceCenter.TaskHandle.closeQuietly(stream));
        }
    }

    private void cancelTaskAsync(BrandResourceCenter.TaskHandle task) {
        Closeable stream = task.cancel();
        if (tracker.activeTask() == task) {
            tracker.cancelActiveTask();
        }
        if (stream != null) {
            closeExecutor.execute(() -> BrandResourceCenter.TaskHandle.closeQuietly(stream));
        }
        if (pageOpen && canDeliverToUi()) render();
    }

    private void showInternal(String linkId) {
        if (!canDeliverToUi()) return;
        cancelActiveTaskAsync();
        dismissSecondaryDialogsForTransition();
        tracker.beginNewPageSession(false);
        pendingLinkId = linkId;
        boolean wasOpen = pageOpen;
        pageOpen = true;
        page.setVisibility(View.VISIBLE);
        if (!wasOpen) {
            page.requestFocus();
            onOpenPage.run();
            page.requestApplyInsets();
            pageScroll.scrollTo(0, 0);
        }
        syncHeaderScroll();
        if (snapshot == null || linkId != null) {
            loadCatalog();
        } else {
            render();
            loadCatalog();
        }
    }

    private void updateHeaderBar() {
        boolean firstSelection = app.needsBrandSelection();
        backButton.setVisibility(firstSelection ? View.GONE : View.VISIBLE);
        pageTitle.setText(firstSelection ? "选择车辆品牌" : "车辆品牌");
        boolean canForce = !forceRefreshingCatalog && tracker.canForceRefreshCatalog();
        refreshButton.setText(forceRefreshingCatalog ? "强刷中…" : "强制刷新");
        refreshButton.setEnabled(canForce);
    }

    private void loadCatalog() {
        loadCatalogInternal(false);
    }

    void forceRefreshCatalog() {
        if (!pageOpen) return;
        if (!tracker.canForceRefreshCatalog()) {
            activity.toast("正在处理适配包任务，请稍候或先取消");
            updateHeaderBar();
            return;
        }
        hideKeyboard();
        cancelActiveCatalogStreamAsync();
        previewInFlight.clear();
        loadCatalogInternal(true);
    }

    private void loadCatalogInternal(boolean forceRefresh) {
        if (!pageOpen) return;
        if (tracker.hasActiveTask()) {
            updateHeaderBar();
            return;
        }
        int life = tracker.lifecycleId();
        int requestSeq = tracker.nextCatalogRequest();
        catalogLoading = true;
        forceRefreshingCatalog = forceRefresh;
        render();
        URL url = catalogUrl();
        executor.execute(() -> {
            BrandCatalog.Snapshot loaded = BrandCatalog.load(
                    activity,
                    url,
                    forceRefresh,
                    () -> !tracker.isCurrentCatalogRequest(life, requestSeq),
                    activeCatalogStream::set);
            activity.runOnUiThread(() -> {
                if (!canDeliverToUi() || !pageOpen || !tracker.isCurrentCatalogRequest(life, requestSeq)) return;
                snapshot = loaded;
                catalogLoading = false;
                boolean wasManualForce = forceRefreshingCatalog;
                forceRefreshingCatalog = false;
                render();
                if (wasManualForce) {
                    if (loaded.online()) {
                        activity.toast("已强制刷新品牌目录（共 " + loaded.entries().size() + " 个在线适配包）");
                    } else {
                        activity.toast("目录拉取失败，可前往夸克网盘下载 .brandpack 手动导入");
                    }
                }
                if (pendingLinkId != null) processPendingLink();
            });
        });
    }

    private void processPendingLink() {
        if (pendingLinkId == null || snapshot == null) return;
        String id = pendingLinkId;
        pendingLinkId = null;
        BrandCatalog.Entry entry = snapshot.entries().stream().filter(item -> item.id().equals(id)).findFirst().orElse(null);
        if (entry == null) {
            activity.toast("目录中没有该品牌，或导入链接已失效");
            render();
            return;
        }
        if (entry.minPhoneVersionCode() > BuildConfig.VERSION_CODE) {
            activity.toast(BrandResourceCenter.incompatibleUpgradePrompt(entry));
            render();
            return;
        }
        BrandConfig installed = installedFor(entry.id());
        if (installed != null && installed.pack.version() == entry.version()) {
            if (installed.pack.icon() != null && BrandIcons.verifiedCached(activity, installed.pack) == null) {
                startIconRepair(installed, entry, "官网链接", true);
                return;
            }
            showAlreadyInstalled(installed);
            return;
        }
        if (installed != null && installed.pack.version() > entry.version()) {
            activity.toast("已安装更新版本，无需重复导入");
            render();
            return;
        }
        startDownload(entry, "官网链接", true);
    }

    private void render() {
        if (!pageOpen) return;
        updateHeaderBar();
        pendingPreviewSlots.clear();
        pageBody.removeAllViews();

        List<BrandConfig> installedExternal = new ArrayList<>();
        for (BrandConfig brand : app.brandOptions()) {
            if (brand.external()) installedExternal.add(brand);
        }
        List<BrandCatalog.Entry> catalogEntries = snapshot == null ? List.of() : snapshot.entries();
        if (activeFilter == FilterTab.INSTALLED && installedExternal.isEmpty()) {
            activeFilter = FilterTab.ALL;
        }

        boolean hasTwoWheel = shouldShowCategoryFilterBar(catalogEntries, installedExternal);
        if (!hasTwoWheel && activeCategory != CategoryTab.ALL) {
            activeCategory = CategoryTab.ALL;
        }
        List<BrandConfig> filteredBuiltIns = new ArrayList<>();
        for (BrandConfig builtIn : BrandConfig.options()) {
            if (activeCategory.matches(builtIn.vehicleType())) filteredBuiltIns.add(builtIn);
        }
        List<BrandCatalog.Entry> filteredCatalog = new ArrayList<>();
        for (BrandCatalog.Entry e : catalogEntries) {
            if (activeCategory.matches(e.vehicleType())) filteredCatalog.add(e);
        }
        List<BrandConfig> filteredInstalled = new ArrayList<>();
        for (BrandConfig b : installedExternal) {
            if (activeCategory.matches(b.vehicleType())) filteredInstalled.add(b);
        }
        if ((activeFilter == FilterTab.INSTALLED && filteredInstalled.isEmpty())
                || (activeFilter == FilterTab.BUILT_IN && filteredBuiltIns.isEmpty())) {
            activeFilter = FilterTab.ALL;
        }

        BrandDirectory.DirectoryView directory = BrandDirectory.organize(
                filteredBuiltIns,
                filteredCatalog,
                filteredInstalled,
                BrandDirectory.SourceFilter.fromKey(activeFilter.key),
                activeGroupId,
                searchQuery);
        activeGroupId = directory.effectiveGroupId();

        int externalUnionCount = countExternalUnion(filteredCatalog, filteredInstalled);
        boolean hasHero = !directory.hasSearchQuery();
        if (hasHero) {
            addHeroCard();
        }
        if (hasTwoWheel) {
            addCategorySegmentBar(catalogEntries, installedExternal, hasHero);
        }
        addFilterBar(filteredBuiltIns.size(), filteredCatalog.size(), filteredInstalled.size(),
                externalUnionCount, hasHero || hasTwoWheel);
        addAutomakerChipBar(directory);
        addActiveTaskOrNoticeBanner();
        addGroupedDirectorySections(directory, filteredCatalog);
        addLocalImportCard();
        if (!pendingPreviewSlots.isEmpty()) {
            pageScroll.post(this::dispatchVisiblePreviewLogos);
        }
    }

    private static int countExternalUnion(List<BrandCatalog.Entry> catalogEntries, List<BrandConfig> installedExternal) {
        Set<String> slugs = new LinkedHashSet<>();
        for (BrandCatalog.Entry entry : catalogEntries) {
            if (entry != null) slugs.add(BrandDirectory.normalizeSlug(entry.id()));
        }
        for (BrandConfig ext : installedExternal) {
            if (ext != null && ext.external() && ext.pack != null) {
                slugs.add(BrandDirectory.normalizeSlug(ext.pack.id()));
            }
        }
        return slugs.size();
    }

    private void addHeroCard() {
        LinearLayout hero = makeCard(true, 20);
        hero.setPadding(dp(16), dp(14), dp(16), dp(14));
        if (app.needsBrandSelection()) {
            TextView eyebrow = makeText("首次设置", 11, Tone.ACCENT, true);
            add(hero, eyebrow, 0);
            TextView title = makeText("选择你的车辆品牌", 18, Tone.INK, true);
            add(hero, title, 4);
            TextView desc = makeText("已按所属车企归类并支持直接搜索；内置品牌一键启用，在线适配包免预装官方 App 直接下载。", 13, Tone.MUTED, false);
            desc.setLineSpacing(dp(2), 1f);
            add(hero, desc, 4);
            TextView unlistedEntry = makeText("没找到你的车型品牌？采集小组件快照申请新车适配 ›", 13, Tone.ACCENT, true);
            unlistedEntry.setPadding(0, dp(6), 0, dp(2));
            unlistedEntry.setOnClickListener(v -> {
                if (!tracker.hasActiveTask()) activity.openNewBrandAdaptationFlow();
            });
            add(hero, unlistedEntry, 4);
            add(pageBody, hero, 0);
            return;
        }

        BrandConfig current = app.brand;
        LinearLayout row = row();
        View iconBox = makeIconFrame(activity.brandIcon(current), 46, 30, 13);
        row.addView(iconBox, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout info = column();
        BrandDirectory.BrandMeta currentMeta = BrandDirectory.resolveMeta(
                current.id, displayBrandName(current), current.packageName, current.vehicleType());
        String eyebrowCopy = currentMeta.group() == BrandDirectory.GROUP_OTHER
                ? "当前使用品牌"
                : "当前使用品牌 · " + currentMeta.group().chipLabel();
        TextView eyebrow = makeText(eyebrowCopy, 11, Tone.ACCENT, true);
        add(info, eyebrow, 0);
        TextView name = makeText(displayBrandName(current), 18, Tone.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        add(info, name, 2);

        BrandCatalog.Entry matching = null;
        BrandCatalog.Entry update = null;
        boolean needsIconRepair = false;
        String summary;
        if (current.external() && current.pack != null) {
            String slug = current.pack.id().toLowerCase(Locale.ROOT);
            matching = snapshot == null ? null : snapshot.entries().stream()
                    .filter(item -> item.id().equals(slug)).findFirst().orElse(null);
            if (matching != null && matching.version() > current.pack.version()
                    && matching.minPhoneVersionCode() <= BuildConfig.VERSION_CODE) {
                update = matching;
            }
            needsIconRepair = current.pack.icon() != null && BrandIcons.verifiedCached(activity, current.pack) == null;
            summary = "外置适配包 v" + current.pack.version()
                    + (update != null ? " · 可更新 v" + update.version() : "");
        } else {
            summary = "内置品牌 · " + builtInCapabilitySummary(current);
        }
        TextView detail = makeText(summary, 12, Tone.MUTED, false);
        add(info, detail, 2);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMarginStart(dp(12));
        infoParams.setMarginEnd(dp(8));
        row.addView(info, infoParams);

        boolean busy = tracker.hasActiveTask();
        if (update != null) {
            BrandCatalog.Entry targetUpdate = update;
            Button updateBtn = makeButton("更新 v" + targetUpdate.version(), ButtonKind.PRIMARY, !busy,
                    () -> startDownload(targetUpdate, "官网", false));
            styleCompactAction(updateBtn);
            row.addView(updateBtn);
        } else if (needsIconRepair) {
            BrandCatalog.Entry targetEntry = matching;
            Button repairBtn = makeButton("修复图标", ButtonKind.NORMAL, !busy,
                    () -> startIconRepair(current, targetEntry, "官网", false));
            styleCompactAction(repairBtn);
            row.addView(repairBtn);
        } else {
            row.addView(makeBadge("使用中", true));
        }

        add(hero, row, 0);
        TextView switchHint = makeText(BrandProfileStore.brandCenterHint(), 12, Tone.MUTED, false);
        switchHint.setLineSpacing(dp(2), 1f);
        add(hero, switchHint, 10);
        add(pageBody, hero, 0);
    }

    private void addCategorySegmentBar(
            List<BrandCatalog.Entry> catalogEntries,
            List<BrandConfig> installedExternal,
            boolean hasHeroAbove) {
        Set<String> carSlugs = new LinkedHashSet<>();
        Set<String> twoWheelSlugs = new LinkedHashSet<>();
        for (BrandConfig builtIn : BrandConfig.options()) {
            carSlugs.add(builtIn.id.toLowerCase(Locale.ROOT));
        }
        for (BrandCatalog.Entry e : catalogEntries) {
            if (e.isTwoWheel()) twoWheelSlugs.add(e.id());
            else carSlugs.add(e.id());
        }
        for (BrandConfig ext : installedExternal) {
            String slug = ext.id.toLowerCase(Locale.ROOT);
            if (ext.isTwoWheel()) twoWheelSlugs.add(slug);
            else carSlugs.add(slug);
        }

        HorizontalScrollView scroller = new HorizontalScrollView(activity);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        LinearLayout chips = row();
        addCategoryChip(chips, "全部", CategoryTab.ALL, 0);
        addCategoryChip(chips, "汽车 (" + carSlugs.size() + ")", CategoryTab.CAR, 8);
        addCategoryChip(chips, "两轮电动车 (" + twoWheelSlugs.size() + ")", CategoryTab.TWO_WHEEL, 8);
        scroller.addView(chips, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(pageBody, scroller, hasHeroAbove ? 12 : 0);
    }

    private void addCategoryChip(LinearLayout parent, String label, CategoryTab tab, int startGapDp) {
        Button chip = makeButton(label, ButtonKind.SELECTABLE, true, () -> {
            if (activeCategory == tab) return;
            activeCategory = tab;
            activeGroupId = BrandDirectory.ALL_GROUPS;
            pageScroll.scrollTo(0, 0);
            render();
        });
        chip.setActivated(activeCategory == tab);
        chip.setMinHeight(dp(36));
        chip.setMinimumHeight(dp(36));
        chip.setPadding(dp(14), dp(4), dp(14), dp(4));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (startGapDp > 0) params.setMarginStart(dp(startGapDp));
        parent.addView(chip, params);
    }

    private void addFilterBar(int builtInCount, int onlineCount, int installedCount,
                              int externalUnionCount, boolean hasTopAbove) {
        HorizontalScrollView scroller = new HorizontalScrollView(activity);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        LinearLayout chips = row();

        int totalCount = builtInCount + externalUnionCount;
        String allLabel = totalCount > 0 ? "全部 (" + totalCount + ")" : "全部";
        addFilterChip(chips, allLabel, FilterTab.ALL, 0);
        if (builtInCount > 0) {
            addFilterChip(chips, "内置品牌 (" + builtInCount + ")", FilterTab.BUILT_IN, 8);
        }
        String onlineLabel = onlineCount > 0 ? "在线适配包 (" + onlineCount + ")" : "在线适配包";
        addFilterChip(chips, onlineLabel, FilterTab.ONLINE, 8);
        if (installedCount > 0) {
            addFilterChip(chips, "已下载 (" + installedCount + ")", FilterTab.INSTALLED, 8);
        }

        scroller.addView(chips, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(pageBody, scroller, hasTopAbove ? 10 : 0);
    }

    private void addFilterChip(LinearLayout parent, String label, FilterTab tab, int startGapDp) {
        Button chip = makeButton(label, ButtonKind.SELECTABLE, true, () -> {
            if (activeFilter == tab) return;
            activeFilter = tab;
            pageScroll.scrollTo(0, 0);
            render();
        });
        chip.setActivated(activeFilter == tab);
        chip.setMinHeight(dp(35));
        chip.setMinimumHeight(dp(35));
        chip.setPadding(dp(13), dp(4), dp(13), dp(4));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (startGapDp > 0) params.setMarginStart(dp(startGapDp));
        parent.addView(chip, params);
    }

    private void addAutomakerChipBar(BrandDirectory.DirectoryView directory) {
        List<BrandDirectory.GroupChip> groupChips = directory.groupChips();
        if (groupChips.size() <= 1) return;

        int totalInChips = 0;
        for (BrandDirectory.GroupChip item : groupChips) {
            totalInChips += item.count();
        }

        HorizontalScrollView scroller = new HorizontalScrollView(activity);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        LinearLayout chips = row();

        addAutomakerChip(chips, "全部车企 (" + totalInChips + ")", BrandDirectory.ALL_GROUPS,
                BrandDirectory.ALL_GROUPS.equals(directory.effectiveGroupId()), 0);
        for (BrandDirectory.GroupChip item : groupChips) {
            String groupId = item.group().id();
            boolean selected = groupId.equals(directory.effectiveGroupId());
            String label = item.group().chipLabel() + " (" + item.count() + ")";
            addAutomakerChip(chips, label, groupId, selected, 7);
        }

        scroller.addView(chips, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(pageBody, scroller, 8);
    }

    private void addAutomakerChip(LinearLayout parent, String label, String groupId, boolean selected, int startGapDp) {
        Button chip = makeButton(label, ButtonKind.SELECTABLE, true, () -> {
            String nextGroup = selected && !BrandDirectory.ALL_GROUPS.equals(groupId)
                    ? BrandDirectory.ALL_GROUPS : groupId;
            if (nextGroup.equals(activeGroupId)) return;
            activeGroupId = nextGroup;
            collapsedGroups.remove(nextGroup);
            pageScroll.scrollTo(0, 0);
            render();
        });
        chip.setActivated(selected);
        chip.setMinHeight(dp(32));
        chip.setMinimumHeight(dp(32));
        chip.setPadding(dp(12), dp(3), dp(12), dp(3));
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (startGapDp > 0) params.setMarginStart(dp(startGapDp));
        parent.addView(chip, params);
    }

    private void addActiveTaskOrNoticeBanner() {
        String downloadingId = tracker.downloadingBrandId();
        BrandResourceCenter.TaskHandle currentTask = tracker.activeTask();
        if (downloadingId != null && currentTask != null) {
            BrandCatalog.Entry active = snapshot == null ? null : snapshot.entries().stream()
                    .filter(item -> item.id().equals(downloadingId)).findFirst().orElse(null);
            String targetName = active != null ? "「" + active.name() + "」" : "品牌资源";
            String text = currentTask.kind() == BrandResourceCenter.TaskKind.REPAIR_ICON
                    ? "正在下载" + targetName + "图标并校验签名摘要…"
                    : "正在下载" + targetName + " v" + currentTask.targetVersion() + " 适配包并验证签名…";
            LinearLayout banner = makeCard(true, 14);
            banner.setPadding(dp(14), dp(10), dp(12), dp(10));
            LinearLayout row = row();
            TextView label = makeText(text, 13, Tone.INK, false);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            textParams.setMarginEnd(dp(8));
            row.addView(label, textParams);
            Button cancel = makeButton("取消", ButtonKind.NORMAL, true, () -> cancelTaskAsync(currentTask));
            styleCompactAction(cancel);
            row.addView(cancel);
            add(banner, row, 0);
            add(pageBody, banner, 10);
            return;
        }

        if (!catalogLoading && snapshot != null && !snapshot.online()) {
            LinearLayout banner = makeCard(true, 16);
            banner.setPadding(dp(15), dp(13), dp(15), dp(13));
            String headline = snapshot.fromCache()
                    ? "在线目录连接超时 · 当前显示本地缓存"
                    : "在线品牌目录拉取失败";
            add(banner, makeText(headline, 14, Tone.INK, true), 0);

            String guidance = snapshot.notice()
                    + "\n可打开夸克网盘进入「" + BrandCatalog.QUARK_BRAND_PACK_FOLDER
                    + "」文件夹下载对应品牌的 .brandpack 适配包，再点击下方「导入本地 .brandpack」手动安装；也可切换网络后点击「强制刷新」。";
            TextView detail = makeText(guidance, 12, Tone.MUTED, false);
            detail.setLineSpacing(dp(2), 1f);
            add(banner, detail, 4);

            boolean busy = tracker.hasActiveTask();
            FlowLayout actions = new FlowLayout(activity, dp(8), dp(8));
            Button quarkBtn = makeButton("去夸克网盘下载", ButtonKind.PRIMARY, !busy, () -> {
                hideKeyboard();
                activity.openQuarkBrandPacks();
            });
            styleCompactAction(quarkBtn);
            actions.addView(quarkBtn);

            Button importBtn = makeButton("导入本地 .brandpack", ButtonKind.NORMAL, !busy,
                    this::openLocalBrandPackPicker);
            styleCompactAction(importBtn);
            actions.addView(importBtn);

            if (tracker.canForceRefreshCatalog()) {
                Button forceBtn = makeButton("强制刷新", ButtonKind.NORMAL, true, this::forceRefreshCatalog);
                styleCompactAction(forceBtn);
                actions.addView(forceBtn);
            }
            add(banner, actions, 10);
            add(pageBody, banner, 10);
        }
    }

    private void addSectionHeader(String title, String subtitle) {
        LinearLayout header = column();
        TextView heading = makeText(title, 15, Tone.INK, true);
        heading.setAccessibilityHeading(true);
        add(header, heading, 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            add(header, makeText(subtitle, 12, Tone.MUTED, false), 2);
        }
        add(pageBody, header, 16);
    }

    private void addGroupedDirectorySections(
            BrandDirectory.DirectoryView directory,
            List<BrandCatalog.Entry> catalogEntries) {
        if (directory.hasSearchQuery()) {
            if (directory.matchedCount() == 0) {
                boolean offlineNoCatalog = !catalogLoading && snapshot != null && !snapshot.online() && catalogEntries.isEmpty();
                LinearLayout empty = makeCard(offlineNoCatalog, 18);
                empty.setPadding(dp(16), dp(15), dp(16), dp(15));
                add(empty, makeText("未找到与「" + directory.normalizedQuery() + "」匹配的品牌", 15, Tone.INK, true), 0);
                String hint = catalogLoading && catalogEntries.isEmpty()
                        ? "正在获取在线品牌目录，请稍候；也可尝试搜索车企或子品牌简称。"
                        : offlineNoCatalog
                                ? "当前在线品牌目录未加载成功（" + snapshot.failureReason()
                                        + "），仅检索了内置与已下载品牌。若该品牌已发布适配包，可打开夸克网盘进入「"
                                        + BrandCatalog.QUARK_BRAND_PACK_FOLDER + "」下载 .brandpack 并手动导入。"
                                : "支持输入品牌简称、所属车企、子品牌或拼音（如 丰田、哈弗、大众、BYD）。若你的爱车暂未收录，可直接采集官方小组件快照提交适配。";
                TextView body = makeText(hint, 12, Tone.MUTED, false);
                body.setLineSpacing(dp(2), 1f);
                add(empty, body, 5);

                boolean busy = tracker.hasActiveTask();
                FlowLayout actions = new FlowLayout(activity, dp(8), dp(8));
                if (offlineNoCatalog && !busy) {
                    Button quarkBtn = makeButton("去夸克网盘下载", ButtonKind.PRIMARY, true, () -> {
                        hideKeyboard();
                        activity.openQuarkBrandPacks();
                    });
                    styleCompactAction(quarkBtn);
                    actions.addView(quarkBtn);

                    Button importBtn = makeButton("导入本地 .brandpack", ButtonKind.NORMAL, true,
                            this::openLocalBrandPackPicker);
                    styleCompactAction(importBtn);
                    actions.addView(importBtn);

                    Button forceBtn = makeButton("强制刷新", ButtonKind.NORMAL, true, this::forceRefreshCatalog);
                    styleCompactAction(forceBtn);
                    actions.addView(forceBtn);
                }

                Button clearBtn = makeButton("清空搜索", ButtonKind.NORMAL, true, this::clearSearch);
                styleCompactAction(clearBtn);
                actions.addView(clearBtn);

                if (!busy) {
                    Button adaptBtn = makeButton("申请新车适配",
                            offlineNoCatalog ? ButtonKind.NORMAL : ButtonKind.PRIMARY,
                            true, () -> {
                                hideKeyboard();
                                activity.openNewBrandAdaptationFlow();
                            });
                    styleCompactAction(adaptBtn);
                    actions.addView(adaptBtn);
                }
                add(empty, actions, 12);
                add(pageBody, empty, 12);
                return;
            }

            String summaryText = "搜索「" + directory.normalizedQuery() + "」匹配到 "
                    + directory.matchedCount() + " 个品牌 · 共 " + directory.sections().size() + " 家车企";
            add(pageBody, makeText(summaryText, 12, Tone.MUTED, false), 10);
        } else if (directory.sections().isEmpty()) {
            LinearLayout empty = makeCard(false, 16);
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            String hint = catalogLoading
                    ? "正在获取在线品牌适配包目录…"
                    : activeFilter == FilterTab.INSTALLED
                            ? "尚未下载外置适配包，可在「在线适配包」或「全部」中一键下载，也可从夸克网盘下载 .brandpack 手动导入。"
                            : "暂未获取到在线品牌目录。你可以前往夸克网盘进入「"
                                    + BrandCatalog.QUARK_BRAND_PACK_FOLDER
                                    + "」下载 .brandpack 文件并手动导入，或点击「强制刷新」重试。";
            TextView hintView = makeText(hint, 13, Tone.MUTED, false);
            hintView.setLineSpacing(dp(2), 1f);
            add(empty, hintView, 0);
            if (!catalogLoading && !tracker.hasActiveTask()) {
                FlowLayout actions = new FlowLayout(activity, dp(8), dp(8));
                Button quarkBtn = makeButton("去夸克网盘下载", ButtonKind.PRIMARY, true, () -> {
                    hideKeyboard();
                    activity.openQuarkBrandPacks();
                });
                styleCompactAction(quarkBtn);
                actions.addView(quarkBtn);

                Button importBtn = makeButton("导入本地 .brandpack", ButtonKind.NORMAL, true,
                        this::openLocalBrandPackPicker);
                styleCompactAction(importBtn);
                actions.addView(importBtn);

                if (tracker.canForceRefreshCatalog()) {
                    Button forceBtn = makeButton("强制刷新", ButtonKind.NORMAL, true, this::forceRefreshCatalog);
                    styleCompactAction(forceBtn);
                    actions.addView(forceBtn);
                }
                add(empty, actions, 12);
            }
            add(pageBody, empty, 12);
            return;
        }

        boolean collapsible = !directory.hasSearchQuery()
                && BrandDirectory.ALL_GROUPS.equals(directory.effectiveGroupId())
                && directory.sections().size() > 1;

        for (BrandDirectory.GroupedSection section : directory.sections()) {
            String groupId = section.group().id();
            boolean collapsed = collapsible && collapsedGroups.contains(groupId);
            addAutomakerGroupHeader(section, collapsible, collapsed);
            if (collapsed) continue;

            boolean hasBuiltIn = !section.builtInItems().isEmpty();
            if (hasBuiltIn) {
                addBuiltInGrid(section.builtInItems());
            }

            List<BrandDirectory.Item> externals = section.externalItems();
            for (int i = 0; i < externals.size(); i++) {
                BrandDirectory.Item item = externals.get(i);
                int topGap = (i == 0 && !hasBuiltIn) ? 8 : 10;
                if (item.kind() == BrandDirectory.ItemKind.ONLINE && item.onlineEntry() != null) {
                    add(pageBody,
                            buildOnlineOrMergedCard(item.onlineEntry(), item.installedExternal(), item.brandNote()),
                            topGap);
                } else if (item.installedExternal() != null) {
                    add(pageBody,
                            buildLocalOnlyExternalCard(item.installedExternal(), item.brandNote()),
                            topGap);
                }
            }
        }

        if (!directory.hasSearchQuery()
                && catalogLoading
                && catalogEntries.isEmpty()
                && (activeFilter == FilterTab.ALL || activeFilter == FilterTab.ONLINE)) {
            LinearLayout loadingCard = makeCard(false, 16);
            loadingCard.setPadding(dp(15), dp(13), dp(15), dp(13));
            add(loadingCard, makeText("正在同步更多车企的在线品牌适配包目录…", 12, Tone.MUTED, false), 0);
            add(pageBody, loadingCard, 12);
        }
    }

    private void addAutomakerGroupHeader(
            BrandDirectory.GroupedSection section,
            boolean collapsible,
            boolean collapsed) {
        LinearLayout header = column();
        header.setPadding(dp(2), dp(4), dp(2), dp(2));

        LinearLayout titleRow = row();
        TextView heading = makeText(section.group().title(), 15, Tone.INK, true);
        heading.setAccessibilityHeading(true);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView countBadge = makeBadge(section.totalCount() + " 个", false);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.setMarginStart(dp(7));
        titleRow.addView(countBadge, badgeParams);

        View spacer = new View(activity);
        titleRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (collapsible) {
            TextView toggle = makeText(collapsed ? "展开 ▾" : "收起 ▴", 12,
                    collapsed ? Tone.ACCENT : Tone.MUTED, collapsed);
            titleRow.addView(toggle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        add(header, titleRow, 0);

        String subtitle = section.group().subtitle();
        if (subtitle != null && !subtitle.isBlank()) {
            TextView subView = makeText(subtitle, 12, Tone.MUTED, false);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            add(header, subView, 2);
        }

        if (collapsible) {
            String groupId = section.group().id();
            header.setClickable(true);
            header.setFocusable(true);
            header.setOnClickListener(v -> {
                if (collapsedGroups.contains(groupId)) collapsedGroups.remove(groupId);
                else collapsedGroups.add(groupId);
                render();
            });
        }
        add(pageBody, header, 16);
    }

    private void addBuiltInGrid(List<BrandDirectory.Item> builtInItems) {
        if (builtInItems.size() == 1) {
            add(pageBody, buildBuiltInCard(builtInItems.get(0).builtIn()), 8);
            return;
        }
        for (int i = 0; i < builtInItems.size(); i += 2) {
            LinearLayout pair = new LinearLayout(activity);
            pair.setOrientation(LinearLayout.HORIZONTAL);
            View left = buildBuiltInCard(builtInItems.get(i).builtIn());
            LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            pair.addView(left, leftParams);
            if (i + 1 < builtInItems.size()) {
                View right = buildBuiltInCard(builtInItems.get(i + 1).builtIn());
                LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                rightParams.setMarginStart(dp(10));
                pair.addView(right, rightParams);
            } else {
                View spacer = new View(activity);
                LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, 1, 1f);
                rightParams.setMarginStart(dp(10));
                pair.addView(spacer, rightParams);
            }
            add(pageBody, pair, i == 0 ? 8 : 10);
        }
    }

    private View buildBuiltInCard(BrandConfig brand) {
        boolean active = !app.needsBrandSelection() && brand == app.brand;
        LinearLayout card = makeCard(active, 16);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout top = row();
        View iconBox = makeIconFrame(activity.brandIcon(brand), 40, 26, 11);
        top.addView(iconBox, new LinearLayout.LayoutParams(dp(40), dp(40)));
        View spacer = new View(activity);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        boolean hasBleKey = brand == BrandConfig.GALAXY || brand == BrandConfig.LYNKCO;
        top.addView(makeBadge(active ? "使用中" : (hasBleKey ? "内置 · 无感钥匙" : "内置"), active));
        add(card, top, 0);

        TextView name = makeText(displayBrandName(brand), 16, Tone.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        add(card, name, 10);

        TextView capabilities = makeText(builtInCapabilitySummary(brand), 12, Tone.MUTED, false);
        capabilities.setMaxLines(2);
        capabilities.setEllipsize(TextUtils.TruncateAt.END);
        add(card, capabilities, 3);

        boolean hasSaved = !active && !app.needsBrandSelection() && app.hasSavedBrandProfile(brand);
        String actionPrompt = active ? "当前车辆品牌 · 点击再添一辆同品牌车 ›"
                : (app.needsBrandSelection() ? "无需下载 · 点击启用 ›"
                : (hasSaved ? "已保留配置 · 点击切换 ›" : "无需下载 · 点击切换 ›"));
        TextView footer = makeText(actionPrompt, 12, Tone.ACCENT, true);
        add(card, footer, 9);

        makeClickableCard(card, 16, () -> activateBrand(brand));
        return card;
    }

    private View buildOnlineOrMergedCard(BrandCatalog.Entry entry, BrandConfig installed, String brandNote) {
        BrandPack pack = installed == null ? null : installed.pack;
        boolean currentBrand = installed != null && !app.needsBrandSelection()
                && app.brand.external() && app.brand.id.equals(installed.id)
                && app.brand.pack != null && app.brand.pack.version() == pack.version();
        boolean hasInstalledIconDigest = pack != null && pack.icon() != null;
        File verifiedInstalledIcon = hasInstalledIconDigest ? BrandIcons.verifiedCached(activity, pack) : null;
        boolean iconVerified = hasInstalledIconDigest && verifiedInstalledIcon != null;

        BrandResourceCenter.OnlineCardPlan plan = BrandResourceCenter.resolveOnlineCard(
                entry, BuildConfig.VERSION_CODE, pack, iconVerified, currentBrand, tracker.activeTask());
        boolean busy = tracker.hasActiveTask();

        LinearLayout card = makeCard(currentBrand, 18);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));

        LinearLayout header = row();
        String rowIconTag = entry.id() + "@v" + entry.version();
        ImageView iconView = new ImageView(activity);
        iconView.setTag(rowIconTag);
        Drawable initialIcon = resolveOnlineRowIcon(entry, installed, verifiedInstalledIcon, iconView, rowIconTag);
        View iconBox = wrapIconView(iconView, initialIcon, 44, 30, 12);
        header.addView(iconBox, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout meta = column();
        LinearLayout titleRow = row();
        TextView title = makeText(entry.name(), 16, Tone.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String badgeText;
        boolean badgeAccent;
        if (currentBrand) {
            badgeText = "当前";
            badgeAccent = true;
        } else if (plan.primary() == BrandResourceCenter.OnlineActionKind.UPDATE) {
            badgeText = "可更新";
            badgeAccent = true;
        } else if (installed != null) {
            badgeText = "已下载";
            badgeAccent = false;
        } else {
            badgeText = entry.status();
            badgeAccent = false;
        }
        if (entry.isTwoWheel()) {
            TextView twoWheelBadge = makeBadge("两轮", true);
            LinearLayout.LayoutParams twParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            twParams.setMarginStart(dp(6));
            titleRow.addView(twoWheelBadge, twParams);
        }
        if (badgeText != null && !badgeText.isBlank()) {
            TextView badge = makeBadge(badgeText, badgeAccent);
            LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeParams.setMarginStart(dp(6));
            titleRow.addView(badge, badgeParams);
        }
        add(meta, titleRow, 0);

        String subtitle = switch (plan.primary()) {
            case UPDATE -> "已装 v" + pack.version() + " → 最新 v" + entry.version();
            case NEWER_INSTALLED -> "已装较新版本 v" + pack.version() + " · 在线目录 v" + entry.version();
            case REPAIR_ICON -> "适配包 v" + pack.version() + " · 品牌图标待修复";
            case LEGACY_NEEDS_UPDATE -> "旧版适配包 v" + pack.version() + " · 缺少签名图标摘要";
            case UPGRADE_PHONE -> entry.isTwoWheel()
                    ? "请升级至新版口袋车控后添加两轮电动车（构建号 ≥ " + entry.minPhoneVersionCode() + "）"
                    : "适配包 v" + entry.version() + " · 需要手机端构建号 " + entry.minPhoneVersionCode();
            default -> "适配包 v" + (installed != null ? pack.version() : entry.version());
        };
        if (brandNote != null && !brandNote.isBlank()
                && plan.primary() != BrandResourceCenter.OnlineActionKind.UPGRADE_PHONE) {
            subtitle += " · " + brandNote;
        }
        if (!currentBrand && installed != null && !app.needsBrandSelection() && app.hasSavedBrandProfile(installed)) {
            subtitle += " · 已保留配置";
        }
        TextView subtitleView = makeText(subtitle, 12, Tone.MUTED, false);
        add(meta, subtitleView, 3);

        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        metaParams.setMarginStart(dp(12));
        metaParams.setMarginEnd(dp(8));
        header.addView(meta, metaParams);

        LinearLayout actions = row();
        if (plan.showSecondaryUse() && installed != null) {
            String useLabel = app.needsBrandSelection() ? "启用" : "切换";
            Button secondaryUse = makeButton(useLabel, ButtonKind.NORMAL, !busy, () -> activateBrand(installed));
            styleCompactAction(secondaryUse);
            LinearLayout.LayoutParams secParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            secParams.setMarginEnd(dp(6));
            actions.addView(secondaryUse, secParams);
        }

        if (plan.primary() == BrandResourceCenter.OnlineActionKind.CURRENT && installed != null) {
            Button addSecond = makeButton("再添一辆", ButtonKind.NORMAL, !busy,
                    () -> activity.confirmAddAdditionalSameBrandVehicle(installed));
            styleCompactAction(addSecond);
            LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            addLp.setMarginEnd(dp(6));
            actions.addView(addSecond, addLp);
        }
        Button primaryBtn = buildPrimaryOnlineButton(entry, installed, plan, busy);
        actions.addView(primaryBtn);
        header.addView(actions);
        add(card, header, 0);

        addFeatureTags(card, entry.id(), entry.features());

        if (plan.primary() == BrandResourceCenter.OnlineActionKind.USE && installed != null && !busy) {
            makeClickableCard(card, 18, () -> activateBrand(installed));
        }
        return card;
    }

    private Button buildPrimaryOnlineButton(BrandCatalog.Entry entry, BrandConfig installed,
                                            BrandResourceCenter.OnlineCardPlan plan, boolean busy) {
        String label;
        boolean enabled;
        ButtonKind kind = plan.primaryHighlight() ? ButtonKind.PRIMARY : ButtonKind.NORMAL;
        Runnable action;
        switch (plan.primary()) {
            case DOWNLOAD -> {
                label = "下载";
                enabled = !busy;
                action = () -> startDownload(entry, "官网", false);
            }
            case UPDATE -> {
                label = "更新 v" + entry.version();
                enabled = !busy;
                action = () -> startDownload(entry, "官网", false);
            }
            case USE -> {
                label = app.needsBrandSelection() ? "启用" : "切换";
                enabled = !busy;
                action = () -> activateBrand(installed);
            }
            case CURRENT -> {
                label = "使用中";
                enabled = false;
                action = null;
            }
            case REPAIR_ICON -> {
                label = "修复图标";
                enabled = !busy;
                action = () -> startIconRepair(installed, entry, "官网", false);
            }
            case LEGACY_NEEDS_UPDATE -> {
                label = "待更新";
                enabled = true;
                action = () -> activity.toast("已安装旧版包缺少图标摘要，请等待并更新新版适配包");
            }
            case NEWER_INSTALLED -> {
                label = "恢复在线 v" + entry.version();
                enabled = !busy;
                action = () -> startCatalogRestoreDownload(entry, installed);
            }
            case DOWNLOADING -> {
                label = "下载中…";
                enabled = false;
                action = null;
            }
            case REPAIRING -> {
                label = "修复中…";
                enabled = false;
                action = null;
            }
            case UPGRADE_PHONE -> {
                label = "需升级";
                enabled = true;
                action = () -> activity.toast(BrandResourceCenter.incompatibleUpgradePrompt(entry));
            }
            default -> {
                label = "下载";
                enabled = !busy;
                action = () -> startDownload(entry, "官网", false);
            }
        }
        Button button = makeButton(label, kind, enabled, action);
        styleCompactAction(button);
        return button;
    }

    private View buildLocalOnlyExternalCard(BrandConfig brand, String brandNote) {
        BrandPack pack = brand.pack;
        boolean currentBrand = !app.needsBrandSelection() && brand == app.brand;
        boolean hasIconDigest = pack.icon() != null;
        boolean iconVerified = hasIconDigest && BrandIcons.verifiedCached(activity, pack) != null;
        boolean busy = tracker.hasActiveTask();

        LinearLayout card = makeCard(currentBrand, 18);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));

        LinearLayout header = row();
        View iconBox = makeIconFrame(activity.brandIcon(brand), 44, 30, 12);
        header.addView(iconBox, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout meta = column();
        LinearLayout titleRow = row();
        TextView title = makeText(brand.name, 16, Tone.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title);
        if (brand.isTwoWheel()) {
            TextView twBadge = makeBadge("两轮", true);
            LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            twLp.setMarginStart(dp(6));
            titleRow.addView(twBadge, twLp);
        }
        TextView badge = makeBadge(currentBrand ? "当前" : "本地已装", currentBrand);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.setMarginStart(dp(6));
        titleRow.addView(badge, badgeParams);
        add(meta, titleRow, 0);

        String notePart = brandNote != null && !brandNote.isBlank() ? " · " + brandNote : "";
        String iconNote = hasIconDigest && !iconVerified ? " · 图标待修复" : "";
        String savedNote = !currentBrand && !app.needsBrandSelection() && app.hasSavedBrandProfile(brand)
                ? " · 已保留配置" : "";
        String subtitle = "适配包 v" + pack.version() + notePart + iconNote + savedNote;
        add(meta, makeText(subtitle, 12, Tone.MUTED, false), 3);

        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        metaParams.setMarginStart(dp(12));
        metaParams.setMarginEnd(dp(8));
        header.addView(meta, metaParams);

        LinearLayout actions = row();
        if (hasIconDigest && !iconVerified) {
            Button repair = makeButton("修复图标", ButtonKind.NORMAL, !busy,
                    () -> startIconRepair(brand, null, "官网", false));
            styleCompactAction(repair);
            LinearLayout.LayoutParams repParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (!currentBrand) repParams.setMarginEnd(dp(6));
            actions.addView(repair, repParams);
        }
        if (currentBrand) {
            Button addSecond = makeButton("再添一辆", ButtonKind.NORMAL, !busy,
                    () -> activity.confirmAddAdditionalSameBrandVehicle(brand));
            styleCompactAction(addSecond);
            LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            addLp.setMarginEnd(dp(6));
            actions.addView(addSecond, addLp);
            Button activeBtn = makeButton("使用中", ButtonKind.NORMAL, false, null);
            styleCompactAction(activeBtn);
            actions.addView(activeBtn);
        } else {
            String useLabel = app.needsBrandSelection() ? "启用" : "切换";
            Button useBtn = makeButton(useLabel, ButtonKind.NORMAL, !busy, () -> activateBrand(brand));
            styleCompactAction(useBtn);
            actions.addView(useBtn);
        }
        header.addView(actions);
        add(card, header, 0);

        addFeatureTags(card, pack.id().toLowerCase(Locale.ROOT), BrandResourceCenter.deriveFeatures(pack));
        if (!currentBrand && !busy) {
            makeClickableCard(card, 18, () -> activateBrand(brand));
        }
        return card;
    }

    private void addFeatureTags(LinearLayout card, String brandKey, List<String> features) {
        if (features == null || features.isEmpty()) return;
        FlowLayout flow = new FlowLayout(activity, dp(6), dp(6));
        boolean expanded = expandedFeatures.contains(brandKey);
        int limit = expanded ? features.size() : Math.min(features.size(), COLLAPSED_FEATURE_LIMIT);
        for (int i = 0; i < limit; i++) {
            flow.addView(makeFeatureTag(features.get(i), false, null));
        }
        if (features.size() > COLLAPSED_FEATURE_LIMIT) {
            String toggleLabel = expanded
                    ? "收起"
                    : "+" + (features.size() - COLLAPSED_FEATURE_LIMIT) + " 项";
            flow.addView(makeFeatureTag(toggleLabel, true, () -> {
                if (expanded) expandedFeatures.remove(brandKey);
                else expandedFeatures.add(brandKey);
                render();
            }));
        }
        add(card, flow, 10);
    }

    private void addLocalImportCard() {
        addSectionHeader("夸克网盘与本地导入", null);
        LinearLayout card = makeCard(false, 18);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));
        add(card, makeText("手动导入 .brandpack 适配包", 15, Tone.INK, true), 0);
        TextView importDesc = makeText(
                "若在线目录拉取缓慢，可打开夸克网盘进入「" + BrandCatalog.QUARK_BRAND_PACK_FOLDER
                        + "」下载对应品牌的 .brandpack 规则文件，再选择本地文件导入。",
                12, Tone.MUTED, false);
        importDesc.setLineSpacing(dp(2), 1f);
        add(card, importDesc, 4);

        boolean busy = tracker.hasActiveTask();
        FlowLayout actions = new FlowLayout(activity, dp(8), dp(8));
        Button pickBtn = makeButton("导入本地 .brandpack", ButtonKind.NORMAL, !busy,
                this::openLocalBrandPackPicker);
        styleCompactAction(pickBtn);
        actions.addView(pickBtn);

        Button quarkBtn = makeButton("打开夸克网盘", ButtonKind.NORMAL, !busy, () -> {
            hideKeyboard();
            activity.openQuarkBrandPacks();
        });
        styleCompactAction(quarkBtn);
        actions.addView(quarkBtn);
        add(card, actions, 10);
        add(pageBody, card, 8);

        addSectionHeader("新品牌适配采样", null);
        LinearLayout probeCard = makeCard(false, 18);
        probeCard.setPadding(dp(14), dp(13), dp(14), dp(13));
        LinearLayout probeRow = row();
        LinearLayout probeCopy = column();
        add(probeCopy, makeText("未收录品牌快照申请适配", 15, Tone.INK, true), 0);
        add(probeCopy, makeText("免提取 APK · 只读挂载车企官方小组件采集零隐私快照并一键提交适配", 12, Tone.MUTED, false), 3);
        LinearLayout.LayoutParams probeCopyParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        probeCopyParams.setMarginEnd(dp(10));
        probeRow.addView(probeCopy, probeCopyParams);

        Button probeBtn = makeButton("申请适配", ButtonKind.NORMAL, !busy, () -> {
            hideKeyboard();
            activity.openNewBrandAdaptationFlow();
        });
        styleCompactAction(probeBtn);
        probeRow.addView(probeBtn);
        add(probeCard, probeRow, 0);
        if (!busy) {
            makeClickableCard(probeCard, 18, () -> {
                hideKeyboard();
                activity.openNewBrandAdaptationFlow();
            });
        }
        add(pageBody, probeCard, 8);
    }

    private record PendingPreviewSlot(BrandCatalog.Entry entry, ImageView targetView, String rowIconTag) {}

    private Drawable resolveOnlineRowIcon(BrandCatalog.Entry entry, BrandConfig installed,
                                          File verifiedInstalledIcon, ImageView targetView, String rowIconTag) {
        if (verifiedInstalledIcon != null) {
            Drawable drawable = decodeIconFile(verifiedInstalledIcon);
            if (drawable != null) return drawable;
        }
        File cachedPreview = BrandIcons.verifiedPreviewCached(activity, entry);
        if (cachedPreview != null) {
            Drawable drawable = decodeIconFile(cachedPreview);
            if (drawable != null) return drawable;
        }
        String pkg = installed != null ? installed.packageName : entry.androidPackage();
        Drawable fallback = officialIcon(pkg);
        if (fallback != null) {
            // Native official App is already installed on device; display its local icon with zero network traffic.
            return fallback;
        }
        if (snapshot != null && snapshot.online()) {
            pendingPreviewSlots.add(new PendingPreviewSlot(entry, targetView, rowIconTag));
        }
        return letterIcon(entry.name());
    }

    private void dispatchVisiblePreviewLogos() {
        if (!pageOpen || pendingPreviewSlots.isEmpty()) return;
        int viewportHeight = pageScroll.getHeight();
        if (viewportHeight <= 0) {
            // Layout not measured yet: cap initial batch to first 6 visible slots and wait for scroll/layout.
            int cap = Math.min(6, pendingPreviewSlots.size());
            for (int i = 0; i < cap; i++) {
                PendingPreviewSlot slot = pendingPreviewSlots.remove(0);
                requestPreviewLogo(slot.entry(), slot.targetView(), slot.rowIconTag());
            }
            return;
        }
        int scrollY = pageScroll.getScrollY();
        int prefetchMargin = dp(240);
        int visibleTop = scrollY - prefetchMargin;
        int visibleBottom = scrollY + viewportHeight + prefetchMargin;
        for (int i = 0; i < pendingPreviewSlots.size(); ) {
            PendingPreviewSlot slot = pendingPreviewSlots.get(i);
            ImageView view = slot.targetView();
            if (!view.isAttachedToWindow()) {
                pendingPreviewSlots.remove(i);
                continue;
            }
            int topInScroll = computeTopRelativeToScroll(view);
            int bottomInScroll = topInScroll + Math.max(dp(44), view.getHeight());
            if (bottomInScroll >= visibleTop && topInScroll <= visibleBottom) {
                pendingPreviewSlots.remove(i);
                requestPreviewLogo(slot.entry(), view, slot.rowIconTag());
            } else {
                i++;
            }
        }
    }

    private int computeTopRelativeToScroll(View view) {
        int y = 0;
        View cur = view;
        while (cur != null && cur != pageScroll) {
            y += cur.getTop();
            if (!(cur.getParent() instanceof View parent)) break;
            cur = parent;
        }
        return y;
    }

    private void requestPreviewLogo(BrandCatalog.Entry entry, ImageView targetView, String rowIconTag) {
        if (!previewInFlight.add(rowIconTag)) return;
        int expectedLife = tracker.lifecycleId();
        URL url = catalogUrl();
        previewExecutor.execute(() -> {
            try {
                File previewFile = BrandResourceCenter.loadOrFetchPreviewIcon(
                        activity, url, entry, true, () -> expectedLife != tracker.lifecycleId());
                if (previewFile == null || expectedLife != tracker.lifecycleId()) return;
                Bitmap bitmap = BitmapFactory.decodeFile(previewFile.getAbsolutePath());
                if (bitmap == null) return;
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !pageOpen || expectedLife != tracker.lifecycleId()) return;
                    if (!rowIconTag.equals(targetView.getTag())) return;
                    targetView.setImageDrawable(new BitmapDrawable(activity.getResources(), bitmap));
                });
            } finally {
                previewInFlight.remove(rowIconTag);
            }
        });
    }

    private Drawable decodeIconFile(File file) {
        if (file == null) return null;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        return bitmap == null ? null : new BitmapDrawable(activity.getResources(), bitmap);
    }

    private void activateBrand(BrandConfig selected) {
        if (selected == null) return;
        hideKeyboard();
        boolean firstSelection = app.needsBrandSelection();
        if (!firstSelection && selected == app.brand) {
            activity.confirmAddAdditionalSameBrandVehicle(selected);
            return;
        }
        if (firstSelection) activity.selectBrand(selected);
        else activity.confirmBrandChange(selected);
    }

    private void startDownload(BrandCatalog.Entry entry, String source, boolean confirmRequired) {
        hideKeyboard();
        BrandResourceCenter.StartResult started = tracker.startTask(
                BrandResourceCenter.TaskKind.DOWNLOAD_PACK, entry.id(), entry.version());
        if (started.status() == BrandResourceCenter.StartStatus.DUPLICATE) return;
        if (started.status() == BrandResourceCenter.StartStatus.BUSY) {
            activity.toast("正在下载另一品牌适配包，请稍候或先取消");
            return;
        }
        BrandResourceCenter.TaskHandle task = started.task();
        render();
        URL url = catalogUrl();
        executor.execute(() -> {
            try {
                BrandResourceCenter.OnlinePrepared online = app.prepareOnlineBrandPack(url, entry, task::isCancelled);
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (online.prepared().alreadyInstalled()) {
                        BrandConfig installed = installedFor(entry.id());
                        if (installed != null && installed.pack.icon() != null
                                && BrandIcons.verifiedCached(activity, installed.pack) == null) {
                            Candidate repair = new Candidate(entry, online.prepared(), online.iconBytes(), true, source);
                            handlePreparedCandidate(repair, confirmRequired);
                        } else if (installed != null) {
                            if (confirmRequired) showAlreadyInstalled(installed);
                            else {
                                render();
                                activity.toast(installed.name + " v" + installed.pack.version() + " 已是最新");
                            }
                        } else {
                            handlePreparedCandidate(new Candidate(entry, online.prepared(), online.iconBytes(), false, source),
                                    confirmRequired);
                        }
                    } else {
                        handlePreparedCandidate(new Candidate(entry, online.prepared(), online.iconBytes(), false, source),
                                confirmRequired);
                    }
                });
            } catch (InterruptedIOException cancelled) {
                activity.runOnUiThread(() -> {
                    if (tracker.finishIfCurrent(task) && pageOpen) render();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (pageOpen) render();
                    showOnlineDownloadFallbackDialog(entry, failure);
                });
            }
        });
    }

    private void startCatalogRestoreDownload(BrandCatalog.Entry entry, BrandConfig installed) {
        if (entry == null) return;
        hideKeyboard();
        BrandResourceCenter.StartResult started = tracker.startTask(
                BrandResourceCenter.TaskKind.DOWNLOAD_PACK, entry.id(), entry.version());
        if (started.status() == BrandResourceCenter.StartStatus.DUPLICATE) return;
        if (started.status() == BrandResourceCenter.StartStatus.BUSY) {
            activity.toast("正在下载另一品牌适配包，请稍候或先取消");
            return;
        }
        BrandResourceCenter.TaskHandle task = started.task();
        BrandPack installedPack = installed == null ? app.installedBrandPack(entry.id().toUpperCase(Locale.ROOT)) : installed.pack;
        render();
        URL url = catalogUrl();
        executor.execute(() -> {
            try {
                BrandResourceCenter.OnlinePrepared restored = BrandResourceCenter.downloadForCatalogRestore(
                        activity, url, entry, installedPack, task::isCancelled);
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (pageOpen) render();
                    showImportConfirm(new Candidate(entry, restored.prepared(), restored.iconBytes(), false, "官网恢复"));
                });
            } catch (InterruptedIOException cancelled) {
                activity.runOnUiThread(() -> {
                    if (tracker.finishIfCurrent(task) && pageOpen) render();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (pageOpen) render();
                    showOnlineDownloadFallbackDialog(entry, failure);
                });
            }
        });
    }

    private void showOnlineDownloadFallbackDialog(BrandCatalog.Entry entry, Throwable failure) {
        String reason = BrandCatalog.describeNetworkFailure(failure);
        if (!canDeliverToUi() || entry == null) {
            activity.toast("下载失败 · " + reason);
            return;
        }
        String msg = "无法从官网节点下载「" + entry.name() + "」适配包（" + reason + "）。\n\n"
                + "你可以打开夸克网盘，进入「" + BrandCatalog.QUARK_BRAND_PACK_FOLDER + "」文件夹下载 "
                + entry.id() + "-v" + entry.version() + ".brandpack，随后点击「导入本地 .brandpack」手动完成安装。";
        AlertDialog dialog = activity.dialogBuilder()
                .setTitle("在线下载适配包失败")
                .setMessage(msg)
                .setNegativeButton("稍后", null)
                .setNeutralButton("导入本地 .brandpack", (d, w) -> openLocalBrandPackPicker())
                .setPositiveButton("去夸克网盘下载", (d, w) -> activity.openQuarkBrandPacks())
                .create();
        replaceAuxiliaryDialog(dialog);
        dialog.setOnDismissListener(d -> {
            if (auxiliaryDialog == dialog) auxiliaryDialog = null;
        });
        showDecorated(dialog);
    }

    private void startIconRepair(BrandConfig installed, BrandCatalog.Entry entry,
                                 String source, boolean confirmRequired) {
        if (installed == null || installed.pack == null) return;
        hideKeyboard();
        BrandPack pack = installed.pack;
        if (pack.icon() == null) {
            activity.toast("当前适配包缺少图标摘要，请更新适配包");
            if (confirmRequired) showAlreadyInstalled(installed);
            return;
        }
        String slug = pack.id().toLowerCase(Locale.ROOT);
        BrandResourceCenter.StartResult started = tracker.startTask(
                BrandResourceCenter.TaskKind.REPAIR_ICON, slug, pack.version());
        if (started.status() == BrandResourceCenter.StartStatus.DUPLICATE) return;
        if (started.status() == BrandResourceCenter.StartStatus.BUSY) {
            activity.toast("正在下载另一品牌资源，请稍候");
            return;
        }
        BrandResourceCenter.TaskHandle task = started.task();
        render();
        URL url = catalogUrl();
        executor.execute(() -> {
            try {
                byte[] iconBytes = app.downloadInstalledBrandIcon(url, pack, task::isCancelled);
                BrandPackStore.Prepared samePrepared = new BrandPackStore.Prepared(pack, new byte[0], true);
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    Candidate candidate = new Candidate(entry, samePrepared, iconBytes, true, source);
                    handlePreparedCandidate(candidate, confirmRequired);
                });
            } catch (InterruptedIOException cancelled) {
                activity.runOnUiThread(() -> {
                    if (tracker.finishIfCurrent(task) && pageOpen) render();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (!canDeliverToUi() || !tracker.finishIfCurrent(task)) return;
                    if (pageOpen) render();
                    activity.toast("修复图标失败 · " + message(failure));
                });
            }
        });
    }

    private void handlePreparedCandidate(Candidate candidate, boolean confirmRequired) {
        BrandResourceCenter.OperationPlan plan = currentPlanFor(candidate);
        if (BrandResourceCenter.shouldAutoCommitDirectDownload(confirmRequired, plan.operation())) {
            commitCandidate(candidate, plan, true);
        } else {
            if (pageOpen) render();
            showImportConfirm(candidate);
        }
    }

    private void showAlreadyInstalled(BrandConfig installed) {
        BrandPack pack = installed.pack;
        boolean hasIconDigest = pack.icon() != null;
        boolean iconVerified = hasIconDigest && BrandIcons.verifiedCached(activity, pack) != null;
        String iconHint = !hasIconDigest
                ? "\n\n当前旧版适配包缺少签名图标摘要，如需品牌图标请更新新版适配包。"
                : (!iconVerified ? "\n\n品牌图标尚未缓存，可点击「修复图标」重新获取。"
                        : "\n\n适配包已在本地保存，无需重复导入。");
        String message = pack.name() + " 适配包 v" + pack.version() + " 已安装（参考官方样本 "
                + BrandResourceCenter.officialVersionLabel(pack) + "，不限制官方 App 版本）。"
                + iconHint;
        boolean canUse = installed != app.brand || app.needsBrandSelection();
        AlertDialog.Builder builder = activity.dialogBuilder().setTitle("已安装该适配包")
                .setMessage(message)
                .setNegativeButton(canUse ? "稍后" : "关闭", null);
        if (canUse) {
            builder.setPositiveButton(app.needsBrandSelection() ? "立即启用" : "切换到该品牌",
                    (d, w) -> activateBrand(installed));
        }
        if (hasIconDigest && !iconVerified) {
            builder.setNeutralButton("修复图标",
                    (d, w) -> startIconRepair(installed, null, "官网", false));
        }
        AlertDialog dialog = builder.create();
        replaceAuxiliaryDialog(dialog);
        dialog.setOnDismissListener(d -> {
            if (auxiliaryDialog == dialog) auxiliaryDialog = null;
            if (pageOpen && !closingForTransition && canDeliverToUi()) render();
        });
        showDecorated(dialog);
    }

    private BrandResourceCenter.OperationPlan currentPlanFor(Candidate candidate) {
        BrandPack targetPack = candidate.prepared().pack();
        BrandPack installedPack = targetPack == null ? null : app.installedBrandPack(targetPack.id());
        boolean brandSelected = !app.needsBrandSelection();
        String currentBrandId = brandSelected && app.brand != null ? app.brand.id : "";
        return BrandResourceCenter.classifyOperation(
                targetPack,
                candidate.iconRepairOnly(),
                candidate.prepared().allowCatalogRestore(),
                installedPack,
                brandSelected,
                currentBrandId);
    }

    private void showImportConfirm(Candidate candidate) {
        if (!canDeliverToUi()) return;
        BrandPack pack = candidate.prepared().pack();
        BrandResourceCenter.OperationPlan shownPlan = currentPlanFor(candidate);
        if (shownPlan.operation() == BrandResourceCenter.ImportOperation.ALREADY_INSTALLED) {
            BrandConfig installed = installedFor(pack.id());
            if (installed != null) {
                showAlreadyInstalled(installed);
                return;
            }
        }
        if (!shownPlan.actionable()) {
            activity.toast("适配包版本状态已变化，请刷新后重试");
            if (pageOpen) render();
            return;
        }
        BrandPack installedPack = app.installedBrandPack(pack.id());
        List<String> features = BrandResourceCenter.deriveFeatures(pack);
        int expectedLife = tracker.lifecycleId();

        View view = buildConfirmView(pack, installedPack, candidate.iconBytes(), candidate.source(),
                features, shownPlan.operation());
        AtomicBoolean committed = new AtomicBoolean(false);
        AlertDialog dialog = activity.dialogBuilder()
                .setView(view)
                .setNegativeButton("取消", null)
                .setPositiveButton(BrandResourceCenter.confirmationButtonLabel(shownPlan.operation()), null)
                .create();
        replaceConfirmDialog(dialog);
        dialog.setOnShowListener(ignored -> {
            if (confirmDialog != dialog) return;
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) positive.setOnClickListener(v -> {
                if (!committed.compareAndSet(false, true)) return;
                positive.setEnabled(false);
                dialog.dismiss();
                if (!canDeliverToUi() || expectedLife != tracker.lifecycleId()) return;
                commitCandidate(candidate, shownPlan, false);
            });
        });
        dialog.setOnDismissListener(d -> {
            if (confirmDialog == dialog) confirmDialog = null;
            if (!committed.get() && !closingForTransition && pageOpen && canDeliverToUi()) {
                render();
            }
        });
        showDecorated(dialog);
    }

    private void showDecorated(AlertDialog dialog) {
        dialog.show();
        dialogs.decorate(dialog);
    }

    private void replaceConfirmDialog(AlertDialog next) {
        AlertDialog previousDialog = confirmDialog;
        confirmDialog = next;
        if (previousDialog != null && previousDialog != next && previousDialog.isShowing()) {
            boolean previousFlag = closingForTransition;
            closingForTransition = true;
            try {
                previousDialog.dismiss();
            } finally {
                closingForTransition = previousFlag;
            }
        }
    }

    private void replaceAuxiliaryDialog(AlertDialog next) {
        AlertDialog previousDialog = auxiliaryDialog;
        auxiliaryDialog = next;
        if (previousDialog != null && previousDialog != next && previousDialog.isShowing()) {
            boolean previousFlag = closingForTransition;
            closingForTransition = true;
            try {
                previousDialog.dismiss();
            } finally {
                closingForTransition = previousFlag;
            }
        }
    }

    private View buildConfirmView(BrandPack pack, BrandPack installedPack, byte[] iconBytes, String source,
                                  List<String> features, BrandResourceCenter.ImportOperation operation) {
        ThemeStyles.Palette colors = currentPalette();
        LinearLayout root = column();
        int topPadDp = dialogs.isMiuixBottomSheetEnabled() ? 8 : 20;
        root.setPadding(dp(22), dp(topPadDp), dp(22), dp(8));

        LinearLayout headerCard = column();
        headerCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        headerCard.setBackground(shape(colors.control(), 16, 0));

        LinearLayout header = row();
        View iconBox = makeStaticIconFrame(iconDrawable(pack, iconBytes), 48, 32, 13, colors);
        header.addView(iconBox, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout titles = column();
        TextView name = new TextView(activity);
        name.setText(pack.name());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(colors.ink());
        add(titles, name, 0);

        String versionLabel = (operation == BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND
                || operation == BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND
                || operation == BrandResourceCenter.ImportOperation.RESTORE_CATALOG_CURRENT
                || operation == BrandResourceCenter.ImportOperation.RESTORE_CATALOG_OTHER) && installedPack != null
                ? "适配包 v" + installedPack.version() + " → v" + pack.version()
                : operation == BrandResourceCenter.ImportOperation.REPAIR_ICON
                        ? "适配包 v" + pack.version() + " · 图标修复"
                        : "适配包 v" + pack.version();
        TextView sub = new TextView(activity);
        sub.setText(versionLabel + " · 来源：" + source);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setTextColor(colors.muted());
        add(titles, sub, 3);

        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMarginStart(dp(12));
        header.addView(titles, titleParams);
        add(headerCard, header, 0);
        add(root, headerCard, 0);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout details = column();
        details.setPadding(0, dp(12), 0, dp(4));

        BrandDirectory.BrandMeta meta = BrandDirectory.resolveMeta(
                pack.id(), pack.name(), pack.packageName(), pack.vehicleType());
        if (meta.group() != BrandDirectory.GROUP_OTHER) {
            String oemLabel = meta.note() != null && !meta.note().isBlank()
                    ? meta.group().title() + "（" + meta.note() + "）"
                    : meta.group().title();
            addConfirmRow(details, "所属车企", oemLabel, colors);
        }

        String officialTarget = BrandResourceCenter.officialVersionLabel(pack);
        if (installedPack != null && installedPack.version() < pack.version()
                && installedPack.officialVersion() != pack.officialVersion()) {
            officialTarget = BrandResourceCenter.officialVersionLabel(installedPack) + " → " + officialTarget;
        }
        addConfirmRow(details, "参考测试样本", officialTarget + "（不限制官方 App 版本）", colors);

        String lockscreenCondition = LockscreenExpectationAndSelfTest.brandCenterConditionCopy(pack);
        if (!lockscreenCondition.isEmpty()) {
            addConfirmRow(details, "锁屏与使用条件", lockscreenCondition, colors);
        }
        if (features != null && !features.isEmpty()) {
            addConfirmRow(details, "支持功能", String.join("、", features), colors);
        }
        if (!pack.changeNotes().isBlank() && operation != BrandResourceCenter.ImportOperation.REPAIR_ICON) {
            addConfirmRow(details, "更新说明", pack.changeNotes(), colors);
        }

        LinearLayout noticeBox = column();
        noticeBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        noticeBox.setBackground(shape(colors.primary(), 12, colors.border()));
        TextView notice = new TextView(activity);
        notice.setText(BrandResourceCenter.confirmationNotice(operation));
        notice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        notice.setTextColor(colors.ink());
        notice.setLineSpacing(dp(2), 1f);
        add(noticeBox, notice, 0);
        TextView verifyNote = new TextView(activity);
        verifyNote.setText("ECDSA 签名与资源摘要校验通过");
        verifyNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        verifyNote.setTextColor(colors.accent());
        add(noticeBox, verifyNote, 4);
        add(details, noticeBox, 10);

        scroll.addView(details, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        add(root, scroll, 0);
        return root;
    }

    private void addConfirmRow(LinearLayout parent, String label, String value, ThemeStyles.Palette colors) {
        LinearLayout row = column();
        TextView keyView = new TextView(activity);
        keyView.setText(label);
        keyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        keyView.setTypeface(Typeface.DEFAULT_BOLD);
        keyView.setTextColor(colors.muted());
        add(row, keyView, 0);

        TextView valView = new TextView(activity);
        valView.setText(value);
        valView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        valView.setTextColor(colors.ink());
        valView.setLineSpacing(dp(2), 1f);
        add(row, valView, 2);
        add(parent, row, parent.getChildCount() == 0 ? 0 : 8);
    }

    private void commitCandidate(Candidate candidate, BrandResourceCenter.OperationPlan shownPlan,
                                 boolean quietInAppCommit) {
        BrandPack pack = candidate.prepared().pack();
        if (pack == null || !pack.hasVerifiedPayload()
                || !pack.id().equals(shownPlan.targetBrandId())
                || !pack.payloadSha256().equals(shownPlan.targetPayloadSha256())) {
            activity.toast("待安装适配包校验状态无效，请重新下载");
            if (pageOpen) render();
            return;
        }
        BrandResourceCenter.OperationPlan livePlan = currentPlanFor(candidate);
        if (!livePlan.equals(shownPlan)) {
            if (livePlan.actionable()) {
                activity.toast("当前品牌或已安装版本已变化，请核对后继续");
                showImportConfirm(candidate);
            } else if (livePlan.operation() == BrandResourceCenter.ImportOperation.ALREADY_INSTALLED) {
                BrandConfig installed = installedFor(pack.id());
                if (installed != null) {
                    if (quietInAppCommit) {
                        if (pageOpen) render();
                        activity.toast(pack.name() + " v" + pack.version() + " 已安装");
                    } else {
                        showAlreadyInstalled(installed);
                    }
                }
            } else {
                activity.toast("已安装版本发生变化，无法继续提交");
                if (pageOpen) render();
            }
            return;
        }

        if (livePlan.operation() == BrandResourceCenter.ImportOperation.REPAIR_ICON) {
            try {
                app.repairBrandIcon(pack, candidate.iconBytes());
                if (pageOpen) render();
                activity.toast(pack.name() + "品牌图标已修复");
            } catch (IOException | RuntimeException failure) {
                if (pageOpen) render();
                activity.toast("修复图标失败 · " + message(failure));
            }
            return;
        }

        boolean wasFirstSelection = app.needsBrandSelection();
        boolean updatesCurrent = livePlan.operation() == BrandResourceCenter.ImportOperation.UPDATE_CURRENT_BRAND
                || livePlan.operation() == BrandResourceCenter.ImportOperation.RESTORE_CATALOG_CURRENT;
        try {
            BrandPack installed = app.commitBrandPack(candidate.prepared(), candidate.iconBytes());
            if (updatesCurrent) {
                close();
                activity.toast("适配包已更新，请重新核对小组件并开启车控授权");
                activity.recreate();
                return;
            }
            if (pageOpen) render();
            if (quietInAppCommit) {
                String actionVerb = (livePlan.operation() == BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND
                        || livePlan.operation() == BrandResourceCenter.ImportOperation.RESTORE_CATALOG_OTHER)
                        ? "已切换至 v" + installed.version()
                        : "v" + installed.version() + " 已下载";
                activity.toast(installed.name() + "适配包" + actionVerb);
                return;
            }
            BrandConfig config = app.brandOptions().stream().filter(item -> item.external()
                    && item.id.equals(installed.id())).findFirst().orElse(null);
            showImported(installed, config, candidate.source(), wasFirstSelection, livePlan.operation());
        } catch (IOException | RuntimeException failure) {
            if (pageOpen) render();
            activity.toast("保存失败 · " + message(failure));
        }
    }

    private void showImported(BrandPack pack, BrandConfig config, String source,
                              boolean wasFirstSelection, BrandResourceCenter.ImportOperation operation) {
        boolean updatedOther = operation == BrandResourceCenter.ImportOperation.UPDATE_OTHER_BRAND
                || operation == BrandResourceCenter.ImportOperation.RESTORE_CATALOG_OTHER;
        String title = updatedOther ? "适配包已更新" : "适配包已保存";
        String summary = updatedOther
                ? pack.name() + " 适配包已更新至 v" + pack.version() + "。"
                : pack.name() + " 适配包 v" + pack.version() + " 已保存。";
        String tail = updatedOther
                ? "当前使用的品牌和车控授权保持不变。"
                : "现在即可切换至该品牌，或稍后在品牌列表中启用。";
        String message = summary
                + "\n参考测试样本：" + BrandResourceCenter.officialVersionLabel(pack) + "（不限制官方 App 版本）"
                + "\n来源：" + source
                + "\n\n" + tail;
        AlertDialog.Builder builder = activity.dialogBuilder().setTitle(title)
                .setMessage(message)
                .setNegativeButton("稍后使用", null);
        if (config != null) {
            builder.setPositiveButton(wasFirstSelection ? "立即启用" : "切换到该品牌", (d, w) -> {
                if (wasFirstSelection) activity.selectBrand(config);
                else activity.confirmBrandChange(config);
            });
        }
        AlertDialog dialog = builder.create();
        replaceAuxiliaryDialog(dialog);
        dialog.setOnDismissListener(d -> {
            if (auxiliaryDialog == dialog) auxiliaryDialog = null;
            if (pageOpen && !closingForTransition && canDeliverToUi()) render();
        });
        showDecorated(dialog);
    }

    private BrandConfig installedFor(String id) {
        String upper = id.toUpperCase(Locale.ROOT);
        for (BrandConfig config : app.brandOptions()) {
            if (config.external() && config.id.equals(upper)) return config;
        }
        return null;
    }

    private static String displayBrandName(BrandConfig brand) {
        return brand == BrandConfig.GALAXY ? "吉利银河" : brand.name;
    }

    private static String builtInCapabilitySummary(BrandConfig brand) {
        return brand == BrandConfig.GALAXY || brand == BrandConfig.LYNKCO
                ? "车况 · 车控 · 无感钥匙 · 快捷磁贴"
                : "车况 · 车控 · 快捷磁贴";
    }

    private Drawable iconDrawable(BrandPack pack, byte[] iconBytes) {
        byte[] effectiveBytes = iconBytes != null ? iconBytes : (pack != null ? pack.inlineIconBytes() : null);
        if (effectiveBytes != null) {
            Bitmap bitmap = BitmapFactory.decodeByteArray(effectiveBytes, 0, effectiveBytes.length);
            if (bitmap != null) return new BitmapDrawable(activity.getResources(), bitmap);
        }
        if (pack != null) {
            File cached = BrandIcons.verifiedCached(activity, pack);
            if (cached != null) {
                Bitmap bitmap = BitmapFactory.decodeFile(cached.getAbsolutePath());
                if (bitmap != null) return new BitmapDrawable(activity.getResources(), bitmap);
            }
            Drawable official = officialIcon(pack.packageName());
            if (official != null) return official;
            return letterIcon(pack.name());
        }
        return letterIcon("车");
    }

    private Drawable officialIcon(String packageName) {
        if (packageName == null) return null;
        PackageManager packages = activity.getPackageManager();
        try {
            Intent launcher = packages.getLaunchIntentForPackage(packageName);
            if (launcher != null) {
                Drawable icon = packages.getActivityIcon(launcher);
                if (icon != null && !isDefaultIcon(packages, icon)) return icon;
            }
            Drawable icon = packages.getApplicationIcon(packageName);
            if (icon != null && !isDefaultIcon(packages, icon)) return icon;
        } catch (PackageManager.NameNotFoundException ignored) {
            // Fall back to the brand initial placeholder.
        }
        return null;
    }

    private static boolean isDefaultIcon(PackageManager packages, Drawable icon) {
        if (Build.VERSION.SDK_INT >= 30) return packages.isDefaultApplicationIcon(icon);
        Drawable.ConstantState state = icon.getConstantState();
        return state != null && state.equals(packages.getDefaultActivityIcon().getConstantState());
    }

    private Drawable letterIcon(String name) {
        int size = dp(96);
        boolean day = dialogs.isDay();
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        background.setColor(day ? MiuixUiPrimitives.LIGHT_PRIMARY_TILE : MiuixUiPrimitives.DARK_PRIMARY_TILE);
        Path squircle = new Path();
        SquircleDrawable.buildSquirclePath(squircle, 0f, 0f, size, size, size * 0.25f);
        canvas.drawPath(squircle, background);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(day ? MiuixUiPrimitives.HYPER_BLUE_DAY : MiuixUiPrimitives.HYPER_BLUE_DARK);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(size * 0.44f);
        String initial = name == null || name.isBlank() ? "车" : name.substring(0, 1);
        Paint.FontMetrics metrics = text.getFontMetrics();
        canvas.drawText(initial, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, text);
        return new BitmapDrawable(activity.getResources(), bitmap);
    }

    private View makeIconFrame(Drawable icon, int boxDp, int iconDp, int radiusDp) {
        ImageView image = new ImageView(activity);
        return wrapIconView(image, icon, boxDp, iconDp, radiusDp);
    }

    private View wrapIconView(ImageView image, Drawable icon, int boxDp, int iconDp, int radiusDp) {
        FrameLayout box = new FrameLayout(activity);
        int pad = Math.max(0, dp((boxDp - iconDp) / 2f));
        box.setPadding(pad, pad, pad, pad);
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
        box.setClipToOutline(true);
        theme.bind(box, (view, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            int bg = MiuixUiPrimitives.isDayPalette(palette) ? 0xFFE8EEF8 : colors.control();
            view.setBackground(squircle(bg, radiusDp, 0));
        });
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageDrawable(icon);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        return box;
    }

    private View makeStaticIconFrame(Drawable icon, int boxDp, int iconDp, int radiusDp, ThemeStyles.Palette colors) {
        FrameLayout box = new FrameLayout(activity);
        int pad = Math.max(0, dp((boxDp - iconDp) / 2f));
        box.setPadding(pad, pad, pad, pad);
        int bg = MiuixUiPrimitives.isDayPalette(colors) ? 0xFFE8EEF8 : colors.surface();
        box.setBackground(squircle(bg, radiusDp, colors.border()));
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageDrawable(icon);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        return box;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private void add(LinearLayout parent, View child, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        parent.addView(child, params);
    }

    static int resolveBrandCardFill(ThemeStyles.Palette palette, boolean highlight, boolean glassEnabled) {
        boolean day = MiuixUiPrimitives.isDayPalette(palette);
        if (highlight) {
            return MiuixUiPrimitives.glassTileFill(day, true, glassEnabled);
        }
        return MiuixUiPrimitives.glassCardFill(day, false, glassEnabled);
    }

    static int resolveBrandCardStroke(ThemeStyles.Palette palette, boolean highlight, boolean glassEnabled) {
        if (highlight) {
            return colors(palette).accent();
        }
        if (!glassEnabled) {
            return 0;
        }
        return MiuixUiPrimitives.isDayPalette(palette)
                ? MiuixUiPrimitives.LIGHT_GLASS_STROKE
                : MiuixUiPrimitives.NIGHT_GLASS_STROKE;
    }

    static int resolveBrandControlFill(ThemeStyles.Palette palette, boolean active, boolean glassEnabled) {
        return MiuixUiPrimitives.glassTileFill(MiuixUiPrimitives.isDayPalette(palette), active, glassEnabled);
    }

    static int resolvePinnedBodyTopPaddingPx(int measuredHeaderHeightPx, int fallbackHeaderHeightPx, int gapPx) {
        int base = measuredHeaderHeightPx > 0 ? measuredHeaderHeightPx : Math.max(0, fallbackHeaderHeightPx);
        return base + Math.max(0, gapPx);
    }

    private void applyBodyPadding(int horizontal) {
        int topPad = resolvePinnedBodyTopPaddingPx(
                headerColumn.getHeight(),
                dp(112) + lastInsetTop,
                dp(8));
        int leftPad = horizontal + lastInsetLeft;
        int rightPad = horizontal + lastInsetRight;
        int bottomPad = dp(28) + lastInsetBottom;
        if (pageBody.getPaddingLeft() != leftPad
                || pageBody.getPaddingTop() != topPad
                || pageBody.getPaddingRight() != rightPad
                || pageBody.getPaddingBottom() != bottomPad) {
            pageBody.setPadding(leftPad, topPad, rightPad, bottomPad);
        }
    }

    private void syncHeaderScroll() {
        int scrollY = pageScroll != null ? pageScroll.getScrollY() : 0;
        float fraction = HandheldMotion.headerCollapseFraction(scrollY, Math.max(1, dp(48)));
        boolean showChrome = fraction > 0.005f;
        boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();

        topBlurView.setBlurEnabled(glass);
        boolean liveBlur = glass && topBlurView.isLiveBlurActive();
        int chromeFill = MiuixUiPrimitives.glassChromeFill(activeHeaderPalette, glass, liveBlur);
        topChromeOverlay.setBackgroundColor(chromeFill);

        if (pageTitle != null) {
            float scale = 1.0f - 0.05f * fraction;
            if (pageTitle.getWidth() > 0) {
                pageTitle.setPivotX(pageTitle.getWidth() / 2f);
                pageTitle.setPivotY(pageTitle.getHeight() / 2f);
            }
            pageTitle.setScaleX(scale);
            pageTitle.setScaleY(scale);
        }

        headerDivider.setAlpha(showChrome ? fraction : 0f);

        if (showChrome && liveBlur) {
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

        if (showChrome) {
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

    private LinearLayout makeCard(boolean highlight, int radiusDp) {
        LinearLayout panel = column();
        int upgraded = MiuixUiPrimitives.upgradedCardRadiusDp(radiusDp);
        theme.bind(panel, (view, palette) -> {
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int fill = resolveBrandCardFill(palette, highlight, glass);
            int stroke = resolveBrandCardStroke(palette, highlight, glass);
            float strokePx = stroke == 0
                    ? 0f
                    : (highlight
                            ? Math.max(1.5f, dp(1.5f))
                            : Math.max(1f, activity.getResources().getDisplayMetrics().density * 0.65f));
            view.setBackground(new SquircleDrawable(fill, stroke, dp(upgraded), strokePx));
        });
        return panel;
    }

    private void makeClickableCard(View card, int radiusDp, Runnable click) {
        card.setClickable(true);
        card.setFocusable(true);
        int upgraded = MiuixUiPrimitives.upgradedCardRadiusDp(radiusDp);
        theme.bind(card, (target, palette) -> target.setForeground(new RippleDrawable(
                ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                null,
                squircle(Color.WHITE, upgraded, 0))));
        HandheldMotion.attachSpringPress(card);
        card.setOnClickListener(v -> click.run());
    }

    private void bindBackground(View view, int radiusDp) {
        theme.bind(view, (target, palette) -> {
            int bg = colors(palette).background();
            if (radiusDp <= 0) {
                if (PhoneUiKit.isGlobalGlassEffectEnabled()) {
                    target.setBackground(MiuixUiPrimitives.auroraBackdrop(
                            MiuixUiPrimitives.isDayPalette(palette)));
                } else {
                    target.setBackgroundColor(bg);
                }
            } else {
                target.setBackground(squircle(bg, radiusDp, 0));
            }
        });
    }

    private TextView makeText(String value, int sizeSp, Tone tone, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        theme.bind(view, (target, palette) -> ((TextView) target).setTextColor(toneColor(colors(palette), tone)));
        return view;
    }

    private TextView makeBadge(String text, boolean accent) {
        TextView badge = new TextView(activity);
        badge.setText(text);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(2.5f), dp(8), dp(2.5f));
        theme.bind(badge, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int fg = accent ? colors.accent() : colors.muted();
            int bg = accent
                    ? ((colors.accent() & 0x00ffffff) | (day ? 0x1e000000 : 0x26000000))
                    : colors.control();
            ((TextView) target).setTextColor(fg);
            target.setBackground(shape(bg, 999, 0));
        });
        return badge;
    }

    private TextView makeFeatureTag(String label, boolean interactive, Runnable click) {
        boolean foregroundNotice = ForegroundLaunchPolicy.isForegroundFeatureTag(label);
        TextView tag = new TextView(activity);
        tag.setText(label);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        if (interactive || foregroundNotice) tag.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tag.setSingleLine(true);
        tag.setPadding(dp(8.5f), dp(3.5f), dp(8.5f), dp(3.5f));
        theme.bind(tag, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            boolean day = MiuixUiPrimitives.isDayPalette(palette);
            int textColor = foregroundNotice
                    ? (day ? 0xff9a5200 : 0xfff5be6b)
                    : (interactive ? colors.accent() : colors.muted());
            ((TextView) target).setTextColor(textColor);
            int fill = foregroundNotice
                    ? (day ? 0x22d97706 : 0x2cf59e0b)
                    : (interactive
                            ? ((colors.accent() & 0x00ffffff) | (day ? 0x18000000 : 0x22000000))
                            : colors.control());
            int stroke = foregroundNotice
                    ? (day ? 0x55d97706 : 0x66f59e0b)
                    : 0;
            Drawable base = squircle(fill, 9, stroke);
            if (interactive) {
                target.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(MiuixUiPrimitives.rippleFor(palette)),
                        base,
                        squircle(Color.WHITE, 9, 0)));
            } else {
                target.setBackground(base);
            }
        });
        if (interactive && click != null) {
            tag.setClickable(true);
            tag.setFocusable(true);
            tag.setOnClickListener(v -> click.run());
        }
        return tag;
    }

    private Button makeButton(String text, ButtonKind kind, boolean enabled, Runnable action) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setEnabled(enabled);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(42));
        button.setMinimumHeight(dp(42));
        button.setPadding(dp(13), dp(5), dp(13), dp(5));
        button.setStateListAnimator(null);
        if (kind == ButtonKind.PRIMARY) {
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        theme.bind(button, (target, palette) -> {
            ThemeStyles.Palette colors = colors(palette);
            int textColor = switch (kind) {
                case PRIMARY -> Color.WHITE;
                case QUIET -> colors.accent();
                case SELECTABLE -> colors.ink();
                default -> colors.ink();
            };
            if (kind == ButtonKind.SELECTABLE) {
                ((TextView) target).setTextColor(new ColorStateList(
                        new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_activated}, {}},
                        new int[]{colors.muted(), colors.accent(), colors.ink()}));
            } else {
                ((TextView) target).setTextColor(new ColorStateList(
                        new int[][]{{-android.R.attr.state_enabled}, {}},
                        new int[]{colors.muted(), textColor}));
            }
            boolean glass = PhoneUiKit.isGlobalGlassEffectEnabled();
            int idleControl = resolveBrandControlFill(palette, false, glass);
            int radius = kind == ButtonKind.SELECTABLE ? 18 : 15;
            int fill = switch (kind) {
                case PRIMARY -> colors.accent();
                case QUIET -> Color.TRANSPARENT;
                default -> idleControl;
            };
            Drawable normal = squircle(fill, radius, 0);
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{-android.R.attr.state_enabled}, squircle(idleControl, radius, 0));
            if (kind == ButtonKind.SELECTABLE) {
                states.addState(new int[]{android.R.attr.state_activated},
                        squircle(resolveBrandControlFill(palette, true, glass), radius, colors.accent()));
            }
            states.addState(new int[0], normal);
            int ripple = kind == ButtonKind.PRIMARY ? 0x33FFFFFF : MiuixUiPrimitives.rippleFor(palette);
            target.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), states,
                    kind == ButtonKind.QUIET ? squircle(Color.WHITE, radius, 0) : null));
        });
        HandheldMotion.attachSpringPress(button);
        button.setOnClickListener(v -> {
            if (button.isEnabled() && action != null) action.run();
        });
        return button;
    }

    private void styleCompactAction(Button button) {
        button.setMinHeight(dp(36));
        button.setMinimumHeight(dp(36));
        button.setPadding(dp(12), dp(4), dp(12), dp(4));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
    }

    private Drawable squircle(int fill, int radiusDp, int stroke) {
        float strokePx = stroke == 0 ? 0f : Math.max(1f, activity.getResources().getDisplayMetrics().density);
        return new SquircleDrawable(fill, stroke, dp(radiusDp), strokePx);
    }

    private GradientDrawable shape(int fill, int radiusDp, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radiusDp));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private ThemeStyles.Palette currentPalette() {
        return MiuixUiPrimitives.paletteFor(dialogs.palette());
    }

    private static ThemeStyles.Palette colors(ThemeStyles.Palette palette) {
        return MiuixUiPrimitives.paletteFor(palette);
    }

    private static int toneColor(ThemeStyles.Palette palette, Tone tone) {
        return switch (tone) {
            case INK -> palette.ink();
            case MUTED -> palette.muted();
            case ACCENT -> palette.accent();
        };
    }

    private boolean canDeliverToUi() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    private URL catalogUrl() {
        try {
            return new URL(BuildConfig.BRAND_CATALOG_URL);
        } catch (MalformedURLException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String message(Throwable failure) {
        String value = failure == null ? null : failure.getMessage();
        return value == null || value.isBlank() ? "未知错误" : value;
    }

    private record Candidate(BrandCatalog.Entry entry, BrandPackStore.Prepared prepared,
                             byte[] iconBytes, boolean iconRepairOnly, String source) {}

    /** Pure-Java vector search magnifier icon for the brand search bar. */
    private static final class SearchLensView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SearchLensView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setTint(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float size = Math.min(w, h);
            paint.setStrokeWidth(Math.max(1.8f, size * 0.105f));
            float cx = w * 0.43f;
            float cy = h * 0.43f;
            float r = size * 0.27f;
            canvas.drawCircle(cx, cy, r, paint);
            float startOffset = r * 0.72f;
            float endOffset = size * 0.42f;
            canvas.drawLine(cx + startOffset, cy + startOffset, cx + endOffset, cy + endOffset, paint);
        }
    }

    /** Lightweight wrapping flow container for brand feature tags without external dependencies. */
    private static final class FlowLayout extends ViewGroup {
        private final int hGap;
        private final int vGap;

        FlowLayout(Activity context, int hGap, int vGap) {
            super(context);
            this.hGap = hGap;
            this.vGap = vGap;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? Integer.MAX_VALUE : MeasureSpec.getSize(widthMeasureSpec);
            int avail = Math.max(0, maxWidth - getPaddingLeft() - getPaddingRight());
            int x = 0;
            int y = getPaddingTop();
            int rowHeight = 0;
            int usedWidth = 0;

            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                measureChild(child,
                        MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > 0 && x + cw > avail) {
                    usedWidth = Math.max(usedWidth, x - hGap);
                    x = 0;
                    y += rowHeight + vGap;
                    rowHeight = 0;
                }
                x += cw + hGap;
                rowHeight = Math.max(rowHeight, ch);
            }
            if (x > 0) usedWidth = Math.max(usedWidth, x - hGap);
            int totalWidth = usedWidth + getPaddingLeft() + getPaddingRight();
            int totalHeight = y + rowHeight + getPaddingBottom();
            setMeasuredDimension(
                    resolveSize(totalWidth, widthMeasureSpec),
                    resolveSize(totalHeight, heightMeasureSpec));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int avail = Math.max(0, (r - l) - getPaddingLeft() - getPaddingRight());
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int x = 0;
            int y = getPaddingTop();
            int rowHeight = 0;

            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > 0 && x + cw > avail) {
                    x = 0;
                    y += rowHeight + vGap;
                    rowHeight = 0;
                }
                int left = rtl ? (r - l - getPaddingRight() - x - cw) : (getPaddingLeft() + x);
                child.layout(left, y, left + cw, y + ch);
                x += cw + hGap;
                rowHeight = Math.max(rowHeight, ch);
            }
        }
    }
}