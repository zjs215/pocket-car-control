package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Per-vehicle (and legacy per-brand compatible) customizable Mi Home notification trigger rules
 * supporting two complementary levels:
 * <ol>
 *   <li><b>Vehicle Prefix ({@code customPrefix})</b>: replaces the default {@code BRAND_V1} prefix
 *       across all commands of the vehicle (e.g. {@code 星舰7:UNLOCK}, {@code 星舰7:CLIMATE})
 *       so two same-brand vehicles logged into the same Mi Home account or bound in the same phone
 *       garage are 100% mutually isolated and can stay online simultaneously.</li>
 *   <li><b>Per-Command Notification Text ({@code commandOverrides})</b>: overrides an individual
 *       command's exact notification string (e.g. {@code 星舰7开门} or {@code 二号车开空调}).</li>
 * </ol>
 */
final class MiHomeCustomCommands {
    static final String PREF_BRAND_PREFIX = "miHomeCustom.v1.";
    static final String PREF_VEHICLE_PREFIX = "miHomeCustom.vehicle.v2.";
    static final int MAX_PREFIX_CODE_POINTS = 24;
    static final int MIN_OVERRIDE_CODE_POINTS = 2;
    static final int MAX_OVERRIDE_CODE_POINTS = 48;

    /**
     * Generic Mi Home system titles and status phrases that frequently appear in unrelated smart-home
     * notifications and must never be accepted as standalone custom trigger strings.
     */
    private static final Set<String> RESERVED_BOILERPLATE = Set.of(
            "米家", "小米", "小米米家", "小爱", "小爱同学",
            "智能", "智能场景", "手动控制", "自动化",
            "通知", "手机通知", "消息通知", "系统通知",
            "执行成功", "场景执行成功", "已执行", "执行失败",
            "测试", "test", "mihome", "xiaomi");

    record ValidationResult(boolean valid, String normalized, String error) {
        static ValidationResult ok(String normalized) {
            return new ValidationResult(true, normalized == null ? "" : normalized, "");
        }

        static ValidationResult fail(String error) {
            return new ValidationResult(false, "", error);
        }
    }

    record SiblingRuleEntry(String vehicleId, String displayName, BrandConfig brand, Rules rules) {}

    record Rules(String customPrefix, Map<MiHomeVoice.Command, String> commandOverrides) {
        static final Rules DEFAULT = new Rules("", Map.of());

        Rules {
            customPrefix = customPrefix == null ? "" : customPrefix.trim();
            if (commandOverrides == null || commandOverrides.isEmpty()) {
                commandOverrides = Map.of();
            } else {
                EnumMap<MiHomeVoice.Command, String> copy = new EnumMap<>(MiHomeVoice.Command.class);
                for (Map.Entry<MiHomeVoice.Command, String> entry : commandOverrides.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().trim().isEmpty()) {
                        copy.put(entry.getKey(), entry.getValue().trim());
                    }
                }
                commandOverrides = copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
            }
        }

        boolean isDefault() {
            return customPrefix.isEmpty() && commandOverrides.isEmpty();
        }

        String effectivePrefix(String defaultNamespace) {
            return !customPrefix.isEmpty() ? customPrefix : defaultNamespace;
        }

        boolean hasCustomOverride(MiHomeVoice.Command command) {
            return command != null && commandOverrides.containsKey(command);
        }

        String customOverride(MiHomeVoice.Command command) {
            return command == null ? "" : commandOverrides.getOrDefault(command, "");
        }

        boolean isCustomized(MiHomeVoice.Command command) {
            return hasCustomOverride(command) || !customPrefix.isEmpty();
        }

        String effectiveCode(String defaultNamespace, MiHomeVoice.Command command) {
            String override = customOverride(command);
            if (!override.isEmpty()) return override;
            return effectivePrefix(defaultNamespace) + ":" + command.name();
        }

        Rules withPrefix(String nextPrefix) {
            return new Rules(nextPrefix, commandOverrides);
        }

        Rules withCommandOverride(MiHomeVoice.Command command, String nextOverride) {
            if (command == null) return this;
            EnumMap<MiHomeVoice.Command, String> next = new EnumMap<>(MiHomeVoice.Command.class);
            next.putAll(commandOverrides);
            if (nextOverride == null || nextOverride.trim().isEmpty()) {
                next.remove(command);
            } else {
                next.put(command, nextOverride.trim());
            }
            return new Rules(customPrefix, next);
        }

        String summaryBadge() {
            if (isDefault()) return "";
            int overrides = commandOverrides.size();
            if (!customPrefix.isEmpty() && overrides > 0) {
                return "专属前缀「" + customPrefix + "」+ " + overrides + " 条单独定制";
            }
            if (!customPrefix.isEmpty()) {
                return "专属前缀「" + customPrefix + "」";
            }
            return "已自定义 " + overrides + " 条指令";
        }

        JSONObject toJson() throws JSONException {
            JSONObject out = new JSONObject();
            if (!customPrefix.isEmpty()) {
                out.put("prefix", customPrefix);
            }
            if (!commandOverrides.isEmpty()) {
                JSONObject map = new JSONObject();
                for (Map.Entry<MiHomeVoice.Command, String> entry : commandOverrides.entrySet()) {
                    map.put(entry.getKey().name(), entry.getValue());
                }
                out.put("overrides", map);
            }
            return out;
        }

        static Rules fromJson(String raw) {
            if (raw == null || raw.trim().isEmpty()) return DEFAULT;
            try {
                JSONObject obj = new JSONObject(raw);
                String prefix = sanitizeControlChars(obj.optString("prefix", "")).trim();
                int colon = prefix.indexOf(':');
                if (colon >= 0) prefix = prefix.substring(0, colon).trim();
                EnumMap<MiHomeVoice.Command, String> overrides = new EnumMap<>(MiHomeVoice.Command.class);
                JSONObject map = obj.optJSONObject("overrides");
                if (map != null) {
                    Iterator<String> keys = map.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        MiHomeVoice.Command cmd = findCommand(key);
                        if (cmd == null) continue;
                        String val = sanitizeControlChars(map.optString(key, "")).trim();
                        if (!val.isEmpty()) overrides.put(cmd, val);
                    }
                }
                return new Rules(prefix, overrides);
            } catch (JSONException invalid) {
                return DEFAULT;
            }
        }
    }

    private final SharedPreferences prefs;

    MiHomeCustomCommands(SharedPreferences prefs) {
        this.prefs = Objects.requireNonNull(prefs, "prefs");
    }

    static String brandPrefKey(String brandId) {
        String safe = (brandId == null || brandId.trim().isEmpty()) ? "GALAXY" : brandId.trim();
        return PREF_BRAND_PREFIX + safe;
    }

    static String vehiclePrefKey(String vehicleId) {
        if (vehicleId == null || vehicleId.trim().isEmpty()) return "";
        return PREF_VEHICLE_PREFIX + VehicleProfile.sanitizeVehicleId(vehicleId);
    }

    static boolean hasSavedBrandConfig(SharedPreferences prefs, String brandId) {
        if (prefs == null || brandId == null || brandId.isEmpty()) return false;
        String raw = prefs.getString(brandPrefKey(brandId), "");
        return raw != null && !raw.isEmpty() && !Rules.fromJson(raw).isDefault();
    }

    Rules load(String brandId) {
        return Rules.fromJson(prefs.getString(brandPrefKey(brandId), ""));
    }

    Rules loadForVehicle(String vehicleId, String brandId, boolean allowLegacyBrandFallback) {
        String vKey = vehiclePrefKey(vehicleId);
        if (!vKey.isEmpty() && prefs.contains(vKey)) {
            return Rules.fromJson(prefs.getString(vKey, ""));
        }
        return allowLegacyBrandFallback ? load(brandId) : Rules.DEFAULT;
    }

    void save(String brandId, Rules rules) {
        Rules next = rules == null ? Rules.DEFAULT : rules;
        String key = brandPrefKey(brandId);
        SharedPreferences.Editor editor = prefs.edit();
        if (next.isDefault()) {
            editor.remove(key);
        } else {
            try {
                editor.putString(key, next.toJson().toString());
            } catch (JSONException unexpected) {
                throw new IllegalStateException("Unable to serialize MiHomeCustomCommands", unexpected);
            }
        }
        editor.apply();
    }

    void saveForVehicle(String vehicleId, String brandId, Rules rules, boolean syncLegacyBrandKey) {
        Rules next = rules == null ? Rules.DEFAULT : rules;
        String vKey = vehiclePrefKey(vehicleId);
        if (vKey.isEmpty()) {
            save(brandId, next);
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        try {
            if (next.isDefault()) {
                if (!syncLegacyBrandKey && hasSavedBrandConfig(prefs, brandId)) {
                    // Explicit empty JSON sentinel prevents falling back to another sibling vehicle's legacy brand key.
                    editor.putString(vKey, "{}");
                } else {
                    editor.remove(vKey);
                }
                if (syncLegacyBrandKey) {
                    editor.remove(brandPrefKey(brandId));
                }
            } else {
                String encoded = next.toJson().toString();
                editor.putString(vKey, encoded);
                if (syncLegacyBrandKey) {
                    editor.putString(brandPrefKey(brandId), encoded);
                }
            }
        } catch (JSONException unexpected) {
            throw new IllegalStateException("Unable to serialize per-vehicle MiHomeCustomCommands", unexpected);
        }
        editor.apply();
    }

    void reset(String brandId) {
        prefs.edit().remove(brandPrefKey(brandId)).apply();
    }

    void resetForVehicle(String vehicleId, String brandId, boolean syncLegacyBrandKey) {
        saveForVehicle(vehicleId, brandId, Rules.DEFAULT, syncLegacyBrandKey);
    }

    void removeVehicleConfig(String vehicleId) {
        String vKey = vehiclePrefKey(vehicleId);
        if (!vKey.isEmpty()) {
            prefs.edit().remove(vKey).apply();
        }
    }

    static ValidationResult validateNoSiblingConflict(
            String currentVehicleId,
            BrandConfig currentBrand,
            Rules candidateRules,
            List<SiblingRuleEntry> siblings) {
        if (currentBrand == null || candidateRules == null || candidateRules.isDefault()
                || siblings == null || siblings.isEmpty()) {
            return ValidationResult.ok("");
        }
        MiHomeVoice.Command[] ownCommands = MiHomeVoice.commands(currentBrand.namespace);
        for (SiblingRuleEntry sibling : siblings) {
            if (sibling == null || sibling.brand() == null) continue;
            if (currentVehicleId != null && !currentVehicleId.isEmpty()
                    && currentVehicleId.equals(sibling.vehicleId())) {
                continue;
            }
            Rules sibRules = sibling.rules() == null ? Rules.DEFAULT : sibling.rules();
            MiHomeVoice.Command[] sibCommands = MiHomeVoice.commands(sibling.brand().namespace);
            for (MiHomeVoice.Command ownCmd : ownCommands) {
                if (!candidateRules.isCustomized(ownCmd)) continue;
                String ownCode = candidateRules.effectiveCode(currentBrand.namespace, ownCmd);
                for (MiHomeVoice.Command sibCmd : sibCommands) {
                    String sibCode = sibRules.effectiveCode(sibling.brand().namespace, sibCmd);
                    if (ownCode.equals(sibCode)) {
                        String sibName = (sibling.displayName() == null || sibling.displayName().isBlank())
                                ? sibling.brand().name
                                : sibling.displayName().trim();
                        return ValidationResult.fail("与车库内「" + sibName + "」的米家指令「"
                                + ownCode + "」重复，请设置不同的专属前缀或通知文案");
                    }
                }
            }
        }
        return ValidationResult.ok("");
    }

    static ValidationResult validatePrefix(BrandConfig brand, Rules currentRules, String rawInput) {
        if (brand == null) return ValidationResult.fail("未选择车辆品牌");
        if (containsLineBreak(rawInput)) {
            return ValidationResult.fail("自定义前缀不能包含换行");
        }
        String cleaned = sanitizeControlChars(rawInput).trim();
        // Auto-strip a single trailing colon if the user typed e.g. "星舰7:" or "星舰7："
        while (cleaned.endsWith(":") || cleaned.endsWith("：")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.isEmpty()) {
            return ValidationResult.ok("");
        }
        String activeCanonical = BrandConfig.canonicalVoiceNamespace(brand.namespace);
        String inputCanonical = BrandConfig.canonicalVoiceNamespace(cleaned);
        if (cleaned.equals(brand.namespace) || inputCanonical.equals(activeCanonical)) {
            // Entering the brand's own default namespace restores default prefix.
            return ValidationResult.ok("");
        }
        if (cleaned.contains(":") || cleaned.contains("：")) {
            return ValidationResult.fail("前缀无需包含冒号，系统会自动拼接为「前缀:指令」");
        }
        int len = cleaned.codePointCount(0, cleaned.length());
        if (len > MAX_PREFIX_CODE_POINTS) {
            return ValidationResult.fail("自定义前缀最多 " + MAX_PREFIX_CODE_POINTS + " 个字符");
        }
        if (BrandConfig.knownVoiceNamespace(inputCanonical)) {
            return ValidationResult.fail("不能使用其他品牌的内置指令前缀（" + cleaned + "）");
        }
        Rules active = currentRules == null ? Rules.DEFAULT : currentRules;
        Rules candidateRules = active.withPrefix(cleaned);
        for (MiHomeVoice.Command cmd : MiHomeVoice.commands(brand.namespace)) {
            if (candidateRules.hasCustomOverride(cmd)) continue;
            String generated = candidateRules.effectiveCode(brand.namespace, cmd);
            for (MiHomeVoice.Command other : MiHomeVoice.commands(brand.namespace)) {
                if (other == cmd) continue;
                if (generated.equals(candidateRules.effectiveCode(brand.namespace, other))) {
                    return ValidationResult.fail("前缀生成的指令与「"
                            + MiHomeVoice.commandLabel(brand.namespace, other) + "」自定义文案冲突");
                }
            }
        }
        return ValidationResult.ok(cleaned);
    }

    static ValidationResult validateCommandOverride(
            BrandConfig brand,
            Rules currentRules,
            MiHomeVoice.Command targetCommand,
            String rawInput) {
        if (brand == null || targetCommand == null) {
            return ValidationResult.fail("无效的指令配置");
        }
        if (!MiHomeVoice.enabled(brand.namespace, targetCommand)) {
            return ValidationResult.fail("当前品牌不支持该语音指令");
        }
        if (containsLineBreak(rawInput)) {
            return ValidationResult.fail("自定义通知内容不能包含换行");
        }
        Rules active = currentRules == null ? Rules.DEFAULT : currentRules;
        String cleaned = sanitizeControlChars(rawInput).trim();
        String defaultForPrefix = active.effectivePrefix(brand.namespace) + ":" + targetCommand.name();
        if (cleaned.isEmpty() || cleaned.equals(defaultForPrefix)) {
            return ValidationResult.ok("");
        }
        int len = cleaned.codePointCount(0, cleaned.length());
        if (len < MIN_OVERRIDE_CODE_POINTS) {
            return ValidationResult.fail("自定义通知内容至少需要 " + MIN_OVERRIDE_CODE_POINTS + " 个字符");
        }
        if (len > MAX_OVERRIDE_CODE_POINTS) {
            return ValidationResult.fail("自定义通知内容最多 " + MAX_OVERRIDE_CODE_POINTS + " 个字符");
        }
        if (RESERVED_BOILERPLATE.contains(cleaned.toLowerCase(Locale.ROOT))) {
            return ValidationResult.fail("「" + cleaned + "」是米家常见系统文案，容易误触发，请加入车名或动作（如「星舰7"
                    + MiHomeVoice.commandLabel(brand.namespace, targetCommand) + "」）");
        }
        int colon = cleaned.indexOf(':');
        if (colon >= 0) {
            String leftCanonical = BrandConfig.canonicalVoiceNamespace(cleaned.substring(0, colon));
            String ownCanonical = BrandConfig.canonicalVoiceNamespace(brand.namespace);
            if (BrandConfig.knownVoiceNamespace(leftCanonical) && !leftCanonical.equals(ownCanonical)) {
                return ValidationResult.fail("不能使用其他品牌的内置指令前缀（" + cleaned.substring(0, colon) + "）");
            }
            MiHomeVoice.Command suffixCmd = findCommand(cleaned.substring(colon + 1));
            if (suffixCmd != null && suffixCmd != targetCommand
                    && (leftCanonical.equals(ownCanonical) || cleaned.substring(0, colon).equals(active.customPrefix()))) {
                return ValidationResult.fail("不能占用本品牌其他动作的标准指令码（" + cleaned + "）");
            }
        }
        for (MiHomeVoice.Command other : MiHomeVoice.commands(brand.namespace)) {
            if (other == targetCommand) continue;
            String otherCode = active.effectiveCode(brand.namespace, other);
            if (cleaned.equals(otherCode)) {
                return ValidationResult.fail("与「" + MiHomeVoice.commandLabel(brand.namespace, other)
                        + "」的触发内容重复，请换一个文案");
            }
        }
        return ValidationResult.ok(cleaned);
    }

    private static boolean containsLineBreak(String raw) {
        return raw != null && (raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0);
    }

    private static String sanitizeControlChars(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isISOControl(cp)) {
                sb.appendCodePoint(cp);
            }
        }
        return sb.toString();
    }

    private static MiHomeVoice.Command findCommand(String name) {
        if (name == null || name.isEmpty()) return null;
        for (MiHomeVoice.Command candidate : MiHomeVoice.Command.values()) {
            if (candidate.name().equals(name)) return candidate;
        }
        return null;
    }
}
