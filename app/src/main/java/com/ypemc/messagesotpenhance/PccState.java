package com.ypemc.messagesotpenhance;

import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.IBinder;

/** Bootstrap values already injected into this process's cloned ApplicationInfo. */
final class PccState {
    final IBinder channel;
    final String originalFactory;
    final String asiApkPath;
    final String moduleApkPath;

    private PccState(IBinder channel, String originalFactory, String asiApkPath,
                     String moduleApkPath) {
        this.channel = channel;
        this.originalFactory = originalFactory;
        this.asiApkPath = asiApkPath;
        this.moduleApkPath = moduleApkPath;
    }

    static PccState fromApplicationInfo(ApplicationInfo info) {
        if (info == null) return null;
        // system_server also writes the same values into the cloned coreSettings bundle, but the
        // metadata copy is read here so setup uses only public APIs before LSPlant is initialized.
        return fromBundle(info.metaData);
    }

    private static PccState fromBundle(Bundle bundle) {
        if (bundle == null) return null;
        IBinder channel;
        String originalFactory;
        String asiApkPath;
        String moduleApkPath;
        try {
            channel = bundle.getBinder(PccProtocol.KEY_CHANNEL);
            originalFactory = bundle.getString(PccProtocol.KEY_ORIGINAL_FACTORY, "");
            asiApkPath = bundle.getString(PccProtocol.KEY_ASI_APK, "");
            moduleApkPath = bundle.getString(PccProtocol.KEY_MODULE_APK, "");
        } catch (RuntimeException ignored) {
            return null;
        }
        if (channel == null || asiApkPath == null || asiApkPath.isEmpty()) return null;
        return new PccState(channel, originalFactory == null ? "" : originalFactory,
                asiApkPath, moduleApkPath == null ? "" : moduleApkPath);
    }

}
