package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.os.Handler;

interface HuaweiWatchPreview {
    static HuaweiWatchPreview open(GarageApp app, Handler handler, Runnable onChange) {
        return HuaweiWatchPreviewFactory.open(app, handler, onChange);
    }

    void setForeground(boolean foreground);
    boolean active();
    void start();
    void stop();
    String status();
    boolean canAuthorize();
    void authorize(Activity activity);
}
