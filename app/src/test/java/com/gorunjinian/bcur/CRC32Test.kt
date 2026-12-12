// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/CRC32Test.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.

package com.gorunjinian.bcur

import org.junit.Test
import org.junit.Assert.assertEquals

class CRC32Test {
    @Test
    fun testCRC32() {
        val data = "Hello, world!".encodeToByteArray()
        assertEquals(0xebe6c6e6L, CRC32.compute(data))
    }
}
