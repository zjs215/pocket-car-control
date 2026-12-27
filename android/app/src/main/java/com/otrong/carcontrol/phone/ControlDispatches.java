package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tracks commands on the phone main thread while waiting for the official widget to update. */
final class ControlDispatches<T> {
    enum Block { NONE, FUNCTION, ALL }

    private record Active<T>(T command, boolean exclusive) {}

    private final Map<String, Active<T>> active = new LinkedHashMap<>();

    Block block(String function, boolean exclusive) {
        if (active.isEmpty()) return Block.NONE;
        if (exclusive || active.values().stream().anyMatch(Active::exclusive)) return Block.ALL;
        return active.containsKey(function) ? Block.FUNCTION : Block.NONE;
    }

    void add(String function, T command, boolean exclusive) {
        if (block(function, exclusive) != Block.NONE) throw new IllegalStateException("Control already in flight");
        active.put(function, new Active<>(command, exclusive));
    }

    boolean remove(String function, T command) {
        Active<T> entry = active.get(function);
        if (entry == null || entry.command() != command) return false;
        active.remove(function);
        return true;
    }

    List<T> snapshot() {
        List<T> result = new ArrayList<>(active.size());
        for (Active<T> entry : active.values()) result.add(entry.command());
        return result;
    }

    boolean isEmpty() { return active.isEmpty(); }

    void clear() { active.clear(); }

    static String function(CarAction action) {
        if (action.isWindow()) return CarAction.WINDOW_OPEN.id;
        return switch (action) {
            case HEAT, COOL -> CarAction.CLIMATE.id;
            case CLIMATE_TOGGLE -> CarAction.CLIMATE.id;
            case UNLOCK -> CarAction.LOCK.id;
            default -> action.id;
        };
    }

    static String function(CarAction action, BrandAdapter.Control control) {
        if (control == null) return function(action);
        return function(action, control.target(), control.slotLabel());
    }

    static String function(CarAction action, BrandAdapter.Target target, String slotLabel) {
        if (action == CarAction.LI_FRUNK
                && ("开后备箱".equals(slotLabel) || "关后备箱".equals(slotLabel)
                        || (target != null && (target.title().contains("尾门") || target.title().contains("后备箱"))))) {
            return CarAction.TRUNK.id;
        }
        if (action == CarAction.LI_REMOTE
                && ("启动".equals(slotLabel) || "熄火".equals(slotLabel) || "一键熄火".equals(slotLabel)
                        || (target != null && (target.title().contains("发动机") || target.title().contains("引擎")
                                || target.title().contains("熄火") || target.title().contains("启动"))))) {
            return CarAction.ENGINE.id;
        }
        if (action == CarAction.LI_LEFT
                && ("闪灯".equals(slotLabel) || "双闪".equals(slotLabel)
                        || "鸣笛".equals(slotLabel) || "喇叭".equals(slotLabel)
                        || "寻车".equals(slotLabel) || "闪灯鸣笛".equals(slotLabel) || "车辆位置".equals(slotLabel)
                        || (target != null && (target.title().contains("闪灯") || target.title().contains("双闪")
                                || target.title().contains("鸣笛") || target.title().contains("喇叭")
                                || target.title().contains("寻车") || target.title().contains("位置"))))) {
            return CarAction.FIND.id;
        }
        if (!action.id.startsWith("lynk_")) return function(action);
        String category = target == null ? slotLabel : target.lynkCategory();
        return switch (category) {
            case "锁", "车锁", "上锁", "解锁" -> CarAction.LOCK.id;
            case "车窗", "车窗微开", "车窗全开", "窗微开", "窗全开", "关窗" -> CarAction.WINDOW_OPEN.id;
            case "空调", "快速升温", "快速降温", "快升温", "快降温" -> CarAction.CLIMATE.id;
            case "发动机" -> CarAction.ENGINE.id;
            case "天窗", "遮阳帘" -> CarAction.SUNROOF.id;
            case "净化" -> CarAction.PURIFY.id;
            case "除霜" -> CarAction.DEFROST.id;
            case "哨兵", "哨兵模式" -> CarAction.SENTRY.id;
            case "寻车" -> CarAction.FIND.id;
            case "后备箱" -> CarAction.TRUNK.id;
            case "" -> action.id;
            default -> category;
        };
    }
}
