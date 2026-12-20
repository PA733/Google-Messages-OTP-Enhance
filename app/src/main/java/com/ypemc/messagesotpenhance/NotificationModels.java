package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.util.Log;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Preload once per process and invalidate old requests as soon as the user switches rules. */
final class NotificationModels<T> {
    interface Factory<T> {
        T configure(Context app, byte[] data) throws Exception;
    }

    private final AsiHooks.Runtime runtime;
    private final String hostPackage;
    private final Factory<T> factory;
    private final Consumer<T> retire;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), task -> new Thread(task, "NotificationLanguages"));
    private final AtomicBoolean subscriptionRequested = new AtomicBoolean();
    private volatile long revision;
    private volatile Active<T> active;

    static final class Active<T> {
        final T classifier;
        final AsiRequestGuard guard = new AsiRequestGuard();
        Active(T classifier) { this.classifier = classifier; }
    }

    NotificationModels(AsiHooks.Runtime runtime, String hostPackage, Factory<T> factory,
                       Consumer<T> retire) {
        this.runtime = runtime;
        this.hostPackage = hostPackage;
        this.factory = factory;
        this.retire = retire;
    }

    Active<T> active() { return active; }

    // The assistant starts before the first notification binds the text classifier. Share
    // one subscription with both classifier fallbacks, keeping Binder calls off the caller.
    void preload(Context owner) {
        if (owner == null || !subscriptionRequested.compareAndSet(false, true)) return;
        try {
            Context app = owner.getApplicationContext();
            if (app == null || !hostPackage.equals(app.getPackageName())) {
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
        runtime.log(Log.WARN, AsiHooks.TAG, "Notification settings unavailable. Keeping system suggestions.");
    }

    private synchronized void schedule(Context app, AsiHooks.ModelLoader loader) {
        long expected = ++revision;
        Active<T> previous = active;
        active = null; // Invalidate pending requests before updating the model provider.
        worker.execute(() -> {
            if (previous != null) retire.accept(previous.classifier);
            configure(expected, app, loader);
        });
    }

    private void configure(long expected, Context context, AsiHooks.ModelLoader loader) {
        if (expected != revision) return;
        try {
            byte[] data = loader == null ? null : loader.load(context);
            if (expected != revision) return;
            T classifier = factory.configure(context, data);
            synchronized (this) {
                if (expected != revision) {
                    if (classifier != null) retire.accept(classifier);
                    return;
                }
                active = classifier == null ? null : new Active<>(classifier);
            }
            runtime.log(Log.INFO, AsiHooks.TAG, classifier == null
                    ? "System notification suggestions only."
                    : "Notification language rules ready.");
        } catch (Exception | Error failure) {
            runtime.log(Log.WARN, AsiHooks.TAG, "Using system notification suggestions. "
                    + failure.getClass().getSimpleName());
        }
    }
}
