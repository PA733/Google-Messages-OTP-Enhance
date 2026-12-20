package com.ypemc.messagesotpenhance;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.util.Log;

import java.lang.reflect.Constructor;

/**
 * LoadedAPK factory installed only in ASI's cloned PCC ApplicationInfo. It prepares LSPlant
 * before AiaiApplication.onCreate() and delegates every framework factory call when ASI already
 * has its own factory.
 */
public final class PccEntryFactory extends AppComponentFactory {
    private volatile PccState state;
    private volatile AppComponentFactory delegate;
    private volatile Application application;

    public PccEntryFactory() {}

    @Override
    public synchronized ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo info) {
        PccState captured = PccState.fromApplicationInfo(info);
        if (captured != null) state = captured;
        PccState current = state;
        if (delegate == null && current != null && !current.originalFactory.isEmpty()
                && !PccEntryFactory.class.getName().equals(current.originalFactory)) {
            try {
                Class<?> type = Class.forName(current.originalFactory, true, cl);
                Constructor<?> constructor = type.getDeclaredConstructor();
                constructor.setAccessible(true);
                Object instance = constructor.newInstance();
                if (instance instanceof AppComponentFactory) {
                    delegate = (AppComponentFactory) instance;
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                Log.w(AsiHooks.TAG, "Original app factory unavailable. "
                        + failure.getClass().getSimpleName());
            }
        }
        AppComponentFactory currentDelegate = delegate;
        return currentDelegate != null
                ? currentDelegate.instantiateClassLoader(cl, info)
                : super.instantiateClassLoader(cl, info);
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        PccState currentState = state;
        boolean installed = PccBootstrap.install(cl, currentState);
        AppComponentFactory current = delegate;
        Application app = current != null
                ? current.instantiateApplication(cl, className)
                : super.instantiateApplication(cl, className);
        application = app;
        if (!installed && currentState != null) scheduleRetry(cl, currentState, app, 0);
        return app;
    }

    private static void scheduleRetry(ClassLoader loader, PccState state, Application app, int attempt) {
        if (attempt >= 5) return;
        try {
            long delay = Math.min(2000L, 300L << attempt);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (PccBootstrap.install(loader, state)) {
                    // The assistant may already have been created during the retry delay.
                    PccBootstrap.preload(app);
                } else {
                    scheduleRetry(loader, state, app, attempt + 1);
                }
            }, delay);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        AppComponentFactory current = delegate;
        return current != null
                ? current.instantiateActivity(cl, className, intent)
                : super.instantiateActivity(cl, className, intent);
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        AppComponentFactory current = delegate;
        Service service = current != null
                ? current.instantiateService(cl, className, intent)
                : super.instantiateService(cl, className, intent);
        // Both ASI's notification assistant and its listener use this base class. Their
        // Service contexts aren't attached yet, but the host Application is ready.
        if (service instanceof NotificationListenerService) PccBootstrap.preload(application);
        return service;
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        AppComponentFactory current = delegate;
        return current != null
                ? current.instantiateReceiver(cl, className, intent)
                : super.instantiateReceiver(cl, className, intent);
    }

    @Override
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        AppComponentFactory current = delegate;
        return current != null
                ? current.instantiateProvider(cl, className)
                : super.instantiateProvider(cl, className);
    }
}
