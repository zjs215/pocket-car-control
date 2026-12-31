package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.IVolumeKeyCallback;

interface IVolumeKeyMonitor {
    boolean startWatching(in IVolumeKeyCallback callback);
    void stopWatching();
    void destroy();
}
