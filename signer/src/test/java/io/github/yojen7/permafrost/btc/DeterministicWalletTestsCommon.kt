// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.DeterministicWallet.generate
import io.github.yojen7.permafrost.btc.DeterministicWallet.hardened
import io.github.yojen7.permafrost.btc.DeterministicWallet.isHardened
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.secp256k1.Secp256k1Exception
import java.math.BigInteger
import kotlin.random.Random
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertContentEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFails
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFailsWith
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue

class DeterministicWalletTestsCommon {

    fun deriveAndCheck(
        parent: DeterministicWallet.ExtendedPrivateKey,
        childNumber: Long,
        expectedPrivateKey: String,
        expectedPublicKey: String
    ): Pair<DeterministicWallet.ExtendedPrivateKey, DeterministicWallet.ExtendedPublicKey> {
        val priv = parent.derivePrivateKey(childNumber)
        assertEquals(priv.encode(testnet = false), expectedPrivateKey)
        assertEquals(DeterministicWallet.ExtendedPrivateKey.decode(expectedPrivateKey, parent.path).second, priv)
        assertEquals(priv.parent, parent.fingerprint())
        val pub = priv.extendedPublicKey
        assertEquals(pub.encode(testnet = false), expectedPublicKey)
        assertEquals(decodeExtendedPublicKey(expectedPublicKey, parent.path).second, pub)
        assertEquals(pub.parent, parent.fingerprint())

        if (!isHardened(childNumber)) {
            assertEquals(pub, parent.extendedPublicKey.derivePublicKey(childNumber))
        } else {
            assertFails { parent.extendedPublicKey.derivePublicKey(childNumber) }
        }
        return Pair(priv, pub)
    }

    @Test
    fun `generate and derive keys -- test vector no1`() {
        val m = generate(Hex.decode("000102030405060708090a0b0c0d0e0f"))
        assertEquals(
            m.encode(testnet = false),
            "xprv9s21ZrQH143K3QTDL4LXw2F7HEK3wJUD2nW2nRk4stbPy6cq3jPPqjiChkVvvNKmPGJxWUtg6LnF5kejMRNNU3TGtRBeJgk33yuGBxrMPHi"
        )

        val m_pub = m.extendedPublicKey
        assertEquals(
            m_pub.encode(testnet = false),
            "xpub661MyMwAqRbcFtXgS5sYJABqqG9YLmC4Q1Rdap9gSE8NqtwybGhePY2gZ29ESFjqJoCu1Rupje8YtGqsefD265TMg7usUDFdp6W1EGMcet8"
        )
        assertEquals(0x3442193E, m.fingerprint())

        val (m0h, _) = deriveAndCheck(
            m, hardened(0),
            "xprv9uHRZZhk6KAJC1avXpDAp4MDc3sQKNxDiPvvkX8Br5ngLNv1TxvUxt4cV1rGL5hj6KCesnDYUhd7oWgT11eZG7XnxHrnYeSvkzY7d2bhkJ7",
            "xpub68Gmy5EdvgibQVfPdqkBBCHxA5htiqg55crXYuXoQRKfDBFA1WEjWgP6LHhwBZeNK1VTsfTFUHCdrfp1bgwQ9xv5ski8PX9rL2dZXvgGDnw"
        )
        assertEquals(0x5C1BD648, m0h.fingerprint())

        val (m0h_1, m0h_1_pub) = deriveAndCheck(
            m0h, 1,
            "xprv9wTYmMFdV23N2TdNG573QoEsfRrWKQgWeibmLntzniatZvR9BmLnvSxqu53Kw1UmYPxLgboyZQaXwTCg8MSY3H2EU4pWcQDnRnrVA1xe8fs",
            "xpub6ASuArnXKPbfEwhqN6e3mwBcDTgzisQN1wXN9BJcM47sSikHjJf3UFHKkNAWbWMiGj7Wf5uMash7SyYq527Hqck2AxYysAA7xmALppuCkwQ"
        )
        assertEquals(0xBEF5A2F9, m0h_1.fingerprint())

        val (m0h_1_2h, _) = deriveAndCheck(
            m0h_1, hardened(2),
            "xprv9z4pot5VBttmtdRTWfWQmoH1taj2axGVzFqSb8C9xaxKymcFzXBDptWmT7FwuEzG3ryjH4ktypQSAewRiNMjANTtpgP4mLTj34bhnZX7UiM",
            "xpub6D4BDPcP2GT577Vvch3R8wDkScZWzQzMMUm3PWbmWvVJrZwQY4VUNgqFJPMM3No2dFDFGTsxxpG5uJh7n7epu4trkrX7x7DogT5Uv6fcLW5"
        )
        assertEquals(0xEE7AB90C, m0h_1_2h.fingerprint())

        assertFails {
            m0h_1_pub.derivePublicKey(hardened(2))
        }

        val (m0h_1_2h_2, _) = deriveAndCheck(
            m0h_1_2h, 2,
            "xprvA2JDeKCSNNZky6uBCviVfJSKyQ1mDYahRjijr5idH2WwLsEd4Hsb2Tyh8RfQMuPh7f7RtyzTtdrbdqqsunu5Mm3wDvUAKRHSC34sJ7in334",
            "xpub6FHa3pjLCk84BayeJxFW2SP4XRrFd1JYnxeLeU8EqN3vDfZmbqBqaGJAyiLjTAwm6ZLRQUMv1ZACTj37sR62cfN7fe5JnJ7dh8zL4fiyLHV"
        )
        assertEquals(0xD880D7D8, m0h_1_2h_2.fingerprint())

        val (m0h_1_2h_2_1000000000, _) = deriveAndCheck(
            m0h_1_2h_2, 1000000000L,
            "xprvA41z7zogVVwxVSgdKUHDy1SKmdb533PjDz7J6N6mV6uS3ze1ai8FHa8kmHScGpWmj4WggLyQjgPie1rFSruoUihUZREPSL39UNdE3BBDu76",
            "xpub6H1LXWLaKsWFhvm6RVpEL9P4KfRZSW7abD2ttkWP3SSQvnyA8FSVqNTEcYFgJS2UaFcxupHiYkro49S8yGasTvXEYBVPamhGW6cFJodrTHy"
        )

        assertEquals(m0h_1_2h_2_1000000000, m.derivePrivateKey("0'/1/2'/2/1000000000"))
    }

    @Test
    fun `generate and derive keys -- test vector no2`() {
        val m = generate(Hex.decode("fffcf9f6f3f0edeae7e4e1dedbd8d5d2cfccc9c6c3c0bdbab7b4b1aeaba8a5a29f9c999693908d8a8784817e7b7875726f6c696663605d5a5754514e4b484542"))
        assertEquals(
            m.encode(testnet = false),
            "xprv9s21ZrQH143K31xYSDQpPDxsXRTUcvj2iNHm5NUtrGiGG5e2DtALGdso3pGz6ssrdK4PFmM8NSpSBHNqPqm55Qn3LqFtT2emdEXVYsCzC2U"
        )

        val m_pub = m.extendedPublicKey
        assertEquals(
            m_pub.encode(testnet = false),
            "xpub661MyMwAqRbcFW31YEwpkMuc5THy2PSt5bDMsktWQcFF8syAmRUapSCGu8ED9W6oDMSgv6Zz8idoc4a6mr8BDzTJY47LJhkJ8UB7WEGuduB"
        )

        val (m0, _) = deriveAndCheck(
            m, 0L,
            "xprv9vHkqa6EV4sPZHYqZznhT2NPtPCjKuDKGY38FBWLvgaDx45zo9WQRUT3dKYnjwih2yJD9mkrocEZXo1ex8G81dwSM1fwqWpWkeS3v86pgKt",
            "xpub69H7F5d8KSRgmmdJg2KhpAK8SR3DjMwAdkxj3ZuxV27CprR9LgpeyGmXUbC6wb7ERfvrnKZjXoUmmDznezpbZb7ap6r1D3tgFxHmwMkQTPH"
        )

        val (m0_2147483647h, _) = deriveAndCheck(
            m0, hardened(2147483647),
            "xprv9wSp6B7kry3Vj9m1zSnLvN3xH8RdsPP1Mh7fAaR7aRLcQMKTR2vidYEeEg2mUCTAwCd6vnxVrcjfy2kRgVsFawNzmjuHc2YmYRmagcEPdU9",
            "xpub6ASAVgeehLbnwdqV6UKMHVzgqAG8Gr6riv3Fxxpj8ksbH9ebxaEyBLZ85ySDhKiLDBrQSARLq1uNRts8RuJiHjaDMBU4Zn9h8LZNnBC5y4a"
        )


        val (m0_2147483647h_1, _) = deriveAndCheck(
            m0_2147483647h, 1,
            "xprv9zFnWC6h2cLgpmSA46vutJzBcfJ8yaJGg8cX1e5StJh45BBciYTRXSd25UEPVuesF9yog62tGAQtHjXajPPdbRCHuWS6T8XA2ECKADdw4Ef",
            "xpub6DF8uhdarytz3FWdA8TvFSvvAh8dP3283MY7p2V4SeE2wyWmG5mg5EwVvmdMVCQcoNJxGoWaU9DCWh89LojfZ537wTfunKau47EL2dhHKon"
        )

        val (m0_2147483647h_1_2147483646h, _) = deriveAndCheck(
            m0_2147483647h_1, hardened(2147483646),
            "xprvA1RpRA33e1JQ7ifknakTFpgNXPmW2YvmhqLQYMmrj4xJXXWYpDPS3xz7iAxn8L39njGVyuoseXzU6rcxFLJ8HFsTjSyQbLYnMpCqE2VbFWc",
            "xpub6ERApfZwUNrhLCkDtcHTcxd75RbzS1ed54G1LkBUHQVHQKqhMkhgbmJbZRkrgZw4koxb5JaHWkY4ALHY2grBGRjaDMzQLcgJvLJuZZvRcEL"
        )

        deriveAndCheck(
            m0_2147483647h_1_2147483646h, 2,
            "xprvA2nrNbFZABcdryreWet9Ea4LvTJcGsqrMzxHx98MMrotbir7yrKCEXw7nadnHM8Dq38EGfSh6dqA9QWTyefMLEcBYJUuekgW4BYPJcr9E7j",
            "xpub6FnCn6nSzZAw5Tw7cgR9bi15UV96gLZhjDstkXXxvCLsUXBGXPdSnLFbdpq8p9HmGsApME5hQTZ3emM2rnY5agb9rXpVGyy3bdW6EEgAtqt"
        )
    }

    @Test
    fun `generate and derive keys -- test vector no3`() {
        val m = generate(ByteVector("4b381541583be4423346c643850da4b320e46a87ae3d2a4e6da11eba819cd4acba45d239319ac14f863b8d5ab5a0d0c64d2e8a1e7d1457df2e5a3c51c73235be"))
        assertEquals(
            m.encode(testnet = false),
            "xprv9s21ZrQH143K25QhxbucbDDuQ4naNntJRi4KUfWT7xo4EKsHt2QJDu7KXp1A3u7Bi1j8ph3EGsZ9Xvz9dGuVrtHHs7pXeTzjuxBrCmmhgC6"
        )
        assertEquals(
            m.extendedPublicKey.encode(testnet = false),
            "xpub661MyMwAqRbcEZVB4dScxMAdx6d4nFc9nvyvH3v4gJL378CSRZiYmhRoP7mBy6gSPSCYk6SzXPTf3ND1cZAceL7SfJ1Z3GC8vBgp2epUt13"
        )
        deriveAndCheck(
            m, hardened(0),
            "xprv9uPDJpEQgRQfDcW7BkF7eTya6RPxXeJCqCJGHuCJ4GiRVLzkTXBAJMu2qaMWPrS7AANYqdq6vcBcBUdJCVVFceUvJFjaPdGZ2y9WACViL4L",
            "xpub68NZiKmJWnxxS6aaHmn81bvJeTESw724CRDs6HbuccFQN9Ku14VQrADWgqbhhTHBaohPX4CjNLf9fq9MYo6oDaPPLPxSb7gwQN3ih19Zm4Y"
        )
    }

    @Test
    fun `generate and derive keys -- test vector no4`() {
        val m = generate(ByteVector("3ddd5602285899a946114506157c7997e5444528f3003f6134712147db19b678"))
        assertEquals(
            m.encode(testnet = false),
            "xprv9s21ZrQH143K48vGoLGRPxgo2JNkJ3J3fqkirQC2zVdk5Dgd5w14S7fRDyHH4dWNHUgkvsvNDCkvAwcSHNAQwhwgNMgZhLtQC63zxwhQmRv"
        )
        assertEquals(
            m.extendedPublicKey.encode(testnet = false),
            "xpub661MyMwAqRbcGczjuMoRm6dXaLDEhW1u34gKenbeYqAix21mdUKJyuyu5F1rzYGVxyL6tmgBUAEPrEz92mBXjByMRiJdba9wpnN37RLLAXa"
        )

        val (m_0h, _) = deriveAndCheck(
            m, hardened(0),
            "xprv9vB7xEWwNp9kh1wQRfCCQMnZUEG21LpbR9NPCNN1dwhiZkjjeGRnaALmPXCX7SgjFTiCTT6bXes17boXtjq3xLpcDjzEuGLQBM5ohqkao9G",
            "xpub69AUMk3qDBi3uW1sXgjCmVjJ2G6WQoYSnNHyzkmdCHEhSZ4tBok37xfFEqHd2AddP56Tqp4o56AePAgCjYdvpW2PU2jbUPFKsav5ut6Ch1m"
        )
        assertEquals(m_0h.privateKey.value[0], 0) // private key starts with 0x00

        deriveAndCheck(
            m_0h, hardened(1),
            "xprv9xJocDuwtYCMNAo3Zw76WENQeAS6WGXQ55RCy7tDJ8oALr4FWkuVoHJeHVAcAqiZLE7Je3vZJHxspZdFHfnBEjHqU5hG1Jaj32dVoS6XLT1",
            "xpub6BJA1jSqiukeaesWfxe6sNK9CCGaujFFSJLomWHprUL9DePQ4JDkM5d88n49sMGJxrhpjazuXYWdMf17C9T5XnxkopaeS7jGk1GyyVziaMt"
        )
    }

    @Test
    fun `generate and derive keys -- test vector no5`() {
        val testCases = listOf(
            "xpub661MyMwAqRbcEYS8w7XLSVeEsBXy79zSzH1J8vCdxAZningWLdN3zgtU6LBpB85b3D2yc8sfvZU521AAwdZafEz7mnzBBsz4wKY5fTtTQBm", // pubkey version / prvkey mismatch
            "xprv9s21ZrQH143K24Mfq5zL5MhWK9hUhhGbd45hLXo2Pq2oqzMMo63oStZzFGTQQD3dC4H2D5GBj7vWvSQaaBv5cxi9gafk7NF3pnBju6dwKvH", // prvkey version / pubkey mismatch
            "xpub661MyMwAqRbcEYS8w7XLSVeEsBXy79zSzH1J8vCdxAZningWLdN3zgtU6Txnt3siSujt9RCVYsx4qHZGc62TG4McvMGcAUjeuwZdduYEvFn", // invalid pubkey prefix 04
            "xprv9s21ZrQH143K24Mfq5zL5MhWK9hUhhGbd45hLXo2Pq2oqzMMo63oStZzFGpWnsj83BHtEy5Zt8CcDr1UiRXuWCmTQLxEK9vbz5gPstX92JQ", // invalid prvkey prefix 04
            "xpub661MyMwAqRbcEYS8w7XLSVeEsBXy79zSzH1J8vCdxAZningWLdN3zgtU6N8ZMMXctdiCjxTNq964yKkwrkBJJwpzZS4HS2fxvyYUA4q2Xe4", // invalid pubkey prefix 01
            "xprv9s21ZrQH143K24Mfq5zL5MhWK9hUhhGbd45hLXo2Pq2oqzMMo63oStZzFAzHGBP2UuGCqWLTAPLcMtD9y5gkZ6Eq3Rjuahrv17fEQ3Qen6J", // invalid prvkey prefix 01
            "xprv9s2SPatNQ9Vc6GTbVMFPFo7jsaZySyzk7L8n2uqKXJen3KUmvQNTuLh3fhZMBoG3G4ZW1N2kZuHEPY53qmbZzCHshoQnNf4GvELZfqTUrcv", // zero depth with non-zero parent fingerprint
            "xpub661no6RGEX3uJkY4bNnPcw4URcQTrSibUZ4NqJEw5eBkv7ovTwgiT91XX27VbEXGENhYRCf7hyEbWrR3FewATdCEebj6znwMfQkhRYHRLpJ", // zero depth with non-zero parent fingerprint
            "xprv9s21ZrQH4r4TsiLvyLXqM9P7k1K3EYhA1kkD6xuquB5i39AU8KF42acDyL3qsDbU9NmZn6MsGSUYZEsuoePmjzsB3eFKSUEh3Gu1N3cqVUN", // zero depth with non-zero index
            "xpub661MyMwAuDcm6CRQ5N4qiHKrJ39Xe1R1NyfouMKTTWcguwVcfrZJaNvhpebzGerh7gucBvzEQWRugZDuDXjNDRmXzSZe4c7mnTK97pTvGS8", // zero depth with non-zero index
            "DMwo58pR1QLEFihHiXPVykYB6fJmsTeHvyTp7hRThAtCX8CvYzgPcn8XnmdfHGMQzT7ayAmfo4z3gY5KfbrZWZ6St24UVf2Qgo6oujFktLHdHY4", // unknown extended key version
            "DMwo58pR1QLEFihHiXPVykYB6fJmsTeHvyTp7hRThAtCX8CvYzgPcn8XnmdfHPmHJiEDXkTiJTVV9rHEBUem2mwVbbNfvT2MTcAqj3nesx8uBf9", // unknown extended key version
            "xprv9s21ZrQH143K24Mfq5zL5MhWK9hUhhGbd45hLXo2Pq2oqzMMo63oStZzF93Y5wvzdUayhgkkFoicQZcP3y52uPPxFnfoLZB21Teqt1VvEHx", // private key 0 not in 1..n-1
            "xprv9s21ZrQH143K24Mfq5zL5MhWK9hUhhGbd45hLXo2Pq2oqzMMo63oStZzFAzHGBP2UuGCqWLTAPLcMtD5SDKr24z3aiUvKr9bJpdrcLg1y3G", // private key n not in 1..n-1
            "xpub661MyMwAqRbcEYS8w7XLSVeEsBXy79zSzH1J8vCdxAZningWLdN3zgtU6Q5JXayek4PRsn35jii4veMimro1xefsM58PgBMrvdYre8QyULY", // invalid pubkey 020000000000000000000000000000000000000000000000000000000000000007
            "xprv9s21ZrQH143K3QTDL4LXw2F7HEK3wJUD2nW2nRk4stbPy6cq3jPPqjiChkVvvNKmPGJxWUtg6LnF5kejMRNNU3TGtRBeJgk33yuGBxrMPHL", // invalid checksum
        )
        testCases.forEach { testCase ->
            when {
                testCase.startsWith("xpub") -> assertFails { decodeExtendedPublicKey(testCase) }
                testCase.startsWith("xprv") -> assertFails { DeterministicWallet.ExtendedPrivateKey.decode(testCase) }
                else -> {
                    assertFails { decodeExtendedPublicKey(testCase) }
                    assertFails { DeterministicWallet.ExtendedPrivateKey.decode(testCase) }
                }
            }
        }
    }

    @Test
    fun `reject extended keys that are not 78 bytes long`() {
        val m = generate(ByteVector("000102030405060708090a0b0c0d0e0f"))
        val xprv = Base58Check.decodeWithIntPrefix(m.encode(testnet = false)).second
        val xpub = Base58Check.decodeWithIntPrefix(m.extendedPublicKey.encode(testnet = false)).second
        // A truncated private key used to be padded with zeroes, which yields a different but perfectly valid key.
        listOf(xprv.dropLast(1).toByteArray(), xprv + byteArrayOf(0)).forEach { bin ->
            assertFails { DeterministicWallet.ExtendedPrivateKey.decode(Base58Check.encode(DeterministicWallet.xprv, bin)) }
        }
        listOf(xpub.dropLast(1).toByteArray(), xpub + byteArrayOf(0)).forEach { bin ->
            assertFails { decodeExtendedPublicKey(Base58Check.encode(DeterministicWallet.xpub, bin)) }
        }
    }

    @Test
    fun `parse string-formatted derivation paths`() {
        assertEquals(KeyPath("m/44'/0'/0'/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))
        assertEquals(KeyPath("m/44h/0h/0h/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))

        assertEquals(KeyPath("m/44'/0'/0'/0").asString('\''), "m/44'/0'/0'/0")
        assertEquals(KeyPath("m/44'/0'/0'/0").asString('h'), "m/44h/0h/0h/0")
        assertEquals(KeyPath("m/44h/0h/0h/0").asString('\''), "m/44'/0'/0'/0")
        assertEquals(KeyPath("m/44h/0h/0h/0").asString('h'), "m/44h/0h/0h/0")

        assertEquals(KeyPath("/44'/0'/0'/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))
        assertEquals(KeyPath("/44h/0h/0h/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))

        assertEquals(KeyPath("44'/0'/0'/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))
        assertEquals(KeyPath("44h/0h/0h/0"), KeyPath(listOf(hardened(44), hardened(0), hardened(0), 0)))

        assertEquals(KeyPath("m/44/0'/0'/0"), KeyPath(listOf(44, hardened(0), hardened(0), 0)))
        assertEquals(KeyPath("m/44/0h/0h/0"), KeyPath(listOf(44, hardened(0), hardened(0), 0)))

        assertEquals(KeyPath("m"), KeyPath(listOf()))
        assertEquals(KeyPath(""), KeyPath(listOf()))
        listOf("aa/1/2/3", "1/'2/3").forEach { path -> assertFails { KeyPath(path) } }
    }

    @Test
    fun `reject child numbers that are not unsigned 32-bit integers`() {
        assertEquals(0x80000000L, hardened(0))
        assertEquals(0xFFFFFFFFL, hardened(0x7FFFFFFFL))
        listOf(-1L, 0x80000000L).forEach { index -> assertFails { hardened(index) } }

        assertEquals(KeyPath(listOf(0x7FFFFFFFL, 0xFFFFFFFFL)), KeyPath("m/2147483647/2147483647'"))
        // Path components are indexes between 0 and 2^31 - 1: 2147483648' used to be parsed as 2^32, which was then
        // truncated to 0 in serialized keys while still being derived as a hardened child.
        listOf("m/2147483648'", "m/2147483648h", "m/2147483648", "m/4294967296", "m/-1", "m/-1'", "m//1", "m/'", "m/0''").forEach { path ->
            assertFails { KeyPath(path) }
        }
        listOf(-1L, 0x100000000L).forEach { index -> assertFails { KeyPath(listOf(index)) } }

        val master = generate(ByteVector("000102030405060708090a0b0c0d0e0f"))
        listOf(-1L, 0x100000000L, 0x100000001L).forEach { index ->
            assertFails { master.derivePrivateKey(index) }
            assertFails { master.extendedPublicKey.derivePublicKey(index) }
        }
        assertEquals(KeyPath("m/2147483647'"), master.derivePrivateKey(0xFFFFFFFFL).path)
    }

    @Test
    fun `derive private keys`() {
        val random = Random
        for (i in 0..50) {
            val master = generate(random.nextBytes(32))
            for (j in 0..50) {
                val index = random.nextLong(0, 0x100000000L)
                val priv = master.derivePrivateKey(index)

                val encodedPriv = priv.encode(DeterministicWallet.tprv)
                val (prefixPriv, decodedPriv) = DeterministicWallet.ExtendedPrivateKey.decode(encodedPriv)
                assertEquals(prefixPriv, DeterministicWallet.tprv)
                assertEquals(decodedPriv.chaincode, priv.chaincode)
                assertContentEquals(decodedPriv.secretkeybytes.toByteArray(), priv.secretkeybytes.toByteArray())

                val pub = priv.extendedPublicKey
                val encodedPub = pub.encode(DeterministicWallet.tpub)
                val (prefixPub, decodedPub) = decodeExtendedPublicKey(encodedPub)
                assertEquals(prefixPub, DeterministicWallet.tpub)
                assertEquals(decodedPub.chaincode, pub.chaincode)
                assertContentEquals(decodedPub.publicKey.value.toByteArray(), pub.publicKey.value.toByteArray())
            }
        }
    }

    @Test
    fun `private keys own their input and wipe without wiping independent views`() {
        val input = ByteArray(32) { 7 }
        val copy = input.copyOf()
        val key = PrivateKey(input)
        assertContentEquals(copy, input)
        val publicKey = key.publicKey()
        key.wipe()
        key.wipe()
        assertContentEquals(ByteArray(32), key.value.toByteArray())
        assertContentEquals(copy, input)
        assertTrue(publicKey.isValid())
    }

    @Test
    fun `extended keys wipe owned arrays and keep cached public keys`() {
        val seed = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val seedCopy = seed.copyOf()
        val master = generate(seed)
        assertContentEquals(seedCopy, seed)
        val publicKey = master.publicKey
        val extendedPublicKey = master.publishExtendedPublicKey()
        val privateKey = master.privateKey
        val privateBytes = privateKey.value.toByteArray()
        assertTrue(publicKey === master.publicKey)
        assertTrue(extendedPublicKey === master.extendedPublicKey)
        master.wipe()
        master.wipe()
        assertContentEquals(ByteArray(32), master.secretkeybytes.toByteArray())
        assertContentEquals(ByteArray(32), master.chaincode.toByteArray())
        assertContentEquals(privateBytes, privateKey.value.toByteArray())
        assertEquals(publicKey, master.publicKey)
        assertEquals(extendedPublicKey, master.extendedPublicKey)
        assertContentEquals(seedCopy, seed)
    }

    @Test
    fun `secret equality checks every byte position`() {
        val secret = ByteArray(32) { 7 }
        val chain = ByteArray(32) { 9 }
        val privateKey = PrivateKey(secret)
        val extended = DeterministicWallet.ExtendedPrivateKey(ByteVector32(secret), ByteVector32(chain), 0, KeyPath.empty, 0L)
        assertEquals(privateKey, PrivateKey(secret))
        assertEquals(extended, DeterministicWallet.ExtendedPrivateKey(ByteVector32(secret), ByteVector32(chain), 0, KeyPath.empty, 0L))
        for (i in 0 until 32) {
            val changedSecret = secret.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            val changedChain = chain.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertFalse(privateKey == PrivateKey(changedSecret))
            assertFalse(extended == DeterministicWallet.ExtendedPrivateKey(ByteVector32(changedSecret), ByteVector32(chain), 0, KeyPath.empty, 0L))
            assertFalse(extended == DeterministicWallet.ExtendedPrivateKey(ByteVector32(secret), ByteVector32(changedChain), 0, KeyPath.empty, 0L))
        }
    }

    @Test
    fun `zero IL keeps the parent key and installs the new chain code`() {
        val master = generate(Hex.decode("000102030405060708090a0b0c0d0e0f"))
        val chain = ByteArray(32) { (it + 1).toByte() }
        val hmac: (ByteArray, ByteArray) -> ByteArray = { _, _ -> ByteArray(32) + chain }
        val child = master.derivePrivateKey(
            hardened(0),
            tweakAdd = { _, _ -> error("a zero tweak needs no native addition") },
            onFinally = { },
            hmac512 = hmac,
        )
        assertContentEquals(master.secretkeybytes.toByteArray(), child.secretkeybytes.toByteArray())
        assertContentEquals(chain, child.chaincode.toByteArray())
        assertEquals(KeyPath("m/0'"), child.path)

        val publicChild = master.extendedPublicKey.derivePublicKey(0, hmac)
        assertEquals(master.publicKey, publicChild.publicKey)
        assertContentEquals(chain, publicChild.chaincode.toByteArray())
        assertEquals(KeyPath("m/0"), publicChild.path)
    }

    @Test
    fun `native derivation rejects an oversized tweak and a zero child`() {
        val one = ByteVector32(ByteArray(32).also { it[31] = 1 })
        val parent = DeterministicWallet.ExtendedPrivateKey(one, ByteVector32.One, 0, KeyPath.empty, 0)
        val order = BigInteger("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16)
        fun hmac(il: ByteArray): (ByteArray, ByteArray) -> ByteArray = { _, _ -> il + ByteArray(32) { 7 } }
        fun privateChild(il: ByteArray) = parent.derivePrivateKey(
            0,
            tweakAdd = { tweak, key -> Secp256k1.privKeyTweakAdd(tweak, key) },
            hmac512 = hmac(il),
            onFinally = { },
        )

        fun publicChild(il: ByteArray) = parent.extendedPublicKey.derivePublicKey(0, hmac(il))

        val valid = ByteArray(32).also { it[31] = 1 }
        assertContentEquals(ByteArray(32).also { it[31] = 2 }, privateChild(valid).secretkeybytes.toByteArray())
        publicChild(valid)

        val oversized = ByteArray(32) { 0xff.toByte() }
        val atOrder = order.toByteArray().let { it.copyOfRange(it.size - 32, it.size) }
        val negativeParent = order.subtract(BigInteger.ONE).toByteArray().let { it.copyOfRange(it.size - 32, it.size) }
        assertFailsWith<Secp256k1Exception>("native zero sum") { Secp256k1.privKeyTweakAdd(negativeParent, one.toByteArray()) }
        val failures = listOf<Pair<String, () -> Any>>(
            "private oversized tweak" to { privateChild(oversized) },
            "public oversized tweak" to { publicChild(oversized) },
            "private tweak at the group order" to { privateChild(atOrder) },
            "public tweak at the group order" to { publicChild(atOrder) },
            "private zero child" to { privateChild(negativeParent) },
            "public zero child" to { publicChild(negativeParent) },
        )
        for ((label, call) in failures) assertFailsWith<Secp256k1Exception>(label) { call() }
    }

    @Test
    fun `empty private derivation paths are refused without wiping the master`() {
        val master = generate(Hex.decode("000102030405060708090a0b0c0d0e0f"))
        assertFails { master.derivePrivateKey(emptyList()) }
        assertFails { master.derivePrivateKey(KeyPath.empty) }
        assertFails { master.derivePrivateKey("m") }
        assertFalse(master.secretkeybytes.toByteArray().all { it == 0.toByte() })
    }

    @Test
    fun `multi-step derivation wipes intermediates and derivation buffers`() {
        val master = generate(Hex.decode("000102030405060708090a0b0c0d0e0f"))
        val intermediates = ArrayList<DeterministicWallet.ExtendedPrivateKey>()
        val child = master.derivePrivateKey(listOf(0, 1, 2)) { intermediates += it }
        assertEquals(2, intermediates.size)
        intermediates.forEach {
            assertContentEquals(ByteArray(32), it.secretkeybytes.toByteArray())
            assertContentEquals(ByteArray(32), it.chaincode.toByteArray())
        }
        assertFalse(child.secretkeybytes.toByteArray().all { it == 0.toByte() })
        assertFalse(master.secretkeybytes.toByteArray().all { it == 0.toByte() })

        lateinit var buffers: DeterministicWallet.PrivateDerivationBuffers
        master.derivePrivateKey(hardened(0)) { buffers = it }
        assertContentEquals(ByteArray(37), buffers.data)
        assertContentEquals(ByteArray(32), buffers.hmacKey)
        assertContentEquals(ByteArray(64), buffers.i)
        assertContentEquals(ByteArray(32), buffers.il)
        assertContentEquals(ByteArray(32), buffers.parent)
    }

    @Test
    fun `failed derivation wipes every temporary buffer`() {
        val master = generate(Hex.decode("000102030405060708090a0b0c0d0e0f"))
        lateinit var buffers: DeterministicWallet.PrivateDerivationBuffers
        assertFails {
            master.derivePrivateKey(hardened(0), { _, _ -> ByteArray(32) { 0xff.toByte() } }) { buffers = it }
        }
        assertContentEquals(ByteArray(37), buffers.data)
        assertContentEquals(ByteArray(32), buffers.hmacKey)
        assertContentEquals(ByteArray(64), buffers.i)
        assertContentEquals(ByteArray(32), buffers.il)
        assertContentEquals(ByteArray(32), buffers.parent)
        assertContentEquals(ByteArray(32), buffers.childSecret)
        assertContentEquals(ByteArray(32), buffers.childChain)
    }

    @Test
    fun `master generation wipes its buffers and leaves the seed unchanged`() {
        val seed = Hex.decode("000102030405060708090a0b0c0d0e0f")
        val copy = seed.copyOf()
        lateinit var buffers: DeterministicWallet.MasterDerivationBuffers
        generate(seed) { buffers = it }
        assertContentEquals(copy, seed)
        assertContentEquals(ByteArray(12), buffers.hmacKey)
        assertContentEquals(ByteArray(64), buffers.i)
    }

    @Test
    fun `extended key depth is bounded to one byte`() {
        val privateAt255 = DeterministicWallet.ExtendedPrivateKey(ByteVector32.One, ByteVector32.One, 255, KeyPath.empty, 0L)
        val publicAt255 = DeterministicWallet.ExtendedPublicKey(PublicKey.Generator.value, ByteVector32.One, 255, KeyPath.empty, 0L)
        assertFails { privateAt255.derivePrivateKey(0) }
        assertFails { publicAt255.derivePublicKey(0) }
        listOf(-1, 256).forEach { depth ->
            assertFails { DeterministicWallet.ExtendedPrivateKey(ByteVector32.One, ByteVector32.One, depth, KeyPath.empty, 0L) }
            assertFails { DeterministicWallet.ExtendedPublicKey(PublicKey.Generator.value, ByteVector32.One, depth, KeyPath.empty, 0L) }
        }
        val at254 = DeterministicWallet.ExtendedPrivateKey(ByteVector32.One, ByteVector32.One, 254, KeyPath.empty, 0L)
        assertEquals(255, at254.derivePrivateKey(0).depth)
    }

    @Test
    fun `toString does not leak xpriv`() {
        val m = generate(ByteVector("000102030405060708090a0b0c0d0e0f"))
        assertEquals("<extended_private_key>", m.toString())
    }

}