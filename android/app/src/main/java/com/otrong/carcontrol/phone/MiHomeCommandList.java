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
                String label = brand == BrandConfig.LYNKCO ? target.lynkCategory()
                        : (!control.slotLabel().isEmpty() ? control.slotLabel() : action.label);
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
            ControlDirection required = MiHomeVoice.requiredDirection(brand, command);
            ActionRouter.LynkVoiceSelection selection =
                    ActionRouter.selectLynkVoiceControl(controls, toggle, required);
            if (selection.ambiguous()) return "已配置 · 有多个同类按钮";
            BrandAdapter.Control selected = selection.control();
            if (selected == null) return missing;
            if (required == null) return "已配置";
            ControlDirection direction = selected.wearDirection();
            if (MiHomeVoice.directionBlock(brand, command, direction).isEmpty()) return "已配置";
            if (direction == null) return "已配置 · 当前方向待确认";
            return "已配置 · 当前方向不可用";
        }
        CarAction requestedAction = MiHomeVoice.action(brand, command);
        ControlDirection required = MiHomeVoice.requiredDirection(brand, command);
        ActionRouter.ResolvedVoiceControl resolved =
                ActionRouter.resolveVoiceControl(controls, requestedAction, required);
        CarAction action = resolved.action();
        BrandAdapter.Control control = resolved.control();
        if (control == null) return missing;
        BrandAdapter.Target target = control.target();
        if (target != null && target.direction() == null && control.wearDirection() == null && required == null
                && !control.statelessTap()
                && (command == MiHomeVoice.Command.LOCK_TOGGLE
                || command == MiHomeVoice.Command.WINDOW_TOGGLE || (action != null && action.isSwitch()))) {
            return "已配置 · 当前方向待确认";
        }
        ControlDirection direction = control.wearDirection();
        if (MiHomeVoice.directionBlock(brand, command, direction).isEmpty()) {
            if (required == null
                    && command == MiHomeVoice.Command.LOCK_TOGGLE
                    && GalaxyWidgets.hasResolvedSeparateLockControls(controls)) {
                String slotName = !control.slotLabel().isEmpty() ? control.slotLabel() : "上锁";
                return "已配置 · 仅触发「" + slotName + "」";
            }
            if (MiHomeVoice.usesStaticDirectionalButtons(brand)
                    && required == null
                    && (command == MiHomeVoice.Command.CLIMATE || command == MiHomeVoice.Command.TRUNK)
                    && direction != null) {
                String slotName = !control.slotLabel().isEmpty()
                        ? control.slotLabel()
                        : (target != null && !target.title().isEmpty() ? target.title() : action.label);
                return "已配置 · 仅触发「" + slotName + "」";
            }
            return "已配置";
        }
        if (direction == null) return "已配置 · 当前方向待确认";
        if (MiHomeVoice.usesStaticDirectionalButtons(brand)) {
            return state == CardState.READABLE ? "未配置 · 需在小组件添加此按钮" : missing;
        }
        return "已配置 · 当前方向不可用";
    }

    private static String label(BrandConfig brand, MiHomeVoice.Command command) {
        if (BrandConfig.BYD_NAMESPACE.equals(brand.namespace)
                || BrandConfig.AION_NAMESPACE.equals(brand.namespace)
                || BrandConfig.MERCEDES_NAMESPACE.equals(brand.namespace)
                || BrandConfig.BUICK_NAMESPACE.equals(brand.namespace)) {
            return MiHomeVoice.commandLabel(brand.namespace, command);
        }
        if (BrandConfig.YIPAI_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case SUNROOF -> "遮阳帘";
            case ENGINE -> "远程启动";
            default -> command.label;
        };
        if (BrandConfig.FENGSHEN_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case ENGINE -> "远程启动";
            case ENGINE_OPEN -> "开启远程启动";
            case ENGINE_CLOSE -> "关闭远程启动";
            default -> command.label;
        };
        if (BrandConfig.LINCOLN_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case ENGINE -> "启动 / 熄火";
            case ENGINE_OPEN -> "远程启动";
            case ENGINE_CLOSE -> "远程熄火";
            default -> command.label;
        };
        if (BrandConfig.BENDA_NAMESPACE.equals(brand.namespace)) return switch (command) {
            case ENGINE -> "车辆开关机";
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
            case SUNROOF -> "天窗（免标记，可打开或关闭）";
            case HEAT -> "快速升温（免标记，可开启或关闭）";
            case COOL -> "快速降温（免标记，可开启或关闭）";
            case PURIFY -> "座舱通风 / 净化（免标记，可开启或关闭）";
            case PURIFY_OPEN -> "开启座舱通风 / 净化";
            case PURIFY_CLOSE -> "关闭座舱通风 / 净化";
            case DEFROST -> "除霜（免标记，可开启或关闭）";
            case SENTRY -> "哨兵模式 / 停车守卫（免标记，可开启或关闭）";
            case SENTRY_OPEN -> "开启哨兵模式 / 停车守卫";
            case SENTRY_CLOSE -> "关闭哨兵模式 / 停车守卫";
            default -> command.label;
        };
    }
}
