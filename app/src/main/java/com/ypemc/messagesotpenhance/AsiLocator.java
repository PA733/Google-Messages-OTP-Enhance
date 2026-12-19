package com.ypemc.messagesotpenhance;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.List;
import java.util.zip.ZipFile;

/**
 * Resolves ASI's obfuscated notification and tclib bindings structurally via DexKit.
 * Every anchor must match uniquely; any ambiguity returns null so the host stays untouched.
 */
final class AsiLocator {
    static final String SERVICE =
            "com.google.android.apps.miphone.aiai.textclassifier.service.QAiaiTextClassifierService";
    static final String CLASSIFIER =
            "com.google.knowledge.cerebra.sense.textclassifier.tclib.TextClassifierLibImpl";
    private static final String SBN = "android.service.notification.StatusBarNotification";
    private static final String CONTEXT = "android.content.Context";
    private static final String BUNDLE = "android.os.Bundle";
    private static final String AFD = "android.content.res.AssetFileDescriptor";
    private static final String CLOSEABLE = "java.io.Closeable";
    private static final String LIST = "java.util.List";
    private static final String FUTURE = "java.util.concurrent.Future";
    private static final String STRING = "java.lang.String";
    private static final String OBJECT = "java.lang.Object";

    private AsiLocator() {}

    static final class Spec {
        static final int FIELDS = 9;
        final String taskClass;
        final String classifyMethod;
        final String requestClass;
        final String actionClass;
        final String createClassifierMethod;
        final String optionsClass;
        final String setModelMethod;
        final String modelClass;
        final String setLocalesMethod;

        Spec(String taskClass, String classifyMethod, String requestClass, String actionClass,
             String createClassifierMethod, String optionsClass, String setModelMethod,
             String modelClass, String setLocalesMethod) {
            this.taskClass = taskClass;
            this.classifyMethod = classifyMethod;
            this.requestClass = requestClass;
            this.actionClass = actionClass;
            this.createClassifierMethod = createClassifierMethod;
            this.optionsClass = optionsClass;
            this.setModelMethod = setModelMethod;
            this.modelClass = modelClass;
            this.setLocalesMethod = setLocalesMethod;
        }

        String[] encode() {
            return new String[]{
                    taskClass, classifyMethod, requestClass, actionClass, createClassifierMethod,
                    optionsClass, setModelMethod, modelClass, setLocalesMethod
            };
        }

        static Spec decode(String[] values) {
            if (values == null || values.length != FIELDS) return null;
            for (String v : values) {
                if (v == null || v.isEmpty() || v.length() > 256) return null;
                for (int i = 0; i < v.length(); i++) {
                    char c = v.charAt(i);
                    if (c != '.' && c != '$' && c != '_' && !Character.isLetterOrDigit(c)) return null;
                }
            }
            return new Spec(values[0], values[1], values[2], values[3], values[4],
                    values[5], values[6], values[7], values[8]);
        }
    }

    static boolean matchesTaskStrings(Collection<String> literals) {
        if (!literals.contains("notificationKey") || !literals.contains("key_contextual_actions"))
            return false;
        for (String s : literals) {
            if (s.startsWith("SmartSuggestionsProcessor")) return true;
        }
        return false;
    }

    static boolean matchesResultStrings(Collection<String> literals) {
        boolean header = false, id = false, sensitive = false;
        for (String s : literals) {
            if (s.contains("ConversationActions{") && s.contains("conversationActions=")) header = true;
            if (s.contains("id=")) id = true;
            if (s.contains("sensitive=")) sensitive = true;
        }
        return header && id && sensitive;
    }

    static boolean matchesOptionsStrings(Collection<String> literals) {
        boolean header = false, model = false;
        for (String s : literals) {
            if (s.contains("TextClassifierOptions{")) header = true;
            if (s.contains("actionsSuggestionsModelProvider")) model = true;
        }
        return header && model;
    }

    private static boolean hasNativeClassifier(String apk) {
        try (ZipFile zip = new ZipFile(apk)) {
            return zip.stream().anyMatch(entry -> !entry.isDirectory()
                    && entry.getName().startsWith("lib/")
                    && entry.getName().endsWith("/libtextclassifier3_jni_aiai.so"));
        } catch (Exception ignored) {
            return false;
        }
    }

    static Spec scan(String apk) {
        if (apk == null || !hasNativeClassifier(apk)) return null;
        System.loadLibrary("dexkit");
        try (DexKitBridge bridge = DexKitBridge.create(apk)) {
            bridge.setThreadNum(3);
            ClassData service = uniqueClass(bridge, SERVICE);
            ClassData classifier = uniqueClass(bridge, CLASSIFIER);
            if (service == null || classifier == null || !validService(service)) return null;

            String taskClass = findAssistantTask(bridge);
            if (taskClass == null) return null;

            MethodData classify = findClassify(classifier);
            if (classify == null) return null;
            ClassData request = classify.getParamTypes().get(0);
            ClassData result = classify.getReturnType();
            if (request == null || result == null) return null;
            if (uniqueInstanceField(request, BUNDLE) == null) return null;
            FieldData actionsField = findListField(result);
            if (actionsField == null || uniqueInstanceField(result, STRING) == null
                    || uniqueInstanceField(result, "boolean") == null) return null;
            ClassData immutableList = actionsField.getType();
            if (immutableList == null || uniqueMethod(immutableList, true,
                    immutableList.getName(), OBJECT) == null) return null;
            MethodData resultBuilderMethod = uniqueMethod(result, true, null, LIST);
            if (resultBuilderMethod == null) return null;
            ClassData resultBuilder = resultBuilderMethod.getReturnType();
            if (resultBuilder == null || uniqueInstanceField(resultBuilder, STRING) == null
                    || uniqueMethod(resultBuilder, false, result.getName()) == null) return null;

            String actionClass = findActionClass(bridge);
            if (actionClass == null) return null;

            MethodData createClassifier = findCreateClassifier(classifier);
            if (createClassifier == null) return null;
            ClassData options = createClassifier.getParamTypes().get(1);
            ClassData optionsBuilder = findOptionsBuilder(options);
            if (optionsBuilder == null) return null;

            MethodData setModel = findSetter(optionsBuilder, null,
                    "Null actionsSuggestionsModelProvider");
            MethodData setLocales = findSetter(optionsBuilder, immutableList.getName(),
                    "Null actionsSuggestionsLocales");
            if (setModel == null || setLocales == null) return null;
            ClassData model = setModel.getParamTypes().get(0);
            if (model == null || uniqueMethod(model, true, model.getName(), AFD) == null
                    || uniqueMethod(model, false, "void", CLOSEABLE) == null) return null;

            if (!validClassifierFields(classifier)) return null;

            return new Spec(
                    taskClass,
                    classify.getName(),
                    request.getName(),
                    actionClass,
                    createClassifier.getName(),
                    options.getName(),
                    setModel.getName(),
                    model.getName(),
                    setLocales.getName()
            );
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static ClassData uniqueClass(DexKitBridge bridge, String name) {
        List<ClassData> list = bridge.findClass(FindClass.create().matcher(
                ClassMatcher.create().className(name)));
        return list.size() == 1 ? list.get(0) : null;
    }

    private static boolean validService(ClassData service) {
        boolean hasOnCreate = false;
        int suggestCount = 0;
        for (MethodData m : service.getMethods()) {
            int flags = m.getModifiers();
            if (Modifier.isStatic(flags) || Modifier.isAbstract(flags)) continue;
            if ("onCreate".equals(m.getName()) && m.getParamCount() == 0
                    && "void".equals(m.getReturnTypeName())) {
                hasOnCreate = true;
            } else if ("onSuggestConversationActions".equals(m.getName()) && m.getParamCount() == 4
                    && "void".equals(m.getReturnTypeName())) {
                List<String> p = m.getParamTypeNames();
                if ("android.view.textclassifier.TextClassificationSessionId".equals(p.get(0))
                        && "android.view.textclassifier.ConversationActions$Request".equals(p.get(1))
                        && "android.os.CancellationSignal".equals(p.get(2))) {
                    suggestCount++;
                }
            }
        }
        return hasOnCreate && suggestCount == 1;
    }

    private static String findAssistantTask(DexKitBridge bridge) {
        String match = null;
        for (ClassData candidate : bridge.findClass(FindClass.create().matcher(
                ClassMatcher.create().addInterface("java.lang.Runnable").addFieldForType(SBN)))) {
            if (uniqueInstanceField(candidate, SBN) == null) continue;
            MethodData run = uniqueMethodByName(candidate, "run", "void");
            if (run == null || !matchesAssistantMethod(run)) continue;
            if (match != null) return null;
            match = candidate.getName();
        }
        return match;
    }

    private static boolean matchesAssistantMethod(MethodData run) {
        if (matchesTaskStrings(run.getUsingStrings())) return true;
        for (MethodData invoked : run.getInvokes()) {
            if (invoked.isMethod() && matchesTaskStrings(invoked.getUsingStrings())) return true;
        }
        return false;
    }

    private static MethodData findClassify(ClassData classifier) {
        MethodData match = null;
        for (MethodData m : classifier.getMethods()) {
            int flags = m.getModifiers();
            if (!m.isMethod() || Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                    || m.getParamCount() != 1 || "void".equals(m.getReturnTypeName())) continue;
            List<String> strings = m.getUsingStrings();
            if (!strings.contains("entities-extras") || !strings.contains("action-intent")) continue;
            ClassData ret = m.getReturnType();
            MethodData toString = ret == null ? null : uniqueMethodByName(ret, "toString", STRING);
            if (toString == null || !matchesResultStrings(toString.getUsingStrings())) continue;
            if (match != null) return null;
            match = m;
        }
        return match;
    }

    private static String findActionClass(DexKitBridge bridge) {
        List<MethodData> ctors = bridge.findMethod(FindMethod.create().matcher(
                MethodMatcher.create().name("<init>").returnType("void").paramTypes(
                        STRING, "androidx.core.app.RemoteActionCompat",
                        "java.lang.CharSequence", "float", BUNDLE)));
        if (ctors.size() != 1) return null;
        ClassData cls = ctors.get(0).getDeclaredClass();
        return cls != null && uniqueInstanceField(cls, STRING) != null ? cls.getName() : null;
    }

    private static MethodData findCreateClassifier(ClassData classifier) {
        MethodData match = null;
        for (MethodData m : classifier.getMethods()) {
            if (!m.isMethod() || !Modifier.isStatic(m.getModifiers()) || m.getParamCount() != 2
                    || !CLASSIFIER.equals(m.getReturnTypeName())) continue;
            List<String> params = m.getParamTypeNames();
            if (!CONTEXT.equals(params.get(0))) continue;
            ClassData options = m.getParamTypes().get(1);
            MethodData toString = options == null ? null
                    : uniqueMethodByName(options, "toString", STRING);
            if (toString == null || !matchesOptionsStrings(toString.getUsingStrings())) continue;
            if (match != null) return null;
            match = m;
        }
        return match;
    }

    private static ClassData findOptionsBuilder(ClassData options) {
        ClassData match = null;
        for (MethodData m : options.getMethods()) {
            if (!m.isMethod() || !Modifier.isStatic(m.getModifiers()) || m.getParamCount() != 0)
                continue;
            ClassData candidate = m.getReturnType();
            if (candidate == null || candidate.getName().equals(options.getName())) continue;
            if (uniqueMethod(candidate, false, options.getName()) == null) continue;
            if (match != null) return null;
            match = candidate;
        }
        return match;
    }

    private static MethodData findSetter(ClassData builder, String expectedParam, String marker) {
        MethodData match = null;
        for (MethodData m : builder.getMethods()) {
            int flags = m.getModifiers();
            if (!m.isMethod() || Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                    || m.getParamCount() != 1 || !"void".equals(m.getReturnTypeName())) continue;
            if (expectedParam != null && !expectedParam.equals(m.getParamTypeNames().get(0)))
                continue;
            if (!m.getUsingStrings().contains(marker)) continue;
            if (match != null) return null;
            match = m;
        }
        return match;
    }

    private static boolean validClassifierFields(ClassData classifier) {
        FieldData initField = null;
        for (FieldData f : classifier.getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (implementsType(f.getType(), FUTURE, 0)) {
                if (initField != null) return false;
                initField = f;
            }
        }
        if (initField == null) return false;
        FieldData refresherField = null;
        for (FieldData f : classifier.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getName().equals(initField.getName()))
                continue;
            ClassData type = f.getType();
            if (type == null || type.getName().startsWith("java.")
                    || type.getName().startsWith("android.")) continue;
            int futureMethods = 0;
            for (MethodData m : type.getMethods()) {
                int flags = m.getModifiers();
                if (!m.isMethod() || Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                        || m.getParamCount() != 0) continue;
                if (implementsType(m.getReturnType(), FUTURE, 0)) futureMethods++;
            }
            if (futureMethods == 1) {
                if (refresherField != null) return false;
                refresherField = f;
            } else if (futureMethods > 1) {
                return false;
            }
        }
        return refresherField != null;
    }

    private static FieldData findListField(ClassData owner) {
        FieldData match = null;
        for (FieldData f : owner.getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (implementsType(f.getType(), LIST, 0)) {
                if (match != null) return null;
                match = f;
            }
        }
        return match;
    }

    private static boolean implementsType(ClassData type, String target, int depth) {
        if (type == null || depth > 8) return false;
        if (target.equals(type.getName())) return true;
        for (ClassData iface : type.getInterfaces()) {
            if (implementsType(iface, target, depth + 1)) return true;
        }
        return implementsType(type.getSuperClass(), target, depth + 1);
    }

    private static FieldData uniqueInstanceField(ClassData owner, String typeName) {
        FieldData match = null;
        for (FieldData f : owner.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !typeName.equals(f.getTypeName())) continue;
            if (match != null) return null;
            match = f;
        }
        return match;
    }

    private static MethodData uniqueMethodByName(ClassData owner, String name, String returnType) {
        MethodData match = null;
        for (MethodData m : owner.getMethods()) {
            int flags = m.getModifiers();
            if (!m.isMethod() || Modifier.isStatic(flags) || Modifier.isAbstract(flags)
                    || !name.equals(m.getName()) || m.getParamCount() != 0
                    || !returnType.equals(m.getReturnTypeName())) continue;
            if (match != null) return null;
            match = m;
        }
        return match;
    }

    private static MethodData uniqueMethod(ClassData owner, boolean isStatic,
                                           String expectedReturn, String... params) {
        MethodData match = null;
        for (MethodData m : owner.getMethods()) {
            int flags = m.getModifiers();
            if (!m.isMethod() || Modifier.isStatic(flags) != isStatic
                    || (!isStatic && Modifier.isAbstract(flags))
                    || m.getParamCount() != params.length) continue;
            if (expectedReturn != null && !expectedReturn.equals(m.getReturnTypeName())) continue;
            if (expectedReturn == null && "void".equals(m.getReturnTypeName())) continue;
            List<String> actual = m.getParamTypeNames();
            boolean same = true;
            for (int i = 0; i < params.length; i++) {
                if (!params[i].equals(actual.get(i))) {
                    same = false;
                    break;
                }
            }
            if (!same) continue;
            if (match != null) return null;
            match = m;
        }
        return match;
    }
}
