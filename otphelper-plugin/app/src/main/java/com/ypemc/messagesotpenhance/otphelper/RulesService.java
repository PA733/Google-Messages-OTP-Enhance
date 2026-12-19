// SPDX-License-Identifier: AGPL-3.0-only
package com.ypemc.messagesotpenhance.otphelper;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Exposes one public, immutable language profile. No SMS or notification access. */
public final class RulesService extends Service {
    private static final String ACTION = "com.ypemc.messagesotpenhance.action.LANGUAGE_RULES";
    private static final int VERSION = 1;
    private static final int REQUEST = 1, REPLY = 2;
    private Messenger messenger;
    private String profile;

    @Override public void onCreate() {
        super.onCreate();
        try (InputStream source = getResources().openRawResource(R.raw.otphelper)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[2048];
            int read;
            while ((read = source.read(chunk)) != -1) buffer.write(chunk, 0, read);
            profile = new String(buffer.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return;
        }
        messenger = new Messenger(new Handler(Looper.getMainLooper(), this::answer));
    }

    private boolean answer(Message request) {
        if (request.what != REQUEST || request.arg1 != VERSION || request.replyTo == null)
            return true;
        Message response = Message.obtain(null, REPLY, VERSION, 0);
        Bundle payload = new Bundle();
        payload.putString("profile", profile);
        response.setData(payload);
        try {
            request.replyTo.send(response);
        } catch (RemoteException ignored) {
            // The user left the settings page.
        }
        return true;
    }

    @Override public IBinder onBind(Intent intent) {
        return ACTION.equals(intent.getAction()) && messenger != null ? messenger.getBinder() : null;
    }
}
