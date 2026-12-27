package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class ParkingSmoke {
    static void run(Context context) throws Exception {
        File missingEnginePhoto = writeSampleSignPhoto(context);
        if (!ParkingPhoto.uri(context, missingEnginePhoto).getAuthority().endsWith(".parking")) {
            throw new AssertionError("provider");
        }
        ParkingOcrProvider unready = new ParkingOcrProvider() {
            @Override public String id() { return "smoke-unready"; }
            @Override public boolean isReady(Context ctx) { return false; }
            @Override public String recognizeText(Context ctx, Bitmap bitmap) { return ""; }
        };
        CountDownLatch missingDone = new CountDownLatch(1);
        AtomicReference<ParkingPhoto.RecognitionResult> missingResult = new AtomicReference<>();
        ParkingPhoto.readWithProvider(context, missingEnginePhoto, unready, outcome -> {
            missingResult.set(outcome);
            missingDone.countDown();
        });
        if (!missingDone.await(30, TimeUnit.SECONDS)) {
            throw new AssertionError("timed out waiting for unready provider");
        }
        if (missingResult.get() == null
                || missingResult.get().status != ParkingPhoto.Status.ENGINE_MISSING
                || missingEnginePhoto.exists()) {
            throw new AssertionError("missingEngine cleanup failed");
        }

        File file = writeSampleSignPhoto(context);
        ParkingOcrProvider fixtureProvider = new ParkingOcrProvider() {
            @Override public String id() { return "smoke-fixture"; }
            @Override public boolean isReady(Context ctx) { return true; }
            @Override public String recognizeText(Context ctx, Bitmap bitmap) {
                if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
                    throw new AssertionError("invalid decoded bitmap");
                }
                return "B2 C-058";
            }
        };
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ParkingPhoto.RecognitionResult> recognized = new AtomicReference<>();
        ParkingPhoto.readWithProvider(context, file, fixtureProvider, outcome -> {
            recognized.set(outcome);
            done.countDown();
        });
        if (!done.await(30, TimeUnit.SECONDS)) {
            throw new AssertionError("timed out waiting for pluggable OCR provider");
        }
        ParkingPhoto.RecognitionResult out = recognized.get();
        boolean matched = out != null
                && out.status == ParkingPhoto.Status.RECOGNIZED
                && out.candidates.contains(new ParkingSigns.Candidate("B2", "C", "058"));
        if (!matched || file.exists()) {
            throw new AssertionError("recognition=" + matched + ", fileExists=" + file.exists());
        }
    }

    private static File writeSampleSignPhoto(Context context) throws Exception {
        File file = ParkingPhoto.create(context);
        Bitmap sign = Bitmap.createBitmap(1600, 560, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sign);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(215);
        paint.setColor(Color.BLACK);
        canvas.drawText("B2 C-058", 120, 360, paint);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            sign.compress(Bitmap.CompressFormat.JPEG, 98, stream);
        }
        sign.recycle();
        return file;
    }
}
