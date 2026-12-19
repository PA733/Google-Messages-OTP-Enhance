package com.ypemc.messagesotpenhance;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** One disposable positive entry per installation. No rule bytes or user data. */
final class LocatorCache {
    private static final String FILE = "messages-otp-languages-v1.idx";

    private LocatorCache() {}

    interface Scanner {
        Method find(String apk, ClassLoader loader) throws ReflectiveOperationException;
    }

    static Method locate(File apk, File codeCache, ClassLoader loader, Scanner scanner)
            throws ReflectiveOperationException {
        File index = codeCache == null ? null : new File(codeCache, FILE);
        String key = index == null ? null : fingerprint(apk);
        if (key != null && index.isFile() && index.length() <= 4096) {
            try (DataInputStream in = new DataInputStream(Files.newInputStream(index.toPath()))) {
                if (key.equals(in.readUTF())) {
                    String owner = in.readUTF();
                    String name = in.readUTF();
                    if (in.read() == -1) {
                        Method hit = GrammarLocator.resolve(loader, owner, name);
                        if (hit != null) return hit;
                    }
                }
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Re-scan on a partial, invalid or stale entry.
            }
        }
        Method method = scanner.find(apk.getPath(), loader);
        if (method != null && key != null) save(index, key, method);
        return method;
    }

    static String fingerprint(File apk) {
        // The install path changes across updates. Check DEX CRCs too for factory/system paths.
        try (ZipFile zip = new ZipFile(apk)) {
            StringBuilder key = new StringBuilder(apk.getPath())
                    .append('|').append(apk.length()).append('|').append(apk.lastModified());
            for (int i = 1; ; i++) {
                ZipEntry entry = zip.getEntry(i == 1 ? "classes.dex" : "classes" + i + ".dex");
                if (entry == null) return i == 1 ? null : key.toString();
                key.append('|').append(entry.getCrc());
            }
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private static void save(File index, String key, Method method) {
        File dir = index.getParentFile();
        File temp = null;
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            temp = File.createTempFile(FILE, ".tmp", dir);
            try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(temp.toPath()))) {
                out.writeUTF(key);
                out.writeUTF(method.getDeclaringClass().getName());
                out.writeUTF(method.getName());
            }
            Files.move(temp.toPath(), index.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            temp = null;
        } catch (IOException | SecurityException ignored) {
            // Storage can be unavailable during direct boot. Scanning still works.
        } finally {
            if (temp != null) temp.delete();
        }
    }
}
