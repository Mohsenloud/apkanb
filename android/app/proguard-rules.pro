# Keep JavascriptInterface bridge methods intact under R8 shrinking
-keepclassmembers class com.rangoresin.factor.NativeBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
