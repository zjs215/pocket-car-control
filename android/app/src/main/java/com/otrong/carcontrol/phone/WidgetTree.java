package com.otrong.carcontrol.phone;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;

final class WidgetTree {
    static final String LOCKED = "locked";
    static final String UNLOCKED = "unlocked";
    record Button(View view, String slot, String fingerprint, Rect bounds, String label, String role,
                  WidgetIcons.Match match, LynkWidgetIcons.Kind lynkIcon, View iconView,
                  LynkWidgetIcons.LockAppearance lynkLockAppearance,
                  LynkWidgetIcons.ToggleAppearance lynkToggleAppearance) {
        Button(View view, String slot, String fingerprint, Rect bounds, String label, String role,
               WidgetIcons.Match match, LynkWidgetIcons.Kind lynkIcon) {
            this(view, slot, fingerprint, bounds, label, role, match, lynkIcon, null);
        }

        Button(View view, String slot, String fingerprint, Rect bounds, String label, String role,
               WidgetIcons.Match match, LynkWidgetIcons.Kind lynkIcon, View iconView) {
            this(view, slot, fingerprint, bounds, label, role, match, lynkIcon, iconView,
                    LynkWidgetIcons.LockAppearance.UNKNOWN, LynkWidgetIcons.ToggleAppearance.UNKNOWN);
        }

        Button(View view, String slot, String fingerprint, Rect bounds, String label, String role,
               WidgetIcons.Match match, LynkWidgetIcons.Kind lynkIcon, View iconView,
               LynkWidgetIcons.LockAppearance lynkLockAppearance) {
            this(view, slot, fingerprint, bounds, label, role, match, lynkIcon, iconView,
                    lynkLockAppearance, LynkWidgetIcons.ToggleAppearance.UNKNOWN);
        }
    }
    record OfficialConfirmation(View accept, View cancel, String title) {}

    enum SlotStatusBadge {
        NONE,
        LOADING,
        SUCCESS,
        FAILURE;

        boolean isTerminal() {
            return this == SUCCESS || this == FAILURE;
        }
    }

    enum LynkScanResult {
        CONTAINER_MISSING, CONTAINER_HIDDEN, MULTIPLE_CONTAINERS, CONFIRMING, LOADING,
        ICON_MISSING, ICON_HIDDEN, MULTIPLE_ICONS, ZERO_SIZE, NO_DRAWABLE, NO_CURRENT_DRAWABLE,
        NO_CLICK_TARGET, MULTIPLE_CLICK_TARGETS, PROVIDER_UNAVAILABLE, RENDER_FAILED, SCANNED
    }

    record LynkNodes(int containers, int visibleContainers, int icons, int visibleIcons,
                     int width, int height, int listeners, int clicks) {
        LynkScanResult result(boolean confirming, boolean loading, LynkWidgetIcons.IconStatus icon,
                              boolean providerAvailable) {
            if (containers == 0) return LynkScanResult.CONTAINER_MISSING;
            if (visibleContainers == 0) return LynkScanResult.CONTAINER_HIDDEN;
            if (visibleContainers > 1) return LynkScanResult.MULTIPLE_CONTAINERS;
            if (confirming) return LynkScanResult.CONFIRMING;
            if (loading) return LynkScanResult.LOADING;
            if (icons == 0) return LynkScanResult.ICON_MISSING;
            if (visibleIcons == 0) return LynkScanResult.ICON_HIDDEN;
            if (visibleIcons > 1) return LynkScanResult.MULTIPLE_ICONS;
            if (width <= 0 || height <= 0) return LynkScanResult.ZERO_SIZE;
            if (icon == LynkWidgetIcons.IconStatus.NO_DRAWABLE) return LynkScanResult.NO_DRAWABLE;
            if (icon == LynkWidgetIcons.IconStatus.NO_CURRENT) return LynkScanResult.NO_CURRENT_DRAWABLE;
            if (clicks == 0) return LynkScanResult.NO_CLICK_TARGET;
            if (clicks > 1) return LynkScanResult.MULTIPLE_CLICK_TARGETS;
            return providerAvailable ? LynkScanResult.SCANNED : LynkScanResult.PROVIDER_UNAVAILABLE;
        }
    }

    record LynkSlotScan(String slot, LynkNodes nodes, String clickNode,
                        String descriptionSource, String clickDescription, String iconDescription,
                        LynkWidgetIcons.Evidence evidence, String renderFingerprint, LynkScanResult result,
                        Button button) {
        boolean visible() { return nodes.visibleContainers() > 0; }
    }

    private static final Map<Bitmap, BitmapTextReader.Inspection> BITMAP_TEXT_CACHE = new WeakHashMap<>();

    final BrandConfig config;
    private final LynkWidgetIcons lynkIcons;
    private long lastTimeInkDigest;
    private String lastTimeInkStamp = "";
    WidgetTree(BrandConfig config) {
        this.config = config;
        lynkIcons = config == BrandConfig.LYNKCO ? new LynkWidgetIcons() : null;
    }

    private View motionView(View alarm) {
        View motion = named(alarm, config.motion);
        return motion == null ? unique(alarm, view -> view instanceof TextView) : motion;
    }

    String plugObservation(View root) {
        return alarmObservation(named(root, config.alarm));
    }

    /** A warning may live in a separate banner, outside the parsed driving status. Never read action labels. */
    String visibleDoorWarning(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) return "";
        String name = resource(view);
        if (!name.isEmpty() && config.slots.contains(name)) return "";
        if (!view.hasOnClickListeners() || name.equals(config.motion)) {
            String label = text(view);
            if (SmartVehicleAlerts.detectDoorOrTrunkAjar(label)) return label;
            String description = rawDescription(view);
            if (SmartVehicleAlerts.detectDoorOrTrunkAjar(description)) return description;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                String warning = visibleDoorWarning(group.getChildAt(i));
                if (!warning.isEmpty()) return warning;
            }
        }
        return "";
    }

    String alarmObservation(View alarm) {
        String visible = text(motionView(alarm));
        if (VehiclePlugState.explicitlyUnplugged(visible)) return visible;
        // Only inspect inactive pages belonging to the actual status carousel, never hidden controls.
        if (unique(alarm, view -> view instanceof android.widget.ViewFlipper)
                instanceof android.widget.ViewFlipper pages) {
            for (int i = 0; i < pages.getChildCount(); i++) {
                View page = pages.getChildAt(i);
                View label = page instanceof TextView ? page : null;
                if (page instanceof ViewGroup group) {
                    for (int j = 0; j < group.getChildCount(); j++) {
                        View child = motionView(group.getChildAt(j));
                        if (VehiclePlugState.indicatesPlug(text(child))) return text(child);
                    }
                }
                if (VehiclePlugState.indicatesPlug(text(label))) return text(label);
            }
        }
        return visible;
    }

    static boolean isVerifiedControlActionButton(Button button, boolean requireIconDrawableView) {
        if (button == null || !button.role().isEmpty()) return false;
        if (button.match() != null) {
            return !requireIconDrawableView || button.iconView() instanceof ImageView;
        }
        return !requireIconDrawableView && button.lynkIcon() != null;
    }

    static boolean hasAnyVerifiedControlActionButton(List<Button> scannedButtons, boolean requireIconDrawableView) {
        if (scannedButtons == null || scannedButtons.isEmpty()) return false;
        for (int i = 0; i < scannedButtons.size(); i++) {
            if (isVerifiedControlActionButton(scannedButtons.get(i), requireIconDrawableView)) {
                return true;
            }
        }
        return false;
    }

    boolean hasVerifiedControlButtons(ViewGroup root, String providerVersion, WidgetIcons icons, Runnable prepareLayout) {
        if (root == null || providerVersion == null || (icons == null && lynkIcons == null)) {
            return false;
        }
        if (config.readOnly() || confirmationVisible(root) || showsGuest(root) || showsModelUnavailable(root)) {
            return false;
        }
        boolean requireIconView = config.pack != null && config.pack.hostObservedTime();
        if (requireIconView && loading(root)) {
            return false;
        }
        if (prepareLayout != null) {
            prepareLayout.run();
        }
        return hasAnyVerifiedControlActionButton(buttons(root, providerVersion, true, icons), requireIconView);
    }

    VehicleStatus read(View root, long now, ZoneId zone) {
        return read(root, now, zone, null, null, null);
    }

    VehicleStatus read(View root, long now, ZoneId zone,
                       String providerVersion, WidgetIcons icons, Runnable prepareLayout) {
        if (loading(root) || showsGuest(root)) return VehicleStatus.EMPTY;
        if (config.external()) {
            return readExternalIgnoringHeaderLoading(root, now, zone, providerVersion, icons, prepareLayout);
        }
        View mileage = named(root, config.mileage);
        View motion = motionView(named(root, config.alarm));
        WidgetReadings.Distance totalDist = distance(mileage, config.mileageValue, config.mileageUnit);
        WidgetReadings.Energy electricEnergy = energy(root, config.electric, config.electricBar);
        WidgetReadings.Energy fuelEnergy = energy(root, config.oil, config.oilBar);
        String motionText = text(motion);
        String timeText = text(named(root, config.time));
        VehicleStatus primary = WidgetReadings.parse(
                config, totalDist, electricEnergy, fuelEnergy, motionText, timeText, now, zone, false);
        if (!VehicleStatus.EMPTY.equals(primary)) return primary;
        if (root instanceof ViewGroup group
                && !transientStatusBannerVisible(root)
                && hasVerifiedControlButtons(group, providerVersion, icons, prepareLayout)) {
            return WidgetReadings.parse(
                    config, totalDist, electricEnergy, fuelEnergy, motionText, timeText, now, zone, true);
        }
        return VehicleStatus.EMPTY;
    }

    VehicleStatus readExternalIgnoringHeaderLoading(View root, long now, ZoneId zone) {
        return readExternalIgnoringHeaderLoading(root, now, zone, null, null, null);
    }

    VehicleStatus readExternalIgnoringHeaderLoading(View root, long now, ZoneId zone,
                                                    String providerVersion, WidgetIcons icons, Runnable prepareLayout) {
        if (!config.external() || root == null || showsGuest(root)) return VehicleStatus.EMPTY;
        boolean clock24 = android.text.format.DateFormat.is24HourFormat(root.getContext());
        VehicleStatus primary = config.pack.read(
                name -> packFieldText(root, name, now, zone),
                name -> named(root, name) != null,
                names -> firstProgressPercent(root, names),
                now,
                zone,
                clock24,
                false);
        if (!VehicleStatus.EMPTY.equals(primary)) return primary;
        if (root instanceof ViewGroup group
                && !externalTransientTimeTipVisible(root)
                && hasVerifiedControlButtons(group, providerVersion, icons, prepareLayout)) {
            return config.pack.read(
                    name -> packFieldText(root, name, now, zone),
                    name -> named(root, name) != null,
                    names -> firstProgressPercent(root, names),
                    now,
                    zone,
                    clock24,
                    true);
        }
        return VehicleStatus.EMPTY;
    }

    String diagnoseInvalidReading(View root, long now, ZoneId zone, long previousTime) {
        return diagnoseInvalidReading(root, now, zone, previousTime, null, null);
    }

    String diagnoseInvalidReading(View root, long now, ZoneId zone, long previousTime,
                                  String providerVersion, WidgetIcons icons) {
        if (loading(root)) return "widget_loading";
        boolean verifiedButtons = root instanceof ViewGroup group
                && hasVerifiedControlButtons(group, providerVersion, icons, null);
        if (config.external()) {
            String reason = config.pack.diagnoseEmpty(
                    name -> packFieldText(root, name, now, zone),
                    name -> named(root, name) != null,
                    names -> firstProgressPercent(root, names),
                    now,
                    zone,
                    android.text.format.DateFormat.is24HourFormat(root.getContext()),
                    verifiedButtons);
            if (!reason.isEmpty()) {
                if ("time_unparsed".equals(reason)) {
                    String rawTime = config.pack.firstTimeText(name -> packFieldText(root, name, now, zone));
                    return formatInvalidReadingReason(reason, rawTime);
                }
                return reason;
            }
            VehicleStatus update = BrandPack.reconcileRelativeTimestampJitter(
                    read(root, now, zone, providerVersion, icons, null), previousTime);
            return update.updatedAt() > 0 && update.updatedAt() < previousTime ? "time_rollback" : "reading_pending";
        }
        if (showsGuest(root)) return "guest_or_unavailable";
        VehicleStatus update = read(root, now, zone, providerVersion, icons, null);
        if (update.updatedAt() > 0) {
            return update.updatedAt() < previousTime ? "time_rollback" : "reading_pending";
        }
        String label = text(named(root, config.time));
        if (label.isEmpty()) return "time_empty";
        if (WidgetReadings.parseTimestamp(label, now, zone) == 0) {
            return formatInvalidReadingReason("time_unparsed", label);
        }
        return "energy_empty";
    }

    static String formatInvalidReadingReason(String reason, String rawTimeText) {
        if (reason == null) return "";
        if (!"time_unparsed".equals(reason) || rawTimeText == null) {
            return reason;
        }
        String masked = SnapshotRedactor.redactText(rawTimeText.trim());
        if (masked.isEmpty()) {
            return reason;
        }
        String compact = masked.replace('\r', ' ').replace('\n', ' ').trim();
        if (compact.length() > 48) {
            compact = compact.substring(0, 48) + "...";
        }
        return "time_unparsed:" + compact;
    }

    boolean loading(View root) {
        return config.loading.stream().anyMatch(name -> activeLoadingView(named(root, name)));
    }

    private boolean activeLoadingView(View view) {
        if (view == null) return false;
        if (view instanceof ProgressBar bar) return bar.isIndeterminate();
        if (view instanceof TextView) {
            String entry = resource(view);
            if (config.contentDescriptionFallback
                    || java.util.Objects.equals(config.time, entry)
                    || java.util.Objects.equals(config.motion, entry)
                    || (config.pack != null && config.pack.times().contains(entry))) {
                return isTimeLoadingText(text(view));
            }
        }
        return true;
    }

    boolean refreshLoading(View root) {
        if (config.ownerButtons != null) return loading(root);
        if (config == BrandConfig.LYNKCO) {
            return named(root, "fr_sx") != null && named(root, "ll_loading_auth") == null;
        }
        return (config == BrandConfig.GALAXY
                || config == BrandConfig.GEELY
                || config == BrandConfig.ZEEKR
                || config.controls != null) && loading(root);
    }

    static boolean isTimeLoadingText(String raw) {
        return raw != null && BrandPack.normalizeTraditionalTimeText(raw).trim().matches(
                "(?i).*(正在刷新|刷新中|加载中|载入中|更新中|获取中|正在执行|执行中|指令发送中|指令下发中|请求中|处理中|正在解锁|正在上锁|正在闭锁|正在锁车|正在开锁|正在开启|正在关闭|正在寻车|请稍候|refreshing|loading).*");
    }

    static boolean isTransientTimeTipText(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        return !trimmed.isEmpty() && !isTimeLoadingText(trimmed)
                && trimmed.matches(
                        ".*(指令执行(完成|失败|超时)|指令已(发送|下发)|再次点击|再[点按]一次|确认.*安全|不支持远程|无法(设防|撤防|解防|寻车|解锁|上锁|操作)|网络异常.*(重试|检查网络)|服务已过期|(开启|关闭|打开|解锁|上锁|闭锁|设防|撤防|解防|寻车|操作)(成功|失败|超时|完成)).*");
    }

    static boolean shouldTreatAsExternalTransientTip(boolean ownerContainerActive,
                                                     List<String> visibleTimeTexts,
                                                     List<String> visibleChargeTexts) {
        if (!ownerContainerActive) return false;
        boolean hasAnyTimeText = false;
        if (visibleTimeTexts != null) {
            for (String timeText : visibleTimeTexts) {
                if (timeText == null || timeText.trim().isEmpty()) continue;
                hasAnyTimeText = true;
                if (isTransientTimeTipText(timeText) || isTimeLoadingText(timeText)) {
                    return true;
                }
            }
        }
        boolean hasAnyChargeText = false;
        if (visibleChargeTexts != null) {
            for (String chargeText : visibleChargeTexts) {
                if (chargeText == null || chargeText.trim().isEmpty()) continue;
                hasAnyChargeText = true;
                if (isTransientTimeTipText(chargeText) || isTimeLoadingText(chargeText)) {
                    return true;
                }
            }
        }
        // Widgets like Xiaomi Car hide tv_widget_desc (time) and reveal sibling tv_widget_warning_desc (charge)
        // during in-card safety double-tap confirmation or transient command feedback.
        return !hasAnyTimeText && hasAnyChargeText;
    }

    boolean externalOwnerContainerActive(View root) {
        if (root == null || !config.external() || config.pack == null) return false;
        String loginName = config.pack.login();
        if (!loginName.isEmpty() && named(root, loginName) != null) return false;
        for (String noCarName : config.pack.noCars()) {
            if (!noCarName.isEmpty() && named(root, noCarName) != null) return false;
        }
        if (config.controls != null && !config.controls.vehicleContainer().isEmpty()) {
            return named(root, config.controls.vehicleContainer()) != null;
        }
        return true;
    }

    boolean transientStatusBannerVisible(View root) {
        return config == BrandConfig.ZEEKR && named(root, "tv_action_status_update") != null;
    }

    boolean externalTransientTimeTipVisible(View root) {
        if (config.pack != null && config.pack.dsl().ignoreTransientCheck()) return false;
        if (!externalOwnerContainerActive(root)) return false;
        List<String> timeTexts = new ArrayList<>(config.pack.times().size());
        for (String timeName : config.pack.times()) {
            View view = named(root, timeName);
            if (view instanceof TextView) {
                timeTexts.add(text(view));
            }
        }
        List<String> chargeTexts = new ArrayList<>(config.pack.charges().size());
        for (String chargeName : config.pack.charges()) {
            String content = packFieldText(root, chargeName, 0L, ZoneId.systemDefault());
            if (!content.isEmpty()) {
                chargeTexts.add(content);
            }
        }
        return shouldTreatAsExternalTransientTip(true, timeTexts, chargeTexts);
    }

    View stalledRefreshTarget(ViewGroup root) {
        if ((config != BrandConfig.GALAXY && config != BrandConfig.GEELY)
                || confirmationVisible(root)
                || !refreshLoading(root)) {
            return null;
        }
        return unique(root, view -> config.refresh.equals(resource(view)) && clickable(view, root, false));
    }

    record LynkRefreshNode(String id, boolean visibleAndEnabled, boolean clickable) {}

    static boolean isLynkRefreshBoundaryId(String id) {
        return "rl_car".equals(id) || "rl_widget_cal_state".equals(id) || "root".equals(id);
    }

    static boolean isAllowedLynkRefreshDelegateId(String id) {
        return id == null || id.isEmpty() || "ly_widget_time".equals(id);
    }

    static int selectLynkRefreshTargetIndex(List<LynkRefreshNode> chainFromIconToRoot) {
        if (chainFromIconToRoot == null || chainFromIconToRoot.isEmpty()) return -1;
        LynkRefreshNode icon = chainFromIconToRoot.get(0);
        if (!icon.visibleAndEnabled()) return -1;
        for (int i = 0; i < chainFromIconToRoot.size(); i++) {
            LynkRefreshNode node = chainFromIconToRoot.get(i);
            if (!node.visibleAndEnabled()) return -1;
            if (i > 0) {
                if (isLynkRefreshBoundaryId(node.id()) || !isAllowedLynkRefreshDelegateId(node.id())) {
                    return -1;
                }
            }
            if (node.clickable()) return i;
        }
        return -1;
    }

    View lynkRefreshTarget(ViewGroup root) {
        if (root == null || loading(root) || confirmationVisible(root)) return null;
        // Older Lynk & Co builds attach the PendingIntent directly to ic_widget_sx;
        // 4.3.3+ delegates the refresh PendingIntent to its parent ly_widget_time container.
        View direct = unique(root, view -> config.refresh.equals(resource(view)) && clickable(view, root, false));
        if (direct != null) return direct;
        View icon = unique(root, view -> config.refresh.equals(resource(view))
                && view.isEnabled() && view.getVisibility() == View.VISIBLE);
        if (icon == null) return null;
        List<View> views = new ArrayList<>(4);
        List<LynkRefreshNode> nodes = new ArrayList<>(4);
        for (View current = icon; current != null && current != root; ) {
            boolean visEnabled = current.isEnabled() && current.getVisibility() == View.VISIBLE;
            views.add(current);
            nodes.add(new LynkRefreshNode(resource(current), visEnabled, clickable(current, root, false)));
            if (!visEnabled || (current != icon && isLynkRefreshBoundaryId(resource(current)))) break;
            current = current.getParent() instanceof View parent ? parent : null;
        }
        int chosen = selectLynkRefreshTargetIndex(nodes);
        return chosen >= 0 ? views.get(chosen) : null;
    }

    private record ResolvedSlot(BrandConfig.Slot model, View slotRoot, View itemHost,
                                AdapterView<?> adapterView) {}

    private ResolvedSlot resolveSlot(View root, BrandConfig.Slot model) {
        if (root == null || model == null) return null;
        if (!model.isCollectionItem()) {
            View slot = named(root, model.container());
            BrandPackDsl.SlotFallback slotFallback = config.pack != null
                    ? config.pack.dsl().slotFallback()
                    : BrandPackDsl.SlotFallback.NONE;
            if (slot == null && (slotFallback.allowsContainerFallback()
                    || "CHANGAN".equals(config.id)
                    || "FORTHING".equals(config.id))) {
                if (!model.icon().isEmpty()) {
                    slot = named(root, model.icon());
                }
                if (slot == null && model.progress() != null && !model.progress().isEmpty()) {
                    View progress = named(root, model.progress());
                    if (progress != null) {
                        slot = (progress.getParent() instanceof ViewGroup parent
                                && parent.getId() == View.NO_ID
                                && parent.getVisibility() == View.VISIBLE)
                                ? parent : progress;
                    }
                }
            }
            return slot == null ? null : new ResolvedSlot(model, slot, slot, null);
        }
        View col = named(root, model.collection());
        if (!(col instanceof ViewGroup group)) return null;
        AdapterView<?> av = group instanceof AdapterView<?> a ? a : null;
        int childIdx = av != null ? model.itemIndex() - av.getFirstVisiblePosition() : model.itemIndex();
        if (childIdx < 0 || childIdx >= group.getChildCount()) return null;
        View itemHost = group.getChildAt(childIdx);
        if (itemHost == null || itemHost.getVisibility() != View.VISIBLE) return null;
        View slot = model.container().equals(resource(itemHost)) || model.container().equals(model.collection())
                ? itemHost : named(itemHost, model.container());
        return slot == null ? null : new ResolvedSlot(model, slot, itemHost, av);
    }

    private View resolveSlotIcon(View slot, BrandConfig.Slot model) {
        if (slot == null || model == null || model.icon().isEmpty()) return null;
        View direct = named(slot, model.icon());
        if (direct instanceof ImageView) return direct;
        if (direct == slot && slot instanceof ViewGroup) {
            return unique(slot, view -> view instanceof ImageView);
        }
        if (direct == null
                && config.pack != null
                && config.pack.dsl().slotFallback().allowsSiblingIconLookup()
                && slot.getParent() instanceof ViewGroup parent) {
            View sibling = named(parent, model.icon());
            if (sibling instanceof ImageView) return sibling;
        }
        return direct;
    }

    private View resolveSlotClickTarget(ResolvedSlot resolved, View icon, View root, boolean requireBounds) {
        if (resolved == null) return null;
        View slot = resolved.slotRoot();
        View click = clickable(slot, root, requireBounds)
                ? slot : unique(slot, view -> clickable(view, root, requireBounds));
        if (click == null && icon != null && clickable(icon, root, requireBounds)) {
            click = icon;
        }
        if (click == null && resolved.adapterView() != null
                && adapterItemClickable(resolved.itemHost(), resolved.adapterView(), root, requireBounds)) {
            click = resolved.itemHost();
        }
        return click;
    }

    private boolean adapterItemClickable(View itemHost, AdapterView<?> adapterView,
                                         View root, boolean requireBounds) {
        if (itemHost == null || adapterView == null || adapterView.getOnItemClickListener() == null) {
            return false;
        }
        for (View current = itemHost; current != null; ) {
            if (!current.isEnabled() || current.getVisibility() != View.VISIBLE
                    || requireBounds && (current.getWidth() <= 0 || current.getHeight() <= 0)) {
                return false;
            }
            if (current == root) return true;
            current = current.getParent() instanceof View parent ? parent : null;
        }
        return false;
    }

    static boolean performViewOrAdapterItemClick(View targetView) {
        if (targetView == null) return false;
        if (targetView.isClickable() && targetView.hasOnClickListeners()) {
            return targetView.performClick();
        }
        for (View cur = targetView; cur != null; ) {
            if (cur.getParent() instanceof AdapterView<?> adapterView) {
                if (!adapterView.isEnabled() || adapterView.getOnItemClickListener() == null) {
                    return false;
                }
                int position = adapterView.getPositionForView(cur);
                if (position == AdapterView.INVALID_POSITION) {
                    int childIndex = adapterView.indexOfChild(cur);
                    if (childIndex < 0) return false;
                    position = adapterView.getFirstVisiblePosition() + childIndex;
                }
                long itemId = adapterView.getItemIdAtPosition(position);
                return adapterView.performItemClick(cur, position, itemId);
            }
            cur = cur.getParent() instanceof View parent ? parent : null;
        }
        return targetView.performClick();
    }

    static String formatCollectionItemState(
            String slotKey,
            int hostWidth,
            int hostHeight,
            boolean loading,
            boolean activeSlotView,
            int drawableIdentity,
            int bitmapIdentity,
            int bitmapGenerationId,
            String labelText) {
        String safeKey = slotKey == null ? "" : slotKey;
        if (hostWidth < 0 || hostHeight < 0) {
            return safeKey + "=null;";
        }
        String safeLabel = labelText == null ? "" : labelText.replace(';', ',');
        return safeKey + '=' + hostWidth + 'x' + hostHeight
                + (loading ? ":L1" : ":L0")
                + (activeSlotView ? ":A1" : ":A0")
                + '@' + drawableIdentity + ':' + bitmapIdentity + ':' + bitmapGenerationId
                + '#' + safeLabel + ';';
    }

    String collectionStateSignature(View root) {
        if (root == null || !config.hasCollectionSlots()) return "";
        StringBuilder sb = new StringBuilder();
        for (BrandConfig.Slot model : config.slotModels) {
            if (!model.isCollectionItem()) continue;
            ResolvedSlot resolved = resolveSlot(root, model);
            if (resolved == null) {
                sb.append(formatCollectionItemState(
                        model.slotKey(), -1, -1, false, false, 0, 0, 0, ""));
                continue;
            }
            View slot = resolved.slotRoot();
            boolean loading = slotLoading(slot, model);
            View activeIcon = model.activeIcon().isEmpty() ? null : named(slot, model.activeIcon());
            View inactiveIcon = resolveSlotIcon(slot, model);
            boolean activeSlotView = activeIcon != null && inactiveIcon == null;
            View iconView = activeIcon != null ? activeIcon : inactiveIcon;
            Drawable drawable = iconView instanceof ImageView iv ? iv.getDrawable() : null;
            int drawableId = drawable != null ? System.identityHashCode(drawable) : 0;
            int bitmapId = 0;
            int bitmapGen = 0;
            if (drawable instanceof BitmapDrawable bd && bd.getBitmap() != null && !bd.getBitmap().isRecycled()) {
                bitmapId = System.identityHashCode(bd.getBitmap());
                bitmapGen = bd.getBitmap().getGenerationId();
            }
            String slotLabelText = model.labelView().isEmpty() ? "" : text(named(slot, model.labelView()));
            sb.append(formatCollectionItemState(
                    model.slotKey(),
                    resolved.itemHost().getWidth(),
                    resolved.itemHost().getHeight(),
                    loading,
                    activeSlotView,
                    drawableId,
                    bitmapId,
                    bitmapGen,
                    slotLabelText));
        }
        return sb.toString();
    }

    /** Locates an already-bound lock slot click view even when only the card header spinner is refreshing. */
    View slotClickTarget(ViewGroup root, String slotName) {
        if (root == null || slotName == null || slotName.isEmpty() || confirmationVisible(root)) return null;
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        if (resolved == null || slotLoading(resolved.slotRoot(), model)) return null;
        View icon = model == null ? null : named(resolved.slotRoot(), model.icon());
        return resolveSlotClickTarget(resolved, icon, root, false);
    }

    boolean supportsSlotStatusBadges() {
        return config != null && "TRUMPCHI".equals(config.id);
    }

    static String deriveTrumpchiSlotStatusIconId(BrandConfig config, BrandConfig.Slot model) {
        if (config == null || !"TRUMPCHI".equals(config.id) || model == null) return "";
        String icon = model.icon();
        if (icon != null && icon.startsWith("icon_") && icon.length() > 5) {
            return "status_icon_" + icon.substring(5);
        }
        String container = model.container();
        if (container != null && container.startsWith("iv_") && container.length() > 3) {
            return "status_icon_" + container.substring(3);
        }
        return "";
    }

    static SlotStatusBadge classifyTrumpchiStatusBadgePixels(int[] argb48) {
        if (argb48 == null || argb48.length != 48 * 48) {
            return SlotStatusBadge.NONE;
        }
        int green = 0;
        int centerGreen = 0;
        int red = 0;
        int centerRed = 0;
        for (int y = 0; y < 48; y++) {
            boolean centerY = y >= 16 && y <= 31;
            int rowOffset = y * 48;
            for (int x = 0; x < 48; x++) {
                int px = argb48[rowOffset + x];
                int a = (px >>> 24) & 0xFF;
                if (a < 48) continue;
                int r = (px >>> 16) & 0xFF;
                int g = (px >>> 8) & 0xFF;
                int b = px & 0xFF;
                boolean center = centerY && x >= 16 && x <= 31;
                if (g >= 110 && (g - r) >= 20 && (g - b) >= 50) {
                    green++;
                    if (center) centerGreen++;
                }
                if (r >= 150 && (r - g) >= 50 && (r - b) >= 50) {
                    red++;
                    if (center) centerRed++;
                }
            }
        }
        int outerRed = red - centerRed;
        int outerGreen = green - centerGreen;
        if (outerRed >= 120 && centerRed >= 35 && red > green * 2) {
            return SlotStatusBadge.FAILURE;
        }
        if (outerGreen >= 120 && green > red * 2) {
            if (centerGreen >= 28) {
                return SlotStatusBadge.SUCCESS;
            }
            if (centerGreen <= 8) {
                return SlotStatusBadge.LOADING;
            }
        }
        return SlotStatusBadge.NONE;
    }

    SlotStatusBadge slotStatusBadge(View root, String slotName) {
        if (!supportsSlotStatusBadges() || root == null || slotName == null || slotName.isEmpty()) {
            return SlotStatusBadge.NONE;
        }
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        return resolved == null
                ? SlotStatusBadge.NONE
                : slotStatusBadge(root, resolved.slotRoot(), model);
    }

    private SlotStatusBadge slotStatusBadge(View root, View slot, BrandConfig.Slot model) {
        String statusId = deriveTrumpchiSlotStatusIconId(config, model);
        if (statusId.isEmpty() || slot == null) return SlotStatusBadge.NONE;
        View node = named(slot, statusId);
        if (!(node instanceof ImageView iv) || !isVisibleToRoot(iv, root)) {
            return SlotStatusBadge.NONE;
        }
        Drawable drawable = iv.getDrawable();
        if (drawable == null) return SlotStatusBadge.NONE;
        try {
            int[] pixels = renderDrawableOrViewPixels48(iv, drawable);
            return classifyTrumpchiStatusBadgePixels(pixels);
        } catch (RuntimeException unsupportedDrawable) {
            return SlotStatusBadge.NONE;
        }
    }

    private static int[] renderDrawableOrViewPixels48(ImageView view, Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            if (view != null && view.getWidth() > 0 && view.getHeight() > 0) {
                canvas.scale(48f / view.getWidth(), 48f / view.getHeight());
                view.draw(canvas);
            } else {
                Rect saved = drawable.copyBounds();
                try {
                    drawable.setBounds(0, 0, 48, 48);
                    drawable.draw(canvas);
                } finally {
                    drawable.setBounds(saved);
                }
            }
            int[] pixels = new int[48 * 48];
            bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48);
            return pixels;
        } finally {
            bitmap.recycle();
        }
    }

    boolean slotLoading(View root, String slotName) {
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        return resolved != null && slotLoading(resolved.slotRoot(), model);
    }

    WidgetIcons.Match identifyLoadingSlotMatch(View root, String slotName, String providerVersion, WidgetIcons icons) {
        if (root == null || slotName == null || slotName.isEmpty()
                || providerVersion == null || icons == null
                || confirmationVisible(root) || showsGuest(root)) {
            return null;
        }
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        if (resolved == null || !slotLoading(resolved.slotRoot(), model)) {
            return null;
        }
        View slot = resolved.slotRoot();
        View activeIcon = model.activeIcon().isEmpty() ? null : named(slot, model.activeIcon());
        View inactiveIcon = resolveSlotIcon(slot, model);
        if (activeIcon == null && inactiveIcon == null && !model.icon().isEmpty()) {
            inactiveIcon = only(all(slot, view -> model.icon().equals(resource(view)) && view instanceof ImageView));
        }
        if (activeIcon != null && inactiveIcon != null) return null;
        boolean activeSlotView = activeIcon != null;
        View icon = activeSlotView ? activeIcon : inactiveIcon;
        String slotLabelText = "";
        if (!model.labelView().isEmpty()) {
            View labelNode = named(slot, model.labelView());
            if (labelNode == null) {
                labelNode = only(all(slot, view -> model.labelView().equals(resource(view))));
            }
            slotLabelText = text(labelNode);
            if (isSlotActionLoadingText(slotLabelText)) {
                slotLabelText = "";
            }
        }
        WidgetIcons.Match labelMatch = (config.controls != null && config.controls.isIconButtons() && !slotLabelText.isEmpty())
                ? config.controls.matchTextLabel(slotLabelText) : null;
        ImageView image = (icon instanceof ImageView img && img.getDrawable() != null) ? img : null;
        if (image == null && labelMatch == null) return null;
        try {
            boolean needsIconLookup = labelMatch == null
                    || (labelMatch.direction() == null
                            && labelMatch.lockState().isEmpty()
                            && labelMatch.variantLabel().isEmpty());
            WidgetIcons.Match iconMatch = (needsIconLookup && image != null)
                    ? icons.identify(image, providerVersion, activeSlotView)
                    : null;
            WidgetIcons.Match merged = mergeSlotLabelAndIconMatch(labelMatch, iconMatch);
            String guardLabel = !slotLabelText.isEmpty() ? slotLabelText : uniqueVisibleChildText(slot);
            return isBlockedHighSensitivitySlotMatch(config, guardLabel, merged) ? null : merged;
        } catch (RuntimeException unsupportedDrawable) {
            return null;
        }
    }

    boolean slotVisible(View root, String slotName) {
        return resolveSlot(root, config.slot(slotName)) != null;
    }

    boolean overlayFeedbackVisible(View root) {
        if (config.controls == null || config.controls.confirmOverlay() == null
                || config.motion == null || config.motion.isEmpty()) {
            return false;
        }
        View feedback = named(root, config.motion);
        if (feedback == null) return false;
        String content = text(feedback);
        return !content.isEmpty() && !content.matches("--|—");
    }

    boolean slotVisibleWithoutClickTarget(ViewGroup root, String slotName) {
        if (root == null || slotName == null || slotName.isEmpty()) return false;
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        if (resolved == null || slotLoading(resolved.slotRoot(), model)) return false;
        View icon = resolveSlotIcon(resolved.slotRoot(), model);
        if (resolveSlotClickTarget(resolved, icon, root, true) != null) return false;
        return icon != null;
    }

    static boolean viewNeedsLayoutBounds(int width, int height, boolean layoutRequested) {
        return width <= 0 || height <= 0 || layoutRequested;
    }

    private static boolean viewNeedsLayout(View view) {
        return view != null && viewNeedsLayoutBounds(view.getWidth(), view.getHeight(), view.isLayoutRequested());
    }

    boolean confirmOverlayNeedsLayout(View root) {
        if (root == null) return false;
        var overlay = config.controls != null ? config.controls.confirmOverlay() : null;
        String containerName = overlay != null ? overlay.container() : config.confirm;
        if (containerName == null || containerName.isEmpty()) return false;
        View panel = named(root, containerName);
        if (panel == null) return false;
        if (viewNeedsLayout(panel)) return true;
        String acceptName = overlay != null ? overlay.accept() : config.accept;
        if (acceptName != null && !acceptName.isEmpty() && viewNeedsLayout(named(panel, acceptName))) {
            return true;
        }
        String cancelName = overlay != null ? overlay.cancel() : config.cancel;
        return cancelName != null && !cancelName.isEmpty() && viewNeedsLayout(named(panel, cancelName));
    }

    private boolean vehicleImageNeedsLayout(View root) {
        if (root == null || disablesVehicleImage()) return false;
        List<String> exactIds = knownBrandVehicleImageIds(config.id, config.pack);
        for (String exactId : exactIds) {
            View node = named(root, exactId);
            if (node instanceof ImageView image && image.getDrawable() != null && viewNeedsLayout(image)) {
                return true;
            }
        }
        return false;
    }

    boolean anyVisibleSlotNeedsLayout(View root) {
        if (root == null) return false;
        if (confirmOverlayNeedsLayout(root) || vehicleImageNeedsLayout(root)) return true;
        for (BrandConfig.Slot model : config.slotModels) {
            if (model.isCollectionItem()) {
                View col = named(root, model.collection());
                if (col == null) continue;
                if (col.getWidth() <= 0 || col.getHeight() <= 0 || col.isLayoutRequested()) return true;
                if (col instanceof AdapterView<?> av && av.getAdapter() != null
                        && av.getAdapter().getCount() > 0 && av.getChildCount() == 0) {
                    return true;
                }
            }
            ResolvedSlot resolved = resolveSlot(root, model);
            if (resolved == null) continue;
            View slot = resolved.slotRoot();
            if (slot.getWidth() <= 0 || slot.getHeight() <= 0 || slot.isLayoutRequested()) return true;
            View icon = resolveSlotIcon(slot, model);
            if (icon != null && (icon.getWidth() <= 0 || icon.getHeight() <= 0 || icon.isLayoutRequested())) {
                return true;
            }
        }
        return false;
    }

    private boolean slotLoading(View slot) {
        return slotLoading(slot, slot == null ? null : config.slot(resource(slot)));
    }

    static boolean isAnimatedLoadingDrawable(Drawable drawable) {
        return drawable instanceof android.graphics.drawable.Animatable
                || drawable instanceof android.graphics.drawable.RotateDrawable;
    }

    private boolean slotLoading(View slot, BrandConfig.Slot model) {
        if (slot == null || model == null) return false;
        if (model.progress() != null && !model.progress().isEmpty()) {
            if (named(slot, model.progress()) != null) return true;
            if (!(slot instanceof ViewGroup) && slot.getParent() instanceof ViewGroup parent
                    && parent.getId() == View.NO_ID && named(parent, model.progress()) != null) {
                return true;
            }
        }
        if (model.icon() != null && !model.icon().isEmpty()
                && named(slot, model.icon()) instanceof ImageView iv
                && isAnimatedLoadingDrawable(iv.getDrawable())) {
            return true;
        }
        boolean hasExplicitLabelView = model.labelView() != null && !model.labelView().isEmpty();
        if (config.contentDescriptionFallback || hasExplicitLabelView) {
            View labelNode = !hasExplicitLabelView ? slot : named(slot, model.labelView());
            if (isSlotActionLoadingText(text(labelNode))) {
                return true;
            }
        }
        if (supportsSlotStatusBadges() && slotStatusBadge(null, slot, model) == SlotStatusBadge.LOADING) {
            return true;
        }
        return false;
    }

    static boolean isSlotActionLoadingText(String raw) {
        return raw != null && raw.trim().matches(
                "(?i)^(处理中|执行中|加载中|请求中|指令发送中|指令下发中|正在刷新|正在刷新车况|refreshing|loading)(?:…|\\.{1,3})?$");
    }

    private WidgetReadings.Energy energy(View root, String containerName, String barName) {
        // RemoteViews can replace the included progress bar inside the energy container.
        View container = named(root, containerName);
        if (container == null) container = named(root, barName);
        Map<Integer, WidgetReadings.Distance> distances = new LinkedHashMap<>();
        Map<Integer, Integer> percents = new LinkedHashMap<>();
        boolean[] sawDashPlaceholder = {false};
        collectEnergyReadings(container, distances, percents, sawDashPlaceholder);
        WidgetReadings.Distance distance = distances.size() == 1 ? distances.values().iterator().next()
                : new WidgetReadings.Distance("", "");
        View visibleBar = unique(container, view -> view instanceof ProgressBar && config.energyBars.contains(resource(view)));
        Integer barPercent = progressPercent(visibleBar, root);
        if (percents.isEmpty() && sawDashPlaceholder[0] && BrandPack.isPlaceholderProgressBarValue(barPercent)) {
            barPercent = null;
        }
        Integer textPercent = percents.size() == 1 ? percents.values().iterator().next() : null;
        Integer percent = config == BrandConfig.GEELY && textPercent != null ? textPercent
                : barPercent != null ? barPercent : textPercent;
        return new WidgetReadings.Energy(distance, percent);
    }

    private Integer firstProgressPercent(View root, List<String> names) {
        for (String name : names) {
            Integer percent = progressPercent(named(root, name), root);
            if (percent != null) return percent;
        }
        return null;
    }

    private Integer progressPercent(View view, View root) {
        if (!(view instanceof ProgressBar bar)) return null;
        return parseProgressPercent(
                isVisibleToRoot(bar, root),
                bar.isIndeterminate(),
                bar.getMin(),
                bar.getMax(),
                bar.getProgress());
    }

    static boolean isVisibleToRoot(View view, View root) {
        if (view == null) return false;
        for (View node = view; node != null; ) {
            if (node.getVisibility() != View.VISIBLE) return false;
            if (root != null && node == root) return true;
            node = node.getParent() instanceof View parent ? parent : null;
        }
        return root == null;
    }

    static Integer parseProgressPercent(
            boolean effectivelyVisible,
            boolean indeterminate,
            int minimum,
            int maximum,
            int progress) {
        if (!effectivelyVisible || indeterminate) return null;
        if (maximum <= minimum || progress < minimum || progress > maximum) return null;
        return (int) Math.round(100.0 * (progress - (long) minimum) / (maximum - (long) minimum));
    }

    private void collectEnergyReadings(
            View view,
            Map<Integer, WidgetReadings.Distance> distances,
            Map<Integer, Integer> percents,
            boolean[] sawDashPlaceholder) {
        if (view == null || view.getVisibility() != View.VISIBLE
                || (distances.size() > 1 && percents.size() > 1)) return;
        if (view instanceof TextView) {
            String rawText = text(view);
            if (BrandPack.isDashPlaceholder(rawText)) {
                sawDashPlaceholder[0] = true;
            }
            String unit = "";
            if (java.util.Objects.equals(config.energyValue, resource(view)) && view.getParent() instanceof ViewGroup row) {
                unit = text(unique(row, other -> other.getParent() == row && java.util.Objects.equals(config.energyUnit, resource(other))));
            }
            WidgetReadings.Distance candidate = new WidgetReadings.Distance(rawText, unit);
            Integer km = candidate.kilometers();
            if (km != null) distances.putIfAbsent(km, candidate);
            Integer pct = candidate.percent();
            if (pct != null) percents.putIfAbsent(pct, pct);
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                collectEnergyReadings(group.getChildAt(i), distances, percents, sawDashPlaceholder);
            }
        }
    }

    private WidgetReadings.Distance distance(View container, String number, String unit) {
        return new WidgetReadings.Distance(text(named(container, number)), text(named(container, unit)));
    }

    View settingsButton(ViewGroup root) {
        if (root == null || confirmationVisible(root)) return null;
        for (String settingName : config.settingsViews) {
            View candidate = unique(root, view -> settingName.equals(resource(view)) && clickable(view, root));
            if (candidate != null) return candidate;
        }
        return null;
    }

    record ButtonScan(List<Button> buttons, Set<String> droppedDuplicateLockSlots) {
        static final ButtonScan EMPTY =
                new ButtonScan(Collections.emptyList(), Collections.emptySet());

        boolean hasDroppedDuplicateLockIcons() {
            return droppedDuplicateLockSlots != null && !droppedDuplicateLockSlots.isEmpty();
        }
    }

    List<Button> buttons(ViewGroup root, String providerVersion, boolean controlsReady, WidgetIcons icons) {
        return scanButtons(root, providerVersion, controlsReady, icons).buttons();
    }

    ButtonScan scanButtons(ViewGroup root, String providerVersion, boolean controlsReady, WidgetIcons icons) {
        List<Button> buttons = new ArrayList<>();
        if (confirmationVisible(root) || showsGuest(root)) {
            return new ButtonScan(buttons, Collections.emptySet());
        }

        View settings = null;
        for (String settingName : config.settingsViews) {
            View candidate = unique(root, view -> settingName.equals(resource(view)) && clickable(view, root));
            if (candidate != null) {
                settings = candidate;
                break;
            }
        }
        if (settings != null) {
            buttons.add(new Button(settings, config.settings, "", bounds(root, settings), "配置", config.settings,
                    null, null));
        }
        View refresh = null;
        if (!loading(root)) {
            for (String refreshName : config.refreshViews) {
                View candidate = unique(root, view -> refreshName.equals(resource(view)) && clickable(view, root));
                if (candidate != null) {
                    refresh = candidate;
                    break;
                }
            }
            if (refresh == null && config.controls != null && config.controls.isIconButtons()) {
                List<String> timeCandidates = config.pack != null ? config.pack.times()
                        : (config.time != null ? List.of(config.time) : List.of());
                for (String timeName : timeCandidates) {
                    View candidate = unique(root, view -> timeName.equals(resource(view)) && clickable(view, root));
                    if (candidate != null) {
                        refresh = candidate;
                        break;
                    }
                }
            }
        }
        if (refresh != null) {
            buttons.add(new Button(refresh, config.refresh, "", bounds(root, refresh), "刷新车况", config.refresh,
                    null, null));
        }

        if (lynkIcons != null) {
            for (LynkSlotScan scan : lynkSlots(root, providerVersion)) {
                if (scan.button() != null) buttons.add(scan.button());
            }
            return new ButtonScan(buttons, Collections.emptySet());
        }
        if (!controlsReady && config.slotMode == BrandConfig.SlotMode.DYNAMIC) {
            return new ButtonScan(buttons, Collections.emptySet());
        }
        int lockIcons = 0;
        int unlockDirectionLockIcons = 0;
        int closeDirectionLockIcons = 0;
        for (BrandConfig.Slot model : config.slotModels) {
            String slotName = model.slotKey();
            ResolvedSlot resolved = resolveSlot(root, model);
            if (resolved == null) continue;
            View slot = resolved.slotRoot();
            if (slotLoading(slot, model)) continue;
            View activeIcon = model.activeIcon().isEmpty() ? null : named(slot, model.activeIcon());
            View inactiveIcon = resolveSlotIcon(slot, model);
            if (activeIcon != null && inactiveIcon != null) continue;
            boolean activeSlotView = activeIcon != null;
            View icon = activeSlotView ? activeIcon : inactiveIcon;
            String slotLabelText = model.labelView().isEmpty() ? "" : text(named(slot, model.labelView()));
            WidgetIcons.Match labelMatch = (config.controls != null && config.controls.isIconButtons() && !slotLabelText.isEmpty())
                    ? config.controls.matchTextLabel(slotLabelText) : null;
            boolean usableImage = icon instanceof ImageView img && img.getDrawable() != null
                    && img.getWidth() > 0 && img.getHeight() > 0;
            if (!usableImage && labelMatch == null) continue;
            ImageView image = usableImage ? (ImageView) icon : null;
            try {
                boolean needsIconLookup = labelMatch == null
                        || (labelMatch.direction() == null
                                && labelMatch.lockState().isEmpty()
                                && labelMatch.variantLabel().isEmpty());
                WidgetIcons.Match iconMatch = (needsIconLookup && image != null)
                        ? icons.identify(image, providerVersion, activeSlotView)
                        : null;
                WidgetIcons.Match match = mergeSlotLabelAndIconMatch(labelMatch, iconMatch);
                String guardLabel = !slotLabelText.isEmpty() ? slotLabelText : uniqueVisibleChildText(slot);
                if (isBlockedHighSensitivitySlotMatch(config, guardLabel, match)) {
                    match = null;
                }
                if (config.controls != null) {
                    if (config.controls.isIconButtons()) {
                        if (match == null) continue;
                        View click = resolveSlotClickTarget(resolved, icon, root, true);
                        if (click == null) continue;
                        if (match.action() == CarAction.LOCK && labelMatch == null) {
                            lockIcons++;
                            ControlDirection lockDir = effectiveLockDirection(match);
                            if (lockDir == ControlDirection.UNLOCK) unlockDirectionLockIcons++;
                            else if (lockDir == ControlDirection.LOCK) closeDirectionLockIcons++;
                        }
                        String fallbackLabel = ("XPENG".equals(config.id) && match.action() == CarAction.ENGINE)
                                ? "钥匙启动" : match.action().label;
                        String label = config.controls.actionLabels().getOrDefault(match.action(), fallbackLabel);
                        String identity = iconIdentity(root, providerVersion, slotName, match, activeSlotView, slotLabelText);
                        String signature = (labelMatch == null && image != null && image.getDrawable() instanceof BitmapDrawable)
                                ? fingerprint(icon, identity) : textFingerprint(identity);
                        buttons.add(new Button(click, slotName, signature, bounds(root, click),
                                label, "", match, null, icon));
                        continue;
                    }
                    if (!clickable(slot, root)) continue;
                    String label = liLabel(slot, slotName);
                    match = LiAuto.match(config.controls.labels().get(label), label, match, text(named(root, config.motion)));
                    String identity = liIdentity(root, providerVersion, slotName);
                    buttons.add(new Button(slot, slotName, fingerprint(icon, identity), bounds(root, slot),
                            label, "", match, null, icon));
                    continue;
                }
                if (match != null && match.action() == CarAction.LOCK) lockIcons++;
                View click = unique(slot, view -> clickable(view, root));
                if (click == null) continue;
                String label = description(click);
                if (label.isEmpty()) label = description(icon);
                if (config == BrandConfig.GEELY
                        && (match == null
                                || match.action() == CarAction.WINDOW_VENT
                                || match.action() == CarAction.WINDOW_OPEN)) {
                    match = WidgetIcons.refineGeelyWindow(match, label);
                }
                String identity = providerVersion + "|" + slotName + "|" + resource(click) + "|" + label;
                String signature = config.ownerButtons != null && match != null
                        ? textFingerprint(identity + "|" + match.action().id + "|" + match.lockState()
                                + "|" + match.direction())
                        : fingerprint(icon, identity);
                buttons.add(new Button(click, slotName, signature, bounds(root, click), label, "",
                        match, null, icon));
            } catch (RuntimeException unsupportedDrawable) {
                // A failed icon render leaves this slot unavailable until its identity can be checked.
            }
        }
        // The unconfigured template uses the closed-lock image in every slot, whereas customizable
        // icon_buttons widgets (e.g. GAC Aion) allow placing separate unlock + lock tiles side by side.
        boolean iconButtonsProfile = config.controls != null && config.controls.isIconButtons();
        Set<String> droppedDuplicateLockSlots = Collections.emptySet();
        if (shouldDropDuplicateLockIcons(
                iconButtonsProfile, lockIcons, unlockDirectionLockIcons, closeDirectionLockIcons)) {
            Set<String> dropped = new LinkedHashSet<>();
            for (Button button : buttons) {
                if (recognizedLock(button) && button.slot() != null && !button.slot().isEmpty()) {
                    dropped.add(button.slot());
                }
            }
            buttons.removeIf(this::recognizedLock);
            if (!dropped.isEmpty()) {
                droppedDuplicateLockSlots = Collections.unmodifiableSet(dropped);
            }
        }
        return new ButtonScan(buttons, droppedDuplicateLockSlots);
    }

    String slotVisibleLabelText(View root, String slotName) {
        if (root == null || slotName == null || slotName.isEmpty()) return "";
        BrandConfig.Slot model = config.slot(slotName);
        ResolvedSlot resolved = resolveSlot(root, model);
        if (resolved == null || slotLoading(resolved.slotRoot(), model)) return "";
        View slot = resolved.slotRoot();
        if (model != null && !model.labelView().isEmpty()) {
            String explicit = text(named(slot, model.labelView()));
            if (!explicit.isEmpty() && !isSlotActionLoadingText(explicit)) return explicit;
        }
        return uniqueVisibleChildText(slot);
    }

    private String uniqueVisibleChildText(View slot) {
        if (slot == null) return "";
        List<View> textNodes = visible(all(slot, view -> view instanceof TextView), slot);
        String found = "";
        for (View node : textNodes) {
            String candidate = text(node);
            if (candidate.isEmpty() || isSlotActionLoadingText(candidate)) continue;
            if (!found.isEmpty() && !found.equals(candidate)) {
                return "";
            }
            found = candidate;
        }
        return found;
    }

    static boolean configDeclaresControlAction(BrandConfig config, CarAction action) {
        if (config == null || action == null || config.controls == null) return false;
        if (config.controls.actionLabels().containsKey(action)) return true;
        for (WidgetIcons.Match m : config.controls.icons().values()) {
            if (m != null && m.action() == action) return true;
        }
        for (WidgetIcons.Match m : config.controls.textMatches().values()) {
            if (m != null && m.action() == action) return true;
        }
        return false;
    }

    static boolean isHighSensitivityRemoteStartLabel(String rawLabel) {
        if (rawLabel == null) return false;
        String cleaned = rawLabel.replace(" ", "").trim();
        if (cleaned.isEmpty()) return false;
        return "远程启动".equals(cleaned)
                || "远程点火".equals(cleaned)
                || "远程熄火".equals(cleaned)
                || "启动发动机".equals(cleaned)
                || "发动机启动".equals(cleaned)
                || "引擎启动".equals(cleaned)
                || "一键启动".equals(cleaned)
                || "车辆启动".equals(cleaned)
                || "启动/熄火".equals(cleaned)
                || "发动机".equals(cleaned)
                || "引擎".equals(cleaned);
    }

    static boolean isBlockedFrontHoodLabel(String rawLabel) {
        if (rawLabel == null) return false;
        String cleaned = rawLabel.replace(" ", "").trim();
        if (cleaned.isEmpty()) return false;
        return cleaned.contains("前机盖")
                || cleaned.contains("引擎盖")
                || cleaned.contains("前舱盖")
                || cleaned.contains("机舱盖");
    }

    static boolean isBlockedHighSensitivitySlotMatch(
            BrandConfig config, String visibleSlotLabel, WidgetIcons.Match candidateMatch) {
        if (candidateMatch == null || candidateMatch.action() == null) return false;
        if (isBlockedFrontHoodLabel(visibleSlotLabel)) {
            return true;
        }
        if (isHighSensitivityRemoteStartLabel(visibleSlotLabel)) {
            return candidateMatch.action() != CarAction.ENGINE
                    || !configDeclaresControlAction(config, CarAction.ENGINE);
        }
        return false;
    }

    static WidgetIcons.Match mergeSlotLabelAndIconMatch(
            WidgetIcons.Match labelMatch, WidgetIcons.Match iconMatch) {
        if (labelMatch == null) return iconMatch;
        if (iconMatch != null
                && iconMatch.action() == labelMatch.action()
                && labelMatch.direction() == null
                && labelMatch.lockState().isEmpty()
                && labelMatch.variantLabel().isEmpty()) {
            return iconMatch;
        }
        return labelMatch;
    }

    static ControlDirection effectiveLockDirection(WidgetIcons.Match match) {
        if (match == null || match.action() != CarAction.LOCK) return null;
        return match.direction() != null
                ? match.direction()
                : ControlDirection.forLockState(match.lockState());
    }

    static boolean shouldDropDuplicateLockIcons(boolean iconButtonsProfile,
                                                int lockIcons,
                                                int unlockDirectionLockIcons,
                                                int closeDirectionLockIcons) {
        if (lockIcons <= 1) return false;
        if (iconButtonsProfile
                && lockIcons == 2
                && unlockDirectionLockIcons == 1
                && closeDirectionLockIcons == 1) {
            return false;
        }
        return true;
    }

    List<LynkSlotScan> lynkSlots(ViewGroup root, String version) {
        List<LynkSlotScan> scans = new ArrayList<>();
        boolean confirming = confirmationVisible(root);
        boolean loading = loading(root);
        for (BrandConfig.Slot model : config.slotModels) {
            scans.add(scanLynkSlot(root, model, version, confirming, loading));
        }
        return scans;
    }

    private LynkSlotScan scanLynkSlot(ViewGroup root, BrandConfig.Slot model, String version,
                                     boolean confirming, boolean loading) {
        String name = model.container();
        List<View> containers = all(root, view -> name.equals(resource(view)));
        List<View> visibleContainers = visible(containers, root);
        boolean isVisible = !visibleContainers.isEmpty();
        View slot = only(isVisible ? visibleContainers : containers);
        List<View> images = all(slot, view -> model.icon().equals(resource(view)) && view instanceof ImageView);
        List<View> visibleImages = visible(images, root);
        ImageView image = (ImageView) only(visibleImages.isEmpty() ? images : visibleImages);
        int width = image == null ? 0 : image.getWidth();
        int height = image == null ? 0 : image.getHeight();
        List<View> listeners = all(slot, view -> view.isClickable() && view.hasOnClickListeners());
        List<View> clicks = new ArrayList<>();
        for (View listener : listeners) if (clickable(listener, root)) clicks.add(listener);
        View click = only(clicks);
        String clickText = rawDescription(click);
        String imageText = rawDescription(image);
        String label = clickText.trim();
        String source = "click";
        if (label.isEmpty()) {
            label = imageText.trim();
            source = label.isEmpty() ? "none" : "image";
        }
        LynkWidgetIcons.Evidence evidence = lynkIcons.inspect(image, label, version == null ? "" : version);
        LynkNodes nodes = new LynkNodes(containers.size(), visibleContainers.size(), images.size(), visibleImages.size(),
                width, height, listeners.size(), clicks.size());
        LynkScanResult result = nodes.result(confirming, loading || slotLoading(slot), evidence.icon().status(), version != null);

        Button button = null;
        String render = "";
        String clickNode = click == null ? "" : resource(click);
        if (visibleImages.size() == 1 && width > 0 && height > 0 && image.getDrawable() != null) {
            try {
                byte[] pixels = renderPixels(image);
                render = fingerprint(pixels, "");
                if (result == LynkScanResult.SCANNED) {
                    String identity = version + "|" + name + "|" + clickNode + "|" + label;
                    button = new Button(click, name, fingerprint(pixels, identity), bounds(root, click), label, "",
                            null, evidence.kind(), image, evidence.lockAppearance(), evidence.toggleAppearance());
                }
            } catch (RuntimeException unsupportedDrawable) {
                if (result == LynkScanResult.SCANNED) result = LynkScanResult.RENDER_FAILED;
            }
        }
        return new LynkSlotScan(name, nodes, clickNode, source, clickText, imageText, evidence, render, result, button);
    }

    private static View only(List<View> views) {
        return views.size() == 1 ? views.get(0) : null;
    }

    private List<View> all(View root, Predicate<View> matches) {
        List<View> views = new ArrayList<>();
        collectAll(root, matches, views);
        return views;
    }

    private void collectAll(View view, Predicate<View> matches, List<View> views) {
        if (view == null) return;
        if (matches.test(view)) views.add(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectAll(group.getChildAt(i), matches, views);
        }
    }

    private static List<View> visible(List<View> views, View root) {
        List<View> visible = new ArrayList<>();
        for (View view : views) {
            for (View node = view; node != null && node.getVisibility() == View.VISIBLE; ) {
                if (node == root) {
                    visible.add(view);
                    break;
                }
                node = node.getParent() instanceof View parent ? parent : null;
            }
        }
        return visible;
    }

    Map<String, String> lynkReadingTexts(View root) {
        Map<String, String> result = new LinkedHashMap<>();
        List<View> fields = new ArrayList<>();
        for (String name : List.of(config.time, config.motion, config.mileage)) {
            fields.addAll(all(named(root, name), view -> view instanceof TextView));
        }
        for (String name : List.of(config.electric, config.oil)) {
            fields.addAll(all(named(root, name), view -> view instanceof TextView || view instanceof ProgressBar));
        }
        for (View view : visible(fields, root)) {
            if (view instanceof TextView text && text.getText() != null) {
                result.put(resource(view), text.getText().toString());
            } else if (view instanceof ProgressBar bar) {
                result.put(resource(view), bar.isIndeterminate() ? "indeterminate"
                        : bar.getProgress() + " [" + bar.getMin() + ", " + bar.getMax() + "]");
            }
        }
        return result;
    }

    private boolean recognizedLock(Button button) {
        return button.match() != null && button.match().action() == CarAction.LOCK;
    }

    String liVehicle(View root) {
        String raw = text(named(root, config.mileageValue));
        return config.contentDescriptionFallback ? BrandPack.sanitizeCompositeVehicleName(raw) : raw;
    }

    private String liLabel(View slot, String name) {
        return text(named(slot, config.controls.slotLabels().get(name)));
    }

    private String liIdentity(View root, String version, String slot) {
        StringBuilder others = new StringBuilder();
        for (String name : config.slots) {
            if (!name.equals(slot)) others.append('|').append(liLabel(named(root, name), name));
        }
        return version + "|" + slot + others + "|" + text(named(root, config.mileageValue))
                + "|" + text(named(root, config.time)) + "|" + text(named(root, config.motion));
    }

    private String iconIdentity(View root, String version, String slot, WidgetIcons.Match match,
                                boolean activeSlotView, String slotLabelText) {
        String extra = config.pack == null ? ""
                : "|" + packIdentityText(root, config.pack.total())
                + "|" + firstVisiblePackIdentityText(root, config.pack.electrics())
                + "|" + firstVisiblePackIdentityText(root, config.pack.batteries())
                + "|" + firstVisiblePackIdentityText(root, config.pack.fuels())
                + "|" + firstVisiblePackIdentityText(root, config.pack.fuelPercentFields())
                + "|" + packIdentityText(root, config.pack.fuelTotal())
                + "|" + firstVisiblePackIdentityText(root, config.pack.charges())
                + "|" + firstVisiblePackIdentityText(root, config.pack.times())
                + (slotLabelText == null || slotLabelText.isEmpty() ? "" : "|lbl=" + slotLabelText);
        return version + "|" + slot + (activeSlotView ? "|on|" : "|") + match.action().id + "|" + match.lockState() + "|"
                + (match.direction() == null ? "" : match.direction().id)
                + "|" + packIdentityText(root, config.mileageValue) + "|" + packIdentityText(root, config.time)
                + "|" + packIdentityText(root, config.motion) + extra;
    }

    boolean liPrompt(View root, String slot) {
        return config.controls.prompt().equals(liLabel(named(root, slot), slot));
    }

    boolean confirmLi(ViewGroup root, BrandAdapter.Target target, String version) {
        if (config.controls == null || !config.controls.isLiAuto()) return false;
        View slot = named(root, target.slot());
        View icon = named(slot, config.slot(target.slot()).icon());
        return !showsGuest(root) && liPrompt(root, target.slot())
                && config.slots.stream().filter(s -> liPrompt(root, s)).count() == 1
                && icon != null && icon.getWidth() > 0 && icon.getHeight() > 0
                && target.fingerprint().equals(fingerprint(icon, liIdentity(root, version, target.slot())))
                && clickable(slot, root) && slot.performClick();
    }

    View confirmOverlayAcceptTarget(ViewGroup root, CarAction expectedAction) {
        if (config.controls == null || config.controls.confirmOverlay() == null || showsGuest(root)) {
            return null;
        }
        var overlay = config.controls.confirmOverlay();
        View panel = named(root, overlay.container());
        if (panel == null) return null;
        View accept = named(panel, overlay.accept());
        if (!clickable(accept, root)) return null;
        String title = text(named(panel, overlay.title()));
        return overlay.matchesTitle(expectedAction, title) ? accept : null;
    }

    View confirmOverlayCancelTarget(ViewGroup root) {
        if (config.controls == null || config.controls.confirmOverlay() == null) return null;
        var overlay = config.controls.confirmOverlay();
        View panel = named(root, overlay.container());
        if (panel == null) return null;
        View cancel = named(panel, overlay.cancel());
        return clickable(cancel, root) ? cancel : null;
    }

    boolean confirmationVisible(View root) {
        if (config.controls != null) {
            if (config.controls.isLiAuto()) {
                return config.slots.stream().anyMatch(s -> liPrompt(root, s));
            }
            return config.confirm != null && named(root, config.confirm) != null;
        }
        return named(root, config.confirm) != null;
    }

    boolean anyControlSlotLoading(View root) {
        if (root == null) return false;
        for (BrandConfig.Slot model : config.slotModels) {
            ResolvedSlot resolved = resolveSlot(root, model);
            if (resolved != null && slotLoading(resolved.slotRoot(), model)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasDigitOrRelativeTimeEvidence(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.matches("[-—\s:/%.kmKM]+")) return false;
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isDigit(trimmed.charAt(i))) return true;
        }
        return trimmed.contains("刚刚") || trimmed.toLowerCase(Locale.ROOT).contains("just now");
    }

    private boolean hasControlsOwnerTelemetryEvidence(View root) {
        if (root == null || config.pack == null) return false;
        for (String timeField : config.pack.times()) {
            String t = packIdentityText(root, timeField);
            if (!isTimeLoadingText(t) && !isTransientTimeTipText(t) && hasDigitOrRelativeTimeEvidence(t)) {
                return true;
            }
        }
        if (hasDigitOrRelativeTimeEvidence(packIdentityText(root, config.pack.total()))) return true;
        for (String field : config.pack.electrics()) {
            if (hasDigitOrRelativeTimeEvidence(packIdentityText(root, field))) return true;
        }
        for (String field : config.pack.batteries()) {
            if (hasDigitOrRelativeTimeEvidence(packIdentityText(root, field))) return true;
        }
        for (String field : config.pack.fuels()) {
            if (hasDigitOrRelativeTimeEvidence(packIdentityText(root, field))) return true;
        }
        for (String field : config.pack.fuelPercentFields()) {
            if (hasDigitOrRelativeTimeEvidence(packIdentityText(root, field))) return true;
        }
        return false;
    }

    boolean showsGuest(View root) {
        if (config.pack != null && config.pack.owner() != null)
            return named(root, config.pack.login()) != null || named(root, config.pack.owner().panel()) == null;
        if (config.controls != null) {
            boolean loginVisible = named(root, config.pack.login()) != null
                    || config.pack.noCars().stream().anyMatch(name -> named(root, name) != null)
                    || ("widget_trad_car_4x2".equals(config.pack.layout()) && named(root, "layout_no_car") != null);
            if (!loginVisible && (loading(root) || anyControlSlotLoading(root))) return false;
            boolean carVisible = named(root, config.mileage) != null;
            String vehicle = config.mileageValue.isEmpty() ? "owner" : packIdentityText(root, config.mileageValue);
            boolean ownerEvidence = !loginVisible && carVisible && LiAuto.isBlankOrPlaceholderName(vehicle)
                    && hasControlsOwnerTelemetryEvidence(root);
            return !LiAuto.available(loginVisible, carVisible,
                    vehicle, packIdentityText(root, config.motion), ownerEvidence);
        }
        return config == BrandConfig.ZEEKR
                && (named(root, "fl_visitor") != null || named(root, config.mileage) == null);
    }

    boolean showsModelUnavailable(View root) {
        if (root == null || !config.external() || config.pack == null) return false;
        String loginName = config.pack.login();
        if (!loginName.isEmpty() && named(root, loginName) != null) return false;
        return BrandPack.isModelUnavailableStatus(packIdentityText(root, config.motion));
    }


    boolean disablesVehicleImage() {
        return disablesVehicleImageForBrand(config.id, config.pack);
    }

    static boolean disablesVehicleImageForBrand(String brandId, BrandPack pack) {
        if (pack == null) return false;
        if (pack.disablesVehicleImage()) return true;
        if (!pack.vehicleImages().isEmpty()) return false;
        return "ONVO".equals(brandId) || "FIREFLY".equals(brandId);
    }

    static List<String> knownBrandVehicleImageIds(String brandId, BrandPack pack) {
        if (pack != null && !pack.vehicleImages().isEmpty() && !pack.disablesVehicleImage()) {
            return pack.vehicleImages();
        }
        if (brandId == null) return List.of();
        return switch (brandId) {
            case "ZEEKR" -> List.of("iv_vehicle_image");
            case "LYNKCO" -> List.of("car_img");
            case "MG", "ROEWE" -> List.of("middle_widget_image_placeholder");
            case "ZHIJI" -> List.of("iv_car");
            case "LEAPMOTOR" -> List.of("ivWidgetBigCar");
            case "GWM" -> List.of("appwidget_car_image");
            default -> List.of();
        };
    }

    static boolean isNonVehicleImageId(String rawId) {
        if (rawId == null || rawId.isEmpty()) return false;
        String name = rawId.toLowerCase(java.util.Locale.ROOT);
        if (name.equals("bg") || name.startsWith("bg_") || name.startsWith("iv_bg") || name.startsWith("img_bg")
                || name.endsWith("_bg") || name.endsWith("background") || name.contains("_bg_")
                || name.contains("card_bg") || name.contains("widget_bg")) {
            return true;
        }
        for (String token : new String[]{
                "placeholder", "default_car", "defaultcar", "no_car", "nocar", "empty", "fail", "error",
                "img_reload", "reload", "refresh", "loading", "setting", "edit",
                "lumo", "glow", "shadow", "mask", "divider", "line", "border",
                "logo", "brand", "avatar", "portrait", "qrcode", "qr_code", "barcode",
                "arrow", "chevron", "location", "warn", "alert",
                "lock", "unlock", "battery", "fuel", "oil", "charge", "sentinel", "sentry", "honk", "trunk"
        }) {
            if (name.contains(token)) return true;
        }
        return false;
    }

    static boolean isHeuristicVehicleCandidate(String rawId, int w, int h, int rootW, int rootH) {
        if (w < 48 || h < 28 || rootW <= 0 || rootH <= 0) return false;
        if (w > h * 4.5f) return false;
        if (w <= h * 1.15f && w < rootW * 0.25f) return false;
        if (isNonVehicleImageId(rawId)) return false;
        String name = rawId == null ? "" : rawId.toLowerCase(java.util.Locale.ROOT);
        boolean namedCar = isExplicitVehicleName(name);
        if (!namedCar && h < rootH * 0.22f) return false;
        if (!namedCar && w >= rootW * 0.92f && h >= rootH * 0.85f) return false;
        return true;
    }

    private static boolean isExplicitVehicleName(String lowerName) {
        return lowerName.contains("car") || lowerName.contains("vehicle")
                || lowerName.contains("model") || lowerName.contains("auto");
    }

    private static ImageView visibleDrawableImage(View view) {
        return view instanceof ImageView image
                && image.getVisibility() == View.VISIBLE
                && image.getDrawable() != null
                && image.getWidth() > 0
                && image.getHeight() > 0 ? image : null;
    }

    ImageView vehicleImage(ViewGroup root) {
        if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0 || disablesVehicleImage()) return null;
        if (("MG".equals(config.id) || "ROEWE".equals(config.id))
                && (named(root, "middle_widget_no_image_placeholder") != null
                || named(root, "ll_middle_widget_vehicle_g25") != null)) {
            return null;
        }
        if ("LEAPMOTOR".equals(config.id) && named(root, "tvWidgetBigFail") != null) {
            return null;
        }
        List<String> exactIds = knownBrandVehicleImageIds(config.id, config.pack);
        if (!exactIds.isEmpty()) {
            for (String exactId : exactIds) {
                ImageView matched = visibleDrawableImage(named(root, exactId));
                if (matched != null) return matched;
            }
            return null;
        }
        List<ImageView> candidates = new ArrayList<>();
        collectVehicleImages(root, candidates);
        View primaryContainer = config.external() && config.mileage != null ? named(root, config.mileage) : null;
        ImageView best = null;
        int bestScore = -1;
        for (ImageView candidate : candidates) {
            int w = candidate.getWidth();
            int h = candidate.getHeight();
            String rawName = resource(candidate);
            if (!isHeuristicVehicleCandidate(rawName, w, h, root.getWidth(), root.getHeight())) continue;
            String lower = rawName.toLowerCase(java.util.Locale.ROOT);
            if ("ivwidgetbigcar".equals(lower) && named(root, "tvWidgetBigFail") != null) continue;
            int bonus = isExplicitVehicleName(lower) ? 100_000 : 0;
            if (primaryContainer != null && isDescendantOf(candidate, primaryContainer)) {
                bonus += 25_000;
            }
            int score = bonus + w * h;
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    private static boolean isDescendantOf(View view, View ancestor) {
        for (View cur = view; cur != null; cur = cur.getParent() instanceof View p ? p : null) {
            if (cur == ancestor) return true;
        }
        return false;
    }

    private boolean isExcludedVehicleNode(String entry) {
        if (entry == null || entry.isEmpty()) return false;
        if (config.slots.contains(entry) || config.settingsViews.contains(entry)
                || config.refreshViews.contains(entry) || config.loading.contains(entry)) {
            return true;
        }
        for (BrandConfig.Slot slot : config.slotModels) {
            if (entry.equals(slot.container()) || entry.equals(slot.collection())
                    || entry.equals(slot.icon()) || entry.equals(slot.progress())
                    || entry.equals(slot.activeIcon()) || entry.equals(slot.labelView())
                    || entry.equals(deriveTrumpchiSlotStatusIconId(config, slot))) {
                return true;
            }
        }
        if (config.pack != null && (entry.equals(config.pack.login()) || config.pack.noCars().contains(entry)
                || entry.equals(config.pack.total()) || entry.equals(config.pack.totalUnit())
                || entry.equals(config.pack.totalLabel()) || entry.equals(config.pack.motion())
                || config.pack.electrics().contains(entry) || config.pack.batteries().contains(entry)
                || config.pack.fuels().contains(entry) || config.pack.fuelPercentFields().contains(entry)
                || entry.equals(config.pack.fuelTotal())
                || config.pack.charges().contains(entry) || config.pack.times().contains(entry))) {
            return true;
        }
        return java.util.Arrays.asList(config.electric, config.oil, config.alarm,
                config.external() ? null : config.mileage, config.confirm, config.settings, config.refresh).contains(entry);
    }

    private void collectVehicleImages(View view, List<ImageView> out) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        String entry = resource(view);
        if (isExcludedVehicleNode(entry)) return;
        if (view instanceof ImageView image) {
            if (image.getDrawable() != null && image.getWidth() > 0 && image.getHeight() > 0) {
                out.add(image);
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectVehicleImages(group.getChildAt(i), out);
        }
    }

    OfficialConfirmation confirmation(ViewGroup root) {
        View panel = named(root, config.confirm);
        View accept = named(panel, config.accept);
        View cancel = named(panel, config.cancel);
        String title = text(named(panel, config.confirmTitle));
        if (title.isEmpty() || !clickable(accept, root) || !clickable(cancel, root)) return null;
        return new OfficialConfirmation(accept, cancel, title);
    }

    private boolean clickable(View view, View root) {
        return clickable(view, root, true);
    }

    private boolean clickable(View view, View root, boolean requireBounds) {
        if (view == null || !view.isClickable() || !view.hasOnClickListeners()) return false;
        for (View current = view; current != null; ) {
            if (!current.isEnabled() || current.getVisibility() != View.VISIBLE
                    || requireBounds && (current.getWidth() <= 0 || current.getHeight() <= 0)) return false;
            if (current == root) return true;
            current = current.getParent() instanceof View parent ? parent : null;
        }
        return false;
    }

    private String description(View view) {
        return rawDescription(view).trim();
    }

    private String rawDescription(View view) {
        if (view == null) return "";
        CharSequence label = view.getContentDescription();
        return label == null ? "" : label.toString();
    }

    private String firstVisiblePackIdentityText(View root, List<String> names) {
        for (String name : names) {
            String value = packIdentityText(root, name);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private String chargeContainerLabel(ViewGroup group) {
        if (config.pack == null) return "";
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || !(child instanceof TextView)) continue;
            String childId = resource(child);
            if (!childId.isEmpty() && (config.pack.batteries().contains(childId)
                    || config.pack.electrics().contains(childId))) {
                continue;
            }
            String label = text(child);
            if (!label.isEmpty()) return label;
        }
        return "";
    }

    private String packIdentityText(View root, String name) {
        if (name == null || name.isEmpty()) return "";
        View view = named(root, name);
        String plain = text(view);
        if (plain.isEmpty() && config.external() && view instanceof ViewGroup group
                && config.pack != null && config.pack.charges().contains(name)) {
            return chargeContainerLabel(group);
        }
        if (!plain.isEmpty() || !config.external() || !(view instanceof ImageView iv)) return plain;
        BitmapTextReader.Inspection inspected = inspectImageViewBitmap(iv);
        if (!inspected.text().isEmpty()) return inspected.text();
        return inspected.inkDigest() != 0L ? Long.toHexString(inspected.inkDigest()) : "";
    }

    private String packFieldText(View root, String name, long now, ZoneId zone) {
        if (name == null || name.isEmpty()) return "";
        View view = named(root, name);
        String plain = text(view);
        if (plain.isEmpty() && config.external() && view instanceof ViewGroup group
                && config.pack != null && config.pack.charges().contains(name)) {
            return chargeContainerLabel(group);
        }
        if (!plain.isEmpty() || !config.external() || !(view instanceof ImageView iv)) return plain;
        BitmapTextReader.Inspection inspected = inspectImageViewBitmap(iv);
        boolean isTimeField = config.pack != null && config.pack.times().contains(name);
        return resolveBitmapField(inspected, isTimeField, now, zone);
    }

    String resolveBitmapField(BitmapTextReader.Inspection inspected, boolean isTimeField, long now, ZoneId zone) {
        if (inspected == null) return "";
        if (!inspected.text().isEmpty()) return inspected.text();
        if (isTimeField && inspected.inkDigest() != 0L) {
            if (inspected.inkDigest() != lastTimeInkDigest || lastTimeInkStamp.isEmpty()) {
                var local = Instant.ofEpochMilli(now).atZone(zone);
                lastTimeInkDigest = inspected.inkDigest();
                lastTimeInkStamp = String.format(Locale.ROOT, "%02d:%02d", local.getHour(), local.getMinute());
            }
            return lastTimeInkStamp;
        }
        return "";
    }

    private static BitmapTextReader.Inspection inspectImageViewBitmap(ImageView iv) {
        Drawable drawable = iv.getDrawable();
        if (!(drawable instanceof BitmapDrawable bd)) return BitmapTextReader.Inspection.EMPTY;
        Bitmap bitmap = bd.getBitmap();
        if (bitmap == null || bitmap.isRecycled()) return BitmapTextReader.Inspection.EMPTY;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w < 4 || h < 2 || w > BitmapTextReader.MAX_WIDTH || h > BitmapTextReader.MAX_HEIGHT) {
            return BitmapTextReader.Inspection.EMPTY;
        }
        synchronized (BITMAP_TEXT_CACHE) {
            BitmapTextReader.Inspection cached = BITMAP_TEXT_CACHE.get(bitmap);
            if (cached != null) return cached;
            BitmapTextReader.Inspection computed = BitmapTextReader.inspect(bitmap);
            BITMAP_TEXT_CACHE.put(bitmap, computed);
            return computed;
        }
    }

    private String text(View view) {
        if (view instanceof TextView tv) {
            CharSequence raw = tv.getText();
            String plain = raw == null ? "" : raw.toString().trim();
            if (!plain.isEmpty()) return plain;
            if (config.contentDescriptionFallback) {
                return description(tv);
            }
        }
        return "";
    }

    private View named(View root, String name) {
        return name == null ? null : unique(root, view -> name.equals(resource(view)));
    }

    private View unique(View root, Predicate<View> matches) {
        List<View> found = new ArrayList<>(2);
        collect(root, matches, found);
        return found.size() == 1 ? found.get(0) : null;
    }

    private void collect(View view, Predicate<View> matches, List<View> found) {
        if (view == null || view.getVisibility() != View.VISIBLE || found.size() >= 2) return;
        if (matches.test(view)) found.add(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), matches, found);
        }
    }

    private Rect bounds(ViewGroup root, View view) {
        Rect rect = new Rect(0, 0, view.getWidth(), view.getHeight());
        root.offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

    private String resource(View view) {
        if (view.getId() == View.NO_ID) return "";
        try {
            return view.getResources().getResourceEntryName(view.getId());
        } catch (Resources.NotFoundException invalid) {
            return "";
        }
    }

    private String fingerprint(View view, String descriptor) {
        return fingerprint(renderPixels(view), descriptor);
    }

    // Owner buttons are vector drawables whose raster cache can change between resolves.
    // Use their verified semantic identity so an unchanged card keeps the same target.
    private String textFingerprint(String identity) {
        return fingerprint(identity.getBytes(StandardCharsets.UTF_8), "");
    }

    private byte[] renderPixels(View view) {
        Bitmap image = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(image);
            canvas.scale(48f / view.getWidth(), 48f / view.getHeight());
            view.draw(canvas);
            ByteBuffer pixels = ByteBuffer.allocate(image.getByteCount());
            image.copyPixelsToBuffer(pixels);
            return pixels.array();
        } finally {
            image.recycle();
        }
    }

    private String fingerprint(byte[] pixels, String descriptor) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(descriptor.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest(pixels));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
