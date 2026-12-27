package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;

/**
 * Pluggable local OCR provider for parking sign recognition.
 *
 * <p>Decouples the main phone APK from heavy bundled OCR native libraries and models
 * so that domestic GMS-free ROMs (HyperOS / HarmonyOS / ColorOS / OriginOS) can download
 * a verified arm64-v8a offline OCR engine pack on demand into app-private storage.
 */
public interface ParkingOcrProvider {
    String id();

    boolean isReady(Context context);

    String recognizeText(Context context, Bitmap bitmap) throws Exception;
}
