# Absorbed bitcoin-kmp

- Upstream project: ACINQ `bitcoin-kmp`.
- Upstream licence: Apache License 2.0, copyright ACINQ SAS. A copy is kept at `LICENSE`; the vendored snapshot contained no separate NOTICE file.
- Starting tag: `v0.34.1`, commit `ccbe6d3a6aa8909641c8a5dad3ddf0d93c7a112f`.
- Absorbed: 2026-12-14.
- Packages were renamed from `fr.acinq.bitcoin` to `io.github.yojen7.permafrost.btc`. Production sources remain below `commonMain/kotlin`; the tests are under `../test/java`.

The statuses mean: **unchanged** (the Git blob ID is the upstream tag's), **pruned** (declarations were removed), and **rewritten** (implementations were merged, moved, or fixtures were adapted). A dash means that the original vendoring tree did not carry a blob ID for that local file.

## File map

| Local path (relative to `app/`) | Upstream v0.34.1 path | Status | Upstream blob |
|---|---|---|---|
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Base58.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Base58.kt` | pruned | b6178e425a196487545bdd625ebbfed7fa25dd4c |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Bech32.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Bech32.kt` | rewritten | 10b63468453d0fa7dce278f2e164b0a9526ca3af |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Bitcoin.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Bitcoin.kt` | pruned | 4b9ded3683337f95904ad19034a56755bb0cd4ce |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Block.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Block.kt` | rewritten | 9d0638ee733480c2734a55e46f23d2d7d3604c3d |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/BtcSerializer.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/BtcSerializer.kt` | pruned | 335e603cbf6acb15cc6cedeecab9fd4423633484 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/ByteVector.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/ByteVector.kt` | pruned | 84a084b9401eaa031569f3d0307ab977269f3bca |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/crypto/Digest.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/crypto/Digest.kt` | rewritten | 14c2de0977a525a0a9a476e6f3ddbaee82f32dc3 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/crypto/HMac.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/crypto/HMac.kt` | rewritten | ad8feca94f5796d8ee43df3e0d8962bfc50339cd |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/crypto/Pack.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/crypto/Pack.kt` | rewritten | d133fbcb51f5beb55d3f958de4b0fdbdf328c426 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/crypto/Ripemd160.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/crypto/Ripemd160.kt` | rewritten | 25e98db7f20f1980fc7f1bca5762f30d1f3830d2 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Crypto.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Crypto.kt` | pruned | 18b322f4c6794d5d007cf6989cc2330582a92110 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Descriptor.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Descriptor.kt` | pruned | 5a1a52310fe38240cf674706b2c23daa3f3a065f |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/DeterministicWallet.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/DeterministicWallet.kt` | pruned | 72d873155ca2377599c7a76a27ac15df7561459f |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/io/ByteArrayInput.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/io/ByteArrayInput.kt` | rewritten | 04716db56f7c24662940a520c372682adb533e1d |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/io/ByteArrayOutput.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/io/ByteArrayOutput.kt` | rewritten | cbab812f0e9dff575bb2df9ac5a0b05ad533f35a |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/io/Input.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/io/Input.kt` | rewritten | 1c94479fb62901de1d8b958080b5bf860973bf78 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/io/Output.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/io/Output.kt` | rewritten | 9e48b7a58c0c6da345f2e0b82b53b6e38c8f6fa5 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/LexicographicalOrdering.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/LexicographicalOrdering.kt` | rewritten | 19025f5c1baef6e8804dd118f1b08a92be6c8640 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/MnemonicCode.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/MnemonicCode.kt` | pruned | 7a21f797d220f51774ccad5cd6c696187393c9e7 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/PrivateKey.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/PrivateKey.kt` | pruned | c37157047f90e366d2a5841a8b03f741d156104a |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Protocol.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Protocol.kt` | rewritten | 148d2d30be0d7957ea5cb34b70fae45c5fb637ec |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/psbt/Psbt.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/psbt/Psbt.kt` | pruned | cddc38cc23d4dabbe8bac2f154581b2059581449 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/PublicKey.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/PublicKey.kt` | pruned | 0b58516b4384e7d1c7beea1e9f733bc9150a5e41 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Satoshi.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Satoshi.kt` | rewritten | 76968c645d5627bb53561b5a9bae7ddd8a191fce |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Script.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Script.kt` | pruned | 6536c197b546142cdb9a2248cde547947bc14cbb |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/ScriptElt.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/ScriptElt.kt` | pruned | 023736c8eea3d6e51391510a50e0da0cee4b5176 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/SigHash.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/SigHash.kt` | rewritten | 8fdb50f63f42f1b3f3565fb25e52711a16f0ddfa |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Transaction.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/Transaction.kt` | pruned | 0a129c5c6f7f2005e9264e0ff41663dc20e4c07c |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/utils/Either.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/utils/Either.kt` | rewritten | 5d1141b810512d835f5346c4f3a8f5c3cb148ca7 |
| `src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/XonlyPublicKey.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/XonlyPublicKey.kt` | rewritten | 758a30e5a09cd45ecc8b36e3f58c1aea823192dd |
| `src/bitcoin-kmp/commonTest/resources/block1.dat` | `src/commonTest/resources/block1.dat` | unchanged | c49185a20d59cdbe041d52c6982f0455170e8bb6 |
| `src/bitcoin-kmp/commonTest/resources/bip39/chinese_simplified.txt` | `src/commonTest/resources/bip39/chinese_simplified.txt` | unchanged | b90f1ed85b2a90855a82f12cb9d83124724cff5f |
| `src/bitcoin-kmp/commonTest/resources/bip39/chinese_traditional.txt` | `src/commonTest/resources/bip39/chinese_traditional.txt` | unchanged | 9b02047921eee8f1c669c87c461c61fa23a5d488 |
| `src/bitcoin-kmp/commonTest/resources/bip39/czech.txt` | `src/commonTest/resources/bip39/czech.txt` | unchanged | fdab4a2aea8529b763dd98ae9a18da12d94100ac |
| `src/bitcoin-kmp/commonTest/resources/bip39/french.txt` | `src/commonTest/resources/bip39/french.txt` | unchanged | 1d749904f2eb805d9e554066816cd6cf0856c990 |
| `src/bitcoin-kmp/commonTest/resources/bip39/italian.txt` | `src/commonTest/resources/bip39/italian.txt` | unchanged | c47370f4eee3ffede6b4aaa9ebba3e5c05afab33 |
| `src/bitcoin-kmp/commonTest/resources/bip39/japanese.txt` | `src/commonTest/resources/bip39/japanese.txt` | unchanged | fb8501a6ede7dc7744e5fda05f3bd6b357acc13c |
| `src/bitcoin-kmp/commonTest/resources/bip39/korean.txt` | `src/commonTest/resources/bip39/korean.txt` | unchanged | 1acebf75a56a581dc36208fdf1d322f4bf6292d8 |
| `src/bitcoin-kmp/commonTest/resources/bip39/portuguese.txt` | `src/commonTest/resources/bip39/portuguese.txt` | unchanged | 4a89105506c66c3926e6218dc0b9939a6c8e1746 |
| `src/bitcoin-kmp/commonTest/resources/bip39/spanish.txt` | `src/commonTest/resources/bip39/spanish.txt` | unchanged | fdbc23c73a660f180b0369ad375c1c2a8faf5049 |
| `src/bitcoin-kmp/commonTest/resources/bip39/vectors.json` | `src/commonTest/resources/bip39/vectors.json` | unchanged | d362a5d4eb1ba800a52aec30116915cd4576e1fd |
| `src/bitcoin-kmp/commonTest/resources/data/base58_encode_decode.json` | `src/commonTest/resources/data/base58_encode_decode.json` | unchanged | 7255fd45c8003ad99ee95c507d8c54f49b50e4c2 |
| `src/bitcoin-kmp/commonTest/resources/data/base58_keys_valid.json` | `src/commonTest/resources/data/base58_keys_valid.json` | unchanged | e1e252e22d1dcb5800227fb71f0a2cb9337c8e7b |
| `src/bitcoin-kmp/commonTest/resources/data/key_io_invalid.json` | `src/commonTest/resources/data/key_io_invalid.json` | unchanged | 8f55abfec731bf2dec806804bb4dd903487294dc |
| `src/bitcoin-kmp/commonTest/resources/data/key_io_valid.json` | `src/commonTest/resources/data/key_io_valid.json` | unchanged | bff7ecff0993b7224301f07c8c624853832b61df |
| `src/bitcoin-kmp/commonTest/resources/data/script_tests.json` | `src/commonTest/resources/data/script_tests.json` | unchanged | e2b616cc9666ba65039a5ef47cd09f3f83d2d885 |
| `src/bitcoin-kmp/commonTest/resources/data/tx_invalid.json` | `src/commonTest/resources/data/tx_invalid.json` | unchanged | 9e43130841001b87bbafbcb92ca03900d90bf1c2 |
| `src/bitcoin-kmp/commonTest/resources/data/tx_valid.json` | `src/commonTest/resources/data/tx_valid.json` | unchanged | 270d5c71217fa2023ae22b1bb91d4b76040eea07 |
| `src/bitcoin-kmp/LICENSE` | `LICENSE` | unchanged | a8ed857aac3bbf99bef807b9b890a7ae58df460d |
| `src/test/java/io/github/yojen7/permafrost/btc/Base58TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/Base58TestsCommon.kt` | rewritten | 62b552dfc7b8f07775bfa841564408d58b5a57c0 |
| `src/test/java/io/github/yojen7/permafrost/btc/Bech32TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/Bech32TestsCommon.kt` | rewritten | 715a8da5888bdf0b87cf3f8999e995068acc5085 |
| `src/test/java/io/github/yojen7/permafrost/btc/BIP49TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/BIP49TestsCommon.kt` | rewritten | 9c11aee24c9327cff8ac90713f81659dbdd0d118 |
| `src/test/java/io/github/yojen7/permafrost/btc/BIP84TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/BIP84TestsCommon.kt` | rewritten | b11aa04d5306478385652d69aceaf557ff41db4c |
| `src/test/java/io/github/yojen7/permafrost/btc/BitcoinTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/BitcoinTestsCommon.kt` | rewritten | e838de6ebf8973739b8bb67f46b04b8b86b05087 |
| `src/test/java/io/github/yojen7/permafrost/btc/BlockTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/BlockTestsCommon.kt` | rewritten | 6de1989d1561e9e9050a8df023868d8e6b296c42 |
| `src/test/java/io/github/yojen7/permafrost/btc/BtcSerializerTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/BtcSerializerTestsCommon.kt` | rewritten | c46d714685e43c899934f55676e9323749e906f4 |
| `src/test/java/io/github/yojen7/permafrost/btc/ByteVectorTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/ByteVectorTestsCommon.kt` | rewritten | cb0663f62cb0364d5dcb252295d2d070e781430a |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/CryptoJavaTests.java` | `src/jvmTest/java/fr/acinq/bitcoin/crypto/CryptoJavaTests.java` | rewritten | 0321b6b21eef0076a5e7cf31b9c51eec758918ef |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/HMacTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/HMacTestsCommon.kt` | rewritten | 41c5a605483bd19a9bb924a5fc53ff572b10ba7b |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/LegacyPbkdf2.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/crypto/Pbkdf2.kt` | rewritten | - |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Pbkdf2JavaTests.java` | `src/jvmTest/java/fr/acinq/bitcoin/crypto/Pbkdf2JavaTests.java` | rewritten | a18241fb237573efec578f190eb037865171abf3 |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Pbkdf2TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/Pbkdf2TestsCommon.kt` | rewritten | 0a714f05448baa656daf70255df14f24ee0da5f0 |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Ripemd160TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/Ripemd160TestsCommon.kt` | rewritten | 6ca9c891c16e7dd83286a0fe9a7ae4f8e3e46db7 |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Sha1TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/Sha1TestsCommon.kt` | rewritten | 8038ce632ca6276ae236a5845946199b0c74423a |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Sha256TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/Sha256TestsCommon.kt` | rewritten | 947eeca0bac0674ac78c134c90506d204c8698d8 |
| `src/test/java/io/github/yojen7/permafrost/btc/crypto/Sha512TestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/crypto/Sha512TestsCommon.kt` | rewritten | 6d332e5f4fe760833b48d6ac74b72c73b70bb570 |
| `src/test/java/io/github/yojen7/permafrost/btc/CryptoTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/CryptoTestsCommon.kt` | rewritten | 1f08d7cca02f8d1dc93d61a0672a7cbbff5098be |
| `src/test/java/io/github/yojen7/permafrost/btc/DeriveWalletKeysTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/DeriveWalletKeysTestsCommon.kt` | rewritten | 49e5980cdf7252a1c25eb9a10e3b28f42ca71adc |
| `src/test/java/io/github/yojen7/permafrost/btc/DescriptorTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/DescriptorTestsCommon.kt` | rewritten | 243dd266c4fd5439fa4a7eba633442ce58d810d6 |
| `src/test/java/io/github/yojen7/permafrost/btc/DeterministicWalletTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/DeterministicWalletTestsCommon.kt` | rewritten | ff040c1a889ecc7ab28b0129b5fc82ac174ca901 |
| `src/test/java/io/github/yojen7/permafrost/btc/LegacyKeyEncoding.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/PrivateKey.kt + DeterministicWallet.kt` | rewritten | - |
| `src/test/java/io/github/yojen7/permafrost/btc/LegacyMnemonicCode.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/MnemonicCode.kt` | rewritten | - |
| `src/test/java/io/github/yojen7/permafrost/btc/LexicographicalOrderingTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/LexicographicalOrderingTestsCommon.kt` | rewritten | 520e8229734e549cc55f8792ee2a826ff7f32798 |
| `src/test/java/io/github/yojen7/permafrost/btc/MnemonicCodeTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/MnemonicCodeTestsCommon.kt` | rewritten | b80e24ff7d8ba5e8a4988485d2fbcb72d2ae479a |
| `src/test/java/io/github/yojen7/permafrost/btc/NonMinimalPushTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/NonMinimalPushTestsCommon.kt` | rewritten | 8ff200b8e7ec2bc75ee9f7d82921c9d20a558da0 |
| `src/test/java/io/github/yojen7/permafrost/btc/psbt/PsbtTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/psbt/PsbtTestsCommon.kt` | rewritten | 031ff7a5690d773f9f0a25d14a7cbb679cc1d585 |
| `src/test/java/io/github/yojen7/permafrost/btc/PsbtTestSupport.kt` | `src/commonMain/kotlin/fr/acinq/bitcoin/psbt/Psbt.kt` | rewritten | cddc38cc23d4dabbe8bac2f154581b2059581449 |
| `src/test/java/io/github/yojen7/permafrost/btc/reference/Base58ReferenceTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/reference/Base58ReferenceTestsCommon.kt` | rewritten | 4ac57f966db12b2da892d5b52c627e0df5cbde9b |
| `src/test/java/io/github/yojen7/permafrost/btc/reference/KeyEncodingTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/reference/KeyEncodingTestsCommon.kt` | rewritten | b9b9b69ab56b503bb76c9ac9380377a540aafb96 |
| `src/test/java/io/github/yojen7/permafrost/btc/reference/ScriptTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/reference/ScriptTestsCommon.kt` | rewritten | 768a3ca70ca3ac2a600290c140152c8de07c8e4e |
| `src/test/java/io/github/yojen7/permafrost/btc/reference/TransactionTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/reference/TransactionTestsCommon.kt` | rewritten | 9e17ffb2617465bce6592ab8361785cc3b950af7 |
| `src/test/java/io/github/yojen7/permafrost/btc/SatoshiTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/SatoshiTestsCommon.kt` | rewritten | 5eb1fe422728b169c51174f677ec8078ad219243 |
| `src/test/java/io/github/yojen7/permafrost/btc/ScriptTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/ScriptTestsCommon.kt` | rewritten | 499ede4b1450078210fe8ee9453c04dd3b526e45 |
| `src/test/java/io/github/yojen7/permafrost/btc/SegwitTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/SegwitTestsCommon.kt` | rewritten | 84f7144faab6a10124de1a52ebf8d7599112f8af |
| `src/test/java/io/github/yojen7/permafrost/btc/TestHelpers.jvm.kt` | `src/jvmTest/kotlin/fr/acinq/bitcoin/TestHelpers.jvm.kt` | rewritten | 12b6794baf6bf026d9dfeaadbb8a855c40b22079 |
| `src/test/java/io/github/yojen7/permafrost/btc/TestHelpers.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/TestHelpers.kt` | rewritten | 422d44d1b2b1abd6d21446cb8f23187c86a605c0 |
| `src/test/java/io/github/yojen7/permafrost/btc/TransactionTestsCommon.kt` | `src/commonTest/kotlin/fr/acinq/bitcoin/TransactionTestsCommon.kt` | rewritten | 55b92bc5e793f2c2b7c4e54f03bf0cd11db6c27e |

## Port log

No upstream changes have been ported yet.

For the next upstream tag:

1. Diff the upstream tags, limited to the upstream paths in the file map above.
2. Review every changed hunk against the retained declarations and Permafrost's signing policy.
3. Add one entry for each change with its upstream commit and one of these dispositions: **ported**, **not applicable (deleted code)**, or **not wanted**, including the reason.
4. For a ported change, update the local file, its status and modification marker, and the tests and golden outputs.
