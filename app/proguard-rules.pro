# No JavaScript bridge or reflective application API.
# WebRTC resolves these Java classes and callbacks through JNI.
-keep class org.webrtc.** { *; }
-keepclasseswithmembers class org.jni_zero.** {
    @org.jni_zero.CalledByNative <methods>;
}
# libmpv JNI callbacks and native bridge.
-keep class com.edde746.mpv.** { *; }
# Explicit serialization and reflection entry points.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclasseswithmembers class ** {
    @kotlinx.serialization.Serializable <fields>;
}
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep class * extends kotlinx.serialization.KSerializer { *; }
-keep class dadb.** { *; }
-keep class org.eclipse.paho.** { *; }
-dontwarn org.eclipse.paho.**
# ZXing QR code encoder used for SSO pairing, SmartFeed, and Antigravity QR codes.
-keep class com.google.zxing.** { *; }
# Optional desktop JavaBeans API referenced by Rhino JSON converter.
-dontwarn java.beans.**
# Embedded Spotify Connect (librespot-java) & Android AudioTrack Sink (loaded by class name)
-keep class de.faserf.mediahub.cast.AndroidAudioTrackSink { *; }
-keep class xyz.gianlu.librespot.** { *; }
-dontwarn xyz.gianlu.librespot.**
-dontwarn javax.sound.**
-dontwarn org.apache.logging.**
-dontwarn org.slf4j.**
