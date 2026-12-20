package com.ypemc.messagesotpenhance;

import android.app.Application;
import android.app.Notification;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Looper;
import android.os.UserHandle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.textclassifier.ConversationAction;
import android.view.textclassifier.ConversationActions;
import android.view.textclassifier.TextClassifier;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * No installation and no Binder classification requests. Simulate the framework's hook
 * dispatcher only. The supplemental classifier, TC3A model and module are real.
 */
@SuppressWarnings("deprecation")
public final class CheckAsi {
    private static final ClassLoader LOADER = CheckAsi.class.getClassLoader();
    private static final String MESSAGES = GrammarLocator.PACKAGE;
    private static final String SAMPLE = "验证码：314159";
    private static final String[] EXAMPLES = {"000012","314159","271828","000000","815624","942357"};

    private final Map<Method, XposedInterface.Hooker> callbacks = new HashMap<>();
    private final LinkedBlockingQueue<String> states = new LinkedBlockingQueue<>();
    private final Map<String,Object> choices = new HashMap<>();
    private SharedPreferences.OnSharedPreferenceChangeListener listener;
    private SharedPreferences prefs;
    private AsiHooks.ConfigObserver configObserver;
    private AsiHooks.ModelLoader modelLoader;
    private final AsiHost host;
    private final Context context;
    private final Path dir;
    private final Object task;
    private final StatusBarNotification notification;
    private final Object empty;
    private final AtomicInteger subscriptions = new AtomicInteger();
    private Context service;
    private boolean failFirstSubscription;
    private int passes;
    private Object model;

    public static void main(String[] args) {
        try {
            if (args.length == 2 && "--scan-only".equals(args[0])) {
                require(AsiLocator.scan(args[1]) != null, "No unique ASI bindings found");
                System.out.println("ASI structure matched. Runtime behavior was not tested.");
                return;
            }
            Looper.prepareMainLooper();
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object process = thread.getMethod("systemMain").invoke(null);
            Context system = (Context) thread.getMethod("getSystemContext").invoke(process);
            Context context = system.createPackageContext(AsiModel.PACKAGE, 0);
            Path directory = Path.of(args[0]);
            new CheckAsi(context, directory).firstNotification();
            new CheckAsi(context, directory).run();
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private CheckAsi(Context ctx, Path directory) throws Exception {
        context = ctx;
        dir = directory;
        host = new AsiHost(LOADER, ctx.getApplicationInfo().sourceDir);
        notification = sample(MESSAGES, MESSAGES, 0, true);
        task = task(notification);
        empty = result(List.of(), false);
    }

    private static void require(boolean valid, String name) {
        if (!valid) throw new AssertionError(name);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(LOADER, new Class<?>[]{type}, handler));
    }

    private XposedInterface.HookBuilder hook(Method method) {
        return proxy(XposedInterface.HookBuilder.class, (self, operation, args) -> switch (operation.getName()) {
            case "setExceptionMode" -> self;
            case "intercept" -> {
                require(callbacks.put(method, (XposedInterface.Hooker)args[0]) == null, "duplicate hook");
                yield proxy(XposedInterface.HookHandle.class, (h, m, a) -> callbacks.remove(method));
            }
            default -> throw new AssertionError(operation);
        });
    }

    private AsiHooks.Unregister hook(Method method, AsiHooks.Interceptor interceptor) {
        XposedInterface.HookHandle handle = hook(method).intercept(chain ->
                interceptor.intercept(new AsiHooks.Chain() {
                    @Override public Object thisObject() {
                        return chain.getThisObject();
                    }

                    @Override public Object arg(int index) {
                        return chain.getArg(index);
                    }

                    @Override public Object proceed() throws Throwable {
                        return chain.proceed();
                    }

                    @Override public Object proceedWith(Object instance) throws Throwable {
                        return chain.proceedWith(instance);
                    }
                }));
        return handle::unhook;
    }

    private byte[] model(Context app) throws Exception {
        if (!Boolean.TRUE.equals(choices.get(Engines.NOTIFICATIONS))) return null;
        String selection = (String) choices.getOrDefault(Engines.KEY, Engines.DEFAULT);
        if (AsiModel.patterns(selection) == null) return null;
        Resources resources = app.getPackageManager().getResourcesForApplication(AsiModel.EXT);
        try (InputStream asset = resources.getAssets().open(AsiModel.ASSET)) {
            return AsiModel.build(asset, selection);
        }
    }

    private AsiHooks install() throws Throwable {
        prefs = proxy(SharedPreferences.class, (self, method, args) -> switch (method.getName()) {
            case "registerOnSharedPreferenceChangeListener" -> {
                listener = (SharedPreferences.OnSharedPreferenceChangeListener) args[0];
                yield null;
            }
            case "getString", "getBoolean" -> choices.getOrDefault(args[0], args[1]);
            default -> throw new AssertionError(method);
        });
        AsiHooks.Runtime runtime = new AsiHooks.Runtime() {
            @Override public AsiHooks.Unregister hook(Method method, AsiHooks.Interceptor interceptor) {
                return CheckAsi.this.hook(method, interceptor);
            }

            @Override public void log(int priority, String tag, String message) {
                states.add(message);
            }

            @Override public void subscribe(Context app, AsiHooks.ConfigObserver observer)
                    throws Exception {
                require(Looper.myLooper() != Looper.getMainLooper(), "subscription on main thread");
                if (subscriptions.incrementAndGet() == 1 && failFirstSubscription)
                    throw new java.io.IOException("simulated unavailable settings");
                configObserver = observer;
                modelLoader = CheckAsi.this::model;
                prefs.registerOnSharedPreferenceChangeListener((source, key) -> {
                    if (key == null || Engines.KEY.equals(key)
                            || Engines.NOTIFICATIONS.equals(key)) {
                        configObserver.update(modelLoader);
                    }
                });
                observer.update(modelLoader);
            }
        };
        AsiHooks hooks = AsiHooks.install(runtime, context.getApplicationInfo().sourceDir, LOADER);
        require(hooks != null, "install ASI");
        require(callbacks.size() == 4, "ASI bindings " + states);
        return hooks;
    }

    private void createClassifierService() throws Throwable {
        service = new ContextWrapper(context) {
            @Override public Context getApplicationContext() { return context; }
        };
        call(host.serviceCreated, service, null, null, instance -> null);
    }

    public static final class FixtureApplication extends Application {
        Context app;
        @Override public Context getApplicationContext() { return app; }
    }

    public static final class FixtureListener extends NotificationListenerService {}

    private void firstNotification() throws Throwable {
        String data = Files.readString(dir.resolve("profile.txt")).trim();
        choices.put(Engines.KEY, Engines.external("com.ypemc.messagesotpenhance.otphelper/.RulesService", data));
        choices.put(Engines.NOTIFICATIONS, true);
        AsiHooks hooks = install();
        Class<?> assistant = Class.forName(
                "com.google.android.apps.miphone.aiai.common.notification.service.AiAiNotificationAssistantService",
                false, LOADER);
        require(NotificationListenerService.class.isAssignableFrom(assistant), "ASI assistant type");
        // Exercise the actual factory with the isolated dispatcher's four callbacks.
        Field installed = PccBootstrap.class.getDeclaredField("installed");
        installed.setAccessible(true);
        require(installed.get(null) == null, "expected isolated bootstrap");
        installed.set(null, hooks);
        try {
            PccEntryFactory factory = new PccEntryFactory();
            FixtureApplication app = (FixtureApplication) factory.instantiateApplication(
                    LOADER, FixtureApplication.class.getName());
            app.app = context; // As on Android, only available after instantiateApplication.
            factory.instantiateService(LOADER, FixtureListener.class.getName(), null);
            factory.instantiateService(LOADER, FixtureListener.class.getName(), null);
            expectState(true);
            require(service == null, "classifier started before first notification");
            Object result = suggest("【示例服务】您的验证码为314159，请勿泄露。");
            require(service != null && passes == 1 && correct(result, "314159"), "first notification");
            require(subscriptions.get() == 1, "duplicate notification subscriptions");
            System.out.println("OTPHelper ready before classifier creation. First notification passed.");
        } finally {
            installed.set(null, null);
        }
    }

    private void expectState(boolean ready) throws InterruptedException {
        String event = states.poll(8, TimeUnit.SECONDS);
        require((ready ? "Notification language rules ready." : "System notification suggestions only.")
                .equals(event), "unexpected adapter state: " + event);
    }

    private void change(String key, Object value, boolean ready) throws InterruptedException {
        choices.put(key, value);
        configObserver.update(modelLoader);
        expectState(ready);
    }

    private StatusBarNotification sample(String pkg, String op, int user, boolean allow) {
        Notification message = new Notification.Builder(context, "fixture")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAllowSystemGeneratedContextualActions(allow).build();
        return new StatusBarNotification(pkg, op, 101, "fixture", 10001, 1, 0, message,
                UserHandle.getUserHandleForUid(user * 100000), 1);
    }

    private Object task(StatusBarNotification item) throws Exception {
        return host.assistantTask.getDeclaringClass().getConstructor(Class.forName("qsn"),
                StatusBarNotification.class, long.class).newInstance(null, item, 0L);
    }

    private static Object get(Object object, String name) throws ReflectiveOperationException {
        return object.getClass().getField(name).get(object);
    }

    private static Object result(List<?> actions, boolean sensitive) throws Exception {
        Object builder = Class.forName("aipt").getMethod("a", List.class).invoke(null, actions);
        builder.getClass().getField("b").set(builder, "synthetic-id");
        builder.getClass().getMethod("b", boolean.class).invoke(builder, sensitive);
        return builder.getClass().getMethod("a").invoke(builder);
    }

    // A fixture for the service callback. The object stays in this process. The platform
    // metadata is used solely to test the caller checks, without contacting a service.
    private static ConversationActions.Request request(String text, Bundle extras, String caller, int limit,
                                                       boolean includeCopy) throws Exception {
        var message = new ConversationActions.Message.Builder(ConversationActions.Message.PERSON_USER_OTHERS)
                .setText(text).build();
        var type = new TextClassifier.EntityConfig.Builder();
        if (!includeCopy) type.setExcludedTypes(List.of("copy"));
        var request = new ConversationActions.Request.Builder(List.of(message)).setTypeConfig(type.build())
                .setHints(List.of(ConversationActions.Request.HINT_FOR_NOTIFICATION))
                .setExtras(extras).setMaxSuggestions(limit).build();
        Class<?> metadata = Class.forName("android.view.textclassifier.SystemTextClassifierMetadata");
        Method set = request.getClass().getDeclaredMethod("setSystemTextClassifierMetadata", metadata);
        set.setAccessible(true);
        set.invoke(request, metadata.getConstructor(String.class, int.class, boolean.class)
                .newInstance(caller, 0, false));
        return request;
    }

    private static Object input(String text, Bundle extras, int limit) throws Exception {
        Class<?> message = Class.forName("aipp");
        Object item = message.getConstructor(Class.forName("dkt"), Long.class, CharSequence.class, Bundle.class)
                .newInstance(message.getField("b").get(null), 1L, text, Bundle.EMPTY);
        Class<?> type = Class.forName("aipr");
        Object builder = type.getConstructor(List.class).newInstance(List.of(item));
        type.getField("c").set(builder, extras);
        type.getMethod("b", int.class).invoke(builder, limit);
        return type.getMethod("a").invoke(builder);
    }

    private interface Proceed { Object run(Object instance) throws Throwable; }

    private Object call(Method method, Object receiver, Object arg0, Object arg1, Proceed proceed)
            throws Throwable {
        return callbacks.get(method).intercept(proxy(XposedInterface.Chain.class,
                (self, operation, args) -> switch (operation.getName()) {
                    case "getThisObject" -> receiver;
                    case "getArg" -> (int)args[0] == 0 ? arg0 : arg1;
                    case "proceed" -> proceed.run(receiver);
                    case "proceedWith" -> proceed.run(args[0]);
                    default -> throw new AssertionError(operation);
                }));
    }

    private Object simulate(Object job, String text, String caller, int limit, boolean copy,
                            Object stock) throws Throwable {
        Bundle extras = new Bundle();
        extras.putString("notificationKey", notification.getKey());
        var request = request(text, extras, caller, limit, copy);
        Object input = input(text, request.getExtras(), limit);
        Object originalClassifier = new Object();
        passes = 0;
        return call(host.assistantTask, job, null, null, t -> {
            if (service == null) createClassifierService();
            return call(host.serviceRequest, service, null, request, s ->
                    call(host.classify, originalClassifier, input, null, engine -> {
                        if (engine == originalClassifier) return stock;
                        model = engine;
                        passes++;
                        return host.classify.invoke(engine, input);
                    }));
        });
    }

    private Object suggest(String text) throws Throwable {
        return simulate(task, text, AsiModel.PACKAGE, 3, true, empty);
    }

    private static List<?> list(Object result) throws Exception {
        return (List<?>) get(result, "a");
    }

    // Read only the synthetic test output in this probe. Production code never opens it.
    private static boolean correct(Object result, String expected) throws Exception {
        List<?> actions = list(result);
        if (expected.equals("-")) return actions.isEmpty();
        if (actions.size() != 1 || !"synthetic-id".equals(get(result, "b"))) return false;
        Object item = actions.get(0);
        Bundle data = ((Bundle)get(item, "e")).getBundle("entities-extras");
        return "copy".equals(get(item, "a")) && data != null && expected.equals(data.getString("text"));
    }

    private void noPass(Object job, String caller, int limit, boolean copy, Object initial) throws Throwable {
        Object result = simulate(job, SAMPLE, caller, limit, copy, initial);
        require(result == initial && passes == 0, "must return original without a supplemental pass");
    }

    // In a separate local instance, let ASI's own adapter convert the platform request
    // and result, including the public ConversationAction used by the assistant.
    private void platformAction() throws Exception {
        Class<?> bridge = Class.forName("wor");
        Object adapter = bridge.getConstructor(Context.class, Class.forName("wvg"), Class.forName("yph"),
                Class.forName("agvi"), Class.forName("oje")).newInstance(context, null, null, null, null);
        Field classifier = bridge.getDeclaredField("e");
        classifier.setAccessible(true);
        classifier.set(adapter, model);
        var request = request("【演示】您的验证码是 314159。", new Bundle(), AsiModel.PACKAGE, 3, true);
        Class<?> input = Class.forName("jde");
        Class<?> sequence = Class.forName("afxh");
        Object fixture = input.getConstructor(sequence, Class.forName("jdk"), sequence, int.class,
                String.class, Object.class, Bundle.class).newInstance(null, null, null, 3,
                        AsiModel.PACKAGE, request, request.getExtras());
        ConversationActions response = (ConversationActions) bridge.getMethod("a", input, boolean.class)
                .invoke(adapter, fixture, false);
        List<ConversationAction> actions = response.getConversationActions();
        require(actions.size() == 1 && "copy".equals(actions.get(0).getType()), "public copy type");
        Bundle entities = actions.get(0).getExtras().getBundle("entities-extras");
        require(entities != null && "314159".equals(entities.getString("text")), "public copy value");
    }

    private void controls() throws Throwable {
        noPass(task, "example.invalid", 3, true, empty);
        noPass(task(sample("example.invalid", "example.invalid", 0, true)), AsiModel.PACKAGE, 3, true, empty);
        noPass(task(sample(MESSAGES, "example.invalid", 0, true)), AsiModel.PACKAGE, 3, true, empty);
        noPass(task(sample(MESSAGES, MESSAGES, 10, true)), AsiModel.PACKAGE, 3, true, empty);
        noPass(task(sample(MESSAGES, MESSAGES, 0, false)), AsiModel.PACKAGE, 3, true, empty);
        var hidden = sample(MESSAGES, MESSAGES, 0, true);
        hidden.getNotification().visibility = Notification.VISIBILITY_SECRET;
        noPass(task(hidden), AsiModel.PACKAGE, 3, true, empty);
        noPass(task, AsiModel.PACKAGE, 3, false, empty);
        noPass(task, AsiModel.PACKAGE, 3, true, result(List.of(), true));
        Object prior = suggest(SAMPLE);
        require(passes == 1 && correct(prior, "314159"), "baseline Chinese");
        platformAction();
        noPass(task, AsiModel.PACKAGE, 3, true, prior);
        Object reply = Class.forName("aipn").getConstructor(String.class,
                Class.forName("androidx.core.app.RemoteActionCompat"), CharSequence.class, float.class,
                Bundle.class).newInstance("text_reply", null, "OK", 0.8f, Bundle.EMPTY);
        Object existing = result(List.of(reply), false);
        noPass(task, AsiModel.PACKAGE, 1, true, existing);
        Object merged = simulate(task, SAMPLE, AsiModel.PACKAGE, 2, true, existing);
        require(list(merged).size() == 2 && list(merged).get(0) == reply && list(existing).size() == 1
                && "copy".equals(get(list(merged).get(1), "a")), "preserve replies and order");
        require(suggest("订单号：314159") == empty, "order number");
        require(correct(suggest("验证码：314-159"), "314159"), "hyphenated code");
        require(correct(suggest("验证码：314 159"), "314159"), "space-separated code");
        require(correct(suggest("验证码：a3CD5k"), "a3CD5k"), "alphanumeric case");
        System.out.println("Source, profile, opt-out, sensitivity, limits and merge controls passed.");
    }

    private void corpus(String name) throws Throwable {
        int positives = 0, chinese = 0, negatives = 0;
        for (String row : Files.readAllLines(dir.resolve("cases.tsv"))) {
            String[] fields = row.split("\t", 3);
            for (String digits : EXAMPLES) {
                Object response = suggest(fields[2].replace("N", digits));
                boolean positive = fields[1].equals("positive");
                require(passes == 1 && correct(response, positive ? digits : "-"),
                        "unexpected template result at " + (positives + negatives));
                if (!positive) negatives++;
                else {
                    positives++;
                    if (fields[0].equals("zh")) chinese++;
                }
            }
        }
        require(positives == 198 && chinese == 120 && negatives == 12, "corpus size");
        System.out.println(name + " verified " + positives + " positives, " + chinese
                + " zh/mixed, " + negatives + " negative controls.");
    }

    private void languages(String name) throws Throwable {
        int rows = 0, positive = 0, matches = 0, negative = 0, chinese = 0, zh = 0;
        for (String row : Files.readAllLines(dir.resolve("languages.tsv"))) {
            if (row.isEmpty() || row.startsWith("#")) continue;
            rows++;
            String[] fields = row.split("\t", 3);
            Object response = suggest(fields[2]);
            boolean hit = correct(response, fields[1]);
            if ("-".equals(fields[1])) {
                require(hit, name + " false positive on row " + rows);
                negative++;
            } else {
                require(hit || response == empty, name + " wrong value on row " + rows);
                positive++;
                if (hit) matches++;
                if (fields[0].startsWith("zh")) {
                    chinese++;
                    if (hit) zh++;
                }
            }
        }
        require(rows == 87 && negative == 30, "language corpus size");
        require(name.equals("2FHey") ? matches == positive : (matches >= 41 && zh >= 19),
                name + " language regression");
        System.out.println(name + " language cases: " + matches + "/" + positive + " positives, "
                + zh + "/" + chinese + " Chinese, " + negative + " negative controls.");
    }

    private void run() throws Throwable {
        failFirstSubscription = true;
        AsiHooks hooks = install();
        hooks.preload(new ContextWrapper(context) {
            @Override public Context getApplicationContext() { return context; }
        });
        String warning = states.poll(8, TimeUnit.SECONDS);
        require(warning != null && warning.contains("settings unavailable"), "failed preload");
        createClassifierService();
        expectState(false);
        require(subscriptions.get() == 2, "classifier fallback after failed preload");
        noPass(task, AsiModel.PACKAGE, 3, true, empty);
        change(Engines.NOTIFICATIONS, true, true);
        controls();
        corpus("2FHey");
        languages("2FHey");
        String data = Files.readString(dir.resolve("profile.txt")).trim();
        String value = Engines.external("com.ypemc.messagesotpenhance.otphelper/.RulesService", data);
        change(Engines.KEY, value, true);
        corpus("OTPHelper");
        platformAction();
        languages("OTPHelper");
        require(correct(suggest("Vahvistuskoodi on 314159."), "314159"), "plugin language");
        choices.put(Engines.KEY, "external:example/.Invalid\ninvalid");
        configObserver.update(modelLoader);
        String failure = states.poll(8, TimeUnit.SECONDS);
        require(failure != null && failure.contains("IllegalArgumentException"), "invalid profile");
        noPass(task, AsiModel.PACKAGE, 3, true, empty);
        change(Engines.KEY, Engines.NATIVE, false);
        noPass(task, AsiModel.PACKAGE, 3, true, empty);
        change(Engines.KEY, Engines.DEFAULT, true);
        require(correct(suggest(SAMPLE), "314159"), "reloaded built-in rules");
        require(suggest("Vahvistuskoodi on 314159.") == empty, "plugin disabled");
        require(suggest("验证码：314159。验证码：271828。") == empty, "ambiguous result");
        require(suggest("验证码：".repeat(1024)) == empty, "long non-match");
        change(Engines.NOTIFICATIONS, false, false);
        noPass(task, AsiModel.PACKAGE, 3, true, empty);
        System.out.println("Default off, engine switches, system mode and toggle off passed.");
    }
}
