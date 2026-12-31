package com.otrong.carcontrol.phone;

/** Parses one attributed notification while its source and brand are enabled. */
interface VoiceAdapter {
    enum Kind { TEST, OPEN_CONFIRMATION, CONTROL }

    record Notice(String sourcePackage, String key, long postedAt,
                  CharSequence text, CharSequence bigText, CharSequence title) {}

    record Proposal(ModuleRegistry.Voice source, String namespace, Kind kind, CarAction action,
                    ControlDirection direction, LynkConfirmation toggle, String label, String matchedField,
                    long postedAt) {
        String directionBlock(ControlDirection current) {
            return direction == null || direction == current
                    ? "" : MiHomeVoice.formatDirectionBlockMessage(namespace, action, direction, label, current);
        }
    }

    Proposal parse(BrandConfig brand, Notice notice);
}
