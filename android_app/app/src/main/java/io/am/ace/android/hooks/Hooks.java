package io.am.ace.android.hooks;

import io.github.libxposed.api.XposedModule;

/**
 * Minimal, low-profile hook set for a scoped process.
 *
 * <p>Only the two activity lifecycle methods are intercepted by default
 * ({@code Activity.onResume} / {@code Activity.onPause}). The legacy hooks on
 * {@code Toast.setText}, {@code Window.setFlags/addFlags}, {@code
 * ClipboardManager.setPrimaryClip}, {@code Application.onCreate} and
 * {@code View.onAttachedToWindow} were removed: each one widened the
 * detectable footprint (and cost) of the module inside target apps. Rules are
 * now applied before {@code super.onResume()} so no View-level hook is needed
 * to avoid a first-frame flash.</p>
 *
 * <p>Experimental parser engines still register their own hooks, but only
 * lazily on the first foreground activity and only when their switches are
 * enabled (all off by default).</p>
 */
public final class Hooks {

    private Hooks() {
    }

    public static void install(XposedModule module, ClassLoader cl, String pkg, String process) {
        LayoutRuleHook.install(module, cl, pkg, process);
    }
}
