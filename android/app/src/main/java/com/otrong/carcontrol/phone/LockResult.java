package com.otrong.carcontrol.phone;

import org.json.JSONArray;

record LockResult(String id, ControlDirection direction, Stage stage) {
    enum Stage { SENT, PHONE_CONFIRM, VERIFIED, UNKNOWN, CANCELLED }

    record Reading(long revision, long updatedAt, boolean loading, ControlDirection nextAction) {}

    static boolean verifies(ControlDirection requested, Reading before, Reading after, boolean sawLoading) {
        return before.updatedAt() > 0 && before.nextAction() == requested
                && after.revision() > before.revision() && !after.loading()
                && GalaxyWidgets.refreshResponseConfirmed(before.updatedAt(), after.updatedAt(), sawLoading)
                && (requested == ControlDirection.LOCK && after.nextAction() == ControlDirection.UNLOCK
                || requested == ControlDirection.UNLOCK && after.nextAction() == ControlDirection.LOCK);
    }

    boolean pending() { return stage == Stage.SENT || stage == Stage.PHONE_CONFIRM; }

    String text() {
        String action = direction == ControlDirection.LOCK ? "上锁"
                : direction == ControlDirection.UNLOCK ? "解锁" : "切换车锁";
        return switch (stage) {
            case SENT -> action + " · 已转交官方";
            case PHONE_CONFIRM -> action + " · 待手机确认";
            case VERIFIED -> direction == ControlDirection.LOCK ? "已上锁（官方卡片）" : "已解锁（官方卡片）";
            case UNKNOWN -> action + " · 结果待核实";
            case CANCELLED -> action + " · 已取消";
        };
    }

    JSONArray json() {
        return new JSONArray().put(id).put(text()).put(pending());
    }
}
