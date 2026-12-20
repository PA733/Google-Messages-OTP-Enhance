package com.ypemc.messagesotpenhance;

import android.os.Process;
import android.os.UserHandle;

/** Direct LSPosed scopes are for ordinary assistant processes, never Android 17's PCC. */
final class NotificationTargets {
    static final String AOSP = "android.ext.services";

    private NotificationTargets() {}

    static boolean primaryUser() {
        return Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0));
    }

    static boolean extServices(String name) {
        return AOSP.equals(name) || AsiModel.EXT.equals(name);
    }

    static boolean direct(int sdk, String name) {
        return sdk >= 32 && sdk < 37 && (extServices(name) || AsiModel.PACKAGE.equals(name));
    }
}
