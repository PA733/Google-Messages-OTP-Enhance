package com.ypemc.messagesotpenhance;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * In-process ART method hooker for ASI's Private Compute Core process, backed by LSPlant.
 * Has zero dependency on io.github.libxposed.api (which is compileOnly and absent in PCC).
 */
final class PccHooker {
    private static final Object[] EMPTY = new Object[0];
    private static final Method CALLBACK;
    private static volatile Boolean loaded;

    static {
        Method cb = null;
        try {
            cb = PccHooker.class.getDeclaredMethod("callback", Object[].class);
        } catch (NoSuchMethodException ignored) {
        }
        CALLBACK = cb;
    }

    private final Method target;
    private final boolean isStatic;
    private final AsiHooks.Interceptor interceptor;
    private volatile Method backup;

    private PccHooker(Method target, AsiHooks.Interceptor interceptor) {
        this.target = target;
        this.isStatic = Modifier.isStatic(target.getModifiers());
        this.interceptor = interceptor;
    }

    static boolean ensureReady() {
        Boolean state = loaded;
        if (state != null) return state;
        synchronized (PccHooker.class) {
            if (loaded != null) return loaded;
            boolean ok = false;
            try {
                if (CALLBACK != null) {
                    System.loadLibrary("otphook");
                    ok = nativeReady();
                }
            } catch (UnsatisfiedLinkError | SecurityException ignored) {
                ok = false;
            }
            loaded = ok;
            return ok;
        }
    }

    static AsiHooks.Unregister hook(Method target, AsiHooks.Interceptor interceptor) {
        if (target == null || interceptor == null || !ensureReady()) {
            throw new IllegalStateException("Native hooker unavailable");
        }
        PccHooker hooker = new PccHooker(target, interceptor);
        Method saved = hooker.nativeHook(target, CALLBACK);
        if (saved == null) {
            throw new IllegalStateException("Failed to hook " + target.getName());
        }
        saved.setAccessible(true);
        hooker.backup = saved;
        return () -> nativeUnhook(target);
    }

    // Invoked directly by LSPlant's generated Java stub class. Keep public with exact signature.
    @SuppressWarnings("unused")
    public Object callback(Object[] rawArgs) throws Throwable {
        final Object receiver;
        final Object[] methodArgs;
        if (isStatic) {
            receiver = null;
            methodArgs = rawArgs == null ? EMPTY : rawArgs;
        } else {
            receiver = rawArgs[0];
            int count = rawArgs.length - 1;
            if (count == 0) {
                methodArgs = EMPTY;
            } else {
                methodArgs = new Object[count];
                System.arraycopy(rawArgs, 1, methodArgs, 0, count);
            }
        }
        CallChain chain = new CallChain(receiver, methodArgs);
        try {
            return interceptor.intercept(chain);
        } catch (OriginalFailure original) {
            throw original.getCause();
        } catch (Throwable hookFailure) {
            // Match libxposed ExceptionMode.PROTECTIVE: if our hooker failed before proceeding,
            // execute the unmodified original method rather than crashing the host process.
            if (!chain.proceeded) {
                return invokeBackup(receiver, methodArgs);
            }
            throw hookFailure;
        }
    }

    private Object invokeBackup(Object instance, Object[] args) throws Throwable {
        try {
            return backup.invoke(instance, args);
        } catch (InvocationTargetException wrapped) {
            Throwable cause = wrapped.getTargetException();
            throw cause != null ? cause : wrapped;
        }
    }

    private static final class OriginalFailure extends Throwable {
        OriginalFailure(Throwable cause) {
            super(null, cause, false, false);
        }
    }

    private final class CallChain implements AsiHooks.Chain {
        private final Object receiver;
        private final Object[] args;
        boolean proceeded;

        CallChain(Object receiver, Object[] args) {
            this.receiver = receiver;
            this.args = args;
        }

        @Override
        public Object thisObject() {
            return receiver;
        }

        @Override
        public Object arg(int index) {
            return args[index];
        }

        @Override
        public Object proceed() throws Throwable {
            proceeded = true;
            try {
                return invokeBackup(receiver, args);
            } catch (Throwable targetFailure) {
                throw new OriginalFailure(targetFailure);
            }
        }

        @Override
        public Object proceedWith(Object instance) throws Throwable {
            try {
                return invokeBackup(instance, args);
            } catch (Throwable targetFailure) {
                throw new OriginalFailure(targetFailure);
            }
        }
    }

    private static native boolean nativeReady();
    private native Method nativeHook(Member target, Method callback);
    private static native boolean nativeUnhook(Member target);
}
