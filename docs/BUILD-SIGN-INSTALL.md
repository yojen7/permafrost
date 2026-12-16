# Build from source, sign with your own key, install

Permafrost is meant to be cloned, built, signed with your own key, and installed by you. That is
part of its security chain:
- you can read what you build;
- no app store or central repository delivers the APK.

It also means that you take on the build machine, the toolchain downloads and the signing key.

## What comes from the repository, and what is downloaded

**Compiled from this repository by your build:**
- the app's own code (`app/src/main/java`);
- the Bitcoin layer, absorbed from ACINQ's bitcoin-kmp 0.34.1 (`app/src/bitcoin-kmp`);
- the JNI wrapper and its C glue, absorbed from ACINQ's secp256k1-kmp 0.26.0
  (`app/src/secp256k1/java`, `app/src/secp256k1/jni`);
- Bitcoin Core's libsecp256k1, unmodified, built by CMake (`app/src/secp256k1/libsecp256k1`).

No Bitcoin library is downloaded.

**Downloaded once:** the toolchain, and kotlin-stdlib. Every artifact is pinned by SHA-256 and,
where upstream signs it, by PGP signature, in `gradle/verification-metadata.xml`. The build stops if
one doesn't match. [CODE-AND-DEPENDENCIES.md](CODE-AND-DEPENDENCIES.md) lists each with its version,
and gives the positives and negatives of this split.

## Build

<!-- PENDING: the release tag name once tagged, and the exact Android build container image / full SDK package list (including build-tools) if published; rc1 offline runs recorded SDK_TAG=local and CACHE_TAG=local. -->

1. **Use a Linux machine.** The JVM unit tests build libsecp256k1 for the host with its C compiler,
   and the build is set up for Linux only. Install (matching `app/build.gradle.kts`,
   `gradle/gradle-daemon-jvm.properties` and `a private run folder/out/gradle.log`):
   - JDK 21 (JetBrains, for the Gradle daemon);
   - the Android SDK, with platform 37 (minor level 1; `compileSdk` 37.1, `targetSdk` 37, `minSdk` 35);
   - NDK `30.0.16248370` (Clang 21.0.0);
   - CMake `3.31.5` (and Ninja), from the SDK manager.

   The rc1 offline container builds (`--network=none`) ran with SDK volume tag
   `SDK_TAG=local` and Gradle cache volume tag `CACHE_TAG=local`
   (`a private run record`, `a private run record`).
2. **Clone the repository, check out the release tag, and verify the tag's signature.** Release tags
   and the release's `SHA256SUMS` file are signed with the maintainer's OpenPGP key.

   ```bash
   git tag -v <tag>
   ```

   <!-- PENDING: the maintainer's OpenPGP key fingerprint, and where to get the key, once the key exists. -->
3. **Make your own signing key,** once, with the JDK's `keytool`, and keep it offline, with a
   backup:

   ```bash
   keytool -genkeypair -keystore permafrost-release.jks -alias permafrost \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

   - **If you lose the key,** you can't install updates over your installed app.
   - **If the key leaks,** someone else can sign an APK that your phone would accept as an update.
4. **Tell the build where the key is.** Either:
   - copy `keystore.properties.example` to `keystore.properties` in the repository root and fill
     it in (it is git-ignored: don't commit it);
   - or set the environment variables `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
     `KEY_PASSWORD` (`app/build.gradle.kts`).
5. **Build, passing the source facts the About screen shows:**

   ```bash
   ./gradlew assembleRelease \
     -Ppermafrost.sourceCommit=$(git rev-parse HEAD) \
     -Ppermafrost.sourceCommitDate=$(TZ=UTC git log -1 --format=%cd --date=format-local:%Y-%m-%dT%H:%M:%SZ) \
     -Ppermafrost.sourceTree=$(test -z "$(git status --porcelain)" && echo clean || echo dirty)
   ```

   - **The build checks their formats:** a 40-character commit hash, a UTC date, and `clean` or
     `dirty` (`app/build.gradle.kts`).
   - **It uses the commit date, not the clock,** so two builds of one commit stay the same.
   - **Without them,** the About screen says "unknown".
6. **The output.** The release APK is:
   - shrunk by R8;
   - built for 64-bit ARM only (`arm64-v8a`);
   - English resources only;
   - without a dependency-info block.

   At commit `9ded1fbd`, `versionName` is `0.1.0` (`versionCode` `1`), the file is
   `Permafrost-0.1.0-release.apk`, and its size is 1,866,082 bytes (`a private run folder`,
   identical in size to `a private run folder`; the APK's SHA-256 under that run's throwaway
   container signing key is `849f4f9a5c4e9339f533f861f80aeb2021e0f3d1c9ddb807603b3a315ec3b392`).

## Check the signed APK

```bash
apksigner verify --print-certs app/build/outputs/apk/release/Permafrost-*-release.apk
sha256sum app/build/outputs/apk/release/Permafrost-*-release.apk
```

The certificate's SHA-256 must be yours. Note the APK's SHA-256.

## Install

1. On the phone, turn USB debugging on for the install, run `adb install` with the APK, then turn
   USB debugging off again.
2. Open Permafrost, then **Settings**, then **About**. It shows:
   - the version, the build type, the source commit, its date and the source tree;
   - the bitcoin-kmp and secp256k1-kmp versions the code was taken from;
   - the signing certificate's SHA-256;
   - the installed APK's SHA-256.

   They must match your build: the certificate as `apksigner` prints it, and the APK as `sha256sum`
   prints it (`core/util/BuildVerification.kt`, under `app/src/main/java/io/github/yojen7/permafrost/`).

## Reproducing the build

- **With and without the pins:** the audit built the release and debug APKs, and they came out
  byte-identical (the dependency-pinning entry in the audit record).
- **Native code:** the native library each build makes is pinned by hash, with the linker's build ID
  masked. The release check compares every APK's library with that pin.
- **Comparing two builders' APKs:** each builder signs with their own key, so compare with the
  signatures taken out. Copy one signature onto the other's unsigned APK with `apksigcopier`, or
  compare them with `diffoscope`.

<!-- PENDING: a reproduction of rc1 by a second builder on a second machine, with the run folder and hashes. -->

## Debug builds

`./gradlew assembleDebug` makes the app ID `io.github.yojen7.permafrost.debug`, with a "DEBUG BUILD"
banner:
- it also includes the x86_64 native library, for the emulator;
- on an emulator without StrongBox, its key isn't in StrongBox, and the banner says so;
- it can't update a release install, or read a release install's data.

Never keep real funds on a debug build.
