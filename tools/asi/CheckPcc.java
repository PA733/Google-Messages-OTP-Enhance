package com.ypemc.messagesotpenhance;

import android.os.Looper;

import java.lang.reflect.Method;

/** Exercises the standalone LSPlant bridge on ART without installing a module or using Binder. */
public final class CheckPcc {
    private static final class Target {
        int add(int left, int right) {
            return left + right;
        }

        static String label() {
            return "original";
        }
    }

    private static void require(boolean valid, String name) {
        if (!valid) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            require(PccHooker.ensureReady(), "LSPlant init");
            Target target = new Target();
            require(target.add(2, 3) == 5, "before hook");

            Method add = Target.class.getDeclaredMethod("add", int.class, int.class);
            AsiHooks.Unregister handledAdd = PccHooker.hook(add, chain ->
                    ((Integer) chain.proceed()) + 100);
            require(target.add(2, 3) == 105, "instance hook");
            for (int i = 0; i < 200; i++) {
                require(target.add(i, 1) == i + 101, "repeated hook");
            }
            handledAdd.unhook();
            require(target.add(2, 3) == 5, "instance unhook");

            Method label = Target.class.getDeclaredMethod("label");
            AsiHooks.Unregister handledLabel = PccHooker.hook(label,
                    chain -> chain.proceed() + "!");
            require("original!".equals(Target.label()), "static hook and proceed");
            handledLabel.unhook();
            require("original".equals(Target.label()), "static unhook");
            System.out.println("LSPlant instance/static hook, proceed and unhook passed.");
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

}
