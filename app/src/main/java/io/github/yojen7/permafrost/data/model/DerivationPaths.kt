package io.github.yojen7.permafrost.data.model

/**
 * Permafrost's one account type: BIP-84 native segwit, `m/84'/coin'/account'`, with coin type 0'
 * on mainnet and 1' on testnet.
 *
 * Every helper here refuses any other path (BIP-44, BIP-49, BIP-86 Taproot, BIP-352 silent
 * payments, or a malformed one) with an [IllegalArgumentException], rather than reading it as
 * something it is not.
 */
object DerivationPaths {
    private const val PURPOSE = 84
    private const val COIN_TYPE_MAINNET = 0
    private const val COIN_TYPE_TESTNET = 1

    fun nativeSegwit(account: Int = 0, testnet: Boolean = false): String {
        require(account >= 0) { "Account number must not be negative" }
        val coinType = if (testnet) COIN_TYPE_TESTNET else COIN_TYPE_MAINNET
        return "m/$PURPOSE'/$coinType'/$account'"
    }

    /** The coin type and account of a BIP-84 account path, refusing anything else. */
    private fun parse(path: String): Pair<Int, Int> {
        val match = requireNotNull(ACCOUNT_PATH.matchEntire(path)) {
            "Permafrost has only BIP-84 native segwit accounts (m/84'/0'/n' or m/84'/1'/n')"
        }
        val account = requireNotNull(match.groupValues[2].toIntOrNull()) { "Account number out of range" }
        return match.groupValues[1].toInt() to account
    }

    fun getAccountNumber(path: String): Int = parse(path).second

    fun isTestnet(path: String): Boolean = parse(path).first == COIN_TYPE_TESTNET

    fun withAccountNumber(basePath: String, account: Int): String = nativeSegwit(account, isTestnet(basePath))

    /** The account-0 path on [testnet] or mainnet, for the import wizard's testnet toggle. */
    fun forNetwork(testnet: Boolean): String = nativeSegwit(0, testnet)

    /** Throws for any path but a BIP-84 account's: no other account is read as native segwit. */
    fun requireNativeSegwit(path: String) {
        parse(path)
    }

    private val ACCOUNT_PATH = Regex("""m/$PURPOSE'/([01])'/(\d{1,10})'""")
}
