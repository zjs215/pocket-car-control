package com.otrong.carcontrol.phone;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.IntentSender;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Zero-click static probe for classifying whether a rendered widget control slot invokes an
 * {@code Activity} or a background {@code BroadcastReceiver}/{@code Service}.
 *
 * <p>All reflection is strictly bounded (depth &lt;= 2), read-only, and wrapped in fail-safe
 * fallback to {@link ForegroundLaunchPolicy.ClickTargetKind#UNKNOWN} so restricted Hidden APIs on
 * future Android releases seamlessly hand off to Layer 2 {@code WidgetClickContext} runtime
 * interception without side effects.
 */
final class WidgetPendingIntentProbe {
    private static final int MAX_FIELD_SCAN_DEPTH = 2;

    private WidgetPendingIntentProbe() {}

    static ForegroundLaunchPolicy.ClickTargetKind inspectViewClickTarget(View targetView) {
        if (targetView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
        }
        if (!targetView.isClickable() || !targetView.hasOnClickListeners()) {
            return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
        }
        try {
            Object listener = extractOnClickListener(targetView);
            if (listener == null) {
                return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
            }
            return inspectListenerObject(listener, Build.VERSION.SDK_INT);
        } catch (Throwable ignored) {
            return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
        }
    }

    static ForegroundLaunchPolicy.ClickTargetKind inspectListenerObject(Object listener, int sdkInt) {
        if (listener == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || sdkInt < Build.VERSION_CODES.S) {
            return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
        }
        try {
            PendingIntent pi = findEmbeddedPendingIntent(listener, 0);
            if (pi != null) {
                return ForegroundLaunchPolicy.classifyPendingIntentTarget(pi.isActivity(), sdkInt);
            }
            IntentSender sender = findEmbeddedIntentSender(listener, 0);
            if (sender != null) {
                return ForegroundLaunchPolicy.classifyIntentSender(sender);
            }
        } catch (Throwable ignored) {
            // Fall through to UNKNOWN on any platform encapsulation difference.
        }
        return ForegroundLaunchPolicy.ClickTargetKind.UNKNOWN;
    }

    /**
     * Checks whether the target official package declares zero non-widget {@code <receiver>}
     * entries in {@code AndroidManifest.xml} (e.g. TimaNetworks FAW-VW MOS where only the
     * {@code AppWidgetProvider} itself is registered and all control clicks launch Activities).
     */
    static boolean inspectPackageHasOnlyWidgetReceivers(Context context,
                                                        String packageName,
                                                        ComponentName boundProvider) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return false;
            PackageInfo info = pm.getPackageInfo(packageName.trim(), PackageManager.GET_RECEIVERS);
            if (info == null) return false;
            String boundClass = boundProvider == null ? "" : boundProvider.getClassName();
            return packageHasOnlyAppWidgetReceivers(info.receivers, boundClass);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean packageHasOnlyAppWidgetReceivers(ActivityInfo[] receivers, String boundProviderClassName) {
        if (receivers == null || receivers.length == 0) {
            return false;
        }
        String normalizedBound = boundProviderClassName == null ? "" : boundProviderClassName.trim();
        int matchedBound = 0;
        for (ActivityInfo receiver : receivers) {
            if (receiver == null || receiver.name == null) continue;
            String name = receiver.name.trim();
            if (name.isEmpty()) continue;
            if (!normalizedBound.isEmpty() && normalizedBound.equals(name)) {
                matchedBound++;
                continue;
            }
            // Any additional manifest receiver (even non-exported internal WidgetBroadcastReceiver)
            // could handle PendingIntent.getBroadcast commands in the background.
            return false;
        }
        return matchedBound > 0;
    }

    private static Object extractOnClickListener(View view) throws ReflectiveOperationException {
        Field listenerInfoField = View.class.getDeclaredField("mListenerInfo");
        listenerInfoField.setAccessible(true);
        Object listenerInfo = listenerInfoField.get(view);
        if (listenerInfo == null) return null;
        Field onClickField = listenerInfo.getClass().getDeclaredField("mOnClickListener");
        onClickField.setAccessible(true);
        return onClickField.get(listenerInfo);
    }

    private static PendingIntent findEmbeddedPendingIntent(Object root, int depth) {
        if (root == null || depth > MAX_FIELD_SCAN_DEPTH) return null;
        if (root instanceof PendingIntent pi) {
            return pi;
        }
        Class<?> cls = root.getClass();
        while (cls != null && cls != Object.class && !isLeafValueClass(cls)) {
            Field[] fields = cls.getDeclaredFields();
            for (Field f : fields) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(root);
                    if (val == null || val == root) continue;
                    if (val instanceof PendingIntent pi) {
                        return pi;
                    }
                    if (depth < MAX_FIELD_SCAN_DEPTH && shouldDescendIntoWrapper(val.getClass())) {
                        PendingIntent nested = findEmbeddedPendingIntent(val, depth + 1);
                        if (nested != null) return nested;
                    }
                } catch (Throwable ignored) {
                    // Ignore inaccessible field and continue scanning remaining fields.
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private static IntentSender findEmbeddedIntentSender(Object root, int depth) {
        if (root == null || depth > MAX_FIELD_SCAN_DEPTH) return null;
        if (root instanceof IntentSender sender) {
            return sender;
        }
        Class<?> cls = root.getClass();
        while (cls != null && cls != Object.class && !isLeafValueClass(cls)) {
            Field[] fields = cls.getDeclaredFields();
            for (Field f : fields) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(root);
                    if (val == null || val == root) continue;
                    if (val instanceof IntentSender sender) {
                        return sender;
                    }
                    if (depth < MAX_FIELD_SCAN_DEPTH && shouldDescendIntoWrapper(val.getClass())) {
                        IntentSender nested = findEmbeddedIntentSender(val, depth + 1);
                        if (nested != null) return nested;
                    }
                } catch (Throwable ignored) {
                }
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    private static boolean isLeafValueClass(Class<?> cls) {
        return cls == String.class
                || Number.class.isAssignableFrom(cls)
                || cls == Boolean.class
                || cls == Character.class
                || cls.isEnum()
                || cls.isArray()
                || View.class.isAssignableFrom(cls)
                || Context.class.isAssignableFrom(cls);
    }

    private static boolean shouldDescendIntoWrapper(Class<?> cls) {
        if (isLeafValueClass(cls)) return false;
        String name = cls.getName();
        return name.startsWith("android.widget.RemoteViews")
                || name.contains("RemoteResponse")
                || name.contains("OnClick")
                || name.contains("$$ExternalSyntheticLambda")
                || !name.startsWith("java.");
    }
}
