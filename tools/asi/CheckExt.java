package com.ypemc.messagesotpenhance;

import android.app.Notification;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.os.Looper;
import android.os.UserHandle;
import android.service.notification.StatusBarNotification;
import android.view.textclassifier.ConversationAction;
import android.view.textclassifier.ConversationActions;
import android.view.textclassifier.TextClassificationContext;
import android.view.textclassifier.TextClassifier;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Synthetic SBNs and stock responses. Runs the actual hooks and local TC3 classifier on ART. */
@SuppressWarnings("deprecation")
public final class CheckExt implements AsiHooks.Runtime {
    private static final ClassLoader LOADER = CheckExt.class.getClassLoader();
    private static final String MESSAGES = GrammarLocator.PACKAGE;
    private static final String SAMPLE = "【示例】您的验证码是 01579246。";
    private static final String EXPECTED = "01579246";
    private final Map<String, AsiHooks.Interceptor> hooks = new HashMap<>();
    private final LinkedBlockingQueue<String> states = new LinkedBlockingQueue<>();
    private final ConversationActions empty = new ConversationActions(List.of(), "fixture");
    private final Context app;
    private final String owner;
    private final TextClassificationContext context;
    private final StatusBarNotification item;
    private AsiHooks.ConfigObserver observer;
    private TextClassifier lastSession;
    private int called;
    private int destroyed;

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object process = thread.getMethod("systemMain").invoke(null);
            Context system = (Context) thread.getMethod("getSystemContext").invoke(process);
            CheckExt fixture = new CheckExt(system.createPackageContext(args[1], 0));
            Thread test = new Thread(() -> {
                try {
                    fixture.run(new File(args[0]));
                    System.exit(0);
                } catch (Throwable error) {
                    error.printStackTrace();
                    System.exit(1);
                }
            });
            test.start();
            test.join();
        } catch (Throwable error) {
            error.printStackTrace();
            System.exit(1);
        }
    }

    private CheckExt(Context base) {
        app = new ContextWrapper(base) {
            @Override public Context getApplicationContext() { return this; }
        };
        owner = app.getPackageName();
        context = new TextClassificationContext.Builder(owner, TextClassifier.WIDGET_TYPE_NOTIFICATION).build();
        item = sample(MESSAGES, MESSAGES, 0, true);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    @Override public AsiHooks.Unregister hook(Method method, AsiHooks.Interceptor interceptor) {
        require(hooks.put(method.getName(), interceptor) == null, "duplicate hook");
        return () -> hooks.remove(method.getName());
    }

    @Override public void log(int priority, String tag, String message) {
        states.add(message);
    }

    @Override public void subscribe(Context context, AsiHooks.ConfigObserver value) {
        require(observer == null && app == context, "one subscription per process");
        observer = value;
        value.update(ctx -> DirectNotificationRuntime.model(ctx, Engines.DEFAULT));
    }

    // Avoid contacting DeviceConfig from the isolated shell process. Each accessor receives
    // its own default as an argument. Real ExtServices uses its ordinary settings constructor.
    private static Object settings() throws Exception {
        Class<?> type = LOADER.loadClass("com.android.textclassifier.common.TextClassifierSettings");
        Class<?> config = LOADER.loadClass(type.getName() + "$IDeviceConfig");
        Object defaults = Proxy.newProxyInstance(LOADER, new Class<?>[]{config}, (p, method, args) -> {
            if (method.getReturnType() == String.class) return args[args.length - 1];
            Class<?>[] params = method.getParameterTypes();
            for (int i = 0; i < params.length; i++) {
                if (params[i] == method.getReturnType()) return args[i];
            }
            throw new AssertionError(method);
        });
        try {
            Constructor<?> ctor = type.getDeclaredConstructor(config);
            ctor.setAccessible(true);
            return ctor.newInstance(defaults);
        } catch (NoSuchMethodException newer) {
            Constructor<?> ctor = type.getDeclaredConstructor(config, boolean.class);
            ctor.setAccessible(true);
            return ctor.newInstance(defaults, false);
        }
    }

    private StatusBarNotification sample(String pkg, String op, int user, boolean allow) {
        Notification n = new Notification.Builder(app, "fixture")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAllowSystemGeneratedContextualActions(allow).build();
        return new StatusBarNotification(pkg, op, 101, "fixture", 10001, 1, 0, n,
                UserHandle.getUserHandleForUid(user * 100000), 1);
    }

    private interface Proceed { Object call() throws Throwable; }

    private Object call(String method, Object argument, Proceed original) throws Throwable {
        return hooks.get(method).intercept(new AsiHooks.Chain() {
            @Override public Object thisObject() { return app; }
            @Override public Object arg(int index) { return argument; }
            @Override public Object proceed() throws Throwable { return original.call(); }
            @Override public Object proceedWith(Object object) { throw new AssertionError(); }
        });
    }

    private ConversationActions.Request request(String text, String key, int limit, boolean copy) {
        Bundle extras = new Bundle();
        extras.putString("notificationKey", key);
        TextClassifier.EntityConfig.Builder config = new TextClassifier.EntityConfig.Builder();
        if (!copy) config.setExcludedTypes(List.of("copy"));
        var message = new ConversationActions.Message.Builder(ConversationActions.Message.PERSON_USER_OTHERS)
                .setText(text).build();
        return new ConversationActions.Request.Builder(List.of(message))
                .setHints(List.of(ConversationActions.Request.HINT_FOR_NOTIFICATION))
                .setMaxSuggestions(limit).setTypeConfig(config.build()).setExtras(extras).build();
    }

    private ConversationActions simulate(StatusBarNotification n, TextClassificationContext session,
            ConversationActions.Request request, ConversationActions stock) throws Throwable {
        TextClassifier delegate = new TextClassifier() {
            @Override public ConversationActions suggestConversationActions(ConversationActions.Request req) {
                require(req == request, "request changed");
                called++;
                return stock;
            }
            @Override public void destroy() { destroyed++; }
        };
        int before = called;
        var result = (ConversationActions) call("onNotificationEnqueued", n, () -> {
            lastSession = (TextClassifier) call("createTextClassificationSession", session, () -> delegate);
            return lastSession.suggestConversationActions(request);
        });
        require(called == before + 1, "must invoke stock exactly once");
        return result;
    }

    private ConversationActions suggest(String text) throws Throwable {
        return simulate(item, context, request(text, item.getKey(), 3, true), empty);
    }

    private static boolean exact(ConversationActions result, String expected) {
        if (result.getConversationActions().size() != 1 || !"fixture".equals(result.getId())) return false;
        ConversationAction action = result.getConversationActions().get(0);
        Bundle entity = action.getExtras().getBundle("entities-extras");
        return "copy".equals(action.getType()) && entity != null && expected.equals(entity.getString("text"));
    }

    private void ready(boolean active) throws InterruptedException {
        String event = states.poll(12, TimeUnit.SECONDS);
        require((active ? "Notification language rules ready." : "System notification suggestions only.")
                .equals(event), "unexpected model state " + event);
    }

    private void controls() throws Throwable {
        var allowed = request(SAMPLE, item.getKey(), 3, true);
        var initial = simulate(item, context, allowed, empty);
        require(exact(initial, EXPECTED), "first notification");
        require(lastSession.suggestConversationActions(allowed) == empty, "expired session");
        lastSession.destroy();
        require(destroyed == 1, "session lifecycle");
        require(simulate(item, context, allowed, initial) == initial, "preserve original copy");
        var noId = new ConversationActions(List.of(), null);
        require(simulate(item, context, allowed, noId) == noId, "missing result ID");
        var reply = new ConversationAction.Builder("text_reply").setTextReply("OK").build();
        var existing = new ConversationActions(List.of(reply), "fixture");
        var merged = simulate(item, context, allowed, existing);
        require(merged.getConversationActions().size() == 2 && merged.getConversationActions().get(0) == reply
                && existing.getConversationActions().size() == 1, "preserve reply");
        require(simulate(item, context, request(SAMPLE, item.getKey(), 1, true), existing) == existing,
                "suggestion limit");
        require(simulate(item, context, request(SAMPLE, "unrelated", 3, true), empty) == empty, "key");
        require(simulate(item, context, request(SAMPLE, item.getKey(), 3, false), empty) == empty, "types");
        var other = new TextClassificationContext.Builder("invalid", TextClassifier.WIDGET_TYPE_NOTIFICATION).build();
        require(simulate(item, other, allowed, empty) == empty, "foreign session");
        var secret = sample(MESSAGES, MESSAGES, 0, true);
        secret.getNotification().visibility = Notification.VISIBILITY_SECRET;
        var ongoing = sample(MESSAGES, MESSAGES, 0, true);
        ongoing.getNotification().flags |= Notification.FLAG_ONGOING_EVENT;
        for (var blocked : List.of(secret, ongoing, sample("other", "other", 0, true),
                sample(MESSAGES, "other", 0, true), sample(MESSAGES, MESSAGES, 10, true),
                sample(MESSAGES, MESSAGES, 0, false))) {
            require(simulate(blocked, context, request(SAMPLE, blocked.getKey(), 3, true), empty) == empty,
                    "ineligible notification");
        }
        require(suggest("验证码：314159。验证码：271828。") == empty, "ambiguous");
        require(suggest("订单号：01579246") == empty, "order");
        System.out.println("ExtServices source, session, opt-out, ambiguity and merge controls passed.");
    }

    private void corpus(File directory, String name) throws Throwable {
        for (String template : List.of("OTP ", "OTP:", "Verification code ", "验证码：", "您的驗證碼是 ")) {
            require(exact(suggest(template + EXPECTED), EXPECTED), name + " eight-digit code");
        }
        int templates = 0;
        for (String row : Files.readAllLines(new File(directory, "cases.tsv").toPath())) {
            String[] parts = row.split("\t", 3);
            for (String digits : List.of("000012", "314159", "271828", "000000", "815624", "942357")) {
                var result = suggest(parts[2].replace("N", digits));
                require(parts[1].equals("positive") ? exact(result, digits) : result == empty,
                        name + " template " + templates);
                templates++;
            }
        }
        require(templates == 210, "template count");
        int matched = 0, positive = 0, chinese = 0, negative = 0;
        for (String line : Files.readAllLines(new File(directory, "languages.tsv").toPath())) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] fields = line.split("\t", 3);
            var result = suggest(fields[2]);
            if ("-".equals(fields[1])) {
                require(result == empty, name + " false positive " + negative);
                negative++;
            } else {
                positive++;
                if (exact(result, fields[1])) {
                    matched++;
                    if (fields[0].startsWith("zh")) chinese++;
                } else {
                    require(result == empty, name + " incorrect result " + positive);
                }
            }
        }
        System.out.println(name + " templates=" + templates + " exact=" + matched + "/" + positive + " Chinese=" + chinese
                + " negatives=" + negative);
        require(positive == 57 && negative == 30, "corpus size");
        require(name.equals("2FHey") ? matched == positive : matched >= 41 && chinese >= 19,
                name + " regression");
    }

    private void run(File dir) throws Throwable {
        var adapter = ExtHooks.install(this, owner, LOADER, (ctx, bytes) -> bytes == null ? null
                : ExtClassifier.create(ctx, LOADER, bytes, settings()));
        require(adapter != null && hooks.size() == 3, "assistant methods");
        require(suggest(SAMPLE) == empty, "unconfigured");
        call("onCreate", null, () -> null);
        call("onCreate", null, () -> null);
        ready(true);
        controls();
        corpus(dir, "2FHey");
        String profile = new String(Files.readAllBytes(new File(dir, "profile.txt").toPath()),
                StandardCharsets.UTF_8).trim();
        String plugin = Engines.external("com.ypemc.messagesotpenhance.otphelper/.RulesService", profile);
        observer.update(ctx -> DirectNotificationRuntime.model(ctx, plugin));
        ready(true);
        corpus(dir, "OTPHelper");
        observer.update(ctx -> DirectNotificationRuntime.model(ctx, Engines.NATIVE));
        ready(false);
        require(suggest(SAMPLE) == empty, "native mode");
        observer.update(ctx -> DirectNotificationRuntime.model(ctx, Engines.DEFAULT));
        ready(true);
        require(exact(suggest(SAMPLE), EXPECTED), "reload");
        System.out.println(owner + " supplemental classifier and live switches passed.");
    }
}
