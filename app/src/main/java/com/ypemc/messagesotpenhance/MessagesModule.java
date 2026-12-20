package com.ypemc.messagesotpenhance;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.File;
import java.lang.reflect.Method;

/** Route each scope to its own adapter. No branch handles the clipboard. */
public final class MessagesModule extends XposedModule {
    private static final String TAG = "MessagesOTPEnhance";
    private boolean installed;
    private boolean handlesMessages;
    private String assistantProcess;
    private boolean handlesSystem;
    // Android stores preference listeners weakly. Keep this listener for the process lifetime.
    private SharedPreferences.OnSharedPreferenceChangeListener listener;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        String name = param.getProcessName();
        handlesMessages = GrammarLocator.PACKAGE.equals(name)
                || (GrammarLocator.PACKAGE + ":rcs").equals(name);
        if (NotificationTargets.direct(Build.VERSION.SDK_INT, name)) assistantProcess = name;
        log(Log.INFO, TAG, "Module loaded.");
    }

    private void configure(Engines engines) {
        try {
            SharedPreferences prefs = getRemotePreferences(Engines.GROUP);
            listener = (source, key) -> {
                if (!Engines.affectsSelection(key)) return;
                try {
                    String mode = Engines.selection(source);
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
    public synchronized void onSystemServerStarting(SystemServerStartingParam param) {
        if (handlesSystem) return;
        handlesSystem = true;
        log(Log.INFO, TAG, "System server starting.");
        SystemServerPcc.install(this, param.getClassLoader());
    }

    @Override
    public synchronized void onPackageReady(PackageReadyParam param) {
        if (installed || !param.isFirstPackage()) return;
        String expected = handlesMessages ? GrammarLocator.PACKAGE : assistantProcess;
        if (expected == null) return;
        if (!expected.equals(param.getPackageName())) return;
        try {
            ApplicationInfo app = param.getApplicationInfo();
            if (!expected.equals(app.packageName) || app.sourceDir == null) return;
            if (!handlesMessages) {
                installed = DirectNotificationRuntime.install(this, app, param.getClassLoader());
                log(installed ? Log.INFO : Log.WARN, TAG, installed
                        ? "Notification adapter ready."
                        : "No compatible notification adapter. Keeping system suggestions.");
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
