package io.github.yojen7.permafrost.domain.service.bitcoin

/** Outcome of checking entered seed words against the active wallet's stored entropy. */
enum class PaperBackupResult { MATCH, MISMATCH, UNAVAILABLE }
