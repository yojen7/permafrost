package fr.acinq.bitcoin

fun readEnvironmentVariable(name: String): String? {
    return System.getenv(name)
}