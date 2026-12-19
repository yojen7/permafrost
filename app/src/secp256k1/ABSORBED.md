# Absorbed secp256k1-kmp

- Upstream project: ACINQ `secp256k1-kmp` (`https://github.com/ACINQ/secp256k1-kmp`).
- Upstream licence: Apache License, Version 2.0 (copyright ACINQ SAS and the libsecp256k1 contributors; full text in `LICENSE-APACHE-2.0.txt`). The upstream repository has no separate `NOTICE` file.
- Starting tag: `v0.26.0`, commit `9f6c8564828e9e6df560bf874ed70fe0bd2c6dc2`.
- Taken: the Kotlin wrapper (`Secp256k1.kt` and `utils.kt` from `src/commonMain`; `Secp256k1CFunctions.java`, `Secp256k1Context.kt`, `Secp256k1Jni.kt` and `Secp256k1Jvm.kt` from `src/jvmMain`; the last is now `Secp256k1Jni`'s initializer), the JNI glue and its header from `jni/c`, and `Secp256k1Test.kt`.
- Package renamed from `fr.acinq.secp256k1` to `io.github.yojen7.permafrost.secp256k1`, with JNI exports and exception class lookups renamed to match; trimmed to the native functions the app reaches, and hardened (`docs/CODE-AND-DEPENDENCIES.md`).
- `libsecp256k1/` is Bitcoin Core's `libsecp256k1` at commit `a0e2e23a71bf2aaae910f81cb2bd8aa0ae49d544` (MIT License, `LICENSE-MIT-libsecp256k1.txt`), kept unmodified; files the build doesn't read are left out (`libsecp256k1.tree`).
