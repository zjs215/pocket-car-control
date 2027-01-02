package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Schema 3 self-contained brand-pack container &amp; declarative widget interpretation DSL.
 *
 * <p>Eliminates Java brand-ID branching for new {@code .brandpack} packages by expressing inline
 * brand icons, perceptual {@code digest16:...} icon fingerprints, supplemental/excluded drawable
 * matching, tolerant telemetry gates ({@code optional_when_controls_ready} / {@code control_only}),
 * conditional multi-powertrain field routing, embedded timestamp extraction, slot container
 * fallbacks, unsupported legacy card hints, and Bluetooth car-audio hints purely in signed JSON.
 */
final class BrandPackDsl {
    static final int MAX_INLINE_ICON_BYTES = 12 * 1024;
    static final String DIGEST16_TOKEN_PREFIX = "digest16:";
    static final String SYNTHETIC_DIGEST_ICON_PREFIX = "__dsl_digest16_";
    static final String SYNTHETIC_NO_REFRESH_VIEW = "__dsl_no_refresh";
    static final String SYNTHETIC_NO_ICON_PREFIX = "__dsl_no_icon_prefix_";
    private static final String RESOURCE_NAME = "[a-zA-Z_][a-zA-Z_0-9]{0,79}";
    private static final Pattern DIGEST16_VALUE_PATTERN =
            Pattern.compile("^[0-9a-f]{64}:[0-9a-f]{16}$");
    private static final Pattern DATA_URI_IMAGE_PREFIX =
            Pattern.compile("^data:(image/(?:webp|png));base64,(.+)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /**
     * Extracts embedded clock or relative time tokens from mixed status+timestamp labels such as
     * {@code "已驻车 14:35前"}, {@code "停车中 12:00更新"}, {@code "已锁车 · 5分钟前"}, {@code "离线 昨天 21:30"}.
     */
    private static final Pattern GENERIC_EMBEDDED_STAMP = Pattern.compile(
            "((?:昨天|yesterday)\\s*(?:(?:凌晨|上午|早上|中午|下午|傍晚|晚上)\\s*)?[0-9]{1,2}:[0-5][0-9](?::[0-5][0-9])?(?:\\s*(?:AM|PM))?"
                    + "|(?:(?:凌晨|上午|早上|中午|下午|傍晚|晚上)\\s*)?[0-9]{1,2}:[0-5][0-9](?::[0-5][0-9])?(?:\\s*(?:AM|PM))?(?=\\s*(?:前|更新|同步|$|[·|\\])）]))"
                    + "|[0-9]{1,4}\\s*(?:分钟前|分钟之前|分钟以前|小时前|小时之前|小时以前|天前|天之前|天以前|天未点火|天未启动|mins?\\s+ago|minutes?\\s+ago|hrs?\\s+ago|hours?\\s+ago|days?\\s+ago)"
                    + "|(?:[0-9]{4}\\s*年\\s*)?[0-9]{1,2}\\s*月\\s*[0-9]{1,2}\\s*日"
                    + "|[0-9]{4}[-/.][0-9]{1,2}[-/.][0-9]{1,2}"
                    + "|刚刚|just\\s+now)",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> KNOWN_TOP_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "schema", "id", "name", "version", "vehicle_type", "packageName", "provider",
            "officialVersion", "officialVersionName", "certificate", "minPhoneVersionCode",
            "icon", "darkIcon", "iconInline", "darkIconInline", "changeNotes",
            "layout", "unsupportedLayouts", "fields", "ownerLayout", "ownerButtons",
            "controls", "periodicRedrawNoise", "companionHints"
    )));

    private static final Set<String> KNOWN_FIELDS_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "vehicleName", "vehicleImage", "login", "noCar", "total", "totalUnit", "totalLabel",
            "electric", "battery", "electricBars", "fuel", "fuelPercent", "fuelTotal",
            "deputyFuel", "fuelBars", "dualPowertrain", "charge", "motion", "time",
            "timePolicy", "contentDescriptionFallback", "periodicRedrawNoise",
            "telemetryPolicy", "defaultStatusLabel", "controlOnlyReadyWhenVisible",
            "controlOnlyBlockedWhenVisible", "conditionalFields", "timeExtractRegex",
            "ignoreTransientCheck"
    )));

    private static final Set<String> KNOWN_CONTROLS_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "profile", "vehicleContainer", "alternateLayout", "refresh", "settings",
            "iconPrefix", "prompt", "slots", "actions", "loading", "timePrecision",
            "foregroundLaunch", "foregroundLaunchActions", "executionMode",
            "officialAppConfirmActions", "confirmOverlay", "doubleTapConfirm",
            "periodicRedrawNoise", "slotFallback", "iconMatching", "excludeIcons"
    )));

    private static final Map<String, List<UnsupportedLayoutRule>> REGISTERED_UNSUPPORTED_LAYOUTS =
            new ConcurrentHashMap<String, List<UnsupportedLayoutRule>>();
    private static final Map<String, List<String>> REGISTERED_CAR_AUDIO_KEYWORDS =
            new ConcurrentHashMap<String, List<String>>();

    private BrandPackDsl() {}

    enum TelemetryPolicy {
        STRICT("strict"),
        OPTIONAL_WHEN_CONTROLS_READY("optional_when_controls_ready"),
        CONTROL_ONLY("control_only");

        final String id;

        TelemetryPolicy(String id) {
            this.id = id;
        }

        boolean allowsMissingEnergyDeclaration() {
            return this == OPTIONAL_WHEN_CONTROLS_READY || this == CONTROL_ONLY;
        }

        static TelemetryPolicy parse(String raw) throws JSONException {
            if (raw == null) throw new JSONException("无效字段 telemetryPolicy");
            String trimmed = raw.trim();
            if (!raw.equals(trimmed)) throw new JSONException("无效字段 telemetryPolicy");
            for (TelemetryPolicy p : values()) {
                if (p.id.equals(trimmed)) return p;
            }
            throw new JSONException("无效字段 telemetryPolicy");
        }
    }

    enum SlotFallback {
        NONE("none"),
        ICON_OR_PROGRESS_PARENT("icon_or_progress_parent"),
        SIBLING_ICON("sibling_icon");

        final String id;

        SlotFallback(String id) {
            this.id = id;
        }

        boolean allowsContainerFallback() {
            return this == ICON_OR_PROGRESS_PARENT;
        }

        boolean allowsSiblingIconLookup() {
            return this == ICON_OR_PROGRESS_PARENT || this == SIBLING_ICON;
        }

        static SlotFallback parse(String raw) throws JSONException {
            if (raw == null) throw new JSONException("无效字段 slotFallback");
            String trimmed = raw.trim();
            if (!raw.equals(trimmed)) throw new JSONException("无效字段 slotFallback");
            for (SlotFallback mode : values()) {
                if (mode.id.equals(trimmed)) return mode;
            }
            throw new JSONException("无效字段 slotFallback");
        }
    }

    static final class InlineIcon {
        private final String mimeType;
        private final String sha256;
        private final int width;
        private final int height;
        private final byte[] data;

        InlineIcon(String mimeType, String sha256, int width, int height, byte[] data) {
            this.mimeType = mimeType;
            this.sha256 = sha256;
            this.width = width;
            this.height = height;
            this.data = data.clone();
        }

        String mimeType() { return mimeType; }
        String sha256() { return sha256; }
        int width() { return width; }
        int height() { return height; }
        byte[] bytes() { return data.clone(); }
        int sizeBytes() { return data.length; }

        String extension() {
            return BrandIcons.extension(mimeType);
        }

        BrandPack.BrandIcon toSyntheticBrandIcon(String brandId, int version, boolean dark) {
            String slug = brandId.toLowerCase(Locale.ROOT);
            String file = (dark ? "icon-dark." : "icon.") + extension();
            return new BrandPack.BrandIcon(slug + "/v" + version + "/" + file, sha256);
        }

        static InlineIcon parse(String rawValue, String fieldName) throws JSONException {
            if (rawValue == null) throw new JSONException("无效字段 " + fieldName);
            String trimmed = rawValue.trim();
            if (trimmed.isEmpty()) throw new JSONException("无效字段 " + fieldName);
            String expectedMime = null;
            String base64Body = trimmed;
            Matcher m = DATA_URI_IMAGE_PREFIX.matcher(trimmed);
            if (m.matches()) {
                expectedMime = m.group(1).toLowerCase(Locale.ROOT);
                base64Body = m.group(2).trim();
            } else if (trimmed.startsWith("data:")) {
                throw new JSONException(fieldName + " 仅支持 image/webp 或 image/png Base64 内联图标");
            }
            String compactB64 = base64Body.replaceAll("\\s+", "");
            if (compactB64.isEmpty()) throw new JSONException("无效字段 " + fieldName);
            final byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(compactB64);
            } catch (IllegalArgumentException badB64) {
                throw new JSONException(fieldName + " Base64 编码无效");
            }
            if (decoded.length == 0) {
                throw new JSONException(fieldName + " 图标内容为空");
            }
            if (decoded.length > MAX_INLINE_ICON_BYTES) {
                throw new JSONException(fieldName + " 内联图标超出 12KB 上限");
            }
            final BrandIcons.ImageInfo info;
            try {
                info = BrandIcons.header(decoded);
            } catch (IOException badImg) {
                throw new JSONException(fieldName + " 图标校验失败：" + badImg.getMessage());
            }
            if (expectedMime != null && !expectedMime.equals(info.mimeType())) {
                throw new JSONException(fieldName + " 声明 MIME 与真实图像格式不一致");
            }
            return new InlineIcon(info.mimeType(), BrandIcons.sha256(decoded), info.width(), info.height(), decoded);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof InlineIcon other)) return false;
            return width == other.width
                    && height == other.height
                    && Objects.equals(mimeType, other.mimeType)
                    && Objects.equals(sha256, other.sha256)
                    && Arrays.equals(data, other.data);
        }

        @Override
        public int hashCode() {
            return Objects.hash(mimeType, sha256, width, height);
        }
    }

    static final class IconMatchingConfig {
        static final IconMatchingConfig DEFAULT = new IconMatchingConfig(false, false, false, 24, 10);

        private final boolean allowRasterAlpha;
        private final boolean ignoreTintColor;
        private final boolean allowDirectionalPair;
        private final int maxAlphaDistance;
        private final int maxDhashDistance;

        IconMatchingConfig(boolean allowRasterAlpha,
                           boolean ignoreTintColor,
                           boolean allowDirectionalPair,
                           int maxAlphaDistance,
                           int maxDhashDistance) {
            this.allowRasterAlpha = allowRasterAlpha;
            this.ignoreTintColor = ignoreTintColor;
            this.allowDirectionalPair = allowDirectionalPair;
            this.maxAlphaDistance = maxAlphaDistance;
            this.maxDhashDistance = maxDhashDistance;
        }

        boolean allowRasterAlpha() { return allowRasterAlpha || ignoreTintColor; }
        boolean ignoreTintColor() { return ignoreTintColor; }
        boolean allowDirectionalPair() { return allowDirectionalPair; }
        int maxAlphaDistance() { return maxAlphaDistance; }
        int maxDhashDistance() { return maxDhashDistance; }

        static IconMatchingConfig parse(JSONObject obj) throws JSONException {
            if (obj == null) return DEFAULT;
            boolean rasterAlpha = strictOptBoolean(obj, "allowRasterAlpha", false);
            boolean ignoreTint = strictOptBoolean(obj, "ignoreTintColor", false);
            boolean dirPair = strictOptBoolean(obj, "allowDirectionalPair", false);
            int maxAlpha = obj.has("maxAlphaDistance") ? obj.getInt("maxAlphaDistance") : 24;
            int maxDhash = obj.has("maxDhashDistance") ? obj.getInt("maxDhashDistance") : 10;
            if (maxAlpha < 0 || maxAlpha > 64 || maxDhash < 0 || maxDhash > 32) {
                throw new JSONException("无效的 iconMatching 距离阈值");
            }
            return new IconMatchingConfig(rasterAlpha, ignoreTint, dirPair, maxAlpha, maxDhash);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof IconMatchingConfig other)) return false;
            return allowRasterAlpha == other.allowRasterAlpha
                    && ignoreTintColor == other.ignoreTintColor
                    && allowDirectionalPair == other.allowDirectionalPair
                    && maxAlphaDistance == other.maxAlphaDistance
                    && maxDhashDistance == other.maxDhashDistance;
        }

        @Override
        public int hashCode() {
            return Objects.hash(allowRasterAlpha, ignoreTintColor, allowDirectionalPair,
                    maxAlphaDistance, maxDhashDistance);
        }
    }

    static final class SupplementalIconRule {
        private final WidgetIcons.Match match;
        private final List<String> icons;
        private final List<String> excludeIcons;
        private final double maxL1;
        private final double minGap;

        SupplementalIconRule(WidgetIcons.Match match,
                             List<String> icons,
                             List<String> excludeIcons,
                             double maxL1,
                             double minGap) {
            this.match = match;
            this.icons = Collections.unmodifiableList(new ArrayList<String>(icons));
            this.excludeIcons = Collections.unmodifiableList(new ArrayList<String>(excludeIcons));
            this.maxL1 = maxL1;
            this.minGap = minGap;
        }

        WidgetIcons.Match match() { return match; }
        List<String> icons() { return icons; }
        List<String> excludeIcons() { return excludeIcons; }
        double maxL1() { return maxL1; }
        double minGap() { return minGap; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SupplementalIconRule other)) return false;
            return Double.compare(maxL1, other.maxL1) == 0
                    && Double.compare(minGap, other.minGap) == 0
                    && Objects.equals(match, other.match)
                    && Objects.equals(match == null ? "" : match.variantLabel(),
                            other.match == null ? "" : other.match.variantLabel())
                    && Objects.equals(icons, other.icons)
                    && Objects.equals(excludeIcons, other.excludeIcons);
        }

        @Override
        public int hashCode() {
            return Objects.hash(match, icons, excludeIcons, maxL1, minGap);
        }
    }

    static final class ConditionalFieldRule {
        enum Target {
            TOTAL("total"),
            ELECTRIC("electric"),
            FUEL("fuel"),
            BATTERY("battery"),
            FUEL_PERCENT("fuelPercent");

            final String id;

            Target(String id) {
                this.id = id;
            }

            boolean isPercentTarget() {
                return this == BATTERY || this == FUEL_PERCENT;
            }

            static Target parse(String raw) throws JSONException {
                if (raw == null) throw new JSONException("无效的 conditionalFields.target");
                String t = raw.trim();
                for (Target item : values()) {
                    if (item.id.equals(t)) return item;
                }
                throw new JSONException("无效的 conditionalFields.target: " + raw);
            }
        }

        private final Target target;
        private final String source;
        private final String unitField;
        private final String labelField;
        private final List<String> progressBars;
        private final List<String> whenVisible;
        private final List<String> whenAnyVisible;
        private final List<String> whenGone;
        private final List<String> whenUnitIn;
        private final List<String> whenLabelContains;
        private final Target clearTarget;

        ConditionalFieldRule(Target target,
                             String source,
                             String unitField,
                             String labelField,
                             List<String> progressBars,
                             List<String> whenVisible,
                             List<String> whenAnyVisible,
                             List<String> whenGone,
                             List<String> whenUnitIn,
                             List<String> whenLabelContains,
                             Target clearTarget) {
            this.target = target;
            this.source = source;
            this.unitField = unitField;
            this.labelField = labelField;
            this.progressBars = Collections.unmodifiableList(new ArrayList<String>(progressBars));
            this.whenVisible = Collections.unmodifiableList(new ArrayList<String>(whenVisible));
            this.whenAnyVisible = Collections.unmodifiableList(new ArrayList<String>(whenAnyVisible));
            this.whenGone = Collections.unmodifiableList(new ArrayList<String>(whenGone));
            this.whenUnitIn = Collections.unmodifiableList(new ArrayList<String>(whenUnitIn));
            this.whenLabelContains = Collections.unmodifiableList(new ArrayList<String>(whenLabelContains));
            this.clearTarget = clearTarget;
        }

        Target target() { return target; }
        String source() { return source; }
        String unitField() { return unitField; }
        String labelField() { return labelField; }
        List<String> progressBars() { return progressBars; }
        Target clearTarget() { return clearTarget; }

        boolean matchesCondition(Function<String, String> text, Predicate<String> visible) {
            for (int i = 0; i < whenVisible.size(); i++) {
                if (!visible.test(whenVisible.get(i))) return false;
            }
            if (!whenAnyVisible.isEmpty()) {
                boolean any = false;
                for (int i = 0; i < whenAnyVisible.size(); i++) {
                    if (visible.test(whenAnyVisible.get(i))) {
                        any = true;
                        break;
                    }
                }
                if (!any) return false;
            }
            for (int i = 0; i < whenGone.size(); i++) {
                if (visible.test(whenGone.get(i))) return false;
            }
            if (!whenUnitIn.isEmpty()) {
                String rawUnit = !unitField.isEmpty()
                        ? safeText(text, unitField)
                        : (!source.isEmpty() ? safeText(text, source) : "");
                String normUnit = rawUnit.trim().toLowerCase(Locale.ROOT);
                boolean matchedUnit = false;
                for (int i = 0; i < whenUnitIn.size(); i++) {
                    String expected = whenUnitIn.get(i).toLowerCase(Locale.ROOT);
                    if (normUnit.equals(expected) || (!unitField.isEmpty() ? false : normUnit.endsWith(expected))) {
                        matchedUnit = true;
                        break;
                    }
                }
                if (!matchedUnit) return false;
            }
            if (!whenLabelContains.isEmpty()) {
                String rawLabel = !labelField.isEmpty() ? safeText(text, labelField) : "";
                boolean matchedLabel = false;
                for (int i = 0; i < whenLabelContains.size(); i++) {
                    if (rawLabel.contains(whenLabelContains.get(i))) {
                        matchedLabel = true;
                        break;
                    }
                }
                if (!matchedLabel) return false;
            }
            return true;
        }

        static ConditionalFieldRule parse(JSONObject obj, boolean isTwoWheel, boolean pureFuelTwoWheel,
                                          boolean dualPowertrain) throws JSONException {
            Target target = Target.parse(obj.getString("target"));
            if (isTwoWheel && !pureFuelTwoWheel && !dualPowertrain
                    && (target == Target.FUEL || target == Target.FUEL_PERCENT)) {
                throw new JSONException("两轮电动车适配包不支持燃油 conditionalFields");
            }
            String source = obj.has("source") ? BrandPack.resource(obj, "source") : "";
            String unitField = obj.has("unitField") ? BrandPack.resource(obj, "unitField") : "";
            String labelField = obj.has("labelField") ? BrandPack.resource(obj, "labelField") : "";
            List<String> progressBars = obj.has("progressBars") ? parseResourceList(obj, "progressBars", 8) : Collections.<String>emptyList();
            if (source.isEmpty() && progressBars.isEmpty()) {
                throw new JSONException("conditionalFields 需声明 source 或 progressBars");
            }
            if (!progressBars.isEmpty() && !target.isPercentTarget()) {
                throw new JSONException("progressBars 仅能路由至百分比目标字段");
            }
            List<String> whenVisible = obj.has("whenVisible") ? parseResourceList(obj, "whenVisible", 8) : Collections.<String>emptyList();
            List<String> whenAnyVisible = obj.has("whenAnyVisible") ? parseResourceList(obj, "whenAnyVisible", 8) : Collections.<String>emptyList();
            List<String> whenGone = obj.has("whenGone") ? parseResourceList(obj, "whenGone", 8) : Collections.<String>emptyList();
            List<String> whenUnitIn = obj.has("whenUnitIn") ? parseShortTokens(obj, "whenUnitIn", 8, 12) : Collections.<String>emptyList();
            List<String> whenLabelContains = obj.has("whenLabelContains")
                    ? parseShortTokens(obj, "whenLabelContains", 8, 24)
                    : Collections.<String>emptyList();
            if (!whenLabelContains.isEmpty() && labelField.isEmpty()) {
                throw new JSONException("whenLabelContains 需配合 labelField 使用");
            }
            Target clearTarget = obj.has("clearTarget") && !obj.isNull("clearTarget")
                    ? Target.parse(obj.getString("clearTarget"))
                    : null;
            return new ConditionalFieldRule(target, source, unitField, labelField, progressBars,
                    whenVisible, whenAnyVisible, whenGone, whenUnitIn, whenLabelContains, clearTarget);
        }

        private static String safeText(Function<String, String> text, String key) {
            String v = text.apply(key);
            return v == null ? "" : v;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ConditionalFieldRule other)) return false;
            return target == other.target
                    && Objects.equals(source, other.source)
                    && Objects.equals(unitField, other.unitField)
                    && Objects.equals(labelField, other.labelField)
                    && Objects.equals(progressBars, other.progressBars)
                    && Objects.equals(whenVisible, other.whenVisible)
                    && Objects.equals(whenAnyVisible, other.whenAnyVisible)
                    && Objects.equals(whenGone, other.whenGone)
                    && Objects.equals(whenUnitIn, other.whenUnitIn)
                    && Objects.equals(whenLabelContains, other.whenLabelContains)
                    && clearTarget == other.clearTarget;
        }

        @Override
        public int hashCode() {
            return Objects.hash(target, source, unitField, labelField, progressBars,
                    whenVisible, whenAnyVisible, whenGone, whenUnitIn, whenLabelContains, clearTarget);
        }
    }

    static final class UnsupportedLayoutRule {
        private final String exactLayout;
        private final String layoutPrefix;
        private final String layoutSuffix;
        private final String status;
        private final String hint;

        UnsupportedLayoutRule(String exactLayout,
                              String layoutPrefix,
                              String layoutSuffix,
                              String status,
                              String hint) {
            this.exactLayout = exactLayout;
            this.layoutPrefix = layoutPrefix;
            this.layoutSuffix = layoutSuffix;
            this.status = status;
            this.hint = hint;
        }

        String exactLayout() { return exactLayout; }
        String layoutPrefix() { return layoutPrefix; }
        String layoutSuffix() { return layoutSuffix; }
        String status() { return status; }
        String hint() { return hint; }

        boolean matches(String candidate) {
            if (candidate == null || candidate.isEmpty()) return false;
            if (!exactLayout.isEmpty() && !exactLayout.equals(candidate)) return false;
            if (!layoutPrefix.isEmpty() && !candidate.startsWith(layoutPrefix)) return false;
            if (!layoutSuffix.isEmpty() && !candidate.endsWith(layoutSuffix)) return false;
            return !exactLayout.isEmpty() || !layoutPrefix.isEmpty() || !layoutSuffix.isEmpty();
        }

        static UnsupportedLayoutRule parse(JSONObject obj) throws JSONException {
            String exact = obj.has("layout") ? BrandPack.resource(obj, "layout") : "";
            String prefix = obj.has("layoutPrefix") ? BrandPack.field(obj, "layoutPrefix", "[a-zA-Z_][a-zA-Z_0-9]{0,63}") : "";
            String suffix = obj.has("layoutSuffix") ? BrandPack.field(obj, "layoutSuffix", "[a-zA-Z_0-9]{1,63}") : "";
            if (exact.isEmpty() && prefix.isEmpty() && suffix.isEmpty()) {
                throw new JSONException("unsupportedLayouts 需至少声明 layout、layoutPrefix 或 layoutSuffix");
            }
            String status = BrandPack.field(obj, "status", "[^\\p{C}]{1,80}");
            String hint = BrandPack.field(obj, "hint", "[^\\p{C}]{1,180}");
            return new UnsupportedLayoutRule(exact, prefix, suffix, status, hint);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof UnsupportedLayoutRule other)) return false;
            return Objects.equals(exactLayout, other.exactLayout)
                    && Objects.equals(layoutPrefix, other.layoutPrefix)
                    && Objects.equals(layoutSuffix, other.layoutSuffix)
                    && Objects.equals(status, other.status)
                    && Objects.equals(hint, other.hint);
        }

        @Override
        public int hashCode() {
            return Objects.hash(exactLayout, layoutPrefix, layoutSuffix, status, hint);
        }
    }

    static final class PreprocessedControls {
        final JSONObject sanitizedControlsJson;
        final SlotFallback slotFallback;
        final IconMatchingConfig iconMatching;
        final Map<String, WidgetIcons.Match> digest16Table;
        final List<SupplementalIconRule> supplementalRules;
        final List<String> globalExcludeIcons;

        PreprocessedControls(JSONObject sanitizedControlsJson,
                             SlotFallback slotFallback,
                             IconMatchingConfig iconMatching,
                             Map<String, WidgetIcons.Match> digest16Table,
                             List<SupplementalIconRule> supplementalRules,
                             List<String> globalExcludeIcons) {
            this.sanitizedControlsJson = sanitizedControlsJson;
            this.slotFallback = slotFallback;
            this.iconMatching = iconMatching;
            this.digest16Table = Collections.unmodifiableMap(new LinkedHashMap<String, WidgetIcons.Match>(digest16Table));
            this.supplementalRules = Collections.unmodifiableList(new ArrayList<SupplementalIconRule>(supplementalRules));
            this.globalExcludeIcons = Collections.unmodifiableList(new ArrayList<String>(globalExcludeIcons));
        }
    }

    static final class Spec {
        static final Spec DEFAULT_SCHEMA1 = new Spec(
                1, null, null, TelemetryPolicy.STRICT, "",
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<ConditionalFieldRule>emptyList(), "", null, false,
                SlotFallback.NONE, IconMatchingConfig.DEFAULT,
                Collections.<String, WidgetIcons.Match>emptyMap(),
                Collections.<SupplementalIconRule>emptyList(),
                Collections.<String>emptyList(),
                Collections.<UnsupportedLayoutRule>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList());

        private final int schema;
        private final InlineIcon inlineIcon;
        private final InlineIcon inlineDarkIcon;
        private final TelemetryPolicy telemetryPolicy;
        private final String defaultStatusLabel;
        private final List<String> controlOnlyReadyWhenVisible;
        private final List<String> controlOnlyBlockedWhenVisible;
        private final List<ConditionalFieldRule> conditionalFields;
        private final String timeExtractRegex;
        private final Pattern timeExtractPattern;
        private final boolean ignoreTransientCheck;
        private final SlotFallback slotFallback;
        private final IconMatchingConfig iconMatching;
        private final Map<String, WidgetIcons.Match> digest16Table;
        private final List<SupplementalIconRule> supplementalRules;
        private final List<String> globalExcludeIcons;
        private final List<UnsupportedLayoutRule> unsupportedLayouts;
        private final List<String> carAudioKeywords;
        private final List<String> unknownFields;

        Spec(int schema,
             InlineIcon inlineIcon,
             InlineIcon inlineDarkIcon,
             TelemetryPolicy telemetryPolicy,
             String defaultStatusLabel,
             List<String> controlOnlyReadyWhenVisible,
             List<String> controlOnlyBlockedWhenVisible,
             List<ConditionalFieldRule> conditionalFields,
             String timeExtractRegex,
             Pattern timeExtractPattern,
             boolean ignoreTransientCheck,
             SlotFallback slotFallback,
             IconMatchingConfig iconMatching,
             Map<String, WidgetIcons.Match> digest16Table,
             List<SupplementalIconRule> supplementalRules,
             List<String> globalExcludeIcons,
             List<UnsupportedLayoutRule> unsupportedLayouts,
             List<String> carAudioKeywords,
             List<String> unknownFields) {
            this.schema = schema;
            this.inlineIcon = inlineIcon;
            this.inlineDarkIcon = inlineDarkIcon;
            this.telemetryPolicy = telemetryPolicy == null ? TelemetryPolicy.STRICT : telemetryPolicy;
            this.defaultStatusLabel = defaultStatusLabel == null ? "" : defaultStatusLabel;
            this.controlOnlyReadyWhenVisible = Collections.unmodifiableList(new ArrayList<String>(controlOnlyReadyWhenVisible));
            this.controlOnlyBlockedWhenVisible = Collections.unmodifiableList(new ArrayList<String>(controlOnlyBlockedWhenVisible));
            this.conditionalFields = Collections.unmodifiableList(new ArrayList<ConditionalFieldRule>(conditionalFields));
            this.timeExtractRegex = timeExtractRegex == null ? "" : timeExtractRegex;
            this.timeExtractPattern = timeExtractPattern;
            this.ignoreTransientCheck = ignoreTransientCheck;
            this.slotFallback = slotFallback == null ? SlotFallback.NONE : slotFallback;
            this.iconMatching = iconMatching == null ? IconMatchingConfig.DEFAULT : iconMatching;
            this.digest16Table = Collections.unmodifiableMap(new LinkedHashMap<String, WidgetIcons.Match>(digest16Table));
            this.supplementalRules = Collections.unmodifiableList(new ArrayList<SupplementalIconRule>(supplementalRules));
            this.globalExcludeIcons = Collections.unmodifiableList(new ArrayList<String>(globalExcludeIcons));
            this.unsupportedLayouts = Collections.unmodifiableList(new ArrayList<UnsupportedLayoutRule>(unsupportedLayouts));
            this.carAudioKeywords = Collections.unmodifiableList(new ArrayList<String>(carAudioKeywords));
            this.unknownFields = Collections.unmodifiableList(new ArrayList<String>(unknownFields));
        }

        int schema() { return schema; }
        InlineIcon inlineIcon() { return inlineIcon; }
        InlineIcon inlineDarkIcon() { return inlineDarkIcon; }
        TelemetryPolicy telemetryPolicy() { return telemetryPolicy; }
        String defaultStatusLabel() { return defaultStatusLabel; }
        List<String> controlOnlyReadyWhenVisible() { return controlOnlyReadyWhenVisible; }
        List<String> controlOnlyBlockedWhenVisible() { return controlOnlyBlockedWhenVisible; }
        List<ConditionalFieldRule> conditionalFields() { return conditionalFields; }
        String timeExtractRegex() { return timeExtractRegex; }
        Pattern timeExtractPattern() { return timeExtractPattern; }
        boolean ignoreTransientCheck() { return ignoreTransientCheck; }
        SlotFallback slotFallback() { return slotFallback; }
        IconMatchingConfig iconMatching() { return iconMatching; }
        Map<String, WidgetIcons.Match> digest16Table() { return digest16Table; }
        List<SupplementalIconRule> supplementalRules() { return supplementalRules; }
        List<String> globalExcludeIcons() { return globalExcludeIcons; }
        List<UnsupportedLayoutRule> unsupportedLayouts() { return unsupportedLayouts; }
        List<String> carAudioKeywords() { return carAudioKeywords; }
        List<String> unknownFields() { return unknownFields; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Spec other)) return false;
            return schema == other.schema
                    && ignoreTransientCheck == other.ignoreTransientCheck
                    && telemetryPolicy == other.telemetryPolicy
                    && slotFallback == other.slotFallback
                    && Objects.equals(inlineIcon, other.inlineIcon)
                    && Objects.equals(inlineDarkIcon, other.inlineDarkIcon)
                    && Objects.equals(defaultStatusLabel, other.defaultStatusLabel)
                    && Objects.equals(controlOnlyReadyWhenVisible, other.controlOnlyReadyWhenVisible)
                    && Objects.equals(controlOnlyBlockedWhenVisible, other.controlOnlyBlockedWhenVisible)
                    && Objects.equals(conditionalFields, other.conditionalFields)
                    && Objects.equals(timeExtractRegex, other.timeExtractRegex)
                    && Objects.equals(iconMatching, other.iconMatching)
                    && Objects.equals(digest16Table, other.digest16Table)
                    && Objects.equals(supplementalRules, other.supplementalRules)
                    && Objects.equals(globalExcludeIcons, other.globalExcludeIcons)
                    && Objects.equals(unsupportedLayouts, other.unsupportedLayouts)
                    && Objects.equals(carAudioKeywords, other.carAudioKeywords)
                    && Objects.equals(unknownFields, other.unknownFields);
        }

        @Override
        public int hashCode() {
            return Objects.hash(schema, inlineIcon, inlineDarkIcon, telemetryPolicy, defaultStatusLabel,
                    conditionalFields, timeExtractRegex, ignoreTransientCheck, slotFallback,
                    iconMatching, digest16Table, supplementalRules, globalExcludeIcons,
                    unsupportedLayouts, carAudioKeywords);
        }
    }

    static boolean isSyntheticDigestToken(String iconName) {
        return iconName != null && iconName.startsWith(SYNTHETIC_DIGEST_ICON_PREFIX);
    }

    static PreprocessedControls preprocessControls(JSONObject rawControls, VehicleType vehicleType, int schema)
            throws JSONException {
        if (rawControls == null) {
            return new PreprocessedControls(
                    null, SlotFallback.NONE, IconMatchingConfig.DEFAULT,
                    Collections.<String, WidgetIcons.Match>emptyMap(),
                    Collections.<SupplementalIconRule>emptyList(),
                    Collections.<String>emptyList());
        }
        JSONObject clone = new JSONObject(rawControls.toString());
        SlotFallback slotFallback = clone.has("slotFallback") && !clone.isNull("slotFallback")
                ? SlotFallback.parse(clone.getString("slotFallback"))
                : SlotFallback.NONE;
        IconMatchingConfig iconMatching = clone.has("iconMatching") && !clone.isNull("iconMatching")
                ? IconMatchingConfig.parse(clone.getJSONObject("iconMatching"))
                : IconMatchingConfig.DEFAULT;
        List<String> globalExcludes = clone.has("excludeIcons") && !clone.isNull("excludeIcons")
                ? parseResourceList(clone, "excludeIcons", 24)
                : Collections.<String>emptyList();

        Map<String, WidgetIcons.Match> digestTable = new LinkedHashMap<String, WidgetIcons.Match>();
        List<SupplementalIconRule> supplementalRules = new ArrayList<SupplementalIconRule>();

        if (schema >= 3 && "icon_buttons".equals(clone.optString("profile", ""))) {
            if (!clone.has("refresh") || clone.isNull("refresh") || "".equals(clone.opt("refresh"))) {
                clone.put("refresh", SYNTHETIC_NO_REFRESH_VIEW);
            }
            if (!clone.has("iconPrefix") || clone.isNull("iconPrefix") || "".equals(clone.opt("iconPrefix"))) {
                clone.put("iconPrefix", SYNTHETIC_NO_ICON_PREFIX);
            }
        }
        if (clone.has("actions") && "icon_buttons".equals(clone.optString("profile", ""))) {
            JSONArray actions = clone.getJSONArray("actions");
            int syntheticIdx = 0;
            String[] dirKeys = new String[]{"unlock", "lock", "open", "close", "tap"};
            for (int i = 0; i < actions.length(); i++) {
                JSONObject actionObj = actions.getJSONObject(i);
                String rawActId = actionObj.getString("id");
                CarAction action = CarAction.fromBrandPackActionId(rawActId, vehicleType);
                if (action == null) {
                    throw new JSONException("无效或重复的车控动作");
                }
                List<String> actionExcludes = actionObj.has("excludeIcons") && !actionObj.isNull("excludeIcons")
                        ? parseResourceList(actionObj, "excludeIcons", 24)
                        : globalExcludes;
                double maxL1 = actionObj.has("supplementalMaxL1") ? actionObj.getDouble("supplementalMaxL1") : 2.8;
                double minGap = actionObj.has("supplementalMinGap") ? actionObj.getDouble("supplementalMinGap") : 2.0;
                if (maxL1 <= 0.0 || maxL1 > 8.0 || minGap < 0.5 || minGap > 10.0) {
                    throw new JSONException("无效的补充图标 L1 阈值");
                }

                boolean multiFind = action == CarAction.FIND && !actionObj.has("direction")
                        && hasMultipleFindVariantsInAction(actionObj);

                for (int k = 0; k < dirKeys.length; k++) {
                    String dirKey = dirKeys[k];
                    if (actionObj.has(dirKey) && (actionObj.get(dirKey) instanceof JSONArray)) {
                        JSONArray arr = actionObj.getJSONArray(dirKey);
                        JSONArray sanitizedArr = new JSONArray();
                        for (int j = 0; j < arr.length(); j++) {
                            String item = arr.getString(j);
                            if (item != null && item.startsWith(DIGEST16_TOKEN_PREFIX)) {
                                String rawDigest = item.substring(DIGEST16_TOKEN_PREFIX.length());
                                if (!DIGEST16_VALUE_PATTERN.matcher(rawDigest).matches()) {
                                    throw new JSONException("无效的位图摘要指纹: " + item);
                                }
                                WidgetIcons.Match targetMatch = buildActionMatch(actionObj, action, dirKey, item, multiFind);
                                if (digestTable.put(rawDigest, targetMatch) != null) {
                                    throw new JSONException("重复的位图摘要指纹: " + item);
                                }
                                sanitizedArr.put(SYNTHETIC_DIGEST_ICON_PREFIX + (syntheticIdx++));
                            } else {
                                sanitizedArr.put(item);
                            }
                        }
                        actionObj.put(dirKey, sanitizedArr);
                    }

                    String suppKey = dirKey + "Supplemental";
                    if (actionObj.has(suppKey) && !actionObj.isNull(suppKey)) {
                        List<String> suppIcons = parseResourceList(actionObj, suppKey, 16);
                        if (suppIcons.isEmpty()) throw new JSONException("无效字段 " + suppKey);
                        WidgetIcons.Match targetMatch = buildActionMatch(actionObj, action, dirKey, suppIcons.get(0), multiFind);
                        supplementalRules.add(new SupplementalIconRule(
                                targetMatch, suppIcons, actionExcludes, maxL1, minGap));
                    }
                }

                if (actionObj.has("supplementalIcons") && !actionObj.isNull("supplementalIcons")) {
                    List<String> suppIcons = parseResourceList(actionObj, "supplementalIcons", 16);
                    if (suppIcons.isEmpty()) throw new JSONException("无效字段 supplementalIcons");
                    String defaultDirKey = action == CarAction.LOCK
                            ? (actionObj.has("unlock") && !actionObj.has("lock") ? "unlock"
                                    : (actionObj.has("lock") && !actionObj.has("unlock") ? "lock" : "tap"))
                            : (actionObj.has("close") && !actionObj.has("open") ? "close"
                                    : (actionObj.has("open") && !actionObj.has("close") ? "open" : "tap"));
                    WidgetIcons.Match targetMatch = buildActionMatch(
                            actionObj, action, defaultDirKey, suppIcons.get(0), false);
                    supplementalRules.add(new SupplementalIconRule(
                            targetMatch, suppIcons, actionExcludes, maxL1, minGap));
                }
            }
        }
        return new PreprocessedControls(
                clone, slotFallback, iconMatching, digestTable, supplementalRules, globalExcludes);
    }

    private static boolean hasMultipleFindVariantsInAction(JSONObject entry) throws JSONException {
        Set<String> specific = new HashSet<String>();
        if (entry.has("tap") && (entry.get("tap") instanceof JSONArray)) {
            JSONArray arr = entry.getJSONArray("tap");
            for (int i = 0; i < arr.length(); i++) {
                String token = arr.getString(i);
                if (token.startsWith(DIGEST16_TOKEN_PREFIX)) continue;
                String v = LiAuto.Profile.inferFindVariantLabel(token);
                if (!v.isEmpty() && !"寻车".equals(v)) specific.add(v);
            }
        }
        if (entry.has("tapLabels") && (entry.get("tapLabels") instanceof JSONArray)) {
            JSONArray arr = entry.getJSONArray("tapLabels");
            for (int i = 0; i < arr.length(); i++) {
                String v = LiAuto.Profile.inferFindVariantLabel(arr.getString(i));
                if (!v.isEmpty() && !"寻车".equals(v)) specific.add(v);
            }
        }
        return specific.size() >= 2;
    }

    private static WidgetIcons.Match buildActionMatch(JSONObject actionObj,
                                                      CarAction action,
                                                      String dirKey,
                                                      String token,
                                                      boolean multiFind) throws JSONException {
        if ("unlock".equals(dirKey)) {
            return new WidgetIcons.Match(action, WidgetTree.LOCKED, ControlDirection.UNLOCK);
        }
        if ("lock".equals(dirKey)) {
            return new WidgetIcons.Match(action, WidgetTree.UNLOCKED, ControlDirection.LOCK);
        }
        if ("open".equals(dirKey)) {
            return new WidgetIcons.Match(action, "", ControlDirection.OPEN);
        }
        if ("close".equals(dirKey)) {
            return new WidgetIcons.Match(action, "", ControlDirection.CLOSE);
        }
        ControlDirection explicitDir = null;
        if (actionObj.has("direction") && !actionObj.isNull("direction")) {
            explicitDir = ControlDirection.fromId(BrandPack.field(actionObj, "direction", "[a-z_]+"));
        }
        String variant = "";
        if (multiFind && token != null && !token.startsWith(DIGEST16_TOKEN_PREFIX)) {
            String inferred = LiAuto.Profile.inferFindVariantLabel(token);
            if (!inferred.isEmpty() && !"寻车".equals(inferred)) {
                variant = inferred;
            }
        }
        return new WidgetIcons.Match(action, "", explicitDir, variant);
    }

    static Spec parseSpec(JSONObject root,
                          int schema,
                          InlineIcon inlineIcon,
                          InlineIcon inlineDarkIcon,
                          JSONObject fields,
                          PreprocessedControls preControls,
                          boolean isTwoWheel,
                          boolean pureFuelTwoWheel,
                          boolean dualPowertrain) throws JSONException {
        TelemetryPolicy telemetryPolicy = fields.has("telemetryPolicy") && !fields.isNull("telemetryPolicy")
                ? TelemetryPolicy.parse(fields.getString("telemetryPolicy"))
                : TelemetryPolicy.STRICT;
        String defaultStatusLabel = fields.has("defaultStatusLabel") && !fields.isNull("defaultStatusLabel")
                ? BrandPack.field(fields, "defaultStatusLabel", "[^\\p{C}]{1,40}")
                : "";
        List<String> readyWhenVisible = fields.has("controlOnlyReadyWhenVisible")
                ? parseResourceList(fields, "controlOnlyReadyWhenVisible", 12)
                : Collections.<String>emptyList();
        List<String> blockedWhenVisible = fields.has("controlOnlyBlockedWhenVisible")
                ? parseResourceList(fields, "controlOnlyBlockedWhenVisible", 12)
                : Collections.<String>emptyList();

        List<ConditionalFieldRule> conditionalRules = new ArrayList<ConditionalFieldRule>();
        if (fields.has("conditionalFields") && !fields.isNull("conditionalFields")) {
            JSONArray condArr = fields.getJSONArray("conditionalFields");
            if (condArr.length() > 16) {
                throw new JSONException("conditionalFields 规则数量超出上限");
            }
            for (int i = 0; i < condArr.length(); i++) {
                conditionalRules.add(ConditionalFieldRule.parse(
                        condArr.getJSONObject(i), isTwoWheel, pureFuelTwoWheel, dualPowertrain));
            }
        }

        String timeExtractRegex = "";
        Pattern timeExtractPattern = null;
        if (fields.has("timeExtractRegex") && !fields.isNull("timeExtractRegex")) {
            timeExtractRegex = BrandPack.field(fields, "timeExtractRegex", "[^\\p{C}]{1,120}");
            try {
                timeExtractPattern = Pattern.compile(timeExtractRegex);
            } catch (PatternSyntaxException invalidRegex) {
                throw new JSONException("无效的 timeExtractRegex 正则表达式");
            }
        }

        boolean ignoreTransientCheck = strictOptBoolean(fields, "ignoreTransientCheck", false);

        List<UnsupportedLayoutRule> unsupportedLayouts = new ArrayList<UnsupportedLayoutRule>();
        if (root.has("unsupportedLayouts") && !root.isNull("unsupportedLayouts")) {
            JSONArray ulArr = root.getJSONArray("unsupportedLayouts");
            if (ulArr.length() > 12) {
                throw new JSONException("unsupportedLayouts 数量超出上限");
            }
            for (int i = 0; i < ulArr.length(); i++) {
                unsupportedLayouts.add(UnsupportedLayoutRule.parse(ulArr.getJSONObject(i)));
            }
        }

        List<String> carAudioKeywords = new ArrayList<String>();
        if (root.has("companionHints") && !root.isNull("companionHints")) {
            JSONObject hints = root.getJSONObject("companionHints");
            if (hints.has("carAudioKeywords") && !hints.isNull("carAudioKeywords")) {
                List<String> rawKeywords = parseShortTokens(hints, "carAudioKeywords", 16, 32);
                for (int i = 0; i < rawKeywords.size(); i++) {
                    String kw = rawKeywords.get(i).trim();
                    if (kw.length() < 2) {
                        throw new JSONException("carAudioKeywords 关键字长度至少为 2");
                    }
                    String upper = kw.toUpperCase(Locale.ROOT);
                    if (!carAudioKeywords.contains(upper)) {
                        carAudioKeywords.add(upper);
                    }
                }
            }
        }

        List<String> unknownFields = schema >= 3
                ? collectUnknownFields(root, fields, root.optJSONObject("controls"))
                : Collections.<String>emptyList();

        return new Spec(
                schema,
                inlineIcon,
                inlineDarkIcon,
                telemetryPolicy,
                defaultStatusLabel,
                readyWhenVisible,
                blockedWhenVisible,
                conditionalRules,
                timeExtractRegex,
                timeExtractPattern,
                ignoreTransientCheck,
                preControls.slotFallback,
                preControls.iconMatching,
                preControls.digest16Table,
                preControls.supplementalRules,
                preControls.globalExcludeIcons,
                unsupportedLayouts,
                carAudioKeywords,
                unknownFields);
    }

    private static List<String> collectUnknownFields(JSONObject root, JSONObject fields, JSONObject controls) {
        Set<String> unknown = new LinkedHashSet<String>();
        if (root != null) {
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!KNOWN_TOP_KEYS.contains(k)) unknown.add(k);
            }
        }
        if (fields != null) {
            for (Iterator<String> it = fields.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!KNOWN_FIELDS_KEYS.contains(k)) unknown.add("fields." + k);
            }
        }
        if (controls != null) {
            for (Iterator<String> it = controls.keys(); it.hasNext(); ) {
                String k = it.next();
                if (!KNOWN_CONTROLS_KEYS.contains(k)) unknown.add("controls." + k);
            }
        }
        return new ArrayList<String>(unknown);
    }

    static String extractTimestampSubstring(String rawLabel, Pattern customPattern) {
        if (rawLabel == null) return "";
        String trimmed = rawLabel.trim();
        if (trimmed.isEmpty()) return "";
        if (customPattern != null) {
            Matcher custom = customPattern.matcher(trimmed);
            if (custom.find()) {
                String extracted = custom.groupCount() >= 1 && custom.group(1) != null
                        ? custom.group(1)
                        : custom.group(0);
                if (extracted != null && !extracted.trim().isEmpty()) {
                    return extracted.trim();
                }
            }
        }
        String normalized = BrandPack.normalizeTraditionalTimeText(trimmed);
        if (WidgetTree.isTimeLoadingText(normalized) || WidgetTree.isTransientTimeTipText(normalized)) {
            return "";
        }
        Matcher generic = GENERIC_EMBEDDED_STAMP.matcher(normalized);
        if (generic.find()) {
            String candidate = generic.group(1).trim();
            if (!"05-12 12:45".equals(candidate) && !"03-15 12:00".equals(candidate)) {
                return candidate;
            }
        }
        return "";
    }

    static void registerBrandSpec(String brandId, Spec spec) {
        if (brandId == null || brandId.isEmpty() || spec == null) return;
        if (spec.unsupportedLayouts().isEmpty()) {
            REGISTERED_UNSUPPORTED_LAYOUTS.remove(brandId);
        } else {
            REGISTERED_UNSUPPORTED_LAYOUTS.put(brandId, spec.unsupportedLayouts());
        }
        if (spec.carAudioKeywords().isEmpty()) {
            REGISTERED_CAR_AUDIO_KEYWORDS.remove(brandId);
        } else {
            REGISTERED_CAR_AUDIO_KEYWORDS.put(brandId, spec.carAudioKeywords());
        }
    }

    static UnsupportedLayoutRule matchUnsupportedLayout(String brandId, String layout) {
        if (brandId == null || layout == null || layout.isEmpty()) return null;
        List<UnsupportedLayoutRule> rules = REGISTERED_UNSUPPORTED_LAYOUTS.get(brandId);
        if (rules == null || rules.isEmpty()) return null;
        for (int i = 0; i < rules.size(); i++) {
            UnsupportedLayoutRule rule = rules.get(i);
            if (rule.matches(layout)) return rule;
        }
        return null;
    }

    static boolean matchesRegisteredCarAudioKeyword(String upperDeviceName) {
        if (upperDeviceName == null || upperDeviceName.isEmpty()) return false;
        for (List<String> keywords : REGISTERED_CAR_AUDIO_KEYWORDS.values()) {
            for (int i = 0; i < keywords.size(); i++) {
                String kw = keywords.get(i);
                if (!kw.isEmpty() && upperDeviceName.contains(kw)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean matchesBrandCarAudioKeyword(String brandId, String upperDeviceName) {
        if (brandId == null || upperDeviceName == null || upperDeviceName.isEmpty()) return false;
        List<String> keywords = REGISTERED_CAR_AUDIO_KEYWORDS.get(brandId);
        if (keywords == null) return false;
        for (int i = 0; i < keywords.size(); i++) {
            String kw = keywords.get(i);
            if (!kw.isEmpty() && upperDeviceName.contains(kw)) return true;
        }
        return false;
    }

    private static boolean strictOptBoolean(JSONObject obj, String key, boolean defaultValue)
            throws JSONException {
        if (!obj.has(key) || obj.isNull(key)) return defaultValue;
        Object raw = obj.get(key);
        if (!(raw instanceof Boolean b)) {
            throw new JSONException("无效字段 " + key);
        }
        return b.booleanValue();
    }

    private static List<String> parseResourceList(JSONObject obj, String key, int maxLen) throws JSONException {
        Object raw = obj.get(key);
        List<String> result = new ArrayList<String>();
        if (raw instanceof String s) {
            if (!s.matches(RESOURCE_NAME)) throw new JSONException("无效字段 " + key);
            result.add(s);
            return result;
        }
        if (!(raw instanceof JSONArray arr)) {
            throw new JSONException("无效字段 " + key);
        }
        if (arr.length() == 0 || arr.length() > maxLen) {
            throw new JSONException("无效字段 " + key);
        }
        for (int i = 0; i < arr.length(); i++) {
            String name = arr.getString(i);
            if (name == null || !name.matches(RESOURCE_NAME) || result.contains(name)) {
                throw new JSONException("无效字段 " + key);
            }
            result.add(name);
        }
        return result;
    }

    private static List<String> parseShortTokens(JSONObject obj, String key, int maxItems, int maxChars)
            throws JSONException {
        Object raw = obj.get(key);
        if (!(raw instanceof JSONArray arr) || arr.length() == 0 || arr.length() > maxItems) {
            throw new JSONException("无效字段 " + key);
        }
        List<String> list = new ArrayList<String>(arr.length());
        String pattern = "[^\\p{C}]{1," + maxChars + "}";
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.get(i);
            if (!(item instanceof String s) || !s.equals(s.trim()) || !s.matches(pattern)) {
                throw new JSONException("无效字段 " + key);
            }
            if (!list.contains(s)) {
                list.add(s);
            }
        }
        return list;
    }
}
