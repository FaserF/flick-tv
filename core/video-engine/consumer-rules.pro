# Keep public video-engine models and contracts intact under R8/ProGuard
-keep class de.faserf.videoengine.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
