package com.otrong.carcontrol.phone;

import android.os.Handler;

final class HuaweiWatchPreviewFactory {
    private HuaweiWatchPreviewFactory() {}

    static HuaweiWatchPreview open(GarageApp app, Handler handler, Runnable onChange) {
        return new HuaweiWatchStatusLink(app, handler, onChange);
    }
}
