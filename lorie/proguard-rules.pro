-keepattributes SourceFile,LineNumberTable

# Gson reads Yukari layout fields reflectively, including private width/height.
-keepclassmembers class com.termux.compositor.customcontrols.CustomControls { <fields>; }
-keepclassmembers class com.termux.compositor.customcontrols.ControlData { <fields>; }
-keepclassmembers class com.termux.compositor.customcontrols.ControlDrawerData { <fields>; }
-keepclassmembers class com.termux.compositor.customcontrols.ControlJoystickData { <fields>; }
-keepclassmembers class com.termux.compositor.customcontrols.ControlInfoData { <fields>; }
-keepclassmembers enum com.termux.compositor.customcontrols.ControlDrawerData$Orientation { *; }

# Keep classes/members referenced from JNI (FindClass/GetMethodID/RegisterNatives) + main entrypoint
-keep class com.termux.compositor.wayland.NativeCompositor { native <methods>; }
-keep class com.termux.compositor.wayland.WaylandSessionHost$Callbacks { public *; }

-keep class com.termux.compositor.x11.LorieView {
    native <methods>;
    void resetIme();
}

-keep class com.termux.compositor.x11.LorieView$CriticalNativeProbe {
    native <methods>;
}

-keep class com.termux.compositor.CmdEntryPoint {
    public static void main(java.lang.String[]);
}

# CmdEntryPoint reaches these hidden framework classes via reflection; they
# exist at runtime but aren't in the public SDK stub jar R8 resolves against.
-dontwarn android.app.ActivityThread
-dontwarn android.app.ContextImpl
-dontwarn android.app.IActivityManager
-dontwarn android.content.IIntentReceiver
-dontwarn android.content.IIntentReceiver$Stub
-dontwarn android.content.IIntentSender
-dontwarn android.content.pm.IPackageManager

-keepclassmembers class com.termux.compositor.** {
    void performReceive(android.content.Intent, int, java.lang.String, android.os.Bundle, boolean, boolean, int);
}

# Keep Preference subclasses' onSetInitialValue for reflective calls
-keepclassmembers class * extends android.preference.Preference {
    void onSetInitialValue(boolean, java.lang.Object);
}
