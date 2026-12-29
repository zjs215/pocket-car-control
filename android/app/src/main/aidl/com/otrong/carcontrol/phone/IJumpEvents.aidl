package com.otrong.carcontrol.phone;
import android.app.PendingIntent;
interface IJumpEvents {
    PendingIntent relay(int displayId);
    oneway void removalChecked(boolean clean);
    oneway void stopped(int phase);
}
