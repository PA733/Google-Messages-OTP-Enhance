package com.ypemc.messagesotpenhance;

import android.os.Build;
import android.util.Log;

/** One-shot setup of the LSPlant-backed ASI adapter inside the isolated PCC process. */
final class PccBootstrap {
    private static boolean installed;
    private static boolean failureLogged;

    private PccBootstrap() {}

    static synchronized boolean install(ClassLoader loader, PccState state) {
        if (installed) return true;
        try {
            if (Build.VERSION.SDK_INT != 37 || state == null || state.channel == null
                    || state.asiApkPath.isEmpty()) {
                if (!failureLogged) {
                    Log.w(AsiHooks.TAG, "PCC bootstrap unavailable.");
                    failureLogged = true;
                }
                return false;
            }
            PccAsiRuntime runtime = new PccAsiRuntime(state.channel);
            boolean ok = AsiHooks.install(runtime, state.asiApkPath, loader);
            if (ok) {
                installed = true;
                Log.i(AsiHooks.TAG, "PCC notification adapter ready.");
                return true;
            }
            if (!failureLogged) {
                Log.w(AsiHooks.TAG, "Unverified ASI build. Keeping system suggestions.");
                failureLogged = true;
            }
            return false;
        } catch (Exception | LinkageError failure) {
            if (!failureLogged) {
                Log.w(AsiHooks.TAG, "PCC hook setup unavailable. "
                        + failure.getClass().getSimpleName());
                failureLogged = true;
            }
            return false;
        }
    }
}
