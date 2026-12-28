package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Reorderable, toggleable feature cards shown on the phone home screen below the vehicle widget.
 */
enum HomeFeature {
    BLUETOOTH_KEY("bluetooth_key", "无感钥匙"),
    VOICE("voice", "语音助手"),
    NFC_AUTOMATION("nfc_automation", "NFC 碰一碰"),
    QUICK_TILES("quick_tiles", "快捷开关"),
    WEARABLE("wearable", "穿戴设备"),
    LOGS("logs", "运行日志");

    final String key;
    final String label;

    HomeFeature(String key, String label) {
        this.key = key;
        this.label = label;
    }

    static List<HomeFeature> parseOrder(String raw) {
        List<HomeFeature> order = new ArrayList<>();
        HomeFeature[] defaults = values();
        if (raw != null && !raw.isEmpty()) {
            List<String> keys = Arrays.asList(raw.split(","));
            for (String key : keys) {
                for (HomeFeature feature : defaults) {
                    if (feature.key.equals(key) && !order.contains(feature)) {
                        order.add(feature);
                    }
                }
            }
        }
        for (HomeFeature feature : defaults) {
            if (order.contains(feature)) continue;
            if (feature == NFC_AUTOMATION) {
                if (order.contains(QUICK_TILES)) {
                    order.add(order.indexOf(QUICK_TILES), feature);
                } else if (order.contains(BLUETOOTH_KEY)) {
                    order.add(order.indexOf(BLUETOOTH_KEY) + 1, feature);
                } else {
                    order.add(feature);
                }
            } else if (feature == QUICK_TILES) {
                if (order.contains(NFC_AUTOMATION)) {
                    order.add(order.indexOf(NFC_AUTOMATION) + 1, feature);
                } else if (order.contains(BLUETOOTH_KEY)) {
                    order.add(order.indexOf(BLUETOOTH_KEY) + 1, feature);
                } else {
                    order.add(feature);
                }
            } else {
                order.add(feature);
            }
        }
        return order;
    }

    static String serializeOrder(List<HomeFeature> order) {
        List<String> keys = new ArrayList<>(order.size());
        for (HomeFeature item : order) {
            keys.add(item.key);
        }
        return String.join(",", keys);
    }
}
