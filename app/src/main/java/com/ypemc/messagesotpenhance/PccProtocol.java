package com.ypemc.messagesotpenhance;

/** Fixed, package-private contract between system_server and the PCC process. */
final class PccProtocol {
    static final String CHANNEL_DESCRIPTOR =
            "com.ypemc.messagesotpenhance.pcc.IModelChannel";
    static final String CALLBACK_DESCRIPTOR =
            "com.ypemc.messagesotpenhance.pcc.IModelCallback";

    static final int GET_MODEL = android.os.IBinder.FIRST_CALL_TRANSACTION;
    static final int REGISTER_CALLBACK = android.os.IBinder.FIRST_CALL_TRANSACTION + 1;
    static final int MODEL_CHANGED = android.os.IBinder.FIRST_CALL_TRANSACTION;

    static final int MODEL = 0;
    static final int SYSTEM_ONLY = 1;
    static final int PENDING = 2;
    static final int DENIED = 3;
    static final int REGISTERED = 0;

    static final int MAX_MODEL = 512 * 1024;
    static final String SYSTEM_SCOPE = "system";
    static final String LEGACY_SYSTEM_SCOPE = "android";

    static final String KEY_CHANNEL =
            "com.ypemc.messagesotpenhance.pcc.CHANNEL";
    static final String KEY_ORIGINAL_FACTORY =
            "com.ypemc.messagesotpenhance.pcc.ORIGINAL_FACTORY";
    static final String KEY_ASI_APK =
            "com.ypemc.messagesotpenhance.pcc.ASI_APK";
    static final String KEY_MODULE_APK =
            "com.ypemc.messagesotpenhance.pcc.MODULE_APK";

    private PccProtocol() {}
}
