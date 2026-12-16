package io.github.yojen7.permafrost.secp256k1

/**
 * F-100. Direct native tests used to reach JNI only after some other class had initialized
 * [io.github.yojen7.permafrost.secp256k1.Secp256k1]. Load the library here instead. A second load
 * in this class loader is a no-op. A failed load fails the test.
 */
fun loadSecp256k1JniForTest() {
    try {
        System.loadLibrary("secp256k1-jni")
    } catch (error: UnsatisfiedLinkError) {
        throw AssertionError("libsecp256k1-jni failed to load: ${error.message}", error)
    }
}
