# Native code looks these up by name.
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class org.vosk.** { *; }
# Referenced by a method of the WebRTC library that is never used, and missing in the library itself.
-dontwarn org.jni_zero.JniZeroJni
-dontwarn java.awt.**
-dontwarn org.slf4j.**
