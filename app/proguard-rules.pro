# TaDuwa ProGuard / R8 rules
-keepattributes SourceFile,LineNumberTable
-keep class ph.taduwa.app.ShizukuBoostUserService { *; }
-keep class ph.taduwa.app.IShizukuBoostService { *; }
-keep class ph.taduwa.app.IShizukuBoostService$* { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
