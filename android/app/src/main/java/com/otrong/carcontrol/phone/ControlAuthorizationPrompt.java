package com.otrong.carcontrol.phone;

/** A click and its positive confirmation must still refer to the displayed authorization. */
record ControlAuthorizationPrompt(Target target, Action action) {
    enum Action { ENABLE, DISABLE }

    record Target(String vehicleId, BrandConfig brand, GalaxyWidgets.Card card, boolean armed, long generation) {}

    static ControlAuthorizationPrompt fromMaster(Target displayed) {
        return new ControlAuthorizationPrompt(displayed, displayed.armed() ? Action.DISABLE : Action.ENABLE);
    }

    static ControlAuthorizationPrompt enableOnly(Target displayed) {
        return new ControlAuthorizationPrompt(displayed, Action.ENABLE);
    }

    boolean applicableTo(Target current) {
        return target.equals(current) && target.card() != null && !target.brand().readOnly()
                && target.armed() == (action == Action.DISABLE);
    }
}
