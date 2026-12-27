# Remot TV (tv) — keep rules seperlunya untuk R8.
# Komponen yang dipanggil lewat manifest / sistem.
-keep class com.remottv.tv.MainActivity { *; }
-keep class com.remottv.tv.RemoteService { *; }
-keep class com.remottv.tv.ForceStopService { *; }
-keep class com.remottv.tv.BootReceiver { *; }
-keep class com.remottv.tv.Exclusions { *; }

# Jangan menyingkat nama kelas agar mudah dibaca di stack trace.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-dontwarn org.jetbrains.annotations.**
