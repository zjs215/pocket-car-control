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
import java.util.concurrent.atomic.AtomicBoolean;

final class ParkingSmoke {
    static void run(Context context) throws Exception {
        File file = ParkingPhoto.create(context);
        if (!ParkingPhoto.uri(context, file).getAuthority().endsWith(".parking")) throw new AssertionError("provider");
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
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean recognized = new AtomicBoolean();
        ParkingPhoto.read(file, candidates -> {
            recognized.set(candidates.contains(new ParkingSigns.Candidate("B2", "C", "058")));
            done.countDown();
        });
        if (!done.await(150, TimeUnit.SECONDS)) throw new AssertionError("timed out waiting for ML Kit");
        if (!recognized.get() || file.exists()) {
            throw new AssertionError("recognition=" + recognized.get() + ", fileExists=" + file.exists());
        }
    }
}
