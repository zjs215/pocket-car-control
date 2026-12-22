package com.otrong.carcontrol.phone;

import android.appwidget.AppWidgetManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Configuration shown on the copy page, derived from the current official card. */
final class MiHomeCommandList {
    enum CardState { UNBOUND, UNREADABLE, PARTIAL, READABLE }

    record Row(MiHomeVoice.Command command, String label, String status, String code, boolean customized) {
        Row(String label, String status, String code) {
            this(null, label, status, code, false);
        }

        @Override public String toString() {
            return label + " · " + status + (customized ? " · 已自定义" : "") + "\n" + code;
        }
    }
    record Snapshot(CardState state, List<String> functions, List<Row> rows) {}

    static Snapshot read(BrandConfig brand, int cardId, boolean readable, Set<String> visibleSlots,
                         Map<CarAction, BrandAdapter.Control> controls) {
        return read(brand, cardId, readable, visibleSlots, controls, MiHomeCustomCommands.Rules.DEFAULT);
    }

    static Snapshot read(BrandConfig brand, int cardId, boolean readable, Set<String> visibleSlots,
                         Map<CarAction, BrandAdapter.Control> controls,
                         MiHomeCustomCommands.Rules customRules) {
        MiHomeCustomCommands.Rules activeRules = customRules == null
                ? MiHomeCustomCommands.Rules.DEFAULT : customRules;
        Map<CarAction, BrandAdapter.Control> visibleControls = new LinkedHashMap<>();
        Set<String> resolvedSlots = new LinkedHashSet<>();
        Set<String> functions = new LinkedHashSet<>();
        if (readable) {
            controls.forEach((action, control) -> {
                BrandAdapter.Target target = control.target();
                if (target == null || target.brand() != brand.brand || target.cardId() != cardId
                        || !visibleSlots.contains(target.slot())) return;
                String label = brand == BrandConfig.LYNKCO ? target.lynkCategory() : action.label;
                if (label.isEmpty()) return;
                visibleControls.put(action, control);
                resolvedSlots.add(target.slot());
                functions.add("锁".equals(label) ? "车锁" : label);
            });
        }
        CardState state;
        if (cardId == AppWidgetManager.INVALID_APPWIDGET_ID) state = CardState.UNBOUND;
        else if (!readable) state = CardState.UNREADABLE;
        else if (resolvedSlots.containsAll(visibleSlots)) state = CardState.READABLE;
        else state = CardState.PARTIAL;

        List<Row> rows = new ArrayList<>();
        for (MiHomeVoice.Command command : brand.readOnly() ? new MiHomeVoice.Command[0] : MiHomeVoice.commands(brand.namespace)) {
            rows.add(new Row(
                    command,
                    label(brand, command),
                    status(brand, command, visibleControls, state),
                    activeRules.effectiveCode(brand.namespace, command),
                    activeRules.isCustomized(command)));
        }
        return new Snapshot(state, List.copyOf(functions), List.copyOf(rows));
    }

    private static String status(BrandConfig brand, MiHomeVoice.Command command,
                                 Map<CarAction, BrandAdapter.Control> controls, CardState state) {
        if (command == MiHomeVoice.Command.TEST) return "仅测试通知接收";
        LynkConfirmation toggle = MiHomeVoice.toggle(brand.namespace, command);
        String missing = switch (state) {
            case READABLE -> "未配置";
            case UNBOUND -> "未绑定小组件";
            case PARTIAL, UNREADABLE -> "配置待确认";
        };
        if (toggle != null) {
            long matches = controls.values().stream().map(BrandAdapter.Control::target)
                    .filter(target -> ActionRouter.matchesLynkToggle(target, toggle)).count();
            if (matches > 1) return "已配置 · 有多个同类按钮";
            return matches == 1 ? "已配置" : missing;
        }
        CarAction action = switch (command) {
            case WINDOW_CLOSE -> WindowControl.preferredCloseAction(controls);
            case WINDOW_TOGGLE -> WindowControl.preferredToggleAction(controls);
            default -> MiHomeVoice.action(brand, command);
        };
        BrandAdapter.Control control = controls.get(action);
        if (control == null) return missing;
        BrandAdapter.Target target = control.target();
        if (target.direction() == null && MiHomeVoice.requiredDirection(brand, command) == null
                && !control.statelessTap()
                && (command == MiHomeVoice.Command.LOCK_TOGGLE
                || command == MiHomeVoice.Command.WINDOW_TOGGLE || action.isSwitch())) {
            return "已配置 · 当前方向待确认";
        }
        ControlDirection direction = control.wearDirection();
        if (MiHomeVoice.directionBlock(brand, command, direction).isEmpty()) return "已配置";
        return direction == null ? "已配置 · 当前方向待确认" : "已配置 · 当前方向不可用";
    }

    private static String label(BrandConfig brand, MiHomeVoice.Command command) {
        if (BrandConfig.BYD_NAMESPACE.equals(brand.namespace)
                || BrandConfig.AION_NAMESPACE.equals(brand.namespace)) {
            return MiHomeVoice.commandLabel(brand.namespace, command);
        }
        if (BrandConfig.YIPAI_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case SUNROOF -> "遮阳帘";
            case ENGINE -> "远程启动";
            default -> command.label;
        };
        if (BrandConfig.JIYUE_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case TRUNK -> "切换尾门";
            case WINDOW_VENT -> "车窗透气";
            case FIND -> "鸣笛寻车";
            case CHARGE_PORT_OPEN -> "打开充电口盖";
            default -> command.label;
        };
        if (brand != BrandConfig.LYNKCO) return command.label;
        return switch (command) {
            case LOCK_TOGGLE -> "切换车锁（免标记，可上锁或解锁）";
            case WINDOW_TOGGLE -> "切换车窗（免标记，可开窗或关窗）";
            case TRUNK_TOGGLE -> "切换后备箱（免标记，可打开或关闭）";
            case CLIMATE -> "空调（免标记，可开启或关闭）";
            case FIND -> "寻车（无状态直达）";
            case ENGINE -> "发动机（远程启停）";
            case HEAT -> "快速升温";
            case COOL -> "快速降温";
            case PURIFY -> "座舱通风 / 净化";
            case DEFROST -> "除霜";
            case SENTRY -> "哨兵模式 / 停车守卫";
            default -> command.label;
        };
    }
}
