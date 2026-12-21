# Security model

What Permafrost protects, how, and what it doesn't. [SIGNING-CHECKS.md](SIGNING-CHECKS.md) covers
what is checked before a signature leaves the phone.

## What you trust

- **The phone and its OS:** the keystore and StrongBox, the screen-lock prompt, the camera, the
  keyboard, and the Java providers' SHA-256 and SHA-512 (which the app's own PBKDF2 and HMAC run
  on), AES-GCM and random generator.
- **The build toolchain and `kotlin-stdlib`:** the JDK, Gradle, the Android Gradle plugin with D8
  and R8, the Kotlin compiler, the SDK and the NDK. They are pinned by hash, not built from source
  ([BUILD.md](BUILD.md)).
- **Sparrow,** to build the transactions. Permafrost checks them rather than trusting them.

## The layers

The signing core takes a PSBT and the key of one wallet, runs the checks, signs, verifies, and
returns the signed PSBT. It keeps no wallet state, session or screen. It is
`signer/src/main/java/io/github/yojen7/permafrost/signer`, over the absorbed bitcoin-kmp code and
Bitcoin Core's libsecp256k1 with secp256k1-kmp's JNI glue. The vault, the session, the decoy and
duress passwords and the screens sit outside it, and hand it a wallet's key and nothing else.

## Keys at rest

- **What is stored:** the seed's BIP-39 entropy and the wallet's public metadata. Never the words or
  the passphrase.
- **The vault file:** one file of fixed size, a header and three slots. A slot holds a vault sealed
  with AES-256-GCM, its payload padded to 24 KiB, or random bytes. No password verifier is stored.
- **A slot's key:** PBKDF2-HMAC-SHA256 of the password (600,000 iterations), then HMAC-SHA256 under a
  StrongBox key, then HKDF. The StrongBox key needs the screen lock for every operation, and works
  only while the phone is unlocked. Every unlock guess therefore needs your screen lock and an
  operation inside this phone's secure element: a copy of the file can't be searched offline.
- **StrongBox holds two HMAC keys only:** `permafrost.device.v3.a`, which needs the screen lock,
  and `permafrost.counter.v2`, which doesn't. The counter key's tag covers the file's header, and
  so the wrong-password count. After making a key, the app reads where the system put it; if that
  isn't StrongBox, it deletes the keys and refuses. The seed is never in StrongBox: signing happens
  in the app.
- **Decoy and duress vaults** are made at first setup only. When one password would open several
  slots, the duress slot wins, then the decoy, then the main vault. Change password changes the
  password of whichever vault is open, a decoy's too. Keep the three different: a decoy changed to
  the main password hides the main vault, and one changed to the duress password destroys the
  other vaults at unlock.
- **Ten wrong passwords erase everything.** The count runs since the last main or duress unlock. A
  decoy unlock leaves it as it was, and a cancelled screen-lock prompt counts nothing. A guess is
  counted in the file before its key operation ends. A wipe deletes the StrongBox keys first, then
  the files. The app adds no timed lockout and has no switch for the wipe; the system's own
  screen-lock throttling still applies.
- **Key loss is permanent.** The system destroys the keys when the screen lock is removed or reset
  without the old one, on a downgrade and on a factory reset. The app then says the wallet can't be
  opened, and offers Start over. A missing vault file means setup; an edited header, a lost counter
  key or a file in an earlier format shows a damaged vault, which only a confirmed Start over
  clears.
- **Backups:** the app opts out of Android's backup, its data-extraction rules exclude its files from
  cloud backup and device transfer, and the vault file sits in the no-backup directory.
- **Not covered, by design:**
  - The header's tag detects an edited wrong-password count, not an older header put back with its
    tag. Someone who can write the app's private files (with root, say) could reset the count that
    way.
  - An older copy of the file still opens with the password it had, since Change password and
    Delete wallet keep the salt and the StrongBox key. So a copy from before Delete wallet still
    holds the wallet, though the confirmation says it removes the wallet with its keys.
  - A write of the file counts once the new file has replaced the old one, even when storage didn't
    confirm the replacement (the directory sync after it failed). A power cut before a later sync
    can bring the old file back: that takes back a counted guess, or undoes a setup, an import or a
    password change that reported success. Requiring the sync would fail every unlock on storage
    where it always fails.
  - The app adds no code against these.

## The duress password

- **At setup,** the app makes a throwaway wallet from new random entropy, with the defaults of an
  ordinary import, and seals it into the duress slot. If it can't make one, setup fails and writes
  nothing.
- **At unlock,** once the duress slot opens, the app rewrites the file: every other slot becomes
  random bytes and the wrong-password count zero. The duress vault opens only once that write has
  reached storage. The device key, the counter key, the salt and the app's other files stay. On
  screen it is an ordinary unlock: one screen-lock prompt, then Home.
- **Not covered, by design:**
  - With root, a copy of the vault file from before the duress unlock (or its old blocks still on
    the flash) and the main password, someone could open the main vault again: the keys and the
    salt it needs survive.
  - If the phone loses power, or storage fails, after the duress password's screen-lock prompt and
    before the write reaches storage, the old file may stay, and the main password then still
    opens it. Home doesn't show in either case, and after a storage failure the unlock shows an
    error.
  - With root, the file shows whether the last unlock zeroed the count (main or duress) or left it
    (decoy), and copies from before and after a duress unlock show two slots changed.
  - The stand-in still has a fresh master fingerprint and a 12-word throwaway wallet.

## Keys in memory

- **From unlock to lock,** the open vault holds its slot key, a password check tag and the wallet's
  entropy. An open wallet holds its master key; one with a passphrase also holds its BIP-39 seed
  from the moment the passphrase is accepted. Going back to Home drops the wallet's keys and seeds,
  and going back to Home after a wallet was opened ends the session. Everything else goes when the
  session ends.
- **The check tag** is HKDF over the PBKDF2 output, with no StrongBox step. Inside an open session,
  the password asked before Change password, Delete wallet and removing an account is checked
  against it: no screen-lock prompt, and no count. Someone who reads an unlocked app's memory can
  test password guesses against it offline.
- Passwords are `CharArray`s, zeroed by whoever receives them. Seed words are typed on the app's
  own keyboard and become indexes, entropy and the seed, all as arrays, never as `String`s.
- The code zeroes the working arrays of PBKDF2 and HMAC (the app's own), every BIP-32
  intermediate, and every secret the JNI glue copies, on every return path. The unit tests check
  the passwords, BIP-32's intermediates and the wallet wipe; the rest is by reading. Copies the
  platform's providers keep (the AES key spec, the keystore's input) are not wiped.
- The app exports no private key: no WIF, xprv or spending descriptor.
- `MasterKeyTest` counts, per source file, the places that copy a secret array, by a fixed list of
  spellings, and fails when a count changes. It can't see aliases, reflection or wrappers, nor the
  C glue.

**Limits:**
- A copy the Java runtime makes lives until garbage collection, which the app can't time.
- The system keyboard and text fields keep their own copies of the app password and the passphrase.
  The app asks the keyboard not to learn or suggest and not to open its full-screen editor, and
  refuses paste in password and passphrase fields. A keyboard's own clipboard suggestion can't be
  told apart from typing.

## Sessions and the screen

- **Leaving the app locks it:** anything that pauses it, such as Home, the app switcher, the screen
  turning off or a permission dialog. The screen-lock prompt doesn't pause it. The session ends, the
  keys are wiped, and every screen that needed the session closes. On a pause the app also tries to
  clear the whole clipboard, another app's content included. The Lock button locks too, without
  clearing the clipboard.
- **Keep screen on:** while unlocked, the screen stays on until 1 to 60 minutes pass without a touch
  (10 by default), so a signing isn't cut off.
- **No screenshots:** `FLAG_SECURE` on the window and every dialog, so no screenshot, screen
  recording or app-switcher picture. Other apps' overlay windows are hidden.
- **The clipboard:** the app never copies anything to it.

## The manifest

- **Three permissions:** `CAMERA`; `USE_BIOMETRIC`, which the system's credential prompt needs (the
  app asks only for the screen lock, never a fingerprint or a face); `HIDE_OVERLAY_WINDOWS`.
- **No network permission.** That is what keeps the app offline. As a second layer, the network
  security configuration refuses cleartext and trusts no certificate authority, for the platform's
  HTTP and TLS stacks; it doesn't block a socket opened directly.
- **StrongBox is a required feature.** One activity; no service, receiver or provider.

## Randomness

- Your wallet's seed is never generated: you roll it. The one exception is the duress vault's
  throwaway wallet, made at setup.
- Signing nonces are RFC 6979, from the key and the message, with Bitcoin Core's low-R grinding.
- The platform's random generator gives the vault's salt and random slots, libsecp256k1's
  side-channel blinding (`secp256k1_context_randomize`), and the throwaway wallet. AES-GCM makes
  its own nonces.

## Quantum

Permafrost makes no post-quantum claim. A P2WPKH output holds a hash of its key, and the key is
published when the output is spent. So use each address once, and keep the account xpub, which
derives every public key of the account and which the export to Sparrow holds, on your own
machines.

## How it is tested

The unit tests in this repository (`./gradlew testDebugUnitTest`, on Linux) include:
- bitcoin-kmp's own tests, with Bitcoin Core's transaction, script, Base58 and key vectors and
  BIP-143's sighash example;
- BIP-39's English vectors, and BIP-174's four signer-check vectors, which the app's checks refuse
  (none of their inputs is native SegWit);
- a known-answer kit whose seeds, addresses and whole signed PSBTs were made by independent
  software, compared byte for byte;
- an equivalence corpus that pins parsing, the review, refusals, QR frames and signing;
- the native surface: the wrapper declares exactly 13 native functions, and a test calls each with
  valid input;
- the provenance of the absorbed code: libsecp256k1 file by file against its commit's tree, and
  bitcoin-kmp's vectors by hash.

Release packaging compares the native methods in the shrunk payload with the Java source
declarations. The build corpus inventories the compiled declarations separately. The release unit
tests do not independently compare those compiled declarations with the shrunk payload.

The maintainer also ran the app on an emulator, with the debug key rather than StrongBox, against
Bitcoin Core 32.1 on regtest. A release build has also unlocked and signed on a phone with
StrongBox. Those records are kept privately by the maintainer. The reviews and audits were done by
AI models, not by human auditors.

## Known limits

- A high fee shows a red warning, but doesn't block signing.
- Amounts use US digit grouping (1,234) and dates `yyyy-MM-dd HH:mm` UTC, whatever the phone's
  region.
- Decoy and duress passwords help against a demand to open the app, not against someone who knows
  they exist or holds the paper backup.
- A debug build on a phone without StrongBox keeps its key in the ordinary keystore, and says so in a
  banner. Never keep real funds on one.
- The signing context is randomized once. Whether a phone leaks signing through timing or power was
  not measured.
