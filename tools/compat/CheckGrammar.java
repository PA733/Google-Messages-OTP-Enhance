package com.ypemc.messagesotpenhance;

import android.os.Looper;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;

/**
 * Standalone ART compatibility check. Never install historical builds.
 * Load an isolated class loader. Call ONLY the rule compiler, with synthetic configuration.
 */
public final class CheckGrammar {
    // Protobuf: one expression (x), capture 1.
    private static final byte[] SEED = {10, 7, 10, 3, '(', 'x', ')', 16, 1};

    public static void main(String[] args) {
        try {
            if (args.length < 2) throw new IllegalArgumentException("Expected scratch directory and APK");
            Looper.prepareMainLooper();
            File cache = new File(args[0], "check-cache");
            int failures = 0;
            for (int i = 1; i < args.length; i++) {
                try {
                    check(cache, new File(args[i]));
                } catch (Throwable exception) {
                    failures++;
                    exception.printStackTrace(System.err);
                }
            }
            if (failures != 0) System.exit(1);
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void check(File cache, File apk) throws Exception {
        ClassLoader app = new PathClassLoader(apk.getPath(), ClassLoader.getSystemClassLoader().getParent());
        long start = System.nanoTime();
        Method found = LocatorCache.locate(apk, cache, app, GrammarLocator::scan);
        long scan = System.nanoTime() - start;
        if (found == null) throw new AssertionError("No unique match: " + apk.getName());
        start = System.nanoTime();
        Method warm = LocatorCache.locate(apk, cache, app, (path, loader) -> {
            throw new AssertionError("Cache miss for " + apk.getName());
        });
        long hit = System.nanoTime() - start;
        if (!found.equals(warm)) throw new AssertionError("Different cached method");
        System.out.printf(Locale.ROOT, "%s %s.%s([B)Z lookup=%.1f ms warm=%.1f ms%n",
                apk.getName(), found.getDeclaringClass().getName(), found.getName(), scan / 1E6, hit / 1E6);

        byte[] original = SEED.clone();
        GrammarExtension extension = new GrammarExtension();
        byte[] extended = extension.extend(original);
        if (!Arrays.equals(original, SEED) || extended.length <= SEED.length || !Arrays.equals(
                Arrays.copyOfRange(extended, extended.length - SEED.length, extended.length), SEED))
            throw new AssertionError("Original grammar must remain available");
        if (!Arrays.equals(extended, extension.extend(extended.clone())))
            throw new AssertionError("Extension applied twice");
        Constructor<?>[] ctors = found.getDeclaringClass().getDeclaredConstructors();
        if (ctors.length != 1) throw new AssertionError("Ambiguous fixture constructor");
        ctors[0].setAccessible(true);
        found.setAccessible(true);
        // Some builds report success after a parse error if *prior* rules are still cached.
        // Try the extended grammar on a fresh instance so a rejection cannot pass unnoticed.
        Object[] dependencies = new Object[ctors[0].getParameterCount()];
        Object baseline = ctors[0].newInstance(dependencies);
        Object compiler = ctors[0].newInstance(dependencies);
        if (!Boolean.TRUE.equals(found.invoke(baseline, SEED.clone()))
                || !Boolean.TRUE.equals(found.invoke(compiler, extended))
                || !Boolean.TRUE.equals(found.invoke(compiler, extended.clone()))) {
            throw new AssertionError("Grammar refused");
        }
        System.out.println("  rule loader accepted original, extended, and repeated configurations");
    }
}
