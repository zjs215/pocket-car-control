package com.otrong.carcontrol.phone;

oneway interface IRearTrustFaceCallback {
    void onFaceAuthResult(int sessionId, int outcomeCode, int vendorCode, String message);
    void onFaceAuthHelp(int sessionId, int helpCode);
}
