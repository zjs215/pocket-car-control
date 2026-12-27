package com.otrong.carcontrol.ocr;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;

/**
 * Reflection bridge entrypoint compiled into {@code classes.dex} inside {@code .ocrpack}.
 *
 * <p>Uses exclusively standard Android / JDK types ({@link Context}, {@link File},
 * {@link Bitmap}, {@link String}) so that dynamically loaded packs remain binary-compatible
 * across R8-minified host app releases without classloader coupling.
 */
public final class OcrPackEntry {
    private static final String LIB_NAME = "parking_rapidocr";
    private static final String REQUIRED_ABI = "arm64-v8a";
    private static volatile boolean nativeLoaded;

    private OcrPackEntry() {}

    public static String recognize(Context context, File modelsDir, Bitmap bitmap) {
        if (modelsDir == null || !modelsDir.isDirectory()) {
            throw new IllegalArgumentException("OCR modelsDir is missing: " + modelsDir);
        }
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return "";
        }
        ensureNativeLoaded(modelsDir);

        Bitmap softwareArgb = null;
        Bitmap target = bitmap;
        if (bitmap.getConfig() != Bitmap.Config.ARGB_8888) {
            softwareArgb = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (softwareArgb == null) {
                throw new IllegalStateException("Unable to convert bitmap to software ARGB_8888");
            }
            target = softwareArgb;
        }
        try {
            int cpus = Runtime.getRuntime().availableProcessors();
            int threads = Math.max(1, Math.min(4, cpus));
            String raw = nativeRecognize(modelsDir.getAbsolutePath(), target, threads);
            return raw == null ? "" : raw;
        } finally {
            if (softwareArgb != null) {
                softwareArgb.recycle();
            }
        }
    }

    private static void ensureNativeLoaded(File modelsDir) {
        if (nativeLoaded) {
            return;
        }
        synchronized (OcrPackEntry.class) {
            if (nativeLoaded) {
                return;
            }
            try {
                System.loadLibrary(LIB_NAME);
                nativeLoaded = true;
                return;
            } catch (UnsatisfiedLinkError primaryFailure) {
                File packRoot = modelsDir.getParentFile();
                if (packRoot != null) {
                    File explicitSo = new File(
                            new File(new File(packRoot, "lib"), REQUIRED_ABI),
                            "lib" + LIB_NAME + ".so");
                    if (explicitSo.isFile()) {
                        System.load(explicitSo.getAbsolutePath());
                        nativeLoaded = true;
                        return;
                    }
                }
                throw primaryFailure;
            }
        }
    }

    private static native String nativeRecognize(String modelsDirPath, Bitmap argbBitmap, int numThreads);
}
