# Keep model classes intact if minification is enabled later
-keep class co.petrosantander.rutas.data.** { *; }

# Keep OSMDroid classes
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Keep Firebase model serialization
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn com.google.firebase.**
