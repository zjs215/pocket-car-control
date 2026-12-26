package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class ParkingPhoto {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final int MAX_SIDE = 1920;

    static File directory(Context context) {
        return new File(context.getCacheDir(), "parking-camera");
    }

    static File create(Context context) throws IOException {
        File directory = directory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
        File[] leftovers = directory.listFiles();
        if (leftovers != null) {
            for (File file : leftovers) {
                if (System.currentTimeMillis() - file.lastModified() > 86400000L) file.delete();
            }
        }
        return File.createTempFile("sign-", ".jpg", directory);
    }

    static Uri uri(Context context, File file) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".parking", file);
    }

    static void read(File photo, Consumer<List<ParkingSigns.Candidate>> callback) {
        WORK.execute(() -> {
            Bitmap image = null;
            TextRecognizer recognizer = null;
            List<ParkingSigns.Candidate> signs = List.of();
            try {
                image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(photo), (decoder, info, source) -> {
                    int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    decoder.setTargetSampleSize(Math.max(1, (max + MAX_SIDE - 1) / MAX_SIDE));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                String text = Tasks.await(recognizer.process(InputImage.fromBitmap(image, 0))).getText();
                signs = ParkingSigns.parse(text);
            } catch (Exception | OutOfMemoryError unavailable) {
                if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            } finally {
                if (image != null) image.recycle();
                photo.delete();
                if (recognizer != null) recognizer.close();
            }
            List<ParkingSigns.Candidate> result = signs;
            new Handler(Looper.getMainLooper()).post(() -> callback.accept(result));
        });
    }
}
