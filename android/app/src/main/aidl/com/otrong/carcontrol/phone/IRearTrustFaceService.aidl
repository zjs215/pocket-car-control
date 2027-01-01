package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.IRearTrustFaceCallback;

interface IRearTrustFaceService {
    int checkEnrolledFaceStatus();
    void startAuthenticate(int sessionId, IRearTrustFaceCallback callback);
    void cancelAuthenticate(int sessionId);
}
