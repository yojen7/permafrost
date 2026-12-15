package io.github.yojen7.permafrost.bitcoin

/**
 * The KAT kit's public test data (`audit/kat/vectors/expected.json`, format metrovault-kat/1),
 * made by independent software (`audit/kat/vectors/PROVENANCE.json`). Every key here comes from
 * a published test vector or a published seed string: never use them for real funds.
 */
internal object KatKit {

    class Address(val path: String, val address: String, val pubkey: String)

    class Network(
        val accountPath: String,
        /** The account key as the descriptor writes it: xpub on mainnet, tpub on testnet. */
        val accountKey: String,
        /** The same key with its SLIP-132 prefix: zpub on mainnet, vpub on testnet. */
        val slip132Key: String,
        val descriptor: String,
        val addresses: Map<String, Address>,
    )

    class Wallet(val id: String, val mnemonic: String, val passphrase: String, val seedHex: String, val fingerprint: String, val mainnet: Network, val testnet: Network)

    class Case(val id: String, val wallet: String, val expect: String, val unsignedPsbt: String, val signedPsbt: String?)

    val wallets: List<Wallet> = listOf(
        Wallet(
            "K1", "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about", "",
            "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43dae" +
                "a6690f20ad3d8d48b2d2ce9e38e4",
            "73c5da0a",
            Network(
                "m/84'/0'/0'",
                "xpub6CatWdiZiodmUeTDp8LT5or8nmbKNcuyvz7WyksVFkKB4RHwCD3XyuvPEbvqAQY3rAPshWcMLoP2fMFMKHPJ4ZeZXYVU" +
                    "hLv1VMrjPC7PW6V",
                "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtK" +
                    "sAYz2oz2AGutZYs",
                "wpkh([73c5da0a/84h/0h/0h]xpub6CatWdiZiodmUeTDp8LT5or8nmbKNcuyvz7WyksVFkKB4RHwCD3XyuvPEbvqAQY3rAP" +
                    "shWcMLoP2fMFMKHPJ4ZeZXYVUhLv1VMrjPC7PW6V/<0;1>/*)#qf45pmyh",
                mapOf(
                    "receive0" to Address("m/84'/0'/0'/0/0", "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", "0330d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3c"),
                    "receive1" to Address("m/84'/0'/0'/0/1", "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g", "03e775fd51f0dfb8cd865d9ff1cca2a158cf651fe997fdc9fee9c1d3b5e995ea77"),
                    "change0" to Address("m/84'/0'/0'/1/0", "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", "03025324888e429ab8e3dbaf1f7802648b9cd01e9b418485c5fa4c1b9b5700e1a6"),
                    "change1" to Address("m/84'/0'/0'/1/1", "bc1qggnasd834t54yulsep6fta8lpjekv4zj6gv5rf", "03dcf71df71c755b3af46f7e84b4182e6291cec5a8c630f775638a739da29adcb6"),
                ),
            ),
            Network(
                "m/84'/1'/0'",
                "tpubDC8msFGeGuwnKG9Upg7DM2b4DaRqg3CUZa5g8v2SRQ6K4NSkxUgd7HsL2XVWbVm39yBA4LAxysQAm397zwQSQoQgewGi" +
                    "YZqrA9DsP4zbQ1M",
                "vpub5Y6cjg78GGuNLsaPhmYsiw4gYX3HoQiRBiSwDaBXKUafCt9bNwWQiitDk5VZ5BVxYnQdwoTyXSs2JHRPAgjAvtbBrf8Z" +
                    "hDYe2jWAqvZVnsc",
                "wpkh([73c5da0a/84h/1h/0h]tpubDC8msFGeGuwnKG9Upg7DM2b4DaRqg3CUZa5g8v2SRQ6K4NSkxUgd7HsL2XVWbVm39yB" +
                    "A4LAxysQAm397zwQSQoQgewGiYZqrA9DsP4zbQ1M/<0;1>/*)#lxek0ef2",
                mapOf(
                    "receive0" to Address("m/84'/1'/0'/0/0", "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl", "02e7ab2537b5d49e970309aae06e9e49f36ce1c9febbd44ec8e0d1cca0b4f9c319"),
                    "receive1" to Address("m/84'/1'/0'/0/1", "tb1qd7spv5q28348xl4myc8zmh983w5jx32cjhkn97", "03eeed205a69022fed4a62a02457f3699b19c06bf74bf801acc6d9ae84bc16a9e1"),
                    "change0" to Address("m/84'/1'/0'/1/0", "tb1q9u62588spffmq4dzjxsr5l297znf3z6j5p2688", "035d49eccd54d0099e43676277c7a6d4625d611da88a5df49bf9517a7791a777a5"),
                    "change1" to Address("m/84'/1'/0'/1/1", "tb1qkwgskuzmmwwvqajnyr7yp9hgvh5y45kg8wvdmd", "03f37f9607be4661510885f4f960954dadfc0af91ea722fe2935ca39c1e54c2948"),
                ),
            ),
        ),
        Wallet(
            "K2", "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title", "TREZOR",
            "bc09fca1804f7e69da93c2f2028eb238c227f2e9dda30cd63699232578480a4021b146ad717fbb7e451ce9eb835f43620bf5" +
                "c514db0f8add49f5d121449d3e87",
            "e5ddd654",
            Network(
                "m/84'/0'/0'",
                "xpub6D3v3xFU7p8kXrTcoD6eKGw1XAd1nqw3RnBqZzSp8KXkH5JyG5SauSFPed31SsKA6EMfcTqzRRB2u5WbvheXMCZujidR" +
                    "F5xWMVSgKpfZ8Zu",
                "zpub6riSfHbJRBDiESqrTvftjT81s6uug5v3G1EH8nEatLHWPGwRmPmi9ZZfh2xBSgczuWbH7R37Ljt8fejjN6UYwfw7UQ2G" +
                    "QubUtwZy73PgMyK",
                "wpkh([e5ddd654/84h/0h/0h]xpub6D3v3xFU7p8kXrTcoD6eKGw1XAd1nqw3RnBqZzSp8KXkH5JyG5SauSFPed31SsKA6EM" +
                    "fcTqzRRB2u5WbvheXMCZujidRF5xWMVSgKpfZ8Zu/<0;1>/*)#kdx5syq2",
                mapOf(
                    "receive0" to Address("m/84'/0'/0'/0/0", "bc1qafndcteh26qg4jefcr5eprltfe2wegmggevu49", "0269280fc16671db2897b3fb8dc6f70debe363f563b2de94f116509c27fc264dfd"),
                    "receive1" to Address("m/84'/0'/0'/0/1", "bc1qjdx62zyd2mdrcklda0rylkex8qd3hp6f07g0g9", "023fd19b9922ad51565b91127f41cf9eae8d992e2d8d53dcad921fbab334d1baa2"),
                    "change0" to Address("m/84'/0'/0'/1/0", "bc1q2ye03y49wvldpy7c6qhxs99z5w2yd90ztdz44m", "028fd45c949c514908374d3ad6c8261456d12cf6d0556c96665775ff139608f375"),
                    "change1" to Address("m/84'/0'/0'/1/1", "bc1qgpyz3ea4s2zl5hh3m868n5jns7dmw5jtfxgd5t", "02057268a85e0c25089e59b0a259dff2bcb7970d5970cda8696b1ce7e1cc9b4fd0"),
                ),
            ),
            Network(
                "m/84'/1'/0'",
                "tpubDC5PrbEkXToM2ySg3rakTnBrEHdfVjSUSSxkboim8S1oDY9Hp6A5SrQyZt79Wifx2GNtuDUF7zY9jWDwwGNbCTgxyyUx" +
                    "xPKP7Qc55rBMTSx",
                "vpub5Y3Ej25EWpkw4asavx2QqgfUZEF7d6xR4bL1gTsr2WW9N3r8EYys4HRsHS7BzQQsR5cNngmFfa11GkWD71hKiYsUBhLp" +
                    "732AyztNYeWxNqK",
                "wpkh([e5ddd654/84h/1h/0h]tpubDC5PrbEkXToM2ySg3rakTnBrEHdfVjSUSSxkboim8S1oDY9Hp6A5SrQyZt79Wifx2GN" +
                    "tuDUF7zY9jWDwwGNbCTgxyyUxxPKP7Qc55rBMTSx/<0;1>/*)#ps5ykdsr",
                mapOf(
                    "receive0" to Address("m/84'/1'/0'/0/0", "tb1qefv0kts5e6mel72zgvl9j3zf9zfvlqdkg3w0da", "03741ca42c90af4bcf88acd48d2d8bc52b433d843df126894b8fd5972b2ac5738e"),
                    "receive1" to Address("m/84'/1'/0'/0/1", "tb1qnmq2p25chs8xur608weg62kqdjjaaz0h9e0ak6", "02a620e14fa06f24b1a15f7546de1e985d07784e8901b61b6f74290f894f423593"),
                    "change0" to Address("m/84'/1'/0'/1/0", "tb1qax5e3s00y6se7aknfgsw6yxajn22gsepdew6hc", "02a4c0240b793e20adc0502a6b7ba38ab4b32146153d449e23b1cccd136be268ab"),
                    "change1" to Address("m/84'/1'/0'/1/1", "tb1q90hgynrmry4kgsf7kd0ymw5f6hr86nffk7h50d", "03481e415f750a31f3b84266724917d0a0c6e293d2334bb73aea2df453075c17f4"),
                ),
            ),
        ),
        Wallet(
            "K3", "eyebrow future member melody vast firm slot milk frame grain visit proud", "kat dice public 7",
            "1fe0ee2298c84d69a60fb8485ef7d24d158daa21d1e65c1103a9f4dffc451d96b5892dcde84c52aebebe1d92bb0280ecf292" +
                "fb72ce6d8d912a3b0029a4787349",
            "a379dfa9",
            Network(
                "m/84'/0'/0'",
                "xpub6CBZ4xdvCAV7rWUC3mnWWcoezt8XR2sBh9kTcCFFzVfe9jQtxHimC1zH1pUazf4KHGAaddBnWY2LPF5TJNBKFyZik3vm" +
                    "mGQnNwRHt5YvNqd",
                "zpub6qr5gHykVXa5Z6rRiVMkvnzfLpRRJGrBXNnuAz32kWRQFw3MTc3tS9JZ4EPkzUNA6YQC8aNuRrjS9pJajm1LrSvvUjKc" +
                    "w63kvPYafEo2csF",
                "wpkh([a379dfa9/84h/0h/0h]xpub6CBZ4xdvCAV7rWUC3mnWWcoezt8XR2sBh9kTcCFFzVfe9jQtxHimC1zH1pUazf4KHGA" +
                    "addBnWY2LPF5TJNBKFyZik3vmmGQnNwRHt5YvNqd/<0;1>/*)#77f8yu36",
                mapOf(
                    "receive0" to Address("m/84'/0'/0'/0/0", "bc1qrgjlglc9zggaytndfr28vuztfg0x4qh457wu5h", "03f0474872f53356011e71896e74fda2f1ddc45c09d6583d117c6b894bd834e0fc"),
                    "receive1" to Address("m/84'/0'/0'/0/1", "bc1qn05gleu762pze0rulcdsgr9c58nh8ctdsaarpr", "02c09e47fa1944132b8f74b5425173aeb4993913e63d14184f3819761093e7ba5c"),
                    "change0" to Address("m/84'/0'/0'/1/0", "bc1qcnqg7e4v0kps3uzzhdsd60cpdx6c263c0m2c7z", "02a9958ae13d0996930e2b6d83ca2370afc52ed17638e67dabbaa6dead4507ca1a"),
                    "change1" to Address("m/84'/0'/0'/1/1", "bc1qfhyn04pkrjy0wtqw0c74ksv803kzzm9mlagy9u", "03faf7ca3ef44d901889b062ec54acbea6d1f539d0d8d6d5076e8461edf56a9b5c"),
                ),
            ),
            Network(
                "m/84'/1'/0'",
                "tpubDC5xaXxFb1AQvQdJXjNqm4CGWfpcFSKrNkkwAwv2c6zUhEhN3shD9PiFjKSawZ9REa6UgZUvZXPf9KnqduWCCeVL8n8G" +
                    "DcsneyqmhPeioYb",
                "vpub5Y3oSxnjaN7zx24DQppW8xftqcS4Noqnzu8CFc57WBUpqkQCULWzkpj9SsSdREtLdPKxa2mw76rWga56oepvijfqLVz7" +
                    "NGaaXa85AAJ1hgE",
                "wpkh([a379dfa9/84h/1h/0h]tpubDC5xaXxFb1AQvQdJXjNqm4CGWfpcFSKrNkkwAwv2c6zUhEhN3shD9PiFjKSawZ9REa6" +
                    "UgZUvZXPf9KnqduWCCeVL8n8GDcsneyqmhPeioYb/<0;1>/*)#p6xf7zk6",
                mapOf(
                    "receive0" to Address("m/84'/1'/0'/0/0", "tb1qjfg38jnlavqhtjp3gc6tgmn7fdv5hlq7a853ne", "03653c22dbcf2187f38f8680ecfb59257ef96380dc7230ec932f3fcd78a164464d"),
                    "receive1" to Address("m/84'/1'/0'/0/1", "tb1qsj0phf78uljry4y66u375a0lh35w62qrz3wvjj", "038bb6e0a046487370cc7e727c90d930bd3d1ed01f6a0bf478860b499fa00943c8"),
                    "change0" to Address("m/84'/1'/0'/1/0", "tb1q4jhrhg3ej46qkfuz2c0f9guf3wkrus3d2zh7az", "0370233a2e71eec413c97bd6f5110739d754a868ddc60335dd5a3722d4ae25a573"),
                    "change1" to Address("m/84'/1'/0'/1/1", "tb1qxyf9wcu3teks5rj3n0cfu29m0jg2gkmnl9xud7", "022f822a63f44ed37a5d04926da0c2704a5c2917c36cfda83d4c21c9d487e31db6"),
                ),
            ),
        ),
    )

    fun wallet(id: String): Wallet = wallets.single { it.id == id }

    val cases: List<Case> = listOf(
        Case(
            "kat-01", "K3", "sign",
            "cHNidP8BAFICAAAAAaCLmlKFhqgDp+tqClc7vwiGRkR2OP3+lUuAaOXstJL6AQAAAAD+////AfbkAQAAAAAAFgAUkRJp3i/WYFN2" +
                "UrwRHGuSYXrxH6UBwgEATwEENYfPAwhaGFuAAAAAegcv8Y8u7ZQwLyPQITDT/I3Ml1EZYPSqUXmOCabUkgACx0Xkw1PcfEpqFCdc" +
                "WkRtbZkR/lQtPLw7YrNXAykHdu4Qo3nfqVQAAIABAACAAAAAgAABAHECAAAAARd4GfVG7CR9R1gUiuJrZ3//S8wOiEMssyhIginG" +
                "a9nsAAAAAAD9////Agw1AAAAAAAAFgAUzOLP446dE9pKrgLmd0jXyKc77BxI6AEAAAAAABYAFJJRE8p/6wF1yDFGNLRufktZS/we" +
                "sK0BAAEBH0joAQAAAAAAFgAUklETyn/rAXXIMUY0tG5+S1lL/B4BAwQBAAAAIgYDZTwi288hh/OPhoDs+1klfvljgNxyMOyTLz/N" +
                "eKFkRk0Yo3nfqVQAAIABAACAAAAAgAAAAAAAAAAAAAA=",
            "cHNidP8BAFICAAAAAaCLmlKFhqgDp+tqClc7vwiGRkR2OP3+lUuAaOXstJL6AQAAAAD+////AfbkAQAAAAAAFgAUkRJp3i/WYFN2" +
                "UrwRHGuSYXrxH6UBwgEATwEENYfPAwhaGFuAAAAAegcv8Y8u7ZQwLyPQITDT/I3Ml1EZYPSqUXmOCabUkgACx0Xkw1PcfEpqFCdc" +
                "WkRtbZkR/lQtPLw7YrNXAykHdu4Qo3nfqVQAAIABAACAAAAAgAABAHECAAAAARd4GfVG7CR9R1gUiuJrZ3//S8wOiEMssyhIginG" +
                "a9nsAAAAAAD9////Agw1AAAAAAAAFgAUzOLP446dE9pKrgLmd0jXyKc77BxI6AEAAAAAABYAFJJRE8p/6wF1yDFGNLRufktZS/we" +
                "sK0BAAEBH0joAQAAAAAAFgAUklETyn/rAXXIMUY0tG5+S1lL/B4iAgNlPCLbzyGH84+GgOz7WSV++WOA3HIw7JMvP814oWRGTUgw" +
                "RQIhANYkSTjGpEWAoefwR4DPdvNz//+EnAoySpzYU1eqCCtTAiBk0fCTOV1R0Lj8WC0ewtqzB2n4zqmqwq0rvBquobuBsAEBAwQB" +
                "AAAAIgYDZTwi288hh/OPhoDs+1klfvljgNxyMOyTLz/NeKFkRk0Yo3nfqVQAAIABAACAAAAAgAAAAAAAAAAAAAA=",
        ),
        Case(
            "kat-02", "K3", "sign",
            "cHNidP8BAJoCAAAAAtEVe4MCNG5atk4tqO3TzRf6/CdHGSdDI6UhtDxKe8ebAAAAAAD9////p3MK4vldjNgC/gs/kMtYKyV4azDY" +
                "bcntmqDrwO/D2QgBAAAAAP3///8CoIYBAAAAAAAWABTPtl7QEOI6liceJK9pyumChtUdyDqsAAAAAAAAFgAUaynbbjTAmed2kl8z" +
                "Cz3gF5Tu+9kCwgEATwEENYfPAwhaGFuAAAAAegcv8Y8u7ZQwLyPQITDT/I3Ml1EZYPSqUXmOCabUkgACx0Xkw1PcfEpqFCdcWkRt" +
                "bZkR/lQtPLw7YrNXAykHdu4Qo3nfqVQAAIABAACAAAAAgAABAHECAAAAAfwjtE/4Foagmofg2mWnZtc+NTRmvi0OD6LXzlHKqgps" +
                "AAAAAAD9////AiBIAQAAAAAAFgAUhJ4bp8fn5DJUmtcj6nX/vGjtKAMLNQAAAAAAABYAFCItb+COUlgbum2NPM5iVWabp6sbsK0B" +
                "AAEBHyBIAQAAAAAAFgAUhJ4bp8fn5DJUmtcj6nX/vGjtKAMBAwQBAAAAIgYDi7bgoEZIc3DMfnJ8kNkwvT0e0B9qC/R4hgtJn6AJ" +
                "Q8gYo3nfqVQAAIABAACAAAAAgAAAAAABAAAAAAEAcQIAAAAB2wWKNqVv0AIDXfYfi59QwyO3gM/ijndgywcs/KvCKXMAAAAAAP3/" +
                "//8CDDUAAAAAAAAWABTxNfF58+6nzlXHnJuUv0nECjx5fTzwAAAAAAAAFgAUrK47ojmVdAsnglYekqOJi6w+Qi2wrQEAAQEfPPAA" +
                "AAAAAAAWABSsrjuiOZV0CyeCVh6So4mLrD5CLQEDBAEAAAAiBgNwIzouce7EE8l71vURBznXVKho3cYDNd1aNyLUriWlcxijed+p" +
                "VAAAgAEAAIAAAACAAQAAAAAAAAAAACICAvzWkraxSU/EpobihxxjnoFR66A8Tt52+euo/vzN0RNUGKN536lUAACAAQAAgAAAAIAB" +
                "AAAAAgAAAAA=",
            "cHNidP8BAJoCAAAAAtEVe4MCNG5atk4tqO3TzRf6/CdHGSdDI6UhtDxKe8ebAAAAAAD9////p3MK4vldjNgC/gs/kMtYKyV4azDY" +
                "bcntmqDrwO/D2QgBAAAAAP3///8CoIYBAAAAAAAWABTPtl7QEOI6liceJK9pyumChtUdyDqsAAAAAAAAFgAUaynbbjTAmed2kl8z" +
                "Cz3gF5Tu+9kCwgEATwEENYfPAwhaGFuAAAAAegcv8Y8u7ZQwLyPQITDT/I3Ml1EZYPSqUXmOCabUkgACx0Xkw1PcfEpqFCdcWkRt" +
                "bZkR/lQtPLw7YrNXAykHdu4Qo3nfqVQAAIABAACAAAAAgAABAHECAAAAAfwjtE/4Foagmofg2mWnZtc+NTRmvi0OD6LXzlHKqgps" +
                "AAAAAAD9////AiBIAQAAAAAAFgAUhJ4bp8fn5DJUmtcj6nX/vGjtKAMLNQAAAAAAABYAFCItb+COUlgbum2NPM5iVWabp6sbsK0B" +
                "AAEBHyBIAQAAAAAAFgAUhJ4bp8fn5DJUmtcj6nX/vGjtKAMiAgOLtuCgRkhzcMx+cnyQ2TC9PR7QH2oL9HiGC0mfoAlDyEgwRQIh" +
                "ALGx/ahrq95vUdJIrodNCJw6zEK3annNzRo4LPvHi4u0AiBx8jWceIQ1NXRHz6V/WTO4mvTuPKc2n787aXZqq/Sg3QEBAwQBAAAA" +
                "IgYDi7bgoEZIc3DMfnJ8kNkwvT0e0B9qC/R4hgtJn6AJQ8gYo3nfqVQAAIABAACAAAAAgAAAAAABAAAAAAEAcQIAAAAB2wWKNqVv" +
                "0AIDXfYfi59QwyO3gM/ijndgywcs/KvCKXMAAAAAAP3///8CDDUAAAAAAAAWABTxNfF58+6nzlXHnJuUv0nECjx5fTzwAAAAAAAA" +
                "FgAUrK47ojmVdAsnglYekqOJi6w+Qi2wrQEAAQEfPPAAAAAAAAAWABSsrjuiOZV0CyeCVh6So4mLrD5CLSICA3AjOi5x7sQTyXvW" +
                "9REHOddUqGjdxgM13Vo3ItSuJaVzRzBEAiAKHCILzaeuOfZWLXuTLgFp65HybUNiDrMOr5oMMeWuyQIgQ18BcDwKLHhMunW53GsV" +
                "qm4u19foYdvA+ueTUIUFUfsBAQMEAQAAACIGA3AjOi5x7sQTyXvW9REHOddUqGjdxgM13Vo3ItSuJaVzGKN536lUAACAAQAAgAAA" +
                "AIABAAAAAAAAAAAAIgIC/NaStrFJT8SmhuKHHGOegVHroDxO3nb566j+/M3RE1QYo3nfqVQAAIABAACAAAAAgAEAAAACAAAAAA==",
        ),
        Case(
            "kat-03", "K3", "sign-anyway",
            "cHNidP8BAMMCAAAAA5kcNZEAk6DRClSznIS4wRoTaM1SqvpkLvi1sAOLW944AAAAAAD9////EgR2TmB40JDWdvsNmzFDgt3XeU/j" +
                "2+jZCn3/tuL+WMwBAAAAAP3///9bo09/CYaR3s8Zsfx6LV217aZGmNR2WO8xtf4ydsf3GQAAAAAA/f///wIwVwUAAAAAABYAFEUN" +
                "14kTNeDPbuEufy7qBadi4M1dEi4BAAAAAAAWABTVtPd79wUtpvf1DN0M9+rMGtsugAPCAQBPAQQ1h88DCFoYW4AAAAB6By/xjy7t" +
                "lDAvI9AhMNP8jcyXURlg9KpReY4JptSSAALHReTDU9x8SmoUJ1xaRG1tmRH+VC08vDtis1cDKQd27hCjed+pVAAAgAEAAIAAAACA" +
                "AAEBH3CCAwAAAAAAFgAUUKi1YG4dsQByO3HKbrmqAmgRFJoBAwQBAAAAIgYDJHwidLlk5tudmyfgFTIpgwBef01EgCs+C5vilL5U" +
                "NAAYo3nfqVQAAIABAACAAAAAgAAAAAACAAAAAAEBH864AAAAAAAAFgAUlaV0gPk20mKV4sdRpNhFJj/xyf0BAwQBAAAAIgYCiNyS" +
                "911Xuh2FR9dnSiScrJM3ERYTIDphIpzOmI6Q6D8Yo3nfqVQAAIABAACAAAAAgAAAAAADAAAAAAEBH8BRAgAAAAAAFgAUMRJXY5Fe" +
                "bQoOUZvwnii7fJCkW3MBAwQBAAAAIgYCL4IqY/RO03pdBJJtoMJwSlwpF8Ns/ag9TCHJ1IfjHbYYo3nfqVQAAIABAACAAAAAgAEA" +
                "AAABAAAAAAAiAgIrwU/YMU4mf25JflmDtvjHXEhFrU/TfkxKWa6X6qn4mBijed+pVAAAgAEAAIAAAACAAQAAAAMAAAAA",
            "cHNidP8BAMMCAAAAA5kcNZEAk6DRClSznIS4wRoTaM1SqvpkLvi1sAOLW944AAAAAAD9////EgR2TmB40JDWdvsNmzFDgt3XeU/j" +
                "2+jZCn3/tuL+WMwBAAAAAP3///9bo09/CYaR3s8Zsfx6LV217aZGmNR2WO8xtf4ydsf3GQAAAAAA/f///wIwVwUAAAAAABYAFEUN" +
                "14kTNeDPbuEufy7qBadi4M1dEi4BAAAAAAAWABTVtPd79wUtpvf1DN0M9+rMGtsugAPCAQBPAQQ1h88DCFoYW4AAAAB6By/xjy7t" +
                "lDAvI9AhMNP8jcyXURlg9KpReY4JptSSAALHReTDU9x8SmoUJ1xaRG1tmRH+VC08vDtis1cDKQd27hCjed+pVAAAgAEAAIAAAACA" +
                "AAEBH3CCAwAAAAAAFgAUUKi1YG4dsQByO3HKbrmqAmgRFJoiAgMkfCJ0uWTm252bJ+AVMimDAF5/TUSAKz4Lm+KUvlQ0AEcwRAIg" +
                "OMnlBJ0eXL9PIXk26cKE+3e9UgRw7kqigHyQ/PtlrooCIHbmHAXD27Zim5rZEeIfSCNJTQEtxNveplelS4ZBA2eZAQEDBAEAAAAi" +
                "BgMkfCJ0uWTm252bJ+AVMimDAF5/TUSAKz4Lm+KUvlQ0ABijed+pVAAAgAEAAIAAAACAAAAAAAIAAAAAAQEfzrgAAAAAAAAWABSV" +
                "pXSA+TbSYpXix1Gk2EUmP/HJ/SICAojckvddV7odhUfXZ0oknKyTNxEWEyA6YSKczpiOkOg/SDBFAiEAzUmpj4AzWoL7UhwI4pRT" +
                "Aj5NzYJx8f9F5RqxXv/cqIsCID7Y+7H3+RlSbmddk3Xi/BK2ITfieXsamWnMRzRzAg3XAQEDBAEAAAAiBgKI3JL3XVe6HYVH12dK" +
                "JJyskzcRFhMgOmEinM6YjpDoPxijed+pVAAAgAEAAIAAAACAAAAAAAMAAAAAAQEfwFECAAAAAAAWABQxEldjkV5tCg5Rm/CeKLt8" +
                "kKRbcyICAi+CKmP0TtN6XQSSbaDCcEpcKRfDbP2oPUwhydSH4x22RzBEAiA6x5FfPNeXxlJlDoG9h61sYm/ZBigSaadG0VJeJgDV" +
                "zQIgbeq3aVCRyvX89f5+f50m15f4dv6ypJRloN4Kro4asicBAQMEAQAAACIGAi+CKmP0TtN6XQSSbaDCcEpcKRfDbP2oPUwhydSH" +
                "4x22GKN536lUAACAAQAAgAAAAIABAAAAAQAAAAAAIgICK8FP2DFOJn9uSX5Zg7b4x1xIRa1P035MSlmul+qp+JgYo3nfqVQAAIAB" +
                "AACAAAAAgAEAAAADAAAAAA==",
        ),
        Case(
            "kat-04", "K3", "sign-anyway",
            "cHNidP8BAMMCAAAAA5kcNZEAk6DRClSznIS4wRoTaM1SqvpkLvi1sAOLW944AAAAAAD9////EgR2TmB40JDWdvsNmzFDgt3XeU/j" +
                "2+jZCn3/tuL+WMwBAAAAAP3///9bo09/CYaR3s8Zsfx6LV217aZGmNR2WO8xtf4ydsf3GQAAAAAA/f///wIwVwUAAAAAABYAFEUN" +
                "14kTNeDPbuEufy7qBadi4M1dViYBAAAAAAAWABTVtPd79wUtpvf1DN0M9+rMGtsugAPCAQBPAQQ1h88DCFoYW4AAAAB6By/xjy7t" +
                "lDAvI9AhMNP8jcyXURlg9KpReY4JptSSAALHReTDU9x8SmoUJ1xaRG1tmRH+VC08vDtis1cDKQd27hCjed+pVAAAgAEAAIAAAACA" +
                "AAEBH3CCAwAAAAAAFgAUUKi1YG4dsQByO3HKbrmqAmgRFJoBAwQBAAAAIgYDJHwidLlk5tudmyfgFTIpgwBef01EgCs+C5vilL5U" +
                "NAAYo3nfqVQAAIABAACAAAAAgAAAAAACAAAAAAEBH864AAAAAAAAFgAUlaV0gPk20mKV4sdRpNhFJj/xyf0BAwQBAAAAIgYCiNyS" +
                "911Xuh2FR9dnSiScrJM3ERYTIDphIpzOmI6Q6D8Yo3nfqVQAAIABAACAAAAAgAAAAAADAAAAAAEBH8BRAgAAAAAAFgAUMRJXY5Fe" +
                "bQoOUZvwnii7fJCkW3MBAwQBAAAAIgYCL4IqY/RO03pdBJJtoMJwSlwpF8Ns/ag9TCHJ1IfjHbYYo3nfqVQAAIABAACAAAAAgAEA" +
                "AAABAAAAAAAiAgIrwU/YMU4mf25JflmDtvjHXEhFrU/TfkxKWa6X6qn4mBijed+pVAAAgAEAAIAAAACAAQAAAAMAAAAA",
            "cHNidP8BAMMCAAAAA5kcNZEAk6DRClSznIS4wRoTaM1SqvpkLvi1sAOLW944AAAAAAD9////EgR2TmB40JDWdvsNmzFDgt3XeU/j" +
                "2+jZCn3/tuL+WMwBAAAAAP3///9bo09/CYaR3s8Zsfx6LV217aZGmNR2WO8xtf4ydsf3GQAAAAAA/f///wIwVwUAAAAAABYAFEUN" +
                "14kTNeDPbuEufy7qBadi4M1dViYBAAAAAAAWABTVtPd79wUtpvf1DN0M9+rMGtsugAPCAQBPAQQ1h88DCFoYW4AAAAB6By/xjy7t" +
                "lDAvI9AhMNP8jcyXURlg9KpReY4JptSSAALHReTDU9x8SmoUJ1xaRG1tmRH+VC08vDtis1cDKQd27hCjed+pVAAAgAEAAIAAAACA" +
                "AAEBH3CCAwAAAAAAFgAUUKi1YG4dsQByO3HKbrmqAmgRFJoiAgMkfCJ0uWTm252bJ+AVMimDAF5/TUSAKz4Lm+KUvlQ0AEgwRQIh" +
                "AKxTAz7GFKEBpaWwVcSWogHhIXkKXAsYzj7s3WmXymo/AiBsnLWggZJjMoZbAi8vQApU90Mol2ub6dyKSfr4CbgDUgEBAwQBAAAA" +
                "IgYDJHwidLlk5tudmyfgFTIpgwBef01EgCs+C5vilL5UNAAYo3nfqVQAAIABAACAAAAAgAAAAAACAAAAAAEBH864AAAAAAAAFgAU" +
                "laV0gPk20mKV4sdRpNhFJj/xyf0iAgKI3JL3XVe6HYVH12dKJJyskzcRFhMgOmEinM6YjpDoP0gwRQIhAMFs7Z3leRC5d291bU2x" +
                "/zeLmnEkbeQj/anWiwNmSl5xAiASntwZh91YctiFMobRgw0nIiWmfL/PD3UCVqpqLJDAYwEBAwQBAAAAIgYCiNyS911Xuh2FR9dn" +
                "SiScrJM3ERYTIDphIpzOmI6Q6D8Yo3nfqVQAAIABAACAAAAAgAAAAAADAAAAAAEBH8BRAgAAAAAAFgAUMRJXY5FebQoOUZvwnii7" +
                "fJCkW3MiAgIvgipj9E7Tel0Ekm2gwnBKXCkXw2z9qD1MIcnUh+MdtkgwRQIhAJLzVh5kGcgojLXA+qCeB2W9n8e5z6YdD7K92kgI" +
                "zJWSAiBTkkRemcPJ3F3iT2PeJsC0q8Uit8saqgMI/2yyipGX9wEBAwQBAAAAIgYCL4IqY/RO03pdBJJtoMJwSlwpF8Ns/ag9TCHJ" +
                "1IfjHbYYo3nfqVQAAIABAACAAAAAgAEAAAABAAAAAAAiAgIrwU/YMU4mf25JflmDtvjHXEhFrU/TfkxKWa6X6qn4mBijed+pVAAA" +
                "gAEAAIAAAACAAQAAAAMAAAAA",
        ),
        Case(
            "kat-05", "K3", "refuse",
            "cHNidP8BAMMCAAAAA5kcNZEAk6DRClSznIS4wRoTaM1SqvpkLvi1sAOLW944AAAAAAD9////EgR2TmB40JDWdvsNmzFDgt3XeU/j" +
                "2+jZCn3/tuL+WMwBAAAAAP3///9bo09/CYaR3s8Zsfx6LV217aZGmNR2WO8xtf4ydsf3GQAAAAAA/f///wIwVwUAAAAAABYAFEUN" +
                "14kTNeDPbuEufy7qBadi4M1dQqMBAAAAAAAWABTVtPd79wUtpvf1DN0M9+rMGtsugAPCAQBPAQQ1h88DCFoYW4AAAAB6By/xjy7t" +
                "lDAvI9AhMNP8jcyXURlg9KpReY4JptSSAALHReTDU9x8SmoUJ1xaRG1tmRH+VC08vDtis1cDKQd27hCjed+pVAAAgAEAAIAAAACA" +
                "AAEBH6D3AwAAAAAAFgAUUKi1YG4dsQByO3HKbrmqAmgRFJoBAwQBAAAAIgYDJHwidLlk5tudmyfgFTIpgwBef01EgCs+C5vilL5U" +
                "NAAYo3nfqVQAAIABAACAAAAAgAAAAAACAAAAAAEBH864AAAAAAAAFgAUlaV0gPk20mKV4sdRpNhFJj/xyf0BAwQBAAAAIgYCiNyS" +
                "911Xuh2FR9dnSiScrJM3ERYTIDphIpzOmI6Q6D8Yo3nfqVQAAIABAACAAAAAgAAAAAADAAAAAAEBH8BRAgAAAAAAFgAUMRJXY5Fe" +
                "bQoOUZvwnii7fJCkW3MBAwQBAAAAIgYCL4IqY/RO03pdBJJtoMJwSlwpF8Ns/ag9TCHJ1IfjHbYYo3nfqVQAAIABAACAAAAAgAEA" +
                "AAABAAAAAAAiAgIrwU/YMU4mf25JflmDtvjHXEhFrU/TfkxKWa6X6qn4mBijed+pVAAAgAEAAIAAAACAAQAAAAMAAAAA",
            null,
        ),
        Case(
            "kat-06", "K1", "sign",
            "cHNidP8BAHECAAAAAdsUDYv6+bs9WJ68wdTE3q/cicuMdAZyKGbHrbph1a51AQAAAAD9////AnARAQAAAAAAFgAURnX2hWtKMgNN" +
                "9xKDUZGBiNnaWSWjdAAAAAAAABYAFC80qhzwClOwVaKRoDp9RfCmmItSBMIBAE8BBDWHzwMO9LGvgAAAADyMIDfuTBYh2g00jbUR" +
                "Y3CaYi0NKDjd5thBnFH2MBxiA7iOD74/ZGM37ZO8DA87hD/PfSWJ5eyIR1TmQCAnqJC0EHPF2gpUAACAAQAAgAAAAIAAAQBxAgAA" +
                "AAEpuARN7M26Lx4NpTYE+9yWmky1IaFXQOwU61zQMnu+TAAAAAAA/f///wIMNQAAAAAAABYAFOqz7V9QALB+DTVO1zx+LxAWW5oU" +
                "oIYBAAAAAAAWABTQxKPvCemXtumeOX5Rj+PkGhGMobCtAQABAR+ghgEAAAAAABYAFNDEo+8J6Ze26Z45flGP4+QaEYyhAQMEAQAA" +
                "ACIGAuerJTe11J6XAwmq4G6eSfNs4cn+u9ROyODRzKC0+cMZGHPF2gpUAACAAQAAgAAAAIAAAAAAAAAAAAAAIgIDXUnszVTQCZ5D" +
                "Z2J3x6bUYl1hHaiKXfSb+VF6d5Gnd6UYc8XaClQAAIABAACAAAAAgAEAAAAAAAAAAA==",
            "cHNidP8BAHECAAAAAdsUDYv6+bs9WJ68wdTE3q/cicuMdAZyKGbHrbph1a51AQAAAAD9////AnARAQAAAAAAFgAURnX2hWtKMgNN" +
                "9xKDUZGBiNnaWSWjdAAAAAAAABYAFC80qhzwClOwVaKRoDp9RfCmmItSBMIBAE8BBDWHzwMO9LGvgAAAADyMIDfuTBYh2g00jbUR" +
                "Y3CaYi0NKDjd5thBnFH2MBxiA7iOD74/ZGM37ZO8DA87hD/PfSWJ5eyIR1TmQCAnqJC0EHPF2gpUAACAAQAAgAAAAIAAAQBxAgAA" +
                "AAEpuARN7M26Lx4NpTYE+9yWmky1IaFXQOwU61zQMnu+TAAAAAAA/f///wIMNQAAAAAAABYAFOqz7V9QALB+DTVO1zx+LxAWW5oU" +
                "oIYBAAAAAAAWABTQxKPvCemXtumeOX5Rj+PkGhGMobCtAQABAR+ghgEAAAAAABYAFNDEo+8J6Ze26Z45flGP4+QaEYyhIgIC56sl" +
                "N7XUnpcDCargbp5J82zhyf671E7I4NHMoLT5wxlIMEUCIQDln+H+aFJp8AAfFNDdd1DWUbFgZYSQosJAjUZJ40fyOgIgXAXqjN9b" +
                "GZ6UGf8LlaTHt8ZcmvzyfSFVR6LvvoRP7z0BAQMEAQAAACIGAuerJTe11J6XAwmq4G6eSfNs4cn+u9ROyODRzKC0+cMZGHPF2gpU" +
                "AACAAQAAgAAAAIAAAAAAAAAAAAAAIgIDXUnszVTQCZ5DZ2J3x6bUYl1hHaiKXfSb+VF6d5Gnd6UYc8XaClQAAIABAACAAAAAgAEA" +
                "AAAAAAAAAA==",
        ),
        Case(
            "kat-07", "K2", "sign",
            "cHNidP8BAHECAAAAAaitbKRbXY+NwFDJWWp1Dg8ywyOv3pVpgXtmdj7KssSNAAAAAAD9////AiBOAAAAAAAAFgAUcWGYnKWnaIES" +
                "5o+gSTagdxEnE9gYdAAAAAAAABYAFCvugkx7GStkQT6zXk26idXGfU0pBcIBAE8BBDWHzwMHB0v/gAAAABqLgbilRl2eUhUMyMvD" +
                "kNJp5aPnEPYZ0aMnMLjVj5VqAuPocNeTb3Lu53N/IAR+nklO6ACKACyjTCCoL+gbCaz0EOXd1lRUAACAAQAAgAAAAIAAAQEfUMMA" +
                "AAAAAAAWABTpqZjB7yahn3bTSiDtEN2U1KRDIQEDBAEAAAAiBgKkwCQLeT4grcBQKmt7o4q0syFGFT1EniOxzM0Ta+Joqxjl3dZU" +
                "VAAAgAEAAIAAAACAAQAAAAAAAAAAACICA0geQV91CjHzuEJmckkX0KDG4pPSM0u3Ouot9FMHXBf0GOXd1lRUAACAAQAAgAAAAIAB" +
                "AAAAAQAAAAA=",
            "cHNidP8BAHECAAAAAaitbKRbXY+NwFDJWWp1Dg8ywyOv3pVpgXtmdj7KssSNAAAAAAD9////AiBOAAAAAAAAFgAUcWGYnKWnaIES" +
                "5o+gSTagdxEnE9gYdAAAAAAAABYAFCvugkx7GStkQT6zXk26idXGfU0pBcIBAE8BBDWHzwMHB0v/gAAAABqLgbilRl2eUhUMyMvD" +
                "kNJp5aPnEPYZ0aMnMLjVj5VqAuPocNeTb3Lu53N/IAR+nklO6ACKACyjTCCoL+gbCaz0EOXd1lRUAACAAQAAgAAAAIAAAQEfUMMA" +
                "AAAAAAAWABTpqZjB7yahn3bTSiDtEN2U1KRDISICAqTAJAt5PiCtwFAqa3ujirSzIUYVPUSeI7HMzRNr4mirSDBFAiEAplmYZJV4" +
                "g67KGhXSkt8lf4xWZYg8se9QUUm2C2zFTbQCIE7i/GJV/pmrXuuqTg8ZUYv/Dib3oXuI3VH/ndgAZDjjAQEDBAEAAAAiBgKkwCQL" +
                "eT4grcBQKmt7o4q0syFGFT1EniOxzM0Ta+Joqxjl3dZUVAAAgAEAAIAAAACAAQAAAAAAAAAAACICA0geQV91CjHzuEJmckkX0KDG" +
                "4pPSM0u3Ouot9FMHXBf0GOXd1lRUAACAAQAAgAAAAIABAAAAAQAAAAA=",
        ),
    )

    fun case(id: String): Case = cases.single { it.id == id }
}
