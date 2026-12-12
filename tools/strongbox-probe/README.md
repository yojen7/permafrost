# StrongBox probe

A small test app, separate from Permafrost. It answers one question before Permafrost's StrongBox storage is built (check 4 of the StrongBox design's device checks): does this phone's StrongBox hold an HMAC-SHA256 key that needs the screen lock (PIN or password) for every single use, and does that key work through the system's credential prompt (platform `BiometricPrompt` with a `CryptoObject(Mac)`)? It also tries the fallback, an AES-256-GCM key with the same rule, and reports where each key lives.

## What a run does

"Run probe" puts the keys in StrongBox. "Run in TEE mode" does the same without StrongBox, so the prompt flow can be tried on an emulator; on a phone, StrongBox mode is the one that counts.

1. Environment: API level, security patch, the StrongBox and hardware keystore features, whether a screen lock is set. Without a screen lock the key steps are skipped.
2. Generates the HMAC-SHA256 key (256 bits, sign only, screen lock for every use, usable only while the device is unlocked) and times it.
3. Reads where the key lives (`KeyInfo.getSecurityLevel()`) and its authentication settings.
4. Uses the key without a prompt. This must fail.
5. Uses the key through the screen-lock prompt: 32 bytes out, with times. It also records whether the prompt paused the app.
6. Uses the key again without a new prompt. This must fail.
7. The fallback: an AES-256-GCM key with the same rule; encrypt and decrypt 64 test bytes through two prompts.
8. Deletes both keys and checks that none is left.

Each step shows PASS, FAIL or SKIP. The summary at the end gives the answer to check 4.

## What it does not do

- It stores nothing: no files, no settings, no databases. The two keys are deleted at the end of every run, and at the start of the next run if one was interrupted. Uninstalling removes everything.
- It handles no seed, no wallet and no password of the app. The test inputs are fixed public bytes. The report shows lengths, outcomes, times and error messages, never key material, MAC or ciphertext bytes.
- One permission, `USE_BIOMETRIC`, which the system prompt needs even for the screen lock alone. No network.
- No AndroidX, no other libraries: the Kotlin standard library and the platform API only.

## Build

A Gradle build of its own: the app's build does not include it and it shares no code with the app. It uses the app's Android Gradle plugin, Kotlin and compile SDK versions, so it resolves from the same dependency cache. From the repository root:

```
./gradlew -p tools/strongbox-probe --offline assembleDebug
```

The APK is `tools/strongbox-probe/build/outputs/apk/debug/permafrost-strongbox-probe-0.0.1-debug.apk`, signed with the build machine's debug key. Build debug only.

## Install, run, uninstall

1. Set a screen lock (PIN or password) on the phone if there is none.
2. `adb install permafrost-strongbox-probe-0.0.1-debug.apk`
3. Open "Permafrost StrongBox probe" and tap **Run probe**. Enter the screen lock at each of the three prompts. Stay in the app while a prompt shows: leaving cancels it.
4. Screenshot the whole report, scrolling down to `== end of report ==`. The same text is in `adb logcat -d -s PermafrostProbe`.
5. Optionally tap **Run in TEE mode** and screenshot that report too, for comparison.
6. `adb uninstall io.github.yojen7.permafrost.probe`
