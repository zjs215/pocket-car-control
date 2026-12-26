package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.function.Consumer;

/** Ledger ownership is a local profile ID, never a plate, VIN or mutable display name. */
final class LedgerVehicles {
    private LedgerVehicles() {}

    static GarageApp app(LedgerUi ui) { return (GarageApp) ui.activity.getApplication(); }

    static String label(LedgerUi ui, String id) {
        if (id == null) return "家庭合计";
        if (id.isEmpty()) return "未归属";
        for (var vehicle : app(ui).boundVehicles()) {
            if (id.equals(vehicle.vehicleId())) return vehicle.displayName();
        }
        return "已移除或未绑定的座驾";
    }

    static void choose(LedgerUi ui, boolean family, boolean unassigned, Consumer<String> select) {
        var ids = new ArrayList<String>();
        var labels = new ArrayList<String>();
        if (family) { ids.add(null); labels.add("家庭合计"); }
        if (unassigned) { ids.add(""); labels.add("未归属"); }
        var vehicles = app(ui).boundVehicles();
        for (var vehicle : vehicles) {
            String id = vehicle.vehicleId();
            ids.add(id);
            String name = vehicle.displayName();
            if (vehicles.stream().filter(v -> v.displayName().equals(vehicle.displayName())).count() > 1) {
                name += " · " + id.substring(Math.max(0, id.length() - 4));
            }
            labels.add(name);
        }
        if (ids.isEmpty()) {
            ui.dialogs.builder().setMessage("请先在车库添加座驾").setPositiveButton("知道了", null).show();
            return;
        }
        ui.dialogs.builder().setTitle(family ? "查看账本" : "选择归属座驾")
                .setItems(labels.toArray(new String[0]), (dialog, index) -> select.accept(ids.get(index)))
                .setNegativeButton("取消", null).show();
    }
}
