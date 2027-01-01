# Safe R8 shrinking rules for Aegis Hot Wallet (removes unused Compose/Icon/BC classes)
-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# Keep all Aegis models, serialization & crypto
-keep class com.aegis.** { *; }
-keep @kotlinx.serialization.Serializable class * { *; }
-keepclassmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class *$$serializer { *; }

# Keep OkHttp & Coroutines
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.**
-dontwarn kotlin.reflect.**
-dontwarn org.jspecify.annotations.**
-keep class org.chromium.support_lib_boundary.** { *; }
-keep class com.google.android.gms.wallet.** { *; }
