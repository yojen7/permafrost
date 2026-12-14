package com.gorunjinian.metrovault.domain.service.bitcoin

/**
 * Whether a seed is one nobody should keep coins on: a published example, or one whose words repeat
 * far more than a randomly made seed's do. Said, never enforced: the import goes on either way.
 *
 * - [Warning.KNOWN]: the entropy is on [LIST], byte for byte.
 * - [Warning.REPEATS]: at most ⌊3n/4⌋ different words in n (9 of 12, 18 of 24). A random seed does
 *   that with probability 2.6 × 10⁻⁶ at 12 words and 1.2 × 10⁻⁹ at 24; every entropy that is one
 *   byte repeated (16 or 32 bytes), and every 32-byte one that is two bytes repeated, does it.
 */
object KnownSeeds {

    enum class Warning { KNOWN, REPEATS }

    /**
     * Published seeds, as entropy in hex. All public: comparing a seed with them tells nobody
     * anything.
     */
    private val LIST: List<ByteArray> = listOf(
        // The 24 English test vectors of BIP-39 (trezor/python-mnemonic vectors.json, as carried in
        // bitcoin-kmp's tests), 12, 18 and 24 words
        "00000000000000000000000000000000",
        "7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f",
        "80808080808080808080808080808080",
        "ffffffffffffffffffffffffffffffff",
        "000000000000000000000000000000000000000000000000",
        "7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f",
        "808080808080808080808080808080808080808080808080",
        "ffffffffffffffffffffffffffffffffffffffffffffffff",
        "0000000000000000000000000000000000000000000000000000000000000000",
        "7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f7f",
        "8080808080808080808080808080808080808080808080808080808080808080",
        "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
        "9e885d952ad362caeb4efe34a8e91bd2",
        "6610b25967cdcca9d59875f5cb50b0ea75433311869e930b",
        "68a79eaca2324873eacc50cb9c6eca8cc68ea5d936f98787c60c7ebc74e6ce7c",
        "c0ba5a8e914111210f2bd131f3d5e08d",
        "6d9be1ee6ebd27a258115aad99b7317b9c8d28b6d76431c3",
        "9f6a2878b2520799a44ef18bc7df394e7061a224d2c33cd015b157d746869863",
        "23db8160a31d3e0dca3688ed941adbf3",
        "8197a4a47f0425faeaa69deebc05ca29c0a5b5cc76ceacc0",
        "066dca1a2bb7e8a1db2832148ce9933eea0f3ac9548d793112d9a95c9407efad",
        "f30f8c1da665478f49b001d94c5fc452",
        "c10ec20dc3cd9f652c7fac2f1230f7a3c828389a14392f05",
        "f585c11aec520db57dd353c69554b21a89b20fb0650966fa0a9d6f74fd989d8f",
        // "all" twelve times: SLIP-0014, the test seed of hardware-wallet makers' test suites
        "0660cc198330660cc198330660cc1983",
        // "test" eleven times and "junk": the default seed of Hardhat and Foundry, Ethereum
        // development tools
        "df9bf37e6fcdf9bf37e6fcdf9bf37e3c",
        // "candy maple cake sugar pudding cream honey rich smooth crumble sweet treat": the default
        // seed of Ganache, Truffle's local test chain
        "2150f0816c6ad265db4dcacce69b6ef3",
        // "myth like bonus scare over problem client lizard pioneer submit female collect": the
        // seed of `truffle develop`
        "92903465e029df56cab416a53b015396",
        // "girl mad pet galaxy egg matter matrix prison refuse sense ordinary nose": BIP-85's
        // example of a derived 12-word seed
        "6250b68daf746d12a24d58b4787a714b",
        // "army van defense carry jealous true garbage claim echo media make crunch": the example
        // seed of the book Mastering Bitcoin
        "0c1e24e5917779d297e14d45f14e1a1a",
    ).map(::bytes)

    /** What to say of [entropy] (16 to 32 bytes, only read), or null for nothing. */
    fun warning(entropy: ByteArray): Warning? {
        if (LIST.any { it.contentEquals(entropy) }) return Warning.KNOWN
        val indexes = Bip39Seed.indexes(entropy)
        return try {
            if (Bip39Seed.distinctWords(indexes) <= indexes.size * 3 / 4) Warning.REPEATS else null
        } finally {
            indexes.fill(0)
        }
    }

    /** How many entries [LIST] has: for the tests. */
    internal val size: Int get() = LIST.size

    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
