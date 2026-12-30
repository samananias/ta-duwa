# TaDuwa ProGuard / R8 rules
# Never include transport diagnostics or server-provided error text in release logs.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
-keepattributes SourceFile,LineNumberTable
-keep class ph.taduwa.app.ShizukuBoostUserService { *; }
-keep class ph.taduwa.app.IShizukuBoostService { *; }
-keep class ph.taduwa.app.IShizukuBoostService$* { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
