package com.otrong.carcontrol.phone;

import android.os.BadParcelableException;
import android.os.DeadObjectException;
import android.os.DeadSystemException;
import android.os.ParcelFormatException;
import android.os.RemoteException;
import android.os.TransactionTooLargeException;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure Java 8 regression tests (zero third-party mocking frameworks, zero JDK 9+ APIs) for FB-261229-SEUK:
 * {@code QuickTiles$LockTile.onStartListening -> Tile.updateTile() -> IQSService.updateQsTile}
 * throwing {@code NullPointerException: ServiceInfo.getUid() on a null object reference}.
 */
public final class QuickTilesSafeUpdateTileTest {

    @Test
    public void safeUpdateTileHandlesNullAndCatchesExpectedSystemIpcFailuresIncludingSeukNpe() throws Exception {
        assertFalse(QuickTiles.safeUpdateTile(null));
        assertNull(QuickTiles.safeGetQsTile(null));
        assertFalse(QuickTiles.runTileUpdateSafely(null));
        assertEquals("fallback", QuickTiles.queryTileIpcSafely(null, "fallback"));
        assertFalse(QuickTiles.isExpectedTileIpcFailure(null));

        final AtomicInteger normalRuns = new AtomicInteger(0);
        assertTrue(QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
            @Override
            public void run() {
                normalRuns.incrementAndGet();
            }
        }));
        assertEquals(1, normalRuns.get());
        assertEquals("ok", QuickTiles.queryTileIpcSafely(new QuickTiles.TileIpcQuery<String>() {
            @Override
            public String get() {
                return "ok";
            }
        }, "fallback"));

        // 1. Exact FB-261229-SEUK main-thread Binder IPC NPE from SystemUI IQSService.updateQsTile
        final NullPointerException seukNpe = new NullPointerException(
                "Attempt to invoke virtual method 'int android.content.pm.ServiceInfo.getUid()' on a null object reference");
        assertTrue(QuickTiles.isExpectedTileIpcFailure(seukNpe));
        assertFalse(QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
            @Override
            public void run() {
                throw seukNpe;
            }
        }));
        assertNull(QuickTiles.queryTileIpcSafely(new QuickTiles.TileIpcQuery<Object>() {
            @Override
            public Object get() {
                throw seukNpe;
            }
        }, null));

        // 2. Stale/unregistered tile token IllegalArgumentException & component UID SecurityException
        List<RuntimeException> expectedJdkIpcRuntimes = Arrays.asList(
                new IllegalArgumentException("Tile token not registered"),
                new SecurityException("Package component disabled during updateQsTile"));
        for (final RuntimeException expected : expectedJdkIpcRuntimes) {
            assertTrue(QuickTiles.isExpectedTileIpcFailure(expected));
            assertFalse(QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                @Override
                public void run() {
                    throw expected;
                }
            }));
            assertEquals("safe", QuickTiles.queryTileIpcSafely(new QuickTiles.TileIpcQuery<String>() {
                @Override
                public String get() {
                    throw expected;
                }
            }, "safe"));
        }

        // 3. Android Binder checked RemoteException family & Parcel RuntimeExceptions
        List<Class<? extends RemoteException>> checkedIpcClasses = Arrays.<Class<? extends RemoteException>>asList(
                RemoteException.class,
                DeadObjectException.class,
                DeadSystemException.class,
                TransactionTooLargeException.class);
        for (Class<? extends RemoteException> cls : checkedIpcClasses) {
            final RemoteException ipcError = instantiateAndroidStubException(cls);
            assertTrue(cls.getName(), QuickTiles.isExpectedTileIpcFailure(ipcError));
            assertFalse(cls.getName(), QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                @Override
                public void run() throws RemoteException {
                    throw ipcError;
                }
            }));
            assertEquals("fallback", QuickTiles.queryTileIpcSafely(new QuickTiles.TileIpcQuery<String>() {
                @Override
                public String get() throws RemoteException {
                    throw ipcError;
                }
            }, "fallback"));

            // RuntimeException wrapping a RemoteException (e.g. RemoteException.rethrowFromSystemServer())
            final RuntimeException wrappedRemote = new RuntimeException("System server died", ipcError);
            assertTrue(QuickTiles.isExpectedTileIpcFailure(wrappedRemote));
            assertFalse(QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                @Override
                public void run() {
                    throw wrappedRemote;
                }
            }));
        }

        List<Class<? extends RuntimeException>> parcelRuntimeClasses = Arrays.<Class<? extends RuntimeException>>asList(
                BadParcelableException.class,
                ParcelFormatException.class);
        for (Class<? extends RuntimeException> cls : parcelRuntimeClasses) {
            final RuntimeException parcelError = instantiateAndroidStubException(cls);
            assertTrue(cls.getName(), QuickTiles.isExpectedTileIpcFailure(parcelError));
            assertFalse(cls.getName(), QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                @Override
                public void run() {
                    throw parcelError;
                }
            }));
        }
    }

    @Test
    public void safeUpdateTileRethrowsUnexpectedRuntimeExceptionsAndErrorsWithoutSwallowing() {
        List<RuntimeException> unexpectedBugs = Arrays.asList(
                new IllegalStateException("unexpected state bug"),
                new UnsupportedOperationException("unsupported bug"),
                new ClassCastException("cast bug"),
                new IndexOutOfBoundsException("index bug"),
                new ArithmeticException("math bug"),
                new RuntimeException("generic wrapper with non-IPC cause", new IllegalStateException("inner")));

        for (final RuntimeException bug : unexpectedBugs) {
            assertFalse(bug.getClass().getName(), QuickTiles.isExpectedTileIpcFailure(bug));
            try {
                QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                    @Override
                    public void run() {
                        throw bug;
                    }
                });
                fail("Expected " + bug.getClass().getName() + " to propagate");
            } catch (RuntimeException caught) {
                assertSame(bug, caught);
            }

            try {
                QuickTiles.queryTileIpcSafely(new QuickTiles.TileIpcQuery<String>() {
                    @Override
                    public String get() {
                        throw bug;
                    }
                }, "fallback");
                fail("Expected " + bug.getClass().getName() + " to propagate from queryTileIpcSafely");
            } catch (RuntimeException caught) {
                assertSame(bug, caught);
            }
        }

        final AssertionError fatalAssertion = new AssertionError("invariant broken");
        assertFalse(QuickTiles.isExpectedTileIpcFailure(fatalAssertion));
        try {
            QuickTiles.runTileUpdateSafely(new QuickTiles.TileIpcCall() {
                @Override
                public void run() {
                    throw fatalAssertion;
                }
            });
            fail("Expected AssertionError to propagate");
        } catch (AssertionError caught) {
            assertSame(fatalAssertion, caught);
        }
    }

    @Test
    public void allQuickTileUpdateCallSitesUseSafeWrapperAndTestStaysPureJava8() throws Exception {
        Path mainRoot = resolveRepoDir("android/app/src/main/java");
        final List<String> rawUpdateCalls = new ArrayList<String>();
        Files.walkFileTree(mainRoot, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (file.toString().endsWith(".java")) {
                    String content = readUtf8(file);
                    if (content.contains(".updateTile(")) {
                        rawUpdateCalls.add(file.getFileName().toString());
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });
        assertTrue("Expected zero raw tile.updateTile() calls across main sources, found: " + rawUpdateCalls,
                rawUpdateCalls.isEmpty());

        String quickTilesSrc = readUtf8(resolveRepoFile(
                "android/app/src/main/java/com/otrong/carcontrol/phone/QuickTiles.java"));
        assertTrue(quickTilesSrc.contains("Tile tile = safeGetQsTile(this);"));
        assertTrue(quickTilesSrc.contains("safeUpdateTile(tile);"));
        assertTrue(quickTilesSrc.contains("if (!safeUpdateTile(tile)) {\n                displayedKey = null;\n            }"));
        assertFalse(quickTilesSrc.contains("getQsTile();"));

        // Self-guard: verify this unit test strictly adheres to Java 8 & zero Robolectric rules
        String selfTestSrc = readUtf8(resolveRepoFile(
                "android/app/src/test/java/com/otrong/carcontrol/phone/QuickTilesSafeUpdateTileTest.java"));
        String forbiddenFramework = "org.robo" + "lectric";
        assertFalse(selfTestSrc.contains(forbiddenFramework));
        String regex = "Files\\.read" + "String\\(|Path\\." + "of\\(|List\\." + "of\\(|Map\\."
                + "of\\(|Set\\." + "of\\(|\\.is" + "Blank\\(|\\bv" + "ar\\s+";
        assertFalse("Unit test must remain 100% Java 8 compatible",
                Pattern.compile(regex).matcher(selfTestSrc).find());
    }

    private static final class SerializableThrowableCarrier extends Exception {
        private static final long serialVersionUID = 0L;
    }

    private static <T extends Throwable> T instantiateAndroidStubException(final Class<T> targetClass)
            throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ObjectOutputStream oos = new ObjectOutputStream(bos);
        oos.writeObject(new SerializableThrowableCarrier());
        oos.close();

        ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bos.toByteArray())) {
            @Override
            protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
                ObjectStreamClass desc = super.readClassDescriptor();
                if (SerializableThrowableCarrier.class.getName().equals(desc.getName())) {
                    ObjectStreamClass targetDesc = ObjectStreamClass.lookupAny(targetClass);
                    if (targetDesc != null) {
                        return targetDesc;
                    }
                }
                return desc;
            }
        };
        try {
            return targetClass.cast(ois.readObject());
        } finally {
            ois.close();
        }
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static Path resolveRepoFile(String relativeFromRepoRoot) {
        List<String> candidates = Arrays.asList(
                relativeFromRepoRoot,
                "../" + relativeFromRepoRoot,
                "../../" + relativeFromRepoRoot);
        for (String candidate : candidates) {
            Path path = Paths.get(candidate);
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Unable to locate file " + relativeFromRepoRoot);
    }

    private static Path resolveRepoDir(String relativeFromRepoRoot) {
        List<String> candidates = Arrays.asList(
                relativeFromRepoRoot,
                "../" + relativeFromRepoRoot,
                "../../" + relativeFromRepoRoot);
        for (String candidate : candidates) {
            Path path = Paths.get(candidate);
            if (Files.isDirectory(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Unable to locate directory " + relativeFromRepoRoot);
    }
}
