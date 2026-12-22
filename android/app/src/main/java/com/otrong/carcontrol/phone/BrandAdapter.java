package com.otrong.carcontrol.phone;

import java.util.Map;

/** Read and resolve controls from the active official widget. */
interface BrandAdapter {
    BrandConfig config();
    boolean probe();
    VehicleStatus read();
    Map<CarAction, Control> resolve();
    default boolean isStrictRefreshStale() { return false; }

    record Target(BrandConfig.Brand brand, int cardId, long revision, String slot, String fingerprint,
                  String title, String lockState, ControlDirection direction, LynkWidgetIcons.Kind lynkIcon,
                  long slotGeneration) {
        // The v1 clients may confirm across an equivalent widget redraw.
        String key() {
            String key = brand + ":" + cardId + ":" + slot + ":" + fingerprint + ":" + direction + ":" + title;
            return slotGeneration == 0 ? key : slotGeneration + ":" + key;
        }

        boolean isLynkWindow() {
            if (!lockState.isEmpty()) return "车窗".equals(lockState) || "车窗微开".equals(lockState) || "车窗全开".equals(lockState);
            return lynkIcon != null && "车窗".equals(lynkIcon.category);
        }

        boolean isLynkLock() {
            if (!lockState.isEmpty()) return "锁".equals(lockState) || "车锁".equals(lockState);
            return lynkIcon != null && "车锁".equals(lynkIcon.category);
        }

        boolean isLynkTrunk() {
            if (!lockState.isEmpty()) return "后备箱".equals(lockState);
            return lynkIcon == LynkWidgetIcons.Kind.TRUNK;
        }

        boolean isLynkClimate() {
            return "空调".equals(lynkCategory());
        }

        boolean isLynkFind() {
            return "寻车".equals(lynkCategory());
        }

        boolean isLynkEngine() {
            return "发动机".equals(lynkCategory());
        }

        boolean isLynkSunroof() {
            return "天窗".equals(lynkCategory());
        }

        boolean isLynkSunshade() {
            return "遮阳帘".equals(lynkCategory());
        }

        boolean isLynkHeat() {
            return "快速升温".equals(lynkCategory());
        }

        boolean isLynkCool() {
            return "快速降温".equals(lynkCategory());
        }

        boolean isLynkPurify() {
            return "净化".equals(lynkCategory());
        }

        boolean isLynkDefrost() {
            return "除霜".equals(lynkCategory());
        }

        boolean isLynkSentry() {
            String category = lynkCategory();
            return "哨兵".equals(category) || "哨兵模式".equals(category);
        }

        boolean isLynkChargePort() {
            return "充电口".equals(lynkCategory());
        }

        String lynkShortLabel() {
            return lynkShortLabel(lynkCategory(), direction);
        }

        String lynkCategory() {
            return lockState.isEmpty() ? lynkCategory(lynkIcon) : lockState;
        }

        static String lynkCategory(LynkWidgetIcons.Kind icon) {
            if (icon == null) return "";
            return switch (icon) {
                case WINDOW_VENT -> "车窗微开";
                case WINDOW_OPEN -> "车窗全开";
                default -> icon.category;
            };
        }

        static String lynkShortLabel(String category, ControlDirection direction) {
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
    }

    record Control(Target target, String blockedReason, String slotState, String slotLabel,
                   ControlDirection displayDirection, boolean statelessTap) {
        Control(Target target, String blockedReason, String slotState, String slotLabel,
                ControlDirection displayDirection) {
            this(target, blockedReason, slotState, slotLabel, displayDirection, false);
        }

        Control(Target target, String blockedReason, String slotState, String slotLabel) {
            this(target, blockedReason, slotState, slotLabel, target == null ? null : target.direction(), false);
        }

        ControlDirection wearDirection() {
            return ready() ? displayDirection : null;
        }

        Control(Target target, String blockedReason) {
            this(target, blockedReason, "", "");
        }

        boolean ready() { return blockedReason.isEmpty(); }
    }
}
