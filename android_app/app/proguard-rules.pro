# Amace — R8 / resource-shrinking keep rules.

# The Xposed module entry point is instantiated by the framework through
# META-INF/xposed/java_init.list (not referenced by the manifest), so keep it
# and its whole API surface.
-keep class io.am.ace.android.AmaceModule { *; }

# Framework components (also kept automatically from the manifest, listed here
# for clarity in case AGP's generated rules change).
-keep class io.am.ace.android.AmaceApp { *; }
-keep class io.am.ace.android.MainActivity { *; }
-keep class io.am.ace.android.ConfigProvider { *; }
-keep class io.am.ace.android.RuleReceiver { *; }
-keep class io.am.ace.android.A11ySnapshotReceiver { *; }
-keep class io.am.ace.android.BallStateReceiver { *; }
-keep class io.am.ace.android.BallActionReceiver { *; }
-keep class io.am.ace.android.AmaceAccessibilityService { *; }
-keep class io.am.ace.android.A11yBridgeService { *; }

# Hook installers / callbacks are handed to the libxposed framework and do
# reflection on framework + target classes; keep names and members so stack
# traces and framework callbacks stay valid.
-keep class io.am.ace.android.hooks.** { *; }
-keep class io.am.ace.android.parser.** { *; }

# libxposed runtime API is provided by the framework at runtime (compileOnly).
-keep class io.github.libxposed.** { *; }
-dontwarn io.github.libxposed.**
-dontwarn org.json.**

# Kotlin metadata / annotations used by Compose and reflection-based helpers.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers class kotlin.Metadata { public <methods>; }
