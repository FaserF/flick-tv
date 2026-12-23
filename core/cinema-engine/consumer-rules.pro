# Preserve JNI classes and native callbacks bound by libplayer.so
-keep class com.edde746.mpv.** { *; }
-keepclassmembers class com.edde746.mpv.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
