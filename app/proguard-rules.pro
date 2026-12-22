# No JavaScript bridge or reflective application API.
# WebRTC resolves these Java classes and callbacks through JNI.
-keep class org.webrtc.** { *; }
-keepclasseswithmembers class org.jni_zero.** {
    @org.jni_zero.CalledByNative <methods>;
}
-keep class de.faserf.** { *; }
-keep class dadb.** { *; }
-keep class org.eclipse.paho.** { *; }
-dontwarn org.eclipse.paho.**
