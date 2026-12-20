package com.ypemc.messagesotpenhance;

import org.luckypray.dexkit.DexKitBridge;

/** Bind only to the selected host's own classes and APK. */
final class HostCode {
    private HostCode() {}

    static Class<?> load(ClassLoader loader, String name) throws ClassNotFoundException {
        if (loader == null) throw new ClassNotFoundException(name);
        Class<?> cls = Class.forName(name, false, loader);
        if (cls.getClassLoader() != loader) throw new ClassNotFoundException(name);
        return cls;
    }

    static DexKitBridge open(String apk) {
        System.loadLibrary("dexkit");
        DexKitBridge bridge = DexKitBridge.create(apk);
        try {
            bridge.setThreadNum(3);
            return bridge;
        } catch (RuntimeException | Error failure) {
            bridge.close();
            throw failure;
        }
    }
}
