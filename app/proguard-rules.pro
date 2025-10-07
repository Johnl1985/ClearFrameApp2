########################
# Vuzix Ultralite SDK – keep API surface intact for reflection
########################

# Keep all Ultralite SDK classes/members
-keep class com.vuzix.ultralite.** { *; }
-dontwarn com.vuzix.ultralite.**
-dontnote com.vuzix.ultralite.**

# Some SDK drops use an extra ".sdk" namespace; harmless to keep as well
-keep class com.vuzix.ultralite.sdk.** { *; }
-dontwarn com.vuzix.ultralite.sdk.**
-dontnote com.vuzix.ultralite.sdk.**

# Minimum specific entry points (extra safety; okay to keep wide)
-keep class com.vuzix.ultralite.UltraliteSDK { *; }
-keep class com.vuzix.ultralite.Layout { *; }
-keep class com.vuzix.ultralite.UltraliteColor { *; }
-keep class com.vuzix.ultralite.LVGLImage { *; }
-keep class com.vuzix.ultralite.UltraliteSDK$Canvas { *; }

########################
# Reflection safety – constrain to Vuzix classes
########################
-keepclassmembers class com.vuzix.ultralite.** {
    *** getCanvas(...);
    void setLayout(...);
    void commit(...);
    void clearBackground(...);
    void drawBackground(...);
    void createImage(...);
    void createText(...);
}

# If you reflect by class/member names and want to preserve original names:
#-keepnames class com.vuzix.ultralite.**

########################
# Your app HUD + Compose
########################
-keep class com.clearframe.app.hud.** { *; }
-dontwarn com.clearframe.app.hud.**

# Compose snapshot lists sometimes show warnings; safe to keep
-keep class androidx.compose.runtime.snapshots.SnapshotStateList { *; }
-dontwarn androidx.compose.runtime.snapshots.**

########################
# JNI / Annotations (defensive)
########################
-keepclasseswithmembers class * {
    native <methods>;
}
-keepattributes *Annotation*,RuntimeVisibleAnnotations,Signature,EnclosingMethod,InnerClasses

########################
# (Optional) If still seeing reflection issues in release,
# you can temporarily relax the optimizer:
########################
# -dontoptimize
# -dontshrink

-keep class com.vuzix.ultralite.** { *; }
-keep class com.vuzix.ultralite.impl.** { *; }
