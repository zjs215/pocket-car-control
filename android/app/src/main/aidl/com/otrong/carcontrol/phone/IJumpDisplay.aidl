package com.otrong.carcontrol.phone;
import com.otrong.carcontrol.phone.IJumpEvents;
interface IJumpDisplay {
    oneway void open(IJumpEvents status, boolean checkRemoval) = 0;
    oneway void warmup() = 1;
    oneway void destroy() = 16777114;
}
