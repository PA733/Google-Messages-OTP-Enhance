package com.ypemc.messagesotpenhance;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.UserHandle;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.error.XposedFrameworkError;

/**
 * Anonymous Binder living in system_server. It reads the selected LSPosed preferences and
 * ExtServices' verified v103 asset, publishes a read-only memfd model to ASI's PCC process, and
 * never exposes conversation data.
 */
@TargetApi(37)
final class PccModelBridge extends Binder {
    private static final String TAG = "MessagesOTPEnhance";
    private static final boolean API_37 = android.os.Build.VERSION.SDK_INT >= 37;

    private final XposedModule module;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "NotificationModel");
        thread.setDaemon(true);
        return thread;
    });
    private final Object lock = new Object();
    private final CopyOnWriteArrayList<IBinder> callbacks = new CopyOnWriteArrayList<>();

    private byte[] model;
    private boolean ready;
    private long revision;
    private int expectedPccUid;
    private SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener listener;

    PccModelBridge(XposedModule module) {
        this.module = module;
    }

    boolean bindPccUid(int uid) {
        if (!isMainUserPccUid(uid)) return false;
        synchronized (lock) {
            if (expectedPccUid == 0) {
                expectedPccUid = uid;
                return true;
            }
            return expectedPccUid == uid;
        }
    }

    private boolean isMainUserPccUid(int uid) {
        return API_37 && UserHandle.getUserHandleForUid(uid)
                .equals(UserHandle.getUserHandleForUid(0))
                && Process.isPrivateComputeCoreUid(uid);
    }

    private boolean authorized() {
        int uid = Binder.getCallingUid();
        int expected;
        synchronized (lock) {
            expected = expectedPccUid;
        }
        return expected > 0 && uid == expected && isMainUserPccUid(uid);
    }

    private boolean ensurePreferences() {
        synchronized (lock) {
            if (prefs != null) return true;
            try {
                SharedPreferences value = module.getRemotePreferences(Engines.GROUP);
                if (value == null) return false;
                if (listener == null) {
                    listener = (source, key) -> {
                        if (key == null || Engines.KEY.equals(key)
                                || Engines.NOTIFICATIONS.equals(key)) {
                            scheduleRefresh();
                        }
                    };
                    value.registerOnSharedPreferenceChangeListener(listener);
                }
                prefs = value;
                return true;
            } catch (RuntimeException | XposedFrameworkError | LinkageError failure) {
                Log.w(TAG, "Remote settings unavailable. "
                        + failure.getClass().getSimpleName());
                return false;
            }
        }
    }

    private void scheduleRefresh() {
        try {
            worker.execute(() -> {
                if (ensurePreferences()) rebuild();
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void rebuild() {
        try {
            SharedPreferences current;
            synchronized (lock) {
                current = prefs;
            }
            if (current == null) return;
            String selection = current.getString(Engines.KEY, Engines.DEFAULT);
            boolean enabled = current.getBoolean(Engines.NOTIFICATIONS, false);
            byte[] next = null;
            if (enabled && AsiModel.patterns(selection) != null) {
                Context context = systemContext();
                if (context == null) {
                    Log.w(TAG, "Model bridge waiting for system context.");
                    synchronized (lock) {
                        ready = false;
                    }
                    return;
                }
                Resources resources = context.getPackageManager()
                        .getResourcesForApplication(AsiModel.EXT);
                try (InputStream asset = resources.getAssets().open(AsiModel.ASSET)) {
                    next = AsiModel.build(asset, selection);
                }
            }
            publish(next);
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "Notification model unavailable. " + failure.getClass().getSimpleName());
            publish(null);
        }
    }

    private void publish(byte[] next) {
        long nextRevision;
        synchronized (lock) {
            model = next;
            ready = true;
            nextRevision = ++revision;
        }
        Log.i(TAG, next == null
                ? "Notification model: system suggestions only."
                : "Notification model ready.");
        notifyCallbacks(nextRevision);
    }

    private void notifyCallbacks(long value) {
        for (IBinder callback : callbacks) {
            if (!callback.isBinderAlive()) {
                callbacks.remove(callback);
                continue;
            }
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(PccProtocol.CALLBACK_DESCRIPTOR);
                data.writeLong(value);
                callback.transact(PccProtocol.MODEL_CHANGED, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException | RuntimeException failure) {
                callbacks.remove(callback);
            } finally {
                data.recycle();
            }
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code != PccProtocol.GET_MODEL && code != PccProtocol.REGISTER_CALLBACK) {
            return super.onTransact(code, data, reply, flags);
        }
        data.enforceInterface(PccProtocol.CHANNEL_DESCRIPTOR);
        if (!authorized()) {
            if (reply != null) reply.writeInt(PccProtocol.DENIED);
            return true;
        }
        if (code == PccProtocol.GET_MODEL) {
            if (reply == null) return true;
            handleGetModel(reply);
            return true;
        }
        IBinder callback = data.readStrongBinder();
        if (reply == null) return true;
        if (callback == null) {
            reply.writeInt(PccProtocol.DENIED);
            return true;
        }
        boolean present = false;
        for (IBinder existing : callbacks) {
            if (existing == callback || existing.equals(callback)) {
                present = true;
                break;
            }
        }
        if (!present) callbacks.add(callback);
        reply.writeInt(PccProtocol.REGISTERED);
        synchronized (lock) {
            reply.writeLong(revision);
            if (!ready) scheduleRefresh();
        }
        return true;
    }

    private void handleGetModel(Parcel reply) {
        byte[] snapshot;
        boolean hasSnapshot;
        long currentRevision;
        synchronized (lock) {
            snapshot = model;
            hasSnapshot = ready;
            currentRevision = revision;
        }
        if (!hasSnapshot) {
            reply.writeInt(PccProtocol.PENDING);
            reply.writeLong(currentRevision);
            scheduleRefresh();
            return;
        }
        if (snapshot == null) {
            reply.writeInt(PccProtocol.SYSTEM_ONLY);
            reply.writeLong(currentRevision);
            return;
        }
        ParcelFileDescriptor descriptor = null;
        try {
            descriptor = memfd(snapshot);
        } catch (Exception failure) {
            Log.w(TAG, "Model descriptor unavailable. " + failure.getClass().getSimpleName());
        }
        if (descriptor == null) {
            reply.writeInt(PccProtocol.SYSTEM_ONLY);
            reply.writeLong(currentRevision);
            return;
        }
        try {
            reply.writeInt(PccProtocol.MODEL);
            reply.writeLong(currentRevision);
            reply.writeFileDescriptor(descriptor.getFileDescriptor());
        } finally {
            close(descriptor);
        }
    }

    private static ParcelFileDescriptor memfd(byte[] bytes) throws Exception {
        FileDescriptor fd = Os.memfd_create("messages-otp-actions-model",
                OsConstants.MFD_CLOEXEC);
        try {
            Os.ftruncate(fd, bytes.length);
            int written = 0;
            while (written < bytes.length) {
                int count = Os.write(fd, bytes, written, bytes.length - written);
                if (count <= 0) throw new IOException("Model write stalled");
                written += count;
            }
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
            return ParcelFileDescriptor.dup(fd);
        } finally {
            try {
                Os.close(fd);
            } catch (Exception ignored) {
            }
        }
    }

    private static void close(Closeable value) {
        try {
            value.close();
        } catch (IOException ignored) {
        }
    }

    private static Context systemContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method current = activityThread.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object thread = current.invoke(null);
            if (thread != null) {
                Method context = activityThread.getDeclaredMethod("getSystemContext");
                context.setAccessible(true);
                Object value = context.invoke(thread);
                if (value instanceof Context) return (Context) value;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> globals = Class.forName("android.app.AppGlobals");
            Method app = globals.getDeclaredMethod("getInitialApplication");
            app.setAccessible(true);
            Object value = app.invoke(null);
            if (value instanceof Context) return (Context) value;
        } catch (Throwable ignored) {
        }
        return null;
    }
}
