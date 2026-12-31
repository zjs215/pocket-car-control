package com.otrong.carcontrol.phone;

import java.util.function.Function;

final class MiHomeVoice implements VoiceAdapter {
    static final String PACKAGE = "com.xiaomi.smarthome";
    private final Function<BrandConfig, MiHomeCustomCommands.Rules> rulesProvider;

    MiHomeVoice() {
        this(brand -> MiHomeCustomCommands.Rules.DEFAULT);
    }

    MiHomeVoice(Function<BrandConfig, MiHomeCustomCommands.Rules> rulesProvider) {
        this.rulesProvider = rulesProvider == null
                ? (brand -> MiHomeCustomCommands.Rules.DEFAULT)
                : rulesProvider;
    }
    private static final String[] FIELDS = {"正文", "展开正文", "标题"};

    enum Command {
        TEST(null, "测试", null),
        LOCK_TOGGLE(CarAction.LOCK, "切换车锁", null),
        WINDOW_TOGGLE(CarAction.WINDOW_OPEN, "切换车窗", null),
        TRUNK_TOGGLE(CarAction.TRUNK, "切换后备箱", null),
        LOCK(CarAction.LOCK, "上锁", ControlDirection.LOCK),
        UNLOCK(CarAction.LOCK, "解锁", ControlDirection.UNLOCK),
        CLIMATE(CarAction.CLIMATE),
        CLIMATE_OPEN(CarAction.CLIMATE, "开启空调", ControlDirection.OPEN),
        CLIMATE_CLOSE(CarAction.CLIMATE, "关闭空调", ControlDirection.CLOSE),
        CLIMATE_TOGGLE(CarAction.CLIMATE_TOGGLE, "切换空调", null),
        WINDOW_VENT(CarAction.WINDOW_VENT, CarAction.WINDOW_VENT.label, ControlDirection.OPEN),
        TRUNK(CarAction.TRUNK),
        TRUNK_OPEN(CarAction.TRUNK, "打开后备箱", ControlDirection.OPEN),
        TRUNK_CLOSE(CarAction.TRUNK, "关闭后备箱", ControlDirection.CLOSE),
        CHARGE_PORT_OPEN(CarAction.CHARGE_PORT, "开启充电口盖", ControlDirection.OPEN),
        CHARGE_PORT_CLOSE(CarAction.CHARGE_PORT, "关闭充电口盖", ControlDirection.CLOSE),
        FIND(CarAction.FIND),
        WINDOW_OPEN(CarAction.WINDOW_OPEN, CarAction.WINDOW_OPEN.label, ControlDirection.OPEN),
        HEAT(CarAction.HEAT),
        HEAT_OPEN(CarAction.HEAT, "开启快速升温", ControlDirection.OPEN),
        HEAT_CLOSE(CarAction.HEAT, "关闭快速升温", ControlDirection.CLOSE),
        COOL(CarAction.COOL),
        COOL_OPEN(CarAction.COOL, "开启快速降温", ControlDirection.OPEN),
        COOL_CLOSE(CarAction.COOL, "关闭快速降温", ControlDirection.CLOSE),
        PURIFY(CarAction.PURIFY),
        PURIFY_OPEN(CarAction.PURIFY, "开启净化", ControlDirection.OPEN),
        PURIFY_CLOSE(CarAction.PURIFY, "关闭净化", ControlDirection.CLOSE),
        DEFROST(CarAction.DEFROST),
        DEFROST_OPEN(CarAction.DEFROST, "开启除霜", ControlDirection.OPEN),
        DEFROST_CLOSE(CarAction.DEFROST, "关闭除霜", ControlDirection.CLOSE),
        SENTRY(CarAction.SENTRY),
        SENTRY_OPEN(CarAction.SENTRY, "开启哨兵模式", ControlDirection.OPEN),
        SENTRY_CLOSE(CarAction.SENTRY, "关闭哨兵模式", ControlDirection.CLOSE),
        WINDOW_CLOSE(CarAction.WINDOW_OPEN, "关闭车窗", ControlDirection.CLOSE),
        ENGINE(CarAction.ENGINE),
        ENGINE_OPEN(CarAction.ENGINE, "启动发动机", ControlDirection.OPEN),
        ENGINE_CLOSE(CarAction.ENGINE, "关闭发动机", ControlDirection.CLOSE),
        SUNROOF(CarAction.SUNROOF),
        SUNROOF_OPEN(CarAction.SUNROOF, "打开天窗", ControlDirection.OPEN),
        SUNROOF_CLOSE(CarAction.SUNROOF, "关闭天窗", ControlDirection.CLOSE),
        LI_REMOTE(CarAction.LI_REMOTE, "授权驾驶", ControlDirection.OPEN),
        LI_FRUNK(CarAction.LI_FRUNK),
        LI_LEFT(CarAction.LI_LEFT),
        LI_RIGHT(CarAction.LI_RIGHT),
        LI_WHEEL(CarAction.LI_WHEEL);

        final String code;
        final CarAction action;
        final String label;
        private final ControlDirection requiredDirection;

        Command(CarAction action) {
            this(action, action.label, null);
        }

        Command(CarAction action, String label, ControlDirection requiredDirection) {
            this.code = BrandConfig.GALAXY_NAMESPACE + ":" + name();
            this.action = action;
            this.label = label;
            this.requiredDirection = requiredDirection;
        }

        boolean isLynkExtendedDirectional() {
            return switch (this) {
                case HEAT_OPEN, HEAT_CLOSE, COOL_OPEN, COOL_CLOSE,
                        PURIFY_OPEN, PURIFY_CLOSE, DEFROST_OPEN, DEFROST_CLOSE,
                        SENTRY_OPEN, SENTRY_CLOSE, SUNROOF_OPEN, SUNROOF_CLOSE -> true;
                default -> false;
            };
        }

        String directionBlock(ControlDirection direction) {
            return requiredDirection == null || requiredDirection == direction
                    ? "" : formatDirectionBlockMessage(null, action, requiredDirection, label, direction);
        }
    }

    static boolean enabled(String namespace, Command command) {
        if (!"LYNKCO_V1".equals(namespace) && command.isLynkExtendedDirectional()) return false;
        if (BrandConfig.JIYUE_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, FIND, WINDOW_VENT, WINDOW_CLOSE,
                    TRUNK_OPEN, TRUNK_CLOSE, CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE -> true;
            default -> false;
        };
        if (command.action == CarAction.CHARGE_PORT
                && !"ZEEKR_V1".equals(namespace)
                && !BrandConfig.HONGQI_NAMESPACE.equals(namespace)
                && !BrandConfig.BLUELINK_NAMESPACE.equals(namespace)
                && !BrandConfig.KIA_NAMESPACE.equals(namespace)
                && !BrandConfig.AVATR_NAMESPACE.equals(namespace)
                && !BrandConfig.AITO_NAMESPACE.equals(namespace)) return false;
        if (BrandConfig.LI_AUTO_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, TRUNK, FIND, WINDOW_OPEN, WINDOW_CLOSE, HEAT, COOL, DEFROST,
                    LI_REMOTE, LI_FRUNK, LI_LEFT, LI_RIGHT, LI_WHEEL -> true;
            default -> false;
        };
        if (BrandConfig.DEEPAL_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK, FIND, WINDOW_TOGGLE, SENTRY -> true;
            default -> false;
        };
        if (BrandConfig.CHANGAN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE_TOGGLE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.GWM_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, WINDOW_TOGGLE, TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.NIO_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND, DEFROST -> true;
            default -> false;
        };
        if (BrandConfig.ONVO_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND, SENTRY -> true;
            default -> false;
        };
        if (BrandConfig.LEAPMOTOR_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, TRUNK -> true;
            default -> false;
        };
        if (BrandConfig.VOYAH_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND, CLIMATE -> true;
            default -> false;
        };
        if (BrandConfig.BYD_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_CLOSE, TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.CHERY_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, SUNROOF, FIND -> true;
            default -> false;
        };
        if (BrandConfig.AVATR_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, TRUNK, LI_FRUNK,
                    CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.XPENG_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE, COOL, HEAT, PURIFY,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE, SENTRY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.MG_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, LI_WHEEL, FIND -> true;
            default -> false;
        };
        if (BrandConfig.XIAOMI_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    LI_FRUNK, DEFROST, SENTRY,
                    WINDOW_VENT, WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.QIYUAN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, FIND,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, TRUNK, SUNROOF,
                    DEFROST, PURIFY, COOL, HEAT, SENTRY -> true;
            default -> false;
        };
        if (BrandConfig.VOLVO_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, ENGINE, CLIMATE, PURIFY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.ROEWE_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, LI_WHEEL, FIND -> true;
            default -> false;
        };
        if (BrandConfig.FIREFLY_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND, SENTRY -> true;
            default -> false;
        };
        if (BrandConfig.ZHIJI_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.HONGQI_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, ENGINE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, TRUNK, SUNROOF,
                    CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE, SENTRY, LI_REMOTE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.ICAR_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, TRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, SUNROOF,
                    ENGINE, COOL, HEAT, DEFROST, FIND -> true;
            default -> false;
        };
        if (BrandConfig.YIPAI_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, TRUNK, CLIMATE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, SUNROOF,
                    ENGINE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.FENGSHEN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    COOL, HEAT, DEFROST,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SUNROOF, ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    SENTRY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.ARCFOX_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.AION_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, WINDOW_VENT,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    SUNROOF, ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    HEAT, PURIFY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.TRUMPCHI_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.SVW_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.WULING_NAMESPACE.equals(namespace)
                || BrandConfig.BAOJUN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SUNROOF, ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    HEAT, COOL, FIND -> true;
            default -> false;
        };
        if (BrandConfig.JETOUR_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SUNROOF, FIND -> true;
            default -> false;
        };
        if (BrandConfig.MERCEDES_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, HEAT,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SUNROOF, FIND -> true;
            default -> false;
        };
        if (BrandConfig.BUICK_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK, ENGINE, CLIMATE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.EXEED_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SUNROOF, DEFROST, PURIFY, SENTRY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.NISSAN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, ENGINE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    SENTRY, FIND -> true;
            default -> false;
        };
        if (BrandConfig.NETA_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.CHERYQQ_NAMESPACE.equals(namespace)
                || BrandConfig.FREELANDER_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.LANDIAN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.FENGYUNXING_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.FAWVW_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_VENT,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.BAIC_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.FORTHING_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.BESTUNE_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE, COOL, HEAT,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_VENT, SUNROOF, FIND -> true;
            default -> false;
        };
        if (BrandConfig.HONDACONNECT_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.QIANKUN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, WINDOW_VENT,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.NINEBOT_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.YADEA_NAMESPACE.equals(namespace)
                || BrandConfig.TAILG_NAMESPACE.equals(namespace)
                || BrandConfig.SUNDIROHONDA_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.NIU_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.JINJIAN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    ENGINE, TRUNK, FIND -> true;
            default -> false;
        };
        if (BrandConfig.BLUELINK_NAMESPACE.equals(namespace)
                || BrandConfig.KIA_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE, HEAT,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    TRUNK, TRUNK_OPEN, LI_FRUNK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE, WINDOW_VENT,
                    SUNROOF, CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.MAZDA_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    HEAT, FIND -> true;
            default -> false;
        };
        if (BrandConfig.LINCOLN_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK, UNLOCK,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    FIND -> true;
            default -> false;
        };
        if (BrandConfig.BENDA_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, ENGINE -> true;
            default -> false;
        };
        if (BrandConfig.HYPTEC_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, FIND -> true;
            default -> false;
        };
        if (BrandConfig.CYCLONE_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, UNLOCK -> true;
            default -> false;
        };
        if (BrandConfig.AITO_NAMESPACE.equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    TRUNK, TRUNK_OPEN, TRUNK_CLOSE,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_CLOSE,
                    CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE,
                    SUNROOF, ENGINE, HEAT,
                    LI_FRUNK, LI_LEFT, LI_RIGHT, FIND -> true;
            default -> false;
        };
        if (command.name().startsWith("LI_")) return false;
        if ("ZEEKR_V1".equals(namespace) || "GEELY_V1".equals(namespace)) return switch (command) {
            case TEST, LOCK_TOGGLE, LOCK, UNLOCK, CLIMATE, FIND -> true;
            case TRUNK, TRUNK_TOGGLE, SENTRY, DEFROST, PURIFY,
                    CHARGE_PORT_OPEN, CHARGE_PORT_CLOSE -> "ZEEKR_V1".equals(namespace);
            case WINDOW_TOGGLE, WINDOW_VENT, WINDOW_OPEN, WINDOW_CLOSE -> "GEELY_V1".equals(namespace);
            default -> false;
        };
        if ("LYNKCO_V1".equals(namespace)) return switch (command) {
            case TEST,
                    LOCK_TOGGLE, LOCK, UNLOCK,
                    WINDOW_TOGGLE, WINDOW_OPEN, WINDOW_VENT, WINDOW_CLOSE,
                    TRUNK_TOGGLE, TRUNK_OPEN, TRUNK_CLOSE,
                    CLIMATE, CLIMATE_OPEN, CLIMATE_CLOSE,
                    FIND,
                    ENGINE, ENGINE_OPEN, ENGINE_CLOSE,
                    SUNROOF, SUNROOF_OPEN, SUNROOF_CLOSE,
                    HEAT, HEAT_OPEN, HEAT_CLOSE,
                    COOL, COOL_OPEN, COOL_CLOSE,
                    PURIFY, PURIFY_OPEN, PURIFY_CLOSE,
                    DEFROST, DEFROST_OPEN, DEFROST_CLOSE,
                    SENTRY, SENTRY_OPEN, SENTRY_CLOSE -> true;
            default -> false;
        };
        if (namespace != null && namespace.matches("[A-Z][A-Z0-9_]{1,23}_EXTERNAL")) {
            return command != Command.TRUNK_TOGGLE;
        }
        return BrandConfig.GALAXY_NAMESPACE.equals(BrandConfig.canonicalVoiceNamespace(namespace))
                && command != Command.CLIMATE_TOGGLE
                && command != Command.CLIMATE_OPEN && command != Command.CLIMATE_CLOSE
                && command != Command.TRUNK_TOGGLE
                && command != Command.TRUNK_OPEN && command != Command.TRUNK_CLOSE
                && command != Command.ENGINE && command != Command.ENGINE_OPEN && command != Command.ENGINE_CLOSE
                && command != Command.SUNROOF;
    }

    static boolean supported(String namespace) {
        return enabled(namespace, Command.TEST);
    }

    static Command[] commands(String namespace) {
        return java.util.Arrays.stream(Command.values()).filter(command -> enabled(namespace, command)).toArray(Command[]::new);
    }

    private static boolean usesDedicatedUnlockButton(String namespace) {
        return BrandConfig.CHANGAN_NAMESPACE.equals(namespace)
                || BrandConfig.GWM_NAMESPACE.equals(namespace)
                || BrandConfig.LEAPMOTOR_NAMESPACE.equals(namespace)
                || BrandConfig.BYD_NAMESPACE.equals(namespace)
                || BrandConfig.VOLVO_NAMESPACE.equals(namespace)
                || BrandConfig.TRUMPCHI_NAMESPACE.equals(namespace)
                || BrandConfig.BUICK_NAMESPACE.equals(namespace)
                || BrandConfig.BAIC_NAMESPACE.equals(namespace)
                || BrandConfig.BLUELINK_NAMESPACE.equals(namespace)
                || BrandConfig.KIA_NAMESPACE.equals(namespace)
                || BrandConfig.LINCOLN_NAMESPACE.equals(namespace)
                || BrandConfig.CYCLONE_NAMESPACE.equals(namespace);
    }

    static boolean usesDedicatedUnlockButton(BrandConfig brand) {
        if (brand == null) return false;
        if (usesDedicatedUnlockButton(brand.namespace)) return true;
        if (brand.controls == null || !brand.controls.actionLabels().containsKey(CarAction.UNLOCK)) {
            return false;
        }
        for (WidgetIcons.Match match : brand.controls.icons().values()) {
            if (match != null && match.action() == CarAction.LOCK
                    && ControlDirection.forLockState(match.lockState()) == ControlDirection.UNLOCK) {
                return false;
            }
        }
        return true;
    }

    static CarAction action(BrandConfig brand, Command command) {
        if (brand == null) return null;
        if (!enabled(brand.namespace, command) || "LYNKCO_V1".equals(brand.namespace)) return null;
        if (usesDedicatedUnlockButton(brand) && command == Command.UNLOCK) return CarAction.UNLOCK;
        return command.action;
    }

    static CarAction action(String namespace, Command command) {
        if (!enabled(namespace, command) || "LYNKCO_V1".equals(namespace)) return null; // Resolve Lynk slots on the live card.
        if (usesDedicatedUnlockButton(namespace) && command == Command.UNLOCK) return CarAction.UNLOCK;
        return command.action;
    }

    static ControlDirection requiredDirection(BrandConfig brand, Command command) {
        if (usesDedicatedUnlockButton(brand) && command == Command.UNLOCK) return null;
        return requiredDirection(brand == null ? null : brand.namespace, command);
    }

    static ControlDirection requiredDirection(String namespace, Command command) {
        if (usesDedicatedUnlockButton(namespace) && command == Command.UNLOCK) return null;
        return command.requiredDirection;
    }

    static String commandLabel(String namespace, Command command) {
        if (BrandConfig.BYD_NAMESPACE.equals(namespace)) return switch (command) {
            case ENGINE -> "熄火";
            case ENGINE_CLOSE -> "一键熄火";
            default -> command.label;
        };
        if (BrandConfig.AION_NAMESPACE.equals(namespace)) return switch (command) {
            case WINDOW_VENT -> "透气模式";
            case ENGINE -> "远程启动";
            case ENGINE_OPEN -> "远程上电";
            case ENGINE_CLOSE -> "远程下电";
            case HEAT -> "一键备车";
            case PURIFY -> "杀毒净化";
            default -> command.label;
        };
        if (BrandConfig.MERCEDES_NAMESPACE.equals(namespace) && command == Command.HEAT) {
            return "辅助加热";
        }
        if (BrandConfig.BUICK_NAMESPACE.equals(namespace) && command == Command.ENGINE) {
            return "远程启动";
        }
        if ((BrandConfig.BLUELINK_NAMESPACE.equals(namespace) || BrandConfig.KIA_NAMESPACE.equals(namespace))
                && command == Command.HEAT) {
            return "电池调节/升温";
        }
        if (BrandConfig.MAZDA_NAMESPACE.equals(namespace) && command == Command.HEAT) {
            return "一键备车";
        }
        return command.label;
    }

    static String directionBlock(BrandConfig brand, Command command, ControlDirection direction) {
        if (requiredDirection(brand, command) == null) return "";
        return directionBlock(brand == null ? null : brand.namespace, command, direction);
    }

    static boolean usesStaticDirectionalButtons(String namespace) {
        return BrandConfig.BYD_NAMESPACE.equals(namespace)
                || BrandConfig.TRUMPCHI_NAMESPACE.equals(namespace)
                || BrandConfig.BLUELINK_NAMESPACE.equals(namespace)
                || BrandConfig.KIA_NAMESPACE.equals(namespace);
    }

    static boolean usesStaticDirectionalButtons(BrandConfig brand) {
        return brand != null && usesStaticDirectionalButtons(brand.namespace);
    }

    static String formatDirectionBlockMessage(String namespace, CarAction action,
                                              ControlDirection required, String label) {
        return formatDirectionBlockMessage(namespace, action, required, label, null);
    }

    static String formatDirectionBlockMessage(String namespace, CarAction action,
                                              ControlDirection required, String label,
                                              ControlDirection current) {
        if (required == null || required == current) {
            return "";
        }
        if (usesStaticDirectionalButtons(namespace)) {
            String extra = BrandConfig.BYD_NAMESPACE.equals(namespace)
                    && action == CarAction.CLIMATE && required == ControlDirection.CLOSE
                    ? "（或「一键熄火」）" : "";
            return "当前小组件未添加「" + label + "」按钮" + extra + "，官方小组件按钮不会自动翻转，请在官方 App 小组件配置中添加";
        }
        if (current == null) {
            return "当前卡片「" + label + "」方向待确认，可在「车控授权 → 授权确认」关闭「开关状态确认」直控";
        }
        return "当前卡片没有「" + label + "」方向的按钮（若车况滞后，可在「车控授权 → 授权确认」关闭「开关状态确认」直发）";
    }

    static String directionBlock(String namespace, Command command, ControlDirection direction) {
        ControlDirection required = requiredDirection(namespace, command);
        return required == null || required == direction
                ? "" : formatDirectionBlockMessage(namespace, command.action, required, commandLabel(namespace, command), direction);
    }

    record Match(Command command, String field) {}

    static boolean isSource(String packageName) { return PACKAGE.equals(packageName); }

    static Match match(CharSequence text, CharSequence bigText, CharSequence title) {
        return match(BrandConfig.GALAXY_NAMESPACE, MiHomeCustomCommands.Rules.DEFAULT, text, bigText, title);
    }

    static Match match(String namespace, CharSequence text, CharSequence bigText, CharSequence title) {
        return match(namespace, MiHomeCustomCommands.Rules.DEFAULT, text, bigText, title);
    }

    static Match match(
            String namespace,
            MiHomeCustomCommands.Rules rules,
            CharSequence text,
            CharSequence bigText,
            CharSequence title) {
        String activeNamespace = BrandConfig.canonicalVoiceNamespace(namespace);
        MiHomeCustomCommands.Rules activeRules = rules == null ? MiHomeCustomCommands.Rules.DEFAULT : rules;
        Command[] enabledCommands = commands(activeNamespace);
        CharSequence[] values = {text, bigText, title};
        Match match = null;
        for (int index = 0; index < values.length; index++) {
            CharSequence value = values[index];
            if (value == null) continue;
            String textField = value.toString();

            Command matchedCommand = matchActiveCommand(activeNamespace, activeRules, enabledCommands, textField);
            if (matchedCommand != null) {
                if (match == null) match = new Match(matchedCommand, FIELDS[index]);
                else if (match.command() != matchedCommand) return null;
                continue;
            }

            int separator = textField.indexOf(':');
            if (separator < 0) continue;
            String rawNamespace = textField.substring(0, separator);
            String fieldNamespace = BrandConfig.canonicalVoiceNamespace(rawNamespace);
            String action = textField.substring(separator + 1);
            Command structuredCommand = null;
            for (Command candidate : Command.values()) {
                if (candidate.name().equals(action)) {
                    structuredCommand = candidate;
                    break;
                }
            }
            if (structuredCommand == null) continue;
            if (fieldNamespace.equals(activeNamespace)
                    || BrandConfig.knownVoiceNamespace(fieldNamespace)
                    || (!activeRules.customPrefix().isEmpty() && rawNamespace.equals(activeRules.customPrefix()))) {
                return null;
            }
        }
        return match;
    }

    private static Command matchActiveCommand(
            String activeNamespace,
            MiHomeCustomCommands.Rules activeRules,
            Command[] enabledCommands,
            String textField) {
        if (textField == null || textField.isEmpty()) return null;
        boolean allowGalaxyLegacyAlias = activeRules.customPrefix().isEmpty()
                && BrandConfig.GALAXY_NAMESPACE.equals(activeNamespace);
        for (Command candidate : enabledCommands) {
            if (textField.equals(activeRules.effectiveCode(activeNamespace, candidate))) {
                return candidate;
            }
            if (allowGalaxyLegacyAlias
                    && !activeRules.hasCustomOverride(candidate)
                    && textField.equals("GARAGE_V1:" + candidate.name())) {
                return candidate;
            }
        }
        return null;
    }

    static LynkConfirmation toggle(String namespace, Command command) {
        if (!BrandConfig.LYNKCO.namespace.equals(namespace)) return null;
        return switch (command) {
            case WINDOW_TOGGLE -> LynkConfirmation.WINDOW_TOGGLE;
            case WINDOW_VENT -> LynkConfirmation.VENT;
            case WINDOW_OPEN -> LynkConfirmation.OPEN;
            case WINDOW_CLOSE -> LynkConfirmation.CLOSE;
            case LOCK_TOGGLE -> LynkConfirmation.LOCK_TOGGLE;
            case LOCK -> LynkConfirmation.LOCK;
            case UNLOCK -> LynkConfirmation.UNLOCK;
            case TRUNK_TOGGLE -> LynkConfirmation.TRUNK_TOGGLE;
            case TRUNK_OPEN -> LynkConfirmation.TRUNK_OPEN;
            case TRUNK_CLOSE -> LynkConfirmation.TRUNK_CLOSE;
            case CLIMATE -> LynkConfirmation.CLIMATE;
            case CLIMATE_OPEN -> LynkConfirmation.CLIMATE_OPEN;
            case CLIMATE_CLOSE -> LynkConfirmation.CLIMATE_CLOSE;
            case FIND -> LynkConfirmation.FIND;
            case ENGINE -> LynkConfirmation.ENGINE;
            case ENGINE_OPEN -> LynkConfirmation.ENGINE_OPEN;
            case ENGINE_CLOSE -> LynkConfirmation.ENGINE_CLOSE;
            case SUNROOF -> LynkConfirmation.SUNROOF;
            case SUNROOF_OPEN -> LynkConfirmation.SUNROOF_OPEN;
            case SUNROOF_CLOSE -> LynkConfirmation.SUNROOF_CLOSE;
            case HEAT -> LynkConfirmation.HEAT;
            case HEAT_OPEN -> LynkConfirmation.HEAT_OPEN;
            case HEAT_CLOSE -> LynkConfirmation.HEAT_CLOSE;
            case COOL -> LynkConfirmation.COOL;
            case COOL_OPEN -> LynkConfirmation.COOL_OPEN;
            case COOL_CLOSE -> LynkConfirmation.COOL_CLOSE;
            case PURIFY -> LynkConfirmation.PURIFY;
            case PURIFY_OPEN -> LynkConfirmation.PURIFY_OPEN;
            case PURIFY_CLOSE -> LynkConfirmation.PURIFY_CLOSE;
            case DEFROST -> LynkConfirmation.DEFROST;
            case DEFROST_OPEN -> LynkConfirmation.DEFROST_OPEN;
            case DEFROST_CLOSE -> LynkConfirmation.DEFROST_CLOSE;
            case SENTRY -> LynkConfirmation.SENTRY;
            case SENTRY_OPEN -> LynkConfirmation.SENTRY_OPEN;
            case SENTRY_CLOSE -> LynkConfirmation.SENTRY_CLOSE;
            default -> null;
        };
    }

    @Override public Proposal parse(BrandConfig brand, Notice notice) {
        if (brand.readOnly() || !isSource(notice.sourcePackage())) return null;
        Match match = match(brand.namespace, rulesProvider.apply(brand), notice.text(), notice.bigText(), notice.title());
        if (match == null) return null;
        Command command = match.command();
        return new Proposal(ModuleRegistry.Voice.MI_HOME, brand.namespace, command == Command.TEST ? Kind.TEST : Kind.CONTROL,
                action(brand, command), requiredDirection(brand, command),
                toggle(brand.namespace, command), commandLabel(brand.namespace, command), match.field(), notice.postedAt());
    }
}
