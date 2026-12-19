package com.ypemc.messagesotpenhance;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.File;
import java.lang.reflect.Method;

/** Dispatch only to the two verified hosts. Neither branch handles the clipboard. */
public final class MessagesModule extends XposedModule {
    private static final String TAG = "MessagesOTPEnhance";
    private boolean installed;
    private boolean handlesMessages;
    private boolean handlesAsi;
    // Android stores preference listeners weakly. Keep this listener for the process lifetime.
    private SharedPreferences.OnSharedPreferenceChangeListener listener;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        String name = param.getProcessName();
        handlesMessages = GrammarLocator.PACKAGE.equals(name)
                || (GrammarLocator.PACKAGE + ":rcs").equals(name);
        handlesAsi = AsiModel.PACKAGE.equals(name);
    }

    private void configure(Engines engines) {
        try {
            SharedPreferences prefs = getRemotePreferences(Engines.GROUP);
            listener = (source, key) -> {
                if (key != null && !Engines.KEY.equals(key)) return;
                try {
                    String mode = source.getString(Engines.KEY, Engines.DEFAULT);
                    engines.select(mode);
                    log(Log.INFO, TAG, "Active profile: " + Engines.name(mode));
                } catch (RuntimeException ignored) {
                    engines.select(Engines.NATIVE);
                }
            };
            prefs.registerOnSharedPreferenceChangeListener(listener);
            listener.onSharedPreferenceChanged(prefs, Engines.KEY);
        } catch (RuntimeException | io.github.libxposed.api.error.XposedFrameworkError ignored) {
            engines.select(Engines.DEFAULT);
            log(Log.WARN, TAG, "Remote settings unavailable. Using 2FHey.");
        }
    }

    @Override
    public synchronized void onPackageReady(PackageReadyParam param) {
        if ((!handlesMessages && !handlesAsi) || installed || !param.isFirstPackage()) return;
        String expected = handlesAsi ? AsiModel.PACKAGE : GrammarLocator.PACKAGE;
        if (!expected.equals(param.getPackageName())) return;
        try {
            ApplicationInfo app = param.getApplicationInfo();
            if (!expected.equals(app.packageName) || app.sourceDir == null) return;
            if (handlesAsi) {
                installed = AsiHooks.install(this, app.sourceDir, param.getClassLoader());
                log(installed ? Log.INFO : Log.WARN, TAG, installed
                        ? "Notification adapter loaded." : "Unverified ASI build. Keeping system suggestions.");
                return;
            }
            File dir = app.dataDir == null ? null : new File(app.dataDir, "code_cache");
            Method loader = LocatorCache.locate(new File(app.sourceDir), dir,
                    param.getClassLoader(), GrammarLocator::scan);
            if (loader == null) {
                log(Log.WARN, TAG, "No unique compatible rule loader. Using original rules.");
                return;
            }
            Engines engines = new Engines();
            configure(engines);
            hook(loader).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                byte[] original = (byte[]) chain.getArg(0);
                byte[] combined = engines.apply(original);
                if (combined == original) return chain.proceed();
                return chain.proceed(new Object[]{combined});
            });
            installed = true;
            log(Log.INFO, TAG, "Language extension ready.");
        } catch (Exception | LinkageError | io.github.libxposed.api.error.XposedFrameworkError error) {
            log(Log.WARN, TAG, "Using original rules. " + error.getClass().getSimpleName());
        }
    }
}
