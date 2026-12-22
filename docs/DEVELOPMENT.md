# Development

For someone who changes the code. [ARCHITECTURE.md](ARCHITECTURE.md) is the map, and
[BUILD.md](BUILD.md) lists the tools to install and makes a release.

## Set up and test

Linux, OpenJDK 21, and the Android SDK, NDK and CMake versions in
[BUILD.md](BUILD.md#what-you-need).

```bash
./gradlew testDebugUnitTest                                       # all of them, as CI does
./gradlew :signer:testDebugUnitTest --tests '*SigningGate*'       # some of them
./gradlew assembleDebug                                           # an app to try
adb install app/build/outputs/apk/debug/Permafrost-*-debug.apk
```

The unit tests run on the computer, against the same libsecp256k1 source the app has. The debug app
installs beside a release and runs on an x86_64 emulator with Android 15 or later and a screen lock.
Never keep real funds on it.

## What the tests hold still

There are 1,054, in `app/src/test/` and `signer/src/test/`. Some pin exact results, so a change that
wasn't meant shows up:

- **Published vectors:** Bitcoin Core's, BIP-32's, BIP-39's, BIP-143's and BIP-174's.
- **Known answers:** whole signed PSBTs, compared byte for byte with ones made by other software.
- **The corpus:** `src/test/resources/equivalence/*.tsv` in both modules records what the app
  answers, refusal texts included. If you mean to change an answer, change its row in the same
  commit, so that the reader sees both.
- **Borrowed code:** each libsecp256k1 file and each borrowed test vector has a pinned hash.

If you change the C code or how it is built, the native library's hash changes as well: update its
line in `signer/src/secp256k1/libsecp256k1-jni.sha256`, and say why.

## Rules that keep it small

- **No new library.** If the app needs ten lines of one, write the ten lines.
- **No network permission,** and nothing that would want one.
- **The signing module stays the core:** no Android, no storage, no threads, no settings. New
  features go around it. If one can't, it probably doesn't belong in the app.
- **Refuse rather than guess.** All inputs are signed or none, and there is no "sign anyway".
- **Secrets are arrays, never a `String`,** and whoever receives one zeroes it.
- **No screen knows which vault is open.**
- **Less code is better.** A fix that removes code beats one that adds a case.

## Changing something

1. Say what is wrong and how to see it, in an issue. For a security problem, follow
   [SECURITY.md](../SECURITY.md) instead.
2. Make one change per commit, with a test that fails without it.
3. Run all the unit tests. For a change to signing, also sign with the debug app on testnet or
   regtest, and compare with Bitcoin Core.

A change to what the app signs, stores or erases is the maintainer's decision before it is code.
