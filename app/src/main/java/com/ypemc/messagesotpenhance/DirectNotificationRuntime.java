package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import java.io.InputStream;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Ordinary, explicitly scoped assistant processes can use LSPosed directly. */
final class DirectNotificationRuntime implements AsiHooks.Runtime {
    private final XposedModule module;
    private SharedPreferences.OnSharedPreferenceChangeListener listener;

    private DirectNotificationRuntime(XposedModule module) {
        this.module = module;
    }

    static boolean install(XposedModule module, ApplicationInfo app, ClassLoader loader)
            throws Exception {
        String name = app.packageName;
        int system = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        if (!NotificationTargets.direct(Build.VERSION.SDK_INT, name)
                || !NotificationTargets.primaryUser() || app.uid != Process.myUid()
                || (app.flags & system) == 0) return false;

        DirectNotificationRuntime runtime = new DirectNotificationRuntime(module);
        if (NotificationTargets.extServices(name)) {
            return ExtHooks.install(runtime, name, loader,
                    (context, bytes) -> ExtClassifier.create(context, loader, bytes)) != null;
        }
        // ASI must actually contain both sides. Being the system classifier alone is
        // insufficient and never authorizes a request from an ExtServices assistant.
        AsiHooks hooks = AsiHooks.install(runtime, app.sourceDir, loader);
        if (hooks == null) return false;
        try {
            Class<?> assistant = HostCode.load(loader,
                    "com.google.android.apps.miphone.aiai.common.notification.service.AiAiNotificationAssistantService");
            Method created = assistant.getDeclaredMethod("onCreate");
            runtime.hook(created, chain -> {
                Object result = chain.proceed();
                if (chain.thisObject() instanceof Context service) hooks.preload(service);
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            // The classifier service's onCreate and request hooks also start the subscription.
            runtime.log(Log.INFO, AsiHooks.TAG, "Using classifier service preload.");
        }
        return true;
    }

    @Override public AsiHooks.Unregister hook(Method method, AsiHooks.Interceptor interceptor) {
        XposedInterface.HookHandle handle = module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> interceptor.intercept(new AsiHooks.Chain() {
                    @Override public Object thisObject() { return chain.getThisObject(); }
                    @Override public Object arg(int index) { return chain.getArg(index); }
                    @Override public Object proceed() throws Throwable { return chain.proceed(); }
                    @Override public Object proceedWith(Object instance) throws Throwable {
                        return chain.proceedWith(instance);
                    }
                }));
        return handle::unhook;
    }

    @Override public void log(int priority, String tag, String message) {
        module.log(priority, tag, message);
    }

    @Override public void subscribe(Context app, AsiHooks.ConfigObserver observer) {
        SharedPreferences prefs = module.getRemotePreferences(Engines.GROUP);
        listener = (source, key) -> {
            if (Engines.affectsSelection(key)) {
                observer.update(context -> model(context, Engines.selection(source)));
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(listener);
        listener.onSharedPreferenceChanged(prefs, Engines.KEY);
    }

    static byte[] model(Context app, String selection) throws Exception {
        if (AsiModel.patterns(selection) == null) return null;
        if (NotificationTargets.extServices(app.getPackageName())) {
            try (InputStream file = app.getAssets().open(AsiModel.ASSET)) {
                return AsiModel.buildForExtServices(file, selection);
            }
        }
        if (!AsiModel.PACKAGE.equals(app.getPackageName())) return null;
        try {
            return AsiHost.modelBytes(app, selection);
        } catch (PackageManager.NameNotFoundException absent) {
            Context ext = app.createPackageContext(NotificationTargets.AOSP, 0);
            try (InputStream file = ext.getAssets().open(AsiModel.ASSET)) {
                return AsiModel.build(file, selection);
            }
        }
    }
}
