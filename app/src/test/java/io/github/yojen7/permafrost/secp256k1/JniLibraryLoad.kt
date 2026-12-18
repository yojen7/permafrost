package io.github.yojen7.permafrost.secp256k1

/**
 * F-100. Loads the library here so direct native tests don't depend on another class having initialized
 * [io.github.yojen7.permafrost.secp256k1.Secp256k1] first. A failed load fails the test.
 */
fun loadSecp256k1JniForTest() {
    try {
        System.loadLibrary("secp256k1-jni")
    } catch (error: UnsatisfiedLinkError) {
        throw AssertionError("libsecp256k1-jni failed to load: ${error.message}", error)
    }
}
