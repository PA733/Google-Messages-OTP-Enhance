package com.ypemc.messagesotpenhance;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.view.textclassifier.ConversationActions;
import android.view.textclassifier.TextClassificationSessionId;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.io.Closeable;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * A private instance of ExtServices' classifier. The host converts the opaque platform
 * request and builds ConversationActions. Its regular model manager and files stay intact.
 */
final class ExtClassifier implements Closeable {
    private static final String TC = "com.android.textclassifier.";
    private static final String ACTIONS = "actions_suggestions";
    private static final String ANNOTATOR = "annotator";
    private static final String LANGUAGE = "lang_id";
    // One immutable method binding per host loader. Profile switches only change models.
    private static Constructor<?> actionsTask;

    private interface Inference {
        ConversationActions run(ConversationActions.Request request) throws Exception;
    }

    private final AutoCloseable model;
    private final Inference inference;
    private boolean closed;

    private ExtClassifier(AutoCloseable model, Inference inference) {
        this.model = model;
        this.inference = inference;
    }

    static ExtClassifier create(Context app, ClassLoader loader, byte[] bytes) throws Exception {
        if (bytes == null) return null;
        Class<?> type = HostCode.load(loader, TC + "common.TextClassifierSettings");
        Object settings;
        try {
            settings = construct(type, new Class<?>[]{Context.class}, app);
        } catch (NoSuchMethodException older) {
            settings = construct(type, new Class<?>[0]);
        }
        return create(app, loader, bytes, settings);
    }

    // The isolated test VM uses the host's IDeviceConfig constructor with factory defaults.
    static ExtClassifier create(Context app, ClassLoader loader, byte[] bytes, Object settings)
            throws Exception {
        Class<?> modelType = HostCode.load(loader, "com.google.android.textclassifier.ActionsSuggestionsModel");
        if (!AutoCloseable.class.isAssignableFrom(modelType)) throw new ClassCastException();
        Object actions = asset(HostCode.load(loader, TC + "common.ModelFile"),
                app.getAssets(), AsiModel.ASSET, ACTIONS);
        Object classifier = classifier(app, loader, actions, settings);
        Inference inference = resolve(app, loader, classifier);
        Field cached = AsiHost.uniqueField(classifier.getClass(), modelType, false);
        Field source = classifier.getClass().getDeclaredField("actionModelInUse");
        if (source.getType() != actions.getClass() || Modifier.isStatic(source.getModifiers()))
            throw new NoSuchFieldException("Unexpected model cache");
        source.setAccessible(true);
        AutoCloseable model;
        try (AssetFileDescriptor fd = AsiHost.memfd(bytes)) {
            model = (AutoCloseable) construct(modelType, new Class<?>[]{AssetFileDescriptor.class}, fd);
        }
        try {
            // Only seed the cache on our own instance. The native model maps the descriptor
            // directly, so it needs neither a writable app directory nor access to procfs.
            source.set(classifier, actions);
            cached.set(classifier, model);
            // Trigger native loading off the notification thread before publishing the model.
            ConversationActions.Message blank = new ConversationActions.Message.Builder(
                    ConversationActions.Message.PERSON_USER_OTHERS).setText(".").build();
            ConversationActions result = inference.run(new ConversationActions.Request.Builder(List.of(blank))
                    .setHints(List.of(ConversationActions.Request.HINT_FOR_NOTIFICATION)).build());
            if (result == null || cached.get(classifier) != model)
                throw new IllegalStateException("Supplemental model unavailable");
            return new ExtClassifier(model, inference);
        } catch (Exception | Error failure) {
            model.close();
            throw failure;
        }
    }

    private static Object construct(Class<?> type, Class<?>[] params, Object... args)
            throws ReflectiveOperationException {
        Constructor<?> constructor = type.getDeclaredConstructor(params);
        constructor.setAccessible(true);
        return constructor.newInstance(args);
    }

    private static Object asset(Class<?> file, AssetManager assets, String path, String type)
            throws Exception {
        try {
            return file.getMethod("createFromAsset", AssetManager.class, String.class, String.class)
                    .invoke(null, assets, path, type);
        } catch (NoSuchMethodException newer) {
            Method create = file.getMethod("createFromAssetFileDescriptor", String.class,
                    String.class, AssetFileDescriptor.class, boolean.class);
            try (AssetFileDescriptor fd = assets.openFd(path)) {
                return create.invoke(null, path, type, fd, true);
            }
        }
    }

    private static Object classifier(Context context, ClassLoader loader, Object actions,
                                     Object settings) throws Exception {
        Class<?> file = HostCode.load(loader, TC + "common.ModelFile");
        Class<?> lister = HostCode.load(loader, TC + "ModelFileManagerImpl$ModelFileLister");
        Class<?> settingsType = HostCode.load(loader, TC + "common.TextClassifierSettings");
        Class<?> cache = HostCode.load(loader, "androidx.collection.LruCache");
        AssetManager assets = context.getAssets();
        // Newer R8 builds cast the lister result to the host's ImmutableCollection.
        Method copy = HostCode.load(loader, "com.google.common.collect.ImmutableList")
                .getMethod("copyOf", Collection.class);
        Object empty = copy.invoke(null, List.of());
        Object annotator = asset(file, assets, "textclassifier/annotator.universal.model", ANNOTATOR);
        Object language = asset(file, assets, "textclassifier/lang_id.model", LANGUAGE);
        Map<String, Object> files = Map.of(
                ACTIONS, copy.invoke(null, List.of(actions)),
                ANNOTATOR, copy.invoke(null, List.of(annotator)),
                LANGUAGE, copy.invoke(null, List.of(language)));
        // Restrict the private manager to these three local models, even if the system has
        // a more recent downloaded actions model. Never initialize a downloader.
        Method list = lister.getDeclaredMethod("list", String.class);
        Object source = Proxy.newProxyInstance(loader, new Class<?>[]{lister}, (self, method, args) -> {
            if (!list.equals(method)) throw new UnsupportedOperationException();
            return files.getOrDefault(args[0], empty);
        });
        Object manager = construct(HostCode.load(loader, TC + "ModelFileManagerImpl"),
                new Class<?>[]{Context.class, List.class, settingsType},
                context, List.of(source), settings);
        return construct(HostCode.load(loader, TC + "TextClassifierImpl"),
                new Class<?>[]{Context.class, settingsType, HostCode.load(loader, TC + "ModelFileManager"),
                        cache}, context, settings, manager, construct(cache, new Class<?>[]{int.class}, 1));
    }

    private static Inference resolve(Context app, ClassLoader loader, Object classifier)
            throws Exception {
        Class<?> impl = classifier.getClass();
        try {
            Method suggest = impl.getDeclaredMethod("suggestConversationActions",
                    ConversationActions.Request.class);
            if (suggest.getReturnType() != ConversationActions.class
                    || Modifier.isStatic(suggest.getModifiers())) throw new ClassCastException();
            suggest.setAccessible(true);
            return request -> (ConversationActions) suggest.invoke(classifier, request);
        } catch (NoSuchMethodException inlined) {
            // Some Mainline builds inline the method into a typed service Callable. Only
            // accept a unique constructor for this exact request. Use a detached instance,
            // never the bound service, its executors or its system-wide classifier.
            Class<?> service = HostCode.load(loader, TC + "DefaultTextClassifierService");
            Constructor<?> entry = findCallable(app.getApplicationInfo().sourceDir, loader, service);
            Object local = construct(service, new Class<?>[0]);
            AsiHost.uniqueField(service, impl, false).set(local, classifier);
            return request -> (ConversationActions) ((Callable<?>)
                    entry.newInstance(local, null, request)).call();
        }
    }

    private static synchronized Constructor<?> findCallable(String apk, ClassLoader loader,
                                                            Class<?> service)
            throws ReflectiveOperationException {
        if (actionsTask != null && actionsTask.getDeclaringClass().getClassLoader() == loader)
            return actionsTask;
        Class<?> session = TextClassificationSessionId.class;
        Class<?> request = ConversationActions.Request.class;
        try (DexKitBridge bridge = HostCode.open(apk)) {
            List<MethodData> hits = bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().name("<init>").paramTypes(service.getName(),
                            session.getName(), request.getName())));
            if (hits.size() != 1) throw new NoSuchMethodException("Ambiguous actions task");
            Class<?> type = HostCode.load(loader, hits.get(0).getClassName());
            if (!Callable.class.isAssignableFrom(type))
                throw new NoSuchMethodException("Unsupported actions task");
            Constructor<?> ctor = type.getDeclaredConstructor(service, session, request);
            ctor.setAccessible(true);
            actionsTask = ctor;
            return ctor;
        }
    }

    synchronized ConversationActions suggest(ConversationActions.Request request) throws Exception {
        return closed ? null : inference.run(request);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try {
            model.close();
        } catch (Exception | LinkageError ignored) {
        }
    }
}
