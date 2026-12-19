package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/** AsiHooks.Runtime implementation that stays completely inside the PCC process. */
final class PccAsiRuntime implements AsiHooks.Runtime {
    private final IBinder channel;
    private final Binder callback;
    private final AtomicBoolean subscribed = new AtomicBoolean();
    private volatile AsiHooks.ConfigObserver observer;

    PccAsiRuntime(IBinder channel) {
        if (channel == null) throw new IllegalArgumentException("Missing model channel");
        this.channel = channel;
        this.callback = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code != PccProtocol.MODEL_CHANGED) return false;
                data.enforceInterface(PccProtocol.CALLBACK_DESCRIPTOR);
                if (Binder.getCallingUid() != Process.SYSTEM_UID) return true;
                data.readLong();
                AsiHooks.ConfigObserver current = observer;
                if (current != null) current.update(PccAsiRuntime.this::loadModel);
                return true;
            }
        };
    }

    @Override
    public AsiHooks.Unregister hook(Method method, AsiHooks.Interceptor interceptor) {
        return PccHooker.hook(method, interceptor);
    }

    @Override
    public void log(int priority, String tag, String message) {
        Log.println(priority, tag, message);
    }

    @Override
    public void subscribe(Context app, AsiHooks.ConfigObserver observer) throws Exception {
        if (!subscribed.compareAndSet(false, true)) {
            throw new IllegalStateException("Already subscribed");
        }
        this.observer = observer;
        try {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(PccProtocol.CHANNEL_DESCRIPTOR);
                data.writeStrongBinder(callback);
                if (!channel.transact(PccProtocol.REGISTER_CALLBACK, data, reply, 0)) {
                    throw new IOException("PCC channel unreachable");
                }
                int status = reply.readInt();
                reply.readLong();
                if (status != PccProtocol.REGISTERED) {
                    throw new IOException("PCC channel denied registration");
                }
            } finally {
                data.recycle();
                reply.recycle();
            }
            observer.update(this::loadModel);
        } catch (Exception | Error failure) {
            subscribed.set(false);
            throw failure;
        }
    }

    private byte[] loadModel(Context app) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PccProtocol.CHANNEL_DESCRIPTOR);
            if (!channel.transact(PccProtocol.GET_MODEL, data, reply, 0)) {
                throw new IOException("PCC channel unreachable");
            }
            int status = reply.readInt();
            reply.readLong();
            Log.println(Log.INFO, AsiHooks.TAG, status == PccProtocol.PENDING
                    ? "Model request pending."
                    : status == PccProtocol.SYSTEM_ONLY ? "Model request disabled."
                    : status == PccProtocol.MODEL ? "Model request ready." : "Model request denied.");
            if (status == PccProtocol.SYSTEM_ONLY || status == PccProtocol.PENDING) return null;
            if (status != PccProtocol.MODEL) throw new IOException("PCC channel denied model");
            ParcelFileDescriptor descriptor = reply.readFileDescriptor();
            if (descriptor == null) throw new IOException("Missing model descriptor");
            try (ParcelFileDescriptor.AutoCloseInputStream input =
                         new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
                return readModel(input);
            }
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static byte[] readModel(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(163840);
        byte[] buffer = new byte[8192];
        int total = 0;
        for (int count; (count = input.read(buffer)) != -1;) {
            total += count;
            if (total > PccProtocol.MAX_MODEL) throw new IOException("Oversized model");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }
}
