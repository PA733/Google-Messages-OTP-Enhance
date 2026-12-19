package com.ypemc.messagesotpenhance;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import java.util.function.Consumer;

/** One explicit, time-limited vocabulary request initiated in the foreground settings UI. */
final class PluginClient implements ServiceConnection {
    private final Context context;
    private final ComponentName component;
    private final int uid;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> finish(null);
    private boolean bound;
    private Consumer<String> consumer;

    PluginClient(Context context, ServiceInfo info) {
        this.context = context;
        component = new ComponentName(info.packageName, info.name);
        uid = info.applicationInfo.uid;
    }

    void fetch(Consumer<String> result) {
        consumer = result;
        try {
            Intent request = new Intent(PluginRules.ACTION).setComponent(component);
            bound = context.bindService(request, this, Context.BIND_AUTO_CREATE);
            if (bound) {
                main.postDelayed(timeout, 4000);
                return;
            }
        } catch (RuntimeException ignored) {
            // Service removed or disabled while the settings page was open.
        }
        finish(null);
    }

    void cancel() {
        consumer = null;
        main.removeCallbacks(timeout);
        if (bound) {
            bound = false;
            context.unbindService(this);
        }
    }

    private void finish(String result) {
        Consumer<String> callback = consumer;
        cancel();
        if (callback != null) callback.accept(result);
    }

    @Override public void onServiceConnected(ComponentName name, IBinder service) {
        if (!bound || !component.equals(name)) return;
        Messenger reply = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (!bound || message.sendingUid != uid) return true;
            String result = null;
            try {
                if (message.what == PluginRules.REPLY && message.arg1 == PluginRules.VERSION) {
                    String data = message.getData().getString(PluginRules.EXTRA);
                    result = Engines.external(component.flattenToString(), data);
                }
            } catch (RuntimeException ignored) {
                // Malformed reply or unsupported language profile.
            }
            finish(result);
            return true;
        }));
        Message msg = Message.obtain(null, PluginRules.REQUEST, PluginRules.VERSION, 0);
        msg.replyTo = reply;
        try {
            new Messenger(service).send(msg);
        } catch (RemoteException | RuntimeException ignored) {
            finish(null);
        }
    }

    @Override public void onServiceDisconnected(ComponentName name) { finish(null); }
    @Override public void onNullBinding(ComponentName name) { finish(null); }
    @Override public void onBindingDied(ComponentName name) { finish(null); }
}
