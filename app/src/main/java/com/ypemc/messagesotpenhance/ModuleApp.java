package com.ypemc.messagesotpenhance;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** The settings app receives the official framework service, never the SMS process. */
public final class ModuleApp extends Application implements XposedServiceHelper.OnServiceListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    XposedService service;
    Runnable changed;

    @Override public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override public void onServiceBind(XposedService value) {
        handler.post(() -> {
            service = value;
            if (changed != null) changed.run();
        });
    }

    @Override public void onServiceDied(XposedService value) {
        handler.post(() -> {
            if (service == value) {
                service = null;
                if (changed != null) changed.run();
            }
        });
    }
}
