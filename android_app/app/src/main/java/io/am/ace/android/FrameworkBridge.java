package io.am.ace.android;

import android.app.Application;
import android.content.Context;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Holds the framework binder delivered to the module app by libxposed service
 * 101. This is how the UI can show the real framework name/version, the real
 * module scope and API level without reading root-only databases.
 */
public final class FrameworkBridge {

    private static volatile XposedService service;
    private static volatile String lastError = "";

    private FrameworkBridge() {
    }

    public static void install(Context context) {
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService bound) {
                    service = bound;
                    lastError = "";
                }

                @Override
                public void onServiceDied(XposedService dead) {
                    if (service == dead) service = null;
                    lastError = "框架服务已断开";
                }
            });
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public static XposedService get() {
        return service;
    }

    public static java.util.List<String> scope(Context context) {
        XposedService current = service;
        if (current == null) return java.util.Collections.emptyList();
        try {
            java.util.List<String> scope = current.getScope();
            return scope == null ? java.util.Collections.<String>emptyList()
                    : new java.util.ArrayList<>(scope);
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return java.util.Collections.emptyList();
        }
    }

    public static String lastError() {
        return lastError;
    }

    public static void clear() {
        service = null;
    }
}
