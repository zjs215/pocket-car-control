package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class ParkingPhoto {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final int MAX_SIDE = 1920;

    enum Status {
        RECOGNIZED,
        NO_MATCH,
        ENGINE_MISSING,
        FAILED
    }

    static final class RecognitionResult {
        final Status status;
        final List<ParkingSigns.Candidate> candidates;
        final String message;

        RecognitionResult(Status status, List<ParkingSigns.Candidate> candidates, String message) {
            this.status = status;
            this.candidates = candidates == null
                    ? Collections.<ParkingSigns.Candidate>emptyList()
                    : Collections.unmodifiableList(candidates);
            this.message = message == null ? "" : message;
        }
    }

    static ExecutorService executor() {
        return WORK;
    }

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

    static void read(Context context, File photo, Consumer<RecognitionResult> callback) {
        readWithProvider(context, photo, ParkingOcrEngine.activeProvider(), callback);
    }

    static void readWithProvider(Context context,
                                 File photo,
                                 ParkingOcrProvider provider,
                                 Consumer<RecognitionResult> callback) {
        final Context appContext = context == null ? null : context.getApplicationContext();
        WORK.execute(() -> {
            Bitmap image = null;
            RecognitionResult outcome;
            try {
                if (provider == null || (ParkingOcrEngine.needsReadinessCheck(provider)
                        && !provider.isReady(appContext))) {
                    throw new ParkingOcrEngine.MissingEngineException();
                }
                image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(photo), (decoder, info, source) -> {
                    int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    decoder.setTargetSampleSize(Math.max(1, (max + MAX_SIDE - 1) / MAX_SIDE));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                String text = provider.recognizeText(appContext, image);
                List<ParkingSigns.Candidate> signs = ParkingSigns.parse(text);
                if (signs.isEmpty()) {
                    outcome = new RecognitionResult(
                            Status.NO_MATCH,
                            signs,
                            "未找到清晰车位号，请重拍或手动填写。");
                } else {
                    outcome = new RecognitionResult(
                            Status.RECOGNIZED,
                            signs,
                            "选择识别结果填入，核对后再保存。");
                }
            } catch (ParkingOcrEngine.MissingEngineException missing) {
                outcome = new RecognitionResult(
                        Status.ENGINE_MISSING,
                        Collections.<ParkingSigns.Candidate>emptyList(),
                        "离线识别引擎尚未就绪，请先下载引擎或手动填写车位号。");
            } catch (Exception | OutOfMemoryError unavailable) {
                if (unavailable instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                outcome = new RecognitionResult(
                        Status.FAILED,
                        Collections.<ParkingSigns.Candidate>emptyList(),
                        "本机识别未能完成，请重拍或手动填写车位号。");
            } finally {
                if (image != null) image.recycle();
                if (photo != null) photo.delete();
            }
            final RecognitionResult finalOutcome = outcome;
            new Handler(Looper.getMainLooper()).post(() -> callback.accept(finalOutcome));
        });
    }
}
