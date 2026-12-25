# Preserve source file names and line numbers for diagnostics
-keepattributes SourceFile,LineNumberTable

# Gson uses generic signatures for deserialization
-keepattributes Signature

# Xposed module entry loaded via java_init.list
-keep class com.hchen.superlyricx.HookEntrance {
    <init>();
}

-keep class * extends com.hchen.hooktool.entry.ModuleEntrance {
    <init>();
}

# SuperLyricApi 3.x & 4.0 Binder/Parcelable models
-keep class com.hchen.superlyricapi.** { *; }

# Stable Plugin SDK contract & lazy DexKit API exposed to .slxp plugins
-keep class com.hchen.superlyricx.plugin.api.** { *; }
-keep class org.luckypray.dexkit.** { *; }

# Keep Gson DTOs in network module
-keepclassmembers class com.hchen.superlyricx.network.** {
    <init>(...);
    <fields>;
}

# Hidden APIs & compileOnly symbols
-dontwarn android.os.ServiceManager
-dontwarn de.robv.android.xposed.XposedHelpers
-dontwarn io.github.libxposed.api.**
