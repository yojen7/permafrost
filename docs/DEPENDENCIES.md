# Dependencies

What Permafrost is made of, where each part comes from, and how to check it. The counts are for
`v1.0.0-rc3`; lines are lines of source, comments and blank lines included.

## In the app: one library

| Library | Version | Why |
|---|---|---|
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.5.0 | Kotlin's own standard library, which compiled Kotlin calls |

That is the whole list. There is no AndroidX, Compose, Material or Google Play services, no
analytics, advertising or crash reporting, and no networking library. The screens are plain Android
Views. On 13 December 2026, before they were rewritten, the same list had more than 100 entries, 98
of them AndroidX.

A release build leaves out the code nothing reaches. The APK is 1.9 MB, with one code file and one
native library in it.

## Copied into this repository, and built from it

These were libraries once. Their source is here now, cut to what the app uses, so you can read it
and nobody can change it from outside.

| Part | From | What it does | Size | Changed |
|---|---|---|---|---|
| libsecp256k1 | [Bitcoin Core](https://github.com/bitcoin-core/secp256k1), commit `a0e2e23a` | Makes and verifies every signature | 59 C files, 33,131 lines, over half of them precomputed tables | No. A unit test compares each file with upstream's hash |
| JNI wrapper | [secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp) 0.26.0 | Calls libsecp256k1 from Kotlin: 13 functions | 8 files, 825 lines | Cut down; wipes each secret it copies |
| Bitcoin code | [bitcoin-kmp](https://github.com/ACINQ/bitcoin-kmp) 0.34.1 | PSBTs, transactions, scripts, keys, the BIP-39 words | 30 files, 4,116 lines | Cut down; stricter parsing; wipes keys |
| QR codes | [ZXing](https://github.com/zxing/zxing) 3.5.4 | Reads and draws QR codes | 37 files, 5,077 lines | Cut down |
| Animated QR codes | [bcur-kotlin](https://github.com/gorunjinian/bcur-kotlin) 1.1.0 | The UR format Sparrow uses | 8 files, 689 lines | Rewritten, stricter |

[NOTICE](../NOTICE) has each one's licence and exact commit. The two `ABSORBED.md` files, in
`signer/src/bitcoin-kmp/` and `signer/src/secp256k1/`, say what was taken and changed.

**The price of copying:** a fix made upstream doesn't arrive by itself. The maintainer has to see it
and bring it over.

## From Android

The app calls the platform for its views, the camera, the keystore and StrongBox, the screen-lock
prompt, SHA-256 and SHA-512, AES-GCM, the random generator, JSON and preferences. The signing module
calls no Android API.

## What the build downloads

None of this goes into the app, but it makes the app, so you trust it:

| What | Version |
|---|---|
| Gradle | 9.9.3 |
| Android Gradle plugin, with D8 and R8 | 9.5.3 |
| Kotlin compiler and plugin | 2.5.0 |
| Android SDK platform and build-tools | 37.1 and 36.0.0 |
| NDK, CMake | 30.0.16248370, 3.31.5 |
| JUnit (with Hamcrest) and org.json, for the unit tests only | 4.13.2, 20260814 |

- **Everything Gradle fetches is pinned.** `gradle/verification-metadata.xml` lists 362 files, each
  by SHA-256, and by PGP signature where upstream signs. Key servers are off and no file is exempt.
  One wrong byte stops the build.
- **So are the tools of a release build.** `app/toolchain-digests.sha256` pins the JDK, clang, lld,
  CMake, Ninja, apksigner, zipalign and `android.jar`. The native library the build makes is pinned
  too, in `signer/src/secp256k1/libsecp256k1-jni.sha256`.
- **Pinned isn't proven.** It fixes the bytes; it doesn't show that Google's, JetBrains' or Gradle's
  tools are honest. [Building twice and comparing](BUILD.md#comparing-two-builds) helps a little.

## Check it yourself

```bash
# The libraries in the app: kotlin-stdlib, and this repository's own :signer
./gradlew :app:dependencies --configuration releaseRuntimeClasspath

# The permissions, from the APK itself (aapt2 is in the SDK's build-tools)
aapt2 dump permissions app/build/outputs/apk/release/Permafrost-*-release.apk

# All the source that goes into the app but libsecp256k1: 25,628 lines
git ls-files app/src/main/java signer/src/main signer/src/bitcoin-kmp/commonMain \
  signer/src/secp256k1/java signer/src/secp256k1/jni | xargs cat | wc -l

# The pinned downloads: 362
grep -c '<artifact ' gradle/verification-metadata.xml
```
