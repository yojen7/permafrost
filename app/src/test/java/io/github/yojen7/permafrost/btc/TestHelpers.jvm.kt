// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

fun readEnvironmentVariable(name: String): String? {
    return System.getenv(name)
}