package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules

/**
 * Validation for the BIP39 passphrase step of the import wizard. The passphrase itself must pass
 * [SeedTextRules.passphraseProblem]: printable ASCII, no space at either end. Both arrays are only
 * read. Returns a user-facing error message, or null when the input is valid.
 */
fun validateBip39Passphrase(
    usePassphrase: Boolean,
    passphrase: CharArray,
    confirmPassphrase: CharArray
): String? = when {
    !usePassphrase -> null
    passphrase.isEmpty() -> "Please enter a BIP39 passphrase or turn off the toggle to continue without one"
    !passphrase.contentEquals(confirmPassphrase) -> "BIP39 passphrases do not match"
    else -> SeedTextRules.passphraseProblem(passphrase)
}
