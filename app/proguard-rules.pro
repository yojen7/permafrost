
# R8 rules for MetroVault.
#
# Sizing note: every `-keep ... { *; }` below is a hole in R8's shrinker. Widen
# one and the whole subtree survives. Keep the rules as narrow as the
# reflection/JNI they exist to protect.

# =====================================
# ZXing (QR generation + scanner decoder configuration)
# =====================================
# Enum classes are read reflectively by ZXing's hint maps, so their fields stay.
-keepclassmembers enum com.google.zxing.BarcodeFormat { *; }
-keepclassmembers enum com.google.zxing.EncodeHintType { *; }
-keepclassmembers enum com.google.zxing.DecodeHintType { *; }
-keepclassmembers enum com.google.zxing.qrcode.decoder.ErrorCorrectionLevel { *; }
-dontwarn com.google.zxing.**

# =====================================
# Secp256k1 native JNI library (Bitcoin crypto)
# =====================================
# Deliberately left broad. The native side resolves Secp256k1CFunctions,
# NativeSecp256k1Util$AssertFailException and Secp256k1Context by name, and the
# whole package is only ~10 KB of dex — not worth trading a name-lookup crash in
# the signing path for. Do not narrow this to save bytes.
-keep class fr.acinq.secp256k1.** { *; }
-keepclassmembers class fr.acinq.secp256k1.** { *; }
-dontwarn fr.acinq.secp256k1.**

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
