package com.ypemc.messagesotpenhance;

import android.annotation.TargetApi;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;

import java.io.File;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.Arrays;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * system_server half of the PCC bridge. It watches the two ASI launch messages in one thread:
 * attachApplication supplies the caller's isolated UID, and bindApplication supplies the exact
 * process name, ApplicationInfo and coreSettings bundle. Other processes pass through untouched.
 */
@TargetApi(37)
final class SystemServerPcc {
    private static final String TAG = "MessagesOTPEnhance";
    private static final ThreadLocal<Target> CURRENT = new ThreadLocal<>();
    private static boolean installed;
    private static boolean deferredLogged;
    private static XposedInterface.HookHandle attachHook;
    private static XposedInterface.HookHandle bindHook;

    private SystemServerPcc() {}

    static synchronized void install(XposedModule module, ClassLoader loader) {
        if (installed || android.os.Build.VERSION.SDK_INT != 37) return;
        try {
            module.log(Log.INFO, TAG, "PCC system hook starting.");
            String moduleApk = moduleApk(module);
            if (moduleApk == null) {
                if (!deferredLogged) {
                    deferredLogged = true;
                    module.log(Log.WARN, TAG, "PCC mount deferred. Module APK unavailable.");
                }
                scheduleInstallRetry(module, loader, 0);
                return;
            }
            Class<?> threadType = Class.forName("android.app.IApplicationThread", false, loader);
            Class<?> threadProxy = Class.forName(
                    "android.app.IApplicationThread$Stub$Proxy", false, loader);
            Class<?> activityManager = Class.forName(
                    "com.android.server.am.ActivityManagerService", false, loader);
            Method attach = findAttach(activityManager, threadType);
            Method bind = findBind(threadProxy);
            if (attach == null || bind == null) {
                module.log(Log.WARN, TAG, "PCC mount skipped. ASI bind methods unavailable.");
                return;
            }

            PccModelBridge bridge = new PccModelBridge(module);
            XposedInterface.HookHandle attachHandle = module.hook(attach)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        int uid = Binder.getCallingUid();
                        Target previous = CURRENT.get();
                        Target next = isMainUserPccUid(uid)
                                ? new Target(uid, chain.getArg(0)) : null;
                        if (next != null) {
                            module.log(Log.INFO, TAG, "PCC attach observed.");
                        }
                        CURRENT.set(next);
                        try {
                            return chain.proceed();
                        } finally {
                            if (previous == null) CURRENT.remove();
                            else CURRENT.set(previous);
                        }
                    });
            XposedInterface.HookHandle bindHandle;
            try {
                bindHandle = module.hook(bind)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Target target = CURRENT.get();
                            if (target == null) {
                                return chain.proceed();
                            }
                            if (target.thread != chain.getThisObject()) {
                                module.log(Log.INFO, TAG, "PCC bind thread mismatch.");
                                return chain.proceed();
                            }
                            module.log(Log.INFO, TAG, "PCC bind observed.");
                            Object[] replacement = prepare(chain, target, bridge, moduleApk,
                                    module);
                            return replacement == null ? chain.proceed()
                                    : chain.proceed(replacement);
                        });
            } catch (Throwable failure) {
                try {
                    attachHandle.unhook();
                } catch (Throwable ignored) {
                }
                throw failure;
            }
            attachHook = attachHandle;
            bindHook = bindHandle;
            installed = true;
            module.log(Log.INFO, TAG, "PCC system hook ready.");
        } catch (Throwable failure) {
            module.log(Log.WARN, TAG, "PCC mount skipped. "
                    + failure.getClass().getSimpleName());
        }
    }

    private static Object[] prepare(XposedInterface.Chain chain, Target target,
                                    PccModelBridge bridge, String moduleApk,
                                    XposedModule module) {
        try {
            Object processName = chain.getArg(0);
            Object infoArg = chain.getArg(1);
            Object coreArg = chain.getArg(19);
            if (!(processName instanceof String) || !AsiModel.PACKAGE.equals(processName)
                    || !(infoArg instanceof ApplicationInfo)
                    || (coreArg != null && !(coreArg instanceof Bundle))) {
                module.log(Log.INFO, TAG, "PCC skip: bind arguments.");
                return null;
            }
            ApplicationInfo original = (ApplicationInfo) infoArg;
            if (!AsiModel.PACKAGE.equals(original.packageName)
                    || original.sourceDir == null || original.sourceDir.isEmpty()) {
                module.log(Log.INFO, TAG, "PCC skip: host package.");
                return null;
            }
            if (!matchesUid(target.uid, original)) {
                module.log(Log.INFO, TAG, "PCC skip: uid check.");
                return null;
            }
            if (isolatedSplitLoading(original)) {
                module.log(Log.INFO, TAG, "PCC skip: isolated splits.");
                return null;
            }
            if (contains(original.splitSourceDirs, moduleApk)) {
                module.log(Log.INFO, TAG, "PCC skip: already mounted.");
                return null;
            }

            // Never mutate the ApplicationInfo cached by PackageManager or owned by AMS.
            ApplicationInfo copy = new ApplicationInfo(original);
            if (copy.splitSourceDirs == null || copy.splitSourceDirs.length == 0) {
                copy.splitSourceDirs = new String[]{moduleApk};
            } else {
                String[] splits = Arrays.copyOf(copy.splitSourceDirs,
                        copy.splitSourceDirs.length + 1);
                splits[splits.length - 1] = moduleApk;
                copy.splitSourceDirs = splits;
            }
            String originalFactory = copy.appComponentFactory;
            if (PccEntryFactory.class.getName().equals(originalFactory)) {
                originalFactory = null;
            }
            copy.appComponentFactory = PccEntryFactory.class.getName();

            Bundle metadata = copy.metaData == null
                    ? new Bundle() : new Bundle(copy.metaData);
            putBootstrap(metadata, bridge, originalFactory, original.sourceDir, moduleApk);
            copy.metaData = metadata;

            Bundle core = coreArg == null ? new Bundle() : new Bundle((Bundle) coreArg);
            putBootstrap(core, bridge, originalFactory, original.sourceDir, moduleApk);
            if (!bridge.bindPccUid(target.uid)) return null;

            Object[] args = chain.getArgs().toArray();
            args[1] = copy;
            args[19] = core;
            module.log(Log.INFO, TAG, "PCC app factory prepared.");
            return args;
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "PCC mount skipped. " + failure.getClass().getSimpleName());
            module.log(Log.WARN, TAG, "PCC mount failed. "
                    + failure.getClass().getSimpleName());
            return null;
        }
    }

    private static void putBootstrap(Bundle bundle, PccModelBridge bridge,
                                     String originalFactory, String asiApk,
                                     String moduleApk) {
        bundle.putBinder(PccProtocol.KEY_CHANNEL, bridge);
        bundle.putString(PccProtocol.KEY_ORIGINAL_FACTORY,
                originalFactory == null ? "" : originalFactory);
        bundle.putString(PccProtocol.KEY_ASI_APK, asiApk);
        bundle.putString(PccProtocol.KEY_MODULE_APK, moduleApk);
    }

    private static boolean matchesUid(int uid, ApplicationInfo original) {
        if (!isMainUserPccUid(uid)) return false;
        int pccUid = intField(original, "pccUid");
        if (pccUid > 0 && pccUid != uid) return false;
        Integer expected = pccUidForApp(original.uid);
        if (expected != null && expected != uid) return false;
        Integer appUid = appUidForPcc(uid);
        if (appUid != null && original.uid > 0 && appUid != original.uid) return false;
        return true;
    }

    private static boolean isMainUserPccUid(int uid) {
        return android.os.Build.VERSION.SDK_INT >= 37 && UserHandle.getUserHandleForUid(uid)
                .equals(UserHandle.getUserHandleForUid(0))
                && Process.isPrivateComputeCoreUid(uid);
    }

    private static int intField(ApplicationInfo info, String name) {
        try {
            Field field = ApplicationInfo.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(info);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return -1;
        }
    }

    private static Integer pccUidForApp(int appUid) {
        Integer value = callIntStatic("toPccUid", appUid);
        return value != null ? value : callIntStatic("getPrivateComputeCoreUidForAppUid", appUid);
    }

    private static Integer appUidForPcc(int pccUid) {
        return callIntStatic("getAppUidForPrivateComputeCoreUid", pccUid);
    }

    private static Integer callIntStatic(String name, int value) {
        try {
            Method method = Process.class.getDeclaredMethod(name, int.class);
            method.setAccessible(true);
            Object result = method.invoke(null, value);
            return result instanceof Integer ? (Integer) result : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    @SuppressLint("SoonBlockedPrivateApi")
    private static boolean isolatedSplitLoading(ApplicationInfo info) {
        try {
            Method method = ApplicationInfo.class.getDeclaredMethod(
                    "requestsIsolatedSplitLoading");
            method.setAccessible(true);
            return Boolean.TRUE.equals(method.invoke(info));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            // Without the verified "not isolated" answer, do not alter split loading.
            return true;
        }
    }

    private static boolean contains(String[] paths, String target) {
        if (paths == null) return false;
        for (String path : paths) {
            if (target.equals(path)) return true;
        }
        return false;
    }

    private static Method findAttach(Class<?> activityManager, Class<?> threadType) {
        Method found = null;
        for (Method method : activityManager.getDeclaredMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (!"attachApplication".equals(method.getName()) || params.length != 2
                    || params[0] != threadType || params[1] != long.class
                    || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (found != null) return null;
            found = method;
        }
        if (found != null) found.setAccessible(true);
        return found;
    }

    private static Method findBind(Class<?> proxy) {
        Method found = null;
        for (Method method : proxy.getDeclaredMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (!"bindApplication".equals(method.getName()) || params.length < 20
                    || params[0] != String.class || params[1] != ApplicationInfo.class
                    || params[19] != Bundle.class
                    || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (found != null) return null;
            found = method;
        }
        if (found != null) found.setAccessible(true);
        return found;
    }

    private static String moduleApk(XposedModule module) {
        ApplicationInfo info = null;
        try {
            info = module.getModuleApplicationInfo();
            if (info != null && info.sourceDir != null && validApk(info.sourceDir)) {
                return info.sourceDir;
            }
        } catch (RuntimeException ignored) {
        }
        String packageName = info != null && info.packageName != null
                ? info.packageName : MessagesModule.class.getPackage().getName();
        String mapped = moduleApkFromMaps(packageName);
        if (mapped != null) return mapped;
        if (packageName != null) {
            try {
                Context context = systemContext();
                if (context != null) {
                    ApplicationInfo current = context.getPackageManager()
                            .getApplicationInfo(packageName, 0);
                    if (current != null && validApk(current.sourceDir)) {
                        return current.sourceDir;
                    }
                }
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            }
        }
        try {
            URL location = MessagesModule.class.getProtectionDomain()
                    .getCodeSource().getLocation();
            if (location != null) {
                String path = new File(location.toURI()).getAbsolutePath();
                if (validApk(path)) return path;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String moduleApkFromMaps(String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        String marker = "/" + packageName + "-";
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/maps"))) {
            for (String line; (line = reader.readLine()) != null;) {
                int slash = line.indexOf('/');
                if (slash < 0) continue;
                String path = line.substring(slash).trim();
                int space = path.indexOf(' ');
                if (space >= 0) path = path.substring(0, space);
                if (path.endsWith("/base.apk") && path.contains(marker)
                        && validApk(path)) {
                    return path;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static void scheduleInstallRetry(XposedModule module, ClassLoader loader,
                                             int attempt) {
        if (attempt >= 10 || installed) return;
        try {
            long delay = Math.min(2000L, 500L * (attempt + 1));
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> install(module, loader), delay);
        } catch (RuntimeException ignored) {
        }
    }

    private static Context systemContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method current = activityThread.getDeclaredMethod("currentActivityThread");
            current.setAccessible(true);
            Object thread = current.invoke(null);
            if (thread == null) return null;
            Method context = activityThread.getDeclaredMethod("getSystemContext");
            context.setAccessible(true);
            Object value = context.invoke(thread);
            return value instanceof Context ? (Context) value : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean validApk(String path) {
        return path != null && path.endsWith(".apk") && new File(path).isFile();
    }

    private static final class Target {
        final int uid;
        final Object thread;

        Target(int uid, Object thread) {
            this.uid = uid;
            this.thread = thread;
        }
    }
}
