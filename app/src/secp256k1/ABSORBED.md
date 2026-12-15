# Absorbed secp256k1-kmp

- Upstream project: ACINQ `secp256k1-kmp` (`https://github.com/ACINQ/secp256k1-kmp`).
- Upstream licence: Apache License, Version 2.0 (copyright ACINQ SAS and the libsecp256k1 contributors; full text in `LICENSE-APACHE-2.0.txt`). The upstream repository has no separate `NOTICE` file.
- Starting tag: `v0.26.0`, commit `9f6c8564828e9e6df560bf874ed70fe0bd2c6dc2`.
- Package renamed from `fr.acinq.secp256k1` to `io.github.yojen7.permafrost.secp256k1`, with JNI exports and exception class lookups renamed to match.
- `libsecp256k1/` is Bitcoin Core's `libsecp256k1` at commit `a0e2e23a71bf2aaae910f81cb2bd8aa0ae49d544` (MIT License, `LICENSE-MIT-libsecp256k1.txt`), kept unmodified (`libsecp256k1.tree`).

## File map

| Local path (relative to `app/`) | Upstream `v0.26.0` path | Upstream blob |
|---|---|---|
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1.kt` | `src/commonMain/kotlin/fr/acinq/secp256k1/Secp256k1.kt` | `8bb53f20c833` |
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/utils.kt` | `src/commonMain/kotlin/fr/acinq/secp256k1/utils.kt` | `db7ed5ad12e5` |
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1CFunctions.java` | `src/jvmMain/java/fr/acinq/secp256k1/Secp256k1CFunctions.java` | `49d6eaf36acd` |
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Context.kt` | `src/jvmMain/kotlin/fr/acinq/secp256k1/Secp256k1Context.kt` | `c1ed6ea9cff1` |
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Jni.kt` | `src/jvmMain/kotlin/fr/acinq/secp256k1/Secp256k1Jni.kt` | `b9670c0195fe` |
| `src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Jvm.kt` | `src/jvmMain/kotlin/fr/acinq/secp256k1/Secp256k1Jvm.kt` | `09600e3e06b2` |
| `src/secp256k1/jni/io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.c` | `jni/c/src/fr_acinq_secp256k1_Secp256k1CFunctions.c` | `c75a417e0f5f` |
| `src/secp256k1/jni/io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.h` | `jni/c/headers/java/fr_acinq_secp256k1_Secp256k1CFunctions.h` | `79ff89912224` |
| `src/test/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Test.kt` | `tests/src/commonTest/kotlin/fr/acinq/secp256k1/Secp256k1Test.kt` | `3a8dba2e2f5d` |
