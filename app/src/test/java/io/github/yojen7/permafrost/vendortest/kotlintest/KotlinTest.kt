package io.github.yojen7.permafrost.vendortest.kotlintest

import org.junit.Assert
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

// The part of kotlin.test that bitcoin-kmp's tests use, on JUnit 4, with kotlin.test's names,
// argument order (the message last) and behavior: Permafrost's tests have no kotlin.test library.
// A ported test file imports these in place of kotlin.test's, and nothing else in it changes.

/** kotlin.test's `@Test` on the JVM is JUnit's. */
typealias Test = org.junit.Test

fun <T> assertEquals(expected: T, actual: T, message: String? = null) {
    Assert.assertEquals(message, expected as Any?, actual as Any?)
}

fun <T> assertNotEquals(illegal: T, actual: T, message: String? = null) {
    Assert.assertNotEquals(message, illegal as Any?, actual as Any?)
}

fun assertTrue(actual: Boolean, message: String? = null) {
    Assert.assertTrue(message ?: "Expected value to be true.", actual)
}

inline fun assertTrue(message: String? = null, block: () -> Boolean) {
    assertTrue(block(), message)
}

fun assertFalse(actual: Boolean, message: String? = null) {
    Assert.assertFalse(message ?: "Expected value to be false.", actual)
}

inline fun assertFalse(message: String? = null, block: () -> Boolean) {
    assertFalse(block(), message)
}

@OptIn(ExperimentalContracts::class)
fun <T : Any> assertNotNull(actual: T?, message: String? = null): T {
    contract { returns() implies (actual != null) }
    Assert.assertNotNull(message ?: "Expected value to be not null.", actual)
    return actual!!
}

fun assertNull(actual: Any?, message: String? = null) {
    Assert.assertNull(message, actual)
}

fun assertContentEquals(expected: ByteArray?, actual: ByteArray?, message: String? = null) {
    Assert.assertArrayEquals(message, expected, actual)
}

fun <T> assertContentEquals(expected: Array<T>?, actual: Array<T>?, message: String? = null) {
    Assert.assertArrayEquals(message, expected, actual)
}

fun <T> assertContentEquals(expected: Iterable<T>?, actual: Iterable<T>?, message: String? = null) {
    Assert.assertEquals(message, expected?.toList(), actual?.toList())
}

fun assertContains(charSequence: CharSequence, other: CharSequence, ignoreCase: Boolean = false, message: String? = null) {
    Assert.assertTrue(
        message ?: "Expected the char sequence to contain the substring.\nCharSequence <$charSequence>, substring <$other>, ignoreCase <$ignoreCase>.",
        charSequence.contains(other, ignoreCase),
    )
}

/** Fails unless [value] is a [T]; returns it as one. */
@OptIn(ExperimentalContracts::class)
inline fun <reified T> assertIs(value: Any?, message: String? = null): T {
    contract { returns() implies (value is T) }
    if (value !is T) {
        val prefix = if (message == null) "" else "$message. "
        throw AssertionError(prefix + "Expected value to be of type <${T::class.java.name}>, actual <${value?.javaClass?.name}>.")
    }
    return value
}

fun fail(message: String? = null): Nothing = throw AssertionError(message)

/** Fails unless [block] throws; returns what it threw. */
inline fun assertFails(block: () -> Unit): Throwable = assertFails(null, block)

/** Fails, with [message] first, unless [block] throws; returns what it threw. */
inline fun assertFails(message: String?, block: () -> Unit): Throwable {
    val thrown = try {
        block()
        null
    } catch (t: Throwable) {
        t
    }
    val prefix = if (message == null) "" else "$message. "
    return thrown ?: throw AssertionError(prefix + "Expected an exception to be thrown, but was completed successfully.")
}

/** Fails, with [message] first if there is one, unless [block] throws a [T]; returns it. */
inline fun <reified T : Throwable> assertFailsWith(message: String? = null, block: () -> Unit): T {
    val prefix = if (message == null) "" else "$message. "
    val thrown = try {
        block()
        null
    } catch (t: Throwable) {
        t
    } ?: throw AssertionError(prefix + "Expected an exception of ${T::class.java.name} to be thrown, but was completed successfully.")
    if (thrown !is T) {
        throw AssertionError(prefix + "Expected an exception of ${T::class.java.name} to be thrown, but was ${thrown.javaClass.name}", thrown)
    }
    return thrown
}
