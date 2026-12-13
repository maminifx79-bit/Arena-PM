# JobService is kept through its manifest entry.
# Vosk binds native methods by name via JNA, including PointerType constructors.
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn java.awt.**
