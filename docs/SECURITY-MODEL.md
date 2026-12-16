# Security model

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/`. Each section says what is true, how it was shown, and where to check it.

## Keys at rest

- **What is stored:** the seed's BIP-39 entropy, never the words, the passphrase or anything
  derived from them. It goes in a vault body together with the wallet's public metadata
  (`core/storage/VaultCrypto.kt`; `domain/manager/WalletCreationManager.kt`).
- **The vault file:**
  - one file of fixed size, with three slots;
  - each slot is a vault encrypted with AES-256-GCM, or random bytes;
  - each payload is padded to 24 KiB;
  - no password check value is stored (`core/storage/VaultFile.kt`).
- **Its key:**
  1. the app password goes through PBKDF2-HMAC-SHA256 with 600,000 iterations;
  2. then HMAC-SHA256 under a key in the StrongBox secure element, which needs the screen lock for
     every use;
  3. then HKDF to each slot's key (`core/storage/Vault.kt`).

  Every password guess therefore needs your screen lock and an operation inside this phone's
  secure element. A copy of the file alone can't be searched offline. [STRONGBOX.md](STRONGBOX.md)
  has the details.
- **Unlocking:** the app password, then the system's screen-lock prompt, then all three slots are
  tried.
- **Decoy and duress passwords**, set at first setup or never:
  - a decoy password opens a second, separate vault;
  - a duress password, typed at unlock, wipes everything, then opens a vault with a new throwaway
    wallet that looks like an ordinary import;
  - when one password would open two vaults, the duress one wins, then the decoy, then the main
    one.
- **Wrong passwords:** the tenth wrong app password since the last main unlock wipes everything.
  The StrongBox key is deleted first, then the files (`core/storage/Vault.kt`, `MAX_FAILURES = 10`).
  There are no timed lockouts, and the wipe can't be turned off.
- **Backups:** the app is excluded from Android's backup and device transfer (`allowBackup="false"`,
  with backup and data-extraction rules, in `app/src/main/AndroidManifest.xml`).

## Keys in memory

While a wallet is open:
- the session holds the BIP-39 seed, as bytes (`core/crypto/SecureSeedCache.kt`);
- it holds the master key in a 64-byte array that the app owns (`data/model/WalletState.kt`).

Both are zeroed when the session ends.

**How secrets are handled:**
- **Passwords** are `CharArray`s all the way to PBKDF2, and whoever receives one zeroes it.
- **Typed seed words** become word indexes, then entropy, then the seed, all as arrays. No `String`
  of a word or a sentence is made (`domain/service/bitcoin/Bip39Seed.kt`).
- **The vault body** is decoded as text only for its public metadata.
- **PBKDF2 and HMAC** are the app's own, over `MessageDigest`, with every working array, the pads
  included, zeroed in `finally` (`core/crypto/KeyDerivation.kt`).
- **Private keys and BIP-32 extended keys** own their arrays and wipe them. BIP-32 derivation zeroes
  its HMAC output and every intermediate on every path
  (`app/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/PrivateKey.kt`,
  `DeterministicWallet.kt`).
- **Private-key export code** (WIF, private hex, xprv) is not in the app at all: it exists only in
  the test sources.
- **The native glue** wipes every secret it copies onto its stack, on every return path
  (`app/src/secp256k1/jni/`). Disassembly of the release library shows the zeroing stores.
- **Wipes during signing:** if the wallet is wiped while a signature is being made, the signer
  refuses to release it, and zeroes it (`domain/service/psbt/PsbtSigner.kt`, `releaseRefusal`).

**Enforced by tests:** a source-structure test lists every place in the shipped source where a
secret array is copied, and fails when a copy is added or removed without being listed (the
ownership inventory in `MasterKeyTest`). Its stated limits are aliases, reflection and wrappers. A
listed wipe site doesn't by itself prove the bytes were erased at run time, which is what the
memory scan is for.

### The memory scan

The audit's memory scan runs the debug APK on an emulator:
1. it imports a public test seed and opens the wallet;
2. it locks the app;
3. it searches the whole process's memory for the secrets, as raw bytes, hex and UTF-16, and for
   the HMAC pads;
4. it forces a garbage collection and searches again.

A control then types the password on the unlock screen without submitting it, to show the scan
finds text that is there.

Results on commit `111319b2`, whose behaviour matches `4dc0e8b8` apart from package names and
comments (runs `harness-rename/emu-m4-111319b` and `harness-rename/emu-m4-111319b-pad`; the counts
are of the raw bytes, except for the entropy row):

| Searched for | Locked, before GC | After GC |
|---|---:|---:|
| Password, passphrase, words, sentence, PBKDF2 salt, BIP-39 seed | 0 | 0 |
| BIP-39 entropy, raw and as hex | 1 and 1 | 1 and 1 |
| Master private key | 1 | 0 |
| Master chain code | 1 | 0 |
| Account private key | 0 | 0 |
| Account chain code | 2 | 0 |
| HMAC pads of the password and the seed | 0 | 0 |

- **The entropy hits** (one raw, one as hex) are the app's own list of published test seeds,
  which holds this test vector. A run with no wallet imported shows the same hits.
- **The pads:** a build with the pad wiping deliberately removed shows 2, 2, 6 and 6 pad hits, so
  the scan does see them.
- **Where the copies left before GC come from** (cleanup sweep B, commit `dd3517fa`; two more
  scans with the 64-byte HMAC outputs as extra needles, and a diagnostic build that tracked the
  app's arrays):
  - each master private key and master chain code copy is one half of an unreachable 64-byte
    HMAC-SHA512 output inside the platform's digest. The app's own buffers are already zeroed, and
    the app never holds these arrays. Those two scans counted 3 such blocks, and a collection
    takes them all;
  - one account chain code is the account's extended public key, which the wallet keeps for the
    export to Sparrow and drops on lock. It is public;
  - the other is the last BIP-32 step's HMAC output, the same kind of platform temporary;
  - no copy was found that the app's own code fails to zero.
  The exact platform method that allocates these temporaries wasn't identified (marked
  suspected in the sweep's report).
- **Absorb step 2 moved these numbers.** Before it (commit `28a358da`), the locked process held 12
  copies of the master private key, 4 of the master chain code, 5 of the account private key and 3
  of the account chain code, all gone after GC.

<!-- PENDING: rerun the memory scan on rc1 and update this table. -->

**Limits:**
- **Collection timing.** A copy that isn't zeroed lives on the Java heap until garbage collection,
  and the app can't force that to happen at a given moment.
- **Text fields.** Android's text fields (`EditText`) and the keyboard keep their own copies of
  typed text, which the app can't reach. The seed words avoid this by being typed on the app's own
  keyboard. The app password and the passphrase use the system keyboard, with learning,
  suggestions and the full-screen editor turned off.
- **Clipboard suggestions.** A keyboard's own clipboard suggestion can't be told apart from typing.
  Paste is blocked in password and passphrase fields, and the clipboard is cleared when the app
  leaves the foreground.
- **One emulator.** The scan ran on an emulator, not on a phone.

## Sessions

- **Leaving the app locks it.** Home, the app switcher, turning the screen off or a system dialog
  all count as leaving. Locking:
  - ends the session and wipes the keys;
  - clears the clipboard;
  - cancels any open screen-lock prompt;
  - closes every screen that needed the session.

  Swiping the app away does the same (`app/MainActivity.kt`, `navigation/SessionGate.kt`).
- **Tested on an emulator:**
  - **U10-1** checked that no secret is on screen after a lock. It ran 66 trials over three ways of
    leaving and four secrets, and found 0 frames with a secret after the return. The control saw
    the secret before the leave in all 66.
  - **P10-1** checked that coming back always lands on Unlock. It ran 80 trials, all of which ended
    on Unlock, and 3 controls (commit `3cc87e40`).

  <!-- PENDING: rerun U10-1 and P10-1 on rc1. -->
- **Keep screen on:** while the app is unlocked, the screen stays on until a set time passes
  without a touch, so a signing isn't cut off. The time is 1 minute to 3 hours, with a default of
  10 minutes (`core/util/KeepAwake.kt`).

## The screen and input

- **No screenshots and no screen recording:** `FLAG_SECURE` is set on the window and on every
  dialog. The app switcher shows no picture of the app, and other apps' overlay windows are hidden
  while it shows (`app/MainActivity.kt`, `core/ui/views/SecureDialog.kt`).
- **Seed words** are typed on the app's own keyboard, never the system's
  (`core/ui/views/MnemonicKeyboardView.kt`).
- **Secret fields** (`core/ui/views/SecureEditText.kt`):
  - no personalised learning, no suggestions, no autocorrect and no full-screen editor;
  - marked sensitive for accessibility;
  - no paste, rich content or drag-and-drop.
- **The clipboard:** nothing is ever copied to it.

## Permissions and the manifest

- **Exactly three permissions:**
  - `CAMERA`, to read QR codes;
  - `USE_BIOMETRIC`, which the system's credential prompt needs (no fingerprint or face is ever
    used);
  - `HIDE_OVERLAY_WINDOWS`.

  The release check confirms this on every build (section 11).
- **No network permission.** The network configuration trusts no certificate and refuses
  cleartext (`app/src/main/res/xml/network_security_config.xml`), so a network permission added by
  mistake would still connect to nothing.
- **StrongBox is a required feature.** Installers that honour features refuse a phone without it.
- **One activity, started only by the launcher's intent** (`intentMatchingFlags="enforceIntentFilter"`).
  There is no service, receiver or provider.
- **Camera access** is asked for only while the app is locked, at setup and on the unlock screen.

## What was removed

Permafrost started as a fork of MetroVault. Each feature below was removed because a bare signer
doesn't need it:

- **Silent payments (BIP-352):** no silent-payment wallets, addresses, sending or spending. A PSBT
  that carries any BIP-375 or BIP-376 field is refused at the review and again at signing.
- **Taproot wallets and Taproot signing:** no Taproot (BIP-86) wallets, address type, `tr(`
  descriptors or exports, and no Taproot input or message is signed (no Schnorr signatures). A PSBT
  with an input that carries a Taproot field is refused. Transactions that pay a Taproot address
  (`bc1p`, exactly 32 bytes) are still read, shown and signed ([QUANTUM.md](QUANTUM.md)).
- **Paying anything but an address:** every output must be one of five address types, or the
  transaction is refused ([SIGNING-CHECKS.md](SIGNING-CHECKS.md)).
- **Seed generation:** no Create Wallet flow, no coin or dice entropy screens, no BIP-85 child
  seeds. Seeds are made elsewhere and imported. BIP-39 checksum validation and Calculate last word
  stay. The one mnemonic the app still makes is the throwaway wallet of a duress unlock.
- **Private-key and seed reveal:**
  - no address key (WIF) dialog, BIP-32 root key screen, account or BIP-48 xprv, or spending
    descriptor;
  - no seed phrase screen or SeedQR.

  The paper backup is the backup ([BACKUP-AND-RECOVERY.md](BACKUP-AND-RECOVERY.md)).
- **Stateless wallets:** every wallet is stored in the vault.
- **Sign Anyway:** a transaction with more than one input whose PSBT leaves out the previous
  transactions is refused, with no override.
- **Multisig:** no multisig wallets, cosigners, setup imports or exports, or saved-keys manager. A
  PSBT with an input that needs several signatures is refused ([DESIGN.md](DESIGN.md)).
- **Account types other than BIP-84:** no BIP-44 or BIP-49 wallets, address-type switch or
  start-index setting.
- **Several seeds in a vault:** a vault holds one wallet, with numbered accounts.
- **Saved passphrases:** a BIP-39 passphrase is never stored ([PASSPHRASE.md](PASSPHRASE.md)).
- **Partial signing, payjoin and coinjoin:** a PSBT is signed only when every input is a coin of the
  open wallet, and then every input is signed.
- **Signing extras:** no Finalize, raw-transaction view or message signing.
- **Scanning anything but a PSBT:**
  - no SeedQR, CompactSeedQR or `ur:crypto-bip39` import;
  - no BBQr, `p1/n` parts or Key Check.
- **Address tools:** no Check Address. Addresses are a plain list and a detail view.
- **Biometric unlock,** with its biometric duress wipe, and auto-open of the only wallet.
- **MetroVault's storage:** EncryptedSharedPreferences (and with it `security-crypto`, Tink and
  gson), the stored password verifiers, and the two vault files.
- **Timed lockouts,** and the switch for the wipe after wrong passwords.
- **Changing decoy or duress passwords after setup.**
- **The clipboard:** nothing is ever copied.
- **Extras:**
  - no appearance settings (the app is always dark);
  - no wallet-card shortcuts or drag-reorder;
  - no White Paper, library list or quotes;
  - no debug logging (R8 strips `android.util.Log` calls from the release build,
    `app/proguard-rules.pro`).
