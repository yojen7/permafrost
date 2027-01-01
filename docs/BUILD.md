# Build, sign and install

You build Permafrost from source and sign it with your own key: no app store delivers it, and there
are no binary releases. You take on the build machine, the downloaded toolchain and the signing key.

## What is built, and what is downloaded

The app, the absorbed bitcoin-kmp and secp256k1-kmp code, and Bitcoin Core's libsecp256k1,
unmodified, are compiled from this repository. The build downloads Gradle 9.9.4, the Android Gradle
plugin 9.5.3 and the Kotlin plugin 2.5.0 with their dependencies, JUnit and org.json for the tests,
and one library that goes into the APK: `kotlin-stdlib` 2.5.0.

`gradle/verification-metadata.xml` pins every downloaded artifact by SHA-256 and, where upstream
signs it, by PGP signature, with key servers off. The wrapper pins the Gradle distribution by
SHA-256. A mismatch stops the build.

## What you need

- Linux, with `git` and a C compiler on the `PATH` as `cc`. The unit tests and the release build
  both compile libsecp256k1 for the build machine with it.
- OpenJDK 21, a full JDK. Gradle doesn't download one.
- The Android SDK with platform 37.1, build-tools 36.0.0, NDK `30.0.16248370`, and CMake `3.31.5`
  (with Ninja) from the SDK manager.
- For a release build, the exact tools `app/toolchain-digests.sha256` pins: the JDK (OpenJDK
  21.0.13.1+2), the NDK's clang and lld, CMake, Ninja, the build machine's C compiler, apksigner,
  zipalign and the platform's `android.jar`. The release build checks their bytes and stops on a
  mismatch. [The release toolchain](#the-release-toolchain) says how to get them.
- To install the APK, `adb` from the SDK's platform-tools.

## Build

The unit tests need only the first three items above: `./gradlew testDebugUnitTest`, which is what
CI runs. One more test, `ReleaseDeviceKeyTest`, is about release builds only: they use the StrongBox
key and nothing else. CI doesn't run it; the maintainer does, before a release:

```bash
./gradlew -Pandroid.onlyEnableUnitTestForTheTestedBuildType=false \
  :app:testReleaseUnitTest --tests '*ReleaseDeviceKeyTest*'
```

1. Clone the repository afresh, check who signed the release tag, and check it out. Tags are signed
   from `v1.0.0-rc3` on: put the one you build in place of `v1.0.1`, here and below.

   ```bash
   curl -fsSL https://github.com/yojen7.gpg | gpg --import
   git clone https://github.com/yojen7/permafrost && cd permafrost
   git verify-tag v1.0.1
   git checkout --detach v1.0.1
   ```

   `git verify-tag` must say "Good signature" and show this fingerprint, or don't build:

   ```
   4553 C2FD 43AD 4AD8 F205  BF2C 9FCD E295 C12A 0B6C
   ```

   It also warns that the key isn't certified, since only you can vouch for it: note the
   fingerprint, and compare the next release's with your note.
2. Make your signing key, once. Keep it offline, with a backup.

   ```bash
   keytool -genkeypair -keystore permafrost-release.jks -alias permafrost \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

   Leak it, and someone else can install updates over your app. Lose it, and you can't: a build
   signed with another key installs only once you uninstall the app, which erases the stored wallet.
   Check your paper backup and your passphrase before you do that.
3. Tell the build where the key is: copy `keystore.properties.example` to `keystore.properties`
   (git ignores it) and fill it in, with an absolute `storeFile`. Or, with no `keystore.properties`,
   set `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. A missing field stops
   the release build, which names it.
4. Build from a clean checkout:

   ```bash
   ./gradlew assembleRelease -Ppermafrost.sourceCommit="$(git rev-parse 'v1.0.1^{commit}')"
   ```

   With `sourceCommit`, the build stops unless the checkout is at the tag's commit. If a build stops,
   for this or anything else, don't use an APK left in the output folder: it is an earlier build's.

   The release build takes the source commit and its date from Git. It refuses a tree with changes
   or untracked files, ignored files among the sources, and a Gradle whose dependency verification
   isn't strict (the default). Before it packages, it checks the toolchain, the native library
   against its pinned hash (with its build ID masked), the native methods, and that the signing
   key's settings are complete. After signing, it checks that the APK holds the code and library it
   checked, and deletes the APK if not.
5. The APK is `app/build/outputs/apk/release/Permafrost-<version>-release.apk`: shrunk by R8, 64-bit
   ARM only, English only, with no dependency-info block.

## The release toolchain

`toolchain/Containerfile` is a container recipe for the tools `app/toolchain-digests.sha256` pins: the
JDK and the C compiler from Debian's snapshot archive at a fixed time, and the NDK, CMake,
build-tools and platform from Google's SDK repository, each by exact version. You build the image
yourself, on an x86-64 Linux machine (or a VM of one) with Podman or Docker: the Android SDK
licence doesn't allow sharing an image with the SDK in it.

1. Read the [Android SDK License Agreement](https://developer.android.com/studio/terms). Building
   the image downloads Google's SDK packages, and `ANDROID_SDK_LICENSE=accept` accepts their
   licence:

   ```bash
   podman build --platform linux/amd64 --build-arg ANDROID_SDK_LICENSE=accept -t permafrost-build toolchain/
   ```

2. Build once with the network on, to fetch Gradle and the artifacts. Do it in a clone of its own,
   with a throwaway signing key, so that your own key is never in a build that is online:

   ```bash
   podman run --rm -v permafrost-gradle:/root/.gradle -v "$PWD":/repo permafrost-build ./gradlew assembleRelease
   ```

3. Build offline in a second, fresh clone with your own key. This is the build to keep; it shares
   only the `permafrost-gradle` volume with the first:

   ```bash
   podman run --rm --network=none -v permafrost-gradle:/root/.gradle -v "$PWD":/repo permafrost-build \
     ./gradlew --offline --no-build-cache assembleRelease \
     -Ppermafrost.sourceCommit="$(git rev-parse 'v1.0.1^{commit}')"
   ```

Each clone has its `.jks` and `keystore.properties` in its root (git ignores both), with `storeFile`
as the container sees it, under `/repo`.

## Verify and install

```bash
apksigner verify --print-certs app/build/outputs/apk/release/Permafrost-*-release.apk
sha256sum app/build/outputs/apk/release/Permafrost-*-release.apk
```

1. Turn USB debugging on, `adb install` the APK, and turn USB debugging off again.
2. Tap **About** on the first screen, before you set anything up. It is on Unlock too, and in
   **Settings** as **About Permafrost**. Under **Check this build** are the installed APK's SHA-256
   and the signing certificate's, in groups of four: they must match what `sha256sum` and
   `apksigner` printed. The rest is the version, the build type, the source commit, its date and
   tree, the bitcoin-kmp and secp256k1-kmp versions and the libsecp256k1 commit.

Every check above compares your build with files in your checkout, so it is only as good as the
checkout you started from. The About screen shows whether you installed the APK you meant to. It
can't expose a replaced app, which could show any value.

## Comparing two builds

Comparing your APK with another builder's tests the build itself. Both of you build in the
container above: it puts the checkout at `/repo` and the SDK at `/opt/android-sdk`, and the native
library's build ID depends on those paths. The two APKs are signed with different keys, so compare
them without the signatures: `apksigcopier compare` (in the image) copies the first APK's signature
onto the second and checks that it verifies, and `diffoscope` shows where two APKs differ.

## Debug builds

`./gradlew assembleDebug` makes the app ID `io.github.yojen7.permafrost.debug`, adds the x86_64
library for the emulator, and shows a "DEBUG BUILD" banner on the screens before unlock. On a
device without StrongBox its key isn't in StrongBox, and the banner says so. It can't update or read
a release install. Its About screen takes `-Ppermafrost.sourceCommit`,
`-Ppermafrost.sourceCommitDate` and `-Ppermafrost.sourceTree`, or shows "unknown". Never keep real
funds on a debug build.
