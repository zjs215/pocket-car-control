package com.otrong.carcontrol.phone;
import android.app.PendingIntent;
interface IJumpEvents {
    PendingIntent relay(int displayId);
    oneway void removalChecked(boolean clean);
    oneway void stopped(int phase);
    // Progress contains no display content or launch capability. Keep existing transaction IDs.
    const int OPEN = 1;
    const int PROBE = 2;
    const int CREATING = 3;
    const int VALIDATING = 4;
    const int SENDING = 5;
    const int SENT = 6;
    oneway void progress(int stage);
}
