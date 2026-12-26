# Keep Paho MQTT callbacks and reflection targets.
-keep class org.eclipse.paho.** { *; }

# Keep serialization/enum contracts and public runtime config models in faserf-common.
-keepclassmembers class de.faserf.common.** implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keepclassmembers enum de.faserf.common.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep @androidx.annotation.Keep class de.faserf.common.** { *; }
-keepclassmembers class de.faserf.common.FaserfRuntimeConfig { *; }
-keepclassmembers class de.faserf.common.TuningConfig { *; }
