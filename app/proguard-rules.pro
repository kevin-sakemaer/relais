# Relais (app) R8 / ProGuard keep rules
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keep class org.koin.** { *; }
-keep class io.github.jaredmdobson.concentus.** { *; }
-keep class org.maplibre.** { *; }

-dontwarn org.maplibre.**
-dontwarn javax.annotation.**
-dontwarn org.apache.commons.compress.**
