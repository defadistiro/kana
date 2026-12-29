# Proguard rules — bridge JS tidak di-obfuscate
-keepclassmembers class com.kaahennaa.app.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
