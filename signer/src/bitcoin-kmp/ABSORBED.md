# Absorbed bitcoin-kmp

- **Upstream:** ACINQ `bitcoin-kmp`, tag `v0.34.1`, commit `ccbe6d3a6aa8909641c8a5dad3ddf0d93c7a112f`, absorbed 2026-12-14.
- **Licence:** Apache License 2.0, copyright ACINQ SAS; the text is `LICENSE-APACHE-2.0.txt` at the root. Upstream has no NOTICE file.
- **Taken:** `src/commonMain` (here `commonMain/kotlin`), part of `src/commonTest` and `src/jvmTest` (here `../test/java/io/github/yojen7/permafrost/btc`, and the helpers the app's tests share in `../sharedTest/java/io/github/yojen7/permafrost/btc`), and the test vectors below.
- **Changed:** packages renamed from `fr.acinq.bitcoin` to `io.github.yojen7.permafrost.btc`; pruned to what the app uses, which signs P2WPKH only (the commits since the absorb list what went); keys wiped and parsing made stricter. Each changed source has one "Modified for Permafrost" line.
- **Test vectors**, under `commonTest/resources`: upstream's bytes, except `bip39/vectors.json`, cut to its English vectors. `BitcoinKmpTreeTest` checks that these are all the files there, with these hashes.

| File | SHA-256 |
|---|---|
| `bip39/vectors.json` | `07d002b835ec2f802efc9764e2995fac983a72aa5f9f51677e0420dc1d0745d4` |
| `data/base58_encode_decode.json` | `20d51011f49339714c28b9244cc5238f4c78bb9206dc8fc61500aed6fc2682ca` |
| `data/base58_keys_valid.json` | `414ee73f4e4b0f7d1034a0420398f43e3554331dca35fa97cbbe312119e2dbe5` |
| `data/key_io_invalid.json` | `c3ca74ddad7c01faaca7c26063537feb73ff2be03eb7fc83a42a655d2979261d` |
| `data/key_io_valid.json` | `90bd1d35d12763e0d00c5400b2c9fe551e532a821e1e466c20cad3aced70a7fe` |
| `data/script_tests.json` | `0def8bff5707e3e4aa2c248bff05c98d803989d49825b67e2295b6be86dd0dde` |
| `data/tx_invalid.json` | `d41297c00a4bf2c6657c097c049a5c8d891667f8d7a66403b1b49f4ab1cbb10d` |
| `data/tx_valid.json` | `0abeb1a6e4b942e4e43ef8d49b7356c1f6204bcb14163f24153f4d0ec5418011` |
