package io.github.yojen7.permafrost.domain.service.bitcoin

import java.nio.CharBuffer

/**
 * What Permafrost accepts as the text of a seed. Seeds are made elsewhere and typed or scanned in,
 * so the rules keep that text to what any other wallet reads the same way:
 *
 * - Mnemonic words come from the English BIP-39 wordlist only, exactly as listed there: the only
 *   words the in-app keyboard offers, and the only ones [Bip39Seed.indexOf] finds.
 * - A BIP-39 passphrase is printable ASCII only, space (0x20) to tilde (0x7e). BIP-39 runs the
 *   passphrase through Unicode NFKD, and for these characters that changes nothing, so no wallet
 *   can derive another seed from the same visible text. It may not start or end with a space,
 *   which nobody sees on paper; spaces inside it are kept.
 *
 * Every seed derived from a passphrase the user gives goes through [Bip39Seed.seed], which
 * refuses what [passphraseProblem] refuses.
 */
object SeedTextRules {

    const val PASSPHRASE_NOT_ASCII = "A passphrase may hold only printable ASCII characters: the " +
        "letters A to Z and a to z, digits, punctuation and spaces."

    const val PASSPHRASE_EDGE_SPACE = "A passphrase can't start or end with a space. Spaces inside it are fine."

    /** Why [passphrase] is refused, or null when it is accepted. No passphrase (empty) is accepted. */
    fun passphraseProblem(passphrase: CharSequence): String? = when {
        passphrase.any { it !in ' '..'~' } -> PASSPHRASE_NOT_ASCII
        passphrase.startsWith(' ') || passphrase.endsWith(' ') -> PASSPHRASE_EDGE_SPACE
        else -> null
    }

    /** The same, on a copy of a field: read in place, so that no `String` of it is made. */
    fun passphraseProblem(passphrase: CharArray): String? = passphraseProblem(CharBuffer.wrap(passphrase))
}
