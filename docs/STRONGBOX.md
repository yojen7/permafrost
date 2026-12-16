# StrongBox

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/` or `tools/`.

## What it is

StrongBox is Android's name for a key store inside a separate secure element. That is a chip with
its own processor, memory and storage, apart from the phone's main processor. Keys made there are
used there and can't be exported. Apps reach it through the Android Keystore.

## How Permafrost uses it

- **One key, in StrongBox:** an HMAC-SHA256 key with the alias `permafrost.device.v1`, created with
  the StrongBox flag. The alias and the screen-lock parameters are `core/storage/KeystoreHmacKey.kt:20-30`;
  the StrongBox flag is `core/storage/StrongBoxDeviceKey.kt:30`.
- **Every use needs the screen lock, and the device must be unlocked.**
  - The key requires your PIN or password for each single operation
    (`setUserAuthenticationParameters(0, AUTH_DEVICE_CREDENTIAL)`).
  - It works only while the device is unlocked (`setUnlockedDeviceRequired(true)`;
    `core/storage/KeystoreHmacKey.kt:29-30`).
  - Biometrics can't stand in for either: unlocking takes the app password, then the screen lock.
- **It is mixed into the vault key.**
  1. Your app password goes through PBKDF2 with 600,000 iterations.
  2. The result goes through HMAC-SHA256 under the StrongBox key.
  3. HKDF then gives the key of each vault slot (`core/storage/Vault.kt`).
- **What that means:** every password guess needs your screen lock and an operation inside this
  phone's secure element. A copy of the vault file alone can't be searched offline.
- **The seed is not in StrongBox.** The secure element holds only the HMAC key. The seed's entropy
  is in the encrypted vault file, and signing happens in the app, in libsecp256k1.
- **Ten wrong passwords wipe.** The tenth wrong app password since the last main unlock wipes
  everything. A wipe deletes the StrongBox key first, then the files.

## It fails closed

- **No StrongBox, no app.**
  - The manifest declares StrongBox as a required feature, so installers that honour features
    refuse a phone without it (`app/src/main/AndroidManifest.xml`).
  - If the app is installed anyway, setup refuses with "This device can't run Permafrost."
  - There is no software fallback.
- **No screen lock, no app.** Without a PIN or password, setup refuses too.
- **A key that isn't really in StrongBox is deleted.** After making the key, the app reads where the
  system put it. If the answer isn't StrongBox, it deletes the key and refuses
  (`core/storage/StrongBoxDeviceKey.kt:38`).
- **A lost key means a lost vault, not a weaker one.**
  - The system destroys the key:
    - when the screen lock is removed;
    - when the screen lock is reset without the old one;
    - on a system downgrade;
    - on a factory reset.
  - The app then says "The stored wallet can't be opened any more." and "Restore from your paper
    seed."
  - Changing your PIN or password the normal way, or installing a system update, does not lose it.
  - [BACKUP-AND-RECOVERY.md](BACKUP-AND-RECOVERY.md) has the steps after a loss.
- **The release build can't use a test key.** Debug builds can run on an emulator with a key that
  isn't in StrongBox, and show a "DEBUG BUILD" banner that says so. The release check confirms on
  every build that the release dex contains no emulator key, no fake key and no debug banner
  (section 2).

## What the phone needs

- Android 15 (API level 35) or later.
- A StrongBox secure element, which the system reports as the feature
  `android.hardware.strongbox_keystore`.
- A screen lock: a PIN or a password.

A hardware-backed key store and StrongBox are not the same thing, and Permafrost needs StrongBox.
These docs name no phone brand or model: check the phone you have.

## How to check a phone

1. **Quick check over USB.** With USB debugging on, run `adb shell pm list features` on a computer,
   and look for `feature:android.hardware.strongbox_keystore`. If it isn't there, the phone can't run
   Permafrost. (The command is standard Android tooling; the exact output format is **suspected**,
   not checked here.)
2. **Full check with the StrongBox probe.** `tools/strongbox-probe` is a separate small test app in
   this repository, with its own build. It stores nothing, handles no seed and has no network
   permission. It:
   - makes an HMAC-SHA256 key in StrongBox that needs the screen lock for every use;
   - reads where the key lives;
   - checks that the key can't be used without the prompt, and that it works with the prompt;
   - then deletes it.

   Build and install steps are in `tools/strongbox-probe/README.md`.
3. **The app itself.** Installing Permafrost and starting setup is a check too: it refuses on a phone
   without StrongBox or without a screen lock.
