package com.ypemc.messagesotpenhance;

import android.app.Notification;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.UserHandle;
import android.service.notification.StatusBarNotification;
import android.system.Os;
import android.system.OsConstants;
import android.view.textclassifier.ConversationActions;
import android.view.textclassifier.TextClassificationSessionId;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** All ASI runtime reflection is confined to this adapter, resolved via AsiLocator.Spec. */
final class AsiHost {
    private static final String COPY = "copy";

    final Method serviceCreated, assistantTask, serviceRequest, classify;
    private final Field notification, requestExtras, actions, resultId, sensitive, actionType;
    private final Method resultBuilder, resultBuild;
    private final Field builderId;
    private final Method newOptions, newProvider, setModel, setLocales, singleton, buildOptions;
    private final Method createClassifier, updateProvider, refresh;
    private final Field initialized, refresher;

    // Owned solely by the background configuration worker. Never mutate ASI's classifier.
    private Object provider, supplemental;

    AsiHost(ClassLoader loader, String apkPath) throws ReflectiveOperationException {
        this(loader, requireSpec(AsiLocator.scan(apkPath)));
    }

    AsiHost(ClassLoader loader, AsiLocator.Spec spec) throws ReflectiveOperationException {
        if (loader == null || spec == null) throw new ClassNotFoundException("Missing ASI spec");
        Class<?> service = loadHosted(AsiLocator.SERVICE, loader);
        Class<?> task = loadHosted(spec.taskClass, loader);
        Class<?> classifier = loadHosted(AsiLocator.CLASSIFIER, loader);
        Class<?> request = loadHosted(spec.requestClass, loader);
        Class<?> action = loadHosted(spec.actionClass, loader);
        Class<?> options = loadHosted(spec.optionsClass, loader);
        Class<?> model = loadHosted(spec.modelClass, loader);
        if (!Runnable.class.isAssignableFrom(task) || !Closeable.class.isAssignableFrom(model))
            throw new ClassNotFoundException("Unexpected ASI type hierarchy");

        serviceCreated = concreteMethod(service, false, "onCreate", void.class);
        assistantTask = concreteMethod(task, false, "run", void.class);
        notification = uniqueField(task, StatusBarNotification.class, false);
        serviceRequest = requestMethod(service);

        classify = concreteMethod(classifier, false, spec.classifyMethod, null, request);
        Class<?> result = classify.getReturnType();
        if (result == void.class || result.isPrimitive() || result.getClassLoader() != loader)
            throw new NoSuchMethodException("Invalid classify return type");
        requestExtras = uniqueField(request, Bundle.class, false);
        actions = uniqueField(result, List.class, true);
        resultId = uniqueField(result, String.class, false);
        sensitive = uniqueField(result, boolean.class, false);
        actionType = uniqueField(action, String.class, false);

        resultBuilder = uniqueMethod(result, true, null, List.class);
        Class<?> resultBuilderType = resultBuilder.getReturnType();
        if (resultBuilderType.getClassLoader() != loader)
            throw new NoSuchMethodException("Unexpected result builder loader");
        builderId = uniqueField(resultBuilderType, String.class, false);
        resultBuild = uniqueMethod(resultBuilderType, false, result);

        newOptions = uniqueOptionsFactory(options, loader);
        Class<?> optionsBuilder = newOptions.getReturnType();
        buildOptions = uniqueMethod(optionsBuilder, false, options);
        setModel = concreteMethod(optionsBuilder, false, spec.setModelMethod, void.class, model);
        Class<?> immutableList = actions.getType();
        setLocales = concreteMethod(optionsBuilder, false, spec.setLocalesMethod, void.class,
                immutableList);
        singleton = uniqueMethod(immutableList, true, immutableList, Object.class);
        newProvider = uniqueMethod(model, true, model, AssetFileDescriptor.class);
        updateProvider = uniqueMethod(model, false, void.class, Closeable.class);
        createClassifier = concreteMethod(classifier, true, spec.createClassifierMethod,
                classifier, Context.class, options);
        initialized = uniqueField(classifier, Future.class, true);
        refresher = uniqueRefresherField(classifier, initialized);
        refresh = uniqueFutureMethod(refresher.getType());
    }

    private static AsiLocator.Spec requireSpec(AsiLocator.Spec spec)
            throws ClassNotFoundException {
        if (spec == null) throw new ClassNotFoundException("Incompatible ASI build");
        return spec;
    }

    private static Class<?> loadHosted(String name, ClassLoader loader)
            throws ClassNotFoundException {
        Class<?> cls = Class.forName(name, false, loader);
        if (cls.getClassLoader() != loader) throw new ClassNotFoundException(name);
        return cls;
    }

    private static Method concreteMethod(Class<?> owner, boolean isStatic, String name,
                                         Class<?> expectedReturn, Class<?>... params)
            throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, params);
        int flags = method.getModifiers();
        if (Modifier.isStatic(flags) != isStatic || Modifier.isAbstract(flags)
                || Modifier.isNative(flags)) throw new NoSuchMethodException(name);
        if (expectedReturn != null && method.getReturnType() != expectedReturn)
            throw new NoSuchMethodException(name);
        method.setAccessible(true);
        return method;
    }

    static Field uniqueField(Class<?> owner, Class<?> expectedType, boolean assignable)
            throws NoSuchFieldException {
        Field found = null;
        for (Field field : owner.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            Class<?> actual = field.getType();
            boolean matches = assignable ? expectedType.isAssignableFrom(actual)
                    : actual == expectedType;
            if (!matches) continue;
            if (found != null) throw new NoSuchFieldException("Ambiguous field on " + owner);
            found = field;
        }
        if (found == null) throw new NoSuchFieldException("Missing field on " + owner);
        found.setAccessible(true);
        return found;
    }

    static Method uniqueMethod(Class<?> owner, boolean isStatic, Class<?> expectedReturn,
                               Class<?>... params) throws NoSuchMethodException {
        Method found = null;
        for (Method method : owner.getDeclaredMethods()) {
            int flags = method.getModifiers();
            if (Modifier.isStatic(flags) != isStatic || Modifier.isAbstract(flags)
                    || Modifier.isNative(flags) || method.isBridge()) continue;
            if (expectedReturn != null && method.getReturnType() != expectedReturn) continue;
            if (expectedReturn == null && (method.getReturnType() == void.class
                    || method.getReturnType().isPrimitive())) continue;
            Class<?>[] actual = method.getParameterTypes();
            if (actual.length != params.length) continue;
            boolean same = true;
            for (int i = 0; i < params.length; i++) {
                if (actual[i] != params[i]) {
                    same = false;
                    break;
                }
            }
            if (!same) continue;
            if (found != null) throw new NoSuchMethodException("Ambiguous method on " + owner);
            found = method;
        }
        if (found == null) throw new NoSuchMethodException("Missing method on " + owner);
        found.setAccessible(true);
        return found;
    }

    private static Method uniqueOptionsFactory(Class<?> options, ClassLoader loader)
            throws NoSuchMethodException {
        Method found = null;
        for (Method method : options.getDeclaredMethods()) {
            int flags = method.getModifiers();
            if (!Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                    || Modifier.isNative(flags) || method.getParameterCount() != 0) continue;
            Class<?> candidate = method.getReturnType();
            if (candidate == void.class || candidate == options
                    || candidate.getClassLoader() != loader) continue;
            try {
                uniqueMethod(candidate, false, options);
            } catch (NoSuchMethodException ignored) {
                continue;
            }
            if (found != null) throw new NoSuchMethodException("Ambiguous options builder");
            found = method;
        }
        if (found == null) throw new NoSuchMethodException("Missing options builder");
        found.setAccessible(true);
        return found;
    }

    private static Field uniqueRefresherField(Class<?> classifier, Field excluded)
            throws NoSuchFieldException {
        Field found = null;
        for (Field field : classifier.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.equals(excluded)) continue;
            Class<?> type = field.getType();
            if (type.isPrimitive() || type.getClassLoader() != classifier.getClassLoader())
                continue;
            try {
                uniqueFutureMethod(type);
            } catch (NoSuchMethodException ignored) {
                continue;
            }
            if (found != null) throw new NoSuchFieldException("Ambiguous refresher field");
            found = field;
        }
        if (found == null) throw new NoSuchFieldException("Missing refresher field");
        found.setAccessible(true);
        return found;
    }

    private static Method uniqueFutureMethod(Class<?> owner) throws NoSuchMethodException {
        Method found = null;
        for (Method method : owner.getDeclaredMethods()) {
            int flags = method.getModifiers();
            if (Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                    || Modifier.isNative(flags) || method.isBridge()
                    || method.getParameterCount() != 0
                    || !Future.class.isAssignableFrom(method.getReturnType())) continue;
            if (found != null) throw new NoSuchMethodException("Ambiguous refresh method");
            found = method;
        }
        if (found == null) throw new NoSuchMethodException("Missing refresh method");
        found.setAccessible(true);
        return found;
    }

    private static Method requestMethod(Class<?> service) throws NoSuchMethodException {
        // The fourth parameter is a platform callback. We neither load nor invoke it.
        Method found = null;
        for (Method method : service.getDeclaredMethods()) {
            if (!method.getName().equals("onSuggestConversationActions")) continue;
            Class<?>[] p = method.getParameterTypes();
            if (found != null || method.getReturnType() != void.class || p.length != 4
                    || p[0] != TextClassificationSessionId.class || p[1] != ConversationActions.Request.class
                    || p[2] != CancellationSignal.class || p[3].isPrimitive())
                throw new NoSuchMethodException();
            found = method;
        }
        if (found == null) throw new NoSuchMethodException();
        found.setAccessible(true);
        return found;
    }

    private static boolean eligible(Notification n) {
        return n != null && Notification.CATEGORY_MESSAGE.equals(n.category)
                && n.visibility != Notification.VISIBILITY_SECRET
                && (n.flags & (Notification.FLAG_GROUP_SUMMARY | Notification.FLAG_ONGOING_EVENT
                    | Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_NO_CLEAR)) == 0
                && n.getAllowSystemGeneratedContextualActions() && n.getContextualActions().isEmpty();
    }

    AsiRequestGuard.Ticket begin(AsiRequestGuard guard, Object task) throws IllegalAccessException {
        StatusBarNotification item = (StatusBarNotification) notification.get(task);
        if (item == null || !GrammarLocator.PACKAGE.equals(item.getPackageName())
                || !Process.myUserHandle().equals(item.getUser())
                || !UserHandle.getUserHandleForUid(0).equals(item.getUser())) return null;
        // Even a disallowed update invalidates an older request with the same key.
        return guard.begin(item.getKey(), GrammarLocator.PACKAGE.equals(item.getOpPkg())
                && eligible(item.getNotification()));
    }

    static void authorize(AsiRequestGuard guard, ConversationActions.Request request) {
        String caller = request.getCallingPackageName();
        if (!AsiModel.PACKAGE.equals(caller)) return;
        Bundle extras = request.getExtras();
        boolean copy = request.getTypeConfig().resolveEntityListModifications(
                Collections.singletonList(COPY)).contains(COPY);
        guard.authorize(extras.getString("notificationKey"), extras, caller,
                request.getHints(), request.getMaxSuggestions(), copy);
    }

    AsiRequestGuard.Ticket claim(AsiRequestGuard guard, Object request) throws IllegalAccessException {
        return guard.claim(requestExtras.get(request));
    }

    boolean canExtend(Object original, AsiRequestGuard.Ticket ticket) throws IllegalAccessException {
        if (original == null || sensitive.getBoolean(original)) return false;
        String id = (String) resultId.get(original);
        if (id == null || id.isEmpty()) return false;
        List<?> list = (List<?>) actions.get(original);
        if (!ticket.hasRoom(list.size())) return false;
        for (Object action : list) if (COPY.equals(actionType.get(action))) return false;
        return true;
    }

    Object merge(Object original, Object extra) throws ReflectiveOperationException {
        if (extra == null || sensitive.getBoolean(extra)) return original;
        List<?> candidates = (List<?>) actions.get(extra);
        if (candidates.size() != 1 || !COPY.equals(actionType.get(candidates.get(0)))) return original;
        // Never open a suggestion's extras. Let the assistant build its own action.
        List<Object> combined = new ArrayList<>((List<?>) actions.get(original));
        combined.add(candidates.get(0));
        Object builder = resultBuilder.invoke(null, combined);
        builderId.set(builder, resultId.get(original));
        return resultBuild.invoke(builder);
    }

    Object configure(Context context, String selection) throws Exception {
        return configureBytes(context, selection == null ? null : modelBytes(context, selection));
    }

    /** One independent classifier for the process. Its own model provider handles reloads. */
    Object configureBytes(Context context, byte[] data) throws Exception {
        if (data == null && supplemental == null) return null;
        AssetFileDescriptor fd = data == null ? null : memfd(data);
        try {
            Future<?> ready;
            if (supplemental == null) {
                Object options = newOptions.invoke(null);
                // The extra model is rules-only, with locale "*". Give it a fixed language
                // rather than loading another language ID model or changing system locales.
                setLocales.invoke(options, singleton.invoke(null, Locale.CHINESE));
                provider = newProvider.invoke(null, fd);
                setModel.invoke(options, provider);
                Object config = buildOptions.invoke(options);
                supplemental = createClassifier.invoke(null, context, config);
                fd = null; // The host's provider now owns the descriptor.
                ready = (Future<?>) initialized.get(supplemental);
            } else {
                updateProvider.invoke(provider, fd);
                fd = null;
                ready = (Future<?>) refresh.invoke(refresher.get(supplemental));
            }
            ready.get(5, TimeUnit.SECONDS);
            return data == null ? null : supplemental;
        } finally {
            if (fd != null) fd.close();
        }
    }

    static byte[] modelBytes(Context context, String selection) throws Exception {
        Context ext = context.createPackageContext(AsiModel.EXT, 0);
        try (InputStream input = ext.getAssets().open(AsiModel.ASSET)) {
            return AsiModel.build(input, selection);
        }
    }

    private static AssetFileDescriptor memfd(byte[] data) throws Exception {
        FileDescriptor fd = Os.memfd_create("notification-languages", OsConstants.MFD_CLOEXEC);
        try {
            for (int at = 0; at < data.length;) {
                int n = Os.pwrite(fd, data, at, data.length - at, at);
                if (n <= 0) throw new IOException("Short model write");
                at += n;
            }
            return new AssetFileDescriptor(ParcelFileDescriptor.dup(fd), 0, data.length);
        } finally {
            Os.close(fd);
        }
    }
}
