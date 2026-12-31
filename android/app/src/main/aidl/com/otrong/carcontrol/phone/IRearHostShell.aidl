package com.otrong.carcontrol.phone;

import android.app.PendingIntent;

interface IRearHostShell {
    boolean launchOnDisplay(in PendingIntent ownActivityIntent, int targetDisplayId);
    boolean moveTaskToDisplay(int taskId, int targetDisplayId);
    boolean restoreTaskOnDisplay(int taskId, int targetDisplayId);
    boolean bringExistingHostToFront(in PendingIntent ownActivityIntent, int taskId, int targetDisplayId);
    oneway void destroy();
}
