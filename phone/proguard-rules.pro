# Remot TV (phone) — keep rules seperlunya untuk R8.
-keep class com.remottv.phone.MainActivity { *; }
-keep class com.remottv.phone.TvClient { *; }
-keep class com.remottv.phone.TvClient$AppInfo { *; }

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-dontwarn org.jetbrains.annotations.**
