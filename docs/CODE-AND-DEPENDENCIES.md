# Code and dependencies

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/` or another top-level folder.

## Size

Measured at commit `9ded1fbd` (2026-12-16) from `git archive 9ded1fbd`. Lines are lines of source,
including comments and blank lines (newline count per tracked file, equivalent to
`git ls-files … | xargs cat | wc -l`; `.kt` and `.java` files for unit tests, `.c` and `.h` lines
for `libsecp256k1`).

| Part | Files | Lines | Built into the APK |
|---|---:|---:|---|
| The app (`app/src/main/java`) | 178 | 22,853 | yes |
| of which QR: the reader, the UR code and ZXing's encoder and decoder, trimmed (`core/qr/`) | 50 | 7,711 | yes |
| The app's resources (`app/src/main/res`, XML) | 86 | 2,642 | yes |
| The Bitcoin layer, absorbed bitcoin-kmp (`app/src/bitcoin-kmp/commonMain`) | 30 | 6,372 | yes |
| The JNI wrapper (`app/src/secp256k1/java`) | 6 | 710 | yes |
| The JNI glue, C (`app/src/secp256k1/jni`) | 2 | 659 | yes, as native code |
| libsecp256k1, unmodified (`app/src/secp256k1/libsecp256k1`) | 189 | 66,572 (C and headers) | the modules the app uses, as native code |
| Unit tests (`app/src/test`, `app/src/testRelease`) | 216 | 33,447 | no |

R8 shrinks the release build, removing every class that nothing reaches. At commit `9ded1fbd`
(`a private run folder/out/Permafrost-0.1.0-release.apk`), the release APK is 1,866,082 bytes,
with one dex file (`classes.dex`, 566,036 bytes) and one native library,
`lib/arm64-v8a/libsecp256k1-jni.so` (1,273,352 bytes uncompressed, 1,224,348 bytes compressed;
build-id-masked SHA-256 `1bf7a3025d0fa386b0691a7443479febe167b315c3e070f9df5681c8d0764a15`,
`a private run folder/out/so-id.txt`).

**The structure:**
- **One Gradle module, `:app`.** It has four source sets that end up in the APK:
  - `main`;
  - `bitcoin-kmp`;
  - `secp256k1/java`;
  - the native code that `app/src/secp256k1/CMakeLists.txt` builds.
- **Two small source sets by build type.** `debug` adds an emulator device key, a debug banner and a
  screen gallery. `release` has only the StrongBox device key factory.
- **Tests:** `test` holds the JVM unit tests, and `testRelease` holds a test of the release build's
  device key.

[ARCHITECTURE.md](ARCHITECTURE.md) breaks the app down by layer.

## What runs in the APK

The release runtime classpath is one coordinate: `org.jetbrains.kotlin:kotlin-stdlib` 2.5.0
(`a private run folder/out/releaseRuntimeClasspath.txt`). Everything else in the APK is
source in this repository:
- the app's own code;
- the Bitcoin layer;
- the JNI wrapper;
- libsecp256k1;
- the trimmed ZXing and UR code.

The app is written against the Android platform alone, with no AndroidX, Compose or Material
library (`app/build.gradle.kts`, `dependencies`).

### How it got there

```mermaid
flowchart LR
  subgraph EARLY["Removed first"]
    E1["security-crypto, Tink, gson<br/>(MetroVault's storage)"]
    E2["ZXing core, zxing-android-embedded"]
    E3["bcur-kotlin"]
    E4["vaultovich (a fork of bitcoin-kmp)"]
  end
  subgraph S7["8267dcef → d501253d"]
    A["114 coordinates<br/>AndroidX, Compose, Material,<br/>listenablefuture, JSpecify, serialization"] --> B["11 coordinates"]
  end
  subgraph S8["→ e05314fd"]
    B --> C["7: kotlin-stdlib,<br/>4 kotlinx-coroutines, 2 bitcoin-kmp"]
  end
  subgraph S9["→ a4f1d3f3, 3cc87e40"]
    C --> D["1: kotlin-stdlib"]
  end
  EARLY --> A
```

| Step | Commit | Runtime coordinates after it | What went |
|---|---|---:|---|
| MetroVault's storage, QR and Bitcoin libraries replaced (2026-12-11 and 12) | before `8267dcef` | 114 | `security-crypto` with Tink and gson; ZXing and `zxing-android-embedded` (absorbed and trimmed); bcur-kotlin (absorbed and rewritten); vaultovich (replaced by bitcoin-kmp, with a few pieces carried in `domain/bitcoin/carried`) |
| The UI moved to plain Android Views | `d501253d` | 11 | All 98 `androidx.*` coordinates, Compose, Material, listenablefuture, JSpecify, kotlinx-serialization |
| secp256k1-kmp absorbed; annotations excluded | `e05314fd` | 7 | The three secp256k1-kmp coordinates, with their prebuilt native library; `org.jetbrains:annotations` |
| bitcoin-kmp vendored, then absorbed | `a4f1d3f3` | 5 | The two bitcoin-kmp coordinates |
| kotlinx.coroutines replaced by `core/run` | `3cc87e40` | 1 | The four coroutines coordinates |

The release check confirms the end state on every build (`build/permafrost/pf-release-check.sh` in
the audit record, sections 3 to 13):
- each removed library is absent from the classpath and from the dex, with a positive control
  beside each check;
- the release classpath is `kotlin-stdlib` alone.

<!-- PENDING: where the audit record is published (owner's decision); until then its paths are given as they are in the audit repository. -->

## Supply chain

### What the build downloads

The build compiles every line that touches a key from this repository. What it downloads is the
toolchain, and the one runtime library:

| What | Version | Named in |
|---|---|---|
| Gradle | 9.9.3, pinned by SHA-256 | `gradle/wrapper/gradle-wrapper.properties` (`distributionSha256Sum`) |
| JDK for the Gradle daemon | JetBrains, version 21 | `gradle/gradle-daemon-jvm.properties` |
| Android Gradle plugin, with D8 and R8 | 9.5.3 | `gradle/libs.versions.toml` |
| Kotlin compiler and Gradle plugin | 2.5.0 | `gradle/libs.versions.toml`, `build.gradle.kts` |
| Android SDK platform | 37 (minor level 1); minimum 35 | `app/build.gradle.kts` |
| NDK | 30.0.16248370 | `app/build.gradle.kts` |
| CMake and Ninja, from the SDK | 3.31.5 | `app/build.gradle.kts` |
| kotlin-stdlib, the one runtime library | 2.5.0 | `app/build.gradle.kts` |
| Tests only, not in the APK | junit 4.13.2, org.json 20260814 | `gradle/libs.versions.toml` |
| Settings plugin | foojay-resolver-convention 1.0.0 | `settings.gradle.kts` |

Downloads come from three places only (`settings.gradle.kts`):
- Google's Maven repository, limited to the `com.android`, `com.google` and `androidx` groups;
- Maven Central;
- the Gradle plugin portal.

### Every downloaded artifact is pinned

`gradle/verification-metadata.xml` pins 365 artifacts of 207 components:
- 353 by SHA-256 and a PGP signature, against 47 keys kept in `gradle/verification-keyring.keys`;
- 12 by SHA-256 alone, because they are unsigned upstream. All 12 are build-time only, for example
  bundletool and `javax.inject:1`.

The settings are strict:
- metadata and signature verification are on;
- key servers are off;
- no key is ignored, and no artifact is trusted without a check.

A build stops when an artifact's hash or signature doesn't match. The audit's tamper controls show
it: a changed jar, a changed signature and a changed pin, each on a warm and a cold cache, all
stopped the build ("Dependency verification failed"). The release check's section 15 checks these
settings on every build.

The Gradle distribution itself is pinned by SHA-256 in the wrapper's properties.

### What this split means

- **Positive:** every line that holds or uses a key is source you build: the app, the Bitcoin layer,
  the JNI wrapper and glue, and libsecp256k1.
- **Positive:** the APK contains one downloaded library, kotlin-stdlib, and it is pinned.
- **Positive:** no ACINQ binary is used, so trust in ACINQ's published artifacts and their signing
  key is not needed. The audit's dependency review found that key has no user ID in the keyring it
  used.
- **Negative:** the toolchain is downloaded, and can't realistically be built from source. That is
  the JDK, Gradle, the Android Gradle plugin with D8 and R8, the Kotlin compiler, the SDK and the
  NDK. Each is larger than everything else here put together.
  - Pinning fixes the bytes.
  - A reproduced build shows that two builders' tools behave the same.
  - Neither proves the tools honest.
- **Negative:** the JDK the Gradle daemon asks for is resolved by Gradle's toolchain mechanism. Its
  download is not covered by the dependency pins. Whether a given build downloads one depends on
  whether a matching JDK is already installed (**suspected**, not traced).
- **Negative:** the JVM unit tests build libsecp256k1 for the build machine with that machine's own
  C compiler (`cc`), on Linux only. That compiler doesn't touch the APK.

## The absorbed libraries

- **bitcoin-kmp** (ACINQ, Apache License 2.0), from tag `v0.34.1`, commit `ccbe6d3a`, absorbed on
  2026-12-14 (`app/src/bitcoin-kmp/ABSORBED.md`).
  - **Pruned:** MuSig2, block and proof-of-work code, the PSBT updater, finalizer, extractor,
    combiner and joiner, and every signing branch except P2WPKH were removed. The script
    interpreter, legacy and Taproot sighash and `ScriptTree` moved to the test source set, where
    Bitcoin Core's vectors still run.
  - **Hardened:** private keys and BIP-32 keys own their arrays and wipe them, and BIP-32
    derivation wipes every intermediate. The PSBT reader requires every value to be read in full,
    and checks key lengths, prefixes and sizes. `Crypto.sign` verifies the signature it makes.
  - **Mapped:** every file is listed with its upstream path, its status (unchanged, pruned or
    rewritten) and its upstream blob. `BitcoinKmpTreeTest` checks the map on every test run.
- **secp256k1-kmp** (ACINQ, Apache License 2.0), from tag `v0.26.0`, commit `9f6c8564`
  (`app/src/secp256k1/ABSORBED.md`).
  - **Trimmed:** 13 native functions are kept. The 20 others are removed, and their wrapper methods
    throw (`NativeReachabilityTest`).
  - **Hardened:** the C glue wipes every secret stack buffer on every return path, and adds
    `secp256k1_context_randomize` on the context it creates. Low-R grinding is done the way Bitcoin
    Core's `CKey::Sign` does it.
- **libsecp256k1** (MIT License) at commit `a0e2e23a`, the commit secp256k1-kmp 0.26.0 builds.
  - **Unmodified:** no file is changed, added or left out (`app/src/secp256k1/libsecp256k1.tree`,
    `Libsecp256k1TreeTest`).
  - **Pinned:** the native library the build makes is pinned by hash for each ABI
    (`app/src/secp256k1/libsecp256k1-jni.sha256`), with the linker's build ID masked, and the
    release check compares every APK's library with it.
- **ZXing** (Apache License 2.0), release 3.5.4: the QR encoder and decoder, trimmed, in
  `core/qr/zxing/`.
- **bcur-kotlin** (MIT License), release 1.1.0: the UR encoder and decoder, trimmed, made strict and
  rewritten, in `core/qr/ur/`.

`NOTICE` gives each library's licence and origin.

## Supply-chain risks that remain

- The phone's OS, which runs the app and holds the keystore.
- The build toolchain above.
- kotlin-stdlib, pinned but downloaded.
- Your own build machine, and your signing key.

[KNOWN-RISKS.md](KNOWN-RISKS.md) covers what to do about each.
