package io.am.ace.android;

import android.app.Application;

import io.github.libxposed.service.XposedServiceHelper;

/** Application shell: wires the libxposed framework service into the UI. */
public final class AmaceApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppContext.set(this);
        ConfigBridge.remember(this);
        RootBridge.init(this);
        FrameworkBridge.install(this);
    }
}
