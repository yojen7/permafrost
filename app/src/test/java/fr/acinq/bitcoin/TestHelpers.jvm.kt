// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package fr.acinq.bitcoin

fun readEnvironmentVariable(name: String): String? {
    return System.getenv(name)
}