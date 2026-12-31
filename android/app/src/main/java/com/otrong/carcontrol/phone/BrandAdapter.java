package com.otrong.carcontrol.phone;

import java.util.Map;

/** Read and resolve controls from the active official widget. */
interface BrandAdapter {
    BrandConfig config();
    boolean probe();
    VehicleStatus read();
    Map<CarAction, Control> resolve();
    default boolean isStrictRefreshStale() { return false; }

    /** Brand-neutral control category exposed by resolved widget targets. */
    enum ControlCategory {
        LOCK,
        WINDOW,
        TRUNK,
        CLIMATE,
        FIND,
        ENGINE,
        SUNROOF,
        SUNSHADE,
        HEAT,
        COOL,
        PURIFY,
        DEFROST,
        SENTRY,
        CHARGE_PORT,
        OTHER
    }

    record Target(BrandConfig.Brand brand, int cardId, long revision, String slot, String fingerprint,
                  String title, String lockState, ControlDirection direction, LynkWidgetIcons.Kind lynkIcon,
                  long slotGeneration) {
        // The v1 clients may confirm across an equivalent widget redraw.
        String key() {
            String key = brand + ":" + cardId + ":" + slot + ":" + fingerprint + ":" + direction + ":" + title;
            return slotGeneration == 0 ? key : slotGeneration + ":" + key;
        }

        String categoryLabel() {
            return lockState.isEmpty() ? categoryLabel(lynkIcon) : lockState;
        }

        ControlCategory category() {
            return classifyCategory(lockState, lynkIcon);
        }

        boolean isCategory(ControlCategory expected) {
            return expected != null && category() == expected;
        }

        String shortLabel() {
            return shortLabel(categoryLabel(), direction);
        }

        static ControlCategory classifyCategory(String lockState, LynkWidgetIcons.Kind icon) {
            String label = (lockState != null && !lockState.isEmpty()) ? lockState : categoryLabel(icon);
            if (label == null || label.isEmpty()) return ControlCategory.OTHER;
            return switch (label) {
                case "锁", "车锁" -> ControlCategory.LOCK;
                case "车窗", "车窗微开", "车窗全开" -> ControlCategory.WINDOW;
                case "后备箱" -> ControlCategory.TRUNK;
                case "空调" -> ControlCategory.CLIMATE;
                case "寻车" -> ControlCategory.FIND;
                case "发动机" -> ControlCategory.ENGINE;
                case "天窗" -> ControlCategory.SUNROOF;
                case "遮阳帘" -> ControlCategory.SUNSHADE;
                case "快速升温" -> ControlCategory.HEAT;
                case "快速降温" -> ControlCategory.COOL;
                case "净化" -> ControlCategory.PURIFY;
                case "除霜" -> ControlCategory.DEFROST;
                case "哨兵", "哨兵模式" -> ControlCategory.SENTRY;
                case "充电口" -> ControlCategory.CHARGE_PORT;
                default -> ControlCategory.OTHER;
            };
        }

        static String categoryLabel(LynkWidgetIcons.Kind icon) {
            if (icon == null) return "";
            return switch (icon) {
                case WINDOW_VENT -> "车窗微开";
                case WINDOW_OPEN -> "车窗全开";
                default -> icon.category;
            };
        }

        static String shortLabel(String category, ControlDirection direction) {
            if (category == null) return "";
            return switch (category) {
                case "锁", "车锁" -> direction == ControlDirection.LOCK ? "上锁"
                        : direction == ControlDirection.UNLOCK ? "解锁" : "车锁";
                case "车窗" -> direction == ControlDirection.CLOSE ? "关窗" : "车窗";
                case "车窗微开" -> direction == ControlDirection.CLOSE ? "关窗" : "窗微开";
                case "车窗全开" -> direction == ControlDirection.CLOSE ? "关窗" : "窗全开";
                case "快速降温" -> "快降温";
                case "快速升温" -> "快升温";
                case "哨兵", "哨兵模式" -> "哨兵";
                case "空调", "发动机", "天窗", "遮阳帘", "后备箱", "寻车", "充电口", "净化", "除霜" -> category;
                default -> "";
            };
        }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#WINDOW}. */
        @Deprecated
        boolean isLynkWindow() { return isCategory(ControlCategory.WINDOW); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#LOCK}. */
        @Deprecated
        boolean isLynkLock() { return isCategory(ControlCategory.LOCK); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#TRUNK}. */
        @Deprecated
        boolean isLynkTrunk() { return isCategory(ControlCategory.TRUNK); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#CLIMATE}. */
        @Deprecated
        boolean isLynkClimate() { return isCategory(ControlCategory.CLIMATE); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#FIND}. */
        @Deprecated
        boolean isLynkFind() { return isCategory(ControlCategory.FIND); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#ENGINE}. */
        @Deprecated
        boolean isLynkEngine() { return isCategory(ControlCategory.ENGINE); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#SUNROOF}. */
        @Deprecated
        boolean isLynkSunroof() { return isCategory(ControlCategory.SUNROOF); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#SUNSHADE}. */
        @Deprecated
        boolean isLynkSunshade() { return isCategory(ControlCategory.SUNSHADE); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#HEAT}. */
        @Deprecated
        boolean isLynkHeat() { return isCategory(ControlCategory.HEAT); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#COOL}. */
        @Deprecated
        boolean isLynkCool() { return isCategory(ControlCategory.COOL); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#PURIFY}. */
        @Deprecated
        boolean isLynkPurify() { return isCategory(ControlCategory.PURIFY); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#DEFROST}. */
        @Deprecated
        boolean isLynkDefrost() { return isCategory(ControlCategory.DEFROST); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#SENTRY}. */
        @Deprecated
        boolean isLynkSentry() { return isCategory(ControlCategory.SENTRY); }

        /** @deprecated Use {@link #isCategory(ControlCategory)} with {@link ControlCategory#CHARGE_PORT}. */
        @Deprecated
        boolean isLynkChargePort() { return isCategory(ControlCategory.CHARGE_PORT); }

        /** @deprecated Use {@link #shortLabel()}. */
        @Deprecated
        String lynkShortLabel() { return shortLabel(); }

        /** @deprecated Use {@link #categoryLabel()}. */
        @Deprecated
        String lynkCategory() { return categoryLabel(); }

        /** @deprecated Use {@link #categoryLabel(LynkWidgetIcons.Kind)}. */
        @Deprecated
        static String lynkCategory(LynkWidgetIcons.Kind icon) { return categoryLabel(icon); }

        /** @deprecated Use {@link #shortLabel(String, ControlDirection)}. */
        @Deprecated
        static String lynkShortLabel(String category, ControlDirection direction) {
            return shortLabel(category, direction);
        }
    }

    record Control(Target target, String blockedReason, String slotState, String slotLabel,
                   ControlDirection displayDirection, boolean statelessTap, String slotName) {
        public Control {
            slotName = (slotName == null || slotName.isEmpty())
                    ? (target == null ? "" : target.slot())
                    : slotName;
        }

        Control(Target target, String blockedReason, String slotState, String slotLabel,
                ControlDirection displayDirection, boolean statelessTap) {
            this(target, blockedReason, slotState, slotLabel, displayDirection, statelessTap,
                    target == null ? "" : target.slot());
        }

        Control(Target target, String blockedReason, String slotState, String slotLabel,
                ControlDirection displayDirection) {
            this(target, blockedReason, slotState, slotLabel, displayDirection, false,
                    target == null ? "" : target.slot());
        }

        Control(Target target, String blockedReason, String slotState, String slotLabel) {
            this(target, blockedReason, slotState, slotLabel, target == null ? null : target.direction(), false,
                    target == null ? "" : target.slot());
        }

        ControlDirection wearDirection() {
            return ready() ? displayDirection : null;
        }

        String effectiveSlot() {
            return !slotName.isEmpty() ? slotName : (target == null ? "" : target.slot());
        }

        Control(Target target, String blockedReason) {
            this(target, blockedReason, "", "");
        }

        boolean ready() { return blockedReason.isEmpty(); }
    }
}
