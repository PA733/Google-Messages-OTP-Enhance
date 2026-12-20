package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.textclassifier.ConversationAction;
import android.view.textclassifier.ConversationActions;
import android.view.textclassifier.TextClassificationContext;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextClassifier;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** The ExtServices assistant may delegate the original request to ASI in another process. */
final class ExtHooks {
    private static final String COPY = "copy";
    private final AsiHooks.Runtime runtime;
    private final String owner;
    private final NotificationModels<ExtClassifier> models;
    private final ThreadLocal<Frame> pending = new ThreadLocal<>();
    private volatile Context application;

    private static final class Frame {
        final NotificationModels.Active<ExtClassifier> active;
        final AsiRequestGuard.Ticket ticket;
        final Object token = new Object();

        Frame(NotificationModels.Active<ExtClassifier> active, AsiRequestGuard.Ticket ticket) {
            this.active = active;
            this.ticket = ticket;
        }
    }

    private ExtHooks(AsiHooks.Runtime runtime, String owner,
                     NotificationModels.Factory<ExtClassifier> factory) {
        this.runtime = runtime;
        this.owner = owner;
        models = new NotificationModels<>(runtime, owner, factory, ExtClassifier::close);
    }

    static ExtHooks install(AsiHooks.Runtime runtime, String owner, ClassLoader loader,
                            NotificationModels.Factory<ExtClassifier> factory) throws Exception {
        if (!NotificationTargets.extServices(owner) || !NotificationTargets.primaryUser())
            return null;
        Class<?> assistant = HostCode.load(loader, "android.ext.services.notification.Assistant");
        Class<?> helper = HostCode.load(loader,
                "com.android.textclassifier.notification.SmartSuggestionsHelper");
        if (!NotificationListenerService.class.isAssignableFrom(assistant)) return null;
        Method created = assistant.getDeclaredMethod("onCreate");
        Method enqueue = helper.getDeclaredMethod("onNotificationEnqueued", StatusBarNotification.class);
        if (created.getReturnType() != void.class || !enqueue.getReturnType().getName().equals(
                "com.android.textclassifier.notification.SmartSuggestions")) return null;
        // The helper's private createSession method is inlined in some Mainline releases.
        Method session = TextClassificationManager.class.getMethod("createTextClassificationSession",
                TextClassificationContext.class);
        ExtHooks hooks = new ExtHooks(runtime, owner, factory);
        List<AsiHooks.Unregister> installed = new ArrayList<>();
        try {
            installed.add(runtime.hook(enqueue, hooks::assistant));
            installed.add(runtime.hook(session, hooks::session));
            installed.add(runtime.hook(created, hooks::created));
            return hooks;
        } catch (RuntimeException | Error failure) {
            for (AsiHooks.Unregister handle : installed) handle.unhook();
            throw failure;
        }
    }

    private Object created(AsiHooks.Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (chain.thisObject() instanceof Context service) preload(service);
        return result;
    }

    private void preload(Context service) {
        application = service.getApplicationContext();
        models.preload(service);
    }

    private Object assistant(AsiHooks.Chain chain) throws Throwable {
        models.preload(application);
        NotificationModels.Active<ExtClassifier> active = models.active();
        if (active == null) return chain.proceed();
        Frame outer = pending.get();
        AsiRequestGuard.Ticket ticket = AsiHost.beginNotification(active.guard,
                (StatusBarNotification) chain.arg(0));
        if (ticket == null) pending.remove();
        else pending.set(new Frame(active, ticket));
        try {
            return chain.proceed();
        } finally {
            active.guard.finish(ticket);
            if (outer == null) pending.remove();
            else pending.set(outer);
        }
    }

    private Object session(AsiHooks.Chain chain) throws Throwable {
        Object original = chain.proceed();
        Frame frame = pending.get();
        if (frame == null || frame.active != models.active() || !frame.active.guard.hasPending()
                || !(original instanceof TextClassifier delegate)
                || !(chain.arg(0) instanceof TextClassificationContext context)
                || !owner.equals(context.getPackageName())
                || !TextClassifier.WIDGET_TYPE_NOTIFICATION.equals(context.getWidgetType())) return original;
        // The assistant may cache a session for click reporting. Keep neither the key, ticket,
        // classifier nor the notification in it. All lifecycle and feedback methods pass through.
        try {
            return scopedSession(frame.token, delegate);
        } catch (RuntimeException | LinkageError failure) {
            return original;
        }
    }

    private TextClassifier scopedSession(Object token, TextClassifier delegate) {
        return (TextClassifier) Proxy.newProxyInstance(TextClassifier.class.getClassLoader(),
                new Class<?>[]{TextClassifier.class}, (proxy, method, args) -> {
                    Object result;
                    try {
                        result = method.invoke(delegate, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                    if (result instanceof ConversationActions stock
                            && "suggestConversationActions".equals(method.getName())
                            && args != null && args.length == 1
                            && args[0] instanceof ConversationActions.Request request) {
                        return supplement(token, request, stock);
                    }
                    return result;
                });
    }

    private ConversationActions supplement(Object token, ConversationActions.Request request,
                                            ConversationActions stock) {
        Frame frame = pending.get();
        if (frame == null || frame.token != token || frame.active != models.active()) return stock;
        AsiRequestGuard guard = frame.active.guard;
        try {
            String caller = request.getCallingPackageName();
            // Locally handled sessions can have no Binder metadata. The session context,
            // assistant task and notification key still have to agree.
            if (caller != null && !owner.equals(caller)) return stock;
            boolean allow = request.getTypeConfig().resolveEntityListModifications(List.of(COPY))
                    .contains(COPY);
            if (!guard.claimLocal(frame.ticket, request.getExtras().getString("notificationKey"),
                    request.getHints(), request.getMaxSuggestions(), allow)) return stock;
            List<ConversationAction> existing = stock.getConversationActions();
            if (stock.getId() == null || stock.getId().isEmpty()
                    || !frame.ticket.hasRoom(existing.size())) return stock;
            for (ConversationAction action : existing) {
                if (COPY.equals(action.getType())) return stock;
            }
            if (!guard.live(frame.ticket) || frame.active != models.active()) return stock;
            ConversationActions extra = frame.active.classifier.suggest(request);
            if (extra == null || extra.getConversationActions().size() != 1) return stock;
            ConversationAction candidate = extra.getConversationActions().get(0);
            // Some releases run a second generic OTP detector after TC3. Only TC3 adds
            // this metadata key. Never inspect the serialized data or the suggested text.
            if (!COPY.equals(candidate.getType()) || candidate.getAction() != null
                    || !candidate.getExtras().containsKey("serialized-entities-data")) return stock;
            List<ConversationAction> combined = new ArrayList<>(existing);
            combined.add(candidate);
            if (guard.live(frame.ticket) && frame.active == models.active()) {
                return new ConversationActions(combined, stock.getId());
            }
        } catch (Exception | LinkageError failure) {
            runtime.log(Log.WARN, AsiHooks.TAG, "Skipped ExtServices suggestion.");
        }
        return stock;
    }
}
