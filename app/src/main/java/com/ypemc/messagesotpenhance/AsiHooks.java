package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;
import android.view.textclassifier.ConversationActions;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Only active in the supported ASI process. Nothing is sent to Messages or a plugin.
 * Decoupled from io.github.libxposed.api so it runs identically in PCC and standalone tests.
 */
final class AsiHooks {
    static final String TAG = "MessagesOTPEnhance";

    interface Chain {
        Object thisObject();
        Object arg(int index);
        Object proceed() throws Throwable;
        Object proceedWith(Object instance) throws Throwable;
    }

    interface Interceptor {
        Object intercept(Chain chain) throws Throwable;
    }

    interface Unregister {
        void unhook();
    }

    interface ModelLoader {
        byte[] load(Context app) throws Exception;
    }

    interface ConfigObserver {
        void update(ModelLoader loader);
    }

    interface Runtime {
        Unregister hook(Method method, Interceptor interceptor);
        void log(int priority, String tag, String message);
        void subscribe(Context app, ConfigObserver observer) throws Exception;
    }

    private final Runtime runtime;
    private final AsiHost host;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), task -> new Thread(task, "NotificationLanguages"));
    private final AtomicBoolean subscriptionRequested = new AtomicBoolean();
    private volatile long revision;
    private volatile Active active;

    private static final class Active {
        final Object classifier;
        final AsiRequestGuard guard = new AsiRequestGuard();
        Active(Object classifier) { this.classifier = classifier; }
    }

    private AsiHooks(Runtime runtime, AsiHost host) {
        this.runtime = runtime;
        this.host = host;
    }

    // Settings and the PCC process share this check. Only the host needs to scan the APK.
    static boolean supportsCurrentUser() {
        return Build.VERSION.SDK_INT == 37
                && Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0));
    }

    static AsiHooks install(Runtime runtime, String path, ClassLoader loader) throws Exception {
        if (!supportsCurrentUser()) return null;
        AsiLocator.Spec spec = AsiLocator.scan(path);
        return spec == null ? null : install(runtime, spec, loader);
    }

    static AsiHooks install(Runtime runtime, AsiLocator.Spec spec, ClassLoader loader)
            throws Exception {
        if (!supportsCurrentUser() || spec == null) return null;
        AsiHost host = new AsiHost(loader, spec);
        AsiHooks hooks = new AsiHooks(runtime, host);
        // Register as a group. A partial installation must never publish a classifier.
        List<Unregister> handles = new ArrayList<>();
        try {
            handles.add(runtime.hook(host.assistantTask, hooks::assistant));
            handles.add(runtime.hook(host.serviceRequest, hooks::service));
            handles.add(runtime.hook(host.classify, hooks::suggest));
            handles.add(runtime.hook(host.serviceCreated, hooks::created));
            return hooks;
        } catch (RuntimeException | Error failure) {
            for (Unregister handle : handles) handle.unhook();
            throw failure;
        }
    }

    private Object created(Chain chain) throws Throwable {
        Object original = chain.proceed();
        if (chain.thisObject() instanceof Context service) preload(service);
        return original;
    }

    // The assistant starts before the first notification binds the text classifier. Share
    // one subscription with both classifier fallbacks, keeping Binder calls off the caller.
    void preload(Context owner) {
        if (owner == null || !subscriptionRequested.compareAndSet(false, true)) return;
        try {
            Context app = owner.getApplicationContext();
            if (app == null || !AsiModel.PACKAGE.equals(app.getPackageName())) {
                subscriptionRequested.set(false);
                return;
            }
            worker.execute(() -> {
                try {
                    runtime.subscribe(app, loader -> schedule(app, loader));
                } catch (Exception | Error failure) {
                    subscriptionFailed();
                }
            });
        } catch (Exception | Error failure) {
            subscriptionFailed();
        }
    }

    private void subscriptionFailed() {
        subscriptionRequested.set(false);
        runtime.log(Log.WARN, TAG, "Notification settings unavailable. Keeping system suggestions.");
    }

    private synchronized void schedule(Context app, ModelLoader loader) {
        long expected = ++revision;
        active = null; // Invalidate pending requests before updating the model provider.
        worker.execute(() -> configure(expected, app, loader));
    }

    private void configure(long expected, Context context, ModelLoader loader) {
        if (expected != revision) return;
        try {
            byte[] data = loader == null ? null : loader.load(context);
            if (expected != revision) return;
            Object classifier = host.configureBytes(context, data);
            synchronized (this) {
                if (expected != revision) return;
                active = classifier == null ? null : new Active(classifier);
            }
            runtime.log(Log.INFO, TAG, classifier == null
                    ? "System notification suggestions only."
                    : "Notification language rules ready.");
        } catch (Exception | Error failure) {
            runtime.log(Log.WARN, TAG, "Using system notification suggestions. "
                    + failure.getClass().getSimpleName());
        }
    }

    private Object assistant(Chain chain) throws Throwable {
        Active current = active;
        if (current == null) return chain.proceed();
        AsiRequestGuard.Ticket ticket = host.begin(current.guard, chain.thisObject());
        try {
            return chain.proceed();
        } finally {
            current.guard.finish(ticket);
        }
    }

    private Object service(Chain chain) throws Throwable {
        if (chain.thisObject() instanceof Context service) preload(service);
        Active current = active;
        if (current != null && current.guard.hasPending())
            AsiHost.authorize(current.guard, (ConversationActions.Request) chain.arg(1));
        return chain.proceed();
    }

    private Object suggest(Chain chain) throws Throwable {
        Active current = active;
        Object original = chain.proceed();
        if (current == null || current != active || !current.guard.hasPending()
                || current.classifier == chain.thisObject()) return original;
        try {
            AsiRequestGuard.Ticket ticket = host.claim(current.guard, chain.arg(0));
            if (ticket == null || !host.canExtend(original, ticket)
                    || current != active || !current.guard.live(ticket)) return original;
            // Keep the same request opaque, including the host's type exclusions and limit.
            Object merged = host.merge(original, chain.proceedWith(current.classifier));
            if (current == active && current.guard.live(ticket)) return merged;
        } catch (Exception | Error failure) {
            // A failure in the extra pass must not replace the successful original response.
            runtime.log(Log.WARN, TAG, "Skipped supplemental notification suggestion.");
        }
        return original;
    }
}
