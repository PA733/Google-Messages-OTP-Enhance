package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class NotificationTargetsTest {
    @Test public void directHooksOnlyRunBeforePccInKnownAssistantProcesses() {
        for (String target : List.of("android.ext.services", "com.google.android.ext.services",
                "com.google.android.as")) {
            assertFalse(NotificationTargets.direct(31, target));
            for (int sdk = 32; sdk < 37; sdk++) {
                assertTrue(NotificationTargets.direct(sdk, target));
                assertFalse(NotificationTargets.direct(sdk, target + ":modelDownloaderServiceProcess"));
            }
            assertFalse(NotificationTargets.direct(37, target));
            assertFalse(NotificationTargets.direct(38, target));
        }
        assertFalse(NotificationTargets.direct(33, null));
        for (String target : List.of("system", "android", "system_server", "com.android.systemui",
                GrammarLocator.PACKAGE, GrammarLocator.PACKAGE + ":rcs", "com.google.android.as.oss")) {
            assertFalse(NotificationTargets.direct(33, target));
        }
    }
}
