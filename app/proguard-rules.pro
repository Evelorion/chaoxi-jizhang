# Project-specific R8/ProGuard rules.
-keep class com.aline.jier.jier.ai.** { *; }
-keep class com.aline.jier.jier.model.** { *; }
-keep class com.aline.jier.jier.LedgerCapture { *; }
-keep class com.aline.jier.jier.LedgerCapture$** { *; }

-keep class kotlin.jvm.functions.Function1
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Object invoke(java.lang.Object);
}
-keepclasseswithmembernames class * {
    native <methods>;
}

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.aline.jier.jier.**$$serializer { *; }
-keepclassmembers class com.aline.jier.jier.** {
    *** Companion;
}
-keepclasseswithmembers class com.aline.jier.jier.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# osmdroid & androidx / tink
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
