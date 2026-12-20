package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import android.view.textclassifier.ConversationActions;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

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
    private final NotificationModels<Object> models;

    private AsiHooks(Runtime runtime, AsiHost host) {
        this.runtime = runtime;
        this.host = host;
        models = new NotificationModels<>(runtime, AsiModel.PACKAGE, host::configureBytes,
                ignored -> {}); // ASI owns and refreshes the same provider in place.
    }

    // PCC and ordinary ASI processes both have to match all four ASI bindings.
    static boolean supportsCurrentUser() {
        return NotificationTargets.primaryUser() && (Build.VERSION.SDK_INT == 37
                || NotificationTargets.direct(Build.VERSION.SDK_INT, AsiModel.PACKAGE));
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

    void preload(Context owner) {
        models.preload(owner);
    }

    private Object assistant(Chain chain) throws Throwable {
        NotificationModels.Active<Object> current = models.active();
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
        NotificationModels.Active<Object> current = models.active();
        if (current != null && current.guard.hasPending())
            AsiHost.authorize(current.guard, (ConversationActions.Request) chain.arg(1));
        return chain.proceed();
    }

    private Object suggest(Chain chain) throws Throwable {
        NotificationModels.Active<Object> current = models.active();
        Object original = chain.proceed();
        if (current == null || current != models.active() || !current.guard.hasPending()
                || current.classifier == chain.thisObject()) return original;
        try {
            AsiRequestGuard.Ticket ticket = host.claim(current.guard, chain.arg(0));
            if (ticket == null || !host.canExtend(original, ticket)
                    || current != models.active() || !current.guard.live(ticket)) return original;
            // Keep the same request opaque, including the host's type exclusions and limit.
            Object merged = host.merge(original, chain.proceedWith(current.classifier));
            if (current == models.active() && current.guard.live(ticket)) return merged;
        } catch (Exception | Error failure) {
            // A failure in the extra pass must not replace the successful original response.
            runtime.log(Log.WARN, TAG, "Skipped supplemental notification suggestion.");
        }
        return original;
    }
}
