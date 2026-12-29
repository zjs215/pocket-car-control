package com.otrong.carcontrol.phone;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

interface WearTransport {
    enum Availability { READY, MISSING_DEPENDENCY, MISSING_PERMISSION, UNAVAILABLE }

    enum Capability {
        VELA_AUTHORIZE,
        HUAWEI_AUTHORIZE,
        BLUEOS_TARGET_BINDING,
        ZEPP_PAIRING,
        THEME_SYNC,
        BAND_DISPLAY,
        COMPACT_CONFIRM_ACK
    }

    record Session(ModuleRegistry.Wear transport, String node, long generation) {
        String confirmationKey() { return Long.toString(generation); }
    }

    interface Receiver {
        void onMessage(String node, byte[] data);
    }

    interface DiagnosticSink {
        void log(String title, String detail, boolean warning);
    }

    Availability probe();
    void connect();
    void send(String node, String text, Consumer<String> onFailure);

    default void send(String node, String text, Runnable onComplete, Consumer<String> onFailure) {
        boolean[] failed = {false};
        send(node, text, reason -> {
            failed[0] = true;
            if (onFailure != null) onFailure.accept(reason);
        });
        if (!failed[0] && onComplete != null) {
            onComplete.run();
        }
    }
    void close();
    String status();
    List<String> connectedDevices();

    default Set<Capability> capabilities() {
        return Set.of();
    }

    default boolean supports(Capability capability) {
        return capability != null && capabilities().contains(capability);
    }

    default boolean isLinkConnected() {
        return !connectedDevices().isEmpty();
    }
}
