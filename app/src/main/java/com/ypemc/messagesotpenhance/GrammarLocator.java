package com.ypemc.messagesotpenhance;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;

/** Finds only the configuration loader. The entry point has no message or sender argument. */
final class GrammarLocator {
    static final String PACKAGE = "com.google.android.apps.messaging";

    private GrammarLocator() {}

    static boolean matches(Collection<String> literals) {
        boolean legacy = literals.contains("OTP patterns refreshed.")
                && literals.contains("No change in OTP patterns.");
        boolean traced = literals.contains("OtpMessageAnnotator#refreshGrammar")
                && literals.contains("OtpMessageAnnotator#parseGrammar");
        return (legacy || traced)
                && (literals.contains("Serialized patterns are empty. Resetting OTP patterns.")
                    || literals.contains("Invalid OTPGrammarConfig. Cannot deserialize the otp grammar."));
    }

    static Method scan(String apk, ClassLoader loader) throws ReflectiveOperationException {
        System.loadLibrary("dexkit");
        try (DexKitBridge bridge = DexKitBridge.create(apk)) {
            bridge.setThreadNum(3);
            MethodData match = null;
            for (MethodData data : bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().returnType(boolean.class).paramTypes(byte[].class)
                            .usingStrings("OTP")))) {
                if (Modifier.isStatic(data.getModifiers()) || !matches(data.getUsingStrings())) {
                    continue;
                }
                if (match != null) return null;
                match = data;
            }
            return match == null ? null : resolve(loader, match.getClassName(), match.getName());
        }
    }

    static Method resolve(ClassLoader loader, String owner, String name)
            throws ReflectiveOperationException {
        Class<?> type = Class.forName(owner, false, loader);
        if (type.getClassLoader() != loader) return null;
        Method method = type.getDeclaredMethod(name, byte[].class);
        int flags = method.getModifiers();
        return method.getReturnType() == boolean.class && !Modifier.isStatic(flags)
                && !Modifier.isNative(flags) && !Modifier.isAbstract(flags) ? method : null;
    }
}
