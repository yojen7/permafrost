package io.github.yojen7.permafrost.secp256k1

import org.junit.Assert

// The few kotlin.test assertions secp256k1-kmp's tests use, with kotlin.test's argument order
// (the message last), on JUnit 4: Permafrost's tests have no kotlin.test library. Declared in the
// tests' own package, so Secp256k1Test calls them without an import.

internal fun <T> assertEquals(expected: T, actual: T, message: String? = null) {
    Assert.assertEquals(message, expected as Any?, actual as Any?)
}

internal fun <T> assertNotEquals(illegal: T, actual: T, message: String? = null) {
    Assert.assertNotEquals(message, illegal as Any?, actual as Any?)
}

internal fun assertTrue(actual: Boolean, message: String? = null) {
    Assert.assertTrue(message, actual)
}

internal fun assertFalse(actual: Boolean, message: String? = null) {
    Assert.assertFalse(message, actual)
}

internal fun assertContentEquals(expected: ByteArray?, actual: ByteArray?, message: String? = null) {
    Assert.assertArrayEquals(message, expected, actual)
}

/** Fails unless [block] throws; returns what it threw. */
internal inline fun assertFails(block: () -> Unit): Throwable = assertFails(null, block)

/** Fails, with [message] first, unless [block] throws; returns what it threw. */
internal inline fun assertFails(message: String?, block: () -> Unit): Throwable {
    val thrown = try {
        block()
        null
    } catch (t: Throwable) {
        t
    }
    val prefix = if (message == null) "" else "$message. "
    return thrown ?: throw AssertionError(prefix + "Expected an exception to be thrown, but was completed successfully.")
}

/** Fails unless [block] throws a [T]; returns it. */
internal inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit): T {
    val thrown = try {
        block()
        null
    } catch (t: Throwable) {
        t
    } ?: throw AssertionError("Expected an exception of ${T::class.java.name} to be thrown, but was completed successfully.")
    if (thrown !is T) throw AssertionError("Expected an exception of ${T::class.java.name} to be thrown, but was ${thrown.javaClass.name}", thrown)
    return thrown
}
