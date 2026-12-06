-keepattributes *Annotation*
-keep class com.example.ai.** { *; }
-keep class com.example.control.** { *; }
-keep class com.example.omega.** { *; }
-keep class com.example.security.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
# JNA's desktop-only AWT bridge is not used by Vosk on Android.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window

