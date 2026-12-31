package com.otrong.carcontrol.phone;

// Closed operations only. No command, intent, settings key or arbitrary duration crosses this boundary.
interface ITripSupport {
    int prepare(String pkg, int uid, int route, boolean idle, long deadline, String approvedSsid) = 0;
    boolean release() = 1;
    boolean recover(String pkg, int uid, int route) = 2;
    int standby(String pkg, int uid) = 4;
    int setPackageFrozen(String pkg, int uid, boolean freeze) = 5;
    oneway void destroy() = 16777114;
}
