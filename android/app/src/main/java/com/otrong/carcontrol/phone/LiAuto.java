package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class LiAuto {
    static final long DEFAULT_CONFIRM_WINDOW_MS = 3_000L;
    static final long DEFAULT_OVERLAY_CONFIRM_WINDOW_MS = 4_500L;
    static final long DEFAULT_DOUBLE_TAP_MIN_DELAY_MS = 700L;
    static final long DEFAULT_DOUBLE_TAP_WINDOW_MS = 4_000L;

    private LiAuto() {}

    record ConfirmOverlay(String container,
                          String title,
                          String accept,
                          String cancel,
                          long timeoutMs,
                          Map<CarAction, List<String>> titleKeywords) {
        static ConfirmOverlay parse(JSONObject value, Set<CarAction> declaredActions) throws JSONException {
            return parse(value, declaredActions, VehicleType.CAR);
        }

        static ConfirmOverlay parse(JSONObject value, Set<CarAction> declaredActions, VehicleType vehicleType) throws JSONException {
            String container = BrandPack.resource(value, "container");
            String title = BrandPack.resource(value, "title");
            String accept = BrandPack.resource(value, "accept");
            String cancel = BrandPack.resource(value, "cancel");
            if (Set.of(container, title, accept, cancel).size() != 4) {
                throw new JSONException("确认遮罩层资源重复");
            }
            long timeoutMs = value.has("timeoutMs")
                    ? value.getLong("timeoutMs")
                    : DEFAULT_OVERLAY_CONFIRM_WINDOW_MS;
            if (timeoutMs < 1_500L || timeoutMs > 8_000L) {
                throw new JSONException("无效的确认遮罩超时窗口");
            }
            Map<CarAction, List<String>> keywords = new EnumMap<>(CarAction.class);
            if (value.has("titleKeywords")) {
                JSONObject kwObj = value.getJSONObject("titleKeywords");
                for (Iterator<String> it = kwObj.keys(); it.hasNext(); ) {
                    String actionId = it.next();
                    CarAction action = CarAction.fromBrandPackActionId(actionId, vehicleType);
                    if (action == null || !declaredActions.contains(action)) {
                        throw new JSONException("确认遮罩包含未声明的车控动作");
                    }
                    JSONArray list = kwObj.getJSONArray(actionId);
                    if (list.length() == 0 || list.length() > 16) {
                        throw new JSONException("无效的确认标题关键字");
                    }
                    List<String> tokens = new ArrayList<>(list.length());
                    for (int i = 0; i < list.length(); i++) {
                        Object rawItem = list.get(i);
                        if (!(rawItem instanceof String rawStr)) {
                            throw new JSONException("无效的确认标题关键字");
                        }
                        String token = BrandPack.field(new JSONObject().put("k", rawStr), "k", "[^\\p{C}]{1,24}");
                        if (tokens.contains(token)) throw new JSONException("重复的确认标题关键字");
                        tokens.add(token);
                    }
                    keywords.put(action, List.copyOf(tokens));
                }
            }
            return new ConfirmOverlay(container, title, accept, cancel, timeoutMs,
                    Collections.unmodifiableMap(keywords));
        }

        boolean covers(CarAction action) {
            return action != null && (titleKeywords.isEmpty() || titleKeywords.containsKey(action));
        }

        /**
         * Validates the visible in-card confirmation prompt title against the expected action.
         * Accepts titles matching {@code expected}'s keywords, as well as generic action-neutral prompts
         * (e.g. "确认执行远程操作？") that do not match any other declared action's keywords, while rejecting
         * cross-action race conditions (e.g. expecting CLIMATE when overlay says "确认解锁车辆？").
         */
        boolean matchesTitle(CarAction expected, String rawTitle) {
            if (expected == null || rawTitle == null) return false;
            String normalized = rawTitle.trim();
            if (normalized.isEmpty()) return false;
            if (titleKeywords.isEmpty()) return true;

            List<String> expectedTokens = titleKeywords.get(expected);
            boolean matchedExpected = expectedTokens != null
                    && expectedTokens.stream().anyMatch(normalized::contains);
            if (matchedExpected) return true;

            for (var entry : titleKeywords.entrySet()) {
                if (entry.getKey() == expected) continue;
                for (String otherToken : entry.getValue()) {
                    if (normalized.contains(otherToken)) return false;
                }
            }
            return true;
        }
    }

    /**
     * Same-slot repeat-tap confirmation for widgets that require clicking the same control button
     * twice within a short safety window (e.g. XPeng trunk toast "请确认周边安全后再次点击").
     * An empty {@code actions} set explicitly opts out of any built-in brand default.
     */
    record DoubleTapConfirm(Set<CarAction> actions,
                            Map<CarAction, Set<ControlDirection>> actionDirections,
                            long minDelayMs,
                            long timeoutMs) {
        DoubleTapConfirm(Set<CarAction> actions, long minDelayMs, long timeoutMs) {
            this(actions, Map.of(), minDelayMs, timeoutMs);
        }

        static DoubleTapConfirm ofDefaults(Set<CarAction> defaultActions) {
            Set<CarAction> copy = defaultActions == null || defaultActions.isEmpty()
                    ? EnumSet.noneOf(CarAction.class)
                    : EnumSet.copyOf(defaultActions);
            return new DoubleTapConfirm(
                    Collections.unmodifiableSet(copy),
                    Map.of(),
                    DEFAULT_DOUBLE_TAP_MIN_DELAY_MS,
                    DEFAULT_DOUBLE_TAP_WINDOW_MS);
        }

        static DoubleTapConfirm xpengDefault() {
            return ofDefaults(EnumSet.of(CarAction.TRUNK));
        }

        static DoubleTapConfirm xiaomiDefault() {
            return ofDefaults(EnumSet.of(CarAction.TRUNK, CarAction.LI_FRUNK));
        }

        static DoubleTapConfirm parse(JSONObject value,
                                      Set<CarAction> declaredActions,
                                      ConfirmOverlay overlay) throws JSONException {
            return parse(value, declaredActions, overlay, VehicleType.CAR);
        }

        static DoubleTapConfirm parse(JSONObject value,
                                      Set<CarAction> declaredActions,
                                      ConfirmOverlay overlay,
                                      VehicleType vehicleType) throws JSONException {
            JSONArray list = value.getJSONArray("actions");
            if (list.length() > 12) {
                throw new JSONException("二次点按车控动作数量超出范围");
            }
            Set<CarAction> actions = EnumSet.noneOf(CarAction.class);
            Map<CarAction, Set<ControlDirection>> directions = new LinkedHashMap<>();
            for (int i = 0; i < list.length(); i++) {
                Object rawItem = list.get(i);
                if (!(rawItem instanceof String rawSpec) || rawSpec.isBlank()) {
                    throw new JSONException("无效的二次点按车控动作");
                }
                String spec = rawSpec.trim();
                int colon = spec.indexOf(':');
                CarAction action;
                if (colon < 0) {
                    action = CarAction.fromBrandPackActionId(spec, vehicleType);
                    if (action == null || !declaredActions.contains(action)) {
                        throw new JSONException("二次点按包含未声明的车控动作");
                    }
                    if (directions.containsKey(action) || !actions.add(action)) {
                        throw new JSONException("重复的二次点按车控动作");
                    }
                } else {
                    String actionPart = spec.substring(0, colon).trim();
                    String dirPart = spec.substring(colon + 1).trim().toLowerCase(java.util.Locale.ROOT);
                    action = CarAction.fromBrandPackActionId(actionPart, vehicleType);
                    if (action == null || !declaredActions.contains(action)) {
                        throw new JSONException("二次点按包含未声明的车控动作");
                    }
                    ControlDirection dir = ControlDirection.fromId(dirPart);
                    boolean validTwoWheelTrunk = vehicleType == VehicleType.TWO_WHEEL
                            && action == CarAction.TRUNK
                            && (dir == ControlDirection.OPEN || dir == ControlDirection.CLOSE);
                    if (dir == null || (!action.acceptsDirection(dir) && !validTwoWheelTrunk)) {
                        throw new JSONException("无效的二次点按车控方向");
                    }
                    if (actions.contains(action)) {
                        throw new JSONException("重复的二次点按车控动作");
                    }
                    Set<ControlDirection> dirSet = directions.computeIfAbsent(
                            action, k -> EnumSet.noneOf(ControlDirection.class));
                    if (!dirSet.add(dir)) {
                        throw new JSONException("重复的二次点按车控动作");
                    }
                }
                if (overlay != null && overlay.covers(action)) {
                    throw new JSONException("同一车控动作不能同时声明遮罩确认与二次点按");
                }
            }
            long minDelayMs = value.has("minDelayMs")
                    ? value.getLong("minDelayMs")
                    : DEFAULT_DOUBLE_TAP_MIN_DELAY_MS;
            if (minDelayMs < 200L || minDelayMs > 3_000L) {
                throw new JSONException("无效的二次点按最小间隔");
            }
            long timeoutMs = value.has("timeoutMs")
                    ? value.getLong("timeoutMs")
                    : DEFAULT_DOUBLE_TAP_WINDOW_MS;
            if (timeoutMs < 1_500L || timeoutMs > 8_000L || minDelayMs >= timeoutMs) {
                throw new JSONException("无效的二次点按超时窗口");
            }
            Map<CarAction, Set<ControlDirection>> frozenDirs = new LinkedHashMap<>();
            for (Map.Entry<CarAction, Set<ControlDirection>> e : directions.entrySet()) {
                frozenDirs.put(e.getKey(), Collections.unmodifiableSet(e.getValue()));
            }
            return new DoubleTapConfirm(
                    Collections.unmodifiableSet(actions),
                    Collections.unmodifiableMap(frozenDirs),
                    minDelayMs,
                    timeoutMs);
        }

        boolean covers(CarAction action) {
            return action != null && (actions.contains(action)
                    || (actionDirections != null && actionDirections.containsKey(action)));
        }

        boolean covers(CarAction action, ControlDirection direction) {
            if (action == null) return false;
            if (actions.contains(action)) return true;
            if (actionDirections == null) return false;
            Set<ControlDirection> dirs = actionDirections.get(action);
            if (dirs == null || dirs.isEmpty()) return false;
            return direction == null || dirs.contains(direction);
        }
    }

    record Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                   String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                   String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                   Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                   Map<String, WidgetIcons.Match> textMatches,
                   Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                   boolean foregroundLaunch, Set<CarAction> foregroundLaunchActions,
                   Map<CarAction, Set<ControlDirection>> foregroundLaunchDirections,
                   Set<CarAction> statelessTapActions,
                   ConfirmOverlay confirmOverlay, DoubleTapConfirm doubleTapConfirm,
                   boolean periodicRedrawNoise,
                   ForegroundLaunchPolicy.ExecutionMode executionMode,
                   Set<CarAction> officialAppConfirmActions,
                   Map<CarAction, Set<ControlDirection>> officialAppConfirmDirections) {
        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<String, WidgetIcons.Match> textMatches,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> foregroundLaunchActions,
                Map<CarAction, Set<ControlDirection>> foregroundLaunchDirections,
                Set<CarAction> statelessTapActions,
                ConfirmOverlay confirmOverlay, DoubleTapConfirm doubleTapConfirm,
                boolean periodicRedrawNoise) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    textMatches, actionLabels, loading, minutePrecision, foregroundLaunch, foregroundLaunchActions,
                    foregroundLaunchDirections, statelessTapActions, confirmOverlay, doubleTapConfirm,
                    periodicRedrawNoise,
                    foregroundLaunch
                            ? ForegroundLaunchPolicy.ExecutionMode.FOREGROUND
                            : ForegroundLaunchPolicy.ExecutionMode.AUTO,
                    Set.of(), Map.of());
        }
        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<String, WidgetIcons.Match> textMatches,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> foregroundLaunchActions,
                Map<CarAction, Set<ControlDirection>> foregroundLaunchDirections,
                Set<CarAction> statelessTapActions,
                ConfirmOverlay confirmOverlay, DoubleTapConfirm doubleTapConfirm) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    textMatches, actionLabels, loading, minutePrecision, foregroundLaunch, foregroundLaunchActions,
                    foregroundLaunchDirections, statelessTapActions, confirmOverlay, doubleTapConfirm, false);
        }
        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<String, WidgetIcons.Match> textMatches,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> foregroundLaunchActions,
                Set<CarAction> statelessTapActions,
                ConfirmOverlay confirmOverlay, DoubleTapConfirm doubleTapConfirm) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    textMatches, actionLabels, loading, minutePrecision, foregroundLaunch, foregroundLaunchActions,
                    Map.of(), statelessTapActions, confirmOverlay, doubleTapConfirm);
        }
        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<String, WidgetIcons.Match> textMatches,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> statelessTapActions,
                ConfirmOverlay confirmOverlay, DoubleTapConfirm doubleTapConfirm) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    textMatches, actionLabels, loading, minutePrecision, foregroundLaunch, Set.of(),
                    statelessTapActions, confirmOverlay, doubleTapConfirm);
        }
        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<String, WidgetIcons.Match> textMatches,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> statelessTapActions,
                ConfirmOverlay confirmOverlay) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    textMatches, actionLabels, loading, minutePrecision, foregroundLaunch,
                    statelessTapActions, confirmOverlay, null);
        }

        Profile(String profile, String vehicleContainer, String alternateLayout, List<String> alternateLayouts,
                String refresh, List<String> refreshViews, String settings, List<String> settingsViews, String iconPrefix,
                String prompt, List<BrandConfig.Slot> slots, Map<String, String> slotLabels,
                Map<String, CarAction> labels, Map<String, WidgetIcons.Match> icons,
                Map<CarAction, String> actionLabels, List<String> loading, boolean minutePrecision,
                boolean foregroundLaunch, Set<CarAction> statelessTapActions) {
            this(profile, vehicleContainer, alternateLayout, alternateLayouts, refresh, refreshViews,
                    settings, settingsViews, iconPrefix, prompt, slots, slotLabels, labels, icons,
                    Map.of(), actionLabels, loading, minutePrecision, foregroundLaunch,
                    statelessTapActions, null, null);
        }

        boolean isLiAuto() {
            return "li_auto".equals(profile);
        }

        boolean isIconButtons() {
            return "icon_buttons".equals(profile);
        }

        boolean isStatelessTap(CarAction action) {
            return action != null && statelessTapActions != null && statelessTapActions.contains(action);
        }

        boolean hasActionLevelForegroundRules() {
            return (foregroundLaunchActions != null && !foregroundLaunchActions.isEmpty())
                    || (foregroundLaunchDirections != null && !foregroundLaunchDirections.isEmpty());
        }

        boolean hasDirectionalForegroundRule(CarAction action) {
            if (action == null || foregroundLaunchDirections == null) return false;
            Set<ControlDirection> dirs = foregroundLaunchDirections.get(action);
            return dirs != null && !dirs.isEmpty();
        }

        boolean requiresForegroundForAction(CarAction action) {
            return foregroundLaunch
                    || (action != null && foregroundLaunchActions != null && foregroundLaunchActions.contains(action));
        }

        boolean requiresForegroundForAction(CarAction action, ControlDirection direction) {
            if (requiresForegroundForAction(action)) return true;
            if (action == null || foregroundLaunchDirections == null) return false;
            Set<ControlDirection> dirs = foregroundLaunchDirections.get(action);
            if (dirs == null || dirs.isEmpty()) return false;
            // Conservative fallback: when button direction is unknown on a direction-gated slot,
            // treat as requiring foreground rather than risking a silent misfire.
            return direction == null || dirs.contains(direction);
        }

        boolean requiresOfficialAppManualConfirm(CarAction action, ControlDirection direction) {
            if (action == null) return false;
            if (officialAppConfirmActions != null && officialAppConfirmActions.contains(action)) {
                return true;
            }
            if (officialAppConfirmDirections == null) return false;
            Set<ControlDirection> dirs = officialAppConfirmDirections.get(action);
            if (dirs == null || dirs.isEmpty()) return false;
            return direction == null || dirs.contains(direction);
        }

        WidgetIcons.Match matchTextLabel(String rawLabel) {
            if (rawLabel == null || textMatches == null || textMatches.isEmpty()) return null;
            return textMatches.get(rawLabel.trim());
        }

        boolean requiresOverlayConfirm(CarAction action) {
            return confirmOverlay != null && confirmOverlay.covers(action);
        }

        boolean requiresDoubleTapConfirm(CarAction action) {
            return doubleTapConfirm != null && doubleTapConfirm.covers(action);
        }

        boolean requiresDoubleTapConfirm(CarAction action, ControlDirection direction) {
            return doubleTapConfirm != null && doubleTapConfirm.covers(action, direction);
        }

        long secondTapTimeoutMs() {
            if (confirmOverlay != null) return confirmOverlay.timeoutMs();
            if (doubleTapConfirm != null) return doubleTapConfirm.timeoutMs();
            return DEFAULT_CONFIRM_WINDOW_MS;
        }

        static Profile parse(JSONObject value, int version) throws JSONException {
            return parse(value, version, VehicleType.CAR);
        }

        static Profile parse(JSONObject value, int version, VehicleType vehicleType) throws JSONException {
            VehicleType effectiveType = vehicleType == null ? VehicleType.CAR : vehicleType;
            String profile = value.getString("profile");
            if ("li_auto".equals(profile)) {
                if (version < 2) throw new JSONException("不支持的车控配置");
                return parseLiAuto(value, effectiveType);
            }
            if ("icon_buttons".equals(profile)) return parseIconButtons(value, effectiveType);
            throw new JSONException("不支持的车控配置");
        }

        private static Profile parseLiAuto(JSONObject value, VehicleType vehicleType) throws JSONException {
            var slots = new ArrayList<BrandConfig.Slot>();
            var slotLabels = new LinkedHashMap<String, String>();
            var slotsJson = value.getJSONArray("slots");
            if (slotsJson.length() != 4) throw new JSONException("车控位置数量无效");
            for (int i = 0; i < slotsJson.length(); i++) {
                var slot = slotsJson.getJSONObject(i);
                String container = BrandPack.resource(slot, "container");
                if (slotLabels.put(container, BrandPack.resource(slot, "label")) != null)
                    throw new JSONException("车控位置重复");
                slots.add(new BrandConfig.Slot(container, BrandPack.resource(slot, "icon"), null));
            }
            var labels = new LinkedHashMap<String, CarAction>();
            var icons = new LinkedHashMap<String, WidgetIcons.Match>();
            var actions = value.getJSONArray("actions");
            for (int i = 0; i < actions.length(); i++) {
                var entry = actions.getJSONObject(i);
                var action = CarAction.fromBrandPackActionId(entry.getString("id"), vehicleType);
                if (action == null || labels.containsValue(action)
                        || labels.put(BrandPack.field(entry, "label", "[^\\p{C}]{1,24}"), action) != null)
                    throw new JSONException("无效或重复的车控动作");
                if (action == CarAction.LOCK) {
                    addIcons(icons, entry, "unlock", new WidgetIcons.Match(action, WidgetTree.LOCKED));
                    addIcons(icons, entry, "lock", new WidgetIcons.Match(action, WidgetTree.UNLOCKED));
                } else if (action == CarAction.FIND) {
                    addIcons(icons, entry, "tap", new WidgetIcons.Match(action, ""));
                } else {
                    addIcons(icons, entry, "open", new WidgetIcons.Match(action, "", ControlDirection.OPEN));
                    addIcons(icons, entry, "close", new WidgetIcons.Match(action, "", ControlDirection.CLOSE));
                }
            }
            if (icons.isEmpty()) throw new JSONException("缺少车控图标");
            String refresh = BrandPack.resource(value, "refresh");
            List<String> settingsViews = parseOptionalViews(value, "settings");
            String settings = settingsViews.isEmpty() ? "" : settingsViews.get(0);
            String altLayout = BrandPack.resource(value, "alternateLayout");
            return new Profile("li_auto", BrandPack.resource(value, "vehicleContainer"),
                    altLayout, List.of(altLayout), refresh, List.of(refresh), settings, settingsViews,
                    BrandPack.resource(value, "iconPrefix"), BrandPack.field(value, "prompt", "[^\\p{C}]{1,24}"),
                    List.copyOf(slots), Collections.unmodifiableMap(new LinkedHashMap<>(slotLabels)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(labels)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(icons)),
                    Map.of(), List.of(), false, false, Set.of());
        }

        private static Profile parseIconButtons(JSONObject value, VehicleType vehicleType) throws JSONException {
            var slots = new ArrayList<BrandConfig.Slot>();
            var containers = new java.util.HashSet<String>();
            var slotIcons = new java.util.HashSet<String>();
            var slotLabelViews = new java.util.HashSet<String>();
            var collectionPositions = new java.util.HashSet<String>();
            var collectionIds = new java.util.HashSet<String>();
            var slotsJson = value.getJSONArray("slots");
            if (slotsJson.length() < 1 || slotsJson.length() > 12) throw new JSONException("车控位置数量无效");
            for (int i = 0; i < slotsJson.length(); i++) {
                var slot = slotsJson.getJSONObject(i);
                boolean hasCollection = slot.has("collection");
                boolean hasIndex = slot.has("index");
                if (hasCollection != hasIndex) {
                    throw new JSONException("集合车控槽位需同时声明 collection 与 index");
                }
                String collection = hasCollection ? BrandPack.resource(slot, "collection") : "";
                int itemIndex = hasIndex ? slot.getInt("index") : -1;
                if (hasIndex && (itemIndex < 0 || itemIndex >= 12)) {
                    throw new JSONException("集合车控槽位索引超出范围");
                }
                String container = BrandPack.resource(slot, "container");
                String icon = BrandPack.resource(slot, "icon");
                String progress = slot.has("progress") ? BrandPack.resource(slot, "progress") : "";
                String activeIcon = slot.has("activeIcon") ? BrandPack.resource(slot, "activeIcon") : "";
                String labelView = slot.has("label") ? BrandPack.resource(slot, "label") : "";
                if (!activeIcon.isEmpty() && activeIcon.equals(icon)) {
                    throw new JSONException("车控位置重复");
                }
                if (hasCollection) {
                    if (containers.contains(collection) || !collectionPositions.add(collection + "#" + itemIndex)) {
                        throw new JSONException("车控位置重复");
                    }
                    collectionIds.add(collection);
                    if (!labelView.isEmpty()) slotLabelViews.add(labelView);
                } else {
                    if (collectionIds.contains(container) || !containers.add(container) || !slotIcons.add(icon)
                            || (!activeIcon.isEmpty() && !slotIcons.add(activeIcon))
                            || (!labelView.isEmpty() && !slotLabelViews.add(labelView))) {
                        throw new JSONException("车控位置重复");
                    }
                }
                slots.add(new BrandConfig.Slot(container, icon, progress, activeIcon, labelView, collection, itemIndex));
            }
            var actionLabels = new LinkedHashMap<CarAction, String>();
            var icons = new LinkedHashMap<String, WidgetIcons.Match>();
            var textMatches = new LinkedHashMap<String, WidgetIcons.Match>();
            var statelessTapActions = EnumSet.noneOf(CarAction.class);
            var actions = value.getJSONArray("actions");
            if (actions.length() < 1 || actions.length() > 12) throw new JSONException("车控动作数量无效");
            for (int i = 0; i < actions.length(); i++) {
                var entry = actions.getJSONObject(i);
                var action = CarAction.fromBrandPackActionId(entry.getString("id"), vehicleType);
                if (action == null || actionLabels.containsKey(action))
                    throw new JSONException("无效或重复的车控动作");
                actionLabels.put(action, BrandPack.field(entry, "label", "[^\\p{C}]{1,24}"));
                boolean hasDirectional = entry.has("open") || entry.has("close")
                        || entry.has("openLabels") || entry.has("closeLabels");
                boolean hasLockStates = entry.has("unlock") || entry.has("lock")
                        || entry.has("unlockLabels") || entry.has("lockLabels");
                boolean hasTap = entry.has("tap") || entry.has("tapLabels");
                if (hasLockStates) {
                    if (action != CarAction.LOCK || hasDirectional || hasTap || entry.has("direction")) {
                        throw new JSONException("无效的车控方向配置");
                    }
                    int count = 0;
                    WidgetIcons.Match unlockMatch = new WidgetIcons.Match(action, WidgetTree.LOCKED, ControlDirection.UNLOCK);
                    WidgetIcons.Match lockMatch = new WidgetIcons.Match(action, WidgetTree.UNLOCKED, ControlDirection.LOCK);
                    if (entry.has("unlock")) count += addIcons(icons, entry, "unlock", unlockMatch);
                    if (entry.has("unlockLabels")) count += addTextLabels(textMatches, entry, "unlockLabels", unlockMatch);
                    if (entry.has("lock")) count += addIcons(icons, entry, "lock", lockMatch);
                    if (entry.has("lockLabels")) count += addTextLabels(textMatches, entry, "lockLabels", lockMatch);
                    if (count == 0) throw new JSONException("缺少车控方向图标或文本标签");
                    continue;
                }
                if (hasDirectional) {
                    if (entry.has("direction") || !supportsOpenClose(action)) {
                        throw new JSONException("无效的车控方向配置");
                    }
                    int count = 0;
                    WidgetIcons.Match openMatch = new WidgetIcons.Match(action, "", ControlDirection.OPEN);
                    WidgetIcons.Match closeMatch = new WidgetIcons.Match(action, "", ControlDirection.CLOSE);
                    if (entry.has("open")) count += addIcons(icons, entry, "open", openMatch);
                    if (entry.has("openLabels")) count += addTextLabels(textMatches, entry, "openLabels", openMatch);
                    if (entry.has("close")) count += addIcons(icons, entry, "close", closeMatch);
                    if (entry.has("closeLabels")) count += addTextLabels(textMatches, entry, "closeLabels", closeMatch);
                    if (hasTap) {
                        int tapCount = 0;
                        WidgetIcons.Match tapMatch = new WidgetIcons.Match(action, "", null);
                        if (entry.has("tap")) tapCount += addIcons(icons, entry, "tap", tapMatch);
                        if (entry.has("tapLabels")) tapCount += addTextLabels(textMatches, entry, "tapLabels", tapMatch);
                        if (tapCount == 0) throw new JSONException("缺少车控方向图标或文本标签");
                        statelessTapActions.add(action);
                        count += tapCount;
                    }
                    if (count == 0) throw new JSONException("缺少车控方向图标或文本标签");
                    continue;
                }
                ControlDirection direction = null;
                if (entry.has("direction")) {
                    direction = ControlDirection.fromId(BrandPack.field(entry, "direction", "[a-z_]+"));
                    if (direction == null) throw new JSONException("无效的车控方向");
                }
                if (action == CarAction.LOCK) {
                    if (direction == null && !entry.has("tapLabels")) throw new JSONException("车锁动作需要方向");
                } else if (direction != null && !action.acceptsDirection(direction)
                        && !(vehicleType == VehicleType.TWO_WHEEL && action == CarAction.TRUNK
                                && (direction == ControlDirection.OPEN || direction == ControlDirection.CLOSE))) {
                    throw new JSONException("车控动作不支持该方向");
                }
                int count = 0;
                boolean multiFindVariants = action == CarAction.FIND && direction == null && hasMultipleFindVariants(entry);
                WidgetIcons.Match tapMatch = new WidgetIcons.Match(action, "", direction);
                if (entry.has("tap")) count += addIcons(icons, entry, "tap", tapMatch, multiFindVariants);
                if (entry.has("tapLabels")) count += addTextLabels(textMatches, entry, "tapLabels", tapMatch, multiFindVariants);
                if (count == 0) throw new JSONException("缺少车控方向图标");
                if (direction == null) statelessTapActions.add(action);
            }
            if (icons.isEmpty() && textMatches.isEmpty()) throw new JSONException("缺少车控图标");
            if (!textMatches.isEmpty() && slotLabelViews.isEmpty()) {
                throw new JSONException("车控文本标签匹配需要槽位声明 label 字段");
            }
            String timePrecision = value.optString("timePrecision", "second");
            if (!"second".equals(timePrecision) && !"minute".equals(timePrecision))
                throw new JSONException("无效的车控时间精度");
            List<String> refreshViews = parseRefreshViews(value);
            List<String> settingsViews = parseOptionalViews(value, "settings");
            String settings = settingsViews.isEmpty() ? "" : settingsViews.get(0);
            List<String> alternateLayouts = parseOptionalViews(value, "alternateLayout");
            String alternateLayout = alternateLayouts.isEmpty() ? "" : alternateLayouts.get(0);
            if (value.has("foregroundLaunch") && !(value.get("foregroundLaunch") instanceof Boolean)) {
                throw new JSONException("无效的前台跳转配置");
            }
            boolean hasExplicitFgBool = value.has("foregroundLaunch");
            boolean foregroundLaunch = value.optBoolean("foregroundLaunch", false);
            ForegroundLaunchPolicy.ExecutionMode executionMode = foregroundLaunch
                    ? ForegroundLaunchPolicy.ExecutionMode.FOREGROUND
                    : ForegroundLaunchPolicy.ExecutionMode.AUTO;
            if (value.has("executionMode") && !value.isNull("executionMode")) {
                Object rawMode = value.get("executionMode");
                if (!(rawMode instanceof String modeStr)) {
                    throw new JSONException("无效的前台执行策略 executionMode");
                }
                ForegroundLaunchPolicy.ExecutionMode parsedMode =
                        ForegroundLaunchPolicy.ExecutionMode.fromIdOrNull(modeStr.trim());
                if (parsedMode == null || !modeStr.equals(modeStr.trim())) {
                    throw new JSONException("无效的前台执行策略 executionMode");
                }
                if (hasExplicitFgBool && foregroundLaunch
                        && parsedMode == ForegroundLaunchPolicy.ExecutionMode.BACKGROUND) {
                    throw new JSONException("冲突的前台跳转配置");
                }
                if (hasExplicitFgBool && !foregroundLaunch
                        && parsedMode == ForegroundLaunchPolicy.ExecutionMode.FOREGROUND) {
                    throw new JSONException("冲突的前台跳转配置");
                }
                executionMode = parsedMode;
                if (parsedMode == ForegroundLaunchPolicy.ExecutionMode.FOREGROUND) {
                    foregroundLaunch = true;
                }
            }
            if (value.has("periodicRedrawNoise") && !(value.get("periodicRedrawNoise") instanceof Boolean)) {
                throw new JSONException("无效的周期重绘配置 periodicRedrawNoise");
            }
            boolean periodicRedrawNoise = value.optBoolean("periodicRedrawNoise", false);
            ParsedForegroundRules fgRules = parseActionDirectionRules(
                    value, "foregroundLaunchActions", "前台跳转动作", actionLabels.keySet(), vehicleType);
            ParsedForegroundRules officialConfirmRules = parseActionDirectionRules(
                    value, "officialAppConfirmActions", "官方二次确认动作", actionLabels.keySet(), vehicleType);
            ConfirmOverlay confirmOverlay = value.has("confirmOverlay") && !value.isNull("confirmOverlay")
                    ? ConfirmOverlay.parse(value.getJSONObject("confirmOverlay"), actionLabels.keySet(), vehicleType)
                    : null;
            DoubleTapConfirm doubleTapConfirm = value.has("doubleTapConfirm") && !value.isNull("doubleTapConfirm")
                    ? DoubleTapConfirm.parse(value.getJSONObject("doubleTapConfirm"), actionLabels.keySet(), confirmOverlay, vehicleType)
                    : null;
            return new Profile("icon_buttons", BrandPack.resource(value, "vehicleContainer"),
                    alternateLayout, alternateLayouts,
                    refreshViews.get(0), refreshViews, settings, settingsViews,
                    BrandPack.resource(value, "iconPrefix"), "",
                    List.copyOf(slots), Map.of(), Map.of(),
                    Collections.unmodifiableMap(new LinkedHashMap<>(icons)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(textMatches)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(actionLabels)),
                    value.has("loading") ? resources(value, "loading") : List.of(), "minute".equals(timePrecision),
                    foregroundLaunch, fgRules.actions(), fgRules.directions(),
                    Collections.unmodifiableSet(statelessTapActions),
                    confirmOverlay, doubleTapConfirm, periodicRedrawNoise,
                    executionMode, officialConfirmRules.actions(), officialConfirmRules.directions());
        }

        private record ParsedForegroundRules(
                Set<CarAction> actions,
                Map<CarAction, Set<ControlDirection>> directions) {}

        private static ParsedForegroundRules parseActionDirectionRules(
                JSONObject value,
                String fieldKey,
                String fieldLabel,
                Set<CarAction> declaredActions,
                VehicleType vehicleType) throws JSONException {
            if (!value.has(fieldKey) || value.isNull(fieldKey)) {
                return new ParsedForegroundRules(Set.of(), Map.of());
            }
            Object raw = value.get(fieldKey);
            if (!(raw instanceof org.json.JSONArray arr)) {
                throw new JSONException("无效的" + fieldLabel + "配置");
            }
            Set<CarAction> parsedActions = java.util.EnumSet.noneOf(CarAction.class);
            Map<CarAction, Set<ControlDirection>> parsedDirections = new LinkedHashMap<>();
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.get(i);
                if (!(item instanceof String rawSpec) || rawSpec.isBlank()) {
                    throw new JSONException("无效的" + fieldLabel + "配置");
                }
                String spec = rawSpec.trim();
                int colon = spec.indexOf(':');
                if (colon < 0) {
                    CarAction action = CarAction.fromBrandPackActionId(spec, vehicleType);
                    if (action == null || !declaredActions.contains(action)) {
                        throw new JSONException(fieldLabel + "未在 actions 中声明: " + rawSpec);
                    }
                    parsedActions.add(action);
                } else {
                    String actionPart = spec.substring(0, colon).trim();
                    String dirPart = spec.substring(colon + 1).trim().toLowerCase(java.util.Locale.ROOT);
                    CarAction action = CarAction.fromBrandPackActionId(actionPart, vehicleType);
                    if (action == null || !declaredActions.contains(action)) {
                        throw new JSONException(fieldLabel + "未在 actions 中声明: " + rawSpec);
                    }
                    ControlDirection dir = ControlDirection.fromId(dirPart);
                    boolean validTwoWheelTrunk = vehicleType == VehicleType.TWO_WHEEL
                            && action == CarAction.TRUNK
                            && (dir == ControlDirection.OPEN || dir == ControlDirection.CLOSE);
                    if (dir == null || (!action.acceptsDirection(dir) && !validTwoWheelTrunk)) {
                        throw new JSONException(fieldLabel + "方向无效: " + rawSpec);
                    }
                    parsedDirections.computeIfAbsent(action, k -> java.util.EnumSet.noneOf(ControlDirection.class))
                            .add(dir);
                }
            }
            Map<CarAction, Set<ControlDirection>> frozenDirs = new LinkedHashMap<>();
            for (Map.Entry<CarAction, Set<ControlDirection>> e : parsedDirections.entrySet()) {
                frozenDirs.put(e.getKey(), Collections.unmodifiableSet(e.getValue()));
            }
            return new ParsedForegroundRules(
                    Collections.unmodifiableSet(parsedActions),
                    Collections.unmodifiableMap(frozenDirs));
        }

        private static boolean supportsOpenClose(CarAction action) {
            return action == CarAction.TRUNK || action.isWindow() || action.isSwitch();
        }

        private static List<String> parseRefreshViews(JSONObject value) throws JSONException {
            Object raw = value.get("refresh");
            if (raw instanceof org.json.JSONArray) {
                List<String> list = resources(value, "refresh");
                if (list.isEmpty()) throw new JSONException("缺少刷新资源");
                return list;
            }
            return List.of(BrandPack.resource(value, "refresh"));
        }

        private static List<String> parseOptionalViews(JSONObject value, String key) throws JSONException {
            if (!value.has(key) || value.isNull(key)) return List.of();
            Object raw = value.get(key);
            if (raw instanceof org.json.JSONArray) {
                List<String> list = resources(value, key);
                if (list.isEmpty()) throw new JSONException("缺少配置资源 " + key);
                return list;
            }
            return List.of(BrandPack.resource(value, key));
        }

        private static List<String> resources(JSONObject value, String key) throws JSONException {
            var array = value.getJSONArray(key);
            if (array.length() > 8) throw new JSONException("无效字段 " + key);
            var names = new ArrayList<String>();
            for (int i = 0; i < array.length(); i++) {
                String name = array.getString(i);
                if (!name.matches("[a-zA-Z_][a-zA-Z_0-9]{0,79}") || names.contains(name))
                    throw new JSONException("无效字段 " + key);
                names.add(name);
            }
            return List.copyOf(names);
        }

        private static int addIcons(Map<String, WidgetIcons.Match> icons, JSONObject entry, String key,
                                    WidgetIcons.Match match) throws JSONException {
            return addIcons(icons, entry, key, match, false);
        }

        private static int addIcons(Map<String, WidgetIcons.Match> icons, JSONObject entry, String key,
                                    WidgetIcons.Match match, boolean inferFindVariants) throws JSONException {
            var names = entry.getJSONArray(key);
            if (names.length() == 0) throw new JSONException("缺少车控方向图标");
            for (int i = 0; i < names.length(); i++) {
                String name = names.getString(i);
                WidgetIcons.Match itemMatch = inferFindVariants
                        ? withFindVariant(match, inferFindVariantLabel(name))
                        : match;
                if (!name.matches("[a-zA-Z_][a-zA-Z0-9_]{0,79}") || icons.put(name, itemMatch) != null)
                    throw new JSONException("无效或重复的车控图标");
            }
            return names.length();
        }

        private static int addTextLabels(Map<String, WidgetIcons.Match> textMatches, JSONObject entry, String key,
                                         WidgetIcons.Match match) throws JSONException {
            return addTextLabels(textMatches, entry, key, match, false);
        }

        private static int addTextLabels(Map<String, WidgetIcons.Match> textMatches, JSONObject entry, String key,
                                         WidgetIcons.Match match, boolean inferFindVariants) throws JSONException {
            var labels = entry.getJSONArray(key);
            if (labels.length() == 0 || labels.length() > 16) throw new JSONException("无效的车控方向文本标签");
            for (int i = 0; i < labels.length(); i++) {
                String raw = labels.getString(i);
                WidgetIcons.Match itemMatch = inferFindVariants
                        ? withFindVariant(match, inferFindVariantLabel(raw))
                        : match;
                if (raw == null || !raw.equals(raw.trim()) || !raw.matches("[^\\p{C}]{1,24}")
                        || textMatches.put(raw, itemMatch) != null) {
                    throw new JSONException("无效或重复的车控方向文本标签");
                }
            }
            return labels.length();
        }

        private static WidgetIcons.Match withFindVariant(WidgetIcons.Match base, String variant) {
            return (variant == null || variant.isEmpty() || "寻车".equals(variant))
                    ? base
                    : new WidgetIcons.Match(base.action(), base.lockState(), base.direction(), variant);
        }

        private static boolean hasMultipleFindVariants(JSONObject entry) throws JSONException {
            Set<String> specific = new java.util.HashSet<>();
            if (entry.has("tap")) {
                var arr = entry.getJSONArray("tap");
                for (int i = 0; i < arr.length(); i++) {
                    String v = inferFindVariantLabel(arr.getString(i));
                    if (!v.isEmpty() && !"寻车".equals(v)) specific.add(v);
                }
            }
            if (entry.has("tapLabels")) {
                var arr = entry.getJSONArray("tapLabels");
                for (int i = 0; i < arr.length(); i++) {
                    String v = inferFindVariantLabel(arr.getString(i));
                    if (!v.isEmpty() && !"寻车".equals(v)) specific.add(v);
                }
            }
            return specific.size() >= 2;
        }

        static String inferFindVariantLabel(String token) {
            if (token == null) return "";
            String t = token.trim();
            if (t.isEmpty()) return "";
            if (t.contains("闪灯") || t.contains("双闪")) {
                return t.contains("鸣笛") ? "闪灯鸣笛" : "闪灯";
            }
            if (t.contains("鸣笛") || t.contains("音效") || t.contains("喇叭")) {
                return "鸣笛";
            }
            if (t.contains("位置")) {
                return "车辆位置";
            }
            if (t.contains("寻车")) {
                return "寻车";
            }
            String lower = t.toLowerCase(java.util.Locale.ROOT)
                    .replaceAll("_(close|open|off|on)_light$", "_$1")
                    .replaceAll("_(night|white|dark|black|day|normal|selected|select|sel|off|on|close|open|un|widget|x|n|s|c|36)+$", "");
            boolean hasFlash = lower.matches(".*(^|_)(flash|light)($|_).*") || lower.contains("hornlight");
            boolean hasHorn = lower.matches(".*(^|_)(bb|horn|honk|whistle|noice|voice|sound)($|_).*") || lower.contains("hornlight");
            if (hasFlash && hasHorn) return "闪灯鸣笛";
            if (hasFlash) return "闪灯";
            if (hasHorn) return "鸣笛";
            if (lower.matches(".*(^|_)(position|location|navigation|navication)($|_).*")) return "车辆位置";
            return "";
        }
    }

    static final class Confirmation {
        private final long started;
        private final long windowMs;
        private boolean done;

        Confirmation(long started) {
            this(started, DEFAULT_CONFIRM_WINDOW_MS);
        }

        Confirmation(long started, long windowMs) {
            this.started = started;
            this.windowMs = windowMs > 0 ? windowMs : DEFAULT_CONFIRM_WINDOW_MS;
        }

        void cancel() { done = true; }

        boolean isOpen(long now) {
            return !done && now >= started && now - started < windowMs;
        }

        boolean consume(long now, boolean prompt) {
            if (!prompt || !isOpen(now)) return false;
            done = true;
            return true;
        }
    }

    static boolean twice(CarAction action) {
        return action == CarAction.LI_REMOTE || action == CarAction.LOCK || action == CarAction.TRUNK || action == CarAction.WINDOW_OPEN;
    }

    private static final java.util.regex.Pattern GUEST_OR_UNBOUND_STATUS = java.util.regex.Pattern.compile(
            ".*(未登录|登录已?失效|未选择车辆|无可用车辆|过期|暂无车辆|无车辆|未绑定|当前车辆不支持|车端已关闭数据分享|开启你的蔚来之旅|开启乐道之旅|开启您的爱车之旅|开启您的随车管家|绑定爱车并激活车控|开启您的爱车生活|开始探索红旗之旅).*");

    static boolean isExplicitUnboundName(String name) {
        if (name == null) return false;
        String trimmed = name.trim();
        return trimmed.equals("无车辆")
                || trimmed.equals("暂无车辆")
                || trimmed.equals("选择我的车辆")
                || trimmed.equals("未选择车辆")
                || trimmed.equals("未绑定")
                || trimmed.equals("未绑定车辆")
                || trimmed.equals("请绑定车辆")
                || trimmed.equals("点击绑定")
                || trimmed.equals("未登录")
                || trimmed.equals("请登录")
                || trimmed.equals("点击登录");
    }

    static boolean isBlankOrPlaceholderName(String name) {
        if (name == null) return true;
        String trimmed = name.trim();
        return trimmed.isEmpty() || trimmed.equals("--") || trimmed.equals("—");
    }

    static boolean available(boolean login, boolean car, String name, String status) {
        return available(login, car, name, status, false);
    }

    static boolean available(boolean login, boolean car, String name, String status, boolean hasOwnerEvidence) {
        if (login || !car || isExplicitUnboundName(name)) return false;
        if (isBlankOrPlaceholderName(name) && !hasOwnerEvidence) return false;
        String cleanStatus = status == null ? "" : status;
        return !GUEST_OR_UNBOUND_STATUS.matcher(cleanStatus).matches();
    }

    static WidgetIcons.Match match(CarAction action, String label, WidgetIcons.Match icon, String status) {
        if (action == null) return null;
        if (action == CarAction.FIND) return icon != null && icon.action() == action ? icon : null;
        WidgetIcons.Match unknown = new WidgetIcons.Match(action, "");
        if (icon == null || icon.action() != action) return unknown;
        // 8.28.3 normally leaves widget_text empty. The router still requires a new
        // refresh timestamp and explicit confirmation against this exact target.
        if (status.trim().isEmpty()) return icon;
        ControlDirection observed = null;
        for (String part : status.split("[,，、;；|·\\s]+")) {
            ControlDirection next = null;
            if (action == CarAction.LOCK) {
                next = switch (part) {
                    case "已锁车", "已上锁", "已锁定", "车门已锁", "车锁已锁", "车辆已锁" -> ControlDirection.UNLOCK;
                    case "未锁车", "未上锁", "已解锁", "车门未锁", "车锁已解锁", "车辆未锁" -> ControlDirection.LOCK;
                    default -> null;
                };
            } else if (part.startsWith(label)) {
                next = switch (part.substring(label.length())) {
                    case "已关闭", "关闭", "已关", "未开启" -> ControlDirection.OPEN;
                    case "已开启", "开启", "已开", "已打开", "已微开" -> ControlDirection.CLOSE;
                    default -> null;
                };
            }
            if (next == null) continue;
            if (observed != null && observed != next) return unknown;
            observed = next;
        }
        ControlDirection expected = action == CarAction.LOCK
                ? ControlDirection.forLockState(icon.lockState()) : icon.direction();
        return observed != null && observed == expected ? icon : unknown;
    }
}
