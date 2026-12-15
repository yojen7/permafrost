
# R8 rules for MetroVault.
#
# Sizing note: every `-keep ... { *; }` below is a hole in R8's shrinker. Widen
# one and the whole subtree survives. Keep the rules as narrow as the
# reflection/JNI they exist to protect.

# =====================================
# libsecp256k1's JNI glue (app/src/secp256k1)
# =====================================
# The native library reaches into the dex by name in two places only, and each has its rule:
#  - it throws io.github.yojen7.permafrost.secp256k1.Secp256k1Exception: FindClass by that name, then ThrowNew, which
#    calls the constructor that takes a String. Nothing in the dex has to create one for a catch of
#    it to be live, so the class and that constructor are kept as they are.
#  - the VM binds each `native` method of Secp256k1CFunctions to the C function named after the
#    class and the method (Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_<method>): the class and
#    its native methods keep their names. A native method nothing calls may still be removed.
# Everything else in the package is ordinary Kotlin that bitcoin-kmp calls directly, in this same
# dex, and R8 may shrink and rename it with the rest. Nothing is found by reflection any more:
# the loader that was (Secp256k1JniAndroidLoader) is gone.
-keep class io.github.yojen7.permafrost.secp256k1.Secp256k1Exception {
    public <init>(java.lang.String);
}
-keepclasseswithmembernames class io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions {
    native <methods>;
}

# Keep native method declarations (JNI name-based lookup) app-wide.
-keepclasseswithmembernames class * {
    native <methods>;
}

# =====================================
# Logging — the app logs nothing. These rules strip any `android.util.Log`
# calls in libraries that survive minification.
# =====================================
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
    public static *** wtf(...);
    public static *** println(...);
    public static boolean isLoggable(java.lang.String, int);
}
