package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class BrandCatalogCancelAndDisarmGuardTest {

    @Test public void closeQuietlySwallowsUncheckedOkHttpAsyncTimeoutIllegalStateException() {
        // Reproduces FB-261224-DE3W crash on pool-11-thread-1:
        // java.lang.IllegalStateException: Unbalanced enter/exit at com.android.okhttp.okio.AsyncTimeout.enter
        AtomicBoolean invoked = new AtomicBoolean(false);
        Closeable throwingStream = () -> {
            invoked.set(true);
            throw new IllegalStateException("Unbalanced enter/exit");
        };
        BrandResourceCenter.TaskHandle.closeQuietly(throwingStream);
        assertTrue(invoked.get());

        BrandResourceCenter.TaskHandle handle = new BrandResourceCenter.TaskHandle(
                1, 1, BrandResourceCenter.TaskKind.DOWNLOAD_PACK, "LYNKCO", 1);
        try {
            handle.attachCloseable(() -> {
                throw new IllegalStateException("Unbalanced enter/exit");
            });
        } catch (IOException unexpected) {
            fail("attachCloseable should not fail before cancel");
        }
        Closeable cancelled = handle.cancel();
        assertNotNull(cancelled);
        BrandResourceCenter.TaskHandle.closeQuietly(cancelled);
    }

    @Test public void fetchCancelHookDisconnectsSocketWithoutCrossThreadInputStreamClose() throws Exception {
        CountDownLatch enteredRead = new CountDownLatch(1);
        CountDownLatch disconnectedLatch = new CountDownLatch(1);
        AtomicReference<Thread> readerThreadRef = new AtomicReference<>();
        AtomicBoolean foreignCloseDetected = new AtomicBoolean(false);
        AtomicBoolean ownerClosedCleanly = new AtomicBoolean(false);
        AtomicReference<Closeable> activeStream = new AtomicReference<>();
        AtomicReference<Throwable> cancelThreadFailure = new AtomicReference<>();

        URL baseUrl = new URL("https", "otrong.com", 443, "/brands/catalog.json", new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    @Override public void connect() {}

                    @Override public int getResponseCode() {
                        return 200;
                    }

                    @Override public long getContentLengthLong() {
                        return 128L;
                    }

                    @Override public void disconnect() {
                        disconnectedLatch.countDown();
                    }

                    @Override public boolean usingProxy() {
                        return false;
                    }

                    @Override public InputStream getInputStream() {
                        return new InputStream() {
                            @Override public int read() throws IOException {
                                byte[] one = new byte[1];
                                int n = read(one, 0, 1);
                                return n == -1 ? -1 : (one[0] & 0xff);
                            }

                            @Override public int read(byte[] b, int off, int len) throws IOException {
                                readerThreadRef.set(Thread.currentThread());
                                enteredRead.countDown();
                                try {
                                    if (!disconnectedLatch.await(3, TimeUnit.SECONDS)) {
                                        throw new IOException("Timed out waiting for disconnect");
                                    }
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    throw new InterruptedIOException("Interrupted");
                                }
                                throw new IOException("Socket closed");
                            }

                            @Override public void close() {
                                Thread owner = readerThreadRef.get();
                                if (owner != null && Thread.currentThread() != owner) {
                                    foreignCloseDetected.set(true);
                                    throw new IllegalStateException("Unbalanced enter/exit");
                                }
                                ownerClosedCleanly.set(true);
                            }
                        };
                    }
                };
            }
        });

        Thread cancelWorker = new Thread(() -> {
            try {
                assertTrue(enteredRead.await(3, TimeUnit.SECONDS));
                Closeable hook = activeStream.getAndSet(null);
                assertNotNull(hook);
                BrandResourceCenter.TaskHandle.closeQuietly(hook);
            } catch (Throwable t) {
                cancelThreadFailure.set(t);
            }
        }, "test-close-executor");
        cancelWorker.start();

        try {
            BrandCatalog.fetch(baseUrl, BrandCatalog.MAX_BYTES, baseUrl, () -> false, true, activeStream::set);
            fail("Expected IOException after cancellation disconnect");
        } catch (IOException expected) {
            // Expected after disconnect unblocks read()
        }
        cancelWorker.join(3000);

        assertNull(cancelThreadFailure.get());
        assertFalse("InputStream.close() must never run on foreign cancellation thread", foreignCloseDetected.get());
        assertTrue("Owning reader thread try-with-resources must close InputStream", ownerClosedCleanly.get());
        assertNull("finally block must clear active streamHook", activeStream.get());
    }

    @Test public void fetchTranslatesPostAbortRuntimeExceptionIntoInterruptedIOException() throws Exception {
        AtomicReference<Closeable> activeStream = new AtomicReference<>();
        URL baseUrl = new URL("https", "otrong.com", 443, "/brands/catalog.json", new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    @Override public void connect() {}

                    @Override public int getResponseCode() throws IOException {
                        Closeable hook = activeStream.getAndSet(null);
                        assertNotNull(hook);
                        hook.close();
                        throw new IllegalStateException("Unbalanced enter/exit");
                    }

                    @Override public void disconnect() {}

                    @Override public boolean usingProxy() {
                        return false;
                    }

                    @Override public InputStream getInputStream() {
                        return new java.io.ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        });

        try {
            BrandCatalog.fetch(baseUrl, BrandCatalog.MAX_BYTES, baseUrl, () -> false, false, activeStream::set);
            fail("Expected InterruptedIOException");
        } catch (InterruptedIOException expected) {
            assertEquals("请求已取消", expected.getMessage());
            assertTrue(expected.getCause() instanceof IllegalStateException);
        }
    }

    @Test public void manualDisarmPolicyFormatsConfirmationCopyAndExplicitAuditReasons() {
        assertEquals("关闭车控授权", ControlPolicy.manualDisarmConfirmTitle());
        String msg = ControlPolicy.manualDisarmConfirmMessage("领克");
        assertTrue(msg.contains("领克"));
        assertTrue(msg.contains("穿戴控车"));
        assertTrue(msg.contains("米家语音直控"));
        assertTrue(msg.contains("蓝牙钥匙"));

        assertEquals("车控、语音直控与蓝牙钥匙监测已暂停",
                ControlPolicy.formatDisarmEventDetail(""));
        assertEquals("车控、语音直控与蓝牙钥匙监测已暂停",
                ControlPolicy.formatDisarmEventDetail("   "));
        assertEquals("车控、语音直控与蓝牙钥匙监测已暂停 · 手动关闭车控授权",
                ControlPolicy.formatDisarmEventDetail(ControlPolicy.MANUAL_DISARM_REASON));
        assertEquals("车控、语音直控与蓝牙钥匙监测已暂停 · 重新绑定小组件",
                ControlPolicy.formatDisarmEventDetail("重新绑定小组件"));
    }
}
