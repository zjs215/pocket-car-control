package com.otrong.carcontrol.installer;

import java.io.IOException;

class InstallFailure extends IOException {
    private final boolean signatureConflict;

    InstallFailure(String message) {
        this(message, false);
    }

    InstallFailure(String message, boolean signatureConflict) {
        super(message);
        this.signatureConflict = signatureConflict;
    }

    InstallFailure(String message, Throwable cause) {
        super(message, cause);
        this.signatureConflict = false;
    }

    boolean isSignatureConflict() {
        return signatureConflict;
    }
}
